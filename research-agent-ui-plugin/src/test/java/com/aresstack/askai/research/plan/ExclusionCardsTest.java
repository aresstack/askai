package com.aresstack.askai.research.plan;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** A first-level card that holds what the mission leaves out is no theme of the search plan (round 6T). */
public class ExclusionCardsTest {

    /** The concept of round 6T (gemma4:12b): the mission's exclusions as a first-level card without sub-cards. */
    static final String ROUND_6T = "{\"title\":\"Balkonkraftwerke: Technik, Recht und Wirtschaftlichkeit\","
            + "\"subtitle\":\"\",\"concept\":[{\"Technik und Komponenten\":[],\"Rechtliche Regeln und Normen\":[],"
            + "\"Wirtschaftlichkeit und Förderung\":[],\"Montage und Sicherheit\":[],\"Ausschlüsse\":[]}]}";

    /** The closing sentences of the round 6T mission. */
    static final String MISSION_6T = "Vier Hauptthemen: (1) Technik und Komponenten von Steckersolargeräten, (2) "
            + "Rechtliche Regeln, Anmeldung und Normen in Deutschland, (3) Wirtschaftlichkeit mit Kosten, Ertrag und "
            + "Förderung, (4) Montage, Sicherheit und typische Fehler in der Praxis. Große Dachanlagen und "
            + "Inselanlagen gehören nicht zum Buch.";

    /** Sub-cards, a nested "Ausschlüsse" that is a theme, and a sub-card named like a theme card elsewhere. */
    static final String WITH_SUB_CARDS = "{\"title\":\"B\",\"subtitle\":\"\",\"concept\":["
            + "{\"Technik\":[\"Wechselrichter\",\"Speicher\"]},"
            + "{\"Versicherung und Haftung\":[{\"Ausschlüsse\":[\"Grobe Fahrlässigkeit\"]}]},"
            + "{\"Nicht Teil des Buchs\":[{\"Große Dachanlagen\":[\"Freiflächen\"]},\"Inselanlagen\",\"speicher\","
            + "\"inselanlagen\"]},"
            + "\"Out of scope\"]}";

    @Test
    public void aTitleMadeOfAnExclusionWordAndWordsAboutTheBookIsAnExclusionTitle() {
        for (String title : Arrays.asList("Ausschlüsse", "Ausschluss", "AUSSCHLÜSSE", "Ausschluesse",
                "Ausschlüsse und Abgrenzung", "Abgrenzung und Ausschlüsse", "Grenzen und Ausschlüsse",
                "Was nicht Teil des Buchs ist", "Nicht Teil des Ratgebers", "Außerhalb des Umfangs",
                "Ausserhalb des Rahmens", "Außerhalb des Fokus", "Außerhalb des Buchumfangs", "Ausgeschlossene Themen",
                "Ausgeschlossene Aspekte", "Bewusst ausgeschlossen", "Ausgenommen", "Ausgenommene Themen",
                "Ausgeklammert", "Nicht behandelt", "Nicht behandelte Themen", "Nicht abgedeckte Themen",
                "Nicht berücksichtigt", "Nicht im Buch", "Nicht im Fokus", "Kein Thema dieses Buches",
                "Was das Buch nicht behandelt", "Ausschlüsse (nicht Teil des Buchs)",
                "Ausschlüsse (große Dachanlagen, Inselanlagen)", "Ausschlüsse: große Dachanlagen und Inselanlagen",
                "Ausschlüsse – große Dachanlagen", "Out of scope — rooftop systems", "Out of scope (large rooftop)",
                "Abgrenzung: was nicht behandelt wird", "Hinweis: Ausschlüsse", "Kapitel 6: Ausschlüsse",
                "4. Ausschlüsse", "6. Out of scope", "Exclusions", "Exclusion", "Exclusions and limitations",
                "Out of scope", "Out-of-scope", "Out of Scope Topics", "Beyond scope", "Beyond the scope",
                "Not in scope", "Not in this book", "Not covered", "Not covered here", "Not covered in this book",
                "What this book does not cover", "Topics excluded from this guide", "Non-goals", " Ausschlüsse ",
                "Kapitel 6: Ausschlüsse (Steuerrecht)", "Hinweis: Ausschlüsse: Steuern", "Ausschlüsse—Steuern",
                "Ausschlüsse–Steuern", "Ausschlüsse [Steuern]", "Ausschlüsse / Steuern", "VI. Ausschlüsse",
                "Teil 6: Ausschlüsse", "Part 6: Out of scope", "Anhang: Ausschlüsse", "Was der Ratgeber nicht abdeckt",
                "Was nicht in den Ratgeber gehört", "Nicht-Ziele", "Nicht Ziel des Buchs")) {
            assertTrue(title, ExclusionCards.isExclusionTitle(title));
        }
    }

