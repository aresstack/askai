package com.aresstack.askai.research.runtime.writer;

import com.aresstack.askai.research.runtime.team.ChatMessage;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A18 of the closing run (12.12.2026): the local writer wrote three sections that named their sources in words
 * ("…, so Solaranbieter-Vergleich.") and cited no passage by number, and its one repair did not change that. A part
 * whose answer, after its repair, cites no passage counts as failed and is written once more with the rule that every
 * sentence needs its citation; what cites none even then stays in the draft, counted, and a book prints none of it.
 */
public class SectionWriterSecondAttemptTest {

    /** How the local writer answered: names instead of numbers, twice. */
    private static final String NAMED = "Kabel müssen für den Strom ausgelegt sein, so Solaranbieter-Vergleich. "
            + "Laut balkonkraftwerk.blog reicht ein Querschnitt von 1,5 Quadratmillimetern.";
    private static final String NAMED_AGAIN = "Nach Solaranbieter-Vergleich müssen Kabel ausgelegt sein. Der "
            + "Querschnitt reicht, so balkonkraftwerk.blog.";
    private static final String CITED = "Die Rate stieg auf 15,5 % [1]. Danach kam ein Rückgang [2].";
    private static final String PART_TWO = "Im Jahr 2020 stieg die Rate weiter [1]. Teil zwei sagt das ebenso [2].";

    private static String last(List<ChatMessage> request) {
        return request.get(request.size() - 1).getContent();
    }

