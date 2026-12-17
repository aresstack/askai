package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The plan record of plan PR 14 (D5): the concept revision the plan was built from, its working language, the
 * concept nodes with their base queries and whether each is still part of the plan, and the entry order (priority
 * entries first). It lives in its own file next to the tasks, because {@code orchestrator/run.json} belongs to the
 * orchestrated run. Immutable.
 */
public final class SearchPlanRecord {

    static final int VERSION = 1;

    /** One concept node of the plan. */
    public static final class Node {
        private final ConceptQueryPlan.Node node;
        private final boolean active;

        public Node(ConceptQueryPlan.Node node, boolean active) {
            this.node = node;
            this.active = active;
        }

        public ConceptQueryPlan.Node node() {
            return node;
        }

        public String getId() {
            return node.getId();
        }

        public String getLabel() {
            return node.getLabel();
        }

        public String getBaseQuery() {
            return node.getBaseQuery();
        }

        /** {@code false} once the node was removed from the concept or newly blacklisted. */
        public boolean isActive() {
            return active;
        }
    }

    private final String phase;
    private final int conceptRevision;
    private final String language;
    private final List<Node> nodes;
    private final List<String> order;
    private final List<String> priority;
    private final int cycle;
    private final int sourcedSinceCycle;
    private final Map<String, Integer> primaryCycles;

    /** The first research cycle. */
    public SearchPlanRecord(String phase, int conceptRevision, String language, List<Node> nodes,
                            List<String> order, List<String> priority) {
        this(phase, conceptRevision, language, nodes, order, priority, 1);
    }

    /** @param cycle the research cycle the plan is in (1 = the plan built from the concept) */
    public SearchPlanRecord(String phase, int conceptRevision, String language, List<Node> nodes,
                            List<String> order, List<String> priority, int cycle) {
        this(phase, conceptRevision, language, nodes, order, priority, cycle, 0);
    }

    /**
     * @param sourcedSinceCycle the cycle at whose boundary every active node first had its sources; 0 = unset
     *                          ({@link #getSourcedSinceCycle()})
     */
    public SearchPlanRecord(String phase, int conceptRevision, String language, List<Node> nodes,
                            List<String> order, List<String> priority, int cycle, int sourcedSinceCycle) {
        this(phase, conceptRevision, language, nodes, order, priority, cycle, sourcedSinceCycle,
                Collections.<String, Integer>emptyMap());
    }

    /**
     * @param primaryCycles per node id the cycle at whose boundary the node was granted its one further research
     *                      cycle for a primary source ({@link #primaryCycleOf}); empty = none
     */
    public SearchPlanRecord(String phase, int conceptRevision, String language, List<Node> nodes,
                            List<String> order, List<String> priority, int cycle, int sourcedSinceCycle,
                            Map<String, Integer> primaryCycles) {
        Map<String, Integer> grants = new LinkedHashMap<String, Integer>();
        if (primaryCycles != null) {
            for (Map.Entry<String, Integer> grant : primaryCycles.entrySet()) {
                if (grant.getKey() != null && grant.getValue() != null && grant.getValue() > 0) {
                    grants.put(grant.getKey(), grant.getValue());
                }
            }
        }
        this.primaryCycles = Collections.unmodifiableMap(grants);
        this.sourcedSinceCycle = Math.max(0, sourcedSinceCycle);
        this.cycle = Math.max(1, cycle);
        this.phase = phase == null ? "" : phase;
        this.conceptRevision = conceptRevision;
        this.language = language == null ? "" : language;
        this.nodes = Collections.unmodifiableList(new ArrayList<Node>(nodes == null ? new ArrayList<Node>() : nodes));
        this.order = Collections.unmodifiableList(new ArrayList<String>(
                order == null ? new ArrayList<String>() : order));
        this.priority = Collections.unmodifiableList(new ArrayList<String>(
                priority == null ? new ArrayList<String>() : priority));
    }

    public String getPhase() {
        return phase;
    }

    public int getConceptRevision() {
        return conceptRevision;
    }

    /** The working language recorded with the concept; planned queries keep it after a language switch. */
    public String getLanguage() {
        return language;
    }

    public List<Node> getNodes() {
        return nodes;
    }

    /** The entry ids in run order (without the priority entries). */
    public List<String> getOrder() {
        return order;
    }

    /** The priority entries ("Request changes"), run before every other entry. */
    public List<String> getPriority() {
        return priority;
    }

    public Node node(String id) {
        for (Node node : nodes) {
            if (node.getId().equals(id)) {
                return node;
            }
        }
        return null;
    }

    /** The research cycle the plan is in: 1 after the build, one more per re-plan of the uncovered nodes. */
    public int getCycle() {
        return cycle;
    }

    /**
     * The research cycle at whose boundary every active node first had its sources, 0 when unset: before that
     * boundary, or since a boundary at which a node lacked them (one added or activated). The plan's further
     * research cycles since then ({@link #getCycle()} minus this) are bounded by the deepening setting
     * ({@link SearchPlanCoverage.Caps#getDeepeningCycles()}); the user's own searches add no cycle, so they never
     * count, and a cycle that only searches for the primary sources of themes without one moves this on by one
     * ({@link #getPrimaryCycles()}), so it counts as no deepening either.
     */
    public int getSourcedSinceCycle() {
        return sourcedSinceCycle;
    }

