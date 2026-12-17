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

    /** The plan's passage bar: a node is researched until 16 distinct passages. */
    private static final CoverageQuality BAR = new CoverageQuality(16, 0.0, Collections.<String>emptyList());

    /** Two sources from two domains per node, four queries per node and cycle, a safety cap of 20 cycles. */
    private static SearchPlanCoverage.Caps caps() {
        return new SearchPlanCoverage.Caps(2, 4, 0, 20);
    }

    /** The same caps under the primary source rule, with the app's bound on deepening. */
    private static SearchPlanCoverage.Caps rule() {
        return caps().withPrimarySource(true).withDeepeningCycles(3);
    }

    /**
     * Alpha and Beta, each with its two sources from two domains from its base query; Beta's first source is a law
     * text, Alpha read none from a primary publisher. The check finds both with enough evidence in every cycle up to
     * {@code cycles}.
     */
    private void alphaWithoutPrimary(int cycles) throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        h.domains.put("b1", "www.gesetze-im-internet.de");
        for (int cycle = 1; cycle <= cycles; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 20),
                    PlanQueueHarness.ok("b", 20)));
        }
    }

    /** The entries of the plan in run order. */
    private List<SearchPlanEntry> entries() throws Exception {
        return h.queue.entriesInOrder();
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

    // ---- the lines -----------------------------------------------------------------------------------

    private static SearchPlanQueue.Outcome ended(SearchPlanQueue.Reason reason, List<String> uncovered,
                                                 List<String> noPrimary) {
        return new SearchPlanQueue.Outcome(reason, 5, uncovered, 2, 24, 30, 18, Collections.<String>emptyList(), "",
                Collections.<String>emptyList()).withNoPrimary(noPrimary);
    }

    @Test
    public void theEndOnThemesWithoutAPrimarySourceNamesThemAndTheOneCycleThatSearched() {
        List<String> two = Arrays.asList("Technik und Komponenten", "Wirtschaftlichkeit");
        SearchPlanQueue.Outcome outcome = ended(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, two, two);
        assertEquals("Suchplan beendet: Jedes Thema hat seine Quellen, aber zu 2 Themen wurde keine Primärquelle"
                + " (Gesetzestext, Behörde, Normungsgremium oder Studie) gelesen, auch nicht im zusätzlichen Zyklus,"
                + " der gezielt danach suchte: Technik und Komponenten, Wirtschaftlichkeit. Füge selbst Suchen zu diesen"
                + " Themen hinzu oder schließe die Quellenphase mit diesen vermerkten Lücken ab. Der Suchplan"
                + " insgesamt: 30 Quellen aus 18 Domains, 24 Suchen in 2 Zyklen.", outcome.text(true));
        assertEquals("Search plan finished: every node has its sources, but for 2 nodes no primary source (law text,"
                + " authority, standards body or study) was read, also not in the one further research cycle that"
                + " searched for one: Technik und Komponenten, Wirtschaftlichkeit. Add queries for these nodes yourself,"
                + " or finish Sources with these gaps on record. The search plan in all: 30 sources from 18 domains, 24"
                + " queries run in 2 research cycles.", outcome.text(false));
        String one = ended(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, Collections.singletonList("Wirtschaftlichkeit"),
                Collections.singletonList("Wirtschaftlichkeit")).text(true);
        assertTrue(one, one.contains("aber zu 1 Thema wurde keine Primärquelle"));
        assertTrue(one, one.endsWith(" Füge selbst Suchen zu diesem Thema hinzu oder schließe die Quellenphase mit"
                + " dieser vermerkten Lücke ab. Der Suchplan insgesamt: 30 Quellen aus 18 Domains, 24 Suchen in 2"
                + " Zyklen."));
        String oneEnglish = ended(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE,
                Collections.singletonList("Wirtschaftlichkeit"), Collections.singletonList("Wirtschaftlichkeit"))
                .text(false);
        assertTrue(oneEnglish, oneEnglish.endsWith(" Add queries for this node yourself, or finish Sources with this"
                + " gap on record. The search plan in all: 30 sources from 18 domains, 24 queries run in 2 research"
                + " cycles."));
        for (String line : Arrays.asList(outcome.text(true), one)) {
            assertFalse(line, line.contains("\""));
            assertFalse(line, line.contains("NO_PRIMARY"));
        }
    }

    @Test
    public void anEndForAnotherReasonMarksTheThemesWithoutAPrimarySource() {
        SearchPlanQueue.Outcome capped = ended(SearchPlanQueue.Reason.PHASE_CAP,
                Arrays.asList("Technik und Komponenten", "Montage und Sicherheit"),
                Collections.singletonList("Technik und Komponenten"));
        assertTrue(capped.text(true), capped.text(true).contains(
                "Noch nicht abgedeckt: Technik und Komponenten (keine Primärquelle), Montage und Sicherheit."));
        assertTrue(capped.text(false), capped.text(false).contains(
                "Still uncovered: Technik und Komponenten (no primary source), Montage und Sicherheit."));
        SearchPlanQueue.Outcome thin = new SearchPlanQueue.Outcome(SearchPlanQueue.Reason.STAYED_THIN, 5,
                Arrays.asList("Alpha", "Beta"), 4, 30, 30, 18, Collections.<String>emptyList(), "",
                Collections.<String>emptyList()).withThin(Collections.singletonMap("Alpha", "15 distinct passages"),
                Collections.singletonMap("Alpha", "15 eigenständige Passagen"), 3)
                .withNoPrimary(Collections.singletonList("Beta"));
        assertTrue(thin.text(true), thin.text(true).contains("zu dünn: Alpha (15 eigenständige Passagen). Bei 1 Thema"
                + " fehlt zudem eine gelesene Primärquelle: Beta. Der Buchlauf"));
        assertTrue(thin.text(false), thin.text(false).contains("stayed thin by the evidence threshold after 3 further"
                + " research cycles: Alpha (15 distinct passages). 1 node also lacks a read primary source: Beta. The"
                + " book run"));
    }

    @Test
    public void theBoundaryLineNamesTheThemesWithoutAPrimarySourceAndThatTheNextCycleSearchesOnce() {
        Map<String, SearchPlanQueue.CycleCheck.Kind> open = new LinkedHashMap<String, SearchPlanQueue.CycleCheck.Kind>();
        open.put("Technik und Komponenten", SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE);
        open.put("Wirtschaftlichkeit", SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE);
        SearchPlanQueue.CycleCheck two = new SearchPlanQueue.CycleCheck(1, 5, 1, open, 0, 3);
        assertEquals("Zyklus 1 geprüft: 1 von 5 Themen abgedeckt. Der Suchplan forscht in Zyklus 2 weiter zu: Technik"
                + " und Komponenten (keine Primärquelle gelesen), Wirtschaftlichkeit (keine Primärquelle gelesen)."
                + " Diesen Themen fehlt eine gelesene Primärquelle (Gesetzestext, Behörde, Normungsgremium oder"
                + " Studie); Zyklus 2 sucht einmal gezielt danach.", SearchPlanQueue.cycleGoesOnLine(true, two));
        assertEquals("Research cycle 1 checked: 1 of 5 themes covered. The search plan goes on in cycle 2 for: Technik"
                + " und Komponenten (no primary source read), Wirtschaftlichkeit (no primary source read). These themes"
                + " lack a read primary source (law text, authority, standards body or study); cycle 2 searches for"
                + " one once.", SearchPlanQueue.cycleGoesOnLine(false, two));
        SearchPlanQueue.CycleCheck one = new SearchPlanQueue.CycleCheck(2, 5, 4,
                Collections.singletonMap("Wirtschaftlichkeit", SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE),
                1, 3);
        assertTrue(SearchPlanQueue.cycleGoesOnLine(true, one), SearchPlanQueue.cycleGoesOnLine(true, one).endsWith(
                " Diesem Thema fehlt eine gelesene Primärquelle (Gesetzestext, Behörde, Normungsgremium oder Studie);"
                        + " Zyklus 3 sucht einmal gezielt danach."));
        assertTrue(SearchPlanQueue.cycleGoesOnLine(false, one).endsWith(" This theme lacks a read primary source (law"
                + " text, authority, standards body or study); cycle 3 searches for one once."));
        Map<String, SearchPlanQueue.CycleCheck.Kind> mixed = new LinkedHashMap<String, SearchPlanQueue.CycleCheck.Kind>();
        mixed.put("Alpha", SearchPlanQueue.CycleCheck.Kind.THIN_EVIDENCE);
        mixed.put("Beta", SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE);
        SearchPlanQueue.CycleCheck both = new SearchPlanQueue.CycleCheck(2, 2, 0, mixed, 1, 3);
        assertEquals("Zyklus 2 geprüft: 0 von 2 Themen abgedeckt. Der Suchplan forscht in Zyklus 3 weiter zu: Alpha"
                + " (Belege zu dünn), Beta (keine Primärquelle gelesen). Für das Thema ohne gelesene Primärquelle"
                + " (Gesetzestext, Behörde, Normungsgremium oder Studie) sucht Zyklus 3 einmal gezielt danach."
                + " Vertiefung 2 von 3.", SearchPlanQueue.cycleGoesOnLine(true, both));
        assertEquals("Research cycle 2 checked: 0 of 2 themes covered. The search plan goes on in cycle 3 for: Alpha"
                + " (thin evidence), Beta (no primary source read). For the theme without a read primary source (law"
                + " text, authority, standards body or study), cycle 3 searches for one once. Deepening 2 of 3.",
                SearchPlanQueue.cycleGoesOnLine(false, both));
    }

    @Test
    public void theMidCycleLineUnderTheRuleSaysThePlanAlsoSearchesForAPrimarySource() {
        assertEquals("Alle 5 Themen haben Quellen, 48 Quellen gelesen. Ob die Belege je Thema reichen, prüft der"
                + " Suchplan am Ende dieses Zyklus; danach sucht er nur zu Themen mit zu dünnen Belegen oder ohne"
                + " gelesene Primärquelle weiter oder endet. Wer jetzt abschließen will: /stop-search-plan, dann"
                + " /finish-sources.", SearchPlanQueue.allCoveredLine(true, 5, 48, true));
        assertEquals("Das Thema hat Quellen, 1 Quelle gelesen. Ob die Belege reichen, prüft der Suchplan am Ende"
                + " dieses Zyklus; danach sucht er nur bei zu dünnen Belegen oder ohne gelesene Primärquelle weiter"
                + " oder endet. Wer jetzt abschließen will: /stop-search-plan, dann /finish-sources.",
                SearchPlanQueue.allCoveredLine(true, 1, 1, true));
        assertEquals("All 5 themes have sources, 48 sources read. Whether the evidence per theme is enough, the search"
                + " plan checks at the end of this research cycle; then it searches on only for themes with thin"
                + " evidence or without a read primary source, or ends. To finish now: /stop-search-plan, then"
                + " /finish-sources.", SearchPlanQueue.allCoveredLine(false, 5, 48, true));
        assertEquals("The theme has sources, 1 source read. Whether the evidence is enough, the search plan checks at"
                + " the end of this research cycle; then it searches on only if the evidence is thin or no primary"
                + " source was read, or ends. To finish now: /stop-search-plan, then /finish-sources.",
                SearchPlanQueue.allCoveredLine(false, 1, 1, true));
        assertEquals(SearchPlanQueue.allCoveredLine(true, 5, 48), SearchPlanQueue.allCoveredLine(true, 5, 48, false));
    }

    // ---- the plan ------------------------------------------------------------------------------------

    @Test
    public void withoutTheRuleAThemeWithEnoughEvidenceIsCoveredAsBefore() throws Exception {
        alphaWithoutPrimary(1);
        h.queue(caps(), BAR).run();
        h.completeAll(10);
        assertTrue(h.plannerRequests.isEmpty());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
    }

    @Test
    public void aThemeWithItsSourcesButNoReadPrimarySourceGetsOneFurtherCycle() throws Exception {
        alphaWithoutPrimary(2);
        h.queue(rule(), BAR).run();
        h.completeAll(2);
        assertEquals(1, h.plannerRequests.size());
        assertEquals(1, h.plannerRequests.get(0).getNodes().size());
        assertEquals("a", h.plannerRequests.get(0).getNodes().get(0).getId());
        assertEquals(1, h.store.loadRecord().primaryCycleOf("a"));
        assertEquals(0, h.store.loadRecord().primaryCycleOf("b"));
        assertEquals(2, h.store.loadRecord().getCycle());
        int aimed = 0;
        for (SearchPlanEntry entry : entries()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.CYCLE) {
                assertTrue(entry.getQuery(), entry.aimsAtPrimary());
                aimed++;
            } else {
                assertFalse(entry.getQuery(), entry.aimsAtPrimary());
            }
        }
        assertEquals(3, aimed);
    }

    @Test
    public void theBoundaryLineNamesTheThemeWithoutAPrimarySourceInGermanAndEnglish() throws Exception {
        alphaWithoutPrimary(2);
        h.queue(rule(), BAR).run();
        h.completeAll(2);
        assertEquals(1, h.cycleChecks.size());
        SearchPlanQueue.CycleCheck check = h.cycleChecks.get(0);
        assertEquals(1, check.getCovered());
        assertEquals(Collections.singletonMap("Alpha", SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE),
                check.getOpen());
        assertEquals("Zyklus 1 geprüft: 1 von 2 Themen abgedeckt. Der Suchplan forscht in Zyklus 2 weiter zu: Alpha"
                + " (keine Primärquelle gelesen). Diesem Thema fehlt eine gelesene Primärquelle (Gesetzestext, Behörde,"
                + " Normungsgremium oder Studie); Zyklus 2 sucht einmal gezielt danach.",
                SearchPlanQueue.cycleGoesOnLine(true, check));
        assertEquals("Research cycle 1 checked: 1 of 2 themes covered. The search plan goes on in cycle 2 for: Alpha"
                + " (no primary source read). This theme lacks a read primary source (law text, authority, standards"
                + " body or study); cycle 2 searches for one once.", SearchPlanQueue.cycleGoesOnLine(false, check));
    }

    @Test
    public void thePlannerSeesTheNoPrimaryLineAndTheNamedSuggestionsAsEvidence() throws Exception {
        alphaWithoutPrimary(2);
        h.holdSuggestion("a", "Alpha", "§ 554 BGB Steckersolargeräte");
        h.holdSuggestion("a", "Alpha", "DIN EN 1991-1-4 Windlasten Berechnung");
        h.holdSuggestion("a", "Alpha", "EnWG § 111e 111f");
        h.queue(rule(), BAR).run();
        h.completeAll(2);
        // the check of this plan counted no primary sources (an analysis without them): the line counts Alpha's own
        assertEquals(Collections.singletonList("NO PRIMARY SOURCE: none of the 2 sources read for this node comes"
                + " from a law or standards text, an authority or a scientific publisher (domains read: a1.example,"
                + " a2.example). Aim the queries at the node's primary sources: the law or regulation and its"
                + " paragraph, the competent authority, the standard and its number, a study. The page workers named:"
                + " \"EnWG § 111e 111f\"."), h.plannerRequests.get(0).getNodes().get(0).getEvidence());
        // two held suggestions run first, the planner keeps the rest of the theme's four searches
        int held = 0;
        int variants = 0;
        for (SearchPlanEntry entry : entries()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.CYCLE && entry.aimsAtPrimary()) {
                if (entry.getQuery().startsWith("Alpha Grundlagen Zyklus2")) {
                    variants++;
                } else {
                    held++;
                }
            }
        }
        assertEquals(2, held);
        assertEquals("the planner's three variants, bounded by the room left", 2, variants);
    }

    @Test
    public void aPrimarySourceReadInTheFurtherCycleCoversTheTheme() throws Exception {
        alphaWithoutPrimary(2);
        h.found(PlanQueueHarness.cycleQuery("Alpha Grundlagen", 2, 2), Collections.singletonList("a9"));
        h.domains.put("a9", "www.bundesnetzagentur.de");
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        assertTrue(h.outcomes.get(0).getUncovered().isEmpty());
        assertEquals(1, h.plannerRequests.size());
    }

    @Test
    public void onceTheThemeHasAPrimarySourceItsRemainingPrimaryEntriesAreSkipped() throws Exception {
        alphaWithoutPrimary(2);
        h.found(PlanQueueHarness.cycleQuery("Alpha Grundlagen", 2, 1), Collections.singletonList("a9"));
        h.domains.put("a9", "www.bundesnetzagentur.de");
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertEquals(Arrays.asList("Alpha Grundlagen", "Beta Grundlagen",
                PlanQueueHarness.cycleQuery("Alpha Grundlagen", 2, 1)), h.searched);
        int skipped = 0;
        for (SearchPlanEntry entry : entries()) {
            if (SearchPlanQueue.PRIMARY_FOUND.equals(entry.getNote())) {
                skipped++;
            }
        }
        assertEquals(2, skipped);
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
    }

    @Test
    public void whenTheFurtherCycleReadsNoneThePlanEndsAndSaysSo() throws Exception {
        alphaWithoutPrimary(2);
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, outcome.getReason());
        assertEquals(Collections.singletonList("Alpha"), outcome.getNoPrimary());
        assertEquals(Collections.singletonList("Alpha"), outcome.getUncovered());
        assertTrue(outcome.getThin().isEmpty());
        assertTrue(outcome.getUnchecked().isEmpty());
        assertEquals("Search plan finished: every node has its sources, but for 1 node no primary source (law text,"
                + " authority, standards body or study) was read, also not in the one further research cycle that"
                + " searched for one: Alpha. Add queries for this node yourself, or finish Sources with this gap on"
                + " record. The search plan in all: 4 sources from 4 domains, 5 queries run in 2 research cycles.",
                outcome.text());
        assertEquals("Suchplan beendet: Jedes Thema hat seine Quellen, aber zu 1 Thema wurde keine Primärquelle"
                + " (Gesetzestext, Behörde, Normungsgremium oder Studie) gelesen, auch nicht im zusätzlichen Zyklus,"
                + " der gezielt danach suchte: Alpha. Füge selbst Suchen zu diesem Thema hinzu oder schließe die"
                + " Quellenphase mit dieser vermerkten Lücke ab. Der Suchplan insgesamt: 4 Quellen aus 4 Domains, 5"
                + " Suchen in 2 Zyklen.", outcome.text(true));
        // the assistant's Sources context speaks of the same rule as the gate
        String overview = h.queue.overview();
        assertTrue(overview, overview.contains("- Alpha: has its sources, but no primary source read (law text,"
                + " authority, standards body or study)\n"));
        assertTrue(overview, overview.contains("- Beta: covered\n"));
        assertTrue(outcome.report(), outcome.report().contains("- Alpha: uncovered, no primary source (2 sources"));
        assertTrue(outcome.report(), outcome.report().contains("- Beta: covered"));
        assertEquals("one further cycle, not three", 1, h.plannerRequests.size());
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, h.queue.outcome().getReason());
        // a reopened session reads the same end from the record
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, h.queue(rule(), BAR).outcome().getReason());
        assertEquals(Collections.singletonList("Alpha"), h.queue.outcome().getNoPrimary());
        assertEquals("1 Thema hat seine Quellen, aber zu ihm wurde keine Primärquelle (Gesetzestext, Behörde,"
                + " Normungsgremium oder Studie) gelesen: Alpha. Gib die Quellen frei (/approve) oder verlange"
                + " Änderungen (/request-changes) und nenne die Suchen, die laufen sollen.",
                com.aresstack.askai.research.agent.ResearchAgentSessionGateAccess.gate(h.queue.outcome(),
                        h.pending(), 0, true));
    }

    @Test
    public void theFurtherCycleIsGrantedOnceAlsoAfterARestartDuringThePlannerCall() throws Exception {
        alphaWithoutPrimary(2);
        h.autoAnswer = false;
        SearchPlanQueue first = h.queue(rule(), BAR);
        first.run();
        h.completeAll(2);
        assertTrue(first.isReplanning());
        assertEquals(1, h.store.loadRecord().primaryCycleOf("a"));
        first.stop(); // the app ends while the planner writes cycle 2
        assertEquals(1, h.store.loadRecord().getCycle());

        h.autoAnswer = true;
        h.queue(rule(), BAR).run(); // the reopened session asks again, without a second grant
        assertEquals(2, h.plannerRequests.size());
        assertEquals("a", h.plannerRequests.get(1).getNodes().get(0).getId());
        assertEquals(1, h.store.loadRecord().primaryCycleOf("a"));
        h.completeAll(10);
        assertEquals(2, h.plannerRequests.size());
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, h.outcomes.get(0).getReason());
    }

    @Test
    public void theThemesParkedPrimaryHitsRunFirstThenItsHeldSuggestionsNamingAPrimaryThenThePlanner()
            throws Exception {
        alphaWithoutPrimary(2);
        // plan-0001 is Alpha's base query, plan-0002 Beta's
        h.parked.add(new SearchPlanQueue.ParkedHit("p1", "https://www.gesetze-im-internet.de/bgb/__554.html",
                "§ 554 BGB - Einzelnorm", "plan-0001", "", 0.7));
        h.parked.add(new SearchPlanQueue.ParkedHit("p2", "https://www.solar-shop.example/set", "Set 800 | Shop",
                "plan-0001", "", 0.95));
        h.parked.add(new SearchPlanQueue.ParkedHit("p3", "https://www.bundesnetzagentur.de/b.html",
                "Steckersolar anmelden | Bundesnetzagentur", "plan-0002", "", 0.9));
        h.holdSuggestion("a", "Alpha", "PVGIS Ertrag");
        h.holdSuggestion("a", "Alpha", "DIN EN 1991-1-4 Windlasten Berechnung");
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertEquals(Arrays.asList("Alpha Grundlagen", "Beta Grundlagen", "§ 554 BGB site:gesetze-im-internet.de",
                "DIN EN 1991-1-4 Windlasten Berechnung", PlanQueueHarness.cycleQuery("Alpha Grundlagen", 2, 1),
                PlanQueueHarness.cycleQuery("Alpha Grundlagen", 2, 2)), h.searched);
        // the read of a parked hit found by the search that parked it on its theme
        List<String> named = h.plannerRequests.get(0).getNodes().get(0).getEvidence();
        assertFalse(named.toString(), named.get(0).contains("The page workers named"));
    }

    @Test
    public void aHitParkedByAThemesSearchRequestIsReadForThatTheme() throws Exception {
        alphaWithoutPrimary(2);
        h.parked.add(new SearchPlanQueue.ParkedHit("p1", "https://www.gesetze-im-internet.de/bgb/__554.html",
                "§ 554 BGB - Einzelnorm", "", "req-1", 0.7)); // req-1: the search of Alpha's base query
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertEquals("§ 554 BGB site:gesetze-im-internet.de", h.searched.get(2));
    }

    @Test
    public void aHeldSuggestionThatRanIsNoLongerNamedAsUnsearched() throws Exception {
        alphaWithoutPrimary(2);
        h.holdSuggestion("a", "Alpha", "PVGIS Ertrag");
        h.holdSuggestion("a", "Alpha", "DIN EN 1991-1-4 Windlasten Berechnung");
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        List<String> unsearched = h.outcomes.get(0).getUnsearchedQueries();
        assertFalse(unsearched.toString(), unsearched.contains("DIN EN 1991-1-4 Windlasten Berechnung"));
        assertTrue(unsearched.toString(), unsearched.contains("PVGIS Ertrag"));
    }

    @Test
    public void theFurtherCycleComesBeforeTheBoundOfDeepening() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        h.domains.put("b1", "www.gesetze-im-internet.de");
        for (int cycle = 1; cycle <= 2; cycle++) { // Beta stays thin, Alpha has its evidence but no primary source
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 20),
                    PlanQueueHarness.ok("b", 15)));
        }
        h.queue(caps().withPrimarySource(true).withDeepeningCycles(0), BAR).run();
        h.completeAll(10);
        assertEquals("the bound would end the plan, but Alpha gets its one cycle", 1, h.plannerRequests.size());
        assertEquals(1, h.plannerRequests.get(0).getNodes().size());
        assertEquals("a", h.plannerRequests.get(0).getNodes().get(0).getId());
        assertEquals("only the due theme is open", Collections.singletonMap("Alpha",
                SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE), h.cycleChecks.get(0).getOpen());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, outcome.getReason());
        assertEquals(Collections.singletonList("Alpha"), outcome.getNoPrimary());
        assertTrue(outcome.text(), outcome.text().contains("1 node also lacks a read primary source: Alpha."));
        assertTrue(outcome.text(true), outcome.text(true).contains(
                "Bei 1 Thema fehlt zudem eine gelesene Primärquelle: Alpha."));
        assertEquals("the cycle for the primary source is no deepening", 0, outcome.getDeepeningCycles());
    }

    @Test
    public void theFurtherCycleComesBeforeTheStall() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        // Alpha stays thin; Beta is thin in cycle 1 and has its evidence from cycle 2 on, no primary source
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 15),
                PlanQueueHarness.ok("b", 15)));
        for (int cycle = 2; cycle <= 3; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 15),
                    PlanQueueHarness.ok("b", 20)));
        }
        h.queue(caps().withPrimarySource(true).withIdleCycles(1), BAR).run();
        h.completeAll(30);
        assertEquals(2, h.plannerRequests.size());
        assertEquals("the stall ends the plan for Alpha, Beta still gets its one cycle", 1,
                h.plannerRequests.get(1).getNodes().size());
        assertEquals("b", h.plannerRequests.get(1).getNodes().get(0).getId());
        assertEquals(Collections.singletonMap("Beta", SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE),
                h.cycleChecks.get(1).getOpen());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.STALLED, outcome.getReason());
        assertTrue(outcome.text(), outcome.text().contains("Beta (no primary source)"));
    }

    @Test
    public void theCycleCapGrantsNoFurtherCycle() throws Exception {
        alphaWithoutPrimary(1);
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 1).withPrimarySource(true), BAR).run();
        h.completeAll(10);
        assertTrue(h.plannerRequests.isEmpty());
        assertEquals(0, h.store.loadRecord().primaryCycleOf("a"));
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.BUDGET, outcome.getReason());
        assertTrue(outcome.text(), outcome.text().contains("Still uncovered: Alpha (no primary source)."));
        assertTrue(outcome.text(true), outcome.text(true).contains("Noch nicht abgedeckt: Alpha (keine Primärquelle)."));
    }

    @Test
    public void thePhaseCapGrantsNoFurtherCycle() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Grundlagen", "Alpha Normen"));
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), queries);
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 20)));
        h.queue(new SearchPlanCoverage.Caps(2, 4, 2, 20).withPrimarySource(true), BAR).run();
        h.completeAll(10);
        assertTrue(h.plannerRequests.isEmpty());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.PHASE_CAP, outcome.getReason());
        assertEquals(Collections.singletonList("Alpha"), outcome.getNoPrimary());
        assertTrue(outcome.text(), outcome.text().contains("Alpha (no primary source)"));
    }

    @Test
    public void aPlanWithoutAPlannerGrantsNoFurtherCycle() throws Exception {
        alphaWithoutPrimary(1);
        h.withoutPlanner = true;
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertEquals(0, h.store.loadRecord().primaryCycleOf("a"));
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.NO_NEW_QUERIES, outcome.getReason());
        assertTrue(outcome.text(), outcome.text().contains("Still uncovered: Alpha (no primary source)."));
    }

    @Test
    public void aPrimaryOnlyCycleIsNoDeepeningCycle() throws Exception {
        alphaWithoutPrimary(1);
        // from cycle 2 on Beta is thin: it deepens, Alpha's cycle for a primary source did not count as one
        h.analyses.put(2, PlanQueueHarness.analysis("snap-2", PlanQueueHarness.ok("a", 20),
                PlanQueueHarness.ok("b", 15)));
        h.queue(rule(), BAR).run();
        h.completeAll(5);
        assertEquals(2, h.cycleChecks.size());
        SearchPlanQueue.CycleCheck second = h.cycleChecks.get(1);
        assertEquals(0, second.getDeepeningDone());
        assertEquals(Collections.singletonMap("Beta", SearchPlanQueue.CycleCheck.Kind.THIN_EVIDENCE),
                second.getOpen());
        assertTrue(SearchPlanQueue.cycleGoesOnLine(true, second),
                SearchPlanQueue.cycleGoesOnLine(true, second).endsWith(" Vertiefung 1 von 3."));
        assertEquals(2, h.store.loadRecord().getSourcedSinceCycle());
        assertEquals("b", h.plannerRequests.get(1).getNodes().get(0).getId());
        assertEquals(1, h.plannerRequests.get(1).getNodes().size());
    }

    @Test
    public void aPlannerWithoutAnswerStillStartsTheCycleWithTheParkedReads() throws Exception {
        alphaWithoutPrimary(2);
        h.parked.add(new SearchPlanQueue.ParkedHit("p1", "https://www.gesetze-im-internet.de/bgb/__554.html",
                "§ 554 BGB - Einzelnorm", "plan-0001", "", 0.7));
        h.found("§ 554 BGB site:gesetze-im-internet.de", Collections.singletonList("p1"));
        h.domains.put("p1", "www.gesetze-im-internet.de");
        h.plannerAnswersNothing = true;
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertEquals(Arrays.asList("Alpha Grundlagen", "Beta Grundlagen", "§ 554 BGB site:gesetze-im-internet.de"),
                h.searched);
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
    }

    // ---- review fixes ------------------------------------------------------------------------------

    /** The planner's answer with variants for Alpha and a failed call for Beta. */
    private static com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Result alphaAnsweredBetaFailed(
            String alphaBase, int cycle) {
        return new com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Result(Arrays.asList(
                new com.aresstack.askai.research.domain.plan.ConceptQueryPlan.NodePlan("a", "", Arrays.asList(
                        PlanQueueHarness.cycleQuery(alphaBase, cycle, 1), PlanQueueHarness.cycleQuery(alphaBase,
                                cycle, 2), PlanQueueHarness.cycleQuery(alphaBase, cycle, 3)), ""),
                new com.aresstack.askai.research.domain.plan.ConceptQueryPlan.NodePlan("b", "",
                        Collections.<String>emptyList(), "model call failed (TIMEOUT), base query only",
                        com.aresstack.askai.research.domain.plan.ConceptQueryPlan.FAILURE_CALL)));
    }

    @Test
    public void aDueThemeTheCycleGaveNoSearchIsAskedAgainWithoutASecondGrant() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        for (int cycle = 1; cycle <= 3; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 20),
                    PlanQueueHarness.ok("b", 20)));
        }
        // both themes are due; the planner writes Alpha's searches, its call for Beta fails
        h.plannerAnswer = alphaAnsweredBetaFailed("Alpha Grundlagen", 2);
        h.queue(rule(), BAR).run();
        h.completeAll(2);
        SearchPlanRecord record = h.store.loadRecord();
        assertEquals(2, record.getCycle());
        assertEquals(1, record.primaryCycleOf("a"));
        assertEquals("Beta's further cycle did not start: its grant moves on, no second one", 2,
                record.primaryCycleOf("b"));

        h.plannerAnswer = null;
        h.completeAll(10);
        assertEquals(2, h.plannerRequests.size());
        assertEquals(1, h.plannerRequests.get(1).getNodes().size());
        assertEquals("b", h.plannerRequests.get(1).getNodes().get(0).getId());
        assertEquals(Collections.singletonMap("Beta", SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE),
                h.cycleChecks.get(1).getOpen());
        assertTrue(h.searched.toString(), h.searched.contains(PlanQueueHarness.cycleQuery("Beta Grundlagen", 3, 1)));
        assertEquals(2, h.store.loadRecord().primaryCycleOf("b"));
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, outcome.getReason());
        assertEquals(Arrays.asList("Alpha", "Beta"), outcome.getNoPrimary());
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, h.queue(rule(), BAR).outcome().getReason());
    }

    @Test
    public void aGrantWhoseCycleAdmittedNothingIsNotSpent() {
        List<SearchPlanRecord.Node> nodes = Arrays.asList(
                new SearchPlanRecord.Node(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"), true),
                new SearchPlanRecord.Node(PlanQueueHarness.node("b", "Beta", "Beta Grundlagen"), true));
        SearchPlanRecord moved = new SearchPlanRecord("research", 1, "de", nodes, Arrays.asList("e1"),
                Collections.<String>emptyList(), 2, 1).withPrimaryCycle("a", 1).withPrimaryCycle("b", 1);
        Map<String, Integer> room = new LinkedHashMap<String, Integer>();
        room.put("a", 3);
        room.put("b", 3);
        SearchPlanCycles.PrimaryPlan plan = new SearchPlanCycles.PrimaryPlan(
                Collections.<String, List<String>>emptyMap(), Collections.<String, List<String>>emptyMap(), room);
        SearchPlanEntry alpha = SearchPlanEntry.submit("c1", "research", "a", "Alpha", "Alpha Normen",
                SearchPlanEntry.Origin.CYCLE, 5L, SearchPlanEntry.AIM_PRIMARY);
        SearchPlanRecord kept = SearchPlanQueue.keepUnstartedGrants(moved, plan, Collections.singletonList(alpha));
        assertEquals(1, kept.primaryCycleOf("a"));
        assertEquals(2, kept.primaryCycleOf("b"));
        assertFalse(SearchPlanQueue.primaryCycleRan(kept, "b"));
        assertTrue(SearchPlanQueue.primaryCycleRan(kept, "a"));
        assertEquals("nothing admitted: no grant is spent", 2, SearchPlanQueue.keepUnstartedGrants(moved, plan,
                Collections.<SearchPlanEntry>emptyList()).primaryCycleOf("a"));
        assertTrue(SearchPlanQueue.allAimAtPrimary(Collections.singletonList(alpha)));
        assertFalse(SearchPlanQueue.allAimAtPrimary(Arrays.asList(alpha, SearchPlanEntry.submit("c2", "research",
                "b", "Beta", "Beta Normen", SearchPlanEntry.Origin.CYCLE, 5L))));
        assertFalse(SearchPlanQueue.allAimAtPrimary(Collections.<SearchPlanEntry>emptyList()));
    }

    @Test
    public void aDueThemeWhoseQueryBudgetIsSpentIsNotAimedAt() throws Exception {
        alphaWithoutPrimary(1);
        Map<String, SearchPlanCoverage.NodeCoverage> coverage =
                new LinkedHashMap<String, SearchPlanCoverage.NodeCoverage>();
        // four queries per node and cycle: eight up to cycle 2; Alpha ran eight (its searches run again by the user)
        coverage.put("a", new SearchPlanCoverage.NodeCoverage("a", SearchPlanCoverage.State.COVERED,
                new HashSet<String>(Arrays.asList("a1", "a2")), new HashSet<String>(Arrays.asList("a1.example",
                "a2.example")), 8, true, false, 2, Collections.<String>emptySet()));
        coverage.put("b", new SearchPlanCoverage.NodeCoverage("b", SearchPlanCoverage.State.COVERED,
                new HashSet<String>(Arrays.asList("b1", "b2")), new HashSet<String>(Arrays.asList("b1.example",
                "b2.example")), 7, true, false, 2, Collections.<String>emptySet()));
        SearchPlanCycles.PrimaryPlan plan = SearchPlanCycles.primaryPlan(h.store.loadRecord(),
                h.store.loadEntries().values(), coverage, rule(), Arrays.asList("a", "b"),
                Collections.<SearchPlanQueue.ParkedHit>emptyList(), null);
        assertEquals(Collections.singleton("b"), plan.getAimed());
        assertEquals(-1, plan.variantRoom("a"));
        assertEquals(1, plan.variantRoom("b"));
    }

    @Test
    public void theFurtherCycleReadsOneParkedHitPerHostTheBestFirstAndLeavesThePlannerASlot() throws Exception {
        alphaWithoutPrimary(1);
        h.holdSuggestion("a", "Alpha", "§ 554 BGB Steckersolargeräte");
        h.holdSuggestion("a", "Alpha", "DIN EN 1991-1-4 Windlasten Berechnung");
        List<SearchPlanQueue.ParkedHit> parked = Arrays.asList(
                new SearchPlanQueue.ParkedHit("p1", "https://www.gesetze-im-internet.de/bgb/__554.html",
                        "§ 554 BGB - Einzelnorm", "plan-0001", "", 0.6),
                new SearchPlanQueue.ParkedHit("p2", "https://www.gesetze-im-internet.de/woeigg/__20.html",
                        "§ 20 WEG - Einzelnorm", "plan-0001", "", 0.9),
                new SearchPlanQueue.ParkedHit("p3", "https://www.bundesnetzagentur.de/a.html",
                        "Steckersolargeräte anmelden | Bundesnetzagentur", "plan-0001", "", 0.5),
                new SearchPlanQueue.ParkedHit("p4", "https://www.solar-shop.example/set", "Set 800 | Shop",
                        "plan-0001", "", 0.99));
        Map<String, SearchPlanCoverage.NodeCoverage> coverage =
                new LinkedHashMap<String, SearchPlanCoverage.NodeCoverage>();
        coverage.put("a", sourced("a"));
        SearchPlanCycles.PrimaryPlan plan = SearchPlanCycles.primaryPlan(h.store.loadRecord(),
                h.store.loadEntries().values(), coverage, rule(), Collections.singletonList("a"), parked, null);
        assertEquals("one parked hit per host, the best reranked first, two at most; then one held suggestion",
                Arrays.asList("§ 20 WEG site:gesetze-im-internet.de",
                        "Steckersolargeräte anmelden site:bundesnetzagentur.de", "§ 554 BGB Steckersolargeräte"),
                plan.first("a"));
        assertEquals(Collections.singletonList("DIN EN 1991-1-4 Windlasten Berechnung"), plan.named("a"));
        assertEquals("of four searches the planner keeps one", 1, plan.variantRoom("a"));
    }

    @Test
    public void aBoundaryWithoutAnAnalysisKeepsEveryPrimaryCountTheLastCheckKnew() {
        Map<String, Integer> primary = new LinkedHashMap<String, Integer>();
        primary.put("a", 1);
        primary.put("b", 1);
        primary.put("c", 0);
        Map<String, Integer> sources = new LinkedHashMap<String, Integer>();
        sources.put("a", 6);
        sources.put("b", 6);
        sources.put("c", 4);
        Map<String, List<String>> findings = new LinkedHashMap<String, List<String>>();
        findings.put("a", Collections.singletonList("WEAK: 12 distinct passages"));
        // the last check: Alpha thin, but a primary source assigned to it; Beta and Gamma covered
        EvidenceGaps.Gaps check = new EvidenceGaps.Gaps("snap", findings, Collections.<String>emptyList(),
                Collections.<String>emptyList(), Arrays.asList("b", "c"), Collections.singletonList("a"),
                Collections.<String, Integer>emptyMap(), sources, sources, primary);
        EvidenceGaps.Gaps carried = EvidenceGaps.Gaps.NONE.carryingCovered(check);
        assertEquals("a thin theme's primary source stays read", 1, carried.getPrimarySources("a"));
        assertFalse("its finding is not carried", carried.getEvidenceByNode().containsKey("a"));
        assertEquals(1, carried.getPrimarySources("b"));
        assertEquals(0, carried.getPrimarySources("c"));
        // the source counts list Beta as covered already
        EvidenceGaps.Gaps counts = new EvidenceGaps.Gaps(EvidenceGaps.SOURCE_COUNTS,
                Collections.<String, List<String>>emptyMap(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.singletonList("b"), Collections.singletonList("c"));
        assertEquals(1, counts.carryingCovered(check).getPrimarySources("b"));
        // a check that covered no theme still hands on its counts
        EvidenceGaps.Gaps allThin = new EvidenceGaps.Gaps("snap", findings, Collections.<String>emptyList(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.singletonList("a"),
                Collections.<String, Integer>emptyMap(), sources, sources, Collections.singletonMap("a", 1));
        assertEquals(1, EvidenceGaps.Gaps.NONE.carryingCovered(allThin).getPrimarySources("a"));
        assertTrue(EvidenceGaps.Gaps.NONE.carryingCovered(allThin).getCoveredNodes().isEmpty());
    }

    @Test
    public void anUnsettledBoundaryAfterACheckThatAssignedAPrimarySourceGrantsNoFurtherCycle() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        h.domains.put("b1", "www.gesetze-im-internet.de");
        // cycle 1: Alpha thin, but the passages of a primary source are assigned to it; cycle 2: no settled analysis
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", new EvidenceGaps.NodeEvidence("a",
                EvidenceGaps.Status.OK, 19, 15, 8, 8, Collections.<String>emptyList(),
                Collections.<String, Integer>emptyMap(), 1), PlanQueueHarness.ok("b", 20)));
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertEquals("only Alpha's deepening", 1, h.plannerRequests.size());
        assertEquals(0, h.store.loadRecord().primaryCycleOf("a"));
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        assertEquals(1, h.cycleChecks.size());
    }

    @Test
    public void aThemeTheCheckAssignsAReadPrimarySourceIsCoveredAlsoAfterAReopen() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        h.domains.put("b1", "www.gesetze-im-internet.de");
        // Alpha's own sources have no primary address; the check assigns it the passages of one that has (a scoping
        // source of Phase 1, read by no search of the plan)
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", new EvidenceGaps.NodeEvidence("a",
                EvidenceGaps.Status.OK, 24, 20, 8, 8, Collections.<String>emptyList(),
                Collections.<String, Integer>emptyMap(), 1), PlanQueueHarness.ok("b", 20)));
        h.queue(rule(), BAR).run();
        h.completeAll(10);
        assertTrue(h.plannerRequests.isEmpty());
        assertEquals(0, h.store.loadRecord().primaryCycleOf("a"));
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        SearchPlanQueue reopened = h.queue(rule(), BAR);
        assertEquals("the kept check decides after a reopen too", SearchPlanQueue.Reason.COVERED,
                reopened.outcome().getReason());
        assertTrue(reopened.outcome().getNoPrimary().isEmpty());
    }

    @Test
    public void aCycleWhoseAdmittedSearchesAllLookForAPrimarySourceIsNoDeepeningCycle() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        h.domains.put("b1", "www.gesetze-im-internet.de");
        for (int cycle = 1; cycle <= 2; cycle++) { // Alpha has its evidence but no primary source, Beta stays thin
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 20),
                    PlanQueueHarness.ok("b", 15)));
        }
        // the cycle asks for both, the planner's call for the thin Beta fails: only Alpha's searches run
        h.plannerAnswer = alphaAnsweredBetaFailed("Alpha Grundlagen", 2);
        h.queue(rule(), BAR).run();
        h.completeAll(2);
        assertEquals(2, h.plannerRequests.get(0).getNodes().size());
        assertEquals(2, h.store.loadRecord().getSourcedSinceCycle());
        h.plannerAnswer = null;
        h.completeAll(3);
        assertEquals(2, h.cycleChecks.size());
        assertEquals("Beta ran no search in cycle 2: no deepening counted", 0, h.cycleChecks.get(1).getDeepeningDone());
    }

    @Test
    public void theNoPrimaryLineCountsTheChecksSourcesOnlyWhenItLookedAtTheirAddresses() {
        SearchPlanCycles.PrimaryPlan plan = new SearchPlanCycles.PrimaryPlan(
                Collections.<String, List<String>>emptyMap(), Collections.<String, List<String>>emptyMap(),
                Collections.singletonMap("a", 2));
        Map<String, SearchPlanCoverage.NodeCoverage> coverage =
                new LinkedHashMap<String, SearchPlanCoverage.NodeCoverage>();
        coverage.put("a", sourced("a"));
        String known = SearchPlanCycles.missingLines(plan, coverage, checkWithPrimary("a", 0)).get("a");
        assertTrue(known, known.startsWith("NO PRIMARY SOURCE: none of the 6 sources read for this node"));
        EvidenceGaps.Gaps unknown = new EvidenceGaps.Gaps("snap", Collections.<String, List<String>>emptyMap(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.singletonList("a"),
                Collections.<String>emptyList(), Collections.<String, Integer>emptyMap(),
                Collections.singletonMap("a", 12), Collections.singletonMap("a", 5));
        String own = SearchPlanCycles.missingLines(plan, coverage, unknown).get("a");
        assertTrue("a check of an older build never looked at its sources' addresses: " + own,
                own.startsWith("NO PRIMARY SOURCE: none of the 2 sources read for this node"));
    }
}
