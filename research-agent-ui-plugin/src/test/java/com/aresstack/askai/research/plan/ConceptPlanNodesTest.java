package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.concept.ConceptIdentity;
import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** Plan PR 14 (D5): the plan nodes of the frozen concept and their deterministic base queries. */
public class ConceptPlanNodesTest {

    static final String CONCEPT = "{\"title\":\"Plugins\",\"subtitle\":\"\",\"concept\":["
            + "{\"Plugin-Isolation\":[{\"Classloader\":[]},{\"Modulsystem\":[]},{\"Spring Boot\":[]}]},"
            + "{\"Sicherheit\":[\"Sandbox\"]}]}";

    static final String MISSION = "Das Buch erklärt Java-Entwicklern, wie Plugins mit Classloadern und JPMS "
            + "sicher isoliert werden.";

    @Test
    public void everyCardBecomesANodeInConceptOrderWithItsBaseQuery() {
        List<ConceptQueryPlan.Node> nodes = ConceptPlanNodes.of(CONCEPT, CONCEPT, null, MISSION,
                Collections.<String>emptyList());
        assertEquals(Arrays.asList("Plugin-Isolation", "Classloader", "Modulsystem", "Spring Boot", "Sicherheit",
                "Sandbox"), labels(nodes));
        ConceptQueryPlan.Node classloader = nodes.get(1);
        assertEquals(nodes.get(0).getId(), classloader.getParentId());
        // a first-level card adds the mission's content words; a deeper card carries its parent instead
        assertEquals("Plugin-Isolation Java-Entwicklern Plugins Classloadern", nodes.get(0).getBaseQuery());
        assertEquals("Classloader Plugin-Isolation", classloader.getBaseQuery());
        assertEquals(Arrays.asList("Plugin-Isolation", "Classloader"), classloader.getPath());
    }

    @Test
    public void wordsAboutTheBookOrTheTaskNeverReachAQuery() {
        // the live run of 2026-11-09: every query ended in "erstellen deutschsprachiges Testbuch"
        String mission = "Wir erstellen ein deutschsprachiges Testbuch mit dem Titel 'Wearables für sicheren "
                + "Baustellenbetrieb'. Ziel: ein kurzes praxisorientiertes Buch für Sicherheitsfachkräfte. Lege bitte "
                + "jetzt ein klares Concept mit mehreren Themenkarten an: Sensorarten, Gefahren, Datenschutz, "
                + "Einführung und Grenzen. Arbeite zur Prüfung der App.";
        String concept = "{\"title\":\"\",\"subtitle\":\"\",\"concept\":[{\"Wearables für sicheren "
                + "Baustellenbetrieb\":[{\"Sensorarten\":[]},{\"Datenschutz\":[]}]}]}";
        List<ConceptQueryPlan.Node> nodes = ConceptPlanNodes.of(concept, concept, null, mission,
                Collections.<String>emptyList());
        assertEquals("Wearables für sicheren Baustellenbetrieb Sicherheitsfachkräfte Sensorarten Gefahren",
                nodes.get(0).getBaseQuery());
        assertEquals("Sensorarten Wearables für sicheren Baustellenbetrieb", nodes.get(1).getBaseQuery());
        assertEquals("Datenschutz Wearables für sicheren Baustellenbetrieb", nodes.get(2).getBaseQuery());
        for (ConceptQueryPlan.Node node : nodes) {
            assertFalse(node.getBaseQuery(), node.getBaseQuery().matches("(?iu).*(erstellen|testbuch|titel).*"));
        }
    }

