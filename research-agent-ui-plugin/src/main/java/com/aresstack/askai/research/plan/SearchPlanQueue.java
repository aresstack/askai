package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.agentwire.ResearchAgentEventMapper;
import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.domain.scope.TypedBlacklist;
import com.aresstack.askai.research.transition.CorruptProjectFileException;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * The host-side search plan queue (plan PR 14, D5). It runs pending entries through the manual search port, with
 * its own correlation ids, so every planned query gets the readiness judge, the SERP language and the scope gate of
 * the manual search, and the search provider of the Search tab. It sets no agent-turn flag and posts no chat line
 * per query.
 * <ul>
 * <li>The research team (plan T5, {@link Team}): with the team on, up to {@link Team#workers()} entries run at the
 * same time, each in its own worker browser of the runtime; their searches still go one after another through the
 * one web search tool, only the page work runs side by side. With the team off exactly one entry runs at a
 * time.</li>
 * <li>A typed search or a research turn never overlaps the plan: the queue starts an entry only while no other
 * search or research turn runs ({@link Busy}), and a typed search or research-loop turn started while entries run
 * waits until they have ended ({@link #deferUntilEntryEnds}); no new entry starts while one waits.</li>
 * <li>"Stop search plan" ({@link #stop}) cancels the running queries, leaves them pending and stops the queue; "Run
 * search plan" ({@link #run}) continues. A phase change stops the queue through its registered job.</li>
 * <li>Priority entries run first, then the plan order. Every planned query of a node runs (the variants are the
 * node's angles; a node is covered only once they ran, {@link SearchPlanCoverage}); entries of nodes whose query
 * budget is spent are skipped; the phase cap stops the queue. Planned queries keep the recorded working language.</li>
 * <li>Research cycles (M2): when no pending entry is left and nodes are still uncovered, the queue asks the
 * {@link Replanner} for the queries of the next cycle ({@link SearchPlanCycles}) and runs them. The plan ends by
 * itself: every node covered, no admissible new query left (the planner's queries all repeat earlier searches or
 * fell at the search hygiene), a stall (cycles in a row without a new source), or a node still thin after the
 * bounded further cycles once every node has its sources ({@link Reason#STAYED_THIN}). The cycle and source
 * settings are safety caps only. The {@link Outcome} says why the plan ended — never "covered" for a stop.</li>
 * <li>Every query passes the search hygiene ({@link SearchHygiene}: its form, a repeat of an earlier search, the
 * blacklist the {@link QueryGate} names) before it runs: the seed plan, every later cycle, the page workers'
 * suggestions and the writer's gap searches. A rejected query stays on record as a skipped entry with its reason;
 * only the user's own searches pass unchecked ({@link #usersOwn}). How near a query lies to the mind map is logged
 * and never a reason to reject (component 4 of the component plan, 2026-11-21).</li>
 * </ul>
 */
public final class SearchPlanQueue {

    static final String NODE_COVERED = "The node is covered";
    static final String NODE_BUDGET = "The query budget of the node is spent";
    /** Why a search of a theme's further cycle for a primary source does not run: the theme has read one. */
    static final String PRIMARY_FOUND = "The theme has a read primary source now";
    /** The prefix of the skip reason of a query the search hygiene rejected. */
    public static final String GATE_REJECTED = "Rejected: ";
    /** The note of an entry the user dropped from the checklist. */
    public static final String DROPPED_BY_THE_USER = "Dropped by the user";
    /** The note of an entry whose query the user edited (a user entry took its place). */
    public static final String EDITED_BY_THE_USER = "Edited by the user";
    /** The reason a worker's search was dropped for asking what the plan already searches in other words. */
    static final String ASKS_THE_SAME = "asks the same as the search ";
    /** The same for a search that asks what a search held for the next research cycle asks. */
    static final String ASKS_THE_SAME_HELD = "asks the same as the held search ";
    /**
     * The prefix of the reason a worker's search did not run in this research cycle: its node's query budget of the
     * cycle is spent (or planned), or the node is covered. It stays on record, and the planner of the next cycle
     * reads it among the page workers' reports of the node ({@link SearchPlanCycles#teamNotes}).
     */
    static final String WORKER_HELD = "Held for research cycle ";
    /**
     * The id prefix of a writer's gap search ({@code GapResearch}); a re-run keeps the gap's id in front
     * ({@link #againId}).
     */
    public static final String WRITER_GAP_PREFIX = "gap-";
    /**
     * The id prefix of a search of the book run's follow-up research ({@code /research-book-gaps}): a model or the
     * key words of an open question wrote it, so it is checked like every query that is not the user's own.
     */
    public static final String BOOK_GAP_PREFIX = "nachrecherche-";
    /** Why a page worker's query is dropped during a bounded run ({@link #runOnly}). */
    static final String BOUNDED_RUN = "The follow-up research runs only its planned searches";
    static final String STOPPED = "Stopped by the user";
    static final String KEYWORD_FALLBACK = "Ranked by keywords, reranker unavailable";
    static final String NO_TEAM_BROWSER = "No worker browser for the research team: runs in the chat browser";
    static final String WAITS_FOR_TAB = "Every tab of the research team was taken: runs when a search ends";
    /** The sub-kind of a page worker's message to the orchestrator (plan T4). */
    static final String TEAM_NOTE = "team_note";
    /** The event kind of a page worker's note to the orchestrator. */
    public static final String TEAM_NOTE_KIND = TEAM_NOTE;
    /** The runtime's failure reason when the chat has no worker browser for the research team. */
    static final String NO_WORKER_BROWSER = "NO_WORKER_BROWSER";
    /**
     * The runtime's failure reason when a team query got no tab of the team's page browser within the worker
     * browsers' wait setting: the running searches hold them all. No failing engine: the query waits for a search
     * to end and keeps the team.
     */
    static final String TEAM_TABS_BUSY = "TEAM_TABS_BUSY";

    /** The ranking a planned query asks for until the retrieval benchmark of PR 04 fixes another one. */
    public static final String PLANNED_RANKING = "reranker";

    /** The manual search port as the queue sees it. */
    public interface SearchPort {
        /** Start a search; @return its request id. */
        String search(String query, String language, String ranking, int visitLimit, int sourceCap);

        /**
         * Start a planned query of the research team (plan T5): the search goes through the one web search tool as
         * always, its pages are read by a page worker in its own worker browser. {@code nodeLabel} is the concept
         * node the query belongs to (the page worker's brief). A port without a team runs it like any search.
         *
         * @return its request id
         */
        default String searchAsTeam(String query, String language, String ranking, int visitLimit, int sourceCap,
                                    String nodeLabel) {
            return search(query, language, ranking, visitLimit, sourceCap);
        }

        /** Cancel the running search. */
        void cancel();
    }

    /** The accepted sources of a search request. */
    public interface Sources extends SearchPlanCoverage.Domains {
        List<String> acceptedBy(String requestId);

        /**
         * The search hits of the workspace that were parked and never read (their page text is not stored), each with
         * the search that parked it; empty when unknown. A theme without a read primary source reads its parked hits
         * with a primary address first ({@link SearchPlanCycles.PrimaryPlan}).
         */
        default List<ParkedHit> parked() {
            return Collections.emptyList();
        }
    }

    /** A search hit that was parked and never read, with the search that parked it. Immutable. */
    public static final class ParkedHit {
        private final String sourceId;
        private final String url;
        private final String title;
        private final String planEntryId;
        private final String searchRequestId;
        private final double rerankScore;

        public ParkedHit(String sourceId, String url, String title, String planEntryId, String searchRequestId,
                         double rerankScore) {
            this.sourceId = sourceId == null ? "" : sourceId;
            this.url = url == null ? "" : url;
            this.title = title == null ? "" : title;
            this.planEntryId = planEntryId == null ? "" : planEntryId;
            this.searchRequestId = searchRequestId == null ? "" : searchRequestId;
            this.rerankScore = rerankScore;
        }

        public String getSourceId() {
            return sourceId;
        }

        public String getUrl() {
            return url;
        }

        public String getTitle() {
            return title;
        }

        /** The plan entry whose search parked it ({@code ""} = a search outside the plan). */
        public String getPlanEntryId() {
            return planEntryId;
        }

        /** The search request that parked it ({@code ""} = unknown). */
        public String getSearchRequestId() {
            return searchRequestId;
        }

        /** The reranker's score of the hit; {@code NaN} when unknown. */
        public double getRerankScore() {
            return rerankScore;
        }
    }

    /**
     * The research team of the Sources phase (plan T5): how many planned queries may run at the same time, each in
     * its own worker browser. {@code 0} switches the team off: one entry at a time in the chat browser, as before.
     * Read at every dispatch, so a settings change applies to the next entry.
     */
    public interface Team {
        int workers();

        /** The next search starts when fewer pages than this are still open (setting; default the worker count). */
        default int nextSearchBelow() {
            return workers();
        }

        /** No team: one entry at a time. */
        Team OFF = new Team() {
            public int workers() {
                return 0;
            }
        };
    }

    /**
     * What the session adds to the search hygiene for every query that is not the user's own: the typed blacklist
     * as it stands, and the query's nearness to the mind map. The nearness is computed and logged, never a reason
     * to reject, unless the old similarity rule is switched on for a comparison
     * ({@code research.plan.queryNeedsConceptNearness}, default off).
     */
    public interface QueryGate {
        /** The typed blacklist now; {@link TypedBlacklist#empty()} = none. */
        TypedBlacklist blacklist();

        /**
         * Logs how near {@code query} lies to the mind map; {@code null} = no objection, a text only while the old
         * similarity rule is switched on. Asked only about a query the hygiene let through.
         */
        String nearness(String query);

        /** No blacklist, no nearness (tests, a plan without a concept). */
        QueryGate OPEN = new QueryGate() {
            public TypedBlacklist blacklist() {
                return TypedBlacklist.empty();
            }

            public String nearness(String query) {
                return null;
            }
        };
    }

    /** Whether another acquisition (a typed search, a review, a research turn) runs right now. */
    public interface Busy {
        boolean busy();
    }

    /** What the queue tells the session. */
    public interface Listener {
        /** The plan or its status changed (checklist refresh). */
        void changed();

        /** The plan ended; {@code outcome} says why and names the uncovered nodes. */
        void finished(Outcome outcome);

        /**
         * One run of an entry ended (completed, failed or back to pending); {@code entry} carries the sources it
         * accepted. A writer gap's entry with new sources makes its section stale (live run 4, fix 5).
         */
        default void entryEnded(SearchPlanEntry entry) {
        }

        /** The search hygiene rejected these queries ({@code query -> reason}), in the order they were met. */
        default void queriesRejected(Map<String, String> rejected) {
        }

        /**
         * Every active node has its sources ({@link SearchPlanCoverage.NodeCoverage#hasItsSources}) while the plan
         * goes on and the last cycle check left none of them open. Whether their evidence is enough is only checked
         * at the end of the cycle, so this is no coverage: the line says so and how to finish now
         * ({@link SearchPlanQueue#allCoveredLine}). Once per run.
         */
        default void allNodesCovered(int nodes, int sources) {
        }

        /**
         * A cycle boundary at which the plan goes on: {@code check} names the nodes the next research cycle researches
         * and why ({@link SearchPlanQueue#cycleGoesOnLine}). Not called when the plan ends there.
         */
        default void cycleGoesOn(CycleCheck check) {
        }
    }

    /**
     * What the check at a cycle boundary found when the plan goes on ({@link Listener#cycleGoesOn}): the checked
     * research cycle, the active nodes and how many of them are covered ({@link SearchPlanCoverage#covered}), the open
     * ones in concept order with why each is open, and how far the bounded deepening is. Immutable.
     */
    public static final class CycleCheck {

        /** Why a node is open after the cycle check. */
        public enum Kind {
            /** It has its sources, but the cycle check found its evidence thin (WEAK, THIN, REDUNDANT, …). */
            THIN_EVIDENCE,
            /** It lacks its sources: too few, or from too few domains. */
            FEW_SOURCES,
            /**
             * Its evidence is enough, but none of its read sources has a primary address
             * ({@link SearchPlanCoverage.Caps#needsPrimarySource()}): the next cycle searches once for one.
             */
            NO_PRIMARY_SOURCE
        }

        private final int cycle;
        private final int nodes;
        private final int covered;
        private final Map<String, Kind> open;
        private final int deepeningDone;
        private final int deepeningLimit;

        CycleCheck(int cycle, int nodes, int covered, Map<String, Kind> open, int deepeningDone, int deepeningLimit) {
            this.cycle = cycle;
            this.nodes = nodes;
            this.covered = covered;
            this.open = Collections.unmodifiableMap(new LinkedHashMap<String, Kind>(open));
            this.deepeningDone = deepeningDone;
            this.deepeningLimit = deepeningLimit;
        }

        /** The research cycle the check closed; the plan goes on with the next one. */
        public int getCycle() {
            return cycle;
        }

        /** The active nodes. */
        public int getNodes() {
            return nodes;
        }

        /** The active nodes that are covered. */
        public int getCovered() {
            return covered;
        }

        /** The open nodes by label, in concept order, each with why it is open. */
        public Map<String, Kind> getOpen() {
            return open;
        }

        /**
         * The further research cycles done since every active node first had its sources
         * ({@link SearchPlanRecord#getSourcedSinceCycle()}), {@code -1} when not every node has its sources.
         */
        public int getDeepeningDone() {
            return deepeningDone;
        }

        /** The bound on those further cycles ({@link SearchPlanCoverage.Caps#getDeepeningCycles()}); -1 = none. */
        public int getDeepeningLimit() {
            return deepeningLimit;
        }
    }

    /**
     * Plans the queries of the next research cycle for the still uncovered nodes (the planner role over
     * {@code plan_queries}, minutes on a small model). It answers on any thread; a {@code null} answer or an
     * exception ends the plan with {@link Reason#PLANNER_UNAVAILABLE}. The session fills in the book title and the
     * blacklist of the frozen concept ({@link ConceptQueryPlan.Request#withBook}).
     */
    public interface Replanner {
        void replan(ConceptQueryPlan.Request request, Replanned callback);
    }

    /**
     * Plan T4 gap review: at every cycle boundary the orchestrator reads the shared evidence analysis of the material
     * read so far and hands its gaps to the planner of the next cycle. {@link #NONE} plans from the source counts.
     */
    public interface GapReview {
        GapReview NONE = new GapReview() {
            public EvidenceGaps.Gaps atCycleBoundary(Collection<String> activeNodes,
                                                     Collection<SearchPlanEntry> entries) {
                return EvidenceGaps.Gaps.NONE;
            }
        };

        /**
         * The gaps of the analysis of the material read so far; {@link EvidenceGaps.Gaps#NONE} when none is settled.
         * Called outside the queue's lock on its executor: it may wait (bounded) for the shared analysis to catch up.
         */
        EvidenceGaps.Gaps atCycleBoundary(Collection<String> activeNodes, Collection<SearchPlanEntry> entries);

        /**
         * Like {@link #atCycleBoundary(Collection, Collection)} under the plan's own bar for "covered": a node the
         * analysis calls OK but that misses the bar is a WEAK gap ({@link EvidenceGaps#of(EvidenceGaps.Analysis,
         * Collection, Collection, List, int, int, CoverageQuality)}). A review that cannot read passages per node
         * ignores the bar.
         */
        default EvidenceGaps.Gaps atCycleBoundary(Collection<String> activeNodes, Collection<SearchPlanEntry> entries,
                                                  CoverageQuality quality) {
            return atCycleBoundary(activeNodes, entries);
        }
    }

    /** The planner's answer for a cycle. */
    public interface Replanned {
        void done(ConceptQueryPlan.Result result);
    }

    /** Why the plan ended. */
    /** Which searches without a node of their own brought sources the last cycle check has not seen. */
    public enum CheckBefore {
        NONE,
        /** The follow-up research of a book run (/research-book-gaps). */
        FOLLOW_UP,
        /** Another search without a node: a gate comment's, a writer's gap search, a user's free one. */
        LATER_SEARCHES
    }

    public enum Reason {
        /** Every active node is covered. */
        COVERED,
        /** Nodes are uncovered and the safety cap of research cycles is reached. */
        BUDGET,
        /** Nodes are uncovered but no admissible new query is left: all were searched or fell at the fence. */
        NO_NEW_QUERIES,
        /** Research cycles in a row added no new accepted source (the stall setting). */
        STALLED,
        /**
         * Every active node has its sources, but a node stayed thin at the cycle check after the bounded further
         * research cycles ({@link SearchPlanCoverage.Caps#getDeepeningCycles()}).
         */
        STAYED_THIN,
        /**
         * Every node has its sources and enough evidence, but for each node still uncovered no primary source was
         * read, also not in the one further research cycle that searched for one
         * ({@link SearchPlanCoverage.Caps#needsPrimarySource()}).
         */
        NO_PRIMARY_SOURCE,
        /** The source limit of the Sources phase stopped the queue. */
        PHASE_CAP,
        /** The planner gave no usable query for the next cycle (model unavailable or an unusable answer). */
        PLANNER_UNAVAILABLE,
        /**
         * The planner answered, but gave no answer for any node (the request did not fit the model's context, the
         * call failed, no answer was usable, or the run was stopped), or the run was stopped for some nodes: the
         * cause is in the outcome's detail, not "no admissible new query" (A16). A node whose answer only proposed
         * queries already searched is no failure.
         */
        PLANNER_FAILED,
        /**
         * {@link #MAX_CONSECUTIVE_FAILURES} planned searches in a row (retries included) failed before any page
         * was searched (the engine blocked or the browser is gone): the plan pauses, every entry stays pending.
         */
        SEARCH_FAILED,
        /**
         * A bounded run ({@link #runOnly}) ended: none of its entries is pending or running any more. No research
         * cycle followed; the node coverage is not part of this outcome.
         */
        ENTRIES_DONE
    }

    /** What a primary source is, in the plan's lines: the kinds of publisher whose address counts. */
    public static final String PRIMARY_KINDS = "law text, authority, standards body or study";
    /** {@link #PRIMARY_KINDS} in German. */
    public static final String PRIMARY_KINDS_GERMAN = "Gesetzestext, Behörde, Normungsgremium oder Studie";

    /** Planned searches that may fail in a row before the queue pauses with {@link Reason#SEARCH_FAILED}. */
    static final int MAX_CONSECUTIVE_FAILURES = 3;

    /**
     * The label of the setting that caps the research cycles (the Search tab's "Search plan" group): the end line of a
     * plan the cap stopped names it, so the user finds it.
     */
    public static final String CYCLE_CAP_SETTING = "cycle cap";

    /**
     * The outcome of the plan: the reason it ended, how many nodes are covered, which are not, and what it cost
     * (cycles, queries run, sources and domains). {@link #text(boolean)} is the one chat line in the session's
     * language, {@link #report()} the gap report stored next to the plan (English).
     */
    public static final class Outcome {
        private final Reason reason;
        private final int nodes;
        private final List<String> uncovered;
        private final int cycles;
        private final int queriesRun;
        private final int sources;
        private final int domains;
        private final List<String> nodeLines;
        private final String detail;
        /**
         * The detail of the German line: the queue's own details in German (the planner's failures, the stall, the
         * searches a bounded run left pending, a failed search's reason, {@link #searchFailureGerman}); {@link #detail}
         * where none was set.
         */
        private final String germanDetail;
        /** The research cycles in a row without a new source when the plan stalled, {@code -1} when unset. */
        private final int idleCycles;
        private final List<String> weak;
        /** The searches the page workers suggested that waited for a further research cycle and never ran. */
        private final List<String> unsearched;
        /** Per uncovered node with a finding in the last cycle check: what it found thin, by label. */
        private final Map<String, String> thin;
        /** {@link #thin} in German. */
        private final Map<String, String> thinGerman;
        /** The uncovered nodes without their sources and without a cycle check of the evidence, by label. */
        private final List<String> unchecked;
        /** Whether the follow-up research of a book run ran after the plan's own searches. */
        private final boolean afterFollowUp;
        /** Which searches without a node brought sources after the last cycle check: that check has not seen them. */
        private final CheckBefore checkBefore;
        /** The further research cycles since every node first had its sources, {@code -1} when unset. */
        private final int deepeningCycles;
        /**
         * The uncovered nodes whose evidence is enough but of which no primary source was read, by label in concept
         * order; a subset of {@link #getUncovered()}, never in {@link #getThin()} or {@link #getUnchecked()}.
         */
        private final List<String> noPrimary;

        Outcome(Reason reason, int nodes, List<String> uncovered, int cycles, int queriesRun, int sources,
                int domains, List<String> nodeLines) {
            this(reason, nodes, uncovered, cycles, queriesRun, sources, domains, nodeLines, "");
        }

        Outcome(Reason reason, int nodes, List<String> uncovered, int cycles, int queriesRun, int sources,
                int domains, List<String> nodeLines, String detail) {
            this(reason, nodes, uncovered, cycles, queriesRun, sources, domains, nodeLines, detail,
                    Collections.<String>emptyList());
        }

        Outcome(Reason reason, int nodes, List<String> uncovered, int cycles, int queriesRun, int sources,
                int domains, List<String> nodeLines, String detail, List<String> weak) {
            this(reason, nodes, uncovered, cycles, queriesRun, sources, domains, nodeLines, detail, null, -1, weak,
                    Collections.<String>emptyList(), Collections.<String, String>emptyMap(),
                    Collections.<String, String>emptyMap(), Collections.<String>emptyList(), false, CheckBefore.NONE,
                    -1, Collections.<String>emptyList());
        }

        private Outcome(Reason reason, int nodes, List<String> uncovered, int cycles, int queriesRun, int sources,
                        int domains, List<String> nodeLines, String detail, String germanDetail, int idleCycles,
                        List<String> weak, List<String> unsearched, Map<String, String> thin,
                        Map<String, String> thinGerman, List<String> unchecked, boolean afterFollowUp,
                        CheckBefore checkBefore, int deepeningCycles, List<String> noPrimary) {
            this.noPrimary = Collections.unmodifiableList(new ArrayList<String>(noPrimary == null
                    ? Collections.<String>emptyList() : noPrimary));
            this.idleCycles = idleCycles;
            this.checkBefore = checkBefore == null ? CheckBefore.NONE : checkBefore;
            this.thin = Collections.unmodifiableMap(new LinkedHashMap<String, String>(thin));
            this.thinGerman = Collections.unmodifiableMap(new LinkedHashMap<String, String>(thinGerman));
            this.unchecked = Collections.unmodifiableList(new ArrayList<String>(unchecked));
            this.afterFollowUp = afterFollowUp;
            this.deepeningCycles = deepeningCycles;
            this.unsearched = Collections.unmodifiableList(new ArrayList<String>(unsearched));
            this.weak = Collections.unmodifiableList(new ArrayList<String>(weak == null
                    ? Collections.<String>emptyList() : weak));
            this.detail = detail == null ? "" : detail;
            this.germanDetail = germanDetail == null ? this.detail : germanDetail;
            this.reason = reason;
            this.nodes = nodes;
            this.uncovered = Collections.unmodifiableList(uncovered);
            this.cycles = cycles;
            this.queriesRun = queriesRun;
            this.sources = sources;
            this.domains = domains;
            this.nodeLines = Collections.unmodifiableList(nodeLines);
        }

        public Reason getReason() {
            return reason;
        }

        /** The same outcome naming the page workers' searches that waited for a further cycle and never ran. */
        Outcome withUnsearched(List<String> queries) {
            return queries.equals(unsearched) ? this : new Outcome(reason, nodes, uncovered, cycles, queriesRun,
                    sources, domains, nodeLines, detail, germanDetail, idleCycles, weak, queries, thin, thinGerman,
                    unchecked, afterFollowUp, checkBefore, deepeningCycles, noPrimary);
        }

        /**
         * The same outcome whose German line carries {@code german} as its detail ({@code null} = the English detail
         * as it is). The English line and the choice of the remedy keep reading the English detail.
         */
        Outcome withGermanDetail(String german) {
            return new Outcome(reason, nodes, uncovered, cycles, queriesRun, sources, domains, nodeLines, detail,
                    german, idleCycles, weak, unsearched, thin, thinGerman, unchecked, afterFollowUp, checkBefore,
                    deepeningCycles, noPrimary);
        }

        /**
         * The same outcome of a stall after {@code idle} research cycles in a row without a new source: its line
         * speaks of one cycle or of several, and its German detail says why ({@link #stallDetail}).
         */
        Outcome withStall(int idle) {
            return new Outcome(reason, nodes, uncovered, cycles, queriesRun, sources, domains, nodeLines, detail,
                    stallDetail(idle, true), idle, weak, unsearched, thin, thinGerman, unchecked, afterFollowUp,
                    checkBefore, deepeningCycles, noPrimary);
        }

        /**
         * The same outcome with what the last cycle check found thin per uncovered node with a finding (by label, in
         * English and in German) and the further research cycles since every node first had its sources ({@code -1}
         * = unset).
         */
        Outcome withThin(Map<String, String> thinByNode, Map<String, String> thinGermanByNode, int deepening) {
            return new Outcome(reason, nodes, uncovered, cycles, queriesRun, sources, domains, nodeLines, detail,
                    germanDetail, idleCycles, weak, unsearched, thinByNode, thinGermanByNode, unchecked,
                    afterFollowUp, checkBefore, deepening, noPrimary);
        }

        /**
         * The same outcome naming the uncovered nodes no cycle check looked at, whether the follow-up research came
         * after the plan's own searches and which searches without a node brought sources the last cycle check has
         * not seen.
         */
        Outcome withUnchecked(List<String> uncheckedNodes, boolean followUpLast, CheckBefore before) {
            return new Outcome(reason, nodes, uncovered, cycles, queriesRun, sources, domains, nodeLines, detail,
                    germanDetail, idleCycles, weak, unsearched, thin, thinGerman, uncheckedNodes, followUpLast, before,
                    deepeningCycles, noPrimary);
        }

        /**
         * The same outcome naming the uncovered nodes whose evidence is enough but of which no primary source was
         * read ({@link #getNoPrimary()}).
         */
        Outcome withNoPrimary(List<String> nodesWithoutPrimary) {
            return new Outcome(reason, nodes, uncovered, cycles, queriesRun, sources, domains, nodeLines, detail,
                    germanDetail, idleCycles, weak, unsearched, thin, thinGerman, unchecked, afterFollowUp,
                    checkBefore, deepeningCycles, nodesWithoutPrimary);
        }

        /**
         * The uncovered nodes whose evidence is enough but of which no primary source (a law or standards text, an
         * authority, a scientific publisher, by the address) was read, by label in concept order; a subset of
         * {@link #getUncovered()}, never in {@link #getThin()} or {@link #getUnchecked()}.
         */
        public List<String> getNoPrimary() {
            return noPrimary;
        }

        /**
         * The uncovered nodes whose evidence the last cycle check found thin, by label in concept order, each with
         * what it found: "15 distinct passages, threshold 16" where the plan's passage bar alone holds the node back,
         * otherwise the finding; a subset of {@link #getUncovered()}. A node is here whatever search found the
         * sources of its passages.
         */
        public Map<String, String> getThin() {
            return thin;
        }

        /** {@link #getThin()} in the session's language: German, or English. */
        public Map<String, String> getThin(boolean german) {
            return german ? thinGerman : thin;
        }

        /**
         * The uncovered nodes whose own searches did not bring their sources and that no cycle check of the evidence
         * looked at (none ran, or only the source counts): whether sources from other searches cover them is not known
         * yet; a subset of {@link #getUncovered()}, never in {@link #getThin()}.
         */
        public List<String> getUnchecked() {
            return unchecked;
        }

        /**
         * Whether the follow-up research of a book run (/research-book-gaps) came after the plan's own searches: it was
         * started after the last of them ended. The plan's searches still pending then belong to the plan run before
         * it.
         */
        public boolean isAfterFollowUp() {
            return afterFollowUp;
        }

        /**
         * Whether the follow-up research brought sources after the last cycle check: what that check found
         * ({@link #getThin()}, the nodes without material) is from before them. Its searches have no node, so only a
         * check counts their sources for a node.
         */
        public boolean isCheckBeforeFollowUp() {
            return checkBefore == CheckBefore.FOLLOW_UP;
        }

        /**
         * Which searches without a node of their own brought sources after the last cycle check: the follow-up
         * research ({@link #isCheckBeforeFollowUp()}), another one (a gate comment's search, a writer's gap search),
         * or none. What that check found is then from before them.
         */
        public CheckBefore getCheckBefore() {
            return checkBefore;
        }

        /**
         * The further research cycles the plan ran since every node first had its sources, {@code -1} when not every
         * node has them; with {@link Reason#STAYED_THIN} the cycles after which the thin nodes stayed thin.
         */
        public int getDeepeningCycles() {
            return deepeningCycles;
        }

        /** How many searches the page workers suggested waited for a further research cycle and never ran. */
        public int getUnsearched() {
            return unsearched.size();
        }

        /** The searches the page workers suggested that waited for a further research cycle and never ran. */
        public List<String> getUnsearchedQueries() {
            return unsearched;
        }

        private String unsearchedSentence() {
            int count = unsearched.size();
            return count == 0 ? "" : " " + count + (count == 1
                    ? " search the page workers suggested was kept for another research cycle and not run."
                    : " searches the page workers suggested were kept for another research cycle and not run.");
        }

        /**
         * {@link #unsearchedSentence()} in the session's language; in German worded like the gate's line of the same
         * searches ("…, die beim Lesen der Seiten vorgeschlagen wurde, …").
         */
        private String unsearchedSentence(boolean german) {
            if (!german) {
                return unsearchedSentence();
            }
            int count = unsearched.size();
            return count == 0 ? "" : " " + count + (count == 1
                    ? " Suche, die beim Lesen der Seiten vorgeschlagen wurde, blieb für einen weiteren Zyklus liegen"
                    + " und lief nicht."
                    : " Suchen, die beim Lesen der Seiten vorgeschlagen wurden, blieben für einen weiteren Zyklus"
                    + " liegen und liefen nicht.");
        }

        /**
         * The sum of the whole plan as the last sentence of a line that names nodes before it ({@link
         * Reason#STAYED_THIN}, {@link Reason#NO_PRIMARY_SOURCE}): in brackets behind a node's name it read as that
         * node's sum ("X (105 Quellen aus 85 Domains, ...)" in round 6T, where X had 23 sources).
         */
        private String planTotal(String cost, boolean german) {
            return german ? " Der Suchplan insgesamt: " + cost + "." : " The search plan in all: " + cost + ".";
        }

        /** The thin nodes with what the last cycle check found, e.g. "X (15 distinct passages, threshold 16)". */
        private String thinNodes() {
            return thinNodes(false);
        }

        /**
         * {@link #thinNodes()} in the session's language: in German each node with its German finding
         * ({@link #getThin(boolean)}), never the English one.
         */
        private String thinNodes(boolean german) {
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> node : thin.entrySet()) {
                String found = !german ? node.getValue() : thinGerman.containsKey(node.getKey())
                        ? thinGerman.get(node.getKey()) : "";
                sb.append(sb.length() > 0 ? ", " : "").append(node.getKey())
                        .append(found.isEmpty() ? "" : " (" + found + ")");
            }
            return sb.toString();
        }

        public int getNodes() {
            return nodes;
        }

        /** The labels of the uncovered nodes, exhausted or not, in concept order. */
        public List<String> getUncovered() {
            return uncovered;
        }

        /**
         * The labels of the uncovered nodes whose sources would cover them by number, but whose evidence misses the
         * plan's own bar ({@link CoverageQuality}: too few distinct passages or too few from the preferred sources);
         * a subset of {@link #getUncovered()}.
         */
        public List<String> getWeak() {
            return weak;
        }

        public boolean isPhaseCapReached() {
            return reason == Reason.PHASE_CAP;
        }

        /** The research cycles the plan ran. */
        public int getCycles() {
            return cycles;
        }

        public int getQueriesRun() {
            return queriesRun;
        }

        /** The sources the plan accepted (counted once) and the distinct domains they come from. */
        public int getSources() {
            return sources;
        }

        public int getDomains() {
            return domains;
        }

        /** The one outcome line (English). */
        public String text() {
            return text(false);
        }

        /**
         * The one outcome line in the session's language: English, or German like the lines that tell the user the
         * plan goes on ({@link SearchPlanQueue#cycleGoesOnLine}). Both choose the remedy from the English detail.
         */
        public String text(boolean german) {
            return german ? germanText() : englishText();
        }

        private String englishText() {
            int covered = nodes - uncovered.size();
            String cost = sources + (sources == 1 ? " source" : " sources") + " from " + domains
                    + (domains == 1 ? " domain" : " domains") + ", " + queriesRun
                    + (queriesRun == 1 ? " query" : " queries") + " run in " + cycles
                    + (cycles == 1 ? " research cycle" : " research cycles");
            StringBuilder sb = new StringBuilder();
            switch (reason) {
                case ENTRIES_DONE:
                    sb.append("Follow-up searches finished: ").append(queriesRun)
                            .append(queriesRun == 1 ? " query" : " queries").append(" run, ").append(sources)
                            .append(sources == 1 ? " source" : " sources").append(" from ").append(domains)
                            .append(domains == 1 ? " domain" : " domains").append('.');
                    if (!detail.isEmpty()) {
                        sb.append(' ').append(detail);
                    }
                    return sb.toString();
                case COVERED:
                    sb.append("Search plan finished: all ").append(nodes).append(nodes == 1 ? " node is" : " nodes are")
                            .append(" covered (").append(cost).append(").").append(unsearchedSentence())
                            .append(" Finish Sources when you are ready.");
                    return sb.toString();
                case PHASE_CAP:
                    sb.append("Search plan stopped: the source limit of the Sources phase is reached (")
                            .append(cost).append("); ").append(covered).append(" of ").append(nodes)
                            .append(" nodes covered.");
                    break;
                case SEARCH_FAILED:
                    sb.append("Search plan paused: ").append(MAX_CONSECUTIVE_FAILURES)
                            .append(" planned searches in a row failed before any page was searched")
                            .append(detail.isEmpty() ? "" : " (last: " + detail + ")").append("; ")
                            .append(covered).append(" of ").append(nodes).append(" nodes covered (").append(cost)
                            .append(").");
                    break;
                case NO_NEW_QUERIES:
                    sb.append("Search plan finished: no admissible new query is left (every new query was already "
                            + "searched or lies outside the scope or on the blacklist)")
                            .append(detail.isEmpty() ? "" : "; " + detail).append("; ").append(covered)
                            .append(" of ").append(nodes).append(" nodes covered (").append(cost).append(").");
                    break;
                case PLANNER_FAILED:
                    sb.append("Search plan stopped: the planner wrote no new queries for research cycle ")
                            .append(cycles + 1).append(" because ").append(detail.isEmpty()
                                    ? "its model calls failed for every node" : detail)
                            .append("; ").append(covered).append(" of ").append(nodes).append(" nodes covered (")
                            .append(cost).append(").");
                    break;
                case STALLED:
                    sb.append(idleCycles == 1 ? "Search plan finished: the last research cycle found no new source"
                                    : "Search plan finished: the last research cycles found no new source")
                            .append(detail.isEmpty() ? "" : " (" + detail + ")").append("; ").append(covered)
                            .append(" of ").append(nodes).append(" nodes covered (").append(cost).append(").");
                    break;
                case STAYED_THIN:
                    sb.append("Search plan finished: every node has its sources, but ").append(thin.size())
                            .append(thin.size() == 1 ? " node" : " nodes").append(" stayed thin by the evidence ")
                            .append("threshold ").append(furtherCycles(deepeningCycles)).append(": ")
                            .append(thinNodes()).append('.').append(noPrimarySentence(false))
                            .append(" The book run lists its open questions; /research-book-gaps")
                            .append(" researches them in a targeted way.").append(unsearchedSentence())
                            .append(planTotal(cost, false));
                    return sb.toString();
                case NO_PRIMARY_SOURCE:
                    sb.append("Search plan finished: every node has its sources, but for ").append(noPrimary.size())
                            .append(noPrimary.size() == 1 ? " node" : " nodes").append(" no primary source (")
                            .append(PRIMARY_KINDS).append(") was read, also not in the one further research cycle")
                            .append(" that searched for one: ").append(String.join(", ", noPrimary))
                            .append(noPrimary.size() == 1
                                    ? ". Add queries for this node yourself, or finish Sources with this gap on"
                                    + " record."
                                    : ". Add queries for these nodes yourself, or finish Sources with these gaps on"
                                    + " record.").append(unsearchedSentence()).append(planTotal(cost, false));
                    return sb.toString();
                case PLANNER_UNAVAILABLE:
                    sb.append("Search plan stopped: the planner wrote no new queries for research cycle ")
                            .append(cycles + 1).append(" (model unavailable or no usable answer); ")
                            .append(covered).append(" of ").append(nodes).append(" nodes covered (").append(cost)
                            .append(").");
                    break;
                case BUDGET:
                default:
                    sb.append("Search plan stopped by the safety cap of research cycles, not because the topic is "
                            + "exhausted: ")
                            .append(covered).append(" of ").append(nodes).append(" nodes covered (").append(cost)
                            .append(").");
                    break;
            }
            sb.append(unsearchedSentence());
            if (!uncovered.isEmpty()) {
                sb.append(" Still uncovered: ");
                for (int i = 0; i < uncovered.size(); i++) {
                    sb.append(i > 0 ? ", " : "").append(uncovered.get(i))
                            .append(weak.contains(uncovered.get(i)) ? " (weak evidence)"
                                    : noPrimary.contains(uncovered.get(i)) ? " (no primary source)" : "");
                }
                sb.append('.');
            }
            switch (reason) {
                case PHASE_CAP:
                    sb.append(" Raise \"Sources for the Sources phase\" and run the plan again, or finish Sources "
                            + "with these gaps on record.");
                    break;
                case NO_NEW_QUERIES:
                case STALLED:
                    sb.append(" Widen the scope, add queries for these nodes yourself, or finish Sources with these "
                            + "gaps on record.");
                    break;
                case PLANNER_UNAVAILABLE:
                    sb.append(" Run the search plan again to retry, add queries for these nodes yourself, or finish "
                            + "Sources with these gaps on record.");
                    break;
                case PLANNER_FAILED:
                    if (detail.startsWith(PLANNER_CONTEXT_ONLY)) {
                        sb.append(" A model with a larger context for the search planner helps; otherwise add "
                                + "queries for these nodes yourself, or finish Sources with these gaps on record.");
                    } else if (detail.contains(PLANNER_CONTEXT_CAUSE)) {
                        sb.append(" A model with a larger context for the search planner helps where its request "
                                + "did not fit; run the search plan again to retry the others, add queries for these "
                                + "nodes yourself, or finish Sources with these gaps on record.");
                    } else {
                        sb.append(" Run the search plan again to retry, add queries for these nodes yourself, or "
                                + "finish Sources with these gaps on record.");
                    }
                    break;
                case SEARCH_FAILED:
                    sb.append(" The remaining queries stay pending: check the search engine (a blocked engine needs "
                            + "a pause or a fallback engine in the browser settings), then run the plan again, or "
                            + "finish Sources with these gaps on record.");
                    break;
                default:
                    sb.append(" Add queries for these nodes, raise the safety cap \"" + CYCLE_CAP_SETTING
                            + "\" and run the plan again, or finish Sources with these gaps on record.");
                    break;
            }
            return sb.toString();
        }

        /** {@link #englishText()} in German, the same parts in the same order. */
        private String germanText() {
            int covered = nodes - uncovered.size();
            String cost = count(sources, "Quelle", "Quellen") + " aus " + count(domains, "Domain", "Domains") + ", "
                    + count(queriesRun, "Suche", "Suchen") + " in " + count(cycles, "Zyklus", "Zyklen");
            String coveredOf = covered + " von " + count(nodes, "Thema", "Themen") + " abgedeckt";
            String gaps = " oder schließe die Quellenphase mit diesen vermerkten Lücken ab.";
            StringBuilder sb = new StringBuilder();
            switch (reason) {
                case ENTRIES_DONE:
                    sb.append("Suchen der Nachrecherche beendet: ").append(count(queriesRun, "Suche", "Suchen"))
                            .append(" ausgeführt, ").append(count(sources, "Quelle", "Quellen")).append(" aus ")
                            .append(count(domains, "Domain", "Domains")).append('.');
                    if (!germanDetail.isEmpty()) {
                        sb.append(' ').append(germanDetail);
                    }
                    return sb.toString();
                case COVERED:
                    sb.append("Suchplan beendet: ").append(nodes == 1 ? "Das Thema ist"
                                    : "Alle " + nodes + " Themen sind").append(" abgedeckt (").append(cost).append(").")
                            .append(unsearchedSentence(true))
                            .append(" Schließe die Quellenphase ab, wenn du so weit bist.");
                    return sb.toString();
                case PHASE_CAP:
                    sb.append("Suchplan angehalten: Die Quellengrenze der Quellenphase ist erreicht (").append(cost)
                            .append("); ").append(coveredOf).append('.');
                    break;
                case SEARCH_FAILED:
                    sb.append("Suchplan pausiert: ").append(MAX_CONSECUTIVE_FAILURES)
                            .append(" geplante Suchen in Folge sind gescheitert, bevor eine Seite durchsucht wurde")
                            .append(germanDetail.isEmpty() ? "" : " (zuletzt: " + germanDetail + ")").append("; ")
                            .append(coveredOf).append(" (").append(cost).append(").");
                    break;
                case NO_NEW_QUERIES:
                    sb.append("Suchplan beendet: Es bleibt keine zulässige neue Suche (jede neue Suche lief schon "
                                    + "oder liegt außerhalb des Scopes oder auf der Sperrliste)")
                            .append(germanDetail.isEmpty() ? "" : "; " + germanDetail).append("; ").append(coveredOf)
                            .append(" (").append(cost).append(").");
                    break;
                case PLANNER_FAILED:
                    sb.append("Suchplan angehalten: Der Suchplaner hat für Zyklus ").append(cycles + 1)
                            .append(" keine neuen Suchen geschrieben, denn ").append(germanDetail.isEmpty()
                                    ? "seine Modellaufrufe scheiterten bei jedem Thema" : germanDetail)
                            .append("; ").append(coveredOf).append(" (").append(cost).append(").");
                    break;
                case STALLED:
                    sb.append(idleCycles == 1 ? "Suchplan beendet: Der letzte Zyklus fand keine neue Quelle"
                                    : "Suchplan beendet: Die letzten Zyklen fanden keine neue Quelle")
                            .append(germanDetail.isEmpty() ? "" : " (" + germanDetail + ")").append("; ")
                            .append(coveredOf).append(" (").append(cost).append(").");
                    break;
                case STAYED_THIN:
                    sb.append("Suchplan beendet: Jedes Thema hat seine Quellen, aber bei ")
                            .append(count(thin.size(), "Thema", "Themen")).append(" blieben die Belege ")
                            .append(furtherCycles(deepeningCycles, true)).append(" zu dünn: ")
                            .append(thinNodes(true)).append('.').append(noPrimarySentence(true))
                            .append(" Der Buchlauf listet seine offenen Fragen auf;")
                            .append(" /research-book-gaps recherchiert sie gezielt.").append(unsearchedSentence(true))
                            .append(planTotal(cost, true));
                    return sb.toString();
                case NO_PRIMARY_SOURCE:
                    sb.append("Suchplan beendet: Jedes Thema hat seine Quellen, aber zu ")
                            .append(count(noPrimary.size(), "Thema", "Themen")).append(" wurde keine Primärquelle (")
                            .append(PRIMARY_KINDS_GERMAN).append(") gelesen, auch nicht im zusätzlichen Zyklus, der")
                            .append(" gezielt danach suchte: ").append(String.join(", ", noPrimary))
                            .append(noPrimary.size() == 1
                                    ? ". Füge selbst Suchen zu diesem Thema hinzu oder schließe die Quellenphase mit"
                                    + " dieser vermerkten Lücke ab."
                                    : ". Füge selbst Suchen zu diesen Themen hinzu" + gaps)
                            .append(unsearchedSentence(true)).append(planTotal(cost, true));
                    return sb.toString();
                case PLANNER_UNAVAILABLE:
                    sb.append("Suchplan angehalten: Der Suchplaner hat für Zyklus ").append(cycles + 1)
                            .append(" keine neuen Suchen geschrieben (Modell nicht erreichbar oder keine brauchbare "
                                    + "Antwort); ").append(coveredOf).append(" (").append(cost).append(").");
                    break;
                case BUDGET:
                default:
                    sb.append("Suchplan von der Sicherheitsgrenze der Zyklen angehalten, nicht weil die Recherche "
                            + "erschöpft ist: ").append(coveredOf).append(" (").append(cost).append(").");
                    break;
            }
            sb.append(unsearchedSentence(true));
            if (!uncovered.isEmpty()) {
                sb.append(" Noch nicht abgedeckt: ");
                for (int i = 0; i < uncovered.size(); i++) {
                    sb.append(i > 0 ? ", " : "").append(uncovered.get(i))
                            .append(weak.contains(uncovered.get(i)) ? " (Belege zu dünn)"
                                    : noPrimary.contains(uncovered.get(i)) ? " (keine Primärquelle)" : "");
                }
                sb.append('.');
            }
            switch (reason) {
                case PHASE_CAP:
                    // the setting named as the gate names it, in German quotes
                    sb.append(" Erhöhe „Sources for the Sources phase“ und starte den Suchplan erneut").append(gaps);
                    break;
                case NO_NEW_QUERIES:
                case STALLED:
                    sb.append(" Erweitere den Scope, füge selbst Suchen zu diesen Themen hinzu").append(gaps);
                    break;
                case PLANNER_UNAVAILABLE:
                    sb.append(" Starte den Suchplan für einen neuen Versuch erneut, füge selbst Suchen zu diesen "
                            + "Themen hinzu").append(gaps);
                    break;
                case PLANNER_FAILED:
                    // chosen from the English detail, as in the English line
                    if (detail.startsWith(PLANNER_CONTEXT_ONLY)) {
                        sb.append(" Ein Modell mit größerem Kontext für den Suchplaner hilft; sonst füge selbst "
                                + "Suchen zu diesen Themen hinzu").append(gaps);
                    } else if (detail.contains(PLANNER_CONTEXT_CAUSE)) {
                        sb.append(" Ein Modell mit größerem Kontext für den Suchplaner hilft, wo seine Anfrage "
                                + "nicht passte; starte den Suchplan erneut, um die übrigen noch einmal zu versuchen, "
                                + "füge selbst Suchen zu diesen Themen hinzu").append(gaps);
                    } else {
                        sb.append(" Starte den Suchplan für einen neuen Versuch erneut, füge selbst Suchen zu diesen "
                                + "Themen hinzu").append(gaps);
                    }
                    break;
                case SEARCH_FAILED:
                    sb.append(" Die übrigen Suchen bleiben offen: Prüfe die Suchmaschine (eine gesperrte "
                            + "Suchmaschine braucht eine Pause oder eine Ausweich-Suchmaschine in den "
                            + "Browser-Einstellungen), starte dann den Suchplan erneut").append(gaps);
                    break;
                default:
                    sb.append(" Füge Suchen zu diesen Themen hinzu, erhöhe die Sicherheitsgrenze „")
                            .append(CYCLE_CAP_SETTING).append("“ und starte den Suchplan erneut").append(gaps);
                    break;
            }
            return sb.toString();
        }

        /**
         * With {@link Reason#STAYED_THIN}: the nodes that also lack a read primary source, " 1 node also lacks a read
         * primary source: X." or the same in German; "" when none.
         */
        private String noPrimarySentence(boolean german) {
            if (noPrimary.isEmpty()) {
                return "";
            }
            int n = noPrimary.size();
            return german ? " Bei " + count(n, "Thema", "Themen") + " fehlt zudem eine gelesene Primärquelle: "
                    + String.join(", ", noPrimary) + "."
                    : " " + n + (n == 1 ? " node also lacks" : " nodes also lack") + " a read primary source: "
                    + String.join(", ", noPrimary) + ".";
        }

        /** "after 3 further research cycles", or "with no further research cycle" when deepening is off. */
        public static String furtherCycles(int cycles) {
            return furtherCycles(cycles, false);
        }

        /** {@link #furtherCycles(int)} in the session's language: "nach 3 weiteren Zyklen", "ohne weiteren Zyklus". */
        public static String furtherCycles(int cycles, boolean german) {
            if (german) {
                return cycles <= 0 ? "ohne weiteren Zyklus" : "nach " + cycles
                        + (cycles == 1 ? " weiteren Zyklus" : " weiteren Zyklen");
            }
            return cycles <= 0 ? "with no further research cycle" : "after " + cycles
                    + (cycles == 1 ? " further research cycle" : " further research cycles");
        }

        /** The gap report stored as {@code search-plan/outcome.md}: the outcome line and one line per node. */
        public String report() {
            StringBuilder sb = new StringBuilder("# Search plan outcome\n\n").append(text()).append("\n\n");
            sb.append("Reason: ").append(reason.name().toLowerCase(java.util.Locale.ROOT)).append('\n');
            sb.append(reason == Reason.ENTRIES_DONE ? "\n## Searches of this run\n\n"
                    : "\n## Coverage per concept node\n\n");
            for (String line : nodeLines) {
                sb.append("- ").append(line).append('\n');
            }
            return sb.toString();
        }
    }

    /** The clock (tests). */
    public interface Clock {
        long now();
    }

    private final SearchPlanStore store;
    private final SearchPort port;
    private final Sources sources;
    private final Busy busy;
    private final Listener listener;
    private final Executor executor;
    private final Clock clock;
    private final Replanner replanner;
    private volatile SearchPlanCoverage.Caps caps;
    private volatile Team team = Team.OFF;
    /** The mission's source preference: its publisher queries join every later research cycle. */
    private volatile SourcePreference preference = SourcePreference.NONE;
    private volatile GapReview gapReview = GapReview.NONE;
    private volatile QueryGate gate = QueryGate.OPEN;
    /** The plan's accepted sources at the last cycle boundary ({@code -1} = none yet) and the idle cycles since. */
    private int sourcesAtLastBoundary = -1;
    private int idleCycles;
    /**
     * Whether the user was told that every node has its sources (or the plan's end line said so). Armed again once a
     * node lacks its sources (a concept change), so a re-run after the end does not repeat it.
     */
    private boolean allCoveredTold;
    /**
     * A priority entry (a follow-up research of the book run, a gate comment) was added while the plan stood at a
     * cycle boundary: the dispatch had found nothing to start before it came, so a boundary that ends the plan goes
     * back to the dispatch first (they run, then the boundary comes again). Without this the entries stayed pending
     * although the plan said they run in it.
     */
    private boolean priorityAtBoundary;
    /** The plan's own bar for "covered" at a cycle boundary (evidence quality, the mission's preferred sources). */
    private volatile CoverageQuality coverageQuality = CoverageQuality.OFF;
    private volatile Executor reviewer;
    /** The gaps the running re-plan was asked for (the decision of this cycle boundary). */
    private EvidenceGaps.Gaps replanGaps = EvidenceGaps.Gaps.NONE;
    /** The further cycle for a primary source the running re-plan adds (the decision of this cycle boundary). */
    private SearchPlanCycles.PrimaryPlan replanPrimary = SearchPlanCycles.PrimaryPlan.NONE;
    /**
     * The last cycle check: a gap node is not covered, whatever its source count says, and a node the check finds
     * enough is covered, whatever search found its sources. A boundary without a settled analysis keeps the last real
     * check (sources only grow, it is the best word there is). Kept in {@link SearchPlanStore#lastCheckFile()} so that
     * a reopened session reads the same check; one immutable holder, so a reader never mixes two checks.
     */
    private volatile KeptCheck check = KeptCheck.NONE;
    /**
     * Whether the plan last ended at a cycle boundary because a node stayed thin after the bounded further cycles
     * ({@link Reason#STAYED_THIN}); every boundary sets it anew. The gate's outcome says so while the plan does not run
     * and the bound still holds ({@link #outcome()}).
     */
    private volatile boolean endedThin;
    /** Set when the runtime had no worker browser for a team query: this run goes on one query at a time. */
    private volatile boolean noWorkerBrowser;
    /**
     * Set when a team query got no free tab while other searches ran: no new search starts until one of them ends
     * and gives its tabs back (live run 4, 2026-11-10).
     */
    private boolean waitForTabs;

    private boolean running;
    /**
     * The only entries the running queue may start ({@link #runOnly}); {@code null} = the whole plan, research cycles
     * included. Set at every start.
     */
    private Set<String> bounded;
    /**
     * The requests a bounded run started that have not ended: a page worker's query from one of them is dropped even
     * when it arrives after a stop ended the bounded run (the stop cancels them, their end comes later).
     */
    private final Set<String> boundedRequests = new HashSet<String>();
    /** The entries running right now, by request id, in start order (at most one with the team off). */
    private final Map<String, SearchPlanEntry> runningEntries = new LinkedHashMap<String, SearchPlanEntry>();
    /** The source cap each running entry was started with: the phase budget they may still use. */
    private final Map<String, Integer> runningCaps = new HashMap<String, Integer>();
    /** Plan T4: the still open pages of each running team search, as the runtime last reported them. */
    private final Map<String, Integer> openPages = new HashMap<String, Integer>();
    /** Running entries the user stopped: their end puts them back to pending instead of failing them. */
    private final java.util.Set<String> stopping = new java.util.HashSet<String>();
    /**
     * Cycle entries whose nearness to the mind map was asked when the cycle admitted them: their dispatch only runs
     * the hygiene again, so each query's nearness is computed and logged once.
     */
    private final java.util.Set<String> nearnessAsked = new java.util.HashSet<String>();
    /** Planned queries that failed in a row since the last one that searched (see {@link Reason#SEARCH_FAILED}). */
    private int failedStreak;
    private String lastFailure = "";
    /** The failure a failed search names when its event gave no detail. */
    private static final String SEARCH_FAILED_DEFAULT = "The search failed";

    /**
     * The last failure of a paused plan for its German line. A failed search's event names the runtime's reason token
     * ({@code SEARCH_TECHNICAL_PROBLEM}, {@code RERANKER_TIMEOUT}, ...): it gets the German phrase of the chat's own
     * line for it ({@link ResearchAgentEventMapper#searchFailurePhrase}), an unknown token and a failure without a
     * word ({@link #SEARCH_FAILED_DEFAULT}) the general one ("Websuche fehlgeschlagen"), so no token and nothing
     * English of the queue's own shows. Any other text (the chat's German sentence of an event without a token) stays
     * as it came, without a closing period: the line goes on after it.
     */
    static String searchFailureGerman(String failure) {
        String text = failure == null ? "" : failure.trim();
        if (text.isEmpty() || SEARCH_FAILED_DEFAULT.equals(text)) {
            return ResearchAgentEventMapper.searchFailurePhrase(null);
        }
        if (ResearchAgentEventMapper.isReasonToken(text)) {
            return ResearchAgentEventMapper.searchFailurePhrase(text);
        }
        return text.endsWith(".") && !text.endsWith("..") ? text.substring(0, text.length() - 1) : text;
    }
    /** A later research cycle is being planned (the queue is running without a running entry). */
    private boolean replanning;
    /** Guards a planner answer against a stop or a restart meanwhile. */
    private int replanGeneration;
    private final Map<String, String> entryByRequest = new HashMap<String, String>();
    private final Map<String, String> phaseByRequest = new HashMap<String, String>();
    private final List<Runnable> deferred = new ArrayList<Runnable>();

    /** A queue without a replanner runs one research cycle. */
    public SearchPlanQueue(SearchPlanStore store, SearchPort port, Sources sources, Busy busy, Listener listener,
                           Executor executor, Clock clock, SearchPlanCoverage.Caps caps) {
        this(store, port, sources, busy, listener, executor, clock, caps, null);
    }

    public SearchPlanQueue(SearchPlanStore store, SearchPort port, Sources sources, Busy busy, Listener listener,
                           Executor executor, Clock clock, SearchPlanCoverage.Caps caps, Replanner replanner) {
        this.store = store;
        this.port = port;
        this.sources = sources;
        this.busy = busy;
        this.listener = listener;
        this.executor = executor;
        this.clock = clock;
        this.caps = caps;
        this.replanner = replanner;
        // a plan that ended before said its end line: a reopened plan does not tell the coverage again
        this.allCoveredTold = store.outcomeFile().isFile();
        loadCheck();
    }

    /**
     * The last cycle check, when it was taken ({@link Clock#now()}, 0 when unknown) and the base query of every node
     * active then: a node renewed since (new, activated again or given a new base query by a concept change) is a
     * theme the check never looked at ({@link #gapsFor}).
     */
    static final class KeptCheck {
        static final KeptCheck NONE = new KeptCheck(EvidenceGaps.Gaps.NONE, 0L,
                Collections.<String, String>emptyMap());

        final EvidenceGaps.Gaps gaps;
        final long at;
        /** Per node active at the check: its base query; empty for a check kept before this was stored. */
        final Map<String, String> baseQueries;

        KeptCheck(EvidenceGaps.Gaps gaps, long at, Map<String, String> baseQueries) {
            this.gaps = gaps == null ? EvidenceGaps.Gaps.NONE : gaps;
            this.at = at;
            this.baseQueries = Collections.unmodifiableMap(new LinkedHashMap<String, String>(baseQueries));
        }

        static KeptCheck of(EvidenceGaps.Gaps gaps, long at, SearchPlanRecord record) {
            Map<String, String> queries = new LinkedHashMap<String, String>();
            if (record != null) {
                for (SearchPlanRecord.Node node : record.getNodes()) {
                    if (node.isActive()) {
                        queries.put(node.getId(), node.getBaseQuery());
                    }
                }
            }
            return new KeptCheck(gaps, at, queries);
        }

        /** The check as it holds for {@code record}: the nodes renewed since lose what it said of them. */
        EvidenceGaps.Gaps gapsFor(SearchPlanRecord record) {
            return gaps.without(renewed(record));
        }

        /**
         * The active nodes of {@code record} renewed since the check: not active then, or with another base query
         * now (empty for a check kept before the base queries were stored, or without a verdict).
         */
        List<String> renewed(SearchPlanRecord record) {
            List<String> renewed = new ArrayList<String>();
            if (record == null || baseQueries.isEmpty() || gaps == EvidenceGaps.Gaps.NONE) {
                return renewed;
            }
            for (SearchPlanRecord.Node node : record.getNodes()) {
                String then = baseQueries.get(node.getId());
                if (node.isActive() && (then == null || !then.equals(node.getBaseQuery()))) {
                    renewed.add(node.getId());
                }
            }
            return renewed;
        }

        String toJson() {
            com.google.gson.JsonObject root = new com.google.gson.JsonObject();
            root.addProperty("at", at);
            root.add("gaps", com.google.gson.JsonParser.parseString(gaps.toJson()));
            com.google.gson.JsonObject queries = new com.google.gson.JsonObject();
            for (Map.Entry<String, String> node : baseQueries.entrySet()) {
                queries.addProperty(node.getKey(), node.getValue());
            }
            root.add("baseQueries", queries);
            return new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root)
                    + "\n";
        }

        static KeptCheck fromJson(String json) {
            com.google.gson.JsonObject root = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            Map<String, String> queries = new LinkedHashMap<String, String>();
            if (root.has("baseQueries") && root.get("baseQueries").isJsonObject()) {
                for (Map.Entry<String, com.google.gson.JsonElement> node
                        : root.getAsJsonObject("baseQueries").entrySet()) {
                    queries.put(node.getKey(), node.getValue().getAsString());
                }
            }
            return new KeptCheck(root.has("gaps") ? EvidenceGaps.Gaps.fromJson(root.getAsJsonObject("gaps"))
                    : EvidenceGaps.Gaps.NONE, root.has("at") ? root.get("at").getAsLong() : 0L, queries);
        }
    }

    /** Reads the last cycle check a former session of this plan kept; an unreadable one counts as none. */
    private void loadCheck() {
        try {
            String json = store.loadLastCheck();
            if (json == null || json.trim().isEmpty()) {
                return;
            }
            check = KeptCheck.fromJson(json);
        } catch (IOException | RuntimeException unreadable) {
            System.err.println("[search-plan] last cycle check not read: " + unreadable.getMessage());
            check = KeptCheck.NONE;
        }
    }

    /**
     * Takes the verdict of a cycle boundary as the last cycle check and keeps it for a reopened session; called under
     * the lock by the boundary that acts on it (a review that ends after a stop changes nothing).
     */
    private void keepCheck(EvidenceGaps.Gaps gaps, SearchPlanRecord record) {
        KeptCheck kept = KeptCheck.of(gaps, clock.now(), record);
        check = kept;
        try {
            store.saveLastCheck(kept.toJson());
        } catch (IOException | RuntimeException failed) {
            System.err.println("[search-plan] last cycle check not stored: " + failed.getMessage());
        }
    }

    public void setCaps(SearchPlanCoverage.Caps caps) {
        if (caps != null) {
            this.caps = caps;
        }
    }

    /** The mission's source preference for the later research cycles; {@code null} = none. */
    public void setSourcePreference(SourcePreference preference) {
        this.preference = preference == null ? SourcePreference.NONE : preference;
    }

    /**
     * The plan's own bar for "covered" at every cycle boundary ({@link CoverageQuality}); {@code null} =
     * {@link CoverageQuality#OFF}, the analysis' status and the source counts alone decide.
     */
    public void setCoverageQuality(CoverageQuality quality) {
        this.coverageQuality = quality == null ? CoverageQuality.OFF : quality;
    }

    /** The session's part of the search hygiene (blacklist, nearness log); {@code null} = {@link QueryGate#OPEN}. */
    public void setQueryGate(QueryGate gate) {
        this.gate = gate == null ? QueryGate.OPEN : gate;
    }

    /**
     * Whether an entry is the user's own search and passes unchecked: one the user added, edited or ran again
     * ({@code USER}, also "Search everything again" and the Sources assistant's {@code request_research}), and the
     * comment of "Request changes" at the gate ({@code PRIORITY}). A writer's gap search also enters as
     * {@code PRIORITY}, under an id starting with {@link #WRITER_GAP_PREFIX}: it is checked like every other query,
     * also one still pending in a workspace of an older build.
     */
    static boolean usersOwn(SearchPlanEntry entry) {
        return entry.getOrigin() == SearchPlanEntry.Origin.USER
                || (entry.getOrigin() == SearchPlanEntry.Origin.PRIORITY
                        && !entry.getId().startsWith(WRITER_GAP_PREFIX)
                        && !entry.getId().startsWith(BOOK_GAP_PREFIX));
    }

    /** The queries searched so far: every entry that started (running, done or failed); skipped ones never ran. */
    static List<String> searched(Collection<SearchPlanEntry> entries) {
        List<String> out = new ArrayList<String>();
        for (SearchPlanEntry entry : entries) {
            SearchPlanEntry.Status status = entry.getStatus();
            if (status == SearchPlanEntry.Status.RUNNING || status == SearchPlanEntry.Status.DONE
                    || status == SearchPlanEntry.Status.FAILED) {
                out.add(entry.getQuery());
            }
        }
        return out;
    }

    /** The queries searched or waiting to run: a new entry that repeats one of them adds nothing to the plan. */
    static List<String> searchedOrPlanned(Collection<SearchPlanEntry> entries) {
        List<String> out = searched(entries);
        for (SearchPlanEntry entry : entries) {
            if (entry.getStatus() == SearchPlanEntry.Status.PENDING) {
                out.add(entry.getQuery());
            }
        }
        return out;
    }

    /** The search hygiene alone: form, a repeat of {@code earlier}, the blacklist; {@code null} = it may run. */
    private String hygieneRejection(String query, Collection<String> earlier) {
        TypedBlacklist blacklist;
        try {
            blacklist = gate.blacklist();
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] blacklist unavailable for \"" + query + "\": " + failed.getMessage());
            blacklist = TypedBlacklist.empty();
        }
        SearchHygiene.Verdict verdict = SearchHygiene.check(query, earlier, blacklist);
        if (!verdict.isAdmitted()) {
            return verdict.text();
        }
        List<String> otherSite = verdict.getSameWordsOtherSite();
        if (!otherSite.isEmpty()) {
            // counted, never a reason: the research lead reads from it whether the planner stacks site: variants
            System.err.println("[search-plan] query \"" + query + "\": " + otherSite.size()
                    + " earlier search(es) with the same words and another site: " + otherSite);
        }
        return null;
    }

    /**
     * The search hygiene, then the session's nearness of the query to the mind map (logged; a reason only while the
     * old similarity rule is on). {@code null} = the query may run. A failing nearness check lets the query through
     * (logged).
     */
    private String rejection(String query, Collection<String> earlier) {
        String why = hygieneRejection(query, earlier);
        if (why != null) {
            return why;
        }
        try {
            String near = gate.nearness(query);
            return near == null || near.trim().isEmpty() ? null : near.trim();
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] nearness check failed for \"" + query + "\": " + failed.getMessage());
            return null;
        }
    }

    private void reportRejected(Map<String, String> rejected) {
        if (rejected.isEmpty()) {
            return;
        }
        for (Map.Entry<String, String> r : rejected.entrySet()) {
            System.err.println("[search-plan] query \"" + r.getKey() + "\" rejected: " + r.getValue());
        }
        try {
            listener.queriesRejected(java.util.Collections.unmodifiableMap(
                    new LinkedHashMap<String, String>(rejected)));
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] rejection report failed: " + failed.getMessage());
        }
    }

    /** The research team (plan T5); {@link Team#OFF} keeps one entry at a time. */
    public void setTeam(Team team) {
        this.team = team == null ? Team.OFF : team;
    }

    /** Plan T4: the gap review of the shared evidence analysis at every cycle boundary. */
    public void setGapReview(GapReview review) {
        setGapReview(review, null);
    }

    /**
     * @param reviewer where the review runs: it may wait for the analysis and must never block the queue's executor
     *                 (the UI thread in the app); {@code null} runs it on a thread of its own. The result goes back to
     *                 the queue's executor.
     */
    public void setGapReview(GapReview review, Executor reviewer) {
        this.gapReview = review == null ? GapReview.NONE : review;
        this.reviewer = reviewer;
    }

    /** How many entries may run at once: the team's workers, at least one. */
    private int slots() {
        return teamOn() ? Math.max(1, team.workers()) : 1;
    }

    /**
     * Plan T4: the research team reads the hits of the running search side by side; the next search starts only
     * when fewer than the team's threshold of pages are still open, so the searches build on each other and the
     * workers never run dry at the end of one. A search whose hits are not known yet counts as full.
     */
    private boolean teamStillReading() {
        if (!teamOn() || runningEntries.isEmpty()) {
            return false;
        }
        if (waitForTabs) {
            return true; // the running searches hold every tab: the next starts when one of them ends
        }
        int open = 0;
        for (String requestId : runningEntries.keySet()) {
            Integer pages = openPages.get(requestId);
            if (pages == null) {
                return true; // its search is still running or its hits are not ranked yet
            }
            open += pages;
        }
        return open >= Math.max(1, team.nextSearchBelow());
    }

    /** Plan T4: the runtime's count of the still open pages of a running team search. */
    public void onOpenPages(String requestId, int open) {
        synchronized (this) {
            if (requestId == null || !runningEntries.containsKey(requestId)) {
                return;
            }
            openPages.put(requestId, Math.max(0, open));
        }
        scheduleNext();
    }

    /**
     * Plan T4: a page worker read a hit and suggested a new search. One the search hygiene lets through becomes a
     * WORKER entry of the same node that runs after every node's base query and before the other planned entries,
     * shared out by round among the nodes ({@link #withWorkerEntry}). It counts against its node's query budget of
     * the research cycle like a planned query: one over the budget ({@link #heldReason}) is held for the next cycle
     * ({@link #WORKER_HELD}) and handed to that cycle's planner, so a cycle ends and its boundary (the gap review, the
     * stall rule, the cycle cap) can act. A live run showed why: 65 suggestions in 40 minutes against one search every three minutes, and the
     * first cycle never ended. A dropped one ({@code rejected}: the runtime's reason,
     * e.g. a page the worker judged not useful; or the hygiene's: a repeat of a query searched or planned, the
     * blacklist, its form) stays on record as a skipped WORKER entry with its reason. Every outcome is also noted
     * on the entry that found it.
     */
    public void onTeamQuery(String requestId, String query, String rejected) {
        synchronized (this) {
            SearchPlanEntry from = requestId == null ? null : runningEntries.get(requestId);
            if (from == null || blank(query)) {
                return;
            }
            String q = query.replaceAll("\\s+", " ").trim();
            try {
                String outcome;
                if (rejected != null && !rejected.trim().isEmpty()) {
                    outcome = dropWorkerEntry(from, q, rejected.trim());
                } else if (bounded != null || boundedRequests.contains(requestId)) {
                    // a bounded run runs what was announced, and leaves no pending query behind for the next run
                    outcome = dropWorkerEntry(from, q, BOUNDED_RUN);
                } else {
                    outcome = addWorkerEntry(from, q);
                }
                SearchPlanEntry noted = from.withTeamNote(outcome, clock.now());
                if (noted != from) {
                    store.save(noted);
                    runningEntries.put(requestId, noted);
                }
                System.err.println("[search-plan] " + outcome);
            } catch (IOException | CorruptProjectFileException | RuntimeException failed) {
                System.err.println("[search-plan] worker query \"" + q + "\" not recorded: " + failed.getMessage());
                return;
            }
        }
        listener.changed();
        scheduleNext();
    }

    private String addWorkerEntry(SearchPlanEntry from, String query) throws IOException, CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        if (record == null) {
            return "search \"" + query + "\" dropped: no plan";
        }
        Map<String, SearchPlanEntry> entries = store.loadEntries();
        // the nearness is logged when the entry is dispatched; here only the hygiene decides
        String why = hygieneRejection(query, searchedOrPlanned(entries.values()));
        if (why == null) {
            // the same key terms in other words or another order: no new question for the plan
            String same = SameQuestion.earlierAsking(query, entries.values());
            why = same == null ? null : ASKS_THE_SAME + "\"" + same + "\"";
        }
        if (why != null) {
            return dropWorkerEntry(from, query, why);
        }
        String held = heldReason(record, entries, from.getNodeId());
        if (held != null) {
            // one held search per question: the next cycle's planner reads each once
            String same = SameQuestion.earlierHeld(query, entries.values(), from.getNodeId(), record.getCycle());
            if (same != null) {
                return dropWorkerEntry(from, query, ASKS_THE_SAME_HELD + "\"" + same + "\"");
            }
            return holdWorkerEntry(from, query, held);
        }
        SearchPlanEntry added = SearchPlanEntry.submit(newId(), from.getPhase(), from.getNodeId(), from.getNodeLabel(),
                query, SearchPlanEntry.Origin.WORKER, clock.now());
        store.save(added);
        List<String> order = withWorkerEntry(record.getOrder(), entries, added);
        store.saveRecord(record.withOrder(order, record.getPriority()));
        return "search \"" + query + "\" added for \"" + from.getNodeLabel() + "\"";
    }

    /**
     * The plan's order with a new WORKER entry in it.
     * <ol>
     * <li>Every pending BASE entry stays ahead: each node's base query runs before any search a worker added. A live
     * run showed why: the workers reading the hits of the first node's base query added one search after another to
     * that node, each placed before every planned entry, and after 26 minutes three of the four themes had not been
     * searched once.</li>
     * <li>Behind the last pending base query, the node searches still to run (the workers', the planned variants,
     * the queries of later cycles) are shared out by round: every node's next search before any node's search after
     * that. A node's searches since its base query count, so a node that has had many waits while another has had
     * none. Within a node and a round the worker's search comes before the planned one (what the reading found is
     * searched before more of what was planned), and otherwise the order stays as it was.</li>
     * </ol>
     * The user's entries keep their place.
     */
    static List<String> withWorkerEntry(List<String> order, Map<String, SearchPlanEntry> entries,
                                        SearchPlanEntry added) {
        Map<String, SearchPlanEntry> all = new HashMap<String, SearchPlanEntry>(entries);
        all.put(added.getId(), added);
        List<String> out = new ArrayList<String>(order);
        out.add(added.getId());
        int lastBase = -1;
        for (int i = 0; i < out.size(); i++) {
            SearchPlanEntry entry = all.get(out.get(i));
            if (entry != null && entry.getStatus() == SearchPlanEntry.Status.PENDING
                    && entry.getOrigin() == SearchPlanEntry.Origin.BASE) {
                lastBase = i;
            }
        }
        final List<Integer> slots = new ArrayList<Integer>();
        final List<SearchPlanEntry> region = new ArrayList<SearchPlanEntry>();
        for (int i = lastBase + 1; i < out.size(); i++) {
            SearchPlanEntry entry = all.get(out.get(i));
            if (entry != null && entry.getStatus() == SearchPlanEntry.Status.PENDING && sharedOut(entry)) {
                slots.add(i);
                region.add(entry);
            }
        }
        Map<String, Integer> since = new HashMap<String, Integer>();
        for (SearchPlanEntry entry : all.values()) {
            SearchPlanEntry.Status status = entry.getStatus();
            if (sharedOut(entry) && (status == SearchPlanEntry.Status.RUNNING
                    || status == SearchPlanEntry.Status.DONE || status == SearchPlanEntry.Status.FAILED)) {
                increment(since, entry.getNodeId());
            }
        }
        final int[] round = new int[region.size()];
        Map<String, Integer> next = new HashMap<String, Integer>();
        for (boolean workers : new boolean[]{true, false}) {
            for (int k = 0; k < region.size(); k++) {
                SearchPlanEntry entry = region.get(k);
                if ((entry.getOrigin() == SearchPlanEntry.Origin.WORKER) == workers) {
                    round[k] = count(since, entry.getNodeId()) + count(next, entry.getNodeId());
                    increment(next, entry.getNodeId());
                }
            }
        }
        List<Integer> sorted = new ArrayList<Integer>();
        for (int k = 0; k < region.size(); k++) {
            sorted.add(k);
        }
        Collections.sort(sorted, new java.util.Comparator<Integer>() {
            public int compare(Integer a, Integer b) {
                int byRound = Integer.compare(round[a], round[b]);
                if (byRound != 0) {
                    return byRound;
                }
                boolean aWorker = region.get(a).getOrigin() == SearchPlanEntry.Origin.WORKER;
                boolean bWorker = region.get(b).getOrigin() == SearchPlanEntry.Origin.WORKER;
                if (aWorker != bWorker) {
                    return aWorker ? -1 : 1;
                }
                return Integer.compare(a, b);
            }
        });
        for (int k = 0; k < sorted.size(); k++) {
            out.set(slots.get(k), region.get(sorted.get(k)).getId());
        }
        return out;
    }

    /** The searches of a node after its base query: a worker's, a planned variant, a later cycle's. */
    private static boolean sharedOut(SearchPlanEntry entry) {
        SearchPlanEntry.Origin origin = entry.getOrigin();
        return origin == SearchPlanEntry.Origin.WORKER || origin == SearchPlanEntry.Origin.VARIANT
                || origin == SearchPlanEntry.Origin.CYCLE;
    }

    private static void increment(Map<String, Integer> counts, String key) {
        counts.put(key, count(counts, key) + 1);
    }

    private static int count(Map<String, Integer> counts, String key) {
        Integer n = counts.get(key);
        return n == null ? 0 : n.intValue();
    }

    /** A dropped worker query as a skipped WORKER entry with its reason, at the end of the plan. */
    private String dropWorkerEntry(SearchPlanEntry from, String query, String why)
            throws IOException, CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        if (record == null) {
            return "search \"" + query + "\" dropped: no plan";
        }
        long now = clock.now();
        SearchPlanEntry dropped = SearchPlanEntry.submit(newId(), from.getPhase(), from.getNodeId(),
                from.getNodeLabel(), query, SearchPlanEntry.Origin.WORKER, now).skipped(GATE_REJECTED + why, now);
        store.save(dropped);
        List<String> order = new ArrayList<String>(record.getOrder());
        order.add(dropped.getId());
        store.saveRecord(record.withOrder(order, record.getPriority()));
        return "search \"" + query + "\" dropped: " + why;
    }

    /**
     * Why a new worker search of {@code nodeId} waits for the next research cycle, or {@code null} when it may run in
     * this one: the node's searches that ran and those still pending reach its query budget for workers up to this
     * cycle ({@link SearchPlanCoverage.Caps#workerQueriesUpTo}), or its searches of this cycle reach "Queries per
     * node" ({@link #searchesThisCycle}: a node that searched little before takes no more than that in one cycle).
     * No rule for a covered node is needed here: a suggestion comes from a running search of its node, and a node
     * with a search running or waiting is not covered ({@link SearchPlanCoverage.State#COVERED}). Holding a node's
     * suggestions once it merely has its sources would stop every theme after its base query.
     */
    private String heldReason(SearchPlanRecord record, Map<String, SearchPlanEntry> entries, String nodeId) {
        SearchPlanCoverage.NodeCoverage node = SearchPlanCoverage.of(record, entries.values(), caps, sources)
                .get(nodeId);
        if (node == null) {
            return null; // a removed node: the dispatch skips the entry with its own reason
        }
        int pending = 0;
        for (SearchPlanEntry entry : entries.values()) {
            // the user's own searches of the node are no page worker's budget
            if (nodeId.equals(entry.getNodeId()) && entry.getStatus() == SearchPlanEntry.Status.PENDING
                    && entry.getOrigin() != SearchPlanEntry.Origin.USER
                    && entry.getOrigin() != SearchPlanEntry.Origin.PRIORITY) {
                pending++;
            }
        }
        int budget = caps.workerQueriesUpTo(record.getCycle());
        if (node.getQueriesRun() - usersRuns(entries.values(), nodeId) + pending >= budget) {
            return "the node's " + budget + (budget == 1 ? " search" : " searches") + " up to research cycle "
                    + record.getCycle() + " ran or are planned";
        }
        int perCycle = caps.getQueriesPerNode();
        if (searchesThisCycle(entries.values(), nodeId, false) >= perCycle) {
            return "the node's " + perCycle + (perCycle == 1 ? " search" : " searches") + " of research cycle "
                    + record.getCycle() + " ran or are planned";
        }
        return null;
    }

    /**
     * The node's searches of its current research cycle: its planned and worker entries created since its newest
     * planned entry or the plan's latest cycle (a cycle's planned queries share one creation time), not skipped; with
     * {@code startedOnly} only those that run or ran.
     */
    static int searchesThisCycle(Collection<SearchPlanEntry> entries, String nodeId, boolean startedOnly) {
        // a node the planner gave no query this cycle still starts it with the plan's cycle
        long start = SearchPlanProgress.latestCycleAt(entries);
        for (SearchPlanEntry entry : entries) {
            if (nodeId.equals(entry.getNodeId()) && planned(entry.getOrigin())) {
                start = Math.max(start, entry.getCreatedAtMillis());
            }
        }
        int count = 0;
        for (SearchPlanEntry entry : entries) {
            if (!nodeId.equals(entry.getNodeId()) || entry.getCreatedAtMillis() < start
                    || !(planned(entry.getOrigin()) || entry.getOrigin() == SearchPlanEntry.Origin.WORKER)) {
                continue;
            }
            SearchPlanEntry.Status status = entry.getStatus();
            if (status == SearchPlanEntry.Status.RUNNING || status == SearchPlanEntry.Status.DONE
                    || status == SearchPlanEntry.Status.FAILED
                    || (!startedOnly && status == SearchPlanEntry.Status.PENDING)) {
                count++;
            }
        }
        return count;
    }

    /** The node's searches of the user's own and of no node's plan that run or ran: no page worker's budget. */
    static int usersRuns(Collection<SearchPlanEntry> entries, String nodeId) {
        int count = 0;
        for (SearchPlanEntry entry : entries) {
            SearchPlanEntry.Status status = entry.getStatus();
            if (nodeId.equals(entry.getNodeId()) && (entry.getOrigin() == SearchPlanEntry.Origin.USER
                    || entry.getOrigin() == SearchPlanEntry.Origin.PRIORITY)
                    && (status == SearchPlanEntry.Status.RUNNING || status == SearchPlanEntry.Status.DONE
                    || status == SearchPlanEntry.Status.FAILED)) {
                count++;
            }
        }
        return count;
    }

    private static boolean planned(SearchPlanEntry.Origin origin) {
        return origin == SearchPlanEntry.Origin.BASE || origin == SearchPlanEntry.Origin.VARIANT
                || origin == SearchPlanEntry.Origin.CYCLE;
    }

    /** A worker query held for the next research cycle, as a skipped WORKER entry with its reason. */
    private String holdWorkerEntry(SearchPlanEntry from, String query, String why)
            throws IOException, CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        long now = clock.now();
        SearchPlanEntry held = SearchPlanEntry.submit(newId(), from.getPhase(), from.getNodeId(),
                from.getNodeLabel(), query, SearchPlanEntry.Origin.WORKER, now)
                .skipped(heldNote(record.getCycle() + 1, why), now);
        store.save(held);
        List<String> order = new ArrayList<String>(record.getOrder());
        order.add(held.getId());
        store.saveRecord(record.withOrder(order, record.getPriority()));
        return "search \"" + query + "\" held for the next research cycle: " + why;
    }

    /** Whether the planned queries run as team work (each in its own worker browser). */
    private boolean teamOn() {
        return !noWorkerBrowser && team.workers() > 0;
    }

    /**
     * Plan T4: the runtime's report that a page worker of a running query wrote to the orchestrator. The note is
     * kept on the entry, so the next research cycle's planner reads what the team found and missed.
     */
    private void recordTeamNote(String requestId, String note) {
        synchronized (this) {
            SearchPlanEntry entry = requestId == null ? null : runningEntries.get(requestId);
            if (entry == null || note == null || note.trim().isEmpty()) {
                return;
            }
            try {
                SearchPlanEntry noted = entry.withTeamNote(note, clock.now());
                if (noted != entry) {
                    store.save(noted);
                    runningEntries.put(requestId, noted);
                }
            } catch (IOException | RuntimeException failed) {
                System.err.println("[search-plan] team note of " + entry.getId() + " not recorded: "
                        + failed.getMessage());
                return;
            }
        }
        listener.changed();
    }

    public SearchPlanStore store() {
        return store;
    }

    /** Whether the queue runs (an entry may be running or the queue may be waiting for another search). */
    public synchronized boolean isRunning() {
        return running;
    }

    /** Whether a planned query runs right now. */
    public synchronized boolean hasRunningEntry() {
        return !runningEntries.isEmpty();
    }

    /** How many planned queries run right now (the research team runs several at once). */
    public synchronized int runningEntryCount() {
        return runningEntries.size();
    }

    /** The live progress of the plan for the chat's thought bubble; {@code activity} are the team's latest lines. */
    public SearchPlanProgress progress(List<String> activity) {
        int open = 0;
        boolean replan;
        synchronized (this) {
            for (Integer pages : openPages.values()) {
                open += pages == null ? 0 : pages;
            }
            replan = replanning;
        }
        Set<String> only;
        synchronized (this) {
            only = running && bounded != null ? new java.util.LinkedHashSet<String>(bounded) : null;
        }
        SearchPlanRecord record;
        try {
            record = store.loadRecord();
        } catch (CorruptProjectFileException unreadable) {
            record = null;
        }
        return SearchPlanProgress.of(record, store.loadEntries(), caps, open, replan, activity, only);
    }

    /** Whether the queue waits for the planner of the next research cycle. */
    public synchronized boolean isReplanning() {
        return replanning;
    }

    /** Whether the request id belongs to a planned query. */
    public synchronized boolean owns(String requestId) {
        return requestId != null && entryByRequest.containsKey(requestId);
    }

    /** The plan entry of a planned query's request ("" otherwise). */
    public synchronized String entryFor(String requestId) {
        String id = requestId == null ? null : entryByRequest.get(requestId);
        return id == null ? "" : id;
    }

    /** The phase of a planned query's request ("" otherwise). */
    public synchronized String phaseFor(String requestId) {
        String phase = requestId == null ? null : phaseByRequest.get(requestId);
        return phase == null ? "" : phase;
    }

    /** "Run search plan": start or continue the queue. */
    public void run() {
        start(null);
    }

    /**
     * Run only these entries, in the plan's order (the book run's follow-up research): the queue starts no other
     * entry, drops the page workers' queries ({@link #BOUNDED_RUN}) and plans no research cycle; once none of the
     * entries is pending or running it ends with {@link Reason#ENTRIES_DONE}. An entry its phase budget holds back
     * stays pending. A stop ends the bounded run; the next {@link #run()} runs the whole plan again. Asked while a
     * bounded run runs, the entries join it ({@link #run()} then turns it into the whole plan).
     *
     * @return {@code false} when the whole plan runs already: the entries then run in that run by their place; else
     *         {@code true}, also when they joined a running bounded run
     */
    public boolean runOnly(Collection<String> entryIds) {
        return start(new java.util.LinkedHashSet<String>(entryIds == null ? Collections.<String>emptyList()
                : entryIds));
    }

    private boolean start(Set<String> only) {
        synchronized (this) {
            if (running && bounded == null) {
                return false; // the whole plan runs: the entries run in it by their place
            }
            if (running) {
                // a bounded run runs: more entries join it, and "Run search plan" makes it the whole plan (Codex
                // review, PR #297: else they stayed out of it and were reported as held back by the source limit)
                if (only == null) {
                    bounded = null;
                } else {
                    bounded.addAll(only);
                }
            } else {
                running = true;
                bounded = only;
                failedStreak = 0; // a new run gets its own chances
                noWorkerBrowser = false; // and tries the research team again
                waitForTabs = false;
            }
        }
        listener.changed();
        scheduleNext();
        return true;
    }

    /** Whether the queue runs a fixed set of entries ({@link #runOnly}) and no research cycle. */
    public synchronized boolean isBoundedRun() {
        return running && bounded != null;
    }

    /**
     * The entries of the running bounded run ({@link #runOnly}) that are still pending or running, {@code -1} when no
     * bounded run runs: the plan's other pending entries never run in it.
     */
    public synchronized int leftInBoundedRun() {
        if (!running || bounded == null) {
            return -1;
        }
        Map<String, SearchPlanEntry> entries = store.loadEntries();
        int left = 0;
        for (String id : bounded) {
            SearchPlanEntry entry = entries.get(id);
            if (entry != null && (entry.getStatus() == SearchPlanEntry.Status.PENDING
                    || entry.getStatus() == SearchPlanEntry.Status.RUNNING)) {
                left++;
            }
        }
        return left;
    }

    /** "Stop search plan" (and any phase change): cancel the running queries, leave them pending, stop the queue. */
    public void stop() {
        boolean cancel;
        synchronized (this) {
            if (!running && runningEntries.isEmpty()) {
                return;
            }
            running = false;
            bounded = null; // a stop ends a bounded run too: its entries stay pending
            cancel = !runningEntries.isEmpty();
            stopping.addAll(runningEntries.keySet());
            if (replanning) {
                replanning = false;
                replanGeneration++; // a planner answer that arrives later is dropped
            }
        }
        if (cancel) {
            port.cancel();
        }
        listener.changed();
    }

    /** Another acquisition ended: the queue may start its next entry. */
    public void kick() {
        synchronized (this) {
            if ((!running && deferred.isEmpty()) || runningEntries.size() >= slots() || teamStillReading()) {
                return;
            }
        }
        scheduleNext();
    }

    /**
     * Run {@code work} once the running entries have ended, or right away when none runs.
     * @return {@code true} when it was deferred
     */
    public boolean deferUntilEntryEnds(Runnable work) {
        synchronized (this) {
            if (!runningEntries.isEmpty() || !deferred.isEmpty()) {
                deferred.add(work);
                return true;
            }
        }
        work.run();
        return false;
    }

    /** A lifecycle event of a planned query ({@code started|progress|completed|failed}). */
    public void onSearchEvent(String requestId, String subKind, String detail, boolean keywordFallback) {
        if (TEAM_NOTE.equals(subKind)) {
            recordTeamNote(requestId, detail);
            return;
        }
        if (!"completed".equals(subKind) && !"failed".equals(subKind)) {
            return;
        }
        Outcome paused = null;
        SearchPlanEntry recorded;
        synchronized (this) {
            SearchPlanEntry ended = requestId == null ? null : runningEntries.get(requestId);
            if (ended == null) {
                return; // a late event of an entry that already ended
            }
            long now = clock.now();
            SearchPlanEntry entry = ended;
            try {
                // sources accepted before a stop or a failure still count for coverage and caps
                for (String sourceId : sources.acceptedBy(requestId)) {
                    entry = entry.withSource(sourceId, now);
                }
                if ("completed".equals(subKind)) {
                    if (keywordFallback) {
                        entry = entry.withNote(KEYWORD_FALLBACK, now);
                    }
                    entry = entry.done(now);
                    store.save(entry);
                    failedStreak = 0;
                } else if (stopping.contains(requestId)) {
                    backToPending(entry, STOPPED, now);
                } else if (TEAM_TABS_BUSY.equals(detail) && runningEntries.size() > 1) {
                    // the other running searches hold every tab of the team: not a failing engine. The query goes
                    // back to pending and the next search starts when one of them ends and gives its tabs back.
                    System.err.println("[search-plan] every tab of the research team is taken: \""
                            + entry.getQuery() + "\" runs when a search ends");
                    waitForTabs = true;
                    backToPending(entry, WAITS_FOR_TAB, now);
                } else if (NO_WORKER_BROWSER.equals(detail) || TEAM_TABS_BUSY.equals(detail)) {
                    // the chat has no worker browser, or no tab came free although no other search holds one:
                    // the plan goes on one query at a time in the chat browser instead of failing every query
                    System.err.println("[search-plan] no worker browser for the research team: one query at a time");
                    noWorkerBrowser = true;
                    backToPending(entry, NO_TEAM_BROWSER, now);
                } else {
                    String reason = detail == null || detail.isEmpty() ? SEARCH_FAILED_DEFAULT : detail;
                    store.save(entry.failedRun(reason, now));
                    failedStreak++;
                    lastFailure = reason;
                    if (failedStreak >= MAX_CONSECUTIVE_FAILURES && running) {
                        // live run 2026-11-09: Google blocked the search browser after 13 queries and the plan
                        // then burnt 30 queries of three cycles in 2.5 minutes, each failing in 5 s, and called the
                        // result "budget". A failing engine is not a research result: pause, keep the rest pending.
                        running = false;
                        SearchPlanRecord record = store.loadRecord();
                        Map<String, SearchPlanEntry> all = store.loadEntries();
                        if (record != null) {
                            SearchPlanCoverage.Caps c = caps;
                            paused = outcome(record, all, c, SearchPlanCoverage.of(record, all.values(), c, sources),
                                    Reason.SEARCH_FAILED, lastFailure).withGermanDetail(
                                    searchFailureGerman(lastFailure));
                        }
                    }
                }
            } catch (IOException | CorruptProjectFileException | RuntimeException failed) {
                System.err.println("[search-plan] entry " + entry.getId() + " not recorded: " + failed.getMessage());
            }
            // a search that read with tabs of the team gives them back when it ends; one that got none frees nothing
            boolean gotNoTab = "failed".equals(subKind)
                    && (TEAM_TABS_BUSY.equals(detail) || NO_WORKER_BROWSER.equals(detail));
            runningEntries.remove(requestId);
            runningCaps.remove(requestId);
            openPages.remove(requestId);
            stopping.remove(requestId);
            boundedRequests.remove(requestId);
            if (!gotNoTab || runningEntries.isEmpty()) {
                waitForTabs = false; // the tabs of the ended search are free for the next one
            }
            recorded = entry;
        }
        listener.changed();
        try {
            listener.entryEnded(recorded);
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] entry " + recorded.getId() + " end not handled: " + failed.getMessage());
        }
        if (paused != null) {
            finish(paused);
            return;
        }
        scheduleNext();
    }

    /**
     * Release the oldest deferred acquisition, one at a time: the next one waits until this one made acquisition
     * busy and ended again. @return {@code true} when one was released
     */
    private boolean releaseOneDeferred() {
        Runnable work;
        synchronized (this) {
            if (!runningEntries.isEmpty() || deferred.isEmpty() || busy.busy()) {
                return false;
            }
            work = deferred.remove(0);
        }
        try {
            work.run();
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] deferred work failed: " + failed.getMessage());
        }
        return true;
    }

    private void backToPending(SearchPlanEntry entry, String why, long now)
            throws IOException, CorruptProjectFileException {
        if (entry.canRequeue()) {
            store.save(entry.requeued(why, now));
            return;
        }
        // retries spent: a new pending task takes the stopped one's place in the order, and its time: a cycle's
        // planned queries share one creation time, which marks where the cycle starts (searchesThisCycle)
        SearchPlanRecord record = store.loadRecord();
        SearchPlanEntry again = SearchPlanEntry.submit(againId(entry.getId()), entry.getPhase(), entry.getNodeId(),
                entry.getNodeLabel(), entry.getQuery(), entry.getOrigin(), entry.getCreatedAtMillis(), entry.getAim());
        store.save(again);
        store.save(entry.skipped(why, now));
        if (record != null) {
            store.saveRecord(replaceInOrder(record, entry.getId(), again.getId()));
        }
        if (bounded != null && bounded.contains(entry.getId())) {
            bounded.add(again.getId()); // a bounded run runs the replacement of one of its entries too
        }
    }

    private void scheduleNext() {
        executor.execute(new Runnable() {
            public void run() {
                dispatchNext();
            }
        });
    }

    void dispatchNext() {
        if (releaseOneDeferred()) {
            return; // the released acquisition runs first; its end kicks the queue again
        }
        Outcome outcome = null;
        Boolean boundary = null;
        int boundaryGeneration = 0;
        boolean fillMore = false;
        int[] coveredNotice = null;
        Map<String, String> reportLater = java.util.Collections.emptyMap();
        List<SearchPlanEntry> followUpsTurnedAway = new ArrayList<SearchPlanEntry>();
        synchronized (this) {
            if (!running || replanning || busy.busy() || !deferred.isEmpty()
                    || runningEntries.size() >= slots() || teamStillReading()) {
                return; // a busy acquisition calls kick() when it ends; a planner answer re-enters here
            }
            try {
                SearchPlanRecord record = store.loadRecord();
                if (record == null) {
                    running = false;
                    return;
                }
                Map<String, SearchPlanEntry> entries = store.loadEntries();
                SearchPlanCoverage.Caps c = caps;
                SearchPlanEntry next = null;
                Map<String, String> rejectedNow = new LinkedHashMap<String, String>();
                int perQueryCap = c.getSourcesPerNode();
                boolean capReached = false;
                {
                    List<String> ids = new ArrayList<String>(record.getPriority());
                    ids.addAll(record.getOrder());
                    for (String id : ids) {
                        SearchPlanEntry entry = entries.get(id);
                        if (entry == null || entry.getStatus() != SearchPlanEntry.Status.PENDING
                                || (bounded != null && !bounded.contains(id))) {
                            continue;
                        }
                        int phaseUsed = SearchPlanCoverage.phaseSources(entries.values(), entry.getPhase())
                                + reservedSources(entry.getPhase());
                        if (phaseUsed >= c.phaseSourcesFor(record)) {
                            capReached = true; // this entry's phase spent its budget; another phase may not have
                            continue;
                        }
                        Map<String, SearchPlanCoverage.NodeCoverage> coverage =
                                SearchPlanCoverage.of(record, entries.values(), c, sources);
                        SearchPlanCoverage.NodeCoverage node = coverage.get(entry.getNodeId());
                        // the user's entries and the priority entries (the gate comment, a writer's gap) belong to
                        // no node: no coverage or budget applies to them
                        boolean nodeFree = entry.getOrigin() == SearchPlanEntry.Origin.USER
                                || entry.getOrigin() == SearchPlanEntry.Origin.PRIORITY;
                        if (node == null && !nodeFree) {
                            skip(entries, entry, SearchPlanMerger.NODE_REMOVED);
                            continue;
                        }
                        // a search of a theme's further cycle for a primary source: done once the theme read one
                        if (node != null && entry.aimsAtPrimary() && c.needsPrimarySource()
                                && SearchPlanCoverage.coveredWithPrimary(node, check.gapsFor(record), c)) {
                            skip(entries, entry, PRIMARY_FOUND);
                            continue;
                        }
                        if (!usersOwn(entry)) {
                            // the search hygiene: form, repeats and the blacklist, for the seeds, every cycle, the
                            // workers' and the writer's queries alike; only the user's own searches pass unchecked
                            List<String> earlier = searched(entries.values());
                            String why = nearnessAsked.remove(entry.getId())
                                    ? hygieneRejection(entry.getQuery(), earlier)
                                    : rejection(entry.getQuery(), earlier);
                            if (why != null) {
                                skip(entries, entry, GATE_REJECTED + why);
                                rejectedNow.put(entry.getQuery(), why);
                                if (entry.getId().startsWith(BOOK_GAP_PREFIX)) {
                                    followUpsTurnedAway.add(entries.get(entry.getId()));
                                }
                                continue;
                            }
                        }
                        // a page worker's query counts against its node like a planned one: over the budget of the
                        // cycle it is held for the next cycle (its admission already checked; this catches a race)
                        boolean worker = entry.getOrigin() == SearchPlanEntry.Origin.WORKER;
                        if (node != null && !nodeFree) {
                            if (node.getState() == SearchPlanCoverage.State.COVERED) {
                                skip(entries, entry, worker ? heldNote(record.getCycle() + 1, "the node is covered")
                                        : NODE_COVERED);
                                continue;
                            }
                            // running entries are saved as RUNNING and already count in getQueriesRun(); a worker's
                            // search leaves the slots of the mission's publisher queries to those
                            if ((worker ? node.getQueriesRun() - usersRuns(entries.values(), entry.getNodeId())
                                    : node.getQueriesRun()) >= (worker ? c.workerQueriesUpTo(record.getCycle())
                                    : c.queriesUpTo(record.getCycle()))
                                    || (worker && searchesThisCycle(entries.values(), entry.getNodeId(), true)
                                    >= c.getQueriesPerNode())) {
                                // the budget of this cycle
                                skip(entries, entry, worker ? heldNote(record.getCycle() + 1,
                                        "the node's query budget of research cycle " + record.getCycle() + " is spent")
                                        : NODE_BUDGET);
                                continue;
                            }
                        }
                        // Every planned query may add up to the node's source number: the variants are the
                        // node's angles, not spare queries for a base query that came back short.
                        int phaseLeft = c.phaseSourcesFor(record) - phaseUsed;
                        perQueryCap = Math.max(1, Math.min(c.getSourcesPerNode(), phaseLeft));
                        next = entry;
                        break;
                    }
                }
                if (next == null && !runningEntries.isEmpty()) {
                    // nothing more to start now: the running entries end first, then the plan decides how it goes on
                } else if (next == null && bounded != null) {
                    // a bounded run ends with its entries: no gap review, no research cycle
                    running = false;
                    outcome = boundedOutcome(record, entries, bounded);
                    bounded = null;
                } else if (next == null) {
                    // the cycle boundary: the gap review may wait for the shared analysis, so it runs outside the
                    // lock; the queue stays running without an entry meanwhile
                    replanning = true;
                    priorityAtBoundary = false;
                    boundary = Boolean.valueOf(capReached);
                    boundaryGeneration = replanGeneration;
                } else {
                    String requestId = teamOn()
                            ? port.searchAsTeam(next.getQuery(), record.getLanguage(), PLANNED_RANKING,
                                    visitLimit(perQueryCap), perQueryCap, next.getNodeLabel())
                            : port.search(next.getQuery(), record.getLanguage(), PLANNED_RANKING,
                                    visitLimit(perQueryCap), perQueryCap);
                    entryByRequest.put(requestId, next.getId());
                    phaseByRequest.put(requestId, next.getPhase());
                    SearchPlanEntry started = next.started(requestId, clock.now());
                    runningEntries.put(requestId, started);
                    runningCaps.put(requestId, perQueryCap);
                    // a search runs after the plan ended at the bound of deepening (e.g. a bounded follow-up run,
                    // which ends without a cycle check): that end's verdict no longer holds; a run that reaches a
                    // boundary checks again
                    endedThin = false;
                    if (bounded != null) {
                        boundedRequests.add(requestId);
                    }
                    store.save(started);
                    fillMore = runningEntries.size() < slots();
                }
                if (next != null && next.getOrigin() != SearchPlanEntry.Origin.USER
                        && next.getOrigin() != SearchPlanEntry.Origin.PRIORITY) {
                    // a node's search starts: the plan goes on for the open points (a user's or a priority search
                    // of no node, e.g. a follow-up research after the plan, is no sign of that)
                    coveredNotice = coveredNotice(record, entries.values());
                }
                reportLater = rejectedNow;
            } catch (CorruptProjectFileException corrupt) {
                running = false;
                System.err.println("[search-plan] " + corrupt.getMessage());
            } catch (IOException | RuntimeException failed) {
                running = false;
                System.err.println("[search-plan] the queue stopped: " + failed.getMessage());
            }
        }
        reportRejected(reportLater);
        // a follow-up search the hygiene turns away at its start has ended too: its research learns it (e.g. one its
        // source limit held back that the plan reaches only later, review of PR #297)
        endedOutsideTheLock(followUpsTurnedAway);
        if (coveredNotice != null) {
            listener.allNodesCovered(coveredNotice[0], coveredNotice[1]);
        }
        listener.changed();
        if (boundary != null) {
            cycleBoundary(boundaryGeneration, boundary.booleanValue());
        }
        if (outcome != null) {
            finish(outcome);
        }
        if (fillMore) {
            scheduleNext(); // the team has a free worker: start the next planned query beside the running ones
        }
    }

    /**
     * The end of a research cycle: the gap review reads the shared evidence analysis off the queue's executor (it may
     * wait until the analysis holds the material read so far), then the queue plans the next cycle from the coverage and the gaps, or ends
     * the plan with its honest outcome. A stop meanwhile drops the boundary.
     */
    private void cycleBoundary(int generation, boolean capReached) {
        SearchPlanRecord record;
        Map<String, SearchPlanEntry> all;
        synchronized (this) {
            if (generation != replanGeneration || !replanning || !running) {
                return;
            }
            try {
                record = store.loadRecord();
                all = store.loadEntries();
            } catch (CorruptProjectFileException corrupt) {
                running = false;
                replanning = false;
                System.err.println("[search-plan] " + corrupt.getMessage());
                return;
            }
            if (record == null) {
                running = false;
                replanning = false;
                return;
            }
        }
        if (gapReview == GapReview.NONE) {
            planNextCycle(generation, capReached, EvidenceGaps.Gaps.NONE);
            return;
        }
        final SearchPlanRecord reviewed = record;
        final Map<String, SearchPlanEntry> reviewedEntries = all;
        final int gen = generation;
        final boolean cap = capReached;
        Runnable review = new Runnable() {
            public void run() {
                final EvidenceGaps.Gaps gaps = gapReview(reviewed, reviewedEntries.values());
                executor.execute(new Runnable() {
                    public void run() {
                        planNextCycle(gen, cap, gaps);
                    }
                });
            }
        };
        Executor runOn = reviewer;
        if (runOn != null) {
            runOn.execute(review);
        } else {
            Thread thread = new Thread(review, "search-plan-gap-review");
            thread.setDaemon(true);
            thread.start();
        }
    }

    /**
     * The nodes and the plan's sources when every active node has its sources for the first time in this run and the
     * last gap review left none of them open, else {@code null}; the caller tells the user only when a node's search
     * starts, so the plan goes on (the plan's end has its own line).
     */
    private int[] coveredNotice(SearchPlanRecord record, Collection<SearchPlanEntry> entries) {
        if (record == null) {
            return null;
        }
        Map<String, SearchPlanCoverage.NodeCoverage> coverage = SearchPlanCoverage.of(record, entries, caps, sources);
        if (coverage.isEmpty()) {
            return null;
        }
        Map<String, List<String>> gaps = check.gapsFor(record).getEvidenceByNode();
        boolean gap = false;
        for (SearchPlanCoverage.NodeCoverage node : coverage.values()) {
            if (!node.hasItsSources()) {
                allCoveredTold = false; // told again once every node has its sources again
                return null;
            }
            gap |= gaps.get(node.getNodeId()) != null;
        }
        if (gap || allCoveredTold) {
            return null;
        }
        allCoveredTold = true;
        return new int[]{coverage.size(), SearchPlanCoverage.phaseSources(entries, record.getPhase())};
    }

    /**
     * The line that tells the user every node has its sources while the plan goes on, in the session's language:
     * from now on finishing the Sources phase leaves no node without sources. It claims no coverage: whether the
     * evidence of each node is enough is checked at the end of the cycle, and the plan then searches on only for the
     * thin ones or ends. The phase is finished under a stopped plan only (a running plan refuses it), so the line
     * names the stop first.
     */
    public static String allCoveredLine(boolean german, int nodes, int sources) {
        return allCoveredLine(german, nodes, sources, false);
    }

    /**
     * {@link #allCoveredLine(boolean, int, int)} under the primary source rule ({@code primaryRule},
     * {@link SearchPlanCoverage.Caps#needsPrimarySource()}): the plan also searches on for a theme of which no primary
     * source was read.
     */
    public static String allCoveredLine(boolean german, int nodes, int sources, boolean primaryRule) {
        if (primaryRule) {
            if (german) {
                return (nodes == 1 ? "Das Thema hat Quellen, " : "Alle " + nodes + " Themen haben Quellen, ") + sources
                        + (sources == 1 ? " Quelle" : " Quellen") + " gelesen. "
                        + (nodes == 1 ? "Ob die Belege reichen" : "Ob die Belege je Thema reichen")
                        + ", prüft der Suchplan am Ende dieses Zyklus; danach sucht er "
                        + (nodes == 1 ? "nur bei zu dünnen Belegen oder ohne gelesene Primärquelle"
                        : "nur zu Themen mit zu dünnen Belegen oder ohne gelesene Primärquelle")
                        + " weiter oder endet. Wer jetzt abschließen will: /stop-search-plan, dann /finish-sources.";
            }
            return (nodes == 1 ? "The theme has sources, " : "All " + nodes + " themes have sources, ") + sources
                    + (sources == 1 ? " source" : " sources") + " read. "
                    + (nodes == 1 ? "Whether the evidence is enough" : "Whether the evidence per theme is enough")
                    + ", the search plan checks at the end of this research cycle; then it searches on "
                    + (nodes == 1 ? "only if the evidence is thin or no primary source was read"
                    : "only for themes with thin evidence or without a read primary source")
                    + ", or ends. To finish now: /stop-search-plan, then /finish-sources.";
        }
        if (german) {
            return (nodes == 1 ? "Das Thema hat Quellen, " : "Alle " + nodes + " Themen haben Quellen, ") + sources
                    + (sources == 1 ? " Quelle" : " Quellen") + " gelesen. "
                    + (nodes == 1 ? "Ob die Belege reichen" : "Ob die Belege je Thema reichen")
                    + ", prüft der Suchplan am Ende dieses Zyklus; danach sucht er "
                    + (nodes == 1 ? "nur bei zu dünnen Belegen" : "nur zu Themen mit zu dünnen Belegen")
                    + " weiter oder endet. Wer jetzt abschließen will: /stop-search-plan, dann /finish-sources.";
        }
        return (nodes == 1 ? "The theme has sources, " : "All " + nodes + " themes have sources, ") + sources
                + (sources == 1 ? " source" : " sources") + " read. "
                + (nodes == 1 ? "Whether the evidence is enough" : "Whether the evidence per theme is enough")
                + ", the search plan checks at the end of this research cycle; then it searches on "
                + (nodes == 1 ? "only if the evidence is thin" : "only for themes with thin evidence")
                + ", or ends. To finish now: /stop-search-plan, then /finish-sources.";
    }

    /**
     * The line at a cycle boundary at which the plan goes on, in the session's language: what the check of the cycle
     * found, which nodes the next cycle researches and why, and, once every node has its sources and deepening is
     * bounded, which further cycle starts of how many.
     */
    public static String cycleGoesOnLine(boolean german, CycleCheck check) {
        int next = check.getCycle() + 1;
        StringBuilder sb = new StringBuilder();
        if (german) {
            sb.append("Zyklus ").append(check.getCycle()).append(" geprüft: ").append(check.getCovered())
                    .append(" von ").append(check.getNodes()).append(check.getNodes() == 1 ? " Thema" : " Themen")
                    .append(" abgedeckt. Der Suchplan forscht in Zyklus ").append(next).append(" weiter zu: ");
        } else {
            sb.append("Research cycle ").append(check.getCycle()).append(" checked: ").append(check.getCovered())
                    .append(" of ").append(check.getNodes()).append(check.getNodes() == 1 ? " theme" : " themes")
                    .append(" covered. The search plan goes on in cycle ").append(next).append(" for: ");
        }
        int i = 0;
        int primary = 0;
        for (Map.Entry<String, CycleCheck.Kind> node : check.getOpen().entrySet()) {
            boolean thin = node.getValue() == CycleCheck.Kind.THIN_EVIDENCE;
            boolean noPrimary = node.getValue() == CycleCheck.Kind.NO_PRIMARY_SOURCE;
            primary += noPrimary ? 1 : 0;
            sb.append(i++ > 0 ? ", " : "").append(node.getKey()).append(" (")
                    .append(german ? (noPrimary ? "keine Primärquelle gelesen" : thin ? "Belege zu dünn"
                            : "zu wenige Quellen")
                            : (noPrimary ? "no primary source read" : thin ? "thin evidence" : "too few sources"))
                    .append(')');
        }
        sb.append('.');
        boolean onlyPrimary = primary > 0 && primary == check.getOpen().size();
        if (primary > 0) {
            if (german) {
                sb.append(onlyPrimary ? (primary == 1 ? " Diesem Thema fehlt" : " Diesen Themen fehlt")
                        + " eine gelesene Primärquelle (" + PRIMARY_KINDS_GERMAN + "); Zyklus " + next
                        + " sucht einmal gezielt danach."
                        : (primary == 1 ? " Für das Thema" : " Für die Themen") + " ohne gelesene Primärquelle ("
                        + PRIMARY_KINDS_GERMAN + ") sucht Zyklus " + next + " einmal gezielt danach.");
            } else {
                sb.append(onlyPrimary ? (primary == 1 ? " This theme lacks" : " These themes lack")
                        + " a read primary source (" + PRIMARY_KINDS + "); cycle " + next + " searches for one once."
                        : (primary == 1 ? " For the theme" : " For the themes") + " without a read primary source ("
                        + PRIMARY_KINDS + "), cycle " + next + " searches for one once.");
            }
        }
        int done = check.getDeepeningDone();
        int limit = check.getDeepeningLimit();
        // the deepening count speaks of the themes that are thin or lack sources; a search for a primary source is none
        if (!onlyPrimary && done >= 0 && limit >= 0 && done < limit) {
            sb.append(german ? " Vertiefung " : " Deepening ").append(done + 1).append(german ? " von " : " of ")
                    .append(limit).append('.');
        }
        return sb.toString();
    }

    /**
     * The stall criterion at a cycle boundary: counts the cycles in a row that added no new accepted source and
     * answers why the plan stalls once the setting is reached, otherwise {@code null}.
     */
    private String stall(Collection<SearchPlanEntry> entries, SearchPlanCoverage.Caps c) {
        int now = SearchPlanCoverage.phaseSources(entries);
        if (sourcesAtLastBoundary >= 0 && now <= sourcesAtLastBoundary) {
            idleCycles++;
        } else {
            idleCycles = 0;
        }
        sourcesAtLastBoundary = now;
        if (c.getIdleCycles() > 0 && idleCycles >= c.getIdleCycles()) {
            return stallDetail(idleCycles, false);
        }
        return null;
    }

    /** Why the plan stalls: "2 research cycles in a row without a new source", or the same in German. */
    static String stallDetail(int idle, boolean german) {
        if (german) {
            return idle + (idle == 1 ? " Zyklus" : " Zyklen") + " in Folge ohne neue Quelle";
        }
        return idle + (idle == 1 ? " research cycle" : " research cycles") + " in a row without a new source";
    }

    /**
     * Whether every active node is covered ({@link SearchPlanCoverage#covered}: its sources and no finding in the
     * cycle check; with the primary source rule also a read primary source,
     * {@link SearchPlanCoverage#coveredWithPrimary}) at this cycle boundary, none with a search still pending
     * ({@link SearchPlanCoverage#coveredAtBoundary}).
     */
    private static boolean allCovered(SearchPlanRecord record, Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                      EvidenceGaps.Gaps gaps, SearchPlanCoverage.Caps c) {
        for (SearchPlanRecord.Node node : record.getNodes()) {
            if (!node.isActive()) {
                continue;
            }
            if (!SearchPlanCoverage.coveredAtBoundaryWithPrimary(coverage.get(node.getId()), gaps, c)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The themes whose evidence is enough but of which no primary source was read
     * ({@link SearchPlanCoverage#lacksOnlyPrimary}), by node id in concept order: {@code due} for their one further
     * research cycle (not granted yet, or granted at a boundary whose cycle never started), {@code missed} once that
     * cycle ran ({@link #primaryCycleRan}). Nothing under caps without the rule.
     */
    private static void primaryStates(SearchPlanRecord record, Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                      SearchPlanCoverage.Caps c, EvidenceGaps.Gaps gaps, List<String> due,
                                      List<String> missed) {
        if (!c.needsPrimarySource()) {
            return;
        }
        for (SearchPlanRecord.Node node : record.getNodes()) {
            SearchPlanCoverage.NodeCoverage nc = coverage.get(node.getId());
            if (!node.isActive() || nc == null || !SearchPlanCoverage.lacksOnlyPrimary(nc, gaps, c)) {
                continue;
            }
            (primaryCycleRan(record, node.getId()) ? missed : due).add(node.getId());
        }
    }

    /**
     * Whether every active node not covered at this boundary ({@link SearchPlanCoverage#coveredAtBoundaryWithPrimary})
     * is one whose further cycle for a primary source ran and read none: the plan ends on them.
     */
    private static boolean onlyMissedOpen(SearchPlanRecord record,
                                          Map<String, SearchPlanCoverage.NodeCoverage> coverage, EvidenceGaps.Gaps gaps,
                                          SearchPlanCoverage.Caps c, List<String> missed) {
        if (missed.isEmpty()) {
            return false;
        }
        for (SearchPlanRecord.Node node : record.getNodes()) {
            if (node.isActive() && !missed.contains(node.getId())
                    && !SearchPlanCoverage.coveredAtBoundaryWithPrimary(coverage.get(node.getId()), gaps, c)) {
                return false;
            }
        }
        return true;
    }

    /**
     * The record with the further cycle for a primary source granted to each due theme not granted yet, at the
     * boundary of the cycle the plan is in; stored when it changed.
     */
    private SearchPlanRecord grantPrimaryCycles(SearchPlanRecord record, Collection<String> due) {
        SearchPlanRecord granted = record;
        for (String nodeId : due) {
            if (granted.primaryCycleOf(nodeId) == 0) {
                granted = granted.withPrimaryCycle(nodeId, record.getCycle());
            }
        }
        if (granted != record) {
            try {
                store.saveRecord(granted);
            } catch (IOException failed) {
                System.err.println("[search-plan] the further cycle for a primary source not stored: "
                        + failed.getMessage());
            }
        }
        return granted;
    }

    /**
     * The record the planner's answer moves the plan to, with the grant of every theme aimed at
     * ({@link SearchPlanCycles.PrimaryPlan#getAimed()}) that got no admitted search moved to the cycle the record is
     * in: its further cycle did not start (the planner's call failed for it alone, or every query of it was turned
     * away), so it is due again at the next boundary, without a second grant.
     */
    static SearchPlanRecord keepUnstartedGrants(SearchPlanRecord record, SearchPlanCycles.PrimaryPlan primary,
                                                Collection<SearchPlanEntry> admitted) {
        SearchPlanRecord kept = record;
        for (String nodeId : primary.getAimed()) {
            boolean started = false;
            for (SearchPlanEntry entry : admitted) {
                if (nodeId.equals(entry.getNodeId()) && entry.aimsAtPrimary()) {
                    started = true;
                    break;
                }
            }
            int granted = kept.primaryCycleOf(nodeId);
            if (!started && granted > 0 && granted < kept.getCycle()) {
                kept = kept.withPrimaryCycle(nodeId, kept.getCycle());
            }
        }
        return kept;
    }

    /** Whether the entries are there and each searches for a primary source ({@link SearchPlanEntry#aimsAtPrimary}). */
    static boolean allAimAtPrimary(Collection<SearchPlanEntry> entries) {
        if (entries.isEmpty()) {
            return false;
        }
        for (SearchPlanEntry entry : entries) {
            if (!entry.aimsAtPrimary()) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the coverage lists active nodes and every one of them has its sources: from its own searches, or the
     * cycle check found its evidence enough ({@link SearchPlanCoverage#hasItsSources(SearchPlanCoverage.NodeCoverage,
     * EvidenceGaps.Gaps)}).
     */
    private static boolean everyNodeHasItsSources(Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                                  EvidenceGaps.Gaps verdict) {
        if (coverage.isEmpty()) {
            return false;
        }
        for (SearchPlanCoverage.NodeCoverage nc : coverage.values()) {
            if (!SearchPlanCoverage.hasItsSources(nc, verdict)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Keeps on the record since which cycle boundary every active node has its sources
     * ({@link SearchPlanRecord#getSourcedSinceCycle()}): set at the first boundary at which every active node has
     * them, cleared at one at which a node lacks them (a node added or activated). Only a cycle the plan's planner
     * adds moves the record's cycle on, so the user's own searches between two boundaries never count as a further
     * cycle.
     */
    private SearchPlanRecord trackSourced(SearchPlanRecord record,
                                          Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                          EvidenceGaps.Gaps verdict) {
        boolean every = everyNodeHasItsSources(coverage, verdict);
        int since = record.getSourcedSinceCycle();
        SearchPlanRecord tracked = every && since == 0 ? record.withSourcedSinceCycle(record.getCycle())
                : !every && since != 0 ? record.withSourcedSinceCycle(0) : record;
        if (tracked != record) {
            try {
                store.saveRecord(tracked);
            } catch (IOException failed) {
                System.err.println("[search-plan] deepening count not stored: " + failed.getMessage());
            }
        }
        return tracked;
    }

    /** The further research cycles since every node first had its sources, {@code -1} when unset. */
    private static int deepeningDone(SearchPlanRecord record) {
        return record.getSourcedSinceCycle() > 0 ? record.getCycle() - record.getSourcedSinceCycle() : -1;
    }

    /**
     * The bounded deepening: every active node has its sources, the further research cycles since they first had
     * them reached the setting ({@link SearchPlanCoverage.Caps#getDeepeningCycles()}), and the cycle check still finds
     * a node thin. Without the setting (caps built directly) deepening is unbounded, as before.
     */
    private static boolean stayedThin(SearchPlanRecord record, Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                      SearchPlanCoverage.Caps c, EvidenceGaps.Gaps verdict) {
        int limit = c.getDeepeningCycles();
        if (limit < 0 || deepeningDone(record) < limit || !everyNodeHasItsSources(coverage, verdict)) {
            return false;
        }
        for (SearchPlanCoverage.NodeCoverage nc : coverage.values()) {
            if (!SearchPlanCoverage.covered(nc, verdict)) {
                return true;
            }
        }
        return false;
    }

    /**
     * What the last cycle check found for a node that has its sources: its distinct passages against the plan's
     * threshold where that bar alone holds it back ("15 distinct passages, threshold 16"), otherwise the finding
     * itself (the preferred-share bar, an analysis status).
     */
    static String thinDetail(EvidenceGaps.Gaps verdict, String nodeId, CoverageQuality quality) {
        List<String> findings = verdict.getEvidenceByNode().get(nodeId);
        String finding = findings == null || findings.isEmpty() ? "" : findings.get(0);
        int distinct = verdict.getDistinctPassages(nodeId);
        int bar = quality.getMinimumDistinctPassages();
        if (distinct >= 0 && bar > 0 && distinct < bar && verdict.getWeakNodes().contains(nodeId)
                && finding.equals("WEAK: " + quality.weakness(distinct, null))) {
            return distinct + " distinct passages, threshold " + bar;
        }
        return finding;
    }

    /**
     * {@link #thinDetail} in German, from the check's status and counts: "15 verschiedene Passagen, Schwelle 16",
     * "noch keine Passagen", "4 verschiedene Passagen aus 2 Quellen" and so on; every first finding the check writes
     * (the status line of {@link EvidenceGaps}, the WEAK line of {@link CoverageQuality}) has its German form here,
     * never the English one. The figures the check keeps per node come from it, those only the finding holds (all
     * passages of a REDUNDANT node, the share of the preferred sources) from the finding; the publishers to search
     * stay as written.
     */
    static String thinDetailGerman(EvidenceGaps.Gaps verdict, String nodeId, CoverageQuality quality) {
        List<String> findings = verdict.getEvidenceByNode().get(nodeId);
        String finding = findings == null || findings.isEmpty() ? "" : findings.get(0);
        int distinct = verdict.getDistinctPassages(nodeId);
        int bar = quality.getMinimumDistinctPassages();
        int sourceCount = verdict.getSources(nodeId);
        int domainCount = verdict.getDomains(nodeId);
        String passages = distinct < 0 ? "" : count(distinct, "verschiedene Passage", "verschiedene Passagen");
        String fromSources = sourceCount < 0 ? "" : " aus " + count(sourceCount, "Quelle", "Quellen");
        if (finding.startsWith("MISSING")) {
            return "noch keine Passagen";
        }
        if (finding.startsWith("WEAK")) {
            List<String> parts = new ArrayList<String>();
            if (distinct >= 0 && bar > 0 && distinct < bar) {
                parts.add(passages + ", Schwelle " + bar);
            }
            String share = CoverageQuality.preferredShareGerman(finding);
            if (share != null) {
                parts.add(share); // with the publishers to search, as the check wrote them
            } else if (finding.contains("from the preferred sources")) {
                parts.add("zu wenig aus den bevorzugten Quellen");
            }
            return parts.isEmpty() ? passages : String.join("; ", parts);
        }
        if (finding.startsWith("REDUNDANT")) {
            int all = EvidenceGaps.redundantPassages(finding);
            if (all >= 0 && distinct >= 0) {
                return "viel Wiederholung: " + count(all, "Passage", "Passagen") + ", aber nur " + distinct
                        + " verschiedene" + (fromSources.isEmpty() ? "" : "," + fromSources);
            }
            return passages.isEmpty() ? "viel Wiederholung" : passages + fromSources + ", viel Wiederholung";
        }
        if (finding.startsWith("UNCONFIRMED")) {
            String where = sourceCount < 0 ? "aus zu wenigen Quellen" : "nur" + fromSources
                    + (domainCount > 0 ? " auf " + count(domainCount, "Domain", "Domains") : "");
            return (passages.isEmpty() ? where : passages + ", aber " + where)
                    + ": suche weitere Herausgeber, die es bestätigen";
        }
        if (finding.startsWith("ONE_SIDED")) {
            return "nur ein Teil des Themas belegt: suche die Teilthemen, die noch fehlen";
        }
        if (finding.startsWith("THIN")) {
            return passages.isEmpty() ? "zu wenig Material" : passages + fromSources;
        }
        return passages; // the check writes its status line first, so no other finding is read here
    }

    /** "1 Quelle", "2 Quellen". */
    private static String count(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    /** The check of this cycle boundary for the line that says why the plan goes on. */
    static CycleCheck cycleCheck(SearchPlanRecord record, Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                 EvidenceGaps.Gaps verdict, SearchPlanCoverage.Caps c) {
        List<String> due = new ArrayList<String>();
        primaryStates(record, coverage, c, verdict, due, new ArrayList<String>());
        return cycleCheck(record, coverage, verdict, c, false, due);
    }

    /**
     * The check of this cycle boundary: a theme whose further cycle for a primary source the next cycle runs is open
     * for that ({@link CycleCheck.Kind#NO_PRIMARY_SOURCE}); one whose further cycle ran and read none, or whose query
     * budget leaves no search for it, is neither covered nor open.
     *
     * @param onlyDue the next cycle researches the due themes alone (a stall or the bound on deepening ends it for the
     *                others): only they are open
     * @param aimed   the themes the next cycle runs the further cycle for a primary source of
     *                ({@link SearchPlanCycles.PrimaryPlan#getAimed()})
     */
    static CycleCheck cycleCheck(SearchPlanRecord record, Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                 EvidenceGaps.Gaps verdict, SearchPlanCoverage.Caps c, boolean onlyDue,
                                 Collection<String> aimed) {
        Map<String, CycleCheck.Kind> open = new LinkedHashMap<String, CycleCheck.Kind>();
        int covered = 0;
        for (SearchPlanRecord.Node node : record.getNodes()) {
            SearchPlanCoverage.NodeCoverage nc = coverage.get(node.getId());
            if (nc == null) {
                continue;
            }
            if (SearchPlanCoverage.coveredWithPrimary(nc, verdict, c)) {
                covered++;
            } else if (SearchPlanCoverage.lacksOnlyPrimary(nc, verdict, c)) {
                if (aimed != null && aimed.contains(node.getId())) {
                    open.put(node.getLabel(), CycleCheck.Kind.NO_PRIMARY_SOURCE);
                }
            } else if (!onlyDue) {
                // thin: its sources, from its own searches or as the check assigns passages to it
                open.put(node.getLabel(), SearchPlanCoverage.hasItsSources(nc, verdict)
                        ? CycleCheck.Kind.THIN_EVIDENCE : CycleCheck.Kind.FEW_SOURCES);
            }
        }
        return new CycleCheck(record.getCycle(), coverage.size(), covered, open, deepeningDone(record),
                c.getDeepeningCycles());
    }

    /**
     * Tells the listener why the plan goes on at this cycle boundary ({@link Listener#cycleGoesOn}).
     *
     * @param onlyDue the next cycle researches the themes due for a primary source alone
     * @param aimed   the themes the next cycle runs the further cycle for a primary source of
     */
    private void cycleGoesOn(EvidenceGaps.Gaps verdict, boolean onlyDue, Collection<String> aimed) {
        CycleCheck check;
        try {
            SearchPlanRecord record = store.loadRecord();
            if (record == null) {
                return;
            }
            SearchPlanCoverage.Caps c = caps;
            check = cycleCheck(record, SearchPlanCoverage.of(record, store.loadEntries().values(), c, sources),
                    verdict, c, onlyDue, aimed);
        } catch (CorruptProjectFileException | RuntimeException failed) {
            System.err.println("[search-plan] the cycle check could not be told: " + failed.getMessage());
            return;
        }
        if (check.getOpen().isEmpty()) {
            return; // only a node with a search still pending goes on: the check itself found nothing open
        }
        try {
            listener.cycleGoesOn(check);
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] the cycle check could not be told: " + failed.getMessage());
        }
    }

    /** The second half of a cycle boundary, on the queue's executor: the next cycle or the plan's outcome. */
    private void planNextCycle(int generation, boolean capReached, EvidenceGaps.Gaps gaps) {
        SearchPlanRecord record;
        Map<String, SearchPlanEntry> all;
        ConceptQueryPlan.Request nextCycle = null;
        Outcome outcome = null;
        boolean dispatchAgain = false;
        boolean onlyDue = false;
        Collection<String> aimed = Collections.<String>emptySet();
        synchronized (this) {
            if (generation != replanGeneration || !replanning || !running) {
                return; // stopped while the review waited
            }
            try {
                record = store.loadRecord();
                all = store.loadEntries();
                SearchPlanCoverage.Caps c = caps;
                Map<String, SearchPlanCoverage.NodeCoverage> coverage =
                        SearchPlanCoverage.of(record, all.values(), c, sources);
                if (gaps == null || gaps.getAnalysisId().isEmpty()) {
                    // no settled analysis: the source counts decide, the mission's preferred sources still count; a
                    // node an earlier check found enough stays covered (sources only grow), but no finding of that
                    // check decides here, it never saw this cycle's sources (no deepening, no "stayed thin" on it)
                    gaps = sourceGaps(record, coverage).carryingCovered(check.gapsFor(record));
                }
                keepCheck(gaps, record);
                String stall = stall(all.values(), c);
                record = trackSourced(record, coverage, gaps);
                boolean stayedThin = stayedThin(record, coverage, c, gaps);
                boolean cycleCap = !c.allowsCycle(record.getCycle() + 1);
                // the primary source rule: a theme whose evidence is enough but of which no primary source was read
                // gets one further cycle for one (due), once; a stall or the bound on deepening does not take it,
                // the phase cap, the cycle cap and a missing planner do
                List<String> due = new ArrayList<String>();
                List<String> missed = new ArrayList<String>();
                primaryStates(record, coverage, c, gaps, due, missed);
                boolean hard = capReached || replanner == null || cycleCap;
                boolean soft = stall != null || stayedThin;
                // a due theme whose query budget up to the next cycle is spent is not aimed at: no search of it
                // could run (as under a cap, it keeps its marker)
                SearchPlanCycles.PrimaryPlan primary = hard || due.isEmpty() ? SearchPlanCycles.PrimaryPlan.NONE
                        : SearchPlanCycles.primaryPlan(record, all.values(), coverage, c, due, parkedHits(),
                                blacklistNow());
                nextCycle = hard || (soft && primary.isEmpty()) ? null
                        : SearchPlanCycles.nextCycleRequest(record, all.values(), coverage, c, gaps,
                                SearchPlanCycles.missingLines(primary, coverage, gaps), soft);
                replanGaps = gaps;
                replanPrimary = SearchPlanCycles.PrimaryPlan.NONE;
                if (nextCycle != null && !primary.isEmpty()) {
                    record = grantPrimaryCycles(record, primary.getAimed());
                    replanPrimary = primary;
                    onlyDue = soft;
                    aimed = primary.getAimed();
                }
                if (nextCycle == null && priorityAtBoundary) {
                    // a priority entry came while the boundary waited: it runs first, then the boundary comes again
                    priorityAtBoundary = false;
                    replanning = false;
                    dispatchAgain = true;
                } else if (nextCycle == null) {
                    replanning = false;
                    running = false;
                    Reason forced = capReached ? Reason.PHASE_CAP : stayedThin ? Reason.STAYED_THIN : null;
                    if (forced == null && onlyMissedOpen(record, coverage, gaps, c, missed)) {
                        forced = Reason.NO_PRIMARY_SOURCE; // their one further cycle read no primary source
                    } else if (forced == null && stall != null && !allCovered(record, coverage, gaps, c)) {
                        forced = Reason.STALLED;
                    } else if (forced == null && replanner == null && !allCovered(record, coverage, gaps, c)) {
                        forced = Reason.NO_NEW_QUERIES; // no planner: nothing can add a query
                    }
                    outcome = forced == Reason.STALLED
                            ? outcome(record, all, c, coverage, forced, stall).withStall(idleCycles)
                            : outcome(record, all, c, coverage, forced, "");
                }
            } catch (CorruptProjectFileException | RuntimeException failed) {
                replanning = false;
                running = false;
                System.err.println("[search-plan] the cycle boundary failed: " + failed.getMessage());
            }
        }
        endedThin = outcome != null && outcome.getReason() == Reason.STAYED_THIN;
        listener.changed();
        if (nextCycle != null) {
            cycleGoesOn(gaps, onlyDue, aimed);
            startReplan(nextCycle);
        }
        if (outcome != null) {
            finish(outcome);
        }
        if (dispatchAgain) {
            scheduleNext();
        }
    }

    /**
     * The WEAK nodes of the source counts alone ({@link EvidenceGaps#ofSources}), logged like a review and kept as the
     * boundary's decision; {@link EvidenceGaps.Gaps#NONE} without a mission preference or a weak node.
     */
    private EvidenceGaps.Gaps sourceGaps(SearchPlanRecord record,
                                         Map<String, SearchPlanCoverage.NodeCoverage> coverage) {
        EvidenceGaps.Gaps gaps = EvidenceGaps.ofSources(coverage, sources, coverageQuality);
        if (!gaps.getWeakNodes().isEmpty()) {
            StringBuilder line = new StringBuilder("[search-plan] coverage quality cycle ").append(record.getCycle())
                    .append(" (source counts):");
            for (Map.Entry<String, List<String>> gap : gaps.getEvidenceByNode().entrySet()) {
                SearchPlanRecord.Node node = record.node(gap.getKey());
                line.append(" [").append(node == null ? gap.getKey() : node.getLabel()).append(": ")
                        .append(gap.getValue().get(0)).append(']');
            }
            System.err.println(line);
        }
        return gaps;
    }

    /** The sources the running entries of {@code phase} may still add (their caps): reserved, not yet counted. */
    private int reservedSources(String phase) {
        int reserved = 0;
        for (Map.Entry<String, SearchPlanEntry> active : runningEntries.entrySet()) {
            if (active.getValue().getPhase().equals(phase)) {
                Integer cap = runningCaps.get(active.getKey());
                reserved += cap == null ? 0 : cap;
            }
        }
        return reserved;
    }

    /** The parked hits of the workspace ({@link Sources#parked()}); empty when they cannot be read. */
    private List<ParkedHit> parkedHits() {
        try {
            List<ParkedHit> hits = sources.parked();
            return hits == null ? Collections.<ParkedHit>emptyList() : hits;
        } catch (RuntimeException unreadable) {
            System.err.println("[search-plan] parked hits unreadable: " + unreadable.getMessage());
            return Collections.emptyList();
        }
    }

    /** The typed blacklist now ({@link QueryGate#blacklist()}); empty when it cannot be read. */
    private TypedBlacklist blacklistNow() {
        try {
            TypedBlacklist blacklist = gate.blacklist();
            return blacklist == null ? TypedBlacklist.empty() : blacklist;
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] blacklist unavailable: " + failed.getMessage());
            return TypedBlacklist.empty();
        }
    }

    private void finish(Outcome ended) {
        synchronized (this) {
            // the end line speaks for the coverage now; a bounded run's (the follow-up research) says nothing of it
            if (ended.getReason() != Reason.ENTRIES_DONE) {
                allCoveredTold = true;
            }
        }
        Outcome outcome = ended;
        try {
            // the page workers' searches still held when the plan ends are named, never dropped silently
            outcome = ended.withUnsearched(SearchPlanProgress.unsearched(store.loadRecord(),
                    store.loadEntries().values()));
        } catch (CorruptProjectFileException | RuntimeException unreadable) {
            System.err.println("[search-plan] held searches not counted: " + unreadable.getMessage());
        }
        try {
            store.saveOutcome(outcome.report());
        } catch (IOException failed) {
            System.err.println("[search-plan] outcome not stored: " + failed.getMessage());
        }
        listener.finished(outcome);
    }

    /** The gaps of this cycle boundary, logged as the boundary's decision; a failing review plans without gaps. */
    private EvidenceGaps.Gaps gapReview(SearchPlanRecord record, Collection<SearchPlanEntry> entries) {
        List<String> active = new ArrayList<String>();
        for (SearchPlanRecord.Node node : record.getNodes()) {
            if (node.isActive()) {
                active.add(node.getId());
            }
        }
        EvidenceGaps.Gaps gaps;
        try {
            gaps = gapReview.atCycleBoundary(active, entries, coverageQuality);
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] gap review failed: " + failed.getMessage());
            return EvidenceGaps.Gaps.NONE;
        }
        if (gaps == null || gaps.getAnalysisId().isEmpty()) {
            System.err.println("[search-plan] gap review cycle " + record.getCycle()
                    + ": no settled analysis, the last check or the source counts decide");
            return EvidenceGaps.Gaps.NONE;
        }
        StringBuilder line = new StringBuilder("[search-plan] gap review cycle ").append(record.getCycle())
                .append(" analysis ").append(gaps.getAnalysisId()).append(':');
        for (Map.Entry<String, List<String>> gap : gaps.getEvidenceByNode().entrySet()) {
            SearchPlanRecord.Node node = record.node(gap.getKey());
            line.append(" [").append(node == null ? gap.getKey() : node.getLabel()).append(": ")
                    .append(gap.getValue().isEmpty() ? "" : gap.getValue().get(0)).append(']');
        }
        line.append(" covered=").append(gaps.getCoveredNodes().size());
        if (!gaps.getWeakNodes().isEmpty()) {
            line.append(" weak=").append(gaps.getWeakNodes().size());
        }
        for (String topic : gaps.getNewTopics()) {
            line.append(" [new topic: ").append(topic).append(']');
        }
        for (String dropped : gaps.getDropped()) {
            line.append(" [").append(dropped).append(']');
        }
        System.err.println(line);
        return gaps;
    }

    /** Ask the planner for the next cycle; its answer (any thread) is applied on the queue's executor. */
    private void startReplan(final ConceptQueryPlan.Request request) {
        final int generation;
        synchronized (this) {
            generation = replanGeneration;
        }
        final Replanned callback = new Replanned() {
            public void done(final ConceptQueryPlan.Result result) {
                executor.execute(new Runnable() {
                    public void run() {
                        applyReplan(generation, request, result);
                    }
                });
            }
        };
        try {
            replanner.replan(request, callback);
        } catch (RuntimeException failed) {
            System.err.println("[search-plan] re-plan failed: " + failed.getMessage());
            callback.done(null);
        }
    }

    /** The cause a planner note names when its request did not fit the model's context. */
    static final String PLANNER_CONTEXT_CAUSE = "the model's context";
    /** How {@link PlannerFailures#detail()} begins when every failed call did not fit the model's context. */
    static final String PLANNER_CONTEXT_ONLY = "the planner's request did not fit " + PLANNER_CONTEXT_CAUSE;

    /**
     * The model status a failed call's note names, as the planner writes it ("model call failed (TIMEOUT), base query
     * only: ..."): the German detail names the status in German ({@link #callStatusGerman}) and leaves the English
     * text of the note out.
     */
    private static final java.util.regex.Pattern CALL_STATUS =
            java.util.regex.Pattern.compile("^model call failed \\(([A-Z][A-Z0-9_]*)\\)");

    /**
     * A failed model call's status (the runtime's {@code MainModelChatResult.Status}) in German, {@code null} for a
     * status this build does not know: the German detail never shows the bare token.
     */
    static String callStatusGerman(String status) {
        if ("TIMEOUT".equals(status)) {
            return "Zeitüberschreitung";
        }
        if ("PROVIDER_FAILURE".equals(status)) {
            return "Fehler beim Modellanbieter";
        }
        if ("INVALID_RESPONSE".equals(status)) {
            return "ungültige Antwort des Modells";
        }
        return null;
    }

    /** How many nodes the planner answered for in a cycle and for how many it gave no answer, and why. */
    static final class PlannerFailures {
        /** Nodes in the planner's answer: answered (with variants or with nothing new) or failed. */
        final int asked;
        final int failed;
        final int context;
        final int stopped;
        /** Failed model calls ({@link ConceptQueryPlan#FAILURE_CALL}). */
        final int call;
        /** Answers that stayed unusable ({@link ConceptQueryPlan#FAILURE_INVALID}). */
        final int invalid;
        /** Any other error of the planner ({@link ConceptQueryPlan#FAILURE_ERROR} or an unknown kind). */
        final int error;
        /**
         * Unusable answers whose note names the model's context ({@link #PLANNER_CONTEXT_CAUSE}): the planner did not
         * send the repair, it did not fit.
         */
        final int repairContext;
        /**
         * Stopped nodes whose note names the model's context: the stop came when a request (the first or the repair)
         * did not fit.
         */
        final int stoppedContext;
        /** Failed calls whose note names the model's context: the model port refused a call too large for it. */
        final int callContext;
        /** Other errors whose note names the model's context. */
        final int errorContext;
        /** The note of the first failed node, "" when none failed. */
        final String first;
        /** The model statuses of the failed calls in their order, in German ("Zeitüberschreitung"), "" for none. */
        final String callStatus;

        private PlannerFailures(int asked, int failed, int context, int stopped, int call, int invalid, int error,
                                int repairContext, int stoppedContext, int callContext, int errorContext,
                                String first, String callStatus) {
            this.asked = asked;
            this.failed = failed;
            this.context = context;
            this.stopped = stopped;
            this.call = call;
            this.invalid = invalid;
            this.error = error;
            this.repairContext = repairContext;
            this.stoppedContext = stoppedContext;
            this.callContext = callContext;
            this.errorContext = errorContext;
            this.first = first;
            this.callStatus = callStatus;
        }

        static PlannerFailures of(ConceptQueryPlan.Result result) {
            int asked = 0;
            int failed = 0;
            int context = 0;
            int stopped = 0;
            int call = 0;
            int invalid = 0;
            int error = 0;
            int repairContext = 0;
            int stoppedContext = 0;
            int callContext = 0;
            int errorContext = 0;
            String first = "";
            java.util.Set<String> statuses = new java.util.LinkedHashSet<String>();
            if (result != null) {
                for (ConceptQueryPlan.NodePlan plan : result.getNodes()) {
                    asked++;
                    if (plan.isFailed()) {
                        failed++;
                        String failure = plan.getFailure();
                        // the marker the remedy reads in the English detail
                        boolean namesContext = plan.getNote().contains(PLANNER_CONTEXT_CAUSE);
                        if (ConceptQueryPlan.FAILURE_CONTEXT.equals(failure)) {
                            context++;
                        } else if (ConceptQueryPlan.FAILURE_INVALID.equals(failure)) {
                            invalid++;
                            repairContext += namesContext ? 1 : 0;
                        } else if (ConceptQueryPlan.FAILURE_STOPPED.equals(failure)) {
                            stopped++;
                            stoppedContext += namesContext ? 1 : 0;
                        } else if (ConceptQueryPlan.FAILURE_CALL.equals(failure)) {
                            call++;
                            callContext += namesContext ? 1 : 0;
                            java.util.regex.Matcher status = CALL_STATUS.matcher(plan.getNote());
                            String german = status.find() ? callStatusGerman(status.group(1)) : null;
                            if (german != null) {
                                statuses.add(german);
                            }
                        } else {
                            error++;
                            errorContext += namesContext ? 1 : 0;
                        }
                        if (first.isEmpty()) {
                            first = plan.getNote().isEmpty() ? plan.getFailure() : plan.getNote();
                        }
                    }
                }
            }
            return new PlannerFailures(asked, failed, context, stopped, call, invalid, error, repairContext,
                    stoppedContext, callContext, errorContext, first, String.join(", ", statuses));
        }

        /** The planner gave no answer for any node (failed, did not fit, or was stopped). */
        boolean all() {
            return asked > 0 && failed == asked;
        }

        /**
         * The planner's failures, not an exhausted topic, explain a cycle that brought nothing new: every node failed,
         * or the run was stopped for some (a stop says nothing about whether the topic is exhausted).
         */
        boolean explainNothingNew() {
            return all() || stopped > 0;
        }

        /**
         * The outcome detail: "" when no call failed, else how many failed and why, e.g. "the planner's request did
         * not fit the model's context for 7 of 7 nodes (first: request too large ...)". It begins with
         * {@link #PLANNER_CONTEXT_ONLY} exactly when every failure was a request that did not fit.
         */
        String detail() {
            return detail(false);
        }

        /**
         * {@link #detail()} in the session's language. The German detail is a clause with a German phrase per kind of
         * failure, e.g. "der Modellaufruf des Suchplaners scheiterte bei 1 von 5 Themen (Zeitüberschreitung)"; it names
         * a failed call's model status in German and leaves out the planner's English note. Only the English detail
         * chooses the remedy; the German one names the model's context exactly when the English one does (the
         * remedy's marker {@link #PLANNER_CONTEXT_CAUSE}), also when only a note names it: "der Suchplaner gab bei 1
         * von 1 Thema keine brauchbare Antwort, und die Nachbesserung passte nicht in den Kontext des Modells".
         */
        String detail(boolean german) {
            if (failed == 0) {
                return "";
            }
            if (german) {
                return germanDetail(detail(false).contains(PLANNER_CONTEXT_CAUSE));
            }
            String cause;
            if (context == failed) {
                cause = PLANNER_CONTEXT_ONLY;
            } else if (stopped == failed) {
                cause = "planning was stopped";
            } else {
                List<String> parts = new ArrayList<String>();
                if (context > 0) {
                    parts.add(context + " of them did not fit " + PLANNER_CONTEXT_CAUSE);
                }
                if (stopped > 0) {
                    parts.add(stopped + " of them were stopped");
                }
                cause = "the planner's calls failed" + (parts.isEmpty() ? "" : " (" + String.join(", ", parts) + ")");
            }
            String note = first.length() > 300 ? first.substring(0, 299) + "\u2026" : first;
            return cause + " for " + failed + " of " + asked + (asked == 1 ? " node" : " nodes")
                    + (note.isEmpty() ? "" : " (first: " + note + ")");
        }

        /**
         * @param contextNamed whether the English detail names the model's context, so its remedy does: only then the
         *                     notes that name it (a repair or another request that did not fit) get their German
         *                     clause, each with the kind of failure it belongs to
         */
        private String germanDetail(boolean contextNamed) {
            String of = failed + " von " + asked + (asked == 1 ? " Thema" : " Themen");
            String repair = contextNamed ? contextClause(repairContext, invalid, REPAIR_ONE, REPAIR_MANY) : "";
            String stop = contextNamed ? contextClause(stoppedContext, stopped, REQUEST_ONE, REQUEST_MANY) : "";
            String calls = contextNamed ? contextClause(callContext, call, REQUEST_ONE, REQUEST_MANY) : "";
            String errors = contextNamed ? contextClause(errorContext, error, REQUEST_ONE, REQUEST_MANY) : "";
            if (context == failed) {
                return "die Anfrage des Suchplaners passte bei " + of + " nicht in den Kontext des Modells";
            }
            if (stopped == failed) {
                return "die Planung wurde bei " + of + " angehalten" + stop;
            }
            if (call == failed) {
                return (failed == 1 ? "der Modellaufruf des Suchplaners scheiterte bei "
                        : "die Modellaufrufe des Suchplaners scheiterten bei ") + of
                        + (callStatus.isEmpty() ? "" : " (" + callStatus + ")") + calls;
            }
            if (invalid == failed) {
                return "der Suchplaner gab bei " + of + " keine brauchbare Antwort" + repair;
            }
            if (error == failed) {
                return "der Suchplaner scheiterte bei " + of + " an einem unerwarteten Fehler" + errors;
            }
            // several kinds: each with its count and its own context clause (two kinds at least, so at least two
            // failed nodes), so a further request that did not fit is never read as the ones counted before it
            List<String> parts = new ArrayList<String>();
            if (context > 0) {
                parts.add(context + " davon " + (context == 1 ? "passte" : "passten")
                        + " nicht in den Kontext des Modells");
            }
            if (call > 0) {
                parts.add(call + " davon " + (call == 1 ? "scheiterte" : "scheiterten") + " am Modellaufruf"
                        + (callStatus.isEmpty() ? "" : ": " + callStatus) + calls);
            }
            if (invalid > 0) {
                parts.add(invalid + " davon " + (invalid == 1 ? "ergab" : "ergaben") + " keine brauchbare Antwort"
                        + repair);
            }
            if (error > 0) {
                parts.add(error + " davon " + (error == 1 ? "scheiterte" : "scheiterten")
                        + " an einem unerwarteten Fehler" + errors);
            }
            if (stopped > 0) {
                parts.add(stopped + " davon " + (stopped == 1 ? "wurde" : "wurden") + " angehalten" + stop);
            }
            return "die Aufrufe des Suchplaners scheiterten bei " + of + " (" + String.join("; ", parts) + ")";
        }

        /** What did not fit for an unusable answer: its repair, in the singular and the plural. */
        private static final String REPAIR_ONE = "die Nachbesserung";
        private static final String REPAIR_MANY = "die Nachbesserungen";
        /** What did not fit for a node of another kind: a request (the first or the repair). */
        private static final String REQUEST_ONE = "die Anfrage";
        private static final String REQUEST_MANY = "die Anfragen";

        /**
         * The failures of one kind whose note names the model's context, said of that kind: ", und die Nachbesserung
         * passte nicht in den Kontext des Modells" when it was so for all of them (", und die Nachbesserungen passten
         * ..." for several), ", bei 1 von ihnen passte die Nachbesserung ..." for some; "" for none.
         */
        private static String contextClause(int named, int ofKind, String one, String many) {
            if (named == 0) {
                return "";
            }
            if (named == ofKind) {
                return ", und " + (named == 1 ? one + " passte" : many + " passten")
                        + " nicht in den Kontext des Modells";
            }
            return ", bei " + named + " von ihnen " + (named == 1 ? "passte " + one : "passten " + many)
                    + " nicht in den Kontext des Modells";
        }
    }

    /** The planner's answer: new entries and the next cycle, or the honest end of the plan. */
    void applyReplan(int generation, ConceptQueryPlan.Request request, ConceptQueryPlan.Result result) {
        Outcome outcome = null;
        Map<String, String> rejected = new LinkedHashMap<String, String>();
        synchronized (this) {
            if (generation != replanGeneration || !replanning || !running) {
                return; // stopped meanwhile: the answer is dropped, the plan stays where the user left it
            }
            replanning = false;
            try {
                SearchPlanRecord record = store.loadRecord();
                Map<String, SearchPlanEntry> all = store.loadEntries();
                if (record == null) {
                    running = false;
                    return;
                }
                SearchPlanCycles.PrimaryPlan primary = replanPrimary;
                SearchPlanCycles.Result cycle = SearchPlanCycles.apply(record, all.values(), request, result,
                        request.getBlacklist(), ids(), clock.now(), preference, primary);
                // the search hygiene decides which of the planner's new queries may run; the rejected ones stay on
                // record as skipped entries with their reason, also the repeats the cycle itself turned away
                List<SearchPlanEntry> admitted = new ArrayList<SearchPlanEntry>();
                List<SearchPlanEntry> kept = new ArrayList<SearchPlanEntry>();
                long now = clock.now();
                List<String> earlier = searched(all.values());
                for (SearchPlanEntry added : cycle.getAdded()) {
                    String why = rejection(added.getQuery(), earlier);
                    if (why == null) {
                        admitted.add(added);
                        kept.add(added);
                        nearnessAsked.add(added.getId());
                    } else {
                        rejected.put(added.getQuery(), why);
                        kept.add(added.skipped(GATE_REJECTED + why, now));
                    }
                }
                for (SearchPlanEntry turnedAway : cycle.getRejected()) {
                    kept.add(turnedAway);
                    rejected.put(turnedAway.getQuery(), turnedAway.getNote().startsWith(GATE_REJECTED)
                            ? turnedAway.getNote().substring(GATE_REJECTED.length()) : turnedAway.getNote());
                }
                if (admitted.isEmpty() && priorityAtBoundary) {
                    // nothing new from the planner, but a priority entry came while it planned: that runs first,
                    // then the boundary comes again
                    priorityAtBoundary = false;
                    if (!kept.isEmpty()) {
                        store.saveAll(kept);
                        store.saveRecord(keepUnstartedGrants(cycle.getRecord(), primary, admitted));
                    }
                } else if (admitted.isEmpty()) {
                    running = false;
                    if (!kept.isEmpty()) {
                        store.saveAll(kept);
                        store.saveRecord(keepUnstartedGrants(cycle.getRecord(), primary, admitted));
                    }
                    SearchPlanCoverage.Caps c = caps;
                    // the planner answered, but nothing new and admissible came out: the research is exhausted,
                    // unless the planner's calls failed; then the cause is named, not "no admissible new query"
                    PlannerFailures failures = PlannerFailures.of(result);
                    Reason reason = result == null ? Reason.PLANNER_UNAVAILABLE
                            : failures.explainNothingNew() ? Reason.PLANNER_FAILED : Reason.NO_NEW_QUERIES;
                    if (failures.failed > 0) {
                        System.err.println("[search-plan] planner calls failed for " + failures.failed + " of "
                                + failures.asked + " nodes: " + failures.first);
                    }
                    outcome = outcome(record, all, c, SearchPlanCoverage.of(record, all.values(), c, sources),
                            reason, failures.detail()).withGermanDetail(failures.detail(true));
                } else {
                    priorityAtBoundary = false; // the priority entries run before the new cycle's anyway
                    store.saveAll(noteGaps(kept));
                    SearchPlanRecord next = keepUnstartedGrants(cycle.getRecord(), primary, admitted);
                    if (allAimAtPrimary(admitted) && next.getCycle() > record.getCycle()
                            && next.getSourcedSinceCycle() > 0) {
                        // a cycle whose admitted searches all look for primary sources is no further deepening of a
                        // thin theme (also when the planner was asked for one, but nothing of it was admitted)
                        next = next.withSourcedSinceCycle(next.getSourcedSinceCycle() + 1);
                    }
                    store.saveRecord(next);
                }
            } catch (IOException | CorruptProjectFileException | RuntimeException failed) {
                running = false;
                System.err.println("[search-plan] the next cycle could not be stored: " + failed.getMessage());
            }
        }
        reportRejected(rejected);
        listener.changed();
        if (outcome != null) {
            finish(outcome);
        } else if (isRunning()) {
            scheduleNext();
        }
    }

    /**
     * The cycle's new entries, each one planned for a gap carrying that gap and the analysis on its note, so the
     * decision stays traceable: which analysis, which gap, which query.
     */
    private List<SearchPlanEntry> noteGaps(List<SearchPlanEntry> added) {
        EvidenceGaps.Gaps gaps = replanGaps;
        List<SearchPlanEntry> noted = new ArrayList<SearchPlanEntry>();
        long now = clock.now();
        for (SearchPlanEntry entry : added) {
            List<String> gap = gaps.getEvidenceByNode().get(entry.getNodeId());
            if (gap == null || gap.isEmpty()) {
                noted.add(entry);
                continue;
            }
            String note = "gap " + gap.get(0) + " (analysis " + gaps.getAnalysisId() + ")";
            System.err.println("[search-plan] query \"" + entry.getQuery() + "\" for \"" + entry.getNodeLabel()
                    + "\": " + note);
            noted.add(entry.withNote(note, now));
        }
        return noted;
    }

    /** How many ranked hits a planned query visits at most: three per source it may accept, 3 to 20. */
    static int visitLimit(int sourceCap) {
        return Math.max(3, Math.min(20, sourceCap * 3));
    }

    private void skip(Map<String, SearchPlanEntry> entries, SearchPlanEntry entry, String reason) throws IOException {
        SearchPlanEntry skipped = entry.skipped(reason, clock.now());
        store.save(skipped);
        entries.put(skipped.getId(), skipped);
    }

    /** The outcome of the plan as it stands (the gate and the Sources view read the uncovered nodes from it). */
    public Outcome outcome() throws CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        if (record == null) {
            return new Outcome(Reason.COVERED, 0, Collections.<String>emptyList(), 0, 0, 0, 0,
                    Collections.<String>emptyList());
        }
        Map<String, SearchPlanEntry> entries = store.loadEntries();
        SearchPlanCoverage.Caps c = caps;
        boolean capReached = SearchPlanCoverage.phaseSources(entries.values(), record.getPhase())
                >= c.phaseSourcesFor(record);
        Map<String, SearchPlanCoverage.NodeCoverage> coverage = SearchPlanCoverage.of(record, entries.values(), c,
                sources);
        // the plan ended at the bound of deepening: its reason holds while nothing ran since
        boolean thin = endedThin && !isRunning() && stayedThin(record, coverage, c, check.gapsFor(record));
        return outcome(record, entries, c, coverage, capReached ? Reason.PHASE_CAP : thin ? Reason.STAYED_THIN : null)
                .withUnsearched(SearchPlanProgress.unsearched(record, entries.values()));
    }

    /**
     * The outcome of a bounded run: what its entries ran and brought in, one line per entry. Entries still pending
     * (their phase budget held them back) are named in the detail.
     */
    private Outcome boundedOutcome(SearchPlanRecord record, Map<String, SearchPlanEntry> entries, Set<String> ids) {
        int run = 0;
        int pending = 0;
        java.util.Set<String> found = new java.util.LinkedHashSet<String>();
        java.util.Set<String> domains = new java.util.HashSet<String>();
        List<String> lines = new ArrayList<String>();
        for (String id : ids) {
            SearchPlanEntry entry = entries.get(id);
            if (entry == null) {
                continue;
            }
            SearchPlanEntry.Status status = entry.getStatus();
            if (status == SearchPlanEntry.Status.DONE || status == SearchPlanEntry.Status.FAILED) {
                run++;
            } else if (status == SearchPlanEntry.Status.PENDING) {
                pending++;
            }
            for (String sourceId : entry.getAcceptedSourceIds()) {
                found.add(sourceId);
                String domain = sources.of(sourceId);
                if (domain != null && !domain.isEmpty()) {
                    domains.add(domain);
                }
            }
            int count = entry.getAcceptedSourceIds().size();
            lines.add(entry.getQuery() + ": " + status.name().toLowerCase(java.util.Locale.ROOT) + ", " + count
                    + (count == 1 ? " source" : " sources")
                    + (entry.getNote().isEmpty() ? "" : " (" + entry.getNote() + ")"));
        }
        String detail = pending == 0 ? "" : pending + (pending == 1 ? " query stays" : " queries stay")
                + " pending: the source limit of its phase is reached.";
        String german = pending == 0 ? "" : pending + (pending == 1 ? " Suche bleibt" : " Suchen bleiben")
                + " offen: die Quellengrenze ihrer Phase ist erreicht.";
        return new Outcome(Reason.ENTRIES_DONE, 0, Collections.<String>emptyList(), record.getCycle(), run,
                found.size(), domains.size(), lines, detail).withGermanDetail(german);
    }

    /** @param forced the reason when the caller knows it; {@code null} derives COVERED or BUDGET from coverage */
    private Outcome outcome(SearchPlanRecord record, Map<String, SearchPlanEntry> entries,
                            SearchPlanCoverage.Caps c, Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                            Reason forced) {
        return outcome(record, entries, c, coverage, forced, "");
    }

    private Outcome outcome(SearchPlanRecord record, Map<String, SearchPlanEntry> entries,
                            SearchPlanCoverage.Caps c, Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                            Reason forced, String detail) {
        List<String> uncovered = new ArrayList<String>();
        List<String> weak = new ArrayList<String>();
        Map<String, String> thin = new LinkedHashMap<String, String>();
        Map<String, String> thinGerman = new LinkedHashMap<String, String>();
        List<String> unchecked = new ArrayList<String>();
        List<String> noPrimary = new ArrayList<String>();
        // the nodes whose one further cycle for a primary source ran and read none: the plan ends on them
        List<String> missed = new ArrayList<String>();
        List<String> lines = new ArrayList<String>();
        java.util.Set<String> allSources = new java.util.LinkedHashSet<String>();
        java.util.Set<String> allDomains = new java.util.HashSet<String>();
        // one read of the kept check: the whole outcome speaks of the same check
        KeptCheck kept = check;
        EvidenceGaps.Gaps verdict = kept.gapsFor(record);
        List<String> renewed = kept.renewed(record);
        boolean checked = SearchPlanCoverage.checked(verdict);
        for (SearchPlanRecord.Node node : record.getNodes()) {
            SearchPlanCoverage.NodeCoverage nc = coverage.get(node.getId());
            if (nc == null) {
                continue;
            }
            List<String> gap = verdict.getEvidenceByNode().get(node.getId());
            // the one rule: a node with its sources is covered even when searches of it still wait (a stopped plan,
            // the phase cap; the live run of 11 Dec reported its root uncovered with 54 sources behind 77 waiting
            // searches), unless the last cycle check has a finding for it; a node the check finds enough is covered
            // whatever search found its sources
            // with the primary source rule a node is covered only once a primary source of it was read
            boolean covered = SearchPlanCoverage.coveredWithPrimary(nc, verdict, c);
            boolean lacksPrimary = !covered && SearchPlanCoverage.lacksOnlyPrimary(nc, verdict, c);
            if (lacksPrimary) {
                uncovered.add(node.getLabel());
                noPrimary.add(node.getLabel());
                if (primaryCycleRan(record, node.getId()) && !nc.hasSearchesWaiting()) {
                    missed.add(node.getLabel());
                }
            } else if (!covered) {
                uncovered.add(node.getLabel());
                if (verdict.getWeakNodes().contains(node.getId())) {
                    weak.add(node.getLabel());
                }
                if (gap == null && (!checked || renewed.contains(node.getId()))) {
                    // its own searches did not bring its sources, and no check looked at what other searches
                    // brought for it (none ran, only the source counts, or the node was renewed since). A node a
                    // real check passes over (the book's frame is no theme of the analysis) is without sources.
                    unchecked.add(node.getLabel());
                } else if (gap != null && SearchPlanCoverage.hasItsSources(nc, verdict)) {
                    thin.put(node.getLabel(), thinDetail(verdict, node.getId(), coverageQuality));
                    thinGerman.put(node.getLabel(), thinDetailGerman(verdict, node.getId(), coverageQuality));
                } // a node with a finding and without its sources (as the cycle line's "too few sources"): the gate
                  // names it without covering sources and advises searching for it
            }
            allSources.addAll(nc.getSources());
            allDomains.addAll(nc.getDomains());
            lines.add(node.getLabel() + ": " + (covered ? "covered" : lacksPrimary ? "uncovered, no primary source"
                    : weak.contains(node.getLabel()) ? "uncovered, weak evidence" : "uncovered") + " ("
                    + nc.getSources().size()
                    + (nc.getSources().size() == 1 ? " source" : " sources") + " from " + nc.getDomains().size()
                    + (nc.getDomains().size() == 1 ? " domain" : " domains") + ", " + nc.getQueriesRun()
                    + (nc.getQueriesRun() == 1 ? " query" : " queries") + " run"
                    + (nc.getDomains().isEmpty() ? "" : ": " + String.join(", ", nc.getDomains())) + ")"
                    + (gap == null || gap.isEmpty() ? ""
                    : "; analysis " + verdict.getAnalysisId() + ": " + gap.get(0)));
        }
        int run = 0;
        for (SearchPlanEntry entry : entries.values()) {
            if (entry.getStatus() == SearchPlanEntry.Status.DONE || entry.getStatus() == SearchPlanEntry.Status.FAILED) {
                run++;
            }
        }
        // a plan that ended on the nodes whose further cycle read no primary source says so after a restart too: the
        // reason follows from the grants in the record
        Reason reason = forced != null ? forced : uncovered.isEmpty() ? Reason.COVERED
                : missed.containsAll(uncovered) ? Reason.NO_PRIMARY_SOURCE : Reason.BUDGET;
        return new Outcome(reason, coverage.size(), uncovered, record.getCycle(), run, allSources.size(),
                allDomains.size(), lines, detail, weak).withThin(thin, thinGerman, deepeningDone(record))
                .withUnchecked(unchecked, followUpAfterPlan(entries.values()),
                        checked ? checkBefore(entries.values(), kept.at) : CheckBefore.NONE)
                .withNoPrimary(noPrimary);
    }

    /**
     * Whether the node's one further research cycle for a primary source ran: it was granted at an earlier boundary
     * than the one of the cycle the plan is in ({@link SearchPlanRecord#primaryCycleOf}). A grant whose cycle got no
     * admitted search of the node was moved on to that cycle ({@link #keepUnstartedGrants}), so it did not run.
     */
    static boolean primaryCycleRan(SearchPlanRecord record, String nodeId) {
        int granted = record.primaryCycleOf(nodeId);
        return granted > 0 && granted < record.getCycle();
    }

    /**
     * Which searches without a node of their own brought sources after the last cycle check ({@code checkedAt}): the
     * follow-up research of a book run, else another one (a gate comment's search, a writer's gap search, a user's
     * free search). Only a check counts such sources for a node, so what the last one found is from before them.
     */
    static CheckBefore checkBefore(Collection<SearchPlanEntry> entries, long checkedAt) {
        if (followUpSourcesAfter(entries, checkedAt)) {
            return CheckBefore.FOLLOW_UP;
        }
        for (SearchPlanEntry entry : entries) {
            if (entry.getNodeId().isEmpty() && !entry.getId().startsWith(BOOK_GAP_PREFIX)
                    && !entry.getAcceptedSourceIds().isEmpty() && entry.getLastSourceAtMillis() > checkedAt) {
                return CheckBefore.LATER_SEARCHES;
            }
        }
        return CheckBefore.NONE;
    }

    /**
     * Whether the follow-up research of a book run ({@link #BOOK_GAP_PREFIX}) was started after the last search of the
     * plan's own ended: then the plan's searches still pending belong to the plan run before it. A follow-up whose
     * searches were stopped before any ended counts too; a plan search that ends after it (the plan was run again)
     * makes the plan the last word again.
     */
    static boolean followUpAfterPlan(Collection<SearchPlanEntry> entries) {
        long followUp = 0L;
        long plan = 0L;
        for (SearchPlanEntry entry : entries) {
            if (entry.getId().startsWith(BOOK_GAP_PREFIX)) {
                if (entry.getStatus() != SearchPlanEntry.Status.SKIPPED) {
                    // a follow-up dropped before it searched (cancelled while planned, dropped by the user) is none
                    followUp = Math.max(followUp, entry.getCreatedAtMillis());
                }
            } else {
                plan = Math.max(plan, entry.getEndedAtMillis());
            }
        }
        return followUp > 0L && followUp >= plan;
    }

    /** Whether a search of the follow-up research accepted a source after {@code checkedAt}. */
    static boolean followUpSourcesAfter(Collection<SearchPlanEntry> entries, long checkedAt) {
        for (SearchPlanEntry entry : entries) {
            if (entry.getId().startsWith(BOOK_GAP_PREFIX) && !entry.getAcceptedSourceIds().isEmpty()
                    && entry.getLastSourceAtMillis() > checkedAt) {
                return true;
            }
        }
        return false;
    }

    // ---- the user's edits (checklist) --------------------------------------------------------------------

    /**
     * Drop a pending entry (it becomes skipped). A follow-up search ({@link #BOOK_GAP_PREFIX}) the user drops has
     * ended for its research ({@link Listener#entryEnded}), told outside the queue's lock.
     */
    public boolean drop(String entryId) throws IOException, CorruptProjectFileException {
        SearchPlanEntry dropped = dropEntry(entryId, DROPPED_BY_THE_USER);
        endedOutsideTheLock(dropped == null ? Collections.<SearchPlanEntry>emptyList()
                : Collections.singletonList(dropped));
        return dropped != null;
    }

    /**
     * Drop a pending entry with the reason the checklist shows (it becomes skipped). The session's own drops (e.g. the
     * searches of a follow-up research a new one replaces) tell no end: their research ends by itself.
     */
    public synchronized boolean drop(String entryId, String reason) throws IOException, CorruptProjectFileException {
        return dropEntry(entryId, reason) != null;
    }

    private synchronized SearchPlanEntry dropEntry(String entryId, String reason)
            throws IOException, CorruptProjectFileException {
        SearchPlanEntry entry = store.loadEntries().get(entryId);
        if (entry == null || entry.getStatus() != SearchPlanEntry.Status.PENDING) {
            return null;
        }
        SearchPlanEntry dropped = entry.skipped(reason == null || reason.trim().isEmpty() ? DROPPED_BY_THE_USER
                : reason.trim(), clock.now());
        store.save(dropped);
        listener.changed();
        return dropped;
    }

    /**
     * Edit a pending entry's query: the old entry is skipped, a user entry takes its place. The user's edit of a
     * follow-up search ends it for its research ({@link Listener#entryEnded}); the edited query is the user's own.
     */
    public String edit(String entryId, String query) throws IOException, CorruptProjectFileException {
        SearchPlanEntry[] replaced = new SearchPlanEntry[1];
        String id = editEntry(entryId, query, replaced);
        endedOutsideTheLock(replaced[0] == null ? Collections.<SearchPlanEntry>emptyList()
                : Collections.singletonList(replaced[0]));
        return id;
    }

    private synchronized String editEntry(String entryId, String query, SearchPlanEntry[] replaced)
            throws IOException, CorruptProjectFileException {
        SearchPlanEntry entry = store.loadEntries().get(entryId);
        if (entry == null || entry.getStatus() != SearchPlanEntry.Status.PENDING || blank(query)) {
            return null;
        }
        long now = clock.now();
        SearchPlanEntry edited = SearchPlanEntry.submit(newId(), entry.getPhase(), entry.getNodeId(),
                entry.getNodeLabel(), query, SearchPlanEntry.Origin.USER, now);
        store.save(edited);
        SearchPlanEntry old = entry.skipped(EDITED_BY_THE_USER, now);
        store.save(old);
        SearchPlanRecord record = store.loadRecord();
        if (record != null) {
            store.saveRecord(replaceInOrder(record, entryId, edited.getId()));
        }
        listener.changed();
        replaced[0] = old;
        return edited.getId();
    }

    /**
     * Tells {@link Listener#entryEnded} of follow-up searches ({@link #BOOK_GAP_PREFIX}) that ended without running:
     * turned away by the hygiene at their start, dropped or edited by the user. Never under the queue's lock (the
     * session reads the plan back).
     */
    private void endedOutsideTheLock(List<SearchPlanEntry> ended) {
        for (SearchPlanEntry entry : ended) {
            if (entry == null || !entry.getId().startsWith(BOOK_GAP_PREFIX)) {
                continue;
            }
            try {
                listener.entryEnded(entry);
            } catch (RuntimeException failed) {
                System.err.println("[search-plan] entry " + entry.getId() + " end not handled: "
                        + failed.getMessage());
            }
        }
    }

    /** Add a user entry for a node (empty node id: a free entry) at the end of the plan. */
    public synchronized String add(String nodeId, String query) throws IOException, CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        if (record == null || blank(query)) {
            return null;
        }
        SearchPlanRecord.Node node = nodeId == null ? null : record.node(nodeId);
        SearchPlanEntry added = SearchPlanEntry.submit(newId(), record.getPhase(), node == null ? "" : node.getId(),
                node == null ? "" : node.getLabel(), query, SearchPlanEntry.Origin.USER, clock.now());
        store.save(added);
        List<String> order = new ArrayList<String>(record.getOrder());
        order.add(added.getId());
        store.saveRecord(record.withOrder(order, record.getPriority()));
        listener.changed();
        return added.getId();
    }

    /**
     * Plan PR 15: the Sources assistant's {@code request_research}. {@code node} may name a concept node by id or
     * by label (case-insensitive); an unknown or blank node makes a free entry. @return the new entry id, or
     * {@code null} without a plan or with a blank query
     */
    public synchronized String addForNode(String node, String query) throws IOException, CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        if (record == null) {
            return null;
        }
        return add(resolveNode(record, node), query);
    }

    private static String resolveNode(SearchPlanRecord record, String node) {
        String wanted = node == null ? "" : node.trim();
        if (wanted.isEmpty()) {
            return null;
        }
        if (record.node(wanted) != null) {
            return wanted;
        }
        for (SearchPlanRecord.Node candidate : record.getNodes()) {
            if (candidate.getLabel().trim().equalsIgnoreCase(wanted)) {
                return candidate.getId();
            }
        }
        return null;
    }

    /** How many entries the Sources block lists at most (the rest is counted). */
    static final int OVERVIEW_ENTRIES = 15;

    /**
     * Plan PR 15: the Sources block of the assistant's context — coverage per node and the bounded plan in run
     * order. {@code ""} without a plan.
     */
    public String overview() throws CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        if (record == null) {
            return "";
        }
        Map<String, SearchPlanEntry> all = store.loadEntries();
        Map<String, SearchPlanCoverage.NodeCoverage> coverage =
                SearchPlanCoverage.of(record, all.values(), caps, sources);
        StringBuilder sb = new StringBuilder("Search plan coverage per concept node:\n");
        // the one rule of the gate: a node the last cycle check finds enough is covered whatever search found it;
        // with the primary source rule only once a primary source of it was read
        EvidenceGaps.Gaps verdict = check.gapsFor(record);
        for (SearchPlanRecord.Node node : record.getNodes()) {
            SearchPlanCoverage.NodeCoverage nc = coverage.get(node.getId());
            if (nc != null) {
                String state = SearchPlanCoverage.coveredWithPrimary(nc, verdict, caps) ? "covered"
                        : SearchPlanCoverage.lacksOnlyPrimary(nc, verdict, caps)
                        ? "has its sources, but no primary source read (law text, authority, standards body or study)"
                        : verdict.getEvidenceByNode().containsKey(node.getId())
                        && SearchPlanCoverage.hasItsSources(nc, verdict) ? "thin evidence (last cycle check)"
                        : nc.getState().name().toLowerCase(java.util.Locale.ROOT);
                sb.append("- ").append(node.getLabel()).append(": ").append(state).append('\n');
            }
        }
        List<SearchPlanEntry> entries = entriesInOrder();
        int[] counts = new int[SearchPlanEntry.Status.values().length];
        for (SearchPlanEntry entry : entries) {
            counts[entry.getStatus().ordinal()]++;
        }
        sb.append("Search plan entries: ").append(entries.size());
        for (SearchPlanEntry.Status status : SearchPlanEntry.Status.values()) {
            if (counts[status.ordinal()] > 0) {
                sb.append(", ").append(counts[status.ordinal()]).append(' ')
                        .append(status.name().toLowerCase(java.util.Locale.ROOT));
            }
        }
        sb.append(isRunning() ? " (the plan is running)\n" : " (the plan is not running)\n");
        int shown = 0;
        for (SearchPlanEntry entry : entries) {
            if (shown == OVERVIEW_ENTRIES) {
                sb.append("- … ").append(entries.size() - shown).append(" more\n");
                break;
            }
            sb.append("- [").append(entry.getStatus().name().toLowerCase(java.util.Locale.ROOT)).append("] ")
                    .append(entry.getQuery());
            if (!entry.getNodeLabel().isEmpty()) {
                sb.append(" (").append(entry.getNodeLabel()).append(')');
            }
            sb.append('\n');
            shown++;
        }
        return sb.toString().trim();
    }

    /** Add a priority entry (the "Request changes" comment at the gate); it runs first, unchecked. */
    public synchronized String addPriority(String phase, String query) throws IOException, CorruptProjectFileException {
        return addPriority(newId(), phase, query, "");
    }

    /**
     * Add a priority entry under a fixed id (idempotent: an existing id is kept as it is). {@code label} is shown
     * on the checklist, e.g. the comment of "Request changes" at the gate (plan PR 14).
     */
    public synchronized String addPriority(String entryId, String phase, String query, String label)
            throws IOException, CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        if (record == null || blank(query)) {
            return null;
        }
        if (store.loadEntries().containsKey(entryId)) {
            if (!record.getPriority().contains(entryId)) {
                // a replay after a crash between the task and the record write: link the entry again
                List<String> priority = new ArrayList<String>(record.getPriority());
                priority.add(entryId);
                store.saveRecord(record.withOrder(record.getOrder(), priority));
                listener.changed();
            }
            return entryId;
        }
        SearchPlanEntry added = SearchPlanEntry.submit(entryId, phase == null ? record.getPhase() : phase, "",
                label == null ? "" : label, query, SearchPlanEntry.Origin.PRIORITY, clock.now());
        store.save(added);
        List<String> priority = new ArrayList<String>(record.getPriority());
        priority.add(added.getId());
        store.saveRecord(record.withOrder(record.getOrder(), priority));
        priorityAtBoundary |= running && replanning;
        listener.changed();
        return added.getId();
    }

    /** A gate comment as a search query: the first words that fit the query limit. */
    public static String priorityQuery(String comment) {
        String text = comment == null ? "" : comment.replaceAll("\\s+", " ").trim();
        int max = com.aresstack.askai.research.domain.plan.ConceptQueryPlan.MAX_QUERY_LENGTH;
        if (text.length() > max) {
            int cut = text.lastIndexOf(' ', max);
            text = text.substring(0, cut > 0 ? cut : max).trim();
        }
        return text;
    }

    /** Re-run an ended entry: a new pending task for the same node and query right after it. */
    public synchronized String rerun(String entryId) throws IOException, CorruptProjectFileException {
        SearchPlanEntry entry = store.loadEntries().get(entryId);
        SearchPlanRecord record = store.loadRecord();
        if (entry == null || record == null || entry.getStatus() == SearchPlanEntry.Status.PENDING
                || entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
            return null;
        }
        // an explicit re-run is the user's request: coverage and the node budget do not skip it
        SearchPlanEntry again = SearchPlanEntry.submit(againId(entry.getId()), entry.getPhase(), entry.getNodeId(),
                entry.getNodeLabel(), entry.getQuery(), SearchPlanEntry.Origin.USER, clock.now());
        store.save(again);
        List<String> order = new ArrayList<String>(record.getOrder());
        int at = order.indexOf(entryId);
        order.add(at < 0 ? order.size() : at + 1, again.getId());
        store.saveRecord(record.withOrder(order, record.getPriority()));
        listener.changed();
        return again.getId();
    }

    /** "Search everything again". */
    public synchronized int searchAgain() throws IOException, CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        if (record == null) {
            return 0;
        }
        SearchPlanMerger.Result result = SearchPlanMerger.searchAgain(record, store.loadEntries(), ids(),
                clock.now());
        store.saveAll(result.getChanged());
        store.saveRecord(result.getRecord());
        listener.changed();
        return result.getAdded();
    }

    /**
     * How many searches the page workers suggested that the plan dropped as a repeat: the same words as a search
     * searched or planned, or the same key terms in other words ({@link SameQuestion}).
     */
    public int workerRepeatsDropped() {
        int dropped = 0;
        for (SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.WORKER
                    && entry.getStatus() == SearchPlanEntry.Status.SKIPPED
                    && (entry.getNote().startsWith(GATE_REJECTED + ASKS_THE_SAME)
                    || entry.getNote().startsWith(GATE_REJECTED + ASKS_THE_SAME_HELD)
                    || entry.getNote().startsWith(GATE_REJECTED + "repeats the search"))) {
                dropped++;
            }
        }
        return dropped;
    }

    /** How many searches the page workers suggested that wait for the next research cycle ({@link #WORKER_HELD}). */
    public int workerSearchesHeld() {
        try {
            return SearchPlanProgress.held(store.loadRecord(), store.loadEntries().values());
        } catch (CorruptProjectFileException unreadable) {
            return 0;
        }
    }

    /** The note of a page worker's search held for research cycle {@code forCycle}, with the reason. */
    static String heldNote(int forCycle, String why) {
        return WORKER_HELD + forCycle + ": " + why;
    }

    /** The entries in run order (priority first), for the checklist. */
    public List<SearchPlanEntry> entriesInOrder() throws CorruptProjectFileException {
        SearchPlanRecord record = store.loadRecord();
        List<SearchPlanEntry> out = new ArrayList<SearchPlanEntry>();
        if (record == null) {
            return out;
        }
        Map<String, SearchPlanEntry> entries = new LinkedHashMap<String, SearchPlanEntry>(store.loadEntries());
        for (String id : record.getPriority()) {
            SearchPlanEntry e = entries.remove(id);
            if (e != null) {
                out.add(e);
            }
        }
        for (String id : record.getOrder()) {
            SearchPlanEntry e = entries.remove(id);
            if (e != null) {
                out.add(e);
            }
        }
        return out;
    }

    private static SearchPlanRecord replaceInOrder(SearchPlanRecord record, String oldId, String newId) {
        List<String> order = new ArrayList<String>(record.getOrder());
        List<String> priority = new ArrayList<String>(record.getPriority());
        int at = order.indexOf(oldId);
        if (at >= 0) {
            order.add(at + 1, newId);
        } else if ((at = priority.indexOf(oldId)) >= 0) {
            priority.add(at + 1, newId);
        } else {
            order.add(newId);
        }
        return record.withOrder(order, priority);
    }

    static SearchPlanMerger.IdSource ids() {
        return new SearchPlanMerger.IdSource() {
            public String next() {
                return newId();
            }
        };
    }

    /** The prefix of every id the queue makes itself. */
    static final String PLAN_ID_PREFIX = "plan-";
    private static final java.util.regex.Pattern AGAIN_SUFFIX =
            java.util.regex.Pattern.compile("-" + PLAN_ID_PREFIX + "[0-9a-f]{32}$");

    static String newId() {
        return PLAN_ID_PREFIX + java.util.UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * The id of an entry that repeats {@code entryId}: a new plan id, but an entry added under a fixed id (a writer
     * gap's "gap-<section>-...", a gate comment's priority id) keeps that id in front, so the repeat stays
     * attributed to it (a re-run gap search that finds sources still makes its section stale).
     */
    static String againId(String entryId) {
        if (entryId == null || entryId.startsWith(PLAN_ID_PREFIX)) {
            return newId();
        }
        return AGAIN_SUFFIX.matcher(entryId).replaceFirst("") + "-" + newId();
    }

    /**
     * The fixed id an entry repeats ({@link #againId}): a replacement or a re-run of an entry added under a fixed id
     * gives that id, any other entry its own. A follow-up search ({@link #BOOK_GAP_PREFIX}) keeps its recorded id this
     * way when the plan replaced it after its retries.
     */
    public static String repeatedId(String entryId) {
        return entryId == null ? null : AGAIN_SUFFIX.matcher(entryId).replaceFirst("");
    }

    private static boolean blank(String text) {
        return text == null || text.trim().isEmpty();
    }
}
