package com.aresstack.askai.research.runtime.team;

import com.aresstack.askai.research.runtime.loop.ToolInvoker;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * A16 (12 Dec): a tool round of a Concept turn repeats the whole persisted concept in its feedback (CURRENT_CONCEPT
 * after a change) although the CURRENT_CONCEPT block of the same prompt already carries it. With the research model
 * bound at 16,384 tokens such a round did not fit once the concept grew, and after an APPLIED change the user was told
 * that nothing was sent and to shorten the message. Now: a round that fits goes out unchanged; one that does not fit
 * replaces the copies by a reference to the block (logged); if even that does not fit, the host states what the turn
 * already changed instead of the misleading line.
 */
public class ConceptToolRoundFitTest {

    private static final String ADD_ANSWER = "{\"assistantMessage\":\"Ich lege die Karte an.\","
            + "\"conceptAction\":{\"type\":\"add_cards\",\"parent\":[],\"names\":[\"Netzanschluss\"]}}";
    private static final String DONE_ANSWER = "{\"assistantMessage\":\"Angelegt: Netzanschluss.\"}";
    private static final String USER = "Bitte nimm den Netzanschluss als eigene Karte auf.";

    /** A model bound at a context, answering from a script and recording every request. */
    private static final class Model implements MainModelChat {
        final int context;
        final List<String> answers;
        final List<List<ChatMessage>> calls = new ArrayList<List<ChatMessage>>();

        Model(int context, String... answers) {
            this.context = context;
            this.answers = new ArrayList<String>(Arrays.asList(answers));
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            calls.add(new ArrayList<ChatMessage>(messages));
            return MainModelChatResult.ok(answers.size() > 1 ? answers.remove(0) : answers.get(0));
        }

        @Override
        public int contextTokens() {
            return context;
        }

        public String modelName() {
            return "slot phase.scoping";
        }

        int promptTokens(int call) {
            return (PromptBlockMeter.charsOf(calls.get(call)) + 2) / 3;
        }

        String last(int call) {
            List<ChatMessage> sent = calls.get(call);
            return sent.get(sent.size() - 1).getContent();
        }
    }

    /** The host's whole-concept read: {@code cards} top-level cards, as the concept tool renders them. */
    private static String concept(int cards) {
        StringBuilder sb = new StringBuilder("{\"concept\":[");
        for (int i = 1; i <= cards; i++) {
            sb.append(i == 1 ? "" : ",").append("{\"Karte ").append(i)
                    .append(": Balkonkraftwerk Anmeldung beim Netzbetreiber\":[]}");
        }
        return sb.append("]}").toString();
    }

