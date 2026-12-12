package com.aresstack.askai.browser.search.inference;

/**
 * The single neutral seam between the model-free search analysis and whatever model runtime the
 * research process injects. The layout resolver builds the prompt, calls this, validates the answer
 * and drives repair retries; the port only turns a fully-described request into a typed result. No
 * concrete model library (Ollama, Solon ChatModel, …) is ever named on this contract — the browser
 * sidecar must never see an implementation of it.
 */
public interface StructuredInferencePort {

    StructuredInferenceResult execute(StructuredInferenceRequest request);

    /**
     * The context in tokens of the model that serves this port's calls (the bound model's context),
     * so the caller can fit a request before it sends it: prompt, answer budget and a margin must not
     * exceed it. 0 when it is not known; the caller then sends its request unchanged. A port that
     * wraps another one returns the wrapped port's value.
     */
    default int contextTokens() {
        return 0;
    }
}
