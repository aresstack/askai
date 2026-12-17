package com.aresstack.askai.research.evidence;

import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge.Candidate;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge.Options;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge.Result;
import com.aresstack.askai.research.evidence.EvidenceJudge.Passage;
import com.aresstack.askai.research.evidence.EvidenceJudge.Question;
import com.aresstack.askai.research.evidence.EvidenceJudgeTest.Scripted;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.memory.EvidenceVerdict.Kind;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.MainModelChatResult.Status;
import com.aresstack.askai.research.runtime.team.ModelCallMetrics;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The evidence check per question with a scripted model: one call per bundle, the bundle size from the context,
 * applicability, the repair of missed passages, of a call without an answer and of an unusable answer (two halves,
 * never the same request again), FEHLER and reuse. The texts are made up for this test (city traffic),
 * not taken from any source.
 */
public class EvidenceBundleJudgeTest {

    private static final ResearchFence FENCE = new ResearchFence(
            "Ein Sachbuch für Stadtplaner über Verkehrssicherheit in Innenstädten.", "",
            Collections.singletonList("Tempo 30"), Collections.singletonList("Autobahnen"), "Deutschland", "");
    private static final Question QUESTION = new Question("F01", "Wie wirkt Tempo 30 auf schwere Unfälle?");
    private static final String URL = "https://www.stadt.example/verkehr/bericht";
    private static final String IN = "Nach Einführung von Tempo 30 in der Innenstadt sank die Zahl der schweren "
            + "Unfälle im ersten Jahr um 30 Prozent.";
    private static final String OUT = "Auf der Autobahn sank die Zahl der schweren Unfälle nach dem Tempolimit um "
            + "12 Prozent.";
    private static final String VAGUE = "In einer Vergleichsstadt sank die Zahl der schweren Unfälle nach Tempo 30 "
            + "um 20 Prozent.";

    @Test
    public void oneCallJudgesTheWholeBundleWithHeadingsProfilesAndTheFence() {
        Scripted chat = new Scripted(m -> MainModelChatResult.ok(answers(
                entry("P1", "sank die Zahl der schweren Unfälle im ersten Jahr um 30 Prozent",
                        "Schwere Unfälle sanken um 30 Prozent.", "JA", "BELEGT"),
                entry("P2", "sank die Zahl der schweren Unfälle nach dem Tempolimit um 12 Prozent",
                        "Auf der Autobahn sanken sie um 12 Prozent.", "NEIN", "BELEGT"),
                entry("P3", "sank die Zahl der schweren Unfälle nach Tempo 30 um 20 Prozent",
                        "In einer Vergleichsstadt um 20 Prozent.", "UNKLAR", "BELEGT"))));
        Result result = judge(chat, Options.defaults()).judge(QUESTION,
                Arrays.asList(candidate("p1", IN, "Bericht > Innenstadt"), candidate("p2", OUT, "Bericht > Autobahn"),
                        candidate("p3", VAGUE, "")), Collections.<EvidenceVerdict>emptyList(), 1);

        assertEquals(1, chat.calls.get());
        assertEquals(1, result.getCalls().size());
        assertEquals(3, result.getCalls().get(0).getPassages());
        String prompt = chat.requests.get(0).get(1).getContent();
        assertTrue(prompt.contains("Weidezaun des Buchs:"));
        assertTrue(prompt.contains("- Autobahnen"));
        assertTrue(prompt.contains("Räumlicher Rahmen: Deutschland"));
        assertTrue(prompt.contains("[P1] Quelle: stadt.example"));
        assertTrue(prompt.contains("Steckbrief: Stadtverwaltung, Bericht 2025"));
        assertTrue(prompt.contains("Überschrift: Bericht > Autobahn"));
        assertEquals(EvidenceBundleJudge.schema(), chat.schemas.get(0));
        assertEquals(3 * Options.DEFAULT_ANSWER_TOKENS_PER_PASSAGE, chat.tokens);

        List<EvidenceVerdict> verdicts = result.getVerdicts();
        assertEquals(Arrays.asList(Kind.BELEGT, Kind.KEIN, Kind.HINWEIS), kinds(verdicts));
        assertTrue(verdicts.get(1).getReason().startsWith("nicht anwendbar: "));
        assertTrue(verdicts.get(2).getReason().startsWith("Anwendbarkeit unklar: "));
    }

