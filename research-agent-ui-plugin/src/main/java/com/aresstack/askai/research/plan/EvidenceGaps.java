package com.aresstack.askai.research.plan;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Plan T4 gap review: turns the shared evidence analysis of the material read so far (phase 3's topic analysis, used
 * here as phase 2's consumer) into structured research gaps for the existing query planner. It plans nothing itself
 * and builds no outline: a gap is a concept node whose material is thin, redundant or missing, with what is there and
 * which queries found nothing, or a new topic of the material that lies inside the Weidezaun.
 *
 * <p>No gap is reported while sources still wait for processing: their passages are not in the analysis yet, so a
 * node that looks thin may only be waiting.
 */
public final class EvidenceGaps {

    /**
     * The coverage status of a concept node in the analysis: MISSING, THIN and REDUNDANT ask for more material,
     * UNCONFIRMED for more sources or domains, ONE_SIDED for the sub-topics the material leaves out. WEAK is the
     * search plan's own reading of a node the analysis calls OK ({@link CoverageQuality}): too little distinct
     * material for a chapter, or too little of it from the sources the mission prefers.
     */
    public enum Status { OK, THIN, REDUNDANT, MISSING, UNCONFIRMED, ONE_SIDED, WEAK }

    /** Where a new topic lies against the Weidezaun (scope alignment, separate from the concept alignment). */
    public enum Scope { IN, OUT, UNCLASSIFIED }

    /** One concept node of the analysis. */
    public static final class NodeEvidence {
        final String nodeId;
        final Status status;
        final int passages;
        final int distinctPassages;
        final int sources;
        final int domains;
        final List<String> keyTerms;
        final Map<String, Integer> passagesByDomain;
        /** The node's sources with a primary address ({@link PrimarySources#isPrimaryAddress}); -1 = unknown. */
        final int primarySources;

        public NodeEvidence(String nodeId, Status status, int passages, int distinctPassages, int sources,
                            List<String> keyTerms) {
            this(nodeId, status, passages, distinctPassages, sources, 0, keyTerms);
        }

        public NodeEvidence(String nodeId, Status status, int passages, int distinctPassages, int sources,
                            int domains, List<String> keyTerms) {
            this(nodeId, status, passages, distinctPassages, sources, domains, keyTerms,
                    Collections.<String, Integer>emptyMap());
        }

        /**
         * @param passagesByDomain the node's passages per source domain ("" = unknown), for the share of preferred
         *                         sources ({@link CoverageQuality}); empty when unknown
         */
        public NodeEvidence(String nodeId, Status status, int passages, int distinctPassages, int sources,
                            int domains, List<String> keyTerms, Map<String, Integer> passagesByDomain) {
            this(nodeId, status, passages, distinctPassages, sources, domains, keyTerms, passagesByDomain, -1);
        }

        /**
         * @param primarySources the sources of the node's passages whose address is primary
         *                       ({@link PrimarySources#isPrimaryAddress}); {@code -1} when unknown
         */
        public NodeEvidence(String nodeId, Status status, int passages, int distinctPassages, int sources,
                            int domains, List<String> keyTerms, Map<String, Integer> passagesByDomain,
                            int primarySources) {
            this.primarySources = Math.max(-1, primarySources);
            this.passagesByDomain = passagesByDomain == null ? Collections.<String, Integer>emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(passagesByDomain));
            this.domains = Math.max(0, domains);
            this.nodeId = nodeId == null ? "" : nodeId;
            this.status = status == null ? Status.OK : status;
            this.passages = Math.max(0, passages);
            this.distinctPassages = Math.max(0, distinctPassages);
            this.sources = Math.max(0, sources);
            this.keyTerms = keyTerms == null ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(keyTerms));
        }
    }

    /** One topic of the material that no concept node holds. */
    public static final class NewTopic {
        final String title;
        final List<String> keyTerms;
        final int distinctPassages;
        final Scope scope;
        final String nearestOut;

        public NewTopic(String title, List<String> keyTerms, int distinctPassages, Scope scope, String nearestOut) {
            this.title = title == null ? "" : title.trim();
            this.keyTerms = keyTerms == null ? Collections.<String>emptyList()
                    : Collections.unmodifiableList(new ArrayList<String>(keyTerms));
            this.distinctPassages = Math.max(0, distinctPassages);
            this.scope = scope == null ? Scope.UNCLASSIFIED : scope;
            this.nearestOut = nearestOut == null ? "" : nearestOut.trim();
        }
    }

    /** What the analysis says right now; the session adapts the shared snapshot to it. */
    public interface Analysis {
        /** The snapshot id: a review runs once per snapshot. */
        String id();

        /** {@code true} when no source waits for processing (every accepted source is in the analysis). */
        boolean settled();

        List<NodeEvidence> nodes();

        List<NewTopic> newTopics();
    }

    /** The source of the current analysis; {@code null} when none ran yet or the knowledge capability is off. */
    public interface Source {
        Analysis latest();
    }

    /** The gaps of one analysis. */
    public static final class Gaps {
        public static final Gaps NONE = new Gaps("", Collections.<String, List<String>>emptyMap(),
                Collections.<String>emptyList(), Collections.<String>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList());

        private final String analysisId;
        private final Map<String, List<String>> evidenceByNode;
        private final List<String> newTopics;
        private final List<String> dropped;
        private final List<String> coveredNodes;
        private final List<String> weakNodes;
        private final Map<String, Integer> distinctPassagesByNode;
        /** Per node: the sources and domains of the passages the analysis assigns to it, whatever search found them. */
        private final Map<String, Integer> sourcesByNode;
        private final Map<String, Integer> domainsByNode;
        /** Per node: those of its sources with a primary address ({@link PrimarySources#isPrimaryAddress}). */
        private final Map<String, Integer> primaryByNode;

        Gaps(String analysisId, Map<String, List<String>> evidenceByNode, List<String> newTopics,
             List<String> dropped, List<String> coveredNodes, List<String> weakNodes) {
            this(analysisId, evidenceByNode, newTopics, dropped, coveredNodes, weakNodes,
                    Collections.<String, Integer>emptyMap());
        }

        Gaps(String analysisId, Map<String, List<String>> evidenceByNode, List<String> newTopics,
             List<String> dropped, List<String> coveredNodes, List<String> weakNodes,
             Map<String, Integer> distinctPassagesByNode) {
            this(analysisId, evidenceByNode, newTopics, dropped, coveredNodes, weakNodes, distinctPassagesByNode,
                    Collections.<String, Integer>emptyMap(), Collections.<String, Integer>emptyMap());
        }

        Gaps(String analysisId, Map<String, List<String>> evidenceByNode, List<String> newTopics,
             List<String> dropped, List<String> coveredNodes, List<String> weakNodes,
             Map<String, Integer> distinctPassagesByNode, Map<String, Integer> sourcesByNode,
             Map<String, Integer> domainsByNode) {
            this(analysisId, evidenceByNode, newTopics, dropped, coveredNodes, weakNodes, distinctPassagesByNode,
                    sourcesByNode, domainsByNode, Collections.<String, Integer>emptyMap());
        }

        Gaps(String analysisId, Map<String, List<String>> evidenceByNode, List<String> newTopics,
             List<String> dropped, List<String> coveredNodes, List<String> weakNodes,
             Map<String, Integer> distinctPassagesByNode, Map<String, Integer> sourcesByNode,
             Map<String, Integer> domainsByNode, Map<String, Integer> primaryByNode) {
            this.primaryByNode = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(primaryByNode));
            this.sourcesByNode = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(sourcesByNode));
            this.domainsByNode = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(domainsByNode));
            this.distinctPassagesByNode = Collections.unmodifiableMap(
                    new LinkedHashMap<String, Integer>(distinctPassagesByNode));
            this.coveredNodes = Collections.unmodifiableList(new ArrayList<String>(coveredNodes));
            this.weakNodes = Collections.unmodifiableList(new ArrayList<String>(weakNodes));
            this.analysisId = analysisId;
            this.evidenceByNode = Collections.unmodifiableMap(new LinkedHashMap<String, List<String>>(evidenceByNode));
            this.newTopics = Collections.unmodifiableList(new ArrayList<String>(newTopics));
            this.dropped = Collections.unmodifiableList(new ArrayList<String>(dropped));
        }

        public String getAnalysisId() {
            return analysisId;
        }

        /**
         * The same check with nothing on {@code nodeIds}: no finding, no coverage, no counts. A node renewed since the
         * check (new, activated again or given a new base query) is a theme the check never looked at.
         */
        public Gaps without(java.util.Collection<String> nodeIds) {
            if (nodeIds == null || nodeIds.isEmpty() || this == NONE) {
                return this;
            }
            Map<String, List<String>> evidence = new LinkedHashMap<String, List<String>>(evidenceByNode);
            Map<String, Integer> distinct = new LinkedHashMap<String, Integer>(distinctPassagesByNode);
            Map<String, Integer> sources = new LinkedHashMap<String, Integer>(sourcesByNode);
            Map<String, Integer> domains = new LinkedHashMap<String, Integer>(domainsByNode);
            Map<String, Integer> primary = new LinkedHashMap<String, Integer>(primaryByNode);
            List<String> covered = new ArrayList<String>(coveredNodes);
            List<String> weak = new ArrayList<String>(weakNodes);
            for (String id : nodeIds) {
                evidence.remove(id);
                distinct.remove(id);
                sources.remove(id);
                domains.remove(id);
                primary.remove(id);
                covered.remove(id);
                weak.remove(id);
            }
            return new Gaps(analysisId, evidence, newTopics, dropped, covered, weak, distinct, sources, domains,
                    primary);
        }

        /**
         * This verdict of the source counts carrying the nodes an earlier check covered (and that have no finding
         * here): a boundary without a settled analysis forgets no node a check found enough, and makes no finding of
         * that check its own (it did not see this cycle's sources). It also carries every primary count of that check
         * this verdict has none of ({@link #getPrimarySources}), whether the node is carried or not: sources only
         * grow, so a primary source the check assigned a node stays read. {@code this} when nothing is carried.
         */
        public Gaps carryingCovered(Gaps earlier) {
            if (earlier == null || earlier.coveredNodes.isEmpty() && earlier.primaryByNode.isEmpty()) {
                return this;
            }
            List<String> covered = new ArrayList<String>(coveredNodes);
            Map<String, Integer> sources = new LinkedHashMap<String, Integer>(sourcesByNode);
            Map<String, Integer> domains = new LinkedHashMap<String, Integer>(domainsByNode);
            Map<String, Integer> primary = new LinkedHashMap<String, Integer>(primaryByNode);
            for (String id : earlier.coveredNodes) {
                if (!evidenceByNode.containsKey(id) && !covered.contains(id)) {
                    covered.add(id);
                    if (earlier.getSources(id) >= 0) {
                        sources.put(id, earlier.getSources(id));
                    }
                    if (earlier.getDomains(id) >= 0) {
                        domains.put(id, earlier.getDomains(id));
                    }
                }
            }
            for (Map.Entry<String, Integer> count : earlier.primaryByNode.entrySet()) {
                if (count.getValue() >= 0 && !primary.containsKey(count.getKey())) {
                    primary.put(count.getKey(), count.getValue());
                }
            }
            return new Gaps(SOURCE_COUNTS, evidenceByNode, Collections.<String>emptyList(),
                    Collections.<String>emptyList(), covered, weakNodes, distinctPassagesByNode, sources, domains,
                    primary);
        }

        /** Per gap node: the findings for the planner (status, what is there, what found nothing). */
        public Map<String, List<String>> getEvidenceByNode() {
            return evidenceByNode;
        }

        /** The new topics inside the Weidezaun, as "title: key terms". */
        public List<String> getNewTopics() {
            return newTopics;
        }

        /** The new topics left out, each with its reason ("outside scope …", "blacklist …"). */
        public List<String> getDropped() {
            return dropped;
        }

        /** The active nodes the analysis finds well covered (status OK): not deepened for now. */
        public List<String> getCoveredNodes() {
            return coveredNodes;
        }

        /**
         * The gap nodes the analysis calls OK but the search plan's own bar ({@link CoverageQuality}) finds weak:
         * too little distinct material or too little from the preferred sources. Each one is also in
         * {@link #getEvidenceByNode()}.
         */
        public List<String> getWeakNodes() {
            return weakNodes;
        }

        /**
         * The node's distinct passages in the analysis ({@link NodeEvidence}), {@code -1} when unknown: a node the
         * analysis does not list, or gaps read from the source counts alone ({@link #ofSources}).
         */
        public int getDistinctPassages(String nodeId) {
            Integer distinct = distinctPassagesByNode.get(nodeId);
            return distinct == null ? -1 : distinct.intValue();
        }

        /**
         * The sources of the passages the analysis assigns to the node, whatever search found them; {@code -1} when
         * unknown (a node the analysis does not list, or gaps read from the source counts alone).
         */
        public int getSources(String nodeId) {
            Integer n = sourcesByNode.get(nodeId);
            return n == null ? -1 : n.intValue();
        }

        /** The domains of those sources ({@link #getSources}); {@code -1} when unknown. */
        public int getDomains(String nodeId) {
            Integer n = domainsByNode.get(nodeId);
            return n == null ? -1 : n.intValue();
        }

        /**
         * Those sources ({@link #getSources}) whose address is primary ({@link PrimarySources#isPrimaryAddress});
         * {@code -1} when unknown (a check written before it was counted, or the source counts alone).
         */
        public int getPrimarySources(String nodeId) {
            Integer n = primaryByNode.get(nodeId);
            return n == null ? -1 : n.intValue();
        }

        public boolean isEmpty() {
            return evidenceByNode.isEmpty() && newTopics.isEmpty();
        }

        /** The gaps as JSON, to keep the last cycle check across a restart ({@link #fromJson}). */
        String toJson() {
            com.google.gson.JsonObject root = new com.google.gson.JsonObject();
            root.addProperty("analysisId", analysisId);
            com.google.gson.JsonObject findings = new com.google.gson.JsonObject();
            for (Map.Entry<String, List<String>> node : evidenceByNode.entrySet()) {
                findings.add(node.getKey(), strings(node.getValue()));
            }
            root.add("evidenceByNode", findings);
            root.add("newTopics", strings(newTopics));
            root.add("dropped", strings(dropped));
            root.add("coveredNodes", strings(coveredNodes));
            root.add("weakNodes", strings(weakNodes));
            root.add("distinctPassagesByNode", counts(distinctPassagesByNode));
            root.add("sourcesByNode", counts(sourcesByNode));
            root.add("domainsByNode", counts(domainsByNode));
            if (!primaryByNode.isEmpty()) {
                root.add("primarySourcesByNode", counts(primaryByNode));
            }
            return new com.google.gson.GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root)
                    + "\n";
        }

        /** The gaps {@link #toJson} wrote; a missing field reads as empty. */
        static Gaps fromJson(com.google.gson.JsonObject root) {
            String id = root.has("analysisId") ? root.get("analysisId").getAsString() : "";
            Map<String, List<String>> findings = new LinkedHashMap<String, List<String>>();
            if (root.has("evidenceByNode")) {
                for (Map.Entry<String, com.google.gson.JsonElement> node
                        : root.getAsJsonObject("evidenceByNode").entrySet()) {
                    findings.put(node.getKey(), strings(node.getValue().getAsJsonArray()));
                }
            }
            return new Gaps(id, findings, list(root, "newTopics"), list(root, "dropped"), list(root, "coveredNodes"),
                    list(root, "weakNodes"), map(root, "distinctPassagesByNode"), map(root, "sourcesByNode"),
                    map(root, "domainsByNode"), map(root, "primarySourcesByNode"));
        }

        private static com.google.gson.JsonArray strings(List<String> values) {
            com.google.gson.JsonArray array = new com.google.gson.JsonArray();
            for (String value : values) {
                array.add(value);
            }
            return array;
        }

        private static List<String> strings(com.google.gson.JsonArray array) {
            List<String> values = new ArrayList<String>();
            for (com.google.gson.JsonElement value : array) {
                values.add(value.getAsString());
            }
            return values;
        }

        private static com.google.gson.JsonObject counts(Map<String, Integer> values) {
            com.google.gson.JsonObject object = new com.google.gson.JsonObject();
            for (Map.Entry<String, Integer> value : values.entrySet()) {
                object.addProperty(value.getKey(), value.getValue());
            }
            return object;
        }

        private static List<String> list(com.google.gson.JsonObject root, String field) {
            return root.has(field) ? strings(root.getAsJsonArray(field)) : new ArrayList<String>();
        }

        private static Map<String, Integer> map(com.google.gson.JsonObject root, String field) {
            Map<String, Integer> values = new LinkedHashMap<String, Integer>();
            if (root.has(field)) {
                for (Map.Entry<String, com.google.gson.JsonElement> value : root.getAsJsonObject(field).entrySet()) {
                    values.put(value.getKey(), value.getValue().getAsInt());
                }
            }
            return values;
        }
    }

    private EvidenceGaps() {
    }

    /**
     * @param analysis    the current analysis, or {@code null}
     * @param activeNodes the ids of the plan's active concept nodes; nodes outside are ignored
     * @param entries     the plan entries (the queries that found nothing are named per node)
     * @param blacklist   the typed blacklist terms; a new topic that names one is dropped
     * @param maxTopics   the most new topics handed on (setting), the ones with the most distinct material first
     * @param maxFailed   the most queries that found nothing named per node (setting)
     */
    public static Gaps of(Analysis analysis, Collection<String> activeNodes, Collection<SearchPlanEntry> entries,
                          List<String> blacklist, int maxTopics, int maxFailed) {
        return of(analysis, activeNodes, entries, blacklist, maxTopics, maxFailed, CoverageQuality.OFF);
    }

    /**
     * Like {@link #of(Analysis, Collection, Collection, List, int, int)}, and a node the analysis calls OK is a gap
     * too when it misses the search plan's own bar ({@link CoverageQuality}): status WEAK, with the reason for the
     * planner (too few distinct passages, too few passages from the preferred sources and which ones to search).
     */
    public static Gaps of(Analysis analysis, Collection<String> activeNodes, Collection<SearchPlanEntry> entries,
                          List<String> blacklist, int maxTopics, int maxFailed, CoverageQuality quality) {
        if (analysis == null || !analysis.settled()) {
            return Gaps.NONE;
        }
        CoverageQuality bar = quality == null ? CoverageQuality.OFF : quality;
        Map<String, List<String>> byNode = new LinkedHashMap<String, List<String>>();
        List<String> covered = new ArrayList<String>();
        List<String> weak = new ArrayList<String>();
        Map<String, Integer> distinct = new LinkedHashMap<String, Integer>();
        Map<String, Integer> sourceCounts = new LinkedHashMap<String, Integer>();
        Map<String, Integer> domainCounts = new LinkedHashMap<String, Integer>();
        Map<String, Integer> primaryCounts = new LinkedHashMap<String, Integer>();
        for (NodeEvidence node : analysis.nodes()) {
            if (!activeNodes.contains(node.nodeId)) {
                continue;
            }
            distinct.put(node.nodeId, node.distinctPassages);
            sourceCounts.put(node.nodeId, node.sources);
            domainCounts.put(node.nodeId, node.domains);
            if (node.primarySources >= 0) {
                primaryCounts.put(node.nodeId, node.primarySources);
            }
            String weakness = null;
            if (node.status == Status.OK) {
                weakness = bar.weakness(node.distinctPassages, node.passagesByDomain);
                if (weakness == null) {
                    covered.add(node.nodeId);
                    continue;
                }
                weak.add(node.nodeId);
            }
            List<String> findings = new ArrayList<String>();
            findings.add(weakness == null ? statusLine(node) : "WEAK: " + weakness);
            if (node.status != Status.MISSING && !node.keyTerms.isEmpty()) {
                findings.add(MATERIAL_ABOUT + join(node.keyTerms));
            }
            List<String> nothing = foundNothing(entries, node.nodeId, maxFailed);
            if (!nothing.isEmpty()) {
                findings.add(FOUND_NOTHING + String.join("; ", nothing));
            }
            byNode.put(node.nodeId, findings);
        }
        List<NewTopic> topics = new ArrayList<NewTopic>(analysis.newTopics());
        Collections.sort(topics, new Comparator<NewTopic>() {
            public int compare(NewTopic a, NewTopic b) {
                return Integer.compare(b.distinctPassages, a.distinctPassages);
            }
        });
        List<String> kept = new ArrayList<String>();
        List<String> dropped = new ArrayList<String>();
        for (NewTopic topic : topics) {
            String text = topic.title + (topic.keyTerms.isEmpty() ? "" : ": " + join(topic.keyTerms));
            if (topic.title.isEmpty() && topic.keyTerms.isEmpty()) {
                continue;
            }
            String term = blacklisted(text, blacklist);
            if (term != null) {
                dropped.add("topic \"" + text + "\" dropped: blacklist \"" + term + "\"");
            } else if (topic.scope == Scope.OUT) {
                dropped.add("topic \"" + text + "\" dropped: outside scope"
                        + (topic.nearestOut.isEmpty() ? "" : " (nearest exclusion: " + topic.nearestOut + ")"));
            } else if (kept.size() < Math.max(0, maxTopics)) {
                kept.add(text);
            }
        }
        return new Gaps(analysis.id(), byNode, kept, dropped, covered, weak, distinct, sourceCounts, domainCounts,
                primaryCounts);
    }

    /** The analysis id of gaps read from the source counts alone ({@link #ofSources}). */
    public static final String SOURCE_COUNTS = "source counts";

    /**
     * Without a settled analysis the cycle plans from the source counts; the mission's preference still holds: a node
     * whose accepted sources cover it by number but come mostly from hosts the mission does not prefer is WEAK and
     * planned again ({@link CoverageQuality#weaknessOfSources}). {@link Gaps#NONE} when the share bar is off or no
     * node is weak.
     *
     * @param coverage the source coverage of the active nodes ({@link SearchPlanCoverage#of})
     * @param domains  the domain of an accepted source
     */
    public static Gaps ofSources(Map<String, SearchPlanCoverage.NodeCoverage> coverage,
                                 SearchPlanCoverage.Domains domains, CoverageQuality quality) {
        if (quality == null || !quality.checksPreferredShare() || coverage == null || domains == null) {
            return Gaps.NONE;
        }
        Map<String, List<String>> byNode = new LinkedHashMap<String, List<String>>();
        List<String> covered = new ArrayList<String>();
        List<String> weak = new ArrayList<String>();
        for (SearchPlanCoverage.NodeCoverage node : coverage.values()) {
            if (node.getState() != SearchPlanCoverage.State.COVERED) {
                continue; // planned again anyway
            }
            List<String> sourceDomains = new ArrayList<String>();
            for (String sourceId : node.getSources()) {
                String domain = domains.of(sourceId);
                sourceDomains.add(domain == null ? "" : domain);
            }
            String weakness = quality.weaknessOfSources(sourceDomains);
            if (weakness == null) {
                covered.add(node.getNodeId());
            } else {
                weak.add(node.getNodeId());
                byNode.put(node.getNodeId(), Collections.singletonList("WEAK: " + weakness));
            }
        }
        if (weak.isEmpty()) {
            return Gaps.NONE;
        }
        return new Gaps(SOURCE_COUNTS, byNode, Collections.<String>emptyList(), Collections.<String>emptyList(),
                covered, weak);
    }

    /** How a node's finding names its key terms so far. */
    static final String MATERIAL_ABOUT = "the material so far is about: ";
    /** How a node's finding names its queries that brought no source. */
    static final String FOUND_NOTHING = "found nothing: ";
    /** All passages of a REDUNDANT status line ({@link #statusLine}), read back for its German form. */
    private static final java.util.regex.Pattern REDUNDANT_PASSAGES =
            java.util.regex.Pattern.compile("^REDUNDANT: (\\d{1,9}) passages but only ");

    /** All passages a REDUNDANT finding names ("REDUNDANT: 20 passages but only 4 distinct, ..."), {@code -1} else. */
    static int redundantPassages(String finding) {
        java.util.regex.Matcher m = REDUNDANT_PASSAGES.matcher(finding == null ? "" : finding);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    private static String statusLine(NodeEvidence node) {
        switch (node.status) {
            case MISSING:
                return "MISSING: no material for this node yet";
            case UNCONFIRMED:
                return "UNCONFIRMED: " + node.distinctPassages + " distinct passages but only from " + node.sources
                        + " sources" + (node.domains > 0 ? " on " + node.domains + " domains" : "")
                        + ": find other publishers that confirm it";
            case ONE_SIDED:
                return "ONE_SIDED: the material covers only part of the node: search the sub-topics it leaves out";
            case REDUNDANT:
                return "REDUNDANT: " + node.passages + " passages but only " + node.distinctPassages
                        + " distinct, from " + node.sources + " sources";
            default:
                return "THIN: " + node.distinctPassages + " distinct passages from " + node.sources + " sources";
        }
    }

    /** The node's queries that ran and brought no source, newest last, at most {@code max}. */
    static List<String> foundNothing(Collection<SearchPlanEntry> entries, String nodeId, int max) {
        List<SearchPlanEntry> ofNode = new ArrayList<SearchPlanEntry>();
        for (SearchPlanEntry entry : entries) {
            if (nodeId.equals(entry.getNodeId()) && entry.getAcceptedSourceIds().isEmpty()
                    && (entry.getStatus() == SearchPlanEntry.Status.DONE
                    || entry.getStatus() == SearchPlanEntry.Status.FAILED)) {
                ofNode.add(entry);
            }
        }
        Collections.sort(ofNode, new Comparator<SearchPlanEntry>() {
            public int compare(SearchPlanEntry a, SearchPlanEntry b) {
                return Long.compare(a.getCreatedAtMillis(), b.getCreatedAtMillis());
            }
        });
        List<String> queries = new ArrayList<String>();
        for (SearchPlanEntry entry : ofNode) {
            if (!queries.contains(entry.getQuery())) {
                queries.add(entry.getQuery());
            }
        }
        int keep = Math.max(0, max);
        return queries.size() <= keep ? queries : queries.subList(queries.size() - keep, queries.size());
    }

    private static String blacklisted(String text, List<String> blacklist) {
        if (blacklist == null) {
            return null;
        }
        String lower = " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ") + " ";
        for (String term : blacklist) {
            String t = term == null ? "" : term.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
            if (!t.isEmpty() && lower.contains(" " + t + " ")) {
                return term.trim();
            }
        }
        return null;
    }

    private static String join(List<String> terms) {
        return String.join(", ", terms);
    }
}
