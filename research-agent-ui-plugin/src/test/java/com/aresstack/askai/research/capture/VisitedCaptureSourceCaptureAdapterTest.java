package com.aresstack.askai.research.capture;

import com.aresstack.askai.research.domain.SourceCapture;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The VisitedCapture → domain SourceCapture bridge: lossless text, deterministic PARAGRAPH blocks, no invented
 *  structure. */
public class VisitedCaptureSourceCaptureAdapterTest {

    private static VisitedCapture capture(String text) {
        return new VisitedCapture("cap-1", "https://x/y", "https://x/y", "Title", text, "hash", 42L,
                null, null, null);
    }

    @Test
    public void unstructuredTextBecomesOneParagraphBlockVerbatim() {
        String text = "Wheat flour and rye flour differ in gluten. Type 405 is finely milled.";
        SourceCapture sc = VisitedCaptureSourceCaptureAdapter.toSourceCapture(capture(text), "src-1");
        assertEquals("cap-1", sc.getCaptureId());
        assertEquals("src-1", sc.getSourceId());
        assertEquals("Title", sc.getTitle());
        assertEquals(1, sc.getBlocks().size());
        assertEquals(SourceCapture.BlockKind.PARAGRAPH, sc.getBlocks().get(0).getKind());
        assertEquals("text preserved verbatim", text, sc.getBlocks().get(0).getText());
    }

    @Test
    public void blankLineSeparatedTextBecomesMultipleDeterministicParagraphBlocks() {
        String text = "First paragraph about wheat.\n\nSecond paragraph about rye.\n\n\nThird one.";
        SourceCapture sc = VisitedCaptureSourceCaptureAdapter.toSourceCapture(capture(text), "src-1");
        List<SourceCapture.StructuralBlock> blocks = sc.getBlocks();
        assertEquals(3, blocks.size());
        assertEquals("block-0", blocks.get(0).getBlockId());
        assertEquals("First paragraph about wheat.", blocks.get(0).getText());
        assertEquals("Second paragraph about rye.", blocks.get(1).getText());
        assertEquals("Third one.", blocks.get(2).getText());
        for (SourceCapture.StructuralBlock b : blocks) {
            assertEquals("only neutral PARAGRAPH, no invented structure",
                    SourceCapture.BlockKind.PARAGRAPH, b.getKind());
        }
    }

    @Test
    public void noTextIsLostAcrossTheBlocks() {
        String text = "A. \n\n B.  \n\n\n  C.";
        SourceCapture sc = VisitedCaptureSourceCaptureAdapter.toSourceCapture(capture(text), "src-1");
        StringBuilder joined = new StringBuilder();
        for (SourceCapture.StructuralBlock b : sc.getBlocks()) {
            joined.append(b.getText());
        }
        // Every non-whitespace character of the original survives in some block, in order.
        String originalCompact = text.replaceAll("\\s+", "");
        String joinedCompact = joined.toString().replaceAll("\\s+", "");
        assertEquals(originalCompact, joinedCompact);
    }

    @Test
    public void deterministic() {
        String text = "One.\n\nTwo.";
        SourceCapture a = VisitedCaptureSourceCaptureAdapter.toSourceCapture(capture(text), "src-1");
        SourceCapture b = VisitedCaptureSourceCaptureAdapter.toSourceCapture(capture(text), "src-1");
        assertEquals(a.getBlocks().size(), b.getBlocks().size());
        for (int i = 0; i < a.getBlocks().size(); i++) {
            assertEquals(a.getBlocks().get(i).getBlockId(), b.getBlocks().get(i).getBlockId());
            assertEquals(a.getBlocks().get(i).getText(), b.getBlocks().get(i).getText());
        }
    }

