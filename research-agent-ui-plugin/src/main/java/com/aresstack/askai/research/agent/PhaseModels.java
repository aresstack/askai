package com.aresstack.askai.research.agent;

import com.aresstack.askai.agent.model.port.ModelSlot;
import com.aresstack.askai.agent.model.port.resource.ModelEndpoint;
import com.aresstack.askai.agent.model.port.resource.ResourceSnapshot;
import com.aresstack.askai.agent.model.port.resource.SlotBinding;
import com.aresstack.askai.research.runtime.inference.ResearchModelSlots;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Which model each role of a phase runs on, said when the phase starts: one technical line naming every role's model,
 * and one chat line when the roles of the phase run on different local models, because every switch between them
 * loads a model (36 to 45 s each on the 16 GB PC, 12 Dec 2026). Nothing falls back to another model without a word.
 *
 * <p>The roles are the slots the code calls in the phase (read at 1797f353): a slot the phase never calls would only
 * report a switch that does not happen. The models come from the host's bindings, the same resolution the calls get
 * (exact slot, its parents, for a helper the phase it serves, the default slot).</p>
 */
final class PhaseModels {

    /** Concept: the turns, the question draft, the scope check, and for a search the page judge and SERP repair. */
    static final List<ModelSlot> CONCEPT = roles(ResearchModelSlots.PHASE_SCOPING, ModelSlot.of("phase.scoping.questions"),
            ResearchModelSlots.SCOPE, ResearchModelSlots.JUDGE, ResearchModelSlots.LAYOUT_REPAIR);
    /** Sources: the turns and reviews, the search plan's planner and page workers, the page judge, SERP repair. */
    static final List<ModelSlot> SOURCES = roles(ResearchModelSlots.PHASE_RESEARCH,
            ResearchModelSlots.PHASE_RESEARCH_PLANNER, ResearchModelSlots.PHASE_RESEARCH_WORKER,
            ResearchModelSlots.JUDGE, ResearchModelSlots.LAYOUT_REPAIR);
    /** Outline: the turns and the synthesis, the chapter labels and briefs. */
    static final List<ModelSlot> OUTLINE = roles(ResearchModelSlots.PHASE_OUTLINE,
            ResearchModelSlots.PHASE_OUTLINE_LABELS, ResearchModelSlots.PHASE_OUTLINE_BRIEFS);
    /**
     * Document: the turns and the section writer, and for the research of a writer gap (on by default, a team search
     * in this phase) the page workers, the page judge and SERP repair.
     */
    static final List<ModelSlot> DOCUMENT = roles(ResearchModelSlots.PHASE_DRAFT, ResearchModelSlots.PHASE_DRAFT_WRITER,
            ResearchModelSlots.PHASE_RESEARCH_WORKER, ResearchModelSlots.JUDGE, ResearchModelSlots.LAYOUT_REPAIR);
    /** The book run: profiles, outline, questions and evidence; the writer; the sentence check. */
    static final List<ModelSlot> BOOK_RUN = roles(ResearchModelSlots.PHASE_RESEARCH_EVIDENCE,
            ResearchModelSlots.PHASE_DRAFT_WRITER, ResearchModelSlots.PHASE_DRAFT_CHECK);

    /** The key of the book run in {@link #name}. */
    static final String BOOK_RUN_ID = "book-run";

    private PhaseModels() {
    }