    @Test
    public void aPartThatCitesNoPassageAfterItsRepairIsWrittenOnceMoreAndTheCitedAnswerIsKept() {
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(NAMED).answer(NAMED_AGAIN)
                .answer(CITED);
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).write(SectionWriterTest.assignment(6));
        assertEquals("first answer, repair, second attempt", 3, chat.requests.size());
        List<ChatMessage> second = chat.requests.get(2);
        for (ChatMessage m : second) {
            assertFalse("the failed answer is never sent back", m.getRole() == ChatMessage.Role.ASSISTANT);
        }
        String instruction = last(second);
        assertTrue(instruction, instruction.contains("cited no passage"));
        assertTrue(instruction, instruction.contains("is no citation"));
        assertTrue(instruction, instruction.contains("End every sentence with the number of the passage it comes "
                + "from in square brackets, like [1]"));
        assertTrue(instruction, instruction.contains("Write the section again"));
        assertTrue(instruction, instruction.endsWith("Write in German."));
        assertTrue(draft.isOk());
        assertEquals(CITED, draft.getText());
        assertEquals(Arrays.asList(1, 2), new ArrayList<Integer>(draft.getCitations().keySet()));
        assertEquals(1, draft.getSecondAttempts());
        assertEquals(0, draft.getUncitedParts());
        assertEquals(3, draft.getCalls());
        assertTrue(log.toString(), log.toString().contains("the answer cites no passage; a second attempt that "
                + "cites every sentence"));
        assertTrue(log.toString(), log.toString().contains("words citing 2 passages"));
    }

    @Test
    public void aSecondAttemptThatCitesNothingEitherLeavesThePartsTextCountedAsUncited() {
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(NAMED).answer(NAMED_AGAIN)
                .answer("Kabel sind wichtig, so Solaranbieter-Vergleich.");
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).write(SectionWriterTest.assignment(6));
        assertEquals(3, chat.requests.size());
        assertTrue("the part stays a draft: the book leaves out its sentences, not the whole section",
                draft.isOk());
        assertEquals(NAMED_AGAIN, draft.getText());
        assertTrue(draft.getCitations().isEmpty());
        assertEquals(1, draft.getSecondAttempts());
        assertEquals(1, draft.getUncitedParts());
        assertTrue(log.toString(), log.toString().contains("the second attempt cites no passage either"));
    }

    @Test
    public void aFailedSecondAttemptKeepsTheAnswerAndCountsThePart() {
        // no third answer scripted: the call fails
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(NAMED).answer(NAMED_AGAIN);
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).write(SectionWriterTest.assignment(6));
        assertEquals(3, chat.requests.size());
        assertTrue(draft.isOk());
        assertEquals(NAMED_AGAIN, draft.getText());
        assertEquals(1, draft.getSecondAttempts());
        assertEquals(1, draft.getUncitedParts());
        assertTrue(log.toString(), log.toString().contains("the second attempt failed"));
    }

    @Test
    public void aRepairThatCitesIsEnoughAndASingleCitationIsEnoughToo() {
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(NAMED)
                .answer("Die Rate stieg auf 15,5 % [1]. Das war so, laut balkonkraftwerk.blog.");
        SectionDraft draft = new SectionWriter(chat, null).write(SectionWriterTest.assignment(6));
        assertEquals("first answer and repair, no second attempt", 2, chat.requests.size());
        assertEquals(0, draft.getSecondAttempts());
        assertEquals(0, draft.getUncitedParts());
        // a sentence without its number stays in the draft, flagged; the book leaves it out
        assertEquals(1, draft.flagsOf(ClaimFlag.Kind.UNCITED_SENTENCE).size());
    }

    /** The review of 12.12.2026: a second attempt that names only open points says the passages lack the part. */
    @Test
    public void aSecondAttemptOfOpenPointsOnlyStandsForThePart() {
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(NAMED).answer(NAMED_AGAIN)
                .answer("GAP: Querschnitt der Kabel");
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).write(SectionWriterTest.assignment(6));
        assertEquals(3, chat.requests.size());
        assertTrue(draft.isOk());
        assertEquals("", draft.getText());
        assertEquals(Arrays.asList("Querschnitt der Kabel"), draft.getGaps());
        assertEquals(1, draft.getSecondAttempts());
        assertEquals("no part left without a citation: it says what the passages lack", 0, draft.getUncitedParts());
        assertTrue(log.toString(), log.toString().contains("the second attempt reports 1 open points"));
    }

    /**
     * The review of 12.12.2026: where the first answer cites and the repair names its sources in words, and both keep
     * no word without an error, the first answer stays; the repair would leave the book nothing to print.
     */
    @Test
    public void onATieTheAnswerThatCitesStays() {
        String wrongFigure = "Die Rate stieg auf 99,9 % [1].";
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(wrongFigure)
                .answer("Die Rate stieg deutlich, so Solaranbieter-Vergleich.").answer(CITED);
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).write(SectionWriterTest.assignment(6));
        assertTrue(log.toString(), log.toString().contains("kept the first answer (0 words without an error, the "
                + "repaired one 0)"));
        // every sentence of the kept answer has an error: no valid citation, so it is written once more
        assertEquals("first answer, repair, second attempt", 3, chat.requests.size());
        assertEquals(CITED, draft.getText());
        assertEquals(1, draft.getSecondAttempts());
        assertEquals(0, draft.getUncitedParts());

        // a second attempt that carries no more keeps the answer that cites
        SectionWriterTest.ScriptedChat worse = new SectionWriterTest.ScriptedChat().answer(wrongFigure)
                .answer("Die Rate stieg deutlich, so Solaranbieter-Vergleich.").answer(NAMED);
        List<String> kept = new ArrayList<String>();
        SectionDraft same = new SectionWriter(worse, kept::add).write(SectionWriterTest.assignment(6));
        assertEquals(3, worse.requests.size());
        assertEquals(wrongFigure, same.getText());
        assertEquals(1, same.getSecondAttempts());
        assertEquals(0, same.getUncitedParts());
        assertTrue(kept.toString(), kept.toString().contains("kept the first answer (0 words without an error, the "
                + "second attempt 0)"));
    }

    /** A sentence the book does not print is no sentence a later one could repeat. */
    @Test
    public void theRepeatMemoryHoldsOnlyTheSentencesThatCite() {
        assertEquals("Die Rate stieg [1].\n\nDanach fiel sie [2].", SectionWriter.citedOnly("Die Rate stieg [1]. "
                + "Das war so, laut Statistik.\n\nKein Zitat hier.\n\nDanach fiel sie [2]."));
        assertEquals("", SectionWriter.citedOnly(NAMED));
        assertEquals("", SectionWriter.citedOnly(null));
        // a cited sentence that points back at an uncited one goes with it, as the book leaves it out
        assertEquals("Danach fiel sie [2].", SectionWriter.citedOnly("Kabel müssen ausgelegt sein. Dies gilt auch für "
                + "Stecker [1]. Danach fiel sie [2].", sentence -> sentence.startsWith("Dies ")));
        assertEquals("Dies gilt auch für Stecker [1]. Danach fiel sie [2].", SectionWriter.citedOnly("Kabel müssen "
                + "ausgelegt sein. Dies gilt auch für Stecker [1]. Danach fiel sie [2].", null));
    }

    @Test
    public void anAnswerOfGapLinesOnlyIsNoFailure() {
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat()
                .answer("GAP: Querschnitt der Kabel");
        SectionDraft draft = new SectionWriter(chat, null).write(SectionWriterTest.assignment(6));
        assertEquals("the passages lack it: nothing to write again", 1, chat.requests.size());
        assertEquals(0, draft.getSecondAttempts());
        assertEquals(0, draft.getUncitedParts());
        assertEquals(Arrays.asList("Querschnitt der Kabel"), draft.getGaps());
    }

    @Test
    public void everyPartIsJudgedOnItsOwnAndTheSectionSumsTheCounts() {
        SectionAssignment a = SectionAssignment.builder("s1").title("Rates").brief("How the rate developed")
                .keyPoints(Arrays.asList("growth", "decline", "outlook")).passages(SectionWriterTest.pack(9))
                .bookLanguage("German").sectionWords(900).wordsPerCall(300).answerTokens(1200).passagesPerCall(3)
                .partContext(new PartContextCriteria(true, 0)).build();
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat()
                .answer(CITED)                                   // part 1
                .answer(NAMED).answer(NAMED_AGAIN).answer(PART_TWO) // part 2: a second attempt that cites
                .answer(NAMED).answer(NAMED_AGAIN).answer(NAMED); // part 3: cites nothing even then
        SectionDraft draft = new SectionWriter(chat, null).write(a);
        assertEquals(7, chat.requests.size());
        assertTrue(last(chat.requests.get(3)), last(chat.requests.get(3)).contains("Write this part again (part 2 "
                + "of 3)"));
        assertTrue(draft.isOk());
        assertEquals(2, draft.getSecondAttempts());
        assertEquals(1, draft.getUncitedParts());
        // the uncited part's text stays in the section; the book drops its sentences one by one
        assertTrue(draft.getText(), draft.getText().endsWith(NAMED_AGAIN));
    }

    @Test
    public void aSecondAttemptThatDoesNotFitTheContextIsNotSent() {
        SectionAssignment a = SectionWriterTest.assignment(6);
        int first = SectionWriterPrompt.estimatedTokens(SectionWriterPrompt.first(a)) + a.getAnswerTokens();
        SectionWriterTest.ScriptedChat chat = new SectionWriterTest.ScriptedChat().answer(NAMED).answer(NAMED_AGAIN)
                .answer(CITED);
        List<String> log = new ArrayList<String>();
        // the first call is always sent; with 300 tokens less than it needs, no cut makes a later call fit: the six
        // passages are short and the key point's first one stays
        SectionDraft draft = new SectionWriter(chat, log::add).withContext(first - 300).write(a);
        assertEquals("only the first call", 1, chat.requests.size());
        assertTrue(draft.isOk());
        assertEquals(NAMED, draft.getText());
        assertEquals(0, draft.getSecondAttempts());
        assertEquals(1, draft.getUncitedParts());
        assertTrue(log.toString(), log.toString().contains("no second attempt, its call does not fit"));
    }

    @Test
    public void theInstructionNamesTheFormatsCitationAndThePart() {
        SectionAssignment part = SectionWriterTest.assignment(6).toBuilder()
                .partContext(new PartContextCriteria(true, 0)).build().inSection(
                        new SectionAssignment.PartContext(2, 3, Arrays.asList("growth - already written",
                                "decline - already written", "outlook - this part"), "Die Rate stieg."));
        String instruction = last(SectionWriterPrompt.everySentenceCited(part));
        assertTrue(instruction, instruction.contains("Write this part again (part 3 of 3)"));
        assertFalse(instruction, instruction.contains("Write the section again"));
        SectionAssignment tagged = SectionWriterTest.assignment(6).toBuilder()
                .citationFormat(CitationFormat.SENTENCE_TAGS).build();
        String tags = last(SectionWriterPrompt.everySentenceCited(tagged));
        assertTrue(tags, tags.contains("tag of the passage sentence"));
        assertTrue(tags, tags.contains("[<a1b2c3d4>]"));
    }

    @Test
    public void theWritingRulesSayThatASentenceWithoutACitationIsLeftOut() {
        String system = SectionWriterPrompt.first(SectionWriterTest.assignment(6)).get(0).getContent();
        assertTrue(system, system.contains("Every sentence cites at least one passage; the book leaves out a sentence "
                + "without one."));
    }
}
