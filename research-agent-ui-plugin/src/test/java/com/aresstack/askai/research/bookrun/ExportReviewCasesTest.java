package com.aresstack.askai.research.bookrun;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * The inputs the review of 11.12.2026 found the export's attribution rules of round 4 (A15) wrong on: words after
 * ", so" that are an example and no speaker (a place, a product, a law, another source of the book), verbs of saying a thing
 * or a pronoun takes too, the noun "Quelle" taken for a credit line, a word of the language taken for a misspelt name,
 * "laut [n]" before a speaker's own words or as the adjective; and the cases from the books that the rules must keep
 * doing. The passages are written for the tests.
 */
public class ExportReviewCasesTest {
    @Test
    public void endTagOfAnotherBookSourceIsNotRenamedWhenThePassageQuotesAThirdParty() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(1, new AttributionStyle.Source("https://www.stern.de/wirtschaft/balkonkraftwerk-wechselrichter.html", "",
                false, 2, "Stern"));
        m.put(17, new AttributionStyle.Source("https://www.ecoflow.com/de/blog/mikrowechselrichter", "", true, 3,
                "Ecoflow"));
        m.get(1).cites("„Unsere Mikrowechselrichter sind wetterfest und halten 25 Jahre“, sagt ein Sprecher des "
                + "Herstellers.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Der Mikrowechselrichter ist wetterfest und hält 25 Jahre, so Ecoflow [1].";
        assertEquals(in, style.paragraph(in));
    }

    @Test
    public void soDerHerstellerOnASellersPageThatCitesTheMakersDataStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(2, new AttributionStyle.Source("https://www.balkonkraftwerk-fachhandel.de/blog/solarmodule", "", true, 3,
                "Balkonkraftwerk-Fachhandel"));
        m.get(2).cites("Die Module halten laut Herstellerangaben mindestens 25 Jahre.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Die Module halten mindestens 25 Jahre [2], so der Hersteller.";
        assertEquals(in, style.paragraph(in));
    }