    /** The roles a phase id calls; empty for an id without a phase of its own. */
    static List<ModelSlot> rolesOf(String phaseId) {
        String id = phaseId == null ? "" : phaseId.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty() || "scoping".equals(id)) {
            return CONCEPT;
        }
        if ("research".equals(id)) {
            return SOURCES;
        }
        if ("outline".equals(id)) {
            return OUTLINE;
        }
        if ("draft".equals(id) || "finalization".equals(id)) {
            return DOCUMENT;
        }
        if (BOOK_RUN_ID.equals(id)) {
            return BOOK_RUN;
        }
        return Collections.emptyList();
    }

    /** The phase's name in the session language: Konzept / Concept, ..., Buchlauf / Book run. */
    static String name(String phaseId, boolean german) {
        String id = phaseId == null ? "" : phaseId.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty() || "scoping".equals(id)) {
            return german ? "Konzept" : "Concept";
        }
        if ("research".equals(id)) {
            return german ? "Quellen" : "Sources";
        }
        if ("outline".equals(id)) {
            return german ? "Gliederung" : "Outline";
        }
        if ("draft".equals(id) || "finalization".equals(id)) {
            return german ? "Dokument" : "Document";
        }
        if (BOOK_RUN_ID.equals(id)) {
            return german ? "Buchlauf" : "Book run";
        }
        return id;
    }

    /** One role's model as the host binds it: the label, and whether it runs on a remote API (nothing to load). */
    static final class Role {
        final String slot;
        final String model;
        final boolean remote;

        Role(String slot, String model, boolean remote) {
            this.slot = slot;
            this.model = model == null ? "" : model;
            this.remote = remote;
        }
    }

    /**
     * Each role's model in {@code snapshot}: the binding of the slot, else of its parent (the last {@code .segment}
     * stripped), else of the default slot, as the host resolves a slot it does not list; "" when none is bound (no
     * model, or a provider the build does not know: the call then fails and says why).
     */
    static List<Role> resolve(ResourceSnapshot snapshot, List<ModelSlot> roles) {
        List<Role> result = new ArrayList<Role>();
        Set<String> remoteEndpoints = new LinkedHashSet<String>();
        for (ModelEndpoint endpoint : snapshot.getEndpoints()) {
            if (endpoint.getKind() == ModelEndpoint.Kind.REMOTE) {
                remoteEndpoints.add(endpoint.getId());
            }
        }
        for (ModelSlot role : roles) {
            SlotBinding binding = bindingOf(snapshot, role.getName());
            result.add(binding == null ? new Role(role.getName(), "", false)
                    : new Role(role.getName(), binding.getModelLabel(), remoteEndpoints.contains(binding.getEndpointId())));
        }
        return result;
    }

    private static SlotBinding bindingOf(ResourceSnapshot snapshot, String slot) {
        String name = slot;
        while (!name.isEmpty()) {
            Optional<SlotBinding> binding = snapshot.bindingOf(ModelSlot.of(name));
            if (binding.isPresent()) {
                return binding.get();
            }
            int dot = name.lastIndexOf('.');
            name = dot < 0 ? "" : name.substring(0, dot);
            if ("phase".equals(name)) {
                break;
            }
        }
        return snapshot.bindingOf(ResearchModelSlots.DEFAULT).orElse(null);
    }

    /**
     * The technical line: "[phase-models] Sources: phase.research=gemma4:12b, phase.research.planner=gemma4:12b, ...".
     * A role without a model reads "none".
     */
    static String logLine(String phaseId, List<Role> roles) {
        StringBuilder line = new StringBuilder("[phase-models] ").append(name(phaseId, false)).append(":");
        String separator = " ";
        for (Role role : roles) {
            line.append(separator).append(role.slot).append('=').append(role.model.isEmpty() ? "none" : role.model)
                    .append(role.remote ? " (api)" : "");
            separator = ", ";
        }
        return line.toString();
    }

    /**
     * The chat line when the roles of a phase run on different local models, in the session's language; {@code null}
     * when they all run on one (or on a remote API, where nothing is loaded): "Konzept wechselt zwischen gemma4:e2b
     * und gemma4:12b, das kostet Ladezeit. Welche Rolle welches Modell nimmt, steht im technischen Protokoll."
     */
    static String switchLine(String phaseId, List<Role> roles, boolean german) {
        Set<String> models = new LinkedHashSet<String>();
        for (Role role : roles) {
            if (!role.model.isEmpty() && !role.remote) {
                models.add(role.model);
            }
        }
        if (models.size() < 2) {
            return null;
        }
        List<String> names = new ArrayList<String>(models);
        String last = names.remove(names.size() - 1);
        String listed = String.join(", ", names) + (german ? " und " : " and ") + last;
        String phase = name(phaseId, german);
        return german
                ? phase + " wechselt zwischen " + listed + ", das kostet Ladezeit. Welche Rolle welches Modell nimmt, "
                        + "steht im technischen Protokoll."
                : phase + " switches between " + listed + ", which costs load time. The model of each role is in "
                        + "the technical log.";
    }

    /** Each role's model by slot name, for tests and diagnostics. */
    static Map<String, String> bySlot(List<Role> roles) {
        Map<String, String> models = new LinkedHashMap<String, String>();
        for (Role role : roles) {
            models.put(role.slot, role.model);
        }
        return models;
    }

    private static List<ModelSlot> roles(ModelSlot... slots) {
        return Collections.unmodifiableList(Arrays.asList(slots));
    }
}
