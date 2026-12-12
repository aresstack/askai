package com.aresstack.askai.research.runtime.acquire;

import com.aresstack.askai.agent.model.reranker.RerankerScoreSemantics;
import com.aresstack.askai.browser.search.SearchResultCandidate;
import com.aresstack.askai.browser.search.inference.CancellationSignal;
import com.aresstack.askai.browser.search.repair.SearchChallengeState;
import com.aresstack.askai.research.domain.search.RelevanceAssessment;
import com.aresstack.askai.research.runtime.loop.ResearchLoopClock;
import com.aresstack.askai.research.runtime.loop.ResearchLoopListener;
import com.aresstack.askai.research.runtime.loop.ResearchRunActivity;
import com.aresstack.askai.research.runtime.loop.ResearchRunBudget;
import com.aresstack.askai.research.runtime.loop.ResearchRunProgress;
import com.aresstack.askai.research.runtime.loop.ResearchRunWire;
import com.aresstack.askai.research.runtime.loop.ResearchStopReason;
import com.aresstack.askai.research.runtime.loop.ToolInvoker;
import com.aresstack.askai.research.runtime.rerank.CandidateReranker;
import com.aresstack.askai.research.runtime.rerank.RerankedSearchResultCandidate;
import com.aresstack.askai.research.runtime.rerank.SearchResultRerankingOutcome;
import com.aresstack.askai.research.runtime.rerank.SearchResultRerankingResult;
import com.aresstack.askai.research.runtime.search.InitialSearchRequest;
import com.aresstack.askai.research.runtime.search.InitialSearchResult;
import com.aresstack.askai.research.runtime.search.SearchBudgetGate;
import com.aresstack.askai.research.runtime.search.SearchStrategy;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Waiting on a page's security check (captcha, bot check, consent wall) counts against a search's time budget.
 * An unattended run once spent 15 minutes in one search: every page waited up to 180 s for a person who never
 * came, and none of that time was counted. Now every such wait ends with the budget, a check solved in time still
 * gets its page read, the watching user's deliberate slow-downs (delay slider, pause button) stay out of the
 * budget, and the end of the search says how many checked pages it gave up for time.
 */
public class ChallengeWaitTimeBudgetTest {

    private static final long SECOND = 1_000L;
    private static final long MINUTE = 60 * SECOND;
    /** The page's own soft cap for a wait on its check (the service's constant). */
    private static final long PAGE_WAIT_CAP = 180 * SECOND;
    private static final String QUERY = "example query";