    @Test
    public void anExclusionWordInsideASubjectStaysATheme() {
        for (String title : Arrays.asList("Haftungsausschluss", "Ausschlüsse der Hausratversicherung",
                "Gewährleistungsausschlüsse", "Versicherung: Ausschlüsse", "Ausschlusskriterien",
                "ausschließlich Mieter", "Ausschließlichkeit", "Netzanschluss und Anmeldung", "Anschluss",
                "Außerhalb der Saison: Ertrag im Winter", "Montage außerhalb des Balkons", "Nicht genehmigte Anlagen",
                "Nicht", "Thema", "Technik und Komponenten", "Rechtliche Regeln und Normen",
                "Wirtschaftlichkeit und Förderung", "Montage und Sicherheit", "Excluded loads in insurance",
                "Outside", "The outside", "Outside areas", "Scope", "Abgrenzung", "Grenzen der Einspeisung",
                "Kapitel 6", "", "   ", ":", "(", "Keine Hinweise", "Kein Bereich", "Nicht hier", "Teil 6", "Anhang",
                "VI.", "Hinweis:", "Kapitel 6: Steuern (Ausschlüsse)", "Steuern / Ausschlüsse")) {
            assertFalse(title, ExclusionCards.isExclusionTitle(title));
        }
        assertFalse(ExclusionCards.isExclusionTitle(null));
    }

    @Test
    public void onlyAMissionThatLeavesSomethingOutLetsACardBeItsExclusions() {
        for (String mission : Arrays.asList(MISSION_6T, "Inselanlagen sind kein Thema.",
                "Nicht behandelt werden große Dachanlagen.", "Große Dachanlagen sind ausgeschlossen.",
                "Das Buch ist keine Anleitung zum Selbstbau.", "Large rooftop systems are not covered.",
                "Off-grid systems are out of scope.", "Rooftop systems are beyond the scope of this book.",
                "Excluding off-grid systems.",
                // round 6T review: "ohne", "außer", "außen vor", "kein X" leave things out too
                "Mietrecht für private Mieter in Deutschland, ohne Gewerbemiete und ohne Steuerfragen.",
                "Balkonkraftwerke für Mieter, außer Inselanlagen.", "Dachanlagen bleiben außen vor.",
                "Kein Steuerrecht.", "Inselanlagen behandelt das Buch nicht.", "Gewerbe gehört nicht zu den Themen.",
                "Without off-grid systems.", "Balkonkraftwerke. No rooftop systems.")) {
            assertTrue(mission, ExclusionCards.missionExcludes(mission));
        }
        for (String mission : Arrays.asList("Ein Ratgeber zur Hausratversicherung: Leistungen, Ausschlüsse, "
                        + "Kündigung.", "Was die Versicherung zahlt und was nicht.",
                "Das Buch behandelt nicht nur die Technik, sondern auch das Recht.",
                "Das Buch soll nicht zu technisch sein.", "Das Buch soll nicht bloß Technik erklären.",
                "Nicht mehr als 200 Seiten.", "Not only for tenants.", "Not too technical, please.", "", null)) {
            assertFalse(String.valueOf(mission), ExclusionCards.missionExcludes(mission));
        }
    }

