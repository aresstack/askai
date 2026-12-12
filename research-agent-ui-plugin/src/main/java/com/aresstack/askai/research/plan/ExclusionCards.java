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
 * words decide, for no subject. A first-level card is one when all four hold:
 * <ol>
 * <li>its title holds an exclusion word as a whole word ({@code Ausschluss}, {@code Ausschlüsse}, {@code
 * ausgeschlossen}, {@code ausgenommen}, {@code außerhalb}, {@code nicht Teil}, {@code nicht behandelt}, {@code kein
 * Thema}, {@code nicht im Buch}, {@code exclusion}, {@code excluded}, {@code out of scope}, {@code not covered}, ...)
 * and every other word speaks about the book, numbers it or links words ({@code des Buchs}, {@code Themen}, {@code
 * Kapitel 6}, {@code VI.}); a part after a colon, a bracket, a dash or a slash names the excluded things and is not
 * read, unless the part before it says nothing ({@code Kapitel 6: Ausschlüsse (Steuerrecht)});</li>
 * <li>the mission says that something is not part of the book: a sentence with a negation ({@code nicht}, {@code
 * kein}, {@code not}, {@code no}; not {@code nicht nur}, {@code nicht zu technisch}, {@code not only}) or an
 * exclusion word ({@code ohne}, {@code außer}, {@code außen vor}, {@code ausgeschlossen}, {@code without}, {@code
 * except}, {@code out of scope}) or an exclusion noun heading a list ({@code Ausschlüsse: ...}); a model files
 * exclusions under a card only when the mission has some;</li>
 * <li>the mission does not use the card's exclusion noun as a subject, alone or at the end of a word ({@code
 * Leistungen, Ausschlüsse, Kündigung}, {@code Leistungsausschlüsse}), unless alone as a heading with a colon or a
 * dash ({@code Ausschlüsse: ...});</li>
 * <li>no sub-card is named in a sentence of the mission that excludes nothing: the things a mission leaves out
 * stand in the sentences that leave them out, a theme's sub-cards in those that set the book's subject.</li>
 * </ol>
 * So {@code Haftungsausschluss}, {@code Ausschlüsse der Hausratversicherung}, {@code ausschließlich Mieter} or the
 * {@code Ausschlüsse} of an insurance guide stay themes, and a card deeper in the concept is always a theme. A
 * sub-card that a theme card elsewhere names, whole or as part of its title, is no term: the blacklist would cut it
 * out of that theme's searches.
 */
public final class ExclusionCards {

    /** Exclusion words that mark a title on their own, lower case. */
    private static final Set<String> MARKS = new HashSet<String>(Arrays.asList(
            "ausschluss", "ausschluß", "ausschlüsse", "ausschluesse", "ausschlüssen", "ausschluessen",
            "ausgeschlossen", "ausgeschlossene", "ausgeschlossenen", "ausgeschlossener", "ausgeschlossenes",
            "ausgenommen", "ausgenommene", "ausgenommenen", "ausgenommener", "ausgenommenes",
            "ausgeklammert", "ausgeklammerte", "ausgeklammerten", "außerhalb", "ausserhalb",
            "exclusion", "exclusions", "excluded", "exclude", "beyond"));

    /** The exclusion nouns: a mission that uses one as a word or a word's end speaks of it as a subject (rule 3). */
    private static final List<String> NOUNS = Arrays.asList(
            "ausschluss", "ausschluß", "ausschlüsse", "ausschluesse", "ausschlüssen", "ausschluessen",
            "exclusion", "exclusions");

    /** A negation that marks a title together with one of {@link #NEGATED}: "nicht Teil", "not covered". */
    private static final Set<String> NEGATIONS = new HashSet<String>(Arrays.asList(
            "nicht", "kein", "keine", "keinen", "not", "no", "non"));

