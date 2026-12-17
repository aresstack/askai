package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.agent.model.embedding.EmbeddingEndpointDescriptor;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.knowledge.processing.embedding.HttpEmbeddingPortAdapter;
import com.aresstack.askai.research.knowledge.processing.embedding.UrlConnectionEmbeddingHttpTransport;
import com.aresstack.askai.research.planwriter.OllamaStockChat;
import com.aresstack.askai.research.planwriter.OpenAiStockChat;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.runtime.sourcerating.SourceRater;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.google.gson.JsonObject;
import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;

/**
 * Phase 4 headless on a real model (Ollama), outside CI; skipped without {@code -Daskai.stock.book.model}.
 * <pre>
 * ./gradlew :research-agent-ui-plugin:componentStockTest --tests '*BookRunStockTest*' \
 *   -Daskai.stock.book.model=gemma4:12b -Daskai.stock.book.out=&lt;folder&gt;
 * </pre>
 * Input, one of: {@code korb} (a test basket file; without it the invented controlled basket of the repository,
 * {@code book-run/korb-kontrolliert.json}) or {@code korpus} ({@code replay-corpus.json} of 17 Nov, every source in
 * the basket, the mission as the book idea). Settings: {@code url} (http://127.0.0.1:11434), {@code model},
 * {@code writerModel} and {@code checkModel} (default {@code model}, so nothing switches; {@code checkModel=aus}: no
 * sentence check), {@code einbettung} (bge-m3) with {@code einbettungDimension} (1024, the dimension of bge-m3),
 * {@code gruppenAbstand} (the setting of the topic analysis), {@code numCtx} (16384, also the context the bundles are
 * sized for), {@code think} (false), {@code timeoutSekunden} (900), {@code zielWoerter} (the basket's),
 * {@code kapazitaet} (1: the concurrent calls the model takes; more only where the endpoint runs them, as Ollama with
 * {@code OLLAMA_NUM_PARALLEL} or a cloud service), {@code auffuellen} (false),
 * {@code auftrag} (false; true: led by the mission, the outline with its questions from mission and fence alone, no
 * clustering and no questions from groups, so the cost follows the book's length and not the basket's size) with
 * {@code belegAufrufe} (2, the app's {@link BookRunJob#EVIDENCE_CALLS}: the calls of the evidence check per question
 * over the passages nearest to it), {@code runden} (true, as the app: a question still short of what the rule asks
 * reads one more call per round, {@link EvidenceRounds}; false: the first reading only) with {@code rundenDeckel} (6:
 * the calls of a question at most), {@code rundenBelege} (6: direct evidence texts the rule asks), {@code rundenQuellen}
 * (3: their sources) and {@code rundenStufe} (2: the tier one of those sources must have or better),
 * {@code quellenrang} (true: in a run led by the mission the nearest half of what the first calls read stays in its
 * place and every further host gets one seat behind it, the better kind of source first; false: by nearness alone),
 * {@code doppelte}
 * (true: the later of two sentences that say the same from one passage is taken out of the written book; false: the
 * book stays as the writer left it) and {@code veraltet} (true: a passage that announces a date before the day of the
 * run as coming is left out of the evidence check and counted in the report; false: every passage is a candidate).
 * {@code verlangtMin} and {@code verlangtMax} (0: both are {@code zielWoerter}) give the length the mission asks for
 * as a range; the report states it, the plan keeps {@code zielWoerter}.
 * {@code api=openai} sends the chat calls to an OpenAI-compatible API instead of Ollama ({@code apiUrl}, default
 * OpenRouter; the key from the environment variable named by {@code apiKeyEnv}, default {@code OPENROUTER};
 * {@code model} is then the API's model id and {@code numCtx} only sizes the bundles); the embeddings stay on
 * {@code url}. Output in {@code out}: {@code fragen.json}, {@code fragen.md},
 * {@code ergebnis.json}, {@code buch.md}, {@code bericht.txt}. Nothing of a stock goes into the repository.
 * <p>
 * The defaults are not the settings of the app's run ({@link BookRunJob}), so a run with default flags cannot be
 * read against a book of the app. The app is always led by the mission ({@code auftrag=true}), sizes the bundles of
 * the evidence check from the context its model port reports ({@code numCtx=} the {@code lauf.kontextTokens} of the
 * app's {@code ergebnis.json}), plans for the upper end of the length the mission asks for and reports the range
 * ({@code zielWoerter=} the upper bound, {@code verlangtMin=} the lower one). {@code bericht.txt} of both states the
 * mode, the calls of the evidence check and that context under "Einstellungen des Laufs". One difference no flag
 * removes: the app makes a call again that its model service did not answer (twice, after 10 s and 45 s; an empty
 * answer once) and never one that timed out; the chat of this harness repeats nothing on Ollama, and with
 * {@code api=openai} up to four times on 429, 5xx and any exception, time-outs included. So failed calls, work
 * without a result and lost sections of the two are not like for like.
 */
public class BookRunStockTest {

    private static final String P = "askai.stock.book.";

