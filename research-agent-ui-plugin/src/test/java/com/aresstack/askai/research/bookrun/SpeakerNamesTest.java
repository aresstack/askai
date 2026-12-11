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
}
