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
        assertFalse(ExclusionCards.isExclusionCard("Exclusions", Arrays.asList("Flood", "Earthquake", "Mold"),
                "A guide to renters insurance for students. It does not cover flood, earthquake or mold, so explain "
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
