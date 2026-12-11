package com.aresstack.askai.research.bookrun;

import org.junit.Test;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * How the finished text names who speaks ({@link AttributionStyle}), on the sentences of the two books of 10.12.2026
 * that named a source by a word of its address, by a made-up role, or by somebody the source only quotes. The source
 * list of each book gave the numbers; the passages here are written for the test (no text of a source stands in the
 * repository) and hold what matters: whom the source quotes.
 */
public class SpeakerNamesTest {

    private static final String STERN = "https://www.stern.de/wirtschaft/balkonkraftwerk-wechselrichter.html";
    private static final String BLOG = "https://balkonkraftwerk.blog/wechselrichter";
    private static final String REGIONAL = "https://www.regional-photovoltaik.de/balkonkraftwerk";
    private static final String NTV = "https://www.n-tv.de/ratgeber/balkonkraftwerk-ertrag.html";
    private static final String INOUTIC = "https://www.inoutic.de/blog/balkonkraftwerk-amortisation";
    private static final String SOLARANLAGE = "https://solaranlage.blog/amortisation-berlin";
    private static final String BETRIEBSRAT = "https://www.betriebsrat.com/wissen/datenschutz";
    private static final String ECOFLOW = "https://www.ecoflow.com/de/blog/mikrowechselrichter";

    /** The book on balcony power plants (bkw1) with its numbers; stern.de is trade press, EcoFlow a maker. */
    private static AttributionStyle balcony(boolean passages) {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(1, new AttributionStyle.Source(STERN, "", false, 2, "Stern"));
        sources.put(5, new AttributionStyle.Source(REGIONAL, "", true, 3, "Regional-Photovoltaik"));
        sources.put(7, new AttributionStyle.Source(BLOG, "", true, 3, "balkonkraftwerk.blog"));
        sources.put(17, new AttributionStyle.Source(ECOFLOW, "", true, 3, "Ecoflow"));
        sources.put(29, new AttributionStyle.Source(NTV, "", false, 2, "n-tv.de"));
        sources.put(33, new AttributionStyle.Source(SOLARANLAGE, "", true, 3, "solaranlage.blog"));
        sources.put(34, new AttributionStyle.Source(INOUTIC, "", true, 3, "Inoutic"));
        if (passages) {
            sources.get(1).cites("Der Wechselrichter wandelt Gleichstrom in Wechselstrom um. „Er begrenzt auch die "
                    + "Menge an Solarstrom, die ins Netz geht“, sagt der Geschäftsführer eines Anbieters. Nach Angaben "
                    + "der Bundesnetzagentur sind 800 Watt erlaubt.");
            sources.get(5).cites("Ein Balkonkraftwerk besteht vor allem aus Solarmodulen. Die Norm DIN VDE 0100-551 "
                    + "regelt den Anschluss. Der Verband VDE empfiehlt eine Wieland-Steckdose.");
            sources.get(7).cites("Der Wechselrichter macht aus dem Gleichstrom Wechselstrom.");
            sources.get(17).cites("Ein Mikrowechselrichter sitzt direkt am Modul und ist wetterfest. Das Display zeigt "
                    + "zudem den Ladestand eines Balkonkraftwerks.");
            sources.get(29).cites("Wie hoch der Ertrag ausfällt, bestimmen nach Forschern der HTW Berlin vor allem "
                    + "Standort, Ausrichtung und Verschattung.");
            sources.get(33).cites("In Berlin amortisiert sich eine Anlage meist in drei bis fünf Jahren.");
            sources.get(34).cites("Ohne Speicher rechnet sich ein Balkonkraftwerk laut Verbraucherzentrale nach drei "
                    + "bis fünf Jahren.");
        }
        return new AttributionStyle(sources);
    }

    /** "laut Balkonkraftwerk", "laut einem Balkonkraftwerk", "Laut Solaranlage": the site, by its host. */
    @Test
    public void aSiteNamedByAWordOfItsAddressIsNamedByTheNameOfTheBook() {
        AttributionStyle style = balcony(true);
        assertEquals("Der Wechselrichter wandelt Gleichstrom in Wechselstrom um, wobei laut balkonkraftwerk.blog aus "
                        + "dem Gleichstrom Wechselstrom gemacht wird [7].",
                style.paragraph("Der Wechselrichter wandelt Gleichstrom in Wechselstrom um, wobei laut Balkonkraftwerk "
                        + "aus dem Gleichstrom Wechselstrom gemacht wird [7]."));
        assertEquals("Laut balkonkraftwerk.blog [7] ist es wichtig, zwischen der Modulleistung und der "
                        + "Wechselrichterleistung zu unterscheiden.",
                style.paragraph("Laut einem Balkonkraftwerk [7] ist es wichtig, zwischen der Modulleistung und der "
                        + "Wechselrichterleistung zu unterscheiden."));
        assertEquals("Laut solaranlage.blog erfolgt die Amortisation in Berlin meist innerhalb von 3 bis 5 Jahren "
                        + "[33].",
                style.paragraph("Laut Solaranlage erfolgt die Amortisation in Berlin meist innerhalb von 3 bis 5 "
                        + "Jahren [33]."));
        // the word as a word stays, and a sentence that does not cite the site is not touched, although the cited
        // passage holds the word
        String device = "Ein Balkonkraftwerk besteht aus Solarmodulen und einem Wechselrichter [7].";
        assertEquals(device, style.paragraph(device));
        String other = "Laut Balkonkraftwerk ist der Wechselrichter wetterfest [17].";
        assertEquals(other, style.paragraph(other));
        assertEquals(3, style.sitesNamed());
        assertEquals("a site named by its word, not quoted by the cited source", 0, style.quotesCredited());
        assertEquals(1, style.speakersLeft());
    }

