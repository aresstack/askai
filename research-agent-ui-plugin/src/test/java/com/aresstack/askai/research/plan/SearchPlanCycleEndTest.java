package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.agent.ResearchAgentSessionGateAccess;
import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.host.ResearchRuntimeSettings;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The search plan's one rule for "covered" (its sources and no finding in the last cycle check), its honest lines
 * mid-cycle and at the boundaries where it goes on, its bounded deepening of a node that stays thin once every node
 * has its sources, and the gate message built from its outcome.
 */
public class SearchPlanCycleEndTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private PlanQueueHarness h;

    /** The plan's passage bar: a node is researched until 16 distinct passages. */
    private static final CoverageQuality BAR = new CoverageQuality(16, 0.0, Collections.<String>emptyList());

    @Before
    public void setUp() throws Exception {
        h = new PlanQueueHarness(temp.newFolder("project"));
    }

    /** Two nodes whose base queries bring each its two sources from two domains. */
    private void alphaAndBeta() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
    }

    /** Two sources from two domains per node, four queries per node and cycle, a safety cap of 20 cycles. */
    private static SearchPlanCoverage.Caps caps() {
        return new SearchPlanCoverage.Caps(2, 4, 0, 20);
    }

    /** Alpha stays at 15 distinct passages (thin by the bar), Beta has 20, in every cycle up to {@code cycles}. */
    private void alphaStaysThin(int cycles) {
        for (int cycle = 1; cycle <= cycles; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 15),
                    PlanQueueHarness.ok("b", 20)));
        }
    }

    // ---- 1. the mid-cycle line ----------------------------------------------------------------------

    @Test
    public void theMidCycleLineClaimsNoCoverageAndNamesTheCheckAtTheEndOfTheCycle() {
        String de = SearchPlanQueue.allCoveredLine(true, 5, 48);
        assertEquals("Alle 5 Themen haben Quellen, 48 Quellen gelesen. Ob die Belege je Thema reichen, prüft der"
                + " Suchplan am Ende dieses Zyklus; danach sucht er nur zu Themen mit zu dünnen Belegen weiter oder"
                + " endet. Wer jetzt abschließen will: /stop-search-plan, dann /finish-sources.", de);
        assertEquals("Das Thema hat Quellen, 1 Quelle gelesen. Ob die Belege reichen, prüft der Suchplan am Ende"
                + " dieses Zyklus; danach sucht er nur bei zu dünnen Belegen weiter oder endet. Wer jetzt abschließen"
                + " will: /stop-search-plan, dann /finish-sources.", SearchPlanQueue.allCoveredLine(true, 1, 1));
        String en = SearchPlanQueue.allCoveredLine(false, 5, 48);
        assertEquals("All 5 themes have sources, 48 sources read. Whether the evidence per theme is enough, the search"
                + " plan checks at the end of this research cycle; then it searches on only for themes with thin"
                + " evidence, or ends. To finish now: /stop-search-plan, then /finish-sources.", en);
        for (String line : Arrays.asList(de, en, SearchPlanQueue.allCoveredLine(true, 1, 1),
                SearchPlanQueue.allCoveredLine(false, 1, 1))) {
            assertFalse(line, line.contains("abgedeckt"));
            assertFalse(line, line.contains("covered"));
        }
    }

    // ---- 2. one rule ---------------------------------------------------------------------------------

    @Test
    public void theOneRuleIsItsSourcesAndNoFindingInTheLastCycleCheck() {
        SearchPlanCoverage.NodeCoverage sourced = new SearchPlanCoverage.NodeCoverage("a",
                SearchPlanCoverage.State.COVERED, new HashSet<String>(Arrays.asList("a1", "a2")),
                new HashSet<String>(Arrays.asList("a1.example", "a2.example")), 1, true);
        SearchPlanCoverage.NodeCoverage short_ = new SearchPlanCoverage.NodeCoverage("b",
                SearchPlanCoverage.State.EXHAUSTED, new HashSet<String>(Collections.singletonList("b1")),
                new HashSet<String>(Collections.singletonList("b1.example")), 1, false);
        EvidenceGaps.Gaps weakA = weak("a");
        assertFalse("a WEAK finding uncovers a node with 26 sources", SearchPlanCoverage.covered(sourced, weakA));
        assertTrue(SearchPlanCoverage.covered(sourced, EvidenceGaps.Gaps.NONE));
        assertTrue("no check yet", SearchPlanCoverage.covered(sourced, null));
        assertTrue("a finding of another node", SearchPlanCoverage.covered(sourced, weak("b")));
        assertFalse(SearchPlanCoverage.covered(short_, EvidenceGaps.Gaps.NONE));
        assertFalse(SearchPlanCoverage.covered(null, EvidenceGaps.Gaps.NONE));
    }

    @Test
    public void aNodeWithItsSourcesAndAWeakFindingIsUncoveredForTheNextCycleTheOutcomeAndTheGateAlike()
            throws Exception {
        alphaAndBeta();
        alphaStaysThin(1);
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete(); // Alpha: its sources
        h.complete(); // Beta: its sources; the boundary finds Alpha WEAK
        assertEquals(1, h.plannerRequests.size());
        ConceptQueryPlan.Request next = h.plannerRequests.get(0);
        assertEquals("the next cycle researches the WEAK node only", 1, next.getNodes().size());
        assertEquals("a", next.getNodes().get(0).getId());
        assertEquals(1, h.cycleChecks.size());
        assertEquals(1, h.cycleChecks.get(0).getCovered());
        assertEquals(Collections.singletonMap("Alpha", SearchPlanQueue.CycleCheck.Kind.THIN_EVIDENCE),
                h.cycleChecks.get(0).getOpen());

        h.complete();
        h.complete(); // the third planned query of cycle 2 runs: the user stops it
        h.stopDuringSearch();
        assertFalse(queue.isRunning());
        assertTrue(h.outcomes.isEmpty());
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(Collections.singletonList("Alpha"), outcome.getUncovered());
        assertEquals(Collections.singletonList("Alpha"), outcome.getWeak());
        assertEquals(Collections.singletonMap("Alpha", "15 distinct passages, threshold 16"), outcome.getThin());
        assertEquals(SearchPlanQueue.Reason.BUDGET, outcome.getReason());
        assertEquals("1 node has its sources, but its evidence is thin at the last cycle check: Alpha (15 distinct"
                + " passages, threshold 16). 1 planned query has not run (the search plan was stopped). Request"
                + " changes to search for them, or approve the sources as they are.",
                ResearchAgentSessionGateAccess.gate(outcome, h.pending()));

        // the node itself has its sources: only the finding of the cycle check uncovers it
        Map<String, SearchPlanEntry> all = h.store.loadEntries();
        Map<String, SearchPlanCoverage.NodeCoverage> coverage = SearchPlanCoverage.of(h.store.loadRecord(),
                all.values(), caps(), sourcesOf());
        assertTrue(coverage.get("a").hasItsSources());
        assertFalse(SearchPlanCoverage.covered(coverage.get("a"), weak("a")));
        assertTrue(SearchPlanCoverage.covered(coverage.get("a"), EvidenceGaps.Gaps.NONE));
    }

    @Test
    public void withoutAFindingEveryNodeWithItsSourcesIsCoveredEverywhereAndThePlanEnds() throws Exception {
        alphaAndBeta();
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 20),
                PlanQueueHarness.ok("b", 20)));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete();
        assertTrue("no node to deepen: no next cycle", h.plannerRequests.isEmpty());
        assertTrue(h.cycleChecks.isEmpty());
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        assertTrue(h.outcomes.get(0).getUncovered().isEmpty());
        assertTrue(h.outcomes.get(0).getThin().isEmpty());
        assertEquals(SearchPlanQueue.Reason.COVERED, queue.outcome().getReason());
        assertNull("nothing to say at the gate", ResearchAgentSessionGateAccess.gate(queue.outcome(), h.pending()));
        SearchPlanRecord record = h.store.loadRecord();
        Map<String, SearchPlanEntry> all = h.store.loadEntries();
        assertNull(SearchPlanCycles.nextCycleRequest(record, all.values(),
                SearchPlanCoverage.of(record, all.values(), caps(), sourcesOf()), caps(), EvidenceGaps.Gaps.NONE));
    }

    @Test
    public void theStallRuleAsksTheSameRuleWhetherEveryNodeIsCovered() throws Exception {
        alphaAndBeta();
        alphaStaysThin(2); // cycle 2 brings no new source: the stall rule ends the plan at its boundary
        h.queue(caps().withIdleCycles(1), BAR).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        assertEquals("Alpha has its sources but a WEAK finding: not every node is covered",
                SearchPlanQueue.Reason.STALLED, h.outcomes.get(0).getReason());
        assertEquals(Collections.singletonList("Alpha"), h.outcomes.get(0).getUncovered());
    }

    @Test
    public void underTheStallRuleEveryNodeWithItsSourcesAndNoFindingIsCovered() throws Exception {
        alphaAndBeta();
        alphaStaysThin(1);
        h.analyses.put(2, PlanQueueHarness.analysis("snap-2", PlanQueueHarness.ok("a", 16),
                PlanQueueHarness.ok("b", 20))); // cycle 2 found no new source, but Alpha's passages reach the bar
        h.queue(caps().withIdleCycles(1), BAR).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
    }

    // ---- 3. the boundary line ------------------------------------------------------------------------

    @Test
    public void whereThePlanGoesOnTheListenerGetsTheOpenNodesWithTheirKindAndTheDeepeningCount() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen"),
                PlanQueueHarness.node("c", "Gamma", "Gamma Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Collections.singletonList("b1")); // one source: Beta lacks its sources
        h.found("Gamma Grundlagen", Arrays.asList("c1", "c2"));
        h.found(PlanQueueHarness.cycleQuery("Beta Grundlagen", 2, 1), Collections.singletonList("b2"));
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 15),
                new EvidenceGaps.NodeEvidence("b", EvidenceGaps.Status.THIN, 1, 1, 1,
                        Collections.<String>emptyList()), PlanQueueHarness.ok("c", 20)));
        h.analyses.put(2, PlanQueueHarness.analysis("snap-2", PlanQueueHarness.ok("a", 15),
                PlanQueueHarness.ok("b", 18), PlanQueueHarness.ok("c", 20)));
        h.analyses.put(3, PlanQueueHarness.analysis("snap-3", PlanQueueHarness.ok("a", 16),
                PlanQueueHarness.ok("b", 18), PlanQueueHarness.ok("c", 20)));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.completeAll(3); // cycle 1

        assertEquals(1, h.cycleChecks.size());
        SearchPlanQueue.CycleCheck first = h.cycleChecks.get(0);
        assertEquals(1, first.getCycle());
        assertEquals(3, first.getNodes());
        assertEquals(1, first.getCovered());
        Map<String, SearchPlanQueue.CycleCheck.Kind> open =
                new LinkedHashMap<String, SearchPlanQueue.CycleCheck.Kind>();
        open.put("Alpha", SearchPlanQueue.CycleCheck.Kind.THIN_EVIDENCE);
        open.put("Beta", SearchPlanQueue.CycleCheck.Kind.FEW_SOURCES);
        assertEquals(open, first.getOpen());
        assertEquals("not every node has its sources: no deepening yet", -1, first.getDeepeningDone());
        assertEquals(3, first.getDeepeningLimit());
        assertEquals("Zyklus 1 geprüft: 1 von 3 Themen abgedeckt. Der Suchplan forscht in Zyklus 2 weiter zu: Alpha"
                + " (Belege zu dünn), Beta (zu wenige Quellen).", SearchPlanQueue.cycleGoesOnLine(true, first));
        assertEquals("Research cycle 1 checked: 1 of 3 themes covered. The search plan goes on in cycle 2 for: Alpha"
                + " (thin evidence), Beta (too few sources).", SearchPlanQueue.cycleGoesOnLine(false, first));
        assertEquals(0, h.store.loadRecord().getSourcedSinceCycle());

        h.completeAll(6); // cycle 2: Beta gets its second source and domain; every node has its sources
        assertEquals(2, h.cycleChecks.size());
        SearchPlanQueue.CycleCheck second = h.cycleChecks.get(1);
        assertEquals(Collections.singletonMap("Alpha", SearchPlanQueue.CycleCheck.Kind.THIN_EVIDENCE),
                second.getOpen());
        assertEquals(0, second.getDeepeningDone());
        assertEquals(2, h.store.loadRecord().getSourcedSinceCycle());
        assertEquals("Zyklus 2 geprüft: 2 von 3 Themen abgedeckt. Der Suchplan forscht in Zyklus 3 weiter zu: Alpha"
                + " (Belege zu dünn). Vertiefung 1 von 3.", SearchPlanQueue.cycleGoesOnLine(true, second));
        assertEquals("Research cycle 2 checked: 2 of 3 themes covered. The search plan goes on in cycle 3 for: Alpha"
                + " (thin evidence). Deepening 1 of 3.", SearchPlanQueue.cycleGoesOnLine(false, second));

        h.completeAll(10); // cycle 3: Alpha reaches the bar, the plan ends
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        assertEquals("no boundary line where the plan ends", 2, h.cycleChecks.size());
    }

    // ---- 4. and 5. bounded deepening -----------------------------------------------------------------

    @Test
    public void aNodeThatStaysThinEndsThePlanByItselfAfterTheBoundedFurtherCycles() throws Exception {
        alphaAndBeta();
        alphaStaysThin(4);
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.completeAll(40);

        assertEquals(3, h.plannerRequests.size());
        assertEquals(Arrays.asList(2, 3, 4), Arrays.asList(h.plannerRequests.get(0).getCycle(),
                h.plannerRequests.get(1).getCycle(), h.plannerRequests.get(2).getCycle()));
        assertEquals(3, h.cycleChecks.size());
        for (int i = 0; i < 3; i++) {
            assertEquals(i, h.cycleChecks.get(i).getDeepeningDone());
            assertTrue(SearchPlanQueue.cycleGoesOnLine(false, h.cycleChecks.get(i)),
                    SearchPlanQueue.cycleGoesOnLine(false, h.cycleChecks.get(i))
                            .endsWith(" Deepening " + (i + 1) + " of 3."));
        }
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, outcome.getReason());
        assertEquals(3, outcome.getDeepeningCycles());
        assertEquals("Search plan finished: every node has its sources, but 1 node stayed thin by the evidence"
                + " threshold after 3 further research cycles: Alpha (15 distinct passages, threshold 16). The book run"
                + " lists its open questions; /research-book-gaps researches them in a targeted way (4 sources from 4"
                + " domains, 11 queries run in 4 research cycles).", outcome.text());
        assertTrue(outcome.report(), outcome.report().contains("Reason: stayed_thin"));
        assertEquals(4, h.store.loadRecord().getCycle());
        assertEquals(1, h.store.loadRecord().getSourcedSinceCycle());

        // the gate after the end says that the evidence stayed thin, and what to do
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, queue.outcome().getReason());
        assertEquals("Evidence stayed thin after 3 further research cycles for 1 node: Alpha (15 distinct passages,"
                + " threshold 16). The book run lists its open questions; /research-book-gaps researches them."
                + " Approve the sources, or request changes naming the searches you want run.",
                ResearchAgentSessionGateAccess.gate(queue.outcome(), h.pending()));
    }

    @Test
    public void withNoDeepeningThePlanEndsAtTheFirstBoundaryAtWhichEveryNodeHasItsSources() throws Exception {
        alphaAndBeta();
        alphaStaysThin(1);
        h.queue(caps().withDeepeningCycles(0), BAR).run();
        h.completeAll(10);
        assertTrue(h.plannerRequests.isEmpty());
        assertTrue(h.cycleChecks.isEmpty());
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(0).getReason());
        assertEquals("Search plan finished: every node has its sources, but 1 node stayed thin by the evidence"
                + " threshold with no further research cycle: Alpha (15 distinct passages, threshold 16). The book run"
                + " lists its open questions; /research-book-gaps researches them in a targeted way (4 sources from 4"
                + " domains, 2 queries run in 1 research cycle).", h.outcomes.get(0).text());
    }

    @Test
    public void aNodeThatReachesTheThresholdAtTheSecondFurtherBoundaryEndsThePlanEarlierCovered() throws Exception {
        alphaAndBeta();
        alphaStaysThin(2);
        h.analyses.put(3, PlanQueueHarness.analysis("snap-3", PlanQueueHarness.ok("a", 16),
                PlanQueueHarness.ok("b", 20)));
        h.queue(caps().withDeepeningCycles(3), BAR).run();
        h.completeAll(40);
        assertEquals(2, h.plannerRequests.size());
        assertEquals(2, h.cycleChecks.size());
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        assertTrue(h.outcomes.get(0).text(), h.outcomes.get(0).text().startsWith(
                "Search plan finished: all 2 nodes are covered (4 sources from 4 domains, 8 queries run in 3 research"
                        + " cycles)."));
    }

    @Test
    public void theBoundOfDeepeningComesBeforeTheStallWhenBothMeetAtOneBoundary() throws Exception {
        alphaAndBeta();
        alphaStaysThin(2);
        // cycle 2's Alpha queries find nothing: one idle cycle is the stall, one further cycle is the bound
        h.queue(caps().withIdleCycles(1).withDeepeningCycles(1), BAR).run();
        h.completeAll(10);
        assertEquals(1, h.plannerRequests.size());
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(0).getReason());
        assertTrue(h.outcomes.get(0).text(), h.outcomes.get(0).text().contains(
                "stayed thin by the evidence threshold after 1 further research cycle: Alpha (15 distinct passages,"
                        + " threshold 16)."));
    }

    @Test
    public void theBoundOfDeepeningComesBeforeTheSafetyCapWhenBothMeetAtOneBoundary() throws Exception {
        alphaAndBeta();
        alphaStaysThin(2);
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 2).withDeepeningCycles(1), BAR).run();
        h.completeAll(10);
        assertEquals(1, h.plannerRequests.size());
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(0).getReason());
        assertEquals(1, h.outcomes.get(0).getDeepeningCycles());
    }

    @Test
    public void aNodeTheConceptAddsAfterTheBoundGetsItsOwnFurtherCycles() throws Exception {
        alphaAndBeta();
        for (int cycle = 1; cycle <= 3; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 15),
                    PlanQueueHarness.ok("b", 20), PlanQueueHarness.ok("c", 5)));
        }
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(1), BAR);
        queue.run();
        h.completeAll(10);
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(0).getReason());
        assertEquals(2, h.store.loadRecord().getCycle());
        assertEquals(1, h.store.loadRecord().getSourcedSinceCycle());

        // the concept gains Gamma; its base query brings its sources at once, its evidence is thin
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen"),
                PlanQueueHarness.node("c", "Gamma", "Gamma Grundlagen")), new HashMap<String, List<String>>());
        h.found("Gamma Grundlagen", Arrays.asList("c1", "c2"));
        assertEquals("the merge that adds a node starts the count anew", 0,
                h.store.loadRecord().getSourcedSinceCycle());
        queue.run();
        h.completeAll(20);
        assertEquals("Gamma gets a further cycle instead of an end on Alpha's cycles", 2, h.plannerRequests.size());
        SearchPlanQueue.CycleCheck check = h.cycleChecks.get(h.cycleChecks.size() - 1);
        assertEquals(2, check.getCycle());
        assertEquals(0, check.getDeepeningDone());
        assertTrue(SearchPlanQueue.cycleGoesOnLine(false, check),
                SearchPlanQueue.cycleGoesOnLine(false, check).endsWith(" Deepening 1 of 1."));
        assertEquals(2, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(1).getReason());
        assertTrue(h.outcomes.get(1).text(), h.outcomes.get(1).text().contains(
                "after 1 further research cycle: Alpha (15 distinct passages, threshold 16), Gamma (5 distinct"
                        + " passages, threshold 16)."));
        assertEquals(3, h.store.loadRecord().getCycle());
        assertEquals(2, h.store.loadRecord().getSourcedSinceCycle());
    }

    // ---- 6. the user's own searches ------------------------------------------------------------------

    @Test
    public void theUsersOwnSearchesNeverCountAsAFurtherCycle() throws Exception {
        alphaAndBeta();
        alphaStaysThin(2);
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(1), BAR);
        queue.run(); // Alpha's base query runs
        queue.add("a", "Alpha eigene Suche");
        queue.addPriority("research", "Alpha Wunsch des Nutzers");
        for (int i = 0; i < 4; i++) {
            h.complete(); // Alpha's base query, the priority entry, Beta's base query and the user's entry: cycle 1
        }
        assertTrue("cycle 2 runs", h.searching());
        assertTrue(h.searched.containsAll(Arrays.asList("Alpha eigene Suche", "Alpha Wunsch des Nutzers")));
        assertEquals(2, h.store.loadRecord().getCycle());
        assertEquals(1, h.store.loadRecord().getSourcedSinceCycle());
        assertEquals(1, h.plannerRequests.size());

        // in cycle 2 the user searches again: still cycle 2, the bound of one further cycle is reached at its end
        queue.add("a", "Alpha zweite eigene Suche");
        queue.addPriority("research", "Alpha zweiter Wunsch");
        h.completeAll(10);
        assertTrue(h.searched.containsAll(Arrays.asList("Alpha zweite eigene Suche", "Alpha zweiter Wunsch")));
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(0).getReason());
        assertEquals(1, h.outcomes.get(0).getDeepeningCycles());
        assertTrue(h.outcomes.get(0).text(), h.outcomes.get(0).text().contains(
                "stayed thin by the evidence threshold after 1 further research cycle: Alpha (15 distinct passages,"
                        + " threshold 16)."));
        assertEquals(2, h.store.loadRecord().getCycle());

        // after the end, a run of only the user's priority search ("Request changes") is no further cycle either
        queue.addPriority("research", "Alpha dritter Wunsch");
        queue.run();
        h.completeAll(10);
        assertEquals("Alpha dritter Wunsch", h.searched.get(h.searched.size() - 1));
        assertEquals(2, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(1).getReason());
        assertEquals(1, h.outcomes.get(1).getDeepeningCycles());
        assertEquals("no planner was asked for another cycle", 1, h.plannerRequests.size());
        assertEquals(2, h.store.loadRecord().getCycle());
        assertEquals(1, h.store.loadRecord().getSourcedSinceCycle());
    }

    @Test
    public void aSearchAfterTheThinEndLiftsThatEndForTheGateAlsoWhenTheRunStopsBeforeItsBoundary() throws Exception {
        alphaAndBeta();
        alphaStaysThin(2);
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(1), BAR);
        queue.run();
        h.completeAll(20);
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(0).getReason());
        assertEquals("while nothing ran since, the gate reads the thin end", SearchPlanQueue.Reason.STAYED_THIN,
                queue.outcome().getReason());
        String thinEnd = ResearchAgentSessionGateAccess.gate(queue.outcome(), h.pending());
        assertTrue(thinEnd, thinEnd.startsWith("Evidence stayed thin after 1 further research cycle for 1 node:"));

        // the user starts the plan again for a search of their own and stops it before the cycle boundary
        queue.add("a", "Alpha eigene Suche");
        queue.run();
        assertTrue(h.searching());
        h.stopDuringSearch();
        assertFalse(queue.isRunning());
        assertEquals("a stop has no end line", 1, h.outcomes.size());

        SearchPlanQueue.Outcome now = queue.outcome();
        assertNotEquals("a search ran after the thin end: its verdict no longer holds",
                SearchPlanQueue.Reason.STAYED_THIN, now.getReason());
        String gate = ResearchAgentSessionGateAccess.gate(now, h.pending());
        assertFalse(gate, gate.contains("stayed thin"));
        assertFalse(gate, gate.contains("/research-book-gaps"));
        assertTrue(gate, gate.startsWith("1 node has its sources, but its evidence is thin at the last cycle check:"
                + " Alpha (15 distinct passages, threshold 16)."));
    }

    // ---- 7. the record field -------------------------------------------------------------------------

    @Test
    public void sourcedSinceCycleSurvivesTheRecordJsonEveryRebuildAndOldFilesLoadAsUnset() throws Exception {
        List<SearchPlanRecord.Node> nodes = Collections.singletonList(
                new SearchPlanRecord.Node(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"), true));
        SearchPlanRecord record = new SearchPlanRecord("research", 1, "de", nodes, Arrays.asList("e1"),
                Collections.<String>emptyList(), 3, 2);
        assertEquals(2, SearchPlanRecord.fromJson(record.toJson()).getSourcedSinceCycle());
        assertEquals(3, SearchPlanRecord.fromJson(record.toJson()).getCycle());
        assertEquals(2, record.withOrder(Arrays.asList("e1", "e2"), Collections.<String>emptyList())
                .getSourcedSinceCycle());
        assertEquals(2, record.nextCycle(Collections.singletonList("e3")).getSourcedSinceCycle());
        assertEquals(4, record.nextCycle(Collections.singletonList("e3")).getCycle());
        SearchPlanRecord unset = record.withSourcedSinceCycle(0);
        assertEquals(0, unset.getSourcedSinceCycle());
        assertFalse(unset.toJson(), unset.toJson().contains("sourcedSinceCycle"));
        assertEquals(0, SearchPlanRecord.fromJson(unset.toJson()).getSourcedSinceCycle());
        String oldFile = "{\"version\": 1, \"phase\": \"research\", \"conceptRevision\": 1, \"language\": \"de\","
                + " \"nodes\": [{\"id\": \"a\", \"label\": \"Alpha\", \"path\": [\"Alpha\"], \"parentId\": \"\","
                + " \"baseQuery\": \"Alpha Grundlagen\", \"active\": true}], \"order\": [\"e1\"], \"priority\": [],"
                + " \"cycle\": 2}";
        SearchPlanRecord old = SearchPlanRecord.fromJson(oldFile);
        assertEquals(0, old.getSourcedSinceCycle());
        assertEquals(2, old.getCycle());
        // another START_RESEARCH with the same nodes keeps it
        SearchPlanMerger.Result merged = SearchPlanMerger.merge(record, new HashMap<String, SearchPlanEntry>(),
                "research", 2, "de", Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen")),
                new HashMap<String, List<String>>(), SearchPlanQueue.ids(), 5L);
        assertEquals(2, merged.getRecord().getSourcedSinceCycle());
        assertEquals(3, merged.getRecord().getCycle());
        // a merge that adds a node, activates one again or gives one a new base query starts the count anew
        SearchPlanMerger.Result grown = SearchPlanMerger.merge(record, new HashMap<String, SearchPlanEntry>(),
                "research", 2, "de", Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                        PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")),
                new HashMap<String, List<String>>(), SearchPlanQueue.ids(), 5L);
        assertEquals(0, grown.getRecord().getSourcedSinceCycle());
        assertEquals(3, grown.getRecord().getCycle());
        SearchPlanMerger.Result renamed = SearchPlanMerger.merge(record, new HashMap<String, SearchPlanEntry>(),
                "research", 2, "de", Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Geschichte")),
                new HashMap<String, List<String>>(), SearchPlanQueue.ids(), 5L);
        assertEquals(0, renamed.getRecord().getSourcedSinceCycle());
    }

    @Test
    public void aNewQueueOnTheSameStoreCountsOnFromTheStoredCycle() throws Exception {
        alphaAndBeta();
        alphaStaysThin(3);
        SearchPlanQueue first = h.queue(caps().withDeepeningCycles(2), BAR);
        first.run();
        h.completeAll(2); // cycle 1; its boundary starts cycle 2
        assertEquals(2, h.store.loadRecord().getCycle());
        h.autoAnswer = false;
        h.completeAll(10); // cycle 2 ends; its boundary waits for the planner
        assertTrue(first.isReplanning());
        first.stop(); // the app ends while the planner writes cycle 3
        assertEquals(2, h.store.loadRecord().getCycle());
        assertEquals(1, h.store.loadRecord().getSourcedSinceCycle());

        h.autoAnswer = true;
        SearchPlanQueue second = h.queue(caps().withDeepeningCycles(2), BAR); // the reopened session
        second.run();
        SearchPlanQueue.CycleCheck reopened = h.cycleChecks.get(h.cycleChecks.size() - 1);
        assertEquals(2, reopened.getCycle());
        assertEquals("the further cycle before the restart counts", 1, reopened.getDeepeningDone());
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, h.outcomes.get(0).getReason());
        assertEquals(2, h.outcomes.get(0).getDeepeningCycles());
        assertEquals(3, h.store.loadRecord().getCycle());
    }

    // ---- 8. caps without the setting -----------------------------------------------------------------

    @Test
    public void capsWithoutTheSettingKeepTheUnboundedDeepening() throws Exception {
        SearchPlanCoverage.Caps plain = new SearchPlanCoverage.Caps(2, 4, 0, 4);
        assertEquals(-1, plain.getDeepeningCycles());
        assertEquals(-1, plain.withIdleCycles(2).withPreferenceQueries(1).getDeepeningCycles());
        assertEquals(3, plain.withDeepeningCycles(3).withIdleCycles(2).withPreferenceQueries(1)
                .getDeepeningCycles());
        assertEquals(-1, plain.withDeepeningCycles(-5).getDeepeningCycles());
        assertEquals(0, plain.withDeepeningCycles(0).getDeepeningCycles());
        assertEquals("the app's setting defaults to three", ResearchRuntimeSettings.DEFAULT_PLAN_DEEPENING_CYCLES,
                ResearchRuntimeSettings.loadSearchPlanCaps(null).getDeepeningCycles());
        assertEquals(3, ResearchRuntimeSettings.DEFAULT_PLAN_DEEPENING_CYCLES);

        alphaAndBeta();
        alphaStaysThin(4);
        h.queue(plain, BAR).run();
        h.completeAll(40);
        assertEquals("the plan deepens until its safety cap", 3, h.plannerRequests.size());
        assertEquals(SearchPlanQueue.Reason.BUDGET, h.outcomes.get(0).getReason());
        assertEquals(Collections.singletonList("Alpha"), h.outcomes.get(0).getUncovered());
        assertEquals(3, h.outcomes.get(0).getDeepeningCycles());
    }

    // ---- 9. the gate message -------------------------------------------------------------------------

    @Test
    public void theGateNamesThinNodesNodesWithoutSourcesAndTheHeldSuggestionsNeutrally() {
        Map<String, String> thin = Collections.singletonMap("Entstehung", "15 distinct passages, threshold 16");
        assertEquals("1 node has its sources, but its evidence is thin at the last cycle check: Entstehung (15"
                        + " distinct passages, threshold 16). Approve the sources, or request changes naming the"
                        + " searches you want run.",
                ResearchAgentSessionGateAccess.gate(Collections.singletonList("Entstehung"), thin, -1, 0,
                        Collections.<String>emptyList()));
        assertEquals("Evidence stayed thin after 3 further research cycles for 1 node: Entstehung (15 distinct"
                        + " passages, threshold 16). The book run lists its open questions; /research-book-gaps"
                        + " researches them. Approve the sources, or request changes naming the searches you want run.",
                ResearchAgentSessionGateAccess.gate(Collections.singletonList("Entstehung"), thin, 3, 0,
                        Collections.<String>emptyList()));
        Map<String, String> two = new LinkedHashMap<String, String>();
        two.put("Alpha", "15 distinct passages, threshold 16");
        two.put("Gamma", "THIN: 3 distinct passages from 2 sources");
        assertEquals("1 node has no covering sources yet: Beta. 2 nodes have their sources, but their evidence is"
                        + " thin at the last cycle check: Alpha (15 distinct passages, threshold 16), Gamma (THIN: 3"
                        + " distinct passages from 2 sources). Request changes to search for them, or approve the"
                        + " sources as they are.",
                ResearchAgentSessionGateAccess.gate(Arrays.asList("Alpha", "Beta", "Gamma"), two, -1, 0,
                        Collections.<String>emptyList()));
        assertEquals("1 further search the page workers suggested is kept for another research cycle and was not"
                        + " run: \"Alpha Kosten\". Approve the sources, or request changes naming the searches you want"
                        + " run.",
                ResearchAgentSessionGateAccess.gate(Collections.<String>emptyList(),
                        Collections.<String, String>emptyMap(), -1, 0, Collections.singletonList("Alpha Kosten")));
        assertEquals("2 planned queries have not run (the search plan was stopped). 4 further searches the page"
                        + " workers suggested are kept for another research cycle and were not run: \"a\", \"b\", \"c\""
                        + " and 1 more. Request changes to search for them, or approve the sources as they are.",
                ResearchAgentSessionGateAccess.gate(Collections.<String>emptyList(),
                        Collections.<String, String>emptyMap(), -1, 2, Arrays.asList("a", "b", "c", "d")));
        assertNull(ResearchAgentSessionGateAccess.gate(Collections.<String>emptyList(),
                Collections.<String, String>emptyMap(), -1, 0, Collections.<String>emptyList()));
    }

    @Test
    public void aThinNodeByThePreferredShareOrAnAnalysisStatusIsNamedWithItsFinding() {
        CoverageQuality both = new CoverageQuality(16, 0.5, Collections.singletonList("dguv.de"));
        Map<String, Integer> vendor = Collections.singletonMap("vendor.example", 10);
        EvidenceGaps.Gaps gaps = EvidenceGaps.of(PlanQueueHarness.analysis("snap", new EvidenceGaps.NodeEvidence("a",
                        EvidenceGaps.Status.OK, 20, 15, 8, 8, Collections.<String>emptyList(), vendor),
                new EvidenceGaps.NodeEvidence("b", EvidenceGaps.Status.OK, 20, 15, 8, 8,
                        Collections.<String>emptyList(), Collections.singletonMap("dguv.de", 10)),
                new EvidenceGaps.NodeEvidence("c", EvidenceGaps.Status.REDUNDANT, 20, 4, 9,
                        Collections.<String>emptyList())),
                Arrays.asList("a", "b", "c"), Collections.<SearchPlanEntry>emptyList(),
                Collections.<String>emptyList(), 3, 3, both);
        assertEquals(15, gaps.getDistinctPassages("a"));
        assertEquals(-1, gaps.getDistinctPassages("x"));
        assertTrue(SearchPlanQueue.thinDetail(gaps, "a", both), SearchPlanQueue.thinDetail(gaps, "a", both)
                .startsWith("WEAK: only 15 distinct passages") && SearchPlanQueue.thinDetail(gaps, "a", both)
                .contains("from the preferred sources"));
        assertEquals("15 distinct passages, threshold 16", SearchPlanQueue.thinDetail(gaps, "b", both));
        assertEquals("REDUNDANT: 20 passages but only 4 distinct, from 9 sources",
                SearchPlanQueue.thinDetail(gaps, "c", both));
        assertEquals(-1, EvidenceGaps.Gaps.NONE.getDistinctPassages("a"));
    }

    private static EvidenceGaps.Gaps weak(String nodeId) {
        return new EvidenceGaps.Gaps("snap", Collections.singletonMap(nodeId,
                Collections.singletonList("WEAK: only 15 distinct passages, the plan researches a node until 16")),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.singletonList(nodeId), Collections.singletonMap(nodeId, 15));
    }

    /** The harness' domains as the coverage reads them. */
    private SearchPlanQueue.Sources sourcesOf() {
        return new SearchPlanQueue.Sources() {
            public List<String> acceptedBy(String requestId) {
                return Collections.emptyList();
            }

            public String of(String sourceId) {
                String domain = h.domains.get(sourceId);
                return domain == null ? sourceId + ".example" : domain;
            }
        };
    }
}
