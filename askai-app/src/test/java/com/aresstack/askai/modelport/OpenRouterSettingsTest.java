package com.aresstack.askai.modelport;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * OpenRouter's settings and model table: the local test models translated (same model or a marked substitute), an
 * own mapping and an own slot model winning, the settings saved and read back beside the API's without touching
 * them, the key stored only encrypted or read from {@code OPENROUTER}, a Windows user variable read when the process
 * environment lacks it, and OpenRouter never counting as "the API everywhere".
 */
public class OpenRouterSettingsTest {

    @Rule
    public final TemporaryFolder folder = new TemporaryFolder();

    private final Map<String, String> environment = new HashMap<String, String>();

    private ModelProviderSettingsRepository repository() {
        return new ModelProviderSettingsRepository(new File(folder.getRoot(), "model-provider.properties"),
                new ApiKeyVault(new File(folder.getRoot(), "model-provider.key")), environment::get);
    }

    @Test
    public void theLocalTestModelsTranslateSubstitutesMarked() {
        OpenRouterModels.Translation twelve = OpenRouterModels.translate("gemma4:12b");
        assertEquals("google/gemma-4-26b-a4b-it", twelve.getOpenRouterId());
        assertTrue(twelve.isSubstitute());
        assertTrue(twelve.describe(), twelve.describe().contains("SUBSTITUTE"));
        assertEquals("google/gemma-4-26b-a4b-it", OpenRouterModels.translate("gemma4:e2b").getOpenRouterId());
        assertEquals(OpenRouterModels.Kind.SAME_MODEL, OpenRouterModels.translate("gpt-oss:20b").getKind());
        assertEquals("meta-llama/llama-3.1-8b-instruct", OpenRouterModels.translate("llama3.1:8b")
                .getOpenRouterId());
        assertEquals("meta-llama/llama-3.1-8b-instruct", OpenRouterModels.translate("llama3.1:latest")
                .getOpenRouterId());
        assertEquals(OpenRouterModels.Kind.AS_GIVEN, OpenRouterModels.translate("google/gemma-4-31b-it").getKind());
        assertFalse(OpenRouterModels.translate("qwen3:8b").isFound());
        assertFalse("a name without a known tag is not guessed", OpenRouterModels.translate("gemma4").isFound());
        assertEquals("google/gemma-4-31b-it", OpenRouterModels.translate("gemma4:12b",
                Collections.singletonMap("gemma4:12b", "google/gemma-4-31b-it")).getOpenRouterId());
    }

    @Test
    public void anOwnSlotModelWinsAndInheritsAlongTheChain() {
        OpenRouterSettings settings = OpenRouterSettings.defaults().withSlotModels(
                Collections.singletonMap("writer", "google/gemma-4-31b-it"));
        assertEquals("google/gemma-4-31b-it", settings.resolve("writer.section", "gemma4:12b").getOpenRouterId());
        assertEquals("google/gemma-4-26b-a4b-it", settings.resolve("planner", "gemma4:12b").getOpenRouterId());
        ModelProviderSettings provider = ModelProviderSettings.defaults().withProvider(ModelProviderKind.OPENROUTER)
                .withOpenRouter(settings);
        assertTrue(provider.usesOpenRouter());
        assertFalse("embeddings, reranker and chat window stay local", provider.usesApi());
    }

    @Test
    public void theSettingsRoundTripBesideTheApi() throws Exception {
        ModelProviderSettingsRepository repository = repository();
        Map<String, String> map = new HashMap<String, String>();
        map.put("gemma4:12b", "google/gemma-4-31b-it");
        ModelProviderSettings saved = new ModelProviderSettings(ModelProviderKind.OPENROUTER, "https://api.example/v1",
                "", 6, Collections.singletonMap("default", "model-a"), 0, null, 0, 0, 0)
                .withOpenRouter(new OpenRouterSettings("", "", 12, Collections.singletonMap("planner",
                        "openai/gpt-oss-120b"), map, Arrays.asList("int4", "fp8"),
                        Collections.singletonList("deepinfra"), false, 65536));
        repository.save(saved);

        ModelProviderSettings read = repository.load();
        assertEquals(ModelProviderKind.OPENROUTER, read.getProvider());
        assertEquals("the API's settings stay", "https://api.example/v1", read.getApiBaseUrl());
        assertEquals("model-a", read.apiSlotModel("default"));
        OpenRouterSettings openRouter = read.getOpenRouter();
        assertEquals(OpenRouterModels.BASE_URL, openRouter.getBaseUrl());
        assertEquals(12, openRouter.getCapacity());
        assertEquals("openai/gpt-oss-120b", openRouter.slotModel("planner"));
        assertEquals("google/gemma-4-31b-it", openRouter.getModelMap().get("gemma4:12b"));
        assertEquals(Arrays.asList("int4", "fp8"), openRouter.getQuantizations());
        assertEquals(Collections.singletonList("deepinfra"), openRouter.getProviderOrder());
        assertFalse(openRouter.isAllowFallbacks());
        assertEquals(65536, openRouter.getContextTokens());

        repository.save(read.withProvider(ModelProviderKind.OPENAI_COMPATIBLE));
        assertEquals("switching to the API keeps OpenRouter's settings", 12,
                repository.load().getOpenRouter().getCapacity());
    }

    @Test
    public void theKeyIsStoredEncryptedElseReadFromTheEnvironment() throws Exception {
        ModelProviderSettingsRepository repository = repository();
        assertNull(repository.openRouterKey());
        assertFalse(repository.hasOpenRouterKey());

        environment.put("OPENROUTER_API_KEY", "sk-or-v1-alternative");
        assertArrayEquals("sk-or-v1-alternative".toCharArray(), repository.openRouterKey());
        environment.put("OPENROUTER", "sk-or-v1-from-env");
        assertArrayEquals("OPENROUTER comes first", "sk-or-v1-from-env".toCharArray(), repository.openRouterKey());
        assertTrue(repository.hasOpenRouterKey());

        repository.storeOpenRouterKey("sk-or-v1-stored".toCharArray());
        assertArrayEquals("sk-or-v1-stored".toCharArray(), repository.openRouterKey());
        String file = new String(Files.readAllBytes(repository.getFile().toPath()), StandardCharsets.UTF_8);
        assertFalse("the key is never written in clear text", file.contains("sk-or-v1-stored"));
        assertNull("the API key is a different one", repository.apiKey());

        repository.removeOpenRouterKey();
        assertArrayEquals(" the environment counts again", "sk-or-v1-from-env".toCharArray(),
                repository.openRouterKey());
        assertFalse(repository.load().toString().contains("sk-or"));
    }

    @Test
    public void aWindowsUserVariableSetLaterIsFound() {
        UserEnvironment.clearCache();
        java.util.function.Function<String, String> environment = UserEnvironment.withFallback(name -> null,
                name -> "OPENROUTER".equals(name) ? "sk-or-v1-registry" : null);
        assertEquals("sk-or-v1-registry", environment.apply("OPENROUTER"));
        assertNull(environment.apply("ASKAI_UNSET_VARIABLE"));
        assertEquals("sk-or-v1-registry", UserEnvironment.parse("\r\nHKEY_CURRENT_USER\\Environment\r\n"
                + "    OPENROUTER    REG_SZ    sk-or-v1-registry\r\n\r\n", "OPENROUTER"));
        assertNull(UserEnvironment.parse("ERROR: The system was unable to find the specified registry key or value.",
                "OPENROUTER"));
        UserEnvironment.clearCache();
    }
}
