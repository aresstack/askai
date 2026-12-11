package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.basket.BasketReader;
import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.evidence.EvidenceJudge;
import com.aresstack.askai.research.memory.PassageText;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;

/**
 * Test tooling (opt-in, outside CI, no model, not product code): which passages the evidence check of a book run
 * would read per question under other orders of the candidates and other context sizes, on the files a run of
 * {@link SourceStagesStockTest} wrote ({@code lesemenge-jetzt.tsv}: the whole reading in nearness order;
 * {@code urteile-ungelesen-je-quelle.tsv}: each source's nearest passages the check did not read;
 * {@code quellen.tsv}: the rater's tier). With the verdicts of those files, an order's reading gives what it would
 * have found, without a second judging run (the verdicts stay those of the nearness bundles of that run).
 * <p>
 * The reading is the app's: {@link EvidenceBundleJudge#fitting} with {@link BookRunJob#EVIDENCE_CALLS} calls sized
 * to the context. The rater's profile line of a source is not stored, so every rated source gets one line of the same
 * length, the length that makes the nearness reading at the run's own context as long as the run's reading was
 * (printed per question). The calls of an order beyond the first two (for a reading in batches with a stop rule) come
 * from the same bundling, checked against {@code fitting} for every question.
 * <p>
 * Orders: {@code fenster60} (the order until 11.12.2026: half the reading kept, then the candidates up to the 60th
 * by tier, the rest by nearness), {@code hostPlaetze} ({@link SourceTiers#rank} with half the reading kept, as
 * {@code BookRun} does since; the same as {@code kopfJeHostStufe}), {@code naehe}, {@code kopfJeHostStufe} (the nearest half kept, then the nearest passage of every host not yet in
 * it, by tier and then nearness, then the rest by nearness), {@code kopfJeQuelleStufe} (the same per source),
 * {@code kopfJeHostNaehe} (the same per host without tiers), {@code stufeJeHost} (no kept half: every host's nearest
 * passage by tier, then every host's second by tier, then the rest).
 * <p>
 * Settings ({@code -Daskai.stock.lesung.*}): {@code ws} (the workspace copy; required), {@code stufen} (the output
 * folder of the stage replay; required), {@code ergebnis} (default {@code <ws>/book-run/ergebnis.json}),
 * {@code kontexte} (16384,131072), {@code laufKontext} (the context of the stage replay's run: the run's
 * {@code lauf.kontextTokens}), {@code steckbrief} (the profile line's length; default: fitted), {@code bis} (800:
 * positions written per order). Output ({@code out}, default {@code build/lesung}): {@code texte.tsv} (per passage:
 * source, host, a hash of its text key, its block length without a profile line) and {@code lesung.tsv} (per
 * context, order, question and position: passage, source, host, tier, nearness rank, call, text key hash). Nothing
 * of a stock goes into the repository.
 */
public class ReadingOrderStockTest {

    private static final String P = "askai.stock.lesung.";
    /** {@code EvidenceBundleJudge.MISSION_CHARS}. */
    private static final int MISSION_CHARS = 2000;
    /** {@code EvidenceBundleJudge.FIXED_PROMPT_TOKENS}. */
    private static final int FIXED_PROMPT_TOKENS = 700;

    // ----------------------------------------------------------------------------------------- no model