    @Test
    public void aQuotedTitleNamesTheSubjectBeforeTheMissionsOtherWords() {
        // the live run of 2026-11-09 (project b85f2dc2): the root query read
        // "Wearables auf Baustellen Erstelle Konzept kompaktes" — framing words instead of the book's subject
        String mission = "Erstelle das Konzept für ein kompaktes, vollständig belegtes deutsches Praxisbuch "
                + "„Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz“ für Sicherheitsfachkräfte, "
                + "Umfang 20–30 Seiten. Vier Hauptthemen: (1) Technologien und Sensortypen, (2) reale "
                + "Arbeitsschutz-Gefährdungen und praktische Wirksamkeit.";
        String concept = "{\"title\":\"\",\"subtitle\":\"\",\"concept\":[{\"Wearables auf Baustellen\":"
                + "[{\"Technologien und Sensortypen\":[]}]}]}";
        assertEquals("Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz",
                ConceptPlanNodes.quotedTitle(mission));
        List<ConceptQueryPlan.Node> nodes = ConceptPlanNodes.of(concept, concept, null, mission,
                Collections.<String>emptyList());
        assertEquals("Wearables auf Baustellen Sicherheit Sensorik Datenschutz", nodes.get(0).getBaseQuery());
        assertEquals("Technologien und Sensortypen Wearables auf Baustellen", nodes.get(1).getBaseQuery());
        // apostrophes inside words never open or close a title (Codex on #167)
        assertEquals("Managing blood sugar", ConceptPlanNodes.quotedTitle("Write a book on diabetes for patients "
                + "who don't have a doctor's support, titled \"Managing blood sugar\"."));
        assertEquals("Managing blood sugar", ConceptPlanNodes.quotedTitle("Write a book for patients who don't "
                + "have a doctor's support, titled 'Managing blood sugar'."));
        assertEquals(null, ConceptPlanNodes.quotedTitle("Patients who don't have a doctor's support"));
        // without a quoted title the qualities of the text still never reach a query
        List<String> keywords = ConceptPlanNodes.missionKeywords(
                "Ein kompaktes, vollständig belegtes Praxisbuch zu Exoskeletten im Bau", Collections.<String>emptyList());
        assertEquals(Arrays.asList("Praxisbuch", "Exoskeletten"), keywords);
    }

    @Test
    public void theBlacklistRemovesNodesAndTermsFromEveryQuery() {
        List<ConceptQueryPlan.Node> nodes = ConceptPlanNodes.of(CONCEPT, CONCEPT, null, MISSION,
                Arrays.asList("Spring Boot", "JPMS", "Plugins"));
        assertFalse(labels(nodes).contains("Spring Boot"));
        for (ConceptQueryPlan.Node node : nodes) {
            assertFalse(node.getBaseQuery(), node.getBaseQuery().contains("JPMS"));
            assertFalse(node.getBaseQuery(), node.getBaseQuery().matches("(?i).*\\bplugins\\b.*"));
        }
    }

    /** Live run 4, book 5: the gap queries searched a generic section title and whole sentences. */
    @Test
    public void aGapQueryIsTheGapsContentWordsAndTheBooksSubject() {
        String subject = "Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz";
        assertEquals("Recht informationelle Selbstbestimmung Wearables Baustellen Sicherheit",
                ConceptPlanNodes.gapQuery("Recht auf informationelle Selbstbestimmung", subject,
                        Collections.<String>emptyList()));
        assertEquals("an acronym is a content word", "Generative KI Risikobewertung Wearables Baustellen Sicherheit",
                ConceptPlanNodes.gapQuery("Generative KI für Risikobewertung", subject,
                        Collections.<String>emptyList()));
        assertEquals("the subject's words count once", "Datenschutz Wearables Baustellen Sicherheit Sensorik",
                ConceptPlanNodes.gapQuery("Datenschutz bei Wearables", subject, Collections.<String>emptyList()));
        assertEquals("no blacklist term", "Ortung Baustellen Sicherheit Sensorik",
                ConceptPlanNodes.gapQuery("Ortung per GPS", subject, Arrays.asList("GPS", "Wearables")));
        assertEquals("", ConceptPlanNodes.gapQuery("", "", Collections.<String>emptyList()));
        assertEquals("a gap without a content word is no query, however good the subject", "",
                ConceptPlanNodes.gapQuery("und die von der", subject, Collections.<String>emptyList()));
        assertEquals("a gap of blacklist terms only is no query either", "",
                ConceptPlanNodes.gapQuery("GPS", subject, Arrays.asList("GPS")));
        StringBuilder sentence = new StringBuilder("Die Überwachung von Vitaldaten und Umgebungsbedingungen");
        for (int i = 0; i < 20; i++) {
            sentence.append(" ermöglicht Reaktion").append(i);
        }
        assertTrue(ConceptPlanNodes.gapQuery(sentence.toString(), subject, Collections.<String>emptyList())
                .length() <= ConceptQueryPlan.MAX_QUERY_LENGTH);
    }

