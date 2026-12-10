package com.aresstack.askai.research.bookrun;

import org.junit.Test;

import java.time.LocalDate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * Passages that are out of date by their own words, on the case of the second real book (10.12.2026): its section
 * 4.5 printed, in a book dated 10.12.2026, that the use of wearables "derzeit" falls under § 32 BDSG and that § 26
 * BDSG "wird" decisive from 25.05.2018. The sentences below are that section's own, single ones; the other cases
 * are made up.
 */
public class StalePassagesTest {

    /** The day of the run that wrote the book. */
    private static final LocalDate RUN = LocalDate.of(2026, 12, 10);

    private static final String CURRENTLY = "Der Einsatz von Wearables im Beschäftigungsverhältnis unterliegt derzeit "
            + "insbesondere den rechtlichen Vorgaben des § 32 BDSG.";
    private static final String ANNOUNCED = "Ab dem 25.05.2018 wird jedoch der § 26 BDSG (neu) maßgeblich.";
    private static final String BESIDE = "Zusätzlich müssen das Telemediengesetz (TMG) oder das "
            + "Telekommunikationsgesetz (TKG) beachtet werden.";

    @Test
    public void aPassageThatAnnouncesADateBeforeTheRunAsComingIsOutOfDateWithAllItSays() {
        String passage = CURRENTLY + " " + ANNOUNCED + " " + BESIDE;

        StalePassages.Announcement announced = StalePassages.announced(passage, RUN);

        assertNotNull("the passage announces the 25.05.2018 as coming", announced);
        assertEquals("Ab dem 25.05.2018", announced.getPhrase());
        assertEquals(LocalDate.of(2018, 5, 25), announced.getDate());
        assertTrue(StalePassages.outOfDate(passage, RUN));
        assertTrue(StalePassages.outOfDate(ANNOUNCED, RUN));
        // what makes the passage old is the one sentence; its neighbours alone say nothing about their age
        assertFalse(StalePassages.outOfDate(CURRENTLY, RUN));
        assertFalse(StalePassages.outOfDate(BESIDE, RUN));
    }

    @Test
    public void whatHoldsSinceADateAnnouncesNothing() {
        assertNull(StalePassages.announced("Seit dem 25.05.2018 gilt § 26 BDSG für die Datenverarbeitung im "
                + "Beschäftigungsverhältnis.", RUN));
        assertFalse(StalePassages.outOfDate("Seit 2018 gilt die Verordnung in allen Mitgliedstaaten.", RUN));
        assertFalse(StalePassages.outOfDate("Since 25 May 2018 the regulation applies in all member states.", RUN));
        // "seit" with a noun between it and the date: the "am", "zum" or "on" inside is no lead-in of its own
        for (String holds : new String[]{
                "Seit dem Inkrafttreten am 25.05.2018 gilt die DSGVO.",
                "Seit der Einführung zum 1. Januar 2020 gelten strengere Grenzwerte.",
                "Since its launch on 12 March 2019 the device comes with GPS."}) {
            assertNull(holds, StalePassages.announced(holds, RUN));
        }
        // another clause of the sentence can still announce
        assertTrue(StalePassages.outOfDate("Seit 2015 gilt die Regel, ab 2018 wird sie verschärft.", RUN));
    }

    /** A span of years and the year something is from are told with the words of a deadline or a start. */
    @Test
    public void aSpanOfYearsAndTheYearSomethingIsFromAreNoDates() {
        for (String told : new String[]{
                "Im Zeitraum von 2015 bis 2020 werden jährlich rund 100.000 Unfälle gemeldet.",
                "Laut einer Studie von 2019 bis 2021 werden Wearables selten genutzt.",
                "In a study from 2019 the authors show that workers must be trained.",
                "Results from 2020 and 2021 will be published.",
                "Sales rose from 2019 and will rise further.",
                "From 2019 until 2021 the rules will be tested in three plants."}) {
            assertNull(told, StalePassages.announced(told, RUN));
        }
        // "from" with a year alone begins something only as "from … on"
        StalePassages.Announcement on = StalePassages.announced("From 2019 on, employers must record working time.",
                RUN);
        assertNotNull(on);
        assertEquals("From 2019 on", on.getPhrase());
        assertEquals(LocalDate.of(2019, 1, 1), on.getDate());
        assertTrue(StalePassages.outOfDate("The rule will apply from 2019 onwards.", RUN));
        // a deadline that is no span stays one
        assertTrue(StalePassages.outOfDate("Die Richtlinie von 2016 wird bis 2018 umgesetzt.", RUN));
    }

