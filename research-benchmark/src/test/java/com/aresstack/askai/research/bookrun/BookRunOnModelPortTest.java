package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.agent.model.port.ModelFailure;
import com.aresstack.askai.agent.model.port.ModelSlot;
import com.aresstack.askai.agent.model.port.resource.ResourceSnapshot;
import com.aresstack.askai.agent.model.port.resource.SlotBinding;
import com.aresstack.askai.client.ModelContextSizes;
import com.aresstack.askai.modelport.ModelPortSettings;
import com.aresstack.askai.modelport.ModelPortSettingsRepository;
import com.aresstack.askai.modelport.OllamaModelPort;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.runtime.inference.ResearchModelSlots;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.sentencecheck.SentenceCheck;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * The book run on the platform's REAL model port: the three chats {@link BookRunJob.Models#onPort} builds for the
 * chat command {@code /start-book-run}, behind the repeat rule of the job ({@link BookRunJob.Guarded}), against a
 * scripted Ollama ({@code /api/chat}, {@code /api/show}, {@code /api/tags}, {@code /api/ps}, {@code /api/generate},
 * as in the port's own tests). The plugin's tests prove the job on scripted chats and {@code onPort} on fake ports;
 * the port's tests prove the port on bare requests. This is the seam between them: which model and which context a
 * role of the run really reaches the wire with, what the run takes as its capacity and context, and how the port's
 * failures arrive at the repeat rule.
 *
 * <p>It lives here because only this module has the app ({@link OllamaModelPort}) and the plugin ({@link BookRunJob})
 * on one test classpath, and in the package of the job because the repeat rule and the run in flight are not public;
 * nothing of the product depends on this module.</p>
 */
public class BookRunOnModelPortTest {

    private static final List<ChatMessage> ASK = Collections.singletonList(ChatMessage.user("Frage"));
    private static final String SCHEMA = "{\"type\":\"object\"}";
    /**
     * Two models of the tests' own settings files: no slot ships with them and no preset knows their context, so a
     * request that names one of them can only have it from the settings.
     */
    private static final String OWN_MODEL = "own-model:test";
    private static final String OTHER_MODEL = "other-model:test";
    private static final ModelSlot RESEARCH = EvidenceBundleJudge.ROLE.getSlot();
    private static final ModelSlot WRITER = PlanSectionWriter.REWRITE_ROLE.getSlot();
    private static final ModelSlot CHECK = SentenceCheck.ROLE.getSlot();
    private static final EmbeddingPort NO_EMBEDDINGS = (role, texts) -> Collections.emptyList();

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private HttpServer server;
    private final List<String> chats = new CopyOnWriteArrayList<String>();
    private final List<String> unloads = new CopyOnWriteArrayList<String>();
    private final ConcurrentLinkedDeque<Reply> replies = new ConcurrentLinkedDeque<Reply>();
    private final List<Long> pauses = new CopyOnWriteArrayList<Long>();
    /** The models the scripted Ollama has installed: every model the product defaults name, and the tests' own. */
    private volatile String installed = installedByDefault();
    private volatile CountDownLatch gate;
    private File configuration;
    private OllamaModelPort port;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/chat", this::chat);
        // every model thinks and can turn it off, so the wire shows what a role asked for
        server.createContext("/api/show", exchange -> {
            drain(exchange.getRequestBody());
            respond(exchange, 200, "{\"modelfile\":\"\",\"parameters\":\"\",\"template\":\"\",\"details\":"
                    + "{\"family\":\"gemma4\"},\"capabilities\":[\"completion\",\"tools\",\"thinking\"]}");
        });
        server.createContext("/api/tags", exchange -> {
            drain(exchange.getRequestBody());
            StringBuilder body = new StringBuilder("{\"models\":[");
            String[] names = installed.isEmpty() ? new String[0] : installed.split(",");
            for (int i = 0; i < names.length; i++) {
                body.append(i == 0 ? "" : ",").append("{\"name\":\"").append(names[i]).append("\",\"model\":\"")
                        .append(names[i]).append("\",\"modified_at\":\"2026-01-01T00:00:00.000000+01:00\","
                        + "\"size\":1000,\"digest\":\"abc\",\"details\":{\"format\":\"gguf\",\"family\":\"x\","
                        + "\"parameter_size\":\"2B\",\"quantization_level\":\"Q4_K_M\"}}");
            }
            respond(exchange, 200, body.append("]}").toString());
        });
        server.createContext("/api/ps", exchange -> respond(exchange, 200, "{\"models\":[]}"));
        // a change of model unloads the model it leaves (keep_alive 0) before the next call
        server.createContext("/api/generate", exchange -> {
            unloads.add(new String(drain(exchange.getRequestBody()), StandardCharsets.UTF_8));
            respond(exchange, 200, "{\"model\":\"x\",\"response\":\"\",\"done\":true}");
        });
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        configuration = folder.newFolder("askai");
    }

    @After
    public void tearDown() {
        CountDownLatch held = gate;
        if (held != null) {
            held.countDown();
        }
        if (port != null) {
            port.close();
        }
        server.stop(0);
    }

    // ------------------------------------------------------------------ what a role reaches the wire with

    /**
     * A fresh install (no settings file): every role of the run is answered, by the model the platform resolves its
     * slot to and with that model's context, and the run takes its capacity and the size of its bundles from what the
     * port reports for the research role.
     */
    @Test
    public void onProductDefaultsEveryRoleIsAnsweredByTheModelOfItsSlotWithThatModelsContext() throws Exception {
        BookRunJob.Models models = open();
        BookRunJob.Run run = run(models);
        ModelPortSettings defaults = ModelPortSettings.defaults();

        replies.add(ok("the research answer"));
        MainModelChatResult research = run.research.completeJson(ASK, 0, 512, SCHEMA);
        assertTrue(research.getDetail(), research.isOk());
        assertEquals("the research answer", research.getText());
        JsonObject sent = chat(0);
        assertRoleOnTheWire(sent, RESEARCH, defaults);
        assertEquals("the schema of the call is the answer format", "object",
                sent.getAsJsonObject("format").get("type").getAsString());
        assertEquals(0.0d, sent.getAsJsonObject("options").get("temperature").getAsDouble(), 0.0d);
        assertEquals(512, sent.getAsJsonObject("options").get("num_predict").getAsInt());

        replies.add(ok("the section"));
        MainModelChatResult written = run.writer.complete(ASK, 0.3, 800);
        assertTrue(written.getDetail(), written.isOk());
        assertEquals("the section", written.getText());
        assertRoleOnTheWire(chat(1), WRITER, defaults);
        assertTrue("prose has no answer format", !chat(1).has("format") || chat(1).get("format").isJsonNull());

        replies.add(ok("the verdict"));
        MainModelChatResult checked = run.check.completeJson(ASK, 0, 300, "");
        assertTrue(checked.getDetail(), checked.isOk());
        assertEquals("the verdict", checked.getText());
        assertRoleOnTheWire(chat(2), CHECK, defaults);
        assertEquals("without a schema the answer format is plain JSON", "json",
                chat(2).get("format").getAsString());

        ResourceSnapshot view = port.resources();
        SlotBinding binding = BookRunJob.Models.resolved(view, RESEARCH);
        assertEquals("the run sizes its bundles for the context of the research model",
                binding.getContextTokens(), models.getContextTokens());
        assertEquals("the run makes as many calls at once as the research model takes",
                view.capacityOf(binding.getSlot()).get().getMaxConcurrentCalls(), models.getCapacity());
        assertEquals("the product default: the port's default capacity", ModelPortSettings.DEFAULT_CAPACITY,
                models.getCapacity());
        assertEquals("the product default: the preset context of the model behind the research slot",
                ModelContextSizes.preset(defaults.resolveModel(RESEARCH.getName())), models.getContextTokens());
        assertTrue("nothing was waited for or made again: " + pauses, pauses.isEmpty());
        assertEquals(0, run.repeated.get());

        // no memory budget is set, so two models never stay loaded side by side: where the roles of a fresh install
        // run on different models, every change between them unloads the model it leaves before the next call
        int changes = 0;
        ModelSlot[] order = {RESEARCH, WRITER, CHECK};
        for (int i = 1; i < order.length; i++) {
            if (!defaults.resolveModel(order[i].getName()).equals(defaults.resolveModel(order[i - 1].getName()))) {
                changes++;
            }
        }
        assertEquals("one unload per change of model between research, writing and checking: " + unloads, changes,
                unloads.size());
    }

    /**
     * The user's settings rule the run: a model, a context and a capacity set for the slot of the evidence judge are
     * what its calls go out with and what the run plans with; the other roles keep theirs.
     */
    @Test
    public void aModelContextAndCapacityFromTheSettingsAreWhatTheRunPlansWithAndSends() throws Exception {
        Map<String, String> slots = new HashMap<String, String>();
        slots.put(RESEARCH.getName(), OWN_MODEL);
        Map<String, Integer> contexts = new HashMap<String, Integer>();
        contexts.put(OWN_MODEL, 12288);
        Map<String, Integer> capacities = new HashMap<String, Integer>();
        capacities.put(OWN_MODEL, 2);
        ModelPortSettings settings = new ModelPortSettings(ModelPortSettings.DEFAULT_CAPACITY, capacities, null,
                slots, contexts, null, null, "15m", ModelPortSettings.DEFAULT_IMPLICIT_WAIT_SECONDS,
                ModelPortSettings.DEFAULT_RESIDENCY_REFRESH_SECONDS);
        save(settings);
        BookRunJob.Models models = open();
        BookRunJob.Run run = run(models);

        assertEquals(2, models.getCapacity());
        assertEquals(12288, models.getContextTokens());
        assertTrue(run.research.completeJson(ASK, 0, 512, SCHEMA).isOk());
        assertEquals(OWN_MODEL, chat(0).get("model").getAsString());
        assertEquals(12288, chat(0).getAsJsonObject("options").get("num_ctx").getAsInt());
        assertEquals("keep_alive from the settings", "15m", chat(0).get("keep_alive").getAsString());

        assertTrue(run.check.completeJson(ASK, 0, 300, "").isOk());
        String checkModel = settings.resolveModel(CHECK.getName());
        assertEquals("the check keeps the model its own slot resolves to", checkModel,
                chat(1).get("model").getAsString());
        assertEquals(settings.contextOf(checkModel), chat(1).getAsJsonObject("options").get("num_ctx").getAsInt());
    }

    /**
     * What a user usually sets: one model for the Sources phase and one for the Document phase, nothing for the roles
     * below them. A model set for a phase replaces the model a slot below it ships with, so the evidence judge runs
     * on the first, writer and sentence check on the second, and the run has to plan with the model, the context
     * and the capacity the port then really calls with.
     */
    @Test
    public void theModelsAUserSetForThePhasesReachTheRolesBelowThem() throws Exception {
        Map<String, String> slots = new HashMap<String, String>();
        slots.put(ResearchModelSlots.PHASE_RESEARCH.getName(), OWN_MODEL);
        slots.put(ResearchModelSlots.PHASE_DRAFT.getName(), OTHER_MODEL);
        Map<String, Integer> contexts = new HashMap<String, Integer>();
        contexts.put(OWN_MODEL, 20480);
        contexts.put(OTHER_MODEL, 12288);
        Map<String, Integer> capacities = new HashMap<String, Integer>();
        capacities.put(OWN_MODEL, 3);
        capacities.put(OTHER_MODEL, 2);
        save(new ModelPortSettings(ModelPortSettings.DEFAULT_CAPACITY, capacities, null, slots, contexts, null, null,
                ModelPortSettings.DEFAULT_KEEP_ALIVE, ModelPortSettings.DEFAULT_IMPLICIT_WAIT_SECONDS,
                ModelPortSettings.DEFAULT_RESIDENCY_REFRESH_SECONDS));
        BookRunJob.Models models = open();
        BookRunJob.Run run = run(models);

        assertEquals("as many calls at once as the model of the Sources phase takes", 3, models.getCapacity());
        assertEquals("bundles sized for the context of the model of the Sources phase", 20480,
                models.getContextTokens());
        assertTrue(run.research.completeJson(ASK, 0, 512, SCHEMA).isOk());
        assertEquals(OWN_MODEL, chat(0).get("model").getAsString());
        assertEquals("the context the bundles were sized for is the one that goes out", 20480,
                chat(0).getAsJsonObject("options").get("num_ctx").getAsInt());

        MainModelChatResult written = run.writer.complete(ASK, 0.3, 800);
        assertTrue(written.getDetail(), written.isOk());
        assertEquals("the model of the Document phase, not the one the writer slot ships with", OTHER_MODEL,
                chat(1).get("model").getAsString());
        assertEquals(12288, chat(1).getAsJsonObject("options").get("num_ctx").getAsInt());

        MainModelChatResult checked = run.check.completeJson(ASK, 0, 300, "");
        assertTrue(checked.getDetail(), checked.isOk());
        assertEquals(OTHER_MODEL, chat(2).get("model").getAsString());
        assertEquals(12288, chat(2).getAsJsonObject("options").get("num_ctx").getAsInt());
        assertEquals("writer and check share a model: the one change is from research to writing: " + unloads, 1,
                unloads.size());
    }

    /**
     * A user who set nothing but the default slot: a role whose slot ships with a model of its own keeps it, since
     * only a model set for the slot or for its phase replaces a shipped one; a role without one follows the default
     * slot. Whatever each role resolves to, the run plans with the context of the model its research calls really get.
     */
    @Test
    public void aModelSetForTheDefaultSlotAloneDoesNotMoveARoleThatShipsWithItsOwnModel() throws Exception {
        Map<String, String> slots = new HashMap<String, String>();
        slots.put(ModelPortSettings.DEFAULT_SLOT, OWN_MODEL);
        Map<String, Integer> contexts = new HashMap<String, Integer>();
        contexts.put(OWN_MODEL, 20480);
        ModelPortSettings settings = new ModelPortSettings(ModelPortSettings.DEFAULT_CAPACITY, null, null, slots,
                contexts, null, null, ModelPortSettings.DEFAULT_KEEP_ALIVE,
                ModelPortSettings.DEFAULT_IMPLICIT_WAIT_SECONDS, ModelPortSettings.DEFAULT_RESIDENCY_REFRESH_SECONDS);
        save(settings);
        BookRunJob.Models models = open();
        BookRunJob.Run run = run(models);
        String researchModel = expectedWithOnlyTheDefaultSlotSet(RESEARCH);
        String checkModel = expectedWithOnlyTheDefaultSlotSet(CHECK);
        String writerModel = expectedWithOnlyTheDefaultSlotSet(WRITER);

        assertEquals("bundles sized for the context of the model the research calls get",
                settings.contextOf(researchModel), models.getContextTokens());
        assertEquals(ModelPortSettings.DEFAULT_CAPACITY, models.getCapacity());
        assertTrue(run.research.completeJson(ASK, 0, 512, SCHEMA).isOk());
        assertEquals(researchModel, chat(0).get("model").getAsString());
        assertEquals(settings.contextOf(researchModel),
                chat(0).getAsJsonObject("options").get("num_ctx").getAsInt());
        assertTrue(run.check.completeJson(ASK, 0, 300, "").isOk());
        assertEquals(checkModel, chat(1).get("model").getAsString());
        assertEquals(settings.contextOf(checkModel), chat(1).getAsJsonObject("options").get("num_ctx").getAsInt());
        assertTrue(run.writer.complete(ASK, 0.3, 800).isOk());
        assertEquals("the default slot does not replace the model a slot ships with", writerModel,
                chat(2).get("model").getAsString());
        assertEquals(settings.contextOf(writerModel), chat(2).getAsJsonObject("options").get("num_ctx").getAsInt());
    }

    /** The model of a role when only the default slot is set to {@link #OWN_MODEL}: its shipped one, else that. */
    private static String expectedWithOnlyTheDefaultSlotSet(ModelSlot slot) {
        String shipped = ModelPortSettings.DEFAULT_SLOT_MODELS.get(slot.getName());
        return shipped == null ? OWN_MODEL : shipped;
    }

    /**
     * A slot that ships with its own model is one the port lists, so the run reads the binding of the slot itself
     * and never that of its phase, which names another model and another context: the bundles of the run are sized
     * for the model its calls go to.
     */
    @Test
    public void theRunReadsTheBindingOfTheSlotItsCallsGoToNotThatOfThePhase() throws Exception {
        BookRunJob.Models models = open();
        ModelPortSettings defaults = ModelPortSettings.defaults();
        ResourceSnapshot view = port.resources();

        for (ModelSlot slot : new ModelSlot[]{RESEARCH, WRITER, CHECK}) {
            SlotBinding binding = BookRunJob.Models.resolved(view, slot);
            String model = defaults.resolveModel(slot.getName());
            assertEquals("the binding the run reads for " + slot.getName() + " names the model of its calls", model,
                    binding.getModelLabel());
            assertEquals(defaults.contextOf(model), binding.getContextTokens());
        }
        assertEquals(defaults.contextOf(defaults.resolveModel(RESEARCH.getName())), models.getContextTokens());
    }

    // ------------------------------------------------------------------ failures at the repeat rule

    /**
     * A model service that drops the call (the runner died, HTTP 500) arrives as a failure of the provider: the run
     * makes the call again after its two waits and goes on when the service is back; a service that stays down ends
     * the call as a provider failure that names the port's kind.
     */
    @Test
    public void aServerErrorIsAProviderFailureTheRunMakesAgain() throws Exception {
        BookRunJob.Run run = run(open());

        replies.add(error("llama runner process has terminated"));
        replies.add(error("llama runner process has terminated"));
        replies.add(ok("back again"));
        MainModelChatResult result = run.research.completeJson(ASK, 0, 512, SCHEMA);
        assertTrue(result.getDetail(), result.isOk());
        assertEquals("back again", result.getText());
        assertEquals("the call and its two repeats", 3, chats.size());
        assertEquals(Arrays.asList(BookRunJob.Guarded.FIRST_WAIT_MILLIS, BookRunJob.Guarded.SECOND_WAIT_MILLIS),
                pauses);
        assertEquals(2, run.repeated.get());
        assertEquals("an answered call is no sign of a service that is down", 0, run.givenUp.get());

        for (int i = 0; i <= BookRunJob.Guarded.PROVIDER_REPEATS; i++) {
            replies.add(error("llama runner process has terminated"));
        }
        result = run.writer.complete(ASK, 0.3, 800);
        assertEquals(result.getDetail(), MainModelChatResult.Status.PROVIDER_FAILURE, result.getStatus());
        assertTrue("the detail names the kind of the port, which the repeat rule reads: " + result.getDetail(),
                result.getDetail().startsWith("main-model call failed: " + ModelFailure.Kind.PROVIDER_ERROR));
        assertEquals(3 + 1 + BookRunJob.Guarded.PROVIDER_REPEATS, chats.size());
        assertEquals(1, run.givenUp.get());
    }

    /**
     * An answer without text arrives as an invalid response and is asked for once more, at once; an answer of
     * reasoning only and a JSON answer cut off at its budget are invalid too, but the same call would end the same
     * way, so they are not made again.
     */
    @Test
    public void anEmptyAnswerIsAnInvalidResponseAskedForOnceMoreACutOffOneIsNot() throws Exception {
        BookRunJob.Run run = run(open());

        replies.add(ok(""));
        replies.add(ok(""));
        MainModelChatResult empty = run.research.completeJson(ASK, 0, 512, SCHEMA);
        assertEquals(empty.getDetail(), MainModelChatResult.Status.INVALID_RESPONSE, empty.getStatus());
        assertTrue(empty.getDetail(), empty.getDetail().startsWith("main-model call failed: "
                + ModelFailure.Kind.INVALID_RESPONSE));
        assertEquals("the call and its one repeat", 1 + BookRunJob.Guarded.EMPTY_REPEATS, chats.size());
        assertEquals(1, run.repeated.get());
        assertTrue("an empty answer is asked for again without a wait: " + pauses, pauses.isEmpty());

        replies.add(done("", "thought about it at length", "stop"));
        MainModelChatResult reasoning = run.research.completeJson(ASK, 0, 512, SCHEMA);
        assertEquals(reasoning.getDetail(), MainModelChatResult.Status.INVALID_RESPONSE, reasoning.getStatus());
        assertTrue(reasoning.getDetail(), reasoning.getDetail().contains("reasoning only"));
        assertEquals("reasoning only is not asked for again", 3, chats.size());

        replies.add(done("half an answer", "", "length"));
        MainModelChatResult cut = run.research.completeJson(ASK, 0, 512, SCHEMA);
        assertEquals(cut.getDetail(), MainModelChatResult.Status.INVALID_RESPONSE, cut.getStatus());
        assertTrue(cut.getDetail(), cut.isCutOff());
        assertEquals("a cut-off JSON answer is not asked for again", 4, chats.size());
        assertEquals(1, run.repeated.get());
        assertEquals("answers that came back say nothing about the service", 0, run.givenUp.get());
    }

    /**
     * What the port refuses before any request is a provider failure with the port's kind in front, which the repeat
     * rule reads as a refusal: a context the model does not have and a model that is not installed are met again by
     * the same call, so it is made once and nothing is waited for.
     */
    @Test
    public void aRefusalOfThePortBeforeTheRequestIsNotMadeAgain() throws Exception {
        String writerModel = ModelPortSettings.defaults().resolveModel(WRITER.getName());
        Map<String, Integer> contexts = new HashMap<String, Integer>();
        contexts.put(writerModel, 4096); // below what the writer's role needs per call
        save(new ModelPortSettings(ModelPortSettings.DEFAULT_CAPACITY, null, null, null, contexts, null, null,
                ModelPortSettings.DEFAULT_KEEP_ALIVE, ModelPortSettings.DEFAULT_IMPLICIT_WAIT_SECONDS,
                ModelPortSettings.DEFAULT_RESIDENCY_REFRESH_SECONDS));
        BookRunJob.Run run = run(open());

        MainModelChatResult tooLarge = run.writer.complete(ASK, 0.3, 800);
        assertEquals(tooLarge.getDetail(), MainModelChatResult.Status.PROVIDER_FAILURE, tooLarge.getStatus());
        assertTrue(tooLarge.getDetail(), tooLarge.getDetail().startsWith("main-model call failed: "
                + ModelFailure.Kind.CONTEXT_TOO_LARGE));

        installed = "another-model:latest"; // Ollama answers, and the writer's model is not among its models
        port.close();
        run = run(open());
        MainModelChatResult missing = run.writer.complete(ASK, 0.3, 800);
        assertEquals(missing.getDetail(), MainModelChatResult.Status.PROVIDER_FAILURE, missing.getStatus());
        assertTrue(missing.getDetail(), missing.getDetail().startsWith("main-model call failed: "
                + ModelFailure.Kind.NO_BINDING));
        assertTrue("the user reads which model to install: " + missing.getDetail(),
                missing.getDetail().contains(writerModel));

        assertTrue("nothing reached the model service: " + chats, chats.isEmpty());
        assertTrue("nothing was waited for: " + pauses, pauses.isEmpty());
        assertEquals(0, run.repeated.get());
        assertEquals("a refusal says nothing about a service that restarts", 0, run.givenUp.get());
    }

    /**
     * A call that finds no free place within the port's own wait is refused as a capacity time-out; the repeat rule
     * does not make it again, since the repeat would wait the same time out once more.
     */
    @Test
    public void aCallWithoutAFreePlaceWithinThePortsWaitIsNotMadeAgain() throws Exception {
        save(new ModelPortSettings(1, null, null, null, null, null, null, ModelPortSettings.DEFAULT_KEEP_ALIVE, 0,
                ModelPortSettings.DEFAULT_RESIDENCY_REFRESH_SECONDS));
        final BookRunJob.Run run = run(open());
        gate = new CountDownLatch(1);
        final AtomicReference<MainModelChatResult> first = new AtomicReference<MainModelChatResult>();
        Thread holder = new Thread(() -> first.set(run.research.completeJson(ASK, 0, 512, SCHEMA)), "holds-the-place");
        holder.start();
        long deadline = System.currentTimeMillis() + 20_000L;
        while (chats.isEmpty() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals("the first call holds the one place", 1, chats.size());

        MainModelChatResult refused = run.research.completeJson(ASK, 0, 512, SCHEMA);
        assertEquals(refused.getDetail(), MainModelChatResult.Status.PROVIDER_FAILURE, refused.getStatus());
        assertTrue(refused.getDetail(), refused.getDetail().startsWith("main-model call failed: "
                + ModelFailure.Kind.CAPACITY_TIMEOUT));
        assertEquals("the refused call never reached the model service", 1, chats.size());
        assertTrue("nothing was waited for: " + pauses, pauses.isEmpty());
        assertEquals(0, run.repeated.get());
        assertEquals("a full model is no sign of a service that is down", 0, run.givenUp.get());

        gate.countDown();
        holder.join(20_000L);
        assertNotNull("the call that held the place ended", first.get());
        assertTrue(first.get().getDetail(), first.get().isOk());
    }

    /**
     * A call that finds every place of its model taken waits at the port and is answered once a place is free. For
     * the run that is no failure: nothing is made again and nothing counts against the model service, and the service
     * never has more calls at once than the capacity the run was told.
     */
    @Test
    public void aCallThatWaitsForAPlaceIsAnsweredAndIsNoFailureOfTheRun() throws Exception {
        save(new ModelPortSettings(1, null, null, null, null, null, null, ModelPortSettings.DEFAULT_KEEP_ALIVE,
                ModelPortSettings.DEFAULT_IMPLICIT_WAIT_SECONDS, ModelPortSettings.DEFAULT_RESIDENCY_REFRESH_SECONDS));
        BookRunJob.Models models = open();
        assertEquals("the run is told the one place", 1, models.getCapacity());
        final BookRunJob.Run run = run(models);
        gate = new CountDownLatch(1);
        final List<MainModelChatResult> results = new CopyOnWriteArrayList<MainModelChatResult>();
        Thread[] callers = new Thread[2];
        for (int i = 0; i < callers.length; i++) {
            callers[i] = new Thread(() -> results.add(run.research.completeJson(ASK, 0, 512, SCHEMA)), "caller-" + i);
            callers[i].start();
        }
        long deadline = System.currentTimeMillis() + 20_000L;
        while ((chats.isEmpty() || waiting(RESEARCH) < 1) && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals("one call holds the place, the other waits at the port", 1, waiting(RESEARCH));
        assertEquals("the waiting call has not reached the model service", 1, chats.size());

        gate.countDown();
        for (Thread caller : callers) {
            caller.join(20_000L);
        }
        assertEquals(2, results.size());
        for (MainModelChatResult result : results) {
            assertTrue(result.getDetail(), result.isOk());
        }
        assertEquals("the call that waited went out after the first", 2, chats.size());
        assertTrue("nothing was waited for by the repeat rule: " + pauses, pauses.isEmpty());
        assertEquals(0, run.repeated.get());
        assertEquals(0, run.givenUp.get());
    }

    /**
     * The run counts a change of model by the model an answer names ({@link BookRun.Metered}). An answer of the port
     * names the model behind the slot; a call the port fails names none, only its slot. Such a call is no change of
     * model, so the count in the report of a run with failed calls stays what really changed.
     */
    @Test
    public void aFailedCallOfThePortIsNoChangeOfModelInTheCountOfTheRun() throws Exception {
        BookRunJob.Run run = run(open());
        BookRun.Switches switches = new BookRun.Switches();
        BookRun.Metered research = new BookRun.Metered(run.research, new BookRun.Step("research"), switches);
        BookRun.Metered writer = new BookRun.Metered(run.writer, new BookRun.Step("writing"), switches);

        assertTrue(research.completeJson(ASK, 0, 512, SCHEMA).isOk());
        replies.add(done("", "thought about it at length", "stop")); // fails, and is not asked for again
        assertFalse(research.completeJson(ASK, 0, 512, SCHEMA).isOk());
        assertTrue(research.completeJson(ASK, 0, 512, SCHEMA).isOk());
        assertEquals("one model answered before and after the failed call", 0, switches.count);

        assertTrue(writer.complete(ASK, 0.3, 800).isOk());
        ModelPortSettings defaults = ModelPortSettings.defaults();
        boolean otherModel = !defaults.resolveModel(WRITER.getName()).equals(
                defaults.resolveModel(RESEARCH.getName()));
        assertEquals("the writer's answer names the model of its own slot", otherModel ? 1 : 0, switches.count);
    }

    // ------------------------------------------------------------------ helpers

    private static String installedByDefault() {
        Set<String> models = new LinkedHashSet<String>();
        models.add(ModelPortSettings.DEFAULT_MODEL);
        models.addAll(ModelPortSettings.DEFAULT_SLOT_MODELS.values());
        models.add(OWN_MODEL);
        models.add(OTHER_MODEL);
        return String.join(",", models);
    }

    /** The models of the run on the app's port over this test's configuration folder and the scripted Ollama. */
    private BookRunJob.Models open() {
        port = BookRunAppPort.open(configuration, "http://127.0.0.1:" + server.getAddress().getPort());
        BookRunJob.Models models = BookRunJob.Models.onPort(port, NO_EMBEDDINGS);
        assertNotNull(models);
        return models;
    }

    /** The run in flight as the job builds it: every chat behind the repeat rule, the waits recorded, not slept. */
    private BookRunJob.Run run(BookRunJob.Models models) {
        return new BookRunJob.Run(models, pauses::add, line -> {
        });
    }

    private void save(ModelPortSettings settings) throws IOException {
        new ModelPortSettingsRepository(new File(configuration, BookRunAppPort.PORT_SETTINGS)).save(settings);
    }

    /**
     * The request names the model the platform resolves the role's slot to, which is also the model of the binding
     * the run reads from the port's view, and carries that binding's context; the role's thinking is off, an
     * oversized prompt is refused instead of cut, and the keep-alive of the settings keeps the model warm.
     */
    private void assertRoleOnTheWire(JsonObject sent, ModelSlot slot, ModelPortSettings settings) {
        SlotBinding binding = BookRunJob.Models.resolved(port.resources(), slot);
        assertNotNull("the port reports a binding for " + slot, binding);
        String model = settings.resolveModel(slot.getName());
        assertEquals(slot + ": the binding the run reads is the model the port calls", model,
                binding.getModelLabel());
        assertEquals(slot + ": the model of the slot, never named by the plugin", model,
                sent.get("model").getAsString());
        assertEquals(slot + ": the context the port reports is the one it sends", binding.getContextTokens(),
                sent.getAsJsonObject("options").get("num_ctx").getAsInt());
        assertEquals(slot + ": the preset of the model", ModelContextSizes.preset(model),
                binding.getContextTokens());
        assertFalse(slot + ": the roles of the run think off", sent.get("think").getAsBoolean());
        assertFalse(slot + ": an oversized prompt is refused, not cut", sent.get("truncate").getAsBoolean());
        assertEquals(settings.getKeepAlive(), sent.get("keep_alive").getAsString());
    }

    private JsonObject chat(int index) {
        return JsonParser.parseString(chats.get(index)).getAsJsonObject();
    }

    /** The calls waiting at the port for a place of the model behind a slot. */
    private int waiting(ModelSlot slot) {
        ResourceSnapshot view = port.resources();
        SlotBinding binding = BookRunJob.Models.resolved(view, slot);
        return view.capacityOf(binding.getSlot()).get().getWaitingReservations();
    }

    // ------------------------------------------------------------------ scripted Ollama

    /** One scripted answer of {@code /api/chat}. */
    private static final class Reply {
        final int status;
        final String body;

        Reply(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    private static Reply ok(String content) {
        return done(content, "", "stop");
    }

    private static Reply done(String content, String thinking, String reason) {
        return new Reply(200, "{\"message\":{\"role\":\"assistant\",\"content\":\"" + content + "\",\"thinking\":\""
                + thinking + "\"},\"done\":true,\"done_reason\":\"" + reason + "\",\"prompt_eval_count\":12,"
                + "\"eval_count\":3,\"eval_duration\":1}\n");
    }

    private static Reply error(String message) {
        return new Reply(500, "{\"error\":\"" + message + "\"}");
    }

    private void chat(HttpExchange exchange) throws IOException {
        chats.add(new String(drain(exchange.getRequestBody()), StandardCharsets.UTF_8));
        CountDownLatch held = gate;
        if (held != null) {
            try {
                held.await(30, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
        Reply reply = replies.poll();
        if (reply == null) {
            reply = ok("ok");
        }
        respond(exchange, reply.status, reply.body);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            OutputStream out = exchange.getResponseBody();
            out.write(bytes);
            out.close();
        } catch (IOException closedByClient) {
            // an aborted call closed the connection
        } finally {
            exchange.close();
        }
    }

    private static byte[] drain(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        int read;
        while ((read = in.read(chunk)) >= 0) {
            buffer.write(chunk, 0, read);
        }
        return buffer.toByteArray();
    }
}
