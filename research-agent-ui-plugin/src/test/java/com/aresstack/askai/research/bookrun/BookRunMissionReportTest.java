package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.memory.ResearchMemory;
import com.aresstack.askai.research.memory.ResearchQuestion;
import com.aresstack.askai.research.memory.ResearchTopic;
import com.aresstack.askai.research.missionreport.MissionReport;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.writer.CitationValidator;
import org.junit.Test;

import java.io.Reader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * What a book run tells its mission report and what it reports of itself, on the invented controlled basket with the
 * scripted model of {@link BookRunTest}: the report of a run that has no concept, no later round and a target of
 * words says none of the things the report of the first real book (9.12.2026) said wrongly.
 */
public class BookRunMissionReportTest {

    private static final Clock CLOCK = Clock.fixed(Instant.ofEpochMilli(1_000_000L), ZoneOffset.UTC);
    private static final ZoneId ZONE = ZoneId.of("Europe/Berlin");

    private static BookRun.Settings settings() {
        return new BookRun.Settings("de", 4000, 0, 1, null, null, null,
                PlanSectionWriter.Options.defaults().withTopUp(false)).withMissionLed(true).withEvidenceCalls(2);
    }

    private static BasketStock stock() throws Exception {
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            return BasketStock.korb(in);
        }
    }

    @Test
    public void theReportOfARunSaysItsTargetNoConceptAndTheChaptersAsHeadings() throws Exception {
        BasketStock stock = stock();
        BookRunTest.Script script = new BookRunTest.Script();
        BookRun.Result result = new BookRun(script, script, script, new BookRunTest.WordVectors(), settings(), CLOCK,
                null).run(stock.fence, stock.basket, stock);
        MissionReport report = result.getReport();
        String text = report.text(ZONE);

        assertTrue(text, text.contains("\n  Verlangt: 4.000 Wörter. Geschrieben: "));
        assertFalse(text, text.contains("keine Länge angegeben"));
        assertFalse("the run has no concept, so the report has no list of its topics", text.contains("Konzept"));
        assertTrue(text, text.contains("\nThemen (7)\n  Kapitel der Gliederung (3): „Anlage und Nutzung“, "
                + "„Pflichten“, „Kosten und Nutzen“. Sie sind Überschriften über ihren Abschnitten und keine eigenen "
                + "Themen.\n"));
        assertFalse("no chapter is a topic nobody asked about", text.contains("noch keine Frage zu diesem Thema"));
        assertFalse(text, text.contains("  Pflichten: nicht behandelt"));
        assertFalse(text, text.contains("erneut geprüft"));
        assertTrue("the section without evidence is named with its reason", text.contains("  Förderung: nicht "
                + "behandelt, kein gedeckter Satz") && text.contains("Nicht aufgenommen: Kein Beleg gefunden."));

        // every question counts the sentences of its own section, and the report says so
        assertTrue(report.isCountedBySections());
        assertTrue(text, text.contains("Gezählt wird je Frage und je Thema im eigenen Abschnitt"));
        for (MissionReport.QuestionLine line : report.getQuestions()) {
            WrittenSection own = null;
            for (WrittenSection section : result.getSections()) {
                own = section.getSectionId().equals(line.getSectionId()) ? section : own;
            }
            if (line.getQuestion().getText().equals(BookRunTest.Script.FUNDING)) {
                assertEquals("no section in the plan", "", line.getSectionId());
                assertEquals(0, line.getCitedSentences());
                continue;
            }
            assertTrue(line.getQuestion().getText(), own != null);
            assertEquals(own.getTitle(), line.getSectionTitle());
            assertTrue(line.getQuestion().getText(), line.getCitedSentences() >= 1
                    && line.getCitedSentences() <= own.count("saetze"));
            assertTrue(text, text.contains(". Im Abschnitt „" + own.getTitle() + "“ zitiert: "));
        }

        // what the run reports of itself: where its direct evidence comes from and what it took out
        int direct = 0;
        for (EvidenceVerdict verdict : result.getVerdicts()) {
            direct += verdict.getKind() == EvidenceVerdict.Kind.BELEGT ? 1 : 0;
        }
        assertTrue(direct > 0);
        assertEquals(direct, result.getEvidenceTiers().total());
        assertEquals("the scripted profiles name no kind with a rank: nothing is lifted, nothing set back", direct,
                result.getEvidenceTiers().count(2));
        assertTrue(result.getEvidenceTiers().describe(), result.getEvidenceTiers().describe().startsWith(direct
                + " direkte Belege: 0 aus Gesetz, Behörde, Unfallversicherung und Wissenschaft (0 %), "));
        assertTrue("the sections of the scripted book repeat nothing", result.getDuplicates().isEmpty());
    }

    /**
     * The question lines against what the book prints, on the scripted run (the real runs left no verdicts to build
     * on). A sentence the sentence check left marked as not covered is not printed, so it answers no question: the
     * question is open in the book. And a question whose only sentence went as a repeat of another section says so,
     * in the words the mission report's own count ("im Abschnitt … zitiert: 0 Sätze") can be read against.
     */
    @Test
    public void aQuestionIsAnsweredOnlyByASentenceTheBookPrints() throws Exception {
        BasketStock stock = stock();
        BookRunTest.Script script = new BookRunTest.Script();
        BookRun.Result result = new BookRun(script, script, script, new BookRunTest.WordVectors(), settings(), CLOCK,
                null).run(stock.fence, stock.basket, stock);
        List<BookRun.Question> questions = result.getOpening().getQuestions();

        // the memory as the run fills it: the groups with a pursued question, the questions, the verdicts
        ResearchMemory memory = new ResearchMemory();
        Set<String> asked = new LinkedHashSet<String>();
        for (BookRun.Question question : questions) {
            if (question.isPursued()) {
                asked.add(question.getGroupId());
            }
        }
        Set<String> topics = new LinkedHashSet<String>();
        for (BookRun.Group group : result.getOpening().getGroups()) {
            if (asked.contains(group.getId()) && topics.add(group.getId())) {
                memory.addTopic(ResearchTopic.found(group.getId(), group.getTitle(), "", null, "modell", 0L)
                        .withFence(ResearchTopic.Fence.INNEN, "", "modell", 0L));
            }
        }
        for (BookRun.Question question : questions) {
            if (question.isPursued() && topics.contains(question.getGroupId())) {
                memory.addQuestion(ResearchQuestion.open(question.getId(), question.getText(), question.getGroupId(),
                        ResearchQuestion.Origin.BESTAND, 0L));
            }
        }
        for (EvidenceVerdict verdict : result.getVerdicts()) {
            memory.record(verdict);
        }
        List<BookRun.QuestionLine> lines = BookRun.questionLines(questions, memory, result.getPlan(),
                result.getSections(), result.getVerdicts(), Collections.<BookDuplicates.Dropped>emptyList());
        assertEquals("the lines of the run, made again", states(result.getQuestionLines()), states(lines));

        // an answered question, its section and the sentences of that section on its direct passages
        int at = -1;
        for (int i = 0; i < lines.size() && at < 0; i++) {
            at = lines.get(i).getState() == BookRun.QuestionLine.State.BEANTWORTET ? i : at;
        }
        assertTrue(at >= 0);
        BookRun.Question question = lines.get(at).getQuestion();
        Set<String> direct = new LinkedHashSet<String>();
        for (EvidenceVerdict verdict : result.getVerdicts()) {
            if (verdict.getQuestionId().equals(question.getId()) && verdict.getKind() == EvidenceVerdict.Kind.BELEGT) {
                direct.add(verdict.getPassageId());
            }
        }
        int where = -1;
        for (int i = 0; i < result.getSections().size(); i++) {
            where = result.getSections().get(i).getTitle().equals(lines.get(at).getSection()) ? i : where;
        }
        WrittenSection own = result.getSections().get(where);
        List<String> answering = new ArrayList<String>();
        List<String> others = new ArrayList<String>();
        Set<String> cited = new LinkedHashSet<String>();
        for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(own.getText())) {
            boolean answers = false;
            for (int marker : sentence.getCited()) {
                answers |= direct.contains(own.getCitations().get(marker).getPassageId());
            }
            (answers ? answering : others).add(sentence.getText());
            if (answers) {
                for (int marker : sentence.getCited()) {
                    cited.add(own.getCitations().get(marker).getPassageId());
                }
            }
        }
        assertFalse(answering.isEmpty());

        // the sentence check left every one of them marked as not covered: the book does not print them
        List<WrittenSection.Mark> marks = new ArrayList<WrittenSection.Mark>();
        for (String sentence : answering) {
            marks.add(new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, sentence, "NICHT_GEDECKT",
                    "die Passage sagt das nicht", false));
        }
        List<WrittenSection> uncovered = new ArrayList<WrittenSection>(result.getSections());
        uncovered.set(where, new WrittenSection(own.getSectionId(), own.getTitle(), own.getChapterTitle(),
                own.getTargetWords(), own.getStatus(), own.getFailure(), own.getText(), own.getWords(),
                new ArrayList<WrittenSection.Citation>(own.getCitations().values()), own.getGaps(), marks,
                own.getWithoutText(), own.getCounts(), own.getModel(), own.getPromptHash(), own.getVersion(),
                own.getTimeMillis(), own.getMillis()));
        BookRun.QuestionLine open = BookRun.questionLines(questions, memory, result.getPlan(), uncovered,
                result.getVerdicts(), Collections.<BookDuplicates.Dropped>emptyList()).get(at);
        assertEquals("not answered by a sentence the book leaves out", BookRun.QuestionLine.State.OFFEN,
                open.getState());
        assertEquals("", open.getSection());
        assertEquals("Abschnitt zitiert den direkten Beleg der Frage nur in Sätzen, die nicht im Buch stehen (nicht "
                + "gedeckt, ohne Quellenangabe oder mit einem solchen Satz entfernt)", open.getReason());
        List<BookRun.QuestionLine> openLines = new ArrayList<BookRun.QuestionLine>(lines);
        openLines.set(at, open);
        String printed = BookRunExport.markdown("", result.getOpening(), result.getSections(), lines, stock.basket,
                "de", ZONE, "DE");
        String book = BookRunExport.markdown("", result.getOpening(), uncovered, openLines, stock.basket, "de", ZONE,
                "DE");
        for (String sentence : answering) {
            // the sentence up to its marker: the book gives the marker its own number
            String start = sentence.substring(0, sentence.indexOf('['));
            assertTrue(sentence, printed.contains(start));
            assertFalse(sentence, book.contains(start));
        }
        assertFalse("the question was not open in the book of the run", printed.contains("- " + question.getText()
                + " Die Quellen enthalten dazu Angaben"));
        assertTrue(book, book.substring(book.indexOf("## Offene Fragen")).contains("- " + question.getText()
                + " Die Quellen enthalten dazu Angaben, der Text des Buchs greift sie aber nicht auf.\n"));

        // A18 of the closing run: the writer named its sources in words and cited none by number; the book prints
        // none of these sentences, and the question says that its section stands in the book as a gap
        StringBuilder named = new StringBuilder();
        List<WrittenSection.Mark> none = new ArrayList<WrittenSection.Mark>();
        for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(own.getText())) {
            String plain = sentence.plainText();
            named.append(named.length() == 0 ? "" : " ").append(plain);
            none.add(new WrittenSection.Mark(WrittenSection.Mark.Kind.OHNE_BELEG, plain, "", "zitiert keine Passage",
                    false));
        }
        List<WrittenSection> uncited = new ArrayList<WrittenSection>(result.getSections());
        uncited.set(where, new WrittenSection(own.getSectionId(), own.getTitle(), own.getChapterTitle(),
                own.getTargetWords(), own.getStatus(), own.getFailure(), named.toString(), own.getWords(),
                Collections.<WrittenSection.Citation>emptyList(), own.getGaps(), none, own.getWithoutText(),
                own.getCounts(), own.getModel(), own.getPromptHash(), own.getVersion(), own.getTimeMillis(),
                own.getMillis()));
        assertEquals("", BookRunExport.withoutUncovered(uncited.get(where)));
        BookRun.QuestionLine gap = BookRun.questionLines(questions, memory, result.getPlan(), uncited,
                result.getVerdicts(), Collections.<BookDuplicates.Dropped>emptyList()).get(at);
        assertEquals(BookRun.QuestionLine.State.OFFEN, gap.getState());
        assertEquals("Abschnitt geschrieben, aber ohne eine Quellenangabe, also kein Satz davon im Buch",
                gap.getReason());
        assertTrue(gap.isSectionUnprinted());
        assertFalse("a section that prints its sentences is no gap", open.isSectionUnprinted());
        List<BookRun.QuestionLine> gapLines = new ArrayList<BookRun.QuestionLine>(lines);
        gapLines.set(at, gap);
        String withGap = BookRunExport.markdown("", result.getOpening(), uncited, gapLines, stock.basket, "de", ZONE,
                "DE");
        assertTrue(withGap, withGap.substring(withGap.indexOf("## Offene Fragen")).contains("- " + question.getText()
                + " Die Quellen enthalten dazu Angaben; der Abschnitt dazu ließ sich aber nicht mit Quellenangaben "
                + "schreiben und fehlt deshalb im Buch.\n"));
        assertTrue(withGap, withGap.contains("„" + own.getTitle() + "“" + (own.getChapterTitle().isEmpty() ? ""
                : " im Kapitel „" + own.getChapterTitle() + "“") + ": Sein Text nannte zu keinem Satz eine Quelle"));

        // the same sentences taken out as repeats of another section: answered there, and the line says so
        List<String> kept = new ArrayList<String>(others);
        if (kept.isEmpty()) {
            kept.add("Die Anlage wird im folgenden Abschnitt beschrieben.");
        }
        List<WrittenSection> without = new ArrayList<WrittenSection>(result.getSections());
        without.set(where, own.withText(String.join(" ", kept), answering));
        WrittenSection other = result.getSections().get(where == 0 ? 1 : 0);
        List<BookDuplicates.Dropped> dropped = new ArrayList<BookDuplicates.Dropped>();
        for (String sentence : answering) {
            dropped.add(new BookDuplicates.Dropped(own.getSectionId(), own.getTitle(), sentence, cited,
                    other.getSectionId(), other.getTitle(), "Der frühere Satz."));
        }
        BookRun.QuestionLine elsewhere = BookRun.questionLines(questions, memory, result.getPlan(), without,
                result.getVerdicts(), dropped).get(at);
        assertEquals(BookRun.QuestionLine.State.BEANTWORTET, elsewhere.getState());
        assertEquals("answered where the sentence stands", other.getTitle(), elsewhere.getSection());
        assertEquals("im eigenen Abschnitt „" + own.getTitle() + "“ als Wiederholung entfernt, die Aussage steht in „"
                + other.getTitle() + "“", elsewhere.getReason());
        // the kept sentence cites another passage of the dropped one and none of the question's: nothing the book
        // prints answers the question, so the drop does not (a repeat needs only one shared passage)
        Set<String> withAnother = new LinkedHashSet<String>(cited);
        withAnother.add("p-nur-im-entfernten-und-im-behaltenen-satz");
        List<BookDuplicates.Dropped> beside = new ArrayList<BookDuplicates.Dropped>();
        for (String sentence : answering) {
            beside.add(new BookDuplicates.Dropped(own.getSectionId(), own.getTitle(), sentence, withAnother,
                    other.getSectionId(), other.getTitle(), "Der frühere Satz.",
                    Collections.singleton("p-nur-im-entfernten-und-im-behaltenen-satz")));
        }
        BookRun.QuestionLine notThere = BookRun.questionLines(questions, memory, result.getPlan(), without,
                result.getVerdicts(), beside).get(at);
        assertEquals(BookRun.QuestionLine.State.OFFEN, notThere.getState());
        assertEquals("", notThere.getSection());
        // without the list of what was taken out the same sections leave the question open
        assertEquals(BookRun.QuestionLine.State.OFFEN, BookRun.questionLines(questions, memory, result.getPlan(),
                without, result.getVerdicts(), Collections.<BookDuplicates.Dropped>emptyList()).get(at).getState());
    }

    private static List<BookRun.QuestionLine.State> states(List<BookRun.QuestionLine> lines) {
        List<BookRun.QuestionLine.State> states = new ArrayList<BookRun.QuestionLine.State>();
        for (BookRun.QuestionLine line : lines) {
            states.add(line.getState());
        }
        return states;
    }

    @Test
    public void aPassageWithoutAVerdictIsReportedAsThatNotAsOneCheckedAgain() throws Exception {
        BasketStock stock = stock();
        final String saving = "Wie viel Trinkwasser lässt sich einsparen?";
        BookRunTest.Faulty model = new BookRunTest.Faulty((script, messages, schema) ->
                messages.get(0).getContent().startsWith("Du prüfst für ein Sachbuch, welche Passagen")
                        && messages.get(messages.size() - 1).getContent()
                        .contains("Frage, die das Buch beantworten muss:\n" + saving)
                        ? MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "Read timed out") : null);
        BookRun.Result result = new BookRun(model, model, model, new BookRunTest.WordVectors(), settings(), CLOCK,
                null).run(stock.fence, stock.basket, stock);
        int failed = 0;
        for (EvidenceVerdict verdict : result.getVerdicts()) {
            failed += verdict.getKind() == EvidenceVerdict.Kind.FEHLER ? 1 : 0;
        }
        assertTrue(failed > 1);
        String text = result.getReport().text(ZONE);
        assertTrue(text, text.contains(" Fehler bei " + failed + " Passagen: Die Belegprüfung gab für sie kein "
                + "Urteil.\n"));
        assertFalse("no round follows a book run", text.contains("erneut geprüft"));
    }

    /**
     * The mission of the second real book (10.12.2026) asked for 20 to 30 pages and its report said "Verlangt:
     * 9.000 Wörter": the run only knew its target. The length asked for is a range where the mission gives one; the
     * plan keeps the one target it had.
     */
    @Test
    public void theReportStatesTheLengthAskedForAsARangeAndThePlanKeepsItsTarget() throws Exception {
        BookRun.Settings settings = settings();
        assertEquals("without a range both bounds are the target", 4000, settings.getRequestedMinWords());
        assertEquals(4000, settings.getRequestedMaxWords());
        BookRun.Settings ranged = settings.withRequestedWords(3000, 4500);
        assertEquals(3000, ranged.getRequestedMinWords());
        assertEquals(4500, ranged.getRequestedMaxWords());
        assertEquals("the target of the plan is not the range", 4000, ranged.getTargetWords());
        assertEquals("the range survives every other setting", 3000,
                ranged.withSourceTiers(false).withEvidenceCalls(1).withStaleDropped(false).getRequestedMinWords());
        assertEquals("bounds given the wrong way round are put in order", 3000,
                settings.withRequestedWords(4500, 3000).getRequestedMinWords());
        assertEquals("one bound alone is both", 4500, settings.withRequestedWords(0, 4500).getRequestedMinWords());

        BasketStock stock = stock();
        BookRunTest.Script script = new BookRunTest.Script();
        BookRun.Result result = new BookRun(script, script, script, new BookRunTest.WordVectors(), ranged, CLOCK,
                null).run(stock.fence, stock.basket, stock);
        String text = result.getReport().text(ZONE);
        assertTrue(text, text.contains("\n  Verlangt: 3.000 bis 4.500 Wörter. Geschrieben: "));
        assertEquals(3000, result.getReport().getRequestedMinWords());
        assertEquals(4500, result.getReport().getRequestedMaxWords());
        assertEquals("the plan is made for the target, as before", 4000, result.getPlan().getTargetWords());

        BookRunTest.Script again = new BookRunTest.Script();
        BookRun.Result plain = new BookRun(again, again, again, new BookRunTest.WordVectors(), settings, CLOCK, null)
                .run(stock.fence, stock.basket, stock);
        assertEquals("the range changes the report, not the book", plain.book(), result.book());
    }

    @Test
    public void theSwitchesAreOnUnlessSwitchedOffAndSurviveEveryOtherSetting() throws Exception {
        BookRun.Settings settings = settings();
        assertTrue(settings.isSourceTiers());
        assertTrue(settings.isDuplicatesDropped());
        assertTrue(settings.isStaleDropped());
        BookRun.Settings off = settings.withSourceTiers(false).withDuplicatesDropped(false).withEvidenceCalls(3)
                .withMissionLed(true);
        assertFalse(off.isSourceTiers());
        assertFalse(off.isDuplicatesDropped());
        assertTrue("a switch that was not touched stays on", off.isStaleDropped());
        assertFalse(off.withStaleDropped(false).isStaleDropped());
        assertEquals(3, off.getEvidenceCalls());
        assertTrue(off.isMissionLed());
        assertTrue(off.withSourceTiers(true).isSourceTiers());
        assertFalse(off.withSourceTiers(true).isDuplicatesDropped());

        // a run with both switched off writes the same book from this basket: no source of it has a rank, and the
        // scripted sections repeat nothing
        BasketStock stock = stock();
        List<String> books = new ArrayList<String>();
        for (BookRun.Settings each : new BookRun.Settings[]{settings, off.withEvidenceCalls(2)}) {
            BookRunTest.Script script = new BookRunTest.Script();
            books.add(new BookRun(script, script, script, new BookRunTest.WordVectors(), each, CLOCK, null)
                    .run(stock.fence, stock.basket, stock).book());
        }
        assertEquals(books.get(0), books.get(1));
    }
}
