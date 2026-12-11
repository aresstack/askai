package com.aresstack.askai.research.runtime.rerank;

import com.aresstack.askai.browser.search.SearchResultCandidate;
import com.aresstack.askai.browser.search.SearchResultSiteLink;
import com.aresstack.askai.browser.search.inference.CancellationSignal;
import com.aresstack.askai.research.domain.search.RelevanceAssessment;
import com.aresstack.askai.research.runtime.sourcerating.AddressKind;
import com.aresstack.askai.research.runtime.sourcerating.KnownDomains;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

/** Package C: a typed or Concept-phase search reads its selection in the order of the source kind. */
public class KindOrderedRerankerTest {

    private static final CancellationSignal NEVER = new CancellationSignal() {
        public boolean isCancelled() {
            return false;
        }
    };

    private static final SourceKindOrder ORDER = new SourceKindOrder(new AddressKind(KnownDomains.none()), 1);

    private static List<SearchResultCandidate> hits(String... urls) {
        List<SearchResultCandidate> out = new ArrayList<SearchResultCandidate>();
        for (int i = 0; i < urls.length; i++) {
            out.add(new SearchResultCandidate("c-" + i, "s1", urls[i], urls[i], "Title " + i, "snippet", "", i + 1,
                    "r1", "b1", 1.0, 1.0, Collections.<SearchResultSiteLink>emptyList()));
        }
        return out;
    }

    private static List<String> urls(List<RerankedSearchResultCandidate> hits) {
        List<String> out = new ArrayList<String>();
        for (RerankedSearchResultCandidate hit : hits) {
            out.add(hit.candidate.resolvedTargetUrl);
        }
        return out;
    }

    /** A ranking that fails, and counts how it is asked to assess. */
    private static final class Failing implements CandidateReranker {
        int assessed;

        public SearchResultRerankingResult rerank(String query, List<SearchResultCandidate> candidates,
                                                  CancellationSignal cancellation) {
            return SearchResultRerankingResult.failure(SearchResultRerankingOutcome.TIMEOUT, "m", null, "slow");
        }

        public RelevanceAssessment assess(String query, LinkedHashMap<String, String> documentsById,
                                          CancellationSignal cancellation) {
            assessed++;
            return RelevanceAssessment.unavailable("down");
        }
    }

    @Test
    public void withoutAnOrderTheRankingItselfIsUsed() {
        CandidateReranker bm25 = new Bm25CandidateReranker();
        assertSame(bm25, KindOrderedReranker.of(bm25, SourceKindOrder.NONE));
        assertSame(bm25, KindOrderedReranker.of(bm25, null));
    }

    @Test
    public void theSelectionIsReadInTheOrderOfTheKind() {
        CandidateReranker ranked = KindOrderedReranker.of(new EngineOrderReranker(), ORDER);
        SearchResultRerankingResult result = ranked.rerank("q", hits("https://www.a.de/1",
                "https://www.b.de/products/2", "https://www.c.de/3", "https://www.bundesnetzagentur.de/4"), NEVER);
        assertEquals(Arrays.asList("https://www.a.de/1", "https://www.bundesnetzagentur.de/4", "https://www.c.de/3",
                "https://www.b.de/products/2"), urls(result.selected));
        assertEquals(4, result.reranked.size());
    }

    @Test
    public void aFailureAndTheAssessmentPassThrough() {
        Failing failing = new Failing();
        CandidateReranker ranked = KindOrderedReranker.of(failing, ORDER);
        SearchResultRerankingResult result = ranked.rerank("q", hits("https://www.a.de/1", "https://www.b.de/2"),
                NEVER);
        assertEquals(SearchResultRerankingOutcome.TIMEOUT, result.outcome);
        ranked.assess("q", new LinkedHashMap<String, String>(), NEVER);
        assertEquals(1, failing.assessed);
    }

    @Test(expected = IllegalArgumentException.class)
    public void aRankingIsRequired() {
        new KindOrderedReranker(null, ORDER);
    }
}