    /** The review of 11.12.2026: the host written already, and the word as the subject of a verb of giving. */
    @Test
    public void theHostStaysAsItIsAndAThingThatGivesSomethingIsNoSpeaker() {
        AttributionStyle style = balcony(true);
        for (String same : new String[]{
                "Laut balkonkraftwerk.blog wird der Wechselrichter warm [7].",
                "Nach Angaben von balkonkraftwerk.blog wird der Wechselrichter warm [7].",
                "Der Wechselrichter wird warm, so balkonkraftwerk.blog [7].",
                "Das Balkonkraftwerk gibt bis zu 800 Watt an das Hausnetz ab [7].",
                "Die Solaranlage gibt ihren Strom an das Hausnetz ab [33]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(0, style.sitesNamed());
    }

    /** betriebsrat.com in the book on wearables (port2): "Laut Betriebsrat", "Die Betriebsrat gibt zudem an". */
    @Test
    public void theWorksCouncilSiteSpeaksByItsHostAndTheWorksCouncilStaysAWord() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(34, new AttributionStyle.Source(BETRIEBSRAT, "", true, 3, "betriebsrat.com"));
        sources.put(35, new AttributionStyle.Source(BETRIEBSRAT + "/it", "", true, 3, "betriebsrat.com"));
        AttributionStyle style = new AttributionStyle(sources);
        assertEquals("Laut betriebsrat.com regelt die Betriebsvereinbarung die Einführung und Anwendung der Systeme "
                        + "[34]. betriebsrat.com gibt zudem an, dass die Betriebsvereinbarung als Rechtsgrundlage dient "
                        + "[35].",
                style.paragraph("Laut Betriebsrat regelt die Betriebsvereinbarung die Einführung und Anwendung der "
                        + "Systeme [34]. Die Betriebsrat gibt zudem an, dass die Betriebsvereinbarung als "
                        + "Rechtsgrundlage dient [35]."));
        String council = "Der Betriebsrat hat bei der Einführung ein Mitbestimmungsrecht [34].";
        assertEquals(council, style.paragraph(council));
        String consent = "Der Betriebsrat teilt seine Zustimmung oder Ablehnung innerhalb einer Woche mit [35].";
        assertEquals("a works council that gives its consent is no site", consent, style.paragraph(consent));
    }

    /**
     * "Die Verbraucherzentrale gibt an … [34]" where [34] is inoutic.de, which quotes the consumer advice centre;
     * "laut HTW Berlin … [29]" where n-tv.de quotes the university; "Laut einem Anbieter eines Balkonkraftwerks … [1]"
     * where stern.de quotes a vendor.
     */
    @Test
    public void aSpeakerTheCitedSourceQuotesIsMarkedAsQuoted() {
        AttributionStyle style = balcony(true);
        assertEquals("Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk ohne Speicher nach drei bis fünf "
                        + "Jahren bezahlt gemacht hat (zitiert nach Inoutic) [34].",
                style.paragraph("Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk ohne Speicher nach "
                        + "drei bis fünf Jahren bezahlt gemacht hat [34]."));
        assertEquals("Laut Regional-Photovoltaik haben auch Verschattungen Einfluss auf den tatsächlichen Ertrag [5], "
                        + "wobei laut HTW Berlin vor allem der Standort, die Ausrichtung und mögliche Verschattungen "
                        + "bestimmen, wie hoch der tatsächliche Ertrag ausfällt (zitiert nach n-tv.de) [29].",
                style.paragraph("Laut Regional-Photovoltaik haben auch Verschattungen Einfluss auf den tatsächlichen "
                        + "Ertrag [5], wobei laut HTW Berlin vor allem der Standort, die Ausrichtung und mögliche "
                        + "Verschattungen bestimmen, wie hoch der tatsächliche Ertrag ausfällt [29]."));
        assertEquals("Laut einem Anbieter eines Balkonkraftwerks begrenzt der Wechselrichter die Menge an Solarstrom, "
                        + "die eingespeist wird (zitiert nach Stern) [1], wobei er laut balkonkraftwerk.blog auch "
                        + "begrenzt, wie viel Solarstrom maximal in der Kundenanlage ankommt [7].",
                style.paragraph("Laut einem Anbieter eines Balkonkraftwerks begrenzt der Wechselrichter die Menge an "
                        + "Solarstrom, die eingespeist wird [1], wobei er laut einem Balkonkraftwerk auch begrenzt, "
                        + "wie viel Solarstrom maximal in der Kundenanlage ankommt [7]."));
        assertEquals(3, style.quotesCredited());
    }

    /**
     * The books of 11.12.2026 show the writer the speaker at the end of the sentence (", so …"). The style leaves such a
     * speaker as written: "so" opens an example as often ("so Standort", "so Berlin", "so Verbände"), and four checks
     * found no rule without a model that tells the two apart well enough to put a name or a bracket in. The site's own
     * word after ", so" becomes the name the book gives it only at the end of the sentence, not before a list or a
     * noun phrase.
     */
    @Test
    public void aSpeakerAtTheEndOfTheSentenceStaysAsWritten() {
        AttributionStyle style = balcony(true);
        for (String same : new String[]{
                "Wie hoch der Ertrag ausfällt, bestimmen vor allem Standort und Ausrichtung, so die HTW Berlin [29].",
                "Ein Balkonkraftwerk ist wetterfest, so ein Anbieter [7].",
                "Ein Mikrowechselrichter sitzt direkt am Modul [17], so der Hersteller.",
                "Mehrere Faktoren bestimmen den Ertrag, so Standort [29].",
                "Die neue Norm betrifft mehrere Akteure, so Verbände [5].",
                "Mehrere Anlagen sind möglich, so Solaranlage, Balkonkraftwerk und Windrad [33].",
                "Kleine Anlagen lohnen sich schneller, so das Balkonkraftwerk mit 800 Watt [7]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(0, style.quotesCredited());
        assertEquals(0, style.speakersNamed());
        assertEquals(0, style.sitesNamed());
        assertEquals("In Berlin amortisiert sich eine Anlage meist in drei bis fünf Jahren, so solaranlage.blog [33].",
                style.paragraph("In Berlin amortisiert sich eine Anlage meist in drei bis fünf Jahren, so Solaranlage "
                        + "[33]."));
        assertEquals(1, style.sitesNamed());
        // also "so X weiter" and a marker after the full stop (the fifth check)
        assertEquals("Eine Anlage spart Geld, so solaranlage.blog weiter [33].",
                style.paragraph("Eine Anlage spart Geld, so Solaranlage weiter [33]."));
        assertEquals("In Berlin amortisiert sich eine Anlage in fünf Jahren, so solaranlage.blog. [33]",
                style.paragraph("In Berlin amortisiert sich eine Anlage in fünf Jahren, so Solaranlage. [33]"));
        assertEquals(3, style.sitesNamed());
    }

    /**
     * The review of 11.12.2026: a speaker is one the passage gives the word to, not any word it holds; the subject
     * stands before the verb; a statute or a norm is no speaker.
     */
    @Test
    public void onlyASpeakerThePassageGivesTheWordIsQuoted() {
        AttributionStyle style = balcony(true);
        assertEquals("Laut Angaben der Bundesnetzagentur sind 800 Watt erlaubt (zitiert nach Stern) [1].",
                style.paragraph("Laut Angaben der Bundesnetzagentur sind 800 Watt erlaubt [1]."));
        assertEquals(1, style.quotesCredited());
        for (String same : new String[]{
                // the passage holds "Angaben", not Fraunhofer
                "Laut Angaben von Fraunhofer sind 800 Watt erlaubt [1].",
                // the subject stands behind the verb; "Zudem" is no speaker although the passage holds it
                "Zudem gibt der Hersteller an, dass das Gerät wetterfest ist [17].",
                // a device the passage only names
                "Das Display gibt an, dass der Akku leer ist [17].",
                // a norm with its number
                "Der Anschluss muss gemäß DIN VDE 0100-551 erfolgen [5]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(1, style.quotesCredited());
        // an association a seller's site quotes is quoted, not made the seller
        assertEquals("Laut einem Verband sollte eine Wieland-Steckdose genutzt werden (zitiert nach "
                        + "Regional-Photovoltaik) [5].",
                style.paragraph("Laut einem Verband sollte eine Wieland-Steckdose genutzt werden [5]."));
        assertEquals(0, style.speakersNamed());
        // the site's word in the sentence does not keep its role from becoming its name
        assertEquals("Laut balkonkraftwerk.blog ist ein Balkonkraftwerk wetterfest [7].",
                style.paragraph("Laut einem Anbieter ist ein Balkonkraftwerk wetterfest [7]."));
        assertEquals(1, style.speakersNamed());
    }

    /** A role in place of the name of a maker's own site is that maker; what is not known stays and is counted. */
    @Test
    public void aRoleOfAMakersOwnSiteIsItsNameAndAnUnknownSpeakerStays() {
        AttributionStyle style = balcony(true);
        assertEquals("Laut Ecoflow sitzt der Mikrowechselrichter direkt am Modul [17].",
                style.paragraph("Laut einem Anbieter sitzt der Mikrowechselrichter direkt am Modul [17]."));
        assertEquals(1, style.speakersNamed());
        // a speaker the passage does not hold: nothing is known of it, the sentence stays
        String unknown = "Laut Fraunhofer ist der Mikrowechselrichter wetterfest [17].";
        assertEquals(unknown, style.paragraph(unknown));
        assertEquals(1, style.speakersLeft());
        // a speaker that is the cited source, also under another name, stays
        String own = "Zu den technischen Bestandteilen, die ein Balkonkraftwerk charakterisieren, zählen laut "
                + "Regional-Photovoltaik primär Solarmodule [5].";
        assertEquals(own, style.paragraph(own));
        // without the passages nothing is known of whom a source quotes
        String quoted = "Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk nach drei Jahren rechnet [34].";
        assertEquals(quoted, balcony(false).paragraph(quoted));
    }
    /**
     * The second review of 11.12.2026: a site whose word is a speaker the cited source quotes, a role of a maker's
     * own site that its pages only use as a word, the verb behind a name, the article the word goes with, a statute
     * and an amount of information that are no speakers, and a role that is somebody's.
     */
    @Test
    public void theSecondReviewKeepsWhatIsNoSpeakerAndNamesWhatIs() {
        // a site of the consumer advice centre in the list does not keep inoutic.de from quoting the centre
        Map<Integer, AttributionStyle.Source> withCentre = new LinkedHashMap<Integer, AttributionStyle.Source>();
        withCentre.put(34, new AttributionStyle.Source(INOUTIC, "", true, 3, "Inoutic"));
        withCentre.put(40, new AttributionStyle.Source("https://www.verbraucherzentrale.de/balkonkraftwerk", "", false,
                2, "verbraucherzentrale.de"));
        withCentre.get(34).cites("Ohne Speicher rechnet sich ein Balkonkraftwerk laut Verbraucherzentrale nach drei "
                + "bis fünf Jahren.");
        withCentre.get(40).cites("Die Verbraucherzentrale rät zu einem Balkonkraftwerk mit 800 Watt.");
        AttributionStyle centre = new AttributionStyle(withCentre);
        assertEquals("Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk nach drei bis fünf Jahren "
                        + "rechnet (zitiert nach Inoutic) [34].",
                centre.paragraph("Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk nach drei bis fünf "
                        + "Jahren rechnet [34]."));

        // a maker's site that speaks of sellers in general is the one that speaks
        Map<Integer, AttributionStyle.Source> maker = new LinkedHashMap<Integer, AttributionStyle.Source>();
        maker.put(17, new AttributionStyle.Source(ECOFLOW, "", true, 3, "Ecoflow"));
        maker.get(17).cites("Viele Anbieter werben mit dem Begriff „steckerfertig“. Wir empfehlen, nur Geräte eines "
                + "zertifizierten Anbieters zu kaufen. Der Hersteller betont zudem, dass das Gerät wetterfest ist. "
                + "Das Display zeigt den „Ladestand“ an.");
        AttributionStyle ecoflow = new AttributionStyle(maker);
        assertEquals("Laut Ecoflow sollten nur zertifizierte Geräte gekauft werden [17].",
                ecoflow.paragraph("Laut einem Anbieter sollten nur zertifizierte Geräte gekauft werden [17]."));
        for (String same : new String[]{
                // the subject behind the verb, also with "auch" between
                "Zudem gibt auch der Hersteller an, dass das Gerät wetterfest ist [17].",
                // a device whose word the passage quotes is no speaker
                "Das Display gibt an, dass der Akku leer ist [17]."}) {
            assertEquals(same, ecoflow.paragraph(same));
        }

        // the works council site: the verb of saying behind its word, the article its pages give the word
        Map<Integer, AttributionStyle.Source> council = new LinkedHashMap<Integer, AttributionStyle.Source>();
        council.put(34, new AttributionStyle.Source(BETRIEBSRAT, "", true, 3, "betriebsrat.com"));
        council.put(35, new AttributionStyle.Source(BETRIEBSRAT + "/it", "", true, 3, "betriebsrat.com"));
        council.get(34).cites("Der Betriebsrat hat nach dem BetrVG ein Mitbestimmungsrecht. Laut DSGVO braucht jede "
                + "Verarbeitung eine Rechtsgrundlage.");
        council.get(35).cites("Der Betriebsrat hat ein Mitbestimmungsrecht bei technischen Einrichtungen.");
        AttributionStyle works = new AttributionStyle(council);
        assertEquals("betriebsrat.com betont zudem, dass die Betriebsvereinbarung als Rechtsgrundlage dient [35].",
                works.paragraph("Die Betriebsrat betont zudem, dass die Betriebsvereinbarung als Rechtsgrundlage "
                        + "dient [35]."));
        assertEquals("betriebsrat.com erklärt, die Betriebsvereinbarung diene als Rechtsgrundlage [35].",
                works.paragraph("Die Betriebsrat erklärt, die Betriebsvereinbarung diene als Rechtsgrundlage [35]."));
        assertEquals("betriebsrat.com empfiehlt, die Einführung in einer Betriebsvereinbarung zu regeln [35].",
                works.paragraph("Die Betriebsrat empfiehlt, die Einführung in einer Betriebsvereinbarung zu regeln "
                        + "[35]."));
        for (String same : new String[]{
                // the word with the article its pages give it is the works council
                "Der Betriebsrat erklärt, dass er der Einführung nicht zustimmt [34].",
                // a statute is no speaker the site quotes
                "Laut BetrVG muss der Betriebsrat zustimmen [34].",
                "Gemäß der DSGVO dürfen Daten nur mit einer Rechtsgrundlage verarbeitet werden [34].",
                // the works council of somebody is no site
                "Laut dem Betriebsrat des Unternehmens ist die Maßnahme unzulässig [34].",
                "Nach Angaben des Betriebsrats der Firma wurde die Einführung abgelehnt [34]."}) {
            assertEquals(same, works.paragraph(same));
        }
        assertEquals(0, works.quotesCredited());

        // "Angaben" alone names nobody
        AttributionStyle style = balcony(true);
        for (String same : new String[]{
                "Laut eigenen Angaben sind 800 Watt erlaubt [1].",
                "Laut Angaben auf der Website sind 800 Watt erlaubt [1].",
                "Laut Angaben sind 800 Watt erlaubt [1]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(0, style.quotesCredited());
        assertEquals(0, style.sitesNamed());
    }
    /**
     * The third review of 11.12.2026: a seller's site passes on the maker's word, a source is no speaker it quotes under
     * its short name, the subject of a clause after the site word, a body that speaks by a short name of its own, a
     * quotation behind a colon, the article a site's word takes, a speaker the passage names in other frames.
     */
    @Test
    public void theThirdReviewCreditsWhoIsQuotedAndKeepsTheSourceItself() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(1, new AttributionStyle.Source(STERN, "", false, 2, "Stern"));
        sources.put(3, new AttributionStyle.Source("https://www.umweltbundesamt.de/balkonkraftwerke", "", false, 1,
                "Umweltbundesamt"));
        sources.put(5, new AttributionStyle.Source(REGIONAL, "", true, 3, "Regional-Photovoltaik"));
        sources.put(7, new AttributionStyle.Source(BLOG, "", true, 3, "balkonkraftwerk.blog"));
        sources.put(8, new AttributionStyle.Source("https://www.priwatt.de/speicher", "", true, 3, "Priwatt"));
        sources.put(9, new AttributionStyle.Source("https://www.bsi.bund.de/wearables", "", false, 1, "Bsi"));
        sources.put(12, new AttributionStyle.Source("https://www.tagesschau.de/wirtschaft/wearables", "", false, 2,
                "Tagesschau"));
        sources.put(17, new AttributionStyle.Source(ECOFLOW, "", true, 3, "Ecoflow"));
        sources.put(34, new AttributionStyle.Source(INOUTIC, "", true, 3, "Inoutic"));
        sources.put(35, new AttributionStyle.Source(BETRIEBSRAT, "", true, 3, "betriebsrat.com"));
        sources.put(40, new AttributionStyle.Source("https://www.verbraucherzentrale.de/balkonkraftwerk", "", false, 2,
                "verbraucherzentrale.de"));
        sources.get(1).cites("Andreas Müller vom VDE: „Balkonkraftwerke sind sicher.“");
        sources.get(3).cites("Das UBA empfiehlt, beim Kauf auf das Prüfzeichen zu achten. Ein Balkonkraftwerk spart "
                + "nach Berechnungen des UBA rund 300 Kilogramm CO2 im Jahr.");
        sources.get(5).cites("Der Verband der Elektrotechnik, Elektronik und Informationstechnik (VDE) empfiehlt eine "
                + "Wieland-Steckdose.");
        sources.get(7).cites("Der Wechselrichter macht aus dem Gleichstrom Wechselstrom.");
        sources.get(8).cites("Laut Hersteller hält der Speicher 6000 Ladezyklen. Nach Angaben des Herstellers ist er "
                + "bis minus 20 Grad nutzbar.");
        sources.get(9).cites("Das Bundesamt für Sicherheit in der Informationstechnik (BSI) empfiehlt, die "
                + "Standardpasswörter sofort zu ändern.");
        sources.get(12).cites("Laut DGB nutzt bereits jeder dritte Betrieb Wearables. „Die Beschäftigten müssen "
                + "geschützt werden“, sagt eine DGB-Sprecherin.");
        sources.get(17).cites("EcoFlow stellt einen neuen Speicher vor. Das Unternehmen betont, dass der Speicher bis "
                + "minus 20 Grad arbeitet.");
        sources.get(34).cites("Wie die Verbraucherzentrale betont, rechnet sich ein Balkonkraftwerk ohne Speicher nach "
                + "drei bis fünf Jahren.");
        sources.get(35).cites("Der Arbeitgeber muss die Beschäftigten informieren.");
        sources.get(40).cites("Die Verbraucherzentrale rät zu Geräten mit 800 Watt. Nach Einschätzung der "
                + "Verbraucherzentrale lohnt sich die Anlage.");
        AttributionStyle style = new AttributionStyle(sources);

        // a seller's site passes on the maker's word, a shop's site the association's
        assertEquals("Laut Hersteller hält der Speicher 6000 Ladezyklen (zitiert nach Priwatt) [8].",
                style.paragraph("Laut Hersteller hält der Speicher 6000 Ladezyklen [8]."));
        assertEquals("Laut einem Verband sollte eine Wieland-Steckdose genutzt werden (zitiert nach "
                        + "Regional-Photovoltaik) [5].",
                style.paragraph("Laut einem Verband sollte eine Wieland-Steckdose genutzt werden [5]."));
        // a union a news site quotes, and a person it quotes behind a colon
        assertEquals("Laut DGB nutzt bereits jeder dritte Betrieb Wearables (zitiert nach Tagesschau) [12].",
                style.paragraph("Laut DGB nutzt bereits jeder dritte Betrieb Wearables [12]."));
        assertEquals("Laut Andreas Müller vom VDE sind Balkonkraftwerke sicher (zitiert nach Stern) [1].",
                style.paragraph("Laut Andreas Müller vom VDE sind Balkonkraftwerke sicher [1]."));
        // a speaker the passage names in a frame of its own
        assertEquals("Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk ohne Speicher nach drei bis fünf "
                        + "Jahren rechnet (zitiert nach Inoutic) [34].",
                style.paragraph("Die Verbraucherzentrale gibt an, dass sich ein Balkonkraftwerk ohne Speicher nach "
                        + "drei bis fünf Jahren rechnet [34]."));
        // the site word with the subject of its clause behind it
        assertEquals("Der Wechselrichter ist das Herzstück, wobei laut balkonkraftwerk.blog der Wechselrichter auch "
                        + "die Einspeisung begrenzt [7].",
                style.paragraph("Der Wechselrichter ist das Herzstück, wobei laut Balkonkraftwerk der Wechselrichter "
                        + "auch die Einspeisung begrenzt [7]."));
        assertEquals("Daher muss laut betriebsrat.com der Arbeitgeber die Beschäftigten informieren [35].",
                style.paragraph("Daher muss laut Betriebsrat der Arbeitgeber die Beschäftigten informieren [35]."));
        for (String same : new String[]{
                // the source itself by its short name, by a name its passage gives that short name, as "das
                // Unternehmen" on its own page
                "Das UBA empfiehlt, beim Kauf auf das Prüfzeichen zu achten [3].",
                "Laut UBA spart ein Balkonkraftwerk rund 300 Kilogramm CO2 im Jahr [3].",
                "Laut dem Bundesamt für Sicherheit in der Informationstechnik sollten Standardpasswörter sofort "
                        + "geändert werden [9].",
                "Das Unternehmen betont, dass der Speicher bis minus 20 Grad arbeitet [17].",
                // the article the passages give the word: the organisation, not the site
                "Die Verbraucherzentrale rät, auf Geräte mit 800 Watt zu setzen [40]."}) {
            assertEquals(same, style.paragraph(same));
        }
    }

    /**
     * The Hanse book of 11.12.2026 (package A, run 1) left nine speakers that are no source. The book names here are
     * those {@link SourceNames} gives now: hanse.org by its host, as "Hanse" is the word the book is about;
     * geschichtsbuch.hamburg.de by its host, as "Hamburg" is the city; unserevorfahren.de by its own name.
     */
    private static AttributionStyle hanse() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(2, new AttributionStyle.Source("https://www.unserevorfahren.de/hanse-geschichte", "", false, 3,
                "Unserevorfahren"));
        sources.put(11, new AttributionStyle.Source("https://www.sofatutor.com/geschichte/hanse", "", false, 3,
                "Sofatutor"));
        sources.put(12, new AttributionStyle.Source("https://www.geschichte-lernen.example/hanse", "", false, 3,
                "Geschichte-Lernen"));
        sources.put(24, new AttributionStyle.Source("https://www.hanse.org/geschichte", "", false, 3, "hanse.org"));
        sources.put(30, new AttributionStyle.Source("https://geschichtsbuch.hamburg.de/epochen/hanse",
                "Geschichtsbuch Hamburg", false, 2, "geschichtsbuch.hamburg.de"));
        // a heading in capitals, and a reported sentence with "Die" in it: without the rule on articles "DIE" would
        // be a speaker this passage quotes
        sources.get(2).cites("DIE HANSE: Die Anfänge. Kaufleute aus Lübeck schlossen sich zu einer Gemeinschaft "
                + "zusammen. „Die Anfänge liegen im Dunkeln“, sagt die Autorin.");
        // "gab … an den Küsten": a preposition, no "gibt … an"
        sources.get(11).cites("Die Hanse gab ihren Mitgliedern Schutz an den Küsten der Ostsee. Nur Mitglieder "
                + "durften in den Kontoren handeln.");
        sources.get(12).cites("Die Hanse teilte den Städten mit, dass der Handel mit Flandern ruht.");
        sources.get(24).cites("Der Bund gab seinen Mitgliedern Schutz.");
        sources.get(30).cites("Hamburg trat der Hanse im 13. Jahrhundert bei.");
        return new AttributionStyle(sources, true).subject("Die Geschichte der Hanse");
    }

    /**
     * A site's word that is the subject of the book or a city takes the site's host; another source's name after
     * "laut" for a claim of a source that does not name it takes the cited source's name; the subject of the book as
     * a speaker stays as it is and is counted: no pattern tells it from a law or a court of a law book's title.
     */
    @Test
    public void aSiteWordIsTheHostAnotherSourcesNameIsTheSourceThatSaysItAndTheSubjectIsCounted() {
        AttributionStyle style = hanse();
        for (String same : new String[]{
                "Laut der Hanse durften nur Mitglieder in den Kontoren handeln [11].",
                "Nur Mitglieder durften, laut der Hanse, in den Kontoren handeln [11]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(2, style.speakersLeft());
        // each site word by the groups behind it up to the next speaker: the subject before [11] stays, the site's
        // word before hanse.org [24] becomes its host
        assertEquals("Laut der Hanse schlossen sich die Kaufleute zusammen [11], wobei laut hanse.org der Bund "
                        + "Schutz gab [24].",
                style.paragraph("Laut der Hanse schlossen sich die Kaufleute zusammen [11], wobei laut Hanse der Bund "
                        + "Schutz gab [24]."));
        assertEquals(1, style.sitesNamed());
        assertEquals("the subject before [11] is read against [11], although hanse.org follows", 3,
                style.speakersLeft());
        assertEquals("Laut geschichtsbuch.hamburg.de trat die Stadt im 13. Jahrhundert bei [30].",
                style.paragraph("Laut Hamburg trat die Stadt im 13. Jahrhundert bei [30]."));
        assertEquals(2, style.sitesNamed());
        // another source of the book after "laut" or "nach Angaben"
        assertEquals("Laut Unserevorfahren schlossen sich Kaufleute aus Lübeck zusammen [2].",
                style.paragraph("Laut Sofatutor schlossen sich Kaufleute aus Lübeck zusammen [2]."));
        assertEquals("Nach Angaben von Unserevorfahren schlossen sich Kaufleute zusammen [2].",
                style.paragraph("Nach Angaben vom Sofatutor schlossen sich Kaufleute zusammen [2]."));
        assertEquals(2, style.speakersNamed());
        // never as the subject of a verb of saying: that would make the cited source say what it reports
        String subject = "Sofatutor erklärt, dass sich Kaufleute aus Lübeck zusammenschlossen [2].";
        assertEquals(subject, style.paragraph(subject));
        assertEquals(2, style.speakersNamed());
        assertEquals(0, style.quotesCredited());
    }

    /**
     * The Hanse books of 11.12.2026: the writer put the word for what it was given in place of the source, "laut der
     * Passage … [10]" (the third run), "laut den Beschreibungen" and "laut der Beschreibung der Handelsgemeinschaft"
     * (run 2). One source behind it: its name. A word with its owner behind it, or a group of several sources, stays.
     */
    @Test
    public void aWordForWhatTheWriterWasGivenIsTheCitedSource() {
        AttributionStyle style = hanse();
        assertEquals("Die Kaufleute bemühten sich laut Sofatutor um Privilegien beim Handel [11].",
                style.paragraph("Die Kaufleute bemühten sich laut der Passage um Privilegien beim Handel [11]."));
        assertEquals("Laut Sofatutor versorgte die Hanse den Osten mit Salz [11].",
                style.paragraph("Laut den Beschreibungen versorgte die Hanse den Osten mit Salz [11]."));
        assertEquals("Laut Unserevorfahren schlossen sich Kaufleute aus Lübeck zusammen [2].",
                style.paragraph("Laut dem zitierten Text schlossen sich Kaufleute aus Lübeck zusammen [2]."));
        assertEquals(3, style.speakersNamed());
        for (String same : new String[]{
                "Laut der Beschreibung der Handelsgemeinschaft versorgte die Hanse den Osten mit Salz [11].",
                "Laut der Beschreibung von Planet Wissen ruhte der Handel mit Flandern [11].",
                "Laut einer Quelle aus Lübeck ruhte der Handel mit Flandern [11].",
                "Laut der Passage schlossen sich Kaufleute zusammen [11, 2]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(3, style.speakersNamed());
    }

    /** What the style cannot tell stays, counted; a subject the source gives the word is quoted. */
    @Test
    public void aSubjectTheSourceGivesTheWordIsQuotedAndAHeadingStays() {
        AttributionStyle style = hanse();
        assertEquals("Laut der Hanse ruhte der Handel mit Flandern (zitiert nach Geschichte-Lernen) [12].",
                style.paragraph("Laut der Hanse ruhte der Handel mit Flandern [12]."));
        assertEquals(1, style.quotesCredited());
        for (String same : new String[]{
                // a heading of the source in capitals, behind a colon
                "Laut DIE HANSE: Die Anfänge schlossen sich Kaufleute zusammen [2].",
                // two sources: whose claim is it
                "Laut der Hanse schlossen sich die Kaufleute zusammen [11, 2].",
                // a historical group, no source
                "Laut norddeutscher Kaufleute war der Handel frei [11, 2]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(3, style.speakersLeft());
        assertEquals(0, style.speakersNamed());
        // the source's own name stays
        String own = "Laut Unserevorfahren schlossen sich Kaufleute zusammen [2].";
        assertEquals(own, style.paragraph(own));
        assertEquals(1, style.quotesCredited());
    }

    /**
     * The review of B3: in a book on a law or on a body, the word of the title after "laut" or "gemäß" is a statute
     * or a speaker the source quotes; nothing puts the citing site in its place.
     */
    @Test
    public void aLawOrABodyOfTheTitleIsNoSourceToPutIn() {
        Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
        sources.put(3, new AttributionStyle.Source("https://www.haufe.de/personal/arbeitsrecht/gesundheitsdaten",
                "Haufe", false, 2, "Haufe"));
        sources.put(12, new AttributionStyle.Source("https://www.tagesschau.de/inland/kameras", "", false, 2,
                "Tagesschau"));
        sources.put(29, new AttributionStyle.Source("https://www.umweltbundesamt.de/balkonkraftwerk",
                "Umweltbundesamt", false, 1, "Umweltbundesamt"));
        sources.get(3).cites("Gesundheitsdaten gehören nach Art. 9 DSGVO zu den besonderen Kategorien. Die DSGVO "
                + "verlangt dafür eine ausdrückliche Einwilligung.");
        sources.get(12).cites("Wie der Betriebsrat mitteilte, sind die Kameras in den Pausenräumen unzulässig. Das UBA "
                + "empfiehlt, beim Kauf auf das Prüfzeichen zu achten.");
        AttributionStyle law = new AttributionStyle(sources, true).subject("Die DSGVO im Betrieb");
        String statute = "Gemäß der DSGVO dürfen Gesundheitsdaten nur mit Einwilligung verarbeitet werden [3].";
        assertEquals(statute, law.paragraph(statute));
        AttributionStyle body = new AttributionStyle(sources, true).subject("Der Betriebsrat in der Arbeitswelt");
        assertEquals("Laut Betriebsrat sind die Kameras in den Pausenräumen unzulässig (zitiert nach Tagesschau) [12].",
                body.paragraph("Laut Betriebsrat sind die Kameras in den Pausenräumen unzulässig [12]."));
        // a source of the book as the subject of a verb of saying, quoted by another: stays
        String quoted = "Das Umweltbundesamt empfiehlt, beim Kauf auf das Prüfzeichen zu achten [12].";
        assertEquals(quoted, body.paragraph(quoted));
        assertEquals(0, law.speakersNamed() + body.speakersNamed());
    }

    /**
     * The review of B3: a seller's site that passes on the maker's word with "schätzt", "hält … für", "Wie … mitteilt"
     * or "gibt … an" far behind the verb quotes the maker; the claim does not become the seller's.
     */
    @Test
    public void aSellerQuotesTheMakerWithAnyVerbOfSaying() {
        for (String passage : new String[]{
                "Der Hersteller schätzt die Lebensdauer des Speichers auf 6000 Ladezyklen.",
                "Der Hersteller hält 6000 Ladezyklen für realistisch.",
                "Wie der Hersteller mitteilt, hält der Speicher 6000 Ladezyklen.",
                "Der Hersteller gibt für den Speicher bei sachgemäßer Nutzung und Temperaturen zwischen 0 und 40 Grad "
                        + "eine Lebensdauer von 6000 Ladezyklen an."}) {
            Map<Integer, AttributionStyle.Source> sources = new LinkedHashMap<Integer, AttributionStyle.Source>();
            sources.put(8, new AttributionStyle.Source("https://www.priwatt.de/speicher", "", true, 3, "Priwatt"));
            sources.get(8).cites(passage);
            assertEquals(passage, "Laut Hersteller hält der Speicher 6000 Ladezyklen (zitiert nach Priwatt) [8].",
                    new AttributionStyle(sources, true).paragraph("Laut Hersteller hält der Speicher 6000 Ladezyklen "
                            + "[8]."));
        }
    }
}
