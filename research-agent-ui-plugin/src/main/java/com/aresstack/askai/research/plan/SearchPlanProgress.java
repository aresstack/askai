package com.aresstack.askai.research.plan;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The live progress of a running search plan as the chat's thought bubble shows it (live run 5, 2026-11-17: Phase 2
 * showed only its divider for minutes). Pure projection of what the queue, its store and the research team already
 * report: plan entries done/open, the running searches, accepted sources, open pages, node coverage, the research
 * cycle, and the team's own lines (worker notes, derived searches, dropped suggestions with their reason). No model
 * call is made for it. Numbers are written without grouping separators.
 */
public final class SearchPlanProgress {

    private final int done;
    private final int total;
    private final List<String> running;
    private final int sources;
    private final int openPages;
    private final int coveredNodes;
    private final int nodes;
    private final int cycle;
    private final int cycles;
    private final boolean replanning;
    private final List<String> activity;
    private final int held;

    private SearchPlanProgress(int done, int total, List<String> running, int sources, int openPages,
                               int coveredNodes, int nodes, int cycle, int cycles, boolean replanning,
                               List<String> activity, int held) {
        this.done = done;
        this.total = total;
        this.running = Collections.unmodifiableList(new ArrayList<String>(running));
        this.sources = sources;
        this.openPages = openPages;
        this.coveredNodes = coveredNodes;
        this.nodes = nodes;
        this.cycle = cycle;
        this.cycles = cycles;
        this.replanning = replanning;
        this.activity = Collections.unmodifiableList(new ArrayList<String>(activity));
        this.held = held;
    }

    /** Whether the entry is a page worker's search held for a later research cycle ({@link SearchPlanQueue#heldNote}). */
    public static boolean isHeld(SearchPlanEntry entry) {
        return entry.getOrigin() == SearchPlanEntry.Origin.WORKER
                && entry.getStatus() == SearchPlanEntry.Status.SKIPPED
                && entry.getNote() != null && entry.getNote().startsWith(SearchPlanQueue.WORKER_HELD);
    }

    /** The research cycle a held entry waits for (its note says it), 0 when unreadable. */
    static int heldFor(SearchPlanEntry entry) {
        String note = entry.getNote();
        int colon = note.indexOf(':', SearchPlanQueue.WORKER_HELD.length());
        try {
            return Integer.parseInt(note.substring(SearchPlanQueue.WORKER_HELD.length(), colon < 0 ? note.length()
                    : colon).trim());
        } catch (RuntimeException unreadable) {
            return 0;
        }
    }

    /** Why a held entry waits: its note without the cycle it waits for. */
    static String heldWhy(SearchPlanEntry entry) {
        String note = entry.getNote();
        int colon = note.indexOf(": ", SearchPlanQueue.WORKER_HELD.length());
        return colon < 0 ? note : note.substring(colon + 2);
    }

    /**
     * Whether the entry is a page worker's suggestion that never ran: held, or dropped for asking what a held one
     * asks. Never "already searched" for a planner.
     */
    static boolean neverRanSuggestion(SearchPlanEntry entry) {
        return isHeld(entry) || (entry.getOrigin() == SearchPlanEntry.Origin.WORKER
                && entry.getStatus() == SearchPlanEntry.Status.SKIPPED && entry.getNote() != null
                && entry.getNote().startsWith(SearchPlanQueue.GATE_REJECTED + SearchPlanQueue.ASKS_THE_SAME_HELD));
    }

    /**
     * The queries that ran, run or wait to run, in a form that compares two spellings of one query: a held search
     * whose query a planner took up or "Search everything again" queued waits no more and is no unrun search.
     */
    static Set<String> ranQueries(java.util.Collection<SearchPlanEntry> entries) {
        Set<String> ran = new HashSet<String>();
        for (SearchPlanEntry entry : entries) {
            SearchPlanEntry.Status status = entry.getStatus();
            if (status == SearchPlanEntry.Status.RUNNING || status == SearchPlanEntry.Status.DONE
                    || status == SearchPlanEntry.Status.FAILED || status == SearchPlanEntry.Status.PENDING) {
                ran.add(key(entry.getQuery()));
            }
        }
        return ran;
    }

