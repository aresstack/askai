package com.aresstack.askai.research.bookrun;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

/**
 * The inputs the second review of 11.12.2026 found the export's attribution rules (A15, after their first review) wrong
 * on: an example after ", so" taken for a speaker because a passage ends a sentence so, a credit line read past its
 * first item, "nach" with any plural, a role renamed where the passage quotes another, short names like a law's, words
 * of the language respelled after a verb or ", so", "laut [n]" before a name written small, a determiner, an adjective
 * or the noun "Laut". The passages are written for the tests.
 */
public class ExportReviewRoundTwoCasesTest {
    @Test
    public void anExampleThePassageEndsWithSoGetsNoBracket() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.mittelalter-wissen.de/hanse/staedte", "", false, 2, ""));
        m.get(5).cites("Nicht alle Mitglieder waren gleich stark. Einige Hansestädte hatten besonderes Gewicht, so "
                + "Lübeck.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Einige Hansestädte hatten besonderes Gewicht, so Lübeck [5].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void onlyWhoGivesNachItsWordsIsASpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(11, new AttributionStyle.Source("https://www.planet-wissen.de/geschichte/mittelalter/die_hanse/", "",
                false, 2, "Planet Wissen"));
        m.get(11).cites("Nach Kriegen der Hanse gegen Dänemark wurde 1370 der Frieden von Stralsund geschlossen.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Mehrere Bünde norddeutscher Städte führten eigene Kriege, so die Hanse [11].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void aCreditLineCreditsItsFirstItemOnly() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-foerderung.html", "",
                false, 2, "n-tv.de"));
        m.get(29).cites("Einige Städte zahlen einen Zuschuss für Balkonkraftwerke.\n(Quelle: Verbraucherzentrale, "
                + "Beispielrechnung für Berlin)");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Einige Städte zahlen einen Zuschuss für Balkonkraftwerke, so Berlin [29].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
    }

    @Test
    public void soDerHerstellerStaysWhereThePassageGivesAnotherTheWord() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(2, new AttributionStyle.Source("https://www.balkonkraftwerk-fachhandel.de/blog/wechselrichter", "", true,
                3, "Balkonkraftwerk-Fachhandel"));
        m.get(2).cites("Laut Hoymiles beträgt die Garantie auf den HMS-800 zwölf Jahre.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Auf den Wechselrichter gibt es zwölf Jahre Garantie [2], so der Hersteller.";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.speakersNamed());
    }

    @Test
    public void soLautBetweenCommasIsASpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(3, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/netzbezug.html", "", false, 2, "n-tv.de"));
        m.get(3).cites("Laut Verbraucherzentrale sinkt der Netzbezug eines Haushalts mit Balkonkraftwerk um bis zu "
                + "20 Prozent.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Der Netzbezug sinkt, so laut Verbraucherzentrale, um bis zu 20 Prozent (zitiert nach n-tv.de) "
                + "[3].", style.paragraph("Der Netzbezug sinkt, so laut Verbraucherzentrale, um bis zu 20 Prozent "
                + "[3]."));
        assertEquals(1, style.quotesCredited());
    }

    @Test
    public void aSureSpeakerOfSeveralWordsNeedsAllOfThem() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-sparen.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Nach Angaben der Verbraucherzentrale können Balkonkraftwerke den deutschen Haushalten "
                + "jährlich bis zu 200 Euro sparen.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Laut der Deutschen Umwelthilfe spart ein Balkonkraftwerk einem Haushalt bis zu 200 Euro im Jahr "
                + "[29].";
        assertEquals(in, style.paragraph(in));
        assertEquals(0, style.quotesCredited());
        assertEquals(1, style.speakersLeft());
    }

    @Test
    public void aSpeakerThePassageQuotesWithSagtIsQuoted() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-grenze.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("„Wir fordern, die Grenze auf 2000 Watt anzuheben“, sagt der Bundesverband Solarwirtschaft.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Die Grenze sollte auf 2000 Watt steigen, so der Bundesverband Solarwirtschaft (zitiert nach "
                + "n-tv.de) [29].", style.paragraph("Die Grenze sollte auf 2000 Watt steigen, so der Bundesverband "
                + "Solarwirtschaft [29]."));
        assertEquals("Der Bundesverband Solarwirtschaft fordert, die Grenze auf 2000 Watt anzuheben (zitiert nach "
                + "n-tv.de) [29].", style.paragraph("Der Bundesverband Solarwirtschaft fordert, die Grenze auf 2000 "
                + "Watt anzuheben [29]."));
        assertEquals(2, style.quotesCredited());
    }

    @Test
    public void aBodyWhoseShortNameEndsInGSpeaksWhereThePassageGivesItTheWord() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(6, new AttributionStyle.Source("https://www.topagrar.com/technik/agri-pv", "top agrar", false, 2, ""));
        m.get(6).cites("Die DLG fordert, Agri-PV-Anlagen steuerlich wie landwirtschaftliche Flächen zu behandeln.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Die DLG fordert, Agri-PV-Anlagen steuerlich wie landwirtschaftliche Flächen zu behandeln "
                + "(zitiert nach top agrar) [6].",
                style.paragraph("Die DLG fordert, Agri-PV-Anlagen steuerlich wie landwirtschaftliche Flächen zu "
                + "behandeln [6]."));
        assertEquals("Agri-PV-Anlagen sollten wie landwirtschaftliche Flächen behandelt werden, so die DLG (zitiert "
                + "nach top agrar) [6].", style.paragraph("Agri-PV-Anlagen sollten wie landwirtschaftliche Flächen "
                + "behandelt werden, so die DLG [6]."));
        assertEquals(2, style.quotesCredited());
        Map<Integer, AttributionStyle.Source> n = new LinkedHashMap<Integer, AttributionStyle.Source>();
        n.put(35, new AttributionStyle.Source("https://www.haufe.de/personal/arbeitsrecht/wearables-mitbestimmung.html",
                "", false, 2, "Haufe"));
        n.get(35).cites("„Der Betriebsrat muss bei Wearables mitbestimmen“, sagt das BAG. Das BAG stellte klar, dass "
                + "der Betriebsrat mitbestimmen muss.");
        AttributionStyle court = new AttributionStyle(n);
        assertEquals("Das BAG betont, dass der Betriebsrat bei Wearables mitbestimmt (zitiert nach Haufe) [35].",
                court.paragraph("Das BAG betont, dass der Betriebsrat bei Wearables mitbestimmt [35]."));
        assertEquals("Das BAG stellt klar, dass der Betriebsrat bei Wearables mitbestimmt (zitiert nach Haufe) [35].",
                court.paragraph("Das BAG stellt klar, dass der Betriebsrat bei Wearables mitbestimmt [35]."));
    }

    @Test
    public void aNameOfSeveralWordsInAnotherCaseOfThePassageIsTheSameSpeaker() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-sparen.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Nach Angaben der Deutschen Umwelthilfe können Balkonkraftwerke einem Haushalt jährlich bis "
                + "zu 200 Euro sparen.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Ein Balkonkraftwerk spart einem Haushalt bis zu 200 Euro im Jahr, so die Deutsche Umwelthilfe "
                + "(zitiert nach n-tv.de) [29].",
                style.paragraph("Ein Balkonkraftwerk spart einem Haushalt bis zu 200 Euro im Jahr, so die Deutsche "
                + "Umwelthilfe [29]."));
        assertEquals(1, style.quotesCredited());
    }

    @Test
    public void aNameEndingInCoIsNoAbbreviation() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(3, new AttributionStyle.Source("https://www.pv-magazine.de/2026/speicher", "", false, 2, "pv magazine"));
        m.get(3).cites("Laut SolarCo halten die Module mindestens 30 Jahre.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Die Module halten mindestens 30 Jahre [3], so SolarCo (zitiert nach pv magazine).",
                style.paragraph("Die Module halten mindestens 30 Jahre [3], so SolarCo."));
        assertEquals(1, style.quotesCredited());
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void aMakersCompoundOfTheRoleKeepsTheRename() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(17, new AttributionStyle.Source("https://www.ecoflow.com/de/blog/garantie", "", true, 3, "EcoFlow"));
        m.get(17).cites("Als Hersteller tragbarer Powerstations gewähren wir fünf Jahre Herstellergarantie auf alle "
                + "Geräte.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Laut EcoFlow gilt eine Garantie von fünf Jahren [17].",
                style.paragraph("Laut dem Hersteller gilt eine Garantie von fünf Jahren [17]."));
        assertEquals(1, style.speakersNamed());
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void productsWithACapitalInsideThePassageNamesAreNoSpeakersLeft() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(30, new AttributionStyle.Source("https://www.n-tv.de/technik/wechselrichter-app.html", "", false, 2,
                "n-tv.de"));
        m.get(30).cites("Viele Wechselrichter lassen sich per App überwachen, darunter der PowerStream.");
        AttributionStyle style = new AttributionStyle(m);
        String a = "Viele Wechselrichter lassen sich per App überwachen, so der PowerStream [30].";
        String b = "Die FritzBox weist darauf hin, wenn das WLAN ausfällt [30].";
        assertEquals(a, style.paragraph(a));
        assertEquals(b, style.paragraph(b));
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void lautGroupBeforeANameWrittenSmallThatThePassageQuotesStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.ecoflow.com/de/blog/smart-home", "", true, 3, "Ecoflow"));
        m.get(5).cites("Smarte Thermostate senken laut eprimo die Heizkosten spürbar.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Laut [5] eprimo senken smarte Thermostate die Heizkosten spürbar.";
        assertEquals(s, style.paragraph(s));
        assertEquals(0, style.markersNamed());
    }

    @Test
    public void theFirstWordOfAnotherBodysNameIsNotRespelled() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(3, new AttributionStyle.Source("https://www.bundesnetzagentur.de/balkonkraftwerk", "Bundesnetzagentur",
                false, 1, "Bundesnetzagentur"));
        m.get(3).cites("Im Marktstammdatenregister sind über eine Million Steckersolargeräte eingetragen.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Laut Bundesagentur für Arbeit [3] fehlen vielen Betrieben Elektrofachkräfte für die Anmeldung.";
        assertEquals(s, style.paragraph(s));
        assertEquals(1, style.speakersLeft());
    }

    @Test
    public void anAcronymBehindAMovedNameStaysBehindTheGroup() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(9, new AttributionStyle.Source("https://reduco.ai/blog/balkonkraftwerk-2026-regeln-kosten", "Reduco",
                true, 3, ""));
        m.get(9).cites("In einer Eigentümergemeinschaft müssen die Eigentümer der Anlage zustimmen.");
        AttributionStyle style = new AttributionStyle(m);
        String out = style.paragraph("Mieter dürfen eine Anlage anbringen, wobei laut [9] Reduco WEG und Vermieter "
                + "vorher zustimmen müssen.");
        assertFalse(out.contains("Reduco WEG [9]"));
        String bgb = style.paragraph("Seit 2024 gilt laut [9] Reduco BGB § 554 auch für Steckersolargeräte.");
        assertFalse(bgb.contains("Reduco BGB [9]"));
    }

    @Test
    public void aNameOfSeveralWordsAtTheStartIsNotSplit() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.verbraucherzentrale.de/wissen/energie/steckersolar", "",
                false, 2, "Verbraucherzentrale"));
        m.get(5).cites("Ein Steckersolargerät hat sich meist nach sechs bis neun Jahren bezahlt gemacht.");
        AttributionStyle style = new AttributionStyle(m);
        String out = style.paragraph("Laut [5] Verbraucherzentrale Bayern lohnt sich ein Balkonkraftwerk meist nach "
                + "sechs bis neun Jahren.");
        assertFalse(out.contains("Verbraucherzentrale [5] Bayern"));
    }

    @Test
    public void theObjectOfAVerbIsNotRespelled() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(8, new AttributionStyle.Source("https://www.arbeitsplatzsicherheit.de/smartwatch", "", false, 2,
                "arbeitsplatzsicherheit.de"));
        m.get(8).cites("Eine Smartwatch kann Stürze erkennen und automatisch einen Notruf absetzen.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Eine regelmäßige Unterweisung stellt die Arbeitssicherheit sicher [8].";
        assertEquals(s, style.paragraph(s));
        String t = "Das Arbeitsschutzgesetz räumt der Arbeitssicherheit Vorrang vor der Produktivität ein [8].";
        assertEquals(t, style.paragraph(t));
        assertEquals(0, style.changes().size());
    }

    @Test
    public void aWordAfterSoIsNotRespelled() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(8, new AttributionStyle.Source("https://www.arbeitsplatzsicherheit.de/smartwatch", "", false, 2,
                "arbeitsplatzsicherheit.de"));
        m.get(8).cites("Eine Smartwatch kann Stürze erkennen und automatisch einen Notruf absetzen.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Smartwatches helfen in vielen Bereichen, so Arbeitssicherheit, Logistik und Wartung [8].";
        assertEquals(s, style.paragraph(s));
        assertEquals(0, style.changes().size());
    }

    @Test
    public void soLautBeforeAListWithAnExampleStays() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(23, new AttributionStyle.Source("https://www.mieterbund.de/balkonkraftwerk", "Deutscher Mieterbund",
                false, 2, "Mieterbund"));
        m.put(26, new AttributionStyle.Source("https://www.ndr.de/ratgeber/verbraucher/balkonkraftwerk-foerderung", "",
                false, 2, "NDR"));
        m.get(23).cites("Einige Länder und Kommunen fördern Steckersolargeräte mit eigenen Programmen.");
        m.get(26).cites("Zuschüsse für Steckersolargeräte gibt es unter anderem in Hamburg und Bremen.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Einige Länder fördern Steckersolargeräte, so laut Mieterbund [23] und Hamburg [26].";
        assertEquals(s, style.paragraph(s));
    }

    @Test
    public void theNounLautAndTheAdjectiveLautGetNoName() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.baumeister.de/smartwatches-auf-der-baustelle/", "", false, 2,
                "baumeister.de"));
        m.get(5).cites("Der Warnton der Uhr ist ein kurzer, schriller Ton von etwa 85 Dezibel.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Der Warnton der Uhr ist ein kurzer, schriller Laut [5] mit etwa 85 Dezibel.";
        assertEquals(s, style.paragraph(s));
        String t = "Viele Lüfter arbeiten bei Volllast unangenehm laut [5] bei über 40 Dezibel.";
        assertEquals(t, style.paragraph(t));
        assertEquals(0, style.markersNamed());
    }

    @Test
    public void aMisspeltNameInTheGenitiveIsPutRight() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(17, new AttributionStyle.Source("https://balkonkraftwerkguide.de/wechselrichter-800-watt/", "", true, 3,
                "Balkonkraftwerkguide"));
        m.get(17).cites("Bei Änderungen an der Elektroinstallation sollte eine Fachkraft prüfen.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Nach Angaben des Balkonkraftwerkguides sollte eine Fachkraft prüfen [17].",
                style.paragraph("Nach Angaben des Balkonwerkguides sollte eine Fachkraft prüfen [17]."));
        assertEquals(0, style.speakersLeft());
    }

    @Test
    public void theUndBranchChecksTheWordsBehindTheSecondGroup() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(2, new AttributionStyle.Source("https://www.balkonkraftwerk-fachhandel.de/blog/balkonkraftwerk-mieter",
                "", true, 3, "Balkonkraftwerk-Fachhandel"));
        m.put(23, new AttributionStyle.Source("https://www.mieterbund.de/balkonkraftwerk", "Deutscher Mieterbund",
                false, 2, "Mieterbund"));
        m.get(2).cites("Nach aktuellen Zahlen der Bundesnetzagentur sind über eine Million Steckersolargeräte "
                + "gemeldet.");
        m.get(23).cites("Die Bundesnetzagentur zählt mehr als eine Million gemeldete Steckersolargeräte.");
        AttributionStyle style = new AttributionStyle(m);
        String s = "Laut [23] und [2] aktuellen Zahlen der Bundesnetzagentur sind über eine Million Balkonkraftwerke "
                + "gemeldet.";
        assertEquals(s, style.paragraph(s));
        String t = "Laut [23] und [2] einer Umfrage wollen viele Mieter ein Balkonkraftwerk.";
        assertEquals(t, style.paragraph(t));
        assertEquals(0, style.markersNamed());
    }

    @Test
    public void aSpeakersOwnWordsBehindTheGroupGetNoName() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(12, new AttributionStyle.Source("https://www.verbraucherzentrale.de/wissen/energie/steckersolar", "",
                false, 2, "Verbraucherzentrale"));
        m.get(12).cites("Steckersolargeräte müssen den geltenden Vorschriften entsprechen und im "
                + "Marktstammdatenregister gemeldet werden.");
        AttributionStyle style = new AttributionStyle(m);
        for (String s : new String[]{
                "Balkonkraftwerke müssen laut [12] geltenden Vorschriften im Marktstammdatenregister gemeldet werden.",
                "Laut [12] neuesten amtlichen Zahlen sind über eine Million Geräte gemeldet.",
                "Laut [12] dieser Umfrage wollen viele Mieter ein Balkonkraftwerk."}) {
            assertEquals(s, style.paragraph(s));
        }
        assertEquals(0, style.markersNamed());
    }

    @Test
    public void lautGroupBeforeTheLastWordGetsTheName() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(23, new AttributionStyle.Source("https://www.mieterbund.de/balkonkraftwerk", "Deutscher Mieterbund",
                false, 2, "Mieterbund"));
        m.get(23).cites("Für die Eintragung ins Marktstammdatenregister fallen keine Gebühren an.");
        AttributionStyle style = new AttributionStyle(m);
        assertEquals("Mieter zahlen für die Anmeldung laut Mieterbund [23] nichts.",
                style.paragraph("Mieter zahlen für die Anmeldung laut [23] nichts."));
        assertEquals("Das gilt laut Mieterbund [23] auch.", style.paragraph("Das gilt laut [23] auch."));
    }

    @Test
    public void anEndTagInsideTheWritersBracketGetsNoSecondBracket() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(29, new AttributionStyle.Source("https://www.n-tv.de/ratgeber/balkonkraftwerk-ertrag.html", "", false, 2,
                "n-tv.de"));
        m.get(29).cites("Der Standort entscheidet über den Ertrag.\n(Quelle: HTW Berlin)");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Der Ertrag hängt vom Standort ab („Der Standort entscheidet“, so HTW Berlin) [29].";
        assertEquals(in, style.paragraph(in));
        assertEquals("the same tag outside a bracket", "Der Standort entscheidet über den Ertrag, so HTW Berlin "
                + "(zitiert nach n-tv.de) [29].", style.paragraph("Der Standort entscheidet über den Ertrag, so HTW "
                + "Berlin [29]."));
    }

    @Test
    public void lautGroupGetsNoNameWhereTheSentenceNamesTheSourceAfterVon() {
        Map<Integer, AttributionStyle.Source> m = new LinkedHashMap<Integer, AttributionStyle.Source>();
        m.put(5, new AttributionStyle.Source("https://www.ecoflow.com/de/blog/wechselrichter", "", true, 3, "Ecoflow"));
        m.get(5).cites("Der Wirkungsgrad des Wechselrichters liegt bei 97 Prozent.");
        AttributionStyle style = new AttributionStyle(m);
        String in = "Laut [5] liegt der Wirkungsgrad des Wechselrichters nach Angaben von Ecoflow bei 97 Prozent.";
        assertEquals(in, style.paragraph(in).replace(" (Angabe von Ecoflow)", ""));
        assertEquals(0, style.markersNamed());
    }
}
