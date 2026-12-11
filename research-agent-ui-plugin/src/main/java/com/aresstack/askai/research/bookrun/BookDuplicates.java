package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.planwriter.TextShape;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.writer.CitationValidator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a book says twice from the same passage, taken out once the whole book is written. Every question is judged on
 * its own against the passages nearest to it, so one passage can be direct evidence in several sections, and the
 * writer of a later section states it again in other words; inside a section the same happens between its key points.
 * The first real book (9.12.2026) said in 1.3 and again in 2.1 that an acceleration sensor can release an airbag worn
 * on the back, and in 1.2 and 4.3 that false alarms lead to alarm fatigue.
 *
 * <p>The rule is narrow on purpose and needs no model. Of two sentences the later one goes when
 * <ul>
 * <li>both cite one passage at least (the second real book, 10.12.2026: the later sentence cited a second passage
 * beside the shared one, "[5, 15]" after "[15]", and stayed),</li>
 * <li>it has at least {@link #MIN_CONTENT_WORDS} content words and says what the earlier one says (inflected forms and
 * the infinitive with "zu" of a separable verb count as the same word), which is one of three:
 * {@link #SHARE_PERCENT} % of its content words occur in the earlier one; or both hold the same numbers, at least one
 * of them a figure of its own (the 2 of "CO2" is part of a name), and {@link #SAME_NUMBERS_PERCENT} % of its content
 * words occur in the earlier one (the figure is the statement); or both hold the same numbers or none,
 * {@link #CONTAINED_PERCENT} % of the content words of the earlier one, which has {@link #MIN_CONTENT_WORDS} itself,
 * occur in the later one, and {@link #SAME_NUMBERS_PERCENT} % of the later one's own occur in the earlier one (the
 * later one is the earlier one with a frame around it: "Ein praktisches Beispiel … findet sich in Singapur, wo …";
 * a long sentence that holds a short earlier one and goes on with facts of its own is no frame),</li>
 * <li>who speaks is no content: "Nach Angaben des Herstellers Hinte-Messe" in both sentences is no word they share
 * ({@link #SPEAKER}; two sentences of one source that both name it, as the writer is asked to, would otherwise share
 * three or four words before they say anything),</li>
 * <li>it holds no number the earlier one lacks ("8 Stunden" and "bei Kälte 5 Stunden" are two statements),</li>
 * <li>both deny and restrict with the same words or with none ("ist zulässig" and "ist nicht zulässig", "mit" and
 * "ohne Betriebsvereinbarung" say the opposite with the same content words), and no word of the one is a word of the
 * other with "un" before it ("zulässig", "unzulässig"),</li>
 * <li>the next sentence of its paragraph does not refer back at it ({@link #refersBack}): it opens with "Dies",
 * "Diese", "Dabei", or "dies", "dabei", "hierbei" or "dadurch", or a demonstrative before its noun ("dieser
 * Erlaubnis", "solchen Gründen") stands before its first comma ("Nach Angaben des Herstellers ermöglicht dies …"; the book of 10.12.2026 dropped the
 * first sentence of 2.3 as a repeat of 2.2 and opened the section with "Eine Verweigerung dieser Erlaubnis …"),</li>
 * <li>and the earlier one stands unmarked in the book, or the later one is marked too: a sentence the check did not
 * let pass is no reason to take out one it did. An earlier sentence marked as not covered by its passages never
 * stands for a later one, marked or not: the book does not print it ({@link BookRunExport#withoutUncovered}), so the
 * statement would be in neither place. The same holds for a covered sentence that follows it in its paragraph and
 * points back ({@link #pointsBack}): the export takes it out with the one it points at.</li>
 * </ul>
 * The sentences that stay keep their wording to the letter, so the verdicts of the sentence check, which are found by
 * the text of a sentence, still belong to them. A paragraph that would read as other sentences without the dropped one
 * (a sentence that then runs into the one before it) is left as it was.
 */
public final class BookDuplicates {

    /** A later sentence with fewer content words is too short to be called a repeat. */
    public static final int MIN_CONTENT_WORDS = 4;
    /**
     * The share of the later sentence's content words the earlier one must hold. 70 until the book of 10.12.2026: a
     * repeat with a framing clause before it reached 67 % and stayed.
     */
    public static final int SHARE_PERCENT = 60;
    /** That share when both sentences hold the same numbers and at least one. */
    public static final int SAME_NUMBERS_PERCENT = 50;
    /**
     * The share of the earlier sentence's content words the later one must hold to be the earlier one with a frame
     * around it; both hold the same numbers or none, and {@link #SAME_NUMBERS_PERCENT} % of the later one's own
     * content words stand in the earlier one.
     */
    public static final int CONTAINED_PERCENT = 80;
    /** A content word has at least this many letters. */
    static final int CONTENT_LETTERS = 4;
    /** Two forms of one word: the shorter has at least this many letters and the longer adds at most {@link #ENDING}. */
    static final int STEM_LETTERS = 5;
    static final int ENDING = 3;

    private static final Pattern MARKER = Pattern.compile("\\[\\d{1,3}(?:\\s*[,;]\\s*\\d{1,3})*\\]");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)*");
    /** A number that stands for itself: no letter touches it, so not the 2 of "CO2" or the 19 of "Covid-19". */
    private static final Pattern FIGURE = Pattern.compile(
            "(?<![\\p{L}\\d.,])(?<!\\p{L}-)\\d++(?:[.,]\\d++)*+(?!\\p{L})");
    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    /** A sentence that opens so points back at the one before it; without that one it points at nothing. */
    static final Pattern POINTS_BACK = TextShape.POINTS_BACK;
    /**
     * The same further in ({@link TextShape#POINTS_BACK_PLAINLY}): the pointing word as a word of its own before the
     * first comma, behind a speaker or a verb ("Nach Angaben eines Anbieters gilt dies für …", "… werden dabei
     * insbesondere …"), and "Hierbei" or "Dadurch" as the opening word.
     */
    static final Pattern POINTS_BACK_INSIDE = TextShape.POINTS_BACK_PLAINLY;
    /**
     * Who speaks, as the writer names it: "Nach Angaben des Herstellers Hinte-Messe", "laut dem Verband
     * Sicherearbeit", "der Hersteller Compdocs", "laut Compdocs", "according to the vendor Acme". The words of saying
     * and the role words are those of {@link AttributionStyle}; the name is the one word in capitals behind them. It is
     * no content of the sentence.
     */
    static final Pattern SPEAKER;
    /**
     * A tag that ends the sentence, its markers taken out: ", so Regional-Photovoltaik.", ", so der Verband.", ",
     * says the vendor." (the books of 11.12.2026: the writer is shown the speaker there). "so" also opens an example
     * ("so Freiburg"), so two sentences leave out of their comparison only the words of a tag both end with
     * ({@link #same}); their content stays as it was.
     */
    static final Pattern END_TAG = Pattern.compile(",\\s*(?:so|says)\\s+((?:(?:der|die|das|ein|eine|einem|the)\\s+)?"
            + "(?:(?:manufacturer|vendor|association)\\s+)?(?:\\p{Lu}[\\p{L}\\p{N}&'’-]*|[\\p{Ll}\\p{N}][\\p{L}\\p{N}-]*"
            + "(?:\\.[\\p{L}\\p{N}-]+)+)(?:\\s+\\p{Lu}[\\p{L}\\p{N}&'’-]*){0,2}|(?:the\\s+)?(?:manufacturer|vendor"
            + "|association))\\s*[.!?…]?[\"“”»]*\\s*$");
    /** How far from the end of a sentence {@link #END_TAG} looks: a tag is a few words, a long dotted token no tag. */
    static final int TAG_REACH = 200;

    static {
        String role = "(?:" + AttributionStyle.ROLE_GENITIVE + "|" + AttributionStyle.ROLE + ")(?![\\p{L}\\p{N}])";
        String name = "(?:\\s+\\p{Lu}[\\p{L}\\p{N}&'’]*(?:-[\\p{L}\\p{N}]+)*)";
        String article = "(?:\\s+(?:von|vom|des|der|dem|den|eines|einer|einem))?";
        SPEAKER = Pattern.compile("(?<![\\p{L}\\p{N}-])(?:"
                + "(?:[Nn]ach|[Ll]aut)\\s+" + AttributionStyle.SAID + "(?![\\p{L}\\p{N}])" + article + "(?:\\s+" + role
                + ")?" + name + "?"
                + "|[Ll]aut(?![\\p{L}\\p{N}])" + article + "(?:\\s+" + role + ")?" + name + "?"
                + "|" + role + name
                + "|[Aa]ccording\\s+to(?:\\s+the)?(?:\\s+(?:manufacturer|vendor|association))?" + name + "?)");
    }

    /** Words that carry no content of their own (articles, pronouns, prepositions, conjunctions, auxiliaries). */
    private static final Set<String> FUNCTION_WORDS = new HashSet<String>(Arrays.asList(
            // German
            "aber", "alle", "allem", "allen", "aller", "alles", "also", "auch", "beim", "beim", "bereits", "damit",
            "dabei", "dadurch", "dafür", "dann", "darauf", "daraus", "darin", "darüber", "dass", "davon", "dazu",
            "deren", "dessen", "denen", "denn", "diese", "diesem", "diesen", "dieser", "dieses", "doch", "dort",
            "durch", "eine", "einem", "einen", "einer", "eines", "etwa", "etwas", "falls", "für", "gegen", "haben",
            "hatte", "hatten", "hier", "ihre", "ihrem", "ihren", "ihrer", "ihres", "indem", "jede", "jedem", "jeden",
            "jeder", "jedes", "jedoch", "kann", "können", "könnte",
            "könnten", "laut", "mehr", "muss", "müssen", "nach", "noch", "oder", "sehr", "sein",
            "seine", "seinem", "seinen", "seiner", "seines", "sich", "sind", "sodass", "solche", "solchem", "solchen",
            "solcher", "solches", "soll", "sollen", "sollte", "sollten", "sowie", "sowohl", "über", "unter", "viele",
            "vielen", "wenn", "werden", "weil", "welche", "welchem", "welchen", "welcher", "welches", "wird", "wobei",
            "worden", "wurde", "wurden", "während", "zudem", "zwischen", "zwar", "zum", "zur",
            // English
            "about", "after", "also", "among", "been", "being", "between", "both", "could", "does", "each", "from",
            "have", "having", "into", "more", "most", "must", "other", "over", "shall", "should", "such",
            "than", "that", "their", "them", "then", "there", "these", "they", "this", "those", "through", "under",
            "were", "what", "when", "where", "which", "while", "will", "with", "within", "would", "your"));

    /**
     * Words that deny or restrict what a sentence says. They are no content words, and yet two sentences with the
     * same content words say different things when only one of them holds such a word.
     */
    private static final Set<String> LIMIT_WORDS = new HashSet<String>(Arrays.asList(
            // German
            "nicht", "nichts", "kein", "keine", "keinem", "keinen", "keiner", "keines", "keinerlei", "keineswegs",
            "nie", "niemals", "nirgends", "niemand", "ohne", "weder", "kaum", "nur", "lediglich", "ausschließlich",
            // English
            "not", "no", "none", "never", "nothing", "nobody", "nowhere", "without", "neither", "nor", "cannot",
            "hardly", "only", "merely", "solely"));
    /** What makes a word its opposite when it stands before it: "zulässig", "unzulässig". */
    private static final String[] OPPOSITE_PREFIXES = {"un", "nicht", "non"};

    /** Numbers written as words: they tell two statements apart as digits do. */
    private static final Set<String> NUMBER_WORDS = new HashSet<String>(Arrays.asList(
            "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun", "zehn", "elf", "zwölf", "zwanzig",
            "dreißig", "vierzig", "fünfzig", "hundert", "tausend", "million", "millionen", "milliarde", "milliarden",
            "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve", "twenty",
            "thirty", "forty", "fifty", "hundred", "thousand", "billion", "billions", "millions"));

    /** One sentence taken out, and the sentence that says it already. */
    public static final class Dropped {
        private final String sectionId;
        private final String sectionTitle;
        private final String sentence;
        private final List<String> passageIds;
        private final String keptSectionId;
        private final String keptSectionTitle;
        private final String keptSentence;
        private final List<String> keptPassageIds;

        /** A sentence whose passages the kept sentence cites all. */
        Dropped(String sectionId, String sectionTitle, String sentence, Set<String> passageIds, String keptSectionId,
                String keptSectionTitle, String keptSentence) {
            this(sectionId, sectionTitle, sentence, passageIds, keptSectionId, keptSectionTitle, keptSentence,
                    passageIds);
        }

        Dropped(String sectionId, String sectionTitle, String sentence, Set<String> passageIds, String keptSectionId,
                String keptSectionTitle, String keptSentence, Set<String> keptPassageIds) {
            this.sectionId = sectionId;
            this.sectionTitle = sectionTitle;
            this.sentence = sentence;
            this.passageIds = Collections.unmodifiableList(new ArrayList<String>(passageIds));
            this.keptSectionId = keptSectionId;
            this.keptSectionTitle = keptSectionTitle;
            this.keptSentence = keptSentence;
            this.keptPassageIds = Collections.unmodifiableList(new ArrayList<String>(keptPassageIds));
        }

        /** The section the sentence was taken out of. */
        public String getSectionId() {
            return sectionId;
        }

        public String getSectionTitle() {
            return sectionTitle;
        }

        /** The sentence as the section held it, markers included. */
        public String getSentence() {
            return sentence;
        }

        /** The passages the sentence cited. */
        public List<String> getPassageIds() {
            return passageIds;
        }

        /** The section that keeps the statement; the same section when both sentences stood in one. */
        public String getKeptSectionId() {
            return keptSectionId;
        }

        public String getKeptSectionTitle() {
            return keptSectionTitle;
        }

        public String getKeptSentence() {
            return keptSentence;
        }

        /**
         * The passages the kept sentence cites. One of them is one of {@link #getPassageIds()}; the others need not
         * be: a dropped sentence on "[4, 9]" can stand behind a kept one on "[4]", and then nothing printed cites
         * passage 9 for it.
         */
        public List<String> getKeptPassageIds() {
            return keptPassageIds;
        }
    }

    /** The sections as they stand afterwards, in their order, and what was taken out. */
    public static final class Result {
        private final List<WrittenSection> sections;
        private final List<Dropped> dropped;

        Result(List<WrittenSection> sections, List<Dropped> dropped) {
            this.sections = Collections.unmodifiableList(new ArrayList<WrittenSection>(sections));
            this.dropped = Collections.unmodifiableList(new ArrayList<Dropped>(dropped));
        }

        public List<WrittenSection> getSections() {
            return sections;
        }

        public List<Dropped> getDropped() {
            return dropped;
        }
    }

    private BookDuplicates() {
    }

    /** The sections as they are: nothing is looked for and nothing taken out. */
    public static Result none(List<WrittenSection> sections) {
        return new Result(sections, Collections.<Dropped>emptyList());
    }

    /** The sections in the order of the book without the later of two sentences that say the same from one passage. */
    public static Result drop(List<WrittenSection> sections) {
        List<Seen> earlier = new ArrayList<Seen>();
        List<WrittenSection> out = new ArrayList<WrittenSection>();
        List<Dropped> dropped = new ArrayList<Dropped>();
        for (WrittenSection section : sections) {
            if (!section.isOk() || section.getText().trim().isEmpty()) {
                out.add(section);
                continue;
            }
            Set<String> marked = new HashSet<String>();
            Set<String> uncovered = new HashSet<String>();
            for (WrittenSection.Mark mark : section.getMarks()) {
                marked.add(mark.getSentence());
                if (mark.getKind() == WrittenSection.Mark.Kind.NICHT_GEDECKT) {
                    uncovered.add(mark.getSentence());
                }
            }
            List<String> paragraphs = new ArrayList<String>();
            List<String> removed = new ArrayList<String>();
            boolean changed = false;
            String[] raws = section.getText().split("\\n\\s*\\n");
            // whether the last sentence of the paragraph before goes unprinted: a sentence that opens the next one and
            // points back goes with it, as the export takes it out ({@link BookRunExport#withoutUncovered})
            boolean lastUnprinted = false;
            for (int p = 0; p < raws.length; p++) {
                String raw = raws[p];
                List<CitationValidator.Sentence> sentences = CitationValidator.sentencesOf(raw);
                // the sentence the book prints after the last one of the paragraph: the first of the next
                List<CitationValidator.Sentence> following = p + 1 < raws.length
                        ? CitationValidator.sentencesOf(raws[p + 1]) : Collections.<CitationValidator.Sentence>emptyList();
                // what the book will not print: a sentence marked as not covered, and the sentences behind it that
                // point back, which the export takes out with it
                boolean[] unprinted = new boolean[sentences.size()];
                for (int i = 0; i < unprinted.length; i++) {
                    String text = sentences.get(i).getText();
                    // across a paragraph break only a sentence that points back with a bare word goes with it
                    unprinted[i] = uncovered.contains(text.trim()) || (i > 0 ? unprinted[i - 1] && pointsBack(text)
                            : lastUnprinted && TextShape.pointsBackBare(text));
                }
                lastUnprinted = unprinted.length > 0 && unprinted[unprinted.length - 1];
                List<Seen> seenHere = new ArrayList<Seen>();
                List<String> kept = new ArrayList<String>();
                List<Dropped> droppedHere = new ArrayList<Dropped>();
                for (int i = 0; i < sentences.size(); i++) {
                    CitationValidator.Sentence sentence = sentences.get(i);
                    Seen now = new Seen(section, sentence, marked.contains(sentence.getText().trim()), unprinted[i]);
                    boolean pointedAt = i + 1 < sentences.size() ? refersBack(sentences.get(i + 1).getText())
                            : !following.isEmpty() && refersBack(following.get(0).getText());
                    Seen same = pointedAt ? null : repeated(now, earlier, seenHere);
                    if (same == null) {
                        kept.add(sentence.getText());
                        seenHere.add(now);
                    } else {
                        droppedHere.add(new Dropped(section.getSectionId(), section.getTitle(), sentence.getText(),
                                now.passages, same.sectionId, same.sectionTitle, same.sentence, same.passages));
                    }
                }
                if (droppedHere.isEmpty() || !readsAs(kept)) {
                    // nothing to take out, or the rest would not read as the same sentences: the paragraph stays
                    paragraphs.add(raw);
                    for (int i = 0; i < sentences.size(); i++) {
                        CitationValidator.Sentence sentence = sentences.get(i);
                        earlier.add(new Seen(section, sentence, marked.contains(sentence.getText().trim()),
                                unprinted[i]));
                    }
                    continue;
                }
                changed = true;
                earlier.addAll(seenHere);
                dropped.addAll(droppedHere);
                for (Dropped one : droppedHere) {
                    removed.add(one.getSentence());
                }
                if (!kept.isEmpty()) {
                    paragraphs.add(String.join(" ", kept));
                }
            }
            out.add(changed ? section.withText(String.join("\n\n", paragraphs), removed) : section);
        }
        return new Result(out, dropped);
    }

    /** The earlier sentence that says what this one says, {@code null} when none does. */
    private static Seen repeated(Seen later, List<Seen> book, List<Seen> paragraph) {
        if (later.passages.isEmpty() || later.content.size() < MIN_CONTENT_WORDS) {
            return null;
        }
        for (Seen earlier : book) {
            if (same(earlier, later)) {
                return earlier;
            }
        }
        for (Seen earlier : paragraph) {
            if (same(earlier, later)) {
                return earlier;
            }
        }
        return null;
    }

    static boolean same(Seen earlier, Seen later) {
        if (Collections.disjoint(earlier.passages, later.passages) || (earlier.marked && !later.marked)
                || earlier.uncovered || !earlier.numbers.containsAll(later.numbers)
                || !earlier.limits.equals(later.limits) || opposite(earlier.content, later.content)) {
            return false;
        }
        // the same speaker at the end of both sentences is no shared content: the words of that tag both hold are
        // left out of the shares, which can only lower them; where the sentences end differently ("so Freiburg",
        // "so Hannover") nothing is left out
        Set<String> before = earlier.content;
        Set<String> after = later.content;
        if (!earlier.tag.isEmpty() && earlier.tag.equals(later.tag)) {
            Set<String> spoken = new LinkedHashSet<String>(earlier.tag);
            spoken.retainAll(earlier.content);
            spoken.retainAll(later.content);
            if (!spoken.isEmpty()) {
                before = new LinkedHashSet<String>(earlier.content);
                before.removeAll(spoken);
                after = new LinkedHashSet<String>(later.content);
                after.removeAll(spoken);
            }
        }
        int found = held(after, before);
        if (found * 100 >= SHARE_PERCENT * after.size()) {
            return true;
        }
        if (!later.numbers.containsAll(earlier.numbers)) {
            return false;
        }
        // from here on both hold the same numbers
        if (found * 100 < SAME_NUMBERS_PERCENT * after.size()) {
            return false;
        }
        // from here on half of what the later sentence says stands in the earlier one
        if (later.figure) {
            return true;
        }
        // the earlier sentence stands in the later one, which only adds a frame; a later sentence most of whose
        // words are its own says more than a frame does
        return before.size() >= MIN_CONTENT_WORDS
                && held(before, after) * 100 >= CONTAINED_PERCENT * before.size();
    }

    /**
     * Whether a sentence points back at the one before it, which then cannot go without it; and without which it
     * does not stay, so the export asks the same ({@link BookRunExport#withoutUncovered}).
     */
    static boolean pointsBack(String next) {
        return TextShape.pointsBackPlainly(next);
    }

    /**
     * Whether a sentence refers back to the one before it in any way, also by a demonstrative before its noun
     * ({@link TextShape#pointsBack}: "Eine Verweigerung dieser Erlaubnis"): the one before it then stays, even as a
     * repeat, so the section does not open with a reference to nothing.
     */
    static boolean refersBack(String next) {
        return TextShape.pointsBack(next);
    }

    /** How many of the words occur among the others, in any of their forms. */
    private static int held(Set<String> words, Set<String> others) {
        int found = 0;
        for (String word : words) {
            found += occurs(word, others) ? 1 : 0;
        }
        return found;
    }

    /** Whether a word of the one sentence is a word of the other with "un" before it: one says the opposite. */
    private static boolean opposite(Set<String> one, Set<String> other) {
        for (String a : one) {
            for (String b : other) {
                for (String prefix : OPPOSITE_PREFIXES) {
                    if (form(a, prefix + b) || form(b, prefix + a)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static boolean form(String a, String b) {
        return a.equals(b) || sameWord(a, b);
    }

    private static boolean occurs(String word, Set<String> words) {
        if (words.contains(word)) {
            return true;
        }
        for (String other : words) {
            if (sameWord(word, other)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Two forms of one word: one is the other plus an ending ("Hersteller", "Herstellers"), or the infinitive with
     * "zu" of a separable verb beside its plain form ("auszulösen", "auslösen").
     */
    static boolean sameWord(String a, String b) {
        String shorter = a.length() <= b.length() ? a : b;
        String longer = a.length() <= b.length() ? b : a;
        if (shorter.length() >= STEM_LETTERS && longer.length() - shorter.length() <= ENDING
                && longer.startsWith(shorter)) {
            return true;
        }
        if (longer.length() == shorter.length() + 2 && shorter.length() >= STEM_LETTERS) {
            for (int at = longer.indexOf("zu", 2); at >= 0 && at + 2 < longer.length(); at = longer.indexOf("zu",
                    at + 1)) {
                if ((longer.substring(0, at) + longer.substring(at + 2)).equals(shorter)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether the sentences, joined to a paragraph, are read as exactly these sentences again. */
    private static boolean readsAs(List<String> kept) {
        List<CitationValidator.Sentence> read = CitationValidator.sentencesOf(String.join(" ", kept));
        if (read.size() != kept.size()) {
            return false;
        }
        for (int i = 0; i < kept.size(); i++) {
            if (!read.get(i).getText().equals(kept.get(i))) {
                return false;
            }
        }
        return true;
    }

    /** A sentence of the book as the comparison reads it. */
    static final class Seen {
        final String sectionId;
        final String sectionTitle;
        final String sentence;
        final boolean marked;
        /**
         * The book does not print it: marked as not covered by any passage it cites, or taken out with such a
         * sentence it points back at.
         */
        final boolean uncovered;
        final Set<String> passages = new LinkedHashSet<String>();
        final Set<String> content = new LinkedHashSet<String>();
        /** The words of a tag that ends the sentence ({@link #END_TAG}), also its verb; empty without one. */
        final Set<String> tag = new LinkedHashSet<String>();
        final Set<String> numbers = new LinkedHashSet<String>();
        /** Whether one of the numbers stands for itself ({@link #FIGURE}) or is written as a word. */
        final boolean figure;
        /** The words that deny or restrict ({@link #LIMIT_WORDS}), every form of "kein" as "kein". */
        final Set<String> limits = new LinkedHashSet<String>();

        Seen(WrittenSection section, CitationValidator.Sentence sentence, boolean marked, boolean uncovered) {
            this.sectionId = section.getSectionId();
            this.sectionTitle = section.getTitle();
            this.sentence = sentence.getText();
            this.marked = marked;
            this.uncovered = uncovered;
            for (int marker : sentence.getCited()) {
                WrittenSection.Citation citation = section.getCitations().get(marker);
                if (citation != null) {
                    passages.add(citation.getPassageId().isEmpty() ? "text:" + citation.getPassageText()
                            : citation.getPassageId());
                }
            }
            String plain = MARKER.matcher(sentence.getText()).replaceAll(" ");
            Matcher number = NUMBER.matcher(plain);
            while (number.find()) {
                numbers.add(number.group());
            }
            boolean own = FIGURE.matcher(plain).find();
            Matcher end = END_TAG.matcher(plain).region(Math.max(0, plain.length() - TAG_REACH), plain.length());
            if (end.find()) {
                words(end.group(), tag, new LinkedHashSet<String>(), new LinkedHashSet<String>());
            }
            // who speaks is no content: two sentences of one source share its name before they say anything
            plain = SPEAKER.matcher(plain).replaceAll(" ");
            own |= words(plain, content, numbers, limits);
            this.figure = own;
        }

        /** Sorts the words of a text into content, numbers written as words and words that deny or restrict. */
        private static boolean words(String plain, Set<String> content, Set<String> numbers, Set<String> limits) {
            boolean own = false;
            for (String word : NOT_A_WORD.split(plain.toLowerCase(Locale.ROOT))) {
                if (NUMBER_WORDS.contains(word)) {
                    numbers.add(word);
                    own = true;
                } else if (LIMIT_WORDS.contains(word)) {
                    limits.add(word.startsWith("kein") ? "kein" : word);
                } else if (word.length() >= CONTENT_LETTERS && !FUNCTION_WORDS.contains(word)
                        && word.codePoints().allMatch(Character::isLetter)) {
                    content.add(word);
                }
            }
            return own;
        }
    }
}