    @Test
    public void theKeptHalfStaysAndEveryOtherHostsNearestPassageFollowsByTierThenNearness() {
        // nearness order: a1 a2 b1 c1 a3 b2 d1; tiers: a 3, b 3, c 1, d 2
        List<String> near = Arrays.asList("a1", "a2", "b1", "c1", "a3", "b2", "d1");
        Function<String, Integer> tier = id -> id.startsWith("c") ? 1 : id.startsWith("d") ? 2 : 3;
        Function<String, String> host = id -> id.substring(0, 1);
        assertEquals(Arrays.asList("a1", "a2", "c1", "d1", "b1", "a3", "b2"),
                headThenFirstOfEach(near, 2, host, tier, true));
        assertEquals(Arrays.asList("a1", "a2", "b1", "c1", "d1", "a3", "b2"),
                headThenFirstOfEach(near, 2, host, tier, false));
        assertEquals(Arrays.asList("c1", "d1", "a1", "b1", "a2", "b2", "a3"), firstsBySecondsByTier(near, host, tier));
        // what the book run builds is the order the replay measured as kopfJeHostStufe
        for (int kept = 0; kept <= near.size() + 1; kept++) {
            assertEquals("kept " + kept, headThenFirstOfEach(near, kept, host, tier, true),
                    SourceTiers.rank(near, tier, host, kept));
        }
        assertEquals("the old window: kept, then by tier", Arrays.asList("a1", "a2", "c1", "d1", "b1", "a3", "b2"),
                window60(near, tier, 2));
    }

    // ----------------------------------------------------------------------------------------- the replay

