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
 * fix); the nearness rank and cosine of every passage of a first-tier source go to a file;</li>
 * <li>verdicts of the evidence check: with {@code a5ErsteStufe=true} the first-tier candidates the unbounded check
 * read are judged on their own (the full unbounded check is the costly one); a written arm judges all;</li>
 * <li>for every written arm: the section plan (direct evidence in pack order), what the writer was offered (the
 * passage's opening words in a prompt of the writer) and what the book cites, printed and as written.</li>
 * </ol>
 * Settings ({@code -Daskai.stock.stufen.*}): {@code ws} (the copy; required), {@code ergebnis} (default
 * {@code <ws>/book-run/ergebnis.json}), {@code out} (default {@code build/stufen}), {@code model} (the API's model
 * id; required), {@code apiUrl} (OpenRouter), {@code apiKeyEnv} ({@code OPENROUTER}; the key is read from the
 * environment and never logged), {@code url} (Ollama for the embeddings, http://127.0.0.1:11434), {@code einbettung}
 * (bge-m3), {@code kapazitaet} (8), {@code numCtx} (the run's {@code lauf.kontextTokens}), {@code timeoutSekunden}
 * (900), {@code arme} (comma list of arms that write a book: {@code jetzt}, {@code a5}; empty: none),
 * {@code a5ErsteStufe} (true). Nothing of a stock goes into the repository.
 */
public class SourceStagesStockTest {

    private static final String P = "askai.stock.stufen.";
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
        int capacity = Integer.getInteger(P + "kapazitaet", 8);
        boolean a5FirstTier = Boolean.parseBoolean(System.getProperty(P + "a5ErsteStufe", "true"));
        List<String> arms = new ArrayList<String>();
        for (String arm : System.getProperty(P + "arme", "").split(",")) {
            if (!arm.trim().isEmpty()) {
                arms.add(arm.trim());
            }
        }

        JsonObject live;
        try (Reader in = Files.newBufferedReader(ergebnisFile.toPath(), StandardCharsets.UTF_8)) {
            live = JsonParser.parseReader(in).getAsJsonObject();
        }
        int numCtx = Integer.getInteger(P + "numCtx", live.getAsJsonObject("lauf").get("kontextTokens").getAsInt());
        LocalDate day = Instant.ofEpochMilli(live.getAsJsonObject("bericht").get("zeit").getAsLong())
                .atZone(ZoneId.systemDefault()).toLocalDate();

        WorkspaceBasket basket = WorkspaceBasket.read(wsDir, "", "de");
        say("basket " + basket.getBasket().getSources().size() + " sources, " + basket.getPassageCount()
                + " passages, target " + basket.getTargetWords() + " words (" + basket.getRequestedMinWords() + "-"
                + basket.getRequestedMaxWords() + "), context " + numCtx + ", day of the run " + day);

        MainModelChat research = new OpenAiStockChat(apiUrl, key, model, timeout);
        Recording writer = new Recording(new OpenAiStockChat(apiUrl, key, model, timeout));
        MainModelChat check = new OpenAiStockChat(apiUrl, key, model, timeout);
        HttpEmbeddingPortAdapter embeddings = new HttpEmbeddingPortAdapter(new EmbeddingEndpointDescriptor(
                System.getProperty(P + "einbettung", "bge-m3"), url, "/api/embed", 1024, "none", "", timeout),
                new UrlConnectionEmbeddingHttpTransport(timeout));

        // stage 1 and 2: the run's own opening (profiles, fence, vectors); its outline is replaced below
        BookRun opener = new BookRun(research, writer, check, embeddings, settings(basket, capacity, numCtx, false),
                Clock.systemUTC(), line -> say(line));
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
        EvidenceBundleJudge nowJudge = new EvidenceBundleJudge(research, opening.getFence(), "de", nowOptions,
                line -> say(line));
        EvidenceBundleJudge a5Judge = new EvidenceBundleJudge(research, opening.getFence(), "de", a5Options,
                line -> say(line));
        Map<String, List<EvidenceBundleJudge.Candidate>> readNow = new LinkedHashMap<String,
                List<EvidenceBundleJudge.Candidate>>();
        Map<String, List<EvidenceBundleJudge.Candidate>> readA5 = new LinkedHashMap<String,
                List<EvidenceBundleJudge.Candidate>>();
        Map<String, EvidenceJudge.Question> asked = new LinkedHashMap<String, EvidenceJudge.Question>();
        Map<String, Map<String, Integer>> sourcePool = new LinkedHashMap<String, Map<String, Integer>>();
        Map<String, Map<String, Integer>> sourceNow = new LinkedHashMap<String, Map<String, Integer>>();
        Map<String, Map<String, Integer>> sourceA5 = new LinkedHashMap<String, Map<String, Integer>>();
        try (PrintWriter ranks = writer(new File(out, "rang-erste-stufe.tsv"));
             PrintWriter questions = writer(new File(out, "fragen-kandidaten.tsv"))) {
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
                    candidates.add(new EvidenceBundleJudge.Candidate(new EvidenceJudge.Passage(id,
                            passage.getSourceId(), refs.get(passage.getSourceId()).getUrl(), "", passage.getText()),
                            passage.getHeading(), BookRun.profileLine(opening.getProfiles().get(
                            passage.getSourceId()))));
                }
                EvidenceJudge.Question q = new EvidenceJudge.Question(question.getId(), question.getText());
                asked.put(question.getId(), q);
                int keptNow = SourceTiers.keptOf(nowJudge.fitting(q, candidates, BookRunJob.EVIDENCE_CALLS).size());
                int keptA5 = SourceTiers.keptOf(a5Judge.fitting(q, candidates, BookRunJob.EVIDENCE_CALLS).size());
                List<EvidenceBundleJudge.Candidate> now = nowJudge.fitting(q, SourceTiers.rank(candidates,
                        c -> raterTier.get(c.getPassage().getSourceId()), keptNow), BookRunJob.EVIDENCE_CALLS);
                List<EvidenceBundleJudge.Candidate> a5 = a5Judge.fitting(q, SourceTiers.rank(candidates,
                        c -> raterTier.get(c.getPassage().getSourceId()), keptA5), BookRunJob.EVIDENCE_CALLS);
                readNow.put(question.getId(), now);
                readA5.put(question.getId(), a5);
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
            writeVerdicts(new File(out, "urteile-a5-erste-stufe.tsv"), verdicts, raterTier, addressTier);
        }

        // stage 4 and 5: the written arms
        for (String arm : arms) {
            writer.prompts.clear();
            BookRun run = new BookRun(research, writer, check, embeddings,
                    settings(basket, capacity, numCtx, "a5".equals(arm)), Clock.systemUTC(),
                    line -> say("[" + arm + "] " + line));
            BookRun.Result result = run.write(opening);
            File armDir = new File(out, arm);
            Files.createDirectories(armDir.toPath());
            writeVerdicts(new File(armDir, "urteile.tsv"), result.getVerdicts(), raterTier, addressTier);
            List<String> prompts = new ArrayList<String>();
            synchronized (writer.prompts) {
                for (String prompt : writer.prompts) {
                    prompts.add(normalised(prompt));
                }
            }
            Map<String, Integer> citedWritten = new LinkedHashMap<String, Integer>();
            Set<String> citedPassages = new LinkedHashSet<String>();
            for (WrittenSection section : result.getSections()) {
                for (WrittenSection.Citation citation : section.getCitations().values()) {
                    citedWritten.merge(citation.getSourceId(), 1, Integer::sum);
                    citedPassages.add(citation.getPassageId());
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
                                addressTier, prompts, citedPassages));
                    }
                    for (SectionPlan.Evidence evidence : section.getLeads()) {
                        pack.println(packLine(section.getId(), "hinweis", position++, evidence, byId, raterTier,
                                addressTier, prompts, citedPassages));
                    }
                }
            }
            BookRunExport.Book book = BookRunExport.book(basket.getTitle(), result, basket.getBasket(), "de");
            Files.write(new File(armDir, "buch.md").toPath(), book.getMarkdown().getBytes(StandardCharsets.UTF_8));
            Map<String, Integer> citedPrinted = printedBySource(book.getMarkdown(), refs);
            try (PrintWriter cited = writer(new File(armDir, "zitiert.tsv"))) {
                cited.println("quelle\turl\tstufeBewertung\tstufeAdresse\tgedruckt\tgeschrieben");
                for (SourceBasket.SourceRef ref : refs.values()) {
                    String id = ref.getSourceId();
                    if (citedPrinted.containsKey(id) || citedWritten.containsKey(id)) {
                        cited.println(id + "\t" + ref.getUrl() + "\t" + raterTier.get(id) + "\t" + addressTier.get(id)
                                + "\t" + citedPrinted.getOrDefault(id, 0) + "\t" + citedWritten.getOrDefault(id, 0));
                    }
                }
            }
            say("[" + arm + "] " + result.getEvidenceTiers().describe() + "; written to " + armDir.getAbsolutePath());
        }
        say("written to " + out.getAbsolutePath());
    }

    // ----------------------------------------------------------------------------------------- helpers

    /** The settings of the app's run ({@link BookRunJob#settings}); {@code unbounded}: the check before the bound. */
    static BookRun.Settings settings(WorkspaceBasket basket, int capacity, int numCtx, boolean unbounded) {
        return new BookRun.Settings(basket.getLanguage(), basket.getTargetWords(), 0, capacity,
                SourceRater.Options.defaults(), StockQuestions.Options.defaults().withContextTokens(numCtx),
                judgeOptions(numCtx, unbounded),
                PlanSectionWriter.Options.defaults().withLanguage(basket.getLanguage()).withTopUp(false))
                .withMissionLed(true).withEvidenceCalls(BookRunJob.EVIDENCE_CALLS)
                .withRequestedWords(basket.getRequestedMinWords(), basket.getRequestedMaxWords());
    }

    static EvidenceBundleJudge.Options judgeOptions(int numCtx, boolean unbounded) {
        EvidenceBundleJudge.Options options = EvidenceBundleJudge.Options.defaults().withContextTokens(numCtx);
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
        Pattern topicId = Pattern.compile("thema-(\\d+)-(\\d+)");
        List<BookRun.Group> groups = new ArrayList<BookRun.Group>();
        for (JsonElement element : report.getAsJsonArray("gefundeneThemen")) {
            JsonObject topic = element.getAsJsonObject();
            Matcher m = topicId.matcher(topic.get("thema").getAsString());
            if (!m.matches()) {
                throw new IllegalStateException("no topic of an outline: " + topic.get("thema"));
            }
            int chapter = Integer.parseInt(m.group(1));
            groups.add(new BookRun.Group(topic.get("thema").getAsString(), topic.get("name").getAsString(),
                    Collections.<String>emptyList(), "", "teil-" + chapter, chapterTitles.get(chapter - 1)));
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
        return opening.length() >= 20 && normalisedPrompt.contains(opening);
    }

    /** Markers per number in the printed book before its list of sources. */
    static Map<Integer, Integer> printedCitations(String markdown) {
        int end = markdown.indexOf("\n## Quellen");
        String body = end < 0 ? markdown : markdown.substring(0, end);
        Map<Integer, Integer> counts = new TreeMap<Integer, Integer>();
        Matcher m = Pattern.compile("\\[(\\d+(?:\\s*[,;]\\s*\\d+)*)\\]").matcher(body);
        while (m.find()) {
            for (String n : m.group(1).split("\\s*[,;]\\s*")) {
                counts.merge(Integer.parseInt(n.trim()), 1, Integer::sum);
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
        int start = markdown.indexOf("\n## Quellen");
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

    /** A chat that keeps every prompt it sends, to see what the writer was offered. */
    static final class Recording implements MainModelChat {
        final MainModelChat base;
        final List<String> prompts = Collections.synchronizedList(new ArrayList<String>());

        Recording(MainModelChat base) {
            this.base = base;
        }

        private void keep(List<ChatMessage> messages) {
            StringBuilder sb = new StringBuilder();
            for (ChatMessage message : messages) {
                sb.append(message.getContent()).append('\n');
            }
            prompts.add(sb.toString());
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
