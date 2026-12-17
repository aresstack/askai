package com.aresstack.askai.research.plan;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The rule that finds a worker's search asking what the plan already searches, in other words or another order. */
public class SameQuestionTest {

    private long now = 1_000L;
    private int ids;

    private SearchPlanEntry entry(SearchPlanEntry.Origin origin, String query) {
        return SearchPlanEntry.submit(String.format("plan-%04d", ++ids), "research", "n0", "Node", query, origin,
                ++now);
    }

    /** The five base queries of the live plan of 11 Dec: the subject word stands in every one. */
    private List<SearchPlanEntry> livePlanBases() {
        return new ArrayList<SearchPlanEntry>(Arrays.asList(
                entry(SearchPlanEntry.Origin.BASE, "Balkonkraftwerke Technik Recht Wirtschaftlichkeit"),
                entry(SearchPlanEntry.Origin.BASE, "Technik und Komponenten Balkonkraftwerke"),
                entry(SearchPlanEntry.Origin.BASE, "Rechtliche Regeln und Anmeldung Balkonkraftwerke"),
                entry(SearchPlanEntry.Origin.BASE, "Wirtschaftlichkeit und Förderung Balkonkraftwerke"),
                entry(SearchPlanEntry.Origin.BASE, "Montage, Sicherheit und Fehler Balkonkraftwerke")));
    }

    private static LinkedHashSet<String> set(String... terms) {
        return new LinkedHashSet<String>(Arrays.asList(terms));
    }

    @Test
    public void theKeyTermsLeaveOutFormWordsEditionsAndSingleLetters() {
        assertEquals(set("vde", "ar", "4105"), SameQuestion.terms("VDE-AR-N 4105:2026-03"));
        assertEquals(set("vde", "ar", "4105"), SameQuestion.terms("VDE-AR N4105"));
        assertEquals(set("vde", "ar", "4105"), SameQuestion.terms("VDE-AR-N 4105 2026 Änderungen Details"));
        assertEquals(set("vde", "ar", "4105", "formular", "1.2"), SameQuestion.terms("VDE-AR-N 4105 2026 Formular F.1.2"));
        assertEquals(set("solarpaket", "1"), SameQuestion.terms("Solarpaket I Details"));
        assertEquals(set("solarpaket", "1"), SameQuestion.terms("Solarpaket 1 Umsetzung Details"));
        assertEquals(set("din", "vde", "0126-95"), SameQuestion.terms("DIN VDE V 0126-95:2025-12"));
        assertEquals(set("anforderung"), SameQuestion.terms("Anforderungen"));
        assertEquals(set("steckersolargeraet"), SameQuestion.terms("Steckersolargeräte"));
        assertEquals(set("cafe", "prix"), SameQuestion.terms("Café prix"));
    }

    @Test
    public void theSubjectIsWhatThreeInFourBaseQueriesCarry() {
        assertEquals(Collections.singleton("balkonkraftwerk"), SameQuestion.subjectWords(livePlanBases()));
        // the first node names its two themes: a theme word stands in two of three base queries, not the subject
        List<SearchPlanEntry> three = Arrays.asList(
                entry(SearchPlanEntry.Origin.BASE, "Wärmepumpe Technik Recht"),
                entry(SearchPlanEntry.Origin.BASE, "Technik Wärmepumpe"),
                entry(SearchPlanEntry.Origin.BASE, "Recht Wärmepumpe"));
        assertEquals(Collections.singleton("waermepump"), SameQuestion.subjectWords(three));
        // too few base queries to tell a subject from a theme
        assertTrue(SameQuestion.subjectWords(three.subList(1, 3)).isEmpty());
    }

