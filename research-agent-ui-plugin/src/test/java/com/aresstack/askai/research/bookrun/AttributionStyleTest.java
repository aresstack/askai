package com.aresstack.askai.research.bookrun;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link AttributionStyle} on sentences of the book of 9.12.2026 ("Wearables auf Baustellen", written by
 * google/gemma-4-26b-a4b-it). The sources carry the numbers, addresses and rated publishers of that book's list; none
 * of the names stands in the program.
 */
public class AttributionStyleTest {

    private static final String ANDROID_URL = "https://source.android.com/docs/core/interaction/sensors/sensor-types"
            + "?hl=de";
    private static final String LORA_URL = "https://www.lora-wan.de/anwendungen/smart-wearables-bauarbeiter-lorawan/";

    /** The sources of the book the sentences below cite; whether a source speaks for itself is the profile's kind. */
    private static AttributionStyle style() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(1, source("https://www.sicherearbeit.at/ausgaben/2025/ausgabe-1-2025/wearables-steigerung-der-"
                + "arbeitssicherheit", "Sichere Arbeit", false));
        sources.put(4, source("https://www.compdocs.de/blog/wearables-iot-arbeitsschutz", "CompDocs", true));
        sources.put(6, source(ANDROID_URL, "Google (Android Open Source Project)", true));
        sources.put(7, source("https://www.univio.com/de/blog/internet-of-things-iot-im-bauwesen-sicherheit-und-"
                + "prozessoptimierung-auf-der-baustelle-durch-echtzeitdaten/", "Univio", true));
        sources.put(8, source("https://autosen.com/de/Wissenswertes/Anwendungen-Loesungen/Arten-von-Sensoren-und-ihr-"
                + "Einsatz-in-der-Industrie", "autosen gmbh", true));
        sources.put(9, source("https://www.built-smart-hub.com/post/smart-construction-sites", "Built Smart Hub",
                true));
        sources.put(10, source("https://arbeitsschutz-aktuell.hinte-messe.de/wearables-und-sensorik-im-arbeitsschutz-"
                + "you-never-walk-alone/", "hinte-messe", false));
        sources.put(11, source("https://www.mokosmart.com/de/iot-in-construction/", "MokoSmart", true));
        sources.put(13, source(LORA_URL, "lora-wan.de", true));
        sources.put(14, source("https://remato.com/de/blog/rfid-in-der-bauindustrie-wie-rfid-kartenleser-den-"
                + "baustellenzugang-und-die-sicherheit-revolutionieren/", "Remato", true));
        sources.put(18, source("https://www.betriebsrat.com/wissen/datenschutz-und-digitalisierung/datenschutz",
                "betriebsrat.com", true));
        sources.put(22, source("https://www.hrtime.de/blog/dsgvo-zeiterfassung-datenschutz-arbeitgeber/", "HRTime",
                true));
        sources.put(27, source("https://arbeitundtechnik.gpa.at/beschlagwortet/wearables/", "Arbeiterkammer Graz (GPA "
                + "- Gewerkschaft/Kammer-Kontext)", true));
        // [28] of the book lokal1
        sources.put(28, source("https://omniwot.com/iot-trends-2026/industrial-wearables-smart-helmets-watches-2026/"
                + "4033/", "OmniWOT", true));
        return new AttributionStyle(sources);
    }

    /** A source as the export hands it over: the publisher as the source list prints it. */
    private static AttributionStyle.Source source(String url, String ratedPublisher, boolean ownInterest) {
        return new AttributionStyle.Source(url, BookRunExport.publisher(ratedPublisher, url), ownInterest);
    }

    /** Section 1.3, second paragraph: seven sentences, each opening with its speaker. */
    private static final String ONE_THREE = "Nach Angaben von Android liefert ein Beschleunigungsmesser Daten über "
            + "die Beschleunigung des Geräts entlang der drei Sensorachsen [6]. Nach Angaben von Android umfassen "
            + "diese Messungen sowohl die physische Beschleunigung, welche eine Änderung der Geschwindigkeit "
            + "darstellt, als auch die Schwerkraft [6]. Nach Angaben von Android werden die gemessenen Werte in den "
            + "Feldern „x“, „y“ und „z“ von „sensors_event_t.acceleration“ gemeldet [6]. Nach Angaben des Anbieters "
            + "führt ein Ereignis wie das Berühren des Bodens mit dem Fuß zu einer starken "
            + "Beschleunigungsschwankung, welche durch den Zeitstempel des Ereignisses „sensors_event_t.timestamp“ "
            + "erfasst wird [6]. Laut Angaben des Herstellers Lora-Wan können Beschleunigungssensoren auffällige "
            + "Bewegungsmuster erkennen [13]. Nach Angaben des Herstellers Lora-Wan hängt die Frage, ob diese Muster "
            + "tatsächlich auf einen Sturz hindeuten, von Faktoren wie dem Trageort, den allgemeinen "
            + "Arbeitsbewegungen und dem verwendeten Erkennungsverfahren ab [13]. Nach Angaben des Herstellers sollte "
            + "eine Meldung nach der Detektion lediglich als „mögliches Sturzereignis“ bezeichnet werden, solange "
            + "der Unfall nicht bestätigt wurde [13].";

    @Test
    public void theParagraphOfSectionOneThree() {
        String styled = style().paragraph(ONE_THREE);

        assertEquals("Nach Angaben von Android liefert ein Beschleunigungsmesser Daten über die Beschleunigung des "
                + "Geräts entlang der drei Sensorachsen [6]. Demnach umfassen diese Messungen sowohl die physische "
                + "Beschleunigung, welche eine Änderung der Geschwindigkeit darstellt, als auch die Schwerkraft [6]. "
                + "Nach Angaben von Android werden die gemessenen Werte in den Feldern „x“, „y“ und „z“ von "
                + "„sensors_event_t.acceleration“ gemeldet [6]. Demnach führt ein Ereignis wie das Berühren des "
                + "Bodens mit dem Fuß zu einer starken Beschleunigungsschwankung, welche durch den Zeitstempel des "
                + "Ereignisses „sensors_event_t.timestamp“ erfasst wird [6]. Laut Angaben von Lora-Wan können "
                + "Beschleunigungssensoren auffällige Bewegungsmuster erkennen [13]. Demnach hängt die Frage, ob "
                + "diese Muster tatsächlich auf einen Sturz hindeuten, von Faktoren wie dem Trageort, den "
                + "allgemeinen Arbeitsbewegungen und dem verwendeten Erkennungsverfahren ab [13]. Nach Angaben von "
                + "Lora-Wan sollte eine Meldung nach der Detektion lediglich als „mögliches Sturzereignis“ bezeichnet "
                + "werden, solange der Unfall nicht bestätigt wurde [13].", styled);

        assertFalse(styled, styled.contains("Hersteller"));
        assertFalse(styled, styled.contains("Anbieter"));
        List<String> sentences = AttributionStyle.sentences(styled);
        assertEquals(7, sentences.size());
        int named = 0;
        for (String sentence : sentences) {
            // the verb stays in second place: an opener or "Demnach" stands before it, never the verb itself
            assertTrue(sentence, sentence.matches("(?s)(?:(?:Nach|Laut) Angaben von (?:Android|Lora-Wan)|Demnach) "
                    + "(?:liefert|umfassen|werden|führt|können|hängt|sollte) .*"));
            named += sentence.startsWith("Demnach") ? 0 : 1;
        }
        assertEquals("at most four openers with a name", 4, named);
        assertEquals("every sentence keeps its marker", 7, styled.split("\\[(?:6|13)]", -1).length - 1);

        // a sentence that does not go on with its verb is left as it is, and no run counts across it
        String apposition = "Nach Angaben von Android, dem Betriebssystem von Google, liefert ein Beschleunigungsmesser "
                + "Daten über die Beschleunigung des Geräts entlang der drei Sensorachsen [6]. Nach Angaben von "
                + "Android, dem Betriebssystem von Google, umfassen diese Messungen auch die Schwerkraft [6]. Nach "
                + "Angaben von Android werden die gemessenen Werte in drei Feldern gemeldet [6].";
        assertEquals(apposition, style().paragraph(apposition));
    }

    /** Sections 1.2, 2.2, 1.4, 4.1 and 3.5: "der Hersteller Compdocs", "des Herstellers Android". */
    @Test
    public void aRoleWordBeforeTheNameOfACitedSourceGoes() {
        AttributionStyle style = style();
        assertEquals("Nach Angaben von Android gibt ein Sensor für die relative Luftfeuchtigkeit den Wert der "
                + "Umgebung in Prozent zurück [6].", style.paragraph("Nach Angaben des Herstellers Android gibt ein "
                + "Sensor für die relative Luftfeuchtigkeit den Wert der Umgebung in Prozent zurück [6]."));
        assertEquals("the name as the publisher writes it", "Ergänzend dazu gibt CompDocs an, dass Temperatursensoren "
                + "die Körperkerntemperatur überwachen, um vor Überhitzung zu warnen [4].", style.paragraph("Ergänzend "
                + "dazu gibt der Hersteller Compdocs an, dass Temperatursensoren die Körperkerntemperatur "
                + "überwachen, um vor Überhitzung zu warnen [4]."));
        assertEquals("the subject stays in front of the verb", "Built Smart Hub führt weiter aus, dass die "
                + "Überwachung der Herzfrequenz und der Körpertemperatur dazu dient, Überhitzung oder Erschöpfung "
                + "frühzeitig zu identifizieren [9].", style.paragraph("Der Hersteller Built-Smart-Hub führt weiter "
                + "aus, dass die Überwachung der Herzfrequenz und der Körpertemperatur dazu dient, Überhitzung oder "
                + "Erschöpfung frühzeitig zu identifizieren [9]."));
        assertEquals("Zudem warnt CompDocs davor, dass Fehlalarme zu einer Alarm-Müdigkeit führen können [4].",
                style.paragraph("Zudem warnt der Hersteller Compdocs davor, dass Fehlalarme zu einer "
                        + "Alarm-Müdigkeit führen können [4]."));
        assertEquals("Um eine zuverlässige Funktion im Freien zu gewährleisten, empfiehlt Remato die Wahl von "
                + "Lesegeräten mit einer Schutzart von IP65 oder höher [14].", style.paragraph("Um eine zuverlässige "
                + "Funktion im Freien zu gewährleisten, empfiehlt der Hersteller Remato die Wahl von Lesegeräten mit "
                + "einer Schutzart von IP65 oder höher [14]."));
        assertEquals("the name as the sentence writes it", "Zudem ermöglichen laut Angaben von MOKOSmart LoRaWAN "
                + "GPS-Tracker sowie Bluetooth-Asset-Tags die Erlangung genauer Echtzeitinformationen über den "
                + "Standort und die Nutzung von Maschinen [11].", style.paragraph("Zudem ermöglichen laut Angaben des "
                + "Herstellers MOKOSmart LoRaWAN GPS-Tracker sowie Bluetooth-Asset-Tags die Erlangung genauer "
                + "Echtzeitinformationen über den Standort und die Nutzung von Maschinen [11]."));
        assertEquals("the nameless speaker of the second clause is the one source the sentence cites", "Nach Angaben "
                + "von HRTime fordert Art. 13 DSGVO konkrete Angaben zu Zweck, Rechtsgrundlage, Speicherdauer, "
                + "Empfängern und Betroffenenrechten [22], wobei die Informationen nach Angaben von HRTime zudem "
                + "erläutern müssen, welche Daten zu welchem Zweck verarbeitet werden, wie lange sie gespeichert "
                + "werden, wer Zugriff hat und welche Rechte die Betroffenen haben [22].", style.paragraph("Nach "
                + "Angaben des Anbieters Hrtime fordert Art. 13 DSGVO konkrete Angaben zu Zweck, Rechtsgrundlage, "
                + "Speicherdauer, Empfängern und Betroffenenrechten [22], wobei die Informationen nach Angaben des "
                + "Anbieters zudem erläutern müssen, welche Daten zu welchem Zweck verarbeitet werden, wie lange sie "
                + "gespeichert werden, wer Zugriff hat und welche Rechte die Betroffenen haben [22]."));
    }

    /** "Hrtime" is HRTime, "Sicherearbeit" is Sichere Arbeit; a publisher that is another name changes nothing. */
    @Test
    public void aNameIsRespelledOnlyWhenTheLettersAreThePublishers() {
        AttributionStyle style = style();
        assertEquals("Laut HRTime ist bei der Einsatz von biometrischer Zeiterfassung eine "
                + "Datenschutz-Folgenabschätzung (DSFA) nach Art. 35 DSGVO zwingend erforderlich [22].",
                style.paragraph("Laut Hrtime ist bei der Einsatz von biometrischer Zeiterfassung eine "
                        + "Datenschutz-Folgenabschätzung (DSFA) nach Art. 35 DSGVO zwingend erforderlich [22]."));
        assertEquals("Laut Sichere Arbeit können Wearables Temperaturabweichungen erkennen und Warnungen an die "
                + "tragenden Personen oder an externe Stellen senden [1].", style.paragraph("Laut Sicherearbeit "
                + "können Wearables Temperaturabweichungen erkennen und Warnungen an die tragenden Personen oder an "
                + "externe Stellen senden [1]."));

        String company = "In Bezug auf die Temperaturüberwachung gibt Autosen an, dass zur Erfassung von "
                + "Temperaturänderungen Technologien wie Thermoelemente, Widerstandsthermometer oder "
                + "Infrarotstrahlung verwendet werden [8].";
        assertEquals("„autosen gmbh“ has other letters than „Autosen“", company, style.paragraph(company));
        String label = "Laut der Hinte-Messe können tragbare Sensoren Lärm sowie Vibrationen, Temperatur und "
                + "Schadstoffe in der Luft erfassen [10].";
        assertEquals("a publisher that is only the address again is no spelling", label, style.paragraph(label));
        String uncited = "Laut Hrtime ist das Mitbestimmungsrecht erzwingbar [18].";
        assertEquals("only the sources a sentence cites are looked at", uncited, style.paragraph(uncited));

        assertEquals("hrtime", AttributionStyle.letters("HRTime"));
        assertEquals("builtsmarthub", AttributionStyle.letters("Built-Smart-Hub"));
        assertEquals("HRTime", source("https://www.hrtime.de/blog/x", "HRTime", true).shown());
        assertEquals("the address's name where the publisher is no spelling of it", "Lora-Wan",
                source(LORA_URL, "lora-wan.de", true).shown());
        assertEquals("Android", source(ANDROID_URL, "Google (Android Open Source Project)", true).shown());
    }

    /** Sections 1.5 and 4.1: the second of two sentences with the same opener reads "Demnach". */
    @Test
    public void everySecondOpenerOfTheSameSpeakerBecomesDemnach() {
        AttributionStyle style = style();
        assertEquals("Laut Univio werden die gesammelten Daten auf einer Datenplattform gespeichert und "
                + "verarbeitet, was häufig in der Cloud geschieht [7]. Demnach ermöglichen diese Plattformen die "
                + "Datenanalyse, die Erstellung von Berichten sowie die Visualisierung von Informationen [7]. Nach "
                + "Angaben der Datenplattform nutzen Anwendungen und Software die verarbeiteten Daten, um fundierte "
                + "Entscheidungen zu treffen und wertvolle Erkenntnisse zu generieren [7].", style.paragraph("Laut "
                + "Univio werden die gesammelten Daten auf einer Datenplattform gespeichert und verarbeitet, was "
                + "häufig in der Cloud geschieht [7]. Laut Univio ermöglichen diese Plattformen die Datenanalyse, "
                + "die Erstellung von Berichten sowie die Visualisierung von Informationen [7]. Nach Angaben der "
                + "Datenplattform nutzen Anwendungen und Software die verarbeiteten Daten, um fundierte "
                + "Entscheidungen zu treffen und wertvolle Erkenntnisse zu generieren [7]."));

        // another opener in between ends the run: both stay named
        String apart = "Laut Univio werden die gesammelten Daten auf einer Datenplattform gespeichert [7]. Durch die "
                + "Vernetzung der Geräte ist eine Echtzeit-Datenverarbeitung möglich [1]. Laut Univio ermöglichen "
                + "diese Plattformen die Datenanalyse [7].";
        assertEquals(apart, style.paragraph(apart));
        // the opener is not the whole front of the sentence: unsure, unchanged
        String two = "Laut Univio und CompDocs werden die gesammelten Daten in der Cloud gespeichert [4, 7]. Laut "
                + "Univio und CompDocs ermöglichen diese Plattformen die Datenanalyse [4, 7].";
        assertEquals(two, style.paragraph(two));
        // "nach" of time is no speaker
        String time = "Nach Feierabend werden die Geräte geladen [7]. Nach Feierabend werden die Daten übertragen [7].";
        assertEquals(time, style.paragraph(time));
        // a paragraph is the bound: the first sentence of the next one keeps its speaker
        assertEquals("Laut Univio ermöglichen diese Plattformen die Datenanalyse [7].", style.paragraph("Laut Univio "
                + "ermöglichen diese Plattformen die Datenanalyse [7]."));
    }

    /**
     * The nameless speaker gets its name only where the sentence goes on with its verb. The first sentence is that
     * of section 3.6 of the book or1 with the attribute a writer may add; the others are the sentences of 1.2 the
     * same way.
     */
    @Test
    public void aNamelessSpeakerWithAnAttributeOfItsOwnKeepsItsRoleWord() {
        AttributionStyle style = style();
        String association = "Nach Angaben des Verbands der österreichischen Privatangestellten halten Wearables wie "
                + "Brillen zur Maschinenanleitung oder Handschuhe zur Lagerführung als Arbeitsutensilien Einzug in "
                + "den Arbeitsalltag [27].";
        assertEquals("the speaker is the association of the employees, not the site", association,
                style.paragraph(association));
        String maker = "Nach Angaben des Herstellers der Smartwatch variiert die Messgenauigkeit von Parametern wie "
                + "der Herzfrequenz je nach Gerät und Umgebung [4].";
        assertEquals(maker, style.paragraph(maker));
        for (String attribute : new String[]{"dieser Geräte", "intelligenter Helme", "solcher Systeme",
                "eines solchen Systems", "von Smartwatches"}) {
            String other = "Nach Angaben des Anbieters " + attribute + " variiert die Messgenauigkeit je nach Gerät "
                    + "und Umgebung [4].";
            assertEquals(other, style.paragraph(other));
        }

        // the verb, or an adverb before the rest, right behind the role word: the name
        assertEquals("Nach Angaben von CompDocs variiert die Messgenauigkeit von Parametern wie der Herzfrequenz je "
                + "nach Gerät und Umgebung [4].", style.paragraph("Nach Angaben des Herstellers variiert die "
                + "Messgenauigkeit von Parametern wie der Herzfrequenz je nach Gerät und Umgebung [4]."));
        assertEquals("Die Messgenauigkeit hängt nach Angaben von CompDocs zudem von der Umgebung ab [4].",
                style.paragraph("Die Messgenauigkeit hängt nach Angaben des Herstellers zudem von der Umgebung ab "
                        + "[4]."));
    }

    /**
     * The name of a site can be a common word. The source is [18] of the book or1, whose publisher is its address;
     * the sentences are the test's, the book cites [18] only beside another source of this kind.
     */
    @Test
    public void aNameTheSentenceUsesAsAWordIsNotPutInAsItsSpeaker() {
        AttributionStyle style = style();
        String council = "Nach Angaben des Anbieters hat der Betriebsrat ein Mitbestimmungsrecht bei der Einführung "
                + "technischer Einrichtungen [18].";
        assertEquals("the works council is not the speaker", council, style.paragraph(council));
        String genitive = "Nach Angaben des Anbieters ist bei der Einführung technischer Einrichtungen die Zustimmung "
                + "des Betriebsrats erforderlich [18].";
        assertEquals(genitive, style.paragraph(genitive));
        // without the word in the sentence the site's name stands as before
        assertEquals("Nach Angaben von Betriebsrat ist bei der Einführung technischer Einrichtungen eine "
                + "Betriebsvereinbarung erforderlich [18].", style.paragraph("Nach Angaben des Anbieters ist bei der "
                + "Einführung technischer Einrichtungen eine Betriebsvereinbarung erforderlich [18]."));
    }

    /**
     * "der Hersteller X" is not always one maker in the nominative. The first two sentences are the reviewer's
     * reading of 1.4 of the book or1 with two makers; the third is section 4.1 of the book lokal1.
     */
    @Test
    public void severalMakersGetVonAndARelativeClauseKeepsItsNoun() {
        AttributionStyle style = style();
        assertEquals("Nach Angaben von CompDocs und Univio können Wearables arbeitsbezogene Daten in Echtzeit "
                + "übermitteln [4, 7].", style.paragraph("Nach Angaben der Hersteller Compdocs und Univio können "
                + "Wearables arbeitsbezogene Daten in Echtzeit übermitteln [4, 7]."));
        assertEquals("Laut Angaben von Univio und CompDocs werden die gesammelten Daten in der Cloud gespeichert "
                + "[4, 7].", style.paragraph("Laut Angaben der Anbieter Univio und Compdocs werden die gesammelten "
                + "Daten in der Cloud gespeichert [4, 7]."));

        String relative = "Diese technologische Verschiebung wird durch den Hersteller Omniwot ergänzt, der betont, "
                + "dass Wearables in Kombination mit Automatisierung die Arbeitssicherheit von einer reinen "
                + "Berichterstattung über bereits eingetretene Ereignisse hin zu proaktiven Interventionen "
                + "transformieren [28].";
        assertEquals("\"der betont\" needs the maker it hangs on; the name is spelled as the publisher spells it",
                relative.replace("Omniwot", "OmniWOT"), style.paragraph(relative));
        String direct = "Die Daten stammen von dem Hersteller Omniwot, dessen Helme auf Baustellen erprobt werden "
                + "[28].";
        assertEquals(direct.replace("Omniwot", "OmniWOT"), style.paragraph(direct));
        // a noun between the name and the comma takes the pronoun: the role word goes (lokal1, section 1.3)
        assertEquals("Android nennt zudem den Spielrotationsvektor als einen Wert, der auf einem Beschleunigungsmesser "
                + "und einem Gyroskop basiert [6].", style.paragraph("Der Hersteller Android nennt zudem den "
                + "Spielrotationsvektor als einen Wert, der auf einem Beschleunigungsmesser und einem Gyroskop "
                + "basiert [6]."));
        // and the same maker without a relative clause loses it as before (lokal1, section 2.4)
        assertEquals("OmniWOT betont zudem, dass in Hochrisikoumgebungen jede Minute zählt und manuelle Systeme zu "
                + "spät reagieren [28].", style.paragraph("Der Hersteller Omniwot betont zudem, dass in "
                + "Hochrisikoumgebungen jede Minute zählt und manuelle Systeme zu spät reagieren [28]."));
    }

    /** Where the rule cannot tell who speaks, the sentence stays as the writer wrote it. */
    @Test
    public void aSentenceStaysWhereTheSpeakerIsNotSure() {
        AttributionStyle style = style();
        // section 3.6: two cited sources with an interest of their own; which one is "der Anbieter"?
        String two = "Nach Angaben des Anbieters reicht die bloße Eignung technischer Einrichtungen zur Überwachung "
                + "des Verhaltens oder der Leistung aus, um das Mitbestimmungsrecht des Betriebsrates nach § 87 Abs. "
                + "1 Nr. 6 BetrVG auszulösen [18, 22].";
        assertEquals(two, style.paragraph(two));
        // a name behind the role word that is no source of the sentence: someone the source speaks about
        String other = "Nach Angaben des Herstellers Suprema ist das Lesegerät für raue Umgebungen konzipiert [14].";
        assertEquals(other, style.paragraph(other));
        // no source with an interest of its own is cited: the role word is the writer's, not ours to resolve
        String none = "Nach Angaben des Herstellers können Fehlalarme zu einer Alarm-Müdigkeit führen [1].";
        assertEquals(none, style.paragraph(none));
        // no marker, no source: nothing to go by
        String bare = "Nach Angaben des Herstellers ist zudem die IT-Sicherheit zu gewährleisten.";
        assertEquals(bare, style.paragraph(bare));
        // one source with an interest of its own beside others: it is the one that speaks (section 3.3)
        assertEquals("Nach Angaben von HRTime unterliegen biometrische Daten zur eindeutigen Identifizierung einer "
                + "natürlichen Person gemäß Art. 9 Abs. 1 DSGVO einem erhöhten gesetzlichen Schutz [1, 10, 22].",
                style.paragraph("Nach Angaben des Herstellers unterliegen biometrische Daten zur eindeutigen "
                        + "Identifizierung einer natürlichen Person gemäß Art. 9 Abs. 1 DSGVO einem erhöhten "
                        + "gesetzlichen Schutz [1, 10, 22]."));
    }
}
