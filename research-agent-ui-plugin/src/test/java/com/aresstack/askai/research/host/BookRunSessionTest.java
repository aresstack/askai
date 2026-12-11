package com.aresstack.askai.research.host;

import com.aresstack.askai.plugin.api.agent.command.ChatCommandContribution;
import com.aresstack.askai.research.agent.ResearchChatCommands;
import com.aresstack.askai.research.agent.ResearchLanguage;
import com.aresstack.askai.research.bookrun.BookRunJob;
import com.aresstack.askai.research.bookrun.ScriptedBookRun;
import com.aresstack.askai.research.state.CommandSurface;

import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.Fx;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.assertHandled;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.awaitWriting;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.finishSources;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.firstMessage;
import static com.aresstack.askai.research.host.ProductiveBookJourneyTest.phase;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The book run in a productive session, driven by its two slash commands as the user types them (the same slash
 * path an MCP client uses): {@code /start-book-run} is refused until the user has approved the sources, then runs on
 * the session's workspace with scripted models, writes the book and its reports into {@code book-run/} and posts the
 * German summary into the chat; a second start while a run runs is refused; {@code /stop-book-run} ends the run
 * without a book, and so does going back to Concept or Sources. Nothing but the slash command starts a run: no
 * phase change and no structured bot command. A slash line an MCP client sends counts as the person's control, as
 * for every slash command of the session ({@code executeBotCommand}).
 */
public class BookRunSessionTest {

    private static final String MISSION = "Ein Ratgeber für Hausbesitzer in Deutschland über die Nutzung von "
            + "Regenwasser im eigenen Einfamilienhaus: Anlage, Pflichten, Kosten und Nutzen.";

    /** The user's slash line, as the composer and an MCP client dispatch it. */
    private static String slash(Fx fx, String line) {
        return fx.session.executeBotCommand(CommandSurface.BOT_CONTROL, "", line);
    }

    /** A German session in Concept whose user has stated the mission of the book. */
    private static Fx germanSession() {
        Fx fx = new Fx();
        fx.session.changeLanguage(ResearchLanguage.GERMAN);
        firstMessage(fx, "Ein Ratgeber über Regenwasser im eigenen Haus");
        assertEquals(null, fx.session.editMission(MISSION));
        ConceptTestSupport.makeSubmittable(fx.session);
        return fx;
    }

    /** A session whose user has stated the mission, collected the invented basket and approved the sources. */
    private static Fx sessionWithApprovedSources() throws Exception {
        Fx fx = germanSession();
        assertHandled(fx.session.executeCommand("submit-scope", ""));
        assertEquals("research/running", phase(fx));
        ScriptedBookRun.fillWorkspace(fx.resources.getProjectContext(), false);
        finishSources(fx);
        assertHandled(fx.session.executeCommand("approve", ""));
        assertEquals("outline/running", phase(fx));
        return fx;
    }

