package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.writer.CitationValidator;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * What a book says twice from one passage. The sentences are those of the first real book (9.12.2026, "Wearables auf
 * Baustellen", sections 1.2, 1.3, 2.1 and 4.3) with the numbers its list of sources gave them; only the pair on the
 * battery is made up, the book holds no two sentences that differ by a number alone. The tests further down take
 * their sentences from the second book (10.12.2026), whose repeats the rule of the first one let pass.
 */
public class BookDuplicatesTest {

    private static final String AIRBAG_FIRST = "In solchen Fällen können Beschleunigungssensoren eine Schutzwirkung "
            + "erzielen, indem sie einen am Rücken getragenen Airbag auslösen [1].";
    private static final String AIRBAG_AGAIN = "Beschleunigungssensoren besitzen die Fähigkeit, bei einer solchen "
            + "Lageveränderung einen am Rücken getragenen Airbag auszulösen, um eine Schutzwirkung zu erzielen [1].";
    private static final String ALARM_FIRST = "Zudem warnt der Hersteller Compdocs davor, dass Fehlalarme zu einer "
            + "Alarm-Müdigkeit führen können [4].";
    private static final String ALARM_AGAIN = "Nach Angaben des Herstellers können Fehlalarme zu einer "
            + "Alarm-Müdigkeit führen [4].";
    private static final String HELMETS = "Intelligente Schutzhelme können Stürze oder starke Aufpralle erkennen und "
            + "automatisch Warnmeldungen auslösen [15].";
    private static final String SHIRTS = "Ergänzend dazu können sensorbasierte Shirts Bewegungen und Belastungen "
            + "analysieren, um ungewöhnliche Muster zu identifizieren und bei Gefahr einen Alarm inklusive "
            + "GPS-Position auszulösen [15].";
    private static final String THESE_SYSTEMS = "Diese Systeme sind besonders relevant für die Sicherheit von "
            + "Alleinarbeitenden oder Personen in abgelegenen Bereichen [15][10].";

    /** Section 1.2, its last paragraph. */
    private static final String LIMITS = "Zusätzlich zu den Problemen bei der Messung selbst müssen auch die "
            + "Genauigkeit der Daten und die Systemstabilität betrachtet werden. Nach Angaben des Herstellers Compdocs "
            + "sind Consumer-Smartwatches nicht für die medizinische Diagnostik zugelassen [4]. Die Messgenauigkeit "
            + "von Parametern wie der Herzfrequenz, der Sauerstoffsättigung (SpO2) oder der Temperatur variiert laut "
            + "Compdocs je nach Gerät und Umgebung [4]. " + ALARM_FIRST;
    /** Section 1.3, its last paragraph. */
    private static final String POSITION = "In gefährlichen Arbeitsumgebungen, wie beispielsweise auf Baustellen, "
            + "können Wearables durch die Erkennung von Lageveränderungen feststellen, ob eine Person gestürzt ist "
            + "[1]. " + AIRBAG_FIRST + " Zudem können durch diese Sensoren sofortige Benachrichtigungen an eine "
            + "externe Stelle ausgelöst werden, was die Rettungskette in Gang setzen kann [1].";
    /** Section 2.1, its first paragraph: its opening and what section 1.3 said before it, in its first sentence. */
    private static final String FALLS_OPENING = "Der Einsatz von Wearables im Arbeitsschutz umfasst verschiedene "
            + "technologische Ansätze zur Sturzerkennung, die insbesondere in gefährlichen Umgebungen wie Baustellen "
            + "Anwendung finden [1].";
    private static final String FALLS_DETECTED = "Durch die Erfassung von Lageveränderungen können diese Geräte "
            + "feststellen, ob eine Person gestürzt ist [1].";
    private static final String FALLS_BEFORE = FALLS_OPENING + " " + FALLS_DETECTED;
    private static final String FALLS_AFTER = HELMETS + " " + SHIRTS + " " + THESE_SYSTEMS;
    /** Section 4.3, the end of its last paragraph. */
    private static final String PRACTICE_BEFORE = "Ein weiteres Problem bei der Nutzung von Wearables ist die "
            + "technische Variabilität; laut Compdocs sind Consumer-Smartwatches nicht für medizinische Diagnostik "
            + "zugelassen, weshalb die Messgenauigkeit von Parametern wie der Herzfrequenz, der Körpertemperatur oder "
            + "SpO2 je nach Gerät und Umgebung schwankt [4].";
    private static final String PRACTICE_AFTER = "Ergänzend dazu wurden im praktischen Einsatz von Messsystemen "
            + "Datenverzerrungen aufgrund von Anwendungsfehlern beobachtet, wobei die Ergebnisse zur Eignung der "
            + "Systeme dennoch bestätigt werden konnten [3].";

    @Test
    public void theLaterOfTwoSentencesThatSayTheSameFromOnePassageGoes() {
        WrittenSection limits = section("abschnitt-1-2", "Umweltsensorik in Wearables", LIMITS);
        WrittenSection position = section("abschnitt-1-3", "Positions- und Bewegungserfassung", POSITION);
        WrittenSection falls = section("abschnitt-2-1", "Prävention von Sturzunfällen",
                "Stürze gehören zu den häufigsten Unfällen [15].\n\n" + FALLS_BEFORE + " " + AIRBAG_AGAIN + " "
                        + FALLS_AFTER);
        WrittenSection practice = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien",
                PRACTICE_BEFORE + " " + ALARM_AGAIN + " " + PRACTICE_AFTER);

        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(limits, position, falls, practice));

        assertSame("the first to say it keeps its text", limits, result.getSections().get(0));
        assertSame(position, result.getSections().get(1));
        WrittenSection fallsNow = result.getSections().get(2);
        // since the book of 10.12.2026 60 % of the content words are enough: 4 of the 6 of "Durch die Erfassung von
        // Lageveränderungen …" stand in the first sentence of 1.3, which says the same; it goes with the airbag
        assertEquals("a fall is detected and the airbag released once in the book, the rest stands letter for letter",
                "Stürze gehören zu den häufigsten Unfällen [15].\n\n" + FALLS_OPENING + " " + FALLS_AFTER,
                fallsNow.getText());
        WrittenSection practiceNow = result.getSections().get(3);
        assertEquals(PRACTICE_BEFORE + " " + PRACTICE_AFTER, practiceNow.getText());

        assertEquals(3, result.getDropped().size());
        assertEquals(FALLS_DETECTED, result.getDropped().get(0).getSentence());
        assertEquals("abschnitt-1-3", result.getDropped().get(0).getKeptSectionId());
        BookDuplicates.Dropped airbag = result.getDropped().get(1);
        assertEquals("abschnitt-2-1", airbag.getSectionId());
        assertEquals(AIRBAG_AGAIN, airbag.getSentence());
        assertEquals(Collections.singletonList("p-1"), airbag.getPassageIds());
        assertEquals("abschnitt-1-3", airbag.getKeptSectionId());
        assertEquals("Positions- und Bewegungserfassung", airbag.getKeptSectionTitle());
        assertEquals(AIRBAG_FIRST, airbag.getKeptSentence());
        BookDuplicates.Dropped alarm = result.getDropped().get(2);
        assertEquals("abschnitt-4-3", alarm.getSectionId());
        assertEquals(ALARM_AGAIN, alarm.getSentence());
        assertEquals("Umweltsensorik in Wearables", alarm.getKeptSectionTitle());

        // the section says of itself what was done to it; what the writer counted stays what the writer counted
        assertEquals(2, fallsNow.count(WrittenSection.COUNT_DUPLICATES_DROPPED));
        assertEquals(falls.count("saetze"), fallsNow.count("saetze"));
        assertEquals(words(fallsNow.getText()), fallsNow.getWords());
        assertTrue(fallsNow.getWords() < falls.getWords());
        assertEquals("every passage is still cited by another sentence", falls.getCitations().keySet(),
                fallsNow.getCitations().keySet());
        // the sentences that stay are the sentences the sentence check judged: found by their text as before
        List<String> before = texts(falls.getText());
        before.remove(FALLS_DETECTED);
        before.remove(AIRBAG_AGAIN);
        assertEquals(before, texts(fallsNow.getText()));
    }

    @Test
    public void aNumberTheEarlierSentenceLacksKeepsTheLaterOne() {
        // made up: five of the six content words of the second sentence stand in the first, the hours differ
        String day = "Der Akku des Sensors hält im Dauerbetrieb 8 Stunden [2].";
        String cold = "Bei Kälte hält der Akku des Sensors im Dauerbetrieb nur 5 Stunden [2].";
        WrittenSection one = section("abschnitt-1", "Stromversorgung", day);
        WrittenSection two = section("abschnitt-2", "Betrieb im Winter", cold);
        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(one, two));
        assertTrue(result.getDropped().isEmpty());
        assertSame(two, result.getSections().get(1));

        // the same pair without the other number is a repeat, so it is the number that kept it
        WrittenSection same = section("abschnitt-2", "Betrieb im Winter",
                "Bei Kälte hält der Akku des Sensors im Dauerbetrieb 8 Stunden [2].");
        assertEquals(1, BookDuplicates.drop(Arrays.asList(one, same)).getDropped().size());
        // a number in words tells two statements apart as well
        WrittenSection words = section("abschnitt-2", "Betrieb im Winter",
                "Bei Kälte hält der Akku des Sensors im Dauerbetrieb nur fünf Stunden [2].");
        assertTrue(BookDuplicates.drop(Arrays.asList(one, words)).getDropped().isEmpty());
    }

    /**
     * The words that deny or restrict are no content words, and yet they turn a statement round. The second sentence
     * of the first pair is that of section 1.2 of the book; the sentences before it and the other pairs are made up,
     * the book holds no two sentences that say the opposite from one passage.
     */
    @Test
    public void aSentenceThatDeniesOrRestrictsWhatTheEarlierOneSaysStays() {
        String only = "Für die medizinische Diagnostik zugelassen sind laut Compdocs nur zertifizierte "
                + "Medizinprodukte, während Consumer-Smartwatches lediglich Hinweise liefern [4].";
        String not = "Nach Angaben des Herstellers Compdocs sind Consumer-Smartwatches nicht für die medizinische "
                + "Diagnostik zugelassen [4].";
        assertKept(only, not);

        assertKept("Im Sommer sind Messungen der Körperkerntemperatur mit Wearables zuverlässig möglich [1].",
                "Im Winter sind Messungen der Körperkerntemperatur mit Wearables nicht zuverlässig möglich [1].");
        assertKept("Mit Betriebsvereinbarung ist die Einführung technischer Überwachungseinrichtungen zulässig [5].",
                "Ohne Betriebsvereinbarung ist die Einführung technischer Überwachungseinrichtungen nicht zulässig "
                        + "[5].");
        assertKept("Die Sensoren erfassen die Herzfrequenz und die Körpertemperatur der Beschäftigten [1].",
                "Die Sensoren erfassen keine Herzfrequenz und keine Körpertemperatur der Beschäftigten [1].");
        // the denial stands first: the later sentence holds no such word, and still says the opposite
        assertKept("Arbeitgeber müssen den Betriebsrat bei der Einführung solcher Systeme nicht beteiligen [5].",
                "Arbeitgeber müssen den Betriebsrat bei der Einführung solcher Systeme beteiligen [5].");
        // the opposite inside one word
        assertKept("Die dauerhafte Überwachung der Beschäftigten durch Sensoren ist zulässig [3].",
                "Die dauerhafte Überwachung der Beschäftigten durch Sensoren ist unzulässig [3].");
        assertKept("Eine unzulässige Überwachung der Beschäftigten durch Sensoren liegt hier vor [3].",
                "Eine zulässige Überwachung der Beschäftigten durch Sensoren liegt hier vor [3].");

        // two sentences that deny the same with the same word are a repeat as before
        String first = "Consumer-Smartwatches sind laut Compdocs nicht für die medizinische Diagnostik zugelassen [4].";
        BookDuplicates.Result same = BookDuplicates.drop(Arrays.asList(
                section("abschnitt-1", "Umweltsensorik in Wearables", first),
                section("abschnitt-2", "Praxisbeispiele und Fallstudien", not)));
        assertEquals(1, same.getDropped().size());
        assertEquals(not, same.getDropped().get(0).getSentence());
    }

    /**
     * The export takes a covered sentence that points back out together with the uncovered one before it. Such a
     * sentence stood for a later repeat all the same: the later one went, then the export removed the earlier pair,
     * and the book held the statement in neither section while its question was reported as answered. The three
     * sentences are made up (the review of 61126366).
     */
    @Test
    public void aCoveredSentenceThatGoesWithAnUnprintedOneStandsForNoLaterOne() {
        String detects = "Der Sensor erkennt jeden Sturz zuverlässig [3].";
        String leads = "Dies führt nach einer Studie zu weniger Fehlalarmen und geringerer Alarmmüdigkeit [4].";
        String again = "Weniger Fehlalarme führen nach einer Studie zu geringerer Alarmmüdigkeit [2].";
        WrittenSection.Mark uncovered = new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, detects,
                "NICHT_GEDECKT", "die Passage nennt keine Zuverlässigkeit", false);
        WrittenSection first = section("abschnitt-1-2", "Umweltsensorik in Wearables", detects + " " + leads,
                map(3, "p-sensor", 4, "p-studie"), Collections.singletonList(uncovered));
        WrittenSection later = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien", again,
                map(2, "p-studie"), Collections.<WrittenSection.Mark>emptyList());

        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(first, later));

        assertEquals("the book prints neither sentence of the first section", "",
                BookRunExport.withoutUncovered(result.getSections().get(0)));
        assertTrue("so the later sentence is the only place of the statement and stays: "
                + droppedSentences(result), result.getDropped().isEmpty());
        assertSame(later, result.getSections().get(1));

        // where the first sentence is printed, the one behind it stands in the book and the later one goes
        WrittenSection printed = section("abschnitt-1-2", "Umweltsensorik in Wearables", detects + " " + leads,
                map(3, "p-sensor", 4, "p-studie"), Collections.<WrittenSection.Mark>emptyList());
        assertEquals(Collections.singletonList(again), droppedSentences(BookDuplicates.drop(Arrays.asList(printed,
                later))));
        // and a sentence behind an unprinted one that does not point back is printed and stands for a later one
        String plain = "Nach einer Studie führt das zu weniger Fehlalarmen und geringerer Alarmmüdigkeit [4].";
        WrittenSection apart = section("abschnitt-1-2", "Umweltsensorik in Wearables", detects + " " + plain,
                map(3, "p-sensor", 4, "p-studie"), Collections.singletonList(uncovered));
        assertEquals(plain, BookRunExport.withoutUncovered(apart));
        assertEquals(Collections.singletonList(again), droppedSentences(BookDuplicates.drop(Arrays.asList(apart,
                later))));
        // where the unprinted sentence ends its paragraph, the one that opens the next and points back goes with it
        WrittenSection across = section("abschnitt-1-2", "Umweltsensorik in Wearables", detects + "\n\n" + leads,
                map(3, "p-sensor", 4, "p-studie"), Collections.singletonList(uncovered));
        assertEquals("", BookRunExport.withoutUncovered(across));
        BookDuplicates.Result acrossResult = BookDuplicates.drop(Arrays.asList(across, later));
        assertTrue(droppedSentences(acrossResult).toString(), acrossResult.getDropped().isEmpty());
    }

    /** Two sections, one sentence each from the same passage: the later one is not taken out. */
    private static void assertKept(String earlier, String later) {
        WrittenSection one = section("abschnitt-1", "Früher", earlier);
        WrittenSection two = section("abschnitt-2", "Später", later);
        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(one, two));
        assertTrue(later, result.getDropped().isEmpty());
        assertSame(two, result.getSections().get(1));
    }

    /**
     * The export does not print a sentence the check left marked as not covered. Such a sentence therefore never
     * stands for a later one, also when the later one carries a mark of another kind: the statement would be in
     * neither section. The airbag pair of the book (1.3 and 2.1); the marks are the test's.
     */
    @Test
    public void aSentenceTheBookDoesNotPrintStandsForNoLaterOne() {
        WrittenSection.Mark uncovered = new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, AIRBAG_FIRST,
                "NICHT_GEDECKT", "die Passage nennt keinen Airbag", false);
        WrittenSection.Mark asFact = new WrittenSection.Mark(WrittenSection.Mark.Kind.ALS_TATSACHE, AIRBAG_AGAIN,
                "GEDECKT", "Aussage eines Herstellers als Tatsache", false);
        WrittenSection position = section("abschnitt-1-3", "Positions- und Bewegungserfassung", POSITION, null,
                Collections.singletonList(uncovered));
        WrittenSection falls = section("abschnitt-2-1", "Prävention von Sturzunfällen", FALLS_BEFORE + " "
                + AIRBAG_AGAIN, null, Collections.singletonList(asFact));

        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(position, falls));

        // the sentence before it repeats the unmarked first sentence of 1.3 and goes (60 % of its words are enough
        // since the book of 10.12.2026); the airbag stays
        assertEquals("the covered sentence of 2.1 is the only one on the airbag the book prints",
                Collections.singletonList(FALLS_DETECTED), droppedSentences(result));
        assertFalse(BookRunExport.withoutUncovered(position).contains("Airbag"));
        assertTrue(BookRunExport.withoutUncovered(result.getSections().get(1)).contains(AIRBAG_AGAIN));

        // an earlier sentence with another mark still stands for a later marked one
        WrittenSection.Mark fact = new WrittenSection.Mark(WrittenSection.Mark.Kind.ALS_TATSACHE, AIRBAG_FIRST,
                "GEDECKT", "Aussage eines Herstellers als Tatsache", false);
        WrittenSection printed = section("abschnitt-1-3", "Positions- und Bewegungserfassung", POSITION, null,
                Collections.singletonList(fact));
        assertEquals(Arrays.asList(FALLS_DETECTED, AIRBAG_AGAIN), droppedSentences(BookDuplicates.drop(
                Arrays.asList(printed, falls))));
    }

    @Test
    public void aSentenceTheNextOnePointsBackAtStays() {
        WrittenSection first = section("abschnitt-1-3", "Positions- und Bewegungserfassung", HELMETS + " " + SHIRTS);
        // "Diese Systeme" are the shirts of the sentence before: without it the sentence points at nothing
        WrittenSection pointed = section("abschnitt-2-1", "Prävention von Sturzunfällen",
                SHIRTS + " " + THESE_SYSTEMS);
        BookDuplicates.Result kept = BookDuplicates.drop(Arrays.asList(first, pointed));
        assertTrue(kept.getDropped().isEmpty());
        assertSame(pointed, kept.getSections().get(1));

        // "In solchen Fällen" of AIRBAG_FIRST refers back too (a demonstrative before its noun); a sentence without
        // any reference lets the repeat go
        String alone = "Beschleunigungssensoren können einen am Rücken getragenen Airbag auslösen [1].";
        WrittenSection free = section("abschnitt-2-1", "Prävention von Sturzunfällen", SHIRTS + " " + alone);
        BookDuplicates.Result dropped = BookDuplicates.drop(Arrays.asList(first, free));
        assertEquals(1, dropped.getDropped().size());
        assertEquals(alone, dropped.getSections().get(1).getText());

        // the book of 10.12.2026 dropped the first sentence of 2.3 and opened the section with "Eine Verweigerung
        // dieser Erlaubnis …": a demonstrative before its noun keeps the sentence it refers to
        for (String opening : new String[]{"Dies zeigt die Praxis [15].", "Dabei bleibt die Position bekannt [15].",
                AIRBAG_FIRST, "Eine Auswertung dieser Muster erfolgt laufend [15].",
                "Zu solchen Mustern zählen plötzliche Stürze [15]."}) {
            WrittenSection other = section("abschnitt-2-1", "Prävention von Sturzunfällen", SHIRTS + " " + opening);
            assertTrue(opening, BookDuplicates.drop(Arrays.asList(first, other)).getDropped().isEmpty());
        }
    }

    /**
     * 2.2 and 2.3 of the book on balcony power plants of 10.12.2026: the first sentence of 2.3 said the claim of 2.2
     * again from passage [24] and went; 2.3 then opened with "Eine Verweigerung dieser Erlaubnis …". The sentence it
     * refers to stays now.
     */
    @Test
    public void theFirstSentenceOfASectionStaysWhenTheSecondRefersToIt() {
        WrittenSection tenants = section("abschnitt-2-2", "Rechtliche Lage für Mieter", "Mieter und "
                + "Wohnungseigentümer haben grundsätzlich einen Rechtsanspruch auf die Installation eines "
                + "Balkonkraftwerks [22, 24], wobei laut Regional-Photovoltaik seit der Gesetzesänderung im Jahr 2024 "
                + "ein erleichterter Anspruch besteht [5].");
        String claim = "Mieter und Wohnungseigentümer verfügen grundsätzlich über einen Rechtsanspruch auf die "
                + "Erteilung der Zustimmung für die Installation eines Balkonkraftwerks [24].";
        String refusal = "Eine Verweigerung dieser Erlaubnis durch Vermieter oder Wohnungseigentümergemeinschaften "
                + "ist nur noch unter Vorliegen triftiger Gründe zulässig [24].";
        WrittenSection owners = section("abschnitt-2-3", "Rechtliche Lage für Eigentümer", claim + " " + refusal);
        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(tenants, owners));
        assertTrue(droppedSentences(result).toString(), result.getDropped().isEmpty());
        assertEquals(claim + " " + refusal, result.getSections().get(1).getText());

        // the same where the reference opens the next paragraph: it is the next sentence the book prints
        WrittenSection paragraphs = section("abschnitt-2-3", "Rechtliche Lage für Eigentümer", claim + "\n\n"
                + refusal);
        BookDuplicates.Result split = BookDuplicates.drop(Arrays.asList(tenants, paragraphs));
        assertTrue(droppedSentences(split).toString(), split.getDropped().isEmpty());
        assertEquals(claim + "\n\n" + refusal, split.getSections().get(1).getText());

        // without the reference the repeat goes, as before
        String free = "Eine Verweigerung der Erlaubnis ist nur noch unter Vorliegen triftiger Gründe zulässig [24].";
        WrittenSection alone = section("abschnitt-2-3", "Rechtliche Lage für Eigentümer", claim + " " + free);
        assertEquals(Collections.singletonList(claim), droppedSentences(BookDuplicates.drop(Arrays.asList(tenants,
                alone))));
        WrittenSection aloneSplit = section("abschnitt-2-3", "Rechtliche Lage für Eigentümer", claim + "\n\n" + free);
        assertEquals(Collections.singletonList(claim), droppedSentences(BookDuplicates.drop(Arrays.asList(tenants,
                aloneSplit))));
    }

    @Test
    public void onlyTheSamePassageMakesARepeatAndOnlyAnUnmarkedSentenceStandsForOne() {
        WrittenSection limits = section("abschnitt-1-2", "Umweltsensorik in Wearables", LIMITS);
        // the same number in another section is another passage there: a marker is the section's own
        WrittenSection other = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien", ALARM_AGAIN,
                Collections.singletonMap(Integer.valueOf(4), "p-anderswo"), Collections.<WrittenSection.Mark>emptyList());
        assertTrue(BookDuplicates.drop(Arrays.asList(limits, other)).getDropped().isEmpty());

        // one shared passage is enough: a second marker beside it does not make the sentence say more (until the
        // book of 10.12.2026 such a sentence stayed, see theSecondRealBook below)
        WrittenSection more = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien",
                ALARM_AGAIN.replace("[4]", "[4, 9]"));
        BookDuplicates.Result shared = BookDuplicates.drop(Arrays.asList(limits, more));
        assertEquals(1, shared.getDropped().size());
        assertEquals(Arrays.asList("p-4", "p-9"), shared.getDropped().get(0).getPassageIds());
        assertEquals("what the kept sentence cites: passage 9 is cited by nothing the book prints",
                Collections.singletonList("p-4"), shared.getDropped().get(0).getKeptPassageIds());

        // the earlier sentence did not pass the sentence check: it is no reason to take out one that did
        WrittenSection marked = section("abschnitt-1-2", "Umweltsensorik in Wearables", LIMITS, null,
                Collections.singletonList(new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, ALARM_FIRST,
                        "NICHT_GEDECKT", "die Passage nennt keine Warnung", false)));
        WrittenSection clean = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien", ALARM_AGAIN);
        assertTrue(BookDuplicates.drop(Arrays.asList(marked, clean)).getDropped().isEmpty());

        // three content words are too few to call a sentence a repeat
        WrittenSection brief = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien",
                "Fehlalarme führen zu Müdigkeit [4].");
        assertTrue(BookDuplicates.drop(Arrays.asList(limits, brief)).getDropped().isEmpty());
    }

    // ------------------------------------------------------------------- the second real book (10.12.2026, or2)

    /** Section 2.2, third paragraph, and section 4.1, second paragraph: the one figure of effect, told twice. */
    private static final String SINGAPORE_FIRST = "In Singapur führte die Einführung intelligenter Geräte dazu, dass "
            + "Beinahe-Unfälle innerhalb von drei Monaten um 41 % reduziert wurden [13].";
    private static final String SINGAPORE_AGAIN = "Ein praktisches Beispiel für die Wirksamkeit solcher Technologien "
            + "findet sich in Singapur, wo die Einführung intelligenter Geräte dazu führte, dass Beinahe-Unfälle "
            + "innerhalb von drei Monaten um 41 % reduziert wurden [13].";
    /** Section 2.5, first paragraph, and section 3.3, first paragraph. */
    private static final String HANDS_FIRST = "Ein Beispiel hierfür ist die Nutzung von Datenbrillen im Versandhandel, "
            + "die den kürzesten Weg zur Ware anzeigen, oder der Einsatz von „Smart Hands“ bei Wartungsarbeiten, "
            + "welche jeden Arbeitsschritt erfassen und die korrekte Ausführung bewerten [5, 15].";
    private static final String HANDS_AGAIN = "Beispielsweise können eine Datenbrille im Logistikbereich den "
            + "kürzesten Weg zum Warenstandort anzeigen oder „Smart Hands“ bei der Wartung technischer Anlagen jeden "
            + "einzelnen Arbeitsschritt erfassen und die korrekte Ausführung bewerten [5, 15].";
    private static final String DATA_FIRST = "Durch die Erfassung von Standort- und Bewegungsdaten werden zudem "
            + "umfangreiche personenbezogene Daten gespeichert, was einen Eingriff in das informationelle "
            + "Selbstbestimmungsrecht der Beschäftigten darstellt [5, 15].";
    private static final String DATA_AGAIN = "Solche Prozesse führen zur Erfassung und Speicherung reichlich "
            + "personenbezogener Daten, was einen Eingriff in das informationelle Selbstbestimmungsrecht der "
            + "Beschäftigten darstellt [5, 15].";

    /** Two sections, one sentence each: the later one is taken out for the earlier one. */
    private static void assertDropped(String earlier, String later) {
        WrittenSection one = section("abschnitt-1", "Früher", earlier);
        WrittenSection two = section("abschnitt-2", "Später", later);
        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(one, two));
        assertEquals(later, 1, result.getDropped().size());
        assertEquals(later, result.getDropped().get(0).getSentence());
        assertEquals(earlier, result.getDropped().get(0).getKeptSentence());
        assertSame(one, result.getSections().get(0));
    }

    /**
     * The later sentence says the earlier one again behind a framing clause: 10 of its 15 content words stand in the
     * earlier one (67 %), which the bound of 70 let pass. The book printed the figure in 2.2 and again in 4.1.
     */
    @Test
    public void aRepeatBehindAFramingClauseGoes() {
        WrittenSection biometrics = section("abschnitt-2-2", "Biometrische Überwachung", SINGAPORE_FIRST);
        String before = "Der ökonomische Nutzen lässt sich durch die Steigerung der Arbeitssicherheit und die damit "
                + "verbundene Risikominimierung untermauern [2].";
        String after = "Unternehmen, die Wearables in ihre Sicherheitsstrategie integrieren, können dadurch neben dem "
                + "Wohl der Mitarbeitenden auch die Effizienz und Produktivität steigern [2].";
        WrittenSection costs = section("abschnitt-4-1", "Kosten-Nutzen-Analyse", before + " " + SINGAPORE_AGAIN + " "
                + after);

        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(biometrics, costs));

        assertEquals(1, result.getDropped().size());
        assertEquals(SINGAPORE_AGAIN, result.getDropped().get(0).getSentence());
        assertEquals("Biometrische Überwachung", result.getDropped().get(0).getKeptSectionTitle());
        assertEquals(before + " " + after, result.getSections().get(1).getText());
        assertSame(biometrics, result.getSections().get(0));
    }

    /**
     * Sections 2.5 and 3.3 tell the same passages one after the other. The sentence on the stored data repeats 8 of
     * its 12 content words (67 %) and goes. The sentence on "Smart Hands" repeats 10 of its 17 (59 %: "Wartung" is no
     * form of "Wartungsarbeiten", "Warenstandort" none of "Ware") and stays under the bound of
     * {@link BookDuplicates#SHARE_PERCENT}; it holds no number, and the earlier sentence is not contained in it.
     */
    @Test
    public void theSmartHandsSectionsOfTheSecondBook() {
        WrittenSection psychology = section("abschnitt-2-5", "Psychologische Faktoren", HANDS_FIRST + " "
                + DATA_FIRST);
        WrittenSection limits = section("abschnitt-3-3", "Arbeitsrechtliche Grenzen", HANDS_AGAIN + " "
                + DATA_AGAIN);

        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(psychology, limits));

        assertEquals(1, result.getDropped().size());
        assertEquals(DATA_AGAIN, result.getDropped().get(0).getSentence());
        assertEquals(DATA_FIRST, result.getDropped().get(0).getKeptSentence());
        assertEquals(HANDS_AGAIN, result.getSections().get(1).getText());
    }

    /** Sections 1.2 and 1.4: the later sentence cites a second source beside the one both cite. */
    @Test
    public void oneSharedPassageIsEnough() {
        assertDropped("Wearables sind zudem oft mit mobilen Anwendungen (Apps) sowie Hintergrundsystemen (Backends) "
                        + "verknüpft, welche der Verwaltung und Auswertung von Daten sowie der Erstellung von "
                        + "Statistiken dienen [4].",
                "Durch die Einbindung in das Internet der Dinge (Internet of Things) können Wearables mit mobilen "
                        + "Anwendungen, sogenannten Apps, oder Hintergrundsystemen (Backends) verknüpft werden, die "
                        + "der Verwaltung, der Erstellung von Statistiken und der Auswertung der Daten dienen "
                        + "[3, 4].");
        // no passage in common: the same words from another passage are another witness
        assertKept(SINGAPORE_FIRST, SINGAPORE_AGAIN.replace("[13]", "[8]"));
    }

    /**
     * Sections 1.1 and 2.2: the later sentence holds the earlier one, 8 of its 10 content words, and sets a frame
     * before it ("Zur Identifikation von Erschöpfung und Überlastung können diese Systeme …"); of its own 15 content
     * words only 8 stand in the earlier one (53 %).
     */
    @Test
    public void anEarlierSentenceThatStandsInTheLaterOneMakesItARepeat() {
        String parameters = "Physiologische Parameter wie die Herzfrequenz, der Blutdruck, der Blutzuckerspiegel, die "
                + "Sauerstoffsättigung im Blut oder der Kalorienverbrauch können gemessen oder berechnet werden [4].";
        String framed = "Zur Identifikation von Erschöpfung und Überlastung können diese Systeme verschiedene "
                + "physiologische Parameter erfassen, wie etwa die Herzfrequenz, den Blutdruck, den "
                + "Blutzuckerspiegel, die Sauerstoffsättigung im Blut oder den Kalorienverbrauch [4].";
        assertDropped(parameters, framed);
        // made up: with a number the earlier sentence lacks, the later one says more than a frame
        assertKept(parameters, framed.replace("verschiedene", "5 verschiedene"));
        // made up: an earlier sentence of three content words stands in many sentences
        assertKept("Diese Systeme erfassen die Herzfrequenz [4].", framed);
    }

    /**
     * Section 3.2: its third paragraph starts the section again with the norm of its first. The two sentences hold
     * the same numbers (§ 87 Abs. 1 Nr. 6), and 5 of the later one's 9 content words stand in the earlier one (56 %).
     * In the book the sentence after it opens with "Dieses Recht", so there it stays; without that sentence it goes.
     */
    @Test
    public void theSameNumbersAndHalfTheWordsMakeARepeat() {
        String norm = "Gemäß § 87 Abs. 1 Nr. 6 BetrVG hat der Betriebsrat ein Mitbestimmungsrecht bei der Einführung "
                + "technischer Einrichtungen, die darauf ausgelegt sind, das Verhalten oder die Leistung der "
                + "Arbeitnehmer zu überwachen [16].";
        String again = "Die Einbindung des Betriebsrats bei der Einführung von Überwachungstechnologien basiert "
                + "maßgeblich auf dem Mitbestimmungsrecht gemäß § 87 Abs. 1 Nr. 6 BetrVG [16, 18].";
        String thisRight = "Dieses Recht greift bei der Einführung und Anwendung technischer Einrichtungen, die dazu "
                + "bestimmt oder geeignet sind, das Verhalten oder die Leistung der Arbeitnehmer zu überwachen "
                + "[5, 11, 12, 16, 18].";
        assertDropped(norm, again);
        WrittenSection first = section("abschnitt-3-2", "Mitbestimmung des Betriebsrats", norm + "\n\n" + again + " "
                + thisRight);
        assertTrue("\"Dieses Recht\" points back at it", BookDuplicates.drop(Collections.singletonList(first))
                .getDropped().isEmpty());

        // the same number alone makes no repeat: sections 3.1 and 3.5 both name § 26 and say different things
        assertKept("Gemäß § 26 des Bundesdatenschutzgesetzes ist die Datenverarbeitung von Beschäftigten für Zwecke "
                        + "des Beschäftigungsverhältnisses zulässig, sofern die Verarbeitung insgesamt "
                        + "verhältnismäßig ist [5].",
                "Alternativ können gesetzliche Vorschriften wie § 26 des Bundesdatenschutzgesetzes oder "
                        + "Betriebsvereinbarungen als Erlaubnisnormen dienen [5].");
        // made up: half the words and no number is not enough
        assertKept(norm.replace("§ 87 Abs. 1 Nr. 6 BetrVG", "dem Betriebsverfassungsgesetz"),
                again.replace("§ 87 Abs. 1 Nr. 6 BetrVG", "dem Betriebsverfassungsgesetz"));
    }

    // ------------------------------------------------------- what the review of the changed rule found (10.12.2026)

    /**
     * A short earlier sentence stands in a long later one that goes on with facts of its own: no frame. Sections 1.4
     * and 4.4 of the second book (7 of the earlier sentence's 8 content words stand in the later one, but only 7 of
     * the later one's 20), and sections 3.1 and 3.2 of the book "lokal2" (8 of 9, but 8 of 19): the right of the
     * employer to order the use was then nowhere in the book.
     */
    @Test
    public void aLongSentenceThatHoldsAShortEarlierOneAndSaysMoreStays() {
        assertKept("Die Daten werden dabei entweder an ein anderes Gerät, wie etwa ein Mobiltelefon, oder direkt in "
                        + "das Internet übertragen [4].",
                "Ein wesentlicher Aspekt für den Betrieb ist die Vernetzung, da die untersuchten Geräte medizinische "
                        + "Daten mittels Sensoren erfassen und diese drahtlos an andere Endgeräte, wie etwa "
                        + "Mobiltelefone, oder direkt in das Internet an Web- oder Cloud-Anwendungen übertragen [4].");
        assertKept("Im Arbeitsverhältnis müssen Arbeitgeber zudem die datenschutzrechtliche Kontrolle wahren, da das "
                        + "informationelle Selbstbestimmungsrecht der Beschäftigten auch hier zu beachten ist [28].",
                "Obwohl Arbeitgeber aufgrund ihres Weisungsrechts grundsätzlich berechtigt sein können, die "
                        + "Verwendung von Wearables gegenüber Beschäftigten anzuordnen, unterliegen solche Weisungen "
                        + "einer datenschutzrechtlichen Kontrolle, da das informationelle Selbstbestimmungsrecht im "
                        + "Arbeitsverhältnis zu beachten ist [28].");
    }

    /**
     * Two sentences of one source that both name it share the speaker before they say anything. Sections 1.1 and 1.3,
     * and 1.1 and 2.4, of the book "lokal1": with "Angaben", "Verbands", "Sicherearbeit" 9 of 15 content words of the
     * later sentence stood in the earlier one (60 %), without them 6 of 12; with "Hersteller", "Hinte", "Messe" 10 of
     * 16 (62 %), without them 7 of 13. Both later sentences say something the earlier ones do not.
     */
    @Test
    public void whoSpeaksIsNoWordTwoSentencesShare() {
        String measured = "Nach Angaben des Verbands Sicherearbeit werden körpergetragene Sensoren oder Sensorsysteme "
                + "zur Messung biomechanischer Kenngrößen genutzt, wobei Wearables beispielsweise Körperhaltungen und "
                + "-bewegungen erfassen [3].";
        String whatFor = "Nach Angaben des Verbands Sicherearbeit können körpergetragene Sensoren oder Sensorsysteme "
                + "zur Messung biomechanischer und physiologischer Kenngrößen eingesetzt werden, um die "
                + "Gefährdungsbeurteilung physischer Belastungen zu unterstützen [3].";
        assertKept(measured, whatFor);
        String networked = "Der Hersteller Hinte-Messe betont zudem, dass diese Geräte kontinuierlich physiologische, "
                + "bewegungsbezogene und umgebungsbezogene Daten erfassen, wobei die Kombination mit stationärer "
                + "Sensorik vernetzte Systeme schafft, die Risiken automatisch identifizieren [4].";
        String nearMisses = "Laut dem Hersteller Hinte-Messe entstehen durch die Kombination mit stationärer Sensorik "
                + "vernetzte Systeme, die Risiken automatisiert identifizieren, vor ihnen warnen und Beinaheunfälle "
                + "dokumentieren [4].";
        assertKept(networked, nearMisses);

        WrittenSection section = section("abschnitt-1", "Früher", whatFor + " " + nearMisses + " " + ALARM_FIRST);
        List<CitationValidator.Sentence> sentences = CitationValidator.sentencesOf(section.getText());
        for (int i = 0; i < sentences.size(); i++) {
            BookDuplicates.Seen seen = new BookDuplicates.Seen(section, sentences.get(i), false, false);
            for (String speaker : new String[]{"angaben", "verbands", "sicherearbeit", "hersteller", "hinte", "messe",
                    "compdocs"}) {
                assertFalse(speaker + " in " + seen.content, seen.content.contains(speaker));
            }
            assertTrue("what is said stays content: " + seen.content, seen.content.contains(i == 0 ? "sensoren"
                    : i == 1 ? "sensorik" : "fehlalarme"));
        }
        // a role word that is no speaker is content: nobody is named behind it and nothing is given as said
        BookDuplicates.Seen duty = new BookDuplicates.Seen(section, CitationValidator.sentencesOf(
                "Die Hersteller müssen ihre Geräte vor dem Verkauf prüfen [3].").get(0), false, false);
        assertTrue(duty.content.toString(), duty.content.contains("hersteller"));
        // "laut" inside a word and as an adjective names no speaker
        BookDuplicates.Seen loud = new BookDuplicates.Seen(section, CitationValidator.sentencesOf(
                "Die Lautstärke der Maschinen ist laut Messung der Sensoren am Morgen besonders hoch [3].").get(0),
                false, false);
        assertTrue(loud.content.toString(), loud.content.contains("lautstärke")
                && loud.content.contains("maschinen") && loud.content.contains("sensoren"));
        // English, as the writer is asked to put it
        BookDuplicates.Seen english = new BookDuplicates.Seen(section, CitationValidator.sentencesOf(
                "According to the vendor Compdocs false alarms lead to alarm fatigue [4].").get(0), false, false);
        assertEquals(Arrays.asList("false", "alarms", "lead", "alarm", "fatigue"),
                new ArrayList<String>(english.content));
        // at the end of a sentence, as the writer is shown it since the books of 11.12.2026: the tag is read apart,
        // the content stays as it was
        String[][] tags = {{"False alarms lead to alarm fatigue, so Regional-Photovoltaik [4].", "photovoltaik"},
                {"False alarms lead to alarm fatigue [4], so die HTW Berlin.", "berlin"},
                {"False alarms lead to alarm fatigue, so balkonkraftwerk.blog [4].", "balkonkraftwerk"},
                {"False alarms lead to alarm fatigue, so der Verband [4].", "verband"},
                {"False alarms lead to alarm fatigue, says the vendor Compdocs [4].", "compdocs"}};
        for (String[] tagged : tags) {
            BookDuplicates.Seen end = new BookDuplicates.Seen(section, CitationValidator.sentencesOf(tagged[0]).get(0),
                    false, false);
            assertTrue(tagged[0] + " " + end.tag, end.tag.contains(tagged[1]));
            assertTrue(tagged[0] + " " + end.content, end.content.containsAll(Arrays.asList("false", "alarms", "lead",
                    "alarm", "fatigue")));
        }
        assertTrue(new BookDuplicates.Seen(section, CitationValidator.sentencesOf(
                "Die Sensoren melden jeden Sturz, so dass Helfer schnell kommen [3].").get(0), false, false).tag
                .isEmpty());
        // "so" that names nobody is no speaker: "so dass", "so viel"
        BookDuplicates.Seen soThat = new BookDuplicates.Seen(section, CitationValidator.sentencesOf(
                "Die Sensoren melden jeden Sturz, so dass Helfer schnell kommen [3].").get(0), false, false);
        assertTrue(soThat.content.toString(), soThat.content.contains("helfer"));
        // "so" before a list names no speaker: its first item is content (the second check of 11.12.2026)
        assertKept("Viele Kommunen fördern Balkonkraftwerke mit Zuschüssen, so Freiburg, Stuttgart und Heidelberg [2].",
                "Viele Kommunen fördern Balkonkraftwerke mit Zuschüssen, so Hannover, Bremen und Rostock [2].");
        // one example after "so" is content where the other sentence ends with another one (the fourth check)
        assertKept("Mehrere Städte zahlen einen Zuschuss für Balkonkraftwerke, so Freiburg [2].",
                "Mehrere Städte erlassen die Anmeldegebühr für Balkonkraftwerke, so Hannover [2].");
        // two sentences of one source that both end with its name say different things: both stay
        assertKept("Die Modulleistung bestimmt, wie viel Solarstrom ein Balkonkraftwerk erzeugen kann, so "
                + "Regional-Photovoltaik [2].", "Eine größere Modulfläche sorgt dafür, dass auch bei Bewölkung mehr "
                + "Strom erzeugt wird, so Regional-Photovoltaik [2].");
        // the fifth check: the tag never drops what stayed before it was read
        assertKept("Die Wärmepumpe senkt die Heizkosten im Winter deutlich, so der Hersteller Compdocs [1].",
                "Die Wärmepumpe senkt im Winter die Stromrechnung spürbar, so Compdocs [1].");
        assertKept("Die Anlage spart Strom, so der Hersteller Acme [1].",
                "Im Sommer spart die Anlage Strom und Wasser beim Betrieb, so der Hersteller Beta [1].");
        assertKept("The heat pump lowers heating bills in cold winters [1].",
                "Heating bills fall in cold winters, says Acme [1].");
        assertKept("Die Beratung zu Pflegegrad und Widerspruch ist kostenlos, so die Unabhängige Patientenberatung [1].",
                "Kostenlos ist die Beratung zu Pflegegrad und Widerspruch, abhängig vom Wohnort, so die Unabhängige "
                        + "Patientenberatung [1].");
        assertDropped("Die Anlage spart Stromkosten, so der Verband [1].",
                "Die Anlage spart Stromkosten, so der Verband [1].");
        // a long dotted token is no tag and breaks nothing
        StringBuilder dotted = new StringBuilder("Die Seite nennt Adressen, so a");
        for (int i = 0; i < 3000; i++) {
            dotted.append(".b");
        }
        assertTrue(new BookDuplicates.Seen(section, CitationValidator.sentencesOf(dotted + " [1].").get(0), false,
                false).tag.isEmpty());
    }

    /**
     * The pointing word behind a speaker or a verb. Sections 3.4 and 3.6 of the first book ("or1"): the first
     * sentence of 3.6 repeats the norm of 3.4 with the same numbers, and the sentence after it says "gilt dies für
     * nahezu jedes digitale Zeiterfassungssystem". Without the first one "dies" is the wrong thing.
     */
    @Test
    public void aSentenceTheNextOnePointsBackAtFromBehindItsSpeakerStays() {
        String norm = "Nach Angaben von Hrtime besteht in Unternehmen mit einem Betriebsrat ein Mitbestimmungsrecht "
                + "gemäß § 87 Abs. 1 Nr. 6 BetrVG, sobald technische Einrichtungen eingeführt werden, die dazu "
                + "bestimmt oder geeignet sind, das Verhalten oder die Leistung der Arbeitnehmer zu überwachen [22].";
        String again = "Nach Angaben des Anbieters reicht die bloße Eignung technischer Einrichtungen zur Überwachung "
                + "des Verhaltens oder der Leistung aus, um das Mitbestimmungsrecht des Betriebsrates nach § 87 Abs. "
                + "1 Nr. 6 BetrVG auszulösen [18][22].";
        String pointing = "Nach Angaben eines Anbieters gilt dies für nahezu jedes digitale Zeiterfassungssystem, "
                + "selbst wenn die Überwachung nicht der primäre Zweck ist [22].";
        assertDropped(norm, again);
        WrittenSection first = section("abschnitt-3-4", "Mitbestimmung", norm);
        WrittenSection later = section("abschnitt-3-6", "Zeiterfassung", again + " " + pointing);
        BookDuplicates.Result result = BookDuplicates.drop(Arrays.asList(first, later));
        assertTrue(droppedSentences(result).toString(), result.getDropped().isEmpty());
        assertSame(later, result.getSections().get(1));

        assertTrue(BookDuplicates.pointsBack("Nach Angaben des Herstellers ermöglicht dies eine deutlich höhere "
                + "Transparenz über tatsächliche Belastungen [4]."));
        assertTrue(BookDuplicates.pointsBack("Nach Angaben des Herstellers Softeq werden dabei insbesondere die "
                + "Elektromyografie (EMG) und die Herzfrequenzvariabilität (HRV) genutzt [1]."));
        assertTrue(BookDuplicates.pointsBack("Der Betriebsrat nimmt hierbei eine Doppelrolle ein [18]."));
        assertTrue(BookDuplicates.pointsBack("Unternehmen können dadurch die Effizienz steigern [2]."));
        assertTrue(BookDuplicates.pointsBack("Dabei bleibt die Position bekannt [15]."));
        assertTrue(BookDuplicates.pointsBack("Dadurch sinkt die Zahl der Unfälle [2]."));
        // behind the first comma the word belongs to a clause of its own; inside another word it is no word
        assertFalse(BookDuplicates.pointsBack("Unternehmen, die Wearables einsetzen, können dadurch die Effizienz "
                + "steigern [2]."));
        assertFalse(BookDuplicates.pointsBack("Die Diesel-Aggregate laufen im Dauerbetrieb [2]."));
        assertFalse(BookDuplicates.pointsBack(SHIRTS));
    }

    /**
     * The 2 of "CO2" is part of a name, no figure both sentences give. Sections 2.1 and 2.3 of the book "lokal2":
     * half the later sentence's content words stand in the earlier one, and both "hold the number 2".
     */
    @Test
    public void aDigitInsideANameIsNoFigureTwoSentencesShare() {
        String limits = "Wearables können zudem Lärmpegel überwachen und den Träger warnen, wenn Grenzwerte "
                + "überschritten werden, oder die Luftqualität hinsichtlich CO2-Gehalt und Schadstoffkonzentrationen "
                + "prüfen, um auf die Notwendigkeit von Belüftung oder Atemschutz hinzuweisen [13].";
        String air = "Zudem sind diese Geräte in der Lage, die Luftqualität durch die Messung von Luftfeuchtigkeit, "
                + "CO2-Gehalt oder Schadstoffkonzentrationen zu überwachen [13].";
        assertKept(limits, air);
        // made up: the same pair with a figure of its own is a repeat, so it is the name that kept it
        assertDropped(limits.replace("CO2-Gehalt", "2 % Gehalt"), air.replace("CO2-Gehalt", "2 % Gehalt"));
        // the number in a name still tells two statements apart: SpO2 is not SpO3
        assertKept("Die Geräte messen den Wert SpO2 am Handgelenk der Beschäftigten laufend [1].",
                "Die Geräte messen den Wert SpO3 am Handgelenk der Beschäftigten laufend [1].");
    }

    @Test
    public void whatGoesTakesItsMarkAndItsLastCitationWithItAndARepeatInsideASectionGoesToo() {
        WrittenSection.Mark gone = new WrittenSection.Mark(WrittenSection.Mark.Kind.ALS_TATSACHE, ALARM_AGAIN,
                "GEDECKT", "Aussage eines Herstellers als Tatsache", false);
        WrittenSection.Mark stays = new WrittenSection.Mark(WrittenSection.Mark.Kind.NICHT_GEDECKT, HELMETS,
                "NICHT_GEDECKT", "die Passage nennt keine Helme", false);
        // one section, two paragraphs: the second paragraph is the repeat and nothing else
        WrittenSection section = section("abschnitt-1-2", "Umweltsensorik in Wearables",
                LIMITS + "\n\n" + HELMETS + "\n\n" + ALARM_AGAIN.replace("[4]", "[7]"),
                map(4, "p-4", 15, "p-15", 7, "p-4"), Arrays.asList(gone(gone, "[7]"), stays));

        BookDuplicates.Result result = BookDuplicates.drop(Collections.singletonList(section));

        WrittenSection now = result.getSections().get(0);
        assertEquals("the paragraph that held nothing else is gone", LIMITS + "\n\n" + HELMETS, now.getText());
        assertEquals("abschnitt-1-2", result.getDropped().get(0).getKeptSectionId());
        assertEquals("the marker no sentence names any more is no citation of the section",
                new ArrayList<Integer>(Arrays.asList(4, 15)), new ArrayList<Integer>(now.getCitations().keySet()));
        assertEquals(Collections.singletonList(HELMETS), sentencesOf(now.getMarks()));
        assertEquals(1, now.count(WrittenSection.COUNT_DUPLICATES_DROPPED));
        assertEquals(now.toJson(), WrittenSection.fromJson(now.toJson()).toJson());
    }

    @Test
    public void aSectionWithoutTextAndASwitchedOffRunStayAsTheyAre() {
        WrittenSection failed = new WrittenSection("abschnitt-9", "Förderung", "Kapitel", 300,
                WrittenSection.Status.OHNE_STOFF, "kein Stoff", "", 0, null, null, null, null, null, "m", "h", 1, 0L,
                0L);
        WrittenSection limits = section("abschnitt-1-2", "Umweltsensorik in Wearables", LIMITS);
        WrittenSection practice = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien", ALARM_AGAIN);
        List<WrittenSection> book = Arrays.asList(failed, limits, practice);
        assertSame(failed, BookDuplicates.drop(book).getSections().get(0));
        BookDuplicates.Result off = BookDuplicates.none(book);
        assertEquals(book, off.getSections());
        assertTrue(off.getDropped().isEmpty());
    }

    @Test
    public void twoFormsOfOneWordAreOneWord() {
        assertTrue(BookDuplicates.sameWord("hersteller", "herstellers"));
        assertTrue("the infinitive with zu of a separable verb", BookDuplicates.sameWord("auszulösen", "auslösen"));
        assertFalse("a compound is another word", BookDuplicates.sameWord("sensor", "sensortypen"));
        assertFalse(BookDuplicates.sameWord("zugang", "gang"));
        assertFalse(BookDuplicates.sameWord("lärm", "lärms"));
    }

    // ----------------------------------------------------------------------------------------------- helpers

    private static WrittenSection.Mark gone(WrittenSection.Mark mark, String marker) {
        return new WrittenSection.Mark(mark.getKind(), mark.getSentence().replace("[4]", marker), mark.getVerdict(),
                mark.getReason(), mark.isRewritten());
    }

    private static Map<Integer, String> map(Object... pairs) {
        Map<Integer, String> out = new LinkedHashMap<Integer, String>();
        for (int i = 0; i < pairs.length; i += 2) {
            out.put((Integer) pairs[i], (String) pairs[i + 1]);
        }
        return out;
    }

    /** A written section whose marker n cites the passage p-n. */
    private static WrittenSection section(String id, String title, String text) {
        return section(id, title, text, null, Collections.<WrittenSection.Mark>emptyList());
    }

    private static WrittenSection section(String id, String title, String text, Map<Integer, String> passages,
                                          List<WrittenSection.Mark> marks) {
        List<WrittenSection.Citation> citations = new ArrayList<WrittenSection.Citation>();
        List<CitationValidator.Sentence> sentences = CitationValidator.sentencesOf(text);
        for (CitationValidator.Sentence sentence : sentences) {
            for (int marker : sentence.getCited()) {
                String passage = passages == null ? "p-" + marker : passages.get(marker);
                citations.add(new WrittenSection.Citation(marker, passage, "quelle-" + passage,
                        "Text der Passage " + passage));
            }
        }
        Map<String, Integer> counts = new LinkedHashMap<String, Integer>();
        counts.put("saetze", sentences.size());
        return new WrittenSection(id, title, "Kapitel", 300, WrittenSection.Status.OK, "", text, words(text),
                citations, null, marks, null, counts, "modell", "hash", 1, 0L, 0L);
    }

    private static int words(String text) {
        int n = 0;
        for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(text)) {
            n += sentence.plainText().split("\\s+").length;
        }
        return n;
    }

    private static List<String> texts(String text) {
        List<String> out = new ArrayList<String>();
        for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(text)) {
            out.add(sentence.getText());
        }
        return out;
    }

    private static List<String> droppedSentences(BookDuplicates.Result result) {
        List<String> out = new ArrayList<String>();
        for (BookDuplicates.Dropped dropped : result.getDropped()) {
            out.add(dropped.getSentence());
        }
        return out;
    }

    private static List<String> sentencesOf(List<WrittenSection.Mark> marks) {
        List<String> out = new ArrayList<String>();
        for (WrittenSection.Mark mark : marks) {
            out.add(mark.getSentence());
        }
        return out;
    }
}
