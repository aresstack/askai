package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.concept.ConceptIdentity;
import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.store.FileConceptStore;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The concept nodes of the search plan (plan PR 14, D5): every card of the effective frozen concept (the approved
 * revision minus the recorded blacklist), in concept order, with its stable id and its deterministic base query.
 * A first-level card that holds what the mission leaves out ({@link ExclusionCards}: "Ausschlüsse", "Out of scope")
 * is no theme and gives no node, with its sub-cards: no base query, no coverage demand, no primary-source cycle.
 * <ul>
 * <li>The id of a card comes from the concept's ID sidecar of the working revision the Phase-1 record names, so a
 * renamed card keeps its id. A plain string item has no sidecar id; it gets one from its parent id and its label.
 * Without a readable sidecar every node gets a label-path id.</li>
 * <li>The base query is the node label and the parent label; a first-level card (no parent) adds up to three
 * mission keywords instead. At most {@value ConceptQueryPlan#MAX_QUERY_LENGTH} characters, every blacklist term
 * removed. Mission keywords are content words only: the words a mission uses to talk about the book itself
 * ("erstellen", "Testbuch", "Kapitel", "write", "chapters") never reach a query — the live run of 2026-11-09
 * searched for "Sensorarten Wearables für sicheren Baustellenbetrieb erstellen deutschsprachiges Testbuch".</li>
 * </ul>
 */
public final class ConceptPlanNodes {
    /** How many mission keywords a base query takes at most. */
    static final int MISSION_KEYWORDS = SearchKeywords.MISSION_KEYWORDS;

    private ConceptPlanNodes() {
    }

    /**
     * The plan nodes of a frozen concept.
     *
     * @param approvedDocument  the approved concept document (the sidecar's shape)
     * @param effectiveDocument the approved document minus the recorded blacklist
     * @param identityJson      the ID sidecar of the recorded working revision, or {@code null}
     * @param mission           the mission of the Phase-1 record
     * @param blacklist         the blacklist terms to keep out of every query
     */
    public static List<ConceptQueryPlan.Node> of(String approvedDocument, String effectiveDocument,
                                                 String identityJson, String mission, List<String> blacklist) {
        JsonElement approvedRoot = parse(approvedDocument);
        ConceptIdentity identity = null;
        if (identityJson != null && approvedRoot != null) {
            try {
                ConceptIdentity parsed = ConceptIdentity.parse(identityJson);
                identity = parsed.matchesShape(approvedRoot) ? parsed : null;
            } catch (RuntimeException unreadable) {
                identity = null;
            }
        }
        List<String> keywords = missionKeywords(mission, blacklist);
        List<ConceptQueryPlan.Node> nodes = new ArrayList<ConceptQueryPlan.Node>();
        JsonElement effectiveRoot = parse(effectiveDocument);
        if (effectiveRoot == null || !effectiveRoot.isJsonObject()) {
            return nodes;
        }
        JsonElement concept = effectiveRoot.getAsJsonObject().get("concept");
        if (concept != null && concept.isJsonArray()) {
            Set<String> exclusions = new HashSet<String>();
            for (String card : ExclusionCards.of(effectiveDocument, mission).getCards()) {
                exclusions.add(card.trim().toLowerCase(Locale.ROOT));
            }
            walk(concept.getAsJsonArray(), new ArrayList<String>(), "", approvedRoot, identity, keywords,
                    blacklist == null ? new ArrayList<String>() : blacklist, exclusions, nodes);
        }
        return nodes;
    }

    private static void walk(JsonArray level, List<String> path, String parentId, JsonElement approvedRoot,
                             ConceptIdentity identity, List<String> keywords, List<String> blacklist,
                             Set<String> exclusions, List<ConceptQueryPlan.Node> out) {
        String parentLabel = path.isEmpty() ? "" : path.get(path.size() - 1);
        for (JsonElement element : level) {
            if (element.isJsonPrimitive()) {
                String label = element.getAsString().trim();
                if (label.isEmpty() || blacklisted(label, blacklist) || excluded(label, path, exclusions)) {
                    continue;
                }
                List<String> nodePath = append(path, label);
                String id = "item:" + FileConceptStore.sha256(parentId + "/" + label.toLowerCase(Locale.ROOT))
                        .substring(0, 16);
                out.add(new ConceptQueryPlan.Node(id, label, nodePath, parentId,
                        baseQuery(label, parentLabel, keywordsFor(path, keywords), blacklist)));
            } else if (element.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                    String label = entry.getKey().trim();
                    if (label.isEmpty() || !entry.getValue().isJsonArray() || blacklisted(label, blacklist)
                            || excluded(label, path, exclusions)) {
                        continue; // left out with its subtree; the ids of the other cards do not change
                    }
                    List<String> nodePath = append(path, entry.getKey());
                    String id = identity == null ? null : identity.idAtPath(approvedRoot, nodePath);
                    if (id == null) {
                        id = "path:" + FileConceptStore.sha256(joinLower(nodePath)).substring(0, 16);
                    }
                    out.add(new ConceptQueryPlan.Node(id, label, trimmed(nodePath), parentId,
                            baseQuery(label, parentLabel, keywordsFor(path, keywords), blacklist)));
                    walk(entry.getValue().getAsJsonArray(), nodePath, id, approvedRoot, identity, keywords,
                            blacklist, exclusions, out);
                }
            }
        }
    }

    /**
     * The mission keywords of a node: only a first-level card takes them. A deeper card already carries its
     * parent's label, and the mission's words would only pull every query of the book towards the same phrase.
     */
    private static List<String> keywordsFor(List<String> parentPath, List<String> keywords) {
        return parentPath.isEmpty() ? keywords : Collections.<String>emptyList();
    }

    /** A first-level card that holds the mission's exclusions ({@link ExclusionCards}). */
    private static boolean excluded(String label, List<String> path, Set<String> exclusions) {
        return path.isEmpty() && exclusions.contains(label.trim().toLowerCase(Locale.ROOT));
    }

    /** A card named exactly like a blacklist term is left out with its subtree (the current blacklist, D5). */
    private static boolean blacklisted(String label, List<String> blacklist) {
        for (String term : blacklist) {
            if (term != null && term.trim().equalsIgnoreCase(label.trim())) {
                return true;
            }
        }
        return false;
    }
    /** The deterministic base query of a node ({@link SearchKeywords#baseQuery}). */
    public static String baseQuery(String label, String parentLabel, List<String> missionKeywords,
                                   List<String> blacklist) {
        return SearchKeywords.baseQuery(label, parentLabel, missionKeywords, blacklist);
    }

    /** The content words of the mission ({@link SearchKeywords#missionKeywords}). */
    public static List<String> missionKeywords(String mission, List<String> blacklist) {
        return SearchKeywords.missionKeywords(mission, blacklist);
    }

    /** The quoted title of the mission, or {@code null} ({@link SearchKeywords#quotedTitle}). */
    public static String quotedTitle(String mission) {
        return SearchKeywords.quotedTitle(mission);
    }

    /** The search query of a writer gap ({@link SearchKeywords#gapQuery}). */
    public static String gapQuery(String gap, String subject, List<String> blacklist) {
        return SearchKeywords.gapQuery(gap, subject, blacklist);
    }

    /** Remove every blacklist term ({@link SearchKeywords#removeTerms}). */
    static String removeTerms(String text, List<String> blacklist) {
        return SearchKeywords.removeTerms(text, blacklist);
    }

    private static String joinLower(List<String> path) {
        StringBuilder sb = new StringBuilder();
        for (String name : path) {
            sb.append('/').append(name.trim().toLowerCase(Locale.ROOT));
        }
        return sb.toString();
    }

    private static List<String> append(List<String> path, String name) {
        List<String> next = new ArrayList<String>(path);
        next.add(name);
        return next;
    }

    private static List<String> trimmed(List<String> path) {
        List<String> out = new ArrayList<String>();
        for (String name : path) {
            out.add(name.trim());
        }
        return out;
    }

    private static JsonElement parse(String document) {
        try {
            JsonElement root = JsonParser.parseString(document == null ? "" : document);
            return root != null && root.isJsonObject() ? root : null;
        } catch (RuntimeException unreadable) {
            return null;
        }
    }
}
