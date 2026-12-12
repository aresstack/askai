package com.aresstack.askai.research.runtime.inference;

import com.aresstack.askai.agent.model.port.ChatRequest;
import com.aresstack.askai.agent.model.port.ModelMessage;
import com.aresstack.askai.agent.model.port.ModelPort;
import com.aresstack.askai.agent.model.port.resource.ModelHandle;
import com.aresstack.askai.agent.model.port.resource.SlotBinding;
import com.aresstack.askai.browser.render.RenderedBox;
import com.aresstack.askai.browser.search.LegacyBrowserSearchDefaults;
import com.aresstack.askai.browser.search.LegacyBrowserSearchSettings;
import com.aresstack.askai.browser.search.analysis.AiSearchPageLayoutResolver;
import com.aresstack.askai.browser.search.inference.CancellationSignal;
import com.aresstack.askai.browser.search.layout.EngineFamily;
import com.aresstack.askai.browser.search.layout.MechanicalConfidenceOutcome;
import com.aresstack.askai.browser.search.layout.SearchPageAnalysisArtifact;
import com.aresstack.askai.browser.search.layout.SearchPageContainerCandidate;
import com.aresstack.askai.browser.search.layout.SearchPageLayoutResolutionRequest;
import com.aresstack.askai.browser.search.layout.SearchPageLayoutResolverOutcome;
import com.aresstack.askai.browser.search.layout.SearchPageLayoutResolverResult;
import com.aresstack.askai.browser.search.layout.SearchPageSignalScore;
import com.aresstack.askai.research.runtime.role.ResearchRoles;
import com.aresstack.askai.research.runtime.team.FakeModelPort;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * A16 end to end over the model port: the SERP layout repair learns the context of the model bound to its slot
 * through {@link PortStructuredInferenceClient#contextTokens()}, so the request that reaches the port fits it
 * (prompt characters / 3, rounded up, + answer budget + 1,024 margin), at 16,384 and at 8,192 tokens, and always
 * goes out with truncation off. A page that fits goes out exactly as without a known context.
 */
public class LayoutRepairContextFitTest {

    private static final int MARGIN = 1_024;

    private final LegacyBrowserSearchSettings defaults = LegacyBrowserSearchDefaults.create();

    @Test
    public void aPageThatFitsReachesThePortUnchanged() {
        SearchPageAnalysisArtifact page = page(120);
        String whole = userPromptSent(page, 0);
        for (int context : new int[]{16_384, 8_192}) {
            assertEquals("unchanged at " + context, whole, userPromptSent(page, context));
        }
    }

    @Test
    public void anAllWidePageReachesThePortFittedToTheBoundContext() {
        SearchPageAnalysisArtifact page = page(2_400);
        String whole = userPromptSent(page, 0);
        for (int context : new int[]{16_384, 8_192}) {
            FakeModelPort fake = new FakeModelPort();
            fake.enqueueRaw(validAnswer(page));
            SearchPageLayoutResolverResult result = resolve(page, fake, context);

            assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, result.outcome);
            ChatRequest sent = fake.requests().get(0);
            assertEquals(Boolean.FALSE, sent.getTruncate());
            int chars = 0;
            for (ModelMessage message : sent.getMessages()) {
                chars += message.getContent().length();
            }
            int tokens = (chars + 2) / 3;
            assertTrue("prompt about " + tokens + " tokens + answer " + sent.getMaxOutputTokens() + " + margin "
                    + MARGIN + " fit " + context, tokens + sent.getMaxOutputTokens() + MARGIN <= context);
            assertTrue("shortened at " + context, userPrompt(sent).length() < whole.length());
            assertEquals(1, result.contextNotes.size());
            assertTrue(result.contextNotes.get(0), result.contextNotes.get(0).contains(
                    "characters to fit the context of " + context + " tokens: structure signatures of 24 candidates"));
        }
    }

    private String userPromptSent(SearchPageAnalysisArtifact page, int context) {
        FakeModelPort fake = new FakeModelPort();
        fake.enqueueRaw(validAnswer(page));
        assertEquals(SearchPageLayoutResolverOutcome.RESOLVED, resolve(page, fake, context).outcome);
        return userPrompt(fake.requests().get(0));
    }

    /** One resolution over the real transport; {@code context} 0 = the slot has no binding. */
    private SearchPageLayoutResolverResult resolve(SearchPageAnalysisArtifact page, FakeModelPort fake,
                                                   int context) {
        ModelPort port = context == 0 ? fake : PortStructuredInferenceClientTest.bound(fake,
                new SlotBinding(ResearchModelSlots.LAYOUT_REPAIR, "local", ModelHandle.of("repair-model"), context,
                        "local model"));
        return new AiSearchPageLayoutResolver(
                PortStructuredInferenceClient.forRole(port, ResearchRoles.SERP_LAYOUT_REPAIR, null),
                defaults.extraction).resolve(new SearchPageLayoutResolutionRequest(page,
                defaults.aiLayoutResolver, defaults.diagnostics, CancellationSignal.NONE));
    }

    private static String userPrompt(ChatRequest request) {
        List<ModelMessage> messages = request.getMessages();
        return messages.get(messages.size() - 1).getContent();
    }

    /**
     * 24 candidates (the region c-01 under the column c-00), each with a structure signature of {@code signature}
     * chars, as the analysis offers a page it is not sure about: every candidate preferred.
     */
    private static SearchPageAnalysisArtifact page(int signature) {
        List<SearchPageContainerCandidate> candidates = new ArrayList<SearchPageContainerCandidate>();
        List<String> ids = new ArrayList<String>();
        for (int i = 0; i < 24; i++) {
            String id = i < 10 ? "c-0" + i : "c-" + i;
            ids.add(id);
            String parent = i == 0 ? "" : i == 1 ? "c-00" : i <= 11 ? "c-01" : "c-00";
            StringBuilder skeleton = new StringBuilder("div(");
            while (skeleton.length() < signature - 1) {
                skeleton.append("div(h3(a),div(cite,span),span(em)),");
            }
            skeleton.setLength(signature - 1);
            String excerpt = ("Result " + i + ": Balkonkraftwerk anmelden - Formular, Fristen und Unterlagen beim "
                    + "Netzbetreiber, Schritt fuer Schritt erklaert, mit Hinweisen zum Marktstammdatenregister und "
                    + "zum Zaehlerwechsel nach dem Solarpaket.                                    ").substring(0, 200);
            candidates.add(new SearchPageContainerCandidate(id, parent, "div", "",
                    Collections.<String>emptyList(), excerpt, 900, 600, 1, 6, 1, 0, 5,
                    new RenderedBox(300, 120 + i * 40, 680, 120), 1.0, false, 0.1, 0.2, 0.0, 0.0, "", false,
                    skeleton.append(')').toString(), 3, "html>body>div",
                    Arrays.asList(new SearchPageSignalScore("REPEATED_BLOCKS", 0.8),
                            new SearchPageSignalScore("EXTERNAL_LINKS", 0.6)), 0.9 - i * 0.01, ""));
        }
        return new SearchPageAnalysisArtifact("analysis-fit-1", "fit", 1L, "fp", "balkonkraftwerk anmelden",
                EngineFamily.GENERIC, "https://engine.example/search?q=balkonkraftwerk+anmelden", "Results",
                MechanicalConfidenceOutcome.LOW_CONFIDENCE, 0.3, ids, candidates,
                Collections.<String>emptyList(), Collections.<String>emptyList(), "digest");
    }

    private static String validAnswer(SearchPageAnalysisArtifact page) {
        return "{\"analysisId\":\"" + page.analysisId + "\",\"snapshotId\":\"" + page.snapshotId + "\","
                + "\"organicResultContainerIds\":[\"c-01\"],\"resultBlockContainerIds\":[],"
                + "\"excludedContainerIds\":[],\"confidence\":0.9,\"explanation\":\"repeated blocks\"}";
    }
}
