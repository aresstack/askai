package com.aresstack.askai.research.plan;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** A card that holds what the mission leaves out is no theme of the search plan (round 6T, "Ausschlüsse"). */
public class ExclusionCardsTest {

    /** The concept of round 6T (gemma4:12b): the mission's exclusions as a first-level card without sub-cards. */
    static final String ROUND_6T = "{\"title\":\"Balkonkraftwerke: Technik, Recht und Wirtschaftlichkeit\","
            + "\"subtitle\":\"\",\"concept\":[{\"Technik und Komponenten\":[],\"Rechtliche Regeln und Normen\":[],"
            + "\"Wirtschaftlichkeit und Förderung\":[],\"Montage und Sicherheit\":[],\"Ausschlüsse\":[]}]}";

    static final String WITH_SUB_CARDS = "{\"title\":\"B\",\"subtitle\":\"\",\"concept\":[{\"Technik\":[\"Wechselrichter\"],"
            + "\"Nicht Teil des Buchs\":[{\"Große Dachanlagen\":[\"Freiflächen\"]},\"Inselanlagen\"]},"
            + "{\"Recht\":[{\"Out of scope\":[\"Gewerbe\",\"inselanlagen\"]}]}]}";

    @Test
    public void aTitleMadeOfAnExclusionWordAndWordsAboutTheBookIsAnExclusionCard() {
        for (String title : Arrays.asList("Ausschlüsse", "Ausschluss", "AUSSCHLÜSSE", "Ausschluesse",
                "Ausschlüsse und Abgrenzung", "Abgrenzung und Ausschlüsse", "Was nicht Teil des Buchs ist",
                "Nicht Teil des Ratgebers", "Außerhalb des Umfangs", "Ausserhalb des Rahmens", "Ausgeschlossene Themen",
                "Bewusst ausgeschlossen", "Nicht behandelt", "Kein Thema dieses Buches", "Ausschlüsse (nicht Teil des Buchs)",
                "Ausschlüsse: große Dachanlagen und Inselanlagen", "Exclusions", "Exclusion", "Out of scope",
                "Out of Scope Topics", "Not covered", "Not covered in this book", "Topics excluded from this guide",
                " Ausschlüsse ")) {
            assertTrue(title, ExclusionCards.isExclusionCard(title));
        }
    }

    @Test
    public void anExclusionWordInsideASubjectStaysATheme() {
        for (String title : Arrays.asList("Haftungsausschluss", "Ausschlüsse der Hausratversicherung",
                "Gewährleistungsausschlüsse", "Versicherung: Ausschlüsse", "ausschließlich Mieter",
                "Ausschließlichkeit", "Netzanschluss und Anmeldung", "Anschluss", "Außerhalb der Saison: Ertrag im Winter",
                "Montage außerhalb des Balkons", "Nicht", "Thema", "Technik und Komponenten",
                "Rechtliche Regeln und Normen", "Wirtschaftlichkeit und Förderung", "Montage und Sicherheit",
                "Excluded loads in insurance", "Outside installation", "Scope", "Abgrenzung", "Grenzen der Einspeisung",
                "", "   ", ":")) {
            assertFalse(title, ExclusionCards.isExclusionCard(title));
        }
        assertFalse(ExclusionCards.isExclusionCard(null));
    }

    @Test
    public void theCardsAndTheirSubCardsAreFoundAtAnyLevel() {
        assertEquals(Collections.singletonList("Ausschlüsse"), ExclusionCards.cards(ROUND_6T));
        assertTrue("an empty exclusion card has no terms", ExclusionCards.terms(ROUND_6T).isEmpty());

        assertEquals(Arrays.asList("Nicht Teil des Buchs", "Out of scope"), ExclusionCards.cards(WITH_SUB_CARDS));
        // every sub-card at every level, each once whatever its case; never the exclusion title itself
        assertEquals(Arrays.asList("Große Dachanlagen", "Freiflächen", "Inselanlagen", "Gewerbe"),
                ExclusionCards.terms(WITH_SUB_CARDS));
        assertTrue(ExclusionCards.cards("not json").isEmpty());
        assertTrue(ExclusionCards.terms(null).isEmpty());
    }

    @Test
    public void onlyTermsNotYetPresentAreAddedWhateverTheirCase() {
        assertEquals(Collections.singletonList("Inselanlagen"), ExclusionCards.missing(
                Arrays.asList("Große Dachanlagen", "Inselanlagen", "inselanlagen"),
                Arrays.asList("große dachanlagen ", "Gewerbe")));
        assertTrue(ExclusionCards.missing(Collections.<String>emptyList(), null).isEmpty());
    }

    @Test
    public void theSubmitLineNamesTheCardAndOnlyTheSubCardsOnTheBlacklist() {
        assertNull(ExclusionCards.submitLine(true, Collections.<String>emptyList(), Collections.<String>emptyList()));
        assertEquals("Die Karte „Ausschlüsse“ nimmt der Suchplan als Ausschlüsse der Mission, nicht als Thema: "
                        + "keine Suche, keine Deckung, keine Primärquelle.",
                ExclusionCards.submitLine(true, Collections.singletonList("Ausschlüsse"),
                        Collections.<String>emptyList()));
        assertEquals("Die Karten „Nicht Teil des Buchs“, „Out of scope“ nimmt der Suchplan als Ausschlüsse der "
                        + "Mission, nicht als Thema: keine Suche, keine Deckung, keine Primärquelle. Ihre Unterpunkte "
                        + "stehen in der Sperrliste: Große Dachanlagen, Inselanlagen.",
                ExclusionCards.submitLine(true, Arrays.asList("Nicht Teil des Buchs", "Out of scope"),
                        Arrays.asList("Große Dachanlagen", "Inselanlagen")));
        assertEquals("The search plan takes the card \"Exclusions\" as the mission's exclusions, not as a theme: "
                        + "no search, no coverage, no primary source. Its sub-cards are on the blacklist: Off-grid.",
                ExclusionCards.submitLine(false, Collections.singletonList("Exclusions"),
                        Collections.singletonList("Off-grid")));
    }
}