    @Test
    public void replay() throws Exception {
        String ws = System.getProperty(P + "ws", "");
        String stages = System.getProperty(P + "stufen", "");
        Assume.assumeTrue("replay skipped (no -D" + P + "ws and -D" + P + "stufen)", !ws.isEmpty() && !stages.isEmpty());
        File wsDir = new File(ws);
        File stageDir = new File(stages);
        File out = new File(System.getProperty(P + "out", "build/lesung"));
        Files.createDirectories(out.toPath());
        int upTo = Integer.getInteger(P + "bis", 800);
        List<Integer> contexts = new ArrayList<Integer>();
        for (String c : System.getProperty(P + "kontexte", "16384,131072").split(",")) {
            if (!c.trim().isEmpty()) {
                contexts.add(Integer.parseInt(c.trim()));
            }
        }
        File ergebnisFile = new File(System.getProperty(P + "ergebnis",
                new File(new File(wsDir, "book-run"), "ergebnis.json").getPath()));
        JsonObject live;
        try (Reader in = Files.newBufferedReader(ergebnisFile.toPath(), StandardCharsets.UTF_8)) {
            live = JsonParser.parseReader(in).getAsJsonObject();
        }
        int runContext = Integer.getInteger(P + "laufKontext",
                live.getAsJsonObject("lauf").get("kontextTokens").getAsInt());
        String language = live.has("sprache") ? live.get("sprache").getAsString() : "de";
        boolean german = !"en".equalsIgnoreCase(language);
        Map<String, String> questionText = new LinkedHashMap<String, String>();
        for (JsonElement element : live.getAsJsonObject("bericht").getAsJsonArray("fragen")) {
            JsonObject q = element.getAsJsonObject();
            questionText.put(q.get("frage").getAsString(), q.get("text").getAsString());
        }

        WorkspaceBasket basket = WorkspaceBasket.read(wsDir, "", language);
        Map<String, Text> texts = new LinkedHashMap<String, Text>();
        for (SourceBasket.SourceRef source : basket.getBasket().getSources()) {
            for (BasketReader.Passage read : basket.getReader().passages(source)) {
                if (!read.getText().trim().isEmpty() && !texts.containsKey(read.getPassageId())) {
                    texts.put(read.getPassageId(), new Text(read.getPassageId(), source.getSourceId(), source.getUrl(),
                            read.getHeading(), read.getText()));
                }
            }
        }
        Map<String, Integer> tierOf = new LinkedHashMap<String, Integer>();
        Map<String, Boolean> rated = new LinkedHashMap<String, Boolean>();
        for (String[] row : rows(new File(stageDir, "quellen.tsv"))) {
            tierOf.put(row[0], Integer.parseInt(row[7]));
            rated.put(row[0], Boolean.parseBoolean(row[5]));
        }
        // per question: every passage known with its nearness rank (the whole reading, the unread nearest)
        Map<String, TreeMap<Integer, String>> known = new LinkedHashMap<String, TreeMap<Integer, String>>();
        Map<String, Integer> runReading = new LinkedHashMap<String, Integer>();
        for (String[] row : rows(new File(stageDir, "lesemenge-jetzt.tsv"))) {
            known.computeIfAbsent(row[0], k -> new TreeMap<Integer, String>()).put(Integer.parseInt(row[2]), row[3]);
            runReading.merge(row[0], 1, Integer::sum);
        }
        File unread = new File(stageDir, "urteile-ungelesen-je-quelle.tsv");
        if (unread.isFile()) {
            for (String[] row : rows(unread)) {
                if (row.length > 8 && !row[8].isEmpty()) {
                    known.computeIfAbsent(row[0], k -> new TreeMap<Integer, String>())
                            .put(Integer.parseInt(row[8]), row[1]);
                }
            }
        }
        say("basket " + texts.size() + " passages, " + known.size() + " questions, run context " + runContext);

        Set<String> used = new LinkedHashSet<String>();
        for (TreeMap<Integer, String> list : known.values()) {
            used.addAll(list.values());
        }
        try (PrintWriter file = writer(new File(out, "texte.tsv"))) {
            file.println("passage\tquelle\thost\ttextSchluessel\tblockOhneSteckbrief\tzeichen");
            for (String id : used) {
                Text t = texts.get(id);
                if (t == null) {
                    throw new IllegalStateException("passage of the stage files not in the basket: " + id);
                }
                file.println(id + "\t" + t.sourceId + "\t" + t.host() + "\t" + t.keyHash() + "\t"
                        + blockLength(t, "", german) + "\t" + t.text.length());
            }
        }

        MainModelChat none = new NoChat();
        // the profile line's length: given, or the one that makes the run's own nearness reading as long as it was
        int profile = Integer.getInteger(P + "steckbrief", -1);
        if (profile < 0) {
            int bestError = Integer.MAX_VALUE;
            for (int length = 0; length <= 600; length += 5) {
                int error = 0;
                for (Map.Entry<String, TreeMap<Integer, String>> entry : known.entrySet()) {
                    List<Cand> near = candidates(entry.getValue(), texts, tierOf, rated, length);
                    int read = sizeOfCalls(bundles(near, budget(runContext, basket, questionText.get(entry.getKey()),
                            german), german), BookRunJob.EVIDENCE_CALLS);
                    error += Math.abs(read - runReading.get(entry.getKey()));
                }
                if (error < bestError) {
                    bestError = error;
                    profile = length;
                }
            }
            say("profile line fitted: " + profile + " characters, summed reading error " + bestError + " over "
                    + known.size() + " questions");
        }

        try (PrintWriter file = writer(new File(out, "lesung.tsv"));
             PrintWriter fit = writer(new File(out, "lesung-laengen.tsv"))) {
            file.println("kontext\tordnung\tfrage\tposition\tpassage\tquelle\thost\tstufe\trang\taufruf"
                    + "\ttextSchluessel");
            fit.println("kontext\tordnung\tfrage\tgelesen\tgelesenImLauf\taufrufeBis");
            for (int context : contexts) {
                EvidenceBundleJudge judge = new EvidenceBundleJudge(none, basket.getFence(), language,
                        SourceStagesStockTest.judgeOptions(context, false), line -> { });
                for (Map.Entry<String, TreeMap<Integer, String>> entry : known.entrySet()) {
                    String questionId = entry.getKey();
                    EvidenceJudge.Question question = new EvidenceJudge.Question(questionId,
                            questionText.get(questionId));
                    int budget = budget(context, basket, question.getText(), german);
                    List<Cand> near = candidates(entry.getValue(), texts, tierOf, rated, profile);
                    int kept = SourceTiers.keptOf(fitting(judge, question, near).size());
                    Map<String, List<Cand>> orders = new LinkedHashMap<String, List<Cand>>();
                    orders.put("fenster60", window60(near, c -> c.tier, kept));
                    orders.put("hostPlaetze", SourceTiers.rank(near, c -> c.tier, c -> c.text.host(), kept));
                    orders.put("naehe", near);
                    orders.put("kopfJeHostStufe", headThenFirstOfEach(near, kept, c -> c.text.host(), c -> c.tier,
                            true));
                    orders.put("kopfJeQuelleStufe", headThenFirstOfEach(near, kept, c -> c.text.sourceId,
                            c -> c.tier, true));
                    orders.put("kopfJeHostNaehe", headThenFirstOfEach(near, kept, c -> c.text.host(), c -> c.tier,
                            false));
                    orders.put("stufeJeHost", firstsBySecondsByTier(near, c -> c.text.host(), c -> c.tier));
                    for (Map.Entry<String, List<Cand>> order : orders.entrySet()) {
                        List<List<Cand>> calls = bundles(order.getValue(), budget, german);
                        int read = fitting(judge, question, order.getValue()).size();
                        if (read != sizeOfCalls(calls, BookRunJob.EVIDENCE_CALLS)) {
                            throw new IllegalStateException("bundling differs from fitting for " + questionId + " "
                                    + order.getKey() + " at " + context + ": " + read + " against "
                                    + sizeOfCalls(calls, BookRunJob.EVIDENCE_CALLS));
                        }
                        int position = 0;
                        int call = 0;
                        for (List<Cand> bundle : calls) {
                            for (Cand c : bundle) {
                                if (position >= upTo) {
                                    break;
                                }
                                file.println(context + "\t" + order.getKey() + "\t" + questionId + "\t" + position
                                        + "\t" + c.text.passageId + "\t" + c.text.sourceId + "\t" + c.text.host()
                                        + "\t" + c.tier + "\t" + c.rank + "\t" + call + "\t" + c.text.keyHash());
                                position++;
                            }
                            call++;
                        }
                        fit.println(context + "\t" + order.getKey() + "\t" + questionId + "\t" + read + "\t"
                                + runReading.get(questionId) + "\t" + calls.size());
                    }
                }
            }
        }
        say("written to " + out.getAbsolutePath());
    }