    /** The same record with {@link #getSourcedSinceCycle()} set to {@code sinceCycle} (0 clears it). */
    public SearchPlanRecord withSourcedSinceCycle(int sinceCycle) {
        return new SearchPlanRecord(phase, conceptRevision, language, nodes, order, priority, cycle, sinceCycle,
                primaryCycles);
    }

    public SearchPlanRecord withOrder(List<String> newOrder, List<String> newPriority) {
        return new SearchPlanRecord(phase, conceptRevision, language, nodes, newOrder, newPriority, cycle,
                sourcedSinceCycle, primaryCycles);
    }

    /**
     * Per node id the cycle at whose boundary the node, which had its sources but no read primary source, was granted
     * its one further research cycle for one (that cycle is this value plus one). A node gets it once.
     */
    public Map<String, Integer> getPrimaryCycles() {
        return primaryCycles;
    }

    /** The cycle at whose boundary the node was granted its further cycle for a primary source; 0 = none. */
    public int primaryCycleOf(String nodeId) {
        Integer cycleOf = nodeId == null ? null : primaryCycles.get(nodeId);
        return cycleOf == null ? 0 : cycleOf.intValue();
    }

    /** The same record with the node's grant set to {@code atCycle} (0 removes it). */
    public SearchPlanRecord withPrimaryCycle(String nodeId, int atCycle) {
        Map<String, Integer> grants = new LinkedHashMap<String, Integer>(primaryCycles);
        if (atCycle > 0) {
            grants.put(nodeId, atCycle);
        } else {
            grants.remove(nodeId);
        }
        return new SearchPlanRecord(phase, conceptRevision, language, nodes, order, priority, cycle,
                sourcedSinceCycle, grants);
    }

    /** The next research cycle with the entries it added appended to the order. */
    public SearchPlanRecord nextCycle(List<String> addedIds) {
        List<String> newOrder = new ArrayList<String>(order);
        newOrder.addAll(addedIds);
        return new SearchPlanRecord(phase, conceptRevision, language, nodes, newOrder, priority, cycle + 1,
                sourcedSinceCycle, primaryCycles);
    }

    // ---- JSON ------------------------------------------------------------------------------------------

    String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        root.addProperty("phase", phase);
        root.addProperty("conceptRevision", conceptRevision);
        root.addProperty("language", language);
        JsonArray nodeArray = new JsonArray();
        for (Node node : nodes) {
            JsonObject n = new JsonObject();
            n.addProperty("id", node.getId());
            n.addProperty("label", node.getLabel());
            n.add("path", strings(node.node().getPath()));
            n.addProperty("parentId", node.node().getParentId());
            n.addProperty("baseQuery", node.getBaseQuery());
            n.addProperty("active", node.isActive());
            nodeArray.add(n);
        }
        root.add("nodes", nodeArray);
        root.add("order", strings(order));
        root.add("priority", strings(priority));
        root.addProperty("cycle", cycle);
        if (sourcedSinceCycle > 0) {
            root.addProperty("sourcedSinceCycle", sourcedSinceCycle);
        }
        if (!primaryCycles.isEmpty()) {
            JsonObject grants = new JsonObject();
            for (Map.Entry<String, Integer> grant : primaryCycles.entrySet()) {
                grants.addProperty(grant.getKey(), grant.getValue());
            }
            root.add("primaryCycles", grants);
        }
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n";
    }

    static SearchPlanRecord fromJson(String json) {
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        if (!root.has("version") || root.get("version").getAsInt() != VERSION) {
            throw new IllegalArgumentException("unsupported search plan version");
        }
        List<Node> nodes = new ArrayList<Node>();
        for (JsonElement element : root.getAsJsonArray("nodes")) {
            JsonObject n = element.getAsJsonObject();
            nodes.add(new Node(new ConceptQueryPlan.Node(n.get("id").getAsString(), n.get("label").getAsString(),
                    strings(n.getAsJsonArray("path")), n.get("parentId").getAsString(),
                    n.get("baseQuery").getAsString()), n.get("active").getAsBoolean()));
        }
        return new SearchPlanRecord(root.get("phase").getAsString(), root.get("conceptRevision").getAsInt(),
                root.get("language").getAsString(), nodes, strings(root.getAsJsonArray("order")),
                strings(root.getAsJsonArray("priority")), root.has("cycle") ? root.get("cycle").getAsInt() : 1,
                root.has("sourcedSinceCycle") ? root.get("sourcedSinceCycle").getAsInt() : 0,
                grants(root));
    }

    private static Map<String, Integer> grants(JsonObject root) {
        Map<String, Integer> grants = new LinkedHashMap<String, Integer>();
        if (root.has("primaryCycles") && root.get("primaryCycles").isJsonObject()) {
            for (Map.Entry<String, JsonElement> grant : root.getAsJsonObject("primaryCycles").entrySet()) {
                grants.put(grant.getKey(), grant.getValue().getAsInt());
            }
        }
        return grants;
    }

    private static JsonArray strings(List<String> values) {
        JsonArray array = new JsonArray();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }

    private static List<String> strings(JsonArray array) {
        List<String> values = new ArrayList<String>();
        if (array != null) {
            for (JsonElement element : array) {
                values.add(element.getAsString());
            }
        }
        return values;
    }
}
