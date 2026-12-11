package com.aresstack.askai.research.knowledge;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a piece of page text (a block before cutting, or a passage) says anything at all (package D, 11 Dec 2026).
 * Navigation, a heading on its own, a list of questions without their answers or a table of contents stood at the top
 * of every question's nearest passages, because they repeat the question's words, and the evidence check read them
 * instead of the passages that answer.
 *
 * <p>Two steps, both rules about the shape of the text and its language, never about a site or a subject:</p>
 * <ol>
 *   <li>A text that holds one STATEMENT UNIT is a statement, whatever else it holds: a sentence of at least
 *       {@value #STATEMENT_WORDS} words that ends in {@code . ! :}, also when it runs over several
 *       lines (a PDF breaks its sentences across lines). A passage is never set aside for what it holds besides a
 *       statement.</li>
 *   <li>Only a text without any statement unit is checked for a positive kind of non-statement: {@link Kind#QUESTIONS},
 *       {@link Kind#CONTENTS}, {@link Kind#MENU}, {@link Kind#FRAME}, {@link Kind#HEADING} or {@link Kind#NO_WORDS}.
 *       A text that fits none of them stays a statement (a short fact list without full stops does).</li>
 * </ol>
 *
 * <p>A dropped statement costs more than a kept leftover, so every threshold leans to keeping.</p>
 */
public final class StatementlessText {

    /** What a text is. Everything but {@link #STATEMENT} says nothing a book can cite. */
    public enum Kind {
        STATEMENT("Aussage"),
        /** Questions only, without their answers (an FAQ list whose answers fold out on the page). */
        QUESTIONS("nur Fragen"),
        /** A table of contents: section marks, paragraph signs, dot leaders and page numbers. */
        CONTENTS("Inhaltsverzeichnis"),
        /** Navigation, a menu, a breadcrumb, a row of buttons: many very short lines. */
        MENU("Navigation"),
        /** The page frame: a copyright or imprint line among short lines. */
        FRAME("Seitenrahmen"),
        /** One short line on its own: a heading, a label, a button. */
        HEADING("nur Überschrift"),
        /** No words at all (a page number, a symbol). */
        NO_WORDS("keine Wörter");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        /** The German name shown in the book-run report. */
        public String label() {
            return label;
        }
    }

    /** A sentence of at least this many words that ends in a full stop (or ! : ;) is a statement unit. */
    static final int STATEMENT_WORDS = 5;
    /** A section mark with a title of up to this many words is a contents line ("§ 23 Fälligkeit von ..."). */
    static final int CONTENTS_TITLE_WORDS = 20;
    /** This many words after the last contents line are body text: the passage stays. */
    static final int CONTENTS_TAIL_WORDS = 8;
    /** A line of at least this many words without an end mark goes on in the next line (a PDF line). */
    static final int RUN_ON_WORDS = 6;
    /** A heading on its own has at most this many words. */
    static final int HEADING_WORDS = 8;
    /** A lead line that joins the following block has at most this many words. */
    static final int LEAD_WORDS = 15;
    /** A menu: at least this many lines ... */
    static final int MENU_LINES = 3;
    /** ... of at most this many words on average ... */
    static final double MENU_MEAN_WORDS = 2.5;
    /** ... and none longer than this. */
    static final int MENU_MAX_WORDS = 6;

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'’\\-.]*");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern DIGIT = Pattern.compile("\\d");
    /** Sentence ends; an abbreviation or a single initial before the dot does not end one. */
    private static final Pattern UNIT_END = Pattern.compile("(?<=[\\p{L}\\p{N})\"“”»’'%])([.!?;:]+)(?=\\s|$)");
    private static final Pattern ABBREVIATION = Pattern.compile(
            "(?iu)(?:^|\\s)(?:z\\.?\\s?b|d\\.?\\s?h|u\\.?\\s?a|bzw|ca|vgl|ggf|inkl|evtl|usw|etc|nr|abs|art|s|S|f|ff|"
                    + "dr|prof|st|str|tel|mio|mrd|jh|jahrh|bspw|sog|zzgl|max|min|mind|z|u|o|i|e|v|d|\\p{L})$");
    /** A section mark with or without a short title: "§ 4", "§ 12 (weggefallen)", "Abschnitt 2 Register". */
    private static final Pattern SECTION_MARK_LINE = Pattern.compile(
            "(?iu)^(?:§+|art\\.|artikel|abschnitt|kapitel|teil|anlage|anhang|chapter|section|part)\\s*"
                    + "[0-9ivxlc]+[a-z]?(?:$|[\\s.:)\\-–].*)");
    /** A multi-level section number with a title: "2.1 Anmeldung", "3.4.1. Fristen". */
    private static final Pattern MULTI_LEVEL_LINE = Pattern.compile("^\\d{1,2}(?:\\.\\d{1,3}){1,4}\\.?(?:$|\\s+\\D.*)");
    /** A single-level number with a title: "1 Einleitung", "2. Anmeldung" (only counts beside a contents head). */
    private static final Pattern NUMBERED_LINE = Pattern.compile("^\\d{1,2}\\.?\\s+\\D.*");
    /** A title that ends in a page number after dot leaders ("Anmeldung ........ 12"); table cells do not count. */
    private static final Pattern PAGE_NUMBER_LINE = Pattern.compile("\\p{L}.*?(?:\\.{4,}|(?:\\.\\s){3,}|…+)\\s*\\d{1,4}$");
    /** The head of a table of contents. */
    private static final Pattern CONTENTS_HEAD = Pattern.compile(
            "(?iu)^(?:inhalt|inhalte|inhaltsverzeichnis|inhaltsübersicht|inhaltsangabe|gliederung|übersicht|"
                    + "contents|table of contents)\\s*:?$");
    private static final Pattern FRAME_LINE = Pattern.compile(
            "(?iu)^(?:©|\\(c\\)\\s|copyright\\b|alle rechte vorbehalten|all rights reserved)");
    /** A line that runs on into the next one: it ends in a comma or a joining word. */
    private static final Pattern RUNS_ON = Pattern.compile(
            "(?iu)(?:,|\\b(?:und|oder|sowie|bzw|als|wie|der|die|das|des|dem|den|ein|eine|einer|zu|zum|zur|für|mit|von|"
                    + "and|or|the|of|to|for|with))$");
    private static final Pattern YEAR = Pattern.compile("\\b(?:19|20)\\d{2}\\b");
    /** The end of an ordinal or a section number: one or two digits, or a dotted number. */
    private static final Pattern ORDINAL_END = Pattern.compile("(?:^|[^\\d.,])(?:\\d{1,2}|\\d{1,3}(?:\\.\\d{1,3})+)$");
    /** A mark of a title rather than a clause. */
    private static final Pattern TITLE_MARK = Pattern.compile("[:?|–—·/•»]");
    /** Articles, prepositions, conjunctions and pronouns (German and English): they say nothing about a clause. */
    private static final java.util.Set<String> FUNCTION_WORDS = new java.util.HashSet<String>(java.util.Arrays.asList(
            "der", "die", "das", "des", "dem", "den", "ein", "eine", "einer", "eines", "einem", "einen", "und", "oder",
            "sowie", "für", "von", "vom", "zu", "zum", "zur", "mit", "bei", "beim", "im", "in", "ins", "an", "am", "auf",
            "aus", "nach", "über", "unter", "vor", "als", "wie", "mein", "meine", "meinen", "meiner", "dein", "deine",
            "deinen", "ihr", "ihre", "ihren", "ihrem", "unser", "unsere", "sie", "du", "ich", "wir", "the", "a", "an",
            "of", "and", "or", "for", "to", "with", "on", "at", "by", "from", "vs", "your", "our", "my"));
    /** A number with a unit of measure or money. */
    private static final Pattern MEASURE = Pattern.compile(
            "(?iu)\\d[\\d.,]*\\s?(?:%|€|\\$|w|wp|kw|kwp|kwh|mw|mwh|gw|va|kva|v|kv|a|ma|ah|hz|m|m²|qm|cm|mm|km|kg|g|t|"
                    + "ct|cent|euro|eur|prozent|watt|volt|ampere|meter|metern|jahre|jahren|monate|monaten|tage|tagen|"
                    + "stunden|minuten)(?![\\p{L}])");

    private StatementlessText() {
    }

    /** The kind of {@code text}; {@link Kind#STATEMENT} for anything that holds a statement unit. */
    public static Kind classify(String text) {
        List<String> lines = lines(text);
        if (letters(String.join("", lines)) < 2) {
            return Kind.NO_WORDS;
        }
        List<String> units = new ArrayList<String>();
        for (String line : lines) {
            units.addAll(units(line));
        }
        // a sentence may run over several lines (a PDF breaks its lines): judge the units of the joined lines
        for (String logical : logicalLines(lines)) {
            for (String unit : units(logical)) {
                if (isStatementUnit(unit)) {
                    return Kind.STATEMENT;
                }
            }
        }
        if (isQuestions(units)) {
            return Kind.QUESTIONS;
        }
        if (isContents(lines)) {
            return Kind.CONTENTS;
        }
        if (isFrame(lines)) {
            return Kind.FRAME;
        }
        if (isMenu(lines)) {
            return Kind.MENU;
        }
        if (isHeadingOnly(lines)) {
            return Kind.HEADING;
        }
        return Kind.STATEMENT;
    }

    /** True when {@code text} says nothing a book can cite (any kind but {@link Kind#STATEMENT}). */
    public static boolean isStatementless(String text) {
        return classify(text) != Kind.STATEMENT;
    }

    /**
     * True when {@code block} is a LEAD line: one line of at most {@value #LEAD_WORDS} words that does not end in a
     * full stop or an exclamation mark: a heading, a question, a lead-in ending in a colon. Cutting puts such a line in
     * front of the block that follows, so it becomes the context of that text instead of a passage of its own.
     */
    public static boolean isLead(String block) {
        List<String> lines = lines(block);
        if (lines.size() != 1) {
            return false;
        }
        String line = lines.get(0);
        int words = words(line);
        if (words == 0 || words > LEAD_WORDS || !LETTER.matcher(line).find()) {
            return false;
        }
        char last = line.charAt(line.length() - 1);
        return last != '.' && last != '!' || endsInAbbreviation(line);
    }

    // ------------------------------------------------------------------------------------------------ rules

    private static boolean isStatementUnit(String unit) {
        String trimmed = unit.trim();
        if (trimmed.isEmpty() || words(trimmed) < STATEMENT_WORDS) {
            return false;
        }
        char last = trimmed.charAt(trimmed.length() - 1);
        return last == '.' || last == '!' || last == ':';
    }

    /**
     * Joins a line with the next when the sentence plainly goes on: the line ends in a hyphen, a comma or a joining
     * word, the next line starts in lower case, or the line has at least {@value #RUN_ON_WORDS} words and no end
     * mark (a PDF line). Short lines that start with a capital (menu entries, headings) stay apart.
     */
    static List<String> logicalLines(List<String> lines) {
        List<String> joined = new ArrayList<String>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (current.length() > 0) {
                current.append(current.charAt(current.length() - 1) == '-' ? "" : " ");
            }
            current.append(line);
            boolean last = i == lines.size() - 1;
            if (last || !runsOn(line, lines.get(i + 1))) {
                joined.add(current.toString());
                current.setLength(0);
            }
        }
        return joined;
    }

    private static boolean runsOn(String line, String next) {
        char end = line.charAt(line.length() - 1);
        if (end == '-' || RUNS_ON.matcher(line).find() || Character.isLowerCase(next.codePointAt(0))) {
            return true;
        }
        return words(line) >= RUN_ON_WORDS && !endsInMark(line) && end != ':';
    }

    /**
     * Questions without their answers: at least one question, and everything beside the questions is a label (a
     * heading, a button); a single question stands alone. Anything that could be an answer keeps the text: a unit
     * with a full stop, a number, or a second line after a lone question.
     */
    private static boolean isQuestions(List<String> units) {
        int questions = 0;
        int labels = 0;
        for (String unit : units) {
            if (unit.endsWith("?")) {
                questions++;
            } else if (isLabel(unit)) {
                labels++;
            } else {
                return false;
            }
        }
        return questions >= 2 || questions == 1 && labels == 0;
    }

    /**
     * A table of contents: at least three page-numbered lines; or at least three section marks ("§ 4", "Abschnitt
     * 2", "2.1 Title") that are at least two of five lines; or a contents head ("Inhalt", "Inhaltsübersicht") with
     * at least two numbered or marked lines. A plain numbered list (steps) is none of these. When at least
     * {@value #CONTENTS_TAIL_WORDS} words follow the last contents line, the text goes on into the body (a passage
     * cut after the contents) and stays.
     */
    private static boolean isContents(List<String> lines) {
        int strong = 0;
        int numbered = 0;
        int pages = 0;
        boolean head = false;
        int tailWords = 0;
        for (String line : lines) {
            boolean contents = true;
            if (CONTENTS_HEAD.matcher(line).matches()) {
                head = true;
            } else if (PAGE_NUMBER_LINE.matcher(line).find() && words(line) <= CONTENTS_TITLE_WORDS) {
                pages++;
            } else if (isStrongContentsLine(line)) {
                strong++;
            } else if (NUMBERED_LINE.matcher(line).matches() && words(line) <= HEADING_WORDS + 1
                    && !endsInMark(line)) {
                numbered++;
            } else {
                contents = false;
            }
            tailWords = contents ? 0 : tailWords + words(line);
        }
        boolean shape = pages >= 3
                || strong + pages >= 3 && (strong + pages) * 5 >= lines.size() * 2
                || head && strong + pages + numbered >= 2;
        return shape && tailWords < CONTENTS_TAIL_WORDS;
    }

    /** A section mark or a multi-level section number with at most a short title. */
    private static boolean isStrongContentsLine(String line) {
        if (words(line) > CONTENTS_TITLE_WORDS || endsInMark(line)) {
            return false;
        }
        return SECTION_MARK_LINE.matcher(line).matches() || MULTI_LEVEL_LINE.matcher(line).matches();
    }

    /** A copyright or imprint line among short lines. */
    private static boolean isFrame(List<String> lines) {
        boolean frame = false;
        for (String line : lines) {
            if (FRAME_LINE.matcher(line).find()) {
                frame = true;
            } else if (words(line) > MENU_MAX_WORDS) {
                return false;
            }
        }
        return frame;
    }

    /**
     * Many very short lines that are no list of facts: few words each, no line ends in a mark or runs on into the
     * next (a comma or a joining word at its end), at most one line with a number, most lines start with a capital.
     */
    private static boolean isMenu(List<String> lines) {
        if (lines.size() < MENU_LINES) {
            return false;
        }
        int total = 0;
        int withNumber = 0;
        int capital = 0;
        for (String line : lines) {
            int words = words(line);
            if (words > MENU_MAX_WORDS || endsInMark(line) || RUNS_ON.matcher(line).find()) {
                return false;
            }
            total += words;
            if (DIGIT.matcher(line).find()) {
                withNumber++;
            }
            if (!Character.isLowerCase(line.codePointAt(0))) {
                capital++;
            }
        }
        return total <= MENU_MEAN_WORDS * lines.size() && withNumber <= 1 && capital * 4 >= lines.size() * 3;
    }

    /**
     * A label: at most {@value #HEADING_WORDS} words, no full stop or exclamation mark at the end, no number but a
     * year, and it does not run on into the next line. A heading, a button, a menu entry.
     */
    private static boolean isLabel(String line) {
        int words = words(line);
        if (words == 0 || words > HEADING_WORDS || RUNS_ON.matcher(line).find()) {
            return false;
        }
        char last = line.charAt(line.length() - 1);
        if ((last == '.' || last == '!' || last == ';') && !endsInAbbreviation(line)) {
            return false;
        }
        return !DIGIT.matcher(YEAR.matcher(line).replaceAll("")).find();
    }

    /**
     * One heading line, or a heading with a subheading, a date or a byline: one or two lines of at most
     * {@value #HEADING_WORDS} words each that start with a capital or a number, end in no full stop and do not run
     * on. One number does not make a heading a statement ("3. Anlage anmelden", "ab 48,00 €", "28. Okt. 2026"); a
     * calculation or two measured values do.
     */
    private static boolean isHeadingOnly(List<String> lines) {
        if (lines.isEmpty() || lines.size() > 2 || lines.size() == 2 && lines.get(0).endsWith("?")) {
            return false; // a question with a line after it may be answered there
        }
        for (String line : lines) {
            int words = words(line);
            if (words > HEADING_WORDS || RUNS_ON.matcher(line).find() || holdsFigures(line)
                    || Character.isLowerCase(line.codePointAt(0))) {
                return false; // a line in lower case is part of something larger (a table cell, a list item)
            }
            char last = line.charAt(line.length() - 1);
            if ((last == '.' || last == '!' || last == ';') && !endsInAbbreviation(line)) {
                return false;
            }
        }
        return lines.size() == 2 || !readsLikeClause(lines.get(0));
    }

    /**
     * A heading that reads like a clause ("Die Registrierung selbst bleibt Pflicht"): at least four words, at least
     * two words after the first in lower case that are no article, preposition or conjunction (a verb, an adverb, an
     * adjective), and no mark of a title (colon, question mark, bar, dash, slash, a leading number, all capitals).
     * Such a line may say something on its own, so it stays.
     */
    private static boolean readsLikeClause(String line) {
        if (TITLE_MARK.matcher(line).find() || Character.isDigit(line.codePointAt(0))
                || line.equals(line.toUpperCase(Locale.ROOT))) {
            return false;
        }
        Matcher m = WORD.matcher(line);
        int words = 0;
        int content = 0;
        while (m.find()) {
            String word = m.group();
            if (words++ > 0 && Character.isLowerCase(word.codePointAt(0))
                    && !FUNCTION_WORDS.contains(word.toLowerCase(Locale.ROOT))) {
                content++;
            }
        }
        return words >= 4 && content >= 2;
    }

    /** A calculation or two measured values ("2 Module à 430 Wp = 860 Wp"): figures, not a heading. */
    private static boolean holdsFigures(String line) {
        if (line.indexOf('=') >= 0) {
            return true;
        }
        Matcher m = MEASURE.matcher(line);
        int count = 0;
        while (m.find()) {
            count++;
        }
        return count >= 2;
    }

    /** The line ends in a sentence mark: . ! ? ; or a comma. */
    private static boolean endsInMark(String line) {
        char last = line.charAt(line.length() - 1);
        return last == '.' || last == '!' || last == '?' || last == ';' || last == ',';
    }

    // ------------------------------------------------------------------------------------------------ text

    /** Non-blank lines, trimmed, with ' | ' kept as is (it is text); no-break spaces count as spaces. */
    static List<String> lines(String text) {
        List<String> lines = new ArrayList<String>();
        if (text == null) {
            return lines;
        }
        for (String line : text.replace(' ', ' ').replace("­", "").split("\\r?\\n|\\r")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                lines.add(trimmed);
            }
        }
        return lines;
    }

    /** The sentence-like units of one line: cut after . ! ? ; : unless the dot ends an abbreviation or a number. */
    static List<String> units(String line) {
        List<String> units = new ArrayList<String>();
        Matcher m = UNIT_END.matcher(line);
        int from = 0;
        while (m.find()) {
            String candidate = line.substring(from, m.end());
            if (m.group(1).startsWith(".") && endsInAbbreviation(candidate)) {
                continue;
            }
            units.add(candidate.trim());
            from = m.end();
        }
        if (from < line.length() && !line.substring(from).trim().isEmpty()) {
            units.add(line.substring(from).trim());
        }
        return units;
    }

    private static boolean endsInAbbreviation(String text) {
        String trimmed = text.trim();
        if (!trimmed.endsWith(".")) {
            return false;
        }
        String head = trimmed.substring(0, trimmed.length() - 1);
        if (ORDINAL_END.matcher(head).find()) {
            return true; // "1." "am 3." "3.1." an ordinal or a section number, not "seit 2024." or "bei 800."
        }
        return ABBREVIATION.matcher(head).find();
    }

    static int words(String text) {
        int n = 0;
        Matcher m = WORD.matcher(text);
        while (m.find()) {
            n++;
        }
        return n;
    }

    private static int letters(String text) {
        int n = 0;
        for (int i = 0; i < text.length(); i++) {
            if (Character.isLetter(text.charAt(i))) {
                n++;
            }
        }
        return n;
    }

    /** For diagnostics: the kind's label, lower case. */
    static String labelOf(String text) {
        return classify(text).label().toLowerCase(Locale.GERMAN);
    }
}