    @Test
    public void aMissionThatNamesTheExclusionNounAsASubjectKeepsTheCardATheme() {
        String insurance = "Ein Ratgeber zur Hausratversicherung: Leistungen, Ausschlüsse und Kündigung. "
                + "Gewerbliche Policen gehören nicht zum Buch.";
        assertTrue(ExclusionCards.missionExcludes(insurance));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", insurance));
        assertFalse(ExclusionCards.isExclusionCard("Grenzen und Ausschlüsse", insurance));
        // as a heading of the mission's own exclusions the noun is no subject
        String heading = "Ein Praxisbuch über Balkonkraftwerke. Ausschlüsse: große Dachanlagen, nicht zum Buch.";
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", heading));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", MISSION_6T));
        assertFalse("no exclusion in the mission", ExclusionCards.isExclusionCard("Ausschlüsse", "Balkonkraftwerke."));
        // the noun at a word's end or in another form is the subject too; alone before a dash it heads a list
        String disability = "Ein Ratgeber zur Berufsunfähigkeitsversicherung: Gesundheitsfragen, Leistungsausschlüsse "
                + "und Nachprüfung. Beamte sind nicht Teil des Buchs.";
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", disability));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse",
                "Hausratversicherung: wann greift ein Ausschluss? Gewerbe ist kein Thema."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse",
                "Ein Praxisbuch über Balkonkraftwerke. Ausschlüsse – große Dachanlagen und Inselanlagen."));
        assertTrue(ExclusionCards.isExclusionCard("Out of scope", disability));
    }

    @Test
    public void aSubCardTheMissionNamesAsItsSubjectKeepsTheCardATheme() {
        // the insurance guide's exclusions are what the book is about: the mission names them where it leaves
        // nothing out
        String household = "Ein Ratgeber zur Hausratversicherung: was sie bei grober Fahrlässigkeit und "
                + "Kriegsschäden zahlt. Gewerbliche Policen gehören nicht zum Buch.";
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse",
                Arrays.asList("Grobe Fahrlässigkeit", "Kriegsschäden"), household));
        ExclusionCards.Found found = ExclusionCards.of("{\"concept\":[{\"Leistungen\":[]},{\"Ausschlüsse\":"
                + "[\"Grobe Fahrlässigkeit\",\"Kriegsschäden\"]}]}", household);
        assertTrue(found.getCards().isEmpty());
        assertTrue(found.getTerms().isEmpty());
        // the things the mission leaves out stand in the sentence that leaves them out
        String rent = "Mietrecht für private Mieter in Deutschland, ohne Gewerbemiete und ohne Steuerfragen.";
        ExclusionCards.Found rentFound = ExclusionCards.of("{\"concept\":[{\"Mietvertrag\":[\"Kaution\"]},"
                + "{\"Ausschlüsse\":[\"Gewerbemiete\",\"Steuerfragen\"]}]}", rent);
        assertEquals(Collections.singletonList("Ausschlüsse"), rentFound.getCards());
        assertEquals(Arrays.asList("Gewerbemiete", "Steuerfragen"), rentFound.getTerms());
        assertTrue(ExclusionCards.isExclusionCard("Nicht Teil des Buchs", Arrays.asList("Große Dachanlagen"),
                MISSION_6T));
    }

    @Test
    public void aSubCardThatAThemeCardNamesInItsTitleIsNoTerm() {
        ExclusionCards.Found found = ExclusionCards.of("{\"concept\":["
                + "{\"Steuern bei Vermietung\":[\"Werbungskosten\"]},{\"Ausschlüsse\":[\"Steuern\",\"Gewerbemiete\",\"Werbungskosten\",\"-\"]}]}",
                "Vermietung für private Vermieter, ohne Gewerbemiete.");
        assertEquals(Collections.singletonList("Ausschlüsse"), found.getCards());
        assertEquals(Collections.singletonList("Gewerbemiete"), found.getTerms());
        assertEquals(Arrays.asList("Steuern", "Werbungskosten"), found.getSkipped());
    }

    @Test
    public void onlyFirstLevelCardsCountAndTheirDirectSubCardsAreTheTerms() {
        ExclusionCards.Found sixT = ExclusionCards.of(ROUND_6T, MISSION_6T);
        assertEquals(Collections.singletonList("Ausschlüsse"), sixT.getCards());
        assertTrue("an empty exclusion card has no terms", sixT.getTerms().isEmpty());
        assertTrue(ExclusionCards.of(ROUND_6T, "Balkonkraftwerke für Mieter.").getCards().isEmpty());

        ExclusionCards.Found found = ExclusionCards.of(WITH_SUB_CARDS, MISSION_6T);
        // the nested insurance card is a theme; a first-level plain item counts too
        assertEquals(Arrays.asList("Nicht Teil des Buchs", "Out of scope"), found.getCards());
        // direct sub-cards only, each once; "speicher" names a theme card elsewhere and stays off
        assertEquals(Arrays.asList("Große Dachanlagen", "Inselanlagen"), found.getTerms());
        assertEquals(Collections.singletonList("speicher"), found.getSkipped());
        assertTrue(ExclusionCards.of("not json", MISSION_6T).getCards().isEmpty());
        assertTrue(ExclusionCards.of(null, null).getTerms().isEmpty());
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
        assertEquals("Der Suchplan behandelt die Karte „Ausschlüsse“ als das, was die Mission ausschließt, nicht als "
                        + "Thema: keine Suche, keine Abdeckungsprüfung, keine Primärquelle.",
                ExclusionCards.submitLine(true, Collections.singletonList("Ausschlüsse"),
                        Collections.<String>emptyList()));
        assertEquals("Der Suchplan behandelt die Karten „Nicht Teil des Buchs“, „Out of scope“ als das, was die "
                        + "Mission ausschließt, nicht als Thema: keine Suche, keine Abdeckungsprüfung, keine "
                        + "Primärquelle. Ihre Unterkarten stehen auf der Sperrliste: Große Dachanlagen, Inselanlagen.",
                ExclusionCards.submitLine(true, Arrays.asList("Nicht Teil des Buchs", "Out of scope"),
                        Arrays.asList("Große Dachanlagen", "Inselanlagen")));
        assertEquals("The search plan treats the card \"Exclusions\" as what the mission excludes, not as a theme: "
                        + "no search, no coverage check, no primary source. Its sub-cards are on the blacklist: "
                        + "Off-grid.",
                ExclusionCards.submitLine(false, Collections.singletonList("Exclusions"),
                        Collections.singletonList("Off-grid")));
    }
}
