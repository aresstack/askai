package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.missionreport.MissionReport;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.TextShape;
import com.aresstack.askai.research.planwriter.VisibleAttribution;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.writer.CitationValidator;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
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
 * <li>Who speaks is named as a reader expects, and a percentage that rests on one source below the first tier says
 * whose figure it is ({@link AttributionStyle}).</li>
 * <li>The list of sources: titles without the tail a search hit carries, publishers without the rater's remarks,
 * dates in one form and "o. J." where a source shows none, the legal space where it is not the book's, and the day
 * the sources were evaluated.</li>
 * <li>The open questions stand in a reader's words, by chapter; why the run left each open is in its report. After
 * them stand the questions the book answers from one independent source only, each with its section.</li>
 * </ul>
 * The frame is built from the run's own figures (sources evaluated and cited, the day, the cited sources of another
 * legal space than the book's); it states nothing the run cannot back. The book of 10.12.2026 opened with the mission
 * as it was typed, an instruction to a program in nested quotation marks, and every chapter with a line that said the
 * contents list again: neither is printed any more.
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
    /** The legal spaces a source can come from that are not the book's; the EU's law holds in each of them. */
    private static final List<String> COUNTRIES = Arrays.asList("DE", "AT", "CH", "ANDERE");

    /**
     * The book and what the export counted while it made it, with where it prints each sentence of the written
     * sections ({@link MissionReport.BookPlaces}): the mission report lists sentences as the sentence check judged
     * them, and a reader finds them in the book under the book's numbers, restyled or not at all.
     */
    public static final class Book implements MissionReport.BookPlaces {
        private final String markdown;
        private final int figureNotes;
        private final int singleSourceQuestions;
        private final Weaknesses weaknesses;
        private final Map<String, String> headingsById;
        private final Map<String, String> headingsByTitle;
        private final List<AttributionChange> changes;
        private final Map<String, MissionReport.BookPlace> places;
        private final Map<String, Integer> numbers;

        Book(String markdown, int figureNotes, int singleSourceQuestions) {
            this(markdown, figureNotes, singleSourceQuestions, new Weaknesses());
        }

        Book(String markdown, int figureNotes, int singleSourceQuestions, Weaknesses weaknesses) {
            this(markdown, figureNotes, singleSourceQuestions, weaknesses, Collections.<String, String>emptyMap(),
                    Collections.<String, String>emptyMap());
        }

        /**
         * @param headingsById    the heading each written section stands under in the book, by its id: its own
         *                        title, or its neighbour's where it was folded into it ({@link #folded})
         * @param headingsByTitle the same by title, for a line that knows no section id
         */
        Book(String markdown, int figureNotes, int singleSourceQuestions, Weaknesses weaknesses,
             Map<String, String> headingsById, Map<String, String> headingsByTitle) {
            this(markdown, figureNotes, singleSourceQuestions, weaknesses, headingsById, headingsByTitle,
                    Collections.<AttributionChange>emptyList());
        }

        /** @param changes every sentence whose naming of a source the export changed, in the order of the book */
        Book(String markdown, int figureNotes, int singleSourceQuestions, Weaknesses weaknesses,
             Map<String, String> headingsById, Map<String, String> headingsByTitle, List<AttributionChange> changes) {
            this(markdown, figureNotes, singleSourceQuestions, weaknesses, headingsById, headingsByTitle, changes,
                    Collections.<String, MissionReport.BookPlace>emptyMap(), Collections.<String, Integer>emptyMap());
        }

        /**
         * @param places  where the book prints each sentence of the written sections, by {@link #key}
         * @param numbers the number the book gives each source it cites, by the source's id
         */
        Book(String markdown, int figureNotes, int singleSourceQuestions, Weaknesses weaknesses,
             Map<String, String> headingsById, Map<String, String> headingsByTitle, List<AttributionChange> changes,
             Map<String, MissionReport.BookPlace> places, Map<String, Integer> numbers) {
            this.places = Collections.unmodifiableMap(new LinkedHashMap<String, MissionReport.BookPlace>(places));
            this.numbers = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(numbers));
            this.changes = Collections.unmodifiableList(new ArrayList<AttributionChange>(changes));
            this.markdown = markdown;
            this.figureNotes = figureNotes;
            this.singleSourceQuestions = singleSourceQuestions;
            this.weaknesses = weaknesses;
            this.headingsById = headingsById;
            this.headingsByTitle = headingsByTitle;
        }

        /**
         * The heading in the book under which a question is answered: the title of its section, or of the neighbour
         * that took it in where that section had too few sentences of its own; the section's title where the book
         * prints none of it.
         */
        public String headingOf(BookRun.QuestionLine line) {
            String heading = line.getSectionId().isEmpty() ? headingsByTitle.get(line.getSection())
                    : headingsById.get(line.getSectionId());
            return heading == null || heading.isEmpty() ? line.getSection() : heading;
        }

        /**
         * Every sentence whose naming of a source the export changed ({@link AttributionStyle}), as written and as
         * printed, in the order of the book: a site word or a role put as the source's name, a speaker marked as
         * quoted, a spelling, a figure's bracket.
         */
        public List<AttributionChange> getAttributionChanges() {
            return changes;
        }

        /** What the export put right in the text and what weaknesses of the text are left in the printed book. */
        public Weaknesses getWeaknesses() {
            return weaknesses;
        }

        /** The book as one Markdown document. */
        public String getMarkdown() {
            return markdown;
        }

        /**
         * The sentences with a percentage that got a bracket naming their one source, which is not of the first tier
         * ("(Angabe von …)", {@link AttributionStyle#withFigureNote}).
         */
        public int getFigureNotes() {
            return figureNotes;
        }

        /** The answered questions the book lists as answered from one independent source only. */
        public int getSingleSourceQuestions() {
            return singleSourceQuestions;
        }

        /**
         * Where the book prints a sentence of a written section, the sentence as the section holds it (as the
         * sentence check and the mission report read it): the section's number and heading and the sentence with
         * the book's numbers and the style's changes; left out where the export does not print it (not covered, or
         * pointing back at a sentence that is not); "not found" where the export's form of it is not in the book
         * word for word, which is said rather than guessed.
         */
        @Override
        public MissionReport.BookPlace placeOf(String sectionId, String sentence) {
            MissionReport.BookPlace place = places.get(key(sectionId, sentence));
            return place == null ? MissionReport.BookPlace.notFound("") : place;
        }

        /** The number the book gives a source in its list, 0 when the book cites it nowhere. */
        @Override
        public int numberOf(String sourceId) {
            Integer number = numbers.get(sourceId);
            return number == null ? 0 : number;
        }

        static String key(String sectionId, String sentence) {
            return sectionId + "\n" + flat(sentence);
        }
    }

    /** One sentence whose naming of a source the export changed, with what the source list knows of its sources. */
    public static final class AttributionChange {
        private final String section;
        private final String before;
        private final String after;
        private final List<String> kinds;
        private final List<String> sources;

        AttributionChange(String section, String before, String after, List<String> kinds, List<String> sources) {
            this.section = section;
            this.before = before;
            this.after = after;
            this.kinds = Collections.unmodifiableList(new ArrayList<String>(kinds));
            this.sources = Collections.unmodifiableList(new ArrayList<String>(sources));
        }

        /** The number and heading of the section in the book: "1.2 Aufbau der Anlage". */
        public String getSection() {
            return section;
        }

        /** The sentence as the writer wrote it. */
        public String getBefore() {
            return before;
        }

        /** The sentence as the book prints it. */
        public String getAfter() {
            return after;
        }

        /** Which rules changed it. */
        public List<String> getKinds() {
            return kinds;
        }

        /** Per source the sentence cites: "[7] balkonkraftwerk.blog · eigener Name der Seite: Balkonkraftwerk · …". */
        public List<String> getSources() {
            return sources;
        }
    }

    /**
     * The weaknesses of the text the export puts right or finds in the printed book, by the six kinds the books of
     * 10.12.2026 showed: a source named by a word of its address or a role, one statement strung together once per
     * source, a section that opens with a reference to the one before, a section of one sentence, a sentence that runs
     * two constructions into one, a speaker that is none of the cited sources.
     */
    public static final class Weaknesses {
        int sitesNamed;
        int speakersNamed;
        int quotesCredited;
        int speakersLeft;
        int speakersOnce;
        int speakersRepeated;
        int restated;
        int sameStatementRuns;
        int sameStatementSentences;
        int pointsBackAtStart;
        int folded;
        int blended;

        /** Speakers named by a word of their address, put as the name the book gives the source. */
        public int getSitesNamed() {
            return sitesNamed;
        }

        /** Roles and made-up speakers of one word, put as the name of the cited source. */
        public int getSpeakersNamed() {
            return speakersNamed;
        }

        /** Speakers a cited source quotes, now marked "(zitiert nach …)". */
        public int getQuotesCredited() {
            return quotesCredited;
        }

        /** Speakers that are none of the cited sources and that stay as they are. */
        public int getSpeakersLeft() {
            return speakersLeft;
        }

        /**
         * Speakers a paragraph named again for the source that already spoke in it, taken out: the source is named
         * once per paragraph (A20 of the closing run).
         */
        public int getSpeakersOnce() {
            return speakersOnce;
        }

        /** Speakers a paragraph named again for the source that already spoke in it that stayed (they open it). */
        public int getSpeakersRepeated() {
            return speakersRepeated;
        }

        /** Printed sentences that say one statement once per source ({@link TextShape#restates}). */
        public int getRestated() {
            return restated;
        }

        /**
         * Printed runs of neighbouring sentences that say one statement once per source
         * ({@link com.aresstack.askai.research.planwriter.PlanSectionWriter#sameStatementRuns}, A19).
         */
        public int getSameStatementRuns() {
            return sameStatementRuns;
        }

        /** The sentences of those runs. */
        public int getSameStatementSentences() {
            return sameStatementSentences;
        }

        /** Printed sections whose first sentence points back at a sentence before it ({@link TextShape#pointsBack}). */
        public int getPointsBackAtStart() {
            return pointsBackAtStart;
        }

        /** Sections of fewer than {@link #MIN_SENTENCES} sentences folded into a neighbour of their chapter. */
        public int getFolded() {
            return folded;
        }

        /** Printed sentences that run two constructions into one ({@link TextShape#blended}). */
        public int getBlended() {
            return blended;
        }
    }

    /**
     * A section with fewer printed sentences is folded into its neighbour of the same chapter: the one before it, the
     * one after it when it is the first. The book of 10.12.2026 printed 1.3 as one sentence of 13 words under its
     * own heading. A chapter of one section keeps it.
     */
    public static final int MIN_SENTENCES = 2;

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
        return book(title, result, basket, language, zone, legalSpace).getMarkdown();
    }

    /** The book as {@link #markdown(String, BookRun.Result, SourceBasket, String)}, with what the export counted. */
    public static Book book(String title, BookRun.Result result, SourceBasket basket, String language) {
        return book(title, result, basket, language, ZoneId.systemDefault(),
                PlanSectionWriter.Options.defaults().getLegalSpace());
    }

    /**
     * The book as {@link #markdown(String, BookRun.Result, SourceBasket, String, ZoneId, String)}, with what the
     * export counted.
     */
    public static Book book(String title, BookRun.Result result, SourceBasket basket, String language, ZoneId zone,
                            String legalSpace) {
        return book(title, result.getOpening(), result.getSections(), result.getQuestionLines(), basket, language,
                zone, legalSpace);
    }

    /** The book from the parts of a run's result it is made of: the opening, the sections, the question lines. */
    static String markdown(String title, BookRun.Opening opening, List<WrittenSection> written,
                           List<BookRun.QuestionLine> lines, SourceBasket basket, String language, ZoneId zone,
                           String legalSpace) {
        return book(title, opening, written, lines, basket, language, zone, legalSpace).getMarkdown();
    }

    static Book book(String title, BookRun.Opening opening, List<WrittenSection> written,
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
        Map<String, String> bookNames = opening.getSourceNames();
        // the number the book prints each section with, by the section's id and in the order of the book; by its
        // title only for a question line that knows no id (of two sections with one title, the first)
        Map<String, String> labelsById = new LinkedHashMap<String, String>();
        Map<String, String> labelsByTitle = new LinkedHashMap<String, String>();
        Map<String, String> headings = new LinkedHashMap<String, String>();
        int figureNotes = 0;
        Weaknesses weaknesses = new Weaknesses();
        List<AttributionChange> changes = new ArrayList<AttributionChange>();
        Map<String, MissionReport.BookPlace> places = new LinkedHashMap<String, MissionReport.BookPlace>();
        StringBuilder contents = new StringBuilder();
        StringBuilder body = new StringBuilder();
        for (int c = 0; c < chapterTitles.size(); c++) {
            String chapter = chapterTitles.get(c);
            contents.append("- ").append(c + 1).append(' ').append(chapter).append('\n');
            body.append("## ").append(c + 1).append(' ').append(chapter).append("\n\n");
            List<List<WrittenSection>> units = folded(byChapter.get(chapter), texts);
            for (int i = 0; i < units.size(); i++) {
                List<WrittenSection> unit = units.get(i);
                weaknesses.folded += unit.size() - 1;
                WrittenSection host = host(unit, texts);
                String label = (c + 1) + "." + (i + 1);
                for (WrittenSection member : unit) {
                    labelsById.put(member.getSectionId(), label);
                    if (!labelsByTitle.containsKey(member.getTitle())) {
                        labelsByTitle.put(member.getTitle(), label);
                    }
                }
                headings.put(label, host.getTitle());
                contents.append("  - ").append(label).append(' ').append(host.getTitle()).append('\n');
                body.append("### ").append(label).append(' ').append(host.getTitle()).append("\n\n");
                StringBuilder joined = new StringBuilder();
                for (WrittenSection member : unit) {
                    joined.append(joined.length() == 0 ? "" : "\n\n").append(articles(renumber(
                            texts.get(member.getSectionId()), member.getCitations(), numbers)));
                }
                for (Map.Entry<String, Integer> entry : numbers.entrySet()) {
                    if (!speakers.containsKey(entry.getValue())) {
                        speakers.put(entry.getValue(), speaker(refs.get(entry.getKey()),
                                profiles.get(entry.getKey()), bookNames.getOrDefault(entry.getKey(), "")));
                    }
                }
                for (WrittenSection member : unit) {
                    for (WrittenSection.Citation citation : member.getCitations().values()) {
                        Integer number = numbers.get(citation.getSourceId());
                        if (number != null && speakers.containsKey(number)) {
                            speakers.get(number).cites(citation.getPassageText());
                        }
                    }
                }
                // the rules of style of a German book; in any language, whose figure a percentage of one source is
                AttributionStyle style = new AttributionStyle(speakers, german).subject(opening.getTitle());
                StringBuilder styled = new StringBuilder();
                boolean first = true;
                for (String paragraph : PARAGRAPHS.split(joined.toString())) {
                    String done = style.paragraph(paragraph);
                    // counted on the sentences as written: a host the style puts at the start of a sentence
                    // ("betriebsrat.com gibt an") is no sentence start to the splitter
                    for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(paragraph)) {
                        weaknesses.pointsBackAtStart += first && TextShape.pointsBack(sentence.getText(), german)
                                ? 1 : 0;
                        first = false;
                        weaknesses.restated += TextShape.restates(sentence.getText()) ? 1 : 0;
                        weaknesses.blended += german && TextShape.blended(sentence.getText()) ? 1 : 0;
                    }
                    for (List<CitationValidator.Sentence> run : PlanSectionWriter.sameStatementRuns(paragraph)) {
                        weaknesses.sameStatementRuns++;
                        weaknesses.sameStatementSentences += run.size();
                    }
                    styled.append(styled.length() == 0 ? "" : "\n\n").append(done);
                }
                for (AttributionStyle.Change change : style.changes()) {
                    List<String> cited = new ArrayList<String>();
                    for (Integer number : change.cited) {
                        cited.add("[" + number + "] " + style.describe(number));
                    }
                    changes.add(new AttributionChange(label + " " + host.getTitle(), change.before, change.after,
                            change.kinds, cited));
                }
                places(places, unit, texts, label + " „" + host.getTitle() + "“", styled.toString(), style.changes(),
                        numbers);
                figureNotes += style.figureNotes();
                weaknesses.sitesNamed += style.sitesNamed();
                weaknesses.speakersNamed += style.speakersNamed();
                weaknesses.quotesCredited += style.quotesCredited();
                weaknesses.speakersLeft += style.speakersLeft();
                weaknesses.speakersOnce += style.speakersOnce();
                weaknesses.speakersRepeated += style.speakersRepeated();
                body.append(styled).append("\n\n");
            }
        }

        List<BookRun.QuestionLine> open = new ArrayList<BookRun.QuestionLine>();
        List<BookRun.QuestionLine> single = new ArrayList<BookRun.QuestionLine>();
        for (BookRun.QuestionLine line : lines) {
            if (line.getState() != BookRun.QuestionLine.State.BEANTWORTET
                    && line.getState() != BookRun.QuestionLine.State.AUSSERHALB) {
                open.add(line);
            } else if (line.getState() == BookRun.QuestionLine.State.BEANTWORTET && line.getDirectSources() == 1) {
                // 0 is "not known": only a question known to rest on one source is listed
                single.add(line);
            }
        }
        boolean unanswered = !open.isEmpty() || !notWritten.isEmpty();
        boolean appendix = unanswered || !single.isEmpty();

        StringBuilder out = new StringBuilder();
        out.append("# ").append(bookTitle).append("\n\n");
        if (chapterTitles.isEmpty()) {
            out.append(german ? "Kein Abschnitt wurde geschrieben.\n\n" : "No section was written.\n\n");
        } else {
            out.append(frame(opening, basket, numbers.size(), day, elsewhere(numbers, profiles,
                    stating(body.toString(), written, texts, numbers), legalSpace, german), unanswered,
                    !single.isEmpty(), german)).append("\n\n");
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
            // answered questions are no open ones (A21 of the closing run: book A listed F002, answered from one
            // direct source, under "Offene Fragen"): the questions with one witness stand under a heading of their own
            if (unanswered) {
                out.append(german ? "## " + OPEN_HEADING_DE + "\n\n" : "## " + OPEN_HEADING_EN + "\n\n");
                out.append(openQuestions(open, opening.getGroups(), chapterTitles, german));
                out.append(missing(notWritten, german));
            }
            if (!single.isEmpty()) {
                out.append(german ? "## " + SINGLE_HEADING_DE + "\n\n" : "## " + SINGLE_HEADING_EN + "\n\n");
                out.append(singleSource(single, labelsById, labelsByTitle, headings, german));
            }
        }
        Map<String, String> printedById = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : labelsById.entrySet()) {
            printedById.put(entry.getKey(), headings.get(entry.getValue()));
        }
        Map<String, String> printedByTitle = new LinkedHashMap<String, String>();
        for (Map.Entry<String, String> entry : labelsByTitle.entrySet()) {
            printedByTitle.put(entry.getKey(), headings.get(entry.getValue()));
        }
        for (WrittenSection section : notWritten) {
            for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(section.getText())) {
                String key = Book.key(section.getSectionId(), sentence.getText());
                if (!places.containsKey(key)) {
                    places.put(key, MissionReport.BookPlace.notPrinted(""));
                }
            }
        }
        return new Book(out.toString(), figureNotes, single.size(), weaknesses, printedById, printedByTitle,
                changes, places, numbers);
    }

    /**
     * Where the book prints each sentence of the sections of one printed unit, the sentence as the section holds it:
     * not at all where the export left it out ({@link #withoutUncovered}); else in the form the export gives it, its
     * markers in the book's numbers ({@link #renumber}, {@link #articles}) and the style's change of it where there
     * is one, found word for word in the printed unit; "not found" where that form is not there.
     *
     * @param section the number and heading of the unit: {@code 2.1 „Heading“}
     * @param printed the unit as the book prints it
     * @param numbers the book's numbers so far; not changed (a sentence left out may cite a source the book does not)
     */
    private static void places(Map<String, MissionReport.BookPlace> places, List<WrittenSection> unit,
                               Map<String, String> texts, String section, String printed,
                               List<AttributionStyle.Change> changes, Map<String, Integer> numbers) {
        String book = flat(printed);
        Map<String, String> restyled = new LinkedHashMap<String, String>();
        for (AttributionStyle.Change change : changes) {
            String before = flat(change.before);
            if (!restyled.containsKey(before)) {
                restyled.put(before, flat(change.after));
            }
        }
        Map<String, Integer> fixed = new LinkedHashMap<String, Integer>(numbers);
        for (WrittenSection member : unit) {
            // the sentences the export kept, read by the same splitter as those of the section
            Set<String> kept = new HashSet<String>();
            String text = texts.get(member.getSectionId());
            for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(text)) {
                kept.add(sentence.getText());
            }
            for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(member.getText())) {
                String key = Book.key(member.getSectionId(), sentence.getText());
                if (places.containsKey(key)) {
                    continue;
                }
                if (!kept.contains(sentence.getText())) {
                    places.put(key, MissionReport.BookPlace.notPrinted(section));
                    continue;
                }
                String form = flat(articles(renumber(sentence.getText(), member.getCitations(), fixed)));
                String shown = restyled.containsKey(form) ? restyled.get(form) : form;
                places.put(key, book.contains(shown) ? MissionReport.BookPlace.printed(section, shown)
                        : MissionReport.BookPlace.notFound(section));
            }
        }
    }

    /** A text on one line: the sentence check reads a line break inside a paragraph as a blank. */
    private static String flat(String text) {
        return text == null ? "" : text.replace('\n', ' ');
    }

    // ------------------------------------------------------------------------------------------------ the frame

    /** The heading of the appendix of the questions the book does not answer and the sections it lacks. */
    static final String OPEN_HEADING_DE = "Offene Fragen";
    static final String OPEN_HEADING_EN = "Open questions";
    /** The heading of the appendix of the answered questions that only one source states directly (A21). */
    static final String SINGLE_HEADING_DE = "Fragen mit nur einer belegenden Quelle";
    static final String SINGLE_HEADING_EN = "Questions with only one source that states the answer";

    /**
     * What the book is, in one paragraph under its title: how many sources the run evaluated and how many the book
     * cites, the day of the evaluation, which cited sources speak for another legal space, what the numbers in
     * brackets are and where the open questions stand. Every figure is the run's own; a part the run has no figure
     * for is left out. The mission is not printed: it is an instruction to the program, not a sentence for a reader.
     *
     * @param elsewhere  the sentence on the cited sources of another legal space ({@link #elsewhere}), {@code ""}
     *                   when the book cites none
     * @param unanswered whether the appendix lists questions the book does not answer or sections it lacks
     * @param single     whether the appendix lists questions the book answers from one source only
     */
    static String frame(BookRun.Opening opening, SourceBasket basket, int cited, String day, String elsewhere,
                        boolean unanswered, boolean single, boolean german) {
        Set<String> read = new LinkedHashSet<String>();
        for (BookRun.BasketPassage passage : opening.getPassages()) {
            read.add(passage.getSourceId());
        }
        int collected = basket == null ? 0 : basket.getSources().size();
        int evaluated = !read.isEmpty() ? read.size() : collected;
        StringBuilder text = new StringBuilder();
        // first the figure a reader can count in the list of sources, then what the run read, said as what it is
        // (A21 of the closing run: "aus 119 ausgewerteten Quellen" stood nowhere else in the book)
        if (cited > 0) {
            text.append(german ? "Dieses Buch zitiert " + cited + (cited == 1 ? " Quelle." : " Quellen.")
                    : "This book cites " + cited + (cited == 1 ? " source." : " sources."));
        }
        if (evaluated >= cited && evaluated > 0 && cited > 0) {
            boolean ofBasket = collected > evaluated && !read.isEmpty();
            text.append(' ').append(german ? "Gelesen wurden dafür Passagen aus " + evaluated + (ofBasket ? " von "
                    + collected + " gesammelten Quellen." : evaluated == 1 ? " Quelle." : " Quellen.")
                    : "Passages of " + evaluated + (ofBasket ? " of " + collected + " collected sources"
                    : evaluated == 1 ? " source" : " sources") + " were read for it.");
        }
        if (!day.isEmpty()) {
            text.append(text.length() == 0 ? "" : " ").append(german ? "Stand der Auswertung: " + day + "."
                    : "The sources were evaluated on " + day + ".");
        }
        if (cited > 0) {
            text.append(text.length() == 0 ? "" : " ").append(german ? "Die Ziffern in eckigen Klammern nennen die "
                    + "Quelle einer Aussage; das Verzeichnis steht unter „Quellen“."
                    : "The numbers in square brackets name the source of a statement; the list stands under "
                    + "\"Sources\".");
        }
        if (elsewhere != null && !elsewhere.isEmpty()) {
            text.append(text.length() == 0 ? "" : " ").append(elsewhere);
        }
        if (unanswered || single) {
            String what = german
                    ? (unanswered && single ? "Was das Buch nicht beantwortet, steht am Ende unter „" + OPEN_HEADING_DE
                    + "“, welche Fragen nur eine Quelle direkt belegt, unter „" + SINGLE_HEADING_DE + "“."
                    : unanswered ? "Was das Buch nicht beantwortet, steht am Ende unter „" + OPEN_HEADING_DE + "“."
                    : "Welche Fragen nur eine Quelle direkt belegt, steht am Ende unter „" + SINGLE_HEADING_DE + "“.")
                    : (unanswered && single ? "What the book does not answer stands at the end under \""
                    + OPEN_HEADING_EN + "\", which questions only one source states directly under \""
                    + SINGLE_HEADING_EN + "\"."
                    : unanswered ? "What the book does not answer stands at the end under \"" + OPEN_HEADING_EN + "\"."
                    : "Which questions only one source states directly stands at the end under \"" + SINGLE_HEADING_EN
                    + "\".");
            text.append(text.length() == 0 ? "" : " ").append(what);
        }
        return text.toString();
    }

    /** A zu-infinitive at the end of its clause: "anzumelden", "zu sichern", "zu regeln". */
    private static final String INFINITIVE = "(?:zu\\s+\\p{Ll}{2,}(?:en|ern|eln)|\\p{Ll}{2,}zu\\p{Ll}{2,}(?:en|ern|eln))"
            + "(?=\\s*(?:[.,;:!?\\[(–]|$))";

    /**
     * A sentence that states a duty, a leave, a ban or a limit that holds now: a modal verb of duty or leave in the
     * present ("muss", "dürfen"; also a practical "müssen … berücksichtigen", which no pattern tells apart from a duty,
     * and a line kept too often only says what it said before); a duty, a leave or a ban in the present ("ist
     * verpflichtet", "sind verboten", "ist keine Genehmigung erforderlich", "ist Pflicht"); "ist … anzumelden", "hat
     * … zu sichern" with the infinitive at the end of its clause, not "hat zu den größten Städten gehört"; "gilt eine
     * Meldepflicht", "besteht die Pflicht", "die Kennzeichnungspflicht gilt"; "schreibt … vor"; a limit value (not a
     * peak: "ihren Höchstwert"); a paragraph or an article of a law ("§ 3 ASchG", "§ 96 Abs. 1 Z 3 ArbVG", "Art. 6
     * Abs. 1 lit. f DSGVO"); in English "must", "shall", "is legally required to", "is not allowed", "exposure limit".
     * A rule of the past is none: the Hanse book of 11.12.2026 cited four sources of another legal space only with
     * what the statutes of the time forbade ("mussten", "verboten die Heirat", "Stapelverbot"). No exclusion for an
     * epistemic "muss … gewesen sein": it would also clear "müssen fünf Jahre in Österreich gelebt haben".
     */
    static final Pattern STATES_NORM = Pattern.compile("(?<![\\p{L}\\d])(?iu:muss|muß|müssen|darf|dürfen)(?![\\p{L}\\d])"
            + "|(?<![\\p{L}\\d])(?iu:ist|sind|wird|werden)(?![\\p{L}\\d])[^.;:!?]{0,60}?(?<![\\p{L}\\d])"
            + "(?:verpflichtet|vorgeschrieben|verboten|untersagt|erlaubt|zulässig|unzulässig|\\p{Ll}+pflichtig)"
            + "(?![\\p{L}\\d])"
            // a predicative within the clause: no comma between ("Es ist wichtig, die Anlage zu prüfen" is none)
            + "|(?<![\\p{L}\\d])(?iu:ist|sind|wird|werden)(?![\\p{L}\\d])[^.,;:!?]{0,60}?(?<![\\p{L}\\d])"
            + "(?:gestattet|berechtigt|befugt|erforderlich|notwendig|[Pp]flicht)(?![\\p{L}\\d])"
            + "|(?<![\\p{L}\\d])(?iu:ist|sind)(?![\\p{L}\\d])[^.,;:!?]{0,60}?(?<![\\p{L}\\d])" + INFINITIVE
            + "|(?<![\\p{L}\\d])(?iu:hat|haben)(?![\\p{L}\\d])[^.;:!?]{0,80}?(?<![\\p{L}\\d])"
            + "(?:zu\\s+sein(?=\\s*(?:[.,;:!?\\[(–]|$))|" + INFINITIVE + ")"
            + "|(?<![\\p{L}\\d])(?iu:besteht|bestehen|gilt|gelten)(?![\\p{L}\\d])[^.;:!?]{0,40}?"
            + "(?iu:\\p{L}*pflicht(?:en|ung(?:en)?)?)(?![\\p{L}\\d])"
            + "|(?<![\\p{L}\\d])\\p{L}+pflicht(?:en)?\\s+(?:gilt|gelten|besteht|bestehen)(?![\\p{L}\\d])"
            + "|(?<![\\p{L}\\d])(?:schreibt|schreiben)(?![\\p{L}\\d])[^.;:!?]{0,80}?\\svor(?![\\p{L}\\d])"
            + "|(?<![\\p{L}\\d])(?:Verboten|Untersagt|Erlaubt|Zulässig|Unzulässig|Vorgeschrieben|Gestattet)"
            + "\\s+(?:ist|sind)(?![\\p{L}\\d])"
            + "|(?<![\\p{L}\\d])(?iu:verpflichtet|verpflichten)\\s+(?:den|die|das|dem|alle|jeden|jede|\\p{Lu}\\p{Ll}+)"
            + "(?![\\p{L}\\d])"
            + "|(?iu:grenzwert|(?:zulässig|erlaubt)\\p{L}*\\s+höchstwert)"
            + "|(?:§§?|Art\\.|Artikel|Article)\\s*\\d+[a-z]?(?:\\s+(?:(?:Abs\\.|Absatz|S\\.|Satz|Nr\\.|Z|Ziff\\.)"
            + "\\s*\\d+[a-z]?|lit\\.\\s*[a-z]))*\\s+(?:der\\s+|des\\s+)?\\p{Lu}\\p{L}*\\p{Lu}"
            // not "have to": "historians have to rely on later copies"
            + "|(?<![\\p{L}\\d])(?iu:must|shall|may\\s+not"
            + "|(?:is|are)\\s+(?:\\p{L}+ly\\s+|also\\s+)?(?:required|obliged|obligated)\\s+to"
            + "|(?:is|are)\\s+(?:prohibited|forbidden|mandatory|not\\s+(?:permitted|allowed))"
            + "|(?:occupational\\s+)?exposure\\s+limits?|limit\\s+values?)(?![\\p{L}\\d])");

    /**
     * The numbers of the cited sources that state a rule of their legal space in the book: a printed sentence that
     * cites them states a duty, a leave or a limit ({@link #STATES_NORM}), or the sentence check left a sentence that
     * cites them marked as a rule of another legal space without its place
     * ({@link WrittenSection.Mark.Kind#RECHTSRAUM_OFFEN}).
     *
     * @param body    the book's sections as printed, markers in the book's numbers
     * @param written the written sections, for their marks
     * @param texts   the printed text of each section by its id, before the book's numbers
     * @param numbers the cited sources with the numbers of the book
     */
    static Set<Integer> stating(String body, List<WrittenSection> written, Map<String, String> texts,
                                Map<String, Integer> numbers) {
        Set<Integer> out = new TreeSet<Integer>();
        for (String paragraph : PARAGRAPHS.split(body == null ? "" : body)) {
            if (paragraph.trim().startsWith("#")) {
                continue;
            }
            for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(paragraph)) {
                if (!STATES_NORM.matcher(sentence.getText()).find()) {
                    continue;
                }
                Matcher group = BOOK_MARKER.matcher(sentence.getText());
                while (group.find()) {
                    for (String part : group.group(1).split(", ")) {
                        if (!"?".equals(part)) {
                            out.add(Integer.valueOf(part));
                        }
                    }
                }
            }
        }
        for (WrittenSection section : written) {
            String text = texts.get(section.getSectionId());
            for (WrittenSection.Mark mark : section.getMarks()) {
                if (mark.getKind() != WrittenSection.Mark.Kind.RECHTSRAUM_OFFEN || text == null
                        || mark.getSentence().isEmpty() || !text.contains(mark.getSentence())) {
                    continue;
                }
                Matcher marker = MARKER.matcher(mark.getSentence());
                while (marker.find()) {
                    for (String part : marker.group(1).split("[,;]")) {
                        WrittenSection.Citation citation = section.getCitations().get(Integer.valueOf(part.trim()));
                        Integer number = citation == null ? null : numbers.get(citation.getSourceId());
                        if (number != null) {
                            out.add(number);
                        }
                    }
                }
            }
        }
        return out;
    }

    /**
     * One sentence on the cited sources that speak for another legal space than the book's, by the numbers the book
     * cites them with: "Die Quelle [2] bezieht sich auf Österreich; was sie zu Pflichten und Grenzwerten sagt, gilt
     * dort." It says what the source profile knows: whose law and authorities the source speaks for, not where it
     * was published (a page at a German address that explains Austrian law is rated AT).
     * The writer does not say so in the text (its note would put "in Österreich" into every sentence of such a
     * source, technical facts included), and the list of sources says it only at the end. A source counts when its
     * profile names a country that is not the book's ({@link #COUNTRIES}); the EU's law holds in the book's country
     * too, and a source without a legal space or without a profile says nothing on it. {@code ""} when the book cites
     * no such source.
     *
     * @param numbers  the cited sources with the numbers of the book, in the order of their numbers
     * @param profiles the source profiles of the run by source id
     */
    static String elsewhere(Map<String, Integer> numbers, Map<String, SourceRating> profiles, String legalSpace,
                            boolean german) {
        return elsewhere(numbers, profiles, new HashSet<Integer>(numbers.values()), legalSpace, german);
    }

    /**
     * {@link #elsewhere(Map, Map, String, boolean)} for the sources that state a rule of their legal space in the
     * book only ({@link #stating}): a source of another legal space that gives history or technical facts holds
     * nothing "there" (the Hanse book of 11.12.2026 said so of four sources on the statutes of the time).
     *
     * @param stating the numbers of the sources a printed sentence of which states a rule
     */
    static String elsewhere(Map<String, Integer> numbers, Map<String, SourceRating> profiles, Set<Integer> stating,
                            String legalSpace, boolean german) {
        String own = legalSpace == null ? "" : legalSpace.trim().toUpperCase(Locale.ROOT);
        Map<String, List<Integer>> bySpace = new LinkedHashMap<String, List<Integer>>();
        for (String space : COUNTRIES) {
            bySpace.put(space, new ArrayList<Integer>());
        }
        int count = 0;
        for (Map.Entry<String, Integer> entry : numbers.entrySet()) {
            SourceRating profile = profiles == null ? null : profiles.get(entry.getKey());
            String space = profile == null || !profile.isOk() || profile.getJurisdiction() == null ? ""
                    : profile.getJurisdiction().name();
            if (bySpace.containsKey(space) && !space.equals(own) && stating.contains(entry.getValue())) {
                bySpace.get(space).add(entry.getValue());
                count++;
            }
        }
        if (count == 0) {
            return "";
        }
        List<String> parts = new ArrayList<String>();
        for (Map.Entry<String, List<Integer>> space : bySpace.entrySet()) {
            List<Integer> its = space.getValue();
            if (its.isEmpty()) {
                continue;
            }
            Collections.sort(its);
            boolean one = its.size() == 1;
            boolean first = parts.isEmpty();
            parts.add(german ? (first ? "Die " : "die ") + (one ? "Quelle " : "Quellen ") + listed(its, " und ")
                    + (one ? " bezieht sich " : " beziehen sich ") + origin(space.getKey(), true)
                    : (first ? (one ? "Source " : "Sources ") : (one ? "source " : "sources ")) + listed(its, " and ")
                    + (one ? " relates " : " relate ") + origin(space.getKey(), false));
        }
        boolean several = parts.size() > 1;
        return String.join(", ", parts) + (german
                ? "; was " + (count == 1 ? "sie zu Pflichten und Grenzwerten sagt" : "sie zu Pflichten und "
                + "Grenzwerten sagen") + ", gilt " + (several ? "jeweils dort." : "dort.")
                : "; what " + (count == 1 ? "it says" : "they say") + " on duties and limit values holds there"
                + (several ? " in each case." : "."));
    }

    /** The numbers as markers in a row: "[2]", "[2] und [7]", "[2], [7] und [9]". */
    private static String listed(List<Integer> numbers, String and) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < numbers.size(); i++) {
            out.append(i == 0 ? "" : i == numbers.size() - 1 ? and : ", ").append('[').append(numbers.get(i))
                    .append(']');
        }
        return out.toString();
    }

    /** The legal space a source speaks for, as the frame says it: "auf Österreich", "to Austria". */
    private static String origin(String space, boolean german) {
        switch (space) {
            case "DE":
                return german ? "auf Deutschland" : "to Germany";
            case "AT":
                return german ? "auf Österreich" : "to Austria";
            case "CH":
                return german ? "auf die Schweiz" : "to Switzerland";
            default:
                return german ? "auf einen anderen Rechtsraum" : "to another legal space";
        }
    }

    // ----------------------------------------------------------------------------------------------- the text

    /**
     * The section's text without the sentences the sentence check left marked as not covered
     * ({@link WrittenSection.Mark.Kind#NICHT_GEDECKT}): no passage the sentence cites carries it, and the writer's one
     * attempt to write it again did not help; and without the sentences that cite no passage at all
     * ({@link WrittenSection.Mark.Kind#OHNE_BELEG}): only evidence is content (A18 of the closing run, 12.12.2026), so
     * an opening sentence the writer added without a source goes too, and so does a section whose writer named its
     * sources in words and never by number. The marks stay in the section and in the mission report. A sentence that
     * follows in the same paragraph, or opens the next one where it ends the paragraph, and points back
     * ({@link BookDuplicates#pointsBack}: it opens with "Dies", "Diese", "Dabei", or "dies", "dabei", "hierbei" or
     * "dadurch" stands before its first comma, as behind a speaker: "Nach Angaben des Herstellers ermöglicht dies …")
     * goes with the one it points at: alone it would say "this" of the sentence before, which is another one now. The
     * repeats are taken out by the same reading ({@link BookDuplicates#drop}).
     */
    static String withoutUncovered(WrittenSection section) {
        String text = section.getText().trim();
        for (WrittenSection.Mark mark : section.getMarks()) {
            if (!unprinted(mark) || mark.getSentence().isEmpty()) {
                continue;
            }
            int at = text.indexOf(mark.getSentence());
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

    /** Whether a written section cites no passage in any sentence (its sentences are all marked so). */
    static boolean uncitedOnly(WrittenSection section) {
        for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(section.getText())) {
            if (!sentence.getCited().isEmpty()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a written section prints nothing for want of citations (A18): it has text, nothing of it is printed,
     * and no sentence of it is marked not covered; its sentences cite nothing, or point back at one that cites
     * nothing (the review of 12.12.2026).
     */
    static boolean emptiedByUncited(WrittenSection section) {
        if (section.getText().trim().isEmpty() || !withoutUncovered(section).isEmpty()) {
            return false;
        }
        for (WrittenSection.Mark mark : section.getMarks()) {
            if (mark.getKind() == WrittenSection.Mark.Kind.NICHT_GEDECKT) {
                return false;
            }
        }
        return true;
    }

    /** Whether a mark keeps its sentence out of the book: not covered, or no citation at all. */
    static boolean unprinted(WrittenSection.Mark mark) {
        return mark.getKind() == WrittenSection.Mark.Kind.NICHT_GEDECKT
                || mark.getKind() == WrittenSection.Mark.Kind.OHNE_BELEG;
    }

    /**
     * The place behind the sentences from {@code from} up to {@code limit} that point back plainly
     * ({@link BookDuplicates#pointsBack}), one after the other; {@code from} when the first does not.
     */
    private static int pointingBack(String text, int from, int limit, boolean acrossParagraph) {
        int end = from;
        boolean first = true;
        for (CitationValidator.Sentence next : CitationValidator.sentencesOf(text.substring(from, limit))) {
            // the first sentence of the next paragraph only with a bare pointing word ("Dies", not "Diese Systeme")
            boolean points = acrossParagraph && first ? TextShape.pointsBackBare(next.getText())
                    : BookDuplicates.pointsBack(next.getText());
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

    /**
     * What {@link AttributionStyle} knows of a source: its address, its publisher as the list prints it, whether it
     * speaks for itself, and its tier by its kind ({@link SourceTiers#tierOf}).
     */
    private static AttributionStyle.Source speaker(SourceBasket.SourceRef ref, SourceRating profile,
                                                  String bookName) {
        boolean rated = profile != null && profile.isOk();
        String url = address(ref, profile);
        return new AttributionStyle.Source(url, rated ? publisher(profile.getPublisher(), url) : "",
                rated && profile.needsAttribution(), SourceTiers.tierOf(profile), bookName);
    }

    /**
     * The sections of one chapter as the book prints them: a section of fewer than {@link #MIN_SENTENCES} sentences
     * goes with the one before it, the first with the one after it; a chapter of one section stays as it is.
     */
    static List<List<WrittenSection>> folded(List<WrittenSection> sections, Map<String, String> texts) {
        List<List<WrittenSection>> units = new ArrayList<List<WrittenSection>>();
        List<WrittenSection> waiting = new ArrayList<WrittenSection>();
        for (WrittenSection section : sections) {
            boolean small = sections.size() > 1 && CitationValidator.sentencesOf(texts.get(section.getSectionId()))
                    .size() < MIN_SENTENCES;
            if (small && !units.isEmpty()) {
                units.get(units.size() - 1).add(section);
            } else if (small) {
                waiting.add(section);
            } else {
                List<WrittenSection> unit = new ArrayList<WrittenSection>(waiting);
                unit.add(section);
                waiting.clear();
                units.add(unit);
            }
        }
        if (!waiting.isEmpty()) {
            // only small sections in this chapter: they stay together under the first one's heading
            units.add(new ArrayList<WrittenSection>(waiting));
        }
        return units;
    }

    /** The section whose heading a printed unit carries: its first one of {@link #MIN_SENTENCES} sentences or more. */
    private static WrittenSection host(List<WrittenSection> unit, Map<String, String> texts) {
        for (WrittenSection section : unit) {
            if (CitationValidator.sentencesOf(texts.get(section.getSectionId())).size() >= MIN_SENTENCES) {
                return section;
            }
        }
        return unit.get(0);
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

    /**
     * The questions the book answers from one independent source only, after the open ones: each question with the
     * number and title of the section that answers it, in the order of the book. A question counts as answered as
     * soon as one printed sentence cites one of its direct passages; where all of them come from one source, the
     * reader should know that the answer has one witness. The book of 10.12.2026 listed 11 open questions and counted
     * 14 more as answered that rest on one source each.
     *
     * @param single        the answered questions whose direct evidence comes from exactly one independent source
     * @param labelsById    the number of each section of the book by its id, in the order of the book
     * @param labelsByTitle the number of the first section of each title, for a line that knows no section id: two
     *                      chapters can each hold a section "Grundlagen", and the title alone would send a question
     *                      of 3.1 to 1.1
     */
    static String singleSource(List<BookRun.QuestionLine> single, Map<String, String> labelsById,
                               Map<String, String> labelsByTitle, boolean german) {
        return singleSource(single, labelsById, labelsByTitle, Collections.<String, String>emptyMap(), german);
    }

    /**
     * @param headings the title each label is printed with; a section folded into a neighbour
     *                 ({@link #folded}) is named by the heading it stands under
     */
    static String singleSource(List<BookRun.QuestionLine> single, Map<String, String> labelsById,
                               Map<String, String> labelsByTitle, Map<String, String> headings, boolean german) {
        if (single.isEmpty()) {
            return "";
        }
        List<String> inOrder = new ArrayList<String>(new LinkedHashSet<String>(labelsById.values()));
        final Map<BookRun.QuestionLine, String> labels = new java.util.IdentityHashMap<BookRun.QuestionLine, String>();
        List<BookRun.QuestionLine> ordered = new ArrayList<BookRun.QuestionLine>();
        List<BookRun.QuestionLine> elsewhere = new ArrayList<BookRun.QuestionLine>();
        for (BookRun.QuestionLine line : single) {
            String label = line.getSectionId().isEmpty() ? labelsByTitle.get(line.getSection())
                    : labelsById.get(line.getSectionId());
            if (label == null) {
                elsewhere.add(line);
            } else {
                labels.put(line, label);
            }
        }
        for (String label : inOrder) {
            for (BookRun.QuestionLine line : single) {
                if (label.equals(labels.get(line))) {
                    ordered.add(line);
                }
            }
        }
        ordered.addAll(elsewhere);
        StringBuilder out = new StringBuilder();
        out.append(german ? "Diese Fragen beantwortet das Buch, aber nur eine unabhängige Quelle belegt sie direkt; "
                + "was es sonst dazu zitiert, gibt denselben Text wieder oder höchstens Hinweise:\n\n"
                : "The book answers these questions, but only one independent source states the answer directly; "
                + "what else it cites on them repeats the same text or gives leads at most:\n\n");
        for (BookRun.QuestionLine line : ordered) {
            String question = line.getQuestion().getText().replaceAll("\\s+", " ").trim();
            String label = labels.get(line);
            out.append("- ").append(question);
            if (label != null) {
                String heading = headings.getOrDefault(label, line.getSection());
                out.append(german ? " (Abschnitt " + label + " „" + heading + "“)"
                        : " (section " + label + " \"" + heading + "\")");
            }
            out.append('\n');
        }
        return out.append('\n').toString();
    }

    private static String questionLine(BookRun.QuestionLine line, boolean german) {
        String question = line.getQuestion().getText().replaceAll("\\s+", " ").trim();
        return "- " + question + (question.matches(".*[.!?…]$") ? " " : ". ") + standing(line, german) + "\n";
    }

    /**
     * How an open question stands, for the reader; one of five fixed sentences. A failed evidence check is said as
     * what it is: whether the sources answer the question is not known. A question whose section was written and of
     * which the book prints nothing (A18 of the closing run: its writer named no source by number) is told as a gap,
     * as a question with leads only is: the sources hold statements, the book has no text it can back with them.
     */
    static String standing(BookRun.QuestionLine line, boolean german) {
        if (line.getState() == BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN) {
            return german ? "Die Prüfung der Quellen zu dieser Frage blieb unvollständig; ob sie eine Antwort "
                    + "enthalten, ist nicht geklärt."
                    : "The check of the sources for this question stayed incomplete; whether they hold an answer is "
                    + "not settled.";
        }
        if (line.getDirect() > 0 && line.isSectionUnprinted()) {
            return german ? "Die Quellen enthalten dazu Angaben; der Abschnitt dazu ließ sich aber nicht mit "
                    + "Quellenangaben schreiben und fehlt deshalb im Buch."
                    : "The sources hold statements on it, but its section could not be written with citations and is "
                    + "therefore missing from the book.";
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
            } else if (uncitedOnly(section)) {
                out.append(german ? "Sein Text nannte zu keinem Satz eine Quelle, und ohne Quellenangabe druckt das "
                        + "Buch keinen Satz." : "Its text named no source for any sentence, and the book prints no "
                        + "sentence without one.");
            } else if (emptiedByUncited(section)) {
                out.append(german ? "Seine Sätze ohne Quellenangabe druckt das Buch nicht, und die übrigen verwiesen "
                        + "auf sie zurück." : "The book prints none of its sentences without a source, and the others "
                        + "pointed back at them.");
            } else {
                out.append(german ? "Keiner seiner Sätze ließ sich an den zitierten Quellen belegen."
                        : "None of its sentences could be backed by the sources it cited.");
            }
            out.append('\n');
        }
        return out.append('\n').toString();
    }
}
