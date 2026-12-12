package com.aresstack.askai.research.planwriter;

import com.aresstack.askai.research.runtime.writer.CitationValidator;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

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

    /** Section 2.1 of book A of the closing run (A19): one rule in six sentences in a row, one per source. */
    static final String ONE_RULE_SIX_TIMES = "Die Anmeldepflichten für Balkonkraftwerke gegenüber dem zuständigen "
            + "Netzbetreiber unterliegen spezifischen gesetzlichen Regelungen [10, 29]. In vielen Fällen reicht der "
            + "Eintrag im Marktstammdatenregister aus, so Mini-Solar [34]. Laut Balkonkraftwerk-Hero entfällt die "
            + "separate Meldung beim Netzbetreiber also unter der Bedingung, dass die Leistungsgrenzen eingehalten "
            + "werden und auf eine Einspeisevergütung verzichtet wird [35]. Laut Energie-Experten ist eine Anmeldung "
            + "beim Netzbetreiber seit 2024 nicht mehr nötig [10]. Laut Mini-Solar entfällt die separate Anmeldung "
            + "beim Netzbetreiber in vielen Fällen, da der Eintrag im Marktstammdatenregister ausreicht [34]. Laut "
            + "Solartechnik-Helfer ist die gesonderte Anmeldung beim Netzbetreiber seit dem Solarpaket I von 2024 "
            + "nicht mehr erforderlich [36]. Laut Solar-Fachberater entfällt die frühere zusätzliche Anmeldung beim "
            + "Netzbetreiber für Steckersolargeräte [37]. Laut Bundesnetzagentur entfällt die Verpflichtung zur "
            + "Meldung beim Netzbetreiber für Steckersolargeräte innerhalb der genannten Leistungsgrenzen bei "
            + "unentgeltlicher Abnahme [33].\n\nDie Registrierung erfolgt im Marktstammdatenregister der "
            + "Bundesnetzagentur [32, 33].";

    @Test
    public void neighbouringSentencesThatSayOneRuleOncePerSourceAreOneRun() {
        List<List<CitationValidator.Sentence>> runs = PlanSectionWriter.sameStatementRuns(ONE_RULE_SIX_TIMES);
        assertEquals(1, runs.size());
        assertEquals(6, runs.get(0).size());
        assertTrue(runs.get(0).get(0).getText().startsWith("Laut Balkonkraftwerk-Hero"));
        assertTrue(runs.get(0).get(5).getText().startsWith("Laut Bundesnetzagentur"));

        assertTrue(TextShape.sameStatement("Laut Energie-Experten ist eine Anmeldung beim Netzbetreiber seit 2024 "
                + "nicht mehr nötig [10].", "Laut Solartechnik-Helfer ist die gesonderte Anmeldung beim Netzbetreiber "
                + "seit dem Solarpaket I von 2024 nicht mehr erforderlich [36]."));
        for (String[] two : new String[][]{
                // another figure, a contrast, another statement on the same thing
                {"Die Preise liegen zwischen 300 und 500 Euro [3].", "Die Preise liegen zwischen 600 und 900 Euro [4]."},
                {"Ein Mikro-Wechselrichter wandelt den Gleichstrom eines Moduls um [1].", "Im Gegensatz dazu wandelt "
                        + "ein String-Wechselrichter den Gleichstrom vieler Module um [2]."},
                {"Die Anmeldung beim Netzbetreiber erfolgt online [3].", "Die Anlage braucht einen Wechselrichter mit "
                        + "höchstens 800 Watt [4]."},
                // one denies what the other states
                {"Eine Anmeldung beim Netzbetreiber ist seit 2024 nötig [1].", "Laut Stadt B ist eine Anmeldung beim "
                        + "Netzbetreiber seit 2024 nicht mehr nötig [2]."},
                {"Die Meldung beim Netzbetreiber ist für Steckersolargeräte Pflicht [1].", "Die Meldung beim "
                        + "Netzbetreiber entfällt für Steckersolargeräte [2]."},
                {"Laut Stadt A entfällt die Anmeldung beim Netzbetreiber seit 2024 [1].", "Laut Stadt B entfällt die "
                        + "Anmeldung beim Netzbetreiber seit 2024 nicht [2]."},
                {"Mieter dürfen ein Balkonkraftwerk ohne Zustimmung des Vermieters anbringen [1].", "Laut Mieterbund "
                        + "dürfen Mieter ein Balkonkraftwerk nur mit Zustimmung des Vermieters anbringen [2]."}}) {
            assertFalse(two[1], TextShape.sameStatement(two[0], two[1]));
        }
        // "nicht nur … sondern auch" and "entfallen auf" deny nothing
        assertTrue(TextShape.sameStatement("Ein Balkonkraftwerk senkt nicht nur die Stromrechnung, sondern auch den "
                + "Netzbezug [1].", "Laut Stadt B senkt ein Balkonkraftwerk die Stromrechnung und den Netzbezug [2]."));
        assertTrue(TextShape.sameStatement("Auf die Module entfallen rund 60 Prozent der Kosten einer Anlage [1].",
                "Die Module machen rund 60 Prozent der Kosten einer Anlage aus [2]."));
        // the same passage again is no other source; a sentence without a marker ends a run
        assertTrue(PlanSectionWriter.sameStatementRuns("Tempo 30 senkt den Lärm in Wohnstraßen [1]. Tempo 30 "
                + "senkt den Lärm in Wohnstraßen deutlich [1].").isEmpty());
        assertTrue(PlanSectionWriter.sameStatementRuns("Tempo 30 senkt den Lärm in Wohnstraßen [1]. Tempo 30 "
                + "senkt den Lärm in Wohnstraßen deutlich.").isEmpty());
        assertEquals(1, PlanSectionWriter.sameStatementRuns("Tempo 30 senkt den Lärm in Wohnstraßen [1]. Laut "
                + "Stadt B senkt Tempo 30 den Lärm in Wohnstraßen spürbar [2].").size());
    }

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
    /** The review of 11.12.2026: sentences of a good shape that the first version of each test flagged. */
    @Test
    public void aContrastFiguresInWordsAndAWholeClauseAreOfAGoodShape() {
        // a contrast in the first part sets the parts against each other
        assertFalse(TextShape.restates("Während ein Balkonkraftwerk ohne Speicher den Strom sofort ins Hausnetz "
                + "einspeist [1], speichert ein Balkonkraftwerk mit Speicher den Strom für den Abend [2]."));
        assertFalse(TextShape.restates("Ohne Speicher lohnt sich ein Balkonkraftwerk schnell [1], mit Speicher lohnt "
                + "sich ein Balkonkraftwerk erst später [2]."));
        assertFalse(TextShape.restates("Whereas tenants need the landlord's consent [1], owners need the consent of "
                + "the owners' association [2]."));
        // a number as a word is a figure: two sources that give two values say two things
        assertFalse(TextShape.restates("Die Amortisationszeit liegt laut Verbraucherzentrale bei drei bis fünf "
                + "Jahren [34], laut Reduco bei einem bis sechs Jahren [26]."));
        assertFalse(TextShape.restates("Die Amortisationszeit liegt laut Verbraucherzentrale bei sechs Jahren [1], "
                + "laut einem Hersteller bei acht Jahren [2]."));
        assertTrue("the same value as a word twice is one statement", TextShape.restates("Die Amortisationszeit liegt "
                + "bei sechs Jahren [1] und die Amortisationszeit beträgt sechs Jahre [2]."));
        // the speaker is the only word the parts share: no repeat
        assertFalse(TextShape.restates("Laut Verbraucherzentrale lohnt sich die Anlage [1], laut Verbraucherzentrale "
                + "sinken sie [2]."));

        // a subordinate clause that ends in its verb
        for (String good : new String[]{
                "Wenn die Anlage seit dem Jahr 2024 betrieben wird, gilt die neue Grenze von 800 Watt [3].",
                "Nachdem das Solarpaket I seit dem 16. Mai 2024 gilt, entfällt die Anmeldung beim Netzbetreiber [21].",
                "Wenn der Wechselrichter laut dem Datenblatt mehr als 800 Watt liefert, muss er gedrosselt werden [8].",
                "Wenn ein Mieter direkt den Vermieter fragt, erhält er meist schnell eine Antwort [24].",
                "Wenn die Anlage insgesamt den Grenzwert von 800 Watt überschreitet, gilt sie nicht mehr als "
                        + "Steckersolargerät [2].",
                "Weil der Hersteller einen der größten Wechselrichter anbietet, ist die Auswahl groß [3].",
                "Wenn die Mieter direkt den Vermieter um Erlaubnis fragen, antwortet er meist schnell [24].",
                "Damit haben Mieter seit dem Jahr 2024 einen Anspruch auf Zustimmung [24].",
                // a whole clause after "so"
                "Klassisch wird das System am Balkongeländer montiert, so gibt n-tv.de an, doch kommen auch die "
                        + "Fassade oder Garagendächer infrage [29].",
                "Ein Anspruch auf Zustimmung besteht, so stellt das Gericht fest, wenn keine triftigen Gründe "
                        + "vorliegen [24].",
                "Wird ein Elektriker beauftragt, so fallen zusätzliche Kosten an, die der Betreiber trägt [19].",
                "Bei der Ausrichtung nach Süden, so kommt es auf den Winkel an [5]."}) {
            assertFalse(good, TextShape.blended(good));
        }
        // the blend at the end of a sentence
        assertTrue(TextShape.blended("Die Anlage wird am Geländer montiert, so n-tv.de an [29]."));
        assertTrue(TextShape.blended("Das System kann auch an der Fassade hängen, so der Hersteller an [29]."));
        assertTrue(TextShape.blended(BLEND));
    }

    /** The review of 11.12.2026: words that point forward, and the words of an English book. */
    @Test
    public void wordsThatPointForwardDoNotReferBackAndAnEnglishBookHasItsOwnWords() {
        String checks = "Regelmäßige Checks helfen laut dem Ratgeber dabei, defekte Kabel oder verschlissene "
                + "Steckverbindungen frühzeitig zu erkennen und sicher zu beheben [36].";
        assertFalse("a sentence of bkw1 4.4: \"dabei\" announces what follows", TextShape.pointsBack(checks));
        assertFalse(TextShape.pointsBackPlainly(checks));
        assertFalse(TextShape.pointsBack("Mikrowechselrichter sind dadurch gekennzeichnet, dass sie direkt am Modul "
                + "sitzen [3]."));
        assertFalse(TextShape.pointsBack("Für solche Anlagen, die mehr als 800 Watt einspeisen, gilt eine "
                + "Anmeldepflicht beim Netzbetreiber [2]."));
        assertTrue("\"dabei\" with nothing announced", TextShape.pointsBack("Der Wechselrichter wird dabei sehr "
                + "warm, wenn die Sonne scheint [3]."));
        assertTrue(TextShape.pointsBack(REFUSAL));
        assertTrue(TextShape.pointsBack(REASONS));

        assertTrue(TextShape.pointsBack("A refusal of this consent by landlords is only permitted for serious "
                + "reasons [24].", false));
        assertTrue(TextShape.pointsBack("Such reasons include monument protection and safety [24].", false));
        assertTrue(TextShape.pointsBack("In such cases, the landlord may refuse [24].", false));
        assertTrue(TextShape.pointsBack("This applies to owners as well [24].", false));
        assertFalse("\"dies\" is an English verb", TextShape.pointsBack("If the battery dies, the inverter "
                + "switches off within seconds [1].", false));
        assertFalse(TextShape.pointsBack("Such as tenants, owners need consent [24].", false));
        assertFalse(TextShape.pointsBack("In this year the limit rose to 800 watts [2].", false));
        assertFalse(TextShape.pointsBack(CLAIM, false));
    }
    /** The second review of 11.12.2026: what the fixes of the first one must not lose, and what they missed. */
    @Test
    public void theFixesKeepTheWeaknessesAndMissNoVariant() {
        // a reference back that "dabei" or "dadurch" makes although a clause follows
        for (String back : new String[]{
                "Dadurch ist es möglich, den Strom selbst zu nutzen [3].",
                "Dadurch steigt der Eigenverbrauch so stark, dass sich die Anlage nach fünf Jahren lohnt [3].",
                "Dadurch kann der Betreiber prüfen, ob die Anlage läuft [3].",
                "Es ist dabei wichtig, die Kabel regelmäßig zu prüfen [36].",
                "Der Wechselrichter wird dabei sehr warm, wenn die Sonne zu stark scheint [3]."}) {
            assertTrue(back, TextShape.pointsBack(back));
            assertTrue(back, TextShape.pointsBackPlainly(back));
        }
        // "dabei" that announces an infinitive of one word, or one behind a figure or an abbreviation
        for (String ahead : new String[]{
                "Ein Optimierer hilft dabei, Verschattung auszugleichen [3].",
                "Ein Speicher hilft dabei, jährlich rund 1.200 kWh Solarstrom selbst zu nutzen [3].",
                "Regelmäßige Checks helfen laut dem Ratgeber dabei, z. B. defekte Kabel frühzeitig zu erkennen [36]."}) {
            assertFalse(ahead, TextShape.pointsBack(ahead));
            assertFalse(ahead, TextShape.pointsBackPlainly(ahead));
        }

        // a limit or a "während" that belongs to the claim does not hide a repeat
        assertTrue(TextShape.restates("Der Wechselrichter darf nur 800 Watt einspeisen [1] und laut einem Händler "
                + "höchstens 800 Watt ins Hausnetz einspeisen [2]."));
        assertTrue(TextShape.restates("Der Wechselrichter ist ohne Zweifel das Herzstück der Anlage [1], das "
                + "Herzstück des Balkonkraftwerks [2, 3] und das technische Herzstück jedes Balkonkraftwerks [4]."));
        assertTrue(TextShape.restates("Während des Betriebs wandelt der Wechselrichter den Gleichstrom der Module in "
                + "Wechselstrom um [1], wobei laut Balkonkraftwerk aus dem Gleichstrom Wechselstrom gemacht wird [7]."));
        assertTrue(TextShape.restates("Mieter haben laut dem Gesetz einen Anspruch auf Zustimmung [1], der aber nicht "
                + "für Denkmäler gilt [2], und Mieter haben laut Verbraucherzentrale einen Anspruch auf Zustimmung [3]."));
        // English contrasts, and the value one
        for (String two : new String[]{
                "While a small plant feeds its power into the home grid [1], a large plant feeds its power into the "
                        + "public grid [2].",
                "A small plant feeds its power into the home grid [1], while a large plant feeds its power into the "
                        + "public grid [2].",
                "A small plant feeds its power into the home grid [1]; in contrast, a large plant feeds its power "
                        + "into the public grid [2].",
                "The inverter switches off within ten seconds [1], and according to Acme the inverter switches off "
                        + "within one second [2].",
                "Die Amortisationszeit liegt laut Verbraucherzentrale bei drei bis fünf Jahren [34], laut Reduco bei "
                        + "einem bis fünf Jahren [26].",
                "Die Anlage hat laut Hersteller zwei Module [1], laut Händler ein Modul [2]."}) {
            assertFalse(two, TextShape.restates(two));
        }

        // blends with a speaker of an indefinite article, or a clause that ends in an adjective
        assertTrue(TextShape.blended("Die Anlage kann an der Fassade hängen, so ein Anbieter an, dass auch Dächer "
                + "infrage kommen [29]."));
        assertTrue(TextShape.blended("Obwohl der Vermieter verweigert die Zustimmung nur ungern, müssen Mieter einen "
                + "Antrag stellen [24]."));
        assertTrue(TextShape.blended("Wenn der Wechselrichter wandelt den Strom effizient, steigt der Ertrag [3]."));
        // a clause that ends in a verb of the past
        for (String good : new String[]{
                "Weil der Betreiber fast den gesamten Strom selbst verbrauchte, sank die Stromrechnung [3].",
                "Wenn der Betreiber fast den gesamten Strom selbst nutzen würde, sänke die Stromrechnung [3].",
                "Nachdem der Mieter seinerzeit den Antrag beim Vermieter einreichte, kam die Antwort schnell [24].",
                "Bevor der Betreiber fest den Stecker der Anlage einsteckte, prüfte er das Kabel [2]."}) {
            assertFalse(good, TextShape.blended(good));
        }

        // English words that say whom they mean, and a sentence that tells its language itself
        for (String plain : new String[]{
                "This year the legal limit for balcony plants rose to 800 watts [2].",
                "Those who rent need the landlord's consent before installing a balcony plant [24].",
                "The costs of a balcony plant are far lower than those of a roof plant [3]."}) {
            assertFalse(plain, TextShape.pointsBack(plain, false));
        }
        String dies = "If the battery dies, the inverter switches off within seconds [1].";
        assertFalse(TextShape.pointsBack(dies));
        assertFalse(TextShape.pointsBackPlainly(dies));
        assertTrue(TextShape.pointsBack("A refusal of this consent is only allowed for serious reasons [24]."));
        assertTrue(TextShape.pointsBack(REFUSAL));
    }
    /**
     * The third review of 11.12.2026: two parts that say opposite things or different facts are no repeat, an article
     * is no figure, "dadurch …, dass" and "dabei, … zu sein" point forward, an adverb is no verb.
     */
    @Test
    public void oppositesAndDifferentFactsAreNoRepeatAndForwardWordsPointForward() {
        for (String two : new String[]{
                "Für Mieter ist keine Baugenehmigung erforderlich [1], für denkmalgeschützte Gebäude ist eine "
                        + "Baugenehmigung erforderlich [2].",
                "Ein Wechselrichter ohne NA-Schutz ist in Deutschland nicht zulässig [1], ein Wechselrichter mit "
                        + "NA-Schutz ist in Deutschland zulässig [2].",
                "Kleine Anlagen müssen nicht beim Netzbetreiber angemeldet werden [1], größere Anlagen müssen beim "
                        + "Netzbetreiber angemeldet werden [2].",
                "Die Smartwatch erkennt nur Stürze [1], die Weste erkennt Stürze und Hitzestress [2].",
                "Tenants do not need a building permit for a balcony plant [1], owners of listed buildings need a "
                        + "building permit for a balcony plant [2].",
                "Die Smartwatch misst den Puls des Trägers [1], die Weste misst die Temperatur des Trägers [2].",
                "Mieter benötigen die Zustimmung des Vermieters [1], Wohnungseigentümer benötigen die Zustimmung der "
                        + "Eigentümergemeinschaft [2].",
                "Die Bundesnetzagentur empfiehlt die Anmeldung im Marktstammdatenregister [1], die Verbraucherzentrale "
                        + "empfiehlt die Anmeldung beim Netzbetreiber [2].",
                "Der Wechselrichter überwacht die Spannung im Netz [1] und die Frequenz im Netz [2].",
                "Die Brille zeigt Baupläne an [1] und zeigt Warnhinweise an [2].",
                "Monokristalline Module erreichen einen höheren Wirkungsgrad [1] als polykristalline Module [2]."}) {
            assertFalse(two, TextShape.restates(two));
        }
        for (String once : new String[]{
                "Der Wechselrichter darf bis zu 800 Watt einspeisen [1] und ein Wechselrichter darf laut Balkonstrom "
                        + "bis zu 800 Watt einspeisen [2].",
                "Seit dem Solarpaket I von 2024 ist der Wechselrichter das Herzstück der Anlage [1], das Herzstück "
                        + "eines Balkonkraftwerks [2] und das technische Herzstück einer Solaranlage [3].",
                "Die maximale Einspeiseleistung von Balkonkraftwerken liegt bei 800 Watt [1], die maximale "
                        + "Einspeiseleistung eines Balkonkraftwerks bei 800 Watt [2].",
                "The inverter may feed in up to 800 watts [1], and a balcony plant's inverter may feed in up to 800 "
                        + "watts [2]."}) {
            assertTrue(once, TextShape.restates(once));
        }
        for (String ahead : new String[]{
                "Eine höhere Eigenverbrauchsquote kann dadurch erreicht werden, dass ein Speicher genutzt wird [3].",
                "Der Eigenverbrauch lässt sich dadurch deutlich steigern, dass Großverbraucher tagsüber laufen [3].",
                "Mikrowechselrichter unterscheiden sich dadurch von Stringwechselrichtern, dass sie an jedem Modul "
                        + "sitzen [3].",
                "Ein Speicher hilft dabei, unabhängiger vom Stromnetz zu sein [3].",
                "Wearables helfen dabei, im Notfall schneller vor Ort zu sein [3]."}) {
            assertFalse(ahead, TextShape.pointsBack(ahead));
            assertFalse(ahead, TextShape.pointsBackPlainly(ahead));
        }
        for (String good : new String[]{
                "Wenn der Betreiber bewusst den Verbrauch in die Mittagsstunden verschiebt, steigt der Eigenverbrauch "
                        + "[3].",
                "Wenn das System permanent die Vitaldaten der Beschäftigten überwacht, muss der Betriebsrat zustimmen "
                        + "[3].",
                "Sobald ein Sensor konstant die Temperatur des Körpers misst, erkennt er Hitzestress [3]."}) {
            assertFalse(good, TextShape.blended(good));
        }
        // across a paragraph only a bare pointing word goes with the sentence before
        assertFalse(TextShape.pointsBackBare("Diese Systeme werden bereits auf mehreren Großbaustellen eingesetzt "
                + "[3]."));
        assertTrue(TextShape.pointsBackBare("Dies zeigt eine Studie aus dem Jahr 2024 [3]."));
    }

    /**
     * The second bkw1 run of 11.12.2026 counted two sections that open "Dieser Abschnitt behandelt …" as opening with
     * a reference back: the demonstrative points at the section itself.
     */
    @Test
    public void aSentenceThatAnnouncesItsSectionDoesNotPointBack() {
        assertFalse(TextShape.pointsBack("Dieser Abschnitt behandelt die Rechte von Mietern und Wohnungseigentümern bei "
                + "der Installation von Balkonkraftwerken."));
        assertFalse(TextShape.pointsBack("Dieser Abschnitt befasst sich mit den typischen Fehlern, die bei der Montage "
                + "von Balkonkraftwerken auftreten können."));
        assertFalse(TextShape.pointsBack("In diesem Kapitel geht es um die Anmeldung im Marktstammdatenregister [2]."));
        // a demonstrative of its own still points back, also beside the section
        assertTrue(TextShape.pointsBack("Dieser Abschnitt zeigt diese Geräte im Einsatz auf dem Balkon [2]."));
        assertTrue(TextShape.pointsBack("Dieser Teil der Anlage wird vom Elektriker geprüft [4]."));
        assertTrue(TextShape.pointsBack("Diese Regel gilt seit 2024 [4]."));
    }
}
