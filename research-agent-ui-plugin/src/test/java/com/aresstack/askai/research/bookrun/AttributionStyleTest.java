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

    /**
     * A source as the export hands it over: the publisher as the source list prints it, and the tier of its kind. In
     * that book the sources with an interest of their own were makers and sellers (third tier), the others trade
     * press (second).
     */
    private static AttributionStyle.Source source(String url, String ratedPublisher, boolean ownInterest) {
        return source(url, ratedPublisher, ownInterest, ownInterest ? 3 : 2);
    }

    private static AttributionStyle.Source source(String url, String ratedPublisher, boolean ownInterest, int tier) {
        return new AttributionStyle.Source(url, BookRunExport.publisher(ratedPublisher, url), ownInterest, tier);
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
                + "Geräts entlang der drei Sensorachsen [6]. Nach Angaben von Android umfassen diese Messungen sowohl "
                + "die physische Beschleunigung, welche eine Änderung der Geschwindigkeit darstellt, als auch die "
                + "Schwerkraft [6]. Nach Angaben von Android werden die gemessenen Werte in den Feldern „x“, „y“ und "
                + "„z“ von „sensors_event_t.acceleration“ gemeldet [6]. Nach Angaben von Android führt ein Ereignis "
                + "wie das Berühren des Bodens mit dem Fuß zu einer starken Beschleunigungsschwankung, welche durch "
                + "den Zeitstempel des Ereignisses „sensors_event_t.timestamp“ erfasst wird [6]. Laut Angaben von "
                + "Lora-Wan können Beschleunigungssensoren auffällige Bewegungsmuster erkennen [13]. Nach Angaben von "
                + "Lora-Wan hängt die Frage, ob diese Muster tatsächlich auf einen Sturz hindeuten, von Faktoren wie "
                + "dem Trageort, den allgemeinen Arbeitsbewegungen und dem verwendeten Erkennungsverfahren ab [13]. "
                + "Nach Angaben von Lora-Wan sollte eine Meldung nach der Detektion lediglich als „mögliches "
                + "Sturzereignis“ bezeichnet werden, solange der Unfall nicht bestätigt wurde [13].", styled);

        assertFalse(styled, styled.contains("Hersteller"));
        assertFalse(styled, styled.contains("Anbieter"));
        List<String> sentences = AttributionStyle.sentences(styled);
        assertEquals(7, sentences.size());
        for (String sentence : sentences) {
            // every sentence keeps the name of its speaker, and the verb stays in second place
            assertTrue(sentence, sentence.matches("(?s)(?:Nach|Laut) Angaben von (?:Android|Lora-Wan) "
                    + "(?:liefert|umfassen|werden|führt|können|hängt|sollte) .*"));
        }
        assertEquals("every sentence keeps its marker", 7, styled.split("\\[(?:6|13)]", -1).length - 1);

        // a sentence that does not go on with its verb is left as it is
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
        // one name every time (the book of 10.12.2026 wrote "Sicherearbeit" beside "Sichere Arbeit"): the spelling
        // holds also in a sentence that cites another source
        assertEquals("Laut HRTime ist das Mitbestimmungsrecht erzwingbar [18].",
                style.paragraph("Laut Hrtime ist das Mitbestimmungsrecht erzwingbar [18]."));

        assertEquals("hrtime", AttributionStyle.letters("HRTime"));
        assertEquals("builtsmarthub", AttributionStyle.letters("Built-Smart-Hub"));
        assertEquals("HRTime", source("https://www.hrtime.de/blog/x", "HRTime", true).shown());
        assertEquals("the address's name where the publisher is no spelling of it", "Lora-Wan",
                source(LORA_URL, "lora-wan.de", true).shown());
        assertEquals("Android", source(ANDROID_URL, "Google (Android Open Source Project)", true).shown());
    }

    /**
     * Sections 1.5 and 4.1: two sentences in a row with the same opener keep both names. A former rule put "Demnach"
     * in place of the second; the books of 11.12.2026 printed a maker's claim behind it as the author's conclusion,
     * and a figure in it with neither the name nor a bracket, which the sentence check and the report never saw.
     */
    @Test
    public void aRunOfOpenersOfTheSameSpeakerKeepsEveryName() {
        AttributionStyle style = style();
        String run = "Laut Univio werden die gesammelten Daten auf einer Datenplattform gespeichert und verarbeitet, "
                + "was häufig in der Cloud geschieht [7]. Laut Univio ermöglichen diese Plattformen die Datenanalyse, "
                + "die Erstellung von Berichten sowie die Visualisierung von Informationen [7]. Nach Angaben der "
                + "Datenplattform nutzen Anwendungen und Software die verarbeiteten Daten, um fundierte "
                + "Entscheidungen zu treffen und wertvolle Erkenntnisse zu generieren [7].";
        assertEquals(run, style.paragraph(run));
        String figure = "Laut Univio sinkt mit der Plattform die Zahl der Unfälle auf der Baustelle [7]. Laut Univio "
                + "sinkt die Zahl der Stürze um 40 % [7].";
        assertEquals("the figure keeps the name of whose figure it is", figure, style.paragraph(figure));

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
        // the first sentence of a paragraph keeps its speaker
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

    // --------------------------------------------------- whose figure it is (the book of 10.12.2026, or2)

    private static final String BAUMEISTER_URL = "https://www.baumeister.de/sicherheit-auf-der-baustelle-"
            + "arbeitssicherheit/";
    /** Section 2.1: the figure of a magazine. */
    private static final String CANADA = "Die praktische Wirksamkeit solcher Maßnahmen lässt sich an einem Beispiel "
            + "aus Kanada zeigen, wo der Einsatz von Geofencing und smarten Helmen die Unfallquote bei Sturzunfällen "
            + "um 40 % senkte [8].";
    /** Sections 2.2 and 4.1: the figure of a post on a network, told twice. */
    private static final String SINGAPORE = "In Singapur führte die Einführung intelligenter Geräte dazu, dass "
            + "Beinahe-Unfälle innerhalb von drei Monaten um 41 % reduziert wurden [13].";
    private static final String SINGAPORE_AGAIN = "Ein praktisches Beispiel für die Wirksamkeit solcher Technologien "
            + "findet sich in Singapur, wo die Einführung intelligenter Geräte dazu führte, dass Beinahe-Unfälle "
            + "innerhalb von drei Monaten um 41 % reduziert wurden [13].";
    /** Section 1.1: the figure of an authority. */
    private static final String SALES = "Im Bereich der Gesundheitsüberwachung zeigt sich ein deutlicher "
            + "Wachstumstrend bei Funktionen wie der Bestimmung des Blutsauerstoffgehalts, dessen Verkaufszahlen "
            + "sich im Jahr 2021 im Vergleich zum Vorjahr nahezu verdoppelt haben (+99 Prozent) [4].";

    /**
     * The sources of the second book these sentences cite, with the numbers, addresses and publishers of its list.
     * The tiers follow the kinds its report counts: the authorities [3] and [4] first, the magazines [2] and [8] and
     * the post [13] second, the maker [9] third. The list shows no publisher for [8].
     */
    private static AttributionStyle secondBook(boolean german) {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(2, source("https://www.sicherearbeit.at/ausgaben/2025/ausgabe-1-2025/wearables-steigerung-der-"
                + "arbeitssicherheit", "Sichere Arbeit", false, 2));
        sources.put(3, source("https://forum.dguv.de/ausgabe-9-2020/einsatz-von-wearables-im-arbeitsschutz/",
                "Deutsche Gesetzliche Unfallversicherung (DGUV)", false, 1));
        sources.put(4, source("https://www.bsi.bund.de/SharedDocs/Downloads/DE/BSI/DigitaleGesellschaft/"
                + "SiWamed_Abschlussbericht.pdf", "Bundesamt für Sicherheit in der Informationstechnik (BSI)", false,
                1));
        sources.put(8, source(BAUMEISTER_URL, "", false, 2));
        sources.put(9, source("https://www.compdocs.de/blog/wearables-iot-arbeitsschutz", "CompDocs", true, 3));
        sources.put(13, source("https://de.linkedin.com/posts/matt-vanture_iot-isnt-just-a-flashy-upgradeits-quietly-"
                + "activity-7355918769795256320-NzzN?tl=de", "Matt Vanture (via LinkedIn)", false, 2));
        return new AttributionStyle(sources, german);
    }

    /**
     * The book printed its only two figures of effect as plain facts: 40 % from a magazine, 41 % from a post on a
     * network. Each now says whose figure it is, by the publisher the list of sources prints, or by the site where
     * the list prints none; a figure of an authority stays as it is.
     */
    @Test
    public void aPercentageOfOneSourceBelowTheFirstTierSaysWhoseFigureItIs() {
        AttributionStyle style = secondBook(true);

        assertEquals("Die praktische Wirksamkeit solcher Maßnahmen lässt sich an einem Beispiel aus Kanada zeigen, wo "
                + "der Einsatz von Geofencing und smarten Helmen die Unfallquote bei Sturzunfällen um 40 % senkte "
                + "(Angabe von baumeister.de) [8].", style.paragraph(CANADA));
        assertEquals("In Singapur führte die Einführung intelligenter Geräte dazu, dass Beinahe-Unfälle innerhalb von "
                + "drei Monaten um 41 % reduziert wurden (Angabe von Matt Vanture) [13].", style.paragraph(SINGAPORE));
        assertEquals("the same wording every time", SINGAPORE_AGAIN.replace(" [13].", " (Angabe von Matt Vanture) "
                + "[13]."), style.paragraph(SINGAPORE_AGAIN));
        assertEquals("the figure of an authority stands as it is", SALES, style.paragraph(SALES));
        assertEquals("the brackets are counted for the report", 3, style.figureNotes());

        // the other sentences of such a source stay as they are: only a percentage is labelled
        String helmets = "Smarte Helme oder Sicherheitswesten, die mit Bewegungssensoren ausgestattet sind, erkennen "
                + "Anzeichen eines Sturzes und können die Bauleitung oder Rettungsteams unmittelbar alarmieren [8].";
        assertEquals(helmets, style.paragraph(helmets));
        // section 1.2 names its source already; the percentage in it is the test's
        String named = "Laut Baumeister wird die Einführung von 5G die Übertragung von Sicherheitsdaten in Echtzeit "
                + "um 30 % verbessern und somit die Sicherheit auf Baustellen erhöhen [8].";
        assertEquals(named, style.paragraph(named));
        String byPublisher = "CompDocs stellt fest, dass durch 5G-Konnektivität bereits im Jahr 2026 bei 90 % der "
                + "Einsätze eine Echtzeit-Datenübertragung möglich sein wird [9].";
        assertEquals(byPublisher, style.paragraph(byPublisher));
        // made up from the sentence of 2.1: two sources give the figure, or the section does not know one passage
        assertEquals(CANADA.replace("[8]", "[2, 8]"), style.paragraph(CANADA.replace("[8]", "[2, 8]")));
        assertEquals(CANADA.replace("[8]", "[8, ?]"), style.paragraph(CANADA.replace("[8]", "[8, ?]")));
        // "Prozent" without a figure before it is no percentage (the sentence of the first book, section 1.2)
        String unit = "Ein Sensor für die relative Luftfeuchtigkeit gibt den Wert der Umgebung in Prozent zurück [8].";
        assertEquals(unit, style.paragraph(unit));
        assertEquals("none of these got a bracket", 3, style.figureNotes());

        // the bracket stands before the marker that follows the figure; a maker without a name in the sentence
        // gets it as well (both sentences made up from those above)
        assertEquals("In Kanada sank die Unfallquote um 40 % (Angabe von baumeister.de) [8], seit smarte Helme im "
                + "Einsatz sind [8].", style.paragraph("In Kanada sank die Unfallquote um 40 % [8], seit smarte Helme "
                + "im Einsatz sind [8]."));
        assertEquals("Durch 5G sinkt die Verzögerung der Übertragung um 80 Prozent (Angabe von CompDocs) [9].",
                style.paragraph("Durch 5G sinkt die Verzögerung der Übertragung um 80 Prozent [9]."));
        assertEquals(5, style.figureNotes());
    }

    /**
     * What the review of the bracket found (10.12.2026). The sources are real ones of the books ([2] "Sichere
     * Arbeit" and [18] betriebsrat.com of the second, handwerksblatt.de of "lokal1", here as [10]); the sentences are
     * made up, none of the four books holds these forms.
     */
    @Test
    public void aNameThatStandsAsAWordNamesNobodyAndAnInflectedNameNamesItsSource() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(2, source("https://www.sicherearbeit.at/ausgaben/2025/ausgabe-1-2025/wearables-steigerung-der-"
                + "arbeitssicherheit", "Sichere Arbeit", false, 2));
        sources.put(8, source(BAUMEISTER_URL, "", false, 2));
        sources.put(10, source("https://www.handwerksblatt.de/themen-specials/arbeitsschutz/wearables", "", false,
                2));
        sources.put(18, source("https://www.betriebsrat.com/wissen/datenschutz", "betriebsrat.com", false, 2));
        AttributionStyle style = new AttributionStyle(sources, true);

        // the site's name is a word of the language, and the sentence uses it as that word
        assertEquals("In 60 % der Betriebe wird der Betriebsrat erst nach der Einführung informiert (Angabe von "
                + "betriebsrat.com) [18].", style.paragraph("In 60 % der Betriebe wird der Betriebsrat erst nach der "
                + "Einführung informiert [18]."));
        assertEquals("Wearables ermöglichen eine sichere Arbeit und senken die Unfallzahlen um 30 % (Angabe von "
                + "Sichere Arbeit) [2].", style.paragraph("Wearables ermöglichen eine sichere Arbeit und senken die "
                + "Unfallzahlen um 30 % [2]."));
        assertEquals(2, style.figureNotes());
        // the name in the genitive is the name: the sentence says whose figure it is, no second time
        for (String named : new String[]{
                "Nach Angaben des Handwerksblatts sank die Unfallquote um 25 % [10].",
                "Laut betriebsrat.com wird der Betriebsrat in 60 % der Betriebe erst nachträglich informiert [18].",
                "Die Zeitschrift Sichere Arbeit berichtet, dass die Unfallzahlen um 30 % sanken [2]."}) {
            assertEquals(named, style.paragraph(named));
        }
        // "100%ig" is an adjective, no percentage
        String adjective = "Smarte Helme bieten jedoch keinen 100%igen Schutz vor Unfällen [8].";
        assertEquals(adjective, style.paragraph(adjective));
        assertEquals("none of these got a bracket", 2, style.figureNotes());
        assertEquals("Smarte Helme senken die Unfallquote um 40% (Angabe von baumeister.de) [8].",
                style.paragraph("Smarte Helme senken die Unfallquote um 40% [8]."));
    }

    @Test
    public void theBracketOfAnEnglishBookAndOfASourceWithoutAName() {
        AttributionStyle english = secondBook(false);
        assertEquals("In Singapore, near misses fell by 41 percent within three months (as stated by Matt Vanture) "
                + "[13].", english.paragraph("In Singapore, near misses fell by 41 percent within three months [13]."));
        assertEquals("Smart helmets cut the rate of falls by 40% (as stated by baumeister.de) [8].",
                english.paragraph("Smart helmets cut the rate of falls by 40% [8]."));
        // no German rule of style in an English book: the role word stays
        String role = "Nach Angaben des Herstellers CompDocs sind Consumer-Smartwatches nicht zugelassen [9].";
        assertEquals(role, english.paragraph(role));
        assertEquals(2, english.figureNotes());

        assertEquals("(Angabe von Sichere Arbeit)", AttributionStyle.figureNote(" Sichere Arbeit ", true));
        assertEquals("(as stated by Sichere Arbeit)", AttributionStyle.figureNote("Sichere Arbeit", false));
        assertEquals("(Angabe einer einzelnen Quelle)", AttributionStyle.figureNote("", true));
        assertEquals("(as stated by a single source)", AttributionStyle.figureNote(null, false));
        // the name the bracket gives: the publisher without its bracket, else the host
        assertEquals("Matt Vanture", source("https://de.linkedin.com/posts/x", "Matt Vanture (via LinkedIn)", false,
                2).label());
        assertEquals("baumeister.de", source(BAUMEISTER_URL, "", false, 2).label());
        assertEquals("a publisher that is only the address is none", "betriebsrat.com",
                source("https://www.betriebsrat.com/wissen/datenschutz", "betriebsrat.com", false, 2).label());
        assertEquals("", source("", "", false, 2).label());
        Map<Integer, AttributionStyle.Source> nameless = new LinkedHashMap<Integer, AttributionStyle.Source>();
        nameless.put(1, source("", "", false, 2));
        assertEquals("Die Unfallquote sank um 40 % (Angabe einer einzelnen Quelle) [1].",
                new AttributionStyle(nameless).paragraph("Die Unfallquote sank um 40 % [1]."));
    }

    /**
     * What the second bkw1 run of 11.12.2026 left (sentences of its book, sources of its list; the passage text is
     * made up): "laut einer Quelle … [14]" hid the cited source, "Laut einem Balkonkraftwerk-Fachhandel … [16]" made
     * the site's name a kind of shop, and "Das Rechner-Portal zeigt …, dass … 66 % … [3]" got "(Angabe von
     * rechner-portal.de)" although its subject names the source.
     */
    @Test
    public void theSecondBkw1RunOfTheEleventh() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(3, source("https://rechner-portal.de/energie/photovoltaik-speicher/balkonkraftwerk", "", false, 3));
        sources.put(14, source("https://energieersparnis.com/2026/05/31/balkonkraftwerk-steckersolar-anmeldung-kosten-"
                + "2026/", "Markus Hahn (energieersparnis.com)", false, 3));
        sources.put(16, source("https://www.balkonkraftwerk-fachhandel.de/blog/balkonkraftwerk-beim-"
                + "marktstammdatenregister-mastr-anmelden-schritt-fuer-schritt-erklaert", "Balkonkraftwerk-Fachhandel",
                true, 3));
        sources.get(14).cites("Der Wechselrichter liefert haushaltsüblichen Wechselstrom mit 230 V und 50 Hz.");
        AttributionStyle style = new AttributionStyle(sources, true);

        assertEquals("Dieser konvertierte Strom wird über eine normale Steckdose in das Hausnetz eingespeist, wobei er "
                        + "laut Energieersparnis einen haushaltsüblichen Wechselstrom mit 230 V und 50 Hz darstellt [14].",
                style.paragraph("Dieser konvertierte Strom wird über eine normale Steckdose in das Hausnetz "
                        + "eingespeist, wobei er laut einer Quelle einen haushaltsüblichen Wechselstrom mit 230 V und "
                        + "50 Hz darstellt [14]."));
        assertEquals("Laut Balkonkraftwerk-Fachhandel muss beim Netzbetreiber nichts angemeldet werden, wenn das "
                        + "Gerät seit dem 16. Mai 2024 in Betrieb ist [16].",
                style.paragraph("Laut einem Balkonkraftwerk-Fachhandel muss beim Netzbetreiber nichts angemeldet "
                        + "werden, wenn das Gerät seit dem 16. Mai 2024 in Betrieb ist [16]."));
        assertEquals(2, style.speakersNamed());
        assertEquals(0, style.speakersLeft());
        String subject = "Das Rechner-Portal zeigt am Beispiel eines typischen Ertrags von 597 kWh pro Jahr, dass ein "
                + "selbst genutzter Strom von 394 kWh pro Jahr einer Eigenverbrauchsquote von 66 % entspricht [3].";
        assertEquals(subject, style.paragraph(subject));
        assertEquals(0, style.figureNotes());
        // the name as a kind of thing in another sentence stays: only a speaker loses the article
        String thing = "Ein Balkonkraftwerk-Fachhandel verkauft meist auch Halterungen [16].";
        assertEquals(thing, style.paragraph(thing));
        // a figure of the same source without its name as the subject still gets the bracket
        assertEquals("Die Eigenverbrauchsquote liegt bei 66 % (Angabe von rechner-portal.de) [3].",
                style.paragraph("Die Eigenverbrauchsquote liegt bei 66 % [3]."));
    }

    /**
     * A20 of the closing run (12.12.2026): a paragraph of book B said „laut Blueparc“ five times for one source. A
     * source is named once per paragraph: the next sentences that cite only it lose a speaker that names it again
     * where the sentence stays whole without it (", so X" at the end, "laut X" after the first words); one that opens
     * the sentence stays and is counted. After another source has spoken the first is named again.
     */
    @Test
    public void aSourceIsNamedOncePerParagraph() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(2, source("https://www.blueparc.de/balkonkraftwerk-ratgeber/", "Blueparc", true));
        sources.put(5, source("https://www.verbraucherzentrale.de/wissen/energie/", "Verbraucherzentrale", false));
        AttributionStyle style = new AttributionStyle(sources);
        String paragraph = "Ein Balkonkraftwerk lässt sich einfach anschließen, so Blueparc [2]. Der Wechselrichter "
                + "ist laut Blueparc kompakt [2]. Die Module halten 25 Jahre, so Blueparc [2]. Laut Blueparc ist die "
                + "Montage in einer Stunde erledigt [2]. Die Anmeldung ist laut Verbraucherzentrale Pflicht [5]. Der "
                + "Speicher ist teuer, so Blueparc [2].";

        assertEquals("Ein Balkonkraftwerk lässt sich einfach anschließen, so Blueparc [2]. Der Wechselrichter ist "
                + "kompakt [2]. Die Module halten 25 Jahre [2]. Laut Blueparc ist die Montage in einer Stunde erledigt "
                + "[2]. Die Anmeldung ist laut Verbraucherzentrale Pflicht [5]. Der Speicher ist teuer, so Blueparc "
                + "[2].", style.paragraph(paragraph));
        assertEquals(2, style.speakersOnce());
        assertEquals("an opening speaker stays: without it the verb would come first", 1, style.speakersRepeated());
        assertEquals(2, style.changes().size());
        assertTrue(style.changes().get(0).kinds.contains(AttributionStyle.SPEAKER_ONCE));

        // the next paragraph names its sources anew; a sentence of two sources keeps its speakers
        AttributionStyle next = new AttributionStyle(sources);
        String two = "Der Wechselrichter ist laut Blueparc kompakt [2]. Die Anlage ist laut Blueparc und "
                + "Verbraucherzentrale sicher [2, 5].";
        assertEquals(two, next.paragraph(two));
        assertEquals("Der Speicher ist teuer, so Blueparc [2].", next.paragraph("Der Speicher ist teuer, so "
                + "Blueparc [2]."));
        assertEquals(0, next.speakersOnce());
    }

    /**
     * The wrong and misspelt speakers of the second book of round 5 (fehlerliste A20): "so Netze-Bw" of a publisher
     * "Netze BW GmbH", "so die Kanzlei-Herftner" of kanzlei-herfurtner.de behind ", so", "Das Balkonwerk-Kompendium
     * führt … auf" of balkonkraftwerk-kompendium.de, and "laut Solarkasten [7, 61]" for two other sources.
     */
    @Test
    public void theWrongAndMisspeltSpeakersOfRoundFiveArePutRight() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(7, source("https://www.rechner-portal.de/balkonkraftwerk-ausrichtung/", "", false));
        sources.put(32, source("https://solarkasten.de/ratgeber/balkonkraftwerk-zaehler-rueckwaerts/", "", false));
        sources.put(42, source("https://www.netze-bw.de/stromeinspeisung/balkonkraftwerk-anmelden", "Netze BW GmbH",
                false));
        sources.put(50, source("https://kanzlei-herfurtner.de/balkonkraftwerk-mietrecht/", "Kanzlei Herfurtner",
                false));
        sources.put(60, source("https://www.balkonkraftwerk-kompendium.de/wirtschaftlichkeit/speicher",
                "Manuel Hilgert", false));
        sources.put(61, source("https://www.cosci.de/balkonkraftwerk/", "", false));
        sources.get(7).cites("Eine gute Ausrichtung nach Süden bringt den höchsten Ertrag.");
        sources.get(61).cites("Die Ausrichtung entscheidet über einen attraktiven Ertrag.");

        assertEquals("Wer eine Vergütung wünscht, meldet die Anlage wie eine größere an, so Netze BW [42].",
                new AttributionStyle(sources).paragraph("Wer eine Vergütung wünscht, meldet die Anlage wie eine "
                        + "größere an, so Netze-Bw [42]."));
        assertEquals("Ein Mieter haftet für Schäden an der Mietsache, so die Kanzlei Herfurtner [50].",
                new AttributionStyle(sources).paragraph("Ein Mieter haftet für Schäden an der Mietsache, so die "
                        + "Kanzlei-Herftner [50]."));
        assertEquals("Das Balkonkraftwerk-Kompendium führt ein Komplettset für 420 Euro auf [60].",
                new AttributionStyle(sources).paragraph("Das Balkonwerk-Kompendium führt ein Komplettset für 420 Euro "
                        + "auf [60]."));
        AttributionStyle two = new AttributionStyle(sources);
        assertEquals("Eine gute Ausrichtung trägt laut Rechner-Portal und laut Cosci zu einem attraktiven Ertrag bei [7, "
                + "61].", two.paragraph("Eine gute Ausrichtung trägt laut Solarkasten zu einem attraktiven Ertrag "
                + "bei [7, 61]."));
        assertEquals(0, two.speakersLeft());

        // a passage that names the other source quotes it; a role and an example after ", so" stay
        sources.get(61).cites("Solarkasten rechnet mit 15 Prozent mehr Ertrag.");
        AttributionStyle quoted = new AttributionStyle(sources);
        String same = "Eine gute Ausrichtung trägt laut Solarkasten zu einem attraktiven Ertrag bei [7, 61].";
        assertEquals(same, quoted.paragraph(same));
        assertEquals(1, quoted.speakersLeft());
        // a compound of the language beside a source of almost that name stays as written
        Map<Integer, AttributionStyle.Source> compound = new LinkedHashMap<Integer, AttributionStyle.Source>();
        compound.put(4, source("https://www.solarmodule-vergleich.de/preise/", "", false));
        String generic = "Ein Solarmodul-Vergleich zeigt große Preisunterschiede [4].";
        assertEquals(generic, new AttributionStyle(compound).paragraph(generic));
        for (String stays : new String[]{
                "Mehrere Ratgeber nennen Ertragsrechner, so Solarkasten [7, 61].",
                "Eine gute Ausrichtung trägt laut Experten zu einem attraktiven Ertrag bei [7, 61]."}) {
            assertEquals(stays, new AttributionStyle(sources).paragraph(stays));
        }
    }

    @Test
    public void aRepeatedSpeakerGoesOnlyWhereTheSentenceStaysWhole() {
        AttributionStyle.Source blueparc = source("https://www.blueparc.de/balkonkraftwerk-ratgeber/", "Blueparc",
                true);
        assertEquals("Der Wechselrichter ist kompakt [2].", AttributionStyle.withoutRepeatedSpeaker(
                "Der Wechselrichter ist laut Blueparc kompakt [2].", blueparc));
        assertEquals("Der Wechselrichter ist kompakt [2].", AttributionStyle.withoutRepeatedSpeaker(
                "Der Wechselrichter ist, laut Blueparc, kompakt [2].", blueparc));
        assertEquals("Der Wechselrichter ist kompakt [2].", AttributionStyle.withoutRepeatedSpeaker(
                "Der Wechselrichter ist kompakt laut Blueparc [2].", blueparc));
        assertEquals("Der Wechselrichter ist kompakt [2].", AttributionStyle.withoutRepeatedSpeaker(
                "Der Wechselrichter ist kompakt, so Blueparc [2].", blueparc));
        assertEquals("Der Wechselrichter ist kompakt [2].", AttributionStyle.withoutRepeatedSpeaker(
                "Der Wechselrichter ist nach Angaben von Blueparc kompakt [2].", blueparc));
        // a speaker behind a comma at the end leaves no comma before the marker
        assertEquals("Der Wechselrichter ist kompakt [2].", AttributionStyle.withoutRepeatedSpeaker(
                "Der Wechselrichter ist kompakt, laut Blueparc [2].", blueparc));
        // "Doch" in the first place is no conjunction before it
        assertEquals("Doch ist eine Anmeldung beim Netzbetreiber nicht nötig [2].", AttributionStyle
                .withoutRepeatedSpeaker("Doch ist laut Blueparc eine Anmeldung beim Netzbetreiber nicht nötig [2].",
                        blueparc));
        for (String stays : new String[]{"Laut Blueparc ist der Wechselrichter kompakt [2].",
                "Zudem liegt laut Blueparc der Ertrag bei 600 kWh im Jahr [2].",
                "Im Sommer liefert nach Angaben von Blueparc der Wechselrichter 800 Watt [2].",
                "Auch laut Blueparc ist der Wechselrichter kompakt [2].",
                "Aber auch laut Blueparc ist der Wechselrichter kompakt [2].",
                "Und laut Blueparc ist der Wechselrichter kompakt [2].",
                "Der Wechselrichter ist laut dem Hersteller kompakt [2].",
                "Der Wechselrichter ist laut Verbraucherzentrale kompakt [2]."}) {
            assertEquals(stays, AttributionStyle.withoutRepeatedSpeaker(stays, blueparc));
        }
    }

    /** The sources of the local book of 12.12.2026 that the B6 sentences below cite, by that book's numbers. */
    private static AttributionStyle localTwo() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(3, source("https://www.homeandsmart.de/balkonkraftwerk-amortisation", "Homeandsmart", true));
        sources.put(6, source("https://www.n-tv.de/energieeffizienz/balkonkraftwerk", "n-tv", false));
        sources.put(12, source("https://www.solaranbieter-vergleich.de/balkonkraftwerk-anschluss/",
                "Solaranbieter-Vergleich", true));
        sources.put(21, source("https://www.fotovoltaikshop.de/balkonkraftwerk-amortisation", "Fotovoltaikshop", true));
        sources.put(24, source("https://www.ecoflow.com/de/blog/balkonkraftwerk-kosten", "EcoFlow", true));
        sources.put(30, source("https://www.solartechnik-helfer.de/fehlermeldungen-ihrer-mini-solaranlage-verstehen/",
                "", true));
        sources.put(31, new AttributionStyle.Source("https://balkonkraftwerk.blog/solar-komponenten/balkonkraftwerk-"
                + "wechselrichter-typische-fehlercodes-und-loesungen/", "", true, 3, "balkonkraftwerk.blog"));
        sources.put(32, source("https://www.computerbild.de/artikel/balkonkraftwerk-steckdose", "COMPUTER BILD",
                false));
        sources.put(57, source("https://www.mini-solar.de/balkonkraftwerk-montage", "Mini-Solar", true));
        sources.put(70, source("https://www.wechselrichterbalkonkraftwerk.de/fehler", "WechselrichterBalkonkraftwerk",
                true));
        return new AttributionStyle(sources);
    }

    /**
     * B6 of 12.12.2026, items 1 and 2: the local book ended three sentences in a row ", so n-tv.de [6]" and four
     * ", so balkonkraftwerk.blog [31]"; the A20 rule read only a name in capitals. The frame at the end goes, in any
     * spelling, where the source speaks from the sentence before; and where the sentence names it as its speaker
     * already ("empfiehlt balkonkraftwerk.blog …, so balkonkraftwerk.blog [31]."). The first naming stays.
     */
    @Test
    public void theFrameAtTheEndGoesInAnySpellingWhereTheSourceAlreadySpeaks() {
        AttributionStyle style = localTwo();
        String ntv = "Der Anschluss muss sicher sein, so Solaranbieter-Vergleich [12]. Die Einspeisung darf die "
                + "Hausinstallation nicht überlasten [12]. Die Schutzmechanismen werden durch die Norm DIN VDE V "
                + "0126-95 geregelt, so n-tv.de [6]. Ein Anschluss über eine normale Schuko-Steckdose ist in der Regel "
                + "zulässig, so n-tv.de [6]. Eine spezielle Wieland-Steckdose bleibt optional, so n-tv.de [6]. Der VDE "
                + "definiert, welche Steckertypen sicher sind, so COMPUTER BILD [32].";
        assertEquals("Der Anschluss muss sicher sein, so Solaranbieter-Vergleich [12]. Die Einspeisung darf die "
                + "Hausinstallation nicht überlasten [12]. Die Schutzmechanismen werden durch die Norm DIN VDE V "
                + "0126-95 geregelt, so n-tv.de [6]. Ein Anschluss über eine normale Schuko-Steckdose ist in der Regel "
                + "zulässig [6]. Eine spezielle Wieland-Steckdose bleibt optional [6]. Der VDE definiert, welche "
                + "Steckertypen sicher sind, so COMPUTER BILD [32].", style.paragraph(ntv));
        assertEquals(2, style.speakersOnce());

        String blog = "Um die Überhitzung zu verhindern, ist ein Temperaturmanagement entscheidend, so "
                + "balkonkraftwerk.blog [31]. Fehlende Luftspalte können zu einer Übertemperatur führen, so "
                + "balkonkraftwerk.blog [31]. Der Wechselrichter drosselt in solchen Fällen die Leistung, so "
                + "balkonkraftwerk.blog [31]. Zur Abhilfe empfiehlt balkonkraftwerk.blog eine Schattierung des Geräts, "
                + "so balkonkraftwerk.blog [31]. Eine Hinterlüftung der Modulrückseite wird ebenfalls genannt, so "
                + "Mini-Solar [57].";
        assertEquals("Um die Überhitzung zu verhindern, ist ein Temperaturmanagement entscheidend, so "
                + "balkonkraftwerk.blog [31]. Fehlende Luftspalte können zu einer Übertemperatur führen [31]. Der "
                + "Wechselrichter drosselt in solchen Fällen die Leistung [31]. Zur Abhilfe empfiehlt "
                + "balkonkraftwerk.blog eine Schattierung des Geräts [31]. Eine Hinterlüftung der Modulrückseite wird "
                + "ebenfalls genannt, so Mini-Solar [57].", style.paragraph(blog));
        assertEquals(5, style.speakersOnce());
        assertTrue(style.changes().get(0).kinds.contains(AttributionStyle.SPEAKER_ONCE));

        // item 2: the sentence names its speaker already, also as the first naming of the paragraph
        AttributionStyle own = localTwo();
        assertEquals("Laut WechselrichterBalkonkraftwerk können Montagefehler vorliegen [70]. Um die Leistung "
                + "einzelner Module zu prüfen, empfiehlt Solartechnik-Helfer den Einsatz eines PV-Messgeräts, wobei "
                + "die Solarstecker getrennt werden müssen [30].", own.paragraph("Laut WechselrichterBalkonkraftwerk "
                + "können Montagefehler vorliegen [70]. Um die Leistung einzelner Module zu prüfen, empfiehlt "
                + "Solartechnik-Helfer den Einsatz eines PV-Messgeräts, wobei die Solarstecker getrennt werden "
                + "müssen, so Solartechnik-Helfer [30]."));
        assertEquals("Laut balkonkraftwerk.blog sollten Probleme in Kategorien unterteilt werden [31].",
                own.paragraph("Laut balkonkraftwerk.blog sollten Probleme in Kategorien unterteilt werden, so "
                        + "balkonkraftwerk.blog [31]."));
        assertEquals(2, own.speakersOnce());

        // what stays: the first naming, a frame after another source spoke, two cited sources, words that name none
        AttributionStyle stays = localTwo();
        String kept = "Die Norm regelt die Schutzmechanismen, so n-tv.de [6]. Der VDE definiert die Stecker, so "
                + "COMPUTER BILD [32]. Eine Schuko-Steckdose ist zulässig, so n-tv.de [6]. Beide nennen die Norm, so "
                + "n-tv.de [6, 32]. Die Anlage soll so viel liefern wie möglich [6]. Der Anschluss ist sicher, so "
                + "viel ist klar [6].";
        assertEquals(kept, stays.paragraph(kept));
        assertEquals(0, stays.speakersOnce());
        // a name in the sentence that is no speaker keeps the frame: "über n-tv.de bestellt" names no speaker
        String object = "Die Geräte werden oft über n-tv.de verglichen, so n-tv.de [6].";
        assertEquals(object, localTwo().paragraph(object));
    }

    /**
     * B6 of 12.12.2026, item 3: with the sentences without a citation left out (A18), the writer glued empty
     * lead-ins before cited sentences with a colon ("Zusätzliche Daten bestätigen diese Trends: Laut Fotovoltaikshop
     * …"). A lead-in of a few words that announces more of the same, without a figure, a rule, a negation or a
     * speaker, goes where a sentence with its own speaker follows; a claim, a list or a lowercase start stays.
     */
    @Test
    public void anEmptyLeadInBeforeAColonGoes() {
        AttributionStyle style = localTwo();
        assertEquals("Laut Homeandsmart benötigt ein 1.000-W-System ohne Speicher etwa 3 Jahre [3].",
                style.paragraph("Unterschiedliche Szenarien führen zu weiteren Spezifikationen: Laut Homeandsmart "
                        + "benötigt ein 1.000-W-System ohne Speicher etwa 3 Jahre [3]."));
        assertEquals("Laut Fotovoltaikshop amortisiert sich ein 800-W-Set typischerweise in 3 bis 5 Jahren [21]. Laut "
                + "Homeandsmart sind es 3 Jahre [3].", style.paragraph("Zusätzliche Daten bestätigen diese Trends: "
                + "Laut Fotovoltaikshop amortisiert sich ein 800-W-Set typischerweise in 3 bis 5 Jahren [21]. Laut "
                + "Homeandsmart sind es 3 Jahre [3]."));
        assertEquals("EcoFlow beziffert die Anschaffungskosten meist zwischen 400 und 2.000 Euro [24].",
                style.paragraph("Andere Anbieter liegen höher: EcoFlow beziffert die Anschaffungskosten meist "
                        + "zwischen 400 und 2.000 Euro [24]."));
        assertEquals(3, style.leadInsCut());
        assertTrue(style.changes().get(0).kinds.contains(AttributionStyle.LEAD_IN));

        AttributionStyle stays = localTwo();
        for (String kept : new String[]{
                // a claim of its own: no word that announces more
                "Die Kosten können jedoch auch deutlich höher ausfallen: EcoFlow beziffert die Anschaffungskosten "
                        + "meist zwischen 400 und 2.000 Euro [24].",
                // a rule, a negation, a number in words
                "Für weitere Anlagen gilt eine Pflicht: Laut n-tv.de ist die Anmeldung nötig [6].",
                "Weitere Anbieter sehen keinen Vorteil: Laut EcoFlow lohnt sich der Speicher selten [24].",
                "Technisch lassen sich verschiedene Varianten in zwei Gruppen teilen: Laut n-tv.de gibt es Stecker "
                        + "und feste Anschlüsse [6].",
                // a list behind the colon, a lowercase start, a speaker in the lead-in
                "Zu den typischen Komponenten gehören verschiedene Teile: Solarmodule, ein Wechselrichter und Kabel "
                        + "[6].",
                "Technisch lassen sich verschiedene Grundvarianten unterscheiden: nachrüstbare Stecker und feste "
                        + "Anschlüsse [6].",
                "Weitere Daten nennt n-tv.de: Laut n-tv.de spart ein Haushalt 150 Euro im Jahr [6]."}) {
            assertEquals(kept, stays.paragraph(kept));
        }
        assertEquals(0, stays.leadInsCut());
    }

    /** The sources of section 4.1 and 4.2 of the local book of 12.12.2026 (A34), by that book's numbers. */
    private static AttributionStyle mounting() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(10, source("https://www.balkonkraftwerk-kompass.de/montage", "Balkonkraftwerk-Kompass", true));
        sources.put(49, source("https://www.morgenpost.de/wirtschaft/balkonkraftwerk-absturz", "Morgenpost", false));
        sources.put(63, source("https://www.solartechnik-helfer.de/flachdach-montage-ohne-klassischen-balkon/",
                "Solartechnik-Helfer", true));
        sources.put(65, source("https://www.stromdiagnose.de/ratgeber/balkonkraftwerk-montage-sicherheit-fehler",
                "Stromdiagnose", true));
        AttributionStyle.Source ntv = source("https://www.n-tv.de/shopping-und-service/Balkonkraftwerk-anschliessen-"
                + "Diese-Fehler-sind-fatal-article25319148.html", "n-tv", false);
        ntv.cites("Damit das Balkonkraftwerk sicher läuft, müssen die Komponenten gemäß der Betriebsanleitung "
                + "verbunden werden. Dazu gehören die Verbindungskabel zwischen Modulen und Wechselrichter.");
        sources.put(67, ntv);
        return new AttributionStyle(sources);
    }

    /**
     * A34 of the closing run (12.12.2026), the cut of a repeated speaker: "laut Stromdiagnose Ballast" was read as
     * one name, and taking it out took "Ballast" with it ("Bei flacher Aufständerung sichert oder eine Verschraubung
     * …"). Only a whole frame whose name is exactly the source's name goes; a speaker of more words stays untouched and
     * is counted.
     */
    @Test
    public void aSpeakerIsTakenOutOnlyWhereItsNameIsExactlyTheSources() {
        AttributionStyle style = mounting();
        String paragraph = "Die Module müssen laut Stromdiagnose am tragenden Geländerprofil verschraubt werden [65]. "
                + "Bei flacher Aufständerung sichert laut Stromdiagnose Ballast oder eine Verschraubung gegen das "
                + "Wegfliegen der Module [65]. Eine Halterung muss zur Windzone passen, so Stromdiagnose [65].";
        assertEquals("Die Module müssen laut Stromdiagnose am tragenden Geländerprofil verschraubt werden [65]. "
                + "Bei flacher Aufständerung sichert laut Stromdiagnose Ballast oder eine Verschraubung gegen das "
                + "Wegfliegen der Module [65]. Eine Halterung muss zur Windzone passen [65].",
                style.paragraph(paragraph));
        assertEquals(1, style.speakersOnce());
        assertEquals("the speaker of two words stays and is counted", 1, style.speakersRepeated());
        AttributionStyle.Source stromdiagnose = source("https://www.stromdiagnose.de/ratgeber/balkonkraftwerk-montage-"
                + "sicherheit-fehler", "Stromdiagnose", true);
        String two = "Bei flacher Aufständerung sichert laut Stromdiagnose Ballast oder eine Verschraubung [65].";
        assertEquals(two, AttributionStyle.withoutRepeatedSpeaker(two, stromdiagnose));
        assertEquals("Der Ballast hält bei Sturm [65].", AttributionStyle.withoutRepeatedSpeaker("Der Ballast hält "
                + "laut Stromdiagnose bei Sturm [65].", stromdiagnose));
        // the same letters are the same name: "Netze BW" of the publisher "Netze BW GmbH" (netze-bw.de)
        AttributionStyle.Source netze = source("https://www.netze-bw.de/stromeinspeisung/balkonkraftwerk-anmelden",
                "Netze BW GmbH", false);
        assertEquals("Die Anlage ist beim Netzbetreiber anzumelden [42].", AttributionStyle.withoutRepeatedSpeaker(
                "Die Anlage ist laut Netze BW beim Netzbetreiber anzumelden [42].", netze));
        assertEquals("Die Anlage ist anzumelden [42].", AttributionStyle.withoutRepeatedSpeaker("Die Anlage ist "
                + "anzumelden, so Netze BW [42].", netze));
        // "nach Angaben von X" goes as a whole frame; a legal form behind the name in lower case stays with it
        assertEquals("Die Struktur muss stabil sein [65].", AttributionStyle.withoutRepeatedSpeaker("Die Struktur "
                + "muss nach Angaben von Stromdiagnose stabil sein [65].", stromdiagnose));
        AttributionStyle.Source vde = source("https://www.vde.com/de/fnn/themen/balkonkraftwerk", "VDE", false);
        String legal = "Die Norm sieht laut VDE e.V. eine Energiesteckvorrichtung vor [40].";
        assertEquals(legal, AttributionStyle.withoutRepeatedSpeaker(legal, vde));
    }

    /**
     * The review of B8: "Netze-Bw" as the writer spells it is "Netze BW" in the book (the publisher "Netze BW GmbH"),
     * and the paragraph names the source once in either spelling; ", so X weiter" goes as a whole frame.
     */
    @Test
    public void aRepeatedSpeakerGoesInThePublishersSpellingAndWithItsWeiter() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(41, source("https://www.netze-bw.de/stromeinspeisung/balkonkraftwerk-anmelden", "Netze BW GmbH",
                false));
        AttributionStyle style = new AttributionStyle(sources);
        String out = style.paragraph("Laut Netze-Bw muss die Anlage angemeldet werden [41]. Die Anlage ist laut "
                + "Netze-Bw beim Netzbetreiber anzumelden [41].");
        assertTrue(out, out.endsWith(" Die Anlage ist beim Netzbetreiber anzumelden [41]."));
        assertEquals(1, style.speakersOnce());
        AttributionStyle weiter = mounting();
        assertEquals("Laut Stromdiagnose ist eine Halterung zu wählen, die zur Windzone passt [65]. In exponierten "
                + "Lagen sind verstärkte Halter notwendig [65].", weiter.paragraph("Laut Stromdiagnose ist eine "
                + "Halterung zu wählen, die zur Windzone passt [65]. In exponierten Lagen sind verstärkte Halter "
                + "notwendig, so Stromdiagnose weiter [65]."));
        // the group before the frame and behind it: printed once
        assertEquals("Laut Stromdiagnose ist eine Halterung zu wählen [65]. In exponierten Lagen sind verstärkte "
                + "Halter notwendig [65].", mounting().paragraph("Laut Stromdiagnose ist eine Halterung zu wählen "
                + "[65]. In exponierten Lagen sind verstärkte Halter notwendig [65], so Stromdiagnose weiter [65]."));
        // a focus word belongs to the frame: the speaker stays and is counted
        AttributionStyle focus = new AttributionStyle(sources);
        for (String kept : new String[]{"Die Anlage ist laut Netze BW anzumelden [41]. Die Anmeldung ist nicht nur "
                + "laut Netze BW kostenlos [41].", "Die Anlage ist laut Netze BW anzumelden [41]. Die Frist beträgt "
                + "laut Netze BW selbst vier Wochen [41]."}) {
            assertEquals(kept, focus.paragraph(kept));
        }
        assertEquals(2, focus.speakersRepeated());
        // the spelling names the source as a speaker, not as a word anywhere: "laut [41]" still gets its name
        assertEquals("Laut Netze BW [41] muss die Anlage bei Netze BW angemeldet werden.",
                new AttributionStyle(sources).paragraph("Laut [41] muss die Anlage bei Netze BW angemeldet werden."));
    }

    /**
     * A34: the local writer opened sentences with "So X" for "Laut X" ("So Stromdiagnose ist eine Halterung zu
     * wählen …", "So Solartechnik-Helfer muss der Platz …"). "So" before a cited source's exact name and a word in
     * lowercase is "Laut"; "So" before anything else stays.
     */
    @Test
    public void soBeforeASourceAtTheStartIsLaut() {
        AttributionStyle style = mounting();
        assertEquals("Laut Stromdiagnose ist eine Halterung zu wählen, die zur Windzone und Gebäudehöhe passt [65].",
                style.paragraph("So Stromdiagnose ist eine Halterung zu wählen, die zur Windzone und Gebäudehöhe "
                        + "passt [65]."));
        assertEquals("Die Prüfung der Abdichtung ist nötig [63]. Laut Solartechnik-Helfer muss der Platz unter "
                + "Berücksichtigung der Südrichtung festgelegt werden [63].", style.paragraph("Die Prüfung der "
                + "Abdichtung ist nötig [63]. So Solartechnik-Helfer muss der Platz unter Berücksichtigung der "
                + "Südrichtung festgelegt werden [63]."));
        assertTrue(style.changes().get(0).kinds.contains(AttributionStyle.SO_OPENER));
        assertEquals(2, style.soOpenersTurned());
        AttributionStyle stays = mounting();
        for (String kept : new String[]{"So lässt sich die Halterung sicher montieren [65].",
                "So Stromdiagnose, die Module sind sicher [65].",
                "So Morgenpost-Leser berichten, fallen Module herab [49].",
                "So Stromdiagnose-Experten raten zu einer Prüfung [65]."}) {
            assertEquals(kept, stays.paragraph(kept));
        }
        assertEquals("no source spoke as \"So X\" there", 0, stays.soOpenersLeft());
        // X as the subject of a verb of saying or doing, a comma clause, no verb behind it: "Laut X" would not read
        AttributionStyle left = mounting();
        for (String kept : new String[]{"So Stromdiagnose empfiehlt, sollten die Befestigungen jährlich geprüft "
                + "werden [65].", "So Stromdiagnose rät eine Prüfung nach jedem Sturm [65].",
                "So Stromdiagnose und Solartechnik-Helfer raten zu einer Prüfung [63, 65].",
                "So Stromdiagnose bietet eine verstärkte Halterung an [65].",
                "So Stromdiagnose gibt an, dass die Halterung zur Windzone passen muss [65].",
                "So Stromdiagnose ist der Ansicht, dass eine Verschraubung sicherer ist [65].",
                "So Stromdiagnose ist überzeugt, dass Ballast nicht reicht [65].",
                "So Stromdiagnose wird von einem Elektromeister betrieben [65].",
                "So Stromdiagnose kann bei der Auswahl der Halterung helfen [65].",
                "So Stromdiagnose ist ein Ratgeber für die Montage [65]."}) {
            assertEquals(kept, left.paragraph(kept));
        }
        assertEquals(10, left.soOpenersLeft());
        assertEquals(0, left.soOpenersTurned());
        // with a subject of its own behind the verb, "Laut X" reads
        AttributionStyle turned = mounting();
        assertEquals("Laut Stromdiagnose gibt es zwei Arten der Befestigung [65].",
                turned.paragraph("So Stromdiagnose gibt es zwei Arten der Befestigung [65]."));
        assertEquals("Laut Stromdiagnose ist die Prüfung nach einem Sturm nötig [65].",
                turned.paragraph("So Stromdiagnose ist die Prüfung nach einem Sturm nötig [65]."));
        // a "So X" opener left as written is counted once, not again as a repeated speaker
        AttributionStyle once = mounting();
        String carried = "Laut Stromdiagnose ist eine Prüfung nötig [65]. So Stromdiagnose empfiehlt, die "
                + "Befestigungen jährlich zu prüfen [65].";
        assertEquals(carried, once.paragraph(carried));
        assertEquals(1, once.soOpenersLeft());
        assertEquals(0, once.speakersRepeated());
    }

    /**
     * A34: "gemäß der Betriebsanleitung" of a sentence of n-tv.de got "(zitiert nach n-tv.de)", as if the manual
     * spoke and n-tv.de quoted it. A document a sentence follows ("gemäß der Betriebsanleitung", "laut Datenblatt",
     * "gemäß der Norm") is no speaker: nothing is marked as quoted.
     */
    @Test
    public void aDocumentIsNoSpeakerAndGetsNoQuotedMark() {
        AttributionStyle style = mounting();
        String sentence = "Die korrekte Verkabelung ist entscheidend für den ordnungsgemäßen Betrieb, wobei die "
                + "Komponenten gemäß der Betriebsanleitung verbunden werden müssen [67].";
        assertEquals(sentence, style.paragraph(sentence));
        assertEquals(0, style.quotesCredited());
        assertEquals(0, style.speakersLeft());
        // the same for a claim of two sources
        String two = "Die Komponenten müssen gemäß der Betriebsanleitung verbunden werden [49, 67].";
        assertEquals(two, style.paragraph(two));
        assertEquals(0, style.speakersLeft());
        // a name with a noun behind it is a speaker, not a document: it stays and is counted
        AttributionStyle named = mounting();
        String speaker = "Für Mieter gelten laut Verbraucherzentrale Vorgaben, die der Vermieter nicht ändern darf [67].";
        assertEquals(speaker, named.paragraph(speaker));
        assertEquals(0, named.quotesCredited());
        assertEquals(1, named.speakersLeft());
        // more documents of the subject, also with an adjective before them, where the passage holds them
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        AttributionStyle.Source ntv = source("https://www.n-tv.de/ratgeber/balkonkraftwerk-montage.html", "n-tv",
                false);
        ntv.cites("Die Module müssen gemäß dem Montageplan befestigt werden. Der Wechselrichter darf laut Typenschild "
                + "höchstens 800 Watt einspeisen. Die Anlage muss gemäß den Technischen Anschlussbedingungen "
                + "angeschlossen werden.");
        sources.put(67, ntv);
        AttributionStyle documents = new AttributionStyle(sources);
        for (String kept : new String[]{"Die Module müssen gemäß dem Montageplan befestigt werden [67].",
                "Der Wechselrichter darf laut Typenschild höchstens 800 Watt einspeisen [67].",
                "Die Anlage muss gemäß den Technischen Anschlussbedingungen angeschlossen werden [67]."}) {
            assertEquals(kept, documents.paragraph(kept));
        }
        assertEquals(0, documents.quotesCredited());
    }
}
