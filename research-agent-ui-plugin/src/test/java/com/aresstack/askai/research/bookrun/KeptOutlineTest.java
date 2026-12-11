package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The outline of a finished run kept for the next run of the same mission: stored as {@code gliederung} in its
 * {@code ergebnis.json}, read back whole or not at all, and taken only while mission, fence, language and length are
 * those it was drafted for.
 */
public class KeptOutlineTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    private static KeptOutline outline() {
        return new KeptOutline("abc123", "de", 7, "gemma4:12b", "m-0a1b2c", "f00d", "Regenwasser", Arrays.asList(
                new KeptOutline.KeptSection("thema-1-1", "Aufbau", "teil-1", "Anlage", Arrays.asList(
                        new KeptOutline.KeptQuestion("F001", "Woraus besteht die Anlage?",
                                StockQuestions.Relation.INNEN, "Gehört zum Auftrag."))),
                new KeptOutline.KeptSection("thema-1-2", "Nutzung", "teil-1", "Anlage", Arrays.asList(
                        new KeptOutline.KeptQuestion("F002", "Wofür eignet sich Regenwasser?",
                                StockQuestions.Relation.UNKLAR, ""),
                        new KeptOutline.KeptQuestion("F003", "Wie reinigt man einen Pool?",
                                StockQuestions.Relation.AUSSEN, "Ausgeschlossen."))),
                new KeptOutline.KeptSection("thema-2-1", "Förderung", "teil-2", "Kosten", Arrays.asList(
                        new KeptOutline.KeptQuestion("F004", "Welche Förderprogramme gibt es?",
                                StockQuestions.Relation.UNGEPRUEFT, "Das Modell fiel aus.")))));
    }

    @Test
    public void theBlockReadsBackAsItWasStoredWithItsChaptersIdsAndVerdicts() {
        KeptOutline kept = outline();
        JsonObject json = kept.toJson();
        assertEquals(2, json.getAsJsonArray("kapitel").size());
        assertEquals(2, json.getAsJsonArray("kapitel").get(0).getAsJsonObject().getAsJsonArray("abschnitte").size());

        KeptOutline back = KeptOutline.fromJson(json);
        assertEquals("abc123", back.getBasis());
        assertEquals("de", back.getLanguage());
        assertEquals(7, back.getSections());
        assertEquals("gemma4:12b", back.getModel());
        assertEquals("m-0a1b2c", back.getBoundModel());
        assertEquals("f00d", back.getRequest());
        assertEquals("Regenwasser", back.getTitle());
        assertEquals(4, back.questionCount());
        assertEquals(json, back.toJson());
        KeptOutline.KeptSection nutzung = back.getOutline().get(1);
        assertEquals("thema-1-2", nutzung.getId());
        assertEquals("teil-1", nutzung.getChapterId());
        assertEquals("Anlage", nutzung.getChapterTitle());
        assertEquals("F003", nutzung.getQuestions().get(1).getId());
        assertEquals(StockQuestions.Relation.AUSSEN, nutzung.getQuestions().get(1).getRelation());
        assertEquals("Ausgeschlossen.", nutzung.getQuestions().get(1).getReason());
    }

    @Test
    public void itFitsOnlyTheMissionFenceLanguageLengthModelAndRequestItWasDraftedFor() {
        KeptOutline kept = outline();
        assertEquals("", kept.whyNot("abc123", "DE ", 7, " gemma4:12b", "m-0a1b2c", "f00d"));
        assertEquals("Auftrag oder Weidezaun haben sich seit dem letzten Buchlauf geändert.",
                kept.whyNot("abc124", "de", 7, "gemma4:12b", "m-0a1b2c", "f00d"));
        assertEquals("Die Sprache hat sich seit dem letzten Buchlauf geändert.",
                kept.whyNot("abc123", "en", 7, "gemma4:12b", "m-0a1b2c", "f00d"));
        assertEquals("Der Umfang des Buchs hat sich seit dem letzten Buchlauf geändert.",
                kept.whyNot("abc123", "de", 8, "gemma4:12b", "m-0a1b2c", "f00d"));
        assertEquals("Das Modell für Gliederung und Fragen hat sich seit dem letzten Buchlauf geändert.",
                kept.whyNot("abc123", "de", 7, "gemma4:27b", "m-0a1b2c", "f00d"));
        assertEquals("Die Vorgaben für Gliederung und Fragen haben sich mit einer neuen Programmversion geändert.",
                kept.whyNot("abc123", "de", 7, "gemma4:12b", "m-0a1b2c", "beef"));
    }

    /**
     * In the app the research chat's name is the slot's, the same in every run: another model bound to the slot
     * shows only in the identity of the binding. An outline kept without that identity (an older version) or a host
     * that cannot tell it compares the name alone, so the outline of the older version is still taken.
     */
    @Test
    public void anotherModelBoundToTheSlotDraftsAnewEvenUnderTheSameName() {
        KeptOutline kept = new KeptOutline("abc123", "de", 7, "slot research.evidence", "m-0a1b2c", "f00d", "",
                outline().getOutline());
        assertEquals("", kept.whyNot("abc123", "de", 7, "slot research.evidence", "m-0a1b2c", "f00d"));
        assertEquals("Das Modell für Gliederung und Fragen hat sich seit dem letzten Buchlauf geändert.",
                kept.whyNot("abc123", "de", 7, "slot research.evidence", "m-9f8e7d", "f00d"));
        assertEquals("a host that cannot tell the binding compares the name", "",
                kept.whyNot("abc123", "de", 7, "slot research.evidence", "", "f00d"));

        JsonObject older = kept.toJson();
        older.remove("modellKennung");
        KeptOutline ofOlderVersion = KeptOutline.fromJson(older);
        assertEquals("", ofOlderVersion.getBoundModel());
        assertEquals("the outline of the version before the identity is kept by the next run", "",
                ofOlderVersion.whyNot("abc123", "de", 7, "slot research.evidence", "m-9f8e7d", "f00d"));
        assertEquals("Das Modell für Gliederung und Fragen hat sich seit dem letzten Buchlauf geändert.",
                ofOlderVersion.whyNot("abc123", "de", 7, "gemma4:27b", "m-9f8e7d", "f00d"));
    }

    /** The fingerprint of the outline request follows everything the request holds but the model. */
    @Test
    public void theFingerprintOfTheOutlineRequestFollowsFenceLanguageAndLength() {
        ResearchFence fence = ResearchFence.of("Ein Ratgeber über Regenwasser im eigenen Haus.");
        String request = KeptOutline.request(fence, "de", 7);
        assertEquals(64, request.length());
        assertEquals("the same request, the same fingerprint", request, KeptOutline.request(fence, "de", 7));
        assertNotEquals(request, KeptOutline.request(fence, "en", 7));
        assertNotEquals(request, KeptOutline.request(fence, "de", 8));
        assertNotEquals(request, KeptOutline.request(ResearchFence.of("Ein Ratgeber über Brunnen."), "de", 7));
        assertTrue("the request is the one the outline call sends", StockQuestions.outlineRequest(fence, "de", 7)
                .startsWith(StockQuestions.OUTLINE_SYSTEM_DE));
        assertTrue(StockQuestions.outlineRequest(fence, "de", 7).contains("etwa 7 Abschnitte"));
    }

    @Test
    public void aBlockThatIsNotWholeIsNoOutline() {
        assertNull(KeptOutline.fromJson(null));
        assertNull(KeptOutline.fromJson(new JsonArray()));
        assertNull("no chapters", KeptOutline.fromJson(new JsonObject()));

        JsonObject twice = outline().toJson();
        question(twice, 1, 0).addProperty("id", "F001");
        assertNull("one id twice", KeptOutline.fromJson(twice));

        JsonObject noWording = outline().toJson();
        question(noWording, 0, 0).addProperty("frage", " ");
        assertNull("a question without wording", KeptOutline.fromJson(noWording));

        JsonObject noTitle = outline().toJson();
        noTitle.getAsJsonArray("kapitel").get(0).getAsJsonObject().getAsJsonArray("abschnitte").get(0)
                .getAsJsonObject().addProperty("titel", "");
        assertNull("a section without title", KeptOutline.fromJson(noTitle));

        JsonObject noBasis = outline().toJson();
        noBasis.addProperty("basis", "");
        assertNull("no fingerprint of mission and fence: nothing to compare with", KeptOutline.fromJson(noBasis));

        JsonObject empty = outline().toJson();
        for (com.google.gson.JsonElement chapter : empty.getAsJsonArray("kapitel")) {
            for (com.google.gson.JsonElement section : chapter.getAsJsonObject().getAsJsonArray("abschnitte")) {
                section.getAsJsonObject().add("fragen", new JsonArray());
            }
        }
        assertNull("no question", KeptOutline.fromJson(empty));
    }

    @Test
    public void aVerdictThatCannotBeReadCountsAsNotCheckedSoTheRunChecksItAgain() {
        JsonObject json = outline().toJson();
        question(json, 0, 0).addProperty("weidezaun", "VIELLEICHT");
        question(json, 1, 0).remove("weidezaun");
        KeptOutline back = KeptOutline.fromJson(json);
        assertEquals(StockQuestions.Relation.UNGEPRUEFT, back.getOutline().get(0).getQuestions().get(0).getRelation());
        assertEquals(StockQuestions.Relation.UNGEPRUEFT, back.getOutline().get(1).getQuestions().get(0).getRelation());
    }

    @Test
    public void theOutlineOfTheLastRunIsReadFromItsResultInTheFolder() throws IOException {
        File runFolder = folder.newFolder("book-run");
        assertNull("no finished run", KeptOutline.read(runFolder));

        JsonObject result = new JsonObject();
        result.addProperty("titel", "Regenwasser");
        result.add("fragen", new JsonArray());
        write(runFolder, result.toString());
        assertNull("a run before outlines were kept", KeptOutline.read(runFolder));

        result.add(KeptOutline.KEY, outline().toJson());
        write(runFolder, result.toString());
        assertEquals(4, KeptOutline.read(runFolder).questionCount());

        write(runFolder, "{ kaputt");
        try {
            KeptOutline.read(runFolder);
            fail("broken JSON");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("no valid JSON"));
        }
        write(runFolder, "[]");
        try {
            KeptOutline.read(runFolder);
            fail("no object");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("no JSON object"));
        }
    }

    private static JsonObject question(JsonObject json, int section, int question) {
        int n = 0;
        for (com.google.gson.JsonElement chapter : json.getAsJsonArray("kapitel")) {
            for (com.google.gson.JsonElement s : chapter.getAsJsonObject().getAsJsonArray("abschnitte")) {
                if (n++ == section) {
                    return s.getAsJsonObject().getAsJsonArray("fragen").get(question).getAsJsonObject();
                }
            }
        }
        throw new AssertionError("no section " + section);
    }

    private static void write(File runFolder, String json) throws IOException {
        Files.write(new File(runFolder, KeptOutline.FILE).toPath(), json.getBytes(StandardCharsets.UTF_8));
    }
}
