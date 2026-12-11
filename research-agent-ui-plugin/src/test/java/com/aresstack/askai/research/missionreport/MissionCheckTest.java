package com.aresstack.askai.research.missionreport;

import com.aresstack.askai.research.manuscript.ManuscriptCitation;
import com.aresstack.askai.research.manuscript.SectionRevision;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.memory.ResearchMemory;
import com.aresstack.askai.research.memory.ResearchQuestion;
import com.aresstack.askai.research.memory.ResearchTopic;
import com.aresstack.askai.research.sentencecheck.SentenceCheck;
import com.aresstack.askai.research.sentencecheck.SentenceVerdict;
import com.aresstack.askai.research.sentencecheck.SentenceVerdict.Attribution;
import com.aresstack.askai.research.sentencecheck.SentenceVerdict.Jurisdiction;
import com.aresstack.askai.research.sentencecheck.SentenceVerdict.Kind;
import com.aresstack.askai.research.sentencecheck.SentenceVerdict.Verdict;
import com.aresstack.askai.research.sentencecheck.SentenceVerdicts;
import com.google.gson.JsonObject;
import org.junit.Test;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The mission report on a small self-written book about city traffic: what it lists and what it never claims. */
public class MissionCheckTest {

    static final String P1 = "In den Tempo-30-Zonen der Stadt sank die Zahl der Unfälle mit Verletzten im ersten Jahr "
            + "um 25 Prozent. Die Verwaltung führt das auf die kürzeren Bremswege zurück.";
    static final String P2 = "Geschützte Radwege trennen den Rad- vom Autoverkehr durch Poller und Bordsteine. Seit "
            + "dem "
            + "Umbau melden die Radfahrer weniger Beinaheunfälle.";
    static final String P3 = "Der Gemeinderat berät im Herbst über neue Gebühren für das Anwohnerparken in der "
            + "Innenstadt.";
    static final String P4 = "Über Tempo 30 auf Hauptstraßen entscheidet in Österreich die Bezirkshauptmannschaft nach "
            + "einer Prüfung der Verkehrssicherheit.";
    static final String P5 = "An drei Grundschulen sichern ehrenamtliche Lotsen die Schulwege am Morgen.";
    static final String P6 = "Lieferwagen halten in der Altstadt oft in zweiter Reihe, weil Ladezonen fehlen.";
    static final String P7 = "Elterntaxis vor den Schulen gefährden Kinder, die zu Fuß kommen.";

    static final String S1 = "In Tempo-30-Zonen sank die Zahl der Unfälle mit Verletzten um 25 Prozent [1].";
    static final String S2 = "Lieferwagen halten oft in zweiter Reihe [2].";
    static final String S3 = "Hauptstraßen bleiben meist bei Tempo 50.";
    static final String S4 = "Die Stadt plant weitere Zonen [1, 3].";
    static final String S5 = "Geschützte Radwege trennen Rad- und Autoverkehr [1].";
    static final String S6 = "Schulwege werden mit Lotsen gesichert [1].";

    static final long TIME = 1_763_800_000_000L;

    static ResearchMemory memory() throws Exception {
        ResearchMemory memory = new ResearchMemory();
        memory.addTopic(ResearchTopic.ofCard("K1", "Tempo 30", "karte-1", 0, TIME));
        memory.addTopic(ResearchTopic.ofCard("K2", "Radwege", "karte-2", 0, TIME));
        memory.addTopic(ResearchTopic.ofCard("K3", "Parken", "karte-3", 0, TIME));
        ResearchTopic schools = ResearchTopic.found("T1", "Schulwege", "", Collections.singletonList(
                new ResearchTopic.Finding("s-schule", "p5", "ehrenamtliche Lotsen")), "gemma4:e2b", TIME);
        memory.addTopic(schools);
        memory.addTopic(found("T2", "Lieferverkehr", "p6"));
        memory.addTopic(found("T3", "Fahrradhelme im Ausland", "p8"));
        memory.addTopic(found("T4", "E-Scooter", "p9"));
        memory.addTopic(found("T5", "Carsharing", "p10"));
        memory.addTopic(found("T6", "Ladezonen", "p11"));
        ResearchTopic parentsTaxis = found("T7", "Elterntaxis", "p7");
        memory.addTopic(parentsTaxis);
        memory.updateTopic(schools.withFence(ResearchTopic.Fence.INNEN, "Schulwege sind Stadtverkehr", "m", TIME)
                .withMerged(Collections.singletonList(parentsTaxis), "m", TIME));
        fence(memory, "T2", ResearchTopic.Fence.INNEN, "");
        fence(memory, "T3", ResearchTopic.Fence.AUSSEN, "anderer Rechtsraum");
        fence(memory, "T4", ResearchTopic.Fence.UNKLAR, "Grenzfall");
        fence(memory, "T5", ResearchTopic.Fence.INNEN, "");
        fence(memory, "T6", ResearchTopic.Fence.INNEN, "");

        memory.addQuestion(question("F1", "Wie wirkt Tempo 30 auf die Zahl der Unfälle?", "K1"));
        memory.addQuestion(question("F2", "Welche Radwege trennen Rad- und Autoverkehr sicher?", "K2"));
        memory.addQuestion(question("F3", "Was kostet Anwohnerparken?", "K3"));
        memory.addQuestion(question("F4", "Wer entscheidet über Tempo 30 auf Hauptstraßen?", "K1"));
        memory.record(EvidenceVerdict.judged("F1", "p1", "s-amt", "https://amt.example/tempo30", P1,
                EvidenceVerdict.Kind.BELEGT, "sank die Zahl der Unfälle mit Verletzten im ersten Jahr um 25 Prozent",
                "nennt den Rückgang", "gemma4:12b", 1, TIME));
        memory.record(EvidenceVerdict.judged("F2", "p2", "s-verband", "https://verband.example/radwege", P2,
                EvidenceVerdict.Kind.BELEGT, "trennen den Rad- vom Autoverkehr durch Poller und Bordsteine",
                "nennt die Trennung", "gemma4:12b", 1, TIME));
        memory.record(EvidenceVerdict.judged("F3", "p3", "s-rat", "https://rat.example/parken", P3,
                EvidenceVerdict.Kind.HINWEIS, "", "nur eine Beratung", "gemma4:12b", 1, TIME));
        memory.record(EvidenceVerdict.judged("F4", "p4", "s-kanzlei", "https://kanzlei.example/at", P4,
                EvidenceVerdict.Kind.KEIN, "", "Österreich", "gemma4:12b", 1, TIME));
        return memory;
    }

    static ResearchTopic found(String id, String name, String passageId) {
        return ResearchTopic.found(id, name, "", Collections.singletonList(
                new ResearchTopic.Finding("s-" + id, passageId, name)), "gemma4:e2b", TIME);
    }

    static void fence(ResearchMemory memory, String id, ResearchTopic.Fence fence, String reason) throws Exception {
        memory.updateTopic(memory.topic(id).withFence(fence, reason, "gemma4:12b", TIME));
    }

    static ResearchQuestion question(String id, String text, String topicId) {
        return ResearchQuestion.open(id, text, topicId, ResearchQuestion.Origin.KONZEPT, TIME);
    }

