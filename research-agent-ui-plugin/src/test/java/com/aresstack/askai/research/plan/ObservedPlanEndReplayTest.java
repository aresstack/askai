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
 * <li>The bkw1 plan (session f588c09c): its first cycle never ended; 24 searches ran, all on the root, 82 planned
 * searches still waited when the user stopped it by hand. On 11 Dec the follow-up research of a book run
 * (/research-book-gaps) ran on it, 5 searches with 14 sources, and the gate after /finish-sources still said in English
 * that the four themes had no covering sources and advised running the 82 searches, although the book cited 18 to 35
 * sources per chapter of them.</li>
 * <li>The round-5 plan (Balkonkraftwerke, phase 2): every theme had its sources after its first cycle, but only the
 * frame theme and the legal theme had read a source from a primary publisher; Technik und Komponenten,
 * Wirtschaftlichkeit and Montage und Sicherheit had read guides, shops and forums only. Replayed with the hosts each
 * theme read, under the primary source rule.</li>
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
                + " targeted way. The search plan in all: 74 sources from 66 domains, 22 queries run in 4 research"
                + " cycles.", outcome.text());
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
        assertEquals("The last cycle check found thin evidence for 1 node: Entstehung und"
                + " Organisation (15 distinct passages, threshold 16). 1 planned query has not run (the search plan was"
                + " stopped). 101 further searches the page workers suggested are kept for another research cycle and"
                + " were not run: \"" + held.get(0) + "\", \"" + held.get(1) + "\", \"" + held.get(2) + "\" and 98"
                + " more. Request changes with a search as the comment (/request-changes …) to resume the search plan, or approve the sources as they are.", gate);
        assertFalse(gate, gate.contains("no covering sources"));
        assertFalse(gate, gate.contains("waited"));
        assertTrue(h.outcomes.isEmpty());
    }

    // ---- the bkw1 plan -------------------------------------------------------------------------------

    private static final String[][] BKW1_THEMES = {
            {"b0", "Balkonkraftwerke", "Balkonkraftwerk"},
            {"b1", "Technik und Komponenten", "Balkonkraftwerk Technik Komponenten"},
            {"b2", "Rechtliche Regeln und Anmeldung", "Balkonkraftwerk Anmeldung Recht"},
            {"b3", "Wirtschaftlichkeit und Förderung", "Balkonkraftwerk Förderung Wirtschaftlichkeit"},
            {"b4", "Montage, Sicherheit und Fehler", "Balkonkraftwerk Montage Sicherheit"}};

    private static final String BKW1_UNCHECKED = "Technik und Komponenten, Rechtliche Regeln und Anmeldung,"
            + " Wirtschaftlichkeit und Förderung, Montage, Sicherheit und Fehler";

    /**
     * The bkw1 plan up to the user's stop: 30 searches planned for the root and 19 for each other theme, 106, of which
     * 24 of the root ran and accepted 54 sources from 44 domains (the run reached them through the page workers'
     * suggestions of an older build; here they are planned variants); stopped by hand while the 25th ran.
     */
    private SearchPlanQueue bkw1UpToTheStop() throws Exception {
        Map<String, List<String>> queries = new LinkedHashMap<String, List<String>>();
        List<com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node> nodes =
                new ArrayList<com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node>();
        for (String[] theme : BKW1_THEMES) {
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
        return queue;
    }

    @Test
    public void theBkw1PlanStoppedInItsFirstCycleCallsTheFourThemesNotCheckedYetNotWithoutSources()
            throws Exception {
        SearchPlanQueue queue = bkw1UpToTheStop();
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

        // no cycle check ran: what the root's sources say about the four themes is not known, so they are not checked
        // yet, never "without covering sources"; without a follow-up research the stopped plan's searches are the way
        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertEquals(4, outcome.getUncovered().size());
        assertEquals(outcome.getUncovered(), outcome.getUnchecked());
        assertTrue(outcome.getThin().isEmpty());
        assertFalse(outcome.isAfterFollowUp());
        assertEquals("4 nodes are not checked yet: " + BKW1_UNCHECKED + ". Their own planned searches have not"
                + " brought enough sources, and there is no cycle check of their evidence; sources from other"
                + " searches may cover them. 82 planned queries have not run (the search plan was stopped). Request"
                + " changes with a search as the comment (/request-changes …) to search for them, or approve the sources as they are.",
                ResearchAgentSessionGateAccess.gate(outcome, h.pending()));
        assertEquals("Noch nicht geprüft sind 4 Themen: " + BKW1_UNCHECKED + ". Ihre eigenen geplanten Suchen"
                + " brachten noch nicht genug Quellen, und es liegt keine Zyklusprüfung ihrer Belege vor; Quellen aus"
                + " anderen Suchen können sie decken. 82 geplante Suchen liefen nicht (der Suchplan wurde angehalten)."
                + " Verlange Änderungen mit einer Suche als Kommentar (/request-changes …), um nach ihnen zu suchen, oder gib die Quellen so frei (/approve).",
                ResearchAgentSessionGateAccess.gate(outcome, h.pending(), 0, true));
    }

    /**
     * What happened on 11 Dec: after the stop, /research-book-gaps put 5 searches without a node into the plan and ran
     * only them (14 sources), then the user finished the Sources. The gate speaks German, calls the four themes not
     * checked yet and leads to the approval; the stopped plan's 82 searches are named, never advised.
     */
    @Test
    public void afterTheFollowUpResearchTheBkw1GateSpeaksGermanAndAdvisesNoneOfTheStoppedPlansSearches()
            throws Exception {
        SearchPlanQueue queue = bkw1UpToTheStop();
        List<String> ids = new ArrayList<String>();
        int source = 0;
        for (int k = 1; k <= 5; k++) {
            String query = "Balkonkraftwerk Nachrecherche Frage F0" + k;
            List<String> found = new ArrayList<String>();
            for (int i = 0; i < (k <= 4 ? 3 : 2); i++) {
                found.add("nach" + (++source));
            }
            h.found(query, found);
            ids.add(queue.addPriority(SearchPlanQueue.BOOK_GAP_PREFIX + "r1-" + k, "nachrecherche", query,
                    "Nachrecherche F0" + k));
        }
        assertEquals(14, source);
        assertTrue(queue.runOnly(ids));
        h.completeAll(5);
        assertFalse(queue.isRunning());
        assertEquals("the bounded run's end", 1, h.outcomes.size());
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, h.outcomes.get(0).getReason());
        int followUpPending = 0;
        int planPending = 0;
        for (SearchPlanEntry entry : h.store.loadEntries().values()) {
            if (entry.getStatus() == SearchPlanEntry.Status.PENDING) {
                if (entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                    followUpPending++;
                } else {
                    planPending++;
                }
            }
            if (entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                assertEquals("a follow-up search has no node", "", entry.getNodeId());
            }
        }
        assertEquals(0, followUpPending);
        assertEquals(82, planPending);

        SearchPlanQueue.Outcome outcome = queue.outcome();
        assertTrue(outcome.isAfterFollowUp());
        assertEquals(outcome.getUncovered(), outcome.getUnchecked());
        String gate = ResearchAgentSessionGateAccess.gate(outcome, planPending, followUpPending, true);
        assertEquals("Noch nicht geprüft sind 4 Themen: " + BKW1_UNCHECKED + ". Ihre eigenen geplanten Suchen"
                + " brachten noch nicht genug Quellen, und es liegt keine Zyklusprüfung ihrer Belege vor; Quellen aus"
                + " anderen Suchen können sie decken. 82 geplante Suchen des angehaltenen Suchplans liefen nicht; sie gehören nicht zur Nachrecherche (/research-book-gaps). Gib die Quellen frei (/approve);"
                + " /start-book-run schreibt das Buch dann mit ihnen neu und nennt die Fragen, die offen bleiben."
                + " Verlangst du Änderungen mit einer Suche als Kommentar (/request-changes …), läuft sie und danach"
                + " auch der angehaltene Suchplan weiter (82 Suchen).", gate);
        for (String english : Arrays.asList("node", "covering", "sources yet", "planned queries", "Request changes",
                "approve the sources")) {
            assertFalse(english + ": " + gate, gate.contains(english));
        }
        assertFalse(gate, gate.contains("keine deckenden Quellen"));
        assertFalse(gate, gate.contains("Verlange Änderungen"));
        String english = ResearchAgentSessionGateAccess.gate(outcome, planPending, followUpPending, false);
        assertTrue(english, english.contains(" 82 planned queries of the stopped search plan did not run; they are not part of the follow-up research (/research-book-gaps). Approve the sources (/approve); /start-book-run"
                + " then writes the book again with them and lists the questions that stay open. Requesting changes"
                + " with a search as the comment (/request-changes …) runs it and then resumes the stopped search plan"
                + " too (82 queries)."));
        assertFalse(english, english.contains("Request changes with a search as the comment"));
        assertFalse(english, english.contains("no covering sources"));
    }

    /**
     * Had a cycle check run on the root's material and found the four themes' evidence enough, the themes would count
     * as covered, whatever search found the sources of their passages: the gate then names only the stopped searches.
     */
    @Test
    public void aCycleCheckThatFindsTheFourThemesEnoughCoversThemThoughTheirOwnSearchesNeverRan() throws Exception {
        bkw1UpToTheStop();
        SearchPlanCoverage.NodeCoverage technik = coverage().get("b1");
        assertFalse(technik.hasItsSources());
        assertTrue(technik.getSources().isEmpty());
        EvidenceGaps.Gaps check = EvidenceGaps.of(PlanQueueHarness.analysis("analysis-bkw1",
                PlanQueueHarness.ok("b0", 40), PlanQueueHarness.ok("b1", 22), PlanQueueHarness.ok("b2", 18),
                PlanQueueHarness.ok("b3", 17), PlanQueueHarness.ok("b4", 25)),
                Arrays.asList("b0", "b1", "b2", "b3", "b4"), h.store.loadEntries().values(),
                Collections.<String>emptyList(), 3, 3, HANSE_BAR);
        assertTrue(SearchPlanCoverage.checked(check));
        for (String node : Arrays.asList("b1", "b2", "b3", "b4")) {
            SearchPlanCoverage.NodeCoverage nc = coverage().get(node);
            assertTrue(node, SearchPlanCoverage.covered(nc, check));
            assertTrue(node, SearchPlanCoverage.hasItsSources(nc, check));
            assertFalse(node + " without the check", SearchPlanCoverage.covered(nc, EvidenceGaps.Gaps.NONE));
        }
        // one theme below the bar stays thin, with what the check found, in either language
        EvidenceGaps.Gaps thin = EvidenceGaps.of(PlanQueueHarness.analysis("analysis-bkw1b",
                PlanQueueHarness.ok("b0", 40), PlanQueueHarness.ok("b1", 22), PlanQueueHarness.ok("b2", 9),
                PlanQueueHarness.ok("b3", 17), PlanQueueHarness.ok("b4", 25)),
                Arrays.asList("b0", "b1", "b2", "b3", "b4"), h.store.loadEntries().values(),
                Collections.<String>emptyList(), 3, 3, HANSE_BAR);
        assertFalse(SearchPlanCoverage.covered(coverage().get("b2"), thin));
        assertEquals("9 distinct passages, threshold 16", SearchPlanQueue.thinDetail(thin, "b2", HANSE_BAR));
        assertEquals("9 verschiedene Passagen, Schwelle 16",
                SearchPlanQueue.thinDetailGerman(thin, "b2", HANSE_BAR));
    }

    // ---- the round-5 plan ----------------------------------------------------------------------------

    private static final String R5_FRAME = "Balkonkraftwerke: Technik, Recht und Wirtschaftlichkeit";
    private static final String R5_TECH = "Technik und Komponenten";
    private static final String R5_LAW = "Rechtliche Regeln und Anmeldung";
    private static final String R5_ECON = "Wirtschaftlichkeit";
    private static final String R5_MOUNT = "Montage und Sicherheit";

    /** The themes of the round-5 plan in its order: id, label, base query. */
    private static final String[][] R5_THEMES = {
            {"r0", R5_FRAME, "Balkonkraftwerke: Technik, Recht und Wirtschaftlichkeit Balkonkraftwerke Technik"
                    + " Praxisbuch"},
            {"r1", R5_TECH, "Technik und Komponenten Balkonkraftwerke Recht Wirtschaftlichkeit"},
            {"r2", R5_LAW, "Rechtliche Regeln und Anmeldung Balkonkraftwerke Technik Recht"},
            {"r3", R5_ECON, "Wirtschaftlichkeit Balkonkraftwerke Technik Recht"},
            {"r4", R5_MOUNT, "Montage und Sicherheit Balkonkraftwerke Technik Recht"}};

    /**
     * The host of every source each theme read in phase 2 of round 5, as measured (47 sources from 40 domains; a host
     * twice is two sources). Under the shipped address rules (list entries and the public-body name rule, {@link
     * PrimarySources#isPrimaryAddress}) the frame theme read four primary sources (VDE Verlag, Bundesnetzagentur,
     * Bundeswirtschaftsministerium, recht.nrw.de), Technik und Komponenten one (VDE Verlag), the legal theme one
     * (Bundesnetzagentur), the other two none; vde.com, an association, is none. Round 5 itself counted VDE Verlag,
     * the publisher of the DIN VDE norms, as no primary source: the list names it a norm publisher only since the
     * review of round 6T, so round 5 sent Technik und Komponenten into a further cycle too.
     */
    private static final String[][] R5_READ = {
            {"www.vde.com", "www.vde-verlag.de", "www.dehn.de", "www.bundesnetzagentur.de", "mini-solar.com",
                    "www.blueparc.de", "www.calculytic.com", "recht.nrw.de", "www.bundeswirtschaftsministerium.de",
                    "energis.de"},
            {"www.balkonkraftwerk-kompendium.de", "www.solku.de", "solarkasten.de", "balkonkraftwerk-abc.de",
                    "www.infranken.de", "unser-balkonkraftwerk.de", "www.energie-experten.org", "gartenpanda.de",
                    "www.futura-sciences.com", "www.antpedia.com", "www.vde-verlag.de"},
            {"www.unternehmer-innovation.de", "stromversorgung.biz", "www.bundesnetzagentur.de", "www.infranken.de",
                    "solaranbieter-vergleich.com", "ratgeber-balkonkraftwerk.de", "balkonpilot.de",
                    "balkonkraftwerk-abc.de", "www.solaranlage-ratgeber.de"},
            {"www.fachwerte.de", "www.fachwerte.de", "www.sunenergyxt.com", "sw-projektentwicklung.com",
                    "www.ecoflow.com", "www.homeandsmart.de", "deutsche-rechner.de"},
            {"www.photovoltaikforum.com", "www.photovoltaikforum.com", "kanzlei-herfurtner.de", "sonnigo.de",
                    "bau-blog.com", "www.fachwerte.de", "photovoltaik-ratgeber.net", "www.fertighausexperte.com",
                    "roder.com", "www.photovoltaik.info"}};

    /**
     * The primary sources among theme {@code t}'s read sources under the shipped address rules (round 5 measured 3,
     * 0, 1, 0, 0), as the analysis counts them.
     */
    private static int r5Primary(int t) {
        int primary = 0;
        for (String host : R5_READ[t]) {
            if (PrimarySources.isPrimaryAddress(host)) {
                primary++;
            }
        }
        return primary;
    }

    private static final String R5_DUE = R5_ECON + ", " + R5_MOUNT;

    /**
     * The round-5 plan at the end of its first cycle: every theme's read sources come from its base query (the run
     * reached them through four searches per theme), the frame theme's one parked hit with a primary address is on
     * the Bundeswirtschaftsministerium, and the page workers' suggestions held for cycle 2 include, of the run's held
     * list, two of Technik und Komponenten (one names a norm), one of Wirtschaftlichkeit (none of its 15 named a
     * primary source) and two of Montage und Sicherheit (one names a norm). The analysis of every boundary finds each
     * theme with enough evidence and counts the primary sources among its passages' sources under the
     * shipped address rules.
     */
    private void round5Plan() throws Exception {
        List<com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node> nodes =
                new ArrayList<com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node>();
        for (String[] theme : R5_THEMES) {
            nodes.add(PlanQueueHarness.node(theme[0], theme[1], theme[2]));
        }
        h.build(nodes, new LinkedHashMap<String, List<String>>());
        for (int t = 0; t < R5_THEMES.length; t++) {
            List<String> found = new ArrayList<String>();
            for (int s = 0; s < R5_READ[t].length; s++) {
                String id = R5_THEMES[t][0] + "-" + (s + 1);
                found.add(id);
                h.domains.put(id, R5_READ[t][s]);
            }
            h.found(R5_THEMES[t][2], found);
        }
        // plan-0001 is the frame theme's base query
        h.parked.add(new SearchPlanQueue.ParkedHit("r0-parked",
                "https://www.bundeswirtschaftsministerium.de/steckersolar.html", "Steckersolargeräte im Überblick",
                "plan-0001", "", 0.8));
        h.holdSuggestion("r1", R5_TECH, "Komponenten fürs Balkonkraftwerk im Überblick");
        h.holdSuggestion("r1", R5_TECH, "DIN VDE V 0126-95 DIN VDE 0100-751");
        h.holdSuggestion("r3", R5_ECON, "PVGIS Ertrag");
        h.holdSuggestion("r4", R5_MOUNT, "Montagevorschriften Balkonkraftwerk Windlast");
        h.holdSuggestion("r4", R5_MOUNT, "DIN EN 1991-1-4 Windlasten Berechnung");
        int[] primary = new int[R5_THEMES.length];
        for (int t = 0; t < primary.length; t++) {
            primary[t] = r5Primary(t);
        }
        assertEquals("VDE Verlag is a norm publisher", Arrays.toString(new int[]{4, 1, 1, 0, 0}),
                Arrays.toString(primary));
        for (int cycle = 1; cycle <= 2; cycle++) {
            round5Boundary(cycle, -1, 0);
        }
    }

    /**
     * What boundary {@code cycle}'s analysis says, with {@code extra} further sources, all primary, among the passages
     * of theme {@code theme} (-1: none).
     */
    private void round5Boundary(int cycle, int theme, int extra) {
        EvidenceGaps.NodeEvidence[] nodes = new EvidenceGaps.NodeEvidence[R5_THEMES.length];
        for (int t = 0; t < R5_THEMES.length; t++) {
            int more = t == theme ? extra : 0;
            nodes[t] = new EvidenceGaps.NodeEvidence(R5_THEMES[t][0], EvidenceGaps.Status.OK, 24, 20,
                    R5_READ[t].length + more, new java.util.HashSet<String>(Arrays.asList(R5_READ[t])).size() + more,
                    Collections.<String>emptyList(), Collections.<String, Integer>emptyMap(), r5Primary(t) + more);
        }
        h.analyses.put(cycle, PlanQueueHarness.analysis("analysis-r5-" + cycle, nodes));
    }

    /** The product's caps: three sources per theme, four searches per theme and cycle, the primary source rule on. */
    private static SearchPlanCoverage.Caps round5Caps() {
        SearchPlanCoverage.Caps caps = com.aresstack.askai.research.host.ResearchRuntimeSettings.loadSearchPlanCaps(
                null);
        assertTrue(caps.needsPrimarySource());
        return caps;
    }

    @Test
    public void round5PlanGetsOneFurtherCycleForThemesWithoutAReadPrimarySource() throws Exception {
        round5Plan();
        h.queue(round5Caps(), HANSE_BAR).run();
        for (int i = 0; i < R5_THEMES.length; i++) {
            h.complete();
        }
        // the boundary of cycle 1: the frame theme, Technik (VDE Verlag) and the legal theme are covered, the other
        // two get one cycle
        assertEquals(1, h.cycleChecks.size());
        SearchPlanQueue.CycleCheck check = h.cycleChecks.get(0);
        assertEquals(3, check.getCovered());
        Map<String, SearchPlanQueue.CycleCheck.Kind> open =
                new LinkedHashMap<String, SearchPlanQueue.CycleCheck.Kind>();
        open.put(R5_ECON, SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE);
        open.put(R5_MOUNT, SearchPlanQueue.CycleCheck.Kind.NO_PRIMARY_SOURCE);
        assertEquals(open, check.getOpen());
        assertEquals("Zyklus 1 geprüft: 3 von 5 Themen abgedeckt. Der Suchplan forscht in Zyklus 2 weiter zu:"
                + " Wirtschaftlichkeit (keine Primärquelle gelesen), Montage und Sicherheit (keine Primärquelle"
                + " gelesen). Diesen Themen fehlt eine gelesene Primärquelle (Gesetzestext, Behörde, Normungsgremium"
                + " oder Studie); Zyklus 2 sucht einmal gezielt danach.", SearchPlanQueue.cycleGoesOnLine(true, check));
        SearchPlanRecord record = h.store.loadRecord();
        assertEquals(2, record.getCycle());
        assertEquals(0, record.primaryCycleOf("r0"));
        assertEquals(0, record.primaryCycleOf("r1"));
        assertEquals(0, record.primaryCycleOf("r2"));
        assertEquals(1, record.primaryCycleOf("r3"));
        assertEquals(1, record.primaryCycleOf("r4"));
        assertEquals(1, h.plannerRequests.size());
        assertEquals(Arrays.asList("r3", "r4"), nodesOf(h.plannerRequests.get(0)));
        assertEquals(Collections.singletonList("NO PRIMARY SOURCE: none of the 7 sources read for this node comes from"
                + " a law or standards text, an authority or a scientific publisher (domains read: deutsche-rechner.de,"
                + " sw-projektentwicklung.com, www.ecoflow.com, www.fachwerte.de, www.homeandsmart.de). Aim the queries"
                + " at the node's primary sources: the law or regulation and its paragraph, the competent authority,"
                + " the standard and its number, a study."), h.plannerRequests.get(0).getNodes().get(0).getEvidence());

        // cycle 2 reads no primary source: the plan ends and names the two themes
        h.completeAll(30);
        assertEquals("one further cycle, not three", 1, h.plannerRequests.size());
        assertEquals(1, h.cycleChecks.size());
        for (String query : h.searched) {
            assertFalse("the frame theme's parked hit stays parked: " + query, query.contains("site:"));
        }
        List<String> cycle2 = new ArrayList<String>(h.searched.subList(R5_THEMES.length, h.searched.size()));
        List<String> expected = new ArrayList<String>(Collections.singletonList(
                "DIN EN 1991-1-4 Windlasten Berechnung"));
        for (int t : new int[]{3, 4}) {
            for (int j = 1; j <= 3; j++) {
                expected.add(PlanQueueHarness.cycleQuery(R5_THEMES[t][2], 2, j));
            }
        }
        assertEquals("the held suggestions naming a norm first, then the planner's searches; four per theme at most",
                expected, cycle2);
        for (SearchPlanEntry entry : h.store.loadEntries().values()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.CYCLE) {
                assertTrue(entry.getQuery(), entry.aimsAtPrimary());
            }
        }
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, outcome.getReason());
        assertEquals(Arrays.asList(R5_ECON, R5_MOUNT), outcome.getNoPrimary());
        assertEquals(Arrays.asList(R5_ECON, R5_MOUNT), outcome.getUncovered());
        assertEquals("Suchplan beendet: Jedes Thema hat seine Quellen, aber zu 2 Themen wurde keine Primärquelle"
                + " (Gesetzestext, Behörde, Normungsgremium oder Studie) gelesen, auch nicht im zusätzlichen Zyklus,"
                + " der gezielt danach suchte: " + R5_DUE + ". Füge selbst Suchen zu diesen Themen hinzu oder schließe"
                + " die Quellenphase mit diesen vermerkten Lücken ab. 4 Suchen, die beim Lesen der Seiten vorgeschlagen"
                + " wurden, blieben für einen weiteren Zyklus liegen und liefen nicht. Der Suchplan insgesamt: 47"
                + " Quellen aus 40 Domains, " + h.searched.size() + " Suchen in 2 Zyklen.", outcome.text(true));
        assertEquals(12, h.searched.size());
        assertTrue(outcome.report(), outcome.report().contains("- " + R5_FRAME + ": covered"));
        assertTrue(outcome.report(), outcome.report().contains("- " + R5_TECH + ": covered"));
        assertTrue(outcome.report(), outcome.report().contains("- " + R5_LAW + ": covered"));
        List<String> unsearched = outcome.getUnsearchedQueries();
        assertTrue("the held suggestions naming no primary source wait: " + unsearched,
                unsearched.contains("PVGIS Ertrag"));
        assertTrue("a covered theme's held suggestion waits, even one naming a norm: " + unsearched,
                unsearched.contains("DIN VDE V 0126-95 DIN VDE 0100-751"));
        assertFalse(unsearched.toString(), unsearched.contains("DIN EN 1991-1-4 Windlasten Berechnung"));
        String gate = com.aresstack.askai.research.agent.ResearchAgentSessionGateAccess.gate(h.queue.outcome(),
                h.pending(), 0, true);
        assertTrue(gate, gate.contains("2 Themen haben ihre Quellen, aber zu ihnen wurde keine Primärquelle"
                + " (Gesetzestext, Behörde, Normungsgremium oder Studie) gelesen: " + R5_DUE + ". "));
        assertFalse(gate, gate.contains("keine deckenden Quellen"));
        // a reopened session reads the same end from the record
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, h.queue(round5Caps(), HANSE_BAR).outcome()
                .getReason());
        assertEquals(Arrays.asList(R5_ECON, R5_MOUNT), h.queue.outcome().getNoPrimary());
    }

    @Test
    public void inRound5TheThemeThatReadsTheBundesnetzagenturInItsFurtherCycleIsCovered() throws Exception {
        round5Plan();
        String mountFirst = PlanQueueHarness.cycleQuery(R5_THEMES[4][2], 2, 1);
        h.found(mountFirst, Collections.singletonList("r4-11"));
        h.domains.put("r4-11", "www.bundesnetzagentur.de");
        round5Boundary(2, 4, 1);
        h.queue(round5Caps(), HANSE_BAR).run();
        h.completeAll(30);
        assertEquals(1, h.plannerRequests.size());
        int held = h.searched.indexOf("DIN EN 1991-1-4 Windlasten Berechnung");
        assertTrue("the held norm search runs first and finds nothing: " + h.searched,
                held >= 0 && held < h.searched.indexOf(mountFirst));
        assertFalse("Montage und Sicherheit's further searches stop once it read one", h.searched.contains(
                PlanQueueHarness.cycleQuery(R5_THEMES[4][2], 2, 2)));
        int found = 0;
        for (SearchPlanEntry entry : h.store.loadEntries().values()) {
            if (SearchPlanQueue.PRIMARY_FOUND.equals(entry.getNote())) {
                assertEquals("r4", entry.getNodeId());
                found++;
            }
        }
        assertEquals(2, found);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.NO_PRIMARY_SOURCE, outcome.getReason());
        assertEquals(Collections.singletonList(R5_ECON), outcome.getNoPrimary());
        assertEquals(Collections.singletonList(R5_ECON), outcome.getUncovered());
        assertTrue(outcome.report(), outcome.report().contains("- " + R5_MOUNT + ": covered"));
        assertTrue(outcome.text(true), outcome.text(true).contains("zu 1 Thema wurde keine Primärquelle"));
        assertTrue(outcome.text(true), outcome.text(true).contains(": " + R5_ECON + ". Füge selbst Suchen zu diesem"
                + " Thema hinzu"));
        assertTrue(outcome.text(true), outcome.text(true).endsWith(" Der Suchplan insgesamt: 48 Quellen aus 40"
                + " Domains, " + h.searched.size() + " Suchen in 2 Zyklen."));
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
