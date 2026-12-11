package com.aresstack.askai.research.knowledge;

import com.aresstack.askai.research.knowledge.StatementlessText.Kind;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * Each rule of {@link StatementlessText} on short texts of our own (package D). The keep cases matter most: a text
 * that says something must never be set aside, whatever noise it carries.
 */
public class StatementlessTextTest {

    private static void kind(Kind expected, String text) {
        assertEquals(text, expected, StatementlessText.classify(text));
    }

    // ------------------------------------------------------------------------------------------- kept

    @Test
    public void aSentenceIsAStatement() {
        kind(Kind.STATEMENT, "Die Anlage muss innerhalb eines Monats gemeldet werden.");
        kind(Kind.STATEMENT, "Achtung: Der Stecker darf nicht im Regen liegen!");
    }

    @Test
    public void aSentenceAmongMenuLinesKeepsTheText() {
        kind(Kind.STATEMENT, "Startseite\nThemen\nKontakt\nDas Register ist für alle Betreiber verpflichtend.");
    }

    @Test
    public void aSentenceBrokenOverPdfLinesIsAStatement() {
        kind(Kind.STATEMENT, "Die Pflicht zur Meldung gilt auch für kleine\nAnlagen auf dem Balkon, sofern sie Strom\n"
                + "in das Netz abgeben.");
        kind(Kind.STATEMENT, "Der Betreiber trägt die Verantwortung für den sicheren Be-\ntrieb der Anlage.");
    }

    @Test
    public void aQuestionWithItsAnswerIsAStatement() {
        kind(Kind.STATEMENT, "Muss ich die Anlage melden?\nJa, beim zentralen Register.");
        kind(Kind.STATEMENT, "Was kostet ein Modul?\nZwischen 80 und 150 Euro");
    }

    @Test
    public void aQuestionFollowedByAListOfAnswersStays() {
        kind(Kind.STATEMENT, "Was gehört zum Set?\nZwei Module\nEin Wechselrichter\nEin Anschlusskabel");
    }

    @Test
    public void aShortFactListThatRunsOnStays() {
        kind(Kind.STATEMENT, "Angaben zum Energieträger,\nzur Leistung,\nzum Standort und\nzum Betreiber.");
        kind(Kind.STATEMENT, "nur bei festen Anlagen\nnicht bei mobilen Geräten");
    }

    @Test
    public void aNumberedListOfStepsIsNoTableOfContents() {
        kind(Kind.STATEMENT, "1. Konto im Portal anlegen\n2. Betreiber eintragen\n3. Anlage erfassen\n4. Bestätigung speichern");
    }

    @Test
    public void figuresAreNoHeading() {
        kind(Kind.STATEMENT, "2 Module à 400 Wp = 800 Wp Gesamtleistung");
        kind(Kind.STATEMENT, "Leistung 800 W, Gewicht 22 kg");
    }

    @Test
    public void aHeadingThatReadsLikeAClauseStays() {
        kind(Kind.STATEMENT, "Die Meldung bleibt weiterhin kostenlos");
    }

    @Test
    public void aContentsListThatRunsOnIntoTheBodyStays() {
        kind(Kind.STATEMENT, "§ 1 Zweck\n§ 2 Begriffe\n§ 3 Meldepflicht\n"
                + "Diese Ordnung regelt die Meldung kleiner Anlagen nach den Vorgaben des Gesetzes");
    }

    @Test
    public void aDataTableStays() {
        kind(Kind.STATEMENT, "Bayern\t1200\nHessen\t800\nSachsen\t650");
    }

    // ------------------------------------------------------------------------------------------- set aside

    @Test
    public void questionsWithoutAnswersAreSetAside() {
        kind(Kind.QUESTIONS, "Häufige Fragen\nWie melde ich die Anlage an? Was kostet die Meldung? Wer prüft die Daten?");
        kind(Kind.QUESTIONS, "Muss ich die Anlage beim Netzbetreiber anmelden?");
    }

