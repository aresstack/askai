package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.missionreport.MissionReport;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import org.junit.Test;

import java.io.Reader;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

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

    @Test
    public void theSwitchesAreOnUnlessSwitchedOffAndSurviveEveryOtherSetting() throws Exception {
        BookRun.Settings settings = settings();
        assertTrue(settings.isSourceTiers());
        assertTrue(settings.isDuplicatesDropped());
        BookRun.Settings off = settings.withSourceTiers(false).withDuplicatesDropped(false).withEvidenceCalls(3)
                .withMissionLed(true);
        assertFalse(off.isSourceTiers());
        assertFalse(off.isDuplicatesDropped());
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
