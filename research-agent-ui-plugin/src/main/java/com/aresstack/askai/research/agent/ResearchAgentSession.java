package com.aresstack.askai.research.agent;

import com.aresstack.askai.plugin.api.agent.AgentArtifact;
import com.aresstack.askai.plugin.api.agent.AgentConversationSink;
import com.aresstack.askai.plugin.api.agent.AgentHostContext;
import com.aresstack.askai.plugin.api.agent.AgentSession;
import com.aresstack.askai.plugin.api.agent.AgentSessionContext;
import com.aresstack.askai.plugin.api.agent.AgentStateSnapshot;
import com.aresstack.askai.plugin.api.agent.ChatSubmissionTarget;
import com.aresstack.askai.plugin.api.agent.SubmissionAvailability;
import com.aresstack.askai.plugin.api.agent.artifact.AgentArtifactStore;
import com.aresstack.askai.plugin.api.agent.command.CommandExecutionResult;
import com.aresstack.askai.plugin.api.service.UiExecutor;
import com.aresstack.askai.research.backend.ResearchBackendEvent;
import com.aresstack.askai.research.backend.ResearchProjectRequest;
import com.aresstack.askai.research.backend.ResearchPrompt;
import com.aresstack.askai.research.backend.ResearchScheduler;
import com.aresstack.askai.research.backend.ResearchSessionBackend;
import com.aresstack.askai.research.backend.ResearchSessionHandle;
import com.aresstack.askai.research.backend.ResearchSessionListener;
import com.aresstack.askai.research.state.ResearchCommandType;
import com.aresstack.askai.research.state.ResearchPhase;
import com.aresstack.askai.research.state.ResearchRunState;

import java.util.ArrayList;
import java.util.List;

/**
 * A research {@link AgentSession} backed by the existing deterministic {@link ResearchSessionBackend}. It owns
 * no chat surface and no composer: backend events are marshalled onto the UI thread via {@link UiExecutor} and
 * pushed into the shared chat through the {@link AgentConversationSink}, with the same late/duplicate/foreign
 * guards the workspace controller uses. Slash commands call the typed control methods here (never raw strings),
 * which reach {@code DefaultResearchStateMachine} through the backend.
 */
public final class ResearchAgentSession implements AgentSession, ResearchSessionListener,
        com.aresstack.askai.research.backend.ResearchSessionCommandPort {

    private final ResearchSessionBackend backend;
    private final ResearchScheduler ownedScheduler;
    private final AgentConversationSink sink;
    private final UiExecutor uiExecutor;
    private final ResearchProjectRequest request;
    private final List<AgentArtifact> artifacts = ResearchArtifacts.all();
    private final AgentArtifactStore artifactStore = new ResearchArtifactStore();
    private final com.aresstack.askai.research.sources.ResearchSourceRepository sourceRepository =
            new com.aresstack.askai.research.sources.InMemoryResearchSourceRepository();
    private final ChatSubmissionTarget chatTarget = new ResearchChatTarget();

    /** This session's OWN live language + the playbook bound to it (never static, never shared). */
    private final SessionResearchLanguage sessionLanguage;
    private final ResearchPlaybook playbook;

    // View-model (updated only on the UI thread from backend events). The hierarchical OO memento is the single
    // source of truth: phase, exact state, precise continuation and the pending approval id all come from it.
    private final com.aresstack.askai.research.state.oo.ResearchStateFactory stateFactory =
            com.aresstack.askai.research.state.oo.ResearchStateFactory.getInstance();
    private com.aresstack.askai.research.state.oo.ResearchStateMemento state =
            stateFactory.snapshot(stateFactory.initialPhase(), 0L);
    private String problemMessage = "";
    private long revision;
    private long lastSequence = -1L;

    private final java.util.concurrent.CopyOnWriteArrayList<Runnable> stateListeners =
            new java.util.concurrent.CopyOnWriteArrayList<Runnable>();

    private ResearchSessionHandle handle;
    private boolean started;
    // Volatile: set on close() (possibly off-EDT) and read by late async browser/agent callbacks on the EDT —
    // a callback that arrives after the tab closed must apply nothing.
    private volatile boolean disposed;
    private final com.aresstack.askai.plugin.api.service.WorkspaceStateStore hostStateStore;
    private final AgentHostContext hostContext;
    /** This session's id — used to unregister from the host active-session registry on close. */
    private final String sessionId;
    /** The host CHAT id this session belongs to: its PUBLIC id for external (MCP) addressing; may be "". */
    private final String chatSessionId;
    /** This session's entry in the public session directory (productive only), or null. */
    private volatile com.aresstack.askai.research.mcp.ResearchBotSessionRegistration botRegistration;
    /** The structured command/state/history gateway onto THIS session (productive only), or null. */
    private com.aresstack.askai.research.mcp.ResearchBotSessionGateway botGateway;
    /** The ChatGPT connector's own gateway (PR 06): same port, surface CHATGPT_CONNECTOR. */
    private com.aresstack.askai.research.mcp.ResearchBotSessionGateway connectorGateway;
    /** Productive mode only: the session's OWN generation-scoped resources (state authority + processes). */
    private final com.aresstack.askai.research.host.ProductiveResearchSessionResources productiveResources;

    /**
     * @param ownedScheduler a scheduler this session must shut down on {@link #close()} (the production path),
     *                        or {@code null} when the scheduler is owned elsewhere (tests inject their own).
     */
    public ResearchAgentSession(ResearchSessionBackend backend, ResearchScheduler ownedScheduler,
                                AgentHostContext host, String sessionId, String projectId) {
        this(backend, ownedScheduler, host, sessionId, projectId, null);
    }

    /**
     * Productive constructor: the session OWNS the resources (closed last on {@link #close()}) and routes
     * structured commands to the resources' state machine — the single transition authority.
     */
    public ResearchAgentSession(ResearchSessionBackend backend, ResearchScheduler ownedScheduler,
                                AgentHostContext host, String sessionId, String projectId,
                                com.aresstack.askai.research.host.ProductiveResearchSessionResources resources) {
        this(backend, ownedScheduler, host, sessionId, projectId, resources, "");
    }

    /**
     * @param chatSessionId the host CHAT session id (the stable chat UUID) this session belongs to. It is
     *                      the PUBLIC id under which the session registers in the
     *                      {@link com.aresstack.askai.research.mcp.ResearchBotSessionDirectory}, so an
     *                      external client can address exactly this session. Empty = not published (fake
     *                      sessions, unit tests).
     */
    public ResearchAgentSession(ResearchSessionBackend backend, ResearchScheduler ownedScheduler,
                                AgentHostContext host, String sessionId, String projectId,
                                com.aresstack.askai.research.host.ProductiveResearchSessionResources resources,
                                String chatSessionId) {
        this.chatSessionId = chatSessionId == null ? "" : chatSessionId.trim();
        this.backend = backend;
        this.ownedScheduler = ownedScheduler;
        this.hostContext = host;
        this.sessionId = sessionId;
        this.sink = host.getConversationSink();
        this.uiExecutor = host.getUiExecutor();
        this.hostStateStore = host.getStateStore();
        com.aresstack.askai.research.host.ResearchRuntimeSettings.applyCamoufoxFolder(hostStateStore);
        // Session-LOCAL language: seeded from the persisted default, then owned by THIS session alone —
        // two parallel research tabs switch independently, nothing is process-global.
        this.sessionLanguage = new SessionResearchLanguage(ResearchLanguage.fromCode(
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadLanguage(
                        host.getStateStore())));
        this.playbook = new ResearchPlaybook(sessionLanguage);
        this.narrator = new StaticNarrator(playbook);
        this.scoping = new ScopingConversation(narrator);
        this.productiveResources = resources;
        this.request = new ResearchProjectRequest(sessionId, projectId, "Research project");
        if (resources != null) {
            this.state = resources.currentState(); // one truth from the start
            restorePhaseJournal(); // the phase attribution of earlier messages, before anything is recorded
            wireBrowserActivity(resources);
            // C5: when the live outline projection was rebuilt (worker thread), let every state listener —
            // including an open Live Outline artifact view — re-read; marshalled like any other refresh.
            // Issue #33: hand the session's derived-action commands to the resources so the internal
            // service-MCP endpoint can invoke the SAME use cases as the UI buttons.
            resources.setDerivedActions(derivedActions);
            // Plan PR 24: outline_regenerate_chapter runs the same chapter service as the Outline tab.
            resources.setOutlineChapterService(this::outlineChapterService);
            // Konzeptpapier: a committed concept edit (agent MCP tool) refreshes the views like any
            // other state change — marshalled to the EDT like every other refresh.
            resources.setConceptChangedListener(new Runnable() {
                public void run() {
                    uiExecutor.execute(new Runnable() {
                        public void run() {
                            fireStateChanged();
                        }
                    });
                }
            });
            // PR 06 (D2): each external surface gets its OWN gateway, which passes BOT and its surface —
            // the session's bot-control endpoint (through the resources) and the app-wide ChatGPT
            // connector (through the session directory, see activate()).
            this.botGateway = newBotGateway(com.aresstack.askai.research.state.CommandSurface.BOT_CONTROL);
            this.connectorGateway =
                    newBotGateway(com.aresstack.askai.research.state.CommandSurface.CHATGPT_CONNECTOR);
            wireTransitionEngine(resources);
            resources.setSessionGateway(botGateway);
            // The one-command exclusion facade: exclude_topic/resolve_concept_conflict reach the
            // session (which owns coordinator, concept service and conflict registry) via this
            // port — never a second scope instance.
            resources.setScopeCommandPort(new com.aresstack.askai.research.mcp.ScopeCommandPort() {
                public String excludeTopic(String topic) {
                    return excludeTopicCommand(topic);
                }

                public String resolveConceptConflict(String conflictId, String decision) {
                    return resolveConceptConflictCommand(conflictId, decision);
                }

                public String offerSearches(String suggestionsJson) {
                    return offerSearchesCommand(suggestionsJson);
                }

                public java.util.List<String> blacklistedTerms() {
                    return currentBlacklistTerms();
                }

                @Override
                public void conceptToolLog(String line) {
                    technicalLog(line);
                }

                @Override
                public String scopeProbe(java.util.List<String> terms) {
                    return scopeProbeCommand(terms);
                }

                @Override
                public String searchScopeBegin() {
                    return ResearchAgentSession.this.searchScopeBegin();
                }

                @Override
                public String searchScopeEvaluate(String handle, String lane,
                                                  String itemsJson) {
                    return ResearchAgentSession.this.searchScopeEvaluate(handle, lane,
                            itemsJson);
                }

                @Override
                public String searchScopeEnd(String handle) {
                    return ResearchAgentSession.this.searchScopeEnd(handle);
                }

                @Override
                public String requestResearch(String query, String node) {
                    return requestResearchCommand(query, node);
                }

                @Override
                public String blacklistAdd(String entry) {
                    return blacklistAddCommand(entry);
                }

                @Override
                public String sectionRewrite(String section, String comment) {
                    return sectionRewriteCommand(section, comment);
                }

                @Override
                public String searchPlanOverview() {
                    com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
                    try {
                        return queue == null ? null : queue.overview();
                    } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
                        return null;
                    }
                }

                @Override
                public String frozenConceptSummary() {
                    try {
                        com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
                        return frozen == null ? null : frozen.summary();
                    } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
                        return null;
                    }
                }
            });
            resources.setProjectionUpdateListener(new Runnable() {
                public void run() {
                    uiExecutor.execute(new Runnable() {
                        public void run() {
                            fireStateChanged();
                        }
                    });
                }
            });
            topicDiscovery(); // D6: bind the shared topic analysis to this session's concept, fence and settings
        }
    }

    /** The session's OWN live language — the toolbar switch mutates exactly this, nothing global. */
    public SessionResearchLanguage getSessionLanguage() {
        return sessionLanguage;
    }

    /**
     * Live language switch: host texts and narrations of THIS session pick it up on the next
     * utterance; already rendered history stays untouched. The runtime agent is synchronised
     * best-effort via a {@code set_language} service command — no chat turn, no history entry, no
     * state-machine command; a fake backend's submitServiceCommand is a no-op. The choice ALSO
     * becomes the persisted default for NEW chats (same key as the gear settings' combo): a user
     * who switched to German is greeted in German by the next session too — a fresh chat ignoring
     * yesterday's explicit choice was terrible UX.
     */
    public void changeLanguage(ResearchLanguage value) {
        sessionLanguage.change(value);
        com.aresstack.askai.research.host.ResearchRuntimeSettings.saveLanguage(
                hostStateStore, value.getCode());
        publishSessionLanguage();
        publishScopeFence(); // the model must see the scope the HOST holds, from the very first turn
    }

    /**
     * Tell the runtime agent THIS session's working language. Sent at session start too, not only on a
     * switch: the runtime starts on its English default, so a session configured as German produced an
     * English greeting and English suggestion labels until the user happened to toggle the language.
     */
    private void publishSessionLanguage() {
        if (handle == null || disposed) {
            return;
        }
        backend.submitServiceCommand(handle,
                com.aresstack.askai.research.search.ResearchServiceCommandWire.setLanguage(
                        sessionLanguage.currentLanguage().getCode()));
    }

    /**
     * Surface the lazy browser lifecycle as a transient chat activity: a "Starte Browser…" thinking bubble
     * when the browser starts on the first browser command, finished with "Browser bereit." on READY (or a
     * visible problem on failure). The runtime fires these on its owner thread; we marshal onto the EDT.
     */
    private void wireBrowserActivity(
            com.aresstack.askai.research.host.ProductiveResearchSessionResources resources) {
        if (resources.getBrowser() == null) {
            return; // fake/unit resources without a browser runtime
        }
        resources.getBrowser().setListener(
                new com.aresstack.askai.research.host.BrowserRuntimePort.Listener() {
                    public void onStarting(long generation) {
                        final String id = "browser-start-" + generation;
                        onUi(new Runnable() {
                            public void run() {
                                if (disposed) {
                                    return; // tab closed while the browser was starting: post nothing
                                }
                                sink.startThinking(id, playbook.browserStarting());
                            }
                        });
                    }

                    public void onReady(final long generation) {
                        onUi(new Runnable() {
                            public void run() {
                                if (disposed) {
                                    return; // a late READY after close must not post into a closed sink
                                }
                                sink.finishThinking("browser-start-" + generation,
                                        playbook.browserReady());
                            }
                        });
                    }

                    public void onFailed(final long generation, final String detail) {
                        onUi(new Runnable() {
                            public void run() {
                                if (disposed) {
                                    return; // a late failure after close applies nothing
                                }
                                sink.finishThinking("browser-start-" + generation, "");
                                sink.showProblem(publish("browser-start-" + generation),
                                        playbook.browserFailed(detail));
                            }
                        });
                    }

                    public void onStopped(long generation) {
                        // Nothing to show: the run outcome card already tells the user the run ended.
                    }
                });
    }

    private void onUi(Runnable runnable) {
        if (uiExecutor != null) {
            uiExecutor.execute(runnable);
        } else {
            runnable.run();
        }
    }

    /** Plugin-internal: the host's persisted state store (used by the runtime settings view). */
    /** The immutable settings snapshot of THIS session, or null (fake backend / not started). */
    public com.aresstack.askai.browser.search.SearchProcessingProfileSnapshot getActiveSearchProfile() {
        return productiveResources == null ? null : productiveResources.getSearchProfile();
    }

    public com.aresstack.askai.plugin.api.service.WorkspaceStateStore getHostStateStore() {
        return hostStateStore;
    }

    /** Plugin-internal: a host runtime service (e.g. the reranker model catalog), or null. */
    public <T> T getHostService(Class<T> type) {
        return hostContext == null ? null : hostContext.getService(type);
    }

    // ------------------------------------------------------------------ AgentSession lifecycle

    @Override
    public void activate() {
        if (disposed || started) {
            return;
        }
        // Mark started BEFORE createSession: the backend emits the initial START event synchronously, so the
        // listener must already accept it even though the handle field is assigned only when the call returns.
        started = true;
        handle = backend.createSession(request, this);
        // BEFORE any turn: the runtime must know the session language, otherwise its English default
        // decides the greeting and the suggestion labels of a German session.
        publishSessionLanguage();
        // PR 06 (D3): the recovery pass runs BEFORE any job or command — it commits a transition the
        // memento names, re-runs open effects and dispatches a chained START_* a crash interrupted.
        // An unreadable memento or transition journal blocks the session with a repair hint.
        if (productiveResources != null) {
            String blocked = productiveResources.transitions().blockedReason();
            if (blocked != null) {
                problemMessage = blocked;
                if (sink != null) {
                    sink.showProblem("research-project-blocked", blocked);
                }
                return; // starts nothing: no registration, no restore, no turn
            }
            // the listeners of a recovered chained start need the stored research question
            if (problemMessage.isEmpty()) {
                restoreProjectMetadata();
            }
            technicalLog("[transition] " + productiveResources.transitions().recover());
            if (phaseJournalProblem != null && sink != null) {
                sink.showProblem("research-phase-journal-corrupt", phaseJournalProblem);
            }
        }
        // The session is now driveable: publish it under its CHAT id so external clients (the public
        // ChatGPT connector) can address exactly this session. Registration is independent of whether the
        // connector listener is running — switching it on later still finds everything that is live.
        if (botGateway != null && !chatSessionId.isEmpty()) {
            botRegistration = com.aresstack.askai.research.mcp.ResearchBotSessionDirectory.get()
                    .register(chatSessionId, sessionId, connectorGateway);
        }
        // Wire the user web search onto the productive backend transport (a #RSC1# service command through the backend transport).
        // Transport-agnostic: a fake/clickdummy backend's submitServiceCommand is a no-op. Tests may override
        // the port AFTER activate().
        this.manualWebSearchPort = new com.aresstack.askai.research.search.BackendManualWebSearchPort(
                backend, handle);
        restoreManualSearchedQueries(); // covered queries survive a restart (each source remembers its query)
        String parkedPlanStart = pendingSearchPlanStart;
        if (parkedPlanStart != null) {
            pendingSearchPlanStart = null;
            startSearchPlanWhenActive(parkedPlanStart); // the productive search port exists now
        }
        wireToolActivityReadAloud();
        if (productiveResources != null && problemMessage.isEmpty()) {
            // Still restore the persisted assignment (question + focus areas) so a resumed project keeps its
            // scope for continuation; the scoping ceremony is no longer host-driven.
            // (the persisted assignment was restored before the recovery pass, see above)
            // Show the last PERSISTED visualization (possibly stale) — never regenerate on open (issue #29).
            restorePersistedVisualization();
            // A fresh chat (SCOPING/NEW) stays EMPTY: no bootstrap turn, no model call. The former greeting
            // asked for a topic the user was about to name anyway, cost a model call on every new chat and sat
            // in the context of the real first turn. The scoping starts with the user's first message (see
            // startScopingOnFirstMessage).
            com.aresstack.askai.research.state.oo.ResearchStateMemento current =
                    productiveResources.currentState();
            boolean freshState =
                    com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING.equals(current.getPhaseId())
                    && com.aresstack.askai.research.state.oo.ResearchStateIds.NEW.equals(current.getStateId());
            // A fresh chat (SCOPING/NEW) stays EMPTY: no bootstrap turn, no model call. The user writes first;
            // the scoping starts with the user's first message (see startScopingOnFirstMessage).
            if (!freshState) {
                // Restored session: the conversation text comes back from the persisted transcript, but the
                // interactive buttons do not. Re-derive the decision buttons from the live state
                // (non-persisted, so they never duplicate/accumulate across restarts), and bring back the
                // display-only scoping tags (persisted separately; the runtime does not re-emit them).
                restoreScopingProjection();
                showRestoredActionsIfAny();
            }
        }
    }

    /** Speaks a CLICKED yellow tag — assertive delivery, session language, settings-gated. */
    private final ReadAloudVoice tagVoice = new ReadAloudVoice();
    /** Test seam: (text, languageCode) — replaces the background speaker thread when set. */
    private volatile java.util.function.BiConsumer<String, String> tagSpeakerOverride;
    /** The sky's LIVE Play/Pause wish, mirrored by the accessory. */
    private volatile boolean readAloudActive;

    public void setTagSpeakerForTest(java.util.function.BiConsumer<String, String> override) {
        this.tagSpeakerOverride = override;
    }

    /** The accessory mirrors the sky's Play/Pause wish here — the tag-reading gate reads it. */
    public void setReadAloudActive(boolean active) {
        this.readAloudActive = active;
    }

    /**
     * Read a clicked YELLOW tag aloud (Research Agent settings → General, default ON): the host's
     * speech output with the ASSERTIVE delivery, the plugin's Windows voice as the usual
     * fallback. The setting is read per click — no restart. Called by the yellow SEARCH
     * SUGGESTION tags above the composer and by the amber activity bubbles in the transcript.
     */
    public void readSearchTagAloud(final String text) {
        if (text == null || text.trim().isEmpty()
                || !com.aresstack.askai.research.host.ResearchRuntimeSettings
                        .loadReadSearchTagsOnClick(hostStateStore)) {
            return;
        }
        // Sub-option (default ON): tags speak only while the user actually USES the speech
        // output — Play pressed in the sky, or automatic reading enabled centrally. Off: always.
        if (com.aresstack.askai.research.host.ResearchRuntimeSettings
                .loadReadTagsOnlyWhenReadAloudActive(hostStateStore)
                && !isReadAloudInUse()) {
            return;
        }
        final String language = sessionLanguage.currentLanguage().getCode();
        java.util.function.BiConsumer<String, String> override = tagSpeakerOverride;
        if (override != null) {
            override.accept(text, language); // tests observe the trigger + extracted text HERE
            return;
        }
        Thread speaker = new Thread(new Runnable() {
            public void run() {
                tagVoice.speakEmphatic(text, language);
            }
        }, "askai-tag-voice");
        speaker.setDaemon(true);
        speaker.start();
    }

    /** Play pressed in this session's sky, OR automatic reading enabled in the central settings. */
    private boolean isReadAloudInUse() {
        if (readAloudActive) {
            return true;
        }
        com.aresstack.askai.agent.model.speech.SpeechSynthesisPort port = getHostService(
                com.aresstack.askai.agent.model.speech.SpeechSynthesisPort.class);
        return port != null && port.isReadAloudActiveByDefault();
    }

    private void wireToolActivityReadAloud() {
        tagVoice.setModelVoice(getHostService(
                com.aresstack.askai.agent.model.speech.SpeechSynthesisPort.class));
        if (sink == null) {
            return;
        }
        sink.setToolActivityClickListener(
                new com.aresstack.askai.plugin.api.agent.AgentConversationSink
                        .ToolActivityClickListener() {
                    public void toolActivityClicked(String title, String explanation) {
                        readSearchTagAloud(title);
                    }
                });
    }

    /**
     * On restore, the decision buttons re-derive from the LIVE state through the semantic command resolver
     * (the red action tags). States without a user decision (running, terminal) show nothing.
     */
    private void showRestoredActionsIfAny() {
        // Issue #34-style unification: NO chat card anymore — the red action tags above the composer are
        // the ONE surface for restored/pending decisions. They re-derive from the live state on every
        // state-change notification, so firing one here is all a restore needs.
        fireStateChanged();
    }

    /**
     * The currently available ACTIONS as red tags — ONE derivation for the accessory surface AND the MCP
     * session_state answer. Every tag is a command of the synchronized command surface; a command that is
     * not allowed right now yields no tag. The submit-scope tag is the one deliberate disabled-with-reason
     * case (visible during scoping, greyed with the concrete blocker as tooltip), so scoping never shows an
     * unexplained dead end.
     */
    public java.util.List<ResearchActionTag> availableActionTags() {
        java.util.List<ResearchActionTag> tags = new java.util.ArrayList<ResearchActionTag>();
        if (disposed || (productiveResources != null && productiveResources.isClosed())) {
            return tags;
        }
        // An OPEN concept conflict leads: the pending question gets two visible decision
        // buttons (like a pending approval — a request-bound decision, never a workflow state).
        // Candidates from reconciliation never arm anything (the candidate/open model).
        if (hasOpenConflict()) {
            tags.add(new ResearchActionTag("resolve-conflict-remove",
                    playbook.isGerman() ? "Aus Konzept entfernen" : "Remove from concept",
                    playbook.isGerman()
                            ? "Den ausgeschlossenen Begriff auch aus dem Konzept entfernen"
                            : "Also remove the excluded term from the concept", true));
            tags.add(new ResearchActionTag("resolve-conflict-keep",
                    playbook.isGerman() ? "Unterdrückt stehen lassen" : "Keep (suppressed)",
                    playbook.isGerman()
                            ? "Der Eintrag bleibt im Konzept; die Recherche dazu bleibt "
                                    + "unterdrückt"
                            : "The entry stays in the concept; research on it remains "
                                    + "suppressed", true));
        }
        if (resolveSemanticCommand("submit-scope") != null) {
            String reason = scopingApprovalUnavailableReason();
            tags.add(new ResearchActionTag("submit-scope", playbook.actionLabel("submit-scope"),
                    reason.isEmpty() ? "Approve the concept and start the search" : reason,
                    reason.isEmpty()));
        }
        // D1: the user exits of every phase and the gate decisions become buttons; no tag ever
        // dispatches PAUSE or CANCEL. Each tag exists exactly where its command is allowed.
        addTagIfAvailable(tags, "finish-sources", playbook.actionLabel("finish-sources"));
        addTagIfAvailable(tags, "finish-outline", playbook.actionLabel("finish-outline"));
        addTagIfAvailable(tags, "finish-document", playbook.actionLabel("finish-document"));
        String phaseId = currentAllowedPhaseId();
        addTagIfAvailable(tags, "approve", playbook.actionLabel("approve-" + phaseId));
        addTagIfAvailable(tags, "request-changes", playbook.actionLabel("request-changes"));
        addTagIfAvailable(tags, "continue", playbook.actionLabel("continue-" + phaseId));
        addTagIfAvailable(tags, "retry", playbook.actionLabel("retry"));
        addTagIfAvailable(tags, "resume", playbook.actionLabel("resume"));
        for (String id : outcomeOffers) {
            tags.add(new ResearchActionTag(id, playbook.actionLabel(id), "", true));
        }
        com.aresstack.askai.research.review.PostSearchReviewStatus reviewStatus = postSearchReviewStatus();
        if (reviewStatus.isOffered()) {
            boolean retry =
                    reviewStatus == com.aresstack.askai.research.review.PostSearchReviewStatus.RETRYABLE;
            tags.add(new ResearchActionTag("review-sources",
                    reviewLabel(retry), reviewExplanation(retry), true));
        }
        // Z4c: the explicit scope check — SCOPING only, user-initiated, flips to its own cancel
        // while running (its request-scoped lifecycle, never the foreground chat stop).
        if (scopeCheckOffered()) {
            if (scopeCheckInFlight.get()) {
                tags.add(new ResearchActionTag("cancel-scope-check",
                        playbook.isGerman() ? "Prüfung abbrechen" : "Cancel scope check",
                        playbook.isGerman()
                                ? "Die laufende Themenraum-Prüfung abbrechen"
                                : "Cancel the running topic-space check", true));
            } else {
                tags.add(new ResearchActionTag("check-scope",
                        playbook.isGerman() ? "Themenraum prüfen" : "Check topic space",
                        playbook.isGerman()
                                ? "Den ausgehandelten Themenraum breit auf Lücken prüfen "
                                        + "(dauert etwa 1–2 Minuten)"
                                : "Check the negotiated topic space broadly for gaps "
                                        + "(takes about 1-2 minutes)", true));
            }
        }
        // #42: the topics-from-sources action — only when the background analysis is enabled
        // AND a prepared topic snapshot actually exists (the click consumes, never computes).
        if (topicDiscoveryOffered()) {
            tags.add(new ResearchActionTag("discover-topics",
                    playbook.isGerman() ? "Themen aus Quellen" : "Topics from sources",
                    playbook.isGerman()
                            ? "Zeigt die aus den bisherigen Quellen entdeckten Themenfelder "
                                    + "als Vorschläge — du entscheidest, was ins Konzept kommt"
                            : "Shows the topic areas discovered in the sources so far as "
                                    + "suggestions — you decide what enters the concept",
                    true));
        }
        if (productiveResources == null) {
            return tags;
        }
        // PR 06 (D3): a tag carries the revision it was derived for; clicking a stale one is refused
        long seen = productiveResources.currentState().getRevision();
        java.util.List<ResearchActionTag> stamped = new java.util.ArrayList<ResearchActionTag>(tags.size());
        for (ResearchActionTag tag : tags) {
            stamped.add(tag.withRevision(seen));
        }
        return stamped;
    }

    /** #42/PR 20: the last stored snapshot with topics — never a computation, no setting anymore. */
    private boolean topicDiscoveryOffered() {
        if (productiveResources == null || productiveResources.isClosed()
                || !com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING
                        .equals(state.getPhaseId())) {
            return false;
        }
        com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery discovery =
                productiveResources.topicDiscovery();
        if (discovery == null) {
            return false;
        }
        com.aresstack.askai.research.knowledge.processing.live.FileTopicSnapshotStore
                .TopicSnapshot snapshot = discovery.current();
        return snapshot != null && !snapshot.topics.isEmpty();
    }

    /**
     * #42: consume the PREPARED topic snapshot as a host-narrated chat answer — suggestions
     * only. Structurally no mutation (the method only speaks); excluded topics are filtered
     * before presentation; the user's normal reply runs the existing concept operations.
     */
    private String discoverTopicsFromSources() {
        if (!topicDiscoveryOffered()) {
            return "rejected: no stored topic analysis is available yet (topics are clustered "
                    + "on request in the Outline phase)";
        }
        com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery discovery =
                productiveResources.topicDiscovery();
        com.aresstack.askai.research.knowledge.processing.live.FileTopicSnapshotStore
                .TopicSnapshot snapshot = discovery.current();
        java.util.List<String> titles = ResearchTopicsAnswer.presentableTitles(
                snapshot.topics, currentBlacklistTerms());
        technicalLog("discover-topics -> snapshot revision=" + snapshot.revision
                + " topics=" + snapshot.topics.size() + " presented=" + titles.size()
                + (discovery.isStale() ? " (stale, refresh pending)" : ""));
        sayAsAgent(ResearchTopicsAnswer.render(titles, discovery.isStale(),
                playbook.isGerman()));
        return "handled: presented " + titles.size() + " topic suggestions (no concept "
                + "change)";
    }

    /** SCOPING + a usable productive scope draft — the check's visibility condition. */
    private boolean scopeCheckOffered() {
        if (handle == null || disposed || productiveResources == null
                || productiveResources.isClosed()) {
            return false;
        }
        if (!com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING
                .equals(productiveResources.currentState().getPhaseId())) {
            return false;
        }
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        return coordinator != null && coordinator.isUsable();
    }

    /**
     * The narrator's and the visualizer's inference: the host's model port on the active phase's slot
     * (plan 5.1), never the chat model; null without a model port.
     */
    public com.aresstack.askai.agent.model.inference.AgentInferencePort phaseInferencePort() {
        com.aresstack.askai.agent.model.port.ModelPort port = hostContext == null ? null
                : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class);
        if (port == null) {
            return null;
        }
        return new com.aresstack.askai.research.agent.narration.PhaseSlotInferencePort(port,
                new java.util.function.Supplier<String>() {
                    public String get() {
                        return currentAllowedPhaseId();
                    }
                });
    }

    /** The phase id of the live state (productive: the authoritative resources state). */
    private String currentAllowedPhaseId() {
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento =
                productiveResources != null && !productiveResources.isClosed()
                        ? productiveResources.currentState() : state;
        return memento == null ? "" : memento.getPhaseId();
    }

    private void addTagIfAvailable(java.util.List<ResearchActionTag> tags, String command, String label) {
        if (resolveSemanticCommand(command) != null) {
            tags.add(new ResearchActionTag(command, label, "", true));
        }
    }

    @Override
    public void deactivate() {
        // Keep all state; the run continues in the background.
    }

    @Override
    public void close() {
        if (disposed) {
            return;
        }
        disposed = true;
        cancelBookGapStart(false); // a closed session plans no searches; the planner's calls end at once
        planProgress.close();
        outlineProgress.close();
        writingProgress.close();
        bookRunProgress.close();
        bookRunJob.stop(); // a closed session writes no book; the run ends at its next step
        com.aresstack.askai.research.drafting.WritingJobRunner runner = writingRunner;
        if (runner != null) {
            runner.shutdown();
        }
        // FIRST: leave the public session directory, so no new external call can reach a session that is
        // being torn down. unregister() removes exactly THIS registration — a chat that was reopened in the
        // meantime keeps its own. deactivate() deliberately does NOT do this: a background session stays
        // driveable while the user looks at another chat.
        com.aresstack.askai.research.mcp.ResearchBotSessionDirectory.get().unregister(botRegistration);
        botRegistration = null;
        briefWriteExecutor.shutdown(); // stop accepting brief writes; in-flight writes are atomic
        journalWriteExecutor.shutdown(); // queued journal writes still complete; new ones are rejected
        if (artifactVisualizer != null) {
            artifactVisualizer.shutdown(); // stop the lazy visualizer; a running visualize is discarded
        }
        // No longer a running session: stop AskAI from re-publishing descriptors to a torn-down dir.
        com.aresstack.askai.agent.model.session.ActiveResearchSessionRegistry activeSessions =
                hostContext.getService(
                        com.aresstack.askai.agent.model.session.ActiveResearchSessionRegistry.class);
        if (activeSessions != null) {
            activeSessions.unregister(sessionId);
        }
        if (handle != null) {
            backend.close(handle);
            handle = null;
        }
        invalidateNarration();
        if (narrationScheduler != null) {
            narrationScheduler.shutdown();
        }
        if (ownedScheduler != null) {
            ownedScheduler.shutdown();
        }
        scopeCheckExecutor.shutdownNow();
        outlineGenerationExecutor.shutdownNow();
        questionDraftExecutor.shutdownNow();
        com.aresstack.askai.research.scope.BackendScopeProbeGenerator waitingGenerator =
                activeProbeGenerator;
        if (waitingGenerator != null) {
            // A waiting sweep fails typed instead of running into its timeout on a dead session.
            waitingGenerator.abortAll("session closed");
        }
        com.aresstack.askai.research.scope.BackendScopeAdviceChooser waitingChooser =
                activeAdviceChooser;
        if (waitingChooser != null) {
            waitingChooser.abortAll("session closed");
        }
        if (productiveResources != null) {
            productiveResources.close(); // endpoints → browser runtime (idempotent)
        }
    }

    @Override
    public ChatSubmissionTarget getChatTarget() {
        return chatTarget;
    }

    @Override
    public List<AgentArtifact> getArtifacts() {
        return artifacts;
    }

    @Override
    public AgentArtifactStore getArtifactStore() {
        // Productive sessions expose the resources' store — the one the agent's MCP endpoint writes to.
        // The session-local store is only the clickdummy/demo world.
        return productiveResources != null ? productiveResources.getArtifactStore() : artifactStore;
    }

    /**
     * Plugin-internal accessor (same classloader): the structured sources repository for the sources view.
     * In productive mode this MUST be the resources' repository (where {@code source_accept} lands) — the
     * session-local in-memory repository only backs the demo mode with its visibly seeded examples.
     */
    public com.aresstack.askai.research.sources.ResearchSourceRepository getSourceRepository() {
        return productiveResources != null ? productiveResources.getRepository() : sourceRepository;
    }

    @Override
    public AgentStateSnapshot getState() {
        ResearchPhase phase = com.aresstack.askai.research.state.oo.ResearchStateIds.phase(state.getPhaseId());
        ResearchRunState run =
                com.aresstack.askai.research.state.oo.ResearchStateIds.runState(state.getStateId());
        // PR 06: in productive mode busy means "agent turn in flight", not "state is running".
        boolean busy = (productiveResources != null ? agentTurnInFlight
                : com.aresstack.askai.research.state.oo.ResearchStateIds.RUNNING.equals(state.getStateId()))
                || postSearchSummaryInFlight; // the post-search summary keeps the bot "am Zug" (red send)
        return AgentStateSnapshot.builder()
                .phaseLabel(phase.name())
                .runStateLabel(run.name())
                .busy(busy)
                .pendingApproval(state.getPendingApprovalId() != null)
                .pendingApprovalId(state.getPendingApprovalId())
                .revision(revision)
                .statusLine(phase + " / " + run)
                .allowedCommandNames(allowedCommandNames())
                .build();
    }

    // ------------------------------------------------------------------ typed controls (used by slash commands)

    public boolean hasPendingApproval() {
        return state.getPendingApprovalId() != null;
    }

    /** The latest scoping assistant projection (search suggestions) for the composer accessory; transient. */
    private volatile com.aresstack.askai.research.backend.ScopingAssistantUpdate latestScopingProjection;
    /**
     * The orientation list: the searches the chat turn offered (offer_searches), kept apart from the projection.
     * A post-search review only sees the material of its own search, so its suggestions narrow into that
     * material; when its list replaced everything, an offered theme that had not run yet was gone for good (a
     * live run never searched the fourth of four mission themes). The merge therefore puts the still-unrun
     * entries of this list first. Only a later offer_searches replaces it; a review never changes it.
     */
    private volatile java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>
            orientationOffer = java.util.Collections
                    .<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>emptyList();
    /** File-backed research brief store, bound to this session's project dir (null in the clickdummy). */
    private com.aresstack.askai.research.store.FileResearchBriefStore researchBriefStore;
    /** USER-triggered web search service; wired to the productive backend transport at activate(). */
    private volatile com.aresstack.askai.research.search.ManualWebSearchPort manualWebSearchPort =
            new com.aresstack.askai.research.search.LoggingManualWebSearchPort();
    /** The in-flight user search's correlation id (events carrying any other id are stale) and its handle. */
    private volatile String activeManualSearchRequestId;
    private volatile com.aresstack.askai.research.search.ManualWebSearchHandle activeManualSearchHandle;
    /** The query of the in-flight user search (remembered so a completed search marks it as covered). */
    private volatile String activeManualSearchQuery;
    /** True from a manual search's browser-close until the bot's summary/new suggestions arrive: shows a
     * thinking bubble AND keeps the composer busy (red send button) so the user sees work is still ongoing. */
    private volatile boolean postSearchSummaryInFlight;
    private volatile String postSearchThinkingId;
    /** Normalized queries a manual search already covered — the agent's suggestions never re-offer these. */
    private final java.util.Set<String> manualSearchedQueries =
            java.util.Collections.synchronizedSet(new java.util.HashSet<String>());
    /** Lazy, host-side artifact visualizer (null when no inference port); a derived-view consumer. */
    private com.aresstack.askai.research.visualize.LazyArtifactVisualizer artifactVisualizer;
    /** The latest derived visualization projection for the "Visualisierung" view; transient/rebuildable. */
    private volatile com.aresstack.askai.research.visualize.VisualizationProjection latestVisualization;
    /** The lifecycle status of the visualization (so the view distinguishes never-ran / running / NONE / fail). */
    private volatile com.aresstack.askai.research.visualize.VisualizationStatus visualizationStatus =
            com.aresstack.askai.research.visualize.VisualizationStatus.NOT_STARTED;
    /** Serializes research-brief working-copy writes OFF the EDT (applyEvent runs on the EDT). */
    private final java.util.concurrent.ExecutorService briefWriteExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(
                    new java.util.concurrent.ThreadFactory() {
                        public Thread newThread(Runnable r) {
                            Thread thread = new Thread(r, "research-brief-write");
                            thread.setDaemon(true);
                            return thread;
                        }
                    });
    /** True while an agent TURN is in flight (productive composer busy-state; cleared on terminal events). */
    private volatile boolean agentTurnInFlight;

    /**
     * The ONLY way this flag changes. The composer reads its availability from here, but it only re-reads
     * when something tells it to — so a plain assignment released the composer in the model and left the red
     * Stop button on screen whenever no bubble happened to follow (the failed post-search review did exactly
     * that). Announcing the change is part of making it.
     */
    private void setAgentTurnInFlight(boolean inFlight) {
        if (agentTurnInFlight == inFlight) {
            return;
        }
        agentTurnInFlight = inFlight;
        if (!inFlight && searchPlanQueue != null) {
            searchPlanQueue.kick(); // plan PR 14: the queue may start its next planned query
        }
        if (!inFlight) {
            // The turn is over on ANY path (answer, cancel, error) — the tool-call bubble must
            // never be left thinking.
            finishConceptToolBubble();
        }
        if (sink != null) {
            sink.turnActivityChanged();
        }
        fireStateChanged();
    }

    /**
     * A foreground agent turn is starting: mark the composer busy AND preempt the low-priority artifact
     * visualizer so it yields the shared, serial model immediately (its in-flight inference is aborted, its
     * dirty target kept, and it retries the latest artifact once the turn is done). The visualizer is only
     * touched when it already exists — we never create one here just to preempt it.
     */
    private void beginAgentTurn() {
        dropLateOutcome = false; // a new turn's outcome counts again
        turnStartedMillis = System.currentTimeMillis();
        setAgentTurnInFlight(true);
        com.aresstack.askai.research.visualize.LazyArtifactVisualizer visualizer = artifactVisualizer;
        if (visualizer != null) {
            visualizer.preempt();
        }
    }
    /** The narration seam: all conversational milestone texts; replaceable by an LLM-backed narrator. */
    private final ResearchNarrator narrator;
    /** The consultative scoping dialog (productive mode). */
    private final ScopingConversation scoping;
    /** Optional warm phrasing (LLM): set once by the factory when the toggle is on and the port exists. */
    private com.aresstack.askai.research.agent.narration.NarrationCoordinator narration;
    private ResearchScheduler narrationScheduler;
    private static final long NARRATION_TIMEOUT_MILLIS = 6000L;

    /**
     * Enable LLM narration: milestone texts go through the coordinator (thought bubble → validated warm
     * text, static fallback on timeout/violation). Without this call every text stays static — identical
     * visible behavior, that is the contract.
     */
    public void configureNarration(com.aresstack.askai.research.agent.narration.AsyncNarrator asyncNarrator) {
        if (asyncNarrator == null || narration != null) {
            return;
        }
        narrationScheduler = new com.aresstack.askai.research.backend.RealResearchScheduler();
        narration = new com.aresstack.askai.research.agent.narration.NarrationCoordinator(
                asyncNarrator, new com.aresstack.askai.research.agent.narration.NarrationValidator(),
                sink, uiExecutor, narrationScheduler, NARRATION_TIMEOUT_MILLIS);
    }

    /** Milestone text through the narration lifecycle; without narration exactly {@link #sayAsAgent}. */
    private void narrateAsAgent(String kind, String fallbackText) {
        if (narration == null) {
            sayAsAgent(fallbackText);
            return;
        }
        narration.narrate(new com.aresstack.askai.research.agent.narration.NarrationRequest(
                        "narration-" + kind + "-" + playbookMessageIds.incrementAndGet(),
                        playbook.narratorThinking(), fallbackText),
                new com.aresstack.askai.research.agent.narration.NarrationCoordinator.Presenter() {
                    public void present(String text) {
                        sayAsAgent(text);
                    }
                });
    }

    /** The situation moved on: in-flight narrations are stale (bubbles close silently, model freed). */
    private void invalidateNarration() {
        if (narration != null) {
            narration.invalidate();
        }
    }

    private final java.util.concurrent.atomic.AtomicLong playbookMessageIds =
            new java.util.concurrent.atomic.AtomicLong();

    /**
     * ADR 0001 lane F: the user's decision on the orchestrated run ({@code "approve"} or {@code "stop"}),
     * sent as a typed service command on a foreground turn, so the busy state and Stop cover the run.
     */
    public void submitOrchestratorDecision(String decision) {
        if (handle == null || productiveResources == null || productiveResources.isClosed()) {
            return;
        }
        String type = "stop".equals(decision) ? "orchestrator_stop" : "orchestrator_approve";
        technicalLog("orchestrator decision by the user: " + decision);
        beginAgentTurn();
        backend.submitPrompt(handle, new ResearchPrompt(
                com.aresstack.askai.research.search.ResearchServiceCommandWire.orchestrator(type, ""), ""));
    }

    /** The project's orchestrated run as persisted, or {@code null} (none, or no productive project). */
    public com.aresstack.askai.research.runtime.orchestrator.OrchestratorRun currentOrchestratorRun() {
        if (productiveResources == null || productiveResources.getProjectContext() == null) {
            return null;
        }
        try {
            return new com.aresstack.askai.research.store.ProjectTaskBoard(productiveResources.getProjectContext())
                    .currentRun();
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    public void submitPrompt(String text, String activeSectionId) {
        if (handle == null || disposed) {
            // Never drop a prompt silently: keep the user's turn visible and say why nothing happens.
            echoUserMessage(text);
            reportSubmitProblem("The research agent is not running for this chat. "
                    + "Switch the mode again or open a new chat to restart it.");
            return;
        }
        if (productiveResources != null && productiveResources.transitions().blockedReason() != null) {
            // PR 06: an unreadable memento or transition journal starts nothing, not even a turn
            reportSubmitProblem(productiveResources.transitions().blockedReason());
            return;
        }
        if (productiveResources != null && !productiveResources.isClosed()) {
            // Productive mode: the model-backed TeamAgent LEADS the whole conversation (greeting, scoping,
            // outline proposal, meta questions). Forward the user's text to the runtime agent; its reply
            // returns as an assistant message; the host owns every state change. The host no longer runs ScopingConversation or the playbook greeting/outline here —
            // those stay for FAKE mode and the legacy tests only.
            // The productive in-process agent cannot echo the user's OWN message back, so show it in the shared chat
            // here (right-aligned, by role) before the agent replies — otherwise the user's turn is invisible.
            // Gate 6 contract: while a concept conflict is PENDING, the host OWNS the next
            // unambiguous yes/no — "Ja." never reaches the model (which once answered it with
            // prose and a false "vorgenommen" claim while the card stayed put).
            if (hasOpenConflict()) {
                Boolean agrees = ConflictAnswerInterpreter.interpret(text);
                if (agrees != null) {
                    echoUserMessage(text);
                    resolvePendingConflictFromHost(agrees.booleanValue());
                    return;
                }
            } else if (staleDecisionTombstone != null) {
                // The transcript's last decision question is STALE (its conflict died with a
                // raw save/restore). A bare yes/no gets the deterministic host answer; any
                // substantive turn supersedes the tombstone silently.
                String stale = staleDecisionTombstone;
                staleDecisionTombstone = null;
                Boolean agrees = ConflictAnswerInterpreter.interpret(text);
                if (agrees != null) {
                    echoUserMessage(text);
                    technicalLog("stale conflict confirmation -> deterministic host answer "
                            + "(no concept mutation)");
                    boolean plural = stale.contains(", ");
                    sayAsAgent(playbook.isGerman()
                            ? "Die vorherige Rückfrage ist durch die manuelle Änderung "
                                    + "veraltet. Am Konzept wurde nichts verändert. „" + stale
                                    + "“ " + (plural ? "bleiben" : "bleibt")
                                    + " ausgeschlossen und wird in der Konzeptprojektion "
                                    + "unterdrückt."
                            : "The earlier question is outdated after the manual change. "
                                    + "Nothing in the concept was changed. \"" + stale + "\" "
                                    + (plural ? "remain" : "remains") + " excluded and "
                                    + "suppressed in the concept projection.");
                    fireStateChanged();
                    return;
                }
                technicalLog("stale decision tombstone superseded by a substantive turn");
            }
            echoUserMessage(text);
            startScopingOnFirstMessage();
            // KISS (live-gate 4): the mission is bookkeeping, not intelligence — the user's
            // FIRST message IS the mission until they restate it. No model turn ever begs
            // for setMission again.
            recordMissionIfAbsent(text);
            refreshConversationPolicy(); // once per user turn, before the fence carries it
            publishScopeFence(); // authoritative scope FIRST, then the turn that may change it
            if (boundaryQuestionPending) {
                // Fix 1: the fence just carried the question one last time — THIS user turn is
                // its answer. From the next turn on it is no longer open boundary work.
                boundaryQuestionPending = false;
                lastScopeCheckQuestion = "";
                technicalLog("[scope-check] boundary question consumed by this user turn");
            }
            final String typed = text;
            final String section = activeSectionId;
            if (deferWhilePlannedQueryRuns(new Runnable() {
                public void run() {
                    submitTypedTurn(typed, section);
                }
            })) {
                return; // plan PR 14: the turn waits until the planned query ends
            }
            submitTypedTurn(text, activeSectionId);
            return;
        }
        // FAKE mode: host-side explainability + the deterministic backend, unchanged. Meta questions are
        // answered from the playbook + live state, in plain language — never with internal identifiers.
        fakeModeSubmit(text, activeSectionId);
    }

    /** The productive agent turn of a typed line (after the plan queue let it through). */
    private void submitTypedTurn(String text, String activeSectionId) {
        beginAgentTurn(); // busy + preempt visualizer; cleared by the turn's terminal event
        try {
            backend.submitPrompt(handle, new ResearchPrompt(text, activeSectionId));
        } catch (RuntimeException submitFailed) {
            // An immediate failure (e.g. the model endpoint answers 500 at once) must release the
            // composer and show the reason — the user's message is already in the chat above.
            setAgentTurnInFlight(false);
            reportSubmitProblem("Your message could not be sent to the research agent: "
                    + (submitFailed.getMessage() == null ? submitFailed.toString()
                            : submitFailed.getMessage()));
        }
    }

    private void fakeModeSubmit(String text, String activeSectionId) {
        String phaseDescription = narrator.describePhase(state.getPhaseId(), state.getStateId(),
                !scoping.getQuestion().isEmpty());
        String explanation = narrator.explainOrNull(text, phaseDescription);
        if (explanation != null) {
            narrateAsAgent("explain", explanation);
            return;
        }
        backend.submitPrompt(handle, new ResearchPrompt(text, activeSectionId));
    }

    /**
     * SCOPING/NEW → SCOPING/RUNNING when the user sends the first message of a fresh chat — synchronously,
     * BEFORE the turn reaches the runtime, so the turn's concept writes are allowed and the runtime answers
     * the topic directly. Also the handler of the runtime's GREETING_DONE signal. Idempotent.
     */
    /**
     * SCOPING/NEW → SCOPING/RUNNING when the user sends the first message of a fresh chat — synchronously,
     * BEFORE the turn reaches the runtime, so the turn's concept writes (bound to SCOPING/running) are allowed
     * and the runtime answers the topic directly. Also the handler of a runtime's GREETING_DONE signal.
     */
    private void startScopingOnFirstMessage() {
        if (productiveResources == null || productiveResources.isClosed()) {
            return;
        }
        com.aresstack.askai.research.state.oo.ResearchStateMemento current =
                productiveResources.currentState();
        if (com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING.equals(current.getPhaseId())
                && com.aresstack.askai.research.state.oo.ResearchStateIds.NEW.equals(current.getStateId())
                && currentAllowedCommands().contains(ResearchCommandType.START)) {
            dispatch(ResearchCommandType.START, null);
        }
    }

    /**
     * Show the user's OWN turn in the shared chat (right-aligned, by role) — the productive in-process agent never
     * echoes it back. Empty bootstrap turns carry no text and are ignored, so no blank user bubble appears.
     */
    private void echoUserMessage(final String text) {
        if (sink == null || text == null || text.trim().isEmpty()) {
            return;
        }
        // The id is minted HERE so the journal attributes exactly the message the host persists.
        final String messageId = messageIds.next("user");
        attributeToCurrentPhase(messageId);
        uiExecutor.execute(new Runnable() {
            public void run() {
                sink.appendUserMessage(messageId, text);
            }
        });
    }


    /** A visible problem bubble for a prompt that could not be delivered (never a silent drop). */
    private void reportSubmitProblem(final String text) {
        technicalLog("[submit] " + text);
        if (sink == null) {
            System.err.println("[research] " + text);
            return;
        }
        final String messageId = messageIds.next("problem");
        uiExecutor.execute(new Runnable() {
            public void run() {
                sink.showProblem(messageId, text);
            }
        });
    }

    /** An agent utterance from the playbook/dialog, routed through the shared sink on the UI thread. */
    private void sayAsAgent(final String text) {
        if (sink == null) {
            return;
        }
        final String messageId = messageIds.next("playbook");
        attributeToCurrentPhase(messageId);
        uiExecutor.execute(new Runnable() {
            public void run() {
                sink.appendAssistantMessage(messageId, text);
            }
        });
    }

    /**
     * Restore the persisted research assignment of this project, if any: the question and the
     * confirmed focus areas come back typed, the scoping dialog is marked complete — a restored
     * session never repeats the scoping ceremony.
     */
    private boolean restoreProjectMetadata() {
        if (productiveResources == null) {
            return false;
        }
        com.aresstack.askai.research.store.MetadataLoadResult loadResult =
                productiveResources.getProjectContext().getMetadataStore()
                        .load(productiveResources.getProjectContext().getProjectId());
        if (loadResult.getStatus()
                != com.aresstack.askai.research.store.MetadataLoadResult.Status.LOADED
                || !loadResult.getMetadata().hasResearchQuestion()) {
            // MISSING is a fresh project; damaged metadata never reaches this point because the
            // factory blocks the productive start fail-closed.
            return false;
        }
        com.aresstack.askai.research.store.ResearchProjectMetadata metadata =
                loadResult.getMetadata();
        scoping.restoreCompleted(metadata.getResearchQuestion(),
                metadata.getConfirmedFocusAreas());
        return true;
    }

    // ------------------------------------------------------------------ ResearchSessionCommandPort

    /** Free-form text — the ONLY thing that travels as prompt; structured actions never do. */
    @Override
    public void submitPrompt(String text) {
        submitPrompt(text, "");
    }

    /**
     * Structured user action. Productive mode routes to the session's OWN state machine
     * ({@code ProductiveResearchSessionResources.dispatch} — which also republishes the MCP tool set);
     * FAKE mode routes through the fake backend exactly as before. Never a synthetic chat message,
     * never a silent no-op.
     */
    @Override
    public com.aresstack.askai.research.backend.ResearchCommandDispatchResult dispatch(
            ResearchCommandType command, String argument) {
        if (command == null) {
            return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                    com.aresstack.askai.research.backend.ResearchCommandDispatchResult
                            .Status.COMMAND_NOT_AVAILABLE, "No command given.");
        }
        if (disposed || (productiveResources != null && productiveResources.isClosed())) {
            return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                    com.aresstack.askai.research.backend.ResearchCommandDispatchResult
                            .Status.SESSION_CLOSED, "The research session is closed.");
        }
        if (!started || handle == null) {
            return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                    com.aresstack.askai.research.backend.ResearchCommandDispatchResult
                            .Status.SESSION_NOT_ACTIVE, "The research session is not active yet.");
        }
        if (productiveResources != null) {
            return dispatchProductive(command, argument);
        }
        // FAKE mode: the deterministic backend owns its state machine; availability from the live memento.
        if (!canDispatch(command)) {
            return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                    com.aresstack.askai.research.backend.ResearchCommandDispatchResult
                            .Status.INVALID_PHASE,
                    "Not allowed in " + state.getPhaseId() + "/" + state.getStateId() + ".");
        }
        backend.executeCommand(handle, command);
        return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.accepted();
    }

    private com.aresstack.askai.research.backend.ResearchCommandDispatchResult dispatchProductive(
            ResearchCommandType command, String argument) {
        CommandOrigin origin = activeOrigin;
        try {
            com.aresstack.askai.research.transition.TransitionOutcome outcome = productiveResources.dispatch(
                    new com.aresstack.askai.research.state.ResearchCommand(command,
                            "cmd-" + System.nanoTime(), origin.actor, origin.surface, origin.correlationId,
                            origin.seenRevision, argument == null ? "" : argument));
            if (outcome.isCommitted()) {
                if (command == ResearchCommandType.PAUSE || command == ResearchCommandType.CANCEL) {
                    stopAgentTurn(); // the graph keeps both edges; they also stop the running turn
                }
                return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.accepted();
            }
            com.aresstack.askai.research.backend.ResearchCommandDispatchResult.Status status;
            switch (outcome.getKind()) {
                case INVALID_STATE:
                    status = com.aresstack.askai.research.backend.ResearchCommandDispatchResult
                            .Status.INVALID_PHASE;
                    break;
                case NOT_PERSISTED:
                    status = com.aresstack.askai.research.backend.ResearchCommandDispatchResult
                            .Status.DISPATCH_FAILED;
                    break;
                default:
                    status = com.aresstack.askai.research.backend.ResearchCommandDispatchResult
                            .Status.REFUSED;
            }
            return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(status,
                    outcome.getReason());
        } catch (RuntimeException ex) {
            return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                    com.aresstack.askai.research.backend.ResearchCommandDispatchResult
                            .Status.DISPATCH_FAILED, ex.getMessage() == null ? "dispatch failed"
                            : ex.getMessage());
        }
    }

    // ------------------------------------------------------------------ PR 06: transitions (D2, D3)

    /** Who sends the command being executed right now (D2); set around a bot or user command on the EDT. */
    private static final class CommandOrigin {
        final com.aresstack.askai.research.state.CommandActor actor;
        final com.aresstack.askai.research.state.CommandSurface surface;
        final String correlationId;
        final long seenRevision;

        CommandOrigin(com.aresstack.askai.research.state.CommandActor actor,
                      com.aresstack.askai.research.state.CommandSurface surface, long seenRevision) {
            this.actor = actor;
            this.surface = surface;
            this.correlationId = "c-" + java.util.UUID.randomUUID();
            this.seenRevision = seenRevision;
        }
    }

    private static final CommandOrigin USER_ORIGIN = new CommandOrigin(
            com.aresstack.askai.research.state.CommandActor.USER,
            com.aresstack.askai.research.state.CommandSurface.USER_INTERFACE,
            com.aresstack.askai.research.state.ResearchCommand.NO_REVISION);

    /** The origin of the command in progress; the user's app surfaces unless a bot command set it. */
    private volatile CommandOrigin activeOrigin = USER_ORIGIN;
    /** Set when a phase change cancelled a turn in flight: its late outcome is dropped (D3). */
    private volatile boolean dropLateOutcome;
    /** When the current agent turn began; phase hygiene only cancels a turn of the left phase. */
    private volatile long turnStartedMillis;
    /** Set when the phase journal was unreadable on open; reported once the session activates. */
    private String phaseJournalProblem;

    static final String EFFECT_HYGIENE = "phase-hygiene";
    static final String EFFECT_DIVIDER = "phase-divider";
    /** PR 08: entering a phase warms its slot's model (plan 5.1, "Switching on 16 GB"). */
    static final String EFFECT_WARM_MODEL = "phase-model-warm";
    /**
     * Entering a phase, and the first message of a session (Concept): the technical log names each role's model, and
     * the chat says once when the roles switch between models ({@link PhaseModels}).
     */
    static final String EFFECT_PHASE_MODELS = "phase-models";
    static final String EFFECT_CHANGE_NOTE = "change-note";

    private com.aresstack.askai.research.mcp.ResearchBotSessionGateway newBotGateway(
            final com.aresstack.askai.research.state.CommandSurface surface) {
        return new com.aresstack.askai.research.mcp.ResearchBotSessionGateway() {
            public String execute(String command, String arguments) {
                return executeBotCommand(surface, command, arguments);
            }

            public String describeState() {
                return describeSessionState();
            }

            public String describeHistory(boolean raw) {
                return describeChatHistory(raw);
            }

            @Override
            public String describeTechnicalLog(int tailLines) {
                return ResearchAgentSession.this.describeTechnicalLog(tailLines);
            }

            @Override
            public String describeConceptSnapshot() {
                com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
                if (service == null) {
                    return null;
                }
                com.aresstack.askai.research.concept.ConceptBranchService.DocumentSnapshot snapshot =
                        service.snapshot();
                return "revision=" + snapshot.getWorkingRevision() + "\n" + snapshot.getDocumentJson();
            }

            @Override
            public String describeScopeSnapshot() {
                com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
                if (coordinator == null || !coordinator.isUsable()) {
                    return null;
                }
                com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft = coordinator.current();
                // The SAME fence rendering the model sees — a driver and the agent must never argue
                // over two different projections of one scope.
                return "revision=" + draft.getRevision() + "\n"
                        + com.aresstack.askai.research.domain.scope.ResearchScopeFenceView.render(draft,
                                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadLengthFromMission(
                                        hostStateStore));
            }
        };
    }

    /**
     * Load the model of the entered phase's slot ({@code phase.<id>}) through {@code ModelPort.warm(slot)}
     * and show "Loading &lt;model&gt;..." while it is not resident yet (plan 5.1). Best effort: a failed load
     * is logged; the next turn reports the slot honestly. The plugin names the slot only; the label comes
     * from the host's binding.
     */
    void warmPhaseModel(String phaseId) {
        final com.aresstack.askai.agent.model.port.ModelPort port = hostContext == null ? null
                : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class);
        if (port == null) {
            return;
        }
        final com.aresstack.askai.agent.model.port.ModelSlot slot =
                com.aresstack.askai.research.runtime.inference.ResearchModelSlots.phase(phaseId);
        String label = "";
        boolean resident = false;
        try {
            com.aresstack.askai.agent.model.port.resource.ResourceSnapshot snapshot = port.resources();
            com.aresstack.askai.agent.model.port.resource.SlotBinding binding =
                    snapshot.bindingOf(slot).orElse(null);
            label = binding == null ? "" : binding.getModelLabel();
            resident = snapshot.isResident(slot);
        } catch (RuntimeException unknown) {
            // no snapshot: warm anyway, without the label
        }
        if (!resident && !label.isEmpty()) {
            final String text = "Loading " + label + "...";
            uiExecutor.execute(new Runnable() {
                public void run() {
                    if (sink != null) {
                        sink.appendInfoMessage("phase-model-" + slot.getName() + "-"
                                + System.currentTimeMillis(), text);
                    }
                }
            });
        }
        try {
            port.warm(slot).whenComplete((done, failure) -> {
                if (failure != null) {
                    System.err.println("[research] warming " + slot + " failed: " + failure.getMessage());
                }
            });
        } catch (RuntimeException failed) {
            System.err.println("[research] warming " + slot + " failed: " + failed.getMessage());
        }
    }

    /**
     * Say which model each role of a phase (or of the book run) runs on: always one technical line (also on STDERR,
     * the app log), and one chat line in the session's language when the roles switch between local models, which
     * loads a model each time. The chat line comes once per {@code key}, also across a recovery re-run. Best effort:
     * without a port or a snapshot nothing is said, the calls themselves report what is missing.
     *
     * @param phaseId    the phase whose roles are meant, or {@link PhaseModels#BOOK_RUN_ID}
     * @param key        the journal key of the chat line
     * @param attributed the phase the chat line belongs to in the transcript
     */
    void reportPhaseModels(String phaseId, final String key, final String attributed) {
        try {
            reportPhaseModelsOrFail(phaseId, key, attributed);
        } catch (RuntimeException failed) { // e.g. the UI thread did not answer in time: the run goes on
            System.err.println("[research] the models of " + PhaseModels.name(phaseId, false)
                    + " could not be reported: " + failed);
        }
    }

    private void reportPhaseModelsOrFail(String phaseId, final String key, final String attributed) {
        final com.aresstack.askai.agent.model.port.ModelPort port = hostContext == null ? null
                : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class);
        if (port == null) {
            return;
        }
        java.util.List<PhaseModels.Role> roles;
        try {
            roles = PhaseModels.resolve(port.resources(), PhaseModels.rolesOf(phaseId));
        } catch (RuntimeException unknown) {
            System.err.println("[research] the models of " + PhaseModels.name(phaseId, false)
                    + " could not be read: " + unknown.getMessage());
            return;
        }
        String line = PhaseModels.logLine(phaseId, roles);
        technicalLog(line);
        System.err.println("[research] " + line);
        final String text = PhaseModels.switchLine(phaseId, roles, playbook.isGerman());
        if (text == null) {
            return;
        }
        onUiAndWait(new Runnable() {
            public void run() {
                if (sink == null || journal.hasShown(key)) {
                    return;
                }
                String id = "phase-models-" + key.replace(':', '-');
                sink.appendInfoMessage(id, text);
                journal.attribute(id, attributed);
                journal.markShown(key);
                persistJournalNow();
            }
        });
    }

    /**
     * Wire the first hooks of D3 into the session's transition engine. Each effect is idempotent per
     * transition id, because the recovery pass re-runs an effect whose {@code done} record is missing.
     */
    private void wireTransitionEngine(
            final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources) {
        com.aresstack.askai.research.transition.TransitionEngine engine = resources.transitions();
        // PR 07: the concept freeze — gate, Phase-1 record and the one Phase-1 write guard (D4)
        bookManifest = new com.aresstack.askai.research.book.BookManifest(
                resources.getProjectContext().getProjectDirectory());
        engine.addHook(new com.aresstack.askai.research.book.ConceptFreezeHook(phase1Source(), bookManifest));
        // PR 12 (Q12): no Concept submit without an embedding model; each check re-resolves it
        engine.addHook(new com.aresstack.askai.research.book.EmbeddingRequiredHook(
                new com.aresstack.askai.research.book.EmbeddingRequiredHook.Readiness() {
                    public boolean ready() {
                        boolean ready = resources.ensureEmbeddingDescriptor() != null;
                        if (ready) {
                            topicDiscovery(); // a knowledge pipeline attached late gets this session's inputs too
                        }
                        return ready;
                    }
                }));
        // PR 21: the outline freeze — finish minimum, outline pin, stale marks and the one outline write guard
        com.aresstack.askai.research.outline.OutlineWorkspace outline = resources.outlineWorkspace();
        if (outline != null) {
            outline.setWriteGuard(this::outlineWriteRefusal);
            outline.setChangeListener((changed, revision) -> renderOutlineArtifact(changed));
            try {
                renderOutlineArtifact(outline.current()); // reconcile a render lost to a crash after the commit
            } catch (com.aresstack.askai.research.store.FileOutlineStore.CorruptOutlineException corrupt) {
                System.err.println("[research] " + corrupt.getMessage());
            }
            engine.addHook(new com.aresstack.askai.research.book.OutlineFreezeHook(outline, bookManifest));
            engine.registerEffect(com.aresstack.askai.research.book.ConceptStaleMarker.EFFECT,
                    new com.aresstack.askai.research.book.ConceptStaleMarker(phase1Source(), bookManifest, outline,
                            engine::isCommitted));
        }
        com.aresstack.askai.research.concept.ConceptBranchService concept = resources.conceptBranchService();
        if (concept != null) {
            concept.setWriteGuard(new com.aresstack.askai.research.concept.ConceptBranchService.WriteGuard() {
                public String refusal() {
                    return conceptWriteRefusal();
                }
            });
        }
        engine.addHook(new com.aresstack.askai.research.transition.PhaseTransitionHook() {
            public java.util.List<String> effects(
                    com.aresstack.askai.research.transition.PhaseTransition transition) {
                java.util.List<String> names = new java.util.ArrayList<String>();
                if (transition.changesPhase()) {
                    names.add(EFFECT_HYGIENE);
                    names.add(EFFECT_DIVIDER);
                    names.add(EFFECT_WARM_MODEL);
                }
                if (transition.changesPhase() || transition.getCommand()
                        == com.aresstack.askai.research.state.ResearchCommandType.START) {
                    names.add(EFFECT_PHASE_MODELS); // START: the session's first message begins Concept
                }
                if (!transition.getComment().isEmpty()
                        && transition.getCommand().name().startsWith("REQUEST_")) {
                    names.add(EFFECT_CHANGE_NOTE);
                }
                return names;
            }
        });
        engine.registerEffect(EFFECT_HYGIENE, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(final com.aresstack.askai.research.transition.PhaseTransition transition) {
                // the jobs first (off the EDT), then the session's own turn, search, offers and flag
                resources.phaseJobs().leavePhase(transition.getFrom().getPhaseId());
                // the book run belongs to no phase (Outline to Document goes on under it), but it writes from
                // approved sources: back in Concept or Sources the approval is withdrawn and the run ends
                if (!sourcesApprovedIn(transition.getTo().getPhaseId())) {
                    bookRunJob.stop(BOOK_RUN_SOURCES_REOPENED);
                }
                onUiAndWait(new Runnable() {
                    public void run() {
                        // only a turn that began before the transition belongs to the left phase;
                        // a prompt sent in the new phase meanwhile is left alone
                        boolean departing = turnStartedMillis <= transition.getTimeMillis();
                        if (departing && (agentTurnInFlight || postSearchSummaryInFlight)) {
                            dropLateOutcome = true;
                            stopAgentTurn();
                        }
                        if (departing && activeManualSearchRequestId != null) {
                            cancelManualWebSearch();
                        }
                        outcomeOffers = java.util.Collections.emptyList();
                        if (departing) {
                            setAgentTurnInFlight(false);
                        }
                        fireStateChanged();
                    }
                });
            }
        });
        engine.registerEffect(EFFECT_DIVIDER, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(final com.aresstack.askai.research.transition.PhaseTransition transition) {
                // read off the UI thread: a card holding the mission's exclusions is no theme of the plan
                final String exclusions = exclusionCardsLine(transition);
                onUiAndWait(new Runnable() {
                    public void run() {
                        String key = EFFECT_DIVIDER + ":" + transition.getId();
                        if (sink == null || journal.hasShown(key)) {
                            return; // written once per transition id, also across a recovery re-run
                        }
                        String id = "phase-divider-" + transition.getId();
                        sink.appendInfoMessage(id, phaseDividerText(transition, playbook.isGerman())
                                + conceptRevisionSuffix(transition));
                        journal.attribute(id, transition.getTo().getPhaseId());
                        // a card holding the mission's exclusions is no theme of the plan: said once, at submit
                        if (exclusions != null) {
                            String note = "exclusion-cards-" + transition.getId();
                            sink.appendInfoMessage(note, exclusions);
                            journal.attribute(note, transition.getTo().getPhaseId());
                        }
                        // the approval of the sources opens the way to the book run, and only a typed command
                        // starts it: the chat says so once, where the user stands when the approval is given
                        if (sourcesApprovedIn(transition.getTo().getPhaseId())
                                && !sourcesApprovedIn(transition.getFrom().getPhaseId())) {
                            String offer = "book-run-offer-" + transition.getId();
                            sink.appendInfoMessage(offer, BOOK_RUN_OFFER);
                            journal.attribute(offer, transition.getTo().getPhaseId());
                        }
                        journal.markShown(key);
                        persistJournalNow();
                    }
                });
            }
        });
        engine.registerEffect(EFFECT_WARM_MODEL, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(final com.aresstack.askai.research.transition.PhaseTransition transition) {
                warmPhaseModel(transition.getTo().getPhaseId());
            }
        });
        engine.registerEffect(EFFECT_PHASE_MODELS, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(final com.aresstack.askai.research.transition.PhaseTransition transition) {
                String phase = transition.getTo().getPhaseId();
                reportPhaseModels(phase, EFFECT_PHASE_MODELS + ":" + transition.getId(), phase);
            }
        });
        engine.registerEffect(EFFECT_CHANGE_NOTE, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(final com.aresstack.askai.research.transition.PhaseTransition transition) {
                onUiAndWait(new Runnable() {
                    public void run() {
                        String key = EFFECT_CHANGE_NOTE + ":" + transition.getId();
                        if (sink == null || journal.hasShown(key)) {
                            return;
                        }
                        // the user's note, posted as the user's message — it starts NO model turn
                        String id = "change-note-" + transition.getId();
                        sink.appendUserMessage(id, (playbook.isGerman() ? "Änderungen verlangt: "
                                : "Changes requested: ") + transition.getComment());
                        journal.attribute(id, transition.getTo().getPhaseId());
                        journal.markShown(key);
                        persistJournalNow();
                    }
                });
            }
        });
        wireSearchPlan(resources, engine);
        wireManuscript(resources, engine);
        wireWritingJob(resources, engine);
        wireApprovedSources(resources, engine); // last: the sources pin is the last record step
        engine.addListener(new com.aresstack.askai.research.transition.TransitionListener() {
            public void committed(final com.aresstack.askai.research.transition.PhaseTransition transition) {
                // mirror the single truth into the view model for EVERY committed transition — also a
                // chained start on the effect worker and one the recovery pass dispatched
                uiExecutor.execute(new Runnable() {
                    public void run() {
                        com.aresstack.askai.research.state.oo.ResearchStateMemento next =
                                resources.currentState();
                        state = next;
                        revision = next.getRevision();
                        invalidateNarration(); // in-flight warm texts belong to the previous situation
                        showRestoredActionsIfAny();
                        fireStateChanged();
                    }
                });
            }
        });
    }

    // ------------------------------------------------------------------ PR 14: the search plan queue

    static final String EFFECT_SEARCH_PLAN = "search-plan-build";
    static final String EFFECT_PRIORITY_ENTRY = "search-plan-priority";
    static final String EFFECT_GATE_COVERAGE = "search-plan-gate-coverage";

    /**
     * The gate message from the plan's outcome ({@link com.aresstack.askai.research.plan.SearchPlanQueue#outcome()}),
     * in English, with every pending entry counted as the plan's own.
     */
    static String gateCoverageText(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                                   int pendingQueries) {
        return gateCoverageText(outcome, pendingQueries, 0, false);
    }

    /**
     * The gate message from the plan's outcome ({@link com.aresstack.askai.research.plan.SearchPlanQueue#outcome()}) in
     * the session's language: the nodes without their sources, the nodes no cycle check looked at, the nodes whose
     * evidence the last cycle check found thin (and whether it stayed thin after the bounded further cycles), the
     * planned queries that never ran, the follow-up research's searches still pending and the page workers'
     * suggestions kept for another research cycle ({@code null} when all is well).
     *
     * @param pendingPlan     the plan's own pending entries
     * @param pendingFollowUp the pending searches of the follow-up research of a book run (/research-book-gaps)
     */
    static String gateCoverageText(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                                   int pendingPlan, int pendingFollowUp, boolean german) {
        return gateCoverageText(outcome, pendingPlan, pendingFollowUp, 0, german);
    }

    /**
     * The same with the follow-up research's pending searches that the source limit of their phase holds back
     * ({@code heldFollowUp}, counted among {@code pendingFollowUp}): no run of the plan starts them until the user
     * raises the limit, so the message promises them to no comment search.
     */
    static String gateCoverageText(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                                   int pendingPlan, int pendingFollowUp, int heldFollowUp, boolean german) {
        boolean stayedThin = outcome.getReason()
                == com.aresstack.askai.research.plan.SearchPlanQueue.Reason.STAYED_THIN;
        return gateCoverageText(outcome.getUncovered(), outcome.getThin(german), outcome.getUnchecked(),
                outcome.getNoPrimary(), stayedThin ? Math.max(0, outcome.getDeepeningCycles()) : -1, pendingPlan,
                pendingFollowUp, heldFollowUp, outcome.getUnsearchedQueries(), outcome.isAfterFollowUp(),
                outcome.getCheckBefore(),
                outcome.getReason() == com.aresstack.askai.research.plan.SearchPlanQueue.Reason.PHASE_CAP, german);
    }

    /** The English gate message without unchecked nodes and without a follow-up research. */
    static String gateCoverageText(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                                   int stayedThinAfter, int pendingQueries,
                                   java.util.List<String> unsearchedQueries) {
        return gateCoverageText(uncovered, thin, java.util.Collections.<String>emptyList(), stayedThinAfter,
                pendingQueries, 0, unsearchedQueries, false, false, false);
    }

    /** The gate message with {@code checkBefore} meaning: the follow-up research brought sources after the check. */
    static String gateCoverageText(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                                   java.util.List<String> unchecked, int stayedThinAfter, int pendingQueries,
                                   int pendingFollowUp, java.util.List<String> unsearchedQueries,
                                   boolean afterFollowUp, boolean checkBefore, boolean german) {
        return gateCoverageText(uncovered, thin, unchecked, stayedThinAfter, pendingQueries, pendingFollowUp,
                unsearchedQueries, afterFollowUp, checkBefore ? com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore.FOLLOW_UP
                        : com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore.NONE, false, german);
    }

    /**
     * The gate message ({@code null} when all is well), in German or English. A node is named as without its sources
     * only when a cycle check of the evidence ran and has nothing on it; a node whose own searches did not bring its
     * sources and that no check looked at is "not checked yet" (sources from other searches, the follow-up research's
     * among them, may cover it: the live run of 11 Dec cited 18 to 35 sources per chapter of four themes the gate
     * called without sources). A node with a finding of the last check is named thin with what the check found; the
     * page workers' suggestions kept for another research cycle are named as kept, never as a shortcoming. "Request
     * changes to search for them" closes the message only while a node lacks its sources or planned queries did not
     * run, and never after the follow-up research of a book run: its summary leads to the approval, and the stopped
     * plan's searches are only named.
     *
     * @param uncovered         the uncovered nodes in concept order
     * @param thin              the uncovered nodes with a finding of the last cycle check, each with what it found
     *                          ("15 distinct passages, threshold 16" or the finding) in the message's language
     * @param unchecked         the uncovered nodes without their sources that no cycle check looked at
     * @param stayedThinAfter   the further research cycles after which the thin nodes stayed thin when the plan ended
     *                          there ({@link com.aresstack.askai.research.plan.SearchPlanQueue.Reason#STAYED_THIN}),
     *                          {@code -1} otherwise
     * @param pendingQueries    the plan's own planned queries that did not run (the plan was stopped)
     * @param pendingFollowUp   the follow-up research's searches still pending
     * @param unsearchedQueries the page workers' suggestions kept for another research cycle, oldest first
     * @param afterFollowUp     whether the follow-up research of a book run came after the plan's own searches
     * @param before            which searches without a node brought sources after the last cycle check (the
     *                          follow-up research, or others such as a gate comment's): what that check found is
     *                          named as from before them
     * @param capReached        whether the Sources phase reached its source limit: no further search of it runs, so
     *                          the message advises none
     */
    static String gateCoverageText(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                                   java.util.List<String> unchecked, int stayedThinAfter, int pendingQueries,
                                   int pendingFollowUp, java.util.List<String> unsearchedQueries,
                                   boolean afterFollowUp, com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore before,
                                   boolean capReached, boolean german) {
        return gateCoverageText(uncovered, thin, unchecked, stayedThinAfter, pendingQueries, pendingFollowUp, 0,
                unsearchedQueries, afterFollowUp, before, capReached, german);
    }

    /**
     * The same with the follow-up research's pending searches that the source limit of their phase holds back.
     *
     * @param heldFollowUp of {@code pendingFollowUp}, those the follow-up research's own source limit holds back:
     *                     they run only once "Sources for the Sources phase" is higher (review of PR #297: a comment
     *                     search alone runs the plan, and the same limit holds them back again)
     */
    static String gateCoverageText(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                                   java.util.List<String> unchecked, int stayedThinAfter, int pendingQueries,
                                   int pendingFollowUp, int heldFollowUp, java.util.List<String> unsearchedQueries,
                                   boolean afterFollowUp, com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore before,
                                   boolean capReached, boolean german) {
        return gateCoverageText(uncovered, thin, unchecked, java.util.Collections.<String>emptyList(), stayedThinAfter,
                pendingQueries, pendingFollowUp, heldFollowUp, unsearchedQueries, afterFollowUp, before, capReached,
                german);
    }

    /**
     * The same with the uncovered nodes that have their sources and enough evidence but of which no primary source
     * (a law or standards text, an authority, a scientific publisher) was read
     * ({@link com.aresstack.askai.research.plan.SearchPlanQueue.Outcome#getNoPrimary()}): they are named apart from
     * the nodes without sources.
     */
    static String gateCoverageText(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                                   java.util.List<String> unchecked, java.util.List<String> noPrimary,
                                   int stayedThinAfter, int pendingQueries, int pendingFollowUp, int heldFollowUp,
                                   java.util.List<String> unsearchedQueries, boolean afterFollowUp,
                                   com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore before,
                                   boolean capReached, boolean german) {
        int held = Math.max(0, Math.min(heldFollowUp, pendingFollowUp));
        int openFollowUp = Math.max(0, pendingFollowUp - held);
        boolean checkBefore = before != null && before != com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore.NONE;
        boolean beforeFollowUp = before == com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore.FOLLOW_UP;
        String beforeWhat = german ? (beforeFollowUp ? "vor der Nachrecherche" : "vor späteren Suchen")
                : beforeFollowUp ? "before the follow-up research" : "before later searches";
        java.util.Map<String, String> thinNodes = thin == null
                ? java.util.Collections.<String, String>emptyMap() : thin;
        java.util.List<String> notChecked = new ArrayList<String>();
        List<String> noSources = new ArrayList<String>();
        List<String> withoutPrimary = new ArrayList<String>();
        if (uncovered != null) {
            for (String node : uncovered) {
                if (thinNodes.containsKey(node)) {
                    continue;
                }
                if (noPrimary != null && noPrimary.contains(node)) {
                    withoutPrimary.add(node);
                } else if (unchecked != null && unchecked.contains(node)) {
                    notChecked.add(node);
                } else {
                    noSources.add(node);
                }
            }
        }
        int unsearched = unsearchedQueries == null ? 0 : unsearchedQueries.size();
        if (noSources.isEmpty() && notChecked.isEmpty() && thinNodes.isEmpty() && withoutPrimary.isEmpty()
                && pendingQueries <= 0 && pendingFollowUp <= 0 && unsearched <= 0) {
            return null;
        }
        StringBuilder text = new StringBuilder();
        if (!noSources.isEmpty()) {
            int n = noSources.size();
            if (checkBefore) {
                text.append(german ? "Bei der letzten Zyklusprüfung, " + beforeWhat + ", " + (n == 1
                        ? "hatte 1 Thema" : "hatten " + n + " Themen") + " keine deckenden Quellen: "
                        : "At the last cycle check, " + beforeWhat + ", " + (n == 1 ? "1 node" : n
                        + " nodes") + " had no covering sources: ");
            } else {
                text.append(german ? (n == 1 ? "1 Thema hat" : n + " Themen haben") + " noch keine deckenden Quellen: "
                        : (n == 1 ? "1 node has" : n + " nodes have") + " no covering sources yet: ");
            }
            text.append(String.join(", ", noSources)).append(". ");
        }
        if (!notChecked.isEmpty()) {
            int n = notChecked.size();
            boolean one = n == 1;
            if (german) {
                text.append("Noch nicht geprüft ").append(one ? "ist 1 Thema: " : "sind " + n + " Themen: ")
                        .append(String.join(", ", notChecked)).append(". ")
                        .append(one ? "Seine eigenen geplanten Suchen brachten" : "Ihre eigenen geplanten Suchen brachten")
                        .append(" noch nicht genug Quellen, und es liegt keine Zyklusprüfung ")
                        .append(one ? "seiner" : "ihrer").append(" Belege vor; Quellen aus anderen Suchen können ")
                        .append(one ? "es" : "sie").append(" decken. ");
            } else {
                text.append(one ? "1 node is" : n + " nodes are").append(" not checked yet: ")
                        .append(String.join(", ", notChecked)).append(". ").append(one ? "Its" : "Their")
                        .append(" own planned searches have not brought enough sources, and there is no cycle check")
                        .append(" of ").append(one ? "its" : "their")
                        .append(" evidence; sources from other searches may cover ").append(one ? "it" : "them")
                        .append(". ");
            }
        }
        if (!thinNodes.isEmpty()) {
            StringBuilder names = new StringBuilder();
            for (java.util.Map.Entry<String, String> node : thinNodes.entrySet()) {
                names.append(names.length() > 0 ? ", " : "").append(node.getKey())
                        .append(node.getValue().isEmpty() ? "" : " (" + node.getValue() + ")");
            }
            int count = thinNodes.size();
            if (checkBefore) {
                text.append(german ? "Die letzte Zyklusprüfung, " + beforeWhat + ", fand zu dünne Belege bei "
                        + (count == 1 ? "1 Thema: " : count + " Themen: ")
                        : "The last cycle check, " + beforeWhat + ", found thin evidence for "
                        + (count == 1 ? "1 node: " : count + " nodes: ")).append(names).append(". ");
            } else if (stayedThinAfter >= 0 && german) {
                text.append("Die Belege blieben ").append(stayedThinAfter <= 0 ? "ohne weiteren Zyklus"
                        : "nach " + (stayedThinAfter == 1 ? "1 weiteren Zyklus" : stayedThinAfter + " weiteren Zyklen"))
                        .append(" zu dünn bei ").append(count == 1 ? "1 Thema: " : count + " Themen: ").append(names)
                        .append(". Der Buchlauf nennt ").append(count == 1 ? "seine" : "ihre")
                        .append(" offenen Fragen; /research-book-gaps recherchiert sie. ");
            } else if (stayedThinAfter >= 0) {
                text.append("Evidence stayed thin ").append(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome
                        .furtherCycles(stayedThinAfter)).append(" for ")
                        .append(count == 1 ? "1 node: " : count + " nodes: ").append(names)
                        .append(". The book run lists its open questions; /research-book-gaps researches them. ");
            } else if (german) {
                text.append("Die letzte Zyklusprüfung fand zu dünne Belege bei ")
                        .append(count == 1 ? "1 Thema: " : count + " Themen: ").append(names).append(". ");
            } else {
                text.append("The last cycle check found thin evidence for ")
                        .append(count == 1 ? "1 node: " : count + " nodes: ").append(names).append(". ");
            }
        }
        if (checkBefore && (!noSources.isEmpty() || !thinNodes.isEmpty())) {
            text.append(german ? (beforeFollowUp ? "Keine Zyklusprüfung hat die Quellen der Nachrecherche bisher"
                    + " gesehen. " : "Keine Zyklusprüfung hat die Quellen der späteren Suchen bisher gesehen. ")
                    : beforeFollowUp ? "No cycle check has seen the follow-up research's sources yet. "
                    : "No cycle check has seen the later searches' sources yet. ");
        }
        if (!withoutPrimary.isEmpty()) {
            boolean one = withoutPrimary.size() == 1;
            text.append(german ? (one ? "1 Thema hat seine Quellen, aber zu ihm wurde"
                    : withoutPrimary.size() + " Themen haben ihre Quellen, aber zu ihnen wurde")
                    + " keine Primärquelle (" + com.aresstack.askai.research.plan.SearchPlanQueue.PRIMARY_KINDS_GERMAN
                    + ") gelesen: "
                    : (one ? "1 node has its sources" : withoutPrimary.size() + " nodes have their sources")
                    + ", but no primary source (" + com.aresstack.askai.research.plan.SearchPlanQueue.PRIMARY_KINDS
                    + ") was read for " + (one ? "it: " : "them: ")).append(String.join(", ", withoutPrimary))
                    .append(". ");
        }
        if (pendingQueries > 0) {
            boolean one = pendingQueries == 1;
            if (capReached) {
                text.append(german ? (one ? "1 geplante Suche lief" : pendingQueries + " geplante Suchen liefen")
                        + " nicht: die Quellengrenze der Quellenphase ist erreicht. "
                        : (one ? "1 planned query has" : pendingQueries + " planned queries have")
                        + " not run: the source limit of the Sources phase is reached. ");
            } else if (afterFollowUp) {
                // the count holds the search a stop cancelled while it ran ("did not run", never "never ran"); the
                // order of the stop and the follow-up's start is not told (the follow-up may have come first)
                text.append(german ? (one ? "1 geplante Suche" : pendingQueries + " geplante Suchen")
                        + " des angehaltenen Suchplans " + (one ? "lief" : "liefen") + " nicht; "
                        + (one ? "sie gehört" : "sie gehören") + " nicht zur Nachrecherche (/research-book-gaps). "
                        : (one ? "1 planned query" : pendingQueries + " planned queries")
                        + " of the stopped search plan did not run; " + (one ? "it is" : "they are")
                        + " not part of the follow-up research (/research-book-gaps). ");
            } else {
                text.append(german ? (one ? "1 geplante Suche lief" : pendingQueries + " geplante Suchen liefen")
                        + " nicht (der Suchplan wurde angehalten). "
                        : (one ? "1 planned query has" : pendingQueries + " planned queries have")
                        + " not run (the search plan was stopped). ");
            }
        }
        if (openFollowUp > 0) {
            boolean one = openFollowUp == 1;
            text.append(german ? (one ? "1 Suche der Nachrecherche lief" : openFollowUp
                    + " Suchen der Nachrecherche liefen") + " nicht. "
                    : (one ? "1 search of the follow-up research" : openFollowUp
                    + " searches of the follow-up research") + " did not run. ");
        }
        if (held > 0) {
            boolean one = held == 1;
            text.append(german ? "Die Quellengrenze der Nachrecherche hält " + (one ? "1 ihrer Suchen zurück; sie läuft"
                    : held + " ihrer Suchen zurück; sie laufen") + " erst, wenn „Sources for the Sources phase“ höher "
                    + "steht und der Suchplan weiterläuft. "
                    : "The follow-up research's source limit holds back " + (one ? "1 of its searches; it runs"
                    : held + " of its searches; they run") + " only once \"Sources for the Sources phase\" is higher "
                    + "and the search plan runs on. ");
        }
        if (unsearched > 0) {
            boolean one = unsearched == 1;
            if (german) {
                text.append(one ? "1 weitere Suche, die beim Lesen der Seiten vorgeschlagen wurde, bleibt"
                        : unsearched + " weitere Suchen, die beim Lesen der Seiten vorgeschlagen wurden, bleiben")
                        .append(" für einen weiteren Zyklus liegen und ").append(one ? "lief" : "liefen")
                        .append(" nicht: ");
            } else {
                text.append(one ? "1 further search the page workers suggested is"
                        : unsearched + " further searches the page workers suggested are")
                        .append(" kept for another research cycle and").append(one ? " was" : " were")
                        .append(" not run: ");
            }
            for (int i = 0; i < Math.min(unsearched, GATE_NAMED_SUGGESTIONS); i++) {
                text.append(i > 0 ? ", " : "").append(german ? "„" : "\"").append(unsearchedQueries.get(i))
                        .append(german ? "“" : "\"");
            }
            int more = unsearched - GATE_NAMED_SUGGESTIONS;
            text.append(more > 0 ? (german ? " und " + more + " weitere. " : " and " + more + " more. ") : ". ");
        }
        if (afterFollowUp) {
            // the follow-up research's summary leads to the approval; the stopped plan's searches are only named
            text.append(german ? "Gib die Quellen frei (/approve); /start-book-run schreibt das Buch dann mit ihnen neu"
                    + " und nennt die Fragen, die offen bleiben."
                    : "Approve the sources (/approve); /start-book-run then writes the book again with them and"
                    + " lists the questions that stay open.");
            if (capReached) {
                // no search of the Sources phase runs any more: none is advised
            } else if (pendingQueries > 0 && openFollowUp > 0) {
                // only a comment starts a search (a priority entry, after the follow-up's own priority entries),
                // and that runs the whole plan after it; a search its source limit holds back stays held
                text.append(german ? " Verlangst du Änderungen mit einer Suche als Kommentar (/request-changes …),"
                        + " laufen zuerst " + (openFollowUp == 1 ? "die offene Suche"
                        : "die " + openFollowUp + " offenen Suchen") + " der Nachrecherche, dann deine und danach"
                        + " der angehaltene Suchplan (" + count(pendingQueries, "Suche", "Suchen") + ")."
                        : " Requesting changes with a search as the comment (/request-changes …) runs the "
                        + (openFollowUp == 1 ? "open search" : openFollowUp + " open searches")
                        + " of the follow-up research first, then yours, then the stopped search plan ("
                        + pendingQueries + (pendingQueries == 1 ? " query)." : " queries)."));
            } else if (pendingQueries > 0) {
                // only a comment starts a search (the priority entry), and that runs the whole plan after it
                text.append(german ? " Verlangst du Änderungen mit einer Suche als Kommentar (/request-changes …),"
                        + " läuft sie und danach auch der angehaltene Suchplan weiter ("
                        + count(pendingQueries, "Suche", "Suchen") + ")."
                        : " Requesting changes with a search as the comment (/request-changes …) runs it and then"
                        + " resumes the stopped search plan too (" + pendingQueries
                        + (pendingQueries == 1 ? " query)." : " queries)."));
            }
            return text.toString();
        }
        if (capReached) {
            return text.append(german ? "In der Quellenphase läuft keine weitere Suche mehr; gib die Quellen frei"
                    + " (/approve)." : "No further search runs in the Sources phase; approve the sources (/approve).")
                    .toString();
        }
        boolean themes = !noSources.isEmpty() || !notChecked.isEmpty();
        if (german) {
            // only a comment starts a search (the priority entry; the whole plan runs after it)
            return text.append(themes
                    ? "Verlange Änderungen mit einer Suche als Kommentar (/request-changes …), um nach ihnen zu"
                    + " suchen, oder gib die Quellen so frei (/approve)."
                    : pendingQueries > 0
                    ? "Verlange Änderungen mit einer Suche als Kommentar (/request-changes …), damit der Suchplan"
                    + " weiterläuft, oder gib die Quellen so frei (/approve)."
                    : "Gib die Quellen frei (/approve) oder verlange Änderungen (/request-changes) und nenne die"
                    + " Suchen, die laufen sollen.").toString();
        }
        return text.append(themes
                ? "Request changes with a search as the comment (/request-changes …) to search for them, or approve"
                + " the sources as they are."
                : pendingQueries > 0
                ? "Request changes with a search as the comment (/request-changes …) to resume the search plan, or"
                + " approve the sources as they are."
                : "Approve the sources, or request changes naming the searches you want run.").toString();
    }

    /** The gate line naming the uncovered nodes, or {@code null} when every node is covered (plan PR 14). */
    static String gateCoverageText(java.util.List<String> uncovered) {
        return gateCoverageText(uncovered, 0);
    }

    /** The gate message: the uncovered nodes and the planned queries that never ran ({@code null} when all is well). */
    static String gateCoverageText(java.util.List<String> uncovered, int pendingQueries) {
        return gateCoverageText(uncovered, pendingQueries, java.util.Collections.<String>emptyList());
    }

    /** How many searches the page workers suggested the gate names; the rest it counts. */
    static final int GATE_NAMED_SUGGESTIONS = 3;

    /**
     * The gate message: the uncovered nodes, all named as without their sources, the planned queries that never ran
     * and the page workers' suggestions kept for another research cycle, the first of them by name so that "Request
     * changes" can ask for one ({@code null} when all is well).
     */
    static String gateCoverageText(java.util.List<String> uncovered, int pendingQueries,
                                   java.util.List<String> unsearchedQueries) {
        return gateCoverageText(uncovered, java.util.Collections.<String, String>emptyMap(), -1, pendingQueries,
                unsearchedQueries);
    }

    /**
     * The search plan's REQUEST_EVIDENCE_REVIEW refusal while planned queries still run, or {@code null}. The Sources
     * phase is finished by the user, never by a bot (Q13), but not under a running plan: the live run of 2026-11-09
     * finished Sources with 17 planned queries still queued and an empty source set. After a stop, the refusal says
     * that the plan is stopping until the cancelled queries have ended.
     */
    private String searchPlanStillRunningRefusal() {
        boolean german = playbook.isGerman();
        if (bookGapBusy.get()) {
            return german ? "Die Nachrecherche (/research-book-gaps) plant noch ihre Suchen. Lass sie fertig werden: "
                    + "die Suchen laufen als Nächstes, danach lassen sich die Quellen abschließen. /stop-search-plan "
                    + "bricht sie ab."
                    : "the follow-up research (/research-book-gaps) is still planning its searches. Let it finish: "
                    + "they run next, then the Sources can be finished. /stop-search-plan cancels it.";
        }
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (queue == null || !(queue.isRunning() || queue.hasRunningEntry())) {
            return null;
        }
        int followUpLeft = queue.leftInBoundedRun();
        if (followUpLeft >= 0) {
            // the follow-up research's own run: the plan's other pending searches never run in it
            return german ? "Die Nachrecherche läuft noch (" + count(followUpLeft, "Suche", "Suchen") + " übrig). "
                    + "Lass sie fertig werden oder halte sie zuerst an (/stop-search-plan)."
                    : "the follow-up research is still running (" + followUpLeft + (followUpLeft == 1 ? " search"
                    : " searches") + " left). Let it finish, or stop it first (/stop-search-plan).";
        }
        if (!queue.isRunning()) {
            // stopped: only the cancelled queries are still ending (live run 5 read "still running" here)
            return german ? "Der Suchplan hält gerade an: seine abgebrochenen Suchen enden noch und gehen zurück in "
                    + "die Warteschlange. Versuch es gleich noch einmal."
                    : "the search plan is stopping: its cancelled queries are still ending and go back to pending. "
                    + "Try again in a moment.";
        }
        int pending = 0;
        try {
            for (com.aresstack.askai.research.plan.SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                        || entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.RUNNING) {
                    pending++;
                }
            }
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            // the count is a courtesy; the refusal stands
        }
        if (pending == 0 && queue.isReplanning()) {
            return german ? "Der Suchplan plant gerade seinen nächsten Zyklus für die offenen Themen. Lass ihn fertig "
                    + "werden oder halte den Suchplan zuerst an (/stop-search-plan)."
                    : "the search plan is planning its next research cycle for the uncovered nodes. Let it finish, "
                    + "or stop the search plan first (/stop-search-plan).";
        }
        if (german) {
            return "Der Suchplan läuft noch (" + count(pending, "geplante Suche", "geplante Suchen") + " übrig). "
                    + "Lass ihn fertig werden oder halte ihn zuerst an (/stop-search-plan).";
        }
        return "the search plan is still running (" + pending + " planned "
                + (pending == 1 ? "query" : "queries") + " left). Let it finish, or stop the search plan first "
                + "(/stop-search-plan).";
    }

    /**
     * The pending searches of the follow-up research of a book run that the source limit of their phase holds back:
     * the plan starts them only once "Sources for the Sources phase" is higher than what that phase accepted (the
     * same check {@link com.aresstack.askai.research.plan.SearchPlanQueue} makes before it starts an entry).
     */
    private static int heldFollowUpEntries(com.aresstack.askai.research.plan.SearchPlanQueue queue,
                                           com.aresstack.askai.research.plan.SearchPlanCoverage.Caps caps) {
        try {
            com.aresstack.askai.research.plan.SearchPlanRecord record = queue.store().loadRecord();
            java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> entries = queue.entriesInOrder();
            int limit = caps.phaseSourcesFor(record);
            int held = 0;
            for (com.aresstack.askai.research.plan.SearchPlanEntry entry : entries) {
                if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                        && entry.getId().startsWith(com.aresstack.askai.research.plan.SearchPlanQueue.BOOK_GAP_PREFIX)
                        && com.aresstack.askai.research.plan.SearchPlanCoverage.phaseSources(entries,
                        entry.getPhase()) >= limit) {
                    held++;
                }
            }
            return held;
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException | RuntimeException unreadable) {
            return 0;
        }
    }

    /**
     * The pending (never run) entries of the plan: those of the follow-up research of a book run
     * ({@link com.aresstack.askai.research.plan.SearchPlanQueue#BOOK_GAP_PREFIX}), or all the others.
     */
    private static int pendingPlanEntries(com.aresstack.askai.research.plan.SearchPlanQueue queue,
                                          boolean followUp) {
        int pending = 0;
        try {
            for (com.aresstack.askai.research.plan.SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                        && entry.getId().startsWith(com.aresstack.askai.research.plan.SearchPlanQueue
                        .BOOK_GAP_PREFIX) == followUp) {
                    pending++;
                }
            }
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return 0;
        }
        return pending;
    }
    /** How long the plan build waits for the planner role's variants before it keeps the base queries. */
    static final long QUERY_PLAN_TIMEOUT_MILLIS = 180_000L;

    private volatile com.aresstack.askai.research.plan.SearchPlanQueue searchPlanQueue;
    private volatile com.aresstack.askai.research.plan.BackendQueryPlanner queryPlanner;
    private volatile com.aresstack.askai.research.transition.PhaseJobRegistry.Job searchPlanJob;

    /** The search plan queue of this productive session ({@code null} in fake mode). */
    public com.aresstack.askai.research.plan.SearchPlanQueue searchPlanQueue() {
        return searchPlanQueue;
    }

    /** Whether the search plan queue runs. */
    public boolean searchPlanRunning() {
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        return queue != null && queue.isRunning();
    }

    /** "Run search plan" (only in research/running); the queue registers as a job of the Sources phase. */
    public boolean runSearchPlan() {
        return startSearchPlanRun(null);
    }

    /**
     * Runs the search plan (only in research/running) as a job of the Sources phase: the whole plan, or with
     * {@code only} just these entries ({@code SearchPlanQueue.runOnly}). @return whether this call started the queue
     * (a whole plan: whether it may run)
     */
    private boolean startSearchPlanRun(java.util.Collection<String> only) {
        final com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (queue == null || productiveResources == null || !researchRunning()) {
            return false;
        }
        queue.setCaps(com.aresstack.askai.research.host.ResearchRuntimeSettings.loadSearchPlanCaps(hostStateStore));
        com.aresstack.askai.research.plan.SourcePreference preference = sourcePreference();
        queue.setSourcePreference(preference);
        // the plan's own bar for "covered" at every cycle boundary: evidence quality and the mission's sources
        queue.setCoverageQuality(com.aresstack.askai.research.host.ResearchRuntimeSettings.loadCoverageQuality(
                hostStateStore, preference));
        com.aresstack.askai.research.transition.PhaseJobRegistry.Job job =
                new com.aresstack.askai.research.transition.PhaseJobRegistry.Job() {
                    public void cancel() {
                        queue.stop(); // any phase change stops the queue
                    }
                };
        com.aresstack.askai.research.transition.PhaseJobRegistry.Job previous = searchPlanJob;
        if (previous != null) {
            productiveResources.phaseJobs().unregister(previous);
        }
        searchPlanJob = job;
        productiveResources.phaseJobs().register(productiveResources.currentState().getPhaseId(), job);
        if (only == null) {
            bookGapBounded = false; // the whole plan: the follow-up research's searches run in it by their place
            queue.run();
            return true;
        }
        // set before the start: a run that ends at once reports to the listener inside runOnly
        bookGapBounded = !(queue.isRunning() && !queue.isBoundedRun());
        bookGapSpoke = false;
        return queue.runOnly(only);
    }

    /** What {@link #stopSearchPlanOutcome()} did. */
    enum StopOutcome {
        /** It cancelled a follow-up research that still planned its searches; the chat said so. */
        CANCELLED_START,
        /** It stopped a running search plan. */
        STOPPED_RUN,
        /** Nothing ran. */
        NOTHING,
        /** The UI thread began the stop but had not ended it within the wait; it ends it on its own. */
        UNDER_WAY
    }

    /** How long a stop from another thread waits for the UI thread, and once more for a stop there that began. */
    private static final long STOP_WAIT_MILLIS = 15_000L;

    /**
     * "Stop search plan": cancel the current planned query, leave it pending, stop the queue. A follow-up research
     * that still plans its searches is cancelled: they do not go into the plan, and the chat says so.
     *
     * @return whether it cancelled such a start
     */
    public boolean stopSearchPlan() {
        return stopSearchPlanOutcome() == StopOutcome.CANCELLED_START;
    }

    /**
     * {@link #stopSearchPlan()}, saying what it did. It runs on the UI thread, like a start's last step (its searches
     * go into the plan and start there in one go): a cancel from an MCP client comes before that step, which then
     * drops the start, or after it, and the stop then ends the run it started. Should the UI thread not answer
     * within 15 s, the stop runs on the calling thread; it runs once in any case, and the answer waits for the copy
     * that runs it ({@link OnceOnUi}).
     */
    StopOutcome stopSearchPlanOutcome() {
        return OnceOnUi.call(uiExecutor, new java.util.function.Supplier<StopOutcome>() {
            public StopOutcome get() {
                return stopSearchPlanNow();
            }
        }, StopOutcome.UNDER_WAY, STOP_WAIT_MILLIS, new java.util.function.Consumer<String>() {
            public void accept(String line) {
                technicalLog("search plan stop -> " + line);
            }
        });
    }

    /** The stop itself: a follow-up research's start is cancelled, the queue stops (even when the cancel failed). */
    private StopOutcome stopSearchPlanNow() {
        boolean cancelled = false;
        RuntimeException failure = null;
        try {
            cancelled = cancelBookGapStart(true);
        } catch (RuntimeException failed) {
            failure = failed; // the start is cancelled once the generation moved; its chat line failed
            try {
                technicalLog("search plan stop -> the cancel failed: " + failed);
            } catch (RuntimeException logFailed) {
                if (logFailed != failed) {
                    failed.addSuppressed(logFailed); // the queue still stops, the cancel's failure stays the one
                }
            }
        }
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        boolean wasRunning = queue != null && queue.isRunning();
        try {
            try {
                if (queue != null) {
                    queue.stop();
                }
            } finally {
                releaseSearchPlanJob();
            }
        } catch (RuntimeException stopFailed) {
            if (failure != null && failure != stopFailed) {
                stopFailed.addSuppressed(failure); // the caller sees both
            }
            throw stopFailed;
        }
        if (failure != null) {
            throw failure;
        }
        return cancelled ? StopOutcome.CANCELLED_START
                : wasRunning ? StopOutcome.STOPPED_RUN : StopOutcome.NOTHING;
    }

    private void releaseSearchPlanJob() {
        com.aresstack.askai.research.transition.PhaseJobRegistry.Job job = searchPlanJob;
        searchPlanJob = null;
        if (job != null && productiveResources != null) {
            productiveResources.phaseJobs().unregister(job);
        }
    }

    /**
     * Plan PR 15: {@code request_research} adds one plan entry; it starts nothing — "Run search plan" on the
     * checklist runs it (a typed line in research/running starts no acquisition).
     */
    String requestResearchCommand(String query, String node) {
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (queue == null || productiveResources == null) {
            return null;
        }
        if (!researchRunning()) {
            return "Not allowed in the current state (" + productiveResources.currentState().getPhaseId() + "/"
                    + productiveResources.currentState().getStateId() + ").";
        }
        String text = query == null ? "" : query.trim();
        if (text.isEmpty()) {
            return "Tool failed: Missing argument: query";
        }
        String id;
        try {
            id = queue.addForNode(node, text);
        } catch (Exception failed) {
            return "Tool failed: the plan entry was not saved (" + failed.getMessage() + ")";
        }
        if (id == null) {
            return "Tool failed: there is no search plan yet.";
        }
        technicalLog("request_research -> ADDED id=" + id + " query=\"" + text + "\"");
        return "ADDED plan entry " + id + " \"" + text + "\". It runs when the user starts the search plan "
                + "(\"Run search plan\" in the Sources tab); nothing was searched yet.";
    }

    /** Plan PR 15: {@code blacklist_add} — the Q2 add-only blacklist path of PR 07, as the user's "+ Add". */
    String blacklistAddCommand(String entry) {
        if (productiveResources == null) {
            return null;
        }
        String value = entry == null ? "" : entry.trim();
        if (value.isEmpty()) {
            return "Tool failed: Missing argument: entry";
        }
        String refusal = addScopeExclusion(value);
        technicalLog("blacklist_add -> " + (refusal == null ? "ADDED" : "REJECTED: " + refusal)
                + " entry=\"" + value + "\"");
        return refusal == null ? "ADDED blacklist entry \"" + value + "\" for future searches."
                : "Tool failed: " + refusal;
    }

    /** Plan PR 14: whether the search plan may run now (research/running). */
    public boolean searchPlanRunnable() {
        return searchPlanQueue != null && researchRunning();
    }

    private boolean researchRunning() {
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento = productiveResources.currentState();
        return com.aresstack.askai.research.state.oo.ResearchStateIds.RESEARCH.equals(memento.getPhaseId())
                && com.aresstack.askai.research.state.oo.ResearchStateIds.RUNNING.equals(memento.getStateId());
    }

    /**
     * Plan PR 14 (D5): a typed search or a research-loop turn started while a planned query runs waits until that
     * query ends. @return {@code true} when {@code work} was deferred
     */
    private boolean deferWhilePlannedQueryRuns(final Runnable work) {
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (queue == null || !queue.hasRunningEntry()) {
            return false;
        }
        return queue.deferUntilEntryEnds(new Runnable() {
            public void run() {
                uiExecutor.execute(work);
            }
        });
    }

    /** Another search, review or agent turn runs: the queue starts no planned query now. */
    private boolean acquisitionBusy() {
        return agentTurnInFlight || postSearchSummaryInFlight || activeManualSearchRequestId != null;
    }

    /** How much of a first chat message becomes the mission (whole sentences). */
    static final int MISSION_FROM_MESSAGE_LIMIT = 1000;

    private void wireSearchPlan(
            final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources,
            com.aresstack.askai.research.transition.TransitionEngine engine) {
        final com.aresstack.askai.research.store.ResearchProjectContext project = resources.getProjectContext();
        final com.aresstack.askai.research.plan.SearchPlanStore store =
                new com.aresstack.askai.research.plan.SearchPlanStore(project.getTaskStore(),
                        project.getProjectDirectory());
        try {
            // the resume pass runs before the queue can start: an interrupted entry is pending again (D5)
            store.resumeAfterInterruption(System.currentTimeMillis());
        } catch (java.io.IOException failed) {
            System.err.println("[search-plan] resume pass failed: " + failed.getMessage());
        }
        queryPlanner = new com.aresstack.askai.research.plan.BackendQueryPlanner(
                new com.aresstack.askai.research.plan.BackendQueryPlanner.Submitter() {
                    public boolean submit(String serviceCommand) {
                        if (handle == null || disposed) {
                            return false;
                        }
                        backend.submitServiceCommand(handle, serviceCommand);
                        return true;
                    }
                }, QUERY_PLAN_TIMEOUT_MILLIS);
        // the Weidezaun limits every planned query, at the seed plan and at every later cycle
        queryPlanner.setAreaSource(
                new com.aresstack.askai.research.plan.BackendQueryPlanner.AreaSource() {
                    public String area() {
                        return researchArea();
                    }
                });
        // the mission's preferred sources reach the planner too, at the seed plan and at every later cycle
        queryPlanner.setPreferenceSource(
                new com.aresstack.askai.research.plan.BackendQueryPlanner.PreferenceSource() {
                    public java.util.List<String> preferredSources() {
                        return sourcePreference().getTerms();
                    }
                });
        final java.util.concurrent.atomic.AtomicReference<com.aresstack.askai.research.search.ManualWebSearchHandle>
                running = new java.util.concurrent.atomic.AtomicReference<
                        com.aresstack.askai.research.search.ManualWebSearchHandle>();
        searchPlanQueue = new com.aresstack.askai.research.plan.SearchPlanQueue(store,
                new com.aresstack.askai.research.plan.SearchPlanQueue.SearchPort() {
                    public String search(String query, String language, String ranking, int visitLimit,
                                         int sourceCap) {
                        // the recorded working language, never the toolbar language (D4)
                        com.aresstack.askai.research.search.ManualWebSearchHandle h = manualWebSearchPort.search(
                                new com.aresstack.askai.research.search.ManualWebSearchRequest(query,
                                        ResearchLanguage.fromCode(language), ranking, visitLimit, sourceCap)
                                        .withSourcePreference(sourcePreference()));
                        running.set(h);
                        return h.getRequestId();
                    }

                    public String searchAsTeam(String query, String language, String ranking, int visitLimit,
                                               int sourceCap, String nodeLabel) {
                        // plan T5: the same search through the one web search tool; the runtime reads its pages
                        // in a worker browser of their own, beside the other planned queries
                        com.aresstack.askai.research.search.ManualWebSearchHandle h = manualWebSearchPort.search(
                                new com.aresstack.askai.research.search.ManualWebSearchRequest(query,
                                        ResearchLanguage.fromCode(language), ranking, visitLimit, sourceCap)
                                        .asTeam(nodeLabel, bookTitleForTeam(),
                                                com.aresstack.askai.research.host.ResearchRuntimeSettings
                                                        .loadTeamFollowLinks(hostStateStore),
                                                com.aresstack.askai.research.host.ResearchRuntimeSettings
                                                        .loadTeamPageCharacters(hostStateStore),
                                                com.aresstack.askai.research.host.ResearchRuntimeSettings
                                                        .loadTeamAnswerTokens(hostStateStore))
                                        .withTeamLanes(com.aresstack.askai.research.host.ResearchRuntimeSettings
                                                        .loadTeamWorkers(hostStateStore),
                                                com.aresstack.askai.research.host.ResearchRuntimeSettings
                                                        .loadTeamSearchesPerPage(hostStateStore),
                                                researchArea())
                                        .withSourcePreference(sourcePreference()));
                        running.set(h);
                        return h.getRequestId();
                    }

                    public void cancel() {
                        com.aresstack.askai.research.search.ManualWebSearchHandle h = running.get();
                        if (h != null) {
                            h.cancel();
                        }
                    }
                },
                new com.aresstack.askai.research.plan.SearchPlanQueue.Sources() {
                    public java.util.List<String> acceptedBy(String requestId) {
                        java.util.List<String> ids = new java.util.ArrayList<String>();
                        for (com.aresstack.askai.research.sources.ResearchSourceRecord record
                                : project.getSourceRepository().find(
                                        com.aresstack.askai.research.sources.SourceQuery.all())) {
                            if (requestId.equals(record.getSearchRequestId())
                                    && com.aresstack.askai.research.sources.SourceEligibility
                                            .isEvidence(record)) {
                                ids.add(record.getSourceId());
                            }
                        }
                        return ids;
                    }

                    public String of(String sourceId) {
                        com.aresstack.askai.research.sources.ResearchSourceRecord record =
                                project.getSourceRepository().get(sourceId);
                        return record == null ? "" : record.getOrigin();
                    }

                    @Override
                    public java.util.List<com.aresstack.askai.research.plan.SearchPlanQueue.ParkedHit> parked() {
                        java.util.List<com.aresstack.askai.research.plan.SearchPlanQueue.ParkedHit> hits =
                                new java.util.ArrayList<com.aresstack.askai.research.plan.SearchPlanQueue.ParkedHit>();
                        for (com.aresstack.askai.research.sources.ResearchSourceRecord record
                                : project.getSourceRepository().find(
                                        com.aresstack.askai.research.sources.SourceQuery.all())) {
                            if (record.isParked() && record.getStatus()
                                    == com.aresstack.askai.research.sources.SourceStatus.PARKED) {
                                hits.add(new com.aresstack.askai.research.plan.SearchPlanQueue.ParkedHit(
                                        record.getSourceId(), record.getUrl(), record.getTitle(),
                                        record.getPlanEntryId(), record.getSearchRequestId(),
                                        record.getRerankScore()));
                            }
                        }
                        return hits;
                    }
                },
                new com.aresstack.askai.research.plan.SearchPlanQueue.Busy() {
                    public boolean busy() {
                        return acquisitionBusy();
                    }
                },
                new com.aresstack.askai.research.plan.SearchPlanQueue.Listener() {
                    public void changed() {
                        uiExecutor.execute(new Runnable() {
                            public void run() {
                                refreshPlanProgress();
                                fireStateChanged();
                            }
                        });
                    }

                    public void queriesRejected(final java.util.Map<String, String> rejected) {
                        for (java.util.Map.Entry<String, String> r : rejected.entrySet()) {
                            technicalLog("search-plan query rejected \"" + r.getKey() + "\": " + r.getValue());
                        }
                        final String line = planRejectedLine(rejected, playbook.isGerman());
                        uiExecutor.execute(new Runnable() {
                            public void run() {
                                if (sink != null) {
                                    String id = "search-plan-rejected-" + System.currentTimeMillis();
                                    sink.appendInfoMessage(id, line);
                                    journal.attribute(id, com.aresstack.askai.research.state.oo.ResearchStateIds
                                            .RESEARCH);
                                    persistJournalNow();
                                }
                            }
                        });
                    }

                    public void allNodesCovered(final int nodes, final int sources) {
                        technicalLog("search-plan every node has its sources: " + nodes + " nodes, " + sources
                                + " sources");
                        uiExecutor.execute(new Runnable() {
                            public void run() {
                                if (sink != null) {
                                    String id = "search-plan-covered-" + System.currentTimeMillis();
                                    sink.appendInfoMessage(id, com.aresstack.askai.research.plan.SearchPlanQueue
                                            .allCoveredLine(playbook.isGerman(), nodes, sources,
                                                    com.aresstack.askai.research.host.ResearchRuntimeSettings
                                                            .loadPlanPrimarySource(hostStateStore)));
                                    journal.attribute(id, com.aresstack.askai.research.state.oo.ResearchStateIds
                                            .RESEARCH);
                                    persistJournalNow();
                                }
                            }
                        });
                    }

                    public void cycleGoesOn(
                            final com.aresstack.askai.research.plan.SearchPlanQueue.CycleCheck check) {
                        technicalLog("search-plan cycle " + check.getCycle() + " checked: " + check.getCovered()
                                + " of " + check.getNodes() + " nodes covered, the plan goes on for "
                                + check.getOpen());
                        uiExecutor.execute(new Runnable() {
                            public void run() {
                                if (sink != null) {
                                    String id = "search-plan-cycle-" + System.currentTimeMillis();
                                    sink.appendInfoMessage(id, com.aresstack.askai.research.plan.SearchPlanQueue
                                            .cycleGoesOnLine(playbook.isGerman(), check));
                                    journal.attribute(id, com.aresstack.askai.research.state.oo.ResearchStateIds
                                            .RESEARCH);
                                    persistJournalNow();
                                }
                            }
                        });
                    }

                    public void entryEnded(final com.aresstack.askai.research.plan.SearchPlanEntry entry) {
                        if (com.aresstack.askai.research.drafting.GapResearch.isGapEntry(entry)
                                && !entry.getAcceptedSourceIds().isEmpty()) {
                            markSectionsStaleAfterGapResearch();
                        }
                        if (entry.getId().startsWith(
                                com.aresstack.askai.research.plan.SearchPlanQueue.BOOK_GAP_PREFIX)) {
                            maybeFinishBookGaps(null); // the last search of the follow-up research gives its summary
                            bookGapSearchEndedLate(entry); // or one its source limit held back ran later
                        }
                    }

                    public void finished(final com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome) {
                        releaseSearchPlanJob();
                        boolean spoke = maybeFinishBookGaps(outcome);
                        // the follow-up research's own run: its German line says how it ended or paused, and the
                        // plan's outcome (concept coverage, "run the plan again") would contradict it. Without
                        // any line of it (no record) the plan's outcome is the only word on the run.
                        final boolean ownSummary = (spoke && bookGapBounded) || (outcome.getReason()
                                == com.aresstack.askai.research.plan.SearchPlanQueue.Reason.ENTRIES_DONE
                                && bookGapSpoke);
                        uiExecutor.execute(new Runnable() {
                            public void run() {
                                finishPlanProgress(outcome);
                                if (sink != null && !ownSummary) {
                                    String id = "search-plan-outcome-" + System.currentTimeMillis();
                                    sink.appendInfoMessage(id, outcome.text(playbook.isGerman()));
                                    journal.attribute(id, com.aresstack.askai.research.state.oo.ResearchStateIds
                                            .RESEARCH);
                                    persistJournalNow();
                                }
                                fireStateChanged();
                            }
                        });
                    }
                },
                new java.util.concurrent.Executor() {
                    public void execute(Runnable command) {
                        uiExecutor.execute(command);
                    }
                },
                new com.aresstack.askai.research.plan.SearchPlanQueue.Clock() {
                    public long now() {
                        return System.currentTimeMillis();
                    }
                },
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadSearchPlanCaps(hostStateStore),
                new com.aresstack.askai.research.plan.SearchPlanQueue.Replanner() {
                    public void replan(final com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Request request,
                                       final com.aresstack.askai.research.plan.SearchPlanQueue.Replanned callback) {
                        // the planner call may take minutes on a small model: never on the UI executor
                        Thread planning = new Thread(new Runnable() {
                            public void run() {
                                callback.done(planNextCycle(request));
                            }
                        }, "search-plan-cycle-" + request.getCycle());
                        planning.setDaemon(true);
                        planning.start();
                    }
                });
        // plan T5: the research team runs several planned queries at once (read at every dispatch)
        // component 4, the search hygiene: every planned, cycle, worker and gap query is checked for its form, a
        // repeat and the blacklist before it runs; its nearness to the mind map is logged, never a reason
        searchPlanQueue.setQueryGate(new com.aresstack.askai.research.plan.SearchPlanQueue.QueryGate() {
            public com.aresstack.askai.research.domain.scope.TypedBlacklist blacklist() {
                return com.aresstack.askai.research.domain.scope.TypedBlacklist.of(currentScopeDraft());
            }

            public String nearness(String query) {
                return planQueryNearness(query);
            }
        });
        searchPlanQueue.setTeam(new com.aresstack.askai.research.plan.SearchPlanQueue.Team() {
            public int workers() {
                return com.aresstack.askai.research.host.ResearchRuntimeSettings.loadTeamWorkers(hostStateStore);
            }

            public int nextSearchBelow() {
                return com.aresstack.askai.research.host.ResearchRuntimeSettings
                        .loadTeamNextSearchBelow(hostStateStore);
            }
        });
        // plan T4 gap review: at every cycle boundary the shared topic analysis of the material read so far
        // decides which nodes are thin, redundant or missing and which new topics lie inside the Weidezaun
        searchPlanQueue.setGapReview(new com.aresstack.askai.research.host.TopicAnalysisGapReview(
                com.aresstack.askai.research.host.TopicAnalysisGapReview.inputs(
                        new java.util.function.Supplier<
                                com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery>() {
                            public com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery get() {
                                return topicDiscovery();
                            }
                        },
                        new java.util.function.Supplier<java.util.List<String>>() {
                            public java.util.List<String> get() {
                                try {
                                    com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
                                    return frozen == null ? java.util.Collections.<String>emptyList()
                                            : frozen.getPin().getBlacklist();
                                } catch (com.aresstack.askai.research.transition.CorruptProjectFileException
                                        corrupt) {
                                    return java.util.Collections.<String>emptyList();
                                }
                            }
                        }, hostStateStore, new java.util.function.Function<String, String>() {
                            public String apply(String sourceId) {
                                // the same domain the shared analysis counts for the source (its URL's host)
                                com.aresstack.askai.research.sources.ResearchSourceRecord record =
                                        project.getSourceRepository().get(sourceId);
                                return record == null ? "" : com.aresstack.askai.research.host.TopicAnalysisInputs
                                        .host(record.getUrl());
                            }
                        }, new java.util.function.Predicate<String>() {
                            public boolean test(String sourceId) {
                                // read as the plan's coverage counts a source: its primary address counts only then
                                return com.aresstack.askai.research.sources.SourceEligibility.isEvidence(
                                        project.getSourceRepository().get(sourceId));
                            }
                        })));
        // every source carries the phase and the plan entry of the search that found it
        final com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        com.aresstack.askai.research.capture.SourceAcceptanceService acceptance = resources.acceptance();
        if (acceptance != null) {
            acceptance.setSourceTagger(
                new com.aresstack.askai.research.capture.SourceAcceptanceService.SourceTagger() {
                    public String phaseFor(String searchRequestId) {
                        String phase = queue.phaseFor(searchRequestId);
                        return phase.isEmpty() ? resources.currentState().getPhaseId() : phase;
                    }

                    public String planEntryFor(String searchRequestId) {
                        return queue.entryFor(searchRequestId);
                    }
                });
        }
        engine.addHook(new com.aresstack.askai.research.transition.PhaseTransitionHook() {
            public java.util.List<String> effects(
                    com.aresstack.askai.research.transition.PhaseTransition transition) {
                if (transition.getCommand() == ResearchCommandType.START_RESEARCH) {
                    return java.util.Collections.singletonList(EFFECT_SEARCH_PLAN);
                }
                boolean fromSources = transition.getFrom() != null
                        && com.aresstack.askai.research.state.oo.ResearchStateIds.RESEARCH
                                .equals(transition.getFrom().getPhaseId());
                if (fromSources && transition.getCommand() == ResearchCommandType.REQUEST_REVISION
                        && !transition.getComment().trim().isEmpty()) {
                    return java.util.Collections.singletonList(EFFECT_PRIORITY_ENTRY);
                }
                if (fromSources && transition.getCommand() == ResearchCommandType.REQUEST_EVIDENCE_REVIEW) {
                    return java.util.Collections.singletonList(EFFECT_GATE_COVERAGE);
                }
                return java.util.Collections.<String>emptyList();
            }
        });
        // plan PR 14: "Request changes" at the gate becomes a priority entry that runs first
        engine.registerEffect(EFFECT_PRIORITY_ENTRY, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(com.aresstack.askai.research.transition.PhaseTransition transition) {
                String comment = transition.getComment().trim();
                try {
                    queue.addPriority("priority-" + transition.getId(),
                            com.aresstack.askai.research.state.oo.ResearchStateIds.RESEARCH,
                            com.aresstack.askai.research.plan.SearchPlanQueue.priorityQuery(comment),
                            (playbook.isGerman() ? "Änderungen verlangt: " : "Changes requested: ") + comment);
                } catch (Exception failed) {
                    System.err.println("[search-plan] priority entry not added: " + failed.getMessage());
                    return;
                }
                uiExecutor.execute(new Runnable() {
                    public void run() {
                        runSearchPlan();
                    }
                });
            }
        });
        // plan PR 14: the gate message lists the uncovered nodes
        engine.registerEffect(EFFECT_GATE_COVERAGE, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(final com.aresstack.askai.research.transition.PhaseTransition transition) {
                final String text;
                try {
                    // the caps as the settings stand now, for the plan's outcome and the held follow-up searches
                    // alike: "Request changes" runs the plan with them (startSearchPlanRun), and the user may have
                    // changed "Sources for the Sources phase" since the plan last ran (review of PR #297)
                    com.aresstack.askai.research.plan.SearchPlanCoverage.Caps caps =
                            com.aresstack.askai.research.host.ResearchRuntimeSettings.loadSearchPlanCaps(
                                    hostStateStore);
                    queue.setCaps(caps);
                    text = gateCoverageText(queue.outcome(), pendingPlanEntries(queue, false),
                            pendingPlanEntries(queue, true), heldFollowUpEntries(queue, caps), playbook.isGerman());
                } catch (Exception unreadable) {
                    System.err.println("[search-plan] coverage not read: " + unreadable.getMessage());
                    return;
                }
                if (text == null || sink == null) {
                    return;
                }
                uiExecutor.execute(new Runnable() {
                    public void run() {
                        sink.appendInfoMessage(publish("gate-coverage-" + transition.getId()), text);
                    }
                });
            }
        });
        engine.registerEffect(EFFECT_SEARCH_PLAN, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(com.aresstack.askai.research.transition.PhaseTransition transition) {
                // the planner call may take minutes; it must not hold the effect worker (later transitions).
                // The marker keeps the build recoverable: a session opened after a crash builds again.
                try {
                    store.markBuildPending();
                } catch (java.io.IOException failed) {
                    System.err.println("[search-plan] build marker not written: " + failed.getMessage());
                }
                startSearchPlanBuild(store);
            }
        });
        if (store.isBuildPending()) {
            startSearchPlanBuild(store); // the last build did not finish before the app ended
        } else if (hasPendingPlanEntries(store)) {
            // The plan is resumable (M2): a session opened in research/running with pending entries (the app
            // or the research plugin was restarted while the plan ran) continues the plan by itself instead of
            // leaving 17 planned queries "submitted" forever, as the live run of 2026-11-09 did.
            startSearchPlanWhenActive("search-plan resumed after a restart");
        }
    }

    /** A plan start that waits for {@link #activate()}: the productive search port exists only after it. */
    private volatile String pendingSearchPlanStart;

    /**
     * Run the search plan once the session is active (Codex, PR #153): {@code wireSearchPlan} and the plan build
     * run before {@link #activate()} installs the productive manual search port, and a query started on the
     * logging port would stay RUNNING forever. Before activation the start is parked and activation runs it.
     */
    private void startSearchPlanWhenActive(final String logLine) {
        if (!started) {
            pendingSearchPlanStart = logLine == null ? "" : logLine;
            return;
        }
        uiExecutor.execute(new Runnable() {
            public void run() {
                if (productiveResources != null && !productiveResources.isClosed() && researchRunning()
                        && resumeSearchPlan() && logLine != null && !logLine.isEmpty()) {
                    technicalLog(logLine);
                }
                fireStateChanged();
            }
        });
    }

    /**
     * Runs the plan at a session start: an unfinished follow-up research ({@code /research-book-gaps}) with searches
     * left runs only these, as when it started them (no research cycle follows; Codex, PR #297), else the whole plan.
     */
    private boolean resumeSearchPlan() {
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        if (queue != null && resources != null && resources.getProjectContext() != null) {
            java.io.File projectDir = resources.getProjectContext().getProjectDirectory();
            com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded record = readBookGapRecord(projectDir);
            if (record != null && !record.isFinished()) {
                java.util.List<String> open = new java.util.ArrayList<String>();
                for (java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain
                        : bookGapChains(record, planEntries(queue)).values()) {
                    for (com.aresstack.askai.research.plan.SearchPlanEntry entry : chain) {
                        com.aresstack.askai.research.plan.SearchPlanEntry.Status status = entry.getStatus();
                        if (status == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                                || status == com.aresstack.askai.research.plan.SearchPlanEntry.Status.RUNNING) {
                            open.add(entry.getId());
                        }
                    }
                }
                if (!open.isEmpty()) {
                    return startSearchPlanRun(open);
                }
                maybeFinishBookGaps(null); // its searches ended before the app did: the summary it still owes
            }
        }
        return runSearchPlan();
    }

    /** Whether the stored plan still has pending entries (the queue has work left). */
    private static boolean hasPendingPlanEntries(com.aresstack.askai.research.plan.SearchPlanStore store) {
        try {
            if (store.loadRecord() == null) {
                return false;
            }
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return false;
        }
        for (com.aresstack.askai.research.plan.SearchPlanEntry entry : store.loadEntries().values()) {
            if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING) {
                return true;
            }
        }
        return false;
    }

    /** Plan PR 14 (D4): shown where an approved source cannot be excluded or downgraded. */
    public static final String REOPEN_SOURCES = "Reopen Sources to remove an approved source.";

    /**
     * Plan PR 14: the sources pin on {@code APPROVE_EVIDENCE} and the rule that an approved source is excluded or
     * downgraded only in {@code research/running}. Sources found later are not in the pin and stay free.
     */
    private void wireApprovedSources(
            final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources,
            final com.aresstack.askai.research.transition.TransitionEngine engine) {
        final com.aresstack.askai.research.sources.ResearchSourceRepository repository = resources.getRepository();
        if (repository == null || bookManifest == null) {
            return;
        }
        engine.addHook(new com.aresstack.askai.research.book.SourcesFreezeHook(repository, bookManifest));
        if (repository instanceof com.aresstack.askai.research.store.FileResearchSourceRepository) {
            ((com.aresstack.askai.research.store.FileResearchSourceRepository) repository).setUpdateGuard(
                    new com.aresstack.askai.research.store.FileResearchSourceRepository.UpdateGuard() {
                        public String refusal(com.aresstack.askai.research.sources.ResearchSourceRecord current,
                                              com.aresstack.askai.research.sources.SourceUpdate update) {
                            return approvedSourceRefusal(current, update);
                        }
                    });
        }
    }

    /** The refusal for a change of an approved source, or {@code null} (plan PR 14). */
    String approvedSourceRefusal(com.aresstack.askai.research.sources.ResearchSourceRecord current,
                                 com.aresstack.askai.research.sources.SourceUpdate update) {
        if (!approvedSourceDowngrade(current, update) || researchRunning()) {
            return null;
        }
        return isApprovedSource(current.getSourceId()) ? REOPEN_SOURCES : null;
    }

    static boolean approvedSourceDowngrade(com.aresstack.askai.research.sources.ResearchSourceRecord current,
                                           com.aresstack.askai.research.sources.SourceUpdate update) {
        // excluded: the status leaves the research set (excluded, duplicate, superseded); downgraded: the
        // relevance drops
        return (com.aresstack.askai.research.sources.SourceEligibility.isEligibleStatus(current.getStatus())
                && !com.aresstack.askai.research.sources.SourceEligibility.isEligibleStatus(update.getStatus()))
                || update.getRelevance().ordinal() < current.getRelevance().ordinal();
    }

    /** Whether the valid sources pin names this source. */
    public boolean isApprovedSource(String sourceId) {
        com.aresstack.askai.research.book.BookManifest manifest = bookManifest;
        if (manifest == null || productiveResources == null || sourceId == null) {
            return false;
        }
        final com.aresstack.askai.research.transition.TransitionEngine engine = productiveResources.transitions();
        try {
            com.aresstack.askai.research.book.SourcesPin pin = manifest.validSourcesPin(
                    new com.aresstack.askai.research.book.BookManifest.CommitCheck() {
                        public boolean isCommitted(String transitionId) {
                            return engine.isCommitted(transitionId);
                        }
                    });
            return pin != null && pin.contains(sourceId);
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return true; // fail closed: a damaged manifest never lets an approved source go
        }
    }

    private void startSearchPlanBuild(final com.aresstack.askai.research.plan.SearchPlanStore store) {
        Thread build = new Thread(new Runnable() {
            public void run() {
                buildSearchPlan(store);
            }
        }, "search-plan-build");
        build.setDaemon(true);
        build.start();
    }

    /**
     * The {@code START_RESEARCH} effect (D5): build or merge the plan from the Phase-1 record minus the current
     * blacklist, then start the queue (Q4) and release the research turn after the first planned query.
     * Idempotent per transition: a re-run merges into the stored plan and adds nothing new.
     */
    private void buildSearchPlan(com.aresstack.askai.research.plan.SearchPlanStore store) {
        com.aresstack.askai.research.book.FrozenConcept frozen;
        try {
            frozen = frozenConcept();
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            System.err.println("[search-plan] no plan: " + corrupt.getMessage());
            return;
        }
        if (frozen == null) {
            store.clearBuildPending(); // nothing to build from (no Phase-1 record)
            return;
        }
        java.util.List<String> blacklist = new java.util.ArrayList<String>(frozen.getPin().getBlacklist());
        for (String term : currentBlacklistTerms()) {
            if (!blacklist.contains(term)) {
                blacklist.add(term);
            }
        }
        com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
        String identity = service == null ? null
                : service.store().identityHistoryContent(frozen.getPin().getWorkingRevision());
        java.util.List<com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Node> nodes =
                com.aresstack.askai.research.plan.ConceptPlanNodes.of(frozen.getApprovedDocument(),
                        frozen.getEffectiveDocument(), identity, frozen.getMission(), blacklist);
        java.util.List<String> exclusionCards = com.aresstack.askai.research.plan.ExclusionCards
                .of(frozen.getEffectiveDocument(), frozen.getMission()).getCards();
        if (!exclusionCards.isEmpty()) {
            System.err.println("[search-plan] cards taken as the mission's exclusions, no theme: " + exclusionCards);
        }
        com.aresstack.askai.research.plan.SearchPlanCoverage.Caps caps =
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadSearchPlanCaps(hostStateStore);
        try {
            com.aresstack.askai.research.plan.SearchPlanMerger.Result result =
                    com.aresstack.askai.research.plan.SearchPlanBuilder.build(store,
                            new com.aresstack.askai.research.plan.SearchPlanBuilder.Input(
                                    com.aresstack.askai.research.state.oo.ResearchStateIds.RESEARCH,
                                    frozen.getRevision(), frozen.getLanguage(), bookTitle(frozen), nodes, blacklist,
                                    com.aresstack.askai.research.plan.SourcePreference.of(frozen.getMission(),
                                            com.aresstack.askai.research.host.ResearchRuntimeSettings
                                                    .loadSourcePreference(hostStateStore))),
                            queryPlanner, seedQueriesPerNode(caps), System.currentTimeMillis());
            store.clearBuildPending();
            System.err.println("[search-plan] plan built: nodes=" + nodes.size() + " added=" + result.getAdded());
        } catch (java.io.IOException | com.aresstack.askai.research.transition.CorruptProjectFileException failed) {
            System.err.println("[search-plan] the plan could not be stored: " + failed.getMessage());
            return;
        }
        // Q4: the plan starts after the approval (it waits for a running turn), and never before activation
        startSearchPlanWhenActive("search-plan started after the build");
    }

    /**
     * The queries per node the seed plan starts with: with the research team only the concept's breadth (setting
     * "Seed queries per node"), the deeper queries come from what the team reads; without it the whole budget.
     */
    private int seedQueriesPerNode(com.aresstack.askai.research.plan.SearchPlanCoverage.Caps caps) {
        if (com.aresstack.askai.research.host.ResearchRuntimeSettings.loadTeamWorkers(hostStateStore) <= 0) {
            return caps.getQueriesPerNode();
        }
        return Math.min(caps.getQueriesPerNode(),
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadTeamSeedQueriesPerNode(hostStateStore));
    }

    /** Plan T5: the book title of the frozen concept for the page workers' brief; empty when none is frozen. */
    /**
     * The mission's source preference under the current settings ({@link
     * com.aresstack.askai.research.plan.SourcePreference}); none without a frozen concept.
     */
    private com.aresstack.askai.research.plan.SourcePreference sourcePreference() {
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            if (frozen == null) {
                return com.aresstack.askai.research.plan.SourcePreference.NONE;
            }
            return com.aresstack.askai.research.plan.SourcePreference.of(frozen.getMission(),
                    com.aresstack.askai.research.host.ResearchRuntimeSettings.loadSourcePreference(hostStateStore));
        } catch (Exception unreadable) {
            return com.aresstack.askai.research.plan.SourcePreference.NONE;
        }
    }

    private String bookTitleForTeam() {
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            return frozen == null ? "" : bookTitle(frozen);
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return "";
        }
    }

    /**
     * M2: the planner request of a later research cycle, completed with the book title and the blacklist of the
     * frozen concept (as the first plan), then answered by the planner role; {@code null} on any failure.
     */
    private com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Result planNextCycle(
            com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Request request) {
        com.aresstack.askai.research.plan.BackendQueryPlanner planner = queryPlanner;
        if (planner == null) {
            return null;
        }
        java.util.List<String> blacklist = new java.util.ArrayList<String>();
        String title = "";
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            if (frozen != null) {
                blacklist.addAll(frozen.getPin().getBlacklist());
                title = bookTitle(frozen);
            }
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            technicalLog("search-plan cycle " + request.getCycle() + ": concept not read: " + corrupt.getMessage());
            return null;
        }
        for (String term : currentBlacklistTerms()) {
            if (!blacklist.contains(term)) {
                blacklist.add(term);
            }
        }
        technicalLog("search-plan cycle " + request.getCycle() + ": planning " + request.getNodes().size()
                + " uncovered node(s), " + request.getQueriesRun().size() + " queries already run");
        com.aresstack.askai.research.domain.plan.ConceptQueryPlan.Result result =
                planner.plan(request.withBook(title, blacklist));
        technicalLog("search-plan cycle " + request.getCycle() + ": planner "
                + (result == null ? "gave no answer" : "answered for " + result.getNodes().size() + " node(s)"));
        return result;
    }

    private static String bookTitle(com.aresstack.askai.research.book.FrozenConcept frozen) {
        return frozen.getBookTitle();
    }

    // ------------------------------------------------------------------ PR 07: concept freeze

    /** The book manifest of this productive session ({@code null} in fake mode). */
    private volatile com.aresstack.askai.research.book.BookManifest bookManifest;

    private com.aresstack.askai.research.book.Phase1Source phase1Source() {
        return new com.aresstack.askai.research.book.Phase1Source() {
            public com.aresstack.askai.research.store.FileConceptStore conceptStore() {
                com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
                return service == null ? null : service.store();
            }

            public String mission() {
                return currentScopeDraft().getMission();
            }

            public String deliverable() {
                // Repair plan step 1: the scoping grammar cannot carry a length; the mission's length fills the gap.
                com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft = currentScopeDraft();
                return com.aresstack.askai.research.domain.scope.DeliverableLengthText.effective(
                        draft.getDeliverable(), draft.getMission(),
                        com.aresstack.askai.research.host.ResearchRuntimeSettings.loadLengthFromMission(
                                hostStateStore));
            }

            public String language() {
                return sessionLanguage.currentLanguage().getCode();
            }

            public java.util.List<String> blacklist() {
                return currentBlacklistTerms();
            }

            public com.aresstack.askai.research.concept.questions.MissionQuestionList questions() {
                com.aresstack.askai.research.concept.questions.FileMissionQuestionStore store =
                        missionQuestionStore();
                return store == null ? com.aresstack.askai.research.concept.questions.MissionQuestionList.empty()
                        : store.load();
            }
        };
    }

    static String describeDeliverable(com.aresstack.askai.research.domain.scope.ResearchDeliverable deliverable) {
        return com.aresstack.askai.research.domain.scope.DeliverableLengthText.describe(deliverable);
    }

    /** The book manifest, or {@code null} in fake mode. */
    public com.aresstack.askai.research.book.BookManifest bookManifest() {
        return bookManifest;
    }

    /**
     * The effective frozen concept (D4) — the only way later phases see Phase 1: the approved revision minus
     * the recorded blacklist, with mission, deliverable and language from the Phase-1 record.
     * @return {@code null} before the first committed {@code SUBMIT_SCOPE} or in fake mode
     */
    public com.aresstack.askai.research.book.FrozenConcept frozenConcept()
            throws com.aresstack.askai.research.transition.CorruptProjectFileException {
        com.aresstack.askai.research.book.BookManifest manifest = bookManifest;
        com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
        if (manifest == null || service == null || productiveResources == null) {
            return null;
        }
        final com.aresstack.askai.research.transition.TransitionEngine engine = productiveResources.transitions();
        return com.aresstack.askai.research.book.FrozenConcept.read(manifest, service.store(),
                new com.aresstack.askai.research.book.BookManifest.CommitCheck() {
                    public boolean isCommitted(String transitionId) {
                        return engine.isCommitted(transitionId);
                    }
                });
    }

    /**
     * D6: the session's shared topic discovery with its topic analysis bound to this session's concept, search
     * fence, eligible sources, pending sources and settings; {@code null} without the knowledge capability. Phase 2
     * reads {@code latestAnalysis()} and calls {@code requestAtCycleBoundary()} at the end of a research cycle;
     * the outline generation takes {@code analysisFor(monitor)}.
     */
    public synchronized com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery topicDiscovery() {
        final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        if (resources == null || resources.isClosed() || resources.topicDiscovery() == null
                || resources.outlineEmbeddings() == null) {
            return null;
        }
        com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery discovery =
                resources.topicDiscovery();
        if (analysisBoundTo != discovery) {
            discovery.setAnalysisInputs(new com.aresstack.askai.research.host.TopicAnalysisInputs(
                    new com.aresstack.askai.research.host.TopicAnalysisInputs.Source() {
                        public com.aresstack.askai.research.book.FrozenConcept frozenConcept() throws Exception {
                            return ResearchAgentSession.this.frozenConcept();
                        }

                        public com.aresstack.askai.research.store.FileConceptStore conceptStore() {
                            com.aresstack.askai.research.concept.ConceptBranchService service =
                                    conceptBranchService();
                            return service == null ? null : service.store();
                        }

                        public String approvedTitle(com.aresstack.askai.research.book.FrozenConcept frozen) {
                            return ResearchAgentSession.bookTitle(frozen);
                        }

                        public java.util.Collection<String> pinnedSourceIds() throws Exception {
                            return ResearchAgentSession.this.pinnedSourceIds();
                        }

                        public java.util.Collection<com.aresstack.askai.research.sources.ResearchSourceRecord>
                                sources() {
                            return resources.getRepository().find(
                                    com.aresstack.askai.research.sources.SourceQuery.all());
                        }

                        public com.aresstack.askai.research.knowledge.topic.ScopeFence fence() {
                            return currentScopeFence();
                        }

                        public java.util.Set<String> pendingSourceIds() {
                            com.aresstack.askai.research.knowledge.processing.SourceProcessingQueue queue =
                                    resources.processingQueue();
                            return queue == null ? java.util.Collections.<String>emptySet()
                                    : queue.pendingSourceIds();
                        }

                        public com.aresstack.askai.research.host.EvidenceAnalysisSettings settings() {
                            return hostStateStore == null
                                    ? com.aresstack.askai.research.host.EvidenceAnalysisSettings.defaults()
                                    : com.aresstack.askai.research.host.EvidenceAnalysisSettings.load(
                                            hostStateStore);
                        }

                        public String embeddingFingerprint() {
                            String fingerprint = resources.writerEmbeddingFingerprint();
                            return fingerprint == null ? "" : fingerprint;
                        }
                    }, resources.outlineEmbeddings()));
            analysisBoundTo = discovery;
            resources.analysisInputsChanged(); // the check at attach time ran before the inputs were bound
        }
        return discovery;
    }

    /** The fence anchors embedded as documents (the passages' world); the gate keeps its raw ones apart. */
    private static final String TOPIC_FENCE_VECTORS_FILE = "topic-fence-anchor-vectors.json";

    /** The discovery the session's analysis inputs are bound to (a re-attached knowledge pipeline is bound again). */
    private com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery analysisBoundTo;

    /**
     * D6: the search fence for the topic analysis: the SAME anchors (concept as IN, blacklist as OUT via
     * {@code ConceptAnchorProjection}) and thresholds as the search scope gate ({@link #searchScopeBeginLine()}),
     * embedded in the passages' vector world (document role of the knowledge embedding, its own cached index next to
     * the gate's raw one) so a topic centroid is comparable; {@code null} without anchors or when they cannot be read
     * (topics are then UNCLASSIFIED, never guessed).
     */
    private com.aresstack.askai.research.knowledge.topic.ScopeFence currentScopeFence() {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        if (coordinator == null || !coordinator.isUsable() || resources == null || resources.isClosed()
                || resources.outlineEmbeddings() == null || resources.writerEmbeddingFingerprint() == null) {
            return null;
        }
        final com.aresstack.askai.research.knowledge.EmbeddingPort embeddings = resources.outlineEmbeddings();
        String documentWorld = resources.writerEmbeddingFingerprint();
        com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft = coordinator.current();
        com.aresstack.askai.research.concept.ConceptBranchService conceptService = conceptBranchService();
        java.util.List<com.aresstack.askai.research.domain.scope.ScopeAnchor> fenceAnchors =
                com.aresstack.askai.research.scope.ScopeSweepPlanAssembler.combinedAnchors(draft,
                        com.aresstack.askai.research.scope.ConceptAnchorProjection.anchorsOf(
                                conceptService == null ? null : conceptService.snapshot().getDocumentJson(),
                                draft));
        if (fenceAnchors.isEmpty()) {
            return null;
        }
        java.util.Map<String, String> labels = new java.util.LinkedHashMap<String, String>();
        for (com.aresstack.askai.research.domain.scope.ScopeAnchor anchor : fenceAnchors) {
            labels.put(anchor.getAnchorId(), anchor.getSemanticText());
        }
        com.aresstack.askai.research.store.ScopeAnchorVectorIndex.AnchorEmbedder documentEmbedder =
                new com.aresstack.askai.research.store.ScopeAnchorVectorIndex.AnchorEmbedder() {
                    public java.util.List<float[]> embed(java.util.List<String> semanticTexts) {
                        java.util.List<float[]> values = new java.util.ArrayList<float[]>();
                        for (com.aresstack.askai.research.knowledge.EmbeddingPort.EmbeddingVector vector
                                : embeddings.embedDocuments(semanticTexts)) {
                            values.add(vector.getValues());
                        }
                        return values;
                    }
                };
        try {
            return new com.aresstack.askai.research.knowledge.topic.ScopeFence(
                    new com.aresstack.askai.research.store.ScopeAnchorVectorIndex(new java.io.File(
                            resources.getProjectContext().getProjectDirectory(), TOPIC_FENCE_VECTORS_FILE))
                            .vectorsFor(fenceAnchors, documentWorld, documentEmbedder),
                    labels,
                    com.aresstack.askai.research.host.ResearchRuntimeSettings
                            .loadScopeSweepConfiguration(getHostStateStore()).fenceThresholds,
                    draft.getRevision(), documentWorld);
        } catch (java.io.IOException | RuntimeException unreadable) {
            technicalLog("topic-analysis fence unavailable: " + unreadable.getMessage());
            return null;
        }
    }

    /** The source ids of the approved source set (sources pin); empty before one. */
    private java.util.List<String> pinnedSourceIds()
            throws com.aresstack.askai.research.transition.CorruptProjectFileException {
        java.util.List<String> ids = new java.util.ArrayList<String>();
        com.aresstack.askai.research.book.BookManifest manifest = bookManifest;
        com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        if (manifest == null || resources == null) {
            return ids;
        }
        final com.aresstack.askai.research.transition.TransitionEngine engine = resources.transitions();
        com.aresstack.askai.research.book.SourcesPin pin = manifest.validSourcesPin(
                new com.aresstack.askai.research.book.BookManifest.CommitCheck() {
                    public boolean isCommitted(String transitionId) {
                        return engine.isCommitted(transitionId);
                    }
                });
        if (pin != null) {
            for (com.aresstack.askai.research.book.SourcesPin.Entry entry : pin.getSources()) {
                ids.add(entry.getSourceId());
            }
        }
        return ids;
    }

    /** Plan PR 22: the outline generation of this session, built on first use; {@code null} without knowledge. */
    private com.aresstack.askai.research.host.OutlineGeneration outlineGeneration;
    private final java.util.concurrent.ExecutorService outlineGenerationExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(new java.util.concurrent.ThreadFactory() {
                public Thread newThread(Runnable runnable) {
                    Thread thread = new Thread(runnable, "research-outline-generation");
                    thread.setDaemon(true);
                    return thread;
                }
            });

    private synchronized com.aresstack.askai.research.host.OutlineGeneration outlineGeneration() {
        final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        if (resources == null || resources.isClosed() || resources.topicDiscovery() == null
                || resources.outlineRun() == null) {
            return null;
        }
        if (outlineGeneration == null) {
            outlineGeneration = new com.aresstack.askai.research.host.OutlineGeneration(
                    new com.aresstack.askai.research.host.OutlineGeneration.Inputs() {
                        public com.aresstack.askai.research.outline.OutlineWorkspace workspace() {
                            return outlineWorkspace();
                        }

                        public com.aresstack.askai.research.book.FrozenConcept frozenConcept() throws Exception {
                            return ResearchAgentSession.this.frozenConcept();
                        }

                        public String bookTitle(com.aresstack.askai.research.book.FrozenConcept frozen) {
                            return ResearchAgentSession.bookTitle(frozen);
                        }

                        public com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery
                                discovery() {
                            return topicDiscovery();
                        }

                        public com.aresstack.askai.research.host.OutlineGenerationSettings settings() {
                            return hostStateStore == null
                                    ? com.aresstack.askai.research.host.OutlineGenerationSettings.defaults()
                                    : com.aresstack.askai.research.host.OutlineGenerationSettings.load(
                                            hostStateStore);
                        }

                        public com.aresstack.askai.research.runtime.team.MainModelChat synthesisChat(
                                com.aresstack.askai.research.outline.synthesis.OutlineSynthesisSettings settings) {
                            com.aresstack.askai.agent.model.port.ModelPort port = hostContext == null ? null
                                    : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class);
                            return port == null ? null
                                    : com.aresstack.askai.research.runtime.team.PortMainModelChat.forRole(port,
                                            com.aresstack.askai.research.outline.synthesis.OutlineSynthesizer.ROLE,
                                            java.time.Duration.ofSeconds(settings.getCallTimeoutSeconds()));
                        }

                        public long now() {
                            return System.currentTimeMillis();
                        }

                        public java.util.Map<String, String> conceptNodeLabels(
                                com.aresstack.askai.research.book.FrozenConcept frozen) {
                            java.util.Map<String, String> labels = new java.util.LinkedHashMap<String, String>();
                            com.aresstack.askai.research.concept.ConceptBranchService service =
                                    conceptBranchService();
                            if (frozen == null || service == null) {
                                return labels;
                            }
                            try {
                                for (com.aresstack.askai.research.outline.generate.ConceptOutlineNode node
                                        : com.aresstack.askai.research.host.OutlineGeneration.conceptNodes(frozen,
                                        service.store())) {
                                    labels.put(node.getId(), node.getLabel());
                                }
                            } catch (Exception unreadable) {
                                technicalLog("mission weights: concept nodes unreadable: " + unreadable);
                            }
                            return labels;
                        }
                    },
                    resources.outlineRun(), outlineGenerationExecutor);
            final com.aresstack.askai.research.host.OutlineClusteringRun clustering = resources.outlineRun();
            clustering.addListener(new Runnable() {
                public void run() {
                    uiExecutor.execute(new Runnable() {
                        public void run() {
                            showOutlineProgress(clustering.status());
                        }
                    });
                }
            });
            outlineGeneration.setEnrichment(new com.aresstack.askai.research.host.OutlineGeneration.Enrichment() {
                public String refusal() {
                    // Issue #152: a mis-declared label/brief role must refuse the start, not fail in the
                    // background after "started" was reported.
                    try {
                        outlineChapterService();
                        return null;
                    } catch (RuntimeException broken) {
                        return "the chapter label/brief roles are not configured: " + broken.getMessage();
                    }
                }

                public com.aresstack.askai.research.outline.Outline enrich(
                        com.aresstack.askai.research.outline.Outline generated,
                        java.util.function.BooleanSupplier cancelled) {
                    if (outlineChapterService() == null) {
                        return generated;
                    }
                    com.aresstack.askai.research.outline.brief.OutlineEnricher.Result result =
                            new com.aresstack.askai.research.outline.brief.OutlineEnricher(outlineBriefWorker,
                                    outlinePassages, hostStateStore == null
                                    ? com.aresstack.askai.research.outline.brief.OutlineEnricher
                                            .DEFAULT_FALLBACK_TITLE_TERMS
                                    : com.aresstack.askai.research.host.ResearchRuntimeSettings.loadPositiveInt(
                                            hostStateStore, com.aresstack.askai.research.host
                                                    .OutlineGenerationSettings.KEY_FALLBACK_TITLE_TERMS,
                                            com.aresstack.askai.research.outline.brief.OutlineEnricher
                                                    .DEFAULT_FALLBACK_TITLE_TERMS)).enrich(generated, briefContext(), cancelled);
                    if (!result.getBriefFailures().isEmpty()) {
                        System.err.println("[outline-brief] brief not generated for "
                                + result.getBriefFailures().size() + " chapter(s)");
                    }
                    return result.getOutline();
                }
            });
        }
        return outlineGeneration;
    }

    /**
     * Plan PR 24: the single-chapter operations (Regenerate chapter, Add suggested chapter) on the slots
     * {@code phase.outline.labels} and {@code phase.outline.briefs} with thinking off; passages and their stored
     * vectors come from the knowledge corpus, nothing is embedded again. {@code null} without a model port,
     * knowledge or outline store.
     */
    private com.aresstack.askai.research.outline.brief.OutlineChapterService outlineChapterService;
    private com.aresstack.askai.research.outline.brief.OutlineBriefWorker outlineBriefWorker;
    private com.aresstack.askai.research.outline.brief.OutlinePassages outlinePassages;

    /** What every label and brief call knows: the approved title, mission, language and recorded blacklist. */
    private com.aresstack.askai.research.outline.brief.BriefContext briefContext() {
        com.aresstack.askai.research.book.FrozenConcept frozen;
        try {
            frozen = frozenConcept();
        } catch (Exception corrupt) {
            throw new IllegalStateException(corrupt.getMessage(), corrupt);
        }
        if (frozen == null) {
            throw new IllegalStateException("There is no approved concept yet.");
        }
        return new com.aresstack.askai.research.outline.brief.BriefContext(bookTitle(frozen), frozen.getMission(),
                frozen.getLanguage(), frozen.getPin().getBlacklist());
    }

    /** One corpus read per outline operation (plan PR 24): passage texts, sources and stored vectors. */
    private static final class CorpusOutlinePassages
            implements com.aresstack.askai.research.outline.brief.OutlinePassages {
        private final com.aresstack.askai.research.knowledge.processing.live.ActiveKnowledgeCorpusReader corpus;
        private final com.aresstack.askai.research.knowledge.processing.live.ActiveKnowledgeCorpusReader.Corpus read;
        private final java.util.Map<String, String> texts = new java.util.HashMap<String, String>();

        CorpusOutlinePassages(
                com.aresstack.askai.research.knowledge.processing.live.ActiveKnowledgeCorpusReader corpus) {
            this(corpus, null);
        }

        private CorpusOutlinePassages(
                com.aresstack.askai.research.knowledge.processing.live.ActiveKnowledgeCorpusReader corpus,
                com.aresstack.askai.research.knowledge.processing.live.ActiveKnowledgeCorpusReader.Corpus read) {
            this.corpus = corpus;
            this.read = read;
            if (read != null) {
                for (com.aresstack.askai.research.domain.Passage passage : read.getPassages()) {
                    texts.put(passage.getPassageId(), passage.getText());
                }
            }
        }

        public com.aresstack.askai.research.outline.brief.OutlinePassages snapshot() {
            return new CorpusOutlinePassages(corpus, corpus.read(com.aresstack.askai.research.knowledge.processing
                    .live.ActiveKnowledgeCorpusReader.SourceFilter.ALL));
        }

        private com.aresstack.askai.research.knowledge.processing.live.ActiveKnowledgeCorpusReader.Corpus corpus() {
            if (read == null) {
                throw new IllegalStateException("read passages through snapshot()");
            }
            return read;
        }

        public java.util.Map<String, float[]> vectors(java.util.List<String> passageIds) {
            java.util.Map<String, float[]> found = new java.util.HashMap<String, float[]>();
            for (String id : passageIds) {
                com.aresstack.askai.research.knowledge.EmbeddingPort.EmbeddingVector vector =
                        corpus().getVectors().get(id);
                if (vector != null) {
                    found.put(id, vector.getValues());
                }
            }
            return found;
        }

        public String text(String passageId) {
            corpus();
            String text = texts.get(passageId);
            return text == null ? "" : text;
        }

        public String sourceId(String passageId) {
            String source = corpus().sourceIdOf(passageId);
            return source == null ? "" : source;
        }
    }

    public synchronized com.aresstack.askai.research.outline.brief.OutlineChapterService outlineChapterService() {
        final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        com.aresstack.askai.agent.model.port.ModelPort port = hostContext == null ? null
                : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class);
        if (resources == null || resources.isClosed() || resources.corpusReader() == null || port == null
                || outlineWorkspace() == null) {
            return null;
        }
        if (outlineChapterService == null) {
            java.time.Duration timeout = java.time.Duration.ofMinutes(3);
            com.aresstack.askai.research.outline.brief.OutlineBriefWorker worker =
                    new com.aresstack.askai.research.outline.brief.OutlineBriefWorker(
                            com.aresstack.askai.research.runtime.team.PortMainModelChat.forRole(port,
                                    com.aresstack.askai.research.outline.brief.OutlineBriefWorker.LABELS_ROLE,
                                    timeout),
                            com.aresstack.askai.research.runtime.team.PortMainModelChat.forRole(port,
                                    com.aresstack.askai.research.outline.brief.OutlineBriefWorker.BRIEFS_ROLE,
                                    timeout),
                            new com.aresstack.askai.research.outline.brief.OutlineBriefWorker.Telemetry() {
                                public void call(com.aresstack.askai.research.outline.brief.BriefCallTelemetry c) {
                                    System.err.println("[outline-brief] " + c);
                                }
                            });
            outlineBriefWorker = worker;
            com.aresstack.askai.research.outline.brief.OutlinePassages passages =
                    new CorpusOutlinePassages(resources.corpusReader());
            outlinePassages = passages;
            outlineChapterService = new com.aresstack.askai.research.outline.brief.OutlineChapterService(
                    outlineWorkspace(), outlineWorkspace().jobs(),
                    new com.aresstack.askai.research.outline.brief.ChapterRegenerator(worker, passages),
                    this::briefContext, null);
        }
        return outlineChapterService;
    }

    /** The session's outline workspace (plan PR 21), or {@code null} in fake mode. */
    public com.aresstack.askai.research.outline.OutlineWorkspace outlineWorkspace() {
        return productiveResources == null || productiveResources.isClosed()
                ? null : productiveResources.outlineWorkspace();
    }

    /**
     * The outline approved at {@code APPROVE_OUTLINE} (D4), verified against the book manifest.
     * @return {@code null} before the first committed outline approval or in fake mode
     */
    public com.aresstack.askai.research.book.ApprovedOutline approvedOutline()
            throws com.aresstack.askai.research.transition.CorruptProjectFileException {
        com.aresstack.askai.research.book.BookManifest manifest = bookManifest;
        com.aresstack.askai.research.outline.OutlineWorkspace outline = outlineWorkspace();
        if (manifest == null || outline == null) {
            return null;
        }
        return com.aresstack.askai.research.book.ApprovedOutline.read(manifest, outline.store(),
                productiveResources.transitions()::isCommitted);
    }

    /**
     * The one outline write guard (D4): {@code null} while outline content may change ({@code outline/running},
     * whichever edge led there), otherwise the Outline view's message of the D4 table. Fake mode has no guard.
     */
    public String outlineWriteRefusal() {
        if (productiveResources == null) {
            return null;
        }
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento = productiveResources.currentState();
        String phase = memento.getPhaseId();
        String stateId = memento.getStateId();
        if (com.aresstack.askai.research.mcp.ResearchToolPolicy.writable(phase, stateId,
                com.aresstack.askai.research.state.oo.ResearchStateIds.OUTLINE)) {
            return null;
        }
        if (com.aresstack.askai.research.state.oo.ResearchStateIds.OUTLINE.equals(phase)) {
            if (com.aresstack.askai.research.state.oo.ResearchStateIds.WAITING_APPROVAL.equals(stateId)) {
                return "Waiting for your review. Approve or Request changes.";
            }
            if (com.aresstack.askai.research.state.oo.ResearchStateIds.WAITING.equals(stateId)) {
                return "Starting Outline...";
            }
            return "Outline is " + stateId + ". Resume it to change the outline.";
        }
        if (com.aresstack.askai.research.state.oo.ResearchStateIds.DRAFT.equals(phase)) {
            int revision = 0;
            try {
                com.aresstack.askai.research.book.ApprovedOutline approved = approvedOutline();
                revision = approved == null ? 0 : approved.getRevision();
            } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
                return corrupt.getMessage();
            }
            return revision > 0 ? "Frozen at revision " + revision + ". Reopen Outline to change it."
                    : "The outline is frozen. Reopen Outline to change it.";
        }
        return "Not started yet. The outline opens when the workflow reaches Outline.";
    }

    // ------------------------------------------------------------------ plan PR 29: writing job

    static final String EFFECT_WRITE_SECTIONS = "write_sections";
    /** The writer's call timeout; a section call above it fails one attempt. */
    static final long WRITER_CALL_TIMEOUT_SECONDS = 900L;

    private volatile com.aresstack.askai.research.drafting.WritingJobRunner writingRunner;
    private volatile com.aresstack.askai.research.drafting.ProductiveSectionContexts writingContexts;
    private volatile String lastWritingOutcome = "";
    static final String NO_WRITER = "No writer model or knowledge index is available, so nothing was written.";
    /** The section writer (the PR-28 writer, or one a host or test sets); {@code null} without one. */
    private volatile com.aresstack.askai.research.drafting.SectionWriter sectionWriter;

    /** Replace the section writer (a scripted writer in tests, another backend in a host). */
    public void setSectionWriter(com.aresstack.askai.research.drafting.SectionWriter writer) {
        this.sectionWriter = writer;
    }
    /** Plan PR 38 in the writer path: the acronym findings per accepted source, refreshed before each run. */
    private volatile com.aresstack.askai.research.knowledge.processing.acronym.SourceAcronymService writingAcronyms;

    /** Refresh the acronym findings of the accepted sources (unchanged checksums are kept by the service). */
    private void refreshWritingAcronyms(com.aresstack.askai.research.host.ProductiveResearchSessionResources resources) {
        com.aresstack.askai.research.knowledge.processing.acronym.SourceAcronymService acronyms = writingAcronyms;
        if (acronyms == null || resources.getRepository() == null) {
            return;
        }
        java.util.List<com.aresstack.askai.research.knowledge.processing.acronym.SourceText> texts =
                new java.util.ArrayList<com.aresstack.askai.research.knowledge.processing.acronym.SourceText>();
        for (com.aresstack.askai.research.book.SourcesPin.Entry entry
                : com.aresstack.askai.research.book.SourcesFreezeHook.approvedSet(resources.getRepository())) {
            StringBuilder text = new StringBuilder();
            for (com.aresstack.askai.research.domain.Passage passage : resources.passagesForSource(entry.getSourceId())) {
                text.append(passage.getText()).append("\n\n");
            }
            if (text.length() > 0) {
                texts.add(new com.aresstack.askai.research.knowledge.processing.acronym.SourceText(
                        entry.getSourceId(), entry.getChecksum(), text.toString()));
            }
        }
        try {
            acronyms.refresh(texts);
        } catch (RuntimeException failed) {
            technicalLog("write_sections -> acronym refresh failed: " + failed.getMessage());
        }
    }

    /**
     * Plan PR 29: the writing job of the Document phase. {@code START_DRAFTING} runs {@code write_sections} as its
     * after-apply effect; the job registers as a Document job, never dispatches a phase command, and a section
     * left WORKING by a killed app goes back to pending on open. {@code finish-document} is refused while sections
     * have neither text nor "Skip".
     */
    private void wireWritingJob(
            final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources,
            final com.aresstack.askai.research.transition.TransitionEngine engine) {
        final com.aresstack.askai.research.manuscript.ManuscriptWorkspace manuscript = resources.manuscriptWorkspace();
        if (manuscript == null || resources.getProjectContext() == null) {
            return;
        }
        sectionWriter = productiveSectionWriter(resources, manuscript);
        com.aresstack.askai.research.drafting.SectionWriter writer =
                new com.aresstack.askai.research.drafting.SectionWriter() {
                    public com.aresstack.askai.research.manuscript.SectionRevision.Builder write(
                            com.aresstack.askai.research.drafting.SectionWriteRequest request,
                            Cancellation cancellation) throws Exception {
                        com.aresstack.askai.research.drafting.SectionWriter current = sectionWriter;
                        if (current == null) {
                            throw new IllegalStateException(NO_WRITER);
                        }
                        return current.write(request, cancellation);
                    }
                };
        final java.util.concurrent.atomic.AtomicReference<com.aresstack.askai.research.drafting.WritingJobRunner>
                runnerRef = new java.util.concurrent.atomic.AtomicReference<
                com.aresstack.askai.research.drafting.WritingJobRunner>();
        com.aresstack.askai.research.drafting.SectionWritingJob job =
                new com.aresstack.askai.research.drafting.SectionWritingJob(
                        new com.aresstack.askai.research.store.ProjectTaskBoard(resources.getProjectContext()),
                        manuscript, writer, new com.aresstack.askai.research.drafting.SectionWritingJob.Progress() {
                            public void progress(String text) {
                                com.aresstack.askai.research.drafting.WritingJobRunner runner = runnerRef.get();
                                if (runner != null) {
                                    runner.progress(text);
                                }
                            }
                        }, null);
        try {
            int returned = job.resume();
            if (returned > 0) {
                technicalLog("write_sections -> resume returned " + returned + " interrupted section(s) to pending");
            }
        } catch (RuntimeException unreadable) {
            technicalLog("write_sections -> resume failed: " + unreadable.getMessage());
        }
        com.aresstack.askai.research.drafting.WritingJobRunner runner =
                new com.aresstack.askai.research.drafting.WritingJobRunner(job, resources.phaseJobs(),
                        new com.aresstack.askai.research.drafting.WritingJobRunner.Context() {
                            public com.aresstack.askai.research.outline.Outline approvedOutline() {
                                return approvedOutlineOrNull();
                            }

                            public String phaseId() {
                                return resources.currentState().getPhaseId();
                            }

                            public void beforeRun() {
                                com.aresstack.askai.research.drafting.ProductiveSectionContexts contexts =
                                        writingContexts;
                                if (contexts != null) {
                                    contexts.refresh();
                                }
                                refreshWritingAcronyms(resources);
                            }
                        },
                        new com.aresstack.askai.research.drafting.WritingJobRunner.Listener() {
                            public void progress(final String text) {
                                technicalLog("write_sections -> " + text);
                                uiExecutor.execute(new Runnable() {
                                    public void run() {
                                        writingProgress.note(text);
                                        writingProgress.refresh(WRITING_PROGRESS_TEXT);
                                        fireStateChanged();
                                    }
                                });
                            }

                            public void finished(
                                    final com.aresstack.askai.research.drafting.WritingOutcome outcome) {
                                lastWritingOutcome = outcome.text();
                                // sources a gap search accepted during the model calls were not in the packs
                                markSectionsStaleAfterGapResearch();
                                final String gapLine = researchWriterGaps(outcome);
                                uiExecutor.execute(new Runnable() {
                                    public void run() {
                                        writingProgress.finish(firstLine(outcome.text()));
                                        if (sink != null) {
                                            String id = "writing-outcome-" + System.currentTimeMillis();
                                            sink.appendInfoMessage(id, outcome.text()
                                                    + (gapLine.isEmpty() ? "" : "\n" + gapLine));
                                            journal.attribute(id,
                                                    com.aresstack.askai.research.state.oo.ResearchStateIds.DRAFT);
                                            persistJournalNow();
                                        }
                                        fireStateChanged();
                                    }
                                });
                            }
                        });
        runnerRef.set(runner);
        writingRunner = runner;
        engine.addHook(new com.aresstack.askai.research.transition.PhaseTransitionHook() {
            public String check(com.aresstack.askai.research.transition.PhaseTransition transition) {
                if (transition.getCommand() != ResearchCommandType.REQUEST_DRAFT_REVIEW) {
                    return null;
                }
                com.aresstack.askai.research.outline.Outline outline = approvedOutlineOrNull();
                return outline == null ? null : com.aresstack.askai.research.drafting.FinishDocumentCheck.refusal(
                        writingRunner.job().openSections(outline));
            }

            public java.util.List<String> effects(
                    com.aresstack.askai.research.transition.PhaseTransition transition) {
                return transition.getCommand() == ResearchCommandType.START_DRAFTING
                        ? java.util.Collections.singletonList(EFFECT_WRITE_SECTIONS)
                        : java.util.Collections.<String>emptyList();
            }
        });
        engine.registerEffect(EFFECT_WRITE_SECTIONS, new com.aresstack.askai.research.transition.TransitionEffect() {
            public void run(com.aresstack.askai.research.transition.PhaseTransition transition) {
                // idempotent: the job only writes sections without text
                final String refusal = writeRemainingSections();
                if (!WRITING_BOOK_RUN_RUNNING.equals(refusal)) {
                    return;
                }
                // the approval of the outline stands, the writing it would have started does not run beside a book
                // run: the user reads why, and how the writing starts afterwards
                technicalLog("writing -> not started: a book run is running");
                uiExecutor.execute(new Runnable() {
                    public void run() {
                        if (disposed) {
                            return;
                        }
                        if (sink != null) {
                            String id = "writing-refused-" + System.currentTimeMillis();
                            sink.appendInfoMessage(id, refusal);
                            journal.attribute(id, com.aresstack.askai.research.state.oo.ResearchStateIds.DRAFT);
                            persistJournalNow();
                        }
                        fireStateChanged();
                    }
                });
            }
        });
    }

    /** The PR-28 writer on the {@code phase.draft.writer} slot fed by PR-27 evidence packs, or a refusing stub. */
    private com.aresstack.askai.research.drafting.SectionWriter productiveSectionWriter(
            com.aresstack.askai.research.host.ProductiveResearchSessionResources resources,
            com.aresstack.askai.research.manuscript.ManuscriptWorkspace manuscript) {
        com.aresstack.askai.agent.model.port.ModelPort port = hostContext == null ? null
                : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class);
        if (port == null || resources.outlineEmbeddings() == null || resources.writerIndex() == null
                || resources.corpusReader() == null || resources.getRepository() == null) {
            return null;
        }
        com.aresstack.askai.research.drafting.ProductiveSectionContexts contexts =
                new com.aresstack.askai.research.drafting.ProductiveSectionContexts(resources.writerProjectId(),
                        resources.writerEmbeddingFingerprint(), resources.corpusReader(),
                        com.aresstack.askai.research.drafting.ProductiveSectionContexts.of(resources.getRepository()),
                        manuscript.store(), new java.util.function.Supplier<String>() {
                            public String get() {
                                try {
                                    com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
                                    return frozen == null ? "" : frozen.getLanguage();
                                } catch (Exception unreadable) {
                                    return "";
                                }
                            }
                        },
                        new java.util.function.Supplier<
                                com.aresstack.askai.research.runtime.rerank.SourcePreferenceRanking>() {
                            public com.aresstack.askai.research.runtime.rerank.SourcePreferenceRanking get() {
                                com.aresstack.askai.research.plan.SourcePreference preference = sourcePreference();
                                return new com.aresstack.askai.research.runtime.rerank.SourcePreferenceRanking(
                                        preference.getPreferredHosts(), preference.getDemotedMarkers(),
                                        preference.getRankShift());
                            }
                        });
        writingContexts = contexts;
        final com.aresstack.askai.research.knowledge.processing.acronym.SourceAcronymService acronyms =
                new com.aresstack.askai.research.knowledge.processing.acronym.SourceAcronymService(
                        com.aresstack.askai.research.knowledge.processing.acronym.SentenceSegmenter.splitter(),
                        new com.aresstack.askai.research.knowledge.processing.acronym.FileSourceAcronymStore(
                                new java.io.File(resources.getProjectContext().getProjectDirectory(), "acronyms")
                                        .toPath()));
        writingAcronyms = acronyms;
        com.aresstack.askai.research.writer.SectionContextBuilder packs =
                new com.aresstack.askai.research.writer.SectionContextBuilder(resources.outlineEmbeddings(),
                        resources.writerIndex(), contexts,
                        new com.aresstack.askai.research.writer.AcronymGlossarySource() {
                            public java.util.List<String> lines(java.util.List<String> passageTexts,
                                                                java.util.Collection<String> admitted,
                                                                int tokenBudget) {
                                return acronyms.glossaryLines(passageTexts, admitted, tokenBudget);
                            }
                        });
        return new com.aresstack.askai.research.drafting.RuntimeSectionWriter(
                com.aresstack.askai.research.runtime.writer.SectionWriter.onPort(port,
                        java.time.Duration.ofSeconds(WRITER_CALL_TIMEOUT_SECONDS),
                        new java.util.function.Consumer<String>() {
                            public void accept(String line) {
                                technicalLog(line);
                            }
                        }).withSentenceVectors(sentenceVectors(resources)),
                new com.aresstack.askai.research.drafting.EvidenceAssignments(packs, contexts,
                        () -> com.aresstack.askai.research.host.ResearchRuntimeSettings
                                .loadWriterTargets(hostStateStore),
                        () -> writerModelOf(port)));
    }

    /** The model the writer slot resolves to (empty when the port does not tell), for the citation format. */
    private static String writerModelOf(com.aresstack.askai.agent.model.port.ModelPort port) {
        try {
            return port.resources()
                    .bindingOf(com.aresstack.askai.research.runtime.inference.ResearchModelSlots.PHASE_DRAFT_WRITER)
                    .map(com.aresstack.askai.agent.model.port.resource.SlotBinding::getModelLabel).orElse("");
        } catch (RuntimeException unavailable) {
            return "";
        }
    }

    /**
     * The sentence-embedding slot as the writer checks use it (both sides embedded as documents, so they are
     * comparable); null without any embedding port.
     */
    private static com.aresstack.askai.research.runtime.writer.SentenceVectors sentenceVectors(
            com.aresstack.askai.research.host.ProductiveResearchSessionResources resources) {
        return com.aresstack.askai.research.drafting.WriterSentenceVectors.of(
                resources == null ? null : resources.sentenceEmbeddings());
    }

    private String startWriting(com.aresstack.askai.research.drafting.WritingJobRunner.Kind kind, String id,
                                String comment) {
        com.aresstack.askai.research.drafting.WritingJobRunner runner = writingRunner;
        if (runner == null) {
            return "The writing job is not available in this session.";
        }
        if (bookRunJob.isRunning()) {
            // one writer at a time: the book run writes a book of its own from the same sources and models
            return WRITING_BOOK_RUN_RUNNING;
        }
        String refusal = manuscriptWriteRefusal();
        if (refusal != null) {
            return refusal;
        }
        if (sectionWriter == null) {
            return NO_WRITER;
        }
        return runner.start(kind, id, comment);
    }

    /** {@code write_sections} and "Write remaining sections"; @return {@code null} or why it did not start. */
    public String writeRemainingSections() {
        return startWriting(com.aresstack.askai.research.drafting.WritingJobRunner.Kind.REMAINING, null, null);
    }

    /** "Rewrite stale sections". */
    public String rewriteStaleSections() {
        return startWriting(com.aresstack.askai.research.drafting.WritingJobRunner.Kind.STALE, null, "");
    }

    /** "Rewrite section" with an optional comment (also the Document assistant's {@code section_rewrite}). */
    public String rewriteSection(String sectionId, String comment) {
        return startWriting(com.aresstack.askai.research.drafting.WritingJobRunner.Kind.SECTION, sectionId,
                comment == null ? "" : comment);
    }

    /** Plan PR 29: the Document assistant's {@code section_rewrite}; the section by id or title. */
    String sectionRewriteCommand(String section, String comment) {
        if (writingRunner == null) {
            return null;
        }
        com.aresstack.askai.research.outline.Outline outline = approvedOutlineOrNull();
        String ref = section == null ? "" : section.trim();
        if (outline == null || ref.isEmpty()) {
            return "Tool failed: Missing argument: section";
        }
        String id = null;
        for (com.aresstack.askai.research.outline.OutlineChapter chapter : outline.getChapters()) {
            for (com.aresstack.askai.research.outline.OutlineSection candidate : chapter.getSections()) {
                if (candidate.getId().equals(ref) || candidate.getTitle().equalsIgnoreCase(ref)) {
                    id = candidate.getId();
                }
            }
        }
        if (id == null) {
            return "Tool failed: no section \"" + ref + "\" in the approved outline.";
        }
        String refusal = rewriteSection(id, comment);
        return refusal == null ? "STARTED rewrite of section " + id + "; the new revision appears in the Document tab."
                : "Not allowed: " + refusal;
    }

    /** "Rewrite chapter": every section of one chapter with one comment. */
    public String rewriteChapter(String chapterId, String comment) {
        return startWriting(com.aresstack.askai.research.drafting.WritingJobRunner.Kind.CHAPTER, chapterId,
                comment == null ? "" : comment);
    }

    /** The latest "Request changes" comment of the Document phase (shown on the Document tab); "" when none. */
    public String documentChangeRequest() {
        if (productiveResources == null || productiveResources.isClosed()) {
            return "";
        }
        try {
            return productiveResources.transitions().latestChangeRequest(
                    com.aresstack.askai.research.state.oo.ResearchStateIds.DRAFT);
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return "";
        }
    }

    /** "Stop writing": the section in flight stays pending. */
    public void stopWriting() {
        com.aresstack.askai.research.drafting.WritingJobRunner runner = writingRunner;
        if (runner != null) {
            runner.stop();
        }
    }

    public boolean writingRunning() {
        com.aresstack.askai.research.drafting.WritingJobRunner runner = writingRunner;
        return runner != null && runner.isRunning();
    }

    /** The Document block of the PR-16 seam: job status and current section, or the last outcome. */
    public String writingStatus() {
        com.aresstack.askai.research.drafting.WritingJobRunner runner = writingRunner;
        if (runner == null) {
            return "";
        }
        return runner.isRunning() ? runner.status() : lastWritingOutcome;
    }

    // ------------------------------------------------------------------ book run (Phase 4, beside the writing job)
    /**
     * The book run from the basket to the book ({@link com.aresstack.askai.research.bookrun.BookRun}, led by the
     * mission), beside the writing job of the Document phase and independent of it. Nothing in the session starts
     * it: only {@link #startBookRun()}, which the user's slash command calls. The two never write at the same time:
     * the run is refused while the job writes, and the job is refused while the run runs
     * ({@link #WRITING_BOOK_RUN_RUNNING}).
     */
    private final com.aresstack.askai.research.bookrun.BookRunJob bookRunJob =
            new com.aresstack.askai.research.bookrun.BookRunJob(null, new java.util.function.Consumer<String>() {
                public void accept(String line) {
                    technicalLog("book-run -> " + line);
                }
            });
    /** The models of the book run a host or test sets; {@code null} takes the host's model port. */
    private volatile com.aresstack.askai.research.bookrun.BookRunJob.Models bookRunModels;

    /** Replace the models of the book run (scripted models in tests, another backend in a host). */
    public void setBookRunModels(com.aresstack.askai.research.bookrun.BookRunJob.Models models) {
        this.bookRunModels = models;
    }

    static final String BOOK_RUN_NO_WORKSPACE = "Der Buchlauf steht in dieser Sitzung nicht zur Verfügung: Es ist "
            + "kein Arbeitsbereich geöffnet.";
    static final String BOOK_RUN_WRITING_RUNNING = "Der Schreibauftrag der Dokumentphase läuft noch. Warte, bis er "
            + "fertig ist, oder stoppe ihn; danach kann der Buchlauf starten.";
    /**
     * Why the writing job of the Document phase does not start while a book run runs: said by every start of the
     * job, and posted into the chat when the approval of the outline would have started it.
     */
    static final String WRITING_BOOK_RUN_RUNNING = "Der Buchlauf läuft noch. Der Schreibauftrag der Dokumentphase "
            + "startet nicht, solange er läuft: Warte, bis der Buchlauf fertig ist, oder beende ihn mit "
            + "/stop-book-run; danach schreibt die Schaltfläche „"
            + com.aresstack.askai.research.drafting.WritingOutcome.ACTION_WRITE_REMAINING
            + "“ auf dem Reiter „Document“ die Abschnitte.";
    static final String BOOK_RUN_SOURCES_NOT_APPROVED = "Die Quellen sind noch nicht freigegeben. Der Buchlauf "
            + "schreibt aus den gesammelten Quellen: Schließe zuerst die Quellenphase ab (/finish-sources) und gib "
            + "die Quellen frei (/approve).";
    /**
     * Said in the chat when the user has approved the sources: from here the book run can be started, and nothing
     * starts it but the typed command.
     */
    static final String BOOK_RUN_OFFER = "Die Quellen sind freigegeben. /start-book-run schreibt jetzt das Buch aus "
            + "dem Auftrag und den freigegebenen Quellen und legt es im Arbeitsbereich unter book-run ab; "
            + "/stop-book-run beendet den Lauf. Von selbst startet er nicht.";
    static final String BOOK_RUN_STARTED = "Buchlauf gestartet. Fortschritt und Ergebnis erscheinen im Chat; "
            + "/stop-book-run beendet ihn.";
    /** Why a run in flight ends when the workflow goes back to Concept or Sources; part of its outcome in the chat. */
    static final String BOOK_RUN_SOURCES_REOPENED = "Konzept oder Quellen wurden wieder geöffnet, die Freigabe der "
            + "Quellen gilt nicht mehr.";

    /**
     * Starts the book run on this session's workspace, on its own background thread. Refused while a book run or
     * the writing job runs, before the sources are approved, and without a model. The workspace is read on the
     * thread of the run, not here (this is the UI thread for a typed command): a workspace that cannot feed a run
     * (no mission, no sources, no passages) ends the run at once with its German reason in the chat.
     * <p>
     * The check of the approval holds for the whole run: when the workflow goes back to Concept or Sources the run
     * in flight is stopped ({@link #EFFECT_HYGIENE}) and writes no book.
     *
     * @return {@code null} when the run started, else the German reason why it did not
     */
    public String startBookRun() {
        return startBookRun(false);
    }

    /**
     * Starts the book run as {@link #startBookRun()} does.
     *
     * @param fresh whether the run drafts outline and questions anew although mission and fence are unchanged since
     *              the last finished run ({@code /start-book-run neu}); else it takes that run's
     * @return {@code null} when the run started, else the German reason why it did not
     */
    public String startBookRun(boolean fresh) {
        final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        if (disposed || resources == null || resources.isClosed() || resources.getProjectContext() == null) {
            return BOOK_RUN_NO_WORKSPACE;
        }
        String running = bookRunJob.runningRefusal();
        if (running != null) {
            return running;
        }
        if (writingRunning()) {
            return BOOK_RUN_WRITING_RUNNING;
        }
        if (!sourcesApprovedForBookRun(resources)) {
            return BOOK_RUN_SOURCES_NOT_APPROVED;
        }
        com.aresstack.askai.research.bookrun.BookRunJob.Models models = bookRunModels;
        if (models == null) {
            models = com.aresstack.askai.research.bookrun.BookRunJob.Models.onPort(hostContext == null ? null
                    : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class),
                    resources.outlineEmbeddings());
        }
        String refused = bookRunJob.start(resources.getProjectContext(), sessionLanguage.currentLanguage().getCode(), models,
                new com.aresstack.askai.research.bookrun.BookRunJob.Listener() {
                    public void progress(final String line) {
                        technicalLog("book-run -> " + line);
                        uiExecutor.execute(new Runnable() {
                            public void run() {
                                if (disposed) {
                                    return;
                                }
                                bookRunProgress.note(line);
                                bookRunProgress.refresh(BOOK_RUN_PROGRESS_TEXT);
                                fireStateChanged();
                            }
                        });
                    }

                    public void finished(final com.aresstack.askai.research.bookrun.BookRunJob.Outcome outcome) {
                        technicalLog("book-run -> " + firstLine(outcome.getText()));
                        uiExecutor.execute(new Runnable() {
                            public void run() {
                                if (disposed) {
                                    return;
                                }
                                bookRunProgress.finish(firstLine(outcome.getText()));
                                if (sink != null) {
                                    sink.appendInfoMessage(publish("book-run-outcome-" + System.currentTimeMillis()),
                                            outcome.getText());
                                    persistJournalNow();
                                }
                                fireStateChanged();
                            }
                        });
                    }
                }, fresh);
        if (refused == null) {
            String phase = resources.currentState().getPhaseId();
            reportPhaseModels(PhaseModels.BOOK_RUN_ID, EFFECT_PHASE_MODELS + ":" + PhaseModels.BOOK_RUN_ID + ":"
                    + System.currentTimeMillis(), phase);
        }
        return refused;
    }

    /**
     * The precondition "the sources are collected", read as the writing path reads its own: from the live phase,
     * the one authority. The workflow is past Sources (in Outline or Document) only through the user's approval at
     * the Sources gate; in Concept and Sources, a reopened one included, and while that approval is pending the
     * sources are not approved and no book is written.
     */
    private static boolean sourcesApprovedForBookRun(
            com.aresstack.askai.research.host.ProductiveResearchSessionResources resources) {
        return sourcesApprovedIn(resources.currentState().getPhaseId());
    }

    /** Whether a phase lies behind the user's approval of the sources: Outline and Document do. */
    private static boolean sourcesApprovedIn(String phaseId) {
        String phase = com.aresstack.askai.research.state.oo.ResearchStateIds.canonicalPhaseId(phaseId);
        return com.aresstack.askai.research.state.oo.ResearchStateIds.OUTLINE.equals(phase)
                || com.aresstack.askai.research.state.oo.ResearchStateIds.DRAFT.equals(phase);
    }

    /** Stops the book run in flight; @return whether one was running. */
    public boolean stopBookRun() {
        return bookRunJob.stop();
    }

    public boolean bookRunRunning() {
        return bookRunJob.isRunning();
    }

    /** Where the book run stands, or how the last one ended (the text posted into the chat); "" before any. */
    public String bookRunStatus() {
        return bookRunJob.status();
    }

    // ------------------------------------------------------------------ follow-up research of the book run
    /**
     * The follow-up research of the book run ({@code /research-book-gaps}): the questions the last run left without
     * direct evidence or answered from one source ({@link com.aresstack.askai.research.bookrun.OpenQuestions}) become
     * searches of the search plan ({@link com.aresstack.askai.research.bookrun.FollowUpSearches}). The Sources phase
     * is opened again for them (as {@code /reopen-sources} does), so what they find goes through the user's approval
     * of the sources like every other source before the next book run takes it: nothing here approves, and nothing
     * starts by itself. The plan runs only these searches ({@code SearchPlanQueue.runOnly}): no research cycle of the
     * concept follows. The record {@code book-run/nachrecherche.json} keeps which searches belong to it, so their
     * summary is given once all of them ended, also after a restart.
     */
    static final String BOOK_GAPS_STARTED = "Nachrecherche gestartet. Die geplanten Suchen und ihr Ergebnis "
            + "erscheinen im Chat; /stop-search-plan hält sie an.";
    static final String BOOK_GAPS_BOOK_RUN_RUNNING = "Der Buchlauf läuft noch. Die Nachrecherche öffnet die "
            + "Quellenphase wieder und würde ihn beenden: Warte, bis er fertig ist, oder stoppe ihn mit /stop-book-run.";
    static final String BOOK_GAPS_WRITING_RUNNING = "Der Schreibauftrag der Dokumentphase läuft noch. Warte, bis er "
            + "fertig ist, oder stoppe ihn; danach geht die Nachrecherche.";
    static final String BOOK_GAPS_PLANNING = "Die Nachrecherche plant gerade ihre Suchen. Sie erscheinen gleich im "
            + "Suchplan (Reiter „Sources“).";
    static final String BOOK_GAPS_RUNNING = "Die Suchen der Nachrecherche laufen noch. /stop-search-plan hält sie an; "
            + "/research-book-gaps setzt sie danach fort.";
    static final String BOOK_GAPS_LATE_RUNNING = "Eine zurückgehaltene Suche der letzten Nachrecherche läuft gerade. "
            + "Warte ihr Ende ab (die Zeile „Nachrecherche, nachträglich: …“) oder halte den Suchplan an "
            + "(/stop-search-plan); dann plant /research-book-gaps neu.";
    static final String BOOK_GAPS_NO_PLAN = "Dieser Arbeitsbereich hat keinen Suchplan, in den die Nachrecherche ihre "
            + "Suchen legen könnte.";
    static final String BOOK_GAPS_NO_RESULT = "Es gibt in diesem Arbeitsbereich noch kein Ergebnis eines Buchlaufs "
            + "(book-run/ergebnis.json). Starte zuerst /start-book-run; die Nachrecherche sucht dann für die Fragen, die "
            + "er offen lässt.";
    static final String BOOK_GAPS_NOTHING = "Der letzte Buchlauf lässt keine Frage ohne direkten Beleg und keine aus "
            + "nur einer Quelle beantwortete Frage zurück: Es gibt nichts nachzurecherchieren.";
    static final String BOOK_GAPS_UNREADABLE = "Das Ergebnis des letzten Buchlaufs ist nicht lesbar: ";
    static final String BOOK_GAPS_CONCEPT = "Das Konzept ist gerade offen. Die Nachrecherche läuft in der "
            + "Quellenphase: Gib zuerst das Konzept frei (/submit-scope).";
    static final String BOOK_GAPS_GATE = "Die Quellen warten auf deine Freigabe. Gib sie frei (/approve) oder verlange "
            + "Änderungen (/request-changes); danach geht die Nachrecherche.";
    static final String BOOK_GAPS_NOT_RUNNING = "Die Quellenphase läuft gerade nicht, die Nachrecherche kann ihre "
            + "Suchen nicht starten.";
    static final String BOOK_GAPS_REOPEN_FAILED = "Die Quellenphase ließ sich nicht wieder öffnen: ";
    /** The reason a pending search of an older follow-up research is dropped when a newer one is planned. */
    static final String BOOK_GAPS_SUPERSEDED = "Replaced by a newer follow-up research (/research-book-gaps)";
    static final String BOOK_GAPS_GONE = "Its searches are no longer in the search plan";
    /** The reason the searches of a start leave the plan again when their record could not be written. */
    static final String BOOK_GAPS_ABANDONED = "The follow-up research could not start (/research-book-gaps)";
    /** The reason of the entries of a start that /stop-search-plan cancelled while they went into the plan. */
    static final String BOOK_GAPS_STOPPED = "Cancelled by /stop-search-plan before it ran (/research-book-gaps)";
    static final String BOOK_GAPS_CANCELLED = "Nachrecherche abgebrochen: /stop-search-plan kam, bevor ihre Suchen "
            + "liefen; es wurde nichts gesucht. /research-book-gaps beginnt neu.";
    /** The refusal of a start that {@code /stop-search-plan} cancelled while the Sources phase opened again. */
    static final String BOOK_GAPS_CANCELLED_REPLY = "Nachrecherche abgebrochen, bevor ihre Suchen liefen.";

    /** The planner's model of the follow-up research a test sets ({@link #setBookGapPlannerChat}). */
    private volatile com.aresstack.askai.research.runtime.team.MainModelChat bookGapPlannerChat;
    private volatile boolean bookGapPlannerChatSet;
    /**
     * Held from the command until the follow-up research's searches are in the plan (the planning, and the wait for a
     * reopen's effects): one start at a time, also from the composer and an MCP client at once (review of PR #297).
     */
    private final java.util.concurrent.atomic.AtomicBoolean bookGapBusy =
            new java.util.concurrent.atomic.AtomicBoolean();
    /** Moves on when {@code /stop-search-plan} cancels a start: the cancelled start's late work is dropped. */
    private final java.util.concurrent.atomic.AtomicInteger bookGapGeneration =
            new java.util.concurrent.atomic.AtomicInteger();
    /** The planner's model while it plans, so a cancel can abort its call. */
    private volatile com.aresstack.askai.research.runtime.team.MainModelChat bookGapChatInFlight;
    /** Whether the queue's current run is the follow-up research's own bounded run (no whole plan). */
    private volatile boolean bookGapBounded;
    /** Whether the follow-up research said in the chat how its current run ended or paused. */
    private volatile boolean bookGapSpoke;
    /** The record whose summary was given (time and basis): given once, also when the record cannot be written. */
    private String bookGapSummarized = "";
    /** Guards the record of the follow-up research: its summary is given once. */
    private final Object bookGapLock = new Object();
    /** Guards a start's claim and its cancel: a cancel between the claim and its generation is never lost. */
    private final Object bookGapStartLock = new Object();

    /** Replace the planner's model of the follow-up research ({@code null}: searches from key words only). */
    public void setBookGapPlannerChat(com.aresstack.askai.research.runtime.team.MainModelChat chat) {
        this.bookGapPlannerChat = chat;
        this.bookGapPlannerChatSet = true;
    }

    /** Whether the session speaks German (its playbook): the language of the replies to its commands. */
    public boolean speaksGerman() {
        return playbook.isGerman();
    }

    /** Whether the follow-up research is starting right now: planning its searches or about to start them. */
    public boolean bookGapPlanning() {
        return bookGapBusy.get();
    }

    /**
     * Starts the follow-up research of the last book run: reads the questions it left, opens the Sources phase again
     * when the workflow is past it, plans the searches on a thread of its own and puts them into the search plan,
     * which then runs only them. Pending searches of an unfinished follow-up research for the same run are continued
     * instead of planned again. Refused while a book run or the writing job runs, at the Sources gate, in the Concept
     * phase, without a search plan or without a result of a book run. {@code /stop-search-plan} cancels it until its
     * searches run ({@link #stopSearchPlan()}).
     *
     * @return {@code null} when it started, else the German reason why it did not
     */
    public String startBookGapResearch() {
        final int generation;
        synchronized (bookGapStartLock) {
            if (bookGapBusy.get()) {
                return BOOK_GAPS_PLANNING;
            }
            bookGapBusy.set(true);
            generation = bookGapGeneration.incrementAndGet();
        }
        boolean handedOver = false;
        try {
            String refusal = beginBookGapResearch(generation);
            handedOver = refusal == null;
            return refusal;
        } finally {
            if (!handedOver) {
                releaseBookGapStart(generation);
            }
        }
    }

    /** Ends a start of the follow-up research, unless a cancel ended it already and a newer one may hold it. */
    private void releaseBookGapStart(int generation) {
        synchronized (bookGapStartLock) {
            if (bookGapGeneration.get() == generation) {
                bookGapChatInFlight = null;
                bookGapBusy.set(false);
            }
        }
    }

    /**
     * Cancels a start of the follow-up research before its searches run ({@code /stop-search-plan} while it plans,
     * or the session closes): the planner's call is aborted and every later one fails at once ({@link StartChat}),
     * nothing goes into the plan.
     *
     * @param say whether the chat hears of it (not when the session closes)
     * @return whether there was one
     */
    private boolean cancelBookGapStart(boolean say) {
        com.aresstack.askai.research.runtime.team.MainModelChat chat;
        synchronized (bookGapStartLock) {
            if (!bookGapBusy.get()) {
                return false;
            }
            bookGapGeneration.incrementAndGet();
            chat = bookGapChatInFlight;
            bookGapChatInFlight = null;
            bookGapBusy.set(false);
        }
        if (chat != null) {
            try {
                chat.cancelInFlight();
            } catch (RuntimeException failed) {
                technicalLog("book gaps -> planner call not cancelled: " + failed.getMessage());
            }
        }
        if (say) {
            postBookGapInfo(BOOK_GAPS_CANCELLED);
            fireStateChanged();
        }
        return true;
    }

    /**
     * The planner's model for one start: once the start is cancelled ({@link #bookGapGeneration} moved on), every
     * call fails at once without reaching the model, so the planner's retries, its queued tasks and its next round
     * cost nothing. A cancel aborts the call in flight ({@link #cancelInFlight}).
     */
    private static final class StartChat implements com.aresstack.askai.research.runtime.team.MainModelChat {
        private final com.aresstack.askai.research.runtime.team.MainModelChat model;
        private final java.util.function.BooleanSupplier cancelled;

        StartChat(com.aresstack.askai.research.runtime.team.MainModelChat model,
                  java.util.function.BooleanSupplier cancelled) {
            this.model = model;
            this.cancelled = cancelled;
        }

        @Override
        public com.aresstack.askai.research.runtime.team.MainModelChatResult complete(
                java.util.List<com.aresstack.askai.research.runtime.team.ChatMessage> messages, double temperature,
                int maxOutputTokens) {
            return cancelled.getAsBoolean() ? cancelledResult() : model.complete(messages, temperature,
                    maxOutputTokens);
        }

        @Override
        public com.aresstack.askai.research.runtime.team.MainModelChatResult completeJson(
                java.util.List<com.aresstack.askai.research.runtime.team.ChatMessage> messages, double temperature,
                int maxOutputTokens, String schemaJson) {
            return cancelled.getAsBoolean() ? cancelledResult() : model.completeJson(messages, temperature,
                    maxOutputTokens, schemaJson);
        }

        private static com.aresstack.askai.research.runtime.team.MainModelChatResult cancelledResult() {
            return com.aresstack.askai.research.runtime.team.MainModelChatResult.failure(
                    com.aresstack.askai.research.runtime.team.MainModelChatResult.Status.PROVIDER_FAILURE,
                    "cancelled by /stop-search-plan");
        }

        @Override
        public int contextTokens() {
            return model.contextTokens();
        }

        @Override
        public String modelName() {
            return model.modelName();
        }

        @Override
        public void cancelInFlight() {
            model.cancelInFlight();
        }
    }

    private String beginBookGapResearch(final int generation) {
        final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        if (disposed || resources == null || resources.isClosed() || resources.getProjectContext() == null) {
            return BOOK_RUN_NO_WORKSPACE;
        }
        if (bookRunJob.isRunning()) {
            return BOOK_GAPS_BOOK_RUN_RUNNING;
        }
        if (writingRunning()) {
            return BOOK_GAPS_WRITING_RUNNING;
        }
        final com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (queue == null || !hasPlanRecord(queue)) {
            return BOOK_GAPS_NO_PLAN;
        }
        final java.io.File projectDir = resources.getProjectContext().getProjectDirectory();
        final com.aresstack.askai.research.bookrun.OpenQuestions.Result open;
        try {
            open = com.aresstack.askai.research.bookrun.OpenQuestions.read(projectDir);
        } catch (java.io.IOException unreadable) {
            return BOOK_GAPS_UNREADABLE + unreadable.getMessage();
        }
        if (open == null) {
            return BOOK_GAPS_NO_RESULT;
        }
        if (open.getQuestions().isEmpty()) {
            return open.getFailedChecks() > 0 ? failedChecksOnly(open.getFailedChecks()) : BOOK_GAPS_NOTHING;
        }
        com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded earlier = readBookGapRecord(projectDir);
        java.util.Map<String, com.aresstack.askai.research.plan.SearchPlanEntry> entries = planEntries(queue);
        final java.util.List<String> pending = new java.util.ArrayList<String>();
        if (earlier != null && earlier.isFinished()) {
            // a search its source limit held back runs now (the limit was raised): its end goes into that record,
            // which a new research would replace while it plans (review of PR #297)
            for (java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain
                    : bookGapChains(earlier, entries).values()) {
                for (com.aresstack.askai.research.plan.SearchPlanEntry entry : chain) {
                    if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.RUNNING) {
                        return BOOK_GAPS_LATE_RUNNING;
                    }
                }
            }
        }
        if (earlier != null && !earlier.isFinished()) {
            for (java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain
                    : bookGapChains(earlier, entries).values()) {
                for (com.aresstack.askai.research.plan.SearchPlanEntry entry : chain) {
                    if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.RUNNING
                            || (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                            && queue.isRunning())) {
                        return BOOK_GAPS_RUNNING;
                    }
                    if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING) {
                        pending.add(entry.getId()); // its own entry, or the one that took its place
                    }
                }
            }
        }
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento = resources.currentState();
        String phase = com.aresstack.askai.research.state.oo.ResearchStateIds.canonicalPhaseId(memento.getPhaseId());
        String state = memento.getStateId();
        if (com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING.equals(phase)) {
            return BOOK_GAPS_CONCEPT;
        }
        if (com.aresstack.askai.research.state.oo.ResearchStateIds.RESEARCH.equals(phase)
                && !com.aresstack.askai.research.state.oo.ResearchStateIds.RUNNING.equals(state)) {
            return com.aresstack.askai.research.state.oo.ResearchStateIds.WAITING_APPROVAL.equals(state)
                    ? BOOK_GAPS_GATE : BOOK_GAPS_NOT_RUNNING;
        }
        boolean reopened = false;
        if (sourcesApprovedIn(phase)) {
            // the user's command: the Sources phase opens again, so what the searches find goes through the approval
            String outcome = executeCommand("reopen-sources", "");
            if (outcome == null || !outcome.startsWith("handled")) {
                String why = outcome == null ? "" : outcome.replaceFirst("^rejected:?\\s*", "");
                return BOOK_GAPS_REOPEN_FAILED + why;
            }
            reopened = true;
        }
        if (!researchRunning()) {
            return BOOK_GAPS_NOT_RUNNING;
        }
        if (bookGapGeneration.get() != generation) {
            return BOOK_GAPS_CANCELLED_REPLY; // /stop-search-plan came while the Sources opened: the cancel said so
        }
        final String opening = reopened ? "Die Quellenphase ist wieder offen. " : "";
        final boolean awaitReopen = reopened;
        if (!pending.isEmpty() && earlier.getBasis().equals(open.getBasis())) {
            // the same run, searches left over (a stop, a paused engine): continue exactly these
            startBookGapThread(generation, awaitReopen, new Runnable() {
                public void run() {
                    // on the UI thread, once the reopen's effects ran (they cancel every job of the left phase)
                    if (!bookGapStillWanted(generation, opening)) {
                        return;
                    }
                    boolean whole = queue.isRunning() && !queue.isBoundedRun();
                    synchronized (bookGapStartLock) {
                        if (bookGapGeneration.get() != generation) {
                            return; // cancelled meanwhile: the cancel said so
                        }
                        postBookGapInfo(opening + "Nachrecherche setzt fort: " + count(pending.size(),
                                "Suche steht", "Suchen stehen") + " noch aus und " + (pending.size() == 1 ? "läuft"
                                : "laufen") + " jetzt" + (whole ? " im laufenden Suchplan" : "")
                                + ". /stop-search-plan hält sie an.");
                        startSearchPlanRun(pending);
                        handOverBookGapStart();
                    }
                }
            }, null);
            return null;
        }
        for (com.aresstack.askai.research.plan.SearchPlanEntry entry : entries.values()) {
            // every pending search of an earlier follow-up research: the new plan replaces them
            if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                    && entry.getId().startsWith(com.aresstack.askai.research.plan.SearchPlanQueue.BOOK_GAP_PREFIX)) {
                try {
                    if (queue.drop(entry.getId(), BOOK_GAPS_SUPERSEDED) && earlier != null && earlier.isFinished()) {
                        // a search the ended research's source limit held back: its record no longer names it as
                        // held back, also when this start is given up (review of PR #297)
                        bookGapSearchEndedLate(entry, false);
                    }
                } catch (Exception failed) {
                    technicalLog("book gaps -> pending entry " + entry.getId() + " not dropped: "
                            + failed.getMessage());
                }
            }
        }
        if (earlier != null && !earlier.isFinished()) {
            finishBookGapRecord(projectDir, earlier, BOOK_GAPS_SUPERSEDED);
        }
        final java.util.List<String> earlierSearches = searchedOrPlanned(queue);
        final String mission = currentScopeDraft().getMission();
        final String subject = com.aresstack.askai.research.bookrun.FollowUpSearches.subjectOf(open.getTitle(),
                approvedBookTitle(), mission);
        final com.aresstack.askai.research.domain.scope.TypedBlacklist blacklist =
                com.aresstack.askai.research.domain.scope.TypedBlacklist.of(currentScopeDraft());
        final java.util.List<String> terms = gapBlacklist();
        final String language = sessionLanguage.currentLanguage().getCode();
        final com.aresstack.askai.research.runtime.team.MainModelChat model = bookGapPlannerChatSet
                ? bookGapPlannerChat : bookGapPlannerOnPort();
        final java.util.function.BooleanSupplier cancelled = new java.util.function.BooleanSupplier() {
            public boolean getAsBoolean() {
                return bookGapGeneration.get() != generation;
            }
        };
        final com.aresstack.askai.research.runtime.team.MainModelChat chat = model == null ? null
                : new StartChat(model, cancelled);
        synchronized (bookGapStartLock) {
            if (bookGapGeneration.get() != generation) {
                return BOOK_GAPS_CANCELLED_REPLY; // cancelled meanwhile (an MCP client's start): the cancel said so
            }
            bookGapChatInFlight = chat;
        }
        int without = open.count(com.aresstack.askai.research.bookrun.OpenQuestions.Kind.OHNE_BELEG);
        int single = open.count(com.aresstack.askai.research.bookrun.OpenQuestions.Kind.EINE_QUELLE);
        postBookGapInfo(generation, opening + "Nachrecherche: Der letzte Buchlauf lässt "
                + count(without, "Frage", "Fragen")
                + " ohne direkten Beleg und " + count(single, "Frage", "Fragen") + " aus nur einer Quelle zurück. "
                + "Der Suchplaner schreibt jetzt die Suchen dafür"
                + (chat == null ? " aus den Stichwörtern der Fragen (kein Modell)" : " (" + chat.modelName() + ")")
                + "; sie erscheinen danach im Suchplan (Reiter „Sources“). /stop-search-plan bricht ab.");
        final com.aresstack.askai.research.bookrun.FollowUpSearches.Plan[] planned =
                new com.aresstack.askai.research.bookrun.FollowUpSearches.Plan[1];
        startBookGapThread(generation, awaitReopen, new Runnable() {
            public void run() {
                if (bookGapStillWanted(generation, "")) {
                    applyBookGapPlan(generation, open, planned[0], projectDir);
                }
            }
        }, new Runnable() {
            public void run() {
                try {
                    planned[0] = new com.aresstack.askai.research.bookrun.FollowUpSearches(chat, language,
                            new java.util.function.Consumer<String>() {
                                public void accept(String line) {
                                    technicalLog("book gaps -> " + line);
                                }
                            }, cancelled).plan(open.getQuestions(), mission, subject, earlierSearches, blacklist,
                            terms);
                } catch (RuntimeException failed) {
                    technicalLog("book gaps -> planning failed: " + failed);
                    planned[0] = null;
                }
            }
        });
        return null;
    }

    /**
     * The rest of a start on a thread of its own: the wait for a reopen's effects (the hygiene effect cancels every
     * registered job, a search plan run started before it would end at once), then the planning, then the UI step.
     * The start ends in any case, also when the planning throws.
     */
    private void startBookGapThread(final int generation, final boolean awaitReopen, final Runnable onUi,
                                    final Runnable planning) {
        Thread thread = new Thread(new Runnable() {
            public void run() {
                try {
                    if (awaitReopen) {
                        try {
                            awaitTransitionEffects(30000L);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        }
                    }
                    if (planning != null && bookGapGeneration.get() == generation) {
                        planning.run();
                    }
                } catch (Throwable failed) {
                    technicalLog("book gaps -> start failed: " + failed);
                } finally {
                    uiExecutor.execute(new Runnable() {
                        public void run() {
                            try {
                                if (bookGapGeneration.get() == generation) {
                                    onUi.run();
                                }
                            } finally {
                                releaseBookGapStart(generation);
                                fireStateChanged();
                            }
                        }
                    });
                }
            }
        }, "research-book-gaps");
        thread.setDaemon(true);
        thread.start();
    }

    /** UI thread: whether a start may still put its searches into the plan; says why not in the chat. */
    private boolean bookGapStillWanted(int generation, String opening) {
        if (bookGapGeneration.get() != generation) {
            return false; // cancelled: the cancel said so
        }
        if (disposed || productiveResources == null || productiveResources.isClosed() || searchPlanQueue == null) {
            return false;
        }
        if (!researchRunning()) {
            postBookGapInfo(opening + "Nachrecherche abgebrochen: Die Quellenphase ist nicht mehr offen; es wurde "
                    + "nichts gesucht. /research-book-gaps beginnt neu.");
            return false;
        }
        return true;
    }

    /** The refusal when the run left no question to search for, but questions it could not check. */
    static String failedChecksOnly(int failed) {
        return "Der letzte Buchlauf lässt keine Frage zurück, für die eine Suche Quellen finden könnte. "
                + count(failed, "Frage", "Fragen") + " konnte er nicht prüfen (das Modell fiel aus); der nächste "
                + "/start-book-run prüft sie neu.";
    }

    /** UI thread: the planned searches go into the search plan, which runs only them. */
    private void applyBookGapPlan(int generation, com.aresstack.askai.research.bookrun.OpenQuestions.Result open,
                                  com.aresstack.askai.research.bookrun.FollowUpSearches.Plan plan,
                                  java.io.File projectDir) {
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (plan == null) {
            postBookGapInfo("Nachrecherche abgebrochen: Das Planen der Suchen ist fehlgeschlagen (siehe Protokoll); "
                    + "es wurde nichts gesucht.");
            return;
        }
        if (plan.getSearches().isEmpty()) {
            int asked = open.getQuestions().size();
            postBookGapInfo("Nachrecherche: " + (asked == 1 ? "Für die Frage ließ sich keine zulässige Suche bilden"
                    : "Für keine der " + asked + " Fragen ließ sich eine zulässige Suche bilden")
                    + "; es wurde nichts gesucht." + notes(plan));
            return;
        }
        String round = Long.toString(System.currentTimeMillis(), 36);
        java.util.List<String> ids = new java.util.ArrayList<String>();
        int n = 0;
        try {
            for (com.aresstack.askai.research.bookrun.FollowUpSearches.Search search : plan.getSearches()) {
                String id = com.aresstack.askai.research.plan.SearchPlanQueue.BOOK_GAP_PREFIX + round + "-" + (++n);
                String label = "Nachrecherche " + search.getQuestion().getId() + ": "
                        + cutText(search.getQuestion().getText(), 90);
                String added = queue.addPriority(id,
                        com.aresstack.askai.research.bookrun.FollowUpSearches.PHASE, search.getQuery(), label);
                ids.add(added == null ? "" : added);
            }
        } catch (Exception failed) {
            dropBookGapEntries(queue, ids, BOOK_GAPS_ABANDONED);
            postBookGapInfo("Nachrecherche abgebrochen: Die Suchen ließen sich nicht in den Suchplan legen ("
                    + failed.getMessage() + "); es wurde nichts gesucht.");
            return;
        }
        try {
            String record = com.aresstack.askai.research.bookrun.FollowUpSearches.record(open, plan, ids,
                    open.getBasis(), null, System.currentTimeMillis(), bookGapSourceIds());
            synchronized (bookGapLock) {
                // under the lock: a held-back search of the earlier research that ends now reads, updates and writes
                // the earlier record under it, and must not write it back over this one (review of PR #297)
                writeBookGapFile(projectDir, record);
            }
        } catch (java.io.IOException failed) {
            // without its record the searches would run without a summary and come back after a restart unasked
            technicalLog("book gaps -> record not written: " + failed.getMessage());
            dropBookGapEntries(queue, ids, BOOK_GAPS_ABANDONED);
            postBookGapInfo("Nachrecherche abgebrochen: Ihre Aufzeichnung "
                    + com.aresstack.askai.research.bookrun.FollowUpSearches.recordFile(projectDir).getPath()
                    + " ließ sich nicht schreiben (" + failed.getMessage() + "); es wurde nichts gesucht.");
            return;
        }
        java.util.List<String> run = new java.util.ArrayList<String>();
        for (String id : ids) {
            if (!id.isEmpty()) {
                run.add(id);
            }
        }
        int planned = plan.getSearches().size();
        boolean whole = queue.isRunning() && !queue.isBoundedRun();
        boolean one = planned == 1;
        StringBuilder text = new StringBuilder("Nachrecherche: ").append(count(planned, "Suche", "Suchen"))
                .append(" für ").append(plan.questions()).append(" von ").append(open.getQuestions().size())
                .append(open.getQuestions().size() == 1 ? " Frage" : " Fragen").append(" geplant (")
                .append(plan.count(com.aresstack.askai.research.bookrun.FollowUpSearches.Origin.MODELL))
                .append(" vom Suchplaner, ")
                .append(plan.count(com.aresstack.askai.research.bookrun.FollowUpSearches.Origin.STICHWORTE))
                .append(" aus Stichwörtern). ").append(one ? "Sie läuft jetzt" : "Sie laufen jetzt")
                .append(whole ? " vorne im laufenden Suchplan" : one ? " als eigene Suche des Suchplans, danach endet er"
                        : " als eigene Suchen des Suchplans, danach endet er")
                .append("; /stop-search-plan hält sie an.");
        for (com.aresstack.askai.research.bookrun.FollowUpSearches.Search search : plan.getSearches()) {
            text.append("\n- ").append(search.getQuestion().getId()).append(": „").append(search.getQuery())
                    .append("“");
        }
        text.append(notes(plan));
        synchronized (bookGapStartLock) {
            if (bookGapGeneration.get() != generation) {
                // cancelled while its searches went into the plan (a cancel that could not wait for the UI thread)
                dropBookGapEntries(queue, ids, BOOK_GAPS_STOPPED);
                com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded written = readBookGapRecord(projectDir);
                if (written != null && !written.isFinished()) {
                    finishBookGapRecord(projectDir, written, BOOK_GAPS_STOPPED);
                }
                return;
            }
            // said before the start: a run that ends at once (every search held back) gives its summary after it
            postBookGapInfo(text.toString());
            startSearchPlanRun(run);
            handOverBookGapStart();
        }
    }

    /**
     * Under {@link #bookGapStartLock}, once a start's searches run: the start is over, so {@code /stop-search-plan}
     * stops their run from here on instead of cancelling a start.
     */
    private void handOverBookGapStart() {
        bookGapChatInFlight = null;
        bookGapBusy.set(false);
    }

    /** Takes the searches of an abandoned start out of the plan again. */
    private void dropBookGapEntries(com.aresstack.askai.research.plan.SearchPlanQueue queue,
                                    java.util.List<String> ids, String why) {
        for (String id : ids) {
            if (id.isEmpty()) {
                continue;
            }
            try {
                queue.drop(id, why);
            } catch (Exception failed) {
                technicalLog("book gaps -> entry " + id + " not dropped: " + failed.getMessage());
            }
        }
    }

    /** The planner's model on the host's model port, or {@code null} without one. */
    private com.aresstack.askai.research.runtime.team.MainModelChat bookGapPlannerOnPort() {
        com.aresstack.askai.agent.model.port.ModelPort port = hostContext == null ? null
                : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class);
        return port == null ? null : com.aresstack.askai.research.runtime.team.PortMainModelChat.forRole(port,
                com.aresstack.askai.research.searchplanner.SearchPlanner.ROLE,
                com.aresstack.askai.research.bookrun.BookRunJob.CALL_TIMEOUT);
    }

    /**
     * Gives the summary of the follow-up research once none of its searches is pending or running any more: what
     * they found per question, and the user's next steps (the approval, then the book run). A search plan that paused
     * with searches of it pending says how to continue. Called when one of its entries ended and when the plan ended.
     *
     * @return whether it said something in the chat
     */
    private boolean maybeFinishBookGaps(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome) {
        com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (resources == null || resources.isClosed() || queue == null || resources.getProjectContext() == null) {
            return false;
        }
        java.io.File projectDir = resources.getProjectContext().getProjectDirectory();
        String text;
        synchronized (bookGapLock) {
            com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded record = readBookGapRecord(projectDir);
            if (record == null || record.isFinished()) {
                return false;
            }
            String mark = record.getTime() + "|" + record.getBasis();
            if (mark.equals(bookGapSummarized)) {
                return false; // given already; only the record could not be marked as ended
            }
            java.util.Map<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chains =
                    bookGapChains(record, planEntries(queue));
            if (chains.isEmpty()) {
                // none of its searches is in the plan any more (a new plan): nothing to sum up
                try {
                    writeBookGapFile(projectDir, record.finished(null, BOOK_GAPS_GONE, System.currentTimeMillis()));
                } catch (java.io.IOException failed) {
                    technicalLog("book gaps -> record not updated: " + failed.getMessage());
                }
                return false;
            }
            int open = 0;
            for (java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain : chains.values()) {
                com.aresstack.askai.research.plan.SearchPlanEntry entry = standing(chain);
                if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                        || entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.RUNNING) {
                    open++;
                }
            }
            boolean capped = outcome != null
                    && outcome.getReason() == com.aresstack.askai.research.plan.SearchPlanQueue.Reason.ENTRIES_DONE;
            if (open > 0 && !capped) {
                if (outcome == null || queue.isRunning()) {
                    return false; // the rest still runs
                }
                // the plan paused (the engine failed in a row): the pending searches wait for the user
                text = "Nachrecherche angehalten: " + count(open, "Suche steht", "Suchen stehen") + " noch aus. "
                        + "/research-book-gaps setzt sie fort.";
            } else {
                // all ended; a bounded run that ended with searches pending was held back by its source limit
                com.aresstack.askai.research.bookrun.FollowUpSearches.Additions added = bookGapAdditions(record,
                        chains);
                text = bookGapSummary(record, chains, keepsOutline(projectDir), added);
                bookGapSummarized = mark;
                java.util.Map<String, com.aresstack.askai.research.bookrun.FollowUpSearches.EntryResult> results =
                        new java.util.LinkedHashMap<String,
                                com.aresstack.askai.research.bookrun.FollowUpSearches.EntryResult>();
                for (java.util.Map.Entry<String,
                        java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chain : chains.entrySet()) {
                    com.aresstack.askai.research.plan.SearchPlanEntry entry = standing(chain.getValue());
                    // by id: the next book run tells by them whether the found sources reached its basket
                    results.put(chain.getKey(), new com.aresstack.askai.research.bookrun.FollowUpSearches.EntryResult(
                            entry.getStatus().name(), added.getBySearch().get(chain.getKey()), entry.getNote(),
                            entry.getId().equals(chain.getKey()) ? "" : entry.getId())
                            .withRequests(requestsOf(chain.getValue())));
                }
                try {
                    writeBookGapFile(projectDir, record.finished(results, "", System.currentTimeMillis(),
                            record.getSourcesBefore() == null ? null : added.getFurther(),
                            record.getSourcesBefore() == null ? null : added.getCame(),
                            record.getSourcesBefore() == null ? null : added.getCameWithoutText()));
                } catch (java.io.IOException failed) {
                    technicalLog("book gaps -> record not updated: " + failed.getMessage());
                }
            }
            bookGapSpoke = true;
        }
        postBookGapInfo(text);
        return true;
    }

    /**
     * A search of an ended follow-up research that its source limit held back and that ran once the user raised the
     * limit and the plan ran on (review of PR #297): its outcome goes into the record, marked as late, so the next
     * book run counts its sources as the research's and no longer names it as not run; the chat says it in one line.
     * Does nothing for any other entry.
     */
    private void bookGapSearchEndedLate(com.aresstack.askai.research.plan.SearchPlanEntry ended) {
        bookGapSearchEndedLate(ended, true);
    }

    /**
     * @param say whether the chat gets its line; a search of an ended research a new one takes out of the plan
     *            (superseded) is only written into the record, so a new start that is given up leaves no search there
     *            as held back that can no longer run
     */
    private void bookGapSearchEndedLate(com.aresstack.askai.research.plan.SearchPlanEntry ended, boolean say) {
        com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (resources == null || resources.isClosed() || queue == null || resources.getProjectContext() == null) {
            return;
        }
        java.io.File projectDir = resources.getProjectContext().getProjectDirectory();
        String text;
        synchronized (bookGapLock) {
            com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded record = readBookGapRecord(projectDir);
            if (record == null || !record.isFinished() || !record.getAborted().isEmpty()) {
                return;
            }
            java.util.Map<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chains =
                    bookGapChains(record, planEntries(queue));
            String key = null;
            for (java.util.Map.Entry<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chain
                    : chains.entrySet()) {
                for (com.aresstack.askai.research.plan.SearchPlanEntry entry : chain.getValue()) {
                    if (entry.getId().equals(ended.getId())) {
                        key = chain.getKey();
                    }
                }
            }
            com.aresstack.askai.research.bookrun.FollowUpSearches.RecordedSearch stored = null;
            for (com.aresstack.askai.research.bookrun.FollowUpSearches.RecordedSearch search : record.getSearches()) {
                if (search.getEntry().equals(key)) {
                    stored = search;
                }
            }
            if (key == null || stored == null) {
                return;
            }
            java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain = chains.get(key);
            com.aresstack.askai.research.plan.SearchPlanEntry entry = standing(chain);
            if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                    || entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.RUNNING) {
                return; // replaced after its retries: the replacement still runs
            }
            String ranAs = entry.getId().equals(key) ? "" : entry.getId();
            // a search the record names as held back (still pending when the research ended), or one whose late
            // outcome a later run of it has since overtaken (the user ran a dropped or turned-away search again)
            boolean held = com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING.name()
                    .equals(stored.getStatus());
            boolean overtaken = stored.isLate() && (!entry.getStatus().name().equals(stored.getStatus())
                    || !ranAs.equals(stored.getRanAs()));
            if (!held && !overtaken) {
                return;
            }
            java.util.Map<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> one =
                    new java.util.LinkedHashMap<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>>();
            one.put(key, chain);
            java.util.Set<String> brought = bookGapAdditions(record, one).getBySearch().get(key);
            java.util.Map<String, com.aresstack.askai.research.bookrun.FollowUpSearches.EntryResult> results =
                    new java.util.LinkedHashMap<String, com.aresstack.askai.research.bookrun.FollowUpSearches.EntryResult>();
            results.put(key, new com.aresstack.askai.research.bookrun.FollowUpSearches.EntryResult(
                    entry.getStatus().name(), brought, entry.getNote(), ranAs).withRequests(requestsOf(chain)));
            try {
                writeBookGapFile(projectDir, record.updated(results, brought));
            } catch (java.io.IOException failed) {
                technicalLog("book gaps -> record not updated after a late search: " + failed.getMessage());
                return;
            }
            if (!say) {
                return;
            }
            // new to the user: what the summary or an earlier late line did not name yet (a held search may have
            // accepted a source before it was stopped and held; the record keeps the whole set)
            java.util.Set<String> fresh = new java.util.LinkedHashSet<String>(brought);
            if (stored.getSourceIds() != null) {
                fresh.removeAll(stored.getSourceIds());
            }
            text = bookGapLateLine(stored.getQuestionId(), entry.getStatus(), entry.getNote(), fresh.size(),
                    com.aresstack.askai.research.bookrun.FollowUpEffect.plannedForTheResult(
                            com.aresstack.askai.research.bookrun.FollowUpSearches.recordFile(projectDir)
                                    .getParentFile(), record));
        }
        postBookGapInfo(text);
    }

    /**
     * The chat line for a held-back search of the follow-up research that ended later.
     *
     * @param question the id of its question in the run the research was planned for
     * @param note     the note of the entry that ended (why it was skipped)
     * @param counted  whether the run's result is still the one the research was planned for: only then does the next
     *                 book run count the sources as the research's
     */
    static String bookGapLateLine(String question, com.aresstack.askai.research.plan.SearchPlanEntry.Status status,
                                  String note, int sources, boolean counted) {
        String head = "Nachrecherche, nachträglich: Die zurückgehaltene Suche zu " + question;
        if (status == com.aresstack.askai.research.plan.SearchPlanEntry.Status.DONE) {
            if (sources == 0) {
                return head + " ist gelaufen: keine neue Quelle.";
            }
            return head + " ist gelaufen: " + count(sources, "neue Quelle", "neue Quellen") + ". " + (counted
                    ? "Schließe die Quellen wieder ab (/finish-sources, /approve); der nächste /start-book-run zählt "
                    + "sie dann zur Nachrecherche."
                    : "Seit der Nachrecherche lief ein neuer Buchlauf; der nächste zählt sie darum nicht mehr zu ihr, "
                    + "nimmt sie nach der Freigabe (/finish-sources, /approve) aber mit.");
        }
        if (status != com.aresstack.askai.research.plan.SearchPlanEntry.Status.SKIPPED) {
            return head + " ist fehlgeschlagen.";
        }
        String why = note == null ? "" : note;
        if (why.startsWith(com.aresstack.askai.research.plan.SearchPlanQueue.GATE_REJECTED)) {
            // the hygiene's reasons are the queue's English notes; the chat names the two a later start meets
            String reason = why.substring(com.aresstack.askai.research.plan.SearchPlanQueue.GATE_REJECTED.length());
            return head + " lief nicht: Die Suchhygiene wies sie ab" + (reason.startsWith("repeats the search")
                    ? ", weil sie eine Suche wiederholt, die inzwischen lief." : reason.startsWith("blacklist")
                    ? ", weil sie ein Wort der Sperrliste enthält." : ".");
        }
        if (why.startsWith(com.aresstack.askai.research.plan.SearchPlanQueue.DROPPED_BY_THE_USER)) {
            return head + " lief nicht: Sie wurde von Hand aus dem Suchplan genommen.";
        }
        if (why.startsWith(com.aresstack.askai.research.plan.SearchPlanQueue.EDITED_BY_THE_USER)) {
            return head + " lief nicht: Sie wurde von Hand geändert; die geänderte Suche zählt nicht zur "
                    + "Nachrecherche.";
        }
        return head + " lief nicht: Sie wurde übersprungen.";
    }

    /**
     * The ids of every source the workspace holds now, for the record of a follow-up research that begins
     * ({@code quellenVorher}); {@code null} when they cannot be read.
     */
    private java.util.List<String> bookGapSourceIds() {
        com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        if (resources == null || resources.getProjectContext() == null) {
            return null;
        }
        try {
            java.util.List<String> ids = new java.util.ArrayList<String>();
            for (com.aresstack.askai.research.sources.ResearchSourceRecord source : resources.getProjectContext()
                    .getSourceRepository().find(com.aresstack.askai.research.sources.SourceQuery.all())) {
                ids.add(source.getSourceId());
            }
            return ids;
        } catch (RuntimeException unreadable) {
            technicalLog("book gaps -> sources before the research unreadable: " + unreadable.getMessage());
            return null;
        }
    }

    /**
     * What the searches of an ended follow-up research brought in
     * ({@link com.aresstack.askai.research.bookrun.FollowUpSearches.Additions}): what each accepted when it ended,
     * the sources of its requests that became evidence later, and the new sources none of them counted.
     */
    private com.aresstack.askai.research.bookrun.FollowUpSearches.Additions bookGapAdditions(
            com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded record,
            java.util.Map<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chains) {
        java.util.Map<String, java.util.Set<String>> accepted = new java.util.LinkedHashMap<String,
                java.util.Set<String>>();
        java.util.Map<String, java.util.Set<String>> requests = new java.util.LinkedHashMap<String,
                java.util.Set<String>>();
        for (java.util.Map.Entry<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chain
                : chains.entrySet()) {
            accepted.put(chain.getKey(), sources(chain.getValue()));
            requests.put(chain.getKey(), requestsOf(chain.getValue()));
        }
        java.util.Map<String, String> evidence = new java.util.LinkedHashMap<String, String>();
        java.util.Map<String, String> all = new java.util.LinkedHashMap<String, String>();
        // the sources whose text is read: a search hit parked and never read is kept apart in the record
        java.util.Set<String> withText = new java.util.HashSet<String>();
        com.aresstack.askai.research.host.ProductiveResearchSessionResources resources = productiveResources;
        try {
            if (resources != null && resources.getProjectContext() != null) {
                for (com.aresstack.askai.research.sources.ResearchSourceRecord source : resources.getProjectContext()
                        .getSourceRepository().find(com.aresstack.askai.research.sources.SourceQuery.all())) {
                    // the search that brought it in: the one that parked a hit a later search read
                    String request = source.getFoundByRequestId();
                    all.put(source.getSourceId(), request);
                    if (source.getFullText() != null && !source.getFullText().trim().isEmpty()) {
                        withText.add(source.getSourceId());
                    }
                    if (com.aresstack.askai.research.sources.SourceEligibility.isEvidence(source)) {
                        evidence.put(source.getSourceId(), request);
                    }
                }
            }
        } catch (RuntimeException unreadable) {
            technicalLog("book gaps -> sources unreadable at the end: " + unreadable.getMessage());
            evidence.clear();
            all.clear();
            withText = null;
        }
        // the searches outside the research (the plan's own beside it, an earlier research's): their sources are not
        // the research's
        java.util.Set<String> own = new java.util.HashSet<String>();
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        java.util.Map<String, com.aresstack.askai.research.plan.SearchPlanEntry> entries = queue == null
                ? java.util.Collections.<String, com.aresstack.askai.research.plan.SearchPlanEntry>emptyMap()
                : planEntries(queue);
        for (java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain
                : bookGapChains(record, entries).values()) {
            for (com.aresstack.askai.research.plan.SearchPlanEntry entry : chain) {
                own.add(entry.getId());
            }
        }
        java.util.Set<String> others = new java.util.LinkedHashSet<String>();
        for (com.aresstack.askai.research.plan.SearchPlanEntry entry : entries.values()) {
            if (!own.contains(entry.getId())) {
                others.addAll(entry.getRequestIds());
            }
        }
        return com.aresstack.askai.research.bookrun.FollowUpSearches.Additions.of(accepted, requests, evidence,
                record.getSourcesBefore(), all, others, withText);
    }

    /**
     * Whether the last book run's result holds an outline the next run can keep
     * ({@link com.aresstack.askai.research.bookrun.KeptOutline}): one of an older version of the program holds none,
     * and the next run drafts its questions anew.
     */
    private boolean keepsOutline(java.io.File projectDir) {
        try {
            return com.aresstack.askai.research.bookrun.KeptOutline.read(new java.io.File(projectDir,
                    com.aresstack.askai.research.bookrun.BookRunJob.FOLDER)) != null;
        } catch (java.io.IOException | RuntimeException unreadable) {
            technicalLog("book gaps -> outline of the last run unreadable: " + unreadable.getMessage());
            return false;
        }
    }

    /**
     * The summary of an ended follow-up research and the user's next steps.
     *
     * @param keepsOutline whether the last run's result holds an outline the next run keeps; only then may it
     *                     promise the same questions
     * @param added        what the searches brought in ({@link #bookGapAdditions})
     */
    private static String bookGapSummary(
            com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded record,
            java.util.Map<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chains,
            boolean keepsOutline, com.aresstack.askai.research.bookrun.FollowUpSearches.Additions added) {
        java.util.Map<String, String[]> questions = record.getQuestions();
        java.util.Map<String, java.util.Set<String>> found = new java.util.LinkedHashMap<String,
                java.util.Set<String>>();
        java.util.Map<String, String> wording = new java.util.LinkedHashMap<String, String>();
        java.util.Set<String> all = new java.util.LinkedHashSet<String>();
        int ran = 0;
        int skipped = 0;
        int held = 0;
        for (java.util.Map.Entry<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chain
                : chains.entrySet()) {
            com.aresstack.askai.research.plan.SearchPlanEntry entry = standing(chain.getValue());
            String[] question = questions.get(chain.getKey());
            String key = question == null ? chain.getKey() : question[0];
            wording.put(key, question == null ? "" : question[1]);
            java.util.Set<String> sources = found.get(key);
            if (sources == null) {
                sources = new java.util.LinkedHashSet<String>();
                found.put(key, sources);
            }
            java.util.Set<String> brought = added.getBySearch().get(chain.getKey());
            sources.addAll(brought == null ? sources(chain.getValue()) : brought);
            all.addAll(brought == null ? sources(chain.getValue()) : brought);
            if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.SKIPPED) {
                skipped++;
            } else if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING) {
                held++;
            } else {
                ran++;
            }
        }
        StringBuilder text = new StringBuilder("Nachrecherche beendet: ").append(ran).append(" von ")
                .append(chains.size()).append(chains.size() == 1 ? " Suche gelaufen" : " Suchen gelaufen");
        if (skipped > 0) {
            text.append(", ").append(skipped).append(" übersprungen (Suchhygiene oder ersetzt)");
        }
        if (held > 0) {
            text.append(", ").append(held).append(" nicht gelaufen (die Quellengrenze der Nachrecherche im Suchplan "
                    + "ist erreicht)");
        }
        int answered = 0;
        for (java.util.Set<String> sources : found.values()) {
            if (!sources.isEmpty()) {
                answered++;
            }
        }
        text.append(". ").append(count(all.size(), "neue Quelle", "neue Quellen")).append(" für ").append(answered)
                .append(" von ").append(found.size()).append(found.size() == 1 ? " Frage" : " Fragen");
        int further = added.getFurther().size();
        if (further > 0) {
            // A11 of round 4: a source found over a link carried 12 of 19 citations of a section, counted nowhere
            text.append("; dazu ").append(count(further, "weitere neue Quelle", "weitere neue Quellen"))
                    .append(", die keine dieser Suchen selbst gezählt hat (seit "
                    + "Beginn der Nachrecherche neu, etwa über einen Link gefunden)");
        }
        text.append('.');
        StringBuilder with = new StringBuilder();
        StringBuilder without = new StringBuilder();
        for (java.util.Map.Entry<String, java.util.Set<String>> question : found.entrySet()) {
            String line = question.getKey() + " „" + cutText(wording.get(question.getKey()), 70) + "“";
            if (question.getValue().isEmpty()) {
                without.append(without.length() == 0 ? "" : "; ").append(line);
            } else {
                with.append("\n- ").append(line).append(": ").append(question.getValue().size());
            }
        }
        if (with.length() > 0) {
            text.append("\nNeue Quellen je Frage:").append(with);
        }
        if (without.length() > 0) {
            text.append("\nOhne neue Quelle: ").append(without).append('.');
        }
        if (all.isEmpty() && further == 0) {
            text.append("\nDer Korb ist unverändert. Schließe die Quellenphase wieder ab (/finish-sources, /approve); "
                    + "danach geht /start-book-run wie zuvor.");
        } else {
            text.append("\nNächste Schritte: Prüfe die neuen Quellen im Reiter „Sources“ und schließe aus, was nicht "
                    + "passt. Dann /finish-sources und /approve. Danach schreibt /start-book-run das Buch "
                    + (keepsOutline ? "mit denselben Fragen " : "") + "erneut und nimmt die neuen Quellen mit, "
                    + "sobald sie im Hintergrund in Passagen zerlegt sind."
                    + (keepsOutline ? "" : " Das letzte Ergebnis enthält keine Gliederung zum Übernehmen (ältere "
                    + "Programmversion): Der Lauf entwirft die Fragen dabei neu."));
        }
        return text.toString();
    }

    private com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded readBookGapRecord(java.io.File projectDir) {
        try {
            return com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded.read(
                    com.aresstack.askai.research.bookrun.FollowUpSearches.recordFile(projectDir));
        } catch (java.io.IOException unreadable) {
            technicalLog("book gaps -> record unreadable: " + unreadable.getMessage());
            return null;
        }
    }

    /**
     * The searches of a follow-up research, each with the plan entries that stand for it: its recorded entry and the
     * ones the plan put in its place once its retries were spent
     * ({@link com.aresstack.askai.research.plan.SearchPlanQueue#repeatedId}; Codex, PR #297), oldest first. In the
     * recorded order; a search none of whose entries is left in the plan is left out. Entries of one creation time (a
     * replacement keeps the replaced entry's) keep the order of {@code entries}, the plan's run order.
     */
    private static java.util.Map<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>>
            bookGapChains(com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded record,
                          java.util.Map<String, com.aresstack.askai.research.plan.SearchPlanEntry> entries) {
        java.util.Map<String, java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> chains =
                new java.util.LinkedHashMap<String,
                        java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>>();
        for (String id : record.getEntries()) {
            chains.put(id, new java.util.ArrayList<com.aresstack.askai.research.plan.SearchPlanEntry>());
        }
        for (com.aresstack.askai.research.plan.SearchPlanEntry entry : entries.values()) {
            java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain =
                    chains.get(com.aresstack.askai.research.plan.SearchPlanQueue.repeatedId(entry.getId()));
            if (chain != null) {
                chain.add(entry);
            }
        }
        java.util.Iterator<java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry>> each =
                chains.values().iterator();
        while (each.hasNext()) {
            java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain = each.next();
            if (chain.isEmpty()) {
                each.remove();
            } else {
                java.util.Collections.sort(chain,
                        new java.util.Comparator<com.aresstack.askai.research.plan.SearchPlanEntry>() {
                    public int compare(com.aresstack.askai.research.plan.SearchPlanEntry a,
                                       com.aresstack.askai.research.plan.SearchPlanEntry b) {
                        return Long.compare(a.getCreatedAtMillis(), b.getCreatedAtMillis());
                    }
                });
            }
        }
        return chains;
    }

    /** The entry that says how a search of the follow-up research stands: an open one, else the last that ran. */
    private static com.aresstack.askai.research.plan.SearchPlanEntry standing(
            java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain) {
        com.aresstack.askai.research.plan.SearchPlanEntry ran = null;
        for (com.aresstack.askai.research.plan.SearchPlanEntry entry : chain) {
            if (entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.PENDING
                    || entry.getStatus() == com.aresstack.askai.research.plan.SearchPlanEntry.Status.RUNNING) {
                return entry;
            }
            if (entry.getStatus() != com.aresstack.askai.research.plan.SearchPlanEntry.Status.SKIPPED) {
                ran = entry;
            }
        }
        return ran != null ? ran : chain.get(chain.size() - 1);
    }

    /**
     * Every search request that ran for one search of the follow-up research: each run of each of its entries (a
     * stopped or failed run is put back and runs again under a new request).
     */
    private static java.util.Set<String> requestsOf(
            java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain) {
        java.util.Set<String> out = new java.util.LinkedHashSet<String>();
        for (com.aresstack.askai.research.plan.SearchPlanEntry entry : chain) {
            out.addAll(entry.getRequestIds());
        }
        return out;
    }

    /** The sources every entry of one search accepted. */
    private static java.util.Set<String> sources(
            java.util.List<com.aresstack.askai.research.plan.SearchPlanEntry> chain) {
        java.util.Set<String> out = new java.util.LinkedHashSet<String>();
        for (com.aresstack.askai.research.plan.SearchPlanEntry entry : chain) {
            out.addAll(entry.getAcceptedSourceIds());
        }
        return out;
    }

    private void finishBookGapRecord(java.io.File projectDir,
                                     com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded record, String why) {
        synchronized (bookGapLock) {
            try {
                writeBookGapFile(projectDir, record.finished(null, why, System.currentTimeMillis()));
            } catch (java.io.IOException failed) {
                technicalLog("book gaps -> record not updated: " + failed.getMessage());
            }
        }
    }

    /** Writes the record beside the run's files, through a file beside it (a crash leaves the old one whole). */
    private static void writeBookGapFile(java.io.File projectDir, String json) throws java.io.IOException {
        java.io.File target = com.aresstack.askai.research.bookrun.FollowUpSearches.recordFile(projectDir);
        java.io.File folder = target.getParentFile();
        if (!folder.isDirectory() && !folder.mkdirs()) {
            throw new java.io.IOException("cannot create " + folder);
        }
        java.io.File staged = new java.io.File(folder, target.getName() + ".tmp");
        java.nio.file.Files.write(staged.toPath(), json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try {
            java.nio.file.Files.move(staged.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException notAtomic) {
            java.nio.file.Files.move(staged.toPath(), target.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** One info line of the follow-up research in the chat (any thread), attributed to the Sources phase. */
    private void postBookGapInfo(final String text) {
        postBookGapInfo(-1, text);
    }

    /**
     * The same for a line of one start ({@code generation}; -1: none): it is left out when that start was cancelled
     * before the line reached the chat, so it never follows the cancel's own line.
     */
    private void postBookGapInfo(final int generation, final String text) {
        technicalLog("book gaps -> " + firstLine(text));
        uiExecutor.execute(new Runnable() {
            public void run() {
                if (disposed || sink == null || (generation >= 0 && bookGapGeneration.get() != generation)) {
                    return;
                }
                String id = "book-gaps-" + System.currentTimeMillis();
                sink.appendInfoMessage(id, text);
                journal.attribute(id, com.aresstack.askai.research.state.oo.ResearchStateIds.RESEARCH);
                persistJournalNow();
                fireStateChanged();
            }
        });
    }

    private static boolean hasPlanRecord(com.aresstack.askai.research.plan.SearchPlanQueue queue) {
        try {
            return queue.store().loadRecord() != null;
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return false;
        }
    }

    /**
     * The plan's entries in run order (the priority entries, the plan's order, then the rest). A replacement stands
     * right after the entry it replaces and keeps its creation time, so {@link #bookGapChains} keeps this order among
     * the entries of one follow-up search.
     */
    private static java.util.Map<String, com.aresstack.askai.research.plan.SearchPlanEntry> planEntries(
            com.aresstack.askai.research.plan.SearchPlanQueue queue) {
        try {
            java.util.Map<String, com.aresstack.askai.research.plan.SearchPlanEntry> all = queue.store().loadEntries();
            java.util.Map<String, com.aresstack.askai.research.plan.SearchPlanEntry> inOrder =
                    new java.util.LinkedHashMap<String, com.aresstack.askai.research.plan.SearchPlanEntry>();
            for (com.aresstack.askai.research.plan.SearchPlanEntry entry : queue.entriesInOrder()) {
                inOrder.put(entry.getId(), entry);
            }
            inOrder.putAll(all);
            return inOrder;
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException | RuntimeException unreadable) {
            return java.util.Collections.emptyMap();
        }
    }

    /** Every query of the plan that ran, runs or waits: a follow-up search repeats none of them. */
    private static java.util.List<String> searchedOrPlanned(com.aresstack.askai.research.plan.SearchPlanQueue queue) {
        java.util.List<String> out = new java.util.ArrayList<String>();
        for (com.aresstack.askai.research.plan.SearchPlanEntry entry : planEntries(queue).values()) {
            if (entry.getStatus() != com.aresstack.askai.research.plan.SearchPlanEntry.Status.SKIPPED) {
                out.add(entry.getQuery());
            }
        }
        return out;
    }

    private static String notes(com.aresstack.askai.research.bookrun.FollowUpSearches.Plan plan) {
        if (plan.getNotes().isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder("\nHinweise:");
        for (String note : plan.getNotes()) {
            text.append("\n- ").append(note);
        }
        return text.toString();
    }

    private static String count(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    private static String cutText(String text, int max) {
        String t = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        if (t.length() <= max) {
            return t;
        }
        int cut = t.lastIndexOf(' ', max - 1);
        return t.substring(0, cut > max / 2 ? cut : max - 1).trim() + "…";
    }

    /** Titles of the stale sections, for "Rewrite stale sections". */
    public java.util.List<String> staleSectionTitles() {
        com.aresstack.askai.research.drafting.WritingJobRunner runner = writingRunner;
        com.aresstack.askai.research.outline.Outline outline = approvedOutlineOrNull();
        return runner == null || outline == null ? java.util.Collections.<String>emptyList()
                : runner.job().staleSections(outline);
    }

    /** The {@code finish-document} confirmation text, naming stale sections. */
    public String finishDocumentConfirmation() {
        return com.aresstack.askai.research.drafting.FinishDocumentCheck.confirmation(staleSectionTitles());
    }

    /**
     * The gaps the writer left become "Research this gap" entries of the search plan (setting "Research writer
     * gaps", default on): a section without evidence is searched again by the plan instead of waiting for a human.
     * The same gap keeps its entry id, so it is searched once. @return the chat line, "" when nothing was sent
     */
    private String researchWriterGaps(com.aresstack.askai.research.drafting.WritingOutcome outcome) {
        com.aresstack.askai.research.drafting.WritingJobRunner runner = writingRunner;
        if (outcome == null || outcome.isStopped() || !outcome.getRefusal().isEmpty() || runner == null
                || !com.aresstack.askai.research.host.ResearchRuntimeSettings.loadWriterGapResearch(hostStateStore)) {
            return "";
        }
        java.util.List<com.aresstack.askai.research.drafting.WriterGaps.Gap> gaps;
        try {
            gaps = com.aresstack.askai.research.drafting.WriterGaps.of(
                    runner.job().writerSections(approvedOutlineOrNull()),
                    com.aresstack.askai.research.host.ResearchRuntimeSettings.items(
                            com.aresstack.askai.research.host.ResearchRuntimeSettings.loadText(hostStateStore,
                                    com.aresstack.askai.research.host.ResearchRuntimeSettings
                                            .KEY_WRITER_GAP_EVIDENCE_WORDS,
                                    com.aresstack.askai.research.host.ResearchRuntimeSettings
                                            .DEFAULT_WRITER_GAP_EVIDENCE_WORDS)),
                    com.aresstack.askai.research.host.ResearchRuntimeSettings.loadNonNegativeInt(hostStateStore,
                            com.aresstack.askai.research.host.ResearchRuntimeSettings.KEY_WRITER_GAP_MAX,
                            com.aresstack.askai.research.host.ResearchRuntimeSettings.DEFAULT_WRITER_GAP_MAX));
        } catch (RuntimeException unreadable) {
            technicalLog("writer gaps -> not read: " + unreadable.getMessage());
            return "";
        }
        int sent = 0;
        String refusal = "";
        for (com.aresstack.askai.research.drafting.WriterGaps.Gap gap : gaps) {
            String result = researchGap(gap.getSectionId(), gap.getSectionTitle(), gap.getText());
            if (result != null && (result.startsWith("Not") || result.startsWith("Nothing"))) {
                refusal = result;
            } else {
                sent++;
            }
        }
        technicalLog("writer gaps -> " + gaps.size() + " found, " + sent + " sent to research"
                + (refusal.isEmpty() ? "" : " (" + refusal + ")"));
        if (sent == 0) {
            return "";
        }
        return sent + (sent == 1 ? " writer gap goes" : " writer gaps go") + " to research as search plan entries; "
                + "\"Rewrite section\" can cite the new sources once they are in.";
    }

    /**
     * Live run 4, fix 5: a written section whose gap research accepted new sources becomes stale (setting "Mark
     * section stale on new sources", default on), so {@code rewrite-stale} writes it again with them; the chat says
     * which sections. Called when a gap entry with sources ended; idempotent.
     */
    private void markSectionsStaleAfterGapResearch() {
        com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        com.aresstack.askai.research.manuscript.ManuscriptWorkspace manuscript = manuscript();
        com.aresstack.askai.research.outline.Outline outline = approvedOutlineOrNull();
        if (queue == null || manuscript == null || outline == null
                || !com.aresstack.askai.research.host.ResearchRuntimeSettings.loadStaleAfterGapResearch(
                        hostStateStore)) {
            return;
        }
        java.util.List<String> sectionIds = new java.util.ArrayList<String>();
        java.util.Map<String, String> titles = new java.util.HashMap<String, String>();
        for (com.aresstack.askai.research.outline.OutlineChapter chapter : outline.getChapters()) {
            for (com.aresstack.askai.research.outline.OutlineSection section : chapter.getSections()) {
                sectionIds.add(section.getId());
                titles.put(section.getId(), section.getTitle());
            }
        }
        final java.util.Map<String, String> marked;
        try {
            marked = manuscript.markGapsResearched(com.aresstack.askai.research.drafting.GapResearch.researched(
                    queue.store().loadEntries().values(), sectionIds), System.currentTimeMillis());
        } catch (RuntimeException failed) {
            technicalLog("gap research -> stale marks failed: " + failed.getMessage());
            return;
        }
        if (marked.isEmpty()) {
            return;
        }
        StringBuilder line = new StringBuilder();
        for (java.util.Map.Entry<String, String> e : marked.entrySet()) {
            line.append(line.length() == 0 ? "" : "; ").append('"').append(titles.get(e.getKey())).append("\": ")
                    .append(e.getValue());
        }
        final String text = (marked.size() == 1 ? "1 section is" : marked.size() + " sections are")
                + " stale after gap research (" + line + "). \"rewrite-stale\" writes "
                + (marked.size() == 1 ? "it" : "them") + " again with the new sources.";
        technicalLog("gap research -> " + text);
        uiExecutor.execute(new Runnable() {
            public void run() {
                if (sink != null) {
                    String id = "gap-stale-" + System.currentTimeMillis();
                    sink.appendInfoMessage(id, text);
                    journal.attribute(id, com.aresstack.askai.research.state.oo.ResearchStateIds.DRAFT);
                    persistJournalNow();
                }
                fireStateChanged();
            }
        });
    }

    /**
     * "Research this gap": one priority entry of the search plan, labelled with the section, whose query is the
     * gap's content words and the book's subject without the blacklist terms ({@code ConceptPlanNodes.gapQuery}),
     * run in {@code draft/running} without a phase change. @return the entry id or why not
     */
    public String researchGap(String sectionId, String sectionTitle, String gap) {
        final com.aresstack.askai.research.plan.SearchPlanQueue queue = searchPlanQueue;
        if (queue == null || productiveResources == null) {
            return "Not possible: there is no search plan in this session.";
        }
        if (manuscriptWriteRefusal() != null) {
            return "Not possible: gap research runs while Document is running.";
        }
        try {
            return new com.aresstack.askai.research.drafting.GapResearch(
                    new com.aresstack.askai.research.drafting.GapResearch.Queue() {
                        public String addPriority(String entryId, String phase, String query, String label)
                                throws Exception {
                            return queue.addPriority(entryId, phase, query, label);
                        }

                        public void run() {
                            // a job of the Document phase: leaving Document stops the gap search (D3)
                            com.aresstack.askai.research.transition.PhaseJobRegistry.Job job =
                                    new com.aresstack.askai.research.transition.PhaseJobRegistry.Job() {
                                        public void cancel() {
                                            queue.stop();
                                        }
                                    };
                            com.aresstack.askai.research.transition.PhaseJobRegistry.Job previous = searchPlanJob;
                            if (previous != null) {
                                productiveResources.phaseJobs().unregister(previous);
                            }
                            searchPlanJob = job;
                            productiveResources.phaseJobs().register(
                                    productiveResources.currentState().getPhaseId(), job);
                            queue.run();
                        }
                    }, sourcePreference(), gapSubject(), gapBlacklist()).research(sectionId, sectionTitle, gap);
        } catch (Exception failed) {
            return "Not possible: the plan entry was not saved (" + failed.getMessage() + ")";
        }
    }

    /** The approved concept's book title (its own, else the mission's quoted one); "" without one. */
    private String approvedBookTitle() {
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            String title = frozen == null ? null : frozen.getBookTitle();
            return title == null ? "" : title;
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return "";
        }
    }

    /** The book's subject for a gap query: the book title, else the mission; empty without a frozen concept. */
    private String gapSubject() {
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            if (frozen == null) {
                return "";
            }
            String title = frozen.getBookTitle();
            return title == null || title.trim().isEmpty() ? frozen.getMission() : title;
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return "";
        }
    }

    /** The recorded blacklist of the frozen concept and the current one, as every plan query leaves them out. */
    private java.util.List<String> gapBlacklist() {
        java.util.List<String> blacklist = new java.util.ArrayList<String>();
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            if (frozen != null) {
                blacklist.addAll(frozen.getPin().getBlacklist());
            }
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            // the current blacklist still applies
        }
        for (String term : currentBlacklistTerms()) {
            if (!blacklist.contains(term)) {
                blacklist.add(term);
            }
        }
        return blacklist;
    }


    /**
     * Plan PR 26: the manuscript pin on {@code APPROVE_FINAL}, the stale marks after {@code APPROVE_OUTLINE} and
     * {@code APPROVE_EVIDENCE}, the one manuscript write guard and the generated {@code document.md}.
     */
    private void wireManuscript(
            final com.aresstack.askai.research.host.ProductiveResearchSessionResources resources,
            final com.aresstack.askai.research.transition.TransitionEngine engine) {
        final com.aresstack.askai.research.manuscript.ManuscriptWorkspace manuscript = resources.manuscriptWorkspace();
        com.aresstack.askai.research.outline.OutlineWorkspace outline = resources.outlineWorkspace();
        if (manuscript == null || outline == null || bookManifest == null) {
            return;
        }
        manuscript.setWriteGuard(this::manuscriptWriteRefusal);
        manuscript.setChangeListener(this::renderDocumentArtifact);
        com.aresstack.askai.research.book.ManuscriptFreezeHook hook =
                new com.aresstack.askai.research.book.ManuscriptFreezeHook(manuscript, outline.store(), bookManifest,
                        engine::isCommitted);
        hook.setAssembly(() -> assembleBook(manuscript));
        engine.addHook(hook);
        engine.registerEffect(com.aresstack.askai.research.book.ManuscriptFreezeHook.EFFECT_OUTLINE,
                hook.outlineEffect());
        engine.registerEffect(com.aresstack.askai.research.book.ManuscriptFreezeHook.EFFECT_SOURCES,
                hook.sourcesEffect());
        renderDocumentArtifact(); // reconcile a render lost to a crash after a change
    }

    /** The session's manuscript (plan PR 26), or {@code null} without a productive project. */
    public com.aresstack.askai.research.manuscript.ManuscriptWorkspace manuscript() {
        return productiveResources == null ? null : productiveResources.manuscriptWorkspace();
    }

    /** The outline the Document phase writes from (the valid outline pin), or {@code null}. */
    public com.aresstack.askai.research.outline.Outline approvedOutlineOrNull() {
        try {
            com.aresstack.askai.research.book.ApprovedOutline approved = approvedOutline();
            return approved == null ? null : approved.getOutline();
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return null;
        }
    }

    /**
     * The one manuscript write guard (D4): {@code null} in {@code draft/running}, otherwise the reason. Read-only
     * after {@code finish-document} until "Request changes".
     */
    public String manuscriptWriteRefusal() {
        if (productiveResources == null) {
            return null;
        }
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento = productiveResources.currentState();
        String phase = memento.getPhaseId();
        String stateId = memento.getStateId();
        if (com.aresstack.askai.research.mcp.ResearchToolPolicy.writable(phase, stateId,
                com.aresstack.askai.research.state.oo.ResearchStateIds.DRAFT)) {
            return null;
        }
        if (com.aresstack.askai.research.state.oo.ResearchStateIds.DRAFT.equals(phase)) {
            if (com.aresstack.askai.research.state.oo.ResearchStateIds.WAITING_APPROVAL.equals(stateId)) {
                return "Waiting for your review. Approve or Request changes.";
            }
            if (com.aresstack.askai.research.state.oo.ResearchStateIds.COMPLETED.equals(stateId)) {
                return "The book is approved. The manuscript is read-only.";
            }
            return "The manuscript can be edited while Document is running.";
        }
        return "Not started yet. The manuscript opens when the workflow reaches Document.";
    }

    /** The one serial executor of the book assembler (plan PR 30): the only writer of {@code document.md}. */
    private final java.util.concurrent.ExecutorService documentAssembler =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "research-book-assembler");
                thread.setDaemon(true);
                return thread;
            });
    private volatile com.aresstack.askai.research.assembly.AssembledBook lastAssembledBook;

    /** The latest assembly with its citations and quality report (plan PR 30), or {@code null}. */
    public com.aresstack.askai.research.assembly.AssembledBook assembledBook() {
        return lastAssembledBook;
    }

    /** Assemble {@code document.md} after a manuscript change, on the serial assembler executor (plan PR 30). */
    private void renderDocumentArtifact() {
        documentAssembler.execute(this::assembleDocumentNow);
    }

    /**
     * The quality report at the Document gate (plan PR 30, Q27): the status and its warnings; the user may approve
     * an incomplete draft as well.
     */
    private void announceQualityReport() {
        com.aresstack.askai.research.manuscript.ManuscriptWorkspace manuscript = manuscript();
        if (manuscript == null) {
            return;
        }
        try {
            com.aresstack.askai.research.assembly.BookQualityReport report = assembleBook(manuscript).getReport();
            sayAsAgent(report.summary() + (report.isComplete() ? ""
                    : ". You can still approve the book with these warnings."));
        } catch (RuntimeException failed) {
            System.err.println("[research] quality report failed: " + failed.getMessage());
        }
    }

    /** One assembly; runs only on {@link #documentAssembler}, so it needs no lock. */
    private void assembleDocumentNow() {
        if (productiveResources == null || productiveResources.isClosed()) {
            return;
        }
        try {
            com.aresstack.askai.research.manuscript.ManuscriptWorkspace manuscript =
                    productiveResources.manuscriptWorkspace();
            com.aresstack.askai.plugin.api.agent.artifact.AgentArtifactStore store =
                    productiveResources.getArtifactStore();
            com.aresstack.askai.research.assembly.AssembledBook book = assembleBook(manuscript);
            lastAssembledBook = book;
            String markdown = book.getMarkdown();
            com.aresstack.askai.plugin.api.agent.artifact.ArtifactContent current = store.read("document");
            if (!markdown.equals(current.getMarkdown())) {
                store.replace("document", current.getRevision(), markdown);
            }
        } catch (RuntimeException renderFailed) {
            System.err.println("[research] document assembly failed: " + renderFailed.getMessage());
        }
        uiExecutor.execute(this::fireStateChanged);
    }

    /**
     * The acronym long forms of the accepted sources (plan PR 30, PR 38), read from the store PR 29 refreshes under
     * {@code <project>/acronyms}; empty before the first writing run.
     */
    private java.util.List<com.aresstack.askai.research.knowledge.processing.acronym.AcronymLongForms>
            acronymLongForms() {
        java.io.File dir = new java.io.File(productiveResources.getProjectContext().getProjectDirectory(), "acronyms");
        com.aresstack.askai.research.sources.ResearchSourceRepository repository = productiveResources.getRepository();
        if (!dir.isDirectory() || repository == null) {
            return java.util.Collections.emptyList();
        }
        java.util.List<String> accepted = new java.util.ArrayList<String>();
        for (com.aresstack.askai.research.sources.ResearchSourceRecord record
                : repository.find(com.aresstack.askai.research.sources.SourceQuery.all())) {
            if (com.aresstack.askai.research.sources.SourceEligibility.isResearchSource(record)) {
                accepted.add(record.getSourceId());
            }
        }
        return new com.aresstack.askai.research.knowledge.processing.acronym.SourceAcronymService(
                com.aresstack.askai.research.knowledge.processing.acronym.SentenceSegmenter.splitter(),
                new com.aresstack.askai.research.knowledge.processing.acronym.FileSourceAcronymStore(dir.toPath()))
                .longForms(accepted);
    }

    private com.aresstack.askai.research.assembly.AssembledBook assembleBook(
            com.aresstack.askai.research.manuscript.ManuscriptWorkspace manuscript) {
        com.aresstack.askai.research.outline.Outline outline = null;
        int outlineRevision = 0;
        com.aresstack.askai.research.book.SourcesPin pin = null;
        com.aresstack.askai.research.assembly.BookAssemblyInputs.Concept concept = null;
        try {
            com.aresstack.askai.research.book.ApprovedOutline approved = approvedOutline();
            if (approved != null) {
                outline = approved.getOutline();
                outlineRevision = approved.getRevision();
            }
            final com.aresstack.askai.research.transition.TransitionEngine engine = productiveResources.transitions();
            if (bookManifest != null) {
                pin = bookManifest.validSourcesPin(engine::isCommitted);
            }
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            if (frozen != null) {
                concept = com.aresstack.askai.research.assembly.BookAssemblyInputs.Concept.of(frozen);
            }
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            System.err.println("[research] book assembly reads a damaged manifest: " + corrupt.getMessage());
        }
        com.aresstack.askai.research.assembly.BookAssemblyInput input =
                com.aresstack.askai.research.assembly.BookAssemblyInputs.read(outline, outlineRevision,
                        manuscript.store(), productiveResources.getRepository(), pin, concept,
                        acronymLongForms(),
                        System.currentTimeMillis(), java.util.TimeZone.getDefault());
        return new com.aresstack.askai.research.assembly.BookAssembler(
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadWriterCarryCriteria(hostStateStore),
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadTopicDriftCriteria(hostStateStore),
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadWriterSynthesisCriteria(hostStateStore),
                new com.aresstack.askai.research.runtime.writer.SentenceSimilarity(sentenceVectors(productiveResources),
                        new java.util.function.Consumer<String>() {
                            public void accept(String line) {
                                technicalLog(line);
                            }
                        }))
                .assemble(input);
    }

    /** The latest change request of the Outline phase (shown above the outline editor, plan PR 23); "" when none. */
    public String outlineChangeRequest() {
        if (productiveResources == null || productiveResources.isClosed()) {
            return "";
        }
        try {
            return productiveResources.transitions().latestChangeRequest(
                    com.aresstack.askai.research.state.oo.ResearchStateIds.OUTLINE);
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return "";
        }
    }

    /** Render the stored outline into the "outline" artifact (never from the live projection, plan PR 21). */
    private void renderOutlineArtifact(com.aresstack.askai.research.outline.Outline outline) {
        if (productiveResources == null || productiveResources.isClosed()) {
            return;
        }
        try {
            com.aresstack.askai.plugin.api.agent.artifact.AgentArtifactStore store =
                    productiveResources.getArtifactStore();
            String markdown = com.aresstack.askai.research.outline.OutlineBlock.markdown(outline);
            com.aresstack.askai.plugin.api.agent.artifact.ArtifactContent current = store.read("outline");
            if (!markdown.equals(current.getMarkdown())) {
                store.replace("outline", current.getRevision(), markdown);
            }
        } catch (RuntimeException renderFailed) {
            System.err.println("[research] outline artifact render failed: " + renderFailed.getMessage());
        }
        uiExecutor.execute(this::fireStateChanged);
    }

    /** The approved revision of the valid Phase-1 record, or 0. */
    private int frozenConceptRevision() {
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            return frozen == null ? 0 : frozen.getRevision();
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return 0;
        }
    }

    /**
     * The one Phase-1 write guard (D4): {@code null} while the concept and the mission may change
     * ({@code scoping/running}, the rule of {@code ResearchToolPolicy.writable}), otherwise the Concept
     * tab's message of the D4 table. Fake mode has no guard.
     */
    public String conceptWriteRefusal() {
        if (productiveResources == null) {
            return null;
        }
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento = productiveResources.currentState();
        if (com.aresstack.askai.research.mcp.ResearchToolPolicy.writable(memento.getPhaseId(),
                memento.getStateId(), com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING)) {
            return null;
        }
        return conceptModeMessage(memento);
    }

    /** The Concept tab's read-only message of the D4 table; "" while it is editable. */
    public String conceptModeMessage() {
        String refusal = conceptWriteRefusal();
        return refusal == null ? "" : refusal;
    }

    private String conceptModeMessage(com.aresstack.askai.research.state.oo.ResearchStateMemento memento) {
        String stateId = memento.getStateId();
        if (com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING.equals(memento.getPhaseId())) {
            if (com.aresstack.askai.research.state.oo.ResearchStateIds.NEW.equals(stateId)) {
                return "Send a first message to start.";
            }
            if (com.aresstack.askai.research.state.oo.ResearchStateIds.WAITING.equals(stateId)) {
                return "Starting Concept...";
            }
            return "Concept is " + stateId + ". Resume it to change the concept.";
        }
        int revision = frozenConceptRevision();
        return revision > 0
                ? "Frozen at revision " + revision + ". Reopen Concept to change it."
                : "The concept is frozen. Reopen Concept to change it.";
    }

    /**
     * The scope side of the write guard (D4, Q2): outside {@code scoping/running} only plain blacklist
     * entries pass. A new entry that equals a frozen concept card is refused with the hint to reopen
     * Concept; an entry recorded with the concept cannot be removed (it stays the Phase-1 record).
     */
    private String scopeWriteRefusal(com.aresstack.askai.research.domain.scope.ScopePatch patch,
                                     java.util.List<com.aresstack.askai.research.domain.scope
                                             .UnresolvedScopeIssue> issues) {
        String frozen = conceptWriteRefusal();
        if (frozen == null) {
            return null;
        }
        if (issues != null && !issues.isEmpty()) {
            return frozen;
        }
        if (patch == null || patch.isEmpty()) {
            return null;
        }
        com.aresstack.askai.research.book.FrozenConcept concept = null;
        try {
            concept = frozenConcept();
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return corrupt.getMessage();
        }
        for (com.aresstack.askai.research.domain.scope.ScopePatchOperation operation : patch.getOperations()) {
            String kind = operation.kind();
            String value = operation.describe().substring(Math.min(operation.describe().length(),
                    kind.length())).trim();
            if ("addExclusion".equals(kind)) {
                if (concept != null && containsIgnoreCase(concept.cardNames(), value)) {
                    return "\"" + value + "\" is a card of the frozen concept. Reopen Concept to exclude it.";
                }
            } else if ("removeExclusion".equals(kind)) {
                if (concept != null && containsIgnoreCase(concept.getPin().getBlacklist(), value)) {
                    return "\"" + value + "\" was recorded with the approved concept. Reopen Concept to "
                            + "remove it.";
                }
            } else {
                return frozen;
            }
        }
        return null;
    }

    private static boolean containsIgnoreCase(java.util.Collection<String> values, String value) {
        for (String candidate : values) {
            if (candidate.trim().equalsIgnoreCase(value.trim())) {
                return true;
            }
        }
        return false;
    }

    /** The divider's note of the concept revision a {@code SUBMIT_SCOPE} froze. */
    private String conceptRevisionSuffix(com.aresstack.askai.research.transition.PhaseTransition transition) {
        if (transition.getCommand() != ResearchCommandType.SUBMIT_SCOPE || bookManifest == null) {
            return "";
        }
        try {
            com.aresstack.askai.research.book.ConceptPin pin = bookManifest.conceptPinOf(transition.getId());
            if (pin == null) {
                return "";
            }
            if (playbook.isGerman()) {
                return " (Konzeptstand " + pin.getApprovedRevision() + (pin.isNewRevision() ? "" : ", unverändert")
                        + ")";
            }
            return " (concept revision " + pin.getApprovedRevision()
                    + (pin.isNewRevision() ? "" : ", unchanged") + ")";
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return "";
        }
    }

    /**
     * The divider's note that the search plan takes the cards holding the mission's exclusions
     * ({@link com.aresstack.askai.research.plan.ExclusionCards}) as exclusions, not as themes, with their sub-cards
     * on the recorded blacklist; {@code null} for another transition or a concept without such a card.
     */
    private String exclusionCardsLine(com.aresstack.askai.research.transition.PhaseTransition transition) {
        if (transition.getCommand() != ResearchCommandType.SUBMIT_SCOPE) {
            return null;
        }
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            if (frozen == null || !transition.getId().equals(frozen.getPin().getTransitionId())) {
                return null;
            }
            java.util.List<String> cards = com.aresstack.askai.research.plan.ExclusionCards
                    .of(frozen.getEffectiveDocument(), frozen.getMission()).getCards();
            java.util.List<String> terms = com.aresstack.askai.research.plan.ExclusionCards
                    .of(frozen.getApprovedDocument(), frozen.getMission()).getTerms();
            java.util.List<String> listed = new java.util.ArrayList<String>(terms);
            listed.removeAll(com.aresstack.askai.research.plan.ExclusionCards.missing(terms,
                    frozen.getPin().getBlacklist()));
            return com.aresstack.askai.research.plan.ExclusionCards.submitLine(playbook.isGerman(), cards, listed);
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return null;
        }
    }

    /**
     * The sub-cards of the first-level cards that hold the mission's exclusions ("Ausschlüsse",
     * {@link com.aresstack.askai.research.plan.ExclusionCards}) that are not on the blacklist yet: at submit they go
     * there, the scope's typed exclusions, so the fence, the query hygiene and the search-result filter know them
     * (after the freeze a card name is refused there). Only sub-cards the mission itself leaves out by name go
     * there; one that a card elsewhere in the concept names stays off, since that card is a theme. The plan leaves
     * the exclusion card out ({@code ConceptPlanNodes}); the divider says so once ({@link #exclusionCardsLine}).
     */
    private java.util.List<String> pendingExclusionCardTerms() {
        com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
        if (service == null) {
            return java.util.Collections.emptyList();
        }
        com.aresstack.askai.research.plan.ExclusionCards.Found found =
                com.aresstack.askai.research.plan.ExclusionCards.of(service.store().effectiveContent(),
                        currentMission());
        if (!found.getSkipped().isEmpty()) {
            scopeApproveDiag("exclusion card sub-cards kept off the blacklist (a card elsewhere names them, or the "
                    + "mission does not leave them out by name): " + found.getSkipped());
        }
        return com.aresstack.askai.research.plan.ExclusionCards.missing(found.getTerms(), currentBlacklistTerms());
    }

    /**
     * Record the pending exclusion-card terms ({@link #pendingExclusionCardTerms}) quietly: they are the concept's
     * own words, so no excluded topic is opened against the concept and the hits on accepted sources were already
     * asked about ({@link #confirmNewlyHitSources}).
     *
     * @return the terms recorded, to be taken back when the submit is refused
     */
    private java.util.List<String> recordExclusionCardTerms(java.util.List<String> terms) {
        java.util.List<String> recorded = new java.util.ArrayList<String>();
        for (String term : terms) {
            String refusal = applyExclusionPatch(term, true);
            scopeApproveDiag("exclusion card term '" + term + "' "
                    + (refusal == null ? "recorded" : "not recorded: " + refusal));
            if (refusal == null) {
                recorded.add(term);
            }
        }
        return recorded;
    }

    /** The mission shown above the concept tree ("" when none is recorded yet). */
    public String currentMission() {
        return currentScopeDraft().getMission();
    }

    /**
     * Repair plan step 1: the line under the mission that says which book length the later phases get (from the
     * scope, else read from the mission), or that there is none.
     */
    public String currentLengthHint() {
        com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft = currentScopeDraft();
        String hint = com.aresstack.askai.research.book.ConceptLengthHint.of(draft.getDeliverable(),
                draft.getMission(),
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadLengthFromMission(hostStateStore));
        // Repair plan step 5a: the weights the mission gives the main themes, so the user sees they were read.
        try {
            com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
            if (service != null) {
                String weights = com.aresstack.askai.research.book.MissionWeights.describe(
                        com.aresstack.askai.research.book.MissionWeights.read(draft.getMission(),
                                com.aresstack.askai.research.book.FrozenConcept.firstLevelCards(
                                        service.store().effectiveContent())));
                if (!weights.isEmpty()) {
                    hint = hint + " Weights: " + weights + ".";
                }
            }
        } catch (RuntimeException unreadable) {
            technicalLog("mission weights: concept cards unreadable, the length line stands alone: " + unreadable);
        }
        return hint;
    }

    /**
     * The user's mission edit from the Concept tab's mission row; refused outside {@code scoping/running}.
     * @return {@code null} when saved (or unchanged), otherwise the reason
     */
    public String editMission(String text) {
        String mission = text == null ? "" : text.trim();
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        if (coordinator == null) {
            return "No project is open; the mission is not stored.";
        }
        if (mission.equals(coordinator.current().getMission())) {
            return null;
        }
        com.aresstack.askai.research.scope.ScopeUpdateResult result = coordinator.apply(
                new com.aresstack.askai.research.domain.scope.ScopePatch(java.util.Collections.singletonList(
                        com.aresstack.askai.research.domain.scope.ScopePatchOperations.setMission(mission))),
                java.util.Collections.<com.aresstack.askai.research.domain.scope.UnresolvedScopeIssue>emptyList());
        if (result.getStatus() == com.aresstack.askai.research.scope.ScopeUpdateResult.Status.REJECTED) {
            return result.getReason();
        }
        if (result.isApplied()) {
            publishScopeFence();
            fireStateChanged();
        }
        return null;
    }

    // ------------------------------------------------------------------ repair plan 2a: question list

    private final java.util.concurrent.ExecutorService questionDraftExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "mission-question-draft");
                thread.setDaemon(true);
                return thread;
            });

    /** The working copy of the question list, or {@code null} without an open project. */
    private com.aresstack.askai.research.concept.questions.FileMissionQuestionStore missionQuestionStore() {
        if (productiveResources == null || productiveResources.isClosed()) {
            return null;
        }
        return new com.aresstack.askai.research.concept.questions.FileMissionQuestionStore(
                productiveResources.getProjectContext().getProjectDirectory());
    }

    /** The question list as the user edits it (the frozen one after the concept was approved). */
    public String missionQuestionsText() {
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = isInScoping() ? null : frozenConcept();
            if (frozen != null) {
                return frozen.getQuestions().toText();
            }
        } catch (Exception unreadable) {
            // fall through to the working copy
        }
        com.aresstack.askai.research.concept.questions.FileMissionQuestionStore store = missionQuestionStore();
        return store == null ? "" : store.load().toText();
    }

    /**
     * The question headings that name no first-level card of the concept the questions belong to (the working
     * concept in Concept, the frozen one afterwards), joined by ", "; {@code ""} when every heading names a card.
     */
    public String missionQuestionHeadingsWithoutCard() {
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = isInScoping() ? null : frozenConcept();
            com.aresstack.askai.research.concept.questions.MissionQuestionList list;
            java.util.List<String> cards;
            if (frozen != null) {
                list = frozen.getQuestions();
                java.util.List<String> unbound = new java.util.ArrayList<String>();
                for (java.util.Map.Entry<String, java.util.List<com.aresstack.askai.research.concept.questions
                        .MissionQuestion>> card : list.byCard().entrySet()) {
                    if (card.getValue().get(0).getCardAnchorId().isEmpty()) {
                        unbound.add(card.getKey());
                    }
                }
                return String.join(", ", unbound);
            }
            com.aresstack.askai.research.concept.questions.FileMissionQuestionStore store = missionQuestionStore();
            com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
            if (store == null || service == null) {
                return "";
            }
            list = store.load();
            cards = com.aresstack.askai.research.book.FrozenConcept.firstLevelCards(
                    service.store().effectiveContent());
            return String.join(", ", list.cardsWithoutCard(cards));
        } catch (Exception unreadable) {
            return "";
        }
    }

    private boolean isInScoping() {
        return productiveResources != null && !productiveResources.isClosed()
                && com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING.equals(
                        productiveResources.currentState().getPhaseId());
    }

    /**
     * The user's edit of the question list; refused outside Concept (the approved list is frozen).
     * @return {@code null} when saved, otherwise the reason
     */
    public String saveMissionQuestions(String text) {
        com.aresstack.askai.research.concept.questions.FileMissionQuestionStore store = missionQuestionStore();
        if (store == null) {
            return "No project is open; the questions are not stored.";
        }
        if (!isInScoping()) {
            return "The questions were approved with the concept; reopen the concept to change them.";
        }
        try {
            store.save(com.aresstack.askai.research.concept.questions.MissionQuestionList.parse(text,
                    store.load()));
            return null;
        } catch (java.io.IOException failed) {
            return "The questions could not be stored: " + failed.getMessage();
        }
    }

    /**
     * Drafts the question list from the mission and the first-level cards in one model call, in the background, and
     * stores it as the working copy; {@code done} gets {@code null} or the reason it failed, on the UI thread.
     */
    public void draftMissionQuestions(final java.util.function.Consumer<String> done) {
        final com.aresstack.askai.research.concept.questions.FileMissionQuestionStore store = missionQuestionStore();
        if (store == null || !isInScoping()) {
            done.accept(store == null ? "No project is open." : "Questions are drafted in the Concept phase only.");
            return;
        }
        com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
        final java.util.List<String> cards = service == null ? java.util.Collections.<String>emptyList()
                : com.aresstack.askai.research.book.FrozenConcept.firstLevelCards(
                        service.store().effectiveContent());
        final String mission = currentScopeDraft().getMission();
        final String language = sessionLanguage.currentLanguage().getCode();
        com.aresstack.askai.agent.model.port.ModelPort port = hostContext == null ? null
                : hostContext.getService(com.aresstack.askai.agent.model.port.ModelPort.class);
        final com.aresstack.askai.research.runtime.team.MainModelChat chat = port == null ? null
                : com.aresstack.askai.research.runtime.team.PortMainModelChat.forRole(port,
                        com.aresstack.askai.research.concept.questions.MissionQuestionDrafter.ROLE,
                        java.time.Duration.ofSeconds(180));
        questionDraftExecutor.execute(new Runnable() {
            public void run() {
                long started = System.currentTimeMillis();
                com.aresstack.askai.research.concept.questions.MissionQuestionDrafter.Result result =
                        new com.aresstack.askai.research.concept.questions.MissionQuestionDrafter(chat)
                                .draft(mission, cards, language);
                String problem = result.getProblem();
                if (result.isOk()) {
                    try {
                        store.save(result.getList());
                    } catch (java.io.IOException failed) {
                        problem = "The questions could not be stored: " + failed.getMessage();
                    }
                }
                technicalLog("mission questions: " + (problem == null ? result.getList().size() + " drafted"
                        : "failed: " + problem) + " in " + (System.currentTimeMillis() - started) + " ms");
                final String outcome = problem;
                uiExecutor.execute(new Runnable() {
                    public void run() {
                        done.accept(outcome);
                    }
                });
            }
        });
    }

    /** The persisted phase divider, e.g. "Phase 3: Outline, started by you". */
    static String phaseDividerText(com.aresstack.askai.research.transition.PhaseTransition transition) {
        return phaseDividerText(transition, false);
    }

    /** The phase divider in German or English ("Phase 3: Gliederung, von dir gestartet"). */
    static String phaseDividerText(com.aresstack.askai.research.transition.PhaseTransition transition,
                                   boolean german) {
        if (german) {
            String phase = transition.getTo().getPhaseId();
            String name;
            int number;
            if (com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING.equals(phase)) {
                number = 1;
                name = "Konzept";
            } else if (com.aresstack.askai.research.state.oo.ResearchStateIds.RESEARCH.equals(phase)) {
                number = 2;
                name = "Quellen";
            } else if (com.aresstack.askai.research.state.oo.ResearchStateIds.OUTLINE.equals(phase)) {
                number = 3;
                name = "Gliederung";
            } else {
                number = 4;
                name = "Dokument";
            }
            String by;
            switch (transition.getActor()) {
                case USER:
                    by = "von dir";
                    break;
                case BOT:
                    by = "von einem Bot";
                    break;
                default:
                    by = "von der App";
            }
            String verb = transition.getCommand().name().startsWith("REOPEN_") ? "wieder geöffnet" : "gestartet";
            return "Phase " + number + ": " + name + ", " + by + " " + verb;
        }
        String phase = transition.getTo().getPhaseId();
        String name;
        int number;
        if (com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING.equals(phase)) {
            number = 1;
            name = "Concept";
        } else if (com.aresstack.askai.research.state.oo.ResearchStateIds.RESEARCH.equals(phase)) {
            number = 2;
            name = "Sources";
        } else if (com.aresstack.askai.research.state.oo.ResearchStateIds.OUTLINE.equals(phase)) {
            number = 3;
            name = "Outline";
        } else {
            number = 4;
            name = "Document";
        }
        String by;
        switch (transition.getActor()) {
            case USER:
                by = "you";
                break;
            case BOT:
                by = "a bot";
                break;
            default:
                by = "the host";
        }
        String verb = transition.getCommand().name().startsWith("REOPEN_") ? "reopened" : "started";
        return "Phase " + number + ": " + name + ", " + verb + " by " + by;
    }

    /** Run on the EDT and wait (an effect's done record must follow its result); direct when already there. */
    private void onUiAndWait(final Runnable runnable) {
        if (uiExecutor == null || uiExecutor.isUiThread()) {
            runnable.run();
            return;
        }
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        final RuntimeException[] failure = {null};
        uiExecutor.execute(new Runnable() {
            public void run() {
                try {
                    runnable.run();
                } catch (RuntimeException failed) {
                    failure[0] = failed;
                } finally {
                    done.countDown();
                }
            }
        });
        try {
            if (!done.await(15, java.util.concurrent.TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for the UI thread");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted");
        }
        if (failure[0] != null) {
            throw failure[0];
        }
    }

    /**
     * Off the Swing EDT (bots, the ChatGPT connector, tests) a command returns once its transition effects,
     * including a chained start, ran, so the next command sees the settled state. Never blocks the EDT.
     */
    private void settleTransitionEffects() {
        if (productiveResources == null || javax.swing.SwingUtilities.isEventDispatchThread()) {
            return;
        }
        try {
            productiveResources.transitions().awaitEffects(10000L);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /** Test seam: wait until the transition effects queued so far ran. */
    public boolean awaitTransitionEffects(long timeoutMillis) throws InterruptedException {
        return productiveResources == null
                || productiveResources.transitions().awaitEffects(timeoutMillis);
    }

    /** Execute a block with the given origin (on the EDT); always restores the user's origin. */
    private String withOrigin(CommandOrigin origin, java.util.concurrent.Callable<String> block) {
        CommandOrigin previous = activeOrigin;
        activeOrigin = origin;
        try {
            return block.call();
        } catch (RuntimeException failed) {
            throw failed;
        } catch (Exception failed) {
            throw new IllegalStateException(failed);
        } finally {
            activeOrigin = previous;
        }
    }

    public void approveCurrent() {
        approveCurrentResult();
    }

    /** Approve with the revision the user saw (tags, plates): a second click on an old revision is refused. */
    public com.aresstack.askai.research.backend.ResearchCommandDispatchResult approveCurrent(
            final long seenRevision) {
        CommandOrigin previous = activeOrigin;
        activeOrigin = new CommandOrigin(previous.actor, previous.surface, seenRevision);
        try {
            return approveCurrentResult();
        } finally {
            activeOrigin = previous;
        }
    }

    private com.aresstack.askai.research.backend.ResearchCommandDispatchResult approveCurrentResult() {
        if (productiveResources != null) {
            long seen = activeOrigin.seenRevision;
            if (seen != com.aresstack.askai.research.state.ResearchCommand.NO_REVISION
                    && seen != productiveResources.currentState().getRevision()) {
                return refuseOutdated();
            }
            // The machine knows WHICH approval fits the phase; the UI never re-encodes phase rules.
            ResearchCommandType approve = firstAllowedWithPrefix("APPROVE_");
            if (approve == null) {
                return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                        com.aresstack.askai.research.backend.ResearchCommandDispatchResult.Status.INVALID_PHASE,
                        "Nothing to approve in " + productiveResources.currentState().getPhaseId() + "/"
                                + productiveResources.currentState().getStateId() + ".");
            }
            com.aresstack.askai.research.backend.ResearchCommandDispatchResult result = dispatch(approve, null);
            if (result.isAccepted()) {
                // D1/Q4: approving the outline also starts the writing — the transition engine dispatches
                // START_DRAFTING as the approval's last effect, after this dispatch returned.
                // Present the NEXT decision gate's buttons (e.g. evidence -> draft): a gate reached by an
                // approval must never be a dead end. Working/terminal states show nothing.
                showRestoredActionsIfAny();
            } else if (result.getStatus()
                    == com.aresstack.askai.research.backend.ResearchCommandDispatchResult.Status.REFUSED) {
                reportRefusal(result.getDetail());
            }
            return result;
        }
        String pendingApprovalId = state.getPendingApprovalId();
        if (handle != null && pendingApprovalId != null) {
            boolean outlineGate = backend.canExecute(handle, ResearchCommandType.APPROVE_OUTLINE);
            backend.approve(handle, pendingApprovalId);
            if (outlineGate) {
                chainStart(ResearchCommandType.START_DRAFTING);
            }
            return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.accepted();
        }
        return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                com.aresstack.askai.research.backend.ResearchCommandDispatchResult.Status.INVALID_PHASE,
                "Nothing to approve.");
    }

    private com.aresstack.askai.research.backend.ResearchCommandDispatchResult refuseOutdated() {
        reportRefusal(com.aresstack.askai.research.transition.TransitionEngine.OUTDATED_REVISION);
        return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                com.aresstack.askai.research.backend.ResearchCommandDispatchResult.Status.REFUSED,
                com.aresstack.askai.research.transition.TransitionEngine.OUTDATED_REVISION);
    }

    /** Show a refusal of the transition engine (a hook's reason, an outdated revision) to the user. */
    private void reportRefusal(String reason) {
        if (sink != null && reason != null && !reason.isEmpty()) {
            sink.showProblem("research-transition-refused-" + System.nanoTime(), reason);
        }
    }

    /**
     * Dispatch the chained {@code START_*} of a user approval (D1, Q4) when the machine allows it.
     * Only ever called right after the user's own approval; the fake backend no longer moves itself.
     */
    private void chainStart(ResearchCommandType start) {
        if (handle == null) {
            return;
        }
        if (productiveResources != null) {
            return; // PR 06: the transition engine dispatches the chained start as the approval's effect
        }
        if (backend.canExecute(handle, start)) {
            backend.executeCommand(handle, start);
        }
    }

    public void requestChanges(String reason) {
        requestChangesResult(reason);
    }

    /** {@code request-changes}: the comment travels in the command (D2) and lands in journal and chat. */
    private com.aresstack.askai.research.backend.ResearchCommandDispatchResult requestChangesResult(String reason) {
        if (productiveResources != null) {
            ResearchCommandType request = firstAllowedWithPrefix("REQUEST_");
            if (request == null) {
                return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.of(
                        com.aresstack.askai.research.backend.ResearchCommandDispatchResult.Status.INVALID_PHASE,
                        "No changes can be requested now.");
            }
            com.aresstack.askai.research.backend.ResearchCommandDispatchResult result = dispatch(request, reason);
            if (result.isAccepted()) {
                // The resulting state may itself be a decision gate — present its buttons.
                showRestoredActionsIfAny();
            }
            return result;
        }
        String pendingApprovalId = state.getPendingApprovalId();
        if (handle != null && pendingApprovalId != null) {
            backend.reject(handle, pendingApprovalId, reason);
        }
        return com.aresstack.askai.research.backend.ResearchCommandDispatchResult.accepted();
    }

    /**
     * The user's explicit, SOLE decision to leave SCOPING: approve the current research brief working copy
     * into an immutable revision and — only when that approval succeeds — dispatch exactly ONE
     * {@code SUBMIT_SCOPE}, so the state machine (the only transition authority) advances SCOPING → OUTLINE.
     * The order is fixed: persist/approve the artifact FIRST, transition only afterwards; a failed or empty
     * approval transitions nothing. This deliberately chains no further phase by itself: one user click decides
     * exactly one legal workflow transition.
     * No model output, advice, natural-language "weiter", search suggestion or visualizer result may reach
     * this — the scoping button is the only caller.
     * <p>
     * The result is a {@link ScopingApprovalOutcome}, never a bare boolean: a rejected click is NEVER a silent
     * no-op. The gate is re-checked HERE (the button's enabled state is only a snapshot from the last state
     * change — e.g. {@code agentTurnInFlight} can flip to true when a turn starts without a UI refresh), and
     * any non-{@link ScopingApprovalOutcome#SUCCESS} reason is both logged and surfaced to the user.
     */
    public ScopingApprovalOutcome approveScopingBriefAndContinue() {
        final com.aresstack.askai.research.state.oo.ResearchStateMemento snapshot =
                productiveResources != null ? productiveResources.currentState() : state;
        scopeApproveDiag("clicked session=" + Integer.toHexString(System.identityHashCode(this)));
        scopeApproveDiag("phase=" + snapshot.getPhaseId() + " state=" + snapshot.getStateId()
                + " busy=" + agentTurnInFlight + " briefPresent=" + hasNonBlankBrief());
        ScopingApprovalOutcome blocker = scopingApprovalBlocker();
        if (blocker != null) {
            scopeApproveDiag("blocked reason=" + blocker);
            surfaceScopingApprovalProblem(blocker);
            return blocker;
        }
        java.util.List<String> exclusionTerms = pendingExclusionCardTerms();
        if (!confirmNewlyHitSources(exclusionTerms)) {
            scopeApproveDiag("cancelled: the user kept the previous record");
            return ScopingApprovalOutcome.USER_CANCELLED; // nothing dispatched
        }
        if (!confirmMissingLength()) {
            scopeApproveDiag("cancelled: the user adds a book length first");
            return ScopingApprovalOutcome.USER_CANCELLED; // nothing dispatched
        }
        // before the freeze: afterwards a card name is refused as an exclusion
        java.util.List<String> recordedTerms = recordExclusionCardTerms(exclusionTerms);
        scopeApproveDiag("before=" + snapshot.getPhaseId() + "/" + snapshot.getStateId());
        // PR 07: the single, explicit transition. The concept approval and the Phase-1 record are the
        // transition's own record (ConceptFreezeHook); a failed approval refuses the transition.
        com.aresstack.askai.research.backend.ResearchCommandDispatchResult dispatched =
                dispatch(ResearchCommandType.SUBMIT_SCOPE, null);
        scopeApproveDiag("dispatch accepted=" + dispatched.isAccepted());
        if (!dispatched.isAccepted()) {
            for (String term : recordedTerms) {
                applyExclusionPatch(term, false); // a refused submit leaves the blacklist as it was
            }
            lastScopingRefusal = dispatched.getDetail();
            surfaceScopingApprovalProblem(ScopingApprovalOutcome.TRANSITION_REJECTED);
            return ScopingApprovalOutcome.TRANSITION_REJECTED;
        }
        com.aresstack.askai.research.state.oo.ResearchStateMemento after =
                productiveResources.currentState();
        scopeApproveDiag("after=" + after.getPhaseId() + "/" + after.getStateId());
        // C5: SUBMIT_SCOPE now lands directly in RESEARCH (no outline gate). The user's ONE decision here IS
        // "finish scoping → research begins"; the technical WAITING→RUNNING step belongs to that same
        // decision, so the click also releases the research turn (with the stored question, when present).
        // PR 06: the transition engine dispatches START_RESEARCH as SUBMIT_SCOPE's last effect, with the
        // same actor and correlation id; the listener then releases the research turn.
        settleTransitionEffects();
        return ScopingApprovalOutcome.SUCCESS;
    }

    /**
     * Whether the explicit "Fragestellung freigeben & weiter" action is currently legal — the button's enabled
     * state. It is exactly {@code scopingApprovalBlocker() == null}, so the enable check and the click check can
     * never drift apart.
     */
    public boolean canApproveScopingBriefAndContinue() {
        return scopingApprovalBlocker() == null;
    }

    /**
     * The concrete reason the scoping-approval action is currently unavailable, or an EMPTY string when it is
     * ready. The UI uses this for the disabled button's tooltip, so a greyed button is never an unexplained
     * dead end (the same plain-language text a rejected click would show).
     */
    /** The plain-language text for a non-success approval outcome (same wording the problem uses). */
    private String scopingApprovalUnavailableReasonFor(ScopingApprovalOutcome outcome) {
        return scopingApprovalProblemText(outcome);
    }

    public String scopingApprovalUnavailableReason() {
        ScopingApprovalOutcome blocker = scopingApprovalBlocker();
        return blocker == null ? "" : scopingApprovalProblemText(blocker);
    }

    // ------------------------------------------------------------------ user-triggered web search (service)

    /**
     * Run a USER-triggered web search — the third interaction kind, wired to the yellow scoping suggestions.
     * This is NOT an agent chat turn and NOT a workflow command: it never calls {@code submitText}, never
     * dispatches a state-machine command, never changes the phase and never starts an agent prompt. It is
     * phase-independent by contract; the yellow tags merely happen to exist only in SCOPING because that is
     * where the agent produces the suggestions, not because the service is gated to that phase.
     */
    public void requestManualWebSearch(final String query) {
        if (query == null || query.trim().isEmpty()) {
            return;
        }
        // Plan PR 14: two acquisitions never overlap — a typed search waits until the planned query ends.
        if (deferWhilePlannedQueryRuns(new Runnable() {
            public void run() {
                requestManualWebSearch(query);
            }
        })) {
            return;
        }
        // The request SNAPSHOTS the session language: a live switch never changes a running search.
        com.aresstack.askai.research.search.ManualWebSearchHandle handle = manualWebSearchPort.search(
                new com.aresstack.askai.research.search.ManualWebSearchRequest(query,
                        sessionLanguage.currentLanguage()));
        // Remember the correlation id so inbound events of THIS search render and stale ones are ignored.
        this.activeManualSearchHandle = handle;
        this.activeManualSearchRequestId = handle == null ? null : handle.getRequestId();
        this.activeManualSearchQuery = query.trim();
        System.err.println("[manual-search] host submit requestId="
                + (handle == null ? "none" : handle.getRequestId()) + " queryLen=" + query.trim().length());
    }

    /** Cancel the in-flight user web search, if any; late events of the cancelled run are then ignored. */
    public void cancelManualWebSearch() {
        com.aresstack.askai.research.search.ManualWebSearchHandle handle = activeManualSearchHandle;
        if (handle != null) {
            handle.cancel();
        }
    }

    /**
     * Whether this query is done, so it is not offered again: a completed user web search already covered it (the
     * same text, or the same search by {@link com.aresstack.askai.research.plan.SearchHygiene#key}), or the typed
     * blacklist hits it. The session state, the composer accessory and the suggestion merge all ask this one test,
     * so the query the composer shows is the one the session state names and the merge puts first.
     */
    public boolean wasManuallySearched(String query) {
        return query != null && coveredQueryTest().test(query);
    }

    /**
     * The "done" test of this moment, over a snapshot of the covered queries and the current typed blacklist. The
     * covered set is a synchronized set that is written when a search completes; it is copied under its own lock
     * because iterating it unlocked could fail mid-copy.
     */
    private java.util.function.Predicate<String> coveredQueryTest() {
        java.util.List<String> executed;
        synchronized (manualSearchedQueries) {
            executed = new java.util.ArrayList<String>(manualSearchedQueries);
        }
        return coveredBy(executed,
                com.aresstack.askai.research.domain.scope.TypedBlacklist.of(currentScopeDraft()));
    }

    /**
     * A query is done when it equals an executed query (ignoring case), when it is the same search as one
     * ({@link com.aresstack.askai.research.plan.SearchHygiene#key}: same words in any order, same {@code site:}), or
     * when the typed blacklist hits it (its text, or a host entry its {@code site:} points at). It deliberately does not ask
     * {@link com.aresstack.askai.research.plan.SearchHygiene#check}: that verdict reports a formal error (too long,
     * too short) before a repeat, so a long query that already ran would never count as done.
     */
    static java.util.function.Predicate<String> coveredBy(java.util.Collection<String> executedQueries,
            com.aresstack.askai.research.domain.scope.TypedBlacklist blacklist) {
        final java.util.Set<String> exact = new java.util.HashSet<String>();
        final java.util.Set<String> keys = new java.util.HashSet<String>();
        if (executedQueries != null) {
            for (String executed : executedQueries) {
                if (executed == null || executed.trim().isEmpty()) {
                    continue;
                }
                exact.add(executed.trim().toLowerCase(java.util.Locale.ROOT));
                String key = com.aresstack.askai.research.plan.SearchHygiene.key(executed);
                if (!key.isEmpty()) {
                    keys.add(key);
                }
            }
        }
        final com.aresstack.askai.research.domain.scope.TypedBlacklist fence = blacklist == null
                ? com.aresstack.askai.research.domain.scope.TypedBlacklist.empty() : blacklist;
        return new java.util.function.Predicate<String>() {
            public boolean test(String query) {
                if (query == null || query.trim().isEmpty()) {
                    return false;
                }
                if (exact.contains(query.trim().toLowerCase(java.util.Locale.ROOT))) {
                    return true;
                }
                String key = com.aresstack.askai.research.plan.SearchHygiene.key(query);
                if (!key.isEmpty() && keys.contains(key)) {
                    return true;
                }
                return com.aresstack.askai.research.plan.SearchHygiene.blacklistHit(query, fence) != null;
            }
        };
    }

    /**
     * Rebuild the "already searched" set from the PERSISTED sources on restore: each source remembers the user
     * query that found it, so a covered query is never re-suggested even after an app restart. Best-effort.
     */
    private void restoreManualSearchedQueries() {
        com.aresstack.askai.research.sources.ResearchSourceRepository repository = getSourceRepository();
        if (repository == null) {
            return;
        }
        try {
            for (com.aresstack.askai.research.sources.ResearchSourceRecord record
                    : repository.find(com.aresstack.askai.research.sources.SourceQuery.all())) {
                String searched = record.getSearchQuery();
                if (searched != null && !searched.trim().isEmpty()) {
                    manualSearchedQueries.add(searched.trim().toLowerCase(java.util.Locale.ROOT));
                }
            }
        } catch (RuntimeException bestEffort) {
            // a read failure just means no pre-population from disk
        }
    }

    /** Wire the productive manual-web-search service (tests / factory); a null port is ignored. */
    public void setManualWebSearchPort(com.aresstack.askai.research.search.ManualWebSearchPort port) {
        if (port != null) {
            this.manualWebSearchPort = port;
        }
    }

    /**
     * Render a user web search lifecycle event as a transient activity, correlated by requestId so late events
     * of a superseded or cancelled run are ignored. It changes NO phase and NO state — a pure service surface.
     */
    /**
     * What the search plan reads of a planned query's event: the reason token of a failed search (live run 4,
     * 2026-11-10: the plan got the German chat line "Websuche fehlgeschlagen." instead of NO_WORKER_BROWSER, so a
     * research team without a free tab counted as a failing engine and paused the plan after one search), the
     * event's text otherwise.
     */
    static String planEventDetail(ResearchBackendEvent event) {
        if ("failed".equals(event.getTitle())) {
            String reason = event.getPublicMessage() == null ? "" : event.getPublicMessage().trim();
            if (!reason.isEmpty()) {
                return reason;
            }
        }
        return event.getText();
    }

    /**
     * Why a page worker's suggested search was dropped, for the plan's bubble in a German session: the runtime's own
     * reason ({@code WebSearchApplicationService#PAGE_NOT_USEFUL}) in German, any other as it came.
     */
    static String teamRejectionGerman(String reason) {
        return com.aresstack.askai.research.runtime.acquire.WebSearchApplicationService.PAGE_NOT_USEFUL.equals(reason)
                ? "die Seite war nicht brauchbar" : reason;
    }

    /** The accepted-source count a "completed" manual-search event carries (0 when absent). */
    static int acceptedCount(ResearchBackendEvent event) {
        try {
            String text = event.getPublicMessage().trim();
            int space = text.indexOf(' ');
            return Integer.parseInt(space < 0 ? text : text.substring(0, space));
        } catch (RuntimeException noCount) {
            return 0;
        }
    }

    /**
     * How many pages with a security check a "completed" manual-search event says were given up because the
     * search's time ran out (0 when absent). The mapper already puts it into the event's text; the line for a
     * search without sources is written here, so it needs the number itself.
     */
    static int challengePagesGivenUpForTime(ResearchBackendEvent event) {
        String text = event.getPublicMessage() == null ? "" : event.getPublicMessage().trim();
        String prefix = com.aresstack.askai.research.agentwire.ResearchAgentEventMapper.CHALLENGE_PAGES_GIVEN_UP
                + "=";
        for (String token : text.split(" ")) {
            if (token.startsWith(prefix)) {
                try {
                    return Math.max(0, Integer.parseInt(token.substring(prefix.length())));
                } catch (NumberFormatException noCount) {
                    return 0;
                }
            }
        }
        return 0;
    }

    private void applyManualSearch(ResearchBackendEvent event) {
        try {
            applyManualSearchEvent(event);
        } finally {
            // plan PR 14: resume the queue only after every busy field of this event is settled
            com.aresstack.askai.research.plan.SearchPlanQueue planQueue = searchPlanQueue;
            if (planQueue != null) {
                planQueue.kick();
            }
        }
    }

    private void applyManualSearchEvent(ResearchBackendEvent event) {
        com.aresstack.askai.research.plan.SearchPlanQueue planQueue = searchPlanQueue;
        if (planQueue != null && planQueue.owns(event.getTechnicalDetail())) {
            // Plan T4: the research team's page reports of a running search
            if ("open_pages".equals(event.getTitle())) {
                int open;
                try {
                    open = Integer.parseInt(event.getText().trim());
                } catch (NumberFormatException notACount) {
                    return;
                }
                planQueue.onOpenPages(event.getTechnicalDetail(), open);
                return;
            }
            if ("team_query".equals(event.getTitle())) {
                String rejected = event.getPublicMessage() == null ? "" : event.getPublicMessage().trim();
                boolean german = playbook.isGerman();
                notePlanActivity(rejected.isEmpty()
                        ? (german ? "Vorschlag beim Lesen: „" + event.getText() + "“"
                        : "Worker suggests search: " + event.getText())
                        : german ? "Verworfene Suche „" + event.getText() + "“: " + teamRejectionGerman(rejected)
                        : "Dropped search \"" + event.getText() + "\": " + rejected);
                planQueue.onTeamQuery(event.getTechnicalDetail(), event.getText(), event.getPublicMessage());
                return;
            }
            // Plan PR 14: a planned query posts no chat line of its own; its lifecycle feeds the ONE progress
            // bubble of the plan instead (live run 5: the chat showed nothing for minutes).
            notePlanActivity(planActivityLine(event, playbook.isGerman()));
            planQueue.onSearchEvent(event.getTechnicalDetail(), event.getTitle(), planEventDetail(event),
                    event.getPublicMessage().trim().endsWith(" keywords"));
            return;
        }
        if (sink == null) {
            return;
        }
        String requestId = event.getTechnicalDetail();
        if (requestId == null || !requestId.equals(activeManualSearchRequestId)) {
            if ("review_finished".equals(event.getTitle()) && postSearchSummaryInFlight) {
                // The single correlation slot was overwritten (a new search/review started) while a
                // review was still in flight. Its end must STILL clear the bubble and release the
                // composer — the alternative is a thinking bubble that never disappears.
                finishPostSearchThinking("");
                setAgentTurnInFlight(false);
                settleReview(com.aresstack.askai.research.domain.search.PostSearchReviewOutcome
                        .fromToken(event.getPublicMessage()));
            }
            // Visible in the diagnostics when the review chain breaks: which event was dropped and why.
            System.err.println("[manual-search] host event " + event.getTitle()
                    + " DROPPED (stale) requestId=" + requestId
                    + " active=" + activeManualSearchRequestId);
            return; // stale/late event from a request the user did not (or no longer) launched
        }
        String activityId = event.getActivityId() != null
                ? event.getActivityId() : "manual-search-" + requestId;
        String subKind = event.getTitle();
        String message = event.getText();
        System.err.println("[manual-search] host event " + subKind + " requestId=" + requestId);
        if ("started".equals(subKind)) {
            // ONE unified, persisted breadcrumb for BOTH entry points (typed /search AND a yellow-suggestion
            // click both funnel through here): a muted italic "Websuche: <query>" line that survives a restart.
            // The transient amber progress card runs alongside it and is ephemeral.
            sink.appendInfoMessage(publish("manual-search-line-" + requestId), message);
            sink.startToolActivity(activityId, "Websuche", message);
            // The composer is BUSY for the whole search: the red Stop button lights up and stops THIS
            // search. Without this, the search ran on the control lane with no visible way to stop it.
            setAgentTurnInFlight(true);
        } else if ("progress".equals(subKind)) {
            sink.updateToolActivity(activityId, "Websuche", message);
        } else if ("completed".equals(subKind) && acceptedCount(event) == 0) {
            // An honest search that accepted NO source is not a success: no green check, the query stays
            // offered, and the line's retry arrow repeats it (like a failure, but worded as "no hits").
            // When the search's time ran out on pages behind a security check, the line says so — that is
            // often the very reason nothing was found.
            String givenUp = com.aresstack.askai.research.agentwire.ResearchAgentEventMapper
                    .challengePagesGivenUpNote(challengePagesGivenUpForTime(event));
            String noHits = "Websuche ohne Ergebnisse: keine passende Quelle gefunden."
                    + (givenUp.isEmpty() ? "" : " " + givenUp + ".");
            sink.failToolActivity(activityId, noHits);
            sink.showProblem(publish("manual-search-empty-" + requestId), noHits);
            stopManualSearchBrowser();
            final String retryQuery = activeManualSearchQuery;
            try {
                sink.markInfoStatus(publish("manual-search-line-" + requestId), false,
                        retryQuery == null || retryQuery.trim().isEmpty() ? null : new Runnable() {
                            public void run() {
                                requestManualWebSearch(retryQuery);
                            }
                        });
            } catch (RuntimeException | LinkageError decorationOnly) {
                System.err.println("[manual-search] info-status decoration failed: " + decorationOnly);
            }
            setAgentTurnInFlight(false);
            activeManualSearchRequestId = null;
        } else if ("completed".equals(subKind)) {
            sink.completeToolActivity(activityId, message);
            // This query is now covered: remember it so the agent's suggestions never re-offer it, and the
            // clicked yellow tag disappears (the accessory filters searched queries) and the list re-arranges.
            String searched = activeManualSearchQuery;
            if (searched != null && !searched.trim().isEmpty()) {
                manualSearchedQueries.add(searched.trim().toLowerCase(java.util.Locale.ROOT));
            }
            stopManualSearchBrowser();
            // The persisted "Websuche: <query>" line gets its comic outcome: a green check.
            // DECORATION ONLY: it must never break the terminal path (mixed dev builds once threw
            // a LinkageError here and swallowed the action offer + composer release below).
            try {
                sink.markInfoStatus(publish("manual-search-line-" + requestId), true, null);
            } catch (RuntimeException | LinkageError decorationOnly) {
                System.err.println("[manual-search] info-status decoration failed: " + decorationOnly);
            }
            setAgentTurnInFlight(false); // the search is over — the composer is the user's again
            // Issue #29: the search is over here — the runtime no longer auto-reviews. When sources were
            // accepted, OFFER the derived AI step as an explicit action instead of running it implicitly.
            activeManualSearchRequestId = null;
            int accepted = acceptedCount(event);
            if (accepted > 0) {
                // Nothing to remember here: new sources ARE the offer. The action surface re-derives it.
                fireStateChanged();
                // Opt-in convenience (Research Agent settings → General, default OFF): a
                // SUCCESSFUL search runs the same review the "Review new sources" tag triggers —
                // the explicit-action semantics stay, only the click is automated.
                if (!searchPlanRunning() && com.aresstack.askai.research.host.ResearchRuntimeSettings
                        .loadAutoReviewAfterSearch(hostStateStore)) {
                    requestPostSearchReview();
                }
            }
        } else if ("review_started".equals(subKind)) {
            if (reviewInProgressOn == null) {
                // A review the host did not launch itself (service MCP): pin what it is reviewing now.
                reviewInProgressOn = currentSourceCorpusRevision();
            }
            // The bot is now at the wheel (skimming the new sources, refreshing suggestions): show a thinking
            // bubble AND make the composer BUSY (red, cancellable) exactly like a normal agent turn, so the
            // user both sees the work and can abort it. Cleared by review_finished (always emitted).
            postSearchThinkingId = "post-search-summary-" + requestId;
            postSearchSummaryInFlight = true;
            setAgentTurnInFlight(true);
            // Phase-neutral wording: outside scoping there are no suggestions to refresh, but the
            // summary review runs everywhere.
            sink.startThinking(postSearchThinkingId, "Ich sichte die neuen Quellen …");
        } else if ("review_finished".equals(subKind)) {
            finishPostSearchThinking("");
            setAgentTurnInFlight(false); // release the composer — the review is over (success, failure or cancel)
            activeManualSearchRequestId = null;
            settleReview(com.aresstack.askai.research.domain.search.PostSearchReviewOutcome
                    .fromToken(event.getPublicMessage()));
        } else if ("failed".equals(subKind)) {
            // Both surfaces: close the transient activity AND raise a PERSISTENT, readable problem so the
            // reason does not merely flash away.
            sink.failToolActivity(activityId, message);
            sink.showProblem(publish("manual-search-failed-" + requestId), message);
            // The line's red circling arrow IS the retry: one click repeats exactly this search.
            final String retryQuery = activeManualSearchQuery;
            try {
                sink.markInfoStatus(publish("manual-search-line-" + requestId), false,
                        retryQuery == null || retryQuery.trim().isEmpty() ? null : new Runnable() {
                            public void run() {
                                requestManualWebSearch(retryQuery);
                            }
                        });
            } catch (RuntimeException | LinkageError decorationOnly) {
                System.err.println("[manual-search] info-status decoration failed: " + decorationOnly);
            }
            activeManualSearchRequestId = null;
            finishPostSearchThinking(""); // no summary is coming
            setAgentTurnInFlight(false);
            settleReview(com.aresstack.askai.research.domain.search.PostSearchReviewOutcome.FAILED);
            stopManualSearchBrowser();
        }
    }

    /**
     * What a running review is reviewing. The only volatile part of the review state, and rightly so: a
     * review does not survive the process it runs in. After a restart the material is simply unreviewed
     * again, which is the truth.
     */
    private volatile com.aresstack.askai.research.review.SourceCorpusRevision reviewInProgressOn;
    /** The persisted watermark, read once per session and kept in step with the store. */
    private com.aresstack.askai.research.review.PostSearchReviewLedger reviewLedger;

    /** The project's review bookkeeping, or {@code null} in the in-memory clickdummy. */
    private synchronized com.aresstack.askai.research.store.FilePostSearchReviewStore reviewStore() {
        return productiveResources == null || productiveResources.isClosed()
                ? null : productiveResources.getProjectContext().getPostSearchReviewStore();
    }

    private synchronized com.aresstack.askai.research.review.PostSearchReviewLedger reviewLedger() {
        if (reviewLedger == null) {
            com.aresstack.askai.research.store.FilePostSearchReviewStore store = reviewStore();
            reviewLedger = store == null
                    ? com.aresstack.askai.research.review.PostSearchReviewLedger.INITIAL : store.load();
        }
        return reviewLedger;
    }

    private synchronized void updateReviewLedger(
            com.aresstack.askai.research.review.PostSearchReviewLedger updated) {
        reviewLedger = updated;
        com.aresstack.askai.research.store.FilePostSearchReviewStore store = reviewStore();
        if (store == null) {
            return;
        }
        try {
            store.save(updated);
        } catch (java.io.IOException writeFailed) {
            // A watermark that could not be written means the review will be offered again — visible and
            // harmless. Losing the session over it would not be.
            System.err.println("[manual-search] review watermark not persisted: " + writeFailed.getMessage());
        }
    }

    /** The material of this project as it stands on disk right now. */
    private com.aresstack.askai.research.review.SourceCorpusRevision currentSourceCorpusRevision() {
        if (productiveResources == null || productiveResources.isClosed()) {
            return com.aresstack.askai.research.review.SourceCorpusRevision.EMPTY;
        }
        try {
            return com.aresstack.askai.research.review.SourceCorpusRevision.of(
                    productiveResources.getProjectContext().getSourceRepository()
                            .find(com.aresstack.askai.research.sources.SourceQuery.all()));
        } catch (RuntimeException unreadable) {
            return com.aresstack.askai.research.review.SourceCorpusRevision.EMPTY;
        }
    }

    /**
     * Whether — and how — the post-search review is offered. Derived from the persisted sources and the
     * persisted watermark, so it is the same answer after a restart, after a failure and after a cancel.
     */
    public com.aresstack.askai.research.review.PostSearchReviewStatus postSearchReviewStatus() {
        return reviewLedger().statusFor(currentSourceCorpusRevision(), reviewInProgressOn);
    }

    /** A retry says so: offering "Neue Quellen auswerten" again would hide that the last attempt failed. */
    private String reviewLabel(boolean retry) {
        if (playbook.isGerman()) {
            return retry ? "Auswertung erneut versuchen" : "Neue Quellen auswerten";
        }
        return retry ? "Try the evaluation again" : "Review new sources";
    }

    private String reviewExplanation(boolean retry) {
        if (playbook.isGerman()) {
            return retry
                    ? "Die letzte Auswertung dieser Quellen ist fehlgeschlagen — noch einmal versuchen"
                    : "Die neuen Quellen kurz sichten und zusammenfassen lassen";
        }
        return retry
                ? "The last evaluation of these sources failed — try it again"
                : "Have the agent skim and summarize the new sources";
    }

    /**
     * EXPLICIT user action (issue #29): let the TeamAgent review the accepted sources (summary; suggestion
     * refresh stays scoping-only in the runtime). Runs as a service command — asynchronous AFTER the explicit
     * request, bracketed by the same review_started/review_finished lifecycle as before.
     */
    /**
     * A review ended: record WHAT it means for the project. Only a successful review moves the watermark;
     * a failed or cancelled one records the material it failed on, so the action comes back as a retry
     * instead of disappearing with the sources still unread.
     */
    private void settleReview(com.aresstack.askai.research.domain.search.PostSearchReviewOutcome outcome) {
        com.aresstack.askai.research.review.SourceCorpusRevision target = reviewInProgressOn;
        reviewInProgressOn = null;
        if (target == null) {
            return; // no review of ours was running
        }
        System.err.println("[manual-search] review settled outcome=" + outcome + " target=" + target);
        updateReviewLedger(outcome.isSuccess()
                ? reviewLedger().reviewed(target)
                : reviewLedger().failed(target));
        fireStateChanged();
    }

    public void requestPostSearchReview() {
        if (handle == null || disposed
                || (productiveResources != null && productiveResources.isClosed())) {
            return;
        }
        // Pin the material NOW: whatever the review reports later is a statement about exactly these
        // sources, not about whatever has arrived by the time it answers. The pin travels WITH the
        // request, so the agent reads the same set the ledger will mark reviewed.
        com.aresstack.askai.research.review.SourceCorpusRevision target = currentSourceCorpusRevision();
        reviewInProgressOn = target;
        String reviewRequestId = "review-" + java.util.UUID.randomUUID();
        activeManualSearchRequestId = reviewRequestId; // the review_* events correlate against this id
        backend.submitServiceCommand(handle,
                com.aresstack.askai.research.search.ResearchServiceCommandWire
                        .reviewSources(reviewRequestId, target.getLatestCapturedAt()));
    }

    /** End the post-search thinking bubble + release the composer (red send button), if one is in flight. */
    private void finishPostSearchThinking(String summary) {
        if (!postSearchSummaryInFlight) {
            return;
        }
        postSearchSummaryInFlight = false;
        if (postSearchThinkingId != null && sink != null) {
            try {
                sink.finishThinking(postSearchThinkingId, summary == null ? "" : summary);
            } catch (RuntimeException bubbleAlreadyGone) {
                // The transcript row may already be gone (cleared transcript, superseded id). OUR
                // state must clear regardless — a throw here once wedged the bubble and the red
                // Stop button forever, because the callers' release lines never ran.
            }
        }
        postSearchThinkingId = null;
    }

    /**
     * A user web search has TERMINATED (completed/failed): stop the host-owned Playwright browser runtime so
     * it never lingers open — the same lifecycle the autonomous run gets on RUN_OUTCOME. It is only called on
     * terminal events (a CAPTCHA/challenge wait emits {@code progress}, never {@code completed}/{@code failed}),
     * so an in-flight manual challenge is never cut off.
     */
    private void stopManualSearchBrowser() {
        if (productiveResources != null) {
            // Breadcrumb: a browser that stays open after 'completed' means this line never printed
            // (event lost) or stopBrowserPhase failed right after it (stack trace follows).
            System.err.println("[manual-search] host stopping browser phase (terminal event)");
            productiveResources.stopBrowserPhase();
        }
    }

    /**
     * The single source of truth for the scoping-approval gate: returns the concrete blocking reason, or
     * {@code null} when the action is legal. STRUCTURAL reasons only — a productive session that is still
     * open, no foreground agent turn in flight, and a state machine that allows SUBMIT_SCOPE right now.
     * Nothing about the CONTENT of the scope may appear here.
     */
    private ScopingApprovalOutcome scopingApprovalBlocker() {
        if (disposed || productiveResources == null || productiveResources.isClosed() || handle == null) {
            return ScopingApprovalOutcome.SESSION_INACTIVE;
        }
        if (agentTurnInFlight) {
            return ScopingApprovalOutcome.BUSY; // a foreground agent turn is in flight
        }
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento =
                productiveResources.currentState();
        if (!com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING.equals(memento.getPhaseId())
                || !currentAllowedCommands().contains(ResearchCommandType.SUBMIT_SCOPE)) {
            return ScopingApprovalOutcome.WRONG_PHASE;
        }
        // PR 07 (Q24): exactly two STRUCTURAL content cases block — a concept without first-level cards
        // and an empty mission. An assistant's opinion about completeness still never blocks.
        String structural = com.aresstack.askai.research.book.ConceptFreezeHook.submitBlocker(phase1Source());
        if (structural != null) {
            lastScopingRefusal = structural;
            return ScopingApprovalOutcome.CONCEPT_INCOMPLETE;
        }
        return null; // ready
    }

    private boolean hasNonBlankBrief() {
        com.aresstack.askai.research.store.FileResearchBriefStore store = researchBriefStore();
        return store != null && !store.effectiveContent().trim().isEmpty();
    }

    /** Make a rejected scoping approval VISIBLE (never a silent no-op), with a concrete plain-language reason. */
    private void surfaceScopingApprovalProblem(final ScopingApprovalOutcome outcome) {
        if (sink == null) {
            return;
        }
        final String message = scopingApprovalProblemText(outcome);
        uiExecutor.execute(new Runnable() {
            public void run() {
                sink.showProblem(publish("scope-approve-" + outcome), message);
            }
        });
    }

    static final String MISSING_LENGTH_QUESTION = "The concept names no book length, so the outline gets no word "
            + "budget and the book can come out much longer or shorter than intended. Name it in the mission, for "
            + "example "
            + "\"Umfang 20 bis 30 Seiten\".\n\nApprove without a length anyway?";

    /**
     * Repair plan step 1 (Angelo, 2026-11-21: warn, approval still possible): when neither the scope nor the
     * mission names a book length, the approval asks once; OK goes on, Cancel dispatches nothing. Without a
     * display (tests, headless hosts that set no confirmation) it only logs and goes on.
     */
    private boolean confirmMissingLength() {
        String hint;
        try {
            hint = currentLengthHint();
        } catch (RuntimeException unreadable) {
            return true;
        }
        if (!com.aresstack.askai.research.book.ConceptLengthHint.isMissing(hint)) {
            return true;
        }
        scopeApproveDiag("no book length: " + hint);
        if (resubmitConfirmationIsDefault && java.awt.GraphicsEnvironment.isHeadless()) {
            return true;
        }
        String detail = hint.startsWith("No book length: the mission names") ? hint + "\n\n" : "";
        return resubmitConfirmation.confirm(detail + MISSING_LENGTH_QUESTION);
    }

    /** PR 12: asks the user before a re-submit keeps accepted sources out; {@code true} = go on. */
    public interface ResubmitConfirmation {
        boolean confirm(String message);
    }

    private volatile boolean resubmitConfirmationIsDefault = true;

    private volatile ResubmitConfirmation resubmitConfirmation = new ResubmitConfirmation() {
        public boolean confirm(final String message) {
            final boolean[] yes = {false};
            onUiAndWait(new Runnable() {
                public void run() {
                    yes[0] = javax.swing.JOptionPane.showConfirmDialog(null, message, "Submit concept",
                            javax.swing.JOptionPane.OK_CANCEL_OPTION, javax.swing.JOptionPane.WARNING_MESSAGE)
                            == javax.swing.JOptionPane.OK_OPTION;
                }
            });
            return yes[0];
        }
    };

    /** Test and host seam for the re-submit confirmation. */
    public void setResubmitConfirmation(ResubmitConfirmation confirmation) {
        if (confirmation != null) {
            this.resubmitConfirmation = confirmation;
            this.resubmitConfirmationIsDefault = false;
        }
    }

    /**
     * PR 12 (D4): when the new record's typed entries hit accepted sources the previous record did not,
     * submit-scope names them and asks; Cancel dispatches nothing. The first submit has no previous
     * record, so the sources it hits are compared against an empty one.
     */
    private boolean confirmNewlyHitSources(java.util.List<String> pendingTerms) {
        com.aresstack.askai.research.domain.scope.TypedBlacklist previous =
                com.aresstack.askai.research.domain.scope.TypedBlacklist.empty();
        try {
            com.aresstack.askai.research.book.FrozenConcept frozen = frozenConcept();
            if (frozen != null) {
                previous = com.aresstack.askai.research.domain.scope.TypedBlacklist.of(frozen.getPin().getBlacklist());
            }
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            // the transition engine refuses a corrupt record on its own; nothing to compare here
        }
        if (productiveResources == null || productiveResources.getRepository() == null) {
            return true;
        }
        java.util.List<com.aresstack.askai.research.sources.ResearchSourceRecord> fresh =
                com.aresstack.askai.research.book.BlacklistSourceMatches.newlyHit(previous,
                        nextTypedBlacklist(pendingTerms),
                        productiveResources.getRepository().find(
                                com.aresstack.askai.research.sources.SourceQuery.all()));
        if (fresh.isEmpty()) {
            return true;
        }
        StringBuilder message = new StringBuilder("The blacklist of this concept newly matches ").append(fresh.size())
                .append(fresh.size() == 1 ? " accepted source" : " accepted sources")
                .append(". It becomes part of the Phase-1 record that outline generation and the evidence packs use:");
        for (com.aresstack.askai.research.sources.ResearchSourceRecord record : fresh) {
            message.append("\n- ").append(com.aresstack.askai.research.book.BlacklistSourceMatches.describe(record));
        }
        message.append("\n\nSubmit the concept anyway?");
        return resubmitConfirmation.confirm(message.toString());
    }

    /** The typed blacklist the submit records: the draft's typed entries and the pending exclusion-card terms. */
    private com.aresstack.askai.research.domain.scope.TypedBlacklist nextTypedBlacklist(
            java.util.List<String> pendingTerms) {
        if (pendingTerms == null || pendingTerms.isEmpty()) {
            return com.aresstack.askai.research.domain.scope.TypedBlacklist.of(currentScopeDraft());
        }
        java.util.List<String> entries =
                new java.util.ArrayList<String>(currentScopeDraft().getExclusions());
        entries.addAll(pendingTerms);
        return com.aresstack.askai.research.domain.scope.TypedBlacklist.of(entries);
    }

    /** The last structural or hook refusal of submit-scope, shown with CONCEPT_INCOMPLETE/TRANSITION_REJECTED. */
    private volatile String lastScopingRefusal = "";

    private String scopingApprovalProblemText(ScopingApprovalOutcome outcome) {
        String reason;
        switch (outcome) {
            case BUSY:
                reason = "The assistant is still answering. Wait a moment.";
                break;
            case MISSING_BRIEF:
                reason = "There is no research question yet.";
                break;
            case WRONG_PHASE:
                reason = "Concept cannot be submitted in this phase.";
                break;
            case APPROVAL_FAILED:
                reason = "The concept could not be approved.";
                break;
            case CONCEPT_INCOMPLETE:
            case TRANSITION_REJECTED:
                reason = lastScopingRefusal == null || lastScopingRefusal.isEmpty()
                        ? "The phase change was refused." : lastScopingRefusal;
                break;
            case SESSION_INACTIVE:
                reason = "The session is not active.";
                break;
            case USER_CANCELLED:
                reason = "You cancelled it.";
                break;
            default:
                reason = "Unknown reason.";
                break;
        }
        return "Concept not submitted: " + reason;
    }

    /** Compact, non-sensitive trace of the scoping-approval click path (runWithDevPlugins console). */
    private static void scopeApproveDiag(String message) {
        System.err.println("[scope-approve] " + message);
    }

    /**
     * D1: Stop never changes the state. It cancels the agent turn in flight (and the bot's post-search
     * review); the phase stays where it is, so Finish and every editor stay available. No user surface
     * dispatches {@code PAUSE} or {@code CANCEL} any more; the graph keeps both edges.
     */
    public void stopAgentTurn() {
        if (postSearchSummaryInFlight) {
            // The bot's post-search review is the turn in flight. It runs inside the manual-search operation,
            // so cancelling THAT aborts the review's model call (via the runtime @Cancel → cancelInFlight).
            // Release the composer immediately; the runtime still emits review_finished to settle tracking.
            cancelManualWebSearch();
            finishPostSearchThinking("");
            setAgentTurnInFlight(false);
            return;
        }
        setAgentTurnInFlight(false);
        if (productiveResources == null || handle == null) {
            return; // the fake backend's cancel would dispatch CANCEL: Stop leaves it alone
        }
        // Off the EDT: writing to a busy agent's transport must never freeze the UI.
        final ResearchSessionHandle cancelHandle = handle;
        Thread canceller = new Thread(new Runnable() {
            public void run() {
                try {
                    backend.cancel(cancelHandle);
                } catch (RuntimeException ignored) {
                }
            }
        }, "research-turn-cancel");
        canceller.setDaemon(true);
        canceller.start();
    }

    public boolean canDispatch(ResearchCommandType type) {
        return handle != null && currentAllowedCommands().contains(type);
    }

    /** The live allowed set — productive mode reads the authoritative resources state directly. */
    public java.util.Set<ResearchCommandType> currentAllowedCommands() {
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento =
                productiveResources != null ? productiveResources.currentState() : state;
        return stateFactory.restore(memento).getCurrentState().getAllowedCommands();
    }

    private ResearchCommandType firstAllowedWithPrefix(String prefix) {
        for (ResearchCommandType type : currentAllowedCommands()) {
            if (type.name().startsWith(prefix)) {
                return type;
            }
        }
        return null;
    }

    // ------------------------------------------------------------------ event intake (backend thread → UI)

    @Override
    public void onEvent(final ResearchBackendEvent event) {
        if (disposed || !started || !request.getSessionId().equals(event.getSessionId())) {
            return;
        }
        if (event.getType() == com.aresstack.askai.research.backend.ResearchBackendEventType
                .PROBE_GENERATION) {
            // Z3b-3: an INTERNAL transport response — deliver it RIGHT HERE on the backend
            // callback thread. The waiting generator blocks synchronously on its queue; routing
            // this through the uiExecutor would deadlock a sweep that (wrongly) runs on the EDT
            // into its full timeout. Nothing about this payload is UI.
            com.aresstack.askai.research.scope.BackendScopeProbeGenerator current =
                    activeProbeGenerator;
            if (current != null) {
                current.deliver(event.getTitle(), event.getText());
            }
            return; // no UI bookkeeping — the payload never renders anywhere
        }
        if (event.getType() == com.aresstack.askai.research.backend.ResearchBackendEventType.QUERY_PLAN) {
            // Plan PR 14: the concept query plan — backend thread, the plan builder waits for it off the EDT.
            com.aresstack.askai.research.plan.BackendQueryPlanner planner = queryPlanner;
            if (planner != null) {
                planner.deliver(event.getTitle(), event.getText());
            }
            return;
        }
        if (event.getType() == com.aresstack.askai.research.backend.ResearchBackendEventType
                .ADVICE_DECISION) {
            // Z4b: same internal transport rule as PROBE_GENERATION — backend thread, never EDT.
            com.aresstack.askai.research.scope.BackendScopeAdviceChooser chooser =
                    activeAdviceChooser;
            if (chooser != null) {
                chooser.deliver(event.getTitle(), event.getText());
            }
            return;
        }
        uiExecutor.execute(new Runnable() {
            public void run() {
                applyEvent(event);
            }
        });
    }

    private void applyEvent(ResearchBackendEvent event) {
        if (disposed || !started || !request.getSessionId().equals(event.getSessionId())) {
            return;
        }
        if (event.getSequenceNumber() <= lastSequence) {
            return; // stale or duplicate delivery
        }
        lastSequence = event.getSequenceNumber();
        revision = event.getRevision();
        switch (event.getType()) {
            case SESSION_STATE_CHANGED:
                if (event.getStateMemento() != null) {
                    state = event.getStateMemento(); // the exact live truth: phase/state/continuation/approvalId
                }
                String stateId = state.getStateId();
                if (!com.aresstack.askai.research.state.oo.ResearchStateIds.BLOCKED.equals(stateId)
                        && !com.aresstack.askai.research.state.oo.ResearchStateIds.FAILED.equals(stateId)) {
                    problemMessage = "";
                }
                break;
            case APPROVAL_REQUESTED:
                // The pending approval id already lives in the memento; this only drives the chat approval bubble.
                sink.requestApproval(publish(event.getApprovalId()), event.getText());
                break;
            case ACTIVITY:
                applyActivity(event);
                break;
            case USER_MESSAGE:
                sink.appendUserMessage(publish(event.getEventId()), event.getText());
                break;
            case COMPLETED:
                // The technical turn terminal is INVISIBLE (point 9): it only frees the composer and
                // closes a still-open progress card. The user-facing message is the RUN_OUTCOME card.
                setAgentTurnInFlight(false);
                // Always route through the sink so the composer re-reads its availability, even when no
                // progress card exists (the sink refresh runs also for unknown activity ids).
                sink.completeToolActivity(currentRunActivityId != null
                        ? currentRunActivityId : "research-turn", "");
                currentRunActivityId = null;
                break;
            case ASSISTANT_MESSAGE:
                // If the bot's post-search summary is what is arriving, collapse the thinking bubble first so
                // the summary renders as the assistant turn and the composer is released.
                if (postSearchSummaryInFlight) {
                    System.err.println("[manual-search] host assistant summary received requestId="
                            + activeManualSearchRequestId);
                }
                finishPostSearchThinking("");
                sink.appendAssistantMessage(publish(event.getEventId()), event.getText());
                break;
            case RUN_LOG:
                applyRunLog(event);
                break;
            case RUN_PROGRESS:
                applyRunProgress(event);
                break;
            case RUN_OUTCOME:
                applyRunOutcome(event);
                // The research/browsing run ended: stop the browser phase (async, off-EDT) but keep the
                // TeamAgent alive; a later research run lazily starts a fresh browser generation.
                if (productiveResources != null) {
                    productiveResources.stopBrowserPhase();
                }
                break;
            case USER_ATTENTION:
                applyUserAttention(event);
                break;
            case GREETING_DONE:
                startScopingOnFirstMessage();
                break;
            case SCOPE_UPDATE:
                applyScopeUpdate(event.getText());
                break;
            case SCOPE_UPDATE_REJECTED:
                // The answer is fine, the scope proposal was not: say so instead of leaving the user to
                // believe a change was recorded.
                technicalLog("scope update -> REJECTED (runtime validation): " + event.getText());
                reportScopeProblem("Der Rechercheumfang wurde NICHT aktualisiert (fehlerhafter Vorschlag: "
                        + event.getText() + "). Die Antwort selbst bleibt gültig.");
                break;
            case SCOPING_PROJECTION:
                // Display-only support content for the scoping workspace: keep only the LATEST projection
                // (a later turn replaces it — the chat keeps every turn, this panel shows the current state).
                // It moves nothing and writes no artifact; fireStateChanged() lets the workspace re-read it.
                latestScopingProjection = mergeOfferedTags(event.getScopingProjection());
                persistScopingProjection(latestScopingProjection); // survive a restart (display-only working state)
                finishPostSearchThinking(""); // refreshed suggestions are the last step of the summary
                break;
            case RESEARCH_BRIEF:
                // The phase artifact: persist the brief to its working copy (one path, off the EDT). No
                // approval revision, no phase transition — the "Fragestellung" view re-reads the store.
                persistResearchBrief(event.getTitle(), event.getText());
                break;
            case MANUAL_SEARCH:
                // A USER-triggered web search lifecycle: a transient activity only — no phase, no state change.
                applyManualSearch(event);
                break;
            case PROBE_GENERATION:
                // Handled directly on the backend callback thread in onEvent (a blocked sweep
                // waits on it) — nothing to do on the UI side.
                break;
            case BLOCKED:
            case ERROR:
                setAgentTurnInFlight(false); // a failed turn must not wedge the composer
                finishPostSearchThinking(""); // never leave the post-search bubble/red send button stuck
                problemMessage = event.getPublicMessage();
                // Show the WHY, not just the what: the technical detail (exception phase + reason,
                // never secrets) is the only way anyone can act on a start failure.
                String detail = event.getTechnicalDetail();
                sink.showProblem(publish(event.getEventId()), detail == null || detail.isEmpty()
                        ? event.getPublicMessage()
                        : event.getPublicMessage() + "\n" + detail);
                break;
            default:
                break; // SOURCE_ADDED/FINDING_ADDED/OUTLINE_CHANGED/PROBLEM_REPORTED handled by artifact views
        }
        fireStateChanged(); // the State visualization re-reads the domain snapshot
    }

    // ------------------------------------------------------------------ state visualization support

    /** The latest scoping assistant projection (search suggestions), or {@code null} if none yet. */
    public com.aresstack.askai.research.backend.ScopingAssistantUpdate latestScopingProjection() {
        return latestScopingProjection;
    }

    /** File-backed store of the latest scoping projection so the yellow tags survive a restart. Lazy; null in the clickdummy. */
    private com.aresstack.askai.research.store.FileScopingProjectionStore scopingProjectionStore;

    /** The per-project store for the latest scoping projection (yellow suggestion tags); {@code null} in the clickdummy. */
    private synchronized com.aresstack.askai.research.store.FileScopingProjectionStore scopingProjectionStore() {
        if (scopingProjectionStore == null && productiveResources != null && !productiveResources.isClosed()) {
            java.io.File projectDir = productiveResources.getProjectContext().getProjectDirectory();
            scopingProjectionStore = new com.aresstack.askai.research.store.FileScopingProjectionStore(
                    new java.io.File(projectDir, "scoping"));
        }
        return scopingProjectionStore;
    }

    /**
     * Restore the persisted scoping projection (yellow tags) after a restart — the transcript comes back from
     * history but this display-only state was previously in-memory only. Only fills a still-empty projection so
     * a live one is never clobbered; already-searched suggestions are filtered by {@link #wasManuallySearched}.
     */
    private void persistScopingProjection(
            com.aresstack.askai.research.backend.ScopingAssistantUpdate projection) {
        com.aresstack.askai.research.store.FileScopingProjectionStore store = scopingProjectionStore();
        if (store != null && projection != null) {
            store.save(projection);
        }
    }

    /** Persists the orientation list next to the projection, so a restart keeps the offered themes in front. */
    private void persistOrientationOffer(
            java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion> orientation) {
        com.aresstack.askai.research.store.FileScopingProjectionStore store = scopingProjectionStore();
        if (store != null) {
            store.saveOrientation(orientation);
        }
    }

    private void restoreScopingProjection() {
        com.aresstack.askai.research.store.FileScopingProjectionStore store = scopingProjectionStore();
        if (store == null) {
            return;
        }
        if (orientationOffer.isEmpty()) {
            // The orientation list outlives a restart like the tags: the first review after it must still put
            // the offered themes that have not run yet in front of its own suggestions.
            orientationOffer = store.loadOrientation();
        }
        if (latestScopingProjection != null) {
            return;
        }
        com.aresstack.askai.research.backend.ScopingAssistantUpdate restored = store.load();
        if (restored != null) {
            latestScopingProjection = restored;
            fireStateChanged(); // let a mounted scoping accessory re-read + render the tags
        }
    }

    /**
     * The file-backed research brief store bound to this session's project directory — the SINGLE source of
     * truth for the brief. {@code null} in the in-memory clickdummy. The "Fragestellung" view reads it.
     */
    public synchronized com.aresstack.askai.research.store.FileResearchBriefStore researchBriefStore() {
        if (researchBriefStore == null && productiveResources != null && !productiveResources.isClosed()) {
            java.io.File projectDir = productiveResources.getProjectContext().getProjectDirectory();
            researchBriefStore = new com.aresstack.askai.research.store.FileResearchBriefStore(
                    new java.io.File(projectDir, "brief"));
        }
        return researchBriefStore;
    }

    /** The blacklist truth for DISPLAY (tree editor dims suppressed cards subtree-deep). */
    public java.util.List<String> blacklistTermsForDisplay() {
        return currentBlacklistTerms();
    }

    /**
     * One technical-log line for a TREE-EDITOR gesture (ratified D4): the USER_UI origin
     * stays distinguishable — a mouse gesture must never read like an agent tool call.
     */
    public void logConceptUiAction(String line) {
        technicalLog("concept USER_UI -> " + line);
    }

    /**
     * The session's ONE Konzeptpapier branch-edit service (shared with the agent MCP tools — the
     * handle registry lives in it), or {@code null} in the in-memory clickdummy. The Konzept tab
     * and the mindmap overlay render from its atomic snapshots.
     */
    public com.aresstack.askai.research.concept.ConceptBranchService conceptBranchService() {
        com.aresstack.askai.research.concept.ConceptBranchService service =
                productiveResources == null || productiveResources.isClosed()
                        ? null : productiveResources.conceptBranchService();
        wireConceptIdentity(service);
        return service;
    }

    /** The service instance the identity observers are already wired to (idempotent wiring). */
    private volatile com.aresstack.askai.research.concept.ConceptBranchService wiredConceptService;

    /**
     * Wire the identity observers once per service instance: recovery/migration diagnostics go
     * to the technical log, and every transient boundary (raw save, restore, degraded restore)
     * discards conflicts/plans and runs the eager blacklist reconciliation (V3 §8a steps 3-5).
     */
    private void wireConceptIdentity(
            final com.aresstack.askai.research.concept.ConceptBranchService service) {
        if (service == null || service == wiredConceptService) {
            return;
        }
        wiredConceptService = service;
        service.setDiagnosticSink(
                new com.aresstack.askai.research.concept.ConceptBranchService.DiagnosticSink() {
                    public void line(String line) {
                        technicalLog(line);
                    }
                });
        service.setLifecycleListener(
                new com.aresstack.askai.research.concept.ConceptBranchService
                        .LifecycleListener() {
                    public void onTransientBoundary(String reason, String newEpoch) {
                        discardTransientsAndReconcile(reason, newEpoch);
                    }
                });
        // the concept's title: the one the mission quotes, as every later phase already reads it (FrozenConcept)
        service.setTitleSource(new com.aresstack.askai.research.concept.ConceptBranchService.TitleSource() {
            public String title() {
                String mission = currentMission();
                return mission == null ? null
                        : com.aresstack.askai.research.plan.ConceptPlanNodes.quotedTitle(mission);
            }
        });
    }

    /**
     * V3 §8a steps 3-5, fired INSIDE the service's commit lock: every conflict (open AND
     * candidate) dies with the boundary — never revived from history; then fence/UI republish;
     * then the deterministic reconciliation derives fresh CANDIDATES from the new head (silent
     * bookkeeping — a candidate becomes answerable only through a future visible question).
     */
    private void discardTransientsAndReconcile(String reason, String newEpoch) {
        int discarded;
        java.util.List<String> discardedOpenLabels = new java.util.ArrayList<String>();
        synchronized (conceptConflicts) {
            discarded = conceptConflicts.size();
            for (ConceptConflictRef ref : conceptConflicts.values()) {
                if (ref.open) {
                    discardedOpenLabels.add(ref.label);
                }
            }
            conceptConflicts.clear();
        }
        if (discarded > 0) {
            technicalLog("concept identity -> " + discarded
                    + " transient conflict(s) discarded (" + reason + ")");
        }
        if (!discardedOpenLabels.isEmpty()) {
            // The transcript still shows the old removal question — a bare "Ja." afterwards
            // must never reach the model (which once claimed a deletion over an unchanged
            // concept). The tombstone arms exactly ONE deterministic host answer.
            staleDecisionTombstone = joined(discardedOpenLabels);
            technicalLog("concept identity -> stale decision tombstone armed for \""
                    + staleDecisionTombstone + "\"");
        }
        publishScopeFence();
        fireStateChanged();
        reconcileBlacklistAgainstConcept(reason);
    }

    /**
     * Eager reconciliation after a boundary: every EXCLUSION IDENTITY lands in exactly one
     * category (the live gate saw label AND facet id counted separately — "2 gone, 2 leaf
     * candidates" for one gone term and one present leaf, with a DUPLICATE candidate
     * registered). Deterministic host bookkeeping, never a question, never an armed intercept.
     */
    private void reconcileBlacklistAgainstConcept(String reason) {
        final com.aresstack.askai.research.concept.ConceptBranchService service =
                wiredConceptService;
        if (service == null || service.isFailClosed()) {
            return;
        }
        String summary = com.aresstack.askai.research.concept.ConceptBlacklistReconciler
                .reconcile(service, exclusionIdentities(),
                        new com.aresstack.askai.research.concept.ConceptBlacklistReconciler
                                .CandidateRegistrar() {
                            public void candidate(String exclusionId, String label,
                                                  String nodeId) {
                                conceptConflicts.put(
                                        "conflict-" + conflictIds.incrementAndGet(),
                                        new ConceptConflictRef(service.currentEpoch(), nodeId,
                                                service.snapshot().getWorkingRevision(),
                                                label, false));
                            }
                        });
        technicalLog("concept identity -> reconciliation after " + reason + ": " + summary);
    }

    /**
     * One entry per exclusion IDENTITY: every excluded facet contributes id→label (both match
     * the same entry during reconciliation), plain exclusion strings only when no facet
     * already covers them case-insensitively.
     */
    private java.util.LinkedHashMap<String, String> exclusionIdentities() {
        java.util.LinkedHashMap<String, String> exclusions =
                new java.util.LinkedHashMap<String, String>();
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        if (coordinator == null || !coordinator.isUsable()) {
            return exclusions;
        }
        com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft = coordinator.current();
        for (com.aresstack.askai.research.domain.scope.ScopeFacet facet
                : draft.excludedFacets()) {
            exclusions.put(facet.getFacetId(), facet.getLabel());
        }
        for (String term : draft.getExclusions()) {
            String candidate = term == null ? "" : term.trim();
            if (candidate.isEmpty()) {
                continue;
            }
            boolean covered = false;
            for (java.util.Map.Entry<String, String> known : exclusions.entrySet()) {
                if (candidate.equalsIgnoreCase(known.getKey())
                        || candidate.equalsIgnoreCase(known.getValue())) {
                    covered = true;
                    break;
                }
            }
            if (!covered) {
                exclusions.put(candidate, candidate);
            }
        }
        return exclusions;
    }

    private static String joined(java.util.List<String> labels) {
        StringBuilder sb = new StringBuilder();
        for (String label : labels) {
            sb.append(sb.length() > 0 ? ", " : "").append(label);
        }
        return sb.toString();
    }

    /**
     * Persist the research brief to its working copy, OFF the EDT, and refresh the view only when it actually
     * changed (no duplicate write/revision for an identical brief). This is the ONLY brief persistence path;
     * the brief is never mirrored into a session field as an alternative source of truth. No approval, no
     * transition.
     */
    private void persistResearchBrief(final String phaseId, final String markdown) {
        final com.aresstack.askai.research.store.FileResearchBriefStore store = researchBriefStore();
        if (store == null || markdown == null || markdown.trim().isEmpty()) {
            return;
        }
        briefWriteExecutor.execute(new Runnable() {
            public void run() {
                boolean changed;
                try {
                    changed = store.updateWorkingCopy(markdown, System.currentTimeMillis());
                } catch (RuntimeException persistFailed) {
                    return; // a brief write failure must never crash the session or the run
                }
                com.aresstack.askai.research.visualize.VisualizerDiagnostics.log(
                        "briefChanged changed=" + changed + " briefChars=" + markdown.length());
                if (changed) {
                    // Refresh the Fragestellung view. Issue #29: a brief write is CORE persistence and has
                    // NO visualization side effect anymore — the existing visualization merely becomes
                    // stale (visible in the tab); regeneration is the user's explicit button action.
                    uiExecutor.execute(new Runnable() {
                        public void run() {
                            fireStateChanged();
                        }
                    });
                }
            }
        });
    }

    /** The latest derived visualization of an artifact, or {@code null} until one has been produced. */
    public com.aresstack.askai.research.visualize.VisualizationProjection latestVisualization() {
        return latestVisualization;
    }

    /** The visualization lifecycle status (never-ran / preparing / running / diagram / none / failed). */
    public com.aresstack.askai.research.visualize.VisualizationStatus visualizationStatus() {
        return visualizationStatus;
    }

    /** File-backed store of the persisted visualization (survives a restart). Lazy; null in the clickdummy. */
    private com.aresstack.askai.research.store.FileVisualizationStore visualizationStore;

    private synchronized com.aresstack.askai.research.store.FileVisualizationStore visualizationStore() {
        if (visualizationStore == null && productiveResources != null && !productiveResources.isClosed()) {
            java.io.File projectDir = productiveResources.getProjectContext().getProjectDirectory();
            visualizationStore = new com.aresstack.askai.research.store.FileVisualizationStore(
                    new java.io.File(projectDir, "visualization"));
        }
        return visualizationStore;
    }

    /**
     * Restore the PERSISTED visualization on session start (issue #29): opening the tab shows the last
     * generated diagram (possibly marked stale) — it never regenerates. Only fills a still-empty projection.
     */
    private void restorePersistedVisualization() {
        if (latestVisualization != null) {
            return;
        }
        com.aresstack.askai.research.store.FileVisualizationStore store = visualizationStore();
        if (store == null) {
            return;
        }
        com.aresstack.askai.research.visualize.VisualizationProjection restored = store.load();
        if (restored != null) {
            latestVisualization = restored;
            visualizationStatus = restored.getResult().isPresent()
                    ? com.aresstack.askai.research.visualize.VisualizationStatus.HAS_DIAGRAM
                    : com.aresstack.askai.research.visualize.VisualizationStatus.NONE_DECIDED;
        }
    }

    /**
     * EXPLICIT user action (issue #29): generate/regenerate the DERIVED visualization from the CURRENT brief.
     * The only path that invokes the visualization model — neither a brief write nor opening the tab does.
     * Reads the brief and schedules off the EDT; the tab re-renders through the normal state listeners.
     */
    public void requestVisualization() {
        final com.aresstack.askai.research.store.FileResearchBriefStore store = researchBriefStore();
        if (store == null) {
            return; // clickdummy: no brief, nothing to visualize
        }
        final String phaseId = productiveResources == null
                ? state.getPhaseId() : productiveResources.currentState().getPhaseId();
        briefWriteExecutor.execute(new Runnable() {
            public void run() {
                String markdown;
                try {
                    markdown = store.effectiveContent();
                } catch (RuntimeException unreadable) {
                    markdown = "";
                }
                if (markdown == null || markdown.trim().isEmpty()) {
                    // Nothing to visualize yet: an honest NONE, never a model call on an empty brief.
                    visualizationStatus =
                            com.aresstack.askai.research.visualize.VisualizationStatus.NONE_DECIDED;
                    uiExecutor.execute(new Runnable() {
                        public void run() {
                            fireStateChanged();
                        }
                    });
                    return;
                }
                scheduleVisualization(phaseId, markdown);
            }
        });
    }

    /**
     * Whether the current visualization is STALE: the brief changed since it was generated. Cheap hash
     * comparison against the persisted brief — never a recomputation (issue #29).
     */
    public boolean visualizationStale() {
        com.aresstack.askai.research.visualize.VisualizationProjection current = latestVisualization;
        if (current == null) {
            return false; // nothing generated yet — the tab shows the explicit not-generated state instead
        }
        com.aresstack.askai.research.store.FileResearchBriefStore store = researchBriefStore();
        if (store == null) {
            return false;
        }
        try {
            String effective = store.effectiveContent();
            if (effective == null || effective.trim().isEmpty()) {
                return false; // no brief content — nothing the visualization could be stale against
            }
            // The SAME hash the visualizer stamps on its projection (ArtifactSnapshot.getContentHash()).
            String briefHash = new com.aresstack.askai.research.visualize.ArtifactSnapshot(
                    "research-brief", effective, "").getContentHash();
            return !briefHash.equals(current.getSourceContentHash());
        } catch (RuntimeException unreadable) {
            return false;
        }
    }

    // ------------------------------------------------------------------ derived actions (issue #33)

    /**
     * THE one implementation of the explicit derived-action commands (issue #33): the UI buttons and the
     * internal service-MCP endpoint both delegate here — same use case, two adapters. Never offered to the
     * TeamAgent (its research-control endpoint has no such tools).
     */
    private final ResearchDerivedActions derivedActions = new ResearchDerivedActions() {
        public ActionOutcome reviewSources() {
            if (handle == null || disposed
                    || (productiveResources != null && productiveResources.isClosed())) {
                return ActionOutcome.rejected("the research session is not active");
            }
            requestPostSearchReview();
            return ActionOutcome.accepted("review requested (review_started/review_finished bracket follows)");
        }

        public ActionOutcome checkScope() {
            String result = requestScopeCheck();
            return result.startsWith("handled: ")
                    ? ActionOutcome.accepted(result.substring("handled: ".length()))
                    : ActionOutcome.rejected(result.startsWith("rejected: ")
                            ? result.substring("rejected: ".length()) : result);
        }

        public ActionOutcome generateVisualization() {
            if (researchBriefStore() == null) {
                return ActionOutcome.rejected("no productive research project (no brief store)");
            }
            requestVisualization();
            return ActionOutcome.accepted("visualization generation scheduled from the current brief");
        }

        public ActionOutcome generateOutline() {
            // Plan PR 22: the button, executeCommand and the bot's run_command all run the concept-seeded
            // generation; it refuses itself outside outline/running and while another outline job runs.
            com.aresstack.askai.research.host.OutlineGeneration generation = outlineGeneration();
            if (generation == null) {
                return ActionOutcome.rejected(
                        "knowledge capability unavailable (no embedding world for this session)");
            }
            String refusal = generation.start();
            return refusal == null
                    ? ActionOutcome.accepted("outline generation started (progress in the outline drawer)")
                    : ActionOutcome.rejected(refusal);
        }
    };

    /**
     * The research view ON the conversation: which phase a message belongs to, plus the phase outcomes. It
     * holds NO message text — the host's chat record is the single truth for that (see
     * {@link #describeChatHistory(boolean)}). Loaded from the project directory, so the attribution survives
     * a restart.
     */
    private ResearchPhaseJournal journal = new ResearchPhaseJournal();
    /** Serializes the small journal writes OFF the caller thread (attribution happens during UI work). */
    private final java.util.concurrent.ExecutorService journalWriteExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(
                    new java.util.concurrent.ThreadFactory() {
                        public Thread newThread(Runnable r) {
                            Thread thread = new Thread(r, "research-phase-journal");
                            thread.setDaemon(true);
                            return thread;
                        }
                    });

    /** Run-unique ids for everything this session persists (see {@link ResearchMessageIds}). */
    private final ResearchMessageIds messageIds = new ResearchMessageIds();

    /**
     * Qualify a foreign id for THIS run, attribute it to the live phase and return the id to hand to the
     * sink — so the journal key and the persisted message id are the same value by construction.
     */
    private String publish(String rawId) {
        String messageId = messageIds.qualify(rawId);
        attributeToCurrentPhase(messageId);
        return messageId;
    }

    /** Attribute a message the host is about to persist under {@code messageId} to the live phase. */
    private void attributeToCurrentPhase(String messageId) {
        if (journal.attribute(messageId, transcriptPhase())) {
            persistJournal();
        }
    }

    /**
     * Z3b-3: the wire client of the sweep CURRENTLY in flight (created per run with exactly that
     * run's settings, cleared in finally) — the PROBE_GENERATION event route delivers to it on
     * the backend callback thread. The WHOLE sweep is session-locally single-flight: a lazy
     * cached generator would freeze the first run's settings forever, and two racing first calls
     * would create two instances while events only ever reach the last one written — the answer
     * for run A would then feed run B's generator and A would die in its timeout.
     */
    private volatile com.aresstack.askai.research.scope.BackendScopeProbeGenerator
            activeProbeGenerator;
    /** Z4b: the advice chooser of the scope check currently in flight — same lifecycle rules. */
    private volatile com.aresstack.askai.research.scope.BackendScopeAdviceChooser
            activeAdviceChooser;
    /** Z4c: whether a FULL scope check (sweep + chooser) is running — drives the tag flip. */
    private final java.util.concurrent.atomic.AtomicBoolean scopeCheckInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);
    /** Set by the user's cancel; presentation then says "abgebrochen" instead of a failure. */
    private volatile boolean scopeCheckCancelRequested;
    /** Runs the 1-2 minute scope check OFF the EDT (the transport delivery depends on it). */
    private final java.util.concurrent.ExecutorService scopeCheckExecutor =
            java.util.concurrent.Executors.newSingleThreadExecutor(
                    new java.util.concurrent.ThreadFactory() {
                        public Thread newThread(Runnable runnable) {
                            Thread thread = new Thread(runnable, "research-scope-check");
                            thread.setDaemon(true);
                            return thread;
                        }
                    });
    private final java.util.concurrent.atomic.AtomicBoolean scopeSweepInFlight =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * Z3b-3: run ONE scope sweep — callable, NEVER triggered automatically (the generation costs
     * 45-115s of real model time; WHEN to sweep is a Z4/policy decision, and until that trigger
     * exists nothing invokes this productively). The whole chain derives from ONE immutable draft
     * snapshot and ONE frozen embedding snapshot:
     * draft R + embedding E → reconcile anchor index(R,E) → runtime generation wire → one
     * transient embedding batch on E → calibration → gates → sweep → diversity → outcome bound
     * to (R,E). Every failure is a typed {@link
     * com.aresstack.askai.research.domain.scope.ScopeSweepOutcome}, never an escaping exception —
     * except calling it on a non-productive session, which is a caller bug and fails loudly.
     */
    public com.aresstack.askai.research.domain.scope.ScopeSweepOutcome runScopeSweep(
            com.aresstack.askai.research.scope.ScopeSweepConfiguration configuration) {
        final com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        if (coordinator == null || !coordinator.isUsable() || handle == null) {
            throw new IllegalStateException("a scope sweep needs a productive session with a "
                    + "usable scope draft" + (coordinator == null ? "" : " ("
                    + coordinator.unusableReason() + ")"));
        }
        // The WHOLE sweep is single-flight — not just the model call: two concurrent sweeps would
        // race the generator routing AND reconcile the anchor vector cache file in parallel.
        if (!scopeSweepInFlight.compareAndSet(false, true)) {
            return com.aresstack.askai.research.domain.scope.ScopeSweepOutcome.generationFailed(
                    com.aresstack.askai.research.domain.scope.ScopeProbeGenerator
                            .ProbeGenerationResult.Status.PROVIDER_FAILURE,
                    "a scope sweep is already in flight — no overlapping sweeps");
        }
        try {
            com.aresstack.askai.agent.model.embedding.EmbeddingEndpointDescriptor descriptor =
                    productiveResources.getEmbeddingDescriptor();
            if (descriptor == null) {
                return com.aresstack.askai.research.domain.scope.ScopeSweepOutcome.embeddingFailed(
                        "no embedding model is configured — the sweep capability is unavailable");
            }
            // ONE immutable draft snapshot + ONE frozen embedding snapshot, pinned here only.
            com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft =
                    coordinator.current();
            // Zielbild slice 1 — the fence is a PROJECTION of the two artifacts: the draft's own
            // anchors carry the negotiated OUT side, the EFFECTIVE mindmap (stored concept minus
            // exact blacklist matches) contributes the IN posts. Snapshotted HERE, together with
            // the draft, so vectors/request/plan describe one fence.
            com.aresstack.askai.research.concept.ConceptBranchService conceptService =
                    conceptBranchService();
            java.util.List<com.aresstack.askai.research.domain.scope.ScopeAnchor> conceptAnchors =
                    com.aresstack.askai.research.scope.ConceptAnchorProjection.anchorsOf(
                            conceptService == null ? null
                                    : conceptService.snapshot().getDocumentJson(), draft);
            java.util.List<com.aresstack.askai.research.domain.scope.ScopeAnchor> fenceAnchors =
                    com.aresstack.askai.research.scope.ScopeSweepPlanAssembler.combinedAnchors(
                            draft, conceptAnchors);
            com.aresstack.askai.research.scope.EmbeddingSnapshotSweepEmbedder embedder =
                    new com.aresstack.askai.research.scope.EmbeddingSnapshotSweepEmbedder(
                            descriptor);
            java.util.List<com.aresstack.askai.research.domain.scope
                    .ScopeFenceEvaluator.AnchorVector> anchorVectors;
            try {
                anchorVectors = new com.aresstack.askai.research.store.ScopeAnchorVectorIndex(
                        new java.io.File(productiveResources.getProjectContext()
                                .getProjectDirectory(), "scope-anchor-vectors.json"))
                        .vectorsFor(fenceAnchors, embedder.modelFingerprint(), embedder);
            } catch (java.io.IOException indexFailed) {
                return com.aresstack.askai.research.domain.scope.ScopeSweepOutcome
                        .embeddingFailed("anchor vector index failed: "
                                + indexFailed.getMessage());
            } catch (RuntimeException embeddingBroke) {
                // The index does not wrap its embedder's HTTP failures — this path must land in
                // the typed contract exactly like the transient batch does.
                return com.aresstack.askai.research.domain.scope.ScopeSweepOutcome
                        .embeddingFailed("anchor vector index failed: " + embeddingBroke);
            }
            // Per-run generator with exactly THIS run's settings — never a cached one.
            com.aresstack.askai.research.scope.BackendScopeProbeGenerator generator =
                    new com.aresstack.askai.research.scope.BackendScopeProbeGenerator(
                            backend, handle,
                            new com.aresstack.askai.research.scope.BackendScopeProbeGenerator
                                    .WireSettings(configuration.generatorTemperature,
                                    configuration.generatorMaxOutputTokens,
                                    configuration.controlsPerAnchor,
                                    configuration.generationTimeoutSeconds));
            activeProbeGenerator = generator;
            com.aresstack.askai.research.scope.ScopeSweepService service =
                    new com.aresstack.askai.research.scope.ScopeSweepService(generator, embedder,
                            new com.aresstack.askai.research.scope.ScopeSweepService
                                    .ScopeRevisionProbe() {
                                public long currentRevision() {
                                    return coordinator.current().getRevision();
                                }
                            });
            return service.run(com.aresstack.askai.research.scope.ScopeSweepPlanAssembler.planOf(
                    draft, conceptAnchors, embedder.modelFingerprint(), anchorVectors,
                    configuration));
        } finally {
            activeProbeGenerator = null;
            scopeSweepInFlight.set(false);
        }
    }

    /**
     * Z4: ONE full scope check — sweep, reason-aware advice, chooser — synchronous and long
     * (live: 45-115s generation + a short chooser call); callers run it on a worker, never the
     * EDT. Zero candidates short-circuit to a deterministic NONE (no model call); advice whose
     * revision moved is DISCARDED (stale), and a chooser failure stays a chooser failure — none
     * of these ever reads as "nothing found".
     */
    com.aresstack.askai.research.scope.ScopeCheckReport runScopeCheck(
            com.aresstack.askai.research.scope.ScopeSweepConfiguration configuration) {
        com.aresstack.askai.research.domain.scope.ScopeSweepOutcome outcome =
                runScopeSweep(configuration);
        if (!outcome.isReady()) {
            return com.aresstack.askai.research.scope.ScopeCheckReport.sweepNotReady(outcome);
        }
        com.aresstack.askai.research.domain.scope.ScopeAdviceSet advice = outcome.getAdviceSet();
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft = coordinator.current();
        if (!advice.appliesTo(draft.getRevision())) {
            return com.aresstack.askai.research.scope.ScopeCheckReport.staleBeforeAdvice(outcome);
        }
        if (advice.getQuestionCandidates().isEmpty()) {
            // Nothing to offer: a model call over zero candidates would be theater. Deterministic
            // honest NONE — and NONE never means "the scope is complete".
            return com.aresstack.askai.research.scope.ScopeCheckReport.withChoice(outcome,
                    com.aresstack.askai.research.domain.scope.ScopeAdviceChooser.ChoiceResult.ok(
                            com.aresstack.askai.research.domain.scope.ScopeAdviceChooser
                                    .AdviceDecision.none(playbook.isGerman()
                                            ? "In diesem Prüfdurchlauf ist kein zusätzlicher "
                                                    + "Klärungspunkt aufgefallen."
                                            : "This check surfaced no additional point to "
                                                    + "clarify.")));
        }
        com.aresstack.askai.research.scope.BackendScopeAdviceChooser chooser =
                new com.aresstack.askai.research.scope.BackendScopeAdviceChooser(backend, handle,
                        new com.aresstack.askai.research.scope.BackendScopeAdviceChooser
                                .WireSettings(configuration.chooserTemperature,
                                configuration.chooserMaxOutputTokens,
                                configuration.choiceTimeoutSeconds));
        activeAdviceChooser = chooser;
        try {
            return com.aresstack.askai.research.scope.ScopeCheckReport.withChoice(outcome,
                    chooser.choose(com.aresstack.askai.research.scope.ScopeAdviceOfferRenderer
                            .render(advice, draft)));
        } finally {
            activeAdviceChooser = null;
        }
    }

    /**
     * Z4c: the USER-INITIATED trigger — the only way a sweep starts (no automatic background
     * sweeps, no per-turn sweeps; the check costs 1-2 minutes of real model time). Guards, then
     * hands the whole check to the dedicated worker and returns immediately; the outcome arrives
     * as at most ONE assistant question (or an honest info line). It never changes scope, phase
     * or approval — submit-scope stays independently available while the check runs.
     */
    String requestScopeCheck() {
        if (handle == null || disposed
                || (productiveResources != null && productiveResources.isClosed())
                || productiveResources == null) {
            return rejectScopeCheck("the research session is not active");
        }
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        if (coordinator == null || !coordinator.isUsable()) {
            return rejectScopeCheck("no usable scope draft"
                    + (coordinator == null ? "" : " (" + coordinator.unusableReason() + ")"));
        }
        if (!com.aresstack.askai.research.state.oo.ResearchStateIds.SCOPING
                .equals(productiveResources.currentState().getPhaseId())) {
            return rejectScopeCheck("the scope check is a SCOPING-phase action");
        }
        if (!scopeCheckInFlight.compareAndSet(false, true)) {
            return rejectScopeCheck("a scope check is already running");
        }
        scopeCheckCancelRequested = false;
        final String checkId = publish("scope-check-" + messageIds.next("scope-check"));
        uiExecutor.execute(new Runnable() {
            public void run() {
                sink.startThinking(checkId, playbook.isGerman()
                        ? "Ich prüfe den Themenraum breit auf mögliche Lücken …"
                        : "Checking the topic space broadly for possible gaps …");
            }
        });
        fireStateChanged(); // the tag flips to "Prüfung abbrechen"
        // Fence fingerprint (connector-gate fix 2): the check judges the EFFECTIVE fence
        // including the concept — stamp what the sweep is about to see, not what exists when
        // the report happens to arrive.
        final String conceptStampAtStart = conceptStamp();
        scopeCheckExecutor.execute(new Runnable() {
            public void run() {
                com.aresstack.askai.research.scope.ScopeCheckReport report = null;
                String unexpected = null;
                try {
                    com.aresstack.askai.research.scope.ScopeSweepConfiguration configuration =
                            com.aresstack.askai.research.host.ResearchRuntimeSettings
                                    .loadScopeSweepConfiguration(getHostStateStore());
                    // Gate 8 observability: a running check is visible in the log WITH its knobs —
                    // "no result line yet" and "which breadth was that" stop being guesswork.
                    technicalLog("[scope-check] started (breadth="
                            + configuration.targetBroadProbes + ", controls/anchor="
                            + configuration.controlsPerAnchor + ", generation timeout="
                            + configuration.generationTimeoutSeconds + "s)");
                    report = runScopeCheck(configuration);
                } catch (RuntimeException broke) {
                    unexpected = String.valueOf(broke);
                } finally {
                    scopeCheckInFlight.set(false);
                }
                final com.aresstack.askai.research.scope.ScopeCheckReport finishedReport = report;
                final String finishedUnexpected = unexpected;
                uiExecutor.execute(new Runnable() {
                    public void run() {
                        presentScopeCheck(checkId, finishedReport, finishedUnexpected,
                                conceptStampAtStart);
                        fireStateChanged();
                    }
                });
            }
        });
        return "handled: scope check started (runs in the background, ~1-2 minutes)";
    }

    private String rejectScopeCheck(String reason) {
        return "rejected: " + reason;
    }

    /**
     * Z4c: the user's request-scoped cancel — aborts the WAITING host side typed (the runtime's
     * model call finishes unobserved; its late answer finds no waiting request and is dropped).
     * Deliberately NOT the foreground chat stop: the check has its own lifecycle.
     */
    String cancelScopeCheck() {
        if (!scopeCheckInFlight.get()) {
            return "rejected: no scope check is running";
        }
        scopeCheckCancelRequested = true;
        String reason = playbook.isGerman()
                ? "Prüfung vom Benutzer abgebrochen" : "check cancelled by the user";
        com.aresstack.askai.research.scope.BackendScopeProbeGenerator generator =
                activeProbeGenerator;
        if (generator != null) {
            generator.abortAll(reason);
        }
        com.aresstack.askai.research.scope.BackendScopeAdviceChooser chooser =
                activeAdviceChooser;
        if (chooser != null) {
            chooser.abortAll(reason);
        }
        return "handled: scope check cancel requested";
    }

    /** Presentation of one finished check — every gate keeps its own honest face (UI thread). */
    private void presentScopeCheck(String checkId,
                                   com.aresstack.askai.research.scope.ScopeCheckReport report,
                                   String unexpected, String conceptStampAtStart) {
        try {
            sink.finishThinking(checkId, "");
        } catch (RuntimeException ignored) {
            // presentation must continue even if the bubble is already gone
        }
        boolean german = playbook.isGerman();
        final String lineId = publish(checkId + "-result");
        if (unexpected != null) {
            sink.appendInfoMessage(lineId, german
                    ? "Themenraum-Prüfung unerwartet fehlgeschlagen." : "Scope check failed.");
            sink.markInfoStatus(lineId, false, scopeCheckRetry());
            technicalLog("[scope-check] unexpected: " + unexpected);
            return;
        }
        if (scopeCheckCancelRequested) {
            sink.appendInfoMessage(lineId, german
                    ? "Themenraum-Prüfung abgebrochen." : "Scope check cancelled.");
            technicalLog("[scope-check] cancelled by the user");
            return;
        }
        appendScopeCheckTechnicalLog(report);
        latestScopeCheckReport = report; // the policy consumes it while its revision is current
        // Fix 2 (connector gate): a concept mutation AFTER the check makes the report stale —
        // the fence is Mindmap + Blacklist, so currency is the PAIR (scope revision, concept
        // stamp), never the scope-draft revision alone.
        latestScopeCheckConceptStamp = conceptStampAtStart;
        // Fix 1 (connector gate): ASKED is pending-until-ANSWERED — the next user turn
        // consumes it; it must never linger as open boundary work until a report replaces it.
        boundaryQuestionPending = report.getKind()
                == com.aresstack.askai.research.scope.ScopeCheckReport.Kind.ASKED;
        if (!boundaryQuestionPending) {
            lastScopeCheckQuestion = "";
        }
        switch (report.getKind()) {
            case ASKED:
                // The deliverable: the agent asks its ONE question. The user's answer flows
                // through the normal scoping turn — this message changes nothing by itself.
                // The RUNTIME model never saw this host-said question; the fence carries it,
                // otherwise the user's answer arrives at a model that never asked.
                lastScopeCheckQuestion = report.getChoice().getDecision().getAssistantMessage();
                publishScopeFence();
                sayAsAgent(report.getChoice().getDecision().getAssistantMessage());
                break;
            case NOTHING_TO_ASK:
                sink.appendInfoMessage(lineId, (german
                        ? "Themenraum geprüft — " : "Topic space checked — ")
                        + report.getChoice().getDecision().getAssistantMessage());
                sink.markInfoStatus(lineId, true, null);
                break;
            case STALE_BEFORE_ADVICE:
                sink.appendInfoMessage(lineId, german
                        ? "Der Themenzuschnitt hat sich während der Prüfung geändert — das "
                                + "Ergebnis wurde verworfen."
                        : "The scope changed while the check ran — the result was discarded.");
                sink.markInfoStatus(lineId, false, scopeCheckRetry());
                break;
            case CHOICE_FAILED:
                sink.appendInfoMessage(lineId, german
                        ? "Die Auswahl der Klärungsfrage ist fehlgeschlagen."
                        : "Choosing the clarification question failed.");
                sink.markInfoStatus(lineId, false, scopeCheckRetry());
                break;
            default:
                sink.appendInfoMessage(lineId, sweepGateText(report.getOutcome(), german));
                sink.markInfoStatus(lineId, false, scopeCheckRetry());
        }
    }

    private Runnable scopeCheckRetry() {
        return new Runnable() {
            public void run() {
                requestScopeCheck();
            }
        };
    }

    /** Honest German/English one-liners for the sweep's typed gates — never "keine Lücken". */
    private static String sweepGateText(
            com.aresstack.askai.research.domain.scope.ScopeSweepOutcome outcome, boolean german) {
        switch (outcome.getStatus()) {
            case GENERATION_FAILED:
                // Live finding: a small central model (gemma4:e2b) loses count at width 50 and
                // truncates — the honest failure must point at the knob that fixes it.
                return german
                        ? "Die Themen-Generierung ist fehlgeschlagen — der Themenraum konnte "
                                + "nicht geprüft werden. Tipp: Bei kleinen Modellen die Breite "
                                + "in den Einstellungen (Scope-Prüfung) reduzieren, z. B. auf 20."
                        : "Probe generation failed — the topic space could not be checked. Tip: "
                                + "for small models reduce the width in the settings "
                                + "(Scope-Prüfung), e.g. to 20.";
            case BROAD_SAMPLE_INCOMPLETE:
                return german
                        ? "Das Modell lieferte nur " + outcome.getAcceptedBroadCount() + " von "
                                + outcome.getRequestedBroadCount() + " Konzepten — zu wenig "
                                + "Breite für eine verlässliche Prüfung. Tipp: die Breite in den "
                                + "Einstellungen (Scope-Prüfung) an das Modell anpassen."
                        : "The model delivered only " + outcome.getAcceptedBroadCount() + " of "
                                + outcome.getRequestedBroadCount() + " concepts — not broad "
                                + "enough for a reliable check. Tip: match the width in the "
                                + "settings (Scope-Prüfung) to the model.";
            case CALIBRATION_WEAK:
                return german
                        ? "Der Zaun hat noch zu wenige ausgehandelte Pfosten für eine "
                                + "verlässliche Prüfung — einfach weiter eingrenzen."
                        : "The fence has too few negotiated posts for a reliable check yet.";
            case EMBEDDING_FAILED:
                return german
                        ? "Die semantische Vermessung ist fehlgeschlagen — der Themenraum "
                                + "konnte nicht geprüft werden."
                        : "Embedding failed — the topic space could not be checked.";
            case STALE_SCOPE:
                return german
                        ? "Der Themenzuschnitt hat sich während der Prüfung geändert — das "
                                + "Ergebnis wurde verworfen."
                        : "The scope changed while the check ran — the result was discarded.";
            default:
                return german ? "Themenraum-Prüfung beendet." : "Scope check finished.";
        }
    }

    /** The measured numbers into the collapsible technical details — never into the chat. */
    private void appendScopeCheckTechnicalLog(
            com.aresstack.askai.research.scope.ScopeCheckReport report) {
        com.aresstack.askai.research.domain.scope.ScopeSweepOutcome outcome = report.getOutcome();
        StringBuilder log = new StringBuilder("[scope-check] outcome=").append(
                outcome.getStatus());
        if (outcome.isReady()) {
            log.append(" revision=").append(outcome.getScopeRevision())
                    .append(" probes=").append(outcome.getSweep().getReadings().size())
                    .append(" candidates=")
                    .append(outcome.getAdviceSet().getQuestionCandidates().size())
                    .append(" driftGuards=")
                    .append(outcome.getAdviceSet().getDriftGuards().size());
        }
        if (!outcome.getDiagnostics().isEmpty()) {
            log.append(" diagnostics=").append(outcome.getDiagnostics());
        }
        technicalLog(log.toString());
        if (outcome.isReady()) {
            for (com.aresstack.askai.research.domain.scope.ScopeDriftGuard guard
                    : outcome.getAdviceSet().getDriftGuards()) {
                technicalLog("[scope-check] drift guard: '" + guard.getProbeText()
                        + "' bleibt ausgeschlossen (" + guard.getNearestOutAnchorId() + ")");
            }
        }
        if (report.getChoice() != null && !report.getChoice().isOk()) {
            technicalLog("[scope-check] choice failed: "
                    + report.getChoice().getStatus() + " " + report.getChoice().getMessage());
        }
    }

    /** Owns the persisted scope draft of this session; null in fake mode (no project context). */
    private com.aresstack.askai.research.scope.ResearchScopeCoordinator scopeCoordinator;

    private com.aresstack.askai.research.scope.ResearchScopeCoordinator scopeCoordinator() {
        if (scopeCoordinator == null && productiveResources != null) {
            scopeCoordinator = new com.aresstack.askai.research.scope.ResearchScopeCoordinator(
                    productiveResources.getProjectContext().getScopeDraftStore());
            scopeCoordinator.setWriteGuard(new com.aresstack.askai.research.scope.ResearchScopeCoordinator
                    .WriteGuard() {
                public String refusal(com.aresstack.askai.research.domain.scope.ScopePatch patch,
                                      java.util.List<com.aresstack.askai.research.domain.scope
                                              .UnresolvedScopeIssue> issues) {
                    return scopeWriteRefusal(patch, issues);
                }
            });
        }
        return scopeCoordinator;
    }

    /**
     * Apply what a scoping turn proposed. A failure here must NEVER look like success: if the assistant
     * says "ich habe AR als Nebenaspekt notiert" while the update was refused, the conversation and the
     * stored scope would silently diverge — so a rejection becomes a visible problem.
     */
    private void applyScopeUpdate(String documentJson) {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        if (coordinator == null) {
            return; // fake mode: no persisted scope to update
        }
        com.aresstack.askai.research.scope.ScopeUpdateWireCodec.Result decoded =
                com.aresstack.askai.research.scope.ScopeUpdateWireCodec.decode(documentJson);
        if (!decoded.isOk()) {
            technicalLog("scope update -> REJECTED: " + decoded.getError());
            reportScopeProblem("Der Rechercheumfang konnte nicht aktualisiert werden: "
                    + decoded.getError());
            return;
        }
        com.aresstack.askai.research.scope.ScopeUpdateResult applied =
                coordinator.apply(decoded.getTurn());
        if (applied.getStatus()
                == com.aresstack.askai.research.scope.ScopeUpdateResult.Status.REJECTED) {
            technicalLog("scope update -> REJECTED: " + applied.getReason());
            reportScopeProblem("Der Rechercheumfang konnte nicht gespeichert werden: "
                    + applied.getReason());
            return;
        }
        for (String change : applied.getChanges()) {
            System.err.println("[research-scope] " + change);
        }
        // The live gate showed the concept richly traced while the scope stayed mute — a bot
        // driving via technical_log could not tell whether the Weidezaun was ever fed.
        technicalLog(applied.isApplied()
                ? "scope update -> APPLIED: " + applied.getChanges()
                : "scope update -> NO-OP (nothing changed)");
        if (applied.isApplied()) {
            // The fence must never lag the draft within a multi-round turn — republish NOW,
            // exactly like the manual exclusion chips do.
            publishScopeFence();
            // Scope surfaces (e.g. the blacklist chips under the composer) refresh through the
            // ordinary state listener — a model-recorded exclusion must appear without a restart.
            fireStateChanged();
        }
    }

    /** The current persisted scope draft (an empty one in fake mode) — the blacklist UI reads this. */
    public com.aresstack.askai.research.domain.scope.ResearchScopeDraft currentScopeDraft() {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        return coordinator == null
                ? com.aresstack.askai.research.domain.scope.ResearchScopeDraft.empty()
                : coordinator.current();
    }

    /**
     * Record a user-worded exclusion ("+ Hinzufügen" on the blacklist) through the ONE scope path —
     * the same coordinator/patch/persist route a scoping turn takes, never a parallel store.
     *
     * @return {@code null} when recorded (or already present), else the honest rejection reason
     */
    public String addScopeExclusion(String text) {
        String value = text == null ? "" : text.trim();
        String frozen = recordedPhaseRefusal(value, true);
        if (frozen != null) {
            return frozen;
        }
        String refusal = applyExclusionPatch(value, true);
        if (refusal != null) {
            return refusal;
        }
        // PR 12: a typed TERM is also the same excluded facet and OUT anchor the exclude_topic tool
        // records, with its concept-conflict check; a host name only blocks the domain.
        if (!com.aresstack.askai.research.domain.scope.TypedBlacklist.isHostEntry(value)) {
            surfaceExcludeTopicNote(excludeTopicCommand(value));
        }
        reportAcceptedBlacklistHits(value);
        return null;
    }

    /**
     * PR 12 (Q2): after {@code SUBMIT_SCOPE} the recorded blacklist is part of the Phase-1 record. An
     * entry that names a card of the approved concept is refused, and a recorded entry cannot be taken
     * out of the live list here (switching recorded entries off comes with PR 19).
     */
    private String recordedPhaseRefusal(String value, boolean add) {
        if (value.isEmpty() || conceptWriteRefusal() == null) {
            return null; // Concept is open: the list changes the next record
        }
        com.aresstack.askai.research.book.FrozenConcept frozen;
        try {
            frozen = frozenConcept();
        } catch (com.aresstack.askai.research.transition.CorruptProjectFileException corrupt) {
            return corrupt.getMessage();
        }
        if (frozen == null) {
            return null;
        }
        if (add) {
            for (String card : frozen.cardNames()) {
                if (card.trim().equalsIgnoreCase(value)) {
                    return "\"" + value + "\" is a card of the approved concept. Reopen Concept to exclude it.";
                }
            }
            return null;
        }
        for (String recorded : frozen.getPin().getBlacklist()) {
            if (recorded.trim().equalsIgnoreCase(value)) {
                return "\"" + value + "\" is part of the approved concept. Reopen Concept to change it.";
            }
        }
        return null;
    }

    /** A conflict or branch note of the facet path must reach the user (no model turn runs here). */
    private void surfaceExcludeTopicNote(String reply) {
        if (reply == null || sink == null) {
            return;
        }
        final String note;
        try {
            com.google.gson.JsonObject json = com.google.gson.JsonParser.parseString(reply).getAsJsonObject();
            String result = json.has("result") ? json.get("result").getAsString() : "";
            if ("REJECTED".equals(result)) {
                note = "The term is kept as a blacklist entry, but not as an excluded topic: "
                        + (json.has("reason") ? json.get("reason").getAsString() : "refused");
            } else if (json.has("conceptConflict") || json.has("conceptBranchNote")) {
                note = json.has("userMessage") ? json.get("userMessage").getAsString() : "";
            } else {
                return;
            }
        } catch (RuntimeException unreadable) {
            return;
        }
        if (note.isEmpty()) {
            return;
        }
        uiExecutor.execute(new Runnable() {
            public void run() {
                sink.appendInfoMessage(publish("blacklist-note-" + System.nanoTime()), note);
            }
        });
    }

    /**
     * PR 12 (D4): adding or editing a typed entry says how many ACCEPTED sources it hits and lists
     * them; it excludes none of them by itself.
     */
    private void reportAcceptedBlacklistHits(String entry) {
        java.util.List<com.aresstack.askai.research.sources.ResearchSourceRecord> hits =
                acceptedBlacklistHits(com.aresstack.askai.research.domain.scope.TypedBlacklist.of(
                        java.util.Collections.singletonList(entry)));
        if (hits.isEmpty() || sink == null) {
            return;
        }
        String described = acceptedHitsText(entry, hits, conceptWriteRefusal() == null);
        if (!researchRunning()) {
            for (com.aresstack.askai.research.sources.ResearchSourceRecord hit : hits) {
                if (isApprovedSource(hit.getSourceId())) {
                    described += "\n" + REOPEN_SOURCES; // plan PR 14: the approved set stays as it is
                    break;
                }
            }
        }
        final String text = described;
        uiExecutor.execute(new Runnable() {
            public void run() {
                sink.appendInfoMessage(publish("blacklist-hits-" + System.nanoTime()), text);
            }
        });
    }

    static String acceptedHitsText(String entry,
            java.util.List<com.aresstack.askai.research.sources.ResearchSourceRecord> hits, boolean concept) {
        StringBuilder text = new StringBuilder();
        text.append('"').append(entry).append("\" matches ").append(hits.size())
                .append(hits.size() == 1 ? " accepted source" : " accepted sources")
                .append(". They stay accepted until you exclude them:");
        for (com.aresstack.askai.research.sources.ResearchSourceRecord hit : hits) {
            text.append("\n- ").append(com.aresstack.askai.research.book.BlacklistSourceMatches.describe(hit));
        }
        if (concept) {
            text.append("\nWhen you submit the concept, the entry becomes part of the Phase-1 record that outline "
                    + "generation and the evidence packs use.");
        }
        return text.toString();
    }

    /** The accepted sources a typed list hits (empty in fake mode). */
    java.util.List<com.aresstack.askai.research.sources.ResearchSourceRecord> acceptedBlacklistHits(
            com.aresstack.askai.research.domain.scope.TypedBlacklist list) {
        if (productiveResources == null || productiveResources.getRepository() == null) {
            return java.util.Collections.emptyList();
        }
        return com.aresstack.askai.research.book.BlacklistSourceMatches.accepted(list,
                productiveResources.getRepository().find(
                        com.aresstack.askai.research.sources.SourceQuery.all()));
    }

    /**
     * Take a plain exclusion back out (the chip's ✕). Only the user-worded string list — EXCLUDED
     * facets stay on record, exactly like {@code ScopePatchOperations.removeExclusion} documents.
     *
     * @return {@code null} when removed (or already absent), else the honest rejection reason
     */
    public String removeScopeExclusion(String text) {
        String frozen = recordedPhaseRefusal(text == null ? "" : text.trim(), false);
        return frozen != null ? frozen : applyExclusionPatch(text, false);
    }

    private String applyExclusionPatch(String text, boolean add) {
        String value = text == null ? "" : text.trim();
        if (value.isEmpty()) {
            return "der Ausschluss ist leer";
        }
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        if (coordinator == null) {
            return "kein Projektkontext (Fake-Modus) — der Rechercheumfang wird nicht persistiert";
        }
        if (!add) {
            // The chip may project an EXCLUDED facet (not a string exclusion). Removing it means
            // the user LIFTS the exclusion. Two-artifact alignment: the facet returns as
            // PROVISIONAL bookkeeping (kept on record, no longer an OUT post) — NEVER as a
            // CONFIRMED positive post; the mindmap alone owns the positive space, and a lifted
            // exclusion must not spawn a negotiated IN anchor beside it.
            for (com.aresstack.askai.research.domain.scope.ScopeFacet facet
                    : coordinator.current().excludedFacets()) {
                if (facet.getLabel().trim().equalsIgnoreCase(value)) {
                    com.aresstack.askai.research.scope.ScopeUpdateResult lifted = coordinator.apply(
                            new com.aresstack.askai.research.domain.scope.ScopePatch(
                                    java.util.Collections.singletonList(
                                            com.aresstack.askai.research.domain.scope
                                                    .ScopePatchOperations.addFacet(
                                                            facet.getFacetId(), facet.getLabel(),
                                                            "user lifted the exclusion"))),
                            java.util.Collections.<com.aresstack.askai.research.domain.scope
                                    .UnresolvedScopeIssue>emptyList());
                    if (lifted.getStatus() == com.aresstack.askai.research.scope
                            .ScopeUpdateResult.Status.REJECTED) {
                        return lifted.getReason();
                    }
                    if (lifted.isApplied()) {
                        publishScopeFence();
                        fireStateChanged();
                    }
                    // PR 12: "+ Add" records a term as facet AND typed entry — take both back
                    break;
                }
            }
        }
        // A no-op must not burn a revision: adding an existing / removing an absent value returns quietly.
        boolean present = coordinator.current().getExclusions().contains(value);
        if (add == present) {
            return null;
        }
        com.aresstack.askai.research.domain.scope.ScopePatch patch =
                new com.aresstack.askai.research.domain.scope.ScopePatch(
                        java.util.Collections.singletonList(add
                                ? com.aresstack.askai.research.domain.scope.ScopePatchOperations
                                        .addExclusion(value)
                                : com.aresstack.askai.research.domain.scope.ScopePatchOperations
                                        .removeExclusion(value)));
        com.aresstack.askai.research.scope.ScopeUpdateResult result = coordinator.apply(patch,
                java.util.Collections.<com.aresstack.askai.research.domain.scope
                        .UnresolvedScopeIssue>emptyList());
        if (result.getStatus()
                == com.aresstack.askai.research.scope.ScopeUpdateResult.Status.REJECTED) {
            return result.getReason();
        }
        if (result.isApplied()) {
            publishScopeFence(); // the next model turn must see the authoritative scope immediately
            fireStateChanged();  // the chips re-render through the ordinary state listener
        }
        return null;
    }

    // ------------------------------------------------------ one-command exclusion facade (gate 4)

    /**
     * One registered concept conflict (ID-sidecar slice): references are
     * {@code epoch + nodeId + expectedRevision} — never a stored name path (a rename must not
     * break them). {@code open} implements the ratified candidate/open model: only a conflict
     * whose question was VISIBLY asked (the terminal exclude receipt) is answerable — buttons,
     * fence block and the yes/no intercept all key on it; reconciliation after an epoch
     * boundary produces silent candidates only.
     */
    static final class ConceptConflictRef {
        final String epoch;
        final String nodeId;
        final long expectedRevision;
        final String label;
        final boolean open;

        ConceptConflictRef(String epoch, String nodeId, long expectedRevision, String label,
                           boolean open) {
            this.epoch = epoch;
            this.nodeId = nodeId;
            this.expectedRevision = expectedRevision;
            this.label = label;
            this.open = open;
        }
    }

    /**
     * The DiscardedDecisionTombstone (ID-sidecar gate finding): when a raw save/restore
     * discards an OPEN conflict, the transcript still shows the old removal question — a bare
     * "Ja." afterwards must get a deterministic HOST answer ("the question is stale, nothing
     * changed, the topic stays suppressed"), never a model inference. Consumed on the first
     * answer, superseded silently by any substantive turn, replaced by any new OPEN conflict.
     * Value = the comma-joined labels of the discarded open question(s).
     */
    private volatile String staleDecisionTombstone;

    /** Opaque conflictId → reference, INSERTION-ordered (the host resolves oldest first). */
    private final java.util.Map<String, ConceptConflictRef> conceptConflicts =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<String, ConceptConflictRef>());
    private final java.util.concurrent.atomic.AtomicLong conflictIds =
            new java.util.concurrent.atomic.AtomicLong();

    // ------------------------------------------------ conversation policy (ratified slice)
    /** The latest finished scope check; the policy IGNORES it once its revision is stale. */
    private volatile com.aresstack.askai.research.scope.ScopeCheckReport latestScopeCheckReport;
    /** The concept stamp (epoch#revision) the latest check judged — half the fence fingerprint. */
    private volatile String latestScopeCheckConceptStamp = "";
    /** An ASKED question is pending until the user's next turn answers it (fix 1). */
    private volatile boolean boundaryQuestionPending;
    /** The node-ID novelty window: renames/moves mint no ids and are correctly no novelty. */
    private java.util.Set<String> noveltyPreviousIds = new java.util.HashSet<String>();
    private String noveltyEpoch;
    private int turnsWithoutNewCards;
    /** The ephemeral fence block, recomputed once per user turn — NEVER persisted state. */
    private volatile String conversationPolicyBlock = "";
    /** The stage behind that block, or null while no policy is projected (no scope system). */
    private volatile ConversationPolicyProjection.Stage conversationPolicyStage;

    /** The concept side of the fence fingerprint: epoch + working revision (or a marker). */
    private String conceptStamp() {
        com.aresstack.askai.research.concept.ConceptBranchService service =
                conceptBranchService();
        if (service == null) {
            return "none";
        }
        try {
            return service.currentEpoch() + "#" + service.snapshot().getWorkingRevision();
        } catch (RuntimeException unreadable) {
            return "unreadable";
        }
    }

    /**
     * Recompute the ratified conversation policy for the upcoming turn: pure projection over
     * the CURRENT snapshot (node-ID novelty, OPEN boundary material, the scope check only
     * while its revision is current) — no second state machine, only this observation window.
     */
    private void refreshConversationPolicy() {
        com.aresstack.askai.research.concept.ConceptBranchService service =
                conceptBranchService();
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        if (service == null || coordinator == null || !coordinator.isUsable()) {
            conversationPolicyBlock = "";
            conversationPolicyStage = null;
            return;
        }
        java.util.Set<String> ids =
                new java.util.HashSet<String>(service.allNodeIds());
        String epoch = service.currentEpoch();
        if (noveltyEpoch != null && noveltyEpoch.equals(epoch)) {
            boolean newCards = false;
            for (String id : ids) {
                if (!noveltyPreviousIds.contains(id)) {
                    newCards = true;
                    break;
                }
            }
            turnsWithoutNewCards = newCards ? 0 : turnsWithoutNewCards + 1;
        } else {
            turnsWithoutNewCards = 0; // a fresh epoch restarts the observation window
        }
        noveltyPreviousIds = ids;
        noveltyEpoch = epoch;

        com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft = coordinator.current();
        boolean missionPresent = draft.getMission() != null
                && !draft.getMission().trim().isEmpty();
        boolean openConflict = false;
        int candidates = 0;
        synchronized (conceptConflicts) {
            for (ConceptConflictRef ref : conceptConflicts.values()) {
                if (ref.open) {
                    openConflict = true;
                } else {
                    candidates++;
                }
            }
        }
        com.aresstack.askai.research.scope.ScopeCheckReport report = latestScopeCheckReport;
        boolean reportCurrent = report != null
                && report.getOutcome().getScopeRevision() == draft.getRevision()
                && conceptStamp().equals(latestScopeCheckConceptStamp);
        com.aresstack.askai.research.scope.ScopeCheckReport.Kind kind =
                reportCurrent ? report.getKind() : null;
        boolean calibrationWeak = reportCurrent && report.getOutcome().getStatus()
                == com.aresstack.askai.research.domain.scope.ScopeSweepOutcome.Status
                        .CALIBRATION_WEAK;
        int driftGuards = reportCurrent && report.getOutcome().getAdviceSet() != null
                ? report.getOutcome().getAdviceSet().getDriftGuards().size() : 0;
        boolean openBoundaryWork = openConflict || candidates > 0 || driftGuards > 0
                || (boundaryQuestionPending
                        && kind == com.aresstack.askai.research.scope.ScopeCheckReport.Kind
                                .ASKED);
        ConversationPolicyProjection.Inputs inputs = new ConversationPolicyProjection.Inputs(
                missionPresent, ids.size(), turnsWithoutNewCards, openBoundaryWork,
                openConflict, reportCurrent, kind, calibrationWeak, driftGuards,
                com.aresstack.askai.research.host.ResearchRuntimeSettings.policySparseCards(),
                com.aresstack.askai.research.host.ResearchRuntimeSettings.policyNoveltyTurns());
        ConversationPolicyProjection.Stage stage =
                ConversationPolicyProjection.stageOf(inputs);
        conversationPolicyBlock =
                ConversationPolicyProjection.hintBlock(stage, calibrationWeak);
        conversationPolicyStage = stage;
        technicalLog(ConversationPolicyProjection.logLine(stage, inputs));
    }

    /** Whether any ANSWERABLE (open) conflict exists — candidates never arm anything. */
    private boolean hasOpenConflict() {
        synchronized (conceptConflicts) {
            for (ConceptConflictRef ref : conceptConflicts.values()) {
                if (ref.open) {
                    return true;
                }
            }
        }
        return false;
    }

    private String firstOpenConflictId() {
        synchronized (conceptConflicts) {
            for (java.util.Map.Entry<String, ConceptConflictRef> entry
                    : conceptConflicts.entrySet()) {
                if (entry.getValue().open) {
                    return entry.getKey();
                }
            }
        }
        return null;
    }

    /** The OPEN conflicts' CURRENT name paths (resolved via the ID sidecar at render time). */
    private java.util.Map<String, java.util.List<String>> openConflictPaths() {
        java.util.Map<String, java.util.List<String>> paths =
                new java.util.LinkedHashMap<String, java.util.List<String>>();
        com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
        if (service == null) {
            return paths;
        }
        synchronized (conceptConflicts) {
            for (java.util.Map.Entry<String, ConceptConflictRef> entry
                    : conceptConflicts.entrySet()) {
                if (!entry.getValue().open
                        || !entry.getValue().epoch.equals(service.currentEpoch())) {
                    continue;
                }
                java.util.List<String> path = service.pathOfNodeId(entry.getValue().nodeId);
                if (path != null) {
                    paths.put(entry.getKey(), path);
                }
            }
        }
        return paths;
    }

    /**
     * The whole exclusion in ONE host-owned step: derive the id from the USER'S term, persist the
     * EXCLUDED facet (immediately effective — the blacklist wins as the final suppression step),
     * republish the fence, then scan the concept for an EXACT name conflict. The reply is the
     * structured JSON the tool returns; a conflict obliges the agent to INFORM_AND_ASK_REMOVE —
     * this method never touches the concept itself.
     */
    String excludeTopicCommand(String topic) {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        if (coordinator == null) {
            return null; // no scope system (fake mode) — the tool reports it honestly
        }
        String label = topic == null ? "" : topic.trim();
        String facetId = slugOf(label);
        com.google.gson.JsonObject reply = new com.google.gson.JsonObject();
        if (facetId.isEmpty()) {
            reply.addProperty("result", "REJECTED");
            reply.addProperty("reason", "the topic yields no technical id — pass the user's term");
            return reply.toString();
        }
        // addFacet carries the user's wording as the label; excludeFacet flips the membership —
        // ONE atomic patch, and putFacet's refine semantics keep an existing facet's label.
        com.aresstack.askai.research.scope.ScopeUpdateResult applied = coordinator.apply(
                new com.aresstack.askai.research.domain.scope.ScopePatch(java.util.Arrays.asList(
                        com.aresstack.askai.research.domain.scope.ScopePatchOperations
                                .addFacet(facetId, label, "explicit user exclusion"),
                        com.aresstack.askai.research.domain.scope.ScopePatchOperations
                                .excludeFacet(facetId, "explicit user exclusion"))),
                java.util.Collections.<com.aresstack.askai.research.domain.scope
                        .UnresolvedScopeIssue>emptyList());
        if (applied.getStatus()
                == com.aresstack.askai.research.scope.ScopeUpdateResult.Status.REJECTED) {
            technicalLog("exclude_topic -> REJECTED: " + applied.getReason());
            reply.addProperty("result", "REJECTED");
            reply.addProperty("reason", applied.getReason());
            return reply.toString();
        }
        technicalLog("exclude_topic -> EXCLUDED id=" + facetId + " label=\"" + label + "\"");
        reply.addProperty("result", "EXCLUDED");
        reply.addProperty("facetId", facetId);
        reply.addProperty("label", label);
        // The DETERMINISTIC user-facing sentence (gate 5): the exclusion is a terminal turn
        // action — the runtime answers from THIS text, no further model inference invents a
        // contradiction ("keine dauerhaften Änderungen" over a committed blacklist entry).
        boolean german = playbook.isGerman();
        StringBuilder userMessage = new StringBuilder(german
                ? "„" + label + "“ wurde ausgeschlossen und wird bei der Recherche unterdrückt."
                : "\"" + label + "\" has been excluded and will be suppressed during research.");
        java.util.List<String> conflictPath = conceptConflictPathOf(label);
        if (conflictPath == null) {
            // Fence republish AFTER the (absent) conflict registration — order matters, see below.
            publishScopeFence();
            fireStateChanged();
            reply.addProperty("requiredResponse", "NONE");
            reply.addProperty("userMessage", userMessage.toString());
            return reply.toString();
        }
        com.aresstack.askai.research.concept.ConceptBranchService conceptService =
                conceptBranchService();
        if (conceptService == null || !conceptService.isLeafAt(conflictPath)) {
            // Safety-slice double guard, part 1: a BRANCH conflict is never offered for
            // removal — the gate saw the host vaporise a non-terminal root after a "Ja.".
            // Until the three-way tree-editor UI the only honest offers are "keep suppressed"
            // and the manual editor; the suppression itself is already in effect.
            publishScopeFence();
            fireStateChanged();
            reply.addProperty("requiredResponse", "NONE");
            reply.addProperty("conceptBranchNote",
                    "the term matches a concept BRANCH with sub-cards — removal is manual "
                            + "editor work, no conflict question is asked");
            userMessage.append(german
                    ? " Der Begriff steht außerdem als Zweig mit Unterkarten im Konzept —"
                            + " dort entfernen ist bis zum Tree-Editor Handarbeit im"
                            + " Konzept-Editor; die Recherche dazu bleibt unabhängig davon"
                            + " unterdrückt."
                    : " The term also matches a concept BRANCH with sub-cards — removing it"
                            + " there is manual concept-editor work until the tree editor"
                            + " ships; research on it stays suppressed either way.");
            reply.addProperty("userMessage", userMessage.toString());
            technicalLog("exclude_topic -> concept BRANCH at " + conflictPath
                    + " — no removable conflict registered (manual editor work)");
            return reply.toString();
        }
        String nodeId = conceptService.nodeIdAtPath(conflictPath);
        if (nodeId == null) {
            // No stable identity for the card (recovery edge) — no removable conflict either.
            publishScopeFence();
            fireStateChanged();
            reply.addProperty("requiredResponse", "NONE");
            reply.addProperty("userMessage", userMessage.toString());
            technicalLog("exclude_topic -> concept match at " + conflictPath
                    + " has no identity — no removable conflict registered");
            return reply.toString();
        }
        String conflictId = "conflict-" + conflictIds.incrementAndGet();
        // OPEN directly: the question is part of THIS turn's visible terminal receipt — and a
        // NEW visible question always replaces a stale tombstone.
        staleDecisionTombstone = null;
        conceptConflicts.put(conflictId, new ConceptConflictRef(conceptService.currentEpoch(),
                nodeId, conceptService.snapshot().getWorkingRevision(), label, true));
        // Register the conflict BEFORE republishing the fence (gate-6 rerun finding): the old
        // order published a conflict-free fence in the exclude turn itself, so the OPEN CONCEPT
        // CONFLICT block only appeared one publish later.
        publishScopeFence();
        fireStateChanged();
        com.google.gson.JsonObject conflict = new com.google.gson.JsonObject();
        conflict.addProperty("conflictId", conflictId);
        com.google.gson.JsonArray pathArray = new com.google.gson.JsonArray();
        for (String segment : conflictPath) {
            pathArray.add(segment);
        }
        conflict.add("path", pathArray);
        reply.add("conceptConflict", conflict);
        reply.addProperty("requiredResponse", "INFORM_AND_ASK_REMOVE");
        String parent = conflictPath.size() >= 2 ? conflictPath.get(conflictPath.size() - 2) : null;
        userMessage.append(german
                ? (parent == null
                        ? " Der Begriff steht außerdem noch auf oberster Ebene im Konzept."
                        : " Der Begriff steht außerdem noch im Konzept unter „" + parent + "“.")
                        + " Soll er dort ebenfalls entfernt werden?"
                : (parent == null
                        ? " The term also still sits at the top level of the concept."
                        : " The term also still appears in the concept under \"" + parent + "\".")
                        + " Should it be removed there as well?");
        reply.addProperty("userMessage", userMessage.toString());
        technicalLog("exclude_topic -> concept conflict " + conflictId + " at " + conflictPath);
        return reply.toString();
    }

    /** The user's answer arrives as its OWN command — the reference stays host-side by id. */
    String resolveConceptConflictCommand(String conflictId, String decision) {
        ConceptConflictRef ref = conceptConflicts.get(conflictId);
        if (ref == null || !ref.open) {
            return "Unknown conflict_id \"" + conflictId + "\" — use the id exclude_topic "
                    + "reported (it is single-use).";
        }
        com.google.gson.JsonObject reply = new com.google.gson.JsonObject();
        boolean german = playbook.isGerman();
        if ("KEEP_SUPPRESSED".equalsIgnoreCase(decision)) {
            conceptConflicts.remove(conflictId);
            technicalLog("resolve_concept_conflict " + conflictId + " -> KEPT_SUPPRESSED");
            reply.addProperty("result", "KEPT_SUPPRESSED");
            reply.addProperty("userMessage", german
                    ? "Der Eintrag bleibt im Konzept stehen; die Recherche dazu bleibt "
                            + "unterdrückt."
                    : "The entry stays in the concept; research on it remains suppressed.");
            return reply.toString();
        }
        if (!"REMOVE".equalsIgnoreCase(decision)) {
            return "Unknown decision \"" + decision + "\" — allowed: REMOVE, KEEP_SUPPRESSED.";
        }
        com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
        if (service == null) {
            return "This session has no concept service.";
        }
        // Full reason re-check IMMEDIATELY before the destructive commit (V3 invariant 6):
        // the reference's epoch must still be current, the node must still exist, and the
        // underlying exclusion must still stand — a stale reference is closed, never executed.
        if (!ref.epoch.equals(service.currentEpoch())) {
            conceptConflicts.remove(conflictId);
            technicalLog("resolve_concept_conflict " + conflictId
                    + " -> REFUSED: identity epoch changed (reference discarded)");
            return "This conflict belongs to an earlier document state and cannot be executed "
                    + "anymore — nothing was removed.";
        }
        java.util.List<String> path = service.pathOfNodeId(ref.nodeId);
        if (path == null) {
            conceptConflicts.remove(conflictId);
            technicalLog("resolve_concept_conflict " + conflictId
                    + " -> node gone — nothing to remove");
            reply.addProperty("result", "KEPT_SUPPRESSED");
            reply.addProperty("reason", "the entry no longer exists in the concept");
            reply.addProperty("userMessage", german
                    ? "Der Eintrag steht nicht mehr im Konzept — es gibt nichts zu entfernen."
                    : "The entry is no longer in the concept — there is nothing to remove.");
            return reply.toString();
        }
        boolean exclusionStillStands = false;
        for (String term : currentBlacklistTerms()) {
            if (term != null && term.trim().equalsIgnoreCase(ref.label.trim())) {
                exclusionStillStands = true;
                break;
            }
        }
        if (!exclusionStillStands) {
            conceptConflicts.remove(conflictId);
            technicalLog("resolve_concept_conflict " + conflictId
                    + " -> REFUSED: the exclusion was lifted (conflict reason gone)");
            reply.addProperty("result", "KEPT_SUPPRESSED");
            reply.addProperty("reason", "the underlying exclusion no longer exists");
            reply.addProperty("userMessage", german
                    ? "Der Ausschluss besteht nicht mehr — der Eintrag bleibt unverändert im "
                            + "Konzept."
                    : "The exclusion no longer stands — the entry stays in the concept "
                            + "unchanged.");
            return reply.toString();
        }
        if (!service.isLeafAt(path)) {
            // Safety-slice double guard, part 2: re-check IMMEDIATELY before the commit — the
            // card may have grown children between the question and the user's answer. The
            // entry stays, the suppression stands, the conflict is closed honestly.
            conceptConflicts.remove(conflictId);
            technicalLog("resolve_concept_conflict " + conflictId
                    + " -> REFUSED: no longer a leaf at " + path
                    + " (kept suppressed, removal is manual editor work)");
            reply.addProperty("result", "KEPT_SUPPRESSED");
            reply.addProperty("reason", "the entry grew into a branch — a non-leaf is never "
                    + "removed by the host; use the concept editor");
            reply.addProperty("userMessage", german
                    ? "Der Eintrag „" + path.get(path.size() - 1) + "“ hat inzwischen "
                            + "Unterkarten und wird deshalb nicht automatisch entfernt — das "
                            + "geht bis zum Tree-Editor nur im Konzept-Editor. Die Recherche "
                            + "dazu bleibt unterdrückt."
                    : "The entry \"" + path.get(path.size() - 1) + "\" now has sub-cards and "
                            + "is therefore not removed automatically — until the tree editor "
                            + "that is concept-editor work. Research on it stays suppressed.");
            return reply.toString();
        }
        com.aresstack.askai.research.concept.ConceptBranchService.EditResult removed =
                service.removeNodeAt(path);
        if (!removed.isApplied()) {
            return removed.getDiagnostic().describeForModel();
        }
        conceptConflicts.remove(conflictId);
        technicalLog("resolve_concept_conflict " + conflictId + " -> REMOVED " + path
                + " revision=" + removed.getNewRevision());
        reply.addProperty("result", "REMOVED");
        com.google.gson.JsonArray pathArray = new com.google.gson.JsonArray();
        for (String segment : path) {
            pathArray.add(segment);
        }
        reply.add("path", pathArray);
        reply.addProperty("userMessage", german
                ? "Der Eintrag „" + path.get(path.size() - 1) + "“ wurde aus dem Konzept "
                        + "entfernt."
                : "The entry \"" + path.get(path.size() - 1) + "\" has been removed from the "
                        + "concept.");
        return reply.toString();
    }

    /**
     * The HOST resolves the pending conflict deterministically (yes/no answer or decision
     * button): resolve command, deterministic receipt answer, fence republished so the OPEN
     * CONCEPT CONFLICT block (and the buttons) disappear at once. Oldest conflict first — in
     * practice there is exactly one, question and answer alternate.
     */
    private String resolvePendingConflictFromHost(boolean remove) {
        String conflictId = firstOpenConflictId();
        if (conflictId == null) {
            return "rejected: no open concept conflict";
        }
        String reply = resolveConceptConflictCommand(conflictId,
                remove ? "REMOVE" : "KEEP_SUPPRESSED");
        String userMessage = userMessageOf(reply);
        sayAsAgent(userMessage != null ? userMessage : reply);
        publishScopeFence();
        fireStateChanged();
        return "handled: conflict " + conflictId
                + (remove ? " -> removed from the concept" : " -> kept (suppressed)");
    }

    /**
     * The fence's OPEN CONCEPT CONFLICT block (empty string without conflicts) — extracted so a
     * test can PROVE the follow-up turn's prompt carries the conflictId and the exact resolve
     * operation (GPT's gate-6 pin: the model must find both in its context, never invent them).
     */
    static String openConflictBlock(java.util.Map<String, java.util.List<String>> conflicts) {
        if (conflicts.isEmpty()) {
            return "";
        }
        StringBuilder open = new StringBuilder();
        open.append("\nOPEN CONCEPT CONFLICT — you already asked the user whether the "
                + "excluded topic should ALSO be removed from the concept; interpret their "
                + "next answer against that question:\n");
        synchronized (conflicts) {
            for (java.util.Map.Entry<String, java.util.List<String>> conflict
                    : conflicts.entrySet()) {
                open.append("- conflictId \"").append(conflict.getKey()).append("\": card \"")
                        .append(conflict.getValue().get(conflict.getValue().size() - 1))
                        .append("\" is still in the concept\n");
            }
        }
        open.append("If the user AGREES to the removal, answer with EXACTLY "
                + "{\"type\": \"resolve\", \"conflictId\": \"<id from above>\", "
                + "\"decision\": \"REMOVE\"}; if they DECLINE, use decision "
                + "\"KEEP_SUPPRESSED\". No other action in that turn.\n");
        return open.toString();
    }

    /** The receipt's user-facing sentence, or {@code null} when the reply is no such JSON. */
    private static String userMessageOf(String replyJson) {
        try {
            com.google.gson.JsonElement parsed = com.google.gson.JsonParser.parseString(replyJson);
            if (parsed.isJsonObject() && parsed.getAsJsonObject().has("userMessage")) {
                return parsed.getAsJsonObject().get("userMessage").getAsString();
            }
        } catch (RuntimeException notJson) {
            // fall through — the caller shows the raw reply honestly
        }
        return null;
    }

    /** How many exploration tags one offer may carry — the accessory row stays readable. */
    private static final int MAX_OFFERED_SEARCHES = 5;

    /** True while the CURRENT projection's tags came from offer_searches, not the in-band field. */
    private volatile boolean offerAuthoredProjection;

    /**
     * Gate 9 lifetime rule: with the action channel active the in-band suggestions field is
     * DELIBERATELY empty — so the turn's closing (suggestion-free) projection must not wipe the
     * tags offer_searches just set. An EMPTY incoming list keeps the offered tags (the rest of
     * the projection updates normally); a NON-empty one is a real replacement and wins. Either way
     * the orientation entries that have not run yet stay in front (see the five-argument merge).
     */
    private com.aresstack.askai.research.backend.ScopingAssistantUpdate mergeOfferedTags(
            com.aresstack.askai.research.backend.ScopingAssistantUpdate incoming) {
        com.aresstack.askai.research.backend.ScopingAssistantUpdate merged = mergedProjection(
                incoming, latestScopingProjection, offerAuthoredProjection, orientationOffer, coveredQueryTest());
        if (incoming != null && !incoming.getSearchSuggestions().isEmpty()) {
            offerAuthoredProjection = false; // a real in-band replacement ends the offer's reign
        }
        return merged;
    }

    /**
     * The merge without an orientation list and without a "done" test: the lifetime rule above alone. Kept so
     * that rule stays pinned on its own.
     */
    static com.aresstack.askai.research.backend.ScopingAssistantUpdate mergedProjection(
            com.aresstack.askai.research.backend.ScopingAssistantUpdate incoming,
            com.aresstack.askai.research.backend.ScopingAssistantUpdate current,
            boolean offerAuthored) {
        return mergedProjection(incoming, current, offerAuthored,
                java.util.Collections
                        .<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>emptyList(),
                new java.util.function.Predicate<String>() {
                    public boolean test(String query) {
                        return false;
                    }
                });
    }

    /**
     * The pure merge rule — static so the semantics stay test-pinned. The list is the orientation entries that are
     * not done, in their order, then the list the lifetime rule above yields, without done entries and without an
     * entry that is the same search ({@link com.aresstack.askai.research.plan.SearchHygiene#key}) as one already
     * taken; at most {@link #MAX_OFFERED_SEARCHES} entries, the priority is the position. The first entry is what
     * runs next (the composer placeholder and the session state take it), so an offered theme runs before the
     * review's narrower angles, and an empty incoming list no longer wipes offered themes that have not run.
     *
     * @param orientation the chat turn's offer (see {@link #orientationOffer}); may be empty
     * @param done        whether a query already ran or is blocked (see {@link #coveredBy})
     */
    static com.aresstack.askai.research.backend.ScopingAssistantUpdate mergedProjection(
            com.aresstack.askai.research.backend.ScopingAssistantUpdate incoming,
            com.aresstack.askai.research.backend.ScopingAssistantUpdate current,
            boolean offerAuthored,
            java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion> orientation,
            java.util.function.Predicate<String> done) {
        com.aresstack.askai.research.backend.ScopingAssistantUpdate base =
                lifetimeProjection(incoming, current, offerAuthored);
        if (base == null) {
            return null;
        }
        java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion> merged =
                new java.util.ArrayList<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>();
        java.util.Set<String> taken = new java.util.HashSet<String>();
        if (orientation != null) {
            for (com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion entry : orientation) {
                takeUnlessDone(entry, merged, taken, done);
            }
        }
        for (com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion entry
                : base.getSearchSuggestions()) {
            takeUnlessDone(entry, merged, taken, done);
        }
        return new com.aresstack.askai.research.backend.ScopingAssistantUpdate(base.getPhaseId(), merged,
                base.getAdviceRecommendation(), base.getAdviceReason());
    }

    /** Appends {@code entry} renumbered, unless the list is full, it has no query, is done or repeats a search. */
    private static void takeUnlessDone(
            com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion entry,
            java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion> merged,
            java.util.Set<String> taken, java.util.function.Predicate<String> done) {
        if (entry == null || merged.size() >= MAX_OFFERED_SEARCHES) {
            return;
        }
        String query = entry.getQuery().trim();
        if (query.isEmpty() || (done != null && done.test(query))) {
            return;
        }
        String key = com.aresstack.askai.research.plan.SearchHygiene.key(query);
        if (!taken.add(key.isEmpty() ? query.toLowerCase(java.util.Locale.ROOT) : key)) {
            return;
        }
        merged.add(new com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion(
                entry.getQuery(), entry.getPurpose(), merged.size() + 1));
    }

    /** The lifetime rule above: which projection's fields and list a new projection leaves standing. */
    private static com.aresstack.askai.research.backend.ScopingAssistantUpdate lifetimeProjection(
            com.aresstack.askai.research.backend.ScopingAssistantUpdate incoming,
            com.aresstack.askai.research.backend.ScopingAssistantUpdate current,
            boolean offerAuthored) {
        if (incoming == null) {
            return current;
        }
        if (!incoming.getSearchSuggestions().isEmpty()) {
            return incoming;
        }
        if (offerAuthored && current != null && !current.getSearchSuggestions().isEmpty()) {
            return new com.aresstack.askai.research.backend.ScopingAssistantUpdate(
                    incoming.getPhaseId(), current.getSearchSuggestions(),
                    incoming.getAdviceRecommendation(), incoming.getAdviceReason());
        }
        return incoming;
    }

    /**
     * The search-offer command (gate 8b): the model authored the suggestions, the HOST renders
     * them — the same yellow tags the in-band field used to feed, now set as the current scoping
     * projection (display state; a later projection replaces it, exactly like a model turn's).
     * The offer also becomes the orientation list ({@link #orientationOffer}) that later reviews put first. A later
     * offer replaces that list whole, without carrying over the old offer's unrun entries: a new offer is the
     * chat's answer to the user's latest words, which may have dropped a theme on purpose.
     */
    String offerSearchesCommand(String suggestionsJson) {
        java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>
                suggestions = parseOfferedSearches(suggestionsJson);
        if (suggestions.isEmpty()) {
            return "No usable suggestion — every entry needs a non-empty \"query\". Example: "
                    + "[{\"query\":\"<topic> basics overview\","
                    + "\"purpose\":\"<core aspect>\"}]";
        }
        orientationOffer = java.util.Collections.unmodifiableList(
                new java.util.ArrayList<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>(
                        suggestions));
        latestScopingProjection = new com.aresstack.askai.research.backend.ScopingAssistantUpdate(
                state.getPhaseId(), suggestions, "", "");
        offerAuthoredProjection = true; // the closing empty projection must not wipe these tags
        persistOrientationOffer(orientationOffer);
        persistScopingProjection(latestScopingProjection);
        technicalLog("offer_searches -> OFFERED " + suggestions.size() + " tags");
        fireStateChanged();
        com.google.gson.JsonObject reply = new com.google.gson.JsonObject();
        reply.addProperty("result", "OFFERED");
        reply.addProperty("count", suggestions.size());
        return reply.toString();
    }

    /**
     * scope_probe (AP3): the READ-ONLY closure sensor. Pins the effective-fence fingerprint
     * (scope revision + concept epoch#revision — the SAME pair the conversation policy trusts),
     * snapshots the anchors, embeds every term with the current embedding snapshot and lets
     * {@link com.aresstack.askai.research.scope.ScopeProbeService} judge them. It mutates
     * NOTHING: no concept card, no blacklist, no mission, no ScopeCheckReport, no workflow
     * state. Shares the sweep's single-flight flag so probe and sweep never race the anchor
     * vector cache.
     */
    String scopeProbeCommand(java.util.List<String> terms) {
        final com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        if (coordinator == null || !coordinator.isUsable() || handle == null
                || productiveResources == null || productiveResources.isClosed()) {
            return null; // no scope system — the tool answers honestly
        }
        // The probe is the CLOSURE-CHECK sensor (AP3 drill). The prompt says so, but the PR #19
        // live acceptance saw gemma4:e2b probe in the FIRST turn of both topics, and the sensor
        // lock then turned the whole opening answer into a probe summary. Machinery now: outside
        // CLOSURE_CHECK the host refuses the measurement before any embedding runs, with a
        // teaching rejection the loop hands back to the model (a REJECTED round, no lock).
        ConversationPolicyProjection.Stage stage = conversationPolicyStage;
        if (stage != null && stage != ConversationPolicyProjection.Stage.CLOSURE_CHECK) {
            technicalLog("scope_probe -> PROBE_REFUSED stage=" + stage.name()
                    + " (the probe is the closure-check sensor only)");
            return ConversationPolicyProjection.probeRefusal(stage);
        }
        com.aresstack.askai.agent.model.embedding.EmbeddingEndpointDescriptor descriptor =
                productiveResources.getEmbeddingDescriptor();
        if (descriptor == null) {
            technicalLog("scope_probe -> PROBE_UNAVAILABLE (no embedding model)");
            return "PROBE_UNAVAILABLE: no embedding model is configured — tell the user the "
                    + "measurement is unavailable; do not guess.";
        }
        if (!scopeSweepInFlight.compareAndSet(false, true)) {
            technicalLog("scope_probe -> PROBE_UNAVAILABLE (a scope check is running)");
            return "PROBE_UNAVAILABLE: a scope check is running — probe again after it "
                    + "finished.";
        }
        try {
            // Pin the fingerprint FIRST, then snapshot — a mutation after the pin fails the
            // final recheck, so a mixed snapshot can never read as current.
            final String pinned = fenceFingerprintNow();
            com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft =
                    coordinator.current();
            com.aresstack.askai.research.concept.ConceptBranchService conceptService =
                    conceptBranchService();
            java.util.List<com.aresstack.askai.research.domain.scope.ScopeAnchor> conceptAnchors =
                    com.aresstack.askai.research.scope.ConceptAnchorProjection.anchorsOf(
                            conceptService == null ? null
                                    : conceptService.snapshot().getDocumentJson(), draft);
            java.util.List<com.aresstack.askai.research.domain.scope.ScopeAnchor> fenceAnchors =
                    com.aresstack.askai.research.scope.ScopeSweepPlanAssembler.combinedAnchors(
                            draft, conceptAnchors);
            java.util.Map<String, String> labels = new java.util.LinkedHashMap<String, String>();
            for (com.aresstack.askai.research.domain.scope.ScopeAnchor anchor : fenceAnchors) {
                labels.put(anchor.getAnchorId(), anchor.getSemanticText());
            }
            com.aresstack.askai.research.scope.EmbeddingSnapshotSweepEmbedder embedder =
                    new com.aresstack.askai.research.scope.EmbeddingSnapshotSweepEmbedder(
                            descriptor);
            java.util.List<com.aresstack.askai.research.domain.scope
                    .ScopeFenceEvaluator.AnchorVector> anchorVectors;
            try {
                anchorVectors = new com.aresstack.askai.research.store.ScopeAnchorVectorIndex(
                        new java.io.File(productiveResources.getProjectContext()
                                .getProjectDirectory(), "scope-anchor-vectors.json"))
                        .vectorsFor(fenceAnchors, embedder.modelFingerprint(), embedder);
            } catch (java.io.IOException indexFailed) {
                technicalLog("scope_probe -> PROBE_FAILED anchor index: "
                        + indexFailed.getMessage());
                return "PROBE_FAILED: anchor vector index failed — the measurement is "
                        + "unavailable right now.";
            } catch (RuntimeException embeddingBroke) {
                technicalLog("scope_probe -> PROBE_FAILED anchor index: " + embeddingBroke);
                return "PROBE_FAILED: anchor embedding failed — the measurement is "
                        + "unavailable right now.";
            }
            com.aresstack.askai.research.scope.ScopeProbeService.Result result =
                    com.aresstack.askai.research.scope.ScopeProbeService.run(terms,
                            com.aresstack.askai.research.host.ResearchRuntimeSettings
                                    .scopeProbeMaxTerms(),
                            anchorVectors, labels, embedder,
                            com.aresstack.askai.research.host.ResearchRuntimeSettings
                                    .loadScopeSweepConfiguration(getHostStateStore())
                                    .fenceThresholds,
                            pinned,
                            new com.aresstack.askai.research.scope.ScopeProbeService
                                    .FenceFingerprint() {
                                public String current() {
                                    return fenceFingerprintNow();
                                }
                            });
            for (String line : result.logLines()) {
                technicalLog(line);
            }
            return result.receipt();
        } finally {
            scopeSweepInFlight.set(false);
        }
    }

    // ------------------------------------------------ SC1 search-scope control (sensor lane)
    /** One pinned, immutable search-run snapshot — SC1's "a running search never goes stale". */
    private static final class SearchScopeSnapshot {
        final java.util.List<com.aresstack.askai.research.domain.scope
                .ScopeFenceEvaluator.AnchorVector> anchorVectors;
        final java.util.Map<String, String> labelsById;
        final com.aresstack.askai.research.scope.EmbeddingSnapshotSweepEmbedder embedder;
        final com.aresstack.askai.research.domain.scope.ScopeFenceEvaluator.Thresholds
                thresholds;

        SearchScopeSnapshot(java.util.List<com.aresstack.askai.research.domain.scope
                .ScopeFenceEvaluator.AnchorVector> anchorVectors,
                java.util.Map<String, String> labelsById,
                com.aresstack.askai.research.scope.EmbeddingSnapshotSweepEmbedder embedder,
                com.aresstack.askai.research.domain.scope.ScopeFenceEvaluator.Thresholds
                        thresholds) {
            this.anchorVectors = anchorVectors;
            this.labelsById = labelsById;
            this.embedder = embedder;
            this.thresholds = thresholds;
        }
    }

    /** Live run snapshots by opaque handle — transient, cleared with the session. */
    private final java.util.Map<String, SearchScopeSnapshot> searchScopeSnapshots =
            java.util.Collections.synchronizedMap(
                    new java.util.LinkedHashMap<String, SearchScopeSnapshot>());

    /**
     * SC1 begin: pin ONE immutable snapshot of the effective fence (Concept → CANONICAL_IN,
     * Blacklist → CANONICAL_OUT via ConceptAnchorProjection — never legacy PROVISIONAL truth).
     * Zero OUT anchors = INACTIVE fast path (no embeddings, baseline search behaviour); a
     * broken infrastructure WITH an OUT anchor answers UNAVAILABLE — the fence never silently
     * disappears.
     */
    String searchScopeBegin() {
        String line = searchScopeBeginLine();
        if (line.startsWith("UNAVAILABLE")) {
            return line; // the run ends fail-closed anyway
        }
        // PR 12: the typed entries ride the SAME pinned snapshot as a second line — the runtime's
        // deterministic term and domain filter, which needs no embedding model.
        com.aresstack.askai.research.domain.scope.TypedBlacklist typed =
                com.aresstack.askai.research.domain.scope.TypedBlacklist.of(currentScopeDraft());
        com.google.gson.JsonArray entries = new com.google.gson.JsonArray();
        for (String entry : typed.entries()) {
            entries.add(entry);
        }
        // Shops, marketplaces and document re-uploads are never sources (Search tab, default on): they ride the
        // same snapshot as host entries, so the runtime's deterministic host filter skips them at SERP and page.
        int builtIn = 0;
        if (com.aresstack.askai.research.host.ResearchRuntimeSettings.loadSkipNonSourceHosts(hostStateStore)) {
            for (String host : com.aresstack.askai.research.domain.scope.NonSourceHosts.DEFAULT) {
                if (!typed.entries().contains(host)) {
                    entries.add(host);
                    builtIn++;
                }
            }
        }
        technicalLog("search-blacklist snapshot entries=" + typed.entries().size() + " nonSourceHosts=" + builtIn);
        return line + "\n"
                + com.aresstack.askai.research.runtime.acquire.ServiceSearchScopeControlPort.BLACKLIST_PREFIX
                + entries;
    }

    private String searchScopeBeginLine() {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        if (coordinator == null || !coordinator.isUsable() || productiveResources == null
                || productiveResources.isClosed()) {
            return "INACTIVE outAnchors=0"; // no scope system = nothing negotiated OUT
        }
        com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft =
                coordinator.current();
        com.aresstack.askai.research.concept.ConceptBranchService conceptService =
                conceptBranchService();
        java.util.List<com.aresstack.askai.research.domain.scope.ScopeAnchor> conceptAnchors =
                com.aresstack.askai.research.scope.ConceptAnchorProjection.anchorsOf(
                        conceptService == null ? null
                                : conceptService.snapshot().getDocumentJson(), draft);
        java.util.List<com.aresstack.askai.research.domain.scope.ScopeAnchor> fenceAnchors =
                com.aresstack.askai.research.scope.ScopeSweepPlanAssembler.combinedAnchors(
                        draft, conceptAnchors);
        int outAnchors = 0;
        int inAnchors = 0;
        java.util.Map<String, String> labels = new java.util.LinkedHashMap<String, String>();
        for (com.aresstack.askai.research.domain.scope.ScopeAnchor anchor : fenceAnchors) {
            labels.put(anchor.getAnchorId(), anchor.getSemanticText());
            if (anchor.getMembership()
                    == com.aresstack.askai.research.domain.scope.ScopeAnchor.Membership.OUT) {
                outAnchors++;
            } else if (anchor.getMembership()
                    == com.aresstack.askai.research.domain.scope.ScopeAnchor.Membership.IN) {
                inAnchors++;
            }
        }
        // SC2a capability split: the OUT filter and the IN affinity are SEPARATE truths —
        // positive concept steering must work with an EMPTY blacklist, and SC1's fail-closed
        // guarantee must never soften because SC2 is a comfort heuristic.
        boolean outFilter = outAnchors > 0;
        boolean inAffinity = inAnchors > 0;
        if (!outFilter && !inAffinity) {
            technicalLog("search-scope INACTIVE (no anchors)");
            return "INACTIVE outAnchors=0";
        }
        com.aresstack.askai.agent.model.embedding.EmbeddingEndpointDescriptor descriptor =
                productiveResources.getEmbeddingDescriptor();
        if (descriptor == null) {
            if (outFilter) {
                technicalLog("search-scope UNAVAILABLE (no embedding model, outAnchors="
                        + outAnchors + ")");
                return "UNAVAILABLE no embedding model";
            }
            // Pure IN affinity is a measurement, never a boundary: degrade to baseline.
            technicalLog("search-scope INACTIVE (inAffinity unavailable: no embedding model)");
            return "INACTIVE inAffinity unavailable";
        }
        com.aresstack.askai.research.scope.EmbeddingSnapshotSweepEmbedder embedder =
                new com.aresstack.askai.research.scope.EmbeddingSnapshotSweepEmbedder(
                        descriptor);
        java.util.List<com.aresstack.askai.research.domain.scope
                .ScopeFenceEvaluator.AnchorVector> anchorVectors;
        try {
            anchorVectors = new com.aresstack.askai.research.store.ScopeAnchorVectorIndex(
                    new java.io.File(productiveResources.getProjectContext()
                            .getProjectDirectory(), "scope-anchor-vectors.json"))
                    .vectorsFor(fenceAnchors, embedder.modelFingerprint(), embedder);
        } catch (java.io.IOException indexFailed) {
            if (outFilter) {
                technicalLog("search-scope UNAVAILABLE (anchor index: "
                        + indexFailed.getMessage() + ")");
                return "UNAVAILABLE anchor index failed";
            }
            technicalLog("search-scope INACTIVE (inAffinity unavailable: anchor index "
                    + indexFailed.getMessage() + ")");
            return "INACTIVE inAffinity unavailable";
        } catch (RuntimeException embeddingBroke) {
            if (outFilter) {
                technicalLog("search-scope UNAVAILABLE (anchor embedding: "
                        + embeddingBroke + ")");
                return "UNAVAILABLE anchor embedding failed";
            }
            technicalLog("search-scope INACTIVE (inAffinity unavailable: anchor embedding "
                    + embeddingBroke + ")");
            return "INACTIVE inAffinity unavailable";
        }
        String handle = "ss-" + java.util.UUID.randomUUID();
        searchScopeSnapshots.put(handle, new SearchScopeSnapshot(anchorVectors, labels,
                embedder,
                com.aresstack.askai.research.host.ResearchRuntimeSettings
                        .loadScopeSweepConfiguration(getHostStateStore()).fenceThresholds));
        String description = "scopeRev=" + draft.getRevision() + " concept=" + conceptStamp()
                + " embedding=" + embedder.modelFingerprint()
                + " inAnchors=" + inAnchors + " outAnchors=" + outAnchors
                + " outFilter=" + outFilter + " inAffinity=" + inAffinity;
        technicalLog("search-scope snapshot " + description);
        return "ACTIVE handle=" + handle + " " + description;
    }

    /** SC1 evaluate: ONE batch against the pinned snapshot; per-item verdict lines. */
    String searchScopeEvaluate(String handle, String lane, String itemsJson) {
        SearchScopeSnapshot snapshot = searchScopeSnapshots.get(handle);
        if (snapshot == null) {
            return "UNKNOWN_HANDLE";
        }
        java.util.List<com.aresstack.askai.research.scope.SearchScopeGate.Item> items =
                new java.util.ArrayList<com.aresstack.askai.research.scope
                        .SearchScopeGate.Item>();
        try {
            com.google.gson.JsonElement parsed =
                    com.google.gson.JsonParser.parseString(itemsJson == null ? "" : itemsJson);
            for (com.google.gson.JsonElement element : parsed.getAsJsonArray()) {
                com.google.gson.JsonObject object = element.getAsJsonObject();
                items.add(new com.aresstack.askai.research.scope.SearchScopeGate.Item(
                        object.has("id") ? object.get("id").getAsString() : "",
                        object.has("text") ? object.get("text").getAsString() : ""));
            }
        } catch (RuntimeException malformed) {
            return "UNAVAILABLE malformed items_json";
        }
        java.util.List<com.aresstack.askai.research.scope.SearchScopeGate.Decision> decisions;
        try {
            decisions = com.aresstack.askai.research.scope.SearchScopeGate.evaluate(items,
                    snapshot.anchorVectors, snapshot.labelsById, snapshot.embedder,
                    snapshot.thresholds);
        } catch (RuntimeException infrastructure) {
            // Fail-closed: with OUT anchors present a broken filter ends the run typed —
            // never a silent return to unfiltered search.
            technicalLog("search-scope " + lane + " -> UNAVAILABLE (" + infrastructure + ")");
            return "UNAVAILABLE " + infrastructure.getMessage();
        }
        int out = 0;
        int unclassified = 0;
        int nearIn = 0;
        StringBuilder reply = new StringBuilder();
        for (com.aresstack.askai.research.scope.SearchScopeGate.Decision decision : decisions) {
            reply.append('\n').append(decision.verdict.name());
            if (decision.verdict
                    == com.aresstack.askai.research.scope.SearchScopeGate.Verdict.OUT) {
                out++;
                reply.append(" nearest=\"").append(decision.nearestOutLabel).append('"');
                technicalLog("search-scope skip " + lane + " nearest=\""
                        + decision.nearestOutLabel + "\" id=" + decision.id);
            } else if (decision.verdict
                    == com.aresstack.askai.research.scope.SearchScopeGate.Verdict
                            .UNCLASSIFIED) {
                unclassified++;
            } else if (decision.nearIn) {
                // SC2a shadow: the IN side of the same reading, observation only.
                nearIn++;
                reply.append(" in=NEAR");
                if (decision.nearestInLabel != null) {
                    reply.append(" nearest_in=\"").append(decision.nearestInLabel)
                            .append('"');
                }
            }
            reply.append(" id=").append(decision.id);
        }
        technicalLog("search-scope " + lane + " items=" + decisions.size()
                + " kept=" + (decisions.size() - out - unclassified) + " out=" + out
                + " nearIn=" + nearIn
                + (unclassified > 0 ? " unclassified=" + unclassified : ""));
        return "EVALUATED items=" + decisions.size() + reply;
    }

    /** SC1 end: release the run snapshot (best effort; session teardown clears leftovers). */
    String searchScopeEnd(String handle) {
        searchScopeSnapshots.remove(handle);
        return "ENDED";
    }

    /** The scope snapshot the plan's nearness log reads against, and the fence it was pinned for. */
    private volatile String planGateHandle;
    private volatile String planGateFence = "";
    private volatile boolean planGateInAffinity;

    /**
     * Component 4 of the component plan (2026-11-21): how near a search query lies to the mind map, computed with the
     * scope check of the frozen concept and written to the technical log (the similarity to the nearest concept node
     * and to the nearest exclusion). It is never a reason to reject: the search hygiene rejects only for the form, a
     * repeat or the blacklist ({@link com.aresstack.askai.research.plan.SearchHygiene}). Only while
     * {@code research.plan.queryNeedsConceptNearness} is switched on (default off, for comparisons) does the old rule
     * answer: a query on the canonical OUT side, or near no concept node at all, is rejected. {@code null} = no
     * objection.
     */
    String planQueryNearness(String query) {
        boolean oldRule = com.aresstack.askai.research.host.ResearchRuntimeSettings
                .loadPlanQueryNeedsConceptNearness(hostStateStore);
        String fence = fenceFingerprintNow();
        String handle = planGateHandle;
        if (handle == null || !fence.equals(planGateFence) || !searchScopeSnapshots.containsKey(handle)) {
            if (handle != null) {
                searchScopeEnd(handle);
            }
            String begin = searchScopeBeginLine();
            if (!begin.startsWith("ACTIVE handle=")) {
                planGateHandle = null;
                technicalLog("search-hygiene nearness of \"" + query + "\": no scope check (" + begin + ")");
                return null;
            }
            handle = begin.substring("ACTIVE handle=".length()).split(" ")[0];
            planGateHandle = handle;
            planGateFence = fence;
            planGateInAffinity = begin.contains("inAffinity=true");
        }
        SearchScopeSnapshot snapshot = searchScopeSnapshots.get(handle);
        if (snapshot == null) {
            technicalLog("search-hygiene nearness of \"" + query + "\": no scope snapshot");
            return null;
        }
        com.aresstack.askai.research.scope.SearchScopeGate.Decision decision;
        try {
            decision = com.aresstack.askai.research.scope.SearchScopeGate.evaluate(
                    java.util.Collections.singletonList(
                            new com.aresstack.askai.research.scope.SearchScopeGate.Item("q", query)),
                    snapshot.anchorVectors, snapshot.labelsById, snapshot.embedder, snapshot.thresholds).get(0);
        } catch (RuntimeException unavailable) {
            technicalLog("search-hygiene nearness of \"" + query + "\": unavailable (" + unavailable.getMessage()
                    + ")");
            return oldRule ? NEARNESS_UNAVAILABLE + unavailable.getMessage() + ")" : null;
        }
        technicalLog("search-hygiene nearness of \"" + query + "\": " + nearnessLine(decision, snapshot.labelsById)
                + (oldRule ? " (old similarity rule on)" : " (logged only)"));
        if (!oldRule) {
            return null;
        }
        if (decision.verdict == com.aresstack.askai.research.scope.SearchScopeGate.Verdict.OUT) {
            return NEARNESS_OUT + decision.nearestOutLabel + ")";
        }
        if (decision.verdict == com.aresstack.askai.research.scope.SearchScopeGate.Verdict.KEEP
                && planGateInAffinity && !decision.nearIn) {
            return NEARNESS_FENCE;
        }
        return null;
    }

    /** How {@link #planQueryNearness} begins its reason when the scope check fails (the old similarity rule). */
    private static final String NEARNESS_UNAVAILABLE = "scope check unavailable (";
    /** How {@link #planQueryNearness} begins its reason for a query nearest an exclusion. */
    private static final String NEARNESS_OUT = "outside scope (nearest exclusion: ";
    /** The reason of {@link #planQueryNearness} for a query near no concept node inside the Weidezaun. */
    private static final String NEARNESS_FENCE = "outside the Weidezaun: near no concept node of the mind map";

    /**
     * The chat line of the queries the search hygiene turned away ({@code query -> reason}), in the session's
     * language: in German each reason in German ({@link #rejectionGerman}) and the queries in German quotes, as
     * written.
     */
    static String planRejectedLine(java.util.Map<String, String> rejected, boolean german) {
        StringBuilder line = german
                ? new StringBuilder("Suchplan: ").append(count(rejected.size(), "Suche", "Suchen"))
                .append(" von der Suchhygiene abgelehnt (Wiederholung, Sperrliste oder Form):")
                : new StringBuilder("Search plan: ").append(rejected.size())
                .append(rejected.size() == 1 ? " query" : " queries")
                .append(" rejected by the search hygiene (repeat, blacklist or form):");
        for (java.util.Map.Entry<String, String> r : rejected.entrySet()) {
            if (german) {
                line.append("\n- „").append(r.getKey()).append("“: ").append(rejectionGerman(r.getValue()));
            } else {
                line.append("\n- \"").append(r.getKey()).append("\": ").append(r.getValue());
            }
        }
        return line.toString();
    }

    /**
     * A query's rejection reason as the plan reports it (English, as stored), in German: the search hygiene's
     * ({@link com.aresstack.askai.research.plan.SearchHygiene#germanReason}) and the nearness of the old similarity
     * rule ({@link #planQueryNearness}); the earlier search, the blacklist entry and the exclusion as written, a
     * scope check's technical message left to the log. Any other text as it is.
     */
    static String rejectionGerman(String reason) {
        String text = reason == null ? "" : reason;
        String hygiene = com.aresstack.askai.research.plan.SearchHygiene.germanReason(text);
        if (hygiene != null) {
            return hygiene;
        }
        if (text.startsWith(NEARNESS_UNAVAILABLE) && text.endsWith(")")) {
            return "Prüfung gegen den Scope nicht verfügbar";
        }
        if (text.startsWith(NEARNESS_OUT) && text.endsWith(")")) {
            return "außerhalb des Scopes (nächster Ausschluss: „"
                    + text.substring(NEARNESS_OUT.length(), text.length() - 1) + "“)";
        }
        if (NEARNESS_FENCE.equals(text)) {
            return "außerhalb des Weidezauns: keinem Thema der Mindmap nahe";
        }
        return text;
    }

    /** The reading of one query for the log: the nearest concept node and exclusion with their similarity. */
    static String nearnessLine(com.aresstack.askai.research.scope.SearchScopeGate.Decision decision,
                               java.util.Map<String, String> labelsById) {
        com.aresstack.askai.research.domain.scope.ScopeFenceEvaluator.Reading reading = decision.reading;
        if (reading == null) {
            return decision.verdict.name().toLowerCase(java.util.Locale.ROOT);
        }
        StringBuilder line = new StringBuilder(reading.hint.name().toLowerCase(java.util.Locale.ROOT));
        if (reading.nearestInAnchorId != null) {
            line.append(", concept node \"").append(label(labelsById, reading.nearestInAnchorId)).append("\" ")
                    .append(String.format(java.util.Locale.ROOT, "%.3f", reading.nearestInSimilarity));
        }
        if (reading.nearestOutAnchorId != null) {
            line.append(", exclusion \"").append(label(labelsById, reading.nearestOutAnchorId)).append("\" ")
                    .append(String.format(java.util.Locale.ROOT, "%.3f", reading.nearestOutSimilarity));
        }
        return line.toString();
    }

    private static String label(java.util.Map<String, String> labelsById, String anchorId) {
        String label = labelsById == null ? null : labelsById.get(anchorId);
        return label == null || label.trim().isEmpty() ? anchorId : label;
    }

    /** The effective-fence fingerprint: scope revision + concept epoch#revision. */
    private String fenceFingerprintNow() {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator =
                scopeCoordinator();
        String scopePart = coordinator == null || !coordinator.isUsable()
                ? "gone" : String.valueOf(coordinator.current().getRevision());
        return scopePart + "|" + conceptStamp();
    }

    /** Lenient parse of {@code [{"query":..,"purpose":..},..]}; broken entries are dropped. */
    static java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>
            parseOfferedSearches(String suggestionsJson) {
        java.util.List<com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion>
                suggestions = new java.util.ArrayList<com.aresstack.askai.research.backend
                        .ScopingAssistantUpdate.Suggestion>();
        if (suggestionsJson == null) {
            return suggestions;
        }
        try {
            com.google.gson.JsonElement parsed =
                    com.google.gson.JsonParser.parseString(suggestionsJson);
            if (!parsed.isJsonArray()) {
                return suggestions;
            }
            for (com.google.gson.JsonElement element : parsed.getAsJsonArray()) {
                if (!element.isJsonObject() || suggestions.size() >= MAX_OFFERED_SEARCHES) {
                    continue;
                }
                com.google.gson.JsonObject suggestion = element.getAsJsonObject();
                String query = suggestion.has("query") && suggestion.get("query").isJsonPrimitive()
                        ? suggestion.get("query").getAsString().trim() : "";
                if (query.isEmpty()) {
                    continue;
                }
                String purpose = suggestion.has("purpose")
                        && suggestion.get("purpose").isJsonPrimitive()
                        ? suggestion.get("purpose").getAsString().trim() : "";
                suggestions.add(new com.aresstack.askai.research.backend.ScopingAssistantUpdate
                        .Suggestion(query, purpose, suggestions.size() + 1));
            }
        } catch (RuntimeException notJson) {
            suggestions.clear();
        }
        return suggestions;
    }

    /** The blacklist truth for the concept tools: excluded labels/ids + plain exclusions. */
    java.util.List<String> currentBlacklistTerms() {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        if (coordinator == null || !coordinator.isUsable()) {
            return java.util.Collections.emptyList();
        }
        com.aresstack.askai.research.domain.scope.ResearchScopeDraft draft = coordinator.current();
        java.util.LinkedHashSet<String> terms = new java.util.LinkedHashSet<String>();
        for (com.aresstack.askai.research.domain.scope.ScopeFacet facet : draft.excludedFacets()) {
            terms.add(facet.getLabel());
            terms.add(facet.getFacetId());
        }
        terms.addAll(draft.getExclusions());
        terms.remove("");
        return new java.util.ArrayList<String>(terms);
    }

    /** Exact-name concept conflict of an excluded topic, or {@code null} (concept-less/fake ok). */
    private java.util.List<String> conceptConflictPathOf(String topic) {
        com.aresstack.askai.research.concept.ConceptBranchService service = conceptBranchService();
        if (service == null) {
            return null;
        }
        return com.aresstack.askai.research.concept.ConceptTopicScanner.findExactPath(
                service.snapshot().getDocumentJson(), topic);
    }

    /**
     * KISS mission bookkeeping (live-gate 4): the FIRST user message becomes the mission — the
     * fence calibration needs one, and four gates proved the model will not reliably send
     * setMission. The user (or the model, on a restated goal) can refine it later.
     */
    private void recordMissionIfAbsent(String text) {
        String mission = text == null ? "" : text.trim();
        if (mission.isEmpty()) {
            return;
        }
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        if (coordinator == null || !coordinator.isUsable()
                || !coordinator.current().getMission().isEmpty()) {
            return;
        }
        if (mission.length() > MISSION_FROM_MESSAGE_LIMIT) {
            // the first message as the mission: whole sentences only (the live run of 2026-11-09 froze "… Arb")
            int cut = -1;
            for (char end : new char[] {'.', '!', '?', '\n'}) {
                cut = Math.max(cut, mission.lastIndexOf(end, MISSION_FROM_MESSAGE_LIMIT - 1));
            }
            int space = mission.lastIndexOf(' ', MISSION_FROM_MESSAGE_LIMIT - 1);
            mission = mission.substring(0, cut > 0 ? cut + 1 : space > 0 ? space : MISSION_FROM_MESSAGE_LIMIT).trim();
        }
        com.aresstack.askai.research.scope.ScopeUpdateResult applied = coordinator.apply(
                new com.aresstack.askai.research.domain.scope.ScopePatch(
                        java.util.Collections.singletonList(
                                com.aresstack.askai.research.domain.scope.ScopePatchOperations
                                        .setMission(mission))),
                java.util.Collections.<com.aresstack.askai.research.domain.scope
                        .UnresolvedScopeIssue>emptyList());
        if (applied.isApplied()) {
            technicalLog("scope update -> APPLIED: mission recorded from the user's first message");
        }
    }

    /** A stable, short, lowercase-ascii id from a human term (runtime keeps its own copy). */
    private static String slugOf(String label) {
        String lower = label.toLowerCase(java.util.Locale.ROOT)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        StringBuilder sb = new StringBuilder();
        boolean gap = false;
        for (int index = 0; index < lower.length() && sb.length() < 40; index++) {
            char character = lower.charAt(index);
            if ((character >= 'a' && character <= 'z') || (character >= '0' && character <= '9')) {
                if (gap && sb.length() > 0) {
                    sb.append('-');
                }
                sb.append(character);
                gap = false;
            } else {
                gap = true;
            }
        }
        return sb.toString();
    }

    private void reportScopeProblem(final String message) {
        System.err.println("[research-scope] " + message);
        if (sink == null) {
            return;
        }
        final String problemId = publish("scope-update-" + playbookMessageIds.incrementAndGet());
        uiExecutor.execute(new Runnable() {
            public void run() {
                if (!disposed) {
                    sink.showProblem(problemId, message);
                }
            }
        });
    }

    /**
     * Send the AUTHORITATIVE scope to the runtime before a turn. The host owns the draft; without this the
     * model would rebuild the scope from the chat history and lose earlier decisions in the process.
     */
    /** The host-said scope-check question, carried on the fence so the model knows it asked. */
    private volatile String lastScopeCheckQuestion = "";

    /**
     * The Weidezaun as the query planner and the page workers read it: the rendered scope of the book, without the
     * conversation blocks the chat assistant gets. "" when there is no usable scope.
     */
    private String researchArea() {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        if (coordinator == null || !coordinator.isUsable()) {
            return "";
        }
        String area = com.aresstack.askai.research.domain.scope.ResearchScopeFenceView.render(coordinator.current(),
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadLengthFromMission(hostStateStore));
        return area == null ? "" : area.trim();
    }

    private void publishScopeFence() {
        com.aresstack.askai.research.scope.ResearchScopeCoordinator coordinator = scopeCoordinator();
        if (coordinator == null || handle == null || disposed || !coordinator.isUsable()) {
            return;
        }
        String fence = com.aresstack.askai.research.domain.scope.ResearchScopeFenceView.render(
                coordinator.current(),
                com.aresstack.askai.research.host.ResearchRuntimeSettings.loadLengthFromMission(hostStateStore));
        if (!lastScopeCheckQuestion.isEmpty()) {
            fence = fence + "\nLAST SCOPE CHECK — the assistant already asked the user this "
                    + "question; interpret their next answer against it:\n"
                    + lastScopeCheckQuestion + "\n";
        }
        // Gate-6 fix: the exclude turn is TERMINAL, so the model never saw the tool receipt —
        // without this block it cannot know the conflictId when the user answers the removal
        // question. The fence (the model's per-turn scope truth) carries every open conflict.
        // (The host intercepts unambiguous yes/no answers itself; this block guides the model
        // through everything ELSE said while a conflict is open.)
        fence = fence + openConflictBlock(openConflictPaths());
        // The ratified conversation policy travels in the same host envelope, but its header
        // states explicitly that it is guidance — never part of the Weidezaun itself.
        fence = fence + conversationPolicyBlock;
        backend.submitServiceCommand(handle,
                com.aresstack.askai.research.search.ResearchServiceCommandWire.setScope(fence));
    }

    /** The journal file of this research project, or null (fake mode / no project context). */
    private java.io.File journalFile() {
        return productiveResources == null ? null
                : new java.io.File(productiveResources.getProjectContext().getProjectDirectory(),
                        "phase-journal.json");
    }

    /** Write the journal off the caller thread; a failure costs attribution only, never conversation. */
    private void persistJournal() {
        final java.io.File target = journalFile();
        if (target == null || journalWriteExecutor.isShutdown()) {
            return;
        }
        final String json = journal.toJson();
        try {
            journalWriteExecutor.execute(new Runnable() {
                public void run() {
                    writeJournal(target, json);
                }
            });
        } catch (java.util.concurrent.RejectedExecutionException closing) {
            // the session is shutting down — the attribution of this last message is simply not persisted
        }
    }

    /** Write the journal now, on the caller's thread (a transition effect's result precedes its done record). */
    private void persistJournalNow() {
        final java.io.File target = journalFile();
        if (target == null || journalWriteExecutor.isShutdown()) {
            return;
        }
        final String json = journal.toJson();
        try {
            // the same ordered executor as persistJournal(), so an older queued snapshot can never
            // overwrite this one; waiting keeps the effect's result ahead of its done record
            journalWriteExecutor.submit(new Runnable() {
                public void run() {
                    writeJournal(target, json);
                }
            }).get(15, java.util.concurrent.TimeUnit.SECONDS);
        } catch (java.util.concurrent.RejectedExecutionException closing) {
            // shutting down
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (java.util.concurrent.ExecutionException | java.util.concurrent.TimeoutException failed) {
            System.err.println("[research-journal] ordered write failed: " + failed.getMessage());
        }
    }

    /** PR 06: written atomically and flushed before the rename. */
    private static synchronized void writeJournal(java.io.File target, String json) {
        try {
            com.aresstack.askai.research.transition.AtomicFiles.write(target, json);
        } catch (java.io.IOException writeFailed) {
            System.err.println("[research-journal] could not persist the phase attribution ("
                    + target + "): " + writeFailed.getMessage());
        }
    }

    /**
     * Load the persisted phase attribution of this project. An unreadable file is moved aside and reported
     * (PR 06); the session opens without the phase marks of older messages.
     */
    private void restorePhaseJournal() {
        java.io.File source = journalFile();
        if (source == null || !source.isFile()) {
            return;
        }
        try {
            journal = ResearchPhaseJournal.parse(
                    new String(java.nio.file.Files.readAllBytes(source.toPath()), "UTF-8"));
        } catch (java.io.IOException | IllegalArgumentException unreadable) {
            java.io.File moved = com.aresstack.askai.research.transition.AtomicFiles.moveAside(source);
            phaseJournalProblem = "The phase journal (" + source.getName() + ") was unreadable"
                    + (moved == null ? "" : " and was moved aside to " + moved.getName())
                    + ". The chat opens without the phase marks of older messages.";
            System.err.println("[research-journal] " + phaseJournalProblem);
            journal = new ResearchPhaseJournal();
        }
    }

    /**
     * {@code chat_history}: the CANONICAL persisted conversation of this chat, annotated with the research
     * phase where known. The messages come from the host (one truth, the same the user sees — including
     * everything from before this process started); this session contributes only the attribution.
     */
    private String describeChatHistory(boolean raw) {
        com.aresstack.askai.plugin.api.service.ChatSessionHistoryReader reader =
                getHostService(com.aresstack.askai.plugin.api.service.ChatSessionHistoryReader.class);
        if (reader == null || chatSessionId.isEmpty()) {
            return "(this host does not expose the persisted chat history to plugins)";
        }
        return ResearchChatHistoryProjection.render(reader.readMessages(chatSessionId), journal,
                transcriptPhase(), raw);
    }

    private String transcriptPhase() {
        return productiveResources != null ? productiveResources.currentState().getPhaseId()
                : state.getPhaseId();
    }

    /**
     * The LAST persisted assistant answer of this chat, or {@code null} — the read-aloud source.
     * Reads the host's one truth ({@link com.aresstack.askai.plugin.api.service.ChatSessionHistoryReader}),
     * never a second copy of the text; callable from any thread.
     */
    public com.aresstack.askai.plugin.api.service.ChatMessageSnapshot lastAssistantMessage() {
        com.aresstack.askai.plugin.api.service.ChatSessionHistoryReader reader =
                getHostService(com.aresstack.askai.plugin.api.service.ChatSessionHistoryReader.class);
        if (reader == null || chatSessionId.isEmpty()) {
            return null;
        }
        java.util.List<com.aresstack.askai.plugin.api.service.ChatMessageSnapshot> messages =
                reader.readMessages(chatSessionId);
        for (int index = messages.size() - 1; index >= 0; index--) {
            if (com.aresstack.askai.plugin.api.service.ChatMessageSnapshot.ROLE_ASSISTANT
                    .equals(messages.get(index).getRole())) {
                return messages.get(index);
            }
        }
        return null;
    }

    /** The session's derived-action commands — the single entry point for buttons AND the service MCP. */
    public ResearchDerivedActions derivedActions() {
        return derivedActions;
    }

    /** The session's bot-control endpoint, or {@code null} (fake mode / disabled by configuration). */
    public com.aresstack.askai.research.mcp.ResearchBotControlEndpoint botControlEndpoint() {
        return productiveResources == null || productiveResources.isClosed() ? null
                : productiveResources.getBotControlEndpoint();
    }

    /**
     * STRUCTURED headless command execution (issue #33): a bot sends a COMMAND plus ARGUMENTS - never a
     * chat line with a slash prefix. No command = the arguments are a plain chat message. Unknown commands
     * and commands not allowed in the current phase are rejected with the honest reason and the currently
     * valid command list. Executed on the EDT like real user input.
     */
    public String executeCommand(final String command, final String arguments) {
        return executeCommand(USER_ORIGIN, command, arguments);
    }

    /**
     * A USER command from an app surface that shows a revision (tags, plates): with the revision the user saw,
     * so a double click or two surfaces never approve twice (D3).
     */
    public String executeUserCommand(String command, String arguments, long seenRevision) {
        return executeCommand(new CommandOrigin(com.aresstack.askai.research.state.CommandActor.USER,
                com.aresstack.askai.research.state.CommandSurface.USER_INTERFACE, seenRevision),
                command, arguments);
    }

    /** Test/host seam: a command from any actor and surface; the actor policy decides (D2). */
    public String executeCommandAs(com.aresstack.askai.research.state.CommandActor actor,
                                   com.aresstack.askai.research.state.CommandSurface surface,
                                   String command, String arguments) {
        return executeCommand(new CommandOrigin(actor, surface,
                com.aresstack.askai.research.state.ResearchCommand.NO_REVISION), command, arguments);
    }

    private String executeCommand(final CommandOrigin origin, final String command, final String arguments) {
        final String cmd = command == null ? "" : command.trim().toLowerCase(java.util.Locale.ROOT);
        final String args = arguments == null ? "" : arguments.trim();
        if (cmd.isEmpty() && args.isEmpty()) {
            return "rejected: empty input (send a command, or arguments only for a chat message)";
        }
        if (handle == null || disposed
                || (productiveResources != null && productiveResources.isClosed())) {
            return "rejected: the research session is not active";
        }
        final String[] result = {null};
        final java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        uiExecutor.execute(new Runnable() {
            public void run() {
                try {
                    result[0] = withOrigin(origin, new java.util.concurrent.Callable<String>() {
                        public String call() {
                            return executeCommandOnUiThread(cmd, args);
                        }
                    });
                } catch (RuntimeException failed) {
                    result[0] = "rejected: " + failed.getMessage();
                } finally {
                    done.countDown();
                }
            }
        });
        try {
            if (!done.await(15, java.util.concurrent.TimeUnit.SECONDS)) {
                return "rejected: timed out waiting for the UI thread";
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "rejected: interrupted";
        }
        settleTransitionEffects();
        return result[0] == null ? "rejected: no result" : result[0];
    }

    private String executeCommandOnUiThread(String cmd, String args) {
        if (cmd.isEmpty()) {
            submitPrompt(args, "");
            return "handled: message sent (TeamAgent turn started)";
        }
        if ("search".equals(cmd)) {
            if (args.isEmpty()) {
                return "rejected: search needs arguments (the query)";
            }
            requestManualWebSearch(args);
            return "handled: web search started (manual_search lifecycle events follow)";
        }
        if ("review-sources".equals(cmd)) {
            return renderOutcome(derivedActions.reviewSources());
        }
        if ("generate-visualization".equals(cmd)) {
            return renderOutcome(derivedActions.generateVisualization());
        }
        if ("generate-outline".equals(cmd)) {
            return renderOutcome(derivedActions.generateOutline());
        }
        // The Document tab's two job buttons as commands: the same calls, the same refusals.
        if ("write-sections".equals(cmd)) {
            return renderWritingStart(writeRemainingSections(),
                    "writing the remaining sections started (progress on the Document tab)");
        }
        if ("rewrite-stale".equals(cmd)) {
            return renderWritingStart(rewriteStaleSections(),
                    "rewriting the stale sections started (progress on the Document tab)");
        }
        if ("check-scope".equals(cmd)) {
            return renderOutcome(derivedActions.checkScope());
        }
        if ("discover-topics".equals(cmd)) {
            return discoverTopicsFromSources();
        }
        if ("cancel-scope-check".equals(cmd)) {
            return cancelScopeCheck();
        }
        if ("resolve-conflict-remove".equals(cmd) || "resolve-conflict-keep".equals(cmd)) {
            return resolvePendingConflictFromHost("resolve-conflict-remove".equals(cmd));
        }
        // SEMANTIC state commands resolve FIRST (D1): a stale run offer can never shadow a command,
        // and only a name that is not semantic may match a live offer. Internal ResearchCommandType
        // names are NEVER user/bot API; "approve" hits whichever approval gate is pending.
        if (!ResearchSemanticCommands.isSemantic(cmd)) {
            if (outcomeOffers.contains(cmd)) {
                return runOutcomeOffer(cmd);
            }
            return "rejected: unknown command '" + cmd + "'. Valid now: " + validCommandNames();
        }
        if (activeOrigin.actor != com.aresstack.askai.research.state.CommandActor.USER) {
            // D2: every semantic command dispatches a state command — the actor policy decides
            ResearchCommandType any = ResearchSemanticCommands.candidates(cmd).isEmpty() ? null
                    : ResearchSemanticCommands.candidates(cmd).get(0);
            return "rejected: " + com.aresstack.askai.research.transition.ActorPolicy.refusal(any,
                    activeOrigin.actor) + " ('" + cmd + "'). Valid now: " + validBotCommandNames();
        }
        if (productiveResources != null
                && activeOrigin.seenRevision != com.aresstack.askai.research.state.ResearchCommand.NO_REVISION
                && activeOrigin.seenRevision != productiveResources.currentState().getRevision()) {
            return "rejected: " + refuseOutdated().getDetail(); // D3: a stale tag or a second click
        }
        ResearchCommandType type = resolveSemanticCommand(cmd);
        if (type == null) {
            com.aresstack.askai.research.state.oo.ResearchStateMemento memento =
                    productiveResources != null ? productiveResources.currentState() : state;
            return "rejected: '" + cmd + "' is not allowed in " + memento.getPhaseId() + "/"
                    + memento.getStateId() + ". Valid now: " + validCommandNames();
        }
        // The buttons' use cases ARE the commands (one processor, no side paths): submit-scope runs the
        // full brief-approval commit; approvals resolve the pending gate; change requests narrate.
        if (type == ResearchCommandType.SUBMIT_SCOPE && productiveResources != null) {
            ScopingApprovalOutcome outcome = approveScopingBriefAndContinue();
            return outcome == ScopingApprovalOutcome.SUCCESS
                    ? "handled: scope approved, research started"
                    : "rejected: " + scopingApprovalUnavailableReasonFor(outcome);
        }
        if ("approve".equals(cmd) && hasPendingApprovalNow()) {
            com.aresstack.askai.research.backend.ResearchCommandDispatchResult approved = approveCurrentResult();
            return approved.isAccepted()
                    ? "handled: approved (" + type.name().toLowerCase(java.util.Locale.ROOT) + " gate)"
                    : "rejected: " + approved.getDetail();
        }
        if ("request-changes".equals(cmd)) {
            com.aresstack.askai.research.backend.ResearchCommandDispatchResult requested =
                    requestChangesResult(args);
            if (!requested.isAccepted()) {
                return "rejected: " + requested.getDetail();
            }
            if (args.isEmpty()) {
                narrateAsAgent("refine", narrator.refinePrompt());
            } else if (productiveResources == null) {
                sayAsAgent("Changes requested: " + args);
            } // productive: the transition's change-note effect posts the comment as the user's note
            return "handled: changes requested";
        }
        if (type == ResearchCommandType.REQUEST_EVIDENCE_REVIEW) {
            String stillRunning = searchPlanStillRunningRefusal();
            if (stillRunning != null) {
                return "rejected: " + stillRunning;
            }
        }
        com.aresstack.askai.research.backend.ResearchCommandDispatchResult dispatched =
                dispatch(type, null);
        if (dispatched.isAccepted() && type == ResearchCommandType.SUBMIT_SCOPE) {
            chainStart(ResearchCommandType.START_RESEARCH); // fake mode: submit-scope starts the search
        }
        if (dispatched.isAccepted() && (type == ResearchCommandType.REQUEST_EVIDENCE_REVIEW
                || type == ResearchCommandType.PROPOSE_OUTLINE
                || type == ResearchCommandType.REQUEST_DRAFT_REVIEW)) {
            outcomeOffers = java.util.Collections.emptyList(); // a phase exit clears the run offers
            showRestoredActionsIfAny();
        }
        if (dispatched.isAccepted() && type == ResearchCommandType.REQUEST_DRAFT_REVIEW) {
            announceQualityReport(); // plan PR 30: the gate message names the report's warnings
        }
        return dispatched.isAccepted() ? "handled: dispatched " + cmd
                : "rejected: " + dispatched.getStatus() + " " + dispatched.getDetail();
    }

    /** Whether an approval is pending in the live (productive: authoritative) state. */
    private boolean hasPendingApprovalNow() {
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento =
                productiveResources != null ? productiveResources.currentState() : state;
        return memento.getPendingApprovalId() != null || hasPendingApproval();
    }

    /** The run offers a bot may run: they dispatch no state command (Q13). */
    private static final java.util.Set<String> BOT_RUNNABLE_OFFERS = new java.util.HashSet<String>(
            java.util.Arrays.asList("run-plan", "retry-query", "sources", "config", "refine"));

    /**
     * The BOT entry (bot control and the ChatGPT connector): from PR 05 on a connected bot dispatches
     * no approval or phase-changing command (Q13). Refuse semantic commands and the {@code end}
     * offer, but allow the first plain chat message to initialize {@code scoping/new} with START.
     * Treat {@code pause} and {@code cancel} as non-commands. Service commands and {@code run-plan}
     * and {@code retry-query} run as for the user. PR 06 moves this rule into the actor policy.
     */
    public String executeBotCommand(String command, String arguments) {
        return executeBotCommand(com.aresstack.askai.research.state.CommandSurface.BOT_CONTROL, command,
                arguments);
    }

    /** The BOT entry of one external surface (PR 06: each surface has its own gateway). */
    public String executeBotCommand(com.aresstack.askai.research.state.CommandSurface surface, String command,
                                    String arguments) {
        String cmd = command == null ? "" : command.trim().toLowerCase(java.util.Locale.ROOT);
        String args = arguments == null ? "" : arguments.trim();
        if (cmd.startsWith("/") || (cmd.isEmpty() && args.startsWith("/"))) {
            // An explicit slash invocation on ANY MCP surface (the per-session endpoint as well as the
            // ChatGPT connector) is a person's control, exactly like typing it into the composer: Q13
            // restricts the agent inside the application, not the human behind an MCP client. This holds for
            // /approve and for /start-book-run alike: a client that sends the slash line starts the book run.
            return executeSlashCommand(cmd.isEmpty() ? args : cmd + (args.isEmpty() ? "" : " " + args));
        }
        if ("pause".equals(cmd) || "cancel".equals(cmd)) {
            return "rejected: '" + cmd + "' is no command. Valid now: " + validBotCommandNames();
        }
        if (ResearchSemanticCommands.isSemantic(cmd)
                || ("accept-limitation".equals(cmd) || "limit".equals(cmd) || "review".equals(cmd))) {
            return "rejected: " + com.aresstack.askai.research.transition.ActorPolicy.BOT_REFUSAL + " ('" + cmd
                    + "'). Valid now: " + validBotCommandNames();
        }
        if (!cmd.isEmpty() && outcomeOffers.contains(cmd) && !BOT_RUNNABLE_OFFERS.contains(cmd)) {
            return "rejected: Phase changes need the user ('" + cmd + "'). Valid now: "
                    + validBotCommandNames();
        }
        return executeCommand(new CommandOrigin(com.aresstack.askai.research.state.CommandActor.BOT, surface,
                com.aresstack.askai.research.state.ResearchCommand.NO_REVISION), cmd, args);
    }

    /**
     * A slash line from an MCP client is the person's control: it runs through the SAME slash
     * commands the composer dispatches ({@link ResearchChatCommands}), so there is one parser and one
     * processor for a typed "/submit-scope" wherever it is typed. Ordinary structured bot-control
     * calls and non-slash messages stay under the bot actor policy.
     */
    private String executeSlashCommand(String slashLine) {
        CommandExecutionResult result = ResearchChatCommands.execute(slashLine, new HeadlessCommandContext());
        String message = result.getMessage() == null ? "" : result.getMessage().trim();
        switch (result.getStatus()) {
            case HANDLED:
                return message.isEmpty() ? "handled" : "handled: " + message;
            case REJECTED:
                return message.isEmpty() ? "rejected" : "rejected: " + message;
            default:
                return "rejected: unknown slash command. Valid: " + ResearchChatCommands.names();
        }
    }

    /** The composer-less context a slash command sees when it arrives through an MCP client. */
    private final class HeadlessCommandContext implements AgentSessionContext {
        public AgentSession getSession() {
            return ResearchAgentSession.this;
        }

        public void openArtifact(String artifactId) {
            // No chat surface to reveal a tab in: the artifact stays where it is.
        }

        public UiExecutor getUiExecutor() {
            return uiExecutor;
        }
    }

    /** The semantic commands valid right now; only the user can run them (Q13). */
    private String userOnlyCommandNames() {
        StringBuilder sb = new StringBuilder();
        for (String name : SEMANTIC_COMMANDS) {
            if (resolveSemanticCommand(name) != null) {
                sb.append(sb.length() == 0 ? "" : ", ").append(name);
            }
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    /** The commands a bot may run right now: the service commands and the bot-runnable offers. */
    private String validBotCommandNames() {
        StringBuilder sb = new StringBuilder(
                "search <query>, generate-visualization, generate-outline, write-sections, rewrite-stale, "
                        + "review-sources, check-scope");
        if (topicDiscoveryOffered()) {
            sb.append(", discover-topics");
        }
        for (String id : outcomeOffers) {
            if (BOT_RUNNABLE_OFFERS.contains(id)) {
                sb.append(", ").append(id);
            }
        }
        return sb.toString();
    }

    private static String renderOutcome(ResearchDerivedActions.ActionOutcome outcome) {
        return (outcome.isAccepted() ? "handled: " : "rejected: ") + outcome.getDetail();
    }

    /** A writing job start: {@code null} from {@link #startWriting} means started, anything else is the refusal. */
    private static String renderWritingStart(String refusal, String started) {
        return refusal == null ? "handled: " + started : "rejected: " + refusal;
    }

    /** The SEMANTIC state-command names — the whole user/bot vocabulary beside the service commands. */
    private static final java.util.List<String> SEMANTIC_COMMANDS = ResearchSemanticCommands.names();

    /**
     * Resolve a semantic command against the CURRENT state, or {@code null} when it is not available now.
     * The name→candidates table lives in {@link ResearchSemanticCommands} — the ONE forward mapping the
     * red tags, slash commands and the State tab's phase clicks all project from; no second action matrix.
     */
    private ResearchCommandType resolveSemanticCommand(String cmd) {
        java.util.Set<ResearchCommandType> allowed = currentAllowedCommands();
        if ("continue".equals(cmd) && productiveResources != null
                && productiveResources.transitions().hasQueuedChainStart()) {
            return null; // D2: while the approval's chained start is queued, no "continue" is offered
        }
        for (ResearchCommandType candidate : ResearchSemanticCommands.candidates(cmd)) {
            if (allowed.contains(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    /** Every command valid RIGHT NOW: the always-on service commands + the resolvable semantic commands. */
    private String validCommandNames() {
        StringBuilder sb = new StringBuilder(
                "search <query>, generate-visualization, generate-outline, write-sections, rewrite-stale, "
                        + "review-sources, check-scope");
        if (topicDiscoveryOffered()) {
            sb.append(", discover-topics");
        }
        for (String name : SEMANTIC_COMMANDS) {
            if (resolveSemanticCommand(name) != null) {
                sb.append(", ").append(name);
            }
        }
        for (String id : outcomeOffers) {
            if (sb.indexOf(", " + id) < 0) {
                sb.append(", ").append(id);
            }
        }
        return sb.toString();
    }

    /**
     * STRUCTURED session state for a bot (issue #33): PRIMARILY the current phase/run state, plus everything
     * currently actionable - the valid commands (the same set the buttons show), the clickable decision
     * buttons and the current search suggestions. Pure read; triggers nothing.
     */
    public String describeSessionState() {
        com.aresstack.askai.research.state.oo.ResearchStateMemento memento =
                productiveResources != null ? productiveResources.currentState() : state;
        StringBuilder sb = new StringBuilder();
        sb.append("phase=").append(memento.getPhaseId())
          .append(" state=").append(memento.getStateId())
          .append(" revision=").append(memento.getRevision())
          .append(" pendingApproval=").append(memento.getPendingApprovalId() == null ? "-"
                  : memento.getPendingApprovalId())
          .append(" busy=").append(agentTurnInFlight).append('\n');
        // Q13: the commands line lists what a bot may run; phase changes stay with the user.
        sb.append("commands: ").append(validBotCommandNames()).append('\n');
        sb.append("userOnly: ").append(userOnlyCommandNames())
          .append(" (phase changes need the user)").append('\n');
        sb.append("buttons:");
        java.util.List<ResearchActionTag> buttons = availableActionTags();
        if (buttons.isEmpty()) {
            sb.append(" -");
        } else {
            for (ResearchActionTag tag : buttons) {
                sb.append(' ').append(tag.getCommand())
                  .append(tag.isEnabled() ? "" : "(disabled)");
            }
        }
        sb.append('\n');
        sb.append("suggestions:");
        com.aresstack.askai.research.backend.ScopingAssistantUpdate projection = latestScopingProjection;
        boolean any = false;
        if (projection != null) {
            for (com.aresstack.askai.research.backend.ScopingAssistantUpdate.Suggestion suggestion
                    : projection.getSearchSuggestions()) {
                if (!wasManuallySearched(suggestion.getQuery())) {
                    // Directly executable: run_command(command=search, arguments=<query>).
                    sb.append(any ? " | " : " ").append("search ")
                      .append('"').append(suggestion.getQuery()).append('"');
                    any = true;
                }
            }
        }
        if (!any) {
            sb.append(" -");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ outline (explicit action, issue #29)

    /**
     * Plan PR 22: what the outline drawer shows: the stored outline (the result of "Generate outline") once it
     * has chapters, otherwise the persisted analysis projection.
     */
    public String outlineDrawerMarkdown() {
        com.aresstack.askai.research.outline.OutlineWorkspace workspace = outlineWorkspace();
        if (workspace != null) {
            try {
                com.aresstack.askai.research.outline.Outline stored = workspace.current();
                if (!stored.isEmpty()) {
                    return com.aresstack.askai.research.outline.OutlineBlock.markdown(stored);
                }
            } catch (RuntimeException unreadable) {
                // fall back to the analysis projection
            }
        }
        return liveOutlineMarkdown();
    }

    /**
     * The persisted live outline projection as markdown, or "" when none exists yet. Pure read for the analysis
     * drawer; plan PR 21: the projection is an analysis view only and never the stored outline.
     */
    public String liveOutlineMarkdown() {
        if (productiveResources == null || productiveResources.isClosed()) {
            return "";
        }
        try {
            com.aresstack.askai.research.knowledge.live.LiveOutlineProjection projection =
                    new com.aresstack.askai.research.knowledge.processing.live.FileLiveOutlineProjectionStore(
                            productiveResources.getProjectContext().getProjectDirectory()).load();
            return projection == null ? ""
                    : com.aresstack.askai.research.knowledge.live.LiveOutlineMarkdown.render(projection);
        } catch (RuntimeException unreadable) {
            return "";
        }
    }

    /**
     * Whether the persisted outline is stale relative to its inputs (new passages, Save/Exclude/⭐), or
     * {@code null} when the knowledge capability is unavailable. Pure metadata — never a rebuild.
     */
    public Boolean outlineStale() {
        return productiveResources == null || productiveResources.isClosed()
                ? null : productiveResources.isOutlineStale();
    }

    /**
     * EXPLICIT user action (issue #29): rebuild topics + outline from the persisted corpus. The ONLY rebuild
     * trigger — session open, tab open, passage completion and source changes never invoke it.
     * @return false when the knowledge capability is unavailable.
     */
    public boolean requestOutlineRebuild() {
        return outlineClusteringAllowed() && productiveResources != null && !productiveResources.isClosed()
                && productiveResources.triggerOutlineRebuild();
    }

    /** PR 20: clustering runs only on request in outline/running. */
    public boolean outlineClusteringAllowed() {
        com.aresstack.askai.research.state.oo.ResearchStateMemento current = state;
        return current != null
                && com.aresstack.askai.research.state.oo.ResearchStateIds.OUTLINE.equals(current.getPhaseId())
                && com.aresstack.askai.research.state.oo.ResearchStateIds.RUNNING.equals(current.getStateId());
    }

    /** PR 20: the clustering run the outline drawer shows, or {@code null} without a knowledge capability. */
    public com.aresstack.askai.research.host.OutlineClusteringRun.Status outlineRunStatus() {
        com.aresstack.askai.research.host.OutlineClusteringRun run = productiveResources == null
                || productiveResources.isClosed() ? null : productiveResources.outlineRun();
        return run == null ? null : run.status();
    }

    /** PR 20: Cancel in the drawer — stops a running clustering at its next check. */
    public void cancelOutlineClustering() {
        com.aresstack.askai.research.host.OutlineClusteringRun run = productiveResources == null
                ? null : productiveResources.outlineRun();
        if (run != null) {
            run.cancel();
        }
    }

    private void scheduleVisualization(String phaseId, String markdown) {
        com.aresstack.askai.research.visualize.LazyArtifactVisualizer visualizer = artifactVisualizer();
        if (visualizer == null) {
            com.aresstack.askai.research.visualize.VisualizerDiagnostics.log(
                    "unavailable reason=no AgentInferencePort");
            visualizationStatus = com.aresstack.askai.research.visualize.VisualizationStatus.FAILED;
            uiExecutor.execute(new Runnable() {
                public void run() {
                    fireStateChanged();
                }
            });
            return;
        }
        visualizer.onArtifactChanged(new com.aresstack.askai.research.visualize.ArtifactSnapshot(
                "research-brief", markdown, phaseId));
    }

    private synchronized com.aresstack.askai.research.visualize.LazyArtifactVisualizer artifactVisualizer() {
        if (artifactVisualizer == null && !disposed) {
            com.aresstack.askai.agent.model.inference.AgentInferencePort port = phaseInferencePort();
            if (port == null) {
                return null; // no host model port (e.g. clickdummy): no visualization, brief still works
            }
            artifactVisualizer = new com.aresstack.askai.research.visualize.LazyArtifactVisualizer(
                    new com.aresstack.askai.research.visualize.ModelArtifactVisualizer(port),
                    new java.util.function.BooleanSupplier() {
                        public boolean getAsBoolean() {
                            return agentTurnInFlight; // defer while the main agent works
                        }
                    },
                    new java.util.function.Consumer<
                            com.aresstack.askai.research.visualize.VisualizationProjection>() {
                        public void accept(
                                com.aresstack.askai.research.visualize.VisualizationProjection projection) {
                            latestVisualization = projection;
                            // Persist the derived result so a restart shows it instead of regenerating
                            // (issue #29). Best-effort: a write failure only costs the restore.
                            try {
                                com.aresstack.askai.research.store.FileVisualizationStore store =
                                        visualizationStore();
                                if (store != null) {
                                    store.save(projection);
                                }
                            } catch (RuntimeException persistFailed) {
                                com.aresstack.askai.research.visualize.VisualizerDiagnostics.log(
                                        "persist failed: " + persistFailed.getMessage());
                            }
                            uiExecutor.execute(new Runnable() {
                                public void run() {
                                    fireStateChanged();
                                }
                            });
                        }
                    },
                    new java.util.function.Consumer<
                            com.aresstack.askai.research.visualize.VisualizationStatus>() {
                        public void accept(
                                com.aresstack.askai.research.visualize.VisualizationStatus status) {
                            visualizationStatus = status;
                            uiExecutor.execute(new Runnable() {
                                public void run() {
                                    fireStateChanged();
                                }
                            });
                        }
                    });
        }
        return artifactVisualizer;
    }

    public void addStateListener(Runnable listener) {
        if (listener != null) {
            stateListeners.addIfAbsent(listener);
        }
    }

    public void removeStateListener(Runnable listener) {
        stateListeners.remove(listener);
    }

    private void fireStateChanged() {
        for (Runnable listener : stateListeners) {
            try {
                listener.run();
            } catch (RuntimeException ex) {
                // A broken observer must never take the session (or other observers) down.
            }
        }
    }

    /**
     * A read-only snapshot of the hierarchical state, rebuilt from the live {@link ResearchStateMemento} — the
     * exact phase/state/continuation/approval id, never a defaulted continuation.
     */
    public ResearchStateSnapshot currentResearchSnapshot() {
        return ResearchStateSnapshot.of(stateFactory.restore(state), revision, problemMessage);
    }

    /**
     * The persisted work packages of this project (ADR 0001, section 4.4), oldest first — read-only, for the
     * task list in the State tab. Empty without a productive project context.
     */
    public java.util.List<com.aresstack.askai.research.domain.task.ResearchTask> currentResearchTasks() {
        if (productiveResources == null || productiveResources.getProjectContext() == null) {
            return java.util.Collections.emptyList();
        }
        return productiveResources.getProjectContext().getTaskStore().loadAll().getTasks();
    }

    /**
     * The sources MINDMAP, built completely mechanically (no model): root = the research question,
     * branches = the user's search queries, leaves = each branch's best-rated sources. @return the
     * Mermaid source, or {@code null} when no source qualifies yet.
     */
    public String buildSourceMindmapMermaid() {
        java.util.List<com.aresstack.askai.research.sources.ResearchSourceRecord> sources =
                getSourceRepository().find(com.aresstack.askai.research.sources.SourceQuery.all());
        return com.aresstack.askai.research.visualize.SourceMindmap.mermaid(
                mindmapRootTitle(), sources);
    }

    /** The brief's first content line (headings unwrapped) as the mindmap root, else null (no helper root). */
    private String mindmapRootTitle() {
        try {
            com.aresstack.askai.research.store.FileResearchBriefStore store = researchBriefStore();
            String content = store == null ? null : store.effectiveContent();
            if (content != null) {
                for (String line : content.split("\n")) {
                    String trimmed = line.replaceFirst("^#+\\s*", "").trim();
                    if (!trimmed.isEmpty()) {
                        return trimmed;
                    }
                }
            }
        } catch (RuntimeException ignored) {
            // A broken brief store never blocks the mindmap — the mindmap picks its own center.
        }
        return null;
    }

    // ------------------------------------------------------------------ run progress / outcome cards

    /** The one in-place progress card of the active run (null when no run is being rendered). */
    private String currentRunActivityId;
    private boolean runCardStarted;
    private com.aresstack.askai.research.backend.ResearchRunProgressInfo lastRunProgress;
    /** The visible activity context of the active run: what is searched, which page is open right now. */
    private String runSearchQuery = "";
    private String runCurrentHost = "";
    private String runCurrentPageTitle = "";
    /** Non-empty while the run searches over a REST provider — the search shows NO browser. */
    private String runApiSearchProvider = "";
    /** The open thought bubble of the REST search, or null (closed when the results are in). */
    private String apiSearchBubbleId;
    /** Bounded, user-readable history of the last processed websites (accepted/skipped) in the card. */
    private final java.util.ArrayDeque<String> runActivityHistory = new java.util.ArrayDeque<String>();
    private static final int RUN_HISTORY_LINES = 5;

    /**
     * Bounded ring buffer of the technical detail lines — what the collapsed diagnostics area
     * shows, kept re-readable so a DRIVING client (bot MCP technical_log) can reconstruct the
     * agent strategy without the GUI. The cap is memory safety only, not a workflow budget.
     */
    private final java.util.ArrayDeque<String> technicalLogLines =
            new java.util.ArrayDeque<String>();
    private static final int TECHNICAL_LOG_MAX_LINES = 2000;

    /** The ONE recorder: every technical line goes to the sink AND into the readable tail. */
    private void technicalLog(String line) {
        synchronized (technicalLogLines) {
            technicalLogLines.addLast(line == null ? "" : line);
            while (technicalLogLines.size() > TECHNICAL_LOG_MAX_LINES) {
                technicalLogLines.removeFirst();
            }
        }
        if (sink != null) { // headless/tests: the readable tail above still records everything
            sink.appendTechnicalLog(line);
        }
        if (ConceptToolActivityFormatter.isHostReceipt(line)) {
            // The host's own receipts (cards ADDED, tags OFFERED, topic EXCLUDED …) confirm what the
            // concept bubble may report as done; they arrive on the tool thread.
            final String receipt = line;
            onUi(new Runnable() {
                public void run() {
                    updateConceptToolBubble(receipt);
                }
            });
        }
    }

    /** The last {@code tailLines} technical lines, oldest first ({@code <= 0} = a sane default). */
    String describeTechnicalLog(int tailLines) {
        int wanted = tailLines <= 0 ? 200 : tailLines;
        StringBuilder sb = new StringBuilder();
        synchronized (technicalLogLines) {
            int skip = Math.max(0, technicalLogLines.size() - wanted);
            int index = 0;
            for (String line : technicalLogLines) {
                if (index++ < skip) {
                    continue;
                }
                sb.append(line).append('\n');
            }
        }
        return sb.length() == 0 ? "(no technical details recorded yet)" : sb.toString();
    }

    private void applyRunLog(ResearchBackendEvent event) {
        // Full diagnostics belong EXCLUSIVELY to the host's collapsed "Technical details" area — the
        // visible progress card never carries raw log lines, source ids or redirect URLs.
        technicalLog(event.getText());
        // EXCEPTION by user decision (gate 6 review): the concept/scope TOOL CALLS of a turn are
        // deliberately visible — a yellow thought bubble mirrors each round, like the research
        // phase's activity bubbles. The raw diagnostics still live only in the technical log.
        updateConceptToolBubble(event.getText());
    }

    // ------------------------------------------------------ visible concept tool-call bubble

    /** The open yellow bubble mirroring this turn's concept/scope tool rounds, or {@code null}. */
    private String conceptToolBubbleId;
    /** Display adapter only (issue #20): reads the log lines, never changes the technical log. */
    private final ConceptToolActivityFormatter conceptToolActivity = new ConceptToolActivityFormatter();
    private final java.util.concurrent.atomic.AtomicLong conceptToolBubbleSequence =
            new java.util.concurrent.atomic.AtomicLong();

    /** EDT only: projects one technical line onto the bubble; opens it once there is something to show. */
    private void updateConceptToolBubble(String logLine) {
        if (sink == null || !ConceptToolActivityFormatter.isRelevant(logLine)) {
            return;
        }
        if (conceptToolBubbleId == null && !agentTurnInFlight
                && ConceptToolActivityFormatter.isHostReceipt(logLine)) {
            return; // a receipt outside a turn (e.g. a direct tool call) has no bubble to close it
        }
        if (!conceptToolActivity.accept(logLine)) {
            return;
        }
        boolean german = playbook.isGerman();
        if (conceptToolBubbleId == null) {
            if (!conceptToolActivity.hasVisibleLines()) {
                return; // NONE, nudges, repairs: nothing to show yet, no empty bubble
            }
            conceptToolBubbleId = "concept-tools-" + conceptToolBubbleSequence.incrementAndGet();
            sink.startThinking(conceptToolBubbleId, conceptToolActivity.title(german));
        }
        sink.updateThinking(conceptToolBubbleId, conceptToolActivity.body(german));
    }

    // ------------------------------------------------------------------ search plan progress bubble
    /** The ONE progress bubble of each long phase job: search plan, outline clustering, section writer. */
    private final PhaseProgressBubble planProgress = progressBubble("search-plan-progress-");
    private final PhaseProgressBubble outlineProgress = progressBubble("outline-progress-");
    private final PhaseProgressBubble writingProgress = progressBubble("writing-progress-");
    private final PhaseProgressBubble bookRunProgress = progressBubble("book-run-progress-");

    private PhaseProgressBubble progressBubble(String idPrefix) {
        return new PhaseProgressBubble(idPrefix,
                new java.util.function.Supplier<AgentConversationSink>() {
                    public AgentConversationSink get() {
                        return sink;
                    }
                },
                new java.util.concurrent.Executor() {
                    public void execute(Runnable command) {
                        uiExecutor.execute(command);
                    }
                },
                new java.util.function.IntSupplier() {
                    public int getAsInt() {
                        return com.aresstack.askai.research.host.ResearchRuntimeSettings
                                .loadProgressRefreshMillis(hostStateStore);
                    }
                },
                new java.util.function.IntSupplier() {
                    public int getAsInt() {
                        return com.aresstack.askai.research.host.ResearchRuntimeSettings
                                .loadProgressActivityLines(hostStateStore);
                    }
                });
    }

    /** The section writer's bubble shows its own progress lines; the title stays fixed. */
    private static final java.util.function.Supplier<PhaseProgressBubble.Text> WRITING_PROGRESS_TEXT =
            new java.util.function.Supplier<PhaseProgressBubble.Text>() {
                public PhaseProgressBubble.Text get() {
                    return new PhaseProgressBubble.Text("Writing sections …", "");
                }
            };

    /** The book run's bubble shows its own progress lines (German, as the user reads them); the title stays fixed. */
    private static final java.util.function.Supplier<PhaseProgressBubble.Text> BOOK_RUN_PROGRESS_TEXT =
            new java.util.function.Supplier<PhaseProgressBubble.Text>() {
                public PhaseProgressBubble.Text get() {
                    return new PhaseProgressBubble.Text("Buchlauf …", "");
                }
            };

    /** UI thread: mirrors the outline clustering run onto its bubble; a run that ended closes it. */
    private void showOutlineProgress(
            final com.aresstack.askai.research.host.OutlineClusteringRun.Status status) {
        if (status == null) {
            return;
        }
        if (status.state == com.aresstack.askai.research.host.OutlineClusteringRun.State.RUNNING) {
            outlineProgress.refresh(new java.util.function.Supplier<PhaseProgressBubble.Text>() {
                public PhaseProgressBubble.Text get() {
                    return new PhaseProgressBubble.Text("Building the outline …", status.describe());
                }
            });
        } else if (outlineProgress.isOpen()) {
            outlineProgress.finish(status.describe());
        }
    }

    /** The first line of a multi-line text ("" for none). */
    static String firstLine(String text) {
        if (text == null) {
            return "";
        }
        int newline = text.indexOf('\n');
        return (newline < 0 ? text : text.substring(0, newline)).trim();
    }

    /** The visible line of a planned query's lifecycle event ("" for none), in English. */
    static String planActivityLine(ResearchBackendEvent event) {
        return planActivityLine(event, false);
    }

    /**
     * The visible line of a planned query's lifecycle event ("" for none) in the session's language. A search the
     * user's stop cancelled (reason CANCELLED) is named stopped, never failed.
     */
    static String planActivityLine(ResearchBackendEvent event, boolean german) {
        String kind = event.getTitle() == null ? "" : event.getTitle();
        String text = planEventDetail(event);
        text = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        if (text.isEmpty()) {
            return "";
        }
        if ("failed".equals(kind)) {
            if ("CANCELLED".equals(text)) {
                return german ? "Suche angehalten" : "Search stopped";
            }
            // German: the mapper's own sentence for the reason ("Websuche technisch fehlgeschlagen. …"), which it
            // writes for every failed search
            return german ? (event.getText() == null ? "" : event.getText().trim()) : "Search failed: " + text;
        }
        if (com.aresstack.askai.research.plan.SearchPlanQueue.TEAM_NOTE_KIND.equals(kind)) {
            return (german ? "Seitenleser: " : "Worker: ") + text;
        }
        return text;
    }

    /** Remembers one activity line and refreshes the bubble. */
    private void notePlanActivity(String line) {
        planProgress.note(line);
        refreshPlanProgress();
    }

    /** UI thread: opens or updates the plan's bubble while the plan runs. */
    private void refreshPlanProgress() {
        final com.aresstack.askai.research.plan.SearchPlanQueue planQueue = searchPlanQueue;
        if (planQueue == null || !planQueue.isRunning()) {
            return;
        }
        planProgress.refresh(new java.util.function.Supplier<PhaseProgressBubble.Text>() {
            public PhaseProgressBubble.Text get() {
                com.aresstack.askai.research.plan.SearchPlanProgress progress = planQueue.progress(
                        java.util.Collections.<String>emptyList());
                boolean german = playbook.isGerman();
                return new PhaseProgressBubble.Text(progress.title(german), progress.body(german));
            }
        });
    }

    /** UI thread: closes the plan's bubble with a short summary of the ended plan. */
    private void finishPlanProgress(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome) {
        planProgress.finish(planProgressSummary(outcome, playbook.isGerman()));
    }

    /** The bubble's closing line, e.g. "12 queries · 17 sources from 9 domains · 2 cycles". */
    static String planProgressSummary(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome) {
        return planProgressSummary(outcome, false);
    }

    /** The bubble's closing line in German or English ("12 Suchen · 17 Quellen aus 9 Domains · 2 Zyklen"). */
    static String planProgressSummary(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                                      boolean german) {
        if (outcome == null) {
            return "";
        }
        if (german) {
            boolean bounded = outcome.getReason()
                    == com.aresstack.askai.research.plan.SearchPlanQueue.Reason.ENTRIES_DONE;
            return count(outcome.getQueriesRun(), "Suche", "Suchen") + " · "
                    + count(outcome.getSources(), "Quelle", "Quellen") + " aus "
                    + count(outcome.getDomains(), "Domain", "Domains")
                    + (bounded ? "" : " · " + count(outcome.getCycles(), "Zyklus", "Zyklen"));
        }
        boolean bounded = outcome.getReason() == com.aresstack.askai.research.plan.SearchPlanQueue.Reason.ENTRIES_DONE;
        return outcome.getQueriesRun() + (outcome.getQueriesRun() == 1 ? " query" : " queries")
                + " · " + outcome.getSources() + (outcome.getSources() == 1 ? " source" : " sources")
                + " from " + outcome.getDomains() + (outcome.getDomains() == 1 ? " domain" : " domains")
                + (bounded ? "" : " · " + outcome.getCycles() + (outcome.getCycles() == 1 ? " cycle" : " cycles"));
    }

    /** Close the bubble with the confirmed results — never leave it thinking past the turn. */
    private void finishConceptToolBubble() {
        if (conceptToolBubbleId != null && sink != null) {
            sink.finishThinking(conceptToolBubbleId, conceptToolActivity.summary(playbook.isGerman()));
        }
        conceptToolBubbleId = null;
        conceptToolActivity.reset();
    }

    private void applyRunProgress(ResearchBackendEvent event) {
        com.aresstack.askai.research.backend.ResearchRunProgressInfo info = event.getRunProgress();
        String id = event.getActivityId();
        boolean newCard = !runCardStarted || !id.equals(currentRunActivityId);
        if (newCard) {
            resetRunActivityContext();
        }
        lastRunProgress = info;
        rememberRunActivity(info);
        updateApiSearchBubble(info, id);
        if (newCard) {
            currentRunActivityId = id;
            runCardStarted = true;
            sink.startToolActivity(id, playbook.progressTitle(), progressCardBody());
        } else {
            sink.updateToolActivity(id, playbook.progressTitle(), progressCardBody());
        }
    }

    /**
     * The REST search is a THOUGHT BUBBLE, not browser activity: it opens with the first SEARCHING_API
     * progress and closes as soon as the run moves on (results in → the browser then only opens the
     * individual result pages, exactly as before).
     */
    private void updateApiSearchBubble(
            com.aresstack.askai.research.backend.ResearchRunProgressInfo info, String runId) {
        boolean searchingViaApi = "SEARCHING_API".equals(info.getActivityToken());
        if (searchingViaApi && apiSearchBubbleId == null) {
            apiSearchBubbleId = "api-search-" + runId;
            sink.startThinking(apiSearchBubbleId, playbook.apiSearchThinking(
                    runApiSearchProvider, runSearchQuery));
        } else if (!searchingViaApi && apiSearchBubbleId != null) {
            sink.finishThinking(apiSearchBubbleId,
                    playbook.apiSearchDone(runApiSearchProvider));
            apiSearchBubbleId = null;
        }
    }

    private void resetRunActivityContext() {
        if (apiSearchBubbleId != null && sink != null) {
            // A run that ends while the bubble is open (cancel, provider error) must not leave it thinking.
            sink.finishThinking(apiSearchBubbleId, playbook.apiSearchDone(runApiSearchProvider));
            apiSearchBubbleId = null;
        }
        runSearchQuery = "";
        runCurrentHost = "";
        runCurrentPageTitle = "";
        runApiSearchProvider = "";
        runActivityHistory.clear();
    }

    /** Fold one progress snapshot into the card's visible activity context + bounded history. */
    private void rememberRunActivity(com.aresstack.askai.research.backend.ResearchRunProgressInfo info) {
        if (!info.getSearchQuery().isEmpty()) {
            runSearchQuery = info.getSearchQuery();
        }
        if ("SEARCHING_API".equals(info.getActivityToken())) {
            // The provider LABEL travels in the host field — it is not a website and never becomes
            // "currently open"; the search step involves no browser at all.
            runApiSearchProvider = info.getCurrentHost();
            return;
        }
        if (!info.getCurrentHost().isEmpty()) {
            runCurrentHost = info.getCurrentHost();
            runCurrentPageTitle = info.getCurrentPageTitle();
        }
        String token = info.getActivityToken();
        if ("SOURCE_ACCEPTED".equals(token) && !info.getCurrentHost().isEmpty()) {
            pushRunHistory(playbook.historyAccepted(info.getCurrentHost(),
                    info.getCurrentPageTitle()));
        } else if ("PAGE_SKIPPED".equals(token) && !info.getCurrentHost().isEmpty()) {
            pushRunHistory(playbook.historySkipped(info.getCurrentHost()));
        }
    }

    private void pushRunHistory(String entry) {
        runActivityHistory.addLast(entry);
        while (runActivityHistory.size() > RUN_HISTORY_LINES) {
            runActivityHistory.removeFirst();
        }
    }

    private void applyRunOutcome(ResearchBackendEvent event) {
        if (dropLateOutcome) {
            // PR 06: the late outcome of a turn the phase change cancelled re-arms nothing
            dropLateOutcome = false;
            technicalLog("[transition] late run outcome of a left phase dropped");
            return;
        }
        setAgentTurnInFlight(false); // the run is over; the user decides the next step
        final com.aresstack.askai.research.backend.ResearchRunOutcomeInfo outcome = event.getRunOutcome();
        // The structured outcome narrative IS the phase summary for chat_history's default rendering.
        if (journal.recordOutcome(transcriptPhase(), narrator.outcomeNarrative(outcome))) {
            persistJournal();
        }
        if (runCardStarted && currentRunActivityId != null) {
            sink.completeToolActivity(currentRunActivityId, playbook.runFinishedSummary(
                    outcome.getPagesVisited(), outcome.getAcceptedSources(), outcome.getDistinctHosts()));
        }
        currentRunActivityId = null;
        runCardStarted = false;
        resetRunActivityContext();
        // Uniform action surface: the narrative is a normal assistant message; the follow-up choices
        // become RED tags (offered commands) — the LAST chat card is gone.
        sayAsAgent(narrator.outcomeNarrative(outcome));
        lastOutcome = outcome;
        outcomeOffers = outcomeOfferIds(outcome);
    }

    // ------------------------------------------------------------------ user attention (manual challenge)

    /** Domain families with a visible attention notice; guards the once-per-episode sound. */
    private final java.util.Set<String> attentionEpisodes = new java.util.HashSet<String>();
    /** Injectable for tests; default: one audible attention beep. */
    private volatile Runnable attentionSound = new Runnable() {
        public void run() {
            try {
                java.awt.Toolkit.getDefaultToolkit().beep();
            } catch (RuntimeException ignored) {
                // headless/CI: no sound device is never an error
            }
        }
    };

    /** Test seam: replace the attention sound. */
    public void setAttentionSound(Runnable sound) {
        this.attentionSound = sound == null ? new Runnable() {
            public void run() {
            }
        } : sound;
    }

    /** Session-local access log (demo mode / no project context); the productive path persists it. */
    private volatile com.aresstack.askai.research.sources.SourceAccessLog sourceAccessLog =
            com.aresstack.askai.research.sources.SourceAccessLog.EMPTY;

    /**
     * Websites that demanded a manual security check in this project: BLOCKED (never solved) or RESOLVED
     * (solved, the page was read afterwards). Read by the Sources list to mark rows red / yellow.
     */
    public com.aresstack.askai.research.sources.SourceAccessLog getSourceAccessLog() {
        com.aresstack.askai.research.store.FileSourceAccessStore store = sourceAccessStore();
        return store == null ? sourceAccessLog : store.load();
    }

    private com.aresstack.askai.research.store.FileSourceAccessStore sourceAccessStore() {
        return productiveResources == null || productiveResources.getProjectContext() == null
                ? null : productiveResources.getProjectContext().getSourceAccessStore();
    }

    private synchronized void recordSourceAccess(String domain, String url, boolean resolved) {
        if (domain == null || domain.trim().isEmpty()) {
            return;
        }
        com.aresstack.askai.research.sources.SourceAccessLog current = getSourceAccessLog();
        com.aresstack.askai.research.sources.SourceAccessLog next = resolved
                ? current.resolved(domain, url) : current.blocked(domain, url);
        sourceAccessLog = next;
        com.aresstack.askai.research.store.FileSourceAccessStore store = sourceAccessStore();
        if (store != null) {
            try {
                store.save(next);
            } catch (java.io.IOException ex) {
                System.err.println("[research] could not persist source access log: " + ex.getMessage());
            }
        }
        fireStateChanged();
    }

    /** REQUIRED → persistent visible notice + ONE sound per episode; RESOLVED → visible all-clear. */
    private void applyUserAttention(ResearchBackendEvent event) {
        String domain = event.getPublicMessage() == null ? "" : event.getPublicMessage();
        String url = event.getTechnicalDetail() == null ? "" : event.getTechnicalDetail();
        boolean resolved = "RESOLVED".equals(event.getText());
        boolean cookie = "COOKIE".equals(event.getTitle());
        if (!cookie) {
            // Only a real security check marks the website in the Sources list; a cookie banner is no block.
            recordSourceAccess(domain, url, resolved);
        }
        if (!resolved) {
            if (attentionEpisodes.add(domain)) {
                attentionSound.run();
                sink.showProblem(publish("attention-" + domain), cookie
                        ? playbook.consentAttentionRequired(domain)
                        : playbook.attentionRequired(domain));
            }
            return;
        }
        if (attentionEpisodes.remove(domain)) {
            sink.appendAssistantMessage(publish("attention-resolved-" + domain),
                    playbook.attentionResolved(domain));
        }
    }

    /**
     * The card's visible body: what is searched, which real website is open right now (final host +
     * page title), the counters and a bounded history of the last processed websites. No raw URLs,
     * no source ids, no log lines — those live in the host's collapsed "Technical details" only.
     */
    private String progressCardBody() {
        StringBuilder sb = new StringBuilder();
        if (lastRunProgress != null) {
            if (!runSearchQuery.isEmpty()) {
                sb.append(runApiSearchProvider.isEmpty()
                        ? playbook.progressSearchLine(runSearchQuery)
                        : playbook.progressApiSearchLine(runApiSearchProvider, runSearchQuery))
                        .append("\n\n");
            }
            if (!runCurrentHost.isEmpty()) {
                sb.append(playbook.progressPageLine(runCurrentHost, runCurrentPageTitle))
                        .append("\n\n");
            }
            sb.append(playbook.progressLine(lastRunProgress.getPagesVisited(),
                    lastRunProgress.getAcceptedSources(), lastRunProgress.getDistinctHosts(),
                    lastRunProgress.getActivityToken()));
            if (!runActivityHistory.isEmpty()) {
                sb.append("\n\n").append(playbook.recentPagesTitle());
                for (String entry : runActivityHistory) {
                    sb.append('\n').append(entry);
                }
            }
        }
        return sb.toString();
    }

    /** The typed actions offered on the result card — chosen by stop situation (never enum names). */
    /** The transient follow-up choices of a finished run — offered as red tags until a DECISION runs. */
    private volatile java.util.List<String> outcomeOffers = java.util.Collections.emptyList();
    private volatile com.aresstack.askai.research.backend.ResearchRunOutcomeInfo lastOutcome;

    private java.util.List<String> outcomeOfferIds(
            com.aresstack.askai.research.backend.ResearchRunOutcomeInfo o) {
        java.util.List<String> ids = new ArrayList<String>();
        String stop = o.getStopReason();
        // D1: run offers get ids that are never semantic names ("run-plan", "retry-query"); the
        // "review" and "limit" offers are gone ("Finish sources" replaces them), and "end" finishes
        // the sources instead of cancelling the phase.
        if ("USER_CANCELLED".equals(stop)) {
            ids.add("run-plan");
            ids.add("sources");
            ids.add("end");
        } else if ("MCP_UNAVAILABLE".equals(stop)) {
            ids.add("retry-query");
            ids.add("config");
        } else if ("ERROR_BUDGET_EXHAUSTED".equals(stop)) {
            ids.add("retry-query");
            ids.add("sources");
            ids.add("end");
        } else if ("SUFFICIENT_EVIDENCE".equals(stop)
                || ("SOURCE_BUDGET_EXHAUSTED".equals(stop) && o.isEvidenceSufficient())) {
            ids.add("sources");
            ids.add("end");
        } else if ("RERANKER_UNAVAILABLE".equals(stop) || "RERANKER_TIMEOUT".equals(stop)
                || "RERANKER_INVALID_RESPONSE".equals(stop) || "SEARCH_TECHNICAL_PROBLEM".equals(stop)
                || "SCOPE_CONTROL_UNAVAILABLE".equals(stop)) {
            // Technical search/reranker failures: retry or fix the configuration.
            ids.add("retry-query");
            ids.add("config");
            ids.add("end");
        } else if ("RERANKER_CONFIGURATION_ERROR".equals(stop)) {
            // The snapshot/selection is invalid: fixing the configuration comes FIRST.
            ids.add("config");
            ids.add("retry-query");
            ids.add("end");
        } else if ("NO_SEMANTIC_MATCHES".equals(stop)) {
            // Semantic outcome, not a failure: no candidate passed the selection policy.
            ids.add("refine");
            ids.add("sources");
            ids.add("end");
        } else if ("NO_RELEVANT_PATHS".equals(stop) && !o.isEvidenceSufficient()) {
            ids.add("refine");
            ids.add("sources");
            ids.add("end");
        } else {
            // Budget exhausted with open evidence requirements.
            ids.add("run-plan");
            ids.add("sources");
            ids.add("refine");
            ids.add("end");
        }
        return ids;
    }

    /**
     * Run ONE offered outcome follow-up (red tag / run_command). Navigation offers (sources, config) never
     * consume the offer set; a DECISION consumes ALL offers — the same semantics the old result card had.
     */
    private String runOutcomeOffer(String id) {
        boolean navigation = "sources".equals(id) || "config".equals(id);
        String result = "handled: " + id;
        if ("run-plan".equals(id) || "retry-query".equals(id)) {
            continueResearchTurn();
        } else if ("sources".equals(id)) {
            openArtifactView("sources");
        } else if ("config".equals(id)) {
            sayAsAgent(playbook.isGerman()
                    ? "Die Einstellungen findest du im Zahnrad-Menü unten am Eingabefeld "
                            + "(Kategorie „Research Agent“)."
                    : "You find the settings in the gear menu at the composer "
                            + "(category „Research Agent“).");
        } else if ("refine".equals(id)) {
            narrateAsAgent("refine", narrator.refinePrompt()); // the composer is free; the user just types
        } else if ("end".equals(id)) {
            // The controlled end of the search: the user's finish-sources, never CANCEL (D1).
            result = executeCommandOnUiThread("finish-sources", "");
            if (!result.startsWith("handled")) {
                return result;
            }
        } else {
            return "rejected: unknown outcome action " + id;
        }
        if (!navigation) {
            outcomeOffers = java.util.Collections.emptyList();
            uiExecutor.execute(new Runnable() {
                public void run() {
                    fireStateChanged();
                }
            });
        }
        return result;
    }

    /**
     * Plan PR 15: "run-plan" and "retry-query" drive the search plan queue (D5). Outside research/running or
     * without a plan the user is asked to refine instead; a run offer dispatches no state command (Q13).
     */
    private void continueResearchTurn() {
        if (!runSearchPlan()) {
            narrateAsAgent("refine", narrator.refinePrompt());
        }
    }

    /** #28/#39.7: the ACTIVE passages derived from one source — read-only inspection. */
    public java.util.List<com.aresstack.askai.research.domain.Passage> passagesForSource(
            String sourceId) {
        return productiveResources == null || productiveResources.isClosed()
                ? java.util.Collections.<com.aresstack.askai.research.domain.Passage>emptyList()
                : productiveResources.passagesForSource(sourceId);
    }

    /** #39: import ONE user source through the canonical acceptance boundary. */
    public String importUserSource(
            com.aresstack.askai.research.capture.SourceImportService.SourceInput input) {
        if (productiveResources == null || productiveResources.isClosed()
                || productiveResources.sourceImportService() == null) {
            return "rejected: this session has no import capability";
        }
        com.aresstack.askai.research.capture.SourceImportService.ImportOutcome outcome =
                productiveResources.sourceImportService().importSource(input,
                        sessionLanguage.currentLanguage().getCode());
        technicalLog("source-import -> " + outcome.status
                + (outcome.sourceId != null ? " id=" + outcome.sourceId : "")
                + " warnings=" + outcome.warnings.size());
        // The import runs on a background worker (off-EDT slice); the state notification
        // marshals to the UI executor like every other background-triggered refresh —
        // listeners touch Swing and must never run on the import worker.
        onUi(new Runnable() {
            public void run() {
                fireStateChanged(); // the sources table re-reads the repository
            }
        });
        switch (outcome.status) {
            case IMPORTED:
                return "handled: imported \"" + outcome.title + "\" (" + outcome.sourceId
                        + (outcome.warnings.isEmpty() ? ")"
                                : ", " + outcome.warnings.size() + " warning(s))");
            case DUPLICATE:
                return "rejected: this content is already present (" + outcome.sourceId + ")";
            case EMPTY:
                return "rejected: no readable text in the input";
            default:
                return "rejected: import failed";
        }
    }

    /** #43 slice 9: the Sources view registers how a source gets focused (spike contract). */
    public interface SourcesFocusHandler {
        void focusSource(String sourceId);
    }

    private volatile SourcesFocusHandler sourcesFocusHandler;

    public void setSourcesFocusHandler(SourcesFocusHandler handler) {
        this.sourcesFocusHandler = handler;
    }

    /** Document [n] badge → reveal the Sources tab and focus that source (best effort). */
    public void revealSourceInSourcesTab(final String sourceId) {
        openArtifactView("sources");
        final SourcesFocusHandler handler = sourcesFocusHandler;
        if (handler != null) {
            uiExecutor.execute(new Runnable() {
                public void run() {
                    handler.focusSource(sourceId);
                }
            });
        }
    }

    /** Reveal an artifact tab via the host service; degrade VISIBLY when the host offers none. */
    private void openArtifactView(String artifactId) {
        com.aresstack.askai.plugin.api.service.ArtifactViewOpener opener = hostContext == null
                ? null : hostContext.getService(com.aresstack.askai.plugin.api.service.ArtifactViewOpener.class);
        if (opener != null) {
            opener.openArtifact(artifactId);
        } else {
            sayAsAgent(playbook.isGerman()
                    ? "Die Ansicht kann hier nicht geöffnet werden — bitte öffne den Tab \"" + artifactId
                            + "\" im Arbeitsbereich."
                    : "This view cannot be opened here — please open the \"" + artifactId
                            + "\" tab in the workspace.");
        }
    }

    private void applyActivity(ResearchBackendEvent event) {
        String id = event.getActivityId();
        switch (event.getActivityKind()) {
            case THINKING_STARTED:
                sink.startThinking(id, event.getTitle());
                break;
            case THINKING_UPDATE:
                sink.updateThinking(id, event.getText());
                break;
            case THINKING_FINISHED:
                sink.finishThinking(id, event.getText());
                break;
            case TOOL_STARTED:
                sink.startToolActivity(id, event.getTitle(), event.getText());
                break;
            case TOOL_UPDATE:
                sink.updateToolActivity(id, event.getTitle(), event.getText());
                break;
            case TOOL_COMPLETED:
                sink.completeToolActivity(id, event.getText());
                break;
            case TOOL_FAILED:
                sink.failToolActivity(id, event.getText());
                break;
            case APPROVAL_REQUIRED:
                sink.requestApproval(publish(id), event.getText());
                break;
            default:
                break;
        }
    }

    /**
     * Single source of command availability: the allowed set of the live state (productive mode reads the
     * authoritative resources state). This is the "available research actions" projection the UI renders —
     * it never re-implements phase rules.
     */
    private List<String> allowedCommandNames() {
        // ONE vocabulary everywhere: /search + /open (composer text adapters) plus the semantic state
        // commands the resolver accepts right now — the same names run_command and the red tags use.
        List<String> names = new ArrayList<String>();
        names.add("search");
        names.add("open");
        for (String name : SEMANTIC_COMMANDS) {
            if (resolveSemanticCommand(name) != null) {
                names.add(name);
            }
        }
        return names;
    }

    /** The composer route: plain prompts go to the backend; stop cancels the turn, never the phase. */
    private final class ResearchChatTarget implements ChatSubmissionTarget {
        public SubmissionAvailability getAvailability() {
            String stateId = state.getStateId();
            boolean terminal = com.aresstack.askai.research.state.oo.ResearchStateIds.isTerminal(stateId);
            if (disposed || handle == null || terminal) {
                return SubmissionAvailability.UNAVAILABLE;
            }
            if (productiveResources != null) {
                // Productive mode: "running" is the PHASE (research stays active between turns) — the
                // composer is busy only while an agent TURN is actually in flight. Otherwise the user
                // could never type again after "Agent turn completed".
                return agentTurnInFlight ? SubmissionAvailability.BUSY
                        : SubmissionAvailability.AVAILABLE;
            }
            // PR 05: the fake stays in RUNNING until the user finishes the phase, and its simulated
            // work is synchronous, so the composer stays free for follow-up messages.
            return SubmissionAvailability.AVAILABLE;
        }

        public void submitText(String text) {
            if (text != null && !text.trim().isEmpty()) {
                submitPrompt(text, "");
            }
        }

        public void stop() {
            if (postSearchSummaryInFlight) {
                stopAgentTurn(); // the review-abort path: cancels the model call, clears bubble + busy
                return;
            }
            if (activeManualSearchRequestId != null) {
                // Stop pressed DURING the user's web search: it stops THAT search — never the phase.
                // The runtime answers with a terminal event; the composer is released immediately.
                cancelManualWebSearch();
                setAgentTurnInFlight(false);
                return;
            }
            stopAgentTurn(); // D1: Stop cancels the turn, never the phase
        }
    }
}
