package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The record of the evidence check's verdicts a run keeps for the next run that takes its outline. */
public class KeptVerdictsTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static final int CHARS = EvidenceBundleJudge.Options.defaults().getPassageChars();

    @Test
    public void aRunKeepsItsOwnVerdictsOncePerTextWithoutFailuresThenTheTakenOnesItDidNotMeet() {
        Map<String, String> questions = wording("F001", "Wie tief?", "F002", "Wie groß?");
        List<EvidenceVerdict> given = Arrays.asList(
                verdict("F001", "p1", "text eins", EvidenceVerdict.Kind.BELEGT),
                verdict("F001", "p9", "text eins", EvidenceVerdict.Kind.KEIN), // the same text again: the first stays
                verdict("F001", "p2", "text zwei", EvidenceVerdict.Kind.FEHLER), // no verdict: asked again next time
                verdict("F003", "p3", "text drei", EvidenceVerdict.Kind.BELEGT), // no question of this run
                verdict("F002", "p1", "text eins", EvidenceVerdict.Kind.HINWEIS));
        List<EvidenceVerdict> earlier = Arrays.asList(
                verdict("F001", "p0", "text eins", EvidenceVerdict.Kind.KEIN), // met again this run: this run's stands
                verdict("F001", "p5", "text fünf", EvidenceVerdict.Kind.BELEGT)); // left the candidates: kept on

        KeptVerdicts kept = KeptVerdicts.of(questions, given, earlier, "m-1", "de", CHARS);

        assertEquals(3, kept.size());
        List<EvidenceVerdict> f1 = kept.of(outline("F001", "Wie tief?"));
        assertEquals(Arrays.asList("p1", "p5"), passages(f1));
        assertEquals(EvidenceVerdict.Kind.BELEGT, f1.get(0).getKind());
    }

    @Test
    public void theRecordReadsBackOnlyWhenTheResultNamesIt() throws IOException {
        KeptVerdicts kept = KeptVerdicts.of(wording("F001", "Wie tief?"), Arrays.asList(
                verdict("F001", "p1", "text eins", EvidenceVerdict.Kind.BELEGT),
                downgraded("F001", "p2", "text zwei")), Collections.<EvidenceVerdict>emptyList(), "m-1", "de",
                CHARS);
        File folder = temp.newFolder();
        String text = kept.toJsonText();
        Files.write(new File(folder, KeptVerdicts.FILE).toPath(), text.getBytes(StandardCharsets.UTF_8));
        Files.write(new File(folder, KeptOutline.FILE).toPath(), ("{\"lauf\": {\"" + KeptVerdicts.CHECKSUM_KEY
                + "\": \"" + KeptVerdicts.sha256(text) + "\"}}").getBytes(StandardCharsets.UTF_8));

        KeptVerdicts back = KeptVerdicts.read(folder, KeptVerdicts.checksumOf(folder));
        assertEquals(2, back.size());
        assertEquals("m-1", back.getBoundModel());
        assertEquals(CHARS, back.getPassageChars());
        List<EvidenceVerdict> f1 = back.of(outline("F001", "Wie tief?"));
        EvidenceVerdict first = f1.get(0);
        EvidenceVerdict original = kept.of(outline("F001", "Wie tief?")).get(0);
        assertEquals(original.getTextKey(), first.getTextKey());
        assertEquals(original.getQuote(), first.getQuote());
        assertEquals(original.getReason(), first.getReason());
        assertEquals(original.getSourceId(), first.getSourceId());
        assertEquals(original.getSourceUrl(), first.getSourceUrl());
        assertEquals(original.getModel(), first.getModel());
        assertEquals(original.getRound(), first.getRound());
        assertEquals(original.getTimeMillis(), first.getTimeMillis());
        assertEquals("both classes come back", EvidenceVerdict.Kind.BELEGT, f1.get(1).getJudgedKind());
        assertEquals(EvidenceVerdict.Kind.HINWEIS, f1.get(1).getKind());
        assertEquals("", back.whyNot("m-1", "de", CHARS));

        // a record the result does not name, or another one than it names, is never taken
        assertNull(KeptVerdicts.read(folder, ""));
        assertNull(KeptVerdicts.read(folder, KeptVerdicts.sha256(text + " ")));
        Files.write(new File(folder, KeptVerdicts.FILE).toPath(), (text + "\n").getBytes(StandardCharsets.UTF_8));
        assertNull(KeptVerdicts.read(folder, KeptVerdicts.checksumOf(folder)));
        assertNull("no record at all", KeptVerdicts.read(temp.newFolder(), "abc"));
        assertEquals("no result", "", KeptVerdicts.checksumOf(temp.newFolder()));
    }

    @Test
    public void aBrokenRecordIsUnreadable() throws IOException {
        File folder = temp.newFolder();
        String text = "{\"fragen\": [{\"id\": \"F001\", \"urteile\": [{\"urteil\": \"VIELLEICHT\"}]}]}";
        Files.write(new File(folder, KeptVerdicts.FILE).toPath(), text.getBytes(StandardCharsets.UTF_8));
        try {
            KeptVerdicts.read(folder, KeptVerdicts.sha256(text));
            fail("an unknown class is no valid record");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("no valid record"));
        }
    }

    @Test
    public void theVerdictsHoldOnlyForTheSameModelUnderTheSameRules() {
        KeptVerdicts kept = KeptVerdicts.of(wording("F001", "Wie tief?"), Collections.singletonList(
                verdict("F001", "p1", "text eins", EvidenceVerdict.Kind.BELEGT)),
                Collections.<EvidenceVerdict>emptyList(), "m-1", "de", CHARS);
        String model = "Das Modell der Belegprüfung ist nicht sicher dasselbe wie im letzten Lauf.";
        String rules = "Die Vorgaben der Belegprüfung haben sich mit einer neuen Programmversion geändert.";
        assertEquals("", kept.whyNot(" m-1 ", "de", CHARS));
        assertEquals(model, kept.whyNot("m-2", "de", CHARS));
        assertEquals("a host that cannot tell the model", model, kept.whyNot("", "de", CHARS));
        assertEquals("a record without the identity", model, KeptVerdicts.of(wording("F001", "Wie tief?"),
                Collections.<EvidenceVerdict>emptyList(), null, "", "de", CHARS).whyNot("", "de", CHARS));
        assertEquals("the check reads another length: other text keys", rules, kept.whyNot("m-1", "de", CHARS + 1));
        assertEquals("the English check asks otherwise", rules, kept.whyNot("m-1", "en", CHARS));
        assertTrue(!KeptVerdicts.rules("de").equals(KeptVerdicts.rules("en")));
    }

    @Test
    public void onlyVerdictsOfAQuestionOfTheSameIdAndWordingAreTaken() {
        KeptVerdicts kept = KeptVerdicts.of(wording("F001", "Wie tief?", "F002", "Wie groß?"), Arrays.asList(
                verdict("F001", "p1", "text eins", EvidenceVerdict.Kind.BELEGT),
                verdict("F002", "p2", "text zwei", EvidenceVerdict.Kind.BELEGT)),
                Collections.<EvidenceVerdict>emptyList(), "m-1", "de", CHARS);
        assertEquals(Arrays.asList("p1", "p2"), passages(kept.of(outline("F001", "Wie tief?", "F002", "Wie groß?"))));
        assertEquals("F002 asks something else now", Collections.singletonList("p1"),
                passages(kept.of(outline("F001", "Wie tief?", "F002", "Wie breit?"))));
        assertTrue(kept.of(null).isEmpty());
    }

    // ------------------------------------------------------------------------------------------------- helpers

    private static Map<String, String> wording(String... idsAndTexts) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        for (int i = 0; i < idsAndTexts.length; i += 2) {
            out.put(idsAndTexts[i], idsAndTexts[i + 1]);
        }
        return out;
    }

    private static KeptOutline outline(String... idsAndTexts) {
        List<KeptOutline.KeptQuestion> questions = new ArrayList<KeptOutline.KeptQuestion>();
        for (int i = 0; i < idsAndTexts.length; i += 2) {
            questions.add(new KeptOutline.KeptQuestion(idsAndTexts[i], idsAndTexts[i + 1],
                    StockQuestions.Relation.INNEN, ""));
        }
        return new KeptOutline("basis", "de", 1, "model", "m-1", "request", "Titel", Collections.singletonList(
                new KeptOutline.KeptSection("thema-1-1", "Abschnitt", "teil-1", "Teil", questions)));
    }

    private static EvidenceVerdict verdict(String question, String passage, String text, EvidenceVerdict.Kind kind) {
        if (kind == EvidenceVerdict.Kind.FEHLER) {
            return EvidenceVerdict.failed(question, passage, "s-" + passage, "https://" + passage + ".example",
                    text, "no answer", "model", 1, 5L);
        }
        String said = "Im Gartenteich gilt dazu Folgendes: " + text + ".";
        return EvidenceVerdict.judged(question, passage, "s-" + passage, "https://" + passage + ".example", said,
                kind, kind == EvidenceVerdict.Kind.BELEGT ? said : "", "sagt " + text, "model", 2, 7L);
    }

    /** A BELEGT whose quote does not stand in the passage: it holds as HINWEIS. */
    private static EvidenceVerdict downgraded(String question, String passage, String text) {
        return EvidenceVerdict.judged(question, passage, "s-" + passage, "https://" + passage + ".example", text,
                EvidenceVerdict.Kind.BELEGT, "steht nicht da", "sagt " + text, "model", 1, 3L);
    }

    private static List<String> passages(List<EvidenceVerdict> verdicts) {
        List<String> out = new ArrayList<String>();
        for (EvidenceVerdict verdict : verdicts) {
            out.add(verdict.getPassageId());
        }
        return out;
    }
}
