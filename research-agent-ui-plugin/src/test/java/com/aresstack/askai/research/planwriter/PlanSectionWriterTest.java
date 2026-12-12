package com.aresstack.askai.research.planwriter;

import com.aresstack.askai.research.memory.QuestionEvidence;
import com.aresstack.askai.research.missionreport.BookSection;
import com.aresstack.askai.research.missionreport.SentenceLookup;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.writer.CitationValidator;
import com.aresstack.askai.research.runtime.writer.EvidencePassage;
import com.aresstack.askai.research.runtime.writer.SectionWriter;
import com.aresstack.askai.research.runtime.writer.PartContextCriteria;
import com.aresstack.askai.research.runtime.writer.SectionAssignment;
import com.aresstack.askai.research.runtime.writer.SectionWriterPrompt;
import com.aresstack.askai.research.sectionplan.SectionPlan;
import com.aresstack.askai.research.sentencecheck.SentenceVerdict;
import com.aresstack.askai.research.sentencecheck.SentenceVerdict.Verdict;
import com.aresstack.askai.research.sentencecheck.SentenceVerdicts;
import com.aresstack.askai.research.transition.CorruptProjectFileException;
import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Component 10: the section plan gives the writer its key points (one per question, direct evidence first, leads
 * marked, no evidence a gap) and notes per passage; every cited sentence goes to the sentence check, a failing one goes
 * back to the writer once, what still fails is marked, never deleted. Texts are self-written (road traffic).
 */
public class PlanSectionWriterTest {

