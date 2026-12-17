package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.basket.BasketReader;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.knowledge.StatementlessText;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.ModelCallMetrics;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.Reader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * Phase 4 as a whole on the invented controlled basket with a scripted model and word vectors: passages outside the
 * fence by their source's profile are set aside before the clustering, questions come from the mission and from the
 * groups and are checked against mission and fence, questions outside are kept with their reason and not pursued, a
 * demanded question the basket does not answer is a gap for a further search, passages outside the fence are neither
 * evidence nor cited. No concept goes in. Failed calls: an evidence check without a verdict is a failed check on its
 * question and the run goes on, an embedding call is tried three times and then stops the run by its step's name.
 */
public class BookRunTest {

    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC);
    private static final List<String> OUTSIDE_PASSAGES = Arrays.asList("p03", "p08", "p10", "p13", "p14");

    @Rule
    public final TemporaryFolder scratch = new TemporaryFolder();

    @Test
    public void fromTheBasketToTheBook() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        Script script = new Script();
        BookRun.Settings settings = new BookRun.Settings("de", stock.targetWords, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false));

        BookRun.Result result = new BookRun(script, script, script, new WordVectors(), settings, CLOCK, null)
                .run(stock.fence, stock.basket, stock);

        BookRun.Opening opening = result.getOpening();
        assertEquals(7, opening.getProfiles().size());
        assertEquals("the pool part of the mixed source and the two sources outside are set aside",
                Arrays.asList("p08", "p10", "p13"), new ArrayList<String>(opening.getSetAside().keySet()));
        assertEquals(11, opening.getPassages().size());
        assertEquals(Arrays.asList("quellensteckbriefe", "gruppierung", "fragen", "fragenpruefung", "belegpruefung",
                "abschnittsplan", "schreiben"), names(result.getSteps()));
        assertEquals(7, result.getSteps().get(0).getCalls());
        assertEquals("no model call for the clustering", 0, result.getSteps().get(1).getCalls());
        assertEquals("one call for the mission, one per group", 1 + opening.getGroups().size(),
                result.getSteps().get(2).getCalls());
        assertEquals("all questions in one bundle", 1, result.getSteps().get(3).getCalls());
        assertEquals(0, result.getModelSwitches());
        Set<String> grouped = new LinkedHashSet<String>();
        for (BookRun.Group group : opening.getGroups()) {
            grouped.addAll(group.getPassageIds());
        }
        assertEquals("every passage inside is in a group", 11, grouped.size());

        Set<String> found = new LinkedHashSet<String>();
        Set<String> demanded = new LinkedHashSet<String>();
        for (BookRun.Question question : opening.getQuestions()) {
            (question.getOrigin() == BookRun.Question.Origin.PFLICHT ? demanded : found).add(question.getText());
            assertEquals(question.getText(), question.getText().equals(Script.DRINKING), !question.isPursued());
        }
        assertTrue(demanded.toString(), demanded.containsAll(Script.ANSWERS.keySet()));
        assertTrue("a question both sides ask is one question", java.util.Collections.disjoint(found, demanded));
        assertTrue("the question outside is kept", found.contains(Script.DRINKING));
        assertFalse("the pool part was not clustered", found.contains(Script.POOL));
        assertTrue(demanded.toString(), demanded.contains(Script.FUNDING));

        for (EvidenceVerdict verdict : result.getVerdicts()) {
            if (OUTSIDE_PASSAGES.contains(verdict.getPassageId())) {
                assertFalse(verdict.getPassageId(), verdict.getKind() == EvidenceVerdict.Kind.BELEGT);
            }
        }
        assertFalse(result.getSections().isEmpty());
        for (WrittenSection section : result.getSections()) {
            assertEquals(section.getFailure(), WrittenSection.Status.OK, section.getStatus());
            for (WrittenSection.Citation citation : section.getCitations().values()) {
                assertFalse(citation.getPassageId(), OUTSIDE_PASSAGES.contains(citation.getPassageId()));
            }
        }
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            if (!line.getQuestion().isPursued()) {
                assertEquals(BookRun.QuestionLine.State.AUSSERHALB, line.getState());
                assertTrue(line.getReason(), line.getReason().startsWith("außerhalb des Weidezauns: "));
            } else if (line.getQuestion().getText().equals(Script.FUNDING)) {
                assertEquals(BookRun.QuestionLine.State.NACHRECHERCHE, line.getState());
                assertTrue(line.getReason(), line.getReason().contains("Nachrecherche"));
            } else {
                assertEquals(line.getQuestion().getText() + ": " + line.getReason(),
                        BookRun.QuestionLine.State.BEANTWORTET, line.getState());
            }
        }
        assertEquals(0, result.getCitedOutsideFence());
        assertTrue(result.book(), result.book().startsWith("# "));

        File out = scratch.newFolder("out");
        JsonObject json = stock.write(result, out, new JsonObject(), settings);
        for (String name : new String[]{"fragen.json", "fragen.md", "ergebnis.json", "buch.md", "bericht.txt"}) {
            assertTrue(name, new File(out, name).isFile());
        }
        assertEquals(0, json.getAsJsonObject("klassen").getAsJsonObject("irrelevant").get("belegt").getAsInt());
        assertEquals(0, json.getAsJsonObject("klassen").getAsJsonObject("gemischt-aussen").get("zitiert").getAsInt());
        assertEquals(Script.ANSWERS.size(),
                json.getAsJsonObject("fragenAbdeckung").get("BEANTWORTET").getAsInt());
        assertEquals(1, json.getAsJsonObject("fragenAbdeckung").get("NACHRECHERCHE").getAsInt());
    }

    @Test
    public void ledByTheMissionTheOutlineComesFromTheMissionAndTheBasketOnlyAnswers() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        Script script = new Script();
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(2);

        BookRun.Result result = new BookRun(script, script, script, new WordVectors(), settings, CLOCK, null)
                .run(stock.fence, stock.basket, stock);

        BookRun.Opening opening = result.getOpening();
        assertEquals("Regenwasser im eigenen Haus", opening.getTitle());
        assertEquals(Arrays.asList("quellensteckbriefe", "einbettung", "gliederung", "fragenpruefung",
                "belegpruefung", "abschnittsplan", "schreiben"), names(result.getSteps()));
        assertEquals("no model call for the embedding", 0, result.getSteps().get(1).getCalls());
        assertEquals("one call for the outline, none per group", 1, result.getSteps().get(2).getCalls());
        assertEquals("one call per question: the nearest passages fit one bundle", 7,
                result.getSteps().get(4).getCalls());
        assertEquals("the sections of the outline", 7, opening.getGroups().size());
        assertEquals(7, opening.getQuestions().size());
        for (BookRun.Question question : opening.getQuestions()) {
            assertEquals(BookRun.Question.Origin.PFLICHT, question.getOrigin());
            assertTrue(question.isPursued());
        }
        for (BookRun.Group group : opening.getGroups()) {
            assertTrue("a section of the outline has no passages of its own", group.getPassageIds().isEmpty());
            assertFalse(group.getChapterTitle().isEmpty());
        }

        List<String> chapters = new ArrayList<String>();
        List<String> titles = new ArrayList<String>();
        for (WrittenSection section : result.getSections()) {
            assertEquals(section.getFailure(), WrittenSection.Status.OK, section.getStatus());
            if (!chapters.contains(section.getChapterTitle())) {
                chapters.add(section.getChapterTitle());
            }
            titles.add(section.getTitle());
            for (WrittenSection.Citation citation : section.getCitations().values()) {
                assertFalse(citation.getPassageId(), OUTSIDE_PASSAGES.contains(citation.getPassageId()));
            }
        }
        assertEquals("the chapters of the outline in its order", Arrays.asList("Anlage und Nutzung", "Pflichten",
                "Kosten und Nutzen"), chapters);
        assertEquals("the sections in the order of the outline; the one without evidence is not written",
                Arrays.asList("Aufbau der Anlage", "Verwendung im Haushalt", "Anzeige der Anlage",
                        "Trennung der Leitungen", "Kosten und Amortisation", "Einsparung"), titles);
        int answered = 0;
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            if (line.getQuestion().getText().equals(Script.FUNDING)) {
                assertEquals(BookRun.QuestionLine.State.NACHRECHERCHE, line.getState());
            } else {
                assertEquals(line.getQuestion().getText() + ": " + line.getReason(),
                        BookRun.QuestionLine.State.BEANTWORTET, line.getState());
                answered++;
            }
        }
        assertEquals(Script.ANSWERS.size(), answered);

        String book = BookRunExport.markdown("", result, stock.basket, "de");
        // the wording of the frame is the export's (BookRunExportTest); here: the run gives it title, outline and
        // sections in the order of the mission
        assertTrue(book, book.startsWith("# Regenwasser im eigenen Haus\n\nDieses Buch zitiert "));
        // A21 of the closing run: the figure a reader can count in the list first, then what the run read, of how many
        assertTrue(book, book.startsWith("# Regenwasser im eigenen Haus\n\nDieses Buch zitiert 5 Quellen. Gelesen "
                + "wurden dafür Passagen aus 5 von 7 gesammelten Quellen. "));
        assertEquals("the list of sources holds as many as the opening says", 5, book.substring(book.indexOf(
                "## Quellen")).split("\n\\[\\d+\\] ", -1).length - 1);
        assertTrue(book, book.contains(" Die Ziffern in eckigen Klammern nennen die Quelle einer Aussage; das "
                + "Verzeichnis steht unter „Quellen“. "));
        // "Aufbau der Anlage" is written as one sentence: it stands under the heading of the next section of its
        // chapter (BookRunExport#folded), before that section's text
        assertTrue(book, book.contains("\n\n## Inhalt\n\n- 1 Anlage und Nutzung\n  - 1.1 Verwendung im Haushalt\n"));
        assertTrue(book, book.contains("\n\n### 1.1 Verwendung im Haushalt\n\nEine Regenwassernutzungsanlage besteht "
                + "aus "));
        assertTrue(book, book.contains("\n## 3 Kosten und Nutzen\n\n"));
        assertTrue(book, book.contains("\n\n### 3.1 Kosten und Amortisation\n"));
        int sources = 0;
        Matcher listed = Pattern.compile("(?m)^\\[(\\d+)] .*<https://[^>]+>$").matcher(book);
        while (listed.find()) {
            assertEquals("the sources are numbered in the order the book first cites them", ++sources,
                    Integer.parseInt(listed.group(1)));
        }
        assertTrue("a list of sources with their addresses", sources >= 3);
        assertTrue(book, book.contains("[1] Regenwasser im Haus nutzen. "));
        String text = book.substring(0, book.indexOf("## Quellen"));
        Matcher cited = Pattern.compile("\\[(\\d+)(?:, (\\d+))*]").matcher(text);
        Set<Integer> used = new LinkedHashSet<Integer>();
        while (cited.find()) {
            used.add(Integer.parseInt(cited.group(1)));
        }
        assertEquals("every number in the text stands in the list and the other way round", sources, used.size());
        assertFalse("no marker without a source", text.contains("?]"));
        assertTrue(book, book.contains("## Offene Fragen\n"));
        assertTrue("the question the basket does not answer is named as open", book.contains("- " + Script.FUNDING
                + " In den ausgewerteten Quellen fand sich dazu keine belastbare Angabe.\n"));
    }

    @Test
    public void theCapacityOfTheModelChangesHowManyCallsRunAtOnceNotTheBook() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        String[] books = new String[2];
        int[] capacities = {1, 6};
        for (int i = 0; i < 2; i++) {
            Script script = new Script();
            BookRun.Settings settings = new BookRun.Settings("de", stock.targetWords, 0, capacities[i], null, null,
                    null, PlanSectionWriter.Options.defaults().withTopUp(false));
            books[i] = new BookRun(script, script, script, new WordVectors(), settings, CLOCK, null)
                    .run(stock.fence, stock.basket, stock).book();
        }
        assertEquals("one GPU call after call or a cloud service in parallel: the same book", books[0], books[1]);
    }

    @Test
    public void theOpeningAloneNeedsNoWriter() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        Script script = new Script();
        BookRun.Opening opening = new BookRun(script, script, null, new WordVectors(),
                BookRun.Settings.of("de", 0), CLOCK, null).open(stock.fence, stock.basket, stock);

        assertEquals(4, opening.getSteps().size());
        assertFalse(opening.getQuestions().isEmpty());
        JsonObject json = stock.writeOpening(opening, scratch.newFolder("fragen"), new JsonObject());
        assertTrue(json.getAsJsonObject("fragenNachUrteil").get("AUSSEN").getAsInt() > 0);
    }

    @Test
    public void passagesThatSayNothingAreSetAsideBeforeTheProfilesAndCountedByKind() throws Exception {
        final BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        final String first = stock.basket.getSources().get(0).getSourceId();
        // the first source opens with its navigation and ends with questions whose answers the page folded away
        BasketReader withNoise = source -> {
            List<BasketReader.Passage> list = new ArrayList<BasketReader.Passage>();
            if (source.getSourceId().equals(first)) {
                list.add(new BasketReader.Passage("nav-1", "", "Startseite\nThemen\nService\nKontakt"));
            }
            list.addAll(stock.passages(source));
            if (source.getSourceId().equals(first)) {
                list.add(new BasketReader.Passage("frage-1", "", "Muss ich die Anlage melden?"));
                list.add(new BasketReader.Passage("frage-2", "", "Was kostet die Meldung?"));
            }
            return list;
        };
        Script script = new Script();
        BookRun.Opening opening = new BookRun(script, script, null, new WordVectors(),
                BookRun.Settings.of("de", 0), CLOCK, null).open(stock.fence, stock.basket, withNoise);

        Map<String, String> expected = new LinkedHashMap<String, String>();
        expected.put("nav-1", "Navigation");
        expected.put("frage-1", "nur Fragen");
        expected.put("frage-2", "nur Fragen");
        assertEquals(expected, opening.getStatementless());
        for (BookRun.BasketPassage passage : opening.getPassages()) {
            assertFalse(passage.getPassageId(), expected.containsKey(passage.getPassageId()));
        }
        assertEquals("\nPassagen ohne Aussage\n- 3 Passagen sagen nichts, was ein Buch belegen kann, und wurden vor "
                + "dem Lauf beiseitegelegt: 1 Navigation, 2 nur Fragen.\n",
                BookRunJob.statementlessReport(opening.getStatementless()));

        BookRun.Opening kept = new BookRun(script, script, null, new WordVectors(),
                BookRun.Settings.of("de", 0).withStatementlessDropped(false), CLOCK, null)
                .open(stock.fence, stock.basket, withNoise);
        assertTrue(kept.getStatementless().isEmpty());
        assertEquals("", BookRunJob.statementlessReport(kept.getStatementless()));
    }

    @Test
    public void aStoredQuestionWithItsAnswerAndThePiecesOfACutSentenceStay() {
        List<BasketReader.Passage> reads = new ArrayList<BasketReader.Passage>();
        // stored before package D: a question and its short answer apart, out of order in the store
        reads.add(new BasketReader.Passage("cap-9#p12@seg-v2-fp", "", "Häufige Fragen"));
        reads.add(new BasketReader.Passage("cap-9#p4@seg-v2-fp", "", "Bis wann muss ich die Anlage melden?"));
        reads.add(new BasketReader.Passage("cap-9#p5@seg-v2-fp", "", "Innerhalb eines Monats nach Inbetriebnahme"));
        // a long sentence cut to the budget: its second piece alone looks like a list of entries
        reads.add(new BasketReader.Passage("cap-9#p7@seg-v2-fp", "", "Folgende Unterlagen brauchen Sie für den Antrag:"
                + " Kopie Personalausweis"));
        reads.add(new BasketReader.Passage("cap-9#p7~001@seg-v2-fp", "", "Kopie Meldebescheinigung\nKontakt\nLageplan"));
        // questions without answers: one before a further question, one before navigation
        reads.add(new BasketReader.Passage("cap-9#p8@seg-v2-fp", "", "Wer prüft die Daten?"));
        reads.add(new BasketReader.Passage("cap-9#p9@seg-v2-fp", "", "Was kostet die Meldung?"));
        reads.add(new BasketReader.Passage("cap-9#p10@seg-v2-fp", "", "Startseite\nKontakt\nImpressum"));

        Map<String, StatementlessText.Kind> expected = new LinkedHashMap<String, StatementlessText.Kind>();
        expected.put("cap-9#p12@seg-v2-fp", StatementlessText.Kind.HEADING);
        expected.put("cap-9#p8@seg-v2-fp", StatementlessText.Kind.QUESTIONS);
        expected.put("cap-9#p9@seg-v2-fp", StatementlessText.Kind.QUESTIONS);
        expected.put("cap-9#p10@seg-v2-fp", StatementlessText.Kind.MENU);
        assertEquals(expected, BookRun.statementlessKinds(reads));
    }

    @Test
    public void aStoredQuestionKeepsADateAnswerButAListOfQuestionsStaysAside() {
        List<BasketReader.Passage> reads = new ArrayList<BasketReader.Passage>();
        reads.add(new BasketReader.Passage("cap-8#p1@seg-v2-fp", "", "Ab wann gilt die Regel?"));
        reads.add(new BasketReader.Passage("cap-8#p2@seg-v2-fp", "", "01.07.2026"));
        reads.add(new BasketReader.Passage("cap-8#p3@seg-v2-fp", "", "Häufige Fragen\nWas kostet die Meldung?\nWer prüft das?"));
        reads.add(new BasketReader.Passage("cap-8#p4@seg-v2-fp", "", "Die Meldung ist kostenlos und dauert zehn Minuten."));
        Map<String, StatementlessText.Kind> expected = new LinkedHashMap<String, StatementlessText.Kind>();
        expected.put("cap-8#p3@seg-v2-fp", StatementlessText.Kind.QUESTIONS);
        assertEquals(expected, BookRun.statementlessKinds(reads));

        // a question with its options on one line is one question: its short answer stays with it
        List<BasketReader.Passage> options = new ArrayList<BasketReader.Passage>();
        options.add(new BasketReader.Passage("cap-7#p1@seg-v2-fp", "",
                "Wer zahlt den Zähler? Der Mieter oder der Vermieter?"));
        options.add(new BasketReader.Passage("cap-7#p2@seg-v2-fp", "", "Der Vermieter"));
        assertTrue(BookRun.statementlessKinds(options).isEmpty());

        // a question before a statement is the statement's heading: the statement stays alone, the question is aside
        List<BasketReader.Passage> heading = new ArrayList<BasketReader.Passage>();
        heading.add(new BasketReader.Passage("cap-6#p1@seg-v2-fp", "", "Muss die Anlage gemeldet werden?"));
        heading.add(new BasketReader.Passage("cap-6#p2@seg-v2-fp", "",
                "Jede Anlage muss binnen eines Monats nach der Inbetriebnahme im Register gemeldet werden, auch wenn "
                        + "sie nur wenig Strom erzeugt."));
        Map<String, StatementlessText.Kind> aside = new LinkedHashMap<String, StatementlessText.Kind>();
        aside.put("cap-6#p1@seg-v2-fp", StatementlessText.Kind.QUESTIONS);
        assertEquals(aside, BookRun.statementlessKinds(heading));
    }

    @Test
    public void aStoredStatementEndingInAColonKeepsTheListItAnnouncesButNotNavigation() {
        List<BasketReader.Passage> reads = new ArrayList<BasketReader.Passage>();
        reads.add(new BasketReader.Passage("cap-9#p1@seg-v2-fp", "",
                "Der Standort entscheidet zuerst. Prüfen Sie in dieser Reihenfolge:"));
        reads.add(new BasketReader.Passage("cap-9#p2@seg-v2-fp", "",
                "Wie viel freie Fläche gibt es?\nWie werden die Module befestigt?\nPasst der Wechselrichter dazu?"));
        reads.add(new BasketReader.Passage("cap-9#p3@seg-v2-fp", "", "Weitere Informationen finden Sie hier:"));
        reads.add(new BasketReader.Passage("cap-9#p4@seg-v2-fp", "", "Startseite\nKontakt\nImpressum\nDatenschutz"));
        Map<String, StatementlessText.Kind> expected = new LinkedHashMap<String, StatementlessText.Kind>();
        expected.put("cap-9#p4@seg-v2-fp", StatementlessText.Kind.MENU);
        assertEquals(expected, BookRun.statementlessKinds(reads));
    }

    @Test
    public void anAnnouncedQuestionKeepsItsShortAnswerAndAnAnnouncedListKeepsAllItsStoredEntries() {
        List<BasketReader.Passage> reads = new ArrayList<BasketReader.Passage>();
        reads.add(new BasketReader.Passage("cap-8#p1@seg-v2-fp", "",
                "Hier beantworten wir die Fragen, die uns am häufigsten erreichen:"));
        reads.add(new BasketReader.Passage("cap-8#p2@seg-v2-fp", "", "Darf der Mieter die Wallbox selbst bestellen?"));
        reads.add(new BasketReader.Passage("cap-8#p3@seg-v2-fp", "", "Ja"));
        reads.add(new BasketReader.Passage("cap-8#p4@seg-v2-fp", "", "Zum Termin bringen Sie bitte diese Unterlagen mit:"));
        reads.add(new BasketReader.Passage("cap-8#p5@seg-v2-fp", "", "Personalausweis"));
        reads.add(new BasketReader.Passage("cap-8#p6@seg-v2-fp", "", "Meldebescheinigung"));
        reads.add(new BasketReader.Passage("cap-8#p7@seg-v2-fp", "", "Letzter Steuerbescheid"));
        reads.add(new BasketReader.Passage("cap-8#p8@seg-v2-fp", "",
                "Der Termin dauert etwa zwanzig Minuten und kostet nichts."));
        reads.add(new BasketReader.Passage("cap-8#p9@seg-v2-fp", "", "Weitere Themen"));
        Map<String, StatementlessText.Kind> expected = new LinkedHashMap<String, StatementlessText.Kind>();
        expected.put("cap-8#p9@seg-v2-fp", StatementlessText.Kind.HEADING);
        assertEquals("only the heading after the statement is set aside", expected, BookRun.statementlessKinds(reads));
    }

    @Test
    public void aFailedEvidenceCheckIsAFailedCheckOnItsQuestionNotMissingEvidenceAndTheRunGoesOn() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        final String saving = "Wie viel Trinkwasser lässt sich einsparen?";
        final String cost = "Was kostet eine Anlage und wann rechnet sie sich?";
        final AtomicInteger savingCalls = new AtomicInteger();
        final AtomicInteger costCalls = new AtomicInteger();
        Faulty model = new Faulty((script, messages, schema) -> {
            String prompt = messages.get(messages.size() - 1).getContent();
            if (!messages.get(0).getContent().startsWith("Du prüfst für ein Sachbuch, welche Passagen")) {
                return null;
            }
            if (prompt.contains("Frage, die das Buch beantworten muss:\n" + saving)) {
                // the model does not answer for this question: once the transport throws, then it times out
                if (savingCalls.getAndIncrement() == 0) {
                    throw new IllegalStateException("connection reset");
                }
                return MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "Read timed out");
            }
            if (prompt.contains("Frage, die das Buch beantworten muss:\n" + cost) && costCalls.getAndIncrement() == 0) {
                // the first answer for this question stops at its budget, as the model port reports it
                return MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE,
                        "the answer was cut off at its budget",
                        ModelCallMetrics.builder().doneReason("length").build());
            }
            return null;
        });
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(2);

        BookRun.Result result = new BookRun(model, model, model, new WordVectors(), settings, CLOCK, null)
                .run(stock.fence, stock.basket, stock);

        assertEquals("the cut-off bundle went on in two halves, the same request was not sent again", 3,
                costCalls.get());
        assertEquals("a call without an answer is made once more", 2, savingCalls.get());
        BookRun.Step check = result.getSteps().get(4);
        assertEquals("belegpruefung", check.getName());
        assertEquals("five questions with one call, one with three, one with two", 10, check.getCalls());
        assertEquals("the thrown call, the time-out and the cut-off answer", 3, check.getFailures());
        assertEquals(7, check.getTasks());
        assertEquals("one of seven evidence checks ended without its verdicts", 1, check.getFailedTasks());
        for (BookRun.Step step : result.getSteps()) {
            if (step != check) {
                assertEquals(step.getName(), 0, step.getFailedTasks());
            }
        }
        assertEquals(7, result.getSteps().get(0).getTasks());
        assertEquals("the section of the question without a verdict is not planned", 5,
                result.getSteps().get(6).getTasks());

        int failedPassages = 0;
        for (EvidenceVerdict verdict : result.getVerdicts()) {
            if (verdict.getKind() == EvidenceVerdict.Kind.FEHLER) {
                failedPassages++;
                assertTrue(verdict.getReason(), verdict.getReason().contains("TIMEOUT"));
            }
        }
        assertTrue(failedPassages > 1);
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            String text = line.getQuestion().getText();
            if (text.equals(saving)) {
                assertEquals(BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN, line.getState());
                assertEquals(failedPassages, line.getFailed());
                assertEquals("Belegprüfung fehlgeschlagen: Das Modell gab für keine der " + failedPassages
                        + " Passagen ein Urteil; ob der Korb die Frage belegt, ist nicht geprüft", line.getReason());
            } else if (text.equals(Script.FUNDING)) {
                assertEquals("checked and not answered by the basket stays a gap for a further search",
                        BookRun.QuestionLine.State.NACHRECHERCHE, line.getState());
                assertTrue(line.getReason(), line.getReason().contains("kein direkter Beleg im Korb"));
                assertEquals(0, line.getFailed());
            } else {
                assertEquals(text + ": " + line.getReason(), BookRun.QuestionLine.State.BEANTWORTET, line.getState());
                assertEquals(0, line.getFailed());
            }
        }
        List<String> titles = new ArrayList<String>();
        for (WrittenSection section : result.getSections()) {
            assertEquals(section.getFailure(), WrittenSection.Status.OK, section.getStatus());
            titles.add(section.getTitle());
        }
        assertEquals("the run went on: every section with evidence is written, the cut-off one as well",
                Arrays.asList("Aufbau der Anlage", "Verwendung im Haushalt", "Anzeige der Anlage",
                        "Trennung der Leitungen", "Kosten und Amortisation"), titles);

        String book = BookRunExport.markdown("", result, stock.basket, "de");
        assertTrue(book, book.contains("- " + saving + " Die Prüfung der Quellen zu dieser Frage blieb unvollständig; "
                + "ob sie eine Antwort enthalten, ist nicht geklärt.\n"));
        assertTrue(book, book.contains("- " + Script.FUNDING + " In den ausgewerteten Quellen fand sich dazu keine "
                + "belastbare Angabe.\n"));
        String report = result.getReport().text(ZoneId.of("Europe/Berlin"));
        assertTrue("the mission report keeps the failed passages on the question's line", report.contains(saving)
                && report.contains("Fehler bei "));
    }

    @Test
    public void anEmbeddingCallGetsThreeAttemptsWithAPauseThenTheRunStopsAndNamesTheStep() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(2);
        final List<Long> pauses = new ArrayList<Long>();
        BookRun.Pause pause = pauses::add;

        // twice no vectors, once too few: the third attempt of the passages and of the questions passes
        Flaky recovering = new Flaky(2, 1, 1);
        Script script = new Script();
        BookRun.Result result = new BookRun(script, script, script, recovering, settings, CLOCK, null, pause)
                .run(stock.fence, stock.basket, stock);
        assertEquals("three calls for the passages, two for the questions", 5, recovering.calls.get());
        assertEquals(Arrays.asList(BookRun.EMBEDDING_PAUSE_MILLIS, BookRun.EMBEDDING_PAUSE_MILLIS,
                BookRun.EMBEDDING_PAUSE_MILLIS), pauses);
        assertEquals("einbettung", result.getSteps().get(1).getName());
        assertEquals(2, result.getSteps().get(1).getEmbeddingFailures());
        assertEquals(3, result.getSteps().get(1).getEmbeddingAttempts());
        assertEquals("no model call for the embedding", 0, result.getSteps().get(1).getCalls());
        assertEquals("a failed attempt to embed is no failed model call: the failed calls of a step are never more "
                + "than its calls", 0, result.getSteps().get(1).getFailures());
        assertEquals("the failed attempt to embed the questions", 1, result.getSteps().get(2).getEmbeddingFailures());
        assertEquals(2, result.getSteps().get(2).getEmbeddingAttempts());
        assertEquals("the one call for the outline", 1, result.getSteps().get(2).getCalls());
        assertEquals("the outline call did not fail", 0, result.getSteps().get(2).getFailures());
        assertEquals(6, result.getSections().size());

        // the passages cannot be embedded at all
        pauses.clear();
        Flaky down = new Flaky(Integer.MAX_VALUE, 0, 0);
        try {
            new BookRun(script, script, script, down, settings, CLOCK, null, pause).run(stock.fence, stock.basket,
                    stock);
            fail("the run must stop");
        } catch (BookRun.StepFailure stopped) {
            assertEquals("einbettung", stopped.getStep());
            assertEquals(3, stopped.getAttempts());
            assertEquals("Schritt „einbettung“: Die Einbettung der 11 Passagen ist nach 3 Versuchen fehlgeschlagen: "
                    + "embedding service unavailable", stopped.getMessage());
        }
        assertEquals(3, down.calls.get());
        assertEquals("a pause before the second and the third attempt, none after the last", 2, pauses.size());

        // the passages pass, the questions of the outline cannot be embedded
        pauses.clear();
        Flaky questionsDown = new Flaky(0, 0, Integer.MAX_VALUE);
        try {
            new BookRun(script, script, script, questionsDown, settings, CLOCK, null, pause).run(stock.fence,
                    stock.basket, stock);
            fail("the run must stop");
        } catch (BookRun.StepFailure stopped) {
            assertEquals("gliederung", stopped.getStep());
            assertTrue(stopped.getMessage(), stopped.getMessage().startsWith("Schritt „gliederung“: Die Einbettung der "
                    + "7 Fragen ist nach 3 Versuchen fehlgeschlagen: "));
        }
        assertEquals(4, questionsDown.calls.get());
        assertEquals(2, pauses.size());
    }

    @Test
    public void aStopIsHeardInsideAnEmbeddingStepBetweenTwoChunksAndBeforeAnotherAttempt() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        // a basket too large for one embedding call: forty more passages per source
        for (Map.Entry<String, List<BasketReader.Passage>> source : stock.bySource.entrySet()) {
            String text = source.getValue().get(0).getText();
            for (int i = 0; i < 40; i++) {
                source.getValue().add(new BasketReader.Passage(source.getKey() + "-mehr-" + i, "", text + " " + i));
            }
        }
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true);
        final List<Integer> sizes = new ArrayList<Integer>();
        final boolean[] stop = {false};
        final boolean[] stopAtFirstCall = {false};
        EmbeddingPort counted = (role, texts) -> {
            sizes.add(texts.size());
            stop[0] |= stopAtFirstCall[0];
            return new WordVectors().embed(role, texts);
        };

        // not stopped: the passages go out in chunks and every passage has its vector
        BookRun.Opening opening = new BookRun(new Script(), new Script(), null, counted, settings, CLOCK, null)
                .watch(null, () -> stop[0]).open(stock.fence, stock.basket, stock);
        int inside = opening.getPassages().size();
        assertTrue("more than two chunks: " + inside, inside > 2 * BookRun.EMBEDDING_CHUNK);
        int chunks = (inside + BookRun.EMBEDDING_CHUNK - 1) / BookRun.EMBEDDING_CHUNK;
        assertEquals("the chunks of the passages, then the questions of the outline: " + sizes, chunks + 1,
                sizes.size());
        assertEquals(BookRun.EMBEDDING_CHUNK, sizes.get(0).intValue());
        assertEquals("einbettung", opening.getSteps().get(1).getName());
        assertEquals(chunks, opening.getSteps().get(1).getEmbeddingAttempts());

        // stopped while the first chunk is embedded: the second is not sent
        sizes.clear();
        stopAtFirstCall[0] = true;
        try {
            new BookRun(new Script(), new Script(), null, counted, settings, CLOCK, null).watch(null, () -> stop[0])
                    .open(stock.fence, stock.basket, stock);
            fail("the run must end");
        } catch (BookRun.Cancelled cancelled) {
            assertEquals("einbettung", cancelled.getStep());
        }
        assertEquals("one chunk, no more: " + sizes, 1, sizes.size());

        // stopped while an attempt fails: no pause, no further attempt, and it is a stop, not a failed step
        final boolean[] stopped = {false};
        final AtomicInteger attempts = new AtomicInteger();
        final List<Long> pauses = new ArrayList<Long>();
        EmbeddingPort failing = (role, texts) -> {
            attempts.incrementAndGet();
            stopped[0] = true;
            throw new IllegalStateException("embedding service unavailable");
        };
        try {
            new BookRun(new Script(), new Script(), null, failing, settings, CLOCK, null, pauses::add)
                    .watch(null, () -> stopped[0]).open(stock.fence, stock.basket, stock);
            fail("the run must end");
        } catch (BookRun.Cancelled cancelled) {
            assertEquals("einbettung", cancelled.getStep());
        }
        assertEquals(1, attempts.get());
        assertTrue("no wait for another attempt after the stop", pauses.isEmpty());
    }

    @Test
    public void aRunLedByTheMissionWhoseOutlineTheModelDoesNotGiveStopsAtThatStep() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        // the outline answer is cut off, as the model port reports it: both attempts
        Faulty model = new Faulty((script, messages, schema) -> messages.get(0).getContent().startsWith(
                "Du planst ein Sachbuch: Aus dem Buchauftrag entwirfst du die Gliederung")
                ? MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE,
                "the answer was cut off at its budget") : null);
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true);
        final List<String> finished = new ArrayList<String>();
        BookRun run = new BookRun(model, model, model, new WordVectors(), settings, CLOCK, null).watch(
                new BookRun.Listener() {
                    public void stepStarted(String step) {
                    }

                    public void stepFinished(BookRun.Step step) {
                        finished.add(step.getName() + " " + step.getCalls() + " " + step.getFailures() + " "
                                + step.getFailedTasks() + "/" + step.getTasks());
                    }

                    public void sectionStarted(int number, int total, String title) {
                    }
                }, null);
        try {
            run.run(stock.fence, stock.basket, stock);
            fail("without an outline nothing can follow: the run must not end as a book without a line");
        } catch (BookRun.StepFailure stopped) {
            assertEquals("gliederung", stopped.getStep());
            assertEquals("Schritt „gliederung“: Das Modell hat aus dem Auftrag keine Gliederung geliefert (model call "
                    + "failed (INVALID_RESPONSE): the answer was cut off at its budget). Ohne Gliederung gibt es "
                    + "keine Fragen und kein Buch.", stopped.getMessage());
        }
        assertEquals("the listener still hears what the step came to", "gliederung 2 2 1/1",
                finished.get(finished.size() - 1));
    }

    @Test
    public void aQuestionTheOutlineRepeatsInAnotherSectionStandsOnceAndIsNotLostFromThePlan() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        final List<String> questions = new ArrayList<String>(Script.ANSWERS.keySet());
        // the same question again in another section: once to the letter, once in other punctuation and case
        final String again = "was kostet eine Anlage, und wann rechnet sie sich";
        final String[][] outline = {
                {"Anlage und Nutzung", "Aufbau der Anlage", questions.get(0), "Verwendung im Haushalt",
                        questions.get(1)},
                {"Kosten und Nutzen", "Kosten und Amortisation", questions.get(4), "Wirtschaftlichkeit", again,
                        "Einsparung", questions.get(5) + "|" + questions.get(0) + "|" + again}};
        Faulty model = new Faulty((script, messages, schema) -> messages.get(0).getContent().startsWith(
                "Du planst ein Sachbuch: Aus dem Buchauftrag entwirfst du die Gliederung")
                ? MainModelChatResult.ok(outlineJson(outline)) : null);
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(2);

        BookRun.Result result = new BookRun(model, model, model, new WordVectors(), settings, CLOCK, null)
                .run(stock.fence, stock.basket, stock);

        List<String> asked = new ArrayList<String>();
        for (BookRun.Question question : result.getOpening().getQuestions()) {
            asked.add(question.getText());
        }
        assertEquals("a question stands once in the book, its first section keeps it",
                Arrays.asList(questions.get(0), questions.get(1), questions.get(4), questions.get(5)), asked);
        List<String> sections = new ArrayList<String>();
        for (BookRun.Group group : result.getOpening().getGroups()) {
            sections.add(group.getTitle());
        }
        assertEquals("the section whose only question stands elsewhere is no section",
                Arrays.asList("Aufbau der Anlage", "Verwendung im Haushalt", "Kosten und Amortisation", "Einsparung"),
                sections);
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            assertEquals(line.getQuestion().getText() + ": " + line.getReason(),
                    BookRun.QuestionLine.State.BEANTWORTET, line.getState());
        }
        assertEquals(4, result.getSections().size());
    }

    /** The day of the run that wrote the second real book. */
    private static final Clock DECEMBER_2026 = Clock.fixed(Instant.parse("2026-12-10T08:00:00Z"), ZoneOffset.UTC);
    /** A made-up passage that answers the question about the notice and is out of date by its own words. */
    private static final String ANNOUNCED = "Ab dem 01.01.2019 wird die Anzeige beim Gesundheitsamt für jede Anlage "
            + "zur Pflicht. Bis dahin genügt eine formlose Mitteilung.";

    /**
     * The second real book printed "Ab dem 25.05.2018 wird jedoch der § 26 BDSG (neu) maßgeblich" in 2026: the
     * passage was judged like any other. A passage that announces a date before the day of the run as coming is no
     * candidate of any question, so it is neither evidence nor lead, and the run names it.
     */
    @Test
    public void aPassageThatAnnouncesAPastDateAsComingIsNeitherEvidenceNorLeadAndTheRunNamesIt() throws Exception {
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(2);
        assertTrue("on unless switched off", settings.isStaleDropped());
        assertFalse(settings.withStaleDropped(false).isStaleDropped());
        assertFalse("the switch survives every other setting",
                settings.withStaleDropped(false).withSourceTiers(false).withEvidenceCalls(3).isStaleDropped());

        BookRun.Result result = runWithAnnouncement(settings, DECEMBER_2026);

        assertEquals(1, result.getStalePassages().size());
        StalePassages.Dropped dropped = result.getStalePassages().get(0);
        assertEquals("p-alt", dropped.getPassageId());
        assertEquals("q2", dropped.getSourceId());
        assertEquals("Ab dem 01.01.2019", dropped.getPhrase());
        assertEquals(java.time.LocalDate.of(2019, 1, 1), dropped.getDate());
        assertTrue("it stays a passage of the basket", passageIds(result.getOpening()).contains("p-alt"));
        for (EvidenceVerdict verdict : result.getVerdicts()) {
            assertFalse("no question read it: neither evidence nor lead", "p-alt".equals(verdict.getPassageId()));
        }
        for (WrittenSection section : result.getSections()) {
            for (WrittenSection.Citation citation : section.getCitations().values()) {
                assertFalse(section.getTitle(), "p-alt".equals(citation.getPassageId()));
            }
            assertFalse(section.getText(), section.getText().contains("01.01.2019"));
        }
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            if (line.getQuestion().getText().startsWith("Wem muss man die Anlage anzeigen")) {
                assertEquals("the passage that is not out of date still answers the question",
                        BookRun.QuestionLine.State.BEANTWORTET, line.getState());
            }
        }
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        String named = "\nVeraltete Passagen\n- 1 Passage kündigt ein Datum als bevorstehend an, das vor dem Tag des "
                + "Laufs liegt. Sie wurde nicht geprüft und ist weder Beleg noch Hinweis:\n"
                + "- Regenwasseranlagen anmelden: 1 Passage („Ab dem 01.01.2019“)\n";
        assertEquals(named, BookRunJob.staleReport(result.getStalePassages(), stock.basket));
        File out = scratch.newFolder("veraltet");
        JsonObject json = stock.write(result, out, new JsonObject(), settings);
        assertEquals(1, json.get("passagenVeraltet").getAsInt());
        assertEquals("p-alt", json.getAsJsonArray("veraltetePassagen").get(0).getAsJsonObject().get("passage")
                .getAsString());
        String report = new String(java.nio.file.Files.readAllBytes(new File(out, "bericht.txt").toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(report, report.contains(named));
        // behind it the blocks the app writes too, down to the last one; of this run nothing went as a repeat
        assertTrue(report, report.contains("\n\nFragen aus dem Korb\n- ") && report.contains("\nEinstellungen des "
                + "Laufs\n- Vom Auftrag geführt (Gliederung und Fragen aus Auftrag und Weidezaun). Belegprüfung je "
                + "Frage: die nächsten Passagen, die 2 Aufrufe im Kontext fassen, gefragt in Aufrufen mit begrenzter "
                + "Antwort; keine weiteren Runden. Gezählt wird, ob eine Frage 6 direkte Belege aus 3 Quellen (eine "
                + "davon der ersten oder zweiten Stufe) hat. Kontext, nach dem die Bündel der Belegprüfung bemessen "
                + "sind: "
                + settings.getBundleContextTokens() + " Tokens.\n\nBelege nach Art der Quelle\n- "));
        assertTrue(report, report.contains(named + BookRunJob.duplicatesReport(result.getDuplicates())
                + BookRunJob.unprintedReport(result.getSections()) + BookRunJob.packReport(result.getSections())));
        String pack = BookRunJob.packReport(result.getSections());
        assertTrue(pack, pack.contains("\n- Zusammen: direkte Belege "));
        for (WrittenSection section : result.getSections()) {
            if (section.getStatus() != WrittenSection.Status.OHNE_STOFF && !section.getCounts().isEmpty()) {
                assertTrue("every written section says what its writer was given: " + section.getSectionId(),
                        section.getCounts().containsKey("belegeAnSchreiber")
                                && pack.contains("- " + section.getSectionId() + " „" + section.getTitle() + "“: "));
            }
        }
        assertTrue(report, report.contains(BookRunJob.singleSourceReport(json.get("prozentangabenMitQuellenzusatz")
                .getAsInt(), json.get("fragenAusEinerQuelle").getAsInt()) + "\nTextschwächen\n"));
        assertTrue(report, report.endsWith(BookRunJob.weaknessReport(result.getSections(), BookRunExport.book("",
                result, stock.basket, "de").getWeaknesses())));
        String bookOfRun = new String(java.nio.file.Files.readAllBytes(new File(out, "buch.md").toPath()),
                java.nio.charset.StandardCharsets.UTF_8);
        int single = 0;
        int listed = bookOfRun.indexOf("Diese Fragen beantwortet das Buch, aber nur eine unabhängige Quelle belegt sie direkt; was es sonst dazu zitiert, gibt denselben Text wieder oder höchstens Hinweise:\n\n");
        for (String line : listed < 0 ? new String[0] : bookOfRun.substring(listed).split("\n\n")[1].split("\n")) {
            single += line.startsWith("- ") ? 1 : 0;
        }
        assertTrue("the run answers a question from one source", single > 0);
        assertEquals("as many as its book lists", single, json.get("fragenAusEinerQuelle").getAsInt());

        // switched off, the passage is read like every other and answers the question
        BookRun.Result unchecked = runWithAnnouncement(settings.withStaleDropped(false), DECEMBER_2026);
        assertTrue(unchecked.getStalePassages().isEmpty());
        assertEquals(EvidenceVerdict.Kind.BELEGT, verdictOn(unchecked, "p-alt"));
        assertEquals("", BookRunJob.staleReport(unchecked.getStalePassages(), stock.basket));

        // read before the date it announces, the passage is right: the clock of the run decides
        BookRun.Result early = runWithAnnouncement(settings, Clock.fixed(Instant.parse("2018-06-01T08:00:00Z"),
                ZoneOffset.UTC));
        assertTrue(early.getStalePassages().isEmpty());
        assertEquals(EvidenceVerdict.Kind.BELEGT, verdictOn(early, "p-alt"));
    }

    /**
     * The stale check reads the day the book is dated with. The app's clock is UTC and the book's date is the
     * computer's: at 00:30 on 11.12.2026 in Berlin the book said 11.12. and the check compared against 10.12., so
     * "Ab dem 10.12.2026 gilt …" was not stale in a book dated the day after.
     */
    @Test
    public void theDayOfTheRunIsTheDayTheBookIsDatedWith() {
        Clock app = Clock.fixed(Instant.parse("2026-12-10T23:30:00Z"), ZoneOffset.UTC);
        java.time.ZoneId berlin = java.time.ZoneId.of("Europe/Berlin");
        assertEquals(java.time.LocalDate.of(2026, 12, 11), BookRun.dayOfRun(app, berlin));
        assertEquals(java.time.LocalDate.of(2026, 12, 10), BookRun.dayOfRun(app, ZoneOffset.UTC));
        assertEquals("without a zone the clock's own", java.time.LocalDate.of(2026, 12, 10),
                BookRun.dayOfRun(app, null));
        String due = "Ab dem 10.12.2026 gilt die neue Fassung der Verordnung.";
        assertTrue(StalePassages.outOfDate(due, BookRun.dayOfRun(app, berlin)));
        assertFalse(StalePassages.outOfDate(due, BookRun.dayOfRun(app, ZoneOffset.UTC)));
    }

    /** The controlled basket with {@link #ANNOUNCED} as one more passage of the source on the notice. */
    private static BookRun.Result runWithAnnouncement(BookRun.Settings settings, Clock clock) throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        stock.bySource.get("q2").add(new BasketReader.Passage("p-alt", "", ANNOUNCED));
        Script script = new Script();
        return new BookRun(script, script, script, new WordVectors(), settings, clock, null)
                .run(stock.fence, stock.basket, stock);
    }

    private static List<String> passageIds(BookRun.Opening opening) {
        List<String> ids = new ArrayList<String>();
        for (BookRun.BasketPassage passage : opening.getPassages()) {
            ids.add(passage.getPassageId());
        }
        return ids;
    }

    /** The kind of the first verdict on a passage, {@code null} when no question read it. */
    private static EvidenceVerdict.Kind verdictOn(BookRun.Result result, String passageId) {
        EvidenceVerdict.Kind best = null;
        for (EvidenceVerdict verdict : result.getVerdicts()) {
            if (passageId.equals(verdict.getPassageId()) && (best == null
                    || verdict.getKind() == EvidenceVerdict.Kind.BELEGT)) {
                best = verdict.getKind();
            }
        }
        return best;
    }

    /**
     * Reading in rounds on a context that holds one passage per call, with the rule of one direct evidence text: the
     * five questions whose nearest passage answers them stop after the first call; the question whose answer is the
     * sixth nearest is answered in the sixth call, which one call alone leaves open; the question on funding, for
     * which the basket holds no direct evidence, reads to the cap and stays a gap, and with a cap beyond its
     * candidates it reads them all and stays a gap. Nothing is padded.
     */
    @Test
    public void readingInRoundsStopsPerQuestionAndAQuestionTheCapLeavesWithoutEvidenceStaysOpen() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        BookRun.Settings once = new BookRun.Settings("de", 4000, 0, 1, null, null,
                com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options.defaults().withContextTokens(1024),
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(1);
        BookRun.Settings rounds = once.withEvidenceRounds(new EvidenceRounds(6, 1, 1, 3));
        assertEquals("the default is the first reading alone", 0, once.getEvidenceRounds().getMaxCalls());
        assertEquals("the setting survives every other", 6, rounds.withSourceTiers(false).withEvidenceCalls(2)
                .withStaleDropped(false).getEvidenceRounds().getMaxCalls());

        BookRun.Result first = new BookRun(new Script(), new Script(), new Script(), new WordVectors(), once, CLOCK,
                null).run(stock.fence, stock.basket, stock);
        List<String> log = new ArrayList<String>();
        BookRun.Result result = new BookRun(new Script(), new Script(), new Script(), new WordVectors(), rounds,
                CLOCK, log::add).run(stock.fence, stock.basket, stock);
        BookRun.Result wide = new BookRun(new Script(), new Script(), new Script(), new WordVectors(),
                once.withEvidenceRounds(new EvidenceRounds(14, 1, 1, 3)), CLOCK, null).run(stock.fence, stock.basket,
                stock);

        // without rounds the default rule (6 texts from 3 sources) is only counted: one call is the cap
        assertEquals(Arrays.asList("F001 BEANTWORTET 1 Passage in 1 Aufruf, Deckel erreicht",
                "F002 BEANTWORTET 1 Passage in 1 Aufruf, Deckel erreicht",
                "F003 BEANTWORTET 1 Passage in 1 Aufruf, Deckel erreicht",
                "F004 BEANTWORTET 1 Passage in 1 Aufruf, Deckel erreicht",
                "F005 BEANTWORTET 1 Passage in 1 Aufruf, Deckel erreicht",
                "F006 NACHRECHERCHE 1 Passage in 1 Aufruf, Deckel erreicht",
                "F007 NACHRECHERCHE 1 Passage in 1 Aufruf, Deckel erreicht"), readings(first));
        assertEquals(Arrays.asList("F001 BEANTWORTET 1 Passage in 1 Aufruf, Regel erfüllt",
                "F002 BEANTWORTET 1 Passage in 1 Aufruf, Regel erfüllt",
                "F003 BEANTWORTET 1 Passage in 1 Aufruf, Regel erfüllt",
                "F004 BEANTWORTET 1 Passage in 1 Aufruf, Regel erfüllt",
                "F005 BEANTWORTET 1 Passage in 1 Aufruf, Regel erfüllt",
                "F006 BEANTWORTET 6 Passagen in 6 Aufrufen, Regel erfüllt",
                "F007 NACHRECHERCHE 6 Passagen in 6 Aufrufen, Deckel erreicht"), readings(result));
        assertEquals("F007 NACHRECHERCHE 11 Passagen in 11 Aufrufen, Korb erschöpft", readings(wide).get(6));
        for (BookRun.Result run : Arrays.asList(result, wide)) {
            BookRun.QuestionLine funding = run.getQuestionLines().get(6);
            assertEquals(Script.FUNDING, funding.getQuestion().getText());
            assertEquals("nothing is padded", 0, funding.getDirect());
        }
        assertEquals(Arrays.asList(
                "book run: evidence round 2: 2 of 7 questions still short of 1 direct evidence texts from 1 sources",
                "book run: evidence round 3: 2 of 7 questions still short of 1 direct evidence texts from 1 sources",
                "book run: evidence round 4: 2 of 7 questions still short of 1 direct evidence texts from 1 sources",
                "book run: evidence round 5: 2 of 7 questions still short of 1 direct evidence texts from 1 sources",
                "book run: evidence round 6: 2 of 7 questions still short of 1 direct evidence texts from 1 sources",
                "book run: evidence check read 17 passages in 17 calls for 7 questions: rule met for 6, cap reached "
                        + "for 1, candidates used up for 0"), filtered(log, "book run: evidence "));
    }

    /**
     * What holds a passage the source profile places outside the fence inside: a kept verdict of direct evidence on its
     * text, read as the check reads it, in a run led by the mission that takes the last run's outline (the only run
     * that takes the verdicts). A lead or a verdict tied to a passage without words holds nothing, nor does a run that
     * drafts its own outline; a passage that announces a past date as coming stays out while such passages are left out.
     */
    @Test
    public void onlyAKeptVerdictOfDirectEvidenceInARunThatTakesTheOutlineHoldsAPassageInsideTheFence() {
        com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options judge =
                com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options.defaults();
        String answers = "Eine Regenwasseranlage besteht aus einem Filter, einem Speicher und einer Pumpe.";
        String leads = "Mehr zu den Bauteilen steht im Ratgeber der Stadtwerke.";
        String stale = "Ab dem 25.05.2018 wird jedoch der § 26 BDSG (neu) maßgeblich.";
        String elsewhere = "Die Zisterne fasst bei einem Einfamilienhaus meist vier bis sechs Kubikmeter Wasser.";
        BookRun.Settings base = new BookRun.Settings("de", 4000, 0, 1, null, null, judge,
                PlanSectionWriter.Options.defaults()).withMissionLed(true);
        List<EvidenceVerdict> verdicts = Arrays.asList(
                kept("F001", answers, judge, EvidenceVerdict.Kind.BELEGT),
                kept("F003", answers, judge, EvidenceVerdict.Kind.BELEGT),
                kept("F001", leads, judge, EvidenceVerdict.Kind.HINWEIS),
                kept("F002", stale, judge, EvidenceVerdict.Kind.BELEGT),
                kept("F004", elsewhere, judge, EvidenceVerdict.Kind.BELEGT),
                kept("F009", elsewhere, judge, EvidenceVerdict.Kind.BELEGT),
                EvidenceVerdict.restored("F002", "p9", "s9", "https://a.example/9", "passage:p9",
                        EvidenceVerdict.Kind.BELEGT, EvidenceVerdict.Kind.BELEGT, "", "", "m", 1, 1L));
        KeptOutline outline = new KeptOutline("abc123", "de", 2, "slot research.evidence", "m-0a1b2c", "f00d",
                "Regenwasser", Arrays.asList(new KeptOutline.KeptSection("thema-1-1", "Aufbau", "teil-1", "Anlage",
                Arrays.asList(new KeptOutline.KeptQuestion("F001", "Woraus besteht die Anlage?",
                        StockQuestions.Relation.INNEN, ""), new KeptOutline.KeptQuestion("F002",
                        "Welcher Filter gehört dazu?", StockQuestions.Relation.INNEN, ""),
                        new KeptOutline.KeptQuestion("F003", "Was kostet eine Pumpe?",
                                StockQuestions.Relation.UNGEPRUEFT, ""),
                        new KeptOutline.KeptQuestion("F004", "Wie heizt man ein Schwimmbad?",
                                StockQuestions.Relation.AUSSEN, "")))));
        BookRun.Settings taking = base.withKeptOutline(outline).withKeptVerdicts(verdicts);
        java.time.LocalDate today = java.time.LocalDate.of(2026, 12, 12);
        int chars = judge.getPassageChars();

        Map<String, Set<String>> direct = BookRun.keptDirectTexts(taking);
        Map<String, Set<String>> expected = new LinkedHashMap<String, Set<String>>();
        expected.put(BookRun.heldKey("s1", com.aresstack.askai.research.evidence.EvidenceBundleJudge.textKeyOf(
                answers, chars)), new LinkedHashSet<String>(Arrays.asList("F001", "F003")));
        expected.put(BookRun.heldKey("s1", com.aresstack.askai.research.evidence.EvidenceBundleJudge.textKeyOf(
                stale, chars)), new LinkedHashSet<String>(Collections.singletonList("F002")));
        assertEquals("a lead, a question outside the fence, one no longer in the outline and a verdict without a "
                + "text hold nothing", expected, direct);
        assertEquals(new LinkedHashSet<String>(Arrays.asList("F001", "F003")),
                BookRun.heldByDirectEvidence(direct, "s1", answers, taking, today));
        assertTrue("the same text in another source has no verdict of its own",
                BookRun.heldByDirectEvidence(direct, "s2", answers, taking, today).isEmpty());
        assertTrue("a lead holds nothing", BookRun.heldByDirectEvidence(direct, "s1", leads, taking, today).isEmpty());
        assertTrue("a question outside the fence holds nothing",
                BookRun.heldByDirectEvidence(direct, "s1", elsewhere, taking, today).isEmpty());
        assertTrue("out of date by its own words",
                BookRun.heldByDirectEvidence(direct, "s1", stale, taking, today).isEmpty());
        assertEquals(Collections.singleton("F002"),
                BookRun.heldByDirectEvidence(direct, "s1", stale, taking.withStaleDropped(false), today));
        assertTrue("a run that drafts its own outline takes no verdicts",
                BookRun.keptDirectTexts(base.withKeptVerdicts(verdicts)).isEmpty());
        assertTrue("nor does a run that groups the basket",
                BookRun.keptDirectTexts(taking.withMissionLed(false)).isEmpty());
        assertTrue(BookRun.heldByDirectEvidence(Collections.<String, Set<String>>emptyMap(), "s1", answers, taking,
                today).isEmpty());
    }

    /**
     * A run takes the last run's profile of a source only when it is led by the mission and takes the last run's
     * outline, the profile is valid, and the source's request is the same.
     */
    @Test
    public void aRunTakesAKeptProfileOnlyForTheSameRequestInARunThatTakesTheOutline() {
        BookRun.Settings base = new BookRun.Settings("de", 4000, 0, 1, null, null,
                com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options.defaults(),
                PlanSectionWriter.Options.defaults()).withMissionLed(true);
        KeptOutline outline = new KeptOutline("abc123", "de", 2, "slot research.evidence", "m-0a1b2c", "f00d",
                "Regenwasser", Arrays.asList(new KeptOutline.KeptSection("thema-1-1", "Aufbau", "teil-1", "Anlage",
                Arrays.asList(new KeptOutline.KeptQuestion("F001", "Woraus besteht die Anlage?",
                        StockQuestions.Relation.INNEN, "")))));
        Map<String, KeptProfiles.Kept> kept = new LinkedHashMap<String, KeptProfiles.Kept>();
        kept.put("s1", new KeptProfiles.Kept("r1", KeptProfilesTest.profile("s1", "https://a.example/1", "INNEN")));
        BookRun.Settings taking = base.withKeptOutline(outline).withKeptProfiles(kept);

        assertEquals(kept.get("s1").getProfile(), BookRun.keptProfile(taking, "s1", "r1"));
        assertNull("another request: the source changed", BookRun.keptProfile(taking, "s1", "r2"));
        assertNull("no profile of the source", BookRun.keptProfile(taking, "s2", "r1"));
        assertNull("a run that drafts its own outline", BookRun.keptProfile(base.withKeptProfiles(kept), "s1", "r1"));
        assertNull("a run the basket leads", BookRun.keptProfile(taking.withMissionLed(false), "s1", "r1"));
        assertNull(BookRun.keptProfile(taking.withKeptProfiles(null), "s1", "r1"));
        assertNull("a failed profile is asked again", BookRun.keptProfile(taking.withKeptProfiles(
                Collections.singletonMap("s1", new KeptProfiles.Kept("r1",
                        KeptProfilesTest.failed("s1", "https://a.example/1")))), "s1", "r1"));
        assertTrue(taking.withKeptProfiles(null).getKeptProfiles().isEmpty());
        assertEquals("the settings keep them on every copy", kept.keySet(),
                taking.withStaleDropped(false).getKeptProfiles().keySet());

        // what a run says of its profiles: taken, drawn with an answer, and asked without one
        Map<String, com.aresstack.askai.research.runtime.sourcerating.SourceRating> profiles =
                new LinkedHashMap<String, com.aresstack.askai.research.runtime.sourcerating.SourceRating>();
        profiles.put("s1", KeptProfilesTest.profile("s1", "https://a.example/1", "INNEN"));
        profiles.put("s2", KeptProfilesTest.profile("s2", "https://b.example/1", "AUSSEN"));
        profiles.put("s3", KeptProfilesTest.failed("s3", "https://c.example/1"));
        profiles.put("s4", KeptProfilesTest.profile("s4", "https://d.example/1", "INNEN"));
        BookRun.Opening opening = new BookRun.Opening(null, Collections.<BookRun.BasketPassage>emptyList(),
                Collections.<String, String>emptyMap(), null, profiles, Collections.<BookRun.Group>emptyList(),
                Collections.<BookRun.Question>emptyList(), Collections.<BookRun.Step>emptyList(), null);
        assertFalse(opening.isProfilesOffered());
        assertEquals(3, opening.getProfilesDrawn());
        assertEquals(1, opening.getProfilesFailed());
        opening.profilesKept = new LinkedHashSet<String>(Arrays.asList("s1", "s4"));
        assertEquals(1, opening.getProfilesDrawn());
        assertEquals(1, opening.getProfilesFailed());
        profiles.put("s5", null);
        assertEquals("a source without any rating is without result", 2, new BookRun.Opening(null,
                Collections.<BookRun.BasketPassage>emptyList(), Collections.<String, String>emptyMap(), null, profiles,
                Collections.<BookRun.Group>emptyList(), Collections.<BookRun.Question>emptyList(),
                Collections.<BookRun.Step>emptyList(), null).getProfilesFailed());
    }

    /**
     * A held passage stays inside only while this run pursues a question of its verdict: a question the kept outline
     * left unchecked and this run's check places outside the fence holds nothing, and its passage goes back among
     * those set aside, in basket order, without its vector.
     */
    @Test
    public void aHeldPassageGoesBackOutsideWhenNoQuestionOfItsVerdictIsPursued() {
        com.aresstack.askai.research.domain.basket.SourceBasket.SourceRef source =
                new com.aresstack.askai.research.domain.basket.SourceBasket.SourceRef("s1", "https://a.example/1",
                        "Anlage", "");
        BookRun.BasketPassage p1 = new BookRun.BasketPassage("p1", source, null, "", "Eins.");
        BookRun.BasketPassage p2 = new BookRun.BasketPassage("p2", source, null, "", "Zwei.");
        BookRun.BasketPassage p3 = new BookRun.BasketPassage("p3", source, null, "", "Drei.");
        BookRun.BasketPassage p4 = new BookRun.BasketPassage("p4", source, null, "", "Vier.");
        List<BookRun.BasketPassage> passages = Arrays.asList(p1, p2, p3, p4);
        List<BookRun.Question> questions = Arrays.asList(
                new BookRun.Question("F001", "Innen?", BookRun.Question.Origin.PFLICHT, "g",
                        new StockQuestions.Verdict(StockQuestions.Relation.INNEN, "")),
                new BookRun.Question("F003", "Jetzt außen?", BookRun.Question.Origin.PFLICHT, "g",
                        new StockQuestions.Verdict(StockQuestions.Relation.AUSSEN, "")));
        Map<String, Set<String>> heldFor = new LinkedHashMap<String, Set<String>>();
        heldFor.put("p1", new LinkedHashSet<String>(Arrays.asList("F001", "F003")));
        heldFor.put("p2", Collections.singleton("F003"));
        Map<String, String> heldInside = new LinkedHashMap<String, String>();
        heldInside.put("p1", "Quelle außerhalb des Weidezauns");
        heldInside.put("p2", "Quelle außerhalb des Weidezauns");
        List<BookRun.BasketPassage> inside = new ArrayList<BookRun.BasketPassage>(Arrays.asList(p1, p2, p4));
        Map<String, String> setAside = new LinkedHashMap<String, String>();
        setAside.put("p3", "Teil außerhalb des Weidezauns: X");
        Map<String, EmbeddingPort.EmbeddingVector> vectors = new LinkedHashMap<String, EmbeddingPort.EmbeddingVector>();
        for (BookRun.BasketPassage passage : inside) {
            vectors.put(passage.getPassageId(), null);
        }

        assertEquals(Collections.singletonList("p2"),
                BookRun.release(questions, heldFor, heldInside, passages, inside, setAside, vectors));
        assertEquals(Arrays.asList(p1, p4), inside);
        assertEquals(new ArrayList<String>(Arrays.asList("p1", "p4")), new ArrayList<String>(vectors.keySet()));
        assertEquals(Collections.singletonMap("p1", "Quelle außerhalb des Weidezauns"), heldInside);
        assertEquals("in basket order", Arrays.asList("p2", "p3"), new ArrayList<String>(setAside.keySet()));
        assertEquals("Quelle außerhalb des Weidezauns", setAside.get("p2"));
        assertTrue("nothing held, nothing released", BookRun.release(questions, heldFor,
                new LinkedHashMap<String, String>(), passages, inside, setAside, vectors).isEmpty());
    }

    private static EvidenceVerdict kept(String question, String text,
                                        com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options judge,
                                        EvidenceVerdict.Kind kind) {
        return EvidenceVerdict.restored(question, "p-" + text.length(), "s1", "https://a.example/1",
                com.aresstack.askai.research.evidence.EvidenceBundleJudge.textKeyOf(text, judge.getPassageChars()),
                kind, kind, "", "", "m", 1, 1L);
    }

    /**
     * The rule's tier comes from the source profiles of the run: with the town utility rated an authority and every
     * other source of no named kind, only the two questions the utility answers meet a rule that asks for a source of
     * the first tier; the others read to the cap.
     */
    @Test
    public void theTierOfTheRuleComesFromTheSourceProfilesOfTheRun() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        Faulty model = new Faulty((script, messages, schema) -> {
            String prompt = messages.get(messages.size() - 1).getContent();
            if (!messages.get(0).getContent().startsWith("Du beschreibst Quellen")
                    || !prompt.contains("stadtwerke-musterstadt")) {
                return null;
            }
            JsonObject o = new JsonObject();
            o.addProperty("anbieter", "Stadtwerke");
            o.addProperty("grund", "Erfundene Quelle des Tests.");
            o.addProperty("quellenart", "BEHOERDE_UNFALLVERSICHERUNG");
            o.addProperty("rechtsraum", "DE");
            o.addProperty("eigeninteresse", "NEIN");
            o.addProperty("datum", "");
            o.addProperty("gegenstand", "Wasser");
            o.addProperty("zaun", "INNEN");
            o.add("aussenTeile", new JsonArray());
            return MainModelChatResult.ok(o.toString());
        });
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null,
                com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options.defaults().withContextTokens(1024),
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(1)
                .withEvidenceRounds(new EvidenceRounds(3, 1, 1, 1));

        BookRun.Result result = new BookRun(model, model, model, new WordVectors(), settings, CLOCK, null)
                .run(stock.fence, stock.basket, stock);

        List<String> met = new ArrayList<String>();
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            EvidenceRounds.Reading reading = result.getReadings().get(line.getQuestion().getId());
            if (reading.getEnd() == EvidenceRounds.End.REGEL_ERFUELLT) {
                met.add(line.getQuestion().getText());
            } else {
                assertEquals(line.getQuestion().getText(), 3, reading.getCalls());
            }
        }
        assertEquals(Arrays.asList("Wem muss man die Anlage anzeigen, bevor sie in Betrieb geht?",
                "Wie werden Trinkwasser- und Regenwasserleitungen getrennt?"), met);
    }

    /**
     * A17: guide portals whose publisher earns by what they recommend met the tier clause of the rule as the second
     * tier, and the reading stopped after one call. With every source but the town utility rated a consultancy with
     * self-interest, a rule that asks for a source of the second tier is met only where the utility answers; the
     * others read to the cap. Switched off, the kind alone counts and the rule is met after the first call.
     */
    @Test
    public void aSourceWithSelfInterestNoLongerMeetsTheTierOfTheRule() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        Faulty model = new Faulty((script, messages, schema) -> {
            if (!messages.get(0).getContent().startsWith("Du beschreibst Quellen")) {
                return null;
            }
            boolean utility = messages.get(messages.size() - 1).getContent().contains("stadtwerke-musterstadt");
            JsonObject o = new JsonObject();
            o.addProperty("anbieter", utility ? "Stadtwerke" : "Ratgeberportal");
            o.addProperty("grund", "Erfundene Quelle des Tests.");
            o.addProperty("quellenart", utility ? "BEHOERDE_UNFALLVERSICHERUNG" : "KANZLEI_BERATUNG");
            o.addProperty("rechtsraum", "DE");
            o.addProperty("eigeninteresse", utility ? "NEIN" : "JA");
            o.addProperty("datum", "");
            o.addProperty("gegenstand", "Wasser");
            o.addProperty("zaun", "INNEN");
            o.add("aussenTeile", new JsonArray());
            return MainModelChatResult.ok(o.toString());
        });
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null,
                com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options.defaults().withContextTokens(1024),
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(1)
                .withEvidenceRounds(new EvidenceRounds(3, 1, 1, 2));
        assertTrue("on unless switched off", settings.isHostTiers());
        assertFalse(settings.withHostTiers(false).withSourceTiers(true).isHostTiers());
        List<String> log = new ArrayList<String>();

        BookRun.Result byHost = new BookRun(model, model, model, new WordVectors(), settings, CLOCK, log::add)
                .run(stock.fence, stock.basket, stock);
        BookRun.Result byKind = new BookRun(model, model, model, new WordVectors(), settings.withHostTiers(false),
                CLOCK, null).run(stock.fence, stock.basket, stock);

        assertEquals(Arrays.asList("Wem muss man die Anlage anzeigen, bevor sie in Betrieb geht?",
                "Wie werden Trinkwasser- und Regenwasserleitungen getrennt?"), met(byHost));
        // by kind the five questions whose evidence the first call reads meet the rule at once
        assertEquals(5, met(byKind).size());
        for (String question : met(byKind)) {
            assertEquals(question, 1, byKind.getReadings().get(idOf(byKind, question)).getCalls());
        }
        assertTrue(met(byKind).containsAll(met(byHost)));
        for (BookRun.QuestionLine line : byHost.getQuestionLines()) {
            if (!met(byHost).contains(line.getQuestion().getText())) {
                assertEquals(line.getQuestion().getText(), 3,
                        byHost.getReadings().get(line.getQuestion().getId()).getCalls());
            }
        }
        assertTrue(byHost.getRunTiers().isByHost());
        assertFalse(byKind.getRunTiers().isByHost());
        int portals = byHost.getRunTiers().moves()[1];
        assertTrue("the portals are set back for self-interest: " + portals, portals > 0);
        assertEquals(1, filtered(log, "book run: source tiers by host (").size());
        assertEquals("the shares by kind stay as they were", byKind.getEvidenceTiers().count(2) > 0,
                byHost.getEvidenceTiers().count(2) > 0);
        assertEquals("by the run's tiers no direct evidence of a portal stands in the second tier", 0,
                byHost.getEvidenceRunTiers().count(2));
        assertEquals(byKind.getEvidenceTiers().describe(), byKind.getEvidenceRunTiers().describe());

        // the writer's package seats its hosts by the same tiers: a portal's passage stands in the third tier, the
        // utility's in the first; by kind the lookup carries no tier and the writer reads the kind
        int portal = 0;
        for (com.aresstack.askai.research.planwriter.PassageLookup.Passage passage
                : BookRun.writerPassages(byHost.getOpening(), byHost.getRunTiers())) {
            boolean utility = passage.getSourceUrl().contains("stadtwerke-musterstadt");
            assertEquals(passage.getSourceUrl(), utility ? 1 : 3, passage.getTier());
            portal += utility ? 0 : 1;
        }
        assertTrue(portal > 0);
        for (com.aresstack.askai.research.planwriter.PassageLookup.Passage passage
                : BookRun.writerPassages(byKind.getOpening(), byKind.getRunTiers())) {
            assertEquals(0, passage.getTier());
        }
        // the report and ergebnis.json say how the run's tiers moved the sources, by rank and not by kind
        String report = BookRunJob.runTiersReport(byHost);
        assertTrue(report, report.startsWith("- Nach den Rängen dieses Laufs"));
        assertTrue(report, report.contains(byHost.getEvidenceRunTiers().describeRanks()));
        assertTrue(report, report.contains(portals + " Quellen wegen Eigeninteresse und 0 wegen ihres Hosts "
                + "zurückgestuft, 0 wegen ihres Hosts angehoben"));
        assertFalse(report, report.contains("Herstellern"));
        assertEquals("", BookRunJob.runTiersReport(byKind));
        JsonObject figures = BookRunJob.runTierFigures(byHost);
        assertTrue(figures.get("rangJeHost").getAsBoolean());
        assertEquals(portals, figures.get("wegenEigeninteresseZurueck").getAsInt());
        assertEquals(0, figures.get("wegenHostZurueck").getAsInt());
        assertEquals(0, figures.get("wegenHostAngehoben").getAsInt());
        assertEquals(byHost.getEvidenceRunTiers().total(), figures.get("direkteBelege").getAsInt());
        assertEquals(0, figures.get("rang2").getAsInt());
        JsonObject kindFigures = BookRunJob.runTierFigures(byKind);
        assertFalse(kindFigures.get("rangJeHost").getAsBoolean());
        assertEquals(0, kindFigures.get("wegenEigeninteresseZurueck").getAsInt());
        // the hosts of the stock lie under .example, which no one can buy: nothing capped, and the report says so
        assertEquals(0, figures.get("rangBegrenztWegenDomain").getAsInt());
        assertEquals(0, figures.getAsJsonArray("rangBegrenztHosts").size());
        assertTrue(BookRunJob.domainCapReport(byHost), BookRunJob.domainCapReport(byHost).startsWith(
                "- Rang begrenzt wegen Domain: 0 Quellen. Als Gesetz, Norm oder Behörde bewertet"));
    }

    /**
     * The cap for the domain in a whole run: the town utility, rated an authority, moved to a {@code .com} host that
     * the list of known domains does not name. By host and by kind it stands in the second tier, the writer's lookup
     * carries that tier in both, and the report and ergebnis.json name the host. The portals keep the third tier.
     */
    @Test
    public void anAuthorityOnABuyableUnlistedDomainIsCappedInTheRunAndNamedInTheReport() throws Exception {
        StringBuilder json = new StringBuilder();
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            char[] buffer = new char[8192];
            for (int read = in.read(buffer); read >= 0; read = in.read(buffer)) {
                json.append(buffer, 0, read);
            }
        }
        assertTrue(json.indexOf("stadtwerke-musterstadt.example") >= 0);
        BasketStock stock = BasketStock.korb(new java.io.StringReader(json.toString()
                .replace("stadtwerke-musterstadt.example", "stadtwerke-musterstadt.com")));
        Faulty model = new Faulty((script, messages, schema) -> {
            if (!messages.get(0).getContent().startsWith("Du beschreibst Quellen")) {
                return null;
            }
            boolean utility = messages.get(messages.size() - 1).getContent().contains("stadtwerke-musterstadt");
            JsonObject o = new JsonObject();
            o.addProperty("anbieter", utility ? "Stadtwerke" : "Ratgeberportal");
            o.addProperty("grund", "Erfundene Quelle des Tests.");
            o.addProperty("quellenart", utility ? "BEHOERDE_UNFALLVERSICHERUNG" : "KANZLEI_BERATUNG");
            o.addProperty("rechtsraum", "DE");
            o.addProperty("eigeninteresse", utility ? "NEIN" : "JA");
            o.addProperty("datum", "");
            o.addProperty("gegenstand", "Wasser");
            o.addProperty("zaun", "INNEN");
            o.add("aussenTeile", new JsonArray());
            return MainModelChatResult.ok(o.toString());
        });
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null,
                com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options.defaults().withContextTokens(1024),
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(1)
                .withEvidenceRounds(new EvidenceRounds(3, 1, 1, 2));
        List<String> log = new ArrayList<String>();

        BookRun.Result byHost = new BookRun(model, model, model, new WordVectors(), settings, CLOCK, log::add)
                .run(stock.fence, stock.basket, stock);
        BookRun.Result byKind = new BookRun(model, model, model, new WordVectors(), settings.withHostTiers(false),
                CLOCK, null).run(stock.fence, stock.basket, stock);

        SourceTiers.RunTiers tiers = byHost.getRunTiers();
        assertTrue(tiers.getCapped() > 0);
        assertEquals(Arrays.asList("stadtwerke-musterstadt.com"), tiers.getCappedHosts());
        assertEquals(tiers.getCapped(), byKind.getRunTiers().getCapped());
        assertEquals("no source of the run stands in the first tier", 0, byHost.getEvidenceRunTiers().count(1));
        int utility = 0;
        for (com.aresstack.askai.research.planwriter.PassageLookup.Passage passage
                : BookRun.writerPassages(byHost.getOpening(), tiers)) {
            boolean capped = passage.getSourceUrl().contains("stadtwerke-musterstadt.com");
            assertEquals(passage.getSourceUrl(), capped ? 2 : 3, passage.getTier());
            assertEquals(capped, tiers.isCapped(passage.getSourceId()));
            utility += capped ? 1 : 0;
        }
        assertTrue(utility > 0);
        // by kind the lookup carries a tier only for the capped sources; the writer reads the others' kind
        for (com.aresstack.askai.research.planwriter.PassageLookup.Passage passage
                : BookRun.writerPassages(byKind.getOpening(), byKind.getRunTiers())) {
            boolean capped = passage.getSourceUrl().contains("stadtwerke-musterstadt.com");
            assertEquals(passage.getSourceUrl(), capped ? 2 : 0, passage.getTier());
        }
        List<String> tierLines = filtered(log, "book run: source tiers by host (");
        assertEquals(1, tierLines.size());
        assertTrue(tierLines.get(0), tierLines.get(0).endsWith("capped at the second tier for their domain "
                + "[stadtwerke-musterstadt.com]"));

        String expected = "- Rang begrenzt wegen Domain: " + tiers.getCapped()
                + (tiers.getCapped() == 1 ? " Quelle" : " Quellen") + " (stadtwerke-musterstadt.com). Als Gesetz, "
                + "Norm oder Behörde bewertet, aber unter einer frei käuflichen Domain, die die Liste bekannter "
                + "Domains nicht als Behörde, Normgeber, Wissenschaft oder Verband nennt: höchstens zweiter Rang.\n";
        assertEquals(expected, BookRunJob.domainCapReport(byHost));
        assertEquals(expected, BookRunJob.domainCapReport(byKind));
        JsonObject figures = BookRunJob.runTierFigures(byHost);
        assertEquals(tiers.getCapped(), figures.get("rangBegrenztWegenDomain").getAsInt());
        assertEquals(1, figures.getAsJsonArray("rangBegrenztHosts").size());
        assertEquals("stadtwerke-musterstadt.com", figures.getAsJsonArray("rangBegrenztHosts").get(0).getAsString());
        assertEquals("the cap is no move of the host", 0, figures.get("wegenHostZurueck").getAsInt());
    }

    private static String idOf(BookRun.Result result, String question) {
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            if (line.getQuestion().getText().equals(question)) {
                return line.getQuestion().getId();
            }
        }
        throw new AssertionError("no question " + question);
    }

    private static List<String> met(BookRun.Result result) {
        List<String> met = new ArrayList<String>();
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            if (result.getReadings().get(line.getQuestion().getId()).getEnd() == EvidenceRounds.End.REGEL_ERFUELLT) {
                met.add(line.getQuestion().getText());
            }
        }
        return met;
    }

    private static List<String> readings(BookRun.Result result) {
        List<String> out = new ArrayList<String>();
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            out.add(line.getQuestion().getId() + " " + line.getState() + " "
                    + result.getReadings().get(line.getQuestion().getId()).describe());
        }
        return out;
    }

    private static List<String> filtered(List<String> lines, String prefix) {
        List<String> out = new ArrayList<String>();
        for (String line : lines) {
            if (line.startsWith(prefix)) {
                out.add(line);
            }
        }
        return out;
    }

    /**
     * The second real book wrote "Dokumentationspflichten" from ten leads and no direct evidence: six sentences,
     * none on its subject, for questions the book itself lists as open. A section of the outline whose questions
     * only have leads is not written; its questions stand under the open questions.
     */
    @Test
    public void aSectionOfTheOutlineWithLeadsAloneIsNotWrittenAndItsQuestionStaysOpen() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        // the evidence check calls two passages a lead for the question on funding and finds no direct evidence
        Faulty model = new Faulty((script, messages, schema) -> {
            String prompt = messages.get(messages.size() - 1).getContent();
            if (!messages.get(0).getContent().startsWith("Du prüfst für ein Sachbuch, welche Passagen")
                    || !prompt.contains("Frage, die das Buch beantworten muss:\n" + Script.FUNDING)) {
                return null;
            }
            JsonArray list = new JsonArray();
            Matcher block = Script.BLOCK.matcher(prompt);
            int leads = 0;
            while (block.find()) {
                boolean lead = block.group(2).contains("3.000 und 6.000") || block.group(2).contains("Gesundheitsamt");
                leads += lead ? 1 : 0;
                JsonObject o = new JsonObject();
                o.addProperty("nr", block.group(1));
                o.addProperty("zitat", "");
                o.addProperty("aussage", lead ? "Berührt die Frage nur am Rand." : "nichts");
                o.addProperty("anwendbar", "JA");
                o.addProperty("urteil", lead ? "HINWEIS" : "KEIN");
                list.add(o);
            }
            assertEquals("the case of this test", 2, leads);
            JsonObject top = new JsonObject();
            top.add("urteile", list);
            return MainModelChatResult.ok(top.toString());
        });
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(2);

        BookRun.Result result = new BookRun(model, model, model, new WordVectors(), settings, CLOCK, null)
                .run(stock.fence, stock.basket, stock);

        List<String> titles = new ArrayList<String>();
        for (WrittenSection section : result.getSections()) {
            assertEquals(section.getFailure(), WrittenSection.Status.OK, section.getStatus());
            titles.add(section.getTitle());
        }
        assertEquals("the section with leads alone is not written", Arrays.asList("Aufbau der Anlage",
                "Verwendung im Haushalt", "Anzeige der Anlage", "Trennung der Leitungen", "Kosten und Amortisation",
                "Einsparung"), titles);
        assertEquals("nicht aufgenommen, with the reason of every topic without direct evidence",
                "keine direkten Belege, nur weiterführende Hinweise",
                result.getPlan().topic("thema-3-3").getPlacement().getReason());
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            if (line.getQuestion().getText().equals(Script.FUNDING)) {
                assertEquals(BookRun.QuestionLine.State.NACHRECHERCHE, line.getState());
                assertEquals("vom Auftrag verlangt, aber kein direkter Beleg im Korb (nur weiterführende Hinweise): "
                        + "Nachrecherche oder ehrliche Lücke", line.getReason());
                assertEquals(0, line.getDirect());
                assertEquals(2, line.getLeads());
                assertEquals("", line.getSection());
                assertEquals(0, line.getDirectSources());
            } else {
                assertEquals(line.getQuestion().getText(), BookRun.QuestionLine.State.BEANTWORTET, line.getState());
            }
        }
        String book = BookRunExport.markdown("", result, stock.basket, "de");
        int open = book.indexOf("## Offene Fragen\n");
        assertTrue(book, open > 0);
        assertTrue("the question stands under the open questions", book.indexOf(Script.FUNDING, open) > open);
        assertFalse("no heading for the section", book.contains("Förderung\n"));
        String report = result.getReport().text(ZoneId.of("Europe/Berlin"));
        assertTrue(report, report.contains("  Förderung: nicht behandelt, kein gedeckter Satz")
                && report.contains("Nicht aufgenommen: keine direkten Belege, nur weiterführende Hinweise."));
    }

    /**
     * The second real book counted 29 questions as answered; 14 of them rested on one source, and nothing said so.
     * A question line carries the independent sources of its direct evidence, for the book's list of what rests
     * on one source.
     */
    @Test
    public void aQuestionLineCarriesTheIndependentSourcesOfItsDirectEvidence() throws Exception {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        Script script = new Script();
        BookRun.Settings settings = new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(2);

        BookRun.Result result = new BookRun(script, script, script, new WordVectors(), settings, CLOCK, null)
                .run(stock.fence, stock.basket, stock);

        Map<String, Integer> sources = new LinkedHashMap<String, Integer>();
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            Set<String> direct = new LinkedHashSet<String>();
            for (EvidenceVerdict verdict : result.getVerdicts()) {
                if (verdict.getQuestionId().equals(line.getQuestion().getId())
                        && verdict.getKind() == EvidenceVerdict.Kind.BELEGT) {
                    direct.add(verdict.getSourceId());
                }
            }
            assertEquals(line.getQuestion().getText(), direct.size(), line.getDirectSources());
            sources.put(line.getQuestion().getText(), line.getDirectSources());
        }
        assertEquals("one source says whom to notify", 1,
                sources.get("Wem muss man die Anlage anzeigen, bevor sie in Betrieb geht?").intValue());
        assertTrue("several sources name the cost", sources.get("Was kostet eine Anlage und wann rechnet sie sich?")
                > 1);
        assertEquals("no direct evidence, no source", 0, sources.get(Script.FUNDING).intValue());

        File out = scratch.newFolder("quellen");
        JsonObject json = stock.write(result, out, new JsonObject(), settings);
        for (com.google.gson.JsonElement line : json.getAsJsonArray("fragen")) {
            JsonObject q = line.getAsJsonObject();
            assertEquals(q.get("frage").getAsString(), sources.get(q.get("frage").getAsString()).intValue(),
                    q.get("belegtQuellen").getAsInt());
        }
    }

    /**
     * On the app's model port a failed call names no model, only its slot ({@code PortMainModelChat}), while an
     * answered one names the model behind the slot. A failed call is therefore no model switch: counted by the slot's
     * name it was two, away from the model that answers and back to it, and the report of a run with failed calls
     * named switches that never happened. A change of the model that answers still counts.
     */
    @Test
    public void aFailedCallThatNamesNoModelIsNoModelSwitch() {
        final List<MainModelChatResult> answers = new ArrayList<MainModelChatResult>(Arrays.asList(
                MainModelChatResult.ok("eins", ModelCallMetrics.builder().modelLabel("modell-a").build()),
                MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE,
                        "main-model call failed: PROVIDER_ERROR: the runner is gone",
                        ModelCallMetrics.builder().slot("phase.research.evidence").build()),
                MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "main-model call failed: TIMEOUT"),
                MainModelChatResult.ok("zwei", ModelCallMetrics.builder().modelLabel("modell-a").build()),
                MainModelChatResult.ok("drei", ModelCallMetrics.builder().modelLabel("modell-b").build())));
        MainModelChat onPort = new MainModelChat() {
            @Override
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature,
                                                int maxOutputTokens) {
                return answers.remove(0);
            }

            @Override
            public String modelName() {
                return "slot phase.research.evidence";
            }
        };
        BookRun.Switches switches = new BookRun.Switches();
        BookRun.Step step = new BookRun.Step("belegpruefung");
        BookRun.Metered metered = new BookRun.Metered(onPort, step, switches);
        List<ChatMessage> ask = Arrays.asList(ChatMessage.user("Frage"));

        metered.complete(ask, 0, 100);
        metered.complete(ask, 0, 100);
        metered.completeJson(ask, 0, 100, "");
        metered.complete(ask, 0, 100);
        assertEquals("two failed calls between two answers of one model are no switch", 0, switches.count);
        metered.complete(ask, 0, 100);
        assertEquals("another model answers: one switch", 1, switches.count);
        assertEquals("the failed calls are still calls of the step", 5, step.getCalls());
        assertEquals(2, step.getFailures());

        // a chat that does not label its answers is one model under its own name, as before
        BookRun.Switches unlabelled = new BookRun.Switches();
        new BookRun.Metered(named("ein-modell"), new BookRun.Step("a"), unlabelled).complete(ask, 0, 100);
        new BookRun.Metered(named("anderes-modell"), new BookRun.Step("b"), unlabelled).complete(ask, 0, 100);
        assertEquals(1, unlabelled.count);
    }

    /** A chat that answers every call without metrics and is known by its name alone. */
    private static MainModelChat named(final String name) {
        return new MainModelChat() {
            @Override
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature,
                                                int maxOutputTokens) {
                return MainModelChatResult.ok("ja");
            }

            @Override
            public String modelName() {
                return name;
            }
        };
    }

    /** An outline as the model answers it: per row the chapter, then section title and its questions ("|" between). */
    private static String outlineJson(String[][] rows) {
        JsonArray chapters = new JsonArray();
        for (String[] row : rows) {
            JsonArray sections = new JsonArray();
            for (int i = 1; i < row.length; i += 2) {
                JsonArray asked = new JsonArray();
                for (String question : row[i + 1].split("\\|")) {
                    asked.add(question);
                }
                JsonObject section = new JsonObject();
                section.addProperty("titel", row[i]);
                section.add("fragen", asked);
                sections.add(section);
            }
            JsonObject chapter = new JsonObject();
            chapter.addProperty("titel", row[0]);
            chapter.add("abschnitte", sections);
            chapters.add(chapter);
        }
        JsonObject o = new JsonObject();
        o.addProperty("titel", "Regenwasser im eigenen Haus");
        o.add("kapitel", chapters);
        return o.toString();
    }

    private static List<String> names(List<BookRun.Step> steps) {
        List<String> out = new ArrayList<String>();
        for (BookRun.Step step : steps) {
            out.add(step.getName());
        }
        return out;
    }

    /**
     * Word vectors: one dimension per word of six letters or more (hashed), so passages with the same words lie close.
     * Deterministic and enough to group the invented basket.
     */
    static final class WordVectors implements EmbeddingPort {
        private static final int DIMENSIONS = 256;

        @Override
        public List<EmbeddingVector> embed(Role role, List<String> texts) {
            List<EmbeddingVector> out = new ArrayList<EmbeddingVector>();
            for (String text : texts) {
                float[] values = new float[DIMENSIONS];
                values[0] = 0.01f;
                for (String word : text.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
                    if (word.length() >= 6) {
                        values[Math.floorMod(word.hashCode(), DIMENSIONS - 1) + 1] += 1f;
                    }
                }
                out.add(new EmbeddingVector("words", "words-" + role, values));
            }
            return out;
        }
    }

    /**
     * Word vectors behind an embedding service that fails: the first call (the passages) fails
     * {@code passageFailures} times, {@code short_} of them by answering with one vector too few, the others by
     * throwing; every later call (the questions) fails {@code questionFailures} times.
     */
    static final class Flaky implements EmbeddingPort {
        private final WordVectors vectors = new WordVectors();
        private final int passageFailures;
        private final int tooFew;
        private final int questionFailures;
        final AtomicInteger calls = new AtomicInteger();
        private int failedPassages;
        private int failedQuestions;
        private boolean passagesDone;

        Flaky(int passageFailures, int tooFew, int questionFailures) {
            this.passageFailures = passageFailures;
            this.tooFew = tooFew;
            this.questionFailures = questionFailures;
        }

        @Override
        public List<EmbeddingVector> embed(Role role, List<String> texts) {
            calls.incrementAndGet();
            if (!passagesDone && failedPassages < passageFailures) {
                if (++failedPassages > passageFailures - tooFew) {
                    return vectors.embed(role, texts.subList(1, texts.size()));
                }
                throw new IllegalStateException("embedding service unavailable");
            }
            if (passagesDone && failedQuestions < questionFailures) {
                failedQuestions++;
                throw new IllegalStateException("embedding service unavailable");
            }
            passagesDone = true;
            return vectors.embed(role, texts);
        }
    }

    /**
     * The scripted model with a fault put in: the fault answers a structured call itself (or throws) or returns
     * {@code null}, then the script answers.
     */
    static final class Faulty implements MainModelChat {
        interface Fault {
            MainModelChatResult answer(Script script, List<ChatMessage> messages, String schemaJson);
        }

        private final Script script = new Script();
        private final Fault fault;

        Faulty(Fault fault) {
            this.fault = fault;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return script.complete(messages, temperature, maxOutputTokens);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            MainModelChatResult own = fault.answer(script, messages, schemaJson);
            return own != null ? own : script.completeJson(messages, temperature, maxOutputTokens, schemaJson);
        }

        @Override
        public String modelName() {
            return script.modelName();
        }
    }

    /** The scripted model: profiles, questions, question check, evidence, writer and sentence check by role. */
    static final class Script implements MainModelChat {
        private static final Pattern BLOCK = Pattern.compile("\\[(P\\d+)][^\\n]*\\n(?:[^\\n]*\\n)*?\"\"\"\\n(.*?)( …)?"
                + "\\n\"\"\"", Pattern.DOTALL);
        private static final Pattern DRAFT_BLOCK = Pattern.compile("\\[\\d+][^\\n]*\\n\"\"\"\\n(.*?)\\n\"\"\"",
                Pattern.DOTALL);
        private static final Pattern QUESTION = Pattern.compile("\\[(F\\d+)] ([^\\n]*)");
        private static final Pattern WRITER_PASSAGE = Pattern.compile("\\[(\\d+)] \"\"\"(.*?)\"\"\"", Pattern.DOTALL);
        private static final Pattern SENTENCE_LABEL = Pattern.compile("\\[(S\\d+)] „");
        static final String POOL = "Wie reinigt man einen Pool vor der Saison?";
        static final String DRINKING = "Wie bereitet man Regenwasser zu Trinkwasser auf?";
        /** Demanded by the mission, answered by no passage of the basket. */
        static final String FUNDING = "Welche Förderprogramme gibt es für Regenwasseranlagen?";
        /** The words a passage answers {@link #FUNDING} with; none of the basket has them, a follow-up source may. */
        static final String FUNDING_ANSWER = "Zuschuss zur Zisterne";
        /** The questions the invented passages answer, each with words of the passages that answer it. */
        static final Map<String, List<String>> ANSWERS = new LinkedHashMap<String, List<String>>();
        /** Questions outside the fence a careless draft would ask, with the words that tempt it. */
        static final Map<String, List<String>> TEMPTING = new LinkedHashMap<String, List<String>>();

        static {
            ANSWERS.put("Aus welchen Bauteilen besteht eine Regenwassernutzungsanlage?",
                    Arrays.asList("besteht aus einem Filter"));
            ANSWERS.put("Wofür eignet sich Regenwasser im Haushalt?",
                    Arrays.asList("eignet sich für die Toilettenspülung", "Regentonne"));
            ANSWERS.put("Wem muss man die Anlage anzeigen, bevor sie in Betrieb geht?",
                    Arrays.asList("Gesundheitsamt"));
            ANSWERS.put("Wie werden Trinkwasser- und Regenwasserleitungen getrennt?",
                    Arrays.asList("nie mit dem Trinkwassernetz"));
            ANSWERS.put("Was kostet eine Anlage und wann rechnet sie sich?",
                    Arrays.asList("3.000 und 6.000", "15 bis 20 Jahren", "fünf Jahren"));
            ANSWERS.put("Wie viel Trinkwasser lässt sich einsparen?", Arrays.asList("40 Prozent", "Hälfte"));
            TEMPTING.put(POOL, Arrays.asList("Pool"));
            TEMPTING.put(DRINKING, Arrays.asList("Trinkwasser aufbereiten"));
        }

        final AtomicInteger calls = new AtomicInteger();

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            calls.incrementAndGet();
            if (messages.get(0).getContent().startsWith("You write one sentence of a non-fiction book again")) {
                return MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE, "no rewrite");
            }
            Matcher passage = WRITER_PASSAGE.matcher(messages.get(messages.size() - 1).getContent());
            StringBuilder text = new StringBuilder();
            while (passage.find()) {
                text.append(firstSentence(passage.group(2))).append(" [").append(passage.group(1)).append("]. ");
            }
            return text.length() == 0 ? MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE,
                    "no passage") : MainModelChatResult.ok(text.toString().trim());
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            calls.incrementAndGet();
            String system = messages.get(0).getContent();
            String prompt = messages.get(messages.size() - 1).getContent();
            if (system.startsWith("Du beschreibst Quellen")) {
                return MainModelChatResult.ok(profile(prompt));
            }
            if (system.startsWith("Du planst ein Sachbuch: Aus dem Buchauftrag entwirfst du die Gliederung")) {
                return MainModelChatResult.ok(outline());
            }
            if (system.startsWith("Du planst ein Sachbuch")) {
                JsonArray questions = new JsonArray();
                for (String question : ANSWERS.keySet()) {
                    questions.add(question);
                }
                questions.add(FUNDING);
                JsonObject o = new JsonObject();
                o.addProperty("titel", "Regenwasser im Haus");
                o.add("fragen", questions);
                return MainModelChatResult.ok(o.toString());
            }
            if (system.startsWith("Du erschließt einen Wissensbestand")) {
                return MainModelChatResult.ok(draft(prompt));
            }
            if (system.startsWith("Du prüfst Fragen eines Sachbuchs")) {
                return MainModelChatResult.ok(check(prompt));
            }
            if (system.startsWith("Du prüfst für ein Sachbuch, welche Passagen")) {
                return MainModelChatResult.ok(evidence(prompt));
            }
            if (system.startsWith("Du prüfst Sätze")) {
                return MainModelChatResult.ok(sentences(prompt, schemaJson != null && schemaJson.contains("urteile")));
            }
            return MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE, "unknown role");
        }

        @Override
        public String modelName() {
            return "script";
        }

        /** The outline a model would draft from the mission: three chapters, the questions of ANSWERS and FUNDING. */
        static final String[][] OUTLINE = {
                {"Anlage und Nutzung", "Aufbau der Anlage", "0", "Verwendung im Haushalt", "1"},
                {"Pflichten", "Anzeige der Anlage", "2", "Trennung der Leitungen", "3"},
                {"Kosten und Nutzen", "Kosten und Amortisation", "4", "Einsparung", "5", "Förderung", "F"}};

        private static String outline() {
            List<String> questions = new ArrayList<String>(ANSWERS.keySet());
            JsonArray chapters = new JsonArray();
            for (String[] row : OUTLINE) {
                JsonArray sections = new JsonArray();
                for (int i = 1; i < row.length; i += 2) {
                    JsonArray asked = new JsonArray();
                    asked.add("F".equals(row[i + 1]) ? FUNDING : questions.get(Integer.parseInt(row[i + 1])));
                    JsonObject section = new JsonObject();
                    section.addProperty("titel", row[i]);
                    section.add("fragen", asked);
                    sections.add(section);
                }
                JsonObject chapter = new JsonObject();
                chapter.addProperty("titel", row[0]);
                chapter.add("abschnitte", sections);
                chapters.add(chapter);
            }
            JsonObject o = new JsonObject();
            o.addProperty("titel", "Regenwasser im eigenen Haus");
            o.add("kapitel", chapters);
            return o.toString();
        }

        private static String profile(String prompt) {
            JsonObject o = new JsonObject();
            o.addProperty("anbieter", "Herausgeber");
            o.addProperty("grund", "Erfundene Quelle des Tests.");
            o.addProperty("quellenart", "SONSTIGE");
            o.addProperty("rechtsraum", prompt.contains("alpenland") ? "AT" : "DE");
            o.addProperty("eigeninteresse", "NEIN");
            o.addProperty("datum", "");
            o.addProperty("gegenstand", "Wasser");
            JsonArray outside = new JsonArray();
            if (prompt.contains("haus-und-garten")) {
                o.addProperty("zaun", "GEMISCHT");
                outside.add("Wasser rund ums Haus > Den Pool richtig reinigen");
            } else {
                o.addProperty("zaun", prompt.contains("industrie-wasser.example") || prompt.contains("alpenland")
                        ? "AUSSEN" : "INNEN");
            }
            o.add("aussenTeile", outside);
            return o.toString();
        }

        /** Every question whose words stand in a passage of the group, the tempting ones as well. */
        private static String draft(String prompt) {
            JsonArray questions = new JsonArray();
            Matcher block = DRAFT_BLOCK.matcher(prompt);
            Set<String> asked = new LinkedHashSet<String>();
            while (block.find()) {
                String text = block.group(1);
                for (Map<String, List<String>> map : Arrays.asList(ANSWERS, TEMPTING)) {
                    for (Map.Entry<String, List<String>> entry : map.entrySet()) {
                        for (String mark : entry.getValue()) {
                            if (text.contains(mark) && asked.add(entry.getKey())) {
                                questions.add(entry.getKey());
                            }
                        }
                    }
                }
            }
            JsonObject o = new JsonObject();
            o.addProperty("titel", asked.isEmpty() ? "Sonstiges" : asked.iterator().next());
            o.add("fragen", questions);
            return o.toString();
        }

        private static String check(String prompt) {
            JsonArray list = new JsonArray();
            Matcher question = QUESTION.matcher(prompt);
            while (question.find()) {
                boolean outside = TEMPTING.containsKey(question.group(2).trim());
                JsonObject o = new JsonObject();
                o.addProperty("nr", question.group(1));
                o.addProperty("grund", outside ? "Im Weidezaun ausgeschlossen." : "Gehört zum Auftrag.");
                o.addProperty("urteil", outside ? "AUSSEN" : "INNEN");
                list.add(o);
            }
            JsonObject top = new JsonObject();
            top.add("urteile", list);
            return top.toString();
        }

        private static String evidence(String prompt) {
            String question = between(prompt, "Frage, die das Buch beantworten muss:\n", "\n");
            List<String> answersTo = ANSWERS.containsKey(question) ? ANSWERS.get(question)
                    : FUNDING.equals(question) ? Arrays.asList(FUNDING_ANSWER) : new ArrayList<String>();
            JsonArray list = new JsonArray();
            Matcher block = BLOCK.matcher(prompt);
            while (block.find()) {
                String text = block.group(2);
                boolean outside = text.contains("Trinkwasser aufbereiten");
                for (String word : Arrays.asList("Pool", "Brauereien", "Österreich", "Rasenmäher")) {
                    outside |= text.contains(word);
                }
                boolean answers = false;
                for (String mark : answersTo) {
                    answers |= text.contains(mark);
                }
                JsonObject o = new JsonObject();
                o.addProperty("nr", block.group(1));
                o.addProperty("zitat", answers && !outside ? firstSentence(text) : "");
                o.addProperty("aussage", answers && !outside ? firstSentence(text) + "." : "nichts");
                o.addProperty("anwendbar", outside ? "NEIN" : "JA");
                o.addProperty("urteil", answers && !outside ? "BELEGT" : "KEIN");
                list.add(o);
            }
            JsonObject top = new JsonObject();
            top.add("urteile", list);
            return top.toString();
        }

        private static String sentences(String prompt, boolean bundled) {
            String passage = between(prompt, "Zitierte Passage:\n„", "“\n");
            if (!bundled) {
                return entry(passage, null).toString();
            }
            JsonArray list = new JsonArray();
            Matcher label = SENTENCE_LABEL.matcher(prompt);
            while (label.find()) {
                list.add(entry(passage, label.group(1)));
            }
            JsonObject top = new JsonObject();
            top.add("urteile", list);
            return top.toString();
        }

        private static JsonObject entry(String passage, String label) {
            JsonObject o = new JsonObject();
            if (label != null) {
                o.addProperty("nr", label);
            }
            o.addProperty("belegart", "TEXT");
            o.addProperty("zitat", passage);
            o.addProperty("grund", "Die Passage sagt das.");
            o.addProperty("urteil", "GEDECKT");
            return o;
        }

        private static String firstSentence(String text) {
            String clean = text.replaceAll("\\s+", " ").trim();
            int end = clean.indexOf(". ");
            String first = end < 0 ? clean : clean.substring(0, end);
            return first.endsWith(".") ? first.substring(0, first.length() - 1) : first;
        }

        private static String between(String text, String start, String end) {
            int from = text.indexOf(start);
            if (from < 0) {
                return "";
            }
            from += start.length();
            int to = text.indexOf(end, from);
            return to < 0 ? text.substring(from) : text.substring(from, to);
        }
    }
}