    @Test
    public void aTableOfContentsIsSetAside() {
        kind(Kind.CONTENTS, "Inhaltsübersicht\nAbschnitt 1\nAllgemeines\n§ 1\nZweck\n§ 2\nBegriffe\n§ 3\n(weggefallen)");
        kind(Kind.CONTENTS, "Einleitung ........ 3\nGrundlagen ........ 5\nMeldung ........ 9\nAnhang ........ 14");
        kind(Kind.CONTENTS, "Inhalt\n1 Einleitung\n2 Technik\n3 Recht");
        kind(Kind.CONTENTS, "2.1 Module\n2.2 Wechselrichter\n2.3 Speicher\n3.1 Meldung");
    }

    @Test
    public void navigationIsSetAside() {
        kind(Kind.MENU, "Startseite\nThemen\nService\nPresse\nKontakt");
        kind(Kind.MENU, "Zum Inhalt springen\nÜber uns\nKarriere\nNewsletter");
    }

    @Test
    public void thePageFrameIsSetAside() {
        kind(Kind.FRAME, "© 2026 Beispielamt\nImpressum\nDatenschutz\nBarrierefreiheit");
        kind(Kind.FRAME, "Copyright Beispiel GmbH 2026");
    }

    @Test
    public void aHeadingAloneIsSetAside() {
        kind(Kind.HEADING, "Anmeldung im Register");
        kind(Kind.HEADING, "3. Anlage anmelden");
        kind(Kind.HEADING, "Häufige Fragen und Antworten");
        kind(Kind.HEADING, "§ 4 Meldepflicht");
        kind(Kind.HEADING, "Kapitel 2 Technik");
        kind(Kind.HEADING, "TECHNISCHE DATEN");
        kind(Kind.HEADING, "Ratgeber Balkon | Beispielseite");
    }

    @Test
    public void textWithoutWordsIsSetAside() {
        kind(Kind.NO_WORDS, "- 7 -");
        kind(Kind.NO_WORDS, "4.");
        kind(Kind.NO_WORDS, "");
    }

    @Test
    public void aShortFactWithoutFullStopStays() {
        kind(Kind.STATEMENT, "Die Garantie beträgt 10 Jahre");
        kind(Kind.STATEMENT, "Seit 1. Januar 2023 gilt der Nullsteuersatz");
        kind(Kind.STATEMENT, "Die Anlage kostet 500 Euro");
        kind(Kind.STATEMENT, "Die Frist beträgt einen Monat");
        kind(Kind.STATEMENT, "Zuständig ist der Netzbetreiber");
        kind(Kind.STATEMENT, "Kein Elektriker nötig");
        kind(Kind.STATEMENT, "Maximal sind 800 W.");
        kind(Kind.STATEMENT, "Die Stadt hat 3,7 Millionen Einwohner.[2]");
        kind(Kind.STATEMENT, "Preis ab 49,00 €");
        kind(Kind.STATEMENT, "Schritt 2: Daten eintragen:");
    }

    @Test
    public void aKeyWithItsValueStays() {
        kind(Kind.STATEMENT, "Gebühr: 25 Euro");
        kind(Kind.STATEMENT, "Einspeisevergütung 2024: 8,03 ct/kWh");
        kind(Kind.STATEMENT, "Zuständigkeit: Netzbetreiber");
        kind(Kind.STATEMENT, "Einwohner: 3,7 Millionen");
        kind(Kind.STATEMENT, "Leistung: 800 W\nGewicht: 22 kg");
    }

    @Test
    public void twoShortLinesAreNoHeading() {
        kind(Kind.STATEMENT, "12. März 2026\nRedaktion Beispiel");
        kind(Kind.STATEMENT, "Registration is free of charge\nNo approval from the grid operator is needed");
        kind(Kind.STATEMENT, "Kein Elektriker nötig\nKeine Genehmigung erforderlich");
        kind(Kind.STATEMENT, "Der Betreiber ist verpflichtet, die Anlage im\nMarktstammdatenregister einzutragen");
    }