    @Test(timeout = 60_000L)
    public void aRunWhosePagesAllWaitOnAnUnsolvedCheckEndsByTheTimeBudget() {
        List<String> pages = Arrays.asList("https://one.example/page", "https://two.example/page",
                "https://three.example/page", "https://four.example/page", "https://five.example/page");
        Fx fx = new Fx(pages, Collections.<SearchChallengeState>emptyList());
        fx.browser.checked.addAll(pages); // every page shows a check, and nobody solves it

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, 10 * MINUTE, 1, 1));

        assertEquals("the time budget ends the run", ResearchStopReason.TIME_BUDGET_EXHAUSTED, reason);
        assertTrue("it ends at about the budget (" + fx.clock.now + " ms)",
                fx.clock.now >= 10 * MINUTE && fx.clock.now <= 10 * MINUTE + 5 * SECOND);
        assertTrue("not after five full page waits", fx.clock.now < pages.size() * PAGE_WAIT_CAP);
        assertFalse("the last page was never opened", fx.browser.probed.contains(pages.get(4)));
        assertTrue("no checked page was read", fx.browser.read.isEmpty());
        // Pages 1-3 each lapsed after their own 180 s; page 4 was still waiting when the 10 minutes ran out.
        assertEquals("the three lapsed pages and the page the budget ended the wait on are given up for time",
                4, fx.progress.getChallengePagesGivenUpForTime());
        assertEquals("0 Treffer · 4 Seiten mit Sicherheitsprüfung aus Zeitgründen aufgegeben", chatLineOf(fx, reason));
    }

    @Test(timeout = 60_000L)
    public void aPageWhoseSiteCheckWasSolvedIsNotGivenUpWithTheDeferredOnes() {
        // locked.example's check is solved after 10 s: its two deferred pages go back into the queue. The first
        // then shows a check of its own that nobody solves, and the time runs out on it. The second was never
        // reached, but its site was open again: not a page given up behind a check.
        List<String> pages = Arrays.asList("https://locked.example/one", "https://locked.example/two");
        Fx fx = new Fx(pages, Collections.singletonList(
                new SearchChallengeState("locked.example", "https://locked.example/")));
        fx.browser.challengeStatus = "CHALLENGE: locked.example https://locked.example/";
        fx.browser.laterChallengeStatus = "RESOLVED: locked.example";
        fx.browser.laterChallengeStatusAt = 10 * SECOND;
        fx.browser.checked.add("https://locked.example/one");

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, MINUTE, 1, 1));

        assertEquals(ResearchStopReason.TIME_BUDGET_EXHAUSTED, reason);
        assertTrue("the solved site's first page was opened " + fx.status,
                fx.browser.probed.contains("https://locked.example/one"));
        assertFalse("the second was not reached", fx.browser.probed.contains("https://locked.example/two"));
        assertEquals("only the page the time ran out on", 1, fx.progress.getChallengePagesGivenUpForTime());
    }

    @Test(timeout = 60_000L)
    public void aPausePressedWhileAPageWaitsOnItsCheckIsNotCountedAgainstTheTimeBudget() {
        List<String> pages = Arrays.asList("https://one.example/page", "https://two.example/page");
        Fx fx = new Fx(pages, Collections.<SearchChallengeState>emptyList());
        fx.browser.checked.add("https://one.example/page"); // nobody solves it
        fx.browser.pauseAt = 10 * SECOND; // the watching user pauses during the wait ...
        fx.browser.resumeAt = 3 * MINUTE; // ... and resumes after the page's own cap

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, 2 * MINUTE, 1, 1));

        assertFalse("the user's pause did not end the search for time (" + fx.clock.now + " ms)",
                reason == ResearchStopReason.TIME_BUDGET_EXHAUSTED);
        assertTrue("the next page is read after the pause " + fx.status,
                fx.browser.read.contains("https://two.example/page"));
    }

    @Test(timeout = 60_000L)
    public void pagesDeferredBehindASitesCheckAreGivenUpTooAndCountedOnce() {
        List<String> pages = Arrays.asList("https://locked.example/one", "https://locked.example/two",
                "https://locked.example/one#again", "https://open.example/page");
        Fx fx = new Fx(pages, Collections.singletonList(
                new SearchChallengeState("locked.example", "https://locked.example/")));
        fx.browser.challengeStatus = "CHALLENGE: locked.example https://locked.example/";
        fx.browser.checked.add("https://open.example/page");

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, MINUTE, 1, 1));

        assertEquals(ResearchStopReason.TIME_BUDGET_EXHAUSTED, reason);
        assertTrue("it ends at about the budget (" + fx.clock.now + " ms)",
                fx.clock.now <= MINUTE + 5 * SECOND);
        assertFalse("a page behind the site's check is never opened",
                fx.browser.probed.contains("https://locked.example/one"));
        // open.example/page (waited on) + locked.example/one and /two (deferred); the fragment is the same page.
        assertEquals("the waited page and the deferred pages, each once",
                3, fx.progress.getChallengePagesGivenUpForTime());
        assertEquals("the chat line of the search says so",
                "0 Treffer · 3 Seiten mit Sicherheitsprüfung aus Zeitgründen aufgegeben",
                chatLineOf(fx, reason));
    }

    @Test(timeout = 60_000L)
    public void onlyCheckBoundWorkLeftNoLongerWaitsWithoutEnd() {
        List<String> pages = Arrays.asList("https://locked.example/one", "https://locked.example/two");
        Fx fx = new Fx(pages, Collections.singletonList(
                new SearchChallengeState("locked.example", "https://locked.example/")));
        fx.browser.challengeStatus = "CHALLENGE: locked.example https://locked.example/";

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, MINUTE, 1, 1));

        assertEquals("the wait for the site's check ends with the budget",
                ResearchStopReason.TIME_BUDGET_EXHAUSTED, reason);
        assertTrue("at about the budget (" + fx.clock.now + " ms)", fx.clock.now <= MINUTE + 5 * SECOND);
        assertEquals("both deferred pages are given up for time",
                2, fx.progress.getChallengePagesGivenUpForTime());
    }

    @Test(timeout = 60_000L)
    public void aCheckOnTheSearchPageItselfEndsWithTheBudget() {
        Fx fx = new Fx(Collections.<String>emptyList(), Collections.singletonList(
                new SearchChallengeState("engine.example", "https://engine.example/search?q=x")));
        fx.browser.challengeStatus = "CHALLENGE: engine.example https://engine.example/search?q=x";

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, MINUTE, 1, 1));

        assertEquals(ResearchStopReason.TIME_BUDGET_EXHAUSTED, reason);
        assertTrue("at about the budget (" + fx.clock.now + " ms)", fx.clock.now <= MINUTE + 5 * SECOND);
        assertEquals("the engine was asked once — nobody solved its check", 1, fx.strategy.calls);
        assertEquals("the checked search page is given up for time",
                1, fx.progress.getChallengePagesGivenUpForTime());
    }

    @Test(timeout = 60_000L)
    public void aCheckSolvedWithinTheBudgetStillGetsItsPageRead() {
        List<String> pages = Collections.singletonList("https://one.example/page");
        Fx fx = new Fx(pages, Collections.<SearchChallengeState>emptyList());
        fx.browser.checked.addAll(pages);
        fx.browser.solvedAt = 100 * SECOND; // a person solves it after 100 s of a 5 minute budget

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, 5 * MINUTE, 1, 1));

        assertTrue("the solved page is read " + fx.status, fx.browser.read.contains("https://one.example/page"));
        assertTrue("the wait lasted until the person solved the check", fx.clock.now >= 100 * SECOND);
        assertFalse("no time end", reason == ResearchStopReason.TIME_BUDGET_EXHAUSTED);
        assertEquals("nothing is given up for time", 0, fx.progress.getChallengePagesGivenUpForTime());
        assertEquals("the chat line is the plain hit count", "1 Treffer", chatLineOf(fx, reason));
    }

    @Test(timeout = 60_000L)
    public void theInterPageDelayIsStillNotCountedAgainstTheTimeBudget() {
        List<String> pages = Arrays.asList("https://one.example/page", "https://two.example/page",
                "https://three.example/page", "https://four.example/page");
        Fx fx = new Fx(pages, Collections.<SearchChallengeState>emptyList());
        fx.browser.hudCommands.add("SET_DELAY:30"); // the watching user sets 30 s between pages

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, MINUTE, 1, 1));

        assertEquals("every page is read " + fx.status, new HashSet<String>(pages),
                new HashSet<String>(fx.browser.read));
        assertTrue("the delays alone took longer than the budget (" + fx.clock.now + " ms)",
                fx.clock.now >= 4 * 30 * SECOND);
        assertEquals("the run ends because its pages are done, not for time",
                ResearchStopReason.NO_RELEVANT_PATHS, reason);
    }

    @Test(timeout = 60_000L)
    public void aPauseByTheWatchingUserIsNotCountedAgainstTheTimeBudget() {
        List<String> pages = Arrays.asList("https://one.example/page", "https://two.example/page");
        Fx fx = new Fx(pages, Collections.<SearchChallengeState>emptyList());
        fx.browser.hudCommands.add("PAUSE");
        fx.browser.resumeAt = 2 * MINUTE; // paused for twice the budget

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, MINUTE, 1, 1));

        assertTrue("the pause lasted (" + fx.clock.now + " ms)", fx.clock.now >= 2 * MINUTE);
        assertEquals("both pages are read after the pause " + fx.status, new HashSet<String>(pages),
                new HashSet<String>(fx.browser.read));
        assertEquals(ResearchStopReason.NO_RELEVANT_PATHS, reason);
    }

    @Test(timeout = 60_000L)
    public void aPausePressedWhileOnlyPagesBehindASitesCheckAreLeftIsNotCountedEither() {
        List<String> pages = Arrays.asList("https://open.example/page", "https://locked.example/one");
        Fx fx = new Fx(pages, Collections.singletonList(
                new SearchChallengeState("locked.example", "https://locked.example/")));
        fx.browser.challengeStatus = "CHALLENGE: locked.example https://locked.example/"; // never solved
        fx.browser.pauseAt = 10 * SECOND;
        fx.browser.resumeAt = 3 * MINUTE;

        ResearchStopReason reason = fx.run(new ResearchRunBudget(500, 50, 8, 3, MINUTE, 1, 1));

        assertTrue("the pause was seen during the wait on the site's check", fx.browser.paused);
        assertEquals(ResearchStopReason.TIME_BUDGET_EXHAUSTED, reason);
        assertTrue("the time ran out only after the pause (" + fx.clock.now + " ms)", fx.clock.now >= 3 * MINUTE);
        assertEquals("the deferred page is given up for time", 1, fx.progress.getChallengePagesGivenUpForTime());
    }

    /** What the host shows as the chat line of the finished search: the wire line through the host's mapper. */
    private static String chatLineOf(Fx fx, ResearchStopReason reason) {
        String line = ResearchRunWire.manualSearchCompleted("r1", fx.progress.getAcceptedSources(), reason.name(),
                false, fx.progress.getChallengePagesGivenUpForTime());
        return com.aresstack.askai.research.agentwire.ResearchAgentEventMapper.mapMessage("p", line).build()
                .getText();
    }

    // ------------------------------------------------------------------ fixture

    private static final class Fx {
        final SteppingClock clock = new SteppingClock();
        final ScriptedBrowser browser = new ScriptedBrowser(clock);
        final HitsStrategy strategy;
        final ResearchRunProgress progress = new ResearchRunProgress();
        final List<String> status = new ArrayList<String>();

        Fx(List<String> hits, List<SearchChallengeState> challenges) {
            this.strategy = new HitsStrategy(hits, challenges);
        }

        ResearchStopReason run(ResearchRunBudget budget) {
            WebSearchApplicationService service = new WebSearchApplicationService(browser, budget, progress,
                    clock, new RecordingListener(status), new AtomicBoolean(false), strategy, null,
                    new AlwaysRelevant(), new com.aresstack.askai.browser.domain.PublicSuffixDomainKeyResolver(),
                    new CountingAcceptance(), 0L, SECOND,
                    new WebSearchApplicationService.AcceptedSourceListener() {
                        public ResearchStopReason onAccepted(WebSearchApplicationService.AcceptedSource source,
                                                             WebSearchApplicationService.ToolBudget toolBudget) {
                            return null;
                        }
                    },
                    true /* wait for the user on a check, as a watched user search does */, 2, 200);
            // As the user search is wired: done exactly at the configured number of accepted sources.
            service.setCompletionPolicy(new FixedAcceptedSourceCountPolicy(budget.getMaxAcceptedSources()));
            return service.execute(QUERY);
        }
    }

    /** The engine's hits (one per URL) and the checks it reported; counts how often it was asked. */
    private static final class HitsStrategy implements SearchStrategy {
        private final List<String> hits;
        private final List<SearchChallengeState> challenges;
        int calls;

        HitsStrategy(List<String> hits, List<SearchChallengeState> challenges) {
            this.hits = hits;
            this.challenges = challenges;
        }

        public InitialSearchResult search(InitialSearchRequest request, CancellationSignal cancellation,
                                          SearchBudgetGate budget) {
            calls++;
            List<SearchResultCandidate> candidates = new ArrayList<SearchResultCandidate>();
            for (int i = 0; i < hits.size(); i++) {
                String url = hits.get(i);
                candidates.add(new SearchResultCandidate("c-" + (i + 1), "snap-1", url, url, "Hit " + (i + 1),
                        "snippet " + (i + 1), url.replaceAll("https://([^/]+)/.*", "$1"), i + 1,
                        "cont-" + (i + 1), "cont-" + (i + 1), 1.0, 1.0,
                        Collections.<com.aresstack.askai.browser.search.SearchResultSiteLink>emptyList()));
            }
            return new InitialSearchResult(candidates, new ArrayList<String>(), challenges,
                    new ArrayList<String>());
        }
    }

    /** Selects every hit and calls every page relevant, so only checks and budgets decide. */
    private static final class AlwaysRelevant implements CandidateReranker {
        public SearchResultRerankingResult rerank(String query, List<SearchResultCandidate> candidates,
                                                  CancellationSignal cancellation) {
            List<RerankedSearchResultCandidate> ranked = new ArrayList<RerankedSearchResultCandidate>();
            for (int i = 0; i < candidates.size(); i++) {
                ranked.add(new RerankedSearchResultCandidate(candidates.get(i), 1.0, i + 1));
            }
            return new SearchResultRerankingResult(SearchResultRerankingOutcome.SUCCESS, ranked, ranked,
                    "always", RerankerScoreSemantics.RAW_LOGIT, "all selected", 0L, 0L);
        }

        public RelevanceAssessment assess(String query, LinkedHashMap<String, String> documentsById,
                                          CancellationSignal cancellation) {
            List<RelevanceAssessment.Score> scores = new ArrayList<RelevanceAssessment.Score>();
            for (Map.Entry<String, String> entry : documentsById.entrySet()) {
                scores.add(new RelevanceAssessment.Score(entry.getKey(), 1.0));
            }
            return RelevanceAssessment.of("always", scores);
        }
    }

    /**
     * The browser lane. A page in {@link #checked} shows a visible check on every probe until the clock reaches
     * {@link #solvedAt}; every other page is readable. The overlay hands out {@link #hudCommands} one per poll, a
     * PAUSE once the clock reaches {@link #pauseAt} and a RESUME once it reaches {@link #resumeAt}. The challenge
     * status turns into {@link #laterChallengeStatus} at {@link #laterChallengeStatusAt}. Synchronized: the skip
     * watcher polls from its own thread.
     */
    private static final class ScriptedBrowser implements ToolInvoker {
        private final SteppingClock clock;
        final Set<String> checked = new HashSet<String>();
        final List<String> probed = new ArrayList<String>();
        final List<String> read = new ArrayList<String>();
        final List<String> hudCommands = new ArrayList<String>();
        long solvedAt = Long.MAX_VALUE;
        long pauseAt = Long.MAX_VALUE;
        long resumeAt = Long.MAX_VALUE;
        boolean paused;
        boolean resumed;
        String challengeStatus = "";
        String laterChallengeStatus = "";
        long laterChallengeStatusAt = Long.MAX_VALUE;
        private String current = "";

        ScriptedBrowser(SteppingClock clock) {
            this.clock = clock;
        }

        public synchronized String call(String tool, Map<String, Object> args) {
            if ("web_probe".equals(tool) || "web_open".equals(tool)) {
                current = String.valueOf(args.get("url"));
                probed.add(current);
            }
            if ("web_probe".equals(tool) || "web_reprobe".equals(tool)) {
                if (checked.contains(current) && clock.now < solvedAt) {
                    return "url: " + current + "\ntitle: One last step\ntext_length: 40"
                            + "\nchallenge: true\nchallenge_marker: visible:captcha\nconsent: false\nexcerpt: "
                            + "verify you are human";
                }
                return "url: " + current + "\ntitle: Page\ntext_length: 2400"
                        + "\nchallenge: false\nconsent: false\nexcerpt: " + textOf(current);
            }
            if ("web_read".equals(tool) || "web_open".equals(tool)) {
                read.add(current);
                return "URL: " + current + " title=\"Page\" capture_id=cap-" + read.size() + "\n" + textOf(current);
            }
            if ("web_hud_poll".equals(tool)) {
                if (!hudCommands.isEmpty()) {
                    return hudCommands.remove(0);
                }
                if (!paused && clock.now >= pauseAt) {
                    paused = true;
                    return "PAUSE";
                }
                if (!resumed && clock.now >= resumeAt) {
                    resumed = true;
                    return "RESUME";
                }
                return "";
            }
            if ("web_challenge_status".equals(tool)) {
                return clock.now >= laterChallengeStatusAt ? laterChallengeStatus : challengeStatus;
            }
            return ""; // no consent banner, no links, the overlay renders
        }

        private static String textOf(String url) {
            return "An example page about the example query, long enough to be read. " + url;
        }
    }

    private static final class CountingAcceptance implements SourceAcceptancePort {
        private int sources;

        public String accept(String captureId) {
            return "accepted source_id=source-" + (++sources);
        }

        public void park(String url, String title, String excerpt, double score) {
        }
    }

    /** Time moves only when the service waits; the tests never sleep for real. */
    private static final class SteppingClock implements ResearchLoopClock {
        volatile long now;

        public long currentTimeMillis() {
            return now;
        }

        public void sleepMillis(long millis) {
            now += Math.max(1L, millis);
        }
    }

    private static final class RecordingListener implements ResearchLoopListener {
        private final List<String> status;

        RecordingListener(List<String> status) {
            this.status = status;
        }

        public synchronized void status(String message) {
            status.add(message);
        }

        public void progress(ResearchRunProgress p, ResearchRunActivity activity) {
        }

        public void phaseReady(ResearchStopReason reason) {
        }

        public void attention(String reason, String family, String url, boolean resolved) {
        }
    }
}
