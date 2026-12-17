package com.aresstack.askai.research.capture;

import com.aresstack.askai.research.domain.SourceCapture;
import com.aresstack.askai.research.knowledge.StatementlessText;

import java.util.ArrayList;
import java.util.List;

/**
 * Losslessly maps a host {@link VisitedCapture} (today: plain text) into the canonical domain
 * {@link SourceCapture}. It invents NO document structure it does not have: with only plain text it produces
 * neutral {@code PARAGRAPH} blocks — one per blank-line-separated paragraph (deterministic), or a single block
 * for unstructured text. When a richer browser capture later carries real heading/list/table/code structure, a
 * richer adapter replaces this one WITHOUT any change to the queue, worker or pipeline (they only see
 * {@code SourceCapture}). Pure and deterministic so it is fully testable.
 */
public final class VisitedCaptureSourceCaptureAdapter {

    private VisitedCaptureSourceCaptureAdapter() {
    }

    public static SourceCapture toSourceCapture(VisitedCapture capture, String sourceId) {
        return new SourceCapture(capture.getCaptureId(), sourceId == null ? "" : sourceId,
                capture.getCanonicalUrl(), capture.getCapturedAt(), capture.getContentHash(),
                capture.getTitle(), "", paragraphBlocks(capture.getText()));
    }

    /** A run of at most this many lead paragraphs joins the paragraph after it; a longer run is a list of its own. */
    static final int MAX_LEADS = 2;

    /**
     * Deterministic minimal structure: split on blank-line boundaries into {@code PARAGRAPH} blocks; unstructured
     * text becomes a single block. Every non-blank paragraph's text is preserved verbatim (no content dropped).
     *
     * <p>Package D (11 Dec 2026): a LEAD paragraph (one short line without a full stop: a heading, a question, a
     * lead-in ending in a colon, a figure, see {@link StatementlessText#isLead}) is put in front of the paragraph that
     * follows, separated by a line break, so a question stays with its answer and a heading with its text instead of
     * each becoming a passage of its own. The joined text must say something; else lead and paragraph stay apart, so
     * that neither is judged, and set aside, together with the other ({@link #withLeads}).</p>
     */
    static List<SourceCapture.StructuralBlock> paragraphBlocks(String text) {
        List<SourceCapture.StructuralBlock> blocks = new ArrayList<SourceCapture.StructuralBlock>();
        String body = text == null ? "" : text;
        if (body.trim().isEmpty()) {
            return blocks;
        }
        List<String> paragraphs = new ArrayList<String>();
        for (String paragraph : body.split("\\r?\\n[ \\t]*\\r?\\n+")) {
            String trimmed = paragraph.trim();
            if (!trimmed.isEmpty()) {
                paragraphs.add(trimmed);
            }
        }
        int index = 0;
        for (String paragraph : withLeads(paragraphs)) {
            blocks.add(new SourceCapture.StructuralBlock("block-" + index++,
                    SourceCapture.BlockKind.PARAGRAPH, "", paragraph));
        }
        if (blocks.isEmpty()) {
            // Text was only inter-paragraph whitespace collapsing to nothing splittable: keep it whole.
            blocks.add(new SourceCapture.StructuralBlock("block-0",
                    SourceCapture.BlockKind.PARAGRAPH, "", body.trim()));
        }
        return blocks;
    }

    /**
     * Joins a run of up to {@value #MAX_LEADS} lead paragraphs with the paragraph after it (order kept), when the
     * joined text says something: a heading with its text, a question with its list answer, a label with its figure
     * ("Preis" and "1.299 €"). When the joined text says nothing although the paragraph alone would (a site-frame word
     * before a short list), the parts stay apart, so the paragraph is not judged together with the lead. A longer run
     * of leads (a list of short items, a menu, questions with short answers) stays one text of its own.
     */
    static List<String> withLeads(List<String> paragraphs) {
        List<String> joined = new ArrayList<String>();
        List<String> run = new ArrayList<String>();
        for (String paragraph : paragraphs) {
            if (StatementlessText.isLead(paragraph)) {
                run.add(paragraph);
                continue;
            }
            if (run.isEmpty()) {
                joined.add(paragraph);
                continue;
            }
            String lead = String.join("\n", run);
            String together = lead + "\n" + paragraph;
            if (run.size() > MAX_LEADS || StatementlessText.isStatementless(together)) {
                joined.add(lead);
                joined.add(paragraph);
            } else {
                joined.add(together);
            }
            run.clear();
        }
        if (!run.isEmpty()) {
            joined.add(String.join("\n", run));
        }
        return joined;
    }
}
