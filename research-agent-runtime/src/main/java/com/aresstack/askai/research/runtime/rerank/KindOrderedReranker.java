package com.aresstack.askai.research.runtime.rerank;

import com.aresstack.askai.browser.search.SearchResultCandidate;
import com.aresstack.askai.browser.search.inference.CancellationSignal;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * A ranking whose selection is read in the order of {@link SourceKindOrder}: the ranking it wraps decides which hits
 * are relevant and how relevant, this one only the order in which the search reads them. Used for the searches that
 * name no ranking of their own (a typed search, a search of the Concept phase); a planned query puts its hits in
 * this order itself before it cuts them to its visit limit ({@link PlannedQueryReranker#withKindOrder}).
 */
public final class KindOrderedReranker implements CandidateReranker {

    private final CandidateReranker ranking;
    private final SourceKindOrder order;

    public KindOrderedReranker(CandidateReranker ranking, SourceKindOrder order) {
        if (ranking == null) {
            throw new IllegalArgumentException("ranking");
        }
        this.ranking = ranking;
        this.order = order == null ? SourceKindOrder.NONE : order;
    }

    /** The ranking itself when there is no order by kind, else the ranking read in that order. */
    public static CandidateReranker of(CandidateReranker ranking, SourceKindOrder order) {
        return order == null || order.isNone() ? ranking : new KindOrderedReranker(ranking, order);
    }

    @Override
    public SearchResultRerankingResult rerank(String query, List<SearchResultCandidate> candidates,
                                              CancellationSignal cancellation) {
        return order.applyTo(query, ranking.rerank(query, candidates, cancellation));
    }

    @Override
    public com.aresstack.askai.research.domain.search.RelevanceAssessment assess(
            String query, LinkedHashMap<String, String> documentsById, CancellationSignal cancellation) {
        return ranking.assess(query, documentsById, cancellation);
    }
}
