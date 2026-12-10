package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The key words of a search query, without any concept: the content words of a mission, a card label or an open
 * question, without stopwords, the words about the book itself and the blacklist terms. The concept nodes of the
 * search plan, a writer's gap search and the follow-up research of the book run (Phase 4, which knows no concept)
 * build their key-word queries here.
 */
public final class SearchKeywords {

    /** How many mission keywords a base query takes at most. */
    static final int MISSION_KEYWORDS = 3;

    private static final Set<String> STOPWORDS = new HashSet<String>(Arrays.asList(
            // English
            "about", "after", "also", "and", "are", "because", "been", "being", "between", "book", "both", "can",
            "does", "each", "for", "from", "have", "how", "into", "its", "more", "most", "other", "over", "should",
            "such", "than", "that", "their", "them", "then", "there", "these", "they", "this", "those", "through",
            "under", "using", "what", "when", "where", "which", "while", "who", "why", "will", "with", "within",
            "would", "your", "readers", "reader", "explain", "explains", "show", "shows", "describe", "describes",
            // German
            "aber", "alle", "allem", "allen", "aller", "alles", "als", "also", "auch", "auf", "aus", "bei", "beim",
            "bis", "buch", "dabei", "damit", "dann", "dass", "dem", "den", "denen", "der", "deren", "des", "die",
            "dies", "diese", "diesem", "diesen", "dieser", "dieses", "doch", "durch", "eine", "einem", "einen",
            "einer", "eines", "für", "gegen", "hat", "haben", "ihre", "ihren", "ist", "jede", "jeder", "kann",
            "können", "leser", "mehr", "mit", "nach", "nicht", "noch", "nur", "oder", "ohne", "sich", "sie", "sind",
            "soll", "sollen", "sowie", "über", "um", "und", "unter", "vom", "von", "vor", "was", "welche", "wenn",
            "werden", "wie", "wird", "zum", "zur", "zwischen", "erklärt", "erklären", "zeigt", "zeigen",
            // words about the book, the task or the test itself, never about its subject (English)
            "write", "writes", "writing", "written", "create", "creates", "creating", "created", "make", "makes",
            "making", "draft", "drafts", "produce", "produces", "chapter", "chapters", "section", "sections",
            "title", "titled", "called", "named", "guide", "handbook", "manual", "textbook", "ebook", "volume",
            "pages", "page", "words", "short", "brief", "long", "concise", "practical", "practice", "oriented",
            "introduction", "overview", "summary", "concept", "outline", "cards", "card", "topic", "topics",
            "please", "now", "then", "first", "next", "goal", "goals", "aim", "aims", "purpose", "target",
            "audience", "test", "tests", "testing", "trial", "sample", "example", "examples", "check", "checks",
            "app", "application", "project", "work", "works", "language", "german", "english", "version",
            // the same in German
            "schreibe", "schreiben", "schreibt", "verfasse", "verfassen", "verfasst", "erstelle", "erstellen",
            "erstellt", "erzeuge", "erzeugen", "lege", "legen", "anlegen", "mache", "machen", "arbeite", "arbeiten",
            "kapitel", "abschnitt", "abschnitte", "titel", "genannt", "namens", "buch", "buches", "bücher",
            "handbuch", "leitfaden", "ratgeber", "lehrbuch", "testbuch", "fachbuch", "sachbuch", "band",
            "seiten", "seite", "wörter", "worte", "kurz", "kurzes", "kurze", "kurzer", "knapp", "knappes", "lang",
            "langes", "praxisorientiert", "praxisorientiertes", "praxisorientierte", "praxisnah", "praxisnahes",
            "einführung", "überblick", "übersicht", "zusammenfassung", "konzept", "concept", "gliederung",
            "themenkarten", "themenkarte", "karten", "karte", "thema", "themen", "bitte", "jetzt", "dann",
            "zuerst", "danach", "ziel", "ziele", "zweck", "zielgruppe", "leserschaft", "test", "tests", "prüfung",
            "probe", "beispiel", "beispiele", "app", "anwendung", "projekt", "arbeit", "sprache", "deutsch",
            "deutschsprachig", "deutschsprachiges", "deutschsprachige", "englisch", "englischsprachig",
            "englischsprachiges", "version", "klar", "klares", "klare", "mehrere", "mehreren", "viele", "vielen",
            "einige", "einigen", "folgende", "folgenden", "wir", "uns", "unser", "unsere", "unserem", "unseren",
            "ich", "mein", "meine", "meinem", "meinen", "ein", "einen", "einem", "einer", "eines",
            // how the book should be written — qualities of the text, never its subject (English, German)
            "compact", "complete", "completely", "fully", "sourced", "cited", "referenced", "comprehensive",
            "detailed", "thorough", "thoroughly", "readable", "accessible", "length", "extent",
            "kompakt", "kompaktes", "kompakte", "kompakter", "vollständig", "vollständiges", "vollständige",
            "belegt", "belegtes", "belegte", "belegten", "umfassend", "umfassendes", "umfassende", "ausführlich",
            "ausführliches", "ausführliche", "fundiert", "fundiertes", "fundierte", "verständlich",
            "verständliches", "verständliche", "detailliert", "detailliertes", "detaillierte", "umfang", "deutsches",
            "deutsche"));