    @Test
    public void theProgramStillChecksTheQuote() {
        Scripted chat = new Scripted(m -> MainModelChatResult.ok(answers(
                entry("P1", "die Unfälle halbierten sich", "Sie halbierten sich.", "JA", "BELEGT"))));
        Result result = judge(chat, Options.defaults()).judge(QUESTION,
                Collections.singletonList(candidate("p1", IN, "")), Collections.<EvidenceVerdict>emptyList(), 1);

        assertEquals(Kind.HINWEIS, result.getVerdicts().get(0).getKind());
    }

    @Test
    public void theBundleSizeFollowsTheContextNotAFixedCount() {
        StringBuilder longText = new StringBuilder();
        while (longText.length() < 3000) {
            longText.append(IN).append(' ');
        }
        List<Candidate> many = new ArrayList<Candidate>();
        for (int i = 1; i <= 12; i++) {
            many.add(candidate("p" + i, i + ". " + longText, ""));
        }
        EvidenceBundleJudge small = judge(new Scripted(m -> null), Options.defaults().withContextTokens(4096));
        EvidenceBundleJudge large = judge(new Scripted(m -> null), Options.defaults().withContextTokens(32768));

        int smallBundles = small.bundles(QUESTION, many).size();
        int largeBundles = large.bundles(QUESTION, many).size();
        assertTrue(smallBundles > largeBundles);
        assertEquals(1, largeBundles);
        int total = 0;
        for (List<Candidate> bundle : small.bundles(QUESTION, many)) {
            assertTrue(!bundle.isEmpty());
            total += bundle.size();
        }
        assertEquals(12, total);
    }

    /**
     * A model service that reports a very large context (a cloud model with 262,144 tokens) must not get hundreds of
     * passages in one call: the answer of one call is bounded, so the bundle closes when its answer would pass that
     * bound, and the candidates of a question with a fixed number of calls stay as many as those answers hold.
     */
    @Test
    public void aVeryLargeContextStillKeepsOneAnswerWithinItsBound() {
        List<Candidate> many = new ArrayList<Candidate>();
        for (int i = 1; i <= 400; i++) {
            many.add(candidate("p" + i, i + ". " + IN, ""));
        }
        EvidenceBundleJudge huge = judge(new Scripted(m -> null), Options.defaults().withContextTokens(262144));

        int perCall = Options.DEFAULT_MAX_ANSWER_TOKENS / Options.DEFAULT_ANSWER_TOKENS_PER_PASSAGE;
        List<List<Candidate>> bundles = huge.bundles(QUESTION, many);
        int total = 0;
        for (List<Candidate> bundle : bundles) {
            assertTrue(bundle.size() + " passages in one call", bundle.size() <= perCall);
            total += bundle.size();
        }
        assertEquals(400, total);
        assertTrue(bundles.size() >= 400 / perCall);

        // the bound is a setting: a larger one holds more passages per call, the context still bounds the prompt
        EvidenceBundleJudge wider = judge(new Scripted(m -> null), Options.defaults().withContextTokens(262144)
                .withMaxAnswerTokens(4 * Options.DEFAULT_MAX_ANSWER_TOKENS));
        assertEquals(4 * perCall, wider.bundles(QUESTION, many).get(0).size());
        EvidenceBundleJudge small = judge(new Scripted(m -> null), Options.defaults().withContextTokens(4096));
        assertTrue(small.bundles(QUESTION, many).get(0).size() < perCall);
    }

    /**
     * The bound on one answer splits a question's reading into more calls; it must not shrink the reading. How many
     * candidates a question with a fixed number of calls reads stays decided by the context window, as before the
     * bound: the live run of 11 Dec with the bound alone read 102 instead of about 800 candidates per question, and
     * its direct evidence fell from 1,435 to 122.
     */
    @Test
    public void theAnswerBoundSplitsTheReadingButTheContextDecidesHowMuchIsRead() {
        List<Candidate> many = new ArrayList<Candidate>();
        for (int i = 1; i <= 2000; i++) {
            many.add(candidate("p" + i, i + ". " + IN, ""));
        }
        Options context = Options.defaults().withContextTokens(32768);
        EvidenceBundleJudge bounded = judge(new Scripted(m -> null), context);
        List<List<Candidate>> byContext = judge(new Scripted(m -> null), context.withMaxAnswerTokens(1 << 20))
                .bundles(QUESTION, many);
        int twoContextCalls = byContext.get(0).size() + byContext.get(1).size();
        int perCall = Options.DEFAULT_MAX_ANSWER_TOKENS / Options.DEFAULT_ANSWER_TOKENS_PER_PASSAGE;
        assertTrue("the context must hold more than two bounded answers here", twoContextCalls > 2 * perCall);

        List<Candidate> read = bounded.fitting(QUESTION, many, 2);
        assertEquals(twoContextCalls, read.size());
        assertEquals(many.subList(0, twoContextCalls), read); // the nearest first, as many as the context holds
        assertEquals(read.subList(0, byContext.get(0).size()), bounded.fitting(QUESTION, many));

        int asked = 0;
        List<List<Candidate>> calls = bounded.bundles(QUESTION, read);
        for (List<Candidate> call : calls) {
            assertTrue(call.size() + " passages in one call", call.size() <= perCall);
            asked += call.size();
        }
        assertEquals(read.size(), asked);
        assertTrue(calls.size() > 2);
    }

