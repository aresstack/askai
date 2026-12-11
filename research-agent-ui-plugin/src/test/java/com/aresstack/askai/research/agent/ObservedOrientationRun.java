package com.aresstack.askai.research.agent;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * The search sequence of a live Concept phase run, as test data. The chat turn offered one orientation search per
 * mission theme; after every search the review answered with suggestions that narrowed into that search's
 * material. With the review's list replacing the whole list, the run searched the first two themes and then only
 * the review's narrower angles: the fourth theme (the decline) was never searched.
 */
public final class ObservedOrientationRun {

    /** The chat turn's offer (offer_searches), one search per mission theme, in the offered order. */
    public static final List<String> ORIENTATION = Collections.unmodifiableList(Arrays.asList(
            "Hanse Entstehung Organisation Überblick",
            "Hanse Handelsgüter Warenströme Nordsee Ostsee",
            "Hanse Städte Recht Lübeck Hansetag",
            "Niedergang der Hanse Ursachen Nachwirkung"));

    /** The fourth theme, the one the run never searched. */
    public static final String FOURTH_THEME = ORIENTATION.get(3);

    /**
     * The review's suggestion list after search 1, 2, ... in order. Rounds 1 to 5 and the first entry of round 6 are
     * the lists of the live run; the rest of round 6 and rounds 7 and 8 are made-up entries in the same narrowing
     * style, because the record of the run ends there.
     */
    public static final List<List<String>> REVIEWS = Collections.unmodifiableList(Arrays.asList(
            Arrays.asList("Hanse Handelsgüter Warenströme Nordsee Ostsee",
                    "Hanse Kontore Nowgorod Brügge London Bergen",
                    "Hanse Hansetag Lübeck Entscheidungsprozesse"),
            Arrays.asList("Hanse Handelsgüter Getreide Salz Fisch Details",
                    "Hanse Städtebund vs lose Mitglieder Struktur",
                    "Hanse Kontore Handelsniederlassungen Warenfluss"),
            Arrays.asList("Hanse Kontore London Bergen Nowgorod Details",
                    "Frieden von Stralsund 1370 Bedeutung Hanse",
                    "Mittelalterliche Fischerei Fastenregeln Auswirkungen"),
            Arrays.asList("Hanse Rechtsstatus Kontore Siegel",
                    "Entwicklung Fernkaufleute zu Städtebund Hanse",
                    "Hanse Schutz gegen Seeräuber Mittelalter"),
            Arrays.asList("Heinrich Sudermann Hanse Bedeutung",
                    "Hanse Piraterie Kaperbriefe Mittelalter",
                    "Einfluss Schwarzer Tod auf Hansehandel"),
            Arrays.asList("Hanse Syndicus Aufgaben diplomatische Verträge",
                    "Hanse Gesandtschaften Verhandlungen Dänemark",
                    "Hanse Tagfahrten Rezesse Überlieferung"),
            Arrays.asList("Hanse Diplomatie Utrechter Frieden 1474",
                    "Hanse Kontor London Stalhof Privilegien",
                    "Mittelniederdeutsch Schriftsprache Hansezeit"),
            Arrays.asList("Utrechter Frieden 1474 Folgen Hanse",
                    "Hanse Kaufmannsgilden Bruderschaften",
                    "Hanse Münzwesen Lübecker Mark")));

    /** The offer as the offer_searches tool receives it. */
    public static String orientationJson() {
        StringBuilder json = new StringBuilder("[");
        for (int i = 0; i < ORIENTATION.size(); i++) {
            json.append(i > 0 ? "," : "").append("{\"query\":\"").append(ORIENTATION.get(i))
                .append("\",\"purpose\":\"theme ").append(i + 1).append("\"}");
        }
        return json.append(']').toString();
    }

    private ObservedOrientationRun() {
    }
}
