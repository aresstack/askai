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
     * The books of 11.12.2026 show the writer the speaker at the end of the sentence (", so …"). Such a speaker is read
     * as one in front: somebody the source quotes gets the bracket, before the marker group behind it or before the
     * one in front of it; a role of a maker's own site becomes its name; the cited source itself, a word that is no
     * name ("so dass") and somebody the passage does not give the word stay. A role word before a figure is a speaker
     * as well ("Laut Hersteller 800 Watt …"); a norm with its number is none.
     */
    @Test
    public void aSpeakerAtTheEndOfTheSentenceIsReadAsOneInFront() {
        AttributionStyle style = balcony(true);
        assertEquals("Wie hoch der Ertrag ausfällt, bestimmen vor allem Standort und Ausrichtung, so die HTW Berlin "
                        + "(zitiert nach n-tv.de) [29].",
                style.paragraph("Wie hoch der Ertrag ausfällt, bestimmen vor allem Standort und Ausrichtung, so die "
                        + "HTW Berlin [29]."));
        assertEquals("Wie hoch der Ertrag ausfällt, bestimmen vor allem Standort und Ausrichtung (zitiert nach "
                        + "n-tv.de) [29], so die HTW Berlin.",
                style.paragraph("Wie hoch der Ertrag ausfällt, bestimmen vor allem Standort und Ausrichtung [29], so "
                        + "die HTW Berlin."));
        assertEquals(2, style.quotesCredited());
        assertEquals("Ein Balkonkraftwerk ist wetterfest, so balkonkraftwerk.blog [7].",
                style.paragraph("Ein Balkonkraftwerk ist wetterfest, so ein Anbieter [7]."));
        assertEquals("Ein Mikrowechselrichter sitzt direkt am Modul [17], so Ecoflow.",
                style.paragraph("Ein Mikrowechselrichter sitzt direkt am Modul [17], so der Hersteller."));
        assertEquals(2, style.speakersNamed());
        for (String same : new String[]{
                // the cited source itself
                "Ein Balkonkraftwerk besteht vor allem aus Solarmodulen, so Regional-Photovoltaik [5].",
                // no name behind "so"
                "Der Wechselrichter begrenzt die Einspeisung, so dass das Netz geschützt ist [7].",
                // two speakers: no one of them is read
                "Ein Mikrowechselrichter ist wetterfest, so Ecoflow und Stern [17].",
                // "so" before a list, a noun with its article, a tag in the middle of the sentence
                "Den Ertrag bestimmen mehrere Faktoren, so Standort, Ausrichtung und Verschattung [29].",
                "Ohne Speicher rechnet sich ein Balkonkraftwerk nach drei bis fünf Jahren, so die Faustregel [34].",
                "Ein Balkonkraftwerk sollte nach Süden ausgerichtet sein, so die Empfehlung [17].",
                "Der Wechselrichter begrenzt die Menge an Solarstrom, die ins Netz geht [1], so ein Anbieter, und ein "
                        + "Mikrowechselrichter sitzt direkt am Modul [17].",
                "Ein Mikrowechselrichter sitzt direkt am Modul [17], so der Hersteller, und der Wechselrichter wandelt "
                        + "Gleichstrom in Wechselstrom um [1].",
                // a norm with its number
                "Der Anschluss muss gemäß DIN VDE 0100-551 erfolgen [5]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(2, style.quotesCredited());
        assertEquals(2, style.speakersNamed());
        assertEquals("none of these is a speaker left as it was", 0, style.speakersLeft());
        // the third check of 11.12.2026: a role word with a name behind it is that name, at the end as in front; a
        // name that starts with a digit is no figure to put a name before; a site word before a list or a noun phrase
        // stays
        for (String same : new String[]{
                "Ein Mikrowechselrichter ist wetterfest, so Hersteller Huawei [17].",
                "Ein Mikrowechselrichter ist wetterfest, so der Hersteller Huawei [17].",
                "Ein Mikrowechselrichter ist wetterfest [17], so Hersteller Huawei.",
                "Laut Hersteller Huawei ist ein Mikrowechselrichter wetterfest [17]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(4, style.speakersLeft());
        for (String same : new String[]{
                "Laut Hersteller 3M ist die Schutzbrille kratzfest [17].",
                "Gemäß Anbieter 1&1 ist der Anschluss schnell [17].",
                "Mehrere Anlagen sind möglich, so Solaranlage, Balkonkraftwerk und Windrad [33].",
                "Kleine Anlagen lohnen sich schneller, so das Balkonkraftwerk mit 800 Watt [7]."}) {
            assertEquals(same, style.paragraph(same));
        }
        assertEquals(2, style.speakersNamed());
        assertEquals(0, style.sitesNamed());
        style = balcony(true);
        // somebody the passage does not give the word stays, and is counted
        int left = style.speakersLeft();
        String unknown = "Der Wechselrichter wandelt Gleichstrom in Wechselstrom um, so Fraunhofer [1].";
        assertEquals(unknown, style.paragraph(unknown));
        assertEquals(left + 1, style.speakersLeft());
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
}
