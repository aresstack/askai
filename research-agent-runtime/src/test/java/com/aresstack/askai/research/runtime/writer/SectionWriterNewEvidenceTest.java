package com.aresstack.askai.research.runtime.writer;

import com.aresstack.askai.research.runtime.team.ChatMessage;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Job B9 (17.12.2026): the local book stayed short because the writer was given 235 of 595 passages of direct
 * evidence. A top-up may add direct evidence of the part's key points that no call was given, and the prompt may ask
 * for more words than the part's target; a call follows only while direct evidence is uncited or not yet given.
 */
public class SectionWriterNewEvidenceTest {

    private static final String FIRST = "Die Rate stieg auf 15,5 % [1]. Danach kam ein Rückgang [2].";
    private static final String MORE = "Im Jahr 2020 stieg die Rate weiter [3]. Teil eins und Teil zwei zeigen "
            + "den Rückgang [4].";

    /** One key point bound to the passages in {@code binding} order, two given per call, passage 6 a lead. */
    private static SectionAssignment bound(TopUpCriteria topUp, List<Integer> binding, int passagesPerCall) {
        return SectionAssignment.builder("s1").title("Rates").brief("How the rate developed")
                .keyPoints(Collections.singletonList("growth")).passages(SectionWriterTest.pack(6))
                .bookLanguage("German").wordsPerCall(SectionAssignment.MIN_WORDS_PER_CALL).answerTokens(1200)
                .passagesPerCall(passagesPerCall).keyPointPassages(Collections.singletonList(binding))
                .leads(Collections.singletonList(6)).topUp(topUp).build();
    }

