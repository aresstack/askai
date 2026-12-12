package com.aresstack.askai.research.sourceorder;

import com.aresstack.askai.browser.search.SearchResultCandidate;
import com.aresstack.askai.browser.search.SearchResultSiteLink;
import com.aresstack.askai.research.runtime.rerank.RerankedSearchResultCandidate;
import com.aresstack.askai.research.runtime.rerank.SourceKindOrder;
import com.aresstack.askai.research.runtime.sourcerating.AddressKind;
import com.aresstack.askai.research.runtime.sourcerating.SourceSample;
import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * Replay of the source order: the searches of a stored workspace read again in the order by source kind. Every search of the
 * workspace is rebuilt from its source records (one record per selected hit, read or parked, with the score the
 * ranking gave it); the old reading order is the order of the scores, the new one is {@link SourceKindOrder} on top
 * of it. With the same number of pages read per search as in the stored run, the replay shows which hits the new
 * order reads instead.
 *
 * <p>A page counts as read by a search when its record was filled while that search ran: from the first page the
 * search read until the next search read its first. A record keeps the search that first parked it, so a page a
 * later search read again is filled under the first one; such a page counts as readable, not as read by it. What a
 * run could not read stays unread: a hit above the last page a search read that it did not read was tried and not
 * accepted. A hit never tried counts as readable. Only addresses, ranks and tiers are written, never page text.
 *
 * <p>Run on the owner's machine (or on a copy): {@code -Daskai.stock.quellenwahl.sources=<workspace>/sources}
 * {@code -Daskai.stock.quellenwahl.out=<file>} [{@code -Daskai.stock.quellenwahl.reads=8}], task
 * {@code componentStockTest}. Skipped without them.
 */
public class SourceKindOrderStockTest {

    private static final String P = "askai.stock.quellenwahl.";

    /** One stored hit. */
    static final class Hit {
        final String url;
        final String title;
        final String query;
        final String search;
        final double score;
        final long capturedAt;
        final boolean filled;
        boolean read;
        int oldRank;
        int newRank;
        boolean unreadable;
        boolean newRead;
        AddressKind.Guess guess;

        Hit(Properties p) {
            url = p.getProperty("url", "");
            title = p.getProperty("title", "");
            query = p.getProperty("searchQuery", "");
            search = p.getProperty("searchRequestId", "");
            score = parse(p.getProperty("rerankScore", ""));
            capturedAt = parseLong(p.getProperty("capturedAt", "0"));
            filled = !"PARKED".equalsIgnoreCase(p.getProperty("status", "").trim());
        }

        String host() {
            return SourceSample.hostOf(url);
        }
    }