    @Test
    public void theLiveNearRepeatsAskTheSame() {
        List<SearchPlanEntry> plan = livePlanBases();
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "VDE-AR-N 4105:2024-07 Erläuterung"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "Solarpaket 1 Umsetzung Details"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "DIN VDE V 0126-95 Steckersolargeräte"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "DIN VDE V 0628-1"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "Marktstammdatenregisterverordnung MaStRV"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "VDE-AR-N 4105 2026 Formular F.1.2"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "VDE-AR-N 4105 Konformitätserklärung Beispiel"));
        for (String near : Arrays.asList("VDE-AR-N 4105:2026-03", "VDE-AR-N 4105 2026 Fassung Details",
                "VDE-AR N4105", "VDE-AR-N-4105:2018-11", "VDE-AR-N 4105 2026 updates details",
                "VDE-AR-N 4105 2026 Änderungen")) {
            assertEquals(near, "VDE-AR-N 4105:2024-07 Erläuterung", SameQuestion.earlierAsking(near, plan));
        }
        assertEquals("Solarpaket 1 Umsetzung Details", SameQuestion.earlierAsking("Solarpaket I Details", plan));
        assertEquals("DIN VDE V 0126-95 Steckersolargeräte", SameQuestion.earlierAsking("DIN VDE V 0126-95", plan));
        assertEquals("DIN VDE V 0126-95 Steckersolargeräte",
                SameQuestion.earlierAsking("DIN VDE V 0126-95:2025-12", plan));
        assertEquals("DIN VDE V 0628-1", SameQuestion.earlierAsking("DIN VDE 0628-1", plan));
        assertEquals("Marktstammdatenregisterverordnung MaStRV",
                SameQuestion.earlierAsking("Marktstammdatenregisterverordnung", plan));
        assertEquals("VDE-AR-N 4105 2026 Formular F.1.2",
                SameQuestion.earlierAsking("VDE-AR-N 4105:2026-03 Formular F 1.2", plan));
        assertEquals("VDE-AR-N 4105 Konformitätserklärung Beispiel",
                SameQuestion.earlierAsking("VDE-AR-N 4105:2023 Konformitätserklärung Muster", plan));
        // the subject word adds nothing: the same question with and without it
        assertEquals("Solarpaket 1 Umsetzung Details",
                SameQuestion.earlierAsking("Balkonkraftwerk Solarpaket I", plan));
    }

    @Test
    public void aSearchThatAsksMoreOrSomethingElseIsNew() {
        List<SearchPlanEntry> plan = livePlanBases();
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "VDE-AR-N 4105:2024-07 Erläuterung"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "Solarpaket 1 Umsetzung Details"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "DIN VDE V 0126-95 Steckersolargeräte"));
        assertNull(SameQuestion.earlierAsking("VDE-AR-N 4105 800 VA Grenze", plan));
        assertNull(SameQuestion.earlierAsking("Solarpaket II Details", plan));
        assertNull("another part of the norm", SameQuestion.earlierAsking("DIN VDE V 0126-1-1", plan));
        assertNull(SameQuestion.earlierAsking("Solarspitzengesetz 60 Prozent Begrenzung", plan));
        assertNull("only the subject: left to the search hygiene", SameQuestion.earlierAsking("Balkonkraftwerke", plan));
    }

    @Test
    public void aNarrowSearchIsNotLostToALongOneThatAsksSeveralThings() {
        List<SearchPlanEntry> plan = livePlanBases();
        plan.add(entry(SearchPlanEntry.Origin.WORKER,
                "Solarpaket I Details, Marktstammdatenregister Anmeldung Balkonkraftwerk"));
        assertNull(SameQuestion.earlierAsking("Marktstammdatenregister", plan));
        assertNull(SameQuestion.earlierAsking("Solarpaket I", plan));
    }

    @Test
    public void aSearchTheTeamOrTheHygieneDroppedIsNoEarlierSearch() {
        List<SearchPlanEntry> plan = livePlanBases();
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "ZEREZ Register FGW").skipped("Rejected: the page was not useful",
                ++now));
        assertNull(SameQuestion.earlierAsking("ZEREZ Register", plan));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "ZEREZ Register FGW Zertifikat"));
        assertEquals("ZEREZ Register FGW Zertifikat", SameQuestion.earlierAsking("ZEREZ Register FGW", plan));
    }

    @Test
    public void theEarliestSearchIsNamed() {
        List<SearchPlanEntry> plan = livePlanBases();
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "Einspeisezähler Rücklaufsperre"));
        plan.add(entry(SearchPlanEntry.Origin.WORKER, "Rücklaufsperre Einspeisezähler Details"));
        Collections.reverse(plan); // the plan's order does not matter, the time of the suggestion does
        assertEquals("Einspeisezähler Rücklaufsperre",
                SameQuestion.earlierAsking("Rücklaufsperre Einspeisezähler", plan));
    }
}
