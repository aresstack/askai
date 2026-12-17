package com.aresstack.askai.modelport;

import java.util.Locale;

/**
 * Which kind of model service fills the model slots (the research roles): Ollama on this or another machine (the
 * default), or an OpenAI-compatible API. AskAI's local runtime ({@code local/...} models) serves its models with
 * either choice.
 */
public enum ModelProviderKind {

    /** Ollama: one machine, one GPU; models are loaded, kept warm and switched as a deliberate step. */
    OLLAMA("ollama", "Ollama"),
    /**
     * An OpenAI-compatible API ({@code POST /chat/completions}): base URL, API key and a model per task; many
     * models side by side, several calls per model, nothing is loaded or unloaded by AskAI.
     */
    OPENAI_COMPATIBLE("openai-compatible", "OpenAI-compatible API");

    private final String key;
    private final String label;

    ModelProviderKind(String key, String label) {
        this.key = key;
        this.label = label;
    }

    /** The value in the settings file. */
    public String key() {
        return key;
    }

    /** The name in the user interface. */
    public String label() {
        return label;
    }

    /**
     * The kind of a settings value; blank values are Ollama, the default. An unknown value is Ollama here too, but the
     * settings carry it ({@link ModelProviderSettings#getUnknownProvider}): it is reported and no research call runs
     * on it ({@link #isKnown}).
     */
    public static ModelProviderKind fromKey(String value) {
        String wanted = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        for (ModelProviderKind kind : values()) {
            if (kind.key.equals(wanted)) {
                return kind;
            }
        }
        return OLLAMA;
    }

    /** True for a blank value (the default, Ollama) and for the key of a kind this build knows. */
    public static boolean isKnown(String value) {
        String wanted = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        if (wanted.isEmpty()) {
            return true;
        }
        for (ModelProviderKind kind : values()) {
            if (kind.key.equals(wanted)) {
                return true;
            }
        }
        return false;
    }

    /** The keys this build knows, for messages: "ollama, openai-compatible". */
    public static String knownKeys() {
        StringBuilder keys = new StringBuilder();
        for (ModelProviderKind kind : values()) {
            keys.append(keys.length() == 0 ? "" : ", ").append(kind.key);
        }
        return keys.toString();
    }

    @Override
    public String toString() {
        return label;
    }
}
