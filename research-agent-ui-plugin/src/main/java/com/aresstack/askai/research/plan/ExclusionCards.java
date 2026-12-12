package com.aresstack.askai.research.plan;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Cards of a concept that hold what the mission leaves out of the book, not a theme to research: a model writing the
 * concept sometimes files the mission's exclusions under a card of their own ("Ausschlüsse", "Nicht Teil des Buchs",
 * "Out of scope"). The search plan gives such a card no base query, no coverage demand and no primary-source cycle
 * ({@link ConceptPlanNodes}); its sub-cards are the excluded things and go to the blacklist at submit.
 *
 * <p>The concept has no kind for a card, so the title decides, by its words alone and for no subject: it holds an
 * exclusion word ({@code Ausschluss}, {@code Ausschlüsse}, {@code ausgeschlossen}, {@code außerhalb}, {@code nicht
 * Teil}, {@code exclusion}, {@code excluded}, {@code out of scope}, {@code not covered}, ...) as a whole word, and
 * every other word of the title is one that speaks about the book or links words ({@code des Buchs}, {@code
 * Themen}, {@code und Abgrenzung}, {@code of this guide}). A part after a colon names the excluded things and is not
 * read ({@code Ausschlüsse: große Dachanlagen}). So {@code Haftungsausschluss}, {@code Ausschlüsse der
 * Hausratversicherung} or {@code ausschließlich Mieter} stay themes: there the word is part of a subject. A card the
 * blacklist names is left out already by its name ({@link ConceptPlanNodes}).
 */
public final class ExclusionCards {

    /** Exclusion words that mark a title on their own, lower case. */
    private static final Set<String> MARKS = new HashSet<String>(Arrays.asList(
            "ausschluss", "ausschluß", "ausschlüsse", "ausschluesse", "ausschlüssen", "ausschluessen",
            "ausgeschlossen", "ausgeschlossene", "ausgeschlossenen", "ausgeschlossener", "ausgeschlossenes",
            "außerhalb", "ausserhalb", "exclusion", "exclusions", "excluded", "exclude", "outside"));

    /** A negation that marks a title together with one of {@link #NEGATED}: "nicht Teil", "not covered". */
    private static final Set<String> NEGATIONS = new HashSet<String>(Arrays.asList(
            "nicht", "kein", "keine", "not", "no"));

