package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.Passage;
import com.aresstack.askai.research.domain.Sentence;
import com.aresstack.askai.research.domain.SourceCapture;
import com.aresstack.askai.research.domain.basket.BasketReader;
import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.domain.scope.ResearchDeliverable;
import com.aresstack.askai.research.domain.scope.ResearchScopeDraft;
import com.aresstack.askai.research.domain.scope.ScopeFacet;
import com.aresstack.askai.research.domain.scope.SynthesisPolicy;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.knowledge.processing.FilePassageVectorStore;
import com.aresstack.askai.research.knowledge.processing.FileResearchProjectRepository;
import com.aresstack.askai.research.knowledge.processing.ResearchProjectPassageStore;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.sources.ResearchSourceRecord;
import com.aresstack.askai.research.sources.SourceStatus;
import com.aresstack.askai.research.store.ResearchProjectContext;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Test tooling for the book run of the app: the scripted model and the word vectors of {@link BookRunTest} for tests
 * of other packages, a model behind a gate (a run that stays in flight until the test lets it go), and the invented
 * controlled basket written into a workspace by the app's own writers.
 */
public final class ScriptedBookRun {

    /** The title the scripted outline gives the book. */
    public static final String TITLE = "Regenwasser im eigenen Haus";
    /** The question of the scripted outline the invented basket does not answer. */
    public static final String UNANSWERED = BookRunTest.Script.FUNDING;

    /** The length a workspace with a scope states: with it the plan keeps the six answered sections apart. */
    public static final int TARGET_WORDS = 4000;

    private ScriptedBookRun() {
    }

    /** The scripted model of {@link BookRunTest}: profiles, outline, question check, evidence, writer, sentences. */
    public static MainModelChat model() {
        return new BookRunTest.Script();
    }

    /** The word vectors of {@link BookRunTest}. */
    public static EmbeddingPort vectors() {
        return new BookRunTest.WordVectors();
    }

    /** The models of a run on the scripted model: one model for everything, capacity 1, no context known. */
    public static BookRunJob.Models models(MainModelChat model) {
        return new BookRunJob.Models(model, model, model, vectors(), 1, 0);
    }

    /**
     * The scripted model behind a gate: every call waits until the test opens the gate; a call the run aborts
     * ({@link MainModelChat#cancelInFlight()}) comes back failed, as the model port answers an aborted call.
     */
    public static final class Gate implements MainModelChat {
        private final MainModelChat script = model();
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch open = new CountDownLatch(1);
        private volatile boolean aborted;

        /** Waits until the run is in its first model call. */
        public boolean awaitCall(long seconds) throws InterruptedException {
            return entered.await(seconds, TimeUnit.SECONDS);
        }

        /** Lets the calls through from now on. */
        public void open() {
            open.countDown();
        }

        public boolean wasAborted() {
            return aborted;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return held() ? script.complete(messages, temperature, maxOutputTokens) : failed();
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            return held() ? script.completeJson(messages, temperature, maxOutputTokens, schemaJson) : failed();
        }

        private boolean held() {
            entered.countDown();
            try {
                return open.await(30, TimeUnit.SECONDS) && !aborted;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        private static MainModelChatResult failed() {
            return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "call aborted");
        }

        @Override
        public String modelName() {
            return script.modelName();
        }

        @Override
        public void cancelInFlight() {
            aborted = true;
            open.countDown();
        }
    }

    /**
     * Writes the invented controlled basket ({@code book-run/korb-kontrolliert.json}) into a workspace as the app
     * leaves it on disk: every source read and accepted, its passages as one processed capture.
     *
     * @param withScope also writes mission, Weidezaun and a length of {@link #TARGET_WORDS} words into the scope of
     *                  the workspace; {@code false} leaves the scope to the session that owns it
     * @return the passages written
     */
    public static int fillWorkspace(ResearchProjectContext project, boolean withScope) throws IOException {
        BasketStock stock;
        try (Reader in = BasketStock.resource("korb-kontrolliert.json")) {
            stock = BasketStock.korb(in);
        }
        if (withScope) {
            ResearchScopeDraft.Builder scope = ResearchScopeDraft.builder().mission(stock.fence.getMission())
                    .geographicScope(stock.fence.getPlace()).temporalScope(stock.fence.getTime())
                    .deliverable(new ResearchDeliverable(TARGET_WORDS, TARGET_WORDS,
                            ResearchDeliverable.LengthUnit.WORDS, SynthesisPolicy.defaults()));
            int n = 0;
            for (String included : stock.fence.getIncluded()) {
                scope.putFacet(new ScopeFacet("dazu-" + (++n), included, ScopeFacet.Status.CONFIRMED, ""));
            }
            for (String excluded : stock.fence.getExcluded()) {
                scope.addExclusion(excluded);
            }
            project.getScopeDraftStore().save(scope.build());
        }
        int written = 0;
        for (SourceBasket.SourceRef source : stock.basket.getSources()) {
            written += put(project, source, stock.passages(source));
        }
        return written;
    }

