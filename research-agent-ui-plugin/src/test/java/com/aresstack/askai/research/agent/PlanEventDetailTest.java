package com.aresstack.askai.research.agent;

import com.aresstack.askai.research.agentwire.ResearchAgentEventMapper;
import com.aresstack.askai.research.backend.ResearchBackendEvent;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

/**
 * Live run 4 (2026-11-10): the search plan got the German chat line of a failed planned query instead of its reason
 * token, so its NO_WORKER_BROWSER branch never ran and a team without a free tab paused the plan as a failing
 * engine. The plan reads the reason token of a failed search and the text of every other event.
 */
public class PlanEventDetailTest {

    @Test
    public void aFailedPlannedQueryHandsTheReasonTokenToThePlan() {
        ResearchBackendEvent failed = ResearchAgentEventMapper.mapMessage("p1",
                "#RSX1# manual_search_failed request_id=R1 reason=NO_WORKER_BROWSER").build();
        assertEquals("NO_WORKER_BROWSER", ResearchAgentSession.planEventDetail(failed));
    }

    @Test
    public void everyOtherEventHandsItsText() {
        ResearchBackendEvent completed = ResearchAgentEventMapper.mapMessage("p1",
                "#RSX1# manual_search_completed request_id=R1 results=3 status=RESULTS").build();
        assertEquals("3 Treffer", ResearchAgentSession.planEventDetail(completed));
    }

    /** A planned query that gave up checked pages for time says so in the plan's activity line. */
    @Test
    public void aPlannedQuerysLineSaysWhenCheckedPagesWereGivenUpForTime() {
        ResearchBackendEvent completed = ResearchAgentEventMapper.mapMessage("p1",
                "#RSX1# manual_search_completed request_id=R1 results=2 status=TIME_BUDGET_EXHAUSTED"
                        + " challenge_pages_given_up=3").build();
        assertEquals("2 Treffer · 3 Seiten mit Sicherheitsprüfung aus Zeitgründen aufgegeben",
                ResearchAgentSession.planActivityLine(completed));
    }

    /** A search the user's stop cancelled is named stopped, never failed; German sessions read German lines. */
    @Test
    public void aStoppedSearchIsNoFailureAndTheLinesSpeakTheSessionsLanguage() {
        ResearchBackendEvent cancelled = ResearchAgentEventMapper.mapMessage("p1",
                "#RSX1# manual_search_failed request_id=R1 reason=CANCELLED").build();
        assertEquals("Suche angehalten", ResearchAgentSession.planActivityLine(cancelled, true));
        assertEquals("Search stopped", ResearchAgentSession.planActivityLine(cancelled));
        ResearchBackendEvent failed = ResearchAgentEventMapper.mapMessage("p1",
                "#RSX1# manual_search_failed request_id=R1 reason=NO_WORKER_BROWSER").build();
        assertEquals("the mapper's German sentence", "Websuche fehlgeschlagen.",
                ResearchAgentSession.planActivityLine(failed, true));
        assertEquals("Search failed: NO_WORKER_BROWSER", ResearchAgentSession.planActivityLine(failed));
    }

    /** The chat's acknowledgement of a processed command speaks German in a German session. */
    @Test
    public void theCommandAcknowledgementsSpeakGerman() {
        assertEquals("/finish-sources ausgeführt.",
                ResearchChatCommands.germanAcknowledgement("finish-sources", "dispatched finish-sources"));
        assertEquals("Freigegeben.",
                ResearchChatCommands.germanAcknowledgement("approve", "approved (request_evidence_review gate)"));
        assertEquals("Änderungen verlangt.",
                ResearchChatCommands.germanAcknowledgement("request-changes", "changes requested"));
        assertEquals("something else", ResearchChatCommands.germanAcknowledgement("x", "something else"));
    }
}