    static List<BookSection> sections() {
        return Arrays.asList(
                new BookSection("s1", "Tempo 30 in der Stadt", 120, S1 + " " + S2 + " " + S3 + "\n\n" + S4,
                        Arrays.asList(new BookSection.Citation(1, "p1", "s-amt", P1),
                                new BookSection.Citation(2, "p6", "s-hersteller", P6),
                                new BookSection.Citation(3, "p4", "s-kanzlei", P4))),
                new BookSection("s2", "Radwege", 80, S5,
                        Collections.singletonList(new BookSection.Citation(1, "p2", "s-verband", P2))),
                new BookSection("s3", "Schulwege", 60, S6,
                        Collections.singletonList(new BookSection.Citation(1, "p5", "s-schule", P5))));
    }

    /** The sentence check's findings by the sentence without markers. */
    static SentenceLookup lookup() {
        Map<String, SentenceLookup.State> states = new HashMap<String, SentenceLookup.State>();
        states.put(SentenceVerdict.plain(S1), new SentenceLookup.State(Verdict.GEDECKT, false, false));
        states.put(SentenceVerdict.plain(S2), new SentenceLookup.State(Verdict.TEILWEISE, false, false));
        states.put(SentenceVerdict.plain(S4), new SentenceLookup.State(Verdict.NICHT_GEDECKT, false, true));
        states.put(SentenceVerdict.plain(S5), new SentenceLookup.State(Verdict.GEDECKT, true, false));
        return (sentence, cited) -> {
            SentenceLookup.State state = states.get(SentenceVerdict.plain(sentence));
            return state == null ? SentenceLookup.State.UNCHECKED : state;
        };
    }

    static List<Placement> placements() {
        return Arrays.asList(
                Placement.ownSection("K1", "s1", null),
                Placement.ownSection("K2", "s2", null),
                Placement.notTaken("K3", "nur ein Hinweis"),
                Placement.ownSection("T1", "s3", null),
                Placement.notTaken("T7", "steht unter Schulwege"),
                Placement.mergedInto("T2", "s1", "zu klein für einen eigenen Abschnitt", null),
                Placement.notTaken("T6", "zu wenig Stoff"),
                Placement.notTaken("T99", "unbekannt"));
    }

    static Map<String, MissionCheck.SourceInfo> sources() {
        Map<String, MissionCheck.SourceInfo> sources = new LinkedHashMap<String, MissionCheck.SourceInfo>();
        sources.put("s-amt", new MissionCheck.SourceInfo("BEHOERDE_UNFALLVERSICHERUNG", "DE"));
        sources.put("s-hersteller", new MissionCheck.SourceInfo("HERSTELLER_HANDEL", "DE"));
        sources.put("s-kanzlei", new MissionCheck.SourceInfo("KANZLEI_BERATUNG", "AT"));
        sources.put("s-verband", new MissionCheck.SourceInfo("verband", "de"));
        return sources;
    }

    static List<MissionCheck.ContradictionRecord> contradictions() {
        return Arrays.asList(
                new MissionCheck.ContradictionRecord("W1", "FRAGE", "F1", "https://amt.example/tempo30",
                        "https://kanzlei.example/at", "WIDERSPRUCH", "OFFEN"),
                new MissionCheck.ContradictionRecord("W2", "THEMA", "K2", "https://verband.example/radwege",
                        "https://rat.example/parken", "UNKLAR", ""),
                new MissionCheck.ContradictionRecord("W3", "FRAGE", "F1", "a", "b", "WIDERSPRUCH",
                        "IM_TEXT_DARGESTELLT"),
                new MissionCheck.ContradictionRecord("W4", "FRAGE", "F2", "a", "b", "VEREINBAR", "OFFEN"),
                new MissionCheck.ContradictionRecord("W5", "FRAGE", "F2", "a", "b", "", "OFFEN"),
                new MissionCheck.ContradictionRecord("W6", "THEMA", "K1", "a", "b", "WIDERSPRUCH",
                        "VOM_NUTZER_ENTSCHIEDEN"));
    }

    static MissionReport report() throws Exception {
        return new MissionCheck(memory()).sections(sections()).sentences(lookup()).placements(placements())
                .contradictions(contradictions()).sources(sources()).requested(6000, 9000).report(TIME);
    }

    static MissionReport.TopicLine topic(List<MissionReport.TopicLine> lines, String id) {
        for (MissionReport.TopicLine line : lines) {
            if (line.getTopic().getId().equals(id)) {
                return line;
            }
        }
        return null;
    }

    static MissionReport.QuestionLine question(MissionReport report, String id) {
        for (MissionReport.QuestionLine line : report.getQuestions()) {
            if (line.getQuestion().getId().equals(id)) {
                return line;
            }
        }
        return null;
    }