    /**
     * "im Mai 2018", "im Jahr 2018", "in May 2018" are how history is told, so they announce only with a plain
     * future: the same passage of the second book worded "Im Mai 2018 wird …" would have printed the same defect.
     */
    @Test
    public void aPointInTimeAnnouncesOnlyWithAPlainFutureBesideIt() {
        StalePassages.Announcement may = StalePassages.announced("Im Mai 2018 wird die DSGVO wirksam.", RUN);
        assertNotNull(may);
        assertEquals("Im Mai 2018", may.getPhrase());
        assertEquals("past when its whole month is", LocalDate.of(2018, 5, 31), may.getDate());
        assertEquals(LocalDate.of(2018, 12, 31), StalePassages.announced("Im Jahr 2018 wird die DSGVO wirksam.", RUN)
                .getDate());
        for (String announced : new String[]{
                "Die Verordnung wird im Mai 2018 wirksam.",
                "In May 2018 the GDPR will apply.",
                "The regulation will apply in May 2018.",
                "In 2018 the regulation will apply in all member states."}) {
            assertTrue(announced, StalePassages.outOfDate(announced, RUN));
        }
        for (String told : new String[]{
                // the historic present and the past
                "Im Jahr 2018 tritt die DSGVO in Kraft.",
                "Im Mai 2018 trat die DSGVO in Kraft.",
                "Im Jahr 2018 wurde die DSGVO wirksam.",
                "In 2018 the company was founded.",
                // the future belongs to another part of the clause
                "Wie im Jahr 2018 wird auch in diesem Jahr geprüft.",
                "Results published in 2019 will be updated.",
                "Der im Jahr 2018 gegründete Verband wird von den Betrieben getragen.",
                // not yet past: the month of the run has not ended
                "Im Dezember 2026 wird die Regel wirksam.",
                "In 2000 employees a works council will have more members."}) {
            assertFalse(told, StalePassages.outOfDate(told, RUN));
        }
    }

    /**
     * A date inside a noun phrase says of a thing when it was made; the verb of the clause belongs to the thing.
     * Every sentence here was read as an announcement and cost its whole passage (the review of 61126366); they
     * are made up, as are the announcements below them.
     */
    @Test
    public void aDateInsideANounPhraseAnnouncesNothing() {
        for (String told : new String[]{
                "Die am 1. Januar 2023 eingeführte Regelung gilt für alle Unternehmen mit mehr als 3.000 "
                        + "Beschäftigten.",
                "Der am 13.09.2022 ergangene Beschluss wird in der Literatur kritisiert.",
                "Dabei wird die im Jahr 2019 eingeführte Schnittstelle genutzt.",
                "Für bis zum 31.12.2021 geschlossene Verträge gilt das alte Recht.",
                "The regulation adopted on 14 April 2016 applies to all controllers in the Union.",
                "The standard published on 1 March 2019 must be applied to all new devices.",
                // an amount, not a year: an adjective with its noun stands where the verb of a date would
                "Ab 2000 gleichzeitigen Nutzern wird ein zweiter Server benötigt."}) {
            assertNull(told, StalePassages.announced(told, RUN));
        }
        // the same words around a date that is no part of a noun phrase still announce
        for (String announced : new String[]{
                ANNOUNCED,
                "Ab 2018 gelten Regeln für alle Betriebe.",
                "Es gelten ab dem 25. Mai 2018 neue Regeln.",
                "Es gelten ab dem 25. Mai 2018 verschärfte Regeln.",
                "Betriebe, für die ab dem 25. Mai 2018 neue Regeln gelten, brauchen ein Verzeichnis.",
                "Die Regel wird ab 2018 strengere Grenzwerte setzen.",
                "Im Jahr 2018 werden neue Regeln gelten.",
                "The rules will be enforced from 25 May 2018.",
                "The obligations will have changed by 2020.",
                "In May 2018 the GDPR will apply."}) {
            assertTrue(announced, StalePassages.outOfDate(announced, RUN));
        }
    }

    @Test
    public void theDateMustLieBeforeTheDayOfTheRun() {
        assertFalse("read before the date, the passage is right", StalePassages.outOfDate(ANNOUNCED,
                LocalDate.of(2018, 1, 15)));
        assertFalse("the day itself is not yet past", StalePassages.outOfDate(ANNOUNCED, LocalDate.of(2018, 5, 25)));
        assertTrue(StalePassages.outOfDate(ANNOUNCED, LocalDate.of(2018, 5, 26)));
        assertFalse(StalePassages.outOfDate("Ab dem 01.01.2027 gilt die neue Fassung der Verordnung.", RUN));
        assertFalse("the year of the run has not ended", StalePassages.outOfDate("Bis 2026 wird die Richtlinie "
                + "umgesetzt.", RUN));
        assertTrue(StalePassages.outOfDate("Bis 2025 wird die Richtlinie umgesetzt.", RUN));
    }

