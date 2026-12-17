package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.agent.ResearchAgentSessionGateAccess;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Replays the ends of two stored real plans, as data and without their source texts: the counts of accepted sources
 * and domains per node at each cycle boundary and what the analysis of the boundary said.
 * <ul>
 * <li>The Hanse plan: after cycle 1 every theme had its sources and the user was told "Alle 5 Themen sind
 * abgedeckt", although the cycle check then found two themes WEAK; the plan researched them for two more cycles, and
 * when the user stopped it in cycle 3 the gate said "no covering sources" of a theme with 26 sources.</li>
 * <li>The bkw1 plan: its first cycle never ended; 24 searches ran, all on the root, 82 planned searches still waited
 * when the user stopped it by hand.</li>
 * </ul>
 */
public class ObservedPlanEndReplayTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private PlanQueueHarness h;

    @Before
    public void setUp() throws Exception {
        h = new PlanQueueHarness(temp.newFolder("project"));
    }

    // ---- the Hanse plan ------------------------------------------------------------------------------

    private static final String ROOT = "Die Geschichte der Hanse";
    private static final String ORIGIN = "Entstehung und Organisation";
    private static final String TRADE = "Handelswege und Waren";
    private static final String TOWNS = "Städte und Kontore";
    private static final String DECLINE = "Niedergang der Hanse";
    private static final String ROOT_QUERY = "Geschichte der Hanse";
    private static final String ORIGIN_QUERY = "Entstehung Organisation Hanse";

    /** The plan's passage bar of that run: a node is researched until 16 distinct passages. */
    private static final CoverageQuality HANSE_BAR = new CoverageQuality(16, 0.0, Collections.<String>emptyList());

    /** Eight sources per node made a node "have its sources" in this replay; the run's other settings. */
    private static SearchPlanCoverage.Caps hanseCaps() {
        return new SearchPlanCoverage.Caps(8, 4, 0, 20).withIdleCycles(2).withDeepeningCycles(3);
    }

    /**
     * The plan of five themes, each its base query and one planned variant, and what every search accepted: at the
     * end of cycle 1 the themes hold 11/11, 11/10, 9/9, 9/9 and 8/8 sources/domains (48 sources); cycle 2 brings the
     * root to 20/20 and Entstehung to 19/15 (65 sources); cycle 3 Entstehung to 26/20.
     */
    private void hansePlan() throws Exception {
        Map<String, List<String>> queries = new LinkedHashMap<String, List<String>>();
        queries.put("n0", Arrays.asList(ROOT_QUERY, "Hanse Überblick Quellen"));
        queries.put("n1", Arrays.asList(ORIGIN_QUERY, "Hansetag Gründung Organisation"));
        queries.put("n2", Arrays.asList("Handelswege Waren Hanse", "Hanse Handelsgüter Routen"));
        queries.put("n3", Arrays.asList("Städte Kontore Hanse", "Hansestädte Kontore Brügge"));
        queries.put("n4", Arrays.asList("Niedergang Hanse", "Ende der Hanse Ursachen"));
        h.build(Arrays.asList(PlanQueueHarness.node("n0", ROOT, ROOT_QUERY),
                PlanQueueHarness.node("n1", ORIGIN, ORIGIN_QUERY),
                PlanQueueHarness.node("n2", TRADE, "Handelswege Waren Hanse"),
                PlanQueueHarness.node("n3", TOWNS, "Städte Kontore Hanse"),
                PlanQueueHarness.node("n4", DECLINE, "Niedergang Hanse")), queries);
        // cycle 1: every source on a domain of its own ("{id}.example"), but Entstehung's 11th shares one
        h.found(ROOT_QUERY, PlanQueueHarness.ids("r", 1, 8));
        h.found("Hanse Überblick Quellen", PlanQueueHarness.ids("r", 9, 11));
        h.found(ORIGIN_QUERY, PlanQueueHarness.ids("e", 1, 8));
        h.found("Hansetag Gründung Organisation", PlanQueueHarness.ids("e", 9, 11));
        h.domains.put("e11", "e10.example");
        h.found("Handelswege Waren Hanse", PlanQueueHarness.ids("h", 1, 8));
        h.found("Hanse Handelsgüter Routen", PlanQueueHarness.ids("h", 9, 9));
        h.found("Städte Kontore Hanse", PlanQueueHarness.ids("s", 1, 8));
        h.found("Hansestädte Kontore Brügge", PlanQueueHarness.ids("s", 9, 9));
        h.found("Niedergang Hanse", PlanQueueHarness.ids("g", 1, 8));
        // cycle 2 searched only the root and Entstehung: 9 new sources for the root, 8 on 5 new domains for Entstehung
        h.found(PlanQueueHarness.cycleQuery(ROOT_QUERY, 2, 1), PlanQueueHarness.ids("r", 12, 14));
        h.found(PlanQueueHarness.cycleQuery(ROOT_QUERY, 2, 2), PlanQueueHarness.ids("r", 15, 17));
        h.found(PlanQueueHarness.cycleQuery(ROOT_QUERY, 2, 3), PlanQueueHarness.ids("r", 18, 20));
        h.found(PlanQueueHarness.cycleQuery(ORIGIN_QUERY, 2, 1), PlanQueueHarness.ids("e", 12, 14));
        h.found(PlanQueueHarness.cycleQuery(ORIGIN_QUERY, 2, 2), PlanQueueHarness.ids("e", 15, 17));
        h.found(PlanQueueHarness.cycleQuery(ORIGIN_QUERY, 2, 3), PlanQueueHarness.ids("e", 18, 19));
        h.domains.put("e17", "e16.example");
        h.domains.put("e18", "e15.example");
        h.domains.put("e19", "e14.example");
        // cycle 3: 7 more sources for Entstehung on 5 new domains
        h.found(PlanQueueHarness.cycleQuery(ORIGIN_QUERY, 3, 1), PlanQueueHarness.ids("e", 20, 22));
        h.found(PlanQueueHarness.cycleQuery(ORIGIN_QUERY, 3, 2), PlanQueueHarness.ids("e", 23, 26));
        h.domains.put("e25", "e24.example");
        h.domains.put("e26", "e23.example");
        // the analysis of boundary 1 and of boundary 2, as the run logged them
        h.analyses.put(1, PlanQueueHarness.analysis("analysis-ba519544e1f8bf7c", PlanQueueHarness.ok("n0", 13),
                PlanQueueHarness.ok("n1", 11), PlanQueueHarness.ok("n2", 18), PlanQueueHarness.ok("n3", 17),
                PlanQueueHarness.ok("n4", 16)));
        h.analyses.put(2, PlanQueueHarness.analysis("analysis-2d3a351844381e38", PlanQueueHarness.ok("n0", 24),
                PlanQueueHarness.ok("n1", 15), PlanQueueHarness.ok("n2", 18), PlanQueueHarness.ok("n3", 17),
                PlanQueueHarness.ok("n4", 16)));
    }

    /** What boundary {@code cycle}'s analysis would say with Entstehung at {@code distinct} distinct passages. */
    private void boundary(int cycle, int distinct) {
        h.analyses.put(cycle, PlanQueueHarness.analysis("analysis-replay-" + cycle, PlanQueueHarness.ok("n0", 24),
                PlanQueueHarness.ok("n1", distinct), PlanQueueHarness.ok("n2", 18), PlanQueueHarness.ok("n3", 17),
                PlanQueueHarness.ok("n4", 16)));
    }

    /** Runs the Hanse plan up to the end of cycle 2; checks the lines of cycle 1 and of both boundaries. */
    private SearchPlanQueue hanseUpToCycleThree() throws Exception {
        hansePlan();
        SearchPlanQueue queue = h.queue(hanseCaps(), HANSE_BAR);
        queue.run();
        for (int i = 0; i < 9; i++) {
            h.complete(); // every search of cycle 1 but the last theme's variant
        }
        // cycle 1: every theme has its sources while the last search starts; the line says nothing of coverage
        assertEquals(1, h.store.loadRecord().getCycle());
        assertEquals(Collections.singletonList(Arrays.asList(5, 48)), h.coveredNotices);
        String told = SearchPlanQueue.allCoveredLine(true, 5, 48);
        assertEquals("Alle 5 Themen haben Quellen, 48 Quellen gelesen. Ob die Belege je Thema reichen, prüft der"
                + " Suchplan am Ende dieses Zyklus; danach sucht er nur zu Themen mit zu dünnen Belegen weiter oder"
                + " endet. Wer jetzt abschließen will: /stop-search-plan, dann /finish-sources.", told);
        assertFalse(told, told.contains("abgedeckt"));
        assertTrue(h.cycleChecks.isEmpty());

        h.complete(); // the end of cycle 1: the check finds the root and Entstehung WEAK
        assertEquals(1, h.cycleChecks.size());
        SearchPlanQueue.CycleCheck first = h.cycleChecks.get(0);
        assertEquals("Zyklus 1 geprüft: 3 von 5 Themen abgedeckt. Der Suchplan forscht in Zyklus 2 weiter zu: Die"
                + " Geschichte der Hanse (Belege zu dünn), Entstehung und Organisation (Belege zu dünn). Vertiefung 1"
                + " von 3.", SearchPlanQueue.cycleGoesOnLine(true, first));
        assertEquals("Research cycle 1 checked: 3 of 5 themes covered. The search plan goes on in cycle 2 for: Die"
                + " Geschichte der Hanse (thin evidence), Entstehung und Organisation (thin evidence). Deepening 1 of"
                + " 3.", SearchPlanQueue.cycleGoesOnLine(false, first));
        assertEquals("every theme had its sources at boundary 1", 1, h.store.loadRecord().getSourcedSinceCycle());
        assertEquals(Arrays.asList("n0", "n1"), nodesOf(h.plannerRequests.get(0)));

        for (int i = 0; i < 6; i++) {
            h.complete(); // cycle 2: three searches each for the root and Entstehung
        }
        assertEquals(65, SearchPlanCoverage.phaseSources(h.store.loadEntries().values()));
        Map<String, SearchPlanCoverage.NodeCoverage> coverage = coverage();
        assertEquals(20, coverage.get("n0").getSources().size());
        assertEquals(20, coverage.get("n0").getDomains().size());
        assertEquals(19, coverage.get("n1").getSources().size());
        assertEquals(15, coverage.get("n1").getDomains().size());
        assertEquals(2, h.cycleChecks.size());
        SearchPlanQueue.CycleCheck second = h.cycleChecks.get(1);
        assertEquals("Zyklus 2 geprüft: 4 von 5 Themen abgedeckt. Der Suchplan forscht in Zyklus 3 weiter zu:"
                + " Entstehung und Organisation (Belege zu dünn). Vertiefung 2 von 3.",
                SearchPlanQueue.cycleGoesOnLine(true, second));
        assertEquals("Research cycle 2 checked: 4 of 5 themes covered. The search plan goes on in cycle 3 for:"
                + " Entstehung und Organisation (thin evidence). Deepening 2 of 3.",
                SearchPlanQueue.cycleGoesOnLine(false, second));
        assertEquals(Collections.singletonList("n1"), nodesOf(h.plannerRequests.get(1)));
        assertEquals(1, h.coveredNotices.size());
        assertTrue(h.outcomes.isEmpty());
        return queue;
    }

    @Test
    public void ifEntstehungStaysAtFifteenTheHansePlanEndsByItselfAfterCycleFour() throws Exception {
        hanseUpToCycleThree();
        boundary(3, 15);
        boundary(4, 15);
        h.found(PlanQueueHarness.cycleQuery(ORIGIN_QUERY, 4, 1), PlanQueueHarness.ids("e", 27, 28));
        h.domains.put("e27", "e22.example");
        h.domains.put("e28", "e21.example");
        h.completeAll(3); // cycle 3
        assertEquals(26, coverage().get("n1").getSources().size());
        assertEquals(20, coverage().get("n1").getDomains().size());
        assertEquals(3, h.cycleChecks.size());
        assertEquals("Zyklus 3 geprüft: 4 von 5 Themen abgedeckt. Der Suchplan forscht in Zyklus 4 weiter zu:"
                + " Entstehung und Organisation (Belege zu dünn). Vertiefung 3 von 3.",
                SearchPlanQueue.cycleGoesOnLine(true, h.cycleChecks.get(2)));
        h.completeAll(10); // cycle 4: still 15 distinct passages at its boundary
        assertEquals("no line where the plan ends", 3, h.cycleChecks.size());
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, outcome.getReason());
        assertEquals("Search plan finished: every node has its sources, but 1 node stayed thin by the evidence"
                + " threshold after 3 further research cycles: Entstehung und Organisation (15 distinct passages,"
                + " threshold 16). The book run lists its open questions; /research-book-gaps researches them in a"
                + " targeted way (74 sources from 66 domains, 22 queries run in 4 research cycles).", outcome.text());
        assertEquals("cycles 2 to 4 were planned, no fifth", 3, h.plannerRequests.size());
    }

    @Test
    public void ifEntstehungReachesSixteenAtTheThirdBoundaryTheHansePlanEndsThereCovered() throws Exception {
        hanseUpToCycleThree();
        boundary(3, 16);
        h.completeAll(10);
        assertEquals(2, h.cycleChecks.size());
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        assertTrue(h.outcomes.get(0).text(), h.outcomes.get(0).text().startsWith("Search plan finished: all 5 nodes"
                + " are covered (72 sources from 66 domains, 19 queries run in 3 research cycles)."));
        assertEquals(3, h.store.loadRecord().getCycle());
    }

    /** What happened: the user stopped the plan during cycle 3, with 101 searches of the page workers held. */
    @Test
    public void whenTheUserStopsTheHansePlanInCycleThreeTheGateNamesEntstehungThinAtTheLastCheck() throws Exception {
        SearchPlanQueue queue = hanseUpToCycleThree();
        h.complete();
        h.complete(); // Entstehung's first two searches of cycle 3: 26 sources from 20 domains
        assertEquals(26, coverage().get("n1").getSources().size());
        assertEquals(20, coverage().get("n1").getDomains().size());
        List<String> held = new ArrayList<String>(h.holdSuggestions("n0", ROOT, 60));
        held.addAll(h.holdSuggestions("n1", ORIGIN, 41));
        h.stopDuringSearch(); // the third search of cycle 3 goes back to pending

        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(Collections.singletonList(ORIGIN), outcome.getUncovered());
        assertEquals(101, outcome.getUnsearched());
        String gate = ResearchAgentSessionGateAccess.gate(outcome, h.pending());
        assertEquals("1 node has its sources, but its evidence is thin at the last cycle check: Entstehung und"
                + " Organisation (15 distinct passages, threshold 16). 1 planned query has not run (the search plan was"
                + " stopped). 101 further searches the page workers suggested are kept for another research cycle and"
                + " were not run: \"" + held.get(0) + "\", \"" + held.get(1) + "\", \"" + held.get(2) + "\" and 98"
                + " more. Request changes to search for them, or approve the sources as they are.", gate);
        assertFalse(gate, gate.contains("no covering sources"));
        assertFalse(gate, gate.contains("waited"));
        assertTrue(h.outcomes.isEmpty());
    }

    // ---- the bkw1 plan -------------------------------------------------------------------------------

    @Test
    public void theBkw1PlanStoppedInItsFirstCyclePostsNoLineAndTheGateNamesTheFourThemesWithoutSources()
            throws Exception {
        String[][] themes = {
                {"b0", "Balkonkraftwerke", "Balkonkraftwerk"},
                {"b1", "Technik und Komponenten", "Balkonkraftwerk Technik Komponenten"},
                {"b2", "Rechtliche Regeln und Anmeldung", "Balkonkraftwerk Anmeldung Recht"},
                {"b3", "Wirtschaftlichkeit und Förderung", "Balkonkraftwerk Förderung Wirtschaftlichkeit"},
                {"b4", "Montage, Sicherheit und Fehler", "Balkonkraftwerk Montage Sicherheit"}};
        // 30 searches planned for the root and 19 for each other theme: 106, of which 24 of the root ran (the run
        // reached them through the page workers' suggestions of an older build; here they are planned variants)
        Map<String, List<String>> queries = new LinkedHashMap<String, List<String>>();
        List<com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node> nodes =
                new ArrayList<com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node>();
        for (String[] theme : themes) {
            List<String> planned = new ArrayList<String>();
            planned.add(theme[2]);
            int variants = "b0".equals(theme[0]) ? 29 : 18;
            for (int k = 1; k <= variants; k++) {
                planned.add(theme[2] + " Frage" + k);
            }
            queries.put(theme[0], planned);
            nodes.add(PlanQueueHarness.node(theme[0], theme[1], theme[2]));
        }
        h.build(nodes, queries);
        // the root's 24 searches accepted 54 sources from 44 domains
        int source = 0;
        for (int search = 0; search < 24; search++) {
            int count = search < 6 ? 3 : 2;
            List<String> found = new ArrayList<String>();
            for (int i = 0; i < count; i++) {
                source++;
                found.add("bkw" + source);
                h.domains.put("bkw" + source, "bkw-d" + (source <= 44 ? source : source - 44) + ".example");
            }
            h.found(queries.get("b0").get(search), found);
        }
        SearchPlanQueue queue = h.queue(new SearchPlanCoverage.Caps(8, 30, 0, 20).withIdleCycles(2)
                .withDeepeningCycles(3), HANSE_BAR);
        queue.run();
        for (int i = 0; i < 24; i++) {
            h.complete();
        }
        h.stopDuringSearch(); // stopped by hand while the 25th search of the root ran

        int done = 0;
        for (SearchPlanEntry entry : h.store.loadEntries().values()) {
            if (entry.getStatus() == SearchPlanEntry.Status.DONE) {
                done++;
                assertEquals("b0", entry.getNodeId());
            }
        }
        assertEquals(24, done);
        SearchPlanCoverage.NodeCoverage root = coverage().get("b0");
        assertEquals(54, root.getSources().size());
        assertEquals(44, root.getDomains().size());
        assertTrue("no mid-cycle line: four themes have no source", h.coveredNotices.isEmpty());
        assertTrue("no cycle boundary was reached", h.cycleChecks.isEmpty());
        assertTrue(h.plannerRequests.isEmpty());
        assertTrue(h.outcomes.isEmpty());
        assertEquals(82, h.pending());
        assertEquals("4 nodes have no covering sources yet: Technik und Komponenten, Rechtliche Regeln und Anmeldung,"
                + " Wirtschaftlichkeit und Förderung, Montage, Sicherheit und Fehler. 82 planned queries have not run"
                + " (the search plan was stopped). Request changes to search for them, or approve the sources as they"
                + " are.", ResearchAgentSessionGateAccess.gate(queue.outcome(), h.pending()));
    }

    // ---- helpers -------------------------------------------------------------------------------------

    private Map<String, SearchPlanCoverage.NodeCoverage> coverage() throws Exception {
        SearchPlanQueue.Sources domains = new SearchPlanQueue.Sources() {
            public List<String> acceptedBy(String requestId) {
                return Collections.emptyList();
            }

            public String of(String sourceId) {
                String domain = h.domains.get(sourceId);
                return domain == null ? sourceId + ".example" : domain;
            }
        };
        return SearchPlanCoverage.of(h.store.loadRecord(), h.store.loadEntries().values(),
                new SearchPlanCoverage.Caps(8, 4, 0, 20), domains);
    }

    private static List<String> nodesOf(com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Request request) {
        List<String> ids = new ArrayList<String>();
        for (com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node node : request.getNodes()) {
            ids.add(node.getId());
        }
        return ids;
    }
}