    /**
     * Writes one more source into a workspace as the app stores it, read and accepted, its passages as one processed
     * capture: what a follow-up research brings into the basket.
     *
     * @param texts the passages of the source, each with the heading "Abschnitt N"
     */
    public static void addSource(ResearchProjectContext project, String sourceId, String url, String title,
                                 String... texts) throws IOException {
        List<BasketReader.Passage> read = new ArrayList<BasketReader.Passage>();
        for (int i = 0; i < texts.length; i++) {
            read.add(new BasketReader.Passage(sourceId + "-p" + (i + 1), "Abschnitt " + (i + 1), texts[i]));
        }
        put(project, new SourceBasket.SourceRef(sourceId, url, title, ""), read);
    }

    /**
     * Writes one more source into a workspace, read and accepted but not yet split into passages: a source a
     * follow-up research found that the background has not processed when the next run starts.
     */
    public static void addSourceWithoutPassages(ResearchProjectContext project, String sourceId, String url,
                                                String title, String text) throws IOException {
        project.getFileSourceRepository().put(ResearchSourceRecord.builder(sourceId).title(title).url(url)
                .status(SourceStatus.ACCEPTED).fullText(text).checksum("sum-" + sourceId).capturedAt(1L).build());
    }

    private static int put(ResearchProjectContext project, SourceBasket.SourceRef source,
                           List<BasketReader.Passage> read) throws IOException {
        File root = project.getProjectDirectory();
        int written = 0;
        StringBuilder full = new StringBuilder();
        for (BasketReader.Passage passage : read) {
            full.append(passage.getText()).append("\n\n");
        }
        project.getFileSourceRepository().put(ResearchSourceRecord.builder(source.getSourceId())
                .title(source.getTitle()).url(source.getUrl()).status(SourceStatus.ACCEPTED)
                .fullText(full.toString()).checksum("sum-" + source.getSourceId()).capturedAt(1L).build());
        String captureId = "cap-" + source.getSourceId();
        List<SourceCapture.StructuralBlock> blocks = new ArrayList<SourceCapture.StructuralBlock>();
        List<Sentence> sentences = new ArrayList<Sentence>();
        List<Passage> passages = new ArrayList<Passage>();
        Map<String, EmbeddingPort.EmbeddingVector> vectors =
                new LinkedHashMap<String, EmbeddingPort.EmbeddingVector>();
        for (int i = 0; i < read.size(); i++) {
            BasketReader.Passage passage = read.get(i);
            blocks.add(new SourceCapture.StructuralBlock("b" + i, SourceCapture.BlockKind.PARAGRAPH,
                    passage.getHeading(), passage.getText()));
            sentences.add(new Sentence(captureId + "#s" + i, captureId, "b" + i, 0, passage.getText()));
            passages.add(new Passage(passage.getPassageId(), captureId, Arrays.asList(captureId + "#s" + i),
                    passage.getHeading(), passage.getText(), "fp-test", "seg-v1", "de"));
            vectors.put(passage.getPassageId(), new EmbeddingPort.EmbeddingVector("test", "fp-test",
                    new float[]{0.1f, i}));
            written++;
        }
        SourceCapture capture = new SourceCapture(captureId, source.getSourceId(), source.getUrl(), 1L,
                "sum-" + captureId, source.getTitle(), "", blocks);
        new ResearchProjectPassageStore(new FileResearchProjectRepository(root), project.getProjectId(),
                new FilePassageVectorStore(root)).store(capture, sentences, passages, vectors);
        return written;
    }
}
