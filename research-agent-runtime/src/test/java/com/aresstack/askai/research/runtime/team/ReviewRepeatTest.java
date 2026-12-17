package com.aresstack.askai.research.runtime.team;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The post-search review never shows the same paragraph again: a live run of 2026-12-10 got one paragraph after seven
 * different searches. An answer that repeats an earlier one gets one second try; a second repeat is not shown.
 */
public class ReviewRepeatTest {

    /** The paragraph of the live run (shortened to its first three sentences). */
    static final String LIVE = "Die neuen Quellen bestätigen die zentralen Regelungen für Balkonkraftwerke in "
            + "Deutschland. Konkret gilt für die vereinfachten Regeln die Grenze von 800 Voltampere (VA) an "
            + "Wechselrichterleistung und maximal 2.000 Watt Peak (Wp) an Modulleistung, wie im "
            + "Marktstammdatenregister (MaStR) geregelt ist. Die Anmeldung muss im Marktstammdatenregister "
            + "erfolgen.";
    static final String OTHER = "Zu Kosten und Ertrag nennen die Quellen Preise zwischen 300 und 800 Euro für ein "
            + "Set mit zwei Modulen. Bei Südausrichtung rechnen sie mit 500 bis 700 Kilowattstunden im Jahr, "
            + "was bei 35 Cent je Kilowattstunde eine Amortisation nach etwa vier bis sechs Jahren ergibt.";

    /** A model that answers from a script, one answer per call, and records what it was given. */
    private static final class ScriptedModel implements MainModelChat {
        final List<String> answers;
        final List<List<ChatMessage>> calls = new ArrayList<List<ChatMessage>>();

        ScriptedModel(String... answers) {
            this.answers = new ArrayList<String>(Arrays.asList(answers));
        }

        public String modelName() {
            return "scripted";
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature,
                                            int maximumOutputTokens) {
            calls.add(new ArrayList<ChatMessage>(messages));
            String text = answers.size() > 1 ? answers.remove(0) : answers.get(0);
            return MainModelChatResult.ok("{\"assistantMessage\":\"" + text + "\"}");
        }
    }

    private static TeamAgentStateView view() {
        return new TeamAgentStateView("research", "running", Collections.<String>emptyList());
    }

    private static String instruction(String material) {
        return TeamAgentPlaybook.withSourceMaterial(TeamAgentPlaybook.sourceSummaryInstruction(), material);
    }

    @Test
    public void theLiveParagraphRepeatsAndAReviewOfOtherMaterialDoesNot() {
        String again = LIVE.replace("bestätigen", "belegen");
        assertTrue(RepeatedAnswer.repeats(again, Collections.singletonList(LIVE)));
        assertFalse(RepeatedAnswer.repeats(OTHER, Collections.singletonList(LIVE)));
        assertFalse("a short acknowledgement is not judged",
                RepeatedAnswer.repeats("Die Quellen sind gespeichert.", Collections.singletonList(
                        "Die Quellen sind gespeichert.")));
    }

    @Test
    public void theStoredAnswerIsReadWithItsReceiptLine() {
        assertEquals("Hallo", RepeatedAnswer.assistantMessageOf("{\"assistantMessage\":\"Hallo\"}\n[applied: x]"));
        assertEquals("", RepeatedAnswer.assistantMessageOf("not json"));
    }

    @Test
    public void aRepeatedReviewGetsOneSecondTryWithANote() {
        ScriptedModel model = new ScriptedModel(LIVE, LIVE, OTHER);
        ResearchTeamAgent agent = new ResearchTeamAgent(model);
        assertTrue(agent.reviewTurn(instruction("Quelle 1"), view()).isOk());
        TeamAgentResult second = agent.reviewTurn(instruction("Quelle 2"), view());
        assertTrue(second.isOk());
        assertEquals(OTHER, second.getOutput().getAssistantMessage());
        assertEquals(3, model.calls.size());
        List<ChatMessage> retry = model.calls.get(2);
        String tail = retry.get(retry.size() - 1).getContent();
        assertTrue(tail.contains("repeated an earlier message"));
        assertTrue("the second try still has this search's material", tail.contains("Quelle 2"));
        // only what the user saw stays in the conversation
        List<String> answers = RepeatedAnswer.visibleAnswers(agent.historySnapshot());
        assertEquals(Arrays.asList(LIVE, OTHER), answers);
    }

    @Test
    public void aSecondRepeatIsNotShown() {
        ScriptedModel model = new ScriptedModel(LIVE);
        ResearchTeamAgent agent = new ResearchTeamAgent(model);
        assertTrue(agent.reviewTurn(instruction("Quelle 1"), view()).isOk());
        TeamAgentResult second = agent.reviewTurn(instruction("Quelle 2"), view());
        assertFalse(second.isOk());
        assertEquals(TeamAgentResult.Status.UNUSABLE_ANSWER, second.getStatus());
        assertEquals(Collections.singletonList(LIVE), RepeatedAnswer.visibleAnswers(agent.historySnapshot()));
    }
}
