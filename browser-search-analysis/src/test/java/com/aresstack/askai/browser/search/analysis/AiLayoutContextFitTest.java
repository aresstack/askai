package com.aresstack.askai.browser.search.analysis;

import com.aresstack.askai.browser.render.RenderedBox;
import com.aresstack.askai.browser.search.AiLayoutResolverSettings;
import com.aresstack.askai.browser.search.LegacyBrowserSearchDefaults;
import com.aresstack.askai.browser.search.LegacyBrowserSearchSettings;
import com.aresstack.askai.browser.search.inference.CancellationSignal;
import com.aresstack.askai.browser.search.inference.InferenceBudgetGate;
import com.aresstack.askai.browser.search.inference.RetryDelay;
import com.aresstack.askai.browser.search.inference.RetryDelayResult;
import com.aresstack.askai.browser.search.inference.StructuredInferenceRequest;
import com.aresstack.askai.browser.search.layout.EngineFamily;
import com.aresstack.askai.browser.search.layout.MechanicalConfidenceOutcome;
import com.aresstack.askai.browser.search.layout.SearchPageAnalysisArtifact;
import com.aresstack.askai.browser.search.layout.SearchPageContainerCandidate;
import com.aresstack.askai.browser.search.layout.SearchPageLayoutResolutionRequest;
import com.aresstack.askai.browser.search.layout.SearchPageLayoutResolverOutcome;
import com.aresstack.askai.browser.search.layout.SearchPageLayoutResolverResult;
import com.aresstack.askai.browser.search.layout.SearchPageSignalScore;
import com.aresstack.askai.browser.search.repair.SearchLayoutRepairAttemptId;
import com.aresstack.askai.browser.search.repair.SearchLayoutRepairRequest;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A16: every layout-repair request fits the context of the model bound to the port, tested at 16,384 tokens (the
 * local model's product context) and at 8,192. The fit rule is the research runtime's: prompt characters / 3,
 * rounded up, + answer budget + 1,024 margin must not exceed the bound context. A request that fits goes out
 * byte-identical; a larger one is rendered again through the real prompt factory from a shorter view, in the fixed
 * order (structure signatures, text excerpts, the carried previous answer, the lowest-scored candidates down to
 * eight), and only as far as needed; one that does not fit even at its shortest is not sent at all.
 *
 * <p>The pages are sized like the audited live ones: 24 candidates, excerpts of 200 characters, a typical first
 * attempt of about 5,000 tokens, a page with four wide DOM structures (signatures of 2,400 characters) about 8,000,
 * and a page where every structure is wide about 23,000.</p>
 */
public class AiLayoutContextFitTest {

    private static final int LOCAL_CONTEXT = 16_384;
    private static final int SMALL_CONTEXT = 8_192;
    private static final int MARGIN = 1_024;
    private static final int WIDE = 2_400;
    /** An answer budget that leaves a low-confidence repair at 16,384 room only without its 14 lowest candidates. */
    private static final int LOCAL_REPAIR_BUDGET = 11_500;

    private final LegacyBrowserSearchSettings defaults = LegacyBrowserSearchDefaults.create();
    private final SearchPageLayoutPromptFactory factory = new SearchPageLayoutPromptFactory();

    // ---- (a) a request that fits goes out unchanged

    @Test
    public void aTypicalPageGoesOutUnchangedAtBothContexts() {
        SearchPageAnalysisArtifact page = page("typical", 0);
        for (int context : new int[]{LOCAL_CONTEXT, SMALL_CONTEXT}) {
            ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                    .thenSuccess(validAnswer(page)).withContext(context);
            SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai(2_000)));

            assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
            assertEquals(1, port.callCount());
            StructuredInferenceRequest sent = port.requests.get(0);
            assertEquals("byte-identical to the prompt of the whole artifact at " + context,
                    factory.userPrompt(page, ai(2_000)), sent.userPrompt);
            assertEquals(factory.systemPrompt(ai(2_000)), sent.systemPrompt);
            assertTrue("nothing cut, nothing logged at " + context, result.contextNotes.isEmpty());
            assertFits(sent, context);
        }
    }

    @Test
    public void aPageWithFourWideStructuresIsUnchangedAtTheLocalContext() {
        SearchPageAnalysisArtifact page = page("mixed", 4);
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(validAnswer(page)).withContext(LOCAL_CONTEXT);
        SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai(2_000)));

        assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
        assertEquals(factory.userPrompt(page, ai(2_000)), port.requests.get(0).userPrompt);
        assertTrue(result.contextNotes.isEmpty());
    }

    @Test
    public void anUnknownContextSendsEvenAnOversizedPromptUnchanged() {
        SearchPageAnalysisArtifact page = page("wide", 24);
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(validAnswer(page));
        SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai(2_000)));

        assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
        assertEquals("no bound context known: no fit", factory.userPrompt(page, ai(2_000)),
                port.requests.get(0).userPrompt);
        assertTrue(result.contextNotes.isEmpty());
    }

    // ---- (b) an oversized request is shortened in order, fits, and is not cut further than needed

    @Test
    public void wideSignaturesAloneAreCutWhenThatIsEnough() {
        // Four wide structures at 8,192; every structure at 16,384: cutting the signatures is enough.
        Object[][] cases = {{page("mixed", 4), SMALL_CONTEXT, 4}, {page("wide", 24), LOCAL_CONTEXT, 24}};
        for (Object[] c : cases) {
            SearchPageAnalysisArtifact page = (SearchPageAnalysisArtifact) c[0];
            int context = (Integer) c[1];
            int wide = (Integer) c[2];
            AiLayoutResolverSettings ai = ai(2_000);
            ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                    .thenSuccess(validAnswer(page)).withContext(context);
            SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai));

            assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
            StructuredInferenceRequest sent = port.requests.get(0);
            assertFalse("the whole prompt would not fit at " + context,
                    fits(ai.systemPromptTemplate, factory.userPrompt(page, ai), 2_000, context));
            assertFits(sent, context);
            assertEquals("signatures cut to 200, nothing else", factory.userPrompt(
                    view(page, 200, 0, Collections.<String>emptySet()), ai), sent.userPrompt);
            assertTrue("excerpts stay whole", sent.userPrompt.contains(excerpt(page, 5)));
            assertEquals(1, result.contextNotes.size());
            assertEquals("layout repair prompt of attempt 1 shortened from "
                    + chars(ai.systemPromptTemplate, factory.userPrompt(page, ai)) + " to "
                    + chars(sent.systemPrompt, sent.userPrompt) + " characters to fit the context of " + context
                    + " tokens: structure signatures of " + wide + " candidates cut to 200 characters",
                    result.contextNotes.get(0).substring(0, result.contextNotes.get(0).indexOf(" (prompt about")));
        }
    }

    @Test
    public void anAllWidePageAtTheSmallContextCutsSignaturesThenExcerpts() {
        SearchPageAnalysisArtifact page = page("wide", 24);
        AiLayoutResolverSettings ai = ai(2_000);
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(validAnswer(page)).withContext(SMALL_CONTEXT);
        SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai));

        assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
        StructuredInferenceRequest sent = port.requests.get(0);
        assertFits(sent, SMALL_CONTEXT);
        assertFalse("the signatures alone are not enough", fits(sent.systemPrompt,
                factory.userPrompt(view(page, 200, 0, Collections.<String>emptySet()), ai), 2_000, SMALL_CONTEXT));
        assertEquals("signatures, then excerpts; every candidate still shown", factory.userPrompt(
                view(page, 200, 80, Collections.<String>emptySet()), ai), sent.userPrompt);
        assertEquals(24, shown(page, sent.userPrompt).size());
        assertEquals(1, result.contextNotes.size());
        assertTrue(result.contextNotes.get(0), result.contextNotes.get(0).startsWith(
                "layout repair prompt of attempt 1 shortened from "
                        + chars(ai.systemPromptTemplate, factory.userPrompt(page, ai)) + " to "
                        + chars(sent.systemPrompt, sent.userPrompt) + " characters to fit the context of 8192 tokens: "
                        + "structure signatures of 24 candidates cut to 200 characters, "
                        + "text excerpts of 24 candidates cut to 80 characters (prompt about "));
    }

    @Test
    public void anAllWideRepairAtTheSmallContextLosesItsLowestScoredCandidates() {
        SearchPageAnalysisArtifact page = page("wide", 24);
        AiLayoutResolverSettings ai = ai(2_000);
        String rejected = answerNaming(page, "c-01", Arrays.asList("x-901", "x-902", "x-903"), 2_400);
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(rejected).thenSuccess(validAnswer(page)).withContext(SMALL_CONTEXT);
        SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai));

        assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
        assertEquals(2, port.callCount());
        List<String> violations = result.attempts.get(0).violations;
        StructuredInferenceRequest repair = port.requests.get(1);
        assertFits(repair, SMALL_CONTEXT);

        // Which candidates went: the lowest scored, never the preferred region (c-01) nor its parent (c-00),
        // although both score lower than every one that went.
        List<String> leftOut = leftOut(page, repair.userPrompt);
        assertFalse("candidates had to go", leftOut.isEmpty());
        assertTrue("down to the floor at most", 24 - leftOut.size() >= 8);
        assertEquals(lowestScoredDroppable(leftOut.size()), sortedByScore(page, leftOut));
        assertTrue("c-00 and c-01 score lowest of all", score(page, "c-01") < score(page, "c-23")
                && score(page, "c-00") < score(page, "c-23"));
        assertTrue(shown(page, repair.userPrompt).containsAll(Arrays.asList("c-00", "c-01")));
        for (String id : leftOut) {
            assertFalse(id + " is gone from the list AND from the allowed ids", repair.userPrompt.contains(id));
        }
        // Exactly the cut order: signatures, excerpts, previous answer, then the candidates, rendered by the real
        // factory; the violations whole.
        String previous = cutText(rejected, 1_500);
        SearchPageAnalysisArtifact sentView = view(page, 200, 80, new HashSet<String>(leftOut));
        assertEquals(factory.userPrompt(sentView, ai) + factory.repairSuffix(sentView, previous, violations, true,
                true), repair.userPrompt);
        for (String violation : violations) {
            assertTrue("violation kept whole: " + violation, repair.userPrompt.contains("\n- " + violation));
        }
        // Not further than needed: with the last candidate that went still in, the prompt would not fit.
        Set<String> oneFewer = new HashSet<String>(leftOut);
        oneFewer.remove(lowestScoredDroppable(leftOut.size()).get(leftOut.size() - 1));
        SearchPageAnalysisArtifact widerView = view(page, 200, 80, oneFewer);
        assertFalse(fits(repair.systemPrompt, factory.userPrompt(widerView, ai) + factory.repairSuffix(widerView,
                previous, violations, true, true), 2_000, SMALL_CONTEXT));

        String note = result.contextNotes.get(1);
        assertTrue(note, note.startsWith("layout repair prompt of attempt 2 shortened from "));
        assertTrue(note, note.contains(" characters to fit the context of 8192 tokens: "
                + "structure signatures of 24 candidates cut to 200 characters, "
                + "text excerpts of 24 candidates cut to 80 characters, "
                + "previous answer cut from " + rejected.length() + " to 1500 characters, "
                + leftOut.size() + " lowest-scored candidates left out (" + join(lowestScoredDroppable(
                leftOut.size())) + "), " + (24 - leftOut.size()) + " shown (prompt about "));
        assertTrue(note, note.endsWith("+ answer 2000 + margin 1024)"));
    }

    @Test
    public void aRepairAttemptCutsTheCarriedAnswerButKeepsTheViolationsWhole() {
        SearchPageAnalysisArtifact page = page("mixed", 4);
        AiLayoutResolverSettings ai = ai(2_000);
        String rejected = answerNaming(page, "c-01", Arrays.asList("x-901", "x-902", "x-903"), 2_400);
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(rejected).thenSuccess(validAnswer(page)).withContext(SMALL_CONTEXT);
        SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai));

        assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
        assertEquals(2, port.callCount());
        List<String> violations = result.attempts.get(0).violations;
        assertEquals(3, violations.size());
        StructuredInferenceRequest repair = port.requests.get(1);
        assertFits(repair, SMALL_CONTEXT);
        // The whole repair would not fit, nor with the signatures and excerpts cut alone.
        SearchPageAnalysisArtifact shortView = view(page, 200, 80, Collections.<String>emptySet());
        assertFalse(fits(repair.systemPrompt, factory.userPrompt(shortView, ai)
                + factory.repairSuffix(shortView, rejected, violations, true, true), 2_000, SMALL_CONTEXT));
        assertEquals("signatures, excerpts, then the previous answer cut to 1,500 characters",
                factory.userPrompt(shortView, ai) + factory.repairSuffix(shortView, cutText(rejected, 1_500),
                        violations, true, true), repair.userPrompt);
        for (String violation : violations) {
            assertTrue("violation kept whole: " + violation, repair.userPrompt.contains("\n- " + violation));
        }
        assertEquals("no candidate left out", 24, shown(page, repair.userPrompt).size());

        assertEquals(2, result.contextNotes.size());
        assertTrue(result.contextNotes.get(0), result.contextNotes.get(0).contains(
                "attempt 1 shortened from ") && result.contextNotes.get(0).contains(
                "tokens: structure signatures of 4 candidates cut to 200 characters ("));
        assertTrue(result.contextNotes.get(1), result.contextNotes.get(1).contains(
                "layout repair prompt of attempt 2 shortened from ") && result.contextNotes.get(1).contains(
                " to fit the context of 8192 tokens: structure signatures of 4 candidates cut to 200 characters, "
                        + "text excerpts of 24 candidates cut to 80 characters, "
                        + "previous answer cut from " + rejected.length() + " to 1500 characters ("));
    }

    @Test
    public void aRepairAttemptOfAnAllWidePageFitsAtTheLocalContext() {
        SearchPageAnalysisArtifact page = page("wide", 24);
        AiLayoutResolverSettings ai = ai(2_000);
        String rejected = answerNaming(page, "c-01", Arrays.asList("x-901"), 4_000);
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(rejected).thenSuccess(validAnswer(page)).withContext(LOCAL_CONTEXT);
        SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai));

        assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
        StructuredInferenceRequest repair = port.requests.get(1);
        assertFits(repair, LOCAL_CONTEXT);
        assertTrue("the repair still carries its previous answer", repair.userPrompt.contains("Previous response:"));
        assertTrue("the violation is carried whole", repair.userPrompt.contains(
                result.attempts.get(0).violations.get(0)));
        assertEquals(2, result.contextNotes.size());
    }

    // ---- (c) below the floor nothing is sent and the detail says why

    @Test
    public void belowTheFloorNothingIsSentAndTheDetailNamesTheSizes() {
        // A configured answer budget that leaves too little room for even eight shortened candidates.
        int[][] cases = {{SMALL_CONTEXT, 6_000}, {LOCAL_CONTEXT, 14_000}};
        for (int[] c : cases) {
            int context = c[0];
            int budget = c[1];
            SearchPageAnalysisArtifact page = page("wide", 24);
            ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                    .thenSuccess(validAnswer(page)).withContext(context);
            SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai(budget)));

            assertEquals("the engine fallback applies", SearchPageLayoutResolverOutcome.AI_UNAVAILABLE,
                    result.outcome);
            assertEquals("nothing sent at " + context, 0, port.callCount());
            assertTrue(result.attempts.isEmpty());
            String detail = result.diagnostic;
            assertTrue(detail, detail.startsWith("context too large: layout repair prompt of attempt 1 is still "));
            assertTrue(detail, detail.contains("(from " + chars(ai(budget).systemPromptTemplate,
                    factory.userPrompt(page, ai(budget))) + ") at its shortest"));
            assertTrue(detail, detail.contains("), 8 shown, floor 8 candidates): "));
            assertTrue(detail, detail.contains("+ answer " + budget + " + margin 1024 exceed the context of "
                    + context + " tokens; not sent"));
            assertEquals(Collections.singletonList(detail), result.contextNotes);
        }
    }

    @Test
    public void aRepairWhoseViolationsAloneOverflowIsNotSent() {
        // The first answer invented 90 ids; the repair keeps all 90 violations whole and cannot fit at 8,192.
        SearchPageAnalysisArtifact page = page("mixed", 4);
        List<String> invented = new ArrayList<String>();
        for (int i = 0; i < 90; i++) {
            invented.add("invented-container-" + (1000 + i));
        }
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(answerNaming(page, "c-01", invented, 0)).thenSuccess(validAnswer(page))
                .withContext(SMALL_CONTEXT);
        final List<Long> waits = new ArrayList<Long>();
        RetryDelay recording = new RetryDelay() {
            public RetryDelayResult await(long delayMillis, CancellationSignal cancellationSignal) {
                waits.add(delayMillis);
                return RetryDelayResult.COMPLETED;
            }
        };
        SearchPageLayoutResolverResult result = new AiSearchPageLayoutResolver(port, defaults.extraction,
                InferenceBudgetGate.ALLOW_ALL, recording).resolve(request(page, ai(2_000)));

        assertEquals(SearchPageLayoutResolverOutcome.AI_UNAVAILABLE, result.outcome);
        assertEquals("only the first attempt went out", 1, port.callCount());
        assertTrue("a repair that is not sent does not wait its backoff first: " + waits, waits.isEmpty());
        assertEquals("the rejected first attempt stays in the history", 1, result.attempts.size());
        assertEquals(90, result.attempts.get(0).violations.size());
        assertTrue(result.diagnostic, result.diagnostic.startsWith(
                "context too large: layout repair prompt of attempt 2 is still "));
        assertTrue(result.diagnostic, result.diagnostic.contains("), 8 shown, floor 8 candidates): "));
        assertTrue(result.diagnostic, result.diagnostic.endsWith(
                "exceed the context of 8192 tokens; not sent"));
        assertEquals(2, result.contextNotes.size());
        assertEquals(result.diagnostic, result.contextNotes.get(1));
    }

    // ---- (d) a low-confidence page: the analysis prefers every candidate, so the parent rule keeps the prompt whole

    @Test
    public void aLowConfidenceRepairLeavesOutChildrenBeforeTheirParents() {
        // The real low-confidence shape: every candidate preferred. The region c-01 (0.05) and the side module c-12
        // (0.06) score lowest of the page; both stay while a shown candidate names them as parent=, and c-12 goes
        // only after its three children c-13..c-15. Cases: {context, answer budget, whether c-12 goes too}. The
        // first is the shape the review found at 8,192 (20 violations, a previous answer of 2,400 characters),
        // where the region used to go first; the other two leave out more, past c-12 and into the blocks.
        int[][] cases = {{SMALL_CONTEXT, 2_000, 0}, {SMALL_CONTEXT, 3_500, 1}, {LOCAL_CONTEXT, LOCAL_REPAIR_BUDGET, 1}};
        for (int[] c : cases) {
            int context = c[0];
            int budget = c[1];
            boolean pastTheModule = c[2] == 1;
            SearchPageAnalysisArtifact page = lowConfidencePage("low");
            AiLayoutResolverSettings ai = ai(budget);
            String rejected = answerNaming(page, "c-01", invented(20), 2_400);
            ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                    .thenSuccess(rejected).thenSuccess(validAnswer(page)).withContext(context);
            SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai));

            assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
            assertEquals(2, port.callCount());
            StructuredInferenceRequest repair = port.requests.get(1);
            assertFits(repair, context);
            List<String> leftOut = leftOut(page, repair.userPrompt);
            assertFalse("candidates had to go at " + context + "/" + budget, leftOut.isEmpty());
            assertEquals("c-12 goes only after c-13..c-15 at " + context + "/" + budget + ": " + leftOut,
                    pastTheModule, leftOut.contains("c-12"));
            assertTrue("down to the floor at most", 24 - leftOut.size() >= 8);
            List<String> order = lowConfidenceLeaveOutOrder().subList(0, leftOut.size());
            assertEquals("children before their parents, otherwise the lowest score first at " + context,
                    new HashSet<String>(order), new HashSet<String>(leftOut));
            assertTrue("the region and the column stay although they score lowest",
                    shown(page, repair.userPrompt).containsAll(Arrays.asList("c-00", "c-01", "c-02")));
            assertParentsAllowed(repair.userPrompt);

            List<String> violations = result.attempts.get(0).violations;
            assertEquals(20, violations.size());
            String previous = cutText(rejected, 1_500);
            SearchPageAnalysisArtifact sentView = view(page, 200, 80, new HashSet<String>(leftOut));
            assertEquals(factory.userPrompt(sentView, ai) + factory.repairSuffix(sentView, previous, violations,
                    true, true), repair.userPrompt);
            // Not further than needed: with the last one that went still in, the prompt would not fit.
            Set<String> oneFewer = new HashSet<String>(order.subList(0, order.size() - 1));
            SearchPageAnalysisArtifact widerView = view(page, 200, 80, oneFewer);
            assertFalse(fits(repair.systemPrompt, factory.userPrompt(widerView, ai) + factory.repairSuffix(
                    widerView, previous, violations, true, true), budget, context));
            String note = result.contextNotes.get(result.contextNotes.size() - 1);
            assertTrue(note, note.contains(", " + leftOut.size() + " lowest-scored candidates left out ("
                    + join(order) + "), " + (24 - leftOut.size()) + " shown (prompt about "));
        }
    }

    @Test
    public void aLowConfidencePageAtItsShortestKeepsItsRegionWithItsBlocks() {
        // Below the floor on a low-confidence page: the eight that stay are the column, the region and the six
        // top-scored blocks, never a block without its region.
        SearchPageAnalysisArtifact page = lowConfidencePage("low");
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(validAnswer(page)).withContext(SMALL_CONTEXT);
        SearchPageLayoutResolverResult result = resolver(port).resolve(request(page, ai(6_000)));

        assertEquals(SearchPageLayoutResolverOutcome.AI_UNAVAILABLE, result.outcome);
        assertEquals(0, port.callCount());
        assertTrue(result.diagnostic, result.diagnostic.contains("16 lowest-scored candidates left out ("
                + join(lowConfidenceLeaveOutOrder().subList(0, 16)) + "), 8 shown, floor 8 candidates): "));
    }

    @Test
    public void theTopScoredCandidateStandsForAPreferenceOfEveryCandidate() {
        SearchPageAnalysisArtifact low = lowConfidencePage("low");
        assertEquals("every candidate preferred: the top-scored one and its parent",
                new HashSet<String>(Arrays.asList("c-02", "c-01")), SearchPageLayoutPromptFit.protectedIds(low));
        SearchPageAnalysisArtifact high = page("high", 0);
        assertEquals("one preferred: it and its parent", new HashSet<String>(Arrays.asList("c-01", "c-00")),
                SearchPageLayoutPromptFit.protectedIds(high));
    }

    @Test
    public void aCutTextEndsWithTheMarkAndKeepsItsLimit() {
        assertEquals("abc\u2026", SearchPageLayoutPromptFit.cut("abcdefgh", 4));
        assertEquals(4, SearchPageLayoutPromptFit.cut("abcdefgh", 4).length());
        assertEquals("abcd", SearchPageLayoutPromptFit.cut("abcd", 4));
        assertEquals("abcdefgh", SearchPageLayoutPromptFit.cut("abcdefgh", 0));
        assertEquals("a surrogate pair is never split", "ab\u2026",
                SearchPageLayoutPromptFit.cut("ab\uD83D\uDE00cdef", 4));
    }

    // ---- the log channel: the coordinator's diagnostics, which the research runtime prints

    @Test
    public void theCoordinatorDiagnosticsCarryTheCutAndTheRefusal() {
        SearchPageAnalysisArtifact page = page("wide", 24);
        ScriptedStructuredInferencePort port = new ScriptedStructuredInferencePort()
                .thenSuccess(validAnswer(page)).withContext(SMALL_CONTEXT);
        SearchLayoutRepairCoordination fitted = new SearchLayoutRepairCoordinator(
                LayoutTestSupport.withAiLayoutResolver(defaults, ai(2_000)), port, InferenceBudgetGate.ALLOW_ALL,
                RetryDelay.IMMEDIATE, null).coordinate(ticket(page), CancellationSignal.NONE, 1000L);
        assertTrue(fitted.shouldSubmit());
        assertTrue(fitted.diagnostics.toString(), contains(fitted.diagnostics,
                "layout repair prompt of attempt 1 shortened from "));

        ScriptedStructuredInferencePort refusing = new ScriptedStructuredInferencePort()
                .thenSuccess(validAnswer(page)).withContext(SMALL_CONTEXT);
        SearchLayoutRepairCoordination refused = new SearchLayoutRepairCoordinator(
                LayoutTestSupport.withAiLayoutResolver(defaults, ai(6_000)), refusing,
                InferenceBudgetGate.ALLOW_ALL, RetryDelay.IMMEDIATE, null)
                .coordinate(ticket(page), CancellationSignal.NONE, 1000L);
        assertFalse(refused.shouldSubmit());
        assertEquals(0, refusing.callCount());
        assertTrue(refused.diagnostics.toString(), contains(refused.diagnostics,
                "AI layout resolver: AI_UNAVAILABLE after 0 attempt(s)"));
        assertTrue(refused.diagnostics.toString(), contains(refused.diagnostics, "context too large: "));
    }

    // ---- fixtures

    private AiSearchPageLayoutResolver resolver(ScriptedStructuredInferencePort port) {
        return new AiSearchPageLayoutResolver(port, defaults.extraction);
    }

    private SearchPageLayoutResolutionRequest request(SearchPageAnalysisArtifact page, AiLayoutResolverSettings ai) {
        return new SearchPageLayoutResolutionRequest(page, ai, defaults.diagnostics, CancellationSignal.NONE);
    }

    /** The default prompts and retry policy (three attempts) with the given answer budget. */
    private static AiLayoutResolverSettings ai(int answerBudget) {
        AiLayoutResolverSettings d = LegacyBrowserSearchDefaults.create().aiLayoutResolver;
        return new AiLayoutResolverSettings(true, d.modelProfileId, d.reasoningEffort, d.temperature, answerBudget,
                d.systemPromptTemplate, d.userPromptTemplate, LayoutTestSupport.retryPolicy(3));
    }

    private SearchLayoutRepairRequest ticket(SearchPageAnalysisArtifact page) {
        return new SearchLayoutRepairRequest(new SearchLayoutRepairAttemptId("repair-fit"), page.searchQuery,
                "engine.example", page.engineFamily, page.snapshotId, page.snapshotGeneration,
                page.documentFingerprint, "layout-fp", page,
                new SearchPageAnalysisDiagnosticArtifactBuilder(defaults.diagnostics)
                        .build(page, null, "NONE", "REPAIR_REQUIRED"),
                1000L, 2000L);
    }

    /**
     * A result page as the analysis offers it: the page column c-00 and the organic region c-01 the analysis
     * prefers (the two lowest scores of the page), ten result blocks c-02..c-11 under the region and twelve other
     * containers c-12..c-23 (navigation, ads, side modules) under the column, scored 0.42 down to 0.20. The first
     * {@code wide} candidates carry a full-width depth-3 structure signature of 2,400 characters, the others one of
     * about 120. A single preferred container is what the analysis offers for a page it read with high confidence
     * but could not extract; the region scores low here on purpose, so the protection, not the score, keeps it.
     */
    static SearchPageAnalysisArtifact page(String snapshotId, int wide) {
        List<SearchPageContainerCandidate> candidates = new ArrayList<SearchPageContainerCandidate>();
        for (int i = 0; i < 24; i++) {
            String id = id(i);
            String parent = i == 0 ? "" : i == 1 ? "c-00" : i <= 11 ? "c-01" : "c-00";
            double score = i == 0 ? 0.10 : i == 1 ? 0.15 : i <= 11 ? 0.82 - i * 0.01 : 0.42 - (i - 12) * 0.02;
            String signature = signature(i < wide ? WIDE : 120, i);
            String excerpt = excerptText(i);
            candidates.add(new SearchPageContainerCandidate(id, parent, i <= 1 ? "main" : "div",
                    i == 12 ? "navigation" : "", Collections.<String>emptyList(), excerpt, 900, 600, 1, 6, 1, 0, 5,
                    new RenderedBox(300, 120 + i * 40, 680, 120), 1.0, i == 1, 0.1, 0.2, 0.0, 0.0, "", false,
                    signature, i >= 2 && i <= 11 ? 9 : 0, "html>body>div", scores(i), round3(score), ""));
        }
        return new SearchPageAnalysisArtifact("analysis-" + snapshotId + "-1", snapshotId, 1L, "fp-" + snapshotId,
                "balkonkraftwerk anmelden netzbetreiber", EngineFamily.GENERIC,
                "https://engine.example/search?q=balkonkraftwerk+anmelden+netzbetreiber", "Search results",
                MechanicalConfidenceOutcome.HIGH_CONFIDENCE, 0.8, Collections.singletonList("c-01"), candidates,
                Collections.<String>emptyList(), Collections.<String>emptyList(), "digest");
    }

    /**
     * The same page as the analysis offers it when it is not sure (LOW_CONFIDENCE): every candidate preferred, every
     * structure wide. The region c-01 (0.05) holds the ten blocks c-02..c-11 (0.80 down to 0.71); the side module
     * c-12 (0.06) holds c-13..c-15 (0.30 down to 0.28); c-16..c-23 (0.27 down to 0.20) and c-01 and c-12 sit under the
     * column c-00 (0.10).
     */
    static SearchPageAnalysisArtifact lowConfidencePage(String snapshotId) {
        List<SearchPageContainerCandidate> candidates = new ArrayList<SearchPageContainerCandidate>();
        List<String> ids = new ArrayList<String>();
        for (int i = 0; i < 24; i++) {
            String parent = i == 0 ? "" : i <= 1 || i == 12 || i >= 16 ? "c-00" : i <= 11 ? "c-01" : "c-12";
            double score = i == 0 ? 0.10 : i == 1 ? 0.05 : i <= 11 ? 0.82 - i * 0.01 : i == 12 ? 0.06
                    : 0.43 - i * 0.01;
            candidates.add(new SearchPageContainerCandidate(id(i), parent, i <= 1 ? "main" : "div", "",
                    Collections.<String>emptyList(), excerptText(i), 900, 600, 1, 6, 1, 0, 5,
                    new RenderedBox(300, 120 + i * 40, 680, 120), 1.0, i == 1, 0.1, 0.2, 0.0, 0.0, "", false,
                    signature(WIDE, i), i >= 2 && i <= 11 ? 9 : 0, "html>body>div", scores(i), round3(score), ""));
            ids.add(id(i));
        }
        return new SearchPageAnalysisArtifact("analysis-" + snapshotId + "-1", snapshotId, 1L, "fp-" + snapshotId,
                "balkonkraftwerk anmelden netzbetreiber", EngineFamily.GENERIC,
                "https://engine.example/search?q=balkonkraftwerk+anmelden+netzbetreiber", "Search results",
                MechanicalConfidenceOutcome.LOW_CONFIDENCE, 0.3, ids, candidates,
                Collections.<String>emptyList(), Collections.<String>emptyList(), "digest");
    }

    /**
     * The order the candidates of {@link #lowConfidencePage} go: the leaves by score (c-23 up to c-13), then c-12
     * once its children are gone, then the blocks c-11 up to c-02; c-00 and c-01 never while a block is shown.
     */
    private static List<String> lowConfidenceLeaveOutOrder() {
        List<String> order = new ArrayList<String>();
        for (int i = 23; i >= 13; i--) {
            order.add(id(i));
        }
        order.add("c-12");
        for (int i = 11; i >= 2; i--) {
            order.add(id(i));
        }
        return order;
    }

    private static List<String> invented(int count) {
        List<String> ids = new ArrayList<String>();
        for (int i = 0; i < count; i++) {
            ids.add("x-" + (901 + i));
        }
        return ids;
    }

    /** Every parent= the prompt's candidate list shows names an allowed id, or no candidate at all. */
    private static void assertParentsAllowed(String userPrompt) {
        String marker = "inventing an id is a hard failure:\n[";
        int start = userPrompt.indexOf(marker) + marker.length();
        Set<String> allowed = new HashSet<String>(Arrays.asList(
                userPrompt.substring(start, userPrompt.indexOf(']', start)).split(", ")));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("- id=(\\S+) parent=(\\S+) ").matcher(userPrompt);
        int rows = 0;
        while (m.find()) {
            rows++;
            assertTrue(m.group(1) + " is allowed", allowed.contains(m.group(1)));
            String parent = m.group(2);
            assertTrue(m.group(1) + " names parent=" + parent + ", which is not among the allowed ids " + allowed,
                    "-".equals(parent) || allowed.contains(parent));
        }
        assertEquals("one row for each allowed id", allowed.size(), rows);
    }

    private static String id(int index) {
        return index < 10 ? "c-0" + index : "c-" + index;
    }

    private static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }

    /** A depth-3 tag skeleton of about {@code length} characters. */
    private static String signature(int length, int seed) {
        StringBuilder sb = new StringBuilder("div(");
        int n = 0;
        while (sb.length() < length - 1) {
            sb.append(n++ % 3 == seed % 3 ? "div(h3(a),div(cite,span),span(em))," : "div(a(img),div(span)),");
        }
        sb.setLength(length - 1);
        return sb.append(')').toString();
    }

    private static String excerptText(int index) {
        String base = "Result " + index + ": Balkonkraftwerk beim Netzbetreiber anmelden - Schritt fuer Schritt "
                + "mit Formular, Fristen und Marktstammdatenregister erklaert; was seit dem Solarpaket gilt und "
                + "welche Unterlagen noetig sind. Mehr zum Thema Wechselrichter und Zaehler. ";
        return base.substring(0, 200);
    }

    private static String excerpt(SearchPageAnalysisArtifact page, int index) {
        return page.containerCandidates.get(index).textExcerpt;
    }

    private static List<SearchPageSignalScore> scores(int index) {
        return Arrays.asList(new SearchPageSignalScore("REPEATED_BLOCKS", index >= 2 && index <= 11 ? 0.8 : 0.1),
                new SearchPageSignalScore("EXTERNAL_LINKS", 0.6), new SearchPageSignalScore("NON_LINK_TEXT", 0.4),
                new SearchPageSignalScore("TITLE_LINKS", 0.5), new SearchPageSignalScore("VISUAL_CENTER", 0.3));
    }

    /** A cut text as the fit sends it: its first {@code limit - 1} characters and the mark (0 = whole). */
    private static String cutText(String text, int limit) {
        return limit > 0 && text.length() > limit ? text.substring(0, limit - 1) + "\u2026" : text;
    }

    /** The view the fit renders: signatures and excerpts cut (0 = whole), the given candidates left out. */
    private static SearchPageAnalysisArtifact view(SearchPageAnalysisArtifact page, int signatureChars,
                                                   int excerptChars, Set<String> leftOut) {
        List<SearchPageContainerCandidate> shown = new ArrayList<SearchPageContainerCandidate>();
        for (SearchPageContainerCandidate c : page.containerCandidates) {
            if (leftOut.contains(c.containerId)) {
                continue;
            }
            String signature = cutText(c.structureSignature, signatureChars);
            String excerpt = cutText(c.textExcerpt, excerptChars);
            shown.add(new SearchPageContainerCandidate(c.containerId, c.parentContainerId, c.tagName, c.role,
                    c.semanticFlags, excerpt, c.totalTextLength, c.nonLinkTextLength, c.headingCount, c.linkCount,
                    c.sameHostLinkCount, c.sameRegistrableDomainLinkCount, c.externalDomainLinkCount,
                    c.boundingBox, c.viewportIntersectionRatio, c.containsViewportCenter,
                    c.horizontalCenterDistance, c.verticalCenterDistance, c.backgroundDistanceToParent,
                    c.backgroundDistanceToPage, c.borderSummary, c.hasBoxShadow, signature, c.similarSiblingCount,
                    c.ancestrySignature, c.signalScores, c.totalScore, c.rejectionReason));
        }
        return new SearchPageAnalysisArtifact(page.analysisId, page.snapshotId, page.snapshotGeneration,
                page.documentFingerprint, page.searchQuery, page.engineFamily, page.pageUrl, page.pageTitle,
                page.mechanicalOutcome, page.mechanicalConfidence, page.mechanicallyPreferredContainerIds, shown,
                page.mechanicalRejectionReasons, page.captureWarnings, page.settingsDigest);
    }

    private static String validAnswer(SearchPageAnalysisArtifact page) {
        return "{\"analysisId\":\"" + page.analysisId + "\",\"snapshotId\":\"" + page.snapshotId + "\","
                + "\"organicResultContainerIds\":[\"c-01\"],"
                + "\"resultBlockContainerIds\":[],"
                + "\"excludedContainerIds\":[],"
                + "\"confidence\":0.9,\"explanation\":\"repeated result blocks\"}";
    }

    /**
     * An answer that names the region and {@code unknown} ids nobody offered, padded by a long explanation to about
     * {@code length} characters (0 = no padding).
     */
    private static String answerNaming(SearchPageAnalysisArtifact page, String region, List<String> unknown,
                                       int length) {
        StringBuilder excluded = new StringBuilder();
        for (String id : unknown) {
            excluded.append(excluded.length() == 0 ? "" : ",").append('"').append(id).append('"');
        }
        String head = "{\"analysisId\":\"" + page.analysisId + "\",\"snapshotId\":\"" + page.snapshotId + "\","
                + "\"organicResultContainerIds\":[\"" + region + "\"],"
                + "\"resultBlockContainerIds\":[],"
                + "\"excludedContainerIds\":[" + excluded + "],"
                + "\"confidence\":0.7,\"explanation\":\"";
        StringBuilder explanation = new StringBuilder();
        while (head.length() + explanation.length() + 2 < length) {
            explanation.append("The region holds the repeated result blocks; the side modules are navigation. ");
        }
        if (length > 0) {
            explanation.setLength(Math.max(0, length - head.length() - 2));
        }
        return head + explanation + "\"}";
    }

    /** The candidate ids in the prompt's candidate list. */
    private static List<String> shown(SearchPageAnalysisArtifact page, String userPrompt) {
        List<String> shown = new ArrayList<String>();
        for (SearchPageContainerCandidate c : page.containerCandidates) {
            if (userPrompt.contains("- id=" + c.containerId + " ")) {
                shown.add(c.containerId);
            }
        }
        return shown;
    }

    private static List<String> leftOut(SearchPageAnalysisArtifact page, String userPrompt) {
        List<String> out = new ArrayList<String>();
        List<String> shown = shown(page, userPrompt);
        for (SearchPageContainerCandidate c : page.containerCandidates) {
            if (!shown.contains(c.containerId)) {
                out.add(c.containerId);
            }
        }
        return out;
    }

    /** The {@code count} lowest-scored candidates other than c-00 and c-01, the lowest first. */
    private static List<String> lowestScoredDroppable(int count) {
        // c-23 (0.20) up to c-12 (0.42), then the blocks c-11 (0.71) up to c-02 (0.80)
        List<String> order = new ArrayList<String>();
        for (int i = 23; i >= 2; i--) {
            order.add(id(i));
        }
        return order.subList(0, count);
    }

    private static List<String> sortedByScore(final SearchPageAnalysisArtifact page, List<String> ids) {
        List<String> sorted = new ArrayList<String>(ids);
        Collections.sort(sorted, new java.util.Comparator<String>() {
            public int compare(String a, String b) {
                return Double.compare(score(page, a), score(page, b));
            }
        });
        return sorted;
    }

    private static double score(SearchPageAnalysisArtifact page, String id) {
        for (SearchPageContainerCandidate c : page.containerCandidates) {
            if (c.containerId.equals(id)) {
                return c.totalScore;
            }
        }
        throw new IllegalArgumentException(id);
    }

    private static String join(List<String> ids) {
        StringBuilder sb = new StringBuilder();
        for (String id : ids) {
            sb.append(sb.length() == 0 ? "" : ", ").append(id);
        }
        return sb.toString();
    }

    private static boolean contains(List<String> lines, String needle) {
        for (String line : lines) {
            if (line.contains(needle)) {
                return true;
            }
        }
        return false;
    }

    private static int chars(String system, String user) {
        return system.length() + user.length();
    }

    private static boolean fits(String system, String user, int budget, int context) {
        int tokens = (chars(system, user) + 2) / 3;
        return tokens + budget + MARGIN <= context;
    }

    /** What was actually sent fits: prompt characters / 3 (rounded up) + answer budget + 1,024 <= context. */
    private static void assertFits(StructuredInferenceRequest sent, int context) {
        int tokens = (chars(sent.systemPrompt, sent.userPrompt) + 2) / 3;
        assertTrue("prompt about " + tokens + " tokens + answer " + sent.maximumOutputTokens + " + margin " + MARGIN
                        + " must not exceed " + context,
                tokens + sent.maximumOutputTokens + MARGIN <= context);
    }
}
