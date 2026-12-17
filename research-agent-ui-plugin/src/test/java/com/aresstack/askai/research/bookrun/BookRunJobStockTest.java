package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.agent.model.embedding.EmbeddingEndpointDescriptor;
import com.aresstack.askai.research.knowledge.processing.embedding.HttpEmbeddingPortAdapter;
import com.aresstack.askai.research.knowledge.processing.embedding.UrlConnectionEmbeddingHttpTransport;
import com.aresstack.askai.research.planwriter.OllamaStockChat;
import com.aresstack.askai.research.planwriter.OpenAiStockChat;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.store.ResearchProjectContext;
import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The book run of the app ({@link BookRunJob}) on a real workspace with real models: the same job the chat command
 * {@code /start-book-run} starts, fed by the workspace as the app stored it ({@link WorkspaceBasket}) and writing
 * {@code book-run/} into it. Run it on a COPY of a workspace. Options ({@code -Daskai.stock.job.*}):
 * {@code workspace} (the project folder; without it the test is skipped), {@code projekt} (the project id; empty skips
 * the id check), {@code sprache} (empty takes the language of the passages), {@code url}, {@code model},
 * {@code writerModel}, {@code checkModel}, {@code einbettung}, {@code numCtx}, {@code kapazitaet},
 * {@code timeoutSekunden}, {@code stunden} (how long the test waits, default 6), {@code rangJeHost} (true, as the
 * app: one tier per host in the run, a self-interested page in the third; false: the tier of each source's kind
 * alone, as before A17), {@code guteStufe} (empty keeps the app's stop rule; 1 lets the tier clause of the stop rule
 * of the evidence check be met only by a first-tier source, to measure that rule) and {@code api=openai} with
 * {@code apiUrl} / {@code apiKeyEnv} as in {@link BookRunStockTest}.
 *
 * <p>A replay of the writing step of a stored run (job B9): {@code belegModell} gives the identity of the model the
 * app had bound to the research slot ({@code modellKennung} of {@code book-run/belegurteile.json}) and
 * {@code forschungsName} the name the research model had in that run ({@code lauf.modell} of {@code ergebnis.json},
 * such as {@code slot phase.research.evidence}); with both, the run keeps the stored outline, questions, verdicts and
 * source profiles and only plans and writes anew. The writer's options of such a replay: {@code woerterJeAufruf}
 * (the word target of a call), {@code passagenJeAufruf}, {@code antwortTokens}, {@code zielFaktor} (the factor the
 * target is asked with in the prompt) and {@code auffuellen} ({@code aus}, {@code passagen} or {@code kernpunkte}:
 * the top-up of a part that stayed short, with its focus) with {@code neuePassagen} (the direct evidence no call was
 * given that one top-up may add); empty keeps the app's setting.</p>
 */
public class BookRunJobStockTest {

    private static final String P = "askai.stock.job.";

