package com.aresstack.askai.research.plan;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

/**
 * A plan that ended at the bound of deepening keeps that reason for the gate only while nothing ran since. A
 * bounded run (the follow-up research of a book run, {@link SearchPlanQueue#runOnly}) ends with its entries and no
 * cycle check, so after it the gate must not repeat the thin verdict and its counts from before the follow-up's
 * sources, nor send the user to the follow-up research just finished.
 */
public class BoundedRunAfterThinEndTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static final CoverageQuality BAR = new CoverageQuality(16, 0.0, Collections.<String>emptyList());

    private PlanQueueHarness h;

    @Before
    public void setUp() throws Exception {
        h = new PlanQueueHarness(temp.newFolder("project"));
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        for (int cycle = 1; cycle <= 3; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 15),
                    PlanQueueHarness.ok("b", 20)));
        }
    }

    @Test
    public void afterABoundedFollowUpRunTheGateNoLongerRepeatsTheThinEndOfThePlan() throws Exception {
        SearchPlanQueue queue = h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20).withDeepeningCycles(1), BAR);
        queue.run();
        h.completeAll(20);
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(0).getReason());
        assertEquals("while nothing ran since, the gate reads the thin end", SearchPlanQueue.Reason.STAYED_THIN,
                queue.outcome().getReason());
        int cycle = h.store.loadRecord().getCycle();

        String id = queue.addPriority("nachrecherche-e1", "research", "Alpha Förderung Nachweis", "Nachrecherche");
        assertTrue("the follow-up research runs bounded", queue.runOnly(Collections.singletonList(id)));
        h.completeAll(5);

        assertEquals(2, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, h.outcomes.get(1).getReason());
        assertFalse(queue.isRunning());
        assertEquals("a bounded run is no further cycle", cycle, h.store.loadRecord().getCycle());
        SearchPlanQueue.Outcome now = queue.outcome();
        assertNotEquals("the follow-up's sources came in after the thin verdict", SearchPlanQueue.Reason.STAYED_THIN,
                now.getReason());
        assertFalse(now.text(), now.text().contains("/research-book-gaps"));
    }
}