    private static final Set<String> NEGATED = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "behandelt", "behandelte", "behandelten", "abgedeckt", "abgedeckte",
            "abgedeckten", "abdeckt", "abdecken", "enthalten", "enthaltene", "enthaltenen", "berücksichtigt",
            "berücksichtigte", "berücksichtigten", "betrachtet", "betrachtete", "betrachteten", "inbegriffen", "thema",
            "gegenstand", "gehört", "gehören", "gehoert", "gehoeren", "ziel", "ziele", "part", "covered", "cover",
            "covers", "included", "addressed", "discussed", "treated", "goals"));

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
            "kapitel", "abschnitt", "punkt", "punkte", "teil", "anhang",
            // English
            "the", "of", "this", "these", "and", "or", "from", "in", "to", "a", "an", "is", "are", "what",
            "does", "do", "will", "here", "book", "guide", "topic", "topics", "scope", "content", "contents",
            "area", "areas", "limits", "limitations", "boundaries", "boundary", "note", "notes", "explicit",
            "explicitly", "research", "chapter", "section", "aspects", "focus", "part", "appendix"));

    /**
     * Words that name the book or its bounds: a negation followed only by linking words counts in a title only
     * with one of them ({@code Nicht im Buch}, but not {@code Nicht hier} or {@code Keine Hinweise}).
     */
    private static final Set<String> BOOK_WORDS = new HashSet<String>(Arrays.asList(
            "buch", "buchs", "buches", "buchumfang", "buchumfangs", "ratgeber", "ratgebers", "leitfaden",
            "leitfadens", "werk", "werks", "umfang", "umfangs", "rahmen", "rahmens", "fokus", "book", "guide",
            "scope", "focus"));

    /** Roman numerals that number a title ({@code VI. Ausschlüsse}). */
    private static final Set<String> ROMAN = new HashSet<String>(Arrays.asList(
            "i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii"));

    /** Negations in the mission (rule 2). */
    private static final Set<String> MISSION_NEGATIONS = new HashSet<String>(Arrays.asList(
            "nicht", "kein", "keine", "keinen", "keiner", "keines", "keinem", "not", "no"));

    /** Words that state an exclusion in the mission on their own (rule 2). */
    private static final Set<String> MISSION_MARKS = new HashSet<String>(Arrays.asList(
            "ausgeschlossen", "ausgenommen", "ausgeklammert", "außer", "ausser", "ohne", "exclude", "excludes",
            "excluded", "excluding", "except", "without"));

    /** Words after a negation that make it speak of degree or manner, not of what is left out (rule 2). */
    private static final Set<String> NOT_LEAVING_OUT = new HashSet<String>(Arrays.asList(
            "nur", "bloß", "bloss", "allein", "lediglich", "einfach", "zu", "so", "sehr", "ganz", "immer", "mehr",
            "weniger", "länger", "laenger", "unbedingt", "notwendigerweise", "only", "just", "merely", "simply",
            "too", "very", "always", "more", "less", "longer", "necessarily"));

    /** After "nicht zu" an article makes the negation one of belonging: "gehört nicht zu den Themen". */
    private static final Set<String> ARTICLES = new HashSet<String>(Arrays.asList(
            "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer", "eines"));

    /** Words that make a negation at a sentence's end speak about what the book holds (rule 2). */
    private static final Set<String> SCOPE_WORDS = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "thema", "themen", "gegenstand", "behandelt", "behandeln", "abgedeckt",
            "enthalten", "berücksichtigt", "betrachtet", "eingegangen", "gehören", "gehört", "gehoeren",
            "gehoert", "umfasst", "part", "scope", "covered", "cover", "covers", "included", "include",
            "includes", "addressed", "address", "discussed", "discuss", "treated"));

    private static final int SCOPE_WINDOW = 3;

    /** Shortest word of a sub-card that is looked for in the mission, and the length of its stem (rule 4). */
    private static final int CHILD_WORD = 4;
    private static final int CHILD_STEM = 6;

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
         * Their direct sub-cards, the excluded things, each once whatever its case; never one that a card elsewhere
         * in the concept names, whole or as part of its title ({@link #getSkipped}).
         */
        public List<String> getTerms() {
            return terms;
        }

        /** Sub-cards left out of {@link #getTerms} because a card elsewhere in the concept names them. */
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
        List<String> sentences = sentences(mission);
        boolean cue = anyExcludes(sentences);
        for (JsonElement element : concept(document)) {
            if (element.isJsonPrimitive()) {
                String label = element.getAsString().trim();
                if (!label.isEmpty()) {
                    if (cue && isExclusionCard(label, Collections.<String>emptyList(), mission, sentences)) {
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
                    List<String> own = new ArrayList<String>();
                    for (JsonElement child : entry.getValue().getAsJsonArray()) {
                        own.addAll(labelsOf(child));
                    }
                    if (cue && isExclusionCard(label, own, mission, sentences)) {
                        if (seenCards.add(label.toLowerCase(Locale.ROOT))) {
                            cards.add(label);
                        }
                        children.addAll(own);
                    } else {
                        elsewhere.add(label.toLowerCase(Locale.ROOT));
                        collectAll(entry.getValue().getAsJsonArray(), elsewhere);
                    }
                }
            }
        }
        List<List<String>> elsewhereWords = new ArrayList<List<String>>();
        for (String name : elsewhere) {
            elsewhereWords.add(words(name));
        }
        List<String> terms = new ArrayList<String>();
        List<String> skipped = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (String child : children) {
            String key = child.toLowerCase(Locale.ROOT);
            List<String> childWords = words(child);
            if (childWords.isEmpty() || !seen.add(key)) {
                continue;
            }
            if (elsewhere.contains(key) || namedInside(childWords, elsewhereWords)) {
                skipped.add(child);
            } else {
                terms.add(child);
            }
        }
        return new Found(cards, terms, skipped);
    }

    /** Whether a first-level card without sub-cards is an exclusion card for this mission (class comment). */
    public static boolean isExclusionCard(String label, String mission) {
        return isExclusionCard(label, Collections.<String>emptyList(), mission);
    }

    /** Whether a first-level card with these direct sub-cards is an exclusion card for this mission. */
    public static boolean isExclusionCard(String label, List<String> subCards, String mission) {
        return isExclusionCard(label, subCards, mission, sentences(mission));
    }

    private static boolean isExclusionCard(String label, List<String> subCards, String mission,
                                           List<String> sentences) {
        return isExclusionTitle(label) && anyExcludes(sentences) && !missionUsesNounOf(label, mission)
                && !aSubCardIsMissionSubject(subCards, sentences);
    }

    /** Rule 1: whether a card's title marks it as the mission's exclusions by its words alone. */
    public static boolean isExclusionTitle(String label) {
        String title = label == null ? "" : label.trim();
        int[] cut = cut(title);
        if (cut == null) {
            return marks(words(title)) == Boolean.TRUE;
        }
        Boolean head = marks(words(title.substring(0, cut[0])));
        if (head != null) {
            return head; // the part before the cut decides; what follows names the excluded things
        }
        return isExclusionTitle(title.substring(cut[0] + cut[1])); // "Kapitel 6: Ausschlüsse (Steuerrecht)"
    }

    /** Rule 2: whether a sentence of the mission says that something is not part of the book. */
    public static boolean missionExcludes(String mission) {
        return anyExcludes(sentences(mission));
    }

    private static boolean anyExcludes(List<String> sentences) {
        for (String sentence : sentences) {
            if (excludes(sentence)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether a sentence leaves something out: an exclusion word, "außen vor", "out of scope" / "beyond (the)
     * scope", an exclusion noun heading a list ("Ausschlüsse: ..."), or a negation not followed by a word of degree
     * ("nicht nur", "nicht zu technisch", "not only"); a negation at the sentence's end counts with a word about
     * what the book holds within {@value #SCOPE_WINDOW} words ("Inselanlagen behandelt das Buch nicht", not "was sie
     * zahlt und was nicht").
     */
    private static boolean excludes(String sentence) {
        if (nounHeadsAList(sentence.toLowerCase(Locale.ROOT))) {
            return true;
        }
        List<String> words = words(sentence);
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            String next = i + 1 < words.size() ? words.get(i + 1) : null;
            if (MISSION_MARKS.contains(word)) {
                return true;
            }
            if (("außen".equals(word) || "aussen".equals(word)) && "vor".equals(next)) {
                return true;
            }
            if ("scope".equals(word) && (i >= 1 && "beyond".equals(words.get(i - 1))
                    || i >= 2 && ("out".equals(words.get(i - 2)) || "beyond".equals(words.get(i - 2)))
                    && ("of".equals(words.get(i - 1)) || "the".equals(words.get(i - 1))))) {
                return true;
            }
            if (!MISSION_NEGATIONS.contains(word)) {
                continue;
            }
            if (next != null) {
                boolean belonging = "zu".equals(next) && i + 2 < words.size() && ARTICLES.contains(words.get(i + 2));
                if (belonging || !NOT_LEAVING_OUT.contains(next)) {
                    return true;
                }
                continue;
            }
            for (int j = Math.max(0, i - SCOPE_WINDOW); j < i; j++) {
                if (SCOPE_WORDS.contains(words.get(j))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Rule 3: whether the mission uses the title's exclusion noun as a subject: a word that is the noun or ends
     * with it ({@code Leistungsausschlüsse}), unless the noun alone heads a list with a colon or a dash.
     */
    static boolean missionUsesNounOf(String label, String mission) {
        boolean titleHasNoun = false;
        for (String word : words(label == null ? "" : label)) {
            titleHasNoun |= NOUNS.contains(word);
        }
        if (!titleHasNoun) {
            return false;
        }
        String text = (mission == null ? "" : mission).toLowerCase(Locale.ROOT);
        int i = 0;
        while (i < text.length()) {
            if (!Character.isLetterOrDigit(text.charAt(i))) {
                i++;
                continue;
            }
            int start = i;
            while (i < text.length() && Character.isLetterOrDigit(text.charAt(i))) {
                i++;
            }
            String word = text.substring(start, i);
            if (NOUNS.contains(word)) {
                if (!headsAList(text, i)) {
                    return true;
                }
            } else {
                for (String noun : NOUNS) {
                    if (word.endsWith(noun)) {
                        return true; // "Leistungsausschlüsse", "Haftungsausschluss"
                    }
                }
            }
        }
        return false;
    }

    /** Whether an exclusion noun alone heads a list in a lower-case text: "Ausschlüsse: ...", "Exclusions - ...". */
    private static boolean nounHeadsAList(String text) {
        int i = 0;
        while (i < text.length()) {
            if (!Character.isLetterOrDigit(text.charAt(i))) {
                i++;
                continue;
            }
            int start = i;
            while (i < text.length() && Character.isLetterOrDigit(text.charAt(i))) {
                i++;
            }
            if (NOUNS.contains(text.substring(start, i)) && headsAList(text, i)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a colon or a dash follows a word ending at {@code end}, spaces between allowed. */
    private static boolean headsAList(String text, int end) {
        int at = end;
        while (at < text.length() && text.charAt(at) == ' ') {
            at++;
        }
        if (at >= text.length()) {
            return false;
        }
        char c = text.charAt(at);
        if (c == ':' || c == '–' || c == '—') {
            return true;
        }
        return c == '-' && (at + 1 >= text.length() || Character.isWhitespace(text.charAt(at + 1)));
    }

    /**
     * Rule 4: whether a sub-card is named in a sentence of the mission that leaves nothing out: each of its words of
     * {@value #CHILD_WORD} letters or more that is no linking word begins a word of that sentence (its first
     * {@value #CHILD_STEM} letters).
     */
    private static boolean aSubCardIsMissionSubject(List<String> subCards, List<String> sentences) {
        for (String subCard : subCards) {
            List<String> stems = new ArrayList<String>();
            for (String word : words(subCard)) {
                if (word.length() >= CHILD_WORD && !FILLER.contains(word) && !MARKS.contains(word)
                        && !NEGATIONS.contains(word) && !isNumber(word)) {
                    stems.add(word.substring(0, Math.min(CHILD_STEM, word.length())));
                }
            }
            if (stems.isEmpty()) {
                continue;
            }
            for (String sentence : sentences) {
                if (!excludes(sentence) && allBegin(stems, words(sentence))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean allBegin(List<String> stems, List<String> sentence) {
        for (String stem : stems) {
            boolean found = false;
            for (String word : sentence) {
                if (word.startsWith(stem)) {
                    found = true;
                    break;
                }
            }
            if (!found) {
                return false;
            }
        }
        return true;
    }

    /** Whether the words of a term stand in a row inside one of the names. */
    private static boolean namedInside(List<String> term, List<List<String>> names) {
        for (List<String> name : names) {
            for (int start = 0; start + term.size() <= name.size(); start++) {
                if (name.subList(start, start + term.size()).equals(term)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** The mission's sentences; a sentence ends at . ! ? ; or a line break. */
    private static List<String> sentences(String mission) {
        List<String> sentences = new ArrayList<String>();
        for (String sentence : (mission == null ? "" : mission).split("[.!?;\\n\\r]+")) {
            if (!words(sentence).isEmpty()) {
                sentences.add(sentence);
            }
        }
        return sentences;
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
                boolean book = false;
                while (next < words.size() && FILLER.contains(words.get(next))
                        && !NEGATED.contains(words.get(next))) {
                    book |= BOOK_WORDS.contains(words.get(next));
                    next++;
                }
                if (next < words.size() && !NEGATED.contains(words.get(next))) {
                    return Boolean.FALSE; // "nicht genehmigte Anlagen"
                }
                if (next == words.size() && !book) {
                    return Boolean.FALSE; // a bare "Nicht", "Nicht hier", "Keine Hinweise"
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

    /**
     * Where a title's head ends and how long the mark is: a colon, an opening bracket, a dash between spaces or
     * a long dash, or a slash between spaces; {@code null} when none.
     */
    private static int[] cut(String title) {
        int[] best = null;
        for (String mark : new String[]{":", "(", "[", " – ", " — ", " - ", "–", "—", " / "}) {
            int at = title.indexOf(mark);
            if (at > 0 && (best == null || at < best[0])) {
                best = new int[]{at, mark.length()};
            }
        }
        return best;
    }

    private static boolean isNumber(String word) {
        if (ROMAN.contains(word)) {
            return true;
        }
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
