package com.aresstack.askai.modelport;

import com.aresstack.askai.agent.model.port.ChatListener;
import com.aresstack.askai.agent.model.port.ChatRequest;
import com.aresstack.askai.agent.model.port.ChatResult;
import com.aresstack.askai.agent.model.port.ModelFailure;
import com.aresstack.askai.agent.model.port.ModelMessage;
import com.aresstack.askai.agent.model.port.ModelSlot;
import com.aresstack.askai.agent.model.port.OutputFormat;
import com.aresstack.askai.agent.model.port.resource.ModelEndpoint;
import com.aresstack.askai.config.AppConfigurationRepository;
import com.aresstack.askai.modelport.provider.OpenAiCompatibleModelProvider;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The productive model port with OpenRouter chosen, against a stand-in for OpenRouter: the research slots keep their
 * Ollama models translated (gemma4:12b runs as the Gemma 4 26B substitute), an own OpenRouter model per slot wins,
 * many calls run at once up to the OpenRouter capacity, the key comes from the environment variable, Off sends
 * {@code reasoning.enabled=false}, a JSON answer asks for {@code require_parameters}, a model OpenRouter lacks is
 * named before any call, and switching back to Ollama routes every slot to Ollama again.
 */
public class OpenRouterPortTest {

    private static final ModelSlot PLANNER = ModelSlot.of("planner");
    private static final String KEY = "sk-or-v1-port-test";

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private HttpServer server;
    private String baseUrl;
    private final Map<String, AtomicInteger> running = new ConcurrentHashMap<String, AtomicInteger>();
    private final Map<String, AtomicInteger> peak = new ConcurrentHashMap<String, AtomicInteger>();
    private final AtomicInteger runningAll = new AtomicInteger();
    private final List<String> bodies = new CopyOnWriteArrayList<String>();
    private final List<String> authorizations = new CopyOnWriteArrayList<String>();
    private final Map<String, String> environment = new ConcurrentHashMap<String, String>();
    private volatile CountDownLatch gate;

