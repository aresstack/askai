package com.aresstack.askai.research.host;

import com.aresstack.askai.research.knowledge.topic.EvidenceReport;
import com.aresstack.askai.research.knowledge.topic.ScopeAlignment;
import com.aresstack.askai.research.plan.EvidenceGaps;
import com.aresstack.askai.research.plan.SearchPlanEntry;

import org.junit.Test;

import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class TopicAnalysisGapReviewTest {

    @Test
    public void everyStatusAndVerdictOfTheSharedAnalysisHasItsGapReviewCounterpart() {
        for (EvidenceReport.Status status : EvidenceReport.Status.values()) {
            assertEquals(status.name(), TopicAnalysisGapReview.status(status).name());
        }
        for (ScopeAlignment.Verdict verdict : ScopeAlignment.Verdict.values()) {
            assertEquals(verdict.name(), TopicAnalysisGapReview.scope(verdict).name());
        }
        assertEquals(EvidenceGaps.Scope.UNCLASSIFIED, TopicAnalysisGapReview.scope(null));
        assertNull(TopicAnalysisGapReview.view(null));
    }

    @Test
    public void withoutTheKnowledgeCapabilityTheReviewReportsNoGap() {
        TopicAnalysisGapReview review = new TopicAnalysisGapReview(new TopicAnalysisGapReview.Inputs() {
            public com.aresstack.askai.research.knowledge.processing.live.SharedTopicDiscovery discovery() {
                return null;
            }

            public java.util.List<String> blacklist() {
                return Collections.emptyList();
            }

            public long waitMillis() {
                return 0L;
            }

            public long recheckMillis() {
                return 0L;
            }

            public int maxNewTopics() {
                return 3;
            }

            public int maxFailedQueries() {
                return 3;
            }
        });
        assertTrue(review.atCycleBoundary(Collections.singletonList("a"),
                Collections.<SearchPlanEntry>emptyList()).isEmpty());
    }

    /** A source must count as read (page text long enough, or confirmed) before its address makes a primary source. */
    @Test
    public void onlyAReadSourceOfANodesPassagesCountsAsItsPrimarySource() {
        java.util.Map<String, String> domains = new java.util.HashMap<String, String>();
        domains.put("law", "www.gesetze-im-internet.de");
        domains.put("law-short", "www.gesetze-im-internet.de");
        domains.put("agency", "www.bundesnetzagentur.de");
        domains.put("blog", "balkon.example");
        final java.util.Set<String> unread = Collections.singleton("law-short");
        TopicAnalysisGapReview.Inputs inputs = TopicAnalysisGapReview.inputs(null, null, null,
                new java.util.function.Function<String, String>() {
                    public String apply(String sourceId) {
                        return domains.get(sourceId);
                    }
                }, new java.util.function.Predicate<String>() {
                    public boolean test(String sourceId) {
                        return !unread.contains(sourceId);
                    }
                });
        assertEquals("each read primary source once", 2, TopicAnalysisGapReview.primaryCount(java.util.Arrays.asList(
                "law", "law", "agency", "blog", null, ""), inputs));
        assertEquals("a law page too short to count as read is no primary source", 0,
                TopicAnalysisGapReview.primaryCount(java.util.Arrays.asList("law-short", "blog"), inputs));
        assertEquals("without a read source of known domain the count is unknown", -1,
                TopicAnalysisGapReview.primaryCount(java.util.Arrays.asList("law-short", "unknown"), inputs));
        TopicAnalysisGapReview.Inputs everyRead = TopicAnalysisGapReview.inputs(null, null, null,
                new java.util.function.Function<String, String>() {
                    public String apply(String sourceId) {
                        return domains.get(sourceId);
                    }
                });
        assertTrue("the adapter without a read rule takes every source as read", everyRead.isRead("law-short"));
        assertEquals(1, TopicAnalysisGapReview.primaryCount(Collections.singletonList("law-short"), everyRead));
    }
}
