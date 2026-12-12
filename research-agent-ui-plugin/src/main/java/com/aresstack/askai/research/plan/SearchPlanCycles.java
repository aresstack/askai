package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.domain.scope.TypedBlacklist;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The later research cycles of the search plan. A cycle ends when the queue has no pending entry left; the nodes
 * that are still not covered ({@link SearchPlanCoverage#covered}) are then planned again, once per cycle, from
 * another angle: the planner gets every query already run and the domains the earlier cycles found for the node
 * ({@code DOMAINS FOUND SO FAR}), so three shop listings of one handbook are no reason to stop. Pure: it builds the
 * planner request and turns the answer into the entries and the record of the next cycle.
 * <p>
 * The live run of 2026-11-09 ran one pass of 16 queries, skipped 11 of them as "covered" and announced 5 of 5
 * nodes covered with shop pages, a 404 page and two search-result pages as the sources. A plan that stops after
 * one pass is not research; one that reports that stop as coverage is not honest.
 */
public final class SearchPlanCycles {

    /** The planner may write at most this many queries per node and cycle (the per-call limit of D5). */
    public static final int MAX_QUERIES_PER_NODE_AND_CYCLE = SearchPlanBuilder.MAX_VARIANTS;

    /** What the next cycle adds. */
    public static final class Result {
        private final SearchPlanRecord record;
        private final List<SearchPlanEntry> added;
        private final List<SearchPlanEntry> rejected;

        Result(SearchPlanRecord record, List<SearchPlanEntry> added) {
            this(record, added, java.util.Collections.<SearchPlanEntry>emptyList());
        }

        Result(SearchPlanRecord record, List<SearchPlanEntry> added, List<SearchPlanEntry> rejected) {
            this.record = record;
            this.added = java.util.Collections.unmodifiableList(added);
            this.rejected = java.util.Collections.unmodifiableList(rejected);
        }

        /** The record of the next cycle (entries written first, record last). */
        public SearchPlanRecord getRecord() {
            return record;
        }

        /** The new pending entries of the cycle, in plan order. */
        public List<SearchPlanEntry> getAdded() {
            return added;
        }

        /**
         * The planner's queries the search hygiene turned away (a repeat of a query searched or planned, or one of
         * no usable form), as skipped entries with their reason, in plan order. They count for no budget.
         */
        public List<SearchPlanEntry> getRejected() {
            return rejected;
        }
    }

    /**
     * What the one further research cycle of the themes without a read primary source
     * ({@link SearchPlanCoverage#lacksOnlyPrimary}) reads first, chosen at the cycle boundary: per theme the searches
     * that read its parked hits with a primary address on their host, then the page workers' held suggestions that
     * name a paragraph, a norm, a law or an authority, before the planner's variants, and how many variants the
     * planner may add for it. All its entries carry the aim {@link SearchPlanEntry#AIM_PRIMARY}. Immutable.
     */
    public static final class PrimaryPlan {
        /** No theme due: the cycle is planned as without the rule. */
        public static final PrimaryPlan NONE = new PrimaryPlan(Collections.<String, List<String>>emptyMap(),
                Collections.<String, List<String>>emptyMap(), Collections.<String, Integer>emptyMap(), false);

        private final Map<String, List<String>> first;
        private final Map<String, List<String>> named;
        private final Map<String, Integer> variantRoom;
        private final boolean primaryOnly;

        PrimaryPlan(Map<String, List<String>> first, Map<String, List<String>> named, Map<String, Integer> variantRoom,
                    boolean primaryOnly) {
            this.first = Collections.unmodifiableMap(new LinkedHashMap<String, List<String>>(first));
            this.named = Collections.unmodifiableMap(new LinkedHashMap<String, List<String>>(named));
            this.variantRoom = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(variantRoom));
            this.primaryOnly = primaryOnly;
        }

        /** The themes due for their further cycle, by node id, in concept order. */
        public Set<String> getAimed() {
            return variantRoom.keySet();
        }

        /** The searches the theme's further cycle runs first (parked reads, then held suggestions). */
        public List<String> first(String nodeId) {
            List<String> queries = first.get(nodeId);
            return queries == null ? Collections.<String>emptyList() : queries;
        }

        /** The held suggestions naming a primary source that got no search of their own (at most three). */
        public List<String> named(String nodeId) {
            List<String> queries = named.get(nodeId);
            return queries == null ? Collections.<String>emptyList() : queries;
        }

        /** The planner's variants the theme's further cycle may add; {@code -1} for a theme that is not due. */
        public int variantRoom(String nodeId) {
            Integer room = variantRoom.get(nodeId);
            return room == null ? -1 : room.intValue();
        }

        public boolean isEmpty() {
            return variantRoom.isEmpty();
        }

        /**
         * Whether the cycle researches the due themes alone: such a cycle is no further deepening of a thin theme
         * ({@link SearchPlanRecord#getSourcedSinceCycle()}).
         */
        public boolean isPrimaryOnly() {
            return primaryOnly;
        }

        /** The same plan for the request the planner gets: primary-only when every requested node is due. */
        PrimaryPlan forRequest(ConceptQueryPlan.Request request) {
            boolean only = !variantRoom.isEmpty() && request != null && !request.getNodes().isEmpty();
            if (only) {
                for (ConceptQueryPlan.Node node : request.getNodes()) {
                    only &= variantRoom.containsKey(node.getId());
                }
            }
            return new PrimaryPlan(first, named, variantRoom, only);
        }
    }

    private SearchPlanCycles() {
    }

    /**
     * The further cycle of the themes in {@code due}: per theme at most {@code q} searches, the smaller of
     * {@link SearchPlanCoverage.Caps#getQueriesPerNode()} and what its budget up to the next cycle leaves
     * ({@link SearchPlanCoverage.Caps#queriesUpTo}). First the searches that read its parked hits with a primary
     * address (one per host, the highest reranked first, at most two), then its held suggestions that name a primary
     * source ({@link PrimarySources#namesPrimary}, oldest first, at most two), together at most {@code q - 1}: the
     * planner keeps at least one variant. A search the hygiene would turn away is not taken.
     *
     * @param parked    the parked hits of the workspace ({@link SearchPlanQueue.Sources#parked()})
     * @param blacklist the typed blacklist; a hit it hits is not read
     */
    static PrimaryPlan primaryPlan(SearchPlanRecord record, Collection<SearchPlanEntry> entries,
                                   Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                   SearchPlanCoverage.Caps caps, Collection<String> due,
                                   List<SearchPlanQueue.ParkedHit> parked, TypedBlacklist blacklist) {
        if (due == null || due.isEmpty()) {
            return PrimaryPlan.NONE;
        }
        TypedBlacklist bl = blacklist == null ? TypedBlacklist.empty() : blacklist;
        int cycle = record.getCycle();
        List<String> earlier = SearchPlanQueue.searchedOrPlanned(entries);
        // the theme of a parked hit: the plan entry that parked it, else the entry whose search request did
        Map<String, String> nodeOfEntry = new HashMap<String, String>();
        Map<String, String> nodeOfRequest = new HashMap<String, String>();
        for (SearchPlanEntry entry : entries) {
            nodeOfEntry.put(entry.getId(), entry.getNodeId());
            for (String request : entry.getRequestIds()) {
                nodeOfRequest.put(request, entry.getNodeId());
            }
        }
        Set<String> ran = SearchPlanProgress.ranQueries(entries);
        int perNodeMax = Math.max(1, Math.min(MAX_QUERIES_PER_NODE_AND_CYCLE, caps.getQueriesPerNode()));
        Map<String, List<String>> first = new LinkedHashMap<String, List<String>>();
        Map<String, List<String>> named = new LinkedHashMap<String, List<String>>();
        Map<String, Integer> room = new LinkedHashMap<String, Integer>();
        for (SearchPlanRecord.Node node : record.getNodes()) {
            if (!node.isActive() || !due.contains(node.getId())) {
                continue;
            }
            SearchPlanCoverage.NodeCoverage nc = coverage.get(node.getId());
            int left = caps.queriesUpTo(cycle + 1) - (nc == null ? 0 : nc.getQueriesRun());
            int q = Math.max(1, Math.min(caps.getQueriesPerNode(), left));
            List<String> queries = new ArrayList<String>();
            // a) its parked hits with a primary address, read through a search on their host
            List<SearchPlanQueue.ParkedHit> hits = new ArrayList<SearchPlanQueue.ParkedHit>();
            for (SearchPlanQueue.ParkedHit hit : parked == null
                    ? Collections.<SearchPlanQueue.ParkedHit>emptyList() : parked) {
                String nodeId = nodeOfEntry.get(hit.getPlanEntryId());
                if (nodeId == null || nodeId.isEmpty()) {
                    nodeId = nodeOfRequest.get(hit.getSearchRequestId());
                }
                if (node.getId().equals(nodeId) && PrimarySources.isPrimaryAddress(hit.getUrl())
                        && !bl.matches(hit.getTitle(), "", hit.getUrl())) {
                    hits.add(hit);
                }
            }
            Collections.sort(hits, new java.util.Comparator<SearchPlanQueue.ParkedHit>() {
                public int compare(SearchPlanQueue.ParkedHit a, SearchPlanQueue.ParkedHit b) {
                    double x = Double.isNaN(a.getRerankScore()) ? Double.NEGATIVE_INFINITY : a.getRerankScore();
                    double y = Double.isNaN(b.getRerankScore()) ? Double.NEGATIVE_INFINITY : b.getRerankScore();
                    return Double.compare(y, x);
                }
            });
            Set<String> hosts = new HashSet<String>();
            int read = 0;
            for (SearchPlanQueue.ParkedHit hit : hits) {
                if (read >= 2 || queries.size() >= q - 1) {
                    break;
                }
                String host = com.aresstack.askai.research.runtime.sourcerating.SourceSample.hostOf(hit.getUrl());
                if (hosts.contains(host)) {
                    continue;
                }
                String query = PrimarySources.readQuery(hit.getTitle(), hit.getUrl(), node.getBaseQuery());
                if (!query.isEmpty() && SearchHygiene.check(query, earlier, bl).isAdmitted()) {
                    queries.add(query);
                    earlier.add(query);
                    hosts.add(host);
                    read++;
                }
            }
            // b) the page workers' held suggestions that name a primary source, oldest first
            List<SearchPlanEntry> held = new ArrayList<SearchPlanEntry>();
            for (SearchPlanEntry entry : entries) {
                if (node.getId().equals(entry.getNodeId()) && SearchPlanProgress.waits(entry, cycle, ran)
                        && PrimarySources.namesPrimary(entry.getQuery())) {
                    held.add(entry);
                }
            }
            Collections.sort(held, new java.util.Comparator<SearchPlanEntry>() {
                public int compare(SearchPlanEntry a, SearchPlanEntry b) {
                    return Long.compare(a.getCreatedAtMillis(), b.getCreatedAtMillis());
                }
            });
            Set<String> seen = new HashSet<String>();
            List<String> notTaken = new ArrayList<String>();
            int taken = 0;
            for (SearchPlanEntry entry : held) {
                if (!seen.add(SearchPlanProgress.key(entry.getQuery()))) {
                    continue;
                }
                if (taken < 2 && queries.size() < q - 1
                        && SearchHygiene.check(entry.getQuery(), earlier, bl).isAdmitted()) {
                    queries.add(entry.getQuery());
                    earlier.add(entry.getQuery());
                    taken++;
                } else if (notTaken.size() < 3) {
                    notTaken.add(entry.getQuery());
                }
            }
            first.put(node.getId(), queries);
            named.put(node.getId(), notTaken);
            room.put(node.getId(), Math.max(1, Math.min(perNodeMax, q - queries.size())));
        }
        return new PrimaryPlan(first, named, room, false);
    }

    /**
     * Per due theme the evidence line the planner reads ({@link PrimarySources#missingLine}): the sources read for it
     * (its own, or as many as the last check assigns it), its domains and the suggestions naming a primary source that
     * got no search of their own.
     */
    static Map<String, String> missingLines(PrimaryPlan plan, Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                            EvidenceGaps.Gaps gaps) {
        Map<String, String> lines = new LinkedHashMap<String, String>();
        EvidenceGaps.Gaps g = gaps == null ? EvidenceGaps.Gaps.NONE : gaps;
        for (String nodeId : plan.getAimed()) {
            SearchPlanCoverage.NodeCoverage nc = coverage.get(nodeId);
            int read = Math.max(nc == null ? 0 : nc.getSources().size(), g.getSources(nodeId));
            lines.put(nodeId, PrimarySources.missingLine(read, nc == null ? Collections.<String>emptySet()
                    : nc.getDomains(), plan.named(nodeId)));
        }
        return lines;
    }

    /**
     * The planner request of the next cycle, or {@code null} when every active node is covered.
     *
     * @param coverage the coverage of the current cycle ({@link SearchPlanCoverage#of})
     */
    public static ConceptQueryPlan.Request nextCycleRequest(SearchPlanRecord record,
                                                            Collection<SearchPlanEntry> entries,
                                                            Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                                            SearchPlanCoverage.Caps caps) {
        return nextCycleRequest(record, entries, coverage, caps, EvidenceGaps.Gaps.NONE);
    }

    /**
     * The planner request of the next cycle with the gaps of the evidence analysis: a node the analysis finds
     * thin, redundant or missing is planned again even when its source count covers it (many pages saying the same
     * are no coverage), and carries the findings; a covered node ({@link SearchPlanCoverage#covered}) is not
     * deepened; the new topics inside the Weidezaun ride along. A gap node also counts as uncovered in the plan's
     * outcome.
     */
    public static ConceptQueryPlan.Request nextCycleRequest(SearchPlanRecord record,
                                                            Collection<SearchPlanEntry> entries,
                                                            Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                                            SearchPlanCoverage.Caps caps, EvidenceGaps.Gaps gaps) {
        return nextCycleRequest(record, entries, coverage, caps, gaps, Collections.<String, String>emptyMap(), false);
    }

    /**
     * Like {@link #nextCycleRequest(SearchPlanRecord, Collection, Map, SearchPlanCoverage.Caps, EvidenceGaps.Gaps)},
     * and every theme in {@code extra} is planned too, with its line after its findings: a theme due for its further
     * cycle for a primary source ({@link PrimarySources#missingLine}).
     *
     * @param onlyExtra the themes of {@code extra} alone: the plan would end for the others (a stall, the bound on
     *                  deepening), but a due theme still gets its one further cycle
     */
    public static ConceptQueryPlan.Request nextCycleRequest(SearchPlanRecord record,
                                                            Collection<SearchPlanEntry> entries,
                                                            Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                                            SearchPlanCoverage.Caps caps, EvidenceGaps.Gaps gaps,
                                                            Map<String, String> extra, boolean onlyExtra) {
        EvidenceGaps.Gaps g = gaps == null ? EvidenceGaps.Gaps.NONE : gaps;
        Map<String, String> lines = extra == null ? Collections.<String, String>emptyMap() : extra;
        List<ConceptQueryPlan.Node> uncovered = new ArrayList<ConceptQueryPlan.Node>();
        for (SearchPlanRecord.Node node : record.getNodes()) {
            if (!node.isActive()) {
                continue;
            }
            SearchPlanCoverage.NodeCoverage nc = coverage.get(node.getId());
            List<String> evidence = g.getEvidenceByNode().get(node.getId());
            String line = lines.get(node.getId());
            if (line != null) {
                List<String> withLine = new ArrayList<String>(evidence == null
                        ? Collections.<String>emptyList() : evidence);
                withLine.add(line);
                evidence = withLine;
            } else if (onlyExtra || SearchPlanCoverage.coveredAtBoundary(nc, g)) {
                continue; // it has its sources and the cycle check found nothing: not deepened for now
            }
            uncovered.add(planNode(node, nc, entries, caps, evidence, record.getCycle()));
        }
        if (uncovered.isEmpty()) {
            return null;
        }
        LinkedHashSet<String> run = new LinkedHashSet<String>();
        for (SearchPlanEntry entry : entries) {
            // a page worker's search held for this cycle never ran: the planner may take it up (its worker note)
            if (entry.getStatus() != SearchPlanEntry.Status.PENDING && !entry.getQuery().isEmpty()
                    && !SearchPlanProgress.neverRanSuggestion(entry)) {
                run.add(entry.getQuery());
            }
        }
        int perNode = Math.max(1, Math.min(MAX_QUERIES_PER_NODE_AND_CYCLE, caps.getQueriesPerNode()));
        return new ConceptQueryPlan.Request(record.getLanguage(), "", uncovered, new ArrayList<String>(run),
                java.util.Collections.<String>emptyList(), perNode, record.getCycle() + 1)
                .withNewTopics(onlyExtra ? Collections.<String>emptyList() : g.getNewTopics());
    }

    private static ConceptQueryPlan.Node planNode(SearchPlanRecord.Node node, SearchPlanCoverage.NodeCoverage nc,
                                                  Collection<SearchPlanEntry> entries, SearchPlanCoverage.Caps caps,
                                                  List<String> evidence, int cycle) {
        ConceptQueryPlan.Node concept = node.node();
        int perNode = Math.max(1, caps.getQueriesPerNode());
        List<String> notes = teamNotes(entries, node.getId(), 2 * perNode);
        notes.addAll(heldNotes(entries, node.getId(), 3 * perNode, cycle));
        return new ConceptQueryPlan.Node(concept.getId(), concept.getLabel(), concept.getPath(),
                concept.getParentId(), concept.getBaseQuery(),
                nc == null ? null : new ArrayList<String>(nc.getDomains()), notes, evidence);
    }

    /**
     * The searches the page workers suggested for the node that wait for this cycle ({@link SearchPlanQueue#WORKER_HELD}),
     * oldest first, one note each, at most {@code max}; a last note counts the ones left out. Read from the held
     * entries themselves, so none is lost to the team notes' bound or to a search held only when its turn came.
     */
    static List<String> heldNotes(Collection<SearchPlanEntry> entries, String nodeId, int max, int cycle) {
        Set<String> ran = SearchPlanProgress.ranQueries(entries);
        List<SearchPlanEntry> held = new ArrayList<SearchPlanEntry>();
        for (SearchPlanEntry entry : entries) {
            if (nodeId.equals(entry.getNodeId()) && SearchPlanProgress.waits(entry, cycle, ran)) {
                held.add(entry);
            }
        }
        java.util.Collections.sort(held, new java.util.Comparator<SearchPlanEntry>() {
            public int compare(SearchPlanEntry a, SearchPlanEntry b) {
                return Long.compare(a.getCreatedAtMillis(), b.getCreatedAtMillis());
            }
        });
        List<String> notes = new ArrayList<String>();
        for (SearchPlanEntry entry : held) {
            if (notes.size() >= max) {
                int left = held.size() - max;
                notes.add(left + (left == 1 ? " more search the page workers suggested also waits"
                        : " more searches the page workers suggested also wait") + " for this cycle");
                break;
            }
            notes.add("search \"" + entry.getQuery() + "\" held for the next research cycle: "
                    + SearchPlanProgress.heldWhy(entry));
        }
        return notes;
    }

    /**
     * Plan T4: the newest {@code max} page worker reports of the node's queries, oldest first. Bounded by the plan's
     * own queries-per-node setting, so a node's planner prompt stays the same size however many cycles ran.
     */
    static List<String> teamNotes(Collection<SearchPlanEntry> entries, String nodeId, int max) {
        // the held searches come from their own entries (heldNotes): their outcome notes would only repeat them
        List<SearchPlanEntry> ofNode = new ArrayList<SearchPlanEntry>();
        for (SearchPlanEntry entry : entries) {
            if (nodeId.equals(entry.getNodeId()) && !entry.getTeamNotes().isEmpty()) {
                ofNode.add(entry);
            }
        }
        java.util.Collections.sort(ofNode, new java.util.Comparator<SearchPlanEntry>() {
            public int compare(SearchPlanEntry a, SearchPlanEntry b) {
                return Long.compare(a.getCreatedAtMillis(), b.getCreatedAtMillis());
            }
        });
        LinkedHashSet<String> notes = new LinkedHashSet<String>();
        for (SearchPlanEntry entry : ofNode) {
            for (String note : entry.getTeamNotes()) {
                if (!(note.startsWith("search \"") && note.contains("\" held for the next research cycle"))) {
                    notes.add(note);
                }
            }
        }
        List<String> all = new ArrayList<String>(notes);
        return all.size() <= max ? all : new ArrayList<String>(all.subList(all.size() - max, all.size()));
    }

    /**
     * The entries and record of the next cycle from the planner's answer: per requested node at most
     * {@code maxPerNode} new, distinct, usable queries (blacklist terms removed, never one that was searched or is
     * planned), tagged {@link SearchPlanEntry.Origin#CYCLE}. A query the search hygiene turns away stays on record
     * as a skipped entry with its reason ({@link Result#getRejected}) and takes no place of the node's budget. A
     * node the planner left without a usable query gets none; an answer without any usable query yields a result
     * with no new entry, and the record only lists the turned-away ones.
     */
    public static Result apply(SearchPlanRecord record, Collection<SearchPlanEntry> entries,
                               ConceptQueryPlan.Request request, ConceptQueryPlan.Result answer,
                               List<String> blacklist, SearchPlanMerger.IdSource ids, long nowMillis) {
        return apply(record, entries, request, answer, blacklist, ids, nowMillis, SourcePreference.NONE);
    }

    /**
     * Like {@link #apply(SearchPlanRecord, Collection, ConceptQueryPlan.Request, ConceptQueryPlan.Result, List,
     * SearchPlanMerger.IdSource, long)}, and every requested node also gets the mission's publisher queries of this
     * cycle ({@link SourcePreference#queriesFor}), next to the planner's budget: whatever the planner was told (gaps,
     * worker notes, new topics), the deepening goes to the preferred sources too. With a preference a cycle starts
     * even when the planner gave no answer.
     */
    public static Result apply(SearchPlanRecord record, Collection<SearchPlanEntry> entries,
                               ConceptQueryPlan.Request request, ConceptQueryPlan.Result answer,
                               List<String> blacklist, SearchPlanMerger.IdSource ids, long nowMillis,
                               SourcePreference preference) {
        return apply(record, entries, request, answer, blacklist, ids, nowMillis, preference, PrimaryPlan.NONE);
    }

    /**
     * Like {@link #apply(SearchPlanRecord, Collection, ConceptQueryPlan.Request, ConceptQueryPlan.Result, List,
     * SearchPlanMerger.IdSource, long, SourcePreference)}, with the further cycle of the themes without a read
     * primary source ({@link PrimaryPlan}): their first searches come before every variant, their variants are bounded
     * by {@link PrimaryPlan#variantRoom}, and every entry of such a theme carries the aim
     * {@link SearchPlanEntry#AIM_PRIMARY}. With first searches a cycle starts even when the planner gave no answer.
     */
    public static Result apply(SearchPlanRecord record, Collection<SearchPlanEntry> entries,
                               ConceptQueryPlan.Request request, ConceptQueryPlan.Result answer,
                               List<String> blacklist, SearchPlanMerger.IdSource ids, long nowMillis,
                               SourcePreference preference, PrimaryPlan primary) {
        List<SearchPlanEntry> added = new ArrayList<SearchPlanEntry>();
        SourcePreference prefer = preference == null ? SourcePreference.NONE : preference;
        PrimaryPlan aims = primary == null ? PrimaryPlan.NONE : primary;
        boolean anyFirst = false;
        for (String nodeId : aims.getAimed()) {
            anyFirst |= !aims.first(nodeId).isEmpty();
        }
        if (answer == null && prefer.getTargets().isEmpty() && !anyFirst) {
            return new Result(record, added);
        }
        List<String> requestedOrder = new ArrayList<String>();
        for (ConceptQueryPlan.Node node : request.getNodes()) {
            requestedOrder.add(node.getId());
        }
        // the hygiene's repeats: a query searched or still planned, and one this cycle already added
        List<String> earlier = SearchPlanQueue.searchedOrPlanned(entries);
        List<SearchPlanEntry> rejected = new ArrayList<SearchPlanEntry>();
        List<String> inOrder = new ArrayList<String>();
        Set<String> requested = new HashSet<String>();
        for (ConceptQueryPlan.Node node : request.getNodes()) {
            requested.add(node.getId());
        }
        int perNode = Math.max(1, request.getMaxVariantsPerNode());
        // a due theme's first searches: its parked hits with a primary address, its held suggestions naming one
        for (String nodeId : requestedOrder) {
            SearchPlanRecord.Node node = record.node(nodeId);
            if (node == null || !node.isActive()) {
                continue;
            }
            for (String query : aims.first(nodeId)) {
                SearchPlanEntry entry = checked(record, node, query, blacklist, earlier, ids, nowMillis,
                        aimOf(aims, nodeId));
                if (entry == null) {
                    continue;
                }
                inOrder.add(entry.getId());
                if (entry.getStatus() == SearchPlanEntry.Status.SKIPPED) {
                    rejected.add(entry);
                } else {
                    added.add(entry);
                    earlier.add(entry.getQuery());
                }
            }
        }
        List<ConceptQueryPlan.NodePlan> plans = answer == null
                ? java.util.Collections.<ConceptQueryPlan.NodePlan>emptyList() : answer.getNodes();
        for (ConceptQueryPlan.NodePlan plan : plans) {
            if (!requested.contains(plan.getNodeId())) {
                continue; // never a node the cycle did not ask for
            }
            SearchPlanRecord.Node node = record.node(plan.getNodeId());
            if (node == null || !node.isActive()) {
                continue;
            }
            int count = 0;
            int room = aims.variantRoom(node.getId());
            int limit = room < 0 ? perNode : Math.min(perNode, room);
            for (String variant : plan.getVariants()) {
                if (count >= limit) {
                    break;
                }
                SearchPlanEntry entry = checked(record, node, variant, blacklist, earlier, ids, nowMillis,
                        aimOf(aims, node.getId()));
                if (entry == null) {
                    continue;
                }
                inOrder.add(entry.getId());
                if (entry.getStatus() == SearchPlanEntry.Status.SKIPPED) {
                    rejected.add(entry);
                    continue;
                }
                added.add(entry);
                earlier.add(entry.getQuery());
                count++;
            }
        }
        // The mission's publishers for every node of the cycle, also one the planner left without a query: a
        // different publisher is a new angle, and it lets a cycle start when the planner is unavailable.
        for (int i = 0; i < requestedOrder.size(); i++) {
            SearchPlanRecord.Node node = record.node(requestedOrder.get(i));
            if (node == null || !node.isActive()) {
                continue;
            }
            for (String query : prefer.queriesFor(node.getBaseQuery(), i, request.getCycle())) {
                SearchPlanEntry entry = checked(record, node, query, blacklist, earlier, ids, nowMillis,
                        aimOf(aims, node.getId()));
                if (entry == null) {
                    continue;
                }
                inOrder.add(entry.getId());
                if (entry.getStatus() == SearchPlanEntry.Status.SKIPPED) {
                    rejected.add(entry);
                } else {
                    added.add(entry);
                    earlier.add(entry.getQuery());
                }
            }
        }
        if (added.isEmpty()) {
            if (rejected.isEmpty()) {
                return new Result(record, added);
            }
            List<String> order = new ArrayList<String>(record.getOrder());
            order.addAll(inOrder);
            return new Result(record.withOrder(order, record.getPriority()), added, rejected);
        }
        return new Result(record.nextCycle(inOrder), added, rejected);
    }

    /**
     * One proposed query of the node as a new CYCLE entry: pending when the search hygiene lets it through,
     * otherwise skipped with the hygiene's reason. {@code null} for a blank proposal (nothing was proposed). The
     * blacklist terms are taken out of the query first, as out of every plan query; a proposal of blacklist terms
     * only keeps its own text and says so.
     */
    /** The aim of an entry of the node: {@link SearchPlanEntry#AIM_PRIMARY} for a due theme, else none. */
    private static String aimOf(PrimaryPlan aims, String nodeId) {
        return aims.getAimed().contains(nodeId) ? SearchPlanEntry.AIM_PRIMARY : "";
    }

    private static SearchPlanEntry checked(SearchPlanRecord record, SearchPlanRecord.Node node, String proposal,
                                           List<String> blacklist, List<String> earlier,
                                           SearchPlanMerger.IdSource ids, long nowMillis, String aim) {
        if (proposal == null || proposal.trim().isEmpty()) {
            return null;
        }
        String cleaned = ConceptPlanNodes.removeTerms(proposal, blacklist);
        SearchHygiene.Verdict verdict = SearchHygiene.check(cleaned, earlier, TypedBlacklist.empty());
        String query = cleaned;
        String reason = verdict.text();
        if (verdict.getReason() == SearchHygiene.Reason.NO_WORDS) {
            query = proposal.replaceAll("\\s+", " ").trim();
            if (SearchHygiene.check(query, null, null).getReason() != SearchHygiene.Reason.NO_WORDS) {
                reason = SearchHygiene.NO_WORD_BESIDES_BLACKLIST;
            }
        }
        SearchPlanEntry entry = SearchPlanEntry.submit(ids.next(), record.getPhase(), node.getId(), node.getLabel(),
                query, SearchPlanEntry.Origin.CYCLE, nowMillis, aim);
        return verdict.isAdmitted() ? entry : entry.skipped(SearchPlanQueue.GATE_REJECTED + reason, nowMillis);
    }
}
