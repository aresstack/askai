package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The book of a {@link BookRun} as one Markdown document a reader can use: title, contents, numbered chapters and
 * sections, citations numbered through the whole book and a list of the sources behind the numbers, then what the
 * book leaves open. No model call; the same result always gives the same text.
 * <p>
 * A written section numbers its passages from 1 ({@link WrittenSection#getCitations()}), so the same marker means
 * different passages in two sections. Here every source gets one number, in the order the book first cites it, and
 * every marker is replaced by the numbers of the sources its passages come from. A marker without a known passage is
 * shown as {@code [?]}, never dropped silently. A section that was not written stands in the appendix with its
 * reason, not in the text.
 */
public final class BookRunExport {

    /** The writer's citation markers: {@code [3]}, {@code [3, 5]}, {@code [2; 5]}; one to three digits each. */
    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3}(?:\\s*[,;]\\s*\\d{1,3})*)\\]");

    private BookRunExport() {
    }

    /**
     * @param title    the title of the book; {@code ""} takes the title the run's outline gave, else a plain one
     * @param basket   the basket of the run, for the address and title of each source; {@code null} leaves the list
     *                 with what the source profiles know
     * @param language {@code "en"} for English labels, anything else German
     */
    public static String markdown(String title, BookRun.Result result, SourceBasket basket, String language) {
        boolean german = !"en".equalsIgnoreCase(language == null ? "" : language.trim());
        String bookTitle = title == null || title.trim().isEmpty() ? result.getOpening().getTitle() : title.trim();
        if (bookTitle.isEmpty()) {
            bookTitle = german ? "Buch" : "Book";
        }
        Map<String, SourceBasket.SourceRef> refs = new LinkedHashMap<String, SourceBasket.SourceRef>();
        if (basket != null) {
            for (SourceBasket.SourceRef ref : basket.getSources()) {
                refs.put(ref.getSourceId(), ref);
            }
        }

        // chapters and sections in the order written; only written sections count
        List<String> chapterTitles = new ArrayList<String>();
        Map<String, List<WrittenSection>> byChapter = new LinkedHashMap<String, List<WrittenSection>>();
        List<WrittenSection> notWritten = new ArrayList<WrittenSection>();
        for (WrittenSection section : result.getSections()) {
            if (!section.isOk() || section.getText().trim().isEmpty()) {
                notWritten.add(section);
                continue;
            }
            String chapter = section.getChapterTitle().isEmpty() ? (german ? "Weitere Abschnitte" : "Further sections")
                    : section.getChapterTitle();
            if (!byChapter.containsKey(chapter)) {
                byChapter.put(chapter, new ArrayList<WrittenSection>());
                chapterTitles.add(chapter);
            }
            byChapter.get(chapter).add(section);
        }

        Map<String, Integer> numbers = new LinkedHashMap<String, Integer>();
        StringBuilder contents = new StringBuilder();
        StringBuilder body = new StringBuilder();
        for (int c = 0; c < chapterTitles.size(); c++) {
            String chapter = chapterTitles.get(c);
            contents.append("- ").append(c + 1).append(' ').append(chapter).append('\n');
            body.append("## ").append(c + 1).append(' ').append(chapter).append("\n\n");
            List<WrittenSection> sections = byChapter.get(chapter);
            for (int i = 0; i < sections.size(); i++) {
                WrittenSection section = sections.get(i);
                String label = (c + 1) + "." + (i + 1);
                contents.append("  - ").append(label).append(' ').append(section.getTitle()).append('\n');
                body.append("### ").append(label).append(' ').append(section.getTitle()).append("\n\n");
                body.append(renumber(section, numbers)).append("\n\n");
            }
        }

        StringBuilder out = new StringBuilder();
        out.append("# ").append(bookTitle).append("\n\n");
        if (chapterTitles.isEmpty()) {
            out.append(german ? "Kein Abschnitt wurde geschrieben.\n\n" : "No section was written.\n\n");
        } else {
            out.append(german ? "## Inhalt\n\n" : "## Contents\n\n").append(contents).append('\n').append(body);
        }

        if (!numbers.isEmpty()) {
            out.append(german ? "## Quellen\n\n" : "## Sources\n\n");
            for (Map.Entry<String, Integer> entry : numbers.entrySet()) {
                out.append('[').append(entry.getValue()).append("] ").append(sourceLine(entry.getKey(),
                        refs.get(entry.getKey()), result.getOpening().getProfiles().get(entry.getKey())))
                        .append("\n\n");
            }
        }

        List<BookRun.QuestionLine> open = new ArrayList<BookRun.QuestionLine>();
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            if (line.getState() != BookRun.QuestionLine.State.BEANTWORTET
                    && line.getState() != BookRun.QuestionLine.State.AUSSERHALB) {
                open.add(line);
            }
        }
        if (!open.isEmpty() || !notWritten.isEmpty()) {
            out.append(german ? "## Offene Fragen\n\n" : "## Open questions\n\n");
            out.append(german ? "Diese Fragen des Auftrags beantwortet das Buch nicht aus seinen Quellen:\n\n"
                    : "The book does not answer these questions of its mission from its sources:\n\n");
            for (BookRun.QuestionLine line : open) {
                out.append("- ").append(line.getQuestion().getText());
                if (!line.getReason().isEmpty()) {
                    out.append(" (").append(line.getReason()).append(')');
                }
                out.append('\n');
            }
            for (WrittenSection section : notWritten) {
                out.append("- ").append(german ? "Abschnitt „" : "Section \"").append(section.getTitle())
                        .append(german ? "“ wurde nicht geschrieben" : "\" was not written");
                String why = section.getFailure() == null ? "" : section.getFailure().trim();
                out.append(why.isEmpty() ? " (" + section.getStatus() + ")" : " (" + section.getStatus() + ": " + why
                        + ")").append('\n');
            }
            out.append('\n');
        }
        return out.toString();
    }

    /** The section's text with every marker replaced by the book-wide numbers of the sources it cites. */
    static String renumber(WrittenSection section, Map<String, Integer> numbers) {
        Matcher marker = MARKER.matcher(section.getText().trim());
        StringBuffer text = new StringBuffer();
        while (marker.find()) {
            TreeSet<Integer> global = new TreeSet<Integer>();
            boolean unknown = false;
            for (String part : marker.group(1).split("[,;]")) {
                WrittenSection.Citation citation = section.getCitations().get(Integer.valueOf(part.trim()));
                if (citation == null || citation.getSourceId() == null || citation.getSourceId().isEmpty()) {
                    unknown = true;
                    continue;
                }
                Integer number = numbers.get(citation.getSourceId());
                if (number == null) {
                    number = numbers.size() + 1;
                    numbers.put(citation.getSourceId(), number);
                }
                global.add(number);
            }
            StringBuilder replacement = new StringBuilder("[");
            for (Integer number : global) {
                replacement.append(replacement.length() > 1 ? ", " : "").append(number);
            }
            if (unknown) {
                replacement.append(replacement.length() > 1 ? ", " : "").append('?');
            }
            marker.appendReplacement(text, Matcher.quoteReplacement(replacement.append(']').toString()));
        }
        marker.appendTail(text);
        return text.toString();
    }

    /** One source for the list: title, publisher and address as far as the basket and the profile know them. */
    static String sourceLine(String sourceId, SourceBasket.SourceRef ref, SourceRating profile) {
        boolean rated = profile != null && profile.isOk();
        String title = ref != null && !ref.getTitle().isEmpty() ? ref.getTitle()
                : profile != null && profile.getTitle() != null ? profile.getTitle().trim() : "";
        String publisher = rated && profile.getPublisher() != null ? profile.getPublisher().trim() : "";
        String url = ref != null && !ref.getUrl().isEmpty() ? ref.getUrl()
                : profile != null && profile.getAddress() != null ? profile.getAddress().trim() : "";
        String date = rated && profile.getDate() != null ? profile.getDate().trim() : "";
        List<String> parts = new ArrayList<String>();
        if (!title.isEmpty()) {
            parts.add(title);
        }
        if (!publisher.isEmpty() && !publisher.equalsIgnoreCase(title)) {
            parts.add(publisher);
        }
        if (!date.isEmpty()) {
            parts.add(date);
        }
        if (!url.isEmpty()) {
            parts.add("<" + url + ">");
        }
        return parts.isEmpty() ? sourceId : String.join(". ", parts);
    }
}
