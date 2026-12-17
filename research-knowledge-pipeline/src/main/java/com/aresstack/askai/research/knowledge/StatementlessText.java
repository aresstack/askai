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
 *       A text that fits none of them stays a statement (a short fact list without full stops does, and so does
 *       any line with a number, a "key: value" pair or a word that reads like a verb or an adjective). Every
 *       positive kind also asks that no line of it reads like a clause: a line that may say something keeps the
 *       text.</li>
 * </ol>
 *
 * <p>A dropped statement costs more than a kept leftover, so every threshold leans to keeping. A text longer than
 * {@value #MAX_JUDGED_CHARS} characters is always a statement: navigation, headings and question lists are short,
 * and the rules stay cheap.</p>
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
    /** A statement ending in a colon keeps at most this many texts after it (the entries of the list it announces). */
    static final int ANNOUNCED_TEXTS = 30;
    /** The options of a question on a line of their own ("Der Mieter oder der Vermieter?") have at most this many words. */
    static final int OPTION_WORDS = 8;
    /** A menu: at least this many lines ... */
    static final int MENU_LINES = 3;
    /** ... of at most this many words on average ... */
    static final double MENU_MEAN_WORDS = 2.5;
    /** ... and none longer than this ... */
    static final int MENU_MAX_WORDS = 4;
    /** ... and at least this many entries of the site frame (home, contact, imprint), a third of the lines or more. */
    static final int MENU_CHROME_LINES = 2;
    /** A page frame: the copyright line among lines of at most this many words (or entries of the site frame). */
    static final int FRAME_WORDS = 6;
    /** A longer text is a statement without further checks. */
    static final int MAX_JUDGED_CHARS = 4000;
    /** Contents lines are short: a longer line is never one (it also bounds the cost of the line patterns). */
    private static final int CONTENTS_LINE_CHARS = 300;
    /** Labels that may stand before the first question of a question list ("FAQ", "Häufige Fragen"). */
    static final int QUESTION_LIST_LABELS = 2;

    private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'’\\-.]*");
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Pattern DIGIT = Pattern.compile("\\d");
    /** A figure: a number with its groups ("1.200", "1,5", "2026"). */
    private static final Pattern FIGURE = Pattern.compile("\\d+(?:[.,]\\d+)*");
    /** Sentence ends; an abbreviation or a single initial before the dot does not end one. */
    private static final Pattern UNIT_END = Pattern.compile("(?<=[\\p{L}\\p{N})\"“”»’'%])([.!?;:]+)(?=\\s|$)");
    private static final Pattern ABBREVIATION = Pattern.compile(
            "(?iu)(?:^|\\s)(?:z\\.?\\s?b|d\\.?\\s?h|u\\.?\\s?a|bzw|ca|vgl|ggf|inkl|evtl|usw|etc|nr|abs|art|s|S|f|ff|"
                    + "dr|prof|st|str|tel|mio|mrd|jh|jahrh|bspw|sog|zzgl|max|min|mind|z|u|o|i|e|v|d|\\p{L})$");
    /** A section mark with or without a short title: "§ 4", "§ 12 (weggefallen)", "Abschnitt 2 Register". */
    private static final Pattern SECTION_MARK_LINE = Pattern.compile(
            "(?iu)^(?:§+|art\\.|artikel|abschnitt|kapitel|teil|anlage|anhang|chapter|section|part)\\s*"
                    + "[0-9ivxlc]+[a-z]?(?:$|[\\s.:)\\-–].*)");
    /**
     * A multi-level section number with a title: "2.1 Anmeldung", "3.4.1. Fristen". No group with a leading zero
     * or more than two digits (a date "01.03.24", a price "1.299 €") and no unit after it ("3.5 GHz", "10.30 Uhr").
     */
    private static final Pattern MULTI_LEVEL_LINE = Pattern.compile("(?iu)^[1-9]\\d?(?:\\.(?:0|[1-9]\\d?)){1,3}\\.?"
            + "(?:$|\\s+(?!(?:uhr|h|min|sek|s|ghz|mhz|hz|gb|mb|tb|kb|kg|g|t|km|m|cm|mm|m²|qm|kw|kwh|kwp|wp|w|mw|mwh|v|kv|"
            + "a|ah|mah|va|%|€|\\$|eur|euro|ct|cent|prozent|mio|mrd|millionen|milliarden|jahre|jahren|monate|monaten|"
            + "tage|tagen|stunden|minuten|liter|l)(?![\\p{L}]))\\D.*)");
    /** A single-level number with a title: "1 Einleitung", "2. Anmeldung" (only counts beside a contents head). */
    private static final Pattern NUMBERED_LINE = Pattern.compile("^\\d{1,2}\\.?\\s+\\D.*");
    /** A title that ends in a page number after dot leaders ("Anmeldung ........ 12"); table cells do not count. */
    private static final Pattern PAGE_NUMBER_END = Pattern.compile("(?:\\.{4,}|(?:\\.\\s){3,}|…+)\\s*\\d{1,4}$");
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
    /**
     * The numbering in front of a heading: "3.", "2.1", "IV.", "§ 4", "Art. 5", "Kapitel 2". A bare number without a
     * dot is no numbering: "10 Jahre Garantie", "12 Mitarbeiter" start with a quantity.
     */
    private static final Pattern LEADING_NUMBER = Pattern.compile(
            "(?iu)^(?:(?:§+|art\\.|artikel|abschnitt|kapitel|teil|anlage|anhang|chapter|section|part)\\s*"
                    + "(?:\\d{1,3}[a-z]?(?:\\.\\d{1,3})*\\.?|[ivxlc]+\\.?)"
                    + "|\\d{1,3}(?:\\.\\d{1,3})*\\.|\\d{1,3}(?:\\.\\d{1,3})+|[ivxlc]+\\.)\\s+");
    /** The leading number of a numbered line ("2. Anmeldung"). */
    private static final Pattern LEADING_INTEGER = Pattern.compile("^(\\d{1,2})");
    /** The page number at the end of a contents line. */
    private static final Pattern TRAILING_INTEGER = Pattern.compile("(\\d{1,4})$");
    /** A word in brackets: "(weggefallen)", "(aufgehoben)" in a contents line of a law. */
    private static final Pattern BRACKETED = Pattern.compile("\\([^()]*\\)");
    /** A count with thousands marks: "1.200.000", "2.300" (a date "27.02.2026" is none). */
    private static final Pattern GROUPED_NUMBER = Pattern.compile(
            "(?<![\\d.,])\\d{1,3}(?:[.,\u00a0\u202f]\\d{3})+(?![\\d.,]\\d)");
    /** A heading that names questions: "Häufig gestellte Fragen", "Fragen und Antworten", "Common questions". */
    private static final Pattern QUESTION_HEAD = Pattern.compile(
            "(?iu)\\b(?:fragen|antworten|faq|faqs|questions|answers|ask)\\b");
    /** A question that tells a fact: "Wussten Sie, dass ...?" It is no question a reader asks. */
    private static final Pattern TOLD_QUESTION = Pattern.compile(
            "(?iu)^(?:wussten sie|wusstest du|wisst ihr|schon gewusst|did you know)\\b");
    /** Options of a question ("Der Mieter oder der Vermieter?"): a second question unit with them asks nothing new. */
    private static final Pattern ALTERNATIVES = Pattern.compile(
            "(?iu)\\b(?:oder|bzw|beziehungsweise|entweder|or|either)\\b");
    /** A number with a unit right before the dot ("800 W.", "5 kg."): the dot ends the sentence, it is no initial. */
    private static final Pattern NUMBER_UNIT_END = Pattern.compile("(?iu)\\d[\\d.,]*\\s?(?:\\p{L}{1,4}|m²|%|€)$");
    /**
     * Entries of a site frame: a menu that holds one of them is navigation. General words of web sites only
     * (German and English), no subject.
     */
    private static final Pattern CHROME_ENTRY = Pattern.compile(
            "(?iu)^(?:startseite|home|homepage|kontakt|kontaktformular|impressum|datenschutz|datenschutzerklärung|"
                    + "datenschutzhinweise|agb|nutzungsbedingungen|barrierefreiheit|erklärung zur barrierefreiheit|"
                    + "sitemap|login|log in|logout|einloggen|anmelden|abmelden|registrieren|mein konto|konto|suche|"
                    + "menü|menu|hauptmenü|hauptmenu|hauptnavigation|navigation|menü überspringen|"
                    + "navigation überspringen|zum inhalt|zur navigation|zur suche|inhalt|skip to content|"
                    + "skip to main content|newsletter|karriere|jobs|presse|über uns|wir über uns|hilfe|"
                    + "service|faq|cookie-einstellungen|cookies|cookie-richtlinie|nach oben|zurück|weiter|mehr|"
                    + "mehr erfahren|mehr lesen|weiterlesen|alle anzeigen|teilen|drucken|merken|warenkorb|merkliste|"
                    + "shop|rss|facebook|twitter|x|instagram|youtube|linkedin|xing|whatsapp|mastodon|tiktok|"
                    + "privacy|privacy policy|imprint|contact|contact us|about|about us|terms|terms of use|careers|"
                    + "search|sign in|sign up|log out|cart|share|print|back|next|read more|more)$");
    /** The end of an ordinal or a section number: one or two digits, or a dotted number. */
    private static final Pattern ORDINAL_END = Pattern.compile("(?:^|[^\\d.,])(?:\\d{1,2}|\\d{1,3}(?:\\.\\d{1,3})+)$");
    /** Articles, prepositions, conjunctions and pronouns (German and English): they say nothing about a clause. */
    private static final java.util.Set<String> FUNCTION_WORDS = new java.util.HashSet<String>(java.util.Arrays.asList(
            "der", "die", "das", "des", "dem", "den", "ein", "eine", "einer", "eines", "einem", "einen", "und", "oder",
            "sowie", "für", "von", "vom", "zu", "zum", "zur", "mit", "bei", "beim", "im", "in", "ins", "an", "am", "auf",
            "aus", "nach", "über", "unter", "vor", "als", "wie", "mein", "meine", "meinen", "meiner", "dein", "deine",
            "deinen", "ihr", "ihre", "ihren", "ihrem", "unser", "unsere", "sie", "du", "ich", "wir", "the", "a", "an",
            "of", "and", "or", "for", "to", "with", "on", "at", "by", "from", "vs", "your", "our", "my", "ab", "bis",
            "um", "ohne", "gegen", "durch", "pro", "je", "per", "innerhalb", "außerhalb", "seit", "während", "zwischen",
            "neben", "hinter", "dieser", "diese", "dieses", "diesem", "diesen", "jeder", "jede", "jedes", "alle",
            "kein", "keine", "keinen", "keiner", "ihres", "seine", "sein", "seinen", "unseren", "euer", "eure",
            "in", "into", "this", "that", "these", "those", "all", "any", "no", "its", "their", "his", "her",
            "ums", "aufs", "fürs", "übers", "rund"));
    /** A number with a unit of measure or money. */
    private static final Pattern MEASURE = Pattern.compile(
            "(?iu)\\d[\\d.,]*\\s?(?:%|€|\\$|w|wp|kw|kwp|kwh|mw|mwh|gw|va|kva|v|kv|a|ma|ah|hz|m|m²|qm|cm|mm|km|kg|g|t|"
                    + "ct|cent|euro|eur|prozent|watt|volt|ampere|meter|metern|jahre|jahren|monate|monaten|tage|tagen|"
                    + "stunden|minuten)(?![\\p{L}])");

    private StatementlessText() {
    }

    /** The kind of {@code text}; {@link Kind#STATEMENT} for anything that holds a statement unit. */
    public static Kind classify(String text) {
        if (text != null && text.length() > MAX_JUDGED_CHARS) {
            return Kind.STATEMENT;
        }
        List<String> lines = lines(text);
        String all = String.join(" ", lines);
        if (letters(all) < 2 && !holdsMeasure(all)) {
            return Kind.NO_WORDS; // a symbol, a page number, a date alone; a figure ("87 %", "1.299 €") says something
        }
        // a sentence may run over several lines (a PDF breaks its lines): judge the units of the joined lines
        List<String> units = new ArrayList<String>();
        for (String logical : logicalLines(lines)) {
            for (String unit : units(logical)) {
                if (isStatementUnit(unit)) {
                    return Kind.STATEMENT;
                }
                units.add(unit);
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
     * True when {@code text} announces what follows: it ends in a colon, after any space ("Prüfen Sie in dieser
     * Reihenfolge:", "Mitzubringen sind:"), and is a statement, or a heading of at least two words ("Zuständig ist:",
     * "Ansprechpartner sind:"). The list after it is what the text says, even a list of questions to check or a list
     * of titles, so it stays ({@link #canFollowAnnouncement}). A single word with a colon ("Inhalt:", "Kontakt:")
     * names a part of the page and announces nothing.
     */
    public static boolean announces(String text) {
        if (text == null) {
            return false;
        }
        int end = text.length();
        while (end > 0 && isSpace(text.charAt(end - 1))) {
            end--;
        }
        if (end == 0 || text.charAt(end - 1) != ':') {
            return false;
        }
        Kind kind = classify(text);
        return kind == Kind.STATEMENT || kind == Kind.HEADING && words(text) >= 2;
    }

    /** Whether a text of kind {@code next} can be the list a statement announces: anything but navigation or frame. */
    public static boolean canFollowAnnouncement(Kind next) {
        return next != null && next != Kind.MENU && next != Kind.FRAME;
    }

    /**
     * Whether a text of kind {@code next}, right after the text {@code question} with a single question, is a short
     * answer that keeps the question with it: anything that says nothing on its own except a further question,
     * navigation or the page frame. A short answer ("Nicht erforderlich"), a date alone ("01.07.2026") or a list that
     * the shape rules read as contents may be the answer, so both texts stay; so may a short statement ("Ja, das ist
     * Pflicht.", at most {@value #LEAD_WORDS} words) that means nothing without its question. A longer statement stays
     * anyway, and the question alone is its heading (hand-labelled in the census of book 1: 120 such questions, all
     * headings), so it does not pair, unless the question carries a figure in a label of its own ("Förderstopp seit
     * März 2026:" before the question) or a figure the answer does not repeat ("Warum ist der Zuschuss seit dem 1.
     * März auf 1.200 Euro begrenzt?"), which nothing else may say. Navigation needs two entries of the site frame, so
     * a list of nouns as an answer is no navigation.
     */
    public static boolean pairsWithQuestion(String question, Kind next, String nextText) {
        if (next == null || next == Kind.QUESTIONS || next == Kind.MENU || next == Kind.FRAME) {
            return false;
        }
        String answer = nextText == null ? "" : spaced(nextText);
        if (next != Kind.STATEMENT || words(answer) <= LEAD_WORDS) {
            return true;
        }
        for (String logical : logicalLines(lines(question))) {
            for (String unit : units(logical)) {
                if (!unit.endsWith("?") && DIGIT.matcher(unit).find()) {
                    return true; // a figure in a label of its own: "Förderstopp seit März 2026:"
                }
            }
        }
        Matcher figure = FIGURE.matcher(spaced(question));
        while (figure.find()) {
            if (!Pattern.compile("(?<![\\d.,])" + Pattern.quote(figure.group()) + "(?![\\d]|[.,]\\d)").matcher(answer)
                    .find()) {
                return true; // the question says something the answer does not repeat: "seit 1. März auf 1.200 Euro?"
            }
        }
        return false;
    }

    /**
     * The neighbour rules over the texts of one source in reading order (package D, the same for blocks being cut and
     * for stored passages): which texts stay although their kind is not {@link Kind#STATEMENT}.
     * <ul>
     *   <li>A text with a single question and the text after it stay when that text answers it
     *       ({@link #pairsWithQuestion}). So does the text after any other text whose last line is a single question
     *       (the leads of a page joined before a date or a phone number that answers the last of them).</li>
     *   <li>A text that announces ({@link #announces}) keeps the text after it unless that is navigation or the frame
     *       ({@link #canFollowAnnouncement}): the list it announces; an announcing heading stays with it. A list that
     *       a stored capture holds as one line per text stays whole: after a first entry of one line, the next texts
     *       of one line without a statement unit stay too, whatever their kind but navigation and frame, up to the
     *       first text of more lines or with a statement unit and at most {@value #ANNOUNCED_TEXTS} in all.</li>
     * </ul>
     *
     * @param texts       the texts in reading order
     * @param kinds       their kinds ({@link #classify}, or {@link Kind#STATEMENT} where the caller knows better)
     * @param mayAnnounce which texts may announce ({@code null}: all)
     */
    public static boolean[] keptByNeighbours(List<String> texts, Kind[] kinds, boolean[] mayAnnounce) {
        int n = texts.size();
        boolean[] keep = new boolean[n];
        for (int i = 0; i + 1 < n; i++) {
            Kind kind = kinds[i];
            if (kind == Kind.MENU || kind == Kind.FRAME) {
                continue;
            }
            String text = texts.get(i);
            if (kind == Kind.QUESTIONS ? questions(text) == 1
                    && pairsWithQuestion(text, kinds[i + 1], texts.get(i + 1))
                    : asksLast(text) && pairsWithQuestion(lastLine(text), kinds[i + 1], texts.get(i + 1))) {
                keep[i] = true;
                keep[i + 1] = true;
            }
            if ((kind == Kind.STATEMENT || kind == Kind.HEADING) && (mayAnnounce == null || mayAnnounce[i])
                    && announces(text)) {
                for (int j = i + 1; j < n && j <= i + ANNOUNCED_TEXTS; j++) {
                    boolean entry = lines(texts.get(j)).size() == 1 && !saysSomething(texts.get(j));
                    if (!canFollowAnnouncement(kinds[j]) || j > i + 1 && !entry
                            || kinds[j] == Kind.STATEMENT && !entry) {
                        break;
                    }
                    keep[j] = true;
                    keep[i] = true;
                    if (!entry) {
                        break; // a list of several lines is the whole list
                    }
                }
            }
        }
        return keep;
    }

    /** The last logical line of {@code text} is a single question. */
    private static boolean asksLast(String text) {
        String last = lastLine(text);
        return last.endsWith("?") && questions(last) == 1;
    }

    private static String lastLine(String text) {
        List<String> logical = logicalLines(lines(text));
        return logical.isEmpty() ? "" : logical.get(logical.size() - 1);
    }

    /** {@code text} holds a statement unit ({@link #classify}, step 1). */
    private static boolean saysSomething(String text) {
        for (String logical : logicalLines(lines(text))) {
            for (String unit : units(logical)) {
                if (isStatementUnit(unit)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * The number of questions in {@code text}. A question unit counts, except one that only gives the options of the
     * question before it: on the same line, or on a line of its own with at most {@value #OPTION_WORDS} words ("Wer
     * zahlt den Zähler? Der Mieter oder der Vermieter?" is one question, also over two lines; "Wer prüft die Daten?
     * Was kostet die Meldung?" are two).
     */
    public static int questions(String text) {
        int n = 0;
        boolean asked = false;
        for (String logical : logicalLines(lines(text))) {
            boolean askedOnLine = false;
            for (String unit : units(logical)) {
                if (unit.endsWith("?")) {
                    boolean options = asked && ALTERNATIVES.matcher(unit).find()
                            && (askedOnLine || words(unit) <= OPTION_WORDS);
                    if (!options) {
                        n++;
                    }
                    asked = true;
                    askedOnLine = true;
                }
            }
        }
        return n;
    }

    /**
     * True when {@code block} is a LEAD line: one line of at most {@value #LEAD_WORDS} words that does not end in a
     * full stop or an exclamation mark: a heading, a question, a lead-in ending in a colon, a figure ("87 %"). Cutting
     * puts such a line in front of the block that follows, so it becomes the context of that text instead of a
     * passage of its own.
     */
    public static boolean isLead(String block) {
        List<String> lines = lines(block);
        if (lines.size() != 1) {
            return false;
        }
        String line = lines.get(0);
        int words = words(line);
        if (words == 0 || words > LEAD_WORDS || !LETTER.matcher(line).find() && !holdsMeasure(line)) {
            return false; // a page number "- 3 -" is no lead; a figure "87 %" or "1.200.000" is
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
     * Questions without their answers: at least one question, and nothing after a question but further questions.
     * Whatever follows a question may be its answer ("Wer ist zuständig? Der Netzbetreiber"), so it keeps the text,
     * however short it is. Before the first question at most {@value #QUESTION_LIST_LABELS} labels may stand (a
     * heading, "Häufige Fragen"), and none may read like a clause unless it ends in a colon (a lead-in: "Gerät
     * kaufen: Set oder Einzelteile?") or names questions ("Häufig gestellte Fragen"); more short lines before it are a list that says something (pros and cons, a
     * scope of delivery) and keep the text, and so does a clause ("Kein Elektriker nötig"). A question that tells a
     * fact ("Wussten Sie, dass ...?") keeps it too.
     */
    private static boolean isQuestions(List<String> units) {
        int questions = 0;
        int labels = 0;
        for (String unit : units) {
            if (unit.endsWith("?") && !TOLD_QUESTION.matcher(unit).find()) {
                questions++;
            } else if (questions > 0 || ++labels > QUESTION_LIST_LABELS || !isLabel(unit)
                    || !unit.endsWith(":") && !QUESTION_HEAD.matcher(unit).find() && readsLikeClause(unit)) {
                return false;
            }
        }
        return questions >= 1;
    }

    /**
     * A table of contents: at least three page-numbered lines whose page numbers never go down; or at least three
     * section marks ("§ 4", "Abschnitt 2", "2.1 Title") that are at least two of five lines; or a contents head
     * ("Inhalt", "Inhaltsübersicht") with at least two marked lines or lines numbered 1, 2, 3 in a row. A contents
     * line is a title: it does not read like a clause ("§ 4 gilt nicht für ...", "1.1 Konto anlegen") and holds no
     * figure ("Teil 1: 49 €", "1 Modul" twice); and when a quarter of the lines read like a clause the text is no
     * contents.
     * A plain numbered list (steps), a list of rules by paragraph or a table of figures after dot leaders is none
     * of these. When at least {@value #CONTENTS_TAIL_WORDS} words follow the last contents line, the text goes on
     * into the body (a passage cut after the contents) and stays.
     */
    private static boolean isContents(List<String> lines) {
        int strong = 0;
        int numbered = 0;
        int lastNumber = 0;
        boolean inOrder = true;
        int pages = 0;
        int lastPage = -1;
        boolean head = false;
        int tailWords = 0;
        int clauses = 0;
        for (String line : lines) {
            boolean contents = true;
            boolean shortLine = line.length() <= CONTENTS_LINE_CHARS && words(line) <= CONTENTS_TITLE_WORDS;
            if (CONTENTS_HEAD.matcher(line).matches()) {
                head = true;
            } else if (shortLine && LETTER.matcher(line).find() && PAGE_NUMBER_END.matcher(line).find()) {
                Matcher page = TRAILING_INTEGER.matcher(line);
                int number = page.find() ? Integer.parseInt(page.group(1)) : 0;
                if (number < lastPage) {
                    return false; // figures after dot leaders ("Bayern .... 1200 / Hessen .... 800"), no pages
                }
                lastPage = number;
                pages++;
            } else if (shortLine && isStrongContentsLine(line)) {
                strong++;
            } else if (shortLine && NUMBERED_LINE.matcher(line).matches() && words(line) <= HEADING_WORDS + 1
                    && !endsInMark(line) && isContentsTitle(line)) {
                Matcher m = LEADING_INTEGER.matcher(line);
                int number = m.find() ? Integer.parseInt(m.group(1)) : -1;
                inOrder &= numbered == 0 || number == lastNumber + 1;
                lastNumber = number;
                numbered++;
            } else {
                contents = false;
                clauses += readsLikeClause(line) ? 1 : 0;
            }
            tailWords = contents ? 0 : tailWords + words(line);
        }
        if (clauses * 4 >= lines.size()) {
            return false; // a list of rules or statements by paragraph ("Art. 1 GG / Die Würde des Menschen ...")
        }
        int marked = strong + pages + (inOrder ? numbered : 0);
        boolean shape = pages >= 3
                || strong + pages >= 3 && (strong + pages) * 5 >= lines.size() * 2
                || head && marked >= 2;
        return shape && tailWords < CONTENTS_TAIL_WORDS;
    }

    /** A section mark or a multi-level section number with at most a short title that is no clause. */
    private static boolean isStrongContentsLine(String line) {
        if (words(line) > CONTENTS_TITLE_WORDS || endsInMark(line)) {
            return false;
        }
        return (SECTION_MARK_LINE.matcher(line).matches() || MULTI_LEVEL_LINE.matcher(line).matches())
                && isContentsTitle(line);
    }

    /**
     * The title of a contents line: no lower-case word right after the numbering ("§ 4 gilt ..."), no figure, and no
     * word in lower case that is no article or preposition and stands before a word in lower case or at the end (a
     * verb: "Konto anlegen", "GG schützt die ..."); an adjective before its noun ("gespeicherter Daten") is part of
     * a title. A word in brackets ("(weggefallen)") does not count.
     */
    private static boolean isContentsTitle(String line) {
        String plain = BRACKETED.matcher(line).replaceAll(" ").trim();
        String title = LEADING_NUMBER.matcher(plain).replaceFirst("");
        if (MEASURE.matcher(title).find() || title.indexOf('€') >= 0 || title.indexOf('%') >= 0) {
            return false;
        }
        Matcher first = WORD.matcher(title);
        if (first.find() && Character.isLowerCase(first.group().codePointAt(0))
                && !FUNCTION_WORDS.contains(first.group().toLowerCase(Locale.ROOT))) {
            return false;
        }
        return predicateWords(plain) == 0;
    }

    /**
     * Words after the first in lower case that are no article, preposition, conjunction or pronoun and are not
     * followed by a word with a capital (an adjective before its noun is not counted).
     */
    private static int predicateWords(String line) {
        List<String> words = new ArrayList<String>();
        Matcher m = WORD.matcher(line);
        while (m.find()) {
            words.add(m.group());
        }
        int predicates = 0;
        for (int i = 1; i < words.size(); i++) {
            String word = words.get(i);
            boolean beforeNoun = i + 1 < words.size() && Character.isUpperCase(words.get(i + 1).codePointAt(0));
            if (Character.isLowerCase(word.codePointAt(0)) && !FUNCTION_WORDS.contains(word.toLowerCase(Locale.ROOT))
                    && !beforeNoun) {
                predicates++;
            }
        }
        return predicates;
    }

    /**
     * The page frame: a copyright or imprint line, and every other line an entry of the site frame ("Impressum |
     * Datenschutz") or a short line of at most {@value #FRAME_WORDS} words that does not read like a clause. A credit
     * line under a caption that says something ("© dpa" after "Bundestag beschließt Heizungsgesetz") or a test
     * result ("Note gut") keeps the text.
     */
    private static boolean isFrame(List<String> lines) {
        boolean frame = false;
        for (String line : lines) {
            if (FRAME_LINE.matcher(line).find()) {
                frame = true;
            } else if (!isChromeLine(line) && (words(line) > FRAME_WORDS || readsLikeClause(line))) {
                return false;
            }
        }
        return frame;
    }

    /**
     * Navigation: many very short lines that are no list of facts: few words each, no line ends in a mark or runs on
     * into the next (a comma or a joining word at its end), at most one line with a number, most lines start with a
     * capital. A short list of nouns can be a list of facts ("Lieferumfang / Zwei Solarmodule / Ein Wechselrichter",
     * symptoms, required papers), so the shape alone is never enough: at least {@value #MENU_CHROME_LINES} entries
     * must belong to a site frame ("Startseite", "Kontakt", "Impressum"), and unless they are half of the lines, no
     * other line may read like a clause ("Wir suchen Elektriker", "Kein Elektriker nötig").
     */
    private static boolean isMenu(List<String> lines) {
        if (lines.size() < MENU_LINES) {
            return false;
        }
        int total = 0;
        int withNumber = 0;
        int capital = 0;
        int chrome = 0;
        boolean clause = false;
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
            if (isChromeLine(line)) {
                chrome++;
            } else {
                clause |= readsLikeClause(line);
            }
        }
        boolean shape = total <= MENU_MEAN_WORDS * lines.size() && withNumber <= 1 && capital * 4 >= lines.size() * 3;
        return shape && chrome >= MENU_CHROME_LINES && (!clause || chrome * 2 >= lines.size());
    }

    /** One or more entries of the site frame, alone or apart by bars or arrows ("Impressum | Datenschutz"). */
    private static boolean isChromeLine(String line) {
        boolean any = false;
        for (String part : line.split("[›»>|•·/]+")) {
            String entry = part.trim();
            if (entry.isEmpty()) {
                continue;
            }
            if (!CHROME_ENTRY.matcher(entry).matches()) {
                return false;
            }
            any = true;
        }
        return any;
    }

    /**
     * A measured value or an amount: a number with a unit, a currency or a degree sign ("87 %", "20 °C"), or a count
     * with thousands marks ("1.200.000"). A page number or a date alone is none.
     */
    private static boolean holdsMeasure(String text) {
        return MEASURE.matcher(text).find() || GROUPED_NUMBER.matcher(text).find()
                || DIGIT.matcher(text).find() && text.indexOf('°') >= 0;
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
     * One heading line on its own: one line of at most {@value #HEADING_WORDS} words that starts with a capital or a
     * number, ends in no sentence mark and does not run on, and holds nothing a fact needs. Any number after the
     * numbering of the heading keeps the line (a price, a date, a measured value: "Preis ab 49,00 €", "10 Jahre
     * Garantie"), and so does a "key: value" pair ("Zuständigkeit: Netzbetreiber") and a clause
     * ({@link #readsLikeClause}). An entry of the site frame on its own ("Mehr erfahren") is a label. Two lines are
     * never a heading here: a heading with its line of text, or two short facts, may say something.
     */
    private static boolean isHeadingOnly(List<String> lines) {
        if (lines.size() != 1) {
            return false;
        }
        String line = lines.get(0);
        if (isChromeLine(line)) {
            return true;
        }
        if (words(line) > HEADING_WORDS || RUNS_ON.matcher(line).find() || Character.isLowerCase(line.codePointAt(0))) {
            return false; // a line in lower case is part of something larger (a table cell, a list item)
        }
        char last = line.charAt(line.length() - 1);
        if ((last == '.' || last == '!' || last == ';' || last == '?') && !endsInAbbreviation(line)) {
            return false;
        }
        String title = LEADING_NUMBER.matcher(line).replaceFirst("");
        if (DIGIT.matcher(title).find() || holdsFigures(line) || MEASURE.matcher(line).find()) {
            return false;
        }
        int colon = title.indexOf(':');
        if (colon >= 0 && colon < title.length() - 1 && LETTER.matcher(title.substring(colon + 1)).find()) {
            return false; // "Zuständigkeit: Netzbetreiber" is a pair of key and value
        }
        return !readsLikeClause(title);
    }

    /**
     * A line that reads like a clause ("Die Registrierung bleibt Pflicht", "Kein Elektriker nötig", "Versand
     * kostenlos"): at least three words, at least one of them after the first in lower case and no article,
     * preposition, conjunction or pronoun (a verb, an adverb, an adjective); or two words whose second is such a word
     * and no infinitive ("Firma eintragen", "Jetzt anmelden" are buttons) and the line is no lead-in ending in a colon.
     * A bar ({@code |}) marks a page title, and a line in capitals cannot be told (it stays a heading). Such a line may
     * say something on its own, so it stays. German nouns are written with a capital, so a line of nouns ("Anmeldung
     * im Register", "Häufige Fragen und Antworten") is no clause.
     */
    private static boolean readsLikeClause(String line) {
        if (line.indexOf('|') >= 0 || line.equals(line.toUpperCase(Locale.ROOT))) {
            return false;
        }
        int words = words(line);
        if (words >= 3) {
            return contentWords(line) >= 1;
        }
        if (words != 2 || line.endsWith(":") || contentWords(line) == 0) {
            return false;
        }
        Matcher m = WORD.matcher(line);
        m.find();
        m.find();
        String second = m.group().toLowerCase(Locale.ROOT);
        return !second.endsWith("en") && !second.endsWith("ern") && !second.endsWith("eln");
    }

    /** Words after the first in lower case that are no article, preposition, conjunction or pronoun. */
    private static int contentWords(String line) {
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
        return content;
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

    /** Non-blank lines, trimmed, with ' | ' kept as is (it is text); every space character counts as a space. */
    static List<String> lines(String text) {
        List<String> lines = new ArrayList<String>();
        if (text == null) {
            return lines;
        }
        for (String line : spaced(text).split("\\r?\\n|\\r")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                lines.add(trimmed);
            }
        }
        return lines;
    }

    /**
     * {@code text} with every space character as a plain space (no-break, narrow, thin, figure, ideographic space, a
     * tab), a line or paragraph separator as a line break, and the invisible characters (soft hyphen, zero-width
     * space, word joiner, byte order mark) removed: the rules see the same text however a page spaced it.
     */
    static String spaced(String text) {
        StringBuilder b = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\u00ad' || c == '\u200b' || c == '\u2060' || c == '\ufeff') {
                continue;
            }
            if (c == '\u2028' || c == '\u2029') {
                b.append('\n');
            } else if (c != '\n' && c != '\r' && isSpace(c)) {
                b.append(' ');
            } else {
                b.append(c);
            }
        }
        return b.toString();
    }

    private static boolean isSpace(char c) {
        return Character.isWhitespace(c) || Character.isSpaceChar(c) || c == '\u200b' || c == '\ufeff';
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
        // only the end decides: a bounded tail keeps the check cheap on long lines
        String head = trimmed.substring(Math.max(0, trimmed.length() - 25), trimmed.length() - 1);
        if (ORDINAL_END.matcher(head).find()) {
            return true; // "1." "am 3." "3.1." an ordinal or a section number, not "seit 2024." or "bei 800."
        }
        if (NUMBER_UNIT_END.matcher(head).find()) {
            return false; // "maximal 800 W." ends a sentence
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
