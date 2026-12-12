package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.store.FileResearchTaskStore;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

/**
 * A search plan queue over a real store in a temporary folder with a scripted search port, scripted sources per
 * query, a planner that writes {@link #plannerQueries} numbered queries per requested node, and a gap review that
 * reads a scripted analysis per research cycle under the plan's own bar. It records what the queue tells the session:
 * the mid-cycle notices, the cycle checks at the boundaries where the plan goes on, and the outcomes.
 */
final class PlanQueueHarness {

    final SearchPlanStore store;
    /** The sources each query accepts, by query. */
    final Map<String, List<String>> sourcesByQuery = new HashMap<String, List<String>>();
    /** The domain of a source; unlisted ones get "{id}.example". */
    final Map<String, String> domains = new HashMap<String, String>();
    final List<String> searched = new ArrayList<String>();
    /** The parked hits the sources report ({@link SearchPlanQueue.Sources#parked()}). */
    final List<SearchPlanQueue.ParkedHit> parked = new ArrayList<SearchPlanQueue.ParkedHit>();
    final List<String> requests = new ArrayList<String>();
    final Map<String, String> queryByRequest = new HashMap<String, String>();
    final List<SearchPlanQueue.Outcome> outcomes = new ArrayList<SearchPlanQueue.Outcome>();
    /** Every mid-cycle notice: nodes, sources. */
    final List<List<Integer>> coveredNotices = new ArrayList<List<Integer>>();
    final List<SearchPlanQueue.CycleCheck> cycleChecks = new ArrayList<SearchPlanQueue.CycleCheck>();
    final List<ConceptQueryPlan.Request> plannerRequests = new ArrayList<ConceptQueryPlan.Request>();
    /** The analysis the gap review reads at the boundary of each research cycle; none = no settled analysis. */
    final Map<Integer, EvidenceGaps.Analysis> analyses = new HashMap<Integer, EvidenceGaps.Analysis>();
    /** How many queries the planner writes per requested node. */
    int plannerQueries = 3;
    /** Whether the planner answers at once; otherwise {@link #deliver()} answers. */
    boolean autoAnswer = true;
    /** The planner's answer to every request when set; {@code null} = {@link #plannerQueries} numbered queries. */
    ConceptQueryPlan.Result plannerAnswer;
    /** Whether the planner answers {@code null} (no model, no usable answer). */
    boolean plannerAnswersNothing;
    /** Whether the queue has no planner at all (one research cycle). */
    boolean withoutPlanner;
    private SearchPlanQueue.Replanned pendingAnswer;
    private ConceptQueryPlan.Request pendingRequest;
    SearchPlanQueue queue;
    private long now = 1_000L;
    private int ids;
    private int heldIds;

    private final Executor direct = new Executor() {
        public void execute(Runnable command) {
            command.run();
        }
    };

    PlanQueueHarness(File project) {
        store = new SearchPlanStore(new FileResearchTaskStore(new File(project, "tasks")), project);
    }

    static ConceptQueryPlan.Node node(String id, String label, String base) {
        return new ConceptQueryPlan.Node(id, label, Collections.singletonList(label), "", base);
    }

    /** Merges the nodes with their queries (base query first) into the stored plan, as the plan build does. */
    void build(List<ConceptQueryPlan.Node> nodes, Map<String, List<String>> queries) throws Exception {
        SearchPlanMerger.Result result = SearchPlanMerger.merge(store.loadRecord(), store.loadEntries(), "research",
                1, "de", nodes, queries, new SearchPlanMerger.IdSource() {
                    public String next() {
                        return String.format("plan-%04d", ++ids);
                    }
                }, ++now);
        store.saveAll(result.getChanged());
        store.saveRecord(result.getRecord());
    }