    @Test
    public void theStoredSearchesReadInTheOrderBySourceKind() throws IOException {
        String sources = System.getProperty(P + "sources", "");
        String out = System.getProperty(P + "out", "");
        Assume.assumeTrue("source order replay skipped (no -D" + P + "sources or -D" + P + "out)",
                !sources.isEmpty() && !out.isEmpty());
        int reads = Integer.parseInt(System.getProperty(P + "reads", "8"));
        SourceKindOrder order = new SourceKindOrder(AddressKind.shipped(), SourceKindOrder.keptOf(reads));

        Map<String, List<Hit>> searches = load(new File(sources));
        assertTrue("no searches with a score in " + sources, !searches.isEmpty());

        StringBuilder report = new StringBuilder();
        StringBuilder rows = new StringBuilder("search\tquery\told_rank\tnew_rank\thost\ttier\treason\tdetail"
                + "\told_read\tnew_read\tunreadable\tfilled_later\n");
        int[] foundByTier = new int[4];
        int[] oldByTier = new int[4];
        int[] newByTier = new int[4];
        int searchNo = 0;
        report.append("# Source order replay\n\nreads per search (target): ").append(reads).append(", kept by relevance: ")
                .append(order.kept()).append("\n");
        for (List<Hit> hits : searches.values()) {
            searchNo++;
            replay(order, hits);
            int oldReads = 0;
            for (Hit hit : hits) {
                foundByTier[hit.guess.getTier()]++;
                if (hit.read) {
                    oldReads++;
                    oldByTier[hit.guess.getTier()]++;
                }
                if (hit.newRead) {
                    newByTier[hit.guess.getTier()]++;
                }
            }
            report.append("\n## Search ").append(searchNo).append(": ").append(hits.get(0).query).append("\n")
                    .append(hits.size()).append(" hits, ").append(oldReads).append(" read\n")
                    .append("- old: ").append(readList(hits, false)).append("\n")
                    .append("- new: ").append(readList(hits, true)).append("\n");
            for (Hit hit : byNewRank(hits)) {
                rows.append(searchNo).append('\t').append(hit.query).append('\t').append(hit.oldRank).append('\t')
                        .append(hit.newRank).append('\t').append(hit.host()).append('\t')
                        .append(hit.guess.getTier()).append('\t').append(hit.guess.getReason()).append('\t')
                        .append(hit.guess.getDetail()).append('\t').append(hit.read).append('\t')
                        .append(hit.newRead).append('\t').append(hit.unreadable).append('\t')
                        .append(hit.filled && !hit.read).append('\n');
            }
        }
        report.append("\n## Pages read by tier of the address\n\n| tier | found | read (old) | read (new) |\n"
                + "|---|---|---|---|\n");
        for (int tier = 1; tier <= 3; tier++) {
            report.append("| ").append(tier).append(" | ").append(foundByTier[tier]).append(" | ")
                    .append(oldByTier[tier]).append(" | ").append(newByTier[tier]).append(" |\n");
        }
        File reportFile = new File(out);
        File parent = reportFile.getAbsoluteFile().getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        Files.write(reportFile.toPath(), report.toString().getBytes(StandardCharsets.UTF_8));
        Files.write(new File(reportFile.getPath() + ".tsv").toPath(), rows.toString().getBytes(StandardCharsets.UTF_8));
        System.out.println(report);
        assertEquals("the same number of pages is read", sum(oldByTier), sum(newByTier));
    }

    /** The old and the new reading of one search, with as many pages read as the stored run read. */
    static void replay(SourceKindOrder order, List<Hit> hits) {
        Collections.sort(hits, new Comparator<Hit>() {
            public int compare(Hit a, Hit b) {
                int byScore = Double.compare(b.score, a.score);
                return byScore != 0 ? byScore : Long.compare(a.capturedAt, b.capturedAt);
            }
        });
        int lastRead = -1;
        int reads = 0;
        for (int i = 0; i < hits.size(); i++) {
            hits.get(i).oldRank = i + 1;
            if (hits.get(i).read) {
                lastRead = i;
                reads++;
            }
        }
        for (int i = 0; i < lastRead; i++) {
            hits.get(i).unreadable = !hits.get(i).read;
        }
        List<RerankedSearchResultCandidate> ranked = new ArrayList<RerankedSearchResultCandidate>();
        Map<SearchResultCandidate, Hit> byCandidate = new LinkedHashMap<SearchResultCandidate, Hit>();
        for (Hit hit : hits) {
            SearchResultCandidate candidate = new SearchResultCandidate("c-" + hit.oldRank, "replay", hit.url,
                    hit.url, hit.title, "", hit.host(), hit.oldRank, "r", "b", 1.0, 1.0,
                    Collections.<SearchResultSiteLink>emptyList());
            byCandidate.put(candidate, hit);
            ranked.add(new RerankedSearchResultCandidate(candidate, hit.score, hit.oldRank));
        }
        SourceKindOrder.Ordered ordered = order.apply(hits.get(0).query, ranked);
        AddressKind kinds = AddressKind.shipped();
        int taken = 0;
        for (RerankedSearchResultCandidate c : ordered.hits()) {
            Hit hit = byCandidate.get(c.candidate);
            hit.newRank = c.rerankRank;
            hit.guess = kinds.of(hit.url, ordered.subjectWords());
            if (taken < reads && !hit.unreadable) {
                hit.newRead = true;
                taken++;
            }
        }
    }

