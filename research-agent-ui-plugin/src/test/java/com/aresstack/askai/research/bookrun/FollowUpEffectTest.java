package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.memory.EvidenceVerdict;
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
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * What the follow-up research of the last run changed per searched question: read only for the result it was
 * planned for, each question's change between the last run and this one, matched by id and wording while the outline
 * was kept and by wording after a new draft, and the text the summary and the report give.
 */
public class FollowUpEffectTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static final String NORMS = "Welche Normen gelten für Zisternen?";
    private static final String COSTS = "Was kostet eine Zisterne?";
    private static final String PERMIT = "Wer genehmigt eine Zisterne?";
    private static final String SIZE = "Wie groß muss eine Zisterne sein?";

    private static JsonObject search(String entry, String id, String text, String kind, Integer sources,
                                     String... ids) {
        JsonObject s = new JsonObject();
        s.addProperty("eintrag", entry);
        s.addProperty("frage", id);
        s.addProperty("frageText", text);
        s.addProperty("art", kind);
        if (sources != null) {
            s.addProperty("stand", "DONE");
            s.addProperty("quellen", sources);
            JsonArray list = new JsonArray();
            for (String source : ids) {
                list.add(source);
            }
            s.add("quellenIds", list);
        }
        return s;
    }

    /** A run folder with the result of a run and the record of a follow-up research planned for it. */
    private File folder(JsonObject... searches) throws IOException {
        File ws = temp.newFolder();
        JsonArray lines = new JsonArray();
        lines.add(OpenQuestionsTest.line("F001", NORMS, "NACHRECHERCHE", 0, 0));
        lines.add(OpenQuestionsTest.line("F002", COSTS, "BEANTWORTET", 2, 1));
        lines.add(OpenQuestionsTest.line("F003", PERMIT, "BEANTWORTET", 1, 1));
        lines.add(OpenQuestionsTest.line("F004", SIZE, "BEANTWORTET", 3, 2));
        JsonObject result = new JsonObject();
        result.addProperty("titel", "Zisternen");
        result.add("fragen", lines);
        OpenQuestionsTest.write(ws, result.toString());
        File folder = OpenQuestions.file(ws).getParentFile();
        writeRecord(folder, searches);
        return folder;
    }

    private static void writeRecord(File folder, JsonObject... searches) throws IOException {
        writeRecord(folder, true, searches);
    }

    private static void writeRecord(File folder, boolean finished, JsonObject... searches) throws IOException {
        File result = new File(folder, OpenQuestions.FILE);
        JsonObject record = new JsonObject();
        record.addProperty("zeit", "2026-12-11T09:00:00Z");
        record.addProperty("basis", result.lastModified() + ":" + result.length());
        JsonArray list = new JsonArray();
        for (JsonObject search : searches) {
            list.add(search);
        }
        record.add("suchen", list);
        record.addProperty("beendet", finished);
        Files.write(new File(folder, FollowUpSearches.RECORD).toPath(),
                record.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static BookRun.QuestionLine line(String id, String text, BookRun.QuestionLine.State state, int direct,
                                             int directSources) {
        return new BookRun.QuestionLine(new BookRun.Question(id, text, BookRun.Question.Origin.PFLICHT, "", null),
                state, "", "Grund " + id, direct, 0, 0, directSources);
    }

    @Test
    public void onlyARecordPlannedForTheResultOfTheLastRunIsCompared() throws Exception {
        File empty = temp.newFolder();
        assertNull("no run", FollowUpEffect.read(empty));

        File folder = folder(search("e1", "F001", NORMS, "OHNE_BELEG", 1, "s1"));
        FollowUpEffect.Before before = FollowUpEffect.read(folder);
        assertNotNull(before);
        assertEquals(1, before.size());

        new File(folder, FollowUpSearches.RECORD).delete();
        assertNull("no follow-up research", FollowUpEffect.read(folder));

        writeRecord(folder);
        assertNull("a record without a search", FollowUpEffect.read(folder));

        writeRecord(folder, search("e1", "F001", NORMS, "OHNE_BELEG", 1, "s1"));
        File record = new File(folder, FollowUpSearches.RECORD);
        String given = new String(Files.readAllBytes(record.toPath()), StandardCharsets.UTF_8).replace(
                "\"beendet\":true", "\"beendet\":true,\"abgebrochen\":\"Cancelled by /stop-search-plan\"");
        Files.write(record.toPath(), given.getBytes(StandardCharsets.UTF_8));
        assertNull("a research given up", FollowUpEffect.read(folder));

        writeRecord(folder, search("e1", "F001", NORMS, "OHNE_BELEG", 1, "s1"));
        File result = new File(folder, OpenQuestions.FILE);
        Files.write(result.toPath(), (new String(Files.readAllBytes(result.toPath()), StandardCharsets.UTF_8) + " ")
                .getBytes(StandardCharsets.UTF_8));
        assertNull("a newer result than the one it was planned for", FollowUpEffect.read(folder));
    }

    @Test
    public void everyChangeOfASearchedQuestionHasItsName() {
        FollowUpEffect.Line none = new FollowUpEffect.Line("F001", NORMS, "NACHRECHERCHE", 0, 0);
        FollowUpEffect.Line one = new FollowUpEffect.Line("F002", COSTS, "BEANTWORTET", 2, 1);
        FollowUpEffect.Searched without = new FollowUpEffect.Searched(none, OpenQuestions.Kind.OHNE_BELEG);
        FollowUpEffect.Searched single = new FollowUpEffect.Searched(one, OpenQuestions.Kind.EINE_QUELLE);
        BookRun.QuestionLine.State answered = BookRun.QuestionLine.State.BEANTWORTET;
        String[][] cases = {
                {"BEANTWORTET", "w", "BEANTWORTET", "2", "1"},
                {"UNVERAENDERT", "w", "NACHRECHERCHE", "0", "0"},
                {"UNVERAENDERT", "w", "NUR_HINWEISE", "0", "0"},
                {"ANDERS", "w", "OFFEN", "1", "1"},
                {"ANDERS", "w", "AUSSERHALB", "0", "0"},
                {"ANDERS", "w", "PRUEFUNG_FEHLGESCHLAGEN", "0", "0"},
                {"MEHR_QUELLEN", "s", "BEANTWORTET", "4", "3"},
                {"UNVERAENDERT", "s", "BEANTWORTET", "2", "1"},
                {"WENIGER", "s", "OFFEN", "1", "1"},
                {"WENIGER", "s", "NACHRECHERCHE", "0", "0"},
                {"ANDERS", "s", "PRUEFUNG_FEHLGESCHLAGEN", "0", "0"},
                {"ANDERS", "s", "AUSSERHALB", "0", "0"}};
        for (String[] c : cases) {
            BookRun.QuestionLine now = line("F009", NORMS, BookRun.QuestionLine.State.valueOf(c[2]),
                    Integer.parseInt(c[3]), Integer.parseInt(c[4]));
            assertEquals(Arrays.toString(c), FollowUpEffect.Change.valueOf(c[0]),
                    FollowUpEffect.Entry.change("w".equals(c[1]) ? without : single, now));
        }
        assertEquals(FollowUpEffect.Change.FEHLT, FollowUpEffect.Entry.change(without, null));
        assertEquals("answered without direct evidence is no answer", FollowUpEffect.Change.UNVERAENDERT,
                FollowUpEffect.Entry.change(without, line("F001", NORMS, answered, 0, 0)));
    }

    /** The kept outline: matched by id and wording; the summary names each change, the others and the sources. */
    @Test
    public void theTextNamesEverySearchedQuestionTheOthersAndWhereTheFoundSourcesAre() throws Exception {
        File folder = folder(
                search("e1", "F001", NORMS, "OHNE_BELEG", 2, "s1", "s2"),
                search("e2", "F001", NORMS, "OHNE_BELEG", 1, "s2"),
                search("e3", "F002", COSTS, "EINE_QUELLE", 1, "s3"),
                search("e4", "F003", PERMIT, "EINE_QUELLE", 0));
        FollowUpEffect effect = FollowUpEffect.read(folder).after(Arrays.asList(
                line("F001", NORMS, BookRun.QuestionLine.State.BEANTWORTET, 2, 2),
                line("F002", COSTS, BookRun.QuestionLine.State.BEANTWORTET, 3, 2),
                line("F003", PERMIT, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F004", SIZE, BookRun.QuestionLine.State.BEANTWORTET, 3, 1)), true,
                new HashSet<String>(Arrays.asList("s1", "alt")), new HashSet<String>(Collections.singletonList("s3")));

        assertEquals("Wirkung der Nachrecherche (3 gesuchte Fragen): 1 jetzt beantwortet, 1 jetzt aus mehreren "
                + "Quellen, 1 unverändert.\n"
                + "- F001 „" + NORMS + "“: vorher ohne direkten Beleg, jetzt beantwortet aus 2 Quellen (2 Suchen, 2 "
                + "neue Quellen).\n"
                + "- F002 „" + COSTS + "“: vorher aus einer Quelle, jetzt aus 2 Quellen (1 Suche, 1 neue Quelle).\n"
                + "- F003 „" + PERMIT + "“: unverändert aus einer Quelle (1 Suche, 0 neue Quellen).\n"
                + "Übrige Fragen: 0 von 1 haben ihren Stand geändert, 1 nur die Zahl ihrer Quellen (die "
                + "Belegprüfung schwankt schon zwischen zwei Läufen auf demselben Korb; dazu wirken neue Quellen, die "
                + "neue Bewertung der Quellen und das neue Schreiben auf alle Fragen).\n"
                + "Quellen der Nachrecherche: 1 im Korb dieses Laufs, 1 noch ohne Passagen (fehlt in diesem Lauf; sie "
                + "wird im Hintergrund zerlegt), 1 nicht im Korb (ausgeschlossen oder nicht freigegeben).",
                effect.text(FollowUpEffect.CHAT_LINES));
        assertEquals(1, effect.getChanged());
        assertEquals(1, effect.getCompared());

        String limited = effect.text(2);
        assertTrue(limited, limited.contains("\n- F002 „"));
        assertFalse(limited, limited.contains("\n- F003 „"));
        assertTrue(limited, limited.contains("\n- … und 1 weitere in bericht.txt.\n"));

        JsonObject json = effect.toJson();
        assertEquals(3, json.getAsJsonArray("fragen").size());
        JsonObject first = json.getAsJsonArray("fragen").get(0).getAsJsonObject();
        assertEquals("BEANTWORTET", first.get("aenderung").getAsString());
        assertEquals(2, first.get("suchen").getAsInt());
        assertEquals(2, first.get("neueQuellen").getAsInt());
        assertEquals(0, first.getAsJsonObject("vorher").get("belegt").getAsInt());
        assertEquals(2, first.getAsJsonObject("jetzt").get("belegtQuellen").getAsInt());
        assertEquals(1, json.getAsJsonObject("quellen").get("ohnePassagen").getAsInt());
        assertTrue(json.get("gliederungAusLetztemLauf").getAsBoolean());
    }

    /**
     * A new outline: the ids name other questions, so only the wording matches; a question no longer asked says so;
     * searches still running and a record without source ids leave out what they cannot know.
     */
    @Test
    public void afterANewOutlineOnlyTheWordingMatchesAndWhatIsNotKnownIsLeftOut() throws Exception {
        JsonObject running = search("e1", "F001", NORMS, "OHNE_BELEG", null);
        JsonObject withoutIds = search("e2", "F002", COSTS, "EINE_QUELLE", 2);
        withoutIds.remove("quellenIds");
        File folder = folder(running, withoutIds);
        List<BookRun.QuestionLine> lines = new ArrayList<BookRun.QuestionLine>(Arrays.asList(
                line("F001", COSTS, BookRun.QuestionLine.State.BEANTWORTET, 2, 1),
                line("F002", "Wie reinigt man eine Zisterne?", BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F003", PERMIT, BookRun.QuestionLine.State.BEANTWORTET, 1, 1)));
        FollowUpEffect effect = FollowUpEffect.read(folder).after(lines, false, Collections.<String>emptySet(),
                Collections.<String>emptySet());

        assertEquals("Wirkung der Nachrecherche (2 gesuchte Fragen): 1 unverändert, 1 nicht mehr gefragt. Die "
                + "Gliederung wurde neu entworfen: verglichen wird, was mit gleichem Wortlaut wieder gefragt ist.\n"
                + "- (vorher F001) „" + NORMS + "“: vorher ohne direkten Beleg, in diesem Buch nicht mehr gefragt.\n"
                + "- F001 (vorher F002) „" + COSTS + "“: unverändert aus einer Quelle (1 Suche, 2 neue Quellen).\n"
                + "Übrige Fragen: 0 von 1 haben ihren Stand geändert, keine die Zahl ihrer Quellen.",
                effect.text(FollowUpEffect.CHAT_LINES));
        assertNull("no source ids, no sources block", effect.toJson().get("quellen"));
        assertEquals("a question this run does not ask has no id in it", "", effect.getEntries().get(0).getId());
        assertEquals("F001", effect.getEntries().get(0).getEarlierId());
        JsonObject gone = effect.toJson().getAsJsonArray("fragen").get(0).getAsJsonObject();
        assertEquals("", gone.get("id").getAsString());
        assertEquals("F001", gone.get("idVorher").getAsString());
        JsonObject moved = effect.toJson().getAsJsonArray("fragen").get(1).getAsJsonObject();
        assertEquals("F001", moved.get("id").getAsString());
        assertEquals("F002", moved.get("idVorher").getAsString());

        // kept, but the id names another wording: matched by the wording, never by the id alone
        FollowUpEffect kept = FollowUpEffect.read(folder).after(lines, true, Collections.<String>emptySet(),
                Collections.<String>emptySet());
        assertEquals(FollowUpEffect.Change.FEHLT, kept.getEntries().get(0).getChange());
        assertEquals("F001", kept.getEntries().get(1).getId());
        assertEquals(FollowUpEffect.Change.UNVERAENDERT, kept.getEntries().get(1).getChange());
    }

    /**
     * A search the source limit held back (PENDING when the bounded follow-up ended) or search hygiene skipped did
     * not run: the line says so instead of "1 Suche, 0 neue Quellen", and the head counts the questions none of
     * whose searches ran.
     */
    @Test
    public void aSearchThatDidNotRunIsNamedSoAndNotCountedAsSearched() throws Exception {
        JsonObject held = search("e2", "F002", COSTS, "EINE_QUELLE", 0);
        held.addProperty("stand", "PENDING");
        JsonObject skipped = search("e3", "F003", PERMIT, "EINE_QUELLE", 0);
        skipped.addProperty("stand", "SKIPPED");
        JsonObject failed = search("e4", "F001", NORMS, "OHNE_BELEG", 0);
        failed.addProperty("stand", "FAILED");
        JsonObject heldToo = search("e5", "F001", NORMS, "OHNE_BELEG", 0);
        heldToo.addProperty("stand", "PENDING");
        File folder = folder(failed, heldToo, held, skipped);
        FollowUpEffect effect = FollowUpEffect.read(folder).after(Arrays.asList(
                line("F001", NORMS, BookRun.QuestionLine.State.NACHRECHERCHE, 0, 0),
                line("F002", COSTS, BookRun.QuestionLine.State.BEANTWORTET, 2, 1),
                line("F003", PERMIT, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F004", SIZE, BookRun.QuestionLine.State.BEANTWORTET, 3, 2)), true,
                Collections.<String>emptySet(), Collections.<String>emptySet());

        String text = effect.text(FollowUpEffect.CHAT_LINES);
        assertTrue(text, text.startsWith("Wirkung der Nachrecherche (3 gesuchte Fragen, für 2 davon lief keine "
                + "Suche): 3 unverändert.\n"));
        assertTrue(text, text.contains("\n- F001 „" + NORMS + "“: unverändert ohne direkten Beleg (1 Suche, 0 neue "
                + "Quellen; 1 Suche wegen der Quellengrenze nicht gelaufen).\n"));
        assertTrue(text, text.contains("\n- F002 „" + COSTS + "“: unverändert aus einer Quelle (1 Suche wegen der "
                + "Quellengrenze nicht gelaufen).\n"));
        assertTrue(text, text.contains("\n- F003 „" + PERMIT + "“: unverändert aus einer Quelle (1 Suche "
                + "übersprungen).\n"));
        assertFalse(text, text.contains("0 Suchen"));
        JsonObject costs = effect.toJson().getAsJsonArray("fragen").get(1).getAsJsonObject();
        assertEquals(0, costs.get("suchen").getAsInt());
        assertEquals(1, costs.get("nichtGelaufen").getAsInt());
        assertEquals(0, costs.get("uebersprungen").getAsInt());
        assertTrue(effect.toJson().get("beendet").getAsBoolean());
    }

    /**
     * A follow-up research the user stopped before its searches ended (its record never marked as ended, no results
     * per search) still compares the questions, but names them as planned and says it was stopped.
     */
    @Test
    public void aFollowUpResearchStoppedBeforeItEndedSaysSoAndNamesItsQuestionsAsPlanned() throws Exception {
        File folder = folder();
        writeRecord(folder, false, search("e1", "F001", NORMS, "OHNE_BELEG", null),
                search("e2", "F002", COSTS, "EINE_QUELLE", null));
        FollowUpEffect.Before before = FollowUpEffect.read(folder);
        assertNotNull("a stopped follow-up research is compared", before);
        FollowUpEffect effect = before.after(Arrays.asList(
                line("F001", NORMS, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F002", COSTS, BookRun.QuestionLine.State.BEANTWORTET, 2, 1),
                line("F003", PERMIT, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F004", SIZE, BookRun.QuestionLine.State.BEANTWORTET, 3, 2)), true,
                Collections.<String>emptySet(), Collections.<String>emptySet());

        String text = effect.text(FollowUpEffect.CHAT_LINES);
        assertTrue(text, text.startsWith("Wirkung der Nachrecherche (2 geplante Fragen; sie wurde angehalten, bevor "
                + "alle Suchen liefen): 1 jetzt beantwortet, 1 unverändert.\n"));
        assertFalse(text, text.contains("gesuchte"));
        assertTrue(text, text.contains("\n- F001 „" + NORMS + "“: vorher ohne direkten Beleg, jetzt beantwortet aus "
                + "1 Quelle.\n"));
        assertFalse(effect.toJson().get("beendet").getAsBoolean());
    }

    /** A verdict of direct evidence: the passage text is its text key, so the same text is the same evidence. */
    private static EvidenceVerdict direct(String question, String passage, String source, String text) {
        return EvidenceVerdict.judged(question, passage, source, "https://" + source + ".example/", text,
                EvidenceVerdict.Kind.BELEGT, text, "Die Passage beantwortet die Frage.", "m", 1, 1L);
    }

    /**
     * The second run reads deeper than the first (rounds of the evidence check where the first had two calls): a
     * question answered from more sources now says whether the follow-up's sources carry that evidence, how much
     * the check read before and now, and the head says once that this run reads by another rule. A found source that
     * only repeats a text the basket had adds nothing.
     */
    @Test
    public void aChangeFromReadingDeeperIsToldApartFromOneTheFollowUpsSourcesMade() throws Exception {
        File ws = temp.newFolder();
        JsonArray lines = new JsonArray();
        String[][] earlier = {{"F001", NORMS, "NACHRECHERCHE", "0", "0"}, {"F002", COSTS, "BEANTWORTET", "2", "1"},
                {"F003", PERMIT, "BEANTWORTET", "1", "1"}, {"F004", SIZE, "BEANTWORTET", "3", "2"}};
        for (String[] l : earlier) {
            JsonObject line = OpenQuestionsTest.line(l[0], l[1], l[2], Integer.parseInt(l[3]),
                    Integer.parseInt(l[4]));
            line.addProperty("gelesenePassagen", 117);
            lines.add(line);
        }
        JsonObject run = new JsonObject();
        run.addProperty("belegAufrufe", 2); // a version before the rounds: no rule stated
        run.addProperty("kontextTokens", 16384);
        JsonObject result = new JsonObject();
        result.addProperty("titel", "Zisternen");
        result.add("lauf", run);
        result.add("fragen", lines);
        OpenQuestionsTest.write(ws, result.toString());
        File folder = OpenQuestions.file(ws).getParentFile();
        writeRecord(folder, search("e1", "F001", NORMS, "OHNE_BELEG", 1, "s1"),
                search("e2", "F002", COSTS, "EINE_QUELLE", 1, "s3"));

        List<EvidenceVerdict> verdicts = Arrays.asList(
                direct("F001", "p1", "s1", "Zisternen folgen der DIN 1989."),
                // the check asks a text once: s3's copy was asked first, alt1's copy of the same text rides along
                direct("F002", "p5", "s3", "Eine Zisterne kostet einige tausend Euro."),
                direct("F002", "p3", "alt2", "Der Einbau kostet extra."),
                direct("F002", "p4", "alt3", "Die Pumpe kostet extra."),
                direct("F004", "p6", "s1", "Die Größe richtet sich nach der Dachfläche."));
        java.util.Map<String, java.util.Set<String>> carriers = new java.util.HashMap<String,
                java.util.Set<String>>();
        carriers.put(com.aresstack.askai.research.memory.PassageText.key(
                "Eine Zisterne kostet einige tausend Euro."), new HashSet<String>(Arrays.asList("s3", "alt1")));
        java.util.Map<String, EvidenceRounds.Reading> readings = new java.util.LinkedHashMap<String,
                EvidenceRounds.Reading>();
        readings.put("F001", new EvidenceRounds.Reading(6, 352, 7, EvidenceRounds.End.DECKEL));
        readings.put("F002", new EvidenceRounds.Reading(6, 352, 6, EvidenceRounds.End.DECKEL));
        readings.put("F003", new EvidenceRounds.Reading(2, 117, 2, EvidenceRounds.End.DECKEL));
        FollowUpEffect.Evidence evidence = new FollowUpEffect.Evidence(verdicts, readings,
                new FollowUpEffect.ReadingRule(2, 6, 6, 3, 2, 16384), carriers);
        FollowUpEffect effect = FollowUpEffect.read(folder).after(Arrays.asList(
                line("F001", NORMS, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F002", COSTS, BookRun.QuestionLine.State.BEANTWORTET, 4, 3),
                line("F003", PERMIT, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F004", SIZE, BookRun.QuestionLine.State.BEANTWORTET, 4, 3)), true,
                new HashSet<String>(Arrays.asList("s1", "s3", "alt1", "alt2", "alt3")),
                Collections.<String>emptySet(), evidence);

        assertEquals("Wirkung der Nachrecherche (2 gesuchte Fragen): 1 jetzt beantwortet, 1 jetzt aus mehreren "
                + "Quellen; Quellen der Nachrecherche bringen bei 1 gesuchten Frage einen neuen direkten Beleg (einen "
                + "Text, den keine andere Quelle des Korbs trägt). Dieser Lauf liest anders als der letzte "
                + "(bis zu 6 Aufrufe je Frage statt 2 ohne weitere Runden): ein Teil der Änderungen kann vom anderen "
                + "Lesen kommen, nicht von der Nachrecherche.\n"
                + "- F001 „" + NORMS + "“: vorher ohne direkten Beleg, jetzt beantwortet aus 1 Quelle (1 Suche, 1 "
                + "neue Quelle; neuer direkter Beleg aus 1 Quelle der Nachrecherche; gelesen vorher 117, jetzt 352 "
                + "Passagen).\n"
                + "- F002 „" + COSTS + "“: vorher aus einer Quelle, jetzt aus 3 Quellen (1 Suche, 1 neue Quelle; "
                + "kein neuer direkter Beleg aus der Nachrecherche; gelesen vorher 117, jetzt 352 Passagen).\n"
                + "Übrige Fragen: 0 von 2 haben ihren Stand geändert, 1 nur die Zahl ihrer Quellen (die Belegprüfung "
                + "schwankt schon zwischen zwei Läufen auf demselben Korb; dazu wirken neue Quellen, die neue "
                + "Bewertung der Quellen, das neue Schreiben und das andere Lesen auf alle Fragen); Quellen der "
                + "Nachrecherche bringen bei 1 der geänderten einen neuen direkten Beleg.\n"
                + "Quellen der Nachrecherche: 2 im Korb dieses Laufs.", effect.text(FollowUpEffect.CHAT_LINES));

        JsonObject json = effect.toJson();
        JsonObject costs = json.getAsJsonArray("fragen").get(1).getAsJsonObject();
        assertEquals(0, costs.get("direktAusNachrecherche").getAsInt());
        assertEquals(117, costs.getAsJsonObject("vorher").get("gelesenePassagen").getAsInt());
        assertEquals(352, costs.getAsJsonObject("jetzt").get("gelesenePassagen").getAsInt());
        assertEquals(1, json.getAsJsonArray("fragen").get(0).getAsJsonObject().get("direktAusNachrecherche")
                .getAsInt());
        assertEquals(1, json.get("uebrigeGeaendertMitQuellenDerNachrecherche").getAsInt());
        assertEquals("bis zu 6 Aufrufe je Frage statt 2 ohne weitere Runden",
                json.getAsJsonArray("liestAnders").get(0).getAsString());

        // the same reading as the last run: no note, no reading in a line where it read as much
        JsonObject sameRun = new JsonObject();
        sameRun.addProperty("belegAufrufe", 2);
        sameRun.addProperty("kontextTokens", 16384);
        JsonObject rule = new JsonObject();
        rule.addProperty("aufrufeHoechstens", 6);
        rule.addProperty("direkteBelege", 6);
        rule.addProperty("quellen", 3);
        rule.addProperty("besteStufeHoechstens", 2);
        sameRun.add("belegRegel", rule);
        FollowUpEffect.ReadingRule now = new FollowUpEffect.ReadingRule(2, 6, 6, 3, 2, 16384);
        assertTrue(now.differences(FollowUpEffect.ReadingRule.of(sameRun)).isEmpty());
        assertEquals(Collections.singletonList("Kontext 131072 statt 16384 Tokens"),
                new FollowUpEffect.ReadingRule(2, 6, 6, 3, 2, 131072).differences(
                        FollowUpEffect.ReadingRule.of(sameRun)));
        assertEquals(Collections.singletonList("eine andere Regel, bis wann eine Frage weiter gelesen wird"),
                new FollowUpEffect.ReadingRule(2, 6, 8, 3, 2, 16384).differences(
                        FollowUpEffect.ReadingRule.of(sameRun)));
        assertNull("a result that states no run says nothing of its reading",
                FollowUpEffect.ReadingRule.of(new JsonObject()));
        // a model of unknown context (0) had bundles of the check's default size: another context is a difference
        JsonObject unknownContext = sameRun.deepCopy();
        unknownContext.addProperty("kontextTokens", 0);
        assertEquals(Collections.singletonList("Kontext 131072 statt 8192 Tokens"),
                new FollowUpEffect.ReadingRule(2, 6, 6, 3, 2, 131072).differences(
                        FollowUpEffect.ReadingRule.of(unknownContext)));

        // a result without its run: the head says the last run did not record how it read
        result.remove("lauf");
        OpenQuestionsTest.write(ws, result.toString());
        writeRecord(folder, search("e1", "F001", NORMS, "OHNE_BELEG", 1, "s1"));
        String unknown = FollowUpEffect.read(folder).after(Collections.singletonList(
                line("F001", NORMS, BookRun.QuestionLine.State.BEANTWORTET, 1, 1)), true,
                Collections.<String>emptySet(), Collections.<String>emptySet(), evidence)
                .text(FollowUpEffect.CHAT_LINES);
        assertTrue(unknown, unknown.contains(" Dieser Lauf liest anders als der letzte (der letzte Lauf hat nicht "
                + "festgehalten, wie er las): "));
    }

    /**
     * A question this run could not fully judge (its check failed, a call of it failed, or it was not read) says
     * nothing of the follow-up's sources: "keine Quelle belegt sie" would claim a verdict the run does not have.
     */
    @Test
    public void aQuestionThisRunDidNotFullyJudgeSaysNothingOfTheFollowUpsSources() throws Exception {
        File folder = folder(search("e1", "F001", NORMS, "OHNE_BELEG", 1, "s1"),
                search("e2", "F002", COSTS, "EINE_QUELLE", 1, "s3"),
                search("e3", "F003", PERMIT, "EINE_QUELLE", 1, "s4"),
                search("e4", "F004", SIZE, "EINE_QUELLE", 1, "s5"));
        List<EvidenceVerdict> verdicts = new ArrayList<EvidenceVerdict>(Arrays.asList(
                direct("F002", "p2", "alt1", "Eine Zisterne kostet einige tausend Euro."),
                direct("F003", "p3", "s4", "Die Gemeinde genehmigt die Zisterne.")));
        // F001: its check failed as a whole and left no verdict; F002: a call failed, no follow-up source evidences
        // it; F003: a call failed too, but a follow-up source evidences it; F004: not read
        verdicts.add(EvidenceVerdict.failed("F002", "p4", "s3", "https://s3.example/", "Was eine Zisterne kostet.",
                "Read timed out", "m", 1, 1L));
        verdicts.add(EvidenceVerdict.failed("F003", "p5", "alt2", "https://alt2.example/", "Bauamt.",
                "Read timed out", "m", 1, 1L));
        java.util.Map<String, EvidenceRounds.Reading> readings = new java.util.LinkedHashMap<String,
                EvidenceRounds.Reading>();
        readings.put("F001", new EvidenceRounds.Reading(2, 117, 2, EvidenceRounds.End.DECKEL));
        readings.put("F002", new EvidenceRounds.Reading(2, 117, 2, EvidenceRounds.End.DECKEL));
        readings.put("F003", new EvidenceRounds.Reading(2, 117, 2, EvidenceRounds.End.DECKEL));
        FollowUpEffect effect = FollowUpEffect.read(folder).after(Arrays.asList(
                line("F001", NORMS, BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN, 0, 0),
                line("F002", COSTS, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F003", PERMIT, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                line("F004", SIZE, BookRun.QuestionLine.State.BEANTWORTET, 3, 2)), true,
                new HashSet<String>(Arrays.asList("s1", "s3", "s4", "s5", "alt1", "alt2")),
                Collections.<String>emptySet(), new FollowUpEffect.Evidence(verdicts, readings, null,
                        Collections.<String, java.util.Set<String>>emptyMap()));

        List<FollowUpEffect.Entry> entries = effect.getEntries();
        assertEquals("F001: its check failed", -1, entries.get(0).getByFound());
        assertEquals("F002: a call failed", -1, entries.get(1).getByFound());
        assertEquals("F003: a failed call does not hide what a follow-up source evidences", 1,
                entries.get(2).getByFound());
        assertEquals("F004: not read", -1, entries.get(3).getByFound());
        String text = effect.text(FollowUpEffect.CHAT_LINES);
        assertTrue(text, text.contains("; Quellen der Nachrecherche bringen bei 1 gesuchten Frage einen neuen "
                + "direkten Beleg (einen Text, den keine andere Quelle des Korbs trägt); 3 gesuchte Fragen sind nicht "
                + "vollständig geprüft."));
        assertEquals("only F003's line says something of the follow-up's sources", 1,
                text.split("aus der Nachrecherche|Quellen? der Nachrecherche\\)", -1).length - 1);
        assertNull(effect.toJson().getAsJsonArray("fragen").get(0).getAsJsonObject().get("direktAusNachrecherche"));

        // the other questions: F002 changed and a follow-up source evidences it, F003 changed but a call failed
        FollowUpEffect others = FollowUpEffect.read(folder(search("e1", "F001", NORMS, "OHNE_BELEG", 1, "s1")))
                .after(Arrays.asList(
                        line("F001", NORMS, BookRun.QuestionLine.State.BEANTWORTET, 1, 1),
                        line("F002", COSTS, BookRun.QuestionLine.State.BEANTWORTET, 3, 2),
                        line("F003", PERMIT, BookRun.QuestionLine.State.NUR_HINWEISE, 0, 0),
                        line("F004", SIZE, BookRun.QuestionLine.State.BEANTWORTET, 3, 2)), true,
                        new HashSet<String>(Arrays.asList("s1", "alt1", "alt2")), Collections.<String>emptySet(),
                        new FollowUpEffect.Evidence(Arrays.asList(
                                direct("F001", "p1", "s1", "Die DIN 1989 gilt für Zisternen."),
                                direct("F002", "p2", "s1", "Eine Zisterne kostet einige tausend Euro."),
                                EvidenceVerdict.failed("F003", "p3", "alt2", "https://alt2.example/", "Bauamt.",
                                        "Read timed out", "m", 1, 1L)), readings(), null,
                                Collections.<String, java.util.Set<String>>emptyMap()));
        String othersText = others.text(FollowUpEffect.CHAT_LINES);
        assertTrue(othersText, othersText.contains("\nÜbrige Fragen: 1 von 3 hat ihren Stand geändert, 1 nur die "
                + "Zahl ihrer Quellen (die Belegprüfung schwankt schon zwischen zwei Läufen auf demselben Korb; dazu "
                + "wirken neue Quellen, die neue Bewertung der Quellen und das neue Schreiben auf alle Fragen); "
                + "Quellen der Nachrecherche bringen bei 1 der geänderten einen neuen direkten Beleg, 1 ist nicht "
                + "vollständig geprüft."));
        assertEquals(1, others.getStateChanged());
        assertEquals(2, others.getChanged());
        assertEquals(1, others.toJson().get("uebrigeStandGeaendert").getAsInt());
        assertEquals(1, others.toJson().get("uebrigeGeaendertNichtVollstaendigGeprueft").getAsInt());
    }

    private static java.util.Map<String, EvidenceRounds.Reading> readings() {
        java.util.Map<String, EvidenceRounds.Reading> out = new java.util.LinkedHashMap<String,
                EvidenceRounds.Reading>();
        for (String id : new String[]{"F001", "F002", "F003", "F004"}) {
            out.put(id, new EvidenceRounds.Reading(2, 117, 2, EvidenceRounds.End.DECKEL));
        }
        return out;
    }

    private static BookRun.BasketPassage passage(String id, String source, String text) {
        return new BookRun.BasketPassage(id, new com.aresstack.askai.research.domain.basket.SourceBasket.SourceRef(
                source, "", "https://" + source + ".example/", ""), "", "", text);
    }

    /**
     * The carriers of a text are the sources whose passages the check could be offered and read alike as far as it
     * reads: a copy set aside outside the fence never reaches {@code carriers}, a copy left out as out of date is
     * skipped, and two passages alike in what the check reads are one text, whatever follows.
     */
    @Test
    public void theCarriersOfATextAreTheSourcesTheCheckCouldReadItFrom() {
        String shared = String.join(" ", Collections.nCopies(20, "Schulstraßen sperren den Verkehr."));
        List<BookRun.BasketPassage> inside = Arrays.asList(
                passage("p1", "src-a", shared + " Wien zuerst."),
                passage("p2", "src-b", shared + " Dann Graz."),
                passage("p3", "src-c", "Tempo 30 senkt die Unfallzahlen."),
                passage("p4", "src-old", "Tempo 30 senkt die Unfallzahlen."));

        java.util.Map<String, java.util.Set<String>> carriers = FollowUpEffect.carriers(inside,
                Collections.singleton("p4"), shared.length());

        assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList("src-a", "src-b")),
                carriers.get(com.aresstack.askai.research.memory.PassageText.key(shared)));
        assertEquals("the out-of-date copy is no carrier", Collections.singleton("src-c"),
                carriers.get(com.aresstack.askai.research.memory.PassageText.key("Tempo 30 senkt die Unfallzahlen.")));
        assertEquals(2, carriers.size());
        assertEquals("read whole, the two passages are two texts", 3,
                FollowUpEffect.carriers(inside, Collections.<String>emptySet(), 4000).size());
    }

    /**
     * A text counts once, for the source the check credited with it: the question's own count of sources takes
     * sources with the same text as one, so two found portals with the same agency text are one new source, not two.
     */
    @Test
    public void aTextTwoFoundSourcesCarryCountsOnceForTheSourceTheCheckCredited() {
        String agency = "Die Behörde fördert Zisternen mit 500 Euro.";
        java.util.Map<String, java.util.Set<String>> carriers = new java.util.HashMap<String, java.util.Set<String>>();
        carriers.put(com.aresstack.askai.research.memory.PassageText.key(agency),
                new HashSet<String>(Arrays.asList("f1", "f2")));
        carriers.put(com.aresstack.askai.research.memory.PassageText.key("Der Bund fördert nichts."),
                new HashSet<String>(Arrays.asList("f3", "old")));
        java.util.Set<String> found = new HashSet<String>(Arrays.asList("f1", "f2", "f3"));

        // the check asked f1's copy first; f2's copy rides along under f1's verdict
        assertEquals(Collections.singletonMap("F001", 1), FollowUpEffect.Before.attributed(Arrays.asList(
                direct("F001", "p1", "f1", agency), direct("F001", "p1", "f1", agency),
                direct("F001", "p3", "f1", "Die Gemeinde gibt 200 Euro dazu."),
                direct("F001", "p4", "f3", "Der Bund fördert nichts.")), found, carriers));
        assertEquals("a second source with a text of its own counts", Collections.singletonMap("F001", 2),
                FollowUpEffect.Before.attributed(Arrays.asList(direct("F001", "p1", "f1", agency),
                        direct("F001", "p5", "f2", "Das Land legt 300 Euro drauf.")), found, carriers));
    }
}
