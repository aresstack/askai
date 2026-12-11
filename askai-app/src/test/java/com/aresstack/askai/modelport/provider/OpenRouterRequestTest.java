package com.aresstack.askai.modelport.provider;

import com.aresstack.askai.agent.model.port.ModelMessage;
import com.aresstack.askai.agent.model.port.OutputFormat;
import com.aresstack.askai.agent.model.port.ThinkingMode;
import com.aresstack.askai.modelport.provider.OpenAiRequestWriter.Relaxation;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The OpenRouter form of a chat request: reasoning as OpenRouter's {@code reasoning} object (Off disabled, levels as
 * effort, gpt-oss low), the {@code provider} routing object (require_parameters with an answer form, the user's
 * quantizations, order and fallbacks), a refused reasoning object dropped, OpenRouter's "no endpoints" 404 answered by
 * weakening the answer form, and the OpenAI-compatible form unchanged without OpenRouter.
 */
public class OpenRouterRequestTest {

    private static ProviderCall call(String model, OutputFormat format, ThinkingMode requested) {
        return new ProviderCall("planner", model, Collections.singletonList(ModelMessage.user("q")),
                Collections.emptyList(), format, requested, ThinkingMode.DEFAULT, 0.2d, 500, 131072, Boolean.FALSE,
                "30m", null);
    }

    private static JsonObject body(ProviderCall call, OpenRouterRouting routing, Relaxation... relaxations) {
        Set<Relaxation> forms = EnumSet.noneOf(Relaxation.class);
        forms.addAll(Arrays.asList(relaxations));
        return JsonParser.parseString(OpenAiRequestWriter.write(call, forms, routing)).getAsJsonObject();
    }

    @Test
    public void offIsReasoningDisabledAndNoReasoningEffort() {
        JsonObject body = body(call("google/gemma-4-26b-a4b-it", OutputFormat.text(), ThinkingMode.OFF),
                OpenRouterRouting.defaults());
        assertFalse(body.getAsJsonObject("reasoning").get("enabled").getAsBoolean());
        assertFalse(body.has("reasoning_effort"));
        assertFalse("nothing to route for a plain text answer", body.has("provider"));
        assertEquals(500, body.get("max_tokens").getAsInt());
    }

    @Test
    public void levelsAreEffortsAndOnIsEnabledAndDefaultSendsNothing() {
        assertEquals("medium", body(call("google/gemma-4-31b-it", OutputFormat.text(), ThinkingMode.MEDIUM),
                OpenRouterRouting.defaults()).getAsJsonObject("reasoning").get("effort").getAsString());
        assertTrue(body(call("google/gemma-4-31b-it", OutputFormat.text(), ThinkingMode.ON),
                OpenRouterRouting.defaults()).getAsJsonObject("reasoning").get("enabled").getAsBoolean());
        assertFalse(body(call("google/gemma-4-31b-it", OutputFormat.text(), ThinkingMode.DEFAULT),
                OpenRouterRouting.defaults()).has("reasoning"));
    }

    @Test
    public void gptOssCannotTurnReasoningOffAndGetsLow() {
        JsonObject body = body(call("openai/gpt-oss-20b", OutputFormat.text(), ThinkingMode.OFF),
                OpenRouterRouting.defaults());
        assertEquals("low", body.getAsJsonObject("reasoning").get("effort").getAsString());
        assertEquals("the extra reasoning room as on Ollama", 500 + ProviderCall.LEVEL_ONLY_REASONING_TOKENS,
                body.get("max_tokens").getAsInt());
    }

