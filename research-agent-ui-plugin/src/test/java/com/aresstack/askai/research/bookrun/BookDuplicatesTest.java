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
 * battery is made up, the book holds no two sentences that differ by a number alone.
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
    /** Section 2.1, its first paragraph. */
    private static final String FALLS_BEFORE = "Der Einsatz von Wearables im Arbeitsschutz umfasst verschiedene "
            + "technologische Ansätze zur Sturzerkennung, die insbesondere in gefährlichen Umgebungen wie Baustellen "
            + "Anwendung finden [1]. Durch die Erfassung von Lageveränderungen können diese Geräte feststellen, ob "
            + "eine Person gestürzt ist [1].";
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
        assertEquals("the airbag is released once in the book, the rest stands letter for letter",
                "Stürze gehören zu den häufigsten Unfällen [15].\n\n" + FALLS_BEFORE + " " + FALLS_AFTER,
                fallsNow.getText());
        WrittenSection practiceNow = result.getSections().get(3);
        assertEquals(PRACTICE_BEFORE + " " + PRACTICE_AFTER, practiceNow.getText());

        assertEquals(2, result.getDropped().size());
        BookDuplicates.Dropped airbag = result.getDropped().get(0);
        assertEquals("abschnitt-2-1", airbag.getSectionId());
        assertEquals(AIRBAG_AGAIN, airbag.getSentence());
        assertEquals(Collections.singletonList("p-1"), airbag.getPassageIds());
        assertEquals("abschnitt-1-3", airbag.getKeptSectionId());
        assertEquals("Positions- und Bewegungserfassung", airbag.getKeptSectionTitle());
        assertEquals(AIRBAG_FIRST, airbag.getKeptSentence());
        BookDuplicates.Dropped alarm = result.getDropped().get(1);
        assertEquals("abschnitt-4-3", alarm.getSectionId());
        assertEquals(ALARM_AGAIN, alarm.getSentence());
        assertEquals("Umweltsensorik in Wearables", alarm.getKeptSectionTitle());

        // the section says of itself what was done to it; what the writer counted stays what the writer counted
        assertEquals(1, fallsNow.count(WrittenSection.COUNT_DUPLICATES_DROPPED));
        assertEquals(falls.count("saetze"), fallsNow.count("saetze"));
        assertEquals(words(fallsNow.getText()), fallsNow.getWords());
        assertTrue(fallsNow.getWords() < falls.getWords());
        assertEquals("every passage is still cited by another sentence", falls.getCitations().keySet(),
                fallsNow.getCitations().keySet());
        // the sentences that stay are the sentences the sentence check judged: found by their text as before
        List<String> before = texts(falls.getText());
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

        assertTrue("the covered sentence of 2.1 is the only one the book prints", result.getDropped().isEmpty());
        assertSame(falls, result.getSections().get(1));
        assertFalse(BookRunExport.withoutUncovered(position).contains("Airbag"));
        assertTrue(BookRunExport.withoutUncovered(result.getSections().get(1)).contains(AIRBAG_AGAIN));

        // an earlier sentence with another mark still stands for a later marked one
        WrittenSection.Mark fact = new WrittenSection.Mark(WrittenSection.Mark.Kind.ALS_TATSACHE, AIRBAG_FIRST,
                "GEDECKT", "Aussage eines Herstellers als Tatsache", false);
        WrittenSection printed = section("abschnitt-1-3", "Positions- und Bewegungserfassung", POSITION, null,
                Collections.singletonList(fact));
        assertEquals(1, BookDuplicates.drop(Arrays.asList(printed, falls)).getDropped().size());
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

        WrittenSection free = section("abschnitt-2-1", "Prävention von Sturzunfällen", SHIRTS + " " + AIRBAG_FIRST);
        BookDuplicates.Result dropped = BookDuplicates.drop(Arrays.asList(first, free));
        assertEquals(1, dropped.getDropped().size());
        assertEquals(AIRBAG_FIRST, dropped.getSections().get(1).getText());

        for (String opening : new String[]{"Dies zeigt die Praxis [15].", "Dabei bleibt die Position bekannt [15]."}) {
            WrittenSection other = section("abschnitt-2-1", "Prävention von Sturzunfällen", SHIRTS + " " + opening);
            assertTrue(opening, BookDuplicates.drop(Arrays.asList(first, other)).getDropped().isEmpty());
        }
    }

    @Test
    public void onlyTheSamePassageMakesARepeatAndOnlyAnUnmarkedSentenceStandsForOne() {
        WrittenSection limits = section("abschnitt-1-2", "Umweltsensorik in Wearables", LIMITS);
        // the same number in another section is another passage there: a marker is the section's own
        WrittenSection other = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien", ALARM_AGAIN,
                Collections.singletonMap(Integer.valueOf(4), "p-anderswo"), Collections.<WrittenSection.Mark>emptyList());
        assertTrue(BookDuplicates.drop(Arrays.asList(limits, other)).getDropped().isEmpty());

        // a sentence that cites a passage the earlier one does not cite says more than it
        WrittenSection more = section("abschnitt-4-3", "Praxisbeispiele und Fallstudien",
                ALARM_AGAIN.replace("[4]", "[4, 9]"));
        assertTrue(BookDuplicates.drop(Arrays.asList(limits, more)).getDropped().isEmpty());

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

    private static List<String> sentencesOf(List<WrittenSection.Mark> marks) {
        List<String> out = new ArrayList<String>();
        for (WrittenSection.Mark mark : marks) {
            out.add(mark.getSentence());
        }
        return out;
    }
}