    private static final Set<String> NEGATED = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "behandelt", "abgedeckt", "enthalten", "thema", "gegenstand",
            "part", "covered", "included", "addressed"));

    /** Words that may stand beside the exclusion word: the book, its parts, linking words. */
    private static final Set<String> FILLER = new HashSet<String>(Arrays.asList(
            // German
            "der", "die", "das", "des", "dem", "den", "ein", "eine", "einer", "eines", "und", "oder", "im", "in",
            "vom", "von", "zum", "zur", "aus", "dieses", "diesem", "dieser", "diese", "was", "ist", "sind",
            "wird", "werden", "bleibt", "bleiben", "hier", "bewusst", "explizit", "explizite", "ausdrücklich",
            "buch", "buchs", "buches", "ratgeber", "ratgebers", "leitfaden", "leitfadens", "werk", "werks",
            "thema", "themen", "themenbereich", "themenbereiche", "bereich", "bereiche", "inhalt", "inhalte",
            "umfang", "umfangs", "rahmen", "rahmens", "abgrenzung", "abgrenzungen", "grenzen", "hinweis",
            "hinweise", "betrachtung", "recherche",
            // English
            "the", "of", "this", "these", "and", "or", "from", "in", "to", "a", "an", "is", "are", "what",
            "book", "guide", "topic", "topics", "scope", "content", "contents", "area", "areas", "limits",
            "boundaries", "boundary", "note", "notes", "explicit", "explicitly", "research"));

    private ExclusionCards() {
    }

    /** Whether a card's title marks it as the mission's exclusions, not a theme (see the class comment). */
    public static boolean isExclusionCard(String label) {
        String title = label == null ? "" : label.trim();
        int colon = title.indexOf(':');
        if (colon > 0) {
            title = title.substring(0, colon);
        }
        List<String> words = words(title);
        boolean marked = false;
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (MARKS.contains(word)) {
                marked = true;
            } else if (NEGATIONS.contains(word) && i + 1 < words.size() && NEGATED.contains(words.get(i + 1))) {
                marked = true;
                i++;
            } else if ("out".equals(word) && i + 2 < words.size() && "of".equals(words.get(i + 1))
                    && "scope".equals(words.get(i + 2))) {
                marked = true;
                i += 2;
            } else if (!FILLER.contains(word)) {
                return false;
            }
        }
        return marked;
    }

    /** The titles of the exclusion cards of a concept document, any level, in concept order; empty if none. */
    public static List<String> cards(String document) {
        List<String> cards = new ArrayList<String>();
        List<String> terms = new ArrayList<String>();
        walk(concept(document), false, cards, terms);
        return cards;
    }

    /**
     * The sub-cards of every exclusion card of a concept document, all levels, in concept order and each once:
     * the excluded things themselves. The title of an exclusion card is never one of them.
     */
    public static List<String> terms(String document) {
        List<String> cards = new ArrayList<String>();
        List<String> terms = new ArrayList<String>();
        walk(concept(document), false, cards, terms);
        Set<String> seen = new LinkedHashSet<String>();
        List<String> out = new ArrayList<String>();
        for (String term : terms) {
            if (seen.add(term.toLowerCase(Locale.ROOT))) {
                out.add(term);
            }
        }
        return out;
    }

    /** The terms not yet among {@code present} (case does not matter), in order. */
    public static List<String> missing(List<String> terms, Collection<String> present) {
        Set<String> have = new HashSet<String>();
        if (present != null) {
            for (String term : present) {
                if (term != null) {
                    have.add(term.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        List<String> out = new ArrayList<String>();
        for (String term : terms) {
            if (have.add(term.trim().toLowerCase(Locale.ROOT))) {
                out.add(term);
            }
        }
        return out;
    }

    /**
     * The chat line at submit that says once how the plan takes the exclusion cards, or {@code null} when there
     * are none.
     *
     * @param cards  the titles of the exclusion cards ({@link #cards})
     * @param listed their sub-cards that are on the blacklist now
     */
    public static String submitLine(boolean german, List<String> cards, List<String> listed) {
        if (cards == null || cards.isEmpty()) {
            return null;
        }
        boolean one = cards.size() == 1;
        StringBuilder line = new StringBuilder();
        if (german) {
            line.append(one ? "Die Karte " : "Die Karten ").append(quoted(cards, "„", "“"))
                    .append(" nimmt der Suchplan als Ausschlüsse der Mission, nicht als Thema: ")
                    .append("keine Suche, keine Deckung, keine Primärquelle.");
            if (listed != null && !listed.isEmpty()) {
                line.append(" Ihre Unterpunkte stehen in der Sperrliste: ").append(join(listed)).append('.');
            }
        } else {
            line.append("The search plan takes the card").append(one ? " " : "s ").append(quoted(cards, "\"", "\""))
                    .append(" as the mission's exclusions, not as a theme: no search, no coverage, no primary source.");
            if (listed != null && !listed.isEmpty()) {
                line.append(one ? " Its" : " Their").append(" sub-cards are on the blacklist: ").append(join(listed))
                        .append('.');
            }
        }
        return line.toString();
    }

    private static void walk(JsonArray level, boolean inside, List<String> cards, List<String> terms) {
        for (JsonElement element : level) {
            if (element.isJsonPrimitive()) {
                String label = element.getAsString().trim();
                if (label.isEmpty()) {
                    continue;
                }
                if (inside) {
                    terms.add(label);
                } else if (isExclusionCard(label)) {
                    cards.add(label);
                }
            } else if (element.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                    String label = entry.getKey().trim();
                    if (label.isEmpty() || !entry.getValue().isJsonArray()) {
                        continue;
                    }
                    boolean exclusion = !inside && isExclusionCard(label);
                    if (inside) {
                        terms.add(label);
                    } else if (exclusion) {
                        cards.add(label);
                    }
                    walk(entry.getValue().getAsJsonArray(), inside || exclusion, cards, terms);
                }
            }
        }
    }

    private static JsonArray concept(String document) {
        try {
            JsonElement root = JsonParser.parseString(document == null ? "" : document);
            if (root != null && root.isJsonObject()) {
                JsonElement concept = ((JsonObject) root).get("concept");
                if (concept != null && concept.isJsonArray()) {
                    return concept.getAsJsonArray();
                }
            }
        } catch (RuntimeException unreadable) {
            // an unreadable document has no cards
        }
        return new JsonArray();
    }

    /** The lower-case words of a title: runs of letters and digits. */
    static List<String> words(String title) {
        List<String> words = new ArrayList<String>();
        StringBuilder word = new StringBuilder();
        String lower = title.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                word.append(c);
            } else if (word.length() > 0) {
                words.add(word.toString());
                word.setLength(0);
            }
        }
        if (word.length() > 0) {
            words.add(word.toString());
        }
        return words.isEmpty() ? Collections.<String>emptyList() : words;
    }

    private static String quoted(List<String> names, String open, String close) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            out.append(i == 0 ? "" : ", ").append(open).append(names.get(i)).append(close);
        }
        return out.toString();
    }

    private static String join(List<String> names) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            out.append(i == 0 ? "" : ", ").append(names.get(i));
        }
        return out.toString();
    }
}