    // ----------------------------------------------------------------------------------------- orders

    /**
     * The first {@code kept} stay; then the nearest item of every group whose nearest item is not among them, by tier
     * and then nearness ({@code byTier}) or by nearness alone; then the rest in nearness order.
     */
    /** The order of {@code SourceTiers} until 11.12.2026: kept, then up to the 60th by tier, then the rest. */
    static <T> List<T> window60(List<T> near, Function<T, Integer> tier, int kept) {
        int head = Math.min(60, near.size());
        int fixed = Math.max(0, Math.min(kept, head));
        List<T> out = new ArrayList<T>(near.subList(0, fixed));
        for (int wanted = 1; wanted <= SourceTiers.TIERS; wanted++) {
            for (T candidate : near.subList(fixed, head)) {
                Integer t = tier.apply(candidate);
                int clamped = t == null ? 2 : Math.max(1, Math.min(SourceTiers.TIERS, t));
                if (clamped == wanted) {
                    out.add(candidate);
                }
            }
        }
        out.addAll(near.subList(head, near.size()));
        return out;
    }

    static <T> List<T> headThenFirstOfEach(List<T> near, int kept, Function<T, String> group,
                                           Function<T, Integer> tier, boolean byTier) {
        int head = Math.min(kept, near.size());
        Set<String> seen = new LinkedHashSet<String>();
        List<T> firsts = new ArrayList<T>();
        Map<T, Integer> rank = new IdentityHashMap<T, Integer>();
        for (int i = 0; i < near.size(); i++) {
            T item = near.get(i);
            rank.put(item, i);
            if (seen.add(group.apply(item)) && i >= head) {
                firsts.add(item);
            }
        }
        if (byTier) {
            firsts.sort(Comparator.<T>comparingInt(t -> tier.apply(t)).thenComparingInt(rank::get));
        }
        List<T> out = new ArrayList<T>(near.subList(0, head));
        Set<T> taken = Collections.newSetFromMap(new IdentityHashMap<T, Boolean>());
        out.addAll(firsts);
        taken.addAll(out);
        for (T item : near) {
            if (!taken.contains(item)) {
                out.add(item);
            }
        }
        return out;
    }

