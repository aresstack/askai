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

    /**
     * The analysis assigns passages to a node by what they say, not by the search that found their source: a node the
     * cycle check finds enough is covered although its own searches brought nothing (the follow-up research of a book
     * run and the root's searches have no node of their own).
     */
    @Test
    public void aNodeTheCycleCheckFindsEnoughIsCoveredWhateverSearchFoundItsSources() {
        SearchPlanCoverage.NodeCoverage none = new SearchPlanCoverage.NodeCoverage("b",
                SearchPlanCoverage.State.EXHAUSTED, new HashSet<String>(), new HashSet<String>(), 2, false, false);
        SearchPlanCoverage.NodeCoverage waiting = new SearchPlanCoverage.NodeCoverage("b",
                SearchPlanCoverage.State.OPEN, new HashSet<String>(), new HashSet<String>(), 1, false, true);
        EvidenceGaps.Gaps enough = EvidenceGaps.of(PlanQueueHarness.analysis("snap", PlanQueueHarness.ok("b", 20)),
                Collections.singletonList("b"), Collections.<SearchPlanEntry>emptyList(),
                Collections.<String>emptyList(), 3, 3, BAR);
        EvidenceGaps.Gaps thin = EvidenceGaps.of(PlanQueueHarness.analysis("snap", PlanQueueHarness.ok("b", 15)),
                Collections.singletonList("b"), Collections.<SearchPlanEntry>emptyList(),
                Collections.<String>emptyList(), 3, 3, BAR);
        assertTrue(SearchPlanCoverage.covered(none, enough));
        assertTrue(SearchPlanCoverage.hasItsSources(none, enough));
        assertTrue(SearchPlanCoverage.coveredAtBoundary(none, enough));
        assertFalse("a search of it still waits", SearchPlanCoverage.coveredAtBoundary(waiting, enough));
        assertFalse(SearchPlanCoverage.covered(none, thin));
        assertFalse("no check: its own searches decide", SearchPlanCoverage.covered(none, EvidenceGaps.Gaps.NONE));
        assertFalse(SearchPlanCoverage.covered(none, null));
        assertFalse(SearchPlanCoverage.hasItsSources(none, EvidenceGaps.Gaps.NONE));
        assertTrue(SearchPlanCoverage.checked(enough));
        assertFalse(SearchPlanCoverage.checked(EvidenceGaps.Gaps.NONE));
        assertFalse(SearchPlanCoverage.checked(null));
        assertFalse("the source counts are no check of the evidence", SearchPlanCoverage.checked(
                new EvidenceGaps.Gaps(EvidenceGaps.SOURCE_COUNTS, Collections.<String, List<String>>emptyMap(),
                        Collections.<String>emptyList(), Collections.<String>emptyList(),
                        Collections.singletonList("b"), Collections.<String>emptyList())));
    }

    @Test
    public void aNodeWhoseOwnSearchFoundNothingButWhoseEvidenceTheCheckFindsEnoughIsNotPlannedAgain()
            throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2", "a3", "a4")); // its passages are on Beta too
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 20),
                PlanQueueHarness.ok("b", 18)));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete(); // Beta's search finds nothing
        assertFalse(coverageOf("b").hasItsSources());
        assertTrue("Beta is covered by the check: no next cycle", h.plannerRequests.isEmpty());
        assertTrue(h.cycleChecks.isEmpty());
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        assertTrue(queue.outcome().getUncovered().isEmpty());
        assertNull(ResearchAgentSessionGateAccess.gate(queue.outcome(), h.pending(), 0, true));
    }

    @Test
    public void aNodeWhoseOwnSearchFoundNothingAndWhoseEvidenceTheCheckFindsThinIsPlannedAgainAndNamedThin()
            throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2", "a3", "a4"));
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 20),
                PlanQueueHarness.ok("b", 6)));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete();
        assertEquals(1, h.plannerRequests.size());
        assertEquals("b", h.plannerRequests.get(0).getNodes().get(0).getId());
        assertEquals("the check assigns passages of 8 sources from 8 domains to Beta: its evidence is thin",
                Collections.singletonMap("Beta", SearchPlanQueue.CycleCheck.Kind.THIN_EVIDENCE),
                h.cycleChecks.get(0).getOpen());
        assertEquals("every node has its sources by the check: deepening is counted", 1,
                h.store.loadRecord().getSourcedSinceCycle());
        h.complete(); // cycle 2's first search for Beta runs: the user stops it
        h.stopDuringSearch();
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(Collections.singletonList("Beta"), outcome.getUncovered());
        assertTrue("the check looked at it", outcome.getUnchecked().isEmpty());
        assertEquals(Collections.singletonMap("Beta", "6 distinct passages, threshold 16"), outcome.getThin());
        assertEquals(Collections.singletonMap("Beta", "6 verschiedene Passagen, Schwelle 16"), outcome.getThin(true));
        assertEquals("Die letzte Zyklusprüfung fand zu dünne Belege bei 1 Thema: Beta (6 verschiedene Passagen,"
                + " Schwelle 16). 2 geplante Suchen liefen nicht (der Suchplan wurde angehalten). Verlange Änderungen mit einer Suche als Kommentar (/request-changes …), damit der Suchplan weiterläuft, oder gib die Quellen so frei (/approve).",
                ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, true));
    }

    @Test
    public void aNodeTheCheckFoundWithoutMaterialIsNamedWithoutCoveringSources() throws Exception {
        betaWithoutOwnSources(new EvidenceGaps.NodeEvidence("b", EvidenceGaps.Status.MISSING, 0, 0, 0,
                Collections.<String>emptyList()));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete();
        assertEquals(Collections.singletonMap("Beta", SearchPlanQueue.CycleCheck.Kind.FEW_SOURCES),
                h.cycleChecks.get(0).getOpen());
        h.complete();
        h.stopDuringSearch();
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(Collections.singletonList("Beta"), outcome.getUncovered());
        assertTrue(outcome.getThin().isEmpty());
        assertTrue(outcome.getUnchecked().isEmpty());
        assertEquals("1 Thema hat noch keine deckenden Quellen: Beta. 2 geplante Suchen liefen nicht (der Suchplan"
                + " wurde angehalten). Verlange Änderungen mit einer Suche als Kommentar (/request-changes …), um nach ihnen zu suchen, oder gib die Quellen so frei (/approve).",
                ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, true));
    }

    /**
     * The follow-up research's searches have no node: what the last cycle check found before they brought sources is
     * named as from before them, and the gate leads to the approval.
     */
    @Test
    public void afterTheFollowUpBroughtSourcesTheLastChecksFindingsAreNamedAsFromBeforeIt() throws Exception {
        betaWithoutOwnSources(new EvidenceGaps.NodeEvidence("b", EvidenceGaps.Status.MISSING, 0, 0, 0,
                Collections.<String>emptyList()));
        h.found("Beta Nachrecherche", Arrays.asList("n1", "n2", "n3"));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete();
        h.complete();
        h.stopDuringSearch(); // cycle 2 for Beta, stopped
        String followUp = queue.addPriority(SearchPlanQueue.BOOK_GAP_PREFIX + "r-1", "nachrecherche",
                "Beta Nachrecherche", "Nachrecherche F01");
        assertTrue(queue.runOnly(Collections.singletonList(followUp)));
        assertEquals(1, queue.leftInBoundedRun());
        SearchPlanProgress progress = queue.progress(Collections.<String>emptyList());
        assertEquals("the follow-up's run counts its own search only", 1, progress.getTotal());
        assertEquals("0/1 Suchen · 0 Quellen", progress.counters(true));
        assertEquals("Sucht: Beta Nachrecherche", progress.title(true));
        h.complete();
        assertEquals(-1, queue.leftInBoundedRun());
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertTrue(outcome.isAfterFollowUp());
        assertTrue(outcome.isCheckBeforeFollowUp());
        assertEquals("Bei der letzten Zyklusprüfung, vor der Nachrecherche, hatte 1 Thema keine deckenden Quellen:"
                + " Beta. Keine Zyklusprüfung hat die Quellen der Nachrecherche bisher gesehen. 2 geplante Suchen des"
                + " angehaltenen Suchplans liefen nicht; sie gehören nicht zur Nachrecherche (/research-book-gaps). Gib die"
                + " Quellen frei (/approve); /start-book-run schreibt das Buch dann mit ihnen neu und nennt die Fragen,"
                + " die offen bleiben. Verlangst du Änderungen mit einer Suche als Kommentar (/request-changes …),"
                + " läuft sie und danach auch der angehaltene Suchplan weiter (2 Suchen).",
                ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, true));
        assertEquals("At the last cycle check, before the follow-up research, 1 node had no covering sources: Beta."
                + " No cycle check has seen the follow-up research's sources yet. 2 planned queries of the stopped"
                + " search plan did not run; they are not part of the follow-up research (/research-book-gaps). Approve the"
                + " sources (/approve); /start-book-run then writes the book again with them and lists the questions"
                + " that stay open. Requesting changes with a search as the comment (/request-changes …) runs it and"
                + " then resumes the stopped search plan too (2 queries).",
                ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, false));
        Map<String, String> thin = Collections.singletonMap("Beta", "6 verschiedene Passagen, Schwelle 16");
        assertEquals("Die letzte Zyklusprüfung, vor der Nachrecherche, fand zu dünne Belege bei 1 Thema: Beta (6"
                + " verschiedene Passagen, Schwelle 16). Keine Zyklusprüfung hat die Quellen der Nachrecherche bisher"
                + " gesehen. 1 geplante Suche des angehaltenen Suchplans lief nicht; sie gehört nicht zur Nachrecherche (/research-book-gaps). Gib die Quellen frei (/approve); /start-book-run schreibt das Buch dann mit"
                + " ihnen neu und nennt die Fragen, die offen bleiben. Verlangst du Änderungen mit einer Suche als"
                + " Kommentar (/request-changes …), läuft sie und danach auch der angehaltene Suchplan weiter (1"
                + " Suche).", ResearchAgentSessionGateAccess.gate(Collections.singletonList("Beta"), thin,
                Collections.<String>emptyList(), 3, 1, 0, Collections.<String>emptyList(), true, true, true));
    }

    /** A follow-up stopped in its first search counts as after the plan: the stopped plan's searches are not advised. */
    @Test
    public void aFollowUpStoppedInItsFirstSearchStillLeadsToTheApproval() throws Exception {
        alphaAndBeta();
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 15),
                PlanQueueHarness.ok("b", 20)));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete();
        h.complete();
        h.stopDuringSearch(); // cycle 2 for Alpha, stopped
        List<String> ids = Arrays.asList(
                queue.addPriority(SearchPlanQueue.BOOK_GAP_PREFIX + "r-1", "nachrecherche", "Alpha N1", "F01"),
                queue.addPriority(SearchPlanQueue.BOOK_GAP_PREFIX + "r-2", "nachrecherche", "Alpha N2", "F02"));
        assertTrue(queue.runOnly(ids));
        h.stopDuringSearch(); // the follow-up's first search, stopped: both stay pending
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertTrue(outcome.isAfterFollowUp());
        assertFalse("it brought no source", outcome.isCheckBeforeFollowUp());
        int followUp = 0;
        for (SearchPlanEntry entry : h.store.loadEntries().values()) {
            if (entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)
                    && entry.getStatus() == SearchPlanEntry.Status.PENDING) {
                followUp++;
            }
        }
        assertEquals(2, followUp);
        String gate = ResearchAgentSessionGateAccess.gate(outcome, h.pending() - followUp, followUp, true);
        assertTrue(gate, gate.contains(" 2 Suchen der Nachrecherche liefen nicht. Gib die Quellen frei (/approve)"));
        assertFalse(gate, gate.contains("Verlange Änderungen"));
        // a comment search runs after the follow-up's own pending searches (both are priority entries)
        assertTrue(gate, gate.contains(" Verlangst du Änderungen mit einer Suche als Kommentar (/request-changes …),"
                + " laufen zuerst die 2 offenen Suchen der Nachrecherche, dann deine und danach der angehaltene"
                + " Suchplan (2 Suchen)."));

        // review of PR #297: a search the follow-up research's source limit holds back stays held when the plan runs
        // on, so the message promises it to no comment search and says what lets it run
        String oneHeld = ResearchAgentSessionGateAccess.gate(outcome, h.pending() - followUp, followUp, 1, true);
        assertTrue(oneHeld, oneHeld.contains(" 1 Suche der Nachrecherche lief nicht. Die Quellengrenze der "
                + "Nachrecherche hält 1 ihrer Suchen zurück; sie läuft erst, wenn „Sources for the Sources phase“ "
                + "höher steht und der Suchplan weiterläuft. Gib die Quellen frei (/approve)"));
        assertTrue(oneHeld, oneHeld.contains(" laufen zuerst die offene Suche der Nachrecherche, dann deine und danach"
                + " der angehaltene Suchplan (2 Suchen)."));
        String allHeld = ResearchAgentSessionGateAccess.gate(outcome, h.pending() - followUp, followUp, 2, true);
        assertTrue(allHeld, allHeld.contains("Die Quellengrenze der Nachrecherche hält 2 ihrer Suchen zurück; sie "
                + "laufen erst, wenn „Sources for the Sources phase“ höher steht und der Suchplan weiterläuft. "));
        assertFalse(allHeld, allHeld.contains("Suchen der Nachrecherche liefen nicht"));
        assertTrue(allHeld, allHeld.endsWith(" Verlangst du Änderungen mit einer Suche als Kommentar "
                + "(/request-changes …), läuft sie und danach auch der angehaltene Suchplan weiter (2 Suchen)."));
        String english = ResearchAgentSessionGateAccess.gate(outcome, h.pending() - followUp, followUp, 1, false);
        assertTrue(english, english.contains("The follow-up research's source limit holds back 1 of its searches; it "
                + "runs only once \"Sources for the Sources phase\" is higher and the search plan runs on. "));
    }

    /** The last cycle check is kept with the plan: a reopened session reads it, not the source counts alone. */
    @Test
    public void aReopenedSessionReadsTheLastCycleCheckOfThePlan() throws Exception {
        betaWithoutOwnSources(PlanQueueHarness.ok("b", 18));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete();
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        assertTrue(h.store.lastCheckFile().isFile());
        SearchPlanQueue reopened = h.queue(caps().withDeepeningCycles(3), BAR);
        assertTrue("Beta stays covered by the check", reopened.outcome().getUncovered().isEmpty());
        assertNull(ResearchAgentSessionGateAccess.gate(reopened.outcome(), h.pending(), 0, true));
        // a damaged file counts as no check: Beta is then not checked yet, never without sources
        com.aresstack.askai.research.transition.AtomicFiles.write(h.store.lastCheckFile(), "{not json");
        SearchPlanQueue damaged = h.queue(caps().withDeepeningCycles(3), BAR);
        assertEquals(Collections.singletonList("Beta"), damaged.outcome().getUnchecked());
    }

    @Test
    public void theLastCycleCheckSurvivesItsJson() {
        EvidenceGaps.Gaps gaps = EvidenceGaps.of(PlanQueueHarness.analysis("snap-9", PlanQueueHarness.ok("a", 20),
                PlanQueueHarness.ok("b", 6), new EvidenceGaps.NodeEvidence("c", EvidenceGaps.Status.MISSING, 0, 0, 0,
                        Collections.<String>emptyList())), Arrays.asList("a", "b", "c"),
                Collections.<SearchPlanEntry>emptyList(), Collections.<String>emptyList(), 3, 3, BAR);
        EvidenceGaps.Gaps back = EvidenceGaps.Gaps.fromJson(com.google.gson.JsonParser.parseString(gaps.toJson())
                .getAsJsonObject());
        assertEquals(gaps.getAnalysisId(), back.getAnalysisId());
        assertEquals(gaps.getEvidenceByNode(), back.getEvidenceByNode());
        assertEquals(gaps.getCoveredNodes(), back.getCoveredNodes());
        assertEquals(gaps.getWeakNodes(), back.getWeakNodes());
        for (String node : Arrays.asList("a", "b", "c", "x")) {
            assertEquals(node, gaps.getDistinctPassages(node), back.getDistinctPassages(node));
            assertEquals(node, gaps.getSources(node), back.getSources(node));
            assertEquals(node, gaps.getDomains(node), back.getDomains(node));
        }
        assertEquals(8, back.getSources("b"));
        assertEquals(-1, back.getSources("x"));
    }

    @Test
    public void theFollowUpResearchCountsAsLastOnlyWhileNoSearchOfThePlanRanAfterIt() throws Exception {
        alphaAndBeta();
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 20),
                PlanQueueHarness.ok("b", 20)));
        h.found("Nachrecherche Alpha", Collections.singletonList("n1"));
        h.found("Alpha eigene Suche", Collections.singletonList("a9"));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.completeAll(4);
        assertFalse(queue.outcome().isAfterFollowUp());
        String followUp = queue.addPriority(SearchPlanQueue.BOOK_GAP_PREFIX + "r-1", "nachrecherche",
                "Nachrecherche Alpha", "Nachrecherche F01");
        assertTrue(queue.runOnly(Collections.singletonList(followUp)));
        h.completeAll(2);
        assertTrue(queue.outcome().isAfterFollowUp());
        assertTrue(SearchPlanQueue.followUpAfterPlan(h.store.loadEntries().values()));
        String own = queue.add("a", "Alpha eigene Suche");
        assertTrue(queue.runOnly(Collections.singletonList(own)));
        h.completeAll(2);
        assertFalse("a search of the plan ran after it", queue.outcome().isAfterFollowUp());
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
        assertEquals("The last cycle check found thin evidence for 1 node: Alpha (15 distinct"
                + " passages, threshold 16). 1 planned query has not run (the search plan was stopped). Request changes with a search as the comment (/request-changes …) to resume the search plan, or approve the sources as they are.",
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
                + " lists its open questions; /research-book-gaps researches them in a targeted way. The search plan in"
                + " all: 4 sources from 4 domains, 11 queries run in 4 research cycles.", outcome.text());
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
                + " lists its open questions; /research-book-gaps researches them in a targeted way. The search plan in"
                + " all: 4 sources from 4 domains, 2 queries run in 1 research cycle.", h.outcomes.get(0).text());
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
        assertTrue(gate, gate.startsWith("The last cycle check found thin evidence for 1 node:"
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
        assertEquals("The last cycle check found thin evidence for 1 node: Entstehung (15"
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
        assertEquals("1 node has no covering sources yet: Beta. The last cycle check found thin evidence for 2"
                        + " nodes: Alpha (15 distinct passages, threshold 16), Gamma (THIN: 3"
                        + " distinct passages from 2 sources). Request changes with a search as the"
                        + " comment (/request-changes …) to search for them, or approve the sources as they are.",
                ResearchAgentSessionGateAccess.gate(Arrays.asList("Alpha", "Beta", "Gamma"), two, -1, 0,
                        Collections.<String>emptyList()));
        assertEquals("1 further search the page workers suggested is kept for another research cycle and was not"
                        + " run: \"Alpha Kosten\". Approve the sources, or request changes naming the searches you want"
                        + " run.",
                ResearchAgentSessionGateAccess.gate(Collections.<String>emptyList(),
                        Collections.<String, String>emptyMap(), -1, 0, Collections.singletonList("Alpha Kosten")));
        assertEquals("2 planned queries have not run (the search plan was stopped). 4 further searches the page"
                        + " workers suggested are kept for another research cycle and were not run: \"a\", \"b\", \"c\""
                        + " and 1 more. Request changes with a search as the comment (/request-changes …) to resume the search plan, or approve the sources as they are.",
                ResearchAgentSessionGateAccess.gate(Collections.<String>emptyList(),
                        Collections.<String, String>emptyMap(), -1, 2, Arrays.asList("a", "b", "c", "d")));
        assertNull(ResearchAgentSessionGateAccess.gate(Collections.<String>emptyList(),
                Collections.<String, String>emptyMap(), -1, 0, Collections.<String>emptyList()));
    }

    @Test
    public void theGateNamesThemesWithoutAPrimarySourceApartFromThoseWithoutSources() {
        List<String> none = Collections.<String>emptyList();
        Map<String, String> noThin = Collections.<String, String>emptyMap();
        assertEquals("1 node has no covering sources yet: Beta. 2 nodes have their sources, but no primary source"
                        + " (law text, authority, standards body or study) was read for them: Technik und Komponenten,"
                        + " Wirtschaftlichkeit. Request changes with a search as the comment (/request-changes …) to"
                        + " search for them, or approve the sources as they are.",
                ResearchAgentSessionGateAccess.gate(Arrays.asList("Technik und Komponenten", "Beta",
                        "Wirtschaftlichkeit"), noThin, none, Arrays.asList("Technik und Komponenten",
                        "Wirtschaftlichkeit"), -1, 0, none, false));
        assertEquals("1 node has its sources, but no primary source (law text, authority, standards body or study)"
                        + " was read for it: Wirtschaftlichkeit. Approve the sources, or request changes naming the"
                        + " searches you want run.",
                ResearchAgentSessionGateAccess.gate(Collections.singletonList("Wirtschaftlichkeit"), noThin, none,
                        Collections.singletonList("Wirtschaftlichkeit"), -1, 0, none, false));
        assertEquals("2 Themen haben ihre Quellen, aber zu ihnen wurde keine Primärquelle (Gesetzestext, Behörde,"
                        + " Normungsgremium oder Studie) gelesen: Technik und Komponenten, Wirtschaftlichkeit. Gib die"
                        + " Quellen frei (/approve) oder verlange Änderungen (/request-changes) und nenne die Suchen,"
                        + " die laufen sollen.",
                ResearchAgentSessionGateAccess.gate(Arrays.asList("Technik und Komponenten", "Wirtschaftlichkeit"),
                        noThin, none, Arrays.asList("Technik und Komponenten", "Wirtschaftlichkeit"), -1, 0, none,
                        true));
        assertEquals("1 Thema hat seine Quellen, aber zu ihm wurde keine Primärquelle (Gesetzestext, Behörde,"
                        + " Normungsgremium oder Studie) gelesen: Wirtschaftlichkeit. Gib die Quellen frei (/approve)"
                        + " oder verlange Änderungen (/request-changes) und nenne die Suchen, die laufen sollen.",
                ResearchAgentSessionGateAccess.gate(Collections.singletonList("Wirtschaftlichkeit"), noThin, none,
                        Collections.singletonList("Wirtschaftlichkeit"), -1, 0, none, true));
        assertNull(ResearchAgentSessionGateAccess.gate(none, noThin, none, none, -1, 0, none, true));
    }

    @Test
    public void theGateSpeaksGermanInAGermanSession() {
        Map<String, String> thin = Collections.singletonMap("Entstehung", "15 verschiedene Passagen, Schwelle 16");
        List<String> none = Collections.<String>emptyList();
        assertEquals("Die letzte Zyklusprüfung fand zu dünne Belege bei 1 Thema: Entstehung (15 verschiedene"
                        + " Passagen, Schwelle 16). Gib die Quellen frei (/approve) oder verlange Änderungen"
                        + " (/request-changes) und nenne die Suchen, die laufen sollen.",
                ResearchAgentSessionGateAccess.gate(Collections.singletonList("Entstehung"), thin, none, -1, 0, 0,
                        none, false, true));
        assertEquals("Die Belege blieben nach 3 weiteren Zyklen zu dünn bei 1 Thema: Entstehung (15 verschiedene"
                        + " Passagen, Schwelle 16). Der Buchlauf nennt seine offenen Fragen; /research-book-gaps"
                        + " recherchiert sie. Gib die Quellen frei (/approve) oder verlange Änderungen"
                        + " (/request-changes) und nenne die Suchen, die laufen sollen.",
                ResearchAgentSessionGateAccess.gate(Collections.singletonList("Entstehung"), thin, none, 3, 0, 0,
                        none, false, true));
        assertEquals("1 Thema hat noch keine deckenden Quellen: Beta. Noch nicht geprüft ist 1 Thema: Gamma. Seine"
                        + " eigenen geplanten Suchen brachten noch nicht genug Quellen, und es liegt keine"
                        + " Zyklusprüfung seiner Belege vor; Quellen aus anderen Suchen können es decken. 1 geplante"
                        + " Suche lief nicht (der Suchplan wurde angehalten). 4 weitere Suchen, die beim Lesen der"
                        + " Seiten vorgeschlagen wurden, bleiben für einen weiteren Zyklus liegen und liefen nicht:"
                        + " „a“, „b“, „c“ und 1 weitere. Verlange Änderungen mit einer Suche als Kommentar"
                        + " (/request-changes …), um nach ihnen zu suchen, oder gib die Quellen so frei (/approve).",
                ResearchAgentSessionGateAccess.gate(Arrays.asList("Beta", "Gamma"),
                        Collections.<String, String>emptyMap(), Collections.singletonList("Gamma"), -1, 1, 0,
                        Arrays.asList("a", "b", "c", "d"), false, true));
        assertEquals("2 Suchen der Nachrecherche liefen nicht. Gib die Quellen frei (/approve); /start-book-run"
                        + " schreibt das Buch dann mit ihnen neu und nennt die Fragen, die offen bleiben.",
                ResearchAgentSessionGateAccess.gate(none, Collections.<String, String>emptyMap(), none, -1, 0, 2,
                        none, true, true));
        assertEquals("2 searches of the follow-up research did not run. Approve the sources (/approve);"
                        + " /start-book-run then writes the book again with them and lists the questions that stay"
                        + " open.",
                ResearchAgentSessionGateAccess.gate(none, Collections.<String, String>emptyMap(), none, -1, 0, 2,
                        none, true, false));
        assertNull(ResearchAgentSessionGateAccess.gate(none, Collections.<String, String>emptyMap(), none, -1, 0, 0,
                none, true, true));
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
        // both bars fail: each in German, the publishers to search as written
        assertEquals("15 verschiedene Passagen, Schwelle 16; zu wenig aus den bevorzugten Quellen, 0 % (0 von 10"
                + " Passagen) statt mindestens 50 %: suche site:dguv.de", SearchPlanQueue.thinDetailGerman(gaps, "a",
                both));
        assertEquals("15 verschiedene Passagen, Schwelle 16", SearchPlanQueue.thinDetailGerman(gaps, "b", both));
        assertEquals("viel Wiederholung: 20 Passagen, aber nur 4 verschiedene, aus 9 Quellen",
                SearchPlanQueue.thinDetailGerman(gaps, "c", both));
        assertEquals(-1, EvidenceGaps.Gaps.NONE.getDistinctPassages("a"));
    }

    private static EvidenceGaps.Gaps weak(String nodeId) {
        return new EvidenceGaps.Gaps("snap", Collections.singletonMap(nodeId,
                Collections.singletonList("WEAK: only 15 distinct passages, the plan researches a node until 16")),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.singletonList(nodeId), Collections.singletonMap(nodeId, 15));
    }

    /**
     * A boundary whose analysis has not settled plans from the source counts as before, but forgets no node a check
     * found enough: Beta (no own sources, enough by the check of boundary 1) stays covered and is not planned again.
     * No finding of the old check decides there (it never saw cycle 2): Alpha, thin at boundary 1, now has its own
     * sources and no finding, so the plan ends covered and claims no thin evidence it did not check.
     */
    @Test
    public void aBoundaryWithoutASettledAnalysisForgetsNoNodeTheLastCheckCovered() throws Exception {
        betaWithoutOwnSources(PlanQueueHarness.ok("b", 18));
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 15),
                PlanQueueHarness.ok("b", 18))); // no analysis at boundary 2
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete(); // boundary 1: Alpha thin, Beta enough by the check
        assertEquals(1, h.plannerRequests.size());
        h.completeAll(10); // cycle 2 for Alpha up to boundary 2
        assertEquals("no cycle 3", 1, h.plannerRequests.size());
        assertEquals(1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.COVERED, h.outcomes.get(0).getReason());
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertTrue(outcome.getUncovered().isEmpty());
        assertTrue(outcome.getThin().isEmpty());
        assertTrue(h.store.loadLastCheck().contains(EvidenceGaps.SOURCE_COUNTS));
        SearchPlanQueue reopened = h.queue(caps().withDeepeningCycles(3), BAR);
        assertTrue("Beta stays covered after a restart", reopened.outcome().getUncovered().isEmpty());
    }

    /**
     * A node a real check passes over (the book's frame is no theme of the analysis) and whose own searches did not
     * bring its sources is without covering sources, not "not checked yet": no check will ever look at it.
     */
    @Test
    public void aNodeARealCheckPassesOverIsNamedWithoutSources() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2", "a3", "a4"));
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 20)));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete(); // boundary 1: the check knows Alpha only
        h.stopDuringSearch();
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(Collections.singletonList("Beta"), outcome.getUncovered());
        assertTrue(outcome.getUnchecked().isEmpty());
        String gate = ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, true);
        assertTrue(gate, gate.startsWith("1 Thema hat noch keine deckenden Quellen: Beta. "));
    }

    /** At the source limit of the Sources phase no search of it runs: the gate advises none and names the limit. */
    @Test
    public void atThePhasesSourceLimitTheGateAdvisesNoSearch() {
        List<String> none = Collections.emptyList();
        String de = ResearchAgentSessionGateAccess.gate(Collections.singletonList("Beta"),
                Collections.<String, String>emptyMap(), none, -1, 3, 0, none, false,
                SearchPlanQueue.CheckBefore.NONE, true, true);
        assertEquals("1 Thema hat noch keine deckenden Quellen: Beta. 3 geplante Suchen liefen nicht: die"
                + " Quellengrenze der Quellenphase ist erreicht. In der Quellenphase läuft keine weitere Suche mehr;"
                + " gib die Quellen frei (/approve).", de);
        String en = ResearchAgentSessionGateAccess.gate(Collections.singletonList("Beta"),
                Collections.<String, String>emptyMap(), none, -1, 3, 0, none, true,
                SearchPlanQueue.CheckBefore.NONE, true, false);
        assertTrue(en, en.contains("3 planned queries have not run: the source limit of the Sources phase is"
                + " reached."));
        assertFalse(en, en.contains("/request-changes"));
        // without the limit, a plan stopped with no theme open asks to resume it, not to search "for them"
        String resume = ResearchAgentSessionGateAccess.gate(none, Collections.<String, String>emptyMap(), none, -1,
                1, 0, none, false, SearchPlanQueue.CheckBefore.NONE, false, true);
        assertEquals("1 geplante Suche lief nicht (der Suchplan wurde angehalten). Verlange Änderungen mit einer"
                + " Suche als Kommentar (/request-changes …), damit der Suchplan weiterläuft, oder gib die Quellen so"
                + " frei (/approve).", resume);
    }

    /** A review that ends after the user stopped the plan changes nothing: the boundary it served was abandoned. */
    @Test
    public void aReviewThatEndsAfterAStopKeepsNothing() throws Exception {
        alphaAndBeta();
        alphaStaysThin(1);
        final SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete(); // boundary 1: snap-1 kept, cycle 2 for Alpha
        assertTrue(h.store.loadLastCheck().contains("snap-1"));
        queue.setGapReview(new SearchPlanQueue.GapReview() {
            public EvidenceGaps.Gaps atCycleBoundary(java.util.Collection<String> active,
                                                     java.util.Collection<SearchPlanEntry> entries) {
                return atCycleBoundary(active, entries, BAR);
            }

            @Override
            public EvidenceGaps.Gaps atCycleBoundary(java.util.Collection<String> active,
                                                     java.util.Collection<SearchPlanEntry> entries,
                                                     CoverageQuality bar) {
                queue.stop(); // the user stops while the review waits for the analysis
                return EvidenceGaps.of(PlanQueueHarness.analysis("snap-late", PlanQueueHarness.ok("a", 30),
                        PlanQueueHarness.ok("b", 30)), active, entries, Collections.<String>emptyList(), 3, 3, bar);
            }
        }, new java.util.concurrent.Executor() {
            public void execute(Runnable command) {
                command.run();
            }
        });
        h.completeAll(10); // cycle 2 ends: the boundary's review comes back after the stop
        String kept = h.store.loadLastCheck();
        assertTrue(kept, kept.contains("snap-1"));
        assertFalse(kept, kept.contains("snap-late"));
        assertEquals(Collections.singletonList("Alpha"), queue.outcome().getUncovered());
    }

    /**
     * A gate comment's search (no node) that brought sources after the last check: what that check found is named as
     * from before the later searches, not as the state now.
     */
    @Test
    public void aCommentSearchAfterTheLastCheckMarksItsFindingsAsFromBefore() throws Exception {
        betaWithoutOwnSources(new EvidenceGaps.NodeEvidence("b", EvidenceGaps.Status.MISSING, 0, 0, 0,
                Collections.<String>emptyList()));
        h.found("Beta Förderprogramme", Arrays.asList("b5", "b6", "b7"));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete(); // boundary 1: Beta MISSING, cycle 2 for Beta
        h.stopDuringSearch();
        assertEquals(SearchPlanQueue.CheckBefore.NONE, queue.outcome().getCheckBefore());
        String gate = ResearchAgentSessionGateAccess.gate(queue.outcome(), h.pending(), 0, true);
        assertTrue(gate, gate.startsWith("1 Thema hat noch keine deckenden Quellen: Beta. "));
        queue.addPriority("priority-t1", "research", "Beta Förderprogramme", "Changes requested: Beta Förderprogramme");
        queue.run();
        h.complete(); // the comment's search runs first and brings three sources
        h.stopDuringSearch(); // then the plan's next search, stopped
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(SearchPlanQueue.CheckBefore.LATER_SEARCHES, outcome.getCheckBefore());
        assertFalse(outcome.isCheckBeforeFollowUp());
        String after = ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, true);
        assertTrue(after, after.startsWith("Bei der letzten Zyklusprüfung, vor späteren Suchen, hatte 1 Thema keine"
                + " deckenden Quellen: Beta. Keine Zyklusprüfung hat die Quellen der späteren Suchen bisher gesehen. "));
        String english = ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, false);
        assertTrue(english, english.startsWith("At the last cycle check, before later searches, 1 node had no covering"
                + " sources: Beta. No cycle check has seen the later searches' sources yet. "));
    }

    /**
     * A node with a finding but without its sources (one source, as the cycle line's "too few sources") is named
     * without covering sources, and the gate advises searching for it.
     */
    @Test
    public void aNodeWithAFindingButTooFewSourcesIsNamedWithoutCoveringSourcesAndSearchedFor() throws Exception {
        betaWithoutOwnSources(new EvidenceGaps.NodeEvidence("b", EvidenceGaps.Status.UNCONFIRMED, 5, 4, 1, 1,
                Collections.<String>emptyList()));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete(); // boundary 1: Beta UNCONFIRMED from one source
        assertEquals(Collections.singletonMap("Beta", SearchPlanQueue.CycleCheck.Kind.FEW_SOURCES),
                h.cycleChecks.get(0).getOpen());
        h.stopDuringSearch();
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(Collections.singletonList("Beta"), outcome.getUncovered());
        assertTrue(outcome.getThin().isEmpty());
        assertTrue(outcome.getUnchecked().isEmpty());
        String gate = ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, true);
        assertTrue(gate, gate.startsWith("1 Thema hat noch keine deckenden Quellen: Beta. "));
        assertTrue(gate, gate.contains("Verlange Änderungen mit einer Suche als Kommentar (/request-changes …), um"
                + " nach ihnen zu suchen"));
    }

    /** A theme whose base query a concept change renewed after the check is one the check never looked at. */
    @Test
    public void aThemeRenewedSinceTheCheckIsNotCoveredByIt() throws Exception {
        betaWithoutOwnSources(PlanQueueHarness.ok("b", 18));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.complete();
        h.complete();
        assertTrue(queue.outcome().getUncovered().isEmpty());
        assertTrue(queue.overview(), queue.overview().contains("- Beta: covered"));
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Förderung")), new HashMap<String, List<String>>());
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(Collections.singletonList("Beta"), outcome.getUnchecked());
        assertEquals(Collections.singletonList("Beta"), outcome.getUncovered());
        SearchPlanQueue reopened = h.queue(caps().withDeepeningCycles(3), BAR);
        assertEquals("the kept file says the same", Collections.singletonList("Beta"),
                reopened.outcome().getUnchecked());
    }

    /** A follow-up research dropped before it searched (cancelled while planned) is no follow-up after the plan. */
    @Test
    public void aFollowUpDroppedBeforeItSearchedDoesNotCountAsAfterThePlan() throws Exception {
        alphaAndBeta();
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 20),
                PlanQueueHarness.ok("b", 20)));
        SearchPlanQueue queue = h.queue(caps().withDeepeningCycles(3), BAR);
        queue.run();
        h.completeAll(4);
        String followUp = queue.addPriority(SearchPlanQueue.BOOK_GAP_PREFIX + "r-1", "nachrecherche",
                "Nachrecherche Alpha", "Nachrecherche F01");
        assertTrue(queue.outcome().isAfterFollowUp());
        assertTrue(queue.drop(followUp, "Nachrecherche abgebrochen"));
        assertFalse("nothing of it searched", queue.outcome().isAfterFollowUp());
        assertFalse(SearchPlanQueue.followUpAfterPlan(h.store.loadEntries().values()));
    }

    /**
     * Alpha's base query brings four sources, Beta's finds nothing; the check of boundary 1 finds Alpha enough and
     * Beta as {@code beta} says.
     */
    private void betaWithoutOwnSources(EvidenceGaps.NodeEvidence beta) throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2", "a3", "a4"));
        h.analyses.put(1, PlanQueueHarness.analysis("snap-1", PlanQueueHarness.ok("a", 20), beta));
    }

    /** The coverage of one node as the plan reads it now. */
    private SearchPlanCoverage.NodeCoverage coverageOf(String nodeId) throws Exception {
        return SearchPlanCoverage.of(h.store.loadRecord(), h.store.loadEntries().values(), caps(), sourcesOf())
                .get(nodeId);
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