    /** A queue on the harness' store with its planner and its gap review under {@code quality}. */
    SearchPlanQueue queue(SearchPlanCoverage.Caps caps, CoverageQuality quality) {
        queue = new SearchPlanQueue(store, port, sources, new SearchPlanQueue.Busy() {
            public boolean busy() {
                return false;
            }
        }, new SearchPlanQueue.Listener() {
            public void changed() {
            }

            public void finished(SearchPlanQueue.Outcome outcome) {
                outcomes.add(outcome);
            }

            @Override
            public void allNodesCovered(int nodes, int sources) {
                coveredNotices.add(Arrays.asList(nodes, sources));
            }

            @Override
            public void cycleGoesOn(SearchPlanQueue.CycleCheck check) {
                cycleChecks.add(check);
            }
        }, direct, new SearchPlanQueue.Clock() {
            public long now() {
                return ++now;
            }
        }, caps, withoutPlanner ? null : new SearchPlanQueue.Replanner() {
            public void replan(ConceptQueryPlan.Request request, SearchPlanQueue.Replanned callback) {
                plannerRequests.add(request);
                if (autoAnswer) {
                    callback.done(plannerAnswersNothing ? null : answer(request));
                } else {
                    pendingRequest = request;
                    pendingAnswer = callback;
                }
            }
        });
        queue.setCoverageQuality(quality);
        queue.setGapReview(new SearchPlanQueue.GapReview() {
            public EvidenceGaps.Gaps atCycleBoundary(Collection<String> active, Collection<SearchPlanEntry> entries) {
                throw new AssertionError("the queue hands its bar to the review");
            }

            @Override
            public EvidenceGaps.Gaps atCycleBoundary(Collection<String> active, Collection<SearchPlanEntry> entries,
                                                     CoverageQuality bar) {
                EvidenceGaps.Analysis analysis;
                try {
                    analysis = analyses.get(store.loadRecord().getCycle());
                } catch (Exception unreadable) {
                    throw new AssertionError(unreadable);
                }
                return analysis == null ? EvidenceGaps.Gaps.NONE : EvidenceGaps.of(analysis, active, entries,
                        Collections.<String>emptyList(), 3, 3, bar);
            }
        }, direct);
        return queue;
    }

    /**
     * The planner's answer: {@link #plannerAnswer} when set, else {@link #plannerQueries} numbered queries per
     * requested node ({@link #cycleQuery}).
     */
    ConceptQueryPlan.Result answer(ConceptQueryPlan.Request request) {
        if (plannerAnswer != null) {
            return plannerAnswer;
        }
        List<ConceptQueryPlan.NodePlan> plans = new ArrayList<ConceptQueryPlan.NodePlan>();
        for (ConceptQueryPlan.Node node : request.getNodes()) {
            List<String> queries = new ArrayList<String>();
            for (int j = 1; j <= plannerQueries; j++) {
                queries.add(cycleQuery(node.getBaseQuery(), request.getCycle(), j));
            }
            plans.add(new ConceptQueryPlan.NodePlan(node.getId(), "", queries, ""));
        }
        return new ConceptQueryPlan.Result(plans);
    }

    /**
     * The {@code j}-th query the planner writes for a node in research cycle {@code cycle}; its words differ from every
     * other cycle's (the search hygiene compares the set of words).
     */
    static String cycleQuery(String baseQuery, int cycle, int j) {
        return baseQuery + " Zyklus" + cycle + " Frage" + j;
    }

    /** Answers the held planner request ({@link #autoAnswer} off). */
    void deliver() {
        SearchPlanQueue.Replanned callback = pendingAnswer;
        ConceptQueryPlan.Request request = pendingRequest;
        pendingAnswer = null;
        pendingRequest = null;
        callback.done(answer(request));
    }

    /** The query accepts these sources. */
    void found(String query, List<String> sourceIds) {
        sourcesByQuery.put(query, new ArrayList<String>(sourceIds));
    }

    /** {@code prefix + from} … {@code prefix + to}. */
    static List<String> ids(String prefix, int from, int to) {
        List<String> out = new ArrayList<String>();
        for (int i = from; i <= to; i++) {
            out.add(prefix + i);
        }
        return out;
    }

    /** Whether a search of the plan runs right now. */
    boolean searching() {
        return queue.hasRunningEntry();
    }

    /** The running search ends with the sources its query accepts. */
    void complete() {
        String id = requests.get(requests.size() - 1);
        queue.onSearchEvent(id, "completed", "", false);
    }

    /** Completes searches until none runs (the plan ended or waits for nothing); at most {@code max}. */
    void completeAll(int max) {
        int guard = 0;
        while (searching() && guard++ < max) {
            complete();
        }
    }

