package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.agent.model.port.ChatListener;
import com.aresstack.askai.agent.model.port.ModelCall;
import com.aresstack.askai.agent.model.port.ModelFailure;
import com.aresstack.askai.agent.model.port.ModelPort;
import com.aresstack.askai.agent.model.port.ModelSlot;
import com.aresstack.askai.agent.model.port.resource.ModelCapacity;
import com.aresstack.askai.agent.model.port.resource.ModelHandle;
import com.aresstack.askai.agent.model.port.resource.ResourceSnapshot;
import com.aresstack.askai.agent.model.port.resource.SlotBinding;
import com.aresstack.askai.research.domain.scope.ResearchDeliverable;
import com.aresstack.askai.research.domain.scope.ResearchScopeDraft;
import com.aresstack.askai.research.domain.scope.SynthesisPolicy;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.PortMainModelChat;
import com.aresstack.askai.research.store.ResearchProjectContext;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The book run of the app on a small workspace with a scripted model: a run led by the mission writes the book and
 * its reports into {@code book-run/} and says in German what it came to; one run at a time; a stop ends the run
 * without a book; a workspace that cannot feed a run ends the run at once, on the thread of the run; a step that
 * fails for good ends the run with a German line; a run that gave no book leaves the book of an earlier run alone;
 * a folder that cannot be written does not cost the finished run. The workspace is written by the app's own writers
 * ({@link ScriptedBookRun#fillWorkspace}).
 */
public class BookRunJobTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    /** What a run told its listener. */
    private static class Heard implements BookRunJob.Listener {
        final List<String> lines = Collections.synchronizedList(new ArrayList<String>());
        final CountDownLatch done = new CountDownLatch(1);
        volatile BookRunJob.Outcome outcome;
        volatile int finished;
        volatile String thread = "";

        public void progress(String line) {
            lines.add(line);
        }

        public void finished(BookRunJob.Outcome outcome) {
            this.outcome = outcome;
            thread = Thread.currentThread().getName();
            finished++;
            done.countDown();
        }

        BookRunJob.Outcome await() throws InterruptedException {
            assertTrue("the run ended", done.await(60, TimeUnit.SECONDS));
            return outcome;
        }
    }

    private ResearchProjectContext workspace() throws Exception {
        ResearchProjectContext project = ResearchProjectContext.open("chat-1", folder.newFolder("workspace"));
        ScriptedBookRun.fillWorkspace(project, true);
        return project;
    }

    private ResearchProjectContext folderWorkspace(String name) throws Exception {
        ResearchProjectContext project = ResearchProjectContext.open("chat-1", folder.newFolder(name));
        ScriptedBookRun.fillWorkspace(project, true);
        return project;
    }

    private static String read(File file) throws Exception {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    /**
     * The airbag pair of the first real book (9.12.2026, sections 1.3 and 2.1). In the section the sentence cited
     * its marker 1; in the book source [1] is another one than a section's first passage, so the report prints the
     * sentence without the number.
     */
    @Test
    public void theReportListsADroppedSentenceWithoutTheMarkersOfItsSection() {
        String again = "Beschleunigungssensoren besitzen die Fähigkeit, bei einer solchen Lageveränderung einen am "
                + "Rücken getragenen Airbag auszulösen, um eine Schutzwirkung zu erzielen [1].";
        String first = "In solchen Fällen können Beschleunigungssensoren eine Schutzwirkung erzielen, indem sie einen "
                + "am Rücken getragenen Airbag auslösen [1].";
        String helmets = "Intelligente Schutzhelme können Stürze oder starke Aufpralle erkennen [2, 3][1] und "
                + "automatisch Warnmeldungen auslösen [3].";
        String report = BookRunJob.duplicatesReport(java.util.Arrays.asList(
                new BookDuplicates.Dropped("abschnitt-2-1", "Prävention von Sturzunfällen", again,
                        java.util.Collections.singleton("p-1"), "abschnitt-1-3", "Positions- und Bewegungserfassung",
                        first),
                new BookDuplicates.Dropped("abschnitt-2-1", "Prävention von Sturzunfällen", helmets,
                        java.util.Collections.singleton("p-3"), "abschnitt-2-1", "Prävention von Sturzunfällen",
                        first)));
        assertEquals("\nDoppelte Aussagen\n- 2 Sätze entfernt, weil ein früherer Satz dasselbe aus derselben Passage "
                + "sagt:\n- „Prävention von Sturzunfällen“: Beschleunigungssensoren besitzen die Fähigkeit, bei einer "
                + "solchen Lageveränderung einen am Rücken getragenen Airbag auszulösen, um eine Schutzwirkung zu "
                + "erzielen. (steht in „Positions- und Bewegungserfassung“)\n- „Prävention von Sturzunfällen“: "
                + "Intelligente Schutzhelme können Stürze oder starke Aufpralle erkennen und automatisch "
                + "Warnmeldungen auslösen. (steht in „Prävention von Sturzunfällen“)\n", report);
        assertEquals("", BookRunJob.duplicatesReport(java.util.Collections.<BookDuplicates.Dropped>emptyList()));
    }

    /**
     * The second real book (10.12.2026) printed two percentages of one source each (40 % [8], 41 % [13]) and counted
     * 14 answered questions with one source; its report said only "als Tatsache wiedergegeben: 0". The export counts
     * both, and the report of the run prints them, also when they are 0.
     */
    @Test
    public void theReportCountsWhatTheBookSaysFromOneSourceOnly() {
        assertEquals("\nAngaben aus nur einer Quelle\n- Prozentangaben, die das Buch in einer Klammer der einen "
                + "Quelle zuschreibt, aus der sie stammen: 2\n- Beantwortete Fragen, deren direkte Belege aus nur "
                + "einer Quelle stammen: 14 (im Buch unter „Fragen mit nur einer belegenden Quelle“ genannt)\n",
                BookRunJob.singleSourceReport(2, 14));
        assertEquals("\nAngaben aus nur einer Quelle\n- Prozentangaben, die das Buch in einer Klammer der einen "
                + "Quelle zuschreibt, aus der sie stammen: 0\n- Beantwortete Fragen, deren direkte Belege aus nur "
                + "einer Quelle stammen: 0\n", BookRunJob.singleSourceReport(0, 0));
    }

    /**
     * The mission report counts the sections as written, so its words, its sentences and its "behandelt" include
     * what the book does not print: a sentence left marked as not covered and a covered one that went with it. A
     * topic read "behandelt, 1 gedeckter Satz" for a sentence no reader finds; the report now says how many such
     * sentences there are. The sentences are made up.
     */
    @Test
    public void theGapsLineCountsAQuestionOfTheSameWordingOnceLikeTheCommand() {
        List<BookRun.QuestionLine> lines = Arrays.asList(
                gapLine("F001", "Welche Normen gelten?", BookRun.QuestionLine.State.NACHRECHERCHE, 0, 0),
                gapLine("F002", "Welche  Normen gelten ?", BookRun.QuestionLine.State.NUR_HINWEISE, 0, 0),
                gapLine("F003", " ", BookRun.QuestionLine.State.OFFEN, 0, 0),
                gapLine("F004", "Wer haftet?", BookRun.QuestionLine.State.BEANTWORTET, 2, 1),
                gapLine("F005", "Was kostet es?", BookRun.QuestionLine.State.AUSSERHALB, 0, 0),
                gapLine("F006", "Wie genau?", BookRun.QuestionLine.State.BEANTWORTET, 4, 2));

        assertEquals("Nachrecherche: 1 Frage ohne direkten Beleg, 1 Frage aus nur einer Quelle. /research-book-gaps "
                + "sucht Quellen dafür; du gibst die Funde frei, dann schreibt /start-book-run das Buch mit denselben "
                + "Fragen erneut.", BookRunJob.gapsLine(lines));
        assertFalse("the offer does not name the command that drafts the questions anew",
                BookRunJob.gapsLine(lines).contains("/start-book-run neu"));
        assertEquals("nothing open, no offer", "", BookRunJob.gapsLine(Collections.singletonList(
                gapLine("F001", "Wie genau?", BookRun.QuestionLine.State.BEANTWORTET, 4, 2))));
    }

    private static BookRun.QuestionLine gapLine(String id, String text, BookRun.QuestionLine.State state, int direct,
                                                int directSources) {
        return new BookRun.QuestionLine(new BookRun.Question(id, text, BookRun.Question.Origin.PFLICHT, "", null),
                state, "", "", direct, 0, 0, directSources);
    }

    @Test
    public void theReportCountsTheSentencesTheBookDoesNotPrint() {
        String weighs = "Die Weste wiegt 1,2 Kilogramm [1].";
        String releases = "Der Sensor löst den Airbag innerhalb von 80 Millisekunden aus [1].";
        String pointing = "Nach Angaben des Herstellers ermöglicht dies eine Auslösung, bevor der Körper aufschlägt "
                + "[1].";
        String alone = "Der Akku hält acht Stunden [1].";
        List<WrittenSection.Citation> cited = Collections.singletonList(new WrittenSection.Citation(1, "p-1",
                "hersteller", "Passage"));
        List<WrittenSection.Mark> marks = Arrays.asList(
                new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, releases, "NICHT_GEDECKT", "", false),
                new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, alone, "NICHT_GEDECKT", "", false),
                new WrittenSection.Mark(WrittenSection.Mark.Kind.ALS_TATSACHE, weighs, "GEDECKT", "", false));
        WrittenSection section = new WrittenSection("abschnitt-1-1", "Schutzwesten", "Technik", 400,
                WrittenSection.Status.OK, "", weighs + " " + releases + " " + pointing + "\n\n" + alone, 40, cited,
                null, marks, null, null, "modell", "hash", 4, 0L, 0L);
        WrittenSection failed = new WrittenSection("abschnitt-1-2", "Helme", "Technik", 400,
                WrittenSection.Status.FEHLER, "Zeitüberschreitung", "", 0, null, null, null, null, null, "modell",
                "hash", 4, 0L, 0L);

        assertEquals("\nSätze, die nicht im Buch stehen\n- Geschrieben, aber nicht gedruckt: 3 Sätze, davon 0 ohne "
                + "Quellenangabe, 2 nicht gedeckt und 1 gedeckt, aber mit dem Satz davor entfernt, auf den er "
                + "zurückverweist. Die Zahlen des Auftragsberichts oben (Länge, Themen, Fragen) zählen diese Sätze "
                + "mit.\n- Teile, deren Antwort keine Passage zitierte und die der Schreiber ein zweites Mal schrieb: "
                + "0.\n- Abschnitte, von denen nichts gedruckt wird: 0.\n",
                BookRunJob.unprintedReport(Arrays.asList(section, failed)));
        assertEquals("printed also with 0: a missing line would read as not looked for",
                "\nSätze, die nicht im Buch stehen\n- Geschrieben, aber nicht gedruckt: 0 Sätze.\n- Teile, deren "
                        + "Antwort keine Passage zitierte und die der Schreiber ein zweites Mal schrieb: 0.\n"
                        + "- Abschnitte, von denen nichts gedruckt wird: 0.\n",
                BookRunJob.unprintedReport(Collections.singletonList(failed)));
    }

    /**
     * A18 of the closing run (12.12.2026): the local book printed three sections without a single citation, 57 of 264
     * sentences without one. Only evidence is content: a sentence without a citation is not printed, a section of
     * which nothing is left is told as a gap, and the report counts what was dropped and what the writer wrote twice.
     */
    @Test
    public void theReportCountsSentencesWithoutACitationTheSecondAttemptsAndTheSectionsLeftWithNothing() {
        String opens = "Das Solarmodul bildet die zentrale Komponente der Anlage.";
        String weighs = "Ein Modul wiegt rund 20 Kilogramm [1].";
        String named = "Kabel müssen für den Strom ausgelegt sein, so Solaranbieter-Vergleich.";
        String alsoNamed = "Laut balkonkraftwerk.blog reicht ein Querschnitt von 1,5 Quadratmillimetern.";
        List<WrittenSection.Citation> cited = Collections.singletonList(new WrittenSection.Citation(1, "p-1",
                "hersteller", "Passage"));
        Map<String, Integer> once = new LinkedHashMap<String, Integer>();
        once.put("zweiterVersuch", 1);
        WrittenSection modules = new WrittenSection("abschnitt-1-1", "Solarmodule", "Technik", 400,
                WrittenSection.Status.OK, "", opens + " " + weighs, 15, cited, null,
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.OHNE_BELEG, opens, "",
                        "zitiert keine Passage", false)), null, once, "modell", "hash", 8, 0L, 0L);
        Map<String, Integer> twice = new LinkedHashMap<String, Integer>();
        twice.put("zweiterVersuch", 1);
        twice.put("teileOhneBeleg", 1);
        WrittenSection cables = new WrittenSection("abschnitt-1-5", "Kabel und Steckverbindungen", "Technik", 400,
                WrittenSection.Status.OK, "", named + " " + alsoNamed, 20, null, null, Arrays.asList(
                new WrittenSection.Mark(WrittenSection.Mark.Kind.OHNE_BELEG, named, "", "zitiert keine Passage",
                        false),
                new WrittenSection.Mark(WrittenSection.Mark.Kind.OHNE_BELEG, alsoNamed, "", "zitiert keine Passage",
                        false)), null, twice, "modell", "hash", 8, 0L, 0L);

        assertEquals(weighs, BookRunExport.withoutUncovered(modules));
        assertEquals("", BookRunExport.withoutUncovered(cables));
        assertEquals("\nSätze, die nicht im Buch stehen\n- Geschrieben, aber nicht gedruckt: 3 Sätze, davon 3 ohne "
                + "Quellenangabe, 0 nicht gedeckt und 0 gedeckt, aber mit dem Satz davor entfernt, auf den sie "
                + "zurückverweisen. Die Zahlen des Auftragsberichts oben (Länge, Themen, Fragen) zählen diese Sätze "
                + "mit.\n- Teile, deren Antwort keine Passage zitierte und die der Schreiber ein zweites Mal schrieb: "
                + "2; Teile, die am Ende keine Passage zitierten (auch ohne zweiten Versuch): 1.\n- Abschnitte, von denen nichts "
                + "gedruckt wird: 1 („Kabel und Steckverbindungen“).\n",
                BookRunJob.unprintedReport(Arrays.asList(modules, cables)));
        assertEquals("the words the book prints, not those the writer wrote", 6,
                BookRunJob.printedWords(BookRunExport.withoutUncovered(modules)));
    }

    /**
     * B4 of 11.12.2026: the report counted the sentences that state a claim of a maker, trader or association as a
     * fact and named none of them. A run on the scripted model with one source rated a seller whose claims the check
     * finds stated as a fact: {@code bericht.txt} lists each counted sentence under the count, with its source and
     * where the book prints it, and {@code ergebnis.json} carries the same list under {@code buch.alsTatsache}.
     */
    @Test
    public void theSentencesCountedAsAVendorsClaimStatedAsAFactAreListedInTheReportAndTheFigures() throws Exception {
        ResearchProjectContext project = workspace();
        BookRunJob job = new BookRunJob(null, null);
        Heard heard = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(new VendorFacts("sparblog.example")), heard));
        BookRunJob.Outcome outcome = heard.await();
        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());

        File out = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        String report = read(new File(out, "bericht.txt"));
        String book = read(new File(out, "buch.md"));
        JsonObject json = JsonParser.parseString(read(new File(out, "ergebnis.json"))).getAsJsonObject();
        int counted = json.getAsJsonObject("bericht").getAsJsonObject("saetze").get("alsTatsache").getAsInt();
        JsonArray facts = json.getAsJsonObject("buch").getAsJsonArray("alsTatsache");
        assertTrue(report, counted > 0);
        assertEquals("as many as the report counts", counted, facts.size());
        int at = report.indexOf("als Tatsache wiedergegeben: " + counted + ". ");
        assertTrue(report, at >= 0);
        int block = report.indexOf("\n  Die als Tatsache wiedergegebenen Sätze (wie geprüft; Fundstelle im Buch):\n",
                at);
        assertEquals("directly under the count", report.indexOf('\n', at), block);
        int printed = 0;
        for (int i = 0; i < facts.size(); i++) {
            JsonObject fact = facts.get(i).getAsJsonObject();
            String sentence = fact.get("satz").getAsString();
            assertTrue(fact.toString(), sentence.contains("[") && !fact.get("abschnittId").getAsString().isEmpty());
            assertTrue(report, report.contains("\n  - „" + fact.get("abschnitt").getAsString() + "“: "
                    + sentence.replaceAll("\\s*\\[\\d+]", "") + "\n"));
            JsonArray sources = fact.getAsJsonArray("quellen");
            assertEquals(fact.toString(), 1, sources.size());
            JsonObject source = sources.get(0).getAsJsonObject();
            assertEquals("HERSTELLER_HANDEL", source.get("quellenart").getAsString());
            assertEquals("JA", source.get("eigeninteresse").getAsString());
            assertTrue(source.toString(), source.get("adresse").getAsString().startsWith("https://sparblog.example/"));
            assertTrue(source.toString(), source.get("marke").getAsInt() >= 1
                    && !source.get("passageId").getAsString().isEmpty());
            if (fact.get("gedruckt").getAsBoolean() && !fact.get("satzImBuch").getAsString().isEmpty()) {
                printed++;
                String shown = fact.get("satzImBuch").getAsString();
                assertTrue(shown, book.contains(shown));
                assertTrue(shown, shown.contains("[" + source.get("nummerImBuch").getAsInt() + "]"));
                assertTrue(report, report.contains("\n    Quelle: [" + source.get("nummerImBuch").getAsInt() + "] "
                        + source.get("adresse").getAsString() + " (HERSTELLER_HANDEL)\n    im Buch "
                        + fact.get("abschnittImBuch").getAsString() + ": " + shown + "\n"));
            }
        }
        assertTrue("the seller's sentences stand in the book: " + facts, printed > 0);
        assertFalse("the mission report's own figures hold no sentence", json.getAsJsonObject("bericht").toString()
                .contains(facts.get(0).getAsJsonObject().get("satz").getAsString()));
    }

    /**
     * The scripted model of {@link BookRunTest} with the source of one host rated a maker or seller with a
     * self-interest, whose claims the sentence check finds stated as a fact. A sentence with the speaker put in
     * (", wie ein Anbieter angibt") it judges only partly covered, so the writer keeps the claim as it was written.
     */
    static final class VendorFacts implements MainModelChat {
        private static final java.util.regex.Pattern LABELLED = java.util.regex.Pattern.compile(
                "\\[(S\\d+)] „(.*?)“", java.util.regex.Pattern.DOTALL);
        private final MainModelChat script = ScriptedBookRun.model();
        private final String host;

        VendorFacts(String host) {
            this.host = host;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return script.complete(messages, temperature, maxOutputTokens);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            MainModelChatResult answer = script.completeJson(messages, temperature, maxOutputTokens, schemaJson);
            String system = messages.get(0).getContent();
            String prompt = messages.get(messages.size() - 1).getContent();
            if (!answer.isOk()) {
                return answer;
            }
            if (system.startsWith("Du beschreibst Quellen") && prompt.contains(host)) {
                JsonObject profile = JsonParser.parseString(answer.getText()).getAsJsonObject();
                profile.addProperty("quellenart", "HERSTELLER_HANDEL");
                profile.addProperty("eigeninteresse", "JA");
                return MainModelChatResult.ok(profile.toString());
            }
            if (system.startsWith("Du prüfst Sätze") && prompt.contains("- zuschreibung:")) {
                JsonObject verdict = JsonParser.parseString(answer.getText()).getAsJsonObject();
                if (verdict.has("urteile")) {
                    Map<String, String> sentences = new LinkedHashMap<String, String>();
                    java.util.regex.Matcher label = LABELLED.matcher(prompt);
                    while (label.find()) {
                        sentences.put(label.group(1), label.group(2));
                    }
                    for (com.google.gson.JsonElement entry : verdict.getAsJsonArray("urteile")) {
                        JsonObject one = entry.getAsJsonObject();
                        asFact(one, sentences.getOrDefault(one.get("nr").getAsString(), ""));
                    }
                } else {
                    int from = prompt.indexOf("Satz aus dem Buch:\n„");
                    asFact(verdict, from < 0 ? "" : prompt.substring(from, prompt.indexOf('“', from)));
                }
                return MainModelChatResult.ok(verdict.toString());
            }
            return answer;
        }

        private static void asFact(JsonObject verdict, String sentence) {
            verdict.addProperty("zuschreibung", "ALS_TATSACHE");
            if (sentence.contains("wie ein Anbieter angibt")) {
                verdict.addProperty("urteil", "TEILWEISE");
            }
        }

        @Override
        public String modelName() {
            return script.modelName();
        }
    }

    /**
     * Per section, what it held and what its writer was given: direct evidence, of it from statute, authority and
     * science, and the questions with direct evidence. A section the writer had nothing for is left out.
     */
    @Test
    public void theReportSaysPerSectionHowMuchEvidenceItHeldAndHowMuchTheWriterWasGiven() {
        Map<String, Integer> counts = new java.util.LinkedHashMap<String, Integer>();
        counts.put("belegt", 54);
        counts.put("belegeAnSchreiber", 10);
        counts.put("ersteStufe", 6);
        counts.put("ersteStufeAnSchreiber", 2);
        counts.put("fragenMitBeleg", 3);
        counts.put("fragenMitBelegAnSchreiber", 3);
        WrittenSection held = new WrittenSection("abschnitt-1-1", "Schutzwesten", "Technik", 400,
                WrittenSection.Status.OK, "", "Ein Satz [1].", 3, null, null, null, null, counts, "modell", "hash", 4,
                0L, 0L);
        WrittenSection empty = new WrittenSection("abschnitt-1-2", "Helme", "Technik", 400,
                WrittenSection.Status.OHNE_STOFF, "", "", 0, null, null, null, null, null, "modell", "hash", 4, 0L,
                0L);

        assertEquals("\nSchreiberpaket je Abschnitt (im Abschnitt / dem Schreiber gegeben)\n"
                + "- abschnitt-1-1 „Schutzwesten“: direkte Belege 54 / 10, davon aus Gesetz, Behörde und "
                + "Wissenschaft 6 / 2; Fragen mit Beleg 3 / 3\n"
                + "- Zusammen: direkte Belege 54 / 10, davon aus Gesetz, Behörde und Wissenschaft 6 / 2; Fragen mit "
                + "Beleg 3 / 3\n", BookRunJob.packReport(Arrays.asList(held, empty)));
        assertEquals("", BookRunJob.packReport(Collections.singletonList(empty)));
    }

    /**
     * Job B9: the report says how the writer was asked for the length, how many parts the sections were written in
     * and how many parts of an even split were joined to the part before them for want of direct evidence of their
     * own.
     */
    @Test
    public void theReportSaysHowTheWriterWasAskedForTheLength() {
        Map<String, Integer> counts = new java.util.LinkedHashMap<String, Integer>();
        counts.put("schreibAufrufe", 5);
        counts.put("schreibTeile", 3);
        counts.put("teileOhneNeueBelege", 1);
        WrittenSection written = new WrittenSection("abschnitt-1-1", "Schutzwesten", "Technik", 400,
                WrittenSection.Status.OK, "", "Ein Satz [1].", 3, null, null, null, null, counts, "modell", "hash", 4,
                0L, 0L);
        WrittenSection empty = new WrittenSection("abschnitt-1-2", "Helme", "Technik", 400,
                WrittenSection.Status.OHNE_STOFF, "", "", 0, null, null, null, null, null, "modell", "hash", 4, 0L,
                0L);
        PlanSectionWriter.Options writer = PlanSectionWriter.Options.defaults().withWordsPerCall(225)
                .withTopUp(false);
        assertEquals("\nSchreiber\n- Je Aufruf ein Ziel von 225 Wörtern mit bis zu 10 Passagen; ein Teil, der "
                + "keine direkten Belege bringt, die noch kein Teil des Abschnitts bekam, wird dem Teil davor "
                + "zugeschlagen (solange beide zusammen höchstens 11 Kernpunkte haben). Teile geschrieben: 3, Teile "
                + "ohne eigene direkte Belege dem Teil davor "
                + "zugeschlagen: 1; Schreibaufrufe: 5.\n- Auffüllen eines zu kurzen Teils: aus.\n",
                BookRunJob.writerReport(writer, Arrays.asList(written, empty)));
        String on = BookRunJob.writerReport(writer.withTopUp(new com.aresstack.askai.research.runtime.writer
                .TopUpCriteria(0.85, 2, com.aresstack.askai.research.runtime.writer.TopUpCriteria.Focus.KEY_POINTS,
                5)), Arrays.asList(written));
        assertTrue(on, on.endsWith("an (unter 85 % des Ziels, bis zu 2 Aufrufe, nur solange direkte Belege des "
                + "Teils unzitiert sind oder noch kein Aufruf sie bekam, je Aufruf bis zu 5 neue).\n"));
        assertEquals("", BookRunJob.writerReport(writer, Collections.singletonList(empty)));
    }

    /**
     * Where the writer's calls did not fit its context and lost text (the fit check per call of 12.12.2026), the
     * section's line says so: calls shortened, passages with a shorter text, passages left out, memory lines left
     * out, calls that did not fit even then. A passage the writer never saw does not hide behind the pack's count.
     */
    @Test
    public void theReportSaysWhereTheWritersCallsLostTextToItsContext() {
        Map<String, Integer> cut = new java.util.LinkedHashMap<String, Integer>();
        cut.put("belegt", 20);
        cut.put("belegeAnSchreiber", 20);
        cut.put("fragenMitBeleg", 1);
        cut.put("fragenMitBelegAnSchreiber", 1);
        cut.put("kontextGekuerzt", 2);
        cut.put("kontextPassagenGekuerzt", 5);
        cut.put("kontextPassagenWeggelassen", 1);
        cut.put("kontextGedaechtnisWeggelassen", 3);
        cut.put("kontextZuGross", 0);
        Map<String, Integer> fitted = new java.util.LinkedHashMap<String, Integer>(cut);
        for (String key : Arrays.asList("kontextGekuerzt", "kontextPassagenGekuerzt", "kontextPassagenWeggelassen",
                "kontextGedaechtnisWeggelassen")) {
            fitted.remove(key);
        }
        fitted.remove("kontextZuGross");
        Map<String, Integer> tooLarge = new java.util.LinkedHashMap<String, Integer>(fitted);
        tooLarge.put("kontextGekuerzt", 1);
        tooLarge.put("kontextZuGross", 1);
        List<WrittenSection> sections = new ArrayList<WrittenSection>();
        int i = 0;
        for (Map<String, Integer> counts : Arrays.asList(cut, fitted, tooLarge)) {
            i++;
            sections.add(new WrittenSection("abschnitt-1-" + i, "Teil " + i, "Technik", 400,
                    WrittenSection.Status.OK, "", "Ein Satz [1].", 3, null, null, null, null, counts, "modell", "hash",
                    4, 0L, 0L));
        }
        String line = "direkte Belege 20 / 20, davon aus Gesetz, Behörde und Wissenschaft 0 / 0; Fragen mit Beleg "
                + "1 / 1";
        assertEquals("\nSchreiberpaket je Abschnitt (im Abschnitt / dem Schreiber gegeben)\n"
                + "- abschnitt-1-1 „Teil 1“: " + line + "; Schreibkontext: 2 Aufrufe gekürzt, 5 Passagen mit kürzerem "
                + "Text, 1 Passage weggelassen, 3 Gedächtniszeilen weggelassen\n"
                + "- abschnitt-1-2 „Teil 2“: " + line + "\n"
                + "- abschnitt-1-3 „Teil 3“: " + line + "; Schreibkontext: 1 Aufruf gekürzt, 1 Aufruf passt trotzdem "
                + "nicht\n"
                + "- Zusammen: direkte Belege 60 / 60, davon aus Gesetz, Behörde und Wissenschaft 0 / 0; Fragen mit "
                + "Beleg 3 / 3; Schreibkontext: 3 Aufrufe gekürzt, 5 Passagen mit kürzerem Text, 1 Passage "
                + "weggelassen, 3 Gedächtniszeilen weggelassen, 1 Aufruf passt trotzdem nicht\n",
                BookRunJob.packReport(sections));
        assertEquals("the rewrites of single sentences, also where no call of the writer was cut",
                "; Schreibkontext: 2 Satzneufassungen gekürzt, 1 Satzneufassung nicht gesendet",
                BookRunJob.contextLine(new int[]{0, 0, 0, 0, 0, 2, 1}));
        assertEquals("; Schreibkontext: 1 Aufruf gekürzt, 1 Satzneufassung gekürzt",
                BookRunJob.contextLine(new int[]{1, 0, 0, 0, 0, 1, 0}));
    }

    /**
     * The mission of the second real book asked for 20 to 30 pages; its report said "Verlangt: 9.000 Wörter". The
     * run states the range the scope asks for; the plan keeps its one target, the upper end of the range.
     */
    @Test
    public void aLengthGivenAsARangeIsReportedAsARangeAndThePlanKeepsItsTarget() throws Exception {
        ResearchProjectContext project = workspace();
        ResearchScopeDraft scope = project.getScopeDraftStore().load().draftOrEmpty();
        project.getScopeDraftStore().save(scope.toBuilder().deliverable(new ResearchDeliverable(12, 16,
                ResearchDeliverable.LengthUnit.PAGES, SynthesisPolicy.defaults())).build());

        BookRunJob.Models models = ScriptedBookRun.models(ScriptedBookRun.model());
        BookRun.Settings settings = BookRunJob.settings(WorkspaceBasket.read(project, "de"), models);
        assertEquals("the plan works with the upper end of the range", 4800, settings.getTargetWords());
        assertEquals(3600, settings.getRequestedMinWords());
        assertEquals(4800, settings.getRequestedMaxWords());
        assertEquals(BookRunJob.EVIDENCE_CALLS, settings.getEvidenceCalls());
        assertTrue(settings.isMissionLed() && settings.isStaleDropped());
        assertEquals("the writer is asked for 225 words a call (job B9)", 225, settings.getWriter().getWordsPerCall());
        assertFalse(settings.getWriter().isTopUp());
        EvidenceRounds rounds = settings.getEvidenceRounds();
        assertEquals("the app reads in rounds: at most 6 calls, until 6 direct evidence texts from 3 sources, one of "
                + "them of the first or second tier", Arrays.asList(6, 6, 3, 2), Arrays.asList(rounds.getMaxCalls(),
                rounds.getMinDirect(), rounds.getMinSources(), rounds.getGoodTier()));

        BookRunJob job = new BookRunJob(null, null);
        Heard heard = new Heard();
        assertNull(job.start(project, "de", models, heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        assertEquals("Korb: 7 Quellen mit 14 Passagen, Zielumfang 4800 Wörter (verlangt: 3600 bis 4800).",
                heard.lines.get(0));
        File out = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        String report = read(new File(out, "bericht.txt"));
        assertTrue(report, report.contains("\n  Verlangt: 3.600 bis 4.800 Wörter. Geschrieben: "));
        JsonObject json = JsonParser.parseString(read(new File(out, "ergebnis.json"))).getAsJsonObject();
        assertEquals(4800, json.get("zielWoerter").getAsInt());
        assertEquals(3600, json.get("verlangtMinWoerter").getAsInt());
        assertEquals(4800, json.get("verlangtMaxWoerter").getAsInt());
        JsonObject length = json.getAsJsonObject("bericht").getAsJsonObject("laenge");
        assertEquals(3600, length.get("verlangtMin").getAsInt());
        assertEquals(4800, length.get("verlangtMax").getAsInt());
    }

    @Test
    public void aRunWritesTheBookAndItsReportsAndSaysInGermanWhatItCameTo() throws Exception {
        ResearchProjectContext project = workspace();
        BookRunJob job = new BookRunJob(null, null);
        Heard heard = new Heard();

        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        assertFalse(job.isRunning());
        assertEquals(1, heard.finished);
        File out = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        assertEquals(new File(out, "buch.md"), outcome.getBook());
        for (String name : new String[]{"buch.md", "fragen.md", "bericht.txt", "ergebnis.json"}) {
            assertTrue(name, new File(out, name).isFile());
        }

        String book = read(new File(out, "buch.md"));
        assertTrue(book, book.startsWith("# " + ScriptedBookRun.TITLE + "\n\nDieses Buch zitiert "));
        assertTrue(book, book.contains("\n\n## Inhalt\n\n- 1 Anlage und Nutzung\n"));
        assertTrue("the sources carry the titles and addresses of the workspace", book.contains(
                "[1] Regenwasser im Haus nutzen. ") && book.contains("<https://wasserratgeber.example/"));
        assertTrue(book, book.contains("## Offene Fragen\n") && book.contains("- " + ScriptedBookRun.UNANSWERED));

        String questions = read(new File(out, "fragen.md"));
        assertTrue(questions, questions.startsWith("# Fragen des Buchs: " + ScriptedBookRun.TITLE + "\n\n"
                + "7 Fragen aus dem Auftrag: 6 beantwortet, 0 nur mit Hinweisen, 0 offen, 1 mit "
                + "Nachrecherchebedarf.\n\n## Beantwortet\n\n- F001 "));
        // "Aufbau der Anlage" has one sentence and stands in the book under "Verwendung im Haushalt"
        assertTrue("an answered question names the heading it stands under and how many sources its direct evidence "
                + "has", questions.contains(" → Abschnitt „Verwendung im Haushalt“, direkte Belege aus 1 Quelle\n"));
        assertFalse(questions, questions.contains("„Aufbau der Anlage“"));
        assertTrue(questions, questions.contains("## Nachrecherche nötig\n\n- F007 " + ScriptedBookRun.UNANSWERED
                + " (vom Auftrag verlangt"));
        String report = read(new File(out, "bericht.txt"));
        assertTrue(report, report.contains("\n\nFragen des Buchs\n- F001 BEANTWORTET: "));
        assertTrue("the target of the run is the length asked for", report.contains("\n  Verlangt: "
                + String.format(java.util.Locale.GERMANY, "%,d", ScriptedBookRun.TARGET_WORDS) + " Wörter. Geschrieben: "));
        assertFalse("a book run has no concept and no later round", report.contains("Themen des Konzepts")
                || report.contains("keine Länge angegeben") || report.contains("erneut geprüft")
                || report.contains("noch keine Frage zu diesem Thema"));
        assertTrue(report, report.contains("\nBelege nach Art der Quelle\n- ") && report.contains(" direkte Belege: ")
                && report.contains("\n- Die nächste Hälfte dessen, was die ersten Aufrufe einer Frage lesen, blieb "
                + "in der Folge der Nähe, gleich welcher Quellenart; dahinter bekam jeder weitere Host einen Platz, "
                + "die bessere Quellenart zuerst, dann folgte der Rest nach Nähe.\n"));
        assertFalse("nothing was said twice, so nothing is listed as taken out", report.contains("Doppelte Aussagen"));
        assertFalse("no passage of this basket announces a date", report.contains("Veraltete Passagen"));
        assertTrue("what the sections hold and the book does not print is counted: " + report, report.contains(
                "\nSätze, die nicht im Buch stehen\n- Geschrieben, aber nicht gedruckt: "));
        // what decides how much the run read stands in the report, not only in the figures
        assertTrue(report, report.contains("\nEinstellungen des Laufs\n- Vom Auftrag geführt (Gliederung und Fragen "
                + "aus Auftrag und Weidezaun). Belegprüfung je Frage in Runden: zuerst die nächsten Passagen, die 2 "
                + "Aufrufe im Kontext fassen, dann je Runde ein weiterer Aufruf mit noch nicht geprüften Texten, bis "
                + "die Frage 6 direkte Belege aus "
                + "3 Quellen (eine davon der ersten oder zweiten Stufe) hat, höchstens 6 Aufrufe je Frage; gefragt in "
                + "Aufrufen mit begrenzter Antwort. Kontext, nach dem die Bündel der Belegprüfung bemessen sind: "
                + EvidenceBundleJudge.Options.defaults().getContextTokens() + " Tokens.\n\nBelege nach Art der "
                + "Quelle\n- "));
        // what the check read per question and why it stopped
        // the scripted basket is small: one call of the default context holds every candidate of a question, so no
        // question meets the rule of 6 texts from 3 sources and every reading ends with the basket read
        StringBuilder readings = new StringBuilder("\nLesung der Belegprüfung\n- 7 Fragen: 77 Passagen in 7 Aufrufen; "
                + "Regel erfüllt bei 0, Deckel erreicht bei 0, Korb erschöpft bei 7.\n");
        for (int question = 1; question <= 7; question++) {
            readings.append("- F00").append(question).append(": 11 Passagen in 1 Aufruf, Korb erschöpft\n");
        }
        assertTrue(report, report.contains(readings + "\nSätze, die nicht im Buch stehen\n"));

        JsonObject json = JsonParser.parseString(read(new File(out, "ergebnis.json"))).getAsJsonObject();
        JsonObject run = json.getAsJsonObject("lauf");
        assertTrue("led by the mission", run.get("auftragsgefuehrt").getAsBoolean());
        assertEquals("two calls of the evidence check per question since the second real book",
                BookRunJob.EVIDENCE_CALLS, run.get("belegAufrufe").getAsInt());
        assertEquals(2, BookRunJob.EVIDENCE_CALLS);
        JsonObject rule = run.getAsJsonObject("belegRegel");
        assertEquals(6, rule.get("aufrufeHoechstens").getAsInt());
        assertEquals(6, rule.get("direkteBelege").getAsInt());
        assertEquals(3, rule.get("quellen").getAsInt());
        assertEquals(2, rule.get("besteStufeHoechstens").getAsInt());
        JsonObject reading = json.getAsJsonObject("lesung");
        assertEquals(Arrays.asList(7, 7, 77, 0, 0, 7), Arrays.asList(reading.get("fragen").getAsInt(),
                reading.get("aufrufe").getAsInt(), reading.get("passagen").getAsInt(),
                reading.get("regelErfuellt").getAsInt(), reading.get("deckel").getAsInt(),
                reading.get("korbErschoepft").getAsInt()));
        for (com.google.gson.JsonElement element : json.getAsJsonArray("fragen")) {
            JsonObject q = element.getAsJsonObject();
            assertEquals(q.toString(), 1, q.get("belegAufrufe").getAsInt());
            assertEquals(q.toString(), 11, q.get("gelesenePassagen").getAsInt());
            assertEquals(q.toString(), "KORB_ERSCHOEPFT", q.get("lesungEnde").getAsString());
            assertTrue(q.toString(), q.get("modellAufrufe").getAsInt() >= 1);
        }
        assertEquals("one line for each sentence the report counts as a claim stated as a fact",
                json.getAsJsonObject("bericht").getAsJsonObject("saetze").get("alsTatsache").getAsInt(),
                json.getAsJsonObject("buch").getAsJsonArray("alsTatsache").size());
        assertEquals(json.getAsJsonObject("buch").getAsJsonArray("alsTatsache").size() > 0,
                report.contains("  Die als Tatsache wiedergegebenen Sätze (wie geprüft; Fundstelle im Buch):\n"));
        assertEquals(1, run.get("kapazitaet").getAsInt());
        assertTrue("all three are on unless switched off", run.get("quellenrang").getAsBoolean()
                && run.get("doppelteEntfernen").getAsBoolean() && run.get("veralteteAuslassen").getAsBoolean());
        assertEquals(0, json.getAsJsonObject("buch").get("doppelteSaetzeEntfernt").getAsInt());
        assertEquals(0, json.getAsJsonObject("korb").get("passagenVeraltet").getAsInt());
        // what the export counted while it made the book reaches the report and the figures
        int single = json.getAsJsonObject("buch").get("fragenAusEinerQuelle").getAsInt();
        int listed = 0;
        int block = book.indexOf("## Fragen mit nur einer belegenden Quelle\n\nDiese Fragen beantwortet das Buch, "
                + "aber nur eine unabhängige Quelle belegt sie direkt; was es sonst dazu zitiert, gibt denselben Text wieder oder höchstens Hinweise:\n\n");
        assertTrue(book, block >= 0);
        for (String line : book.substring(block).split("\n\n")[2].split("\n")) {
            listed += line.startsWith("- ") ? 1 : 0;
        }
        assertTrue("the question on the parts of the plant at least", single >= 1);
        assertEquals("as many as the book lists", listed, single);
        assertEquals("no percentage of one source in this book", 0, json.getAsJsonObject("buch")
                .get("prozentangabenMitQuellenzusatz").getAsInt());
        assertFalse(book, book.contains("(Angabe von "));
        assertTrue(report, report.contains(BookRunJob.singleSourceReport(0, single) + "\nTextschwächen\n"));
        // every changed naming of a source, before and after, and the shape of sentences by kind in the figures
        String attributions = read(new File(out, "zuschreibungen.md"));
        assertTrue(attributions, attributions.startsWith("# Geänderte Zuschreibungen: "));
        JsonObject weak = json.getAsJsonObject("buch").getAsJsonObject("textschwaechen");
        assertEquals(weak.get("zuschreibungenGeaendert").getAsInt() == 0, attributions.contains("in keinem Satz"));
        assertTrue(weak.toString(), weak.getAsJsonObject("satzform").has("formZurueck"));
        assertEquals("one number asked for: both bounds are the target", ScriptedBookRun.TARGET_WORDS,
                json.get("verlangtMinWoerter").getAsInt());
        assertEquals(ScriptedBookRun.TARGET_WORDS, json.get("verlangtMaxWoerter").getAsInt());
        assertEquals("the question on the parts of the plant has one source", 1, json.getAsJsonArray("fragen")
                .get(0).getAsJsonObject().get("belegtQuellen").getAsInt());
        assertEquals("the section as written", "Aufbau der Anlage", json.getAsJsonArray("fragen").get(0)
                .getAsJsonObject().get("abschnitt").getAsString());
        assertEquals("the heading the book prints it under", "Verwendung im Haushalt", json.getAsJsonArray("fragen")
                .get(0).getAsJsonObject().get("abschnittImBuch").getAsString());
        JsonObject tiers = json.getAsJsonObject("buch").getAsJsonObject("belegeNachQuellenrang");
        assertTrue(tiers.toString(), tiers.get("direkteBelege").getAsInt() > 0);
        assertEquals(tiers.get("direkteBelege").getAsInt(), tiers.get("rang1").getAsInt()
                + tiers.get("rang2").getAsInt() + tiers.get("rang3").getAsInt());
        JsonObject runTiers = json.getAsJsonObject("buch").getAsJsonObject("belegeNachRangImLauf");
        assertTrue("the app tiers by host", runTiers.get("rangJeHost").getAsBoolean());
        for (String key : Arrays.asList("direkteBelege", "rang1", "rang2", "rang3")) {
            assertEquals(key, tiers.get(key).getAsInt(), runTiers.get(key).getAsInt());
        }
        assertEquals(7, json.getAsJsonObject("korb").get("quellen").getAsInt());
        assertEquals(14, json.getAsJsonObject("korb").get("passagen").getAsInt());
        assertEquals(6, json.getAsJsonObject("buch").get("abschnitte").getAsInt());
        assertEquals(6, json.getAsJsonObject("fragenAbdeckung").get("BEANTWORTET").getAsInt());
        assertEquals(1, json.getAsJsonObject("fragenAbdeckung").get("NACHRECHERCHE").getAsInt());
        assertEquals(7, json.getAsJsonArray("schritte").size());
        assertEquals("the one sentence rewrite the script refuses: " + json.getAsJsonArray("schritte"), 1,
                json.get("fehlgeschlageneAufrufe").getAsInt());
        assertEquals("every piece of work has its result", 0, json.get("arbeitOhneErgebnis").getAsInt());
        int words = json.getAsJsonObject("buch").get("woerter").getAsInt();
        int cited = json.getAsJsonObject("buch").get("zitierteQuellen").getAsInt();
        assertTrue(words > 0 && cited >= 3);
        // each cited source with the kind the run gave it, so the sentences can be split by kind of source
        JsonArray sources = json.getAsJsonObject("buch").getAsJsonArray("quellen");
        assertEquals(sources.toString(), cited, sources.size());
        for (int i = 0; i < sources.size(); i++) {
            JsonObject source = sources.get(i).getAsJsonObject();
            assertTrue(source.toString(), source.get("adresse").getAsString().startsWith("http"));
            int tier = source.get("rang").getAsInt();
            assertTrue(source.toString(), tier >= 1 && tier <= SourceTiers.TIERS);
            // the script rates no source with self-interest and gives every host one kind: the run keeps each kind
            assertEquals(source.toString(), tier, source.get("rangImLauf").getAsInt());
            String kind = source.get("quellenart").getAsString();
            assertEquals(source.toString(), kind.equals("HERSTELLER_HANDEL") || kind.equals("VERBAND"),
                    source.get("zuschreibungVerlangt").getAsBoolean());
            assertTrue(source.toString(), Arrays.asList("JA", "NEIN", "UNKLAR", "")
                    .contains(source.get("eigeninteresse").getAsString()));
        }

        // round 4 of 11.12.2026: the summary said "19 sections" in both books and nowhere which of the 20 was left
        // without text; the section of the question no source answers has none
        assertEquals(7, json.getAsJsonObject("buch").get("abschnitteGliederung").getAsInt());
        assertEquals(6, json.getAsJsonObject("buch").get("abschnitteGeplant").getAsInt());
        assertEquals("[\"Förderung\"]", json.getAsJsonObject("buch").getAsJsonArray("abschnitteOhneText").toString());
        String text = outcome.getText();
        assertTrue(text, text.startsWith("Buchlauf abgeschlossen: „" + ScriptedBookRun.TITLE + "“\nBuch: "
                + new File(out, "buch.md").getAbsolutePath() + "\nUmfang: " + words + " Wörter in 6 von 7 "
                + "Abschnitten der Gliederung; ohne Text: „Förderung“; " + cited + " zitierte Quellen von 7 im Korb.\nFragen: 6 beantwortet, 0 nur mit Hinweisen, 0 offen, "
                + "1 mit Nachrecherchebedarf.\nModellaufrufe: " + json.get("aufrufe").getAsInt()
                + ", davon 1 fehlgeschlagen. Dauer: "));
        // the last line offers the follow-up research for what the run left open, counted by its own rule
        assertTrue(text, text.endsWith("ergebnis.json (Kennzahlen), zuschreibungen.md (geänderte Nennungen von "
                + "Quellen).\nNachrecherche: 1 Frage ohne direkten Beleg, 3 Fragen aus nur einer Quelle. "
                + "/research-book-gaps sucht Quellen dafür; du gibst die Funde frei, dann schreibt /start-book-run "
                + "das Buch mit denselben Fragen erneut."));
        OpenQuestions.Result open = OpenQuestions.read(project.getProjectDirectory());
        assertEquals(1, open.count(OpenQuestions.Kind.OHNE_BELEG));
        assertEquals(3, open.count(OpenQuestions.Kind.EINE_QUELLE));
        // "Aufbau der Anlage" has one sentence and stands under "Verwendung im Haushalt": its question stays answered
        // from one source and the follow-up research still asks for a second one, whatever heading the book prints
        String foldedQuestion = json.getAsJsonArray("fragen").get(0).getAsJsonObject().get("frage").getAsString();
        OpenQuestions.Question folded = null;
        for (OpenQuestions.Question question : open.getQuestions()) {
            if (question.getText().equals(foldedQuestion)) {
                folded = question;
            }
        }
        assertNotNull("the question of the folded section is searched for: " + open.getQuestions(), folded);
        assertEquals(OpenQuestions.Kind.EINE_QUELLE, folded.getKind());
        assertEquals("BEANTWORTET", folded.getState());
        assertEquals(1, folded.getDirectSources());
        assertEquals("the run's own count of questions from one source is the command's",
                json.getAsJsonObject("buch").get("fragenAusEinerQuelle").getAsInt(),
                open.count(OpenQuestions.Kind.EINE_QUELLE));
        assertEquals("the status of a job without a run is how the last one ended", text, job.status());

        List<String> lines = new ArrayList<String>(heard.lines);
        assertEquals("Korb: 7 Quellen mit 14 Passagen, Zielumfang 4000 Wörter.", lines.get(0));
        List<String> steps = new ArrayList<String>();
        List<String> sections = new ArrayList<String>();
        for (String line : lines) {
            if (line.startsWith("Schritt ") && line.endsWith(" …")) {
                steps.add(line);
            } else if (line.startsWith("Abschnitt ")) {
                sections.add(line);
            }
        }
        assertEquals("every step of the run as one German line", Arrays.asList(
                "Schritt 1 von 7: Quellensteckbriefe …", "Schritt 2 von 7: Einbettung der Passagen …",
                "Schritt 3 von 7: Gliederung und Fragen aus dem Auftrag …",
                "Schritt 4 von 7: Prüfung der Fragen am Weidezaun …", "Schritt 5 von 7: Belegprüfung …",
                "Schritt 6 von 7: Abschnittsplan …", "Schritt 7 von 7: Schreiben und Satzprüfung …"), steps);
        assertEquals(6, sections.size());
        assertEquals("Abschnitt 1 von 6: „Aufbau der Anlage“", sections.get(0));
        assertTrue(lines.toString(), lines.contains("Schritt 1 von 7 fertig: Quellensteckbriefe (7 Modellaufrufe, 0 s)"));
        assertTrue(lines.toString(), lines.contains("Schritt 2 von 7 fertig: Einbettung der Passagen (ohne "
                + "Modellaufruf, 0 s)"));
    }

    @Test
    public void oneRunAtATimeAndAStopEndsItWithoutABook() throws Exception {
        ResearchProjectContext project = workspace();
        BookRunJob job = new BookRunJob(null, null);
        ScriptedBookRun.Gate model = new ScriptedBookRun.Gate();
        Heard heard = new Heard();
        assertFalse("nothing to stop before a run", job.stop());

        assertNull(job.start(project, "de", ScriptedBookRun.models(model), heard));
        assertTrue("the run is in its first model call", model.awaitCall(30));
        assertTrue(job.isRunning());
        assertEquals("Buchlauf läuft: Schritt 1 von 7: Quellensteckbriefe", job.status());

        Heard second = new Heard();
        assertEquals("Es läuft bereits ein Buchlauf (Schritt 1 von 7: Quellensteckbriefe). /stop-book-run beendet "
                + "ihn.", job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), second));
        assertEquals("a refused start hears nothing", 0, second.finished);

        assertTrue(job.stop());
        BookRunJob.Outcome outcome = heard.await();

        assertTrue("the call in flight was aborted", model.wasAborted());
        assertEquals(BookRunJob.Outcome.Kind.GESTOPPT, outcome.getKind());
        assertEquals("Buchlauf gestoppt (Schritt 1 von 7: Quellensteckbriefe). Es wurde kein Buch geschrieben; ein "
                + "neuer Lauf beginnt von vorn.", outcome.getText());
        assertNull(outcome.getBook());
        assertFalse(job.isRunning());
        assertFalse("a stopped run writes nothing", new File(project.getProjectDirectory(), BookRunJob.FOLDER)
                .exists());
        assertFalse("no step after the stop", heard.lines.contains("Schritt 2 von 7: Einbettung der Passagen …"));

        // the job is free again: a new run starts from the beginning and finishes
        Heard again = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), again));
        assertEquals(BookRunJob.Outcome.Kind.FERTIG, again.await().getKind());
        assertTrue(new File(project.getProjectDirectory(), BookRunJob.FOLDER + "/buch.md").isFile());
    }

    @Test
    public void aStopBetweenTwoSectionsEndsTheWritingAndGivesNoBook() throws Exception {
        ResearchProjectContext project = workspace();
        final BookRunJob job = new BookRunJob(null, null);
        Heard heard = new Heard() {
            @Override
            public void progress(String line) {
                super.progress(line);
                if (line.startsWith("Abschnitt 2 von ")) {
                    job.stop(); // the user stops while the second section is about to be written
                }
            }
        };

        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.GESTOPPT, outcome.getKind());
        assertTrue(outcome.getText(), outcome.getText().startsWith("Buchlauf gestoppt (Abschnitt 2 von 6: "));
        for (String line : heard.lines) {
            assertFalse("no section is begun after the stop: " + line, line.startsWith("Abschnitt 3 von "));
        }
        assertFalse(new File(project.getProjectDirectory(), BookRunJob.FOLDER).exists());
    }

    @Test
    public void aWorkspaceThatCannotFeedARunEndsTheRunAtOnceWithItsGermanReasonAndAMissingModelRefusesTheStart()
            throws Exception {
        BookRunJob job = new BookRunJob(null, null);
        MainModelChat model = ScriptedBookRun.model();

        // the workspace is read on the thread of the run, not on the caller's (the UI thread for a typed command):
        // the start is accepted and the reason is the outcome of the run
        ResearchProjectContext empty = ResearchProjectContext.open("chat-2", folder.newFolder("empty"));
        Heard noMission = new Heard();
        assertNull(job.start(empty, "de", ScriptedBookRun.models(model), noMission));
        BookRunJob.Outcome outcome = noMission.await();
        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertTrue(outcome.getText(), outcome.getText().startsWith("Buchlauf abgebrochen, bevor er begann: Der "
                + "Arbeitsbereich hat noch keinen Buchauftrag."));
        assertNull(outcome.getBook());
        assertEquals("the workspace was read on the thread of the run", "research-book-run", noMission.thread);
        assertTrue("nothing but the outcome: " + noMission.lines, noMission.lines.isEmpty());
        assertFalse(job.isRunning());
        assertEquals(outcome.getText(), job.status());

        empty.getScopeDraftStore().save(ResearchScopeDraft.builder().mission("Ein Ratgeber.").build());
        Heard noSources = new Heard();
        assertNull(job.start(empty, "de", ScriptedBookRun.models(model), noSources));
        outcome = noSources.await();
        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertTrue(outcome.getText(), outcome.getText().startsWith("Buchlauf abgebrochen, bevor er begann: Der Korb "
                + "ist leer: "));
        assertFalse(new File(empty.getProjectDirectory(), BookRunJob.FOLDER).exists());

        // what costs nothing is refused at once, before any run
        Heard heard = new Heard();
        ResearchProjectContext full = workspace();
        String noModel = job.start(full, "de", new BookRunJob.Models(null, null, null, ScriptedBookRun.vectors(), 1,
                0), heard);
        assertTrue(noModel, noModel.startsWith("Für den Buchlauf fehlt ein Modell: "));
        String noEmbedding = job.start(full, "de", new BookRunJob.Models(model, model, model, null, 1, 0), heard);
        assertTrue(noEmbedding, noEmbedding.startsWith("Für den Buchlauf fehlt ein Modell: "));
        assertTrue(job.start(full, "de", null, heard).startsWith("Für den Buchlauf fehlt ein Modell: "));

        assertFalse(job.isRunning());
        assertEquals("a refused start is no run", 0, heard.finished);
    }

    @Test
    public void aStepThatFailsForGoodEndsTheRunWithAGermanLineAndTheJobIsFreeAgain() throws Exception {
        ResearchProjectContext project = workspace();
        final List<Long> pauses = Collections.synchronizedList(new ArrayList<Long>());
        BookRunJob job = new BookRunJob(null, null, pauses::add);
        MainModelChat model = ScriptedBookRun.model();
        EmbeddingPort down = (role, texts) -> {
            throw new IllegalStateException("embedding service unavailable");
        };
        Heard heard = new Heard();

        assertNull(job.start(project, "de", new BookRunJob.Models(model, model, model, down, 1, 0), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertEquals("Buchlauf abgebrochen. Schritt „einbettung“: Die Einbettung der 11 Passagen ist nach 3 Versuchen "
                + "fehlgeschlagen: embedding service unavailable Es wurde kein Buch geschrieben.", outcome.getText());
        assertEquals(2, pauses.size());
        assertFalse(job.isRunning());
        assertFalse(new File(project.getProjectDirectory(), BookRunJob.FOLDER).exists());

        // an exception of any other kind ends the run the same way: reported in German, nothing left running
        EmbeddingPort broken = (role, texts) -> {
            throw new Error("simulated internal error of the test");
        };
        Heard crashed = new Heard();
        assertNull(job.start(project, "de", new BookRunJob.Models(model, model, model, broken, 1, 0), crashed));
        BookRunJob.Outcome error = crashed.await();
        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, error.getKind());
        assertTrue(error.getText(), error.getText().startsWith("Buchlauf fehlgeschlagen (Schritt 2 von 7: Einbettung "
                + "der Passagen): interner Fehler."));
        assertFalse(job.isRunning());
        assertNotNull(job.status());
    }

    /** The four files of a run by name with their bytes. */
    private static Map<String, String> files(File out) throws Exception {
        Map<String, String> files = new LinkedHashMap<String, String>();
        for (String name : new String[]{"buch.md", "fragen.md", "bericht.txt", "ergebnis.json",
                "zuschreibungen.md"}) {
            files.put(name, read(new File(out, name)));
        }
        return files;
    }

    @Test
    public void aRunWhoseModelAnswersNothingStopsAtTheOutlineAndLeavesTheBookOfAnEarlierRunAlone() throws Exception {
        ResearchProjectContext project = workspace();
        BookRunJob job = new BookRunJob(null, null);
        Heard good = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), good));
        assertEquals(BookRunJob.Outcome.Kind.FERTIG, good.await().getKind());
        File out = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        Map<String, String> before = files(out);

        // the model fails every call, as a model that is down or answers nothing usable
        MainModelChat silent = new MainModelChat() {
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
                return MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "Read timed out");
            }

            public String modelName() {
                return "silent";
            }
        };
        Heard heard = new Heard();

        // asked to draft anew: with mission and fence unchanged the run would take the outline of the first one
        assertNull(job.start(project, "de", ScriptedBookRun.models(silent), heard, true));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals("a run without an outline is no finished book", BookRunJob.Outcome.Kind.FEHLGESCHLAGEN,
                outcome.getKind());
        assertEquals("Buchlauf abgebrochen. Schritt „gliederung“: Das Modell hat aus dem Auftrag keine Gliederung "
                + "geliefert (model call failed (TIMEOUT): Read timed out). Ohne Gliederung gibt es keine Fragen und "
                + "kein Buch. Es wurde kein Buch geschrieben.", outcome.getText());
        assertNull(outcome.getBook());
        assertTrue(heard.lines.toString(), heard.lines.contains("Schritt 3 von 7 fertig: Gliederung und Fragen aus "
                + "dem Auftrag (2 Modellaufrufe, 2 fehlgeschlagen, 1 von 1 ohne Ergebnis, 0 s)"));
        assertFalse("no step after the outline: " + heard.lines, heard.lines.contains(
                "Schritt 4 von 7: Prüfung der Fragen am Weidezaun …"));
        assertEquals("the book and the reports of the earlier run are untouched", before, files(out));
        assertEquals("nothing else was put into the folder (book, four reports, the verdicts of the check, the "
                + "source profiles)", 7,
                out.list().length);
    }

    /** The system prompt of the outline call, of the check against the fence and of the evidence check. */
    private static final String OUTLINE_ROLE = "Du planst ein Sachbuch: Aus dem Buchauftrag entwirfst du die Gliederung";
    private static final String CHECK_ROLE = "Du prüfst Fragen eines Sachbuchs";
    private static final String EVIDENCE_ROLE = "Du prüfst für ein Sachbuch, welche Passagen";
    /** The system prompt of a source profile. */
    private static final String PROFILE_ROLE = "Du beschreibst Quellen";

    /** The scripted model, counting its structured calls by the role their system prompt names. */
    private static final class Counting implements MainModelChat {
        private final MainModelChat script = ScriptedBookRun.model();
        private final Map<String, AtomicInteger> calls = new java.util.concurrent.ConcurrentHashMap<String,
                AtomicInteger>();
        private final String name;

        Counting() {
            this(null);
        }

        /** @param name the model's name; {@code null} keeps the script's */
        Counting(String name) {
            this.name = name;
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return script.complete(messages, temperature, maxOutputTokens);
        }

        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            String system = messages.get(0).getContent();
            for (String role : Arrays.asList(OUTLINE_ROLE, CHECK_ROLE, EVIDENCE_ROLE, PROFILE_ROLE)) {
                if (system.startsWith(role)) {
                    calls.computeIfAbsent(role, key -> new AtomicInteger()).incrementAndGet();
                }
            }
            return script.completeJson(messages, temperature, maxOutputTokens, schemaJson);
        }

        int count(String role) {
            AtomicInteger n = calls.get(role);
            return n == null ? 0 : n.get();
        }

        public String modelName() {
            return name != null ? name : script.modelName();
        }
    }

    /** One finished run of the scripted model on a workspace; {@code fresh} drafts the outline anew. */
    private static Heard finishedRun(ResearchProjectContext project, Counting model, boolean fresh) throws Exception {
        return finishedRun(project, ScriptedBookRun.models(model), fresh);
    }

    private static Heard finishedRun(ResearchProjectContext project, BookRunJob.Models models, boolean fresh)
            throws Exception {
        Heard heard = new Heard();
        assertNull(new BookRunJob(null, null).start(project, "de", models, heard, fresh));
        BookRunJob.Outcome outcome = heard.await();
        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        return heard;
    }

    private static JsonObject result(ResearchProjectContext project) throws Exception {
        return JsonParser.parseString(read(new File(project.getProjectDirectory(), BookRunJob.FOLDER
                + "/ergebnis.json"))).getAsJsonObject();
    }

    /** The question lines of a result: id and wording in order. */
    private static List<String> questions(JsonObject result) {
        List<String> out = new ArrayList<String>();
        for (com.google.gson.JsonElement line : result.getAsJsonArray("fragen")) {
            out.add(line.getAsJsonObject().get("id").getAsString() + " " + line.getAsJsonObject().get("frage")
                    .getAsString());
        }
        return out;
    }

    private static JsonObject line(JsonObject result, String question) {
        for (com.google.gson.JsonElement line : result.getAsJsonArray("fragen")) {
            if (line.getAsJsonObject().get("frage").getAsString().equals(question)) {
                return line.getAsJsonObject();
            }
        }
        throw new AssertionError("no question " + question + " in " + result.getAsJsonArray("fragen"));
    }

    private static boolean saidLine(Heard heard, String start) {
        for (String line : new ArrayList<String>(heard.lines)) {
            if (line.startsWith(start)) {
                return true;
            }
        }
        return false;
    }

    /** The source a follow-up research found for the question no source of the basket answers. */
    static void addFundingSource(ResearchProjectContext project) throws Exception {
        ScriptedBookRun.addSource(project, "foerderung", "https://foerderratgeber.example/regenwasser",
                "Förderung von Regenwasseranlagen", "Für Regenwasseranlagen gibt es Förderprogramme: Viele Kommunen "
                        + "zahlen einen " + BookRunTest.Script.FUNDING_ANSWER + ".");
    }

    /**
     * The live run of 11.12.2026: the second book run drafted 40 other questions than the first, so the question the
     * follow-up research found sources for was not in the second book. A run of unchanged mission and fence takes
     * the first run's outline and questions with their ids and verdicts, makes no outline call and checks every
     * question for evidence again on the basket as it is now: the question the new source answers is answered.
     */
    @Test
    public void aSecondRunOfTheSameMissionTakesTheOutlineAndQuestionsOfTheFirstAndChecksTheEvidenceAgain()
            throws Exception {
        ResearchProjectContext project = workspace();
        Counting first = new Counting();
        finishedRun(project, first, false);
        assertEquals(1, first.count(OUTLINE_ROLE));
        assertTrue(first.count(CHECK_ROLE) > 0);
        JsonObject before = result(project);
        assertFalse(before.getAsJsonObject("lauf").get("gliederungAusLetztemLauf").getAsBoolean());
        JsonObject outline = before.getAsJsonObject(KeptOutline.KEY);
        assertNotNull("the result keeps the outline for the next run", outline);
        assertEquals(WorkspaceBasket.read(project, "de").getFence().basis(), outline.get("basis").getAsString());
        JsonObject open = line(before, ScriptedBookRun.UNANSWERED);
        assertEquals("NACHRECHERCHE", open.get("stand").getAsString());
        addFundingSource(project);

        Counting second = new Counting();
        Heard heard = finishedRun(project, second, false);

        assertEquals("no outline call", 0, second.count(OUTLINE_ROLE));
        assertEquals("the verdicts against the fence stand", 0, second.count(CHECK_ROLE));
        assertTrue("every question is checked for evidence again", second.count(EVIDENCE_ROLE)
                >= first.count(EVIDENCE_ROLE));
        assertTrue(heard.lines.toString(), heard.lines.contains("Auftrag und Weidezaun sind seit dem letzten "
                + "Buchlauf unverändert: Gliederung und Fragen kommen aus diesem Lauf (7 Fragen in 7 Abschnitten, "
                + "dieselben Nummern). „/start-book-run neu“ entwirft sie neu."));
        assertTrue("a model the host cannot name keeps no verdicts: " + heard.lines, heard.lines.contains(
                "Das Modell der Belegprüfung ist nicht sicher dasselbe wie im letzten Lauf. Die Belegprüfung fragt "
                        + "das Modell nach jedem Text im heutigen Korb neu."));
        assertTrue(heard.lines.toString(), heard.lines.contains("Schritt 3 von 7: Gliederung und Fragen aus dem "
                + "letzten Lauf …"));
        assertTrue(heard.lines.toString(), saidLine(heard, "Schritt 3 von 7 fertig: Gliederung und Fragen aus dem "
                + "letzten Lauf (ohne Modellaufruf, "));
        assertTrue(heard.lines.toString(), saidLine(heard, "Schritt 4 von 7 fertig: Urteile am Weidezaun aus dem "
                + "letzten Lauf, ungeprüfte Fragen neu geprüft (ohne Modellaufruf, "));
        JsonObject after = result(project);
        assertTrue(after.getAsJsonObject("lauf").get("gliederungAusLetztemLauf").getAsBoolean());
        assertEquals("the same outline, ids and verdicts", outline, after.getAsJsonObject(KeptOutline.KEY));
        assertEquals("the same questions under the same ids", questions(before), questions(after));
        JsonObject answered = line(after, ScriptedBookRun.UNANSWERED);
        assertEquals(open.get("id"), answered.get("id"));
        assertEquals("the new source answers it", "BEANTWORTET", answered.get("stand").getAsString());
        assertEquals(1, answered.get("belegtQuellen").getAsInt());
        assertEquals(7, after.getAsJsonObject("fragenAbdeckung").get("BEANTWORTET").getAsInt());
        String report = read(new File(project.getProjectDirectory(), BookRunJob.FOLDER + "/bericht.txt"));
        assertTrue(report, report.contains("Vom Auftrag geführt (Gliederung und Fragen aus Auftrag und Weidezaun, "
                + "übernommen aus dem letzten Lauf mit unverändertem Auftrag und Weidezaun)."));
        String summary = heard.await().getText();
        assertTrue("the summary says so too: " + summary, summary.contains("\n" + BookRunJob.KEPT_SUMMARY
                + "\nModellaufrufe: "));

        // the third run of the same mission takes the outline the second took: still the first one's
        Counting third = new Counting();
        finishedRun(project, third, false);
        assertEquals(0, third.count(OUTLINE_ROLE));
        assertEquals(questions(before), questions(result(project)));
    }

    /**
     * The follow-up research of a run as the session records it ({@code nachrecherche.json}, ended): keyword
     * searches for the given questions of that run, each search accepting the sources the map names for its
     * question (by wording; a question searched twice gets them on its first search).
     */
    private static void recordFollowUp(ResearchProjectContext project, List<OpenQuestions.Question> questions,
                                       Map<String, List<String>> found) throws Exception {
        File dir = project.getProjectDirectory();
        OpenQuestions.Result open = OpenQuestions.read(dir);
        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(questions,
                WorkspaceBasket.read(project, "de").getMission(), ScriptedBookRun.TITLE,
                Collections.<String>emptyList(), com.aresstack.askai.research.domain.scope.TypedBlacklist.empty(),
                Collections.<String>emptyList());
        List<String> entries = new ArrayList<String>();
        Map<String, FollowUpSearches.EntryResult> results = new LinkedHashMap<String, FollowUpSearches.EntryResult>();
        java.util.Set<String> given = new java.util.HashSet<String>();
        for (FollowUpSearches.Search search : plan.getSearches()) {
            String entry = "nachrecherche-1-" + (entries.size() + 1);
            entries.add(entry);
            String text = search.getQuestion().getText();
            List<String> ids = given.add(text) && found.containsKey(text) ? found.get(text)
                    : Collections.<String>emptyList();
            results.put(entry, new FollowUpSearches.EntryResult("DONE", ids, "", ""));
        }
        File file = FollowUpSearches.recordFile(dir);
        Files.write(file.toPath(), FollowUpSearches.record(open, plan, entries, open.getBasis(), null, 1_000L)
                .getBytes(StandardCharsets.UTF_8));
        Files.write(file.toPath(), FollowUpSearches.Recorded.read(file).finished(results, "", 2_000L)
                .getBytes(StandardCharsets.UTF_8));
    }

    private static OpenQuestions.Question open(OpenQuestions.Result open, String text) {
        for (OpenQuestions.Question question : open.getQuestions()) {
            if (question.getText().equals(text)) {
                return question;
            }
        }
        throw new AssertionError("no open question " + text);
    }

    /**
     * The acceptance of the kept outline: the follow-up research searched for the question without evidence and
     * two answered from one source; it found the funding source, a second source for one of the two, nothing that
     * reached the basket for the other (one source not yet split into passages, one the user left out). The run
     * after it keeps the questions, says per searched question what changed (answered now, from several sources
     * now, unchanged) and which of the found sources reached its basket; the follow-up research after it works on
     * the same ids.
     */
    @Test
    public void theRunAfterAFollowUpResearchSaysPerSearchedQuestionWhatChanged() throws Exception {
        ResearchProjectContext project = workspace();
        finishedRun(project, new Counting(), false);
        File dir = project.getProjectDirectory();
        OpenQuestions.Result first = OpenQuestions.read(dir);
        List<OpenQuestions.Question> single = new ArrayList<OpenQuestions.Question>();
        for (OpenQuestions.Question question : first.getQuestions()) {
            if (question.getKind() == OpenQuestions.Kind.EINE_QUELLE) {
                single.add(question);
            }
        }
        assertTrue("the first run answers questions from one source: " + single.size(), single.size() >= 2);
        OpenQuestions.Question funding = open(first, ScriptedBookRun.UNANSWERED);
        OpenQuestions.Question more = single.get(0);
        OpenQuestions.Question same = single.get(1);
        Map<String, List<String>> found = new LinkedHashMap<String, List<String>>();
        found.put(funding.getText(), Arrays.asList("foerderung"));
        found.put(more.getText(), Arrays.asList("zweite-quelle"));
        found.put(same.getText(), Arrays.asList("noch-ohne-passagen", "ausgeschlossen"));
        recordFollowUp(project, Arrays.asList(funding, more, same), found);
        addFundingSource(project);
        String mark = BookRunTest.Script.ANSWERS.get(more.getText()).get(0);
        ScriptedBookRun.addSource(project, "zweite-quelle", "https://verbraucherzentrale.example/regenwasser",
                "Regenwasser nutzen", "Ein zweiter Ratgeber hält fest, dass die Anlage " + mark + " verbunden wird "
                        + "und " + mark + " gilt für jedes Haus.");
        ScriptedBookRun.addSourceWithoutPassages(project, "noch-ohne-passagen", "https://neu.example/regen",
                "Noch nicht zerlegt", "Ein Text, der noch nicht in Passagen zerlegt ist.");

        Counting second = new Counting();
        Heard heard = finishedRun(project, second, false);
        String summary = heard.await().getText();

        assertEquals(0, second.count(OUTLINE_ROLE));
        assertTrue(summary, summary.contains("\nWirkung der Nachrecherche (3 gesuchte Fragen): 1 jetzt beantwortet, "
                + "1 jetzt aus mehreren Quellen, 1 unverändert; Quellen der Nachrecherche bringen bei 2 gesuchten "
                + "Fragen einen neuen direkten Beleg (einen Text, den keine andere Quelle des Korbs trägt).\n"));
        assertFalse("both runs read by the same rule: " + summary, summary.contains("liest anders"));
        // the found sources carry the new evidence; the basket grew, so the check read a little more
        assertTrue(summary, summary.contains("\n- " + funding.getId() + " „" + funding.getText() + "“: vorher ohne "
                + "direkten Beleg, jetzt beantwortet aus 1 Quelle (1 Suche, 1 neue Quelle; neuer direkter Beleg aus 1 "
                + "Quelle der Nachrecherche, aus der Suche zu dieser Frage; gelesen vorher "));
        assertTrue(summary, summary.contains("\n- " + more.getId() + " „" + more.getText() + "“: vorher aus einer "
                + "Quelle, jetzt aus 2 Quellen (1 Suche, 1 neue Quelle; neuer direkter Beleg aus 1 Quelle der "
                + "Nachrecherche"));
        assertTrue(summary, summary.contains("\n- " + same.getId() + " „" + same.getText() + "“: unverändert aus "
                + "einer Quelle (1 Suche, 2 neue Quellen; kein neuer direkter Beleg aus der Nachrecherche"));
        assertTrue(summary, summary.contains("\nÜbrige Fragen: 0 von 4 haben ihren Stand geändert, keine die Zahl "
                + "ihrer Quellen.\n"));
        assertTrue(summary, summary.contains("\nQuellen der Nachrecherche: 2 im Korb dieses Laufs, 1 noch ohne "
                + "Passagen (fehlt in diesem Lauf; sie wird im Hintergrund zerlegt), 1 nicht im Korb (ausgeschlossen "
                + "oder nicht freigegeben).\n"));
        assertTrue("the block stands before the offer of the next follow-up research: " + summary,
                summary.indexOf("Wirkung der Nachrecherche") < summary.indexOf("\nNachrecherche: "));
        // still from one source: the ones searched in vain or not searched, and the funding question, answered now
        assertTrue(summary, summary.contains("\nNachrecherche: " + single.size() + " Fragen aus nur einer Quelle. "));

        JsonObject after = result(project);
        JsonObject effect = after.getAsJsonObject(FollowUpEffect.KEY);
        assertNotNull(effect);
        assertEquals(1, effect.getAsJsonObject("aenderungen").get("BEANTWORTET").getAsInt());
        assertEquals(1, effect.getAsJsonObject("aenderungen").get("MEHR_QUELLEN").getAsInt());
        assertEquals(1, effect.getAsJsonObject("aenderungen").get("UNVERAENDERT").getAsInt());
        JsonObject answered = effect.getAsJsonArray("fragen").get(0).getAsJsonObject();
        assertEquals(1, answered.get("direktAusNachrecherche").getAsInt());
        assertTrue(answered.getAsJsonObject("jetzt").get("gelesenePassagen").getAsInt()
                > answered.getAsJsonObject("vorher").get("gelesenePassagen").getAsInt());
        assertEquals(funding.getId(), answered.get("id").getAsString());
        assertEquals(funding.getId(), answered.get("idVorher").getAsString());
        assertEquals("NACHRECHERCHE", answered.getAsJsonObject("vorher").get("stand").getAsString());
        assertEquals("BEANTWORTET", answered.getAsJsonObject("jetzt").get("stand").getAsString());
        assertEquals(2, effect.getAsJsonObject("quellen").get("imKorb").getAsInt());
        String report = read(new File(dir, BookRunJob.FOLDER + "/bericht.txt"));
        assertTrue(report, report.contains("\nWirkung der Nachrecherche (3 gesuchte Fragen): "));

        // the gap line and the next follow-up research work on the kept ids: the questions still from one source
        OpenQuestions.Result next = OpenQuestions.read(dir);
        java.util.Set<String> left = new java.util.TreeSet<String>();
        for (OpenQuestions.Question question : single) {
            if (question != more) {
                left.add(question.getId() + " " + question.getText());
            }
        }
        left.add(funding.getId() + " " + funding.getText());
        java.util.Set<String> nextIds = new java.util.TreeSet<String>();
        for (OpenQuestions.Question question : next.getQuestions()) {
            assertEquals(OpenQuestions.Kind.EINE_QUELLE, question.getKind());
            nextIds.add(question.getId() + " " + question.getText());
        }
        assertEquals("the same questions under the same ids", left, nextIds);

        // the record belongs to the result it was planned for: the run after this one has nothing to compare
        Heard third = finishedRun(project, new Counting(), false);
        assertFalse(third.await().getText(), third.await().getText().contains("Wirkung der Nachrecherche"));
        assertNull(result(project).get(FollowUpEffect.KEY));
    }

    /**
     * The first run read by an older rule (two calls per question, no rounds: the version before the rounds of the
     * evidence check) and less per question; the second reads in rounds. Its summary says once that it reads
     * otherwise, so a change may come from reading deeper, and per question how much each run read and whether the
     * follow-up's sources carry the new evidence.
     */
    @Test
    public void aSecondRunThatReadsDeeperThanTheFirstSaysSoAndTellsTheFollowUpsShareApart() throws Exception {
        ResearchProjectContext project = workspace();
        finishedRun(project, new Counting(), false);
        File dir = project.getProjectDirectory();
        File file = new File(dir, BookRunJob.FOLDER + "/ergebnis.json");
        JsonObject stored = result(project);
        stored.getAsJsonObject("lauf").remove("belegRegel");
        // a result of a version before package D does not say whether it set passages without a statement aside;
        // this basket has none, so the run that sets them aside reads the same passages (review of PR #297)
        stored.getAsJsonObject("lauf").remove("ohneAussageAuslassen");
        assertEquals(0, stored.getAsJsonObject("korb").get("passagenOhneAussage").getAsInt());
        stored.getAsJsonObject("korb").remove("passagenOhneAussage");
        for (com.google.gson.JsonElement line : stored.getAsJsonArray("fragen")) {
            line.getAsJsonObject().addProperty("gelesenePassagen", 5);
        }
        Files.write(file.toPath(), stored.toString().getBytes(StandardCharsets.UTF_8));
        OpenQuestions.Question funding = open(OpenQuestions.read(dir), ScriptedBookRun.UNANSWERED);
        Map<String, List<String>> found = new LinkedHashMap<String, List<String>>();
        found.put(funding.getText(), Arrays.asList("foerderung"));
        recordFollowUp(project, Collections.singletonList(funding), found);
        addFundingSource(project);

        Counting second = new Counting();
        String summary = finishedRun(project, second, false).await().getText();
        assertEquals("the outline is kept all the same", 0, second.count(OUTLINE_ROLE));
        assertTrue(summary, summary.contains("\nWirkung der Nachrecherche (1 gesuchte Frage): 1 jetzt beantwortet; "
                + "Quellen der Nachrecherche bringen bei 1 gesuchten Frage einen neuen direkten Beleg (einen Text, den "
                + "keine andere Quelle des Korbs trägt). Dieser Lauf liest anders als der letzte (bis zu 6 "
                + "Aufrufe je Frage statt 2 ohne weitere Runden): ein Teil der Änderungen kann vom anderen Lesen "
                + "kommen, nicht von der Nachrecherche.\n"));
        assertTrue(summary, summary.contains("\n- " + funding.getId() + " „" + funding.getText() + "“: vorher ohne "
                + "direkten Beleg, jetzt beantwortet aus 1 Quelle (1 Suche, 1 neue Quelle; neuer direkter Beleg aus 1 "
                + "Quelle der Nachrecherche, aus der Suche zu dieser Frage; gelesen vorher 5, jetzt "));
        assertTrue("nothing else changed, so no causes are listed: " + summary, summary.contains(
                "\nÜbrige Fragen: 0 von 6 haben ihren Stand geändert, keine die Zahl ihrer Quellen.\n"));
        JsonObject effect = result(project).getAsJsonObject(FollowUpEffect.KEY);
        assertEquals("bis zu 6 Aufrufe je Frage statt 2 ohne weitere Runden",
                effect.getAsJsonArray("liestAnders").get(0).getAsString());
        assertEquals("no passage set aside, no other reading by it: " + effect, 1,
                effect.getAsJsonArray("liestAnders").size());
    }

    /**
     * The effect of the follow-up research describes the run, wherever its files land: a run without a book and a
     * run whose folder cannot be written say it too; only the offer of the next follow-up research waits for a run
     * whose files are in the book run folder (the follow-up research reads that folder only).
     */
    @Test
    public void theEffectOfTheFollowUpResearchIsSaidByARunWithoutBookAndByOneInTheFolderBeside() throws Exception {
        ResearchProjectContext project = workspace();
        finishedRun(project, new Counting(), false);
        File dir = project.getProjectDirectory();
        OpenQuestions.Question funding = open(OpenQuestions.read(dir), ScriptedBookRun.UNANSWERED);
        Map<String, List<String>> found = new LinkedHashMap<String, List<String>>();
        found.put(funding.getText(), Arrays.asList("foerderung"));
        recordFollowUp(project, Collections.singletonList(funding), found);
        addFundingSource(project);
        BookRunJob job = new BookRunJob(null, null);

        // the evidence check gives no verdict: no section, no book, the reports beside
        BookRunTest.Faulty timeouts = new BookRunTest.Faulty((script, messages, schema) -> messages.get(0)
                .getContent().startsWith("Du prüfst für ein Sachbuch, welche Passagen")
                ? MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "Read timed out") : null);
        Heard none = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(timeouts), none));
        BookRunJob.Outcome outcome = none.await();
        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertTrue(outcome.getText(), outcome.getText().contains("\nWirkung der Nachrecherche (1 gesuchte Frage): "));
        assertTrue(outcome.getText(), outcome.getText().contains("\n- " + funding.getId() + " „"));
        assertTrue("the block stands before where the reports are: " + outcome.getText(), outcome.getText()
                .indexOf("Wirkung der Nachrecherche") < outcome.getText().indexOf("\nBerichte dieses Laufs in "));
        assertFalse(outcome.getText(), outcome.getText().contains("\nNachrecherche: "));

        // the book run folder cannot be written whole: the result goes beside, and says the effect once
        File locked = new File(dir, BookRunJob.FOLDER + "/fragen.md");
        assertTrue(locked.delete() && locked.mkdir());
        Files.write(new File(locked, "x").toPath(), new byte[]{1});
        Heard beside = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), beside));
        outcome = beside.await();
        String text = outcome.getText();
        assertEquals(text, BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        assertTrue(text, text.contains("Das vollständige Ergebnis dieses Laufs liegt deshalb in "));
        assertTrue(text, text.contains("\nWirkung der Nachrecherche (1 gesuchte Frage): "));
        assertEquals("said once", text.indexOf("Wirkung der Nachrecherche"),
                text.lastIndexOf("Wirkung der Nachrecherche"));
        assertFalse(text, text.contains("\nNachrecherche: "));
    }

    /** Only a question the earlier run could not check against the fence is checked again; the others keep theirs. */
    @Test
    public void aQuestionTheEarlierRunCouldNotCheckIsCheckedAgainTheOthersKeepTheirVerdict() throws Exception {
        ResearchProjectContext project = workspace();
        finishedRun(project, new Counting(), false);
        File file = new File(project.getProjectDirectory(), BookRunJob.FOLDER + "/ergebnis.json");
        JsonObject stored = result(project);
        JsonObject question = stored.getAsJsonObject(KeptOutline.KEY).getAsJsonArray("kapitel").get(1)
                .getAsJsonObject().getAsJsonArray("abschnitte").get(0).getAsJsonObject().getAsJsonArray("fragen")
                .get(0).getAsJsonObject();
        assertEquals("INNEN", question.get("weidezaun").getAsString());
        question.addProperty("weidezaun", "UNGEPRUEFT");
        question.addProperty("grund", "Das Modell fiel aus.");
        Files.write(file.toPath(), stored.toString().getBytes(StandardCharsets.UTF_8));

        Counting second = new Counting();
        finishedRun(project, second, false);

        assertEquals(0, second.count(OUTLINE_ROLE));
        assertEquals("one call for the one question", 1, second.count(CHECK_ROLE));
        JsonObject checked = result(project).getAsJsonObject(KeptOutline.KEY).getAsJsonArray("kapitel").get(1)
                .getAsJsonObject().getAsJsonArray("abschnitte").get(0).getAsJsonObject().getAsJsonArray("fragen")
                .get(0).getAsJsonObject();
        assertEquals(question.get("id"), checked.get("id"));
        assertEquals("INNEN", checked.get("weidezaun").getAsString());
        assertEquals("BEANTWORTET", line(result(project), checked.get("frage").getAsString()).get("stand")
                .getAsString());
    }

    /**
     * A changed mission, length or model drafts outline and questions anew and says why; so does the user's wish
     * ({@code /start-book-run neu}); the run after that takes the new outline again.
     */
    @Test
    public void aChangedMissionLengthOrModelOrTheWishOfTheUserDraftsTheOutlineAnew() throws Exception {
        ResearchProjectContext project = workspace();
        finishedRun(project, new Counting(), false);

        ResearchScopeDraft scope = project.getScopeDraftStore().load().draftOrEmpty();
        project.getScopeDraftStore().save(scope.toBuilder().mission(scope.getMission()
                + " Ein Kapitel nennt die Förderprogramme.").build());
        Counting changed = new Counting();
        Heard heard = finishedRun(project, changed, false);
        assertEquals(1, changed.count(OUTLINE_ROLE));
        assertTrue(heard.lines.toString(), heard.lines.contains("Auftrag oder Weidezaun haben sich seit dem letzten "
                + "Buchlauf geändert. Gliederung und Fragen werden neu aus dem Auftrag entworfen."));
        assertTrue(heard.lines.toString(), heard.lines.contains("Schritt 3 von 7: Gliederung und Fragen aus dem "
                + "Auftrag …"));
        assertFalse(result(project).getAsJsonObject("lauf").get("gliederungAusLetztemLauf").getAsBoolean());

        Counting wish = new Counting();
        Heard fresh = finishedRun(project, wish, true);
        assertEquals(1, wish.count(OUTLINE_ROLE));
        assertTrue(fresh.lines.toString(), fresh.lines.contains("Gliederung und Fragen werden auf Wunsch neu aus dem "
                + "Auftrag entworfen."));
        assertFalse(fresh.lines.toString(), saidLine(fresh, "Auftrag und Weidezaun sind seit dem letzten Buchlauf"));

        Counting same = new Counting();
        finishedRun(project, same, false);
        assertEquals("the run after the wish takes the outline the wish drafted", 0, same.count(OUTLINE_ROLE));

        scope = project.getScopeDraftStore().load().draftOrEmpty();
        project.getScopeDraftStore().save(scope.toBuilder().deliverable(new ResearchDeliverable(12, 16,
                ResearchDeliverable.LengthUnit.PAGES, SynthesisPolicy.defaults())).build());
        Counting longer = new Counting();
        Heard length = finishedRun(project, longer, false);
        assertEquals(1, longer.count(OUTLINE_ROLE));
        assertTrue(length.lines.toString(), length.lines.contains("Der Umfang des Buchs hat sich seit dem letzten "
                + "Buchlauf geändert. Gliederung und Fragen werden neu aus dem Auftrag entworfen."));

        // another model for outline and questions: its own outline, not the old model's
        Counting other = new Counting("anderes-modell");
        Heard model = finishedRun(project, other, false);
        assertEquals(1, other.count(OUTLINE_ROLE));
        assertTrue(model.lines.toString(), model.lines.contains("Das Modell für Gliederung und Fragen hat sich seit "
                + "dem letzten Buchlauf geändert. Gliederung und Fragen werden neu aus dem Auftrag entworfen."));
        assertEquals("anderes-modell", result(project).getAsJsonObject(KeptOutline.KEY).get("modell")
                .getAsString());
        Counting again = new Counting("anderes-modell");
        finishedRun(project, again, false);
        assertEquals(0, again.count(OUTLINE_ROLE));
    }

    /**
     * In the app the research chat is named after its slot ({@code "slot …"}), the same in every run: another model
     * bound to the slot shows only in the identity of the binding, and drafts anew. The outline of a version that
     * stored no identity is still taken by the next run (a live round may change builds between its runs).
     */
    @Test
    public void anotherModelBoundToTheSlotDraftsAnewAndAnOutlineWithoutTheIdentityIsKept() throws Exception {
        ResearchProjectContext project = workspace();
        Counting first = new Counting("slot research.evidence");
        finishedRun(project, bound(first, "m-0a1b2c"), false);
        assertEquals(1, first.count(OUTLINE_ROLE));
        assertEquals("m-0a1b2c", result(project).getAsJsonObject(KeptOutline.KEY).get("modellKennung")
                .getAsString());

        Counting same = new Counting("slot research.evidence");
        finishedRun(project, bound(same, "m-0a1b2c"), false);
        assertEquals("the same model in the slot keeps the outline", 0, same.count(OUTLINE_ROLE));

        Counting other = new Counting("slot research.evidence");
        Heard heard = finishedRun(project, bound(other, "m-9f8e7d"), false);
        assertEquals("another model in the slot under the same name drafts anew", 1, other.count(OUTLINE_ROLE));
        assertTrue(heard.lines.toString(), heard.lines.contains("Das Modell für Gliederung und Fragen hat sich seit "
                + "dem letzten Buchlauf geändert. Gliederung und Fragen werden neu aus dem Auftrag entworfen."));
        assertEquals("m-9f8e7d", result(project).getAsJsonObject(KeptOutline.KEY).get("modellKennung")
                .getAsString());

        // the result of the version before the identity: its outline is taken, the next result stores the identity
        File file = new File(project.getProjectDirectory(), BookRunJob.FOLDER + "/ergebnis.json");
        JsonObject stored = result(project);
        stored.getAsJsonObject(KeptOutline.KEY).remove("modellKennung");
        Files.write(file.toPath(), stored.toString().getBytes(StandardCharsets.UTF_8));
        Counting older = new Counting("slot research.evidence");
        Heard kept = finishedRun(project, bound(older, "m-0a1b2c"), false);
        assertEquals(0, older.count(OUTLINE_ROLE));
        assertTrue(kept.lines.toString(), saidLine(kept, "Auftrag und Weidezaun sind seit dem letzten Buchlauf "
                + "unverändert"));
        assertEquals("m-0a1b2c", result(project).getAsJsonObject(KeptOutline.KEY).get("modellKennung")
                .getAsString());
    }

    /**
     * Round 4 of 11.12.2026: the second book kept the outline, but its check judged every text again, and a question
     * answered from 3 sources lost its answer and its section. A run that takes the outline takes the check's
     * verdicts of the same model too: the model is asked only for texts without one, so a run on the same basket asks
     * nothing and loses nothing, and after a follow-up research only the new source's texts are asked.
     */
    @Test
    public void aRunThatTakesTheOutlineTakesTheVerdictsOfTheSameModelAndAsksOnlyNewTexts() throws Exception {
        ResearchProjectContext project = workspace();
        Counting first = new Counting("slot research.evidence");
        finishedRun(project, bound(first, "m-0a1b2c"), false);
        assertTrue(first.count(EVIDENCE_ROLE) > 0);
        File folder = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        File file = new File(folder, KeptVerdicts.FILE);
        assertTrue("the verdicts are kept beside the result", file.isFile());
        JsonObject before = result(project);
        assertEquals("the result names the file it belongs to", KeptVerdicts.sha256(read(file)),
                before.getAsJsonObject("lauf").get(KeptVerdicts.CHECKSUM_KEY).getAsString());
        JsonObject stored = JsonParser.parseString(read(file)).getAsJsonObject();
        assertEquals("m-0a1b2c", stored.get("modellKennung").getAsString());
        assertEquals(7, stored.getAsJsonArray("fragen").size());
        assertEquals(0, before.getAsJsonObject("lauf").get("urteileAusLetztemLauf").getAsInt());

        // the same basket, the same model: nothing is asked, nothing is lost
        Counting same = new Counting("slot research.evidence");
        Heard heard = finishedRun(project, bound(same, "m-0a1b2c"), false);
        assertEquals("no text without a verdict: no evidence call", 0, same.count(EVIDENCE_ROLE));
        JsonObject after = result(project);
        int kept = after.getAsJsonObject("lauf").get("urteileAusLetztemLauf").getAsInt();
        assertTrue(kept > 0);
        assertTrue(heard.lines.toString(), heard.lines.contains(BookRunJob.keptVerdictsLine(kept)));
        assertTrue(BookRunJob.keptVerdictsLine(1).startsWith("Zum letzten Lauf liegt 1 Urteil der Belegprüfung vor"));
        assertTrue(BookRunJob.keptVerdictsLine(2).startsWith("Zum letzten Lauf liegen 2 Urteile der Belegprüfung vor"));
        assertEquals(kept, after.getAsJsonObject("lesung").get("urteileAusLetztemLauf").getAsInt());
        assertEquals(0, after.getAsJsonObject("lesung").get("neuGeleseneTexte").getAsInt());
        assertEquals("every question keeps its state", states(before), states(after));
        String summary = heard.await().getText();
        assertTrue(summary, summary.contains("\nBelegprüfung: " + kept + " Urteile aus dem letzten Lauf übernommen, "
                + "0 Texte neu gelesen.\n"));
        String report = read(new File(folder, "bericht.txt"));
        assertTrue(report, report.contains("- Urteile aus dem letzten Lauf übernommen (Texte, die noch unter den "
                + "Passagen ihrer Frage stehen; das Modell wurde nach ihnen nicht gefragt): " + kept
                + "; neu gelesene Texte: 0.\n"));
        assertEquals("the record goes on with the verdicts", stored.getAsJsonArray("fragen"),
                JsonParser.parseString(read(file)).getAsJsonObject().getAsJsonArray("fragen"));

        // a follow-up research found a source: only its texts are asked, and the open question is answered
        addFundingSource(project);
        Counting after2 = new Counting("slot research.evidence");
        finishedRun(project, bound(after2, "m-0a1b2c"), false);
        assertTrue("the new texts are asked", after2.count(EVIDENCE_ROLE) > 0);
        JsonObject third = result(project);
        assertEquals("BEANTWORTET", line(third, ScriptedBookRun.UNANSWERED).get("stand").getAsString());
        assertEquals("the verdicts of the old texts stand", kept, third.getAsJsonObject("lesung")
                .get("urteileAusLetztemLauf").getAsInt());
        int fresh = third.getAsJsonObject("lesung").get("neuGeleseneTexte").getAsInt();
        assertTrue("only the new source's one passage is read, at most once per question: " + fresh,
                fresh >= 1 && fresh <= 7);

        // verdicts that do not belong to the result are never taken
        Files.write(file.toPath(), read(file).replace("BELEGT", "KEIN").getBytes(StandardCharsets.UTF_8));
        Counting tampered = new Counting("slot research.evidence");
        Heard told = finishedRun(project, bound(tampered, "m-0a1b2c"), false);
        assertTrue(told.lines.toString(), told.lines.contains(BookRunJob.NO_VERDICTS + BookRunJob.VERDICTS_ANEW));
        assertTrue("every text asked again", tampered.count(EVIDENCE_ROLE) >= first.count(EVIDENCE_ROLE));
        assertEquals(0, result(project).getAsJsonObject("lauf").get("urteileAusLetztemLauf").getAsInt());

        // a run drafted anew takes no verdicts and keeps its own
        Counting drafting = new Counting("slot research.evidence");
        Heard anew = finishedRun(project, bound(drafting, "m-0a1b2c"), true);
        assertFalse(anew.lines.toString(), saidLine(anew, "Zum letzten Lauf lie"));
        assertEquals(0, result(project).getAsJsonObject("lauf").get("urteileAusLetztemLauf").getAsInt());
        assertTrue(drafting.count(EVIDENCE_ROLE) > 0);
    }

    /**
     * The closing run of 12.12.2026: after a follow-up research the second book's source profile placed a whole source
     * outside the fence that the first book's profile had placed inside (same mission, same fence), so 25 verdicts of
     * the first book, 4 of them direct evidence, were no longer among the candidates, and three questions lost a
     * source. A kept verdict of direct evidence stays evidence of its question as long as its passage is in the
     * basket: the passage stays inside the fence, the verdict is taken, no question gets thinner and the book cites
     * nothing outside the fence. A run that drafts anew takes no verdicts and follows the profile.
     */
    @Test
    public void aKeptVerdictOfDirectEvidenceHoldsItsPassageInsideTheFenceWhenTheProfileTurns() throws Exception {
        ResearchProjectContext project = workspace();
        finishedRun(project, bound(new Counting("slot research.evidence"), "m-0a1b2c"), false);
        JsonObject before = result(project);
        File folder = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        JsonObject stored = JsonParser.parseString(read(new File(folder, KeptVerdicts.FILE))).getAsJsonObject();
        // the source with the most texts of direct evidence, and the questions it answers
        Map<String, Set<String>> directTexts = new LinkedHashMap<String, Set<String>>();
        Map<String, Set<String>> answered = new LinkedHashMap<String, Set<String>>();
        Map<String, String> urlOf = new LinkedHashMap<String, String>();
        for (com.google.gson.JsonElement question : stored.getAsJsonArray("fragen")) {
            for (com.google.gson.JsonElement given : question.getAsJsonObject().getAsJsonArray("urteile")) {
                JsonObject verdict = given.getAsJsonObject();
                if (verdict.get("urteil").getAsString().equals("BELEGT")) {
                    String source = verdict.get("quelleId").getAsString();
                    urlOf.put(source, verdict.get("quelleUrl").getAsString());
                    directTexts.computeIfAbsent(source, k -> new HashSet<String>())
                            .add(verdict.get("textSchluessel").getAsString());
                    answered.computeIfAbsent(source, k -> new HashSet<String>())
                            .add(question.getAsJsonObject().get("id").getAsString());
                }
            }
        }
        String source = null;
        for (String candidate : directTexts.keySet()) {
            if (source == null || directTexts.get(candidate).size() > directTexts.get(source).size()) {
                source = candidate;
            }
        }
        assertNotNull("the first run found direct evidence", source);
        String host = java.net.URI.create(urlOf.get(source)).getHost();

        // the second run's profile places that source outside the fence: its texts of direct evidence stay inside.
        // A run that takes the profiles of the last run keeps the source inside; without them (a result of an older
        // version) the profile is drawn anew and the hold is the safety net
        Files.delete(new File(folder, KeptProfiles.FILE).toPath());
        Counting counted = new Counting("slot research.evidence");
        Heard heard = finishedRun(project, new BookRunJob.Models(new Rerated(counted, host), new Rerated(counted,
                host), new Rerated(counted, host), ScriptedBookRun.vectors(), 1, 0, "m-0a1b2c"), false);
        JsonObject after = result(project);
        assertEquals("every text has its verdict: no evidence call", 0, counted.count(EVIDENCE_ROLE));
        int held = after.getAsJsonObject("korb").get("passagenImWeidezaunGehalten").getAsInt();
        int heldTexts = 0;
        for (Map.Entry<String, Set<String>> texts : directTexts.entrySet()) {
            heldTexts += host.equals(java.net.URI.create(urlOf.get(texts.getKey())).getHost())
                    ? texts.getValue().size() : 0;
        }
        assertEquals("every text of direct evidence of the turned host, each in its own passage", heldTexts, held);
        assertEquals(3, held);
        assertEquals("the host's one passage without direct evidence is set aside",
                before.getAsJsonObject("korb").get("passagenAusserhalbWeidezaun").getAsInt() + 1,
                after.getAsJsonObject("korb").get("passagenAusserhalbWeidezaun").getAsInt());
        assertEquals(0, before.getAsJsonObject("korb").get("passagenImWeidezaunGehalten").getAsInt());
        assertEquals("no question has fewer sources or another state", sources(before), sources(after));
        assertEquals(states(before), states(after));
        assertTrue(after.getAsJsonObject("lesung").get("urteileAusLetztemLauf").getAsInt() > 0);
        assertEquals(0, after.getAsJsonObject("lesung").get("neuGeleseneTexte").getAsInt());
        assertEquals("nothing cited outside the fence", 0, after.getAsJsonObject("buch")
                .get("zitiertAusserhalbWeidezaun").getAsInt());
        String summary = heard.await().getText();
        assertTrue(summary, summary.contains("\n" + BookRunJob.heldInsideSummary(held) + "\n"));
        assertEquals("Im Weidezaun gehalten: 1 Passage mit direktem Beleg aus dem letzten Lauf, die die "
                + "Quellenbewertung dieses Laufs außerhalb sieht.", BookRunJob.heldInsideSummary(1));
        String report = read(new File(folder, "bericht.txt"));
        assertTrue(report, report.contains("\nIm Weidezaun gehalten\n- 3 Passagen liegen nach der Quellenbewertung "
                + "dieses Laufs außerhalb des Weidezauns und blieben doch darin: Die Belegprüfung des letzten Laufs "
                + "fand in ihren Texten einen direkten Beleg zu einer Frage dieses Laufs, und ein direkter Beleg bleibt "
                + "Beleg seiner Frage, solange seine Passage im Korb liegt:\n- Regenwasser im Haus nutzen: 3 Passagen "
                + "(Quelle außerhalb des Weidezauns: Wasser)\n\n"));

        // a run that drafts anew takes no verdicts: the profile sets the source aside and its questions lose it
        Heard anew = finishedRun(project, new BookRunJob.Models(new Rerated(new Counting("slot research.evidence"),
                host), new Rerated(new Counting(), host), new Rerated(new Counting(), host),
                ScriptedBookRun.vectors(), 1, 0, "m-0a1b2c"), true);
        assertFalse(anew.await().getText().contains("Im Weidezaun gehalten"));
        assertFalse(read(new File(folder, "bericht.txt")).contains("Im Weidezaun gehalten"));
        JsonObject drafted = result(project);
        assertEquals(0, drafted.getAsJsonObject("korb").get("passagenImWeidezaunGehalten").getAsInt());
        int thinner = 0;
        for (Map.Entry<String, Integer> question : sources(before).entrySet()) {
            Integer now = sources(drafted).get(question.getKey());
            thinner += now != null && now < question.getValue() ? 1 : 0;
        }
        assertTrue("without the kept verdicts the source is lost to its questions", thinner > 0);
    }

    /**
     * A passage stays inside only for a question this run pursues: when the questions of the turned host's direct
     * evidence were left unchecked by the last run and this run's check places them outside the fence, their passages
     * go back among those set aside and the report names none held.
     */
    @Test
    public void aHeldPassageGoesBackOutsideWhenThisRunsCheckPlacesItsQuestionsOutside() throws Exception {
        ResearchProjectContext project = workspace();
        finishedRun(project, bound(new Counting("slot research.evidence"), "m-0a1b2c"), false);
        JsonObject before = result(project);
        File folder = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        JsonObject stored = JsonParser.parseString(read(new File(folder, KeptVerdicts.FILE))).getAsJsonObject();
        Map<String, Integer> texts = new LinkedHashMap<String, Integer>();
        Map<String, Set<String>> answered = new LinkedHashMap<String, Set<String>>();
        for (com.google.gson.JsonElement question : stored.getAsJsonArray("fragen")) {
            for (com.google.gson.JsonElement given : question.getAsJsonObject().getAsJsonArray("urteile")) {
                JsonObject verdict = given.getAsJsonObject();
                if (verdict.get("urteil").getAsString().equals("BELEGT")) {
                    String host = java.net.URI.create(verdict.get("quelleUrl").getAsString()).getHost();
                    texts.merge(host, 1, Integer::sum);
                    answered.computeIfAbsent(host, k -> new HashSet<String>())
                            .add(question.getAsJsonObject().get("id").getAsString());
                }
            }
        }
        String host = null;
        for (String candidate : texts.keySet()) {
            if (host == null || texts.get(candidate) > texts.get(host)) {
                host = candidate;
            }
        }
        assertNotNull("the first run found direct evidence", host);
        // the last run could not check the questions the host answers
        File file = new File(folder, KeptOutline.FILE);
        JsonObject result = JsonParser.parseString(read(file)).getAsJsonObject();
        assertEquals(answered.get(host).size(), unchecked(result, answered.get(host)));
        Files.write(file.toPath(), result.toString().getBytes(StandardCharsets.UTF_8));
        Files.delete(new File(folder, KeptProfiles.FILE).toPath()); // the profile is drawn anew and turns

        Counting counted = new Counting("slot research.evidence");
        MainModelChat model = new Outside(new Rerated(counted, host));
        finishedRun(project, new BookRunJob.Models(model, model, model, ScriptedBookRun.vectors(), 1, 0,
                "m-0a1b2c"), false);
        JsonObject after = result(project);
        assertEquals("no question of the held passages is pursued: none stays held", 0,
                after.getAsJsonObject("korb").get("passagenImWeidezaunGehalten").getAsInt());
        assertTrue("the host's passages are set aside: " + after.getAsJsonObject("korb"),
                after.getAsJsonObject("korb").get("passagenAusserhalbWeidezaun").getAsInt()
                        >= before.getAsJsonObject("korb").get("passagenAusserhalbWeidezaun").getAsInt() + 4);
        for (String id : answered.get(host)) {
            assertEquals(id, "AUSSERHALB", states(after).get(id));
        }
        assertEquals("nothing cited outside the fence", 0, after.getAsJsonObject("buch")
                .get("zitiertAusserhalbWeidezaun").getAsInt());
        assertFalse(read(new File(folder, "bericht.txt")).contains("Im Weidezaun gehalten"));
    }

    /** Marks the questions of a result's kept outline as unchecked; returns how many it marked. */
    private static int unchecked(com.google.gson.JsonElement element, Set<String> ids) {
        int marked = 0;
        if (element.isJsonArray()) {
            for (com.google.gson.JsonElement child : element.getAsJsonArray()) {
                marked += unchecked(child, ids);
            }
        } else if (element.isJsonObject()) {
            JsonObject object = element.getAsJsonObject();
            if (object.has("weidezaun") && object.has("id") && ids.contains(object.get("id").getAsString())) {
                object.addProperty("weidezaun", "UNGEPRUEFT");
                return 1;
            }
            for (Map.Entry<String, com.google.gson.JsonElement> child : object.entrySet()) {
                marked += unchecked(child.getValue(), ids);
            }
        }
        return marked;
    }

    /** The scripted model whose check of questions against mission and fence places every question outside. */
    private static final class Outside implements MainModelChat {
        private final MainModelChat model;

        Outside(MainModelChat model) {
            this.model = model;
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return model.complete(messages, temperature, maxOutputTokens);
        }

        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            MainModelChatResult answer = model.completeJson(messages, temperature, maxOutputTokens, schemaJson);
            if (!messages.get(0).getContent().startsWith("Du prüfst Fragen eines Sachbuchs") || !answer.isOk()) {
                return answer;
            }
            JsonObject checked = JsonParser.parseString(answer.getText()).getAsJsonObject();
            for (com.google.gson.JsonElement verdict : checked.getAsJsonArray("urteile")) {
                verdict.getAsJsonObject().addProperty("urteil", "AUSSEN");
                verdict.getAsJsonObject().addProperty("grund", "Außerhalb des Weidezauns.");
            }
            return MainModelChatResult.ok(checked.toString());
        }

        public String modelName() {
            return model.modelName();
        }
    }

    /**
     * A run that takes the last run's outline takes its source profiles: a source whose request is unchanged keeps its
     * profile and its side of the fence, so a model that would now place a source outside does not move it; only a
     * new source is profiled. A record the result does not name, and a run drafted anew, profile every source.
     */
    @Test
    public void aRunThatTakesTheOutlineTakesTheProfilesOfUnchangedSourcesAndProfilesOnlyNewOnes() throws Exception {
        ResearchProjectContext project = workspace();
        Counting first = new Counting("slot research.evidence");
        finishedRun(project, bound(first, "m-0a1b2c"), false);
        int sources = first.count(PROFILE_ROLE);
        assertTrue(sources > 1);
        JsonObject before = result(project);
        assertEquals(0, before.getAsJsonObject("lauf").get("steckbriefeAusLetztemLauf").getAsInt());
        assertEquals(sources, before.getAsJsonObject("lauf").get("steckbriefeNeu").getAsInt());
        assertEquals(0, before.getAsJsonObject("lauf").get("steckbriefeOhneErgebnis").getAsInt());
        File folder = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        KeptProfiles stored = KeptProfiles.read(folder, KeptProfiles.checksumOf(folder));
        assertNotNull("the result names its profiles", stored);
        assertEquals(sources, stored.size());
        assertEquals("m-0a1b2c", stored.getBoundModel());
        String host = hostOfMostDirectEvidence(folder);

        // the same basket and model: no profile is asked, and a model that would turn a host turns nothing
        Counting same = new Counting("slot research.evidence");
        Heard heard = finishedRun(project, new BookRunJob.Models(new Rerated(same, host), new Rerated(same, host),
                new Rerated(same, host), ScriptedBookRun.vectors(), 1, 0, "m-0a1b2c"), false);
        assertEquals("every profile taken", 0, same.count(PROFILE_ROLE));
        JsonObject after = result(project);
        assertEquals(sources, after.getAsJsonObject("lauf").get("steckbriefeAusLetztemLauf").getAsInt());
        assertEquals(0, after.getAsJsonObject("lauf").get("steckbriefeNeu").getAsInt());
        assertEquals("nothing held: nothing turned", 0, after.getAsJsonObject("korb")
                .get("passagenImWeidezaunGehalten").getAsInt());
        assertEquals(before.getAsJsonObject("korb").get("passagenAusserhalbWeidezaun"),
                after.getAsJsonObject("korb").get("passagenAusserhalbWeidezaun"));
        assertEquals(sources(before), sources(after));
        assertEquals(states(before), states(after));
        assertTrue(heard.lines.toString(), heard.lines.contains(BookRunJob.keptProfilesLine(sources)));
        assertTrue(BookRunJob.keptProfilesLine(1).startsWith("Zum letzten Lauf liegt 1 Quellensteckbrief vor"));
        assertTrue(BookRunJob.keptProfilesLine(2).startsWith("Zum letzten Lauf liegen 2 Quellensteckbriefe vor"));
        assertTrue(BookRunJob.keptProfilesLine(2).endsWith("(dasselbe Modell, dieselben Vorgaben): Eine Quelle, die "
                + "dort einen Steckbrief hat und deren Adresse, Titel, Textanfang und Überschriften unverändert sind, "
                + "behält ihn und damit ihren Platz am Weidezaun; alle anderen Quellen bewertet das Modell neu."));
        String summary = heard.await().getText();
        assertTrue(summary, summary.contains("\n" + BookRunJob.keptProfilesSummary(sources, 0, 0) + "\n"));
        assertEquals("Quellensteckbriefe: 7 aus dem letzten Lauf übernommen, 1 neu erstellt.",
                BookRunJob.keptProfilesSummary(7, 1, 0));
        assertEquals("Quellensteckbriefe: 7 aus dem letzten Lauf übernommen, 1 neu erstellt, 2 ohne Ergebnis.",
                BookRunJob.keptProfilesSummary(7, 1, 2));
        assertTrue(read(new File(folder, "bericht.txt")).contains("\n" + BookRunJob.keptProfilesSummary(sources, 0, 0)
                + " Übernommen wird ein mit dem letzten Ergebnis gespeicherter Steckbrief, wenn Adresse, Titel, "
                + "Textanfang und Überschriften seiner Quelle seither unverändert sind.\n"));
        assertEquals("the record goes on", stored.toJsonText(), KeptProfiles.read(folder,
                KeptProfiles.checksumOf(folder)).toJsonText());

        // a follow-up research found a source the model gives no profile for: it is without result, not drawn, and
        // the record keeps no profile of it
        addFundingSource(project);
        Counting failing = new Counting("slot research.evidence");
        ProfileFails fails = new ProfileFails(failing, "foerderratgeber.example");
        Heard failed = finishedRun(project, new BookRunJob.Models(fails, fails, fails, ScriptedBookRun.vectors(), 1,
                0, "m-0a1b2c"), false);
        assertTrue("the new source was asked", fails.failed.get() > 0);
        assertEquals("every other profile taken", 0, failing.count(PROFILE_ROLE));
        JsonObject partly = result(project);
        assertEquals(sources, partly.getAsJsonObject("lauf").get("steckbriefeAusLetztemLauf").getAsInt());
        assertEquals(0, partly.getAsJsonObject("lauf").get("steckbriefeNeu").getAsInt());
        assertEquals(1, partly.getAsJsonObject("lauf").get("steckbriefeOhneErgebnis").getAsInt());
        String partlySummary = failed.await().getText();
        assertTrue(partlySummary, partlySummary.contains("\n" + BookRunJob.keptProfilesSummary(sources, 0, 1) + "\n"));
        assertTrue(read(new File(folder, "bericht.txt")).contains("\n" + BookRunJob.keptProfilesSummary(sources, 0, 1)
                + BookRunJob.KEPT_PROFILES_RULE + "\n"));
        assertEquals(sources, KeptProfiles.read(folder, KeptProfiles.checksumOf(folder)).size());

        // the next run asks the model for it again: only it is profiled
        Counting grown = new Counting("slot research.evidence");
        Heard grew = finishedRun(project, bound(grown, "m-0a1b2c"), false);
        assertEquals(1, grown.count(PROFILE_ROLE));
        JsonObject third = result(project);
        assertEquals(sources, third.getAsJsonObject("lauf").get("steckbriefeAusLetztemLauf").getAsInt());
        assertEquals(1, third.getAsJsonObject("lauf").get("steckbriefeNeu").getAsInt());
        assertEquals(0, third.getAsJsonObject("lauf").get("steckbriefeOhneErgebnis").getAsInt());
        assertTrue(grew.await().getText().contains("\n" + BookRunJob.keptProfilesSummary(sources, 1, 0) + "\n"));
        assertEquals(sources + 1, KeptProfiles.read(folder, KeptProfiles.checksumOf(folder)).size());

        // a record whose every request differs from this run's is handed over and takes nothing: the summary says so
        File file = new File(folder, KeptProfiles.FILE);
        JsonObject changed = JsonParser.parseString(read(file)).getAsJsonObject();
        for (com.google.gson.JsonElement entry : changed.getAsJsonArray("quellen")) {
            entry.getAsJsonObject().addProperty("anfrage", "0f");
        }
        rewriteProfiles(folder, changed.toString());
        Counting other = new Counting("slot research.evidence");
        Heard otherHeard = finishedRun(project, bound(other, "m-0a1b2c"), false);
        assertTrue(otherHeard.lines.toString(), otherHeard.lines.contains(BookRunJob.keptProfilesLine(sources + 1)));
        assertEquals(sources + 1, other.count(PROFILE_ROLE));
        assertTrue(otherHeard.await().getText().contains("\n" + BookRunJob.keptProfilesSummary(0, sources + 1, 0)
                + "\n"));
        assertEquals(sources + 1, result(project).getAsJsonObject("lauf").get("steckbriefeNeu").getAsInt());

        // profiles drawn under other rules (an older version of the program) are not taken: every source anew
        String record = read(file);
        String older = record.replaceFirst("\"steckbriefRegeln\": \"[0-9a-f]+\"", "\"steckbriefRegeln\": \"0f\"");
        assertFalse(older.equals(record));
        rewriteProfiles(folder, older);
        Counting ruled = new Counting("slot research.evidence");
        Heard rules = finishedRun(project, bound(ruled, "m-0a1b2c"), false);
        assertTrue(rules.lines.toString(), rules.lines.contains("Die Vorgaben der Quellensteckbriefe haben sich mit "
                + "einer neuen Programmversion geändert." + BookRunJob.PROFILES_ANEW));
        assertEquals(sources + 1, ruled.count(PROFILE_ROLE));
        assertEquals(0, result(project).getAsJsonObject("lauf").get("steckbriefeAusLetztemLauf").getAsInt());
        assertFalse(rules.await().getText().contains("Quellensteckbriefe:"));

        // a record without any profile (a run whose every profile failed) promises nothing: every source anew
        JsonObject empty = JsonParser.parseString(read(file)).getAsJsonObject();
        empty.add("quellen", new JsonArray());
        rewriteProfiles(folder, empty.toString());
        assertEquals(0, KeptProfiles.read(folder, KeptProfiles.checksumOf(folder)).size());
        Counting none = new Counting("slot research.evidence");
        Heard noneHeard = finishedRun(project, bound(none, "m-0a1b2c"), false);
        assertTrue(noneHeard.lines.toString(), noneHeard.lines.contains(BookRunJob.NO_PROFILES
                + BookRunJob.PROFILES_ANEW));
        assertEquals(sources + 1, none.count(PROFILE_ROLE));
        assertFalse(noneHeard.await().getText().contains("Quellensteckbriefe:"));

        // a record the result names that is no valid one is not taken: it says so, every source anew
        JsonObject broken = JsonParser.parseString(read(file)).getAsJsonObject();
        broken.getAsJsonArray("quellen").get(0).getAsJsonObject().remove("quelleId");
        rewriteProfiles(folder, broken.toString());
        Counting unreadable = new Counting("slot research.evidence");
        Heard unread = finishedRun(project, bound(unreadable, "m-0a1b2c"), false);
        assertTrue(unread.lines.toString(), unread.lines.contains(BookRunJob.PROFILES_UNREADABLE
                + BookRunJob.PROFILES_ANEW));
        assertEquals("Die Quellensteckbriefe des letzten Laufs sind nicht lesbar. Die Quellensteckbriefe werden für "
                + "jede Quelle neu erstellt.", BookRunJob.PROFILES_UNREADABLE + BookRunJob.PROFILES_ANEW);
        assertEquals(sources + 1, unreadable.count(PROFILE_ROLE));
        assertFalse(unread.await().getText().contains("Quellensteckbriefe:"));

        // a model the platform cannot name keeps the outline, but not the profiles: every source anew
        Counting unnamed = new Counting("slot research.evidence");
        Heard nameless = finishedRun(project, bound(unnamed, ""), false);
        assertTrue(result(project).getAsJsonObject("lauf").get("gliederungAusLetztemLauf").getAsBoolean());
        assertTrue(nameless.lines.toString(), nameless.lines.contains("Das Modell der Quellensteckbriefe ist nicht "
                + "sicher dasselbe wie im letzten Lauf." + BookRunJob.PROFILES_ANEW));
        assertEquals(sources + 1, unnamed.count(PROFILE_ROLE));
        assertFalse(nameless.await().getText().contains("Quellensteckbriefe:"));

        // a record the result does not name is never taken: every source is profiled anew
        Files.write(file.toPath(), read(file).replace("\"INNEN\"", "\"AUSSEN\"").getBytes(StandardCharsets.UTF_8));
        Counting tampered = new Counting("slot research.evidence");
        Heard told = finishedRun(project, bound(tampered, "m-0a1b2c"), false);
        assertTrue(told.lines.toString(), told.lines.contains(BookRunJob.NO_PROFILES + BookRunJob.PROFILES_ANEW));
        assertEquals(sources + 1, tampered.count(PROFILE_ROLE));
        assertEquals(0, result(project).getAsJsonObject("lauf").get("steckbriefeAusLetztemLauf").getAsInt());
        assertFalse(told.await().getText().contains("Quellensteckbriefe:"));

        // a run drafted anew takes no profiles
        Counting drafting = new Counting("slot research.evidence");
        Heard anew = finishedRun(project, bound(drafting, "m-0a1b2c"), true);
        assertFalse(anew.lines.toString(), saidLine(anew, "Zum letzten Lauf liegen " + (sources + 1)
                + " Quellensteckbriefe"));
        assertEquals(sources + 1, drafting.count(PROFILE_ROLE));
        assertEquals(0, result(project).getAsJsonObject("lauf").get("steckbriefeAusLetztemLauf").getAsInt());
    }

    /** Writes {@code text} as the stored source profiles and names it in the result, as a run would. */
    private static void rewriteProfiles(File folder, String text) throws Exception {
        File file = new File(folder, KeptProfiles.FILE);
        String was = read(file);
        Files.write(file.toPath(), text.getBytes(StandardCharsets.UTF_8));
        File figures = new File(folder, KeptOutline.FILE);
        String result = read(figures);
        assertTrue(result.contains(KeptVerdicts.sha256(was)));
        Files.write(figures.toPath(), result.replace(KeptVerdicts.sha256(was), KeptVerdicts.sha256(text))
                .getBytes(StandardCharsets.UTF_8));
        assertEquals(KeptVerdicts.sha256(text), KeptProfiles.checksumOf(folder));
    }

    /** The scripted model that answers no valid profile for the sources whose request names {@code marker}. */
    private static final class ProfileFails implements MainModelChat {
        private final MainModelChat model;
        private final String marker;
        final AtomicInteger failed = new AtomicInteger();

        ProfileFails(MainModelChat model, String marker) {
            this.model = model;
            this.marker = marker;
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return model.complete(messages, temperature, maxOutputTokens);
        }

        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            if (messages.get(0).getContent().startsWith(PROFILE_ROLE)
                    && messages.stream().anyMatch(message -> message.getContent().contains(marker))) {
                failed.incrementAndGet();
                return MainModelChatResult.ok("Dazu kann ich nichts sagen.");
            }
            return model.completeJson(messages, temperature, maxOutputTokens, schemaJson);
        }

        public String modelName() {
            return model.modelName();
        }
    }

    /** The host of the sources with the most texts of direct evidence in the verdicts a run kept. */
    private static String hostOfMostDirectEvidence(File folder) throws Exception {
        JsonObject stored = JsonParser.parseString(read(new File(folder, KeptVerdicts.FILE))).getAsJsonObject();
        Map<String, Integer> texts = new LinkedHashMap<String, Integer>();
        for (com.google.gson.JsonElement question : stored.getAsJsonArray("fragen")) {
            for (com.google.gson.JsonElement given : question.getAsJsonObject().getAsJsonArray("urteile")) {
                JsonObject verdict = given.getAsJsonObject();
                if (verdict.get("urteil").getAsString().equals("BELEGT")) {
                    texts.merge(java.net.URI.create(verdict.get("quelleUrl").getAsString()).getHost(), 1,
                            Integer::sum);
                }
            }
        }
        String host = null;
        for (String candidate : texts.keySet()) {
            if (host == null || texts.get(candidate) > texts.get(host)) {
                host = candidate;
            }
        }
        assertNotNull("the first run found direct evidence", host);
        return host;
    }

    /** The sources of direct evidence of every question of a result, by its wording. */
    private static Map<String, Integer> sources(JsonObject result) {
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        for (com.google.gson.JsonElement line : result.getAsJsonArray("fragen")) {
            out.put(line.getAsJsonObject().get("frage").getAsString(), line.getAsJsonObject().get("belegtQuellen")
                    .getAsInt());
        }
        return out;
    }

    /** The scripted model whose source profile places every source of one host outside the fence. */
    private static final class Rerated implements MainModelChat {
        private final MainModelChat model;
        private final String host;

        Rerated(MainModelChat model, String host) {
            this.model = model;
            this.host = host;
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return model.complete(messages, temperature, maxOutputTokens);
        }

        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            if (messages.get(0).getContent().startsWith("Du beschreibst Quellen")
                    && messages.get(messages.size() - 1).getContent().contains(host)) {
                JsonObject o = new JsonObject();
                o.addProperty("anbieter", "Herausgeber");
                o.addProperty("grund", "Erfundene Quelle des Tests.");
                o.addProperty("quellenart", "SONSTIGE");
                o.addProperty("rechtsraum", "DE");
                o.addProperty("eigeninteresse", "NEIN");
                o.addProperty("datum", "");
                o.addProperty("gegenstand", "Wasser");
                o.addProperty("zaun", "AUSSEN");
                o.add("aussenTeile", new JsonArray());
                return MainModelChatResult.ok(o.toString());
            }
            return model.completeJson(messages, temperature, maxOutputTokens, schemaJson);
        }

        public String modelName() {
            return model.modelName();
        }
    }

    /** The state of every question of a result, by id. */
    private static Map<String, String> states(JsonObject result) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (com.google.gson.JsonElement line : result.getAsJsonArray("fragen")) {
            out.put(line.getAsJsonObject().get("id").getAsString(), line.getAsJsonObject().get("stand")
                    .getAsString());
        }
        return out;
    }

    /** The models of a run on a counting model whose slot the platform binds to the given model. */
    private static BookRunJob.Models bound(Counting model, String identity) {
        return new BookRunJob.Models(model, model, model, ScriptedBookRun.vectors(), 1, 0, identity);
    }

    /**
     * A result whose kept outline cannot be read drafts anew and says so; so does a result without one (an older
     * version of the program); a project without a result drafts as every first run, without a word.
     */
    @Test
    public void anUnreadableOrMissingKeptOutlineDraftsAnew() throws Exception {
        ResearchProjectContext project = workspace();
        finishedRun(project, new Counting(), false);
        File file = new File(project.getProjectDirectory(), BookRunJob.FOLDER + "/ergebnis.json");
        Files.write(file.toPath(), "{ kaputt".getBytes(StandardCharsets.UTF_8));
        Counting broken = new Counting();
        Heard heard = finishedRun(project, broken, false);
        assertEquals(1, broken.count(OUTLINE_ROLE));
        assertTrue(heard.lines.toString(), heard.lines.contains("Die Gliederung des letzten Buchlaufs ist nicht "
                + "lesbar: Gliederung und Fragen werden neu aus dem Auftrag entworfen."));

        // a result of a run before outlines were kept: drafted anew, and the chat says why
        JsonObject stored = result(project);
        stored.remove(KeptOutline.KEY);
        Files.write(file.toPath(), stored.toString().getBytes(StandardCharsets.UTF_8));
        Counting older = new Counting();
        Heard anew = finishedRun(project, older, false);
        assertEquals(1, older.count(OUTLINE_ROLE));
        assertTrue(anew.lines.toString(), anew.lines.contains(BookRunJob.NOTHING_KEPT));
        assertFalse(anew.lines.toString(), saidLine(anew, "Auftrag und Weidezaun sind"));

        // no result at all: the first run of a project drafts, nothing to say
        Counting first = new Counting();
        Heard firstRun = finishedRun(folderWorkspace("ohne-ergebnis"), first, false);
        assertEquals(1, first.count(OUTLINE_ROLE));
        assertFalse(firstRun.lines.toString(), saidLine(firstRun, "Gliederung und Fragen werden"));
        assertFalse(firstRun.lines.toString(), saidLine(firstRun, BookRunJob.NOTHING_KEPT));
    }

    /** The scripted model whose answers a test may replace: {@code null} of the fault lets the script answer. */
    private static MainModelChat faulty(final java.util.function.BiFunction<Boolean, Integer, MainModelChatResult>
                                                fault, final AtomicInteger prose, final AtomicInteger json) {
        final MainModelChat script = ScriptedBookRun.model();
        return new MainModelChat() {
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
                MainModelChatResult own = fault.apply(false, prose.incrementAndGet());
                return own != null ? own : script.complete(messages, temperature, maxOutputTokens);
            }

            public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature,
                                                    int maxOutputTokens, String schemaJson) {
                MainModelChatResult own = fault.apply(true, json.incrementAndGet());
                return own != null ? own : script.completeJson(messages, temperature, maxOutputTokens, schemaJson);
            }

            public String modelName() {
                return script.modelName();
            }
        };
    }

    /**
     * The local model service of the second real run restarted 37 times in 384 calls (its host ran out of memory)
     * and the run lost 2 of its 16 sections to it. A call the service does not answer is made again: the book is the
     * one of an undisturbed run.
     */
    @Test
    public void aCallTheModelServiceDoesNotAnswerIsMadeAgainAndNoSectionIsLost() throws Exception {
        ResearchProjectContext calm = workspace();
        Heard good = new Heard();
        assertNull(new BookRunJob(null, null).start(calm, "de", ScriptedBookRun.models(ScriptedBookRun.model()),
                good));
        assertEquals(BookRunJob.Outcome.Kind.FERTIG, good.await().getKind());
        String book = read(new File(calm.getProjectDirectory(), BookRunJob.FOLDER + "/buch.md"));

        // the first writer call meets a service that is down twice, the first structured call an empty answer
        ResearchProjectContext project = folderWorkspace("workspace-restart");
        final List<Long> pauses = Collections.synchronizedList(new ArrayList<Long>());
        final List<String> log = Collections.synchronizedList(new ArrayList<String>());
        BookRunJob job = new BookRunJob(null, log::add, pauses::add);
        MainModelChat model = faulty((structured, call) -> structured
                ? call == 1 ? MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE,
                "empty answer") : null
                : call <= 2 ? MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE,
                "HTTP 500: llama runner process has terminated") : null, new AtomicInteger(), new AtomicInteger());
        Heard heard = new Heard();

        assertNull(job.start(project, "de", ScriptedBookRun.models(model), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        assertEquals("the book of the undisturbed run", book, read(new File(project.getProjectDirectory(),
                BookRunJob.FOLDER + "/buch.md")));
        assertEquals("a provider failure waits before each of its two repeats, an empty answer does not",
                Arrays.asList(10_000L, 45_000L), pauses);
        // two for the writer call, one for the structured call, one for the sentence rewrite the script refuses
        assertTrue(heard.lines.toString(), heard.lines.contains("Nach ausgefallenen Modellaufrufen wurde 4-mal neu "
                + "versucht."));
        assertTrue(log.toString(), log.contains("book run: 4 attempts were made again after a failed call"));
        // the steps count a call made again once, so the repeats stand apart in the figures and in the summary
        JsonObject json = JsonParser.parseString(read(new File(project.getProjectDirectory(), BookRunJob.FOLDER
                + "/ergebnis.json"))).getAsJsonObject();
        assertEquals(4, json.get("wiederholteVersuche").getAsInt());
        assertEquals("only the sentence rewrite the script refuses failed in every attempt", 1,
                json.get("fehlgeschlageneAufrufe").getAsInt());
        assertTrue(outcome.getText(), outcome.getText().contains(" Wiederholte Versuche nach ausgefallenen "
                + "Modellaufrufen: 4.\nDaneben im selben Ordner: "));
    }

    /** A time-out and a cut-off answer would end the same way again; a service that is down for good is left. */
    @Test
    public void aTimeOutIsNotRepeatedAndAServiceThatStaysDownIsNotAskedAgainForEver() throws Exception {
        final List<Long> pauses = Collections.synchronizedList(new ArrayList<Long>());
        BookRunJob job = new BookRunJob(null, null, pauses::add);
        AtomicInteger prose = new AtomicInteger();
        AtomicInteger json = new AtomicInteger();
        MainModelChat slow = faulty((structured, call) -> MainModelChatResult.failure(
                MainModelChatResult.Status.TIMEOUT, "Read timed out"), prose, json);
        Heard heard = new Heard();
        assertNull(job.start(folderWorkspace("workspace-slow"), "de", ScriptedBookRun.models(slow), heard));
        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, heard.await().getKind());
        assertEquals("no repeat, so no wait", 0, pauses.size());
        int once = prose.get() + json.get();

        AtomicInteger cutProse = new AtomicInteger();
        AtomicInteger cutJson = new AtomicInteger();
        MainModelChat cut = faulty((structured, call) -> MainModelChatResult.failure(
                MainModelChatResult.Status.INVALID_RESPONSE, "answer cut off at 2048 tokens"), cutProse, cutJson);
        Heard cutHeard = new Heard();
        assertNull(job.start(folderWorkspace("workspace-cut"), "de", ScriptedBookRun.models(cut), cutHeard));
        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, cutHeard.await().getKind());
        assertEquals("a cut-off answer is asked for as often as a time-out", once, cutProse.get() + cutJson.get());

        AtomicInteger downProse = new AtomicInteger();
        AtomicInteger downJson = new AtomicInteger();
        MainModelChat down = faulty((structured, call) -> MainModelChatResult.failure(
                MainModelChatResult.Status.PROVIDER_FAILURE, "Connection refused"), downProse, downJson);
        Heard downHeard = new Heard();
        assertNull(job.start(folderWorkspace("workspace-down"), "de", ScriptedBookRun.models(down), downHeard));
        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, downHeard.await().getKind());
        assertTrue("at most three calls are repeated, twice each: " + pauses, pauses.size() <= 6);
        assertTrue("and the calls after them are made once: " + (downProse.get() + downJson.get()),
                downProse.get() + downJson.get() <= once + 6);
        // a run that gave no book still says that part of its time was waiting for the service
        assertEquals(6, pauses.size());
        assertTrue(downHeard.lines.toString(), downHeard.lines.contains("Nach ausgefallenen Modellaufrufen wurde "
                + "6-mal neu versucht."));
        for (String line : heard.lines) {
            assertFalse("a run without a repeat says nothing of one: " + line, line.contains("neu versucht"));
        }
    }

    /**
     * The run on the second subject met a PC without memory for the model: every call of the first step failed, twelve
     * calls in 17 minutes, and the run then failed at the outline with the raw words of the model service. A run
     * whose first calls the service leaves unanswered ends there and says what to do.
     */
    @Test
    public void aRunTheModelServiceAnswersNoFirstCallOfEndsThereAndSaysWhy() throws Exception {
        final List<Long> pauses = Collections.synchronizedList(new ArrayList<Long>());
        BookRunJob job = new BookRunJob(null, null, pauses::add);
        final String noMemory = "main-model call failed: PROVIDER_ERROR: Ollama request failed (chat with "
                + "gemma4:12b): llama-server startup failed after projector CPU offload retry: llama-server reported "
                + "out-of-memory during startup\nggml_backend_cpu_buffer_type_alloc_buffer: failed to allocate "
                + "buffer of size 285212672";
        AtomicInteger prose = new AtomicInteger();
        AtomicInteger json = new AtomicInteger();
        MainModelChat full = faulty((structured, call) -> MainModelChatResult.failure(
                MainModelChatResult.Status.PROVIDER_FAILURE, noMemory), prose, json);
        Heard heard = new Heard();
        assertNull(job.start(folderWorkspace("workspace-no-memory"), "de", ScriptedBookRun.models(full), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertTrue(outcome.getText(), outcome.getText().startsWith("Buchlauf abgebrochen ("));
        assertTrue(outcome.getText(), outcome.getText().endsWith("). Der Modelldienst konnte das Modell nicht laden, "
                + "weil dem Rechner Arbeitsspeicher fehlt. Schließe Programme, die viel Speicher belegen, und starte "
                + "den Buchlauf erneut. Es wurde kein Buch geschrieben."));
        assertFalse("the raw words of the service stay in the log: " + outcome.getText(),
                outcome.getText().contains("ggml"));
        assertEquals("three calls, each made three times, and none after them", 9, prose.get() + json.get());
        assertEquals(6, pauses.size());
        assertNull(outcome.getBook());
        assertFalse(job.isRunning());

        // any other silence of the service: its own first line is named, with what to check
        AtomicInteger refusedProse = new AtomicInteger();
        AtomicInteger refusedJson = new AtomicInteger();
        MainModelChat refused = faulty((structured, call) -> MainModelChatResult.failure(
                MainModelChatResult.Status.PROVIDER_FAILURE, "Connection refused"), refusedProse, refusedJson);
        Heard refusedHeard = new Heard();
        assertNull(job.start(folderWorkspace("workspace-refused"), "de", ScriptedBookRun.models(refused),
                refusedHeard));
        BookRunJob.Outcome silent = refusedHeard.await();
        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, silent.getKind());
        assertTrue(silent.getText(), silent.getText().endsWith("). Der Modelldienst hat keinen der ersten Aufrufe "
                + "beantwortet (Connection refused). Prüfe, ob der Modelldienst läuft und das Modell laden kann, und "
                + "starte den Buchlauf erneut. Es wurde kein Buch geschrieben."));
        assertEquals(9, refusedProse.get() + refusedJson.get());
    }

    /** A service that answered and then stays away may be back: the run goes on as before and is not ended. */
    @Test
    public void aRunThatHadAnAnswerIsNotEndedWhenTheServiceStaysAwayLater() throws Exception {
        final List<Long> pauses = Collections.synchronizedList(new ArrayList<Long>());
        BookRunJob job = new BookRunJob(null, null, pauses::add);
        AtomicInteger prose = new AtomicInteger();
        AtomicInteger json = new AtomicInteger();
        final AtomicInteger calls = new AtomicInteger();
        MainModelChat later = faulty((structured, call) -> calls.incrementAndGet() == 1 ? null
                : MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "Connection refused"),
                prose, json);
        Heard heard = new Heard();
        assertNull(job.start(folderWorkspace("workspace-later"), "de", ScriptedBookRun.models(later), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertFalse(outcome.getText(), outcome.getText().contains("keinen der ersten Aufrufe"));
        assertTrue("the run went on to the outline: " + heard.lines, heard.lines.toString().contains(
                "Schritt 3 von 7"));
        assertTrue("and made more calls than the three it repeated: " + calls.get(), calls.get() > 10);
    }

    // ------------------------------------------------------------------------------- the repeat of a model call

    private static final List<ChatMessage> ASK = Collections.singletonList(ChatMessage.user("Frage"));
    private static final MainModelChatResult EMPTY = MainModelChatResult.failure(
            MainModelChatResult.Status.INVALID_RESPONSE, "the model answered with no text content");
    private static final MainModelChatResult DOWN = MainModelChatResult.failure(
            MainModelChatResult.Status.PROVIDER_FAILURE, "HTTP 500: llama runner process has terminated");

    /** A chat that gives the results in their order, the last one for every further call. */
    private static MainModelChat answering(final AtomicInteger calls, final MainModelChatResult... results) {
        return new MainModelChat() {
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
                return results[Math.min(calls.getAndIncrement(), results.length - 1)];
            }

            public String modelName() {
                return "scripted";
            }
        };
    }

    /** The chat of the app over a model port whose every call fails at once with the given failure. */
    private static MainModelChat onPort(final ModelFailure.Kind kind, final String detail,
                                        final AtomicInteger calls) {
        ModelPort port = (ModelPort) Proxy.newProxyInstance(ModelPort.class.getClassLoader(),
                new Class<?>[]{ModelPort.class}, (proxy, method, args) -> {
                    if ("resources".equals(method.getName())) {
                        return null;
                    }
                    if ("chat".equals(method.getName()) && args.length == 2) {
                        calls.incrementAndGet();
                        ((ChatListener) args[1]).onFailed(new ModelFailure(kind, detail));
                        return new ModelCall() {
                            public void cancel() {
                            }

                            public boolean isDone() {
                                return true;
                            }
                        };
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
        return new PortMainModelChat(port, ModelSlot.of("default"), Duration.ofSeconds(5));
    }

    /**
     * A refusal of the model port ends the same way however often the call is made: with no model behind the slot
     * the first source profile of a run waited 2 x 55 s, and a slot that stayed busy waited out the port's own
     * 600 s three times per call. The failures are those of the app's chat over the port, as it words them.
     */
    @Test
    public void aRefusalOfTheModelPortThatNoWaitingChangesIsNotRepeated() {
        for (ModelFailure.Kind kind : new ModelFailure.Kind[]{ModelFailure.Kind.NO_BINDING,
                ModelFailure.Kind.CONTEXT_TOO_LARGE, ModelFailure.Kind.CAPACITY_TIMEOUT,
                ModelFailure.Kind.PORT_CLOSED, ModelFailure.Kind.CANCELLED}) {
            for (String detail : new String[]{"no model is configured for the slot", ""}) {
                List<Long> pauses = new ArrayList<Long>();
                AtomicInteger calls = new AtomicInteger();
                BookRunJob.Run run = new BookRunJob.Run(ScriptedBookRun.models(onPort(kind, detail, calls)),
                        pauses::add, line -> {
                });

                MainModelChatResult result = run.research.completeJson(ASK, 0, 512, "");

                assertEquals(kind + " " + result.getDetail(), MainModelChatResult.Status.PROVIDER_FAILURE,
                        result.getStatus());
                assertEquals(kind + ": the call is made once", 1, calls.get());
                assertTrue(kind + ": nothing is waited for " + pauses, pauses.isEmpty());
                assertEquals(0, run.repeated.get());
                assertEquals("a refusal says nothing about a service that restarts", 0, run.givenUp.get());
            }
        }
        // what may pass the next time is still made again: an endpoint that is not reachable, an error of the provider
        for (ModelFailure.Kind kind : new ModelFailure.Kind[]{ModelFailure.Kind.ENDPOINT_UNAVAILABLE,
                ModelFailure.Kind.PROVIDER_ERROR}) {
            List<Long> pauses = new ArrayList<Long>();
            AtomicInteger calls = new AtomicInteger();
            BookRunJob.Run run = new BookRunJob.Run(ScriptedBookRun.models(onPort(kind, "connection refused", calls)),
                    pauses::add, line -> {
            });
            assertFalse(run.research.complete(ASK, 0.3, 512).isOk());
            assertEquals(kind.name(), 3, calls.get());
            assertEquals(kind.name(), Arrays.asList(10_000L, 45_000L), pauses);
            assertEquals(1, run.givenUp.get());
        }
    }

    /**
     * A thinking model that spends its whole budget on reasoning is cut off, though the port reports it without a
     * reason why the answer ended: the same call gives the same again. An answer that is plainly empty is still
     * asked for once more.
     */
    @Test
    public void anAnswerOfReasoningOnlyIsNotAskedForAgainAnEmptyOneOnce() {
        List<Long> pauses = new ArrayList<Long>();
        AtomicInteger calls = new AtomicInteger();
        BookRunJob.Run run = new BookRunJob.Run(ScriptedBookRun.models(onPort(ModelFailure.Kind.INVALID_RESPONSE,
                "the model answered with reasoning only, no answer (4096 reasoning chars)", calls)), pauses::add,
                line -> {
                });
        assertEquals(MainModelChatResult.Status.INVALID_RESPONSE, run.research.completeJson(ASK, 0, 512, "")
                .getStatus());
        assertEquals("the same call would spend its budget the same way", 1, calls.get());
        assertEquals(0, run.repeated.get());

        AtomicInteger emptyCalls = new AtomicInteger();
        run = new BookRunJob.Run(ScriptedBookRun.models(onPort(ModelFailure.Kind.INVALID_RESPONSE,
                "the model answered with no text content", emptyCalls)), pauses::add, line -> {
        });
        assertFalse(run.research.completeJson(ASK, 0, 512, "").isOk());
        assertEquals(2, emptyCalls.get());
        assertEquals(1, run.repeated.get());
        assertTrue("an empty answer is asked for again at once: " + pauses, pauses.isEmpty());
    }

    /**
     * Calls that came back empty twice say nothing about the model service: after three of them in a row a call the
     * service drops is still made again. Before, they counted like a service that is down, and the next section
     * was lost to a restart although the service had answered every call.
     */
    @Test
    public void callsThatOnlyCameBackEmptyDoNotSwitchOffTheRepeatOfACallTheServiceDrops() {
        List<Long> pauses = new ArrayList<Long>();
        AtomicInteger calls = new AtomicInteger();
        MainModelChatResult ok = MainModelChatResult.ok("Antwort");
        // three calls empty in both attempts, then a call that meets a restart twice and is answered
        BookRunJob.Run run = new BookRunJob.Run(ScriptedBookRun.models(answering(calls, EMPTY, EMPTY, EMPTY, EMPTY,
                EMPTY, EMPTY, DOWN, DOWN, ok)), pauses::add, line -> {
        });
        for (int i = 0; i < 3; i++) {
            assertFalse(run.check.completeJson(ASK, 0, 512, "").isOk());
        }
        assertEquals(6, calls.get());
        assertEquals(0, run.givenUp.get());

        assertTrue("the writer's call is made again until the service is back", run.writer.complete(ASK, 0.3, 512)
                .isOk());
        assertEquals(9, calls.get());
        assertEquals(Arrays.asList(10_000L, 45_000L), pauses);

        // a service that answered and then stays down is still given up on: three calls in a row, each with both
        // its repeats
        AtomicInteger downCalls = new AtomicInteger();
        run = new BookRunJob.Run(ScriptedBookRun.models(answering(downCalls, ok, DOWN)), new ArrayList<Long>()::add,
                line -> {
                });
        assertTrue(run.research.complete(ASK, 0.3, 512).isOk());
        for (int i = 0; i < 5; i++) {
            assertFalse(run.research.complete(ASK, 0.3, 512).isOk());
        }
        assertEquals("the answered call, three calls with two repeats each, then two made once", 1 + 3 * 3 + 2,
                downCalls.get());
        assertEquals(3, run.givenUp.get());
        assertFalse("a run that had an answer goes on", run.stopped);

        // a service that never answered is not there for this run: the third such call ends the run
        AtomicInteger never = new AtomicInteger();
        run = new BookRunJob.Run(ScriptedBookRun.models(answering(never, DOWN)), new ArrayList<Long>()::add,
                line -> {
                });
        for (int i = 0; i < 5; i++) {
            assertFalse(run.research.complete(ASK, 0.3, 512).isOk());
        }
        assertEquals("three calls with two repeats each, none after the end", 3 * 3, never.get());
        assertTrue(run.stopped);
        assertEquals("Der Modelldienst hat keinen der ersten Aufrufe beantwortet (HTTP 500: llama runner process has "
                + "terminated). Prüfe, ob der Modelldienst läuft und das Modell laden kann, und starte den Buchlauf "
                + "erneut.", run.downReason);
    }

    /**
     * The waits follow the provider failures, not the number of the attempt: behind an empty answer the first
     * provider failure still waits the short time and has both its repeats.
     */
    @Test
    public void aProviderFailureBehindAnEmptyAnswerStillHasBothItsWaits() {
        List<Long> pauses = new ArrayList<Long>();
        List<String> log = new ArrayList<String>();
        AtomicInteger calls = new AtomicInteger();
        BookRunJob.Run run = new BookRunJob.Run(ScriptedBookRun.models(answering(calls, EMPTY, DOWN, DOWN,
                MainModelChatResult.ok("Antwort"))), pauses::add, log::add);

        MainModelChatResult result = run.research.complete(ASK, 0.3, 512);

        assertTrue(result.getDetail(), result.isOk());
        assertEquals(4, calls.get());
        assertEquals(Arrays.asList(10_000L, 45_000L), pauses);
        assertEquals(Arrays.asList(
                "book run: a call of scripted failed (INVALID_RESPONSE), attempt 2 follows",
                "book run: a call of scripted failed (PROVIDER_FAILURE), attempt 3 follows",
                "book run: a call of scripted failed (PROVIDER_FAILURE), attempt 4 follows"), log);
        assertEquals(3, run.repeated.get());
        assertEquals(0, run.givenUp.get());

        // an empty answer is asked for once more only, also behind a provider failure
        AtomicInteger again = new AtomicInteger();
        run = new BookRunJob.Run(ScriptedBookRun.models(answering(again, DOWN, EMPTY, EMPTY)),
                new ArrayList<Long>()::add, line -> {
        });
        assertEquals(MainModelChatResult.Status.INVALID_RESPONSE, run.research.complete(ASK, 0.3, 512).getStatus());
        assertEquals(3, again.get());
        assertEquals("the service answered: no call it dropped for good", 0, run.givenUp.get());
    }

    /** A stop during the wait ends the call: no attempt follows, so the log announces none. */
    @Test
    public void aStopDuringTheWaitMakesNoFurtherAttemptAndTheLogAnnouncesNone() {
        List<String> log = new ArrayList<String>();
        AtomicInteger calls = new AtomicInteger();
        final BookRunJob.Run[] holder = new BookRunJob.Run[1];
        BookRunJob.Run run = new BookRunJob.Run(ScriptedBookRun.models(answering(calls, DOWN,
                MainModelChatResult.ok("Antwort"))), millis -> holder[0].stopped = true, log::add);
        holder[0] = run;

        MainModelChatResult result = run.research.complete(ASK, 0.3, 512);

        assertEquals("book run stopped", result.getDetail());
        assertEquals("nothing after the stop", 1, calls.get());
        assertEquals(0, run.repeated.get());
        assertTrue("no attempt follows, none is announced: " + log, log.isEmpty());
        assertEquals("book run stopped", run.research.complete(ASK, 0.3, 512).getDetail());
        assertEquals(1, calls.get());
    }

    // ------------------------------------------------- one call at a time while the model service drops calls

    private static final MainModelChatResult ANSWER = MainModelChatResult.ok("Antwort");
    private static final MainModelChatResult CUT = MainModelChatResult.failure(
            MainModelChatResult.Status.INVALID_RESPONSE, "answer cut off at 2048 tokens");
    private static final MainModelChatResult SLOW = MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT,
            "Read timed out");
    private static final MainModelChatResult NO_PLACE = MainModelChatResult.failure(
            MainModelChatResult.Status.PROVIDER_FAILURE, "main-model call failed: CAPACITY_TIMEOUT: no free place");
    /** Queued for a call of {@link AtTheModel}, it makes the chat throw instead of answering. */
    private static final MainModelChatResult BROKEN = MainModelChatResult.failure(
            MainModelChatResult.Status.PROVIDER_FAILURE, "the chat throws");
    private static final String FOLLOWS = "book run: a call of counted failed (PROVIDER_FAILURE), attempt 2 follows";
    private static final String CALM_LOG = "book run: the model service dropped 2 calls, the run goes on with one "
            + "call at a time";
    private static final String AT_ONCE_LOG = "book run: 20 answers in a row without a dropped call, the run makes "
            + "several calls at once again";
    /** The longest a test waits for what must happen; then it fails instead of hanging. */
    private static final long WAIT_SECONDS = 20;
    /**
     * The longest a test of this part runs. Some of them make calls of a calm run on the thread of the test: with a
     * turn that is never given back such a call would wait for ever and the build would stand instead of failing.
     */
    private static final long TEST_MILLIS = 120_000L;

    /**
     * A model that counts the calls that are at it at once. It answers with the results the test queued, in the
     * order the calls arrive, and with an answer when none is queued. While it is held, a call says that it arrived
     * and stays at the model until the test lets one call go.
     */
    private static final class AtTheModel implements MainModelChat {
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger inside = new AtomicInteger();
        final AtomicInteger most = new AtomicInteger();
        final Queue<MainModelChatResult> next = new ConcurrentLinkedQueue<MainModelChatResult>();
        final Semaphore arrived = new Semaphore(0);
        final Semaphore go = new Semaphore(0);
        volatile boolean held;

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            calls.incrementAndGet();
            int now = inside.incrementAndGet();
            for (int seen = most.get(); now > seen && !most.compareAndSet(seen, now); seen = most.get()) {
                // another call raised the count meanwhile
            }
            try {
                MainModelChatResult scripted = next.poll();
                if (scripted == BROKEN) {
                    throw new IllegalStateException("the chat broke");
                }
                if (held) {
                    arrived.release();
                    if (!go.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS)) {
                        return MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT,
                                "the test never let the call go");
                    }
                }
                return scripted == null ? ANSWER : scripted;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "interrupted");
            } finally {
                inside.decrementAndGet();
            }
        }

        public String modelName() {
            return "counted";
        }

        /** The model behind another chat, so that research, writer and check are three chats of the run. */
        MainModelChat again() {
            final MainModelChat model = this;
            return new MainModelChat() {
                public MainModelChatResult complete(List<ChatMessage> messages, double temperature,
                                                    int maxOutputTokens) {
                    return model.complete(messages, temperature, maxOutputTokens);
                }

                public String modelName() {
                    return model.modelName();
                }
            };
        }
    }

    /** A run of three chats on the one counted model, with room for four calls at once. */
    private static BookRunJob.Run runOn(AtTheModel model, BookRun.Pause pause, List<String> log) {
        return runOn(model, model, pause, log);
    }

    /**
     * A run with room for four calls at once whose research chat has a model of its own, so that a test can keep one
     * call of the run at the model while the writer and the check go on.
     */
    private static BookRunJob.Run runOn(AtTheModel research, AtTheModel others, BookRun.Pause pause,
                                        List<String> log) {
        BookRunJob.Run run = new BookRunJob.Run(new BookRunJob.Models(research, others.again(), others.again(),
                ScriptedBookRun.vectors(), 4, 0), pause, log::add);
        assertNotSame(run.research, run.writer);
        assertNotSame(run.writer, run.check);
        assertNotSame(run.research, run.check);
        return run;
    }

    /** Two calls the service drops once each and then answers: the run goes on with one call at a time. */
    private static void dropTwo(BookRunJob.Run run, AtTheModel model) {
        int calmed = run.calmed.get();
        for (int call = 0; call < 2; call++) {
            model.next.add(DOWN);
            assertTrue(run.writer.complete(ASK, 0.3, 512).isOk());
        }
        assertEquals(calmed + 1, run.calmed.get());
    }

    private static Thread started(Runnable work, String name) {
        Thread thread = new Thread(work, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    /**
     * Calls of the run on threads of their own, in turn through the research, the writer and the check chat. Each
     * puts its result into its place and then says that it ended.
     */
    private static Thread[] callers(final BookRunJob.Run run, final MainModelChatResult[] results,
                                    final Semaphore ended) {
        Thread[] callers = new Thread[results.length];
        for (int i = 0; i < callers.length; i++) {
            final int place = i;
            callers[i] = started(() -> {
                try {
                    results[place] = place % 3 == 0 ? run.research.complete(ASK, 0.3, 512)
                            : place % 3 == 1 ? run.writer.complete(ASK, 0.3, 512)
                            : run.check.completeJson(ASK, 0, 512, "");
                } finally {
                    ended.release();
                }
            }, "caller-" + i);
        }
        return callers;
    }

    /**
     * Waits until exactly so many of the callers wait. A caller waits at three places only: in a held model, in a
     * held wait before a repeat and for the turn of the run. So with the callers at the first two known, the others
     * are known to wait for the turn, not merely to be late.
     */
    private static void awaitWaiting(int count, Thread... callers) {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (true) {
            int waiting = 0;
            for (Thread caller : callers) {
                Thread.State state = caller.getState();
                waiting += state == Thread.State.WAITING || state == Thread.State.TIMED_WAITING ? 1 : 0;
            }
            if (waiting == count) {
                return;
            }
            if (System.nanoTime() > end) {
                fail(count + " callers were to wait, " + waiting + " do");
            }
            Thread.yield();
        }
    }

    private static void join(Thread... threads) throws InterruptedException {
        for (Thread thread : threads) {
            thread.join(TimeUnit.SECONDS.toMillis(WAIT_SECONDS));
            assertFalse(thread.getName() + " ended", thread.isAlive());
        }
    }

    /**
     * The local model service of the third real run (10.12.2026) crashed about every 35 seconds under four calls at
     * once and each crash dropped all of them; with one call at a time the same host finished its book. After two
     * dropped calls every call of every chat waits until no other is at the model.
     */
    @Test(timeout = TEST_MILLIS)
    public void afterTwoDroppedCallsNoTwoCallsAreAtTheModelAtOnce() throws Exception {
        AtTheModel model = new AtTheModel();
        List<Long> pauses = Collections.synchronizedList(new ArrayList<Long>());
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        BookRunJob.Run run = runOn(model, pauses::add, log);

        dropTwo(run, model);

        assertEquals(Arrays.asList(FOLLOWS, CALM_LOG, FOLLOWS), log);
        assertEquals(Collections.singletonList(BookRunJob.Run.CALM_LINE), new ArrayList<String>(run.news));

        model.held = true;
        MainModelChatResult[] results = new MainModelChatResult[6];
        Thread[] callers = callers(run, results, new Semaphore(0));
        for (int gone = 0; gone < callers.length; gone++) {
            assertTrue("a call reaches the model", model.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
            awaitWaiting(callers.length - gone, callers);
            assertEquals("one call is at the model, every other one waits for the turn", 1, model.inside.get());
            assertEquals(4 + gone + 1, model.calls.get());
            model.go.release();
        }
        join(callers);

        for (MainModelChatResult result : results) {
            assertTrue(result.getDetail(), result.isOk());
        }
        assertEquals("never two calls at once, in any of the three chats", 1, model.most.get());
        assertEquals("waiting for the turn is no failure and no repeat", 2, run.repeated.get());
        assertEquals(0, run.givenUp.get());
        assertEquals(Arrays.asList(10_000L, 10_000L), pauses);
        assertEquals("said once", 1, run.news.size());
        assertEquals(3, log.size());
    }

    /**
     * The rule does not make a healthy run slow. A call counts once however many of its attempts were dropped: a
     * request the provider rejects every time is no sign of a host that cannot bear the load. A time-out, a refusal
     * of the port, a cut-off and an empty answer are no dropped calls at all. After all of them the calls of the run
     * are still at the model at once, and the next call the service drops is the second.
     */
    @Test(timeout = TEST_MILLIS)
    public void aRunTheServiceDroppedOneCallOfStillMakesItsCallsAtOnce() throws Exception {
        AtTheModel model = new AtTheModel();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        BookRunJob.Run run = runOn(model, millis -> {
        }, log);
        model.next.addAll(Arrays.asList(DOWN, DOWN, DOWN));
        assertEquals(DOWN.getDetail(), run.research.complete(ASK, 0.3, 512).getDetail());
        assertEquals("the call and both its repeats", 3, model.calls.get());
        model.next.add(SLOW);
        assertEquals(MainModelChatResult.Status.TIMEOUT, run.research.complete(ASK, 0.3, 512).getStatus());
        model.next.add(NO_PLACE);
        assertEquals(NO_PLACE.getDetail(), run.writer.complete(ASK, 0.3, 512).getDetail());
        model.next.add(CUT);
        assertFalse(run.writer.complete(ASK, 0.3, 512).isOk());
        model.next.addAll(Arrays.asList(EMPTY, EMPTY));
        assertFalse(run.check.completeJson(ASK, 0, 512, "").isOk());

        model.held = true;
        MainModelChatResult[] results = new MainModelChatResult[4];
        Thread[] callers = callers(run, results, new Semaphore(0));
        assertTrue("all four calls are at the model at once", model.arrived.tryAcquire(4, WAIT_SECONDS,
                TimeUnit.SECONDS));
        assertEquals(4, model.inside.get());
        model.go.release(4);
        join(callers);
        model.held = false;

        for (MainModelChatResult result : results) {
            assertTrue(result.getDetail(), result.isOk());
        }
        assertEquals(4, model.most.get());
        assertEquals(0, run.calmed.get());
        assertTrue(run.news.toString(), run.news.isEmpty());
        assertFalse(log.toString(), log.contains(CALM_LOG));

        model.next.add(DOWN);
        assertTrue(run.writer.complete(ASK, 0.3, 512).isOk());
        assertEquals("the first dropped call counted, once", 1, run.calmed.get());
        assertEquals(Collections.singletonList(BookRunJob.Run.CALM_LINE), new ArrayList<String>(run.news));
    }

    /**
     * Twenty answers in a row end the one call at a time. Only an answer the run can use is one: a cut-off or an
     * empty answer and a refusal of the port say nothing about the service, they neither count nor end the row; a
     * time-out ends it, like a dropped call. The run can go back to one call at a time any number of times.
     */
    @Test(timeout = TEST_MILLIS)
    public void twentyAnswersInARowEndTheOneCallAtATimeAndTwoMoreDroppedCallsBringItBack() throws Exception {
        AtTheModel model = new AtTheModel();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        BookRunJob.Run run = runOn(model, millis -> {
        }, log);
        dropTwo(run, model); // the repeat of the second dropped call is the first answer

        model.next.add(CUT);
        assertFalse(run.research.complete(ASK, 0.3, 512).isOk());
        model.next.addAll(Arrays.asList(EMPTY, EMPTY));
        assertFalse(run.check.completeJson(ASK, 0, 512, "").isOk());
        model.next.add(NO_PLACE); // never reached the model
        assertEquals(NO_PLACE.getDetail(), run.writer.complete(ASK, 0.3, 512).getDetail());
        for (int answer = 2; answer <= 19; answer++) {
            assertTrue(run.writer.complete(ASK, 0.3, 512).isOk());
        }
        assertEquals("nineteen answers are not twenty, and what was no answer is not among them: " + run.news, 1,
                run.news.size());
        assertFalse(log.toString(), log.contains(AT_ONCE_LOG));

        assertTrue(run.research.complete(ASK, 0.3, 512).isOk());

        assertEquals("what was no answer did not end the row either", Arrays.asList(BookRunJob.Run.CALM_LINE,
                BookRunJob.Run.AT_ONCE_LINE), new ArrayList<String>(run.news));
        assertEquals(AT_ONCE_LOG, log.get(log.size() - 1));
        assertEquals(1, run.calmed.get());

        // several calls are at the model at once again
        model.held = true;
        MainModelChatResult[] results = new MainModelChatResult[3];
        Thread[] callers = callers(run, results, new Semaphore(0));
        assertTrue(model.arrived.tryAcquire(3, WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(3, model.inside.get());
        model.go.release(3);
        join(callers);
        model.held = false;

        // two calls the service drops once each: the count began anew, and with the second the run is calm again
        model.next.add(DOWN);
        assertTrue(run.research.complete(ASK, 0.3, 512).isOk());
        assertEquals("one dropped call since the quiet stretch", 1, run.calmed.get());
        model.next.add(DOWN);
        assertTrue(run.check.completeJson(ASK, 0, 512, "").isOk()); // its repeat is the first answer
        assertEquals(2, run.calmed.get());
        assertEquals(Arrays.asList(BookRunJob.Run.CALM_LINE, BookRunJob.Run.AT_ONCE_LINE, BookRunJob.Run.CALM_LINE),
                new ArrayList<String>(run.news));
        assertEquals(2, Collections.frequency(log, CALM_LOG));
        assertEquals(1, Collections.frequency(log, AT_ONCE_LOG));

        model.held = true;
        results = new MainModelChatResult[2];
        callers = callers(run, results, new Semaphore(0));
        for (int gone = 0; gone < callers.length; gone++) {
            assertTrue(model.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
            awaitWaiting(callers.length - gone, callers);
            assertEquals("one call at a time again", 1, model.inside.get());
            model.go.release();
        }
        join(callers);
        model.held = false;

        // a time-out is no answer and ends the row: the twenty are counted from it
        for (int answer = 4; answer <= 19; answer++) {
            assertTrue(run.writer.complete(ASK, 0.3, 512).isOk());
        }
        model.next.add(SLOW);
        assertEquals(MainModelChatResult.Status.TIMEOUT, run.research.complete(ASK, 0.3, 512).getStatus());
        for (int answer = 1; answer <= 19; answer++) {
            assertTrue(run.writer.complete(ASK, 0.3, 512).isOk());
        }
        assertEquals("nineteen answers since the time-out", 1, Collections.frequency(log, AT_ONCE_LOG));
        assertTrue(run.check.completeJson(ASK, 0, 512, "").isOk());
        assertEquals(2, Collections.frequency(log, AT_ONCE_LOG));
        assertEquals(2, run.calmed.get());
    }

    /**
     * A single dropped call is no sign of a host that cannot bear the load: after twenty answers in a row it is
     * forgotten, so a second one much later does not make the run slow. Nineteen answers are not twenty.
     */
    @Test(timeout = TEST_MILLIS)
    public void oneDroppedCallFollowedByTwentyAnswersNeverLeadsToOneCallAtATime() {
        AtTheModel model = new AtTheModel();
        List<String> log = new ArrayList<String>();
        BookRunJob.Run run = runOn(model, millis -> {
        }, log);

        model.next.add(DOWN);
        assertTrue(run.research.complete(ASK, 0.3, 512).isOk()); // the repeat is the first answer
        for (int answer = 2; answer <= 20; answer++) {
            assertTrue(run.research.complete(ASK, 0.3, 512).isOk());
        }
        model.next.add(DOWN);
        assertTrue(run.writer.complete(ASK, 0.3, 512).isOk());

        assertEquals("the first dropped call was forgotten", 0, run.calmed.get());
        assertTrue(run.news.toString(), run.news.isEmpty());
        assertFalse(log.toString(), log.contains(CALM_LOG));

        // the repeat was the first answer after the second dropped call; a third after nineteen meets the second
        for (int answer = 2; answer <= 19; answer++) {
            assertTrue(run.check.completeJson(ASK, 0, 512, "").isOk());
        }
        assertEquals(0, run.calmed.get());
        model.next.add(DOWN);
        assertTrue(run.research.complete(ASK, 0.3, 512).isOk());
        assertEquals(1, run.calmed.get());
        assertEquals(Collections.singletonList(BookRunJob.Run.CALM_LINE), new ArrayList<String>(run.news));
    }

    /**
     * A run with room for one call never has two at the model, so it has nothing to change: it counts no phase and
     * says no line, least of all that it makes several calls at once again. The book the same host finished with
     * one call at a time had a dropped call about every eighth call.
     */
    @Test
    public void aRunWithRoomForOneCallHasNothingToChangeAndSaysNothing() {
        AtTheModel model = new AtTheModel();
        List<String> log = new ArrayList<String>();
        BookRunJob.Run run = new BookRunJob.Run(ScriptedBookRun.models(model), millis -> {
        }, log::add);

        for (int call = 0; call < 3; call++) {
            model.next.add(DOWN);
            assertTrue(run.research.complete(ASK, 0.3, 512).isOk());
        }
        for (int answer = 0; answer < BookRunJob.Run.CALM_FOR; answer++) {
            assertTrue(run.research.complete(ASK, 0.3, 512).isOk());
        }

        assertEquals(0, run.calmed.get());
        assertTrue(run.news.toString(), run.news.isEmpty());
        assertEquals("the repeats, and nothing else", Arrays.asList(FOLLOWS, FOLLOWS, FOLLOWS), log);
    }

    /**
     * The change comes while calls are at the model, as on the host whose every crash dropped the calls in flight.
     * A call that went to the model before the change has no turn, so when it comes back it frees none: the call
     * that has the turn stays alone with the model.
     */
    @Test(timeout = TEST_MILLIS)
    public void aCallThatWentToTheModelBeforeTheChangeFreesNoTurnWhenItComesBack() throws Exception {
        AtTheModel early = new AtTheModel();
        AtTheModel model = new AtTheModel();
        final BookRunJob.Run run = runOn(early, model, millis -> {
        }, Collections.synchronizedList(new ArrayList<String>()));
        final MainModelChatResult[] results = new MainModelChatResult[3];
        early.held = true;
        Thread before = started(() -> results[0] = run.research.complete(ASK, 0.3, 512), "before");
        assertTrue(early.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        dropTwo(run, model);
        model.held = true;
        Thread hasTheTurn = started(() -> results[1] = run.writer.complete(ASK, 0.3, 512), "has-the-turn");
        assertTrue(model.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        Thread waits = started(() -> results[2] = run.check.completeJson(ASK, 0, 512, ""), "waits");
        awaitWaiting(3, before, hasTheTurn, waits);
        assertEquals(1, model.inside.get());

        early.go.release();
        join(before);

        assertTrue(results[0].getDetail(), results[0].isOk());
        assertFalse("the turn is still taken: no second call goes to the model", model.arrived.tryAcquire(1,
                TimeUnit.SECONDS));
        assertEquals(1, model.inside.get());
        model.go.release();
        assertTrue("the call that waited follows the one that had the turn", model.arrived.tryAcquire(WAIT_SECONDS,
                TimeUnit.SECONDS));
        model.go.release();
        join(hasTheTurn, waits);
        assertEquals(1, model.most.get());
    }

    /**
     * When the twentieth answer comes while calls wait for the turn, the run makes its calls at once again: the
     * calls that waited go to the model beside the one that has the turn, they do not wait until it is given back.
     */
    @Test(timeout = TEST_MILLIS)
    public void theCallsThatWaitForTheTurnGoOnWhenTheRunMakesItsCallsAtOnceAgain() throws Exception {
        AtTheModel early = new AtTheModel();
        AtTheModel model = new AtTheModel();
        final BookRunJob.Run run = runOn(early, model, millis -> {
        }, Collections.synchronizedList(new ArrayList<String>()));
        final MainModelChatResult[] results = new MainModelChatResult[4];
        early.held = true;
        Thread before = started(() -> results[0] = run.research.complete(ASK, 0.3, 512), "before");
        assertTrue(early.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        dropTwo(run, model); // the repeat of the second dropped call is the first answer
        for (int answer = 2; answer <= 19; answer++) {
            assertTrue(run.writer.complete(ASK, 0.3, 512).isOk());
        }
        model.held = true;
        Thread hasTheTurn = started(() -> results[1] = run.writer.complete(ASK, 0.3, 512), "has-the-turn");
        assertTrue(model.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        Thread first = started(() -> results[2] = run.check.completeJson(ASK, 0, 512, ""), "waits-1");
        Thread second = started(() -> results[3] = run.writer.complete(ASK, 0.3, 512), "waits-2");
        awaitWaiting(4, before, hasTheTurn, first, second);
        assertEquals(1, model.inside.get());
        assertEquals(1, run.news.size());

        early.go.release(); // the twentieth answer

        assertTrue("both calls that waited are at the model beside the one that has the turn",
                model.arrived.tryAcquire(2, WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(3, model.inside.get());
        assertEquals(Arrays.asList(BookRunJob.Run.CALM_LINE, BookRunJob.Run.AT_ONCE_LINE),
                new ArrayList<String>(run.news));
        model.go.release(3);
        join(before, hasTheTurn, first, second);
        for (MainModelChatResult result : results) {
            assertTrue(result.getDetail(), result.isOk());
        }
    }

    /**
     * A stop ends the calls that wait for the turn at once, with the result of a stopped run and while the call
     * they waited for is still at the model; nothing reaches the model after it and nothing is counted.
     */
    @Test(timeout = TEST_MILLIS)
    public void aStopEndsTheCallsThatWaitForTheTurnAtOnceAndNothingReachesTheModelAfterIt() throws Exception {
        AtTheModel model = new AtTheModel();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        BookRunJob.Run run = runOn(model, millis -> {
        }, log);
        dropTwo(run, model);
        model.held = true;
        MainModelChatResult[] results = new MainModelChatResult[3];
        Semaphore ended = new Semaphore(0);
        Thread[] callers = callers(run, results, ended);
        assertTrue(model.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        awaitWaiting(3, callers);
        assertEquals(1, model.inside.get());
        int calls = model.calls.get();
        int lines = log.size();

        run.stop();

        assertTrue("both calls that waited for the turn ended", ended.tryAcquire(2, WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals("the call they waited for is still at the model", 1, model.inside.get());
        int stopped = 0;
        for (MainModelChatResult result : results) {
            stopped += result != null && "book run stopped".equals(result.getDetail()) ? 1 : 0;
        }
        assertEquals(2, stopped);
        model.go.release();
        join(callers);

        assertEquals("nothing reached the model after the stop", calls, model.calls.get());
        assertEquals("book run stopped", run.research.complete(ASK, 0.3, 512).getDetail());
        assertEquals(calls, model.calls.get());
        assertEquals("the wait for the turn is no failure of any kind", 2, run.repeated.get());
        assertEquals(0, run.givenUp.get());
        assertEquals(1, run.calmed.get());
        assertEquals(log.toString(), lines, log.size());

        // a stop the waiting call is not woken for is seen as well: it asks by itself
        AtTheModel other = new AtTheModel();
        BookRunJob.Run asked = runOn(other, millis -> {
        }, new ArrayList<String>());
        dropTwo(asked, other);
        other.held = true;
        results = new MainModelChatResult[2];
        ended = new Semaphore(0);
        callers = callers(asked, results, ended);
        assertTrue(other.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        awaitWaiting(2, callers);
        asked.stopped = true;
        assertTrue(ended.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, other.inside.get());
        other.go.release();
        join(callers);
        assertEquals(4 + 1, other.calls.get());
    }

    /** The waits of a run, each of which a test can hold until it lets the run go on. */
    private static final class HeldPause implements BookRun.Pause {
        final List<Long> pauses = Collections.synchronizedList(new ArrayList<Long>());
        final AtomicBoolean held = new AtomicBoolean();
        final Semaphore begun = new Semaphore(0);
        final Semaphore over = new Semaphore(0);
        final Semaphore left = new Semaphore(0);

        public void millis(long millis) throws InterruptedException {
            pauses.add(millis);
            if (held.get()) {
                begun.release();
                if (!over.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    throw new InterruptedException("the test never ended the wait");
                }
                left.release();
            }
        }
    }

    /**
     * A dropped call keeps the turn through the wait before its repeat. The service that has just dropped a call is
     * not back yet: a call that took the turn meanwhile would go to it and be dropped as well, so that one crash
     * cost every waiting call an attempt, as it did with four calls at once. With room for one call the wait holds
     * up every other call too, and that is the run that lost nothing. A call the service drops while the run is
     * already calm changes nothing and is not said again.
     */
    @Test(timeout = TEST_MILLIS)
    public void aDroppedCallKeepsTheTurnThroughItsWaitSoNoOtherCallGoesToTheServiceThatIsNotBackYet()
            throws Exception {
        AtTheModel model = new AtTheModel();
        HeldPause pause = new HeldPause();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        final BookRunJob.Run run = runOn(model, pause, log);
        dropTwo(run, model);
        pause.held.set(true);
        model.next.add(DOWN);
        final MainModelChatResult[] dropped = new MainModelChatResult[1];
        Thread repeating = started(() -> dropped[0] = run.writer.complete(ASK, 0.3, 512), "repeating");
        assertTrue("the dropped call waits before its repeat", pause.begun.tryAcquire(WAIT_SECONDS,
                TimeUnit.SECONDS));
        int calls = model.calls.get();

        // the model is not held: a call that got the turn would be answered and end
        MainModelChatResult[] results = new MainModelChatResult[3];
        Semaphore ended = new Semaphore(0);
        Thread[] callers = callers(run, results, ended);
        awaitWaiting(3, callers);

        assertEquals("no call went to the service during the wait", calls, model.calls.get());
        assertEquals(0, ended.availablePermits());
        assertEquals("a dropped call of a calm run is no second change", 1, run.calmed.get());
        assertEquals(1, run.news.size());
        assertEquals(1, Collections.frequency(log, CALM_LOG));

        pause.over.release();
        join(repeating);
        join(callers);

        assertTrue(dropped[0].getDetail(), dropped[0].isOk());
        for (MainModelChatResult result : results) {
            assertTrue(result.getDetail(), result.isOk());
        }
        assertEquals("the crash cost one attempt: the repeat, then the three calls that waited", calls + 1 + 3,
                model.calls.get());
        assertEquals(Arrays.asList(10_000L, 10_000L, 10_000L), pause.pauses);
        assertEquals(1, model.most.get());
    }

    /**
     * A call that was dropped before the run was calm has no turn: it waits before its repeat without one and takes
     * it after the wait. When the run is stopped while it waits for the turn, no attempt follows, so none is
     * announced and none is counted.
     */
    @Test(timeout = TEST_MILLIS)
    public void aRepeatTheStopFindsWaitingForItsTurnIsNeitherMadeNorAnnounced() throws Exception {
        AtTheModel model = new AtTheModel();
        HeldPause pause = new HeldPause();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        final BookRunJob.Run run = runOn(model, pause, log);
        model.next.add(DOWN);
        assertTrue(run.research.complete(ASK, 0.3, 512).isOk());
        pause.held.set(true);
        model.next.add(DOWN); // the second dropped call: from it on the run makes one call at a time
        final MainModelChatResult[] results = new MainModelChatResult[2];
        Thread repeating = started(() -> results[0] = run.writer.complete(ASK, 0.3, 512), "repeating");
        assertTrue(pause.begun.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        assertEquals(1, run.calmed.get());
        model.held = true;
        Thread atTheModel = started(() -> results[1] = run.research.complete(ASK, 0.3, 512), "at-the-model");
        assertTrue(model.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        // taken while the repeat is still in its wait: whatever it announces or counts before it has the turn shows
        int calls = model.calls.get();
        int lines = log.size();
        int repeated = run.repeated.get();
        pause.over.release();
        // only once the wait is left: from there on the turn is the one place the repeat can wait at
        assertTrue(pause.left.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        awaitWaiting(2, repeating, atTheModel);
        assertEquals("the repeat waits for the turn the other call has", 1, model.inside.get());

        run.stop();
        join(repeating);

        assertEquals("book run stopped", results[0].getDetail());
        assertEquals("the other call is still at the model", 1, model.inside.get());
        assertEquals(calls, model.calls.get());
        assertEquals("no attempt followed, so none was announced: " + log, lines, log.size());
        assertEquals(repeated, run.repeated.get());
        model.go.release();
        join(atTheModel);
    }

    /**
     * The turn is given back however the call ends. Nothing else frees it, so a chat that throws while it has the
     * turn would otherwise leave every further call of the run waiting until the user stops the run.
     */
    @Test(timeout = TEST_MILLIS)
    public void aChatThatThrowsGivesTheTurnBack() throws Exception {
        AtTheModel model = new AtTheModel();
        final BookRunJob.Run run = runOn(model, millis -> {
        }, Collections.synchronizedList(new ArrayList<String>()));
        dropTwo(run, model);
        model.next.add(BROKEN);
        try {
            run.writer.complete(ASK, 0.3, 512);
            fail("the exception of the chat reaches the caller");
        } catch (IllegalStateException broke) {
            assertEquals("the chat broke", broke.getMessage());
        }

        final MainModelChatResult[] results = new MainModelChatResult[1];
        Thread next = started(() -> results[0] = run.check.completeJson(ASK, 0, 512, ""), "next");
        join(next);

        assertTrue(results[0].getDetail(), results[0].isOk());
    }

    /**
     * A caller that is interrupted while it waits for the turn makes no attempt (the components shut their pool
     * down when a task of it failed, which interrupts the others): the call ends as failed without going to the
     * model beside the call that has the turn, and the thread keeps its interrupt.
     */
    @Test(timeout = TEST_MILLIS)
    public void aCallInterruptedWhileItWaitsForTheTurnEndsWithoutGoingToTheModel() throws Exception {
        AtTheModel model = new AtTheModel();
        final BookRunJob.Run run = runOn(model, millis -> {
        }, Collections.synchronizedList(new ArrayList<String>()));
        dropTwo(run, model);
        model.held = true;
        final MainModelChatResult[] results = new MainModelChatResult[2];
        final AtomicBoolean interrupted = new AtomicBoolean();
        Thread hasTheTurn = started(() -> results[0] = run.writer.complete(ASK, 0.3, 512), "has-the-turn");
        assertTrue(model.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));
        Thread waits = started(() -> {
            results[1] = run.check.completeJson(ASK, 0, 512, "");
            interrupted.set(Thread.currentThread().isInterrupted());
        }, "waits");
        awaitWaiting(2, hasTheTurn, waits);
        int calls = model.calls.get();

        waits.interrupt();
        join(waits);

        assertEquals(MainModelChatResult.Status.PROVIDER_FAILURE, results[1].getStatus());
        assertEquals("book run: interrupted before the call", results[1].getDetail());
        assertTrue("the thread is still interrupted", interrupted.get());
        assertEquals("no attempt was made", calls, model.calls.get());
        assertEquals(1, model.inside.get());
        assertEquals(2, run.repeated.get());
        assertEquals(0, run.givenUp.get());
        model.go.release();
        join(hasTheTurn);
        assertTrue(results[0].getDetail(), results[0].isOk());
        assertEquals(1, model.most.get());
    }

    /**
     * A call the stop aborted says nothing about the model service: when it comes back as dropped after the stop,
     * the stopped run does not go on with one call at a time and tells the user no such thing.
     */
    @Test(timeout = TEST_MILLIS)
    public void aCallThatComesBackDroppedAfterTheStopChangesNothing() throws Exception {
        AtTheModel model = new AtTheModel();
        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        final BookRunJob.Run run = runOn(model, millis -> {
        }, log);
        model.next.add(DOWN);
        assertTrue(run.research.complete(ASK, 0.3, 512).isOk()); // the one dropped call before the stop
        model.held = true;
        model.next.add(DOWN);
        final MainModelChatResult[] results = new MainModelChatResult[1];
        Thread inFlight = started(() -> results[0] = run.writer.complete(ASK, 0.3, 512), "in-flight");
        assertTrue(model.arrived.tryAcquire(WAIT_SECONDS, TimeUnit.SECONDS));

        run.stop();
        model.go.release();
        join(inFlight);

        assertEquals(DOWN.getDetail(), results[0].getDetail());
        assertEquals(0, run.calmed.get());
        assertTrue(run.news.toString(), run.news.isEmpty());
        assertFalse(log.toString(), log.contains(CALM_LOG));
    }

    /**
     * While nothing is repeated because the service stayed down for three calls in a row, a call it drops is still
     * a dropped call: the run that goes on goes on with one call at a time.
     */
    @Test(timeout = TEST_MILLIS)
    public void aDroppedCallCountsAlsoWhileNothingIsRepeated() {
        AtTheModel model = new AtTheModel();
        List<Long> pauses = new ArrayList<Long>();
        BookRunJob.Run run = runOn(model, pauses::add, new ArrayList<String>());
        run.givenUp.set(BookRunJob.Guarded.GIVE_UP_AFTER);

        for (int call = 0; call < 2; call++) {
            model.next.add(DOWN);
            assertEquals(DOWN.getDetail(), run.writer.complete(ASK, 0.3, 512).getDetail());
        }

        assertEquals("each call was made once", 2, model.calls.get());
        assertTrue(pauses.toString(), pauses.isEmpty());
        assertEquals(1, run.calmed.get());
    }

    /**
     * The scripted model behind a service that drops the first attempt of its first two calls. From the second
     * dropped call on it answers no call before the user has heard that the run goes on with one call at a time: a
     * line that waited for the next line of the run would not come, since the step cannot end without the answer.
     */
    private static final class DroppingTwo implements MainModelChat {
        final MainModelChat script = ScriptedBookRun.model();
        final Set<String> dropped = new HashSet<String>();
        final CountDownLatch heard = new CountDownLatch(1);
        volatile boolean unheard;

        private boolean drops(List<ChatMessage> messages) {
            StringBuilder call = new StringBuilder();
            for (ChatMessage message : messages) {
                call.append(message.getContent()).append('\n');
            }
            synchronized (dropped) {
                if (dropped.size() < 2) {
                    return dropped.add(call.toString());
                }
            }
            try {
                // one call that waited in vain shows it; the others go on, so that the run ends and the test says so
                if (!unheard && !heard.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                    unheard = true;
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return false;
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return drops(messages) ? DOWN : script.complete(messages, temperature, maxOutputTokens);
        }

        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            return drops(messages) ? DOWN : script.completeJson(messages, temperature, maxOutputTokens, schemaJson);
        }

        public String modelName() {
            return script.modelName();
        }
    }

    /**
     * The user hears each change once and when it happens, in the middle of the step, though a model call sees it
     * and not the thread of the run; the host still hears one line at a time, the lines of the run on its thread
     * and none after the end. The figures and the summary say how often the run went on with one call at a time. A
     * run the service dropped no call of says nothing of it.
     */
    @Test(timeout = TEST_MILLIS)
    public void aRunSaysEachChangeOnceWhenItHappensAndCountsHowOftenItWentOnWithOneCallAtATime() throws Exception {
        ResearchProjectContext project = workspace();
        final List<String> log = Collections.synchronizedList(new ArrayList<String>());
        BookRunJob job = new BookRunJob(null, log::add, millis -> {
        });
        // the run has room for four calls at once
        final DroppingTwo model = new DroppingTwo();
        final List<String> threads = Collections.synchronizedList(new ArrayList<String>());
        final AtomicInteger speaking = new AtomicInteger();
        final AtomicBoolean together = new AtomicBoolean();
        final AtomicBoolean afterTheEnd = new AtomicBoolean();
        Heard heard = new Heard() {
            @Override
            public void progress(String line) {
                if (speaking.incrementAndGet() > 1) {
                    together.set(true);
                }
                if (done.getCount() == 0) {
                    afterTheEnd.set(true);
                }
                threads.add(Thread.currentThread().getName());
                super.progress(line);
                if (BookRunJob.Run.CALM_LINE.equals(line)) {
                    model.heard.countDown();
                }
                speaking.decrementAndGet();
            }
        };

        assertNull(job.start(project, "de", new BookRunJob.Models(model, model, model, ScriptedBookRun.vectors(), 4,
                0), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        List<String> lines = new ArrayList<String>(heard.lines);
        assertFalse("the line came while its step was still running, not with the next line of the run: " + lines,
                model.unheard);
        assertEquals(lines.toString(), 1, Collections.frequency(lines, "Der Modelldienst hat Aufrufe abgebrochen. "
                + "Der Lauf macht mit einem Aufruf zur Zeit weiter."));
        assertEquals(lines.toString(), 1, Collections.frequency(lines, "Der Modelldienst antwortet wieder "
                + "verlässlich. Der Lauf nutzt wieder mehrere Aufrufe gleichzeitig."));
        assertTrue("in the order of the changes: " + lines, lines.indexOf(BookRunJob.Run.CALM_LINE)
                < lines.indexOf(BookRunJob.Run.AT_ONCE_LINE));
        assertEquals(lines.size(), threads.size());
        for (int line = 0; line < lines.size(); line++) {
            if (!BookRunJob.Run.CALM_LINE.equals(lines.get(line))
                    && !BookRunJob.Run.AT_ONCE_LINE.equals(lines.get(line))) {
                assertEquals("a line of the run comes on its thread: " + lines.get(line), "research-book-run",
                        threads.get(line));
            }
        }
        assertFalse("one line at a time", together.get());
        assertFalse("no line after the end", afterTheEnd.get());
        assertEquals(log.toString(), 1, Collections.frequency(log, CALM_LOG));
        assertEquals(log.toString(), 1, Collections.frequency(log, AT_ONCE_LOG));
        assertTrue(log.toString(), log.indexOf(CALM_LOG) < log.indexOf(AT_ONCE_LOG));
        JsonObject json = JsonParser.parseString(read(new File(project.getProjectDirectory(), BookRunJob.FOLDER
                + "/ergebnis.json"))).getAsJsonObject();
        assertEquals(1, json.get("phasenMitEinemAufruf").getAsInt());
        assertEquals(4, json.getAsJsonObject("lauf").get("kapazitaet").getAsInt());
        assertTrue(outcome.getText(), outcome.getText().contains(". Phasen mit einem Aufruf zur Zeit nach "
                + "abgebrochenen Modellaufrufen: 1. Wiederholte Versuche nach ausgefallenen Modellaufrufen: "
                + json.get("wiederholteVersuche").getAsInt() + ".\nDaneben im selben Ordner: "));

        ResearchProjectContext quiet = folderWorkspace("workspace-quiet");
        Heard undisturbed = new Heard();
        MainModelChat script = ScriptedBookRun.model();
        assertNull(job.start(quiet, "de", new BookRunJob.Models(script, script, script, ScriptedBookRun.vectors(), 4,
                0), undisturbed));
        BookRunJob.Outcome good = undisturbed.await();
        assertEquals(good.getText(), BookRunJob.Outcome.Kind.FERTIG, good.getKind());
        assertEquals(0, JsonParser.parseString(read(new File(quiet.getProjectDirectory(), BookRunJob.FOLDER
                + "/ergebnis.json"))).getAsJsonObject().get("phasenMitEinemAufruf").getAsInt());
        assertFalse(good.getText(), good.getText().contains("Phasen mit einem Aufruf"));
        for (String line : undisturbed.lines) {
            assertFalse(line, line.contains("Modelldienst"));
        }
    }

    @Test
    public void aRunThatWroteNoSectionIsNoBookItsReportsGoBesideTheBookOfAnEarlierRun() throws Exception {
        ResearchProjectContext project = workspace();
        BookRunJob job = new BookRunJob(null, null);
        File out = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        // the evidence check gives no verdict on any passage: no question has evidence, no section is planned
        BookRunTest.Faulty model = new BookRunTest.Faulty((script, messages, schema) -> messages.get(0).getContent()
                .startsWith("Du prüfst für ein Sachbuch, welche Passagen")
                ? MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "Read timed out") : null);

        // without an earlier run: no book, the reports beside
        Heard first = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(model), first));
        BookRunJob.Outcome outcome = first.await();
        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertNull(outcome.getBook());
        File aside = new File(out, BookRunJob.WITHOUT_BOOK);
        assertTrue(outcome.getText(), outcome.getText().startsWith("Buchlauf beendet, aber es wurde kein Abschnitt "
                + "geschrieben: Es gibt kein Buch.\nUmfang: 0 Wörter in 0 "));
        assertTrue(outcome.getText(), outcome.getText().contains("\nFragen: 0 beantwortet, 0 nur mit Hinweisen, 0 "
                + "offen, 0 mit Nachrecherchebedarf, 7 mit fehlgeschlagener Belegprüfung.\n"));
        assertTrue(outcome.getText(), outcome.getText().contains(" Ohne Ergebnis blieben: Belegprüfung 7 von 7. "));
        assertTrue(outcome.getText(), outcome.getText().endsWith("\nBerichte dieses Laufs in "
                + aside.getAbsolutePath() + ": fragen.md (alle Fragen mit Stand und Grund), bericht.txt "
                + "(Auftragsbericht), ergebnis.json (Kennzahlen), zuschreibungen.md (geänderte Nennungen von "
                + "Quellen)."));
        assertFalse("no book of a run without a section", new File(out, "buch.md").exists());
        assertFalse(new File(aside, "buch.md").exists());
        assertTrue(read(new File(aside, "fragen.md")).contains("## Belegprüfung fehlgeschlagen\n\n- F001 "));
        assertTrue(new File(aside, "bericht.txt").isFile() && new File(aside, "ergebnis.json").isFile());

        // after a run with a book: its four files stay exactly as they are
        Heard good = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), good));
        assertEquals(BookRunJob.Outcome.Kind.FERTIG, good.await().getKind());
        Map<String, String> before = files(out);
        Heard second = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(model), second));
        outcome = second.await();
        assertEquals(BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertTrue(outcome.getText(), outcome.getText().startsWith("Buchlauf beendet, aber es wurde kein Abschnitt "
                + "geschrieben: Es gibt kein Buch. Das Buch eines früheren Laufs in " + out.getAbsolutePath()
                + " bleibt unverändert.\nUmfang: "));
        assertEquals("the book and the reports of the earlier run are untouched", before, files(out));
    }

    @Test
    public void aRunWhoseEverySentenceTheCheckFoundUncoveredIsNoBookAndReplacesNoEarlierOne() throws Exception {
        ResearchProjectContext project = workspace();
        BookRunJob job = new BookRunJob(null, null);
        File out = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        Heard good = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), good));
        assertEquals(BookRunJob.Outcome.Kind.FERTIG, good.await().getKind());
        Map<String, String> before = files(out);

        // every section is written, but the sentence check finds no sentence covered: the export prints none of
        // them, so there is nothing a book could hold
        BookRunTest.Faulty model = new BookRunTest.Faulty((script, messages, schema) -> {
            if (!messages.get(0).getContent().startsWith("Du prüfst Sätze")) {
                return null;
            }
            MainModelChatResult verdicts = script.completeJson(messages, 0.0, 2048, schema);
            return MainModelChatResult.ok(verdicts.getText().replace("\"urteil\":\"GEDECKT\"",
                    "\"urteil\":\"NICHT_GEDECKT\""));
        });
        Heard heard = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(model), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FEHLGESCHLAGEN, outcome.getKind());
        assertNull(outcome.getBook());
        assertTrue(outcome.getText(), outcome.getText().startsWith("Buchlauf beendet, aber es wurde kein Abschnitt "
                + "geschrieben: Es gibt kein Buch. Das Buch eines früheren Laufs in " + out.getAbsolutePath()
                + " bleibt unverändert.\nUmfang: 0 Wörter in 0 "));
        assertEquals("the book and the reports of the earlier run are untouched", before, files(out));
        assertFalse(new File(new File(out, BookRunJob.WITHOUT_BOOK), "buch.md").exists());
        assertTrue(new File(new File(out, BookRunJob.WITHOUT_BOOK), "bericht.txt").isFile());
    }

    @Test
    public void aFolderThatCannotBeWrittenDoesNotCostTheFinishedRunItGoesToAFolderBeside() throws Exception {
        ResearchProjectContext project = workspace();
        Instant now = Instant.parse("2026-12-09T10:15:30Z");
        BookRunJob job = new BookRunJob(Clock.fixed(now, ZoneOffset.UTC), null);
        File out = new File(project.getProjectDirectory(), BookRunJob.FOLDER);
        File beside = new File(project.getProjectDirectory(), BookRunJob.FOLDER + "-" + DateTimeFormatter
                .ofPattern("yyyyMMdd-HHmmss").withZone(ZoneId.systemDefault()).format(now));

        // the folder is no folder: nothing can be written there
        Files.write(out.toPath(), "belegt".getBytes(StandardCharsets.UTF_8));
        Heard heard = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        assertEquals(new File(beside, "buch.md"), outcome.getBook());
        assertTrue(files(beside).get("buch.md").startsWith("# " + ScriptedBookRun.TITLE + "\n"));
        String text = outcome.getText();
        assertTrue(text, text.startsWith("Buchlauf abgeschlossen: „" + ScriptedBookRun.TITLE + "“\nBuch: "
                + new File(beside, "buch.md").getAbsolutePath() + "\nDer Ordner " + out.getAbsolutePath()
                + " konnte nicht geschrieben werden (FileAlreadyExistsException: "));
        assertTrue(text, text.contains("); was dort liegt, ist unverändert. Das vollständige Ergebnis dieses Laufs "
                + "liegt deshalb in " + beside.getAbsolutePath() + ".\nUmfang: "));
        assertEquals("what lay there is unchanged", "belegt", read(out));

        // one file of the folder cannot be replaced: the outcome says which files of the folder are of this run
        assertTrue(out.delete());
        Heard good = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), good));
        assertEquals(BookRunJob.Outcome.Kind.FERTIG, good.await().getKind());
        assertEquals(new File(out, "buch.md"), good.outcome.getBook());
        File locked = new File(out, "fragen.md");
        assertTrue(locked.delete() && locked.mkdir());
        Files.write(new File(locked, "x").toPath(), new byte[]{1});
        for (File left : beside.listFiles()) {
            assertTrue(left.delete());
        }
        Heard partly = new Heard();
        assertNull(job.start(project, "de", ScriptedBookRun.models(ScriptedBookRun.model()), partly));
        outcome = partly.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        assertEquals("the whole result is in the folder beside", new File(beside, "buch.md"), outcome.getBook());
        assertEquals(5, files(beside).size());
        assertTrue(outcome.getText(), outcome.getText().contains("\nDer Ordner " + out.getAbsolutePath()
                + " konnte nicht vollständig geschrieben werden ("));
        assertTrue(outcome.getText(), outcome.getText().contains("); von diesem Lauf liegt dort nur buch.md, der "
                + "Rest stammt von einem früheren Lauf. Das vollständige Ergebnis dieses Laufs liegt deshalb in "
                + beside.getAbsolutePath() + ".\n"));
        for (String name : out.list()) {
            assertFalse("no half-written file is left lying: " + name, name.endsWith(".tmp"));
        }
    }

    @Test
    public void failedAttemptsToEmbedAreSaidApartFromTheModelCallsNeverAsFailedCallsOfAStepWithoutCalls()
            throws Exception {
        BookRun.Step embedding = new BookRun.Step("einbettung");
        embedding.embeddingAttempts.set(3);
        embedding.embeddingFailures.set(2);
        assertEquals("Schritt 2 von 7 fertig: Einbettung der Passagen (ohne Modellaufruf, Einbettung: 2 von 3 "
                + "Versuchen fehlgeschlagen, 0 s)", BookRunJob.done(embedding));
        BookRun.Step outline = new BookRun.Step("gliederung");
        outline.calls.set(1);
        outline.embeddingAttempts.set(2);
        outline.embeddingFailures.set(1);
        assertEquals("the outline call itself did not fail", "Schritt 3 von 7 fertig: Gliederung und Fragen aus dem "
                + "Auftrag (1 Modellaufruf, Einbettung: 1 von 2 Versuchen fehlgeschlagen, 0 s)",
                BookRunJob.done(outline));

        // a whole run on an embedding service that fails twice for the passages and once for the questions
        ResearchProjectContext project = workspace();
        BookRunJob job = new BookRunJob(null, null, millis -> {
        });
        MainModelChat model = ScriptedBookRun.model();
        Heard heard = new Heard();
        assertNull(job.start(project, "de", new BookRunJob.Models(model, model, model, new BookRunTest.Flaky(2, 1,
                1), 1, 0), heard));
        BookRunJob.Outcome outcome = heard.await();

        assertEquals(outcome.getText(), BookRunJob.Outcome.Kind.FERTIG, outcome.getKind());
        JsonObject json = JsonParser.parseString(read(new File(project.getProjectDirectory(), BookRunJob.FOLDER
                + "/ergebnis.json"))).getAsJsonObject();
        assertEquals("only the sentence rewrite the script refuses is a failed model call", 1,
                json.get("fehlgeschlageneAufrufe").getAsInt());
        assertTrue(json.get("fehlgeschlageneAufrufe").getAsInt() <= json.get("aufrufe").getAsInt());
        assertEquals(5, json.get("einbettungsVersuche").getAsInt());
        assertEquals(3, json.get("fehlgeschlageneEinbettungsVersuche").getAsInt());
        JsonObject step = json.getAsJsonArray("schritte").get(1).getAsJsonObject();
        assertEquals("einbettung", step.get("schritt").getAsString());
        assertEquals(0, step.get("aufrufe").getAsInt());
        assertEquals(0, step.get("fehlgeschlagen").getAsInt());
        assertEquals(2, step.get("einbettungFehlgeschlagen").getAsInt());
        assertTrue(outcome.getText(), outcome.getText().contains("\nModellaufrufe: " + json.get("aufrufe").getAsInt()
                + ", davon 1 fehlgeschlagen. Einbettung: 3 von 5 Versuchen fehlgeschlagen. Dauer: "));
        assertTrue(heard.lines.toString(), heard.lines.contains("Schritt 2 von 7 fertig: Einbettung der Passagen "
                + "(ohne Modellaufruf, Einbettung: 2 von 3 Versuchen fehlgeschlagen, 0 s)"));
    }

    /**
     * Round 4 of 11.12.2026: a setting under a key the provider does not read left the context at 131,072 tokens, and
     * nothing showed it until the report. The run says at its start what context its calls are cut for and how the
     * evidence check reads.
     */
    @Test
    public void theStartOfARunSaysTheContextOfItsCallsAndHowTheCheckReads() throws Exception {
        MainModelChat model = ScriptedBookRun.model();
        WorkspaceBasket basket = WorkspaceBasket.read(workspace(), "de");
        BookRun.Settings told = BookRunJob.settings(basket, new BookRunJob.Models(model, model, null,
                ScriptedBookRun.vectors(), 1, 16384));
        String rule = "Belegprüfung je Frage in Runden: zuerst die nächsten Passagen, die 2 Aufrufe im Kontext "
                + "fassen, dann je Runde ein weiterer Aufruf mit noch nicht geprüften Texten, bis die Frage 6 direkte "
                + "Belege aus 3 Quellen (eine davon der ersten oder zweiten Stufe) hat, höchstens 6 Aufrufe je Frage; "
                + "gefragt in Aufrufen mit begrenzter Antwort.";
        assertEquals("Kontext des Forschungsmodells: 16.384 Tokens (aus seiner Bindung); Fragen und Belegprüfung "
                + "bemessen ihre Aufrufe danach. " + rule, BookRunJob.startLine(told, new BookRunJob.Models(model,
                model, null, ScriptedBookRun.vectors(), 1, 16384)));
        BookRunJob.Models silent = new BookRunJob.Models(model, model, null, ScriptedBookRun.vectors(), 1, 0);
        assertEquals("Kontext des Forschungsmodells: unbekannt; Fragen und Belegprüfung bemessen ihre Aufrufe nach "
                + "der Voreinstellung von 8.192 Tokens. " + rule,
                BookRunJob.startLine(BookRunJob.settings(basket, silent), silent));
        // a binding below the minimum is named, not hidden as unknown
        BookRunJob.Models tiny = new BookRunJob.Models(model, model, null, ScriptedBookRun.vectors(), 1, 512);
        assertEquals("Kontext des Forschungsmodells: 512 Tokens laut seiner Bindung, zu klein zum Bemessen; Fragen und "
                + "Belegprüfung bemessen ihre Aufrufe nach der Voreinstellung von 8.192 Tokens. " + rule,
                BookRunJob.startLine(BookRunJob.settings(basket, tiny), tiny));
        BookRunJob.Models one = new BookRunJob.Models(model, model, null, ScriptedBookRun.vectors(), 1, 1);
        assertTrue(BookRunJob.startLine(BookRunJob.settings(basket, one), one).startsWith(
                "Kontext des Forschungsmodells: 1 Token laut seiner Bindung, zu klein zum Bemessen; "));

        // a whole run says it before the outline
        Heard heard = finishedRun(folderWorkspace("workspace-start"), new Counting(), false);
        List<String> lines = new ArrayList<String>(heard.lines);
        int start = lines.indexOf("Kontext des Forschungsmodells: unbekannt; Fragen und Belegprüfung bemessen ihre "
                + "Aufrufe nach der Voreinstellung von 8.192 Tokens. " + rule);
        assertTrue(lines.toString(), start > 0 && lines.get(start - 1).startsWith("Korb: "));
    }

    @Test
    public void capacityContextAndModelComeFromTheSlotThePlatformResolvesTheResearchRoleTo() {
        // the port's view lists the slots the user sees: phase.research, not the evidence judge's sub-slot
        ModelHandle local = ModelHandle.of("gemma4:12b");
        ModelHandle small = ModelHandle.of("gemma4:e2b");
        ResourceSnapshot view = new ResourceSnapshot(Instant.EPOCH, null, Arrays.asList(
                new SlotBinding(ModelSlot.of("default"), "ollama", small, 4096, "gemma4:e2b"),
                new SlotBinding(ModelSlot.of("phase.research"), "ollama", local, 16384, "gemma4:12b")),
                Arrays.asList(new ModelCapacity("ollama", small, 4, 0, 0),
                        new ModelCapacity("ollama", local, 2, 0, 0)), null, false);
        assertEquals("phase.research", BookRunJob.Models.resolved(view, EvidenceBundleJudge.ROLE.getSlot())
                .getSlot().getName());
        BookRunJob.Models models = BookRunJob.Models.onPort(port(view), ScriptedBookRun.vectors());
        assertEquals(2, models.getCapacity());
        assertEquals(16384, models.getContextTokens());
        assertEquals("the identity of the bound model, not the slot's name", local.getToken(),
                models.getBoundResearchModel());

        // only default is bound: the chain ends there
        ResourceSnapshot onlyDefault = new ResourceSnapshot(Instant.EPOCH, null, Arrays.asList(
                new SlotBinding(ModelSlot.of("default"), "ollama", small, 4096, "gemma4:e2b")),
                Arrays.asList(new ModelCapacity("ollama", small, 1, 0, 0)), null, false);
        models = BookRunJob.Models.onPort(port(onlyDefault), ScriptedBookRun.vectors());
        assertEquals(1, models.getCapacity());
        assertEquals(4096, models.getContextTokens());
        assertEquals(small.getToken(), models.getBoundResearchModel());

        // nothing bound, or a port that cannot tell: one call at a time, the components' own context
        models = BookRunJob.Models.onPort(port(new ResourceSnapshot(Instant.EPOCH, null, null, null, null, false)),
                ScriptedBookRun.vectors());
        assertEquals(1, models.getCapacity());
        assertEquals(0, models.getContextTokens());
        assertEquals("", models.getBoundResearchModel());
        models = BookRunJob.Models.onPort(port(null), ScriptedBookRun.vectors());
        assertEquals(1, models.getCapacity());
        assertEquals(0, models.getContextTokens());
        assertEquals("", models.getBoundResearchModel());
        assertNull("no port, no models", BookRunJob.Models.onPort(null, ScriptedBookRun.vectors()));
        assertNull("no embedding model, no models", BookRunJob.Models.onPort(port(view), null));
    }

    /** A model port that only reports its resources. */
    private static ModelPort port(final ResourceSnapshot view) {
        return (ModelPort) Proxy.newProxyInstance(ModelPort.class.getClassLoader(), new Class<?>[]{ModelPort.class},
                (proxy, method, args) -> {
                    if ("resources".equals(method.getName())) {
                        return view;
                    }
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test
    public void theSettingsOfTheAppAreLedByTheMissionWithTheCapacityAndContextOfTheModel() throws Exception {
        WorkspaceBasket basket = WorkspaceBasket.read(workspace(), "de");
        MainModelChat model = ScriptedBookRun.model();

        // the report of a run says them: the context of the model sizes the bundles, a run led by the basket has
        // no calls per question
        BookRun.Settings ofModel = BookRunJob.settings(basket, new BookRunJob.Models(model, model, null,
                ScriptedBookRun.vectors(), 2, 32768));
        assertEquals(32768, ofModel.getBundleContextTokens());
        assertEquals("\nEinstellungen des Laufs\n- Vom Auftrag geführt (Gliederung und Fragen aus Auftrag und "
                + "Weidezaun). Belegprüfung je Frage in Runden: zuerst die nächsten Passagen, die 2 Aufrufe im "
                + "Kontext fassen, dann je Runde ein weiterer Aufruf mit noch nicht geprüften Texten, bis die Frage 6 "
                + "direkte Belege aus 3 Quellen "
                + "(eine davon der ersten oder zweiten Stufe) hat, höchstens 6 Aufrufe je Frage; gefragt in Aufrufen "
                + "mit begrenzter Antwort. Kontext, nach dem die Bündel der Belegprüfung bemessen sind: 32768 "
                + "Tokens.\n", BookRunJob.settingsReport(ofModel));
        assertEquals("\nEinstellungen des Laufs\n- Vom Auftrag geführt (Gliederung und Fragen aus Auftrag und "
                + "Weidezaun). Belegprüfung je Frage: die nächsten Passagen, die 2 Aufrufe im Kontext fassen, "
                + "gefragt in Aufrufen mit begrenzter Antwort; keine weiteren Runden. Gezählt wird, ob eine Frage 6 "
                + "direkte Belege aus 3 Quellen (eine davon der ersten oder zweiten Stufe) hat. Kontext, nach dem die "
                + "Bündel der Belegprüfung bemessen sind: 32768 Tokens.\n", BookRunJob.settingsReport(
                ofModel.withEvidenceRounds(EvidenceRounds.none())));
        // a run led by the basket reads a group question's passages whole; the questions the mission demands read
        // like those of a run led by the mission, so the rule is named for them
        assertEquals("\nEinstellungen des Laufs\n- Vom Korb geführt (Fragen aus den Gruppen der Passagen, je Frage "
                + "die Passagen ihrer Gruppe ganz geprüft). Für die vom Auftrag verlangten Fragen: Belegprüfung je "
                + "Frage in Runden: zuerst die nächsten Passagen, die 2 Aufrufe im Kontext fassen, dann je Runde ein "
                + "weiterer Aufruf mit noch nicht geprüften Texten, bis die Frage 6 direkte Belege aus 3 Quellen (eine "
                + "davon der ersten oder zweiten Stufe) hat, höchstens 6 Aufrufe je Frage; gefragt in Aufrufen mit "
                + "begrenzter Antwort. Kontext, nach dem die Bündel der Belegprüfung bemessen sind: 32768 Tokens.\n",
                BookRunJob.settingsReport(ofModel.withMissionLed(false)));
        // one call and a rule of one: the German says it in the singular
        assertEquals("Belegprüfung je Frage in Runden: zuerst die nächsten Passagen, die ein Aufruf im Kontext fasst, "
                + "dann je Runde ein weiterer Aufruf mit noch nicht geprüften Texten, bis die Frage einen direkten "
                + "Beleg aus einer Quelle der ersten Stufe hat, höchstens 4 Aufrufe je Frage; gefragt in Aufrufen mit "
                + "begrenzter Antwort.", new EvidenceRounds(4, 1, 1, 1).describe(1));
        assertEquals("Belegprüfung je Frage: die nächsten Passagen, die ein Aufruf im Kontext fasst, gefragt in "
                + "Aufrufen mit begrenzter Antwort; keine weiteren Runden. Gezählt wird, ob eine Frage 2 direkte "
                + "Belege aus 2 Quellen hat.", new EvidenceRounds(0, 2, 2, 3).describe(1));

        BookRun.Settings settings = BookRunJob.settings(basket, new BookRunJob.Models(model, model, null,
                ScriptedBookRun.vectors(), 0, 16384));
        assertTrue(settings.isMissionLed());

        assertEquals("at least one call at a time", 1, new BookRunJob.Models(model, model, null,
                ScriptedBookRun.vectors(), 0, 0).getCapacity());
        assertEquals("no more than the components take", BookRunJob.MAX_CAPACITY, new BookRunJob.Models(model, model,
                null, ScriptedBookRun.vectors(), 64, 0).getCapacity());
        // a context too small to size a bundle, or unknown, leaves the components their default instead of failing
        assertTrue(BookRunJob.settings(basket, new BookRunJob.Models(model, model, null, ScriptedBookRun.vectors(),
                4, 512)).isMissionLed());
    }
}
