package com.aresstack.askai.research.mcp;

import com.aresstack.askai.research.sources.ResearchSourceRecord;
import com.aresstack.askai.research.sources.SourceStatus;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The review after a search sees only its own search's material; the source overview in its research context names
 * the searches that ran so far, so the review can ask for what none of them touched instead of rewording them.
 */
public class SourceOverviewTest {

    private static ResearchSourceRecord source(String id, long capturedAt, String searchQuery) {
        return ResearchSourceRecord.builder(id)
                .title("title of " + id)
                .url("https://example.test/" + id)
                .capturedAt(capturedAt)
                .status(SourceStatus.ACCEPTED)
                .searchQuery(searchQuery)
                .build();
    }

    private static String searchLine(String overview) {
        for (String line : overview.split("\n")) {
            if (line.startsWith("Searches so far")) {
                return line;
            }
        }
        return null;
    }

    @Test
    public void theSearchesSoFarAreListedOldestFirstAndOnceEach() {
        List<ResearchSourceRecord> sources = new ArrayList<ResearchSourceRecord>();
        // listed newest first on purpose: the line follows the capture time, not the list order
        sources.add(source("s5", 500L, "Niedergang der Hanse Ursachen Nachwirkung"));
        sources.add(source("s4", 400L, "hanse  städte recht LÜBECK hansetag"));
        sources.add(source("s3", 300L, "Hanse Städte Recht Lübeck Hansetag"));
        sources.add(source("s2", 200L, null));
        sources.add(source("s1", 100L, "Hanse Entstehung Organisation Überblick"));
        sources.add(source("s0", 50L, "Hanse Entstehung Organisation Überblick"));

        String overview = SourceOverview.render(sources);

        assertEquals("Searches so far (oldest first): Hanse Entstehung Organisation Überblick"
                        + " | Hanse Städte Recht Lübeck Hansetag | Niedergang der Hanse Ursachen Nachwirkung",
                searchLine(overview));
        assertTrue("the line sits between the counts and the newest titles",
                overview.indexOf("Searches so far") > overview.indexOf("Sources: 6 total")
                        && overview.indexOf("Searches so far") < overview.indexOf("Newest "));
    }

    @Test
    public void moreSearchesThanTheCapNameTheNewestAndSayHowManyAreLeftOut() {
        int count = SourceOverview.MAX_SEARCHES + 3;
        List<ResearchSourceRecord> sources = new ArrayList<ResearchSourceRecord>();
        for (int i = 0; i < count; i++) {
            sources.add(source("s" + i, 1000L + i, "search number " + i));
        }
        Collections.reverse(sources);

        String line = searchLine(SourceOverview.render(sources));

        assertTrue(line, line.startsWith("Searches so far (oldest first, 3 earlier ones left out): "
                + "search number 3 | search number 4 | "));
        assertTrue(line, line.endsWith(" | search number " + (count - 1)));
        assertEquals("capped", SourceOverview.MAX_SEARCHES, line.split(" \\| ").length);
        assertFalse(line, line.contains("search number 2 |"));
    }

    @Test
    public void aLongQueryIsCut() {
        StringBuilder query = new StringBuilder("long query");
        while (query.length() < 200) {
            query.append(" with more words");
        }
        String line = searchLine(SourceOverview.render(Collections.singletonList(
                source("s1", 1L, query.toString()))));

        String listed = line.substring(line.indexOf(": ") + 2);
        assertEquals(SourceOverview.MAX_SEARCH_CHARS, listed.length());
        assertTrue(listed.endsWith("…"));
    }

    @Test
    public void withoutAnyRememberedQueryThereIsNoSearchLine() {
        String overview = SourceOverview.render(Collections.singletonList(source("s1", 1L, "  ")));

        assertNull(searchLine(overview));
        assertTrue(overview.startsWith("Sources: 1 total"));
        assertEquals("No sources.", SourceOverview.render(Collections.<ResearchSourceRecord>emptyList()));
    }
}
