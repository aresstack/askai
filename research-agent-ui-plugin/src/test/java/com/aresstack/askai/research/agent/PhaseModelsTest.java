package com.aresstack.askai.research.agent;

import com.aresstack.askai.agent.model.port.ModelSlot;
import com.aresstack.askai.agent.model.port.resource.ModelEndpoint;
import com.aresstack.askai.agent.model.port.resource.ModelHandle;
import com.aresstack.askai.agent.model.port.resource.ResourceSnapshot;
import com.aresstack.askai.agent.model.port.resource.SlotBinding;
import org.junit.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Which model each role of a phase runs on: the technical line names every role, the chat line comes only when the
 * roles switch between local models, in the session's language.
 */
public class PhaseModelsTest {

    @Test
    public void rolesThatSwitchBetweenModelsGetOneLineInTheSessionsLanguage() {
        ResourceSnapshot snapshot = snapshot(local(),
                bind("phase.scoping", "gemma4:e2b"), bind("phase.scoping.questions", "gemma4:12b"),
                bind("scope", "gemma4:e2b"), bind("judge", "gemma4:e2b"), bind("layout-repair", "gemma4:e2b"));
        List<PhaseModels.Role> roles = PhaseModels.resolve(snapshot, PhaseModels.rolesOf("scoping"));

        assertEquals("[phase-models] Concept: phase.scoping=gemma4:e2b, phase.scoping.questions=gemma4:12b, "
                + "scope=gemma4:e2b, judge=gemma4:e2b, layout-repair=gemma4:e2b", PhaseModels.logLine("scoping", roles));
        assertEquals("Konzept wechselt zwischen gemma4:e2b und gemma4:12b, das kostet Ladezeit. Welche Rolle welches "
                + "Modell nimmt, steht im technischen Protokoll.", PhaseModels.switchLine("scoping", roles, true));
        assertEquals("Concept switches between gemma4:e2b and gemma4:12b, which costs load time. The model of each "
                + "role is in the technical log.", PhaseModels.switchLine("scoping", roles, false));
    }

    @Test
    public void rolesOnOneModelGetNoChatLine() {
        ResourceSnapshot snapshot = snapshot(local(), bind("phase.research", "gemma4:12b"),
                bind("phase.research.planner", "gemma4:12b"), bind("phase.research.worker", "gemma4:12b"),
                bind("judge", "gemma4:12b"), bind("layout-repair", "gemma4:12b"));
        List<PhaseModels.Role> roles = PhaseModels.resolve(snapshot, PhaseModels.rolesOf("research"));
        assertNull(PhaseModels.switchLine("research", roles, true));
        assertEquals("[phase-models] Sources: phase.research=gemma4:12b, phase.research.planner=gemma4:12b, "
                + "phase.research.worker=gemma4:12b, judge=gemma4:12b, layout-repair=gemma4:12b",
                PhaseModels.logLine("research", roles));
    }

    @Test
    public void documentCountsTheGapResearchRolesSoASwitchToTheSearchModelIsSaid() {
        ResourceSnapshot snapshot = snapshot(local(), bind("phase.draft", "gemma4:12b"),
                bind("phase.draft.writer", "gemma4:12b"), bind("phase.research.worker", "gemma4:e2b"),
                bind("judge", "gemma4:e2b"), bind("layout-repair", "gemma4:e2b"));
        List<PhaseModels.Role> roles = PhaseModels.resolve(snapshot, PhaseModels.rolesOf("draft"));
        assertEquals("[phase-models] Document: phase.draft=gemma4:12b, phase.draft.writer=gemma4:12b, "
                + "phase.research.worker=gemma4:e2b, judge=gemma4:e2b, layout-repair=gemma4:e2b",
                PhaseModels.logLine("draft", roles));
        assertEquals("Dokument wechselt zwischen gemma4:12b und gemma4:e2b, das kostet Ladezeit. Welche Rolle welches "
                + "Modell nimmt, steht im technischen Protokoll.", PhaseModels.switchLine("draft", roles, true));
    }

