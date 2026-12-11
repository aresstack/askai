package com.aresstack.askai.modelport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The settings of OpenRouter as model provider (part of {@link ModelProviderSettings}, kept apart from the
 * OpenAI-compatible API's so switching between the two loses nothing). Immutable; the key is held encrypted
 * ({@link ApiKeyVault}) and {@link #toString()} never shows it.
 *
 * <ul>
 *   <li>{@code baseUrl}: {@value OpenRouterModels#BASE_URL} unless changed (a proxy, a test server);</li>
 *   <li>{@code encryptedKey}: a key stored in AskAI, else the environment variable
 *       {@value OpenRouterModels#KEY_ENVIRONMENT_VARIABLE} is read;</li>
 *   <li>{@code capacity}: concurrent calls per model (default {@value #DEFAULT_CAPACITY}); Ollama keeps its own,
 *       usually 1 big model at a time, untouched;</li>
 *   <li>{@code slotModels}: an OpenRouter model per slot (exact, parent, {@code default}); a slot without one runs
 *       the slot's Ollama model translated by {@link OpenRouterModels} (same model or a shown substitute);</li>
 *   <li>{@code modelMap}: the user's own local name -> OpenRouter id mapping, winning over the shipped table;</li>
 *   <li>{@code quantizations}, {@code providerOrder}, {@code allowFallbacks}: OpenRouter's {@code provider}
 *       routing (e.g. only {@code int4} services to stay close to Ollama's Q4 files); empty = OpenRouter decides;</li>
 *   <li>{@code contextTokens}: the context the port plans a call with (never sent).</li>
 * </ul>
 */
public final class OpenRouterSettings {

    public static final int DEFAULT_CAPACITY = 8;
    public static final int DEFAULT_CONTEXT_TOKENS = 131072;

    private final String baseUrl;
    private final String encryptedKey;
    private final int capacity;
    private final Map<String, String> slotModels;
    private final Map<String, String> modelMap;
    private final List<String> quantizations;
    private final List<String> providerOrder;
    private final boolean allowFallbacks;
    private final int contextTokens;

    public OpenRouterSettings(String baseUrl, String encryptedKey, int capacity, Map<String, String> slotModels,
                              Map<String, String> modelMap, List<String> quantizations, List<String> providerOrder,
                              boolean allowFallbacks, int contextTokens) {
        String url = baseUrl == null ? "" : baseUrl.trim();
        this.baseUrl = url.isEmpty() ? OpenRouterModels.BASE_URL : url;
        this.encryptedKey = encryptedKey == null ? "" : encryptedKey.trim();
        this.capacity = capacity < 1 ? DEFAULT_CAPACITY : capacity;
        this.slotModels = cleaned(slotModels);
        this.modelMap = cleaned(modelMap);
        this.quantizations = cleaned(quantizations);
        this.providerOrder = cleaned(providerOrder);
        this.allowFallbacks = allowFallbacks;
        this.contextTokens = contextTokens < 1 ? DEFAULT_CONTEXT_TOKENS : contextTokens;
    }

    public static OpenRouterSettings defaults() {
        return new OpenRouterSettings(OpenRouterModels.BASE_URL, "", DEFAULT_CAPACITY, null, null, null, null, true,
                DEFAULT_CONTEXT_TOKENS);
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getEncryptedKey() {
        return encryptedKey;
    }

    public boolean hasStoredKey() {
        return !encryptedKey.isEmpty();
    }

    public int getCapacity() {
        return capacity;
    }

    public Map<String, String> getSlotModels() {
        return slotModels;
    }

    /** The OpenRouter model set for exactly this slot, or "". */
    public String slotModel(String slot) {
        String value = slot == null ? null : slotModels.get(slot.trim());
        return value == null ? "" : value;
    }

    public Map<String, String> getModelMap() {
        return modelMap;
    }

    public List<String> getQuantizations() {
        return quantizations;
    }

    public List<String> getProviderOrder() {
        return providerOrder;
    }

    public boolean isAllowFallbacks() {
        return allowFallbacks;
    }

    public int getContextTokens() {
        return contextTokens;
    }

    /**
     * What a slot runs on OpenRouter: its own OpenRouter model (exact, parent, {@code default}), else the slot's
     * Ollama model ({@code ollamaModel}) translated ({@link OpenRouterModels#translate(String, Map)}).
     */
    public OpenRouterModels.Translation resolve(String slot, String ollamaModel) {
        String own = ownModel(slot);
        return OpenRouterModels.translate(own.isEmpty() ? ollamaModel : own, modelMap);
    }

    /** The OpenRouter model the settings set for a slot (exact, parent, {@code default}), or "". */
    public String ownModel(String slot) {
        for (String name : ModelPortSettings.chain(slot)) {
            String value = slotModels.get(name);
            if (value != null) {
                return value;
            }
        }
        return "";
    }

    public OpenRouterSettings withEncryptedKey(String encrypted) {
        return new OpenRouterSettings(baseUrl, encrypted, capacity, slotModels, modelMap, quantizations,
                providerOrder, allowFallbacks, contextTokens);
    }

    public OpenRouterSettings withCapacity(int value) {
        return new OpenRouterSettings(baseUrl, encryptedKey, value, slotModels, modelMap, quantizations,
                providerOrder, allowFallbacks, contextTokens);
    }

    public OpenRouterSettings withSlotModels(Map<String, String> models) {
        return new OpenRouterSettings(baseUrl, encryptedKey, capacity, models, modelMap, quantizations,
                providerOrder, allowFallbacks, contextTokens);
    }

    public OpenRouterSettings withRouting(List<String> quantizationList, List<String> order, boolean fallbacks) {
        return new OpenRouterSettings(baseUrl, encryptedKey, capacity, slotModels, modelMap, quantizationList, order,
                fallbacks, contextTokens);
    }

    public OpenRouterSettings withContextTokens(int value) {
        return new OpenRouterSettings(baseUrl, encryptedKey, capacity, slotModels, modelMap, quantizations,
                providerOrder, allowFallbacks, value);
    }

    public OpenRouterSettings withModelMap(Map<String, String> map) {
        return new OpenRouterSettings(baseUrl, encryptedKey, capacity, slotModels, map, quantizations,
                providerOrder, allowFallbacks, contextTokens);
    }

    /** A comma- or space-separated list as entered in the settings ("int4, fp8"). */
    public static List<String> parseList(String text) {
        List<String> values = new ArrayList<String>();
        if (text != null) {
            for (String part : text.split("[,\\s]+")) {
                if (!part.trim().isEmpty()) {
                    values.add(part.trim());
                }
            }
        }
        return values;
    }

    private static Map<String, String> cleaned(Map<String, String> source) {
        Map<String, String> result = new LinkedHashMap<String, String>();
        if (source != null) {
            for (Map.Entry<String, String> entry : source.entrySet()) {
                String key = entry.getKey() == null ? "" : entry.getKey().trim();
                String value = entry.getValue() == null ? "" : entry.getValue().trim();
                if (!key.isEmpty() && !value.isEmpty()) {
                    result.put(key, value);
                }
            }
        }
        return Collections.unmodifiableMap(result);
    }

    private static List<String> cleaned(List<String> source) {
        List<String> result = new ArrayList<String>();
        if (source != null) {
            for (String value : source) {
                if (value != null && !value.trim().isEmpty() && !result.contains(value.trim())) {
                    result.add(value.trim());
                }
            }
        }
        return Collections.unmodifiableList(result);
    }

    @Override
    public String toString() {
        return "OpenRouterSettings{baseUrl=" + baseUrl + ", key=" + (hasStoredKey() ? "stored" : "environment")
                + ", capacity=" + capacity + ", slotModels=" + slotModels + ", quantizations=" + quantizations + "}";
    }
}
