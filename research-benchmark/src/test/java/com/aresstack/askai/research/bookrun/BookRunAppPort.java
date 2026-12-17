package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.config.AppConfiguration;
import com.aresstack.askai.config.AppConfigurationRepository;
import com.aresstack.askai.modelport.CentralModelDirectories;
import com.aresstack.askai.modelport.ModelPortSettings;
import com.aresstack.askai.modelport.ModelPortSettingsRepository;
import com.aresstack.askai.modelport.ModelProviderSettingsRepository;
import com.aresstack.askai.modelport.OllamaModelPort;

import java.io.File;

/**
 * The model port as the running app builds it, for the tests of the book run on it. The app publishes
 * {@link CentralModelDirectories#productivePort(AppConfigurationRepository,
 * com.aresstack.askai.localmodels.LocalModelRuntimeManager, ModelPortSettingsRepository,
 * ModelProviderSettingsRepository)} as its {@code ModelPort} service, over its configuration folder; this is the same
 * call over ONE folder a test owns: the productive endpoint pool and slot resolution (exact slot, parent,
 * {@code default}, the shipped slot models, the check that a model is installed), the scheduler and the Ollama client.
 * The benchmark's own port ({@code BenchmarkModelPort}) fills every slot with one model and reports no bindings, so
 * it cannot show what the app resolves.
 *
 * <p>Left out, since the book run never reaches them: AskAI's local model runtime (it serves {@code local/...} models
 * only) and an OpenAI-compatible API (the folder holds no provider settings, so the provider is Ollama, the app's
 * default).</p>
 */
final class BookRunAppPort {

    /** The port's settings file in the folder; absent means the product defaults. */
    static final String PORT_SETTINGS = "model-port.properties";
    /** The provider settings in the folder; absent means Ollama, the app's default. */
    static final String PROVIDER_SETTINGS = "model-provider.properties";
    /** The central configuration in the folder: it names the Ollama base URL. */
    static final String CENTRAL_CONFIGURATION = "askai.properties";

    private BookRunAppPort() {
    }

    /**
     * @param folder    the configuration folder of this port: {@value #PORT_SETTINGS} when the test put one there, and
     *                  the central configuration written here
     * @param ollamaUrl the Ollama base URL the central configuration names
     */
    static OllamaModelPort open(File folder, String ollamaUrl) {
        AppConfigurationRepository central = new AppConfigurationRepository(new File(folder, CENTRAL_CONFIGURATION));
        central.save(new AppConfiguration(ollamaUrl, ModelPortSettings.DEFAULT_KEEP_ALIVE));
        return CentralModelDirectories.productivePort(central, null,
                new ModelPortSettingsRepository(new File(folder, PORT_SETTINGS)),
                new ModelProviderSettingsRepository(new File(folder, PROVIDER_SETTINGS)));
    }
}
