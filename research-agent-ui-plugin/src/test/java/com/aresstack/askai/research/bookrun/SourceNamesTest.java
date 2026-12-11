package com.aresstack.askai.research.bookrun;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link SourceNames} on the sites of the two books of 10.12.2026. The texts are made up for the test (no text of a
 * source stands in the repository); they use the words as a reader of such sites would find them.
 */
public class SourceNamesTest {

    @Test
    public void aSiteWhoseNameIsAWordOfTheLanguageIsNamedByItsHost() {
        Map<String, String> urls = new LinkedHashMap<String, String>();
        Map<String, String> texts = new LinkedHashMap<String, String>();
        add(urls, texts, "s1", "https://www.stern.de/wirtschaft/balkonkraftwerk-wechselrichter.html",
                "Ein Balkonkraftwerk braucht einen Wechselrichter. „Er begrenzt die Einspeisung“, sagt ein Anbieter.");
        add(urls, texts, "s7", "https://balkonkraftwerk.blog/wechselrichter",
                "Der Wechselrichter macht aus dem Gleichstrom Wechselstrom, den das Balkonkraftwerk einspeist.");
        add(urls, texts, "s9", "https://www.photovoltaik.info/balkonkraftwerk",
                "Die Photovoltaik auf dem Balkon lohnt sich; eine kleine Solaranlage reicht dafür.");
        add(urls, texts, "s33", "https://solaranlage.blog/amortisation",
                "Eine Solaranlage amortisiert sich in Berlin nach drei bis fünf Jahren; die Photovoltaik wird günstiger.");
        add(urls, texts, "s5", "https://www.regional-photovoltaik.de/balkonkraftwerk",
                "Ein Balkonkraftwerk besteht aus Solarmodulen und einem Wechselrichter.");
        add(urls, texts, "s40", "https://www.garmin.com/de-DE/venu",
                "Die Garmin Venu misst den Puls; die Garmin Connect App zeigt die Werte.");
        add(urls, texts, "s41", "https://www.compdocs.de/blog/wearables",
                "Die Smartwatch ersetzt keine medizinische Diagnostik.");
        add(urls, texts, "s42", "https://www.chip.de/test/garmin-venu",
                "Die Garmin Venu 3 im Test; die von EcoFlow entwickelte App steuert den Speicher.");
        add(urls, texts, "s43", "https://www.ecoflow.com/de/blog/mikrowechselrichter",
                "Der bei EcoFlow erhältliche Speicher passt zum Mikrowechselrichter.");
        add(urls, texts, "s44", "https://www.priwatt.de/blog/speicher",
                "Der bei EcoFlow erhältliche Speicher und eine kleine Solaranlage ergänzen sich.");

        Map<String, String> names = SourceNames.of(urls, texts);

        assertEquals("used as a word by three sites", "balkonkraftwerk.blog", names.get("s7"));
        assertEquals("photovoltaik.info", names.get("s9"));
        assertEquals("solaranlage.blog", names.get("s33"));
        assertEquals("no text uses it as a word", "Stern", names.get("s1"));
        assertEquals("a name of two words is no word of the language", "Regional-Photovoltaik", names.get("s5"));
        assertEquals("a brand before a model name is a name", "Garmin", names.get("s40"));
        assertEquals("Compdocs", names.get("s41"));
        assertEquals("a brand behind a preposition is a name", "Ecoflow", names.get("s43"));

        assertTrue(SourceNames.replaces("balkonkraftwerk.blog", urls.get("s7")));
        assertFalse(SourceNames.replaces("Stern", urls.get("s1")));
        assertFalse(SourceNames.replaces("", urls.get("s1")));
    }

    @Test
    public void oneSiteAloneDoesNotMakeANameAWord() {
        Map<String, String> urls = new LinkedHashMap<String, String>();
        Map<String, String> texts = new LinkedHashMap<String, String>();
        add(urls, texts, "s34", "https://www.betriebsrat.com/wissen/datenschutz",
                "Der Betriebsrat hat bei technischen Einrichtungen ein Mitbestimmungsrecht.");
        add(urls, texts, "s35", "https://www.betriebsrat.com/arbeitshilfen/it-systeme",
                "Eine Betriebsvereinbarung regelt den Einsatz; der Betriebsrat stimmt zu.");
        assertEquals("both texts are of one site", "Betriebsrat", SourceNames.of(urls, texts).get("s34"));

        add(urls, texts, "s20", "https://www.sicherearbeit.at/wearables",
                "Wearables melden Gefahren; der Betriebsrat ist vorher zu informieren.");
        Map<String, String> names = SourceNames.of(urls, texts);
        assertEquals("betriebsrat.com", names.get("s34"));
        assertEquals("one name for both sources of the site", "betriebsrat.com", names.get("s35"));
        assertEquals("Sicherearbeit", names.get("s20"));
    }