    private ModelPortSettingsRepository portSettings;
    private ModelProviderSettingsRepository providers;
    private AppConfigurationRepository central;
    private OllamaModelPort port;

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/models", exchange -> respond(exchange, 200,
                "{\"data\":[{\"id\":\"google/gemma-4-26b-a4b-it\"},{\"id\":\"google/gemma-4-31b-it\"},"
                        + "{\"id\":\"openai/gpt-oss-20b\"},{\"id\":\"meta-llama/llama-3.1-8b-instruct\"}]}",
                "application/json"));
        server.createContext("/api/v1/chat/completions", this::chat);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1";
        environment.put("OPENROUTER", KEY);
        portSettings = new ModelPortSettingsRepository(new File(folder.getRoot(), "model-port.properties"));
        providers = new ModelProviderSettingsRepository(new File(folder.getRoot(), "model-provider.properties"),
                new ApiKeyVault(new File(folder.getRoot(), "model-provider.key")), environment::get);
        central = new AppConfigurationRepository(folder.newFile("askai.properties"));
        port = CentralModelDirectories.productivePort(central, null, portSettings, providers);
    }

    @After
    public void tearDown() {
        CountDownLatch latch = gate;
        if (latch != null) {
            latch.countDown();
        }
        port.close();
        server.stop(0);
    }

    private void useOpenRouter(Map<String, String> ownSlotModels, int capacity) throws IOException {
        ModelProviderSettings settings = ModelProviderSettings.defaults().withProvider(ModelProviderKind.OPENROUTER);
        providers.save(settings.withOpenRouter(new OpenRouterSettings(baseUrl, "", capacity, ownSlotModels, null,
                null, null, true, 0)));
    }

    private void ollamaModel(String slot, String model) throws IOException {
        Map<String, String> slots = new HashMap<String, String>();
        slots.put(slot, model);
        portSettings.save(new ModelPortSettings(1, null, null, slots, null, null, null, "5m", 600, 5));
    }

    @Test
    public void theOllamaModelRunsAsItsShownSubstituteManyCallsAtOnce() throws Exception {
        ollamaModel(ModelPortSettings.DEFAULT_SLOT, "gemma4:12b");
        useOpenRouter(Collections.<String, String>emptyMap(), 5);
        gate = new CountDownLatch(1);
        List<Recorder> recorders = new ArrayList<Recorder>();
        for (int i = 0; i < 7; i++) {
            recorders.add(start(PLANNER, OutputFormat.text()));
        }

        assertTrue("the OpenRouter capacity runs at once", waitFor(() -> runningAll.get() == 5, 15000));
        Thread.sleep(300);
        assertEquals("the rest waits for a free place", 5, runningAll.get());
        gate.countDown();
        for (Recorder recorder : recorders) {
            ChatResult result = recorder.await().result();
            assertEquals("ok from google/gemma-4-26b-a4b-it", result.getContent());
            assertEquals(CentralModelDirectories.OPENROUTER, result.getEndpointId());
        }
        assertEquals(5, peak.get("google/gemma-4-26b-a4b-it").get());
        assertEquals("the key from the environment variable", "Bearer " + KEY, authorizations.get(0));
    }

    @Test
    public void offSendsReasoningDisabledAndJsonAsksForRequireParameters() throws Exception {
        ollamaModel(ModelPortSettings.DEFAULT_SLOT, "gemma4:e2b");
        useOpenRouter(Collections.<String, String>emptyMap(), 2);

        port.chat(ChatRequest.builder(PLANNER).message(ModelMessage.user("hi"))
                .outputFormat(OutputFormat.jsonSchema("{\"type\":\"object\"}"))
                .thinking(com.aresstack.askai.agent.model.port.ThinkingMode.OFF).build(), new Recorder());
        assertTrue(waitFor(() -> !bodies.isEmpty(), 15000));

        JsonObject sent = JsonParser.parseString(bodies.get(0)).getAsJsonObject();
        assertEquals("google/gemma-4-26b-a4b-it", sent.get("model").getAsString());
        assertFalse(sent.getAsJsonObject("reasoning").get("enabled").getAsBoolean());
        assertFalse("no reasoning_effort for OpenRouter", sent.has("reasoning_effort"));
        assertEquals("json_schema", sent.getAsJsonObject("response_format").get("type").getAsString());
        assertTrue(sent.getAsJsonObject("provider").get("require_parameters").getAsBoolean());
    }

    @Test
    public void anOwnOpenRouterModelPerSlotWins() throws Exception {
        ollamaModel(ModelPortSettings.DEFAULT_SLOT, "gemma4:12b");
        useOpenRouter(Collections.singletonMap("planner", "google/gemma-4-31b-it"), 2);

        assertEquals("ok from google/gemma-4-31b-it", start(PLANNER, OutputFormat.text()).await().result()
                .getContent());
    }

    @Test
    public void aModelOpenRouterLacksIsNamedBeforeAnyCall() throws Exception {
        ollamaModel(ModelPortSettings.DEFAULT_SLOT, "qwen3:8b");
        useOpenRouter(Collections.<String, String>emptyMap(), 2);

        ModelFailure failure = start(PLANNER, OutputFormat.text()).await().failure();

        assertTrue(failure.getDetail(), failure.getDetail().contains("OpenRouter has no model for qwen3:8b"));
        assertTrue("nothing reached OpenRouter", bodies.isEmpty());
    }

    @Test
    public void withoutAKeyOpenRouterSaysWhereToSetIt() throws Exception {
        environment.clear();
        ollamaModel(ModelPortSettings.DEFAULT_SLOT, "gemma4:12b");
        useOpenRouter(Collections.<String, String>emptyMap(), 2);

        ModelFailure failure = start(PLANNER, OutputFormat.text()).await().failure();

        assertTrue(failure.getDetail(), failure.getDetail().contains("OPENROUTER"));
    }

    @Test
    public void theEndpointReplacesOllamaOnlyWhileOpenRouterIsChosen() throws Exception {
        OpenAiCompatibleModelProvider openRouter = CentralModelDirectories.openRouterProvider(providers, null);
        OllamaModelPort.EndpointDirectory endpoints = CentralModelDirectories.endpoints(central, null, providers,
                CentralModelDirectories.apiProvider(providers, null), openRouter);
        OllamaModelPort.SlotDirectory slots = CentralModelDirectories.slots(central, portSettings, providers);
        ollamaModel(ModelPortSettings.DEFAULT_SLOT, "gemma4:12b");
        assertEquals(Collections.singletonList(CentralModelDirectories.OLLAMA), endpoints.endpointIds());

        useOpenRouter(Collections.<String, String>emptyMap(), 2);
        assertEquals(Collections.singletonList(CentralModelDirectories.OPENROUTER), endpoints.endpointIds());
        assertEquals(ModelEndpoint.Kind.REMOTE, endpoints.kind(CentralModelDirectories.OPENROUTER));
        assertEquals("OpenRouter", endpoints.label(CentralModelDirectories.OPENROUTER));
        assertEquals(openRouter, endpoints.provider(CentralModelDirectories.OPENROUTER));
        assertEquals(baseUrl, endpoints.baseUrl(CentralModelDirectories.OPENROUTER));
        assertEquals("google/gemma-4-26b-a4b-it", slots.modelFor(PLANNER));
        assertEquals(CentralModelDirectories.OPENROUTER, slots.endpointFor("google/gemma-4-26b-a4b-it"));
        assertEquals(CentralModelDirectories.LOCAL_RUNTIME, slots.endpointFor("local/acme/model"));
        assertFalse("embeddings, reranker and chat window stay local", providers.load().usesApi());

        ollamaModel(ModelPortSettings.DEFAULT_SLOT, "local/acme/model");
        assertEquals("a local runtime model stays local", "local/acme/model", slots.modelFor(PLANNER));

        providers.save(providers.load().withProvider(ModelProviderKind.OLLAMA));
        assertEquals(Collections.singletonList(CentralModelDirectories.OLLAMA), endpoints.endpointIds());
        ollamaModel(ModelPortSettings.DEFAULT_SLOT, "gemma4:12b");
        assertEquals("gemma4:12b", slots.modelFor(PLANNER));
        assertEquals(CentralModelDirectories.OLLAMA, slots.endpointFor("gemma4:12b"));
    }

    // ------------------------------------------------------------------ stand-in

    private void chat(HttpExchange exchange) throws IOException {
        try {
            String body = new String(drain(exchange.getRequestBody()), StandardCharsets.UTF_8);
            bodies.add(body);
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            if (exchange.getRequestHeaders().getFirst("Authorization") == null) {
                respond(exchange, 401, "{\"error\":{\"message\":\"No auth credentials found\"}}",
                        "application/json");
                return;
            }
            String model = JsonParser.parseString(body).getAsJsonObject().get("model").getAsString();
            runningAll.incrementAndGet();
            AtomicInteger perModel = running.computeIfAbsent(model, name -> new AtomicInteger());
            int now = perModel.incrementAndGet();
            peak.computeIfAbsent(model, name -> new AtomicInteger()).accumulateAndGet(now, Math::max);
            try {
                CountDownLatch latch = gate;
                if (latch != null) {
                    latch.await(30, TimeUnit.SECONDS);
                }
                respond(exchange, 200, ": OPENROUTER PROCESSING\n\ndata: {\"choices\":[{\"delta\":{\"content\":"
                        + "\"ok from " + model + "\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n",
                        "text/event-stream");
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                perModel.decrementAndGet();
                runningAll.decrementAndGet();
            }
        } finally {
            exchange.close();
        }
    }

    private static void respond(HttpExchange exchange, int status, String body, String contentType)
            throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        try {
            exchange.sendResponseHeaders(status, bytes.length);
            OutputStream out = exchange.getResponseBody();
            out.write(bytes);
            out.close();
        } catch (IOException closedByClient) {
            // a cancelled call closed the connection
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

    private Recorder start(ModelSlot slot, OutputFormat format) {
        Recorder recorder = new Recorder();
        port.chat(ChatRequest.builder(slot).message(ModelMessage.user("hi")).outputFormat(format).build(), recorder);
        return recorder;
    }

    private static boolean waitFor(BooleanSupplier condition, long timeoutMillis) throws InterruptedException {
        long end = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < end) {
            if (condition.getAsBoolean()) {
                return true;
            }
            Thread.sleep(20);
        }
        return condition.getAsBoolean();
    }

    private static final class Recorder implements ChatListener {
        private final AtomicReference<ChatResult> result = new AtomicReference<ChatResult>();
        private final AtomicReference<ModelFailure> failure = new AtomicReference<ModelFailure>();
        private final CountDownLatch done = new CountDownLatch(1);

        public void onThinkingDelta(String delta) {
        }

        public void onContentDelta(String delta) {
        }

        public void onCompleted(ChatResult completed) {
            result.set(completed);
            done.countDown();
        }

        public void onFailed(ModelFailure failed) {
            failure.set(failed);
            done.countDown();
        }

        Recorder await() throws InterruptedException {
            assertTrue("terminal callback arrived", done.await(30, TimeUnit.SECONDS));
            return this;
        }

        ChatResult result() {
            assertNull("unexpected failure: " + (failure.get() == null ? "" : failure.get().getDetail()),
                    failure.get());
            return result.get();
        }

        ModelFailure failure() {
            assertTrue("a failure arrived", failure.get() != null);
            return failure.get();
        }
    }
}