    @Test
    public void aPlaceAfterSoThatIsAlsoABookSourceIsNotReplaced() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.regional-photovoltaik.de/balkonkraftwerk", "", true, 3,
                "Regional-Photovoltaik"));
        m.put(8, new AttributionStyle.Source("https://www.berlin.de/sen/energie/solar/balkonkraftwerke/", "", false, 1,
                "Berlin"));
        m.get(5).cites("Viele Städte und Gemeinden fördern Balkonkraftwerke mit einem Zuschuss.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Mehrere Städte fördern Balkonkraftwerke mit einem Zuschuss, so Berlin [5].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.speakersNamed());
    }

    @Test
    public void aHyphenatedStateAfterSoIsAnExampleNotAQuotedSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-foerderung.html", "",
                false, 2, "n-tv.de"));
        m.get(29).cites("Nach Angaben der Verbraucherzentrale fördern einige Bundesländer Balkonkraftwerke mit einem "
                + "Zuschuss, darunter Nordrhein-Westfalen.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Einige Bundesländer fördern Balkonkraftwerke mit einem Zuschuss, so Nordrhein-Westfalen [29].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void aProductAfterSoDerIsAnExampleNotAQuotedSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(30, new AttributionStyle.Source("https://solaranbieter-vergleich.com/balkonkraftwerk-monitoring", "",
                true, 3, "Solaranbieter-Vergleich"));
        m.get(30).cites("Der Hoymiles HMS-800 lässt sich laut Hersteller per App überwachen.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Viele Wechselrichter lassen sich per App überwachen, so der Hoymiles HMS-800 [30].";
        assertEquals(in, style.paragraph(in));
    }

    @Test
    public void theCitedPassagesOwnExampleAfterSoGivesNobodyTheWord() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-foerderung.html", "",
                false, 2, "n-tv.de"));
        m.get(29).cites("Mehrere Städte fördern Balkonkraftwerke mit einem Zuschuss, so Berlin, München und Freiburg.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Mehrere Städte fördern Balkonkraftwerke mit einem Zuschuss, so Berlin [29].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void quelleCommaAsAnOrdinaryNounIsNoCreditLine() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-foerderung.html", "",
                false, 2, "n-tv.de"));
        m.get(29).cites("Die Sonne ist eine kostenlose Quelle, deshalb fördern Städte wie Berlin und München "
                + "Balkonkraftwerke mit einem Zuschuss.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Mehrere Städte fördern Balkonkraftwerke mit einem Zuschuss, so Berlin [29].";
        assertEquals(in, style.paragraph(in));
    }

    @Test
    public void onlyTheFirstWordOfAnEndTagNameIsAskedOfThePassage() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-sparen.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Nach Angaben der Verbraucherzentrale können Balkonkraftwerke den deutschen Haushalten "
                + "jährlich bis zu 200 Euro sparen.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Ein Balkonkraftwerk spart einem Haushalt bis zu 200 Euro im Jahr, so die Deutsche Umwelthilfe "
                + "[29].";
        assertEquals(in, style.paragraph(in));
    }

    @Test
    public void aHanseTradingPartnerAfterSoDerIsAnExample() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(11, new AttributionStyle.Source("https://www.planet-wissen.de/geschichte/mittelalter/die_hanse/", "",
                false, 2, "Planet Wissen"));
        m.get(11).cites("Laut Historikern war Lübeck die wichtigste Stadt der deutschen Hanse.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Die Hanse handelte mit vielen Partnern im Ostseeraum, so der Deutsche Orden [11].";
        assertEquals(in, style.paragraph(in));
    }

    @Test
    public void aLawAfterSoDasIsNoQuotedSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.regional-photovoltaik.de/balkonkraftwerk", "", true, 3,
                "Regional-Photovoltaik"));
        m.get(5).cites("Laut EEG erhalten Betreiber eines Balkonkraftwerks keine Einspeisevergütung, wenn sie die "
                + "Anlage nicht anmelden.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Ohne Anmeldung gibt es für ein Balkonkraftwerk keine Einspeisevergütung, so das EEG [5].";
        assertEquals(in, style.paragraph(in));
    }

    @Test
    public void anExampleWithACapitalInsideIsNotCountedAsASpeakerLeft() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-foerderung.html", "",
                false, 2, "n-tv.de"));
        m.get(29).cites("Einige Bundesländer zahlen einen Zuschuss für Balkonkraftwerke.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Einige Bundesländer zahlen einen Zuschuss für Balkonkraftwerke, so Baden-Württemberg [29].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void theBracketOfAnEndTagStaysInsideTheSentenceWhenTheMarkerFollowsTheStop() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-ertrag.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Wie hoch der Ertrag ausfällt, bestimmen nach Forschern der HTW Berlin vor allem Standort, "
                + "Ausrichtung und Verschattung.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Der Ertrag hängt vor allem vom Standort ab, so HTW Berlin (zitiert nach n-tv.de). [29]",
                style.paragraph("Der Ertrag hängt vor allem vom Standort ab, so HTW Berlin. [29]"));
    }

    @Test
    public void anAbbreviationThatEndsTheSpeakerKeepsItsFullStopAndGetsNoBracket() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(1, new AttributionStyle.Source("https://www.stern.de/wirtschaft/powerwall.html", "", false, 2, "Stern"));
        m.get(1).cites("„Die Powerwall speichert bis zu 13,5 Kilowattstunden“, sagt ein Sprecher von Tesla.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Der Speicher fasst bis zu 13,5 Kilowattstunden [1], so Tesla Inc.";
        assertEquals(in, style.paragraph(in));
        // two words the passage does not name together: no speaker to the style, not counted
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void theBracketOfAnEndTagFollowsTheNameInEveryForm() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-ertrag.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Wie hoch der Ertrag ausfällt, bestimmen nach Forschern der HTW Berlin vor allem Standort, "
                + "Ausrichtung und Verschattung.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Der Ertrag hängt vor allem vom Standort ab [29], so HTW Berlin (zitiert nach n-tv.de) weiter.",
                style.paragraph("Der Ertrag hängt vor allem vom Standort ab [29], so HTW Berlin weiter."));
        assertEquals("Der Ertrag hängt vor allem vom Standort ab, so HTW Berlin (zitiert nach n-tv.de) weiter [29].",
                style.paragraph("Der Ertrag hängt vor allem vom Standort ab, so HTW Berlin weiter [29]."));
        assertEquals("Der Ertrag hängt vor allem vom Standort ab, so HTW Berlin (zitiert nach n-tv.de). [29]",
                style.paragraph("Der Ertrag hängt vor allem vom Standort ab, so HTW Berlin. [29]"));
    }

    @Test
    public void diesIsNoSpeakerOfTheNewVerbs() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(11, new AttributionStyle.Source(
                "https://www.planet-wissen.de/geschichte/mittelalter/die_hanse/index.html",
                "", false, 2, "Planet-Wissen"));
        m.get(11).cites("Historiker gehen davon aus, dass diese Kaufleute schon früh gemeinsam nach Gotland segelten.");
        for (String same : new String[]{
                "Dies weist darauf hin, dass die Kaufleute früh zusammenarbeiteten [11].",
                "Dies macht deutlich, dass die Kaufleute früh zusammenarbeiteten [11].",
                "Dies unterstreicht, wie eng die Kaufleute zusammenarbeiteten [11]."}) {
            AttributionStyle style = new AttributionStyle(m);
            assertEquals(same, style.paragraph(same));
            assertEquals(0, style.quotesCredited());
        }
    }

    @Test
    public void anAssociationThatDemandsOnAMakersPageDoesNotBecomeTheMaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(17, new AttributionStyle.Source("https://www.ecoflow.com/de/blog/balkonkraftwerk-2000-watt", "", true, 3,
                "Ecoflow"));
        m.get(17).cites("Der Bundesverband Solarwirtschaft fordert seit Langem, die Grenze für Steckersolargeräte "
                + "auf 2000 Watt anzuheben.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Der Verband fordert, die Grenze für Balkonkraftwerke auf 2000 Watt anzuheben [17].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.speakersNamed());
    }

    @Test
    public void aWorksCouncilThatCriticisesDoesNotBecomeTheSite() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(35, new AttributionStyle.Source("https://www.betriebsrat.com/wissen/wearables", "", true, 3,
                "betriebsrat.com"));
        m.get(35).cites("Betriebsräte kritisieren, dass Wearables oft auch Leistungsdaten erfassen. Die Einführung "
                + "ist mit dem Betriebsrat abzustimmen.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Der Betriebsrat kritisiert, dass Wearables auch Leistungsdaten erfassen [35].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.sitesNamed());
    }

    @Test
    public void aDeviceThatPointsSomethingOutIsNoQuotedSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(12, new AttributionStyle.Source("https://www.haufe.de/arbeitsschutz/wearables-baustelle", "", false, 2,
                "Haufe"));
        m.get(12).cites("Laut Hersteller misst die Smartwatch den Puls alle fünf Sekunden.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Die Smartwatch weist darauf hin, wenn der Puls zu lange zu hoch ist [12].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void aMakersOwnToolsAreNoSpeakersItQuotes() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(17, new AttributionStyle.Source("https://www.ecoflow.com/de/blog/balkonkraftwerk-ertrag", "", true, 3,
                "Ecoflow"));
        m.get(17).cites("Wir empfehlen, die App und den Rechner schon vor dem Kauf zu nutzen.");
        for (String same : new String[]{
                "Der Rechner schätzt, wie viel Strom eine Anlage am eigenen Standort erzeugt [17].",
                "Die App hebt Verbrauchsspitzen farbig hervor, damit Nutzer ihre Geräte zur richtigen Zeit "
                        + "einschalten [17]."}) {
            AttributionStyle style = new AttributionStyle(m);
            assertEquals(same, style.paragraph(same));
            assertEquals(0, style.quotesCredited());
        }
    }

    @Test
    public void anExampleThatMakesSomethingClearIsNoQuotedSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-ertrag.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Wie die Verbraucherzentrale an einem Beispiel erklärt, spart eine Anlage mit 800 Watt rund "
                + "200 Euro im Jahr.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Das Beispiel macht deutlich, dass sich eine Anlage nach wenigen Jahren rechnet [29].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void anAgreementThatMakesClearIsNoQuotedSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(12, new AttributionStyle.Source("https://www.haufe.de/personal/arbeitsrecht/wearables-auf-der-baustelle",
                "", false, 2, "Haufe"));
        m.get(12).cites("Arbeitsrechtler empfehlen, in der Betriebsvereinbarung eine Leistungskontrolle ausdrücklich "
                + "auszuschließen.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Die Betriebsvereinbarung stellt klar, dass die Daten nicht der Leistungskontrolle dienen dürfen "
                + "[12].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void aNameThatPointsToSomethingIsNoQuotedSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(11, new AttributionStyle.Source(
                "https://www.planet-wissen.de/geschichte/mittelalter/die_hanse/index.html",
                "", false, 2, "Planet-Wissen"));
        m.get(11).cites("Der Name „Hanse“ bedeutet laut Historikern so viel wie Schar oder Gruppe.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Der Name verweist darauf, dass sich zuerst Kaufleute und erst später Städte zusammenschlossen "
                + "[11].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void aPronounOrArticleBeforeANewVerbIsNotCountedAsASpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(11, new AttributionStyle.Source(
                "https://www.planet-wissen.de/geschichte/mittelalter/die_hanse/index.html",
                "", false, 2, "Planet-Wissen"));
        m.get(11).cites("Lübeck war die wichtigste Stadt der Hanse.");
        AttributionStyle style = new AttributionStyle(m);
        String a = "Das unterstreicht, wie wichtig Lübeck für den Bund war [11].";
        String b = "Ein Ausfall weist darauf hin, dass die Verbindung zur Hanse riss [11].";
        assertEquals(a, style.paragraph(a));
        assertEquals(b, style.paragraph(b));
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void historicalSourcesInAPassageAreNoCreditLine() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(11, new AttributionStyle.Source(
                "https://www.planet-wissen.de/geschichte/mittelalter/die_hanse/index.html",
                "", false, 2, "Planet-Wissen"));
        m.get(11).cites("Schriftliche Quellen, etwa aus Lübeck und Hamburg, belegen den Handel mit Salz und Hering.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Mehrere Städte stiegen zu Zentren des Fernhandels auf, so Lübeck [11].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void aCreditLineDoesNotReachIntoTheNextSentence() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-ertrag.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Die Messwerte stammen aus einem Praxistest (Quelle: HTW Berlin). Laut den Forschern "
                + "entscheidet vor allem der Standort über den Ertrag.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Mehrere Faktoren bestimmen den Ertrag, so Standort [29].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void aCreditLineBeforeAnotherSentenceDoesNotCountAnExample() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-ertrag.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Die Messwerte stammen aus einem Praxistest (Quelle: HTW Berlin). Der Standort entscheidet "
                + "über den Ertrag.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Mehrere Faktoren bestimmen den Ertrag, so Standort [29].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void quelleAsAnOrdinaryNounGivesNobodyTheWord() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(7, new AttributionStyle.Source("https://balkonkraftwerk.blog/wechselrichter", "", true, 3,
                "balkonkraftwerk.blog"));
        m.put(17, new AttributionStyle.Source("https://www.ecoflow.com/de/blog/mikrowechselrichter", "", true, 3,
                "Ecoflow"));
        m.get(7).cites("Der Wechselrichter macht aus dem Gleichstrom Wechselstrom.");
        m.get(17).cites("Die Sonne ist eine kostenlose Quelle, die ein Balkonkraftwerk direkt in Strom umwandelt.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Laut Balkonkraftwerk ist der Wechselrichter wetterfest [17].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void aWordOfTheLanguageIsNoMisspeltNameAndKeepsItsFigureNote() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.arbeitsplatzsicherheit.de/wearables-baustelle", "", false, 3,
                "arbeitsplatzsicherheit.de"));
        m.get(5).cites("Auf einer Großbaustelle in Hamburg sank die Zahl der Unfälle nach der Einführung von "
                + "Sensorwesten um 40 Prozent.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Die Arbeitssicherheit verbesserte sich auf einer Großbaustelle mit Sensorwesten um 40 % "
                + "(Angabe von arbeitsplatzsicherheit.de) [5].",
                style.paragraph("Die Arbeitssicherheit verbesserte sich auf einer Großbaustelle mit Sensorwesten um "
                        + "40 % [5]."));
        assertEquals(1, style.figureNotes());
        assertEquals("Wearables können die Arbeitssicherheit auf Baustellen verbessern [5].",
                style.paragraph("Wearables können die Arbeitssicherheit auf Baustellen verbessern [5]."));
        assertEquals(1, style.changes().size());
    }

    @Test
    public void theDeviceBalkonkraftwerkStaysAWord() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(6, new AttributionStyle.Source("https://www.balkon-solarkraftwerk.de/ratgeber/leistung", "", true, 3,
                "balkon-solarkraftwerk.de"));
        m.get(6).cites("Ein Balkon-Solarkraftwerk darf seit 2024 bis zu 800 Watt ins Hausnetz einspeisen.");
        AttributionStyle style = new AttributionStyle(m);
        String device = "Ein Balkonkraftwerk darf seit 2024 bis zu 800 Watt ins Hausnetz einspeisen [6].";
        assertEquals(device, style.paragraph(device));
        assertEquals(0, style.changes().size());
    }

    @Test
    public void aWordOfAnotherCitedPassageInAQuotationStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(3, new AttributionStyle.Source("https://www.hansestadtgeschichte.de/luebeck", "", false, 2,
                "hansestadtgeschichte.de"));
        m.put(5, new AttributionStyle.Source("https://www.hansemuseum-beispiel.de/epochen", "", false, 2, ""));
        m.get(3).cites("Lübeck erhielt 1226 die Reichsfreiheit und wurde zum Haupt des Städtebundes.");
        m.get(5).cites("„Ohne Lübeck gäbe es keine Hansegeschichte“, sagt die Kuratorin der Ausstellung.");
        AttributionStyle style = new AttributionStyle(m);
        String quote = "Lübeck erhielt 1226 die Reichsfreiheit, und eine Kuratorin sagt: „Ohne Lübeck gäbe es keine "
                + "Hansegeschichte“ [3, 5].";
        assertEquals(quote, style.paragraph(quote));
    }

    @Test
    public void aThirdPartyNameIsNotRespelledIntoTheOtherGroupsSource() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(9, new AttributionStyle.Source(
                "https://www.bundesnetzagentur.de/DE/Vportal/Energie/Balkonkraftwerke/start.html",
                "Bundesnetzagentur", false, 1, ""));
        m.put(12, new AttributionStyle.Source("https://www.elektrohandwerk-heute.de/fachkraeftemangel", "", false, 2,
                ""));
        m.get(9).cites("Seit April 2024 müssen Steckersolargeräte nur noch im Marktstammdatenregister registriert "
                + "werden.");
        m.get(12).cites("Nach Angaben der Bundesagentur für Arbeit fehlen bundesweit rund 20.000 Elektrofachkräfte.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Laut Bundesagentur für Arbeit fehlen bundesweit rund 20.000 Elektrofachkräfte (zitiert nach "
                + "Elektrohandwerk-Heute) [12], weshalb Steckersolargeräte seit April 2024 nur noch im "
                + "Marktstammdatenregister registriert werden müssen [9].",
                style.paragraph("Laut Bundesagentur für Arbeit fehlen bundesweit rund 20.000 Elektrofachkräfte [12], "
                        + "weshalb Steckersolargeräte seit April 2024 nur noch im Marktstammdatenregister "
                        + "registriert werden müssen [9]."));
        assertEquals(1, style.quotesCredited());
    }

    @Test
    public void aHyphenatedPassageWordStillProtectsTheCompound() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(8, new AttributionStyle.Source("https://www.baustellen-arbeitssicherheit.de/wearables", "", false, 3,
                "baustellen-arbeitssicherheit.de"));
        m.get(8).cites("Smarte Helme erhöhen die Baustellen-Sicherheit, weil sie Stürze sofort melden.");
        AttributionStyle style = new AttributionStyle(m);
        String helmets = "Smarte Helme erhöhen die Baustellensicherheit, weil sie Stürze sofort melden [8].";
        assertEquals(helmets, style.paragraph(helmets));
    }

    @Test
    public void theSiteNameReplacesADifferentWordWithoutAHost() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(3, new AttributionStyle.Source("https://www.hansestadtgeschichte.de/luebeck", "", false, 2, ""));
        m.get(3).cites("Lübeck erhielt 1226 die Reichsfreiheit und wurde zum Haupt des Städtebundes.");
        AttributionStyle style = new AttributionStyle(m);
        String history = "Für die Hansegeschichte war das Jahr 1226 entscheidend, als Lübeck die Reichsfreiheit "
                + "erhielt [3].";
        assertEquals(history, style.paragraph(history));
    }

    @Test
    public void aMisspeltNameBehindLautGroupMovesBeforeTheGroup() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(17, new AttributionStyle.Source("https://balkonkraftwerkguide.de/wechselrichter-800-watt/", "", true, 3,
                "Balkonkraftwerkguide"));
        m.get(17).cites("Bei Änderungen an der Elektroinstallation sollte eine Fachkraft prüfen.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Laut Balkonkraftwerkguide [17] sollte bei Änderungen an der Elektroinstallation eine Fachkraft "
                + "prüfen.",
                style.paragraph("Laut [17] Balkonwerkguide sollte bei Änderungen an der Elektroinstallation eine "
                        + "Fachkraft prüfen."));
    }

    @Test
    public void lautGroupOfASourceWithoutAddressCrashes() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(1, new AttributionStyle.Source("", "", false, 2, ""));
        m.get(1).cites("Ein Steckersolargerät bis 800 Watt darf ohne Zustimmung des Netzbetreibers angeschlossen "
                + "werden.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Laut [1] ist die Anlage ohne Zustimmung des Netzbetreibers erlaubt.",
                style.paragraph("Laut [1] ist die Anlage ohne Zustimmung des Netzbetreibers erlaubt."));
    }

    @Test
    public void theAdjectiveLoudBeforeAMarkerIsNoSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.baumeister.de/smartwatches-auf-der-baustelle/", "", false, 2,
                "baumeister.de"));
        m.get(5).cites("Auf Baustellen herrscht oft ein Lärmpegel, bei dem Warntöne am Handgelenk untergehen.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Auf Baustellen ist es oft sehr laut [5], weshalb Warntöne einer Smartwatch leicht überhört werden.";
        assertEquals(s, style.paragraph(s));
        assertEquals(0, style.speakersNamed());
    }

    @Test
    public void soLautOfAConcessiveClauseStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(30, new AttributionStyle.Source("https://solaranbieter-vergleich.com/balkonkraftwerk-wechselrichter", "",
                true, 3, "Solaranbieter-Vergleich"));
        m.get(30).cites("Bei Hitze drosselt der Wechselrichter die Leistung, um sich zu schützen.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Auf dem Balkon stört das kaum, so laut der Lüfter des Wechselrichters auch ist [30].";
        assertEquals(s, style.paragraph(s));
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void soLautBeforeExamplesStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(23, new AttributionStyle.Source("https://www.mieterbund.de/balkonkraftwerk", "Deutscher Mieterbund",
                false, 2, "Mieterbund"));
        m.get(23).cites("Einige Länder fördern Steckersolargeräte mit eigenen Programmen, etwa Berlin und Bayern.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Mehrere Länder fördern Balkonkraftwerke, so laut Mieterbund Berlin und Bayern [23].";
        assertEquals(s, style.paragraph(s));
    }

    @Test
    public void aSmallWrittenThirdPartyNameAfterLautGroupStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(58, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-rechner", "", false, 2,
                "n-tv.de"));
        m.get(58).cites("Mit dem Rechner von co2online lässt sich abschätzen, nach wie vielen Jahren sich ein "
                + "Steckersolargerät bezahlt macht.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Laut [58] co2online lohnt sich ein Balkonkraftwerk meist nach wenigen Jahren.";
        assertEquals(s, style.paragraph(s));
    }

    @Test
    public void aSpeakerPhraseWithoutArticleAfterLautGroupStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(23, new AttributionStyle.Source("https://www.mieterbund.de/balkonkraftwerk", "Deutscher Mieterbund",
                false, 2, "Mieterbund"));
        m.get(23).cites("Nach aktuellen Zahlen der Bundesnetzagentur sind mehr als eine Million Steckersolargeräte "
                + "gemeldet.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Laut [23] aktuellen Zahlen der Bundesnetzagentur sind über eine Million Balkonkraftwerke gemeldet.";
        assertEquals(s, style.paragraph(s));
        assertEquals(0, style.speakersNamed());
    }

    @Test
    public void aLongerNameAfterLautGroupMovesWhole() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.verbraucherzentrale.de/wissen/energie/steckersolar", "",
                false, 2, "Verbraucherzentrale"));
        m.get(5).cites("Wie die Verbraucherzentrale NRW vorrechnet, hat sich ein Steckersolargerät meist nach sechs "
                + "bis neun Jahren bezahlt gemacht.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Laut Verbraucherzentrale NRW [5] lohnt sich ein Balkonkraftwerk meist nach sechs bis neun "
                + "Jahren.",
                style.paragraph("Laut [5] Verbraucherzentrale NRW lohnt sich ein Balkonkraftwerk meist nach sechs "
                        + "bis neun Jahren."));
    }

    @Test
    public void mehrereQuellenTheStyleWroteIsNoSpeakerLeft() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(4, new AttributionStyle.Source("https://www.regional-photovoltaik.de/balkonkraftwerk-mieter", "", true,
                3, "Regional-Photovoltaik"));
        m.put(23, new AttributionStyle.Source("https://www.mieterbund.de/balkonkraftwerk", "Deutscher Mieterbund",
                false, 2, "Mieterbund"));
        m.get(4).cites("Mieter haben seit 2024 einen Anspruch auf die Zustimmung des Vermieters.");
        m.get(23).cites("Der Vermieter darf die Zustimmung nur aus wichtigem Grund verweigern.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Laut mehreren Quellen [4, 23] haben Mieter einen Anspruch auf Zustimmung des Vermieters.",
                style.paragraph("Laut [4, 23] haben Mieter einen Anspruch auf Zustimmung des Vermieters."));
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void lautTwoGroupsJoinedByUndNamesBoth() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(2, new AttributionStyle.Source("https://www.balkonkraftwerk-fachhandel.de/blog/balkonkraftwerk-mieter",
                "", true, 3, "Balkonkraftwerk-Fachhandel"));
        m.put(23, new AttributionStyle.Source("https://www.mieterbund.de/balkonkraftwerk", "Deutscher Mieterbund",
                false, 2, "Mieterbund"));
        m.get(2).cites("Mieter brauchen für die Montage am Balkon die Zustimmung des Vermieters.");
        m.get(23).cites("Der Vermieter muss der Montage eines Steckersolargeräts in der Regel zustimmen.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Laut Mieterbund [23] und Balkonkraftwerk-Fachhandel [2] dürfen Mieter ein Balkonkraftwerk nur "
                + "mit Zustimmung des Vermieters anbringen.",
                style.paragraph("Laut [23] und [2] dürfen Mieter ein Balkonkraftwerk nur mit Zustimmung des "
                        + "Vermieters anbringen."));
    }

    @Test
    public void lautGroupBeforeASentenceThatNamesTheSourceStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(23, new AttributionStyle.Source("https://www.mieterbund.de/balkonkraftwerk", "Deutscher Mieterbund",
                false, 2, "Mieterbund"));
        m.get(23).cites("Der Deutsche Mieterbund rät, die Zustimmung des Vermieters schriftlich einzuholen.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Laut [23] rät der Deutsche Mieterbund, die Zustimmung des Vermieters schriftlich einzuholen.";
        assertEquals(s, style.paragraph(s));
    }

    @Test
    public void aMarkerReplacedByANameIsNoRole() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(58, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-ertrag", "", false, 2,
                "n-tv.de"));
        m.get(58).cites("Bei Südausrichtung ist der Ertrag am höchsten.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Laut n-tv.de [58] ist der Ertrag bei Südausrichtung am höchsten.",
                style.paragraph("Laut [58] ist der Ertrag bei Südausrichtung am höchsten."));
        assertFalse(style.changes().get(0).kinds.contains(AttributionStyle.ROLE_TO_NAME));
    }

    @Test
    public void aPassagesOwnExamplesAfterSoGiveNobodyTheWord() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.mittelalter-wissen.de/hanse/staedte", "", false, 2, ""));
        m.get(5).cites("Nicht alle Mitglieder waren gleich stark. Einige Hansestädte hatten besonderes Gewicht, so "
                + "Lübeck, Hamburg und Danzig.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Einige Hansestädte hatten besonderes Gewicht, so Lübeck [5].",
                style.paragraph("Einige Hansestädte hatten besonderes Gewicht, so Lübeck [5]."));
    }

    @Test
    public void aNameOfTwoWordsIsAskedOfThePassageAsAWhole() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(11, new AttributionStyle.Source("https://www.unserevorfahren.de/hanse/", "", true, 3, ""));
        m.get(11).cites("Die Hanse verband Küstenhäfen und Binnenstädte zu einem Netz. Laut Historikern war sie kein "
                + "Vorläufer der Europäischen Union.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Küstenhäfen, Flüsse, Straßen und Binnenstädte bildeten zusammen ein Netz, so das Europäische "
                + "Hansemuseum [11].";
        assertEquals(s, style.paragraph(s));
    }

    @Test
    public void aHyphenatedStateWhomAPassageMentionsIsAnExample() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(12, new AttributionStyle.Source("https://www.thega.de/balkonkraftwerk", "", false, 2, ""));
        m.get(12).cites("Nach Angaben der Verbraucherzentrale fördert Mecklenburg-Vorpommern Steckersolargeräte mit "
                + "bis zu 500 Euro.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Einige Länder fördern Steckersolargeräte, so Mecklenburg-Vorpommern [12].";
        assertEquals(s, style.paragraph(s));
    }

    @Test
    public void soLautBeforeAnAddressWrittenSmallKeepsOneFrame() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://balkon.solar/news/2025/11/14/neue-steckersolar-norm/", "",
                false, 2, "balkon.solar"));
        m.get(29).cites("Alle geeigneten Montagesysteme brauchen einen statischen Nachweis.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Alle geeigneten Montagesysteme brauchen einen statischen Nachweis, laut balkon.solar [29].",
                style.paragraph("Alle geeigneten Montagesysteme brauchen einen statischen Nachweis, so laut "
                + "balkon.solar [29]."));
    }

    @Test
    public void aWordOfTheLanguageInsideASourcesNameStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(3, new AttributionStyle.Source("https://www.solarstromerzeugung.de/balkonkraftwerk/", "", true, 3,
                "solarstromerzeugung.de"));
        m.get(3).cites("Im Winter liefert ein Balkonkraftwerk nur einen Bruchteil des Sommerertrags.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Die Solarerzeugung eines Balkonkraftwerks schwankt stark mit der Jahreszeit [3].";
        assertEquals(s, style.paragraph(s));
    }

    @Test
    public void lautMehrerenQuellenIsNoSpeakerLeft() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(4, new AttributionStyle.Source("https://regional-photovoltaik.de/balkonkraftwerk", "", true, 3, ""));
        m.put(9, new AttributionStyle.Source("https://reduco.ai/blog/balkonkraftwerk-2026-regeln-kosten", "Reduco",
                true, 3, ""));
        m.get(4).cites("Wohnungseigentümer haben einen Anspruch.");
        m.get(9).cites("Wohnungseigentümer haben einen Anspruch auf Zustimmung.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Für Wohnungseigentümer besteht laut mehreren Quellen [4, 9] ein grundsätzlicher Anspruch auf "
                + "Zustimmung.", style.paragraph("Für Wohnungseigentümer besteht laut [4, 9] ein grundsätzlicher "
                + "Anspruch auf Zustimmung."));
        assertEquals(0, style.speakersLeft());
    }
}
