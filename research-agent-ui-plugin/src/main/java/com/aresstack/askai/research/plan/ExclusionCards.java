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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * First-level cards of a concept that hold what the mission leaves out of the book, not a theme to research: a
 * model writing the concept sometimes files the mission's exclusions under a card of their own ("Ausschlüsse",
 * "Nicht Teil des Buchs", "Out of scope"; round 6T). The search plan gives such a card no base query, no coverage
 * demand and no primary-source cycle ({@link ConceptPlanNodes}); its direct sub-cards that the mission itself
 * leaves out go to the blacklist at submit.
 *
 * <p>The concept has no kind for a card, so the words decide, for no subject. Dropping a theme costs the book more
 * than researching an exclusion card, and an insurance or warranty guide has a real theme "Ausschlüsse", so a card
 * counts only on what the mission says:
 * <ol>
 * <li>Its title holds an exclusion word as a whole word ({@code Ausschluss}, {@code Ausschlüsse}, {@code
 * ausgeschlossen}, {@code außerhalb}, {@code nicht Teil}, {@code nicht behandelt}, {@code kein Thema}, {@code nicht im
 * Buch}, {@code exclusion}, {@code out of scope}, {@code not covered}, ...) and every other word speaks about the
 * book, numbers it or links words ({@code des Buchs}, {@code Themen}, {@code Kapitel 6}, {@code VI.}); a part after
 * a colon, a bracket, a dash or a slash names the excluded things and is not read, unless the part before it says
 * nothing ({@code Kapitel 6: Ausschlüsse (Steuerrecht)}).</li>
 * <li>The mission does not use the exclusion noun of the title as a subject ({@code Leistungen, Ausschlüsse und
 * Kündigung}, {@code Ausschluss}); a heading of the mission's own exclusions is no such use ({@code Ausschlüsse:
 * ...}). Nor does it ask what is or is not covered in the title's own word ({@code was abgedeckt ist} beside a card
 * {@code Was nicht abgedeckt ist}).</li>
 * <li>No sub-card is named where the mission sets the book's subject: a sub-card named outside every passage that
 * leaves something out keeps the card a theme ({@code Ratgeber zur Hausratversicherung: was sie bei grober
 * Fahrlässigkeit zahlt}).</li>
 * <li>A card with sub-cards counts when the mission leaves out at least half of them by name; a word that only
 * ends in the exclusion noun ({@code Leistungsausschlüsse}) then gives way. A card without sub-cards counts when the
 * mission states what the book leaves out (a scope statement, below) and does not use the exclusion noun at all.</li>
 * </ol>
 *
 * <p>Where the mission leaves something out ({@link Reading}): a scope statement ({@code gehören nicht zum Buch},
 * {@code sind kein Thema}, {@code nicht behandelt}, {@code is not covered}, {@code out of scope}, {@code außen vor},
 * {@code sind ausgeschlossen}) covers its clause and a list of short items before it ({@code A, B und C gehören nicht
 * zum Buch}); an exclusion heading ({@code Ausschlüsse:}, {@code Nicht behandelt werden:}, {@code Out of scope:})
 * covers what follows it, also list lines below it; {@code ohne}, {@code außer}, {@code statt}, {@code without},
 * {@code except} and a negation that opens a clause ({@code nicht für Vermieter}, {@code Kein Steuerrecht}) cover the
 * words after them and a list of short items. A question about what is covered ({@code was nicht abgedeckt ist},
 * {@code what is not covered}) and a negation of degree ({@code nicht nur}, {@code nicht zu technisch}) leave
 * nothing out. A sub-card is named where all its words stand in one clause: numbers and short words as they are,
 * longer words by their start, so endings may differ ({@code große}/{@code großer}) but {@code Kindergeld} is not
 * {@code Kindern}.
 *
 * <p>So the card of round 6T ({@code Ausschlüsse} without sub-cards, mission {@code Große Dachanlagen und
 * Inselanlagen gehören nicht zum Buch}) is no theme, while the {@code Ausschlüsse} of an insurance guide, {@code
 * Haftungsausschluss} and any card deeper in the concept stay themes. Sub-cards the mission does not name where it
 * leaves something out, and sub-cards that a theme card names (whole or as part of its title), go to no blacklist.
 */
public final class ExclusionCards {

    /** Exclusion words that mark a title on their own, lower case. */
    private static final Set<String> MARKS = new HashSet<String>(Arrays.asList(
            "ausschluss", "ausschluß", "ausschlüsse", "ausschluesse", "ausschlüssen", "ausschluessen",
            "ausgeschlossen", "ausgeschlossene", "ausgeschlossenen", "ausgeschlossener", "ausgeschlossenes",
            "ausgenommen", "ausgenommene", "ausgenommenen", "ausgenommener", "ausgenommenes",
            "ausgeklammert", "ausgeklammerte", "ausgeklammerten", "außerhalb", "ausserhalb",
            "exclusion", "exclusions", "excluded", "exclude"));

