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
                "Was nicht in den Ratgeber gehört", "Nicht-Ziele", "Nicht Ziel des Buchs", "Was nicht ins Buch gehört",
                "Was wir nicht behandeln", "Was nicht im Buch steht", "What's not covered", "What we won't cover",
                "Topics we don't cover", "Out of scope for this book", "Outside the scope of this book")) {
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
                "VI.", "Hinweis:", "Kapitel 6: Steuern (Ausschlüsse)", "Steuern / Ausschlüsse",
                // a closing chapter of further reading, not what the book leaves out
                "Beyond the Book", "Beyond the Book: Further Reading", "Beyond this guide: next steps",
                "Was nicht im Vertrag steht", "Not for beginners")) {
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
                "Without off-grid systems.", "Balkonkraftwerke. No rooftop systems.",
                "It doesn't cover off-grid systems.", "Off-grid systems aren’t covered.",
                "Es behandelt weder Inselanlagen noch Dachanlagen.", "Kubernetes is outside the scope of this book.",
                "Ein Ratgeber für Mieter.\nAusschlüsse:\n- Gewerbemiete")) {
            assertTrue(mission, ExclusionCards.missionExcludes(mission));
        }
        for (String mission : Arrays.asList("Ein Ratgeber zur Hausratversicherung: Leistungen, Ausschlüsse, "
                        + "Kündigung.", "Was die Versicherung zahlt und was nicht.",
                "Das Buch behandelt nicht nur die Technik, sondern auch das Recht.",
                "Das Buch soll nicht zu technisch sein.", "Das Buch soll nicht bloß Technik erklären.",
                "Nicht mehr als 200 Seiten.", "Not only for tenants.", "Not too technical, please.",
                // what a policy does not pay is the subject of an insurance guide
                "Die Versicherung zahlt nicht bei grober Fahrlässigkeit.",
                "Ein Ratgeber zur Reiseversicherung: was abgedeckt ist und was nicht abgedeckt ist.",
                "A no-nonsense guide to homeowners insurance.", "Ein Ratgeber zur Zahnzusatzversicherung: was "
                        + "ausgeschlossen ist und welche Wartezeiten gelten.", "", null)) {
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
        for (String mission : Arrays.asList(
                "Ein Ratgeber zu Versicherungsbedingungen: Ausschlussklauseln, Obliegenheiten, Fristen. Keine "
                        + "Kfz-Versicherung.",
                "Ein Ratgeber zur Berufsunfähigkeitsversicherung: die Folgen eines Leistungsausschlusses. Beamte sind "
                        + "nicht Teil des Buchs.",
                "Ein Ratgeber für Patienten zu klinischen Studien: Ein- und Ausschlusskriterien. Nicht für Forschende.",
                "Ein Ratgeber zum Mietrecht für Mieter unter Ausschluss des Gewerbemietrechts. Keine Steuerfragen.")) {
            assertFalse(mission, ExclusionCards.isExclusionCard("Ausschlüsse", mission));
        }
        // a heading of the mission's own exclusions, bold or with a note, is no use of the noun
        for (String mission : Arrays.asList("Ein Ratgeber zum Mietrecht für Mieter. **Ausschlüsse**: Gewerbemiete.",
                "Ein Ratgeber zum Mietrecht für Mieter. Ausschlüsse (nicht behandelt): Gewerbemiete und Steuerfragen.",
                "Ein Ratgeber zum Mietrecht für Mieter. Ausschlüsse des Buchs: Gewerbemiete und Steuerfragen.",
                "Ein Praxisbuch über Balkonkraftwerke.\n## Ausschlüsse\n- große Dachanlagen")) {
            assertTrue(mission, ExclusionCards.isExclusionCard("Ausschlüsse", mission));
        }
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse",
                "Ein Ratgeber zur Hausratversicherung: Leistungen und Ausschlüsse: was die Police zahlt. Gewerbe ist "
                        + "kein Thema."));
    }

    @Test
    public void aCardWithSubCardsCountsOnlyWhenTheMissionLeavesMostOfThemOutByName() {
        // an insurance guide's "Ausschlüsse": the only negations are about style, audience or another policy
        for (String mission : Arrays.asList("Ein Ratgeber zur Hausratversicherung für Studierende, ohne Fachchinesisch.",
                "Ein Ratgeber zur Hausratversicherung. Nicht für Makler.",
                "Ein Ratgeber zur Hausratversicherung. Gewerbliche Policen sind nicht Thema des Buchs.")) {
            ExclusionCards.Found found = ExclusionCards.of("{\"concept\":[{\"Leistungen\":[\"Feuer\"]},"
                    + "{\"Ausschlüsse\":[\"Grobe Fahrlässigkeit\",\"Hochwasser\"]}]}", mission);
            assertTrue(mission, found.getCards().isEmpty());
            assertTrue(mission, found.getTerms().isEmpty());
        }
        // what the mission leaves out by name goes to the blacklist, the rest of the card does not
        ExclusionCards.Found solar = ExclusionCards.of("{\"concept\":[{\"Technik\":[\"Module\"]},{\"Ausschlüsse\":"
                + "[\"Große Dachanlagen\",\"Inselanlagen\",\"Anlagen über 800 Watt\"]}]}", "Ein Praxisbuch über "
                + "Balkonkraftwerke bis 800 Watt für Mieter: Anlagen, Technik, Recht. Große Dachanlagen und "
                + "Inselanlagen gehören nicht zum Buch.");
        assertEquals(Collections.singletonList("Ausschlüsse"), solar.getCards());
        assertEquals(Arrays.asList("Große Dachanlagen", "Inselanlagen"), solar.getTerms());
        assertEquals(Collections.singletonList("Anlagen über 800 Watt"), solar.getSkipped());
        // sub-cards in other words than the mission's keep the card a theme: researched, nothing blacklisted
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Dachanlagen über 10 kWp",
                "Off-Grid-Systeme"), MISSION_6T));
        // a word that only holds the exclusion noun gives way to sub-cards the mission leaves out by name
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Gewerbemiete", "Steuerfragen"),
                "Ein Ratgeber zum Mietrecht für private Mieter: Mietvertrag, Kaution, Kündigungsausschluss. "
                        + "Gewerbemiete und Steuerfragen sind nicht Teil des Buchs."));
    }

    @Test
    public void theMissionIsReadBySentencesHeadingsAndListLines() {
        java.util.List<String> two = Arrays.asList("Gewerbemiete", "Steuerfragen");
        for (String mission : Arrays.asList("Mietrecht für private Mieter.\nAusschlüsse:\n- Gewerbemiete\n- Steuerfragen",
                "Mietrecht für private Mieter.\nNicht behandelt werden:\n* Gewerbemiete\n* Steuerfragen",
                "Mietrecht für private Mieter. Nicht behandelt werden u. a. Gewerbemiete und Steuerfragen.",
                "Mietrecht für private Mieter. Ausgeschlossen sind z. B. Gewerbemiete und Steuerfragen.",
                "Mietrecht für private Mieter, ohne Gewerbemiete, Steuerfragen und Untermiete.",
                "Mietrecht für private Mieter. Gewerbemiete, Untermiete und Steuerfragen gehören nicht zum Buch.",
                "Mietrecht für private Mieter. Es behandelt weder Gewerbemiete noch Steuerfragen.",
                "Mietrecht für private Mieter. Gewerbemiete und Steuerfragen bleiben außen vor.")) {
            assertTrue(mission, ExclusionCards.isExclusionCard("Ausschlüsse", two, mission));
        }
        assertEquals(Arrays.asList("Systems above 0.8 kW", "Off-grid systems"), ExclusionCards.of("{\"concept\":["
                + "{\"Out of scope\":[\"Systems above 0.8 kW\",\"Off-grid systems\"]}]}", "A practical guide to plug-in "
                + "solar for tenants. Systems above 0.8 kW and off-grid systems are out of scope.").getTerms());
        // a list under a heading that excludes nothing, a question about what is paid, a style note before a colon
        // or a list before a statement of its own name the subject
        java.util.List<String> perils = Arrays.asList("Grobe Fahrlässigkeit", "Kriegsschäden");
        for (String mission : Arrays.asList("Hausratversicherung.\nThemen:\n- grobe Fahrlässigkeit\n- Kriegsschäden\n"
                        + "Gewerbe ist kein Thema.",
                "Ein Ratgeber zur Hausratversicherung für Leser ohne Vorkenntnisse: Leistungen, grobe Fahrlässigkeit, "
                        + "Kriegsschäden und Kündigung.",
                "Ein Ratgeber ohne juristische Fachsprache: was die Hausratversicherung bei grober Fahrlässigkeit und "
                        + "Kriegsschäden zahlt.",
                "Ein Ratgeber zur Hausratversicherung: was sie bei grober Fahrlässigkeit und Kriegsschäden zahlt, ohne "
                        + "gewerbliche Policen.",
                "Ein Ratgeber für Einsteiger ohne Fachwissen, der Leistungen, grobe Fahrlässigkeit und Kriegsschäden "
                        + "erklärt.",
                "Der Ratgeber erklärt: Leistungen, grobe Fahrlässigkeit und Kriegsschäden, gewerbliche Policen sind "
                        + "kein Thema.",
                "Der Ratgeber erklärt: Leistungen, grobe Fahrlässigkeit und Kriegsschäden; gewerbliche Policen sind "
                        + "kein Thema.",
                "Ein Ratgeber zur Hausratversicherung. Die Versicherung zahlt nicht bei grober Fahrlässigkeit und "
                        + "Kriegsschäden.")) {
            assertFalse(mission, ExclusionCards.isExclusionCard("Ausschlüsse", perils, mission));
        }
    }

    @Test
    public void aSubCardIsNamedByItsWordsNotByAPrefixOfThem() {
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Diabetes Typ 1"),
                "Ein Ratgeber zu Diabetes Typ 2 für Erwachsene. Diabetes Typ 1 ist nicht Teil des Buchs."));
        assertTrue(ExclusionCards.isExclusionCard("Out of scope", Collections.singletonList("Python 2"),
                "A beginner's book on Python 3. Python 2 isn't covered."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Kindergeld"),
                "Ein Ratgeber für Familien mit Kindern. Kindergeld ist kein Thema."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Steuerstrafrecht"),
                "Ein Ratgeber zu Steuern für private Vermieter. Steuerstrafrecht ist nicht Teil des Buchs."));
        // endings and umlauts may differ
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Kriegsschäden"),
                "Ein Ratgeber zur Hausratversicherung: was sie bei einem Kriegsschaden zahlt. Gewerbe ist kein Thema."));
    }

    @Test
    public void aQuestionAboutWhatIsCoveredNamesTheSubject() {
        assertFalse(ExclusionCards.isExclusionCard("Was nicht abgedeckt ist",
                "Ein Ratgeber zur Reiseversicherung: was abgedeckt ist, was nicht abgedeckt ist. Kreuzfahrten sind "
                        + "nicht Thema des Buchs."));
        assertFalse(ExclusionCards.isExclusionCard("Not covered", Arrays.asList("Racing", "Commercial use"),
                "A guide to car insurance for new drivers: what is covered and how to claim. It is not legal advice."));
        assertFalse(ExclusionCards.isExclusionCard("What is not covered", Arrays.asList("Pre-existing conditions",
                "Extreme sports"), "A practical guide to travel insurance: what is covered, what is not covered, and "
                + "how to file a claim."));
        assertTrue(ExclusionCards.isExclusionCard("Not covered", Collections.singletonList("Kubernetes"),
                "Docker Compose is covered in depth. Kubernetes is not covered."));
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
    public void anOutlineOrATopicListThatNamesTheExclusionNounKeepsTheCardATheme() {
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", "Ein Ratgeber zur Hausratversicherung für Mieter."
                + "\nGliederung:\n1. Leistungen\n2. Ausschlüsse\n3. Kündigung"));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", "A guide to pet insurance for first-time dog owners."
                + "\n- Chapters: coverage, claims, exclusions\n- Tone: friendly\n- Audience: new owners"));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", "Ein Ratgeber zur Hausratversicherung. Themen: "
                + "Leistungen, Fristen, Ausschlüsse – alles verständlich erklärt."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", "A practical guide to renters insurance.\nThe book "
                + "should explain deductibles, claims, and exclusions.\n- Audience: college students\n- Length: 100 pages"));
        // a sibling bullet below a heading without a colon is an outline item; Nebenkosten is a focus
        assertTrue(ExclusionCards.of("{\"concept\":[{\"Mietvertrag\":[\"Kaution\"]},{\"Nicht im Buch\":"
                + "[\"Gewerbemiete\",\"Nebenkosten\"]}]}", "Ratgeber Mietrecht für Mieter.\n- Nicht behandelt:\n"
                + "  - Gewerbemiete\n  - Steuerrecht\n- Schwerpunkte: Kündigung, Nebenkosten, Kaution").getCards().isEmpty());
        // a heading with its items below it, or with a colon, still counts
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Gewerbemiete"),
                "Ratgeber Mietrecht für Mieter.\n- Ausschlüsse\n  - Gewerbemiete\n- Ton: locker"));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Gewerbemiete"),
                "Ein Ratgeber für Mieter, Ausschlüsse: Gewerbemiete"));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Gewerbemiete"),
                "Thema: Mietrecht, Zielgruppe: Mieter, Ausschlüsse: Gewerbemiete"));
    }

    @Test
    public void aFactAboutWhatAPolicyOrAFundExcludesIsNoScopeStatement() {
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Pre-existing conditions",
                "Extreme sports"), "A guide to travel insurance for backpackers: what policies cover, how to compare "
                + "them, and how to claim. Pre-existing conditions and extreme sports are typically excluded."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorsatz", "Kriegsschäden"),
                "Ein Ratgeber zur Hausratversicherung: welche Schäden sie zahlt und wie man sie meldet. Vorsatz und "
                        + "Kriegsschäden sind immer ausgeschlossen."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Gewährleistung"),
                "Ein Ratgeber für Online-Händler zum Kaufrecht. Die Gewährleistung darf gegenüber Verbrauchern nicht "
                        + "ausgeschlossen werden."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Tobacco", "Weapons", "Coal"),
                "A guide to ESG investing for retail investors. Most ESG funds exclude tobacco, weapons and coal, but "
                        + "rules differ."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Zahnbehandlung",
                "Chefarztbehandlung"), "Ein Ratgeber zur privaten Krankenversicherung für Beamte. Der Basistarif "
                + "umfasst keine Chefarztbehandlung und keine Zahnbehandlung."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Vorerkrankungen"),
                "Ein Ratgeber zur Tierkrankenversicherung. Keine Leistung bei Vorerkrankungen."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Flood", "Mold"),
                "A guide to renters insurance for students. The policy does not cover flood or mold, so explain "
                        + "riders."));
        // a style wish is no leaving out
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Flood", "Earthquake"),
                "A guide to homeowners insurance. Don't explain flood and earthquake clauses in legal terms."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Grobe Fahrlässigkeit", "Vorsatz"),
                "Ein Ratgeber zur Hausratversicherung. Wir brauchen keine juristischen Details zu grober "
                        + "Fahrlässigkeit und Vorsatz, aber eine klare Erklärung."));
        assertTrue(ExclusionCards.of("{\"concept\":[{\"Leistungen\":[\"Feuer\"]},{\"Ausschlüsse\":[\"Vorsatz\","
                + "\"Krieg\"]}]}", "Ein Ratgeber zur Hausratversicherung.\nFolgende Schäden sind nicht abgedeckt:\n"
                + "- Vorsatz\n- Krieg").getCards().isEmpty());
        // the book or its authors speaking still leave out
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Steuerrecht"),
                "Ein Ratgeber zum Mietrecht. Das Buch umfasst nicht Steuerrecht."));
        assertTrue(ExclusionCards.isExclusionCard("Out of scope", Collections.singletonList("Off-grid systems"),
                "A guide to rooftop solar for homeowners. We exclude off-grid systems."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Vermieter"),
                "Mietrecht für Mieter. Keine Tipps für Vermieter."));
    }

    @Test
    public void askingWhySomethingIsExcludedOrDescribingItNamesTheSubject() {
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Vorsatz"),
                "Ein Ratgeber zur Hausratversicherung für Mieter. Erkläre, warum Vorsatz ausgeschlossen ist."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Collections.singletonList("Pre-existing conditions"),
                "A guide to travel insurance for retirees. Explain why pre-existing conditions are excluded and how "
                        + "to get cover anyway."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", "A guide to pet insurance: what policies cover, "
                + "what's excluded, and how to claim. Livestock insurance is out of scope."));
        String insurance = "{\"concept\":[{\"Leistungen\":[\"Feuer\"]},{\"Ausschlüsse\":[\"Vorsatz\",\"Krieg\"]}]}";
        assertTrue(ExclusionCards.of(insurance, "Ein Ratgeber zur Hausratversicherung für Studierende.\nSchäden, die "
                + "nicht abgedeckt sind:\n- Vorsatz\n- Krieg").getCards().isEmpty());
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", "Ein Ratgeber zur Hausratversicherung für "
                + "Studierende. Erkläre Leistungen, die nicht abgedeckt sind: Vorsatz, Krieg."));
        // "wie" is "such as"; a relative clause after book words still states the scope
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Steuerrecht", "Gewerbemiete"),
                "Ein Ratgeber für Mieter. Themen wie Steuerrecht oder Gewerbemiete werden nicht behandelt."));
        String rent = "{\"concept\":[{\"Mietvertrag\":[\"Kaution\"]},{\"Ausschlüsse\":[\"Gewerbemiete\","
                + "\"Steuerrecht\"]}]}";
        for (String mission : Arrays.asList(
                "Ein Ratgeber zum Mietrecht für Mieter.\nThemen, die nicht behandelt werden:\n- Gewerbemiete\n"
                        + "- Steuerrecht",
                "Ein Ratgeber zum Mietrecht für Mieter. Folgende Punkte, die nicht behandelt werden: Gewerbemiete, "
                        + "Steuerrecht.",
                "Ein Ratgeber zum Mietrecht für Mieter. Bereiche, die das Buch nicht abdeckt: Gewerbemiete, "
                        + "Steuerrecht.")) {
            assertEquals(mission, Arrays.asList("Gewerbemiete", "Steuerrecht"),
                    ExclusionCards.of(rent, mission).getTerms());
        }
    }

    @Test
    public void aTieNeedsAScopeStatementAndAPriceListIsNoExclusionList() {
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Pregnancy", "Extreme sports"),
                "A guide to travel insurance for young families. Not for pregnant travellers."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Große Dachanlagen",
                "Off-Grid-Systeme"), MISSION_6T));
        assertFalse(ExclusionCards.isExclusionCard("Nicht inbegriffen", Arrays.asList("Ausflüge", "Trinkgelder"),
                "Ein Ratgeber für Pauschalreisen nach Mallorca. Im Preis inbegriffen: Flug, Hotel, Transfer. Nicht "
                        + "inbegriffen: Ausflüge, Trinkgelder."));
        assertFalse(ExclusionCards.isExclusionCard("Not included", Arrays.asList("Excursions", "Tips"),
                "A guide to all-inclusive cruises for families. Included: meals, shows, kids club. Not included: "
                        + "excursions, tips, drinks."));
        // what a book treats and what it does not is a scope
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Gewerbemiete", "Steuerfragen"),
                "Ein Ratgeber für Mieter. Behandelt: Mietvertrag, Kaution. Nicht behandelt: Gewerbemiete, "
                        + "Steuerfragen."));
        assertTrue(ExclusionCards.isExclusionCard("Not covered", Arrays.asList("Kubernetes", "Helm"),
                "A book on Docker.\nCovered: Docker basics, Compose.\nNot covered: Kubernetes, Helm."));
    }

    @Test
    public void theMissionLeavesThingsOutInManyShapes() {
        String rent = "{\"concept\":[{\"Mietvertrag\":[\"Kaution\"]},{\"Ausschlüsse\":[\"Gewerbemiete\","
                + "\"Steuerrecht\"]}]}";
        for (String mission : Arrays.asList(
                "Ein Ratgeber zum Mietrecht für Mieter.\nFolgende Themen gehören nicht zum Buch:\n- Gewerbemiete\n"
                        + "- Steuerrecht",
                "Ein Ratgeber zum Mietrecht für Mieter.\nDas Buch behandelt nicht:\n- Gewerbemiete\n- Steuerrecht",
                "Ein Ratgeber zum Mietrecht für Mieter.\nAusschlüsse (nicht behandelt):\n- Gewerbemiete\n"
                        + "- Steuerrecht",
                "Ein Ratgeber zum Mietrecht für Mieter.\nAusschlüsse:\na) Gewerbemiete\nb) Steuerrecht",
                "Ein Ratgeber zum Mietrecht für Mieter. Das Buch behandelt nicht Gewerbemiete, Steuerrecht oder "
                        + "Erbrecht.",
                "Mietrecht für Mieter.\nNicht behandelt werden:\nGewerbemiete. Steuerrecht.")) {
            assertEquals(mission, Arrays.asList("Gewerbemiete", "Steuerrecht"),
                    ExclusionCards.of(rent, mission).getTerms());
        }
        assertEquals(Arrays.asList("Medicare", "Medicaid", "VA benefits"), ExclusionCards.of("{\"concept\":["
                + "{\"Coverage\":[\"Premiums\"]},{\"Out of scope\":[\"Medicare\",\"Medicaid\",\"VA benefits\"]}]}",
                "A plain-English guide to US health insurance for freelancers. We won't cover Medicare, Medicaid or "
                        + "VA benefits.").getTerms());
        assertEquals(Arrays.asList("Medicare", "Medicaid"), ExclusionCards.of("{\"concept\":[{\"Coverage\":"
                + "[\"Premiums\"]},{\"Out of scope\":[\"Medicare\",\"Medicaid\"]}]}", "A guide to US health "
                + "insurance for freelancers.\nDo not include:\n- Medicare\n- Medicaid").getTerms());
        assertEquals(Arrays.asList("Große Dachanlagen", "Inselanlagen"), ExclusionCards.of("{\"concept\":["
                + "{\"Grundlagen\":[\"Module\"]},{\"Ausschlüsse\":[\"Große Dachanlagen\",\"Inselanlagen\"]}]}",
                "Ein Ratgeber zu Photovoltaik für Einfamilienhäuser. Große Dachanlagen über 30 kWp, Inselanlagen und "
                        + "Balkonkraftwerke gehören nicht zum Buch.").getTerms());
        assertEquals(Arrays.asList("Inselanlagen", "Balkonkraftwerke"), ExclusionCards.of("{\"concept\":["
                + "{\"Grundlagen\":[\"Module\"]},{\"Ausschlüsse\":[\"Inselanlagen\",\"Balkonkraftwerke\"]}]}",
                "Ich möchte einen Ratgeber zu Photovoltaik auf dem Einfamilienhaus. Ich möchte keine Inselanlagen "
                        + "und keine Balkonkraftwerke.").getTerms());
        assertEquals(Arrays.asList("Baking", "Desserts"), ExclusionCards.of("{\"concept\":[{\"Basics\":"
                + "[\"Knife skills\"]},{\"Out of scope\":[\"Baking\",\"Desserts\"]}]}", "A beginner cookbook for "
                + "quick weeknight dinners. Nothing about baking or desserts.").getTerms());
        assertEquals(Arrays.asList("Student visas", "Asylum", "Family reunification"), ExclusionCards.of(
                "{\"concept\":[{\"Antrag\":[\"Formulare\"]},{\"Out of scope\":[\"Student visas\",\"Asylum\","
                        + "\"Family reunification\"]}]}", "A step-by-step guide for skilled workers applying for a "
                        + "German work visa. Student visas and asylum are not covered, nor is family reunification.")
                .getTerms());
        // dots of ordinals, abbreviations and names end no sentence; "Kranken- und Pflegeversicherung" is one item
        assertEquals(Collections.singletonList("19. Jahrhundert"), ExclusionCards.of("{\"concept\":[{\"Revolution\":"
                + "[\"1789\"]},{\"Nicht Teil des Buchs\":[\"19. Jahrhundert\"]}]}", "Ein Sachbuch über die "
                + "Französische Revolution für Schüler. Das 19. Jahrhundert ist nicht Teil des Buchs.").getTerms());
        assertEquals(Collections.singletonList("Kaiserzeit"), ExclusionCards.of("{\"concept\":[{\"Republik\":"
                + "[\"Senat\"]},{\"Ausschlüsse\":[\"Kaiserzeit\"]}]}", "Ein Buch über die Römische Republik. Die "
                + "Kaiserzeit nach 27 v. Chr. gehört nicht zum Buch.").getTerms());
        assertEquals(Collections.singletonList("Node.js"), ExclusionCards.of("{\"concept\":[{\"Grundlagen\":"
                + "[\"Routing\"]},{\"Out of scope\":[\"Node.js\"]}]}", "A book about Python web development with "
                + "Django. Node.js is not covered.").getTerms());
        assertEquals(Arrays.asList("Kranken- und Pflegeversicherung", "Rente"), ExclusionCards.of("{\"concept\":["
                + "{\"Leistungen\":[\"Bafög\"]},{\"Ausschlüsse\":[\"Kranken- und Pflegeversicherung\",\"Rente\"]}]}",
                "Ein Ratgeber zu Sozialleistungen für Studierende. Kranken- und Pflegeversicherung, Rente und "
                        + "Steuern sind nicht Thema.").getTerms());
        // an age at a sentence end joins no sentences; a cue word in a sub-card does not name it
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Pubertät", "Kleinkinder"),
                "Ein Elternratgeber über die Pubertät für Kinder ab 10. Kleinkinder sind kein Thema."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Ohne Batteriespeicher"),
                "Ein Ratgeber zu Photovoltaik fürs Einfamilienhaus. Batteriespeicher gehören nicht zum Buch."));
        // only the items after a heading line are left out, the text after them reads as text
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Floods", "Earthquakes"),
                "A guide to homeowners insurance for first-time buyers.\nOut of scope:\nCommercial property. The book "
                        + "focuses on what standard policies leave out, such as floods and earthquakes."));
    }

    @Test
    public void whatAThemeCardNamesIsNoTermWhateverItsTitleOrEnding() {
        ExclusionCards.Found flood = ExclusionCards.of("{\"concept\":[{\"Leistungen\":[\"Feuer\"]},"
                + "{\"Ausschlüsse\":[\"Hochwasser\",\"Vorsatz\"]},{\"Nicht Teil des Buchs\":[\"Gewerbeversicherung\","
                + "\"Hochwasser\"]}]}", "Ein Ratgeber zur Hausratversicherung: Leistungen, Ausschlüsse und "
                + "Schadensfall. Gewerbeversicherung und Hochwasser sind nicht Teil des Buchs.");
        assertEquals(Collections.singletonList("Nicht Teil des Buchs"), flood.getCards());
        assertEquals(Collections.singletonList("Gewerbeversicherung"), flood.getTerms());
        assertEquals(Collections.singletonList("Hochwasser"), flood.getSkipped());
        ExclusionCards.Found war = ExclusionCards.of("{\"concept\":[{\"Schäden\":[\"Kriegsschaden und Terror\"]},"
                + "{\"Ausschlüsse\":[\"Kriegsschäden\"]}]}", "Ein Ratgeber zur Hausratversicherung. Kriegsschäden "
                + "sind kein Thema.");
        assertTrue(war.getTerms().isEmpty());
        assertEquals(Collections.singletonList("Kriegsschäden"), war.getSkipped());
    }

    @Test
    public void whatAPolicyLeavesOutOrWhatTheBookMustExplainKeepsTheCardATheme() {
        // a policy, an insurer or a fund leaves out, not the book
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Floods", "Earthquakes"),
                "A guide to homeowners insurance for first-time buyers. Floods and earthquakes are not covered by "
                        + "standard policies."));
        assertFalse(ExclusionCards.isExclusionCard("Was nicht abgedeckt ist", Arrays.asList("Brillen", "Zahnersatz"),
                "Ein Ratgeber zur gesetzlichen Krankenversicherung für Rentner. Brillen und Zahnersatz werden von der "
                        + "Kasse nicht abgedeckt."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Kriegsschäden", "Terror"),
                "Ein Ratgeber zur Reiseversicherung. Kriegsschäden und Terror sind vom Versicherungsschutz "
                        + "ausgenommen."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Flood", "Earthquake", "Mold"),
                "A guide to homeowners insurance for first-time buyers.\nNot covered by standard policies:\n- Flood\n"
                        + "- Earthquake\n- Mold"));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorerkrankungen",
                "Risikosportarten"), "Ein Ratgeber zur Reisekrankenversicherung für Senioren. Vorerkrankungen und "
                + "Risikosportarten sind grundsätzlich ausgeschlossen."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Pre-existing conditions",
                "Extreme sports"), "A guide to travel insurance for backpackers. Nothing ruins a trip faster than a "
                + "claim denied for pre-existing conditions or extreme sports."));
        // the book is to explain or keep what is excluded
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorsatz", "Krieg"),
                "Ein Ratgeber zur Hausratversicherung. Erkläre, dass Vorsatz und Krieg ausgeschlossen sind."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Flood", "Mold"),
                "A guide to renters insurance. Explain that flood and mold are excluded."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorsatz", "Krieg"),
                "Ein Ratgeber zur Hausratversicherung, der Vorsatz und Krieg nicht als Thema ausspart, sondern "
                        + "erklärt."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorsatz", "Krieg"),
                "Ein Ratgeber zur Hausratversicherung, der Vorsatz und Krieg als nicht versichert behandelt."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorsatz", "Grobe Fahrlässigkeit",
                "Krieg"), "Ein Ratgeber zur Hausratversicherung.\nBitte nicht vergessen zu behandeln:\n- Vorsatz\n"
                + "- Grobe Fahrlässigkeit\n- Krieg"));
        // what the mission sets apart from what it leaves out is the subject
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorsatz", "Krieg"),
                "Ein Ratgeber zur Hausratversicherung. Wir behandeln keine Kfz-Versicherung, Vorsatz und Krieg werden "
                        + "ausführlich erklärt."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Flood", "Mold"),
                "A guide to renters insurance. We don't cover premiums, only flood and mold."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorsatz", "Krieg"),
                "Ein Ratgeber zur Hausratversicherung. Kein Steuerrecht.Vorsatz und Krieg sind wichtig."));
        assertFalse(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Vorerkrankungen",
                "Risikosportarten"), "Ein Ratgeber zur Reiseversicherung. Ich möchte keine bösen Überraschungen "
                + "wegen Vorerkrankungen oder Risikosportarten."));
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Tobacco", "Weapons"),
                "A guide to ESG investing. I want no tobacco or weapons in my portfolio, show me how."));
        assertFalse(ExclusionCards.isExclusionCard("What to exclude", "A guide to ESG investing for retail "
                + "investors: what to exclude from a portfolio and why. Crypto is out of scope."));
        String home = "{\"concept\":[{\"Leistungen\":[\"Feuer\"]},{\"Ausschlüsse\":[\"Vorsatz\",\"Krieg\"]}]}";
        for (String mission : Arrays.asList(
                "Ein Ratgeber zur Hausratversicherung.\nAusschlüsse (Fokus des Buchs):\n- Vorsatz\n- Krieg",
                "Ein Ratgeber zur Hausratversicherung.\nWas ist ausgeschlossen?\n- Vorsatz\n- Krieg",
                "Ein Ratgeber zur Hausratversicherung.\nNicht behandelt:\n- Kfz-Versicherung\n→ dafür ausführlich: "
                        + "Vorsatz und Krieg")) {
            assertTrue(mission, ExclusionCards.of(home, mission).getCards().isEmpty());
        }
    }

    @Test
    public void theBookOrItsAuthorsStillLeaveOutInTheseShapes() {
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Steuerrecht", "Gewerbemiete"),
                "Ein Ratgeber für Mieter, der Steuerrecht und Gewerbemiete nicht behandelt."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Kubernetes", "Helm"),
                "Ein Buch über Docker. Kubernetes und Helm werden von uns nicht behandelt."));
        assertTrue(ExclusionCards.isExclusionCard("Out of scope", Arrays.asList("Kubernetes", "Helm"),
                "A book on Docker. Kubernetes and Helm are not covered by this book."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Dachanlagen", "Inselanlagen"),
                "Ein Ratgeber zu Balkonkraftwerken. Dachanlagen und Inselanlagen sind von der Betrachtung "
                        + "ausgenommen."));
        assertTrue(ExclusionCards.isExclusionCard("Out of scope", Arrays.asList("Kubernetes", "Helm"),
                "Docker for beginners.\nNot covered in this book.\n* Kubernetes\n* Helm"));
        assertTrue(ExclusionCards.isExclusionCard("Nicht behandelt", Arrays.asList("Gewerbemiete", "Steuerrecht"),
                "Mietrecht für Mieter.\nNicht behandelt werden...\n- Gewerbemiete\n- Steuerrecht"));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Großanlagen", "Inselanlagen"),
                "Ein Buch über Balkonkraftwerke.\nFolgende Themen sind nicht Teil des Buchs.\n- Großanlagen\n"
                        + "- Inselanlagen"));
        assertTrue(ExclusionCards.isExclusionCard("Out of scope", Arrays.asList("Kubernetes", "Helm"),
                "A book on Docker for beginners. Research should exclude Kubernetes and Helm."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Arrays.asList("Kubernetes", "Helm"),
                "Ein Buch über Docker. Bitte kein Kubernetes und kein Helm."));
        assertTrue(ExclusionCards.isExclusionCard("Out of scope", Arrays.asList("Kubernetes", "Helm"),
                "Docker for beginners. No chapter on Kubernetes."));
        assertTrue(ExclusionCards.isExclusionCard("Ausschlüsse", Collections.singletonList("Nicht-EU-Bürger"),
                "Ein Ratgeber zum Aufenthaltsrecht für EU-Bürger. Nicht-EU-Bürger sind nicht Thema."));
        assertTrue(ExclusionCards.isExclusionCard("Out of scope", Arrays.asList("Batteries", "Roof systems"),
                "A how-to guide for installing balcony solar panels without batteries or roof systems."));
        assertEquals(Arrays.asList("Kubernetes", "Helm"), ExclusionCards.of("{\"concept\":[{\"Basics\":"
                + "[\"Compose\"]},{\"Out of scope\":[\"Kubernetes\",\"Helm\"]}]}", "A book on Docker for beginners.\n"
                + "Out of scope:\n- Kubernetes\n  → separate book planned\n- Helm").getTerms());
        assertEquals(Arrays.asList("Baking", "Desserts"), ExclusionCards.of("{\"concept\":[{\"Basics\":"
                + "[\"Knife skills\"]},{\"Out of scope\":[\"Baking\",\"Desserts\"]}]}", "A beginner cookbook. I "
                + "don't want baking or desserts in this cookbook.").getTerms());
        assertEquals(Arrays.asList("Gewerbemiete", "Steuerrecht"), ExclusionCards.of("{\"concept\":[{\"Mietvertrag\":"
                + "[\"Kaution\"]},{\"Ausschlüsse\":[\"Gewerbemiete\",\"Steuerrecht\"]}]}", "Ein Ratgeber zum Mietrecht "
                + "für Mieter.\nWir behandeln nicht Themen wie:\n- Gewerbemiete\n- Steuerrecht").getTerms());
    }

    @Test
    public void anOutlineAPlaceOrAClassificationNamesTheSubjectAndTheBooksOwnWordsStillLeaveOut() {
        // the subject: an outline section, a place or a time outside the book, a classification, a question
        for (String[] c : new String[][]{
                {"Exclusions", "Floods;Intentional damage", "A guide to renters insurance.\n- Coverage\n- Exclusions\n"
                        + "  - Floods\n  - Intentional damage\n- Claims"},
                {"Ausschlüsse", "Hochwasser;Vorsatz", "Ein Ratgeber zur Hausratversicherung.\n1. Leistungen\n"
                        + "2. Ausschlüsse: Hochwasser, Vorsatz\n3. Schadensfall"},
                {"Exclusions", "Floods;Earthquakes", "A guide to home insurance. Floods and earthquakes are not covered "
                        + "in most policies."},
                {"Was nicht abgedeckt ist", "Brillen;Zahnersatz", "Ein Ratgeber zur gesetzlichen Krankenversicherung "
                        + "für Rentner. Brillen und Zahnersatz sind bei der Kasse nicht abgedeckt."},
                {"Ausgeschlossen", "Frauen;Besitzlose", "Eine Geschichte des Wahlrechts in Preußen. Frauen und "
                        + "Besitzlose waren lange vom Wahlrecht ausgeschlossen."},
                {"Ausschlüsse", "Vorsatz;Grobe Fahrlässigkeit", "Ein Ratgeber zur Hausratversicherung. Vorsatz und "
                        + "grobe Fahrlässigkeit gelten als ausgeschlossen."},
                {"Not covered", "", "This guide explains what is and is not covered in a standard home insurance "
                        + "policy."},
                {"Exclusions", "Mold;Floods", "A guide to home insurance. Nothing about mold and floods should be left "
                        + "out."},
                {"Ausschlüsse", "Schimmel;Hochwasser", "Ein Ratgeber zur Wohngebäudeversicherung. Nichts zu Schimmel "
                        + "und Hochwasser darf fehlen."},
                {"Ausschlüsse", "Schimmel", "Ein Ratgeber zur Hausratversicherung. Kein Kapitel zu Schimmel, das gehört "
                        + "zu Leitungswasser."},
                {"Ausschlüsse", "Vorsatz;Krieg", "Ein Ratgeber für jeden Versicherten, der Vorsatz und Krieg nicht "
                        + "abgedeckt bekommt."},
                {"Exclusions", "Flood;Mold", "A guide to renters insurance. I do not want flood and mold to get short "
                        + "shrift."},
                {"Ausschlüsse", "Vorsatz;Krieg", "Ein Ratgeber zur Hausratversicherung. Bitte kein eigenes Kapitel zu "
                        + "Vorsatz und Krieg."},
                {"Exclusions", "Flood;Mold", "A guide to homeowners insurance.\nWe will not cover the following in "
                        + "depth:\n- Flood\n- Mold"},
                {"Exclusions", "Flood;Earthquake", "A guide to home insurance. Flood and earthquake are not covered by "
                        + "default."},
                {"Ausschlüsse", "Vorsatz;Krieg", "Ein Ratgeber zur Hausratversicherung. Nichts zu Kompliziertes über "
                        + "Vorsatz und Krieg, lieber Praxisbeispiele."}}) {
            assertFalse(c[2], ExclusionCards.isExclusionCard(c[0], subCards(c[1]), c[2]));
        }
        assertTrue(ExclusionCards.of("{\"concept\":[{\"Leistungen\":[\"Feuer\"]},{\"Ausschlüsse\":[\"Vorsatz\","
                + "\"Krieg\"]}]}", "Ein Ratgeber zur Hausratversicherung.\nAusschlüsse (Themenbereich):\n- Vorsatz\n"
                + "- Krieg").getCards().isEmpty());
        // the book or its authors leave out
        for (String[] c : new String[][]{
                {"Ausschlüsse", "Gewerbemiete;Steuerfragen", "Mietrecht für Mieter.\n- Kaution\n- Nebenkosten\n"
                        + "- Mietminderung\n- Ausschlüsse: Gewerbemiete, Steuerfragen"},
                {"Exclusions", "Kubernetes;Helm", "A book on Docker.\n## Topics\n- Images\n## Exclusions\n"
                        + "- Kubernetes\n- Helm\n## Constraints\n- 200 pages"},
                {"Out of scope", "Kubernetes;Helm", "Docker for beginners. Kubernetes and Helm are not covered in this "
                        + "introduction."},
                {"Out of scope", "Kubernetes;Helm", "The guide explains when to use Docker and does not discuss "
                        + "Kubernetes or Helm."},
                {"Ausschlüsse", "Kubernetes;Helm", "Ein Buch über Docker. Kein Kapitel über Kubernetes, das sprengt den "
                        + "Rahmen."},
                {"Ausschlüsse", "Kubernetes;Helm", "Ein Buch über Docker. Kubernetes und Helm gelten hier als "
                        + "ausgeschlossen."},
                {"Ausschlüsse", "Kubernetes;Helm", "Ein Buch für jeden Einsteiger, das Kubernetes und Helm nicht "
                        + "behandelt."},
                {"Out of scope", "Kubernetes;Helm", "A book on Docker. I don't want Kubernetes or Helm to show up."},
                {"Out of scope", "Kubernetes;Helm", "A book on Docker. We don't want any discussion of Kubernetes or "
                        + "Helm."},
                {"Ausschlüsse", "Gewerbemiete;Steuerrecht", "Ein Ratgeber für Mieter. Gewerbemiete und Steuerrecht "
                        + "gehören grundsätzlich nicht zum Buch."},
                {"Out of scope", "Kubernetes;Helm", "A book on Docker.\nWe will not cover the following tools:\n"
                        + "- Kubernetes\n- Helm"},
                {"Nicht behandelt", "Gewerbemiete;Steuerrecht", "Mietrecht für Mieter.\nFolgendes wird nicht "
                        + "behandelt:\n- Gewerbemiete\n- Steuerrecht"},
                {"Ausschlüsse", "Gewerbemiete;Steuerrecht", "Ein Ratgeber für Mieter. Gewerbemiete und Steuerrecht "
                        + "bitte nicht behandeln und weglassen."},
                {"Ausschlüsse", "Gewerbemiete;Steuerrecht", "Ein Ratgeber für Mieter. Nichts zu Gewerbemiete oder "
                        + "Steuerrecht."},
                {"Ausschlüsse", "Kubernetes;Helm", "Ein Buch über Docker. Kubernetes und Helm werden von vornherein "
                        + "nicht behandelt."},
                {"Out of scope", "Kubernetes;Helm", "A book on Docker. Kubernetes and Helm are not covered by this short "
                        + "guide."},
                {"Ausschlüsse", "Gewerbemiete;Steuerrecht", "Ein Ratgeber zum Mietrecht.\nWas gehört nicht ins Buch?\n"
                        + "- Gewerbemiete\n- Steuerrecht"}}) {
            assertTrue(c[2], ExclusionCards.isExclusionCard(c[0], subCards(c[1]), c[2]));
        }
        assertEquals(Arrays.asList("Gewerbemiete", "Steuerrecht"), ExclusionCards.of("{\"concept\":[{\"Mietvertrag\":"
                + "[\"Kaution\"]},{\"Ausschlüsse\":[\"Gewerbemiete\",\"Steuerrecht\"]}]}", "Ein Ratgeber zum Mietrecht "
                + "für Mieter.\nAusschlüsse (für dieses Buch):\n- Gewerbemiete\n- Steuerrecht").getTerms());
    }

    @Test
    public void aMannerAPlacementOrASourceKindNamesTheSubjectAndReasonsOrHedgedTextVerbsStillLeaveOut() {
        // the subject: a manner asked with "bitte"/"please", a manner of treatment, kinds of sources for the research,
        // a chapter placed elsewhere, a degree ("nichts zu Scharfes"), no separate chapter, a -book word that is the
        // subject ("A Facebook guide ... on Facebook"), an outline whose exclusion section lists its bullets flush
        for (String[] c : new String[][]{
                {"Ausschlüsse", "Hochwasser;Sturm", "Ein Ratgeber zur Wohngebäudeversicherung. Bitte kein "
                        + "Juristendeutsch im Kapitel Hochwasser und Sturm."},
                {"Excluded", "Tobacco;Weapons", "A guide to ESG investing. Please no greenwashing of tobacco or "
                        + "weapons funds."},
                {"Nicht abgedeckt", "Wartezeiten;Selbstbeteiligung", "Ein Ratgeber zur Zahnzusatzversicherung für "
                        + "Familien. Bitte keine Wartezeiten oder Selbstbeteiligungen verschweigen."},
                {"Ausschlüsse", "Vorerkrankungen;Zahnersatz", "Ein Ratgeber für Rentner, der Zahnersatz und "
                        + "Vorerkrankungen nicht oberflächlich behandelt."},
                {"Nicht abgedeckt", "Hochwasser;Sturm", "Ein Ratgeber zur Wohngebäudeversicherung. Die Recherche "
                        + "umfasst keine Foren zu Hochwasser und Sturm."},
                {"Not covered", "Flood;Storm", "A guide to homeowners insurance. Research should not include blogs "
                        + "on flood and storm."},
                {"Exclusions", "Rental cars;Flight delays", "A guide to travel insurance. I do not want a chapter "
                        + "on rental cars and flight delays, they belong in the claims part."},
                {"Ausschlüsse", "Mietwagen;Flugverspätung", "Ein Ratgeber zur Reiseversicherung. Ich möchte kein "
                        + "Kapitel zu Mietwagen und Flugverspätung, beides gehört zu den Leistungen."},
                {"Nicht im Buch", "Gemüse;Hülsenfrüchte", "Ein Kochbuch für Kinder. Nichts zu Scharfes, Gemüse und "
                        + "Hülsenfrüchte im Mittelpunkt."},
                {"Ausschlüsse", "Vorsatz;Krieg", "Ein Ratgeber zur Hausratversicherung. Kein eigenes Kapitel über "
                        + "Vorsatz und Krieg, sondern ein Abschnitt im Leistungsteil."},
                {"Exclusions", "Flood;Earthquake", "A guide to homeowners insurance. No separate chapter on flood "
                        + "and earthquake."},
                {"Exclusions", "Hidden fees;Data sharing", "A Facebook guide for seniors. I don't want hidden fees "
                        + "or data sharing on Facebook."},
                {"Ausschlüsse", "Viren;Werbung", "Ein Notebook-Ratgeber für Studenten. Ich möchte keine Viren und "
                        + "keine Werbung auf dem Notebook."},
                {"Ausschlüsse", "Hochwasser;Erdbeben", "Ein Ratgeber zur Wohngebäudeversicherung.\nGliederung:\n1. "
                        + "Leistungen\n2. Ausschlüsse:\n- Hochwasser\n- Erdbeben\n3. Kündigung"}}) {
            assertFalse(c[2], ExclusionCards.isExclusionCard(c[0], subCards(c[1]), c[2]));
        }
        // the book or its authors leave out: "grundsätzlich" before a text verb, an exclusion line in a list of
        // qualities, the book named as the agent, a reason after "no chapter on X", "nichts aus dem X", the book's
        // own place after "bitte", a placement outside the book, degree words of treatment, source-free research
        for (String[] c : new String[][]{
                {"Ausschlüsse", "Gewerbemiete;Steuerrecht", "Ein Ratgeber für Mieter. Gewerbemiete und Steuerrecht "
                        + "sind grundsätzlich kein Thema."},
                {"Ausschlüsse", "Dachanlagen;Inselanlagen", "Ein Praxisbuch über Balkonkraftwerke für Mieter. Wir "
                        + "behandeln grundsätzlich nicht Dachanlagen oder Inselanlagen."},
                {"Ausschlüsse", "Kubernetes;Helm", "Docker für Einsteiger.\n- Praxisnah\n- Ausschlüsse: "
                        + "Kubernetes, Helm\n- Aktuell (Stand 2025)"},
                {"Out of scope", "Kubernetes;Helm", "A book on Docker for beginners. Kubernetes and Helm are not "
                        + "covered by this first edition."},
                {"Ausschlüsse", "Gewerbemiete;Steuerrecht", "Ein Ratgeber zum Mietrecht für Studenten. "
                        + "Gewerbemiete und Steuerrecht werden durch diesen Ratgeber nicht abgedeckt."},
                {"Exclusions", "Crypto", "A guide to index investing. The book has no chapter on crypto, since it "
                        + "is too speculative."},
                {"Ausschlüsse", "Gewerbemiete", "Ein Ratgeber zum Mietrecht. Der Ratgeber enthält kein Kapitel zu "
                        + "Gewerbemiete, da das ein eigenes Rechtsgebiet ist."},
                {"Ausschlüsse", "Steuerrecht", "Ein Ratgeber zum Mietrecht. Nichts aus dem Steuerrecht."},
                {"Ausschlüsse", "Steuertipps;Aktien", "Ein Ratgeber zum Mietrecht. Bitte keine Steuertipps oder "
                        + "Aktien in diesem Buch."},
                {"Out of scope", "Kubernetes;Helm", "A book on Docker. Please no Kubernetes or Helm in this book."},
                {"Exclusions", "Crypto;Options", "A guide to index investing. Please no crypto or options in my "
                        + "book."},
                {"Ausschlüsse", "Steuerrecht;Erbrecht", "Ein Ratgeber für Mieter. Kein eigenes Kapitel zu "
                        + "Steuerrecht oder Erbrecht, beides gehört nicht ins Buch."},
                {"Ausschlüsse", "Kubernetes;Helm", "Ein Buch über Docker. Kein Kapitel zu Kubernetes oder Helm, "
                        + "die kommen in den Folgeband."},
                {"Ausschlüsse", "Kubernetes;Helm", "Ein Buch über Docker. Kubernetes und Helm werden nicht im "
                        + "Einzelnen behandelt."},
                {"Ausschlüsse", "Kubernetes;Helm;Swarm", "Ein Buch über Docker. Nichts zu Kubernetes, Helm oder "
                        + "Swarm."},
                {"Ausschlüsse", "Hochwasser;Erdbeben", "Ein Ratgeber zur Wohngebäudeversicherung.\nGliederung:\n1. "
                        + "Leistungen\n2. Ausschlüsse (nicht im Buch):\n- Hochwasser\n- Erdbeben\n3. Kündigung"},
                {"Out of scope", "Kubernetes;Helm", "A book on Docker. The research should not include Kubernetes "
                        + "or Helm."}}) {
            assertTrue(c[2], ExclusionCards.isExclusionCard(c[0], subCards(c[1]), c[2]));
        }
    }

    @Test
    public void aReasonThatPlacesTheSubjectInTheBookKeepsItAndABookPlaceOrFrameReasonStillLeavesOut() {
        // kept: a list after "nichts aus der Dose", a reason that puts the subject in other chapters or through the
        // whole book, a later place in the book, an outline whose exclusion line sits among style items, a world
        // fact with "grundsätzlich kein Thema", "nichts ... streichen"
        for (String[] c : new String[][]{
                {"Nicht im Buch", "Gemüse;Obst", "Ein Kochbuch für Studenten. Nichts aus der Dose, Gemüse und Obst "
                        + "frisch."},
                {"Ausschlüsse", "Vorsatz;Krieg", "Ein Ratgeber zur Hausratversicherung. Kein eigenes Kapitel zu "
                        + "Vorsatz und Krieg, da beides in den anderen Kapiteln vorkommt."},
                {"Ausschlüsse", "Vorsatz;Grobe Fahrlässigkeit", "Ein Ratgeber zur Hausratversicherung. Ich möchte "
                        + "kein Kapitel über Vorsatz und grobe Fahrlässigkeit, weil die sich durch das ganze Buch "
                        + "ziehen."},
                {"Exclusions", "Intentional damage;War", "A guide to home contents insurance. Please no intentional "
                        + "damage or war for the guide's intro chapter, they come later."},
                {"Ausschlüsse", "Vorsatz;Kriegsschäden", "Ein Ratgeber zur Hausratversicherung.\nGliederung:\n1. "
                        + "Grundlagen\n2. Leistungen\n3. Ausschlüsse: Vorsatz, Kriegsschäden\n4. Kurz und knapp\n5. "
                        + "Schadenfall"},
                {"Ausschlüsse", "Rost;Kalk", "Ein Ratgeber zur Spülmaschine. Rost und Kalk sind grundsätzlich kein "
                        + "Thema, wenn man richtig spült."},
                {"Ausschlüsse", "Vorsorge;Pflegezusatz", "Ein Ratgeber zur Krankenversicherung. Bitte nichts aus dem "
                        + "Bereich Vorsorge streichen."}}) {
            assertFalse(c[2], ExclusionCards.isExclusionCard(c[0], subCards(c[1]), c[2]));
        }
        // left out: a reason that puts the subject outside the book, the book's own place after "bitte" ("ins
        // Kochbuch", "im Facebook-Ratgeber", "in the examples"), "grundsätzlich nicht näher behandelt", a frame
        // reason after "kein eigenes Kapitel", a second topic joined by "oder zur"
        for (String[] c : new String[][]{
                {"Ausschlüsse", "Gewerbemiete", "Ein Ratgeber für Mieter. Bitte kein Kapitel zu Gewerbemiete, da das "
                        + "in einen eigenen Band gehört."},
                {"Ausschlüsse", "Fleischrezepte;Fisch", "Ein veganes Kochbuch für Familien. Bitte keine "
                        + "Fleischrezepte oder Fisch ins Kochbuch."},
                {"Ausschlüsse", "Versteckte Kosten;Datenweitergabe", "Ein Facebook-Ratgeber für Senioren. Bitte "
                        + "keine versteckten Kosten oder Datenweitergabe im Facebook-Ratgeber."},
                {"Ausschlüsse", "Steuerrecht;Erbrecht", "Ein Ratgeber für Mieter. Steuerrecht und Erbrecht werden "
                        + "grundsätzlich nicht näher behandelt."},
                {"Nicht im Buch", "Kubernetes;Helm", "Ein Buch über Docker. Kein eigenes Kapitel zu Kubernetes und "
                        + "Helm, das sprengt den Rahmen."},
                {"Nicht im Buch", "Pubertät;Schulwahl", "Ein Elternratgeber für die Grundschulzeit. Bitte keine "
                        + "Kapitel zur Pubertät oder zur Schulwahl."},
                {"Not covered", "Kubernetes;Helm", "A book on Docker. Please no Kubernetes or Helm in the "
                        + "examples."}}) {
            assertTrue(c[2], ExclusionCards.isExclusionCard(c[0], subCards(c[1]), c[2]));
        }
    }

    private static java.util.List<String> subCards(String joined) {
        return joined.isEmpty() ? Collections.<String>emptyList() : Arrays.asList(joined.split(";"));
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
