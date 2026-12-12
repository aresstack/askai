package com.aresstack.askai.research.planwriter;

import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.ModelCallMetrics;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Test tooling (outside CI, not product code): a chat model behind an OpenAI-compatible {@code /chat/completions}
 * (OpenRouter and the like), for stock tests that try an approach on a larger model with several calls at once
 * before it runs on the local one. Same contract as {@link OllamaStockChat}: {@link #complete} writes prose and keeps
 * a cut-off answer as a result flagged by its metrics; {@link #completeJson} asks for the schema as
 * {@code response_format} and a cut-off JSON answer fails. An endpoint that refuses {@code response_format} is asked
 * once more without it, and from then on without; a JSON answer wrapped in a code fence is unwrapped. A rate limit
 * or a server error is tried again a few times with a growing pause. The key is read by the caller from the
 * environment and never logged.
 */
public final class OpenAiStockChat implements MainModelChat {

    private static final int TRIES = 4;

    private final String url;
    private final String key;
    private final String model;
    private final int timeoutMillis;
    private volatile boolean schemaFormat = true;
    public final AtomicInteger calls = new AtomicInteger();
    public final AtomicInteger failures = new AtomicInteger();
    public final AtomicLong promptTokens = new AtomicLong();
    public final AtomicLong evalTokens = new AtomicLong();

    /**
     * @param url the base address up to the version, for example {@code https://openrouter.ai/api/v1}
     * @param key the bearer key; must not be empty
     */
    public OpenAiStockChat(String url, String key, String model, int timeoutMillis) {
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("the API needs a key");
        }
        this.url = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        this.key = key.trim();
        this.model = model;
        this.timeoutMillis = timeoutMillis;
    }

    @Override
    public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
        return call(messages, temperature, maxOutputTokens, null, false);
    }

    @Override
    public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                            String schemaJson) {
        return call(messages, temperature, maxOutputTokens, schemaJson, true);
    }

    @Override
    public String modelName() {
        return model;
    }

    /** The body as sent; package-private for the sample test. */
    JsonObject body(List<ChatMessage> messages, double temperature, int maxOutputTokens, String schemaJson,
                    boolean json, boolean withFormat) {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        body.addProperty("stream", false);
        body.addProperty("temperature", temperature);
        body.addProperty("max_tokens", maxOutputTokens);
        JsonArray wire = new JsonArray();
        for (ChatMessage message : messages) {
            JsonObject entry = new JsonObject();
            entry.addProperty("role", message.getRole().name().toLowerCase(Locale.ROOT));
            entry.addProperty("content", message.getContent());
            wire.add(entry);
        }
        body.add("messages", wire);
        if (json && withFormat) {
            JsonObject format = new JsonObject();
            if (schemaJson == null) {
                format.addProperty("type", "json_object");
            } else {
                JsonObject schema = new JsonObject();
                schema.addProperty("name", "antwort");
                schema.addProperty("strict", true);
                schema.add("schema", JsonParser.parseString(schemaJson));
                format.addProperty("type", "json_schema");
                format.add("json_schema", schema);
            }
            body.add("response_format", format);
        }
        return body;
    }

    private MainModelChatResult call(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                     String schemaJson, boolean json) {
        calls.incrementAndGet();
        String problem = "";
        for (int attempt = 1; attempt <= TRIES; attempt++) {
            boolean withFormat = schemaFormat;
            try {
                HttpURLConnection connection = (HttpURLConnection) URI.create(url + "/chat/completions").toURL()
                        .openConnection();
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setConnectTimeout(timeoutMillis);
                connection.setReadTimeout(timeoutMillis);
                connection.setRequestProperty("Content-Type", "application/json");
                connection.setRequestProperty("Authorization", "Bearer " + key);
                try (OutputStream stream = connection.getOutputStream()) {
                    stream.write(body(messages, temperature, maxOutputTokens, schemaJson, json, withFormat)
                            .toString().getBytes(StandardCharsets.UTF_8));
                }
                int status = connection.getResponseCode();
                String text = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
                if (status == 200) {
                    JsonObject answer = JsonParser.parseString(text).getAsJsonObject();
                    if (answer.has("error") && !answer.has("choices")) {
                        problem = "error in the answer: " + cut(answer.get("error").toString());
                    } else {
                        return answer(answer, maxOutputTokens, json);
                    }
                } else if (json && withFormat && (status == 400 || status == 404 || status == 422)) {
                    // the endpoint or its provider does not take response_format: from now on without it
                    schemaFormat = false;
                    problem = "HTTP " + status + " with response_format: " + cut(text);
                    continue;
                } else {
                    problem = "HTTP " + status + ": " + cut(text);
                    if (status != 429 && status < 500) {
                        break;
                    }
                }
            } catch (Exception failed) {
                problem = failed.getClass().getSimpleName() + ": " + failed.getMessage();
            }
            try {
                Thread.sleep(2000L * attempt * attempt);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        failures.incrementAndGet();
        return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, problem);
    }

    /** The answer as the stock tests read it; package-private for the sample test. */
    MainModelChatResult answer(JsonObject answer, int maxOutputTokens, boolean json) {
        JsonObject usage = answer.has("usage") && answer.get("usage").isJsonObject()
                ? answer.getAsJsonObject("usage") : new JsonObject();
        int prompt = number(usage, "prompt_tokens");
        int eval = number(usage, "completion_tokens");
        promptTokens.addAndGet(prompt);
        evalTokens.addAndGet(eval);
        JsonObject choice = answer.has("choices") && answer.get("choices").isJsonArray()
                && answer.getAsJsonArray("choices").size() > 0
                && answer.getAsJsonArray("choices").get(0).isJsonObject()
                ? answer.getAsJsonArray("choices").get(0).getAsJsonObject() : new JsonObject();
        JsonObject message = choice.has("message") && choice.get("message").isJsonObject()
                ? choice.getAsJsonObject("message") : null;
        String done = string(choice, "finish_reason");
        ModelCallMetrics metrics = ModelCallMetrics.builder()
                .modelLabel(model)
                .usage(prompt, eval)
                .doneReason(done)
                .answerBudget(maxOutputTokens)
                .build();
        if ("length".equals(done) && json) {
            failures.incrementAndGet();
            return MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE,
                    "the answer was cut off at its budget of " + maxOutputTokens + " tokens", metrics);
        }
        String content = message == null ? "" : string(message, "content");
        if (json) {
            content = unfenced(content);
        }
        if (content.trim().isEmpty()) {
            failures.incrementAndGet();
            return MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE, "empty answer", metrics);
        }
        return MainModelChatResult.ok(content, metrics);
    }

    /** A JSON answer without the code fence or the words some models put around it. */
    static String unfenced(String content) {
        String text = content == null ? "" : content.trim();
        if (text.startsWith("```")) {
            int firstLine = text.indexOf('\n');
            int end = text.lastIndexOf("```");
            if (firstLine > 0 && end > firstLine) {
                text = text.substring(firstLine + 1, end).trim();
            }
        }
        if (!text.startsWith("{") && !text.startsWith("[")) {
            int from = text.indexOf('{');
            int to = text.lastIndexOf('}');
            if (from >= 0 && to > from) {
                text = text.substring(from, to + 1);
            }
        }
        return text;
    }

    private static String cut(String text) {
        String clean = text == null ? "" : text.replaceAll("\\s+", " ").trim();
        return clean.length() <= 300 ? clean : clean.substring(0, 300) + " …";
    }

    private static String string(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
    }

    private static int number(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? 0 : (int) Math.min(Integer.MAX_VALUE, value.getAsLong());
    }

    private static String read(InputStream in) throws java.io.IOException {
        if (in == null) {
            return "";
        }
        try (InputStream stream = in) {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int n;
            while ((n = stream.read(chunk)) > 0) {
                buffer.write(chunk, 0, n);
            }
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
