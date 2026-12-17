package com.aresstack.askai.research.plan;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** What the search plan reads as a primary source: an address, a query that names one, the search for a parked hit. */
public class PrimarySourcesTest {

    @Test
    public void aPrimaryAddressIsALawAuthorityOrScienceHostAPublicDomainOrAPublicBodyName() {
        for (String primary : Arrays.asList("bundesnetzagentur.de", "https://www.bundesnetzagentur.de/x.html",
                "bundeswirtschaftsministerium.de", "www.gesetze-im-internet.de", "recht.nrw.de", "bmwk.bund.de",
                "eur-lex.europa.eu", "www.energy.gov", "link.springer.com", "www.marktstammdatenregister.de",
                // standards bodies, norm publishers and approval bodies of the shipped list (round 6T)
                "www.din.de", "www.dke.de", "www.vde-verlag.de", "www.dinmedia.de", "www.beuth.de", "www.dibt.de",
                "www.bam.de", "www.ptb.de", "www.bauministerkonferenz.de", "www.iec.ch", "www.afnor.org",
                "knowledge.bsigroup.com", "www.ansi.org", "www.who.int")) {
            assertTrue(primary, PrimarySources.isPrimaryAddress(primary));
        }
        for (String other : Arrays.asList("verbraucherzentrale.de", "www.vde.com", "de.wikipedia.org", "heise.de",
                "a1.example", "www.bundesverband-solar.de", "www.bundesstelle-verbraucherschutz.com", "", "  ",
                // a standards body's certification and training pages and an opinion blog under a listed body
                "www.bsigroup.com", "blog.ansi.org", "blogs.worldbank.org")) {
            assertFalse(other, PrimarySources.isPrimaryAddress(other));
        }
        assertFalse(PrimarySources.isPrimaryAddress(null));
    }

    /** The held suggestions of the round-5 run that name a paragraph, a norm, a law or an authority. */
    @Test
    public void aSuggestionNamingAParagraphANormALawOrAnAuthorityNamesAPrimarySource() {
        for (String query : Arrays.asList("§ 554 BGB Steckersolargeräte",
                "§ 20 Abs. 2 WEG privilegierte bauliche Veränderung", "EnWG § 111e 111f",
                "DIN EN 1991-1-4 Windlasten Berechnung", "DIN VDE V 0126-95 safety requirements",
                "VDE-AR-N 4105 Konformitätserklärung Balkonkraftwerk", "Marktstammdatenregisterverordnung Balkonkraftwerk",
                "Bundesnetzagentur MaStR Anleitung Steckersolargerät", "Solarspitzengesetz 60-Prozent-Begrenzung",
                "Art. 3 DSGVO Auskunft", "IEC 62109 Wechselrichter", "EEG Einspeisevergütung",
                "Anmeldung site:bundesnetzagentur.de", "Mieterstrom bmwk.bund.de")) {
            assertTrue(query, PrimarySources.namesPrimary(query));
        }
    }

    /** A law's text, draft or plural, and an English law word, name a law as the German kind words do. */
    @Test
    public void aSuggestionAskingForALawTextADraftADirectiveOrAnActNamesAPrimarySource() {
        for (String query : Arrays.asList("Solarpaket I Gesetzestext", "Gesetzentwurf Steckersolar",
                "EU-Richtlinien Steckersolar", "Gesetzestexte Mietrecht", "Machinery Regulation 2023/1230 requirements",
                "Low Voltage Directive conformity", "Clean Air Act limits", "Building Regulations balcony")) {
            assertTrue(query, PrimarySources.namesPrimary(query));
        }
        for (String query : Arrays.asList("gesetzliche Förderung Balkon", "regulation of plug-in solar",
                "acting on balcony solar", "Gesetzmäßigkeit Ertrag")) {
            assertFalse(query, PrimarySources.namesPrimary(query));
        }
    }

    /** The held suggestions of the round-5 run that name a tool, a place or a subject only. */
    @Test
    public void aSuggestionNamingAToolAPlaceOrASubjectOnlyNamesNoPrimarySource() {
        for (String query : Arrays.asList("PVGIS Ertrag", "HTW Berlin Stecker-Solar-Simulator",
                "Statikprüfung Balkonmontage PV", "Windlastzonen Deutschland PV-Montage",
                "Amortisation Balkonkraftwerk Berechnungsgrundlagen", "Solarpaket 2024", "PV 800 Watt Grenze",
                "Weg zum Balkonkraftwerk", "Bundesverband Solarwirtschaft Marktdaten", "balkon-solar.example Test",
                "", "   ")) {
            assertFalse(query, PrimarySources.namesPrimary(query));
        }
        assertFalse(PrimarySources.namesPrimary(null));
    }

