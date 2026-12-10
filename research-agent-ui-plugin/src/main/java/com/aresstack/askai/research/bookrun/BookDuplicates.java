package com.aresstack.askai.research.bookrun;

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
 * <li>every passage it cites is cited by the earlier one as well,</li>
 * <li>it has at least {@link #MIN_CONTENT_WORDS} content words and {@link #SHARE_PERCENT} % of them occur in the
 * earlier one (inflected forms and the infinitive with "zu" of a separable verb count as the same word),</li>
 * <li>it holds no number the earlier one lacks ("8 Stunden" and "bei Kälte 5 Stunden" are two statements),</li>
 * <li>the next sentence of its paragraph does not open with a word that points back at it ("Dies", "Diese",
 * "Dabei"),</li>
 * <li>and the earlier one stands unmarked in the book, or the later one is marked too: a sentence the check did not
 * let pass is no reason to take out one it did.</li>
 * </ul>
 * The sentences that stay keep their wording to the letter, so the verdicts of the sentence check, which are found by
 * the text of a sentence, still belong to them. A paragraph that would read as other sentences without the dropped one
 * (a sentence that then runs into the one before it) is left as it was.
 */
public final class BookDuplicates {

    /** A later sentence with fewer content words is too short to be called a repeat. */
    public static final int MIN_CONTENT_WORDS = 4;
    /** The share of the later sentence's content words the earlier one must hold. */
    public static final int SHARE_PERCENT = 70;
    /** A content word has at least this many letters. */
    static final int CONTENT_LETTERS = 4;
    /** Two forms of one word: the shorter has at least this many letters and the longer adds at most {@link #ENDING}. */
    static final int STEM_LETTERS = 5;
    static final int ENDING = 3;

    private static final Pattern MARKER = Pattern.compile("\\[\\d{1,3}(?:\\s*[,;]\\s*\\d{1,3})*\\]");
    private static final Pattern NUMBER = Pattern.compile("\\d+(?:[.,]\\d+)*");
    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    /** A sentence that opens so points back at the one before it; without that one it points at nothing. */
    private static final Pattern POINTS_BACK = Pattern.compile(
            "^[\"'„“”»«(]*(?:Dies(?:e|er|es|em|en)?|Dabei|This|These)(?![\\p{L}\\p{N}])");

    /** Words that carry no content of their own (articles, pronouns, prepositions, conjunctions, auxiliaries). */
    private static final Set<String> FUNCTION_WORDS = new HashSet<String>(Arrays.asList(
            // German
            "aber", "alle", "allem", "allen", "aller", "alles", "also", "auch", "beim", "beim", "bereits", "damit",
            "dabei", "dadurch", "dafür", "dann", "darauf", "daraus", "darin", "darüber", "dass", "davon", "dazu",
            "deren", "dessen", "denen", "denn", "diese", "diesem", "diesen", "dieser", "dieses", "doch", "dort",
            "durch", "eine", "einem", "einen", "einer", "eines", "etwa", "etwas", "falls", "für", "gegen", "haben",
            "hatte", "hatten", "hier", "ihre", "ihrem", "ihren", "ihrer", "ihres", "indem", "jede", "jedem", "jeden",
            "jeder", "jedes", "jedoch", "kann", "kein", "keine", "keinem", "keinen", "keiner", "können", "könnte",
            "könnten", "laut", "mehr", "muss", "müssen", "nach", "nicht", "noch", "oder", "ohne", "sehr", "sein",
            "seine", "seinem", "seinen", "seiner", "seines", "sich", "sind", "sodass", "solche", "solchem", "solchen",
            "solcher", "solches", "soll", "sollen", "sollte", "sollten", "sowie", "sowohl", "über", "unter", "viele",
            "vielen", "wenn", "werden", "weil", "welche", "welchem", "welchen", "welcher", "welches", "wird", "wobei",
            "worden", "wurde", "wurden", "während", "zudem", "zwischen", "zwar", "zum", "zur",
            // English
            "about", "after", "also", "among", "been", "being", "between", "both", "could", "does", "each", "from",
            "have", "having", "into", "more", "most", "must", "only", "other", "over", "shall", "should", "such",
            "than", "that", "their", "them", "then", "there", "these", "they", "this", "those", "through", "under",
            "were", "what", "when", "where", "which", "while", "will", "with", "within", "without", "would", "your"));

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

        Dropped(String sectionId, String sectionTitle, String sentence, Set<String> passageIds, String keptSectionId,
                String keptSectionTitle, String keptSentence) {
            this.sectionId = sectionId;
            this.sectionTitle = sectionTitle;
            this.sentence = sentence;
            this.passageIds = Collections.unmodifiableList(new ArrayList<String>(passageIds));
            this.keptSectionId = keptSectionId;
            this.keptSectionTitle = keptSectionTitle;
            this.keptSentence = keptSentence;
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
            for (WrittenSection.Mark mark : section.getMarks()) {
                marked.add(mark.getSentence());
            }
            List<String> paragraphs = new ArrayList<String>();
            List<String> removed = new ArrayList<String>();
            boolean changed = false;
            for (String raw : section.getText().split("\\n\\s*\\n")) {
                List<CitationValidator.Sentence> sentences = CitationValidator.sentencesOf(raw);
                List<Seen> seenHere = new ArrayList<Seen>();
                List<String> kept = new ArrayList<String>();
                List<Dropped> droppedHere = new ArrayList<Dropped>();
                for (int i = 0; i < sentences.size(); i++) {
                    CitationValidator.Sentence sentence = sentences.get(i);
                    Seen now = new Seen(section, sentence, marked.contains(sentence.getText().trim()));
                    boolean pointedAt = i + 1 < sentences.size()
                            && POINTS_BACK.matcher(sentences.get(i + 1).getText()).find();
                    Seen same = pointedAt ? null : repeated(now, earlier, seenHere);
                    if (same == null) {
                        kept.add(sentence.getText());
                        seenHere.add(now);
                    } else {
                        droppedHere.add(new Dropped(section.getSectionId(), section.getTitle(), sentence.getText(),
                                now.passages, same.sectionId, same.sectionTitle, same.sentence));
                    }
                }
                if (droppedHere.isEmpty() || !readsAs(kept)) {
                    // nothing to take out, or the rest would not read as the same sentences: the paragraph stays
                    paragraphs.add(raw);
                    for (CitationValidator.Sentence sentence : sentences) {
                        earlier.add(new Seen(section, sentence, marked.contains(sentence.getText().trim())));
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
        if (!earlier.passages.containsAll(later.passages) || (earlier.marked && !later.marked)
                || !earlier.numbers.containsAll(later.numbers)) {
            return false;
        }
        int found = 0;
        for (String word : later.content) {
            found += occurs(word, earlier.content) ? 1 : 0;
        }
        return found * 100 >= SHARE_PERCENT * later.content.size();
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
        final Set<String> passages = new LinkedHashSet<String>();
        final Set<String> content = new LinkedHashSet<String>();
        final Set<String> numbers = new LinkedHashSet<String>();

        Seen(WrittenSection section, CitationValidator.Sentence sentence, boolean marked) {
            this.sectionId = section.getSectionId();
            this.sectionTitle = section.getTitle();
            this.sentence = sentence.getText();
            this.marked = marked;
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
            for (String word : NOT_A_WORD.split(plain.toLowerCase(Locale.ROOT))) {
                if (NUMBER_WORDS.contains(word)) {
                    numbers.add(word);
                } else if (word.length() >= CONTENT_LETTERS && !FUNCTION_WORDS.contains(word)
                        && word.codePoints().allMatch(Character::isLetter)) {
                    content.add(word);
                }
            }
        }
    }
}
