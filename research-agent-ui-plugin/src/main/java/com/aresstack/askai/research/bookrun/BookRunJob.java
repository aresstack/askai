package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.agent.model.port.ModelPort;
import com.aresstack.askai.agent.model.port.ModelSlot;
import com.aresstack.askai.agent.model.port.resource.ModelCapacity;
import com.aresstack.askai.agent.model.port.resource.ResourceSnapshot;
import com.aresstack.askai.agent.model.port.resource.SlotBinding;
import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.inference.ResearchModelSlots;
import com.aresstack.askai.research.runtime.sourcerating.SourceRater;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.PortMainModelChat;
import com.aresstack.askai.research.sentencecheck.SentenceCheck;
import com.aresstack.askai.research.store.ResearchProjectContext;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The book run of the app: one {@link BookRun} at a time on one background thread, fed from the workspace of a
 * session ({@link WorkspaceBasket}) and led by the mission ({@link BookRun.Settings#withMissionLed}, one call of the
 * evidence check per question). The session only delegates: it gives the project, the language and the models, hears
 * the progress as short German lines and the outcome as a German text, and stops the run.
 * <p>
 * A finished run writes into the folder {@value #FOLDER} of the workspace: {@code buch.md}
 * ({@link BookRunExport#markdown}), {@code fragen.md} (every question with where it is answered or why it stays
 * open), {@code bericht.txt} (the mission report) and {@code ergebnis.json} (the figures). A run that is stopped or
 * fails writes nothing and says so; an exception never leaves the thread unreported.
 * <p>
 * The book of an earlier run is never lost to a run that gave none: a run that wrote no section is a failed run, it
 * leaves the four files alone and puts its reports (no book) into the folder {@value #WITHOUT_BOOK} below. The four
 * files of a run with a book are all built first, written beside their targets and only then moved over them, the
 * book first. When the folder cannot be written (a file open in another program, a full disk) the finished run is not
 * thrown away: it goes whole into a folder {@value #FOLDER}{@code -<time>} beside it and the outcome says where, and
 * which files of the usual folder were already replaced.
 * <p>
 * Stopping: the run asks between its steps, between two sections and between the chunks of an embedding step
 * ({@link BookRun#watch}). So that it gets there fast, the models of a stopped run answer every further call at once
 * as failed and the calls in flight are aborted ({@link MainModelChat#cancelInFlight()}).
 */
public final class BookRunJob {

    /** The folder of the workspace the book and its reports go to. */
    public static final String FOLDER = "book-run";
    /** The folder below {@link #FOLDER} for the reports of a run that wrote no section and so gave no book. */
    public static final String WITHOUT_BOOK = "ohne-buch";
    /** The book of a run in its folder. */
    static final String BOOK = "buch.md";
    private static final String QUESTIONS = "fragen.md";
    private static final String REPORT = "bericht.txt";
    private static final String FIGURES = "ergebnis.json";
    /** The reports beside the book, as the summary names them. */
    private static final String REPORTS = QUESTIONS + " (alle Fragen mit Stand und Grund), " + REPORT
            + " (Auftragsbericht), " + FIGURES + " (Kennzahlen).";
    /** The time in the name of the folder a run goes to when {@link #FOLDER} cannot be written. */
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /** The time limit of one model call: the one the stock runs of the book run were made with. */
    public static final Duration CALL_TIMEOUT = Duration.ofSeconds(900);
    /** The calls of the evidence check per question: what is fast enough on one local model. */
    static final int EVIDENCE_CALLS = 1;
    /** The most calls at once the components of the run take ({@link PlanSectionWriter.Options}). */
    static final int MAX_CAPACITY = 16;
    /** Below this a context cannot size a bundle; the components then keep their own default. */
    static final int MIN_CONTEXT_TOKENS = 1024;
    /** The steps of a run led by the mission, in order, with the name the user reads. */
    private static final Map<String, String> STEPS = new LinkedHashMap<String, String>();

    static {
        STEPS.put("quellensteckbriefe", "Quellensteckbriefe");
        STEPS.put("einbettung", "Einbettung der Passagen");
        STEPS.put("gliederung", "Gliederung und Fragen aus dem Auftrag");
        STEPS.put("fragenpruefung", "Prüfung der Fragen am Weidezaun");
        STEPS.put("belegpruefung", "Belegprüfung");
        STEPS.put("abschnittsplan", "Abschnittsplan");
        STEPS.put("schreiben", "Schreiben und Satzprüfung");
    }

    /** The models of a run, as the host gives them. */
    public static final class Models {
        private final MainModelChat research;
        private final MainModelChat writer;
        private final MainModelChat check;
        private final EmbeddingPort embeddings;
        private final int capacity;
        private final int contextTokens;

        /**
         * @param research      the model of source profiles, outline, question check and evidence check
         * @param writer        the model of the writer
         * @param check         the model of the sentence check; {@code null} takes the research model
         * @param embeddings    the embedding model of the passages and questions
         * @param capacity      the concurrent calls the research model takes (at least 1 is used)
         * @param contextTokens the context of the research model in tokens, which sizes the bundles; 0 = unknown,
         *                      the components keep their default
         */
        public Models(MainModelChat research, MainModelChat writer, MainModelChat check, EmbeddingPort embeddings,
                      int capacity, int contextTokens) {
            this.research = research;
            this.writer = writer;
            this.check = check == null ? research : check;
            this.embeddings = embeddings;
            this.capacity = Math.max(1, Math.min(MAX_CAPACITY, capacity));
            this.contextTokens = contextTokens;
        }

        /**
         * The models of the host's model port: the slot of the evidence judge under Sources for the research side,
         * the writer slot under Document for the writing, the slot of the sentence check for the check; capacity and
         * context as the port reports them for the model behind the research slot.
         *
         * @return {@code null} without a port or an embedding model
         */
        public static Models onPort(ModelPort port, EmbeddingPort embeddings) {
            if (port == null || embeddings == null) {
                return null;
            }
            PortMainModelChat research = PortMainModelChat.forRole(port, EvidenceBundleJudge.ROLE, CALL_TIMEOUT);
            int capacity = 1;
            int context = 0;
            try {
                ResourceSnapshot snapshot = port.resources();
                SlotBinding binding = snapshot == null ? null : resolved(snapshot, research.getSlot());
                if (binding != null) {
                    context = binding.getContextTokens();
                    ModelCapacity reported = snapshot.capacityOf(binding.getSlot()).orElse(null);
                    capacity = reported == null ? 1 : reported.getMaxConcurrentCalls();
                }
            } catch (RuntimeException unavailable) {
                capacity = 1;
                context = 0;
            }
            return new Models(research, PortMainModelChat.forRole(port, PlanSectionWriter.REWRITE_ROLE, CALL_TIMEOUT),
                    PortMainModelChat.forRole(port, SentenceCheck.ROLE, CALL_TIMEOUT), embeddings, capacity,
                    context);
        }

        /**
         * The binding the platform resolves a slot to: its own, else that of the nearest parent (the last
         * {@code .segment} stripped), else that of {@code default}; the port's view lists only the slots the user
         * sees, not every role's sub-slot. {@code null} when none of them is bound.
         */
        static SlotBinding resolved(ResourceSnapshot snapshot, ModelSlot slot) {
            String name = slot.getName();
            while (true) {
                SlotBinding binding;
                try {
                    binding = snapshot.bindingOf(ModelSlot.of(name)).orElse(null);
                } catch (IllegalArgumentException invalid) {
                    binding = null;
                }
                if (binding != null) {
                    return binding;
                }
                int dot = name.lastIndexOf('.');
                if (dot < 0) {
                    return snapshot.bindingOf(ResearchModelSlots.DEFAULT).orElse(null);
                }
                name = name.substring(0, dot);
            }
        }

        public int getCapacity() {
            return capacity;
        }

        public int getContextTokens() {
            return contextTokens;
        }
    }

    /** What the host hears of a run, on the thread of the run. */
    public interface Listener {
        /** One short German line: a step began or ended, a section is being written. */
        void progress(String line);

        /** The run is over; called exactly once per started run. */
        void finished(Outcome outcome);
    }

    /** How a run ended, with the German text for the user. */
    public static final class Outcome {
        public enum Kind { FERTIG, GESTOPPT, FEHLGESCHLAGEN }

        private final Kind kind;
        private final String text;
        private final File book;

        Outcome(Kind kind, String text, File book) {
            this.kind = kind;
            this.text = text;
            this.book = book;
        }

        public Kind getKind() {
            return kind;
        }

        /** The summary of a finished run, or why the run gave no book; German. */
        public String getText() {
            return text;
        }

        /** {@code buch.md} of a finished run, else {@code null}. */
        public File getBook() {
            return book;
        }
    }

    /** The run in flight. */
    private static final class Run {
        final Guarded research;
        final Guarded writer;
        final Guarded check;
        volatile boolean stopped;
        /** Why the run was stopped when it was not the user's stop command; a German sentence or {@code ""}. */
        volatile String stopReason = "";
        volatile String position = "Korb wird gelesen";

        Run(Models models) {
            this.research = new Guarded(models.research, this);
            this.writer = models.writer == models.research ? research : new Guarded(models.writer, this);
            this.check = models.check == models.research ? research
                    : models.check == models.writer ? writer : new Guarded(models.check, this);
        }
    }

    private final Clock clock;
    private final Consumer<String> log;
    private final BookRun.Pause pause;
    private Run current;
    private volatile String lastOutcome = "";

    /**
     * @param clock the clock of the runs; {@code null} for the system's
     * @param log   receives the technical lines of the runs (counts, never source text); {@code null} for none
     */
    public BookRunJob(Clock clock, Consumer<String> log) {
        this(clock, log, null);
    }

    /** @param pause the wait between two attempts of an embedding call ({@link BookRun.Pause}); {@code null} sleeps */
    BookRunJob(Clock clock, Consumer<String> log, BookRun.Pause pause) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.log = log == null ? line -> {
        } : log;
        this.pause = pause;
    }

    /**
     * Starts a run on the workspace of a session. Only what costs nothing is checked here, on the caller's thread
     * (for a typed command the UI thread): a run in flight and the models. The workspace is read on the thread of the
     * run, since that loads every capture of the knowledge store; a workspace that cannot feed a run ends the run at
     * once with its German reason as the outcome.
     *
     * @param project  the session's project
     * @param language the working language of the session; {@code null} or blank takes the language of the passages
     * @param models   the models of the run
     * @param listener hears progress and outcome
     * @return {@code null} when the run started, else the German reason why it did not
     */
    public synchronized String start(final ResearchProjectContext project, final String language, Models models,
                                     final Listener listener) {
        String running = runningRefusal();
        if (running != null) {
            return running;
        }
        if (models == null || models.research == null || models.writer == null || models.embeddings == null) {
            return "Für den Buchlauf fehlt ein Modell: Er braucht ein Sprachmodell für Recherche und Schreiben und "
                    + "ein Einbettungsmodell. Richte beide in den Einstellungen ein.";
        }
        if (listener == null) {
            throw new IllegalArgumentException("a book run needs a listener");
        }
        final Run run = new Run(models);
        final Models used = models;
        current = run;
        Thread thread = new Thread(new Runnable() {
            public void run() {
                work(run, project, language, used, listener);
            }
        }, "research-book-run");
        thread.setDaemon(true);
        thread.start();
        return null;
    }

    /**
     * Stops the run in flight: it ends before its next step, section or chunk of an embedding step, the calls in
     * flight are aborted and further calls fail at once.
     *
     * @return whether a run was running
     */
    public boolean stop() {
        return stop("");
    }

    /**
     * Stops the run in flight for a reason of the host, which the outcome of the run then names.
     *
     * @param reason a German sentence for the user ("Die Freigabe der Quellen wurde zurückgenommen."); {@code null}
     *               or {@code ""} for the user's own stop
     * @return whether a run was running
     */
    public boolean stop(String reason) {
        Run run;
        synchronized (this) {
            run = current;
        }
        if (run == null) {
            return false;
        }
        if (!run.stopped && reason != null && !reason.trim().isEmpty()) {
            run.stopReason = reason.trim();
        }
        run.stopped = true;
        for (Guarded chat : new LinkedHashSet<Guarded>(Arrays.asList(run.research, run.writer, run.check))) {
            try {
                chat.cancelInFlight();
            } catch (RuntimeException failed) {
                log.accept("book run: aborting the calls in flight failed: " + failed);
            }
        }
        return true;
    }

    /** Why no second run starts while one runs (German), or {@code null} when none runs. */
    public synchronized String runningRefusal() {
        return current == null ? null
                : "Es läuft bereits ein Buchlauf (" + current.position + "). /stop-book-run beendet ihn.";
    }

    public synchronized boolean isRunning() {
        return current != null;
    }

    /** Where the run in flight stands, or how the last one ended; German, {@code ""} before any run. */
    public String status() {
        Run run;
        synchronized (this) {
            run = current;
        }
        return run == null ? lastOutcome : "Buchlauf läuft: " + run.position;
    }

    // ------------------------------------------------------------------------------------------------- the run

    private void work(final Run run, ResearchProjectContext project, String language, Models models,
                      final Listener listener) {
        Outcome outcome = null;
        try {
            WorkspaceBasket basket = WorkspaceBasket.read(project, language);
            File folder = new File(project.getProjectDirectory(), FOLDER);
            int sources = basket.getBasket().getSources().size();
            int without = basket.getSourcesWithoutPassages().size();
            say(listener, "Korb: " + count(sources, "Quelle", "Quellen") + " mit "
                    + count(basket.getPassageCount(), "Passage", "Passagen")
                    + (without == 0 ? "" : " (" + count(without, "weitere Quelle", "weitere Quellen")
                    + " ohne Passagen " + (without == 1 ? "bleibt" : "bleiben") + " außen vor)")
                    + (basket.getTargetWords() > 0 ? ", Zielumfang " + basket.getTargetWords() + " Wörter"
                    : ", kein Umfang vorgegeben") + ".");
            BookRun.Settings settings = settings(basket, models);
            BookRun bookRun = new BookRun(run.research, run.writer, run.check, models.embeddings, settings, clock,
                    log, pause).watch(new BookRun.Listener() {
                public void stepStarted(String step) {
                    run.position = position(step);
                    say(listener, run.position + " …");
                }

                public void stepFinished(BookRun.Step step) {
                    say(listener, done(step));
                }

                public void sectionStarted(int number, int total, String title) {
                    run.position = "Abschnitt " + number + " von " + total + ": „" + title + "“";
                    say(listener, run.position);
                }
            }, () -> run.stopped);
            BookRun.Result result = bookRun.run(basket.getFence(), basket.getBasket(), basket.getReader());
            // a stop that came after the last section still holds: a stopped run writes nothing
            outcome = run.stopped ? stopped(run) : store(report(result, basket, settings, models), folder);
        } catch (WorkspaceBasket.NotReadyException notReady) {
            outcome = new Outcome(Outcome.Kind.FEHLGESCHLAGEN, "Buchlauf abgebrochen, bevor er begann: "
                    + notReady.getMessage(), null);
        } catch (BookRun.Cancelled cancelled) {
            outcome = stopped(run);
        } catch (BookRun.StepFailure failed) {
            outcome = run.stopped ? stopped(run) : new Outcome(Outcome.Kind.FEHLGESCHLAGEN, "Buchlauf abgebrochen. "
                    + failed.getMessage() + " Es wurde kein Buch geschrieben.", null);
        } catch (IOException | RuntimeException failed) {
            log.accept("book run: failed: " + failed);
            outcome = run.stopped ? stopped(run)
                    : new Outcome(Outcome.Kind.FEHLGESCHLAGEN, "Buchlauf fehlgeschlagen (" + run.position + "): "
                    + (failed.getMessage() == null || failed.getMessage().trim().isEmpty()
                    ? failed.getClass().getSimpleName() : failed.getMessage().trim())
                    + " Es wurde kein Buch geschrieben.", null);
        } finally {
            if (outcome == null) {
                // an Error goes on to the thread's handler; the user still hears that the run is over
                outcome = new Outcome(Outcome.Kind.FEHLGESCHLAGEN, "Buchlauf fehlgeschlagen (" + run.position
                        + "): interner Fehler. Es wurde kein Buch geschrieben.", null);
            }
            lastOutcome = outcome.getText();
            synchronized (this) {
                current = null;
            }
            try {
                listener.finished(outcome);
            } catch (RuntimeException failed) {
                log.accept("book run: the listener failed at the end: " + failed);
            }
        }
    }

    /** The outcome of a stopped run: where it stood and, when the host gave one, why it was stopped. */
    private static Outcome stopped(Run run) {
        return new Outcome(Outcome.Kind.GESTOPPT, "Buchlauf gestoppt (" + run.position + ")."
                + (run.stopReason.isEmpty() ? "" : " " + run.stopReason)
                + " Es wurde kein Buch geschrieben; ein neuer Lauf beginnt von vorn.", null);
    }

    /**
     * The settings of the app's run: led by the mission, one call of the evidence check per question, the capacity
     * and the context of the research model, the length the workspace states. Top-ups of short sections are off, as in
     * the stock runs the mode was measured with.
     */
    static BookRun.Settings settings(WorkspaceBasket basket, Models models) {
        StockQuestions.Options questions = StockQuestions.Options.defaults();
        EvidenceBundleJudge.Options judge = EvidenceBundleJudge.Options.defaults();
        if (models.contextTokens >= MIN_CONTEXT_TOKENS) {
            questions = questions.withContextTokens(models.contextTokens);
            judge = judge.withContextTokens(models.contextTokens);
        }
        return new BookRun.Settings(basket.getLanguage(), basket.getTargetWords(), 0, models.capacity,
                SourceRater.Options.defaults(), questions, judge,
                PlanSectionWriter.Options.defaults().withLanguage(basket.getLanguage()).withTopUp(false))
                .withMissionLed(true).withEvidenceCalls(EVIDENCE_CALLS);
    }

    private void say(Listener listener, String line) {
        try {
            listener.progress(line);
        } catch (RuntimeException failed) {
            log.accept("book run: the listener failed on a progress line: " + failed);
        }
    }

    /** "Schritt 3 von 7: Gliederung und Fragen aus dem Auftrag"; a step the list does not know by its own name. */
    static String position(String step) {
        int number = 0;
        int index = 0;
        for (String name : STEPS.keySet()) {
            index++;
            if (name.equals(step)) {
                number = index;
            }
        }
        return number == 0 ? "Schritt „" + step + "“" : "Schritt " + number + " von " + STEPS.size() + ": "
                + STEPS.get(step);
    }

    /**
     * What a step came to in one line: its model calls and the failed ones among them, the failed attempts to embed,
     * the work left without a result, the time.
     */
    static String done(BookRun.Step step) {
        StringBuilder line = new StringBuilder(position(step.getName()).replaceFirst(":", " fertig:"));
        line.append(" (").append(step.getCalls() == 0 ? "ohne Modellaufruf"
                : count(step.getCalls(), "Modellaufruf", "Modellaufrufe"));
        if (step.getFailures() > 0) {
            line.append(", ").append(step.getFailures()).append(" fehlgeschlagen");
        }
        if (step.getEmbeddingFailures() > 0) {
            // not among the model calls: said apart, so that "fehlgeschlagen" never exceeds the calls it follows
            line.append(", Einbettung: ").append(step.getEmbeddingFailures()).append(" von ")
                    .append(count(step.getEmbeddingAttempts(), "Versuch", "Versuchen")).append(" fehlgeschlagen");
        }
        if (step.getFailedTasks() > 0) {
            line.append(", ").append(step.getFailedTasks()).append(" von ").append(step.getTasks())
                    .append(" ohne Ergebnis");
        }
        return line.append(", ").append(duration(step.getMillis())).append(')').toString();
    }

    private static String duration(long millis) {
        long seconds = Math.max(0, millis / 1000);
        return seconds < 120 ? seconds + " s" : (seconds / 60) + " min";
    }

    private static String count(int number, String one, String many) {
        return number + " " + (number == 1 ? one : many);
    }

    /**
     * The sentences taken out as repeats, for the report; {@code ""} when none was. A sentence stands without its
     * markers: they are the numbers of its section, which mean other sources than the same numbers in the book.
     */
    static String duplicatesReport(List<BookDuplicates.Dropped> duplicates) {
        if (duplicates.isEmpty()) {
            return "";
        }
        StringBuilder report = new StringBuilder("\nDoppelte Aussagen\n- ").append(count(duplicates.size(), "Satz",
                "Sätze")).append(" entfernt, weil ein früherer Satz dasselbe aus derselben Passage sagt:\n");
        for (BookDuplicates.Dropped dropped : duplicates) {
            String sentence = dropped.getSentence().replaceAll("\\s*\\[\\d{1,3}(?:\\s*[,;]\\s*\\d{1,3})*\\]", "");
            report.append("- ").append('„').append(dropped.getSectionTitle()).append("“: ").append(sentence)
                    .append(" (steht in „").append(dropped.getKeptSectionTitle()).append("“)\n");
        }
        return report.toString();
    }

    // ------------------------------------------------------------------------------------------------- the files

    /** The files of a finished run by name, the book first, and what the summary says of it; nothing is written yet. */
    private static final class Report {
        final Map<String, String> files = new LinkedHashMap<String, String>();
        String title = "";
        /** The sections with text. */
        int written;
        /** The lines of the summary on length, questions and calls. */
        String figures = "";
    }

    /** A folder that could not be written, with the files of the run that were already moved into place. */
    private static final class StoreFailure extends IOException {
        private static final long serialVersionUID = 1L;
        final List<String> replaced;

        StoreFailure(Exception cause, List<String> replaced) {
            super(cause);
            this.replaced = replaced;
        }

        /** The cause as the user reads it: its kind and its message (of a file error often only the path). */
        String reason() {
            Throwable cause = getCause();
            String message = cause.getMessage() == null ? "" : cause.getMessage().trim();
            return cause.getClass().getSimpleName() + (message.isEmpty() ? "" : ": " + message);
        }
    }

    /**
     * Puts a finished run on disk and says in German what it came to. A run without a written section is no book:
     * the files of an earlier run stay as they are and only the reports go to {@value #WITHOUT_BOOK}. A folder that
     * cannot be written does not cost the run: it goes to a folder of its own beside it.
     */
    private Outcome store(Report report, File folder) {
        if (report.written == 0) {
            File aside = new File(folder, WITHOUT_BOOK);
            Map<String, String> reports = new LinkedHashMap<String, String>(report.files);
            reports.remove(BOOK);
            String where;
            try {
                put(aside, reports);
                where = "Berichte dieses Laufs in " + aside.getAbsolutePath() + ": " + REPORTS;
            } catch (StoreFailure failed) {
                log.accept("book run: the reports of a run without a book were not written: " + failed.getCause());
                where = "Die Berichte dieses Laufs konnten nicht gespeichert werden (" + failed.reason() + ").";
            }
            return new Outcome(Outcome.Kind.FEHLGESCHLAGEN, "Buchlauf beendet, aber es wurde kein Abschnitt "
                    + "geschrieben: Es gibt kein Buch."
                    + (new File(folder, BOOK).isFile() ? " Das Buch eines früheren Laufs in "
                    + folder.getAbsolutePath() + " bleibt unverändert." : "")
                    + "\n" + report.figures + "\n" + where, null);
        }
        String head = "Buchlauf abgeschlossen: „" + report.title + "“\n";
        String tail = "\n" + report.figures + "\nDaneben im selben Ordner: " + REPORTS;
        try {
            put(folder, report.files);
            File book = new File(folder, BOOK);
            return new Outcome(Outcome.Kind.FERTIG, head + "Buch: " + book.getAbsolutePath() + tail, book);
        } catch (StoreFailure first) {
            log.accept("book run: " + folder + " could not be written: " + first.getCause());
            String why = "Der Ordner " + folder.getAbsolutePath() + " konnte nicht "
                    + (first.replaced.isEmpty() ? "geschrieben werden (" + first.reason()
                    + "); was dort liegt, ist unverändert."
                    : "vollständig geschrieben werden (" + first.reason() + "); von diesem Lauf liegt dort nur "
                    + String.join(", ", first.replaced) + ", der Rest stammt von einem früheren Lauf.");
            File fallback = new File(folder.getAbsoluteFile().getParentFile(), FOLDER + "-"
                    + STAMP.withZone(ZoneId.systemDefault()).format(clock.instant()));
            try {
                put(fallback, report.files);
                File book = new File(fallback, BOOK);
                return new Outcome(Outcome.Kind.FERTIG, head + "Buch: " + book.getAbsolutePath() + "\n" + why
                        + " Das vollständige Ergebnis dieses Laufs liegt deshalb in " + fallback.getAbsolutePath()
                        + "." + tail, book);
            } catch (StoreFailure second) {
                log.accept("book run: " + fallback + " could not be written either: " + second.getCause());
                return new Outcome(Outcome.Kind.FEHLGESCHLAGEN, "Buchlauf durchgelaufen, aber das Ergebnis konnte "
                        + "nicht gespeichert werden. " + why + " Auch der Ersatzordner " + fallback.getAbsolutePath()
                        + " ließ sich nicht schreiben (" + second.reason() + ").\n" + report.figures,
                        first.replaced.contains(BOOK) ? new File(folder, BOOK) : null);
            }
        }
    }

    /**
     * Writes the files of a run into a folder, all or (as far as the file system allows) none: every text goes to a
     * file beside its target first, so a full disk or a folder that is none is met before anything is replaced; then
     * each is moved over its target in the given order.
     *
     * @throws StoreFailure with the files already in place when the folder or a file could not be written
     */
    private static void put(File folder, Map<String, String> files) throws StoreFailure {
        List<String> replaced = new ArrayList<String>();
        Map<String, File> staged = new LinkedHashMap<String, File>();
        try {
            Files.createDirectories(folder.toPath());
            for (Map.Entry<String, String> file : files.entrySet()) {
                File beside = new File(folder, file.getKey() + ".tmp");
                staged.put(file.getKey(), beside);
                Files.write(beside.toPath(), file.getValue().getBytes(StandardCharsets.UTF_8));
            }
            for (Map.Entry<String, File> file : staged.entrySet()) {
                File target = new File(folder, file.getKey());
                try {
                    Files.move(file.getValue().toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE,
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException atomicUnsupported) {
                    Files.move(file.getValue().toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                replaced.add(file.getKey());
            }
        } catch (IOException | RuntimeException failed) {
            for (File beside : staged.values()) {
                beside.delete(); // what was not moved into place is not left lying beside the files
            }
            throw new StoreFailure(failed, replaced);
        }
    }

    /** The book and its reports as texts and the lines of the summary; nothing is written here. */
    private static Report report(BookRun.Result result, WorkspaceBasket basket, BookRun.Settings settings,
                                 Models models) {
        Report out = new Report();
        String title = basket.getTitle().isEmpty() ? result.getOpening().getTitle() : basket.getTitle();
        if (title.isEmpty()) {
            title = "Buch";
        }

        int words = 0;
        int written = 0;
        Set<String> cited = new LinkedHashSet<String>();
        for (WrittenSection section : result.getSections()) {
            if (!section.isOk() || section.getText().trim().isEmpty()) {
                continue;
            }
            written++;
            words += section.getWords();
            for (WrittenSection.Citation citation : section.getCitations().values()) {
                if (citation.getSourceId() != null && !citation.getSourceId().isEmpty()) {
                    cited.add(citation.getSourceId());
                }
            }
        }
        Map<BookRun.QuestionLine.State, Integer> states = new LinkedHashMap<BookRun.QuestionLine.State, Integer>();
        for (BookRun.QuestionLine.State state : BookRun.QuestionLine.State.values()) {
            states.put(state, 0);
        }
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            states.put(line.getState(), states.get(line.getState()) + 1);
        }
        long calls = 0;
        long failedCalls = 0;
        long failedTasks = 0;
        long embeddingAttempts = 0;
        long embeddingFailures = 0;
        long tokens = 0;
        long millis = 0;
        JsonArray steps = new JsonArray();
        List<String> withoutResult = new ArrayList<String>();
        for (BookRun.Step step : result.getSteps()) {
            if (step.getFailedTasks() > 0) {
                withoutResult.add((STEPS.containsKey(step.getName()) ? STEPS.get(step.getName()) : step.getName())
                        + " " + step.getFailedTasks() + " von " + step.getTasks());
            }
            JsonObject s = new JsonObject();
            s.addProperty("schritt", step.getName());
            s.addProperty("aufrufe", step.getCalls());
            s.addProperty("fehlgeschlagen", step.getFailures());
            s.addProperty("einbettungsVersuche", step.getEmbeddingAttempts());
            s.addProperty("einbettungFehlgeschlagen", step.getEmbeddingFailures());
            s.addProperty("arbeit", step.getTasks());
            s.addProperty("arbeitOhneErgebnis", step.getFailedTasks());
            s.addProperty("promptTokens", step.getPromptTokens());
            s.addProperty("antwortTokens", step.getAnswerTokens());
            s.addProperty("sekunden", step.getMillis() / 1000.0);
            steps.add(s);
            calls += step.getCalls();
            failedCalls += step.getFailures();
            embeddingAttempts += step.getEmbeddingAttempts();
            embeddingFailures += step.getEmbeddingFailures();
            failedTasks += step.getFailedTasks();
            tokens += step.getPromptTokens() + step.getAnswerTokens();
            millis += step.getMillis();
        }

        // buch.md: the book as a reader gets it
        out.files.put(BOOK, BookRunExport.markdown(basket.getTitle(), result, basket.getBasket(),
                basket.getLanguage()));

        // fragen.md: every question with where it is answered or why it stays open
        StringBuilder questions = new StringBuilder("# Fragen des Buchs: ").append(title).append("\n\n");
        questions.append(count(result.getQuestionLines().size(), "Frage", "Fragen")).append(" aus dem Auftrag: ")
                .append(coverage(states)).append(".\n\n");
        for (BookRun.QuestionLine.State state : BookRun.QuestionLine.State.values()) {
            if (states.get(state) == 0) {
                continue;
            }
            questions.append("## ").append(heading(state)).append("\n\n");
            for (BookRun.QuestionLine line : result.getQuestionLines()) {
                if (line.getState() != state) {
                    continue;
                }
                questions.append("- ").append(line.getQuestion().getId()).append(' ')
                        .append(line.getQuestion().getText());
                if (!line.getSection().isEmpty()) {
                    questions.append(" → Abschnitt „").append(line.getSection()).append('“');
                }
                if (!line.getReason().isEmpty()) {
                    questions.append(" (").append(line.getReason()).append(')');
                }
                questions.append('\n');
            }
            questions.append('\n');
        }
        out.files.put(QUESTIONS, questions.toString());

        // bericht.txt: the mission report, then the questions line by line
        StringBuilder report = new StringBuilder(result.getReport().text(ZoneId.systemDefault()));
        report.append("\n\nFragen des Buchs\n");
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            report.append("- ").append(line.getQuestion().getId()).append(' ').append(line.getState()).append(": ")
                    .append(line.getQuestion().getText())
                    .append(line.getSection().isEmpty() ? "" : " → " + line.getSection())
                    .append(line.getReason().isEmpty() ? "" : " (" + line.getReason() + ")").append('\n');
        }
        // what the run did to the evidence and to the written text beyond what the mission report counts
        report.append("\nBelege nach Art der Quelle\n- ").append(result.getEvidenceTiers().describe()).append(".\n");
        if (settings.isMissionLed()) {
            report.append(settings.isSourceTiers()
                    ? "- Unter den " + SourceTiers.WINDOW + " nächsten Passagen einer Frage wurden die der besseren "
                    + "Quellenart zuerst geprüft; die Hälfte jeder Prüfung blieb den nächsten Passagen gleich "
                    + "welcher Quellenart.\n"
                    : "- Die Passagen einer Frage wurden allein nach ihrer Nähe zur Frage geprüft.\n");
        }
        report.append(duplicatesReport(result.getDuplicates()));
        out.files.put(REPORT, report.toString());

        // ergebnis.json: the figures
        JsonObject json = new JsonObject();
        json.addProperty("titel", title);
        json.addProperty("sprache", basket.getLanguage());
        json.addProperty("zielWoerter", basket.getTargetWords());
        JsonObject run = new JsonObject();
        run.addProperty("auftragsgefuehrt", settings.isMissionLed());
        run.addProperty("belegAufrufe", EVIDENCE_CALLS);
        run.addProperty("quellenrang", settings.isSourceTiers());
        run.addProperty("doppelteEntfernen", settings.isDuplicatesDropped());
        run.addProperty("kapazitaet", models.capacity);
        run.addProperty("kontextTokens", models.contextTokens);
        run.addProperty("modell", models.research.modelName());
        run.addProperty("schreibModell", models.writer.modelName());
        run.addProperty("pruefModell", models.check.modelName());
        json.add("lauf", run);
        JsonObject stock = new JsonObject();
        stock.addProperty("quellen", basket.getBasket().getSources().size());
        stock.addProperty("passagen", basket.getPassageCount());
        stock.addProperty("passagenAusserhalbWeidezaun", result.getOpening().getSetAside().size());
        JsonArray without = new JsonArray();
        for (SourceBasket.SourceRef source : basket.getSourcesWithoutPassages()) {
            without.add(source.getSourceId());
        }
        stock.add("quellenOhnePassagen", without);
        json.add("korb", stock);
        JsonObject figures = new JsonObject();
        figures.addProperty("woerter", words);
        figures.addProperty("abschnitte", written);
        figures.addProperty("abschnitteGeplant", result.getPlan().getSections().size());
        figures.addProperty("zitierteQuellen", cited.size());
        figures.addProperty("zitiertAusserhalbWeidezaun", result.getCitedOutsideFence());
        figures.addProperty("doppelteSaetzeEntfernt", result.getDuplicates().size());
        JsonObject tiers = new JsonObject();
        tiers.addProperty("direkteBelege", result.getEvidenceTiers().total());
        for (int tier = 1; tier <= SourceTiers.TIERS; tier++) {
            tiers.addProperty("rang" + tier, result.getEvidenceTiers().count(tier));
            tiers.addProperty("rang" + tier + "Prozent", result.getEvidenceTiers().percent(tier));
        }
        figures.add("belegeNachQuellenrang", tiers);
        json.add("buch", figures);
        JsonObject covered = new JsonObject();
        for (Map.Entry<BookRun.QuestionLine.State, Integer> state : states.entrySet()) {
            covered.addProperty(state.getKey().name(), state.getValue());
        }
        json.add("fragenAbdeckung", covered);
        JsonArray lines = new JsonArray();
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            JsonObject q = new JsonObject();
            q.addProperty("id", line.getQuestion().getId());
            q.addProperty("frage", line.getQuestion().getText());
            q.addProperty("stand", line.getState().name());
            q.addProperty("abschnitt", line.getSection());
            q.addProperty("grund", line.getReason());
            q.addProperty("belegt", line.getDirect());
            q.addProperty("hinweise", line.getLeads());
            q.addProperty("ohneUrteil", line.getFailed());
            lines.add(q);
        }
        json.add("fragen", lines);
        json.add("schritte", steps);
        json.addProperty("aufrufe", calls);
        json.addProperty("fehlgeschlageneAufrufe", failedCalls);
        json.addProperty("einbettungsVersuche", embeddingAttempts);
        json.addProperty("fehlgeschlageneEinbettungsVersuche", embeddingFailures);
        json.addProperty("arbeitOhneErgebnis", failedTasks);
        json.addProperty("tokens", tokens);
        json.addProperty("sekunden", millis / 1000.0);
        json.addProperty("modellwechsel", result.getModelSwitches());
        json.add("bericht", result.getReport().toJson());
        out.files.put(FIGURES, new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json));

        // the lines of the summary for the chat
        int planned = result.getPlan().getSections().size();
        StringBuilder text = new StringBuilder();
        text.append("Umfang: ").append(count(words, "Wort", "Wörter")).append(" in ")
                .append(written == planned ? count(written, "Abschnitt", "Abschnitten")
                        : written + " von " + count(planned, "geplantem Abschnitt", "geplanten Abschnitten"))
                .append(", ").append(count(cited.size(), "zitierte Quelle", "zitierte Quellen")).append(" von ")
                .append(basket.getBasket().getSources().size()).append(" im Korb.\n");
        text.append("Fragen: ").append(coverage(states)).append(".\n");
        text.append("Modellaufrufe: ").append(calls).append(", davon ").append(failedCalls)
                .append(" fehlgeschlagen.");
        if (embeddingFailures > 0) {
            text.append(" Einbettung: ").append(embeddingFailures).append(" von ").append(embeddingAttempts)
                    .append(embeddingAttempts == 1 ? " Versuch" : " Versuchen").append(" fehlgeschlagen.");
        }
        if (!withoutResult.isEmpty()) {
            text.append(" Ohne Ergebnis blieben: ").append(String.join("; ", withoutResult)).append('.');
        }
        text.append(" Dauer: ").append(duration(millis));
        if (result.getModelSwitches() > 0) {
            text.append(", ").append(count(result.getModelSwitches(), "Modellwechsel", "Modellwechsel"));
        }
        text.append('.');
        out.title = title;
        out.written = written;
        out.figures = text.toString();
        return out;
    }

    /** "5 beantwortet, 1 nur mit Hinweisen, 0 offen, 1 mit Nachrecherchebedarf", then what else occurs. */
    static String coverage(Map<BookRun.QuestionLine.State, Integer> states) {
        StringBuilder text = new StringBuilder();
        text.append(states.get(BookRun.QuestionLine.State.BEANTWORTET)).append(" beantwortet, ")
                .append(states.get(BookRun.QuestionLine.State.NUR_HINWEISE)).append(" nur mit Hinweisen, ")
                .append(states.get(BookRun.QuestionLine.State.OFFEN)).append(" offen, ")
                .append(states.get(BookRun.QuestionLine.State.NACHRECHERCHE)).append(" mit Nachrecherchebedarf");
        int failed = states.get(BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN);
        if (failed > 0) {
            text.append(", ").append(failed).append(" mit fehlgeschlagener Belegprüfung");
        }
        int outside = states.get(BookRun.QuestionLine.State.AUSSERHALB);
        if (outside > 0) {
            text.append(", ").append(outside).append(" außerhalb des Weidezauns");
        }
        return text.toString();
    }

    private static String heading(BookRun.QuestionLine.State state) {
        switch (state) {
            case BEANTWORTET:
                return "Beantwortet";
            case NUR_HINWEISE:
                return "Nur Hinweise, kein direkter Beleg";
            case OFFEN:
                return "Offen";
            case NACHRECHERCHE:
                return "Nachrecherche nötig";
            case PRUEFUNG_FEHLGESCHLAGEN:
                return "Belegprüfung fehlgeschlagen";
            default:
                return "Außerhalb des Weidezauns";
        }
    }

    // ------------------------------------------------------------------------------------------------- stopping

    /** A model of a run: once the run is stopped it answers every call at once as failed, without the model. */
    private static final class Guarded implements MainModelChat {
        private final MainModelChat chat;
        private final Run run;

        Guarded(MainModelChat chat, Run run) {
            this.chat = chat;
            this.run = run;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return run.stopped ? stopped() : chat.complete(messages, temperature, maxOutputTokens);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            return run.stopped ? stopped() : chat.completeJson(messages, temperature, maxOutputTokens, schemaJson);
        }

        private static MainModelChatResult stopped() {
            return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "book run stopped");
        }

        @Override
        public int contextTokens() {
            return chat.contextTokens();
        }

        @Override
        public String modelName() {
            return chat.modelName();
        }

        @Override
        public void cancelInFlight() {
            chat.cancelInFlight();
        }
    }
}
