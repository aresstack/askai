package com.aresstack.askai.research.plan;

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
import static org.junit.Assert.assertTrue;

/**
 * The primary source rule of the search plan: a theme counts as covered only once one of its read sources has a
 * primary address; a theme without one gets one further research cycle that searches for one, and the plan ends
 * naming it when that cycle reads none.
 */
public class SearchPlanPrimarySourceTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private PlanQueueHarness h;

    @Before
    public void setUp() throws Exception {
        h = new PlanQueueHarness(temp.newFolder("project"));
    }

    /** Two sources from two domains per node, four queries per node and cycle, a safety cap of 20 cycles. */
    private static SearchPlanCoverage.Caps caps() {
        return new SearchPlanCoverage.Caps(2, 4, 0, 20);
    }

    private static SearchPlanCoverage.NodeCoverage sourced(String id, String... primary) {
        return new SearchPlanCoverage.NodeCoverage(id, SearchPlanCoverage.State.COVERED,
                new HashSet<String>(Arrays.asList(id + "1", id + "2")),
                new HashSet<String>(Arrays.asList(id + "1.example", id + "2.example")), 1, true, false, 2,
                new HashSet<String>(Arrays.asList(primary)));
    }

    private static EvidenceGaps.Gaps checkWithPrimary(String nodeId, int primary) {
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        counts.put(nodeId, primary);
        return new EvidenceGaps.Gaps("snap", Collections.<String, List<String>>emptyMap(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.singletonList(nodeId),
                Collections.<String>emptyList(), Collections.<String, Integer>emptyMap(),
                Collections.singletonMap(nodeId, 6), Collections.singletonMap(nodeId, 4), counts);
    }

    // ---- the model ----------------------------------------------------------------------------------

    @Test
    public void capsCarryThePrimarySourceRuleThroughEveryWithAndTheSettingTurnsItOn() {
        SearchPlanCoverage.Caps plain = new SearchPlanCoverage.Caps(2, 4, 0, 4);
        assertFalse("caps built directly keep the evidence rule alone", plain.needsPrimarySource());
        SearchPlanCoverage.Caps on = plain.withPrimarySource(true);
        assertTrue(on.needsPrimarySource());
        assertTrue(on.withIdleCycles(2).withDeepeningCycles(3).withPreferenceQueries(1).needsPrimarySource());
        assertFalse(on.withPrimarySource(false).withIdleCycles(2).needsPrimarySource());
        assertEquals(3, on.withDeepeningCycles(3).withPrimarySource(true).getDeepeningCycles());
        assertTrue("the product turns it on", ResearchRuntimeSettings.loadSearchPlanCaps(null).needsPrimarySource());
        assertEquals("research.plan.primarySource", ResearchRuntimeSettings.KEY_PLAN_PRIMARY_SOURCE);
    }

    @Test
    public void aThemeHasAReadPrimarySourceByItsOwnSourcesOrByThePassagesTheLastCheckAssignsIt() {
        SearchPlanCoverage.Caps on = caps().withPrimarySource(true);
        SearchPlanCoverage.NodeCoverage without = sourced("a");
        SearchPlanCoverage.NodeCoverage with = sourced("a", "a1");
        assertTrue(with.hasPrimarySource());
        assertFalse(without.hasPrimarySource());
        assertTrue("the evidence rule stays as it is", SearchPlanCoverage.covered(without, EvidenceGaps.Gaps.NONE));
        assertFalse(SearchPlanCoverage.coveredWithPrimary(without, EvidenceGaps.Gaps.NONE, on));
        assertTrue(SearchPlanCoverage.lacksOnlyPrimary(without, EvidenceGaps.Gaps.NONE, on));
        assertTrue("rule off", SearchPlanCoverage.coveredWithPrimary(without, EvidenceGaps.Gaps.NONE, caps()));
        assertFalse(SearchPlanCoverage.lacksOnlyPrimary(without, EvidenceGaps.Gaps.NONE, caps()));
        assertTrue(SearchPlanCoverage.coveredWithPrimary(with, EvidenceGaps.Gaps.NONE, on));
        assertTrue("the check assigns it passages of a primary source",
                SearchPlanCoverage.coveredWithPrimary(without, checkWithPrimary("a", 1), on));
        assertFalse(SearchPlanCoverage.coveredWithPrimary(without, checkWithPrimary("a", 0), on));
        assertFalse("a check of another theme", SearchPlanCoverage.coveredWithPrimary(without,
                checkWithPrimary("b", 2), on));
        SearchPlanCoverage.NodeCoverage thin = new SearchPlanCoverage.NodeCoverage("a",
                SearchPlanCoverage.State.EXHAUSTED, new HashSet<String>(Collections.singletonList("a1")),
                new HashSet<String>(Collections.singletonList("bundesnetzagentur.de")), 1, false, false, 2,
                new HashSet<String>(Collections.singletonList("a1")));
        assertFalse("a primary source covers no theme without its evidence",
                SearchPlanCoverage.coveredWithPrimary(thin, EvidenceGaps.Gaps.NONE, on));
        assertFalse(SearchPlanCoverage.lacksOnlyPrimary(thin, EvidenceGaps.Gaps.NONE, on));
    }

    @Test
    public void theCoverageCountsAThemesOwnReadSourcesWithAPrimaryAddress() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        h.domains.put("a1", "www.bundesnetzagentur.de");
        h.domains.put("b1", "www.verbraucherzentrale.de");
        h.queue(new SearchPlanCoverage.Caps(2, 1, 0, 1), null).run();
        h.completeAll(4);
        Map<String, SearchPlanCoverage.NodeCoverage> coverage = SearchPlanCoverage.of(h.store.loadRecord(),
                h.store.loadEntries().values(), caps(), new SearchPlanCoverage.Domains() {
                    public String of(String sourceId) {
                        String domain = h.domains.get(sourceId);
                        return domain == null ? sourceId + ".example" : domain;
                    }
                });
        assertEquals(Collections.singleton("a1"), coverage.get("a").getPrimarySources());
        assertTrue("a consumer advice centre is no primary source", coverage.get("b").getPrimarySources().isEmpty());
    }

    @Test
    public void theCheckKeepsItsPrimaryCountsInItsJsonAndOldChecksReadAsUnknown() {
        EvidenceGaps.Gaps check = checkWithPrimary("a", 2);
        EvidenceGaps.Gaps read = EvidenceGaps.Gaps.fromJson(com.google.gson.JsonParser.parseString(check.toJson())
                .getAsJsonObject());
        assertEquals(2, read.getPrimarySources("a"));
        assertEquals(-1, read.getPrimarySources("b"));
        assertEquals(-1, read.without(Collections.singletonList("a")).getPrimarySources("a"));
        assertEquals(2, read.without(Collections.singletonList("b")).getPrimarySources("a"));
        EvidenceGaps.Gaps counts = new EvidenceGaps.Gaps(EvidenceGaps.SOURCE_COUNTS,
                Collections.<String, List<String>>emptyMap(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.<String>emptyList());
        assertEquals("a boundary without an analysis carries what the earlier check counted", 2,
                counts.carryingCovered(check).getPrimarySources("a"));
        String old = "{\"analysisId\": \"snap\", \"evidenceByNode\": {}, \"coveredNodes\": [\"a\"],"
                + " \"sourcesByNode\": {\"a\": 6}, \"domainsByNode\": {\"a\": 4}}";
        assertEquals(-1, EvidenceGaps.Gaps.fromJson(com.google.gson.JsonParser.parseString(old).getAsJsonObject())
                .getPrimarySources("a"));
        assertFalse(EvidenceGaps.Gaps.NONE.toJson().contains("primarySourcesByNode"));
        EvidenceGaps.Gaps analysed = EvidenceGaps.of(PlanQueueHarness.analysis("snap",
                new EvidenceGaps.NodeEvidence("a", EvidenceGaps.Status.OK, 24, 20, 6, 4,
                        Collections.<String>emptyList(), Collections.<String, Integer>emptyMap(), 1),
                PlanQueueHarness.ok("b", 20)), Arrays.asList("a", "b"), Collections.<SearchPlanEntry>emptyList(),
                Collections.<String>emptyList(), 3, 3, CoverageQuality.OFF);
        assertEquals(1, analysed.getPrimarySources("a"));
        assertEquals("unknown stays unknown", -1, analysed.getPrimarySources("b"));
    }

    @Test
    public void theGrantOfAThemeSurvivesTheRecordJsonEveryRebuildAndOnlyAnUnchangedThemeKeepsIt() throws Exception {
        List<SearchPlanRecord.Node> nodes = Arrays.asList(
                new SearchPlanRecord.Node(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"), true),
                new SearchPlanRecord.Node(PlanQueueHarness.node("b", "Beta", "Beta Grundlagen"), true));
        SearchPlanRecord record = new SearchPlanRecord("research", 1, "de", nodes, Arrays.asList("e1"),
                Collections.<String>emptyList(), 2, 1).withPrimaryCycle("a", 1).withPrimaryCycle("b", 2);
        assertEquals(1, record.primaryCycleOf("a"));
        assertEquals(0, record.primaryCycleOf("c"));
        SearchPlanRecord read = SearchPlanRecord.fromJson(record.toJson());
        assertEquals(1, read.primaryCycleOf("a"));
        assertEquals(2, read.primaryCycleOf("b"));
        assertEquals(1, record.withOrder(Arrays.asList("e1", "e2"), Collections.<String>emptyList())
                .primaryCycleOf("a"));
        assertEquals(1, record.nextCycle(Collections.singletonList("e3")).primaryCycleOf("a"));
        assertEquals(1, record.withSourcedSinceCycle(0).primaryCycleOf("a"));
        assertEquals(0, record.withPrimaryCycle("a", 0).primaryCycleOf("a"));
        SearchPlanRecord none = new SearchPlanRecord("research", 1, "de", nodes, Arrays.asList("e1"),
                Collections.<String>emptyList(), 2, 1);
        assertFalse(none.toJson(), none.toJson().contains("primaryCycles"));
        assertTrue(SearchPlanRecord.fromJson(none.toJson()).getPrimaryCycles().isEmpty());
        // another START_RESEARCH: the unchanged theme keeps its grant, a theme with a new base query loses it
        SearchPlanMerger.Result merged = SearchPlanMerger.merge(record, new HashMap<String, SearchPlanEntry>(),
                "research", 2, "de", Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                        PlanQueueHarness.node("b", "Beta", "Beta Geschichte")),
                new HashMap<String, List<String>>(), SearchPlanQueue.ids(), 5L);
        assertEquals(1, merged.getRecord().primaryCycleOf("a"));
        assertEquals(0, merged.getRecord().primaryCycleOf("b"));
        SearchPlanMerger.Result removed = SearchPlanMerger.merge(record, new HashMap<String, SearchPlanEntry>(),
                "research", 2, "de", Collections.singletonList(PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")),
                new HashMap<String, List<String>>(), SearchPlanQueue.ids(), 5L);
        assertEquals(0, removed.getRecord().primaryCycleOf("a"));
        assertEquals(2, removed.getRecord().primaryCycleOf("b"));
    }
}