    private static Map<String, List<Hit>> load(File directory) throws IOException {
        File[] files = directory.listFiles();
        Map<String, List<Hit>> searches = new LinkedHashMap<String, List<Hit>>();
        if (files == null) {
            return searches;
        }
        List<Hit> all = new ArrayList<Hit>();
        for (File file : files) {
            if (!file.getName().endsWith(".properties")) {
                continue;
            }
            Properties p = new Properties();
            Reader reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8);
            try {
                p.load(reader);
            } finally {
                reader.close();
            }
            Hit hit = new Hit(p);
            if (!hit.search.isEmpty() && !Double.isNaN(hit.score) && !hit.url.isEmpty()) {
                all.add(hit);
            }
        }
        final Map<String, Long> firstRead = new LinkedHashMap<String, Long>();
        Map<String, List<Hit>> groups = new LinkedHashMap<String, List<Hit>>();
        for (Hit hit : all) {
            List<Hit> group = groups.get(hit.search);
            if (group == null) {
                group = new ArrayList<Hit>();
                groups.put(hit.search, group);
            }
            group.add(hit);
            if (hit.filled && hit.capturedAt > 0) {
                Long first = firstRead.get(hit.search);
                firstRead.put(hit.search, first == null ? hit.capturedAt : Math.min(first, hit.capturedAt));
            }
        }
        List<String> order = new ArrayList<String>(groups.keySet());
        Collections.sort(order, new Comparator<String>() {
            public int compare(String a, String b) {
                Long x = firstRead.get(a);
                Long y = firstRead.get(b);
                return Long.compare(x == null ? Long.MAX_VALUE : x, y == null ? Long.MAX_VALUE : y);
            }
        });
        for (int i = 0; i < order.size(); i++) {
            Long start = firstRead.get(order.get(i));
            Long end = i + 1 < order.size() ? firstRead.get(order.get(i + 1)) : null;
            for (Hit hit : groups.get(order.get(i))) {
                hit.read = hit.filled && start != null && hit.capturedAt >= start
                        && (end == null || hit.capturedAt < end);
            }
            searches.put(order.get(i), groups.get(order.get(i)));
        }
        return searches;
    }

    private static String readList(List<Hit> hits, boolean newOrder) {
        StringBuilder sb = new StringBuilder();
        Set<String> other = new HashSet<String>();
        for (Hit hit : hits) {
            if (newOrder ? hit.read : hit.newRead) {
                other.add(hit.url);
            }
        }
        for (Hit hit : newOrder ? byNewRank(hits) : hits) {
            if (newOrder ? hit.newRead : hit.read) {
                if (sb.length() > 0) {
                    sb.append(", ");
                }
                sb.append(newOrder ? hit.newRank : hit.oldRank).append(' ').append(hit.host()).append(" (t")
                        .append(hit.guess.getTier()).append(other.contains(hit.url) ? "" : newOrder ? ", in" : ", out")
                        .append(')');
            }
        }
        return sb.toString();
    }

    private static List<Hit> byNewRank(List<Hit> hits) {
        List<Hit> sorted = new ArrayList<Hit>(hits);
        Collections.sort(sorted, new Comparator<Hit>() {
            public int compare(Hit a, Hit b) {
                return Integer.compare(a.newRank, b.newRank);
            }
        });
        return sorted;
    }

    private static int sum(int[] counts) {
        int total = 0;
        for (int c : counts) {
            total += c;
        }
        return total;
    }

    private static double parse(String value) {
        try {
            return Double.parseDouble(value.trim().toLowerCase(Locale.ROOT));
        } catch (NumberFormatException invalid) {
            return Double.NaN;
        }
    }

    private static long parseLong(String value) {
        try {
            return Long.parseLong(value.trim());
        } catch (NumberFormatException invalid) {
            return 0L;
        }
    }
}