    @Test
    public void theAnswerBoundIsChecked() {
        try {
            Options.defaults().withMaxAnswerTokens(Options.DEFAULT_ANSWER_TOKENS_PER_PASSAGE - 1);
            throw new AssertionError("a bound below one passage's answer must be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("maxAnswerTokens"));
        }
    }

    @Test
    public void missedPassagesGetOneRepairThenFehler() {
        AtomicInteger n = new AtomicInteger();
        Scripted chat = new Scripted(m -> {
            String prompt = m.get(1).getContent();
            if (n.getAndIncrement() == 0) {
                return MainModelChatResult.ok(answers(
                        entry("P1", "sank die Zahl der schweren Unfälle im ersten Jahr um 30 Prozent",
                                "Schwere Unfälle sanken um 30 Prozent.", "JA", "BELEGT")));
            }
            assertTrue(prompt.contains("[P1]"));
            assertTrue(!prompt.contains("[P2]"));
            return MainModelChatResult.ok("kein JSON");
        });
        Result result = judge(chat, Options.defaults()).judge(QUESTION,
                Arrays.asList(candidate("p1", IN, ""), candidate("p2", VAGUE, "")),
                Collections.<EvidenceVerdict>emptyList(), 1);

        assertEquals(2, chat.calls.get());
        assertEquals(Arrays.asList(Kind.BELEGT, Kind.FEHLER), kinds(result.getVerdicts()));
        assertEquals("p2", result.getVerdicts().get(1).getPassageId());
        assertEquals(2, result.getCalls().get(0).getAttempts());
    }

    @Test
    public void aFailedCallIsRepairedOnce() {
        AtomicInteger n = new AtomicInteger();
        Scripted chat = new Scripted(m -> n.getAndIncrement() == 0
                ? MainModelChatResult.failure(Status.TIMEOUT, "Read timed out")
                : MainModelChatResult.ok(answers(entry("1", "", "nichts", "JA", "KEIN"))));
        Result result = judge(chat, Options.defaults()).judge(QUESTION,
                Collections.singletonList(candidate("p1", IN, "")), Collections.<EvidenceVerdict>emptyList(), 1);

        assertEquals(2, chat.calls.get());
        assertEquals(Kind.KEIN, result.getVerdicts().get(0).getKind());
    }

    @Test
    public void aCutOffAnswerIsNotAskedAgainAsItWasButInTwoHalvesWithRoomToAnswer() {
        List<Integer> budgets = Collections.synchronizedList(new ArrayList<Integer>());
        Scripted[] holder = new Scripted[1];
        AtomicInteger n = new AtomicInteger();
        Scripted chat = new Scripted(m -> {
            budgets.add(holder[0].tokens);
            if (n.getAndIncrement() == 0) {
                // what the model port gives for a JSON answer that stopped at its budget
                return MainModelChatResult.failure(Status.INVALID_RESPONSE, "the answer was cut off at its budget",
                        ModelCallMetrics.builder().doneReason("length").build());
            }
            return MainModelChatResult.ok(answers(entry("P1", "", "nichts", "JA", "KEIN"),
                    entry("P2", "", "nichts", "JA", "KEIN")));
        });
        holder[0] = chat;
        Result result = judge(chat, Options.defaults()).judge(QUESTION, Arrays.asList(candidate("p1", IN, ""),
                candidate("p2", OUT, ""), candidate("p3", VAGUE, ""), candidate("p4", IN + " Mehr.", "")),
                Collections.<EvidenceVerdict>emptyList(), 1);

        assertEquals("the bundle, then its two halves", 3, chat.calls.get());
        assertEquals(3, result.getCalls().get(0).getAttempts());
        assertEquals(Arrays.asList(Kind.KEIN, Kind.KEIN, Kind.KEIN, Kind.KEIN), kinds(result.getVerdicts()));
        assertEquals(Arrays.asList("p1", "p2", "p3", "p4"), ids(result.getVerdicts()));
        String whole = chat.requests.get(0).get(1).getContent();
        String firstHalf = chat.requests.get(1).get(1).getContent();
        String secondHalf = chat.requests.get(2).get(1).getContent();
        assertTrue(whole.contains("[P4]"));
        assertTrue("a half holds two passages", firstHalf.contains("[P2]") && !firstHalf.contains("[P3]"));
        assertTrue(firstHalf.contains("Innenstadt sank") && firstHalf.contains("Autobahn sank"));
        assertTrue(secondHalf.contains("Vergleichsstadt") && !secondHalf.contains("Autobahn sank"));
        assertEquals("a half gets the answer budget of the whole call", Arrays.asList(
                4 * Options.DEFAULT_ANSWER_TOKENS_PER_PASSAGE, 4 * Options.DEFAULT_ANSWER_TOKENS_PER_PASSAGE,
                4 * Options.DEFAULT_ANSWER_TOKENS_PER_PASSAGE), budgets);
    }

    @Test
    public void anAnswerThatStaysUnreadableIsFehlerNeverKeinAndNoRequestIsSentTwice() {
        Scripted chat = new Scripted(m -> MainModelChatResult.ok("{\"urteile\": [{\"nr\": \"P1\", \"zitat\": \"sank"));
        Result result = judge(chat, Options.defaults()).judge(QUESTION, Arrays.asList(candidate("p1", IN, ""),
                candidate("p2", OUT, ""), candidate("p3", VAGUE, "")), Collections.<EvidenceVerdict>emptyList(), 1);

        assertEquals("the bundle, a half of two and a half of one", 3, chat.calls.get());
        Set<String> prompts = new LinkedHashSet<String>();
        for (List<ChatMessage> request : chat.requests) {
            prompts.add(request.get(1).getContent());
        }
        assertEquals("the same request at temperature 0 gives the same answer: never sent again", 3, prompts.size());
        assertEquals(Arrays.asList(Kind.FEHLER, Kind.FEHLER, Kind.FEHLER), kinds(result.getVerdicts()));
        for (EvidenceVerdict verdict : result.getVerdicts()) {
            assertTrue(verdict.getReason(), verdict.getReason().contains("gave no valid verdict"));
        }
    }

    @Test
    public void aSinglePassageIsAskedAgainOnlyWhenItsAnswerWasCutOffThenWithTwiceTheBudget() {
        Scripted unreadable = new Scripted(m -> MainModelChatResult.ok("kein JSON"));
        Result first = judge(unreadable, Options.defaults()).judge(QUESTION,
                Collections.singletonList(candidate("p1", IN, "")), Collections.<EvidenceVerdict>emptyList(), 1);
        assertEquals("the same request again would only repeat the answer", 1, unreadable.calls.get());
        assertEquals(Kind.FEHLER, first.getVerdicts().get(0).getKind());

        AtomicInteger n = new AtomicInteger();
        Scripted cut = new Scripted(m -> n.getAndIncrement() == 0
                ? MainModelChatResult.failure(Status.INVALID_RESPONSE, "the answer was cut off at its budget",
                ModelCallMetrics.builder().doneReason("length").build())
                : MainModelChatResult.ok(answers(entry("P1", "", "nichts", "JA", "KEIN"))));
        Result second = judge(cut, Options.defaults()).judge(QUESTION,
                Collections.singletonList(candidate("p1", IN, "")), Collections.<EvidenceVerdict>emptyList(), 1);
        assertEquals(2, cut.calls.get());
        assertEquals(2 * Options.DEFAULT_ANSWER_TOKENS_PER_PASSAGE, cut.tokens);
        assertEquals(Kind.KEIN, second.getVerdicts().get(0).getKind());
    }

    @Test
    public void aCallThatThrowsOrTimesOutTwiceIsFehlerWithItsCauseAndTheCheckGoesOn() {
        AtomicInteger n = new AtomicInteger();
        Scripted chat = new Scripted(m -> {
            if (n.getAndIncrement() == 0) {
                throw new IllegalStateException("connection reset");
            }
            return MainModelChatResult.failure(Status.TIMEOUT, "Read timed out");
        });
        Map<Question, List<Candidate>> work = new LinkedHashMap<Question, List<Candidate>>();
        work.put(QUESTION, Arrays.asList(candidate("p1", IN, ""), candidate("p2", OUT, "")));
        List<Result> results = judge(chat, Options.defaults()).judgeAll(work,
                Collections.<EvidenceVerdict>emptyList(), 1);

        assertEquals("a call without an answer is made once more as it was, and not split", 2, chat.calls.get());
        assertEquals(Arrays.asList(Kind.FEHLER, Kind.FEHLER), kinds(results.get(0).getVerdicts()));
        assertTrue(results.get(0).getVerdicts().get(0).getReason().contains("TIMEOUT"));
    }

    @Test
    public void earlierVerdictsAndRepeatedTextsAreNotAskedAgain() {
        Scripted chat = new Scripted(m -> {
            Matcher labels = Pattern.compile("\\[(P\\d+)]").matcher(m.get(1).getContent());
            List<JsonObject> out = new ArrayList<JsonObject>();
            while (labels.find()) {
                out.add(entry(labels.group(1), "", "nichts", "JA", "KEIN"));
            }
            return MainModelChatResult.ok(answers(out.toArray(new JsonObject[0])));
        });
        EvidenceBundleJudge judge = judge(chat, Options.defaults());
        Result first = judge.judge(QUESTION, Arrays.asList(candidate("p1", IN, ""), candidate("p2", IN, ""),
                candidate("p3", VAGUE, "")), Collections.<EvidenceVerdict>emptyList(), 1);
        assertEquals(1, chat.calls.get());
        assertEquals(3, first.getVerdicts().size());
        assertEquals(1, first.getReused());
        assertTrue(chat.requests.get(0).get(1).getContent().contains("[P2]"));
        assertTrue(!chat.requests.get(0).get(1).getContent().contains("[P3]"));

        Result second = judge.judge(QUESTION, Arrays.asList(candidate("p1", IN, ""), candidate("p4", OUT, "")),
                first.getVerdicts(), 2);
        assertEquals(2, chat.calls.get());
        assertEquals(1, second.getReused());
        assertTrue(!chat.requests.get(1).get(1).getContent().contains("Innenstadt sank"));
    }

    @Test
    public void questionsRunInParallelAndKeepTheirOrder() {
        Scripted chat = new Scripted(m -> MainModelChatResult.ok(answers(entry("P1", "", "nichts", "JA", "KEIN"))));
        Map<Question, List<Candidate>> work = new LinkedHashMap<Question, List<Candidate>>();
        for (int i = 1; i <= 5; i++) {
            work.put(new Question("F0" + i, "Frage " + i), Collections.singletonList(candidate("p" + i, IN + i, "")));
        }
        List<Result> results = judge(chat, Options.defaults().withParallel(3)).judgeAll(work,
                Collections.<EvidenceVerdict>emptyList(), 1);

        assertEquals(5, results.size());
        for (int i = 0; i < 5; i++) {
            assertEquals("F0" + (i + 1), results.get(i).getVerdicts().get(0).getQuestionId());
        }
        assertEquals(5, chat.calls.get());
    }

    @Test
    public void theSchemaAsksForApplicability() {
        JsonObject entry = JsonParser.parseString(EvidenceBundleJudge.schema()).getAsJsonObject()
                .getAsJsonObject("properties").getAsJsonObject("urteile").getAsJsonObject("items");
        assertEquals("[\"nr\",\"zitat\",\"aussage\",\"anwendbar\",\"urteil\"]", entry.get("required").toString());
        assertEquals("[\"JA\",\"NEIN\",\"UNKLAR\"]",
                entry.getAsJsonObject("properties").getAsJsonObject("anwendbar").get("enum").toString());
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static EvidenceBundleJudge judge(Scripted chat, Options options) {
        return new EvidenceBundleJudge(chat, FENCE, "de", options, null);
    }

    private static Candidate candidate(String id, String text, String heading) {
        return new Candidate(new Passage(id, "s-" + id, URL, "stadt.example", text), heading,
                "Stadtverwaltung, Bericht 2025");
    }

    private static JsonObject entry(String nr, String quote, String statement, String applies, String verdict) {
        JsonObject json = new JsonObject();
        json.addProperty("nr", nr);
        json.addProperty("zitat", quote);
        json.addProperty("aussage", statement);
        json.addProperty("anwendbar", applies);
        json.addProperty("urteil", verdict);
        return json;
    }

    private static String answers(JsonObject... entries) {
        JsonArray list = new JsonArray();
        for (JsonObject entry : entries) {
            list.add(entry);
        }
        JsonObject top = new JsonObject();
        top.add("urteile", list);
        return top.toString();
    }

    private static List<String> ids(List<EvidenceVerdict> verdicts) {
        List<String> out = new ArrayList<String>();
        for (EvidenceVerdict verdict : verdicts) {
            out.add(verdict.getPassageId());
        }
        return out;
    }

    private static List<Kind> kinds(List<EvidenceVerdict> verdicts) {
        List<Kind> out = new ArrayList<Kind>();
        for (EvidenceVerdict verdict : verdicts) {
            out.add(verdict.getKind());
        }
        return out;
    }
}
