package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.domain.scope.TypedBlacklist;
import com.aresstack.askai.research.store.FileResearchTaskStore;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Plan PR 14 (D5): the plan build and merge, and the queue that runs it one query at a time — caps, coverage,
 * Stop, resume after a kill, deferred acquisitions, the keyword fallback note and the uncovered nodes.
 */
public class SearchPlanQueueTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private SearchPlanStore store;
    private FakePort port;
    private FakeSources sources;
    private boolean busy;
    private final List<SearchPlanQueue.Outcome> outcomes = new ArrayList<SearchPlanQueue.Outcome>();
    private Map<String, String> rejections = new HashMap<String, String>();
    private final List<SearchPlanEntry> ended = new ArrayList<SearchPlanEntry>();
    private long now = 1_000L;
    private int ids;

    private final Executor direct = new Executor() {
        public void execute(Runnable command) {
            command.run();
        }
    };

    @Before
    public void setUp() throws Exception {
        File project = temp.newFolder("project");
        store = new SearchPlanStore(new FileResearchTaskStore(new File(project, "tasks")), project);
        port = new FakePort();
        sources = new FakeSources();
    }

    private SearchPlanQueue queue(SearchPlanCoverage.Caps caps) {
        lastQueue = newQueue(caps, null);
        return lastQueue;
    }

    private SearchPlanQueue queue(SearchPlanCoverage.Caps caps, SearchPlanQueue.Replanner replanner) {
        lastQueue = newQueue(caps, replanner);
        return lastQueue;
    }

    private SearchPlanQueue newQueue(SearchPlanCoverage.Caps caps, SearchPlanQueue.Replanner replanner) {
        return new SearchPlanQueue(store, port, sources, new SearchPlanQueue.Busy() {
            public boolean busy() {
                return busy;
            }
        }, new SearchPlanQueue.Listener() {
            public void changed() {
            }

            public void finished(SearchPlanQueue.Outcome outcome) {
                outcomes.add(outcome);
            }

            @Override
            public void entryEnded(SearchPlanEntry entry) {
                ended.add(entry);
            }

            @Override
            public void queriesRejected(Map<String, String> rejected) {
                rejections.putAll(rejected);
            }
        }, direct, new SearchPlanQueue.Clock() {
            public long now() {
                return ++now;
            }
        }, caps, replanner);
    }

    private SearchPlanMerger.IdSource counter() {
        return new SearchPlanMerger.IdSource() {
            public String next() {
                return String.format("plan-%04d", ++ids);
            }
        };
    }

    static ConceptQueryPlan.Node node(String id, String label, String base) {
        return new ConceptQueryPlan.Node(id, label, Collections.singletonList(label), "", base);
    }

    private SearchPlanMerger.Result build(List<ConceptQueryPlan.Node> nodes, Map<String, List<String>> queries)
            throws Exception {
        SearchPlanMerger.Result result = SearchPlanMerger.merge(store.loadRecord(), store.loadEntries(), "research",
                1, "de", nodes, queries, counter(), ++now);
        store.saveAll(result.getChanged());
        store.saveRecord(result.getRecord());
        return result;
    }

    // ---- plan build and merge ------------------------------------------------------------------------

    @Test
    public void thePlanHoldsTheBaseQueryAndTheVariantsOfEveryNode() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Classloader Java", "Classloader Leck", "classloader java"));
        build(Arrays.asList(node("a", "Classloader", "Classloader Java"), node("b", "JPMS", "JPMS Java")), queries);
        List<SearchPlanEntry> entries = queue(caps(3, 4, 60)).entriesInOrder();
        assertEquals(3, entries.size()); // duplicate variant dropped, b keeps its base query
        assertEquals(SearchPlanEntry.Origin.BASE, entries.get(0).getOrigin());
        assertEquals(SearchPlanEntry.Origin.VARIANT, entries.get(1).getOrigin());
        assertEquals("JPMS Java", entries.get(2).getQuery());
        assertEquals("de", store.loadRecord().getLanguage());
    }

    @Test
    public void aRenamedLeafRunsAloneAndDoneEntriesOfOtherNodesStay() throws Exception {
        build(Arrays.asList(node("a", "Classloader", "Classloader Java"), node("b", "JPMS", "JPMS Java")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(1, 4, 60));
        sources.next = Arrays.asList("s1");
        sources.domains.put("s1", "a.example");
        queue.run();
        port.complete(false); // a done
        port.complete(false); // b done
        assertFalse(queue.isRunning());
        SearchPlanMerger.Result merged = build(Arrays.asList(node("a", "Classloader", "Classloader Java"),
                node("b", "JPMS-Layer", "JPMS-Layer Java")), Collections.<String, List<String>>emptyMap());
        assertEquals(1, merged.getAdded());
        int pending = 0;
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getStatus() == SearchPlanEntry.Status.PENDING) {
                pending++;
                assertEquals("b", entry.getNodeId());
                assertEquals("JPMS-Layer Java", entry.getQuery());
            }
        }
        assertEquals(1, pending);
        port.searched.clear();
        queue.run();
        assertEquals(Collections.singletonList("JPMS-Layer Java"), port.searched);
    }

    @Test
    public void requestResearchAddsAnEntryForANodeByLabelOrIdAndStartsNothing() throws Exception {
        // plan PR 15: the Sources assistant's request_research
        build(Arrays.asList(node("a", "Classloader", "Classloader Java"), node("b", "JPMS", "JPMS Java")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        String byLabel = queue.addForNode("jpms", "JPMS layers");
        String byId = queue.addForNode("a", "parent delegation");
        String free = queue.addForNode("no such card", "OSGi comparison");
        List<SearchPlanEntry> entries = queue.entriesInOrder();
        SearchPlanEntry last = entries.get(entries.size() - 1);
        assertEquals(free, last.getId());
        assertEquals("", last.getNodeId());
        assertEquals("b", entries.get(entries.size() - 3).getNodeId());
        assertEquals(byLabel, entries.get(entries.size() - 3).getId());
        assertEquals(byId, entries.get(entries.size() - 2).getId());
        assertEquals("a", entries.get(entries.size() - 2).getNodeId());
        assertTrue("nothing searched", port.searched.isEmpty());
        assertFalse(queue.isRunning());
    }

    @Test
    public void withoutAPlanRequestResearchAddsNothingAndTheOverviewIsEmpty() throws Exception {
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        assertNull(queue.addForNode("", "anything"));
        assertEquals("", queue.overview());
    }

    @Test
    public void theOverviewNamesTheCoveragePerNodeAndTheBoundedEntries() throws Exception {
        build(Arrays.asList(node("a", "Classloader", "Classloader Java"), node("b", "JPMS", "JPMS Java")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        for (int i = 0; i < SearchPlanQueue.OVERVIEW_ENTRIES + 3; i++) {
            queue.addForNode("", "extra query " + i);
        }
        String overview = queue.overview();
        assertTrue(overview, overview.contains("- Classloader: open"));
        assertTrue(overview, overview.contains("- JPMS: open"));
        assertTrue(overview, overview.contains("[pending] Classloader Java (Classloader)"));
        assertTrue(overview, overview.contains("more"));
        assertFalse(overview, overview.contains("extra query " + (SearchPlanQueue.OVERVIEW_ENTRIES + 2)));
    }

    @Test
    public void aRemovedNodeIsSkippedAndKeptInactive() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanRecord record = store.loadRecord();
        assertFalse(record.node("b").isActive());
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if ("b".equals(entry.getNodeId())) {
                assertEquals(SearchPlanEntry.Status.SKIPPED, entry.getStatus());
            }
        }
    }

    // ---- queue ---------------------------------------------------------------------------------------

    @Test
    public void queriesRunOneAfterAnotherInTheRecordedLanguage() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        assertEquals(1, port.searched.size());
        assertTrue(queue.hasRunningEntry());
        assertEquals("de", port.languages.get(0));
        assertEquals(SearchPlanQueue.PLANNED_RANKING, port.rankings.get(0));
        port.complete(false);
        assertEquals(Arrays.asList("Alpha Query", "Beta Query"), port.searched);
        port.complete(false);
        assertFalse(queue.isRunning());
        assertEquals(1, outcomes.size());
        assertEquals(Arrays.asList("A", "B"), outcomes.get(0).getUncovered()); // no sources: both exhausted
    }

    @Test
    public void theQueueWaitsWhileAnotherAcquisitionRuns() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        busy = true;
        queue.run();
        assertTrue(port.searched.isEmpty());
        busy = false;
        queue.kick();
        assertEquals(1, port.searched.size());
    }

    @Test
    public void aTypedSearchStartedDuringAPlannedQueryWaitsForItsEnd() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        final SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        final List<String> ran = new ArrayList<String>();
        assertTrue(queue.deferUntilEntryEnds(new Runnable() {
            public void run() {
                ran.add("typed");
                busy = true; // the typed search now runs
            }
        }));
        assertTrue(ran.isEmpty());
        port.complete(false);
        assertEquals(Collections.singletonList("typed"), ran);
        assertEquals(1, port.searched.size()); // the next planned query waits for the typed search
        busy = false;
        queue.kick();
        assertEquals(2, port.searched.size());
    }

    @Test
    public void deferredAcquisitionsAreReleasedOneAtATime() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        final List<String> ran = new ArrayList<String>();
        for (final String name : Arrays.asList("first", "second")) {
            queue.deferUntilEntryEnds(new Runnable() {
                public void run() {
                    ran.add(name);
                    busy = true;
                }
            });
        }
        port.complete(false);
        assertEquals(Collections.singletonList("first"), ran);
        busy = false;
        queue.kick();
        assertEquals(Arrays.asList("first", "second"), ran);
        assertEquals(1, port.searched.size());
        busy = false;
        queue.kick();
        assertEquals(2, port.searched.size());
    }

    @Test
    public void sourcesAcceptedBeforeAStopStillCount() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        queue.stop();
        sources.byRequest.put("req-1", Arrays.asList("s9"));
        port.fail("CANCELLED");
        SearchPlanEntry entry = queue.entriesInOrder().get(0);
        assertEquals(SearchPlanEntry.Status.PENDING, entry.getStatus());
        assertEquals(Collections.singletonList("s9"), entry.getAcceptedSourceIds());
    }

    @Test
    public void anExplicitRerunOfACoveredNodeRuns() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        sources.domains.put("s1", "one.example");
        sources.domains.put("s2", "two.example");
        sources.next = Arrays.asList("s1", "s2");
        SearchPlanQueue queue = queue(caps(2, 4, 60));
        queue.run();
        port.complete(false);
        assertNotNull(queue.rerun(queue.entriesInOrder().get(0).getId()));
        queue.run();
        assertEquals(2, port.searched.size());
    }

    @Test
    public void threeFailedQueriesInARowPauseThePlanWithTheFailureOnRecord() throws Exception {
        // live run 2026-11-09: Google blocked the search browser and the plan burnt 30 queries in 2.5 minutes
        Map<String, List<String>> variants = new java.util.HashMap<String, List<String>>();
        variants.put("a", Arrays.asList("Alpha Two", "Alpha Three", "Alpha Four", "Alpha Five"));
        build(Collections.singletonList(node("a", "A", "Alpha Query")), variants);
        SearchPlanQueue queue = queue(caps(3, 5, 60));
        queue.run();
        port.fail("The search failed: search engine presented an obstacle: challenge");
        port.fail("The search failed: search engine presented an obstacle: challenge");
        assertTrue("two failures are not yet a pause", outcomes.isEmpty());
        assertEquals(3, port.searched.size());
        port.fail("The search failed: search engine presented an obstacle: challenge");
        assertEquals(1, outcomes.size());
        SearchPlanQueue.Outcome outcome = outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.SEARCH_FAILED, outcome.getReason());
        assertFalse(queue.isRunning());
        assertEquals("no fourth query was sent against the blocked engine", 3, port.searched.size());
        assertTrue(outcome.text(), outcome.text().startsWith("Search plan paused: 3 planned searches in a row failed"));
        assertTrue(outcome.text(), outcome.text().contains("presented an obstacle: challenge"));
        assertTrue(outcome.text(), outcome.text().contains("remaining queries stay pending"));
        assertTrue(outcome.report(), outcome.report().contains("Reason: search_failed"));
        List<SearchPlanEntry.Status> statuses = new ArrayList<SearchPlanEntry.Status>();
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            statuses.add(entry.getStatus());
        }
        assertFalse("nothing is failed for good: " + statuses, statuses.contains(SearchPlanEntry.Status.FAILED));
        assertFalse("nothing is skipped: " + statuses, statuses.contains(SearchPlanEntry.Status.SKIPPED));
        assertFalse("nothing is done: " + statuses, statuses.contains(SearchPlanEntry.Status.DONE));
        // a later run starts with fresh chances
        queue.run();
        assertEquals(4, port.searched.size());
        port.fail("still blocked");
        port.fail("still blocked");
        assertEquals("the streak restarted with the run", 1, outcomes.size());
    }

    @Test
    public void aQueryThatSearchedResetsTheFailureStreak() throws Exception {
        Map<String, List<String>> variants = new java.util.HashMap<String, List<String>>();
        variants.put("a", Arrays.asList("Alpha Two", "Alpha Three", "Alpha Four", "Alpha Five"));
        build(Collections.singletonList(node("a", "A", "Alpha Query")), variants);
        SearchPlanQueue queue = queue(caps(3, 5, 60));
        queue.run();
        port.fail("blocked");
        port.fail("blocked");
        port.complete(false); // the engine answered (nothing found is still an answer)
        port.fail("blocked");
        port.fail("blocked");
        assertTrue("two failures after a success are not a pause", outcomes.isEmpty());
        assertTrue(queue.isRunning());
    }

    @Test
    public void stopCancelsTheCurrentQueryAndLeavesItPending() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        queue.stop();
        assertEquals(1, port.cancels);
        port.fail("CANCELLED");
        assertFalse(queue.isRunning());
        assertEquals(SearchPlanEntry.Status.PENDING, queue.entriesInOrder().get(0).getStatus());
        queue.run();
        assertEquals(2, port.searched.size());
        assertEquals("Alpha Query", port.searched.get(1));
    }

    @Test
    public void anEntryInterruptedByAKillIsPendingAgainAndRunsOnRun() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        queue(caps(3, 4, 60)).run(); // the app dies while the query runs
        assertEquals(SearchPlanEntry.Status.RUNNING, store.loadEntries().values().iterator().next().getStatus());
        store.resumeAfterInterruption(++now);
        SearchPlanQueue reopened = queue(caps(3, 4, 60));
        assertEquals(SearchPlanEntry.Status.PENDING, reopened.entriesInOrder().get(0).getStatus());
        assertFalse(reopened.isRunning()); // the plan runs again only on "Run search plan"
        port.searched.clear();
        reopened.run();
        assertEquals(Collections.singletonList("Alpha Query"), port.searched);
    }

    @Test
    public void aNodeIsCoveredOnlyOnceItsPlannedVariantsRanToo() throws Exception {
        // Live run 2026-11-09: every base query met the source minimum at once, the three variants per node were
        // skipped and the plan announced "all 5 nodes covered" after 6 of 19 queries. The variants are the node's
        // angles: they run, each with the node's source number as its cap.
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Query", "Alpha Variant"));
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")), queries);
        sources.domains.put("s1", "one.example");
        sources.domains.put("s2", "two.example");
        sources.domains.put("s3", "three.example");
        SearchPlanQueue queue = queue(caps(2, 4, 60));
        sources.next = Arrays.asList("s1", "s2");
        queue.run();
        assertEquals(2, port.caps.get(0).intValue());
        port.complete(false);
        assertEquals("the variant of a runs although a already has two sources", "Alpha Variant",
                port.searched.get(1));
        assertEquals("the variant keeps the node's source number as its cap", 2, port.caps.get(1).intValue());
        sources.next = Arrays.asList("s3");
        port.complete(false);
        assertEquals("Beta Query", port.searched.get(2));
        sources.next = Collections.emptyList();
        port.complete(false);
        assertEquals(Collections.singletonList("B"), outcomes.get(0).getUncovered());
        assertTrue(outcomes.get(0).report(), outcomes.get(0).report().contains(
                "A: covered (3 sources from 3 domains, 2 queries run"));
        SearchPlanEntry first = queue.entriesInOrder().get(0);
        assertEquals(Arrays.asList("s1", "s2"), first.getAcceptedSourceIds());
        SearchPlanEntry variant = queue.entriesInOrder().get(1);
        assertEquals(SearchPlanEntry.Status.DONE, variant.getStatus());
        assertEquals(Collections.singletonList("s3"), variant.getAcceptedSourceIds());
    }

    @Test
    public void oneDomainDoesNotCoverANode() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Query", "Alpha Variant"));
        build(Collections.singletonList(node("a", "A", "Alpha Query")), queries);
        sources.domains.put("s1", "one.example");
        sources.domains.put("s2", "one.example");
        sources.next = Arrays.asList("s1", "s2");
        SearchPlanQueue queue = queue(caps(2, 4, 60));
        queue.run();
        port.complete(false);
        assertEquals("Alpha Variant", port.searched.get(1));
    }

    @Test
    public void theQueryBudgetOfANodeHolds() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Query", "Alpha One", "Alpha Two"));
        build(Collections.singletonList(node("a", "A", "Alpha Query")), queries);
        SearchPlanQueue queue = queue(caps(3, 2, 60));
        queue.run();
        port.complete(false);
        port.complete(false);
        assertEquals(2, port.searched.size());
        assertFalse(queue.isRunning());
        assertEquals(SearchPlanEntry.Status.SKIPPED, queue.entriesInOrder().get(2).getStatus());
    }

    @Test
    public void thePhaseCapStopsTheQueue() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        sources.next = Arrays.asList("s1");
        SearchPlanQueue queue = queue(caps(3, 4, 1));
        queue.run();
        assertEquals(1, port.caps.get(0).intValue());
        port.complete(false);
        assertEquals(1, port.searched.size());
        assertTrue(outcomes.get(0).isPhaseCapReached());
    }

    /**
     * Live run 4 (2026-11-12): a fixed 60 sources were spent in cycle 1 of a five-node concept, the fifth node
     * starved and no second cycle could research it. With "Sources for the Sources phase" at 0 (automatic, the
     * default) the limit is what the node budgets allow, so the uncovered node gets its next cycle.
     */
    @Test
    public void anAutomaticPhaseCapLeavesTheSourcesTheNextCycleNeeds() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        sources.domains.put("s1", "one.example");
        sources.domains.put("s2", "two.example");
        sources.domains.put("s3", "three.example");
        sources.domains.put("s4", "four.example");
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = answer("b", "Beta Studie");
        SearchPlanQueue queue = queue(caps(3, 1, 0, 2), replanner);
        sources.next = Arrays.asList("s1", "s2", "s3");
        queue.run();
        port.complete(false); // Alpha Query: A covered
        sources.next = Arrays.asList("s4");
        port.complete(false); // Beta Query: B short of its sources
        assertEquals("every query may add the node's source number", Arrays.asList(3, 3), port.caps);
        assertTrue("4 of 12 sources (2 nodes × 3 × 2 cycles): no phase cap, the next cycle comes",
                outcomes.isEmpty());
        assertTrue(queue.isReplanning());
        assertEquals(1, replanner.requests.size());
        assertEquals(2, replanner.requests.get(0).getCycle());
        assertEquals("b", replanner.requests.get(0).getNodes().get(0).getId());
        replanner.deliver();
        assertEquals("Beta Studie", port.searched.get(2));
    }

    @Test
    public void theAutomaticPhaseCapIsWhatTheNodeBudgetsAllow() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanRecord record = store.loadRecord();
        // 2 active nodes × 3 sources per node × (4 planner + 1 publisher queries) × 3 cycles
        assertEquals(90, caps(3, 4, 0, 3).withPreferenceQueries(1).phaseSourcesFor(record));
        assertEquals("a configured limit stays the limit", 60, caps(3, 4, 60, 3).phaseSourcesFor(record));
        assertEquals(0, caps(3, 4, 0, 3).getPhaseSources());
    }

    @Test
    public void aKeywordFallbackIsNotedOnTheEntry() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        port.complete(true);
        assertEquals(SearchPlanQueue.KEYWORD_FALLBACK, queue.entriesInOrder().get(0).getNote());
    }

    @Test
    public void aGateCommentBecomesOnePriorityEntryWithItsCommentShown() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        StringBuilder longComment = new StringBuilder("Please find more on licensing");
        while (longComment.length() < 300) {
            longComment.append(" and more");
        }
        String query = SearchPlanQueue.priorityQuery(longComment.toString());
        assertTrue(query.length() <= 160);
        assertEquals("priority-t1", queue.addPriority("priority-t1", "research", query,
                "Changes requested: " + longComment));
        assertEquals("the effect is idempotent per transition", "priority-t1",
                queue.addPriority("priority-t1", "research", query, "again"));
        List<SearchPlanEntry> entries = queue.entriesInOrder();
        assertEquals(2, entries.size());
        assertEquals("priority-t1", entries.get(0).getId());
        assertTrue(entries.get(0).getNodeLabel().startsWith("Changes requested: Please find"));

        // a crash after the task but before the record: the replay links it again
        SearchPlanRecord record = store.loadRecord();
        store.saveRecord(record.withOrder(record.getOrder(), Collections.<String>emptyList()));
        assertEquals(1, queue.entriesInOrder().size());
        queue.addPriority("priority-t1", "research", query, "replay");
        assertEquals("priority-t1", queue.entriesInOrder().get(0).getId());
    }

    /** Live run 4, fix 5: the session hears of every ended entry with the sources it accepted. */
    @Test
    public void theListenerHearsOfAnEndedEntryWithItsAcceptedSources() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.addPriority("gap-sec-1-abc", "draft", "Funkortung Helm Baustelle", "Section: Ortung");
        sources.next = Arrays.asList("s-new");
        sources.domains.put("s-new", "dguv.example");
        queue.run();
        port.complete(false);
        assertEquals(1, ended.size());
        assertEquals("gap-sec-1-abc", ended.get(0).getId());
        assertEquals(Collections.singletonList("s-new"), ended.get(0).getAcceptedSourceIds());
        assertTrue("the acceptance time is kept", ended.get(0).getLastSourceAtMillis() > 0);
    }

    /** Codex on #222: a re-run of a gap search stays attributed to the gap; a plan entry's re-run gets a new id. */
    @Test
    public void aRerunKeepsAFixedIdInFrontAndAPlanIdIsNew() throws Exception {
        String again = SearchPlanQueue.againId("gap-sec-1-abc");
        assertTrue(again.startsWith("gap-sec-1-abc-plan-"));
        String twice = SearchPlanQueue.againId(again);
        assertTrue(twice.startsWith("gap-sec-1-abc-plan-"));
        assertEquals("no chain of suffixes", again.length(), twice.length());
        assertFalse(SearchPlanQueue.againId("plan-0001").startsWith("plan-0001-"));

        build(Arrays.asList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.addPriority("gap-sec-1-abc", "draft", "Funkortung Helm Baustelle", "Section: Ortung");
        queue.run();
        port.complete(false);
        port.complete(false);
        String rerun = queue.rerun("gap-sec-1-abc");
        assertTrue(rerun, rerun.startsWith("gap-sec-1-abc-plan-"));
        assertEquals("draft", store.loadEntries().get(rerun).getPhase());
    }

    @Test
    public void aPriorityEntryRunsFirstAndUserEditsReplaceEntries() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        String bId = queue.entriesInOrder().get(1).getId();
        assertNotNull(queue.edit(bId, "Beta Edited"));
        assertNotNull(queue.addPriority("research", "more on licensing"));
        assertNull(queue.edit("missing", "x"));
        queue.run();
        assertEquals("more on licensing", port.searched.get(0));
        port.complete(false);
        port.complete(false);
        assertEquals(Arrays.asList("more on licensing", "Alpha Query", "Beta Edited"), port.searched);
    }

    @Test
    public void searchEverythingAgainAddsPendingEntriesForEndedOnes() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        port.complete(false);
        assertEquals(1, queue.searchAgain());
        assertEquals(SearchPlanEntry.Status.PENDING, queue.entriesInOrder().get(1).getStatus());
    }

    @Test
    public void aDamagedPlanRecordFailsClosed() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        java.nio.file.Files.write(store.recordFile().toPath(), "{broken".getBytes("UTF-8"));
        try {
            store.loadRecord();
            org.junit.Assert.fail("a damaged plan must not load");
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException expected) {
            assertEquals(store.recordFile(), expected.getFile());
        }
    }

    // ---- research cycles (M2) ------------------------------------------------------------------------

    @Test
    public void anUncoveredNodeIsPlannedAgainFromAnotherAngleInTheNextCycle() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Query", "Alpha Variant"));
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")), queries);
        sources.domains.put("s1", "shop.example");
        sources.domains.put("s2", "two.example");
        sources.domains.put("s3", "three.example");
        sources.domains.put("s4", "four.example");
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = answer("a", "Alpha Studie DGUV", "Alpha Vorschrift");
        SearchPlanQueue queue = queue(caps(2, 4, 60, 2), replanner);
        sources.next = Arrays.asList("s1");
        queue.run();
        port.complete(false); // Alpha Query: one source, one domain
        sources.next = Collections.emptyList();
        port.complete(false); // Alpha Variant: nothing
        sources.next = Arrays.asList("s2", "s3");
        port.complete(false); // Beta Query: covered

        // cycle 1 is over, A is uncovered: the queue asks the planner instead of announcing coverage
        assertTrue(queue.isRunning());
        assertTrue(queue.isReplanning());
        assertTrue(outcomes.isEmpty());
        assertEquals(1, replanner.requests.size());
        ConceptQueryPlan.Request request = replanner.requests.get(0);
        assertEquals(2, request.getCycle());
        assertEquals(1, request.getNodes().size());
        assertEquals("a", request.getNodes().get(0).getId());
        assertEquals(Collections.singletonList("shop.example"), request.getNodes().get(0).getFoundDomains());
        assertTrue(request.getQueriesRun().containsAll(Arrays.asList("Alpha Query", "Alpha Variant", "Beta Query")));
        assertEquals(3, request.getMaxVariantsPerNode()); // the planner's per-call limit, never above the budget

        replanner.deliver();
        assertFalse(queue.isReplanning());
        assertEquals(2, store.loadRecord().getCycle());
        assertEquals("Alpha Studie DGUV", port.searched.get(3));
        int cycleEntries = 0;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.CYCLE) {
                cycleEntries++;
                assertEquals("a", entry.getNodeId());
            }
        }
        assertEquals(2, cycleEntries);
        sources.next = Arrays.asList("s4");
        port.complete(false); // A now has two sources from two domains — its second cycle query still runs
        assertTrue("A is not covered while a planned query of its cycle is pending", outcomes.isEmpty());
        assertEquals("Alpha Vorschrift", port.searched.get(4));
        sources.next = Collections.emptyList();
        port.complete(false); // Alpha Vorschrift: nothing new; every planned query of A ran → covered
        assertEquals(1, outcomes.size());
        SearchPlanQueue.Outcome outcome = outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.COVERED, outcome.getReason());
        assertEquals(2, outcome.getCycles());
        assertEquals(5, outcome.getQueriesRun());
        assertEquals(4, outcome.getSources());
        assertEquals(4, outcome.getDomains());
        assertTrue(outcome.text(), outcome.text().startsWith("Search plan finished: all 2 nodes are covered"));
        assertTrue(outcome.text(), outcome.text().contains("2 research cycles"));
        assertTrue(store.outcomeFile().isFile());
        assertTrue(outcome.report().contains("A: covered (2 sources from 2 domains, 4 queries run"));
        assertFalse(queue.isRunning());
    }

    @Test
    public void theGapReviewPlansAThinNodeAgainAndLeavesAWellCoveredOneAlone() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query"),
                node("c", "C", "Gamma Query")), queries);
        sources.domains.put("s1", "one.example");
        sources.domains.put("s2", "two.example");
        sources.domains.put("s3", "three.example");
        sources.domains.put("s4", "four.example");
        sources.domains.put("s5", "five.example");
        sources.domains.put("s6", "six.example");
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = answer("a", "Alpha Messwerte Studie");
        SearchPlanQueue queue = queue(caps(2, 4, 60, 2), replanner);
        final List<Collection<String>> asked = new ArrayList<Collection<String>>();
        queue.setGapReview(new SearchPlanQueue.GapReview() {
            public EvidenceGaps.Gaps atCycleBoundary(Collection<String> active, Collection<SearchPlanEntry> entries) {
                asked.add(new ArrayList<String>(active));
                return EvidenceGaps.of(analysis("snap-7", true,
                        Arrays.asList(
                                new EvidenceGaps.NodeEvidence("a", EvidenceGaps.Status.REDUNDANT, 20, 1, 10,
                                        Arrays.asList("sensor", "helmet")),
                                new EvidenceGaps.NodeEvidence("c", EvidenceGaps.Status.OK, 30, 25, 6,
                                        Arrays.asList("gamma"))),
                        Arrays.asList(new EvidenceGaps.NewTopic("Exoskeletons", Arrays.asList("lifting"), 9,
                                EvidenceGaps.Scope.IN, ""))),
                        active, entries, Collections.<String>emptyList(), 3, 3);
            }
        }, DIRECT_REVIEW);
        sources.next = Arrays.asList("s1", "s2");
        queue.run();
        port.complete(false); // Alpha Query: covered by its source count
        sources.next = Arrays.asList("s3", "s4");
        port.complete(false); // Beta Query: covered
        sources.next = Arrays.asList("s5", "s6");
        port.complete(false); // Gamma Query: covered, and the analysis finds C well covered

        assertEquals(1, asked.size());
        assertEquals(1, replanner.requests.size());
        ConceptQueryPlan.Request request = replanner.requests.get(0);
        assertEquals("only the node the analysis finds redundant", 1, request.getNodes().size());
        ConceptQueryPlan.Node a = request.getNodes().get(0);
        assertEquals("a", a.getId());
        assertEquals("REDUNDANT: 20 passages but only 1 distinct, from 10 sources", a.getEvidence().get(0));
        assertEquals("the material so far is about: sensor, helmet", a.getEvidence().get(1));
        assertEquals(Collections.singletonList("Exoskeletons: lifting"), request.getNewTopics());

        replanner.deliver();
        SearchPlanEntry planned = null;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.CYCLE) {
                planned = entry;
            }
        }
        assertEquals("Alpha Messwerte Studie", planned.getQuery());
        assertTrue(planned.getNote(), planned.getNote().contains("gap REDUNDANT")
                && planned.getNote().contains("analysis snap-7"));

        sources.next = Collections.emptyList();
        port.complete(false); // the last cycle ends: the analysis still finds A redundant
        assertEquals(1, outcomes.size());
        SearchPlanQueue.Outcome outcome = outcomes.get(0);
        assertEquals("ten sources saying the same are no coverage", Collections.singletonList("A"),
                outcome.getUncovered());
        assertTrue(outcome.report(), outcome.report().contains("A: uncovered (2 sources from 2 domains"));
        assertTrue(outcome.report(), outcome.report().contains("; analysis snap-7: REDUNDANT"));
        assertTrue(outcome.report(), outcome.report().contains("C: covered"));
    }

    @Test
    public void anUnsettledAnalysisReportsNoGapAndTheCyclePlansFromTheSourceCounts() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                new HashMap<String, List<String>>());
        sources.domains.put("s1", "one.example");
        sources.domains.put("s2", "two.example");
        FakeReplanner replanner = new FakeReplanner();
        SearchPlanQueue queue = queue(caps(2, 4, 60, 2), replanner);
        queue.setGapReview(new SearchPlanQueue.GapReview() {
            public EvidenceGaps.Gaps atCycleBoundary(Collection<String> active, Collection<SearchPlanEntry> entries) {
                return EvidenceGaps.of(analysis("snap-8", false, Collections.singletonList(
                        new EvidenceGaps.NodeEvidence("b", EvidenceGaps.Status.MISSING, 0, 0, 0,
                                Arrays.asList("beta"))),
                        Collections.<EvidenceGaps.NewTopic>emptyList()),
                        active, entries, Collections.<String>emptyList(), 3, 3);
            }
        }, DIRECT_REVIEW);
        sources.next = Collections.emptyList();
        queue.run();
        port.complete(false); // Alpha Query: nothing
        sources.next = Arrays.asList("s1", "s2");
        port.complete(false); // Beta Query: covered; sources still wait for processing, so "missing" is no gap

        ConceptQueryPlan.Request request = replanner.requests.get(0);
        assertEquals(1, request.getNodes().size());
        assertEquals("a", request.getNodes().get(0).getId());
        assertTrue(request.getNodes().get(0).getEvidence().isEmpty());
        assertTrue(request.getNewTopics().isEmpty());
    }

    /**
     * Live run 4 (2026-11-12): after cycle 1 every node counted as covered by its sources, "Implementierung" with
     * vendor pages only, and no second cycle ran. Under the plan's own bar the analysis' OK is not enough: the node
     * is WEAK, cycle 2 plans it with the finding and the mission's publisher query, and the outcome says so.
     */
    @Test
    public void aNodeCoveredByVendorPagesOnlyGetsASecondCycleAimedAtThePreferredSources() throws Exception {
        build(Arrays.asList(node("impl", "Implementierung", "Wearables Implementierung Kosten"),
                node("law", "Recht", "Wearables Datenschutz Recht")), new HashMap<String, List<String>>());
        sources.domains.put("s1", "wearable-vendor.example");
        sources.domains.put("s2", "linkedin.com");
        sources.domains.put("s3", "publikationen.dguv.de");
        sources.domains.put("s4", "e-recht24.de");
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = answer("impl", "Wearables Kosten Studie Unfallversicherung");
        SearchPlanQueue queue = queue(caps(2, 4, 60, 2), replanner);
        SourcePreference preference = CoverageQualityTest.run4Preference();
        queue.setSourcePreference(preference);
        queue.setCoverageQuality(CoverageQuality.of(16, 0.2, preference));
        final List<CoverageQuality> bars = new ArrayList<CoverageQuality>();
        queue.setGapReview(new SearchPlanQueue.GapReview() {
            public EvidenceGaps.Gaps atCycleBoundary(Collection<String> active, Collection<SearchPlanEntry> entries) {
                throw new AssertionError("the queue hands its bar to the review");
            }

            @Override
            public EvidenceGaps.Gaps atCycleBoundary(Collection<String> active, Collection<SearchPlanEntry> entries,
                                                     CoverageQuality quality) {
                bars.add(quality);
                return EvidenceGaps.of(analysis("run4-" + bars.size(), true, Arrays.asList(
                        new EvidenceGaps.NodeEvidence("impl", EvidenceGaps.Status.OK, 12, 11, 6, 4,
                                Arrays.asList("kosten", "akku"), CoverageQualityTest.run4Implementation()),
                        new EvidenceGaps.NodeEvidence("law", EvidenceGaps.Status.OK, 30, 25, 12, 6,
                                Arrays.asList("dsgvo"), CoverageQualityTest.run4Law())),
                        Collections.<EvidenceGaps.NewTopic>emptyList()),
                        active, entries, Collections.<String>emptyList(), 3, 3, quality);
            }
        }, DIRECT_REVIEW);
        sources.next = Arrays.asList("s1", "s2");
        queue.run();
        port.complete(false); // Implementierung: two vendor pages, covered by the source count
        sources.next = Arrays.asList("s3", "s4");
        port.complete(false); // Recht: DGUV and a law portal

        assertEquals(1, bars.size());
        assertEquals(16, bars.get(0).getMinimumDistinctPassages());
        assertEquals(1, replanner.requests.size());
        ConceptQueryPlan.Request request = replanner.requests.get(0);
        assertEquals("only the weak node is researched again", 1, request.getNodes().size());
        ConceptQueryPlan.Node impl = request.getNodes().get(0);
        assertEquals("impl", impl.getId());
        assertTrue(impl.getEvidence().get(0), impl.getEvidence().get(0).startsWith("WEAK: only 11 distinct passages"));
        assertTrue(impl.getEvidence().get(0), impl.getEvidence().get(0).contains("search site:dguv.de"));
        assertEquals(2, request.getCycle());

        replanner.deliver();
        List<String> cycle2 = new ArrayList<String>();
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.CYCLE) {
                cycle2.add(entry.getQuery());
                assertTrue(entry.getNote(), entry.getNote().contains("gap WEAK"));
            }
        }
        assertEquals(Arrays.asList("Wearables Kosten Studie Unfallversicherung",
                "Wearables Implementierung Kosten site:baua.de"), cycle2);

        sources.next = Collections.emptyList();
        port.complete(false);
        port.complete(false); // cycle 2 ends; the analysis still finds the node weak, the cycles are spent
        assertEquals(1, outcomes.size());
        SearchPlanQueue.Outcome outcome = outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.BUDGET, outcome.getReason());
        assertEquals(Collections.singletonList("Implementierung"), outcome.getUncovered());
        assertEquals(Collections.singletonList("Implementierung"), outcome.getWeak());
        assertTrue(outcome.text(), outcome.text().contains("Still uncovered: Implementierung (weak evidence)."));
        assertTrue(outcome.report(), outcome.report().contains("Implementierung: uncovered, weak evidence (2 sources"));
        assertTrue(outcome.report(), outcome.report().contains("Recht: covered"));
    }

    @Test
    public void withoutAnAnalysisTheMissionsPreferredSourcesStillDecideCoverage() throws Exception {
        build(Arrays.asList(node("impl", "Implementierung", "Wearables Implementierung Kosten"),
                node("law", "Recht", "Wearables Datenschutz Recht")), new HashMap<String, List<String>>());
        sources.domains.put("s1", "wearable-vendor.example");
        sources.domains.put("s2", "linkedin.com");
        sources.domains.put("s3", "publikationen.dguv.de");
        sources.domains.put("s4", "e-recht24.de");
        FakeReplanner replanner = new FakeReplanner();
        SearchPlanQueue queue = queue(caps(2, 4, 60, 2), replanner);
        SourcePreference preference = CoverageQualityTest.run4Preference();
        queue.setSourcePreference(preference);
        queue.setCoverageQuality(CoverageQuality.of(16, 0.2, preference)); // no gap review: the source counts decide
        sources.next = Arrays.asList("s1", "s2");
        queue.run();
        port.complete(false);
        sources.next = Arrays.asList("s3", "s4");
        port.complete(false);

        assertEquals("both nodes are covered by number, one only by vendor pages", 1, replanner.requests.size());
        ConceptQueryPlan.Request request = replanner.requests.get(0);
        assertEquals(1, request.getNodes().size());
        assertEquals("impl", request.getNodes().get(0).getId());
        assertTrue(request.getNodes().get(0).getEvidence().get(0),
                request.getNodes().get(0).getEvidence().get(0).startsWith("WEAK: 0 of 2 sources (0 %)"));
    }

    @Test
    public void withoutTheBarEveryNodeCoveredByItsSourcesEndsThePlanAsBefore() throws Exception {
        build(Arrays.asList(node("impl", "Implementierung", "Wearables Implementierung Kosten")),
                new HashMap<String, List<String>>());
        sources.domains.put("s1", "wearable-vendor.example");
        sources.domains.put("s2", "linkedin.com");
        FakeReplanner replanner = new FakeReplanner();
        SearchPlanQueue queue = queue(caps(2, 4, 60, 2), replanner);
        queue.setSourcePreference(CoverageQualityTest.run4Preference());
        sources.next = Arrays.asList("s1", "s2");
        queue.run();
        port.complete(false);
        assertTrue(replanner.requests.isEmpty());
        assertEquals(SearchPlanQueue.Reason.COVERED, outcomes.get(0).getReason());
        assertTrue(outcomes.get(0).getWeak().isEmpty());
    }

    /** The gap review runs at once in tests (the app runs it off the UI thread). */
    static final java.util.concurrent.Executor DIRECT_REVIEW = new java.util.concurrent.Executor() {
        public void execute(Runnable command) {
            command.run();
        }
    };

    static EvidenceGaps.Analysis analysis(final String id, final boolean settled,
                                          final List<EvidenceGaps.NodeEvidence> nodes,
                                          final List<EvidenceGaps.NewTopic> topics) {
        return new EvidenceGaps.Analysis() {
            public String id() {
                return id;
            }

            public boolean settled() {
                return settled;
            }

            public List<EvidenceGaps.NodeEvidence> nodes() {
                return nodes;
            }

            public List<EvidenceGaps.NewTopic> newTopics() {
                return topics;
            }
        };
    }

    @Test
    public void aPlanOutOfCyclesReportsTheGapAsSpentBudgetNeverAsCoverage() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = answer("a", "Alpha Two");
        SearchPlanQueue queue = queue(caps(3, 4, 60, 2), replanner);
        queue.run();
        port.complete(false); // nothing found
        replanner.deliver();
        port.complete(false); // nothing found again; the cycles are spent
        assertEquals(1, outcomes.size());
        SearchPlanQueue.Outcome outcome = outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.BUDGET, outcome.getReason());
        assertEquals(Collections.singletonList("A"), outcome.getUncovered());
        assertTrue(outcome.text(), outcome.text().startsWith(
                "Search plan stopped by the safety cap of research cycles, not because the topic is exhausted: 0 of 1 "
                        + "nodes covered"));
        assertTrue(outcome.text(), outcome.text().contains("Still uncovered: A."));
        assertTrue(outcome.text(), outcome.text().contains("raise the safety cap \"Research cycles\""));
        assertTrue(outcome.report(), outcome.report().contains("Reason: budget"));
        assertTrue(outcome.report(), outcome.report().contains("- A: uncovered (0 sources from 0 domains, 2 queries run)"));
        assertEquals("the budget stop is on record next to the plan", outcome.report(),
                new String(java.nio.file.Files.readAllBytes(store.outcomeFile().toPath()), "UTF-8"));
        assertEquals(1, replanner.requests.size()); // cycle 3 was never asked for
    }

    @Test
    public void aPlannerWithoutAnAnswerEndsThePlanHonestly() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = null;
        SearchPlanQueue queue = queue(caps(3, 4, 60, 3), replanner);
        queue.run();
        port.complete(false);
        replanner.deliver();
        assertFalse(queue.isRunning());
        assertEquals(SearchPlanQueue.Reason.PLANNER_UNAVAILABLE, outcomes.get(0).getReason());
        assertTrue(outcomes.get(0).text(), outcomes.get(0).text().contains(
                "the planner wrote no new queries for research cycle 2"));
        assertEquals(1, store.loadRecord().getCycle());

        // an answer that only repeats queries already run: the research is exhausted, not the planner broken; the
        // repeat stays on record with its reason
        outcomes.clear();
        replanner.answer = answer("a", "alpha query");
        queue.run();
        replanner.deliver();
        assertEquals(SearchPlanQueue.Reason.NO_NEW_QUERIES, outcomes.get(0).getReason());
        assertEquals(2, queue.entriesInOrder().size());
        SearchPlanEntry repeat = queue.entriesInOrder().get(1);
        assertEquals(SearchPlanEntry.Status.SKIPPED, repeat.getStatus());
        assertEquals("Rejected: repeats the search \"Alpha Query\"", repeat.getNote());
        assertEquals("repeats the search \"Alpha Query\"", rejections.get("alpha query"));
        assertEquals("the planner's cycle did not start", 1, store.loadRecord().getCycle());
    }

    @Test
    public void stopWhilePlanningTheNextCycleDropsTheLateAnswer() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = answer("a", "Alpha Two");
        SearchPlanQueue queue = queue(caps(3, 4, 60, 3), replanner);
        queue.run();
        port.complete(false);
        assertTrue(queue.isReplanning());
        queue.stop();
        assertFalse(queue.isRunning());
        assertFalse(queue.isReplanning());
        replanner.deliver(); // too late: nothing is added, nothing runs
        assertEquals(1, store.loadRecord().getCycle());
        assertEquals(1, queue.entriesInOrder().size());
        assertTrue(outcomes.isEmpty());
        assertEquals(1, port.searched.size());

        queue.run(); // "Run search plan" asks again
        assertEquals(2, replanner.requests.size());
        replanner.deliver();
        assertEquals("Alpha Two", port.searched.get(1));
    }

    @Test
    public void theQueryBudgetOfANodeIsPerCycle() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Query", "Alpha One", "Alpha Two"));
        build(Collections.singletonList(node("a", "A", "Alpha Query")), queries);
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = answer("a", "Alpha Three", "Alpha Four", "Alpha Five");
        SearchPlanQueue queue = queue(caps(3, 2, 60, 2), replanner);
        queue.run();
        port.complete(false);
        port.complete(false);
        assertEquals(SearchPlanEntry.Status.SKIPPED, queue.entriesInOrder().get(2).getStatus()); // cycle-1 budget
        assertEquals(2, replanner.requests.get(0).getMaxVariantsPerNode());
        replanner.deliver();
        port.complete(false);
        port.complete(false);
        assertEquals(Arrays.asList("Alpha Query", "Alpha One", "Alpha Three", "Alpha Four"), port.searched);
        assertEquals(SearchPlanQueue.Reason.BUDGET, outcomes.get(0).getReason());
    }

    @Test
    public void withoutAReplannerThePlanEndsAfterOneCycleAndSaysSo() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        queue(caps(3, 4, 60)).run();
        port.complete(false);
        assertEquals(SearchPlanQueue.Reason.NO_NEW_QUERIES, outcomes.get(0).getReason());
        assertEquals(1, outcomes.get(0).getCycles());
        assertFalse("a stop is never announced as coverage", outcomes.get(0).text().contains("covered."));
    }

    @Test
    public void theMissionsPublishersJoinTheNextCycleEvenWithoutAPlannerAnswer() throws Exception {
        build(Collections.singletonList(node("a", "Classloader", "Classloader Java")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        port.completeRequest("req-1");
        Map<String, SearchPlanEntry> all = store.loadEntries();
        SearchPlanCoverage.Caps c = caps(3, 4, 60);
        ConceptQueryPlan.Request next = SearchPlanCycles.nextCycleRequest(store.loadRecord(), all.values(),
                SearchPlanCoverage.of(store.loadRecord(), all.values(), c, sources), c);
        assertNotNull(next);
        SourcePreference preference = SourcePreference.of(SourcePreferenceTest.RUN3,
                SourcePreferenceTest.settings(1, 3));
        SearchPlanCycles.Result cycle = SearchPlanCycles.apply(store.loadRecord(), all.values(), next, null,
                Collections.<String>emptyList(), SearchPlanQueue.ids(), 2L, preference);
        assertEquals(1, cycle.getAdded().size());
        assertEquals("Classloader Java site:baua.de", cycle.getAdded().get(0).getQuery()); // cycle 2: next publisher
        assertEquals(2, cycle.getRecord().getCycle());
        assertTrue(SearchPlanCycles.apply(store.loadRecord(), all.values(), next, null,
                Collections.<String>emptyList(), SearchPlanQueue.ids(), 2L).getAdded().isEmpty());
        assertEquals(5, c.withPreferenceQueries(1).queriesUpTo(1)); // never skipped as over budget
    }

    // ---- fakes ---------------------------------------------------------------------------------------

    private static SearchPlanCoverage.Caps caps(int perNode, int queries, int phase) {
        return new SearchPlanCoverage.Caps(perNode, queries, phase);
    }

    private static SearchPlanCoverage.Caps caps(int perNode, int queries, int phase, int cycles) {
        return new SearchPlanCoverage.Caps(perNode, queries, phase, cycles);
    }

    private static ConceptQueryPlan.Result answer(String nodeId, String... variants) {
        return new ConceptQueryPlan.Result(Collections.singletonList(
                new ConceptQueryPlan.NodePlan(nodeId, "", Arrays.asList(variants), "")));
    }

    /** The planner of the later cycles: records the request, answers when the test says so. */
    private static final class FakeReplanner implements SearchPlanQueue.Replanner {
        final List<ConceptQueryPlan.Request> requests = new ArrayList<ConceptQueryPlan.Request>();
        ConceptQueryPlan.Result answer;
        private SearchPlanQueue.Replanned pending;

        public void replan(ConceptQueryPlan.Request request, SearchPlanQueue.Replanned callback) {
            requests.add(request);
            pending = callback;
        }

        void deliver() {
            SearchPlanQueue.Replanned callback = pending;
            pending = null;
            callback.done(answer);
        }
    }


    // ---- plan T5: the research team -------------------------------------------------------------------

    private static SearchPlanQueue.Team team(final int workers) {
        return new SearchPlanQueue.Team() {
            public int workers() {
                return workers;
            }
        };
    }

    private void fourQueriesOverTwoNodes() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Classloader Java", "Classloader Leck"));
        queries.put("b", Arrays.asList("JPMS Java", "JPMS Layer"));
        build(Arrays.asList(node("a", "Classloader", "Classloader Java"), node("b", "JPMS", "JPMS Java")), queries);
    }

    @Test
    public void theNextSearchStartsOnlyWhenTheTeamHasFewerPagesOpenThanItsThreshold() throws Exception {
        fourQueriesOverTwoNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(4));
        queue.run();
        assertEquals("one search; its hits are read side by side", 1, port.searched.size());
        assertEquals(port.requests, port.teamRequests);
        queue.onOpenPages("req-1", 9);
        assertEquals(1, port.searched.size());
        queue.onOpenPages("req-1", 3); // fewer open pages than workers: the next search starts
        assertEquals(2, port.searched.size());
        assertEquals("Classloader Leck", port.searched.get(1));
        queue.onOpenPages("req-1", 0);
        assertEquals("the second search has no hits yet: it counts as full", 2, port.searched.size());
        port.completeRequest("req-1");
        port.completeRequest("req-2");
        assertEquals(3, port.searched.size());
    }

    @Test
    public void runningQueriesOfOneNodeCountOnceAgainstItsBudget() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Classloader Java", "Classloader Leck", "Classloader OSGi", "Classloader JPMS"));
        build(Collections.singletonList(node("a", "Classloader", "Classloader Java")), queries);
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(4));
        queue.run();
        for (int i = 1; i <= 3; i++) {
            queue.onOpenPages("req-" + i, 0);
        }
        assertEquals(4, port.searched.size()); // all four angles of the node run, none is skipped as over budget
    }

    @Test
    public void aWorkerQueryRunsBeforeThePlannedOnesAndADroppedOneStaysOnRecordWithItsReason() throws Exception {
        fourQueriesOverTwoNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(4));
        queue.run();
        queue.onTeamQuery("req-1", "Classloader Metaspace Leck", "");
        queue.onTeamQuery("req-1", "Kaffeemaschine kaufen", "the page was not useful");
        queue.onTeamQuery("req-1", "leck classloader", ""); // the planned "Classloader Leck" in other words
        List<String> order = new ArrayList<String>();
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getStatus() == SearchPlanEntry.Status.PENDING) {
                order.add(entry.getQuery());
            }
        }
        // after the base query of the other node, before the planned variant behind it
        assertTrue(order.toString(), order.indexOf("Classloader Metaspace Leck") > order.indexOf("JPMS Java"));
        assertTrue(order.toString(), order.indexOf("Classloader Metaspace Leck") < order.indexOf("JPMS Layer"));
        port.completeRequest("req-1");
        SearchPlanEntry first = null;
        SearchPlanEntry worker = null;
        Map<String, String> dropped = new LinkedHashMap<String, String>();
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getQuery().equals("Classloader Java")) {
                first = entry;
            }
            if (entry.getOrigin() == SearchPlanEntry.Origin.WORKER) {
                if (entry.getStatus() == SearchPlanEntry.Status.SKIPPED) {
                    dropped.put(entry.getQuery(), entry.getNote());
                } else {
                    worker = entry;
                }
            }
        }
        assertEquals("a", worker.getNodeId()); // anchored at the node, so coverage still counts per node
        assertTrue(first.getTeamNotes().toString(),
                first.getTeamNotes().get(0).startsWith("search \"Classloader Metaspace Leck\" added"));
        assertEquals("search \"Kaffeemaschine kaufen\" dropped: the page was not useful", first.getTeamNotes().get(1));
        assertEquals("search \"leck classloader\" dropped: repeats the search \"Classloader Leck\"",
                first.getTeamNotes().get(2));
        // never silently: each dropped query is a skipped entry with its reason, also in the plan's order
        assertEquals("Rejected: the page was not useful", dropped.get("Kaffeemaschine kaufen"));
        assertEquals("Rejected: repeats the search \"Classloader Leck\"", dropped.get("leck classloader"));
        List<String> listed = new ArrayList<String>();
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            listed.add(entry.getQuery());
        }
        assertTrue(listed.toString(), listed.containsAll(dropped.keySet()));
    }

    @Test
    public void aWorkerQueryIsNeverDroppedForTheNodesQueryBudget() throws Exception {
        fourQueriesOverTwoNodes();
        SearchPlanQueue queue = queue(caps(3, 2, 60));
        queue.setTeam(team(4));
        queue.run();
        queue.onTeamQuery("req-1", "Classloader Metaspace", "");
        SearchPlanEntry first = null;
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getQuery().equals("Classloader Java")) {
                first = entry;
            }
        }
        assertTrue(first.getTeamNotes().toString(),
                first.getTeamNotes().get(0).startsWith("search \"Classloader Metaspace\" added"));
    }

    // ---- the live plan of 11 Dec: every theme's base query first, no repeats in other words, spread out ----------

    /** One entry of the live plan as it was submitted: origin, node index (0 = root), query. */
    private static final class LiveEntry {
        final String origin;
        final int node;
        final String query;

        LiveEntry(String origin, int node, String query) {
            this.origin = origin;
            this.node = node;
            this.query = query;
        }
    }

    private static List<LiveEntry> livePlan() throws Exception {
        java.io.InputStream in = SearchPlanQueueTest.class.getResourceAsStream("live-plan-2026-12-11.tsv");
        assertNotNull(in);
        List<LiveEntry> out = new ArrayList<LiveEntry>();
        java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(in, java.nio.charset.StandardCharsets.UTF_8));
        try {
            for (String line = reader.readLine(); line != null; line = reader.readLine()) {
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] cells = line.split("\t");
                out.add(new LiveEntry(cells[1], Integer.parseInt(cells[2]), cells[3]));
            }
        } finally {
            reader.close();
        }
        return out;
    }

    private static final String[] LIVE_LABELS = {"Balkonkraftwerke", "Technik und Komponenten",
            "Rechtliche Regeln und Anmeldung", "Wirtschaftlichkeit und Förderung", "Montage, Sicherheit und Fehler"};

    /** The five nodes of the live plan with their base queries; returns the base queries by node index. */
    private String[] buildLivePlan(List<LiveEntry> live) throws Exception {
        String[] bases = new String[LIVE_LABELS.length];
        for (LiveEntry entry : live) {
            if (entry.origin.equals("base")) {
                bases[entry.node] = entry.query;
            }
        }
        List<ConceptQueryPlan.Node> nodes = new ArrayList<ConceptQueryPlan.Node>();
        for (int i = 0; i < bases.length; i++) {
            nodes.add(node("n" + i, LIVE_LABELS[i], bases[i]));
        }
        build(nodes, Collections.<String, List<String>>emptyMap());
        return bases;
    }

    @Test
    public void inTheLivePlanEveryThemesBaseQueryRunsBeforeTheWorkersSearchesAndRepeatsInOtherWordsAreDropped()
            throws Exception {
        List<LiveEntry> live = livePlan();
        assertEquals(70, live.size());
        String[] bases = buildLivePlan(live);
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(4));
        queue.run();
        assertEquals(bases[0], port.searched.get(0));
        // the worst case: the workers reading the root's first hits suggest all 65 searches of the live run at once
        for (LiveEntry entry : live) {
            if (entry.origin.equals("worker")) {
                queue.onTeamQuery("req-1", entry.query, "");
            }
        }
        Map<String, String> dropped = new LinkedHashMap<String, String>();
        List<String> admitted = new ArrayList<String>();
        int sameWords = 0;
        int otherWords = 0;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.WORKER) {
                if (entry.getStatus() == SearchPlanEntry.Status.SKIPPED) {
                    dropped.put(entry.getQuery(), entry.getNote());
                    sameWords += entry.getNote().startsWith("Rejected: repeats the search") ? 1 : 0;
                    otherWords += entry.getNote().startsWith("Rejected: asks the same as the search") ? 1 : 0;
                } else {
                    admitted.add(entry.getQuery());
                }
            }
        }
        // the live run dropped 19 (the same words) and ran 46; a dropped search is no earlier search, so a later
        // repeat of one in the same words counts as asking the same in other words
        assertEquals(dropped.toString(), LIVE_DROPPED, queue.workerRepeatsDropped());
        assertEquals(6, sameWords);
        assertEquals(31, otherWords);
        assertEquals(admitted.toString(), 65 - LIVE_DROPPED, admitted.size());
        assertEquals("Rejected: asks the same as the search \"VDE-AR-N 4105:2024-07 Erläuterung\"",
                dropped.get("VDE-AR-N 4105:2026-03"));
        assertEquals("Rejected: asks the same as the search \"Solarpaket 1 Umsetzung Details\"",
                dropped.get("Solarpaket I Details"));
        assertFalse(dropped.containsKey("VDE-AR-N 4105 800 VA Grenze"));
        // the four themes' base queries run next, before any search a worker added
        for (int i = 1; i <= 4; i++) {
            port.completeRequest("req-" + i);
            assertEquals(bases[i], port.searched.get(i));
        }
        port.completeRequest("req-5");
        assertEquals(SearchPlanEntry.Origin.WORKER, entryOf(port.searched.get(5)).getOrigin());
    }

    /** How many of the 65 suggestions of the live run ask what an earlier search asks (same or other words). */
    private static final int LIVE_DROPPED = 37;

    private SearchPlanEntry entryOf(String query) throws Exception {
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getQuery().equals(query) && entry.getStatus() != SearchPlanEntry.Status.SKIPPED) {
                return entry;
            }
        }
        throw new AssertionError("no entry for " + query);
    }

    @Test
    public void inTheLivePlanTheWorkersSearchesAreSharedOutAmongTheThemes() throws Exception {
        List<LiveEntry> live = livePlan();
        String[] bases = buildLivePlan(live);
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(4));
        queue.run();
        for (LiveEntry entry : live) {
            if (entry.origin.equals("worker")) {
                queue.onTeamQuery("req-1", entry.query, "");
            }
        }
        // while each theme's base query runs, a worker reading its hits suggests one search for that theme
        String[] themeSearches = {"", "Wechselrichter Wirkungsgrad Schwachlicht", "Mietrecht Zustimmung Vermieter",
                "Amortisationszeit Eigenverbrauch Rechnung", "Brandschutz Dachboden Kabelquerschnitt"};
        for (int i = 1; i <= 4; i++) {
            port.completeRequest("req-" + i);
            assertEquals(bases[i], port.searched.get(i));
            queue.onTeamQuery("req-" + (i + 1), themeSearches[i], "");
        }
        port.completeRequest("req-5");
        // the next five searches: one for every node, none for the root's queue of worker searches alone
        for (int k = 6; k <= 9; k++) {
            port.completeRequest("req-" + k);
        }
        List<String> next = port.searched.subList(5, 10);
        Map<String, Integer> perNode = new HashMap<String, Integer>();
        for (String query : next) {
            String node = entryOf(query).getNodeId();
            perNode.put(node, perNode.containsKey(node) ? perNode.get(node) + 1 : 1);
        }
        assertEquals(next.toString(), 5, perNode.size());
        for (int i = 1; i <= 4; i++) {
            assertTrue(next.toString(), next.contains(themeSearches[i]));
        }
    }

    @Test
    public void aNodeThatHadManySearchesWaitsForANodeThatHadNoneSinceItsBaseQuery() throws Exception {
        SearchPlanEntry rootBase = SearchPlanEntry.submit("b0", "research", "n0", "Root", "Root Thema",
                SearchPlanEntry.Origin.BASE, 1L).started("r0", 2L).done(3L);
        SearchPlanEntry themeBase = SearchPlanEntry.submit("b1", "research", "n1", "Theme", "Theme Thema",
                SearchPlanEntry.Origin.BASE, 1L).started("r1", 4L).done(5L);
        Map<String, SearchPlanEntry> entries = new LinkedHashMap<String, SearchPlanEntry>();
        entries.put("b0", rootBase);
        entries.put("b1", themeBase);
        List<String> order = new ArrayList<String>(Arrays.asList("b0", "b1"));
        for (int i = 0; i < 3; i++) { // the root has had three worker searches since its base query
            SearchPlanEntry ran = SearchPlanEntry.submit("ran" + i, "research", "n0", "Root", "Root ran " + i,
                    SearchPlanEntry.Origin.WORKER, 6L + i).started("rr" + i, 10L + i).done(20L + i);
            entries.put(ran.getId(), ran);
            order.add(ran.getId());
        }
        for (int i = 0; i < 3; i++) { // and three more waiting
            SearchPlanEntry waiting = SearchPlanEntry.submit("wait" + i, "research", "n0", "Root",
                    "Root waits " + i, SearchPlanEntry.Origin.WORKER, 30L + i);
            entries.put(waiting.getId(), waiting);
            order.add(waiting.getId());
        }
        SearchPlanEntry variant = SearchPlanEntry.submit("v1", "research", "n1", "Theme", "Theme planned",
                SearchPlanEntry.Origin.VARIANT, 1L);
        entries.put("v1", variant);
        order.add("v1");
        SearchPlanEntry user = SearchPlanEntry.submit("u1", "research", "n0", "Root", "Mine",
                SearchPlanEntry.Origin.USER, 40L);
        entries.put("u1", user);
        order.add(4, "u1");
        SearchPlanEntry found = SearchPlanEntry.submit("t1", "research", "n1", "Theme", "Theme found",
                SearchPlanEntry.Origin.WORKER, 50L);
        List<String> out = SearchPlanQueue.withWorkerEntry(order, entries, found);
        // the theme's worker search, then its planned one, both before the root's fourth; the user's stays put
        assertEquals(Arrays.asList("b0", "b1", "ran0", "ran1", "u1", "ran2", "t1", "v1", "wait0", "wait1", "wait2"),
                out);
    }

    @Test
    public void aWorkersSearchWaitsBehindEveryPendingBaseQuery() throws Exception {
        Map<String, SearchPlanEntry> entries = new LinkedHashMap<String, SearchPlanEntry>();
        entries.put("b0", SearchPlanEntry.submit("b0", "research", "n0", "Root", "Root Thema",
                SearchPlanEntry.Origin.BASE, 1L).started("r0", 2L));
        entries.put("b1", SearchPlanEntry.submit("b1", "research", "n1", "A", "A Thema", SearchPlanEntry.Origin.BASE,
                1L));
        entries.put("b2", SearchPlanEntry.submit("b2", "research", "n2", "B", "B Thema", SearchPlanEntry.Origin.BASE,
                1L));
        SearchPlanEntry found = SearchPlanEntry.submit("w0", "research", "n0", "Root", "Root found",
                SearchPlanEntry.Origin.WORKER, 5L);
        assertEquals(Arrays.asList("b0", "b1", "b2", "w0"),
                SearchPlanQueue.withWorkerEntry(Arrays.asList("b0", "b1", "b2"), entries, found));
    }

    // ---- the plan ends by itself: coverage, exhaustion, a stall; every query passes the fence ------------

    /** The session's part of the hygiene: a blacklist, and a nearness that objects only under the old rule. */
    private static SearchPlanQueue.QueryGate gate(final List<String> blacklist, final String farFrom,
                                                  final List<String> asked) {
        return new SearchPlanQueue.QueryGate() {
            public TypedBlacklist blacklist() {
                return TypedBlacklist.of(blacklist);
            }

            public String nearness(String query) {
                asked.add(query);
                return farFrom != null && query.contains(farFrom)
                        ? "outside the Weidezaun: near no concept node of the mind map" : null;
            }
        };
    }

    @Test
    public void withTheOldSimilarityRuleACycleQueryFarFromTheMindMapIsRejectedAndTheResearchEndsExhausted()
            throws Exception {
        build(Collections.singletonList(node("a", "Datenschutz", "Wearables Baustelle Datenschutz")),
                Collections.<String, List<String>>emptyMap());
        FakeReplanner replanner = new FakeReplanner();
        // live run 5: a book on wearables on construction sites searched this; only "Datenschutz" touches the mind map
        replanner.answer = answer("a", "Datenschutz beim betrieblichen Wiedereingliederungsmanagement");
        SearchPlanQueue queue = queue(caps(3, 4, 60, 0), replanner);
        Map<String, String> reported = rejections;
        // the session answers with a reason only while research.plan.queryNeedsConceptNearness is switched on
        queue.setQueryGate(gate(Collections.<String>emptyList(), "Wiedereingliederungsmanagement",
                new ArrayList<String>()));
        queue.run();
        port.complete(false);
        replanner.deliver();
        assertEquals(1, port.searched.size()); // the rejected query never ran
        assertEquals("outside the Weidezaun: near no concept node of the mind map",
                reported.get("Datenschutz beim betrieblichen Wiedereingliederungsmanagement"));
        SearchPlanEntry rejected = queue.entriesInOrder().get(1);
        assertEquals(SearchPlanEntry.Status.SKIPPED, rejected.getStatus());
        assertEquals(1, outcomes.size());
        assertEquals(SearchPlanQueue.Reason.NO_NEW_QUERIES, outcomes.get(0).getReason());
        assertTrue(outcomes.get(0).text(), outcomes.get(0).text().startsWith(
                "Search plan finished: no admissible new query is left"));
    }

    @Test
    public void aSeedQueryOnTheBlacklistNeverRuns() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Query", "Alpha Shop"));
        build(Collections.singletonList(node("a", "A", "Alpha Query")), queries);
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        List<String> asked = new ArrayList<String>();
        queue.setQueryGate(gate(Collections.singletonList("shop"), null, asked));
        queue.run();
        port.complete(false);
        assertEquals(Collections.singletonList("Alpha Query"), port.searched);
        assertEquals("blacklist \"shop\"", rejections.get("Alpha Shop"));
        assertFalse("the nearness is asked only about a query the hygiene let through", asked.contains("Alpha Shop"));
    }

    @Test
    public void withoutTheOldRuleAQueryFarFromTheMindMapRunsAndItsNearnessIsOnlyAsked() throws Exception {
        build(Collections.singletonList(node("a", "Datenschutz", "Wearables Baustelle Datenschutz")),
                Collections.<String, List<String>>emptyMap());
        FakeReplanner replanner = new FakeReplanner();
        replanner.answer = answer("a", "Datenschutz beim betrieblichen Wiedereingliederungsmanagement");
        SearchPlanQueue queue = queue(caps(3, 4, 60, 0), replanner);
        List<String> asked = new ArrayList<String>();
        queue.setQueryGate(gate(Collections.<String>emptyList(), null, asked));
        queue.run();
        port.complete(false);
        replanner.deliver();
        assertEquals(Arrays.asList("Wearables Baustelle Datenschutz",
                "Datenschutz beim betrieblichen Wiedereingliederungsmanagement"), port.searched);
        assertEquals(port.searched, asked);
        assertTrue(rejections.toString(), rejections.isEmpty());
    }

    @Test
    public void aQueryThatRepeatsAnEarlierSearchInOtherWordsIsSkippedWithItsReason() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Query", "query, ALPHA"));
        build(Collections.singletonList(node("a", "A", "Alpha Query")), queries);
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        port.complete(false);
        assertEquals(Collections.singletonList("Alpha Query"), port.searched);
        SearchPlanEntry repeat = queue.entriesInOrder().get(1);
        assertEquals(SearchPlanEntry.Status.SKIPPED, repeat.getStatus());
        assertEquals("Rejected: repeats the search \"Alpha Query\"", repeat.getNote());
        assertEquals("repeats the search \"Alpha Query\"", rejections.get("query, ALPHA"));
    }

    @Test
    public void theSameWordsWithAnotherSiteAreANewSearch() throws Exception {
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Query", "Alpha Query site:baua.de", "Alpha Query site:dguv.de"));
        build(Collections.singletonList(node("a", "A", "Alpha Query")), queries);
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        port.complete(false);
        port.complete(false);
        port.complete(false);
        assertEquals(Arrays.asList("Alpha Query", "Alpha Query site:baua.de", "Alpha Query site:dguv.de"),
                port.searched);
    }

    @Test
    public void theUsersOwnSearchesRunAgainWithoutTheCheck() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setQueryGate(gate(Collections.singletonList("alpha"), null, new ArrayList<String>()));
        String first = queue.entriesInOrder().get(0).getId();
        queue.run();
        assertTrue("the planned query is on the blacklist", port.searched.isEmpty());
        queue.rerun(first); // the user's explicit re-run
        queue.addPriority("research", "Alpha Query"); // the comment of "Request changes" at the gate
        queue.run();
        port.complete(false);
        assertEquals(Arrays.asList("Alpha Query", "Alpha Query"), port.searched);
    }

    @Test
    public void withoutACycleCapThePlanGoesOnPastThreeCyclesWhileTheReadingFindsNewSources() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        FakeReplanner replanner = new FakeReplanner();
        SearchPlanQueue queue = queue(caps(3, 4, 0, 0).withIdleCycles(1), replanner);
        queue.run();
        for (int cycle = 1; cycle <= 4; cycle++) {
            sources.domains.put("s" + cycle, "only.example"); // one domain: never covered
            sources.next = Arrays.asList("s" + cycle);
            port.complete(false);
            assertTrue("cycle " + cycle + " is no reason to stop", outcomes.isEmpty());
            replanner.answer = answer("a", "Alpha Angle " + cycle);
            replanner.deliver();
        }
        assertEquals(5, store.loadRecord().getCycle());
        sources.next = Collections.emptyList();
        port.complete(false); // cycle 5 found nothing new: one idle cycle ends the plan
        assertEquals(1, outcomes.size());
        assertEquals(SearchPlanQueue.Reason.STALLED, outcomes.get(0).getReason());
        assertTrue(outcomes.get(0).text(), outcomes.get(0).text().contains("without a new source"));
    }

    @Test
    public void withoutTheTeamThePlanStaysOneQueryAtATime() throws Exception {
        fourQueriesOverTwoNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(0));
        queue.run();
        assertEquals(1, port.searched.size());
        assertTrue(port.teamRequests.isEmpty());
    }

    @Test
    public void stopSendsEveryRunningTeamQueryBackToPending() throws Exception {
        fourQueriesOverTwoNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(2));
        queue.run();
        queue.onOpenPages("req-1", 0);
        assertEquals(2, port.searched.size());
        queue.stop();
        assertEquals(1, port.cancels);
        current().onSearchEvent("req-1", "failed", "CANCELLED", false);
        current().onSearchEvent("req-2", "failed", "CANCELLED", false);
        assertFalse(queue.isRunning());
        assertEquals(2, port.searched.size()); // nothing new started after the stop
        int pending = 0;
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getStatus() == SearchPlanEntry.Status.PENDING) {
                pending++;
            }
        }
        assertEquals(4, pending);
    }

    @Test
    public void aMissingWorkerBrowserTurnsTheRunIntoOneQueryAtATime() throws Exception {
        fourQueriesOverTwoNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(2));
        queue.run();
        current().onSearchEvent("req-1", "failed", SearchPlanQueue.NO_WORKER_BROWSER, false);
        assertTrue(queue.isRunning()); // no failure streak: the query went back to pending
        assertEquals(2, port.searched.size());
        assertEquals(1, port.teamRequests.size()); // the next runs in the chat browser, alone
        assertEquals(1, queue.runningEntryCount());
    }

    /**
     * Live run 4 (2026-11-10): the first search held every tab of the team; the next three planned searches got
     * none and paused the plan as "3 planned searches in a row failed". A query without a free tab is no failing
     * engine: it waits for a running search to end and keeps the team.
     */
    @Test
    public void aTeamQueryWithoutAFreeTabWaitsForARunningSearchInsteadOfFailing() throws Exception {
        fourQueriesOverTwoNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(4));
        queue.run();
        for (int round = 0; round < SearchPlanQueue.MAX_CONSECUTIVE_FAILURES; round++) {
            String reading = port.requests.get(port.requests.size() - 1);
            queue.onOpenPages(reading, 1); // the running search nears its end: the next one starts
            String waiting = port.requests.get(port.requests.size() - 1);
            int started = port.searched.size();
            current().onSearchEvent(waiting, "failed", SearchPlanQueue.TEAM_TABS_BUSY, false);
            assertTrue("no failure streak", queue.isRunning());
            assertTrue(outcomes.isEmpty());
            queue.onOpenPages(reading, 0);
            assertEquals("no search starts while the running one holds the tabs", started, port.searched.size());
            port.completeRequest(reading); // its tabs are free: the waiting query runs, again as team work
            assertEquals(started + 1, port.searched.size());
            assertEquals(port.searched.get(started - 1), port.searched.get(started));
            assertEquals(port.requests, port.teamRequests);
        }
    }

    @Test
    public void aTeamQueryWithoutAFreeTabAndNoOtherSearchGoesOnInTheChatBrowser() throws Exception {
        fourQueriesOverTwoNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(2));
        queue.run();
        current().onSearchEvent("req-1", "failed", SearchPlanQueue.TEAM_TABS_BUSY, false);
        assertTrue(queue.isRunning());
        assertEquals(2, port.searched.size());
        assertEquals(1, port.teamRequests.size()); // nothing of the team can come free: one query at a time
        assertEquals(1, queue.runningEntryCount());
    }

    @Test
    public void aPageWorkerReportStaysOnItsEntryAndReachesTheNextCyclePlanner() throws Exception {
        build(Collections.singletonList(node("a", "Classloader", "Classloader Java")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(2));
        queue.run();
        current().onSearchEvent("req-1", "team_note", "worker 1: search for OSGi class loading", false);
        current().onSearchEvent("req-1", "team_note", "worker 1: search for OSGi class loading", false);
        port.completeRequest("req-1");
        SearchPlanEntry done = store.loadEntries().values().iterator().next();
        assertEquals(Collections.singletonList("worker 1: search for OSGi class loading"), done.getTeamNotes());
        Map<String, SearchPlanEntry> all = store.loadEntries();
        SearchPlanCoverage.Caps c = caps(3, 4, 60);
        ConceptQueryPlan.Request next = SearchPlanCycles.nextCycleRequest(store.loadRecord(), all.values(),
                SearchPlanCoverage.of(store.loadRecord(), all.values(), c, sources), c);
        assertNotNull(next);
        assertEquals(Collections.singletonList("worker 1: search for OSGi class loading"),
                next.getNodes().get(0).getWorkerNotes());
    }

    // ---- the book run's follow-up research: a bounded run ---------------------------------------------

    private static final String GAP_1 = SearchPlanQueue.BOOK_GAP_PREFIX + "r1-1";
    private static final String GAP_2 = SearchPlanQueue.BOOK_GAP_PREFIX + "r1-2";

    private SearchPlanQueue twoNodesAndTwoFollowUps(SearchPlanQueue.Replanner replanner) throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60), replanner);
        assertEquals(GAP_1, queue.addPriority(GAP_1, "nachrecherche", "Funkortung Helm Baustelle Studie",
                "Nachrecherche F003: Wie genau ist die Ortung?"));
        assertEquals(GAP_2, queue.addPriority(GAP_2, "nachrecherche", "Exoskelett Rücken Belastung Messung",
                "Nachrecherche F007: Was misst ein Exoskelett?"));
        return queue;
    }

    @Test
    public void aBoundedRunStartsOnlyItsEntriesAndEndsWithoutAResearchCycle() throws Exception {
        FakeReplanner replanner = new FakeReplanner();
        SearchPlanQueue queue = twoNodesAndTwoFollowUps(replanner);
        sources.domains.put("s1", "dguv.example");
        sources.domains.put("s2", "baua.example");
        assertTrue(queue.runOnly(Arrays.asList(GAP_1, GAP_2)));
        assertTrue(queue.isBoundedRun());
        sources.next = Arrays.asList("s1", "s2");
        port.complete(false);
        sources.next = Collections.emptyList();
        port.complete(false);
        assertEquals("only the two follow-up searches ran",
                Arrays.asList("Funkortung Helm Baustelle Studie", "Exoskelett Rücken Belastung Messung"), port.searched);
        assertTrue("no research cycle was planned", replanner.requests.isEmpty());
        assertFalse(queue.isRunning());
        assertFalse(queue.isBoundedRun());
        assertEquals(1, outcomes.size());
        SearchPlanQueue.Outcome outcome = outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, outcome.getReason());
        assertEquals("Follow-up searches finished: 2 queries run, 2 sources from 2 domains.", outcome.text());
        assertTrue(outcome.report(), outcome.report().contains("## Searches of this run"));
        assertTrue(outcome.report(), outcome.report().contains("Funkortung Helm Baustelle Studie: done, 2 sources"));
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (!entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                assertEquals("the plan's own entries wait for its next run", SearchPlanEntry.Status.PENDING,
                        entry.getStatus());
            }
        }
        assertEquals(2, ended.size());
    }

    @Test
    public void aBoundedRunDropsThePageWorkersQueriesWithItsReason() throws Exception {
        SearchPlanQueue queue = twoNodesAndTwoFollowUps(null);
        queue.setTeam(team(1));
        queue.runOnly(Collections.singletonList(GAP_1));
        queue.onTeamQuery("req-1", "Funkortung Helm Genauigkeit Messung", "");
        port.completeRequest("req-1");
        assertEquals(Collections.singletonList("Funkortung Helm Baustelle Studie"), port.searched);
        boolean dropped = false;
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.WORKER) {
                assertEquals(SearchPlanEntry.Status.SKIPPED, entry.getStatus());
                assertTrue(entry.getNote(), entry.getNote().endsWith(SearchPlanQueue.BOUNDED_RUN));
                dropped = true;
            }
        }
        assertTrue("the dropped query stays on record", dropped);
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, outcomes.get(0).getReason());
        assertEquals("the other follow-up search was not part of this run", SearchPlanEntry.Status.PENDING,
                store.loadEntries().get(GAP_2).getStatus());
    }

    @Test
    public void aFollowUpSearchPassesTheSearchHygieneLikeEveryQueryThatIsNotTheUsersOwn() throws Exception {
        build(Collections.singletonList(node("a", "A", "Alpha Query")), Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setQueryGate(gate(Collections.singletonList("shop"), null, new ArrayList<String>()));
        queue.run();
        port.complete(false); // Alpha Query ran
        queue.stop();
        queue.addPriority(GAP_1, "nachrecherche", "alpha query", "Nachrecherche F001: repeats");
        queue.addPriority(GAP_2, "nachrecherche", "Helm Ortung shop", "Nachrecherche F002: blacklisted");
        assertFalse(SearchPlanQueue.usersOwn(store.loadEntries().get(GAP_1)));
        int before = outcomes.size();
        assertTrue(queue.runOnly(Arrays.asList(GAP_1, GAP_2)));
        assertEquals("neither ran", 1, port.searched.size());
        Map<String, SearchPlanEntry> entries = store.loadEntries();
        assertEquals(SearchPlanEntry.Status.SKIPPED, entries.get(GAP_1).getStatus());
        assertTrue(entries.get(GAP_1).getNote(),
                entries.get(GAP_1).getNote().startsWith(SearchPlanQueue.GATE_REJECTED));
        assertEquals(SearchPlanEntry.Status.SKIPPED, entries.get(GAP_2).getStatus());
        assertEquals(before + 1, outcomes.size());
        SearchPlanQueue.Outcome outcome = outcomes.get(outcomes.size() - 1);
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, outcome.getReason());
        assertEquals("Follow-up searches finished: 0 queries run, 0 sources from 0 domains.", outcome.text());
    }

    @Test
    public void aBoundedRunAskedWhileThePlanRunsJoinsItAtTheFront() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        queue.addPriority(GAP_1, "nachrecherche", "Funkortung Helm Baustelle Studie", "Nachrecherche F003");
        assertFalse("the queue runs already", queue.runOnly(Collections.singletonList(GAP_1)));
        assertFalse(queue.isBoundedRun());
        port.complete(false); // Alpha Query
        port.complete(false); // the follow-up search, first in line
        port.complete(false); // Beta Query
        assertEquals(Arrays.asList("Alpha Query", "Funkortung Helm Baustelle Studie", "Beta Query"), port.searched);
    }

    @Test
    public void aStopEndsTheBoundedRunAndTheNextRunIsTheWholePlan() throws Exception {
        SearchPlanQueue queue = twoNodesAndTwoFollowUps(null);
        queue.runOnly(Arrays.asList(GAP_1, GAP_2));
        queue.stop();
        assertFalse(queue.isBoundedRun());
        port.fail("CANCELLED"); // the cancelled request reports back
        assertEquals("the cancelled search stays pending", SearchPlanEntry.Status.PENDING,
                store.loadEntries().get(GAP_1).getStatus());
        assertTrue(outcomes.isEmpty());
        assertTrue(queue.runOnly(Arrays.asList(GAP_1, GAP_2)));
        port.complete(false);
        port.complete(false);
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, outcomes.get(0).getReason());
        queue.run();
        assertEquals("the whole plan runs again", "Alpha Query", port.searched.get(port.searched.size() - 1));
    }

    /**
     * Codex, PR #297: a follow-up search the plan replaces once its retries are spent (here: no worker browser, every
     * time) stays in the bounded run; the replacement runs in its place instead of ending the run with it pending.
     */
    @Test
    public void aBoundedRunRunsTheReplacementOfOneOfItsSearches() throws Exception {
        SearchPlanQueue queue = twoNodesAndTwoFollowUps(null);
        assertTrue(queue.runOnly(Collections.singletonList(GAP_1)));
        String replacement = null;
        for (int round = 0; round < 20 && replacement == null; round++) {
            port.fail(SearchPlanQueue.NO_WORKER_BROWSER); // no failing engine: back to pending, or replaced
            for (String id : store.loadEntries().keySet()) {
                if (id.startsWith(GAP_1 + "-plan-")) {
                    replacement = id;
                }
            }
        }
        assertNotNull("the plan replaced the search once its retries were spent", replacement);
        assertEquals(GAP_1, SearchPlanQueue.repeatedId(replacement));
        assertEquals(SearchPlanEntry.Status.SKIPPED, store.loadEntries().get(GAP_1).getStatus());
        assertTrue("the run goes on with the replacement", queue.isRunning());
        assertTrue(queue.isBoundedRun());
        assertTrue(outcomes.isEmpty());
        assertEquals(SearchPlanEntry.Status.RUNNING, store.loadEntries().get(replacement).getStatus());
        port.complete(false);
        assertEquals(SearchPlanEntry.Status.DONE, store.loadEntries().get(replacement).getStatus());
        assertFalse(queue.isRunning());
        assertEquals(1, outcomes.size());
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, outcomes.get(0).getReason());
        for (String query : port.searched) {
            assertEquals("nothing but the follow-up search ran", "Funkortung Helm Baustelle Studie", query);
        }
        assertEquals(SearchPlanEntry.Status.PENDING, store.loadEntries().get(GAP_2).getStatus());
        assertEquals("an entry of its own gives its own id", GAP_2, SearchPlanQueue.repeatedId(GAP_2));
    }

    /**
     * Review of PR #297: a stop ends the bounded run before its cancelled search reports back; a page worker's query
     * that search sent before the cancel is still dropped, and no pending query of it waits for the next run.
     */
    @Test
    public void aPageWorkersQueryThatArrivesAfterTheStopOfABoundedRunIsDroppedToo() throws Exception {
        SearchPlanQueue queue = twoNodesAndTwoFollowUps(null);
        queue.setTeam(team(1));
        assertTrue(queue.runOnly(Collections.singletonList(GAP_1)));
        queue.stop();
        assertFalse(queue.isBoundedRun());
        queue.onTeamQuery("req-1", "Funkortung Helm Genauigkeit Messung", ""); // sent before the cancel
        current().onSearchEvent("req-1", "failed", "CANCELLED", false);
        boolean dropped = false;
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.WORKER) {
                assertEquals(SearchPlanEntry.Status.SKIPPED, entry.getStatus());
                assertTrue(entry.getNote(), entry.getNote().endsWith(SearchPlanQueue.BOUNDED_RUN));
                dropped = true;
            }
        }
        assertTrue("the dropped query stays on record", dropped);
        assertEquals(SearchPlanEntry.Status.PENDING, store.loadEntries().get(GAP_1).getStatus());
        // a query of a search the whole plan started is taken as before
        queue.run();
        String request = port.requests.get(port.requests.size() - 1);
        queue.onTeamQuery(request, "Alpha Query Vergleich Studie", "");
        boolean taken = false;
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            taken |= entry.getOrigin() == SearchPlanEntry.Origin.WORKER
                    && entry.getStatus() != SearchPlanEntry.Status.SKIPPED;
        }
        assertTrue(taken);
    }

    /**
     * Review of PR #297: entries asked for while a bounded run runs join it (they ran never before and were reported
     * as held back by the source limit), and "Run search plan" meanwhile turns it into the whole plan.
     */
    @Test
    public void entriesAskedWhileABoundedRunRunsJoinIt() throws Exception {
        SearchPlanQueue queue = twoNodesAndTwoFollowUps(null);
        assertTrue(queue.runOnly(Collections.singletonList(GAP_1)));
        assertTrue("they join the bounded run", queue.runOnly(Collections.singletonList(GAP_2)));
        assertTrue(queue.isBoundedRun());
        port.complete(false);
        port.complete(false);
        assertEquals(Arrays.asList("Funkortung Helm Baustelle Studie", "Exoskelett Rücken Belastung Messung"),
                port.searched);
        assertEquals(1, outcomes.size());
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, outcomes.get(0).getReason());
        assertTrue(outcomes.get(0).text(), outcomes.get(0).text().startsWith("Follow-up searches finished: 2 queries"));
    }

    @Test
    public void runSearchPlanWhileABoundedRunRunsMakesItTheWholePlan() throws Exception {
        SearchPlanQueue other = twoNodesAndTwoFollowUps(null);
        assertTrue(other.runOnly(Collections.singletonList(GAP_1)));
        other.run();
        assertFalse("the whole plan runs now", other.isBoundedRun());
        assertTrue(other.isRunning());
        for (int i = 0; i < 4 && other.isRunning(); i++) {
            port.complete(false);
        }
        assertTrue(port.searched.toString(), port.searched.containsAll(Arrays.asList("Funkortung Helm Baustelle Studie",
                "Exoskelett Rücken Belastung Messung", "Alpha Query", "Beta Query")));
    }

    @Test
    public void aDroppedEntryKeepsTheGivenReason() throws Exception {
        SearchPlanQueue queue = twoNodesAndTwoFollowUps(null);
        assertTrue(queue.drop(GAP_1, "Replaced by a newer follow-up research"));
        assertEquals("Replaced by a newer follow-up research", store.loadEntries().get(GAP_1).getNote());
        assertTrue(queue.drop(GAP_2));
        assertEquals("Dropped by the user", store.loadEntries().get(GAP_2).getNote());
        assertFalse("only a pending entry", queue.drop(GAP_2, "again"));
    }

    // ---- the follow-up research beside PR #296's placing of the workers' searches and the other-words rule --------

    private void threeNodes() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query"), node("c", "C", "Gamma Query")),
                Collections.<String, List<String>>emptyMap());
    }

    private void addTheTwoFollowUps(SearchPlanQueue queue) throws Exception {
        assertEquals(GAP_1, queue.addPriority(GAP_1, "nachrecherche", "Funkortung Helm Baustelle Studie",
                "Nachrecherche F003: Wie genau ist die Ortung?"));
        assertEquals(GAP_2, queue.addPriority(GAP_2, "nachrecherche", "Exoskelett Rücken Belastung Messung",
                "Nachrecherche F007: Was misst ein Exoskelett?"));
    }

    /**
     * Follow-up searches asked for while the whole plan runs are PRIORITY entries of no node. The placing of a
     * worker's search (behind every pending base query, shared out by round) moves only the plan's own order, so the
     * follow-up searches keep their order and run next, each with the planned ranking every plan entry gets (the one
     * the runtime puts the source-kind order on). A worker's search that asks a pending follow-up search's question
     * in other words is dropped: that search runs anyway.
     */
    @Test
    public void followUpSearchesAskedWhileTheWholePlanRunsKeepTheirOrderAndRunBeforeTheWorkersSearches()
            throws Exception {
        threeNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(1));
        queue.run();
        assertEquals(Collections.singletonList("Alpha Query"), port.searched);
        addTheTwoFollowUps(queue);
        assertFalse("the whole plan runs: they run in it by their place",
                queue.runOnly(Arrays.asList(GAP_1, GAP_2)));
        // a page worker reading the first base query's hits suggests a new search and one in other words
        queue.onTeamQuery("req-1", "Alpha Kosten Vergleich", "");
        queue.onTeamQuery("req-1", "Funkortung Baustelle Helm", "");
        assertEquals(Arrays.asList(GAP_1, GAP_2), store.loadRecord().getPriority());
        List<String> order = new ArrayList<String>();
        String repeatNote = null;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getStatus() == SearchPlanEntry.Status.SKIPPED) {
                repeatNote = entry.getQuery() + ": " + entry.getNote();
            } else {
                order.add(entry.getQuery());
            }
        }
        assertEquals("Funkortung Baustelle Helm: Rejected: asks the same as the search "
                + "\"Funkortung Helm Baustelle Studie\"", repeatNote);
        List<String> expected = Arrays.asList("Funkortung Helm Baustelle Studie", "Exoskelett Rücken Belastung Messung",
                "Alpha Query", "Beta Query", "Gamma Query", "Alpha Kosten Vergleich");
        assertEquals(expected, order);
        for (int i = 1; i <= 5; i++) {
            port.completeRequest("req-" + i);
        }
        assertEquals(Arrays.asList("Alpha Query", "Funkortung Helm Baustelle Studie",
                "Exoskelett Rücken Belastung Messung", "Beta Query", "Gamma Query", "Alpha Kosten Vergleich"),
                port.searched);
        for (String ranking : port.rankings) {
            assertEquals(SearchPlanQueue.PLANNED_RANKING, ranking);
        }
        assertEquals(SearchPlanEntry.Status.DONE, store.loadEntries().get(GAP_1).getStatus());
        assertEquals(SearchPlanEntry.Status.DONE, store.loadEntries().get(GAP_2).getStatus());
    }

    /**
     * The other-words rule judges only a page worker's suggestion. A follow-up search was planned for an open
     * question of the book run against the searches already made (the same-words hygiene of FollowUpSearches, and
     * again at dispatch), and the user started it: it runs even when it asks a base query's question in other words.
     */
    @Test
    public void aFollowUpSearchIsNotJudgedByTheOtherWordsRule() throws Exception {
        threeNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        port.complete(false);
        assertEquals(Arrays.asList("Alpha Query", "Beta Query"), port.searched);
        String gap = SearchPlanQueue.BOOK_GAP_PREFIX + "r1-1";
        assertEquals(gap, queue.addPriority(gap, "nachrecherche", "Alpha Query Details", "Nachrecherche F001"));
        assertEquals("a worker's search in these words would be dropped", "Alpha Query",
                SameQuestion.earlierAsking("Alpha Query Details", store.loadEntries().values()));
        port.complete(false);
        assertEquals(Arrays.asList("Alpha Query", "Beta Query", "Alpha Query Details"), port.searched);
        assertEquals(SearchPlanEntry.Status.RUNNING, store.loadEntries().get(gap).getStatus());
    }

    private void completeWith(String... sourceIds) {
        sources.next = Arrays.asList(sourceIds);
        port.complete(false);
        sources.next = Collections.<String>emptyList();
    }

    /**
     * The usual way: the plan ended with every node covered, the book run found open questions, and the follow-up
     * searches run after it. They belong to no node, so no coverage and no node budget holds them back.
     */
    @Test
    public void followUpSearchesRunAfterAPlanThatEndedWithEveryNodeCovered() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        completeWith("s1", "s2", "s3");
        completeWith("s4", "s5", "s6");
        assertFalse(queue.isRunning());
        assertEquals(1, outcomes.size());
        assertTrue(outcomes.get(0).getUncovered().toString(), outcomes.get(0).getUncovered().isEmpty());
        addTheTwoFollowUps(queue);
        assertTrue(queue.runOnly(Arrays.asList(GAP_1, GAP_2)));
        completeWith("s7");
        port.complete(false);
        assertEquals(Arrays.asList("Alpha Query", "Beta Query", "Funkortung Helm Baustelle Studie",
                "Exoskelett Rücken Belastung Messung"), port.searched);
        assertEquals(2, outcomes.size());
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, outcomes.get(1).getReason());
        assertEquals(SearchPlanEntry.Status.DONE, store.loadEntries().get(GAP_2).getStatus());
    }

    /** Asked for while the whole plan runs, the follow-up searches run before the plan ends on full coverage. */
    @Test
    public void followUpSearchesAskedWhileTheWholePlanRunsRunBeforeItEndsOnFullCoverage() throws Exception {
        build(Arrays.asList(node("a", "A", "Alpha Query"), node("b", "B", "Beta Query")),
                Collections.<String, List<String>>emptyMap());
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.run();
        completeWith("s1", "s2", "s3");
        addTheTwoFollowUps(queue);
        assertFalse(queue.runOnly(Arrays.asList(GAP_1, GAP_2)));
        completeWith("s4", "s5", "s6"); // every node is covered now
        assertTrue(queue.isRunning());
        assertTrue(outcomes.isEmpty());
        port.complete(false);
        port.complete(false);
        assertEquals(Arrays.asList("Alpha Query", "Beta Query", "Funkortung Helm Baustelle Studie",
                "Exoskelett Rücken Belastung Messung"), port.searched);
        assertFalse(queue.isRunning());
        assertEquals(1, outcomes.size());
        assertEquals(SearchPlanEntry.Status.DONE, store.loadEntries().get(GAP_1).getStatus());
        assertEquals(SearchPlanEntry.Status.DONE, store.loadEntries().get(GAP_2).getStatus());
    }

    /** A bounded run drops every worker's search before the other-words rule could judge it. */
    @Test
    public void inABoundedRunAWorkersSearchInOtherWordsIsDroppedAsPartOfTheRunNotAsARepeat() throws Exception {
        threeNodes();
        SearchPlanQueue queue = queue(caps(3, 4, 60));
        queue.setTeam(team(1));
        addTheTwoFollowUps(queue);
        assertTrue(queue.runOnly(Arrays.asList(GAP_1, GAP_2)));
        queue.onTeamQuery("req-1", "Exoskelett Rücken Belastung", "");
        String note = null;
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.WORKER) {
                note = entry.getNote();
            }
        }
        assertEquals(SearchPlanQueue.GATE_REJECTED + SearchPlanQueue.BOUNDED_RUN, note);
        assertEquals("not counted as a repeat", 0, queue.workerRepeatsDropped());
        port.completeRequest("req-1");
        port.completeRequest("req-2");
        assertEquals(Arrays.asList("Funkortung Helm Baustelle Studie", "Exoskelett Rücken Belastung Messung"),
                port.searched);
        assertEquals(Arrays.asList(SearchPlanQueue.PLANNED_RANKING, SearchPlanQueue.PLANNED_RANKING), port.rankings);
    }

    // ---- fakes ---------------------------------------------------------------------------------------

    private final class FakePort implements SearchPlanQueue.SearchPort {
        final List<String> searched = new ArrayList<String>();
        final List<String> languages = new ArrayList<String>();
        final List<String> rankings = new ArrayList<String>();
        final List<Integer> caps = new ArrayList<Integer>();
        final List<String> requests = new ArrayList<String>();
        SearchPlanQueue owner;
        int cancels;
        final List<String> teamRequests = new ArrayList<String>();
        final List<String> teamNodes = new ArrayList<String>();

        public String searchAsTeam(String query, String language, String ranking, int visitLimit, int sourceCap,
                                   String nodeLabel) {
            String id = search(query, language, ranking, visitLimit, sourceCap);
            teamRequests.add(id);
            teamNodes.add(nodeLabel);
            return id;
        }

        void completeRequest(String id) {
            sources.byRequest.put(id, new ArrayList<String>(sources.next));
            current().onSearchEvent(id, "completed", "", false);
        }

        public String search(String query, String language, String ranking, int visitLimit, int sourceCap) {
            searched.add(query);
            languages.add(language);
            rankings.add(ranking);
            caps.add(sourceCap);
            String id = "req-" + searched.size();
            requests.add(id);
            return id;
        }

        public void cancel() {
            cancels++;
        }

        void complete(boolean keywordFallback) {
            String id = requests.get(requests.size() - 1);
            sources.byRequest.put(id, new ArrayList<String>(sources.next));
            current().onSearchEvent(id, "completed", "", keywordFallback);
        }

        void fail(String reason) {
            current().onSearchEvent(requests.get(requests.size() - 1), "failed", reason, false);
        }
    }

    private SearchPlanQueue lastQueue;

    private SearchPlanQueue current() {
        return lastQueue;
    }

    private final class FakeSources implements SearchPlanQueue.Sources {
        final Map<String, List<String>> byRequest = new LinkedHashMap<String, List<String>>();
        final Map<String, String> domains = new HashMap<String, String>();
        List<String> next = Collections.emptyList();

        public List<String> acceptedBy(String requestId) {
            List<String> ids = byRequest.get(requestId);
            return ids == null ? Collections.<String>emptyList() : ids;
        }

        public String of(String sourceId) {
            String domain = domains.get(sourceId);
            return domain == null ? sourceId + ".example" : domain;
        }
    }
}
