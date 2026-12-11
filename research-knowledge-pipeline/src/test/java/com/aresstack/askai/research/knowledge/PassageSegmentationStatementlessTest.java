package com.aresstack.askai.research.knowledge;

import com.aresstack.askai.research.domain.Passage;
import com.aresstack.askai.research.domain.SourceCapture;
import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Package D: a paragraph block that says nothing becomes no passage, judged as a whole block with its line breaks
 * (a question keeps the short answer on its next line), and the switch keeps every block. Own texts only.
 */
public class PassageSegmentationStatementlessTest {

    private static final class FixedEmbedder implements EmbeddingPort {
        public List<EmbeddingVector> embed(Role role, List<String> texts) {
            List<EmbeddingVector> out = new ArrayList<EmbeddingVector>();
            for (int i = 0; i < texts.size(); i++) {
                out.add(new EmbeddingVector("m", "fp-1", new float[]{1f, 0f}));
            }
            return out;
        }
    }

    @After
    public void clearSwitch() {
        System.clearProperty(PassageSegmentation.KEEP_STATEMENTLESS_PROPERTY);
    }

    private static PassageSegmentation segmentation() {
        return new PassageSegmentation(new RegexSentenceSegmenter(), new FixedEmbedder(), "seg-v2", "de", 3, 0.35, 2,
                8, PassageSegmentation.BoundaryMode.STRUCTURE_ONLY);
    }

    private static SourceCapture capture(String... paragraphs) {
        List<SourceCapture.StructuralBlock> blocks = new ArrayList<SourceCapture.StructuralBlock>();
        for (int i = 0; i < paragraphs.length; i++) {
            blocks.add(new SourceCapture.StructuralBlock("b" + i, SourceCapture.BlockKind.PARAGRAPH, "", paragraphs[i]));
        }
        return new SourceCapture("cap-1", "src-1", "https://example.org/a", 0L, "h", "T", "", blocks);
    }

    private static List<String> texts(PassageSegmentation.Result result) {
        List<String> texts = new ArrayList<String>();
        for (Passage passage : result.getPassages()) {
            texts.add(passage.getText());
        }
        return texts;
    }

    @Test
    public void aBlockThatSaysNothingIsNoPassageButAQuestionWithItsAnswerIs() {
        SourceCapture capture = capture("Startseite\nThemen\nKontakt", "Ist die Anmeldung kostenpflichtig?\nNein, sie ist kostenlos",
                "Wer prüft die Daten? Was kostet die Meldung?", "Die Meldung ist kostenlos und dauert zehn Minuten.");
        PassageSegmentation.Result result = segmentation().segment(capture);
        assertEquals(Arrays.asList("Ist die Anmeldung kostenpflichtig? Nein, sie ist kostenlos",
                "Die Meldung ist kostenlos und dauert zehn Minuten."), texts(result));
        assertEquals("the sentences of every block are still recorded", 6, result.getSentences().size());
    }

    @Test
    public void aSingleQuestionInABlockOfItsOwnKeepsTheShortAnswerAfterIt() {
        // a capture stored before package D: every question and every short answer is a block of its own
        SourceCapture capture = capture("Ist eine Genehmigung nötig?", "Nicht erforderlich", "Was kostet die Meldung?",
                "Ab wann gilt die Regel?", "01.07.2026", "Wer prüft das?", "Startseite\nThemen\nKontakt");
        assertEquals(Arrays.asList("Ist eine Genehmigung nötig?", "Nicht erforderlich", "Ab wann gilt die Regel?",
                "01.07.2026"), texts(segmentation().segment(capture)));
    }

    @Test
    public void aQuestionBlockBeforeAStatementIsItsHeadingAndNoPassage() {
        String statement = "Jede Anlage muss binnen eines Monats nach der Inbetriebnahme im Register gemeldet werden, "
                + "auch wenn sie nur wenig Strom erzeugt.";
        SourceCapture capture = capture("Muss die Anlage gemeldet werden?", statement);
        assertEquals(Arrays.asList(statement), texts(segmentation().segment(capture)));
    }

    @Test
    public void aStatementEndingInAColonKeepsTheListItAnnounces() {
        SourceCapture capture = capture("Der Standort entscheidet zuerst. Prüfen Sie in dieser Reihenfolge:",
                "Wie viel freie Fläche gibt es?\nWie werden die Module befestigt?\nPasst der Wechselrichter dazu?",
                "Wer prüft die Daten?\nWas kostet die Meldung?", "Mehr dazu:", "Startseite\nKontakt\nImpressum\nDatenschutz");
        assertEquals(Arrays.asList("Der Standort entscheidet zuerst. Prüfen Sie in dieser Reihenfolge:",
                "Wie viel freie Fläche gibt es? Wie werden die Module befestigt? Passt der Wechselrichter dazu?"),
                texts(segmentation().segment(capture)));
    }

    @Test
    public void theSwitchKeepsEveryBlock() {
        System.setProperty(PassageSegmentation.KEEP_STATEMENTLESS_PROPERTY, "true");
        SourceCapture capture = capture("Startseite\nThemen\nKontakt", "Die Meldung ist kostenlos und dauert zehn Minuten.");
        assertEquals(2, segmentation().segment(capture).getPassages().size());
    }

    @Test
    public void aLongLineWithoutSentenceEndIsCutQuicklyAndKept() {
        StringBuilder places = new StringBuilder("Einsatzgebiet:");
        for (int i = 0; places.length() < 40_000; i++) {
            places.append(i == 0 ? " " : ", ").append("Ort-").append(i);
        }
        long start = System.nanoTime();
        PassageSegmentation.Result result = segmentation().segment(capture(places.toString()));
        long millis = (System.nanoTime() - start) / 1_000_000L;
        assertTrue("cutting took " + millis + " ms", millis < 5_000L);
        assertTrue(result.getPassages().size() >= 40);
    }
}
