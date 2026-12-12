package com.aresstack.askai.research.plan;

import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Coverage and caps of the search plan (plan PR 14, D5). A node is <em>covered</em> once it has
 * {@link Caps#getSourcesPerNode()} accepted sources from at least {@link #MIN_DOMAINS} domains <em>and</em> none of
 * its planned queries is still pending: the planner's variants are the angles of the node (measurement, safety,
 * law, …), and a node whose base query alone met the source minimum is not researched — the live run of
 * 2026-11-09 declared all five nodes covered after six of nineteen queries that way. A node whose query budget is
 * spent, or that has no pending entry left, without the minimum is <em>exhausted</em>: no further automatic query
 * runs for it in this cycle, and it stays uncovered until a later cycle covers it. Any other node is <em>open</em>.
 * <p>
 * These states steer the dispatch within a cycle. Whether a node counts as covered for the plan's outcome, the gate,
 * the next cycle's planner and the plan's end is one rule, {@link #covered}: the last cycle check finds its evidence
 * enough, whatever search found the sources of that evidence, or, without a finding of that check, its own searches
 * brought its sources.
 */
public final class SearchPlanCoverage {

    /** The distinct domains a covered node needs. */
    public static final int MIN_DOMAINS = 2;

    /** The caps per query, node, research cycle and phase. */
    public static final class Caps {
        private final int sourcesPerNode;
        private final int queriesPerNode;
        private final int phaseSources;
        private final int cycles;
        private final int preferenceQueries;
        private final int idleCycles;
        private final int deepeningCycles;
        private final boolean primarySource;

        /** One research cycle: the plan ends when its queries ran. */
        public Caps(int sourcesPerNode, int queriesPerNode, int phaseSources) {
            this(sourcesPerNode, queriesPerNode, phaseSources, 1);
        }

        /**
         * @param queriesPerNode the query budget of a node PER research cycle
         * @param phaseSources   the accepted sources a phase may collect through the plan; 0 = automatic, what the
         *                       node budgets allow ({@link #phaseSourcesFor})
         * @param cycles         the safety cap of research cycles: after each cycle the still uncovered nodes are
         *                       planned again from another angle until they are covered or no admissible new query
         *                       is left; the cap only stops a plan that would run away. 0 = no cap
         */
        public Caps(int sourcesPerNode, int queriesPerNode, int phaseSources, int cycles) {
            this(sourcesPerNode, queriesPerNode, phaseSources, cycles, 0, 0, -1, false);
        }

        private Caps(int sourcesPerNode, int queriesPerNode, int phaseSources, int cycles, int preferenceQueries,
                     int idleCycles, int deepeningCycles, boolean primarySource) {
            this.primarySource = primarySource;
            this.deepeningCycles = Math.max(-1, deepeningCycles);
            this.preferenceQueries = Math.max(0, preferenceQueries);
            this.idleCycles = Math.max(0, idleCycles);
            this.sourcesPerNode = Math.max(1, sourcesPerNode);
            this.queriesPerNode = Math.max(1, queriesPerNode);
            this.phaseSources = Math.max(0, phaseSources);
            this.cycles = Math.max(0, cycles);
        }

        /** The safety cap of research cycles; 0 = no cap (the plan ends on coverage, exhaustion or a stall). */
        public int getCycles() {
            return cycles;
        }

        /** Whether the plan may start research cycle {@code cycle} under the safety cap. */
        public boolean allowsCycle(int cycle) {
            return cycles == 0 || cycle <= cycles;
        }

        /**
         * The stall criterion: the plan ends once this many research cycles in a row added no new accepted source;
         * 0 = off.
         */
        public int getIdleCycles() {
            return idleCycles;
        }

        public Caps withIdleCycles(int idle) {
            return new Caps(sourcesPerNode, queriesPerNode, phaseSources, cycles, preferenceQueries, idle,
                    deepeningCycles, primarySource);
        }

        /**
         * The bound on deepening: once every active node has its sources at a cycle boundary, a node the cycle check
         * still finds thin gets at most this many further research cycles before the plan ends; 0 = none, the plan
         * ends at the first boundary at which every node has its sources; {@code -1} = no bound (caps built without
         * the setting).
         */
        public int getDeepeningCycles() {
            return deepeningCycles;
        }

        /** The same caps with the bound on deepening ({@link #getDeepeningCycles()}); a negative value = no bound. */
        public Caps withDeepeningCycles(int deepening) {
            return new Caps(sourcesPerNode, queriesPerNode, phaseSources, cycles, preferenceQueries, idleCycles,
                    deepening, primarySource);
        }

        /**
         * Whether a node counts as covered only once one of its read sources has a primary address
         * ({@link PrimarySources#isPrimaryAddress}): a node that has its sources but none of them from a primary
         * publisher gets one further research cycle that searches for one. Caps built directly have it off; the
         * product turns it on by its setting.
         */
        public boolean needsPrimarySource() {
            return primarySource;
        }

        /** The same caps with the primary source rule on or off ({@link #needsPrimarySource()}). */
        public Caps withPrimarySource(boolean on) {
            return new Caps(sourcesPerNode, queriesPerNode, phaseSources, cycles, preferenceQueries, idleCycles,
                    deepeningCycles, on);
        }

        /** The query budget of a node up to and including the given cycle. */
        public int queriesUpTo(int cycle) {
            return (queriesPerNode + preferenceQueries) * Math.max(1, cycle);
        }

        /**
         * The searches of a node up to and including the given cycle beside which a page worker's suggestion may
         * still run: "Queries per node" a cycle, without the mission's publisher queries, which are kept for those
         * ({@link #withPreferenceQueries}). A cycle of five nodes thus runs at most 20 searches with the defaults.
         */
        public int workerQueriesUpTo(int cycle) {
            return queriesPerNode * Math.max(1, cycle);
        }

        /**
         * The same caps with the mission's publisher queries per node and cycle ({@link SourcePreference}) on top of
         * the planner's budget, so a preferred-source query is never skipped as over budget.
         */
        public Caps withPreferenceQueries(int perNodeAndCycle) {
            return new Caps(sourcesPerNode, queriesPerNode, phaseSources, cycles, perNodeAndCycle, idleCycles,
                    deepeningCycles, primarySource);
        }

        /** The mission's publisher queries per node and cycle on top of {@link #getQueriesPerNode()}. */
        public int getPreferenceQueries() {
            return preferenceQueries;
        }

        public int getSourcesPerNode() {
            return sourcesPerNode;
        }

        public int getQueriesPerNode() {
            return queriesPerNode;
        }

        /** The configured "Sources for the Sources phase"; 0 = automatic ({@link #phaseSourcesFor}). */
        public int getPhaseSources() {
            return phaseSources;
        }

        /**
         * The source limit of a phase of this plan: the configured number, or with 0 (automatic) what the node
         * budgets allow, every active node of the record with "Sources per node" for each of its queries in every
         * research cycle ({@link #queriesUpTo}). A fixed number below that ends the first cycle before the gaps get
         * theirs: live run 4 (2026-11-12) spent 60 sources on four of five nodes in cycle 1, the fifth stayed
         * uncovered and no second cycle could research it.
         */
        public int phaseSourcesFor(SearchPlanRecord record) {
            if (phaseSources > 0) {
                return phaseSources;
            }
            if (cycles == 0) {
                return Integer.MAX_VALUE; // no cycle cap, no derived source cap: coverage and exhaustion end the plan
            }
            int nodes = 0;
            if (record != null) {
                for (SearchPlanRecord.Node node : record.getNodes()) {
                    if (node.isActive()) {
                        nodes++;
                    }
                }
            }
            long budget = (long) Math.max(1, nodes) * sourcesPerNode * queriesUpTo(cycles);
            return (int) Math.min(Integer.MAX_VALUE, budget);
        }
    }

    /** The coverage state of a node. */
    public enum State { COVERED, EXHAUSTED, OPEN }

    /** Resolves the domain of an accepted source ("" when unknown). */
    public interface Domains {
        String of(String sourceId);
    }

    /** What one node has so far. */
    public static final class NodeCoverage {
        private final String nodeId;
        private final State state;
        private final Set<String> sources;
        private final Set<String> domains;
        private final int queriesRun;
        private final boolean hasItsSources;
        private final boolean waiting;
        /** The sources a node needs ({@link Caps#getSourcesPerNode()}); {@code MAX_VALUE} when unknown. */
        private final int sourcesNeeded;
        /** Its own read sources whose address is primary ({@link PrimarySources#isPrimaryAddress}). */
        private final Set<String> primarySources;

        NodeCoverage(String nodeId, State state, Set<String> sources, Set<String> domains, int queriesRun) {
            this(nodeId, state, sources, domains, queriesRun, state == State.COVERED);
        }

        NodeCoverage(String nodeId, State state, Set<String> sources, Set<String> domains, int queriesRun,
                     boolean hasItsSources) {
            // a node with its sources that is not COVERED still waits for a search; otherwise only OPEN tells
            this(nodeId, state, sources, domains, queriesRun, hasItsSources,
                    hasItsSources ? state != State.COVERED : state == State.OPEN);
        }

        NodeCoverage(String nodeId, State state, Set<String> sources, Set<String> domains, int queriesRun,
                     boolean hasItsSources, boolean waiting) {
            this(nodeId, state, sources, domains, queriesRun, hasItsSources, waiting, Integer.MAX_VALUE);
        }

        NodeCoverage(String nodeId, State state, Set<String> sources, Set<String> domains, int queriesRun,
                     boolean hasItsSources, boolean waiting, int sourcesNeeded) {
            this(nodeId, state, sources, domains, queriesRun, hasItsSources, waiting, sourcesNeeded,
                    Collections.<String>emptySet());
        }

        NodeCoverage(String nodeId, State state, Set<String> sources, Set<String> domains, int queriesRun,
                     boolean hasItsSources, boolean waiting, int sourcesNeeded, Set<String> primarySources) {
            this.primarySources = Collections.unmodifiableSet(new LinkedHashSet<String>(
                    primarySources == null ? Collections.<String>emptySet() : primarySources));
            this.sourcesNeeded = sourcesNeeded;
            this.waiting = waiting;
            this.nodeId = nodeId;
            this.state = state;
            this.sources = Collections.unmodifiableSet(sources);
            this.domains = Collections.unmodifiableSet(domains);
            this.queriesRun = queriesRun;
            this.hasItsSources = hasItsSources;
        }

        /**
         * Whether the node has the sources of a covered node ({@link Caps#getSourcesPerNode()} from at least
         * {@link #MIN_DOMAINS} domains), whatever of it is still pending or running: {@link State#COVERED} also
         * waits for those, so a node with a planned search is never covered.
         */
        public boolean hasItsSources() {
            return hasItsSources;
        }

        /** Whether a search of the node is still pending or running. */
        public boolean hasSearchesWaiting() {
            return waiting;
        }

        public String getNodeId() {
            return nodeId;
        }

        public State getState() {
            return state;
        }

        public Set<String> getSources() {
            return sources;
        }

        public Set<String> getDomains() {
            return domains;
        }

        public int getQueriesRun() {
            return queriesRun;
        }

        /** The node's own read sources whose address is primary ({@link PrimarySources#isPrimaryAddress}). */
        public Set<String> getPrimarySources() {
            return primarySources;
        }

        /** Whether one of the node's own read sources has a primary address. */
        public boolean hasPrimarySource() {
            return !primarySources.isEmpty();
        }
    }

    private SearchPlanCoverage() {
    }

    /**
     * The one rule for "covered": a node is covered when the last cycle check (the gap review's verdict) finds its
     * evidence enough ({@link #coveredByCheck}), whatever search found the sources the analysis assigns to it, or when
     * it has its sources ({@link NodeCoverage#hasItsSources}) and that check has no finding for it. The plan's
     * outcome, the gate, the planner of the next cycle and the plan's end all ask this. Searches without a node (the
     * follow-up research of a book run, a gate comment) cover a node only through the check: the live run of 11 Dec
     * (session f588c09c) cited 18 to 35 sources per chapter while the gate called four themes without sources.
     *
     * @param verdict the gaps of the last cycle boundary; {@code null} = no check yet
     */
    public static boolean covered(NodeCoverage nc, EvidenceGaps.Gaps verdict) {
        return nc != null && (coveredByCheck(nc, verdict) || nc.hasItsSources()
                && (verdict == null || !verdict.getEvidenceByNode().containsKey(nc.getNodeId())));
    }

    /**
     * Whether the last cycle check found the node's evidence enough (the analysis calls it OK and it meets the plan's
     * own bar): the analysis assigns passages to a node by what they say, not by the search that found their source.
     */
    public static boolean coveredByCheck(NodeCoverage nc, EvidenceGaps.Gaps verdict) {
        return nc != null && verdict != null && verdict.getCoveredNodes().contains(nc.getNodeId());
    }

    /**
     * Whether the node has its sources: its own searches brought them ({@link NodeCoverage#hasItsSources}), or the last
     * cycle check found its evidence enough ({@link #coveredByCheck}), or that check assigns passages of enough sources
     * from {@link #MIN_DOMAINS} domains to it, whatever search found them.
     */
    public static boolean hasItsSources(NodeCoverage nc, EvidenceGaps.Gaps verdict) {
        if (nc == null) {
            return false;
        }
        if (nc.hasItsSources() || coveredByCheck(nc, verdict)) {
            return true;
        }
        return verdict != null && verdict.getSources(nc.getNodeId()) >= nc.sourcesNeeded
                && verdict.getDomains(nc.getNodeId()) >= MIN_DOMAINS;
    }

    /**
     * Whether a cycle check of the evidence stands behind the verdict: an analysis of the material, not the source
     * counts alone ({@link EvidenceGaps#SOURCE_COUNTS}) and not {@link EvidenceGaps.Gaps#NONE}.
     */
    public static boolean checked(EvidenceGaps.Gaps verdict) {
        return verdict != null && !verdict.getAnalysisId().isEmpty()
                && !EvidenceGaps.SOURCE_COUNTS.equals(verdict.getAnalysisId());
    }

    /**
     * {@link #covered} at a cycle boundary, where a node with a search still pending or running is not done yet. The
     * cycle's own entries have all run by then, so this differs only for a search of the node added while the gap
     * review waited (the user's own, e.g. through the Sources assistant) or one whose record write was lost: such a
     * node is planned again, as {@link State#COVERED} always had it.
     */
    static boolean coveredAtBoundary(NodeCoverage nc, EvidenceGaps.Gaps verdict) {
        return covered(nc, verdict) && !nc.hasSearchesWaiting();
    }

    /**
     * Whether a read source of the node has a primary address: one of its own ({@link NodeCoverage#hasPrimarySource})
     * or one whose passages the last cycle check assigns to it ({@link EvidenceGaps.Gaps#getPrimarySources}); a check
     * that does not know (an old record, the source counts alone) leaves it to the node's own.
     */
    public static boolean hasReadPrimarySource(NodeCoverage nc, EvidenceGaps.Gaps verdict) {
        return nc != null && (nc.hasPrimarySource()
                || verdict != null && verdict.getPrimarySources(nc.getNodeId()) > 0);
    }

    /**
     * Whether the node counts as covered for the plan's end, its outcome, the gate and the next cycle: {@link #covered}
     * and, with the primary source rule on ({@link Caps#needsPrimarySource()}), a read primary source
     * ({@link #hasReadPrimarySource}). {@link #covered} itself stays the rule for the evidence.
     */
    public static boolean coveredWithPrimary(NodeCoverage nc, EvidenceGaps.Gaps verdict, Caps caps) {
        return covered(nc, verdict) && (caps == null || !caps.needsPrimarySource() || hasReadPrimarySource(nc, verdict));
    }

    /** Whether the node's evidence is enough but, with the primary source rule on, no primary source of it was read. */
    public static boolean lacksOnlyPrimary(NodeCoverage nc, EvidenceGaps.Gaps verdict, Caps caps) {
        return covered(nc, verdict) && caps != null && caps.needsPrimarySource() && !hasReadPrimarySource(nc, verdict);
    }

    /** {@link #coveredWithPrimary} at a cycle boundary ({@link #coveredAtBoundary}). */
    static boolean coveredAtBoundaryWithPrimary(NodeCoverage nc, EvidenceGaps.Gaps verdict, Caps caps) {
        return coveredWithPrimary(nc, verdict, caps) && !nc.hasSearchesWaiting();
    }

    /** The coverage of every active node of the record, in concept order. */
    public static Map<String, NodeCoverage> of(SearchPlanRecord record, Collection<SearchPlanEntry> entries,
                                               Caps caps, Domains domains) {
        Map<String, NodeCoverage> out = new LinkedHashMap<String, NodeCoverage>();
        for (SearchPlanRecord.Node node : record.getNodes()) {
            if (!node.isActive()) {
                continue;
            }
            Set<String> sources = new LinkedHashSet<String>();
            Set<String> hosts = new HashSet<String>();
            Set<String> primary = new LinkedHashSet<String>();
            int run = 0;
            boolean pending = false;
            for (SearchPlanEntry entry : entries) {
                if (!node.getId().equals(entry.getNodeId())) {
                    continue;
                }
                SearchPlanEntry.Status status = entry.getStatus();
                if (status == SearchPlanEntry.Status.DONE || status == SearchPlanEntry.Status.FAILED
                        || status == SearchPlanEntry.Status.RUNNING) {
                    run++;
                }
                if (status == SearchPlanEntry.Status.PENDING || status == SearchPlanEntry.Status.RUNNING) {
                    pending = true;
                }
                for (String sourceId : entry.getAcceptedSourceIds()) {
                    if (sources.add(sourceId)) {
                        String domain = domains.of(sourceId);
                        if (domain != null && !domain.trim().isEmpty()) {
                            hosts.add(domain.trim().toLowerCase(java.util.Locale.ROOT));
                            if (PrimarySources.isPrimaryAddress(domain)) {
                                primary.add(sourceId);
                            }
                        }
                    }
                }
            }
            State state;
            boolean enough = sources.size() >= caps.getSourcesPerNode() && hosts.size() >= MIN_DOMAINS;
            if (enough && !pending) {
                state = State.COVERED;
            } else if (run >= caps.queriesUpTo(Math.max(1, caps.getCycles())) || !pending) {
                // exhausted for now: the queue plans another cycle for it while cycles are left
                state = State.EXHAUSTED;
            } else {
                state = State.OPEN;
            }
            out.put(node.getId(), new NodeCoverage(node.getId(), state, sources, hosts, run, enough, pending,
                    caps.getSourcesPerNode(), primary));
        }
        return out;
    }

    /** The accepted sources of every entry of the plan, counted once. */
    public static int phaseSources(Collection<SearchPlanEntry> entries) {
        Set<String> all = new HashSet<String>();
        for (SearchPlanEntry entry : entries) {
            all.addAll(entry.getAcceptedSourceIds());
        }
        return all.size();
    }

    /** The accepted sources of the entries of one phase (a Document gap search has its own budget, PR 29). */
    public static int phaseSources(Collection<SearchPlanEntry> entries, String phase) {
        Set<String> all = new HashSet<String>();
        for (SearchPlanEntry entry : entries) {
            if (phase == null || phase.equals(entry.getPhase())) {
                all.addAll(entry.getAcceptedSourceIds());
            }
        }
        return all.size();
    }
}