    /** Waits until the run is over and has said so in the chat (the outcome is posted after the run is free). */
    private static void awaitEnd(Fx fx) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 60000L;
        while ((fx.session.bookRunRunning() || !lastInfo(fx).startsWith("Buchlauf "))
                && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
        }
        assertFalse("the book run ended", fx.session.bookRunRunning());
        assertTrue("the outcome is in the chat: " + lastInfo(fx), lastInfo(fx).startsWith("Buchlauf "));
    }

    private static String lastInfo(Fx fx) {
        synchronized (fx.host.infos) {
            return fx.host.infos.isEmpty() ? "" : fx.host.infos.get(fx.host.infos.size() - 1);
        }
    }

    /** Waits until the chat holds the message; @return how often it holds it. */
    private static int awaitInfo(Fx fx, String text) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 60000L;
        int count = 0;
        while (count == 0 && System.currentTimeMillis() < deadline) {
            synchronized (fx.host.infos) {
                count = java.util.Collections.frequency(fx.host.infos, text);
            }
            if (count == 0) {
                Thread.sleep(20L);
            }
        }
        return count;
    }

    private static File bookFolder(Fx fx) {
        return new File(fx.resources.getProjectContext().getProjectDirectory(), BookRunJob.FOLDER);
    }

    @Test
    public void theCommandWritesTheBookFromTheWorkspaceAndPostsTheGermanSummaryIntoTheChat() throws Exception {
        Fx fx = sessionWithApprovedSources();
        fx.session.setBookRunModels(ScriptedBookRun.models(ScriptedBookRun.model()));
        int infosBefore = fx.host.infos.size();

        assertEquals("handled: Buchlauf gestartet. Fortschritt und Ergebnis erscheinen im Chat; /stop-book-run "
                + "beendet ihn.", slash(fx, "/start-book-run"));
        awaitEnd(fx);

        File out = bookFolder(fx);
        for (String name : new String[]{"buch.md", "fragen.md", "bericht.txt", "ergebnis.json"}) {
            assertTrue(name, new File(out, name).isFile());
        }
        String book = new String(Files.readAllBytes(new File(out, "buch.md").toPath()), StandardCharsets.UTF_8);
        assertTrue(book, book.startsWith("# " + ScriptedBookRun.TITLE + "\n\nDieses Buch ist aus "));
        assertTrue(book, book.contains("\n\n## Inhalt\n"));
        assertTrue("the open question of the mission is named in the book", book.contains("- "
                + ScriptedBookRun.UNANSWERED));

        String summary = fx.session.bookRunStatus();
        assertTrue(summary, summary.startsWith("Buchlauf abgeschlossen: „" + ScriptedBookRun.TITLE + "“\nBuch: "
                + new File(out, "buch.md").getAbsolutePath() + "\nUmfang: "));
        assertTrue(summary, summary.contains(" zitierte Quellen von 7 im Korb.\nFragen: 6 beantwortet, 0 nur mit "
                + "Hinweisen, 0 offen, 1 mit Nachrecherchebedarf.\nModellaufrufe: "));
        assertTrue(summary, summary.contains(" fehlgeschlagen"));
        assertEquals("the summary is one message in the chat", 1, fx.host.infos.size() - infosBefore);
        assertEquals(summary, fx.host.infos.get(fx.host.infos.size() - 1));
        String bubbles = fx.host.thinking.toString();
        assertTrue("the progress goes into the thought bubble of the job: " + bubbles,
                bubbles.contains("Buchlauf …") && bubbles.contains("Korb: 7 Quellen mit 14 Passagen"));
        assertTrue("the bubble closes with the first line of the summary: " + bubbles, bubbles.contains(
                "Buchlauf abgeschlossen: „" + ScriptedBookRun.TITLE + "“"));
        assertEquals("the run dispatched no phase command", "outline/running", phase(fx));
        assertEquals("rejected: Es läuft kein Buchlauf.", slash(fx, "/stop-book-run"));
    }

    @Test
    public void aSecondStartWhileARunRunsIsRefusedAndTheStopCommandEndsItWithoutABook() throws Exception {
        Fx fx = sessionWithApprovedSources();
        ScriptedBookRun.Gate model = new ScriptedBookRun.Gate();
        fx.session.setBookRunModels(ScriptedBookRun.models(model));

        assertHandled(slash(fx, "/start-book-run"));
        assertTrue("the run is in its first model call", model.awaitCall(30));
        assertTrue(fx.session.bookRunRunning());

        assertEquals("rejected: Es läuft bereits ein Buchlauf (Schritt 1 von 7: Quellensteckbriefe). /stop-book-run "
                + "beendet ihn.", slash(fx, "/start-book-run"));

        String stopped = slash(fx, "/stop-book-run");
        assertTrue(stopped, stopped.startsWith("handled: Der Buchlauf wird gestoppt"));
        awaitEnd(fx);

        assertTrue("the call in flight was aborted", model.wasAborted());
        String outcome = "Buchlauf gestoppt (Schritt 1 von 7: Quellensteckbriefe). Es wurde kein Buch geschrieben; "
                + "ein neuer Lauf beginnt von vorn.";
        assertEquals(outcome, fx.session.bookRunStatus());
        assertEquals("the stop is said in the chat", outcome, fx.host.infos.get(fx.host.infos.size() - 1));
        assertFalse("a stopped run writes nothing", bookFolder(fx).exists());
        assertEquals("rejected: Es läuft kein Buchlauf.", slash(fx, "/stop-book-run"));
    }

    @Test
    public void theRunIsRefusedWhileTheWritingJobOfTheDocumentPhaseRunsAndStartsAfterIt() throws Exception {
        Fx fx = sessionWithApprovedSources();
        fx.session.setBookRunModels(ScriptedBookRun.models(ScriptedBookRun.model()));
        OutlineTestSupport.makeFinishable(fx.session);
        assertHandled(fx.session.executeCommand("finish-outline", ""));
        final CountDownLatch writing = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        fx.session.setSectionWriter(new com.aresstack.askai.research.drafting.SectionWriter() {
            public com.aresstack.askai.research.manuscript.SectionRevision.Builder write(
                    com.aresstack.askai.research.drafting.SectionWriteRequest request, Cancellation cancellation)
                    throws Exception {
                writing.countDown();
                release.await(30, TimeUnit.SECONDS);
                return com.aresstack.askai.research.manuscript.SectionRevision.builder()
                        .text("Scripted text of " + request.getSection().getTitle() + ".")
                        .author(com.aresstack.askai.research.manuscript.SectionRevision.AUTHOR_WRITER)
                        .modelLabel("scripted");
            }
        });
        assertHandled(fx.session.executeCommand("approve", ""));
        assertEquals("approving the outline starts the writing job, as before", "draft/running", phase(fx));
        assertTrue("the old writing job writes", writing.await(30, TimeUnit.SECONDS));
        assertTrue(fx.session.writingRunning());

        assertEquals("rejected: Der Schreibauftrag der Dokumentphase läuft noch. Warte, bis er fertig ist, oder "
                + "stoppe ihn; danach kann der Buchlauf starten.", slash(fx, "/start-book-run"));
        assertFalse(fx.session.bookRunRunning());

        release.countDown();
        awaitWriting(fx);
        assertHandled(slash(fx, "/start-book-run"));
        awaitEnd(fx);
        assertTrue(fx.session.bookRunStatus(), fx.session.bookRunStatus().startsWith("Buchlauf abgeschlossen: "));
        assertTrue(new File(bookFolder(fx), "buch.md").isFile());
        assertEquals("draft/running", phase(fx));
    }

    @Test
    public void theRunIsRefusedUntilTheUserHasApprovedTheSourcesAndOnlyTheSlashCommandStartsIt() throws Exception {
        Fx fx = germanSession();
        fx.session.setBookRunModels(ScriptedBookRun.models(ScriptedBookRun.model()));
        String refusal = "rejected: Die Quellen sind noch nicht freigegeben. Der Buchlauf schreibt aus den "
                + "gesammelten Quellen: Schließe zuerst die Quellenphase ab (/finish-sources) und gib die Quellen "
                + "frei (/approve).";
        assertEquals("in Concept", refusal, slash(fx, "/start-book-run"));

        assertHandled(fx.session.executeCommand("submit-scope", ""));
        ScriptedBookRun.fillWorkspace(fx.resources.getProjectContext(), false);
        assertEquals("research/running", phase(fx));
        assertEquals("while the sources are collected", refusal, slash(fx, "/start-book-run"));

        finishSources(fx);
        assertEquals("research/waiting_approval", phase(fx));
        assertEquals("the approval is the user's: before it nothing is written", refusal,
                slash(fx, "/start-book-run"));
        assertFalse(fx.session.bookRunRunning());
        assertFalse(bookFolder(fx).exists());

        // no phase change starts a run: approving the sources opens Outline and nothing else
        assertHandled(fx.session.executeCommand("approve", ""));
        assertEquals("outline/running", phase(fx));
        assertFalse("the approval of the sources starts no book run", fx.session.bookRunRunning());
        assertEquals("", fx.session.bookRunStatus());
        // ... but the chat says once that the book can be written now, and with which command
        String offer = "Die Quellen sind freigegeben. /start-book-run schreibt jetzt das Buch aus dem Auftrag und "
                + "den freigegebenen Quellen und legt es im Arbeitsbereich unter book-run ab; /stop-book-run beendet "
                + "den Lauf. Von selbst startet er nicht.";
        assertEquals("the offer of the book run after the approval", 1, awaitInfo(fx, offer));

        // the book run is no bot command and no state command: only the typed slash command of the person
        for (String name : new String[]{"start-book-run", "book-run", "stop-book-run"}) {
            String bot = fx.session.executeBotCommand(name, "");
            assertTrue(name + ": " + bot, bot.startsWith("rejected"));
            String structured = fx.session.executeCommand(name, "");
            assertTrue(name + ": " + structured, structured.startsWith("rejected"));
        }
        assertFalse(fx.session.bookRunRunning());

        // reopening Sources puts the run behind the gate again
        assertHandled(fx.session.executeCommand("reopen-sources", ""));
        assertEquals(refusal, slash(fx, "/start-book-run"));
        synchronized (fx.host.infos) {
            assertEquals("reopening the sources offers nothing", 1, java.util.Collections.frequency(fx.host.infos,
                    offer));
        }
        // a second approval is a new decision of the user: the offer is said again
        finishSources(fx);
        assertHandled(fx.session.executeCommand("approve", ""));
        synchronized (fx.host.infos) {
            assertEquals(2, java.util.Collections.frequency(fx.host.infos, offer));
        }
    }

    @Test
    public void aWorkspaceWithoutPassagesEndsTheRunAtOnceWithItsGermanReasonInTheChat() throws Exception {
        Fx fx = germanSession();
        fx.session.setBookRunModels(ScriptedBookRun.models(ScriptedBookRun.model()));
        assertHandled(fx.session.executeCommand("submit-scope", ""));
        finishSources(fx);
        assertHandled(fx.session.executeCommand("approve", ""));

        // the workspace is read on the thread of the run, so the command answers at once and the reason follows
        assertHandled(slash(fx, "/start-book-run"));
        awaitEnd(fx);

        assertTrue(lastInfo(fx), lastInfo(fx).startsWith("Buchlauf abgebrochen, bevor er begann: Der Korb ist leer: "));
        assertEquals(lastInfo(fx), fx.session.bookRunStatus());
        assertFalse(fx.session.bookRunRunning());
        assertFalse(bookFolder(fx).exists());
    }

    @Test
    public void aRunGoesOnFromOutlineToDocumentAndEndsWithoutABookWhenTheSourcesAreReopened() throws Exception {
        Fx fx = sessionWithApprovedSources();
        ScriptedBookRun.Gate model = new ScriptedBookRun.Gate();
        fx.session.setBookRunModels(ScriptedBookRun.models(model));
        assertHandled(slash(fx, "/start-book-run"));
        assertTrue("the run is in its first model call", model.awaitCall(30));

        // Outline to Document is the way of the workflow: the run in flight goes on
        OutlineTestSupport.makeFinishable(fx.session);
        assertHandled(fx.session.executeCommand("finish-outline", ""));
        fx.session.setSectionWriter(new com.aresstack.askai.research.drafting.SectionWriter() {
            public com.aresstack.askai.research.manuscript.SectionRevision.Builder write(
                    com.aresstack.askai.research.drafting.SectionWriteRequest request, Cancellation cancellation) {
                return com.aresstack.askai.research.manuscript.SectionRevision.builder()
                        .text("Scripted text of " + request.getSection().getTitle() + ".")
                        .author(com.aresstack.askai.research.manuscript.SectionRevision.AUTHOR_WRITER)
                        .modelLabel("scripted");
            }
        });
        assertHandled(fx.session.executeCommand("approve", ""));
        assertEquals("draft/running", phase(fx));
        assertTrue("the book run belongs to no phase", fx.session.bookRunRunning());
        assertFalse(model.wasAborted());

        // the approval of the outline would have started the old writing job: beside a book run it does not start,
        // and the chat says why
        String refusal = "Der Buchlauf läuft noch. Der Schreibauftrag der Dokumentphase startet nicht, solange er "
                + "läuft: Warte, bis der Buchlauf fertig ist, oder beende ihn mit /stop-book-run; danach schreibt die "
                + "Schaltfläche „Write remaining sections“ auf dem Reiter „Document“ die Abschnitte.";
        // the refusal names controls the user has: every slash command in it is one the chat knows, and it does not
        // send the user to "write-sections", which is a command of the bot and no slash command
        java.util.List<String> slashCommands = java.util.Arrays.asList(ResearchChatCommands.names().split(", "));
        java.util.regex.Matcher named = java.util.regex.Pattern.compile("/[a-z][a-z-]+").matcher(refusal);
        while (named.find()) {
            assertTrue(named.group(), slashCommands.contains(named.group()));
        }
        assertFalse(slashCommands.contains("/write-sections"));
        assertFalse(refusal, refusal.contains("write-sections"));
        assertFalse("the old writing job did not start", fx.session.writingRunning());
        assertEquals("it never ran: there is no outcome of a writing job", "", fx.session.writingStatus());
        assertEquals("the refusal is one message in the chat", 1, awaitInfo(fx, refusal));
        // every other start of the old writing job is refused the same way while the run runs
        assertEquals("rejected: " + refusal, fx.session.executeCommand("write-sections", ""));
        assertEquals("rejected: " + refusal, fx.session.executeCommand("rewrite-stale", ""));
        assertEquals(refusal, fx.session.rewriteSection("any", ""));
        assertFalse(fx.session.writingRunning());
        assertTrue("the refusals leave the book run alone", fx.session.bookRunRunning());

        // back to Sources: the approval the run was started under is withdrawn, the run ends and writes nothing
        assertHandled(fx.session.executeCommand("reopen-sources", ""));
        // the run ends on its own thread while the transition goes on: its outcome and the line of the new phase
        // reach the chat in either order, so the outcome is looked for in the chat, not at its end
        String stopped = "Buchlauf gestoppt (Schritt 1 von 7: Quellensteckbriefe). Konzept oder Quellen wurden wieder "
                + "geöffnet, die Freigabe der Quellen gilt nicht mehr. Es wurde kein Buch geschrieben; ein neuer "
                + "Lauf beginnt von vorn.";
        assertEquals("the reason is said in the chat, once", 1, awaitInfo(fx, stopped));
        long deadline = System.currentTimeMillis() + 60000L;
        while (fx.session.bookRunRunning() && System.currentTimeMillis() < deadline) {
            Thread.sleep(20L);
        }
        assertFalse("the book run ended", fx.session.bookRunRunning());

        assertTrue("the call in flight was aborted", model.wasAborted());
        assertEquals(stopped, fx.session.bookRunStatus());
        assertFalse(bookFolder(fx).exists());
    }

    private static String report(Fx fx) throws Exception {
        return new String(Files.readAllBytes(new File(bookFolder(fx), "bericht.txt").toPath()), StandardCharsets.UTF_8);
    }

    private static boolean keptByTheLastRun(Fx fx) throws Exception {
        return JsonParser.parseString(new String(Files.readAllBytes(new File(bookFolder(fx), "ergebnis.json")
                .toPath()), StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonObject("lauf")
                .get("gliederungAusLetztemLauf").getAsBoolean();
    }

    @Test
    public void aSecondRunOfTheUnchangedMissionKeepsTheOutlineSaysSoInTheSummaryAndNeuDraftsItAnew() throws Exception {
        Fx fx = sessionWithApprovedSources();
        fx.session.setBookRunModels(ScriptedBookRun.models(ScriptedBookRun.model()));
        String started = "handled: Buchlauf gestartet. Fortschritt und Ergebnis erscheinen im Chat; /stop-book-run "
                + "beendet ihn.";
        assertEquals(started, slash(fx, "/start-book-run"));
        awaitEnd(fx);
        assertFalse("the first run drafts", keptByTheLastRun(fx));

        assertEquals("an argument the command does not know starts nothing", "rejected: Unbekannte Angabe „bitte "
                + "schnell“. /start-book-run nimmt bei unverändertem Auftrag und Weidezaun Gliederung und Fragen des "
                + "letzten Buchlaufs; „/start-book-run neu“ entwirft sie neu aus dem Auftrag.",
                slash(fx, "/start-book-run bitte schnell"));
        assertFalse(fx.session.bookRunRunning());

        String kept = "Gliederung und Fragen aus dem letzten Lauf übernommen (Auftrag und Weidezaun unverändert, "
                + "dieselben Nummern); „/start-book-run neu“ entwirft sie neu.";
        assertFalse(lastInfo(fx), lastInfo(fx).contains(kept));

        assertEquals(started, slash(fx, "/start-book-run"));
        awaitEnd(fx);
        assertTrue("the summary in the chat says the run kept outline and questions: " + lastInfo(fx),
                lastInfo(fx).contains(".\n" + kept + "\nModellaufrufe: "));
        assertTrue(keptByTheLastRun(fx));
        assertTrue(report(fx), report(fx).contains("Gliederung und Fragen aus Auftrag und Weidezaun, übernommen aus "
                + "dem letzten Lauf mit unverändertem Auftrag und Weidezaun)"));

        assertEquals(started, slash(fx, "/start-book-run Neu"));
        awaitEnd(fx);
        assertFalse("the user asked for a new outline: " + lastInfo(fx), lastInfo(fx).contains(kept));
        assertFalse(keptByTheLastRun(fx));
        assertFalse(report(fx), report(fx).contains("übernommen aus dem letzten Lauf"));
        assertEquals("no run dispatched a phase command", "outline/running", phase(fx));
    }

    @Test
    public void bothCommandsAreSlashCommandsWithAGermanDescription() {
        String start = null;
        String stop = null;
        for (ChatCommandContribution command : ResearchChatCommands.all()) {
            if ("start-book-run".equals(command.getDescriptor().getName())) {
                start = command.getDescriptor().getDescription();
            } else if ("stop-book-run".equals(command.getDescriptor().getName())) {
                stop = command.getDescriptor().getDescription();
            }
        }
        assertTrue(String.valueOf(start), start != null && start.startsWith("Buchlauf starten: "));
        assertTrue(String.valueOf(stop), stop != null && stop.startsWith("Buchlauf stoppen: "));
        assertTrue(ResearchChatCommands.names().contains("/start-book-run, /stop-book-run"));
    }
}