    @Test
    public void whatHappenedOnADateIsToldNotAnnounced() {
        assertFalse(StalePassages.outOfDate("Am 25.05.2018 trat die Verordnung in Kraft.", RUN));
        assertFalse(StalePassages.outOfDate("Bis zum 24.05.2018 galt die alte Fassung des Gesetzes.", RUN));
        assertFalse(StalePassages.outOfDate("Ab 2018 wurde die Regel verschärft, die bis heute gilt.", RUN));
        assertFalse(StalePassages.outOfDate("The regulation came into force on 25 May 2018.", RUN));
        assertFalse(StalePassages.outOfDate("From 2018 the rules were applied more strictly.", RUN));
        // the comma behind a date inside a sentence ends its clause: what follows is another statement
        for (String told : new String[]{
                "Das BAG entschied am 13.09.2022, dass Arbeitgeber die Arbeitszeit erfassen müssen.",
                "The GDPR, which came into force on 25 May 2018, applies to all processing.",
                "Die Verordnung trat in Kraft am 25.05.2018, heute gilt sie in allen Mitgliedstaaten.",
                // a past form the list does not know, and a present form or infinitive far from the date
                "Bis 2020 konnte die Unfallquote um 40 % gesenkt werden.",
                "Bis 2020 sank die Unfallquote in den beteiligten Betrieben und soll weiter sinken.",
                "Der Markt wuchs bis 2025 auf 70 Milliarden Dollar und wird weiter wachsen."}) {
            assertNull(told, StalePassages.announced(told, RUN));
        }
        // where the date opens the sentence, the comma behind it ends nothing
        assertTrue(StalePassages.outOfDate("As of 1 January 2019, employers must keep a register of all devices.",
                RUN));
        // the verb nearest to the date decides: decided in the past, announced for a day that was still to come
        assertTrue(StalePassages.outOfDate("Die Verordnung wurde 2016 beschlossen und gilt ab dem 25. Mai 2018.",
                RUN));
    }

    @Test
    public void germanDatesAsDayMonthAndYear() {
        assertEquals(LocalDate.of(2018, 5, 25), StalePassages.announced("Die Verordnung gilt ab dem 25. Mai 2018 "
                + "unmittelbar.", RUN).getDate());
        assertEquals(LocalDate.of(2019, 1, 1), StalePassages.announced("Zum 1. Januar 2019 tritt die Neufassung in "
                + "Kraft.", RUN).getDate());
        assertEquals("a month begins on its first day", LocalDate.of(2018, 5, 1), StalePassages.announced(
                "Ab Mai 2018 müssen Betriebe ein Verzeichnis führen.", RUN).getDate());
        assertEquals("a year begins on its first day", LocalDate.of(2018, 1, 1), StalePassages.announced(
                "Ab 2018 gilt die Pflicht für alle Betriebe.", RUN).getDate());
        assertEquals("a period ends on its last day", LocalDate.of(2020, 12, 31), StalePassages.announced(
                "Bis 2020 wird sich der Markt verdoppeln.", RUN).getDate());
        assertEquals("ab 2018", StalePassages.announced("Die Regel tritt ab 2018 in Kraft.", RUN).getPhrase());
        assertTrue(StalePassages.outOfDate("Am 12.03.2019 wird der Entwurf im Ausschuss beraten.", RUN));
        assertFalse("no such day", StalePassages.outOfDate("Ab dem 31.02.2018 wird die Regel angewendet.", RUN));
    }

    @Test
    public void aNumberWithAUnitIsNoYear() {
        assertFalse(StalePassages.outOfDate("Ab 2000 Euro wird ein Angebot eingeholt.", RUN));
        assertFalse(StalePassages.outOfDate("Ab 2000 kg gilt eine andere Grenze.", RUN));
        assertFalse(StalePassages.outOfDate("Ab 2.000 Stück wird ein Rabatt gewährt.", RUN));
        assertFalse(StalePassages.outOfDate("From 2000 employees a works council will have more members.", RUN));
        assertFalse(StalePassages.outOfDate("Nach § 26 Abs. 1 gilt das ab 18 Jahren.", RUN));
    }

    @Test
    public void englishDates() {
        StalePassages.Announcement announced = StalePassages.announced("From 25 May 2018, the regulation will apply "
                + "in all member states.", RUN);
        assertNotNull(announced);
        assertEquals("From 25 May 2018", announced.getPhrase());
        assertEquals(LocalDate.of(2018, 5, 25), announced.getDate());
        assertTrue(StalePassages.outOfDate("As of May 25, 2018, companies must report a breach within 72 hours.",
                RUN));
        assertTrue(StalePassages.outOfDate("The new rules take effect later; they will apply from 2018-05-25.", RUN));
        assertTrue(StalePassages.outOfDate("By 2020 the market will reach twice its size.", RUN));
        assertFalse(StalePassages.outOfDate("By 2030 the market will reach twice its size.", RUN));
    }

    @Test
    public void aTextWithoutADateOrWithoutWordsIsNotOutOfDate() {
        assertNull(StalePassages.announced(null, RUN));
        assertNull(StalePassages.announced("", RUN));
        assertNull(StalePassages.announced(CURRENTLY, null));
        assertFalse(StalePassages.outOfDate("Die Verordnung vom 25.05.2018 regelt den Schutz der Daten.", RUN));
        assertFalse("a date alone, no verb beside it", StalePassages.outOfDate("Stand: ab 2018.", RUN));
        // the character that marks a date inside the class is one icon fonts and extracted PDFs do hold
        assertNull(StalePassages.announced("\uE000 Ab 2030 gilt die Regel.", RUN));
        assertNull(StalePassages.announced("\uE0005\uE000 Ab 2030 gilt die Regel.", RUN));
        assertTrue(StalePassages.outOfDate("\uE000 Ab 2018 gilt die Regel \uE0007\uE000.", RUN));
    }
}
