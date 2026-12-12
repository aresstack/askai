package com.aresstack.askai.research.runtime.team;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A16 (package A, 12 Dec): with the research model bound at 16,384 tokens (the product context of the local research model) the
 * review after each offered search of the Concept phase failed four of four: prompt about 12,865 to 12,996 tokens +
 * answer 4,096 + margin 1,024 exceed 16,384. The review now fits its request: sent unchanged when it fits, else the
 * history window shrinks and then the material of the search is shortened (longest source texts first down to a
 * floor, then fewer sources by rank) until it fits; the log says what was cut.
 */
public class ReviewMaterialFitTest {

    // ------------------------------------------------------------------ a host like the live one

    /** One source of a search, as the host's {@code source_review_context} renders it. */
    private static final class Source {
        final String id;
        final String text;

        Source(String id, String text) {
            this.id = id;
            this.text = text;
        }
    }

    /**
     * The host's rendering (ResearchToolPolicy.appendSource): rank order, the configured limits of 12 sources and
     * 1,200 characters, lower limits on request, the cut mark and the count of left-out sources.
     */
    private static final class Host implements ReviewMaterial.Renderer {
        static final int SOURCES = 12;
        static final int CHARS = 1_200;
        final List<Source> sources;
        int renders;

        Host(List<Source> sources) {
            this.sources = sources;
        }

        String full() {
            return draw(SOURCES, CHARS);
        }

        public String render(int maxSources, int maxCharsPerSource) {
            renders++;
            return draw(maxSources > 0 && maxSources < SOURCES ? maxSources : SOURCES,
                    maxCharsPerSource > 0 && maxCharsPerSource < CHARS ? maxCharsPerSource : CHARS);
        }

        private String draw(int maxSources, int maxChars) {
            StringBuilder sb = new StringBuilder();
            int shown = 0;
            for (Source source : sources) {
                if (shown >= maxSources) {
                    sb.append("(").append(sources.size() - shown)
                            .append(" further sources not shown in this review context)\n");
                    break;
                }
                sb.append("--- ").append(source.id).append('\n')
                        .append("title: Balkonkraftwerk Ratgeber ").append(source.id).append('\n')
                        .append("url: https://www.example-energie.de/ratgeber/balkonkraftwerk/").append(source.id)
                        .append('\n')
                        .append("found via: Balkonkraftwerk Anmeldung Marktstammdatenregister 800 Watt\n")
                        .append("relevance score (higher = more relevant to the query): 0.8123\n");
                boolean cut = source.text.length() > maxChars;
                sb.append("text: ").append(cut ? source.text.substring(0, maxChars) : source.text)
                        .append(cut ? " […]" : "").append('\n');
                shown++;
            }
            return sb.toString();
        }
    }

    private static final class Emitter implements PostSearchReview.Emitter {
        final List<String> resultPhases = new ArrayList<String>();
        final List<String> visible = new ArrayList<String>();
        final List<String> logs = new ArrayList<String>();

        public void emitResult(TeamAgentResult result, String phaseId) {
            resultPhases.add(phaseId);
        }

        public void emitVisible(String message) {
            visible.add(message);
        }

        public void emitLog(String line) {
            logs.add(line);
        }
    }

