package com.aresstack.askai.research.planwriter;

import com.aresstack.askai.research.runtime.writer.CitationValidator;

import java.util.regex.Pattern;

/**
 * What a book prints of a written section: its text without the sentences it leaves out. One reading for the export
 * ({@code BookRunExport#withoutUncovered}), the reports and the writer's memory of the other sections
 * ({@link WritingMemory}).
 */
public final class PrintedText {

    private static final Pattern PARAGRAPHS = Pattern.compile("\\n[ \\t]*\\n\\s*");

    private PrintedText() {
    }

    /**
     * The section's text without the sentences the sentence check left marked as not covered
     * ({@link WrittenSection.Mark.Kind#NICHT_GEDECKT}): no passage the sentence cites carries it, and the writer's one
     * attempt to write it again did not help; and without the sentences that cite no passage at all
     * ({@link WrittenSection.Mark.Kind#OHNE_BELEG}): only evidence is content (A18 of the closing run, 12.12.2026), so
     * an opening sentence the writer added without a source goes too, and so does a section whose writer named its
     * sources in words and never by number. The marks stay in the section and in the mission report. A sentence that
     * follows in the same paragraph, or opens the next one where it ends the paragraph, and points back
     * ({@link TextShape#pointsBackPlainly}: it opens with "Dies", "Diese", "Dabei", or "dies", "dabei", "hierbei" or
     * "dadurch" stands before its first comma, as behind a speaker: "Nach Angaben des Herstellers ermöglicht dies …")
     * goes with the one it points at: alone it would say "this" of the sentence before, which is another one now. The
     * export prints this text, and the writer's memory of the other sections holds it, so a later sentence that says a
     * claim with a citation is no repeat of one the book leaves out (the second review of B5, 12.12.2026).
     */
    public static String of(WrittenSection section) {
        String text = section.getText().trim();
        for (WrittenSection.Mark mark : section.getMarks()) {
            if (!unprinted(mark) || mark.getSentence().isEmpty()) {
                continue;
            }
            int at = sentenceAt(text, mark.getSentence());
            if (at < 0) {
                continue;
            }
            int end = blanks(text, at + mark.getSentence().length());
            int paragraphEnd = text.indexOf("\n\n", end);
            end = pointingBack(text, end, paragraphEnd < 0 ? text.length() : paragraphEnd, false);
            if (paragraphEnd >= 0 && text.substring(end, paragraphEnd).trim().isEmpty()) {
                // the paragraph ends with it: the sentences that open the next one and point back go with it too
                int next = paragraphEnd;
                while (next < text.length() && Character.isWhitespace(text.charAt(next))) {
                    next++;
                }
                int nextEnd = text.indexOf("\n\n", next);
                int cut = pointingBack(text, next, nextEnd < 0 ? text.length() : nextEnd, true);
                text = text.substring(0, at) + text.substring(end, next) + text.substring(cut);
                continue;
            }
            text = text.substring(0, at) + text.substring(end);
        }
        StringBuilder out = new StringBuilder();
        for (String paragraph : PARAGRAPHS.split(text)) {
            if (!paragraph.trim().isEmpty()) {
                out.append(out.length() == 0 ? "" : "\n\n").append(paragraph.trim());
            }
        }
        return out.toString();
    }

    /**
     * Where the sentence stands in the text as a sentence of its own, {@code -1} where it does not: a short sentence
     * the book leaves out can also be the end of an earlier one ("Seit 2024 gilt: Die Anmeldung ist Pflicht. [1]"),
     * and cutting there would garble that one and print the other (the second review of B5, 12.12.2026).
     */
    public static int sentenceAt(String text, String sentence) {
        int cursor = 0;
        for (CitationValidator.Sentence each : CitationValidator.sentencesOf(text)) {
            int at = text.indexOf(each.getText(), cursor);
            if (at < 0) {
                break;
            }
            if (each.getText().equals(sentence)) {
                return at;
            }
            cursor = at + each.getText().length();
        }
        // a sentence over a line break is no substring of the text: its first place where a sentence may start
        for (int at = text.indexOf(sentence); at >= 0; at = text.indexOf(sentence, at + 1)) {
            String before = text.substring(0, at).trim();
            if (before.isEmpty() || before.matches("(?s).*(?:[.!?…]|\\]|[.!?…][\"“”»«)])$")) {
                return at;
            }
        }
        return -1;
    }

    /** Whether a mark keeps its sentence out of the book: not covered, or no citation at all. */
    public static boolean unprinted(WrittenSection.Mark mark) {
        return mark.getKind() == WrittenSection.Mark.Kind.NICHT_GEDECKT
                || mark.getKind() == WrittenSection.Mark.Kind.OHNE_BELEG;
    }

    /**
     * The place behind the sentences from {@code from} up to {@code limit} that point back plainly
     * ({@link TextShape#pointsBackPlainly}), one after the other; {@code from} when the first does not.
     */
    private static int pointingBack(String text, int from, int limit, boolean acrossParagraph) {
        int end = from;
        boolean first = true;
        for (CitationValidator.Sentence next : CitationValidator.sentencesOf(text.substring(from, limit))) {
            // the first sentence of the next paragraph only with a bare pointing word ("Dies", not "Diese Systeme")
            boolean points = acrossParagraph && first ? TextShape.pointsBackBare(next.getText())
                    : TextShape.pointsBackPlainly(next.getText());
            first = false;
            if (!points || !text.startsWith(next.getText(), end)) {
                break;
            }
            end = blanks(text, end + next.getText().length());
        }
        return end;
    }

    /** The place behind the blanks that follow {@code from} in a line. */
    private static int blanks(String text, int from) {
        int end = from;
        while (end < text.length() && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end++;
        }
        return end;
    }
}