    private static String prose(String seed, int chars) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (sb.length() < chars) {
            sb.append(seed).append(' ').append(i++).append(" Die Anlage speist ins Hausnetz ein. ");
        }
        return sb.substring(0, chars);
    }

    /** The live assembler: the CURRENT_CONCEPT block is the host's whole read, as in ResearchAgentSession. */
    private static ResearchTeamAgent agent(Model model, final String conceptRead) {
        PhaseContextAssembler assembler = new PhaseContextAssembler(new PhaseContextAssembler.CurrentDate() {
            public String today() {
                return "2026-12-12";
            }
        }).withCurrentScope(new PhaseContextAssembler.CurrentScope() {
            public String rendered() {
                return "Topic: Balkonkraftwerke in Deutschland\nIn scope: Anmeldung, Technik, Kosten, Recht\n"
                        + prose("Zaun", 960);
            }
        }).withCurrentConcept(new PhaseContextAssembler.CurrentConcept() {
            public String rendered() {
                return TeamAgentPlaybook.currentConceptContext(conceptRead, true);
            }
        });
        return new ResearchTeamAgent(model, PhaseAssistantProfileRegistry.defaults(false, true), assembler);
    }

    private static TeamAgentStateView scoping() {
        return new TeamAgentStateView("scoping", "running", Collections.<String>emptyList())
                .withSources("Sources: 134 (accepted 134)\nSearches so far: 4\n" + prose("Titel", 600));
    }

    /** The concept tool of the host: the add is applied, the whole read returns {@code conceptRead}. */
    private static ConceptToolRounds.ConceptTool tool(final String conceptRead) {
        return new ConceptToolRounds.ConceptTool() {
            public String call(ConceptAction action) {
                if (action.getType() == ConceptAction.Type.ADD_CARDS) {
                    return "APPLIED revision=7\nADDED: Netzanschluss";
                }
                return conceptRead;
            }
        };
    }

    private static final class Run {
        TeamAgentResult result;
        final List<String> trace = new ArrayList<String>();
        String err = "";
    }

    /** One Concept turn like the session drives it: the user's message, then the tool rounds through the agent. */
    private static Run turn(Model model, String conceptRead) {
        final ResearchTeamAgent agent = agent(model, conceptRead);
        final TeamAgentStateView state = scoping();
        final Run run = new Run();
        PrintStream before = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true));
        try {
            TeamAgentResult first = agent.respond(USER, state);
            run.result = !first.isOk() ? first : ConceptToolRounds.run(first, new ConceptToolRounds.FollowUpTurn() {
                public TeamAgentResult run(String feedbackInstruction) {
                    return run(feedbackInstruction, null);
                }

                public TeamAgentResult run(String feedbackInstruction, String requiredActionType) {
                    return agent.internalTurn(feedbackInstruction, state, requiredActionType);
                }
            }, tool(conceptRead), 4, 2, true, null, new ConceptToolRounds.Trace() {
                public void line(String message) {
                    run.trace.add(message);
                }
            });
        } finally {
            System.setErr(before);
        }
        run.err = new String(captured.toByteArray(), StandardCharsets.UTF_8);
        return run;
    }

    private static int room(int context) {
        return context - ResearchTeamAgent.CONCEPT_TURN_BUDGET - ResearchTeamAgent.CONTEXT_MARGIN_TOKENS;
    }

    private static String message(TeamAgentResult result) {
        return result.getOutput().getAssistantMessage();
    }

    /** The concept of this test: its round with the copy is over 16,384, without the copy it fits. */
    private static final int CARDS = 100;

    /** A round that fits goes out unchanged: the feedback carries the persisted concept, nothing is logged. */
    @Test
    public void aRoundThatFitsIsSentUnchanged() {
        String read = concept(CARDS);
        Model model = new Model(131_072, ADD_ANSWER, DONE_ANSWER);
        Run run = turn(model, read);
        assertTrue(run.result.isOk());
        assertEquals("Angelegt: Netzanschluss.", message(run.result));
        assertEquals(2, model.calls.size());
        assertTrue("the receipt carries the persisted concept", model.last(1).contains("CURRENT_CONCEPT\n" + read));
        assertFalse(run.err, run.err.contains("tool feedback shortened"));
        assertTrue("the request at 131,072 is the one that would not fit 16,384: " + model.promptTokens(1),
                model.promptTokens(1) > room(16_384));
    }

    /**
     * At 16,384 the same round does not fit with the copy (the live failure); it goes out with a reference to the
     * CURRENT_CONCEPT block instead, the concept still reaches the model once, and the log says what was cut.
     */
    @Test
    public void atTheProductContextTheRoundGoesOutWithoutTheConceptCopy() {
        String read = concept(CARDS);
        Model model = new Model(16_384, ADD_ANSWER, DONE_ANSWER);
        Run run = turn(model, read);
        assertTrue(run.result.isOk());
        assertEquals("Angelegt: Netzanschluss.", message(run.result));
        assertEquals(2, model.calls.size());
        String feedback = model.last(1);
        assertFalse("the copy is gone", feedback.contains(read));
        assertTrue("the reference follows the session language", feedback.contains("CURRENT_CONCEPT\n(das "
                + "gespeicherte Konzept genau wie im Block CURRENT_CONCEPT oben; hier nicht wiederholt)"));
        assertTrue("the receipts stay", feedback.contains("APPLIED_ACTIONS\n- add_cards"));
        int copies = 0;
        for (ChatMessage message : model.calls.get(1)) {
            copies += message.getContent().contains(read) ? 1 : 0;
        }
        assertEquals("the concept reaches the model once, in its block", 1, copies);
        assertTrue("prompt " + model.promptTokens(1) + " + answer + margin fit",
                model.promptTokens(1) <= room(16_384));
        assertTrue(run.err, run.err.contains("[team-agent] tool feedback shortened from "));
        assertTrue(run.err, run.err.contains("characters to fit the context of 16384 tokens: copies of the current "
                + "concept replaced by a reference to its CURRENT_CONCEPT block"));
    }

    /**
     * The copy goes before the conversation: after it is replaced, the history window is fitted again from its full
     * size, so an earlier exchange that has room stays in the round (review finding: it was dropped although it fit).
     */
    @Test
    public void afterTheCopyIsReplacedTheEarlierConversationStaysWhenItFits() {
        String read = concept(CARDS);
        Model model = new Model(16_384, "{\"assistantMessage\":\"Ein Balkonkraftwerk speist ins Hausnetz ein.\"}",
                ADD_ANSWER, DONE_ANSWER);
        final ResearchTeamAgent agent = agent(model, read);
        final TeamAgentStateView state = scoping();
        TeamAgentResult earlier = agent.respond("Was ist ein Balkonkraftwerk genau?", state);
        assertTrue(earlier.isOk());
        agent.completeTurn(earlier, "");
        TeamAgentResult first = agent.respond(USER, state);
        assertTrue(first.isOk());
        PrintStream before = System.err;
        System.setErr(new PrintStream(new ByteArrayOutputStream(), true));
        TeamAgentResult result;
        try {
            result = ConceptToolRounds.run(first, new ConceptToolRounds.FollowUpTurn() {
                public TeamAgentResult run(String feedbackInstruction) {
                    return run(feedbackInstruction, null);
                }

                public TeamAgentResult run(String feedbackInstruction, String requiredActionType) {
                    return agent.internalTurn(feedbackInstruction, state, requiredActionType);
                }
            }, tool(read), 4, 2, true, null, new ConceptToolRounds.Trace() {
                public void line(String message) {
                }
            });
        } finally {
            System.setErr(before);
        }
        assertTrue(result.isOk());
        assertEquals(3, model.calls.size());
        assertFalse("the copy is gone", model.last(2).contains(read));
        boolean earlierKept = false;
        for (ChatMessage message : model.calls.get(2)) {
            earlierKept |= message.getContent().contains("Was ist ein Balkonkraftwerk genau?");
        }
        assertTrue("the earlier exchange fits and stays", earlierKept);
        assertTrue(model.promptTokens(2) <= room(16_384));
    }

    /**
     * A concept too large even without the copy: the round is not sent, and since the turn already added a card the
     * host says so instead of "nothing was sent, shorten your message".
     */
    @Test
    public void whenEvenTheShortRoundDoesNotFitTheHostStatesTheAppliedChange() {
        // 145 cards: the user's turn fits 16,384 (about 11,120 tokens of 11,264), the round without the copy not.
        String read = concept(145);
        Model model = new Model(16_384, ADD_ANSWER, DONE_ANSWER);
        Run run = turn(model, read);
        assertEquals("only the user's turn went out", 1, model.calls.size());
        assertTrue(run.result.isOk());
        assertEquals(TeamAgentPlaybook.conceptContextFullAnswer(true, Collections.singletonList("Netzanschluss"), 0,
                false, false), message(run.result));
        assertEquals("Ich habe ins Konzept übernommen: Netzanschluss. Für eine weitere Antwort war der Kontext des "
                + "Modells diesmal zu voll.", message(run.result));
        boolean traced = false;
        for (String line : run.trace) {
            traced |= line.startsWith("follow-up round does not fit the model's context (");
        }
        assertTrue(run.trace.toString(), traced);
    }

    /**
     * At 8,192 a Concept turn cannot start at all (the profile with the concept tools alone is larger than the room
     * next to the answer budget): nothing is sent, and the user line names only the remedy that can work (a
     * shorter message cannot).
     */
    @Test
    public void atEightThousandTheConceptTurnFailsVisiblyAndSendsNothing() {
        Model model = new Model(8_192, ADD_ANSWER, DONE_ANSWER);
        Run run = turn(model, concept(4));
        assertTrue(model.calls.isEmpty());
        assertEquals(TeamAgentResult.Status.CONTEXT_TOO_LARGE, run.result.getStatus());
        String visible = TeamAgentReply.visible(run.result, "de");
        assertTrue(visible, visible.startsWith("Die Anfrage passt nicht in den Kontext des Modells und wurde nicht "
                + "gesendet"));
        assertFalse(run.result.isShorterMessageHelpful());
        assertTrue(visible, visible.endsWith("Der Kontext des Modells ist für diesen Schritt zu klein; ein Modell mit "
                + "größerem Kontext hilft."));
        assertFalse(visible.contains("kürze"));
        String english = TeamAgentReply.visible(run.result, "en");
        assertTrue(english, english.endsWith("The model's context is too small for this step; a model with a larger "
                + "context helps."));
    }

    /** A long pasted message at 16,384: here a shorter message does help, and the line says so. */
    @Test
    public void aLongPastedMessageIsTheCauseAndTheLineSaysSo() {
        Model model = new Model(16_384, ADD_ANSWER, DONE_ANSWER);
        ResearchTeamAgent agent = agent(model, concept(10));
        TeamAgentResult result = agent.respond(prose("Notizen", 20_000), scoping());
        assertTrue(model.calls.isEmpty());
        assertEquals(TeamAgentResult.Status.CONTEXT_TOO_LARGE, result.getStatus());
        assertTrue(result.isShorterMessageHelpful());
        String visible = TeamAgentReply.visible(result, "de");
        assertTrue(visible, visible.endsWith("Eine kürzere Nachricht hilft, sonst ein Modell mit größerem Kontext."));
    }

    // ------------------------------------------------------------------ the loop alone

    private static TeamAgentResult scripted(String json) {
        ScopingAssistantOutputParser.Result parsed = ScopingAssistantOutputParser.parse(json);
        assertTrue(parsed.getError(), parsed.isOk());
        return TeamAgentResult.ok(parsed.getOutput(), null);
    }

    /**
     * A follow-up round that does not fit before anything was applied: the user's message was sent and answered, so
     * the host says that it arrived and that nothing changed (review finding: "not sent, shorten your message" was
     * false here). A user turn that itself did not fit stays the plain failure.
     */
    @Test
    public void aRoundThatDoesNotFitBeforeAnyChangeGetsTheHostAnswer() {
        final TeamAgentResult tooLarge = TeamAgentResult.contextTooLarge("prompt 13000 + answer 4096");
        TeamAgentResult result = ConceptToolRounds.run(
                scripted("{\"assistantMessage\":\"ich sehe nach\",\"conceptAction\":{\"type\":\"read\","
                        + "\"path\":[]}}"),
                new ConceptToolRounds.FollowUpTurn() {
                    public TeamAgentResult run(String feedbackInstruction) {
                        return tooLarge;
                    }

                    public TeamAgentResult run(String feedbackInstruction, String requiredActionType) {
                        return tooLarge;
                    }
                }, new ConceptToolRounds.ConceptTool() {
                    public String call(ConceptAction action) throws ToolInvoker.ToolFailure {
                        return concept(3);
                    }
                }, 4, 2, true, null, new ConceptToolRounds.Trace() {
                    public void line(String message) {
                    }
                });
        assertTrue(result.isOk());
        assertEquals("Deine Nachricht ist angekommen, aber für eine vollständige Antwort war der Kontext des Modells "
                + "diesmal zu voll; am Konzept hat sich nichts geändert. Ein Modell mit größerem Kontext hilft.",
                message(result));

        TeamAgentResult userTurnTooLarge = TeamAgentResult.contextTooLarge("prompt 13000 + answer 4096", true);
        assertSame("the user's own turn did not go out: it stays the failure", userTurnTooLarge,
                ConceptToolRounds.run(userTurnTooLarge, new ConceptToolRounds.FollowUpTurn() {
                    public TeamAgentResult run(String feedbackInstruction) {
                        throw new AssertionError("no round after a failed user turn");
                    }

                    public TeamAgentResult run(String feedbackInstruction, String requiredActionType) {
                        throw new AssertionError("no round after a failed user turn");
                    }
                }, tool(concept(3)), 4, 2, true, null, new ConceptToolRounds.Trace() {
                    public void line(String message) {
                    }
                }));
    }

    /** A scope change a replaced round handed to the host is named in the host answer. */
    @Test
    public void aNotedScopeChangeIsNamedInTheHostAnswer() {
        final TeamAgentResult tooLarge = TeamAgentResult.contextTooLarge("prompt 13000 + answer 4096");
        final List<ScopingAssistantOutput> noted = new ArrayList<ScopingAssistantOutput>();
        TeamAgentResult result = ConceptToolRounds.run(
                scripted("{\"assistantMessage\":\"nur Arduino\",\"scopePatch\":{\"operations\":[{\"kind\":"
                        + "\"addExclusion\",\"value\":\"ESP-IDF\"}]},\"conceptAction\":{\"type\":\"add_cards\","
                        + "\"parent\":[],\"names\":[\"Netzanschluss\"]}}"),
                new ConceptToolRounds.FollowUpTurn() {
                    public TeamAgentResult run(String feedbackInstruction) {
                        return tooLarge;
                    }

                    public TeamAgentResult run(String feedbackInstruction, String requiredActionType) {
                        return tooLarge;
                    }
                }, tool(concept(3)), 4, 2, true, new ConceptToolRounds.IntermediateSink() {
                    public void intermediate(ScopingAssistantOutput output) {
                        noted.add(output);
                    }
                }, new ConceptToolRounds.Trace() {
                    public void line(String message) {
                    }
                });
        assertEquals(1, noted.size());
        assertEquals("Ich habe ins Konzept übernommen: Netzanschluss. Eine Änderung am Themenzuschnitt ist "
                + "vorgemerkt. Für eine weitere Antwort war der Kontext des Modells diesmal zu voll.",
                message(result));
    }

    @Test
    public void theHostAnswerNamesCardsOtherChangesAndOffers() {
        assertEquals("Ich habe ins Konzept übernommen: A, B. Weitere Änderungen stehen im Konzept. Suchvorschläge "
                + "zum Erkunden stehen als Tags bereit. Für eine weitere Antwort war der Kontext des Modells diesmal "
                + "zu voll.", TeamAgentPlaybook.conceptContextFullAnswer(true, Arrays.asList("A", "B"), 1, true));
        assertEquals("I changed the concept; the change is in the concept. The model's context was too full for a "
                + "further answer this time.", TeamAgentPlaybook.conceptContextFullAnswer(false,
                Collections.<String>emptyList(), 1, false));
        assertEquals("Your message arrived, but the model's context was too full for a complete answer this time; "
                + "nothing in the concept changed. A model with a larger context helps.",
                TeamAgentPlaybook.conceptContextFullAnswer(false, Collections.<String>emptyList(), 0, false, false));
    }

    @Test
    public void onlyARealCopyOfTheBlocksConceptIsReplaced() {
        String read = concept(10);
        String block = TeamAgentPlaybook.currentConceptContext(read, true);
        assertEquals(read, TeamAgentPlaybook.conceptSnapshotOf(block));
        assertEquals(read, TeamAgentPlaybook.conceptSnapshotOf(TeamAgentPlaybook.currentConceptContext(read, false)));
        assertEquals("", TeamAgentPlaybook.conceptSnapshotOf("Current concept:\n" + read));
        String feedback = "APPLIED_ACTIONS\n- (none)\n\nCURRENT_CONCEPT\n" + read + "\n\nOnly claim changes";
        assertEquals("APPLIED_ACTIONS\n- (none)\n\nCURRENT_CONCEPT\n(the persisted concept exactly as in the "
                + "CURRENT_CONCEPT block above; not repeated here)\n\nOnly claim changes",
                TeamAgentPlaybook.withoutConceptCopies(feedback, read, false));
        assertTrue(TeamAgentPlaybook.withoutConceptCopies(feedback, read, true).contains("(das gespeicherte Konzept "
                + "genau wie im Block CURRENT_CONCEPT oben; hier nicht wiederholt)"));
        assertTrue(TeamAgentPlaybook.isGermanConceptBlock(block));
        assertFalse(TeamAgentPlaybook.isGermanConceptBlock(TeamAgentPlaybook.currentConceptContext(read, false)));
        assertEquals("another concept is left alone", feedback,
                TeamAgentPlaybook.withoutConceptCopies(feedback, concept(11), false));
        assertEquals("a tiny concept is not worth a reference", "x {\"concept\":[]} y",
                TeamAgentPlaybook.withoutConceptCopies("x {\"concept\":[]} y", "{\"concept\":[]}", false));
    }

}
