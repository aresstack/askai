package com.aresstack.askai.modelport.provider;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the OpenAI-compatible wire adds for OpenRouter: reasoning as OpenRouter's {@code reasoning} object instead of
 * {@code reasoning_effort} (Off becomes {@code {"enabled": false}}, as Ollama's {@code think: false}), and the
 * {@code provider} routing object: {@code require_parameters} whenever the body carries {@code response_format}
 * or tools (only services that honour them), plus the user's {@code quantizations}, {@code order} and
 * {@code allow_fallbacks}. Checked against the live service on 2026-12-09. Immutable.
 */
public final class OpenRouterRouting {

    private final List<String> quantizations;
    private final List<String> order;
    private final boolean allowFallbacks;

    public OpenRouterRouting(List<String> quantizations, List<String> order, boolean allowFallbacks) {
        this.quantizations = copy(quantizations);
        this.order = copy(order);
        this.allowFallbacks = allowFallbacks;
    }

    /** OpenRouter decides everything (no quantization, no order, fallbacks allowed). */
    public static OpenRouterRouting defaults() {
        return new OpenRouterRouting(null, null, true);
    }

    public List<String> getQuantizations() {
        return quantizations;
    }

    public List<String> getOrder() {
        return order;
    }

    public boolean isAllowFallbacks() {
        return allowFallbacks;
    }

    private static List<String> copy(List<String> values) {
        List<String> result = new ArrayList<String>();
        if (values != null) {
            for (String value : values) {
                if (value != null && !value.trim().isEmpty()) {
                    result.add(value.trim());
                }
            }
        }
        return Collections.unmodifiableList(result);
    }
}