    /**
     * The settings with the range the flags give: a bound that is not given (0) is the target of the run, as the
     * class comment says, not the other bound.
     */
    static BookRun.Settings requested(BookRun.Settings settings, int min, int max) {
        if (min <= 0 && max <= 0) {
            return settings;
        }
        return settings.withRequestedWords(min > 0 ? min : settings.getTargetWords(),
                max > 0 ? max : settings.getTargetWords());
    }

    /**
     * Needs no model. The second book replayed with {@code zielWoerter=9000} and {@code verlangtMin=6000} alone gave
     * the range 6,000 to 6,000: the report said "Verlangt: 6.000 Wörter" for a plan of 9,000.
     */
    @Test
    public void oneBoundAloneLeavesTheOtherAtTheTarget() {
        BookRun.Settings settings = new BookRun.Settings("de", 9000, 0, 1, null, null, null, null);
        BookRun.Settings lower = requested(settings, 6000, 0);
        org.junit.Assert.assertEquals(6000, lower.getRequestedMinWords());
        org.junit.Assert.assertEquals(9000, lower.getRequestedMaxWords());
        BookRun.Settings upper = requested(settings, 0, 12000);
        org.junit.Assert.assertEquals(9000, upper.getRequestedMinWords());
        org.junit.Assert.assertEquals(12000, upper.getRequestedMaxWords());
        BookRun.Settings both = requested(settings, 6000, 9000);
        org.junit.Assert.assertEquals(6000, both.getRequestedMinWords());
        org.junit.Assert.assertEquals(9000, both.getRequestedMaxWords());
        BookRun.Settings none = requested(settings, 0, 0);
        org.junit.Assert.assertEquals(9000, none.getRequestedMinWords());
        org.junit.Assert.assertEquals(9000, none.getRequestedMaxWords());
    }

    /** The rounds of the evidence check: the flags, else what the app's run makes ({@link EvidenceRounds}). */
    static EvidenceRounds evidenceRounds() {
        if (!Boolean.parseBoolean(System.getProperty(P + "runden", "true"))) {
            return EvidenceRounds.none();
        }
        return new EvidenceRounds(Integer.getInteger(P + "rundenDeckel", EvidenceRounds.DEFAULT_MAX_CALLS),
                Integer.getInteger(P + "rundenBelege", EvidenceRounds.DEFAULT_MIN_DIRECT),
                Integer.getInteger(P + "rundenQuellen", EvidenceRounds.DEFAULT_MIN_SOURCES),
                Integer.getInteger(P + "rundenStufe", EvidenceRounds.DEFAULT_GOOD_TIER));
    }

    /** The calls of the evidence check per question: the flag, else what the app's run makes. */
    static int evidenceCalls() {
        return Integer.getInteger(P + "belegAufrufe", BookRunJob.EVIDENCE_CALLS);
    }

    /**
     * Needs no model. With the default of 1 a run of the harness read half the passages per question the app
     * reads, and its book was shorter for that alone.
     */
    @Test
    public void withoutAFlagTheEvidenceCheckMakesAsManyCallsPerQuestionAsTheApp() {
        Assume.assumeTrue("the flag is set for this run", System.getProperty(P + "belegAufrufe") == null);
        org.junit.Assert.assertEquals(BookRunJob.EVIDENCE_CALLS, evidenceCalls());
        org.junit.Assert.assertEquals(2, evidenceCalls());
    }