    /**
     * The second run of 11.12.2026 printed "Laut Photovoltaik" of photovoltaik.info: 37 of its sites used the word,
     * one with an article, 18 as the head of a word written in one. A brand stands in no such compound, and a shop's
     * own compound of its name ("Balkonstromshop") does not count.
     */
    @Test
    public void aNameThatOtherSitesJoinIntoTheirWordsIsAWordOfTheLanguage() {
        Map<String, String> urls = new LinkedHashMap<String, String>();
        Map<String, String> texts = new LinkedHashMap<String, String>();
        add(urls, texts, "s6", "https://www.photovoltaik.info/marktstammdatenregister-anmeldung-balkonkraftwerk/",
                "Photovoltaik lohnt sich auf dem Balkon.");
        add(urls, texts, "s2", "https://regional-photovoltaik.de/balkonkraftwerk",
                "Eine Photovoltaikanlage auf dem Dach erzeugt mehr Strom als ein Balkonkraftwerk.");
        add(urls, texts, "s10", "https://www.inoutic.de/balkonkraftwerk-2026-regeln-kosten-installation/",
                "Anders als eine Photovoltaikanlage auf dem Dach braucht ein Balkonkraftwerk keinen Elektriker.");
        add(urls, texts, "s13", "https://balkonkraftwerkaudit.com/balkonkraftwerk-wechselrichter-800-watt",
                "Photovoltaikmodule mit 430 Wp sind heute üblich; Photovoltaik ist günstig geworden.");
        add(urls, texts, "s1", "https://www.balkonstrom.com/blogs/news/wie-gross-darf-ein-balkonkraftwerk-sein",
                "Im Balkonstromshop gibt es Sets ab 300 Euro; Balkonstromkunden zahlen keine Versandkosten.");
        add(urls, texts, "s32", "https://www.homeandsmart.de/balkonkraftwerk-lohnt-sich-das-0205-100603",
                "Laut Balkonstrom-Ratgeber und EcoFlow-App lässt sich der Ertrag ablesen; Balkonstrom ist günstig.");
        add(urls, texts, "s14", "https://energieersparnis.com/2026/05/31/balkonkraftwerk-steckersolar-anmeldung-kosten-2026/",
                "Die Energieersparnis eines Haushalts hängt vom Verbrauch ab.");

        Map<String, String> names = SourceNames.of(urls, texts);

        // regional-photovoltaik.de holds the word in its address: its compound is its own
        assertEquals("two other sites join the word into theirs", "photovoltaik.info", names.get("s6"));
        assertEquals("only the shop's own compounds and a hyphen", "Balkonstrom", names.get("s1"));
        assertEquals("one site alone uses the word, and only with an article", "Energieersparnis", names.get("s14"));
        assertEquals("a name of two words is no word of the language", "Regional-Photovoltaik", names.get("s2"));
    }

    /** The second review of 11.12.2026: a preposition or a conjunction before a brand makes it no word. */
    @Test
    public void aBrandBehindAPrepositionOrAConjunctionStaysAName() {
        Map<String, String> urls = new LinkedHashMap<String, String>();
        Map<String, String> texts = new LinkedHashMap<String, String>();
        add(urls, texts, "s43", "https://www.ecoflow.com/de/blog/mikrowechselrichter",
                "Auf unsere Anfrage an EcoFlow hin bestätigte das Unternehmen die Leistung.");
        add(urls, texts, "s44", "https://www.priwatt.de/blog/speicher",
                "Der Händler verwies auf Fragen an Ecoflow zur Kompatibilität.");
        add(urls, texts, "s40", "https://www.garmin.com/en-US/venu",
                "The company said that Garmin will ship the watch in spring.");
        add(urls, texts, "s41", "https://www.wareable.com/garmin/venu-review",
                "Analysts expect that Garmin keeps its lead.");
        Map<String, String> names = SourceNames.of(urls, texts);
        assertEquals("Ecoflow", names.get("s43"));
        assertEquals("Garmin", names.get("s40"));
    }