    /** The exclusion nouns, folded ({@link #fold}): the title's noun that the mission must not use as a subject. */
    private static final Set<String> NOUNS = new HashSet<String>(Arrays.asList(
            "ausschluss", "ausschlusses", "ausschlusse", "ausschlussen", "ausschluesse", "ausschluessen", "exclusion",
            "exclusions"));

    /** What a mission word holds when it uses the exclusion noun, folded: "Leistungsausschlüsse", "Ausschlussklausel". */
    private static final String[] NOUN_STEMS = {"ausschluss", "ausschluess", "exclusion"};

    /** A negation that marks a title together with one of {@link #NEGATED}: "nicht Teil", "not covered". */
    private static final Set<String> NEGATIONS = new HashSet<String>(Arrays.asList(
            "nicht", "kein", "keine", "keinen", "not", "no", "non"));

    private static final Set<String> NEGATED = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "behandelt", "behandelte", "behandelten", "behandeln", "abgedeckt", "abgedeckte",
            "abgedeckten", "abdeckt", "abdecken", "enthalten", "enthaltene", "enthaltenen", "berücksichtigt",
            "berücksichtigte", "berücksichtigten", "betrachtet", "betrachtete", "betrachteten", "inbegriffen", "thema",
            "gegenstand", "gehört", "gehören", "gehoert", "gehoeren", "ziel", "ziele", "part", "covered", "cover",
            "covers", "included", "addressed", "discussed", "treated", "goals"));

    /** Words that may stand beside the exclusion word: the book, its parts, numbering, linking words. */
    private static final Set<String> FILLER = new HashSet<String>(Arrays.asList(
            // German
            "der", "die", "das", "des", "dem", "den", "ein", "eine", "einer", "eines", "und", "oder", "im", "in",
            "ins", "vom", "von", "zum", "zur", "aus", "dieses", "diesem", "dieser", "diese", "was", "ist", "sind",
            "wird", "werden", "bleibt", "bleiben", "steht", "stehen", "wir", "hier", "bewusst", "explizit",
            "explizite", "ausdrücklich", "buch", "buchs", "buches", "buchumfang", "buchumfangs", "ratgeber",
            "ratgebers", "leitfaden", "leitfadens", "werk", "werks", "thema", "themen", "themenbereich",
            "themenbereiche", "bereich", "bereiche", "inhalt", "inhalte", "umfang", "umfangs", "rahmen", "rahmens",
            "fokus", "aspekt", "aspekte", "abgrenzung", "abgrenzungen", "grenzen", "hinweis", "hinweise",
            "betrachtung", "recherche", "kapitel", "abschnitt", "punkt", "punkte", "teil", "anhang",
            // English
            "the", "of", "this", "these", "and", "or", "from", "in", "to", "for", "a", "an", "is", "are", "what",
            "does", "do", "will", "we", "here", "book", "guide", "topic", "topics", "scope", "content", "contents",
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

    /** Negations in the mission. */
    private static final Set<String> MISSION_NEGATIONS = new HashSet<String>(Arrays.asList(
            "nicht", "kein", "keine", "keinen", "keiner", "keines", "keinem", "not", "no", "weder", "neither"));

    /** Words after a negation that make it speak of degree or manner, not of what is left out. */
    private static final Set<String> NOT_LEAVING_OUT = new HashSet<String>(Arrays.asList(
            "nur", "bloß", "bloss", "allein", "lediglich", "einfach", "zu", "so", "sehr", "ganz", "immer", "mehr",
            "weniger", "länger", "laenger", "unbedingt", "notwendigerweise", "only", "just", "merely", "simply",
            "too", "very", "always", "more", "less", "longer", "necessarily"));

    /** After "nicht zu" an article makes the negation one of belonging: "gehört nicht zu den Themen". */
    private static final Set<String> ARTICLES = new HashSet<String>(Arrays.asList(
            "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer", "eines"));

    /** Words that make a negation speak about what the book holds: a scope statement. */
    private static final Set<String> SCOPE_WORDS = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "thema", "themen", "gegenstand", "behandelt", "behandeln", "behandle",
            "abgedeckt", "enthalten", "berücksichtigt", "betrachtet", "eingegangen", "gehören", "gehört",
            "gehoeren", "gehoert", "umfasst", "part", "scope", "covered", "cover", "covers", "included", "include",
            "includes", "addressed", "address", "discussed", "discuss", "treated", "treat"));

    /** The predicative exclusion words of a scope statement: "Große Dachanlagen sind ausgeschlossen". */
    private static final Set<String> PREDICATIVE = new HashSet<String>(Arrays.asList(
            "ausgeschlossen", "ausgenommen", "ausgeklammert"));

    /** Words before "excluded" that make it predicative: "are excluded". */
    private static final Set<String> BE_WORDS = new HashSet<String>(Arrays.asList(
            "is", "are", "was", "were", "be", "been", "being", "remain", "remains", "stay", "stays", "will", "get",
            "gets"));

    /** Words that leave out what follows them in their clause: "ohne Gewerbemiete", "without off-grid systems". */
    private static final Set<String> PREPOSITIONS = new HashSet<String>(Arrays.asList(
            "ohne", "außer", "ausser", "statt", "anstatt", "anstelle", "without", "except", "excluding", "exclude",
            "excludes", "instead"));

    /** Question words: a negation after one asks what is (not) covered, the subject of the book. */
    private static final Set<String> QUESTION_WORDS = new HashSet<String>(Arrays.asList(
            "was", "welche", "welcher", "welches", "welchen", "wann", "ob", "wofür", "wobei", "wovon", "what",
            "which", "when", "whether"));

    /** Words that may open a clause before its negation: "aber nicht für Vermieter". */
    private static final Set<String> OPENERS = new HashSet<String>(Arrays.asList(
            "aber", "und", "oder", "jedoch", "sondern", "auch", "also", "dagegen", "hingegen", "allerdings", "doch",
            "bewusst", "ausdrücklich", "explizit", "but", "and", "or", "however", "yet", "also", "deliberately",
            "explicitly"));

    /** Words that join the last item of a list: "A, B und C". */
    private static final Set<String> COORDINATORS = new HashSet<String>(Arrays.asList(
            "und", "oder", "sowie", "noch", "and", "or", "nor"));

    /** Words that open a new clause, not a list item: "ohne Vorkenntnisse, der erklärt ...". */
    private static final Set<String> CLAUSE_OPENERS = new HashSet<String>(Arrays.asList(
            "der", "die", "das", "dem", "den", "welche", "welcher", "welches", "sondern", "aber", "jedoch", "weil",
            "da", "wenn", "damit", "um", "so", "dann", "denn", "wie", "was", "who", "which", "that", "but",
            "because", "when", "if", "so", "then", "how", "what"));

    /** Words of a sub-card that do not name it: prepositions and linking words. */
    private static final Set<String> LINK_WORDS = new HashSet<String>(Arrays.asList(
            "für", "fuer", "mit", "bei", "über", "ueber", "unter", "nach", "gegen", "auf", "an", "am", "um", "bis",
            "ab", "zu", "vor", "sowie", "plus", "with", "for", "over", "from", "under", "on", "at", "by", "into",
            "about", "as", "per", "vs", "than"));

    /** At most this many words make a list item that a scope statement or "ohne" carries over a comma. */
    private static final int LIST_ITEM = 4;

    private static final int SCOPE_WINDOW = 3;

    /** A sub-card's word of this length or more is found by its start (see {@link #key}). */
    private static final int STEM_FROM = 4;
    private static final int STEM_MIN = 6;
    private static final int STEM_ENDING = 3;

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
         * Their direct sub-cards that the mission names where it leaves something out, each once whatever its case;
         * never one that a card elsewhere in the concept names, whole or as part of its title.
         */
        public List<String> getTerms() {
            return terms;
        }

        /**
         * Their other direct sub-cards: named by a card elsewhere in the concept, or not named where the mission
         * leaves something out; none goes to the blacklist.
         */
        public List<String> getSkipped() {
            return skipped;
        }
    }

    /** The exclusion cards of a concept document and their terms (see the class comment). */
    public static Found of(String document, String mission) {
        Reading reading = Reading.of(mission);
        Map<String, List<String>> candidates = new LinkedHashMap<String, List<String>>();
        Set<String> elsewhere = new HashSet<String>();
        for (JsonElement element : concept(document)) {
            if (element.isJsonPrimitive()) {
                String label = element.getAsString().trim();
                if (!label.isEmpty()) {
                    if (isExclusionTitle(label)) {
                        candidate(candidates, label);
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
                    if (isExclusionTitle(label)) {
                        List<String> own = candidate(candidates, label);
                        for (JsonElement child : entry.getValue().getAsJsonArray()) {
                            own.addAll(labelsOf(child));
                        }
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
        List<String> cards = new ArrayList<String>();
        List<String> terms = new ArrayList<String>();
        List<String> skipped = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (Map.Entry<String, List<String>> card : candidates.entrySet()) {
            List<String> subCards = distinct(card.getValue());
            if (!decide(card.getKey(), subCards, reading, elsewhere, elsewhereWords)) {
                continue;
            }
            cards.add(card.getKey());
            for (String subCard : subCards) {
                if (!seen.add(subCard.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                if (!namedElsewhere(subCard, elsewhere, elsewhereWords) && reading.leavesOut(keys(subCard))) {
                    terms.add(subCard);
                } else {
                    skipped.add(subCard);
                }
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
        return isExclusionTitle(label) && decide(label, distinct(subCards), Reading.of(mission),
                Collections.<String>emptySet(), Collections.<List<String>>emptyList());
    }

    /** Rules 2 to 4 of the class comment for a card whose title is an exclusion title. */
    private static boolean decide(String label, List<String> subCards, Reading reading, Set<String> elsewhere,
                                  List<List<String>> elsewhereWords) {
        int noun = reading.nounUse(label);
        if (noun == NOUN_AS_WORD || reading.asksAboutTitleWord(label)) {
            return false;
        }
        int counted = 0;
        int leftOut = 0;
        for (String subCard : subCards) {
            List<String[]> keys = keys(subCard);
            if (keys.isEmpty()) {
                continue;
            }
            if (reading.namesAsSubject(keys)) {
                return false;
            }
            if (!namedElsewhere(subCard, elsewhere, elsewhereWords)) {
                counted++;
                if (reading.leavesOut(keys)) {
                    leftOut++;
                }
            }
        }
        if (counted == 0) {
            return reading.statesScope && noun == NO_NOUN;
        }
        return leftOut > 0 && 2 * leftOut >= counted;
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

    /** Whether the mission leaves anything out (see the class comment), by a scope statement or otherwise. */
    public static boolean missionExcludes(String mission) {
        return Reading.of(mission).leavesAnythingOut;
    }

    private static final int NO_NOUN = 0;
    private static final int NOUN_IN_WORD = 1;
    private static final int NOUN_AS_WORD = 2;

    /** A clause of the mission: its words, folded, and which of them stand where the mission leaves something out. */
    private static final class Clause {
        final List<String> words;
        final boolean[] out;
        /** An exclusion heading, or a short item whose list the commas leave open: names in it count for nothing. */
        boolean neutral;
        /** Its words that a scope statement, a heading or "ohne" already covers. */
        boolean handled;

        Clause(List<String> words) {
            this.words = words;
            this.out = new boolean[words.size()];
        }

        boolean has(Set<String> set) {
            for (String word : words) {
                if (set.contains(word)) {
                    return true;
                }
            }
            return false;
        }

        boolean listItem() {
            return !words.isEmpty() && words.size() <= LIST_ITEM && !has(BOOK_WORDS)
                    && !CLAUSE_OPENERS.contains(words.get(0));
        }

        void leaveOut(int from) {
            for (int i = from; i < out.length; i++) {
                out[i] = true;
            }
        }
    }

    /** A part of a sentence up to a colon or a dash between spaces, as clauses split at commas and brackets. */
    private static final class Segment {
        final List<Clause> clauses = new ArrayList<Clause>();
        /** Whether a colon or a dash ends it. */
        boolean opensList;
    }

    /** How a mission reads: which words stand where it leaves something out. */
    static final class Reading {
        final List<Clause> clauses = new ArrayList<Clause>();
        /** A scope statement or an exclusion heading with something after it. */
        boolean statesScope;
        boolean leavesAnythingOut;

        static Reading of(String mission) {
            Reading reading = new Reading();
            String text = normalizeMission(mission == null ? "" : mission);
            boolean inList = false;
            boolean takeNextLine = false;
            Clause heading = null;
            for (String raw : text.split("\\r\\n|\\r|\\n")) {
                String line = raw.trim();
                if (line.isEmpty()) {
                    continue;
                }
                Matcher bullet = BULLET.matcher(line);
                boolean isBullet = bullet.lookingAt();
                if (isBullet) {
                    line = line.substring(bullet.end()).trim();
                }
                if (inList && (isBullet || takeNextLine)) {
                    for (List<Segment> sentence : sentences(line)) {
                        for (Segment segment : sentence) {
                            for (Clause clause : segment.clauses) {
                                clause.leaveOut(0);
                                clause.handled = true;
                                reading.clauses.add(clause);
                            }
                        }
                    }
                    if (heading != null) {
                        heading.neutral = true;
                        heading = null;
                        reading.statesScope = true;
                        reading.leavesAnythingOut = true;
                    }
                    takeNextLine = false;
                    continue;
                }
                inList = false;
                takeNextLine = false;
                heading = null;
                List<List<Segment>> sentences = sentences(line);
                for (int s = 0; s < sentences.size(); s++) {
                    List<Segment> sentence = sentences.get(s);
                    boolean last = s == sentences.size() - 1;
                    Clause open = reading.read(sentence);
                    if (open != null && last) {
                        inList = true;
                        heading = open;
                        takeNextLine = sentence.get(sentence.size() - 1).opensList;
                    }
                }
            }
            return reading;
        }

        /**
         * Read one sentence; returns its last segment's heading clause when the sentence ends in an exclusion
         * heading with nothing after it, for list lines below.
         */
        private Clause read(List<Segment> sentence) {
            Clause open = null;
            for (int g = 0; g < sentence.size(); g++) {
                Segment segment = sentence.get(g);
                for (Clause clause : segment.clauses) {
                    clauses.add(clause);
                }
                List<Clause> heading = heading(segment);
                if (heading.isEmpty()) {
                    continue;
                }
                if (g == sentence.size() - 1) {
                    open = heading.get(heading.size() - 1);
                    continue;
                }
                for (Clause clause : heading) {
                    clause.neutral = true;
                    clause.handled = true;
                }
                statesScope = true;
                leavesAnythingOut = true;
                for (int h = g + 1; h < sentence.size(); h++) {
                    for (Clause clause : sentence.get(h).clauses) {
                        clause.leaveOut(0);
                        clause.handled = true;
                    }
                }
            }
            for (Segment segment : sentence) {
                for (int c = 0; c < segment.clauses.size(); c++) {
                    if (!segment.clauses.get(c).handled) {
                        cues(segment.clauses, c);
                    }
                }
            }
            return open;
        }

        /** The clauses of a segment that form an exclusion heading: the whole segment or its last clause. */
        private static List<Clause> heading(Segment segment) {
            List<String> all = new ArrayList<String>();
            for (Clause clause : segment.clauses) {
                all.addAll(clause.words);
            }
            if (marks(all) == Boolean.TRUE) {
                return segment.clauses;
            }
            Clause last = segment.clauses.isEmpty() ? null : segment.clauses.get(segment.clauses.size() - 1);
            if (last != null && marks(last.words) == Boolean.TRUE) {
                return Collections.singletonList(last);
            }
            return Collections.emptyList();
        }

        /** Find what one clause leaves out and mark it, with the list items beside it. */
        private void cues(List<Clause> segment, int index) {
            Clause clause = segment.get(index);
            List<String> w = clause.words;
            int afterAt = -1;
            for (int i = 0; i < w.size(); i++) {
                String word = w.get(i);
                String next = at(w, i + 1);
                boolean asks = asks(clause, i);
                if ("out".equals(word) && "of".equals(next) && "scope".equals(at(w, i + 2))
                        || ("beyond".equals(word) || "outside".equals(word)) && ("scope".equals(next)
                        || ("the".equals(next) || "this".equals(next)) && "scope".equals(at(w, i + 2)))
                        || ("außen".equals(word) || "aussen".equals(word)) && "vor".equals(next)
                        || PREDICATIVE.contains(word) && !asks
                        || "excluded".equals(word) && !asks && (next == null || "from".equals(next)
                        || BE_WORDS.contains(at(w, i - 1)) || BE_WORDS.contains(at(w, i - 2)))) {
                    scope(segment, index, i);
                    return;
                }
                if (PREPOSITIONS.contains(word) && !asks
                        || "ausnahme".equals(word) && "mit".equals(at(w, i - 1))
                        || "abgesehen".equals(word) && "von".equals(next)
                        || "apart".equals(word) && "from".equals(next)) {
                    afterAt = afterAt < 0 ? i : afterAt;
                    continue;
                }
                if (!MISSION_NEGATIONS.contains(word)) {
                    continue;
                }
                if (next != null && NOT_LEAVING_OUT.contains(next)
                        && !("zu".equals(next) && ARTICLES.contains(at(w, i + 2)))) {
                    continue; // "nicht nur", "nicht zu technisch", "not only"
                }
                if (asks && !clause.has(BOOK_WORDS)) {
                    continue; // "was nicht abgedeckt ist", "what is not covered": the book's subject
                }
                if (scopeWordNear(w, i)) {
                    scope(segment, index, i);
                    return;
                }
                if (next != null && (opens(w, i) || bookWordBefore(w, i))) {
                    afterAt = afterAt < 0 ? i : afterAt;
                }
            }
            if (afterAt >= 0) {
                after(segment, index, afterAt);
            }
        }

        /** A scope statement at word {@code i}: its clause, and the list items before it or after it. */
        private void scope(List<Clause> segment, int index, int i) {
            statesScope = true;
            leavesAnythingOut = true;
            Clause clause = segment.get(index);
            clause.leaveOut(0);
            clause.handled = true;
            if (opens(clause.words, i)) {
                carryForward(segment, index);
                return;
            }
            boolean joined = false;
            for (int j = 0; j < i; j++) {
                joined |= COORDINATORS.contains(clause.words.get(j));
            }
            for (int k = index - 1; k >= 0; k--) {
                Clause before = segment.get(k);
                if (before.handled || !before.listItem() || before.has(COORDINATORS)) {
                    break;
                }
                if (joined) {
                    before.leaveOut(0); // "A, B und C gehören nicht zum Buch"
                    before.handled = true;
                } else {
                    before.neutral = true; // "A, B gehören nicht zum Buch": A may be the subject or left out
                    break;
                }
            }
        }

        /** "ohne", "außer" or a negation opening a clause at word {@code i}: the words after it and list items. */
        private void after(List<Clause> segment, int index, int i) {
            leavesAnythingOut = true;
            Clause clause = segment.get(index);
            clause.leaveOut(i);
            clause.handled = true;
            boolean closed = false;
            for (int j = i + 1; j < clause.words.size(); j++) {
                closed |= COORDINATORS.contains(clause.words.get(j));
            }
            if (!closed) {
                carryForward(segment, index);
            }
        }

        /** Carry what a clause leaves out over the list items after it, up to the item joined by "und". */
        private static void carryForward(List<Clause> segment, int index) {
            for (int k = index + 1; k < segment.size(); k++) {
                Clause item = segment.get(k);
                if (item.handled || !item.listItem() || hasCue(item)) {
                    return;
                }
                item.leaveOut(0);
                item.handled = true;
                if (item.has(COORDINATORS)) {
                    return;
                }
            }
        }

        private static boolean hasCue(Clause clause) {
            return clause.has(MISSION_NEGATIONS) || clause.has(PREPOSITIONS) || clause.has(PREDICATIVE);
        }

        /** Whether a question word stands before word {@code i} of the clause. */
        private static boolean asks(Clause clause, int i) {
            for (int j = 0; j < i; j++) {
                if (QUESTION_WORDS.contains(clause.words.get(j))) {
                    return true;
                }
            }
            return false;
        }

        private static boolean scopeWordNear(List<String> w, int i) {
            for (int j = Math.max(0, i - SCOPE_WINDOW); j <= Math.min(w.size() - 1, i + SCOPE_WINDOW); j++) {
                if (j != i && SCOPE_WORDS.contains(w.get(j))) {
                    return true;
                }
            }
            return false;
        }

        /** Whether only opening words stand before word {@code i}: the clause starts with it. */
        private static boolean opens(List<String> w, int i) {
            for (int j = 0; j < i; j++) {
                if (!OPENERS.contains(w.get(j))) {
                    return false;
                }
            }
            return true;
        }

        private static boolean bookWordBefore(List<String> w, int i) {
            for (int j = 0; j < i; j++) {
                if (BOOK_WORDS.contains(w.get(j))) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a sub-card stands in one clause on words the mission leaves out. */
        boolean leavesOut(List<String[]> keys) {
            for (Clause clause : clauses) {
                if (!clause.neutral && names(clause, keys, true)) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a sub-card stands in one clause on words the mission does not leave out: the book's subject. */
        boolean namesAsSubject(List<String[]> keys) {
            for (Clause clause : clauses) {
                if (!clause.neutral && names(clause, keys, false)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean names(Clause clause, List<String[]> keys, boolean leftOut) {
            if (keys.isEmpty()) {
                return false;
            }
            for (String[] key : keys) {
                boolean found = false;
                for (int i = 0; i < clause.words.size() && !found; i++) {
                    if (clause.out[i] == leftOut && matches(fold(clause.words.get(i)), key)) {
                        found = true;
                    }
                }
                if (!found) {
                    return false;
                }
            }
            return true;
        }

        /**
         * How the mission uses the exclusion noun of a title: {@link #NOUN_AS_WORD} when a word is the noun
         * ("Leistungen, Ausschlüsse"), {@link #NOUN_IN_WORD} when a word holds it ("Leistungsausschlüsse",
         * "Ausschlussklauseln"), {@link #NO_NOUN} otherwise or when the title has none; a heading is no use.
         */
        int nounUse(String label) {
            boolean titleHasNoun = false;
            for (String word : words(label == null ? "" : label)) {
                titleHasNoun |= NOUNS.contains(fold(word));
            }
            if (!titleHasNoun) {
                return NO_NOUN;
            }
            int use = NO_NOUN;
            for (Clause clause : clauses) {
                if (clause.neutral) {
                    continue;
                }
                for (String word : clause.words) {
                    String folded = fold(word);
                    if (NOUNS.contains(folded)) {
                        return NOUN_AS_WORD;
                    }
                    for (String stem : NOUN_STEMS) {
                        if (folded.contains(stem)) {
                            use = NOUN_IN_WORD;
                        }
                    }
                }
            }
            return use;
        }

        /**
         * Whether the mission asks what is covered in the word the title negates ("was abgedeckt ist" beside a card
         * "Was nicht abgedeckt ist", "what is covered" beside "Not covered"): what a policy or a price holds is then
         * the book's subject.
         */
        boolean asksAboutTitleWord(String label) {
            List<String> title = words(label == null ? "" : label);
            List<String> stems = new ArrayList<String>();
            for (int i = 1; i < title.size(); i++) {
                if (NEGATED.contains(title.get(i)) && NEGATIONS.contains(title.get(i - 1))) {
                    String folded = fold(title.get(i));
                    stems.add(folded.substring(0, Math.min(5, folded.length())));
                }
            }
            if (stems.isEmpty()) {
                return false;
            }
            for (Clause clause : clauses) {
                if (clause.neutral || !clause.has(QUESTION_WORDS) || clause.has(MISSION_NEGATIONS)) {
                    continue;
                }
                for (String word : clause.words) {
                    for (String stem : stems) {
                        if (fold(word).startsWith(stem)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    private static String at(List<String> words, int i) {
        return i >= 0 && i < words.size() ? words.get(i) : null;
    }

    /** A list line: "- ", "* ", "• ", "1. ", "2) ". */
    private static final Pattern BULLET = Pattern.compile("([-*•–—+]|\\d{1,2}[.)])\\s+");

    /**
     * A line's sentences (ending at . ! ? ;), each as segments (ending at a colon or a dash between spaces), each
     * as clauses (ending at a comma or a bracket).
     */
    private static List<List<Segment>> sentences(String line) {
        List<List<Segment>> sentences = new ArrayList<List<Segment>>();
        for (String sentence : line.split("[.!?;]+")) {
            List<Segment> segments = new ArrayList<Segment>();
            Matcher end = SEGMENT_END.matcher(sentence);
            int from = 0;
            while (true) {
                boolean found = end.find();
                String part = found ? sentence.substring(from, end.start()) : sentence.substring(from);
                Segment segment = new Segment();
                segment.opensList = found;
                for (String piece : part.split("[,()\\[\\]]")) {
                    List<String> words = words(piece);
                    if (!words.isEmpty()) {
                        segment.clauses.add(new Clause(words));
                    }
                }
                if (!segment.clauses.isEmpty()) {
                    segments.add(segment);
                } else if (found && !segments.isEmpty()) {
                    segments.get(segments.size() - 1).opensList = true;
                }
                if (!found) {
                    break;
                }
                from = end.end();
            }
            if (!segments.isEmpty()) {
                sentences.add(segments);
            }
        }
        return sentences;
    }

    private static final Pattern SEGMENT_END = Pattern.compile(":|\\s[-–—]\\s|\\s[–—]|[–—]\\s");

    /** Abbreviations whose dots end no sentence. */
    private static final Pattern ABBREVIATION = Pattern.compile(
            "(?iu)(?<![\\p{L}])(z\\.\\s?b|u\\.\\s?a|d\\.\\s?h|z\\.\\s?t|u\\.\\s?u|e\\.\\s?g|i\\.\\s?e)\\."
                    + "|(?iu)(?<![\\p{L}])(bzw|ca|usw|etc|insb|inkl|ggf|evtl|bspw|sog|vgl|vs|incl|approx|bzgl)\\.");

    /** The mission's text with dots of abbreviations and numbers taken out and "no-nonsense" joined. */
    private static String normalizeMission(String mission) {
        Matcher abbreviation = ABBREVIATION.matcher(mission);
        StringBuffer out = new StringBuffer();
        while (abbreviation.find()) {
            abbreviation.appendReplacement(out, Matcher.quoteReplacement(abbreviation.group().replace('.', ' ')));
        }
        abbreviation.appendTail(out);
        return out.toString()
                .replaceAll("(\\d)[.,](\\d)", "$1·$2")
                .replaceAll("(?iu)(?<![\\p{L}])(no|non|not|nicht|kein)-(\\p{L})", "$1$2");
    }

    /** The keys of a sub-card: its words that name it, a number or short word as it is, a longer one by its start. */
    private static List<String[]> keys(String subCard) {
        List<String[]> keys = new ArrayList<String[]>();
        for (String word : words(subCard == null ? "" : subCard)) {
            if (FILLER.contains(word) || LINK_WORDS.contains(word) || NEGATIONS.contains(word)
                    || MISSION_NEGATIONS.contains(word) || MARKS.contains(word)) {
                continue;
            }
            keys.add(key(fold(word)));
        }
        return keys;
    }

    /** {exact word} for a number or a word under {@value #STEM_FROM} letters, else {start, ""}. */
    private static String[] key(String folded) {
        if (folded.length() < STEM_FROM || isNumber(folded)) {
            return new String[]{folded};
        }
        int length = Math.min(folded.length(), Math.max(STEM_MIN, folded.length() - STEM_ENDING));
        return new String[]{folded.substring(0, length), ""};
    }

    private static boolean matches(String folded, String[] key) {
        return key.length == 1 ? folded.equals(key[0]) : folded.startsWith(key[0]);
    }

    private static boolean namedElsewhere(String subCard, Set<String> elsewhere, List<List<String>> elsewhereWords) {
        return elsewhere.contains(subCard.toLowerCase(Locale.ROOT)) || namedInside(words(subCard), elsewhereWords);
    }

    /** Whether the words of a term stand in a row inside one of the names. */
    private static boolean namedInside(List<String> term, List<List<String>> names) {
        if (term.isEmpty()) {
            return false;
        }
        for (List<String> name : names) {
            for (int start = 0; start + term.size() <= name.size(); start++) {
                if (name.subList(start, start + term.size()).equals(term)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> candidate(Map<String, List<String>> candidates, String label) {
        for (Map.Entry<String, List<String>> entry : candidates.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(label)) {
                return entry.getValue();
            }
        }
        List<String> own = new ArrayList<String>();
        candidates.put(label, own);
        return own;
    }

    /** The sub-cards with words, each once whatever its case, in order. */
    private static List<String> distinct(List<String> subCards) {
        List<String> out = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        if (subCards != null) {
            for (String subCard : subCards) {
                if (subCard != null && !words(subCard).isEmpty() && seen.add(subCard.trim().toLowerCase(Locale.ROOT))) {
                    out.add(subCard.trim());
                }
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
    static Boolean marks(List<String> words) {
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
            } else if ("out".equals(word) && "of".equals(at(words, i + 1)) && "scope".equals(at(words, i + 2))) {
                marked = true;
                i += 2;
            } else if (("beyond".equals(word) || "outside".equals(word)) && "scope".equals(at(words, i + 1))) {
                marked = true; // "Beyond scope"; "Beyond the Book" is a closing chapter
                i += 1;
            } else if (("beyond".equals(word) || "outside".equals(word))
                    && ("the".equals(at(words, i + 1)) || "this".equals(at(words, i + 1)))
                    && "scope".equals(at(words, i + 2))) {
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

    /** English contractions read as words: "doesn't" is "does not", "What's" is "What is". */
    private static final Pattern[] CONTRACTIONS = {
            Pattern.compile("(?iu)\\bwon['’]t\\b"), Pattern.compile("(?iu)\\bcan['’]t\\b"),
            Pattern.compile("(?iu)\\bcannot\\b"), Pattern.compile("(?iu)(\\p{L})n['’]t\\b"),
            Pattern.compile("(?iu)['’]s\\b"), Pattern.compile("(?iu)['’]re\\b"), Pattern.compile("(?iu)['’]ll\\b"),
            Pattern.compile("(?iu)['’]ve\\b"), Pattern.compile("(?iu)['’]d\\b")};
    private static final String[] EXPANSIONS = {"will not", "can not", "can not", "$1 not", " is", " are", " will",
            " have", " would"};

    /** The lower-case words of a text: runs of letters and digits, English contractions spelled out. */
    static List<String> words(String text) {
        String spelled = text;
        for (int i = 0; i < CONTRACTIONS.length; i++) {
            spelled = CONTRACTIONS[i].matcher(spelled).replaceAll(EXPANSIONS[i]);
        }
        List<String> words = new ArrayList<String>();
        StringBuilder word = new StringBuilder();
        String lower = spelled.toLowerCase(Locale.ROOT);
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

    /** A lower-case word with umlauts and ß spelled plain, so endings and spellings meet: "Kriegsschaden". */
    static String fold(String word) {
        return word.replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("ß", "ss");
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
