package com.aresstack.askai.research.planwriter;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * {@link TextShape} on the sentences of the book on balcony power plants of 10.12.2026 (bkw1), the weaknesses its
 * reader found and the sentences around them that are of a good shape.
 */
public class TextShapeTest {

    /** 1.1, first sentence: one statement, once per source. */
    static final String HEART = "Der Wechselrichter ist das Herzstück der Anlage [1], das Herzstück des "
            + "Balkonkraftwerks [2, 3] und das technische Herzstück jedes Balkonkraftwerks [4], wobei laut "
            + "Balkonkraftbuddy das Bauteil gleichzeitig mit den meisten Missverständnissen verbunden ist [3].";
    /** 1.1, second sentence: the last part says the first again. */
    static final String CURRENT = "Der Wechselrichter wandelt den von den Solarmodulen erzeugten Gleichstrom in "
            + "Wechselstrom um [1, 2, 4, 5, 6], wobei laut Regional-Photovoltaik dieser Prozess die Umwandlung in "
            + "haushaltsüblichen Wechselstrom beinhaltet [5] und laut Balkonkraftwerk aus dem Gleichstrom Wechselstrom "
            + "gemacht wird [7].";
    /** 1.1: two parts on the inverter's limit, the second on what arrives, not on what is fed in. */
    static final String LIMIT = "Laut einem Anbieter eines Balkonkraftwerks begrenzt der Wechselrichter die Menge an "
            + "Solarstrom, die eingespeist wird [1], wobei er laut einem Balkonkraftwerk auch begrenzt, wie viel "
            + "Solarstrom maximal in der Kundenanlage ankommt [7].";
    /** 2.3, its first sentence once the one before it went as a repeat of 2.2. */
    static final String REFUSAL = "Eine Verweigerung dieser Erlaubnis durch Vermieter oder "
            + "Wohnungseigentümergemeinschaften ist nur noch unter Vorliegen triftiger Gründe zulässig [24].";
    /** 2.3, its second sentence. */
    static final String REASONS = "Zu solchen berechtigten Ablehnungsgründen zählen beispielsweise der Denkmalschutz, "
            + "die Gewährleistung der Sicherheit oder die Vermeidung massiver Eingriffe in die Bausubstanz [24].";
    /** 2.3, the first sentence the run dropped as a repeat of 2.2. */
    static final String CLAIM = "Mieter und Wohnungseigentümer verfügen grundsätzlich über einen Rechtsanspruch auf "
            + "die Erteilung der Zustimmung für die Installation eines Balkonkraftwerks [24].";
    /** 4.1: two constructions in one sentence. */
    static final String BLEND = "Während der klassische Einsatz erfolgt das System am Balkongeländer, so n-tv.de an, "
            + "dass auch andere Orte wie die Fassade, die Terrasse, eine Hauswand oder Garagen- und Flachdächer infrage "
            + "kommen [29].";

    @Test
    public void oneStatementOncePerSourceIsFoundAndTwoStatementsAreNot() {
        assertTrue(TextShape.restates(HEART));
        assertTrue("the last part says what the first said", TextShape.restates(CURRENT));
        // the parts say two things of one subject: what is fed in, what arrives
        assertFalse(TextShape.restates(LIMIT));
        // a figure of its own, a word that sets the part against the one before
        assertFalse(TextShape.restates("In Deutschland dürfen Balkonkraftwerke 800 Watt einspeisen [1], in "
                + "Österreich 800 Watt und mehr bei Anmeldung von 2000 Watt [2]."));
        assertFalse(TextShape.restates("Mieter haben einen Anspruch auf die Zustimmung [1], Eigentümer dagegen "
                + "keinen Anspruch auf die Zustimmung [2]."));
        // one marker, no parts to compare
        assertFalse(TextShape.restates("Laut Balkonstrom wird die eigentliche Leistung des Balkonkraftwerks durch den "
                + "Wechselrichter begrenzt, wobei dieser aktuell bis zu 800 Watt Wechselstrom einspeisen darf [8]."));
        // who speaks is no content: two speakers of one statement do not repeat it
        assertFalse(TextShape.restates("Laut einem Balkonkraftwerk [7] und laut Balkonstrom [8] ist es wichtig, "
                + "zwischen der Modulleistung und der Wechselrichterleistung zu unterscheiden."));
        assertEquals(Arrays.asList("wechselrichter", "herzstück", "anlage"),
                Arrays.asList(TextShape.content("Der Wechselrichter ist das Herzstück der Anlage ").toArray()));
        assertEquals(Collections.singleton("prozess"), TextShape.content("wobei laut Regional-Photovoltaik dieser "
                + "Prozess"));
    }

    @Test
    public void aSentenceThatRefersBackIsFoundAndOnlyThePlainWordsTakeItOutWithTheOneBefore() {
        assertTrue(TextShape.pointsBack(REFUSAL));
        assertTrue(TextShape.pointsBack(REASONS));
        assertTrue(TextShape.pointsBack("Dies gilt auch für Eigentümer [24]."));
        assertTrue(TextShape.pointsBack("Nach Angaben von EcoFlow wird dies als Pluspunkt bewertet [17]."));
        assertFalse(TextShape.pointsBack(CLAIM));
        assertFalse("a demonstrative after the first comma refers to its own sentence", TextShape.pointsBack(
                "Der Wechselrichter wandelt Gleichstrom in Wechselstrom um, wobei dieser Prozess verlustarm ist [5]."));
        assertFalse(TextShape.pointsBack("Ein Diesel-Generator ersetzt kein Balkonkraftwerk [3]."));

        // what goes out with an unprinted sentence before it: the plain words only
        assertTrue(TextShape.pointsBackPlainly("Dies gilt auch für Eigentümer [24]."));
        assertTrue(TextShape.pointsBackPlainly("Dabei bleibt die Steckdose dieselbe [3]."));
        assertFalse(TextShape.pointsBackPlainly(REFUSAL));
        assertFalse(TextShape.pointsBackPlainly("Zudem ermöglichen diese Geräte die Messung der Luftqualität [1]."));
    }

    @Test
    public void twoConstructionsInOneSentenceAreFoundAndCorrectSentencesAreNot() {
        assertTrue(TextShape.blended(BLEND));
        assertTrue("a subordinate clause whose verb stands second", TextShape.blended("Obwohl der Vermieter "
                + "verweigert die Zustimmung nur selten, müssen Mieter einen Antrag stellen [24]."));
        assertFalse(TextShape.blended("Laut Solarspeicher24 ist es zudem möglich, ein Balkonkraftwerk am Geländer zu "
                + "befestigen, ohne dass Bohrungen erforderlich sind [14]."));
        assertFalse(TextShape.blended("Wenn der Vermieter zustimmt, darf das Balkonkraftwerk am Geländer hängen [24]."));
        assertFalse(TextShape.blended("Die Anlage darf 800 Watt einspeisen, so der Hersteller, und mehr nicht [3]."));
        assertFalse("Während as a preposition opens no clause", TextShape.blended("Während der Einspeisung bleibt "
                + "der Zähler stehen [4]."));
        assertFalse(TextShape.blended("Wenn sich die Lage der Module ändert, sinkt der Ertrag [5]."));
        assertFalse(TextShape.blended(CLAIM));
    }
}
