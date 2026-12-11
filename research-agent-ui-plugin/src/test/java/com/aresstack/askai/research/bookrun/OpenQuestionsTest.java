package com.aresstack.askai.research.bookrun;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The questions a finished book run leaves for the follow-up research: read from {@code book-run/ergebnis.json},
 * those without direct evidence first, then those answered from one source; outside the fence and failed checks stay
 * out; questions are matched by their wording.
 */
public class OpenQuestionsTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void theRuleNamesTheQuestionsWithoutDirectEvidenceAndThoseFromOneSource() {
        assertEquals(OpenQuestions.Kind.OHNE_BELEG, OpenQuestions.kindOf("NACHRECHERCHE", 0, 0));
        assertEquals(OpenQuestions.Kind.OHNE_BELEG, OpenQuestions.kindOf("NUR_HINWEISE", 0, 0));
        assertEquals(OpenQuestions.Kind.OHNE_BELEG, OpenQuestions.kindOf("offen", 0, 0));
        assertEquals(OpenQuestions.Kind.EINE_QUELLE, OpenQuestions.kindOf("BEANTWORTET", 3, 1));
        assertNull("two sources are enough", OpenQuestions.kindOf("BEANTWORTET", 3, 2));
        assertNull("unknown source count: not asked for", OpenQuestions.kindOf("BEANTWORTET", 3, 0));
        assertNull("the fence said no", OpenQuestions.kindOf("AUSSERHALB", 0, 0));
        assertNull("a model failure, the next run checks again", OpenQuestions.kindOf("PRUEFUNG_FEHLGESCHLAGEN", 0, 0));
        assertNull("evidence the book did not print: no search closes that",
                OpenQuestions.kindOf("NACHRECHERCHE", 2, 1));
        assertNull(OpenQuestions.kindOf(null, 0, 0));
    }

    @Test
    public void aWorkspaceWithoutAFinishedRunHasNoResult() throws IOException {
        assertNull(OpenQuestions.read(temp.newFolder("ws")));
    }

    @Test
    public void aBrokenFileIsAnErrorNotAnEmptyList() throws IOException {
        File ws = temp.newFolder("ws");
        write(ws, "{ not json");
        try {
            OpenQuestions.read(ws);
            fail("broken JSON");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("no valid JSON"));
        }
        write(ws, "{\"titel\":\"x\"}");
        try {
            OpenQuestions.read(ws);
            fail("no question list");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("fragen"));
        }
    }

    @Test
    public void theQuestionsComeOpenFirstThenSingleSourceOnceEachByWording() throws IOException {
        File ws = temp.newFolder("ws");
        JsonArray lines = new JsonArray();
        lines.add(line("F001", "Wie genau ist die Funkortung auf der Baustelle?", "BEANTWORTET", 4, 1));
        lines.add(line("F002", "Welche Normen gelten für Exoskelette?", "NACHRECHERCHE", 0, 0));
        lines.add(line("F003", "Was kostet ein Exoskelett?", "AUSSERHALB", 0, 0));
        lines.add(line("F004", "Welche Studien belegen weniger Rückenschmerzen?", "PRUEFUNG_FEHLGESCHLAGEN", 0, 0));
        lines.add(line("F005", "Welche Daten erfasst ein smarter Helm?", "BEANTWORTET", 5, 3));
        lines.add(line("F006", "Welche  Normen gelten für  Exoskelette ?", "NUR_HINWEISE", 0, 0));
        lines.add(line("F007", "Wer haftet bei einem Fehlalarm?", "OFFEN", 0, 0));
        lines.add(line("F008", "", "OFFEN", 0, 0));
        JsonObject json = new JsonObject();
        json.addProperty("titel", "Smarte Schutzausrüstung");
        json.add("fragen", lines);
        write(ws, json.toString());

        OpenQuestions.Result result = OpenQuestions.read(ws);

        List<String> ids = new ArrayList<String>();
        for (OpenQuestions.Question question : result.getQuestions()) {
            ids.add(question.getId());
        }
        assertEquals("open ones first; F006 is F002 in other spacing", "[F002, F007, F001]", ids.toString());
        assertEquals(OpenQuestions.Kind.EINE_QUELLE, result.getQuestions().get(2).getKind());
        assertEquals(4, result.getQuestions().get(2).getDirect());
        assertEquals(1, result.getQuestions().get(2).getDirectSources());
        assertEquals("NACHRECHERCHE", result.getQuestions().get(0).getState());
        assertEquals(2, result.count(OpenQuestions.Kind.OHNE_BELEG));
        assertEquals(1, result.count(OpenQuestions.Kind.EINE_QUELLE));
        assertEquals("the empty question is no question", 7, result.getAll());
        assertEquals(1, result.getFailedChecks());
        assertEquals("Smarte Schutzausrüstung", result.getTitle());
        File file = OpenQuestions.file(ws);
        assertEquals(file, result.getFile());
        assertEquals(file.lastModified() + ":" + file.length(), result.getBasis());
    }

    @Test
    public void aRunWithoutATitleGivesNoSubject() throws IOException {
        File ws = temp.newFolder("ws");
        JsonArray lines = new JsonArray();
        lines.add(line("F001", "Welche Normen gelten?", "NACHRECHERCHE", 0, 0));
        JsonObject json = new JsonObject();
        json.addProperty("titel", "Buch");
        json.add("fragen", lines);
        write(ws, json.toString());

        assertEquals("the stand-in of a run without a title is no subject", "", OpenQuestions.read(ws).getTitle());
    }

    @Test
    public void aQuestionOfAFoldedSectionIsReadByItsStateNotByTheHeadingItStandsUnder() throws IOException {
        // the book run folds a section of one sentence into its neighbour: "abschnitt" is the section as written,
        // "abschnittImBuch" the heading the book prints it under; neither decides whether a question is searched for
        File ws = temp.newFolder("ws");
        JsonArray lines = new JsonArray();
        JsonObject folded = line("F001", "Aus welchen Teilen besteht die Anlage?", "BEANTWORTET", 1, 1);
        folded.addProperty("abschnitt", "Aufbau der Anlage");
        folded.addProperty("abschnittImBuch", "Verwendung im Haushalt");
        lines.add(folded);
        JsonObject open = line("F002", "Welche Normen gelten?", "NACHRECHERCHE", 0, 0);
        open.addProperty("abschnitt", "Normen");
        open.addProperty("abschnittImBuch", "Verwendung im Haushalt");
        lines.add(open);
        JsonObject json = new JsonObject();
        json.addProperty("titel", "Balkonkraftwerke");
        json.add("fragen", lines);
        write(ws, json.toString());

        OpenQuestions.Result result = OpenQuestions.read(ws);
        assertEquals(2, result.getQuestions().size());
        assertEquals("Welche Normen gelten?", result.getQuestions().get(0).getText());
        assertEquals(OpenQuestions.Kind.OHNE_BELEG, result.getQuestions().get(0).getKind());
        assertEquals("Aus welchen Teilen besteht die Anlage?", result.getQuestions().get(1).getText());
        assertEquals(OpenQuestions.Kind.EINE_QUELLE, result.getQuestions().get(1).getKind());
        assertEquals("BEANTWORTET", result.getQuestions().get(1).getState());
    }

    @Test
    public void theCountOfTheBookRunAndTheReadListAgree() {
        java.util.Set<String> seen = new java.util.HashSet<String>();
        assertEquals(OpenQuestions.Kind.OHNE_BELEG, OpenQuestions.counted("Welche Normen gelten?", "OFFEN", 0, 0,
                seen));
        assertNull("the same wording in other spacing counts once",
                OpenQuestions.counted("Welche  Normen gelten ?", "NUR_HINWEISE", 0, 0, seen));
        assertNull("an empty wording is no question", OpenQuestions.counted(" ", "OFFEN", 0, 0, seen));
        assertNull("answered from two sources", OpenQuestions.counted("Wer haftet?", "BEANTWORTET", 3, 2, seen));
        assertEquals(OpenQuestions.Kind.EINE_QUELLE, OpenQuestions.counted("Wer haftet?", "BEANTWORTET", 3, 1, seen));
    }

    static JsonObject line(String id, String text, String state, int direct, int directSources) {
        JsonObject line = new JsonObject();
        line.addProperty("id", id);
        line.addProperty("frage", text);
        line.addProperty("stand", state);
        line.addProperty("abschnitt", "");
        line.addProperty("grund", "");
        line.addProperty("belegt", direct);
        line.addProperty("belegtQuellen", directSources);
        line.addProperty("hinweise", 0);
        line.addProperty("ohneUrteil", 0);
        return line;
    }

    static void write(File ws, String json) throws IOException {
        File file = OpenQuestions.file(ws);
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), json.getBytes(StandardCharsets.UTF_8));
    }
}