    private static String prose(String seed, int chars) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (sb.length() < chars) {
            sb.append(seed).append(' ').append(i++).append(" Die Anlage speist ins Hausnetz ein. ");
        }
        return sb.substring(0, chars);
    }

    /** Twelve sources like a live search (about 12,000 characters of material, as on 12 Dec): half long, half short. */
    private static List<Source> liveSearch(int count) {
        List<Source> sources = new ArrayList<Source>();
        for (int i = 1; i <= count; i++) {
            sources.add(new Source("source-" + (100 + i), prose("Quelle" + i, i % 2 == 0 ? 300 : 3_000)));
        }
        return sources;
    }

    /** A Concept-phase context of the live size: the concept, its fence and the source overview. */
    private static PhaseContextAssembler liveAssembler(final int conceptChars) {
        return new PhaseContextAssembler(new PhaseContextAssembler.CurrentDate() {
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
                return "Current concept (authoritative):\n" + prose("Konzept", conceptChars);
            }
        });
    }

    private static TeamAgentStateView scoping() {
        return new TeamAgentStateView("scoping", "running", Collections.<String>emptyList())
                .withSources("Sources: 134 (accepted 134)\nSearches so far: 4\n" + prose("Titel", 600));
    }

    private static final String SCOPING_ANSWER = "{\"assistantMessage\":\"Die Quellen nennen die 800-Watt-Grenze.\","
            + "\"researchBriefMarkdown\":\"Brief\",\"searchSuggestions\":[{\"query\":\"Balkonkraftwerk Mietrecht "
            + "Zustimmung Vermieter\",\"priority\":1}]}";

    /** A model bound at a context, answering from a script and recording every request. */
    private static final class Model implements MainModelChat {
        final int context;
        final List<String> answers;
        final List<List<ChatMessage>> calls = new ArrayList<List<ChatMessage>>();
        final List<Integer> budgets = new ArrayList<Integer>();

        Model(int context, String... answers) {
            this.context = context;
            this.answers = new ArrayList<String>(Arrays.asList(answers));
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            calls.add(new ArrayList<ChatMessage>(messages));
            budgets.add(maxOutputTokens);
            String answer = answers.size() > 1 ? answers.remove(0) : answers.get(0);
            return MainModelChatResult.ok(answer);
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

        String material(int call) {
            List<ChatMessage> sent = calls.get(call);
            String last = sent.get(sent.size() - 1).getContent();
            int at = last.indexOf("Source material of THIS search");
            return at < 0 ? "" : last.substring(at);
        }
    }

    /** The productive Concept profile: the host offers the concept tools, so the prompt carries their rules. */
    private static ResearchTeamAgent agent(Model model, int conceptChars) {
        return new ResearchTeamAgent(model, PhaseAssistantProfileRegistry.defaults(false, true),
                liveAssembler(conceptChars));
    }

    private static int conceptPromptTokens(int conceptChars, String material) {
        Model probe = new Model(0, SCOPING_ANSWER);
        agent(probe, conceptChars).reviewTurn(TeamAgentPlaybook.sourceReviewInstruction(),
                ReviewMaterial.fixed(material), scoping());
        return probe.promptTokens(0);
    }

    private static Model review(int context, int conceptChars, ReviewMaterial material, Emitter emitter) {
        Model model = new Model(context, SCOPING_ANSWER);
        final ResearchTeamAgent agent = agent(model, conceptChars);
        PostSearchReview.run(scoping(), material, new PostSearchReview.Model() {
            public TeamAgentResult internalTurn(String instruction, TeamAgentStateView view) {
                throw new AssertionError("the material travels apart from the instruction");
            }

            @Override
            public TeamAgentResult reviewTurn(String instruction, ReviewMaterial reviewMaterial,
                                              TeamAgentStateView view) {
                return agent.reviewTurn(instruction, reviewMaterial, view);
            }
        }, emitter, "de");
        return model;
    }

    /** The live concept of 12 Dec 01:18 (four nodes, 534 characters in the prompt). */
    private static final int LIVE_CONCEPT = 500;

    // ------------------------------------------------------------------ the live case

    /**
     * The live sizes of 12 Dec (prompt about 12,865 to 12,996 tokens: Concept profile with the concept tools 20,828
     * characters, material about 12,000): at 16,384 the review now goes out. Every text is at the floor and the lowest
     * ranked sources are left out (the host says how many); the request fits with its answer budget and margin and is
     * not cut further than needed; the technical log says what was cut.
     */
    @Test
    public void atTheProductContextTheLiveReviewIsSentWithItsMaterialFitted() {
        Host host = new Host(liveSearch(12));
        int unfitted = conceptPromptTokens(LIVE_CONCEPT, host.full());
        assertTrue("the live case: about 12,900 tokens before the fit, was " + unfitted,
                unfitted > 12_700 && unfitted < 13_100);

        ReviewMaterial material = ReviewMaterial.of(host.full(), host);
        Emitter emitter = new Emitter();
        Model model = review(16_384, LIVE_CONCEPT, material, emitter);

        assertEquals("the review came", Collections.singletonList("scoping"), emitter.resultPhases);
        assertTrue(emitter.visible.isEmpty());
        assertEquals(1, model.calls.size());
        int prompt = model.promptTokens(0);
        assertTrue("prompt " + prompt + " + answer + margin fit 16,384", prompt
                + ResearchTeamAgent.CONCEPT_REVIEW_BUDGET + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS <= 16_384);
        ReviewMaterial.Cut cut = material.usedCut();
        assertNotNull(cut);
        assertEquals(ReviewMaterial.FLOOR_CHARS, cut.getCharsPerSource());
        assertTrue("most sources stay: " + cut.getSources(), cut.getSources() >= 6 && cut.getSources() < 12);
        String sent = model.material(0);
        for (int i = 0; i < 12; i++) {
            assertEquals("rank " + i, i < cut.getSources(), sent.contains("--- " + host.sources.get(i).id + "\n"));
        }
        assertTrue(sent.contains("(" + (12 - cut.getSources()) + " further sources not shown in this review context)"));
        assertTrue("one source more would not have fitted", host.render(cut.getSources() + 1,
                ReviewMaterial.FLOOR_CHARS).length() > cut.getText().length() + 3
                * (16_384 - ResearchTeamAgent.CONCEPT_REVIEW_BUDGET - ResearchTeamAgent.CONTEXT_MARGIN_TOKENS - prompt));
        assertEquals(1, emitter.logs.size());
        assertEquals("review material shortened from " + host.full().length() + " to " + cut.getText().length()
                + " characters: every source text cut to at most 500 characters, only the " + cut.getSources()
                + " best-ranked sources shown to fit the model's context of 16384 tokens", emitter.logs.get(0));
    }

    /**
     * With a little more room the longest texts are cut first: every source stays, the short texts stay whole and
     * the long ones are cut to one common limit above the floor, the highest that fits.
     */
    @Test
    public void withALittleMoreRoomOnlyTheLongestTextsAreCut() {
        Host host = new Host(liveSearch(12));
        ReviewMaterial material = ReviewMaterial.of(host.full(), host);
        Emitter emitter = new Emitter();
        Model model = review(17_408, LIVE_CONCEPT, material, emitter);
        assertEquals(Collections.singletonList("scoping"), emitter.resultPhases);
        int prompt = model.promptTokens(0);
        assertTrue(prompt + ResearchTeamAgent.CONCEPT_REVIEW_BUDGET + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS
                <= 17_408);
        String sent = model.material(0);
        for (Source source : host.sources) {
            assertTrue("every source is still there: " + source.id, sent.contains("--- " + source.id + "\n"));
        }
        assertFalse(sent.contains("further sources not shown"));
        ReviewMaterial.Cut cut = material.usedCut();
        assertNotNull(cut);
        assertEquals(0, cut.getSources());
        assertTrue("cut above the floor: " + cut.getCharsPerSource(),
                cut.getCharsPerSource() > ReviewMaterial.FLOOR_CHARS && cut.getCharsPerSource() < Host.CHARS);
        assertTrue("a short text stays whole", sent.contains("text: " + host.sources.get(1).text + "\n"));
        assertTrue("a long text is cut to the limit",
                sent.contains("text: " + host.sources.get(0).text.substring(0, cut.getCharsPerSource()) + " […]\n"));
        assertTrue("a limit 16 characters higher would not have fitted", host.render(0, cut.getCharsPerSource() + 16)
                .length() > cut.getText().length() + 3 * (17_408 - ResearchTeamAgent.CONCEPT_REVIEW_BUDGET
                - ResearchTeamAgent.CONTEXT_MARGIN_TOKENS - prompt));
        assertTrue(emitter.logs.get(0), emitter.logs.get(0).contains("every source text cut to at most "
                + cut.getCharsPerSource() + " characters to fit the model's context of 17408 tokens"));
    }

    /** A request that fits goes out unchanged: the host is not asked again and nothing is logged. */
    @Test
    public void aReviewThatFitsIsSentUnchanged() {
        Host host = new Host(liveSearch(12));
        String full = host.full();
        Model model = new Model(131_072, SCOPING_ANSWER);
        ReviewMaterial material = ReviewMaterial.of(full, host);
        assertTrue(agent(model, LIVE_CONCEPT).reviewTurn(TeamAgentPlaybook.sourceReviewInstruction(), material,
                scoping()).isOk());
        assertEquals(0, host.renders);
        assertNull(material.usedCut());
        assertNull(material.usedNote());
        List<ChatMessage> sent = model.calls.get(0);
        assertEquals("the same message as before the fit",
                TeamAgentPlaybook.withSourceMaterial(TeamAgentPlaybook.sourceReviewInstruction(), full).trim(),
                sent.get(sent.size() - 1).getContent());
    }

    /** The history window goes first, as for every turn; only then the material is shortened. */
    @Test
    public void theHistoryWindowGoesBeforeTheMaterial() {
        Host host = new Host(liveSearch(12));
        Model model = new Model(16_384, SCOPING_ANSWER,
                "{\"assistantMessage\":\"Zweite Antwort über Wechselrichter und Einspeisung, ganz anders.\","
                        + "\"researchBriefMarkdown\":\"Brief\",\"searchSuggestions\":[]}");
        ResearchTeamAgent agent = agent(model, 2_000);
        // A conversation before the review fills the review's window of 1,500 tokens.
        TeamAgentResult chat = agent.respond("Ich möchte ein Buch über Balkonkraftwerke " + prose("Frage", 3_000),
                scoping());
        assertTrue(chat.isOk());
        agent.completeTurn(chat, "");
        ReviewMaterial material = ReviewMaterial.of(host.full(), host);
        assertTrue(agent.reviewTurn(TeamAgentPlaybook.sourceReviewInstruction(), material, scoping()).isOk());
        List<ChatMessage> sent = model.calls.get(1);
        boolean history = false;
        for (ChatMessage message : sent) {
            history |= message.getKind() != null;
        }
        assertNotNull("the live sizes need a cut", material.usedCut());
        assertFalse("the material is only shortened once the window is empty", history);
        // With room for both, the window and the whole material go out together.
        Model roomy = new Model(65_536, SCOPING_ANSWER);
        ResearchTeamAgent wide = agent(roomy, 2_000);
        TeamAgentResult first = wide.respond("Ich möchte ein Buch über Balkonkraftwerke", scoping());
        wide.completeTurn(first, "");
        ReviewMaterial whole = ReviewMaterial.of(host.full(), host);
        assertTrue(wide.reviewTurn(TeamAgentPlaybook.sourceReviewInstruction(), whole, scoping()).isOk());
        boolean roomyHistory = false;
        for (ChatMessage message : roomy.calls.get(1)) {
            roomyHistory |= message.getKind() != null;
        }
        assertTrue(roomyHistory);
        assertNull(whole.usedCut());
    }

    /**
     * At 8,192 the Concept review cannot fit at all (its answer budget of 4,096 and the margin leave 3,072 tokens for a
     * prompt whose fixed part alone is larger): it fails as before, visibly, nothing is sent, and the detail says that
     * even the shortest material did not fit.
     */
    @Test
    public void atEightThousandTheConceptReviewFailsVisiblyAndSendsNothing() {
        Host host = new Host(liveSearch(12));
        ReviewMaterial material = ReviewMaterial.of(host.full(), host);
        Emitter emitter = new Emitter();
        Model model = review(8_192, LIVE_CONCEPT, material, emitter);
        assertTrue("nothing is sent", model.calls.isEmpty());
        assertEquals("the line names the cause: a retry alone cannot help",
                Collections.singletonList(PostSearchReview.contextTooSmallMessage("de")), emitter.visible);
        assertEquals(1, emitter.logs.size());
        assertTrue(emitter.logs.get(0), emitter.logs.get(0).startsWith("source review turn not ok: CONTEXT_TOO_LARGE"));
        assertTrue(emitter.logs.get(0), emitter.logs.get(0).contains("exceed num_ctx 8192 (even with the shortest "
                + "review material: every source text cut to at most 500 characters, then fewer sources down to one)"));
        assertNull(material.usedCut());
    }

    /** The Sources phase reviews with a summary only (answer budget 3,072): at 16,384 it fits the same way. */
    @Test
    public void theSourcesPhaseReviewFitsTheProductContextToo() {
        Host host = new Host(liveSearch(12));
        Model model = new Model(16_384, "{\"assistantMessage\":\"Die Quellen nennen die 800-Watt-Grenze.\"}");
        PhaseContextAssembler assembler = new PhaseContextAssembler(new PhaseContextAssembler.CurrentDate() {
            public String today() {
                return "2026-12-12";
            }
        }).withCurrentConceptSummary(new PhaseContextAssembler.CurrentConceptSummary() {
            public String rendered() {
                return prose("Zusammenfassung", 9_000);
            }
        }).withPhaseArtifact(new PhaseContextAssembler.PhaseArtifact() {
            public String rendered(String phaseId) {
                return prose("Suchplan", 9_000);
            }
        });
        ResearchTeamAgent agent = new ResearchTeamAgent(model, PhaseAssistantProfileRegistry.defaults(), assembler);
        ReviewMaterial material = ReviewMaterial.of(host.full(), host);
        TeamAgentStateView research = new TeamAgentStateView("research", "running", Collections.<String>emptyList())
                .withSources(prose("Titel", 1_500));
        assertTrue(agent.reviewTurn(TeamAgentPlaybook.sourceSummaryInstruction(), material, research).isOk());
        assertEquals(Integer.valueOf(ResearchTeamAgent.SOURCES_REVIEW_BUDGET), model.budgets.get(0));
        assertTrue(model.promptTokens(0) + ResearchTeamAgent.SOURCES_REVIEW_BUDGET
                + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS <= 16_384);
        assertNotNull("this context needs a cut", material.usedCut());
    }

    /** The second try after a repeated answer is fitted the same way, with its note after the material. */
    @Test
    public void theSecondTryAfterARepeatIsFittedAndKeepsItsNoteLast() {
        Host host = new Host(liveSearch(12));
        String same = "{\"assistantMessage\":\"" + ReviewRepeatTest.LIVE + "\",\"researchBriefMarkdown\":\"B\","
                + "\"searchSuggestions\":[]}";
        String other = "{\"assistantMessage\":\"" + ReviewRepeatTest.OTHER + "\",\"researchBriefMarkdown\":\"B\","
                + "\"searchSuggestions\":[]}";
        Model model = new Model(16_384, same, same, other);
        ResearchTeamAgent agent = agent(model, LIVE_CONCEPT);
        assertTrue(agent.reviewTurn(TeamAgentPlaybook.sourceReviewInstruction(), ReviewMaterial.of(host.full(), host),
                scoping()).isOk());
        TeamAgentResult second = agent.reviewTurn(TeamAgentPlaybook.sourceReviewInstruction(),
                ReviewMaterial.of(host.full(), host), scoping());
        assertTrue(second.isOk());
        assertEquals(3, model.calls.size());
        List<ChatMessage> retry = model.calls.get(2);
        String last = retry.get(retry.size() - 1).getContent();
        assertTrue("the note comes after the material", last.endsWith(TeamAgentPlaybook.repeatedReviewNote()));
        assertTrue(last.indexOf("Source material of THIS search") < last.indexOf(
                TeamAgentPlaybook.repeatedReviewNote()));
        assertTrue(model.promptTokens(2) + ResearchTeamAgent.CONCEPT_REVIEW_BUDGET
                + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS <= 16_384);
    }

    // ------------------------------------------------------------------ the material alone

    @Test
    public void aFixedMaterialCannotBeShortened() {
        ReviewMaterial fixed = ReviewMaterial.fixed("--- s1\ntext: " + prose("x", 3_000) + "\n");
        assertFalse(fixed.canShorten());
        assertNull(fixed.within(1_000));
        assertEquals(fixed.full(), fixed.within(10_000).getText());
        assertFalse(fixed.within(10_000).isCut());
    }

    @Test
    public void theTextLimitIsTheHighestThatFits() {
        Host host = new Host(liveSearch(12));
        ReviewMaterial material = ReviewMaterial.of(host.full(), host);
        int budget = (host.full().length() + host.render(0, ReviewMaterial.FLOOR_CHARS).length()) / 2;
        ReviewMaterial.Cut cut = material.within(budget);
        assertNotNull(cut);
        assertTrue(cut.getText().length() <= budget);
        assertEquals(0, cut.getSources());
        assertTrue("a limit 16 characters higher would not fit",
                host.render(0, cut.getCharsPerSource() + 16).length() > budget);
        assertEquals(cut.getText(), host.render(0, cut.getCharsPerSource()));
    }

    @Test
    public void belowOneSourceAtTheFloorThereIsNoCut() {
        Host host = new Host(liveSearch(12));
        ReviewMaterial material = ReviewMaterial.of(host.full(), host);
        assertNull(material.within(host.render(1, ReviewMaterial.FLOOR_CHARS).length() - 1));
        ReviewMaterial.Cut one = material.within(host.render(1, ReviewMaterial.FLOOR_CHARS).length());
        assertEquals(1, one.getSources());
        assertNull("a host that cannot render gives no cut", ReviewMaterial.of(host.full(),
                new ReviewMaterial.Renderer() {
                    public String render(int maxSources, int maxCharsPerSource) {
                        throw new IllegalStateException("host gone");
                    }
                }).within(1_000));
    }

    /** Texts already at or below the floor: only sources are left out, and the log does not claim a text cut. */
    @Test
    public void whenOnlySourcesAreLeftOutTheLogSaysOnlyThat() {
        List<Source> shortTexts = new ArrayList<Source>();
        for (int i = 1; i <= 12; i++) {
            shortTexts.add(new Source("source-" + (200 + i), prose("Kurz" + i, 300)));
        }
        Host host = new Host(shortTexts);
        ReviewMaterial material = ReviewMaterial.of(host.full(), host);
        ReviewMaterial.Cut cut = material.within(host.full().length() / 2);
        assertNotNull(cut);
        assertEquals(0, cut.getCharsPerSource());
        assertTrue(cut.getSources() > 0 && cut.getSources() < 12);
        assertFalse(cut.getText().contains("[…]"));
        assertEquals("review material shortened from " + host.full().length() + " to " + cut.getText().length()
                + " characters: only the " + cut.getSources() + " best-ranked sources shown", cut.describe());
    }

    @Test
    public void theSourceBoundCountsTheHostsSourceLines() {
        assertEquals(3, ReviewMaterial.sourceBlocks("--- a\ntext: x\n--- b\ntext: y\n--- c\ntext: z\n"));
        assertEquals(1, ReviewMaterial.sourceBlocks("No sources to review."));
    }
}
