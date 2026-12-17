package com.aresstack.askai.research.mcp;

import com.aresstack.askai.research.sources.ResearchSourceRecord;
import com.aresstack.askai.research.sources.SourceStatus;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The bounded state block of the sources (plan PR 16): counts per source status, the searches that found them and
 * the ten newest titles, instead of every source. Its size does not grow with the number of sources.
 *
 * <p>The search line is there for the review after a search: it only sees the material of its own search, and
 * without the list of what already ran it kept proposing narrower rewordings of earlier searches while a part of
 * the mission no search had touched stayed open.</p>
 */
public final class SourceOverview {

    /** How many of the newest titles the block names. */
    public static final int NEWEST_TITLES = 10;
    /** A longer title is cut at this many characters. */
    public static final int MAX_TITLE_CHARS = 56;
    /**
     * How many searches the search line names at most (the newest ones, when more ran). The block goes into every
     * chat turn, so the line is kept to what a concept phase usually runs; with longer research the newest
     * searches are the ones a review would reword.
     */
    public static final int MAX_SEARCHES = 12;
    /** A longer search query is cut at this many characters (enough to tell searches apart). */
    public static final int MAX_SEARCH_CHARS = 60;

    private SourceOverview() {
    }

    /** {@code "No sources."} for an empty list, otherwise the counts, the searches so far and the newest titles. */
    public static String render(List<ResearchSourceRecord> sources) {
        if (sources == null || sources.isEmpty()) {
            return "No sources.";
        }
        Map<SourceStatus, Integer> counts = new EnumMap<SourceStatus, Integer>(SourceStatus.class);
        for (ResearchSourceRecord source : sources) {
            Integer previous = counts.get(source.getStatus());
            counts.put(source.getStatus(), previous == null ? 1 : previous + 1);
        }
        StringBuilder sb = new StringBuilder();
        sb.append("Sources: ").append(sources.size()).append(" total");
        for (Map.Entry<SourceStatus, Integer> count : counts.entrySet()) {
            sb.append(", ").append(count.getValue()).append(' ').append(count.getKey().name());
        }
        sb.append('\n');
        appendSearches(sb, sources);
        List<ResearchSourceRecord> newest = new ArrayList<ResearchSourceRecord>(sources);
        Collections.sort(newest, new Comparator<ResearchSourceRecord>() {
            public int compare(ResearchSourceRecord a, ResearchSourceRecord b) {
                return Long.compare(b.getCapturedAt(), a.getCapturedAt());
            }
        });
        int shown = Math.min(NEWEST_TITLES, newest.size());
        sb.append("Newest ").append(shown).append(":\n");
        for (int i = 0; i < shown; i++) {
            ResearchSourceRecord source = newest.get(i);
            sb.append("- ").append(source.getSourceId()).append(": ").append(title(source.getTitle()))
              .append(" [").append(source.getStatus().name()).append("]\n");
        }
        return sb.toString();
    }

    /**
     * {@code Searches so far (oldest first): q1 | q2 | ...}: the distinct search queries of the sources (case and
     * spacing ignored) in the order their first source was captured. When more than {@value #MAX_SEARCHES} ran, the
     * newest of them are named and the line says how many earlier ones it leaves out. No line when no source
     * remembers its query.
     */
    private static void appendSearches(StringBuilder sb, List<ResearchSourceRecord> sources) {
        List<ResearchSourceRecord> oldest = new ArrayList<ResearchSourceRecord>(sources);
        Collections.sort(oldest, new Comparator<ResearchSourceRecord>() {
            public int compare(ResearchSourceRecord a, ResearchSourceRecord b) {
                return Long.compare(a.getCapturedAt(), b.getCapturedAt());
            }
        });
        List<String> searches = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (ResearchSourceRecord source : oldest) {
            String query = source.getSearchQuery() == null
                    ? "" : source.getSearchQuery().replaceAll("\\s+", " ").trim();
            if (!query.isEmpty() && seen.add(query.toLowerCase(Locale.ROOT))) {
                searches.add(query);
            }
        }
        if (searches.isEmpty()) {
            return;
        }
        int leftOut = Math.max(0, searches.size() - MAX_SEARCHES);
        sb.append("Searches so far (oldest first");
        if (leftOut > 0) {
            sb.append(", ").append(leftOut).append(leftOut == 1 ? " earlier one" : " earlier ones")
              .append(" left out");
        }
        sb.append("): ");
        for (int i = leftOut; i < searches.size(); i++) {
            sb.append(i > leftOut ? " | " : "").append(cut(searches.get(i), MAX_SEARCH_CHARS));
        }
        sb.append('\n');
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 1) + "…";
    }

    private static String title(String title) {
        String flat = title == null ? "" : title.replace('\r', ' ').replace('\n', ' ').trim();
        if (flat.isEmpty()) {
            return "(untitled)";
        }
        return flat.length() <= MAX_TITLE_CHARS ? flat : flat.substring(0, MAX_TITLE_CHARS - 1) + "…";
    }
}