    @Test
    public void theSearchForAParkedHitIsItsTitleUpToTheSiteNameOnItsHost() {
        assertEquals("§ 554 BGB site:gesetze-im-internet.de", PrimarySources.readQuery("§ 554 BGB - Einzelnorm",
                "https://www.gesetze-im-internet.de/bgb/__554.html", "Balkonkraftwerk Mietrecht"));
        assertEquals("Steckersolargeräte anmelden site:bundesnetzagentur.de", PrimarySources.readQuery(
                "Steckersolargeräte anmelden | Bundesnetzagentur", "https://www.bundesnetzagentur.de/a/b.html", "x y"));
        assertEquals("the first separator stands before two words: the next one cuts; a bare separator is no word",
                "BNetzA Steckersolargeräte site:bundesnetzagentur.de", PrimarySources.readQuery(
                        "BNetzA - Steckersolargeräte | Bundesnetzagentur", "https://bundesnetzagentur.de/x", "x y"));
        assertEquals("at most eight words of the title",
                "eins zwei drei vier fünf sechs sieben acht site:recht.nrw.de", PrimarySources.readQuery(
                        "eins zwei drei vier fünf sechs sieben acht neun zehn", "https://recht.nrw.de/x", "x y"));
        assertEquals("a title of one word: the theme's base query",
                "Balkonkraftwerk Montage site:baua.de", PrimarySources.readQuery("Startseite",
                        "https://www.baua.de/", "Balkonkraftwerk Montage"));
        assertEquals("no host, no search", "", PrimarySources.readQuery("§ 554 BGB", "", "Balkonkraftwerk"));
        assertEquals("separators take no place of the eight words",
                "BMWK Solarpaket I: Fragen und Antworten zu Steckersolargeräten site:bundeswirtschaftsministerium.de",
                PrimarySources.readQuery("BMWK - Solarpaket I: Fragen und Antworten zu Steckersolargeräten"
                                + " | Bundeswirtschaftsministerium",
                        "https://www.bundeswirtschaftsministerium.de/Redaktion/DE/FAQ/x.html", "x y"));
        assertEquals("a paragraph sign stays and counts as no word",
                "§ 1 § 2 eins zwei drei vier fünf sechs site:recht.nrw.de", PrimarySources.readQuery(
                        "§ 1 § 2 eins zwei drei vier fünf sechs sieben", "https://recht.nrw.de/x", "x y"));
        StringBuilder longTitle = new StringBuilder();
        for (int i = 0; i < 8; i++) {
            longTitle.append("Wortwortwortwortwort").append(i).append(' ');
        }
        String query = PrimarySources.readQuery(longTitle.toString(), "https://www.bundesnetzagentur.de/x", "x");
        assertTrue(query, query.length() <= ConceptQueryPlan.MAX_QUERY_LENGTH);
        assertTrue(query, query.endsWith(" site:bundesnetzagentur.de"));
    }

    @Test
    public void theMissingLineCountsTheReadSourcesNamesFiveDomainsAndThreeSuggestions() {
        String line = PrimarySources.missingLine(6, Arrays.asList("f.example", "b.example", "a.example", "c.example",
                "e.example", "d.example"), Arrays.asList("§ 554 BGB", "DIN EN 1991-1-4", "EnWG § 111e", "GEG § 3"));
        assertEquals("NO PRIMARY SOURCE: none of the 6 sources read for this node comes from a law or standards text,"
                + " an authority or a scientific publisher (domains read: a.example, b.example, c.example, d.example,"
                + " e.example). Aim the queries at the node's primary sources: the law or regulation and its"
                + " paragraph, the competent authority, the standard and its number, a study. The page workers named:"
                + " \"§ 554 BGB\", \"DIN EN 1991-1-4\", \"EnWG § 111e\".", line);
        assertEquals("NO PRIMARY SOURCE: none of the 1 source read for this node comes from a law or standards text,"
                + " an authority or a scientific publisher. Aim the queries at the node's primary sources: the law or"
                + " regulation and its paragraph, the competent authority, the standard and its number, a study.",
                PrimarySources.missingLine(1, Collections.<String>emptyList(), null));
    }
}