    @Test
    public void aHeadingOrQuestionJoinsTheParagraphAfterIt() {
        String text = "Anmeldung\n\nMuss ich die Anlage melden?\n\nJa, innerhalb eines Monats beim Register.\n\n"
                + "Die Meldung ist kostenlos.";
        List<SourceCapture.StructuralBlock> blocks = VisitedCaptureSourceCaptureAdapter.paragraphBlocks(text);
        assertEquals(2, blocks.size());
        assertEquals("Anmeldung\nMuss ich die Anlage melden?\nJa, innerhalb eines Monats beim Register.",
                blocks.get(0).getText());
        assertEquals("Die Meldung ist kostenlos.", blocks.get(1).getText());
    }

    @Test
    public void aLongRunOfShortLinesStaysABlockOfItsOwn() {
        String text = "Module\n\nWechselrichter\n\nKabel\n\nDas Set wird vormontiert geliefert.";
        List<SourceCapture.StructuralBlock> blocks = VisitedCaptureSourceCaptureAdapter.paragraphBlocks(text);
        assertEquals(2, blocks.size());
        assertEquals("Module\nWechselrichter\nKabel", blocks.get(0).getText());
        assertEquals("Das Set wird vormontiert geliefert.", blocks.get(1).getText());
    }

    @Test
    public void aTrailingLeadIsKept() {
        String text = "Die Meldung ist kostenlos.\n\nWeitere Fragen";
        List<SourceCapture.StructuralBlock> blocks = VisitedCaptureSourceCaptureAdapter.paragraphBlocks(text);
        assertEquals(2, blocks.size());
        assertEquals("Weitere Fragen", blocks.get(1).getText());
    }

    @Test
    public void aLeadBeforeAParagraphThatSaysNothingStaysApartFromIt() {
        String text = "Unsere Leistungen\n\nDie Beratung ist kostenlos\n\nStartseite\nLeistungen\nKontakt\nImpressum";
        List<SourceCapture.StructuralBlock> blocks = VisitedCaptureSourceCaptureAdapter.paragraphBlocks(text);
        assertEquals(2, blocks.size());
        assertEquals("Unsere Leistungen\nDie Beratung ist kostenlos", blocks.get(0).getText());
        assertEquals("Startseite\nLeistungen\nKontakt\nImpressum", blocks.get(1).getText());
    }

    @Test
    public void aListAnswerJoinsItsQuestion() {
        String text = "Welche Unterlagen brauche ich?\n\nAusweis\nMeldebescheinigung\nMietvertrag";
        List<SourceCapture.StructuralBlock> blocks = VisitedCaptureSourceCaptureAdapter.paragraphBlocks(text);
        assertEquals(1, blocks.size());
        assertEquals("Welche Unterlagen brauche ich?\nAusweis\nMeldebescheinigung\nMietvertrag", blocks.get(0).getText());
    }

    @Test
    public void aFigureJoinsItsLabel() {
        String text = "1.200.000\n\nangemeldete Anlagen\n\nDie Zahl stieg im letzten Jahr deutlich an.\n\nPreis\n\n1.299 €";
        List<SourceCapture.StructuralBlock> blocks = VisitedCaptureSourceCaptureAdapter.paragraphBlocks(text);
        assertEquals(2, blocks.size());
        assertEquals("1.200.000\nangemeldete Anlagen\nDie Zahl stieg im letzten Jahr deutlich an.", blocks.get(0).getText());
        assertEquals("Preis\n1.299 €", blocks.get(1).getText());
    }

    @Test
    public void aLeadThatTurnsAShortListIntoNavigationStaysApartFromIt() {
        // alone the list says something; with the frame word before it, it would read as navigation
        String text = "Startseite\n\nKontakt\nRückruf anfordern";
        List<SourceCapture.StructuralBlock> blocks = VisitedCaptureSourceCaptureAdapter.paragraphBlocks(text);
        assertEquals(2, blocks.size());
        assertEquals("Startseite", blocks.get(0).getText());
        assertEquals("Kontakt\nRückruf anfordern", blocks.get(1).getText());
    }

    @Test
    public void blankTextYieldsNoBlocks() {
        assertTrue(VisitedCaptureSourceCaptureAdapter.paragraphBlocks("   \n\n  ").isEmpty());
    }
}