    /** Every group's nearest item by tier, then every group's second by tier, then the rest in nearness order. */
    static <T> List<T> firstsBySecondsByTier(List<T> near, Function<T, String> group, Function<T, Integer> tier) {
        Map<String, Integer> place = new LinkedHashMap<String, Integer>();
        Map<T, Integer> rank = new IdentityHashMap<T, Integer>();
        List<T> firsts = new ArrayList<T>();
        List<T> seconds = new ArrayList<T>();
        List<T> rest = new ArrayList<T>();
        for (int i = 0; i < near.size(); i++) {
            T item = near.get(i);
            rank.put(item, i);
            int k = place.merge(group.apply(item), 1, Integer::sum);
            (k == 1 ? firsts : k == 2 ? seconds : rest).add(item);
        }
        Comparator<T> byTier = Comparator.<T>comparingInt(t -> tier.apply(t)).thenComparingInt(rank::get);
        firsts.sort(byTier);
        seconds.sort(byTier);
        List<T> out = new ArrayList<T>(firsts);
        out.addAll(seconds);
        out.addAll(rest);
        return out;
    }

    // ----------------------------------------------------------------------------------------- the reading

    static List<EvidenceBundleJudge.Candidate> fitting(EvidenceBundleJudge judge, EvidenceJudge.Question question,
                                                       List<Cand> order) {
        List<EvidenceBundleJudge.Candidate> list = new ArrayList<EvidenceBundleJudge.Candidate>();
        for (Cand c : order) {
            list.add(c.candidate);
        }
        return judge.fitting(question, list, BookRunJob.EVIDENCE_CALLS);
    }