    @Test
    public void aTopUpAddsDirectEvidenceNoCallWasGivenAndItsMarkersGoBackToThePack() {
        // the part is given passages 1 and 4 (the first two of the binding); 2 and 5 wait behind them, 6 is a lead
        SectionAssignment a = bound(new TopUpCriteria(0.85, 1, TopUpCriteria.Focus.KEY_POINTS, 2),
                Arrays.asList(4, 1, 6, 2, 5, 3), 2);
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(FIRST).answer(MORE);
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).write(a);
        assertEquals(2, chat.requests.size());
        String firstCall = contents(chat.requests.get(0));
        assertFalse("the first call shows only the part's own two passages", firstCall.contains("Passage 2 sagt"));
        assertFalse(firstCall, firstCall.contains("Passage 5 sagt"));
        String topUp = contents(chat.requests.get(1));
        assertTrue("the top-up shows the passages no call was given", topUp.contains("Passage 2 sagt"));
        assertTrue(topUp, topUp.contains("Passage 5 sagt"));
        assertFalse("never a lead", topUp.contains("Passage 6 sagt"));
        assertFalse("no more than the top-up may add", topUp.contains("Passage 3 sagt"));
        assertEquals("Die Rate stieg auf 15,5 % [1]. Danach kam ein Rückgang [4]. Im Jahr 2020 stieg die Rate weiter "
                + "[2]. Teil eins und Teil zwei zeigen den Rückgang [5].", draft.getText());
        assertEquals(Arrays.asList(1, 2, 4, 5), new ArrayList<Integer>(draft.getCitations().keySet()));
        assertEquals("Passage 5 sagt", draft.getCitations().get(5).getText().substring(0, 14));
        assertTrue(log.toString(), log.toString().contains("2 passages no call was given"));
    }

    @Test
    public void noCallForAnUncitedLeadAlone() {
        // every passage given; the answer cites both pieces of direct evidence, only the lead stays uncited
        SectionAssignment a = bound(new TopUpCriteria(0.85, 2, TopUpCriteria.Focus.KEY_POINTS, 2),
                Arrays.asList(1, 2, 3), 3).toBuilder().passages(withLead(SectionWriterTest.pack(2)))
                .leads(Collections.singletonList(3)).build();
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(FIRST).answer(MORE);
        new SectionWriter(chat, null).write(a);
        assertEquals(1, chat.requests.size());
    }

    @Test
    public void withoutNewPassagesATopUpOffersOnlyThePartsOwn() {
        SectionAssignment a = bound(new TopUpCriteria(0.85, 2, TopUpCriteria.Focus.KEY_POINTS),
                Arrays.asList(4, 1, 6, 2, 5, 3), 2);
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(FIRST).answer(MORE);
        SectionDraft draft = new SectionWriter(chat, null).write(a);
        // both given passages are cited and nothing new may come: no top-up, as before
        assertEquals(1, chat.requests.size());
        assertEquals("Die Rate stieg auf 15,5 % [1]. Danach kam ein Rückgang [4].", draft.getText());
    }

    @Test
    public void theReservesOfTwoPartsHoldEachPassageOnceAndNoLead() {
        SectionAssignment a = SectionAssignment.builder("s1").title("Rates").brief("b")
                .keyPoints(Arrays.asList("growth", "decline")).passages(SectionWriterTest.pack(7))
                .bookLanguage("German").wordsPerCall(SectionAssignment.MIN_WORDS_PER_CALL)
                .sectionWords(2 * SectionAssignment.MIN_WORDS_PER_CALL).passagesPerCall(1)
                .keyPointPassages(Arrays.asList(Arrays.asList(1, 2, 3, 7), Arrays.asList(4, 3, 5, 6)))
                .leads(Collections.singletonList(7))
                .topUp(new TopUpCriteria(0.85, 2, TopUpCriteria.Focus.KEY_POINTS, 2)).build();
        List<SectionAssignment> parts = SectionWriter.parts(a);
        assertEquals(2, parts.size());
        List<List<EvidencePassage>> reserves = SectionWriter.reserves(a, parts);
        assertEquals(Arrays.asList(2, 3), numbers(reserves.get(0)));
        assertEquals(Arrays.asList(5, 6), numbers(reserves.get(1)));
        // as many as the top-ups may add in all, and none without top-ups
        SectionAssignment one = a.toBuilder().topUp(new TopUpCriteria(0.85, 1, TopUpCriteria.Focus.KEY_POINTS, 1))
                .build();
        assertEquals(Collections.singletonList(2), numbers(SectionWriter.reserves(one, parts).get(0)));
        SectionAssignment off = a.toBuilder().topUp(TopUpCriteria.off()).build();
        assertTrue(SectionWriter.reserves(off, parts).get(0).isEmpty());
    }

    @Test
    public void thePromptAsksForTheTargetTimesTheFactorAndTheTargetStays() {
        SectionAssignment a = SectionWriterTest.assignment(4).toBuilder().wordsPerCall(200).askFactor(1.5).build();
        assertEquals(200, a.getWordsPerCall());
        assertEquals(300, a.getWordsAsked());
        List<ChatMessage> messages = SectionWriterPrompt.first(a);
        String user = messages.get(messages.size() - 1).getContent();
        assertTrue(user, user.contains("Word target: about 300 words."));
        assertFalse(SectionWriterPrompt.withoutWordTarget(a).contains("300"));
        assertEquals(SectionAssignment.MAX_ASK_FACTOR, a.toBuilder().askFactor(9).build().getAskFactor(), 0.0);
        assertEquals(1.0, a.toBuilder().askFactor(0.5).build().getAskFactor(), 0.0);
        assertEquals(1.0, SectionWriterTest.assignment(4).getAskFactor(), 0.0);
        // a part keeps the factor of its section
        SectionAssignment part = a.part(a.getKeyPoints(), 120, "");
        assertEquals(180, part.getWordsAsked());
    }

    /** Three key points, each of its own part (word target three calls), one passage each given per call. */
    private static SectionAssignment threeParts(List<List<Integer>> binding, List<Integer> leads) {
        return SectionAssignment.builder("s1").title("Rates").brief("b")
                .keyPoints(Arrays.asList("growth", "decline", "outlook")).passages(SectionWriterTest.pack(6))
                .bookLanguage("German").wordsPerCall(SectionAssignment.MIN_WORDS_PER_CALL)
                .sectionWords(3 * SectionAssignment.MIN_WORDS_PER_CALL).passagesPerCall(1)
                .keyPointPassages(binding).leads(leads).build();
    }

    @Test
    public void aPartWithDirectEvidenceOfItsOwnIsWrittenByItself() {
        SectionAssignment a = threeParts(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(3), Arrays.asList(4, 5)),
                Collections.<Integer>emptyList());
        assertEquals(3, SectionWriter.parts(a).size());
        assertEquals(3, SectionWriter.writtenParts(a));
        assertEquals(0, SectionWriter.joinedParts(a));
    }

    @Test
    public void aPartThatBringsOnlyALeadOrEvidenceAnEarlierPartHasJoinsThePartBeforeIt() {
        // the second key point has only the lead 6, the third only passage 1, which the first part is given
        SectionAssignment a = threeParts(Arrays.asList(Arrays.asList(1, 2), Arrays.asList(6), Arrays.asList(1)),
                Collections.singletonList(6));
        List<SectionAssignment> parts = SectionWriter.parts(a);
        assertEquals("one call for the whole section", 1, parts.size());
        assertEquals(Arrays.asList("growth", "decline", "outlook"), parts.get(0).getKeyPoints());
        assertEquals(2, SectionWriter.joinedParts(a));
        // the joined part still gives every key point its turn, and a call of three key points takes three passages
        assertEquals(Arrays.asList(Arrays.asList(1, 2, 6)), SectionWriter.boundNumbers(a));
        assertEquals("the word target is one call's", SectionAssignment.MIN_WORDS_PER_CALL,
                parts.get(0).getWordsPerCall());
    }

    @Test
    public void onlyThePartWithoutEvidenceOfItsOwnJoinsAndALaterPartKeepsItsCall() {
        // the second key point brings passage 2 the first part is given anyway; the third brings 4 of its own
        SectionAssignment a = threeParts(Arrays.asList(Arrays.asList(2), Arrays.asList(2), Arrays.asList(4)),
                Collections.<Integer>emptyList());
        List<SectionAssignment> parts = SectionWriter.parts(a);
        assertEquals(2, parts.size());
        assertEquals(Arrays.asList("growth", "decline"), parts.get(0).getKeyPoints());
        assertEquals(Collections.singletonList("outlook"), parts.get(1).getKeyPoints());
        assertEquals(Arrays.asList(Arrays.asList(2), Arrays.asList(4)), SectionWriter.boundNumbers(a));
        assertArrayEquals(new int[]{1, 1, 1}, SectionWriter.boundReach(a));
        // the calls the writer makes follow the joined parts
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat()
                .answer("Die Rate stieg auf 15,5 % [1].").answer("Danach kam ein Rückgang [1].");
        SectionDraft draft = new SectionWriter(chat, null).write(a);
        assertEquals(2, chat.requests.size());
        assertEquals(Arrays.asList(2, 4), new ArrayList<Integer>(draft.getCitations().keySet()));
    }

    @Test
    public void aSectionThatIsNotBoundKeepsTheEvenSplit() {
        SectionAssignment a = threeParts(Arrays.asList(Arrays.asList(1), Arrays.asList(1), Arrays.asList(1)),
                Collections.<Integer>emptyList()).toBuilder().keyPointPassages(null).build();
        assertFalse(a.isBound());
        assertEquals(3, SectionWriter.writtenParts(a));
        assertEquals(0, SectionWriter.joinedParts(a));
    }

    @Test
    public void aJoinNeverPutsMoreKeyPointsInOneCallThanFit() {
        int many = SectionAssignment.MAX_KEY_POINTS_PER_PART;
        List<String> points = new ArrayList<String>();
        List<List<Integer>> binding = new ArrayList<List<Integer>>();
        for (int i = 0; i < 2 * many; i++) {
            points.add("point " + i);
            binding.add(Collections.singletonList(1));
        }
        SectionAssignment a = SectionAssignment.builder("s1").title("Rates").brief("b").keyPoints(points)
                .passages(SectionWriterTest.pack(1)).bookLanguage("German").wordsPerCall(450).sectionWords(450)
                .passagesPerCall(10).keyPointPassages(binding).build();
        // two parts of eleven, the second brings nothing new, but together they would not fit one call
        assertEquals(2, SectionWriter.writtenParts(a));
        assertEquals(0, SectionWriter.joinedParts(a));
    }

    private static List<EvidencePassage> withLead(List<EvidencePassage> two) {
        List<EvidencePassage> out = new ArrayList<EvidencePassage>(two);
        out.add(new EvidencePassage(3, "src-3", "sha-3", "p-3", "Ein Hinweis auf weitere Zahlen."));
        return out;
    }

    private static String contents(List<ChatMessage> messages) {
        StringBuilder out = new StringBuilder();
        for (ChatMessage message : messages) {
            out.append(message.getContent()).append('\n');
        }
        return out.toString();
    }

    private static List<Integer> numbers(List<EvidencePassage> passages) {
        List<Integer> out = new ArrayList<Integer>();
        for (EvidencePassage passage : passages) {
            out.add(passage.getNumber());
        }
        return out;
    }
}
