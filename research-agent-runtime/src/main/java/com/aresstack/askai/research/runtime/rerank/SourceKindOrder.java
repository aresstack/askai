package com.aresstack.askai.research.runtime.rerank;

import com.aresstack.askai.browser.search.SearchResultCandidate;
import com.aresstack.askai.research.runtime.sourcerating.AddressKind;
import com.aresstack.askai.research.runtime.sourcerating.SourceSample;
import com.aresstack.askai.research.runtime.sourcerating.SourceTier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The order in which a search reads its hits, by relevance and by the kind of source. A search reads hits from the
 * top of its ranking until it has accepted its target of sources; every hit below stays parked and never reaches the
 * book. Ranked by relevance alone, the top was taken by the pages that repeat the query words in title and address:
 * shops and the portals around them. The register of the authority and the consumer advice centre stood further
 * down and were never read.
 *
 * <p>So, as the book run does with the passages of a question: the first half of what the search reads stays in the
 * order of relevance ({@link #keptOf}), whatever the source; behind it the remaining hits are put in order by the
 * tier their address suggests ({@link AddressKind}): public bodies, law and science first, the neutral middle next,
 * shops, company blogs and sites named after the subject last. Within a tier the order of relevance stays. A host
 * whose hits already stood twice ahead of a hit sets that hit back by one tier, so one site does not fill the
 * reading with its pages. Nothing is dropped and nothing is added: the hits and their scores stay, only the order
 * and the ranks change.
 *
 * <p>The subject words of a search are the words of its query (six letters or more) that at least half of the hit
 * titles hold: the word every page of this search is about. A site whose name holds one is built around the
 * subject, as the affiliate portals and shops are; a public body found by its subject is caught by the rules before
 * (its domain, its name as a public body, the list). Immutable.
 */
public final class SourceKindOrder {

    /** No ordering by kind: the order of relevance stays. */
    public static final SourceKindOrder NONE = new SourceKindOrder(null, 0);

    /** How many hits of one host may stand ahead of a hit before that hit is set back by one tier. */
    public static final int HOST_HITS_BEFORE_SETBACK = 2;
    /** Subject words are looked for only in a search with at least this many hits. */
    static final int MIN_HITS_FOR_SUBJECT_WORDS = 4;
    static final int MIN_SUBJECT_WORD_LENGTH = 6;

    private final AddressKind kinds;
    private final int kept;

    /**
     * @param kinds the address rules; {@code null} for none
     * @param kept  the hits at the top that keep the order of relevance ({@link #keptOf})
     */
    public SourceKindOrder(AddressKind kinds, int kept) {
        this.kinds = kinds;
        this.kept = Math.max(0, kept);
    }

    /** The hits that keep the order of relevance when the search reads {@code reads} sources: half, at least one. */
    public static int keptOf(int reads) {
        return Math.max(1, (reads + 1) / 2);
    }

    public boolean isNone() {
        return kinds == null;
    }

    /** The hits at the top that keep the order of relevance. */
    public int kept() {
        return kept;
    }

    /**
     * A ranking result with its selection put in this order; the same result when there is nothing to order (no
     * ordering, not a success, no more hits than are kept).
     */
    public SearchResultRerankingResult applyTo(String query, SearchResultRerankingResult result) {
        if (isNone() || result == null || result.outcome != SearchResultRerankingOutcome.SUCCESS
                || result.selected.size() <= kept) {
            return result;
        }
        Ordered ordered = apply(query, result.selected);
        if (ordered.moved == 0) {
            return result;
        }
        return new SearchResultRerankingResult(result.outcome, result.reranked, ordered.hits, result.modelName,
                result.scoreSemantics, result.diagnostics + " (" + ordered.summary() + ")",
                result.totalDurationNanos, result.loadDurationNanos);
    }

    /** The hits in reading order, with what was done. */
    public Ordered apply(String query, List<RerankedSearchResultCandidate> ranked) {
        List<RerankedSearchResultCandidate> base = ranked == null
                ? Collections.<RerankedSearchResultCandidate>emptyList() : ranked;
        if (isNone() || base.size() <= kept) {
            return new Ordered(base, new int[SourceTier.TIERS], 0, kept, Collections.<String>emptyList());
        }
        List<String> subject = subjectWords(query, base);
        int fixed = Math.min(kept, base.size());
        Map<String, Integer> seen = new HashMap<String, Integer>();
        int[] tierOf = new int[base.size()];
        for (int i = 0; i < base.size(); i++) {
            SearchResultCandidate c = base.get(i).candidate;
            String address = addressOf(c);
            int tier = kinds.of(address, subject).getTier();
            String host = SourceSample.hostOf(address);
            Integer before = seen.get(host);
            int ahead = before == null ? 0 : before.intValue();
            if (!host.isEmpty() && ahead >= HOST_HITS_BEFORE_SETBACK) {
                tier = Math.min(SourceTier.TIERS, tier + 1);
            }
            seen.put(host, ahead + 1);
            tierOf[i] = tier;
        }
        List<Integer> order = new ArrayList<Integer>(base.size());
        for (int i = 0; i < fixed; i++) {
            order.add(i);
        }
        int[] counts = new int[SourceTier.TIERS];
        for (int wanted = 1; wanted <= SourceTier.TIERS; wanted++) {
            for (int i = fixed; i < base.size(); i++) {
                if (tierOf[i] == wanted) {
                    order.add(i);
                    counts[wanted - 1]++;
                }
            }
        }
        List<RerankedSearchResultCandidate> out = new ArrayList<RerankedSearchResultCandidate>(base.size());
        int moved = 0;
        for (int position = 0; position < order.size(); position++) {
            int from = order.get(position);
            if (from != position) {
                moved++;
            }
            RerankedSearchResultCandidate c = base.get(from);
            out.add(new RerankedSearchResultCandidate(c.candidate, c.score, position + 1));
        }
        return new Ordered(out, counts, moved, fixed, subject);
    }

    /**
     * The words of the query (at least {@link #MIN_SUBJECT_WORD_LENGTH} letters) that at least half of the hit
     * titles hold, lower-case; empty for fewer than {@link #MIN_HITS_FOR_SUBJECT_WORDS} hits.
     */
    static List<String> subjectWords(String query, List<RerankedSearchResultCandidate> hits) {
        if (query == null || hits == null || hits.size() < MIN_HITS_FOR_SUBJECT_WORDS) {
            return Collections.emptyList();
        }
        List<String> titles = new ArrayList<String>(hits.size());
        for (RerankedSearchResultCandidate hit : hits) {
            titles.add(hit.candidate.title.toLowerCase(Locale.ROOT));
        }
        List<String> words = new ArrayList<String>();
        for (String token : query.toLowerCase(Locale.ROOT).split("[^\\p{L}]+")) {
            if (token.length() < MIN_SUBJECT_WORD_LENGTH || words.contains(token)) {
                continue;
            }
            int holding = 0;
            for (String title : titles) {
                if (title.contains(token)) {
                    holding++;
                }
            }
            if (holding * 2 >= titles.size()) {
                words.add(token);
            }
        }
        return words;
    }

    /** The address a hit is judged by: its verified target, else the domain the engine displayed. */
    static String addressOf(SearchResultCandidate candidate) {
        if (candidate.hasVerifiedTarget()) {
            return candidate.resolvedTargetUrl;
        }
        String shown = candidate.displayedDomain.trim();
        return shown.isEmpty() ? candidate.resolvedTargetUrl : shown;
    }

    /** The hits in reading order and what the ordering did; immutable. */
    public static final class Ordered {
        private final List<RerankedSearchResultCandidate> hits;
        private final int[] counts;
        private final int moved;
        private final int kept;
        private final List<String> subjectWords;

        Ordered(List<RerankedSearchResultCandidate> hits, int[] counts, int moved, int kept,
                List<String> subjectWords) {
            this.hits = Collections.unmodifiableList(new ArrayList<RerankedSearchResultCandidate>(hits));
            this.counts = counts.clone();
            this.moved = moved;
            this.kept = kept;
            this.subjectWords = Collections.unmodifiableList(new ArrayList<String>(subjectWords));
        }

        public List<RerankedSearchResultCandidate> hits() {
            return hits;
        }

        /** The hits behind the kept ones that went to the tier (1 to {@link SourceTier#TIERS}). */
        public int count(int tier) {
            return tier < 1 || tier > counts.length ? 0 : counts[tier - 1];
        }

        /** How many hits stand at another place than before. */
        public int moved() {
            return moved;
        }

        public List<String> subjectWords() {
            return subjectWords;
        }

        /** One line for the search log. */
        public String summary() {
            return "read order by source kind: first " + kept + " by relevance, then tier 1: " + count(1)
                    + ", tier 2: " + count(2) + ", tier 3: " + count(3) + ", moved " + moved
                    + (subjectWords.isEmpty() ? "" : ", subject words " + subjectWords);
        }
    }
}
