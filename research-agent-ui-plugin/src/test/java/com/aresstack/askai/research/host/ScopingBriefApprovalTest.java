package com.aresstack.askai.research.host;

import com.aresstack.askai.mcp.api.InProcessMcpServerRegistry;
import com.aresstack.askai.plugin.api.agent.AgentSession;
import com.aresstack.askai.plugin.api.agent.AgentConversationSink;
import com.aresstack.askai.plugin.api.agent.AgentHostContext;
import com.aresstack.askai.plugin.api.agent.composer.ComposerAccessory;
import com.aresstack.askai.plugin.api.agent.composer.ComposerAccessoryContext;
import com.aresstack.askai.plugin.api.service.MarkdownViewFactory;
import com.aresstack.askai.plugin.api.service.NotificationService;
import com.aresstack.askai.plugin.api.service.PluginPathService;
import com.aresstack.askai.plugin.api.service.ThemeService;
import com.aresstack.askai.plugin.api.service.UiExecutor;
import com.aresstack.askai.plugin.api.service.WorkspaceStateStore;
import com.aresstack.askai.research.agent.ResearchAgentSession;
import com.aresstack.askai.research.agent.ResearchArtifactStore;
import com.aresstack.askai.research.agent.ScopingApprovalOutcome;
import com.aresstack.askai.research.agent.ScopingComposerAccessoryContribution;
import com.aresstack.askai.research.agent.ScopingSupportView;
import com.aresstack.askai.research.backend.ResearchBackendEvent;
import com.aresstack.askai.research.backend.ResearchBackendEventType;
import com.aresstack.askai.research.backend.ResearchProjectRequest;
import com.aresstack.askai.research.backend.ResearchPrompt;
import com.aresstack.askai.research.backend.ResearchSessionBackend;
import com.aresstack.askai.research.backend.ResearchSessionHandle;
import com.aresstack.askai.research.backend.ResearchSessionListener;
import com.aresstack.askai.research.mcp.ResearchControlContext;
import com.aresstack.askai.research.mcp.ResearchControlEndpoint;
import com.aresstack.askai.research.sources.ResearchSourceRepository;
import com.aresstack.askai.research.state.ResearchCommandType;
import com.aresstack.askai.research.state.oo.OoResearchStateMachine;
import com.aresstack.askai.research.state.oo.ResearchStateIds;
import com.aresstack.askai.research.store.FileResearchBriefStore;
import com.aresstack.askai.research.store.FileConceptStore;
import com.aresstack.askai.research.book.ConceptFreezeHook;
import com.aresstack.askai.research.book.ConceptPin;
import com.aresstack.askai.research.book.FrozenConcept;
import com.aresstack.askai.research.concept.ConceptBranchService;

import org.junit.Test;