    @Test
    public void run() throws Exception {
        String model = System.getProperty(P + "model", "");
        Assume.assumeTrue("book run skipped (no -D" + P + "model)", !model.isEmpty());
        String url = System.getProperty(P + "url", "http://127.0.0.1:11434");
        int numCtx = Integer.getInteger(P + "numCtx", 16384);
        Boolean think = Boolean.valueOf(System.getProperty(P + "think", "false"));
        int timeout = Integer.getInteger(P + "timeoutSekunden", 900) * 1000;
        File out = new File(System.getProperty(P + "out", "build/book-run"));

        BasketStock stock;
        String korpus = System.getProperty(P + "korpus", "");
        if (!korpus.isEmpty()) {
            try (Reader corpus = Files.newBufferedReader(new File(korpus).toPath(), StandardCharsets.UTF_8)) {
                stock = BasketStock.of1711(corpus, Integer.getInteger(P + "zielWoerter", 0));
            }
        } else {
            String korb = System.getProperty(P + "korb", "");
            try (Reader in = korb.isEmpty() ? BasketStock.resource("korb-kontrolliert.json")
                    : Files.newBufferedReader(new File(korb).toPath(), StandardCharsets.UTF_8)) {
                stock = BasketStock.korb(in);
            }
            stock.targetWords = Integer.getInteger(P + "zielWoerter", stock.targetWords);
        }

        // the chat models on Ollama, or behind an OpenAI-compatible API (the key from the environment, never logged)
        String api = System.getProperty(P + "api", "ollama");
        String apiUrl = System.getProperty(P + "apiUrl", "https://openrouter.ai/api/v1");
        String apiKeyEnv = System.getProperty(P + "apiKeyEnv", "OPENROUTER");
        java.util.function.Function<String, MainModelChat> chat = name -> "openai".equals(api)
                ? (MainModelChat) new OpenAiStockChat(apiUrl, System.getenv(apiKeyEnv), name, timeout)
                : new OllamaStockChat(url, name, numCtx, think, timeout);
        Assume.assumeTrue("book run skipped (no key in the environment variable " + apiKeyEnv + ")",
                !"openai".equals(api) || (System.getenv(apiKeyEnv) != null && !System.getenv(apiKeyEnv).isEmpty()));
        MainModelChat research = chat.apply(model);
        String writerModel = System.getProperty(P + "writerModel", model);
        MainModelChat writer = writerModel.equals(model) ? research : chat.apply(writerModel);
        String checkModel = System.getProperty(P + "checkModel", model);
        MainModelChat check = "aus".equals(checkModel) ? null : checkModel.equals(model) ? research
                : checkModel.equals(writerModel) ? writer : chat.apply(checkModel);
        String embedModel = System.getProperty(P + "einbettung", "bge-m3");
        HttpEmbeddingPortAdapter embeddings = new HttpEmbeddingPortAdapter(new EmbeddingEndpointDescriptor(embedModel,
                url, "/api/embed", Integer.getInteger(P + "einbettungDimension", 1024), "none", "", timeout),
                new UrlConnectionEmbeddingHttpTransport(timeout));

        BookRun.Settings settings = new BookRun.Settings(stock.language, stock.targetWords,
                Double.parseDouble(System.getProperty(P + "gruppenAbstand", "0")),
                Integer.getInteger(P + "kapazitaet", 1), SourceRater.Options.defaults(),
                StockQuestions.Options.defaults().withContextTokens(numCtx),
                EvidenceBundleJudge.Options.defaults().withContextTokens(numCtx),
                PlanSectionWriter.Options.defaults().withLanguage(stock.language)
                        .withTopUp(Boolean.parseBoolean(System.getProperty(P + "auffuellen", "false"))))
                .withMissionLed(Boolean.parseBoolean(System.getProperty(P + "auftrag", "false")))
                .withEvidenceCalls(evidenceCalls())
                .withEvidenceRounds(evidenceRounds())
                .withSourceTiers(Boolean.parseBoolean(System.getProperty(P + "quellenrang", "true")))
                .withHostTiers(Boolean.parseBoolean(System.getProperty(P + "rangJeHost", "true")))
                .withDuplicatesDropped(Boolean.parseBoolean(System.getProperty(P + "doppelte", "true")))
                .withStaleDropped(Boolean.parseBoolean(System.getProperty(P + "veraltet", "true")));
        settings = requested(settings, Integer.getInteger(P + "verlangtMin", 0),
                Integer.getInteger(P + "verlangtMax", 0));

        System.out.println("[book] " + stock.title + ": " + stock.basket.getSources().size() + " sources, "
                + stock.passageCount() + " passages, model " + model + ", embeddings " + embedModel);
        BookRun bookRun = new BookRun(research, writer, check, embeddings, settings, Clock.systemUTC(),
                line -> System.out.println("[book " + java.time.LocalTime.now().withNano(0) + "] " + line));
        JsonObject run = new JsonObject();
        run.addProperty("api", "openai".equals(api) ? apiUrl : url);
        run.addProperty("kapazitaet", Integer.getInteger(P + "kapazitaet", 1));
        run.addProperty("modell", model);
        run.addProperty("schreibModell", writerModel);
        run.addProperty("pruefModell", checkModel);
        run.addProperty("einbettung", embedModel);
        run.addProperty("numCtx", numCtx);
        run.addProperty("zielWoerter", stock.targetWords);
        run.addProperty("verlangtMinWoerter", settings.getRequestedMinWords());
        run.addProperty("verlangtMaxWoerter", settings.getRequestedMaxWords());
        run.addProperty("auftragsgefuehrt", settings.isMissionLed());
        run.addProperty("belegAufrufe", settings.getEvidenceCalls());
        run.add("belegRegel", BookRunJob.evidenceRule(settings));
        run.addProperty("quellenrang", settings.isSourceTiers());
        run.addProperty("rangJeHost", settings.isHostTiers());
        run.addProperty("doppelteEntfernen", settings.isDuplicatesDropped());
        run.addProperty("veralteteAuslassen", settings.isStaleDropped());
        // the opening is written before the writing starts: a long run that breaks later keeps its questions
        BookRun.Opening opening = bookRun.open(stock.fence, stock.basket, stock);
        stock.writeOpening(opening, out, run);
        BookRun.Result result = bookRun.write(opening);
        JsonObject json = stock.write(result, out, run, settings);
        System.out.println("[book] questions " + json.get("fragenAbdeckung") + ", calls " + json.get("aufrufe")
                + ", tokens " + json.get("tokens") + ", seconds " + json.get("sekunden") + ", model switches "
                + json.get("modellwechsel") + (json.has("klassen") ? ", classes " + json.get("klassen") : ""));
        System.out.println("[book] written to " + out.getAbsolutePath());
    }
}
