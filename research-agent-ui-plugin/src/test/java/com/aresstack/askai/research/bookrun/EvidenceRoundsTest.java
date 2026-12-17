package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.evidence.EvidenceJudge;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The evidence check reading in rounds, behind a real {@link EvidenceBundleJudge} and a scripted model: a context so
 * small that one call holds one passage, so every round reads one passage per short question. A passage whose text
 * holds "Antwort" is direct evidence, any other none. The texts are made up for this test (a garden pond), not taken
 * from any source.
 */
public class EvidenceRoundsTest {

    private static final ResearchFence FENCE = new ResearchFence("Ein Ratgeber über Gartenteiche.", "",
            Collections.singletonList("Gartenteich"), Collections.<String>emptyList(), "Deutschland", "");
    private static final Pattern BLOCK = Pattern.compile("\\[(P\\d+)][^\\n]*\\n(?:[^\\n]*\\n)*?\"\"\"\\n(.*?)( …)?"
            + "\\n\"\"\"", Pattern.DOTALL);
    private static final String QUESTION_LINE = "Frage, die das Buch beantworten muss:\n";

    /** Tiers by source id; a source not named is of the second tier. */
    private final Map<String, Integer> tiers = new HashMap<String, Integer>();
    private final Function<String, Integer> tierOf = id -> tiers.containsKey(id) ? tiers.get(id) : 2;

    @Test
    public void aQuestionStopsWhenTheRuleIsMetAndReadsNoFurther() {
        Script script = new Script();
        EvidenceBundleJudge judge = judge(script);
        Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> ordered = ordered(
                question("F1", "Wie tief muss ein Gartenteich sein?", "a1:Antwort", "a2:Antwort", "a3:Antwort",
                        "a4:Antwort"));
        assertEquals("the case of this test: one call holds one passage", 1,
                judge.fitting(ordered.keySet().iterator().next(), ordered.values().iterator().next(), 1).size());

        EvidenceRounds.Outcome outcome = new EvidenceRounds(6, 2, 2, 3).read(judge, ordered,
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.REGEL_ERFUELLT, reading.getEnd());
        assertEquals("the first call, then one round", 2, reading.getCalls());
        assertEquals(2, reading.getPassages());
        assertEquals(2, reading.getModelCalls());
        assertEquals(2, script.callsOf("Wie tief muss ein Gartenteich sein?"));
        assertEquals(Arrays.asList("a1", "a2"), passageIds(outcome.getVerdicts()));
        assertEquals(1, outcome.getRounds());
        assertEquals("2 Passagen in 2 Aufrufen, Regel erfüllt", reading.describe());
    }

