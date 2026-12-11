package com.aresstack.askai.ui;

import com.aresstack.askai.plugin.host.ChatSubmissionRouter;
import com.aresstack.askai.service.OllamaService;
import com.aresstack.askai.state.ApplicationStateService;
import com.aresstack.askai.ui.chat.ChatSessionId;
import org.junit.After;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The composer's model and a tab an agent owns (plan 5.1: opening a research tab loads no composer model). At app
 * start a restored tab learns its models before the plugin catalog has made the shared agent session active, so
 * the decision must come from the tab's own persisted interaction mode, not from the shared router, which is
 * still inactive then and describes only the visible tab afterwards. Model names are unique per test because
 * ChatModelWarmup's in-use count is shared by the whole test JVM.
 */
public class ComposerWarmupRestoreTest {

    private static final String QUESTING = "builtin.questing";
    private static final String YAPPING = "builtin.yapping";

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private final List<String> calls = new ArrayList<String>();
    private final List<ChatModelWarmup> warmups = new ArrayList<ChatModelWarmup>();

    @After
    public void releaseWarmups() {
        for (ChatModelWarmup warmup : warmups) {
            warmup.release();
        }
    }

    @Test
    public void aRestoredResearchTabWarmsNoComposerModelWhileTheRouterIsNotActiveYet() throws Exception {
        ChatSessionId tab = new ChatSessionId(UUID.randomUUID());
        ApplicationStateService state = state();
        state.putAndSave("chat." + tab + ".interactionMode", QUESTING);

        OllamaChatPanel.warmComposerModel(warmup(), router(false), state, tab, "w1-e2b");

        assertEquals(Collections.<String>emptyList(), calls);
    }

    @Test
    public void aNormalTabStillWarmsItsModel() throws Exception {
        ChatSessionId tab = new ChatSessionId(UUID.randomUUID());
        ApplicationStateService state = state();
        state.putAndSave("chat." + tab + ".interactionMode", YAPPING);

        OllamaChatPanel.warmComposerModel(warmup(), router(false), state, tab, "w2-e2b");

        assertEquals(Collections.singletonList("load w2-e2b 45m"), calls);
    }

    @Test
    public void aHiddenNormalTabWarmsEvenWhileTheVisibleTabRunsAnAgent() throws Exception {
        ChatSessionId tab = new ChatSessionId(UUID.randomUUID());
        ApplicationStateService state = state();
        state.putAndSave("chat." + tab + ".interactionMode", YAPPING);
        state.putAndSave("chat.interactionMode", QUESTING); // the global default the visible tab left behind

        OllamaChatPanel.warmComposerModel(warmup(), router(true), state, tab, "w3-e2b");

        assertEquals(Collections.singletonList("load w3-e2b 45m"), calls);
    }

    @Test
    public void aTabWithoutItsOwnModeFollowsTheGlobalModeAsTheHostDoes() throws Exception {
        ChatSessionId fresh = new ChatSessionId(UUID.randomUUID());
        ApplicationStateService state = state();
        state.putAndSave("chat.interactionMode", QUESTING);

        OllamaChatPanel.warmComposerModel(warmup(), router(false), state, fresh, "w4-e2b");
        assertTrue(calls.isEmpty());

        state.putAndSave("chat.interactionMode", YAPPING);
        OllamaChatPanel.warmComposerModel(warmup(), router(false), state, fresh, "w4-e2b");
        assertEquals(Collections.singletonList("load w4-e2b 45m"), calls);
    }

    @Test
    public void withoutAPersistedStateTheSharedRouterStillDecides() {
        OllamaChatPanel.warmComposerModel(warmup(), router(true), null, null, "w5-e2b");
        assertTrue(calls.isEmpty());
        OllamaChatPanel.warmComposerModel(warmup(), router(false), null, null, "w5-e2b");
        assertEquals(Collections.singletonList("load w5-e2b 45m"), calls);
    }

    @Test
    public void aWarmNormalTabThatSwitchesToResearchFreesItsModel() throws Exception {
        ChatSessionId tab = new ChatSessionId(UUID.randomUUID());
        ApplicationStateService state = state();
        ChatModelWarmup warmup = warmup();
        state.putAndSave("chat." + tab + ".interactionMode", YAPPING);
        OllamaChatPanel.warmComposerModel(warmup, router(false), state, tab, "w6-e2b");
        assertEquals("w6-e2b", warmup.activeModel());

        // the host persists Questing before it starts the agent; the router change then reaches the tab
        state.putAndSave("chat." + tab + ".interactionMode", QUESTING);
        OllamaChatPanel.warmComposerModel(warmup, router(true), state, tab, "w6-e2b");

        assertNull(warmup.activeModel());
        assertEquals(Collections.singletonList("load w6-e2b 45m"), calls);
    }

    @Test
    public void aResearchTabWithoutARunningAgentFollowsItsComposerOnceItSendsToIt() throws Exception {
        ChatSessionId tab = new ChatSessionId(UUID.randomUUID());
        ApplicationStateService state = state();
        ChatModelWarmup warmup = warmup();
        state.putAndSave("chat." + tab + ".interactionMode", QUESTING); // plugin disabled: no session starts

        OllamaChatPanel.warmComposerModel(warmup, router(false), state, tab, "w7-a");
        assertTrue("restoring still loads nothing", calls.isEmpty());

        OllamaChatPanel.composerSends(warmup, "w7-a"); // the prompt goes to the composer model itself
        OllamaChatPanel.warmComposerModel(warmup, router(false), state, tab, "w7-b"); // user picks another model

        assertEquals(Arrays.asList("load w7-a 45m", "unload w7-a", "load w7-b 45m"), calls);
    }

    // ---------------------------------------------------------------------------------------------------------

    private ApplicationStateService state() throws Exception {
        File file = new File(folder.getRoot(), "application-state.json");
        return new ApplicationStateService(file);
    }

    private ChatModelWarmup warmup() {
        ChatModelWarmup warmup = new ChatModelWarmup(service(), () -> "45m", name -> false, msg -> { }, new Inline());
        warmups.add(warmup);
        return warmup;
    }

    private static ChatSubmissionRouter router(boolean active) {
        return (ChatSubmissionRouter) Proxy.newProxyInstance(ComposerWarmupRestoreTest.class.getClassLoader(),
                new Class<?>[]{ChatSubmissionRouter.class}, (proxy, method, args) ->
                        method.getName().equals("isActive") ? Boolean.valueOf(active) : null);
    }

    private OllamaService service() {
        return (OllamaService) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{OllamaService.class}, (proxy, method, args) -> {
                    OllamaService.ActionListener listener = null;
                    if (method.getName().equals("loadModel")) {
                        calls.add("load " + args[0] + " " + args[1]);
                        listener = (OllamaService.ActionListener) args[2];
                    } else if (method.getName().equals("unloadModel")) {
                        calls.add("unload " + args[0]);
                        listener = (OllamaService.ActionListener) args[1];
                    }
                    if (listener != null) {
                        listener.onComplete("ok");
                    }
                    return null;
                });
    }

    /** Runs queued steps inline, in order. */
    private static final class Inline extends AbstractExecutorService {
        public void execute(Runnable r) { r.run(); }
        public void shutdown() { }
        public List<Runnable> shutdownNow() { return new ArrayList<Runnable>(); }
        public boolean isShutdown() { return false; }
        public boolean isTerminated() { return false; }
        public boolean awaitTermination(long t, TimeUnit u) { return true; }
    }
}
