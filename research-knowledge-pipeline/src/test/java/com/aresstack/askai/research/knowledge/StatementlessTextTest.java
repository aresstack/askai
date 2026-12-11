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
    public void aListBeforeAQuestionStays() {
        kind(Kind.STATEMENT, "Vorzüge einer Dachanlage\nmehr Fläche\nbessere Neigung\nNachteile\nhöherer Aufwand\n"
                + "Gerüst nötig\nRechnet sich die größere Anlage?");
        kind(Kind.QUESTIONS, "Häufige Fragen\nAllgemein\nWas kostet die Meldung?\nWer meldet an?");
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
    public void aFigureIsALeadOfItsLabel() {
        assertTrue(StatementlessText.isLead("87 %"));
        assertTrue(StatementlessText.isLead("1.200.000"));
        assertTrue(StatementlessText.isLead("1.299 €"));
        assertFalse(StatementlessText.isLead("27.02.2026"));
    }

    // ------------------------------------------------------------------------- review 2 (each a lost statement)

    @Test
    public void aFactListOrAClauseBeforeAQuestionStays() {
        kind(Kind.STATEMENT, "Vorteile\nKein Elektriker nötig\nWie melde ich die Anlage an?");
        kind(Kind.STATEMENT, "Kein Elektriker nötig\nKeine Genehmigung erforderlich\nWie melde ich die Anlage an?");
        kind(Kind.STATEMENT, "Key benefits\nNo electrician needed\nHow do I register?");
        kind(Kind.QUESTIONS, "FAQ: Häufige Fragen zur Meldung\nMuss ich die Anlage melden?");
        kind(Kind.QUESTIONS, "Gerät kaufen: Set oder Einzelteile?");
        kind(Kind.QUESTIONS, "Häufig gestellte Fragen\nWas kostet die Anmeldung?\nWer prüft die Daten?");
        kind(Kind.QUESTIONS, "Frequently asked questions\nWhat does it cost?\nWho checks the data?");
    }

    @Test
    public void aQuestionThatTellsAFactStays() {
        kind(Kind.STATEMENT, "Wussten Sie, dass die Meldung kostenlos ist?");
        kind(Kind.STATEMENT, "Did you know that the register is free?");
    }

    @Test
    public void aListOfNounsIsNoMenu() {
        kind(Kind.STATEMENT, "Häufige Beschwerden\nKopfweh\nMüdigkeit\nSchwindel\nÜbelkeit\nHusten");
        kind(Kind.STATEMENT, "Hauptort\nNordstadt\nSprache\nDeutsch\nWährung\nEuro");
        kind(Kind.STATEMENT, "Pro\nGünstig\nEinfach\nContra\nTeuer\nAufwendig");
    }

    @Test
    public void oneFrameWordDoesNotMakeAMenu() {
        kind(Kind.STATEMENT, "Im Preis enthalten\nLieferung\nMontage\nService");
        kind(Kind.STATEMENT, "Karriere\nWir suchen Elektriker\nBewerbung per E-Mail");
        kind(Kind.STATEMENT, "FAQ\nKein Elektriker nötig\nKeine Genehmigung nötig");
        kind(Kind.STATEMENT, "Kontakt\nRathausplatz 1\nMontag bis Freitag");
        kind(Kind.STATEMENT, "Kontakt\nWir suchen Elektriker\nBewerbung per E-Mail\nImpressum\nRückruf anfordern");
        kind(Kind.MENU, "Startseite\nThemen\nKontakt\nImpressum");
        kind(Kind.MENU, "Menü überspringen\nStartseite\nDaten\nHilfe\nSuche");
    }

    @Test
    public void rulesByParagraphAndFiguresAreNoContents() {
        kind(Kind.STATEMENT, "§ 3 gilt entsprechend\n§ 4 gilt nicht für kleine Anlagen\n§ 5 ist anzuwenden");
        kind(Kind.STATEMENT, "Section 1 applies to all owners\nSection 2 does not apply to guests\nSection 3 was repealed");
        kind(Kind.STATEMENT, "1.1 Konto anlegen\n1.2 Daten eingeben\n1.3 Antrag absenden");
        kind(Kind.STATEMENT, "Teil 1: 49 €\nTeil 2: 59 €\nTeil 3: 69 €");
        kind(Kind.STATEMENT, "Inhalt\n1 Modul\n1 Wechselrichter\n1 Kabel");
        kind(Kind.STATEMENT, "Contents\n2 panels\n1 inverter\n1 cable");
        kind(Kind.STATEMENT, "Nord ........ 1200\nMitte ........ 800\nSüd ........ 650");
        kind(Kind.STATEMENT, "Art. 1\nDie Regel gilt für alle Betreiber\nArt. 2\nDie Meldung bleibt kostenlos\nArt. 3\n"
                + "Die Frist beträgt einen Monat");
    }

    @Test
    public void aTitleWithAnAdjectiveOrAGapIsStillContents() {
        kind(Kind.CONTENTS, "§ 1 Anwendungsbereich\n§ 2 Begriffe\n§ 3 Prüfung gespeicherter Daten\n§ 4 (weggefallen)");
        kind(Kind.CONTENTS, "Inhalt\n1 Einleitung\n2 Grundlagen\n3 Meldung");
        kind(Kind.CONTENTS, "Einleitung ........ 3\nGrundlagen ........ 7\nMeldung ........ 12");
    }

    @Test
    public void aLeadingQuantityIsNoNumbering() {
        kind(Kind.STATEMENT, "10 Jahre Garantie auf alle Module");
        kind(Kind.STATEMENT, "12 Mitarbeiter");
        kind(Kind.STATEMENT, "100 % Ökostrom");
        kind(Kind.HEADING, "3. Anmeldung");
        kind(Kind.HEADING, "2.1 Fristen");
    }

    @Test
    public void aFigureAloneSaysSomethingAPageNumberNot() {
        kind(Kind.STATEMENT, "87 %");
        kind(Kind.STATEMENT, "1.299 €");
        kind(Kind.STATEMENT, "20 °C");
        kind(Kind.STATEMENT, "1.200.000");
        kind(Kind.NO_WORDS, "- 7 -");
        kind(Kind.NO_WORDS, "27.02.2026");
        kind(Kind.NO_WORDS, "1 2 3 4 5");
    }

    @Test
    public void aTwoWordPredicateIsAClauseAButtonNot() {
        kind(Kind.STATEMENT, "Versand kostenlos");
        kind(Kind.STATEMENT, "Eintritt frei");
        kind(Kind.HEADING, "Häufige Fragen");
        kind(Kind.HEADING, "Firma eintragen");
        kind(Kind.HEADING, "Mehr erfahren");
        kind(Kind.HEADING, "Grundsätzlich gilt:");
    }

    @Test
    public void aCreditUnderACaptionThatSaysSomethingStays() {
        kind(Kind.STATEMENT, "© Agentur\nRat beschließt neue Regel");
        kind(Kind.STATEMENT, "© Prüfstelle\nTestsieger\nNote gut");
        kind(Kind.FRAME, "© 2026 Musterfirma GmbH\nImpressum | Datenschutz");
        kind(Kind.FRAME, "© 2026 Musterfirma GmbH\nAlle Angaben ohne Gewähr");
    }

    @Test
    public void aSingleQuestionPairsWithAShortAnswerButNotWithALongStatementAQuestionNavigationOrTheFrame() {
        String q = "Muss ich das Gerät anmelden?";
        String longStatement = "Jede Anlage muss binnen eines Monats nach der "
                + "Inbetriebnahme im Register gemeldet werden, auch wenn sie nur wenig Strom erzeugt.";
        assertTrue(StatementlessText.pairsWithQuestion(q, Kind.CONTENTS, "1 Zweck\n2 Geltung\n3 Fristen"));
        assertTrue(StatementlessText.pairsWithQuestion(q, Kind.NO_WORDS, "01.07.2026"));
        assertTrue(StatementlessText.pairsWithQuestion(q, Kind.HEADING, "Beim Netzbetreiber"));
        assertTrue("a short statement means nothing without its question",
                StatementlessText.pairsWithQuestion(q, Kind.STATEMENT, "Nicht erforderlich"));
        assertFalse("a longer statement stays on its own, the question alone is its heading",
                StatementlessText.pairsWithQuestion(q, Kind.STATEMENT, longStatement));
        assertTrue("a figure in a line of the question's own is said nowhere else",
                StatementlessText.pairsWithQuestion("Förderstopp seit März 2026:\nWas bedeutet das für Anträge?",
                        Kind.STATEMENT, longStatement));
        assertTrue("so does one on the same line before the question",
                StatementlessText.pairsWithQuestion("Förderstopp seit März 2026: Was bedeutet das für Anträge?",
                        Kind.STATEMENT, longStatement));
        assertFalse("a figure the answer repeats is part of a heading",
                StatementlessText.pairsWithQuestion("Muss ein Gerät mit 800 Watt angemeldet werden?",
                        Kind.STATEMENT, longStatement.replace("wenig Strom", "800 Watt")));
        assertTrue("a figure the answer does not repeat is said nowhere else",
                StatementlessText.pairsWithQuestion("Warum ist der Zuschuss seit dem 1. März auf 1.200 Euro begrenzt?",
                        Kind.STATEMENT, longStatement));
        assertFalse("a figure is a whole number: 1.200 is no 200",
                StatementlessText.pairsWithQuestion("Gilt die Grenze von 200 Euro?", Kind.STATEMENT,
                        longStatement + " Die Grenze liegt bei 200 Euro."));
        assertTrue(StatementlessText.pairsWithQuestion("Gilt die Grenze von 200 Euro?", Kind.STATEMENT,
                longStatement + " Die Grenze liegt bei 1.200 Euro."));
        assertFalse(StatementlessText.pairsWithQuestion(q, Kind.MENU, "Startseite\nKontakt\nImpressum"));
        assertFalse(StatementlessText.pairsWithQuestion(q, Kind.QUESTIONS, "Wer prüft das?\nWas kostet das?"));
        assertFalse(StatementlessText.pairsWithQuestion(q, Kind.FRAME, "© 2026 Beispiel GmbH"));
        assertEquals(1, StatementlessText.questions("Häufige Fragen\nWas kostet die Meldung?"));
        assertEquals(2, StatementlessText.questions("Was kostet die Meldung?\nWer meldet an?"));
        assertEquals("a question with its options is one", 1,
                StatementlessText.questions("Wer zahlt den Zähler? Der Mieter oder der Vermieter?"));
        assertEquals("also with the options on a line of their own", 1,
                StatementlessText.questions("Wer trägt die Kosten der Reparatur?\nDer Mieter oder der Vermieter?"));
        assertEquals("a long second question with an or is a question", 2,
                StatementlessText.questions("Wer prüft die Daten?\nKann ich die Meldung selbst online abgeben oder "
                        + "brauche ich dafür einen Fachbetrieb?"));
        assertEquals("two questions on one line are two", 2,
                StatementlessText.questions("Wer prüft die Daten? Was kostet die Meldung?"));
    }

    @Test
    public void theNeighbourRulesKeepAnAnswerAndAnAnnouncedListAlsoOverSeveralTexts() {
        java.util.List<String> texts = java.util.Arrays.asList(
                "Hier beantworten wir die Fragen, die uns am häufigsten erreichen:",
                "Darf der Mieter die Wallbox selbst bestellen?",
                "Ja",
                "Bitte bringen Sie zum Termin diese Unterlagen mit:",
                "Personalausweis",
                "Meldebescheinigung",
                "Letzter Steuerbescheid",
                "Startseite\nKontakt\nImpressum",
                "Datenblatt");
        Kind[] kinds = new Kind[texts.size()];
        for (int i = 0; i < kinds.length; i++) {
            kinds[i] = StatementlessText.classify(texts.get(i));
        }
        assertEquals(Kind.QUESTIONS, kinds[1]);
        assertEquals(Kind.MENU, kinds[7]);
        boolean[] kept = StatementlessText.keptByNeighbours(texts, kinds, null);
        assertTrue("the announced question", kept[1]);
        assertTrue("its short answer, also after an announcement", kept[2]);
        assertTrue("every entry of an announced list", kept[4] && kept[5] && kept[6]);
        assertFalse("navigation ends the list", kept[7]);
        assertFalse("nothing after the navigation", kept[8]);
        boolean[] none = StatementlessText.keptByNeighbours(texts, kinds, new boolean[texts.size()]);
        assertFalse("a text that may not announce keeps no list", none[4]);
        assertTrue("the answer rule needs no announcement", none[1] && none[2]);
    }

    @Test
    public void abbreviationsAndOrdinalsDoNotEndASentence() {
        assertEquals(1, StatementlessText.units("Gilt z. B. für Anlagen bis 800 W.").size());
        assertEquals(2, StatementlessText.units("Gilt seit 2024. Vorher war es anders.").size());
        assertEquals(1, StatementlessText.units("Die Frist endet am 3. Juni des Jahres.").size());
        assertTrue(StatementlessText.isLead("Abschnitt 3."));
    }

    @Test
    public void aStatementEndingInAColonAnnouncesTheListAfterIt() {
        assertTrue(StatementlessText.announces("Der Standort entscheidet zuerst. Prüfen Sie in dieser Reihenfolge:"));
        assertTrue(StatementlessText.announces("Mitzubringen sind folgende Unterlagen:"));
        assertFalse("a heading with a colon announces nothing", StatementlessText.announces("Inhalt:"));
        assertFalse(StatementlessText.announces("Die Meldung ist kostenlos."));
        assertTrue("a no-break space after the colon is a space",
                StatementlessText.announces("Mitzubringen sind folgende Unterlagen:\u00a0"));
        for (String space : new String[] {"\u202f", "\u2007", "\u2009", "\u3000", "\u200b", "\ufeff", "\t \n"}) {
            assertTrue("every space after the colon is a space: " + (int) space.charAt(0),
                    StatementlessText.announces("Mitzubringen sind folgende Unterlagen:" + space));
        }
        assertTrue("a heading of two words with a colon announces", StatementlessText.announces("Zuständig ist:"));
        assertFalse(StatementlessText.announces("Zuständig ist"));
        assertTrue(StatementlessText.canFollowAnnouncement(StatementlessText.Kind.QUESTIONS));
        assertTrue(StatementlessText.canFollowAnnouncement(StatementlessText.Kind.CONTENTS));
        assertFalse(StatementlessText.canFollowAnnouncement(StatementlessText.Kind.MENU));
        assertFalse(StatementlessText.canFollowAnnouncement(StatementlessText.Kind.FRAME));
    }

    @Test
    public void everySpaceCharacterIsASpaceForTheRules() {
        String block = "Klären Sie vor dem Angebot unbedingt diese drei Punkte:\u202f\nZeigt die Fläche nach Süden?\n"
                + "Wirft ein Baum Schatten?\nTrägt der Dachstuhl das Gewicht?";
        assertEquals("a narrow no-break space after the colon ends the announcement", Kind.STATEMENT,
                StatementlessText.classify(block));
        assertEquals(Kind.STATEMENT, StatementlessText.classify(block.replace('\u202f', ' ')));
        assertEquals(StatementlessText.lines("Erste\u2009Zeile\u2028Zweite\u200bZeile\u00ad"),
                java.util.Arrays.asList("Erste Zeile", "ZweiteZeile"));
    }

    @Test(timeout = 5000)
    public void aLongRunOfSpacesIsStrippedInLinearTime() {
        StringBuilder text = new StringBuilder("Die Anlage ist seit dem Frühjahr beim Netzbetreiber gemeldet.\n");
        for (int i = 0; i < 20000; i++) {
            text.append("\u00a0\n");
        }
        text.append("Weitere Angaben folgen nach der Prüfung durch das Amt.");
        StringBuilder spaces = new StringBuilder("Mitzubringen sind folgende Unterlagen:");
        for (int i = 0; i < 40000; i++) {
            spaces.append(' ');
        }
        spaces.append('x');
        java.util.List<String> texts = java.util.Arrays.asList(text.toString(), spaces.toString(), "Kontakt");
        Kind[] kinds = {Kind.STATEMENT, Kind.STATEMENT, Kind.HEADING};
        boolean[] kept = StatementlessText.keptByNeighbours(texts, kinds, null);
        assertFalse("neither text ends in a colon", kept[2]);
    }

    @Test
    public void anAnnouncingHeadingAndAMixedListOfOneLineEntriesStay() {
        java.util.List<String> texts = java.util.Arrays.asList(
                "Zuständig ist:",
                "Das Bauamt der Gemeinde",
                "Für den Antrag brauchen Sie folgende Unterlagen:",
                "2 aktuelle Lichtbilder",
                "Personalausweis",
                "Steuerbescheid 2025",
                "aktuelle Gehaltsabrechnung",
                "Haben Sie einen Mietvertrag?",
                "Meldebescheinigung",
                "Die Unterlagen reichen Sie beim Bürgeramt ein.",
                "Inhalt:",
                "Gebühren",
                "Kontakt");
        Kind[] kinds = new Kind[texts.size()];
        for (int i = 0; i < kinds.length; i++) {
            kinds[i] = StatementlessText.classify(texts.get(i));
        }
        assertEquals(Kind.HEADING, kinds[0]);
        boolean[] kept = StatementlessText.keptByNeighbours(texts, kinds, null);
        assertTrue("the heading that announces and what it announces", kept[0] && kept[1]);
        for (int i = 3; i <= 8; i++) {
            assertTrue("entry " + i + " of the announced list, whatever its kind",
                    kinds[i] == Kind.STATEMENT || kept[i]);
        }
        assertFalse("a single word with a colon announces nothing", kept[10] || kept[11]);
        StringBuilder many = new StringBuilder();
        java.util.List<String> longList = new java.util.ArrayList<String>();
        longList.add("Mitzubringen sind folgende Unterlagen:");
        for (int i = 1; i <= StatementlessText.ANNOUNCED_TEXTS + 2; i++) {
            longList.add("Nachweis Nummer " + many.append('I'));
        }
        Kind[] longKinds = new Kind[longList.size()];
        for (int i = 0; i < longKinds.length; i++) {
            longKinds[i] = StatementlessText.classify(longList.get(i));
        }
        boolean[] longKept = StatementlessText.keptByNeighbours(longList, longKinds, null);
        assertTrue("the last entry within the limit",
                longKinds[StatementlessText.ANNOUNCED_TEXTS] == Kind.STATEMENT
                        || longKept[StatementlessText.ANNOUNCED_TEXTS]);
    }

    @Test
    public void aLetterlessAnswerAfterJoinedLeadsEndingInAQuestionStays() {
        java.util.List<String> texts = java.util.Arrays.asList(
                "Wer berät mich zum Wohngeld?\nDie Wohngeldstelle im Kreishaus\n"
                        + "Unter welcher Nummer erreiche ich die Wohngeldstelle?",
                "0761 2187 4410",
                "Bis wann muss der Antrag vorliegen?",
                "31.07.2027",
                "Die Wohngeldstelle prüft jeden Antrag binnen vier Wochen.",
                "Startseite");
        Kind[] kinds = new Kind[texts.size()];
        for (int i = 0; i < kinds.length; i++) {
            kinds[i] = StatementlessText.classify(texts.get(i));
        }
        assertEquals(Kind.STATEMENT, kinds[0]);
        assertEquals(Kind.NO_WORDS, kinds[1]);
        boolean[] kept = StatementlessText.keptByNeighbours(texts, kinds, null);
        assertTrue("the number that answers the last of the joined questions", kept[1]);
        assertTrue("a question and its date", kept[2] && kept[3]);
        assertFalse("a statement keeps no heading after it", kept[5]);
    }
}
