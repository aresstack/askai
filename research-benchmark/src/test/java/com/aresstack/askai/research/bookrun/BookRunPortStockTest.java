package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.agent.model.embedding.EmbeddingEndpointDescriptor;
import com.aresstack.askai.agent.model.port.resource.ModelCapacity;
import com.aresstack.askai.agent.model.port.resource.ResourceSnapshot;
import com.aresstack.askai.agent.model.port.resource.SlotBinding;
import com.aresstack.askai.config.AppConfigurationRepository;
import com.aresstack.askai.modelport.ModelPortSettings;
import com.aresstack.askai.modelport.ModelPortSettingsRepository;
import com.aresstack.askai.modelport.ModelProviderSettingsRepository;
import com.aresstack.askai.modelport.OllamaModelPort;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.knowledge.processing.embedding.HttpEmbeddingPortAdapter;
import com.aresstack.askai.research.knowledge.processing.embedding.UrlConnectionEmbeddingHttpTransport;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.runtime.role.ResearchRole;
import com.aresstack.askai.research.sentencecheck.SentenceCheck;
import com.aresstack.askai.research.store.ResearchProjectContext;
import org.junit.Assume;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The book run of the app ({@link BookRunJob}) on a real workspace, with its models taken from the platform's real
 * model port exactly as the chat command {@code /start-book-run} takes them ({@link BookRunJob.Models#onPort}): the
 * port is the one the running app publishes ({@link BookRunAppPort}), so slot resolution, context, capacity,
 * admission, keep-alive, the change of model and the time limits are the product's. {@code BookRunJobStockTest} of
 * the plugin runs the same job on direct Ollama chats and so leaves all of that out.
 *
 * <p>Run it on a COPY of a workspace: the run writes {@code book-run/} into it. Options
 * ({@code -Daskai.stock.port.*}):</p>
 * <ul>
 *   <li>{@code workspace}: the project folder; without it the test is skipped;</li>
 *   <li>{@code projekt}: the project id; empty skips the id check;</li>
 *   <li>{@code sprache}: empty takes the language of the passages;</li>
 *   <li>{@code url}: the Ollama base URL; default the one the central configuration in {@code einstellungen}
 *       names, else {@code http://127.0.0.1:11434};</li>
 *   <li>{@code einstellungen}: the settings folder of an app (the app's is {@code %APPDATA%\.askai}); its
 *       {@code model-port.properties} is copied, never changed, and rules the port as it rules the app: slot models,
 *       context per model, capacities, keep-alive. A folder without the file, as of an app whose model settings were
 *       never saved, and no folder at all mean the product defaults. The folder's provider settings and central
 *       configuration are only read: an app that fills its slots from an OpenAI-compatible API never reaches the
 *       port's Ollama side, so the test refuses to stand for it;</li>
 *   <li>{@code model}: the model bound to every slot. Default {@code gemma4:12b}, the model the stock runs were made
 *       with; with {@code einstellungen} the default is empty, which leaves the slots as the settings (or, with
 *       neither, the product defaults of a fresh install) resolve them. Capacity and context are never set here: they
 *       stay what the settings or the product defaults say for the model;</li>
 *   <li>{@code einbettung}: the embedding model on the same Ollama, default {@code bge-m3};</li>
 *   <li>{@code stunden}: how long the test waits, default 6.</li>
 * </ul>
 *
 * <p>The first lines name what the port resolved for each role of the run (slot, model, context, capacity), so the
 * log shows what the app would use with these settings.</p>
 */
public class BookRunPortStockTest {

    private static final String P = "askai.stock.port.";

    @Rule
    public final TemporaryFolder temporary = new TemporaryFolder();

    @Test
    public void run() throws Exception {
        String workspace = System.getProperty(P + "workspace", "");
        Assume.assumeTrue("book run on the model port skipped (no -D" + P + "workspace)", !workspace.isEmpty());
        File folder = new File(workspace);
        assertTrue("the workspace folder exists: " + folder, folder.isDirectory());
        String given = System.getProperty(P + "einstellungen", "").trim();
        String url = System.getProperty(P + "url", ollamaUrl(given));
        File configuration = temporary.newFolder("askai");
        settings(given, configuration);
        int timeout = (int) BookRunJob.CALL_TIMEOUT.toMillis();
        HttpEmbeddingPortAdapter embeddings = new HttpEmbeddingPortAdapter(new EmbeddingEndpointDescriptor(
                System.getProperty(P + "einbettung", "bge-m3"), url, "/api/embed",
                Integer.getInteger(P + "einbettungDimension", 1024), "none", "", timeout),
                new UrlConnectionEmbeddingHttpTransport(timeout));

        OllamaModelPort port = BookRunAppPort.open(configuration, url);
        BookRunJob job = new BookRunJob(null, line -> say("log", line));
        try {
            BookRunJob.Models models = BookRunJob.Models.onPort(port, embeddings);
            assertNotNull(models);
            resolved(port, models);

            ResearchProjectContext project = ResearchProjectContext.open(System.getProperty(P + "projekt", ""),
                    folder);
            final CountDownLatch done = new CountDownLatch(1);
            final AtomicReference<BookRunJob.Outcome> outcome = new AtomicReference<BookRunJob.Outcome>();
            String refusal = job.start(project, System.getProperty(P + "sprache", ""), models,
                    new BookRunJob.Listener() {
                        @Override
                        public void progress(String line) {
                            say("chat", line);
                        }

                        @Override
                        public void finished(BookRunJob.Outcome result) {
                            outcome.set(result);
                            done.countDown();
                        }
                    });
            assertNull("the run starts: " + refusal, refusal);
            assertTrue("the run ends in time", done.await(Integer.getInteger(P + "stunden", 6), TimeUnit.HOURS));
            BookRunJob.Outcome result = outcome.get();
            assertNotNull(result);
            say("ende", result.getKind() + "\n" + result.getText());
            assertEquals(result.getText(), BookRunJob.Outcome.Kind.FERTIG, result.getKind());
            assertNotNull("the finished run names its book", result.getBook());
            assertTrue("the book is in the workspace: " + result.getBook(), result.getBook().isFile());
            assertTrue("the book is not empty", result.getBook().length() > 2000);
        } finally {
            job.stop(); // a run the test no longer waits for: its calls in flight end before the port closes
            port.close();
        }
    }

    /**
     * Puts the port's settings into the configuration folder of this run: the file of {@code einstellungen} when
     * given, and on top of it (or of the product defaults) {@code model} on every slot when one is named. Every slot
     * means the {@code default} slot and the slots that ship with a model of their own, which the default slot does
     * not replace; a slot the settings file binds itself is dropped, so that the one model really fills them all.
     */
    private static void settings(String given, File configuration) throws IOException {
        File target = new File(configuration, BookRunAppPort.PORT_SETTINGS);
        if (!given.isEmpty()) {
            assertTrue("the settings folder exists: " + given, new File(given).isDirectory());
            // read only, and only which provider is chosen: with the API the app never calls the port's Ollama side
            assertFalse("the app of " + given + " fills its model slots from an OpenAI-compatible API ("
                    + BookRunAppPort.PROVIDER_SETTINGS + "), not from Ollama: this test runs the Ollama side of "
                    + "the port and would not show what that app does",
                    new ModelProviderSettingsRepository(new File(given, BookRunAppPort.PROVIDER_SETTINGS)).load()
                            .usesApi());
            File source = new File(given, BookRunAppPort.PORT_SETTINGS);
            if (source.isFile()) {
                Files.copy(source.toPath(), target.toPath());
                say("port", "settings: a copy of " + source);
            } else {
                // an app whose model settings were never saved has no file and runs on the product defaults
                say("port", "settings: " + given + " holds no " + BookRunAppPort.PORT_SETTINGS
                        + ", the product defaults as in that app");
            }
        } else {
            say("port", "settings: none, the product defaults");
        }
        String model = System.getProperty(P + "model", given.isEmpty() ? "gemma4:12b" : "").trim();
        if (model.isEmpty()) {
            return;
        }
        ModelPortSettingsRepository repository = new ModelPortSettingsRepository(target);
        ModelPortSettings found = repository.load();
        Map<String, String> slots = new LinkedHashMap<String, String>();
        slots.put(ModelPortSettings.DEFAULT_SLOT, model);
        for (String shipped : ModelPortSettings.DEFAULT_SLOT_MODELS.keySet()) {
            slots.put(shipped, model);
        }
        repository.save(new ModelPortSettings(found.getDefaultCapacity(), found.getModelCapacities(),
                found.getEndpointMemoryBudgetsMb(), slots, found.getModelContextTokens(), found.getSlotThinking(),
                found.getSlotAnswerTokens(), found.getKeepAlive(), found.getImplicitWaitSeconds(),
                found.getResidencyRefreshSeconds()));
        say("port", "every slot is bound to " + model);
    }

    /**
     * The Ollama the port of the app talks to: the base URL of the central configuration beside the settings, which
     * is only read; the local default without settings or without a URL in them.
     */
    private static String ollamaUrl(String given) {
        String local = "http://127.0.0.1:11434";
        File central = new File(given, BookRunAppPort.CENTRAL_CONFIGURATION);
        if (given.isEmpty() || !central.isFile()) {
            return local;
        }
        String url = new AppConfigurationRepository(central).load().getOllamaBaseUrl();
        return url == null || url.trim().isEmpty() ? local : url.trim();
    }

    /**
     * Says what the port resolved for the three roles of the run, read from the port's view the way the run reads it
     * ({@link BookRunJob.Models#resolved}: the slot's own binding, else its phase's, else the default slot's), and
     * what the run takes from it.
     */
    private static void resolved(OllamaModelPort port, BookRunJob.Models models) {
        ResourceSnapshot view = port.resources();
        Set<String> used = new LinkedHashSet<String>();
        int checkCapacity = 0;
        for (ResearchRole role : Arrays.asList(EvidenceBundleJudge.ROLE, PlanSectionWriter.REWRITE_ROLE,
                SentenceCheck.ROLE)) {
            String slot = role.getSlot().getName();
            SlotBinding binding = BookRunJob.Models.resolved(view, role.getSlot());
            if (binding == null) {
                say("port", role.getId() + ": slot " + slot + " has NO model");
                continue;
            }
            ModelCapacity capacity = view.capacityOf(binding.getSlot()).orElse(null);
            if (role == SentenceCheck.ROLE && capacity != null) {
                checkCapacity = capacity.getMaxConcurrentCalls();
            }
            used.add(binding.getModelLabel());
            say("port", role.getId() + ": slot " + slot
                    + (binding.getSlot().getName().equals(slot) ? "" : " (bound through " + binding.getSlot().getName()
                    + ")") + ", model " + binding.getModelLabel() + ", context " + binding.getContextTokens()
                    + (role.getContextTokens() > 0 ? " (the role needs " + role.getContextTokens() + ")" : "")
                    + ", capacity " + (capacity == null ? "unknown" : capacity.getMaxConcurrentCalls()));
        }
        say("port", "the run: " + models.getCapacity() + " calls at once, bundles sized for "
                + models.getContextTokens() + " tokens, " + BookRunJob.CALL_TIMEOUT.getSeconds() + " s per call");
        if (checkCapacity > 0 && checkCapacity < models.getCapacity()) {
            // the run sends its checks as many at once as the RESEARCH model takes
            say("port", "the model of the sentence check takes " + checkCapacity + " calls at once, the run sends "
                    + models.getCapacity() + ": the rest waits at the port, and a call that waits longer than the "
                    + "port's limit for a place is refused and not made again");
        }
        if (used.size() > 1) {
            say("port", "the roles run on " + used.size() + " models " + used + ": every change between them is a "
                    + "model switch, and without a memory budget for the endpoint the port unloads the model it "
                    + "leaves");
        }
    }

    private static void say(String who, String line) {
        System.out.println("[port " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + " " + who
                + "] " + line);
    }
}
