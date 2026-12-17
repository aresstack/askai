package com.aresstack.askai.research.host;

import com.aresstack.askai.plugin.api.agent.command.ChatCommandContribution;
import com.aresstack.askai.plugin.api.service.WorkspaceStateStore;
import com.aresstack.askai.research.agent.ResearchChatCommands;
import com.aresstack.askai.research.agent.ResearchLanguage;
import com.aresstack.askai.research.bookrun.BookRunJob;
import com.aresstack.askai.research.bookrun.FollowUpSearches;
import com.aresstack.askai.research.bookrun.OpenQuestions;
import com.aresstack.askai.research.bookrun.ScriptedBookRun;
import com.aresstack.askai.research.plan.SearchPlanEntry;
import com.aresstack.askai.research.plan.SearchPlanQueue;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.sources.ResearchSourceRecord;
import com.aresstack.askai.research.sources.SourceStatus;
import com.aresstack.askai.research.state.CommandSurface;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.Fx;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.assertHandled;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.finishSources;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.firstMessage;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.phase;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * The follow-up research of the book run in a productive session ({@code /research-book-gaps}): after a run, the
 * questions it left without direct evidence or from one source become searches of the search plan; the Sources phase
 * opens again, only these searches run, the chat says what they found per question and what the user does next; the
 * user's approval of the sources stays the only way back to Outline, and {@code /start-book-run} works again after
 * it. Nothing but the slash command starts it, and it is refused where it cannot run.
 */
public class BookGapResearchSessionTest {

    private static final String MISSION = "Ein Ratgeber für Hausbesitzer in Deutschland über die Nutzung von "
            + "Regenwasser im eigenen Einfamilienhaus: Anlage, Pflichten, Kosten und Nutzen.";

    private static String slash(Fx fx, String line) {
        return fx.session.executeBotCommand(CommandSurface.BOT_CONTROL, "", line);
    }

    private static Fx sessionWithApprovedSources() throws Exception {
        return sessionWithApprovedSources(new Fx());
    }

    private static Fx sessionWithApprovedSources(Fx fx) throws Exception {
        return sessionWithApprovedSources(fx, MISSION);
    }

    private static Fx sessionWithApprovedSources(Fx fx, String mission) throws Exception {
        fx.session.changeLanguage(ResearchLanguage.GERMAN);
        firstMessage(fx, "Ein Ratgeber über Regenwasser im eigenen Haus");
        assertEquals(null, fx.session.editMission(mission));
        ConceptTestSupport.makeSubmittable(fx.session);
        assertHandled(fx.session.executeCommand("submit-scope", ""));
        assertEquals("research/running", phase(fx));
        ScriptedBookRun.fillWorkspace(fx.resources.getProjectContext(), false);
        finishSources(fx);
        assertHandled(fx.session.executeCommand("approve", ""));
        assertEquals("outline/running", phase(fx));
        return fx;
    }

    private static void runBook(Fx fx) throws InterruptedException {
        fx.session.setBookRunModels(ScriptedBookRun.models(ScriptedBookRun.model()));
        assertHandled(slash(fx, "/start-book-run"));
        long deadline = System.currentTimeMillis() + 60000L;
        while ((fx.session.bookRunRunning() || !lastInfo(fx).startsWith("Buchlauf "))
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
        }
        assertFalse("the book run ended", fx.session.bookRunRunning());
        assertTrue(lastInfo(fx), lastInfo(fx).startsWith("Buchlauf abgeschlossen"));
    }

    private static String lastInfo(Fx fx) {
        synchronized (fx.host.infos) {
            return fx.host.infos.isEmpty() ? "" : fx.host.infos.get(fx.host.infos.size() - 1);
        }
    }

    /** Waits for a chat message that starts with the text; @return it. */
    private static String awaitInfoStarting(Fx fx, String start) throws InterruptedException {
        return awaitInfoStarting(fx, start, 0);
    }

