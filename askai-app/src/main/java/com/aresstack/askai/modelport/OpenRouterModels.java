package com.aresstack.askai.modelport;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Which OpenRouter model stands for a local (Ollama) model name. OpenRouter does not serve AskAI's local test
 * models one to one: the table below was read from OpenRouter's live model list on 2026-12-09.
 *
 * <ul>
 *   <li>same model: {@code llama3.1:8b}, {@code gpt-oss:20b}, Mistral Small 3.2 24B, Gemma 4 26B A4B and 31B;</li>
 *   <li>substitute (Angelo's decision of 2026-12-09: take what OpenRouter has, but never silently):
 *       {@code gemma4:12b}, {@code gemma4:e2b} and {@code gemma4:e4b} run as {@code google/gemma-4-26b-a4b-it},
 *       the smallest Gemma 4 there. Gemma 4 E2B, E4B and 12B are not on OpenRouter. A bigger model is wanted for
 *       fast exploration (Angelo, 2026-12-09: what fails on a bigger model fails on a smaller one too).</li>
 * </ul>
 *
 * <p>Even a "same" model is not the same file: the OpenRouter services run bf16, fp8 or fp4 weights, Ollama runs
 * its own quantized files (usually Q4), so answers can differ from the local ones. A name that contains a
 * {@code /} is taken as an OpenRouter model id as it is. A user's own mapping wins over this table.</p>
 */
public final class OpenRouterModels {

    /** OpenRouter's OpenAI-compatible base URL. */
    public static final String BASE_URL = "https://openrouter.ai/api/v1";
    /** The environment variable with the OpenRouter API key (Angelo's Windows user variable). */
    public static final String KEY_ENVIRONMENT_VARIABLE = "OPENROUTER";
    /** The variable name OpenRouter's own examples use, read when {@link #KEY_ENVIRONMENT_VARIABLE} is unset. */
    public static final String KEY_ENVIRONMENT_VARIABLE_ALTERNATIVE = "OPENROUTER_API_KEY";

    /** How a local name became an OpenRouter id. */
    public enum Kind {
        /** The name already is an OpenRouter id. */
        AS_GIVEN,
        /** The same model (publisher and size), possibly with other weights or quantization. */
        SAME_MODEL,
        /** Another model, because OpenRouter does not offer the local one. */
        SUBSTITUTE,
        /** The user's own mapping. */
        CONFIGURED,
        /** No OpenRouter model for this name. */
        NONE
    }

    /** One translation: the local name, the OpenRouter id ("" for none) and how it was found. */
    public static final class Translation {
        private final String localName;
        private final String openRouterId;
        private final Kind kind;

        Translation(String localName, String openRouterId, Kind kind) {
            this.localName = localName;
            this.openRouterId = openRouterId;
            this.kind = kind;
        }

        public String getLocalName() {
            return localName;
        }

        /** The OpenRouter model id, or "" when there is none. */
        public String getOpenRouterId() {
            return openRouterId;
        }

        public Kind getKind() {
            return kind;
        }

        public boolean isFound() {
            return !openRouterId.isEmpty();
        }

        /** True when the OpenRouter model is another model than the local one (it must be shown). */
        public boolean isSubstitute() {
            return kind == Kind.SUBSTITUTE;
        }

        /** One line for logs and settings: what runs instead of what. */
        public String describe() {
            switch (kind) {
                case AS_GIVEN:
                    return openRouterId;
                case SAME_MODEL:
                    return localName + " -> " + openRouterId + " (same model, OpenRouter's weights)";
                case SUBSTITUTE:
                    return localName + " -> " + openRouterId + " (SUBSTITUTE: " + localName
                            + " is not on OpenRouter)";
                case CONFIGURED:
                    return localName + " -> " + openRouterId + " (own mapping)";
                default:
                    return localName + ": no OpenRouter model";
            }
        }
    }

    private static final Map<String, String> SAME;
    private static final Map<String, String> SUBSTITUTES;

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

    private OpenRouterModels() {
    }

    /** The shipped table: local name -> OpenRouter id, same models first, then substitutes. */
    public static Map<String, String> shipped() {
        Map<String, String> all = new LinkedHashMap<String, String>(SAME);
        all.putAll(SUBSTITUTES);
        return Collections.unmodifiableMap(all);
    }

    /** The OpenRouter model for a local name with the shipped table only. */
    public static Translation translate(String localName) {
        return translate(localName, Collections.<String, String>emptyMap());
    }

    /**
     * The OpenRouter model for a local name: the user's own mapping ({@code own}, keys are local names), else a
     * name with a {@code /} as it is, else the shipped table ({@code :latest} counts as no tag); {@link Kind#NONE}
     * when nothing fits. A name the table does not know, such as {@code gemma4} without a tag, is not guessed.
     */
    public static Translation translate(String localName, Map<String, String> own) {
        String name = localName == null ? "" : localName.trim();
        if (name.isEmpty()) {
            return new Translation(name, "", Kind.NONE);
        }
        String key = name.toLowerCase(Locale.ROOT);
        if (own != null) {
            for (Map.Entry<String, String> entry : own.entrySet()) {
                String value = entry.getValue() == null ? "" : entry.getValue().trim();
                if (entry.getKey() != null && entry.getKey().trim().toLowerCase(Locale.ROOT).equals(key)
                        && !value.isEmpty()) {
                    return new Translation(name, value, Kind.CONFIGURED);
                }
            }
        }
        if (name.indexOf('/') >= 0) {
            return new Translation(name, name, Kind.AS_GIVEN);
        }
        String same = SAME.get(key);
        if (same == null && key.endsWith(":latest")) {
            same = SAME.get(key.substring(0, key.length() - ":latest".length()));
        }
        if (same != null) {
            return new Translation(name, same, Kind.SAME_MODEL);
        }
        String substitute = SUBSTITUTES.get(key);
        if (substitute != null) {
            return new Translation(name, substitute, Kind.SUBSTITUTE);
        }
        return new Translation(name, "", Kind.NONE);
    }
}