    static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(90_000L), ZoneOffset.UTC);

    static final String P1 = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich. Messungen ergaben drei Dezibel weniger.";
    static final String P2 = "In Tempo-30-Zonen gibt es weniger schwere Unfälle. Die Zahl der Verletzten sank um ein "
            + "Viertel.";
    static final String P3 = "Unsere Blitzer erkennen jedes Fahrzeug zuverlässig, auch bei Nacht und auf mehrspurigen "
            + "Straßen.";
    static final String P4 = "In Wien gilt in Wohngebieten flächendeckend Tempo 30. Die Stadt hat das im Gemeinderat "
            + "beschlossen.";
    static final String P5 = "Der Verband fordert mehr Tempo-30-Zonen vor Schulen und Kindergärten in allen Städten.";

    static final String Q1 = "Wie wirkt Tempo 30 auf den Lärm?";
    static final String Q2 = "Wie wirkt Tempo 30 auf Unfälle?";
    static final String Q3 = "Was fordern Verbände?";
    static final String Q4 = "Was kostet die Umstellung?";
    static final String Q5 = "Wie zuverlässig ist die Überwachung?";
    static final String Q6 = "Wer kontrolliert die Zonen?";

    @Rule
    public final TemporaryFolder scratch = new TemporaryFolder();

    /** A transport that answers by a function and records every request; safe for parallel callers. */
    static final class Scripted implements MainModelChat {
        final Function<List<ChatMessage>, MainModelChatResult> answers;
        final AtomicInteger calls = new AtomicInteger();
        final List<List<ChatMessage>> requests = Collections.synchronizedList(new ArrayList<List<ChatMessage>>());
        final List<String> schemas = Collections.synchronizedList(new ArrayList<String>());

        Scripted(Function<List<ChatMessage>, MainModelChatResult> answers) {
            this.answers = answers;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return completeJson(messages, temperature, maxOutputTokens, null);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            calls.incrementAndGet();
            requests.add(new ArrayList<ChatMessage>(messages));
            schemas.add(schemaJson);
            return answers.apply(messages);
        }

        @Override
        public String modelName() {
            return "test-model";
        }

        List<List<ChatMessage>> rewrites() {
            List<List<ChatMessage>> out = new ArrayList<List<ChatMessage>>();
            synchronized (requests) {
                for (List<ChatMessage> request : requests) {
                    if (PlanSectionWriter.REWRITE_SYSTEM.equals(request.get(0).getContent())) {
                        out.add(request);
                    }
                }
            }
            return out;
        }
    }

    static PassageLookup lookup() {
        return PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("p1", "stadt-a", "https://stadt-a.example/laerm", P1, "BEHOERDE", "DE"),
                new PassageLookup.Passage("p2", "stadt-b", "", P2, "", "DE"),
                new PassageLookup.Passage("p3", "blitzer", "", P3, "hersteller_handel", "DE"),
                new PassageLookup.Passage("p4", "wien", "", P4, "BEHOERDE", "at"),
                new PassageLookup.Passage("p5", "verband", "", P5, "VERBAND", "DE"),
                new PassageLookup.Passage("leer", "stadt-c", "   ")));
    }

    static SectionPlan.Evidence ev(String passageId, String sourceId, String... questions) {
        return new SectionPlan.Evidence(passageId, sourceId, "", "key-" + passageId, Arrays.asList(questions),
                Collections.singletonList("t1"));
    }

    static SectionPlan.Question q(String id, String text, String standing) {
        return new SectionPlan.Question(id, text, "t1", standing);
    }

    static SectionPlan.Section section(String id, String title, int words, List<SectionPlan.Evidence> evidence,
                                       List<SectionPlan.Evidence> leads, List<SectionPlan.Question> questions,
                                       List<SectionPlan.Contradiction> contradictions) {
        return new SectionPlan.Section(id, title, "t1", Collections.singletonList("t1"), 10, words, evidence, leads,
                questions, contradictions);
    }

    static SectionPlan plan(SectionPlan.Section... sections) {
        SectionPlan.Chapter chapter = new SectionPlan.Chapter("kapitel-1", "Verkehr in der Stadt",
                SectionPlan.ChapterKind.KARTE, "karte-1", Double.NaN, 1000, Arrays.asList(sections));
        return new SectionPlan(1, 1L, 1000, true, Collections.singletonList(chapter),
                Collections.<SectionPlan.TopicLine>emptyList(), Collections.<String>emptyList(), "");
    }

    /** Every case of the plan: direct evidence, a rule of Austria, a maker, a lead, no evidence, no text. */
    static SectionPlan.Section full() {
        return section("abschnitt-t1", "Tempo 30", 400,
                Arrays.asList(ev("p1", "stadt-a", "q1"), ev("p2", "stadt-b", "q2"), ev("p4", "wien", "q2"),
                        ev("p3", "blitzer", "q5"), ev("p6", "fehlt", "q5", "q6")),
                Collections.singletonList(ev("p5", "verband", "q3")),
                Arrays.asList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT),
                        q("q3", Q3, QuestionEvidence.LABEL_LEAD), q("q4", Q4, QuestionEvidence.LABEL_NONE),
                        q("q5", Q5, QuestionEvidence.LABEL_DIRECT), q("q6", Q6, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
    }

    static PlanSectionWriter.Options options() {
        return PlanSectionWriter.Options.defaults().withTopUp(false).withParallel(1).withCheckParallel(1);
    }

    // -------------------------------------------------------------------------------------------- the plan's order

    @Test
    public void thePlanGivesTheWriterItsQuestionsAsKeyPointsWithTheirPassagesAndNotes() {
        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(full(), "Verkehr in der Stadt", lookup(),
                options());

        // until the book run of 10.12.2026 the lead of the open question q3 stood under the section's title as a key
        // point of its own ("Tempo 30 (only leads: …)") and was written out; now it is not handed to the writer
        assertEquals("a question with leads only is no key point, and its lead makes none",
                Arrays.asList(Q1, Q2, Q5), prepared.assignment.getKeyPoints());
        assertEquals("direct evidence bound to its question", Arrays.asList(
                Collections.singletonList(1), Arrays.asList(2, 3), Collections.singletonList(4)),
                prepared.assignment.getKeyPointPassages());
        List<EvidencePassage> pack = prepared.assignment.getPassages();
        assertEquals("the lead of the open question is not in the pack", Arrays.asList("p1", "p2", "p4", "p3"),
                passageIds(pack));
        assertEquals(1, prepared.leadsLeftOut);
        assertEquals("the stock has no text for it", Collections.singletonList("p6"), prepared.withoutText);
        assertEquals(PlanSectionWriter.NOTE_DIRECT, pack.get(0).getNote());
        assertEquals("direct evidence; Austrian law: say where a rule holds, e.g. „in Österreich“",
                pack.get(2).getNote());
        assertEquals("a source without a site has no name: its kind, and no maker where none is known",
                "direct evidence; a maker or seller speaks: name it in every sentence that takes a "
                + "claim from here: „… nach Angaben des Anbieters …“ or „…, so der Anbieter.“",
                pack.get(3).getNote());
        assertEquals(P3, pack.get(3).getText());

        List<WrittenSection.Gap> gaps = prepared.gaps;
        assertEquals(3, gaps.size());
        assertEquals(WrittenSection.Gap.Kind.NUR_HINWEISE, gaps.get(0).getKind());
        assertEquals("q3", gaps.get(0).getQuestionId());
        assertEquals(Q3, gaps.get(0).getText());
        assertEquals("no evidence, no statement: a gap", WrittenSection.Gap.Kind.FRAGE_OHNE_BELEG,
                gaps.get(1).getKind());
        assertEquals(Q4, gaps.get(1).getText());
        assertEquals(WrittenSection.Gap.Kind.FRAGE_OHNE_BELEG, gaps.get(2).getKind());
        assertEquals(Q6 + " (Belege ohne Text im Bestand)", gaps.get(2).getText());

        assertEquals("Part of the chapter \"Verkehr in der Stadt\". The key points are questions of the research: "
                + "write about each from its passages. Say each statement once: when several passages say the same, "
                + "write it in one sentence and cite them together, like [1, 3], instead of repeating it for each "
                + "source. The first sentence of the section must stand on its own: name what it is about instead of "
                + "pointing back (\"Dies\", \"dieser\"). Write about the subject, not about the text (no \"Dieser "
                + "Abschnitt behandelt …\", no \"Es stellt sich die Frage, ob …\"). Put a speaker's name inside the "
                + "sentence or at its end, never as its first words."
                + PlanSectionWriter.SPEAKER_LINE_DE, prepared.assignment.getBrief());
        assertEquals("German", prepared.assignment.getBookLanguage());
        assertEquals(400, prepared.assignment.getSectionWords());
        assertEquals(450, prepared.assignment.getWordsPerCall());
        assertEquals(10, prepared.assignment.getPassagesPerCall());
        String prompt = SectionWriterPrompt.first(prepared.assignment).get(1).getContent();
        assertFalse("no key point under the section's title for the leads of an open question",
                prompt.contains("only leads"));
        assertFalse("and its lead is not shown", prompt.contains(P5));
        assertFalse("no key point for a question only leads speak to", prompt.contains(Q3));
        assertTrue("a source with a site is called by its name", prompt.contains("[1] \"\"\"" + P1 + "\"\"\" "
                + "(source Stadt-A; direct evidence)\n"));
        assertTrue("one without keeps a letter", prompt.contains("[3] \"\"\"" + P4 + "\"\"\" (source B; direct "
                + "evidence; Austrian law: say where a rule holds, e.g. „in Österreich“)\n"));
        assertEquals(Collections.singletonMap("stadt-a", "Stadt-A"), prepared.assignment.getSourceNames());
        assertFalse("no key point for a question without evidence", prompt.contains(Q4));

        PlanSectionWriter.Prepared english = PlanSectionWriter.prepare(full(), "", lookup(),
                options().withLanguage("en"));
        assertEquals("English", english.assignment.getBookLanguage());
        assertEquals("direct evidence; Austrian law: say where a rule holds, e.g. \"in Austria\"",
                english.assignment.getPassages().get(2).getNote());
        assertEquals(Q6 + " (evidence without a text in the stock)", english.gaps.get(2).getText());
        assertTrue(english.assignment.getBrief(), english.assignment.getBrief().startsWith("The key points are "
                + "questions of the research: write about each from its passages. Say each statement once:"));
        PlanSectionWriter.Prepared austrian = PlanSectionWriter.prepare(full(), "", lookup(),
                options().withLegalSpace("AT"));
        assertEquals("a book for Austria marks no Austrian rule", PlanSectionWriter.NOTE_DIRECT,
                austrian.assignment.getPassages().get(2).getNote());
        assertEquals("but a German one", "direct evidence; German law: say where a rule holds, e.g. „in "
                + "Deutschland“", austrian.assignment.getPassages().get(0).getNote());
    }

    /**
     * Book run of 9.12.2026, section 2.2: the question on fatigue had leads only, was a key point all the same and got
     * a paragraph that writes around it ("Hinsichtlich der Ermüdung von Bauarbeitern lassen sich …").
     */
    @Test
    public void aQuestionWithOnlyLeadsIsAGapAndNoKeyPoint() {
        String heat = "Wie unterstützen Wearables die Früherkennung von Hitzestress?";
        String fatigue = "Welche Korrelation besteht zwischen biometrischen Daten und der Ermüdung von Bauarbeitern?";
        PassageLookup stock = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("h1", "sichere-arbeit", "https://www.sicherearbeit.at/wearables",
                        "Wearables können Temperaturabweichungen erkennen und Warnungen senden.", "FACHPRESSE", "AT"),
                new PassageLookup.Passage("h2", "compdocs", "https://www.compdocs.de/blog/wearables",
                        "Temperatursensoren überwachen die Körperkerntemperatur und warnen vor Überhitzung.",
                        "HERSTELLER_HANDEL", "DE"),
                new PassageLookup.Passage("l1", "dguv", "https://forum.dguv.de/wearables",
                        "Körpergetragene Sensoren erfassen physiologische Kenngrößen.", "BEHOERDE", "DE"),
                new PassageLookup.Passage("l2", "mokosmart", "https://www.mokosmart.com/de/iot",
                        "Intelligente Geräte überwachen den Status der Arbeiter.", "HERSTELLER_HANDEL", "OHNE")));
        SectionPlan.Section section = section("abschnitt-2-2", "Überwachung von Hitze und Erschöpfung", 400,
                Arrays.asList(ev("h1", "sichere-arbeit", "f13"), ev("h2", "compdocs", "f13")),
                Arrays.asList(ev("l1", "dguv", "f14"), ev("l2", "mokosmart", "f14")),
                Arrays.asList(q("f13", heat, QuestionEvidence.LABEL_DIRECT),
                        q("f14", fatigue, QuestionEvidence.LABEL_LEAD)),
                Collections.<SectionPlan.Contradiction>emptyList());

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "Gefährdungen", stock, options());

        // until the book run of 10.12.2026 its leads stood under the section's title as a second key point, with half
        // of the section's words, and stayed in the pack: the writer wrote a paragraph from them all the same
        assertEquals("the open question is no key point, and its leads make none",
                Collections.singletonList(heat), prepared.assignment.getKeyPoints());
        assertEquals(Collections.singletonList(Arrays.asList(1, 2)), prepared.assignment.getKeyPointPassages());
        assertEquals("its leads are not handed to the writer", Arrays.asList("h1", "h2"),
                passageIds(prepared.assignment.getPassages()));
        assertEquals(2, prepared.leadsLeftOut);
        assertEquals("the question stays a gap, so it reaches the open questions", 1, prepared.gaps.size());
        assertEquals(WrittenSection.Gap.Kind.NUR_HINWEISE, prepared.gaps.get(0).getKind());
        assertEquals("f14", prepared.gaps.get(0).getQuestionId());
        assertEquals(fatigue, prepared.gaps.get(0).getText());
        String prompt = SectionWriterPrompt.first(prepared.assignment).get(1).getContent();
        assertFalse("the writer is not asked a question nothing answers", prompt.contains(fatigue));
        assertFalse(prompt, prompt.contains("Körpergetragene Sensoren") || prompt.contains("only leads"));

        // a lead that serves the answered question stays, behind its direct evidence and marked as what it is; a lead
        // that serves both questions stays for the answered one
        SectionPlan.Section mixed = section("abschnitt-2-2", "Überwachung von Hitze und Erschöpfung", 400,
                Collections.singletonList(ev("h1", "sichere-arbeit", "f13")),
                Arrays.asList(ev("h2", "compdocs", "f13"), ev("l1", "dguv", "f13", "f14"),
                        ev("l2", "mokosmart", "f14")),
                Arrays.asList(q("f13", heat, QuestionEvidence.LABEL_DIRECT),
                        q("f14", fatigue, QuestionEvidence.LABEL_LEAD)),
                Collections.<SectionPlan.Contradiction>emptyList());
        PlanSectionWriter.Prepared kept = PlanSectionWriter.prepare(mixed, "Gefährdungen", stock, options());
        assertEquals(Collections.singletonList(heat), kept.assignment.getKeyPoints());
        assertEquals(Arrays.asList("h1", "h2", "l1"), passageIds(kept.assignment.getPassages()));
        assertEquals(Collections.singletonList(Arrays.asList(1, 2, 3)), kept.assignment.getKeyPointPassages());
        assertTrue(kept.assignment.getPassages().get(1).getNote().startsWith(PlanSectionWriter.NOTE_LEAD + "; a "
                + "maker or seller speaks"));
        assertEquals(PlanSectionWriter.NOTE_LEAD, kept.assignment.getPassages().get(2).getNote());
        assertEquals(1, kept.leadsLeftOut);
        assertEquals(1, kept.gaps.size());
        assertEquals(WrittenSection.Gap.Kind.NUR_HINWEISE, kept.gaps.get(0).getKind());
        assertEquals("f14", kept.gaps.get(0).getQuestionId());

        // the plan took the question's only lead out, because its text is direct evidence of another section
        // (SectionPlanner): the question has only leads all the same, and nothing says the stock has no text
        SectionPlan.Section toldElsewhere = section("abschnitt-2-2", "Überwachung von Hitze und Erschöpfung", 400,
                Arrays.asList(ev("h1", "sichere-arbeit", "f13"), ev("h2", "compdocs", "f13")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("f13", heat, QuestionEvidence.LABEL_DIRECT),
                        q("f14", fatigue, QuestionEvidence.LABEL_LEAD)),
                Collections.<SectionPlan.Contradiction>emptyList());
        PlanSectionWriter.Prepared elsewhere = PlanSectionWriter.prepare(toldElsewhere, "Gefährdungen", stock,
                options());
        assertEquals(1, elsewhere.gaps.size());
        assertEquals(WrittenSection.Gap.Kind.NUR_HINWEISE, elsewhere.gaps.get(0).getKind());
        assertEquals("f14", elsewhere.gaps.get(0).getQuestionId());
        assertEquals("no false reason behind it", fatigue, elsewhere.gaps.get(0).getText());
        assertEquals(0, elsewhere.leadsLeftOut);
        assertEquals(Collections.singletonList(heat), elsewhere.assignment.getKeyPoints());

        // no question of the section has direct evidence: without the question there would be no key point at all,
        // so it stays one that says what it is, as before
        SectionPlan.Section onlyLeads = section("abschnitt-4-2", "Kosten-Nutzen-Analyse", 400,
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(ev("l1", "dguv", "f14"), ev("l2", "mokosmart", "f14")),
                Collections.singletonList(q("f14", fatigue, QuestionEvidence.LABEL_LEAD)),
                Collections.<SectionPlan.Contradiction>emptyList());
        PlanSectionWriter.Prepared open = PlanSectionWriter.prepare(onlyLeads, "Praxis", stock, options());
        assertEquals(Collections.singletonList(fatigue + PlanSectionWriter.LEAD_POINT),
                open.assignment.getKeyPoints());
        assertEquals(Collections.singletonList(Arrays.asList(1, 2)), open.assignment.getKeyPointPassages());
        assertEquals(WrittenSection.Gap.Kind.NUR_HINWEISE, open.gaps.get(0).getKind());
        assertEquals("nothing is left out where nothing else could be written", 0, open.leadsLeftOut);
        assertEquals(PlanSectionWriter.NOTE_LEAD, open.assignment.getPassages().get(0).getNote());
    }

    // ---------------------------------------------------------- the book run of 10.12.2026, section 1.1

    static final String SENSORS = "Welche Sensortypen sind für die Detektion von Umgebungsgefahren in Wearables "
            + "relevant?";
    static final String PRINCIPLES = "Welche physikalischen Messprinzipien nutzen Wearables zur Erfassung von "
            + "Körperparametern auf Baustellen?";
    /** What the test's writer answers in the first and in the second call of the section. */
    static final String PART_ONE = "Sensoren überwachen physische Risiken wie Lärm, Vibrationen und Strahlung [1].";
    static final String PART_TWO = "Sensoren erfassen die Luftfeuchtigkeit und den CO2-Gehalt der Luft [1].";

    /**
     * The stock of section 1.1 "Sensorische Grundlagen": six passages of direct evidence for the question on sensor
     * types (the run's report: "Belegt: 6 (4 Quellen)") and two of the twelve leads of the question on measuring
     * principles, which the book lists as open. The run's passages are not in its folder; these are worded by the
     * test after sentences of that section.
     */
    static PassageLookup sensorStock() {
        return PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("d1", "eu-osha", "https://healthy-workplaces.osha.europa.eu/brief",
                        "Sensoren überwachen physische Risiken wie Lärm, Vibrationen, Strahlung oder Beleuchtung.",
                        "BEHOERDE_UNFALLVERSICHERUNG", ""),
                new PassageLookup.Passage("d2", "sichere-arbeit", "https://www.sicherearbeit.at/wearables",
                        "Sensoren erfassen die Luftfeuchtigkeit, den CO2-Gehalt oder die Konzentration von "
                                + "Schadstoffen in der Luft.", "FACHPRESSE", ""),
                new PassageLookup.Passage("d3", "sichere-arbeit", "https://www.sicherearbeit.at/wearables",
                        "Lärmpegelmessungen bestimmen die Lärmbelastung in der Arbeitsumgebung.", "FACHPRESSE", ""),
                new PassageLookup.Passage("d4", "sichere-arbeit", "https://www.sicherearbeit.at/wearables",
                        "GPS-Tracking und Geofencing lösen Warnungen aus, wenn Beschäftigte gefährliche Gebiete "
                                + "betreten.", "FACHPRESSE", ""),
                new PassageLookup.Passage("d5", "dguv", "https://forum.dguv.de/wearables",
                        "Beschleunigungssensoren erkennen Lageveränderungen und damit Stürze.",
                        "BEHOERDE_UNFALLVERSICHERUNG", ""),
                new PassageLookup.Passage("d6", "bsi", "https://www.bsi.bund.de/siwamed.pdf",
                        "Sensoren messen die Körpertemperatur und die Temperatur der Umgebung.",
                        "BEHOERDE_UNFALLVERSICHERUNG", ""),
                new PassageLookup.Passage("l1", "bsi", "https://www.bsi.bund.de/siwamed.pdf",
                        "Die Verkaufszahlen der Geräte, die den Blutsauerstoffgehalt bestimmen, haben sich 2021 "
                                + "nahezu verdoppelt (+99 Prozent).", "BEHOERDE_UNFALLVERSICHERUNG", ""),
                new PassageLookup.Passage("l2", "dguv", "https://forum.dguv.de/wearables",
                        "Fitnesstracker messen Schritte, Kalorien und die Herzfrequenz.",
                        "BEHOERDE_UNFALLVERSICHERUNG", "")));
    }

    static SectionPlan.Section sensors() {
        return section("abschnitt-1-1", "Sensorische Grundlagen", 505,
                Arrays.asList(ev("d1", "eu-osha", "f2"), ev("d2", "sichere-arbeit", "f2"),
                        ev("d3", "sichere-arbeit", "f2"), ev("d4", "sichere-arbeit", "f2"), ev("d5", "dguv", "f2"),
                        ev("d6", "bsi", "f2")),
                Arrays.asList(ev("l1", "bsi", "f1"), ev("l2", "dguv", "f1")),
                Arrays.asList(q("f1", PRINCIPLES, QuestionEvidence.LABEL_LEAD),
                        q("f2", SENSORS, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
    }

    /**
     * A writer that answers the call that shows passage d1 with {@link #PART_ONE}, any other with {@link #PART_TWO}.
     * It tells by words of the passage the written sentence leaves out: the second call shows that sentence too.
     */
    static Scripted sensorWriter() {
        return new Scripted(messages -> MainModelChatResult.ok(messages.get(1).getContent().contains("Strahlung oder "
                + "Beleuchtung") ? PART_ONE : PART_TWO));
    }

    static List<String> prompts(Scripted writer) {
        List<String> prompts = new ArrayList<String>();
        for (List<ChatMessage> request : writer.requests) {
            prompts.add(request.get(request.size() - 1).getContent());
        }
        return prompts;
    }

    /**
     * Section 1.1 had 505 planned words and was written in two calls of 253. The second call went to a key point
     * under the section's title that held nothing but the leads of the open question F001; it brought the sales
     * figures of a consumer function ("+99 Prozent") into a book on construction sites. Now both calls go to the
     * question the passages answer, and the open question still reaches the list of open questions as a gap.
     */
    @Test
    public void inASectionWithAnAnsweredQuestionTheLeadsOfAnOpenOneAreNotWritten() throws Exception {
        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(sensors(), "Technologien und Sensortypen",
                sensorStock(), options());

        assertEquals("both calls of the section go to the answered question", Arrays.asList(SENSORS,
                SENSORS + PlanSectionWriter.MORE_POINT), prepared.assignment.getKeyPoints());
        assertEquals(Arrays.asList(Arrays.asList(1, 3, 5), Arrays.asList(2, 4, 6)),
                prepared.assignment.getKeyPointPassages());
        assertEquals(Arrays.asList("d1", "d2", "d3", "d4", "d5", "d6"),
                passageIds(prepared.assignment.getPassages()));
        assertEquals(2, prepared.leadsLeftOut);
        assertEquals(1, prepared.gaps.size());
        assertEquals(WrittenSection.Gap.Kind.NUR_HINWEISE, prepared.gaps.get(0).getKind());
        assertEquals("f1", prepared.gaps.get(0).getQuestionId());
        assertEquals(PRINCIPLES, prepared.gaps.get(0).getText());

        Scripted writer = sensorWriter();
        WrittenSection written = new PlanSectionWriter(writer, null, sensorStock(), new SentenceVerdicts(), null,
                options(), CLOCK, null).write(plan(sensors()), sensors());

        assertEquals(WrittenSection.Status.OK, written.getStatus());
        assertEquals(PART_ONE + "\n\n" + PART_TWO.replace("[1]", "[2]"), written.getText());
        assertEquals(2, written.count("schreibAufrufe"));
        assertEquals(6, written.count("belegt"));
        assertEquals("the leads of the open question were not handed over", 0, written.count("hinweise"));
        assertEquals(2, written.count("hinweiseAusgelassen"));
        assertEquals(2, written.count("kernpunkte"));
        assertEquals(PlanSectionWriter.VERSION, written.getVersion());
        boolean open = false;
        for (WrittenSection.Gap gap : written.getGaps()) {
            open |= gap.getKind() == WrittenSection.Gap.Kind.NUR_HINWEISE && "f1".equals(gap.getQuestionId());
        }
        assertTrue("the open question is recorded with the section", open);
        for (String prompt : prompts(writer)) {
            assertFalse(prompt, prompt.contains("Verkaufszahlen") || prompt.contains("Fitnesstracker")
                    || prompt.contains("only leads") || prompt.contains(PRINCIPLES));
        }
    }

    /**
     * The second call of a section knows the first: its place, the plan of all key points and the text so far, with
     * the order to continue it. Section 3.2 of the book of 10.12.2026 was written in two calls that each read "You
     * write one section"; its third paragraph opened "Die Einbindung des Betriebsrats … basiert maßgeblich auf dem
     * Mitbestimmungsrecht gemäß § 87 Abs. 1 Nr. 6 BetrVG" after two paragraphs on exactly that.
     */
    @Test
    public void theSecondCallOfASectionReadsWhatTheFirstWrote() throws Exception {
        PartContextCriteria context = PlanSectionWriter.Options.defaults().getPartContext();
        assertTrue("on for the book run", context.isEnabled());
        assertEquals(PlanSectionWriter.PART_CONTEXT_CHARS, context.getSoFarChars());
        assertEquals(1500, PlanSectionWriter.PART_CONTEXT_CHARS);
        assertTrue("the other settings keep it", PlanSectionWriter.Options.defaults().withTopUp(false)
                .withLanguage("en").withCheckBundled(true).getPartContext().isEnabled());
        assertFalse(options().withPartContext(null).getPartContext().isEnabled());

        Scripted writer = sensorWriter();
        WrittenSection written = new PlanSectionWriter(writer, null, sensorStock(), new SentenceVerdicts(), null,
                options(), CLOCK, null).write(plan(sensors()), sensors());
        assertEquals(WrittenSection.Status.OK, written.getStatus());
        List<String> prompts = prompts(writer);
        assertEquals(2, prompts.size());
        String first = prompts.get(0);
        assertTrue(first, first.contains("SECTION PLAN (the section is written in 2 parts, this is part 1):\n- "
                + SENSORS + " - this part\n- " + SENSORS + PlanSectionWriter.MORE_POINT + " - a later part\n"));
        assertFalse(first, first.contains("SECTION TEXT SO FAR"));
        assertTrue(first, first.contains("Do not conclude or summarise: a later part continues the section."));
        String second = prompts.get(1);
        assertTrue(second, second.contains("SECTION PLAN (the section is written in 2 parts, this is part 2):\n- "
                + SENSORS + " - already written\n- " + SENSORS + PlanSectionWriter.MORE_POINT + " - this part\n"));
        assertTrue(second, second.contains("SECTION TEXT SO FAR (already written, its citations left out; the reader "
                + "has just read it):\n\"\"\"Sensoren überwachen physische Risiken wie Lärm, Vibrationen und "
                + "Strahlung.\"\"\"\n"));
        assertTrue(second, second.contains("Continue directly after SECTION TEXT SO FAR: do not introduce the section "
                + "or its subject again"));
        assertFalse("the text so far stands in for the digest of the part before", second.contains("PREVIOUS "
                + "SECTION"));

        // switched off, the calls are those of the book of 10.12.2026: each writes "the section" and the second gets
        // the last sentences of the first as if they were another section's
        Scripted alone = sensorWriter();
        WrittenSection before = new PlanSectionWriter(alone, null, sensorStock(), new SentenceVerdicts(), null,
                options().withPartContext(PartContextCriteria.off()), CLOCK, null).write(plan(sensors()), sensors());
        assertEquals(written.getText(), before.getText());
        List<String> old = prompts(alone);
        assertEquals(2, old.size());
        for (String prompt : old) {
            assertFalse(prompt, prompt.contains("SECTION PLAN") || prompt.contains("SECTION TEXT SO FAR"));
            assertTrue(prompt, prompt.contains("Key points:\n- " + SENSORS));
        }
        assertTrue(old.get(1), old.get(1).contains("PREVIOUS SECTION (digest, do not repeat it):\nSensoren "
                + "überwachen physische Risiken"));
    }

    /**
     * The text so far costs the context of the part that reads it. A later part with a full pack, ten passages of
     * 1,500 characters, and 300 words written before it stood at the writer's context with its answer when it read
     * 2,500 characters of them (the review of 10.12.2026 measured 8,192 of 8,192 by the house estimate, without a
     * note on a speaker or a line of the writing memory). It reads the end of the text, about 200 words, and keeps
     * room. The passages and the first part are filler of the test.
     */
    @Test
    public void aLaterPartWithAFullPackKeepsRoomInTheWritersContext() throws Exception {
        PlanSectionWriter.Options options = options();
        StringBuilder filler = new StringBuilder();
        while (filler.length() < options.getPassageChars()) {
            filler.append("Sensoren am Körper messen Lärm, Staub und Erschütterungen im laufenden Betrieb. ");
        }
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (int i = 1; i <= 2 * options.getPassagesPerCall(); i++) {
            passages.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www.quelle-" + i + ".example/a",
                    "Passage " + i + ". " + filler, "FACHPRESSE", ""));
            evidence.add(ev("d" + i, "quelle-" + i, "f2"));
        }
        SectionPlan.Section section = section("abschnitt-1-1", "Sensorische Grundlagen",
                2 * options.getWordsPerCall(), evidence, Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("f2", SENSORS, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        StringBuilder partOne = new StringBuilder();
        for (int i = 1; i <= 30; i++) {
            partOne.append(i == 1 ? "" : " ").append("Am Messpunkt ").append(i).append(" erfasst ein Sensor im "
                    + "Betrieb Lärm, Staub und Erschütterungen [1].");
        }
        Scripted writer = new Scripted(messages -> MainModelChatResult.ok(messages.get(messages.size() - 1)
                .getContent().contains("SECTION TEXT SO FAR") ? PART_TWO : partOne.toString()));

        WrittenSection written = new PlanSectionWriter(writer, null, PassageLookup.of(passages),
                new SentenceVerdicts(), null, options, CLOCK, null).write(plan(section), section);

        assertEquals(WrittenSection.Status.OK, written.getStatus());
        // the first call of the second part (a part may take a continuation)
        int call = 0;
        while (call < writer.requests.size() - 1 && !prompts(writer).get(call).contains("SECTION TEXT SO FAR")) {
            call++;
        }
        String second = prompts(writer).get(call);
        assertTrue("a full pack", second.contains("[" + options.getPassagesPerCall() + "]"));
        int from = second.indexOf("SECTION TEXT SO FAR");
        assertTrue(second, from >= 0);
        String soFar = second.substring(second.indexOf("\"\"\"", from) + 3, second.indexOf("\"\"\"\n", from));
        assertTrue("the end of the first part, not all of its " + partOne.length() + " characters: "
                + soFar.length(), soFar.startsWith("[...] ") && soFar.length() <= PlanSectionWriter.PART_CONTEXT_CHARS
                + 6 && soFar.length() > PlanSectionWriter.PART_CONTEXT_CHARS / 2);
        int tokens = SectionWriterPrompt.estimatedTokens(writer.requests.get(call)) + options.getAnswerTokens();
        // 250 tokens of room for what this prompt does not hold: notes on speakers, lines of the writing memory
        assertTrue("prompt and answer of the later part: " + tokens + " of " + PlanSectionWriter.CONTEXT_TOKENS,
                tokens <= PlanSectionWriter.CONTEXT_TOKENS - 250);
    }

    /**
     * The notes of a pack of seller passages (job B4, 11.12.2026): with the long example in every note (version 8 at
     * first) the later part of ten seller passages came to 8,884 tokens of a context of 8,192, with the note of
     * version 6 to 8,307, while the brief leaves 250 tokens for such notes. The note shows only the two places with
     * the name, its passage's text makes room for it, and what the places mean the brief says once: the part holds
     * the line and keeps room for lines of the writing memory.
     */
    @Test
    public void aPackOfSellerPassagesCarriesShortNotesAndTheSpeakerLineOnce() throws Exception {
        LaterPart plain = laterPart("FACHPRESSE");
        LaterPart sellers = laterPart("HERSTELLER_HANDEL");
        int passages = options().getPassagesPerCall();
        assertFalse(plain.prompt, plain.prompt.contains(PlanSectionWriter.SPEAKER_LINE_DE.trim()));
        assertEquals("the line once", 1, sellers.prompt.split(java.util.regex.Pattern.quote(
                PlanSectionWriter.SPEAKER_LINE_DE.trim()), -1).length - 1);
        assertTrue(sellers.prompt, sellers.prompt.contains("(source Solarhaendler-20; direct evidence; a maker or "
                + "seller speaks: name it in every sentence that takes a claim from here: „… laut Solarhaendler-20 …“ "
                + "or „…, so Solarhaendler-20.“)"));
        assertFalse("not the long form in each note", sellers.prompt.contains("after the verb ("));
        // the notes take their room from their passages' texts; the line (about 75 tokens) comes out of the 250
        assertTrue("notes and line: " + (sellers.tokens - plain.tokens) + " tokens",
                sellers.tokens - plain.tokens <= 100);
        assertTrue("prompt and answer of the later part: " + sellers.tokens + " of "
                + PlanSectionWriter.CONTEXT_TOKENS, sellers.tokens <= PlanSectionWriter.CONTEXT_TOKENS - 150);
    }

    /** A note on a speaker takes its length from its passage's text, so a full pack stays as long as one without. */
    @Test
    public void aSpeakersNoteTakesItsRoomFromItsPassage() {
        PlanSectionWriter.Options options = options();
        StringBuilder filler = new StringBuilder();
        while (filler.length() < 2 * options.getPassageChars()) {
            filler.append("Sensoren am Körper messen Lärm, Staub und Erschütterungen im laufenden Betrieb. ");
        }
        List<PassageLookup.Passage> passages = Arrays.asList(
                new PassageLookup.Passage("d1", "quelle-1", "https://www.solarhaendler.de/ratgeber", filler.toString(),
                        "HERSTELLER_HANDEL", ""),
                new PassageLookup.Passage("d2", "quelle-2", "https://www.fachblatt.de/a", filler.toString(),
                        "FACHPRESSE", ""),
                new PassageLookup.Passage("d3", "quelle-3", "https://www.solarladen.de/b", "Kurz und klar [x].",
                        "HERSTELLER_HANDEL", ""));
        List<SectionPlan.Evidence> evidence = Arrays.asList(ev("d1", "quelle-1", "f2"), ev("d2", "quelle-2", "f2"),
                ev("d3", "quelle-3", "f2"));
        SectionPlan.Section section = section("abschnitt-1-1", "Sensorische Grundlagen", 300, evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("f2", SENSORS, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        List<EvidencePassage> pack = PlanSectionWriter.prepare(section, "Technik", PassageLookup.of(passages), options)
                .assignment.getPassages();
        String note = pack.get(0).getNote().substring(PlanSectionWriter.NOTE_DIRECT.length());
        assertTrue(note, note.contains("speaks"));
        assertTrue(pack.get(0).getText().length() + " + " + note.length(),
                pack.get(0).getText().length() + note.length() <= options.getPassageChars());
        assertTrue(pack.get(0).getText().length() > options.getPassageChars() / 2);
        assertEquals("no note, the whole cut", PlanSectionWriter.cut(filler.toString(), options.getPassageChars()),
                pack.get(1).getText());
        assertEquals("a short passage keeps its text", "Kurz und klar [x].", pack.get(2).getText());
    }

    /**
     * Package C puts a section's direct evidence into the order in which the evidence check reads it before the
     * writer's cut (PR 296, 11.12.2026). Twenty seller passages of one Austrian host, ten of them short, and ten full
     * ones of ten further Austrian hosts: the plan's order gives the later part the short ones, the reading order the
     * full ones, each with its notes on the speaker and on another legal space. With only the speaker's note taken
     * from the text that part came to 8,250 tokens of 8,192 (the review of the merge); every note takes its room from
     * its passage's text now, so it stays inside the writer's context (8,088 when this was written; the brief's lines
     * on speakers and on the legal space leave less room for lines of the writing memory than a pack without them).
     */
    @Test
    public void sellerPassagesTheReadingOrderSeatsStayInsideTheWritersContext() throws Exception {
        PlanSectionWriter.Options options = options();
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        for (int i = 1; i <= 30; i++) {
            String host = i <= 20 ? "photovoltaik-fachhandel-wien.at" : "solarhaendler-" + i + ".at";
            String text = i <= 10 || i > 20 ? "Passage " + i + ". " + filler(options)
                    : "Passage " + i + ". Sensoren messen Lärm im Betrieb.";
            passages.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www." + host + "/seite-" + i, text,
                    "HERSTELLER_HANDEL", "AT"));
        }
        SectionPlan.Section section = sellerSection(passages, options);
        List<List<Integer>> read = SectionWriter.boundNumbers(PlanSectionWriter.prepare(section, "Technik",
                PassageLookup.of(passages), options).assignment);
        List<List<Integer>> planned = SectionWriter.boundNumbers(PlanSectionWriter.prepare(section, "Technik",
                PassageLookup.of(passages), options.withReadingOrder(false)).assignment);
        assertFalse("the reading order moves the cut: " + read + " vs " + planned, read.equals(planned));

        LaterPart inReading = laterPart(passages, options);
        LaterPart inPlan = laterPart(passages, options.withReadingOrder(false));
        assertTrue("the reading order gives the later part the full passages: " + inReading.tokens + " vs "
                + inPlan.tokens, inReading.tokens > inPlan.tokens + 1000);
        assertTrue("prompt and answer of the later part: " + inReading.tokens + " of "
                + PlanSectionWriter.CONTEXT_TOKENS, inReading.tokens <= PlanSectionWriter.CONTEXT_TOKENS);
    }

    /**
     * The line on speakers goes with a passage whose note says who speaks: where the reading order (or the plan's cut)
     * leaves every seller's passage out of what the writer is given, the brief has no such line (the review of the
     * merge of PR 296).
     */
    @Test
    public void noSpeakerLineWhereTheCutLeavesNoSellersPassage() throws Exception {
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (int i = 1; i <= 5; i++) {
            passages.add(hosted("p" + i, "presse.example", "FACHPRESSE"));
        }
        for (int i = 6; i <= 10; i++) {
            passages.add(hosted("p" + i, "shop" + i + ".example", "HERSTELLER_HANDEL"));
        }
        for (int i = 11; i <= 15; i++) {
            passages.add(hosted("p" + i, "amt" + i + ".example", "BEHOERDE_UNFALLVERSICHERUNG"));
        }
        for (PassageLookup.Passage p : passages) {
            evidence.add(ev(p.getPassageId(), p.getSourceId(), "q1"));
        }
        SectionPlan.Section section = section("s1", "Lärm", 400, evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        Scripted writer = new Scripted(m -> MainModelChatResult.ok("Tempo 30 senkt den Lärm [1]."));
        new PlanSectionWriter(writer, null, PassageLookup.of(passages), new SentenceVerdicts(), null, options(), CLOCK,
                null).write(plan(section), section);
        String prompt = prompts(writer).get(0);
        assertFalse(prompt, prompt.contains("speaks: name it"));
        assertFalse("no note, no speaker line", prompt.contains(PlanSectionWriter.SPEAKER_LINE_DE.trim()));
        // in the plan's order the cut gives the writer the sellers, with the line
        Scripted planned = new Scripted(m -> MainModelChatResult.ok("Tempo 30 senkt den Lärm [1]."));
        new PlanSectionWriter(planned, null, PassageLookup.of(passages), new SentenceVerdicts(), null,
                options().withReadingOrder(false), CLOCK, null).write(plan(section), section);
        assertTrue(prompts(planned).get(0).contains(PlanSectionWriter.SPEAKER_LINE_DE.trim()));
    }

    // ------------------------------------------------------------------------- every call fits the writer's context

    /**
     * The four cases the review of the merge of PR 296 found over the writer's context, each now fitted by the
     * writer's check per call (the Architekt's decision of 12.12.2026). First: the repair of a later part of seller
     * passages with twelve findings, the whole pack with its notes plus the list, came to 8,892 tokens of 8,192.
     */
    @Test
    public void theRepairOfALaterPartWithTwelveFindingsFitsTheWritersContext() throws Exception {
        PlanSectionWriter.Options options = options();
        int perCall = options.getPassagesPerCall();
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        for (int i = 1; i <= 2 * perCall + 4; i++) {
            String host = i <= perCall + 4 ? "solarhaendler-1" : "solarhaendler-" + i;
            passages.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www." + host + ".de/ratgeber-" + i,
                    "Passage " + i + ". " + filler(options), "HERSTELLER_HANDEL", ""));
        }
        SectionPlan.Section section = sellerSection(passages, options);
        StringBuilder partOne = new StringBuilder();
        for (int i = 1; i <= 30; i++) {
            partOne.append(i == 1 ? "" : " ").append("Am Messpunkt ").append(i).append(" erfasst ein Sensor im "
                    + "Betrieb Lärm, Staub und Erschütterungen [1].");
        }
        StringBuilder bad = new StringBuilder();
        for (int i = 1; i <= 25; i++) {
            bad.append(i == 1 ? "" : " ").append("Im Jahr 20").append(10 + i)
                    .append(" erfassten Sensoren am Messpunkt ").append(100 + i)
                    .append(" laut einer Erhebung insgesamt ").append(300 + i)
                    .append(" Ereignisse mit Lärm, Staub und Erschütterungen im laufenden Betrieb der Anlage [2].");
        }
        Scripted writer = new Scripted(m -> {
            String last = m.get(m.size() - 1).getContent();
            return MainModelChatResult.ok(last.startsWith("A previous answer") ? PART_TWO
                    : last.contains("SECTION TEXT SO FAR") ? bad.toString() : partOne.toString());
        });
        List<String> log = new ArrayList<String>();
        WrittenSection written = new PlanSectionWriter(writer, null, PassageLookup.of(passages),
                new SentenceVerdicts(), null, options, CLOCK, log::add).write(plan(section), section);

        boolean repaired = false;
        for (String prompt : prompts(writer)) {
            repaired |= prompt.startsWith("A previous answer");
        }
        assertTrue("the later part gets its repair", repaired);
        assertEveryCallFitsAndKeepsTheFirstPassages(writer, section, passages, options);
        assertTrue(log.toString(), log.toString().contains("the repair call of part 2 of 2 did not fit the "
                + "writer's context of 8192 tokens"));
        assertTrue(written.getCounts().toString(), written.getCounts().get("kontextGekuerzt") >= 1);
        assertEquals(Integer.valueOf(0), written.getCounts().get("kontextZuGross"));
    }

    /**
     * Second: package C gives every key point of a part a turn, so a part of eleven key points with one passage each
     * holds eleven full passages, 9,062 tokens of 8,192 (9,060 without notes).
     */
    @Test
    public void aPartWithElevenKeyPointsFitsTheWritersContextAndKeepsEachKeyPointsPassage() throws Exception {
        PlanSectionWriter.Options options = options();
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        List<SectionPlan.Question> questions = new ArrayList<SectionPlan.Question>();
        for (int i = 1; i <= 22; i++) {
            passages.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www.solarhaendler-" + i
                    + ".de/ratgeber-" + i, "Passage " + i + ". " + filler(options), "HERSTELLER_HANDEL", ""));
            evidence.add(ev("d" + i, "quelle-" + i, "f" + i));
            questions.add(q("f" + i, "Welche Sensortypen der Gruppe " + i
                    + " erfassen Umgebungsgefahren am Arbeitsplatz?", QuestionEvidence.LABEL_DIRECT));
        }
        SectionPlan.Section section = section("abschnitt-1-1", "Sensorische Grundlagen", 900, evidence,
                Collections.<SectionPlan.Evidence>emptyList(), questions,
                Collections.<SectionPlan.Contradiction>emptyList());
        Scripted writer = laterPartWriter();
        WrittenSection written = new PlanSectionWriter(writer, null, PassageLookup.of(passages),
                new SentenceVerdicts(), null, options, CLOCK, null).write(plan(section), section);

        assertEquals("[[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11], [12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22]]",
                SectionWriter.boundNumbers(PlanSectionWriter.prepare(section, "Verkehr in der Stadt",
                        PassageLookup.of(passages), options).assignment).toString());
        assertEveryCallFitsAndKeepsTheFirstPassages(writer, section, passages, options);
        assertEquals("every passage is a key point's first: none is left out", Integer.valueOf(0),
                written.getCounts().get("kontextPassagenWeggelassen"));
        assertTrue(written.getCounts().get("kontextPassagenGekuerzt") > 0);
    }

    /**
     * Third: a later part of three questions with sellers of names of 20 to 28 letters, some of them Austrian, came
     * to 8,224 tokens and with two contradictions to 8,379 (job B4); seller names of 46 to 49 letters to 8,277. Since
     * the notes take their room from the passage text, the first call of the later part fits (8,117 and 8,166), and
     * it is its repair that is over (8,307 and 8,356): the check cuts that one.
     */
    @Test
    public void laterPartsWithLongSellerNamesAustrianNotesAndContradictionsFitTheWritersContext() throws Exception {
        PlanSectionWriter.Options options = options();
        String[] hosts = {"balkonkraftwerk-vergleich.de", "photovoltaik-fachhandel.at", "solaranlagen-ratgeber.de",
                "stecker-solar-shop.de", "energiespeicher-zentrale.at", "wechselrichter-direkt.de",
                "solarstrom-komplettset.de", "photovoltaik-grosshandel.at"};
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        List<SectionPlan.Question> questions = new ArrayList<SectionPlan.Question>();
        int n = 0;
        for (int qn = 1; qn <= 6; qn++) {
            questions.add(q("f" + qn, "Welche Sensortypen der Gruppe " + qn
                    + " erfassen Umgebungsgefahren in Wearables am Bau?", QuestionEvidence.LABEL_DIRECT));
            for (int k = 0; k < 6; k++) {
                n++;
                String host = hosts[(qn + k) % hosts.length];
                passages.add(new PassageLookup.Passage("d" + n, "quelle-" + n, "https://www." + host + "/seite-" + n,
                        "Passage " + n + ". " + filler(options), "HERSTELLER_HANDEL",
                        host.endsWith(".at") ? "AT" : ""));
                evidence.add(ev("d" + n, "quelle-" + n, "f" + qn));
            }
        }
        SectionPlan.Section plain = section("abschnitt-1-1", "Sensorische Grundlagen", 900, evidence,
                Collections.<SectionPlan.Evidence>emptyList(), questions,
                Collections.<SectionPlan.Contradiction>emptyList());
        SectionPlan.Section contradicted = section("abschnitt-1-1", "Sensorische Grundlagen", 900, evidence,
                Collections.<SectionPlan.Evidence>emptyList(), questions, Arrays.asList(
                        new SectionPlan.Contradiction("W1", "FRAGE", "f5", "quelle-25", "quelle-26", "WIDERSPRUCH"),
                        new SectionPlan.Contradiction("W2", "FRAGE", "f6", "quelle-31", "quelle-32", "WIDERSPRUCH")));
        for (SectionPlan.Section section : Arrays.asList(plain, contradicted)) {
            Scripted writer = laterPartWriter();
            List<String> log = new ArrayList<String>();
            new PlanSectionWriter(writer, null, PassageLookup.of(passages), new SentenceVerdicts(), null, options,
                    CLOCK, log::add).write(plan(section), section);
            assertEveryCallFitsAndKeepsTheFirstPassages(writer, section, passages, options);
            assertTrue(log.toString(), log.toString().contains("the repair call of part 2 of 2 did not fit the "
                    + "writer's context of 8192 tokens"));
        }

        int perCall = options.getPassagesPerCall();
        List<PassageLookup.Passage> named = new ArrayList<PassageLookup.Passage>();
        for (int i = 1; i <= 2 * perCall + 4; i++) {
            String host = i <= perCall + 4 ? "photovoltaik-fachgrosshandel-mitteldeutschland.de"
                    : "photovoltaik-fachgrosshandel-mitteldeutschland-" + i + ".de";
            named.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www." + host + "/ratgeber-" + i,
                    "Passage " + i + ". " + filler(options), "HERSTELLER_HANDEL", ""));
        }
        SectionPlan.Section section = sellerSection(named, options);
        Scripted writer = laterPartWriter();
        new PlanSectionWriter(writer, null, PassageLookup.of(named), new SentenceVerdicts(), null, options, CLOCK,
                null).write(plan(section), section);
        assertEveryCallFitsAndKeepsTheFirstPassages(writer, section, named, options);
    }

    /**
     * Fourth: the writing memory adds up to about 630 tokens (900 characters of lines, 600 of the previous section's
     * end, 400 of glossary; here at least 1,700 characters) to a later part that already holds a full pack of
     * Austrian seller passages with their notes (8,088 tokens). The memory lines go first: the later part's first
     * call loses only memory lines (its repair, with the list of findings on top, may cut passage texts too).
     */
    @Test
    public void aFullWritingMemoryOnAFullPackIsCutBeforeAnyPassage() throws Exception {
        PlanSectionWriter.Options options = options();
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        for (int i = 1; i <= 30; i++) {
            String host = i <= 20 ? "photovoltaik-fachhandel-wien.at" : "solarhaendler-" + i + ".at";
            String text = i <= 10 || i > 20 ? "Passage " + i + ". " + filler(options)
                    : "Passage " + i + ". Sensoren messen Lärm im Betrieb.";
            passages.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www." + host + "/seite-" + i, text,
                    "HERSTELLER_HANDEL", "AT"));
        }
        passages.add(new PassageLookup.Passage("v1", "vorher", "https://www.fachblatt.de/vorher",
                "Ein Text eines früheren Abschnitts.", "FACHPRESSE", ""));
        SectionPlan.Section target = sellerSection(passages.subList(0, 30), options);
        String[] bodies = {"Die Bundesnetzagentur (BNetzA) und der Verband der Elektrotechnik (VDE)",
                "Das Bundesamt für Sicherheit in der Informationstechnik (BSI) und die Physikalisch-Technische "
                        + "Bundesanstalt (PTB)",
                "Das Deutsche Institut für Normung (DIN) und die Deutsche Gesetzliche Unfallversicherung (DGUV)",
                "Der Technische Überwachungsverein (TÜV) und die Bundesanstalt für Arbeitsschutz und Arbeitsmedizin "
                        + "(BAuA)",
                "Die Internationale Elektrotechnische Kommission (IEC) und der Bundesverband Solarwirtschaft (BSW)"};
        StringBuilder earlier = new StringBuilder();
        for (int i = 1; i <= 12; i++) {
            earlier.append(i == 1 ? "" : " ").append(bodies[(i - 1) % bodies.length]).append(" prüfen am Standort ")
                    .append(i).append(" die Anlagen der Betreiber [1].");
        }
        List<WrittenSection.Citation> cited = new ArrayList<WrittenSection.Citation>();
        for (int i = 1; i <= 10; i++) {
            cited.add(new WrittenSection.Citation(i, "d" + i, "quelle-" + i, "Passage " + i + "."));
        }
        WrittenSection before = new WrittenSection("abschnitt-0", "Grundlagen der Messung", "Kapitel", 300,
                WrittenSection.Status.OK, "", earlier.toString(), earlier.toString().split("\\s+").length, cited, null,
                null, null, null, "m", "h", 1, 1L, 1L);
        List<SectionPlan.Section> sections = new ArrayList<SectionPlan.Section>();
        sections.add(section("abschnitt-0", "Grundlagen der Messung", 300,
                Collections.singletonList(ev("v1", "vorher", "f9")), Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("f9", "Wer prüft die Anlagen?", QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList()));
        sections.add(target);
        for (int s = 1; s <= 5; s++) {
            List<SectionPlan.Question> later = new ArrayList<SectionPlan.Question>();
            for (int k = 1; k <= 3; k++) {
                later.add(q("g" + s + k, "Welche Pflichten haben Betreiber von Anlagen der Klasse " + s + k
                        + " bei der Anmeldung?", QuestionEvidence.LABEL_NONE));
            }
            sections.add(section("abschnitt-" + (s + 1), "Pflichten der Betreiber, Teil " + s, 300,
                    Collections.<SectionPlan.Evidence>emptyList(), Collections.<SectionPlan.Evidence>emptyList(), later,
                    Collections.<SectionPlan.Contradiction>emptyList()));
        }
        SectionPlan plan = plan(sections.toArray(new SectionPlan.Section[0]));
        Scripted writer = laterPartWriter();
        List<String> log = new ArrayList<String>();
        WrittenSection written = new PlanSectionWriter(writer, null, PassageLookup.of(passages),
                new SentenceVerdicts(), null, options, CLOCK, log::add).write(plan, target,
                Collections.singletonList(before));

        String lines = String.join("\n", log);
        assertTrue("the memory is full: " + lines, written.getCounts().get("gedaechtnisZeilen") >= 3
                && lines.contains("writing memory left out"));
        Map<String, Integer> numbers = new LinkedHashMap<String, Integer>();
        for (PlanSectionWriter.Entry entry : PlanSectionWriter.prepare(target, "Kapitel", PassageLookup.of(passages),
                options).entries) {
            numbers.put(entry.passage.getPassageId(), entry.number);
        }
        WritingMemory.MemoryBlock memory = new WritingMemory(WritingMemory.Budget.defaults(), true).forSection(plan,
                target, Collections.singletonList(before), numbers);
        int glossary = String.join("; ", memory.getGlossary()).length();
        int size = memory.getText().length() + memory.getPreviousEnd().length() + glossary;
        assertTrue("about 630 tokens: " + memory.getText().length() + " + " + memory.getPreviousEnd().length() + " + "
                + glossary, size >= 1700 && glossary >= 300);
        assertTrue("the first part reads it", prompts(writer).get(0).contains("Folgt später, hier nicht "
                + "vorwegnehmen"));
        assertEveryCallFitsAndKeepsTheFirstPassages(writer, target, passages, options);
        java.util.regex.Matcher later = java.util.regex.Pattern.compile("the first call of part 2 of 2 did not fit "
                + "[^\n]*").matcher(lines);
        assertTrue(lines, later.find());
        assertTrue("the later part's first call loses memory lines only: " + later.group(),
                later.group().contains("memory lines; now ") && !later.group().contains("passages"));
        assertTrue(written.getCounts().toString(), written.getCounts().get("kontextGedaechtnisWeggelassen") > 0);
        assertEquals("no passage left out", Integer.valueOf(0), written.getCounts().get("kontextPassagenWeggelassen"));
    }

    /**
     * The review of the check (12.12.2026): the rewrite of one sentence shows every passage the sentence cites with
     * what the check found on it, and one that cites eleven Austrian seller passages, each found partly carried,
     * stated as a fact and of another legal space, came to 8,789 tokens (twelve to 9,529). It is fitted like the
     * writer's calls: the passages are cut to one length, none is left out, and the call goes out within the context.
     */
    @Test
    public void theRewriteOfASentenceCitingElevenPassagesFitsTheWritersContext() throws Exception {
        Scripted writer = elevenSellersWriter();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        WrittenSection written = writeElevenSellers(writer, options(), log);

        List<ChatMessage> eleven = null;
        for (List<ChatMessage> rewrite : writer.rewrites()) {
            if (rewrite.get(1).getContent().contains("[11] \"\"\"")) {
                eleven = rewrite;
            }
        }
        assertTrue("the sentence went back: " + log, eleven != null);
        // the answer budget of a rewrite, 300 tokens by default (Options.defaults)
        int tokens = SectionWriterPrompt.estimatedTokens(eleven) + 300;
        assertTrue(tokens + " of " + PlanSectionWriter.CONTEXT_TOKENS, tokens <= PlanSectionWriter.CONTEXT_TOKENS);
        for (int n = 1; n <= 11; n++) {
            assertTrue("no passage is left out: [" + n + "]", eleven.get(1).getContent().contains("[" + n
                    + "] \"\"\"Passage " + n + ". Sensoren"));
        }
        String lines = String.join("\n", log);
        assertTrue(lines, lines.contains("the rewrite call did not fit the writer's context of 8192 tokens"));
        assertTrue(written.getCounts().toString(), written.count("neuKontextGekuerzt") >= 1);
        assertEquals(0, written.count("neuKontextZuGross"));
    }

    /**
     * A rewrite that does not fit even with every cited passage at the floor (here with an answer budget of 4,096
     * tokens) is not sent: the sentence stays, the count says so, and it is no rewrite call.
     */
    @Test
    public void aRewriteThatDoesNotFitEvenAtTheFloorIsNotSentAndNoRewriteCall() throws Exception {
        Scripted writer = elevenSellersWriter();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        WrittenSection written = writeElevenSellers(writer, options().withRewriteTokens(4096), log);

        assertTrue("no rewrite went out", writer.rewrites().isEmpty());
        assertTrue(String.join("\n", log), String.join("\n", log).contains("a rewrite was not sent, its call does "
                + "not fit the writer's context; the sentence stays"));
        assertEquals(1, written.count("zurueck"));
        assertEquals(0, written.count("neuAufrufe"));
        assertEquals(1, written.count("neuKontextGekuerzt"));
        assertEquals(1, written.count("neuKontextZuGross"));
        assertTrue(written.getText(), written.getText().contains("[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11]"));
    }

    /** The writer of {@link #writeElevenSellers}: one sentence citing all eleven, a rewrite citing the first. */
    private static Scripted elevenSellersWriter() {
        String all = "Sensoren am Körper messen Lärm, Staub und Erschütterungen im laufenden Betrieb "
                + "[1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11].";
        return new Scripted(messages -> {
            if (PlanSectionWriter.REWRITE_SYSTEM.equals(messages.get(0).getContent())) {
                return MainModelChatResult.ok("{\"sentence\":\"Sensoren am Körper messen Lärm im Betrieb [1].\"}");
            }
            return MainModelChatResult.ok(messages.get(messages.size() - 1).getContent()
                    .contains("SECTION TEXT SO FAR") ? PART_TWO : all);
        });
    }

    /**
     * A section of eleven questions with one Austrian seller passage each, written in one call; the check finds every
     * pair partly carried, stated as a fact and of another legal space, with a reason of 320 characters.
     */
    private static WrittenSection writeElevenSellers(Scripted writer, PlanSectionWriter.Options options,
                                                     List<String> log) throws Exception {
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        List<SectionPlan.Question> questions = new ArrayList<SectionPlan.Question>();
        for (int i = 1; i <= 11; i++) {
            passages.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www.solarhaendler-" + i
                    + ".at/ratgeber-" + i, "Passage " + i + ". " + filler(options), "HERSTELLER_HANDEL", "AT"));
            evidence.add(ev("d" + i, "quelle-" + i, "f" + i));
            questions.add(q("f" + i, "Welche Sensortypen der Gruppe " + i
                    + " erfassen Umgebungsgefahren am Arbeitsplatz?", QuestionEvidence.LABEL_DIRECT));
        }
        SectionPlan.Section section = section("abschnitt-1-1", "Sensorische Grundlagen", 450, evidence,
                Collections.<SectionPlan.Evidence>emptyList(), questions,
                Collections.<SectionPlan.Contradiction>emptyList());
        StringBuilder reason = new StringBuilder("Die Passage nennt Sensoren am Körper, ");
        while (reason.length() < 320) {
            reason.append("aber nicht alle Gefahren, die der Satz aufzählt, und nicht den laufenden Betrieb; ");
        }
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Sensoren am Körper", new String[]{"TEILWEISE", "Sensoren am Körper messen Lärm",
                reason.toString(), "ALS_TATSACHE", "NICHT_GEKENNZEICHNET"});
        return new PlanSectionWriter(writer, checker(said), PassageLookup.of(passages), new SentenceVerdicts(), null,
                options, CLOCK, log::add).write(plan(section), section);
    }

    /**
     * The review of the check (12.12.2026): a part keeps each of its key points' first passage, so a part of twenty
     * or more key points stayed over the context even at the floor, and the plan lines of the other parts were never
     * cut. Now no part has more than eleven key points, and a part's call clips the other parts' plan lines before it
     * leaves out a passage: forty long questions of one passage each are written in four parts that fit.
     */
    @Test
    public void aSectionWithFortyLongQuestionsIsWrittenInPartsThatFitTheWritersContext() throws Exception {
        PlanSectionWriter.Options options = options();
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        List<SectionPlan.Question> questions = new ArrayList<SectionPlan.Question>();
        for (int i = 1; i <= 40; i++) {
            passages.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www.fachblatt-" + i
                    + ".de/bericht-" + i, "Passage " + i + ". " + filler(options), "FACHPRESSE", ""));
            evidence.add(ev("d" + i, "quelle-" + i, "f" + i));
            questions.add(q("f" + i, "Welche Sensortypen der Gruppe " + i + " erfassen auf Baustellen, in Werkhallen "
                    + "und in Lagern Umgebungsgefahren wie Lärm, Staub, Hitze, Kälte, Erschütterungen und giftige "
                    + "Gase, und wie zuverlässig melden sie diese Gefahren den Beschäftigten und der Aufsicht "
                    + "vor Ort?",
                    QuestionEvidence.LABEL_DIRECT));
        }
        SectionPlan.Section section = section("abschnitt-1-1", "Sensorische Grundlagen", 900, evidence,
                Collections.<SectionPlan.Evidence>emptyList(), questions,
                Collections.<SectionPlan.Contradiction>emptyList());
        Scripted writer = laterPartWriter();
        List<String> log = new ArrayList<String>();
        WrittenSection written = new PlanSectionWriter(writer, null, PassageLookup.of(passages),
                new SentenceVerdicts(), null, options, CLOCK, log::add).write(plan(section), section);

        assertTrue("four parts of ten key points", prompts(writer).get(0).contains("the section is written in 4 "
                + "parts"));
        assertEveryCallFitsAndKeepsTheFirstPassages(writer, section, passages, options);
        assertTrue(log.toString(), log.toString().contains("clipped the plan lines of the other parts"));
        assertEquals(Integer.valueOf(0), written.getCounts().get("kontextZuGross"));
        assertEquals("every passage is a key point's first", Integer.valueOf(0),
                written.getCounts().get("kontextPassagenWeggelassen"));
    }

    /** A writer that answers a later part (it reads the text so far) with {@link #PART_TWO}, a first part at length. */
    private static Scripted laterPartWriter() {
        StringBuilder partOne = new StringBuilder();
        for (int i = 1; i <= 30; i++) {
            partOne.append(i == 1 ? "" : " ").append("Am Messpunkt ").append(i).append(" erfasst ein Sensor im "
                    + "Betrieb Lärm, Staub und Erschütterungen [1].");
        }
        return new Scripted(messages -> MainModelChatResult.ok(messages.get(messages.size() - 1).getContent()
                .contains("SECTION TEXT SO FAR") ? PART_TWO : partOne.toString()));
    }

    /**
     * Every call of the section's writer (not a sentence's rewrite) fits the writer's context with its answer budget,
     * and shows the first passage of each key point it writes: those its plan marks "this part", or every key point
     * of a call that writes the whole section.
     */
    private static void assertEveryCallFitsAndKeepsTheFirstPassages(Scripted writer, SectionPlan.Section section,
                                                                    List<PassageLookup.Passage> passages,
                                                                    PlanSectionWriter.Options options) {
        SectionAssignment a = PlanSectionWriter.prepare(section, "Verkehr in der Stadt", PassageLookup.of(passages),
                options).assignment;
        Map<Integer, String> start = new HashMap<Integer, String>();
        for (EvidencePassage passage : a.getPassages()) {
            start.put(passage.getNumber(), passage.getText().substring(0, passage.getText().indexOf('.') + 1));
        }
        int calls = 0;
        synchronized (writer.requests) {
            for (List<ChatMessage> request : writer.requests) {
                if (PlanSectionWriter.REWRITE_SYSTEM.equals(request.get(0).getContent())) {
                    continue;
                }
                calls++;
                int tokens = SectionWriterPrompt.estimatedTokens(request) + options.getAnswerTokens();
                assertTrue("call " + calls + ": " + tokens + " of " + PlanSectionWriter.CONTEXT_TOKENS,
                        tokens <= PlanSectionWriter.CONTEXT_TOKENS);
                String prompt = request.get(1).getContent();
                boolean parts = prompt.contains("SECTION PLAN");
                for (int k = 0; k < a.getKeyPoints().size(); k++) {
                    String point = a.getKeyPoints().get(k);
                    boolean writes = parts ? prompt.contains("- " + point + " - this part\n")
                            : prompt.contains("- " + point + "\n");
                    List<Integer> bound = a.getKeyPointPassages().get(k);
                    if (!writes || bound.isEmpty()) {
                        continue;
                    }
                    assertTrue("call " + calls + ", key point " + (k + 1) + " keeps " + start.get(bound.get(0)),
                            prompt.contains("\"\"\"" + start.get(bound.get(0)) + " "));
                }
            }
        }
        assertTrue(calls > 0);
    }

    /** Prompt and answer of the first call of a section's second part, from two full packs of the given kind. */
    private LaterPart laterPart(String kind) throws Exception {
        PlanSectionWriter.Options options = options();
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        for (int i = 1; i <= 2 * options.getPassagesPerCall(); i++) {
            passages.add(new PassageLookup.Passage("d" + i, "quelle-" + i, "https://www.solarhaendler-" + i
                    + ".de/ratgeber", "Passage " + i + ". " + filler(options), kind, ""));
        }
        return laterPart(passages, options);
    }

    private static String filler(PlanSectionWriter.Options options) {
        StringBuilder filler = new StringBuilder();
        while (filler.length() < options.getPassageChars()) {
            filler.append("Sensoren am Körper messen Lärm, Staub und Erschütterungen im laufenden Betrieb. ");
        }
        return filler.toString();
    }

    /** A section of two parts whose one question has the given passages as direct evidence. */
    private static SectionPlan.Section sellerSection(List<PassageLookup.Passage> passages,
                                                     PlanSectionWriter.Options options) {
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (PassageLookup.Passage passage : passages) {
            evidence.add(ev(passage.getPassageId(), passage.getSourceId(), "f2"));
        }
        return section("abschnitt-1-1", "Sensorische Grundlagen", 2 * options.getWordsPerCall(), evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("f2", SENSORS, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
    }

    /** Prompt and answer of the first call of a section's second part. */
    private LaterPart laterPart(List<PassageLookup.Passage> passages, PlanSectionWriter.Options options)
            throws Exception {
        SectionPlan.Section section = sellerSection(passages, options);
        StringBuilder partOne = new StringBuilder();
        for (int i = 1; i <= 30; i++) {
            partOne.append(i == 1 ? "" : " ").append("Am Messpunkt ").append(i).append(" erfasst ein Sensor im "
                    + "Betrieb Lärm, Staub und Erschütterungen [1].");
        }
        Scripted writer = new Scripted(messages -> MainModelChatResult.ok(messages.get(messages.size() - 1)
                .getContent().contains("SECTION TEXT SO FAR") ? PART_TWO : partOne.toString()));
        new PlanSectionWriter(writer, null, PassageLookup.of(passages), new SentenceVerdicts(), null, options, CLOCK,
                null).write(plan(section), section);
        int call = 0;
        while (call < writer.requests.size() - 1 && !prompts(writer).get(call).contains("SECTION TEXT SO FAR")) {
            call++;
        }
        LaterPart part = new LaterPart();
        part.prompt = prompts(writer).get(call);
        part.tokens = SectionWriterPrompt.estimatedTokens(writer.requests.get(call)) + options.getAnswerTokens();
        return part;
    }

    private static final class LaterPart {
        String prompt;
        int tokens;
    }

    /**
     * Book run of 9.12.2026, section 1.3: "Nach Angaben des Herstellers Android … Nach Angaben des Herstellers
     * Lora-Wan …" in seven sentences in a row. The note's example was „nach Angaben des Herstellers“; the writer copied
     * it and put the name behind it, also for Google's documentation and for blogs.
     */
    @Test
    public void theNoteNamesTheSourceAndOffersNoRoleWord() {
        PassageLookup stock = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("a1", "android", "https://source.android.com/docs/core/interaction/sensors",
                        "Ein Beschleunigungsmesser meldet die Beschleunigung des Geräts entlang der drei "
                                + "Sensorachsen.", "HERSTELLER_HANDEL", "OHNE"),
                new PassageLookup.Passage("m1", "moko", "https://www.mokosmart.com/de/iot-in-construction/",
                        "MOKOSmart bietet BLE-Beacons für die Echtzeitpositionierung an.", "HERSTELLER_HANDEL",
                        "OHNE"),
                new PassageLookup.Passage("g1", "gpa", "https://arbeitundtechnik.gpa.at/beschlagwortet/wearables/",
                        "Wearables halten als Arbeitsutensilien Einzug in den Arbeitsalltag.", "VERBAND", "AT"),
                new PassageLookup.Passage("d1", "dguv", "https://forum.dguv.de/ausgabe-9-2020/wearables",
                        "Wearables sind häufig über Smartphones mit dem Internet verbunden.", "BEHOERDE", "DE")));
        SectionPlan.Section section = section("abschnitt-1-3", "Positions- und Bewegungserfassung", 400,
                Arrays.asList(ev("a1", "android", "f6"), ev("m1", "moko", "f6"), ev("g1", "gpa", "f6"),
                        ev("d1", "dguv", "f6")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("f6", "Welche Daten liefern Beschleunigungssensoren zur Sturzerkennung?",
                        QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "Technologien", stock, options());

        List<EvidencePassage> pack = prepared.assignment.getPassages();
        assertEquals("direct evidence; a maker or seller speaks: name it in every sentence that takes "
                + "a claim from here: „… laut Android …“ or „…, so Android.“",
                pack.get(0).getNote());
        assertEquals("the name as the source's own text writes it", "direct evidence; a maker or seller speaks: name "
                + "it in every sentence that takes a claim from here: „… laut MOKOSmart …“ or „…, so "
                + "MOKOSmart.“",
                pack.get(1).getNote());
        assertEquals("direct evidence; an association speaks: name it in every sentence that takes a "
                + "claim from here: „… laut GPA …“ or „…, so GPA.“; Austrian law: say where a rule holds, e.g. „in "
                + "Österreich“",
                pack.get(2).getNote());
        assertEquals("an authority has no interest of its own: no note", PlanSectionWriter.NOTE_DIRECT,
                pack.get(3).getNote());
        String prompt = SectionWriterPrompt.first(prepared.assignment).get(1).getContent();
        assertTrue("the name in the example is the name the pack shows", prompt.contains("(source Android; direct "
                + "evidence; a maker or seller speaks: name it in every sentence that takes a claim "
                + "from here: „… laut Android …“ or „…, so Android.“)"));
        assertTrue("the brief says once what the places mean", prompt.contains(PlanSectionWriter.SPEAKER_LINE_DE));
        assertFalse("no role word is offered to copy", prompt.contains("Hersteller"));
        assertFalse(prompt.contains("Anbieter"));
        assertFalse(prompt.contains("Verbands"));

        assertEquals("after the verb („… laut Android …“) or at the very end („…, so Android.“), one of the two, never "
                + "both together", PlanSectionWriter.speakerExample("HERSTELLER_HANDEL", "Android", true));
        assertEquals("in the middle (\"…, according to Android, …\") or at the very end (\"…, says Android.\"), one "
                + "of the two, never both together",
                PlanSectionWriter.speakerExample("HERSTELLER_HANDEL", " Android ", false));
        assertEquals("a source without a site has only its kind", "after the verb („… nach Angaben des Anbieters …“) "
                + "or at the very end („…, so der Anbieter.“), one of the two, never both together",
                PlanSectionWriter.speakerExample("HERSTELLER_HANDEL", "", true));
        assertEquals("after the verb („… nach Angaben des Verbands …“) or at the very end („…, so der Verband.“), one "
                + "of the two, never both together", PlanSectionWriter.speakerExample("VERBAND", null, true));
        assertEquals("its source is a maker or seller (Android), and the sentence states its claim as a fact: name "
                + "the maker or seller as the speaker in this sentence, after the verb („… laut Android …“) or at the "
                + "very end („…, so Android.“), one of the two, never both together",
                PlanSectionWriter.speakerFinding("HERSTELLER_HANDEL", "Android", true));
        String rewrite = PlanSectionWriter.rewritePrompt("German", "Positions- und Bewegungserfassung",
                "Ein Beschleunigungsmesser liefert Daten entlang der drei Sensorachsen [1].", "", "",
                Collections.singletonList("[1] x"), Collections.singletonList(pack.get(0)),
                PlanSectionWriter.speakerExample("HERSTELLER_HANDEL", "Android", true)).get(1).getContent();
        assertTrue(rewrite, rewrite.contains("When a maker, a seller or an association claims something, name it as "
                + "the speaker in this sentence, after the verb („… laut Android …“) or at the very end („…, so "
                + "Android.“), one of the two, never both together; the cited source is the speaker also of what its "
                + "text quotes from others; several speakers each get their own „laut“ or „so“; say where a rule of "
                + "another legal space holds."));
        assertFalse(rewrite, rewrite.contains("Hersteller"));
        String plain = PlanSectionWriter.rewritePrompt("German", "Tempo 30", "Der Satz [1].",
                Collections.singletonList("[1] x"), Collections.singletonList(pack.get(3))).get(1).getContent();
        assertTrue("no example where the sentence cites no such source", plain.contains("name it as the speaker in "
                + "this sentence; say where a rule of another legal space holds."));
        assertFalse(plain, plain.contains("Hersteller"));
    }

    @Test
    public void bothSidesOfAnOpenContradictionAreNotedAndComeFirst() {
        SectionPlan.Section section = section("abschnitt-t1", "Tempo 30", 400,
                Arrays.asList(ev("p1", "stadt-a", "q2"), ev("p2", "stadt-b", "q2"), ev("p4", "wien", "q2")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Arrays.asList(new SectionPlan.Contradiction("W1", "FRAGE", "q2", "stadt-b", "wien", "WIDERSPRUCH"),
                        new SectionPlan.Contradiction("W2", "THEMA", "t1", "stadt-a", "nirgends", "UNKLAR"),
                        new SectionPlan.Contradiction("W3", "FRAGE", "q-alt", "stadt-b", "wien", "WIDERSPRUCH")));

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "", lookup(), options());

        assertEquals("the contradiction's passages first", Collections.singletonList(Arrays.asList(2, 3, 1)),
                prepared.assignment.getKeyPointPassages());
        assertEquals(PlanSectionWriter.NOTE_DIRECT, prepared.assignment.getPassages().get(0).getNote());
        assertEquals(PlanSectionWriter.NOTE_DIRECT + "; " + PlanSectionWriter.NOTE_CONTRADICTION,
                prepared.assignment.getPassages().get(1).getNote());
        assertTrue(prepared.assignment.getPassages().get(2).getNote().endsWith(PlanSectionWriter.NOTE_CONTRADICTION));
        assertEquals("an old question id still finds both sources", 2, prepared.contradictions);
        assertEquals("a side without a passage", 1, prepared.contradictionsWithoutPassage);
        assertTrue(prepared.assignment.getBrief(), prepared.assignment.getBrief().endsWith("Some passages contradict "
                + "each other: present both views, each with its source."));
    }

    @Test
    public void aLongSectionWithFewKeyPointsIsSplitByItsPassages() {
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (int i = 1; i <= 12; i++) {
            passages.add(new PassageLookup.Passage("x" + i, "quelle-" + i, "Absatz " + i + ": Tempo 30 wirkt."));
            evidence.add(ev("x" + i, "quelle-" + i, "q1"));
        }
        SectionPlan.Section eight = section("s8", "Lärm", 1350, evidence.subList(0, 8),
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        PlanSectionWriter.Prepared split = PlanSectionWriter.prepare(eight, "", PassageLookup.of(passages),
                options());
        assertEquals("three calls wanted, two halves of four possible", Arrays.asList(Q1,
                Q1 + PlanSectionWriter.MORE_POINT), split.assignment.getKeyPoints());
        assertEquals(Arrays.asList(Arrays.asList(1, 3, 5, 7), Arrays.asList(2, 4, 6, 8)),
                split.assignment.getKeyPointPassages());

        SectionPlan.Section twelve = section("s12", "Lärm", 1350, evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        PlanSectionWriter.Prepared three = PlanSectionWriter.prepare(twelve, "", PassageLookup.of(passages),
                options());
        assertEquals(3, three.assignment.getKeyPoints().size());
        assertEquals(Arrays.asList(1, 5, 9), three.assignment.getKeyPointPassages().get(0));
        PlanSectionWriter.Prepared short_ = PlanSectionWriter.prepare(section("s", "Lärm", 400, evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList()), "", PassageLookup.of(passages), options());
        assertEquals("one call is enough", 1, short_.assignment.getKeyPoints().size());
    }

    /** A passage of the writer-pack tests: its source by host and kind. */
    private static PassageLookup.Passage hosted(String id, String host, String kind) {
        return new PassageLookup.Passage(id, "quelle-" + id, "https://" + host + "/" + id, "Absatz " + id
                + ": Tempo 30 senkt den Lärm.", kind, "DE");
    }

    private static List<Integer> given(PlanSectionWriter.Prepared prepared) {
        List<Integer> out = new ArrayList<Integer>();
        for (List<Integer> part : SectionWriter.boundNumbers(prepared.assignment)) {
            out.addAll(part);
        }
        return out;
    }

    /**
     * The writer sees 10 passages of a part; in the plan's order those were the first 10 of a question, and the
     * authority's passage at place 13 never reached it (book of 11.12.2026 at a context of 131,072 tokens: 16
     * official texts of direct evidence in the sections, none given). Now the pack is cut as the evidence check
     * reads: the stronger half (5) stays, behind it one seat per further host by tier, then the rest. The passages
     * are made up.
     */
    @Test
    public void theWriterIsGivenAKeyPointsEvidenceInTheOrderOfTheEvidenceCheck() {
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (int i = 1; i <= 12; i++) {
            passages.add(hosted("x" + i, "shop" + (i % 3) + ".example", "HERSTELLER_HANDEL"));
        }
        passages.add(hosted("x13", "www.amt.example", "BEHOERDE_UNFALLVERSICHERUNG"));
        passages.add(hosted("x14", "presse.example", "FACHPRESSE"));
        passages.add(hosted("x15", "shop9.example", "HERSTELLER_HANDEL"));
        for (PassageLookup.Passage passage : passages) {
            evidence.add(ev(passage.getPassageId(), passage.getSourceId(), "q1"));
        }
        SectionPlan.Section section = section("s1", "Lärm", 400, evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options());

        assertEquals("the first 5 stay; the authority, the trade press and the further shop take seats; the rest",
                Collections.singletonList(Arrays.asList(1, 2, 3, 4, 5, 13, 14, 15, 6, 7, 8, 9, 10, 11, 12)),
                prepared.assignment.getKeyPointPassages());
        assertEquals("the writer is given 10, in the pack's order", Arrays.asList(1, 2, 3, 4, 5, 6, 7, 13, 14, 15),
                given(prepared));
        Map<String, Integer> counts = prepared.handed();
        assertEquals(10, counts.get("belegeAnSchreiber").intValue());
        assertEquals(1, counts.get("ersteStufe").intValue());
        assertEquals(1, counts.get("ersteStufeAnSchreiber").intValue());
        assertEquals(1, counts.get("fragenMitBelegAnSchreiber").intValue());
        assertEquals("the pack keeps the plan's order and numbers", "x13",
                prepared.assignment.getPassages().get(12).getPassageId());

        PlanSectionWriter.Prepared all = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options().withPassagesPerCall(0));
        assertEquals(15, given(all).size());
        assertEquals("a writer that sees all keeps the plan's order", Collections.singletonList(Arrays.asList(1, 2,
                3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)), all.assignment.getKeyPointPassages());
        PlanSectionWriter.Prepared off = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options().withReadingOrder(false));
        assertEquals("switched off (a check that reads by nearness alone): the plan's order",
                Collections.singletonList(Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15)),
                off.assignment.getKeyPointPassages());
        assertEquals(0, off.handed().get("ersteStufeAnSchreiber").intValue());
    }

    /**
     * A long section's question is split into two halves written in two parts (every second passage). The halves
     * are ordered as one question: its stronger half (10 of the 20 the two parts read) stays, the five authorities
     * behind it take seats, and the norm body whose first passage is among the stronger half takes none. Ordered
     * half by half, the second half's norm body took a seat in the first half again and the fifth authority fell
     * out. The passages are made up.
     */
    @Test
    public void theHalvesOfALongSectionsQuestionAreOrderedAsOneQuestion() {
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (int i = 1; i <= 30; i++) {
            boolean norm = i == 2 || i == 11;
            boolean authority = i >= 13 && i <= 21 && i % 2 == 1;
            passages.add(hosted("d" + i, norm ? "norm.example" : authority ? "amt" + i + ".example"
                    : "shop" + (i % 2) + ".example", norm ? "GESETZ_NORM" : authority ? "BEHOERDE_UNFALLVERSICHERUNG"
                    : "HERSTELLER_HANDEL"));
            evidence.add(ev("d" + i, "quelle-d" + i, "q1"));
        }
        SectionPlan.Section section = section("s4", "Lärm", 900, evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options());

        assertEquals("two halves, two parts", 2, prepared.assignment.getKeyPoints().size());
        assertEquals(15, prepared.assignment.getKeyPointPassages().get(0).size());
        assertEquals(15, prepared.assignment.getKeyPointPassages().get(1).size());
        assertEquals("the 10 strongest, the 5 authorities, then the next 5", Arrays.asList(1, 2, 3, 4, 5, 6, 7, 8, 9,
                10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 21), new ArrayList<Integer>(new TreeSet<Integer>(
                given(prepared))));
        Map<String, Integer> counts = prepared.handed();
        assertEquals("both parts count", 20, counts.get("belegeAnSchreiber").intValue());
        assertEquals(7, counts.get("ersteStufe").intValue());
        assertEquals(7, counts.get("ersteStufeAnSchreiber").intValue());
    }

    /**
     * A passage that answers two questions can move the cut when the order changes: measured on the plan's order the
     * first question reads 3 of its passages, on the new order only 2. The order is made again on the reach the new
     * order gives, so the authority's seat stays inside the cut. The passages are made up.
     */
    @Test
    public void theCutIsMeasuredAgainWhenAPassageOfTwoQuestionsMovesIt() {
        List<PassageLookup.Passage> passages = Arrays.asList(hosted("a1", "shop1.example", "HERSTELLER_HANDEL"),
                hosted("b1", "shop2.example", "HERSTELLER_HANDEL"), hosted("s", "presse.example", "FACHPRESSE"),
                hosted("a3", "shop1.example", "HERSTELLER_HANDEL"),
                hosted("a4", "amt.example", "BEHOERDE_UNFALLVERSICHERUNG"),
                hosted("b3", "uni.example", "WISSENSCHAFT"));
        SectionPlan.Section section = section("s5", "Lärm", 400, Arrays.asList(ev("a1", "quelle-a1", "q1"),
                ev("b1", "quelle-b1", "q2"), ev("s", "quelle-s", "q1", "q2"), ev("a3", "quelle-a3", "q1"),
                ev("a4", "quelle-a4", "q1"), ev("b3", "quelle-b3", "q2")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options().withPassagesPerCall(4));

        assertEquals(Arrays.asList(Arrays.asList(1, 5, 3, 4), Arrays.asList(2, 6, 3)),
                prepared.assignment.getKeyPointPassages());
        assertEquals("the authority and the university are given", Arrays.asList(1, 2, 5, 6), given(prepared));
    }

    /**
     * The first question's turn on the passage it shares with the second cost nothing against the cap; put in order,
     * that turn takes a passage of its own and the second question loses its turn with the authority. A cut that
     * seats fewer hosts of the better tiers than the plan's order keeps the plan's order. The passages are made up.
     */
    @Test
    public void aCutThatSeatsFewerHostsOfTheBetterTiersKeepsThePlansOrder() {
        List<PassageLookup.Passage> passages = Arrays.asList(hosted("a1", "shop1.example", "HERSTELLER_HANDEL"),
                hosted("s", "shop2.example", "HERSTELLER_HANDEL"),
                hosted("b", "amt.example", "BEHOERDE_UNFALLVERSICHERUNG"),
                hosted("a4", "presse.example", "FACHPRESSE"));
        SectionPlan.Section section = section("s7", "Lärm", 400, Arrays.asList(ev("a1", "quelle-a1", "q1"),
                ev("s", "quelle-s", "q1", "q2"), ev("b", "quelle-b", "q2"), ev("a4", "quelle-a4", "q1")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options().withPassagesPerCall(3));

        assertEquals(Arrays.asList(Arrays.asList(1, 2, 4), Arrays.asList(2, 3)),
                prepared.assignment.getKeyPointPassages());
        assertEquals("the authority stays in", Arrays.asList(1, 2, 3), given(prepared));
        assertTrue(PlanSectionWriter.worse(new int[]{0, 3, 3}, new int[]{1, 1, 2}));
        assertFalse(PlanSectionWriter.worse(new int[]{1, 2, 2}, new int[]{1, 2, 2}));
    }

    /**
     * Each question of a section keeps evidence in the pack: the cut is ordered per key point, so the 12 passages
     * of the first question do not take the seats of the second, and each question's own further hosts come in
     * behind its own stronger half. Ordered over the whole section, the plan's order (question by question) would
     * have put the first question's passages into the stronger half. The passages are made up.
     */
    @Test
    public void eachQuestionOfASectionKeepsItsEvidenceInThePack() {
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (int i = 1; i <= 12; i++) {
            passages.add(hosted("a" + i, "shop" + (i % 2) + ".example", "HERSTELLER_HANDEL"));
            evidence.add(ev("a" + i, "quelle-a" + i, "q1"));
        }
        passages.add(hosted("a13", "norm.example", "GESETZ_NORM"));
        evidence.add(ev("a13", "quelle-a13", "q1"));
        for (int i = 1; i <= 4; i++) {
            passages.add(hosted("b" + i, i == 4 ? "uni.example" : "blog.example", i == 4 ? "WISSENSCHAFT" : ""));
            evidence.add(ev("b" + i, "quelle-b" + i, "q2"));
        }
        SectionPlan.Section section = section("s2", "Lärm", 400, evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options());

        assertEquals("the first question gets 6: 3 stay, the norm takes a seat; the second is given all 4",
                Arrays.asList(Arrays.asList(1, 2, 3, 13, 4, 5, 6, 7, 8, 9, 10, 11, 12), Arrays.asList(14, 15, 16, 17)),
                prepared.assignment.getKeyPointPassages());
        List<Integer> given = given(prepared);
        assertEquals("one part of 10 passages: 6 of the first question, 4 of the second", 10, given.size());
        assertTrue(given.toString(), given.containsAll(Arrays.asList(13, 14, 15, 16, 17)));
        Map<String, Integer> counts = prepared.handed();
        assertEquals(2, counts.get("fragenMitBeleg").intValue());
        assertEquals(2, counts.get("fragenMitBelegAnSchreiber").intValue());
        assertEquals("the norm and the university", 2, counts.get("ersteStufeAnSchreiber").intValue());
    }

    /** Contradiction passages stay first and leads behind the direct evidence when the cut is ordered. */
    @Test
    public void contradictionsStayFirstAndLeadsBehindWhenTheCutIsOrdered() {
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (int i = 1; i <= 11; i++) {
            passages.add(hosted("c" + i, "shop" + (i % 2) + ".example", "HERSTELLER_HANDEL"));
            evidence.add(ev("c" + i, "quelle-c" + i, "q1"));
        }
        passages.add(hosted("c12", "amt.example", "BEHOERDE_UNFALLVERSICHERUNG"));
        evidence.add(ev("c12", "quelle-c12", "q1"));
        passages.add(hosted("h1", "forum.example", ""));
        SectionPlan.Section section = section("s3", "Lärm", 400, evidence,
                Collections.singletonList(ev("h1", "quelle-h1", "q1")),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.singletonList(new SectionPlan.Contradiction("W1", "FRAGE", "q1", "quelle-c9",
                        "quelle-c10", "WIDERSPRUCH")));

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options());

        assertEquals("2 contradiction passages, 8 more given: 4 stay, the authority takes a seat",
                Collections.singletonList(Arrays.asList(9, 10, 1, 2, 3, 4, 12, 5, 6, 7, 8, 11, 13)),
                prepared.assignment.getKeyPointPassages());
        assertTrue(given(prepared).contains(12));
        assertFalse("the lead is not given", given(prepared).contains(13));
        assertEquals(10, prepared.handed().get("belegeAnSchreiber").intValue());

        PlanSectionWriter.Prepared small = PlanSectionWriter.prepare(section("s6", "Lärm", 400,
                Arrays.asList(ev("c1", "quelle-c1", "q1"), ev("c2", "quelle-c2", "q1")),
                Collections.singletonList(ev("c12", "quelle-c12", "q1")),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList()), "", PassageLookup.of(passages), options());
        assertEquals("the authority's lead is given", Arrays.asList(1, 2, 3), given(small));
        Map<String, Integer> counts = small.handed();
        assertEquals("a lead is no evidence", 2, counts.get("belegeAnSchreiber").intValue());
        assertEquals(0, counts.get("ersteStufe").intValue());
        assertEquals(0, counts.get("ersteStufeAnSchreiber").intValue());
    }

    // --------------------------------------------------------------------------------------------- writing

    /** The writer: the draft by section title, a repair gets the same text, a rewrite by its old sentence. */
    static Scripted writer(Map<String, String> drafts, Map<String, String> rewrites) {
        return new Scripted(messages -> {
            String system = messages.get(0).getContent();
            String last = messages.get(messages.size() - 1).getContent();
            if (PlanSectionWriter.REWRITE_SYSTEM.equals(system)) {
                String old = between(last, "SENTENCE: \"\"\"", "\"\"\"");
                for (Map.Entry<String, String> rewrite : rewrites.entrySet()) {
                    if (old.startsWith(rewrite.getKey())) {
                        return rewrite.getValue() == null ? MainModelChatResult.failure(
                                MainModelChatResult.Status.TIMEOUT, "timeout") : MainModelChatResult.ok(
                                "{\"sentence\":\"" + rewrite.getValue() + "\"}");
                    }
                }
                return MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE, "no rewrite");
            }
            String title = between(messages.get(1).getContent(), "SECTION: ", "\n");
            String draft = drafts.get(title);
            return draft == null ? MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE,
                    "no draft") : MainModelChatResult.ok(draft);
        });
    }

    /**
     * The checker: a verdict by the start of the sentence, or of the sentence and the passage ("Die Blitzer|Unsere");
     * asked fields get the given or a passing answer.
     */
    static Scripted checker(Map<String, String[]> verdicts) {
        return new Scripted(messages -> {
            String prompt = messages.get(1).getContent();
            String sentence = between(prompt, "Satz aus dem Buch:\n„", "“\n\nZitierte Passage:");
            String passage = between(prompt, "Zitierte Passage:\n„", "“\n\nPrüfe");
            String[] said = {"NICHT_GEDECKT", "", "Die Passage sagt dazu nichts.", null, null};
            for (Map.Entry<String, String[]> verdict : verdicts.entrySet()) {
                String[] key = verdict.getKey().split("\\|", 2);
                if (sentence.startsWith(key[0]) && (key.length == 1 || passage.startsWith(key[1]))) {
                    said = verdict.getValue();
                }
            }
            JsonObject json = new JsonObject();
            json.addProperty("belegart", "TEXT");
            json.addProperty("zitat", said[1]);
            json.addProperty("grund", said[2]);
            json.addProperty("urteil", said[0]);
            if (prompt.contains("- zuschreibung:")) {
                json.addProperty("zuschreibung", said.length > 3 && said[3] != null ? said[3] : "ZUGESCHRIEBEN");
            }
            if (prompt.contains("- rechtsraum:")) {
                json.addProperty("rechtsraum", said.length > 4 && said[4] != null ? said[4] : "GEKENNZEICHNET");
            }
            return MainModelChatResult.ok(json.toString());
        });
    }

    static String[] says(String verdict, String quote, String reason) {
        return new String[]{verdict, quote, reason, null, null};
    }

    static String between(String text, String start, String end) {
        int from = text.indexOf(start);
        if (from < 0) {
            return "";
        }
        from += start.length();
        int to = text.indexOf(end, from);
        return to < 0 ? text.substring(from) : text.substring(from, to);
    }

    static SectionPlan.Section watch() {
        return section("abschnitt-w", "Überwachung", 60,
                Arrays.asList(ev("p1", "stadt-a", "q1"), ev("p3", "blitzer", "q5")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q5", Q5, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
    }

    @Test
    public void aMakersClaimStatedAsAFactIsWrittenAgainOnceAndKeptWhenItPasses() throws Exception {
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1]. Die Blitzer erkennen jedes "
                + "Fahrzeug zuverlässig [2].");
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Die Blitzer", "Nach Angaben des Herstellers erkennen seine Blitzer jedes Fahrzeug zuverlässig "
                + "[2].");
        Scripted writer = writer(drafts, rewrites);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        said.put("Die Blitzer", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        said.put("Nach Angaben", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ZUGESCHRIEBEN", null});
        Scripted checker = checker(said);
        SentenceVerdicts verdicts = new SentenceVerdicts();
        WrittenSections store = new WrittenSections();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());

        WrittenSection written = new PlanSectionWriter(writer, checker, lookup(), verdicts, store, options(), CLOCK,
                log::add).write(plan(watch()), watch());

        assertEquals(written.getFailure(), WrittenSection.Status.OK, written.getStatus());
        assertEquals("Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1]. Nach Angaben des Herstellers erkennen "
                + "seine Blitzer jedes Fahrzeug zuverlässig [2].", written.getText());
        assertTrue(written.getMarks().toString(), written.getMarks().isEmpty());
        assertEquals(1, written.count("zurueck"));
        assertEquals(1, written.count("ueberarbeitet"));
        assertEquals(1, written.count("neuAufrufe"));
        assertEquals(2, written.count("gedeckt"));
        assertEquals(0, written.count("alsTatsache"));
        assertEquals(2, written.count("mitBeleg"));
        assertEquals(3, written.count("pruefPaare"));
        assertEquals(1, written.count("schreibAufrufe"));
        assertEquals(2, written.count("zitiertePassagen"));
        assertEquals(18, written.getWords());
        assertEquals(WrittenSection.Gap.Kind.UNTER_ZIEL, written.getGaps().get(0).getKind());
        assertEquals("Der Abschnitt hat 18 von 60 geplanten Wörtern.", written.getGaps().get(0).getText());
        assertEquals("p3", written.getCitations().get(2).getPassageId());
        assertEquals(P3, written.getCitations().get(2).getPassageText());
        assertEquals("Verkehr in der Stadt", written.getChapterTitle());
        assertEquals(PlanSectionWriter.VERSION, written.getVersion());
        assertEquals(written.toJson(), store.latest("abschnitt-w").toJson());
        assertEquals("three pairs judged", 3, verdicts.size());

        List<List<ChatMessage>> asked = writer.rewrites();
        assertEquals(1, asked.size());
        String prompt = asked.get(0).get(1).getContent();
        assertTrue(prompt, prompt.contains("SENTENCE: \"\"\"Die Blitzer erkennen jedes Fahrzeug zuverlässig "
                + "[2].\"\"\""));
        assertTrue(prompt, prompt.contains("- [2] its source is a maker or seller, and the sentence states its claim "
                + "as a fact: name the maker or seller as the speaker in this sentence, after the verb („… nach "
                + "Angaben des Anbieters …“) or at the very end („…, so der Anbieter.“), one of the two, never both "
                + "together\n"));
        assertTrue(prompt, prompt.contains("name it as the speaker in this sentence, after the verb („… nach Angaben "
                + "des Anbieters …“) or at the very end („…, so der Anbieter.“), one of the two, never both together; "
                + "the cited source is the speaker also of what its text quotes from others; several speakers each get "
                + "their own „laut“ or „so“; say where a rule of another legal space holds."));
        assertFalse("no maker is offered: the kind also holds software firms and blogs", prompt.contains(
                "Hersteller"));
        assertTrue("the sentence around it", prompt.contains("THE SENTENCE BEFORE IT: \"\"\"Tempo 30 senkt den Lärm in "
                + "Wohnstraßen deutlich.\"\"\"\n"));
        assertFalse("the last sentence has none after it", prompt.contains("THE SENTENCE AFTER IT"));
        assertTrue(prompt, prompt.contains("[2] \"\"\"" + P3 + "\"\"\" (direct evidence; a maker or seller speaks"));
        assertFalse("only the passages the sentence cites", prompt.contains(P1));
        assertTrue(writer.schemas.contains(PlanSectionWriter.REWRITE_SCHEMA));
        assertTrue(log.toString(), log.toString().contains("1 back to the writer, 1 rewritten, 0 marked"));
        assertFalse("no source text in the log", log.toString().contains("Wohnstraßen"));
    }

    @Test
    public void whatStillFailsAfterOneRewriteIsMarkedNeverDeleted() throws Exception {
        String s1 = "Tempo 30 halbiert alle Unfälle in der Stadt [2].";
        String s2 = "Die Blitzer erkennen jedes Fahrzeug zuverlässig [3].";
        String s3 = "In Wohngebieten gilt flächendeckend Tempo 30 [4].";
        String s4 = "Tempo 30 senkt den Lärm um zehn Dezibel [1].";
        String s4new = "Tempo 30 senkt den Lärm in allen Straßen um zehn Dezibel [1].";
        String s5 = "Das zeigt viel.";
        String s6 = "In Tempo-30-Zonen gibt es weniger schwere Unfälle [2].";
        String s7 = "Die Zahl der Verletzten sank um die Hälfte [2].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Tempo 30", String.join(" ", s1, s2, s3, s4, s5, s6, s7));
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Tempo 30 halbiert", "Tempo 30 senkt Unfälle [2]. Es wirkt [2].");
        rewrites.put("Die Blitzer", "Nach Angaben des Herstellers erkennen die Blitzer jedes Auto bei Regen [3].");
        rewrites.put("In Wohngebieten", null);
        rewrites.put("Tempo 30 senkt den Lärm", s4new);
        rewrites.put("Die Zahl der Verletzten", "Die Zahl der Verletzten sank um ein Viertel [1].");
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 halbiert", says("NICHT_GEDECKT", "", "Die Passage nennt ein Viertel weniger Verletzte."));
        said.put("Die Blitzer", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        said.put("Nach Angaben", says("NICHT_GEDECKT", "", "Die Passage nennt keinen Regen."));
        said.put("In Wohngebieten", new String[]{"GEDECKT", "in Wohngebieten flächendeckend Tempo 30",
                "Die Passage sagt das.", null, "NICHT_GEKENNZEICHNET"});
        said.put("Tempo 30 senkt den Lärm", says("NICHT_GEDECKT", "", "Die Passage nennt drei Dezibel."));
        said.put("In Tempo-30-Zonen", says("GEDECKT", "In Tempo-30-Zonen gibt es weniger schwere Unfälle",
                "Die Passage sagt das."));
        said.put("Die Zahl der Verletzten", says("NICHT_GEDECKT", "", "Die Passage nennt ein Viertel."));
        SectionPlan.Section section = section("abschnitt-t1", "Tempo 30", 400,
                Arrays.asList(ev("p1", "stadt-a", "q1"), ev("p2", "stadt-b", "q2"), ev("p3", "blitzer", "q5"),
                        ev("p4", "wien", "q2")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT),
                        q("q5", Q5, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        Scripted writer = writer(drafts, rewrites);

        WrittenSection written = new PlanSectionWriter(writer, checker(said), lookup(), new SentenceVerdicts(), null,
                options().withAttributionTail(false), CLOCK, null).write(plan(section), section);

        assertEquals(written.getFailure(), WrittenSection.Status.OK, written.getStatus());
        assertEquals("every sentence stays, one rewritten", String.join(" ", s1, s2, s3, s4new, s5, s6, s7),
                written.getText());
        List<WrittenSection.Mark> marks = written.getMarks();
        assertEquals(marks.toString(), 6, marks.size());
        assertMark(marks.get(0), WrittenSection.Mark.Kind.NICHT_GEDECKT, s1, "NICHT_GEDECKT", "[2] Die Passage nennt "
                + "ein Viertel weniger Verletzte. · Neufassung ungültig: 2 Sätze statt einem", false);
        assertMark(marks.get(1), WrittenSection.Mark.Kind.ALS_TATSACHE, s2, "GEDECKT", "[3] Aussage einer Quelle mit "
                + "Eigeninteresse als Tatsache · Neufassung verworfen (nicht gedeckt)", false);
        assertMark(marks.get(2), WrittenSection.Mark.Kind.RECHTSRAUM_OFFEN, s3, "GEDECKT", "[4] Regel eines anderen "
                + "Rechtsraums ohne Angabe, wo sie gilt · Neufassung fehlgeschlagen", false);
        assertMark(marks.get(3), WrittenSection.Mark.Kind.NICHT_GEDECKT, s4new, "NICHT_GEDECKT", "[1] Die Passage "
                + "nennt drei Dezibel. · Neufassung behalten, besteht weiterhin nicht", true);
        assertMark(marks.get(4), WrittenSection.Mark.Kind.OHNE_BELEG, s5, "", "zitiert keine Passage", false);
        assertMark(marks.get(5), WrittenSection.Mark.Kind.NICHT_GEDECKT, s7, "NICHT_GEDECKT", "[2] Die Passage nennt "
                + "ein Viertel. · Neufassung ungültig: zitiert eine Passage, die der alte Satz nicht zitiert", false);
        assertEquals(7, written.count("saetze"));
        assertEquals(6, written.count("mitBeleg"));
        assertEquals(5, written.count("zurueck"));
        assertEquals(1, written.count("ueberarbeitet"));
        assertEquals(5, written.count("neuAufrufe"));
        assertEquals(6, written.count("markiert"));
        assertEquals(1, written.count("ohneBeleg"));
        assertEquals(3, written.count("nichtGedeckt"));
        assertEquals(3, written.count("gedeckt"));
        assertEquals(1, written.count("alsTatsache"));
        assertEquals(1, written.count("rechtsraumOffen"));
        assertEquals("six pairs, then the two rewrites the check judged", 8, written.count("pruefPaare"));
        assertEquals(5, writer.rewrites().size());
    }

    /**
     * A18 of the closing run (12.12.2026): the local writer named its sources in words ("…, so X.") and cited none by
     * number, also after its repair, and the section was printed without a single citation. Such a part is written
     * once more with the rule that every sentence needs its citation; what still cites nothing is marked sentence by
     * sentence (the book leaves those out), and the counts say both.
     */
    @Test
    public void aWriterThatNamesItsSourcesOnlyInWordsWritesThePartOnceMoreAndTheCountsSaySo() throws Exception {
        final String named = "Tempo 30 senkt den Lärm in Wohnstraßen, so die Stadtverwaltung. Laut Unfallstatistik "
                + "gibt es in Tempo-30-Zonen weniger schwere Unfälle.";
        final String cited = "In Tempo-30-Zonen gibt es weniger schwere Unfälle [2].";
        SectionPlan.Section section = section("abschnitt-t1", "Tempo 30", 400,
                Arrays.asList(ev("p1", "stadt-a", "q1"), ev("p2", "stadt-b", "q2")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("In Tempo-30-Zonen", says("GEDECKT", "In Tempo-30-Zonen gibt es weniger schwere Unfälle",
                "Die Passage sagt das."));
        // names on the first answer and on the repair; the second attempt cites
        Scripted learns = new Scripted(messages -> MainModelChatResult.ok(messages.get(messages.size() - 1)
                .getContent().contains("cited no passage") ? cited : named));
        List<String> log = new ArrayList<String>();
        WrittenSection written = new PlanSectionWriter(learns, checker(said), lookup(), new SentenceVerdicts(),
                null, options().withAttributionTail(false), CLOCK, log::add).write(plan(section), section);

        assertEquals(written.getFailure(), WrittenSection.Status.OK, written.getStatus());
        assertEquals(cited, written.getText());
        assertEquals("first answer, repair, second attempt", 3, written.count("schreibAufrufe"));
        assertEquals(1, written.count("zweiterVersuch"));
        assertEquals(0, written.count("teileOhneBeleg"));
        assertEquals(0, written.count("ohneBeleg"));
        assertTrue(log.toString(), log.toString().contains("a second attempt that cites every sentence"));

        // a writer that names its sources whatever it is told: the part keeps its text, every sentence marked
        Scripted stays = new Scripted(messages -> MainModelChatResult.ok(named));
        WrittenSection uncited = new PlanSectionWriter(stays, checker(said), lookup(), new SentenceVerdicts(), null,
                options().withAttributionTail(false), CLOCK, null).write(plan(section), section);
        assertEquals(uncited.getFailure(), WrittenSection.Status.OK, uncited.getStatus());
        assertEquals(named, uncited.getText());
        assertEquals(1, uncited.count("zweiterVersuch"));
        assertEquals(1, uncited.count("teileOhneBeleg"));
        assertEquals(2, uncited.count("ohneBeleg"));
        assertEquals(2, uncited.getMarks().size());
        for (WrittenSection.Mark mark : uncited.getMarks()) {
            assertEquals(WrittenSection.Mark.Kind.OHNE_BELEG, mark.getKind());
        }
        assertTrue(uncited.getCitations().isEmpty());
    }

    /**
     * A19 of the closing run: neighbouring sentences that say one statement once per source go back to the writer
     * once, to say it once with all their markers; the new wording stays only where the check finds it carried.
     */
    @Test
    public void neighbouringSentencesThatSayOneThingOncePerSourceAreSaidOnceWhereTheCheckCarriesIt()
            throws Exception {
        PassageLookup three = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("pa", "stadt-a", "https://stadt-a.example/laerm",
                        "Tempo 30 senkt den Lärm in Wohnstraßen deutlich.", "BEHOERDE", "DE"),
                new PassageLookup.Passage("pb", "stadt-b", "https://stadt-b.example/laerm",
                        "Auch bei uns senkt Tempo 30 den Lärm in Wohnstraßen spürbar.", "BEHOERDE", "DE"),
                new PassageLookup.Passage("pc", "stadt-c", "https://stadt-c.example/laerm",
                        "In Wohnstraßen sinkt der Lärm mit Tempo 30 merklich.", "BEHOERDE", "DE")));
        SectionPlan.Section section = section("abschnitt-l", "Lärm", 60,
                Arrays.asList(ev("pa", "stadt-a", "q1"), ev("pb", "stadt-b", "q1"), ev("pc", "stadt-c", "q1")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        final String draft = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1]. Laut Stadt B senkt Tempo 30 den "
                + "Lärm in Wohnstraßen spürbar [2]. In Wohnstraßen sinkt der Lärm mit Tempo 30 merklich [3].";
        final String once = "Tempo 30 senkt den Lärm in Wohnstraßen spürbar [1, 2, 3].";
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        for (String start : new String[]{"Tempo 30 senkt", "Laut Stadt B", "In Wohnstraßen"}) {
            said.put(start, says("GEDECKT", "senkt den Lärm", "Die Passage sagt das."));
        }
        List<String> merges = Collections.synchronizedList(new ArrayList<String>());
        Scripted writer = new Scripted(messages -> {
            if (PlanSectionWriter.MERGE_SYSTEM.equals(messages.get(0).getContent())) {
                merges.add(messages.get(1).getContent());
                return MainModelChatResult.ok("{\"text\":\"" + once + "\"}");
            }
            return MainModelChatResult.ok(draft);
        });
        List<String> log = Collections.synchronizedList(new ArrayList<String>());

        WrittenSection written = new PlanSectionWriter(writer, checker(said), three, new SentenceVerdicts(), null,
                options(), CLOCK, log::add).write(plan(section), section);

        assertEquals(written.getFailure(), WrittenSection.Status.OK, written.getStatus());
        assertEquals(once, written.getText());
        assertEquals(1, merges.size());
        assertTrue(merges.get(0), merges.get(0).contains("Laut Stadt B senkt Tempo 30 den Lärm in Wohnstraßen "
                + "spürbar [2]."));
        assertTrue(merges.get(0), merges.get(0).contains("[3] \"\"\"In Wohnstraßen sinkt"));
        assertEquals(1, written.count("gleicheAussageFolgen"));
        assertEquals(3, written.count("gleicheAussageSaetze"));
        assertEquals(1, written.count("gleicheAussageZusammengefasst"));
        assertEquals(2, written.count("gleicheAussageSaetzeWeniger"));
        assertEquals(1, written.count("gleicheAussageAufrufe"));
        assertEquals(1, written.count("saetze"));
        assertTrue(log.toString(), log.toString().contains("3 neighbouring sentences say one statement once per "
                + "source; now said in 1 citing 3 passages"));

        // a merged sentence the check does not find carried, and one that leaves out a marker: the run stays
        said.put("Tempo 30 senkt den Lärm in Wohnstraßen spürbar", says("NICHT_GEDECKT", "",
                "Die Passage sagt nichts dazu."));
        Scripted refused = new Scripted(messages -> PlanSectionWriter.MERGE_SYSTEM.equals(messages.get(0)
                .getContent()) ? MainModelChatResult.ok("{\"text\":\"" + once + "\"}") : MainModelChatResult.ok(draft));
        WrittenSection kept = new PlanSectionWriter(refused, checker(said), three, new SentenceVerdicts(), null,
                options(), CLOCK, null).write(plan(section), section);
        assertEquals(draft, kept.getText());
        assertEquals(1, kept.count("gleicheAussageFolgen"));
        assertEquals(0, kept.count("gleicheAussageZusammengefasst"));
        assertEquals(1, kept.count("gleicheAussageAufrufe"));

        Scripted dropping = new Scripted(messages -> PlanSectionWriter.MERGE_SYSTEM.equals(messages.get(0)
                .getContent()) ? MainModelChatResult.ok("{\"text\":\"Tempo 30 senkt den Lärm in Wohnstraßen [1, "
                + "2].\"}") : MainModelChatResult.ok(draft));
        WrittenSection whole = new PlanSectionWriter(dropping, checker(said), three, new SentenceVerdicts(), null,
                options(), CLOCK, null).write(plan(section), section);
        assertEquals(draft, whole.getText());
        assertEquals(0, whole.count("gleicheAussageZusammengefasst"));
        assertEquals("lässt eine zitierte Passage weg", PlanSectionWriter.mergeInvalid("Tempo 30 senkt den Lärm [1, "
                + "2].", CitationValidator.sentencesOf(draft), new TreeSet<Integer>(Arrays.asList(1, 2, 3))));
        assertEquals("3 Sätze statt weniger als 3", PlanSectionWriter.mergeInvalid(draft,
                CitationValidator.sentencesOf(draft), new TreeSet<Integer>(Arrays.asList(1, 2, 3))));
    }

    /**
     * A run of sentences a source named in the sentence before speaks into is said once in the same place: the new
     * wording is carried as the old ones were and needs no name again (the second review of B5, 12.12.2026).
     */
    @Test
    public void aRunTheSpeakerBeforeItCarriesIsSaidOnceWithoutTheNameAgain() throws Exception {
        PassageLookup vendor = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("v1", "blueparc", "https://www.blueparc.de/wechselrichter",
                        "Der Wechselrichter von Blueparc ist kompakt.", "hersteller_handel", "DE"),
                new PassageLookup.Passage("v2", "blueparc", "https://www.blueparc.de/anmeldung",
                        "Die Anmeldung beim Netzbetreiber entfällt für kleine Anlagen.", "hersteller_handel", "DE"),
                new PassageLookup.Passage("v3", "blueparc", "https://www.blueparc.de/faq",
                        "Kleine Anlagen brauchen keine separate Meldung beim Netzbetreiber mehr.", "hersteller_handel",
                        "DE")));
        SectionPlan.Section section = section("abschnitt-v", "Anmeldung", 60,
                Arrays.asList(ev("v1", "blueparc", "q1"), ev("v2", "blueparc", "q1"), ev("v3", "blueparc", "q1")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        String named = "Laut Blueparc ist der Wechselrichter kompakt [1].";
        final String draft = named + " Die Anmeldung beim Netzbetreiber entfällt für kleine Anlagen [2]. Kleine "
                + "Anlagen brauchen keine separate Meldung beim Netzbetreiber mehr [3].";
        final String once = "Die Anmeldung beim Netzbetreiber entfällt für kleine Anlagen [2, 3].";
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Laut Blueparc", says("GEDECKT", "Wechselrichter ist kompakt", "Die Passage sagt das."));
        for (String start : new String[]{"Die Anmeldung", "Kleine Anlagen"}) {
            said.put(start, new String[]{"GEDECKT", "Anmeldung entfällt", "Die Passage sagt das.", "ALS_TATSACHE",
                    null});
        }
        Scripted writer = new Scripted(messages -> PlanSectionWriter.MERGE_SYSTEM.equals(messages.get(0)
                .getContent()) ? MainModelChatResult.ok("{\"text\":\"" + once + "\"}") : MainModelChatResult.ok(draft));
        List<String> log = Collections.synchronizedList(new ArrayList<String>());

        WrittenSection written = new PlanSectionWriter(writer, checker(said), vendor, new SentenceVerdicts(), null,
                options(), CLOCK, log::add).write(plan(section), section);

        assertEquals(written.getFailure(), WrittenSection.Status.OK, written.getStatus());
        assertEquals(log.toString(), named + " " + once, written.getText());
        assertEquals(1, written.count("gleicheAussageZusammengefasst"));
        assertEquals(0, written.count("sprecherEingefuegt"));
        assertTrue(written.getMarks().toString(), written.getMarks().isEmpty());
    }

    @Test
    public void aClaimWhoseSentenceNamesItsSpeakerIsNoFactAndDoesNotGoBack() throws Exception {
        String named = "Nach Angaben des Herstellers erkennen die Blitzer jedes Fahrzeug zuverlässig [2].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1]. " + named);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        said.put("Nach Angaben", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        Scripted writer = writer(drafts, new LinkedHashMap<String, String>());
        SentenceVerdicts verdicts = new SentenceVerdicts();
        PlanSectionWriter planWriter = new PlanSectionWriter(writer, checker(said), lookup(), verdicts, null,
                options(), CLOCK, null);

        WrittenSection written = planWriter.write(plan(watch()), watch());

        assertEquals(written.getFailure(), WrittenSection.Status.OK, written.getStatus());
        assertTrue(written.getMarks().toString(), written.getMarks().isEmpty());
        assertEquals("the check said fact, the sentence names the maker", 1, written.count("zuschreibungImSatz"));
        assertEquals(0, written.count("alsTatsache"));
        assertEquals(0, written.count("zurueck"));
        assertEquals(0, written.count("sprecherEingefuegt"));
        assertTrue(writer.rewrites().isEmpty());
        List<BookSection.Citation> cited = Collections.singletonList(
                new BookSection.Citation(2, "p3", "blitzer", P3));
        assertTrue("the stored verdict stays as the model gave it", SentenceLookup.of(verdicts).of(named, cited)
                .isStatedAsFact());
        assertFalse("the mission report reads it through the writer", planWriter.sentenceLookup().of(named, cited)
                .isStatedAsFact());
        assertEquals(Verdict.GEDECKT, planWriter.sentenceLookup().of(named, cited).getVerdict());
        assertEquals("the stored verdict names the passage", Collections.singletonList("p3"),
                citedPassageIds(SentenceLookup.of(verdicts).of(named, cited).getStatedAsFactBy()));
        assertTrue("a claim whose speaker the sentence names makes it count for no passage", planWriter
                .sentenceLookup().of(named, cited).getStatedAsFactBy().isEmpty());
    }

    /**
     * A20 of the closing run (12.12.2026): book B said „laut Blueparc“ five times in one paragraph for one source.
     * Within a paragraph a source is named in the first sentence that takes from it; the next sentences from it carry
     * only the number until another source has spoken. Such a sentence is no claim stated as a fact, goes back for no
     * speaker and gets none put in; after another source, or in the next paragraph, the source is named again.
     */
    @Test
    public void aSourceNamedInTheSentenceBeforeSpeaksIntoTheNextUntilAnotherSourceSpeaks() throws Exception {
        String named = "Nach Angaben des Herstellers erkennen die Blitzer jedes Fahrzeug zuverlässig [2].";
        String carried = "Sie arbeiten auch bei Nacht und auf mehrspurigen Straßen [2].";
        String city = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1].";
        String again = "Die Blitzer erkennen jedes Fahrzeug auf mehrspurigen Straßen [2].";
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        for (String start : new String[]{"Nach Angaben", "Sie arbeiten", "Die Blitzer erkennen"}) {
            said.put(start, new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                    "Die Passage sagt das.", "ALS_TATSACHE", null});
        }
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", String.join(" ", named, carried, city, again));
        Scripted writer = writer(drafts, new LinkedHashMap<String, String>());
        PlanSectionWriter planWriter = new PlanSectionWriter(writer, checker(said), lookup(), new SentenceVerdicts(),
                null, options().withAttributionTail(false), CLOCK, null);

        WrittenSection written = planWriter.write(plan(watch()), watch());

        assertEquals(written.getFailure(), WrittenSection.Status.OK, written.getStatus());
        assertEquals(String.join(" ", named, carried, city, again), written.getText());
        assertEquals(written.getMarks().toString(), 1, written.getMarks().size());
        assertEquals(WrittenSection.Mark.Kind.ALS_TATSACHE, written.getMarks().get(0).getKind());
        assertEquals("after the city spoke, the maker is named again", again, written.getMarks().get(0)
                .getSentence());
        assertEquals(1, written.count("alsTatsache"));
        assertEquals("the sentence names its speaker", 1, written.count("zuschreibungImSatz"));
        assertEquals("the sentence before names it", 1, written.count("sprecherImAbsatz"));
        assertEquals("only the sentence after the city goes back", 1, written.count("zurueck"));
        List<BookSection.Citation> cited = Collections.singletonList(
                new BookSection.Citation(2, "p3", "blitzer", P3));
        assertFalse("the mission report reads it so too", planWriter.sentenceLookup().of(carried, cited)
                .isStatedAsFact());
        assertTrue(planWriter.sentenceLookup().of(again, cited).isStatedAsFact());

        // with the speaker put in where a claim still stands as a fact: only the sentence after the city gets one, the
        // carried sentence stays as written
        WrittenSection tail = new PlanSectionWriter(writer(drafts, new LinkedHashMap<String, String>()),
                checker(said), lookup(), new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(watch()),
                watch());
        assertEquals(tail.getFailure(), WrittenSection.Status.OK, tail.getStatus());
        assertEquals(String.join(" ", named, carried, city, "Die Blitzer erkennen jedes Fahrzeug auf mehrspurigen "
                + "Straßen, wie ein Anbieter angibt [2]."), tail.getText());
        assertEquals(1, tail.count("sprecherEingefuegt"));
        assertEquals(1, tail.count("sprecherImAbsatz"));
        assertTrue(tail.getMarks().toString(), tail.getMarks().isEmpty());

        // a sentence the book leaves out with the uncovered one before it, because it points back at it, names its
        // speaker for nobody: the next sentence gets its own (the second review of B5)
        String uncovered = "Tempo 30 senkt den Lärm in Wohnstraßen um die Hälfte [1].";
        String pointing = "Dabei erkennen die Blitzer jedes Fahrzeug zuverlässig [2].";
        Map<String, String[]> dropped = new LinkedHashMap<String, String[]>();
        dropped.put("Tempo 30 senkt", says("NICHT_GEDECKT", "", "Die Passage nennt keine Hälfte."));
        for (String start : new String[]{"Dabei erkennen", "Sie arbeiten"}) {
            dropped.put(start, new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                    "Die Passage sagt das.", "ALS_TATSACHE", null});
        }
        Map<String, String> follows = new LinkedHashMap<String, String>();
        follows.put("Überwachung", String.join(" ", uncovered, pointing, carried));
        WrittenSection after = new PlanSectionWriter(writer(follows, new LinkedHashMap<String, String>()),
                checker(dropped), lookup(), new SentenceVerdicts(), null, options(), CLOCK, null).write(
                plan(watch()), watch());
        assertEquals(after.getFailure(), WrittenSection.Status.OK, after.getStatus());
        assertEquals(String.join(" ", uncovered, "Dabei erkennen die Blitzer jedes Fahrzeug zuverlässig, wie ein "
                + "Anbieter angibt [2].", "Sie arbeiten auch bei Nacht und auf mehrspurigen Straßen, wie ein Anbieter "
                + "angibt [2]."), after.getText());
        assertEquals(2, after.count("sprecherEingefuegt"));
        assertEquals(0, after.count("sprecherImAbsatz"));

        // a new paragraph names its sources anew
        Map<String, String> apart = new LinkedHashMap<String, String>();
        apart.put("Überwachung", named + "\n\n" + carried);
        PlanSectionWriter second = new PlanSectionWriter(writer(apart, new LinkedHashMap<String, String>()),
                checker(said), lookup(), new SentenceVerdicts(), null, options().withAttributionTail(false), CLOCK,
                null);
        WrittenSection paragraphs = second.write(plan(watch()), watch());
        assertEquals(0, paragraphs.count("sprecherImAbsatz"));
        assertEquals(1, paragraphs.count("alsTatsache"));
        assertEquals(carried, paragraphs.getMarks().get(0).getSentence());
    }

    @Test
    public void theBriefSaysToNameASpeakerOncePerParagraph() {
        assertTrue(PlanSectionWriter.SPEAKER_LINE_DE.contains("Name a speaker once per paragraph, in the first "
                + "sentence from its source; the next sentences from that source carry only the number, until another "
                + "source speaks."));
        assertTrue(PlanSectionWriter.SPEAKER_LINE_EN.contains("Name a speaker once per paragraph"));
    }

    /**
     * B4 of 11.12.2026: the mission report lists every sentence it counts as a claim stated as a fact, with the
     * sources the claim comes from. Those are the passages whose part of the sentence names no speaker, not every
     * passage the check called a fact: here the maker's claim [2] shares the clause with the city's [1], so no
     * speaker went in and the sentence counts for the maker's passage.
     */
    @Test
    public void aSentenceCountedAsAFactNamesThePassagesWhoseClaimItStates() throws Exception {
        String comma = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1], und die Blitzer erkennen jedes Fahrzeug "
                + "zuverlässig [2].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", comma);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Tempo 30", null);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30", new String[]{"GEDECKT", "", "Die Passage sagt das.", "ALS_TATSACHE", null});
        SentenceVerdicts verdicts = new SentenceVerdicts();
        PlanSectionWriter planWriter = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                verdicts, null, options(), CLOCK, null);

        WrittenSection shared = planWriter.write(plan(watch()), watch());

        assertEquals(comma, shared.getText());
        assertEquals(1, shared.count("alsTatsache"));
        List<BookSection.Citation> cited = Arrays.asList(new BookSection.Citation(1, "p1", "stadt-a", P1),
                new BookSection.Citation(2, "p3", "blitzer", P3));
        SentenceLookup.State counted = planWriter.sentenceLookup().of(comma, cited);
        assertTrue(counted.isStatedAsFact());
        assertEquals("the maker's passage; the city's was not asked who speaks", Collections.singletonList("p3"),
                citedPassageIds(counted.getStatedAsFactBy()));
        assertEquals(2, counted.getStatedAsFactBy().get(0).getMarker());
        assertEquals("the same passages as the speaker's tail would get",
                citedPassageIds(planWriter.unattributed(comma, cited)), citedPassageIds(counted.getStatedAsFactBy()));
        assertTrue("a sentence that counts for no claim lists no passage", planWriter.sentenceLookup().of(
                "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1].", cited.subList(0, 1)).getStatedAsFactBy()
                .isEmpty());
    }

    private static List<String> citedPassageIds(List<BookSection.Citation> citations) {
        List<String> ids = new ArrayList<String>();
        for (BookSection.Citation citation : citations) {
            ids.add(citation.getPassageId());
        }
        return ids;
    }

    @Test
    public void aClaimThatStillStandsAsAFactGetsItsSpeakerPutInAndIsCheckedAgain() throws Exception {
        String fact = "Die Blitzer erkennen jedes Fahrzeug zuverlässig [2].";
        String first = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", first + " " + fact);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Die Blitzer", null);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        said.put("Die Blitzer", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});

        WrittenSection written = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(watch()), watch());

        assertEquals(first + " Die Blitzer erkennen jedes Fahrzeug zuverlässig, wie ein Anbieter angibt [2].",
                written.getText());
        assertTrue(written.getMarks().toString(), written.getMarks().isEmpty());
        assertEquals(1, written.count("sprecherEingefuegt"));
        assertEquals(0, written.count("alsTatsache"));
        assertEquals("the check still calls it a fact, the sentence names the seller", 1,
                written.count("zuschreibungImSatz"));
        assertEquals(1, written.count("zurueck"));
        assertEquals(0, written.count("ueberarbeitet"));
        assertEquals("two pairs, then the sentence with its speaker", 3, written.count("pruefPaare"));
        assertEquals(2, written.count("gedeckt"));

        said.put("Die Blitzer erkennen jedes Fahrzeug zuverlässig, wie", says("NICHT_GEDECKT", "",
                "Die Passage nennt keinen Anbieter."));
        WrittenSection refused = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(watch()), watch());
        assertEquals("not worse: the old sentence stays", first + " " + fact, refused.getText());
        assertEquals(refused.getMarks().toString(), 1, refused.getMarks().size());
        assertMark(refused.getMarks().get(0), WrittenSection.Mark.Kind.ALS_TATSACHE, fact, "GEDECKT", "[2] Aussage "
                + "einer Quelle mit Eigeninteresse als Tatsache · Neufassung fehlgeschlagen · Sprecher eingefügt, "
                + "verworfen (nicht gedeckt)", false);
        assertEquals(0, refused.count("sprecherEingefuegt"));
        assertEquals(1, refused.count("alsTatsache"));

        WrittenSection off = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options().withAttributionTail(false), CLOCK, null).write(plan(watch()),
                watch());
        assertEquals(first + " " + fact, off.getText());
        assertEquals("two pairs only", 2, off.count("pruefPaare"));
        assertEquals(1, off.count("alsTatsache"));
    }

    @Test
    public void aRewriteCallThatThrowsOrReturnsNothingKeepsTheSectionWithItsTextAsItWas() throws Exception {
        String fact = "Die Blitzer erkennen jedes Fahrzeug zuverlässig [2].";
        String first = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", first + " " + fact);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        said.put("Die Blitzer", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        Scripted drafting = writer(drafts, new LinkedHashMap<String, String>());

        for (boolean thrown : new boolean[]{true, false}) {
            Scripted writer = new Scripted(messages -> {
                if (!PlanSectionWriter.REWRITE_SYSTEM.equals(messages.get(0).getContent())) {
                    return drafting.answers.apply(messages);
                }
                if (thrown) {
                    throw new IllegalStateException("connection reset");
                }
                return null;
            });
            List<WrittenSection> written = new PlanSectionWriter(writer, checker(said), lookup(),
                    new SentenceVerdicts(), null, options().withAttributionTail(false), CLOCK, null)
                    .writeAll(plan(watch()));

            assertEquals(1, written.size());
            WrittenSection section = written.get(0);
            assertEquals(section.getFailure(), WrittenSection.Status.OK, section.getStatus());
            assertEquals("the text as it was before the rewrite", first + " " + fact, section.getText());
            assertEquals(1, writer.rewrites().size());
            assertEquals(1, section.count("zurueck"));
            assertEquals(0, section.count("ueberarbeitet"));
            assertEquals(section.getMarks().toString(), 1, section.getMarks().size());
            assertMark(section.getMarks().get(0), WrittenSection.Mark.Kind.ALS_TATSACHE, fact, "GEDECKT", "[2] Aussage "
                    + "einer Quelle mit Eigeninteresse als Tatsache · Neufassung fehlgeschlagen", false);
        }
    }

    @Test
    public void aSourceNamedByALetterGoesBackAndIsMarkedWhenItStays() throws Exception {
        String lettered = "Laut Quelle B senkt Tempo 30 den Lärm in Wohnstraßen deutlich [1].";
        String fact = "Die Blitzer erkennen jedes Fahrzeug zuverlässig [2].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", lettered + " " + fact);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Laut Quelle B", "Laut der Stadt senkt Tempo 30 den Lärm in Wohnstraßen deutlich [1].");
        rewrites.put("Die Blitzer", "Laut Quelle A erkennen die Blitzer jedes Fahrzeug zuverlässig [2].");
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Laut", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich", "Die Passage sagt das."));
        said.put("Die Blitzer", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        Scripted writer = writer(drafts, rewrites);

        WrittenSection written = new PlanSectionWriter(writer, checker(said), lookup(), new SentenceVerdicts(), null,
                options().withAttributionTail(false), CLOCK, null).write(plan(watch()), watch());

        assertEquals("Laut der Stadt senkt Tempo 30 den Lärm in Wohnstraßen deutlich [1]. " + fact,
                written.getText());
        assertEquals(written.getMarks().toString(), 1, written.getMarks().size());
        assertMark(written.getMarks().get(0), WrittenSection.Mark.Kind.ALS_TATSACHE, fact, "GEDECKT", "[2] Aussage "
                + "einer Quelle mit Eigeninteresse als Tatsache · Neufassung ungültig: nennt eine Quelle mit einem "
                + "Buchstaben", false);
        assertEquals(2, written.count("zurueck"));
        assertEquals(1, written.count("ueberarbeitet"));
        assertEquals(0, written.count("quelleBuchstabe"));
        String prompt = writer.rewrites().get(0).get(1).getContent();
        assertTrue(prompt, prompt.contains("WHAT THE CHECK FOUND:\n- " + PlanSectionWriter.LETTER_FINDING + "\n"));

        rewrites.put("Laut Quelle B", null);
        WrittenSection stays = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options().withAttributionTail(false), CLOCK, null).write(plan(watch()),
                watch());
        assertEquals(stays.getMarks().toString(), 2, stays.getMarks().size());
        assertMark(stays.getMarks().get(0), WrittenSection.Mark.Kind.QUELLE_BUCHSTABE, lettered, "GEDECKT", "nennt "
                + "eine Quelle mit einem Buchstaben, den kein Leser kennt · Neufassung fehlgeschlagen", false);
        assertEquals(1, stays.count("quelleBuchstabe"));
        assertEquals(WrittenSection.Mark.Kind.QUELLE_BUCHSTABE, WrittenSection.fromJson(stays.toJson()).getMarks()
                .get(0).getKind());
    }

    /** The review of 22.11.2026: a letter alone sends back only a sentence the check judged. */
    @Test
    public void aLetterSendsBackNoSentenceTheCheckDidNotJudge() throws Exception {
        String lettered = "Laut Quelle B senkt Tempo 30 den Lärm in Wohnstraßen deutlich [1].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", lettered);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Laut Quelle B", "Laut der Stadt sinkt der Lärm in allen Straßen um die Hälfte [1].");

        Scripted writer = writer(drafts, rewrites);
        WrittenSection unchecked = new PlanSectionWriter(writer, null, lookup(), new SentenceVerdicts(), null,
                options(), CLOCK, null).write(plan(watch()), watch());
        assertEquals("no check: nothing to measure a rewrite against", lettered, unchecked.getText());
        assertEquals(0, unchecked.count("zurueck"));
        assertTrue(writer.rewrites().isEmpty());

        Scripted failing = new Scripted(messages -> MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT,
                "timeout"));
        WrittenSection failed = new PlanSectionWriter(writer(drafts, rewrites), failing, lookup(),
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(watch()), watch());
        assertEquals("a failed check: the sentence stays", lettered, failed.getText());
        assertEquals(0, failed.count("zurueck"));
    }

    /** The review of c10b: "Der Hersteller conrad.at"; the writer and the rewrite get the site's own name. */
    @Test
    public void theWriterAndTheRewriteNameASourceByItsSitesOwnName() throws Exception {
        PassageLookup sites = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("p1", "stadt-a", "https://stadt-a.example/laerm", P1, "BEHOERDE", "DE"),
                new PassageLookup.Passage("p3", "blitzer", "https://www.blitzer.example/kamera", P3,
                        "HERSTELLER_HANDEL", "DE")));
        String first = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1].";
        String fact = "Die Blitzer erkennen jedes Fahrzeug zuverlässig [2].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", first + " " + fact);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Die Blitzer", null);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        said.put("Die Blitzer", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        Scripted writer = writer(drafts, rewrites);

        new PlanSectionWriter(writer, checker(said), sites, new SentenceVerdicts(), null, options(), CLOCK, null)
                .write(plan(watch()), watch());

        String draft = writer.requests.get(0).get(1).getContent();
        assertTrue(draft, draft.contains("[2] \"\"\"" + P3 + "\"\"\" (source Blitzer; direct evidence; a maker or "
                + "seller speaks"));
        assertFalse(draft, draft.contains("blitzer.example"));
        assertEquals("only the maker's sentence goes back", 1, writer.rewrites().size());
        String rewrite = writer.rewrites().get(0).get(1).getContent();
        assertTrue(rewrite, rewrite.contains("- [2] its source is a maker or seller (Blitzer), and the sentence "
                + "states its claim as a fact: name the maker or seller as the speaker in this sentence, after the "
                + "verb („… laut Blitzer …“) or at the very end („…, so Blitzer.“), one of the two, never both "
                + "together\n"));
        assertTrue(rewrite, rewrite.contains("name it as the speaker in this sentence, after the verb („… laut "
                + "Blitzer …“) or at the very end („…, so Blitzer.“), one of the two, never both together; the cited "
                + "source is the speaker also of what its text quotes from others; several speakers each get their own "
                + "„laut“ or „so“; say where a rule of another legal space holds."));
    }

    /** One speaker phrase for one marker group: an association's claim must not go to "a vendor". */
    @Test
    public void aSpeakerIsPutInOnlyWhereOnePhraseFitsEveryClaimOfTheGroup() throws Exception {
        SectionPlan.Section control = section("abschnitt-k", "Kontrolle", 60,
                Arrays.asList(ev("p3", "blitzer", "q5"), ev("p5", "verband", "q3")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q5", Q5, QuestionEvidence.LABEL_DIRECT), q("q3", Q3, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        String shared = "Mehr Kontrollen machen Tempo-30-Zonen sicherer [1, 2].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Kontrolle", shared);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Mehr Kontrollen", null);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Mehr Kontrollen", new String[]{"GEDECKT", "", "Die Passage sagt das.", "ALS_TATSACHE", null});

        WrittenSection one = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(control), control);
        assertEquals(shared, one.getText());
        assertEquals(0, one.count("sprecherEingefuegt"));

        String both = "Mehr Kontrollen machen Tempo-30-Zonen sicherer [1] und senken die Unfallzahlen [2].";
        drafts.put("Kontrolle", both);
        WrittenSection two = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(control), control);
        assertEquals("the review of c10b: one clause, two sources, no speaker that reads as both", both,
                two.getText());
        assertEquals(0, two.count("sprecherEingefuegt"));
        assertEquals(1, two.count("alsTatsache"));
    }

    /** The review of c10b: "[15] …, wie ein Anbieter angibt [12]" read as the speaker of both sources. */
    @Test
    public void aSpeakerGoesOnlyIntoAClauseThatCitesNoOtherSource() throws Exception {
        String clauses = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1]; die Blitzer erkennen jedes Fahrzeug "
                + "zuverlässig [2].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", clauses);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Tempo 30", null);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30", new String[]{"GEDECKT", "", "Die Passage sagt das.", "ALS_TATSACHE", null});

        WrittenSection own = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(watch()), watch());
        assertEquals("Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1]; die Blitzer erkennen jedes Fahrzeug "
                + "zuverlässig, wie ein Anbieter angibt [2].", own.getText());
        assertEquals(1, own.count("sprecherEingefuegt"));
        assertTrue(own.getMarks().toString(), own.getMarks().isEmpty());

        String comma = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1], und die Blitzer erkennen jedes Fahrzeug "
                + "zuverlässig [2].";
        drafts.put("Überwachung", comma);
        WrittenSection shared = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(watch()), watch());
        assertEquals("the city's claim shares the clause", comma, shared.getText());
        assertEquals(0, shared.count("sprecherEingefuegt"));
        assertEquals(shared.getMarks().toString(), 1, shared.getMarks().size());
        assertEquals(WrittenSection.Mark.Kind.ALS_TATSACHE, shared.getMarks().get(0).getKind());

        PassageLookup sites = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("p1", "stadt-a", "https://stadt-a.example/laerm", P1, "BEHOERDE", "DE"),
                new PassageLookup.Passage("p7", "stadt-a-2", "https://www.stadt-a.example/tempo", P2, "BEHOERDE", "DE"),
                new PassageLookup.Passage("p3", "blitzer", "", P3, "HERSTELLER_HANDEL", "DE"),
                new PassageLookup.Passage("p8", "blitzer", "", P5, "HERSTELLER_HANDEL", "DE")));
        List<BookSection.Citation> four = Arrays.asList(new BookSection.Citation(1, "p1", "stadt-a", P1),
                new BookSection.Citation(2, "p3", "blitzer", P3), new BookSection.Citation(3, "p7", "stadt-a-2", P2),
                new BookSection.Citation(4, "p8", "blitzer", P5));
        assertEquals("one site, two ids", new HashSet<Integer>(Arrays.asList(1, 3)),
                PlanSectionWriter.sameSource(sites, four.get(0), four));
        assertEquals("one id, no site", new HashSet<Integer>(Arrays.asList(2, 4)),
                PlanSectionWriter.sameSource(sites, four.get(1), four));

        SectionPlan.Section blitzer = section("abschnitt-b", "Blitzer", 60, Arrays.asList(ev("p3", "blitzer", "q5"),
                ev("p8", "blitzer", "q5")), Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q5", Q5, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        String same = "Die Blitzer erkennen jedes Fahrzeug [1] und warnen den Fahrer [2].";
        drafts.put("Blitzer", same);
        rewrites.put("Die Blitzer", null);
        said.put("Die Blitzer|" + P3.substring(0, 12), new String[]{"GEDECKT", "", "Die Passage sagt das.",
                "ALS_TATSACHE", null});
        said.put("Die Blitzer|" + P5.substring(0, 12), new String[]{"GEDECKT", "", "Die Passage sagt das.",
                "ZUGESCHRIEBEN", null});
        WrittenSection one = new PlanSectionWriter(writer(drafts, rewrites), checker(said), sites,
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(blitzer), blitzer);
        assertEquals("another passage of the same source shares the clause", "Die Blitzer erkennen jedes Fahrzeug, "
                + "wie ein Anbieter angibt [1], und warnen den Fahrer [2].", one.getText());
        assertEquals(1, one.count("sprecherEingefuegt"));

        String reported = "Laut einer Quelle erkennen die Blitzer jedes Fahrzeug zuverlässig [2].";
        drafts.put("Überwachung", reported);
        said.put("Laut", new String[]{"GEDECKT", "", "Die Passage sagt das.", "ALS_TATSACHE", null});
        rewrites.put("Laut", null);
        WrittenSection beside = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(watch()), watch());
        assertEquals("no speaker beside \"laut einer Quelle\"", reported, beside.getText());
        assertEquals(0, beside.count("sprecherEingefuegt"));
    }

    /** The review of 22.11.2026: "… zuverlässig., wie ein Anbieter angibt [2] Tempo 30 …" fused two sentences. */
    @Test
    public void anInsertedSpeakerMayNotFuseTwoSentences() {
        String text = "Die Blitzer erkennen jedes Fahrzeug zuverlässig. [2] Tempo 30 senkt den Lärm [1].";
        String old = "Die Blitzer erkennen jedes Fahrzeug zuverlässig. [2]";
        assertTrue(PlanSectionWriter.keepsItsSentences(text, 0, old, "Die Blitzer erkennen jedes Fahrzeug "
                + "zuverlässig, wie ein Anbieter angibt. [2]", 0));
        assertFalse(PlanSectionWriter.keepsItsSentences(text, 0, old, "Die Blitzer erkennen jedes Fahrzeug "
                + "zuverlässig., wie ein Anbieter angibt [2]", 0));
        String second = "Tempo 30 senkt den Lärm [1].";
        assertTrue(PlanSectionWriter.keepsItsSentences(text, text.indexOf(second), second, "Tempo 30 senkt den Lärm, "
                + "wie ein Anbieter angibt [1].", 1));
        assertFalse("another place in the section", PlanSectionWriter.keepsItsSentences(text, text.indexOf(second),
                second, "Tempo 30 senkt den Lärm, wie ein Anbieter angibt [1].", 0));
    }

    @Test
    public void aRewriteSeesTheSentencesAroundItAndMayNotRepeatThem() throws Exception {
        String first = "Tempo 30 senkt den Lärm in Wohnstraßen um drei Dezibel [1].";
        String fact = "Die Blitzer erkennen jedes Fahrzeug zuverlässig [2].";
        String third = "Messungen der Stadt ergaben drei Dezibel weniger [1].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", String.join(" ", first, fact, third));
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Die Blitzer", "Nach Angaben des Herstellers gilt: Tempo 30 senkt den Lärm in Wohnstraßen um "
                + "drei Dezibel [2].");
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm", "Die Passage sagt das."));
        said.put("Messungen", says("GEDECKT", "drei Dezibel weniger", "Die Passage sagt das."));
        said.put("Die Blitzer", new String[]{"GEDECKT", "Blitzer erkennen jedes Fahrzeug zuverlässig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        Scripted writer = writer(drafts, rewrites);

        WrittenSection written = new PlanSectionWriter(writer, checker(said), lookup(), new SentenceVerdicts(), null,
                options().withAttributionTail(false), CLOCK, null).write(plan(watch()), watch());

        assertEquals(String.join(" ", first, fact, third), written.getText());
        assertMark(written.getMarks().get(0), WrittenSection.Mark.Kind.ALS_TATSACHE, fact, "GEDECKT", "[2] Aussage "
                + "einer Quelle mit Eigeninteresse als Tatsache · Neufassung ungültig: wiederholt einen anderen Satz "
                + "des Abschnitts", false);
        String prompt = writer.rewrites().get(0).get(1).getContent();
        assertTrue(prompt, prompt.contains("THE SENTENCE BEFORE IT: \"\"\"Tempo 30 senkt den Lärm in Wohnstraßen um "
                + "drei Dezibel.\"\"\"\nTHE SENTENCE AFTER IT: \"\"\"Messungen der Stadt ergaben drei Dezibel "
                + "weniger.\"\"\"\nWHAT THE CHECK FOUND:"));
        assertTrue(prompt, prompt.contains(" Do not repeat what the sentences before and after it say. Answer as "
                + "JSON"));
        assertTrue(prompt, prompt.contains("Never name a source by a letter such as „Quelle A“"));
    }

    @Test
    public void aLetterForASourceAndARepeatedRunOfWordsAreFound() {
        assertTrue(PlanSectionWriter.letterLabel("Laut Quelle C sinken die Kosten [1]."));
        assertTrue(PlanSectionWriter.letterLabel("Die Quellen A und B widersprechen sich [1, 2]."));
        assertTrue(PlanSectionWriter.letterLabel("As source B shows, costs fall [1]."));
        assertTrue(PlanSectionWriter.letterLabel("So steht es in Quelle: D [1]."));
        assertFalse(PlanSectionWriter.letterLabel("Laut Quelle ADAC sinken die Kosten [1]."));
        assertFalse(PlanSectionWriter.letterLabel("Eine Quelle aus Wien nennt das [1]."));
        assertFalse(PlanSectionWriter.letterLabel("Die Quelle Z-Wert fehlt [1]."));
        assertFalse(PlanSectionWriter.letterLabel(null));

        String fresh = "Kurz: Tempo 30 senkt den Lärm, in Wohnstraßen um drei Dezibel [2].";
        List<String> sentences = Arrays.asList("Tempo 30 senkt den Lärm in Wohnstraßen um drei Dezibel [1].",
                "Alt [2].");
        assertTrue("case, punctuation and markers aside", PlanSectionWriter.sharesRun(fresh, sentences.get(0)));
        assertFalse("seven words are no run", PlanSectionWriter.sharesRun("Tempo 30 senkt den Lärm in Wohnstraßen "
                + "[1].", "Tempo 30 senkt den Lärm in Wohnstraßen [2]."));
        assertEquals("wiederholt einen anderen Satz des Abschnitts", PlanSectionWriter.repeated(fresh, "Alt [2].",
                sentences, 1));
        assertNull("the old sentence shared it already", PlanSectionWriter.repeated(fresh, "Tempo 30 senkt den Lärm "
                + "in Wohnstraßen um drei Dezibel, sagt die Stadt [2].", sentences, 1));
        assertNull("its own place does not count", PlanSectionWriter.repeated(fresh, "Alt [1].", sentences, 0));
        assertEquals("Tempo 30 senkt den Lärm um drei Dezibel.", PlanSectionWriter.neighbour(Collections
                .singletonList("Tempo 30 senkt den Lärm [1, 2] um drei Dezibel [3]."), 0));
        assertEquals("", PlanSectionWriter.neighbour(sentences, -1));
        assertEquals("", PlanSectionWriter.neighbour(sentences, 2));
    }

    private static void assertMark(WrittenSection.Mark mark, WrittenSection.Mark.Kind kind, String sentence,
                                   String verdict, String reason, boolean rewritten) {
        assertEquals(mark.toJson().toString(), kind, mark.getKind());
        assertEquals(sentence, mark.getSentence());
        assertEquals(verdict, mark.getVerdict());
        assertEquals(reason, mark.getReason());
        assertEquals(rewritten, mark.isRewritten());
    }

    @Test
    public void aSectionWithoutTextIsNotWrittenAndAFailedWriterIsAnError() throws Exception {
        SectionPlan.Section empty = section("abschnitt-leer", "Kontrolle", 300,
                Arrays.asList(ev("p6", "fehlt", "q6"), ev("leer", "stadt-c", "q6")),
                Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q6", Q6, QuestionEvidence.LABEL_DIRECT), q("q4", Q4, QuestionEvidence.LABEL_NONE)),
                Collections.<SectionPlan.Contradiction>emptyList());
        Scripted writer = writer(new LinkedHashMap<String, String>(), new LinkedHashMap<String, String>());
        WrittenSections store = new WrittenSections();
        PlanSectionWriter planWriter = new PlanSectionWriter(writer, null, lookup(), new SentenceVerdicts(), store,
                options(), CLOCK, null);

        WrittenSection nothing = planWriter.write(plan(empty), empty);
        assertEquals(WrittenSection.Status.OHNE_STOFF, nothing.getStatus());
        assertEquals("no call without material", 0, writer.calls.get());
        assertEquals(Arrays.asList("p6", "leer"), nothing.getWithoutText());
        assertEquals(2, nothing.getGaps().size());
        assertEquals("", nothing.getText());

        WrittenSection failed = planWriter.write(plan(watch()), watch());
        assertEquals(WrittenSection.Status.FEHLER, failed.getStatus());
        assertEquals("Schreiber: no draft", failed.getFailure());
        assertEquals("", failed.getText());
        assertEquals(1, failed.count("schreibAufrufe"));
        assertEquals("both are stored", 2, store.size());
        assertEquals(failed.toJson(), store.latest("abschnitt-w").toJson());
    }

    @Test
    public void withoutACheckerNoSentenceGoesBackAndNoneIsMarkedForItsCoverage() throws Exception {
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1].");
        WrittenSection written = new PlanSectionWriter(writer(drafts, new LinkedHashMap<String, String>()), null,
                lookup(), new SentenceVerdicts(), null, options(), CLOCK, null).write(plan(watch()), watch());
        assertEquals(WrittenSection.Status.OK, written.getStatus());
        assertEquals(1, written.count("ungeprueft"));
        assertEquals(0, written.count("zurueck"));
        assertTrue(written.getMarks().isEmpty());
    }

    @Test
    public void allSectionsAreWrittenInParallelAndComeBackInThePlansOrder() throws Exception {
        List<SectionPlan.Section> sections = new ArrayList<SectionPlan.Section>();
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        String[] texts = {P1, P2, P4};
        String[] sentences = {"Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "In Tempo-30-Zonen gibt es weniger schwere Unfälle", "In Wien gilt in Wohngebieten flächendeckend "
                + "Tempo 30"};
        String[] ids = {"p1", "p2", "p4"};
        String[] sources = {"stadt-a", "stadt-b", "wien"};
        for (int i = 0; i < 3; i++) {
            sections.add(section("abschnitt-" + i, "Teil " + i, 0, Collections.singletonList(ev(ids[i], sources[i],
                    "q" + i)), Collections.<SectionPlan.Evidence>emptyList(), Collections.singletonList(q("q" + i,
                    "Frage " + i + "?", QuestionEvidence.LABEL_DIRECT)),
                    Collections.<SectionPlan.Contradiction>emptyList()));
            drafts.put("Teil " + i, sentences[i] + " [1].");
            said.put(sentences[i], says("GEDECKT", sentences[i], "Die Passage sagt das."));
        }
        assertTrue(texts[2].contains(sentences[2]));
        WrittenSections store = new WrittenSections();
        PlanSectionWriter planWriter = new PlanSectionWriter(writer(drafts, new LinkedHashMap<String, String>()),
                checker(said), lookup(), new SentenceVerdicts(), store, options().withParallel(2), CLOCK, null);
        SectionPlan plan = plan(sections.toArray(new SectionPlan.Section[0]));

        List<WrittenSection> all = planWriter.writeAll(plan);

        assertEquals(3, all.size());
        for (int i = 0; i < 3; i++) {
            assertEquals("abschnitt-" + i, all.get(i).getSectionId());
            assertEquals(all.get(i).getFailure(), WrittenSection.Status.OK, all.get(i).getStatus());
            assertTrue("a section without planned words has no length gap", all.get(i).getGaps().isEmpty());
        }
        assertEquals(1, all.get(2).count("rechtsraumOffen") + all.get(2).count("gedeckt"));
        assertEquals(3, store.all().size());
        List<WrittenSection> one = planWriter.writeAll(plan, Collections.singletonList("abschnitt-1"));
        assertEquals(1, one.size());
        assertEquals("abschnitt-1", one.get(0).getSectionId());
        assertTrue(planWriter.writeAll(plan, Collections.singletonList("fehlt")).isEmpty());
    }

    @Test
    public void oneAtATimeTheSectionsAreWrittenInOrderWithTheWritingMemory() throws Exception {
        List<SectionPlan.Section> sections = new ArrayList<SectionPlan.Section>();
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        String[] sentences = {"Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "In Tempo-30-Zonen gibt es weniger schwere Unfälle"};
        String[] ids = {"p1", "p2"};
        String[] sources = {"stadt-a", "stadt-b"};
        for (int i = 0; i < 2; i++) {
            sections.add(section("abschnitt-" + i, "Teil " + i, 0, Collections.singletonList(ev(ids[i], sources[i],
                    "q" + i)), Collections.<SectionPlan.Evidence>emptyList(), Collections.singletonList(q("q" + i,
                    "Frage " + i + "?", QuestionEvidence.LABEL_DIRECT)),
                    Collections.<SectionPlan.Contradiction>emptyList()));
            drafts.put("Teil " + i, sentences[i] + " [1].");
            said.put(sentences[i], says("GEDECKT", sentences[i], "Die Passage sagt das."));
        }
        Scripted writer = writer(drafts, new LinkedHashMap<String, String>());
        PlanSectionWriter planWriter = new PlanSectionWriter(writer, checker(said), lookup(), new SentenceVerdicts(),
                null, options().withParallel(1), CLOCK, null);

        List<WrittenSection> all = planWriter.writeAll(plan(sections.toArray(new SectionPlan.Section[0])));

        assertEquals(2, all.size());
        List<String> prompts = new ArrayList<String>();
        for (List<ChatMessage> request : writer.requests) {
            if (!PlanSectionWriter.REWRITE_SYSTEM.equals(request.get(0).getContent())) {
                prompts.add(request.get(request.size() - 1).getContent());
            }
        }
        assertEquals(2, prompts.size());
        assertTrue(prompts.get(0), prompts.get(0).contains("Folgt später, hier nicht vorwegnehmen: „Teil 1“ "
                + "(Frage 1?)"));
        assertFalse(prompts.get(0).contains("PREVIOUS SECTION"));
        assertTrue(prompts.get(1), prompts.get(1).contains("PREVIOUS SECTION (digest, do not repeat it):\n"
                + sentences[0] + "."));
        assertFalse(prompts.get(1).contains("Folgt später"));
        assertEquals(1, all.get(0).count("gedaechtnisZeilen"));
        assertEquals(0, all.get(1).count("gedaechtnisZeilen"));
    }

    // --------------------------------------------------------------------------------------------- the rewrite

    @Test
    public void theRewriteTakesOneSentenceThatCitesOnlyItsPassagesAndSaysSomethingElse() {
        assertEquals("Ein Satz [2].", PlanSectionWriter.parseSentence("```json\n{\"sentence\": \" Ein  Satz [2]. "
                + "\"}\n```"));
        assertNull(PlanSectionWriter.parseSentence("kein JSON"));
        assertNull(PlanSectionWriter.parseSentence("{\"satz\":\"x\"}"));
        assertNull(PlanSectionWriter.parseSentence("{\"sentence\":[1]}"));
        java.util.Set<Integer> allowed = new TreeSet<Integer>(Arrays.asList(1, 2));
        assertNull(PlanSectionWriter.invalid("Tempo 30 wirkt [1, 2].", "Tempo 30 hilft [1].", allowed));
        assertEquals("keine lesbare Antwort", PlanSectionWriter.invalid(null, "x [1].", allowed));
        assertEquals("leerer Satz", PlanSectionWriter.invalid("", "x [1].", allowed));
        assertEquals("2 Sätze statt einem", PlanSectionWriter.invalid("Eins [1]. Zwei [2].", "x [1].", allowed));
        assertEquals("zitiert keine Passage", PlanSectionWriter.invalid("Ohne Beleg.", "x [1].", allowed));
        assertEquals("zitiert eine Passage, die der alte Satz nicht zitiert",
                PlanSectionWriter.invalid("Mit drei [3].", "x [1].", allowed));
        assertEquals("unverändert", PlanSectionWriter.invalid("Tempo 30 hilft [2].", "Tempo 30 hilft [1].",
                allowed));

        List<ChatMessage> prompt = PlanSectionWriter.rewritePrompt("German", "Tempo 30", "Der Satz [2].",
                Collections.singletonList("[2] it does not carry the sentence: x"), Collections.singletonList(
                        new EvidencePassage(2, "s", "", "p2", "Text \"\"\"zwei\"\"\".", "direct evidence")));
        assertEquals(PlanSectionWriter.REWRITE_SYSTEM, prompt.get(0).getContent());
        String user = prompt.get(1).getContent();
        assertTrue(user, user.startsWith("Book language: German.\n\nSECTION: Tempo 30\nSENTENCE: \"\"\"Der Satz "
                + "[2].\"\"\"\nWHAT THE CHECK FOUND:\n- [2] it does not carry the sentence: x\nPASSAGES THE "
                + "SENTENCE CITES:\n[2] \"\"\"Text \"zwei\".\"\"\" (direct evidence)\n\nWrite this one sentence "
                + "again, in German."));
        assertTrue(user, user.endsWith("Answer as JSON: {\"sentence\": \"...\"}"));
        assertEquals("sentence-rewrite", PlanSectionWriter.REWRITE_ROLE.getId());
        assertEquals("phase.draft.writer", PlanSectionWriter.REWRITE_ROLE.getSlot().getName());
    }

    @Test
    public void aRewriteIsRankedByWhatTheCheckFound() {
        SentenceLookup.State covered = new SentenceLookup.State(Verdict.GEDECKT, false, false);
        SentenceLookup.State partly = new SentenceLookup.State(Verdict.TEILWEISE, false, false);
        SentenceLookup.State fact = new SentenceLookup.State(Verdict.GEDECKT, true, false);
        SentenceLookup.State foreign = new SentenceLookup.State(Verdict.TEILWEISE, false, true);
        SentenceLookup.State not = new SentenceLookup.State(Verdict.NICHT_GEDECKT, false, false);
        assertEquals(3, PlanSectionWriter.rank(covered));
        assertEquals(2, PlanSectionWriter.rank(partly));
        assertEquals(1, PlanSectionWriter.rank(fact));
        assertEquals(1, PlanSectionWriter.rank(foreign));
        assertEquals(0, PlanSectionWriter.rank(not));
        assertEquals("a failed check is never kept", -1, PlanSectionWriter.rank(SentenceLookup.State.UNCHECKED));
        assertFalse(PlanSectionWriter.needsRewrite(covered));
        assertFalse("partly covered stays", PlanSectionWriter.needsRewrite(partly));
        assertTrue(PlanSectionWriter.needsRewrite(fact));
        assertTrue(PlanSectionWriter.needsRewrite(foreign));
        assertTrue(PlanSectionWriter.needsRewrite(not));
        assertFalse(PlanSectionWriter.needsRewrite(SentenceLookup.State.UNCHECKED));

        SentenceVerdict partial = SentenceVerdict.checked("s#1", "Satz [1].", "p1", "q", P1, Verdict.TEILWEISE,
                SentenceVerdict.Kind.TEXT, "Tempo 30 senkt den Lärm", "Nur zum Teil.",
                SentenceVerdict.Attribution.NICHT_GEFRAGT, SentenceVerdict.Jurisdiction.NICHT_GEKENNZEICHNET, "m", 2,
                1L, 1L);
        assertEquals("[1] it carries only part of the sentence: Nur zum Teil.; it names a rule of another legal "
                + "space, and the sentence does not say where the rule holds", PlanSectionWriter.finding(1, partial, "",
                "", false, true));
        assertEquals("", PlanSectionWriter.finding(1, null, "", "", false, true));
        SentenceVerdict asFact = SentenceVerdict.checked("s#1", "Satz [3].", "p3", "q", P3, Verdict.GEDECKT,
                SentenceVerdict.Kind.TEXT, "Blitzer erkennen jedes Fahrzeug", "Die Passage sagt das.",
                SentenceVerdict.Attribution.ALS_TATSACHE, SentenceVerdict.Jurisdiction.NICHT_GEFRAGT, "m", 2, 1L, 1L);
        assertEquals("[3] its source is an association (verband.example), and the sentence states its claim as a "
                + "fact: name the association as the speaker in this sentence, after the verb („… laut "
                + "verband.example …“) or at the very end („…, so verband.example.“), one of the two, never both "
                + "together", PlanSectionWriter.finding(3, asFact, "VERBAND", "verband.example", false, true));
        assertEquals("[3] its source is a maker or seller, and the sentence states its claim as a fact: name the "
                + "maker or seller as the speaker in this sentence, in the middle (\"…, according to the vendor, "
                + "…\") or at the very end (\"…, says the vendor.\"), one of the two, never both together",
                PlanSectionWriter.finding(3, asFact, "HERSTELLER_HANDEL", "", false, false));
        assertEquals("its part names the speaker already", "", PlanSectionWriter.finding(3, asFact,
                "HERSTELLER_HANDEL", "", true, true));
    }

    // --------------------------------------------------------------------------------------------- the pieces

    @Test
    public void aPassageIsCutAfterASentenceAndNotesFollowTheSourceRating() {
        assertEquals("Kurz.", PlanSectionWriter.cut("  Kurz. ", 300));
        String text = "Erster Satz hier. Zweiter Satz folgt dort. Dritter Satz ist zu lang für den Rest.";
        assertEquals("Erster Satz hier. Zweiter Satz folgt dort.", PlanSectionWriter.cut(text, 50));
        assertEquals("no sentence end in the second half: at a blank", "Ein langes Wort ohne …",
                PlanSectionWriter.cut("Ein langes Wort ohne Punkt und Komma bis zum Schluss", 22));
        assertEquals("", PlanSectionWriter.legalNote("EU", "DE", true));
        assertEquals("", PlanSectionWriter.legalNote("OHNE", "DE", true));
        assertEquals("", PlanSectionWriter.legalNote("", "DE", true));
        assertEquals("", PlanSectionWriter.legalNote("DE", "DE", true));
        assertEquals("Swiss law: say where a rule holds, e.g. „in der Schweiz“",
                PlanSectionWriter.legalNote("CH", "DE", true));
        assertEquals("the law of another country: say in which country a rule holds",
                PlanSectionWriter.legalNote("ANDERE", "DE", true));
        assertEquals("", PlanSectionWriter.interestNote("BEHOERDE", true));
        assertEquals("an association speaks: name it in every sentence that takes a claim from here: "
                + "\"…, according to the association, …\" or \"…, says the association.\"",
                PlanSectionWriter.interestNote("VERBAND", false));
        assertEquals(", wie ein Anbieter angibt", PlanSectionWriter.speakerPhrase("HERSTELLER_HANDEL", "de"));
        assertEquals(", as an association states", PlanSectionWriter.speakerPhrase("VERBAND", "en"));
        assertEquals("", PlanSectionWriter.speakerPhrase("BEHOERDE", "de"));
        assertEquals("no phrase in another language than German or English", "",
                PlanSectionWriter.speakerPhrase("HERSTELLER_HANDEL", "fr"));
        assertEquals(Arrays.asList("stadt-a.example", "stadt-a"), PlanSectionWriter.sourceNames(lookup().find("p1")));
        assertEquals("the prompt's name: without the ending", "Stadt-A",
                PlanSectionWriter.sourceName(lookup().find("p1")));
        assertEquals("", PlanSectionWriter.sourceName(lookup().find("p3")));
        assertEquals("Blitzer", PlanSectionWriter.sourceName(new PassageLookup.Passage("x", "blitzer.example", "",
                "Text.", "", "")));
        assertEquals("", PlanSectionWriter.sourceName(null));
        assertEquals("an id without a dot is no site", Collections.<String>emptyList(),
                PlanSectionWriter.sourceNames(lookup().find("p3")));
        assertEquals("no address: the id's site", Arrays.asList("blitzer.example", "blitzer"),
                PlanSectionWriter.sourceNames(new PassageLookup.Passage("x", "blitzer.example", "", "Text.", "", "")));
        try {
            PlanSectionWriter.Options.defaults().withLegalSpace("EU");
            fail("a book is written for DE, AT or CH");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("invalid options"));
        }
        assertEquals(10, PlanSectionWriter.Options.defaults().getPassagesPerCall());
        assertEquals(0.6, PlanSectionWriter.Options.defaults().getUnderTarget(), 0.0);
    }

    @Test
    public void aWrittenSectionSurvivesItsJsonAndGivesTheMissionReportItsView() {
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        counts.put("saetze", 2);
        WrittenSection section = new WrittenSection("abschnitt-w", "Überwachung", "Verkehr in der Stadt", 60,
                WrittenSection.Status.OK, "", "Satz eins [1]. Satz zwei [2].", 4, Arrays.asList(
                new WrittenSection.Citation(1, "p1", "stadt-a", P1), new WrittenSection.Citation(2, "p3", "blitzer",
                        P3), new WrittenSection.Citation(1, "doppelt", "x", "y")),
                Collections.singletonList(new WrittenSection.Gap(WrittenSection.Gap.Kind.NUR_HINWEISE, "q3", Q3)),
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.ALS_TATSACHE,
                        "Satz zwei [2].", "GEDECKT", "[2] Aussage", true)), Collections.singletonList("p6"), counts,
                "gemma4:12b", "abc", 1, 5L, 7L);

        WrittenSection back = WrittenSection.fromJson(section.toJson());

        assertEquals(section.toJson(), back.toJson());
        assertEquals("a marker once", 2, back.getCitations().size());
        assertEquals("p1", back.getCitations().get(1).getPassageId());
        assertTrue(back.getMarks().get(0).isRewritten());
        assertEquals(2, back.count("saetze"));
        assertEquals(0, back.count("fehlt"));
        BookSection book = back.toBookSection();
        assertEquals("abschnitt-w", book.getSectionId());
        assertEquals(60, book.getTargetWords());
        assertEquals("Satz eins [1]. Satz zwei [2].", book.getText());
        assertEquals("p3", book.citation(2).getPassageId());
        assertEquals(P3, book.citation(2).getPassageText());
        assertTrue(section.toString(), section.toString().startsWith("abschnitt-w OK, 4 of 60 words, 1 marked"));
    }

    @Test
    public void theWrittenSectionsAreAppendedReadBackAndFailClosed() throws Exception {
        File project = scratch.newFolder("projekt");
        WrittenSections store = new WrittenSections(project);
        try {
            store.record(sample("a", 1));
            fail("open first");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("open"));
        }
        assertEquals(0, store.open());
        store.record(sample("a", 1));
        store.record(sample("b", 1));
        store.record(sample("a", 2));
        File log = new File(project, "section-writer/sections.jsonl");
        assertEquals(log, store.logFile());

        WrittenSections again = new WrittenSections(project);
        assertEquals(3, again.open());
        assertEquals(3, again.size());
        assertEquals("the latest version holds", 2, again.latest("a").getWords());
        assertEquals(Arrays.asList("b", "a"), Arrays.asList(again.all().get(0).getSectionId(),
                again.all().get(1).getSectionId()));
        assertNull(again.latest("c"));

        Files.write(log.toPath(), "{\"v\":1,\"art\":\"abschnitt\"".getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.APPEND);
        WrittenSections cut = new WrittenSections(project);
        assertEquals("an unfinished last line is cut off", 3, cut.open());
        assertTrue(new String(Files.readAllBytes(log.toPath()), StandardCharsets.UTF_8).endsWith("}\n"));

        Files.write(log.toPath(), "kaputt\n".getBytes(StandardCharsets.UTF_8), StandardOpenOption.APPEND);
        try {
            new WrittenSections(project).open();
            fail("a line that cannot be read");
        } catch (CorruptProjectFileException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("line 4"));
        }

        File newer = scratch.newFolder("neuer");
        File newerLog = new File(newer, "section-writer/sections.jsonl");
        newerLog.getParentFile().mkdirs();
        Files.write(newerLog.toPath(), "{\"v\":2,\"art\":\"abschnitt\"}\n".getBytes(StandardCharsets.UTF_8));
        try {
            new WrittenSections(newer).open();
            fail("a newer version");
        } catch (WrittenSections.NewerVersionException expected) {
            assertTrue(expected.getMessage().contains("newer AskAI"));
        }
        File pointed = scratch.newFolder("zeiger");
        File pointer = new File(pointed, "section-writer/current");
        pointer.getParentFile().mkdirs();
        Files.write(pointer.toPath(), "sections-2.jsonl\n".getBytes(StandardCharsets.UTF_8));
        try {
            new WrittenSections(pointed).open();
            fail("another generation");
        } catch (WrittenSections.NewerVersionException expected) {
            assertTrue(expected.getMessage().contains("sections-2.jsonl"));
        }
        WrittenSections ram = new WrittenSections();
        assertNull(ram.logFile());
        ram.record(sample("x", 3));
        assertEquals(1, ram.size());
    }

    // ------------------------------------------------------------------------------------- naming the sources

    /** The review of 22.11.2026: two sites of one name are two speakers and the prompt tells them apart. */
    @Test
    public void twoSitesOfOneNameKeepTheirHostsAndSpeakApart() {
        PassageLookup sites = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("a1", "polizei", "https://polizei.freistaat.example/lage", P1, "BEHOERDE",
                        "DE"),
                new PassageLookup.Passage("a2", "umwelt", "https://umwelt.freistaat.example/laerm", P2, "BEHOERDE",
                        "DE"),
                new PassageLookup.Passage("a3", "post-1", "https://www.linkedin.com/posts/eins", P3, "", "DE"),
                new PassageLookup.Passage("a4", "post-2", "https://linkedin.com/posts/zwei", P5, "", "DE"),
                new PassageLookup.Passage("a5", "polizei-2", "https://www.polizei.freistaat.example/tempo", P4,
                        "BEHOERDE", "DE")));
        List<BookSection.Citation> cited = Arrays.asList(new BookSection.Citation(1, "a1", "polizei", P1),
                new BookSection.Citation(2, "a2", "umwelt", P2), new BookSection.Citation(3, "a3", "post-1", P3),
                new BookSection.Citation(4, "a4", "post-2", P5), new BookSection.Citation(5, "a5", "polizei-2", P4));
        assertEquals("one name, two hosts: two speakers; one host: one", new HashSet<Integer>(Arrays.asList(1, 5)),
                PlanSectionWriter.sameSource(sites, cited.get(0), cited));
        assertEquals("two posts on a site of many authors", Collections.singleton(3),
                PlanSectionWriter.sameSource(sites, cited.get(2), cited));
        assertEquals("", PlanSectionWriter.sharedHost(sites.find("a3")));
        assertEquals("polizei.freistaat.example", PlanSectionWriter.sharedHost(sites.find("a5")));
        assertEquals("", PlanSectionWriter.sharedHost(null));

        SectionPlan.Section both = section("abschnitt-f", "Freistaat", 200, Arrays.asList(ev("a1", "polizei", "q1"),
                ev("a2", "umwelt", "q2")), Collections.<SectionPlan.Evidence>emptyList(),
                Arrays.asList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(both, "", sites, options());
        Map<String, String> names = new LinkedHashMap<String, String>();
        names.put("polizei", "polizei.freistaat.example");
        names.put("umwelt", "umwelt.freistaat.example");
        assertEquals("one name of two sites: their hosts", names, prepared.assignment.getSourceNames());
        PlanSectionWriter.Entry police = prepared.entryOf("a1");
        assertEquals("Freistaat", police.name);
        assertEquals("polizei.freistaat.example", police.shown);
        assertEquals("the check knows every name the book may give it", Arrays.asList("polizei.freistaat.example",
                "freistaat", "Freistaat"), police.spoken());
        PlanSectionWriter.Prepared alone = PlanSectionWriter.prepare(section("abschnitt-g", "Polizei", 200,
                Arrays.asList(ev("a1", "polizei", "q1"), ev("a5", "polizei-2", "q2")),
                Collections.<SectionPlan.Evidence>emptyList(), Arrays.asList(q("q1", Q1,
                        QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList()),
                "", sites, options());
        names.clear();
        names.put("polizei", "Freistaat");
        names.put("polizei-2", "Freistaat");
        assertEquals("two pages of one site keep its name", names, alone.assignment.getSourceNames());
    }

    /**
     * The reviews of 22.11.2026: one organisation on its main site and a subdomain, or under two endings, keeps one
     * name and speaks as one; two subdomains of one domain speak apart.
     */
    @Test
    public void subdomainsOfOneOrganisationKeepItsName() {
        assertTrue(PlanSectionWriter.distinctSites("polizei.freistaat.example", "umwelt.freistaat.example"));
        assertFalse(PlanSectionWriter.distinctSites("verkehrsclub.example", "presse.verkehrsclub.example"));
        assertFalse(PlanSectionWriter.distinctSites("radhandel.example", "radhandel.eu.com"));
        assertFalse(PlanSectionWriter.distinctSites("rad.example", "rad.example"));
        assertTrue(PlanSectionWriter.sameSite("verkehrsclub.example", "presse.verkehrsclub.example"));
        assertTrue(PlanSectionWriter.sameSite("radhandel.example", "radhandel.eu.com"));
        assertFalse(PlanSectionWriter.sameSite("polizei.freistaat.example", "umwelt.freistaat.example"));
        assertFalse(PlanSectionWriter.sameSite("rad.example", "fuss.example"));
        assertFalse(PlanSectionWriter.sameSite("", "rad.example"));
        PassageLookup sites = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("c1", "club", "https://www.verkehrsclub.example/tempo", P1, "VERBAND", "DE"),
                new PassageLookup.Passage("c2", "presse", "https://presse.verkehrsclub.example/laerm", P2, "VERBAND",
                        "DE"),
                new PassageLookup.Passage("c3", "handel-at", "https://radhandel.eu.com/akku", P3, "HERSTELLER_HANDEL",
                        "AT"),
                new PassageLookup.Passage("c4", "handel", "https://radhandel.example/akku", P4, "HERSTELLER_HANDEL",
                        "DE"),
                new PassageLookup.Passage("c5", "post", "https://de.linkedin.com/pulse/eins", P5, "", "DE")));
        List<BookSection.Citation> cited = Arrays.asList(new BookSection.Citation(1, "c1", "club", P1),
                new BookSection.Citation(2, "c2", "presse", P2), new BookSection.Citation(3, "c3", "handel-at", P3),
                new BookSection.Citation(4, "c4", "handel", P4), new BookSection.Citation(5, "c5", "post", P5));
        assertEquals(new HashSet<Integer>(Arrays.asList(1, 2)), PlanSectionWriter.sameSource(sites, cited.get(0),
                cited));
        assertEquals(new HashSet<Integer>(Arrays.asList(3, 4)), PlanSectionWriter.sameSource(sites, cited.get(2),
                cited));
        assertEquals("a subdomain of a site of many authors", "", PlanSectionWriter.sharedHost(sites.find("c5")));
        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section("abschnitt-v", "Verkehrsclub", 200,
                Arrays.asList(ev("c1", "club", "q1"), ev("c2", "presse", "q2")),
                Collections.<SectionPlan.Evidence>emptyList(), Arrays.asList(q("q1", Q1,
                        QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList()), "", sites, options());
        Map<String, String> names = new LinkedHashMap<String, String>();
        names.put("club", "Verkehrsclub");
        names.put("presse", "Verkehrsclub");
        assertEquals("no host as the speaker", names, prepared.assignment.getSourceNames());
    }

    /** A spelling counts only with a capital and as a whole word, not as part of an address. */
    @Test
    public void onlyACapitalisedWholeWordGivesTheSpelling() {
        assertEquals("Bahn", PlanSectionWriter.spelled("bahn", "bahn und bahn und bahn, sagt die Bahn"));
        assertEquals("Radwerk", PlanSectionWriter.spelled("radwerk",
                "RadWerk.example und RadWerk.example nennen es. Das sagt Radwerk."));
        assertEquals("never all in capitals", "Shimano", PlanSectionWriter.spelled("Shimano",
                "SHIMANO STEPS E8000. Shimano bietet den Antrieb an. SHIMANO"));
        assertEquals("BASt", PlanSectionWriter.spelled("BAST", "Die BASt zählt. Laut BASt sinkt die Zahl."));
        assertEquals("a short name with two capitals", "GdP", PlanSectionWriter.spelled("GDP",
                "Die GdP fordert mehr Kontrollen. Die GdP warnt."));
        assertEquals("a short name with one capital stays", "VDB", PlanSectionWriter.spelled("VDB",
                "Der Vdb meldet. Vdb und Vdb."));
        assertEquals("a name without a capital spelling stays", "radwerk", PlanSectionWriter.spelled("radwerk",
                "radwerk.example/kontakt"));
    }

    /** The review of 22.11.2026: the prompt writes a name as the source does ("Bahn"), the same for all its pages. */
    @Test
    public void theSourcesNameIsSpelledAsItsOwnTextWritesIt() {
        assertEquals("Bahn", PlanSectionWriter.spelled("BAHN", "Die Bahn baut neue Strecken. Bahnhöfe werden größer, "
                + "die Bahn wird pünktlicher, meldet BAHN aktuell auf bahn.example."));
        assertEquals("no such spelling in the text", "BAHN", PlanSectionWriter.spelled("BAHN",
                "Die Züge fahren pünktlich, die s-bahn auch."));
        assertEquals("a name of three letters only in capitals", "VDB", PlanSectionWriter.spelled("VDB",
                "Der Vdb meldet weniger Unfälle."));
        assertEquals("a host stays", "bahn.example", PlanSectionWriter.spelled("bahn.example", "Die Bahn fährt."));
        assertEquals("a spelling all in capitals is a logo's (the review of 22.11.2026)", "Rad24",
                PlanSectionWriter.spelled("Rad24", "Bei RAD24 gibt es Akkus; rad24 liefert schnell."));
        assertEquals("", PlanSectionWriter.spelled("", "Die Bahn fährt."));
        assertEquals("", PlanSectionWriter.spelled(null, "Die Bahn fährt."));
        assertEquals("Sturzwacht", PlanSectionWriter.spelled("Sturzwacht", null));

        PassageLookup rail = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("b1", "bahn-1", "https://bahn.example/laerm", "Die Bahn senkt den Lärm.",
                        "BEHOERDE", "DE"),
                new PassageLookup.Passage("b2", "bahn-2", "https://www.bahn.example/tempo", "Auch die BAHN fährt in "
                        + "Wohngebieten langsamer, sagt die Bahn.", "BEHOERDE", "DE")));
        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section("abschnitt-b", "Bahn", 200,
                Arrays.asList(ev("b1", "bahn-1", "q1"), ev("b2", "bahn-2", "q2")),
                Collections.<SectionPlan.Evidence>emptyList(), Arrays.asList(q("q1", Q1,
                        QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList()),
                "", rail, options());
        Map<String, String> names = new LinkedHashMap<String, String>();
        names.put("bahn-1", "Bahn");
        names.put("bahn-2", "Bahn");
        assertEquals("one spelling over all passages of the name", names, prepared.assignment.getSourceNames());
        assertEquals("BAHN", prepared.entryOf("b1").name);
    }

    /**
     * The review of 22.11.2026: a sentence that names the source as its own text writes it ("GdP"), or as the prompt
     * gave it from another passage of that source, names its speaker and does not go back.
     */
    @Test
    public void aSentenceNamingTheSourceAsItsTextOrThePromptWritesItIsNoFact() throws Exception {
        PassageLookup union = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("g1", "gdp-1", "https://www.gdp.example/presse", "Die GdP fordert mehr "
                        + "Blitzer an Schulen.", "VERBAND", "DE"),
                new PassageLookup.Passage("g2", "gdp-2", "https://www.gdp.example/kontrollen", "Mehr Kontrollen "
                        + "auf Autobahnen seien nötig.", "VERBAND", "DE")));
        SectionPlan.Section kontrolle = section("abschnitt-g", "Kontrolle", 60, Arrays.asList(ev("g1", "gdp-1",
                "q1"), ev("g2", "gdp-2", "q2")), Collections.<SectionPlan.Evidence>emptyList(), Arrays.asList(
                q("q1", Q1, QuestionEvidence.LABEL_DIRECT), q("q2", Q2, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Kontrolle", "Die GdP fordert mehr Blitzer an Schulen [1]. Laut GdP sind mehr Kontrollen auf "
                + "Autobahnen nötig [2].");
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Die GdP fordert", new String[]{"GEDECKT", "Die GdP fordert mehr Blitzer an Schulen",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        said.put("Laut GdP", new String[]{"GEDECKT", "Mehr Kontrollen auf Autobahnen seien nötig",
                "Die Passage sagt das.", "ALS_TATSACHE", null});
        Scripted writer = writer(drafts, new LinkedHashMap<String, String>());

        WrittenSection written = new PlanSectionWriter(writer, checker(said), union, new SentenceVerdicts(), null,
                options(), CLOCK, null).write(plan(kontrolle), kontrolle);

        assertEquals(written.getFailure(), WrittenSection.Status.OK, written.getStatus());
        assertTrue(written.getMarks().isEmpty());
        assertEquals("both sentences name the union as written", 2, written.count("zuschreibungImSatz"));
        assertEquals(0, written.count("zurueck"));
        assertTrue(writer.rewrites().isEmpty());
    }

    /** The review of 22.11.2026: the sentence check gets the source's names, so "Rad24" holds no number. */
    @Test
    public void theSentenceCheckGetsTheSourcesNames() throws Exception {
        String text = "Der Akku des Rads hält acht Stunden und lädt in drei Stunden.";
        SectionPlan.Section akku = section("abschnitt-r", "Akku", 60, Collections.singletonList(ev("r1", "rad", "q1")),
                Collections.<SectionPlan.Evidence>emptyList(), Collections.singletonList(q("q1", "Wie lange hält der "
                        + "Akku?", QuestionEvidence.LABEL_DIRECT)), Collections.<SectionPlan.Contradiction>emptyList());
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Akku", "Laut Rad24 hält der Akku acht Stunden [1].");
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Laut Rad24", says("GEDECKT", "Der Akku des Rads hält acht Stunden", "Die Passage sagt das."));

        SentenceVerdicts named = new SentenceVerdicts();
        new PlanSectionWriter(writer(drafts, new LinkedHashMap<String, String>()), checker(said),
                PassageLookup.of(Collections.singletonList(new PassageLookup.Passage("r1", "rad",
                        "https://www.rad24.example/akku", text, "HERSTELLER_HANDEL", "DE"))), named, null, options(),
                CLOCK, null).write(plan(akku), akku);
        assertEquals(1, named.size());
        assertEquals("the number is part of the source's name", Verdict.GEDECKT, named.all().get(0).getVerdict());

        SentenceVerdicts unnamed = new SentenceVerdicts();
        new PlanSectionWriter(writer(drafts, new LinkedHashMap<String, String>()), checker(said),
                PassageLookup.of(Collections.singletonList(new PassageLookup.Passage("r1", "rad", "", text,
                        "HERSTELLER_HANDEL", "DE"))), unnamed, null, options(), CLOCK, null).write(plan(akku), akku);
        assertEquals("a source without a site: 24 is a number of the sentence", Verdict.TEILWEISE,
                unnamed.all().get(0).getVerdict());
    }

    /** The review of 22.11.2026: a rewrite names the source as the prompt did, by its host where two share a name. */
    @Test
    public void aRewriteNamesTheSourceAsThePromptDid() throws Exception {
        PassageLookup shops = PassageLookup.of(Arrays.asList(
                new PassageLookup.Passage("n1", "nord", "https://nord.radhandel.example/rad", "Das Rad wiegt zwölf "
                        + "Kilo.", "HERSTELLER_HANDEL", "DE"),
                new PassageLookup.Passage("s1", "sued", "https://sued.radhandel.example/rad", "Der Akku hält acht "
                        + "Stunden.", "HERSTELLER_HANDEL", "DE")));
        SectionPlan.Section rad = section("abschnitt-r", "Rad", 60, Arrays.asList(ev("n1", "nord", "q1"),
                ev("s1", "sued", "q2")), Collections.<SectionPlan.Evidence>emptyList(), Arrays.asList(q("q1",
                "Wie schwer ist das Rad?", QuestionEvidence.LABEL_DIRECT), q("q2", "Wie lange hält der Akku?",
                QuestionEvidence.LABEL_DIRECT)), Collections.<SectionPlan.Contradiction>emptyList());
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Rad", "Das Rad wiegt zwölf Kilo [1].");
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Das Rad", null);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Das Rad", new String[]{"GEDECKT", "Das Rad wiegt zwölf Kilo", "Die Passage sagt das.",
                "ALS_TATSACHE", null});
        Scripted writer = writer(drafts, rewrites);
        new PlanSectionWriter(writer, checker(said), shops, new SentenceVerdicts(), null, options(), CLOCK, null)
                .write(plan(rad), rad);
        List<ChatMessage> asked = writer.rewrites().get(0);
        String finding = asked.get(asked.size() - 1).getContent();
        assertTrue(finding, finding.contains("(nord.radhandel.example)"));
    }

    private static WrittenSection sample(String id, int words) {
        return new WrittenSection(id, "Titel " + id, "Kapitel", 100, WrittenSection.Status.OK, "", "Ein Satz [1].",
                words, Collections.singletonList(new WrittenSection.Citation(1, "p1", "stadt-a", P1)), null, null,
                null, null, "m", "h", 1, 1L, 1L);
    }

    private static List<String> passageIds(List<EvidencePassage> passages) {
        List<String> out = new ArrayList<String>();
        for (EvidencePassage passage : passages) {
            out.add(passage.getPassageId());
        }
        return out;
    }
    /**
     * The books of 10.12.2026: one statement strung together once per source, a section that opens with a reference
     * back. Such a sentence goes back once although the check found it covered, and the new one is kept only when it
     * is covered as well and of a good shape ({@link TextShape}).
     */
    @Test
    public void aSentenceOfABadShapeGoesBackOnceAndIsReplacedOnlyByOneOfAGoodShape() throws Exception {
        String twice = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1] und mindert den Lärm in Wohnstraßen "
                + "spürbar [1].";
        String once = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", twice);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Tempo 30 senkt", once);
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        said.put("Diese Regel", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        said.put("Dies zeigen", says("GEDECKT", "Messungen ergaben drei Dezibel weniger", "Die Passage sagt das."));
        Scripted writer = writer(drafts, rewrites);
        WrittenSection written = new PlanSectionWriter(writer, checker(said), lookup(), new SentenceVerdicts(), null,
                options().withAttributionTail(false), CLOCK, null).write(plan(watch()), watch());
        assertEquals(once, written.getText());
        assertEquals(1, written.count("formZurueck"));
        assertEquals(1, written.count("formBehoben"));
        assertEquals(1, written.count("ueberarbeitet"));
        // by kind, for the run's report: found, sent back, put right, and what the shape alone cost
        String restates = PlanSectionWriter.SHAPE_RESTATES;
        assertEquals(1, written.count(PlanSectionWriter.shapeCount(restates, "Funde")));
        assertEquals(1, written.count(PlanSectionWriter.shapeCount(restates, "Zurueck")));
        assertEquals(1, written.count(PlanSectionWriter.shapeCount(restates, "Behoben")));
        assertEquals(0, written.count(PlanSectionWriter.shapeCount(PlanSectionWriter.SHAPE_POINTS_BACK, "Funde")));
        assertEquals(1, written.count("formNurAufrufe"));
        assertEquals("the new sentence was checked once", 1, written.count("formNurPruefGefragt"));
        assertTrue(written.getMarks().isEmpty());
        String prompt = writer.rewrites().get(0).get(1).getContent();
        assertTrue(prompt, prompt.contains("WHAT THE CHECK FOUND:\n- " + PlanSectionWriter.RESTATE_FINDING + "\n"));

        // a rewrite that says it twice again is no better: the sentence stays as it was
        rewrites.put("Tempo 30 senkt", "Tempo 30 senkt den Lärm in Wohnstraßen [1] und mindert den Lärm in "
                + "Wohnstraßen deutlich [1].");
        WrittenSection kept = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options().withAttributionTail(false), CLOCK, null)
                .write(plan(watch()), watch());
        assertEquals(twice, kept.getText());
        assertEquals(1, kept.count("formZurueck"));
        assertEquals(0, kept.count("formBehoben"));
        assertEquals(0, kept.count("ueberarbeitet"));
        assertEquals(1, kept.count(PlanSectionWriter.shapeCount(restates, "VerworfenFormBleibt")));

        // the first sentence of a section that refers back goes back; the same reference further in does not
        drafts.put("Überwachung", "Diese Regel senkt den Lärm in Wohnstraßen deutlich [1].");
        rewrites.put("Diese Regel", once);
        Scripted opening = writer(drafts, rewrites);
        WrittenSection opened = new PlanSectionWriter(opening, checker(said), lookup(), new SentenceVerdicts(), null,
                options().withAttributionTail(false), CLOCK, null).write(plan(watch()), watch());
        assertEquals(once, opened.getText());
        assertTrue(opening.rewrites().get(0).get(1).getContent().contains(PlanSectionWriter.POINTS_BACK_FINDING));
        assertEquals(1, opened.count(PlanSectionWriter.shapeCount(PlanSectionWriter.SHAPE_POINTS_BACK, "Behoben")));
        drafts.put("Überwachung", once + " Dies zeigen Messungen in Wohnstraßen [1].");
        WrittenSection inside = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options().withAttributionTail(false), CLOCK, null)
                .write(plan(watch()), watch());
        assertEquals(once + " Dies zeigen Messungen in Wohnstraßen [1].", inside.getText());
        assertEquals(0, inside.count("formZurueck"));

        assertEquals(Arrays.asList(PlanSectionWriter.RESTATE_FINDING), PlanSectionWriter.shapeFindings(twice, false,
                true));
        assertEquals(Arrays.asList(PlanSectionWriter.BLEND_FINDING), PlanSectionWriter.shapeFindings("Während der "
                + "klassische Einsatz erfolgt das System am Balkongeländer, so n-tv.de an, dass auch andere Orte "
                + "infrage kommen [29].", false, true));
        assertTrue("two constructions are asked of a German book only", PlanSectionWriter.shapeFindings("Während "
                + "der klassische Einsatz erfolgt das System am Balkongeländer, so n-tv.de an, dass auch andere Orte "
                + "infrage kommen [29].", false, false).isEmpty());
    }

    /**
     * The review of 11.12.2026: a rewrite without its full stop would fuse with the next sentence into one that no check
     * judged; it is not taken.
     */
    @Test
    public void aRewriteThatWouldFuseWithTheNextSentenceIsNotTaken() throws Exception {
        String twice = "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1] und mindert den Lärm in Wohnstraßen "
                + "spürbar [1].";
        String next = "Messungen ergaben drei Dezibel weniger [1].";
        Map<String, String> drafts = new LinkedHashMap<String, String>();
        drafts.put("Überwachung", twice + " " + next);
        Map<String, String> rewrites = new LinkedHashMap<String, String>();
        rewrites.put("Tempo 30 senkt", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich [1]");
        Map<String, String[]> said = new LinkedHashMap<String, String[]>();
        said.put("Tempo 30 senkt", says("GEDECKT", "Tempo 30 senkt den Lärm in Wohnstraßen deutlich",
                "Die Passage sagt das."));
        said.put("Messungen ergaben", says("GEDECKT", "Messungen ergaben drei Dezibel weniger",
                "Die Passage sagt das."));
        WrittenSection written = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options().withAttributionTail(false), CLOCK, null)
                .write(plan(watch()), watch());
        assertEquals(twice + " " + next, written.getText());
        assertEquals(1, written.count("formZurueck"));
        assertEquals(0, written.count("formBehoben"));
        assertEquals(0, written.count("ueberarbeitet"));
        assertEquals(1, written.count(PlanSectionWriter.shapeCount(PlanSectionWriter.SHAPE_RESTATES,
                "VerworfenSatzzeichen")));

        // at the end of the section it would stand without its full stop
        drafts.put("Überwachung", next + " " + twice);
        WrittenSection last = new PlanSectionWriter(writer(drafts, rewrites), checker(said), lookup(),
                new SentenceVerdicts(), null, options().withAttributionTail(false), CLOCK, null)
                .write(plan(watch()), watch());
        assertEquals(next + " " + twice, last.getText());
        assertEquals(0, last.count("ueberarbeitet"));
        assertEquals(1, last.count(PlanSectionWriter.shapeCount(PlanSectionWriter.SHAPE_RESTATES,
                "VerworfenSatzzeichen")));
    }

    /** A source the run names by its host where its site's own name is a word: the prompt gives the host. */
    @Test
    public void aSourceTheRunNamesByItsHostIsNamedSoInThePrompt() {
        PassageLookup.Passage blog = new PassageLookup.Passage("p7", "s7", "https://balkonkraftwerk.blog/wechselrichter",
                "Der Wechselrichter macht aus Gleichstrom Wechselstrom.", "HERSTELLER_HANDEL", "",
                "balkonkraftwerk.blog");
        assertEquals("balkonkraftwerk.blog", PlanSectionWriter.sourceName(blog));
        PassageLookup.Passage plain = new PassageLookup.Passage("p7", "s7", "https://balkonkraftwerk.blog/wechselrichter",
                "Der Wechselrichter macht aus Gleichstrom Wechselstrom.", "HERSTELLER_HANDEL", "");
        assertEquals("Balkonkraftwerk", PlanSectionWriter.sourceName(plain));
        assertEquals("after the verb („… laut balkonkraftwerk.blog …“) or at the very end („…, so "
                + "balkonkraftwerk.blog.“), one of the two, never both together",
                PlanSectionWriter.speakerExample("HERSTELLER_HANDEL", PlanSectionWriter.sourceName(blog), true));
    }

    /**
     * The B2 runs of 11.12.2026 joined the example's two places into „…, so laut X“ (three sentences), which no rule
     * takes for an attribution. Its "so" goes before the check, and only where the words after „laut“ are exactly a
     * name of a source whose marker stands right beside them; the frame left then names the source of that marker.
     */
    @Test
    public void aSoBeforeLautGoesOnlyWhereTheNameIsTheSourceBesideIt() {
        Map<Integer, List<String>> byMarker = new HashMap<Integer, List<String>>();
        byMarker.put(5, Arrays.asList("reduco.de", "Reduco"));
        byMarker.put(8, Collections.singletonList("Regional-Photovoltaik"));
        byMarker.put(12, Collections.singletonList("Solakon"));
        byMarker.put(19, Collections.singletonList("Ecoflow"));
        byMarker.put(24, Collections.singletonList("42watt"));
        byMarker.put(28, Collections.singletonList("Balkonkraftwerk-Fachhandel"));
        java.util.function.Function<Integer, List<String>> names = n -> byMarker.containsKey(n) ? byMarker.get(n)
                : Collections.<String>emptyList();
        // the name right before its own marker
        String run = "Die Registrierung erfolgt über das Portal [12], so laut Balkonkraftwerk-Fachhandel [28] und "
                + "laut Reduco [5].";
        String fixed = PlanSectionWriter.withoutSoBeforeLaut(run, names);
        assertEquals("Die Registrierung erfolgt über das Portal [12], laut Balkonkraftwerk-Fachhandel [28] und laut "
                + "Reduco [5].", fixed);
        assertFalse(VisibleAttribution.attributes(run, 28, byMarker.get(28), "HERSTELLER_HANDEL"));
        assertTrue(VisibleAttribution.attributes(fixed, 28, byMarker.get(28), "HERSTELLER_HANDEL"));
        assertEquals("Eine Anmeldung ist nur in Ausnahmefällen möglich, laut Regional-Photovoltaik [8] und Ecoflow "
                + "[19].", PlanSectionWriter.withoutSoBeforeLaut("Eine Anmeldung ist nur in Ausnahmefällen möglich, "
                + "so laut Regional-Photovoltaik [8] und Ecoflow [19].", names));
        // at the end of the sentence, the source of the group before the comma
        assertEquals("Der Ertrag steigt um ein Drittel [5], laut Reduco.", PlanSectionWriter.withoutSoBeforeLaut(
                "Der Ertrag steigt um ein Drittel [5], so laut Reduco.", names));
        assertEquals("a site's address as its name", "Der Ertrag steigt [5], laut reduco.de.",
                PlanSectionWriter.withoutSoBeforeLaut("Der Ertrag steigt [5], so laut reduco.de.", names));
        // the name between commas, the marker after the claim (the second review of job B4)
        String between = "Der Lüfter läuft, so laut Reduco, auch nachts sehr leise [5].";
        String cleaned = PlanSectionWriter.withoutSoBeforeLaut(between, names);
        assertEquals("Der Lüfter läuft, laut Reduco, auch nachts sehr leise [5].", cleaned);
        assertFalse(VisibleAttribution.attributes(between, 5, byMarker.get(5), "HERSTELLER_HANDEL"));
        assertTrue(VisibleAttribution.attributes(cleaned, 5, byMarker.get(5), "HERSTELLER_HANDEL"));
        for (String same : new String[]{
                // a body the cited page names is not its source
                "Die Vergütung liegt bei 7,70 Cent, so laut Bundesnetzagentur [24].",
                "Die Vergütung liegt bei 7,70 Cent [24], so laut Bundesnetzagentur.",
                // "so laut" as "so loud"
                "Das Gerät ist so laut wie ein Föhn [19].",
                "Der Lüfter ist, so laut er auch klingt, sparsam [19].",
                "Der Wechselrichter brummt, so laut, dass man ihn hört [19].",
                // a name and more before the marker
                "Die Anlage ist erlaubt, so laut Reduco und anderen Anbietern [5].",
                // the name of another source than the one beside it
                "Die Anlage ist erlaubt, so laut Reduco [8].",
                "Die Anlage ist erlaubt [8], so laut Reduco.",
                // not the end of the sentence
                "Die Anlage ist erlaubt [5], so laut Reduco wohl auch künftig [12].",
                "Ohne Komma so laut Reduco [5].",
                // between commas: another source's name, or the group in the next sentence
                "Die Vergütung liegt, so laut Bundesnetzagentur, bei 7,70 Cent [24].",
                "Der Lüfter läuft, so laut Reduco, auch nachts leise. Das Amt prüft das [5]."}) {
            assertEquals(same, PlanSectionWriter.withoutSoBeforeLaut(same, names));
        }
    }

    /**
     * A bracket of digits that is no marker (an article number, an EAN) after „so laut“ (the review of job B4): the
     * number groups are read as markers are, up to three digits, so such a text stays as it is instead of failing the
     * section on a number too large to parse.
     */
    @Test
    public void aBracketOfManyDigitsIsNoMarkerGroupForTheSo() {
        java.util.function.Function<Integer, List<String>> names = n -> Collections.singletonList("Reduco");
        for (String text : Arrays.asList("Der Wert stieg deutlich, so laut Amt [3000000000].",
                "Der Lüfter ist, so laut er auch klingt, sparsam (Artikelnummer [4006381333931]) [19].",
                "Die EAN lautet [4006381333931], so laut Reduco.")) {
            assertEquals(text, PlanSectionWriter.withoutSoBeforeLaut(text, names));
        }
        assertEquals("a marker still counts", "Der Lüfter läuft leise [19], laut Reduco.",
                PlanSectionWriter.withoutSoBeforeLaut("Der Lüfter läuft leise [19], so laut Reduco.", names));
    }

    /**
     * The books of 11.12.2026 opened 41 to 61 % of their sentences with „Laut …“, the place the former example („laut
     * Sturzwacht“) left open. The example now shows the speaker after the verb or at the end of the sentence; every
     * form it shows must be one the code takes as the speaker for the marker, wherever the writer puts the marker,
     * or the sentence check would count the claim as a fact and send the sentence back.
     */
    @Test
    public void everyPlaceTheExampleShowsNamesTheSpeakerForTheMarker() {
        java.util.regex.Pattern quoted = java.util.regex.Pattern.compile("[„\"]([^“\"]+)[“\"]");
        for (String kind : Arrays.asList("HERSTELLER_HANDEL", "VERBAND")) {
            for (String name : Arrays.asList("Sturzwacht", "")) {
                for (boolean german : new boolean[] {true, false}) {
                    String full = PlanSectionWriter.speakerExample(kind, name, german);
                    assertTrue(full, full.startsWith(german ? "after the verb (" : "in the middle ("));
                    // the passage note shows the same two places without the words around them
                    for (String example : Arrays.asList(full, PlanSectionWriter.noteExample(kind, name, german))) {
                        java.util.regex.Matcher forms = quoted.matcher(example);
                        assertTrue(example, forms.find());
                        String inside = forms.group(1).replace("…, ", "").replace(", …", "").replace("… ", "")
                                .replace(" …", "");
                        assertTrue(example, forms.find());
                        String end = forms.group(1);
                        assertTrue("the end form follows the claim: " + example, end.startsWith("…, "));
                        assertTrue("the end form ends the sentence: " + example, end.endsWith("."));
                        end = end.substring(3, end.length() - 1);
                        assertFalse(example, forms.find());
                        // the B2 runs of 11.12.2026 joined the two places into „…, so laut X“, which no rule takes
                        assertFalse(example, example.contains("so laut"));
                        List<String> names = name.isEmpty() ? Collections.<String>emptyList()
                                : Collections.singletonList(name);
                        List<String> sentences = german
                                ? Arrays.asList("Die Anlage erzeugt " + inside + " im Jahr 600 Kilowattstunden [1].",
                                "Die Anlage erzeugt im Jahr 600 Kilowattstunden, " + end + " [1].",
                                "Die Anlage erzeugt im Jahr 600 Kilowattstunden [1], " + end + ".")
                                : Arrays.asList("The plant, " + inside + ", yields 600 kilowatt hours a year [1].",
                                "The plant yields 600 kilowatt hours a year, " + end + " [1].",
                                "The plant yields 600 kilowatt hours a year [1], " + end + ".");
                        for (String sentence : sentences) {
                            assertTrue(kind + ": " + sentence,
                                    VisibleAttribution.attributes(sentence, 1, names, kind));
                        }
                    }
                }
            }
        }
        assertFalse("the vendor's form is no association's", VisibleAttribution.attributes("Die Anlage erzeugt im "
                + "Jahr 600 Kilowattstunden, so der Anbieter [1].", 1, Collections.<String>emptyList(), "VERBAND"));
    }

    /**
     * A17: the pack seats its hosts by the tier the run gave a source (here a shop's page the run put in the first
     * tier takes its seat before the trade press), while the counts the report names "aus Gesetz, Behörde und
     * Wissenschaft" stay by the kind of the source.
     */
    @Test
    public void thePackSeatsByTheRunsTierAndCountsTheFirstTierByKind() {
        List<PassageLookup.Passage> passages = new ArrayList<PassageLookup.Passage>();
        List<SectionPlan.Evidence> evidence = new ArrayList<SectionPlan.Evidence>();
        for (int i = 1; i <= 12; i++) {
            passages.add(hosted("x" + i, "shop" + (i % 3) + ".example", "HERSTELLER_HANDEL").withTier(3));
        }
        passages.add(hosted("x13", "www.amt.example", "BEHOERDE_UNFALLVERSICHERUNG").withTier(1));
        passages.add(hosted("x14", "presse.example", "FACHPRESSE").withTier(2));
        passages.add(hosted("x15", "shop9.example", "HERSTELLER_HANDEL").withTier(1));
        for (PassageLookup.Passage passage : passages) {
            evidence.add(ev(passage.getPassageId(), passage.getSourceId(), "q1"));
        }
        SectionPlan.Section section = section("s1", "Lärm", 400, evidence,
                Collections.<SectionPlan.Evidence>emptyList(),
                Collections.singletonList(q("q1", Q1, QuestionEvidence.LABEL_DIRECT)),
                Collections.<SectionPlan.Contradiction>emptyList());

        PlanSectionWriter.Prepared prepared = PlanSectionWriter.prepare(section, "", PassageLookup.of(passages),
                options());

        assertEquals("the first 5 stay; the two hosts of the run's first tier take seats, then the trade press",
                Collections.singletonList(Arrays.asList(1, 2, 3, 4, 5, 13, 15, 14, 6, 7, 8, 9, 10, 11, 12)),
                prepared.assignment.getKeyPointPassages());
        Map<String, Integer> counts = prepared.handed();
        assertEquals("by kind only the authority is of the first tier", 1, counts.get("ersteStufe").intValue());
        assertEquals(1, counts.get("ersteStufeAnSchreiber").intValue());
    }

    /**
     * The writer's package seats its hosts by the tier the book run gave a source (A17: one per host, a self-interested
     * page in the third tier) where it gave one, else by the source's kind; the passage keeps everything else.
     */
    @Test
    public void theTierTheRunGaveASourceStandsBeforeTheTierOfItsKind() {
        PassageLookup.Passage portal = new PassageLookup.Passage("p1", "s1", "https://portal.example/a", "Text.",
                "KANZLEI_BERATUNG", "DE", "Portal");
        assertEquals("by its kind alone", 2, PlanSectionWriter.tierOf(portal));
        PassageLookup.Passage setBack = portal.withTier(3);
        assertEquals(3, PlanSectionWriter.tierOf(setBack));
        assertEquals(0, portal.getTier());
        assertEquals(Arrays.asList("p1", "s1", "https://portal.example/a", "Text.", "KANZLEI_BERATUNG", "DE", "Portal"),
                Arrays.asList(setBack.getPassageId(), setBack.getSourceId(), setBack.getSourceUrl(),
                        setBack.getText(), setBack.getSourceKind(), setBack.getLegalSpace(),
                        setBack.getSourceName()));
        assertEquals("a host of the first tier lifts its page", 1, PlanSectionWriter.tierOf(new PassageLookup.Passage(
                "p2", "s2", "https://amt.example/b", "Text.", "SONSTIGE", "").withTier(1)));
        assertEquals("no tier and a tier out of range leave the kind to decide", 2,
                PlanSectionWriter.tierOf(portal.withTier(0)));
        assertEquals(2, PlanSectionWriter.tierOf(portal.withTier(4)));
        assertEquals(3, PlanSectionWriter.tierOf(setBack.withTier(-1).withTier(3)));
    }
}
