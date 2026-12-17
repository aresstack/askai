package com.aresstack.askai.research.plan;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;

/**
 * Every search request of a plan entry: an entry a stop or a failed run put back runs again under a new request, and a
 * page of the first request that becomes a source later still belongs to the entry (review of PR #297, A11).
 */
public class SearchPlanEntryRequestsTest {

    @Test
    public void anEntryPutBackAndRunAgainNamesBothRequestsOldestFirst() {
        SearchPlanEntry entry = SearchPlanEntry.submit("nachrecherche-x-1", "research", "", "Nachrecherche F001",
                "Zisterne Genehmigung", SearchPlanEntry.Origin.PRIORITY, 1L);
        assertEquals(Collections.<String>emptyList(), entry.getRequestIds());
        SearchPlanEntry first = entry.started("r1", 2L);
        assertEquals(Collections.singletonList("r1"), first.getRequestIds());
        SearchPlanEntry again = first.requeued("stopped", 3L).started("r2", 4L);
        assertEquals("r2", again.getRequestId());
        assertEquals(Arrays.asList("r1", "r2"), again.getRequestIds());
        SearchPlanEntry failed = again.failedRun("blocked", 5L).started("r2", 6L);
        assertEquals("a request named twice counts once", Arrays.asList("r1", "r2"), failed.getRequestIds());
    }
}
