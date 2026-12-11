package com.aresstack.askai.research.runtime.rerank;

import com.aresstack.askai.agent.model.reranker.RerankerScoreSemantics;
import com.aresstack.askai.browser.search.SearchResultCandidate;
import com.aresstack.askai.browser.search.SearchResultSiteLink;
import com.aresstack.askai.browser.search.UrlResolutionStatus;
import com.aresstack.askai.research.runtime.sourcerating.AddressKind;
import com.aresstack.askai.research.runtime.sourcerating.KnownDomains;
import com.aresstack.askai.research.runtime.sourcerating.SourceSample;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Package C: the hits a search reads, first by relevance, then by the kind of source their address shows. */
public class SourceKindOrderTest {

    private static final AddressKind RULES = new AddressKind(KnownDomains.none());

    private static RerankedSearchResultCandidate hit(String url, String title, double score, int rank) {
        SearchResultCandidate c = new SearchResultCandidate("c-" + rank, "s1", url, url, title, "snippet",
                SourceSample.hostOf(url), rank, "r1", "b1", 1.0, 1.0, Collections.<SearchResultSiteLink>emptyList());
        return new RerankedSearchResultCandidate(c, score, rank);
    }

    private static List<RerankedSearchResultCandidate> ranked(String... urls) {
        List<RerankedSearchResultCandidate> out = new ArrayList<RerankedSearchResultCandidate>();
        for (int i = 0; i < urls.length; i++) {
            out.add(hit(urls[i], "Title " + i, 10.0 - i, i + 1));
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

    private static SearchResultRerankingResult success(List<RerankedSearchResultCandidate> selected) {
        return new SearchResultRerankingResult(SearchResultRerankingOutcome.SUCCESS, selected, selected,
                Bm25CandidateReranker.MODEL_NAME, RerankerScoreSemantics.RAW_LOGIT, "bm25", 1L, 0L);
    }

    @Test
    public void halfOfTheReadsKeepTheirPlace() {
        assertEquals(4, SourceKindOrder.keptOf(8));
        assertEquals(2, SourceKindOrder.keptOf(3));
        assertEquals(1, SourceKindOrder.keptOf(1));
        assertEquals(1, SourceKindOrder.keptOf(0));
    }

    @Test
    public void theTopKeepsItsPlaceAndTheRestIsReadByTier() {
        List<RerankedSearchResultCandidate> in = ranked(
                "https://www.x-energie.de/products/set",       // 1: tier 3, kept
                "https://www.ratgeber-portal.de/anmeldung",   // 2: tier 2, kept
                "https://www.y-energie.de/shop/set",          // 3: tier 3
                "https://www.zeitung.de/wirtschaft/x",        // 4: tier 2
                "https://www.bundesnetzagentur.de/DE/x.html", // 5: tier 1
                "https://www.z-solar.de/blog/anmelden");      // 6: tier 3
        SourceKindOrder.Ordered ordered = new SourceKindOrder(RULES, 2).apply("query", in);
        assertEquals(Arrays.asList(
                "https://www.x-energie.de/products/set",
                "https://www.ratgeber-portal.de/anmeldung",
                "https://www.bundesnetzagentur.de/DE/x.html",
                "https://www.zeitung.de/wirtschaft/x",
                "https://www.y-energie.de/shop/set",
                "https://www.z-solar.de/blog/anmelden"), urls(ordered.hits()));
        assertEquals(1, ordered.count(1));
        assertEquals(1, ordered.count(2));
        assertEquals(2, ordered.count(3));
        assertEquals(2, ordered.moved());
    }

    @Test
    public void ranksAreRestampedAndScoresKept() {
        List<RerankedSearchResultCandidate> in = ranked("https://www.a.de/x", "https://www.b.de/shop/x",
                "https://www.c.de/y", "https://www.bundesamt-x.de/z");
        List<RerankedSearchResultCandidate> out = new SourceKindOrder(RULES, 1).apply("q", in).hits();
        for (int i = 0; i < out.size(); i++) {
            assertEquals(i + 1, out.get(i).rerankRank);
        }
        assertEquals("https://www.bundesamt-x.de/z", out.get(1).candidate.resolvedTargetUrl);
        assertEquals(7.0, out.get(1).score, 0.0);
        assertEquals(in.size(), out.size());
    }

    @Test
    public void withinATierTheOrderOfRelevanceStays() {
        List<RerankedSearchResultCandidate> in = ranked("https://www.a.de/1", "https://www.b.de/2",
                "https://www.c.de/3", "https://www.d.de/4");
        SourceKindOrder.Ordered ordered = new SourceKindOrder(RULES, 1).apply("q", in);
        assertEquals(urls(in), urls(ordered.hits()));
        assertEquals(0, ordered.moved());
    }

    @Test
    public void aThirdHitOfOneHostIsSetBackByOneTier() {
        List<RerankedSearchResultCandidate> in = ranked("https://www.a.de/1", "https://www.a.de/2",
                "https://www.a.de/3", "https://www.b.de/x");
        SourceKindOrder.Ordered ordered = new SourceKindOrder(RULES, 1).apply("q", in);
        assertEquals(Arrays.asList("https://www.a.de/1", "https://www.a.de/2", "https://www.b.de/x",
                "https://www.a.de/3"), urls(ordered.hits()));
    }

    @Test
    public void aPublicBodyWithManyHitsStaysAheadOfShops() {
        // set back by one tier, a fourth hit of the authority still stands before a shop
        List<RerankedSearchResultCandidate> in = ranked("https://www.x.de/products/a", "https://www.bundesamt-x.de/1",
                "https://www.bundesamt-x.de/2", "https://www.y.de/shop/b", "https://www.bundesamt-x.de/3");
        List<String> out = urls(new SourceKindOrder(RULES, 1).apply("q", in).hits());
        assertTrue(out.indexOf("https://www.bundesamt-x.de/3") < out.indexOf("https://www.y.de/shop/b"));
    }

    @Test
    public void theSubjectWordsAreTheQueryWordsMostTitlesHold() {
        List<RerankedSearchResultCandidate> in = new ArrayList<RerankedSearchResultCandidate>();
        in.add(hit("https://www.a.de/1", "Balkonkraftwerk anmelden: so geht es", 5, 1));
        in.add(hit("https://www.b.de/2", "Balkonkraftwerk Kosten 2026", 4, 2));
        in.add(hit("https://www.c.de/3", "Anmeldung im Register", 3, 3));
        in.add(hit("https://www.d.de/4", "Das Balkonkraftwerk im Test", 2, 4));
        assertEquals(Collections.singletonList("balkonkraftwerk"),
                SourceKindOrder.subjectWords("Balkonkraftwerk Anmeldung Regeln", in));
        assertTrue(SourceKindOrder.subjectWords("Balkonkraftwerk", in.subList(0, 3)).isEmpty());
        assertTrue(SourceKindOrder.subjectWords(null, in).isEmpty());
    }

    @Test
    public void aSiteNamedAfterTheSubjectIsReadAfterTheNeutralOnes() {
        List<RerankedSearchResultCandidate> in = new ArrayList<RerankedSearchResultCandidate>();
        in.add(hit("https://www.a.de/1", "Balkonkraftwerk anmelden", 5, 1));
        in.add(hit("https://www.balkonkraftwerk-vergleich.de/2", "Balkonkraftwerk Vergleich", 4, 2));
        in.add(hit("https://www.zeitung.de/3", "Balkonkraftwerk: was gilt", 3, 3));
        in.add(hit("https://www.d.de/4", "Balkonkraftwerk Pflichten", 2, 4));
        SourceKindOrder.Ordered ordered = new SourceKindOrder(RULES, 1).apply("Balkonkraftwerk Pflichten", in);
        assertEquals(Arrays.asList("https://www.a.de/1", "https://www.zeitung.de/3", "https://www.d.de/4",
                "https://www.balkonkraftwerk-vergleich.de/2"), urls(ordered.hits()));
        assertEquals(Collections.singletonList("balkonkraftwerk"), ordered.subjectWords());
    }

    @Test
    public void anUnresolvedHitIsJudgedByItsDisplayedDomain() {
        SearchResultCandidate unresolved = new SearchResultCandidate("c-9", "s1",
                "https://www.google.com/url?q=x", "https://www.google.com/url?q=x", "Hinweise", "s",
                "www.bundesnetzagentur.de › DE › Vportal", 3, "r", "b", 1.0, 1.0,
                Collections.<SearchResultSiteLink>emptyList(), "google", UrlResolutionStatus.UNRESOLVED,
                "https://www.google.com/url?q=x");
        assertEquals("www.bundesnetzagentur.de › DE › Vportal", SourceKindOrder.addressOf(unresolved));
        List<RerankedSearchResultCandidate> in = ranked("https://www.a.de/1", "https://www.b.de/shop/2");
        in.add(new RerankedSearchResultCandidate(unresolved, 1.0, 3));
        List<RerankedSearchResultCandidate> out = new SourceKindOrder(RULES, 1).apply("q", in).hits();
        assertSame(unresolved, out.get(1).candidate);
    }

    @Test
    public void noOrderingKeepsTheResult() {
        SearchResultRerankingResult result = success(ranked("https://www.x.de/shop/1", "https://www.bundesamt-x.de/2"));
        assertSame(result, SourceKindOrder.NONE.applyTo("q", result));
        assertTrue(SourceKindOrder.NONE.isNone());
    }

    @Test
    public void aFailureOrASmallSelectionIsLeftAlone() {
        SearchResultRerankingResult failure = SearchResultRerankingResult.failure(
                SearchResultRerankingOutcome.TIMEOUT, "m", null, "slow");
        SourceKindOrder order = new SourceKindOrder(RULES, 2);
        assertSame(failure, order.applyTo("q", failure));
        SearchResultRerankingResult two = success(ranked("https://www.x.de/shop/1", "https://www.bundesamt-x.de/2"));
        assertSame(two, order.applyTo("q", two));
        assertSame(null, order.applyTo("q", null));
    }

    @Test
    public void aResultWithNothingToMoveIsTheSameResult() {
        SearchResultRerankingResult result = success(ranked("https://www.a.de/1", "https://www.b.de/2",
                "https://www.c.de/3"));
        assertSame(result, new SourceKindOrder(RULES, 1).applyTo("q", result));
    }

    @Test
    public void theOrderedResultSaysWhatWasDone() {
        SearchResultRerankingResult result = success(ranked("https://www.a.de/1", "https://www.b.de/shop/2",
                "https://www.bundesamt-x.de/3"));
        SearchResultRerankingResult ordered = new SourceKindOrder(RULES, 1).applyTo("q", result);
        assertEquals(Arrays.asList("https://www.a.de/1", "https://www.bundesamt-x.de/3", "https://www.b.de/shop/2"),
                urls(ordered.selected));
        assertEquals(result.reranked, ordered.reranked);
        assertEquals(SearchResultRerankingOutcome.SUCCESS, ordered.outcome);
        assertEquals(result.modelName, ordered.modelName);
        assertTrue(ordered.diagnostics, ordered.diagnostics.startsWith("bm25 (read order by source kind: first 1"));
        assertTrue(ordered.diagnostics, ordered.diagnostics.contains("tier 1: 1, tier 2: 0, tier 3: 1, moved 2"));
    }
}
