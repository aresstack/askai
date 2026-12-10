package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.VisibleAttribution;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.writer.CitationValidator;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The book of a {@link BookRun} as one Markdown document a reader can use: title, a short paragraph on what the book
 * is, contents, numbered chapters and sections, citations numbered through the whole book and a list of the sources
 * behind the numbers, then what the book leaves open. No model call; the same result always gives the same text.
 * <p>
 * A written section numbers its passages from 1 ({@link WrittenSection#getCitations()}), so the same marker means
 * different passages in two sections. Here every source gets one number, in the order the book first cites it, and
 * every marker is replaced by the numbers of the sources its passages come from. A marker without a known passage is
 * shown as {@code [?]}, never dropped silently. A section that was not written stands in the appendix with its
 * reason, not in the text.
 * <p>
 * What the reader of the first two books (9.12.2026) tripped over is put right here, and only here: the written
 * sections and the mission report keep every sentence as the sentence check judged it.
 * <ul>
 * <li>Markers: adjacent groups become one sorted group ("[15][10]" is "[10, 15]", "[22][22]" is "[22]"), and inside
 * one sentence a group that the next group repeats is left out.</li>
 * <li>A sentence the sentence check left marked as not covered by any passage it cites is not printed.</li>
 * <li>"§ 35 DSGVO" is written "Art. 35 DSGVO": the regulation has articles only.</li>
 * <li>Who speaks is named as a reader expects ({@link AttributionStyle}).</li>
 * <li>The list of sources: titles without the tail a search hit carries, publishers without the rater's remarks,
 * dates in one form and "o. J." where a source shows none, the legal space where it is not the book's, and the day
 * the sources were evaluated.</li>
 * <li>The open questions stand in a reader's words, by chapter; why the run left each open is in its report.</li>
 * </ul>
 * The frame is built from the run's own figures and titles (mission, sources evaluated and cited, the sections of a
 * chapter); it states nothing the run cannot back.
 */
public final class BookRunExport {

    /** The writer's citation markers: {@code [3]}, {@code [3, 5]}, {@code [2; 5]}; one to three digits each. */
    private static final Pattern MARKER = Pattern.compile("\\[(\\d{1,3}(?:\\s*[,;]\\s*\\d{1,3})*)\\]");
    /** A marker of the book: numbers of sources, and {@code ?} for a passage the section does not know. */
    private static final String BOOK_GROUP = "\\[((?:\\d{1,3}|\\?)(?:, (?:\\d{1,3}|\\?))*)\\]";
    private static final Pattern BOOK_MARKER = Pattern.compile(BOOK_GROUP);
    private static final Pattern ADJACENT = Pattern.compile(BOOK_GROUP + "(?:[ \\t]*" + BOOK_GROUP + ")+");
    private static final Pattern PARAGRAPHS = Pattern.compile("\\n[ \\t]*\\n\\s*");
    /**
     * A run of spaces of any kind. A page's title often holds the non-breaking space (U+00A0) around its signs, which
     * neither {@code \\s} nor {@link String#trim()} knows as a space.
     */
    private static final Pattern SPACES = Pattern.compile("[\\s\\p{Z}]+");

    /**
     * A norm of the General Data Protection Regulation cited as a paragraph: "§ 35 Abs. 1 S. 1 DSGVO". The regulation
     * has articles only, so only the form is wrong and "Art. 35 Abs. 1 S. 1 DSGVO" is meant. The act must follow the
     * number and its parts directly: "§ 26 BDSG und Art. 6 DSGVO" is another act's paragraph and stays.
     */
    private static final Pattern PARAGRAPH_OF_REGULATION = Pattern.compile("§\\s*(\\d+[a-z]?(?:\\s+(?:Abs\\.|Absatz"
            + "|S\\.|Satz|Nr\\.|lit\\.|Buchst\\.)\\s*[\\dIVXa-z]+)*\\s+(?:der\\s+)?(?:DSGVO|DS-GVO)(?![\\p{L}\\d-]))");

    /** What parts a title from its site's name or an advertising tail: " - ", " | ", " – ", " — ". */
    private static final Pattern TITLE_PART = Pattern.compile("\\s[-|–—]\\s");
    private static final Pattern TRUNCATED = Pattern.compile("\\s*(?:\\.{2,}|…)\\s*\\.*$");
    private static final Pattern REMARK = Pattern.compile("\\s*\\([^()]*(?:/| - |,)[^()]*\\)");
    private static final Pattern ISO_DATE = Pattern.compile("(\\d{4})(?:-(\\d{2})(?:-(\\d{2}))?)?");
    private static final DateTimeFormatter DAY_DE = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT);
    private static final DateTimeFormatter DAY_EN = DateTimeFormatter.ISO_LOCAL_DATE;
    /** The mission is shown as given, up to this length. */
    static final int MISSION_CHARS = 600;

    private BookRunExport() {
    }

    /**
     * The book with the day of the evaluation in this computer's time zone and the writer's default legal space.
     *
     * @param title    the title of the book; {@code ""} takes the title the run's outline gave, else a plain one
     * @param basket   the basket of the run, for the address and title of each source; {@code null} leaves the list
     *                 with what the source profiles know
     * @param language {@code "en"} for English labels, anything else German
     */
    public static String markdown(String title, BookRun.Result result, SourceBasket basket, String language) {
        return markdown(title, result, basket, language, ZoneId.systemDefault(),
                PlanSectionWriter.Options.defaults().getLegalSpace());
    }

    /**
     * @param zone       the time zone the day of the evaluation is given in
     * @param legalSpace the legal space of the book (DE, AT, CH); a source of another one is labelled in the list
     */
    public static String markdown(String title, BookRun.Result result, SourceBasket basket, String language,
                                  ZoneId zone, String legalSpace) {
        return markdown(title, result.getOpening(), result.getSections(), result.getQuestionLines(), basket,
                language, zone, legalSpace);
    }

    /** The book from the parts of a run's result it is made of: the opening, the sections, the question lines. */
    static String markdown(String title, BookRun.Opening opening, List<WrittenSection> written,
                           List<BookRun.QuestionLine> lines, SourceBasket basket, String language, ZoneId zone,
                           String legalSpace) {
        boolean german = !"en".equalsIgnoreCase(language == null ? "" : language.trim());
        String bookTitle = title == null || title.trim().isEmpty() ? opening.getTitle() : title.trim();
        if (bookTitle.isEmpty()) {
            bookTitle = german ? "Buch" : "Book";
        }
        Map<String, SourceBasket.SourceRef> refs = new LinkedHashMap<String, SourceBasket.SourceRef>();
        if (basket != null) {
            for (SourceBasket.SourceRef ref : basket.getSources()) {
                refs.put(ref.getSourceId(), ref);
            }
        }
        Map<String, SourceRating> profiles = opening.getProfiles();

        // chapters and sections in the order written; only written sections count
        List<String> chapterTitles = new ArrayList<String>();
        Map<String, List<WrittenSection>> byChapter = new LinkedHashMap<String, List<WrittenSection>>();
        Map<String, String> texts = new LinkedHashMap<String, String>();
        List<WrittenSection> notWritten = new ArrayList<WrittenSection>();
        long evaluated = 0;
        for (WrittenSection section : written) {
            String text = section.isOk() ? withoutUncovered(section) : "";
            if (text.isEmpty()) {
                notWritten.add(section);
                continue;
            }
            evaluated = Math.max(evaluated, section.getTimeMillis());
            texts.put(section.getSectionId(), text);
            String chapter = section.getChapterTitle().isEmpty() ? (german ? "Weitere Abschnitte" : "Further sections")
                    : section.getChapterTitle();
            if (!byChapter.containsKey(chapter)) {
                byChapter.put(chapter, new ArrayList<WrittenSection>());
                chapterTitles.add(chapter);
            }
            byChapter.get(chapter).add(section);
        }
        String day = evaluated <= 0 ? "" : (german ? DAY_DE : DAY_EN).format(Instant.ofEpochMilli(evaluated)
                .atZone(zone == null ? ZoneId.systemDefault() : zone));

        Map<String, Integer> numbers = new LinkedHashMap<String, Integer>();
        Map<Integer, AttributionStyle.Source> speakers = new LinkedHashMap<Integer, AttributionStyle.Source>();
        StringBuilder contents = new StringBuilder();
        StringBuilder body = new StringBuilder();
        for (int c = 0; c < chapterTitles.size(); c++) {
            String chapter = chapterTitles.get(c);
            contents.append("- ").append(c + 1).append(' ').append(chapter).append('\n');
            body.append("## ").append(c + 1).append(' ').append(chapter).append("\n\n");
            List<WrittenSection> sections = byChapter.get(chapter);
            body.append(chapterLine(sections, german)).append("\n\n");
            for (int i = 0; i < sections.size(); i++) {
                WrittenSection section = sections.get(i);
                String label = (c + 1) + "." + (i + 1);
                contents.append("  - ").append(label).append(' ').append(section.getTitle()).append('\n');
                body.append("### ").append(label).append(' ').append(section.getTitle()).append("\n\n");
                String text = articles(renumber(texts.get(section.getSectionId()), section.getCitations(), numbers));
                if (german) {
                    for (Map.Entry<String, Integer> entry : numbers.entrySet()) {
                        if (!speakers.containsKey(entry.getValue())) {
                            speakers.put(entry.getValue(), speaker(refs.get(entry.getKey()),
                                    profiles.get(entry.getKey())));
                        }
                    }
                    AttributionStyle style = new AttributionStyle(speakers);
                    StringBuilder styled = new StringBuilder();
                    for (String paragraph : PARAGRAPHS.split(text)) {
                        styled.append(styled.length() == 0 ? "" : "\n\n").append(style.paragraph(paragraph));
                    }
                    text = styled.toString();
                }
                body.append(text).append("\n\n");
            }
        }

        List<BookRun.QuestionLine> open = new ArrayList<BookRun.QuestionLine>();
        for (BookRun.QuestionLine line : lines) {
            if (line.getState() != BookRun.QuestionLine.State.BEANTWORTET
                    && line.getState() != BookRun.QuestionLine.State.AUSSERHALB) {
                open.add(line);
            }
        }
        boolean appendix = !open.isEmpty() || !notWritten.isEmpty();

        StringBuilder out = new StringBuilder();
        out.append("# ").append(bookTitle).append("\n\n");
        if (chapterTitles.isEmpty()) {
            out.append(german ? "Kein Abschnitt wurde geschrieben.\n\n" : "No section was written.\n\n");
        } else {
            out.append(frame(opening, basket, numbers.size(), day, appendix, german)).append("\n\n");
            out.append(german ? "## Inhalt\n\n" : "## Contents\n\n").append(contents).append('\n').append(body);
        }

        if (!numbers.isEmpty()) {
            out.append(german ? "## Quellen\n\n" : "## Sources\n\n");
            if (!day.isEmpty()) {
                out.append(german ? "Stand der Auswertung: " : "Sources evaluated on ").append(day).append(".\n\n");
            }
            for (Map.Entry<String, Integer> entry : numbers.entrySet()) {
                out.append('[').append(entry.getValue()).append("] ").append(sourceLine(entry.getKey(),
                        refs.get(entry.getKey()), profiles.get(entry.getKey()), legalSpace, german)).append("\n\n");
            }
        }

        if (appendix) {
            out.append(german ? "## Offene Fragen\n\n" : "## Open questions\n\n");
            out.append(openQuestions(open, opening.getGroups(), chapterTitles, german));
            out.append(missing(notWritten, german));
        }
        return out.toString();
    }

    // ------------------------------------------------------------------------------------------------ the frame

    /**
     * What the book is, in one paragraph under its title: the mission as given, how many sources the run evaluated
     * and how many the book cites, the day of the evaluation, what the numbers in brackets are and where the open
     * questions stand. Every figure is the run's own; a part the run has no figure for is left out.
     */
    static String frame(BookRun.Opening opening, SourceBasket basket, int cited, String day, boolean appendix,
                        boolean german) {
        Set<String> read = new LinkedHashSet<String>();
        for (BookRun.BasketPassage passage : opening.getPassages()) {
            read.add(passage.getSourceId());
        }
        int evaluated = !read.isEmpty() ? read.size() : basket == null ? 0 : basket.getSources().size();
        ResearchFence fence = opening.getFence();
        String mission = fence == null || fence.getMission() == null ? ""
                : ResearchFence.cut(fence.getMission().replaceAll("\\s+", " ").trim(), MISSION_CHARS);
        StringBuilder text = new StringBuilder();
        if (evaluated >= cited && cited > 0) {
            text.append(german ? "Dieses Buch ist aus " + evaluated + (evaluated == 1 ? " ausgewerteten Quelle"
                    : " ausgewerteten Quellen") + " entstanden; " + cited + " davon zitiert es."
                    : "This book was written from " + evaluated + (evaluated == 1 ? " source" : " sources")
                    + " that were evaluated; it cites " + cited + " of them.");
        } else if (cited > 0) {
            text.append(german ? "Dieses Buch zitiert " + cited + (cited == 1 ? " Quelle." : " Quellen.")
                    : "This book cites " + cited + (cited == 1 ? " source." : " sources."));
        }
        if (!day.isEmpty()) {
            text.append(text.length() == 0 ? "" : " ").append(german ? "Stand der Auswertung: " + day + "."
                    : "The sources were evaluated on " + day + ".");
        }
        if (!mission.isEmpty()) {
            boolean closed = mission.matches("(?s).*[.!?…]$");
            text.append(text.length() == 0 ? "" : " ").append(german ? "Der Auftrag lautete: „" + mission + "“"
                    : "The mission was: \"" + mission + "\"").append(closed ? "" : ".");
        }
        if (cited > 0) {
            text.append(text.length() == 0 ? "" : " ").append(german ? "Die Ziffern in eckigen Klammern nennen die "
                    + "Quelle einer Aussage; das Verzeichnis steht unter „Quellen“."
                    : "The numbers in square brackets name the source of a statement; the list stands under "
                    + "\"Sources\".");
        }
        if (appendix) {
            text.append(text.length() == 0 ? "" : " ").append(german ? "Was das Buch nicht beantwortet, steht am Ende "
                    + "unter „Offene Fragen“." : "What the book does not answer stands at the end under \"Open "
                    + "questions\".");
        }
        return text.toString();
    }

    /** What a chapter covers, in one line under its heading: the titles of its sections in their order. */
    static String chapterLine(List<WrittenSection> sections, boolean german) {
        List<String> titles = new ArrayList<String>();
        for (WrittenSection section : sections) {
            titles.add(section.getTitle());
        }
        String list = String.join("; ", titles);
        String head = titles.size() == 1 ? (german ? "Dieses Kapitel behandelt in einem Abschnitt: "
                : "This chapter covers in one section: ")
                : (german ? "Dieses Kapitel behandelt in " + titles.size() + " Abschnitten: "
                : "This chapter covers in " + titles.size() + " sections: ");
        return head + list + (list.matches("(?s).*[.!?…]$") ? "" : ".");
    }

    // ----------------------------------------------------------------------------------------------- the text

    /**
     * The section's text without the sentences the sentence check left marked as not covered
     * ({@link WrittenSection.Mark.Kind#NICHT_GEDECKT}): no passage the sentence cites carries it, and the writer's one
     * attempt to write it again did not help. The mark stays in the section and in the mission report. A sentence
     * without a marker of its own stays: it is the text that joins the others. A sentence that follows in the same
     * paragraph and opens by pointing back ("Dies", "Diese", "Dabei", {@link BookDuplicates#POINTS_BACK}) goes with
     * the one it points at: alone it would say "this" of the sentence before, which is another one now.
     */
    static String withoutUncovered(WrittenSection section) {
        String text = section.getText().trim();
        for (WrittenSection.Mark mark : section.getMarks()) {
            if (mark.getKind() != WrittenSection.Mark.Kind.NICHT_GEDECKT || mark.getSentence().isEmpty()) {
                continue;
            }
            int at = text.indexOf(mark.getSentence());
            if (at < 0) {
                continue;
            }
            int end = blanks(text, at + mark.getSentence().length());
            int paragraphEnd = text.indexOf("\n\n", end);
            for (CitationValidator.Sentence next : CitationValidator.sentencesOf(text.substring(end,
                    paragraphEnd < 0 ? text.length() : paragraphEnd))) {
                if (!BookDuplicates.POINTS_BACK.matcher(next.getText()).find()
                        || !text.startsWith(next.getText(), end)) {
                    break;
                }
                end = blanks(text, end + next.getText().length());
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

    /** The place behind the blanks that follow {@code from} in a line. */
    private static int blanks(String text, int from) {
        int end = from;
        while (end < text.length() && (text.charAt(end) == ' ' || text.charAt(end) == '\t')) {
            end++;
        }
        return end;
    }

    /** The section's text with every marker replaced by the book-wide numbers of the sources it cites. */
    static String renumber(WrittenSection section, Map<String, Integer> numbers) {
        return renumber(section.getText().trim(), section.getCitations(), numbers);
    }

    /**
     * A section's text with every marker replaced by the book-wide numbers of the sources it cites. Two passages of
     * one source, or two groups the writer set side by side, would stand as "[22][22]" or "[15][10]": adjacent groups
     * become one sorted group without doubles. Inside one sentence a group the next group repeats is left out, so a
     * list that names one source after each item keeps the number once, behind the last.
     */
    static String renumber(String sectionText, Map<Integer, WrittenSection.Citation> citations,
                           Map<String, Integer> numbers) {
        Matcher marker = MARKER.matcher(sectionText);
        StringBuffer text = new StringBuffer();
        while (marker.find()) {
            TreeSet<Integer> global = new TreeSet<Integer>();
            boolean unknown = false;
            for (String part : marker.group(1).split("[,;]")) {
                WrittenSection.Citation citation = citations.get(Integer.valueOf(part.trim()));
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
            marker.appendReplacement(text, Matcher.quoteReplacement(group(global, unknown)));
        }
        marker.appendTail(text);

        Matcher adjacent = ADJACENT.matcher(text.toString());
        StringBuffer merged = new StringBuffer();
        while (adjacent.find()) {
            TreeSet<Integer> all = new TreeSet<Integer>();
            boolean unknown = false;
            Matcher each = BOOK_MARKER.matcher(adjacent.group());
            while (each.find()) {
                for (String part : each.group(1).split(", ")) {
                    if ("?".equals(part)) {
                        unknown = true;
                    } else {
                        all.add(Integer.valueOf(part));
                    }
                }
            }
            adjacent.appendReplacement(merged, Matcher.quoteReplacement(group(all, unknown)));
        }
        adjacent.appendTail(merged);

        StringBuilder out = new StringBuilder();
        for (String paragraph : PARAGRAPHS.split(merged.toString())) {
            out.append(out.length() == 0 ? "" : "\n\n").append(withoutRepeatedGroups(paragraph));
        }
        return out.toString();
    }

    private static String group(TreeSet<Integer> numbers, boolean unknown) {
        StringBuilder group = new StringBuilder("[");
        for (Integer number : numbers) {
            group.append(group.length() > 1 ? ", " : "").append(number);
        }
        if (unknown) {
            group.append(group.length() > 1 ? ", " : "").append('?');
        }
        return group.append(']').toString();
    }

    /** One paragraph without the marker groups that the next group of the same sentence repeats. */
    private static String withoutRepeatedGroups(String paragraph) {
        List<Span> spans = spans(paragraph);
        if (spans == null) {
            return paragraph;
        }
        StringBuilder out = new StringBuilder();
        int at = 0;
        for (Span span : spans) {
            out.append(paragraph, at, span.start);
            String sentence = paragraph.substring(span.start, span.end);
            List<int[]> groups = new ArrayList<int[]>();
            Matcher marker = BOOK_MARKER.matcher(sentence);
            while (marker.find()) {
                groups.add(new int[]{marker.start(), marker.end()});
            }
            StringBuilder kept = new StringBuilder();
            int from = 0;
            for (int i = 0; i < groups.size(); i++) {
                int[] group = groups.get(i);
                boolean repeated = i + 1 < groups.size() && sentence.substring(group[0], group[1]).equals(
                        sentence.substring(groups.get(i + 1)[0], groups.get(i + 1)[1]));
                if (!repeated) {
                    continue;
                }
                int cut = group[0];
                while (cut > from && (sentence.charAt(cut - 1) == ' ' || sentence.charAt(cut - 1) == '\t')) {
                    cut--;
                }
                kept.append(sentence, from, cut);
                from = group[1];
            }
            out.append(kept).append(sentence, from, sentence.length());
            at = span.end;
        }
        return out.append(paragraph, at, paragraph.length()).toString();
    }

    /** Where a sentence stands in its paragraph, with the numbers it cites. */
    static final class Span {
        final int start;
        final int end;
        final Set<Integer> cited;

        Span(int start, int end, Set<Integer> cited) {
            this.start = start;
            this.end = end;
            this.cited = cited;
        }
    }

    /**
     * The sentences of one paragraph as the citation check reads them ({@link CitationValidator#sentencesOf}), each
     * with its place in the paragraph; {@code null} when a sentence cannot be found there as it was read (the check
     * joined or moved something), then the caller leaves the paragraph as it is.
     */
    static List<Span> spans(String paragraph) {
        String flat = paragraph.replace('\n', ' ');
        List<Span> spans = new ArrayList<Span>();
        int at = 0;
        for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(paragraph)) {
            int start = flat.indexOf(sentence.getText(), at);
            if (start < 0) {
                return null;
            }
            at = start + sentence.getText().length();
            spans.add(new Span(start, at, sentence.getCited()));
        }
        return spans;
    }

    /** "§ 35 Abs. 1 S. 1 DSGVO" as "Art. 35 Abs. 1 S. 1 DSGVO" ({@link #PARAGRAPH_OF_REGULATION}). */
    static String articles(String text) {
        return PARAGRAPH_OF_REGULATION.matcher(text).replaceAll("Art. $1");
    }

    // ------------------------------------------------------------------------------------------- the sources

    /** What {@link AttributionStyle} knows of a source: its address, its publisher as the list prints it, its kind. */
    private static AttributionStyle.Source speaker(SourceBasket.SourceRef ref, SourceRating profile) {
        boolean rated = profile != null && profile.isOk();
        String url = address(ref, profile);
        return new AttributionStyle.Source(url, rated ? publisher(profile.getPublisher(), url) : "",
                rated && profile.needsAttribution());
    }

    private static String address(SourceBasket.SourceRef ref, SourceRating profile) {
        return ref != null && !ref.getUrl().isEmpty() ? ref.getUrl()
                : profile != null && profile.getAddress() != null ? profile.getAddress().trim() : "";
    }

    /** One source for the list, for a German book in the German legal space. */
    static String sourceLine(String sourceId, SourceBasket.SourceRef ref, SourceRating profile) {
        return sourceLine(sourceId, ref, profile, "DE", true);
    }

    /**
     * One source for the list: title, publisher, date and address as far as the basket and the profile know them.
     *
     * @param legalSpace the legal space of the book; a rated source of another one is labelled
     */
    static String sourceLine(String sourceId, SourceBasket.SourceRef ref, SourceRating profile, String legalSpace,
                             boolean german) {
        boolean rated = profile != null && profile.isOk();
        String title = ref != null && !ref.getTitle().isEmpty() ? ref.getTitle()
                : profile != null && profile.getTitle() != null ? profile.getTitle().trim() : "";
        String space = rated && profile.getJurisdiction() != null ? profile.getJurisdiction().name() : "";
        return sourceLine(sourceId, title, rated && profile.getPublisher() != null ? profile.getPublisher() : "",
                rated && profile.getDate() != null ? profile.getDate() : "", address(ref, profile), space, legalSpace,
                german);
    }

    /**
     * One source for the list from what is known of it, cleaned for a reader ({@link #title}, {@link #publisher},
     * {@link #date}); the id of the source when neither title, publisher nor address is known.
     *
     * @param space     the legal space the source speaks for (DE, AT, CH, EU, ANDERE, OHNE), {@code ""} when unknown
     * @param bookSpace the legal space of the book
     */
    static String sourceLine(String sourceId, String rawTitle, String rawPublisher, String rawDate, String url,
                             String space, String bookSpace, boolean german) {
        String address = url == null ? "" : url.trim();
        String publisher = publisher(rawPublisher, address);
        String title = title(rawTitle, rawPublisher, address);
        if (title.isEmpty() && publisher.isEmpty() && address.isEmpty()) {
            return sourceId;
        }
        List<String> parts = new ArrayList<String>();
        if (!title.isEmpty()) {
            parts.add(title);
        }
        if (!publisher.isEmpty() && !publisher.equalsIgnoreCase(title)) {
            parts.add(publisher);
        }
        String where = spaceLabel(space, bookSpace, german);
        parts.add(date(rawDate, german) + (where.isEmpty() ? "" : " (" + where + ")"));
        if (!address.isEmpty()) {
            parts.add("<" + address + ">");
        }
        StringBuilder line = new StringBuilder();
        for (String part : parts) {
            if (line.length() > 0) {
                char last = line.charAt(line.length() - 1);
                line.append(last == '.' || last == '!' || last == '?' || last == '…' ? " " : ". ");
            }
            line.append(part);
        }
        return line.toString();
    }

    /**
     * The title of a source as a reader expects it. A search hit's title carries more: "PDF " in front, dots where it
     * was cut, and behind " - ", " | " or " – " the name of the site or a line of advertising. The dots become "…".
     * A tail goes only when it starts with the publisher's name, consists of words of the address, or ends in "!";
     * any other tail is a subtitle and stays ("Wearables im Beschäftigungsverhältnis - Was ist erlaubt?"). So does a
     * tail that goes on with a number behind the publisher's name: it names a work of the publisher, not the site
     * ("Einsatz von Personen-Notsignal-Anlagen - DGUV Regel 112-139").
     */
    static String title(String rawTitle, String rawPublisher, String url) {
        String title = plain(rawTitle);
        title = title.replaceFirst("^(?:\\[PDF\\]|PDF)\\s+", "").replaceAll("\\s*\\|\\s*", " | ");
        boolean truncated = TRUNCATED.matcher(title).find();
        if (truncated) {
            title = TRUNCATED.matcher(title).replaceFirst("").trim();
        }
        String host = VisibleAttribution.hostOf(url);
        List<String> names = publisherNames(rawPublisher);
        while (true) {
            int at = -1;
            Matcher part = TITLE_PART.matcher(title);
            while (part.find()) {
                at = part.start();
            }
            if (at <= 0) {
                break;
            }
            String tail = title.substring(at + 3).trim();
            if (!(startsWithName(tail, names) || ofHost(tail, host) || tail.endsWith("!"))) {
                break;
            }
            title = title.substring(0, at).trim();
            truncated = false;
        }
        return truncated ? title + " …" : title;
    }

    /** A text of a source with every run of spaces, the non-breaking ones too, as one space and none at its ends. */
    static String plain(String raw) {
        return raw == null ? "" : SPACES.matcher(raw).replaceAll(" ").trim();
    }

    /** The names a publisher goes by: the whole, the part before a bracket, and what stands in the bracket. */
    private static List<String> publisherNames(String rawPublisher) {
        List<String> names = new ArrayList<String>();
        String publisher = plain(rawPublisher);
        if (publisher.isEmpty()) {
            return names;
        }
        names.add(publisher);
        int open = publisher.indexOf('(');
        int close = publisher.lastIndexOf(')');
        if (open > 0 && close > open) {
            names.add(publisher.substring(0, open).trim());
            names.add(publisher.substring(open + 1, close).trim());
        }
        return names;
    }

    private static boolean startsWithName(String tail, List<String> names) {
        String lower = tail.toLowerCase(Locale.ROOT);
        for (String name : names) {
            String n = name.toLowerCase(Locale.ROOT);
            if (n.length() < 2 || !lower.startsWith(n)) {
                continue;
            }
            if (lower.length() == n.length()) {
                return true;
            }
            // "DGUV forum" starts with DGUV, "BSI-Standard 200-2" does not start with BSI: a compound is a subtitle,
            // and so is what goes on with a number ("DGUV Regel 112-139", "DGUV Vorschrift 1 erklärt")
            char next = lower.charAt(n.length());
            if (!Character.isLetterOrDigit(next) && next != '-'
                    && lower.substring(n.length()).codePoints().noneMatch(Character::isDigit)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a title's tail is the site's name: every word of it is a word of the host and one is more than its
     * ending ("DGUV forum" of forum.dguv.de, "autosen.com"), or its letters are those of the host ("tutoolio" of
     * tutool.io).
     */
    private static boolean ofHost(String tail, String host) {
        if (host.isEmpty()) {
            return false;
        }
        List<String> words = new ArrayList<String>();
        for (String word : host.split("[.-]")) {
            words.add(word);
        }
        String ending = words.get(words.size() - 1);
        boolean all = true;
        boolean more = false;
        int count = 0;
        for (String word : tail.toLowerCase(Locale.ROOT).split("[^\\p{L}\\d]+")) {
            if (word.isEmpty()) {
                continue;
            }
            count++;
            all &= words.contains(word);
            more |= words.contains(word) && !word.equals(ending);
        }
        if (count > 0 && all && more) {
            return true;
        }
        String letters = AttributionStyle.letters(tail);
        String rest = host;
        while (!letters.isEmpty() && rest.indexOf('.') > 0) {
            if (letters.equals(AttributionStyle.letters(rest))) {
                return true;
            }
            rest = rest.substring(rest.indexOf('.') + 1);
        }
        return false;
    }

    /**
     * The publisher as a reader expects it. The profile's publisher is the rater's free text: a bracket with a "/", a
     * " - " or a "," in it is the rater's remark and goes ("Arbeiterkammer Graz (GPA - Gewerkschaft/Kammer-Kontext)");
     * a bracket with a short form stays ("Deutsche Gesetzliche Unfallversicherung (DGUV)"). A publisher that is only
     * the address again, the host or its own label as the address writes it ("lora-wan.de", "hinte-messe"), says
     * nothing the address does not say and is left out: {@code ""}.
     */
    static String publisher(String rawPublisher, String url) {
        String publisher = plain(rawPublisher);
        publisher = REMARK.matcher(publisher).replaceAll("").trim();
        if (publisher.isEmpty()) {
            return "";
        }
        String host = VisibleAttribution.hostOf(url);
        String lower = publisher.toLowerCase(Locale.ROOT);
        if (!host.isEmpty() && (lower.equals(host) || lower.equals("www." + host)
                || lower.indexOf('.') > 0 && host.endsWith("." + lower)
                || publisher.equals(VisibleAttribution.nameOf(url).toLowerCase(Locale.ROOT)))) {
            return "";
        }
        return publisher;
    }

    /**
     * The date of a source in the one form the list uses: the day as 30.11.2023, the month as 12/2024, the year as
     * 2025 (English: as the profile gives it, 2023-11-30); "o. J." where the source shows none.
     */
    static String date(String rawDate, boolean german) {
        String date = rawDate == null ? "" : rawDate.trim();
        if (date.isEmpty()) {
            return german ? "o. J." : "n.d.";
        }
        Matcher iso = ISO_DATE.matcher(date);
        if (!german || !iso.matches()) {
            return date;
        }
        return iso.group(3) != null ? iso.group(3) + "." + iso.group(2) + "." + iso.group(1)
                : iso.group(2) != null ? iso.group(2) + "/" + iso.group(1) : iso.group(1);
    }

    /** The legal space of a source as the list names it, {@code ""} for the book's own, none or an unknown one. */
    static String spaceLabel(String space, String bookSpace, boolean german) {
        String s = space == null ? "" : space.trim().toUpperCase(Locale.ROOT);
        if (s.isEmpty() || s.equals(bookSpace == null ? "" : bookSpace.trim().toUpperCase(Locale.ROOT))) {
            return "";
        }
        switch (s) {
            case "DE":
                return german ? "Deutschland" : "Germany";
            case "AT":
                return german ? "Österreich" : "Austria";
            case "CH":
                return german ? "Schweiz" : "Switzerland";
            case "EU":
                return "EU";
            case "ANDERE":
                return german ? "anderer Rechtsraum" : "another legal space";
            default:
                return "";
        }
    }

    // ---------------------------------------------------------------------------------------- what stays open

    /**
     * The questions the book leaves open, in a reader's words: each question alone, under its chapter, with one
     * sentence on how it stands. The sentences are fixed; why the run left a question open
     * ({@link BookRun.QuestionLine#getReason()}) is for the run's report, not for the reader.
     */
    static String openQuestions(List<BookRun.QuestionLine> open, List<BookRun.Group> groups,
                                List<String> chapterTitles, boolean german) {
        if (open.isEmpty()) {
            return "";
        }
        Map<String, String> chapterOfGroup = new LinkedHashMap<String, String>();
        for (BookRun.Group group : groups) {
            chapterOfGroup.put(group.getId(), group.getChapterTitle() == null ? "" : group.getChapterTitle().trim());
        }
        Map<String, List<BookRun.QuestionLine>> byChapter = new LinkedHashMap<String, List<BookRun.QuestionLine>>();
        for (String chapter : chapterTitles) {
            byChapter.put(chapter, new ArrayList<BookRun.QuestionLine>());
        }
        List<BookRun.QuestionLine> loose = new ArrayList<BookRun.QuestionLine>();
        for (BookRun.QuestionLine line : open) {
            String chapter = chapterOfGroup.get(line.getQuestion().getGroupId());
            if (chapter == null || chapter.isEmpty()) {
                loose.add(line);
                continue;
            }
            if (!byChapter.containsKey(chapter)) {
                byChapter.put(chapter, new ArrayList<BookRun.QuestionLine>());
            }
            byChapter.get(chapter).add(line);
        }
        StringBuilder out = new StringBuilder();
        out.append(german ? "Diese Fragen beantwortet das Buch nicht; bei jeder steht, wie es um sie steht.\n\n"
                : "The book does not answer these questions; each is followed by how it stands.\n\n");
        boolean headed = false;
        for (Map.Entry<String, List<BookRun.QuestionLine>> chapter : byChapter.entrySet()) {
            if (chapter.getValue().isEmpty()) {
                continue;
            }
            int number = chapterTitles.indexOf(chapter.getKey()) + 1;
            out.append(german ? (number > 0 ? "Zu Kapitel " + number + " „" : "Zu „") + chapter.getKey() + "“:"
                    : (number > 0 ? "On chapter " + number + " \"" : "On \"") + chapter.getKey() + "\":")
                    .append("\n\n");
            headed = true;
            for (BookRun.QuestionLine line : chapter.getValue()) {
                out.append(questionLine(line, german));
            }
            out.append('\n');
        }
        if (!loose.isEmpty()) {
            if (headed) {
                out.append(german ? "Ohne eigenes Kapitel:\n\n" : "Without a chapter of their own:\n\n");
            }
            for (BookRun.QuestionLine line : loose) {
                out.append(questionLine(line, german));
            }
            out.append('\n');
        }
        return out.toString();
    }

    private static String questionLine(BookRun.QuestionLine line, boolean german) {
        String question = line.getQuestion().getText().replaceAll("\\s+", " ").trim();
        return "- " + question + (question.matches(".*[.!?…]$") ? " " : ". ") + standing(line, german) + "\n";
    }

    /**
     * How an open question stands, for the reader; one of four fixed sentences. A failed evidence check is said as
     * what it is: whether the sources answer the question is not known.
     */
    static String standing(BookRun.QuestionLine line, boolean german) {
        if (line.getState() == BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN) {
            return german ? "Die Prüfung der Quellen zu dieser Frage blieb unvollständig; ob sie eine Antwort "
                    + "enthalten, ist nicht geklärt."
                    : "The check of the sources for this question stayed incomplete; whether they hold an answer is "
                    + "not settled.";
        }
        if (line.getDirect() > 0) {
            return german ? "Die Quellen enthalten dazu Angaben, der Text des Buchs greift sie aber nicht auf."
                    : "The sources hold statements on it, but the text of the book does not take them up.";
        }
        if (line.getLeads() > 0) {
            return german ? "Die Quellen geben dazu nur Hinweise, keine belastbare Angabe."
                    : "The sources only give pointers on it, no statement to rely on.";
        }
        return german ? "In den ausgewerteten Quellen fand sich dazu keine belastbare Angabe."
                : "The evaluated sources hold no statement to rely on.";
    }

    /** The sections the plan held and the book lacks, each with the plain reason. */
    static String missing(List<WrittenSection> notWritten, boolean german) {
        if (notWritten.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        out.append(german ? "Diese geplanten Abschnitte fehlen im Buch:\n\n"
                : "These planned sections are missing in the book:\n\n");
        for (WrittenSection section : notWritten) {
            String chapter = section.getChapterTitle();
            out.append(german ? "- „" + section.getTitle() + "“" + (chapter.isEmpty() ? "" : " im Kapitel „" + chapter
                    + "“") : "- \"" + section.getTitle() + "\"" + (chapter.isEmpty() ? "" : " in the chapter \""
                    + chapter + "\"")).append(": ");
            if (section.getStatus() == WrittenSection.Status.OHNE_STOFF) {
                out.append(german ? "Zu ihm lag kein Quellentext vor, aus dem er hätte geschrieben werden können."
                        : "There was no source text to write it from.");
            } else if (section.getStatus() == WrittenSection.Status.FEHLER) {
                out.append(german ? "Er konnte wegen eines technischen Fehlers nicht geschrieben werden."
                        : "It could not be written because of a technical error.");
            } else if (section.getText().trim().isEmpty()) {
                out.append(german ? "Aus den Quellen entstand kein Text." : "No text came of the sources.");
            } else {
                out.append(german ? "Keiner seiner Sätze ließ sich an den zitierten Quellen belegen."
                        : "None of its sentences could be backed by the sources it cited.");
            }
            out.append('\n');
        }
        return out.append('\n').toString();
    }
}