    /** Waits for a chat message from the {@code from}th on that starts with the text; @return it. */
    private static String awaitInfoStarting(Fx fx, String start, int from) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 60000L;
        while (System.currentTimeMillis() < deadline) {
            synchronized (fx.host.infos) {
                for (int i = from; i < fx.host.infos.size(); i++) {
                    if (fx.host.infos.get(i).startsWith(start)) {
                        return fx.host.infos.get(i);
                    }
                }
            }
            Thread.sleep(20L);
        }
        throw new AssertionError("no chat message starting with \"" + start + "\" in " + fx.host.infos);
    }

    /** The gate message after /finish-sources: the first chat message since {@code from} that names /approve. */
    private static String awaitGate(Fx fx, int from) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 60000L;
        while (System.currentTimeMillis() < deadline) {
            synchronized (fx.host.infos) {
                for (int i = from; i < fx.host.infos.size(); i++) {
                    if (fx.host.infos.get(i).contains("(/approve)")) {
                        return fx.host.infos.get(i);
                    }
                }
            }
            Thread.sleep(20L);
        }
        throw new AssertionError("no gate message since " + from + " in " + fx.host.infos);
    }

    private static int infoCount(Fx fx) {
        synchronized (fx.host.infos) {
            return fx.host.infos.size();
        }
    }

    private static boolean anyInfoStarting(Fx fx, String start) {
        return anyInfoStarting(fx, start, 0);
    }

    private static boolean anyInfoStarting(Fx fx, String start, int from) {
        synchronized (fx.host.infos) {
            for (int i = from; i < fx.host.infos.size(); i++) {
                if (fx.host.infos.get(i).startsWith(start)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<SearchPlanEntry> followUps(Fx fx) throws Exception {
        List<SearchPlanEntry> out = new ArrayList<SearchPlanEntry>();
        for (SearchPlanEntry entry : fx.session.searchPlanQueue().entriesInOrder()) {
            if (entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                out.add(entry);
            }
        }
        return out;
    }

    private static File projectDir(Fx fx) {
        return fx.resources.getProjectContext().getProjectDirectory();
    }

    private static void writeResult(Fx fx, String questions) throws Exception {
        writeResult(fx, "Regenwasser im Haus", questions);
    }

    private static void writeResult(Fx fx, String title, String questions) throws Exception {
        File file = OpenQuestions.file(projectDir(fx));
        file.getParentFile().mkdirs();
        Files.write(file.toPath(), ("{\"titel\":\"" + title + "\",\"fragen\":[" + questions + "]}")
                .getBytes(StandardCharsets.UTF_8));
    }

    private static String question(String id, String text, String state, int direct, int sources) {
        return "{\"id\":\"" + id + "\",\"frage\":\"" + text + "\",\"stand\":\"" + state + "\",\"belegt\":" + direct
                + ",\"belegtQuellen\":" + sources + "}";
    }

    @Test
    public void theOpenQuestionsOfARunBecomeSearchesThatGoThroughTheApprovalBeforeTheNextRun() throws Exception {
        Fx fx = sessionWithApprovedSources();
        runBook(fx);
        OpenQuestions.Result open = OpenQuestions.read(projectDir(fx));
        assertNotNull(open);
        assertFalse("the scripted run leaves an open question", open.getQuestions().isEmpty());
        String summary = fx.session.bookRunStatus();
        assertTrue(summary, summary.contains("\nNachrecherche: "));
        assertTrue(summary, summary.contains("/research-book-gaps sucht Quellen dafür"));

        fx.session.setBookGapPlannerChat(null); // the key words of the questions, no model
        int infosBefore = fx.host.infos.size();

        assertEquals("handled: Nachrecherche gestartet. Die geplanten Suchen und ihr Ergebnis erscheinen im Chat; "
                + "/stop-search-plan hält sie an.", slash(fx, "/research-book-gaps"));
        assertEquals("the Sources phase is open again", "research/running", phase(fx));

        assertEquals("the scripted run leaves four questions", 4, open.getQuestions().size());
        String planned = awaitInfoStarting(fx, "Nachrecherche: 4 Suchen für 4 von 4 Fragen geplant (0 vom "
                + "Suchplaner, 4 aus Stichwörtern). Sie laufen jetzt als eigene Suchen des Suchplans, danach endet er; "
                + "/stop-search-plan hält sie an.\n- ", infosBefore);
        // F007 names "Regenwasser" in a compound: only the subject's other words join its key words; F003 names none
        assertTrue(planned, planned.contains("\n- F007: „Förderprogramme gibt Regenwasseranlagen eigenen Haus“"));
        assertTrue(planned, planned.contains("\n- F003: „muss Anlage anzeigen bevor Betrieb geht Regenwasser eigenen "
                + "Haus“"));
        String first = awaitInfoStarting(fx, "Die Quellenphase ist wieder offen. Nachrecherche: Der letzte "
                + "Buchlauf lässt ", infosBefore);
        assertTrue(first, first.contains("Der Suchplaner schreibt jetzt die Suchen dafür aus den Stichwörtern der "
                + "Fragen (kein Modell)"));
        assertTrue(first, first.endsWith("/stop-search-plan bricht ab."));
        long planning = System.currentTimeMillis() + 10000L;
        while (fx.session.bookGapPlanning() && System.currentTimeMillis() < planning) {
            Thread.sleep(10L);
        }
        assertFalse(fx.session.bookGapPlanning());
        FollowUpSearches.Recorded record = FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx)));
        assertNotNull("the record lies beside the run's files", record);
        assertFalse(record.isFinished());
        assertEquals(open.getBasis(), record.getBasis());

        // the searches run, and only they: the seed plan's pending queries wait
        SearchPlanQueue queue = fx.session.searchPlanQueue();
        assertTrue(queue.isBoundedRun());
        java.util.Set<String> held = record.getSourcesBefore();
        assertNotNull("the record keeps the sources the workspace held when it began", held);
        assertFalse(held.isEmpty());
        String sourceId = null;
        String firstRequest = null;
        boolean lateAdded = false;
        long deadline = System.currentTimeMillis() + 30000L;
        while (System.currentTimeMillis() < deadline) {
            boolean left = false;
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                    assertTrue("only a follow-up search runs: " + entry.getId(),
                            entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX));
                    if (sourceId == null) {
                        // the first one finds a new source, as an accepted capture of a search does
                        sourceId = "src-nachrecherche-1";
                        StringBuilder text = new StringBuilder();
                        while (text.length() < 2000) {
                            text.append("Eine Zisterne für Regenwasser braucht eine Genehmigung der Gemeinde. ");
                        }
                        fx.resources.getProjectContext().getFileSourceRepository().put(
                                ResearchSourceRecord.builder(sourceId).title("Regenwasser und Gemeinde")
                                        .url("https://example.org/regenwasser").status(SourceStatus.NEW)
                                        .fullText(text.toString()).checksum("sum-new").capturedAt(2L)
                                        .searchQuery(entry.getQuery()).searchRequestId(entry.getRequestId())
                                        .build());
                        firstRequest = entry.getRequestId();
                    } else if (!lateAdded) {
                        // A11 of round 4: after the first search ended, a page of its request is fetched in full,
                        // and a page comes in over a link with no request of the research
                        lateAdded = true;
                        StringBuilder text = new StringBuilder();
                        while (text.length() < 2000) {
                            text.append("Der Speicher einer Regenwasseranlage fasst einige Kubikmeter. ");
                        }
                        fx.resources.getProjectContext().getFileSourceRepository().put(
                                ResearchSourceRecord.builder("src-nachrecherche-spaet").title("Speicher")
                                        .url("https://example.org/speicher").status(SourceStatus.NEW)
                                        .fullText(text.toString()).checksum("sum-late").capturedAt(3L)
                                        .searchRequestId(firstRequest).build());
                        fx.resources.getProjectContext().getFileSourceRepository().put(
                                ResearchSourceRecord.builder("src-ueber-link").title("Pumpe")
                                        .url("https://example.org/pumpe").status(SourceStatus.NEW)
                                        .fullText(text.toString().replace("Speicher", "Pumpe"))
                                        .checksum("sum-link").capturedAt(4L).build());
                        // the closing run of 12.12.2026: a hit of its request parked and never read
                        fx.resources.getProjectContext().getFileSourceRepository().put(
                                ResearchSourceRecord.builder("src-geparkt").title("Filter")
                                        .url("https://example.org/filter").status(SourceStatus.PARKED)
                                        .fullText("").checksum("sum-parked").capturedAt(5L)
                                        .searchRequestId(firstRequest).build());
                    }
                    queue.onSearchEvent(entry.getRequestId(), "completed", "", false);
                    left = true;
                } else if (entry.getStatus() == SearchPlanEntry.Status.PENDING
                        && entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                    left = true;
                }
            }
            if (!left) {
                break;
            }
            Thread.sleep(20L);
        }
        String done = awaitInfoStarting(fx, "Nachrecherche beendet: ");
        assertTrue("the late page joins its search: " + done, done.contains("2 neue Quellen für 1 von "
                + open.getQuestions().size() + " Fragen; dazu 1 weitere neue Quelle, die keine dieser Suchen selbst "
                + "gezählt hat (seit Beginn der Nachrecherche neu, etwa über einen Link gefunden)."));
        synchronized (fx.host.infos) {
            int at = fx.host.infos.indexOf(first);
            assertTrue("first the start, then the plan, then the summary: " + fx.host.infos,
                    at >= infosBefore && at < fx.host.infos.indexOf(planned)
                            && fx.host.infos.indexOf(planned) < fx.host.infos.indexOf(done));
        }
        assertTrue(done, done.contains("\nNächste Schritte: Prüfe die neuen Quellen im Reiter „Sources“"));
        assertTrue(done, done.contains("Dann /finish-sources und /approve. Danach schreibt /start-book-run das Buch "
                + "mit denselben Fragen erneut und nimmt die neuen Quellen mit"));
        assertFalse("the run's result keeps its outline: " + done, done.contains("keine Gliederung"));
        assertFalse("the plan's outcome is not posted beside it",
                anyInfoStarting(fx, "Follow-up searches finished")
                        || anyInfoStarting(fx, "Suchen der Nachrecherche beendet"));
        assertFalse(queue.isRunning());
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (!entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)
                    && entry.getStatus() == SearchPlanEntry.Status.DONE) {
                assertFalse("no seed query ran: " + entry.getQuery(), true);
            }
        }
        FollowUpSearches.Recorded ended = FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx)));
        assertTrue(ended.isFinished());
        // the found source by id, so the next book run can tell whether it reached its basket
        java.util.Set<String> foundIds = new java.util.LinkedHashSet<String>();
        for (FollowUpSearches.RecordedSearch search : ended.getSearches()) {
            assertNotNull("every ended search names its sources: " + search.getEntry(), search.getSourceIds());
            foundIds.addAll(search.getSourceIds());
            // and the requests that ran for it, so the next run can join a page of them fetched in full later
            assertFalse("every search that ran names its requests: " + search.getEntry(),
                    search.getRequestIds() == null || search.getRequestIds().isEmpty());
        }
        assertEquals(new java.util.LinkedHashSet<String>(java.util.Arrays.asList(sourceId,
                "src-nachrecherche-spaet")), foundIds);
        assertEquals(java.util.Collections.singleton("src-ueber-link"), ended.getFurtherSources());
        assertEquals("the sources before stay", held, ended.getSourcesBefore());
        // the record names the new sources with text, and keeps the hit never read apart
        assertEquals(java.util.Collections.singleton("src-geparkt"), ended.getNewSourcesWithoutText());
        assertTrue("the next run counts it, should it be read", ended.getNewSources().contains("src-geparkt"));
        com.google.gson.JsonObject stored = com.google.gson.JsonParser.parseString(new String(
                java.nio.file.Files.readAllBytes(FollowUpSearches.recordFile(projectDir(fx)).toPath()),
                java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("[\"src-nachrecherche-1\",\"src-nachrecherche-spaet\",\"src-ueber-link\"]",
                stored.getAsJsonArray("neueQuellenIds").toString());
        assertEquals("nothing approved by itself", "research/running", phase(fx));
        // asked again for the same run, the questions that name the subject take their key words alone ...
        int before = infoCount(fx);
        assertHandled(slash(fx, "/research-book-gaps"));
        String second = awaitInfoStarting(fx, "Nachrecherche: 3 Suchen für 3 von 4 Fragen geplant", before);
        assertTrue(second, second.contains("\n- F007: „Förderprogramme gibt Regenwasseranlagen“"));
        assertTrue(second, second.contains("\n- F003 bekommt keine Suche: wiederholt die Suche „muss Anlage anzeigen "
                + "bevor Betrieb geht Regenwasser eigenen Haus“"));
        endSearchesUntil(fx, "completed", "", "Nachrecherche beendet: ", before);
        assertFalse(queue.isRunning());
        // ... and a third time it repeats none of its searches: the key words gave all they had
        before = infoCount(fx);
        assertHandled(slash(fx, "/research-book-gaps"));
        String again = awaitInfoStarting(fx, "Nachrecherche: Für keine der 4 Fragen ließ sich eine zulässige Suche "
                + "bilden; es wurde nichts gesucht.\n", before);
        planning = System.currentTimeMillis() + 10000L;
        while (fx.session.bookGapPlanning() && System.currentTimeMillis() < planning) {
            Thread.sleep(10L);
        }
        assertTrue(again, again.contains("F007 bekommt keine Suche: wiederholt die Suche „Förderprogramme gibt "
                + "Regenwasseranlagen eigenen Haus“"));
        assertEquals("the queue did not start", false, queue.isRunning());

        synchronized (fx.host.infos) {
            for (String info : fx.host.infos) {
                if (info.startsWith("Nachrecherche") || info.startsWith("Die Quellenphase ist wieder offen")
                        || info.startsWith("Buchlauf abgeschlossen")) {
                    System.out.println("[chat] " + info);
                }
            }
        }

        // the user's approval, then the next book run
        assertHandled(fx.session.executeCommand("finish-sources", ""));
        assertHandled(fx.session.executeCommand("approve", ""));
        assertEquals("outline/running", phase(fx));
        runBook(fx);
    }

    /** Ends every running follow-up search with the given event until the chat holds a message starting so. */
    private static String endSearchesUntil(Fx fx, String subKind, String detail, String until) throws Exception {
        return endSearchesUntil(fx, subKind, detail, until, 0);
    }

    /** The same, for a message from the {@code from}th on. */
    private static String endSearchesUntil(Fx fx, String subKind, String detail, String until, int from)
            throws Exception {
        SearchPlanQueue queue = fx.session.searchPlanQueue();
        long deadline = System.currentTimeMillis() + 30000L;
        while (System.currentTimeMillis() < deadline) {
            if (anyInfoStarting(fx, until, from)) {
                return awaitInfoStarting(fx, until, from);
            }
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == SearchPlanEntry.Status.RUNNING
                        && entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                    queue.onSearchEvent(entry.getRequestId(), subKind, detail, false);
                }
            }
            Thread.sleep(20L);
        }
        throw new AssertionError("no chat message starting with \"" + until + "\" in " + fx.host.infos);
    }

    private static void awaitPlanned(Fx fx) throws InterruptedException {
        awaitInfoStarting(fx, "Nachrecherche: ");
        long deadline = System.currentTimeMillis() + 10000L;
        while (fx.session.bookGapPlanning() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertFalse(fx.session.bookGapPlanning());
    }

    @Test
    public void aPausedFollowUpResearchContinuesWithExactlyItsPendingSearches() throws Exception {
        Fx fx = sessionWithApprovedSources();
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0, 0)
                + "," + question("F002", "Welche Filter reinigen das Regenwasser vor dem Speicher?", "NUR_HINWEISE",
                0, 0));
        fx.session.setBookGapPlannerChat(null);
        assertHandled(slash(fx, "/research-book-gaps"));
        awaitPlanned(fx);
        List<String> planned = new ArrayList<String>();
        for (SearchPlanEntry entry : followUps(fx)) {
            planned.add(entry.getId());
        }
        assertEquals(2, planned.size());

        // the engine fails three times in a row: the plan pauses, the searches stay pending
        String paused = endSearchesUntil(fx, "failed", "The search engine blocked the browser",
                "Nachrecherche angehalten: ");
        assertEquals("Nachrecherche angehalten: 2 Suchen stehen noch aus. /research-book-gaps setzt sie fort.",
                paused);
        assertFalse("the plan's pause, which says to run the plan again, is not posted beside it",
                anyInfoStarting(fx, "Search plan paused") || anyInfoStarting(fx, "Suchplan pausiert"));
        assertFalse(fx.session.searchPlanQueue().isRunning());
        assertFalse(FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx))).isFinished());

        assertHandled(slash(fx, "/research-book-gaps"));
        assertEquals("Nachrecherche setzt fort: 2 Suchen stehen noch aus und laufen jetzt. /stop-search-plan hält "
                + "sie an.", awaitInfoStarting(fx, "Nachrecherche setzt fort: "));
        // the line comes before the run starts: the start is over once the run is
        long started = System.currentTimeMillis() + 10000L;
        while (fx.session.bookGapPlanning() && System.currentTimeMillis() < started) {
            Thread.sleep(10L);
        }
        assertFalse(fx.session.bookGapPlanning());
        assertTrue(fx.session.searchPlanQueue().isBoundedRun());
        List<String> after = new ArrayList<String>();
        for (SearchPlanEntry entry : followUps(fx)) {
            after.add(entry.getId());
        }
        assertEquals("the same searches, none planned again", planned, after);
        String done = endSearchesUntil(fx, "completed", "", "Nachrecherche beendet: ");
        assertTrue(done, done.startsWith("Nachrecherche beendet: 2 von 2 Suchen gelaufen. 0 neue Quellen für 0 von 2 "
                + "Fragen."));
        assertTrue(done, done.contains("Der Korb ist unverändert. Schließe die Quellenphase wieder ab "
                + "(/finish-sources, /approve); danach geht /start-book-run wie zuvor."));
        assertEquals("the Sources were open again, and stay so", "research/running", phase(fx));
        // every request that ran for a search, the failed ones before the pause too: a page of one of them that
        // becomes a source later is still that search's
        int most = 0;
        StringBuilder seen = new StringBuilder();
        for (FollowUpSearches.RecordedSearch search : FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(
                projectDir(fx))).getSearches()) {
            assertNotNull(search.getRequestIds());
            assertFalse(search.getRequestIds().isEmpty());
            most = Math.max(most, search.getRequestIds().size());
            seen.append(search.getEntry()).append('=').append(search.getRequestIds()).append(' ');
        }
        assertTrue("the search that failed before the pause names its failed runs and the resumed one: " + seen,
                most >= 2);
    }

    /**
     * A7 of round 4: after a follow-up research, /finish-sources said in English that nodes had "no covering sources
     * yet" and that "planned queries have not run (the search plan was stopped). Request changes to search for them",
     * under the German summary that had just said "/finish-sources und /approve". The gate (package C's, 4baa0a78)
     * now leads to the approval and names the stopped plan's searches as not part of the follow-up research.
     */
    @Test
    public void theGateAfterAFollowUpResearchLeadsToTheApprovalAndNamesTheStoppedPlansSearches() throws Exception {
        Fx fx = sessionWithApprovedSources();
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0, 0));
        fx.session.setBookGapPlannerChat(null);
        assertHandled(slash(fx, "/research-book-gaps"));
        awaitPlanned(fx);
        endSearchesUntil(fx, "completed", "", "Nachrecherche beendet: ");
        SearchPlanQueue queue = fx.session.searchPlanQueue();
        long waited = System.currentTimeMillis() + 10000L;
        while (queue.isRunning() && System.currentTimeMillis() < waited) {
            Thread.sleep(10L);
        }
        int pending = 0;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            pending += entry.getStatus() == SearchPlanEntry.Status.PENDING ? 1 : 0;
        }
        assertTrue("the seed plan's queries wait: the fixture has some", pending > 0);
        assertTrue(queue.outcome().isAfterFollowUp());
        int before = infoCount(fx);

        assertHandled(fx.session.executeCommand("finish-sources", ""));
        String gate = awaitGate(fx, before);
        assertTrue(gate, gate.contains(pending + (pending == 1 ? " geplante Suche des angehaltenen Suchplans lief "
                + "nicht; sie gehört nicht zur Nachrecherche (/research-book-gaps). " : " geplante Suchen des "
                + "angehaltenen Suchplans liefen nicht; sie gehören nicht zur Nachrecherche (/research-book-gaps). ")));
        assertTrue(gate, gate.contains("Gib die Quellen frei (/approve); /start-book-run schreibt das Buch dann mit "
                + "ihnen neu und nennt die Fragen, die offen bleiben."));
        assertFalse(gate, gate.contains("Nachrecherche hält"));
        Thread.sleep(200L);
        assertFalse("not the plan's English line beside it: " + fx.host.infos,
                anyInfoStarting(fx, "1 node", before) || anyInfoStarting(fx, pending + " planned", before)
                        || anyInfoStarting(fx, "1 planned", before));
    }

    /**
     * Codex, PR #297: a search the plan replaces once its retries are spent stays part of the follow-up research:
     * the replacement runs, the summary counts the search once and the record names the entry it ran as.
     */
    @Test
    public void aSearchThePlanReplacedAfterItsRetriesStillRunsAndCountsOnce() throws Exception {
        Fx fx = sessionWithApprovedSources();
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0, 0)
                + "," + question("F002", "Welche Filter reinigen das Regenwasser vor dem Speicher?", "NUR_HINWEISE",
                0, 0));
        fx.session.setBookGapPlannerChat(null);
        assertHandled(slash(fx, "/research-book-gaps"));
        awaitPlanned(fx);
        assertEquals(2, followUps(fx).size());
        SearchPlanQueue queue = fx.session.searchPlanQueue();
        String replacement = null;
        long deadline = System.currentTimeMillis() + 30000L;
        while (replacement == null && System.currentTimeMillis() < deadline) {
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX) && entry.getId().contains("-plan-")) {
                    replacement = entry.getId();
                } else if (entry.getStatus() == SearchPlanEntry.Status.RUNNING
                        && entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                    queue.onSearchEvent(entry.getRequestId(), "failed", "NO_WORKER_BROWSER", false);
                }
            }
            Thread.sleep(10L);
        }
        assertNotNull("the plan replaced a search after its retries", replacement);
        assertFalse("no summary yet: the replacement is still to run", anyInfoStarting(fx, "Nachrecherche beendet: "));
        String done = endSearchesUntil(fx, "completed", "", "Nachrecherche beendet: ");
        assertTrue(done, done.startsWith("Nachrecherche beendet: 2 von 2 Suchen gelaufen. 0 neue Quellen für 0 von 2 "
                + "Fragen."));
        assertFalse(done, done.contains("nicht gelaufen"));
        assertEquals(SearchPlanEntry.Status.DONE, queue.store().loadEntries().get(replacement).getStatus());
        String record = new String(Files.readAllBytes(FollowUpSearches.recordFile(projectDir(fx)).toPath()),
                StandardCharsets.UTF_8);
        assertTrue(record, record.contains("\"liefAls\": \"" + replacement + "\""));
        assertTrue(FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx))).isFinished());
    }

    /**
     * Codex, PR #297: the app ends while the follow-up research has searches left and the plan holds pending searches
     * of its own. The next session continues the follow-up research alone, as the user started it, not the whole plan.
     */
    @Test
    public void aRestartContinuesOnlyTheSearchesOfAnUnfinishedFollowUpResearch() throws Exception {
        Fx fx = sessionWithApprovedSources();
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0, 0)
                + "," + question("F002", "Welche Filter reinigen das Regenwasser vor dem Speicher?", "NUR_HINWEISE",
                0, 0));
        fx.session.setBookGapPlannerChat(null);
        assertHandled(slash(fx, "/research-book-gaps"));
        awaitPlanned(fx);
        SearchPlanQueue queue = fx.session.searchPlanQueue();
        // the app ends: the running search is cancelled and goes back to pending
        fx.session.stopSearchPlan();
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                queue.onSearchEvent(entry.getRequestId(), "failed", "CANCELLED", false);
            }
        }
        int ordinary = 0;
        int ran = 0;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (!entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                ordinary += entry.getStatus() == SearchPlanEntry.Status.PENDING ? 1 : 0;
                ran += entry.getStatus() == SearchPlanEntry.Status.DONE ? 1 : 0;
            } else {
                assertEquals(SearchPlanEntry.Status.PENDING, entry.getStatus());
            }
        }
        assertTrue("the plan has pending searches of its own", ordinary > 0);
        fx.session.close();
        fx.resources.close();

        Fx reopened = new Fx(fx.dir);
        assertEquals("research/running", phase(reopened));
        SearchPlanQueue after = reopened.session.searchPlanQueue();
        long deadline = System.currentTimeMillis() + 30000L;
        while (!after.isRunning() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertTrue("the follow-up research continues by itself", after.isRunning());
        assertTrue("only its searches", after.isBoundedRun());
        String done = endSearchesUntil(reopened, "completed", "", "Nachrecherche beendet: ");
        assertTrue(done, done.startsWith("Nachrecherche beendet: 2 von 2 Suchen gelaufen."));
        assertFalse(after.isRunning());
        int ordinaryAfter = 0;
        int ranAfter = 0;
        for (SearchPlanEntry entry : after.entriesInOrder()) {
            if (!entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                ordinaryAfter += entry.getStatus() == SearchPlanEntry.Status.PENDING ? 1 : 0;
                ranAfter += entry.getStatus() == SearchPlanEntry.Status.DONE ? 1 : 0;
            }
        }
        assertEquals("none of the plan's own searches ran", ran, ranAfter);
        assertEquals(ordinary, ordinaryAfter);
        assertTrue(FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(reopened))).isFinished());
        assertEquals("research/running", phase(reopened));
    }

    @Test
    public void theCommandIsRefusedWhereItCannotRunAndNeverStartsAnythingThen() throws Exception {
        Fx fx = sessionWithApprovedSources();
        assertEquals("rejected: Es gibt in diesem Arbeitsbereich noch kein Ergebnis eines Buchlaufs "
                + "(book-run/ergebnis.json). Starte zuerst /start-book-run; die Nachrecherche sucht dann für die "
                + "Fragen, die er offen lässt.", slash(fx, "/research-book-gaps"));

        writeResult(fx, question("F001", "Wie viel kostet eine Zisterne?", "BEANTWORTET", 3, 2) + ","
                + question("F002", "Was kostet ein Fass?", "AUSSERHALB", 0, 0));
        assertEquals("rejected: Der letzte Buchlauf lässt keine Frage ohne direkten Beleg und keine aus nur einer "
                + "Quelle beantwortete Frage zurück: Es gibt nichts nachzurecherchieren.", slash(fx,
                "/research-book-gaps"));
        writeResult(fx, question("F001", "Wie viel kostet eine Zisterne?", "BEANTWORTET", 3, 2) + ","
                + question("F002", "Braucht ein Fass eine Genehmigung?", "PRUEFUNG_FEHLGESCHLAGEN", 0, 0));
        assertEquals("a failed check is no question without evidence: the next run checks it again",
                "rejected: Der letzte Buchlauf lässt keine Frage zurück, für die eine Suche Quellen finden könnte. "
                        + "1 Frage konnte er nicht prüfen (das Modell fiel aus); der nächste /start-book-run prüft sie "
                        + "neu.", slash(fx, "/research-book-gaps"));

        Files.write(OpenQuestions.file(projectDir(fx)).toPath(), "{ kaputt".getBytes(StandardCharsets.UTF_8));
        assertTrue(slash(fx, "/research-book-gaps").startsWith("rejected: Das Ergebnis des letzten Buchlaufs ist "
                + "nicht lesbar: "));

        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung?", "NACHRECHERCHE", 0, 0));
        // at the gate of the sources the user decides first
        assertHandled(fx.session.executeCommand("reopen-sources", ""));
        assertHandled(fx.session.executeCommand("finish-sources", ""));
        assertEquals("research/waiting_approval", phase(fx));
        assertEquals("rejected: Die Quellen warten auf deine Freigabe. Gib sie frei (/approve) oder verlange "
                + "Änderungen (/request-changes); danach geht die Nachrecherche.", slash(fx, "/research-book-gaps"));
        assertEquals("research/waiting_approval", phase(fx));

        // a structured bot command of that name is no start, even where the slash line would start one: only the
        // slash line is the person's control
        assertHandled(fx.session.executeCommand("approve", ""));
        assertEquals("outline/running", phase(fx));
        String structured = fx.session.executeBotCommand(CommandSurface.BOT_CONTROL, "research-book-gaps", "");
        assertTrue(structured, structured.startsWith("rejected"));
        assertEquals("outline/running", phase(fx));
        assertFalse(fx.session.bookGapPlanning());
        assertFalse(fx.session.searchPlanQueue().isRunning());
        assertTrue(followUps(fx).isEmpty());
        assertFalse(new File(new File(projectDir(fx), BookRunJob.FOLDER), FollowUpSearches.RECORD).exists());
    }

    /** Waits until no planning thread of the follow-up research is alive; its last step then ran on the UI. */
    private static void awaitPlanningThreadGone() throws InterruptedException {
        long deadline = System.currentTimeMillis() + 30000L;
        while (System.currentTimeMillis() < deadline) {
            boolean alive = false;
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                alive |= thread.isAlive() && "research-book-gaps".equals(thread.getName());
            }
            if (!alive) {
                return;
            }
            Thread.sleep(20L);
        }
        throw new AssertionError("the planning thread of the follow-up research did not end");
    }

    /**
     * Review of PR #297: /stop-search-plan while the follow-up research plans its searches cancels the start. The
     * planner's call is aborted, nothing goes into the plan, no record is written, and the command works again.
     */
    @Test
    public void stopSearchPlanWhileTheSearchesArePlannedCancelsTheStart() throws Exception {
        Fx fx = sessionWithApprovedSources();
        // one question of each kind: the planner plans them in two rounds
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0,
                0) + "," + question("F002", "Welche Filter reinigen das Regenwasser vor dem Speicher?", "BEANTWORTET",
                2, 1));
        final CountDownLatch asked = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        final AtomicBoolean cancelled = new AtomicBoolean();
        final AtomicInteger afterCancel = new AtomicInteger();
        fx.session.setBookGapPlannerChat(new MainModelChat() {
            @Override
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxTokens) {
                if (cancelled.get()) {
                    afterCancel.incrementAndGet(); // a retry, a queued task or the next round reached the model
                    return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "late");
                }
                asked.countDown();
                try {
                    released.await(30L, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "cancelled");
            }

            @Override
            public String modelName() {
                return "slow-model";
            }

            @Override
            public void cancelInFlight() {
                cancelled.set(true);
                released.countDown();
            }
        });
        assertHandled(slash(fx, "/research-book-gaps"));
        assertTrue("the planner was asked", asked.await(30L, TimeUnit.SECONDS));
        assertTrue(fx.session.bookGapPlanning());
        assertTrue("one start at a time", slash(fx, "/research-book-gaps").startsWith("rejected: Die Nachrecherche "
                + "plant gerade ihre Suchen."));

        // the chat says it once: the cancel's own line, no reply beside it
        assertEquals("handled", slash(fx, "/stop-search-plan"));
        assertTrue("the planner's call is aborted", cancelled.get());
        assertFalse(fx.session.bookGapPlanning());
        awaitInfoStarting(fx, "Nachrecherche abgebrochen: /stop-search-plan kam, bevor ihre Suchen liefen; es wurde "
                + "nichts gesucht.");
        awaitPlanningThreadGone();
        assertEquals("no later call of the cancelled start reaches the model", 0, afterCancel.get());
        int cancelLines = 0;
        synchronized (fx.host.infos) {
            for (String info : fx.host.infos) {
                cancelLines += info.startsWith("Nachrecherche abgebrochen") ? 1 : 0;
            }
        }
        assertEquals(1, cancelLines);
        assertTrue("nothing went into the plan", followUps(fx).isEmpty());
        assertFalse(fx.session.searchPlanQueue().isRunning());
        assertFalse(FollowUpSearches.recordFile(projectDir(fx)).exists());
        assertFalse(anyInfoStarting(fx, "Nachrecherche: 2 Suchen"));
        assertEquals("the Sources stay open, as /reopen-sources leaves them", "research/running", phase(fx));
        assertEquals("the reply speaks the session's German", "rejected: Der Suchplan läuft nicht.",
                slash(fx, "/stop-search-plan"));

        // the command works again
        fx.session.setBookGapPlannerChat(null);
        int before = infoCount(fx);
        assertHandled(slash(fx, "/research-book-gaps"));
        awaitInfoStarting(fx, "Nachrecherche: 2 Suchen für 2 von 2 Fragen geplant", before);
        awaitPlanningThreadGone();
        assertEquals(2, followUps(fx).size());
    }

    /**
     * Review of PR #297: the cancel's chat line fails (the host's log refuses it), and so does the stop's own line
     * about that, while a whole search plan runs beside the start: the stop still ends the start and the run, it
     * releases the run's job, and the caller gets the cancel's failure with the log's own beside it.
     */
    @Test
    public void aStopWhoseCancelLineFailsStillEndsTheStartAndTheRunAndReportsTheCancelsFailure() throws Exception {
        Fx fx = sessionWithApprovedSources();
        SearchPlanQueue queue = planningBesideARunningPlan(fx);
        int jobs = fx.resources.phaseJobs().size();
        fx.host.refusedTechnicalLines = THE_STOPS_CANCEL_LINES;
        try {
            fx.session.stopSearchPlan();
            throw new AssertionError("the cancel's failure was lost");
        } catch (IllegalStateException caught) {
            assertTrue(caught.getMessage(), caught.getMessage().startsWith(
                    "technical log down: book gaps -> Nachrecherche abgebrochen"));
            assertEquals(1, caught.getSuppressed().length);
            assertTrue(caught.getSuppressed()[0].getMessage(), caught.getSuppressed()[0].getMessage().startsWith(
                    "technical log down: search plan stop -> the cancel failed"));
        } finally {
            fx.host.refusedTechnicalLines = null;
        }
        assertStartAndRunEnded(fx, queue, jobs);
    }

    /**
     * Review of PR #297: the host's log fails both lines with one and the same exception (a log that keeps its
     * failure): the caller gets exactly that exception, nothing suppressed into itself, and the run still stops.
     */
    @Test
    public void aStopWhoseLogFailsBothLinesWithOneExceptionGivesThatExceptionAndStillEndsTheRun() throws Exception {
        Fx fx = sessionWithApprovedSources();
        SearchPlanQueue queue = planningBesideARunningPlan(fx);
        int jobs = fx.resources.phaseJobs().size();
        IllegalStateException down = new IllegalStateException("technical log down");
        fx.host.refusedTechnicalLineFailure = down;
        fx.host.refusedTechnicalLines = THE_STOPS_CANCEL_LINES;
        try {
            fx.session.stopSearchPlan();
            throw new AssertionError("the cancel's failure was lost");
        } catch (IllegalStateException caught) {
            assertSame(down, caught);
            assertEquals(0, caught.getSuppressed().length);
        } finally {
            fx.host.refusedTechnicalLines = null;
            fx.host.refusedTechnicalLineFailure = null;
        }
        assertStartAndRunEnded(fx, queue, jobs);
    }

    /** The cancel's chat line and the stop's own line about its failure. */
    private static final java.util.function.Predicate<String> THE_STOPS_CANCEL_LINES =
            new java.util.function.Predicate<String>() {
                public boolean test(String line) {
                    return line.startsWith("book gaps -> Nachrecherche abgebrochen")
                            || line.startsWith("search plan stop -> the cancel failed");
                }
            };

    /**
     * A follow-up research whose planner waits for the cancel, and beside it the whole search plan, started by the
     * user while the start plans; its first query runs and never ends in this recording runtime.
     */
    private static SearchPlanQueue planningBesideARunningPlan(Fx fx) throws Exception {
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0,
                0));
        final CountDownLatch asked = new CountDownLatch(1);
        final CountDownLatch released = new CountDownLatch(1);
        fx.session.setBookGapPlannerChat(new MainModelChat() {
            @Override
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxTokens) {
                asked.countDown();
                try {
                    released.await(30L, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "cancelled");
            }

            @Override
            public String modelName() {
                return "slow-model";
            }

            @Override
            public void cancelInFlight() {
                released.countDown();
            }
        });
        assertHandled(slash(fx, "/research-book-gaps"));
        assertTrue("the planner was asked", asked.await(30L, TimeUnit.SECONDS));
        SearchPlanQueue queue = fx.session.searchPlanQueue();
        assertTrue("the whole plan starts beside the start", fx.session.runSearchPlan());
        long deadline = System.currentTimeMillis() + 5000L;
        while (!queue.hasRunningEntry() && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertTrue("the plan runs", queue.isRunning());
        assertTrue("one of its queries runs", queue.hasRunningEntry());
        assertTrue("the start still plans", fx.session.bookGapPlanning());
        return queue;
    }

    /** The start is cancelled and the run stopped, its job released ({@code jobs}: registered before the stop). */
    private static void assertStartAndRunEnded(Fx fx, SearchPlanQueue queue, int jobs) throws Exception {
        assertFalse("the start is cancelled", fx.session.bookGapPlanning());
        awaitPlanningThreadGone();
        assertFalse("the run stopped", queue.isRunning());
        assertEquals("the run's job is released", jobs - 1, fx.resources.phaseJobs().size());
        assertTrue("nothing went into the plan", followUps(fx).isEmpty());
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                queue.onSearchEvent(entry.getRequestId(), "failed", "Cancelled", false); // as the cancelled search
            }
        }
    }

    /**
     * Review of PR #297: a run whose searches are all held back at once (the follow-up research's source limit is
     * spent) ends inside its start; its summary comes after the line that announces the searches, in the singular.
     */
    @Test
    public void aRunThatEndsAtOnceAnnouncesItsSearchBeforeItsSummary() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);

        // review of the gate after a follow-up research: the held-back search is the research's own, not the older
        // plan's, and „Request changes“ does not run it (the same limit holds it back again)
        int older = 0;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            older += entry.getStatus() == SearchPlanEntry.Status.PENDING
                    && !entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX) ? 1 : 0;
        }
        int gateFrom = infoCount(fx);
        assertHandled(fx.session.executeCommand("finish-sources", ""));
        String gate = awaitGate(fx, gateFrom);
        assertTrue(gate, gate.contains("Die Quellengrenze der Nachrecherche hält 1 ihrer Suchen zurück; sie läuft "
                + "erst, wenn „Sources for the Sources phase“ höher steht und der Suchplan weiterläuft. "));
        assertFalse("the held search is not named as one that did not run: " + gate,
                gate.contains("Suche der Nachrecherche lief nicht"));
        assertFalse("no comment search runs it: " + gate, gate.contains("offene Suche der Nachrecherche"));
        if (older > 0) {
            assertTrue(gate, gate.contains("des angehaltenen Suchplans"));
        }
    }

    /**
     * Review of PR #297: a search the follow-up research's source limit held back runs once the user raises the limit
     * and the plan runs on. Its outcome goes into the record, marked as late, so the next book run counts its source
     * as the research's and no longer names it as not run; the chat says so in one line.
     */
    @Test
    public void aHeldBackSearchThatRunsOnceTheLimitIsRaisedGoesIntoTheRecord() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);
        FollowUpSearches.Recorded ended = FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx)));
        assertTrue(ended.isFinished());
        assertEquals(1, ended.getSearches().size());
        String held = ended.getSearches().get(0).getEntry();
        assertEquals("PENDING", ended.getSearches().get(0).getStatus());
        assertEquals(0, ended.getLateSearches());
        assertNotNull("the end names what came in with the research", ended.getNewSources());
        assertFalse(ended.getNewSources().contains("src-late-1"));

        String late = runHeldSearch(fx, store, queue, held);
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 ist gelaufen: 1 neue Quelle. "
                + "Schließe die Quellen wieder ab (/finish-sources, /approve); der nächste /start-book-run zählt sie "
                + "dann zur Nachrecherche.", late);
        FollowUpSearches.Recorded after = FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx)));
        assertTrue("the end stays", after.isFinished());
        assertEquals(ended.getTime(), after.getTime());
        FollowUpSearches.RecordedSearch search = after.getSearches().get(0);
        assertEquals("DONE", search.getStatus());
        assertEquals(java.util.Collections.singletonList("src-late-1"), search.getSourceIds());
        assertNotNull(search.getRequestIds());
        assertFalse(search.getRequestIds().isEmpty());
        assertEquals(1, after.getLateSearches());
        assertTrue(after.getNewSources().contains("src-late-1"));
        assertFalse(after.getFurtherSources().contains("src-late-1"));
        synchronized (fx.host.infos) {
            int lines = 0;
            for (String info : fx.host.infos) {
                lines += info.startsWith("Nachrecherche, nachträglich: ") ? 1 : 0;
            }
            assertEquals("said once: " + fx.host.infos, 1, lines);
        }
        fx.session.stopSearchPlan();

        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 ist gelaufen: keine neue Quelle.",
                lateLine(SearchPlanEntry.Status.DONE, "", 0, true));
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 ist gelaufen: 2 neue Quellen. "
                + "Schließe die Quellen wieder ab (/finish-sources, /approve); der nächste /start-book-run zählt sie "
                + "dann zur Nachrecherche.", lateLine(SearchPlanEntry.Status.DONE, "", 2, true));
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 lief nicht: Die Suchhygiene wies "
                + "sie ab, weil sie eine Suche wiederholt, die inzwischen lief.", lateLine(SearchPlanEntry.Status.SKIPPED,
                SearchPlanQueue.GATE_REJECTED + "repeats the search \"Pumpe Regenwasser Haus\"", 0, true));
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 lief nicht: Die Suchhygiene wies "
                + "sie ab, weil sie ein Wort der Sperrliste enthält.", lateLine(SearchPlanEntry.Status.SKIPPED,
                SearchPlanQueue.GATE_REJECTED + "blacklist \"shop\"", 0, true));
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 lief nicht: Die Suchhygiene wies "
                + "sie ab.", lateLine(SearchPlanEntry.Status.SKIPPED, SearchPlanQueue.GATE_REJECTED + "too short", 0,
                true));
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 lief nicht: Sie wurde von Hand "
                + "geändert; die geänderte Suche zählt nicht zur Nachrecherche.",
                lateLine(SearchPlanEntry.Status.SKIPPED, SearchPlanQueue.EDITED_BY_THE_USER, 0, true));
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 lief nicht: Sie wurde "
                + "übersprungen.", lateLine(SearchPlanEntry.Status.SKIPPED, "Replaced", 0, true));
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 ist fehlgeschlagen.",
                lateLine(SearchPlanEntry.Status.FAILED, "engine down", 0, true));
    }

    /**
     * A24: in a German session the plan's own end line is German, like the gate and the lines of its cycles, and so is
     * the line that closes its bubble; no English line of the plan's end reaches the chat. The whole plan runs on after
     * an ended follow-up research and pauses: its searches fail in a row, each with the runtime's reason token as the
     * wire line carries it (review of A24: the line named the token), and the line names the failure in German.
     */
    @Test
    public void thePlansOwnEndLineAndItsBubbleSpeakTheSessionsGerman() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);
        store.putInt(ResearchRuntimeSettings.KEY_PLAN_PHASE_SOURCES, 5);
        int from = infoCount(fx);
        int bubbles = fx.host.thinking.size();
        assertTrue(fx.session.runSearchPlan());
        long deadline = System.currentTimeMillis() + 30000L;
        java.util.Set<String> failed = new java.util.HashSet<String>();
        while (queue.isRunning() && System.currentTimeMillis() < deadline) {
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == SearchPlanEntry.Status.RUNNING && failed.add(entry.getRequestId())) {
                    runtimeLine(fx, "#RSX1# manual_search_failed request_id=" + entry.getRequestId()
                            + " reason=SEARCH_TECHNICAL_PROBLEM");
                }
            }
            Thread.sleep(20L);
        }
        assertFalse("the plan paused", queue.isRunning());
        String end = awaitInfoStarting(fx, "Suchplan pausiert: 3 geplante Suchen in Folge sind gescheitert, bevor eine"
                + " Seite durchsucht wurde (zuletzt: Websuche technisch fehlgeschlagen); ", from);
        assertTrue(end, end.endsWith(" Die übrigen Suchen bleiben offen: Prüfe die Suchmaschine (eine gesperrte"
                + " Suchmaschine braucht eine Pause oder eine Ausweich-Suchmaschine in den Browser-Einstellungen),"
                + " starte dann den Suchplan erneut oder schließe die Quellenphase mit diesen vermerkten Lücken"
                + " ab."));
        assertFalse(fx.host.infos.toString(), anyInfoStarting(fx, "Search plan", from));
        for (String english : java.util.Arrays.asList(" nodes", "research cycle", "Still uncovered", "finish Sources",
                "queries", "The search failed", "SEARCH_TECHNICAL_PROBLEM", "\"")) {
            assertFalse(english + ": " + end, end.contains(english));
        }
        boolean german = false;
        synchronized (fx.host.thinking) {
            for (String text : fx.host.thinking.subList(bubbles, fx.host.thinking.size())) {
                assertFalse("the bubble closes in German: " + text, text.matches("\\d+ quer(y|ies) · .*"));
                german |= text.matches("\\d+ Suchen? · \\d+ Quellen? aus \\d+ Domains?( · \\d+ Zykl(us|en))?");
            }
        }
        assertTrue("the bubble's closing line: " + fx.host.thinking, german);
    }

    /**
     * Review of A24: a search a page worker suggested and the runtime dropped because its page was not useful is named
     * in the plan's bubble of a German session in German, from the wire line the runtime writes for it; the English
     * reason never shows.
     */
    @Test
    public void aDroppedWorkerSearchIsNamedInGermanInThePlansBubble() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);
        store.putInt(ResearchRuntimeSettings.KEY_PLAN_PHASE_SOURCES, 5);
        int bubbles = fx.host.thinking.size();
        assertTrue(fx.session.runSearchPlan());
        String running = null;
        long deadline = System.currentTimeMillis() + 30000L;
        while (running == null && System.currentTimeMillis() < deadline) {
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                    running = entry.getRequestId();
                }
            }
            Thread.sleep(20L);
        }
        assertNotNull("a planned search runs", running);
        String rejected = com.aresstack.askai.research.runtime.acquire.WebSearchApplicationService.PAGE_NOT_USEFUL;
        runtimeLine(fx, com.aresstack.askai.research.runtime.loop.ResearchRunWire.manualSearchTeamQuery(running,
                "vorgeschlagene Suche", "https://example.org/seite", rejected));
        String line = "\n- Verworfene Suche „vorgeschlagene Suche“: die Seite war nicht brauchbar";
        String shown = null;
        deadline = System.currentTimeMillis() + 30000L;
        while (shown == null && System.currentTimeMillis() < deadline) {
            synchronized (fx.host.thinking) {
                for (String text : fx.host.thinking.subList(bubbles, fx.host.thinking.size())) {
                    if (text.contains(line)) {
                        shown = text;
                    }
                }
            }
            Thread.sleep(20L);
        }
        assertNotNull("the bubble names the dropped search in German: " + fx.host.thinking, shown);
        synchronized (fx.host.thinking) {
            for (String text : fx.host.thinking.subList(bubbles, fx.host.thinking.size())) {
                assertFalse(text, text.contains(rejected));
                assertFalse(text, text.contains("Dropped search"));
            }
        }
        fx.session.stopSearchPlan();
    }

    /**
     * Review of A24: the queries the search hygiene turns away are named in a German session in German, each reason
     * and the queries in German quotes, the earlier search as written; the line was German but its reasons English. A
     * writer's gap search repeats a search the plan already ran and is turned away when it would start.
     */
    @Test
    public void theHygienesRejectedQueriesAreNamedInGerman() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);
        String searched = null;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getStatus() == SearchPlanEntry.Status.DONE) {
                searched = entry.getQuery();
            }
        }
        assertNotNull("a search ran", searched);
        int from = infoCount(fx);
        assertNotNull(queue.addPriority(SearchPlanQueue.WRITER_GAP_PREFIX + "s1-1", null, searched,
                "Lücke im Abschnitt"));
        store.putInt(ResearchRuntimeSettings.KEY_PLAN_PHASE_SOURCES, 5);
        assertTrue(fx.session.runSearchPlan());
        // the follow-up research's held search runs first and ends; then the gap search would start
        String start = "Suchplan: 1 Suche von der Suchhygiene abgelehnt (Wiederholung, Sperrliste oder Form):";
        long deadline = System.currentTimeMillis() + 30000L;
        while (!anyInfoStarting(fx, start, from) && System.currentTimeMillis() < deadline) {
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                    queue.onSearchEvent(entry.getRequestId(), "completed", "", false);
                }
            }
            Thread.sleep(20L);
        }
        String line = awaitInfoStarting(fx, start, from);
        assertEquals("Suchplan: 1 Suche von der Suchhygiene abgelehnt (Wiederholung, Sperrliste oder Form):\n- „"
                + searched + "“: wiederholt die Suche „" + searched + "“", line);
        fx.session.stopSearchPlan();
        assertFalse(fx.host.infos.toString(), anyInfoStarting(fx, "Search plan", from));
    }

    /** A line of the runtime as the session receives it: mapped by the event mapper, in the session's sequence. */
    private static void runtimeLine(Fx fx, String line) {
        long sequence = RUNTIME_SEQUENCE.incrementAndGet();
        fx.session.onEvent(com.aresstack.askai.research.agentwire.ResearchAgentEventMapper.mapMessage("p1", line)
                .envelope("evt-runtime-" + sequence, "s1", "p1", sequence, 0L, sequence, null).build());
    }

    /** Far above the sequence numbers the fixtures' own events use. */
    private static final java.util.concurrent.atomic.AtomicLong RUNTIME_SEQUENCE =
            new java.util.concurrent.atomic.AtomicLong(1000000L);

    /**
     * Review of PR #297: a held-back search that ends after a newer book run replaced the result its research was
     * planned for goes into the record too, but the line promises no count as the research's: the next run compares
     * against the newer result.
     */
    @Test
    public void aHeldBackSearchThatEndsAfterANewerRunPromisesNoCountAsTheResearchs() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);
        String held = FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx))).getSearches().get(0)
                .getEntry();
        // a newer run wrote its result meanwhile
        writeResult(fx, "Regenwasser im Haus, neuer Lauf", question("F001", "Welche Pumpe fördert Regenwasser?",
                "BEANTWORTET", 2, 2));

        String late = runHeldSearch(fx, store, queue, held);
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 ist gelaufen: 1 neue Quelle. "
                + "Seit der Nachrecherche lief ein neuer Buchlauf; der nächste zählt sie darum nicht mehr zu ihr, "
                + "nimmt sie nach der Freigabe (/finish-sources, /approve) aber mit.", late);
        FollowUpSearches.RecordedSearch search = FollowUpSearches.Recorded.read(
                FollowUpSearches.recordFile(projectDir(fx))).getSearches().get(0);
        assertEquals("DONE", search.getStatus());
        fx.session.stopSearchPlan();
    }

    /**
     * Review of PR #297: a held-back search the user drops from the plan's checklist after the research ended no
     * longer stands in the record as held back: it is marked as skipped, late, and the chat says the user took it out.
     */
    @Test
    public void aHeldBackSearchTheUserDropsLaterGoesIntoTheRecordAsSkipped() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);
        String held = FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx))).getSearches().get(0)
                .getEntry();
        int from = infoCount(fx);
        assertTrue(queue.drop(held));
        String late = awaitInfoStarting(fx, "Nachrecherche, nachträglich: ", from);
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 lief nicht: Sie wurde von Hand "
                + "aus dem Suchplan genommen.", late);
        FollowUpSearches.Recorded after = FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx)));
        assertTrue(after.isFinished());
        assertEquals("SKIPPED", after.getSearches().get(0).getStatus());
        assertEquals(1, after.getLateSearches());
        assertTrue(after.getSearches().get(0).isLate());
        assertTrue(after.getSearches().get(0).getSourceIds().isEmpty());

        // the user takes it back ("Run the selected search again"): its run overtakes the late skip in the record
        String again = queue.rerun(held);
        assertNotNull(again);
        String ran = runHeldSearch(fx, store, queue, held);
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 ist gelaufen: 1 neue Quelle. "
                + "Schließe die Quellen wieder ab (/finish-sources, /approve); der nächste /start-book-run zählt sie "
                + "dann zur Nachrecherche.", ran);
        FollowUpSearches.Recorded rerun = FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx)));
        FollowUpSearches.RecordedSearch search = rerun.getSearches().get(0);
        assertEquals("DONE", search.getStatus());
        assertEquals(again, search.getRanAs());
        assertEquals(java.util.Collections.singletonList("src-late-1"), search.getSourceIds());
        com.google.gson.JsonObject stored = com.google.gson.JsonParser.parseString(new String(Files.readAllBytes(
                FollowUpSearches.recordFile(projectDir(fx)).toPath()), StandardCharsets.UTF_8)).getAsJsonObject()
                .getAsJsonArray("suchen").get(0).getAsJsonObject();
        assertFalse("the drop's note went with the outcome it explained: " + stored, stored.has("hinweis"));
        assertTrue(rerun.getNewSources().contains("src-late-1"));
        assertEquals(ended(fx).getTime(), rerun.getTime());

        // run once more: the line names no source the last line named already; the record keeps the whole set
        fx.session.stopSearchPlan();
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                queue.onSearchEvent(entry.getRequestId(), "failed", "CANCELLED", false);
            }
        }
        String third = queue.rerun(again);
        assertNotNull(third);
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 ist gelaufen: keine neue Quelle.",
                runHeldSearch(fx, store, queue, held));
        search = ended(fx).getSearches().get(0);
        assertEquals(third, search.getRanAs());
        assertEquals(java.util.Collections.singletonList("src-late-1"), search.getSourceIds());
        fx.session.stopSearchPlan();
    }

    /**
     * Review of PR #297: while a search an ended follow-up research held back runs (the limit was raised), a new
     * /research-book-gaps is refused: its record would replace the one that search's end goes into.
     */
    @Test
    public void aNewFollowUpResearchWaitsForAHeldBackSearchThatRunsNow() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);
        String held = ended(fx).getSearches().get(0).getEntry();
        store.putInt(ResearchRuntimeSettings.KEY_PLAN_PHASE_SOURCES, 5);
        assertTrue(fx.session.runSearchPlan());
        SearchPlanEntry running = null;
        long deadline = System.currentTimeMillis() + 30000L;
        while (running == null && System.currentTimeMillis() < deadline) {
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                    if (SearchPlanQueue.repeatedId(entry.getId()).equals(held)) {
                        running = entry;
                    } else {
                        queue.onSearchEvent(entry.getRequestId(), "completed", "", false);
                    }
                }
            }
            Thread.sleep(20L);
        }
        assertNotNull("the held-back search runs", running);
        assertEquals("rejected: Eine zurückgehaltene Suche der letzten Nachrecherche läuft gerade. Warte ihr Ende ab "
                + "(die Zeile „Nachrecherche, nachträglich: …“) oder halte den Suchplan an (/stop-search-plan); dann "
                + "plant /research-book-gaps neu.", slash(fx, "/research-book-gaps"));
        int from = infoCount(fx);
        queue.onSearchEvent(running.getRequestId(), "completed", "", false);
        assertEquals("Nachrecherche, nachträglich: Die zurückgehaltene Suche zu F009 ist gelaufen: keine neue Quelle.",
                awaitInfoStarting(fx, "Nachrecherche, nachträglich: ", from));
        fx.session.stopSearchPlan();
    }

    /**
     * Review of PR #297: the gate counts a follow-up search as held back by its source limit only while the limit
     * holds it. Raised, but the plan not run yet, it is an open search the next run starts; a follow-up research
     * stopped below the limit leaves open searches, not held ones.
     */
    @Test
    public void theGateCountsAFollowUpSearchAsHeldOnlyWhileItsLimitHoldsIt() throws Exception {
        MemoryStore store = new MemoryStore();
        Fx fx = sessionWithApprovedSources(new Fx(ProductiveBookJourneyTest.newTempDir(), store));
        SearchPlanQueue queue = heldBack(fx, store);
        int older = 0;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            older += entry.getStatus() == SearchPlanEntry.Status.PENDING
                    && !entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX) ? 1 : 0;
        }
        store.putInt(ResearchRuntimeSettings.KEY_PLAN_PHASE_SOURCES, 5);
        int from = infoCount(fx);
        assertHandled(fx.session.executeCommand("finish-sources", ""));
        String gate = awaitGate(fx, from);
        assertFalse(gate, gate.contains("Nachrecherche hält"));
        assertTrue(gate, gate.contains("1 Suche der Nachrecherche lief nicht. "));
        if (older > 0) {
            assertTrue(gate, gate.contains("laufen zuerst die offene Suche der Nachrecherche, dann deine"));
        }
    }

    @Test
    public void aFollowUpResearchStoppedBelowItsLimitLeavesOpenSearchesNotHeldOnes() throws Exception {
        Fx fx = sessionWithApprovedSources();
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0, 0)
                + "," + question("F002", "Welche Filter reinigen das Regenwasser vor dem Speicher?", "NUR_HINWEISE",
                0, 0));
        fx.session.setBookGapPlannerChat(null);
        assertHandled(slash(fx, "/research-book-gaps"));
        awaitPlanned(fx);
        SearchPlanQueue queue = fx.session.searchPlanQueue();
        fx.session.stopSearchPlan();
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            if (entry.getStatus() == SearchPlanEntry.Status.RUNNING) {
                queue.onSearchEvent(entry.getRequestId(), "failed", "CANCELLED", false);
            }
        }
        int open = 0;
        for (SearchPlanEntry entry : queue.entriesInOrder()) {
            open += entry.getStatus() == SearchPlanEntry.Status.PENDING
                    && entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX) ? 1 : 0;
        }
        assertEquals(2, open);
        int from = infoCount(fx);
        assertHandled(fx.session.executeCommand("finish-sources", ""));
        String gate = awaitGate(fx, from);
        assertTrue(gate, gate.contains("2 Suchen der Nachrecherche liefen nicht. "));
        assertFalse(gate, gate.contains("Nachrecherche hält"));
    }

    private static FollowUpSearches.Recorded ended(Fx fx) throws Exception {
        return FollowUpSearches.Recorded.read(FollowUpSearches.recordFile(projectDir(fx)));
    }

    private static String lateLine(SearchPlanEntry.Status status, String note, int sources, boolean counted) {
        return com.aresstack.askai.research.agent.ResearchAgentSessionGateAccess.lateLine("F009", status, note,
                sources, counted);
    }

    /**
     * Raises the follow-up research's source limit and runs the plan on until the held-back search {@code held} has
     * ended; it finds one source, every other search none. Returns the chat line about it.
     */
    private String runHeldSearch(Fx fx, MemoryStore store, SearchPlanQueue queue, String held) throws Exception {
        store.putInt(ResearchRuntimeSettings.KEY_PLAN_PHASE_SOURCES, 5);
        int from = infoCount(fx);
        assertTrue(fx.session.runSearchPlan());
        long deadline = System.currentTimeMillis() + 30000L;
        while (!anyInfoStarting(fx, "Nachrecherche, nachträglich: ", from) && System.currentTimeMillis() < deadline) {
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() != SearchPlanEntry.Status.RUNNING) {
                    continue;
                }
                if (SearchPlanQueue.repeatedId(entry.getId()).equals(held)) {
                    StringBuilder text = new StringBuilder();
                    while (text.length() < 2000) {
                        text.append("Eine Tauchpumpe fördert Regenwasser aus der Zisterne in das Haus. ");
                    }
                    fx.resources.getProjectContext().getFileSourceRepository().put(
                            ResearchSourceRecord.builder("src-late-1").title("Pumpen für Regenwasser")
                                    .url("https://example.org/pumpe").status(SourceStatus.NEW)
                                    .fullText(text.toString()).checksum("sum-late").capturedAt(3L)
                                    .searchQuery(entry.getQuery()).searchRequestId(entry.getRequestId()).build());
                }
                queue.onSearchEvent(entry.getRequestId(), "completed", "", false); // the older plan's find nothing
            }
            Thread.sleep(20L);
        }
        return awaitInfoStarting(fx, "Nachrecherche, nachträglich: ", from);
    }

    /**
     * A finished follow-up research whose one search the source limit held back at once: the first research's
     * search found one source, the limit is one.
     */
    private SearchPlanQueue heldBack(Fx fx, MemoryStore store) throws Exception {
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0,
                0));
        fx.session.setBookGapPlannerChat(null);
        assertHandled(slash(fx, "/research-book-gaps"));
        awaitPlanned(fx);
        // its search finds one source: the follow-up research's phase has used one
        SearchPlanQueue queue = fx.session.searchPlanQueue();
        long deadline = System.currentTimeMillis() + 30000L;
        while (!anyInfoStarting(fx, "Nachrecherche beendet: ") && System.currentTimeMillis() < deadline) {
            for (SearchPlanEntry entry : queue.entriesInOrder()) {
                if (entry.getStatus() == SearchPlanEntry.Status.RUNNING
                        && entry.getId().startsWith(SearchPlanQueue.BOOK_GAP_PREFIX)) {
                    StringBuilder text = new StringBuilder();
                    while (text.length() < 2000) {
                        text.append("Eine Zisterne für Regenwasser braucht eine Genehmigung der Gemeinde. ");
                    }
                    fx.resources.getProjectContext().getFileSourceRepository().put(
                            ResearchSourceRecord.builder("src-held-1").title("Regenwasser und Gemeinde")
                                    .url("https://example.org/zisterne").status(SourceStatus.NEW)
                                    .fullText(text.toString()).checksum("sum-held").capturedAt(2L)
                                    .searchQuery(entry.getQuery()).searchRequestId(entry.getRequestId()).build());
                    queue.onSearchEvent(entry.getRequestId(), "completed", "", false);
                }
            }
            Thread.sleep(20L);
        }
        String found = awaitInfoStarting(fx, "Nachrecherche beendet: ");
        assertTrue(found, found.contains("1 neue Quelle für 1 von 1 Frage."));
        // a result without an outline to keep (an older version): no promise of the same questions
        assertTrue(found, found.contains("Danach schreibt /start-book-run das Buch erneut und nimmt die neuen "
                + "Quellen mit, sobald sie im Hintergrund in Passagen zerlegt sind. Das letzte Ergebnis enthält keine "
                + "Gliederung zum Übernehmen (ältere Programmversion): Der Lauf entwirft die Fragen dabei neu."));
        assertFalse(found, found.contains("denselben Fragen"));

        // one source is the limit now: the next follow-up research's search is held back as soon as it starts
        store.putInt(ResearchRuntimeSettings.KEY_PLAN_PHASE_SOURCES, 1);
        writeResult(fx, question("F009", "Welche Pumpe fördert Regenwasser in das Haus?", "OFFEN", 0, 0));
        int before = infoCount(fx);
        assertHandled(slash(fx, "/research-book-gaps"));
        String done = awaitInfoStarting(fx, "Nachrecherche beendet: ", before);
        awaitPlanningThreadGone();
        String planned = awaitInfoStarting(fx, "Nachrecherche: 1 Suche für 1 von 1 Frage geplant (0 vom Suchplaner, 1 "
                + "aus Stichwörtern). Sie läuft jetzt als eigene Suche des Suchplans, danach endet er; "
                + "/stop-search-plan hält sie an.", before);
        synchronized (fx.host.infos) {
            assertTrue("the plan's line first, then its summary: " + fx.host.infos,
                    fx.host.infos.indexOf(planned) < fx.host.infos.indexOf(done));
        }
        assertFalse(queue.isRunning());
        assertFalse("the plan's outcome is not posted beside it",
                anyInfoStarting(fx, "Follow-up searches finished", before)
                        || anyInfoStarting(fx, "Suchen der Nachrecherche beendet", before));
        return queue;
    }

    /** The host's settings, in memory. */
    private static final class MemoryStore implements WorkspaceStateStore {
        private final java.util.Map<String, String> values = new java.util.HashMap<String, String>();

        public String get(String key, String defaultValue) {
            String value = values.get(key);
            return value == null ? defaultValue : value;
        }

        public boolean getBoolean(String key, boolean defaultValue) {
            String value = values.get(key);
            return value == null ? defaultValue : Boolean.parseBoolean(value);
        }

        public int getInt(String key, int defaultValue) {
            String value = values.get(key);
            return value == null ? defaultValue : Integer.parseInt(value);
        }

        public void put(String key, String value) {
            values.put(key, value);
        }

        public void putBoolean(String key, boolean value) {
            values.put(key, Boolean.toString(value));
        }

        public void putInt(String key, int value) {
            values.put(key, Integer.toString(value));
        }
    }

    /**
     * Review of PR #297: when the record of the follow-up research cannot be written, its searches do not run: they
     * would run without a summary and come back after a restart unasked.
     */
    @Test
    public void aRunWithoutATitleSearchesTheTitleTheMissionQuotesNotTheWordsAroundIt() throws Exception {
        Fx fx = sessionWithApprovedSources(new Fx(), "Ein kompaktes, vollständig belegtes Sachbuch für Hausbesitzer "
                + "– Titel „Zisternen im Garten“.");
        // the run's stand-in title: it had none
        writeResult(fx, "Buch", question("F001", "Braucht man eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0,
                0));
        fx.session.setBookGapPlannerChat(null);

        assertHandled(slash(fx, "/research-book-gaps"));
        awaitPlanned(fx);

        List<SearchPlanEntry> entries = followUps(fx);
        assertEquals(1, entries.size());
        String query = entries.get(0).getQuery();
        assertTrue(query, query.endsWith("Zisternen Garten"));
        assertFalse("the readers are no subject: " + query, query.contains("Hausbesitzer"));
        fx.session.stopSearchPlan();
    }

    @Test
    public void aRecordThatCannotBeWrittenStopsTheStartAndLeavesNoSearchBehind() throws Exception {
        Fx fx = sessionWithApprovedSources();
        writeResult(fx, question("F001", "Braucht eine Zisterne eine Genehmigung der Gemeinde?", "NACHRECHERCHE", 0,
                0));
        // a folder where the record is staged: writing it fails
        File staged = new File(new File(projectDir(fx), BookRunJob.FOLDER), FollowUpSearches.RECORD + ".tmp");
        assertTrue(staged.mkdirs());
        fx.session.setBookGapPlannerChat(null);

        assertHandled(slash(fx, "/research-book-gaps"));
        String aborted = awaitInfoStarting(fx, "Nachrecherche abgebrochen: Ihre Aufzeichnung ");
        assertTrue(aborted, aborted.startsWith("Nachrecherche abgebrochen: Ihre Aufzeichnung "
                + FollowUpSearches.recordFile(projectDir(fx)).getPath() + " ließ sich nicht schreiben ("));
        assertTrue(aborted, aborted.endsWith("); es wurde nichts gesucht."));
        awaitPlanningThreadGone();
        assertFalse(fx.session.bookGapPlanning());
        List<SearchPlanEntry> entries = followUps(fx);
        assertEquals(1, entries.size());
        assertEquals("taken out of the plan again", SearchPlanEntry.Status.SKIPPED, entries.get(0).getStatus());
        assertFalse(fx.session.searchPlanQueue().isRunning());
        assertFalse(FollowUpSearches.recordFile(projectDir(fx)).exists());
        assertFalse("no announcement of searches that never run", anyInfoStarting(fx, "Nachrecherche: 1 Suche"));
    }

    @Test
    public void theCommandIsASlashCommandWithAGermanDescriptionBesideTheBookRun() {
        String description = null;
        for (ChatCommandContribution command : ResearchChatCommands.all()) {
            if ("research-book-gaps".equals(command.getDescriptor().getName())) {
                description = command.getDescriptor().getDescription();
            }
        }
        assertTrue(String.valueOf(description), description != null && description.startsWith("Nachrecherche: "));
        assertTrue(ResearchChatCommands.names(), ResearchChatCommands.names().contains(
                "/start-book-run, /stop-book-run, /research-book-gaps"));
    }
}
