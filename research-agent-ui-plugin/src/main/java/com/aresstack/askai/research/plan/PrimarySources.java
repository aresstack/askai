package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.runtime.sourcerating.AddressKind;
import com.aresstack.askai.research.runtime.sourcerating.SourceSample;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What the search plan reads as a primary source: a page from a primary publisher, by its address alone (a law or
 * standards database, an authority, a scientific publisher, a public domain or a host named as a public body,
 * {@link AddressKind.Guess#isPrimary()}). A theme counts as covered only once one of its read sources has such an
 * address; a theme without one gets one further research cycle that searches for one. The rules name kinds of
 * publisher and shapes of text, never a subject. Stateless.
 */
public final class PrimarySources {

    /** The evidence line the planner reads for a theme without a read primary source ({@link #missingLine}). */
    public static final String MISSING = "NO PRIMARY SOURCE: ";

    /** A paragraph or an article of a law. */
    private static final Pattern PARAGRAPH = Pattern.compile(
            "(?:§§?|(?<!\\p{L})(?:Art\\.|Artikel|Article|Paragraph|Abs\\.))\\s*\\d+[a-z]?");
    /** A norm number: letters of a standards body, then a number of three or more digits. */
    private static final Pattern NORM = Pattern.compile(
            "(?<![\\p{L}\\d])(\\p{Lu}{2,}(?:[ \\-/]\\p{Lu}+)*)[ \\-]?(?:\\p{Lu}\\s?)?(\\d{3,})((?:[\\-.:]\\d+)*)");
    /**
     * A word naming a law, a regulation or a directive, in every inflection, also its text or draft
     * ("Gesetzestext", "Gesetzentwurf", "Richtlinien").
     */
    private static final Pattern LAW_WORD = Pattern.compile(
            "(?iu)\\p{L}*(?:gesetz(?:es)?(?:text|entwurf)?|verordnung|richtlinie)(?:es|s|en|e|n)?(?!\\p{L})");
    /** An English word naming a law, a regulation or a directive, capitalised as in a law's name. */
    private static final Pattern LAW_WORD_ENGLISH = Pattern.compile(
            "(?<![\\p{L}\\d])(?:Act|Regulation|Directive|Statute)s?(?![\\p{L}\\d])");
    /** The short name of a law: three to eight letters, two of them capitals, ending in G, GB, V or VO. */
    private static final Pattern LAW_SHORT_NAME = Pattern.compile(
            "(?<![\\p{L}\\d])(?=\\p{L}{3,8}(?![\\p{L}\\d]))(?=\\p{L}*\\p{Lu}\\p{L}*\\p{Lu})\\p{L}{1,6}(?:G|GB|V|VO)"
                    + "(?![\\p{L}\\d])");
    /** A {@code site:} restriction or a bare domain in a query. */
    private static final Pattern DOMAIN = Pattern.compile(
            "(?i)(?<![\\p{L}\\d.\\-])(?:site:)?((?:[a-z0-9](?:[a-z0-9\\-]*[a-z0-9])?\\.)+[a-z]{2,})(?![\\p{L}\\d])");
    /** Where a page title ends and its site's name begins. */
    private static final String[] TITLE_ENDS = {" | ", " – ", " — ", " - ", " · "};
    /** The most words of a page title a search for it keeps. */
    static final int TITLE_WORDS = 8;

    private PrimarySources() {
    }

    /** Whether a host or an address names a primary publisher ({@link AddressKind.Guess#isPrimary()}). */
    public static boolean isPrimaryAddress(String hostOrUrl) {
        return hostOrUrl != null && !hostOrUrl.trim().isEmpty()
                && AddressKind.shipped().of(hostOrUrl.trim()).isPrimary();
    }

    /**
     * Whether a query names a primary source: a paragraph or article, a norm number, a law or regulation (by a word
     * or a short name such as a statute's abbreviation), a public body (by the cues of a public body's host,
     * {@link AddressKind#namesPublicBody}) or a primary address.
     */
    public static boolean namesPrimary(String query) {
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) {
            return false;
        }
        if (PARAGRAPH.matcher(text).find() || LAW_WORD.matcher(text).find()
                || LAW_WORD_ENGLISH.matcher(text).find() || LAW_SHORT_NAME.matcher(text).find()) {
            return true;
        }
        Matcher norm = NORM.matcher(text);
        while (norm.find()) {
            String letters = norm.group(1);
            String digits = norm.group(2);
            boolean continued = !norm.group(3).isEmpty();
            if (letters.length() == 2 && digits.length() < 4) {
                continue; // "PV 800": a short acronym and a number, no norm
            }
            if (!continued && digits.length() == 4 && (digits.startsWith("19") || digits.startsWith("20"))) {
                continue; // a year
            }
            return true;
        }
        for (String token : text.split("\\s+")) {
            String word = token.replaceAll("^[^\\p{L}]+|[^\\p{L}\\-]+$", "");
            if (!word.isEmpty() && Character.isUpperCase(word.charAt(0)) && AddressKind.namesPublicBody(word)) {
                return true;
            }
        }
        Matcher domain = DOMAIN.matcher(text);
        while (domain.find()) {
            if (isPrimaryAddress(domain.group(1))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The search that reads a parked hit again: the words of its page title (up to the site's name, at most
     * {@value #TITLE_WORDS}), else the theme's base query, restricted to the hit's host. Every page such a search
     * reads is on that host. {@code ""} when no admissible query fits ({@link ConceptQueryPlan#MAX_QUERY_LENGTH}).
     */
    public static String readQuery(String title, String url, String baseQuery) {
        String host = SourceSample.hostOf(url);
        if (host.isEmpty()) {
            return "";
        }
        String site = " site:" + host;
        List<String> words = titleWords(title);
        if (wordCount(words) < 2) {
            words = tokens(baseQuery);
        }
        while (!words.isEmpty()) {
            String query = String.join(" ", words) + site;
            if (query.length() <= ConceptQueryPlan.MAX_QUERY_LENGTH) {
                return wordCount(words) == 0 ? "" : query;
            }
            words.remove(words.size() - 1);
        }
        return "";
    }

    private static List<String> titleWords(String title) {
        String text = title == null ? "" : title.replace('"', ' ').replaceAll("\\s+", " ").trim();
        int best = -1;
        for (String end : TITLE_ENDS) {
            int from = 0;
            while (true) {
                int at = text.indexOf(end, from);
                if (at < 0) {
                    break;
                }
                if (wordCount(tokens(text.substring(0, at))) >= 2) {
                    if (best < 0 || at < best) {
                        best = at;
                    }
                    break;
                }
                from = at + 1;
            }
        }
        // only words count toward the limit; a bare separator ("-", ":") is dropped, a paragraph sign stays
        List<String> words = new ArrayList<String>();
        int counted = 0;
        for (String token : tokens(best < 0 ? text : text.substring(0, best))) {
            boolean word = isWord(token);
            if (!word && token.indexOf('\u00a7') < 0) {
                continue;
            }
            if (counted >= TITLE_WORDS) {
                break;
            }
            words.add(token);
            if (word) {
                counted++;
            }
        }
        return words;
    }

    private static List<String> tokens(String text) {
        List<String> tokens = new ArrayList<String>();
        for (String token : (text == null ? "" : text.replace('"', ' ')).trim().split("\\s+")) {
            if (!token.isEmpty()) {
                tokens.add(token);
            }
        }
        return tokens;
    }

    private static int wordCount(List<String> tokens) {
        int words = 0;
        for (String token : tokens) {
            if (isWord(token)) {
                words++;
            }
        }
        return words;
    }

    /** Whether a token has a letter or a digit. */
    private static boolean isWord(String token) {
        return token.matches(".*[\\p{L}\\d].*");
    }

    /**
     * The evidence line the planner reads for a theme that has its sources but no read primary source: how many
     * sources were read, from which domains (at most five), what to aim at instead, and the page workers' suggestions
     * naming a primary source that got no search of their own (at most three).
     */
    public static String missingLine(int read, Collection<String> domains, List<String> named) {
        StringBuilder line = new StringBuilder(MISSING).append("none of the ").append(Math.max(0, read))
                .append(read == 1 ? " source" : " sources").append(" read for this node comes from a law or standards "
                        + "text, an authority or a scientific publisher");
        TreeSet<String> sorted = new TreeSet<String>();
        if (domains != null) {
            for (String domain : domains) {
                if (domain != null && !domain.trim().isEmpty()) {
                    sorted.add(domain.trim());
                }
            }
        }
        if (!sorted.isEmpty()) {
            List<String> shown = new ArrayList<String>(sorted);
            line.append(" (domains read: ").append(String.join(", ", shown.subList(0, Math.min(5, shown.size()))))
                    .append(')');
        }
        line.append(". Aim the queries at the node's primary sources: the law or regulation and its paragraph, the "
                + "competent authority, the standard and its number, a study.");
        if (named != null && !named.isEmpty()) {
            List<String> quoted = new ArrayList<String>();
            for (String query : named) {
                if (query != null && !query.trim().isEmpty() && quoted.size() < 3) {
                    quoted.add("\"" + query.trim() + "\"");
                }
            }
            if (!quoted.isEmpty()) {
                line.append(" The page workers named: ").append(String.join(", ", quoted)).append('.');
            }
        }
        return line.toString();
    }
}