    @Test
    public void anAnswerFormRequiresParametersAndTheRoutingIsSent() {
        JsonObject body = body(call("google/gemma-4-26b-a4b-it", OutputFormat.jsonSchema("{\"type\":\"object\"}"),
                ThinkingMode.OFF), new OpenRouterRouting(Arrays.asList("int4", "fp8"),
                Collections.singletonList("deepinfra"), false));
        JsonObject provider = body.getAsJsonObject("provider");
        assertTrue(provider.get("require_parameters").getAsBoolean());
        assertEquals(2, provider.getAsJsonArray("quantizations").size());
        assertEquals("int4", provider.getAsJsonArray("quantizations").get(0).getAsString());
        assertEquals("deepinfra", provider.getAsJsonArray("order").get(0).getAsString());
        assertFalse(provider.get("allow_fallbacks").getAsBoolean());
        assertEquals("json_schema", body.getAsJsonObject("response_format").get("type").getAsString());
    }

    @Test
    public void withoutOpenRouterTheOpenAiFormStays() {
        JsonObject body = body(call("gpt-5-mini", OutputFormat.json(), ThinkingMode.LOW), null);
        assertEquals("low", body.get("reasoning_effort").getAsString());
        assertFalse(body.has("reasoning"));
        assertFalse(body.has("provider"));
    }

    @Test
    public void aRefusedReasoningObjectIsDropped() {
        ProviderCall call = call("google/gemma-3-4b-it", OutputFormat.text(), ThinkingMode.OFF);
        String sent = OpenAiRequestWriter.write(call, EnumSet.noneOf(Relaxation.class), OpenRouterRouting.defaults());
        assertEquals(Relaxation.NO_REASONING_EFFORT, OpenAiRequestWriter.relaxationFor(sent,
                EnumSet.noneOf(Relaxation.class), "reasoning", "reasoning is not supported"));
        assertFalse(body(call, OpenRouterRouting.defaults(), Relaxation.NO_REASONING_EFFORT).has("reasoning"));
    }

    @Test
    public void openRoutersNoEndpointAnswerWeakensTheAnswerFormThenTheReasoning() {
        ProviderCall call = call("google/gemma-4-26b-a4b-it", OutputFormat.jsonSchema("{\"type\":\"object\"}"),
                ThinkingMode.OFF);
        String refusal = "No endpoints found that can handle the requested parameters.";
        Set<Relaxation> forms = EnumSet.noneOf(Relaxation.class);
        String sent = OpenAiRequestWriter.write(call, forms, OpenRouterRouting.defaults());
        assertEquals(Relaxation.OTHER_JSON_FORM,
                OpenAiCompatibleModelProvider.relaxationForNoEndpoint(sent, forms, refusal));
        forms.add(Relaxation.OTHER_JSON_FORM);
        sent = OpenAiRequestWriter.write(call, forms, OpenRouterRouting.defaults());
        assertEquals(Relaxation.NO_RESPONSE_FORMAT,
                OpenAiCompatibleModelProvider.relaxationForNoEndpoint(sent, forms, refusal));
        forms.add(Relaxation.NO_RESPONSE_FORMAT);
        sent = OpenAiRequestWriter.write(call, forms, OpenRouterRouting.defaults());
        assertFalse("without an answer form nothing needs require_parameters",
                JsonParser.parseString(sent).getAsJsonObject().has("provider"));
        assertEquals(Relaxation.NO_REASONING_EFFORT,
                OpenAiCompatibleModelProvider.relaxationForNoEndpoint(sent, forms, refusal));
        assertNull("a 404 of another kind is not answered", OpenAiCompatibleModelProvider.relaxationForNoEndpoint(
                sent, forms, "Model not found"));
    }

    @Test
    public void openRoutersPaymentAnswerIsNamed() {
        String message = OpenAiCompatibleModelProvider.statusMessage(402, "Insufficient credits", 0, true,
                "OpenRouter", "Settings");
        assertTrue(message, message.startsWith("OpenRouter asks for payment (HTTP 402"));
        assertTrue(OpenAiCompatibleModelProvider.statusMessage(401, "", 0, false, "OpenRouter",
                "the environment variable OPENROUTER").contains("the environment variable OPENROUTER"));
    }
}
