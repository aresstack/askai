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
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.PortMainModelChat;
import com.aresstack.askai.research.store.ResearchProjectContext;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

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
                + "einer Quelle stammen: 14 (im Buch unter „Offene Fragen“ genannt)\n",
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
                + "sucht Quellen dafür; du gibst die Funde frei, dann schreibt /start-book-run neu.",
                BookRunJob.gapsLine(lines));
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

        assertEquals("\nSätze, die nicht im Buch stehen\n- Geschrieben, aber nicht gedruckt: 3 Sätze, davon 2 nicht "
                + "gedeckt und 1 gedeckt, aber mit dem nicht gedeckten Satz davor entfernt, auf den er "
                + "zurückverweist. Die Zahlen des Auftragsberichts oben (Länge, Themen, Fragen) zählen diese Sätze "
                + "mit.\n", BookRunJob.unprintedReport(Arrays.asList(section, failed)));
        assertEquals("printed also with 0: a missing line would read as not looked for",
                "\nSätze, die nicht im Buch stehen\n- Geschrieben, aber nicht gedruckt: 0 Sätze.\n",
                BookRunJob.unprintedReport(Collections.singletonList(failed)));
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
        assertTrue(book, book.startsWith("# " + ScriptedBookRun.TITLE + "\n\nDieses Buch ist aus "));
        assertTrue(book, book.contains("\n\n## Inhalt\n\n- 1 Anlage und Nutzung\n"));
        assertTrue("the sources carry the titles and addresses of the workspace", book.contains(
                "[1] Regenwasser im Haus nutzen. ") && book.contains("<https://wasserratgeber.example/"));
        assertTrue(book, book.contains("## Offene Fragen\n") && book.contains("- " + ScriptedBookRun.UNANSWERED));

        String questions = read(new File(out, "fragen.md"));
        assertTrue(questions, questions.startsWith("# Fragen des Buchs: " + ScriptedBookRun.TITLE + "\n\n"
                + "7 Fragen aus dem Auftrag: 6 beantwortet, 0 nur mit Hinweisen, 0 offen, 1 mit "
                + "Nachrecherchebedarf.\n\n## Beantwortet\n\n- F001 "));
        assertTrue("an answered question names its section and how many sources its direct evidence has",
                questions.contains(" → Abschnitt „Aufbau der Anlage“, direkte Belege aus 1 Quelle\n"));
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
                && report.contains("\n- Unter den 60 nächsten Passagen einer Frage wurden die der besseren "
                + "Quellenart zuerst geprüft; die Hälfte jeder Prüfung blieb den nächsten Passagen gleich welcher "
                + "Quellenart.\n"));
        assertFalse("nothing was said twice, so nothing is listed as taken out", report.contains("Doppelte Aussagen"));
        assertFalse("no passage of this basket announces a date", report.contains("Veraltete Passagen"));
        assertTrue("what the sections hold and the book does not print is counted: " + report, report.contains(
                "\nSätze, die nicht im Buch stehen\n- Geschrieben, aber nicht gedruckt: "));
        // what decides how much the run read stands in the report, not only in the figures
        assertTrue(report, report.contains("\nEinstellungen des Laufs\n- Vom Auftrag geführt (Gliederung und Fragen "
                + "aus Auftrag und Weidezaun). Aufrufe der Belegprüfung je Frage: 2. Kontext, nach dem die Bündel "
                + "der Belegprüfung bemessen sind: " + EvidenceBundleJudge.Options.defaults().getContextTokens()
                + " Tokens.\n\nBelege nach Art der Quelle\n- "));

        JsonObject json = JsonParser.parseString(read(new File(out, "ergebnis.json"))).getAsJsonObject();
        JsonObject run = json.getAsJsonObject("lauf");
        assertTrue("led by the mission", run.get("auftragsgefuehrt").getAsBoolean());
        assertEquals("two calls of the evidence check per question since the second real book",
                BookRunJob.EVIDENCE_CALLS, run.get("belegAufrufe").getAsInt());
        assertEquals(2, BookRunJob.EVIDENCE_CALLS);
        assertEquals(1, run.get("kapazitaet").getAsInt());
        assertTrue("all three are on unless switched off", run.get("quellenrang").getAsBoolean()
                && run.get("doppelteEntfernen").getAsBoolean() && run.get("veralteteAuslassen").getAsBoolean());
        assertEquals(0, json.getAsJsonObject("buch").get("doppelteSaetzeEntfernt").getAsInt());
        assertEquals(0, json.getAsJsonObject("korb").get("passagenVeraltet").getAsInt());
        // what the export counted while it made the book reaches the report and the figures
        int single = json.getAsJsonObject("buch").get("fragenAusEinerQuelle").getAsInt();
        int listed = 0;
        int block = book.indexOf("Diese Fragen beantwortet das Buch aus nur einer Quelle:\n\n");
        assertTrue(book, block >= 0);
        for (String line : book.substring(block).split("\n\n")[1].split("\n")) {
            listed += line.startsWith("- ") ? 1 : 0;
        }
        assertTrue("the question on the parts of the plant at least", single >= 1);
        assertEquals("as many as the book lists", listed, single);
        assertEquals("no percentage of one source in this book", 0, json.getAsJsonObject("buch")
                .get("prozentangabenMitQuellenzusatz").getAsInt());
        assertFalse(book, book.contains("(Angabe von "));
        assertTrue(report, report.endsWith(BookRunJob.singleSourceReport(0, single)));
        assertEquals("one number asked for: both bounds are the target", ScriptedBookRun.TARGET_WORDS,
                json.get("verlangtMinWoerter").getAsInt());
        assertEquals(ScriptedBookRun.TARGET_WORDS, json.get("verlangtMaxWoerter").getAsInt());
        assertEquals("the question on the parts of the plant has one source", 1, json.getAsJsonArray("fragen")
                .get(0).getAsJsonObject().get("belegtQuellen").getAsInt());
        JsonObject tiers = json.getAsJsonObject("buch").getAsJsonObject("belegeNachQuellenrang");
        assertTrue(tiers.toString(), tiers.get("direkteBelege").getAsInt() > 0);
        assertEquals(tiers.get("direkteBelege").getAsInt(), tiers.get("rang1").getAsInt()
                + tiers.get("rang2").getAsInt() + tiers.get("rang3").getAsInt());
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

        String text = outcome.getText();
        assertTrue(text, text.startsWith("Buchlauf abgeschlossen: „" + ScriptedBookRun.TITLE + "“\nBuch: "
                + new File(out, "buch.md").getAbsolutePath() + "\nUmfang: " + words + " Wörter in 6 Abschnitten, "
                + cited + " zitierte Quellen von 7 im Korb.\nFragen: 6 beantwortet, 0 nur mit Hinweisen, 0 offen, "
                + "1 mit Nachrecherchebedarf.\nModellaufrufe: " + json.get("aufrufe").getAsInt()
                + ", davon 1 fehlgeschlagen. Dauer: "));
        // the last line offers the follow-up research for what the run left open, counted by its own rule
        assertTrue(text, text.endsWith("ergebnis.json (Kennzahlen).\nNachrecherche: 1 Frage ohne direkten Beleg, 3 "
                + "Fragen aus nur einer Quelle. /research-book-gaps sucht Quellen dafür; du gibst die Funde frei, dann "
                + "schreibt /start-book-run neu."));
        OpenQuestions.Result open = OpenQuestions.read(project.getProjectDirectory());
        assertEquals(1, open.count(OpenQuestions.Kind.OHNE_BELEG));
        assertEquals(3, open.count(OpenQuestions.Kind.EINE_QUELLE));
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
        for (String name : new String[]{"buch.md", "fragen.md", "bericht.txt", "ergebnis.json"}) {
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

        assertNull(job.start(project, "de", ScriptedBookRun.models(silent), heard));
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
        assertEquals("nothing else was put into the folder", 4, out.list().length);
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

        // a service that stays down is still given up on: three calls in a row, each with both its repeats
        AtomicInteger downCalls = new AtomicInteger();
        run = new BookRunJob.Run(ScriptedBookRun.models(answering(downCalls, DOWN)), new ArrayList<Long>()::add,
                line -> {
                });
        for (int i = 0; i < 5; i++) {
            assertFalse(run.research.complete(ASK, 0.3, 512).isOk());
        }
        assertEquals("three calls with two repeats each, then two made once", 3 * 3 + 2, downCalls.get());
        assertEquals(3, run.givenUp.get());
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
                + "(Auftragsbericht), ergebnis.json (Kennzahlen)."));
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
        assertEquals(4, files(beside).size());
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

    @Test
    public void capacityAndContextComeFromTheSlotThePlatformResolvesTheResearchRoleTo() {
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

        // only default is bound: the chain ends there
        ResourceSnapshot onlyDefault = new ResourceSnapshot(Instant.EPOCH, null, Arrays.asList(
                new SlotBinding(ModelSlot.of("default"), "ollama", small, 4096, "gemma4:e2b")),
                Arrays.asList(new ModelCapacity("ollama", small, 1, 0, 0)), null, false);
        models = BookRunJob.Models.onPort(port(onlyDefault), ScriptedBookRun.vectors());
        assertEquals(1, models.getCapacity());
        assertEquals(4096, models.getContextTokens());

        // nothing bound, or a port that cannot tell: one call at a time, the components' own context
        models = BookRunJob.Models.onPort(port(new ResourceSnapshot(Instant.EPOCH, null, null, null, null, false)),
                ScriptedBookRun.vectors());
        assertEquals(1, models.getCapacity());
        assertEquals(0, models.getContextTokens());
        models = BookRunJob.Models.onPort(port(null), ScriptedBookRun.vectors());
        assertEquals(1, models.getCapacity());
        assertEquals(0, models.getContextTokens());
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
                + "Weidezaun). Aufrufe der Belegprüfung je Frage: 2. Kontext, nach dem die Bündel der Belegprüfung "
                + "bemessen sind: 32768 Tokens.\n", BookRunJob.settingsReport(ofModel));
        assertEquals("\nEinstellungen des Laufs\n- Vom Korb geführt (Fragen aus den Gruppen der Passagen); die Zahl "
                + "der Aufrufe der Belegprüfung je Frage gilt hier nicht. Kontext, nach dem die Bündel der "
                + "Belegprüfung bemessen sind: 32768 Tokens.\n", BookRunJob.settingsReport(
                ofModel.withMissionLed(false)));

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