    @Test
    public void aTopicIsTreatedOnlyWithACoveredSentenceThatCitesOneOfItsPassages() throws Exception {
        MissionReport report = report();
        MissionReport.TopicLine speed = topic(report.getConceptTopics(), "K1");
        assertTrue(speed.isTreated());
        assertEquals("S1 (GEDECKT) and S4 (NICHT_GEDECKT) cite p1, the evidence of F1", 2,
                speed.getCounts().getSentences());
        assertEquals(1, speed.getCounts().getCovered());
        assertEquals(1, speed.getCounts().getNotCovered());
        assertTrue(topic(report.getConceptTopics(), "K2").isTreated());

        MissionReport.TopicLine parking = topic(report.getConceptTopics(), "K3");
        assertFalse("a lead nobody cites treats nothing", parking.isTreated());
        assertEquals(0, parking.getCounts().getSentences());

        MissionReport.TopicLine schools = topic(report.getFoundTopics(), "T1");
        assertFalse("its own section with a heading, but its only sentence is unchecked", schools.isTreated());
        assertEquals(1, schools.getCounts().getUnchecked());
        assertEquals(Placement.Fate.EIGENER_ABSCHNITT, schools.getPlacement().getFate());
        assertEquals("the placement of a merged topic does not take the best fate away", "Schulwege",
                schools.getSectionTitle());
        assertEquals("the findings of the merged topic count", 2, schools.getFindings());

        MissionReport.TopicLine delivery = topic(report.getFoundTopics(), "T2");
        assertFalse("TEILWEISE treats nothing", delivery.isTreated());
        assertEquals(1, delivery.getCounts().getPartial());

        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("  Tempo 30: behandelt, 1 gedeckter Satz (0 teilweise, 1 nicht gedeckt, 0 nicht "
                + "geprüft). Eigener Abschnitt „Tempo 30 in der Stadt“. 2 Fragen; Belegt: 1 (1 Quelle) · "
                + "Weiterführender Hinweis: 0.\n"));
        assertTrue(text, text.contains("  Parken: nicht behandelt, kein gedeckter Satz (0 teilweise, 0 nicht gedeckt, "
                + "0 nicht geprüft). Nicht aufgenommen: nur ein Hinweis. 1 Frage; Belegt: 0 · Weiterführender "
                + "Hinweis: 1.\n"));
        assertTrue(text, text.contains("„Behandelt“ heißt: mindestens ein Satz im Text, den der Satzprüfer als gedeckt "
                + "beurteilt hat"));
    }

    @Test
    public void everyFoundTopicHasItsFateAndReasonAndUnknownPlanEntriesAreNamed() throws Exception {
        MissionReport report = report();
        List<String> order = new ArrayList<String>();
        for (MissionReport.TopicLine line : report.getFoundTopics()) {
            order.add(line.getTopic().getId());
        }
        assertEquals("placed, merged, left out, outside, unclear, no fate; T7 stands in T1",
                Arrays.asList("T1", "T2", "T6", "T3", "T4", "T5"), order);
        assertEquals(Collections.singletonList("T99"), report.getUnknownPlacements());
        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("  Schulwege: nicht behandelt, kein gedeckter Satz (0 teilweise, 0 nicht "
                + "gedeckt, 1 nicht geprüft). Eigener Abschnitt „Schulwege“. Zaun: innen. Zusammengeführt aus 2 "
                + "Vorschlägen. Fundstellen: 2. 0 Fragen; Kein Beleg gefunden.\n"));
        assertTrue(text, text.contains("Lieferverkehr: nicht behandelt, kein gedeckter Satz (1 teilweise, 0 nicht "
                + "gedeckt, 0 nicht geprüft). Aufgegangen in „Tempo 30 in der Stadt“ (zu klein für einen eigenen "
                + "Abschnitt)."));
        assertTrue(text, text.contains("Ladezonen: nicht behandelt, kein gedeckter Satz (0 teilweise, 0 nicht gedeckt, "
                + "0 nicht geprüft). Nicht aufgenommen: zu wenig Stoff."));
        assertTrue(text, text.contains("Fahrradhelme im Ausland: nicht behandelt, kein gedeckter Satz (0 teilweise, 0 "
                + "nicht gedeckt, 0 nicht geprüft). Nicht im Buch: außerhalb des Weidezauns (anderer Rechtsraum). "
                + "Zaun: außen."));
        assertTrue(text, text.contains("E-Scooter: nicht behandelt, kein gedeckter Satz (0 teilweise, 0 nicht gedeckt, "
                + "0 nicht geprüft). Nicht im Buch: Zugehörigkeit unklar, wartet auf eine Entscheidung (Grenzfall). "
                + "Zaun: unklar."));
        assertTrue(text, text.contains("Carsharing: nicht behandelt, kein gedeckter Satz (0 teilweise, 0 nicht "
                + "gedeckt, "
                + "0 nicht geprüft). Kein Verbleib im Abschnittsplan vermerkt. Zaun: innen."));
        assertTrue(text, text.contains("  Der Abschnittsplan nennt 1 Thema, das das Gedächtnis nicht kennt: T99.\n"));
        assertTrue(text, text.contains("\nNeu gefundene Themen (6)\n"));
        assertTrue(text, text.contains("\nThemen des Konzepts (3)\n"));
    }

    @Test
    public void everyQuestionIsListedWithItsEvidenceOrKeinBelegAndTheSentencesThatCiteIt() throws Exception {
        MissionReport report = report();
        assertEquals(4, report.getQuestions().size());
        MissionReport.QuestionLine speed = question(report, "F1");
        assertEquals(2, speed.getCitedSentences());
        assertEquals(1, speed.getCoveredSentences());
        assertEquals("Tempo 30", speed.getTopicName());
        assertEquals(0, question(report, "F3").getCitedSentences());
        assertEquals("a passage judged KEIN for the question is no evidence of it, even when cited", 0,
                question(report, "F4").getCitedSentences());
        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("  F1 Wie wirkt Tempo 30 auf die Zahl der Unfälle? [Tempo 30]: Belegt: 1 (1 "
                + "Quelle) · Weiterführender Hinweis: 0. Im Text zitiert: 2 Sätze, davon 1 gedeckt.\n"));
        assertTrue(text, text.contains("  F3 Was kostet Anwohnerparken? [Parken]: Belegt: 0 · Weiterführender Hinweis: "
                + "1. Im Text zitiert: 0 Sätze.\n"));
        assertTrue(text, text.contains("  F4 Wer entscheidet über Tempo 30 auf Hauptstraßen? [Tempo 30]: Kein Beleg "
                + "gefunden (1 Passage geprüft). Im Text zitiert: 0 Sätze.\n"));
        JsonObject json = report.toJson();
        assertEquals("KEIN_BELEG", json.getAsJsonArray("fragen").get(3).getAsJsonObject().get("stand").getAsString());
        assertEquals("HINWEIS", json.getAsJsonArray("fragen").get(2).getAsJsonObject().get("stand").getAsString());
    }

    @Test
    public void sentencesLengthAndTheKindsOfCitedSourcesAreCounted() throws Exception {
        MissionReport report = report();
        MissionReport.Counts all = report.getSentences();
        assertEquals(6, all.getSentences());
        assertEquals(2, all.getCovered());
        assertEquals(1, all.getPartial());
        assertEquals(1, all.getNotCovered());
        assertEquals(1, all.getUnchecked());
        assertEquals(1, all.getUncited());
        assertEquals(1, report.getStatedAsFact());
        assertEquals(1, report.getForeignRuleUnmarked());
        assertEquals("12 + 6 + 6 + 5, 6, 5; markers are no words", 40, report.getWrittenWords());
        assertEquals(29, report.getSections().get(0).getWrittenWords());
        assertEquals(6, report.getCitations());
        assertEquals(5, report.getCitedSources());
        Map<String, Integer> kinds = new LinkedHashMap<String, Integer>();
        kinds.put("BEHOERDE_UNFALLVERSICHERUNG", 2);
        kinds.put("HERSTELLER_HANDEL", 1);
        kinds.put("KANZLEI_BERATUNG", 1);
        kinds.put(MissionCheck.UNRATED, 1);
        kinds.put("VERBAND", 1);
        assertEquals(kinds, report.getCitationsByKind());
        assertEquals(Arrays.asList("BEHOERDE_UNFALLVERSICHERUNG", "HERSTELLER_HANDEL", "KANZLEI_BERATUNG",
                MissionCheck.UNRATED, "VERBAND"), new ArrayList<String>(report.getCitationsByKind().keySet()));
        Map<String, Integer> spaces = new LinkedHashMap<String, Integer>();
        spaces.put("DE", 4);
        spaces.put("AT", 1);
        assertEquals(spaces, report.getCitationsByJurisdiction());
        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("  Verlangt: 6.000 bis 9.000 Wörter. Geschrieben: 40 Wörter in 3 "
                + "Abschnitten.\n"));
        assertTrue(text, text.contains("  „Tempo 30 in der Stadt“: Ziel 120 Wörter, geschrieben 29; 4 Sätze: 1 "
                + "gedeckt, "
                + "1 teilweise, 1 nicht gedeckt, 0 nicht geprüft, 1 ohne Quellenangabe\n"));
        assertTrue(text, text.contains("  6 Sätze: 2 gedeckt, 1 teilweise, 1 nicht gedeckt, 1 nicht geprüft, 1 ohne "
                + "Quellenangabe.\n"));
        assertTrue(text, text.contains("als Tatsache wiedergegeben: 1. Regeln eines anderen Rechtsraums ohne Angabe, "
                + "wo "
                + "sie gelten: 1.\n"));
        assertTrue(text, text.contains("  6 Quellenangaben aus 5 Quellen: BEHOERDE_UNFALLVERSICHERUNG 2 (33 %), "
                + "HERSTELLER_HANDEL 1 (17 %), KANZLEI_BERATUNG 1 (17 %), OHNE_BEWERTUNG 1 (17 %), VERBAND 1 (17 "
                + "%).\n"));
        assertTrue(text, text.contains("  Rechtsraum: DE 4 (80 %), AT 1 (20 %).\n"));
        assertTrue(text, text.startsWith("Auftragsabgleich vom 22.11.2025, "));
    }

    @Test
    public void openContradictionsAreListedTheOthersCountedAndAMissingCheckIsSaid() throws Exception {
        MissionReport report = report();
        assertEquals(2, report.getOpenContradictions().size());
        assertEquals("Wie wirkt Tempo 30 auf die Zahl der Unfälle?",
                report.getOpenContradictions().get(0).getScopeName());
        assertEquals("Radwege", report.getOpenContradictions().get(1).getScopeName());
        Map<String, Integer> others = new LinkedHashMap<String, Integer>();
        others.put("IM_TEXT_DARGESTELLT", 1);
        others.put("VEREINBAR", 1);
        others.put("UNBEURTEILT", 1);
        others.put("VOM_NUTZER_ENTSCHIEDEN", 1);
        assertEquals(others, report.getContradictionStates());
        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("\nOffene Widersprüche (2)\n  Frage „Wie wirkt Tempo 30 auf die Zahl der "
                + "Unfälle?“: https://amt.example/tempo30 und https://kanzlei.example/at (Widerspruch)\n  Thema "
                + "„Radwege“: https://verband.example/radwege und https://rat.example/parken (unklar)\n  Sonst: im "
                + "Text "
                + "dargestellt 1, vereinbar 1, nicht beurteilt 1, vom Nutzer entschieden 1.\n"));

        String none = new MissionCheck(memory()).report(TIME).text(ZoneId.of("UTC"));
        assertTrue(none, none.contains("\nOffene Widersprüche (0)\n  Keine Widerspruchsprüfung gespeichert.\n"));
        String empty = new MissionCheck(memory())
                .contradictions(Collections.<MissionCheck.ContradictionRecord>emptyList()).report(TIME)
                .text(ZoneId.of("UTC"));
        assertTrue(empty, empty.contains("\nOffene Widersprüche (0)\n  Keine offenen Widersprüche gespeichert.\n"));
    }

    @Test
    public void withoutTheSentenceCheckNothingIsTreatedAndWithoutAPlanNoFateIsInvented() throws Exception {
        MissionReport report = new MissionCheck(memory()).sections(sections()).report(TIME);
        assertEquals(5, report.getSentences().getUnchecked());
        assertEquals(0, report.getSentences().getCovered());
        for (MissionReport.TopicLine line : report.getConceptTopics()) {
            assertFalse(line.getTopic().getName(), line.isTreated());
            assertNull(line.getPlacement());
        }
        String text = report.text(ZoneId.of("UTC"));
        assertTrue(text, text.contains("  Tempo 30: nicht behandelt, kein gedeckter Satz (0 teilweise, 0 nicht "
                + "gedeckt, "
                + "2 nicht geprüft). Kein Verbleib im Abschnittsplan vermerkt."));
        assertTrue(text, text.contains("  Verlangt: keine Länge angegeben."));
        assertTrue(text, text.contains("  6 Quellenangaben aus 5 Quellen: OHNE_BEWERTUNG 6 (100 %).\n"));
    }

    /** Build plan: the report lists and never says "erfüllt" or "vollständig", even when every sentence is covered. */
    @Test
    public void theReportNeverClaimsThatTheBookOrTheResearchIsDone() throws Exception {
        SentenceLookup everything = (sentence, cited) -> new SentenceLookup.State(Verdict.GEDECKT, false, false);
        for (MissionReport report : new MissionReport[]{report(),
                new MissionCheck(memory()).sections(sections()).sentences(everything).placements(placements())
                        .requested(30, 0).report(TIME)}) {
            String text = report.text(ZoneId.of("UTC"));
            for (MissionReport.QuestionLine line : report.getQuestions()) {
                text = text.replace(line.getQuestion().getText(), "");
            }
            String lower = text.toLowerCase(Locale.GERMANY);
            for (String claim : new String[]{"erfüllt", "vollständig", "abgedeckt", "beantwortet", "alle ", "fertig",
                    "ausreichend", "genügt"}) {
                assertFalse(claim + " in\n" + text, lower.contains(claim));
            }
            assertFalse("no sentence of the text in the report but those it lists as claims stated as a fact",
                    text.contains("Lotsen gesichert"));
            String json = report.toJson().toString();
            for (String passage : new String[]{P1, P2, P4, P5, P6}) {
                assertFalse("no passage text in the JSON", json.contains(passage.substring(0, 30)));
            }
            assertFalse("no sentence in the JSON", json.contains("Lieferwagen halten"));
        }
    }

    /**
     * B4 of 11.12.2026: the report counted the sentences that state a claim of a maker, trader or association as a
     * fact and named none of them. It lists each sentence it counts, as the sentence check judged it, with the source
     * of the claim and, where a book was made of the text, where the book holds it. Its JSON still holds no sentence.
     */
    @Test
    public void everySentenceCountedAsAClaimStatedAsAFactIsListedWithItsSource() throws Exception {
        BookSection.Citation association = new BookSection.Citation(1, "p2", "s-verband", P2);
        SentenceLookup plain = lookup();
        SentenceLookup lookup = (sentence, cited) -> SentenceVerdict.plain(sentence).equals(SentenceVerdict.plain(S5))
                ? new SentenceLookup.State(Verdict.GEDECKT, true, false, Collections.singletonList(association))
                : plain.of(sentence, cited);
        Map<String, MissionCheck.SourceInfo> sources = sources();
        sources.put("s-verband", new MissionCheck.SourceInfo("VERBAND", "DE", "https://verband.example/radwege"));
        MissionReport report = new MissionCheck(memory()).sections(sections()).sentences(lookup)
                .placements(placements()).contradictions(contradictions()).sources(sources).requested(6000, 9000)
                .report(TIME);

        assertEquals(1, report.getStatedAsFact());
        assertEquals("one line for each sentence counted", report.getStatedAsFact(),
                report.getStatedAsFactLines().size());
        MissionReport.FactLine line = report.getStatedAsFactLines().get(0);
        assertEquals("s2", line.getSectionId());
        assertEquals("Radwege", line.getSectionTitle());
        assertEquals("as the check judged it, markers and all", S5, line.getSentence());
        assertEquals(Verdict.GEDECKT, line.getVerdict());
        assertEquals(1, line.getSources().size());
        MissionReport.FactSource source = line.getSources().get(0);
        assertEquals(Arrays.asList("1", "p2", "s-verband", "https://verband.example/radwege", "VERBAND"),
                Arrays.asList(String.valueOf(source.getMarker()), source.getPassageId(), source.getSourceId(),
                        source.getAddress(), source.getKind()));

        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("wo sie gelten: 1.\n  Die als Tatsache wiedergegebenen Sätze (wie geprüft):\n"
                + "  - „Radwege“: Geschützte Radwege trennen Rad- und Autoverkehr.\n"
                + "    Quelle: https://verband.example/radwege (VERBAND)\n\nThemen des Konzepts (3)\n"));
        String printed = report.text(ZoneId.of("Europe/Berlin"), places(MissionReport.BookPlace.printed(
                "2.1 „Radwege“", "Geschützte Radwege trennen Rad- und Autoverkehr [4].")));
        assertTrue(printed, printed.contains("wo sie gelten: 1.\n  Die als Tatsache wiedergegebenen Sätze (wie "
                + "geprüft; Fundstelle im Buch):\n"
                + "  - „Radwege“: Geschützte Radwege trennen Rad- und Autoverkehr.\n"
                + "    Quelle: [4] https://verband.example/radwege (VERBAND)\n"
                + "    im Buch 2.1 „Radwege“: Geschützte Radwege trennen Rad- und Autoverkehr [4].\n\n"
                + "Themen des Konzepts (3)\n"));
        String left = report.text(ZoneId.of("Europe/Berlin"), places(MissionReport.BookPlace.notPrinted(
                "2.1 „Radwege“")));
        assertTrue(left, left.contains("(VERBAND)\n    nicht im Buch gedruckt (nicht gedeckt oder mit einem nicht "
                + "gedeckten Satz entfernt)\n\n"));
        String unfound = report.text(ZoneId.of("Europe/Berlin"), places(MissionReport.BookPlace.notFound(
                "2.1 „Radwege“")));
        assertTrue(unfound, unfound.contains("(VERBAND)\n    im Buch nicht wörtlich gefunden (Abschnitt 2.1 "
                + "„Radwege“)\n\n"));
        for (String each : new String[]{text, printed, left, unfound}) {
            for (MissionReport.QuestionLine question : report.getQuestions()) {
                each = each.replace(question.getQuestion().getText(), "");
            }
            for (String claim : new String[]{"erfüllt", "vollständig", "abgedeckt", "beantwortet", "alle ", "fertig",
                    "ausreichend", "genügt"}) {
                assertFalse(claim + " in\n" + each, each.toLowerCase(Locale.GERMANY).contains(claim));
            }
        }
        assertFalse("no sentence in the JSON", report.toJson().toString().contains("Geschützte Radwege trennen Rad-"));

        // a finding that does not say which passages the claim comes from: the sentence is listed all the same
        MissionReport bare = report();
        assertEquals(bare.getStatedAsFact(), bare.getStatedAsFactLines().size());
        assertTrue(bare.getStatedAsFactLines().get(0).getSources().isEmpty());
        assertTrue(bare.text(ZoneId.of("UTC")).contains("Autoverkehr.\n    Quelle: nicht angegeben\n"));
        // none counted, none listed
        MissionReport none = new MissionCheck(memory()).sections(sections()).report(TIME);
        assertTrue(none.getStatedAsFactLines().isEmpty());
        assertFalse(none.text(ZoneId.of("UTC")).contains("als Tatsache wiedergegebenen Sätze"));
    }

    /** A book that holds every sentence at one place and gives the source of the association the number 4. */
    private static MissionReport.BookPlaces places(MissionReport.BookPlace place) {
        return new MissionReport.BookPlaces() {
            @Override
            public MissionReport.BookPlace placeOf(String sectionId, String sentence) {
                return place;
            }

            @Override
            public int numberOf(String sourceId) {
                return "s-verband".equals(sourceId) ? 4 : 0;
            }
        };
    }

    /** Component 11's stored verdicts: per cited passage, combined as the sentence check combines them. */
    @Test
    public void theLookupReadsTheSentenceChecksVerdictsPerCitedPassage() throws Exception {
        SentenceVerdicts store = new SentenceVerdicts();
        BookSection.Citation first = new BookSection.Citation(1, "p1", "s-amt", P1);
        BookSection.Citation second = new BookSection.Citation(2, "p4", "s-kanzlei", P4);
        String sentence = "In Tempo-30-Zonen sank die Zahl der Unfälle mit Verletzten im ersten Jahr um 25 Prozent [1, "
                + "2].";
        SentenceLookup lookup = SentenceLookup.of(store);
        assertNull("nothing checked yet", lookup.of(sentence, Arrays.asList(first, second)).getVerdict());

        store.record(checked(sentence, second, Verdict.NICHT_GEDECKT, "", Attribution.NICHT_GEFRAGT,
                Jurisdiction.NICHT_GEKENNZEICHNET));
        SentenceLookup.State half = lookup.of(sentence, Arrays.asList(first, second));
        assertNull("one passage not checked: no NICHT_GEDECKT yet", half.getVerdict());
        assertTrue(half.isForeignRuleUnmarked());

        store.record(checked("In  Tempo-30-Zonen sank die Zahl der Unfälle mit Verletzten im ersten Jahr um 25 "
                        + "Prozent [7].", first, Verdict.GEDECKT, "In den Tempo-30-Zonen der Stadt sank die Zahl der "
                        + "Unfälle mit Verletzten im ersten Jahr um 25 Prozent", Attribution.ALS_TATSACHE,
                Jurisdiction.NICHT_GEFRAGT));
        SentenceLookup.State both = lookup.of(sentence, Arrays.asList(first, second));
        assertEquals("other markers and spaces: the same sentence", Verdict.GEDECKT, both.getVerdict());
        assertTrue(both.isStatedAsFact());
        assertEquals("the passage whose verdict says so", Collections.singletonList(first),
                both.getStatedAsFactBy());
        assertTrue(half.getStatedAsFactBy().isEmpty());
        assertEquals(Verdict.NICHT_GEDECKT, lookup.of(sentence, Collections.singletonList(second)).getVerdict());
        assertNull("another passage text is another check", lookup.of(sentence, Collections.singletonList(
                new BookSection.Citation(1, "p4", "s-kanzlei", P4 + " Neu."))).getVerdict());
    }

    static SentenceVerdict checked(String sentence, BookSection.Citation citation, Verdict said, String quote,
                                   Attribution attribution, Jurisdiction jurisdiction) {
        return SentenceVerdict.checked("S", sentence, citation.getPassageId(), citation.getSourceId(),
                citation.getPassageText(), said, Kind.TEXT, quote, "Die Passage sagt es so.", attribution,
                jurisdiction, "gemma4:e2b", SentenceCheck.VERSION, TIME, 5L);
    }

    @Test
    public void aSectionOfTheManuscriptKeepsItsTextCitationsAndTarget() {
        SectionRevision revision = SectionRevision.builder().text(S1 + " " + S2)
                .citations(Arrays.asList(new ManuscriptCitation("1", "s-amt", "abc", P1, "p1", null),
                        new ManuscriptCitation("x", "s-amt", "abc", P1, "p1", null),
                        new ManuscriptCitation("2", "s-hersteller", "def", P6, "p6", null)))
                .wordTarget(0).build(3, TIME);
        BookSection section = BookSection.of("s1", "Tempo 30", revision, 150);
        assertEquals(150, section.getTargetWords());
        assertEquals("p6", section.citation(2).getPassageId());
        assertEquals(P1, section.citation(1).getPassageText());
        assertEquals("a marker that is no number is left out", 2, section.getCitations().size());
        assertNull(section.citation(3));
        assertEquals(12, MissionCheck.words("Ein Satz [1], noch einer [2; 3] – und 25 Prozent .. ! mehr Wörter z. B. "
                + "hier"));
    }

    // ------------------------------------------------------------------------------- the report of a book run

    static final String B1 = "In solchen Fällen können Beschleunigungssensoren eine Schutzwirkung erzielen, indem sie "
            + "einen am Rücken getragenen Airbag auslösen [1].";
    static final String B2 = "Zudem können durch diese Sensoren sofortige Benachrichtigungen an eine externe Stelle "
            + "ausgelöst werden, was die Rettungskette in Gang setzen kann [1].";
    static final String B3 = "Durch die Erfassung von Lageveränderungen können diese Geräte feststellen, ob eine "
            + "Person gestürzt ist [1].";
    static final String B4 = "Intelligente Schutzhelme können Stürze oder starke Aufpralle erkennen und automatisch "
            + "Warnmeldungen auslösen [2].";
    static final String FALL = "Wearables erkennen an der Lageveränderung, ob eine Person gestürzt ist. "
            + "Beschleunigungssensoren lösen einen am Rücken getragenen Airbag aus und benachrichtigen eine externe "
            + "Stelle.";
    static final String HELMET = "Intelligente Schutzhelme erkennen Stürze und starke Aufpralle und lösen automatisch "
            + "Warnmeldungen aus.";

    /**
     * A book run as the first real one (9.12.2026): an outline of chapters and sections, no concept, sentences and
     * questions of its sections 1.3 and 2.1. One passage on falls is direct evidence for a question of each section.
     */
    static MissionCheck bookRun() throws Exception {
        ResearchMemory memory = new ResearchMemory();
        for (String[] topic : new String[][]{{"teil-1", "Technologien und Sensortypen"},
                {"teil-2", "Arbeitsschutz-Gefährdungen und Wirksamkeit"},
                {"thema-1-3", "Positions- und Bewegungserfassung"}, {"thema-2-1", "Prävention von Sturzunfällen"},
                {"thema-4-1", "Kosten-Nutzen-Analyse"}}) {
            memory.addTopic(ResearchTopic.found(topic[0], topic[1], "", null, "m", TIME)
                    .withFence(ResearchTopic.Fence.INNEN, "", "m", TIME));
        }
        memory.addQuestion(ResearchQuestion.open("F006", "Welche Daten liefern Beschleunigungssensoren zur "
                + "Sturzerkennung?", "thema-1-3", ResearchQuestion.Origin.BESTAND, TIME));
        memory.addQuestion(ResearchQuestion.open("F011", "Inwiefern können Wearables die Reaktionszeit bei Stürzen "
                + "aus der Höhe verkürzen?", "thema-2-1", ResearchQuestion.Origin.BESTAND, TIME));
        memory.addQuestion(ResearchQuestion.open("F032", "Wie lässt sich der Return on Investment durch vermiedene "
                + "Unfallkosten berechnen?", "thema-4-1", ResearchQuestion.Origin.BESTAND, TIME));
        for (String question : new String[]{"F006", "F011"}) {
            memory.record(EvidenceVerdict.judged(question, "p-sturz", "s-fachpresse", "https://presse.example/sturz",
                    FALL, EvidenceVerdict.Kind.BELEGT, "lösen einen am Rücken getragenen Airbag aus", "nennt es",
                    "m", 1, TIME));
        }
        memory.record(EvidenceVerdict.judged("F011", "p-helm", "s-hersteller", "https://helm.example", HELMET,
                EvidenceVerdict.Kind.BELEGT, "lösen automatisch Warnmeldungen aus", "nennt es", "m", 1, TIME));
        memory.record(EvidenceVerdict.failed("F032", "p-kosten", "s-kosten", "https://kosten.example",
                "Die Anschaffung kostet je Gerät.", "Zeitüberschreitung", "m", 1, TIME));
        memory.record(EvidenceVerdict.failed("F032", "p-kosten-2", "s-kosten", "https://kosten.example",
                "Unfälle kosten Ausfalltage.", "Zeitüberschreitung", "m", 1, TIME));
        List<BookSection> book = Arrays.asList(
                new BookSection("abschnitt-thema-1-3", "Positions- und Bewegungserfassung", 474, B1 + " " + B2,
                        Collections.singletonList(new BookSection.Citation(1, "p-sturz", "s-fachpresse", FALL))),
                new BookSection("abschnitt-thema-2-1", "Prävention von Sturzunfällen", 474, B3 + " " + B4,
                        Arrays.asList(new BookSection.Citation(1, "p-sturz", "s-fachpresse", FALL),
                                new BookSection.Citation(2, "p-helm", "s-hersteller", HELMET))));
        Map<String, String> sectionOfQuestion = new HashMap<String, String>();
        sectionOfQuestion.put("F006", "abschnitt-thema-1-3");
        sectionOfQuestion.put("F011", "abschnitt-thema-2-1");
        return new MissionCheck(memory).sections(book)
                .sentences((sentence, cited) -> new SentenceLookup.State(Verdict.GEDECKT, false, false))
                .placements(Arrays.asList(
                        Placement.notTaken("teil-1", "Kapitel der Gliederung: Überschrift über seinen Abschnitten"),
                        Placement.notTaken("teil-2", "Kapitel der Gliederung: Überschrift über seinen Abschnitten"),
                        Placement.ownSection("thema-1-3", "abschnitt-thema-1-3", null),
                        Placement.ownSection("thema-2-1", "abschnitt-thema-2-1", null),
                        Placement.notTaken("thema-4-1", "Kein Beleg gefunden")))
                .questionSections(sectionOfQuestion);
    }

    /**
     * What the report of the first real book said and what was not so: "Verlangt: keine Länge angegeben" (the run
     * had 9,000 words as its target), "Themen des Konzepts (0)" (it had no concept), every chapter as a topic
     * "nicht behandelt ... noch keine Frage zu diesem Thema gestellt" (a chapter is the heading over its sections)
     * and "Fehler bei 2 Passagen, sie werden erneut geprüft" (nothing is checked again after the book).
     */
    @Test
    public void theReportOfABookRunSaysNothingOfAConceptOfARoundToComeOrOfChaptersWithoutQuestions()
            throws Exception {
        MissionReport report = bookRun().requested(9000, 9000).headings(Arrays.asList("teil-1", "teil-2"))
                .withoutConcept(true).lastRound(true).report(TIME);
        String text = report.text(ZoneId.of("Europe/Berlin"));

        assertTrue(text, text.contains("\nLänge\n  Verlangt: 9.000 Wörter. Geschrieben: "));
        assertFalse(text, text.contains("keine Länge angegeben"));
        assertFalse(text, text.contains("Themen des Konzepts"));
        assertTrue(text, text.contains("\nThemen (3)\n  Kapitel der Gliederung (2): „Technologien und Sensortypen“, "
                + "„Arbeitsschutz-Gefährdungen und Wirksamkeit“. Sie sind Überschriften über ihren Abschnitten und "
                + "keine eigenen Themen.\n"));
        assertFalse(text, text.contains("Neu gefundene Themen"));
        assertFalse("no chapter is listed as a topic that is not treated",
                text.contains("  Technologien und Sensortypen: ") || text.contains("noch keine Frage zu diesem Thema"));
        assertEquals(Arrays.asList("Technologien und Sensortypen", "Arbeitsschutz-Gefährdungen und Wirksamkeit"),
                report.getHeadings());
        assertNull(topic(report.getFoundTopics(), "teil-1"));
        assertEquals(3, report.getFoundTopics().size());
        assertTrue(text, text.contains("Fehler bei 2 Passagen: Die Belegprüfung gab für sie kein Urteil.\n"));
        assertFalse(text, text.contains("erneut geprüft"));
        JsonObject json = report.toJson();
        assertEquals(9000, json.getAsJsonObject("laenge").get("verlangtMin").getAsInt());
        assertEquals(2, json.getAsJsonArray("kapitelDerGliederung").size());
        assertEquals(0, json.getAsJsonArray("konzeptThemen").size());

        // the same data read as a research round reads them: every line as it always was
        String round = new MissionCheck(bookRunMemory()).report(TIME).text(ZoneId.of("Europe/Berlin"));
        assertTrue(round, round.contains("  Verlangt: keine Länge angegeben. "));
        assertTrue(round, round.contains("\nThemen des Konzepts (0)\n\nNeu gefundene Themen (5)\n"));
        assertTrue(round, round.contains("Fehler bei 2 Passagen, sie werden erneut geprüft.\n"));
    }

    private static ResearchMemory bookRunMemory() throws Exception {
        ResearchMemory memory = new ResearchMemory();
        for (String id : new String[]{"teil-1", "teil-2", "thema-1-3", "thema-2-1", "thema-4-1"}) {
            memory.addTopic(ResearchTopic.found(id, id, "", null, "m", TIME));
        }
        memory.addQuestion(ResearchQuestion.open("F032", "Wie lässt sich der Return on Investment durch vermiedene "
                + "Unfallkosten berechnen?", "thema-4-1", ResearchQuestion.Origin.BESTAND, TIME));
        memory.record(EvidenceVerdict.failed("F032", "p-kosten", "s-kosten", "", "a", "Zeit", "m", 1, TIME));
        memory.record(EvidenceVerdict.failed("F032", "p-kosten-2", "s-kosten", "", "b", "Zeit", "m", 1, TIME));
        return memory;
    }

    /**
     * The passage on falls is direct evidence for a question of 1.3 and for one of 2.1, and both sections cite it.
     * Counted through the whole text, each question was credited with the sentences of the other section as well.
     */
    @Test
    public void aQuestionOfABookRunCountsTheSentencesOfItsOwnSection() throws Exception {
        MissionReport report = bookRun().report(TIME);
        assertTrue(report.isCountedBySections());
        MissionReport.QuestionLine sensors = question(report, "F006");
        assertEquals("B1 and B2 in 1.3; B3 in 2.1 cites the passage too and is not its sentence", 2,
                sensors.getCitedSentences());
        assertEquals("abschnitt-thema-1-3", sensors.getSectionId());
        MissionReport.QuestionLine falls = question(report, "F011");
        assertEquals("B3 and B4 in 2.1", 2, falls.getCitedSentences());
        assertEquals(2, falls.getCoveredSentences());
        assertEquals("a topic with a section counts the sentences of that section", 2,
                topic(report.getFoundTopics(), "thema-1-3").getCounts().getCovered());
        MissionReport.QuestionLine cost = question(report, "F032");
        assertEquals("", cost.getSectionId());
        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("Gezählt wird je Frage und je Thema im eigenen Abschnitt: Zitiert ein anderer "
                + "Abschnitt dieselbe Passage, zählt das dort, nicht hier.\n"));
        assertTrue(text, text.contains("  F006 Welche Daten liefern Beschleunigungssensoren zur Sturzerkennung? "
                + "[Positions- und Bewegungserfassung]: Belegt: 1 (1 Quelle) · Weiterführender Hinweis: 0. Im "
                + "Abschnitt „Positions- und Bewegungserfassung“ zitiert: 2 Sätze, davon 2 gedeckt.\n"));
        assertTrue(text, text.contains(". Ohne Abschnitt im Plan; im Text zitiert: 0 Sätze. Fehler bei 2 Passagen, "));
        assertEquals("abschnitt-thema-2-1", report.toJson().getAsJsonArray("fragen").get(1).getAsJsonObject()
                .get("abschnitt").getAsString());

        // without the sections of the questions the whole text counts, as in a research round
        MissionReport whole = new MissionCheck(bookRunWhole()).sections(bookRunSections())
                .sentences((sentence, cited) -> new SentenceLookup.State(Verdict.GEDECKT, false, false)).report(TIME);
        assertFalse(whole.isCountedBySections());
        assertEquals("B1, B2 and B3", 3, question(whole, "F006").getCitedSentences());
        assertFalse(whole.toJson().getAsJsonArray("fragen").get(0).getAsJsonObject().has("abschnitt"));
    }

    private static ResearchMemory bookRunWhole() throws Exception {
        ResearchMemory memory = new ResearchMemory();
        memory.addTopic(ResearchTopic.found("thema-1-3", "Positions- und Bewegungserfassung", "", null, "m", TIME));
        memory.addQuestion(ResearchQuestion.open("F006", "Welche Daten liefern Beschleunigungssensoren zur "
                + "Sturzerkennung?", "thema-1-3", ResearchQuestion.Origin.BESTAND, TIME));
        memory.record(EvidenceVerdict.judged("F006", "p-sturz", "s-fachpresse", "https://presse.example/sturz", FALL,
                EvidenceVerdict.Kind.BELEGT, "lösen einen am Rücken getragenen Airbag aus", "nennt es", "m", 1,
                TIME));
        return memory;
    }

    private static List<BookSection> bookRunSections() {
        return Arrays.asList(
                new BookSection("abschnitt-thema-1-3", "Positions- und Bewegungserfassung", 474, B1 + " " + B2,
                        Collections.singletonList(new BookSection.Citation(1, "p-sturz", "s-fachpresse", FALL))),
                new BookSection("abschnitt-thema-2-1", "Prävention von Sturzunfällen", 474, B3 + " " + B4,
                        Arrays.asList(new BookSection.Citation(1, "p-sturz", "s-fachpresse", FALL),
                                new BookSection.Citation(2, "p-helm", "s-hersteller", HELMET))));
    }

    /**
     * A section of the outline whose questions only have leads is not planned (the review of the second real book,
     * 10.12.2026). Its lead is direct evidence of another section and cited there: counted through the whole text
     * its line read "behandelt, 1 gedeckter Satz ... Nicht aufgenommen". Counted by sections a topic without a
     * section has no sentence of its own.
     */
    @Test
    public void aTopicWithoutASectionCountsNoSentenceOfAnotherSectionThatCitesItsLead() throws Exception {
        ResearchMemory memory = new ResearchMemory();
        for (String[] topic : new String[][]{{"thema-2-1", "Prävention von Sturzunfällen"},
                {"thema-3-4", "Dokumentationspflichten"}}) {
            memory.addTopic(ResearchTopic.found(topic[0], topic[1], "", null, "m", TIME)
                    .withFence(ResearchTopic.Fence.INNEN, "", "m", TIME));
        }
        memory.addQuestion(ResearchQuestion.open("F011", "Inwiefern können Wearables die Reaktionszeit bei Stürzen "
                + "aus der Höhe verkürzen?", "thema-2-1", ResearchQuestion.Origin.BESTAND, TIME));
        memory.addQuestion(ResearchQuestion.open("F028", "Wie müssen die Protokolle der Wearables zur "
                + "Beweissicherung im Schadensfall gestaltet sein?", "thema-3-4", ResearchQuestion.Origin.BESTAND,
                TIME));
        memory.record(EvidenceVerdict.judged("F011", "p-helm", "s-hersteller", "https://helm.example", HELMET,
                EvidenceVerdict.Kind.BELEGT, "lösen automatisch Warnmeldungen aus", "nennt es", "m", 1, TIME));
        memory.record(EvidenceVerdict.judged("F028", "p-helm", "s-hersteller", "https://helm.example", HELMET,
                EvidenceVerdict.Kind.HINWEIS, "", "berührt die Frage nur am Rand", "m", 1, TIME));
        List<BookSection> book = Collections.singletonList(new BookSection("abschnitt-thema-2-1",
                "Prävention von Sturzunfällen", 474, B4.replace("[2]", "[1]"),
                Collections.singletonList(new BookSection.Citation(1, "p-helm", "s-hersteller", HELMET))));
        List<Placement> placements = Arrays.asList(Placement.ownSection("thema-2-1", "abschnitt-thema-2-1", null),
                Placement.notTaken("thema-3-4", "keine direkten Belege, nur weiterführende Hinweise"));
        SentenceLookup covered = (sentence, cited) -> new SentenceLookup.State(Verdict.GEDECKT, false, false);

        MissionReport report = new MissionCheck(memory).sections(book).sentences(covered).placements(placements)
                .questionSections(Collections.singletonMap("F011", "abschnitt-thema-2-1")).withoutConcept(true)
                .lastRound(true).report(TIME);

        assertTrue(topic(report.getFoundTopics(), "thema-2-1").isTreated());
        MissionReport.TopicLine left = topic(report.getFoundTopics(), "thema-3-4");
        assertFalse("its lead is told in another section and counts there", left.isTreated());
        assertEquals(0, left.getCounts().getCovered());
        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("  Dokumentationspflichten: nicht behandelt, kein gedeckter Satz (0 teilweise, "
                + "0 nicht gedeckt, 0 nicht geprüft). Nicht aufgenommen: keine direkten Belege, nur weiterführende "
                + "Hinweise. Zaun: innen. Fundstellen: 0. 1 Frage; Belegt: 0 · Weiterführender Hinweis: 1.\n"));
        assertTrue("the question's line still says where its lead is cited, and that it has no section",
                text.contains(": Belegt: 0 · Weiterführender Hinweis: 1. Ohne Abschnitt im Plan; im Text zitiert: "
                        + "1 Satz, davon 1 gedeckt"));

        // read as a research round reads the text, through the whole of it, the line is as it always was
        MissionReport whole = new MissionCheck(memory).sections(book).sentences(covered).placements(placements)
                .report(TIME);
        assertTrue(topic(whole.getFoundTopics(), "thema-3-4").isTreated());
    }

    /**
     * The plan splits a long section by its questions; the placement of the topic names the first part. Counted by
     * sections the topic lost every sentence of its further parts: with the first part not written its line read
     * "nicht behandelt, kein gedeckter Satz" beside a question of the same topic that was answered in the second.
     */
    @Test
    public void aTopicWhoseSectionThePlanSplitCountsTheSentencesOfEveryPart() throws Exception {
        ResearchMemory memory = new ResearchMemory();
        for (String[] topic : new String[][]{{"thema-2-1", "Prävention von Sturzunfällen"},
                {"thema-2-2", "Schutzhelme"}}) {
            memory.addTopic(ResearchTopic.found(topic[0], topic[1], "", null, "m", TIME)
                    .withFence(ResearchTopic.Fence.INNEN, "", "m", TIME));
        }
        memory.addQuestion(ResearchQuestion.open("F011", "Inwiefern können Wearables die Reaktionszeit bei Stürzen "
                + "aus der Höhe verkürzen?", "thema-2-1", ResearchQuestion.Origin.BESTAND, TIME));
        String second = "Welche Warnmeldungen lösen intelligente Schutzhelme aus?";
        memory.addQuestion(ResearchQuestion.open("F012", second, "thema-2-1", ResearchQuestion.Origin.BESTAND, TIME));
        memory.addQuestion(ResearchQuestion.open("F013", "Wie erkennen Schutzhelme einen Aufprall?", "thema-2-2",
                ResearchQuestion.Origin.BESTAND, TIME));
        memory.record(EvidenceVerdict.judged("F011", "p-sturz", "s-fachpresse", "https://presse.example/sturz", FALL,
                EvidenceVerdict.Kind.BELEGT, "lösen einen am Rücken getragenen Airbag aus", "nennt es", "m", 1, TIME));
        for (String question : new String[]{"F012", "F013"}) {
            memory.record(EvidenceVerdict.judged(question, "p-helm", "s-hersteller", "https://helm.example", HELMET,
                    EvidenceVerdict.Kind.BELEGT, "lösen automatisch Warnmeldungen aus", "nennt es", "m", 1, TIME));
        }
        // the first part was not written; the second one holds the covered sentence on the helmets
        List<BookSection> book = Collections.singletonList(new BookSection("abschnitt-thema-2-1-teil-2", second, 474,
                B4.replace("[2]", "[1]"), Collections.singletonList(new BookSection.Citation(1, "p-helm",
                "s-hersteller", HELMET))));
        Map<String, String> sectionOfQuestion = new HashMap<String, String>();
        sectionOfQuestion.put("F011", "abschnitt-thema-2-1");
        sectionOfQuestion.put("F012", "abschnitt-thema-2-1-teil-2");
        sectionOfQuestion.put("F013", "abschnitt-thema-2-1");

        MissionReport report = new MissionCheck(memory).sections(book)
                .sentences((sentence, cited) -> new SentenceLookup.State(Verdict.GEDECKT, false, false))
                .placements(Arrays.asList(Placement.ownSection("thema-2-1", "abschnitt-thema-2-1", null),
                        Placement.mergedInto("thema-2-2", "abschnitt-thema-2-1", "zu wenig Stoff", null)))
                .questionSections(sectionOfQuestion).withoutConcept(true).lastRound(true).report(TIME);

        MissionReport.TopicLine split = topic(report.getFoundTopics(), "thema-2-1");
        assertTrue("the sentence of the second part is the topic's", split.isTreated());
        assertEquals(1, split.getCounts().getCovered());
        String text = report.text(ZoneId.of("Europe/Berlin"));
        assertTrue(text, text.contains("  Prävention von Sturzunfällen: behandelt, 1 gedeckter Satz "));
        // a topic that went into that section sits in its first part: the sentence of the second is not its own
        MissionReport.TopicLine hosted = topic(report.getFoundTopics(), "thema-2-2");
        assertFalse(hosted.isTreated());
        assertEquals(0, hosted.getCounts().getCovered());
    }

    @Test
    public void aPlanEntryNeedsItsSectionOrItsReason() {
        for (Runnable bad : new Runnable[]{
                () -> Placement.ownSection("T1", "", null),
                () -> Placement.mergedInto("T1", " ", "", null),
                () -> Placement.notTaken("T1", " "),
                () -> Placement.notTaken("", "Grund")}) {
            try {
                bad.run();
                throw new AssertionError("accepted");
            } catch (IllegalArgumentException expected) {
                assertTrue(expected.getMessage(), expected.getMessage().startsWith("a "));
            }
        }
        assertEquals(Arrays.asList("p1", "p2"), Placement.ownSection("T1", "s1", Arrays.asList("p1", " ", "p2", "p1",
                null)).getPassageIds());
    }
}
