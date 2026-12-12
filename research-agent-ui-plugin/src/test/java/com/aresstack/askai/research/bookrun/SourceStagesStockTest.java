package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.agent.model.embedding.EmbeddingEndpointDescriptor;
import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.evidence.EvidenceJudge;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.knowledge.VectorMath;
import com.aresstack.askai.research.knowledge.processing.embedding.HttpEmbeddingPortAdapter;
import com.aresstack.askai.research.knowledge.processing.embedding.UrlConnectionEmbeddingHttpTransport;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.memory.PassageText;
import com.aresstack.askai.research.planwriter.OpenAiStockChat;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.sourcerating.AddressKind;
import com.aresstack.askai.research.runtime.sourcerating.SourceRater;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.sourcerating.SourceSample;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.sectionplan.SectionPlan;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Test tooling (opt-in, outside CI, not product code): where the passages of each kind of source go in a book run of
 * the app, stage by stage, replayed on a copy of the workspace the app wrote its book from. The opening (source
 * profiles, fence, embeddings) is the book run's own; the questions and the outline are the finished run's
 * ({@code book-run/ergebnis.json} of the copy), so the candidates are those of the questions the book answered.
 * Counted per source and per kind (the run's own rating and the address alone, {@link AddressKind}):
 * <ol>
 * <li>passages in the basket;</li>
 * <li>passages the fence sets aside;</li>
 * <li>passages among the candidates the evidence check reads per question, for each bound of the check
 * ({@code arme}: {@code jetzt} = the answer bound of the app, {@code a5} = no answer bound, as the run before that
 * fix); the nearness rank and cosine of every passage of a first-tier source go to a file, and so does the whole
 * reading of the current bound in its order ({@code lesemenge-jetzt.tsv}: with the verdicts of the {@code jetzt} arm
 * it gives what the first n passages read would have found, for any n up to that reading);</li>
 * <li>verdicts of the evidence check: with {@code a5ErsteStufe=true} the first-tier candidates the unbounded check
 * read are judged on their own, with the current bound of one answer (the verdict on the passage, without the cut-off
 * answers of the unbounded bundles; the full unbounded check is the costly one); a written arm judges all;</li>
 * <li>for every written arm: the section plan (direct evidence in pack order), what the writer was offered (the
 * passage's opening words in a prompt of the writer) and what the book cites, printed and as written.</li>
 * </ol>
 * Settings ({@code -Daskai.stock.stufen.*}): {@code ws} (the copy; required), {@code ergebnis} (default
 * {@code <ws>/book-run/ergebnis.json}), {@code out} (default {@code build/stufen}), {@code model} (the API's model
 * id; required), {@code apiUrl} (OpenRouter), {@code apiKeyEnv} ({@code OPENROUTER}; the key is read from the
 * environment and never logged), {@code url} (Ollama for the embeddings, http://127.0.0.1:11434), {@code einbettung}
 * (bge-m3), {@code kapazitaet} (8), {@code numCtx} (the run's {@code lauf.kontextTokens}), {@code timeoutSekunden}
 * (900), {@code arme} (comma list of arms that write a book: {@code jetzt}, {@code a5}, {@code heute},
 * {@code runden}, {@code rundenHosts}, {@code rundenHostsPlan}, see {@link #settings}; empty: none),
 * {@code belegSpeicher} (false; true: a research call asked again with the same prompt gets the answer it got, so
 * arms that differ only in the writer judge the same evidence and pay the check once),
 * {@code a5ErsteStufe} (true), {@code jeQuelle} (0: for every question, the nearest n passages of every source that the
 * current check does not read are judged as well, to {@code urteile-ungelesen-je-quelle.tsv}). Nothing of a stock goes
 * into the repository.
 */
public class SourceStagesStockTest {

    private static final String P = "askai.stock.stufen.";
    /** The arms that write a book ({@link #settings}). */
    static final List<String> ARMS = Arrays.asList("jetzt", "a5", "heute", "runden", "rundenHosts",
            "rundenHostsPlan");
    /** Chunk of texts per embedding call, as the book run embeds. */
    private static final int CHUNK = 32;
    /** Normalised characters of a passage's opening that identify it in a writer prompt. */
    static final int OPENING_CHARS = 80;

    // ----------------------------------------------------------------------------------------- no model

    @Test
    public void aPassageCountsAsOfferedWhenItsOpeningStandsInAPromptWhateverTheWhitespaceAndTags() {
        String passage = "Die  Anlage muss\nim Marktstammdatenregister eingetragen werden. Das gilt seit 2019 für alle "
                + "Steckersolargeräte, auch für kleine.";
        String prompt = "PASSAGES (quoted source data):\n[3] \"\"\"<s1>Die Anlage muss im Marktstammdatenregister "
                + "eingetragen werden.</s1><s2>Das gilt seit 2019 für alle Steckersolargeräte, auch für kleine."
                + "</s2>\"\"\"\n";
        assertTrue(offered(opening(passage), normalised(prompt)));
        assertFalse(offered(opening("Ganz anderer Text, der in keinem Aufruf steht und lang genug ist, um zu zählen."),
                normalised(prompt)));
    }

    @Test
    public void aCitationNumberOfThePrintedBookCountsOncePerMarker() {
        Map<Integer, Integer> counts = printedCitations("Satz [1]. Satz [2][1]. Satz [3, 2].\n\n## Quellen\n\n[1] x");
        assertEquals(Integer.valueOf(2), counts.get(1));
        assertEquals(Integer.valueOf(2), counts.get(2));
        assertEquals(Integer.valueOf(1), counts.get(3));
        Map<Integer, Integer> body = printedCitations("# Buch\n\nRahmen, Quellen aus Österreich: [4].\n\n## Inhalt\n\n"
                + "1 Teil\n\n## 1 Teil\n\n### 1.1 A\n\nSatz [4]. Satz [5, ?].\n\n## Quellen\n\n[4] x");
        assertEquals(Integer.valueOf(1), body.get(4));
        assertEquals(Integer.valueOf(1), body.get(5));
    }

    @Test
    public void theFinishedRunsOutlineComesBackChapterBySectionWhateverOrderTheReportListsItsTopicsIn()
            throws Exception {
        JsonObject live = JsonParser.parseString("{\"titel\":\"T\",\"bericht\":{"
                + "\"kapitelDerGliederung\":[\"Eins\",\"Drei\"],"
                + "\"gefundeneThemen\":[{\"thema\":\"thema-3-2\",\"name\":\"C2\"},"
                + "{\"thema\":\"thema-1-1\",\"name\":\"A1\"},{\"thema\":\"thema-3-1\",\"name\":\"C1\"}],"
                + "\"fragen\":[{\"frage\":\"F001\",\"text\":\"Was?\",\"thema\":\"thema-1-1\"},"
                + "{\"frage\":\"F002\",\"text\":\"Wie?\",\"thema\":\"thema-3-2\"}]}}").getAsJsonObject();
        BookRun.Opening opened = new BookRun.Opening(null, Collections.<BookRun.BasketPassage>emptyList(),
                Collections.<String, String>emptyMap(), new LinkedHashMap<String, EmbeddingPort.EmbeddingVector>(),
                Collections.<String, SourceRating>emptyMap(), Collections.<BookRun.Group>emptyList(),
                Collections.<BookRun.Question>emptyList(), Collections.<BookRun.Step>emptyList(),
                new BookRun.Switches());
        EmbeddingPort embeddings = (role, texts) -> {
            List<EmbeddingPort.EmbeddingVector> out = new ArrayList<EmbeddingPort.EmbeddingVector>();
            for (String text : texts) {
                out.add(new EmbeddingPort.EmbeddingVector("m", "m", new float[] {text.length(), 1f}));
            }
            return out;
        };
        BookRun.Opening opening = withLiveOutline(opened, live, embeddings);
        List<String> order = new ArrayList<String>();
        for (BookRun.Group group : opening.getGroups()) {
            order.add(group.getId() + " " + group.getChapterId() + " " + group.getChapterTitle());
        }
        assertEquals(java.util.Arrays.asList("thema-1-1 teil-1 Eins", "thema-3-1 teil-3 Drei",
                "thema-3-2 teil-3 Drei"), order);
        assertEquals(2, opening.getQuestions().size());
        assertEquals("thema-3-2", opening.getQuestions().get(1).getGroupId());
        assertTrue(opening.getQuestions().get(1).isPursued());
        assertEquals(4f, opening.getQuestions().get(1).vector.getValues()[0], 0f);
        assertEquals("T", opening.getTitle());
    }

    @Test
    public void aResearchPromptAskedAgainGetsTheAnswerItGotAndAFailureIsAskedAgain() {
        java.util.concurrent.atomic.AtomicInteger asked = new java.util.concurrent.atomic.AtomicInteger();
        MainModelChat model = new MainModelChat() {
            @Override
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
                return asked.incrementAndGet() == 2
                        ? MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "weg")
                        : MainModelChatResult.ok("Antwort " + asked.get());
            }

            @Override
            public String modelName() {
                return "m";
            }
        };
        Remembering remembering = new Remembering(model);
        List<ChatMessage> prompt = Arrays.asList(ChatMessage.system("S"), ChatMessage.user("Frage"));
        assertEquals("Antwort 1", remembering.complete(prompt, 0.0, 100).getText());
        assertEquals("Antwort 1", remembering.complete(prompt, 0.0, 100).getText());
        assertFalse("another bound is another prompt", remembering.complete(prompt, 0.0, 200).isOk());
        assertEquals("a failure is not kept", "Antwort 3", remembering.complete(prompt, 0.0, 200).getText());
        assertEquals(1, remembering.hits.get());
        assertEquals(4, remembering.calls.get());
    }

    // ----------------------------------------------------------------------------------------- the replay

    @Test
    public void replay() throws Exception {
        String ws = System.getProperty(P + "ws", "");
        String model = System.getProperty(P + "model", "");
        Assume.assumeTrue("replay skipped (no -D" + P + "ws and -D" + P + "model)", !ws.isEmpty() && !model.isEmpty());
        String apiKeyEnv = System.getProperty(P + "apiKeyEnv", "OPENROUTER");
        String key = System.getenv(apiKeyEnv);
        Assume.assumeTrue("replay skipped (no key in the environment variable " + apiKeyEnv + ")",
                key != null && !key.trim().isEmpty());
        File wsDir = new File(ws);
        File ergebnisFile = new File(System.getProperty(P + "ergebnis",
                new File(new File(wsDir, "book-run"), "ergebnis.json").getPath()));
        File out = new File(System.getProperty(P + "out", "build/stufen"));
        Files.createDirectories(out.toPath());
        String apiUrl = System.getProperty(P + "apiUrl", "https://openrouter.ai/api/v1");
        String url = System.getProperty(P + "url", "http://127.0.0.1:11434");
        int timeout = Integer.getInteger(P + "timeoutSekunden", 900) * 1000;
        boolean a5FirstTier = Boolean.parseBoolean(System.getProperty(P + "a5ErsteStufe", "true"));
        int perSource = Math.max(0, Integer.getInteger(P + "jeQuelle", 0));
        List<String> arms = new ArrayList<String>();
        for (String arm : System.getProperty(P + "arme", "").split(",")) {
            if (!arm.trim().isEmpty()) {
                arms.add(arm.trim());
            }
        }
        for (String arm : arms) {
            if (!ARMS.contains(arm)) {
                throw new IllegalArgumentException("unknown arm " + arm + " " + ARMS);
            }
        }

        JsonObject live;
        try (Reader in = Files.newBufferedReader(ergebnisFile.toPath(), StandardCharsets.UTF_8)) {
            live = JsonParser.parseReader(in).getAsJsonObject();
        }
        JsonObject lauf = live.getAsJsonObject("lauf");
        int numCtx = Integer.getInteger(P + "numCtx", lauf.get("kontextTokens").getAsInt());
        int capacity = Math.max(1, Math.min(BookRunJob.MAX_CAPACITY,
                Integer.getInteger(P + "kapazitaet", lauf.get("kapazitaet").getAsInt())));
        String language = live.has("sprache") ? live.get("sprache").getAsString() : "de";
        // the day the run compared the passages against: its start (the report's time less the run's seconds), and a
        // clock on that day for the written arms, so their stale filter is the run's
        Instant started = Instant.ofEpochMilli(live.getAsJsonObject("bericht").get("zeit").getAsLong()
                - (long) (live.get("sekunden").getAsDouble() * 1000));
        LocalDate day = started.atZone(ZoneId.systemDefault()).toLocalDate();
        Clock clock = Clock.offset(Clock.systemUTC(), java.time.Duration.between(Instant.now(), started));

        WorkspaceBasket basket = WorkspaceBasket.read(wsDir, "", language);
        say("basket " + basket.getBasket().getSources().size() + " sources, " + basket.getPassageCount()
                + " passages, target " + basket.getTargetWords() + " words (" + basket.getRequestedMinWords() + "-"
                + basket.getRequestedMaxWords() + "), context " + numCtx + ", day of the run " + day);

        boolean kept = Boolean.parseBoolean(System.getProperty(P + "belegSpeicher", "false"));
        Remembering remembered = new Remembering(new OpenAiStockChat(apiUrl, key, model, timeout));
        MainModelChat research = kept ? remembered : new OpenAiStockChat(apiUrl, key, model, timeout);
        Recording writer = new Recording(new OpenAiStockChat(apiUrl, key, model, timeout));
        MainModelChat check = new OpenAiStockChat(apiUrl, key, model, timeout);
        HttpEmbeddingPortAdapter embeddings = new HttpEmbeddingPortAdapter(new EmbeddingEndpointDescriptor(
                System.getProperty(P + "einbettung", "bge-m3"), url, "/api/embed", 1024, "none", "", timeout),
                new UrlConnectionEmbeddingHttpTransport(timeout));

        // stage 1 and 2: the run's own opening (profiles, fence, vectors); its outline is replaced below
        BookRun opener = new BookRun(research, writer, check, embeddings,
                settings(basket, capacity, numCtx, "jetzt"), clock, line -> say(line));
        BookRun.Opening opened = opener.open(basket.getFence(), basket.getBasket(), basket.getReader());
        Map<String, SourceBasket.SourceRef> refs = new LinkedHashMap<String, SourceBasket.SourceRef>();
        for (SourceBasket.SourceRef ref : basket.getBasket().getSources()) {
            refs.put(ref.getSourceId(), ref);
        }
        Map<String, Integer> raterTier = new LinkedHashMap<String, Integer>();
        Map<String, Integer> addressTier = new LinkedHashMap<String, Integer>();
        for (SourceBasket.SourceRef ref : refs.values()) {
            raterTier.put(ref.getSourceId(), SourceTiers.tierOf(opened.getProfiles().get(ref.getSourceId())));
            addressTier.put(ref.getSourceId(), AddressKind.shipped().of(ref.getUrl()).getTier());
        }

        // the questions and the outline of the finished run, with their vectors
        BookRun.Opening opening = withLiveOutline(opened, live, embeddings);
        Map<String, BookRun.BasketPassage> byId = new LinkedHashMap<String, BookRun.BasketPassage>();
        for (BookRun.BasketPassage passage : opening.getPassages()) {
            byId.put(passage.getPassageId(), passage);
        }
        Map<String, Integer> basketPassages = new LinkedHashMap<String, Integer>();
        Map<String, Integer> setAside = new LinkedHashMap<String, Integer>();
        Map<String, Integer> stalePassages = new LinkedHashMap<String, Integer>();
        for (BasketPassage read : allPassages(basket)) {
            basketPassages.merge(read.sourceId, 1, Integer::sum);
            if (opened.getSetAside().containsKey(read.passageId)) {
                setAside.merge(read.sourceId, 1, Integer::sum);
            }
        }
        Set<String> stale = new LinkedHashSet<String>();
        for (BookRun.BasketPassage passage : opening.getPassages()) {
            if (StalePassages.announced(passage.getText(), day) != null) {
                stale.add(passage.getPassageId());
                stalePassages.merge(passage.getSourceId(), 1, Integer::sum);
            }
        }
        say("fence: " + opened.getSetAside().size() + " passages set aside; stale: " + stale.size());

        // stage 3: candidates per question under both bounds of the evidence check
        EvidenceBundleJudge.Options nowOptions = judgeOptions(numCtx, false);
        EvidenceBundleJudge.Options a5Options = judgeOptions(numCtx, true);
        EvidenceBundleJudge nowJudge = new EvidenceBundleJudge(research, opening.getFence(), language, nowOptions,
                line -> say(line));
        EvidenceBundleJudge a5Judge = new EvidenceBundleJudge(research, opening.getFence(), language, a5Options,
                line -> say(line));
        Map<String, List<EvidenceBundleJudge.Candidate>> readNow = new LinkedHashMap<String,
                List<EvidenceBundleJudge.Candidate>>();
        Map<String, List<EvidenceBundleJudge.Candidate>> readA5 = new LinkedHashMap<String,
                List<EvidenceBundleJudge.Candidate>>();
        Map<String, EvidenceJudge.Question> asked = new LinkedHashMap<String, EvidenceJudge.Question>();
        // per question: every source's nearest passages that the current check does not read, with rank and cosine
        Map<String, List<EvidenceBundleJudge.Candidate>> unreadNearestOfSource = new LinkedHashMap<String,
                List<EvidenceBundleJudge.Candidate>>();
        Map<String, String> rankAndCosine = new LinkedHashMap<String, String>();
        Map<String, Map<String, Integer>> sourcePool = new LinkedHashMap<String, Map<String, Integer>>();
        Map<String, Map<String, Integer>> sourceNow = new LinkedHashMap<String, Map<String, Integer>>();
        Map<String, Map<String, Integer>> sourceA5 = new LinkedHashMap<String, Map<String, Integer>>();
        try (PrintWriter ranks = writer(new File(out, "rang-erste-stufe.tsv"));
             PrintWriter questions = writer(new File(out, "fragen-kandidaten.tsv"));
             PrintWriter reading = writer(new File(out, "lesemenge-jetzt.tsv"))) {
            reading.println("frage\tposition\trang\tpassage\tquelle\tstufeBewertung\tstufeAdresse\tcosinus"
                    + "\tgleicherTextFrueher");
            ranks.println("frage\tpassage\tquelle\tstufeBewertung\tstufeAdresse\trang\tcosinus\tgelesenJetzt"
                    + "\tgelesenA5\tbesterCosinusDerFrage\tgleicherTextFrueher");
            questions.println("frage\tpool\tgelesenJetzt\tgelesenA5\tkeptJetzt\tkeptA5\terstePool\terstJetzt"
                    + "\terstA5\tersteAdressePool\tersteAdresseJetzt\tersteAdresseA5\tbesterCosinus"
                    + "\tbesterCosinusErste\tbesterRangErste");
            Map<String, EmbeddingPort.EmbeddingVector> passageVectors = vectorsOf(opening);
            for (BookRun.Question question : opening.getQuestions()) {
                List<String> nearest = nearest(question.vector, opening);
                Map<String, Double> cosine = new LinkedHashMap<String, Double>();
                for (BookRun.BasketPassage passage : opening.getPassages()) {
                    cosine.put(passage.getPassageId(), VectorMath.cosine(question.vector,
                            passageVectors.get(passage.getPassageId())));
                }
                List<EvidenceBundleJudge.Candidate> candidates = new ArrayList<EvidenceBundleJudge.Candidate>();
                for (String id : nearest) {
                    if (stale.contains(id)) {
                        continue;
                    }
                    BookRun.BasketPassage passage = byId.get(id);
                    String address = refs.get(passage.getSourceId()).getUrl();
                    candidates.add(new EvidenceBundleJudge.Candidate(new EvidenceJudge.Passage(id,
                            passage.getSourceId(), address, SourceSample.hostOf(address), passage.getText()),
                            passage.getHeading(), BookRun.profileLine(opening.getProfiles().get(
                            passage.getSourceId()))));
                }
                EvidenceJudge.Question q = new EvidenceJudge.Question(question.getId(), question.getText());
                asked.put(question.getId(), q);
                int keptNow = SourceTiers.keptOf(nowJudge.fitting(q, candidates, BookRunJob.EVIDENCE_CALLS).size());
                int keptA5 = SourceTiers.keptOf(a5Judge.fitting(q, candidates, BookRunJob.EVIDENCE_CALLS).size());
                List<EvidenceBundleJudge.Candidate> now = nowJudge.fitting(q, SourceTiers.rank(candidates,
                        c -> raterTier.get(c.getPassage().getSourceId()), BookRun::seatOf, keptNow),
                        BookRunJob.EVIDENCE_CALLS);
                List<EvidenceBundleJudge.Candidate> a5 = a5Judge.fitting(q, SourceTiers.rank(candidates,
                        c -> raterTier.get(c.getPassage().getSourceId()), BookRun::seatOf, keptA5),
                        BookRunJob.EVIDENCE_CALLS);
                readNow.put(question.getId(), now);
                readA5.put(question.getId(), a5);
                // the reading of the current check in its order, with each passage's nearness rank: every curve over
                // "the first n read" comes from this and the verdicts of the written arm
                Map<String, Integer> rankOf = new LinkedHashMap<String, Integer>();
                for (int rank = 0; rank < candidates.size(); rank++) {
                    rankOf.put(candidates.get(rank).getPassage().getPassageId(), rank);
                }
                if (perSource > 0) {
                    Map<String, Integer> taken = new LinkedHashMap<String, Integer>();
                    List<EvidenceBundleJudge.Candidate> extra = new ArrayList<EvidenceBundleJudge.Candidate>();
                    Set<String> readIds = ids(now);
                    for (int rank = 0; rank < candidates.size(); rank++) {
                        EvidenceBundleJudge.Candidate candidate = candidates.get(rank);
                        String sourceId = candidate.getPassage().getSourceId();
                        int before = taken.getOrDefault(sourceId, 0);
                        if (before >= perSource) {
                            continue;
                        }
                        taken.put(sourceId, before + 1);
                        if (!readIds.contains(candidate.getPassage().getPassageId())) {
                            extra.add(candidate);
                            rankAndCosine.put(question.getId() + "\t" + candidate.getPassage().getPassageId(), rank
                                    + "\t" + before + "\t" + String.format(Locale.ROOT, "%.4f",
                                    cosine.get(candidate.getPassage().getPassageId())));
                        }
                    }
                    unreadNearestOfSource.put(question.getId(), extra);
                }
                Set<String> textsBefore = new LinkedHashSet<String>();
                for (int position = 0; position < now.size(); position++) {
                    EvidenceJudge.Passage read = now.get(position).getPassage();
                    boolean repeated = !textsBefore.add(PassageText.key(read.getText()));
                    reading.println(question.getId() + "\t" + position + "\t" + rankOf.get(read.getPassageId()) + "\t"
                            + read.getPassageId() + "\t" + read.getSourceId() + "\t" + raterTier.get(read.getSourceId())
                            + "\t" + addressTier.get(read.getSourceId()) + "\t"
                            + String.format(Locale.ROOT, "%.4f", cosine.get(read.getPassageId())) + "\t" + repeated);
                }
                Set<String> nowIds = ids(now);
                Set<String> a5Ids = ids(a5);
                Map<String, String> firstOfText = new LinkedHashMap<String, String>();
                Map<String, Boolean> earlierSameText = new LinkedHashMap<String, Boolean>();
                for (EvidenceBundleJudge.Candidate candidate : a5) {
                    String textKey = PassageText.key(candidate.getPassage().getText());
                    String first = firstOfText.get(textKey);
                    earlierSameText.put(candidate.getPassage().getPassageId(), first != null);
                    if (first == null) {
                        firstOfText.put(textKey, candidate.getPassage().getPassageId());
                    }
                }
                double best = candidates.isEmpty() ? Double.NaN
                        : cosine.get(candidates.get(0).getPassage().getPassageId());
                double bestFirst = Double.NEGATIVE_INFINITY;
                int bestFirstRank = -1;
                int[] counts = new int[9];
                for (int rank = 0; rank < candidates.size(); rank++) {
                    EvidenceBundleJudge.Candidate candidate = candidates.get(rank);
                    String id = candidate.getPassage().getPassageId();
                    String sourceId = candidate.getPassage().getSourceId();
                    double c = cosine.get(id);
                    sourcePool.computeIfAbsent(question.getId(), k -> new LinkedHashMap<String, Integer>())
                            .merge(sourceId, 1, Integer::sum);
                    if (nowIds.contains(id)) {
                        sourceNow.computeIfAbsent(question.getId(), k -> new LinkedHashMap<String, Integer>())
                                .merge(sourceId, 1, Integer::sum);
                    }
                    if (a5Ids.contains(id)) {
                        sourceA5.computeIfAbsent(question.getId(), k -> new LinkedHashMap<String, Integer>())
                                .merge(sourceId, 1, Integer::sum);
                    }
                    boolean firstByRater = raterTier.get(sourceId) == 1;
                    boolean firstByAddress = addressTier.get(sourceId) == 1;
                    counts[0] += firstByRater ? 1 : 0;
                    counts[1] += firstByRater && nowIds.contains(id) ? 1 : 0;
                    counts[2] += firstByRater && a5Ids.contains(id) ? 1 : 0;
                    counts[3] += firstByAddress ? 1 : 0;
                    counts[4] += firstByAddress && nowIds.contains(id) ? 1 : 0;
                    counts[5] += firstByAddress && a5Ids.contains(id) ? 1 : 0;
                    if (firstByRater || firstByAddress) {
                        if (c > bestFirst) {
                            bestFirst = c;
                            bestFirstRank = rank;
                        }
                        ranks.println(question.getId() + "\t" + id + "\t" + sourceId + "\t" + raterTier.get(sourceId)
                                + "\t" + addressTier.get(sourceId) + "\t" + rank + "\t"
                                + String.format(Locale.ROOT, "%.4f", c) + "\t" + nowIds.contains(id) + "\t"
                                + a5Ids.contains(id) + "\t" + String.format(Locale.ROOT, "%.4f", best) + "\t"
                                + Boolean.TRUE.equals(earlierSameText.get(id)));
                    }
                }
                questions.println(question.getId() + "\t" + candidates.size() + "\t" + now.size() + "\t" + a5.size()
                        + "\t" + keptNow + "\t" + keptA5 + "\t" + counts[0] + "\t" + counts[1] + "\t" + counts[2]
                        + "\t" + counts[3] + "\t" + counts[4] + "\t" + counts[5] + "\t"
                        + String.format(Locale.ROOT, "%.4f", best) + "\t"
                        + String.format(Locale.ROOT, "%.4f", bestFirst) + "\t" + bestFirstRank);
            }
        }

        // the sources: basket, fence, stale, profile, both tiers, candidate counts summed over the questions
        try (PrintWriter sources = writer(new File(out, "quellen.tsv"))) {
            sources.println("quelle\turl\tpassagen\tausserhalbZaun\tveraltet\tbewertungOk\tart\tstufeBewertung"
                    + "\tbezugZaun\tstufeAdresse\tadressRegel\tpoolSumme\tgelesenJetztSumme\tgelesenA5Summe"
                    + "\tfragenJetzt\tfragenA5");
            for (SourceBasket.SourceRef ref : refs.values()) {
                String id = ref.getSourceId();
                SourceRating profile = opened.getProfiles().get(id);
                AddressKind.Guess guess = AddressKind.shipped().of(ref.getUrl());
                sources.println(id + "\t" + ref.getUrl() + "\t" + basketPassages.getOrDefault(id, 0) + "\t"
                        + setAside.getOrDefault(id, 0) + "\t" + stalePassages.getOrDefault(id, 0) + "\t"
                        + (profile != null && profile.isOk()) + "\t"
                        + (profile == null || profile.getKind() == null ? "" : profile.getKind().name()) + "\t"
                        + raterTier.get(id) + "\t"
                        + (profile == null || profile.getFit() == null ? "" : profile.getFit().getRelation()) + "\t"
                        + guess.getTier() + "\t" + guess.getReason() + "\t" + sum(sourcePool, id) + "\t"
                        + sum(sourceNow, id) + "\t" + sum(sourceA5, id) + "\t" + questionsWith(sourceNow, id) + "\t"
                        + questionsWith(sourceA5, id));
            }
        }

        // stage 4 under the unbounded check, first-tier candidates only
        if (a5FirstTier) {
            Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> work = new LinkedHashMap<EvidenceJudge
                    .Question, List<EvidenceBundleJudge.Candidate>>();
            for (Map.Entry<String, List<EvidenceBundleJudge.Candidate>> entry : readA5.entrySet()) {
                List<EvidenceBundleJudge.Candidate> first = new ArrayList<EvidenceBundleJudge.Candidate>();
                for (EvidenceBundleJudge.Candidate candidate : entry.getValue()) {
                    String sourceId = candidate.getPassage().getSourceId();
                    if (raterTier.get(sourceId) == 1 || addressTier.get(sourceId) == 1) {
                        first.add(candidate);
                    }
                }
                if (!first.isEmpty()) {
                    work.put(asked.get(entry.getKey()), first);
                }
            }
            List<EvidenceVerdict> verdicts = new ArrayList<EvidenceVerdict>();
            for (EvidenceBundleJudge.Result result : nowJudge.judgeAll(work,
                    Collections.<EvidenceVerdict>emptyList(), 1)) {
                verdicts.addAll(result.getVerdicts());
            }
            // the candidates the unbounded check read, judged with the current bound: the verdict on the passage,
            // without the cut-off answers the unbounded bundles gave
            writeVerdicts(new File(out, "urteile-a5gelesen-erste-stufe.tsv"), verdicts, raterTier, addressTier);
        }

        // stage 3 against 4: what each source's nearest passages would be judged, where the current check does not
        // read them (jeQuelle = how many per source and question; 0 = not asked)
        if (perSource > 0) {
            Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> work = new LinkedHashMap<EvidenceJudge
                    .Question, List<EvidenceBundleJudge.Candidate>>();
            for (Map.Entry<String, List<EvidenceBundleJudge.Candidate>> entry : unreadNearestOfSource.entrySet()) {
                if (!entry.getValue().isEmpty()) {
                    work.put(asked.get(entry.getKey()), entry.getValue());
                }
            }
            try (PrintWriter outside = writer(new File(out, "urteile-ungelesen-je-quelle.tsv"))) {
                outside.println("frage\tpassage\tquelle\tstufeBewertung\tstufeAdresse\turteil\tvorPruefung"
                        + "\theruntergestuft\trang\tplatzInDerQuelle\tcosinus");
                for (EvidenceBundleJudge.Result result : nowJudge.judgeAll(work,
                        Collections.<EvidenceVerdict>emptyList(), 1)) {
                    for (EvidenceVerdict verdict : result.getVerdicts()) {
                        String where = rankAndCosine.get(verdict.getQuestionId() + "\t" + verdict.getPassageId());
                        outside.println(verdict.getQuestionId() + "\t" + verdict.getPassageId() + "\t"
                                + verdict.getSourceId() + "\t" + raterTier.get(verdict.getSourceId()) + "\t"
                                + addressTier.get(verdict.getSourceId()) + "\t" + verdict.getKind() + "\t"
                                + verdict.getJudgedKind() + "\t" + verdict.isDowngraded() + "\t"
                                + (where == null ? "\t\t" : where));
                    }
                }
            }
        }

        // stage 4 and 5: the written arms
        for (String arm : arms) {
            writer.prompts.clear();
            writer.section = "";
            BookRun run = new BookRun(research, writer, check, embeddings,
                    settings(basket, capacity, numCtx, arm), clock,
                    line -> say("[" + arm + "] " + line));
            run.watch(new BookRun.Listener() {
                @Override
                public void stepStarted(String step) {
                }

                @Override
                public void stepFinished(BookRun.Step step) {
                }

                @Override
                public void sectionStarted(int number, int total, String title) {
                    writer.section = title;
                }
            }, () -> false);
            BookRun.Result result = run.write(opening);
            File armDir = new File(out, arm);
            Files.createDirectories(armDir.toPath());
            writeVerdicts(new File(armDir, "urteile.tsv"), result.getVerdicts(), raterTier, addressTier);
            // the writer's prompts per section (sections are written one after the other), the citations per section
            Map<String, List<String>> prompts = new LinkedHashMap<String, List<String>>();
            synchronized (writer.prompts) {
                for (String[] prompt : writer.prompts) {
                    prompts.computeIfAbsent(prompt[0], k -> new ArrayList<String>()).add(normalised(prompt[1]));
                }
            }
            Map<String, Integer> citedWritten = new LinkedHashMap<String, Integer>();
            Map<String, Set<String>> citedPassages = new LinkedHashMap<String, Set<String>>();
            for (WrittenSection section : result.getSections()) {
                for (WrittenSection.Citation citation : section.getCitations().values()) {
                    citedWritten.merge(citation.getSourceId(), 1, Integer::sum);
                    citedPassages.computeIfAbsent(section.getSectionId(), k -> new LinkedHashSet<String>())
                            .add(citation.getPassageId());
                }
            }
            try (PrintWriter pack = writer(new File(armDir, "paket.tsv"))) {
                pack.println("abschnitt\tart\tposition\tpassage\tquelle\tstufeBewertung\tstufeAdresse\tfragen"
                        + "\tangeboten\tzitiert");
                SectionPlan plan = result.getPlan();
                for (SectionPlan.Section section : plan.getSections()) {
                    int position = 0;
                    for (SectionPlan.Evidence evidence : section.getEvidence()) {
                        pack.println(packLine(section.getId(), "beleg", position++, evidence, byId, raterTier,
                                addressTier, prompts.getOrDefault(section.getTitle(), Collections.<String>emptyList()),
                                citedPassages.getOrDefault(section.getId(), Collections.<String>emptySet())));
                    }
                    for (SectionPlan.Evidence evidence : section.getLeads()) {
                        pack.println(packLine(section.getId(), "hinweis", position++, evidence, byId, raterTier,
                                addressTier, prompts.getOrDefault(section.getTitle(), Collections.<String>emptyList()),
                                citedPassages.getOrDefault(section.getId(), Collections.<String>emptySet())));
                    }
                }
            }
            BookRunExport.Book book = BookRunExport.book(basket.getTitle(), result, basket.getBasket(), language);
            Files.write(new File(armDir, "buch.md").toPath(), book.getMarkdown().getBytes(StandardCharsets.UTF_8));
            Map<String, Integer> citedPrinted = printedBySource(book.getMarkdown(), refs);
            try (PrintWriter cited = writer(new File(armDir, "zitiert.tsv"))) {
                // gedrucktMarker: printed markers naming the source; geschriebenPassagenJeAbschnitt: distinct cited
                // passages per section as written (before printing); not the same unit
                cited.println("quelle\turl\tstufeBewertung\tstufeAdresse\tgedrucktMarker"
                        + "\tgeschriebenPassagenJeAbschnitt");
                for (SourceBasket.SourceRef ref : refs.values()) {
                    String id = ref.getSourceId();
                    if (citedPrinted.containsKey(id) || citedWritten.containsKey(id)) {
                        cited.println(id + "\t" + ref.getUrl() + "\t" + raterTier.get(id) + "\t" + addressTier.get(id)
                                + "\t" + citedPrinted.getOrDefault(id, 0) + "\t" + citedWritten.getOrDefault(id, 0));
                    }
                }
                for (Map.Entry<String, Integer> unknown : citedPrinted.entrySet()) {
                    if (unknown.getKey().startsWith("?")) {
                        cited.println(unknown.getKey() + "\t\t\t\t" + unknown.getValue() + "\t0");
                    }
                }
            }
            writeReading(armDir, result, settings(basket, capacity, numCtx, arm));
            writeSections(new File(armDir, "abschnitte.tsv"), result.getSections());
            if (kept) {
                say("[" + arm + "] research calls answered from memory so far: " + remembered.hits.get() + " of "
                        + remembered.calls.get());
            }
            say("[" + arm + "] " + result.getEvidenceTiers().describe() + "; "
                    + BookRun.readingsNote(result.getReadings().values()) + "; written to " + armDir.getAbsolutePath());
        }
        say("written to " + out.getAbsolutePath());
    }

    // ----------------------------------------------------------------------------------------- helpers

    /**
     * The settings of an arm. {@code jetzt}: the check of the app with its bound on one answer and the host seats, no
     * rounds; {@code a5}: the same without the bound, as the run before that fix; {@code heute}: by nearness alone,
     * no rounds (the reading of 11.12.2026 before the host seats and the rounds: the window of 60 it had then moved 2
     * of 117 places or none); {@code runden}: by nearness with the rounds; {@code rundenHosts}: host seats and rounds,
     * as the app runs since ({@link BookRunJob#settings}), the writer's cut in the check's order
     * ({@link PlanSectionWriter.Options#withReadingOrder}); {@code rundenHostsPlan}: the same with the writer's cut
     * in the plan's order, as before 11.12.2026 evening.
     */
    static BookRun.Settings settings(WorkspaceBasket basket, int capacity, int numCtx, String arm) {
        StockQuestions.Options questions = StockQuestions.Options.defaults();
        if (numCtx >= BookRunJob.MIN_CONTEXT_TOKENS) {
            questions = questions.withContextTokens(numCtx);
        }
        PlanSectionWriter.Options writer = PlanSectionWriter.Options.defaults().withLanguage(basket.getLanguage())
                .withTopUp(false).withReadingOrder(!"rundenHostsPlan".equals(arm));
        BookRun.Settings settings = new BookRun.Settings(basket.getLanguage(), basket.getTargetWords(), 0, capacity,
                SourceRater.Options.defaults(), questions, judgeOptions(numCtx, "a5".equals(arm)), writer)
                .withMissionLed(true).withEvidenceCalls(BookRunJob.EVIDENCE_CALLS)
                .withRequestedWords(basket.getRequestedMinWords(), basket.getRequestedMaxWords());
        switch (arm) {
            case "jetzt":
            case "a5":
                return settings;
            case "heute":
                return settings.withSourceTiers(false).withEvidenceRounds(EvidenceRounds.none());
            case "runden":
                return settings.withSourceTiers(false).withEvidenceRounds(EvidenceRounds.defaults());
            case "rundenHosts":
            case "rundenHostsPlan":
                return settings.withSourceTiers(true).withEvidenceRounds(EvidenceRounds.defaults());
            default:
                throw new IllegalArgumentException("unknown arm " + arm + " " + ARMS);
        }
    }

    /**
     * What the arm's evidence check read per question ({@code lesung.tsv}) and the figures of the arm
     * ({@code arm.json}): the rule, the readings added up, the questions by state, the direct evidence by tier, the
     * words and sections printed, the calls and time of each step.
     */
    static void writeReading(File armDir, BookRun.Result result, BookRun.Settings settings) throws IOException {
        try (PrintWriter file = writer(new File(armDir, "lesung.tsv"))) {
            file.println("frage	stand	aufrufe	passagen	modellAufrufe	ende	belegt	belegtQuellen");
            for (BookRun.QuestionLine line : result.getQuestionLines()) {
                EvidenceRounds.Reading reading = result.getReadings().get(line.getQuestion().getId());
                file.println(line.getQuestion().getId() + "\t" + line.getState() + "\t"
                        + (reading == null ? "\t\t\t" : reading.getCalls() + "\t" + reading.getPassages() + "\t"
                        + reading.getModelCalls() + "\t" + reading.getEnd()) + "\t" + line.getDirect() + "\t"
                        + line.getDirectSources());
            }
        }
        JsonObject json = new JsonObject();
        json.addProperty("quellenrang", settings.isSourceTiers());
        json.add("belegRegel", BookRunJob.evidenceRule(settings));
        json.addProperty("runden", settings.getEvidenceRounds().roundsAfter(settings.getEvidenceCalls()));
        json.add("lesung", BookRunJob.readingTotals(result));
        JsonObject states = new JsonObject();
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            String state = line.getState().name();
            states.addProperty(state, (states.has(state) ? states.get(state).getAsInt() : 0) + 1);
        }
        json.add("fragenAbdeckung", states);
        JsonObject tiers = new JsonObject();
        tiers.addProperty("direkteBelege", result.getEvidenceTiers().total());
        for (int tier = 1; tier <= SourceTiers.TIERS; tier++) {
            tiers.addProperty("rang" + tier, result.getEvidenceTiers().count(tier));
        }
        json.add("belegeNachQuellenrang", tiers);
        int words = 0;
        int printed = 0;
        for (WrittenSection section : result.getSections()) {
            if (section.isOk() && !BookRunExport.withoutUncovered(section).isEmpty()) {
                printed++;
                words += section.getWords();
            }
        }
        json.addProperty("woerter", words);
        json.addProperty("abschnitte", printed);
        com.google.gson.JsonArray steps = new com.google.gson.JsonArray();
        for (BookRun.Step step : result.getSteps()) {
            JsonObject s = new JsonObject();
            s.addProperty("schritt", step.getName());
            s.addProperty("aufrufe", step.getCalls());
            s.addProperty("sekunden", step.getMillis() / 1000.0);
            steps.add(s);
        }
        json.add("schritte", steps);
        Files.write(new File(armDir, "arm.json").toPath(), new com.google.gson.GsonBuilder().setPrettyPrinting()
                .disableHtmlEscaping().create().toJson(json).getBytes(StandardCharsets.UTF_8));
    }

    static EvidenceBundleJudge.Options judgeOptions(int numCtx, boolean unbounded) {
        EvidenceBundleJudge.Options options = EvidenceBundleJudge.Options.defaults();
        if (numCtx >= BookRunJob.MIN_CONTEXT_TOKENS) {
            options = options.withContextTokens(numCtx);
        }
        return unbounded ? options.withMaxAnswerTokens(Integer.MAX_VALUE / 2) : options;
    }

    /** The opening with the questions and the outline of the finished run instead of its own new ones. */
    static BookRun.Opening withLiveOutline(BookRun.Opening opened, JsonObject live, EmbeddingPort embeddings)
            throws ReflectiveOperationException {
        JsonObject report = live.getAsJsonObject("bericht");
        List<String> chapterTitles = new ArrayList<String>();
        for (JsonElement title : report.getAsJsonArray("kapitelDerGliederung")) {
            chapterTitles.add(title.getAsString());
        }
        // the report lists the topics by their fate in the plan; the outline is chapter by chapter, section by section
        Pattern topicId = Pattern.compile("thema-(\\d+)-(\\d+)");
        TreeMap<Integer, TreeMap<Integer, JsonObject>> outline = new TreeMap<Integer, TreeMap<Integer, JsonObject>>();
        for (JsonElement element : report.getAsJsonArray("gefundeneThemen")) {
            JsonObject topic = element.getAsJsonObject();
            Matcher m = topicId.matcher(topic.get("thema").getAsString());
            if (!m.matches()) {
                throw new IllegalStateException("no topic of an outline: " + topic.get("thema"));
            }
            outline.computeIfAbsent(Integer.parseInt(m.group(1)), k -> new TreeMap<Integer, JsonObject>())
                    .put(Integer.parseInt(m.group(2)), topic);
        }
        // the report names the chapters that had a question, in their order
        if (outline.size() != chapterTitles.size()) {
            throw new IllegalStateException(outline.size() + " chapters among the topics, " + chapterTitles.size()
                    + " chapter titles in the report");
        }
        List<BookRun.Group> groups = new ArrayList<BookRun.Group>();
        int index = 0;
        for (Map.Entry<Integer, TreeMap<Integer, JsonObject>> chapter : outline.entrySet()) {
            String title = chapterTitles.get(index++);
            for (JsonObject topic : chapter.getValue().values()) {
                groups.add(new BookRun.Group(topic.get("thema").getAsString(), topic.get("name").getAsString(),
                        Collections.<String>emptyList(), "", "teil-" + chapter.getKey(), title));
            }
        }
        List<BookRun.Question> questions = new ArrayList<BookRun.Question>();
        List<String> texts = new ArrayList<String>();
        for (JsonElement element : report.getAsJsonArray("fragen")) {
            JsonObject question = element.getAsJsonObject();
            questions.add(new BookRun.Question(question.get("frage").getAsString(), question.get("text").getAsString(),
                    BookRun.Question.Origin.PFLICHT, question.get("thema").getAsString(),
                    new StockQuestions.Verdict(StockQuestions.Relation.INNEN, "Frage des fertigen Laufs")));
            texts.add(question.get("text").getAsString());
        }
        List<EmbeddingPort.EmbeddingVector> vectors = new ArrayList<EmbeddingPort.EmbeddingVector>();
        for (int from = 0; from < texts.size(); from += CHUNK) {
            vectors.addAll(embeddings.embedDocuments(texts.subList(from, Math.min(texts.size(), from + CHUNK))));
        }
        for (int i = 0; i < questions.size(); i++) {
            questions.get(i).vector = vectors.get(i);
        }
        BookRun.Opening opening = new BookRun.Opening(opened.getFence(), opened.getPassages(), opened.getSetAside(),
                vectorsOf(opened), opened.getProfiles(), groups, questions, opened.getSteps(),
                new BookRun.Switches());
        opening.title = live.get("titel").getAsString();
        return opening;
    }

    @SuppressWarnings("unchecked")
    static Map<String, EmbeddingPort.EmbeddingVector> vectorsOf(BookRun.Opening opening)
            throws ReflectiveOperationException {
        Field field = BookRun.Opening.class.getDeclaredField("vectors");
        field.setAccessible(true);
        return (Map<String, EmbeddingPort.EmbeddingVector>) field.get(opening);
    }

    /** {@code BookRun.nearest}: the passages of the opening, nearest first (ties in reading order). */
    static List<String> nearest(EmbeddingPort.EmbeddingVector vector, BookRun.Opening opening)
            throws ReflectiveOperationException {
        final Map<String, Double> similarity = new LinkedHashMap<String, Double>();
        Map<String, EmbeddingPort.EmbeddingVector> vectors = vectorsOf(opening);
        for (BookRun.BasketPassage passage : opening.getPassages()) {
            similarity.put(passage.getPassageId(), VectorMath.cosine(vector, vectors.get(passage.getPassageId())));
        }
        List<String> ids = new ArrayList<String>(similarity.keySet());
        Collections.sort(ids, (a, b) -> Double.compare(similarity.get(b), similarity.get(a)));
        return ids;
    }

    /** A passage of the basket before the fence, with its source. */
    static final class BasketPassage {
        final String passageId;
        final String sourceId;

        BasketPassage(String passageId, String sourceId) {
            this.passageId = passageId;
            this.sourceId = sourceId;
        }
    }

    static List<BasketPassage> allPassages(WorkspaceBasket basket) {
        List<BasketPassage> out = new ArrayList<BasketPassage>();
        Set<String> seen = new LinkedHashSet<String>();
        for (SourceBasket.SourceRef source : basket.getBasket().getSources()) {
            for (com.aresstack.askai.research.domain.basket.BasketReader.Passage read
                    : basket.getReader().passages(source)) {
                if (!read.getText().trim().isEmpty() && seen.add(read.getPassageId())) {
                    out.add(new BasketPassage(read.getPassageId(), source.getSourceId()));
                }
            }
        }
        return out;
    }

    static Set<String> ids(List<EvidenceBundleJudge.Candidate> candidates) {
        Set<String> out = new LinkedHashSet<String>();
        for (EvidenceBundleJudge.Candidate candidate : candidates) {
            out.add(candidate.getPassage().getPassageId());
        }
        return out;
    }

    static int sum(Map<String, Map<String, Integer>> perQuestion, String sourceId) {
        int total = 0;
        for (Map<String, Integer> counts : perQuestion.values()) {
            total += counts.getOrDefault(sourceId, 0);
        }
        return total;
    }

    static int questionsWith(Map<String, Map<String, Integer>> perQuestion, String sourceId) {
        int total = 0;
        for (Map<String, Integer> counts : perQuestion.values()) {
            total += counts.getOrDefault(sourceId, 0) > 0 ? 1 : 0;
        }
        return total;
    }

    static void writeVerdicts(File file, List<EvidenceVerdict> verdicts, Map<String, Integer> raterTier,
                              Map<String, Integer> addressTier) throws IOException {
        try (PrintWriter out = writer(file)) {
            out.println("frage\tpassage\tquelle\tstufeBewertung\tstufeAdresse\turteil\tvorPruefung\theruntergestuft"
                    + "\tgrund");
            for (EvidenceVerdict verdict : verdicts) {
                String reason = verdict.getReason() == null ? "" : verdict.getReason().replaceAll("\\s+", " ");
                out.println(verdict.getQuestionId() + "\t" + verdict.getPassageId() + "\t" + verdict.getSourceId()
                        + "\t" + raterTier.get(verdict.getSourceId()) + "\t" + addressTier.get(verdict.getSourceId())
                        + "\t" + verdict.getKind() + "\t" + verdict.getJudgedKind() + "\t" + verdict.isDowngraded()
                        + "\t" + (reason.length() > 160 ? reason.substring(0, 160) : reason));
            }
        }
    }

    static String packLine(String sectionId, String kind, int position, SectionPlan.Evidence evidence,
                           Map<String, BookRun.BasketPassage> byId, Map<String, Integer> raterTier,
                           Map<String, Integer> addressTier, List<String> prompts, Set<String> cited) {
        BookRun.BasketPassage passage = byId.get(evidence.getPassageId());
        String opening = passage == null ? "" : opening(passage.getText());
        boolean offered = false;
        for (String prompt : prompts) {
            if (offered(opening, prompt)) {
                offered = true;
                break;
            }
        }
        return sectionId + "\t" + kind + "\t" + position + "\t" + evidence.getPassageId() + "\t"
                + evidence.getSourceId() + "\t" + raterTier.get(evidence.getSourceId()) + "\t"
                + addressTier.get(evidence.getSourceId()) + "\t" + String.join(",", evidence.getQuestionIds()) + "\t"
                + offered + "\t" + cited.contains(evidence.getPassageId());
    }

    /** Lower case, tags and every run of non-letters and non-digits as one blank. */
    static String normalised(String text) {
        return (" " + text.replaceAll("<[^>]{1,12}>", " ").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{Nd}]+", " ").trim() + " ");
    }

    /** The first {@value #OPENING_CHARS} normalised characters of a passage. */
    static String opening(String text) {
        String n = normalised(text).trim();
        return n.length() > OPENING_CHARS ? n.substring(0, OPENING_CHARS) : n;
    }

    static boolean offered(String opening, String normalisedPrompt) {
        return opening.length() >= 12 && normalisedPrompt.contains(" " + opening);
    }

    /** Markers per number in the printed book before its list of sources. */
    static Map<Integer, Integer> printedCitations(String markdown) {
        // the body: from the first chapter after the contents (the frame above names sources of another legal space
        // by number, which is no citation) to the list of sources
        int contents = Math.max(markdown.indexOf("\n## Inhalt"), markdown.indexOf("\n## Contents"));
        int begin = contents < 0 ? 0 : markdown.indexOf("\n## ", contents + 1);
        int end = Math.max(markdown.indexOf("\n## Quellen"), markdown.indexOf("\n## Sources"));
        String body = markdown.substring(Math.max(0, begin), end < 0 || end < begin ? markdown.length() : end);
        Map<Integer, Integer> counts = new TreeMap<Integer, Integer>();
        Matcher m = Pattern.compile("\\[((?:\\d+|\\?)(?:\\s*[,;]\\s*(?:\\d+|\\?))*)\\]").matcher(body);
        while (m.find()) {
            for (String n : m.group(1).split("\\s*[,;]\\s*")) {
                if (!n.trim().equals("?")) {
                    counts.merge(Integer.parseInt(n.trim()), 1, Integer::sum);
                }
            }
        }
        return counts;
    }

    /** Printed markers per source, the numbers of the list of sources matched to the basket by address. */
    static Map<String, Integer> printedBySource(String markdown, Map<String, SourceBasket.SourceRef> refs) {
        Map<String, String> byUrl = new LinkedHashMap<String, String>();
        for (SourceBasket.SourceRef ref : refs.values()) {
            byUrl.put(ref.getUrl(), ref.getSourceId());
        }
        int start = Math.max(markdown.indexOf("\n## Quellen"), markdown.indexOf("\n## Sources"));
        Map<Integer, String> numbers = new LinkedHashMap<Integer, String>();
        if (start >= 0) {
            Matcher m = Pattern.compile("(?m)^\\[(\\d+)\\].*<([^>]+)>").matcher(markdown.substring(start));
            while (m.find()) {
                String id = byUrl.get(m.group(2));
                numbers.put(Integer.parseInt(m.group(1)), id == null ? "?" + m.group(2) : id);
            }
        }
        Map<String, Integer> out = new LinkedHashMap<String, Integer>();
        for (Map.Entry<Integer, Integer> count : printedCitations(markdown).entrySet()) {
            String id = numbers.get(count.getKey());
            out.merge(id == null ? "?" + count.getKey() : id, count.getValue(), Integer::sum);
        }
        return out;
    }

    static PrintWriter writer(File file) throws IOException {
        return new PrintWriter(Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8));
    }

    static void say(String line) {
        System.out.println("[stufen " + java.time.LocalTime.now().withNano(0) + "] " + line);
    }

    /**
     * Per section what it held and what its writer was given ({@code PlanSectionWriter} counts), with its words and
     * its sentences by the verdict of the sentence check: {@code abschnitte.tsv}.
     */
    static void writeSections(File file, List<WrittenSection> sections) throws IOException {
        String[] names = {"belegt", "belegeAnSchreiber", "ersteStufe", "ersteStufeAnSchreiber", "fragenMitBeleg",
                "fragenMitBelegAnSchreiber", "kernpunkte", "schreibAufrufe", "saetze", "mitBeleg", "gedeckt",
                "teilweise", "nichtGedeckt", "ungeprueft", "ohneBeleg", "zitiertePassagen"};
        try (PrintWriter out = writer(file)) {
            out.println("abschnitt\tstatus\twoerter\t" + String.join("\t", names));
            for (WrittenSection section : sections) {
                StringBuilder line = new StringBuilder(section.getSectionId()).append('\t')
                        .append(section.getStatus()).append('\t').append(section.getWords());
                for (String name : names) {
                    line.append('\t').append(section.getCounts().getOrDefault(name, 0));
                }
                out.println(line);
            }
        }
    }

    /**
     * A chat that answers a prompt it was asked before with the answer it got then ({@code belegSpeicher}): arms
     * that differ only in the writer judge the same evidence. Only answers that came back are kept.
     */
    static final class Remembering implements MainModelChat {
        final MainModelChat base;
        final Map<String, MainModelChatResult> answers = new java.util.concurrent.ConcurrentHashMap<String,
                MainModelChatResult>();
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();
        final java.util.concurrent.atomic.AtomicInteger hits = new java.util.concurrent.atomic.AtomicInteger();

        Remembering(MainModelChat base) {
            this.base = base;
        }

        private static String key(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                  String schema) {
            StringBuilder sb = new StringBuilder().append(temperature).append('|').append(maxOutputTokens)
                    .append('|').append(schema).append('|');
            for (ChatMessage message : messages) {
                sb.append(message.getRole()).append('\u0001').append(message.getContent()).append('\u0002');
            }
            return sb.toString();
        }

        private MainModelChatResult remembered(String key, java.util.function.Supplier<MainModelChatResult> ask) {
            calls.incrementAndGet();
            MainModelChatResult known = answers.get(key);
            if (known != null) {
                hits.incrementAndGet();
                return known;
            }
            MainModelChatResult result = ask.get();
            if (result != null && result.isOk()) {
                answers.put(key, result);
            }
            return result;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return remembered(key(messages, temperature, maxOutputTokens, "-"),
                    () -> base.complete(messages, temperature, maxOutputTokens));
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            return remembered(key(messages, temperature, maxOutputTokens, "json:" + schemaJson),
                    () -> base.completeJson(messages, temperature, maxOutputTokens, schemaJson));
        }

        @Override
        public int contextTokens() {
            return base.contextTokens();
        }

        @Override
        public String modelName() {
            return base.modelName();
        }

        @Override
        public void cancelInFlight() {
            base.cancelInFlight();
        }
    }

    /** A chat that keeps every prompt it sends, to see what the writer was offered. */
    static final class Recording implements MainModelChat {
        final MainModelChat base;
        /** Every prompt with the title of the section being written when it was sent. */
        final List<String[]> prompts = Collections.synchronizedList(new ArrayList<String[]>());
        volatile String section = "";

        Recording(MainModelChat base) {
            this.base = base;
        }

        private void keep(List<ChatMessage> messages) {
            StringBuilder sb = new StringBuilder();
            for (ChatMessage message : messages) {
                sb.append(message.getContent()).append('\n');
            }
            prompts.add(new String[] {section, sb.toString()});
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            keep(messages);
            return base.complete(messages, temperature, maxOutputTokens);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            keep(messages);
            return base.completeJson(messages, temperature, maxOutputTokens, schemaJson);
        }

        @Override
        public int contextTokens() {
            return base.contextTokens();
        }

        @Override
        public String modelName() {
            return base.modelName();
        }

        @Override
        public void cancelInFlight() {
            base.cancelInFlight();
        }
    }
}