    @Test
    public void aBaseQueryNeverExceedsTheLimit() {
        StringBuilder label = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            label.append("Begriff").append(i).append(' ');
        }
        String query = ConceptPlanNodes.baseQuery(label.toString(), "Eltern",
                Arrays.asList("eins", "zwei"), Collections.<String>emptyList());
        assertTrue(query.length() <= ConceptQueryPlan.MAX_QUERY_LENGTH);
        assertFalse(query.endsWith(" "));
    }

    @Test
    public void aRenamedCardKeepsItsSidecarId() {
        ConceptIdentity identity = ConceptIdentity.mintFor(JsonParser.parseString(CONCEPT));
        String sidecar = identity.stampedJson(1L, "hash");
        String renamed = CONCEPT.replace("Modulsystem", "JPMS-Layer");
        List<ConceptQueryPlan.Node> before = ConceptPlanNodes.of(CONCEPT, CONCEPT, sidecar, MISSION,
                Collections.<String>emptyList());
        List<ConceptQueryPlan.Node> after = ConceptPlanNodes.of(renamed, renamed, sidecar, MISSION,
                Collections.<String>emptyList());
        assertEquals(before.get(2).getId(), after.get(2).getId());
        assertEquals("JPMS-Layer", after.get(2).getLabel());
        assertFalse(before.get(2).getBaseQuery().equals(after.get(2).getBaseQuery()));
        assertEquals(before.get(1).getBaseQuery(), after.get(1).getBaseQuery());
    }

    /** Round 6T: the mission's exclusions as a card of their own became a theme ("Ausschlüsse Balkonkraftwerke ..."). */
    @Test
    public void aCardHoldingTheMissionsExclusionsIsNoNodeAndTheOtherNodesStayAsTheyWere() {
        String mission = "Erstelle ein Praxisbuch über Balkonkraftwerke: Technik, Recht und Wirtschaftlichkeit. "
                + "Große Dachanlagen und Inselanlagen gehören nicht zum Buch.";
        List<ConceptQueryPlan.Node> nodes = ConceptPlanNodes.of(ExclusionCardsTest.ROUND_6T,
                ExclusionCardsTest.ROUND_6T, null, mission, Collections.<String>emptyList());
        assertEquals(Arrays.asList("Technik und Komponenten", "Rechtliche Regeln und Normen",
                "Wirtschaftlichkeit und Förderung", "Montage und Sicherheit"), labels(nodes));
        for (ConceptQueryPlan.Node node : nodes) {
            assertFalse(node.getBaseQuery(), node.getBaseQuery().contains("Ausschlüsse"));
        }
        // the same concept without the card gives the same nodes, ids and base queries
        String without = ExclusionCardsTest.ROUND_6T.replace(",\"Ausschlüsse\":[]", "");
        List<ConceptQueryPlan.Node> plain = ConceptPlanNodes.of(without, without, null, mission,
                Collections.<String>emptyList());
        assertEquals(plain.size(), nodes.size());
        for (int i = 0; i < nodes.size(); i++) {
            assertEquals(plain.get(i).getId(), nodes.get(i).getId());
            assertEquals(plain.get(i).getBaseQuery(), nodes.get(i).getBaseQuery());
        }

        // a first-level exclusion card is left out with its sub-cards; a nested "Ausschlüsse" is a theme
        List<String> deep = labels(ConceptPlanNodes.of(ExclusionCardsTest.WITH_SUB_CARDS,
                ExclusionCardsTest.WITH_SUB_CARDS, null, mission, Collections.<String>emptyList()));
        assertEquals(Arrays.asList("Technik", "Wechselrichter", "Speicher", "Versicherung und Haftung",
                "Ausschlüsse", "Grobe Fahrlässigkeit"), deep);
        // a mission that leaves nothing out keeps the card a theme
        assertTrue(labels(ConceptPlanNodes.of(ExclusionCardsTest.ROUND_6T, ExclusionCardsTest.ROUND_6T, null,
                "Ein Praxisbuch über Balkonkraftwerke.", Collections.<String>emptyList())).contains("Ausschlüsse"));
    }

    static List<String> labels(List<ConceptQueryPlan.Node> nodes) {
        String[] out = new String[nodes.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = nodes.get(i).getLabel();
        }
        return Arrays.asList(out);
    }
}