    @Test
    public void aSlotTheHostDoesNotListTakesItsParentsBindingThenTheDefaults() {
        ResourceSnapshot snapshot = snapshot(local(), bind("phase.draft", "llama3.1:8b"), bind("default", "x:1b"));
        List<PhaseModels.Role> roles = PhaseModels.resolve(snapshot, PhaseModels.rolesOf("draft"));
        assertEquals("llama3.1:8b", PhaseModels.bySlot(roles).get("phase.draft.writer"));
        roles = PhaseModels.resolve(snapshot, PhaseModels.rolesOf("outline"));
        assertEquals("x:1b", PhaseModels.bySlot(roles).get("phase.outline.briefs"));
        assertNull("one model: no line", PhaseModels.switchLine("outline", roles, false));
    }

    @Test
    public void unboundRolesAndRolesOnARemoteApiCountForNoSwitch() {
        ResourceSnapshot unbound = snapshot(local(), bind("phase.research.evidence", "gemma4:12b"));
        List<PhaseModels.Role> roles = PhaseModels.resolve(unbound, PhaseModels.BOOK_RUN);
        assertEquals("[phase-models] Book run: phase.research.evidence=gemma4:12b, phase.draft.writer=none, "
                + "phase.draft.check=none", PhaseModels.logLine(PhaseModels.BOOK_RUN_ID, roles));
        assertNull(PhaseModels.switchLine(PhaseModels.BOOK_RUN_ID, roles, true));

        ResourceSnapshot api = new ResourceSnapshot(Instant.now(), Arrays.asList(
                new ModelEndpoint("openai-compatible", "API", ModelEndpoint.Kind.REMOTE, -1, true)),
                Arrays.asList(new SlotBinding(ModelSlot.of("phase.research.evidence"), "openai-compatible",
                                ModelHandle.of("api-a"), 8192, "vendor/a"),
                        new SlotBinding(ModelSlot.of("phase.draft.writer"), "openai-compatible",
                                ModelHandle.of("api-b"), 8192, "vendor/b")),
                null, null, true);
        roles = PhaseModels.resolve(api, PhaseModels.BOOK_RUN);
        assertTrue(PhaseModels.logLine(PhaseModels.BOOK_RUN_ID, roles).contains("phase.draft.writer=vendor/b (api)"));
        assertNull("nothing is loaded on an API", PhaseModels.switchLine(PhaseModels.BOOK_RUN_ID, roles, true));
    }

    @Test
    public void threeModelsAreListedAndEveryPhaseHasItsName() {
        ResourceSnapshot snapshot = snapshot(local(), bind("phase.research.evidence", "a:1b"),
                bind("phase.draft.writer", "b:2b"), bind("phase.draft.check", "c:3b"));
        List<PhaseModels.Role> roles = PhaseModels.resolve(snapshot, PhaseModels.BOOK_RUN);
        assertEquals("Buchlauf wechselt zwischen a:1b, b:2b und c:3b, das kostet Ladezeit. Welche Rolle welches Modell "
                + "nimmt, steht im technischen Protokoll.", PhaseModels.switchLine(PhaseModels.BOOK_RUN_ID, roles, true));
        assertEquals("Quellen", PhaseModels.name("research", true));
        assertEquals("Gliederung", PhaseModels.name("outline", true));
        assertEquals("Dokument", PhaseModels.name("finalization", true));
        assertEquals("Concept", PhaseModels.name("", false));
        assertEquals(PhaseModels.DOCUMENT, PhaseModels.rolesOf("finalization"));
        assertTrue(PhaseModels.rolesOf("unknown").isEmpty());
    }

    private static ModelEndpoint local() {
        return new ModelEndpoint("ollama", "Ollama", ModelEndpoint.Kind.LOCAL, -1, true);
    }

    private static SlotBinding bind(String slot, String model) {
        return new SlotBinding(ModelSlot.of(slot), "ollama", ModelHandle.of("ollama-" + model.replace(':', '-')),
                16384, model);
    }

    private static ResourceSnapshot snapshot(ModelEndpoint endpoint, SlotBinding... bindings) {
        return new ResourceSnapshot(Instant.now(), Arrays.asList(endpoint),
                new ArrayList<SlotBinding>(Arrays.asList(bindings)), null, null, true);
    }
}