    /** {@code EvidenceBundleJudge.bundles} without a bound on passages per call, as {@code fitting} bundles. */
    static List<List<Cand>> bundles(List<Cand> order, int budget, boolean german) {
        int answerChars = (int) (EvidenceBundleJudge.Options.defaults().getAnswerTokensPerPassage()
                * EvidenceBundleJudge.Options.defaults().getCharsPerToken());
        List<List<Cand>> out = new ArrayList<List<Cand>>();
        List<Cand> current = new ArrayList<Cand>();
        int used = 0;
        for (Cand c : order) {
            int size = c.block + answerChars;
            if (!current.isEmpty() && used + size > budget) {
                out.add(current);
                current = new ArrayList<Cand>();
                used = 0;
            }
            current.add(c);
            used += size;
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }

    static int sizeOfCalls(List<List<Cand>> calls, int count) {
        int n = 0;
        for (int i = 0; i < calls.size() && i < count; i++) {
            n += calls.get(i).size();
        }
        return n;
    }

    static int budget(int context, WorkspaceBasket basket, String question, boolean german) {
        double charsPerToken = EvidenceBundleJudge.Options.defaults().getCharsPerToken();
        int fixed = (int) (FIXED_PROMPT_TOKENS * charsPerToken) + basket.getFence().describe(german, MISSION_CHARS)
                .length() + new EvidenceJudge.Question("q", question).getText().length();
        return (int) (context * charsPerToken) - fixed;
    }

    /** {@code EvidenceBundleJudge.block(candidate, 0).length()}. */
    static int blockLength(Text t, String profile, boolean german) {
        EvidenceBundleJudge.Candidate c = t.candidate(profile);
        String text = c.getPassage().getText();
        String read = text.length() <= EvidenceJudge.Options.DEFAULT_PASSAGE_CHARS ? text
                : text.substring(0, EvidenceJudge.Options.DEFAULT_PASSAGE_CHARS);
        boolean cut = read.length() < text.length();
        StringBuilder b = new StringBuilder();
        b.append("[P1] ").append(german ? "Quelle: " : "Source: ").append(c.getPassage().getDomain().isEmpty()
                ? (german ? "unbekannt" : "unknown") : c.getPassage().getDomain()).append('\n');
        if (!c.getProfile().isEmpty()) {
            b.append(german ? "Steckbrief: " : "Profile: ").append(c.getProfile()).append('\n');
        }
        if (!c.getHeadingPath().isEmpty()) {
            b.append(german ? "Überschrift: " : "Heading: ").append(c.getHeadingPath()).append('\n');
        }
        b.append("\"\"\"\n").append(read.trim()).append(cut ? " …" : "").append("\n\"\"\"\n");
        return b.length();
    }

    static List<Cand> candidates(TreeMap<Integer, String> byRank, Map<String, Text> texts, Map<String, Integer> tierOf,
                                 Map<String, Boolean> rated, int profileLength) {
        char[] pad = new char[profileLength];
        Arrays.fill(pad, 'x');
        String profile = new String(pad);
        List<Cand> out = new ArrayList<Cand>();
        for (Map.Entry<Integer, String> entry : byRank.entrySet()) {
            Text t = texts.get(entry.getValue());
            boolean ok = Boolean.TRUE.equals(rated.get(t.sourceId));
            out.add(new Cand(t, entry.getKey(), tierOf.getOrDefault(t.sourceId, 2), ok ? profile : "", true));
        }
        return out;
    }

    static final class Text {
        final String passageId;
        final String sourceId;
        final String url;
        final String heading;
        final String text;
        private String host;
        private String keyHash;

        Text(String passageId, String sourceId, String url, String heading, String text) {
            this.passageId = passageId;
            this.sourceId = sourceId;
            this.url = url;
            this.heading = heading;
            this.text = text;
        }

        EvidenceBundleJudge.Candidate candidate(String profile) {
            return new EvidenceBundleJudge.Candidate(new EvidenceJudge.Passage(passageId, sourceId, url, "", text),
                    heading, profile);
        }

        String host() {
            if (host == null) {
                host = candidate("").getPassage().getDomain();
            }
            return host;
        }

        /** A hash of the key the evidence check gives the text it reads ({@code judge}: one verdict per key). */
        String keyHash() {
            if (keyHash == null) {
                String read = text.length() <= EvidenceJudge.Options.DEFAULT_PASSAGE_CHARS ? text
                        : text.substring(0, EvidenceJudge.Options.DEFAULT_PASSAGE_CHARS);
                String key = PassageText.key(read);
                keyHash = key.isEmpty() ? "" : sha1(key).substring(0, 16);
            }
            return keyHash;
        }
    }

    static final class Cand {
        final Text text;
        final int rank;
        final int tier;
        final EvidenceBundleJudge.Candidate candidate;
        final int block;

        Cand(Text text, int rank, int tier, String profile, boolean german) {
            this.text = text;
            this.rank = rank;
            this.tier = Math.max(1, Math.min(SourceTiers.TIERS, tier));
            this.candidate = text.candidate(profile);
            this.block = blockLength(text, profile, german);
        }
    }

    /** The judge needs a chat; {@code fitting} never calls it. */
    static final class NoChat implements MainModelChat {
        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            throw new UnsupportedOperationException("no model in this replay");
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            throw new UnsupportedOperationException("no model in this replay");
        }

        @Override
        public int contextTokens() {
            return 0;
        }

        @Override
        public String modelName() {
            return "none";
        }

        @Override
        public void cancelInFlight() {
        }
    }

    static String sha1(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format(Locale.ROOT, "%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    static List<String[]> rows(File file) throws IOException {
        List<String[]> out = new ArrayList<String[]>();
        List<String> lines = Files.readAllLines(file.toPath(), StandardCharsets.UTF_8);
        for (int i = 1; i < lines.size(); i++) {
            if (!lines.get(i).isEmpty()) {
                out.add(lines.get(i).split("\t", -1));
            }
        }
        return out;
    }

    static PrintWriter writer(File file) throws IOException {
        return new PrintWriter(Files.newBufferedWriter(file.toPath(), StandardCharsets.UTF_8));
    }

    static void say(String line) {
        System.out.println("[lesung] " + line);
    }
}