    @Test
    public void questionsWithShortAnswersStay() {
        kind(Kind.STATEMENT, "Is it free?\nYes, completely free\nDo I need an electrician?\nNo, not for plug-in devices");
        kind(Kind.STATEMENT, "Wer ist zuständig?\nDer örtliche Netzbetreiber\nWo melde ich die Anlage?\nIm Register");
        kind(Kind.STATEMENT, "Ist die Anmeldung kostenpflichtig? Nein, sie ist kostenlos");
        kind(Kind.STATEMENT, "Bis wann?\nInnerhalb eines Monats");
    }

    @Test
    public void aShortListOfNounsIsNoMenu() {
        kind(Kind.STATEMENT, "Lieferumfang\nZwei Solarmodule\nEin Mikrowechselrichter");
        kind(Kind.STATEMENT, "Bayern\nHessen\nSachsen");
    }

    @Test
    public void pricesSpecsTimesAndDatesAreNoTableOfContents() {
        kind(Kind.STATEMENT, "Preise\n1.299 € Komplettset mit zwei Modulen\n2.499 € Set mit Speicher\n3.199 € Set mit Montage");
        kind(Kind.STATEMENT, "3.5 GHz Prozessor\n16 GB Arbeitsspeicher\n1.2 kg Gewicht");
        kind(Kind.STATEMENT, "10.30 Uhr Begrüßung\n11.00 Uhr Vortrag zur Meldepflicht\n12.30 Uhr Mittagspause");
        kind(Kind.STATEMENT, "01.03.24 Antrag eingereicht\n15.04.24 Bescheid erhalten\n02.05.24 Anlage in Betrieb");
    }

    @Test
    public void longTextsAreJudgedQuickly() {
        StringBuilder places = new StringBuilder("Einsatzgebiet");
        for (int i = 0; places.length() < StatementlessText.MAX_JUDGED_CHARS - 20; i++) {
            places.append(i == 0 ? "\n" : ", ").append("Ort-").append(i);
        }
        StringBuilder dots = new StringBuilder();
        while (dots.length() < StatementlessText.MAX_JUDGED_CHARS - 20) {
            dots.append("etwa z. b. die ");
        }
        long start = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            StatementlessText.classify(places.toString());
            StatementlessText.classify(dots.toString());
        }
        long millis = (System.nanoTime() - start) / 1_000_000L;
        assertTrue("100 judgements of near-limit texts took " + millis + " ms", millis < 5_000L);
        assertEquals(Kind.STATEMENT, StatementlessText.classify(places + places.toString()));
    }

    @Test
    public void lowerCaseFragmentsAreNoHeading() {
        kind(Kind.STATEMENT, "innerhalb eines Monats nach der Inbetriebnahme");
        kind(Kind.STATEMENT, "ab 49,00 €");
    }

    // ------------------------------------------------------------------------------------------- leads

    @Test
    public void aShortLineWithoutFullStopIsALead() {
        assertTrue(StatementlessText.isLead("Anmeldung im Register"));
        assertTrue(StatementlessText.isLead("Muss ich die Anlage melden?"));
        assertTrue(StatementlessText.isLead("Folgende Angaben werden gebraucht:"));
    }

    @Test
    public void aSentenceOrSeveralLinesAreNoLead() {
        assertFalse(StatementlessText.isLead("Die Anlage ist meldepflichtig."));
        assertFalse(StatementlessText.isLead("Startseite\nKontakt"));
        assertFalse(StatementlessText.isLead("Diese sehr lange Zeile ohne Punkt hat mehr Wörter als eine Überschrift "
                + "jemals haben sollte und geht weiter"));
        assertFalse(StatementlessText.isLead("- 3 -"));
    }

    @Test
    public void abbreviationsAndOrdinalsDoNotEndASentence() {
        assertEquals(1, StatementlessText.units("Gilt z. B. für Anlagen bis 800 W.").size());
        assertEquals(2, StatementlessText.units("Gilt seit 2024. Vorher war es anders.").size());
        assertEquals(1, StatementlessText.units("Die Frist endet am 3. Juni des Jahres.").size());
        assertTrue(StatementlessText.isLead("Abschnitt 3."));
    }
}
