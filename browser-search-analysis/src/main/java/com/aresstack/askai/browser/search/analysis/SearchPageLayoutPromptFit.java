package com.aresstack.askai.browser.search.analysis;

import com.aresstack.askai.browser.search.AiLayoutResolverSettings;
import com.aresstack.askai.browser.search.AiRetryPolicy;
import com.aresstack.askai.browser.search.layout.SearchPageAnalysisArtifact;
import com.aresstack.askai.browser.search.layout.SearchPageContainerCandidate;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The fit check of one layout-repair request (A16). Before a request is sent, the system and the user prompt are
 * measured (three characters to a token, rounded up) and, with the answer budget and a margin of
 * {@value #CONTEXT_MARGIN_TOKENS} tokens, compared with the context of the model that serves the port. A request
 * that fits, or whose context is not known (0), goes out unchanged. Otherwise the prompt is rendered again through
 * the {@link SearchPageLayoutPromptFactory} from a shorter view of the artifact, in this order, and measured again
 * after each step:
 * <ol>
 * <li>every structure signature cut to {@value #SIGNATURE_CHARS} characters;</li>
 * <li>every text excerpt cut to {@value #EXCERPT_CHARS} characters;</li>
 * <li>in a repair attempt, the carried previous answer cut to {@value #PREVIOUS_ANSWER_CHARS} characters; the
 * violations stay whole;</li>
 * <li>candidates left out, the lowest scored first and one at a time, down to {@value #FLOOR_CANDIDATES}
 * candidates; never the container the analysis prefers nor its parent. A candidate left out is also gone from the
 * ids the constraints allow, so the prompt stays consistent.</li>
 * </ol>
 * When even the last step does not fit, the request is not sent and the detail names the sizes. Only the prompt is
 * shortened: the answer is still validated against the whole artifact.
 *
 * <p>Measured sizes: a typical first attempt is about 5,000 tokens, a page with a few wide DOM structures about
 * 8,200 (its repair about 9,400), a page where every candidate has a wide structure signature 24,000 to 26,700.</p>
 */
final class SearchPageLayoutPromptFit {

    /** Characters per token of the estimate: the research runtime's prompt meter counts the same. */
    static final int CHARS_PER_TOKEN = 3;

    /** Tokens kept free for the chat template and the error of the estimate: the research runtime's margin. */
    static final int CONTEXT_MARGIN_TOKENS = 1024;

    /** A structure signature keeps this many characters: its outer levels. */
    static final int SIGNATURE_CHARS = 200;

    /** A text excerpt keeps this many characters: about a title. */
    static final int EXCERPT_CHARS = 80;

    /** The previous answer a repair attempt carries keeps this many characters. */
    static final int PREVIOUS_ANSWER_CHARS = 1500;

    /** Candidates are left out down to this many. */
    static final int FLOOR_CANDIDATES = 8;

    /** A request as it goes out, or why it does not. */
    static final class Fitted {
        /** The user prompt to send; null when the request does not fit even at its shortest. */
        final String userPrompt;
        /** The log line of the cut; empty when the request goes out whole or is not sent. */
        final String note;
        /** Why the request is not sent; empty when it is sent. */
        final String detail;

        private Fitted(String userPrompt, String note, String detail) {
            this.userPrompt = userPrompt;
            this.note = note;
            this.detail = detail;
        }

        boolean isSendable() {
            return userPrompt != null;
        }

        boolean isCut() {
            return !note.isEmpty();
        }
    }

    private SearchPageLayoutPromptFit() {
    }

    /**
     * @param attemptNumber      1 for the first attempt; a later attempt is a repair and carries
     *                           {@code previousResponse} and {@code previousViolations} as the policy says
     * @param contextTokens      the context of the model that serves the port; 0 or less: no check
     */
    static Fitted fit(SearchPageLayoutPromptFactory factory, SearchPageAnalysisArtifact artifact,
                      AiLayoutResolverSettings ai, int attemptNumber, String previousResponse,
                      List<String> previousViolations, int contextTokens) {
        Shape shape = new Shape(factory, artifact, ai, attemptNumber > 1, previousResponse, previousViolations);
        String user = shape.userPrompt();
        if (contextTokens <= 0 || shape.fits(user, contextTokens)) {
            return new Fitted(user, "", "");
        }
        int wholeChars = shape.chars(user);
        List<String> parts = new ArrayList<String>();

        // 1. the structure signatures
        int signatures = shape.longerSignatures(SIGNATURE_CHARS);
        if (signatures > 0) {
            shape.signatureChars = SIGNATURE_CHARS;
            user = shape.userPrompt();
            parts.add("structure signatures of " + signatures + " " + candidates(signatures) + " cut to "
                    + SIGNATURE_CHARS + " characters");
        }
        // 2. the text excerpts
        if (!shape.fits(user, contextTokens)) {
            int excerpts = shape.longerExcerpts(EXCERPT_CHARS);
            if (excerpts > 0) {
                shape.excerptChars = EXCERPT_CHARS;
                user = shape.userPrompt();
                parts.add("text excerpts of " + excerpts + " " + candidates(excerpts) + " cut to " + EXCERPT_CHARS
                        + " characters");
            }
        }
        // 3. the previous answer of a repair attempt; its violations stay whole
        if (!shape.fits(user, contextTokens) && shape.carriesPrevious()
                && shape.previous.length() > PREVIOUS_ANSWER_CHARS) {
            shape.previousChars = PREVIOUS_ANSWER_CHARS;
            user = shape.userPrompt();
            parts.add("previous answer cut from " + shape.previous.length() + " to " + PREVIOUS_ANSWER_CHARS
                    + " characters");
        }
        // 4. the lowest-scored candidates, one at a time, down to the floor
        if (!shape.fits(user, contextTokens)) {
            List<String> leftOut = new ArrayList<String>();
            for (Integer index : shape.droppable()) {
                if (shape.shown() <= FLOOR_CANDIDATES || shape.fits(user, contextTokens)) {
                    break;
                }
                shape.dropped.add(index);
                user = shape.userPrompt();
                leftOut.add(artifact.containerCandidates.get(index).containerId);
            }
            if (!leftOut.isEmpty()) {
                parts.add(leftOut.size() + " lowest-scored " + candidates(leftOut.size()) + " left out ("
                        + join(leftOut) + "), " + shape.shown() + " shown");
            }
        }

        String what = "layout repair prompt of attempt " + attemptNumber;
        String cut = parts.isEmpty() ? "nothing left to cut" : join(parts);
        String estimate = "prompt about " + shape.tokens(user) + " tokens + answer " + shape.budget + " + margin "
                + CONTEXT_MARGIN_TOKENS;
        if (!shape.fits(user, contextTokens)) {
            String shown = shape.dropped.isEmpty()
                    ? "; " + shape.shown() + " " + candidates(shape.shown()) + " shown" : "";
            return new Fitted(null, "", "context too large: " + what + " is still " + shape.chars(user)
                    + " characters (from " + wholeChars + ") at its shortest (" + cut + shown + ", floor "
                    + FLOOR_CANDIDATES + " candidates): " + estimate + " exceed the context of " + contextTokens
                    + " tokens; not sent");
        }
        return new Fitted(user, what + " shortened from " + wholeChars + " to " + shape.chars(user)
                + " characters to fit the context of " + contextTokens + " tokens: " + cut + " (" + estimate + ")",
                "");
    }

    private static String candidates(int count) {
        return count == 1 ? "candidate" : "candidates";
    }

    private static String join(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (String value : values) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(value);
        }
        return sb.toString();
    }

    /** One request and how far it is cut: renders the prompt the model would read. */
    private static final class Shape {
        final SearchPageLayoutPromptFactory factory;
        final SearchPageAnalysisArtifact artifact;
        final AiLayoutResolverSettings ai;
        final boolean repair;
        /** The previous answer as the resolver carries it (may be null). */
        final String previousResponse;
        /** The same, never null, for measuring. */
        final String previous;
        final List<String> violations;
        final String systemPrompt;
        final int budget;
        /** 0 = whole. */
        int signatureChars;
        /** 0 = whole. */
        int excerptChars;
        /** 0 = whole. */
        int previousChars;
        /** Indexes of the candidates left out. */
        final Set<Integer> dropped = new HashSet<Integer>();

        Shape(SearchPageLayoutPromptFactory factory, SearchPageAnalysisArtifact artifact,
              AiLayoutResolverSettings ai, boolean repair, String previousResponse, List<String> violations) {
            this.factory = factory;
            this.artifact = artifact;
            this.ai = ai;
            this.repair = repair;
            this.previousResponse = previousResponse;
            this.previous = previousResponse == null ? "" : previousResponse;
            this.violations = violations;
            String system = factory.systemPrompt(ai);
            this.systemPrompt = system == null ? "" : system;
            this.budget = Math.max(0, ai.maximumOutputTokens);
        }

        /** The user prompt exactly as the resolver builds it, from the shorter view when there is a cut. */
        String userPrompt() {
            SearchPageAnalysisArtifact view = view();
            String userPrompt = factory.userPrompt(view, ai);
            if (repair) {
                AiRetryPolicy policy = ai.retryPolicy;
                userPrompt += factory.repairSuffix(view,
                        previousChars > 0 ? previous.substring(0, previousChars) : previousResponse,
                        violations, policy.includePreviousResponse, policy.includeValidationErrors);
            }
            return userPrompt;
        }

        int chars(String userPrompt) {
            return systemPrompt.length() + userPrompt.length();
        }

        int tokens(String userPrompt) {
            return (chars(userPrompt) + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN;
        }

        boolean fits(String userPrompt, int contextTokens) {
            return (long) tokens(userPrompt) + budget + CONTEXT_MARGIN_TOKENS <= contextTokens;
        }

        boolean carriesPrevious() {
            return repair && ai.retryPolicy.includePreviousResponse && !previous.isEmpty();
        }

        int shown() {
            return artifact.containerCandidates.size() - dropped.size();
        }

        int longerSignatures(int limit) {
            int count = 0;
            for (SearchPageContainerCandidate c : artifact.containerCandidates) {
                count += c.structureSignature.length() > limit ? 1 : 0;
            }
            return count;
        }

        int longerExcerpts(int limit) {
            int count = 0;
            for (SearchPageContainerCandidate c : artifact.containerCandidates) {
                count += c.textExcerpt.length() > limit ? 1 : 0;
            }
            return count;
        }

        /**
         * The candidates that may be left out, in the order they go: the lowest total score first, among equal
         * scores the later one in the list first. The preferred container and its parent never go.
         */
        List<Integer> droppable() {
            final List<SearchPageContainerCandidate> all = artifact.containerCandidates;
            Set<String> keep = preferredAndParents(artifact);
            List<Integer> order = new ArrayList<Integer>();
            for (int i = 0; i < all.size(); i++) {
                if (!keep.contains(all.get(i).containerId)) {
                    order.add(i);
                }
            }
            Collections.sort(order, new Comparator<Integer>() {
                public int compare(Integer a, Integer b) {
                    int byScore = Double.compare(all.get(a).totalScore, all.get(b).totalScore);
                    return byScore != 0 ? byScore : b.compareTo(a);
                }
            });
            return order;
        }

        /** The artifact the prompt shows: the same object while nothing is cut. */
        private SearchPageAnalysisArtifact view() {
            if (signatureChars == 0 && excerptChars == 0 && dropped.isEmpty()) {
                return artifact;
            }
            List<SearchPageContainerCandidate> shown = new ArrayList<SearchPageContainerCandidate>();
            for (int i = 0; i < artifact.containerCandidates.size(); i++) {
                if (!dropped.contains(i)) {
                    shown.add(shortened(artifact.containerCandidates.get(i)));
                }
            }
            return new SearchPageAnalysisArtifact(artifact.analysisId, artifact.snapshotId,
                    artifact.snapshotGeneration, artifact.documentFingerprint, artifact.searchQuery,
                    artifact.engineFamily, artifact.pageUrl, artifact.pageTitle, artifact.mechanicalOutcome,
                    artifact.mechanicalConfidence, artifact.mechanicallyPreferredContainerIds, shown,
                    artifact.mechanicalRejectionReasons, artifact.captureWarnings, artifact.settingsDigest);
        }

        private SearchPageContainerCandidate shortened(SearchPageContainerCandidate c) {
            String signature = cut(c.structureSignature, signatureChars);
            String excerpt = cut(c.textExcerpt, excerptChars);
            if (signature.equals(c.structureSignature) && excerpt.equals(c.textExcerpt)) {
                return c;
            }
            return new SearchPageContainerCandidate(c.containerId, c.parentContainerId, c.tagName, c.role,
                    c.semanticFlags, excerpt, c.totalTextLength, c.nonLinkTextLength, c.headingCount,
                    c.linkCount, c.sameHostLinkCount, c.sameRegistrableDomainLinkCount,
                    c.externalDomainLinkCount, c.boundingBox, c.viewportIntersectionRatio,
                    c.containsViewportCenter, c.horizontalCenterDistance, c.verticalCenterDistance,
                    c.backgroundDistanceToParent, c.backgroundDistanceToPage, c.borderSummary, c.hasBoxShadow,
                    signature, c.similarSiblingCount, c.ancestrySignature, c.signalScores, c.totalScore,
                    c.rejectionReason);
        }

        private static String cut(String text, int limit) {
            return limit > 0 && text.length() > limit ? text.substring(0, limit) : text;
        }
    }

    /**
     * The container the analysis prefers and its parent. A preferred list that names every candidate (the
     * analysis found no organic container and offers them all) prefers none.
     */
    static Set<String> preferredAndParents(SearchPageAnalysisArtifact artifact) {
        Set<String> candidateIds = new HashSet<String>();
        Map<String, String> parentById = new HashMap<String, String>();
        for (SearchPageContainerCandidate c : artifact.containerCandidates) {
            candidateIds.add(c.containerId);
            parentById.put(c.containerId, c.parentContainerId);
        }
        Set<String> keep = new HashSet<String>();
        if (artifact.mechanicallyPreferredContainerIds.containsAll(candidateIds)) {
            return keep;
        }
        for (String id : artifact.mechanicallyPreferredContainerIds) {
            keep.add(id);
            String parent = parentById.get(id);
            if (parent != null && !parent.isEmpty()) {
                keep.add(parent);
            }
        }
        return keep;
    }
}
