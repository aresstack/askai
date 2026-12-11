package com.aresstack.askai.research.stockchat;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The stock tests' OpenRouter transport against a local stand-in: the Ollama body becomes an OpenAI chat completion
 * (model translated, think as reasoning, format as response_format with require_parameters, num_ctx dropped), the
 * answer comes back in Ollama's shape, a rate limit is retried, the key is read from the environment and never shows
 * in a message, and a substitute is named in the chat's model name.
 */
public class OpenRouterStockWireTest {

    private static final String KEY = "sk-or-v1-stockwire-test";

    private HttpServer server;
    private final List<String> bodies = new CopyOnWriteArrayList<String>();
    private final List<String> authorizations = new CopyOnWriteArrayList<String>();
    private final AtomicInteger rateLimitsLeft = new AtomicInteger();
    private volatile String answer = "";
    private volatile int answerStatus = 200;
    private final Map<String, String> properties = new HashMap<String, String>();
    private final Map<String, String> environment = new HashMap<String, String>();

    @Before
    public void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/chat/completions", exchange -> {
            bodies.add(read(exchange.getRequestBody()));
            authorizations.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
            byte[] out;
            int status;
            if (rateLimitsLeft.getAndDecrement() > 0) {
                exchange.getResponseHeaders().set("Retry-After", "0");
                out = "{\"error\":{\"message\":\"rate limited\"}}".getBytes(StandardCharsets.UTF_8);
                status = 429;
            } else {
                out = answer.getBytes(StandardCharsets.UTF_8);
                status = answerStatus;
            }
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, out.length);
            OutputStream stream = exchange.getResponseBody();
            stream.write(out);
            stream.close();
            exchange.close();
        });
        server.start();
        properties.put("askai.stock.openrouter.url", "http://127.0.0.1:" + server.getAddress().getPort() + "/api/v1");
        environment.put("OPENROUTER", KEY);
        answer = "{\"model\":\"google/gemma-4-26b-a4b-it\",\"provider\":\"Parasail\",\"choices\":[{\"finish_reason\":"
                + "\"stop\",\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"ok\\\":true}\",\"reasoning\":"
                + "\"hm\"}}],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5}}";
    }

    @After
    public void tearDown() {
        server.stop(0);
    }

    private OpenRouterStockWire.Answer post(JsonObject body) {
        return OpenRouterStockWire.post(body, 10_000, properties::get, environment::get,
                url -> (HttpURLConnection) URI.create(url).toURL().openConnection());
    }

    private static JsonObject ollamaBody(String model, Boolean think, String schema) {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("stream", false);
        if (think != null) {
            body.addProperty("think", think);
        }
        body.addProperty("truncate", false);
        JsonArray messages = new JsonArray();
        JsonObject system = new JsonObject();
        system.addProperty("role", "system");
        system.addProperty("content", "Du bist genau.");
        messages.add(system);
        JsonObject user = new JsonObject();
        user.addProperty("role", "user");
        user.addProperty("content", "Prüfe den Satz.");
        messages.add(user);
        body.add("messages", messages);
        if (schema != null) {
            body.add("format", JsonParser.parseString(schema));
        }
        JsonObject options = new JsonObject();
        options.addProperty("temperature", 0.1);
        options.addProperty("num_predict", 512);
        options.addProperty("num_ctx", 16384);
        body.add("options", options);
        return body;
    }

    @Test
    public void anOllamaBodyBecomesAnOpenRouterCallAndTheAnswerOllamasShape() {
        OpenRouterStockWire.Answer result = post(ollamaBody("gemma4:12b", Boolean.FALSE,
                "{\"type\":\"object\",\"properties\":{\"ok\":{\"type\":\"boolean\"}}}"));

        assertEquals(200, result.status);
        JsonObject sent = JsonParser.parseString(bodies.get(0)).getAsJsonObject();
        assertEquals("google/gemma-4-26b-a4b-it", sent.get("model").getAsString());
        assertFalse(sent.get("stream").getAsBoolean());
        assertEquals(512, sent.get("max_tokens").getAsInt());
        assertEquals(0.1, sent.get("temperature").getAsDouble(), 1e-9);
        assertFalse(sent.getAsJsonObject("reasoning").get("enabled").getAsBoolean());
        assertEquals("json_schema", sent.getAsJsonObject("response_format").get("type").getAsString());
        assertEquals("object", sent.getAsJsonObject("response_format").getAsJsonObject("json_schema")
                .getAsJsonObject("schema").get("type").getAsString());
        assertTrue(sent.getAsJsonObject("provider").get("require_parameters").getAsBoolean());
        assertFalse(sent.has("options"));
        assertFalse(sent.has("num_ctx"));
        assertFalse(sent.has("truncate"));
        assertEquals("system", sent.getAsJsonArray("messages").get(0).getAsJsonObject().get("role").getAsString());
        assertEquals("Prüfe den Satz.", sent.getAsJsonArray("messages").get(1).getAsJsonObject().get("content")
                .getAsString());
        assertEquals("Bearer " + KEY, authorizations.get(0));

        JsonObject ollama = JsonParser.parseString(result.text).getAsJsonObject();
        assertEquals("{\"ok\":true}", ollama.getAsJsonObject("message").get("content").getAsString());
        assertEquals("hm", ollama.getAsJsonObject("message").get("thinking").getAsString());
        assertEquals("stop", ollama.get("done_reason").getAsString());
        assertEquals(12, ollama.get("prompt_eval_count").getAsInt());
        assertEquals(5, ollama.get("eval_count").getAsInt());
        assertEquals("google/gemma-4-26b-a4b-it", ollama.get("model").getAsString());
        assertEquals("Parasail", ollama.get("openrouter_provider").getAsString());
    }

    @Test
    public void aCutOffAnswerIsLengthAsOnOllama() {
        answer = "{\"choices\":[{\"finish_reason\":\"length\",\"message\":{\"content\":\"halb\"}}]}";
        JsonObject ollama = JsonParser.parseString(post(ollamaBody("llama3.1:8b", null, null)).text)
                .getAsJsonObject();
        assertEquals("length", ollama.get("done_reason").getAsString());
        JsonObject sent = JsonParser.parseString(bodies.get(0)).getAsJsonObject();
        assertEquals("meta-llama/llama-3.1-8b-instruct", sent.get("model").getAsString());
        assertFalse(sent.has("reasoning"));
        assertFalse(sent.has("response_format"));
        assertFalse(sent.has("provider"));
    }

    @Test
    public void plainJsonIsJsonObjectAndGptOssCannotTurnReasoningOff() {
        JsonObject body = ollamaBody("gpt-oss:20b", Boolean.FALSE, null);
        body.addProperty("format", "json");
        post(body);
        JsonObject sent = JsonParser.parseString(bodies.get(0)).getAsJsonObject();
        assertEquals("openai/gpt-oss-20b", sent.get("model").getAsString());
        assertEquals("json_object", sent.getAsJsonObject("response_format").get("type").getAsString());
        assertEquals("low", sent.getAsJsonObject("reasoning").get("effort").getAsString());
    }

    @Test
    public void aRateLimitIsRetried() {
        rateLimitsLeft.set(2);
        OpenRouterStockWire.Answer result = post(ollamaBody("gemma4:e2b", Boolean.FALSE, null));
        assertEquals(200, result.status);
        assertEquals(3, bodies.size());
    }

    @Test
    public void aRefusalComesBackAsAnOllamaStyleErrorWithoutTheKey() {
        answerStatus = 400;
        answer = "{\"error\":{\"message\":\"bad key " + KEY + " and sk-or-v1-****abcd\"}}";
        OpenRouterStockWire.Answer result = post(ollamaBody("gemma4:12b", null, null));
        assertEquals(400, result.status);
        assertFalse(result.text, result.text.contains(KEY));
        assertFalse(result.text, result.text.contains("****abcd"));
        assertTrue(result.text, result.text.contains("***"));
    }

    @Test
    public void withoutAKeyNothingIsSent() {
        environment.clear();
        OpenRouterStockWire.Answer result = post(ollamaBody("gemma4:12b", null, null));
        assertEquals(401, result.status);
        assertTrue(result.text.contains("OPENROUTER"));
        assertTrue(bodies.isEmpty());
    }

    @Test
    public void theAlternativeVariableNameIsRead() {
        environment.clear();
        environment.put("OPENROUTER_API_KEY", KEY);
        assertEquals(200, post(ollamaBody("gemma4:12b", null, null)).status);
        assertEquals("Bearer " + KEY, authorizations.get(0));
    }

    @Test
    public void oneModelForTheRunAndOwnSubstitutesWin() {
        properties.put("askai.stock.openrouter.ersatz.gemma4:12b", "google/gemma-4-31b-it");
        assertEquals("google/gemma-4-31b-it", OpenRouterStockWire.translate("gemma4:12b", properties::get)[0]);
        assertEquals("google/gemma-4-26b-a4b-it", OpenRouterStockWire.translate("gemma4:e2b", properties::get)[0]);
        properties.put("askai.stock.openrouter.modell", "openai/gpt-oss-120b");
        assertEquals("openai/gpt-oss-120b", OpenRouterStockWire.translate("gemma4:e2b", properties::get)[0]);
        assertEquals("forced", OpenRouterStockWire.translate("gemma4:e2b", properties::get)[1]);
    }

    @Test
    public void translationsOfTheLocalTestModels() {
        assertEquals("substitute", OpenRouterStockWire.translate("gemma4:12b", properties::get)[1]);
        assertEquals("same", OpenRouterStockWire.translate("gpt-oss:20b", properties::get)[1]);
        assertEquals("given", OpenRouterStockWire.translate("google/gemma-4-31b-it", properties::get)[1]);
        assertEquals("mistralai/mistral-small-3.2-24b-instruct",
                OpenRouterStockWire.translate("mistral-small3.2:24b", properties::get)[0]);
        try {
            OpenRouterStockWire.translate("qwen3:8b", properties::get);
            fail("qwen3:8b has no OpenRouter model");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("askai.stock.openrouter.ersatz.qwen3:8b"));
        }
    }

    @Test
    public void anUnknownModelIsRefusedBeforeAnyCall() {
        OpenRouterStockWire.Answer result = post(ollamaBody("qwen3:8b", null, null));
        assertEquals(400, result.status);
        assertTrue(bodies.isEmpty());
    }

    @Test
    public void anErrorInsideA200IsAFailureAndRetried() {
        properties.put("askai.stock.openrouter.wiederholungen", "1");
        answer = "{\"error\":{\"code\":502,\"message\":\"provider returned error\"}}";
        OpenRouterStockWire.Answer result = post(ollamaBody("gemma4:12b", null, null));
        assertEquals(502, result.status);
        assertTrue(result.text.contains("provider returned error"));
        assertEquals("a 502 inside a 200 is tried once more", 2, bodies.size());
    }

    @Test
    public void anErrorOfTheFirstChoiceIsNoAnswer() {
        properties.put("askai.stock.openrouter.wiederholungen", "0");
        answer = "{\"choices\":[{\"finish_reason\":\"error\",\"error\":{\"code\":400,\"message\":"
                + "\"upstream broke\"},\"message\":{\"content\":\"hal\"}}]}";
        OpenRouterStockWire.Answer result = post(ollamaBody("gemma4:12b", null, null));
        assertEquals(502, result.status);
        assertTrue(result.text, result.text.contains("upstream broke"));
        assertEquals("a moderate refusal is no rate limit", 1, bodies.size());
    }

    @Test
    public void theShownNameOfAModelWithoutEquivalentDoesNotThrow() {
        String before = System.getProperty("askai.stock.anbieter");
        try {
            System.setProperty("askai.stock.anbieter", "openrouter");
            assertEquals("qwen3:8b [kein OpenRouter-Modell]", OpenRouterStockWire.shownName("qwen3:8b"));
        } finally {
            if (before == null) {
                System.clearProperty("askai.stock.anbieter");
            } else {
                System.setProperty("askai.stock.anbieter", before);
            }
        }
    }

    @Test
    public void theShownNameIsTheLocalNameOnOllama() {
        String before = System.getProperty("askai.stock.anbieter");
        try {
            System.clearProperty("askai.stock.anbieter");
            assertEquals("gemma4:12b", OpenRouterStockWire.shownName("gemma4:12b"));
            System.setProperty("askai.stock.anbieter", "openrouter");
            assertEquals("google/gemma-4-26b-a4b-it [statt gemma4:12b]",
                    OpenRouterStockWire.shownName("gemma4:12b"));
            assertEquals("openai/gpt-oss-20b", OpenRouterStockWire.shownName("gpt-oss:20b"));
        } finally {
            if (before == null) {
                System.clearProperty("askai.stock.anbieter");
            } else {
                System.setProperty("askai.stock.anbieter", before);
            }
        }
    }

    private static String read(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] chunk = new byte[4096];
        int n;
        while ((n = in.read(chunk)) > 0) {
            buffer.write(chunk, 0, n);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }
}