    /** Whether the entry's node is still part of the plan (a removed node's held searches wait for nothing). */
    private static boolean activeNode(SearchPlanRecord record, SearchPlanEntry entry) {
        SearchPlanRecord.Node node = record == null ? null : record.node(entry.getNodeId());
        return node != null && node.isActive();
    }

    static String key(String query) {
        return query == null ? "" : query.replaceAll("\\s+", " ").trim().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * Whether the held entry waits for a cycle the plan has not reached ({@code cycle} is the plan's): once the plan
     * moved on, that cycle's planner had it. One whose query ran or is queued meanwhile (the planner took it up,
     * "Search everything again") waits no more.
     */
    static boolean waits(SearchPlanEntry entry, int cycle, Set<String> ran) {
        return isHeld(entry) && heldFor(entry) > cycle && !ran.contains(key(entry.getQuery()));
    }

    /** The page worker searches that wait for the next research cycle, each question once. */
    static int held(SearchPlanRecord record, java.util.Collection<SearchPlanEntry> entries) {
        if (record == null || entries == null) {
            return 0;
        }
        Set<String> ran = ranQueries(entries);
        Set<String> waiting = new HashSet<String>();
        for (SearchPlanEntry entry : entries) {
            if (waits(entry, record.getCycle(), ran) && activeNode(record, entry)) {
                waiting.add(entry.getNodeId() + "\u0000" + key(entry.getQuery()));
            }
        }
        return waiting.size();
    }

    /**
     * The page worker searches that were held and never ran nor wait to run, in whatever cycle, each question once,
     * oldest first: the plan's end and the gate name them, also those of a node the next cycle left alone because it
     * was covered.
     */
    static List<String> unsearched(SearchPlanRecord record, java.util.Collection<SearchPlanEntry> entries) {
        if (record == null || entries == null) {
            return Collections.emptyList();
        }
        Set<String> ran = ranQueries(entries);
        List<SearchPlanEntry> held = new ArrayList<SearchPlanEntry>();
        for (SearchPlanEntry entry : entries) {
            if (isHeld(entry) && activeNode(record, entry) && !ran.contains(key(entry.getQuery()))) {
                held.add(entry);
            }
        }
        Collections.sort(held, new java.util.Comparator<SearchPlanEntry>() {
            public int compare(SearchPlanEntry a, SearchPlanEntry b) {
                return Long.compare(a.getCreatedAtMillis(), b.getCreatedAtMillis());
            }
        });
        Map<String, String> queries = new LinkedHashMap<String, String>();
        for (SearchPlanEntry entry : held) {
            String question = entry.getNodeId() + "\u0000" + key(entry.getQuery());
            if (!queries.containsKey(question)) {
                queries.put(question, entry.getQuery());
            }
        }
        return new ArrayList<String>(queries.values());
    }

    /**
     * When the plan's latest research cycle was planned: the newest creation time of a CYCLE entry (a cycle's
     * planned queries share one), {@link Long#MIN_VALUE} before the first re-plan. Only a lower bound for a node's
     * cycle start ({@link SearchPlanQueue#searchesThisCycle}).
     */
    static long latestCycleAt(java.util.Collection<SearchPlanEntry> entries) {
        long at = Long.MIN_VALUE;
        for (SearchPlanEntry entry : entries) {
            if (entry.getOrigin() == SearchPlanEntry.Origin.CYCLE) {
                at = Math.max(at, entry.getCreatedAtMillis());
            }
        }
        return at;
    }

    /**
     * Projects the plan.
     *
     * @param record     the plan record (nodes, order, cycle); {@code null} gives an empty progress
     * @param entries    the plan entries by id
     * @param caps       the plan caps (cycles, sources per node)
     * @param openPages  the still open pages of the running team searches
     * @param replanning whether the planner of the next cycle runs
     * @param activity   the latest activity lines of the searches and the team, oldest first
     */
    public static SearchPlanProgress of(SearchPlanRecord record, Map<String, SearchPlanEntry> entries,
                                        SearchPlanCoverage.Caps caps, int openPages, boolean replanning,
                                        List<String> activity) {
        return of(record, entries, caps, openPages, replanning, activity, null);
    }

    /**
     * Projects the plan, or with {@code only} the entries of a bounded run ({@link SearchPlanQueue#runOnly}, the
     * follow-up research of a book run): their searches and sources alone, without the nodes, cycles and held
     * searches of the plan, whose other pending entries never run in it.
     */
    public static SearchPlanProgress of(SearchPlanRecord record, Map<String, SearchPlanEntry> entries,
                                        SearchPlanCoverage.Caps caps, int openPages, boolean replanning,
                                        List<String> activity, java.util.Collection<String> only) {
        if (only != null) {
            List<String> runningQueries = new ArrayList<String>();
            int doneCount = 0;
            int totalCount = 0;
            Set<String> accepted = new HashSet<String>();
            for (String id : only) {
                SearchPlanEntry entry = entries == null ? null : entries.get(id);
                if (entry == null || entry.getStatus() == SearchPlanEntry.Status.SKIPPED) {
                    continue;
                }
                totalCount++;
                if (entry.getStatus() == SearchPlanEntry.Status.DONE
                        || entry.getStatus() == SearchPlanEntry.Status.FAILED) {
                    doneCount++;
                } else if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                    runningQueries.add(entry.getQuery());
                }
                accepted.addAll(entry.getAcceptedSourceIds());
            }
            return new SearchPlanProgress(doneCount, totalCount, runningQueries, accepted.size(),
                    Math.max(0, openPages), 0, 0, 0, 0, false,
                    activity == null ? Collections.<String>emptyList() : activity, 0);
        }
        List<String> runningQueries = new ArrayList<String>();
        int doneCount = 0;
        int totalCount = 0;
        Set<String> accepted = new HashSet<String>();
        Map<String, Set<String>> byNode = new LinkedHashMap<String, Set<String>>();
        if (record != null && entries != null) {
            for (String id : record.getOrder()) {
                SearchPlanEntry entry = entries.get(id);
                if (entry == null || entry.getStatus() == SearchPlanEntry.Status.SKIPPED) {
                    continue;
                }
                totalCount++;
                if (entry.getStatus() == SearchPlanEntry.Status.DONE
                        || entry.getStatus() == SearchPlanEntry.Status.FAILED) {
                    doneCount++;
                } else if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                    runningQueries.add(entry.getQuery());
                }
                accepted.addAll(entry.getAcceptedSourceIds());
                Set<String> ofNode = byNode.get(entry.getNodeId());
                if (ofNode == null) {
                    ofNode = new HashSet<String>();
                    byNode.put(entry.getNodeId(), ofNode);
                }
                ofNode.addAll(entry.getAcceptedSourceIds());
            }
        }
        int nodeCount = 0;
        int covered = 0;
        int perNode = caps == null ? 1 : Math.max(1, caps.getSourcesPerNode());
        if (record != null) {
            for (SearchPlanRecord.Node node : record.getNodes()) {
                if (!node.isActive()) {
                    continue;
                }
                nodeCount++;
                Set<String> ofNode = byNode.get(node.getId());
                if (ofNode != null && ofNode.size() >= perNode) {
                    covered++;
                }
            }
        }
        return new SearchPlanProgress(doneCount, totalCount, runningQueries, accepted.size(), Math.max(0, openPages),
                covered, nodeCount, record == null ? 0 : Math.max(1, record.getCycle()),
                caps == null ? 0 : caps.getCycles(), replanning,
                activity == null ? Collections.<String>emptyList() : activity,
                record == null || entries == null ? 0 : held(record, entries.values()));
    }

    /** The bubble title: what runs right now. */
    public String title() {
        return title(false);
    }

    /** The bubble title in German or English. */
    public String title(boolean german) {
        if (german) {
            if (replanning) {
                return "Der Suchplan plant Zyklus " + (cycle + 1) + " …";
            }
            if (running.isEmpty()) {
                return "Quellenphase: wartet auf die nächste Suche …";
            }
            if (running.size() == 1) {
                return "Sucht: " + running.get(0);
            }
            return running.size() + " Suchen laufen parallel";
        }
        if (replanning) {
            return "Planning research cycle " + (cycle + 1) + " …";
        }
        if (running.isEmpty()) {
            return "Sources phase: waiting for the next search …";
        }
        if (running.size() == 1) {
            return "Searching: " + running.get(0);
        }
        return "Searching " + running.size() + " queries in parallel";
    }

    /**
     * The counter line, e.g. "3/12 queries · 17 sources · 4 pages open · 2/5 nodes covered · cycle 1/3", and the
     * page worker searches held for the next cycle when there are any.
     */
    public String counters() {
        return counters(false);
    }

    /** The counter line in German or English ("3/12 Suchen · 17 Quellen · 2/5 Themen mit Quellen · Zyklus 1/3"). */
    public String counters(boolean german) {
        if (german) {
            StringBuilder line = new StringBuilder();
            line.append(done).append('/').append(total).append(" Suchen");
            line.append(" · ").append(sources).append(sources == 1 ? " Quelle" : " Quellen");
            if (openPages > 0) {
                line.append(" · ").append(openPages).append(openPages == 1 ? " Seite offen" : " Seiten offen");
            }
            if (nodes > 0) {
                line.append(" · ").append(coveredNodes).append('/').append(nodes).append(" Themen mit Quellen");
            }
            if (cycles > 0) {
                line.append(" · Zyklus ").append(Math.min(cycle, cycles)).append('/').append(cycles);
            }
            if (held > 0) {
                line.append(" · ").append(held).append(held == 1 ? " Vorschlag" : " Vorschläge")
                        .append(" für den nächsten Zyklus zurückgehalten");
            }
            return line.toString();
        }
        StringBuilder line = new StringBuilder();
        line.append(done).append('/').append(total).append(" queries");
        line.append(" · ").append(sources).append(sources == 1 ? " source" : " sources");
        if (openPages > 0) {
            line.append(" · ").append(openPages).append(openPages == 1 ? " page open" : " pages open");
        }
        if (nodes > 0) {
            line.append(" · ").append(coveredNodes).append('/').append(nodes).append(" nodes covered");
        }
        if (cycles > 0) {
            line.append(" · cycle ").append(Math.min(cycle, cycles)).append('/').append(cycles);
        }
        if (held > 0) {
            line.append(" · ").append(held).append(held == 1 ? " suggestion" : " suggestions")
                    .append(" held for the next cycle");
        }
        return line.toString();
    }

    /** The bubble body: counters, the running queries, then the latest team activity. */
    public String body() {
        return body(false);
    }

    /** The bubble body in German or English; the team's activity lines stay as the team wrote them. */
    public String body(boolean german) {
        StringBuilder text = new StringBuilder(counters(german));
        if (running.size() > 1) {
            for (String query : running) {
                text.append(german ? "\n- Sucht: " : "\n- Searching: ").append(query);
            }
        }
        for (String line : activity) {
            text.append("\n- ").append(line);
        }
        return text.toString();
    }

    public int getDone() {
        return done;
    }

    public int getTotal() {
        return total;
    }

    public int getSources() {
        return sources;
    }

    public int getCoveredNodes() {
        return coveredNodes;
    }

    public int getNodes() {
        return nodes;
    }

    public int getCycle() {
        return cycle;
    }

    public List<String> getRunning() {
        return running;
    }

    /** The page worker searches of this research cycle that wait for the next one. */
    public int getHeld() {
        return held;
    }
}