    /**
     * A title quoted in the mission („…“, “…”, "…", »…«, ‚…‘, '…'): the book's subject in the author's own words,
     * which the mission's other sentences only frame. A quote counts only at a word boundary, so the apostrophes
     * of "don't" and "doctor's" never open or close a title.
     */
    private static final java.util.regex.Pattern QUOTED_TITLE = java.util.regex.Pattern.compile(
            "(?<![\\p{L}\\p{N}])(?:„([^“”\"]{4,}?)“|“([^“”\"]{4,}?)”|\"([^\"]{4,}?)\"|»([^«»]{4,}?)«"
                    + "|‚([^‘’']{4,}?)‘|'([^']{4,}?)')(?![\\p{L}\\p{N}])");

    private SearchKeywords() {
    }

    /** The deterministic base query of a node; empty when nothing usable is left. */
    public static String baseQuery(String label, String parentLabel, List<String> missionKeywords,
                                   List<String> blacklist) {
        LinkedHashSet<String> words = new LinkedHashSet<String>();
        Set<String> seen = new HashSet<String>();
        addWords(label, words, seen);
        addWords(parentLabel, words, seen);
        int added = 0;
        for (String keyword : missionKeywords) {
            if (added >= MISSION_KEYWORDS) {
                break;
            }
            if (seen.add(keyword.toLowerCase(Locale.ROOT))) {
                words.add(keyword);
                added++;
            }
        }
        String query = removeTerms(join(words), blacklist);
        if (query.length() > ConceptQueryPlan.MAX_QUERY_LENGTH) {
            int cut = query.lastIndexOf(' ', ConceptQueryPlan.MAX_QUERY_LENGTH);
            query = query.substring(0, cut > 0 ? cut : ConceptQueryPlan.MAX_QUERY_LENGTH).trim();
        }
        return query.length() < ConceptQueryPlan.MIN_QUERY_LENGTH ? "" : query;
    }

    /**
     * The content words of the mission, in order, without stopwords and blacklist terms (a content word has four
     * letters or more, or is a short acronym such as "KI" or "IoT"): the words of a quoted title first (the live run of 2026-11-09 queried "kompaktes vollständig belegtes" — the three content words
     * before the title — on every first-level card), then the rest of the mission. The candidate search (component 5)
     * builds its key-word query from a question the same way.
     */
    public static List<String> missionKeywords(String mission, List<String> blacklist) {
        List<String> keywords = new ArrayList<String>();
        if (mission == null) {
            return keywords;
        }
        Set<String> seen = new HashSet<String>();
        String title = quotedTitle(mission);
        if (title != null) {
            addKeywords(removeTerms(title, blacklist), keywords, seen);
        }
        addKeywords(removeTerms(mission, blacklist), keywords, seen);
        return keywords;
    }

    /**
     * The first quoted phrase of the mission with at least two words, or {@code null}: the book's title in the
     * author's words, used by the plan queries and as the prefix of the outline anchors.
     */
    public static String quotedTitle(String mission) {
        java.util.regex.Matcher m = QUOTED_TITLE.matcher(mission);
        while (m.find()) {
            for (int group = 1; group <= m.groupCount(); group++) {
                String phrase = m.group(group);
                if (phrase != null && phrase.trim().split("\\s+").length >= 2) {
                    return phrase.trim();
                }
            }
        }
        return null;
    }

    /**
     * The book's title the mission quotes: its first quoted phrase of at least two words ({@link #quotedTitle}), unless
     * the word before it introduces it as something else, a series, a style, a term, an example or a subtitle ("im
     * Stil der Reihe „Für Dummies“", "Begriffe wie „graues Wasser“", "mit dem Untertitel „…“"); then the next quote
     * stands in. {@code null} when there is none.
     */
    public static String missionTitle(String mission) {
        if (mission == null) {
            return null;
        }
        java.util.regex.Matcher m = QUOTED_TITLE.matcher(mission);
        while (m.find()) {
            String phrase = phrase(m);
            if (phrase != null && !namesSomethingElse(wordBefore(mission, m.start()))) {
                return phrase;
            }
        }
        return null;
    }