    /** "Stop search plan" while a search runs: the cancelled search goes back to pending. */
    void stopDuringSearch() {
        queue.stop();
        queue.onSearchEvent(requests.get(requests.size() - 1), "failed", "CANCELLED", false);
    }

    /** The pending entries of the plan, as the gate counts them. */
    int pending() throws Exception {
        int pending = 0;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getStatus() == SearchPlanEntry.Status.PENDING) {
                pending++;
            }
        }
        return pending;
    }

    /**
     * Stores page workers' suggestions held for the next research cycle of {@code nodeId}, oldest first, as the queue
     * holds them ({@link SearchPlanQueue#heldNote}).
     */
    List<String> holdSuggestions(String nodeId, String nodeLabel, int count) throws Exception {
        SearchPlanRecord record = store.loadRecord();
        List<String> order = new ArrayList<String>(record.getOrder());
        List<String> queries = new ArrayList<String>();
        for (int i = 1; i <= count; i++) {
            String query = "Vorschlag " + i + " " + nodeLabel;
            long at = ++now;
            SearchPlanEntry held = SearchPlanEntry.submit(String.format("held-%s-%04d", nodeId, i), "research", nodeId,
                    nodeLabel, query, SearchPlanEntry.Origin.WORKER, at)
                    .skipped(SearchPlanQueue.heldNote(record.getCycle() + 1, "the node's 4 searches of research cycle "
                            + record.getCycle() + " ran or are planned"), at);
            store.save(held);
            order.add(held.getId());
            queries.add(query);
        }
        store.saveRecord(record.withOrder(order, record.getPriority()));
        return queries;
    }

    /**
     * Stores one page worker's suggestion {@code query} held for the next research cycle of {@code nodeId}, after the
     * ones held before, as the queue holds them ({@link SearchPlanQueue#heldNote}).
     */
    void holdSuggestion(String nodeId, String nodeLabel, String query) throws Exception {
        SearchPlanRecord record = store.loadRecord();
        List<String> order = new ArrayList<String>(record.getOrder());
        long at = ++now;
        SearchPlanEntry held = SearchPlanEntry.submit(String.format("held-%s-q%04d", nodeId, ++heldIds), "research",
                nodeId, nodeLabel, query, SearchPlanEntry.Origin.WORKER, at)
                .skipped(SearchPlanQueue.heldNote(record.getCycle() + 1, "the node's 4 searches of research cycle "
                        + record.getCycle() + " ran or are planned"), at);
        store.save(held);
        order.add(held.getId());
        store.saveRecord(record.withOrder(order, record.getPriority()));
    }

    /** One node of a scripted analysis: status OK with {@code distinct} distinct passages. */
    static EvidenceGaps.NodeEvidence ok(String nodeId, int distinct) {
        return new EvidenceGaps.NodeEvidence(nodeId, EvidenceGaps.Status.OK, distinct + 4, distinct, 8, 8,
                Collections.<String>emptyList(), Collections.<String, Integer>emptyMap());
    }

    /** A settled analysis of the material read so far. */
    static EvidenceGaps.Analysis analysis(String id, EvidenceGaps.NodeEvidence... nodes) {
        return SearchPlanQueueTest.analysis(id, true, Arrays.asList(nodes),
                Collections.<EvidenceGaps.NewTopic>emptyList());
    }

    private final SearchPlanQueue.SearchPort port = new SearchPlanQueue.SearchPort() {
        public String search(String query, String language, String ranking, int visitLimit, int sourceCap) {
            searched.add(query);
            String id = "req-" + searched.size();
            requests.add(id);
            queryByRequest.put(id, query);
            return id;
        }

        public void cancel() {
        }
    };

    private final SearchPlanQueue.Sources sources = new SearchPlanQueue.Sources() {
        public List<String> acceptedBy(String requestId) {
            String query = queryByRequest.get(requestId);
            List<String> found = query == null ? null : sourcesByQuery.get(query);
            return found == null ? Collections.<String>emptyList() : found;
        }

        public String of(String sourceId) {
            String domain = domains.get(sourceId);
            return domain == null ? sourceId + ".example" : domain;
        }

        @Override
        public List<SearchPlanQueue.ParkedHit> parked() {
            return new ArrayList<SearchPlanQueue.ParkedHit>(parked);
        }
    };
}
