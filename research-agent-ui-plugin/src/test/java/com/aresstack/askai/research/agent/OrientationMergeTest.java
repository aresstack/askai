package com.aresstack.askai.research.agent;

import com.aresstack.askai.research.backend.ScopingAssistantUpdate;
import com.aresstack.askai.research.domain.scope.TypedBlacklist;
import com.aresstack.askai.research.plan.SearchHygiene;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The Concept phase suggestion merge with the chat turn's offer as orientation list: the offered searches that have
 * not run come first, then the review's list; done entries (ran already, the same search, or blacklisted) never
 * come back. A live run lost an offered theme because each review replaced the whole list.
 */
public class OrientationMergeTest {

    private static final List<ScopingAssistantUpdate.Suggestion> ORIENTATION = suggestions(
            "orientation one", "orientation two", "orientation three", "orientation four");

    private static List<ScopingAssistantUpdate.Suggestion> suggestions(String... queries) {
        List<ScopingAssistantUpdate.Suggestion> list = new ArrayList<ScopingAssistantUpdate.Suggestion>();
        for (String query : queries) {
            list.add(new ScopingAssistantUpdate.Suggestion(query, "purpose of " + query, list.size() + 1));
        }
        return list;
    }

    private static ScopingAssistantUpdate review(String... queries) {
        return new ScopingAssistantUpdate("scoping", suggestions(queries), "STAY", "review advice");
    }

    private static Predicate<String> ran(String... queries) {
        return ResearchAgentSession.coveredBy(Arrays.asList(queries), TypedBlacklist.empty());
    }

    private static List<String> queries(ScopingAssistantUpdate projection) {
        List<String> queries = new ArrayList<String>();
        for (ScopingAssistantUpdate.Suggestion suggestion : projection.getSearchSuggestions()) {
            queries.add(suggestion.getQuery());
        }
        return queries;
    }

    private static ScopingAssistantUpdate merge(ScopingAssistantUpdate incoming, Predicate<String> done) {
        return ResearchAgentSession.mergedProjection(incoming, null, false, ORIENTATION, done);
    }

    @Test
    public void theUnrunOrientationEntriesComeFirstThenTheReviewsList() {
        ScopingAssistantUpdate merged = merge(review("orientation two", "narrow one", "narrow two"),
                ran("orientation one"));

        assertEquals(Arrays.asList("orientation two", "orientation three", "orientation four",
                "narrow one", "narrow two"), queries(merged));
        for (int i = 0; i < merged.getSearchSuggestions().size(); i++) {
            assertEquals("the priority is the position", i + 1, merged.getSearchSuggestions().get(i).getPriority());
        }
        assertEquals("the orientation entry keeps its purpose", "purpose of orientation two",
                merged.getSearchSuggestions().get(0).getPurpose());
        assertEquals("the review's other fields still update", "STAY", merged.getAdviceRecommendation());
    }

    @Test
    public void eachRunOrientationEntryHandsTheLeadToTheNextOne() {
        ScopingAssistantUpdate incoming = review("orientation two", "narrow one", "narrow two");

        assertEquals("orientation three", queries(merge(incoming,
                ran("orientation one", "orientation two"))).get(0));
        assertEquals("orientation four", queries(merge(incoming,
                ran("orientation one", "orientation two", "orientation three"))).get(0));
        assertEquals("once every theme ran, the review's list leads",
                Arrays.asList("narrow one", "narrow two"), queries(merge(incoming,
                        ran("orientation one", "orientation two", "orientation three", "orientation four"))));
    }

    @Test
    public void theListIsCappedAtFive() {
        ScopingAssistantUpdate merged = merge(review("narrow one", "narrow two", "narrow three"), ran());

        assertEquals(Arrays.asList("orientation one", "orientation two", "orientation three",
                "orientation four", "narrow one"), queries(merged));
    }

    @Test
    public void theSameSearchInOtherWordsOrderAndCaseIsDone() {
        ScopingAssistantUpdate merged = ResearchAgentSession.mergedProjection(
                review("Gamma  beta ALPHA", "narrow one"), null, false,
                Collections.<ScopingAssistantUpdate.Suggestion>emptyList(), ran("alpha beta gamma"));

        assertEquals(Collections.singletonList("narrow one"), queries(merged));
    }

    @Test
    public void aSearchTheReviewRepeatsFromTheOrientationListAppearsOnce() {
        ScopingAssistantUpdate merged = merge(review("Orientation  THREE", "narrow one"), ran("orientation one"));

        assertEquals(Arrays.asList("orientation two", "orientation three", "orientation four", "narrow one"),
                queries(merged));
    }

    @Test
    public void anOrientationEntryTheBlacklistHitsIsDropped() {
        Predicate<String> done = ResearchAgentSession.coveredBy(Collections.<String>emptyList(),
                TypedBlacklist.of(Arrays.asList("three")));

        assertEquals(Arrays.asList("orientation one", "orientation two", "orientation four", "narrow one"),
                queries(merge(review("narrow one"), done)));
        assertTrue(done.test("Orientation Three"));
        assertFalse("a term entry matches whole words only", done.test("orientation threefold"));
    }

    @Test
    public void aSearchRestrictedToABlacklistedHostIsDone() {
        Predicate<String> done = ResearchAgentSession.coveredBy(Collections.<String>emptyList(),
                TypedBlacklist.of(Arrays.asList("blocked.example")));

        assertTrue("site: points at a blacklisted host", done.test("orientation one site:blocked.example"));
        assertFalse("-site: keeps the host out, it does not search it",
                done.test("orientation one -site:blocked.example"));
        assertFalse(done.test("orientation one site:open.example"));
    }