import javax.swing.JButton;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The explicit, user-owned SCOPING → OUTLINE transition (RA-P6). Two layers are pinned:
 * <ol>
 *   <li>the session gate ({@link ResearchAgentSession#approveScopingBriefAndContinue()}) returns a TYPED
 *       {@link ScopingApprovalOutcome} — approve-before-transition, no duplicate revision, no chaining, and a
 *       concrete reason on every rejection; and</li>
 *   <li>the REAL Swing path — the accessory built by its host contribution, the genuine approve button
 *       {@code doClick()} → live session → state machine — advances the phase on success and surfaces a
 *       VISIBLE reason on rejection (never a silent no-op).</li>
 * </ol>
 */
public class ScopingBriefApprovalTest {

    // ------------------------------------------------------------------ session gate (typed outcome)

    @Test
    public void explicitApprovalApprovesTheBriefThenAdvancesExactlyOnceToOutline() {
        Fx fx = new Fx();
        toScopingRunningWithBrief(fx, "# Brief\nHow does pf4j isolate plugins?");

        assertTrue(fx.session.canApproveScopingBriefAndContinue());
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());

        // PR 07: the concept (not the brief) is approved into exactly one immutable revision.
        assertEquals(1, fx.session.conceptBranchService().store().latestApprovedNumber());
        assertEquals(0, fx.session.researchBriefStore().load().getApprovedRevisions().size());
        // C5: the ONE user decision "finish scoping" lands directly in RESEARCH/running (the technical
        // WAITING step belongs to the same decision; there is no outline approval gate anymore).
        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());
        assertEquals(ResearchStateIds.RUNNING, fx.resources.currentState().getStateId());
        assertEquals("RESEARCH", fx.session.getState().getPhaseLabel());
    }

    @Test
    public void aConceptApprovalFailureLeavesThePhaseUntouched() {
        Fx fx = new Fx();
        toScopingRunningWithBrief(fx, "# Brief\nsomething worth researching");

        // Sabotage the store so approval throws: put a FILE where the revisions directory must be created.
        File conceptDir = new File(fx.resources.getProjectContext().getProjectDirectory(), "concept");
        File revisions = new File(conceptDir, "revisions");
        try {
            assertTrue("test setup: block the revisions directory", revisions.createNewFile());
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }

        assertEquals(ScopingApprovalOutcome.TRANSITION_REJECTED, fx.session.approveScopingBriefAndContinue());
        // a failed approval refuses the transition (PR 07: the approval is the transition's record)
        assertEquals(ResearchStateIds.SCOPING, fx.resources.currentState().getPhaseId());
        assertEquals(ResearchStateIds.RUNNING, fx.resources.currentState().getStateId());
        assertTrue(hasApprovalProblem(fx));
    }

    /**
     * PR 07 reverses the old no-content gate for exactly two structural cases: a concept without
     * first-level cards and an empty mission. The submit-scope tag shows the reason while disabled.
     */
    /**
     * No silent model choice: the session's first message begins Concept, the technical log names each role's
     * model, and the chat says once, in the session's language, that the roles switch between two models.
     */
    @Test
    public void theConceptStartNamesEachRolesModelAndSaysOnceThatTheRolesSwitchModels() throws Exception {
        Fx fx = new Fx(portWith(binding("default", "gemma4:e2b"), binding("phase.scoping", "gemma4:e2b"),
                binding("phase.scoping.questions", "gemma4:12b")));
        fx.session.dispatch(ResearchCommandType.START, null);
        assertTrue(fx.resources.transitions().awaitEffects(5000));

        assertTrue("technical: " + fx.sink.technical, fx.sink.technical.contains("[phase-models] Concept: "
                + "phase.scoping=gemma4:e2b, phase.scoping.questions=gemma4:12b, scope=gemma4:e2b, "
                + "judge=gemma4:e2b, layout-repair=gemma4:e2b"));
        assertEquals("infos: " + fx.sink.infos, 1, countContaining(fx.sink.infos,
                "Concept switches between gemma4:e2b and gemma4:12b, which costs load time."));
    }

    @Test
    public void rolesOnOneModelAreLoggedWithoutAChatLine() throws Exception {
        Fx fx = new Fx(portWith(binding("default", "gemma4:12b")));
        fx.session.dispatch(ResearchCommandType.START, null);
        assertTrue(fx.resources.transitions().awaitEffects(5000));

        assertTrue("technical: " + fx.sink.technical, fx.sink.technical.contains("[phase-models] Concept: "
                + "phase.scoping=gemma4:12b, phase.scoping.questions=gemma4:12b, scope=gemma4:12b, "
                + "judge=gemma4:12b, layout-repair=gemma4:12b"));
        assertEquals("infos: " + fx.sink.infos, 0, countContaining(fx.sink.infos, "switches between"));
    }

    private static List<String> planLabels(
            List<com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node> nodes) {
        List<String> labels = new ArrayList<String>();
        for (com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node node : nodes) {
            labels.add(node.getLabel());
        }
        return labels;
    }

    private static int countContaining(List<String> lines, String text) {
        int count = 0;
        for (String line : lines) {
            if (line != null && line.contains(text)) {
                count++;
            }
        }
        return count;
    }

    private static com.aresstack.askai.agent.model.port.resource.SlotBinding binding(String slot, String model) {
        return new com.aresstack.askai.agent.model.port.resource.SlotBinding(
                com.aresstack.askai.agent.model.port.ModelSlot.of(slot), "ollama",
                com.aresstack.askai.agent.model.port.resource.ModelHandle.of("ollama-" + model.replace(':', '-')),
                16384, model);
    }

    /** A port that only answers the resource view; any call or warm-up would be a test error. */
    private static com.aresstack.askai.agent.model.port.ModelPort portWith(
            final com.aresstack.askai.agent.model.port.resource.SlotBinding... bindings) {
        return new com.aresstack.askai.agent.model.port.ModelPort() {
            public java.util.concurrent.CompletableFuture<com.aresstack.askai.agent.model.port.resource.SlotReservation>
                    reserve(com.aresstack.askai.agent.model.port.resource.SlotRequest request) {
                throw new AssertionError("no model call expected");
            }

            public com.aresstack.askai.agent.model.port.ModelCall chat(
                    com.aresstack.askai.agent.model.port.resource.SlotReservation reservation,
                    com.aresstack.askai.agent.model.port.ChatRequest request,
                    com.aresstack.askai.agent.model.port.ChatListener listener) {
                throw new AssertionError("no model call expected");
            }

            public com.aresstack.askai.agent.model.port.ModelCall chat(
                    com.aresstack.askai.agent.model.port.ChatRequest request,
                    com.aresstack.askai.agent.model.port.ChatListener listener) {
                throw new AssertionError("no model call expected");
            }

            public java.util.concurrent.CompletableFuture<Void> warm(
                    com.aresstack.askai.agent.model.port.ModelSlot slot) {
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }

            public com.aresstack.askai.agent.model.port.resource.ResourceSnapshot resources() {
                return new com.aresstack.askai.agent.model.port.resource.ResourceSnapshot(java.time.Instant.now(),
                        java.util.Collections.singletonList(new com.aresstack.askai.agent.model.port.resource
                                .ModelEndpoint("ollama", "Ollama",
                                com.aresstack.askai.agent.model.port.resource.ModelEndpoint.Kind.LOCAL, -1, true)),
                        java.util.Arrays.asList(bindings), null, null, true);
            }
        };
    }

    @Test
    public void submitOnAnEmptyConceptOrAnEmptyMissionIsRefusedWithAReason() {
        Fx fx = new Fx();
        fx.session.dispatch(ResearchCommandType.START, null);
        completeTurn(fx, 1L);

        assertFalse(fx.session.canApproveScopingBriefAndContinue());
        assertEquals(ScopingApprovalOutcome.CONCEPT_INCOMPLETE, fx.session.approveScopingBriefAndContinue());
        assertTrue(fx.session.scopingApprovalUnavailableReason().contains(ConceptFreezeHook.NO_CARDS));
        assertTrue(submitTag(fx).getTooltip().endsWith(ConceptFreezeHook.NO_CARDS));
        assertFalse(submitTag(fx).isEnabled());
        assertEquals(ResearchStateIds.SCOPING, fx.resources.currentState().getPhaseId());

        addCard(fx, "Tasks");
        assertEquals(ScopingApprovalOutcome.CONCEPT_INCOMPLETE, fx.session.approveScopingBriefAndContinue());
        assertTrue(fx.session.scopingApprovalUnavailableReason().contains(ConceptFreezeHook.NO_MISSION));

        assertEquals(null, fx.session.editMission("Real-time operating systems"));
        ConceptTestSupport.readyEmbedding(fx.session); // PR 12: submit-scope requires an embedding model
        assertTrue(submitTag(fx).isEnabled());
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());
        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());
    }

    @Test
    public void theHookAlsoRefusesARawSubmitScopeOnAnEmptyConcept() {
        Fx fx = new Fx();
        fx.session.dispatch(ResearchCommandType.START, null);
        completeTurn(fx, 1L);
        fx.session.editMission("A mission");

        com.aresstack.askai.research.backend.ResearchCommandDispatchResult refused =
                fx.session.dispatch(ResearchCommandType.SUBMIT_SCOPE, null);
        assertFalse(refused.isAccepted());
        assertEquals(ConceptFreezeHook.NO_CARDS, refused.getDetail());
        assertEquals(ResearchStateIds.SCOPING, fx.resources.currentState().getPhaseId());
    }

    @Test
    public void aGreetingAsTheFirstMessageShowsAsTheMissionAndCanBeEditedBeforeSubmit() {
        Fx fx = new Fx();
        fx.session.dispatch(ResearchCommandType.START, null);
        fx.session.submitPrompt("Hello there");
        completeTurn(fx, 1L);
        assertEquals("Hello there", fx.session.currentMission());

        assertEquals(null, fx.session.editMission("Plugin isolation in Java"));
        assertEquals("Plugin isolation in Java", fx.session.currentMission());
    }

    @Test
    public void submitPinsTheApprovedConceptAndTheDividerNamesTheRevision() throws Exception {
        Fx fx = new Fx();
        toSubmittableConcept(fx);
        FileConceptStore store = fx.session.conceptBranchService().store();
        long working = store.workingRevision();

        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());

        FrozenConcept frozen = fx.session.frozenConcept();
        ConceptPin pin = frozen.getPin();
        assertEquals(store.latestApprovedNumber(), pin.getApprovedRevision());
        assertEquals(FileConceptStore.sha256(store.latestApprovedContent()), pin.getContentHash());
        assertEquals(working, pin.getWorkingRevision());
        assertTrue("the node ids come from the frozen revision's identity",
                store.identityHistoryContent(pin.getWorkingRevision()) != null);
        assertEquals("Plugin isolation", frozen.getMission());
        assertEquals("en", frozen.getLanguage());
        assertTrue(fx.session.bookManifest().conceptPins().size() == 1);
        assertTrue("divider: " + fx.sink.infos, fx.sink.infos.toString()
                .contains("Phase 2: Sources, started by you (concept revision 1)"));
    }

    /** Round 6T: a card holding the mission's exclusions is no theme; its sub-cards go to the blacklist at submit. */
    @Test
    public void anExclusionCardsSubCardsGoToTheBlacklistAtSubmitAndTheDividerSaysSoOnce() throws Exception {
        Fx fx = new Fx();
        toSubmittableConcept(fx);
        // the mission names the sub-cards it leaves out; "tasks" names a theme card and stays off the blacklist
        assertEquals(null, fx.session.editMission("Plugin isolation. Desktop toolkits such as Swing and AWT are not "
                + "covered."));
        addCard(fx, "Out of scope");
        assertTrue(fx.session.conceptBranchService().addCards(java.util.Collections.singletonList("Out of scope"),
                java.util.Arrays.asList("Swing", "AWT", "tasks")).isApplied());

        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());

        java.util.List<String> exclusions = fx.session.currentScopeDraft().getExclusions();
        assertEquals(java.util.Arrays.asList("Swing", "AWT"), exclusions);
        FrozenConcept frozen = fx.session.frozenConcept();
        assertTrue(frozen.getPin().getBlacklist().toString(), frozen.getPin().getBlacklist().contains("Swing"));
        assertEquals(java.util.Arrays.asList("Tasks", "Applets"), planLabels(
                com.aresstack.askai.research.plan.ConceptPlanNodes.of(frozen.getApprovedDocument(),
                        frozen.getEffectiveDocument(), null, frozen.getMission(), frozen.getPin().getBlacklist())));
        assertEquals("infos: " + fx.sink.infos, 1, countContaining(fx.sink.infos,
                "The search plan treats the card \"Out of scope\" as what the mission excludes, not as a theme: no "
                        + "search, no coverage check, no primary source. Its sub-cards are on the blacklist: Swing, AWT."));

        // a reopen and a second submit say it once more, for the new transition, and add nothing twice
        assertTrue(fx.session.dispatch(ResearchCommandType.REOPEN_CONCEPT, null).isAccepted());
        toScopingRunning(fx);
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());
        assertEquals("infos: " + fx.sink.infos, 2, countContaining(fx.sink.infos, "\"Out of scope\""));
        assertEquals(1, java.util.Collections.frequency(fx.session.currentScopeDraft().getExclusions(), "Swing"));
    }

    /** A mission that leaves nothing out: a card titled like exclusions stays a theme and nothing is said. */
    @Test
    public void withoutAnExclusionInTheMissionTheCardStaysATheme() throws Exception {
        Fx fx = new Fx();
        toSubmittableConcept(fx);
        addCard(fx, "Exclusions");

        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());

        assertEquals("infos: " + fx.sink.infos, 0, countContaining(fx.sink.infos, "what the mission excludes"));
        FrozenConcept frozen = fx.session.frozenConcept();
        assertEquals(java.util.Arrays.asList("Tasks", "Applets", "Exclusions"), planLabels(
                com.aresstack.askai.research.plan.ConceptPlanNodes.of(frozen.getApprovedDocument(),
                        frozen.getEffectiveDocument(), null, frozen.getMission(), frozen.getPin().getBlacklist())));
    }

    /** The concept of round 6T: an exclusion card without sub-cards adds nothing to the blacklist. */
    @Test
    public void anEmptyExclusionCardIsNamedAtSubmitAndAddsNothingToTheBlacklist() throws Exception {
        Fx fx = new Fx();
        toSubmittableConcept(fx);
        assertEquals(null, fx.session.editMission("Plugin isolation. Applets in the browser are out of scope."));
        addCard(fx, "Exclusions");

        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());

        assertTrue(fx.session.currentScopeDraft().getExclusions().isEmpty());
        assertEquals("infos: " + fx.sink.infos, 1, countContaining(fx.sink.infos,
                "The search plan treats the card \"Exclusions\" as what the mission excludes, not as a theme: no "
                        + "search, no coverage check, no primary source."));
        assertEquals("infos: " + fx.sink.infos, 0, countContaining(fx.sink.infos, "sub-cards"));
        FrozenConcept frozen = fx.session.frozenConcept();
        assertEquals(java.util.Arrays.asList("Tasks", "Applets"), planLabels(
                com.aresstack.askai.research.plan.ConceptPlanNodes.of(frozen.getApprovedDocument(),
                        frozen.getEffectiveDocument(), null, frozen.getMission(), frozen.getPin().getBlacklist())));
    }

    @Test
    public void laterEditsNeverChangeThePhaseOneRecord() throws Exception {
        Fx fx = new Fx();
        toSubmittableConcept(fx);
        fx.session.addScopeExclusion("Applets");
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());
        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());
        ConceptBranchService concept = fx.session.conceptBranchService();
        long revision = concept.store().workingRevision();

        // every concept or mission write is refused outside Concept: UI, tool, service, history restore
        assertTrue(fx.session.editMission("Another mission") != null);
        assertFalse(concept.addCards(java.util.Collections.<String>emptyList(),
                java.util.Collections.singletonList("Late card")).isApplied());
        assertFalse(concept.replaceDocument("{\"title\":\"\",\"concept\":[]}", revision).isApplied());
        assertFalse(concept.restoreRevision(1L).isApplied());
        assertFalse(concept.renameNode(java.util.Collections.singletonList("Tasks"), "Jobs").isApplied());
        assertTrue(concept.writeRefusal().startsWith("Frozen at revision 1."));
        assertEquals(revision, concept.store().workingRevision());
        assertEquals("Frozen at revision 1. Reopen Concept to change it.", fx.session.conceptModeMessage());

        // the blacklist rule of Q2: a later entry can be added and removed, a recorded one stays
        assertEquals(null, fx.session.addScopeExclusion("Swing"));
        assertTrue(fx.session.currentScopeDraft().getExclusions().contains("Swing"));
        assertEquals(null, fx.session.removeScopeExclusion("Swing"));
        assertFalse(fx.session.currentScopeDraft().getExclusions().contains("Swing"));
        assertTrue(fx.session.removeScopeExclusion("Applets").contains("Reopen Concept"));
        assertTrue("an entry equal to a frozen card is refused",
                fx.session.addScopeExclusion("Tasks").contains("Reopen Concept"));

        // the session language changes, the record's working language does not
        fx.session.changeLanguage(com.aresstack.askai.research.agent.ResearchLanguage.GERMAN);
        FrozenConcept frozen = fx.session.frozenConcept();
        assertEquals("en", frozen.getLanguage());
        assertEquals("Plugin isolation", frozen.getMission());
        // PR 12: "+ Add" records the typed entry and its excluded facet (label and id)
        assertEquals(java.util.Arrays.asList("Applets", "applets"), frozen.getPin().getBlacklist());
        assertFalse(frozen.getEffectiveDocument().contains("Applets"));
        assertTrue(frozen.getApprovedDocument().contains("Applets"));
    }

    @Test
    public void reopenThenEditCreatesTheNextRevisionAndWithoutAnEditKeepsIt() throws Exception {
        Fx fx = new Fx();
        toSubmittableConcept(fx);
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());

        assertTrue(fx.session.dispatch(ResearchCommandType.REOPEN_CONCEPT, null).isAccepted());
        toScopingRunning(fx);
        assertEquals(java.util.Arrays.asList(ConceptFreezeHook.REOPENED_NOTE), fx.session.bookManifest().notes());
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());
        assertEquals(1, fx.session.frozenConcept().getRevision());
        assertTrue(fx.sink.infos.toString().contains("(concept revision 1, unchanged)"));

        assertTrue(fx.session.dispatch(ResearchCommandType.REOPEN_CONCEPT, null).isAccepted());
        toScopingRunning(fx);
        addCard(fx, "Scheduling");
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());
        assertEquals(2, fx.session.frozenConcept().getRevision());
        assertTrue(fx.sink.infos.toString().contains("(concept revision 2)"));
        assertEquals(3, fx.session.bookManifest().conceptPins().size());
    }

    @Test
    public void aDamagedManifestFailsClosedAndRefusesTheSubmit() throws Exception {
        Fx fx = new Fx();
        toSubmittableConcept(fx);
        File manifest = fx.session.bookManifest().file();
        java.nio.file.Files.write(manifest.toPath(), "{ not json".getBytes("UTF-8"));

        assertEquals(ScopingApprovalOutcome.TRANSITION_REJECTED, fx.session.approveScopingBriefAndContinue());
        assertEquals(ResearchStateIds.SCOPING, fx.resources.currentState().getPhaseId());
        assertEquals("{ not json", new String(java.nio.file.Files.readAllBytes(manifest.toPath()), "UTF-8"));
        assertTrue(hasApprovalProblem(fx));
    }

    @Test
    public void aWhitespaceOnlyBriefAlsoDoesNotBlockTheUsersCommand() {
        Fx fx = new Fx();
        fx.session.dispatch(ResearchCommandType.START, null);
        completeTurn(fx, 1L);
        fx.session.researchBriefStore().updateWorkingCopy("   \n  \t", 1000L);
        makeSubmittable(fx);

        assertTrue(fx.session.canApproveScopingBriefAndContinue());
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());
        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());
    }

    @Test
    public void outsideScopingTheActionReportsWrongPhase() {
        Fx fx = new Fx();
        fx.session.dispatch(ResearchCommandType.START, null);        // SCOPING/RUNNING
        completeTurn(fx, 1L);
        fx.session.researchBriefStore().updateWorkingCopy("# Brief\nx", 1000L);
        makeSubmittable(fx);
        fx.session.dispatch(ResearchCommandType.SUBMIT_SCOPE, null); // → RESEARCH (C5)
        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());

        assertFalse(fx.session.canApproveScopingBriefAndContinue());
        assertEquals(ScopingApprovalOutcome.WRONG_PHASE, fx.session.approveScopingBriefAndContinue());
        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());
    }

    @Test
    public void aForegroundAgentTurnInFlightReportsBusy() {
        Fx fx = new Fx();
        fx.session.dispatch(ResearchCommandType.START, null); // SCOPING/RUNNING
        fx.session.submitPrompt("Hasenhaltung");
        // Do NOT complete the turn: the user turn's agentTurnInFlight is still set.
        fx.session.researchBriefStore().updateWorkingCopy("# Brief\nx", 1000L);
        assertFalse("a foreground agent turn blocks the action",
                fx.session.canApproveScopingBriefAndContinue());
        assertEquals(ScopingApprovalOutcome.BUSY, fx.session.approveScopingBriefAndContinue());
        assertEquals(ResearchStateIds.SCOPING, fx.resources.currentState().getPhaseId());

        // Once the turn completes, the same brief makes the action legal.
        completeTurn(fx, 1L);
        makeSubmittable(fx);
        assertTrue(fx.session.canApproveScopingBriefAndContinue());
    }

    @Test
    public void onlyTheExplicitActionTransitions_modelOutputHasZeroEffect() {
        Fx fx = new Fx();
        fx.session.dispatch(ResearchCommandType.START, null); // SCOPING/RUNNING
        completeTurn(fx, 1L);
        fx.session.researchBriefStore().updateWorkingCopy("# Brief\nx", 1000L);
        makeSubmittable(fx);

        // Model output / advice — even a literal "weiter" — reaches the chat but must NOT move the phase.
        fx.session.onEvent(ResearchBackendEvent.builder(ResearchBackendEventType.ASSISTANT_MESSAGE)
                .envelope("evt-advice", "s1", "p1", 2L, 0L, 2L, null).text("weiter").build());
        assertEquals(ResearchStateIds.SCOPING, fx.resources.currentState().getPhaseId());
        assertEquals(ResearchStateIds.RUNNING, fx.resources.currentState().getStateId());

        // The visualizer never ran here (no inference port) — the transition is independent of it: only the
        // explicit click advances the phase, exactly once.
        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());
        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());
    }

    @Test
    public void theResultingPhaseComesFromTheStateMachineNotTheUi() {
        Fx fx = new Fx();
        toScopingRunningWithBrief(fx, "# Brief\nx");

        assertEquals(ScopingApprovalOutcome.SUCCESS, fx.session.approveScopingBriefAndContinue());

        // The authoritative, persisted memento IS RESEARCH; the session view-model only mirrors that truth.
        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());
        assertEquals("RESEARCH", fx.session.getState().getPhaseLabel());
    }

    // ------------------------------------------------------------------ real Swing path (the missing test)

    @Test
    public void theRealAccessoryButtonClickReachesTheLiveSessionAndTransitions() {
        Fx fx = new Fx();
        toScopingRunningWithBrief(fx, "# Brief\nHow does pf4j isolate plugins?");

        ScopingSupportView view = buildAccessoryView(fx); // the genuine host-built accessory + wiring
        JButton approve = view.getApproveButton();
        assertTrue("the accessory enables the action when the brief is ready", approve.isEnabled());
        assertTrue("the scoping accessory is visible during scoping", view.isVisible());

        approve.doClick(); // REAL click → accessory callback → live ResearchAgentSession → state machine

        assertEquals(ResearchStateIds.RESEARCH, fx.resources.currentState().getPhaseId());
        assertEquals(ResearchStateIds.RUNNING, fx.resources.currentState().getStateId());
        // PR 05: the tag surface stays demand-driven; in research/running it carries the user's exit.
        boolean finish = false;
        for (com.aresstack.askai.research.agent.ResearchActionTag tag : fx.session.availableActionTags()) {
            finish |= "finish-sources".equals(tag.getCommand());
        }
        assertTrue("research/running offers Finish sources", finish);
    }

    @Test
    public void aStaleEnabledButtonClickIsRejectedVisiblyNotAsASilentNoOp() {
        Fx fx = new Fx();
        toScopingRunningWithBrief(fx, "# Brief\nx");

        ScopingSupportView view = buildAccessoryView(fx);
        JButton approve = view.getApproveButton();
        assertTrue(approve.isEnabled());

        // A foreground turn starts WITHOUT the accessory refreshing — the button's enabled state is now a stale
        // snapshot. This is the real "clickable but nothing happens": the click must be REJECTED, VISIBLY.
        fx.session.submitPrompt("noch eine Frage"); // productive: sets agentTurnInFlight = true, no state event
        assertTrue("the stale snapshot still shows the button enabled", approve.isEnabled());
        int problemsBefore = fx.sink.problems.size();

        approve.doClick();

        assertEquals("no transition on a rejected click", ResearchStateIds.SCOPING,
                fx.resources.currentState().getPhaseId());
        assertTrue("the rejection is surfaced to the user, never a silent no-op",
                fx.sink.problems.size() > problemsBefore);
    }

    // ------------------------------------------------------------------ helpers

    /** Build the accessory exactly as the host does (contribution → accessory → live session wiring). */
    private static ScopingSupportView buildAccessoryView(Fx fx) {
        ComposerAccessory accessory = new ScopingComposerAccessoryContribution()
                .create(new FakeComposerContext(fx.session));
        return (ScopingSupportView) accessory.getComponent();
    }

    private static boolean hasApprovalProblem(Fx fx) {
        for (String problem : fx.sink.problems) {
            if (problem.startsWith("Concept not submitted")) {
                return true;
            }
        }
        return false;
    }

    private static com.aresstack.askai.research.agent.ResearchActionTag submitTag(Fx fx) {
        for (com.aresstack.askai.research.agent.ResearchActionTag tag : fx.session.availableActionTags()) {
            if ("submit-scope".equals(tag.getCommand())) {
                return tag;
            }
        }
        throw new AssertionError("no submit-scope tag");
    }

    private static void addCard(Fx fx, String name) {
        assertTrue(fx.session.conceptBranchService().addCards(java.util.Collections.<String>emptyList(),
                java.util.Collections.singletonList(name)).isApplied());
    }

    /** PR 07: one first-level card and a mission, the structural minimum of submit-scope. */
    static void makeSubmittable(Fx fx) {
        ConceptTestSupport.readyEmbedding(fx.session); // PR 12: submit-scope requires an embedding model
        addCard(fx, "Tasks");
        addCard(fx, "Applets");
        assertEquals(null, fx.session.editMission("Plugin isolation"));
    }

    private static void toSubmittableConcept(Fx fx) {
        fx.session.dispatch(ResearchCommandType.START, null);
        completeTurn(fx, 1L);
        makeSubmittable(fx);
    }

    /** After a reopen, bring Concept back to running (the state machine decides the edge). */
    private static void toScopingRunning(Fx fx) {
        if (!ResearchStateIds.RUNNING.equals(fx.resources.currentState().getStateId())) {
            assertTrue(fx.resources.currentState().getStateId(),
                    fx.session.dispatch(ResearchCommandType.START, null).isAccepted());
        }
        assertEquals(ResearchStateIds.SCOPING, fx.resources.currentState().getPhaseId());
        assertEquals(ResearchStateIds.RUNNING, fx.resources.currentState().getStateId());
    }

    /** SCOPING/NEW → SCOPING/RUNNING, deliver a terminal event, then store a real brief. */
    private static void toScopingRunningWithBrief(Fx fx, String brief) {
        fx.session.dispatch(ResearchCommandType.START, null);
        completeTurn(fx, 1L);
        fx.session.researchBriefStore().updateWorkingCopy(brief, 1000L);
        makeSubmittable(fx);
    }

    /** Deliver a terminal COMPLETED event so a pending {@code agentTurnInFlight} is cleared. */
    private static void completeTurn(Fx fx, long seq) {
        fx.session.onEvent(ResearchBackendEvent.builder(ResearchBackendEventType.COMPLETED)
                .envelope("evt-complete-" + seq, "s1", "p1", seq, 0L, seq, null).build());
    }

    // ------------------------------------------------------------------ fixture (productive resources)

    private static final class Fx {
        final InProcessMcpServerRegistry registry = new InProcessMcpServerRegistry();
        final RecordingBackend backend = new RecordingBackend();
        final RecordingSink sink = new RecordingSink();
        final ProductiveResearchSessionResources resources;
        final ResearchAgentSession session;

        Fx() {
            this(null);
        }

        Fx(com.aresstack.askai.agent.model.port.ModelPort port) {
            final ProductiveResearchSessionResources[] holder = new ProductiveResearchSessionResources[1];
            ResearchControlEndpoint control = new ResearchControlEndpoint(registry, "s1", 7L,
                    new ResearchControlContext() {
                        public String currentPhaseId() {
                            return holder[0] == null ? ResearchStateIds.SCOPING
                                    : holder[0].currentState().getPhaseId();
                        }

                        public String currentStateId() {
                            return holder[0] == null ? ResearchStateIds.NEW
                                    : holder[0].currentState().getStateId();
                        }

                        public String statusLine() {
                            return currentPhaseId() + "/" + currentStateId();
                        }

                        public com.aresstack.askai.plugin.api.agent.artifact.AgentArtifactStore artifactStore() {
                            return new ResearchArtifactStore();
                        }

                        public ResearchSourceRepository sourceRepository() {
                            return new com.aresstack.askai.research.sources.InMemoryResearchSourceRepository();
                        }

                        public String acceptCapture(String captureId) {
                            return null;
                        }
                    });
            control.open();
            resources = new ProductiveResearchSessionResources("s1", new OoResearchStateMachine("s1"),
                    null, null, null, tempProjectContext(), control, null, null, null);
            holder[0] = resources;
            session = new ResearchAgentSession(backend, null, new PlainHost(sink, port), "s1", "p1", resources);
            session.activate();
        }
    }

    /** Recording backend standing in for the ACP adapter (prompts + cancels only, like the real one). */
    private static final class RecordingBackend implements ResearchSessionBackend {
        public ResearchSessionHandle createSession(ResearchProjectRequest request,
                                                   ResearchSessionListener listener) {
            final String sessionId = request.getSessionId();
            final String projectId = request.getProjectId();
            return new ResearchSessionHandle() {
                public String getSessionId() {
                    return sessionId;
                }

                public String getProjectId() {
                    return projectId;
                }
            };
        }

        public boolean canExecute(ResearchSessionHandle handle, ResearchCommandType command) {
            return false;
        }

        public void executeCommand(ResearchSessionHandle handle, ResearchCommandType command) {
            throw new AssertionError("the productive bridge must never route through the backend");
        }

        public void submitPrompt(ResearchSessionHandle handle, ResearchPrompt prompt) {
        }

        public void approve(ResearchSessionHandle handle, String approvalId) {
        }

        public void reject(ResearchSessionHandle handle, String approvalId, String reason) {
        }

        public void pause(ResearchSessionHandle handle) {
        }

        public void resume(ResearchSessionHandle handle) {
        }

        public void cancel(ResearchSessionHandle handle) {
        }

        public void close(ResearchSessionHandle handle) {
        }
    }

    /** A file-backed project context in a fresh temp directory (the productive contract). */
    private static com.aresstack.askai.research.store.ResearchProjectContext tempProjectContext() {
        try {
            File dir = java.nio.file.Files.createTempDirectory("askai-research-test").toFile();
            return com.aresstack.askai.research.store.ResearchProjectContext.open("s1", dir);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }

    // ------------------------------------------------------------------ composer accessory context (real wiring)

    private static final class FakeComposerContext implements ComposerAccessoryContext {
        private final AgentSession session;

        FakeComposerContext(AgentSession session) {
            this.session = session;
        }

        public AgentSession getSession() {
            return session;
        }

        public UiExecutor getUiExecutor() {
            return new UiExecutor() {
                public void execute(Runnable runnable) {
                    runnable.run();
                }

                public void assertUiThread() {
                }

                public boolean isUiThread() {
                    return true;
                }
            };
        }

        public ThemeService getThemeService() {
            return null;
        }

        public MarkdownViewFactory getMarkdownViewFactory() {
            return null;
        }
    }

    // ------------------------------------------------------------------ minimal host + problem-recording sink

    private static final class PlainHost implements AgentHostContext {
        private final AgentConversationSink sink;
        private final com.aresstack.askai.agent.model.port.ModelPort port;

        PlainHost(AgentConversationSink sink, com.aresstack.askai.agent.model.port.ModelPort port) {
            this.sink = sink;
            this.port = port;
        }

        @Override
        public <T> T getService(Class<T> type) {
            return type == com.aresstack.askai.agent.model.port.ModelPort.class ? type.cast(port) : null;
        }

        public UiExecutor getUiExecutor() {
            return new UiExecutor() {
                public void execute(Runnable runnable) {
                    runnable.run();
                }

                public void assertUiThread() {
                }

                public boolean isUiThread() {
                    return true;
                }
            };
        }

        public ThemeService getThemeService() {
            return null;
        }

        public MarkdownViewFactory getMarkdownViewFactory() {
            return null;
        }

        public NotificationService getNotificationService() {
            return null;
        }

        public WorkspaceStateStore getStateStore() {
            return null;
        }

        public PluginPathService getPluginPathService() {
            return null;
        }

        public AgentConversationSink getConversationSink() {
            return sink;
        }
    }

    /** Records the visible problems, so a rejected click can be asserted to be non-silent. */
    private static final class RecordingSink implements AgentConversationSink {
        final List<String> problems = new ArrayList<String>();
        final List<String> infos = new ArrayList<String>();
        final List<String> technical = new ArrayList<String>();

        @Override
        public void appendInfoMessage(String messageId, String markdown) {
            infos.add(markdown);
        }

        @Override
        public void appendTechnicalLog(String line) {
            technical.add(line);
        }

        public void appendUserMessage(String messageId, String markdown) {
        }

        public void appendAssistantMessage(String messageId, String markdown) {
        }

        public void startThinking(String activityId, String title) {
        }

        public void updateThinking(String activityId, String text) {
        }

        public void finishThinking(String activityId, String summary) {
        }

        public void startToolActivity(String activityId, String title, String explanation) {
        }

        public void updateToolActivity(String activityId, String title, String explanation) {
        }

        public void completeToolActivity(String activityId, String summary) {
        }

        public void failToolActivity(String activityId, String summary) {
        }

        public void requestApproval(String approvalId, String prompt) {
        }

        public void showProblem(String problemId, String publicMessage) {
            problems.add(publicMessage);
        }
    }
}
