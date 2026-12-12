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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * First-level cards of a concept that hold what the mission leaves out of the book, not a theme to research: a
 * model writing the concept sometimes files the mission's exclusions under a card of their own ("Ausschlüsse",
 * "Nicht Teil des Buchs", "Out of scope"; round 6T). The search plan gives such a card no base query, no coverage
 * demand and no primary-source cycle ({@link ConceptPlanNodes}); its direct sub-cards are the excluded things and go
 * to the blacklist at submit.
 *
 * <p>The concept has no kind for a card, and a card the blacklist names is left out already by its name, so the
 * words decide, for no subject. A first-level card is one when all three hold:
 * <ol>
 * <li>its title holds an exclusion word as a whole word ({@code Ausschluss}, {@code Ausschlüsse}, {@code
 * ausgeschlossen}, {@code ausgenommen}, {@code außerhalb}, {@code nicht Teil}, {@code nicht behandelt}, {@code kein
 * Thema}, {@code exclusion}, {@code excluded}, {@code out of scope}, {@code not covered}, ...) and every other word
 * speaks about the book, numbers it or links words ({@code des Buchs}, {@code Themen}, {@code Kapitel 6}); a part
 * after a colon, a bracket or a dash names the excluded things and is not read, unless the part before it says
 * nothing ({@code Hinweis: Ausschlüsse});</li>
 * <li>the mission says that something is not part of the book: a negation beside a word about scope ({@code gehören
 * nicht zum Buch}, {@code kein Thema}, {@code not covered}) or an exclusion word ({@code ausgeschlossen}, {@code out
 * of scope}); a model files exclusions under a card only when the mission has some;</li>
 * <li>the mission does not use the card's exclusion noun as a subject ({@code Leistungen, Ausschlüsse,
 * Kündigung}), unless as a heading with a colon ({@code Ausschlüsse: ...}).</li>
 * </ol>
 * So {@code Haftungsausschluss}, {@code Ausschlüsse der Hausratversicherung}, {@code ausschließlich Mieter} or the
 * {@code Ausschlüsse} of an insurance guide stay themes, and a card deeper in the concept is always a theme.
 */
public final class ExclusionCards {

    /** Exclusion words that mark a title on their own, lower case. */
    private static final Set<String> MARKS = new HashSet<String>(Arrays.asList(
            "ausschluss", "ausschluß", "ausschlüsse", "ausschluesse", "ausschlüssen", "ausschluessen",
            "ausgeschlossen", "ausgeschlossene", "ausgeschlossenen", "ausgeschlossener", "ausgeschlossenes",
            "ausgenommen", "ausgenommene", "ausgenommenen", "ausgenommener", "ausgenommenes",
            "ausgeklammert", "ausgeklammerte", "ausgeklammerten", "außerhalb", "ausserhalb",
            "exclusion", "exclusions", "excluded", "exclude", "beyond"));

    /** The exclusion nouns: a mission that uses one as a word speaks of it as a subject (rule 3). */
    private static final Set<String> NOUNS = new HashSet<String>(Arrays.asList(
            "ausschluss", "ausschluß", "ausschlüsse", "ausschluesse", "ausschlüssen", "ausschluessen",
            "exclusion", "exclusions"));

    /** A negation that marks a title together with one of {@link #NEGATED}: "nicht Teil", "not covered". */
    private static final Set<String> NEGATIONS = new HashSet<String>(Arrays.asList(
            "nicht", "kein", "keine", "keinen", "not", "no", "non"));