    @Test
    public void anEmptyIncomingListNoLongerWipesTheUnrunOrientationEntries() {
        ScopingAssistantUpdate current = review("narrow one", "narrow two");
        ScopingAssistantUpdate closingEmpty = new ScopingAssistantUpdate("scoping",
                Collections.<ScopingAssistantUpdate.Suggestion>emptyList(), "CONTINUE", "");

        ScopingAssistantUpdate merged = ResearchAgentSession.mergedProjection(closingEmpty, current, false,
                ORIENTATION, ran("orientation one", "orientation two"));

        assertEquals(Arrays.asList("orientation three", "orientation four"), queries(merged));
        assertEquals("CONTINUE", merged.getAdviceRecommendation());
    }

    @Test
    public void withoutAnyProjectionThereIsNothingToMerge() {
        assertNull(ResearchAgentSession.mergedProjection(null, null, false, ORIENTATION, ran()));
    }

    /**
     * The hygiene check reports a formal error before a repeat, so its verdict would never call a long query that
     * already ran a repeat; the done test does not ask it.
     */
    @Test
    public void aQueryOfOneHundredSeventyCharactersThatRanCountsAsDone() {
        StringBuilder text = new StringBuilder();
        int word = 0;
        while (text.length() < 170) {
            text.append(text.length() == 0 ? "" : " ").append("word").append(word++);
        }
        String longQuery = text.substring(0, 170).trim();
        assertTrue(longQuery.length() > 160);
        assertEquals("the trap: the check's verdict is TOO_LONG, not REPEAT", SearchHygiene.Reason.TOO_LONG,
                SearchHygiene.check(longQuery, Collections.singletonList(longQuery), null).getReason());

        Predicate<String> done = ran(longQuery);
        assertTrue(done.test(longQuery));
        assertTrue("also in upper case", done.test(longQuery.toUpperCase(Locale.ROOT)));

        List<ScopingAssistantUpdate.Suggestion> orientation = suggestions(longQuery, "orientation two");
        assertEquals("orientation two", queries(ResearchAgentSession.mergedProjection(
                review("narrow one"), null, false, orientation, done)).get(0));
    }

    @Test
    public void nothingCountsAsDoneBeforeAnySearch() {
        Predicate<String> done = ran();
        assertFalse(done.test("orientation one"));
        assertFalse(done.test(""));
        assertFalse(done.test(null));
    }

    /**
     * The live run, replayed on the merge alone: each round runs the first suggestion that is not done and then
     * merges the review's list. With the old three-argument merge (the review replaces the list) the third and
     * fourth themes never run; with the orientation list searches 1 to 4 are the four themes in their order and
     * afterwards the review's first entry leads.
     */
    @Test
    public void theObservedRunSearchesEveryOfferedThemeFirst() {
        List<String> withOrientation = replay(true);
        assertEquals(ObservedOrientationRun.ORIENTATION, withOrientation.subList(0, 4));
        for (int search = 5; search <= 8; search++) {
            assertEquals("search " + search + " is the first entry of the review after search " + (search - 1),
                    ObservedOrientationRun.REVIEWS.get(search - 2).get(0), withOrientation.get(search - 1));
        }

        List<String> replacedByEachReview = replay(false);
        assertEquals(8, replacedByEachReview.size());
        assertFalse("the old merge never searches the fourth theme",
                replacedByEachReview.contains(ObservedOrientationRun.FOURTH_THEME));
        assertFalse("nor the third", replacedByEachReview.contains(ObservedOrientationRun.ORIENTATION.get(2)));
    }

    /** Eight rounds of: run the first suggestion that is not done, then merge the review of that search. */
    private static List<String> replay(boolean orientationList) {
        List<ScopingAssistantUpdate.Suggestion> offer = new ArrayList<ScopingAssistantUpdate.Suggestion>();
        for (String query : ObservedOrientationRun.ORIENTATION) {
            offer.add(new ScopingAssistantUpdate.Suggestion(query, "", offer.size() + 1));
        }
        ScopingAssistantUpdate current = new ScopingAssistantUpdate("scoping", offer, "", "");
        boolean offerAuthored = true;
        List<String> executed = new ArrayList<String>();
        for (int round = 0; round < 8; round++) {
            Predicate<String> done = orientationList
                    ? ResearchAgentSession.coveredBy(executed, TypedBlacklist.empty())
                    : oldExactMatch(executed);
            String next = null;
            for (ScopingAssistantUpdate.Suggestion suggestion : current.getSearchSuggestions()) {
                if (!done.test(suggestion.getQuery())) {
                    next = suggestion.getQuery();
                    break;
                }
            }
            assertTrue("round " + (round + 1) + " has a suggestion to run", next != null);
            executed.add(next);
            List<String> reviewed = ObservedOrientationRun.REVIEWS.get(round);
            ScopingAssistantUpdate incoming = review(reviewed.toArray(new String[0]));
            current = orientationList
                    ? ResearchAgentSession.mergedProjection(incoming, current, offerAuthored, offer,
                            ResearchAgentSession.coveredBy(executed, TypedBlacklist.empty()))
                    : ResearchAgentSession.mergedProjection(incoming, current, offerAuthored);
            offerAuthored = false; // a non-empty review list ends the offer's reign
        }
        return executed;
    }

    /** The "done" test before the orientation list: an exact lower-case match of an executed query. */
    private static Predicate<String> oldExactMatch(final Collection<String> executed) {
        return new Predicate<String>() {
            public boolean test(String query) {
                for (String ran : executed) {
                    if (ran.trim().toLowerCase(Locale.ROOT).equals(query.trim().toLowerCase(Locale.ROOT))) {
                        return true;
                    }
                }
                return false;
            }
        };
    }
}
