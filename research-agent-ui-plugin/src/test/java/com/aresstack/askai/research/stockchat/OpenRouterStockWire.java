package com.aresstack.askai.research.stockchat;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Test tooling (outside CI, not product code): OpenRouter as the transport of the component stock tests, so their
 * {@code parallel} (or {@code kapazitaet}) setting really runs many calls at once instead of one model at a time on
 * the PC's GPU. Every stock chat ({@code OllamaStockChat} copies, {@code OllamaJudgeChat}) keeps building its Ollama
 * body; while {@code -Daskai.stock.anbieter=openrouter} is set, it hands that body here instead of posting it to
 * Ollama's {@code /api/chat}. This class sends it as an OpenAI chat completion to OpenRouter and gives back the
 * answer in Ollama's shape ({@code message.content}, {@code message.thinking}, {@code done_reason},
 * {@code prompt_eval_count}, {@code eval_count}, {@code total_duration}), so each chat reads and counts it unchanged.
 *
 * <p>Settings ({@code -D}, all optional):</p>
 * <ul>
 *   <li>{@code askai.stock.anbieter}: {@code ollama} (default) or {@code openrouter};</li>
 *   <li>{@code askai.stock.openrouter.modell}: one OpenRouter model for EVERY call of the run (a bigger model for
 *       fast exploration, e.g. {@code google/gemma-4-31b-it});</li>
 *   <li>{@code askai.stock.openrouter.ersatz.<local name>}: an own OpenRouter model for one local name, e.g.
 *       {@code -Daskai.stock.openrouter.ersatz.gemma4:12b=google/gemma-4-31b-it};</li>
 *   <li>{@code askai.stock.openrouter.quantisierung}: only services with these quantizations ({@code int4,fp8});</li>
 *   <li>{@code askai.stock.openrouter.dienste}: preferred OpenRouter services in this order;</li>
 *   <li>{@code askai.stock.openrouter.wiederholungen}: retries on 429/402/5xx (default 4);</li>
 *   <li>{@code askai.stock.openrouter.url}: the base URL (default {@value #BASE_URL}).</li>
 * </ul>
 *
 * <p>Models: a local name is translated like the app does ({@code OpenRouterModels} in askai-app, read from
 * OpenRouter's live list on 2026-12-09): the same model where OpenRouter has it ({@code llama3.1:8b},
 * {@code gpt-oss:20b}, Mistral Small 3.2), and a substitute where it has not: {@code gemma4:12b}, {@code gemma4:e2b}
 * and {@code gemma4:e4b} run as {@code google/gemma-4-26b-a4b-it} (Angelo, 2026-12-09: take what OpenRouter has,
 * never silently; a bigger model is fine). Every translation is logged once; {@link #shownName} puts a substitute
 * into the chat's model name, so results name the model that answered. Even a "same" model runs other weights
 * (bf16/fp8/fp4 instead of Ollama's Q4 files).</p>
 *
 * <p>Wire: {@code think} becomes OpenRouter's {@code reasoning} ({@code false} -> {@code enabled: false}),
 * {@code format} becomes {@code response_format} ({@code json_object}, or {@code json_schema} with the schema) plus
 * {@code provider.require_parameters}, {@code num_predict} becomes {@code max_tokens}; {@code num_ctx} and
 * {@code truncate} are Ollama's own and dropped. Key: the environment variable {@value #KEY_VARIABLE} (else
 * {@code OPENROUTER_API_KEY}); never a {@code -D} property, never logged, a service echo of it is masked.</p>
 */
public final class OpenRouterStockWire {

    public static final String BASE_URL = "https://openrouter.ai/api/v1";
    public static final String KEY_VARIABLE = "OPENROUTER";
    private static final String P = "askai.stock.openrouter.";
    private static final long MAX_WAIT_MILLIS = 30_000L;

    /** The same table as the app's {@code OpenRouterModels} (2026-12-09). */
    static final Map<String, String> SAME;
    static final Map<String, String> SUBSTITUTES;

    static {
        Map<String, String> same = new LinkedHashMap<String, String>();
        same.put("llama3.1:8b", "meta-llama/llama-3.1-8b-instruct");
        same.put("llama3.1", "meta-llama/llama-3.1-8b-instruct");
        same.put("gpt-oss:20b", "openai/gpt-oss-20b");
        same.put("gpt-oss", "openai/gpt-oss-20b");
        same.put("gpt-oss:120b", "openai/gpt-oss-120b");
        same.put("mistral-small3.2", "mistralai/mistral-small-3.2-24b-instruct");
        same.put("mistral-small3.2:24b", "mistralai/mistral-small-3.2-24b-instruct");
        same.put("gemma4:26b", "google/gemma-4-26b-a4b-it");
        same.put("gemma4:31b", "google/gemma-4-31b-it");
        same.put("gemma3:4b", "google/gemma-3-4b-it");
        same.put("gemma3:12b", "google/gemma-3-12b-it");
        same.put("gemma3:27b", "google/gemma-3-27b-it");
        SAME = Collections.unmodifiableMap(same);
        Map<String, String> substitutes = new LinkedHashMap<String, String>();
        substitutes.put("gemma4:12b", "google/gemma-4-26b-a4b-it");
        substitutes.put("gemma4:e2b", "google/gemma-4-26b-a4b-it");
        substitutes.put("gemma4:e4b", "google/gemma-4-26b-a4b-it");
        SUBSTITUTES = Collections.unmodifiableMap(substitutes);
    }

    private static final Set<String> LOGGED = ConcurrentHashMap.newKeySet();

    /** Ollama's answer in its own shape, or an error: the HTTP status and the body as the chats read it. */
    public static final class Answer {
        public final int status;
        public final String text;

        Answer(int status, String text) {
            this.status = status;
            this.text = text;
        }
    }

    /** Opens a connection; a seam for tests. */
    interface Opener {
        HttpURLConnection open(String url) throws IOException;
    }

    private OpenRouterStockWire() {
    }

    /** True when the stock tests run on OpenRouter ({@code -Daskai.stock.anbieter=openrouter}). */
    public static boolean active() {
        return "openrouter".equalsIgnoreCase(System.getProperty("askai.stock.anbieter", "ollama").trim());
    }

    /** The OpenRouter model for a local name with the run's settings (see the class comment); never empty. */
    public static String modelFor(String localName) {
        return translate(localName, System::getProperty)[0];
    }

    /**
     * The model name a stock chat reports: the local name on Ollama; on OpenRouter the OpenRouter id, with
     * {@code [statt <local name>]} when it is another model, so every result names the model that answered.
     */
    public static String shownName(String localName) {
        if (!active()) {
            return localName;
        }
        String[] translated;
        try {
            translated = translate(localName, System::getProperty);
        } catch (IllegalStateException none) {
            return localName + " [kein OpenRouter-Modell]"; // the call itself is refused with the reason
        }
        return "same".equals(translated[1]) || "given".equals(translated[1]) ? translated[0]
                : translated[0] + " [statt " + localName + "]";
    }

    /**
     * {id, kind} for a local name: kind is {@code forced} (one model for the run), {@code own} (an own
     * substitute), {@code given} (already an OpenRouter id), {@code same} or {@code substitute}.
     *
     * @throws IllegalStateException when OpenRouter has no model for the name and none is set
     */
    static String[] translate(String localName, Function<String, String> properties) {
        String name = localName == null ? "" : localName.trim();
        String forced = trimmed(properties.apply(P + "modell"));
        if (!forced.isEmpty()) {
            return new String[]{forced, "forced"};
        }
        String own = trimmed(properties.apply(P + "ersatz." + name));
        if (!own.isEmpty()) {
            return new String[]{own, "own"};
        }
        if (name.indexOf('/') >= 0) {
            return new String[]{name, "given"};
        }
        String key = name.toLowerCase(Locale.ROOT);
        if (key.endsWith(":latest")) {
            key = key.substring(0, key.length() - ":latest".length());
        }
        if (SAME.containsKey(key)) {
            return new String[]{SAME.get(key), "same"};
        }
        if (SUBSTITUTES.containsKey(key)) {
            return new String[]{SUBSTITUTES.get(key), "substitute"};
        }
        throw new IllegalStateException("OpenRouter has no model for " + name + "; set -D" + P + "ersatz." + name
                + "=<OpenRouter id> or -D" + P + "modell=<OpenRouter id>");
    }

    /**
     * Sends one Ollama {@code /api/chat} body ({@code stream} false) to OpenRouter and returns the answer in Ollama's
     * shape. Never throws for a refused call: the status and a message come back as the chats expect from Ollama.
     */
    public static Answer post(JsonObject ollamaBody, int timeoutMillis) {
        return post(ollamaBody, timeoutMillis, System::getProperty, OpenRouterStockWire::environment,
                url -> (HttpURLConnection) URI.create(url).toURL().openConnection());
    }

    static Answer post(JsonObject ollamaBody, int timeoutMillis, Function<String, String> properties,
                       Function<String, String> environment, Opener opener) {
        String localName = string(ollamaBody, "model");
        String[] model;
        try {
            model = translate(localName, properties);
        } catch (IllegalStateException none) {
            return new Answer(400, none.getMessage());
        }
        if (LOGGED.add(localName + "\n" + model[0])) {
            System.err.println("[stock-openrouter] " + localName + " -> " + model[0] + " ("
                    + describe(model[1], localName) + ")");
        }
        String key = key(environment);
        if (key == null) {
            return new Answer(401, "no OpenRouter key: set the environment variable " + KEY_VARIABLE);
        }
        String body = openAiBody(ollamaBody, model[0], properties).toString();
        String url = trimmed(properties.apply(P + "url"));
        url = (url.isEmpty() ? BASE_URL : url).replaceAll("/+$", "") + "/chat/completions";
        int retries = intOr(properties.apply(P + "wiederholungen"), 4);
        for (int attempt = 0; ; attempt++) {
            HttpURLConnection connection = null;
            boolean sent = false;
            long began = System.nanoTime(); // this attempt only: retries and waits are no model time
            try {
                connection = opener.open(url);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setConnectTimeout(Math.min(timeoutMillis, 30_000));
                connection.setReadTimeout(timeoutMillis);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestProperty("Authorization", "Bearer " + key);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body.getBytes(StandardCharsets.UTF_8));
                }
                sent = true;
                int status = connection.getResponseCode();
                String text = read(status >= 400 ? connection.getErrorStream() : connection.getInputStream());
                boolean retryable = retryableStatus(status)
                        || (status == 402 && connection.getHeaderField("Retry-After") != null);
                if (status == 200) {
                    JsonObject answer;
                    try {
                        answer = JsonParser.parseString(text).getAsJsonObject();
                    } catch (JsonParseException | IllegalStateException unreadable) {
                        return new Answer(502, "OpenRouter sent no JSON: " + shorten(mask(text, key)));
                    }
                    String problem = upstreamError(answer);
                    if (problem == null) {
                        long nanos = System.nanoTime() - began;
                        return new Answer(200, ollamaAnswer(answer, model[0], nanos).toString());
                    }
                    // an error inside a 200: the service behind OpenRouter failed (or rate-limited) mid-answer
                    retryable = retryableStatus(errorCode(answer)) || problem.toLowerCase(Locale.ROOT)
                            .matches("(?s).*\\brate.?limit.*");
                    if (!retryable || attempt >= retries) {
                        return new Answer(502, "OpenRouter: " + shorten(mask(problem, key)));
                    }
                } else if (!retryable || attempt >= retries) {
                    return new Answer(status, "OpenRouter HTTP " + status + ": " + shorten(mask(text, key)));
                }
                pause(waitMillis(connection.getHeaderField("Retry-After"), attempt));
            } catch (IOException failed) {
                // once the request is out, a broken or timed-out answer is not sent again: the service may still
                // be generating (and billing) it, and the caller's time limit is spent
                if (sent || attempt >= retries) {
                    return new Answer(599, "OpenRouter: " + failed.getClass().getSimpleName() + ": "
                            + shorten(mask(String.valueOf(failed.getMessage()), key)));
                }
                pause(waitMillis(null, attempt));
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
            }
        }
    }

    private static boolean retryableStatus(int status) {
        return status == 429 || status == 502 || status == 503 || status == 504;
    }

    /**
     * The error of an answer that came with HTTP 200 but carries none: a top-level {@code error} without choices,
     * or a first choice with {@code finish_reason} "error" or its own {@code error}; null for a proper answer.
     */
    static String upstreamError(JsonObject answer) {
        JsonElement choices = answer.get("choices");
        if (choices == null || !choices.isJsonArray() || choices.getAsJsonArray().size() == 0
                || !choices.getAsJsonArray().get(0).isJsonObject()) {
            return errorMessage(answer);
        }
        JsonObject choice = choices.getAsJsonArray().get(0).getAsJsonObject();
        if (choice.has("error") || "error".equals(string(choice, "finish_reason"))) {
            return choice.has("error") ? errorMessage(choice) : "the answer ended with an error";
        }
        return null;
    }

    /** The numeric code of an answer's error (top level or first choice), or 0. */
    static int errorCode(JsonObject answer) {
        JsonObject holder = answer;
        JsonElement choices = answer.get("choices");
        if (!answer.has("error") && choices != null && choices.isJsonArray() && choices.getAsJsonArray().size() > 0
                && choices.getAsJsonArray().get(0).isJsonObject()) {
            holder = choices.getAsJsonArray().get(0).getAsJsonObject();
        }
        JsonElement error = holder.get("error");
        if (error == null || !error.isJsonObject()) {
            return 0;
        }
        try {
            return Integer.parseInt(string(error.getAsJsonObject(), "code").trim());
        } catch (NumberFormatException notANumber) {
            return 0;
        }
    }

    /** The OpenAI chat-completions body for an Ollama {@code /api/chat} body. */
    static JsonObject openAiBody(JsonObject ollama, String model, Function<String, String> properties) {
        JsonObject body = new JsonObject();
        body.addProperty("model", model);
        JsonArray messages = new JsonArray();
        JsonElement source = ollama.get("messages");
        if (source != null && source.isJsonArray()) {
            for (JsonElement element : source.getAsJsonArray()) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject message = element.getAsJsonObject();
                JsonObject copy = new JsonObject();
                copy.addProperty("role", string(message, "role").isEmpty() ? "user" : string(message, "role"));
                copy.addProperty("content", string(message, "content"));
                messages.add(copy);
            }
        }
        body.add("messages", messages);
        body.addProperty("stream", false);
        JsonObject options = ollama.has("options") && ollama.get("options").isJsonObject()
                ? ollama.getAsJsonObject("options") : new JsonObject();
        if (options.has("temperature")) {
            body.add("temperature", options.get("temperature"));
        }
        if (options.has("num_predict") && options.get("num_predict").getAsInt() > 0) {
            body.addProperty("max_tokens", options.get("num_predict").getAsInt());
        }
        if (options.has("top_p")) {
            body.add("top_p", options.get("top_p"));
        }
        if (options.has("seed")) {
            body.add("seed", options.get("seed"));
        }
        boolean levelOnly = model.toLowerCase(Locale.ROOT).contains("gpt-oss");
        JsonElement think = ollama.get("think");
        if (think != null && think.isJsonPrimitive()) {
            JsonObject reasoning = new JsonObject();
            if (think.getAsJsonPrimitive().isBoolean()) {
                if (think.getAsBoolean()) {
                    reasoning.addProperty("enabled", true);
                } else if (levelOnly) {
                    reasoning.addProperty("effort", "low"); // gpt-oss cannot stop reasoning, as on Ollama
                } else {
                    reasoning.addProperty("enabled", false);
                }
            } else {
                reasoning.addProperty("effort", think.getAsString()); // Ollama's "low"/"medium"/"high"
            }
            body.add("reasoning", reasoning);
        }
        JsonObject provider = new JsonObject();
        JsonElement format = ollama.get("format");
        if (format != null && !format.isJsonNull()) {
            JsonObject responseFormat = new JsonObject();
            if (format.isJsonObject()) {
                JsonObject schema = new JsonObject();
                schema.addProperty("name", "answer");
                schema.add("schema", format);
                responseFormat.addProperty("type", "json_schema");
                responseFormat.add("json_schema", schema);
            } else {
                responseFormat.addProperty("type", "json_object");
            }
            body.add("response_format", responseFormat);
            provider.addProperty("require_parameters", true);
        }
        List<String> quantizations = list(properties.apply(P + "quantisierung"));
        if (!quantizations.isEmpty()) {
            provider.add("quantizations", array(quantizations));
        }
        List<String> order = list(properties.apply(P + "dienste"));
        if (!order.isEmpty()) {
            provider.add("order", array(order));
        }
        if (provider.size() > 0) {
            body.add("provider", provider);
        }
        return body;
    }

    /** OpenRouter's answer in Ollama's shape; null when it carries no choice (an error inside a 200). */
    static JsonObject ollamaAnswer(JsonObject answer, String model, long nanos) {
        JsonElement choices = answer.get("choices");
        if (choices == null || !choices.isJsonArray() || choices.getAsJsonArray().size() == 0
                || !choices.getAsJsonArray().get(0).isJsonObject()) {
            return null;
        }
        JsonObject choice = choices.getAsJsonArray().get(0).getAsJsonObject();
        JsonObject message = choice.has("message") && choice.get("message").isJsonObject()
                ? choice.getAsJsonObject("message") : new JsonObject();
        JsonObject ollamaMessage = new JsonObject();
        ollamaMessage.addProperty("role", "assistant");
        ollamaMessage.addProperty("content", string(message, "content"));
        String reasoning = string(message, "reasoning");
        if (reasoning.isEmpty()) {
            reasoning = string(message, "reasoning_content");
        }
        if (!reasoning.isEmpty()) {
            ollamaMessage.addProperty("thinking", reasoning);
        }
        JsonObject result = new JsonObject();
        String label = string(answer, "model");
        result.addProperty("model", label.isEmpty() ? model : label);
        result.add("message", ollamaMessage);
        result.addProperty("done", true);
        String finish = string(choice, "finish_reason");
        result.addProperty("done_reason", "length".equals(finish) ? "length" : "stop");
        JsonObject usage = answer.has("usage") && answer.get("usage").isJsonObject()
                ? answer.getAsJsonObject("usage") : new JsonObject();
        result.addProperty("prompt_eval_count", number(usage, "prompt_tokens"));
        result.addProperty("eval_count", number(usage, "completion_tokens"));
        result.addProperty("total_duration", nanos);
        result.addProperty("load_duration", 0L);
        result.addProperty("prompt_eval_duration", 0L);
        String provider = string(answer, "provider");
        if (!provider.isEmpty()) {
            result.addProperty("openrouter_provider", provider);
        }
        return result;
    }

    private static String describe(String kind, String localName) {
        switch (kind) {
            case "forced":
                return "one model for every call: -D" + P + "modell";
            case "own":
                return "own substitute: -D" + P + "ersatz." + localName;
            case "given":
                return "OpenRouter id as given";
            case "same":
                return "same model, OpenRouter's weights";
            default:
                return "SUBSTITUTE: OpenRouter has no " + localName;
        }
    }

    private static final Map<String, String> STORED = new ConcurrentHashMap<String, String>();

    /**
     * An environment variable, else (Windows) the user's stored one from {@code HKCU\Environment}: a Gradle daemon
     * or IDE started before the user set {@value #KEY_VARIABLE} does not pass it on. Read once, never logged.
     */
    static String environment(String name) {
        String value = System.getenv(name);
        if (value != null && !value.trim().isEmpty()) {
            return value;
        }
        if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            return value;
        }
        String stored = STORED.computeIfAbsent(name, OpenRouterStockWire::registryValue);
        return stored.isEmpty() ? value : stored;
    }

    private static String registryValue(String name) {
        Process process = null;
        try {
            process = new ProcessBuilder("reg", "query", "HKCU\\Environment", "/v", name).redirectErrorStream(true)
                    .start();
            process.getOutputStream().close();
            String output = read(process.getInputStream());
            if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) || process.exitValue() != 0) {
                return "";
            }
            for (String line : output.split("\\r?\\n")) {
                String[] parts = line.trim().split("\\s+", 3);
                if (parts.length == 3 && parts[0].equalsIgnoreCase(name) && parts[1].startsWith("REG_")) {
                    return parts[2].trim();
                }
            }
            return "";
        } catch (IOException | RuntimeException failed) {
            return "";
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return "";
        } finally {
            if (process != null) {
                process.destroy();
            }
        }
    }

    private static String key(Function<String, String> environment) {
        for (String name : new String[]{KEY_VARIABLE, "OPENROUTER_API_KEY"}) {
            String value = trimmed(environment.apply(name));
            if (!value.isEmpty()) {
                for (int i = 0; i < value.length(); i++) {
                    if (value.charAt(i) < 0x20 || value.charAt(i) == 0x7f) {
                        return null; // a key with a line break would be quoted by the JDK's header check
                    }
                }
                return value;
            }
        }
        return null;
    }

    static String errorMessage(JsonObject answer) {
        JsonElement error = answer.get("error");
        if (error != null && error.isJsonObject()) {
            String message = string(error.getAsJsonObject(), "message");
            String code = string(error.getAsJsonObject(), "code");
            return (code.isEmpty() ? "" : code + " ") + message;
        }
        return error == null ? "the answer has no choices" : error.toString();
    }

    static String mask(String text, String key) {
        String result = text == null ? "" : text;
        if (key != null && !key.isEmpty()) {
            result = result.replace(key, "***");
        }
        return result.replaceAll("(?<![^\\s\"'`])[^\\s\"'`]*\\*{3,}[^\\s\"'`.,;:)]*", "***");
    }

    private static long waitMillis(String retryAfter, int attempt) {
        if (retryAfter != null) {
            try {
                return Math.max(0L, Math.min(MAX_WAIT_MILLIS, Long.parseLong(retryAfter.trim()) * 1000L));
            } catch (NumberFormatException date) {
                // an HTTP date: the backoff below
            }
        }
        return Math.min(MAX_WAIT_MILLIS, 1000L << Math.min(attempt, 5));
    }

    private static void pause(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static List<String> list(String text) {
        List<String> values = new ArrayList<String>();
        for (String part : trimmed(text).split("[,\\s]+")) {
            if (!part.isEmpty()) {
                values.add(part);
            }
        }
        return values;
    }

    private static JsonArray array(List<String> values) {
        JsonArray array = new JsonArray();
        for (String value : values) {
            array.add(value);
        }
        return array;
    }

    private static String trimmed(String value) {
        return value == null ? "" : value.trim();
    }

    private static int intOr(String value, int fallback) {
        try {
            return value == null || value.trim().isEmpty() ? fallback : Integer.parseInt(value.trim());
        } catch (NumberFormatException invalid) {
            return fallback;
        }
    }

    private static String string(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
    }

    private static long number(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? 0L : value.getAsLong();
    }

    private static String shorten(String text) {
        return text.length() <= 400 ? text : text.substring(0, 400) + " ...";
    }

    private static String read(InputStream in) throws IOException {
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