    /**
     * The third review of 11.12.2026: German puts an article before the names of companies and authorities too. A site
     * whose publisher bears its name keeps that name, as the source list prints it.
     */
    @Test
    public void aSiteWhosePublisherBearsItsNameKeepsIt() {
        Map<String, String> urls = new LinkedHashMap<String, String>();
        Map<String, String> texts = new LinkedHashMap<String, String>();
        add(urls, texts, "s40", "https://www.verbraucherzentrale.de/balkonkraftwerk",
                "Eine Verbraucherzentrale berät zu Balkonkraftwerken.");
        add(urls, texts, "s41", "https://www.stern.de/balkonkraftwerk",
                "Die Verbraucherzentrale rät zu Geräten mit 800 Watt; eine Verbraucherzentrale prüft die Angebote.");
        add(urls, texts, "s7", "https://balkonkraftwerk.blog/wechselrichter",
                "Ein Balkonkraftwerk braucht einen Wechselrichter.");
        add(urls, texts, "s5", "https://www.regional-photovoltaik.de/balkonkraftwerk",
                "Ein Balkonkraftwerk besteht aus Solarmodulen.");
        Map<String, String> publishers = new LinkedHashMap<String, String>();
        publishers.put("s40", "Verbraucherzentrale Bundesverband e.V.");
        Map<String, String> names = SourceNames.of(urls, texts, publishers);
        assertEquals("Verbraucherzentrale", names.get("s40"));
        assertEquals("a site without a publisher of its name is named by its host", "balkonkraftwerk.blog",
                names.get("s7"));
        assertEquals("verbraucherzentrale.de", SourceNames.of(urls, texts).get("s40"));
    }

    @Test
    public void aPublisherThatOnlyRepeatsTheAddressKeepsNoWordOfTheLanguage() {
        // the confirmation run of 11 Dec printed "laut Energieersparnis" and "laut Solaranlage": the source rating
        // gave the address as publisher, and the guard above took that for the site's own name
        Map<String, String> urls = new LinkedHashMap<String, String>();
        Map<String, String> texts = new LinkedHashMap<String, String>();
        add(urls, texts, "s5", "https://energieersparnis.com/2026/05/31/balkonkraftwerk-steckersolar",
                "Die Energieersparnis eines Balkonkraftwerks hängt vom Eigenverbrauch ab.");
        add(urls, texts, "s34", "https://solaranlage.blog/photovoltaik-berlin/balkonkraftwerk-berlin",
                "Eine Solaranlage auf dem Balkon amortisiert sich in Berlin meist nach wenigen Jahren.");
        add(urls, texts, "s2", "https://regional-photovoltaik.de/balkonkraftwerk",
                "Die Energieersparnis ist hoch. Eine kleine Solaranlage liefert 300 bis 2.000 kWh.");
        add(urls, texts, "s7", "https://balkonkraftwerk.blog/anmeldung-recht/mastr",
                "Ein Balkonkraftwerk wird im Marktstammdatenregister angemeldet.");
        add(urls, texts, "s9", "https://www.balkonstrom.com/blogs/news/regeln",
                "Ein Balkonkraftwerk darf 800 Watt einspeisen.");
        add(urls, texts, "s60", "https://www.umweltbundesamt.de/balkonkraftwerk",
                "Das Umweltbundesamt rechnet mit einer Einsparung von 100 Euro im Jahr.");
        add(urls, texts, "s61", "https://www.tagesschau.de/balkonkraftwerk",
                "Laut dem Umweltbundesamt spart ein Balkonkraftwerk Strom; das Umweltbundesamt rät zu 800 Watt.");
        Map<String, String> publishers = new LinkedHashMap<String, String>();
        publishers.put("s5", "Markus Hahn / energieersparnis.com");
        publishers.put("s34", "Solaranlage Blog");
        publishers.put("s7", "balkonkraftwerk.blog");
        publishers.put("s2", "Regional-Photovoltaik");
        publishers.put("s60", "Umweltbundesamt");
        Map<String, String> names = SourceNames.of(urls, texts, publishers);
        assertEquals("energieersparnis.com", names.get("s5"));
        assertEquals("solaranlage.blog", names.get("s34"));
        assertEquals("balkonkraftwerk.blog", names.get("s7"));
        assertEquals("a publisher that is the name alone keeps a name no text counts", "Umweltbundesamt",
                names.get("s60"));
        publishers.put("s34", "Solaranlage");
        assertEquals("a publisher that is the name alone does not keep a word the texts count",
                "solaranlage.blog", SourceNames.of(urls, texts, publishers).get("s34"));
    }

    private static void add(Map<String, String> urls, Map<String, String> texts, String id, String url, String text) {
        urls.put(id, url);
        texts.put(id, text);
    }
}