    private static final Set<String> NEGATED = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "behandelt", "behandelte", "behandelten", "abgedeckt", "abgedeckte",
            "abgedeckten", "enthalten", "enthaltene", "enthaltenen", "berücksichtigt", "berücksichtigte",
            "berücksichtigten", "betrachtet", "betrachtete", "betrachteten", "inbegriffen", "thema", "gegenstand",
            "part", "covered", "cover", "covers", "included", "addressed", "discussed", "treated", "goals"));

    /** Words that may stand beside the exclusion word: the book, its parts, numbering, linking words. */
    private static final Set<String> FILLER = new HashSet<String>(Arrays.asList(
            // German
            "der", "die", "das", "des", "dem", "den", "ein", "eine", "einer", "eines", "und", "oder", "im", "in",
            "vom", "von", "zum", "zur", "aus", "dieses", "diesem", "dieser", "diese", "was", "ist", "sind",
            "wird", "werden", "bleibt", "bleiben", "hier", "bewusst", "explizit", "explizite", "ausdrücklich",
            "buch", "buchs", "buches", "buchumfang", "buchumfangs", "ratgeber", "ratgebers", "leitfaden",
            "leitfadens", "werk", "werks", "thema", "themen", "themenbereich", "themenbereiche", "bereich",
            "bereiche", "inhalt", "inhalte", "umfang", "umfangs", "rahmen", "rahmens", "fokus", "aspekt",
            "aspekte", "abgrenzung", "abgrenzungen", "grenzen", "hinweis", "hinweise", "betrachtung", "recherche",
            "kapitel", "abschnitt", "punkt", "punkte",
            // English
            "the", "of", "this", "these", "and", "or", "from", "in", "to", "a", "an", "is", "are", "what",
            "does", "do", "will", "here", "book", "guide", "topic", "topics", "scope", "content", "contents",
            "area", "areas", "limits", "limitations", "boundaries", "boundary", "note", "notes", "explicit",
            "explicitly", "research", "chapter", "section", "aspects", "focus"));

    /** Words that make a negation in the mission speak about what the book holds (rule 2). */
    private static final Set<String> SCOPE_WORDS = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "zum", "thema", "themen", "gegenstand", "behandelt", "behandeln", "abgedeckt",
            "enthalten", "berücksichtigt", "betrachtet", "eingegangen", "gehören", "gehört", "gehoeren",
            "gehoert", "umfasst", "part", "scope", "covered", "cover", "covers", "included", "include",
            "includes", "addressed", "address", "discussed", "discuss", "treated"));

    /** Words that state an exclusion in the mission on their own (rule 2). */
    private static final Set<String> MISSION_MARKS = new HashSet<String>(Arrays.asList(
            "ausgeschlossen", "ausgenommen", "ausgeklammert", "exclude", "excluded", "excluding", "except"));

    private static final int SCOPE_WINDOW = 3;

    private ExclusionCards() {
    }

    /** What a concept's exclusion cards hold; immutable. */
    public static final class Found {
        private final List<String> cards;
        private final List<String> terms;
        private final List<String> skipped;

        Found(List<String> cards, List<String> terms, List<String> skipped) {
            this.cards = Collections.unmodifiableList(cards);
            this.terms = Collections.unmodifiableList(terms);
            this.skipped = Collections.unmodifiableList(skipped);
        }

        /** The titles of the exclusion cards, in concept order, each once. */
        public List<String> getCards() {
            return cards;
        }

        /**
         * Their direct sub-cards, the excluded things, each once whatever its case; never one that names a card
         * elsewhere in the concept ({@link #getSkipped}).
         */
        public List<String> getTerms() {
            return terms;
        }

        /** Sub-cards left out of {@link #getTerms} because a card elsewhere in the concept has the same name. */
        public List<String> getSkipped() {
            return skipped;
        }
    }

    /** The exclusion cards of a concept document and their terms (see the class comment). */
    public static Found of(String document, String mission) {
        List<String> cards = new ArrayList<String>();
        List<String> children = new ArrayList<String>();
        Set<String> elsewhere = new HashSet<String>();
        Set<String> seenCards = new HashSet<String>();
        boolean cue = missionExcludes(mission);
        for (JsonElement element : concept(document)) {
            if (element.isJsonPrimitive()) {
                String label = element.getAsString().trim();
                if (!label.isEmpty()) {
                    if (cue && isExclusionCard(label, mission)) {
                        if (seenCards.add(label.toLowerCase(Locale.ROOT))) {
                            cards.add(label);
                        }
                    } else {
                        elsewhere.add(label.toLowerCase(Locale.ROOT));
                    }
                }
            } else if (element.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                    String label = entry.getKey().trim();
                    if (label.isEmpty() || !entry.getValue().isJsonArray()) {
                        continue;
                    }
                    if (cue && isExclusionCard(label, mission)) {
                        if (seenCards.add(label.toLowerCase(Locale.ROOT))) {
                            cards.add(label);
                        }
                        for (JsonElement child : entry.getValue().getAsJsonArray()) {
                            children.addAll(labelsOf(child));
                        }
                    } else {
                        elsewhere.add(label.toLowerCase(Locale.ROOT));
                        collectAll(entry.getValue().getAsJsonArray(), elsewhere);
                    }
                }
            }
        }
        List<String> terms = new ArrayList<String>();
        List<String> skipped = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (String child : children) {
            String key = child.toLowerCase(Locale.ROOT);
            if (!seen.add(key)) {
                continue;
            }
            if (elsewhere.contains(key)) {
                skipped.add(child);
            } else {
                terms.add(child);
            }
        }
        return new Found(cards, terms, skipped);
    }

    /** Whether a first-level card is an exclusion card for this mission (all three rules of the class comment). */
    public static boolean isExclusionCard(String label, String mission) {
        return isExclusionTitle(label) && missionExcludes(mission) && !missionUsesNounOf(label, mission);
    }

    /** Rule 1: whether a card's title marks it as the mission's exclusions by its words alone. */
    public static boolean isExclusionTitle(String label) {
        String title = label == null ? "" : label.trim();
        int cut = cut(title);
        if (cut < 0) {
            return marks(words(title)) == Boolean.TRUE;
        }
        Boolean head = marks(words(title.substring(0, cut)));
        if (head != null) {
            return head; // the part before the cut decides; what follows names the excluded things
        }
        return marks(words(title.substring(cut + 1))) == Boolean.TRUE; // "Hinweis: Ausschlüsse"
    }

    /**
     * Rule 2: whether the mission says that something is not part of the book: a negation with a word about what
     * the book holds within {@value #SCOPE_WINDOW} words, an exclusion word, or "out of scope" / "beyond the scope".
     */
    public static boolean missionExcludes(String mission) {
        List<String> words = words(mission == null ? "" : mission);
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (MISSION_MARKS.contains(word)) {
                return true;
            }
            if ("scope".equals(word) && (i >= 1 && "beyond".equals(words.get(i - 1))
                    || i >= 2 && ("out".equals(words.get(i - 2)) || "beyond".equals(words.get(i - 2)))
                    && ("of".equals(words.get(i - 1)) || "the".equals(words.get(i - 1))))) {
                return true;
            }
            boolean notOnly = i + 1 < words.size() && ("nur".equals(words.get(i + 1)) || "only".equals(words.get(i + 1)));
            if (NEGATIONS.contains(word) && !notOnly) {
                for (int j = Math.max(0, i - SCOPE_WINDOW); j <= Math.min(words.size() - 1, i + SCOPE_WINDOW); j++) {
                    if (j != i && SCOPE_WORDS.contains(words.get(j))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Rule 3: whether the mission uses the title's exclusion noun as a word, not as a heading with a colon. */
    static boolean missionUsesNounOf(String label, String mission) {
        String text = (mission == null ? "" : mission).toLowerCase(Locale.ROOT);
        for (String word : words(label == null ? "" : label)) {
            if (!NOUNS.contains(word)) {
                continue;
            }
            int from = 0;
            while (true) {
                int at = text.indexOf(word, from);
                if (at < 0) {
                    break;
                }
                int end = at + word.length();
                boolean whole = (at == 0 || !Character.isLetterOrDigit(text.charAt(at - 1)))
                        && (end == text.length() || !Character.isLetterOrDigit(text.charAt(end)));
                if (whole && !(end < text.length() && text.charAt(end) == ':')) {
                    return true;
                }
                from = end;
            }
        }
        return false;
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
     * @param cards  the titles of the exclusion cards ({@link Found#getCards})
     * @param listed their sub-cards that are on the blacklist now
     */
    public static String submitLine(boolean german, List<String> cards, List<String> listed) {
        if (cards == null || cards.isEmpty()) {
            return null;
        }
        boolean one = cards.size() == 1;
        StringBuilder line = new StringBuilder();
        if (german) {
            line.append("Der Suchplan behandelt ").append(one ? "die Karte " : "die Karten ")
                    .append(quoted(cards, "„", "“"))
                    .append(" als das, was die Mission ausschließt, nicht als Thema: keine Suche, keine Abdeckungsprüfung, ")
                    .append("keine Primärquelle.");
            if (listed != null && !listed.isEmpty()) {
                line.append(" Ihre Unterkarten stehen auf der Sperrliste: ")
                        .append(join(listed)).append('.');
            }
        } else {
            line.append("The search plan treats the card").append(one ? " " : "s ").append(quoted(cards, "\"", "\""))
                    .append(" as what the mission excludes, not as a theme: no search, no coverage check, ")
                    .append("no primary source.");
            if (listed != null && !listed.isEmpty()) {
                line.append(one ? " Its" : " Their").append(" sub-cards are on the blacklist: ").append(join(listed))
                        .append('.');
            }
        }
        return line.toString();
    }

    /**
     * Whether the words mark an exclusion title: {@code TRUE} when an exclusion word stands among words that only
     * speak about the book, {@code FALSE} when a word speaks of a subject, {@code null} when there are only such
     * book words or none.
     */
    private static Boolean marks(List<String> words) {
        boolean marked = false;
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (MARKS.contains(word)) {
                marked = true;
            } else if (NEGATIONS.contains(word)) {
                int next = i + 1;
                while (next < words.size() && FILLER.contains(words.get(next))
                        && !NEGATED.contains(words.get(next))) {
                    next++;
                }
                if (next == i + 1 && next == words.size()
                        || next < words.size() && !NEGATED.contains(words.get(next))) {
                    return Boolean.FALSE; // "nicht genehmigte Anlagen", a bare "Nicht"
                }
                marked = true; // "nicht Teil", "nicht im Buch", "not covered here"
                i = next;
            } else if ("out".equals(word) && i + 2 < words.size() && "of".equals(words.get(i + 1))
                    && "scope".equals(words.get(i + 2))) {
                marked = true;
                i += 2;
            } else if (!FILLER.contains(word) && !isNumber(word)) {
                return Boolean.FALSE;
            }
        }
        return marked ? Boolean.TRUE : null;
    }

    /** Where a title's head ends: a colon, an opening bracket, or a dash between spaces; -1 when none. */
    private static int cut(String title) {
        int best = -1;
        for (String mark : new String[]{":", "(", " – ", " — ", " - "}) {
            int at = title.indexOf(mark);
            if (at > 0 && (best < 0 || at < best)) {
                best = at;
            }
        }
        return best;
    }

    private static boolean isNumber(String word) {
        for (int i = 0; i < word.length(); i++) {
            if (!Character.isDigit(word.charAt(i))) {
                return false;
            }
        }
        return !word.isEmpty();
    }

    /** The labels of a sub-card element: a plain item or the keys of an object of cards. */
    private static List<String> labelsOf(JsonElement element) {
        List<String> labels = new ArrayList<String>();
        if (element.isJsonPrimitive()) {
            String label = element.getAsString().trim();
            if (!label.isEmpty()) {
                labels.add(label);
            }
        } else if (element.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                String label = entry.getKey().trim();
                if (!label.isEmpty() && entry.getValue().isJsonArray()) {
                    labels.add(label);
                }
            }
        }
        return labels;
    }

    private static void collectAll(JsonArray level, Set<String> names) {
        for (JsonElement element : level) {
            if (element.isJsonPrimitive()) {
                String label = element.getAsString().trim();
                if (!label.isEmpty()) {
                    names.add(label.toLowerCase(Locale.ROOT));
                }
            } else if (element.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                    if (entry.getValue().isJsonArray()) {
                        names.add(entry.getKey().trim().toLowerCase(Locale.ROOT));
                        collectAll(entry.getValue().getAsJsonArray(), names);
                    }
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

    /** The lower-case words of a text: runs of letters and digits. */
    static List<String> words(String text) {
        List<String> words = new ArrayList<String>();
        StringBuilder word = new StringBuilder();
        String lower = text.toLowerCase(Locale.ROOT);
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
        return words;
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
