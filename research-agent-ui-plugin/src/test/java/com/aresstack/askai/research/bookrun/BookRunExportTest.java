package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.missionreport.MissionReport;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.sourcerating.SourceRatingLog;
import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link BookRunExport} on the two books of 9.12.2026 ("Wearables auf Baustellen": or1 written by
 * google/gemma-4-26b-a4b-it, lokal1 by gemma4:12b). The sentences, titles, publishers, dates and addresses are those
 * of the books; the markers are the section's own numbers, as the export gets them. Where a test sets something the
 * books do not show (the legal space of a source, a mark of the sentence check), it says so. The tests at the end
 * are on the book of 10.12.2026 (or2).
 */
public class BookRunExportTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");
    /** The evening the first book was written: 9.12.2026, 22:12 in Berlin. */
    private static final long RUN = Instant.parse("2026-12-09T21:12:00Z").toEpochMilli();

    private static final String SICHERE_ARBEIT = "https://www.sicherearbeit.at/ausgaben/2025/ausgabe-1-2025/"
            + "wearables-steigerung-der-arbeitssicherheit";
    private static final String ANDROID = "https://source.android.com/docs/core/interaction/sensors/sensor-types?hl=de";
    private static final String COMPDOCS = "https://www.compdocs.de/blog/wearables-iot-arbeitsschutz";
    private static final String BETRIEBSRAT = "https://www.betriebsrat.com/wissen/datenschutz-und-digitalisierung/"
            + "datenschutz";
    private static final String MUSTER = "https://www.betriebsrat.com/arbeitshilfen/datenschutz/"
            + "musterbetriebsvereinbarung-anwendung-von-it-systemen-auf-der-grundlage-der-dsgvo-211346";
    private static final String LORA = "https://www.lora-wan.de/anwendungen/smart-wearables-bauarbeiter-lorawan/";

    private static final String ROI = "Die Berechnung des Return on Investment durch vermiedene Unfallkosten wird in "
            + "den vorliegenden Quellen als Möglichkeit zur Kompensation der Investitionen angeführt [1].";
    private static final String MISSION = "Schreibe ein Praxisbuch über Wearables auf Baustellen für Fachkräfte für "
            + "Arbeitssicherheit:\n1. Technologien und Sensortypen\n2. Arbeitsschutz-Gefährdungen und Wirksamkeit\n"
            + "3. Recht, Datenschutz und Betriebsrat in Deutschland\n4. Implementierung mit Kosten, Grenzen und "
            + "Praxisbeispielen";

    @Rule
    public final TemporaryFolder scratch = new TemporaryFolder();

    // ------------------------------------------------------------------------------------------------- markers

    @Test
    public void adjacentAndRepeatedMarkersBecomeOneGroup() {
        // the numbers the book gave these sources
        Map<String, Integer> numbers = new LinkedHashMap<String, Integer>();
        numbers.put("sichere-arbeit", 1);
        numbers.put("bsi", 2);
        numbers.put("compdocs", 4);
        numbers.put("hinte-messe", 10);
        numbers.put("handwerksblatt", 15);
        numbers.put("dguv-recht", 20);
        numbers.put("hrtime", 22);
        Map<Integer, WrittenSection.Citation> cited = new LinkedHashMap<Integer, WrittenSection.Citation>();
        String[] sources = {"sichere-arbeit", "bsi", "compdocs", "bsi", "handwerksblatt", "hinte-messe", "hrtime",
                "hrtime", "dguv-recht"};
        for (int i = 0; i < sources.length; i++) {
            cited.put(i + 1, cite(i + 1, sources[i]));
        }
        String text = String.join("\n\n",
                // 1.1: one source named after each item of a list
                "Ergänzend dazu können die Körpertemperatur [1, 3] und, wie im Rahmen des Projektes "
                        + "ourierestgestellt wurde, ein Elektrokardiogramm (EKG) [2] als ideale Ergänzung zur "
                        + "Erfassung von Herzfrequenz und Blutsauerstoffsättigung [2] sowie zur allgemeinen "
                        + "Gesundheitsüberwachung [2] dienen.",
                // 1.5: two passages of one source side by side; the same source in two clauses
                "Eine solche Übertragung kann auch in eine Web-Anwendung oder in die Cloud erfolgen [2][4]. Während "
                        + "Wearables Daten oft in Echtzeit übermitteln können [1], ermöglicht die Vernetzung der "
                        + "Geräte eine Echtzeit-Datenverarbeitung [1], wobei nach Angaben von Compdocs Wearables "
                        + "arbeitsbezogene Daten in Echtzeit übermitteln [3].",
                // 2.1: two groups side by side, the higher number first
                "Diese Systeme sind besonders relevant für die Sicherheit von Alleinarbeitenden oder Personen in "
                        + "abgelegenen Bereichen [5][6].",
                // 3.4
                "Nach Angaben von Hrtime ist das Mitbestimmungsrecht erzwingbar, sofern eine technische Einrichtung "
                        + "dazu geeignet ist, das Verhalten oder die Leistung der Arbeitnehmer zu überwachen, wobei "
                        + "die bloße technische Eignung ausreicht und unabhängig davon ist, ob eine Überwachung "
                        + "tatsächlich stattfindet [7][8]. In diesem Zusammenhang ist das Prinzip der "
                        + "Verhältnismäßigkeit in jedem Fall zu beachten [6][9].",
                // 1.4: the same source in two sentences is cited in both
                "Für die Übermittlung von Sensordaten kommen verschiedene kabellose Verbindungen zum Einsatz, wie "
                        + "beispielsweise RFID, NFC, Bluetooth, GSM/LTE [2]. Diese Technologien dienen dazu, Daten "
                        + "zu übertragen oder in Anwendungen wie Mobiltelefonen, Web-Anwendungen oder der Cloud zu "
                        + "sichern [2].",
                // the title of source [19] of the book in a sentence of the test's own: a year in brackets is no
                // marker; and a marker the section has no passage for
                "Der Beitrag „Mitarbeiterdaten Datenschutz — DSGVO im Arbeitsrecht [2026]“ nennt dazu § 87 Abs. 1 "
                        + "Nr. 6 BetrVG [9][12].");

        String book = BookRunExport.renumber(text, cited, numbers);

        assertEquals(String.join("\n\n",
                "Ergänzend dazu können die Körpertemperatur [1, 4] und, wie im Rahmen des Projektes "
                        + "ourierestgestellt wurde, ein Elektrokardiogramm (EKG) als ideale Ergänzung zur "
                        + "Erfassung von Herzfrequenz und Blutsauerstoffsättigung sowie zur allgemeinen "
                        + "Gesundheitsüberwachung [2] dienen.",
                "Eine solche Übertragung kann auch in eine Web-Anwendung oder in die Cloud erfolgen [2]. Während "
                        + "Wearables Daten oft in Echtzeit übermitteln können, ermöglicht die Vernetzung der "
                        + "Geräte eine Echtzeit-Datenverarbeitung [1], wobei nach Angaben von Compdocs Wearables "
                        + "arbeitsbezogene Daten in Echtzeit übermitteln [4].",
                "Diese Systeme sind besonders relevant für die Sicherheit von Alleinarbeitenden oder Personen in "
                        + "abgelegenen Bereichen [10, 15].",
                "Nach Angaben von Hrtime ist das Mitbestimmungsrecht erzwingbar, sofern eine technische Einrichtung "
                        + "dazu geeignet ist, das Verhalten oder die Leistung der Arbeitnehmer zu überwachen, wobei "
                        + "die bloße technische Eignung ausreicht und unabhängig davon ist, ob eine Überwachung "
                        + "tatsächlich stattfindet [22]. In diesem Zusammenhang ist das Prinzip der "
                        + "Verhältnismäßigkeit in jedem Fall zu beachten [10, 20].",
                "Für die Übermittlung von Sensordaten kommen verschiedene kabellose Verbindungen zum Einsatz, wie "
                        + "beispielsweise RFID, NFC, Bluetooth, GSM/LTE [2]. Diese Technologien dienen dazu, Daten "
                        + "zu übertragen oder in Anwendungen wie Mobiltelefonen, Web-Anwendungen oder der Cloud zu "
                        + "sichern [2].",
                "Der Beitrag „Mitarbeiterdaten Datenschutz — DSGVO im Arbeitsrecht [2026]“ nennt dazu § 87 Abs. 1 "
                        + "Nr. 6 BetrVG [20, ?]."), book);
        assertFalse("no two groups side by side", book.contains("]["));
        assertEquals("no source got a number of its own here", 7, numbers.size());
    }

    // ------------------------------------------------------------------------------------------ the source list

    /** Title, publisher, date, address and legal space of a source, and the line the list prints. */
    private static void listed(String expected, String title, String publisher, String date, String url, String space) {
        assertEquals(expected + " <" + url + ">", BookRunExport.sourceLine("id", title, publisher, date, url, space,
                "DE", true));
    }

    /**
     * The 36 sources of the book or1 as the basket and the source profiles gave them (the old list printed them
     * unchanged, joined with ". "). The legal space is not in the book: Austria for the two .at sites and the EU for
     * the agency and the directive are the test's, after the report's "AT 45, EU 10".
     */
    @Test
    public void theSourceListOfTheWearablesRun() throws Exception {
        String dguv = "Deutsche Gesetzliche Unfallversicherung (DGUV)";
        listed("Wearables Steigerung der Arbeitssicherheit. Sichere Arbeit. 2025 (Österreich).",
                "Wearables Steigerung der Arbeitssicherheit | Sichere Arbeit", "Sichere Arbeit", "2025",
                SICHERE_ARBEIT, "AT");
        listed("Sicherheit von Wearables mit medizinischen Teilfunktionalitäte (SiWamed). Bundesamt für Sicherheit in "
                + "der Informationstechnik (BSI). 30.11.2023.",
                "Sicherheit von Wearables mit medizinischen Teilfunktionalitäte (SiWamed)",
                "Bundesamt für Sicherheit in der Informationstechnik (BSI)", "2023-11-30",
                "https://www.bsi.bund.de/SharedDocs/Downloads/DE/BSI/DigitaleGesellschaft/SiWamed_Abschlussbericht"
                        + ".pdf?__blob=publicationFile&v=4", "DE");
        listed("Einsatz von Wearables im Arbeitsschutz. " + dguv + ". 2020.",
                "Einsatz von Wearables im Arbeitsschutz - DGUV forum", dguv, "2020",
                "https://forum.dguv.de/ausgabe-9-2020/einsatz-von-wearables-im-arbeitsschutz/", "DE");
        listed("Wearables und IoT im Arbeitsschutz 2026. CompDocs. 2026.",
                "Wearables und IoT im Arbeitsschutz 2026 | CompDocs", "CompDocs", "2026", COMPDOCS, "DE");
        // a subtitle stays
        listed("Wearables im Beschäftigungsverhältnis - Was ist erlaubt? Dr. Datenschutz. o. J.",
                "Wearables im Beschäftigungsverhältnis - Was ist erlaubt?", "Dr. Datenschutz", "",
                "https://www.dr-datenschutz.de/wearables-im-beschaeftigungsverhaeltnis-was-ist-erlaubt/", "DE");
        // the page's title holds non-breaking spaces (U+00A0) around its signs, as the book or1 printed it in [6]
        listed("Sensortypen | Android OS core topics. Google (Android Open Source Project). o. J.",
                "Sensortypen \u00A0|\u00A0 Android OS core topics \u00A0|\u00A0 Android Open Source Project",
                "Google (Android Open Source Project)", "", ANDROID, "OHNE");
        listed("Internet of Things (IoT) im Bauwesen: Sicherheit und Prozessoptimierung auf der Baustelle durch "
                + "Echtzeitdaten. Univio. o. J.",
                // and here one before the tail, [7] of the book
                "Internet of Things (IoT) im Bauwesen: Sicherheit und Prozessoptimierung auf der Baustelle durch "
                        + "Echtzeitdaten\u00A0 - Univio", "Univio", "",
                "https://www.univio.com/de/blog/internet-of-things-iot-im-bauwesen-sicherheit-und-prozessoptimierung"
                        + "-auf-der-baustelle-durch-echtzeitdaten/", "OHNE");
        listed("Arten von Sensoren & ihr Einsatz. autosen gmbh. 2026.",
                "Arten von Sensoren & ihr Einsatz - autosen.com", "autosen gmbh", "2026",
                "https://autosen.com/de/Wissenswertes/Anwendungen-Loesungen/Arten-von-Sensoren-und-ihr-Einsatz-in-der"
                        + "-Industrie", "OHNE");
        listed("Smart Construction Sites - Mit IoT, Sensoren und Echtzeit-Daten zu mehr Sicherheit und Effizienz auf "
                + "der Baustelle. Built Smart Hub. o. J.",
                "Smart Construction Sites - Mit IoT, Sensoren und Echtzeit-Daten zu mehr Sicherheit und Effizienz "
                        + "auf der Baustelle", "Built Smart Hub", "",
                "https://www.built-smart-hub.com/post/smart-construction-sites", "DE");
        listed("Wearables im Arbeitsschutz: Mehr Sicherheit am Arbeitsplatz? 20.04.2026.",
                "Wearables im Arbeitsschutz: Mehr Sicherheit am Arbeitsplatz?", "hinte-messe", "2026-04-20",
                "https://arbeitsschutz-aktuell.hinte-messe.de/wearables-und-sensorik-im-arbeitsschutz-you-never-walk"
                        + "-alone/", "DE");
        listed("IoT im Bauwesen: Die 7 wichtigsten Anwendungsfälle, Technologien und … MokoSmart. o. J.",
                "IoT im Bauwesen: Die 7 wichtigsten Anwendungsfälle, Technologien und ...", "MokoSmart", "",
                "https://www.mokosmart.com/de/iot-in-construction/", "OHNE");
        listed("Focus on IFA's work: Wearable UV sensors for use during work performed … " + dguv + ". 12/2024.",
                "Focus on IFA's work: Wearable UV sensors for use during work performed ...", dguv, "2024-12",
                "https://publikationen.dguv.de/widgets/pdf/download/article/5060", "DE");
        listed("Smart Wearables auf Baustellen: Was LoRaWAN® bei Notruf, Hitze und … o. J.",
                "Smart Wearables auf Baustellen: Was LoRaWAN® bei Notruf, Hitze und ...", "lora-wan.de", "", LORA,
                "DE");
        listed("RFID im Bauwesen: Wie RFID-Kartenleser die Sicherheit verbessern. Remato. 10.10.2025.",
                "RFID im Bauwesen: Wie RFID-Kartenleser die Sicherheit verbessern", "Remato", "2025-10-10",
                "https://remato.com/de/blog/rfid-in-der-bauindustrie-wie-rfid-kartenleser-den-baustellenzugang-und-"
                        + "die-sicherheit-revolutionieren/", "OHNE");
        listed("Digitale Arbeitsschutzlösungen: Sicherheit durch neue Technologien. Handwerksblatt, ein Fachverlag "
                + "für das Handwerk. o. J.",
                "Digitale Arbeitsschutzlösungen: Sicherheit durch neue Technologien",
                "Handwerksblatt, ein Fachverlag für das Handwerk", "",
                "https://www.handwerksblatt.de/themen-specials/digitales-handwerk/digitale-arbeitsschutzloesungen-"
                        + "sicherheit-durch-neue-technologien", "DE");
        listed("Der Einfluss Von Exoskeletten Auf Die Sicherheit Und Gesundheit Bei Der … EU-OSHA (Europäische "
                + "Agentur für Sicherheit und Gesundheit bei der Arbeit). o. J. (EU).",
                "PDF Der Einfluss Von Exoskeletten Auf Die Sicherheit Und Gesundheit Bei Der ...",
                "EU-OSHA (Europäische Agentur für Sicherheit und Gesundheit bei der Arbeit)", "",
                "https://healthy-workplaces.osha.europa.eu/sites/hwc/files/hwc/publication/Exoskeletons%26OSH_DE"
                        + ".pdf", "EU");
        // no part of a title goes without a sign that parts it
        listed("Sensorgestützte Arbeitssicherheit auf Baustellen Digitalzentrum Bau. Digitalzentrum Bau. o. J.",
                "Sensorgestützte Arbeitssicherheit auf Baustellen Digitalzentrum Bau", "Digitalzentrum Bau", "",
                "https://www.digitalzentrumbau.de/kos/WNetz?art=News.show&id=1039", "DE");
        listed("Datenschutz und Betriebsrat: Rechte, Pflichten, Mitbestimmung. o. J.",
                "Datenschutz und Betriebsrat: Rechte, Pflichten, Mitbestimmung", "betriebsrat.com", "", BETRIEBSRAT,
                "DE");
        listed("Mitarbeiterdaten Datenschutz — DSGVO im Arbeitsrecht [2026]. Externer Datenschutzbeauftragter "
                + "Dresden. 2026.",
                "Mitarbeiterdaten Datenschutz — DSGVO im Arbeitsrecht [2026]",
                "Externer Datenschutzbeauftragter Dresden", "2026",
                "https://externer-datenschutzbeauftragter-dresden.de/datenschutz/mitarbeiterdaten-datenschutz/",
                "DE");
        listed("Rechtliche Aspekte des betrieblichen Einsatzes von Wearables. " + dguv + ". 2020.",
                "Rechtliche Aspekte des betrieblichen Einsatzes von Wearables", dguv, "2020",
                "https://forum.dguv.de/ausgabe-9-2020/rechtliche-aspekte-des-betrieblichen-einsatzes-von-wearables/",
                "DE");
        listed("Datenschutz im Arbeitsrecht. HENSCHE Arbeitsrecht. o. J.",
                "Datenschutz im Arbeitsrecht - HENSCHE Arbeitsrecht", "HENSCHE Arbeitsrecht", "",
                "https://www.hensche.de/datenschutz-im-arbeitsrecht.html", "DE");
        listed("DSGVO & Zeiterfassung: Datenschutz für Arbeitgeber. HRTime. 12.06.2026.",
                "DSGVO & Zeiterfassung: Datenschutz für Arbeitgeber | HRTime", "HRTime", "2026-06-12",
                "https://www.hrtime.de/blog/dsgvo-zeiterfassung-datenschutz-arbeitgeber/", "DE");
        listed("Wearables und der Datenschutz im Beschäftigtenverhältnis. 22.05.2017.",
                "Wearables und der Datenschutz im Beschäftigtenverhältnis",
                "tww.law (Kanzlei für Kreative, Unternehmer und Unternehmen)", "2017-05-22",
                "https://tww.law/blog/2017/05/22/wearables-und-der-datenschutz-im-beschaeftigtenverhaeltnis/", "DE");
        listed("Datenschutz im betrieblichen Eingliederungsmanagement. Wiemer & Arndt. o. J.",
                "Datenschutz im betrieblichen Eingliederungsmanagement", "Wiemer & Arndt", "",
                "https://wiemer-arndt.de/datenschutz-im-betrieblichen-eingliederungsmanagement/", "DE");
        listed("Datenschutz beim betrieblichen Eingliederungsmanagement. Dr. Datenschutz. o. J.",
                "Datenschutz beim betrieblichen Eingliederungsmanagement", "Dr. Datenschutz", "",
                "https://www.dr-datenschutz.de/datenschutz-beim-betrieblichen-eingliederungsmanagement/", "DE");
        listed("Betriebsvereinbarung IT-Systeme & DSGVO umsetzen. o. J.",
                "Betriebsvereinbarung IT-Systeme & DSGVO umsetzen", "betriebsrat.com", "", MUSTER, "DE");
        listed("Wearables - Datenschutz Arbeit & Technik gpa. Arbeiterkammer Graz. o. J. (Österreich).",
                "Wearables - Datenschutz Arbeit & Technik gpa",
                "Arbeiterkammer Graz (GPA - Gewerkschaft/Kammer-Kontext)", "",
                "https://arbeitundtechnik.gpa.at/beschlagwortet/wearables/", "AT");
        listed("Richtlinie 89/391/EWG (Arbeitsschutz-Rahmenrichtlinie). Wikipedia (Wikimedia Foundation). o. J. (EU).",
                "Richtlinie 89/391/EWG (Arbeitsschutz-Rahmenrichtlinie)", "Wikipedia (Wikimedia Foundation)", "",
                "https://de.wikipedia.org/wiki/Richtlinie_89/391/EWG_(Arbeitsschutz-Rahmenrichtlinie)", "EU");
        listed("Baustellenverordnung - BaustellV. o. J.",
                "Baustellenverordnung - BaustellV - der vollständige Gesetzestext!", "arbeitsschutzgesetze.com", "",
                "https://www.arbeitsschutzgesetze.com/verordnungen/baustellenverordnung-baustellv/", "DE");
        listed("Gesetz über den Datenschutz und den Schutz der Privatsphäre in der … Bundesministerium der Justiz. "
                + "o. J.",
                "Gesetz über den Datenschutz und den Schutz der Privatsphäre in der ...",
                "Bundesministerium der Justiz", "", "https://www.gesetze-im-internet.de/ttdsg/BJNR198210021.html",
                "DE");
        listed("Sicherheit von Wearables mit medizinischen Teilfunktionalitäten (SiWamed). All About Security. "
                + "31.01.2025.",
                "Sicherheit von Wearables mit medizinischen Teilfunktionalitäten (SiWamed) - All About Security Das "
                        + "Online-Magazin zu Cybersecurity (Cybersicherheit). Ransomware, Phishing, IT-Sicherheit, "
                        + "Netzwerksicherheit, KI, Threats, DDoS, Identity & Access, Plattformsicherheit",
                "All About Security", "2025-01-31",
                "https://www.all-about-security.de/sicherheit-von-wearables-mit-medizinischen-teilfunktionalitaeten-"
                        + "siwamed/", "DE");
        listed("Datenschutz. Wikipedia (Wikimedia Foundation). o. J.",
                "Datenschutz – Wikipedia", "Wikipedia (Wikimedia Foundation)", "",
                "https://de.wikipedia.org/wiki/Datenschutz", "DE");
        listed("Schadenersatz nach Datenschutz-Grundverordnung (DSGVO … Bundesarbeitsgericht. o. J.",
                "Schadenersatz nach Datenschutz-Grundverordnung (DSGVO ...", "Bundesarbeitsgericht", "",
                "https://www.bundesarbeitsgericht.de/presse/schadenersatz-nach-datenschutz-grundverordnung-dsgvo-"
                        + "betriebsvereinbarung-workday/", "DE");
        listed("Arbeitsschutz auf Baustellen | Baustellenverordnung. uvex safety. o. J.",
                "Arbeitsschutz auf Baustellen| Baustellenverordnung | uvex safety", "uvex safety", "",
                "https://www.uvex-safety.com/blog/de/arbeitsschutz-auf-baustellen-baustellenverordnung/", "DE");
        listed("DGUV Vorschrift 1: Grundsätze der Prävention. o. J.",
                "DGUV Vorschrift 1: Grundsätze der Prävention", "fachkraft-arbeitssicherheit.com", "",
                "https://fachkraft-arbeitssicherheit.com/dguv-vorschrift-1/", "DE");
        listed("Wearables im Arbeitsschutz / 4.5 Analyse des Blickverhaltens auf Baustellen. Haufe Group. o. J.",
                "Wearables im Arbeitsschutz / 4.5 Analyse des Blickverhaltens auf Baustellen", "Haufe Group", "",
                "https://www.haufe.de/id/beitrag/wearables-im-arbeitsschutz-45-analyse-des-blickverhaltens-auf-"
                        + "baustellen-HI16698706.html", "DE");

        // from the list of the book lokal1 (gemma4:12b rated the same basket): other publishers, other tails
        listed("Wie können Wearables die Sicherheit auf der Baustelle erhöhen? | Blog über das Internet of Things. "
                + "Softeq. 14.12.2020.",
                "Wie können Wearables die Sicherheit auf der Baustelle erhöhen? | Blog über das Internet of Things "
                        + "| Softeq Post", "Softeq", "2020-12-14",
                "https://www.softeq.com/de/blog/wie-koennen-wearables-die-sicherheit-auf-der-baustelle-erhoehen",
                "OHNE");
        listed("Wearables Steigerung der Arbeitssicherheit. Sichere Arbeit (Österreichische Gewerkschaft). 2025 "
                + "(Österreich).",
                "Wearables Steigerung der Arbeitssicherheit | Sichere Arbeit",
                "Sichere Arbeit (Österreichische Gewerkschaft)", "2025", SICHERE_ARBEIT, "AT");
        listed("Zukünftige Trends in der Arbeitssicherheit. 28.06.2024.",
                "Zukünftige Trends in der Arbeitssicherheit – tutoolio", "tutool.io", "2024-06-28",
                "https://tutool.io/2024/06/28/zukuenftige-trends-in-der-arbeitssicherheit/", "DE");
        listed("Digital on Track | KI trifft auf Wearables. 02/2026.",
                "Digital on Track | KI trifft auf Wearables - hashtagpraxis.com", "hashtagpraxis.com", "2026-02",
                "https://hashtagpraxis.com/2026/02/digital-on-track-ki-trifft-auf-wearables-wie-intelligente-"
                        + "begleiter-unseren-koerper-verstehen-lernen/", "DE");
        listed("Smart Safety (Part 2): IoT and Wearables on Connected Construction Sites. o. J.",
                "Smart Safety (Part 2): IoT and Wearables on Connected Construction Sites.", "dormakaba", "",
                "https://blog.dormakaba.com/de/intelligente-sicherheit-zuerst-teil-2-iot-und-wearables-auf-vernetzten"
                        + "-baustellen", "OHNE");
        listed("POLICY BRIEF. EU-OSHA (European Agency for Safety and Health at Work). 2023 (EU).",
                "PDF POLICY BRIEF - healthy-workplaces.osha.europa.eu",
                "EU-OSHA (European Agency for Safety and Health at Work)", "2023",
                "https://healthy-workplaces.osha.europa.eu/sites/hwc/files/hwc/publication/Smart-digital-monitoring-"
                        + "systems-for-occupational-safety-and-health-implementation-at-the-workplace_en.pdf", "EU");
        listed("Wie IoT Baustellen mit intelligenten Wearables und Cloud-Plattformen transformiert. Matt Vanture. "
                + "2024.",
                "Wie IoT Baustellen mit intelligenten Wearables und Cloud-Plattformen transformiert | Matt Vanture "
                        + "hat zu dem Thema Beiträge veröffentlicht | LinkedIn", "Matt Vanture", "2024",
                "https://de.linkedin.com/posts/matt-vanture_iot-isnt-just-a-flashy-upgradeits-quietly-activity-"
                        + "7355918769795256320-NzzN?tl=de", "OHNE");
        listed("RFID im Bauwesen - ZfP - BayernCollab. Technische Universität München (TUM) / BayernCollab. o. J.",
                "RFID im Bauwesen - ZfP - BayernCollab", "Technische Universität München (TUM) / BayernCollab", "",
                "https://collab.dvb.bayern/spaces/TUMzfp/pages/70096958/RFID+im+Bauwesen", "DE");
        listed("Smart Wearables auf Baustellen: Was LoRaWAN® bei Notruf, Hitze und … o. J.",
                "Smart Wearables auf Baustellen: Was LoRaWAN® bei Notruf, Hitze und ...", "LoRa-WAN.de", "", LORA,
                "DE");
        listed("IoT in der Baubranche: Baustelle 4.0. o. J.", "IoT in der Baubranche: Baustelle 4.0", "scnsoft", "",
                "https://www.scnsoft.de/blog/mit-iot-baukosten-reduzieren", "OHNE");
        listed("DGUV forum 5/2024 - Wärme- und Hitzebelastung an Arbeitsplätzen. DGUV (Deutsche Gesetzliche "
                + "Unfallversicherung). 05/2024.",
                "PDF DGUV forum 5/2024 - Wärme- und Hitzebelastung an Arbeitsplätzen",
                "DGUV (Deutsche Gesetzliche Unfallversicherung)", "2024-05",
                "https://www.dguv.de/medien/ifa/de/fac/klimawandel-und-hitze/rz_s009-012_1-02_hitzebelastungen.pdf",
                "DE");
        listed("Wearable Sicherheit: Sicherheitsempfehlungen für Hersteller und Entwickler. CCNet. o. J.",
                "Wearable Sicherheit: Sicherheitsempfehlungen für Hersteller und Entwickler | CCNet Blog", "CCNet",
                "", "https://www.ccnet.de/blog/mbmpt-11/", "DE");

        // the rules one by one
        assertEquals("a compound that starts with the publisher's short form is a subtitle", "IT-Grundschutz - "
                + "BSI-Standard 200-2", BookRunExport.title("IT-Grundschutz - BSI-Standard 200-2",
                "Bundesamt für Sicherheit in der Informationstechnik (BSI)", "https://www.bsi.bund.de/x"));
        String dguvShort = "Deutsche Gesetzliche Unfallversicherung (DGUV)";
        assertEquals("what goes on with a number behind the publisher's name is a work of the publisher",
                "Einsatz von Personen-Notsignal-Anlagen - DGUV Regel 112-139", BookRunExport.title("Einsatz von "
                        + "Personen-Notsignal-Anlagen - DGUV Regel 112-139", dguvShort,
                        "https://publikationen.dguv.de/x"));
        assertEquals("Hitze am Arbeitsplatz – DGUV Information 213-002", BookRunExport.title("Hitze am Arbeitsplatz "
                + "– DGUV Information 213-002", dguvShort, "https://publikationen.dguv.de/x"));
        assertEquals("the publisher's name alone goes, whatever it holds", "Baustelle der Zukunft",
                BookRunExport.title("Baustelle der Zukunft | Bau 4.0 Magazin", "Bau 4.0 Magazin",
                        "https://x.example/"));
        assertEquals("a space of any kind is a space", "Sichere Arbeit", BookRunExport.publisher(
                "\u00A0Sichere\u00A0\u202FArbeit ", SICHERE_ARBEIT));
        assertFalse("no non-breaking space is left in a line of the list", BookRunExport.sourceLine("id",
                "Sensortypen \u00A0|\u00A0 Android OS core topics", "Google\u00A0(Android Open Source Project)", "",
                ANDROID, "OHNE", "DE", true).contains("\u00A0"));
        assertEquals("", BookRunExport.title(null, "x", ""));
        assertEquals("the rater's remark goes, a short form stays", "Arbeiterkammer Graz",
                BookRunExport.publisher("Arbeiterkammer Graz (GPA - Gewerkschaft/Kammer-Kontext)", ""));
        assertEquals("EU-OSHA (European Agency for Safety and Health at Work)", BookRunExport.publisher(
                "EU-OSHA (European Agency for Safety and Health at Work)", "https://osha.europa.eu/de"));
        assertEquals("a name that only differs in its capitals from the label is a name", "Calima",
                BookRunExport.publisher("Calima", "https://www.calima.io/arbeitsschutz/pna-11?cal_ref=direct"));
        assertEquals("", BookRunExport.publisher("  ", SICHERE_ARBEIT));
        assertEquals("30.11.2023", BookRunExport.date("2023-11-30", true));
        assertEquals("12/2024", BookRunExport.date("2024-12", true));
        assertEquals("2025", BookRunExport.date(" 2025 ", true));
        assertEquals("o. J.", BookRunExport.date("", true));
        assertEquals("a date in no known form stays as it is", "Frühjahr 2024", BookRunExport.date("Frühjahr 2024",
                true));
        assertEquals("2023-11-30", BookRunExport.date("2023-11-30", false));
        assertEquals("n.d.", BookRunExport.date(null, false));
        assertEquals("", BookRunExport.spaceLabel("DE", "DE", true));
        assertEquals("", BookRunExport.spaceLabel("OHNE", "DE", true));
        assertEquals("", BookRunExport.spaceLabel("", "DE", true));
        assertEquals("Schweiz", BookRunExport.spaceLabel("CH", "DE", true));
        assertEquals("a book for Austria labels a German source", "Deutschland", BookRunExport.spaceLabel("DE", "AT",
                true));
        assertEquals("", BookRunExport.spaceLabel("AT", "AT", true));
        assertEquals("Austria", BookRunExport.spaceLabel("AT", "DE", false));
        assertEquals("a source nothing is known of keeps its id", "quelle-7", BookRunExport.sourceLine("quelle-7", "",
                "", "", "", "", "DE", true));

        // the list of a book: the day of the evaluation once above it, the sources as the profiles rate them
        String book = wearablesBook();
        String list = book.substring(book.indexOf("## Quellen"), book.indexOf("## Offene Fragen"));
        assertEquals("## Quellen\n\nStand der Auswertung: 09.12.2026.\n\n"
                + "[1] Wearables Steigerung der Arbeitssicherheit. Sichere Arbeit. 2025 (Österreich). <"
                + SICHERE_ARBEIT + ">\n\n"
                + "[2] Sensortypen | Android OS core topics. Google (Android Open Source Project). o. J. <" + ANDROID
                + ">\n\n"
                + "[3] Wearables und IoT im Arbeitsschutz 2026. CompDocs. 2026. <" + COMPDOCS + ">\n\n"
                + "[4] Datenschutz und Betriebsrat: Rechte, Pflichten, Mitbestimmung. o. J. <" + BETRIEBSRAT + ">\n\n"
                + "[5] Betriebsvereinbarung IT-Systeme & DSGVO umsetzen. o. J. <" + MUSTER + ">\n\n", list);
        assertFalse("no date of access is claimed for a single source", list.contains("abgerufen"));
    }

    // ---------------------------------------------------------------------------------- the book of the fixture

    private static WrittenSection.Citation cite(int marker, String sourceId) {
        return new WrittenSection.Citation(marker, "p-" + sourceId + "-" + marker, sourceId, "Passage aus "
                + sourceId);
    }

    private static WrittenSection section(String id, String chapter, String title, String text,
                                          List<WrittenSection.Mark> marks, WrittenSection.Citation... cited) {
        return new WrittenSection(id, title, chapter, 400, WrittenSection.Status.OK, "", text,
                text.split("\\s+").length, Arrays.asList(cited), null, marks, null, null, "modell", "hash", 4, RUN,
                1000L);
    }

    private static WrittenSection failed(String id, String chapter, String title, WrittenSection.Status status,
                                         String failure) {
        return new WrittenSection(id, title, chapter, 400, status, failure, "", 0, null, null, null, null, null,
                "modell", "hash", 4, RUN, 1000L);
    }

    private static BookRun.QuestionLine line(String id, String text, String group, BookRun.QuestionLine.State state,
                                             String reason, int direct, int leads, int failed) {
        return new BookRun.QuestionLine(new BookRun.Question(id, text, BookRun.Question.Origin.PFLICHT, group, null),
                state, "", reason, direct, leads, failed);
    }

    /** An answered question: the section that answers it and the independent sources of its direct evidence. */
    private static BookRun.QuestionLine answered(String id, String text, String group, String section, int direct,
                                                 int directSources) {
        return new BookRun.QuestionLine(new BookRun.Question(id, text, BookRun.Question.Origin.PFLICHT, group, null),
                BookRun.QuestionLine.State.BEANTWORTET, section, "", direct, 0, 0, directSources);
    }

    private static BookRun.Group group(String id, String title, String chapterId, String chapter) {
        return new BookRun.Group(id, title, Collections.<String>emptyList(), "", chapterId, chapter);
    }

    /** A source profile as the run's log of ratings stores it; the rating itself has no public constructor. */
    private JsonObject rating(String id, String url, String kind, String space, String interest, String publisher,
                              String date) {
        JsonObject json = new JsonObject();
        json.addProperty("v", SourceRatingLog.VERSION);
        json.addProperty("art", "quelle");
        json.addProperty("status", "OK");
        json.addProperty("quelleId", id);
        json.addProperty("adresse", url);
        json.addProperty("domain", url.replaceFirst("^https://(?:www\\.)?", "").replaceFirst("/.*$", ""));
        json.addProperty("titel", "");
        json.addProperty("quellenart", kind);
        json.addProperty("rechtsraum", space);
        json.addProperty("eigeninteresse", interest);
        json.addProperty("datum", date);
        json.addProperty("anbieter", publisher);
        json.addProperty("grund", "");
        json.addProperty("modell", "modell");
        json.addProperty("zeit", "2026-12-09T20:40:00Z");
        return json;
    }

    private Map<String, SourceRating> profiles(JsonObject... ratings) throws Exception {
        File research = scratch.newFolder();
        SourceRatingLog log = new SourceRatingLog(research.toPath());
        Files.createDirectories(log.getFile().getParent());
        StringBuilder lines = new StringBuilder();
        for (JsonObject rating : ratings) {
            lines.append(rating).append('\n');
        }
        Files.write(log.getFile(), lines.toString().getBytes(StandardCharsets.UTF_8));
        return log.latestBySource();
    }

    private List<WrittenSection> wearablesSections() {
        List<WrittenSection> sections = new ArrayList<WrittenSection>();
        // 1.2, from its first and its last paragraph
        sections.add(section("abschnitt-1-2", "Technologien und Sensortypen", "Umweltsensorik in Wearables",
                "Zudem ermöglichen diese Geräte die Messung der Luftqualität, wobei sie Parameter wie die "
                        + "Luftfeuchtigkeit, den CO2-Gehalt oder Schadstoffkonzentrationen erfassen [1]. Nach Angaben "
                        + "des Herstellers Android gibt ein Sensor für die relative Luftfeuchtigkeit den Wert der "
                        + "Umgebung in Prozent zurück [2].\n\nZusätzlich zu den Problemen bei der Messung selbst "
                        + "müssen auch die Genauigkeit der Daten und die Systemstabilität betrachtet werden. Nach "
                        + "Angaben des Herstellers Compdocs sind Consumer-Smartwatches nicht für die medizinische "
                        + "Diagnostik zugelassen [3]. Zudem warnt der Hersteller Compdocs davor, dass Fehlalarme zu "
                        + "einer Alarm-Müdigkeit führen können [3].", null,
                cite(1, "sichere-arbeit"), cite(2, "android"), cite(3, "compdocs")));
        // 3.1 and 3.4: a paragraph of another act beside an article of the regulation; a paragraph of the regulation
        sections.add(section("abschnitt-3-1", "Recht, Datenschutz und Betriebsrat", "Rechtlicher Rahmen in "
                + "Deutschland", "Der Umgang mit Beschäftigtendaten wird in Deutschland zentral durch § 26 BDSG "
                + "geregelt, welcher die Verarbeitung personenbezogener Daten erlaubt, sofern dies für die "
                + "Begründung, Durchführung oder Beendigung des Beschäftigungsverhältnisses erforderlich ist [1]. "
                + "Übergeordnet steht das Verbot mit Erlaubnisvorbehalt nach Art. 6 DSGVO, wonach jede Verarbeitung "
                + "eine Rechtsgrundlage benötigt [1].", null, cite(1, "betriebsrat")));
        sections.add(section("abschnitt-3-4", "Recht, Datenschutz und Betriebsrat", "Mitbestimmung des "
                + "Betriebsrats", "Zusätzlich zu diesen Rechten muss der Arbeitgeber den Betriebsrat nach § 80 "
                + "BetrVG unaufgefordert und rechtzeitig über eine gemäß § 35 Abs. 1 S. 1 DSGVO durchgeführte "
                + "Datenschutzfolgenabschätzung informieren, bevor neue Verarbeitungen personenbezogener Daten der "
                + "Arbeitnehmer eingeführt werden, damit der Betriebsrat seine Mitbestimmungsrechte nach § 87 Abs. "
                + "1 Nr. 6 BetrVG ausüben kann [1].", null, cite(1, "muster")));
        // 4: one section the basket had nothing for, one written, one the writer failed on
        sections.add(failed("abschnitt-4-1", "Implementierung und Praxis", "Kosten-Nutzen-Analyse",
                WrittenSection.Status.OHNE_STOFF, ""));
        // 4.2, the end of its last paragraph. The report counts one sentence of this section as not covered; that it
        // is the last one is the test's reading
        sections.add(section("abschnitt-4-2", "Implementierung und Praxis", "Schulung und Akzeptanz",
                "Bei der Anschaffung von Wearables müssen Unternehmen hohe Investitionskosten für die Anschaffung "
                        + "und die Integration der Systeme berücksichtigen [1]. Laut Sicherearbeit können die "
                        + "anfänglichen Kosten langfristig durch die Reduzierung von Arbeitsunfällen und "
                        + "krankheitsbedingten Ausfällen kompensiert werden [1]. " + ROI,
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, ROI,
                        "NICHT_GEDECKT", "[1] Die Passage nennt keine Berechnung.", false)),
                cite(1, "sichere-arbeit")));
        sections.add(failed("abschnitt-4-4", "Implementierung und Praxis", "Praxisbeispiele und Fallstudien",
                WrittenSection.Status.FEHLER, "Schreiber: PROVIDER_FAILURE (HTTP 502)"));
        return sections;
    }

    private BookRun.Opening wearablesOpening(String mission) throws Exception {
        SourceBasket basket = wearablesBasket();
        List<BookRun.BasketPassage> passages = new ArrayList<BookRun.BasketPassage>();
        for (SourceBasket.SourceRef ref : basket.getSources()) {
            for (int i = 1; i <= 2; i++) {
                passages.add(new BookRun.BasketPassage(ref.getSourceId() + "#" + i, ref, "", "", "Text " + i));
            }
        }
        Map<String, SourceRating> profiles = profiles(
                rating("sichere-arbeit", SICHERE_ARBEIT, "FACHPRESSE", "AT", "NEIN", "Sichere Arbeit", "2025"),
                rating("android", ANDROID, "HERSTELLER_HANDEL", "OHNE", "JA", "Google (Android Open Source Project)",
                        ""),
                rating("compdocs", COMPDOCS, "HERSTELLER_HANDEL", "DE", "JA", "CompDocs", "2026"),
                rating("betriebsrat", BETRIEBSRAT, "FACHPRESSE", "DE", "NEIN", "betriebsrat.com", ""),
                rating("muster", MUSTER, "FACHPRESSE", "DE", "NEIN", "betriebsrat.com", ""),
                rating("lora", LORA, "HERSTELLER_HANDEL", "DE", "JA", "lora-wan.de", ""));
        List<BookRun.Group> groups = Arrays.asList(
                group("thema-1-2", "Umweltsensorik in Wearables", "kapitel-1", "Technologien und Sensortypen"),
                group("thema-2-2", "Überwachung von Hitze und Erschöpfung", "kapitel-2",
                        "Arbeitsschutz-Gefährdungen und Wirksamkeit"),
                group("thema-4-1", "Kosten-Nutzen-Analyse", "kapitel-4", "Implementierung und Praxis"),
                group("thema-4-3", "Schulung und Akzeptanz", "kapitel-4", "Implementierung und Praxis"),
                group("thema-4-4", "Praxisbeispiele und Fallstudien", "kapitel-4", "Implementierung und Praxis"));
        return opening(mission, passages, profiles, groups);
    }

    private static BookRun.Opening opening(String mission, List<BookRun.BasketPassage> passages,
                                           Map<String, SourceRating> profiles, List<BookRun.Group> groups) {
        BookRun.Opening opening = new BookRun.Opening(mission == null ? null : ResearchFence.of(mission), passages,
                Collections.<String, String>emptyMap(),
                Collections.<String, EmbeddingPort.EmbeddingVector>emptyMap(), profiles, groups,
                Collections.<BookRun.Question>emptyList(), Collections.<BookRun.Step>emptyList(),
                new BookRun.Switches());
        opening.title = "Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz";
        return opening;
    }

    private static SourceBasket wearablesBasket() {
        return new SourceBasket(Arrays.asList(
                new SourceBasket.SourceRef("sichere-arbeit", SICHERE_ARBEIT, "Wearables Steigerung der "
                        + "Arbeitssicherheit | Sichere Arbeit", "r1"),
                new SourceBasket.SourceRef("android", ANDROID, "Sensortypen \u00A0|\u00A0 Android OS core topics "
                        + "\u00A0|\u00A0 Android Open Source Project", "r1"),
                new SourceBasket.SourceRef("compdocs", COMPDOCS, "Wearables und IoT im Arbeitsschutz 2026 | CompDocs",
                        "r1"),
                new SourceBasket.SourceRef("betriebsrat", BETRIEBSRAT, "Datenschutz und Betriebsrat: Rechte, "
                        + "Pflichten, Mitbestimmung", "r1"),
                new SourceBasket.SourceRef("muster", MUSTER, "Betriebsvereinbarung IT-Systeme & DSGVO umsetzen",
                        "r1"),
                new SourceBasket.SourceRef("lora", LORA, "Smart Wearables auf Baustellen: Was LoRaWAN® bei Notruf, "
                        + "Hitze und ...", "r1")));
    }

    /** The reasons are the run's own words, from fragen.md and the report of the book or1 and from the run's code. */
    private static List<BookRun.QuestionLine> wearablesQuestions() {
        String demanded = "vom Auftrag verlangt, aber kein direkter Beleg im Korb";
        return Arrays.asList(
                line("F003", "Wie erfassen tragbare Sensoren die lokale Umgebung wie Gaswerte oder Lärmpegel?",
                        "thema-1-2", BookRun.QuestionLine.State.BEANTWORTET, "", 10, 5, 0),
                line("F004", "Welche technischen Grenzen haben mobile Sensoren bei der Detektion von Schadstoffen?",
                        "thema-1-2", BookRun.QuestionLine.State.NACHRECHERCHE, demanded + " (nur weiterführende "
                                + "Hinweise): Nachrecherche oder ehrliche Lücke", 0, 2, 0),
                line("F014", "Welche Korrelation besteht zwischen biometrischen Daten und der Ermüdung von "
                                + "Bauarbeitern?", "thema-2-2", BookRun.QuestionLine.State.NACHRECHERCHE, demanded
                                + " (nur weiterführende Hinweise): Nachrecherche oder ehrliche Lücke", 0, 5, 0),
                // in the run this question had six leads; without one it shows the third sentence
                line("F032", "Wie lässt sich der Return on Investment durch vermiedene Unfallkosten berechnen?",
                        "thema-4-1", BookRun.QuestionLine.State.NACHRECHERCHE, demanded + ": Nachrecherche oder "
                                + "ehrliche Lücke", 0, 0, 0),
                line("F036", "Wie muss die technische Einweisung der Sicherheitsfachkräfte gestaltet sein?",
                        "thema-4-3", BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN, "Belegprüfung "
                                + "fehlgeschlagen: Das Modell gab für keine der 10 Passagen ein Urteil; ob der Korb "
                                + "die Frage belegt, ist nicht geprüft", 0, 0, 10),
                line("F038", "Welche Fehlerquellen traten bei der Implementierung in realen Bauprojekten auf?",
                        "thema-4-4", BookRun.QuestionLine.State.OFFEN, "Abschnitt nicht geschrieben", 3, 12, 0),
                line("F099", "Wie werden Wearables im Leistungssport eingesetzt?", "",
                        BookRun.QuestionLine.State.AUSSERHALB, "außerhalb des Weidezauns: Sport", 0, 0, 0));
    }

    private String wearablesBook() throws Exception {
        return BookRunExport.markdown("", wearablesOpening(MISSION), wearablesSections(), wearablesQuestions(),
                wearablesBasket(), "de", BERLIN, "DE");
    }

    // ----------------------------------------------------------------------------------------- what stays open

    @Test
    public void openQuestionsReadWithoutProgramWords() throws Exception {
        List<WrittenSection> sections = wearablesSections();
        String book = BookRunExport.markdown("", wearablesOpening(MISSION), sections, wearablesQuestions(),
                wearablesBasket(), "de", BERLIN, "DE");

        assertEquals("## Offene Fragen\n\n"
                + "Diese Fragen beantwortet das Buch nicht; bei jeder steht, wie es um sie steht.\n\n"
                + "Zu Kapitel 1 „Technologien und Sensortypen“:\n\n"
                + "- Welche technischen Grenzen haben mobile Sensoren bei der Detektion von Schadstoffen? Die "
                + "Quellen geben dazu nur Hinweise, keine belastbare Angabe.\n\n"
                + "Zu Kapitel 3 „Implementierung und Praxis“:\n\n"
                + "- Wie lässt sich der Return on Investment durch vermiedene Unfallkosten berechnen? In den "
                + "ausgewerteten Quellen fand sich dazu keine belastbare Angabe.\n"
                + "- Wie muss die technische Einweisung der Sicherheitsfachkräfte gestaltet sein? Die Prüfung der "
                + "Quellen zu dieser Frage blieb unvollständig; ob sie eine Antwort enthalten, ist nicht geklärt.\n"
                + "- Welche Fehlerquellen traten bei der Implementierung in realen Bauprojekten auf? Die Quellen "
                + "enthalten dazu Angaben, der Text des Buchs greift sie aber nicht auf.\n\n"
                + "Zu „Arbeitsschutz-Gefährdungen und Wirksamkeit“:\n\n"
                + "- Welche Korrelation besteht zwischen biometrischen Daten und der Ermüdung von Bauarbeitern? Die "
                + "Quellen geben dazu nur Hinweise, keine belastbare Angabe.\n\n"
                + "Diese geplanten Abschnitte fehlen im Buch:\n\n"
                + "- „Kosten-Nutzen-Analyse“ im Kapitel „Implementierung und Praxis“: Zu ihm lag kein Quellentext "
                + "vor, aus dem er hätte geschrieben werden können.\n"
                + "- „Praxisbeispiele und Fallstudien“ im Kapitel „Implementierung und Praxis“: Er konnte wegen "
                + "eines technischen Fehlers nicht geschrieben werden.\n\n",
                book.substring(book.indexOf("## Offene Fragen")));
        for (String programWord : new String[]{"Korb", "Nachrecherche", "Auftrag verlangt", "ehrliche Lücke",
                "Belegprüfung", "Weidezaun", "FEHLER", "OHNE_STOFF", "NICHT_GEDECKT", "PROVIDER_FAILURE", "Modell",
                "Hinweise)"}) {
            assertFalse(programWord + "\n" + book, book.contains(programWord));
        }
        assertFalse("a question the book answers or the mission excludes is not listed", book.contains("Gaswerte")
                || book.contains("Leistungssport"));

        // the form of a norm: the regulation has articles, the other acts keep their paragraphs
        assertTrue(book, book.contains("über eine gemäß Art. 35 Abs. 1 S. 1 DSGVO durchgeführte "
                + "Datenschutzfolgenabschätzung informieren"));
        assertFalse(book.contains("§ 35"));
        assertTrue(book, book.contains("zentral durch § 26 BDSG geregelt"));
        assertTrue(book, book.contains("nach Art. 6 DSGVO, wonach"));
        assertTrue(book, book.contains("nach § 80 BetrVG unaufgefordert") && book.contains("nach § 87 Abs. 1 Nr. 6 "
                + "BetrVG ausüben kann [5]."));
        assertEquals("§ 26 BDSG und Art. 6 DSGVO", BookRunExport.articles("§ 26 BDSG und Art. 6 DSGVO"));
        assertEquals("Art. 6 Abs. 1 lit. c der DSGVO und § 16 ArbZG", BookRunExport.articles("§ 6 Abs. 1 lit. c der "
                + "DSGVO und § 16 ArbZG"));
        assertEquals("nach § 26 Abs. 3 BDSG, Art. 9 DS-GVO", BookRunExport.articles("nach § 26 Abs. 3 BDSG, § 9 "
                + "DS-GVO"));

        // a sentence the check left marked as not covered is not printed; the section keeps it for the report
        assertFalse(book, book.contains("Return on Investment durch vermiedene Unfallkosten wird"));
        assertTrue(book, book.contains("### 3.1 Schulung und Akzeptanz\n\nBei der Anschaffung von Wearables müssen "
                + "Unternehmen hohe Investitionskosten für die Anschaffung und die Integration der Systeme "
                + "berücksichtigen [1]. Laut Sichere Arbeit können die anfänglichen Kosten langfristig durch die "
                + "Reduzierung von Arbeitsunfällen und krankheitsbedingten Ausfällen kompensiert werden [1].\n\n"));
        assertTrue(sections.get(4).getText().endsWith(ROI));
        assertEquals(1, sections.get(4).getMarks().size());

        // a section whose every cited sentence fell is no section of the book
        WrittenSection fallen = section("abschnitt-4-1", "Implementierung und Praxis", "Kosten-Nutzen-Analyse", ROI,
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, ROI,
                        "NICHT_GEDECKT", "", false)), cite(1, "sichere-arbeit"));
        String without = BookRunExport.markdown("", wearablesOpening(MISSION), Arrays.asList(sections.get(0), fallen),
                Collections.<BookRun.QuestionLine>emptyList(), wearablesBasket(), "de", BERLIN, "DE");
        assertFalse(without, without.contains("Implementierung und Praxis\n"));
        assertTrue(without, without.endsWith("## Offene Fragen\n\nDiese geplanten Abschnitte fehlen im Buch:\n\n"
                + "- „Kosten-Nutzen-Analyse“ im Kapitel „Implementierung und Praxis“: Keiner seiner Sätze ließ sich "
                + "an den zitierten Quellen belegen.\n\n"));

        // a sentence with another mark stays: only "not covered" is left out
        WrittenSection fact = section("abschnitt-4-2", "Implementierung und Praxis", "Schulung und Akzeptanz", ROI,
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.ALS_TATSACHE, ROI,
                        "GEDECKT", "", false)), cite(1, "sichere-arbeit"));
        assertEquals(ROI, BookRunExport.withoutUncovered(fact));
    }

    /**
     * A18 of the closing run (12.12.2026): the local writer named its sources in words and cited none by number, and
     * three sections without a single citation stood in the book; the cloud books opened sections with sentences
     * that cite nothing. Only evidence is content: a sentence without a citation is not printed, a section of which
     * nothing is left is missing from the book with that reason, and its questions say that the sources hold
     * statements the book could not back, as a gap, not "the text does not take them up".
     */
    @Test
    public void aSentenceWithoutACitationIsNotPrintedAndASectionLeftWithNothingIsAGap() throws Exception {
        List<WrittenSection> sections = wearablesSections();
        String opens = "Die Akzeptanz der Beschäftigten entscheidet über den Erfolg der Einführung.";
        WrittenSection first = sections.get(0);
        String text = opens + " " + first.getText();
        List<WrittenSection.Mark> marks = new ArrayList<WrittenSection.Mark>(first.getMarks());
        marks.add(new WrittenSection.Mark(WrittenSection.Mark.Kind.OHNE_BELEG, opens, "", "zitiert keine Passage",
                false));
        WrittenSection opened = section(first.getSectionId(), first.getChapterTitle(), first.getTitle(), text, marks,
                first.getCitations().values().toArray(new WrittenSection.Citation[0]));
        assertEquals(first.getText().trim(), BookRunExport.withoutUncovered(opened));

        String named = "Kabel müssen für den Strom ausgelegt sein, so Solaranbieter-Vergleich.";
        String alsoNamed = "Laut balkonkraftwerk.blog reicht ein Querschnitt von 1,5 Quadratmillimetern.";
        WrittenSection cables = section("abschnitt-4-1", "Implementierung und Praxis", "Kosten-Nutzen-Analyse",
                named + "\n\n" + alsoNamed, Arrays.asList(
                        new WrittenSection.Mark(WrittenSection.Mark.Kind.OHNE_BELEG, named, "", "", false),
                        new WrittenSection.Mark(WrittenSection.Mark.Kind.OHNE_BELEG, alsoNamed, "", "", false)));
        BookRun.QuestionLine treated = new BookRun.QuestionLine(new BookRun.Question("F032", "Wie lässt sich der "
                + "Return on Investment durch vermiedene Unfallkosten berechnen?", BookRun.Question.Origin.PFLICHT,
                "thema-4-1", null), BookRun.QuestionLine.State.OFFEN, "", "Abschnitt geschrieben, aber ohne eine "
                + "Quellenangabe, also kein Satz davon im Buch", 6, 2, 0, 0, "", true);
        String book = BookRunExport.markdown("", wearablesOpening(MISSION), Arrays.asList(opened, cables),
                Collections.singletonList(treated), wearablesBasket(), "de", BERLIN, "DE");

        assertFalse(book, book.contains(opens));
        assertTrue(book, book.contains("### 1.1 " + first.getTitle() + "\n\n"));
        assertFalse(book, book.contains("Solaranbieter-Vergleich") || book.contains("Quadratmillimetern"));
        assertTrue(book, book.contains("- Wie lässt sich der Return on Investment durch vermiedene Unfallkosten "
                + "berechnen? Die Quellen enthalten dazu Angaben; der Abschnitt dazu ließ sich aber nicht mit "
                + "Quellenangaben schreiben und fehlt deshalb im Buch.\n"));
        assertFalse(book, book.contains("greift sie aber nicht auf"));
        assertTrue(book, book.endsWith("Diese geplanten Abschnitte fehlen im Buch:\n\n"
                + "- „Kosten-Nutzen-Analyse“ im Kapitel „Implementierung und Praxis“: Sein Text nannte zu keinem Satz "
                + "eine Quelle, und ohne Quellenangabe druckt das Buch keinen Satz.\n\n"));

        // a cited sentence that points back at one without a citation goes with it: the section is emptied for want
        // of citations, not for an uncovered sentence (the review of 12.12.2026)
        String pointing = "Dies gilt auch für Steckverbinder [1].";
        WrittenSection emptied = section("abschnitt-4-1", "Implementierung und Praxis", "Kosten-Nutzen-Analyse",
                named + " " + pointing, Collections.singletonList(new WrittenSection.Mark(
                        WrittenSection.Mark.Kind.OHNE_BELEG, named, "", "", false)),
                first.getCitations().values().iterator().next());
        assertEquals("", BookRunExport.withoutUncovered(emptied));
        assertFalse(BookRunExport.uncitedOnly(emptied));
        assertTrue(BookRunExport.emptiedByUncited(emptied));
        assertFalse("not with nothing printed", BookRunExport.emptiedByUncited(opened));
        assertTrue(BookRunExport.missing(Collections.singletonList(emptied), true).contains("Seine Sätze ohne "
                + "Quellenangabe druckt das Buch nicht, und die übrigen verwiesen auf sie zurück."));
        WrittenSection uncoveredToo = section("abschnitt-4-1", "Implementierung und Praxis", "Kosten-Nutzen-Analyse",
                named + " " + pointing, Arrays.asList(new WrittenSection.Mark(WrittenSection.Mark.Kind.OHNE_BELEG,
                        named, "", "", false), new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT,
                        pointing, "NICHT_GEDECKT", "", false)), first.getCitations().values().iterator().next());
        assertFalse("an uncovered sentence keeps its own reason", BookRunExport.emptiedByUncited(uncoveredToo));

        // a short sentence left out that is also the end of an earlier one is cut where it stands as a sentence
        String rule = "Die Anmeldung ist Pflicht.";
        String cited = "Seit 2024 gilt: Die Anmeldung ist Pflicht. [1] Weitere Geräte brauchen keine Genehmigung "
                + "[1].";
        WrittenSection tail = section("abschnitt-4-1", "Implementierung und Praxis", "Kosten-Nutzen-Analyse",
                cited + " " + rule, Collections.singletonList(new WrittenSection.Mark(
                        WrittenSection.Mark.Kind.OHNE_BELEG, rule, "", "", false)),
                first.getCitations().values().iterator().next());
        assertEquals(cited, BookRunExport.withoutUncovered(tail));
        assertEquals(-1, BookRunExport.sentenceAt("Seit 2024 gilt: Die Anmeldung ist Pflicht [1].", rule));

        // a question whose section prints other sentences, none on its passages, keeps the plain sentence
        BookRun.QuestionLine notTakenUp = line("F032", "Wie lässt sich der Return on Investment durch vermiedene "
                + "Unfallkosten berechnen?", "thema-4-1", BookRun.QuestionLine.State.OFFEN, "Abschnitt zitiert "
                + "keinen direkten Beleg der Frage", 6, 2, 0);
        assertEquals("Die Quellen enthalten dazu Angaben, der Text des Buchs greift sie aber nicht auf.",
                BookRunExport.standing(notTakenUp, true));
    }

    /**
     * The two sentences are those of the book or1, section 1.1; that the sentence check left the first one marked is
     * the test's.
     */
    @Test
    public void aSentenceThatPointsBackAtAnUnprintedOneGoesWithIt() {
        String warns = "Es ist jedoch darauf hinzuweisen, dass das Bundesamt für Sicherheit in der "
                + "Informationstechnik warnt, dass Angriffe auf die Sensorik oder das Übertragungsmedium zu "
                + "Fehleinschätzungen des Gesundheitszustandes führen können [1].";
        String this1 = "Dies könnte beispielsweise dazu führen, dass Nutzer aufgrund falsch dargestellter Blutdruck- "
                + "oder Blutzuckerwerte eine gefährliche Selbstmedikation einleiten [1].";
        String before = "Wearables erfassen Vitalwerte wie den Puls [1].";
        String after = "Zudem ermöglichen diese Geräte die Messung der Luftqualität [1].";
        List<WrittenSection.Mark> marks = Collections.singletonList(new WrittenSection.Mark(
                WrittenSection.Mark.Kind.NICHT_GEDECKT, warns, "NICHT_GEDECKT", "", false));

        WrittenSection section = section("abschnitt-1-1", "Technologien und Sensortypen", "Biometrische Sensoren",
                before + " " + warns + " " + this1 + " " + after, marks, cite(1, "bsi"));
        assertEquals("\"Dies\" would be said of the pulse", before + " " + after,
                BookRunExport.withoutUncovered(section));

        // only what points back goes, and only in the same paragraph
        WrittenSection plain = section("abschnitt-1-1", "Technologien und Sensortypen", "Biometrische Sensoren",
                before + " " + warns + " " + after + "\n\n" + this1, marks, cite(1, "bsi"));
        assertEquals(before + " " + after + "\n\n" + this1, BookRunExport.withoutUncovered(plain));
        // a second sentence (the test's own) that points back at the first one that did goes as well
        String there = "Dabei bleibt der Angriff für die Nutzer unsichtbar [1].";
        WrittenSection chain = section("abschnitt-1-1", "Technologien und Sensortypen", "Biometrische Sensoren",
                warns + " " + this1 + " " + there + " " + after, marks, cite(1, "bsi"));
        assertEquals(after, BookRunExport.withoutUncovered(chain));
        // where it ends its paragraph, the sentence that opens the next one and points back goes with it
        WrittenSection ending = section("abschnitt-1-1", "Technologien und Sensortypen", "Biometrische Sensoren",
                before + " " + warns + "\n\n" + this1 + " " + after, marks, cite(1, "bsi"));
        assertEquals(before + "\n\n" + after, BookRunExport.withoutUncovered(ending));
    }

    /**
     * A sentence can point back from behind a speaker formula, which is how the writer is asked to open a sentence
     * of a maker's source, or with "Dadurch" or "Hierbei". The repeats were already taken out by that reading
     * ({@link BookDuplicates#pointsBack}); the export read only the opening word, kept the sentence and so let it
     * point at a sentence the book does not print. The sentences are made up (the review of 61126366).
     */
    @Test
    public void aSentenceThatPointsBackFromBehindASpeakerGoesWithTheUnprintedOneToo() {
        String weighs = "Die Weste wiegt 1,2 Kilogramm [2].";
        String releases = "Der Sensor löst den Airbag innerhalb von 80 Millisekunden aus [3].";
        List<WrittenSection.Mark> marks = Collections.singletonList(new WrittenSection.Mark(
                WrittenSection.Mark.Kind.NICHT_GEDECKT, releases, "NICHT_GEDECKT", "", false));
        for (String pointing : new String[]{
                "Nach Angaben des Herstellers ermöglicht dies eine Auslösung, bevor der Körper aufschlägt [4].",
                "Dadurch kann der Airbag ausgelöst werden, bevor der Körper aufschlägt [4].",
                "Hierbei werden die Daten nur lokal auf dem Gerät gespeichert [4].",
                "Der Arbeitgeber muss dabei den Betriebsrat beteiligen [4]."}) {
            assertTrue(pointing, BookDuplicates.pointsBack(pointing));
            WrittenSection section = section("abschnitt-1-1", "Technologien und Sensortypen", "Schutzwesten",
                    weighs + " " + releases + " " + pointing, marks, cite(2, "hersteller"), cite(3, "hersteller"),
                    cite(4, "hersteller"));
            assertEquals("\"dies\" would be said of the weight: " + pointing, weighs,
                    BookRunExport.withoutUncovered(section));
            // at the head of a paragraph it would point at nothing
            WrittenSection head = section("abschnitt-1-1", "Technologien und Sensortypen", "Schutzwesten",
                    releases + " " + pointing + "\n\n" + weighs, marks, cite(2, "hersteller"),
                    cite(3, "hersteller"), cite(4, "hersteller"));
            assertEquals(pointing, weighs, BookRunExport.withoutUncovered(head));
        }
        // a sentence that points at nothing before it stays
        String plain = "Nach Angaben des Herstellers hält der Akku der Weste acht Stunden [4].";
        WrittenSection stays = section("abschnitt-1-1", "Technologien und Sensortypen", "Schutzwesten",
                weighs + " " + releases + " " + plain, marks, cite(2, "hersteller"), cite(3, "hersteller"),
                cite(4, "hersteller"));
        assertEquals(weighs + " " + plain, BookRunExport.withoutUncovered(stays));
    }

    // -------------------------------------------------------------------------------------------- the frame

    /**
     * The book of 10.12.2026 opened with the mission as it was typed ("Der Auftrag lautete: „Erstelle das Konzept für
     * ein … Praxisbuch „Wearables auf Baustellen …“ …“") and every chapter with a line that said the contents list
     * again ("Dieses Kapitel behandelt in 4 Abschnitten: …"). Neither is printed; the frame keeps the run's figures
     * and says once which cited source comes from another legal space. The Austrian source [1] stands there because
     * a sentence of 3.1 cites it with a present "müssen" ({@link BookRunExport#STATES_NORM} counts every one).
     */
    @Test
    public void theBookSaysWhatItIsWithoutTheMissionAndWithoutALineUnderEachChapter() throws Exception {
        String book = wearablesBook();

        assertTrue(book, book.startsWith("# Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz\n\n"
                + "Dieses Buch zitiert 5 Quellen. Gelesen wurden dafür Passagen aus 6 Quellen. Stand der "
                + "Auswertung: 09.12.2026. Die Ziffern in eckigen Klammern nennen die Quelle einer Aussage; das "
                + "Verzeichnis steht unter „Quellen“. Die Quelle [1] bezieht sich auf Österreich; was sie zu "
                + "Pflichten und Grenzwerten sagt, gilt dort. Was das Buch nicht beantwortet, steht am Ende unter "
                + "„Offene Fragen“.\n\n"
                + "## Inhalt\n\n"
                + "- 1 Technologien und Sensortypen\n  - 1.1 Umweltsensorik in Wearables\n"
                // "Mitbestimmung des Betriebsrats" is one sentence: it stands under 2.1 (BookRunExport#folded)
                + "- 2 Recht, Datenschutz und Betriebsrat\n  - 2.1 Rechtlicher Rahmen in Deutschland\n"
                + "- 3 Implementierung und Praxis\n  - 3.1 Schulung und Akzeptanz\n\n"
                + "## 1 Technologien und Sensortypen\n\n"
                + "### 1.1 Umweltsensorik in Wearables\n\n"
                + "Zudem ermöglichen diese Geräte die Messung der Luftqualität, wobei sie Parameter wie die "
                + "Luftfeuchtigkeit, den CO2-Gehalt oder Schadstoffkonzentrationen erfassen [1]. Nach Angaben von "
                + "Android gibt ein Sensor für die relative Luftfeuchtigkeit den Wert der Umgebung in Prozent zurück "
                + "[2].\n\n"
                + "Zusätzlich zu den Problemen bei der Messung selbst müssen auch die Genauigkeit der Daten und die "
                + "Systemstabilität betrachtet werden. Nach Angaben von CompDocs sind Consumer-Smartwatches nicht "
                + "für die medizinische Diagnostik zugelassen [3]. Zudem warnt CompDocs davor, dass Fehlalarme zu "
                + "einer Alarm-Müdigkeit führen können [3].\n\n"
                + "## 2 Recht, Datenschutz und Betriebsrat\n\n"
                + "### 2.1 Rechtlicher Rahmen in Deutschland\n\n"));
        for (String gone : new String[]{"Der Auftrag lautete", "Schreibe ein Praxisbuch", "Dieses Kapitel behandelt"}) {
            assertFalse(gone + "\n" + book, book.contains(gone));
        }

        // what the run has no figure for is not said
        BookRun.Opening bare = wearablesOpening(null);
        String plain = BookRunExport.markdown("Wearables", bare, Collections.singletonList(wearablesSections().get(1)),
                Collections.<BookRun.QuestionLine>emptyList(), null, "de", BERLIN, "DE");
        assertTrue(plain, plain.startsWith("# Wearables\n\nDieses Buch zitiert 1 Quelle. Gelesen wurden dafür "
                + "Passagen aus 6 Quellen. Stand der Auswertung: 09.12.2026. Die Ziffern in eckigen Klammern nennen die "
                + "Quelle einer Aussage; das Verzeichnis steht unter „Quellen“.\n\n## Inhalt\n\n"));
        assertFalse("no open questions, no pointer to them", plain.contains("Offene Fragen"));
        assertFalse("the one cited source is German: nothing to say on legal spaces", plain.contains("bezieht sich "
                + "auf"));
        assertTrue("without a basket the profile's address stands in the list", plain.contains("[1] o. J. <"
                + BETRIEBSRAT + ">\n\n"));

        // the labels of an English book
        String english = BookRunExport.markdown("Wearables", wearablesOpening("Write a handbook on wearables."),
                wearablesSections(), wearablesQuestions(), wearablesBasket(), "en", BERLIN, "DE");
        assertTrue(english, english.startsWith("# Wearables\n\nThis book cites 5 sources. Passages of 6 sources "
                + "were read for it. The sources were evaluated on 2026-12-09. The numbers in square "
                + "brackets name the source of a statement; the list stands under \"Sources\". Source [1] relates to "
                + "Austria; what it says on duties and limit values holds there. What the book does not answer stands "
                + "at the end under \"Open questions\".\n\n## Contents\n\n"));
        assertFalse(english, english.contains("The mission was") || english.contains("Write a handbook"));
        assertTrue(english, english.contains("\n## 1 Technologien und Sensortypen\n\n### 1.1 Umweltsensorik in "
                + "Wearables\n\n"));
        assertTrue("a German rule of style is not applied to an English book", english.contains("des Herstellers "
                + "Android"));
        assertTrue(english, english.contains("## Sources\n\nSources evaluated on 2026-12-09.\n\n[1] Wearables "
                + "Steigerung der Arbeitssicherheit. Sichere Arbeit. 2025 (Austria). <"));
        assertTrue(english, english.contains("On chapter 1 \"Technologien und Sensortypen\":\n\n- Welche technischen "
                + "Grenzen haben mobile Sensoren bei der Detektion von Schadstoffen? The sources only give pointers "
                + "on it, no statement to rely on.\n"));
    }

    /**
     * The sentence on the cited sources of another legal space. In the book of 10.12.2026 source [2], an Austrian
     * magazine, carried 61 of the markers (20 %), and only the list of sources said where it comes from. The profiles
     * are the test's: the kinds and legal spaces the report of that run counts.
     */
    @Test
    public void theFrameSaysOnceWhichCitedSourcesComeFromAnotherLegalSpace() throws Exception {
        Map<String, SourceRating> profiles = profiles(
                rating("eu-osha", "https://healthy-workplaces.osha.europa.eu/x.pdf", "BEHOERDE_UNFALLVERSICHERUNG",
                        "EU", "NEIN", "EU-OSHA", "2023"),
                rating("sichere-arbeit", SICHERE_ARBEIT, "FACHPRESSE", "AT", "NEIN", "Sichere Arbeit", "2025"),
                rating("dguv", "https://forum.dguv.de/ausgabe-9-2020/einsatz-von-wearables-im-arbeitsschutz/",
                        "BEHOERDE_UNFALLVERSICHERUNG", "DE", "NEIN", "Deutsche Gesetzliche Unfallversicherung (DGUV)",
                        "2020"),
                rating("linkedin", LINKEDIN, "SONSTIGE", "OHNE", "UNKLAR", "Matt Vanture (via LinkedIn)", ""),
                rating("gpa", "https://arbeitundtechnik.gpa.at/beschlagwortet/wearables/", "VERBAND", "AT", "JA",
                        "GPA", ""),
                rating("ak", "https://www.arbeiterkammer.example/wearables", "VERBAND", "AT", "JA",
                        "Arbeiterkammer", ""),
                rating("suva", "https://www.suva.example/wearables", "BEHOERDE_UNFALLVERSICHERUNG", "CH", "NEIN",
                        "Suva", ""),
                rating("niosh", "https://www.niosh.example/wearables", "BEHOERDE_UNFALLVERSICHERUNG", "ANDERE",
                        "NEIN", "NIOSH", ""));
        Map<String, Integer> numbers = new LinkedHashMap<String, Integer>();
        numbers.put("eu-osha", 1);
        numbers.put("sichere-arbeit", 2);
        numbers.put("dguv", 3);
        numbers.put("linkedin", 13);
        numbers.put("ohne-profil", 14);

        assertEquals("the book's own country, the EU, no legal space and no profile say nothing",
                "Die Quelle [2] bezieht sich auf Österreich; was sie zu Pflichten und Grenzwerten sagt, gilt dort.",
                BookRunExport.elsewhere(numbers, profiles, "DE", true));
        assertEquals("Source [2] relates to Austria; what it says on duties and limit values holds there.",
                BookRunExport.elsewhere(numbers, profiles, "de", false));
        assertEquals("a book for Austria: the German source is the one from elsewhere",
                "Die Quelle [3] bezieht sich auf Deutschland; was sie zu Pflichten und Grenzwerten sagt, gilt dort.",
                BookRunExport.elsewhere(numbers, profiles, "AT", true));

        numbers.put("gpa", 7);
        assertEquals("Die Quellen [2] und [7] beziehen sich auf Österreich; was sie zu Pflichten und Grenzwerten "
                + "sagen, gilt dort.", BookRunExport.elsewhere(numbers, profiles, "DE", true));
        assertEquals("Sources [2] and [7] relate to Austria; what they say on duties and limit values holds there.",
                BookRunExport.elsewhere(numbers, profiles, "DE", false));
        numbers.put("suva", 9);
        numbers.put("niosh", 11);
        assertEquals("Die Quellen [2] und [7] beziehen sich auf Österreich, die Quelle [9] bezieht sich auf die "
                + "Schweiz, die Quelle [11] bezieht sich auf einen anderen Rechtsraum; was sie zu Pflichten und "
                + "Grenzwerten sagen, gilt jeweils dort.", BookRunExport.elsewhere(numbers, profiles, "DE", true));
        assertEquals("Sources [2] and [7] relate to Austria, source [9] relates to Switzerland, source [11] relates "
                + "to another legal space; what they say on duties and limit values holds there in each case.",
                BookRunExport.elsewhere(numbers, profiles, "DE", false));
        assertEquals("a book for Switzerland", "Die Quelle [3] bezieht sich auf Deutschland, die Quellen [2] und [7] "
                + "beziehen sich auf Österreich, die Quelle [11] bezieht sich auf einen anderen Rechtsraum; was sie "
                + "zu Pflichten und Grenzwerten sagen, gilt jeweils dort.", BookRunExport.elsewhere(numbers, profiles, "CH", true));
        numbers.put("ak", 12);
        assertTrue(BookRunExport.elsewhere(numbers, profiles, "DE", true).startsWith("Die Quellen [2], [7] und [12] "
                + "beziehen sich auf Österreich, die Quelle [9] bezieht sich auf die Schweiz, "));

        assertEquals("", BookRunExport.elsewhere(Collections.<String, Integer>emptyMap(), profiles, "DE", true));
        assertEquals("", BookRunExport.elsewhere(numbers, null, "DE", true));
    }

    /**
     * The Hanse book of 11.12.2026 sent four sources abroad ("beziehen sich auf einen anderen Rechtsraum; was sie zu
     * Pflichten und Grenzwerten sagen, gilt dort") that it cited only with history. A sentence states a rule when it
     * says a duty, a leave, a ban or a limit that holds now, or names a paragraph of a law.
     */
    @Test
    public void aSentenceStatesARuleWhenItSaysADutyOrALimitThatHoldsNow() {
        for (String rule : new String[]{
                "Bei der Anschaffung müssen Unternehmen die Kosten der Integration berücksichtigen [1].",
                "Der Arbeitgeber darf die Daten nur für diesen Zweck verwenden [1].",
                "Ein Mietvertrag muß die Anlage nicht erwähnen [2].",
                "Die Anlage ist beim Netzbetreiber nicht mehr anmeldepflichtig [2].",
                "Das Tragen von Ortungsgeräten ist ohne Einwilligung des Betriebsrats untersagt [3].",
                "Nach der Verordnung sind Geräte bis 800 Watt erlaubt [2].",
                "Der Arbeitgeber hat den Betriebsrat rechtzeitig zu unterrichten [5].",
                "Der Betreiber hat die Anlage dem Netzbetreiber anzumelden, bevor er sie anschließt [4].",
                "Für Wechselrichter gilt eine Meldepflicht im Marktstammdatenregister [2].",
                "Der Grenzwert für Lärm liegt bei 85 dB(A) [1].",
                "Der zulässige Höchstwert beträgt 800 Watt [2].",
                "Die Verarbeitung richtet sich nach § 26 BDSG [4].",
                "Er muss nach Art. 6 Abs. 1 DSGVO eine Rechtsgrundlage haben [4].",
                "Nach § 3 ASchG sind Gefahren zu ermitteln [2].",
                "Employers must inform the works council [1].",
                "Such devices are not permitted on site [1].",
                // the review of B3: the usual forms of a duty, a leave or a limit
                "Die Anlage ist vor der Inbetriebnahme beim Netzbetreiber anzumelden [7].",
                "Für Anlagen bis 800 Watt ist keine Genehmigung erforderlich [7].",
                "Die Verarbeitung ist nur mit Einwilligung gestattet [3].",
                "Eine Anmeldung im Marktstammdatenregister ist Pflicht [2].",
                "Für Arbeitgeber besteht die Pflicht, eine Gefährdungsbeurteilung zu erstellen [2].",
                "Für Betreiber gelten Pflichten zur Dokumentation [2].",
                "Es besteht eine gesetzliche Verpflichtung zur Unterweisung [2].",
                "Die Kennzeichnungspflicht gilt seit Januar 2025 [2].",
                "Der Betreiber hat die Anlage gegen Herabfallen zu sichern [2].",
                "Erlaubt sind Steckersolargeräte bis 800 Watt [7].",
                "Verboten ist hingegen die heimliche Ortung der Beschäftigten [2].",
                "Das ArbeitnehmerInnenschutzgesetz verpflichtet Arbeitgeber, Gefahren zu ermitteln [2].",
                "Der Notausgang hat jederzeit frei zugänglich zu sein [2].",
                "Der Arbeitgeber hat die Beschäftigten zu unterweisen (etwa bei neuen Geräten) [2].",
                "Betroffene haben das Recht, die Arbeitsleistung zu verweigern [2].",
                "Das ASchG schreibt eine Unterweisung vor [2].",
                "Antragsteller müssen mindestens fünf Jahre in Österreich gelebt haben [2].",
                "Der Expositionsgrenzwert liegt bei 85 dB(A) [1].",
                "Kontrollmaßnahmen bedürfen nach § 96 Abs. 1 Z 3 ArbVG der Zustimmung des Betriebsrates [2].",
                "Gesundheitsdaten gelten nach Art. 5 lit. c DSG als besonders schützenswert [9].",
                "Die Verarbeitung stützt sich auf Art. 6 Abs. 1 lit. f DSGVO [4].",
                "Nach Artikel 9 DSGVO ist das verboten [4].",
                "Employers are legally required to carry out a risk assessment [11].",
                "Employers are obliged to provide protective equipment [11].",
                "The occupational exposure limit for noise is 85 dB(A) [11].",
                "Workers are not allowed to remove the device [11]."}) {
            assertTrue(rule, BookRunExport.STATES_NORM.matcher(rule).find());
        }
        for (String none : new String[]{
                // the Hanse book: the statutes of the time, the history of a league, a peak
                "Die Kaufleute mussten sich an die Beschlüsse des Hansetags halten [23].",
                "Die Statuten der Bergenfahrer verboten den Kaufleuten die Heirat mit Einheimischen [27].",
                "Ein Stapelrecht zwang durchreisende Händler, ihre Waren anzubieten [37].",
                "Lübeck hat zu den wichtigsten Städten der Hanse gehört [49].",
                "Die Hanse erreichte im 14. Jahrhundert ihren Höchstwert an Mitgliedsstädten [23].",
                "Die Städte durften eigene Münzen prägen [27].",
                "Das Verlassen dieser Zonen oder das Betreten gefährlicher Gebiete löst eine Warnung aus [1].",
                "Die Hanse hat den Handel im Ostseeraum über Jahrhunderte geprägt [49].",
                "Der Hansetag in Lübeck beschloss 1418 eine neue Ordnung [23].",
                "Die Hanse verpflichtete ihre Mitglieder zur Treue [23].",
                "Die Städte hatten sich verpflichtet, Schiffe zu stellen [23].",
                "Verboten war der Handel mit den Feinden des Bundes [23].",
                // a comma ends the predicative; "have to" is commentary as often as a duty
                "Es ist wichtig, die Anlage regelmäßig zu prüfen [3].",
                "Historians have to rely on later copies of the statutes [11]."}) {
            assertFalse(none, BookRunExport.STATES_NORM.matcher(none).find());
        }
    }

    /** Only the sources of another legal space that the book cites with a rule are sent there. */
    @Test
    public void aSourceOfAnotherLegalSpaceIsSentThereOnlyWhenTheBookCitesItWithARule() throws Exception {
        Map<String, SourceRating> profiles = profiles(
                rating("sichere-arbeit", SICHERE_ARBEIT, "FACHPRESSE", "AT", "NEIN", "Sichere Arbeit", "2025"),
                rating("gpa", "https://www.gpa.at/themen/arbeit", "VERBAND", "AT", "NEIN", "GPA", "2024"),
                rating("niosh", "https://www.cdc.gov/niosh/topics", "BEHOERDE_UNFALLVERSICHERUNG", "ANDERE", "NEIN",
                        "NIOSH", "2024"));
        Map<String, Integer> numbers = new LinkedHashMap<String, Integer>();
        numbers.put("sichere-arbeit", 2);
        numbers.put("gpa", 7);
        numbers.put("niosh", 11);

        assertEquals("Die Quelle [7] bezieht sich auf Österreich; was sie zu Pflichten und Grenzwerten sagt, gilt "
                + "dort.", BookRunExport.elsewhere(numbers, profiles, new HashSet<Integer>(Arrays.asList(7, 1)),
                "DE", true));
        assertEquals("no source states a rule", "", BookRunExport.elsewhere(numbers, profiles,
                Collections.<Integer>emptySet(), "DE", true));
        assertEquals("all state one: as before", BookRunExport.elsewhere(numbers, profiles, "DE", true),
                BookRunExport.elsewhere(numbers, profiles, new HashSet<Integer>(numbers.values()), "DE", true));
    }

    /**
     * The book of 10.12.2026 cited its Austrian source [2] with a warning of a device: no line on Austria. Had the
     * sentence said a duty, or had the sentence check marked it as a rule of another legal space without its place,
     * the line stands.
     */
    @Test
    public void theLineOnAnotherLegalSpaceStandsWhenTheSourceStatesARuleThere() throws Exception {
        String frame = "Die Quelle [2] bezieht sich auf Österreich; was sie zu Pflichten und Grenzwerten sagt, gilt "
                + "dort.";
        assertFalse(secondBook(Collections.<BookRun.QuestionLine>emptyList(), "de").getMarkdown().contains(frame));

        String duty = "Arbeitgeber müssen Beschäftigte vor dem Betreten solcher Zonen unterweisen [1].";
        String withDuty = secondBook(Collections.<BookRun.QuestionLine>emptyList(), "de", duty, null).getMarkdown();
        assertTrue(withDuty, withDuty.contains("steht unter „Quellen“. " + frame + "\n\n## Inhalt"));
        assertTrue(withDuty, withDuty.contains(duty.replace("[1]", "[2]")));

        String marked = "Für solche Zonen gibt es eigene Regeln der Unfallversicherung [1].";
        String withMark = secondBook(Collections.<BookRun.QuestionLine>emptyList(), "de", marked,
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.RECHTSRAUM_OFFEN, marked,
                        "GEDECKT", "Regel eines anderen Rechtsraums ohne Ort", false))).getMarkdown();
        assertTrue(withMark, withMark.contains(frame));
        // a mark on a sentence the book does not print keeps nothing
        String gone = secondBook(Collections.<BookRun.QuestionLine>emptyList(), "de", ZONES,
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.RECHTSRAUM_OFFEN,
                        "Ein Satz, der nicht im Buch steht [1].", "GEDECKT", "", false))).getMarkdown();
        assertFalse(gone, gone.contains(frame));
    }

    // ------------------------------------------------------------------- the book of 10.12.2026 (or2)

    private static final String LINKEDIN = "https://de.linkedin.com/posts/matt-vanture_iot-isnt-just-a-flashy-"
            + "upgradeits-quietly-activity-7355918769795256320-NzzN?tl=de";
    private static final String BAUMEISTER = "https://www.baumeister.de/sicherheit-auf-der-baustelle-"
            + "arbeitssicherheit/";
    private static final String BSI = "https://www.bsi.bund.de/SharedDocs/Downloads/DE/BSI/DigitaleGesellschaft/"
            + "SiWamed_Abschlussbericht.pdf?__blob=publicationFile&v=4";

    /** Section 1.1: a figure of an authority. */
    private static final String SALES = "Im Bereich der Gesundheitsüberwachung zeigt sich ein deutlicher "
            + "Wachstumstrend bei Funktionen wie der Bestimmung des Blutsauerstoffgehalts, dessen Verkaufszahlen "
            + "sich im Jahr 2021 im Vergleich zum Vorjahr nahezu verdoppelt haben (+99 Prozent) [1].";
    /** Section 2.1: a sentence of the Austrian magazine, then the figure of another magazine. */
    private static final String ZONES = "Das Verlassen dieser Zonen oder das Betreten gefährlicher Gebiete löst eine "
            + "entsprechende Warnung aus [1].";
    private static final String CANADA = "Die praktische Wirksamkeit solcher Maßnahmen lässt sich an einem Beispiel "
            + "aus Kanada zeigen, wo der Einsatz von Geofencing und smarten Helmen die Unfallquote bei Sturzunfällen "
            + "um 40 % senkte [2].";
    /** Section 2.2: the figure of a post on a network. */
    private static final String SINGAPORE = "In Singapur führte die Einführung intelligenter Geräte dazu, dass "
            + "Beinahe-Unfälle innerhalb von drei Monaten um 41 % reduziert wurden [1].";

    /**
     * Four sentences of the book of 10.12.2026 with its sources [2], [4], [8] and [13] (here [2], [1], [3] and [4],
     * in the order these sections cite them), and five of its questions with the sources its report counts for them:
     * F003 four, F019 two, F012, F013 and F031 one each. The kinds and legal spaces of the sources are those the
     * report counts; the run's own profiles are not in its folder.
     */
    private BookRunExport.Book secondBook(List<BookRun.QuestionLine> lines, String language) throws Exception {
        return secondBook(lines, language, ZONES, null);
    }

    /**
     * @param zones the sentence of the Austrian source [2] in section 2.1 (here cited as [1] of its section)
     * @param marks the marks of section 2.1
     */
    private BookRunExport.Book secondBook(List<BookRun.QuestionLine> lines, String language, String zones,
                                          List<WrittenSection.Mark> marks) throws Exception {
        SourceBasket basket = new SourceBasket(Arrays.asList(
                new SourceBasket.SourceRef("bsi", BSI, "Sicherheit von Wearables mit medizinischen "
                        + "Teilfunktionalitäte (SiWamed)", "r1"),
                new SourceBasket.SourceRef("sichere-arbeit", SICHERE_ARBEIT, "Wearables Steigerung der "
                        + "Arbeitssicherheit | Sichere Arbeit", "r1"),
                new SourceBasket.SourceRef("baumeister", BAUMEISTER, "Sicherheit auf der Baustelle 4.0: Wie digitale "
                        + "Tools die Arbeitssicherheit revolutionieren", "r1"),
                new SourceBasket.SourceRef("linkedin", LINKEDIN, "Wie IoT Baustellen mit intelligenten Wearables und "
                        + "Cloud-Plattformen transformiert", "r1")));
        List<BookRun.BasketPassage> passages = new ArrayList<BookRun.BasketPassage>();
        for (SourceBasket.SourceRef ref : basket.getSources()) {
            passages.add(new BookRun.BasketPassage(ref.getSourceId() + "#1", ref, "", "", "Text"));
        }
        Map<String, SourceRating> profiles = profiles(
                rating("bsi", BSI, "BEHOERDE_UNFALLVERSICHERUNG", "DE", "NEIN", "Bundesamt für Sicherheit in der "
                        + "Informationstechnik (BSI)", "2023-11-30"),
                rating("sichere-arbeit", SICHERE_ARBEIT, "FACHPRESSE", "AT", "NEIN", "Sichere Arbeit", "2025"),
                rating("baumeister", BAUMEISTER, "FACHPRESSE", "DE", "NEIN", "", "2025-01-20"),
                rating("linkedin", LINKEDIN, "SONSTIGE", "OHNE", "UNKLAR", "Matt Vanture (via LinkedIn)", ""));
        List<BookRun.Group> groups = Arrays.asList(
                group("thema-1-1", "Sensorische Grundlagen", "kapitel-1", "Technologien und Sensortypen"),
                group("thema-2-1", "Physische Gefährdungen", "kapitel-2", "Arbeitsschutz-Gefährdungen und praktische "
                        + "Wirksamkeit"),
                group("thema-2-2", "Biometrische Überwachung", "kapitel-2", "Arbeitsschutz-Gefährdungen und "
                        + "praktische Wirksamkeit"));
        List<WrittenSection> sections = Arrays.asList(
                section("abschnitt-1-1", "Technologien und Sensortypen", "Sensorische Grundlagen", SALES, null,
                        cite(1, "bsi")),
                section("abschnitt-2-1", "Arbeitsschutz-Gefährdungen und praktische Wirksamkeit", "Physische "
                        + "Gefährdungen", zones + " " + CANADA, marks, cite(1, "sichere-arbeit"),
                        cite(2, "baumeister")),
                section("abschnitt-2-2", "Arbeitsschutz-Gefährdungen und praktische Wirksamkeit", "Biometrische "
                        + "Überwachung", SINGAPORE, null, cite(1, "linkedin")));
        return BookRunExport.book("", opening(MISSION, passages, profiles, groups), sections, lines, basket, language,
                BERLIN, "DE");
    }

    /**
     * A site with an authority's name on a {@code .com} that the list of known domains does not name stands at most in
     * the second tier (SourceTiers#cappedHostOf): its percentage says whose figure it is. The same sentence from an
     * authority's own domain stays as it is.
     */
    @Test
    public void aPercentageOfAnAuthorityOnABuyableUnlistedDomainIsLabelled() throws Exception {
        String sentence = "Ein Balkonkraftwerk senkt die Stromrechnung eines Haushalts um bis zu 20 % [1].";
        String capped = figureBook("https://www.bundesstelle-verbraucherschutz.com/balkonkraftwerk", sentence);
        assertTrue(capped, capped.contains("um bis zu 20 % (Angabe von "));
        String own = figureBook("https://www.verbraucherzentrale.de/balkonkraftwerk", sentence);
        assertTrue(own, own.contains("um bis zu 20 % [1]."));
        assertFalse(own, own.contains("Angabe von"));
    }

    private BookRunExport.Book figureBookOf(String url, String sentence) throws Exception {
        SourceBasket basket = new SourceBasket(Collections.singletonList(
                new SourceBasket.SourceRef("amt", url, "Balkonkraftwerke", "r1")));
        List<BookRun.BasketPassage> passages = Collections.singletonList(
                new BookRun.BasketPassage("amt#1", basket.getSources().get(0), "", "", "Text"));
        Map<String, SourceRating> profiles = profiles(rating("amt", url, "BEHOERDE_UNFALLVERSICHERUNG", "DE", "NEIN",
                "Bundesstelle Verbraucherschutz", "2025"));
        List<BookRun.Group> groups = Collections.singletonList(
                group("thema-1-1", "Ersparnis", "kapitel-1", "Kosten"));
        List<WrittenSection> sections = Collections.singletonList(
                section("abschnitt-1-1", "Kosten", "Ersparnis", sentence, null, cite(1, "amt")));
        return BookRunExport.book("", opening(MISSION, passages, profiles, groups), sections,
                Collections.<BookRun.QuestionLine>emptyList(), basket, "de", BERLIN, "DE");
    }

    private String figureBook(String url, String sentence) throws Exception {
        return figureBookOf(url, sentence).getMarkdown();
    }

    private static List<BookRun.QuestionLine> secondBookQuestions() {
        return Arrays.asList(
                answered("F003", "Welche Funktechnologien ermöglichen die Echtzeit-Datenübertragung von Wearables im "
                        + "Baustellenumfeld?", "thema-1-1", "Sensorische Grundlagen", 4, 4),
                answered("F013", "Inwiefern können Wearables zur Früherkennung von Erschöpfung und Überlastung "
                        + "beitragen?", "thema-2-2", "Biometrische Überwachung", 2, 1),
                answered("F012", "Wie effektiv detektieren Wearables die Exposition gegenüber Hitze oder chemischen "
                        + "Stoffen?", "thema-2-1", "Physische Gefährdungen", 2, 1),
                answered("F019", "Welchen Einfluss hat die ständige Überwachung durch Wearables auf das "
                        + "Sicherheitsverhalten?", "thema-2-2", "Biometrische Überwachung", 2, 2),
                // in the run it was answered in "Kosten-Nutzen-Analyse", a section this small book does not hold
                answered("F031", "Welche Kostenfaktoren müssen bei der Anschaffung und Wartung von Wearables "
                        + "berücksichtigt werden?", "thema-4-1", "Kosten-Nutzen-Analyse", 1, 1));
    }

    /**
     * The report of the run shows "(1 Quelle)" for 14 of the 29 questions the book counts as answered; the book
     * listed none of them. They stand after the open questions now, each with its section. A question whose number of
     * sources is not known (0) is not listed.
     */
    @Test
    public void questionsAnsweredFromOneSourceStandAfterTheOpenOnesWithTheirSection() throws Exception {
        BookRunExport.Book book = secondBook(secondBookQuestions(), "de");
        String text = book.getMarkdown();

        assertTrue(text, text.endsWith("## Fragen mit nur einer belegenden Quelle\n\n"
                + "Diese Fragen beantwortet das Buch, aber nur eine unabhängige Quelle belegt sie direkt; was es sonst dazu zitiert, gibt denselben Text wieder oder höchstens Hinweise:\n\n"
                // "Biometrische Überwachung" is one sentence and stands under 2.1 (BookRunExport#folded): its question
                // names the heading it stands under, once
                + "- Inwiefern können Wearables zur Früherkennung von Erschöpfung und Überlastung beitragen? "
                + "(Abschnitt 2.1 „Physische Gefährdungen“)\n"
                + "- Wie effektiv detektieren Wearables die Exposition gegenüber Hitze oder chemischen Stoffen? "
                + "(Abschnitt 2.1 „Physische Gefährdungen“)\n"
                + "- Welche Kostenfaktoren müssen bei der Anschaffung und Wartung von Wearables berücksichtigt "
                + "werden?\n\n"));
        assertEquals(3, book.getSingleSourceQuestions());
        assertFalse("four sources, two sources: not listed", text.contains("Funktechnologien")
                || text.contains("Sicherheitsverhalten"));
        // the Austrian source [2] says no duty, limit or rule in the book, so the opening does not send it abroad
        assertTrue(text, text.contains("steht unter „Quellen“. Welche Fragen nur eine Quelle direkt belegt, steht "
                + "am Ende unter „Fragen mit nur einer belegenden Quelle“.\n\n## Inhalt"));
        assertFalse("an answered question is no open one", text.contains("Offene Fragen"));

        // beside open questions: the second block follows the first, the missing sections come last
        List<BookRun.QuestionLine> lines = new ArrayList<BookRun.QuestionLine>(wearablesQuestions());
        // the question is F031 of the second book; in this one section 3.1 speaks of the costs, from source [1] alone
        lines.add(answered("F031", "Welche Kostenfaktoren müssen bei der Anschaffung und Wartung von Wearables "
                + "berücksichtigt werden?", "thema-4-3", "Schulung und Akzeptanz", 1, 1));
        BookRunExport.Book first = BookRunExport.book("", wearablesOpening(MISSION), wearablesSections(), lines,
                wearablesBasket(), "de", BERLIN, "DE");
        assertTrue(first.getMarkdown(), first.getMarkdown().contains("- Welche Korrelation besteht zwischen "
                + "biometrischen Daten und der Ermüdung von Bauarbeitern? Die Quellen geben dazu nur Hinweise, keine "
                + "belastbare Angabe.\n\n"
                + "Diese geplanten Abschnitte fehlen im Buch:\n\n"));
        String afterOpen = first.getMarkdown().substring(first.getMarkdown().indexOf("## Offene Fragen"));
        assertTrue(afterOpen, afterOpen.contains("## Fragen mit nur einer belegenden Quelle\n\n"
                + "Diese Fragen beantwortet das Buch, aber nur eine unabhängige Quelle belegt sie direkt; was es sonst dazu zitiert, gibt denselben Text wieder oder höchstens Hinweise:\n\n"
                + "- Welche Kostenfaktoren müssen bei der Anschaffung und Wartung von Wearables berücksichtigt "
                + "werden? (Abschnitt 3.1 „Schulung und Akzeptanz“)\n\n"));
        assertTrue("the answered question stands after the open ones and the missing sections", afterOpen.indexOf(
                "Diese geplanten Abschnitte fehlen") < afterOpen.indexOf("## Fragen mit nur einer belegenden"));
        assertTrue(first.getMarkdown(), first.getMarkdown().contains("Was das Buch nicht beantwortet, steht am Ende "
                + "unter „Offene Fragen“, welche Fragen nur eine Quelle direkt belegt, unter „Fragen mit nur einer "
                + "belegenden Quelle“."));
        assertEquals(1, first.getSingleSourceQuestions());
        assertEquals("F003 of that book is answered, how many sources it has is not known: not listed", 0,
                BookRunExport.book("", wearablesOpening(MISSION), wearablesSections(), wearablesQuestions(),
                        wearablesBasket(), "de", BERLIN, "DE").getSingleSourceQuestions());

        String english = secondBook(secondBookQuestions(), "en").getMarkdown();
        assertTrue(english, english.contains("## Questions with only one source that states the answer\n\nThe "
                + "book answers these questions, but only one independent source states the answer directly; what "
                + "else it cites on them repeats the same text or gives leads at most:\n\n- Inwiefern können Wearables zur Früherkennung von Erschöpfung und Überlastung beitragen? "
                + "(section 2.1 \"Physische Gefährdungen\")\n- Wie effektiv detektieren Wearables die Exposition "
                + "gegenüber Hitze oder chemischen Stoffen? (section 2.1 \"Physische Gefährdungen\")\n"));
        assertTrue(english, english.contains("Which questions only one source states directly stands at the end "
                + "under \"Questions with only one source that states the answer\"."));
    }

    /**
     * The weaknesses of the book on balcony power plants of 10.12.2026 (bkw1) through the whole export: the source
     * named by a word of its address ("laut Balkonkraftwerk"), the section of one sentence (1.3), a speaker the cited
     * source quotes ("Die Verbraucherzentrale gibt an"), and the counts the report prints. The names come from the
     * run's passages ({@link SourceNames}); the passages are written for the test.
     */
    @Test
    public void theWeaknessesOfTheBalconyBookAreNamedFoldedMarkedAndCounted() {
        String blog = "https://balkonkraftwerk.blog/wechselrichter";
        String regional = "https://www.regional-photovoltaik.de/balkonkraftwerk";
        String inoutic = "https://www.inoutic.de/blog/balkonkraftwerk-amortisation";
        SourceBasket basket = new SourceBasket(Arrays.asList(
                new SourceBasket.SourceRef("blog", blog, "Wechselrichter im Balkonkraftwerk", "r1"),
                new SourceBasket.SourceRef("regional", regional, "Balkonkraftwerk: Aufbau", "r1"),
                new SourceBasket.SourceRef("inoutic", inoutic, "Wann rechnet sich ein Balkonkraftwerk?", "r1")));
        String blogText = "Der Wechselrichter macht aus dem Gleichstrom Wechselstrom, den das Balkonkraftwerk "
                + "einspeist.";
        String regionalText = "Ein Balkonkraftwerk besteht vor allem aus Solarmodulen und einem Wechselrichter.";
        String inouticText = "Ohne Speicher rechnet sich ein Balkonkraftwerk laut Verbraucherzentrale nach drei bis "
                + "fünf Jahren.";
        List<BookRun.BasketPassage> passages = Arrays.asList(
                new BookRun.BasketPassage("blog#1", basket.getSources().get(0), "", "", blogText),
                new BookRun.BasketPassage("regional#1", basket.getSources().get(1), "", "", regionalText),
                new BookRun.BasketPassage("inoutic#1", basket.getSources().get(2), "", "", inouticText));
        BookRun.Opening opening = opening(MISSION, passages, Collections.<String, SourceRating>emptyMap(),
                Collections.<BookRun.Group>emptyList());
        String chapter = "Aufbau und Funktion";
        List<WrittenSection> sections = Arrays.asList(
                section("abschnitt-1-1", chapter, "Wechselrichter", "Der Wechselrichter wandelt den Gleichstrom der "
                        + "Module in Wechselstrom um [1]. Laut Balkonkraftwerk wird aus dem Gleichstrom Wechselstrom "
                        + "gemacht [2].", null, new WrittenSection.Citation(1, "regional#1", "regional", regionalText),
                        new WrittenSection.Citation(2, "blog#1", "blog", blogText)),
                // 1.3 of bkw1: one sentence of 13 words under its own heading
                section("abschnitt-1-3", chapter, "Bestandteile", "Zu den technischen Bestandteilen, die ein "
                        + "Balkonkraftwerk charakterisieren, zählen laut Regional-Photovoltaik primär Solarmodule [1].",
                        null, new WrittenSection.Citation(1, "regional#1", "regional", regionalText)),
                section("abschnitt-2-1", "Kosten", "Amortisation", "Ein Balkonkraftwerk kostet einige hundert Euro "
                        + "[1]. Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk ohne Speicher nach "
                        + "drei bis fünf Jahren bezahlt gemacht hat [2].", null,
                        new WrittenSection.Citation(1, "regional#1", "regional", regionalText),
                        new WrittenSection.Citation(2, "inoutic#1", "inoutic", inouticText)));

        BookRunExport.Book book = BookRunExport.book("Balkonkraftwerke", opening, sections,
                Collections.<BookRun.QuestionLine>emptyList(), basket, "de", BERLIN, "DE");
        String text = book.getMarkdown();

        assertTrue(text, text.contains("- 1 Aufbau und Funktion\n  - 1.1 Wechselrichter\n- 2 Kosten\n"));
        assertTrue(text, text.contains("### 1.1 Wechselrichter\n\nDer Wechselrichter wandelt den Gleichstrom der "
                + "Module in Wechselstrom um [1]. Laut balkonkraftwerk.blog wird aus dem Gleichstrom Wechselstrom "
                + "gemacht [2].\n\nZu den technischen Bestandteilen, die ein Balkonkraftwerk charakterisieren, "
                + "zählen laut Regional-Photovoltaik primär Solarmodule [1].\n\n"));
        assertFalse("no heading of its own", text.contains("1.2 Bestandteile"));
        assertTrue(text, text.contains("Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk ohne Speicher "
                + "nach drei bis fünf Jahren bezahlt gemacht hat (zitiert nach Inoutic) [3]."));
        BookRunExport.Weaknesses weaknesses = book.getWeaknesses();
        assertEquals(1, weaknesses.getSitesNamed());
        assertEquals(1, weaknesses.getQuotesCredited());
        assertEquals(1, weaknesses.getFolded());
        assertEquals(0, weaknesses.getRestated());
        assertEquals(0, weaknesses.getPointsBackAtStart());
        assertEquals(0, weaknesses.getBlended());
        assertEquals(0, weaknesses.getSpeakersLeft());

        // every changed sentence, before and after, with what the source list knows of its source
        List<BookRunExport.AttributionChange> changes = book.getAttributionChanges();
        assertEquals(2, changes.size());
        assertEquals("1.1 Wechselrichter", changes.get(0).getSection());
        assertEquals(Collections.singletonList(AttributionStyle.SITE_TO_NAME), changes.get(0).getKinds());
        assertEquals("Laut Balkonkraftwerk wird aus dem Gleichstrom Wechselstrom gemacht [2].",
                changes.get(0).getBefore());
        assertEquals("Laut balkonkraftwerk.blog wird aus dem Gleichstrom Wechselstrom gemacht [2].",
                changes.get(0).getAfter());
        assertEquals(1, changes.get(0).getSources().size());
        assertTrue(changes.get(0).getSources().toString(), changes.get(0).getSources().get(0)
                .startsWith("[2] balkonkraftwerk.blog · eigener Name der Seite: Balkonkraftwerk"));
        assertEquals("2.1 Amortisation", changes.get(1).getSection());
        assertEquals(Collections.singletonList(AttributionStyle.QUOTED), changes.get(1).getKinds());
        String listed = BookRunJob.attributionChanges("Balkonkraftwerke", changes);
        assertTrue(listed, listed.startsWith("# Geänderte Zuschreibungen: Balkonkraftwerke\n\n2 Sätze, in denen"));
        assertTrue(listed, listed.contains("\n## 1.1 Wechselrichter\n\n- Quellwort durch Namen ersetzt\n  - vorher: "
                + "Laut Balkonkraftwerk wird"));
        assertTrue(BookRunJob.attributionChanges("X", Collections.<BookRunExport.AttributionChange>emptyList())
                .contains("in keinem Satz"));

        // the report prints every kind, also with 0
        String report = BookRunJob.weaknessReport(sections, weaknesses);
        assertTrue(report, report.startsWith("\nTextschwächen\n- Sätze, die der Schreiber wegen ihrer Form neu "
                + "fassen sollte"));
        assertTrue(report, report.contains("in einen Nachbarn eingefügt: 1\n"));
        assertTrue(report, report.contains("Im Buch verbliebene Sätze mit zwei Satzbauplänen in einem: 0\n"));
        assertTrue(report, report.contains("\n- Eine Aussage je Quelle wiederholt: in den Entwürfen 0, zum Schreiber "
                + "zurück 0, behoben 0, neu gefasst ohne die Form zu ändern 0, verworfen 0, nicht zurück (ungeprüft) 0, "
                + "im Buch verblieben 0\n"));
        assertTrue(report, report.endsWith("- Allein wegen der Form: 0 Neufassungen, 0 Fragen an die Satzprüfung, "
                + "0.0 Minuten (Summe über parallel geschriebene Abschnitte)\n"));
    }

    /** A chapter of one short section keeps it; a first short section goes with the one after it. */
    @Test
    public void aShortSectionGoesWithItsNeighbourInItsChapterOnly() {
        Map<String, String> texts = new LinkedHashMap<String, String>();
        WrittenSection alone = section("a", "K1", "Allein", "Ein Satz [1].", null, cite(1, "s"));
        texts.put("a", "Ein Satz [1].");
        assertEquals(1, BookRunExport.folded(Collections.singletonList(alone), texts).size());

        WrittenSection first = section("b", "K2", "Kurz", "Ein Satz [1].", null, cite(1, "s"));
        WrittenSection second = section("c", "K2", "Lang", "Ein Satz [1]. Noch ein Satz [1].", null, cite(1, "s"));
        texts.put("b", "Ein Satz [1].");
        texts.put("c", "Ein Satz [1]. Noch ein Satz [1].");
        List<List<WrittenSection>> units = BookRunExport.folded(Arrays.asList(first, second), texts);
        assertEquals(1, units.size());
        assertEquals(Arrays.asList(first, second), units.get(0));
        units = BookRunExport.folded(Arrays.asList(second, first), texts);
        assertEquals(Arrays.asList(second, first), units.get(0));
    }

    /**
     * Two chapters can each hold a section of one title; nothing in the outline forbids it. A question answered in
     * the later one is listed with that section's number, by the section's id, not with the first of that title.
     * Made up from the sections of the second book: its 2.2 is given the title of its 1.1.
     */
    @Test
    public void aQuestionAnsweredInTheSecondOfTwoSectionsWithOneTitleIsListedUnderThatOne() throws Exception {
        List<WrittenSection> sections = Arrays.asList(
                section("abschnitt-1-1", "Technologien und Sensortypen", "Grundlagen", SALES, null, cite(1, "bsi")),
                section("abschnitt-2-1", "Arbeitsschutz-Gefährdungen und praktische Wirksamkeit", "Grundlagen",
                        SINGAPORE, null, cite(1, "linkedin")));
        BookRun.Question early = new BookRun.Question("F013", "Inwiefern können Wearables zur Früherkennung von "
                + "Erschöpfung und Überlastung beitragen?", BookRun.Question.Origin.PFLICHT, "thema-2-1", null);
        BookRun.Question sales = new BookRun.Question("F001", "Welche physikalischen Messprinzipien nutzen "
                + "Wearables?", BookRun.Question.Origin.PFLICHT, "thema-1-1", null);
        List<BookRun.QuestionLine> lines = Arrays.asList(
                new BookRun.QuestionLine(early, BookRun.QuestionLine.State.BEANTWORTET, "Grundlagen", "", 1, 0, 0, 1,
                        "abschnitt-2-1"),
                new BookRun.QuestionLine(sales, BookRun.QuestionLine.State.BEANTWORTET, "Grundlagen", "", 1, 0, 0, 1,
                        "abschnitt-1-1"));

        String text = BookRunExport.book("", opening(MISSION, Collections.<BookRun.BasketPassage>emptyList(),
                Collections.<String, SourceRating>emptyMap(), Collections.<BookRun.Group>emptyList()), sections,
                lines, null, "de", BERLIN, "DE").getMarkdown();

        assertTrue(text, text.endsWith("## Fragen mit nur einer belegenden Quelle\n\n"
                + "Diese Fragen beantwortet das Buch, aber nur eine unabhängige Quelle belegt sie direkt; was es sonst dazu zitiert, gibt denselben Text wieder oder höchstens Hinweise:\n\n"
                + "- Welche physikalischen Messprinzipien nutzen Wearables? (Abschnitt 1.1 „Grundlagen“)\n"
                + "- Inwiefern können Wearables zur Früherkennung von Erschöpfung und Überlastung beitragen? "
                + "(Abschnitt 2.1 „Grundlagen“)\n\n"));
        assertEquals("abschnitt-2-1", lines.get(0).getSectionId());
        assertEquals("a line that only knows the title", "", answered("F1", "Frage?", "thema", "Grundlagen", 1, 1)
                .getSectionId());
    }

    /**
     * The two figures of effect of the book of 10.12.2026 in the book itself: each says whose figure it is, the
     * figure of the authority does not, and the export counts the brackets for the report.
     */
    @Test
    public void aPercentageOfOneSourceBelowTheFirstTierIsLabelledInTheBookAndCounted() throws Exception {
        BookRunExport.Book book = secondBook(Collections.<BookRun.QuestionLine>emptyList(), "de");
        String text = book.getMarkdown();

        assertTrue(text, text.startsWith("# Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz\n\n"
                + "Dieses Buch zitiert 4 Quellen. Gelesen wurden dafür Passagen aus 4 Quellen. Stand der Auswertung: "
                + "09.12.2026. Die Ziffern in eckigen Klammern nennen die Quelle einer Aussage; das Verzeichnis "
                + "steht unter „Quellen“.\n\n## Inhalt\n\n"));
        assertTrue(text, text.contains("### 1.1 Sensorische Grundlagen\n\n" + SALES + "\n\n"));
        assertTrue(text, text.contains("### 2.1 Physische Gefährdungen\n\n" + ZONES.replace("[1]", "[2]") + " Die "
                + "praktische Wirksamkeit solcher Maßnahmen lässt sich an einem Beispiel aus Kanada zeigen, wo der "
                + "Einsatz von Geofencing und smarten Helmen die Unfallquote bei Sturzunfällen um 40 % senkte "
                + "(Angabe von baumeister.de) [3].\n\n"));
        // 2.2 is one sentence: it stands as a paragraph of 2.1 (BookRunExport#folded)
        assertTrue(text, text.contains("(Angabe von baumeister.de) [3].\n\nIn Singapur führte die Einführung "
                + "intelligenter Geräte dazu, dass Beinahe-Unfälle innerhalb von drei Monaten um 41 % reduziert "
                + "wurden (Angabe von Matt Vanture) [4].\n\n"));
        assertFalse(text, text.contains("### 2.2"));
        assertEquals(1, book.getWeaknesses().getFolded());
        assertEquals(2, book.getFigureNotes());
        assertEquals(0, book.getSingleSourceQuestions());
        assertFalse("nothing is open: no appendix and no pointer to one", text.contains("Offene Fragen"));

        BookRunExport.Book english = secondBook(Collections.<BookRun.QuestionLine>emptyList(), "en");
        assertTrue(english.getMarkdown(), english.getMarkdown().contains("um 41 % reduziert wurden (as stated by Matt "
                + "Vanture) [4]."));
        assertEquals(2, english.getFigureNotes());
        assertEquals("the first book holds no percentage of one such source", 0, BookRunExport.book("",
                wearablesOpening(MISSION), wearablesSections(), wearablesQuestions(), wearablesBasket(), "de", BERLIN,
                "DE").getFigureNotes());
    }

    /**
     * B4 of 11.12.2026: the mission report lists sentences as the sentence check judged them, with the markers of
     * their section. The book says where a reader finds each: under the number and heading of its printed section,
     * with the book's numbers for the sources, in the form the style gave it, or not at all.
     */
    @Test
    public void theBookSaysWhereItPrintsEachSentenceOfTheWrittenSections() throws Exception {
        BookRunExport.Book book = secondBook(Collections.<BookRun.QuestionLine>emptyList(), "de");
        String text = book.getMarkdown();

        MissionReport.BookPlace zones = book.placeOf("abschnitt-2-1", ZONES);
        assertTrue(zones.isPrinted());
        assertEquals("2.1 „Physische Gefährdungen“", zones.getSection());
        assertEquals("its marker in the book's number", ZONES.replace("[1]", "[2]"), zones.getSentence());
        assertTrue(text, text.contains(zones.getSentence()));

        MissionReport.BookPlace canada = book.placeOf("abschnitt-2-1", CANADA);
        assertEquals("the bracket the style put in", CANADA.replace(" [2].", " (Angabe von baumeister.de) [3]."),
                canada.getSentence());
        assertTrue(text, text.contains(canada.getSentence()));
        MissionReport.BookPlace singapore = book.placeOf("abschnitt-2-2", SINGAPORE);
        assertEquals("folded into its neighbour: under the neighbour's number and heading",
                "2.1 „Physische Gefährdungen“", singapore.getSection());
        assertEquals(SINGAPORE.replace(" [1].", " (Angabe von Matt Vanture) [4]."), singapore.getSentence());
        assertEquals("1.1 „Sensorische Grundlagen“", book.placeOf("abschnitt-1-1", SALES).getSection());
        assertEquals(Arrays.asList(1, 2, 3, 4, 0), Arrays.asList(book.numberOf("bsi"), book.numberOf("sichere-arbeit"),
                book.numberOf("baumeister"), book.numberOf("linkedin"), book.numberOf("unbekannt")));
        MissionReport.BookPlace unknown = book.placeOf("abschnitt-9-9", "Kein Satz dieses Buchs [1].");
        assertTrue("not known: said, not guessed", unknown.isPrinted() && unknown.getSentence().isEmpty()
                && unknown.getSection().isEmpty());

        // a sentence the check left not covered is not printed; the next one is, under the numbers it has now
        BookRunExport.Book without = secondBook(Collections.<BookRun.QuestionLine>emptyList(), "de", ZONES,
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, ZONES,
                        "NICHT_GEDECKT", "", false)));
        assertFalse(without.getMarkdown(), without.getMarkdown().contains("Das Verlassen dieser Zonen"));
        MissionReport.BookPlace left = without.placeOf("abschnitt-2-1", ZONES);
        assertFalse(left.isPrinted());
        assertEquals("", left.getSentence());
        assertEquals("where it would have stood", "2.1 „Physische Gefährdungen“", left.getSection());
        assertEquals("its source is cited nowhere else", 0, without.numberOf("sichere-arbeit"));
        assertEquals(CANADA.replace(" [2].", " (Angabe von baumeister.de) [2]."),
                without.placeOf("abschnitt-2-1", CANADA).getSentence());
        assertEquals("the book as before", text, secondBook(Collections.<BookRun.QuestionLine>emptyList(), "de")
                .getMarkdown());
    }
}
