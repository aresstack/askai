package com.aresstack.askai.research.plan;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whether a search a page worker suggests asks what the plan already searches: the same key terms in other words or
 * another order. The search hygiene catches only the same words ({@link SearchHygiene#key}); a live run showed what
 * passes it: "VDE-AR-N 4105:2026-03", "VDE-AR-N 4105 2026 Fassung Details", "VDE-AR-N 4105 2026 Änderungen",
 * "VDE-AR N4105" and five more, each a search of its own, and "Solarpaket I Details" beside "Solarpaket 1 Umsetzung
 * Details".
 *
 * <p>The key terms of a query are its words and numbers without
 * <ul>
 * <li>the words every query of the plan carries: the subject words, held by at least three in four of the nodes'
 * base queries ({@link #subjectWords});</li>
 * <li>function words and the words that only say how much or which form ("Details", "Erläuterung", "Änderungen",
 * "Fassung", "Beispiel", "Muster", "Anleitung", "FAQ", "update", ...): {@link #FILLER};</li>
 * <li>a year or a year with its month, the edition of a norm ("2024", "2026-03"), and single letters.</li>
 * </ul>
 * A number keeps its parts ("0126-95" is not "0126-1-1", "1.2" stays one term), umlauts are written as a host writes
 * them, a roman number as its digit ("Solarpaket I" = "Solarpaket 1"), letters and digits run together are parted
 * ("N4105" = "N 4105"), and a common ending is cut from longer words ("Anforderungen" = "Anforderung").
 *
 * <p>A query asks the same as an earlier one when its key terms are all among the earlier one's and the earlier one
 * has at most one key term more. So "DIN VDE V 0126-95" asks the same as "DIN VDE V 0126-95 Steckersolargeräte", but
 * "VDE-AR-N 4105 800 VA Grenze" asks more than "VDE-AR-N 4105", and a narrow query is not lost to a long query that
 * strung several questions together. A query with no key term is not judged here. Stateless.
 */
public final class SameQuestion {

    /** Function words (German, English) and words that name only the form or the amount of what is sought. */
    static final Set<String> FILLER = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "und", "oder", "fuer", "der", "die", "das", "den", "dem", "des", "ein", "eine", "einer", "im", "in", "mit",
            "von", "vom", "zu", "zur", "zum", "bei", "auf", "an", "am", "als", "wie", "was", "nach",
            "and", "or", "for", "the", "of", "to", "with", "on", "a", "an", "how", "what",
            "details", "detail", "erlaeuterung", "erlaeuterungen", "erklaerung", "erklaert", "ueberblick",
            "uebersicht", "infos", "info", "informationen", "update", "updates", "aenderungen", "aenderung",
            "neuerungen", "neu", "neue", "aktuell", "aktuelle", "novellierung", "fassung", "version", "beispiel",
            "beispiele", "muster", "vorlage", "anleitung", "faq", "umsetzung", "overview", "explained",
            "explanation", "changes", "change", "new", "latest", "example", "examples", "template", "guide")));
    /** At least this many base queries before words count as the subject of the plan. */
    static final int MIN_BASES_FOR_SUBJECT = 3;
    /** A word, or a number with the parts it is written with ("0126-95", "1.2", "2026-03"). */
    private static final Pattern TOKEN = Pattern.compile("[a-z]+|\\d+(?:[.\\-]\\d+)*");
    /** A year, alone or with its month or day: the edition of a norm or a law, not what is asked. */
    private static final Pattern EDITION = Pattern.compile("(19|20)\\d\\d(?:[.\\-]\\d{1,2})*");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern LETTER_DIGIT = Pattern.compile("(?<=[a-z])(?=[0-9])|(?<=[0-9])(?=[a-z])");
    private static final Map<String, String> ROMAN = new HashMap<String, String>();
    private static final String[] ENDINGS = {"en", "es", "er", "e", "n", "s"};

    static {
        ROMAN.put("i", "1");
        ROMAN.put("ii", "2");
        ROMAN.put("iii", "3");
        ROMAN.put("iv", "4");
    }

    private SameQuestion() {
    }

    /** The key terms of a query, before the subject words are taken out. */
    static Set<String> terms(String query) {
        String text = Normalizer.normalize(query == null ? "" : query, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        text = MARKS.matcher(Normalizer.normalize(text, Normalizer.Form.NFD)).replaceAll("");
        text = LETTER_DIGIT.matcher(text).replaceAll(" ");
        Set<String> out = new LinkedHashSet<String>();
        Matcher token = TOKEN.matcher(text);
        while (token.find()) {
            String raw = token.group();
            String term = ROMAN.containsKey(raw) ? ROMAN.get(raw) : raw;
            if (FILLER.contains(term) || EDITION.matcher(term).matches()) {
                continue;
            }
            boolean number = Character.isDigit(term.charAt(0));
            if (!number && term.length() == 1) {
                continue;
            }
            out.add(number ? term : stem(term));
        }
        return out;
    }

    /**
     * The terms held by at least three in four of the base queries; none for fewer than
     * {@link #MIN_BASES_FOR_SUBJECT}. Three in four, not half: the first node's base query names its themes, so with
     * two themes a theme's word would stand in half of the base queries.
     */
    static Set<String> subjectWords(Collection<SearchPlanEntry> entries) {
        List<Set<String>> bases = new ArrayList<Set<String>>();
        for (SearchPlanEntry entry : entries) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.BASE) {
                bases.add(terms(entry.getQuery()));
            }
        }
        Set<String> subject = new HashSet<String>();
        if (bases.size() < MIN_BASES_FOR_SUBJECT) {
            return subject;
        }
        Map<String, Integer> holding = new HashMap<String, Integer>();
        for (Set<String> base : bases) {
            for (String term : base) {
                Integer n = holding.get(term);
                holding.put(term, n == null ? 1 : n + 1);
            }
        }
        for (Map.Entry<String, Integer> term : holding.entrySet()) {
            if (term.getValue() * 4 >= bases.size() * 3) {
                subject.add(term.getKey());
            }
        }
        return subject;
    }

    /**
     * The earliest search of the plan (pending, running, done or failed) that {@code query} asks the same as, or
     * {@code null} when it asks something new.
     */
    public static String earlierAsking(String query, Collection<SearchPlanEntry> entries) {
        List<SearchPlanEntry> earlier = new ArrayList<SearchPlanEntry>();
        for (SearchPlanEntry entry : entries) {
            SearchPlanEntry.Status status = entry.getStatus();
            if (status != SearchPlanEntry.Status.SKIPPED) {
                earlier.add(entry);
            }
        }
        return firstAsking(query, entries, earlier);
    }

    /**
     * The earliest page worker search of the same node that waits for the next research cycle
     * ({@link SearchPlanQueue#WORKER_HELD}) and that {@code query} asks the same as, or {@code null}: the next cycle's
     * planner reads each waiting question of a node once. A held search of another node or one an earlier cycle's
     * planner already had does not count: it may never run for this node.
     */
    public static String earlierHeld(String query, Collection<SearchPlanEntry> entries, String nodeId, int cycle) {
        Set<String> ran = SearchPlanProgress.ranQueries(entries);
        List<SearchPlanEntry> held = new ArrayList<SearchPlanEntry>();
        for (SearchPlanEntry entry : entries) {
            if (SearchPlanProgress.waits(entry, cycle, ran) && entry.getNodeId().equals(nodeId)) {
                held.add(entry);
            }
        }
        return firstAsking(query, entries, held);
    }

    private static String firstAsking(String query, Collection<SearchPlanEntry> entries,
                                      List<SearchPlanEntry> earlier) {
        Set<String> subject = subjectWords(entries);
        Set<String> wanted = terms(query);
        wanted.removeAll(subject);
        if (wanted.isEmpty()) {
            return null;
        }
        Collections.sort(earlier, new Comparator<SearchPlanEntry>() {
            public int compare(SearchPlanEntry a, SearchPlanEntry b) {
                return Long.compare(a.getCreatedAtMillis(), b.getCreatedAtMillis());
            }
        });
        for (SearchPlanEntry entry : earlier) {
            Set<String> asked = terms(entry.getQuery());
            asked.removeAll(subject);
            if (asked.containsAll(wanted) && asked.size() - wanted.size() <= 1) {
                return entry.getQuery().replaceAll("\\s+", " ").trim();
            }
        }
        return null;
    }

    /** A common ending cut from a word of six letters or more, so singular and plural meet. */
    private static String stem(String word) {
        if (word.length() >= 6) {
            for (String ending : ENDINGS) {
                if (word.endsWith(ending)) {
                    return word.substring(0, word.length() - ending.length());
                }
            }
        }
        return word;
    }
}