    @Test
    public void run() throws Exception {
        String workspace = System.getProperty(P + "workspace", "");
        Assume.assumeTrue("book run of the app skipped (no -D" + P + "workspace)", !workspace.isEmpty());
        File folder = new File(workspace);
        assertTrue("the workspace folder exists: " + folder, folder.isDirectory());
        String url = System.getProperty(P + "url", "http://127.0.0.1:11434");
        String model = System.getProperty(P + "model", "gemma4:12b");
        int numCtx = Integer.getInteger(P + "numCtx", 16384);
        int timeout = Integer.getInteger(P + "timeoutSekunden", 900) * 1000;
        String api = System.getProperty(P + "api", "ollama");
        String apiUrl = System.getProperty(P + "apiUrl", "https://openrouter.ai/api/v1");
        String apiKeyEnv = System.getProperty(P + "apiKeyEnv", "OPENROUTER");
        Assume.assumeTrue("book run of the app skipped (no key in the environment variable " + apiKeyEnv + ")",
                !"openai".equals(api) || (System.getenv(apiKeyEnv) != null && !System.getenv(apiKeyEnv).isEmpty()));
        java.util.function.Function<String, MainModelChat> chat = name -> "openai".equals(api)
                ? (MainModelChat) new OpenAiStockChat(apiUrl, System.getenv(apiKeyEnv), name, timeout)
                : new OllamaStockChat(url, name, numCtx, false, timeout);
        MainModelChat research = chat.apply(model);
        String writerModel = System.getProperty(P + "writerModel", model);
        MainModelChat writer = writerModel.equals(model) ? research : chat.apply(writerModel);
        String checkModel = System.getProperty(P + "checkModel", model);
        MainModelChat check = checkModel.equals(model) ? research : chat.apply(checkModel);
        HttpEmbeddingPortAdapter embeddings = new HttpEmbeddingPortAdapter(new EmbeddingEndpointDescriptor(
                System.getProperty(P + "einbettung", "bge-m3"), url, "/api/embed",
                Integer.getInteger(P + "einbettungDimension", 1024), "none", "", timeout),
                new UrlConnectionEmbeddingHttpTransport(timeout));
        String researchName = System.getProperty(P + "forschungsName", "").trim();
        if (!researchName.isEmpty()) {
            research = named(research, researchName);
        }
        BookRunJob.Models models = new BookRunJob.Models(research, writer, check, embeddings,
                Integer.getInteger(P + "kapazitaet", 1), numCtx, System.getProperty(P + "belegModell", "").trim());
        java.util.function.UnaryOperator<com.aresstack.askai.research.planwriter.PlanSectionWriter.Options> arm =
                writerArm();

        ResearchProjectContext project = ResearchProjectContext.open(System.getProperty(P + "projekt", ""), folder);
        final CountDownLatch done = new CountDownLatch(1);
        final AtomicReference<BookRunJob.Outcome> outcome = new AtomicReference<BookRunJob.Outcome>();
        boolean hostTiers = Boolean.parseBoolean(System.getProperty(P + "rangJeHost", "true"));
        String goodTier = System.getProperty(P + "guteStufe", "").trim();
        BookRunJob job = new BookRunJob(null, line -> say("log", line))
                .tuning(settings -> {
                    BookRun.Settings tuned = settings.withHostTiers(hostTiers).withWriter(arm);
                    say("schreiber", describe(tuned.getWriter()));
                    return goodTier.isEmpty() ? tuned : tuned.withEvidenceRounds(new EvidenceRounds(
                            EvidenceRounds.DEFAULT_MAX_CALLS, EvidenceRounds.DEFAULT_MIN_DIRECT,
                            EvidenceRounds.DEFAULT_MIN_SOURCES, Integer.parseInt(goodTier)));
                });
        String refusal = job.start(project, System.getProperty(P + "sprache", ""), models, new BookRunJob.Listener() {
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
    }

    /** The writer's options of the replay as the properties give them; an empty property keeps the app's. */
    static java.util.function.UnaryOperator<com.aresstack.askai.research.planwriter.PlanSectionWriter.Options>
            writerArm() {
        String words = System.getProperty(P + "woerterJeAufruf", "").trim();
        String passages = System.getProperty(P + "passagenJeAufruf", "").trim();
        String tokens = System.getProperty(P + "antwortTokens", "").trim();
        String factor = System.getProperty(P + "zielFaktor", "").trim();
        String topUp = System.getProperty(P + "auffuellen", "").trim();
        int newPassages = Integer.getInteger(P + "neuePassagen", 0);
        return options -> {
            com.aresstack.askai.research.planwriter.PlanSectionWriter.Options out = options;
            if (!words.isEmpty()) {
                out = out.withWordsPerCall(Integer.parseInt(words));
            }
            if (!passages.isEmpty()) {
                out = out.withPassagesPerCall(Integer.parseInt(passages));
            }
            if (!tokens.isEmpty()) {
                out = out.withAnswerTokens(Integer.parseInt(tokens));
            }
            if (!factor.isEmpty()) {
                out = out.withAskFactor(Double.parseDouble(factor));
            }
            if (!topUp.isEmpty()) {
                out = out.withTopUp("aus".equals(topUp)
                        ? com.aresstack.askai.research.runtime.writer.TopUpCriteria.off()
                        : new com.aresstack.askai.research.runtime.writer.TopUpCriteria(
                        com.aresstack.askai.research.runtime.writer.TopUpCriteria.DEFAULT_MIN_SHARE,
                        com.aresstack.askai.research.runtime.writer.TopUpCriteria.DEFAULT_MAX_CALLS,
                        "kernpunkte".equals(topUp)
                                ? com.aresstack.askai.research.runtime.writer.TopUpCriteria.Focus.KEY_POINTS
                                : com.aresstack.askai.research.runtime.writer.TopUpCriteria.Focus.UNCITED_PASSAGES,
                        newPassages));
            }
            return out;
        };
    }

    static String describe(com.aresstack.askai.research.planwriter.PlanSectionWriter.Options o) {
        com.aresstack.askai.research.runtime.writer.TopUpCriteria t = o.getTopUp();
        return "words per call " + o.getWordsPerCall() + ", passages per call " + o.getPassagesPerCall()
                + ", answer tokens " + o.getAnswerTokens() + ", ask factor " + o.getAskFactor() + ", top-up "
                + (o.isTopUp() ? t.getFocus() + " below " + t.getMinShare() + " up to " + t.getMaxCalls() + ", "
                + t.getNewPassages() + " new passages each" : "off");
    }

    /** The chat under the name the stored run gave its model, so a replay keeps that run's outline. */
    private static MainModelChat named(MainModelChat chat, String name) {
        return new MainModelChat() {
            @Override
            public com.aresstack.askai.research.runtime.team.MainModelChatResult complete(
                    java.util.List<com.aresstack.askai.research.runtime.team.ChatMessage> messages, double temperature,
                    int maxOutputTokens) {
                return chat.complete(messages, temperature, maxOutputTokens);
            }

            @Override
            public com.aresstack.askai.research.runtime.team.MainModelChatResult completeJson(
                    java.util.List<com.aresstack.askai.research.runtime.team.ChatMessage> messages, double temperature,
                    int maxOutputTokens, String schemaJson) {
                return chat.completeJson(messages, temperature, maxOutputTokens, schemaJson);
            }

            @Override
            public int contextTokens() {
                return chat.contextTokens();
            }

            @Override
            public String modelName() {
                return name;
            }

            @Override
            public void cancelInFlight() {
                chat.cancelInFlight();
            }
        };
    }

    private static void say(String who, String line) {
        System.out.println("[job " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + " " + who + "] "
                + line);
    }
}
