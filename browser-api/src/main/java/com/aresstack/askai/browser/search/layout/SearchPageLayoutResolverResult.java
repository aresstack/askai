package com.aresstack.askai.browser.search.layout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * The typed result of the AI layout resolver: the {@link SearchPageLayoutResolverOutcome}, the
 * snapshot it is bound to, the accepted raw decision and the VALIDATED decision the extractor
 * consumes (both only on {@link SearchPageLayoutResolverOutcome#RESOLVED}), the full ordered attempt
 * history (including every failed attempt), a short diagnostic and the context notes: one line for
 * each request that had to be shortened to fit the model's context, or was not sent because even
 * the shortest form did not fit (empty when every request went out whole).
 */
public final class SearchPageLayoutResolverResult {

    public final SearchPageLayoutResolverOutcome outcome;
    public final String snapshotId;
    public final SearchPageLayoutResolutionDecision acceptedDecision;
    public final ValidatedSearchPageLayoutDecision validatedDecision;
    public final List<SearchPageAnalysisAttempt> attempts;
    public final String diagnostic;
    public final List<String> contextNotes;

    public SearchPageLayoutResolverResult(SearchPageLayoutResolverOutcome outcome, String snapshotId,
                                          SearchPageLayoutResolutionDecision acceptedDecision,
                                          ValidatedSearchPageLayoutDecision validatedDecision,
                                          List<SearchPageAnalysisAttempt> attempts, String diagnostic) {
        this(outcome, snapshotId, acceptedDecision, validatedDecision, attempts, diagnostic,
                Collections.<String>emptyList());
    }

    public SearchPageLayoutResolverResult(SearchPageLayoutResolverOutcome outcome, String snapshotId,
                                          SearchPageLayoutResolutionDecision acceptedDecision,
                                          ValidatedSearchPageLayoutDecision validatedDecision,
                                          List<SearchPageAnalysisAttempt> attempts, String diagnostic,
                                          List<String> contextNotes) {
        this.outcome = outcome == null ? SearchPageLayoutResolverOutcome.AI_UNAVAILABLE : outcome;
        this.snapshotId = snapshotId == null ? "" : snapshotId;
        this.acceptedDecision = acceptedDecision;
        this.validatedDecision = validatedDecision;
        this.attempts = attempts == null
                ? Collections.<SearchPageAnalysisAttempt>emptyList()
                : Collections.unmodifiableList(attempts);
        this.diagnostic = diagnostic == null ? "" : diagnostic;
        this.contextNotes = contextNotes == null || contextNotes.isEmpty()
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(contextNotes));
    }

    public boolean isResolved() {
        return outcome == SearchPageLayoutResolverOutcome.RESOLVED && validatedDecision != null;
    }
}
