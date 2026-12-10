package com.aresstack.askai.research.bookrun;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Passages that are out of date by their own words (the review of the second real book, 10.12.2026: a passage of
 * 2017 said "Ab dem 25.05.2018 wird jedoch der § 26 BDSG (neu) maßgeblich", the writer copied its "derzeit" and its
 * future tense, and the sentence check called the sentences covered, because the passage really says so).
 * <p>
 * A passage is out of date when one of its clauses announces a calendar date as coming and that date lies before the
 * day of the run. "Announces as coming" is read from the language alone, German and English:
 * <ul>
 * <li>a lead-in that points forward to a date ("ab dem", "zum", "am", "mit Wirkung zum", "bis zum", "spätestens
 * am"; "from", "as of", "effective", "starting", "on", "by", "until") with a calendar date after it: a day
 * ("25.05.2018", "25. Mai 2018", "25 May 2018", "May 25, 2018", "2018-05-25"), a month ("Mai 2018") or a year
 * ("ab 2018"); "am" and "on" only with a day;</li>
 * <li>and, in the same clause and at most {@link #VERB_REACH} words from the date, a verb in the present or future
 * ("wird", "werden", "tritt", "gilt", "muss", "soll"; "will", "shall", "must", "applies", "comes", "takes") as the
 * verb nearest to the date. Where the nearest verb is in the past ("wurde", "trat", "galt", "konnte"; "was", "came",
 * "applied") the clause tells what happened and announces nothing. A verb further away belongs to another part of
 * the clause: the list of past forms is closed, so "Der Markt wuchs bis 2025 auf 70 Milliarden Dollar und wird
 * weiter wachsen" would otherwise be read by its "wird".</li>
 * </ul>
 * A point in time without a direction ("im Mai 2018", "im Jahr 2018", "in May 2018", "in 2018") is what history is
 * told with, so it announces only with a plain future beside it ("wird", "werden", "will", "shall"): before it ("Die
 * Verordnung wird im Mai 2018 wirksam", "will apply in May 2018") or, where the date opens its clause, after it
 * ("Im Mai 2018 wird …", "In May 2018 the regulation will apply").
 * <p>
 * A date inside a noun phrase announces nothing either: it says of a thing when it was made, and the verb of the
 * clause belongs to the thing ("Die am 1. Januar 2023 eingeführte Regelung gilt für …", "Der am 13.09.2022 ergangene
 * Beschluss wird kritisiert", "Für bis zum 31.12.2021 geschlossene Verträge gilt …"; "The regulation adopted on 14
 * April 2016 applies to …"). German: an article or a preposition stands right before the lead-in, an inflected
 * participle right behind the date and a word with a capital behind that; or a German lead-in opens the clause and
 * an inflected adjective with such a word follows where the verb would stand ("Bis zum 31.12.2021 geschlossene
 * Verträge bleiben …", and the amount of "Ab 2000 gleichzeitigen Nutzern wird …"). English: the word right before the
 * lead-in ends in "-ed" and is no part of the verb, that is, no form of "be", "get" or "have" stands before it ("will
 * be enforced from 25 May 2018" still announces).
 * <p>
 * "Seit dem 25.05.2018 gilt …" announces nothing: it says what holds, and so does a clause in which "seit" or
 * "since" stands anywhere before the date ("Seit dem Inkrafttreten am 25.05.2018 gilt …"). A span of years is no
 * date either ("von 2015 bis 2020 werden jährlich …", "from 2019 until 2021"), nor is the year a study or a figure
 * is from ("a study from 2019"): English "from" takes a year alone only as "from 2019 on". A date that ends a period
 * ("bis 2018", "by May 2018") counts from the last day of that period, one that begins it from the first, a point
 * in time from the last day of its month or year. A year without day and month is only read as a date where no
 * unit follows it ("ab 2000 Euro" is no year). The comma behind a date ends its clause, except where the date opens
 * the sentence ("From 25 May 2018, the rule will apply"; but "Das Gericht entschied am 13.09.2022, dass …").
 * <p>
 * What this does not see: a source that is old without saying so, and a law that changed after a dated passage was
 * written; an announcement whose verb stands further from its date than {@link #VERB_REACH} words (a long German
 * subordinate clause), with "ist", or with a year alone ("2018 tritt …"); an announcement in a relative clause whose
 * date a participle with a noun follows ("für die ab 2018 verschärfte Grenzwerte gelten"), which reads as a noun
 * phrase. A date in a noun phrase of another form still announces ("Die am 1.1.2023 neu eingeführte Regelung gilt"),
 * and so does a sentence that looks back and then says what holds from a past day ("Sie trat 2016 in Kraft und gilt
 * ab dem 25. Mai 2018"): written before that day it is an announcement. A text that tells history in the present
 * tense ("ab 1989 wird …", "Im Jahr 1989 wird …") loses that passage, and so does a statute's own passage on when
 * it comes into force. No word of any subject is in here, only the language of dates and tenses.
 */
public final class StalePassages {

    /** What a passage announced: the words with the date and the day it lies on. */
    public static final class Announcement {
        private final String phrase;
        private final LocalDate date;

        Announcement(String phrase, LocalDate date) {
            this.phrase = phrase;
            this.date = date;
        }

        /** The lead-in with its date as the passage writes it: "Ab dem 25.05.2018". */
        public String getPhrase() {
            return phrase;
        }

        /**
         * The day announced: the first day of a period that begins, the last of one that ends and of the month or
         * year of a point in time ("im Mai 2018").
         */
        public LocalDate getDate() {
            return date;
        }
    }

    /** A passage of a run that was left out as out of date. */
    public static final class Dropped {
        private final String passageId;
        private final String sourceId;
        private final Announcement announcement;

        Dropped(String passageId, String sourceId, Announcement announcement) {
            this.passageId = passageId;
            this.sourceId = sourceId;
            this.announcement = announcement;
        }

        public String getPassageId() {
            return passageId;
        }

        public String getSourceId() {
            return sourceId;
        }

        /** The words of the passage that announce the date: "Ab dem 25.05.2018". */
        public String getPhrase() {
            return announcement.getPhrase();
        }

        /** The day the passage announces as coming; it lies before the day of the run. */
        public LocalDate getDate() {
            return announcement.getDate();
        }
    }

    /** How many words from its date a verb may stand to be read with it. */
    static final int VERB_REACH = 3;

    private StalePassages() {
    }

    /** Whether the text announces a date as coming that lies before {@code today}. */
    public static boolean outOfDate(String text, LocalDate today) {
        return announced(text, today) != null;
    }

    /**
     * The first place of the text that announces a date before {@code today} as coming; {@code null} when the text
     * announces none, and so for a text without any date.
     */
    public static Announcement announced(String text, LocalDate today) {
        if (text == null || today == null || text.length() < 6) {
            return null;
        }
        // a private-use character of the text itself (icon fonts and extracted PDFs hold them) is no mark of a date
        String flat = text.replaceAll("\\s+", " ").replace(MARK, ' ');
        List<Found> dates = dates(flat);
        if (dates.isEmpty()) {
            return null;
        }
        // every date becomes one token, so that its own dots and commas end no clause
        StringBuilder marked = new StringBuilder();
        int from = 0;
        for (int i = 0; i < dates.size(); i++) {
            Found found = dates.get(i);
            marked.append(flat, from, found.start).append(' ').append(MARK).append(i).append(MARK).append(' ');
            // the comma after a date that opens a sentence ("From 25 May 2018, the rule will apply") ends no clause;
            // after a date further in it does ("Das Gericht entschied am 13.09.2022, dass Arbeitgeber … müssen")
            from = found.opens && found.end < flat.length() && flat.charAt(found.end) == ',' ? found.end + 1
                    : found.end;
        }
        marked.append(flat.substring(from));
        for (String clause : CLAUSE_END.split(marked)) {
            List<String> words = new ArrayList<String>();
            for (String word : clause.trim().split("\\s+")) {
                if (!word.isEmpty()) {
                    words.add(word);
                }
            }
            for (int at = 0; at < words.size(); at++) {
                String word = words.get(at);
                if (word.length() < 3 || word.charAt(0) != MARK || word.charAt(word.length() - 1) != MARK) {
                    continue;
                }
                Found found = dates.get(Integer.parseInt(word.substring(1, word.length() - 1)));
                if (found.date.isBefore(today) && !since(words, at) && !inNounPhrase(words, at, found.phrase)
                        && (found.point ? future(words, at) : coming(words, at))) {
                    return new Announcement(found.phrase, found.date);
                }
            }
        }
        return null;
    }

    /**
     * Whether the verb nearest to the date at {@code at} speaks of what comes: a verb of the present or future, none
     * of the past, at most {@link #VERB_REACH} words from the date. Of two verbs equally near the past one decides,
     * so that a clause in doubt announces nothing.
     */
    private static boolean coming(List<String> words, int at) {
        int best = Integer.MAX_VALUE;
        boolean coming = false;
        for (int i = Math.max(0, at - VERB_REACH); i < words.size() && i <= at + VERB_REACH; i++) {
            if (i == at) {
                continue;
            }
            String word = letters(words.get(i));
            boolean past = PAST.contains(word);
            if (!past && !COMING.contains(word)) {
                continue;
            }
            int distance = Math.abs(i - at);
            if (distance < best || (distance == best && past)) {
                best = distance;
                coming = !past;
            }
        }
        return coming;
    }

    /**
     * Whether a point in time at {@code at} ("im Mai 2018", "in 2018") is announced: a plain future
     * ({@link #FUTURE}) at most {@link #VERB_REACH} words before it with no past form between, or, where the date
     * opens its clause, that near behind it.
     */
    private static boolean future(List<String> words, int at) {
        for (int i = at - 1; i >= 0 && i >= at - VERB_REACH; i--) {
            String word = letters(words.get(i));
            if (FUTURE.contains(word)) {
                return true;
            }
            if (PAST.contains(word)) {
                break;
            }
        }
        for (int i = 1; at == 0 && i < words.size() && i <= VERB_REACH; i++) {
            String word = letters(words.get(i));
            if (FUTURE.contains(word)) {
                return true;
            }
            if (PAST.contains(word)) {
                break;
            }
        }
        return false;
    }

    /** Whether "seit" or "since" stands before the date in its clause: the clause says what holds since then. */
    private static boolean since(List<String> words, int at) {
        for (int i = 0; i < at; i++) {
            if (SINCE.contains(letters(words.get(i)))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the date at {@code at} stands inside a noun phrase: it then tells of a thing when it was made, and
     * the verbs around it say what holds for the thing. See the class comment for the three forms.
     */
    private static boolean inNounPhrase(List<String> words, int at, String phrase) {
        if (at + 2 < words.size() && small(words.get(at + 1)) && capital(words.get(at + 2))) {
            String next = letters(words.get(at + 1));
            if (!COMING.contains(next) && !PAST.contains(next)) {
                if (at == 0 ? GERMAN_LEAD.matcher(phrase).find() && ADJECTIVE.matcher(next).matches()
                        : OPENS_NOUN_PHRASE.contains(letters(words.get(at - 1)))
                        && PARTICIPLE.matcher(next).matches()) {
                    return true;
                }
            }
        }
        return at >= 1 && small(words.get(at - 1)) && PARTICIPLE_EN.matcher(letters(words.get(at - 1))).matches()
                && (at < 2 || !AUXILIARY.contains(letters(words.get(at - 2))));
    }

    /** Whether the first letter of the word is a small one. */
    private static boolean small(String word) {
        for (int i = 0; i < word.length(); i++) {
            if (Character.isLetter(word.charAt(i))) {
                return Character.isLowerCase(word.charAt(i));
            }
        }
        return false;
    }

    /** Whether the first letter of the word is a capital. */
    private static boolean capital(String word) {
        for (int i = 0; i < word.length(); i++) {
            if (Character.isLetter(word.charAt(i))) {
                return Character.isUpperCase(word.charAt(i));
            }
        }
        return false;
    }

    private static String letters(String word) {
        return LETTERS_ONLY.matcher(word.toLowerCase(Locale.ROOT)).replaceAll("");
    }

    // ------------------------------------------------------------------------------------------------- dates

    /** A lead-in with its date in the text. */
    private static final class Found {
        final int start;
        final int end;
        final String phrase;
        final LocalDate date;
        /** The lead-in is the first word of its sentence. */
        final boolean opens;
        /** A point in time without a direction ("im Mai 2018", "in 2018"): only a plain future announces it. */
        final boolean point;

        Found(int start, int end, String phrase, LocalDate date, boolean opens, boolean point) {
            this.start = start;
            this.end = end;
            this.phrase = phrase;
            this.date = date;
            this.opens = opens;
            this.point = point;
        }
    }

    /** The lead-ins with a date after them, in the order of the text; of two that overlap the longer one. */
    private static List<Found> dates(String text) {
        List<Found> all = new ArrayList<Found>();
        Matcher m = DAY_DOTTED.matcher(text);
        while (m.find()) {
            add(all, text, m, day(m.group("y"), m.group("m"), m.group("d")));
        }
        m = DAY_ISO.matcher(text);
        while (m.find()) {
            add(all, text, m, day(m.group("y"), m.group("m"), m.group("d")));
        }
        m = DAY_SLASHED.matcher(text);
        while (m.find()) {
            // 03/04/2018 is the third of April or the fourth of March: the later of the two, so that in doubt the
            // date is not yet past
            LocalDate dayFirst = day(m.group("y"), m.group("b"), m.group("a"));
            LocalDate monthFirst = day(m.group("y"), m.group("a"), m.group("b"));
            add(all, text, m, dayFirst == null ? monthFirst : monthFirst == null || dayFirst.isAfter(monthFirst)
                    ? dayFirst : monthFirst);
        }
        for (Pattern named : Arrays.asList(DAY_NAMED, DAY_NAMED_MONTH_FIRST)) {
            m = named.matcher(text);
            while (m.find()) {
                int month = month(m.group("m"));
                add(all, text, m, month == 0 ? null : day(m.group("y"), String.valueOf(month), m.group("d")));
            }
        }
        m = MONTH.matcher(text);
        while (m.find()) {
            int month = month(m.group("m"));
            if (month > 0) {
                YearMonth of = YearMonth.of(Integer.parseInt(m.group("y")), month);
                add(all, text, m, ends(m.group("lead")) ? of.atEndOfMonth() : of.atDay(1));
            }
        }
        for (Pattern year : Arrays.asList(YEAR_DE, YEAR_EN)) {
            m = year.matcher(text);
            while (m.find()) {
                int y = Integer.parseInt(m.group("y"));
                add(all, text, m, ends(m.group("lead")) ? LocalDate.of(y, 12, 31) : LocalDate.of(y, 1, 1));
            }
        }
        // a point in time: past only when its whole month or year is
        m = POINT_MONTH.matcher(text);
        while (m.find()) {
            int month = month(m.group("m"));
            if (month > 0) {
                all.add(new Found(m.start(), m.end(), m.group().trim(), YearMonth.of(Integer.parseInt(m.group("y")),
                        month).atEndOfMonth(), opens(text, m.start()), true));
            }
        }
        for (Pattern year : Arrays.asList(POINT_YEAR_DE, POINT_YEAR_EN)) {
            m = year.matcher(text);
            while (m.find()) {
                all.add(new Found(m.start(), m.end(), m.group().trim(), LocalDate.of(Integer.parseInt(m.group("y")),
                        12, 31), opens(text, m.start()), true));
            }
        }
        Collections.sort(all, new Comparator<Found>() {
            public int compare(Found a, Found b) {
                return a.start != b.start ? Integer.compare(a.start, b.start)
                        : Integer.compare(b.end - b.start, a.end - a.start);
            }
        });
        List<Found> kept = new ArrayList<Found>();
        int end = -1;
        for (Found found : all) {
            if (found.start >= end) {
                kept.add(found);
                end = found.end;
            }
        }
        return kept;
    }

    private static void add(List<Found> all, String text, Matcher m, LocalDate date) {
        if (date == null) {
            return;
        }
        // "von 2015 bis 2020", "from 2019 until 2021": the end of a span of years, not a day something is due
        if (ends(m.group("lead")) && YEAR_BEFORE.matcher(text.substring(0, m.start())).find()) {
            return;
        }
        all.add(new Found(m.start(), m.end(), m.group().trim(), date, opens(text, m.start()), false));
    }

    /** Whether the sentence of the text begins at {@code start}: nothing or the end of a sentence stands before it. */
    private static boolean opens(String text, int start) {
        int i = start - 1;
        while (i >= 0 && (text.charAt(i) == ' ' || "\"'„“”‚‘»«(".indexOf(text.charAt(i)) >= 0)) {
            i--;
        }
        return i < 0 || ".!?".indexOf(text.charAt(i)) >= 0;
    }

    private static LocalDate day(String year, String month, String day) {
        try {
            return LocalDate.of(Integer.parseInt(year), Integer.parseInt(month), Integer.parseInt(day));
        } catch (DateTimeException noSuchDay) {
            return null;
        }
    }

    /** The month of a German or English name or its abbreviation, 0 for none. */
    private static int month(String name) {
        String start = name.toLowerCase(Locale.ROOT);
        start = start.length() > 3 ? start.substring(0, 3) : start;
        for (int i = 0; i < MONTH_STARTS.length; i++) {
            if (Arrays.asList(MONTH_STARTS[i].split(" ")).contains(start)) {
                return i + 1;
            }
        }
        return 0;
    }

    /** Whether the lead-in names the end of a period ("bis", "spätestens", "by", "until"), not its beginning. */
    private static boolean ends(String lead) {
        String low = lead.trim().toLowerCase(Locale.ROOT);
        for (String start : new String[]{"bis", "spätestens", "by", "until", "till", "no later"}) {
            if (low.startsWith(start)) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------------------------------------- language

    /** Marks a date inside the text while its clauses are read; a character no passage holds. */
    private static final char MARK = '\uE000';
    private static final Pattern LETTERS_ONLY = Pattern.compile("[^\\p{L}]+");
    /**
     * Where a clause ends: a comma, a semicolon, a colon, a bracket, a dash, the end of a sentence (a full stop
     * before a capital letter or before a date that opens the next sentence, so that "Abs. 1" and "Nr. 6" end
     * none).
     */
    private static final Pattern CLAUSE_END = Pattern.compile("[,;:()\\[\\]!?–—]|\\s-\\s"
            + "|\\.(?=\\s+[\\p{Lu}„“\"‚§" + MARK + "])|\\.\\s*$");

    /** The first three letters of the names of each month, German and English. */
    private static final String[] MONTH_STARTS = {"jan jän", "feb", "mär mar", "apr", "mai may", "jun", "jul",
            "aug", "sep", "okt oct", "nov", "dez dec"};

    private static final String MONTH_NAME = "(?<m>Januar|Jänner|Februar|März|April|Mai|Juni|Juli|August|September"
            + "|Oktober|November|Dezember|January|February|March|May|June|July|October|December"
            + "|(?:Jan|Feb|Mär|Mar|Apr|Jun|Jul|Aug|Sept?|Okt|Oct|Nov|Dez|Dec)\\.?)";
    private static final String YEAR = "(?<y>(?:19|20)\\d{2})(?!\\d)(?![.,/-]\\d)";
    private static final String BEFORE = "(?<![\\p{L}\\p{N}])";

    /** Lead-ins that take a day, a month or a year. */
    private static final String LEAD_DE = "mit\\s+Wirkung\\s+(?:zum|vom|ab(?:\\s+dem)?)|bis\\s+spätestens(?:\\s+zum)?"
            + "|spätestens\\s+(?:bis\\s+zum|bis|zum|ab(?:\\s+dem)?)|bis\\s+zum|bis|ab\\s+dem|ab|zum";
    private static final String LEAD_EN = "with\\s+effect\\s+from|effective(?:\\s+(?:from|as\\s+of))?|as\\s+of"
            + "|as\\s+from|starting(?:\\s+(?:from|in))?|beginning(?:\\s+(?:from|in))?|no\\s+later\\s+than"
            + "|by\\s+the\\s+end\\s+of|by|until|till|from";
    /** Lead-ins that only a day follows: "am 25. Mai 2018", "on 25 May 2018". */
    private static final String LEAD_DAY = "spätestens\\s+am|effective\\s+on|starting\\s+on|beginning\\s+on|am|on";
    private static final String ANY_LEAD = "(?<lead>" + LEAD_DAY + "|" + LEAD_DE + "|" + LEAD_EN + ")";
    private static final String PERIOD_LEAD = "(?<lead>" + LEAD_DE + "|" + LEAD_EN + ")";
    /** The part of a month or year a lead-in may name: "ab Mitte 2018", "by late 2018". */
    private static final String PART = "(?:\\s+(?:Anfang|Mitte|Ende|Beginn|Jahresanfang|Jahresbeginn|Jahresmitte"
            + "|Jahresende|early|mid|late|the\\s+(?:start|beginning|middle|end)\\s+of))?";

    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;
    private static final String TO_DAY = "\\s+(?:de[mn]\\s+|the\\s+)?";
    private static final Pattern DAY_DOTTED = Pattern.compile(BEFORE + ANY_LEAD + TO_DAY
            + "(?<d>\\d{1,2})\\.\\s?(?<m>\\d{1,2})\\.\\s?" + YEAR, FLAGS);
    private static final Pattern DAY_ISO = Pattern.compile(BEFORE + ANY_LEAD + TO_DAY
            + "(?<y>(?:19|20)\\d{2})-(?<m>\\d{2})-(?<d>\\d{2})(?!\\d)", FLAGS);
    private static final Pattern DAY_SLASHED = Pattern.compile(BEFORE + ANY_LEAD + TO_DAY
            + "(?<a>\\d{1,2})/(?<b>\\d{1,2})/" + YEAR, FLAGS);
    private static final Pattern DAY_NAMED = Pattern.compile(BEFORE + ANY_LEAD + TO_DAY
            + "(?<d>\\d{1,2})(?:\\.|st|nd|rd|th)?\\s+(?:of\\s+)?" + MONTH_NAME + ",?\\s+" + YEAR, FLAGS);
    private static final Pattern DAY_NAMED_MONTH_FIRST = Pattern.compile(BEFORE + ANY_LEAD + "\\s+" + MONTH_NAME
            + "\\s+(?<d>\\d{1,2})(?:st|nd|rd|th)?,?\\s+" + YEAR, FLAGS);
    private static final Pattern MONTH = Pattern.compile(BEFORE + PERIOD_LEAD + PART + "\\s+" + MONTH_NAME + "\\s+"
            + YEAR, FLAGS);
    /**
     * A year alone after a German lead-in. What follows must not make it an amount: the end of the clause, one of
     * the short words that follow a date ("ab 2018 in Kraft") or a word in small letters of three letters or more
     * with a vowel ("ab 2018 gilt"; not "ab 2000 Euro", "ab 2000 kg", "ab 2000 ppm"). "zum" takes a year only with
     * its part ("zum Jahresende 2018").
     */
    private static final Pattern YEAR_DE = Pattern.compile(BEFORE + "(?<lead>(?i:mit\\s+Wirkung\\s+ab|bis\\s+zum"
            + "|bis|ab)(?:(?i:\\s+dem)?\\s+Jahre?|\\s+(?:Anfang|Mitte|Ende|Beginn|Jahresanfang|Jahresbeginn"
            + "|Jahresmitte|Jahresende))?|(?i:zum)\\s+(?:Jahresanfang|Jahresbeginn|Jahresende|Ende|Beginn))\\s+"
            + YEAR + "(?=\\s*(?:$|[.,;:!?)]|\\s(?:in|im|an|am|zu|zum|zur|um|es|er|da|so)(?![\\p{L}\\p{N}])"
            + "|\\s(?=\\p{Ll}{3})(?=\\p{Ll}*[aeiouäöüy])))");
    /**
     * A year alone after an English lead-in, where no capital letter tells a noun: only before the end of the
     * clause or one of the small words that follow a date ("from 2018 the", "by 2020 it will"; not "from 2000
     * employees").
     */
    private static final String AFTER_YEAR_EN = "(?=\\s*(?:$|[.,;:!?)]|\\s(?:onwards?|on|the|a|an|all|any|every|each|it"
            + "|there|this|that|these|those|we|they|you|will|shall|must|is|are|and|new|no)\\b))";
    /**
     * "from" takes a year alone only as "from 2019 on" or "onwards": "a study from 2019", "results from 2020 and
     * 2021" name where something is from, not when something begins.
     */
    private static final Pattern YEAR_EN = Pattern.compile(BEFORE + "(?<lead>with\\s+effect\\s+from|as\\s+of"
            + "|starting(?:\\s+(?:from|in))?|beginning(?:\\s+(?:from|in))?|by\\s+the\\s+end\\s+of|by|until"
            + "|from(?=\\s+(?:19|20)\\d{2}\\s+(?:on|onwards?)\\b))"
            + "(?:\\s+(?:early|mid|late|the\\s+(?:start|beginning|middle|end)\\s+of))?\\s+" + YEAR + AFTER_YEAR_EN
            + "(?:\\s+(?:onwards?|on)\\b)?", FLAGS);
    /** A year right before a lead-in that ends a period: the two are a span ("von 2015 bis 2020"). */
    private static final Pattern YEAR_BEFORE = Pattern.compile("(?<!\\d)(?:19|20)\\d{2}\\s+$");
    /** A point in time: "im Mai 2018", "in May 2018"; "im Jahr 2018"; "in 2018" where no unit follows the number. */
    private static final Pattern POINT_MONTH = Pattern.compile(BEFORE + "(?<lead>im|in)\\s+" + MONTH_NAME + "\\s+"
            + YEAR, FLAGS);
    private static final Pattern POINT_YEAR_DE = Pattern.compile(BEFORE + "(?<lead>im\\s+Jahre?)\\s+" + YEAR, FLAGS);
    private static final Pattern POINT_YEAR_EN = Pattern.compile(BEFORE + "(?<lead>in)\\s+" + YEAR + AFTER_YEAR_EN,
            FLAGS);

    /** Verbs of the present and the future that, beside a date, say what comes. */
    private static final Set<String> COMING = new HashSet<String>(Arrays.asList(
            "wird", "werden", "tritt", "treten", "gilt", "gelten", "soll", "sollen", "muss", "müssen", "darf",
            "dürfen", "greift", "greifen", "entfällt", "entfallen", "endet", "enden", "beginnt", "beginnen",
            "startet", "starten", "kommt", "kommen",
            "will", "shall", "must", "applies", "apply", "comes", "enters", "takes", "becomes", "begins", "starts",
            "ends", "expires", "replaces"));
    /** The plain future: the only forms that announce a point in time ("im Mai 2018 wird", "in 2018 it will"). */
    private static final Set<String> FUTURE = new HashSet<String>(Arrays.asList("wird", "werden", "will", "shall"));
    /** German articles and prepositions: right before a lead-in they open the noun phrase the date stands in. */
    private static final Set<String> OPENS_NOUN_PHRASE = new HashSet<String>(Arrays.asList(
            "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer", "eines", "diese",
            "dieser", "dieses", "diesen", "diesem", "jene", "jener", "jenes", "jenen", "jenem", "alle", "allen",
            "aller", "für", "von", "vom", "mit", "bei", "beim", "nach", "aus", "zu", "zur", "in", "im", "an", "auf",
            "über", "unter", "durch", "gegen", "ohne", "wegen"));
    /** An inflected German participle: "eingeführte", "ergangenen", "geltende". */
    private static final Pattern PARTICIPLE = Pattern.compile("\\p{L}{4,}(?:t|en|nd)(?:e|en|er|es|em)");
    /** A German word with the ending of an inflected adjective: "geschlossene", "gleichzeitigen". */
    private static final Pattern ADJECTIVE = Pattern.compile("\\p{L}{3,}(?:e|en|er|es|em)");
    /** A lead-in of German, by its first word. */
    private static final Pattern GERMAN_LEAD = Pattern.compile("^(?:ab|bis|zum|am|im|mit|spätestens)(?!\\p{L})",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    /** An English participle by its ending ("adopted", "published"); not "need", "exceed". */
    private static final Pattern PARTICIPLE_EN = Pattern.compile("\\p{L}{2,}(?<!e)ed");
    /** Before a participle these make it part of the verb (a passive, a perfect), not a word that tells of a noun. */
    private static final Set<String> AUXILIARY = new HashSet<String>(Arrays.asList("be", "been", "being", "is", "are",
            "am", "was", "were", "get", "gets", "got", "have", "has", "had", "having"));
    /** In a clause with one of these before its date, the date is where something began that still holds. */
    private static final Set<String> SINCE = new HashSet<String>(Arrays.asList("seit", "seitdem", "since"));
    /** Verbs of the past and of what is only supposed: beside a date they tell, they do not announce. */
    private static final Set<String> PAST = new HashSet<String>(Arrays.asList(
            "wurde", "wurden", "worden", "war", "waren", "gewesen", "trat", "traten", "getreten", "galt", "galten",
            "gegolten", "sollte", "sollten", "musste", "mussten", "durfte", "durften", "griff", "griffen",
            "entfiel", "entfielen", "endete", "endeten", "begann", "begannen", "startete", "starteten", "kam",
            "kamen", "hatte", "hatten", "würde", "würden", "konnte", "konnten",
            "was", "were", "been", "came", "entered", "took", "became", "began", "started", "ended", "expired",
            "replaced", "applied", "had", "did", "would"));
}
