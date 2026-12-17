package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.agent.ResearchAgentSessionGateAccess;
import com.aresstack.askai.research.agentwire.ResearchAgentEventMapper;
import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.domain.scope.TypedBlacklist;
import com.aresstack.askai.research.plan.SearchPlanQueue.PlannerFailures;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A24: the end line of the search plan ({@link SearchPlanQueue.Outcome#text(boolean)}) speaks the session's language
 * like the gate and the lines next to it ({@link SearchPlanQueue#allCoveredLine},
 * {@link SearchPlanQueue#cycleGoesOnLine}): every reason, the cost, the page workers' held searches, the uncovered
 * nodes with the weak marker, every remedy and the details the queue builds (the planner's failures per kind, the
 * stall, every finding of a thin node, the searches a bounded run left pending). The English line stays as it was,
 * but for the stall of one cycle and the name of the cycle cap; only the English detail chooses the remedy; the report
 * stays English.
 */
public class OutcomeGermanTextTest {

    private static final String GAPS = " oder schließe die Quellenphase mit diesen vermerkten Lücken ab.";
    private static final String CONTEXT_NOTE = "request too large for the model's context, nothing sent, base query"
            + " only: 9000 tokens, the model takes 8192";
    private static final String TIMEOUT_NOTE = "model call failed (TIMEOUT), base query only: read timed out";
    /** An unusable answer whose repair the planner did not send, as it writes the note (QueryPlanner, A16). */
    private static final String REPAIR_NOTE = "invalid planner answer, base query only: the answer is not valid JSON;"
            + " the repair was not sent, it does not fit the model's context: prompt about 8300 tokens (31000"
            + " characters in all messages, 29000 of them the planner prompt) + answer 600 + margin 256 exceed the"
            + " model's context of 8192 tokens, and nothing in the prompt can be shortened";
    private static final String INVALID_NOTE = "invalid planner answer, base query only: no JSON";
    /**
     * A failed call the model port refused because the planner's role asks more context than the bound model has, as
     * the note comes together: QueryPlanner ("model call failed (status), base query only: " + the chat's detail),
     * PortMainModelChat ("main-model call failed: " + the port's failure) and the port's refused reservation.
     */
    private static final String CALL_CONTEXT_NOTE = "model call failed (PROVIDER_FAILURE), base query only: main-model"
            + " call failed: CONTEXT_TOO_LARGE: CONTEXT_TOO_LARGE for slot phase.research.planner: Context too large"
            + " for model-a: the call needs 16384 tokens, the model's context is 8192 (raise it in the model"
            + " resources)";
    /** A node the stop reached before its first call: no context named. */
    private static final String STOPPED_NOTE = "planning stopped, base query only";
    private static final String CONTEXT_DE = " nicht in den Kontext des Modells";
    private static final CoverageQuality BAR = new CoverageQuality(16, 0.0, Collections.<String>emptyList());
    /** English words that must never reach a German line of the plan's end. */
    private static final List<String> ENGLISH = Arrays.asList("base query only", "model call failed", "planner",
            "request too large", "timed out", "invalid", "stopped", "(first:", "passages", "distinct", "threshold",
            "from the preferred sources", "wanted", "search site:", "sources", "nodes", "research cycle", "WEAK",
            "THIN", "UNCONFIRMED", "REDUNDANT", "found nothing", "Research cycles", "repair", "does not fit",
            "The search failed", "SEARCH_", "RERANKER", "MCP_", "UNKNOWN", "TIMEOUT", "PROVIDER_FAILURE",
            "INVALID_RESPONSE", "Status ", "Worker", "\"");

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private PlanQueueHarness h;

    @Before
    public void setUp() throws Exception {
        h = new PlanQueueHarness(temp.newFolder("project"));
    }

    // ---- every reason --------------------------------------------------------------------------------

    @Test
    public void coveredSaysSoWithTheCostInSingularAndPlural() {
        SearchPlanQueue.Outcome many = outcome(SearchPlanQueue.Reason.COVERED, 5, none(), 3, 19, 72, 66, "", none());
        assertEquals("Suchplan beendet: Alle 5 Themen sind abgedeckt (72 Quellen aus 66 Domains, 19 Suchen in 3"
                + " Zyklen). Schließe die Quellenphase ab, wenn du so weit bist.", many.text(true));
        SearchPlanQueue.Outcome one = outcome(SearchPlanQueue.Reason.COVERED, 1, none(), 1, 1, 1, 1, "", none());
        assertEquals("Suchplan beendet: Das Thema ist abgedeckt (1 Quelle aus 1 Domain, 1 Suche in 1 Zyklus)."
                + " Schließe die Quellenphase ab, wenn du so weit bist.", one.text(true));
        assertEquals(many.text(), many.text(false));
    }

    @Test
    public void thePageWorkersHeldSearchesAreNamedInGerman() {
        SearchPlanQueue.Outcome one = outcome(SearchPlanQueue.Reason.COVERED, 2, none(), 2, 6, 8, 5, "", none())
                .withUnsearched(Collections.singletonList("q1"));
        assertEquals("Suchplan beendet: Alle 2 Themen sind abgedeckt (8 Quellen aus 5 Domains, 6 Suchen in 2 Zyklen)."
                + " 1 Suche, die beim Lesen der Seiten vorgeschlagen wurde, blieb für einen weiteren Zyklus liegen"
                + " und lief nicht. Schließe die Quellenphase ab, wenn du so weit bist.", one.text(true));
        assertGerman(one.text(true));

        SearchPlanQueue.Outcome two = outcome(SearchPlanQueue.Reason.BUDGET, 2, Collections.singletonList("Beta"),
                20, 40, 9, 6, "", none()).withUnsearched(Arrays.asList("q1", "q2"));
        assertEquals("Suchplan von der Sicherheitsgrenze der Zyklen angehalten, nicht weil die Recherche erschöpft"
                + " ist: 1 von 2 Themen abgedeckt (9 Quellen aus 6 Domains, 40 Suchen in 20 Zyklen). 2 Suchen, die"
                + " beim Lesen der Seiten vorgeschlagen wurden, blieben für einen weiteren Zyklus liegen und liefen"
                + " nicht. Noch nicht abgedeckt: Beta. Füge Suchen zu diesen Themen hinzu, erhöhe die"
                + " Sicherheitsgrenze „cycle cap“ und starte den Suchplan erneut" + GAPS, two.text(true));
        assertGerman(two.text(true));
    }

    @Test
    public void thePhaseCapNamesTheUncoveredNodesWithTheWeakMarker() {
        SearchPlanQueue.Outcome outcome = outcome(SearchPlanQueue.Reason.PHASE_CAP, 3, Arrays.asList("Beta", "Gamma"),
                2, 8, 12, 7, "", Collections.singletonList("Gamma"));
        assertEquals("Suchplan angehalten: Die Quellengrenze der Quellenphase ist erreicht (12 Quellen aus 7 Domains,"
                + " 8 Suchen in 2 Zyklen); 1 von 3 Themen abgedeckt. Noch nicht abgedeckt: Beta, Gamma (Belege zu"
                + " dünn). Erhöhe „Sources for the Sources phase“ und starte den Suchplan erneut" + GAPS,
                outcome.text(true));
    }

    @Test
    public void aFailingSearchEngineIsNamedInGermanAndTheQueuesOwnFailureToo() throws Exception {
        SearchPlanQueue.Outcome outcome = outcome(SearchPlanQueue.Reason.SEARCH_FAILED, 2,
                Arrays.asList("Alpha", "Beta"), 1, 3, 0, 0, "SEARCH_TECHNICAL_PROBLEM", none())
                .withGermanDetail(SearchPlanQueue.searchFailureGerman("SEARCH_TECHNICAL_PROBLEM"));
        assertEquals("Suchplan pausiert: 3 geplante Suchen in Folge sind gescheitert, bevor eine Seite durchsucht"
                + " wurde (zuletzt: Websuche technisch fehlgeschlagen); 0 von 2 Themen abgedeckt (0 Quellen aus 0"
                + " Domains, 3 Suchen in 1 Zyklus). Noch nicht abgedeckt: Alpha, Beta. Die übrigen Suchen bleiben"
                + " offen: Prüfe die Suchmaschine (eine gesperrte Suchmaschine braucht eine Pause oder eine"
                + " Ausweich-Suchmaschine in den Browser-Einstellungen), starte dann den Suchplan erneut" + GAPS,
                outcome.text(true));

        // through the queue: three searches fail without a word of the engine, the queue's own reason is German
        Map<String, List<String>> queries = new HashMap<String, List<String>>();
        queries.put("a", Arrays.asList("Alpha Grundlagen", "Alpha Normen Pflichten", "Alpha Studie Messung"));
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), queries);
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20), CoverageQuality.OFF).run();
        for (int i = 0; i < 10 && h.searching() && h.outcomes.isEmpty(); i++) {
            h.queue.onSearchEvent(h.requests.get(h.requests.size() - 1), "failed", "", false);
        }
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome paused = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.SEARCH_FAILED, paused.getReason());
        assertTrue(paused.text(true), paused.text(true).startsWith("Suchplan pausiert: 3 geplante Suchen in Folge"
                + " sind gescheitert, bevor eine Seite durchsucht wurde (zuletzt: Websuche fehlgeschlagen); 0 von 2"
                + " Themen abgedeckt"));
        assertGerman(paused.text(true));
        assertTrue(paused.text(), paused.text().startsWith("Search plan paused: 3 planned searches in a row failed"
                + " before any page was searched (last: The search failed); 0 of 2 nodes covered"));
    }

    /**
     * Review of A24: a failed search's event hands the plan the runtime's reason token (the mapper keeps it for the
     * plan), so the German line named the token. Every token the runtime sends for a failed search reaches the queue
     * as the session reads it from the wire line the runtime writes ({@code ResearchRunWire.manualSearchFailed}) and
     * gets the German phrase of the chat's own search line; an unknown token the general one, also a failure without
     * a reason, which the runtime writes as {@code reason=UNKNOWN}. The English line keeps the token.
     */
    @Test
    public void everyReasonTokenOfTheRuntimeGetsItsGermanPhraseThroughTheQueue() throws Exception {
        Map<String, String> phrases = new LinkedHashMap<String, String>();
        phrases.put("SEARCH_FAILED", "Websuche fehlgeschlagen");
        phrases.put("SEARCH_TECHNICAL_PROBLEM", "Websuche technisch fehlgeschlagen");
        phrases.put("MCP_UNAVAILABLE", "Websuche technisch fehlgeschlagen");
        phrases.put("RERANKER_UNAVAILABLE", "Websuche technisch fehlgeschlagen");
        phrases.put("RERANKER_TIMEOUT", "Websuche technisch fehlgeschlagen");
        phrases.put("RERANKER_INVALID_RESPONSE", "Websuche technisch fehlgeschlagen");
        phrases.put("RERANKER_CONFIGURATION_ERROR", "Websuche technisch fehlgeschlagen");
        phrases.put("SEARCH_UNAVAILABLE", "Websuche nicht verfügbar");
        phrases.put("SCOPE_CONTROL_UNAVAILABLE", "Websuche gestoppt: Der Themenzuschnitt-Filter ist nicht verfügbar");
        phrases.put("CANCELLED", "Websuche abgebrochen");
        phrases.put("EMPTY_QUERY", "Leere Suchanfrage");
        phrases.put("UNKNOWN", "Websuche fehlgeschlagen"); // the runtime's word for a failure without a reason
        phrases.put("SOME_NEW_REASON", "Websuche fehlgeschlagen"); // a token this build does not know
        phrases.put("", "Websuche fehlgeschlagen"); // a failure without a reason: the runtime writes UNKNOWN
        for (Map.Entry<String, String> phrase : phrases.entrySet()) {
            String token = phrase.getKey();
            String line = com.aresstack.askai.research.runtime.loop.ResearchRunWire.manualSearchFailed("R1", token);
            assertEquals(token, "#RSX1# manual_search_failed request_id=R1 reason="
                    + (token.isEmpty() ? "UNKNOWN" : token), line);
            String detail = ResearchAgentSessionGateAccess.planEventDetail(ResearchAgentEventMapper.mapMessage("p1",
                    line).build());
            assertEquals(token, token.isEmpty() ? "UNKNOWN" : token, detail);

            PlanQueueHarness run = new PlanQueueHarness(temp.newFolder("project-" + token));
            Map<String, List<String>> queries = new HashMap<String, List<String>>();
            queries.put("a", Arrays.asList("Alpha Grundlagen", "Alpha Normen Pflichten", "Alpha Studie Messung"));
            run.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                    PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), queries);
            run.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20), CoverageQuality.OFF).run();
            for (int i = 0; i < 10 && run.searching() && run.outcomes.isEmpty(); i++) {
                run.queue.onSearchEvent(run.requests.get(run.requests.size() - 1), "failed", detail, false);
            }
            assertEquals(token, 1, run.outcomes.size());
            SearchPlanQueue.Outcome paused = run.outcomes.get(0);
            assertEquals(token, SearchPlanQueue.Reason.SEARCH_FAILED, paused.getReason());
            String german = paused.text(true);
            assertTrue(token + ": " + german, german.startsWith("Suchplan pausiert: 3 geplante Suchen in Folge sind"
                    + " gescheitert, bevor eine Seite durchsucht wurde (zuletzt: " + phrase.getValue() + "); 0 von 2"
                    + " Themen abgedeckt (0 Quellen aus 0 Domains, 0 Suchen in 1 Zyklus)."));
            assertFalse(token + ": " + german, german.contains(detail));
            assertFalse("no bare token: " + german, german.matches("(?s).*\\b[A-Z][A-Z0-9]*_[A-Z0-9_]+\\b.*"));
            assertGerman(german);
            assertTrue(token + ": " + paused.text(), paused.text().startsWith("Search plan paused: 3 planned searches"
                    + " in a row failed before any page was searched (last: " + detail + "); 0 of 2 nodes covered (0"
                    + " sources from 0 domains, 0 queries run in 1 research cycle). Still uncovered: Alpha, Beta."));
        }
        assertEquals("free text stays as it came", "HTTP 429 from the engine",
                SearchPlanQueue.searchFailureGerman("HTTP 429 from the engine"));
        assertEquals("Websuche fehlgeschlagen", SearchPlanQueue.searchFailureGerman(null));
    }

    @Test
    public void noNewQueryNamesThePlannersFailuresInGerman() {
        PlannerFailures failures = PlannerFailures.of(result(
                new ConceptQueryPlan.NodePlan("a", "Alpha Query", Collections.<String>emptyList(),
                        "no new query from the planner, base query only: no usable new query"),
                failure("b", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT)));
        SearchPlanQueue.Outcome outcome = outcome(SearchPlanQueue.Reason.NO_NEW_QUERIES, 2,
                Arrays.asList("Alpha", "Beta"), 1, 2, 0, 0, failures.detail(), none())
                .withGermanDetail(failures.detail(true));
        assertEquals("Suchplan beendet: Es bleibt keine zulässige neue Suche (jede neue Suche lief schon oder liegt"
                + " außerhalb des Scopes oder auf der Sperrliste); die Anfrage des Suchplaners passte bei 1 von 2"
                + " Themen nicht in den Kontext des Modells; 0 von 2 Themen abgedeckt (0 Quellen aus 0 Domains, 2"
                + " Suchen in 1 Zyklus). Noch nicht abgedeckt: Alpha, Beta. Erweitere den Scope, füge selbst Suchen"
                + " zu diesen Themen hinzu" + GAPS, outcome.text(true));
        assertGerman(outcome.text(true));

        SearchPlanQueue.Outcome plain = outcome(SearchPlanQueue.Reason.NO_NEW_QUERIES, 1,
                Collections.singletonList("Alpha"), 2, 4, 1, 1, "", none());
        assertEquals("Suchplan beendet: Es bleibt keine zulässige neue Suche (jede neue Suche lief schon oder liegt"
                + " außerhalb des Scopes oder auf der Sperrliste); 0 von 1 Thema abgedeckt (1 Quelle aus 1 Domain, 4"
                + " Suchen in 2 Zyklen). Noch nicht abgedeckt: Alpha. Erweitere den Scope, füge selbst Suchen zu"
                + " diesen Themen hinzu" + GAPS, plain.text(true));
    }

    @Test
    public void theStallSpeaksOfOneCycleOrOfSeveralInBothLanguages() {
        SearchPlanQueue.Outcome two = outcome(SearchPlanQueue.Reason.STALLED, 2, Collections.singletonList("Alpha"),
                3, 9, 6, 4, SearchPlanQueue.stallDetail(2, false), Collections.singletonList("Alpha")).withStall(2);
        assertEquals("Suchplan beendet: Die letzten Zyklen fanden keine neue Quelle (2 Zyklen in Folge ohne neue"
                + " Quelle); 1 von 2 Themen abgedeckt (6 Quellen aus 4 Domains, 9 Suchen in 3 Zyklen). Noch nicht"
                + " abgedeckt: Alpha (Belege zu dünn). Erweitere den Scope, füge selbst Suchen zu diesen Themen hinzu"
                + GAPS, two.text(true));
        assertEquals("Search plan finished: the last research cycles found no new source (2 research cycles in a row"
                + " without a new source); 1 of 2 nodes covered (6 sources from 4 domains, 9 queries run in 3 research"
                + " cycles). Still uncovered: Alpha (weak evidence). Widen the scope, add queries for these nodes"
                + " yourself, or finish Sources with these gaps on record.", two.text());

        SearchPlanQueue.Outcome one = outcome(SearchPlanQueue.Reason.STALLED, 2, Collections.singletonList("Alpha"),
                2, 5, 4, 4, SearchPlanQueue.stallDetail(1, false), none()).withStall(1);
        assertEquals("Suchplan beendet: Der letzte Zyklus fand keine neue Quelle (1 Zyklus in Folge ohne neue"
                + " Quelle); 1 von 2 Themen abgedeckt (4 Quellen aus 4 Domains, 5 Suchen in 2 Zyklen). Noch nicht"
                + " abgedeckt: Alpha. Erweitere den Scope, füge selbst Suchen zu diesen Themen hinzu" + GAPS,
                one.text(true));
        assertEquals("Search plan finished: the last research cycle found no new source (1 research cycle in a row"
                + " without a new source); 1 of 2 nodes covered (4 sources from 4 domains, 5 queries run in 2 research"
                + " cycles). Still uncovered: Alpha. Widen the scope, add queries for these nodes yourself, or finish"
                + " Sources with these gaps on record.", one.text());

        assertEquals("1 research cycle in a row without a new source", SearchPlanQueue.stallDetail(1, false));
        assertEquals("2 research cycles in a row without a new source", SearchPlanQueue.stallDetail(2, false));
        assertEquals("1 Zyklus in Folge ohne neue Quelle", SearchPlanQueue.stallDetail(1, true));
        assertEquals("2 Zyklen in Folge ohne neue Quelle", SearchPlanQueue.stallDetail(2, true));
    }

    @Test
    public void thinNodesNameTheirGermanFindingsNeverTheEnglishOnes() {
        Map<String, String> thin = new LinkedHashMap<String, String>();
        thin.put("Alpha", "15 distinct passages, threshold 16");
        thin.put("Beta", "WEAK: 2 of 20 passages (10 %) from the preferred sources, at least 30 % wanted: search"
                + " site:x.example");
        thin.put("Gamma", "THIN: 4 distinct passages from 2 sources");
        Map<String, String> german = new LinkedHashMap<String, String>();
        german.put("Alpha", "15 verschiedene Passagen, Schwelle 16");
        german.put("Beta", "zu wenig aus den bevorzugten Quellen, 10 % (2 von 20 Passagen) statt mindestens 30 %:"
                + " suche site:x.example");
        // Gamma has no German finding: the German line names the node alone, never the English finding
        SearchPlanQueue.Outcome outcome = outcome(SearchPlanQueue.Reason.STAYED_THIN, 5,
                Arrays.asList("Alpha", "Beta", "Gamma"), 4, 22, 74, 66, "", Arrays.asList("Alpha", "Beta"))
                .withThin(thin, german, 3);
        assertEquals("Suchplan beendet: Jedes Thema hat seine Quellen, aber bei 3 Themen blieben die Belege nach 3"
                + " weiteren Zyklen zu dünn: Alpha (15 verschiedene Passagen, Schwelle 16), Beta (zu wenig aus den"
                + " bevorzugten Quellen, 10 % (2 von 20 Passagen) statt mindestens 30 %: suche site:x.example), Gamma."
                + " Der Buchlauf listet seine offenen Fragen auf; /research-book-gaps recherchiert sie gezielt. Der"
                + " Suchplan insgesamt: 74 Quellen aus 66 Domains, 22 Suchen in 4 Zyklen.", outcome.text(true));
        assertGerman(outcome.text(true));
        assertEquals("Search plan finished: every node has its sources, but 3 nodes stayed thin by the evidence"
                + " threshold after 3 further research cycles: Alpha (15 distinct passages, threshold 16), Beta (WEAK:"
                + " 2 of 20 passages (10 %) from the preferred sources, at least 30 % wanted: search site:x.example),"
                + " Gamma (THIN: 4 distinct passages from 2 sources). The book run lists its open questions;"
                + " /research-book-gaps researches them in a targeted way. The search plan in all: 74 sources from 66"
                + " domains, 22 queries run in 4 research cycles.", outcome.text());

        Map<String, String> one = Collections.singletonMap("Alpha", "15 distinct passages, threshold 16");
        SearchPlanQueue.Outcome single = outcome(SearchPlanQueue.Reason.STAYED_THIN, 2,
                Collections.singletonList("Alpha"), 2, 5, 6, 4, "", Collections.singletonList("Alpha"))
                .withThin(one, Collections.singletonMap("Alpha", "15 verschiedene Passagen, Schwelle 16"), 1)
                .withUnsearched(Collections.singletonList("q1"));
        assertEquals("Suchplan beendet: Jedes Thema hat seine Quellen, aber bei 1 Thema blieben die Belege nach 1"
                + " weiteren Zyklus zu dünn: Alpha (15 verschiedene Passagen, Schwelle 16). Der Buchlauf listet seine"
                + " offenen Fragen auf; /research-book-gaps recherchiert sie gezielt. 1 Suche, die beim Lesen der"
                + " Seiten vorgeschlagen wurde, blieb für einen weiteren Zyklus liegen und lief nicht. Der Suchplan"
                + " insgesamt: 6 Quellen aus 4 Domains, 5 Suchen in 2 Zyklen.", single.text(true));
        assertTrue(outcome(SearchPlanQueue.Reason.STAYED_THIN, 2, Collections.singletonList("Alpha"), 1, 2, 6, 4, "",
                none()).withThin(one, one, 0).text(true).contains("blieben die Belege ohne weiteren Zyklus zu dünn"));

        assertEquals("ohne weiteren Zyklus", SearchPlanQueue.Outcome.furtherCycles(0, true));
        assertEquals("nach 1 weiteren Zyklus", SearchPlanQueue.Outcome.furtherCycles(1, true));
        assertEquals("nach 3 weiteren Zyklen", SearchPlanQueue.Outcome.furtherCycles(3, true));
        assertEquals("with no further research cycle", SearchPlanQueue.Outcome.furtherCycles(0));
        assertEquals("after 1 further research cycle", SearchPlanQueue.Outcome.furtherCycles(1));
        assertEquals("after 3 further research cycles", SearchPlanQueue.Outcome.furtherCycles(3, false));
    }

    @Test
    public void anUnavailablePlannerAndTheSafetyCapSayWhyInGerman() {
        SearchPlanQueue.Outcome unavailable = outcome(SearchPlanQueue.Reason.PLANNER_UNAVAILABLE, 1,
                Collections.singletonList("Alpha"), 1, 1, 0, 0, "", none());
        assertEquals("Suchplan angehalten: Der Suchplaner hat für Zyklus 2 keine neuen Suchen geschrieben (Modell"
                + " nicht erreichbar oder keine brauchbare Antwort); 0 von 1 Thema abgedeckt (0 Quellen aus 0 Domains,"
                + " 1 Suche in 1 Zyklus). Noch nicht abgedeckt: Alpha. Starte den Suchplan für einen neuen Versuch"
                + " erneut, füge selbst Suchen zu diesen Themen hinzu" + GAPS, unavailable.text(true));

        SearchPlanQueue.Outcome budget = outcome(SearchPlanQueue.Reason.BUDGET, 4, Collections.singletonList("Delta"),
                20, 80, 40, 30, "", none());
        assertEquals("Suchplan von der Sicherheitsgrenze der Zyklen angehalten, nicht weil die Recherche erschöpft"
                + " ist: 3 von 4 Themen abgedeckt (40 Quellen aus 30 Domains, 80 Suchen in 20 Zyklen). Noch nicht"
                + " abgedeckt: Delta. Füge Suchen zu diesen Themen hinzu, erhöhe die Sicherheitsgrenze „cycle cap“"
                + " und starte den Suchplan erneut" + GAPS, budget.text(true));
        assertEquals("the setting the Search tab shows", "cycle cap", SearchPlanQueue.CYCLE_CAP_SETTING);
    }

    // ---- the planner's failures ------------------------------------------------------------------------

    @Test
    public void eachKindOfPlannerFailureHasItsGermanPhrase() {
        PlannerFailures context = PlannerFailures.of(result(failure("a", CONTEXT_NOTE,
                ConceptQueryPlan.FAILURE_CONTEXT)));
        assertTrue(context.detail().startsWith(SearchPlanQueue.PLANNER_CONTEXT_ONLY));
        assertEquals("die Anfrage des Suchplaners passte bei 1 von 1 Thema nicht in den Kontext des Modells",
                context.detail(true));

        PlannerFailures call = PlannerFailures.of(result(failure("a", TIMEOUT_NOTE, ConceptQueryPlan.FAILURE_CALL)));
        assertEquals("the planner's calls failed for 1 of 1 node (first: " + TIMEOUT_NOTE + ")", call.detail());
        assertEquals("der Modellaufruf des Suchplaners scheiterte bei 1 von 1 Thema (Zeitüberschreitung)",
                call.detail(true));
        PlannerFailures calls = PlannerFailures.of(result(failure("a", TIMEOUT_NOTE, ConceptQueryPlan.FAILURE_CALL),
                failure("b", "model call failed (PROVIDER_FAILURE), base query only: HTTP 503",
                        ConceptQueryPlan.FAILURE_CALL),
                failure("c", TIMEOUT_NOTE, ConceptQueryPlan.FAILURE_CALL)));
        assertEquals("die Modellaufrufe des Suchplaners scheiterten bei 3 von 3 Themen (Zeitüberschreitung,"
                + " Fehler beim Modellanbieter)", calls.detail(true));
        assertEquals("a call without a status keeps the phrase alone",
                "der Modellaufruf des Suchplaners scheiterte bei 1 von 2 Themen",
                PlannerFailures.of(result(failure("a", "", ConceptQueryPlan.FAILURE_CALL), answered("b")))
                        .detail(true));

        PlannerFailures invalid = PlannerFailures.of(result(failure("a",
                "invalid planner answer, base query only: the answer is not valid JSON",
                ConceptQueryPlan.FAILURE_INVALID)));
        assertEquals("der Suchplaner gab bei 1 von 1 Thema keine brauchbare Antwort", invalid.detail(true));

        PlannerFailures error = PlannerFailures.of(result(failure("a",
                "planner failed, base query only: java.lang.IllegalStateException: boom",
                ConceptQueryPlan.FAILURE_ERROR), failure("b", "", "unknown-kind")));
        assertEquals("an unknown kind counts as an error",
                "der Suchplaner scheiterte bei 2 von 2 Themen an einem unerwarteten Fehler", error.detail(true));

        PlannerFailures stopped = PlannerFailures.of(result(
                failure("a", "model call failed (CANCELLED), base query only: stopped",
                        ConceptQueryPlan.FAILURE_STOPPED),
                failure("b", "planning stopped, base query only", ConceptQueryPlan.FAILURE_STOPPED)));
        assertEquals("planning was stopped for 2 of 2 nodes (first: model call failed (CANCELLED), base query only:"
                + " stopped)", stopped.detail());
        assertEquals("die Planung wurde bei 2 von 2 Themen angehalten", stopped.detail(true));

        PlannerFailures mixed = PlannerFailures.of(result(
                failure("a", "model call failed (PROVIDER_FAILURE), base query only: HTTP 503",
                        ConceptQueryPlan.FAILURE_CALL),
                failure("b", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT),
                failure("c", "planning stopped, base query only", ConceptQueryPlan.FAILURE_STOPPED),
                failure("d", "planning stopped, base query only", ConceptQueryPlan.FAILURE_STOPPED),
                failure("e", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT),
                failure("f", "invalid planner answer, base query only: no JSON", ConceptQueryPlan.FAILURE_INVALID),
                failure("g", "planner failed, base query only: java.lang.NullPointerException",
                        ConceptQueryPlan.FAILURE_ERROR)));
        assertEquals("the planner's calls failed (2 of them did not fit the model's context, 2 of them were stopped)"
                + " for 7 of 7 nodes (first: model call failed (PROVIDER_FAILURE), base query only: HTTP 503)",
                mixed.detail());
        assertEquals("die Aufrufe des Suchplaners scheiterten bei 7 von 7 Themen (2 davon passten nicht in den"
                + " Kontext des Modells; 1 davon scheiterte am Modellaufruf: Fehler beim Modellanbieter; 1 davon ergab"
                + " keine brauchbare Antwort; 1 davon scheiterte an einem unerwarteten Fehler; 2 davon wurden"
                + " angehalten)", mixed.detail(true));
        PlannerFailures pair = PlannerFailures.of(result(failure("a", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT),
                failure("b", "planning stopped, base query only", ConceptQueryPlan.FAILURE_STOPPED)));
        assertEquals("die Aufrufe des Suchplaners scheiterten bei 2 von 2 Themen (1 davon passte nicht in den Kontext"
                + " des Modells; 1 davon wurde angehalten)", pair.detail(true));

        for (PlannerFailures failures : Arrays.asList(context, call, calls, invalid, error, stopped, mixed, pair)) {
            assertGerman(failures.detail(true));
        }
        assertEquals("", PlannerFailures.of(null).detail(true));
        assertEquals("", PlannerFailures.of(result(answered("a"))).detail(true));
    }

    /**
     * Re-check of A24: a failed planner call's model status was named as the runtime's token ("Status TIMEOUT"). Each
     * status the runtime gives a failed call has its German words; one this build does not know is left out.
     */
    @Test
    public void everyModelStatusOfAFailedCallIsNamedInGerman() {
        Map<String, String> german = new LinkedHashMap<String, String>();
        german.put("TIMEOUT", "Zeitüberschreitung");
        german.put("PROVIDER_FAILURE", "Fehler beim Modellanbieter");
        german.put("INVALID_RESPONSE", "ungültige Antwort des Modells");
        for (com.aresstack.askai.research.runtime.team.MainModelChatResult.Status status
                : com.aresstack.askai.research.runtime.team.MainModelChatResult.Status.values()) {
            if (status != com.aresstack.askai.research.runtime.team.MainModelChatResult.Status.OK) {
                assertEquals(status.name(), german.get(status.name()), SearchPlanQueue.callStatusGerman(status.name()));
                PlannerFailures failures = PlannerFailures.of(result(failure("a", "model call failed (" + status
                        + "), base query only: main-model call failed", ConceptQueryPlan.FAILURE_CALL)));
                assertEquals("der Modellaufruf des Suchplaners scheiterte bei 1 von 1 Thema (" + german.get(
                        status.name()) + ")", failures.detail(true));
                assertGerman(failures.detail(true));
            }
        }
        assertNull(SearchPlanQueue.callStatusGerman("SOME_NEW_STATUS"));
        assertEquals("an unknown status is left out", "der Modellaufruf des Suchplaners scheiterte bei 1 von 1 Thema",
                PlannerFailures.of(result(failure("a", "model call failed (SOME_NEW_STATUS), base query only: x",
                        ConceptQueryPlan.FAILURE_CALL))).detail(true));
    }

    @Test
    public void eachPlannerFailureHasItsGermanRemedyChosenFromTheEnglishDetail() {
        PlannerFailures context = PlannerFailures.of(result(failure("a", CONTEXT_NOTE,
                ConceptQueryPlan.FAILURE_CONTEXT)));
        SearchPlanQueue.Outcome contextOnly = plannerFailed(context, 1, Collections.singletonList("Alpha"));
        assertEquals("Suchplan angehalten: Der Suchplaner hat für Zyklus 2 keine neuen Suchen geschrieben, denn die"
                + " Anfrage des Suchplaners passte bei 1 von 1 Thema nicht in den Kontext des Modells; 0 von 1 Thema"
                + " abgedeckt (0 Quellen aus 0 Domains, 1 Suche in 1 Zyklus). Noch nicht abgedeckt: Alpha. Ein Modell"
                + " mit größerem Kontext für den Suchplaner hilft; sonst füge selbst Suchen zu diesen Themen hinzu"
                + GAPS, contextOnly.text(true));
        assertEquals("Search plan stopped: the planner wrote no new queries for research cycle 2 because the planner's"
                + " request did not fit the model's context for 1 of 1 node (first: " + CONTEXT_NOTE + "); 0 of 1"
                + " nodes covered (0 sources from 0 domains, 1 query run in 1 research cycle). Still uncovered: Alpha."
                + " A model with a larger context for the search planner helps; otherwise add queries for these nodes"
                + " yourself, or finish Sources with these gaps on record.", contextOnly.text());

        PlannerFailures mixed = PlannerFailures.of(result(
                failure("a", "invalid planner answer, base query only: no JSON", ConceptQueryPlan.FAILURE_INVALID),
                failure("b", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT)));
        SearchPlanQueue.Outcome both = plannerFailed(mixed, 2, Arrays.asList("Alpha", "Beta"));
        assertTrue(both.text(true), both.text(true).contains(", denn die Aufrufe des Suchplaners scheiterten bei 2"
                + " von 2 Themen (1 davon passte nicht in den Kontext des Modells; 1 davon ergab keine brauchbare"
                + " Antwort); 0 von 2 Themen abgedeckt (0 Quellen aus 0 Domains, 1 Suche in 1 Zyklus). Noch nicht"
                + " abgedeckt: Alpha, Beta."));
        assertTrue(both.text(true), both.text(true).endsWith(" Ein Modell mit größerem Kontext für den Suchplaner"
                + " hilft, wo seine Anfrage nicht passte; starte den Suchplan erneut, um die übrigen noch einmal zu"
                + " versuchen, füge selbst Suchen zu diesen Themen hinzu" + GAPS));
        assertTrue(both.text(), both.text().endsWith(" A model with a larger context for the search planner helps"
                + " where its request did not fit; run the search plan again to retry the others, add queries for"
                + " these nodes yourself, or finish Sources with these gaps on record."));

        PlannerFailures timeout = PlannerFailures.of(result(failure("a", TIMEOUT_NOTE,
                ConceptQueryPlan.FAILURE_CALL)));
        SearchPlanQueue.Outcome other = plannerFailed(timeout, 1, Collections.singletonList("Alpha"));
        assertEquals("Suchplan angehalten: Der Suchplaner hat für Zyklus 2 keine neuen Suchen geschrieben, denn der"
                + " Modellaufruf des Suchplaners scheiterte bei 1 von 1 Thema (Zeitüberschreitung); 0 von 1 Thema"
                + " abgedeckt (0 Quellen aus 0 Domains, 1 Suche in 1 Zyklus). Noch nicht abgedeckt: Alpha. Starte den"
                + " Suchplan für einen neuen Versuch erneut, füge selbst Suchen zu diesen Themen hinzu" + GAPS,
                other.text(true));
        assertTrue(other.text(), other.text().endsWith(" Run the search plan again to retry, add queries for these"
                + " nodes yourself, or finish Sources with these gaps on record."));

        // the remedy reads the English detail, never the German words
        SearchPlanQueue.Outcome odd = outcome(SearchPlanQueue.Reason.PLANNER_FAILED, 1,
                Collections.singletonList("Alpha"), 1, 1, 0, 0, context.detail(), none())
                .withGermanDetail("die Planung wurde bei 1 von 1 Thema angehalten");
        assertTrue(odd.text(true), odd.text(true).endsWith(" Ein Modell mit größerem Kontext für den Suchplaner"
                + " hilft; sonst füge selbst Suchen zu diesen Themen hinzu" + GAPS));
        SearchPlanQueue.Outcome bare = outcome(SearchPlanQueue.Reason.PLANNER_FAILED, 1,
                Collections.singletonList("Alpha"), 1, 1, 0, 0, "", none());
        assertTrue(bare.text(true), bare.text(true).startsWith("Suchplan angehalten: Der Suchplaner hat für Zyklus 2"
                + " keine neuen Suchen geschrieben, denn seine Modellaufrufe scheiterten bei jedem Thema; 0 von 1 Thema"
                + " abgedeckt"));
    }

    /**
     * Review of A24: an unusable answer whose repair did not fit the model's context gets the remedy of a larger
     * context, so its German detail names that cause too, in singular and plural and among other kinds; the German
     * detail names the context exactly when the English one does, whose marker chooses the remedy.
     */
    @Test
    public void aRepairThatDidNotFitNamesTheContextLikeItsRemedy() {
        PlannerFailures one = PlannerFailures.of(result(failure("a", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID)));
        assertTrue(one.detail().contains(SearchPlanQueue.PLANNER_CONTEXT_CAUSE));
        assertEquals("der Suchplaner gab bei 1 von 1 Thema keine brauchbare Antwort, und die Nachbesserung passte"
                + CONTEXT_DE, one.detail(true));
        assertEquals("der Suchplaner gab bei 2 von 3 Themen keine brauchbare Antwort, und die Nachbesserungen passten"
                + CONTEXT_DE, PlannerFailures.of(result(failure("a", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID),
                answered("b"), failure("c", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID))).detail(true));
        assertEquals("der Suchplaner gab bei 3 von 3 Themen keine brauchbare Antwort, bei 1 von ihnen passte die"
                + " Nachbesserung" + CONTEXT_DE, PlannerFailures.of(result(
                failure("a", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID),
                failure("b", INVALID_NOTE, ConceptQueryPlan.FAILURE_INVALID),
                failure("c", INVALID_NOTE, ConceptQueryPlan.FAILURE_INVALID))).detail(true));
        assertEquals("der Suchplaner gab bei 3 von 3 Themen keine brauchbare Antwort, bei 2 von ihnen passten die"
                + " Nachbesserungen" + CONTEXT_DE, PlannerFailures.of(result(
                failure("a", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID),
                failure("b", INVALID_NOTE, ConceptQueryPlan.FAILURE_INVALID),
                failure("c", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID))).detail(true));
        PlannerFailures mixed = PlannerFailures.of(result(failure("a", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID),
                failure("b", TIMEOUT_NOTE, ConceptQueryPlan.FAILURE_CALL)));
        assertEquals("die Aufrufe des Suchplaners scheiterten bei 2 von 2 Themen (1 davon scheiterte am Modellaufruf:"
                + " Zeitüberschreitung; 1 davon ergab keine brauchbare Antwort, und die Nachbesserung passte"
                + CONTEXT_DE + ")", mixed.detail(true));
        PlannerFailures withContext = PlannerFailures.of(result(
                failure("a", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT),
                failure("b", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID),
                failure("c", INVALID_NOTE, ConceptQueryPlan.FAILURE_INVALID)));
        assertEquals("die Aufrufe des Suchplaners scheiterten bei 3 von 3 Themen (1 davon passte" + CONTEXT_DE + "; 2"
                + " davon ergaben keine brauchbare Antwort, bei 1 von ihnen passte die Nachbesserung" + CONTEXT_DE
                + ")", withContext.detail(true));
        // a stop that came when a request did not fit: the planner keeps the note and counts the node stopped
        PlannerFailures stoppedAfter = PlannerFailures.of(result(failure("a", REPAIR_NOTE,
                ConceptQueryPlan.FAILURE_STOPPED)));
        assertEquals("a stop after the repair did not fit",
                "die Planung wurde bei 1 von 1 Thema angehalten, und die Anfrage passte" + CONTEXT_DE,
                stoppedAfter.detail(true));
        PlannerFailures someStopped = PlannerFailures.of(result(failure("a", CONTEXT_NOTE,
                ConceptQueryPlan.FAILURE_STOPPED), failure("b", STOPPED_NOTE, ConceptQueryPlan.FAILURE_STOPPED)));
        assertEquals("die Planung wurde bei 2 von 2 Themen angehalten, bei 1 von ihnen passte die Anfrage"
                + CONTEXT_DE, someStopped.detail(true));
        // calls the model port refused, too large for the bound model
        PlannerFailures callsAfter = PlannerFailures.of(result(
                failure("a", CALL_CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CALL),
                failure("b", CALL_CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CALL)));
        assertTrue(callsAfter.detail().contains(SearchPlanQueue.PLANNER_CONTEXT_CAUSE));
        assertEquals("die Modellaufrufe des Suchplaners scheiterten bei 2 von 2 Themen (Fehler beim Modellanbieter),"
                + " und die Anfragen passten" + CONTEXT_DE, callsAfter.detail(true));
        PlannerFailures callAmongOthers = PlannerFailures.of(result(
                failure("a", CALL_CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CALL),
                failure("b", INVALID_NOTE, ConceptQueryPlan.FAILURE_INVALID)));
        assertEquals("die Aufrufe des Suchplaners scheiterten bei 2 von 2 Themen (1 davon scheiterte am Modellaufruf:"
                + " Fehler beim Modellanbieter, und die Anfrage passte" + CONTEXT_DE + "; 1 davon ergab keine"
                + " brauchbare Antwort)", callAmongOthers.detail(true));

        // review of A24: among several kinds a further request that did not fit is said of its own kind, never as
        // a clause behind the list that reads like the requests counted as not fitting
        PlannerFailures contextAndStop = PlannerFailures.of(result(
                failure("a", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT),
                failure("b", REPAIR_NOTE, ConceptQueryPlan.FAILURE_STOPPED)));
        assertEquals("die Aufrufe des Suchplaners scheiterten bei 2 von 2 Themen (1 davon passte" + CONTEXT_DE
                + "; 1 davon wurde angehalten, und die Anfrage passte" + CONTEXT_DE + ")",
                contextAndStop.detail(true));
        PlannerFailures contextAndStops = PlannerFailures.of(result(
                failure("a", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT),
                failure("b", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_STOPPED),
                failure("c", REPAIR_NOTE, ConceptQueryPlan.FAILURE_STOPPED),
                failure("d", STOPPED_NOTE, ConceptQueryPlan.FAILURE_STOPPED)));
        assertEquals("die Aufrufe des Suchplaners scheiterten bei 4 von 4 Themen (1 davon passte" + CONTEXT_DE
                + "; 3 davon wurden angehalten, bei 2 von ihnen passten die Anfragen" + CONTEXT_DE + ")",
                contextAndStops.detail(true));

        // the English detail names the context only in its first note: a later node's repair is not named in German
        PlannerFailures later = PlannerFailures.of(result(failure("a", TIMEOUT_NOTE, ConceptQueryPlan.FAILURE_CALL),
                failure("b", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID)));
        assertFalse(later.detail().contains(SearchPlanQueue.PLANNER_CONTEXT_CAUSE));
        assertEquals("die Aufrufe des Suchplaners scheiterten bei 2 von 2 Themen (1 davon scheiterte am Modellaufruf:"
                + " Zeitüberschreitung; 1 davon ergab keine brauchbare Antwort)", later.detail(true));
        StringBuilder longAnswer = new StringBuilder("invalid planner answer, base query only: the answer is ");
        while (longAnswer.length() < 320) {
            longAnswer.append("not valid ");
        }
        PlannerFailures cut = PlannerFailures.of(result(failure("a", longAnswer + "; the repair was not sent, it does"
                + " not fit the model's context: too large", ConceptQueryPlan.FAILURE_INVALID)));
        assertFalse("the note is cut before its cause", cut.detail().contains(SearchPlanQueue.PLANNER_CONTEXT_CAUSE));
        assertEquals("der Suchplaner gab bei 1 von 1 Thema keine brauchbare Antwort", cut.detail(true));

        for (PlannerFailures failures : Arrays.asList(one, mixed, withContext, stoppedAfter, someStopped, callsAfter,
                callAmongOthers, contextAndStop, contextAndStops, later, cut,
                PlannerFailures.of(result(failure("a", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT))),
                PlannerFailures.of(result(failure("a", INVALID_NOTE, ConceptQueryPlan.FAILURE_INVALID))))) {
            assertEquals(failures.detail(true), failures.detail().contains(SearchPlanQueue.PLANNER_CONTEXT_CAUSE),
                    failures.detail(true).contains("Kontext des Modells"));
            assertGerman(failures.detail(true));
        }

        // the remedy of the larger context comes with its cause in both languages
        SearchPlanQueue.Outcome outcome = plannerFailed(one, 1, Collections.singletonList("Alpha"));
        assertEquals("Suchplan angehalten: Der Suchplaner hat für Zyklus 2 keine neuen Suchen geschrieben, denn der"
                + " Suchplaner gab bei 1 von 1 Thema keine brauchbare Antwort, und die Nachbesserung passte nicht in"
                + " den Kontext des Modells; 0 von 1 Thema abgedeckt (0 Quellen aus 0 Domains, 1 Suche in 1 Zyklus)."
                + " Noch nicht abgedeckt: Alpha. Ein Modell mit größerem Kontext für den Suchplaner hilft, wo seine"
                + " Anfrage nicht passte; starte den Suchplan erneut, um die übrigen noch einmal zu versuchen, füge"
                + " selbst Suchen zu diesen Themen hinzu" + GAPS, outcome.text(true));
    }

    // ---- every finding of a thin node ------------------------------------------------------------------

    /** The findings as the check writes them ({@link EvidenceGaps#of}), each with its German form for the end line. */
    @Test
    public void everyFindingTheCheckWritesHasItsGermanForm() {
        CoverageQuality both = new CoverageQuality(16, 0.5, Arrays.asList("dguv.de", ".bund.de"));
        Map<String, Integer> vendor = Collections.singletonMap("vendor.example", 10);
        Map<String, Integer> mostlyVendor = new LinkedHashMap<String, Integer>();
        mostlyVendor.put("vendor.example", 18);
        mostlyVendor.put("dguv.de", 2);
        EvidenceGaps.Gaps gaps = EvidenceGaps.of(PlanQueueHarness.analysis("snap",
                        node("weak-both", EvidenceGaps.Status.OK, 20, 15, 8, 8, vendor),
                        node("weak-share", EvidenceGaps.Status.OK, 20, 18, 8, 8, mostlyVendor),
                        node("weak-bar", EvidenceGaps.Status.OK, 20, 15, 8, 8,
                                Collections.singletonMap("dguv.de", 10)),
                        node("weak-one", EvidenceGaps.Status.OK, 1, 1, 1, 1, Collections.singletonMap("x.example", 1)),
                        node("thin", EvidenceGaps.Status.THIN, 6, 4, 2, 2, none2()),
                        node("thin-one", EvidenceGaps.Status.THIN, 1, 1, 1, 1, none2()),
                        node("unconfirmed", EvidenceGaps.Status.UNCONFIRMED, 8, 6, 2, 1, none2()),
                        node("unconfirmed-no-domains", EvidenceGaps.Status.UNCONFIRMED, 8, 6, 3, 0, none2()),
                        node("redundant", EvidenceGaps.Status.REDUNDANT, 20, 4, 9, 3, none2()),
                        node("one-sided", EvidenceGaps.Status.ONE_SIDED, 20, 18, 6, 4, none2()),
                        node("missing", EvidenceGaps.Status.MISSING, 0, 0, 0, 0, none2())),
                Arrays.asList("weak-both", "weak-share", "weak-bar", "weak-one", "thin", "thin-one", "unconfirmed",
                        "unconfirmed-no-domains", "redundant", "one-sided", "missing"),
                Collections.<SearchPlanEntry>emptyList(), Collections.<String>emptyList(), 3, 3, both);

        // the English findings as they were (the end line and the gate keep them in an English session)
        assertEquals("WEAK: only 15 distinct passages, the plan researches a node until 16; 0 of 10 passages (0 %)"
                + " from the preferred sources, at least 50 % wanted: search site:dguv.de, *.bund.de",
                SearchPlanQueue.thinDetail(gaps, "weak-both", both));
        assertEquals("WEAK: 2 of 20 passages (10 %) from the preferred sources, at least 50 % wanted: search"
                + " site:dguv.de, *.bund.de", SearchPlanQueue.thinDetail(gaps, "weak-share", both));
        assertEquals("15 distinct passages, threshold 16", SearchPlanQueue.thinDetail(gaps, "weak-bar", both));
        assertEquals("THIN: 4 distinct passages from 2 sources", SearchPlanQueue.thinDetail(gaps, "thin", both));
        assertEquals("UNCONFIRMED: 6 distinct passages but only from 2 sources on 1 domains: find other publishers"
                + " that confirm it", SearchPlanQueue.thinDetail(gaps, "unconfirmed", both));
        assertEquals("REDUNDANT: 20 passages but only 4 distinct, from 9 sources",
                SearchPlanQueue.thinDetail(gaps, "redundant", both));

        // each in German, the publishers to search as written
        Map<String, String> german = new LinkedHashMap<String, String>();
        german.put("weak-both", "15 verschiedene Passagen, Schwelle 16; zu wenig aus den bevorzugten Quellen, 0 % (0"
                + " von 10 Passagen) statt mindestens 50 %: suche site:dguv.de, *.bund.de");
        german.put("weak-share", "zu wenig aus den bevorzugten Quellen, 10 % (2 von 20 Passagen) statt mindestens"
                + " 50 %: suche site:dguv.de, *.bund.de");
        german.put("weak-bar", "15 verschiedene Passagen, Schwelle 16");
        german.put("weak-one", "1 verschiedene Passage, Schwelle 16; zu wenig aus den bevorzugten Quellen, 0 % (0 von"
                + " 1 Passage) statt mindestens 50 %: suche site:dguv.de, *.bund.de");
        german.put("thin", "4 verschiedene Passagen aus 2 Quellen");
        german.put("thin-one", "1 verschiedene Passage aus 1 Quelle");
        german.put("unconfirmed", "6 verschiedene Passagen, aber nur aus 2 Quellen auf 1 Domain: suche weitere"
                + " Herausgeber, die es bestätigen");
        german.put("unconfirmed-no-domains", "6 verschiedene Passagen, aber nur aus 3 Quellen: suche weitere"
                + " Herausgeber, die es bestätigen");
        german.put("redundant", "viel Wiederholung: 20 Passagen, aber nur 4 verschiedene, aus 9 Quellen");
        german.put("one-sided", "nur ein Teil des Themas belegt: suche die Teilthemen, die noch fehlen");
        german.put("missing", "noch keine Passagen");
        for (Map.Entry<String, String> node : german.entrySet()) {
            String found = SearchPlanQueue.thinDetailGerman(gaps, node.getKey(), both);
            assertEquals(node.getKey(), node.getValue(), found);
            assertGerman(found.replace("site:dguv.de, *.bund.de", ""));
        }

        // the share of the sources, read without an analysis (the source counts)
        String ofSources = new CoverageQuality(0, 0.3, Collections.singletonList("dguv.de"))
                .weaknessOfSources(Arrays.asList("a.example", "b.example", "dguv.de", "c.example", "d.example"));
        assertEquals("1 of 5 sources (20 %) from the preferred sources, at least 30 % wanted: search site:dguv.de",
                ofSources);
        EvidenceGaps.Gaps counted = gaps("n", "WEAK: " + ofSources);
        assertEquals("zu wenig aus den bevorzugten Quellen, 20 % (1 von 5 Quellen) statt mindestens 30 %: suche"
                + " site:dguv.de", SearchPlanQueue.thinDetailGerman(counted, "n", CoverageQuality.OFF));
        assertEquals("zu wenig aus den bevorzugten Quellen, 0 % (0 von 1 Quelle) statt mindestens 30 %: suche"
                + " site:dguv.de", CoverageQuality.preferredShareGerman("WEAK: " + new CoverageQuality(0, 0.3,
                Collections.singletonList("dguv.de")).weaknessOfSources(Collections.singletonList("a.example"))));
        assertNull(CoverageQuality.preferredShareGerman("WEAK: only 15 distinct passages, the plan researches a"
                + " node until 16"));

        assertEquals(20, EvidenceGaps.redundantPassages("REDUNDANT: 20 passages but only 4 distinct, from 9 sources"));
        assertEquals(-1, EvidenceGaps.redundantPassages("THIN: 4 distinct passages from 2 sources"));
    }

    // ---- the queries the search hygiene turned away --------------------------------------------------------

    /**
     * Review of A24: when the plan ends with no new admissible query, the session names the queries the hygiene turned
     * away. In a German session each reason is German (the hygiene's and the nearness of the old similarity rule),
     * the queries, the earlier search, the blacklist entry and the exclusion as written in German quotes; the English
     * line stays as it was.
     */
    @Test
    public void theHygienesRejectedQueriesAreNamedInGermanAndTheEnglishLineStays() {
        TypedBlacklist blacklist = TypedBlacklist.of(Collections.singletonList("Betriebsrat"));
        Map<String, String> rejected = new LinkedHashMap<String, String>();
        rejected.put("Alpha Grundlagen Normen", SearchHygiene.check("Alpha Grundlagen Normen",
                Collections.singletonList("Normen Alpha Grundlagen"), null).text());
        rejected.put("Alpha Betriebsrat Pflichten", SearchHygiene.check("Alpha Betriebsrat Pflichten",
                Collections.<String>emptyList(), blacklist).text());
        rejected.put("ab", SearchHygiene.check("ab", null, null).text());
        rejected.put("site:baua.de", SearchHygiene.check("site:baua.de", null, null).text());
        rejected.put("Betriebsrat", SearchHygiene.NO_WORD_BESIDES_BLACKLIST);
        rejected.put("Alpha Spiele", "outside scope (nearest exclusion: Video games)");
        rejected.put("Alpha Kochen", "outside the Weidezaun: near no concept node of the mind map");
        rejected.put("Alpha Wetter", "scope check unavailable (embedder offline)");
        assertEquals("Suchplan: 8 Suchen von der Suchhygiene abgelehnt (Wiederholung, Sperrliste oder Form):"
                + "\n- „Alpha Grundlagen Normen“: wiederholt die Suche „Normen Alpha Grundlagen“"
                + "\n- „Alpha Betriebsrat Pflichten“: Sperrliste „Betriebsrat“"
                + "\n- „ab“: kürzer als 3 Zeichen"
                + "\n- „site:baua.de“: kein Suchwort"
                + "\n- „Betriebsrat“: kein Suchwort außer Begriffen der Sperrliste"
                + "\n- „Alpha Spiele“: außerhalb des Scopes (nächster Ausschluss: „Video games“)"
                + "\n- „Alpha Kochen“: außerhalb des Weidezauns: keinem Thema der Mindmap nahe"
                + "\n- „Alpha Wetter“: Prüfung gegen den Scope nicht verfügbar",
                ResearchAgentSessionGateAccess.planRejectedLine(rejected, true));
        assertEquals("Search plan: 8 queries rejected by the search hygiene (repeat, blacklist or form):"
                + "\n- \"Alpha Grundlagen Normen\": repeats the search \"Normen Alpha Grundlagen\""
                + "\n- \"Alpha Betriebsrat Pflichten\": blacklist \"Betriebsrat\""
                + "\n- \"ab\": shorter than 3 characters"
                + "\n- \"site:baua.de\": no search word"
                + "\n- \"Betriebsrat\": no search word besides blacklist terms"
                + "\n- \"Alpha Spiele\": outside scope (nearest exclusion: Video games)"
                + "\n- \"Alpha Kochen\": outside the Weidezaun: near no concept node of the mind map"
                + "\n- \"Alpha Wetter\": scope check unavailable (embedder offline)",
                ResearchAgentSessionGateAccess.planRejectedLine(rejected, false));
        Map<String, String> one = Collections.singletonMap("Alpha Grundlagen", "another reason");
        assertEquals("Suchplan: 1 Suche von der Suchhygiene abgelehnt (Wiederholung, Sperrliste oder Form):\n-"
                + " „Alpha Grundlagen“: another reason", ResearchAgentSessionGateAccess.planRejectedLine(one, true));
        assertEquals("Search plan: 1 query rejected by the search hygiene (repeat, blacklist or form):\n- \"Alpha"
                + " Grundlagen\": another reason", ResearchAgentSessionGateAccess.planRejectedLine(one, false));
    }

    /**
     * The bubble's line of a failed search, from the event the mapper makes of the runtime's wire line: the mapper's
     * German sentence in German, never the bare token; the token in English.
     */
    @Test
    public void theBubbleNamesAFailedSearchInGerman() {
        com.aresstack.askai.research.backend.ResearchBackendEvent mapped = ResearchAgentEventMapper.mapMessage("p1",
                com.aresstack.askai.research.runtime.loop.ResearchRunWire.manualSearchFailed("R1", "RERANKER_TIMEOUT"))
                .build();
        assertEquals("Websuche technisch fehlgeschlagen. Bitte erneut versuchen.",
                ResearchAgentSessionGateAccess.planActivityLine(mapped, true));
        assertEquals("Search failed: RERANKER_TIMEOUT", ResearchAgentSessionGateAccess.planActivityLine(mapped, false));
        com.aresstack.askai.research.backend.ResearchBackendEvent unknown = ResearchAgentEventMapper.mapMessage("p1",
                com.aresstack.askai.research.runtime.loop.ResearchRunWire.manualSearchFailed("R1", "")).build();
        assertEquals("Websuche fehlgeschlagen.", ResearchAgentSessionGateAccess.planActivityLine(unknown, true));
        assertEquals("Search failed: UNKNOWN", ResearchAgentSessionGateAccess.planActivityLine(unknown, false));
        // a page worker's search the runtime dropped because its page was not useful
        assertEquals("die Seite war nicht brauchbar", ResearchAgentSessionGateAccess.teamRejectionGerman(
                com.aresstack.askai.research.runtime.acquire.WebSearchApplicationService.PAGE_NOT_USEFUL));
        assertEquals("the page was not useful",
                com.aresstack.askai.research.runtime.acquire.WebSearchApplicationService.PAGE_NOT_USEFUL);
        assertEquals("another reason", ResearchAgentSessionGateAccess.teamRejectionGerman("another reason"));
    }

    // ---- the English line stays ------------------------------------------------------------------------

    @Test
    public void theGermanLineDiffersForEveryReasonAndTheEnglishLineAndTheReportStay() {
        PlannerFailures context = PlannerFailures.of(result(failure("a", CONTEXT_NOTE,
                ConceptQueryPlan.FAILURE_CONTEXT)));
        for (SearchPlanQueue.Reason reason : SearchPlanQueue.Reason.values()) {
            SearchPlanQueue.Outcome english = outcome(reason, 2, Arrays.asList("Alpha", "Beta"), 2, 5, 3, 2,
                    context.detail(), Collections.singletonList("Beta"))
                    .withThin(Collections.singletonMap("Beta", "15 distinct passages, threshold 16"),
                            Collections.singletonMap("Beta", "15 verschiedene Passagen, Schwelle 16"), 2)
                    .withUnsearched(Collections.singletonList("q1"));
            SearchPlanQueue.Outcome german = english.withGermanDetail(context.detail(true));
            assertEquals(reason.name(), english.text(), english.text(false));
            assertEquals(reason.name(), english.text(), german.text());
            assertEquals(reason.name(), english.report(), german.report());
            assertTrue(reason.name(), german.report().contains(english.text()));
            assertFalse(reason.name(), german.report().contains(german.text(true)));
            assertFalse(reason.name(), german.text(true).equals(german.text()));
            assertGerman(german.text(true));
        }
    }

    /** An English session keeps the English end lines, word for word but for the stall of one cycle and the cap. */
    @Test
    public void anEnglishSessionKeepsTheEnglishLines() {
        assertEquals("Search plan finished: all 5 nodes are covered (72 sources from 66 domains, 19 queries run in 3"
                + " research cycles). Finish Sources when you are ready.", outcome(SearchPlanQueue.Reason.COVERED, 5,
                none(), 3, 19, 72, 66, "", none()).text(false));
        assertEquals("Search plan finished: all 1 node is covered (1 source from 1 domain, 1 query run in 1 research"
                + " cycle). Finish Sources when you are ready.", outcome(SearchPlanQueue.Reason.COVERED, 1, none(), 1,
                1, 1, 1, "", none()).text(false));
        assertEquals("Search plan stopped: the source limit of the Sources phase is reached (12 sources from 7"
                + " domains, 8 queries run in 2 research cycles); 1 of 3 nodes covered. Still uncovered: Beta, Gamma"
                + " (weak evidence). Raise \"Sources for the Sources phase\" and run the plan again, or finish Sources"
                + " with these gaps on record.", outcome(SearchPlanQueue.Reason.PHASE_CAP, 3,
                Arrays.asList("Beta", "Gamma"), 2, 8, 12, 7, "", Collections.singletonList("Gamma")).text(false));
        assertEquals("Search plan paused: 3 planned searches in a row failed before any page was searched (last: HTTP"
                + " 429 from the engine); 0 of 2 nodes covered (0 sources from 0 domains, 3 queries run in 1 research"
                + " cycle). Still uncovered: Alpha, Beta. The remaining queries stay pending: check the search engine"
                + " (a blocked engine needs a pause or a fallback engine in the browser settings), then run the plan"
                + " again, or finish Sources with these gaps on record.", outcome(SearchPlanQueue.Reason.SEARCH_FAILED,
                2, Arrays.asList("Alpha", "Beta"), 1, 3, 0, 0, "HTTP 429 from the engine", none()).text(false));
        PlannerFailures failures = PlannerFailures.of(result(failure("a", TIMEOUT_NOTE, ConceptQueryPlan.FAILURE_CALL),
                answered("b")));
        assertEquals("Search plan finished: no admissible new query is left (every new query was already searched or"
                + " lies outside the scope or on the blacklist); the planner's calls failed for 1 of 2 nodes (first: "
                + TIMEOUT_NOTE + "); 0 of 2 nodes covered (0 sources from 0 domains, 2 queries run in 1 research"
                + " cycle). Still uncovered: Alpha, Beta. Widen the scope, add queries for these nodes yourself, or"
                + " finish Sources with these gaps on record.", outcome(SearchPlanQueue.Reason.NO_NEW_QUERIES, 2,
                Arrays.asList("Alpha", "Beta"), 1, 2, 0, 0, failures.detail(), none())
                .withGermanDetail(failures.detail(true)).text(false));
        assertEquals("Search plan stopped: the planner wrote no new queries for research cycle 2 because the"
                + " planner's calls failed for 1 of 1 node (first: " + TIMEOUT_NOTE + "); 0 of 1 nodes covered (0"
                + " sources from 0 domains, 1 query run in 1 research cycle). Still uncovered: Alpha. Run the search"
                + " plan again to retry, add queries for these nodes yourself, or finish Sources with these gaps on"
                + " record.", plannerFailed(PlannerFailures.of(result(failure("a", TIMEOUT_NOTE,
                ConceptQueryPlan.FAILURE_CALL))), 1, Collections.singletonList("Alpha")).text(false));
        assertEquals("Search plan stopped: the planner wrote no new queries for research cycle 2 (model unavailable or"
                + " no usable answer); 0 of 1 nodes covered (0 sources from 0 domains, 1 query run in 1 research"
                + " cycle). Still uncovered: Alpha. Run the search plan again to retry, add queries for these nodes"
                + " yourself, or finish Sources with these gaps on record.",
                outcome(SearchPlanQueue.Reason.PLANNER_UNAVAILABLE, 1, Collections.singletonList("Alpha"), 1, 1, 0, 0,
                        "", none()).text(false));
        assertEquals("Search plan stopped by the safety cap of research cycles, not because the topic is exhausted: 3"
                + " of 4 nodes covered (40 sources from 30 domains, 80 queries run in 20 research cycles). Still"
                + " uncovered: Delta. Add queries for these nodes, raise the safety cap \"cycle cap\" and run the plan"
                + " again, or finish Sources with these gaps on record.", outcome(SearchPlanQueue.Reason.BUDGET, 4,
                Collections.singletonList("Delta"), 20, 80, 40, 30, "", none()).text(false));
        assertEquals("Follow-up searches finished: 1 query run, 2 sources from 2 domains.",
                outcome(SearchPlanQueue.Reason.ENTRIES_DONE, 0, none(), 1, 1, 2, 2, "", none()).text(false));
        // a stall whose cycles the queue did not give keeps the line it had
        assertTrue(outcome(SearchPlanQueue.Reason.STALLED, 1, Collections.singletonList("Alpha"), 2, 2, 0, 0, "",
                none()).text(false).startsWith("Search plan finished: the last research cycles found no new source;"));
        // the bubble of the plan closes in the session's language
        SearchPlanQueue.Outcome one = outcome(SearchPlanQueue.Reason.COVERED, 1, none(), 1, 1, 1, 1, "", none());
        SearchPlanQueue.Outcome many = outcome(SearchPlanQueue.Reason.COVERED, 5, none(), 2, 12, 17, 9, "", none());
        assertEquals("12 queries · 17 sources from 9 domains · 2 cycles", ResearchAgentSessionGateAccess.planSummary(
                many, false));
        assertEquals("1 query · 1 source from 1 domain · 1 cycle", ResearchAgentSessionGateAccess.planSummary(one,
                false));
    }

    @Test
    public void thePlansBubbleClosesInGermanWithItsSingularForms() {
        SearchPlanQueue.Outcome many = outcome(SearchPlanQueue.Reason.COVERED, 5, none(), 2, 12, 17, 9, "", none());
        assertEquals("12 Suchen · 17 Quellen aus 9 Domains · 2 Zyklen",
                ResearchAgentSessionGateAccess.planSummary(many, true));
        SearchPlanQueue.Outcome one = outcome(SearchPlanQueue.Reason.COVERED, 1, none(), 1, 1, 1, 1, "", none());
        assertEquals("1 Suche · 1 Quelle aus 1 Domain · 1 Zyklus", ResearchAgentSessionGateAccess.planSummary(one,
                true));
        assertEquals("a bounded run names no cycle", "1 Suche · 0 Quellen aus 0 Domains",
                ResearchAgentSessionGateAccess.planSummary(outcome(SearchPlanQueue.Reason.ENTRIES_DONE, 0, none(), 1,
                        1, 0, 0, "", none()), true));
    }

    // ---- through the queue -----------------------------------------------------------------------------

    @Test
    public void theQueueGivesAFailedPlannerCallItsGermanDetail() throws Exception {
        h.build(Collections.singletonList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen")),
                new HashMap<String, List<String>>());
        h.plannerAnswer = result(failure("a", TIMEOUT_NOTE, ConceptQueryPlan.FAILURE_CALL));
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20), CoverageQuality.OFF).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.PLANNER_FAILED, outcome.getReason());
        assertEquals("Suchplan angehalten: Der Suchplaner hat für Zyklus 2 keine neuen Suchen geschrieben, denn der"
                + " Modellaufruf des Suchplaners scheiterte bei 1 von 1 Thema (Zeitüberschreitung); 0 von 1 Thema"
                + " abgedeckt (0 Quellen aus 0 Domains, 1 Suche in 1 Zyklus). Noch nicht abgedeckt: Alpha. Starte den"
                + " Suchplan für einen neuen Versuch erneut, füge selbst Suchen zu diesen Themen hinzu" + GAPS,
                outcome.text(true));
        assertTrue(outcome.text(), outcome.text().startsWith("Search plan stopped: the planner wrote no new queries"
                + " for research cycle 2 because the planner's calls failed for 1 of 1 node (first: " + TIMEOUT_NOTE
                + "); 0 of 1 nodes covered"));
    }

    @Test
    public void theQueueGivesARequestThatDidNotFitItsGermanDetailAndRemedy() throws Exception {
        h.build(Collections.singletonList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen")),
                new HashMap<String, List<String>>());
        h.plannerAnswer = result(failure("a", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT));
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20), CoverageQuality.OFF).run();
        h.completeAll(10);
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals("Suchplan angehalten: Der Suchplaner hat für Zyklus 2 keine neuen Suchen geschrieben, denn die"
                + " Anfrage des Suchplaners passte bei 1 von 1 Thema nicht in den Kontext des Modells; 0 von 1 Thema"
                + " abgedeckt (0 Quellen aus 0 Domains, 1 Suche in 1 Zyklus). Noch nicht abgedeckt: Alpha. Ein Modell"
                + " mit größerem Kontext für den Suchplaner hilft; sonst füge selbst Suchen zu diesen Themen hinzu"
                + GAPS, outcome.text(true));
    }

    /** The planner's unusable answers whose repair did not fit, through the queue: cause and remedy in German. */
    @Test
    public void theQueueGivesARepairThatDidNotFitItsGermanCauseAndRemedy() throws Exception {
        h.build(Collections.singletonList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen")),
                new HashMap<String, List<String>>());
        h.plannerAnswer = result(failure("a", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID));
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20), CoverageQuality.OFF).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.PLANNER_FAILED, outcome.getReason());
        assertEquals("Suchplan angehalten: Der Suchplaner hat für Zyklus 2 keine neuen Suchen geschrieben, denn der"
                + " Suchplaner gab bei 1 von 1 Thema keine brauchbare Antwort, und die Nachbesserung passte nicht in"
                + " den Kontext des Modells; 0 von 1 Thema abgedeckt (0 Quellen aus 0 Domains, 1 Suche in 1 Zyklus)."
                + " Noch nicht abgedeckt: Alpha. Ein Modell mit größerem Kontext für den Suchplaner hilft, wo seine"
                + " Anfrage nicht passte; starte den Suchplan erneut, um die übrigen noch einmal zu versuchen, füge"
                + " selbst Suchen zu diesen Themen hinzu" + GAPS, outcome.text(true));
        assertTrue(outcome.text(), outcome.text().startsWith("Search plan stopped: the planner wrote no new queries"
                + " for research cycle 2 because the planner's calls failed for 1 of 1 node (first: invalid planner"
                + " answer, base query only: the answer is not valid JSON; the repair was not sent, it does not fit"
                + " the model's context: "));
        assertTrue(outcome.text(), outcome.text().endsWith(" A model with a larger context for the search planner"
                + " helps where its request did not fit; run the search plan again to retry the others, add queries"
                + " for these nodes yourself, or finish Sources with these gaps on record."));
    }

    /** Two nodes, the repair of one did not fit: the German detail counts it among the unusable answers. */
    @Test
    public void theQueueCountsTheRepairsThatDidNotFitAmongTheUnusableAnswers() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.plannerAnswer = result(failure("a", REPAIR_NOTE, ConceptQueryPlan.FAILURE_INVALID),
                failure("b", INVALID_NOTE, ConceptQueryPlan.FAILURE_INVALID));
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20), CoverageQuality.OFF).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.PLANNER_FAILED, outcome.getReason());
        assertTrue(outcome.text(true), outcome.text(true).startsWith("Suchplan angehalten: Der Suchplaner hat für"
                + " Zyklus 2 keine neuen Suchen geschrieben, denn der Suchplaner gab bei 2 von 2 Themen keine"
                + " brauchbare Antwort, bei 1 von ihnen passte die Nachbesserung nicht in den Kontext des Modells; 0"
                + " von 2 Themen abgedeckt"));
        assertTrue(outcome.text(true), outcome.text(true).endsWith(" Ein Modell mit größerem Kontext für den"
                + " Suchplaner hilft, wo seine Anfrage nicht passte; starte den Suchplan erneut, um die übrigen noch"
                + " einmal zu versuchen, füge selbst Suchen zu diesen Themen hinzu" + GAPS));
        assertGerman(outcome.text(true));
    }

    /**
     * Review of A24, through the queue: one node's request did not fit the model's context, and the stop came when the
     * other node's repair did not fit either. The German detail names the second one with the stopped node, so it
     * never reads as a repeat of the first.
     */
    @Test
    public void theQueueSaysAFurtherRequestThatDidNotFitOfItsOwnKind() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.plannerAnswer = result(failure("a", CONTEXT_NOTE, ConceptQueryPlan.FAILURE_CONTEXT),
                failure("b", REPAIR_NOTE, ConceptQueryPlan.FAILURE_STOPPED));
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20), CoverageQuality.OFF).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.PLANNER_FAILED, outcome.getReason());
        assertTrue(outcome.text(true), outcome.text(true).startsWith("Suchplan angehalten: Der Suchplaner hat für"
                + " Zyklus 2 keine neuen Suchen geschrieben, denn die Aufrufe des Suchplaners scheiterten bei 2 von 2"
                + " Themen (1 davon passte nicht in den Kontext des Modells; 1 davon wurde angehalten, und die Anfrage"
                + " passte nicht in den Kontext des Modells); 0 von 2 Themen abgedeckt"));
        assertFalse(outcome.text(true), outcome.text(true).contains("dabei"));
        assertTrue(outcome.text(true), outcome.text(true).endsWith(" Ein Modell mit größerem Kontext für den"
                + " Suchplaner hilft, wo seine Anfrage nicht passte; starte den Suchplan erneut, um die übrigen noch"
                + " einmal zu versuchen, füge selbst Suchen zu diesen Themen hinzu" + GAPS));
        assertGerman(outcome.text(true));
        assertTrue(outcome.text(), outcome.text().startsWith("Search plan stopped: the planner wrote no new queries"
                + " for research cycle 2 because the planner's calls failed (1 of them did not fit the model's"
                + " context, 1 of them were stopped) for 2 of 2 nodes (first: " + CONTEXT_NOTE + "); 0 of 2 nodes"
                + " covered"));
    }

    @Test
    public void theQueueGivesAStallOfOneCycleItsSingularLine() throws Exception {
        alphaAndBeta();
        alphaStaysThin(2); // cycle 2 brings no new source: the stall rule ends the plan at its boundary
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20).withIdleCycles(1), BAR).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.STALLED, outcome.getReason());
        assertTrue(outcome.text(true), outcome.text(true).startsWith("Suchplan beendet: Der letzte Zyklus fand keine"
                + " neue Quelle (1 Zyklus in Folge ohne neue Quelle); 1 von 2 Themen abgedeckt (4 Quellen aus"));
        assertTrue(outcome.text(true), outcome.text(true).contains(" Noch nicht abgedeckt: Alpha (Belege zu dünn)."));
        assertTrue(outcome.text(), outcome.text().startsWith("Search plan finished: the last research cycle found no"
                + " new source (1 research cycle in a row without a new source); 1 of 2 nodes covered"));
        assertGerman(outcome.text(true));
    }

    @Test
    public void theQueueGivesAStallOfTwoCyclesItsPluralLine() throws Exception {
        alphaAndBeta();
        alphaStaysThin(3); // cycles 2 and 3 bring no new source
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20).withIdleCycles(2), BAR).run();
        h.completeAll(20);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.STALLED, outcome.getReason());
        assertTrue(outcome.text(true), outcome.text(true).startsWith("Suchplan beendet: Die letzten Zyklen fanden"
                + " keine neue Quelle (2 Zyklen in Folge ohne neue Quelle); 1 von 2 Themen abgedeckt"));
        assertTrue(outcome.text(), outcome.text().startsWith("Search plan finished: the last research cycles found"
                + " no new source (2 research cycles in a row without a new source); 1 of 2 nodes covered"));
    }

    /** Both bars fail for Alpha: its end line and the gate name both in German, the publishers as written. */
    @Test
    public void theQueueAndTheGateGiveAThinNodeItsGermanFindings() throws Exception {
        alphaAndBeta();
        CoverageQuality quality = new CoverageQuality(16, 0.5, Collections.singletonList("dguv.de"));
        for (int cycle = 1; cycle <= 2; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle,
                    node("a", EvidenceGaps.Status.OK, 20, 15, 8, 8, Collections.singletonMap("vendor.example", 10)),
                    node("b", EvidenceGaps.Status.OK, 24, 20, 8, 8, Collections.singletonMap("dguv.de", 10))));
        }
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20).withDeepeningCycles(1), quality).run();
        h.completeAll(10);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, outcome.getReason());
        String alpha = "Alpha (15 verschiedene Passagen, Schwelle 16; zu wenig aus den bevorzugten Quellen, 0 % (0"
                + " von 10 Passagen) statt mindestens 50 %: suche site:dguv.de)";
        assertTrue(outcome.text(true), outcome.text(true).startsWith("Suchplan beendet: Jedes Thema hat seine"
                + " Quellen, aber bei 1 Thema blieben die Belege nach 1 weiteren Zyklus zu dünn: " + alpha + ". Der"
                + " Buchlauf listet seine offenen Fragen auf; /research-book-gaps recherchiert sie gezielt. Der"
                + " Suchplan insgesamt: "));
        assertGerman(outcome.text(true).replace("site:dguv.de", ""));
        assertTrue(outcome.text(), outcome.text().contains(": Alpha (WEAK: only 15 distinct passages, the plan"
                + " researches a node until 16; 0 of 10 passages (0 %) from the preferred sources, at least 50 %"
                + " wanted: search site:dguv.de). The book run lists"));

        String gate = ResearchAgentSessionGateAccess.gate(h.queue.outcome(), 0, 0, true);
        assertTrue(gate, gate.contains(alpha));
        assertGerman(gate.replace("site:dguv.de", "").replace("/research-book-gaps", ""));
        String englishGate = ResearchAgentSessionGateAccess.gate(h.queue.outcome(), 0, 0, false);
        assertTrue(englishGate, englishGate.contains("Alpha (WEAK: only 15 distinct passages"));
    }

    /** A status of the analysis holds each node back: THIN, UNCONFIRMED and REDUNDANT, each in German. */
    @Test
    public void theQueueGivesEveryStatusOfTheAnalysisItsGermanFinding() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen"),
                PlanQueueHarness.node("c", "Gamma", "Gamma Grundlagen"),
                PlanQueueHarness.node("d", "Delta", "Delta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
        h.found("Gamma Grundlagen", Arrays.asList("c1", "c2"));
        h.found("Delta Grundlagen", Arrays.asList("d1", "d2"));
        for (int cycle = 1; cycle <= 2; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle,
                    node("a", EvidenceGaps.Status.THIN, 6, 4, 2, 2, none2()),
                    node("b", EvidenceGaps.Status.UNCONFIRMED, 8, 6, 2, 1, none2()),
                    node("c", EvidenceGaps.Status.REDUNDANT, 20, 4, 9, 3, none2()),
                    PlanQueueHarness.ok("d", 20)));
        }
        h.queue(new SearchPlanCoverage.Caps(2, 4, 0, 20).withDeepeningCycles(1), CoverageQuality.OFF).run();
        h.completeAll(20);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.STAYED_THIN, outcome.getReason());
        assertTrue(outcome.text(true), outcome.text(true).startsWith("Suchplan beendet: Jedes Thema hat seine"
                + " Quellen, aber bei 3 Themen blieben die Belege nach 1 weiteren Zyklus zu dünn: Alpha (4"
                + " verschiedene Passagen aus 2 Quellen), Beta (6 verschiedene Passagen, aber nur aus 2 Quellen auf 1"
                + " Domain: suche weitere Herausgeber, die es bestätigen), Gamma (viel Wiederholung: 20 Passagen, aber"
                + " nur 4 verschiedene, aus 9 Quellen). Der Buchlauf listet"));
        assertGerman(outcome.text(true));
        assertTrue(outcome.text(), outcome.text().contains(": Alpha (THIN: 4 distinct passages from 2 sources), Beta"
                + " (UNCONFIRMED: 6 distinct passages but only from 2 sources on 1 domains: find other publishers that"
                + " confirm it), Gamma (REDUNDANT: 20 passages but only 4 distinct, from 9 sources). The book run"));
        String gate = ResearchAgentSessionGateAccess.gate(h.queue.outcome(), 0, 0, true);
        assertTrue(gate, gate.contains("Alpha (4 verschiedene Passagen aus 2 Quellen)"));
        assertGerman(gate.replace("/research-book-gaps", ""));
    }

    /** A bounded run (the follow-up research) whose phase's source limit holds a search back says so in German. */
    @Test
    public void theQueueGivesABoundedRunItsGermanLine() throws Exception {
        h.build(Collections.singletonList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen")),
                new HashMap<String, List<String>>());
        SearchPlanQueue queue = h.queue(new SearchPlanCoverage.Caps(3, 4, 2, 20), CoverageQuality.OFF);
        String first = queue.addPriority(SearchPlanQueue.BOOK_GAP_PREFIX + "r1-1", "nachrecherche",
                "Funkortung Helm Baustelle Studie", "Nachrecherche F001");
        String second = queue.addPriority(SearchPlanQueue.BOOK_GAP_PREFIX + "r1-2", "nachrecherche",
                "Exoskelett Rücken Belastung Messung", "Nachrecherche F002");
        h.found("Funkortung Helm Baustelle Studie", Arrays.asList("s1", "s2"));
        assertTrue(queue.runOnly(Arrays.asList(first, second)));
        h.completeAll(5);
        assertEquals(1, h.outcomes.size());
        SearchPlanQueue.Outcome outcome = h.outcomes.get(0);
        assertEquals(SearchPlanQueue.Reason.ENTRIES_DONE, outcome.getReason());
        assertEquals("Suchen der Nachrecherche beendet: 1 Suche ausgeführt, 2 Quellen aus 2 Domains. 1 Suche bleibt"
                + " offen: die Quellengrenze ihrer Phase ist erreicht.", outcome.text(true));
        assertEquals("Follow-up searches finished: 1 query run, 2 sources from 2 domains. 1 query stays pending: the"
                + " source limit of its phase is reached.", outcome.text());
        assertEquals("1 Suche · 2 Quellen aus 2 Domains", ResearchAgentSessionGateAccess.planSummary(outcome, true));
    }

    // ---- helpers ---------------------------------------------------------------------------------------

    /** No English word of the plan's end in a German line (the publishers to search and commands taken out). */
    private static void assertGerman(String line) {
        for (String word : ENGLISH) {
            assertFalse(word + ": " + line, line.contains(word));
        }
    }

    private static SearchPlanQueue.Outcome outcome(SearchPlanQueue.Reason reason, int nodes, List<String> uncovered,
                                                   int cycles, int queries, int sources, int domains, String detail,
                                                   List<String> weak) {
        return new SearchPlanQueue.Outcome(reason, nodes, uncovered, cycles, queries, sources, domains,
                Collections.<String>emptyList(), detail, weak);
    }

    /** The planner wrote nothing for cycle 2 after one cycle with one query and no source, as the queue builds it. */
    private static SearchPlanQueue.Outcome plannerFailed(PlannerFailures failures, int nodes, List<String> uncovered) {
        return outcome(SearchPlanQueue.Reason.PLANNER_FAILED, nodes, uncovered, 1, 1, 0, 0, failures.detail(), none())
                .withGermanDetail(failures.detail(true));
    }

    private static ConceptQueryPlan.NodePlan failure(String nodeId, String note, String failure) {
        return new ConceptQueryPlan.NodePlan(nodeId, nodeId + " query", Collections.<String>emptyList(), note,
                failure);
    }

    private static ConceptQueryPlan.NodePlan answered(String nodeId) {
        return new ConceptQueryPlan.NodePlan(nodeId, nodeId + " query", Collections.singletonList(nodeId + " two"),
                "");
    }

    private static ConceptQueryPlan.Result result(ConceptQueryPlan.NodePlan... plans) {
        return new ConceptQueryPlan.Result(Arrays.asList(plans));
    }

    private static EvidenceGaps.NodeEvidence node(String id, EvidenceGaps.Status status, int passages, int distinct,
                                                  int sources, int domains, Map<String, Integer> byDomain) {
        return new EvidenceGaps.NodeEvidence(id, status, passages, distinct, sources, domains,
                Collections.<String>emptyList(), byDomain);
    }

    /** Gaps whose node {@code nodeId} has {@code finding} first, as a check kept from before would read. */
    private static EvidenceGaps.Gaps gaps(String nodeId, String finding) {
        return new EvidenceGaps.Gaps("snap", Collections.singletonMap(nodeId, Collections.singletonList(finding)),
                none(), none(), none(), Collections.singletonList(nodeId));
    }

    private static List<String> none() {
        return Collections.<String>emptyList();
    }

    private static Map<String, Integer> none2() {
        return Collections.<String, Integer>emptyMap();
    }

    /** Two nodes whose base queries bring each its two sources from two domains. */
    private void alphaAndBeta() throws Exception {
        h.build(Arrays.asList(PlanQueueHarness.node("a", "Alpha", "Alpha Grundlagen"),
                PlanQueueHarness.node("b", "Beta", "Beta Grundlagen")), new HashMap<String, List<String>>());
        h.found("Alpha Grundlagen", Arrays.asList("a1", "a2"));
        h.found("Beta Grundlagen", Arrays.asList("b1", "b2"));
    }

    /** Alpha stays at 15 distinct passages (thin by the bar), Beta has 20, in every cycle up to {@code cycles}. */
    private void alphaStaysThin(int cycles) {
        for (int cycle = 1; cycle <= cycles; cycle++) {
            h.analyses.put(cycle, PlanQueueHarness.analysis("snap-" + cycle, PlanQueueHarness.ok("a", 15),
                    PlanQueueHarness.ok("b", 20)));
        }
    }
}