    /** The text without its quoted phrases of two words or more, marks and all; one-word quotes stay. */
    public static String withoutQuotedPhrases(String text) {
        if (text == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        java.util.regex.Matcher m = QUOTED_TITLE.matcher(text);
        int from = 0;
        while (m.find()) {
            if (phrase(m) != null) {
                out.append(text, from, m.start()).append(' ');
                from = m.end();
            }
        }
        return out.append(text.substring(from)).toString();
    }

    /** The quoted phrase of a match of {@link #QUOTED_TITLE} when it has two words or more; {@code null} otherwise. */
    private static String phrase(java.util.regex.Matcher m) {
        for (int group = 1; group <= m.groupCount(); group++) {
            String phrase = m.group(group);
            if (phrase != null && phrase.trim().split("\\s+").length >= 2) {
                return phrase.trim();
            }
        }
        return null;
    }

    /** The word that ends right before a position, past spaces, a colon or a dash. */
    private static String wordBefore(String text, int end) {
        int i = end;
        while (i > 0 && (Character.isWhitespace(text.charAt(i - 1)) || ":–—-".indexOf(text.charAt(i - 1)) >= 0)) {
            i--;
        }
        int stop = i;
        while (i > 0 && Character.isLetter(text.charAt(i - 1))) {
            i--;
        }
        return text.substring(i, stop).toLowerCase(Locale.ROOT);
    }

    private static boolean namesSomethingElse(String word) {
        return OTHER_THAN_TITLE.contains(word) || word.endsWith("reihe") || word.endsWith("untertitel")
                || word.endsWith("subtitle") || word.endsWith("reihentitel") || word.endsWith("serientitel")
                || word.startsWith("sogenannt");
    }

    /** Words before a quote that make it something other than the book's title. */
    private static final Set<String> OTHER_THAN_TITLE = new HashSet<String>(Arrays.asList(
            "serie", "series", "stil", "style", "begriff", "begriffe", "term", "terms", "wie", "like", "genannte",
            "genannten", "motto", "slogan", "zitat", "quote", "schlagwort", "schlagworte", "stichwort", "stichworte",
            "keyword", "keywords", "ausdruck", "ausdrücke", "phrase", "redewendung"));

    /**
     * The search query of a writer gap (plan PR 29, live run 4): the gap's content words, without the stopwords and
     * blacklist terms of the plan queries, and up to {@value #MISSION_KEYWORDS} content words of the book's subject
     * (its title, else the mission), as a first-level card's base query takes them. A gap names what a section lacks
     * ("Recht auf informationelle Selbstbestimmung"), not the book it belongs to; the section title did not help
     * either: "Technologien und Herausforderungen" said nothing about wearables on building sites. Empty when the
     * gap itself has no content word ("und die von der"): the subject alone is the book's first search again, no
     * open point.
     *
     * @param gap       the open point
     * @param subject   the book title, or the mission when there is none
     * @param blacklist the blacklist terms to keep out of the query
     */
    public static String gapQuery(String gap, String subject, List<String> blacklist) {
        List<String> words = new ArrayList<String>();
        addKeywords(removeTerms(gap, blacklist), words, new HashSet<String>());
        if (words.isEmpty()) {
            return "";
        }
        return baseQuery(join(words), "", missionKeywords(subject, blacklist), blacklist);
    }

    private static void addKeywords(String cleaned, List<String> keywords, Set<String> seen) {
        for (String raw : cleaned.split("[^\\p{L}\\p{N}\\-]+")) {
            String word = raw.replaceAll("^-+|-+$", "");
            String lower = word.toLowerCase(Locale.ROOT);
            if ((word.length() < 4 && !isAcronym(word)) || STOPWORDS.contains(lower) || !seen.add(lower)) {
                continue;
            }
            keywords.add(word);
        }
    }

    /** "KI", "IoT", "GPS": a short word with two capitals names a thing, unlike "für" or "mit". */
    private static boolean isAcronym(String word) {
        int capitals = 0;
        for (int i = 0; i < word.length(); i++) {
            if (Character.isUpperCase(word.charAt(i))) {
                capitals++;
            }
        }
        return capitals >= 2;
    }

    /** Remove every blacklist term (whole words, case-insensitive) and squeeze the spaces. */
    static String removeTerms(String text, List<String> blacklist) {
        String result = text == null ? "" : text;
        if (blacklist != null) {
            for (String term : blacklist) {
                String t = term == null ? "" : term.trim();
                if (t.isEmpty()) {
                    continue;
                }
                result = result.replaceAll("(?iu)(?<![\\p{L}\\p{N}])" + java.util.regex.Pattern.quote(t)
                        + "(?![\\p{L}\\p{N}])", " ");
            }
        }
        return result.replaceAll("\\s+", " ").trim();
    }

    private static void addWords(String text, LinkedHashSet<String> words, Set<String> seen) {
        if (text == null) {
            return;
        }
        for (String word : text.trim().split("\\s+")) {
            if (!word.isEmpty() && seen.add(word.toLowerCase(Locale.ROOT))) {
                words.add(word);
            }
        }
    }

    private static String join(Iterable<String> words) {
        StringBuilder sb = new StringBuilder();
        for (String word : words) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append(word);
        }
        return sb.toString();
    }
}