    @Test
    public void aShortQuestionGoesOnRoundByRoundUpToTheCap() {
        Script script = new Script();
        EvidenceRounds.Outcome outcome = new EvidenceRounds(4, 2, 2, 3).read(judge(script), ordered(
                question("F1", "Welche Pflanzen reinigen das Wasser?", "b1", "b2", "b3", "b4", "b5", "b6", "b7")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.DECKEL, reading.getEnd());
        assertEquals("the cap counts the first call too", 4, reading.getCalls());
        assertEquals(4, reading.getPassages());
        assertEquals(4, script.callsOf("Welche Pflanzen reinigen das Wasser?"));
        assertEquals(3, outcome.getRounds());
        assertEquals("4 Passagen in 4 Aufrufen, Deckel erreicht", reading.describe());
        assertTrue("without direct evidence nothing is padded", kinds(outcome.getVerdicts())
                .equals(Collections.singleton(EvidenceVerdict.Kind.KEIN)));
    }

    @Test
    public void aQuestionWhoseCandidatesAreAllReadEndsThere() {
        Script script = new Script();
        EvidenceRounds.Outcome outcome = new EvidenceRounds(6, 2, 2, 3).read(judge(script), ordered(
                question("F1", "Braucht ein Teich eine Pumpe?", "c1", "c2:Antwort", "c3")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.KORB_ERSCHOEPFT, reading.getEnd());
        assertEquals(3, reading.getCalls());
        assertEquals(3, reading.getPassages());
        assertEquals("1 direct evidence text is not 2: the question stays short", 1,
                count(outcome.getVerdicts(), EvidenceVerdict.Kind.BELEGT));
        assertEquals("3 Passagen in 3 Aufrufen, Korb erschöpft", reading.describe());
    }

    /**
     * Three questions at once: the one that has what it needs gets no further call, the one whose candidates are read
     * none either, the short one goes on to the cap. Every round asks only the questions still short.
     */
    @Test
    public void onlyTheQuestionsStillShortGetFurtherCalls() {
        Script script = new Script();
        List<String> log = new ArrayList<String>();
        EvidenceRounds.Outcome outcome = new EvidenceRounds(4, 2, 2, 3).read(judge(script), ordered(
                question("F1", "Wie tief muss ein Gartenteich sein?", "a1:Antwort", "a2:Antwort", "a3:Antwort"),
                question("F2", "Welche Pflanzen reinigen das Wasser?", "b1", "b2", "b3", "b4", "b5", "b6"),
                question("F3", "Braucht ein Teich eine Pumpe?", "c1", "c2", "c3")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, () -> false, log::add);

        assertEquals(2, script.callsOf("Wie tief muss ein Gartenteich sein?"));
        assertEquals(4, script.callsOf("Welche Pflanzen reinigen das Wasser?"));
        assertEquals(3, script.callsOf("Braucht ein Teich eine Pumpe?"));
        assertEquals(Arrays.asList(
                "book run: evidence round 2: 3 of 3 questions still short of 2 direct evidence texts from 2 sources",
                "book run: evidence round 3: 2 of 3 questions still short of 2 direct evidence texts from 2 sources",
                "book run: evidence round 4: 1 of 3 questions still short of 2 direct evidence texts from 2 sources"),
                log);
        assertEquals(Arrays.asList(EvidenceRounds.End.REGEL_ERFUELLT, EvidenceRounds.End.DECKEL,
                EvidenceRounds.End.KORB_ERSCHOEPFT), ends(outcome));
        assertEquals(3, outcome.getRounds());
        EvidenceRounds.Totals totals = EvidenceRounds.totals(outcome.getReadings().values());
        assertEquals(9, totals.getCalls());
        assertEquals(9, totals.getPassages());
        assertEquals(9, totals.getModelCalls());
        assertEquals("3 Fragen: 9 Passagen in 9 Aufrufen; Regel erfüllt bei 1, Deckel erreicht bei 1, Korb "
                + "erschöpft bei 1", totals.describe());
        assertEquals("book run: evidence check read 9 passages in 9 calls for 3 questions: rule met for 1, cap "
                + "reached for 1, candidates used up for 1", "book run: " + BookRun.readingsNote(
                outcome.getReadings().values()));
    }

    /** The rule asks one source of the first tier: two texts from two sources of the third and second are short. */
    @Test
    public void theRuleAsksForASourceOfTheTierItNames() {
        tiers.put("s-d1", 3);
        tiers.put("s-d2", 2);
        tiers.put("s-d3", 1);
        EvidenceRounds rule = new EvidenceRounds(6, 2, 2, 1);
        EvidenceRounds.Outcome outcome = rule.read(judge(new Script()), ordered(
                question("F1", "Wann darf man Fische einsetzen?", "d1:Antwort", "d2:Antwort", "d3:Antwort", "d4")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.REGEL_ERFUELLT, reading.getEnd());
        assertEquals("met only with the authority's passage", 3, reading.getCalls());
        List<EvidenceVerdict> two = outcome.getVerdicts().subList(0, 2);
        assertFalse(rule.met(two, tierOf));
        assertTrue(new EvidenceRounds(6, 2, 2, 2).met(two, tierOf));
        assertTrue("the last tier asks nothing", new EvidenceRounds(6, 2, 2, 3).met(two, tierOf));
        assertTrue("an unknown source counts as the second tier", new EvidenceRounds(6, 2, 2, 2).met(two,
                id -> null));
    }

    /**
     * A text counts once, for the source the check gave it: the same text on further sources adds no evidence, the
     * verdict the check takes over for it in a later round is not recorded again, and the repeats take no room in the
     * call of a round: with a cap of two calls the second call still reaches the next new text.
     */
    @Test
    public void aTextCountsOnceWhateverSourceCarriesItAndIsNotRecordedTwice() {
        Script script = new Script();
        EvidenceRounds.Outcome outcome = new EvidenceRounds(2, 2, 2, 3).read(judge(script), ordered(
                question("F1", "Wie hält man Algen fern?", "e1:Antwort=gleich", "e2:Antwort=gleich",
                        "e5:Antwort=gleich", "e6:Antwort=gleich", "e3:Antwort")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.REGEL_ERFUELLT, reading.getEnd());
        assertEquals("the repeats ride along in the second call", 2, reading.getCalls());
        assertEquals(5, reading.getPassages());
        assertEquals(2, reading.getModelCalls());
        assertEquals(2, script.callsOf("Wie hält man Algen fern?"));
        assertEquals(Arrays.asList("e1", "e3"), passageIds(outcome.getVerdicts()));
        assertEquals(2, identities(outcome.getVerdicts()));

        // what is left only repeats a judged text: the reading ends without a call
        Script repeats = new Script();
        EvidenceRounds.Reading ended = new EvidenceRounds(6, 2, 2, 3).read(judge(repeats), ordered(
                question("F1", "Wie hält man Algen fern?", "e1:Antwort=gleich", "e2:Antwort=gleich")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null).getReadings().get("F1");
        assertEquals("2 Passagen in 1 Aufruf, Korb erschöpft", ended.describe());
        assertEquals(1, repeats.callsOf("Wie hält man Algen fern?"));

        // the first reading keeps what the check has always given: the same text twice in it gives its verdict twice
        Script first = new Script();
        EvidenceRounds.Outcome once = EvidenceRounds.none().read(judge(first), ordered(
                question("F1", "Wie hält man Algen fern?", "e1:Antwort=gleich", "e2:Antwort=gleich", "e3")),
                Collections.<EvidenceJudge.Question>emptySet(), 3, tierOf, null, null);
        assertEquals(3, once.getVerdicts().size());
        assertEquals(2, identities(once.getVerdicts()));
        assertEquals(2, first.callsOf("Wie hält man Algen fern?"));
    }

    @Test
    public void withoutRoundsTheFirstReadingIsAllAndTheRuleIsOnlyCounted() {
        Script script = new Script();
        EvidenceRounds none = EvidenceRounds.none();
        assertFalse(none.roundsAfter(2));
        assertEquals(2, none.capOf(2));
        EvidenceRounds.Outcome outcome = none.read(judge(script), ordered(
                question("F1", "Welche Pflanzen reinigen das Wasser?", "b1", "b2", "b3", "b4"),
                question("F2", "Wie tief muss ein Gartenteich sein?", "a1:Antwort", "a2:Antwort")),
                Collections.<EvidenceJudge.Question>emptySet(), 2, tierOf, null, null);

        assertEquals(0, outcome.getRounds());
        assertEquals(2, script.callsOf("Welche Pflanzen reinigen das Wasser?"));
        assertEquals("2 Passagen in 2 Aufrufen, Deckel erreicht", outcome.getReadings().get("F1").describe());
        assertEquals("the default rule asks 6 texts: two are short, and the candidates are read",
                EvidenceRounds.End.KORB_ERSCHOEPFT, outcome.getReadings().get("F2").getEnd());
        assertTrue(new EvidenceRounds(0, 2, 2, 3).read(judge(new Script()), ordered(
                question("F2", "Wie tief muss ein Gartenteich sein?", "a1:Antwort", "a2:Antwort", "a3")),
                Collections.<EvidenceJudge.Question>emptySet(), 2, tierOf, null, null).getReadings().get("F2")
                .getEnd() == EvidenceRounds.End.REGEL_ERFUELLT);
    }

    @Test
    public void theDefaultsAreTheRuleTheArchitectSet() {
        EvidenceRounds rounds = EvidenceRounds.defaults();
        assertEquals(6, rounds.getMaxCalls());
        assertEquals(6, rounds.getMinDirect());
        assertEquals(3, rounds.getMinSources());
        assertEquals(2, rounds.getGoodTier());
        assertTrue(rounds.roundsAfter(2));
        assertEquals(6, rounds.capOf(2));
        assertEquals("a first reading beyond the cap is the cap", 8, rounds.capOf(8));
        assertFalse(rounds.roundsAfter(6));
        EvidenceRounds bounds = new EvidenceRounds(-1, 0, 0, 9);
        assertEquals(Arrays.asList(0, 1, 1, 3), Arrays.asList(bounds.getMaxCalls(), bounds.getMinDirect(),
                bounds.getMinSources(), bounds.getGoodTier()));
    }

    /** A question of a group reads its group whole in the first reading and has no round. */
    @Test
    public void aQuestionReadWholeHasNoRound() {
        Script script = new Script();
        Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> ordered = ordered(
                question("F1", "Welche Pflanzen reinigen das Wasser?", "b1", "b2", "b3", "b4", "b5"));
        EvidenceRounds.Outcome outcome = EvidenceRounds.defaults().read(judge(script), ordered, ordered.keySet(), 2,
                tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.KORB_ERSCHOEPFT, reading.getEnd());
        assertEquals("one call per passage on this context", 5, reading.getCalls());
        assertEquals(5, reading.getPassages());
        assertEquals(0, outcome.getRounds());
    }

    /** A stop asked before a round ends the reading where it is; the short questions end at what they read. */
    @Test
    public void aStopEndsTheReadingBeforeTheNextRound() {
        Script script = new Script();
        List<String> log = new ArrayList<String>();
        EvidenceRounds.Outcome outcome = EvidenceRounds.defaults().read(judge(script), ordered(
                question("F1", "Welche Pflanzen reinigen das Wasser?", "b1", "b2", "b3", "b4", "b5")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, () -> true, log::add);

        assertEquals(0, outcome.getRounds());
        assertTrue(log.isEmpty());
        assertEquals(1, script.callsOf("Welche Pflanzen reinigen das Wasser?"));
        assertEquals(EvidenceRounds.End.DECKEL, outcome.getReadings().get("F1").getEnd());
    }

    /** A call the model does not answer leaves its passage without a verdict: counted, never evidence. */
    @Test
    public void aFailedCallIsCountedAndIsNoEvidence() {
        Script script = new Script();
        script.failing.add("Braucht ein Teich eine Pumpe?");
        EvidenceRounds.Outcome outcome = new EvidenceRounds(3, 1, 1, 3).read(judge(script), ordered(
                question("F1", "Braucht ein Teich eine Pumpe?", "c1:Antwort", "c2:Antwort", "c3:Antwort", "c4"),
                question("F2", "Wie tief muss ein Gartenteich sein?", "a1:Antwort", "a2")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        assertEquals(Collections.singleton("F1"), outcome.getFailedQuestions());
        assertEquals(3, outcome.getWithoutVerdict());
        EvidenceRounds.Reading failed = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.DECKEL, failed.getEnd());
        assertEquals(3, failed.getCalls());
        assertEquals("a call without an answer is made once more", 6, failed.getModelCalls());
        assertEquals(EvidenceRounds.End.REGEL_ERFUELLT, outcome.getReadings().get("F2").getEnd());
        assertEquals(1, outcome.getReadings().get("F2").getCalls());
    }

    /** The rule asks for sources: three texts from one source and a fourth from a second meet two sources. */
    @Test
    public void theRuleCountsTheSourcesOfTheTexts() {
        EvidenceRounds.Outcome outcome = new EvidenceRounds(6, 2, 2, 3).read(judge(new Script()), ordered(
                question("F1", "Wie überwintern Fische?", "x1:Antwort@eins", "x2:Antwort@eins", "x3:Antwort@eins",
                        "y1:Antwort@zwei", "y2:Antwort@drei")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.REGEL_ERFUELLT, reading.getEnd());
        assertEquals("three texts of one source are one source: on to the second source", 4, reading.getCalls());
        assertFalse(new EvidenceRounds(6, 2, 2, 3).met(outcome.getVerdicts().subList(0, 3), tierOf));
    }

    /**
     * The same text twice in the first reading gives its verdict twice, as the check always did, and counts once:
     * the question reads on.
     */
    @Test
    public void aTextTwiceInTheFirstReadingCountsOnce() {
        Script script = new Script();
        EvidenceRounds.Outcome outcome = new EvidenceRounds(6, 2, 1, 3).read(judge(script), ordered(
                question("F1", "Wie hält man Algen fern?", "e1:Antwort=gleich", "e2:Antwort=gleich", "e3",
                        "e4:Antwort")),
                Collections.<EvidenceJudge.Question>emptySet(), 2, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals("one text after the first reading: two more calls to the second", 4, reading.getCalls());
        assertEquals(EvidenceRounds.End.REGEL_ERFUELLT, reading.getEnd());
        assertEquals(Arrays.asList("e1", "e1", "e3", "e4"), passageIds(outcome.getVerdicts()));
    }

    /** The stop is asked before every round, not only before the first. */
    @Test
    public void theStopIsAskedBeforeEveryRound() {
        Script script = new Script();
        AtomicInteger asked = new AtomicInteger();
        EvidenceRounds.Outcome outcome = EvidenceRounds.defaults().read(judge(script), ordered(
                question("F1", "Welche Pflanzen reinigen das Wasser?", "b1", "b2", "b3", "b4", "b5")),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, () -> asked.incrementAndGet() > 1, null);

        assertEquals(1, outcome.getRounds());
        assertEquals(2, outcome.getReadings().get("F1").getCalls());
        assertEquals(2, script.callsOf("Welche Pflanzen reinigen das Wasser?"));
        assertEquals(2, asked.get());
    }

    @Test
    public void aRoundLeavesASmallRemainderCallToTheNextRound() {
        Script script = new Script();
        String text = "Welche Pflanzen reinigen das Wasser?";
        Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> ordered = ordered(
                question("F1", text, numbered("b", 30)));
        EvidenceBundleJudge judge = holdingFive(script, ordered);

        EvidenceRounds.Outcome outcome = new EvidenceRounds(2, 2, 2, 3).read(judge, ordered,
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals(EvidenceRounds.End.DECKEL, reading.getEnd());
        assertEquals("the first reading, then one round", 2, reading.getCalls());
        assertEquals("the first reading as before: the five the context holds; the round: one whole answer",
                9, reading.getPassages());
        assertEquals("two calls for the five of the first reading, one for the round, no remainder call", 3,
                script.callsOf(text));
        assertEquals(3, reading.getModelCalls());
        assertEquals(Arrays.asList("b1", "b2", "b3", "b4", "b5", "b6", "b7", "b8", "b9"),
                passageIds(outcome.getVerdicts()));
    }

    @Test
    public void theLastNewTextsOfAQuestionAreReadInOneRoundRemainderOrNot() {
        Script script = new Script();
        String text = "Welche Pflanzen reinigen das Wasser?";
        Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> ordered = ordered(
                question("F1", text, numbered("b", 10)));
        EvidenceBundleJudge judge = holdingFive(script, ordered);

        EvidenceRounds.Outcome outcome = new EvidenceRounds(2, 2, 2, 3).read(judge, ordered,
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);

        EvidenceRounds.Reading reading = outcome.getReadings().get("F1");
        assertEquals("all ten read within the cap of two calls", EvidenceRounds.End.KORB_ERSCHOEPFT,
                reading.getEnd());
        assertEquals(2, reading.getCalls());
        assertEquals(10, reading.getPassages());
        assertEquals(4, script.callsOf(text));
    }

    @Test
    public void onlyARemainderOfLessThanHalfAnAnswerIsLeftToTheNextRound() {
        assertEquals("16,384 tokens: about 58 new texts, one answer 51", 51,
                EvidenceRounds.withoutSmallRemainder(58, 51));
        assertEquals("131,072 tokens: nine whole answers", 459, EvidenceRounds.withoutSmallRemainder(460, 51));
        assertEquals("a remainder of 25 is less than half an answer", 51, EvidenceRounds.withoutSmallRemainder(76, 51));
        assertEquals("a remainder of 26 is read", 77, EvidenceRounds.withoutSmallRemainder(77, 51));
        assertEquals("about 24,576 tokens: a second call of 37 is read", 88,
                EvidenceRounds.withoutSmallRemainder(88, 51));
        assertEquals(101, EvidenceRounds.withoutSmallRemainder(101, 51));
        assertEquals(102, EvidenceRounds.withoutSmallRemainder(102, 51));
        assertEquals("one answer holds all the context holds", 25, EvidenceRounds.withoutSmallRemainder(25, 51));
        assertEquals(51, EvidenceRounds.withoutSmallRemainder(51, 51));
        assertEquals(1, EvidenceRounds.withoutSmallRemainder(1, 51));
        assertEquals(0, EvidenceRounds.withoutSmallRemainder(0, 51));
        assertEquals("one answer of one passage leaves nothing", 7, EvidenceRounds.withoutSmallRemainder(7, 1));
    }

    // ------------------------------------------------------------------------------------------------- kept verdicts

    /**
     * Round 4 of 11.12.2026: the second book kept the outline, the check judged again and a question answered from 3
     * sources lost all of them. With the verdicts of the last run a text keeps its verdict whatever the model would
     * say now, and the model is asked only for the text without one; the rule counts the kept verdicts from the start.
     */
    @Test
    public void aKeptVerdictStandsForItsTextAndOnlyTextsWithoutOneAreAsked() {
        Object[] before = question("F1", "Wie tief muss ein Gartenteich sein?", "a1:Antwort", "a2:Antwort", "b1",
                "b2");
        EvidenceRounds.Outcome first = new EvidenceRounds(6, 3, 3, 3).read(judge(new Script()), ordered(before),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);
        assertEquals(2, count(first.getVerdicts(), EvidenceVerdict.Kind.BELEGT));

        Script doubting = new Script();
        doubting.doubting = true;
        Object[] now = question("F1", "Wie tief muss ein Gartenteich sein?", "n1", "a1:Antwort", "a2:Antwort", "b1",
                "b2");
        EvidenceRounds.Outcome second = new EvidenceRounds(6, 3, 3, 3).read(judge(doubting), ordered(now),
                Collections.<EvidenceJudge.Question>emptySet(), 1, first.getVerdicts(), tierOf, null, null);

        assertEquals("the kept direct evidence stands", 2, count(second.getVerdicts(), EvidenceVerdict.Kind.BELEGT));
        assertEquals("only the new text is asked", 1, doubting.callsOf("Wie tief muss ein Gartenteich sein?"));
        EvidenceRounds.Reading reading = second.getReadings().get("F1");
        assertEquals(4, reading.getKept());
        assertEquals(1, reading.getFresh());
        assertEquals("the first reading asked one text in one call", 1, reading.getCalls());
        assertEquals(EvidenceRounds.End.KORB_ERSCHOEPFT, reading.getEnd());
        assertEquals("5 Passagen in 1 Aufruf, 4 Urteile aus dem letzten Lauf, Korb erschöpft", reading.describe());
        assertEquals("in the order of the reading: the new text on the nearest candidate first, as without them",
                Arrays.asList("n1", "a1", "a2", "b1", "b2"), passageIds(second.getVerdicts()));
        assertEquals("every verdict is recorded once", 5, identities(second.getVerdicts()));
        EvidenceRounds.Totals totals = EvidenceRounds.totals(second.getReadings().values());
        assertEquals(4, totals.getKept());
        assertEquals(1, totals.getFresh());

        // without them the same model loses the answer: what the kept verdicts guard against
        Script control = new Script();
        control.doubting = true;
        EvidenceRounds.Outcome lost = new EvidenceRounds(6, 3, 3, 3).read(judge(control), ordered(now),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);
        assertEquals(0, count(lost.getVerdicts(), EvidenceVerdict.Kind.BELEGT));
        assertEquals(5, control.callsOf("Wie tief muss ein Gartenteich sein?"));
        assertEquals(0, lost.getReadings().get("F1").getKept());
        assertEquals(5, lost.getReadings().get("F1").getFresh());
    }

    /** Kept verdicts that meet the rule end the reading after the first reading, wherever their texts stand. */
    @Test
    public void theRuleCountsKeptVerdictsFromTheStart() {
        Object[] before = question("F1", "Wie tief muss ein Gartenteich sein?", "a1:Antwort", "a2:Antwort",
                "a3:Antwort");
        EvidenceRounds.Outcome first = new EvidenceRounds(6, 3, 3, 3).read(judge(new Script()), ordered(before),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);
        assertEquals(EvidenceRounds.End.REGEL_ERFUELLT, first.getReadings().get("F1").getEnd());

        Script script = new Script();
        Object[] now = question("F1", "Wie tief muss ein Gartenteich sein?", "n1", "n2", "n3", "a1:Antwort",
                "a2:Antwort", "a3:Antwort");
        EvidenceRounds.Outcome second = new EvidenceRounds(6, 3, 3, 3).read(judge(script), ordered(now),
                Collections.<EvidenceJudge.Question>emptySet(), 1, first.getVerdicts(), tierOf, null, null);

        EvidenceRounds.Reading reading = second.getReadings().get("F1");
        assertEquals("the kept texts stand far behind the first reading and still count",
                EvidenceRounds.End.REGEL_ERFUELLT, reading.getEnd());
        assertEquals(1, reading.getCalls());
        assertEquals(1, script.callsOf("Wie tief muss ein Gartenteich sein?"));
        assertEquals(0, second.getRounds());
        assertEquals(3, count(second.getVerdicts(), EvidenceVerdict.Kind.BELEGT));
    }

    /**
     * A kept verdict stands on the passage that carries its text now (another source may carry it after the first was
     * taken out of the basket); one whose text is no candidate any more is not taken and not counted.
     */
    @Test
    public void aKeptVerdictIsTakenOnThePassageThatCarriesItsTextNow() {
        Object[] before = question("F1", "Wie tief muss ein Gartenteich sein?", "a1:Antwort=tief@alt",
                "a2:Antwort=flach@weg");
        EvidenceRounds.Outcome first = new EvidenceRounds(6, 1, 1, 3).read(judge(new Script()), ordered(before),
                Collections.<EvidenceJudge.Question>emptySet(), 2, tierOf, null, null);
        assertEquals(2, count(first.getVerdicts(), EvidenceVerdict.Kind.BELEGT));

        Script doubting = new Script();
        doubting.doubting = true;
        Object[] now = question("F1", "Wie tief muss ein Gartenteich sein?", "x9:Antwort=tief@neu", "b1");
        EvidenceRounds.Outcome second = new EvidenceRounds(6, 1, 1, 3).read(judge(doubting), ordered(now),
                Collections.<EvidenceJudge.Question>emptySet(), 1, first.getVerdicts(), tierOf, null, null);

        List<EvidenceVerdict> direct = new ArrayList<EvidenceVerdict>();
        for (EvidenceVerdict verdict : second.getVerdicts()) {
            if (verdict.getKind() == EvidenceVerdict.Kind.BELEGT) {
                direct.add(verdict);
            }
        }
        assertEquals("the text of the passage that left the basket is not taken", 1, direct.size());
        assertEquals("x9", direct.get(0).getPassageId());
        assertEquals("s-neu", direct.get(0).getSourceId());
        assertEquals("https://neu.example/teich", direct.get(0).getSourceUrl());
        assertEquals("the quote of the kept verdict", first.getVerdicts().get(0).getQuote(), direct.get(0).getQuote());
        assertEquals(1, second.getReadings().get("F1").getKept());
        assertEquals("the kept verdict meets the rule of one text: the first reading holds only it, nothing is asked",
                0, doubting.callsOf("Wie tief muss ein Gartenteich sein?"));
        assertEquals(EvidenceRounds.End.REGEL_ERFUELLT, second.getReadings().get("F1").getEnd());
        assertEquals(0, second.getReadings().get("F1").getCalls());
    }

    /**
     * A kept FEHLER is no verdict: its text is asked again. A verdict of another question on the same text is not
     * taken: a verdict holds for its question.
     */
    @Test
    public void aKeptFailureIsAskedAgainAndAnotherQuestionsVerdictIsNotTaken() {
        Script failing = new Script();
        failing.failing.add("Wie tief muss ein Gartenteich sein?");
        Object[] f1 = question("F1", "Wie tief muss ein Gartenteich sein?", "a1:Antwort");
        Object[] f2 = question("F2", "Wie groß muss ein Gartenteich sein?", "a1:Antwort");
        EvidenceRounds.Outcome first = new EvidenceRounds(6, 1, 1, 3).read(judge(failing), ordered(f1, f2),
                Collections.<EvidenceJudge.Question>emptySet(), 1, tierOf, null, null);
        assertEquals(Collections.singleton("F1"), first.getFailedQuestions());

        Script script = new Script();
        EvidenceRounds.Outcome second = new EvidenceRounds(6, 1, 1, 3).read(judge(script), ordered(f1),
                Collections.<EvidenceJudge.Question>emptySet(), 1, first.getVerdicts(), tierOf, null, null);
        assertEquals("the failed text is asked again", 1, script.callsOf("Wie tief muss ein Gartenteich sein?"));
        assertEquals(0, second.getReadings().get("F1").getKept());
        assertEquals(1, count(second.getVerdicts(), EvidenceVerdict.Kind.BELEGT));
        assertTrue(second.getFailedQuestions().isEmpty());
    }

    /**
     * In the first reading a kept text rides along: it is recorded once, before the reading, and the calls of the
     * reading are the calls of the texts asked.
     */
    @Test
    public void aKeptTextInTheFirstReadingRidesAlongAndIsRecordedOnce() {
        Object[] before = question("F1", "Welche Pflanzen reinigen das Wasser?", "a1:Antwort", "a2:Antwort");
        EvidenceRounds.Outcome first = EvidenceRounds.none().read(judge(new Script()), ordered(before),
                Collections.<EvidenceJudge.Question>emptySet(), 2, tierOf, null, null);

        Script script = new Script();
        Object[] now = question("F1", "Welche Pflanzen reinigen das Wasser?", "a1:Antwort", "n1", "a2:Antwort");
        EvidenceRounds.Outcome second = EvidenceRounds.none().read(judge(script), ordered(now),
                Collections.<EvidenceJudge.Question>emptySet(), 3, first.getVerdicts(), tierOf, null, null);

        EvidenceRounds.Reading reading = second.getReadings().get("F1");
        assertEquals("the same candidates as without kept verdicts", 3, reading.getPassages());
        assertEquals("only n1 is asked, in one call", 1, reading.getCalls());
        assertEquals(1, script.callsOf("Welche Pflanzen reinigen das Wasser?"));
        assertEquals("in the order of the candidates", Arrays.asList("a1", "n1", "a2"),
                passageIds(second.getVerdicts()));
        assertEquals(3, identities(second.getVerdicts()));
        assertEquals(2, reading.getKept());
        assertEquals(1, reading.getFresh());
    }

    /**
     * Review of A13: the order of the verdicts is the order the writer's pack is cut in, so a question with kept
     * verdicts gets them back in the order of its candidates (new direct evidence on the nearest candidate first), in
     * the places its verdicts hold in the list; a question without kept verdicts keeps its order.
     */
    @Test
    public void keptVerdictsStandInTheOrderOfTheReadingAndEachQuestionKeepsItsPlaces() {
        Object[] f1 = question("F1", "Wie tief muss ein Gartenteich sein?", "a1:Antwort", "a2:Antwort");
        EvidenceRounds.Outcome first = EvidenceRounds.none().read(judge(new Script()), ordered(f1),
                Collections.<EvidenceJudge.Question>emptySet(), 2, tierOf, null, null);

        Object[] f1now = question("F1", "Wie tief muss ein Gartenteich sein?", "n1:Antwort=neu", "a1:Antwort",
                "a2:Antwort");
        Object[] f2 = question("F2", "Wie groß muss ein Gartenteich sein?", "c1:Antwort=gross", "c2");
        EvidenceRounds.Outcome second = EvidenceRounds.none().read(judge(new Script()), ordered(f1now, f2),
                Collections.<EvidenceJudge.Question>emptySet(), 3, first.getVerdicts(), tierOf, null, null);
        List<String> ids = passageIds(second.getVerdicts());
        assertEquals(2, second.getReadings().get("F1").getKept());
        assertEquals("F1 in the order of its candidates", Arrays.asList("n1", "a1", "a2"), only(ids, "n1", "a1",
                "a2"));
        assertEquals("F2 as read", Arrays.asList("c1", "c2"), only(ids, "c1", "c2"));
        assertEquals("F1's verdicts hold the first places, where its kept verdicts were recorded",
                Arrays.asList("n1", "a1", "a2", "c1", "c2"), ids);

        // F2 read first: F1's places are spread (its kept verdicts first, its new one after F2), and F2 keeps the
        // order the check gave it, the copy of a repeated text last, although that is not the order of its passages
        Object[] f2twice = question("F2", "Wie groß muss ein Gartenteich sein?", "c1:Antwort=gross", "c2",
                "c3:Antwort=gross");
        EvidenceRounds.Outcome third = EvidenceRounds.none().read(judge(new Script()), ordered(f2twice, f1now),
                Collections.<EvidenceJudge.Question>emptySet(), 3, first.getVerdicts(), tierOf, null, null);
        assertEquals("each question keeps its places; only F1's verdicts change places among them",
                Arrays.asList("n1", "a1", "c1", "c2", "c1", "a2"), passageIds(third.getVerdicts()));
    }

    private static List<String> only(List<String> ids, String... keep) {
        List<String> out = new ArrayList<String>();
        for (String id : ids) {
            if (Arrays.asList(keep).contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    /** Candidate ids {@code prefix1} to {@code prefixN}. */
    private static String[] numbered(String prefix, int n) {
        String[] ids = new String[n];
        for (int i = 0; i < n; i++) {
            ids[i] = prefix + (i + 1);
        }
        return ids;
    }

    /** The judge with the smallest context that holds five of these passages in one call; one answer holds four. */
    private static EvidenceBundleJudge holdingFive(Script script,
                                                   Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> ordered) {
        EvidenceJudge.Question asked = ordered.keySet().iterator().next();
        for (int tokens = 1024; tokens < 20000; tokens += 16) {
            EvidenceBundleJudge judge = new EvidenceBundleJudge(script, FENCE, "de",
                    EvidenceBundleJudge.Options.defaults().withContextTokens(tokens).withMaxAnswerTokens(640), null);
            if (judge.fitting(asked, ordered.get(asked), 1).size() == 5) {
                assertEquals("the case of this test: one answer holds four passages", 4, judge.passagesPerAnswer());
                return judge;
            }
        }
        throw new AssertionError("the case of this test: no context holds exactly five passages");
    }

    // ------------------------------------------------------------------------------------------------- helpers

    private static EvidenceBundleJudge judge(Script script) {
        return new EvidenceBundleJudge(script, FENCE, "de", EvidenceBundleJudge.Options.defaults()
                .withContextTokens(1024), null);
    }

    /**
     * A question and its candidates, nearest first. A candidate is {@code id} or {@code id:text}, either with
     * {@code @source}: the source is {@code s-<source>} ({@code s-<id>} without one), the text "Antwort" makes it
     * direct evidence, {@code =word} gives two candidates the same text.
     */
    private static Object[] question(String id, String text, String... candidates) {
        List<EvidenceBundleJudge.Candidate> list = new ArrayList<EvidenceBundleJudge.Candidate>();
        for (String full : candidates) {
            String spec = full.contains("@") ? full.substring(0, full.indexOf('@')) : full;
            String[] parts = spec.split(":", 2);
            String passageId = parts[0];
            String source = full.contains("@") ? full.substring(full.indexOf('@') + 1) : passageId;
            String body = parts.length > 1 ? parts[1] : "";
            String same = body.contains("=") ? body.substring(body.indexOf('=') + 1) : passageId;
            String passage = (body.startsWith("Antwort") ? "Im Gartenteich gilt die Antwort " + same
                    : "Im Gartenteich steht nichts dazu bei " + same) + ". Mehr steht hier nicht.";
            list.add(new EvidenceBundleJudge.Candidate(new EvidenceJudge.Passage(passageId, "s-" + source,
                    "https://" + source + ".example/teich", source + ".example", passage), "",
                    "Ratgeber"));
        }
        return new Object[]{new EvidenceJudge.Question(id, text), list};
    }

    @SuppressWarnings("unchecked")
    private static Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> ordered(Object[]... questions) {
        Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> out =
                new LinkedHashMap<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>>();
        for (Object[] question : questions) {
            out.put((EvidenceJudge.Question) question[0], (List<EvidenceBundleJudge.Candidate>) question[1]);
        }
        return out;
    }

    private static List<String> passageIds(List<EvidenceVerdict> verdicts) {
        List<String> out = new ArrayList<String>();
        for (EvidenceVerdict verdict : verdicts) {
            out.add(verdict.getPassageId());
        }
        return out;
    }

    private static Set<EvidenceVerdict.Kind> kinds(List<EvidenceVerdict> verdicts) {
        Set<EvidenceVerdict.Kind> out = new LinkedHashSet<EvidenceVerdict.Kind>();
        for (EvidenceVerdict verdict : verdicts) {
            out.add(verdict.getKind());
        }
        return out;
    }

    private static int count(List<EvidenceVerdict> verdicts, EvidenceVerdict.Kind kind) {
        int out = 0;
        for (EvidenceVerdict verdict : verdicts) {
            out += verdict.getKind() == kind ? 1 : 0;
        }
        return out;
    }

    private static int identities(List<EvidenceVerdict> verdicts) {
        Set<EvidenceVerdict> out = Collections.newSetFromMap(new IdentityHashMap<EvidenceVerdict, Boolean>());
        out.addAll(verdicts);
        return out.size();
    }

    private static List<EvidenceRounds.End> ends(EvidenceRounds.Outcome outcome) {
        List<EvidenceRounds.End> out = new ArrayList<EvidenceRounds.End>();
        for (EvidenceRounds.Reading reading : outcome.getReadings().values()) {
            out.add(reading.getEnd());
        }
        return out;
    }

    /** The scripted evidence check: "Antwort" in a passage is direct evidence; it counts its calls per question. */
    static final class Script implements MainModelChat {
        final Map<String, AtomicInteger> calls = new ConcurrentHashMap<String, AtomicInteger>();
        final Set<String> failing = Collections.synchronizedSet(new LinkedHashSet<String>());
        /** A model that judges otherwise than the last time: it finds direct evidence nowhere. */
        volatile boolean doubting;

        int callsOf(String question) {
            AtomicInteger count = calls.get(question);
            return count == null ? 0 : count.get();
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return completeJson(messages, temperature, maxOutputTokens, null);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            String prompt = messages.get(messages.size() - 1).getContent();
            int from = prompt.indexOf(QUESTION_LINE) + QUESTION_LINE.length();
            String question = prompt.substring(from, prompt.indexOf('\n', from));
            calls.computeIfAbsent(question, k -> new AtomicInteger()).incrementAndGet();
            if (failing.contains(question)) {
                return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "no answer");
            }
            JsonArray list = new JsonArray();
            Matcher block = BLOCK.matcher(prompt);
            while (block.find()) {
                String text = block.group(2);
                boolean answers = text.contains("Antwort") && !doubting;
                String first = text.substring(0, text.indexOf('.'));
                JsonObject o = new JsonObject();
                o.addProperty("nr", block.group(1));
                o.addProperty("zitat", answers ? first : "");
                o.addProperty("aussage", answers ? first + "." : "nichts");
                o.addProperty("anwendbar", "JA");
                o.addProperty("urteil", answers ? "BELEGT" : "KEIN");
                list.add(o);
            }
            JsonObject top = new JsonObject();
            top.add("urteile", list);
            return MainModelChatResult.ok(top.toString());
        }

        @Override
        public String modelName() {
            return "script";
        }
    }
}
