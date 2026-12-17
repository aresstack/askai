package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.agent.model.port.ModelFailure;
import com.aresstack.askai.agent.model.port.ModelPort;
import com.aresstack.askai.agent.model.port.ModelSlot;
import com.aresstack.askai.agent.model.port.resource.ModelCapacity;
import com.aresstack.askai.agent.model.port.resource.ResourceSnapshot;
import com.aresstack.askai.agent.model.port.resource.SlotBinding;
import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.missionreport.MissionReport;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.runtime.inference.ResearchModelSlots;
import com.aresstack.askai.research.runtime.sourcerating.SourceRater;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.PortMainModelChat;
import com.aresstack.askai.research.runtime.writer.CitationValidator;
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
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The book run of the app: one {@link BookRun} at a time on one background thread, fed from the workspace of a
 * session ({@link WorkspaceBasket}) and led by the mission ({@link BookRun.Settings#withMissionLed},
 * {@value #EVIDENCE_CALLS} calls of the evidence check per question). The session only delegates: it gives the
 * project, the language and the models, hears the progress as short German lines and the outcome as a German text,
 * and stops the run.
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
    private static final String ATTRIBUTIONS = "zuschreibungen.md";
    /** The reports beside the book, as the summary names them. */
    private static final String REPORTS = QUESTIONS + " (alle Fragen mit Stand und Grund), " + REPORT
            + " (Auftragsbericht), " + FIGURES + " (Kennzahlen), " + ATTRIBUTIONS + " (geänderte Nennungen von "
            + "Quellen).";
    /** The time in the name of the folder a run goes to when {@link #FOLDER} cannot be written. */
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    /** The time limit of one model call: the one the stock runs of the book run were made with. */
    public static final Duration CALL_TIMEOUT = Duration.ofSeconds(900);
    /**
     * How many context-sized calls of the evidence check a question reads. Two since the review of the second real
     * book (10.12.2026): with one call a question read about 33 passages and the book reached 64 % of its length,
     * because the writer had too little direct evidence; the second call reads the next nearest passages. The
     * reading is asked in as many calls as the bound on one answer needs (EvidenceBundleJudge), so on a binding with
     * a large context a question gets more, shorter calls, never a smaller reading. A question still short of what
     * a section needs reads further in rounds ({@link EvidenceRounds#defaults()}).
     */
    static final int EVIDENCE_CALLS = 2;

    /**
     * The word target of one writer call in the app's run: half the writer's default of 450, so a section is written
     * in about twice as many parts, each with fewer key points and passages of its own. The local books of round 6
     * (12.12.2026) stayed under the length asked (5,281 and 5,584 of 6,000 to 9,000 words) because a call of
     * gemma4:12b wrote about two thirds of its target and the writer was given 235 of 595 texts of direct evidence. A
     * replay of that run's writing step (job B9, 17.12.2026, gemma-4-26b over OpenRouter at a context of 16,384,
     * two runs each) printed 5,520 and 5,786 words with 450 words per call and 6,492 and 6,742 with 225 (this build,
     * where one part of 48 was joined to the part before it, {@code SectionWriter.partStarts}); the writer was given
     * 366 instead of 235 texts of direct evidence and cited 92 instead of 77 sources, covered sentences 83 to 87 % in
     * both, at about 40 % more calls and time in the writing step. A top-up by key points (6,292 words) or a prompt
     * asking 1.5 times the target (6,432, more repeats taken out) gained less; a top-up that may add evidence no call
     * was given (7,079, with 225 words per call 7,371) covered fewer sentences and took longer.
     */
    static final int WORDS_PER_CALL = 225;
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
        private final String boundResearchModel;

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
            this(research, writer, check, embeddings, capacity, contextTokens, "");
        }

        /**
         * @param boundResearchModel the opaque identity of the model the platform binds to the research slot
         *                           ({@link #getBoundResearchModel}); {@code ""} when unknown
         */
        Models(MainModelChat research, MainModelChat writer, MainModelChat check, EmbeddingPort embeddings,
               int capacity, int contextTokens, String boundResearchModel) {
            this.research = research;
            this.writer = writer;
            this.check = check == null ? research : check;
            this.embeddings = embeddings;
            this.capacity = Math.max(1, Math.min(MAX_CAPACITY, capacity));
            this.contextTokens = contextTokens;
            this.boundResearchModel = boundResearchModel == null ? "" : boundResearchModel.trim();
        }

        /**
         * The models of the host's model port: the slot of the evidence judge under Sources for the research side,
         * the writer slot under Document for the writing, the slot of the sentence check for the check; capacity,
         * context and the identity of the model ({@link #getBoundResearchModel}) as the port reports them for the
         * model behind the research slot.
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
            String bound = "";
            try {
                ResourceSnapshot snapshot = port.resources();
                SlotBinding binding = snapshot == null ? null : resolved(snapshot, research.getSlot());
                if (binding != null) {
                    context = binding.getContextTokens();
                    bound = binding.getModel().getToken();
                    ModelCapacity reported = snapshot.capacityOf(binding.getSlot()).orElse(null);
                    capacity = reported == null ? 1 : reported.getMaxConcurrentCalls();
                }
            } catch (RuntimeException unavailable) {
                capacity = 1;
                context = 0;
                bound = "";
            }
            return new Models(research, PortMainModelChat.forRole(port, PlanSectionWriter.REWRITE_ROLE, CALL_TIMEOUT),
                    PortMainModelChat.forRole(port, SentenceCheck.ROLE, CALL_TIMEOUT), embeddings, capacity,
                    context, bound);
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

        /**
         * The opaque identity of the model the platform binds to the research slot (its {@code ModelHandle}, no model
         * name): it tells another model in the slot, which the name of the research chat does not ({@code "slot …"}
         * on the port, the same in every run). {@code ""} when the host cannot tell.
         */
        public String getBoundResearchModel() {
            return boundResearchModel;
        }
    }

    /**
     * What the host hears of a run: one call at a time, and none after {@link #finished}. The lines of the steps and
     * the end come on the thread of the run. A line on a change a model call saw ({@link Run}) comes on the thread
     * of that call, so that the user reads it when it happens and not at the end of a step that may last an hour.
     */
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

    /**
     * The run in flight.
     * <p>
     * While the model service drops calls, the run goes on with one call at a time. A local model service on a host
     * short of memory crashes under several calls at once, and each crash drops every call in flight: with four at
     * once the repeats ran into the next crash and whole questions of the evidence check were lost, while the same
     * host with one call at a time finished its book with every first repeat answered. So once the service has
     * dropped {@value #CALM_AFTER} calls (calls with an attempt that came back as a provider failure the repeat rule
     * makes again, {@link Guarded}) the run is calm: every call of every chat takes the one turn of the run before
     * it goes to the model and keeps it until it is over, through the waits before its repeats. That is what a run
     * with room for one call does, and the wait is why its repeats were answered: the service that has just dropped
     * a call is not back yet, and a call that went to it meanwhile would be dropped as well. Calls already in flight
     * are left alone; one of them that is dropped waits without the turn and takes it for its repeat. A call counts
     * once however many of its attempts were dropped, since a request the provider rejects every time is no sign of
     * a host that cannot bear the load. A run with room for one call has nothing to change, so the rule leaves it
     * alone and says nothing.
     * <p>
     * After {@value #CALM_FOR} answers in a row the run makes its calls at once again and the count of dropped calls
     * starts anew, also when the run was not calm: a single dropped call is no such sign either. Only an answer the
     * run can use is one. A dropped call and a time-out end the row; an empty or a cut-off answer and a refusal of
     * the port say nothing about the service, so they neither count nor end the row.
     */
    static final class Run {
        /** The dropped calls after which the run goes on with one call at a time. */
        static final int CALM_AFTER = 2;
        /** The answers in a row after which the run makes its calls at once again. */
        static final int CALM_FOR = 20;
        static final String CALM_LINE = "Der Modelldienst hat Aufrufe abgebrochen. Der Lauf macht mit einem Aufruf "
                + "zur Zeit weiter.";
        static final String AT_ONCE_LINE = "Der Modelldienst antwortet wieder verlässlich. Der Lauf nutzt wieder "
                + "mehrere Aufrufe gleichzeitig.";

        final Guarded research;
        final Guarded writer;
        final Guarded check;
        volatile boolean stopped;
        /** Why the run was stopped when it was not the user's stop command; a German sentence or {@code ""}. */
        volatile String stopReason = "";
        /**
         * Why the run ended itself: the model service answered none of its first calls ({@link #down}); a German
         * sentence for the user or {@code ""}.
         */
        volatile String downReason = "";
        /** Whether a call of the run came back with an answer the run can use. */
        volatile boolean everAnswered;
        volatile String position = "Korb wird gelesen";
        /** Whether the run takes the outline and questions of the last finished run ({@link KeptOutline}). */
        volatile boolean kept;

        /** The wait between two attempts of a model call; {@code null} sleeps. */
        final BookRun.Pause pause;
        final Consumer<String> log;
        /** Calls in a row the model service did not answer in any attempt; a success sets it back. */
        final AtomicInteger givenUp = new AtomicInteger();
        /** Attempts made again after a failed one, over the whole run. */
        final AtomicInteger repeated = new AtomicInteger();
        /** How often the run went on with one call at a time, over the whole run. */
        final AtomicInteger calmed = new AtomicInteger();
        /**
         * The German lines on a change between one call at a time and several, for the user, in the order of the
         * changes. A change is seen on the thread of a model call, in the middle of a step: the call leaves the line
         * here and has it said at once ({@link #told}), since the next line of the run itself may be an hour away.
         */
        final Queue<String> news = new ConcurrentLinkedQueue<String>();
        /**
         * Says what {@link #news} holds to the user; the job sets it for the run it starts. Called without the lock
         * of the turn, so that a host that is slow to listen holds up no model call but the one that speaks.
         */
        volatile Runnable told = () -> {
        };
        /** The run is over, the host hears no further line; guarded by {@link #news}. */
        boolean over;
        /** Whether the run makes several calls at once at all; the rule is for such a run only. */
        private final boolean several;
        /** Guards the four fields below; the calls that wait for the turn wait on it. */
        private final Object turn = new Object();
        private boolean calm;
        private boolean turnTaken;
        /** Dropped calls since the last {@value #CALM_FOR} answers in a row. */
        private int dropped;
        /** Answers since the last dropped call or time-out. */
        private int answered;

        Run(Models models, BookRun.Pause pause, Consumer<String> log) {
            this.pause = pause;
            this.log = log;
            this.several = models.capacity > 1;
            this.research = new Guarded(models.research, this);
            this.writer = models.writer == models.research ? research : new Guarded(models.writer, this);
            this.check = models.check == models.research ? research
                    : models.check == models.writer ? writer : new Guarded(models.check, this);
        }

        static final String DOWN_MEMORY = "Der Modelldienst konnte das Modell nicht laden, weil dem Rechner "
                + "Arbeitsspeicher fehlt. Schließe Programme, die viel Speicher belegen, und starte den Buchlauf "
                + "erneut.";
        static final String DOWN_OTHER = "Der Modelldienst hat keinen der ersten Aufrufe beantwortet";
        static final String DOWN_ADVICE = "Prüfe, ob der Modelldienst läuft und das Modell laden kann, und starte "
                + "den Buchlauf erneut.";
        /** How a model service says that its host has no memory left for the model. */
        private static final Pattern NO_MEMORY = Pattern.compile(
                "out[- ]of[- ]memory|bad_alloc|(?:failed|unable) to allocate", Pattern.CASE_INSENSITIVE);

        /**
         * The model service left {@value Guarded#GIVE_UP_AFTER} calls in a row unanswered after their repeats. When
         * no call of the run has been answered yet, the service is not there for this run (the model does not load,
         * the service is not running) and going on would only fail every further call of every step: the run ends
         * here and says why. A run that has had an answer goes on; its service was there and may be back.
         *
         * @param detail what the service said about the last of these calls
         */
        void down(String detail) {
            if (everAnswered || stopped) {
                return;
            }
            String said = detail == null ? "" : detail.trim();
            int line = said.indexOf('\n');
            String first = line < 0 ? said : said.substring(0, line).trim();
            if (first.length() > 200) {
                first = first.substring(0, 200).trim() + " …";
            }
            downReason = NO_MEMORY.matcher(said).find() ? DOWN_MEMORY
                    : DOWN_OTHER + (first.isEmpty() ? "" : " (" + first + ")") + ". " + DOWN_ADVICE;
            log.accept("book run: the model service answered none of the first calls, the run ends: " + first);
            stop();
        }

        /** Stops the run; the calls that wait for the turn of a calm run end at once. */
        void stop() {
            stopped = true;
            synchronized (turn) {
                turn.notifyAll();
            }
        }

        /**
         * Before a call goes to the model: in a calm run waits until no other call has the turn. The wait ends when
         * the turn is free, when the run is no longer calm and when the run is stopped; it also looks for the stop
         * by itself four times a second, so that it does not depend on being woken. It cannot last for ever: the
         * turn is given back in a {@code finally} of the call that took it, however that call ends.
         *
         * @return whether the caller now has the turn and must give it back ({@link #giveTurn}); {@code false} in a
         *         run that is not calm, which needs none, and in a stopped run, whose caller makes no attempt
         */
        boolean takeTurn() throws InterruptedException {
            synchronized (turn) {
                while (calm && turnTaken && !stopped) {
                    turn.wait(250L);
                }
                if (!calm || stopped) {
                    return false;
                }
                turnTaken = true;
                return true;
            }
        }

        void giveTurn() {
            synchronized (turn) {
                turnTaken = false;
                turn.notifyAll();
            }
        }

        /**
         * An attempt came back as a call the model service dropped.
         *
         * @param again whether an earlier attempt of the same call was dropped too; the call then counted already
         */
        void dropped(boolean again) {
            if (!several) {
                return;
            }
            synchronized (turn) {
                answered = 0;
                if (again || calm || ++dropped < CALM_AFTER) {
                    return;
                }
                calm = true;
                calmed.incrementAndGet();
                news.add(CALM_LINE);
                log.accept("book run: the model service dropped " + dropped + " calls, the run goes on with one "
                        + "call at a time");
            }
            told.run();
        }

        /** A call came back with an answer the run can use. */
        void answered() {
            if (!several) {
                return;
            }
            synchronized (turn) {
                if (++answered < CALM_FOR) {
                    return;
                }
                answered = 0;
                dropped = 0;
                if (!calm) {
                    return;
                }
                calm = false;
                turn.notifyAll();
                news.add(AT_ONCE_LINE);
                log.accept("book run: " + CALM_FOR + " answers in a row without a dropped call, the run makes "
                        + "several calls at once again");
            }
            told.run();
        }

        /** A call ran into its time limit: no call the service dropped, but the row of answers ends with it. */
        void timedOut() {
            synchronized (turn) {
                answered = 0;
            }
        }

        /** Waits between two attempts; ends early, with {@code false}, when the run is stopped meanwhile. */
        boolean waited(long millis) {
            try {
                if (pause != null) {
                    pause.millis(millis);
                    return !stopped;
                }
                long end = System.nanoTime() + millis * 1_000_000L;
                while (!stopped && System.nanoTime() < end) {
                    Thread.sleep(Math.min(250L, Math.max(1L, (end - System.nanoTime()) / 1_000_000L)));
                }
                return !stopped;
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private final Clock clock;
    private final Consumer<String> log;
    private final BookRun.Pause pause;
    private volatile UnaryOperator<BookRun.Settings> tuning = UnaryOperator.identity();
    private Run current;
    private volatile String lastOutcome = "";

    /**
     * @param clock the clock of the runs; {@code null} for the system's
     * @param log   receives the technical lines of the runs (counts, never source text); {@code null} for none
     */
    public BookRunJob(Clock clock, Consumer<String> log) {
        this(clock, log, null);
    }

    /**
     * @param pause the waits of a run ({@link BookRun.Pause}): between two attempts of an embedding call and before
     *              a model call the model service did not answer is made again ({@link Guarded}); {@code null} sleeps
     */
    BookRunJob(Clock clock, Consumer<String> log, BookRun.Pause pause) {
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.log = log == null ? line -> {
        } : log;
        this.pause = pause;
    }

    /**
     * A change to the app's settings of every later run, for a stock test that compares two settings on one
     * workspace (A17: the tiers of the run by host before and after); the app never sets one.
     */
    BookRunJob tuning(UnaryOperator<BookRun.Settings> value) {
        this.tuning = value == null ? UnaryOperator.<BookRun.Settings>identity() : value;
        return this;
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
        return start(project, language, models, listener, false);
    }

    /**
     * Starts a run as {@link #start(ResearchProjectContext, String, Models, Listener)} does.
     *
     * @param fresh whether the run drafts outline and questions anew although mission and fence are unchanged since
     *              the last finished run (the user asked for it); else it takes that run's ({@link KeptOutline})
     */
    public synchronized String start(final ResearchProjectContext project, final String language, Models models,
                                     final Listener listener, final boolean fresh) {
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
        final Run run = new Run(models, pause, log);
        final Models used = models;
        current = run;
        Thread thread = new Thread(new Runnable() {
            public void run() {
                work(run, project, language, used, listener, fresh);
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
        run.stop();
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
                      final Listener listener, boolean fresh) {
        Outcome outcome = null;
        run.told = () -> say(run, listener, null);
        try {
            WorkspaceBasket basket = WorkspaceBasket.read(project, language);
            File folder = new File(project.getProjectDirectory(), FOLDER);
            int sources = basket.getBasket().getSources().size();
            int without = basket.getSourcesWithoutPassages().size();
            say(run, listener, "Korb: " + count(sources, "Quelle", "Quellen") + " mit "
                    + count(basket.getPassageCount(), "Passage", "Passagen")
                    + (without == 0 ? "" : " (" + count(without, "weitere Quelle", "weitere Quellen")
                    + " ohne Passagen " + (without == 1 ? "bleibt" : "bleiben") + " außen vor)")
                    + (basket.getTargetWords() > 0 ? ", Zielumfang " + basket.getTargetWords() + " Wörter"
                    + (basket.getRequestedMinWords() == basket.getRequestedMaxWords() ? "" : " (verlangt: "
                    + basket.getRequestedMinWords() + " bis " + basket.getRequestedMaxWords() + ")")
                    : ", kein Umfang vorgegeben") + ".");
            BookRun.Settings settings = tuning.apply(settings(basket, models));
            say(run, listener, startLine(settings, models));
            KeptOutline kept = fresh ? null : kept(folder, basket, settings, models, run, listener);
            if (fresh) {
                say(run, listener, "Gliederung und Fragen werden auf Wunsch neu aus dem Auftrag entworfen.");
            }
            settings = settings.withKeptOutline(kept);
            if (kept != null) {
                settings = settings.withKeptVerdicts(keptVerdicts(folder, kept, settings, models, run, listener));
                settings = settings.withKeptProfiles(keptProfiles(folder, settings, models, run, listener));
            }
            run.kept = kept != null;
            // what the last run and its follow-up research left: read before this run writes over the result
            FollowUpEffect.Before followUp = followUp(folder);
            BookRun bookRun = new BookRun(run.research, run.writer, run.check, models.embeddings, settings, clock,
                    log, pause).watch(new BookRun.Listener() {
                public void stepStarted(String step) {
                    run.position = position(step, run.kept);
                    say(run, listener, run.position + " …");
                }

                public void stepFinished(BookRun.Step step) {
                    say(run, listener, done(step, run.kept));
                }

                public void sectionStarted(int number, int total, String title) {
                    run.position = "Abschnitt " + number + " von " + total + ": „" + title + "“";
                    say(run, listener, run.position);
                }
            }, () -> run.stopped);
            BookRun.Result result = bookRun.run(basket.getFence(), basket.getBasket(), basket.getReader());
            // a stop that came after the last section still holds: a stopped run writes nothing
            outcome = run.stopped ? stopped(run)
                    : store(report(result, basket, settings, models, run.repeated.get(), run.calmed.get(),
                    followUp), folder);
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
            synchronized (run.news) {
                // a call that comes back from here on has nobody to tell: the host hears nothing after the end
                say(run, listener, null);
                run.over = true;
            }
            if (run.repeated.get() > 0) {
                // also of a run that failed or was stopped: part of its time was waiting for the model service
                log.accept("book run: " + run.repeated.get() + " attempts were made again after a failed call");
                say(listener, "Nach ausgefallenen Modellaufrufen wurde " + run.repeated.get()
                        + "-mal neu versucht.");
            }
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
        if (!run.downReason.isEmpty()) {
            // the run ended itself: no stop of the user or the host, the model service was not there
            return new Outcome(Outcome.Kind.FEHLGESCHLAGEN, "Buchlauf abgebrochen (" + run.position + "). "
                    + run.downReason + " Es wurde kein Buch geschrieben.", null);
        }
        return new Outcome(Outcome.Kind.GESTOPPT, "Buchlauf gestoppt (" + run.position + ")."
                + (run.stopReason.isEmpty() ? "" : " " + run.stopReason)
                + " Es wurde kein Buch geschrieben; ein neuer Lauf beginnt von vorn.", null);
    }

    /**
     * The settings of the app's run: led by the mission, {@value #EVIDENCE_CALLS} calls of the evidence check per
     * question and then rounds for the questions still short ({@link EvidenceRounds#defaults()}), the capacity and the context of the research model, the length the workspace states (the target the
     * plan works with and the range the mission asks for, which the report states), {@value #WORDS_PER_CALL} words
     * per writer call. Top-ups of short sections are off, as in the stock runs the mode was measured with.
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
                PlanSectionWriter.Options.defaults().withLanguage(basket.getLanguage()).withTopUp(false)
                        .withWordsPerCall(WORDS_PER_CALL))
                .withMissionLed(true).withEvidenceCalls(EVIDENCE_CALLS).withEvidenceRounds(EvidenceRounds.defaults())
                .withRequestedWords(basket.getRequestedMinWords(), basket.getRequestedMaxWords());
    }

    /**
     * Says a line of the run, and before it what the model calls left for the user ({@link Run#news}); {@code null}
     * says only that. The thread of the run and the threads of its model calls speak here, one after the other, and
     * nobody once the run is over.
     */
    private void say(Run run, Listener listener, String line) {
        synchronized (run.news) {
            if (run.over) {
                return;
            }
            for (String news = run.news.poll(); news != null; news = run.news.poll()) {
                say(listener, news);
            }
            if (line != null) {
                say(listener, line);
            }
        }
    }

    private void say(Listener listener, String line) {
        try {
            listener.progress(line);
        } catch (RuntimeException failed) {
            log.accept("book run: the listener failed on a progress line: " + failed);
        }
    }

    /**
     * The outline of the last finished run when this run may take it: mission, fence, language, length, model and
     * outline request unchanged ({@link KeptOutline#whyNot}). Says in the chat which it is and, when it drafts anew,
     * why.
     *
     * @param models the models of the run: the research model would draft the outline
     * @return {@code null} when the run drafts outline and questions itself
     */
    private KeptOutline kept(File folder, WorkspaceBasket basket, BookRun.Settings settings, Models models, Run run,
                             Listener listener) {
        if (!settings.isMissionLed() || basket.getFence() == null) {
            return null;
        }
        KeptOutline earlier;
        try {
            earlier = KeptOutline.read(folder);
        } catch (IOException unreadable) {
            log.accept("book run: the outline of the last run cannot be read: " + unreadable.getMessage());
            say(run, listener, "Die Gliederung des letzten Buchlaufs ist nicht lesbar: Gliederung und Fragen werden "
                    + "neu aus dem Auftrag entworfen.");
            return null;
        }
        if (earlier == null) {
            if (new File(folder, KeptOutline.FILE).isFile()) {
                // a result of an older version of the program, or of a run the basket led: nothing to keep
                say(run, listener, NOTHING_KEPT);
            }
            return null; // no finished run: the run drafts, as every first run
        }
        int sections = BookRun.outlineSections(settings.getTargetWords());
        String why = earlier.whyNot(basket.getFence().basis(), settings.getLanguage(), sections,
                models.research.modelName(), models.boundResearchModel,
                KeptOutline.request(basket.getFence(), settings.getLanguage(), sections));
        if (!why.isEmpty()) {
            say(run, listener, why + " Gliederung und Fragen werden neu aus dem Auftrag entworfen.");
            return null;
        }
        say(run, listener, keptLine(earlier));
        return earlier;
    }

    /**
     * The state the last run and its follow-up research left ({@link FollowUpEffect#read}); {@code null} when there
     * is nothing to compare or it cannot be read (that costs the run nothing, only the comparison).
     */
    private FollowUpEffect.Before followUp(File folder) {
        try {
            return FollowUpEffect.read(folder);
        } catch (IOException | RuntimeException unreadable) {
            log.accept("book run: the follow-up research of the last run cannot be compared: "
                    + unreadable.getMessage());
            return null;
        }
    }

    /**
     * The line at the start of a run that says what context the calls of the questions and of the evidence check are
     * cut for and how the check reads (round 4 of 11.12.2026: a setting under a key the provider does not read left
     * the context at 131,072 tokens, and nothing showed it until the report; 17 minutes were lost).
     */
    static String startLine(BookRun.Settings settings, Models models) {
        String tokens = String.format(Locale.GERMANY, "%,d", settings.getBundleContextTokens());
        return (models.contextTokens >= MIN_CONTEXT_TOKENS
                ? "Kontext des Forschungsmodells: " + tokens + " Tokens (aus seiner Bindung); Fragen und "
                + "Belegprüfung bemessen ihre Aufrufe danach."
                // a binding below the minimum is known but not used: say so, the user may have mistyped it
                : models.contextTokens > 0 ? "Kontext des Forschungsmodells: " + String.format(Locale.GERMANY, "%,d",
                models.contextTokens) + (models.contextTokens == 1 ? " Token" : " Tokens")
                + " laut seiner Bindung, zu klein zum Bemessen; Fragen und Belegprüfung "
                + "bemessen ihre Aufrufe nach der Voreinstellung von " + tokens + " Tokens."
                : "Kontext des Forschungsmodells: unbekannt; Fragen und Belegprüfung bemessen ihre Aufrufe nach der "
                + "Voreinstellung von " + tokens + " Tokens.")
                + " " + settings.getEvidenceRounds().describe(settings.getEvidenceCalls());
    }

    /** The line that says a run takes the outline of the last one, and how to have it drafted anew. */
    static String keptLine(KeptOutline kept) {
        return "Auftrag und Weidezaun sind seit dem letzten Buchlauf unverändert: Gliederung und Fragen kommen aus "
                + "diesem Lauf (" + count(kept.questionCount(), "Frage", "Fragen") + " in "
                + count(kept.getOutline().size(), "Abschnitt", "Abschnitten") + ", dieselben Nummern). "
                + "„/start-book-run neu“ entwirft sie neu.";
    }

    /**
     * The evidence check's verdicts of the last run when this run takes its outline and the check is the same: the
     * same model bound to its slot, the same rules ({@link KeptVerdicts#whyNot}). Says in the chat which it is.
     *
     * @return the verdicts of the outline's questions; empty when the check asks every text anew
     */
    private List<EvidenceVerdict> keptVerdicts(File folder, KeptOutline kept, BookRun.Settings settings,
                                               Models models, Run run, Listener listener) {
        KeptVerdicts earlier;
        try {
            earlier = KeptVerdicts.read(folder, KeptVerdicts.checksumOf(folder));
        } catch (IOException unreadable) {
            log.accept("book run: the verdicts of the last run cannot be read: " + unreadable.getMessage());
            say(run, listener, VERDICTS_UNREADABLE + VERDICTS_ANEW);
            return Collections.emptyList();
        }
        if (earlier == null) {
            // a run of an older version, or a folder only partly written: no verdicts that belong to the result
            say(run, listener, NO_VERDICTS + VERDICTS_ANEW);
            return Collections.emptyList();
        }
        String why = earlier.whyNot(models.boundResearchModel, settings.getLanguage(),
                settings.getEvidencePassageChars());
        if (!why.isEmpty()) {
            say(run, listener, why + VERDICTS_ANEW);
            return Collections.emptyList();
        }
        List<EvidenceVerdict> verdicts = earlier.of(kept);
        say(run, listener, keptVerdictsLine(verdicts.size()));
        return verdicts;
    }

    /**
     * The source profiles of the last run when this run takes its outline and the rating is the same: the same model
     * bound to the research model's slot, the same rules ({@link KeptProfiles#whyNot}). Says in the chat which it is.
     *
     * @return the kept profiles by source id; empty when every source is profiled anew
     */
    private Map<String, KeptProfiles.Kept> keptProfiles(File folder, BookRun.Settings settings, Models models, Run run,
                                                        Listener listener) {
        KeptProfiles earlier;
        try {
            earlier = KeptProfiles.read(folder, KeptProfiles.checksumOf(folder));
        } catch (IOException unreadable) {
            log.accept("book run: the source profiles of the last run cannot be read: " + unreadable.getMessage());
            say(run, listener, PROFILES_UNREADABLE + PROFILES_ANEW);
            return Collections.emptyMap();
        }
        if (earlier == null || earlier.size() == 0) {
            // a run of an older version, a folder only partly written, or a run whose every profile failed: no
            // profiles that belong to the result
            say(run, listener, NO_PROFILES + PROFILES_ANEW);
            return Collections.emptyMap();
        }
        String why = earlier.whyNot(models.boundResearchModel, settings.getLanguage());
        if (!why.isEmpty()) {
            say(run, listener, why + PROFILES_ANEW);
            return Collections.emptyMap();
        }
        say(run, listener, keptProfilesLine(earlier.size()));
        return earlier.getProfiles();
    }

    /** The line that says the run takes the source profiles of the last run. */
    static String keptProfilesLine(int profiles) {
        return "Zum letzten Lauf " + (profiles == 1 ? "liegt " : "liegen ") + count(profiles, "Quellensteckbrief",
                "Quellensteckbriefe") + " vor (dasselbe Modell, dieselben Vorgaben): Eine Quelle, die dort einen "
                + "Steckbrief hat und deren Adresse, Titel, Textanfang und Überschriften unverändert sind, behält ihn "
                + "und damit ihren Platz am Weidezaun; alle anderen Quellen bewertet das Modell neu.";
    }

    /** What the report says of the profiles a run takes from the last one. */
    static final String KEPT_PROFILES_RULE = " Übernommen wird ein mit dem letzten Ergebnis gespeicherter Steckbrief, "
            + "wenn Adresse, Titel, Textanfang und Überschriften seiner Quelle seither unverändert sind.";
    /** The end of a line that says why the run takes no profiles of the last run. */
    static final String PROFILES_ANEW = " Die Quellensteckbriefe werden für jede Quelle neu erstellt.";
    /** No profiles belong to the last result: an older version of the program, or a folder only partly written. */
    static final String NO_PROFILES = "Zum letzten Ergebnis liegen keine Quellensteckbriefe vor.";
    /** The stored profiles cannot be read. */
    static final String PROFILES_UNREADABLE = "Die Quellensteckbriefe des letzten Laufs sind nicht lesbar.";

    /**
     * The line of the summary and the report on the profiles of a run that was handed the last run's profiles:
     * {@code "Quellensteckbriefe: 130 aus dem letzten Lauf übernommen, 3 neu erstellt, 1 ohne Ergebnis."}; the last
     * part only when the model gave no valid profile for a source.
     */
    static String keptProfilesSummary(int kept, int drawn, int failed) {
        return "Quellensteckbriefe: " + kept + " aus dem letzten Lauf übernommen, " + drawn + " neu erstellt"
                + (failed > 0 ? ", " + failed + " ohne Ergebnis" : "") + ".";
    }

    /** The line of the summary and the report on the profiles of a run, from its opening. */
    static String keptProfilesSummary(BookRun.Opening opening) {
        return keptProfilesSummary(opening.getProfilesKept().size(), opening.getProfilesDrawn(),
                opening.getProfilesFailed());
    }

    /** The line that says the check takes the verdicts of the last run. */
    static String keptVerdictsLine(int verdicts) {
        // the number the check takes is known only once it has read: a text no longer among the passages of its
        // question (its source left the basket) keeps its verdict for a later run but is not taken now
        return "Zum letzten Lauf " + (verdicts == 1 ? "liegt " : "liegen ") + count(verdicts, "Urteil", "Urteile")
                + " der Belegprüfung vor (dasselbe "
                + "Modell, dieselben Vorgaben): Sie übernimmt die Urteile zu Texten, die noch unter den Passagen "
                + "ihrer Frage stehen, und fragt das Modell nur nach Texten ohne Urteil.";
    }

    /** The end of a line that says why the check takes no verdicts of the last run. */
    static final String VERDICTS_ANEW = " Die Belegprüfung fragt das Modell nach jedem Text im heutigen Korb neu.";
    /** No verdicts belong to the last result: an older version of the program, or a folder only partly written. */
    static final String NO_VERDICTS = "Zum letzten Ergebnis liegen keine Urteile der Belegprüfung vor.";
    /** The stored verdicts cannot be read. */
    static final String VERDICTS_UNREADABLE = "Die Urteile der Belegprüfung des letzten Laufs sind nicht lesbar.";

    /** The name of a step as the user reads it: {@link #position(String)}, for a run that keeps an earlier outline. */
    static String position(String step, boolean kept) {
        return kept && KEPT_STEPS.containsKey(step) ? position(step).replace(STEPS.get(step), KEPT_STEPS.get(step))
                : position(step);
    }

    /** {@link #done(BookRun.Step)} for a run that keeps an earlier outline. */
    static String done(BookRun.Step step, boolean kept) {
        String line = done(step);
        return kept && KEPT_STEPS.containsKey(step.getName()) ? line.replace(STEPS.get(step.getName()),
                KEPT_STEPS.get(step.getName())) : line;
    }

    /** The name of the outline step of a run that takes the outline of the last one. */
    static final String KEPT_OUTLINE = "Gliederung und Fragen aus dem letzten Lauf";
    /** The name of the check against the fence of such a run: it checks only what the last run could not. */
    static final String KEPT_CHECK = "Urteile am Weidezaun aus dem letzten Lauf, ungeprüfte Fragen neu geprüft";
    /** The steps a run that keeps an earlier outline names otherwise. */
    private static final Map<String, String> KEPT_STEPS = new LinkedHashMap<String, String>();

    static {
        KEPT_STEPS.put("gliederung", KEPT_OUTLINE);
        KEPT_STEPS.put("fragenpruefung", KEPT_CHECK);
    }

    /**
     * The progress line of a run whose last result keeps no outline: one of an older version of the program, or of
     * a run the basket led.
     */
    static final String NOTHING_KEPT = "Das letzte Ergebnis enthält keine Gliederung zum Übernehmen (ältere "
            + "Programmversion oder ein Lauf, den der Korb geführt hat): Gliederung und Fragen werden neu aus dem "
            + "Auftrag entworfen.";

    /** The line of the summary of a run that took the outline of the last one. */
    static final String KEPT_SUMMARY = "Gliederung und Fragen aus dem letzten Lauf übernommen (Auftrag und Weidezaun "
            + "unverändert, dieselben Nummern); „/start-book-run neu“ entwirft sie neu.";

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

    /**
     * The sentences the sections hold and the book does not print, for the report: those without any citation
     * (A18 of the closing run: only evidence is content), those the sentence check left marked as not covered, and
     * the covered ones taken out with one of them because they point back at it ({@link BookRunExport#withoutUncovered});
     * then the parts the writer wrote a second time because their answer cited no passage, those that cited none even
     * then, and the sections of which nothing is left. The mission report above is made from the sections as written,
     * so its words, its counts of sentences and its "behandelt" include them; with these numbers they can be read
     * against the book. Printed also with 0, as {@link #singleSourceReport}.
     */
    static String unprintedReport(List<WrittenSection> sections) {
        int uncited = 0;
        int uncovered = 0;
        int withOne = 0;
        int seconds = 0;
        int stillUncited = 0;
        List<String> emptied = new ArrayList<String>();
        for (WrittenSection section : sections) {
            seconds += section.count("zweiterVersuch");
            stillUncited += section.count("teileOhneBeleg");
            if (!section.isOk() || section.getText().trim().isEmpty()) {
                continue;
            }
            Set<String> withoutSource = new LinkedHashSet<String>();
            Set<String> marked = new LinkedHashSet<String>();
            for (WrittenSection.Mark mark : section.getMarks()) {
                if (mark.getKind() == WrittenSection.Mark.Kind.NICHT_GEDECKT) {
                    marked.add(mark.getSentence().trim());
                } else if (mark.getKind() == WrittenSection.Mark.Kind.OHNE_BELEG) {
                    withoutSource.add(mark.getSentence().trim());
                }
            }
            List<String> printed = new ArrayList<String>();
            String left = BookRunExport.withoutUncovered(section);
            for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(left)) {
                printed.add(sentence.getText());
            }
            if (left.isEmpty()) {
                emptied.add("„" + section.getTitle() + "“");
            }
            for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(section.getText().trim())) {
                if (printed.remove(sentence.getText())) {
                    continue;
                }
                if (withoutSource.contains(sentence.getText().trim())) {
                    uncited++;
                } else if (marked.contains(sentence.getText().trim())) {
                    uncovered++;
                } else {
                    withOne++;
                }
            }
        }
        int all = uncited + uncovered + withOne;
        StringBuilder out = new StringBuilder("\nSätze, die nicht im Buch stehen\n- Geschrieben, aber nicht gedruckt: ")
                .append(count(all, "Satz", "Sätze"));
        if (all == 0) {
            out.append('.');
        } else {
            out.append(", davon ").append(uncited).append(" ohne Quellenangabe, ").append(uncovered)
                    .append(" nicht gedeckt und ").append(withOne).append(" gedeckt, aber mit dem Satz davor entfernt, ")
                    .append("auf den ").append(withOne == 1 ? "er zurückverweist" : "sie zurückverweisen")
                    .append(". Die Zahlen des Auftragsberichts oben (Länge, Themen, Fragen) zählen diese Sätze mit.");
        }
        // two figures, not one and a part of it: a part whose second call did not fit the writer's context ends
        // without a citation and without a second attempt (the review of 12.12.2026)
        out.append("\n- Teile, deren Antwort keine Passage zitierte und die der Schreiber ein zweites Mal schrieb: ")
                .append(seconds).append(stillUncited == 0 ? "" : "; Teile, die am Ende keine Passage zitierten (auch "
                        + "ohne zweiten Versuch): " + stillUncited).append('.');
        out.append("\n- Abschnitte, von denen nichts gedruckt wird: ").append(emptied.size())
                .append(emptied.isEmpty() ? "." : " (" + String.join(", ", emptied) + ").").append('\n');
        return out.toString();
    }

    /** The words of a text as the book prints them, its citation markers left out. */
    static int printedWords(String text) {
        int n = 0;
        for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(text)) {
            String plain = sentence.plainText().trim();
            n += plain.isEmpty() ? 0 : plain.split("\\s+").length;
        }
        return n;
    }

    /**
     * What each section held and what its writer was given: the writer of a part sees a few passages of the
     * section's pack ({@code PlanSectionWriter.Options} passages per call), so a section with 120 texts of direct
     * evidence is written from 10 or 20 of them. Per section the texts of direct evidence, of them from statute,
     * authority and science, and the questions with direct evidence, each as held and as given; a section without
     * an assignment (no passage with a text) is left out.
     */
    static String packReport(List<WrittenSection> sections) {
        StringBuilder lines = new StringBuilder();
        int[] sums = new int[6];
        int[] cut = new int[CONTEXT_COUNTS.length];
        for (WrittenSection section : sections) {
            Map<String, Integer> counts = section.getCounts();
            if (!counts.containsKey("belegeAnSchreiber")) {
                continue;
            }
            int[] row = {counts.getOrDefault("belegt", 0), counts.getOrDefault("belegeAnSchreiber", 0),
                    counts.getOrDefault("ersteStufe", 0), counts.getOrDefault("ersteStufeAnSchreiber", 0),
                    counts.getOrDefault("fragenMitBeleg", 0), counts.getOrDefault("fragenMitBelegAnSchreiber", 0)};
            for (int i = 0; i < row.length; i++) {
                sums[i] += row[i];
            }
            int[] own = new int[CONTEXT_COUNTS.length];
            for (int i = 0; i < own.length; i++) {
                own[i] = counts.getOrDefault(CONTEXT_COUNTS[i], 0);
                cut[i] += own[i];
            }
            lines.append("- ").append(section.getSectionId()).append(" „").append(section.getTitle()).append("“: ")
                    .append(packLine(row)).append(contextLine(own)).append('\n');
        }
        if (lines.length() == 0) {
            return "";
        }
        return "\nSchreiberpaket je Abschnitt (im Abschnitt / dem Schreiber gegeben)\n" + lines
                + "- Zusammen: " + packLine(sums) + contextLine(cut) + "\n";
    }

    /**
     * How the writer was asked for the length (job B9): the word target and the passages of a call, the parts the
     * sections were written in and those an even split had more that brought no direct evidence of their own (joined
     * to the part before them), and whether a part that stayed short was topped up. Empty when no section was written.
     */
    static String writerReport(PlanSectionWriter.Options writer, List<WrittenSection> sections) {
        int parts = 0;
        int joined = 0;
        int calls = 0;
        boolean any = false;
        for (WrittenSection section : sections) {
            Map<String, Integer> counts = section.getCounts();
            if (!counts.containsKey("schreibTeile")) {
                continue;
            }
            any = true;
            parts += counts.get("schreibTeile");
            joined += counts.getOrDefault("teileOhneNeueBelege", 0);
            calls += counts.getOrDefault("schreibAufrufe", 0);
        }
        if (!any) {
            return "";
        }
        com.aresstack.askai.research.runtime.writer.TopUpCriteria topUp = writer.getTopUp();
        return "\nSchreiber\n- Je Aufruf ein Ziel von " + writer.getWordsPerCall() + " Wörtern mit bis zu "
                + writer.getPassagesPerCall() + " Passagen; ein Teil, der keine direkten Belege bringt, die noch "
                + "kein Teil des Abschnitts bekam, wird dem Teil davor zugeschlagen (solange beide zusammen "
                + "höchstens " + com.aresstack.askai.research.runtime.writer.SectionAssignment.MAX_KEY_POINTS_PER_PART
                + " Kernpunkte haben). Teile geschrieben: " + parts
                + (joined > 0 ? ", Teile ohne eigene direkte Belege dem Teil davor zugeschlagen: " + joined : "")
                + "; Schreibaufrufe: " + calls + ".\n- Auffüllen eines zu kurzen Teils: "
                + (writer.isTopUp() ? "an (unter " + Math.round(topUp.getMinShare() * 100) + " % des Ziels, bis zu "
                + topUp.getMaxCalls() + " Aufrufe, nur solange direkte Belege des Teils unzitiert sind"
                + (topUp.getNewPassages() > 0 ? " oder noch kein Aufruf sie bekam, je Aufruf bis zu "
                + topUp.getNewPassages() + " neue" : "") + ")" : "aus") + ".\n";
    }

    /**
     * The counts of the writer's fit check ({@code PlanSectionWriter.putContextCuts}, the sentence rewrite's
     * {@code neuKontext…}), in the order of the line.
     */
    private static final String[] CONTEXT_COUNTS = {"kontextGekuerzt", "kontextPassagenGekuerzt",
            "kontextPassagenWeggelassen", "kontextGedaechtnisWeggelassen", "kontextZuGross", "neuKontextGekuerzt",
            "neuKontextZuGross"};

    /**
     * What the writer's calls lost to its context, where they lost anything: calls shortened, passages given with a
     * shorter text, passages left out of a call, memory lines left out, calls that did not fit even then, and the
     * rewrites of single sentences shortened and not sent. A passage left out stands here, so the writer's pack above
     * never says more than the writer saw unnoticed.
     */
    static String contextLine(int[] counts) {
        if (counts[0] == 0 && counts[5] == 0) {
            return "";
        }
        List<String> parts = new ArrayList<String>();
        if (counts[0] > 0) {
            parts.add(count(counts[0], "Aufruf", "Aufrufe") + " gekürzt");
        }
        if (counts[1] > 0) {
            parts.add(count(counts[1], "Passage", "Passagen") + " mit kürzerem Text");
        }
        if (counts[2] > 0) {
            parts.add(count(counts[2], "Passage", "Passagen") + " weggelassen");
        }
        if (counts[3] > 0) {
            parts.add(count(counts[3], "Gedächtniszeile", "Gedächtniszeilen") + " weggelassen");
        }
        if (counts[4] > 0) {
            parts.add(count(counts[4], "Aufruf passt", "Aufrufe passen") + " trotzdem nicht");
        }
        if (counts[5] > 0) {
            parts.add(count(counts[5], "Satzneufassung", "Satzneufassungen") + " gekürzt");
        }
        if (counts[6] > 0) {
            parts.add(count(counts[6], "Satzneufassung", "Satzneufassungen") + " nicht gesendet");
        }
        return "; Schreibkontext: " + String.join(", ", parts);
    }

    private static String packLine(int[] row) {
        return "direkte Belege " + row[0] + " / " + row[1] + ", davon aus Gesetz, Behörde und Wissenschaft " + row[2]
                + " / " + row[3] + "; Fragen mit Beleg " + row[4] + " / " + row[5];
    }

    /**
     * What the book says from one source only, for the report; the export counts both while it makes the book
     * ({@link BookRunExport.Book}), so the mission report, which is written before, cannot hold them. Printed also
     * with 0: beside "als Tatsache wiedergegeben: 0" a missing line would read as "not looked for".
     *
     * @param figureNotes the percentages the book labels with the one source they come from ("(Angabe von …)",
     *                    in an English book "(as stated by …)")
     * @param questions   the answered questions whose direct evidence comes from one independent source
     */
    static String singleSourceReport(int figureNotes, int questions) {
        return "\nAngaben aus nur einer Quelle\n- Prozentangaben, die das Buch in einer Klammer der einen Quelle "
                + "zuschreibt, aus der sie stammen: " + figureNotes + "\n- Beantwortete Fragen, deren "
                + "direkte Belege aus nur einer Quelle stammen: " + questions
                + (questions > 0 ? " (im Buch unter „" + BookRunExport.SINGLE_HEADING_DE + "“ genannt)" : "") + "\n";
    }

    /**
     * The settings that decide how much a run reads, for the report: who leads it, the calls of the evidence check
     * per question with the rule of its rounds, and the context its bundles are sized for. A run of the app and a run of the test harness
     * differ in them unless the harness is told the app's, so two reports can be compared only when each says them.
     */
    static String settingsReport(BookRun.Settings settings) {
        return "\nEinstellungen des Laufs\n- " + (settings.isMissionLed()
                ? "Vom Auftrag geführt (Gliederung und Fragen aus Auftrag und Weidezaun"
                + (settings.getKeptOutline() != null ? ", übernommen aus dem letzten Lauf mit unverändertem Auftrag "
                + "und Weidezaun" : "") + "). "
                + settings.getEvidenceRounds().describe(settings.getEvidenceCalls())
                : "Vom Korb geführt (Fragen aus den Gruppen der Passagen, je Frage die Passagen ihrer Gruppe ganz "
                + "geprüft). Für die vom Auftrag verlangten Fragen: "
                + settings.getEvidenceRounds().describe(settings.getEvidenceCalls()))
                + " Kontext, nach dem die Bündel der Belegprüfung bemessen sind: "
                + settings.getBundleContextTokens() + " Tokens.\n";
    }

    /**
     * What the evidence check read, for the report: the readings added up, then per question how many passages in
     * how many calls and why the reading stopped ({@link EvidenceRounds}). Empty when the check read no question.
     */
    static String readingReport(BookRun.Result result) {
        Map<String, EvidenceRounds.Reading> readings = result.getReadings();
        if (readings.isEmpty()) {
            return "";
        }
        EvidenceRounds.Totals totals = EvidenceRounds.totals(readings.values());
        StringBuilder out = new StringBuilder("\nLesung der Belegprüfung\n- ").append(totals.describe()).append(".\n");
        if (totals.getKept() > 0) {
            out.append("- Urteile aus dem letzten Lauf übernommen (Texte, die noch unter den Passagen ihrer Frage "
                    + "stehen; das Modell wurde nach ihnen nicht gefragt): ").append(totals.getKept())
                    .append("; neu gelesene Texte: ").append(totals.getFresh()).append(".\n");
        }
        for (Map.Entry<String, EvidenceRounds.Reading> reading : readings.entrySet()) {
            out.append("- ").append(reading.getKey()).append(": ").append(reading.getValue().describe())
                    .append('\n');
        }
        return out.toString();
    }

    /** The rule of the evidence check's rounds for {@code ergebnis.json} ({@link EvidenceRounds}). */
    static JsonObject evidenceRule(BookRun.Settings settings) {
        EvidenceRounds rounds = settings.getEvidenceRounds();
        JsonObject rule = new JsonObject();
        rule.addProperty("aufrufeHoechstens", rounds.capOf(settings.getEvidenceCalls()));
        rule.addProperty("direkteBelege", rounds.getMinDirect());
        rule.addProperty("quellen", rounds.getMinSources());
        rule.addProperty("besteStufeHoechstens", rounds.getGoodTier());
        return rule;
    }

    /** The readings added up for {@code ergebnis.json}. */
    static JsonObject readingTotals(BookRun.Result result) {
        EvidenceRounds.Totals totals = EvidenceRounds.totals(result.getReadings().values());
        JsonObject out = new JsonObject();
        out.addProperty("fragen", totals.getQuestions());
        out.addProperty("aufrufe", totals.getCalls());
        out.addProperty("passagen", totals.getPassages());
        out.addProperty("modellAufrufe", totals.getModelCalls());
        out.addProperty("regelErfuellt", totals.getMet());
        out.addProperty("deckel", totals.getCapped());
        out.addProperty("korbErschoepft", totals.getExhausted());
        out.addProperty("urteileAusLetztemLauf", totals.getKept());
        out.addProperty("neuGeleseneTexte", totals.getFresh());
        return out;
    }

    /**
     * The sentences the mission report counts as claims of a maker, trader or association stated as a fact, for
     * {@code buch.alsTatsache} of {@code ergebnis.json}: as many as it counts ({@code bericht.saetze.alsTatsache}), in
     * the order of the text. Each as the sentence check judged it, with its section, where the book prints it (with
     * the book's numbers, or not at all) and the passages the claim comes from with their sources as the run rated
     * them. The mission report's own JSON holds no sentence text; this list is where the sentences stand.
     *
     * @param profiles the run's source ratings by source id, for the self-interest of each source
     */
    static JsonArray statedAsFact(MissionReport report, MissionReport.BookPlaces book,
                                  Map<String, SourceRating> profiles) {
        JsonArray lines = new JsonArray();
        for (MissionReport.FactLine line : report.getStatedAsFactLines()) {
            MissionReport.BookPlace place = book.placeOf(line.getSectionId(), line.getSentence());
            JsonObject entry = new JsonObject();
            entry.addProperty("abschnittId", line.getSectionId());
            entry.addProperty("abschnitt", line.getSectionTitle());
            entry.addProperty("abschnittImBuch", place.getSection());
            entry.addProperty("satz", line.getSentence());
            // empty while printed: the export's form of the sentence was not found in the book word for word
            entry.addProperty("satzImBuch", place.getSentence());
            entry.addProperty("gedruckt", place.isPrinted());
            entry.addProperty("urteil", line.getVerdict() == null ? "" : line.getVerdict().name());
            JsonArray sources = new JsonArray();
            for (MissionReport.FactSource source : line.getSources()) {
                SourceRating profile = profiles == null ? null : profiles.get(source.getSourceId());
                boolean rated = profile != null && profile.isOk();
                JsonObject s = new JsonObject();
                s.addProperty("marke", source.getMarker());
                s.addProperty("passageId", source.getPassageId());
                s.addProperty("quelleId", source.getSourceId());
                s.addProperty("nummerImBuch", book.numberOf(source.getSourceId()));
                s.addProperty("adresse", !source.getAddress().isEmpty() ? source.getAddress()
                        : profile == null || profile.getAddress() == null ? "" : profile.getAddress());
                s.addProperty("quellenart", source.getKind());
                s.addProperty("eigeninteresse", rated && profile.getSelfInterest() != null
                        ? profile.getSelfInterest().name() : "");
                sources.add(s);
            }
            entry.add("quellen", sources);
            lines.add(entry);
        }
        return lines;
    }

    /**
     * What the evidence check read of one question, into its line of {@code ergebnis.json}: the context-sized calls,
     * the passages, the model's attempts and why the reading stopped; nothing for a question it did not read.
     */
    static void readingFields(JsonObject line, EvidenceRounds.Reading reading) {
        if (reading == null) {
            return;
        }
        line.addProperty("belegAufrufe", reading.getCalls());
        line.addProperty("gelesenePassagen", reading.getPassages());
        line.addProperty("modellAufrufe", reading.getModelCalls());
        line.addProperty("lesungEnde", reading.getEnd().name());
        line.addProperty("urteileAusLetztemLauf", reading.getKept());
        line.addProperty("neuGeleseneTexte", reading.getFresh());
    }

    /**
     * {@code "Im Weidezaun gehalten: 4 Passagen mit direktem Beleg aus dem letzten Lauf, die die Quellenbewertung
     * dieses Laufs außerhalb sieht."} ({@link BookRun.Opening#getHeldInside()})
     */
    static String heldInsideSummary(int passages) {
        return "Im Weidezaun gehalten: " + count(passages, "Passage", "Passagen") + " mit direktem Beleg aus dem "
                + "letzten Lauf, die die Quellenbewertung dieses Laufs außerhalb sieht.";
    }

    /** {@code "Belegprüfung: 412 Urteile aus dem letzten Lauf übernommen, 96 Texte neu gelesen."} */
    static String keptVerdictsSummary(EvidenceRounds.Totals reading) {
        return "Belegprüfung: " + count(reading.getKept(), "Urteil", "Urteile") + " aus dem letzten Lauf übernommen, "
                + count(reading.getFresh(), "Text", "Texte") + " neu gelesen.";
    }

    /**
     * The line of the closing report on the tiers of the run (A17), {@code ""} when the run tiered each source by its
     * kind alone: the direct evidence by rank, and how many sources their self-interest or their host moved.
     */
    static String runTiersReport(BookRun.Result result) {
        SourceTiers.RunTiers tiers = result.getRunTiers();
        if (tiers == null || !tiers.isByHost()) {
            return "";
        }
        int[] moves = tiers.moves();
        return "- Nach den Rängen dieses Laufs (ein Rang je Host, der Rang der meisten seiner Seiten; eine Seite, deren "
                + "Herausgeber an ihrem Gegenstand verdient, zählt im dritten Rang): "
                + result.getEvidenceRunTiers().describeRanks() + ". " + count(moves[1], "Quelle", "Quellen")
                + " wegen Eigeninteresse und " + moves[2] + " wegen ihres Hosts zurückgestuft, " + moves[0]
                + " wegen ihres Hosts angehoben.\n";
    }

    /**
     * The line of the closing report on the sources the run capped at the second rank for their domain
     * ({@link SourceTiers#cappedHostOf}), with their hosts; {@code ""} without tiers of the run. It stands with and
     * without tiers by host, since the cap holds in both, and with 0 too, so a report says the rule was applied.
     */
    static String domainCapReport(BookRun.Result result) {
        SourceTiers.RunTiers tiers = result.getRunTiers();
        if (tiers == null) {
            return "";
        }
        List<String> hosts = tiers.getCappedHosts();
        return "- Rang begrenzt wegen Domain: " + count(tiers.getCapped(), "Quelle", "Quellen")
                + (hosts.isEmpty() ? "" : " (" + String.join(", ", hosts) + ")")
                + ". Als Gesetz, Norm oder Behörde bewertet, aber unter einer frei käuflichen Domain, die die Liste "
                + "bekannter Domains nicht als Behörde, Normgeber, Wissenschaft oder Verband nennt: höchstens zweiter "
                + "Rang.\n";
    }

    /** The figures of {@code ergebnis.json} on the tiers of the run: {@code belegeNachRangImLauf}. */
    static JsonObject runTierFigures(BookRun.Result result) {
        JsonObject figures = new JsonObject();
        SourceTiers.Shares shares = result.getEvidenceRunTiers();
        figures.addProperty("rangJeHost", result.getRunTiers().isByHost());
        figures.addProperty("direkteBelege", shares.total());
        for (int tier = 1; tier <= SourceTiers.TIERS; tier++) {
            figures.addProperty("rang" + tier, shares.count(tier));
            figures.addProperty("rang" + tier + "Prozent", shares.percent(tier));
        }
        int[] moves = result.getRunTiers().moves();
        figures.addProperty("wegenEigeninteresseZurueck", moves[1]);
        figures.addProperty("wegenHostZurueck", moves[2]);
        figures.addProperty("wegenHostAngehoben", moves[0]);
        figures.addProperty("hostsMitMehrerenRaengen", result.getRunTiers().getMixedHosts());
        figures.addProperty("rangBegrenztWegenDomain", result.getRunTiers().getCapped());
        JsonArray cappedHosts = new JsonArray();
        for (String host : result.getRunTiers().getCappedHosts()) {
            cappedHosts.add(host);
        }
        figures.add("rangBegrenztHosts", cappedHosts);
        return figures;
    }

    /**
     * What stands in {@code bericht.txt} behind the mission report and the question lines: the settings of the run
     * and what it did to the evidence and to the written text beyond what the mission report counts. The test
     * harness of the book run writes the same blocks, so its report reads like the app's.
     *
     * @param book the book the export made of the result, with what it counted on the way
     */
    static String closingReport(BookRun.Result result, SourceBasket basket, BookRun.Settings settings,
                                BookRunExport.Book book) {
        StringBuilder report = new StringBuilder(settingsReport(settings));
        report.append("\nBelege nach Art der Quelle\n- ").append(result.getEvidenceTiers().describe()).append(".\n");
        report.append(runTiersReport(result));
        report.append(domainCapReport(result));
        if (settings.isMissionLed()) {
            report.append(settings.isSourceTiers()
                    ? "- Die nächste Hälfte dessen, was die ersten Aufrufe einer Frage lesen, blieb in der Folge der "
                    + "Nähe, gleich welcher Quellenart; dahinter bekam jeder weitere Host einen Platz, die bessere "
                    + "Quellenart zuerst, dann folgte der Rest nach Nähe.\n"
                    : "- Die Passagen einer Frage wurden allein nach ihrer Nähe zur Frage geprüft.\n");
        }
        if (result.getOpening().isProfilesOffered()) {
            report.append("\n").append(keptProfilesSummary(result.getOpening())).append(KEPT_PROFILES_RULE)
                    .append('\n');
        }
        report.append(readingReport(result));
        report.append(heldReport(result.getOpening(), basket));
        report.append(statementlessReport(result.getOpening().getStatementless()));
        report.append(staleReport(result.getStalePassages(), basket));
        report.append(duplicatesReport(result.getDuplicates()));
        report.append(unprintedReport(result.getSections()));
        report.append(packReport(result.getSections()));
        report.append(writerReport(settings.getWriter(), result.getSections()));
        report.append(singleSourceReport(book.getFigureNotes(), book.getSingleSourceQuestions()));
        report.append(weaknessReport(result.getSections(), book.getWeaknesses()));
        return report.toString();
    }

    /**
     * The weaknesses of the text the books of 10.12.2026 showed, by kind: what the writer sent back for its shape and
     * put right ({@link com.aresstack.askai.research.planwriter.TextShape}), what the export put right, and what is
     * left in the printed book. Printed also with 0, so a kind not found reads as looked for.
     */
    static String weaknessReport(List<WrittenSection> sections, BookRunExport.Weaknesses weaknesses) {
        int back = 0;
        int fixed = 0;
        int[] runs = new int[7];
        for (WrittenSection section : sections) {
            back += section.getCounts().getOrDefault("formZurueck", 0);
            fixed += section.getCounts().getOrDefault("formBehoben", 0);
            runs[0] += section.getCounts().getOrDefault("gleicheAussageFolgen", 0);
            runs[1] += section.getCounts().getOrDefault("gleicheAussageSaetze", 0);
            runs[2] += section.getCounts().getOrDefault("gleicheAussageZusammengefasst", 0);
            runs[3] += section.getCounts().getOrDefault("gleicheAussageSaetzeWeniger", 0);
            runs[4] += section.getCounts().getOrDefault("gleicheAussageAufrufe", 0);
            runs[5] += section.getCounts().getOrDefault("gleicheAussageKontextGekuerzt", 0);
            runs[6] += section.getCounts().getOrDefault("gleicheAussageKontextZuGross", 0);
        }
        Map<String, Integer> shapes = shapeCounts(sections);
        return "\nTextschwächen\n- Sätze, die der Schreiber wegen ihrer Form neu fassen sollte (eine Aussage je "
                + "Quelle wiederholt, Rückbezug am Abschnittsanfang, zwei Satzbaupläne in einem): " + back
                + ", davon behoben: " + fixed
                + "\n- Folgen benachbarter Sätze, die eine Aussage je Quelle wiederholen, gefunden: " + runs[0]
                + " mit " + runs[1] + " Sätzen, dem Schreiber zum Zusammenfassen gegeben: " + runs[4]
                + (runs[0] > runs[4] ? " (nicht gegeben: " + (runs[0] - runs[4]) + ", weil ein Satz ungeprüft war, "
                + "nicht mehr dastand oder der Aufruf nicht passte; nicht gepasst: " + runs[6] + ")" : "")
                + (runs[5] > 0 ? " (Aufrufe gekürzt: " + runs[5] + ")" : "")
                + "; zusammengefasst (nur wo gedeckt): " + runs[2] + ", Sätze dadurch weniger: " + runs[3]
                + "; im Buch verblieben: " + weaknesses.getSameStatementRuns() + " mit "
                + weaknesses.getSameStatementSentences() + " Sätzen"
                + "\n- Quellen, die als Wort ihrer Adresse sprachen (\u201elaut Balkonkraftwerk\u201c), mit dem Namen "
                + "des Buchs genannt: " + weaknesses.getSitesNamed()
                + "\n- Rollen oder erfundene Sprecher statt der Quelle (\u201elaut einem Anbieter\u201c), durch den "
                + "Namen der Quelle ersetzt: " + weaknesses.getSpeakersNamed()
                + "\n- Sprecher, die eine zitierte Quelle wiedergibt, mit \u201e(zitiert nach \u2026)\u201c gekennzeichnet: "
                + weaknesses.getQuotesCredited()
                + "\n- Sprecher, die keine der zitierten Quellen sind, unverändert: " + weaknesses.getSpeakersLeft()
                + "\n- Sprecher, die ein Absatz für dieselbe Quelle erneut nannte, herausgenommen: "
                + weaknesses.getSpeakersOnce() + ", stehen geblieben, wo das Herausnehmen den Satz brechen könnte "
                + "oder die Nennung nicht genau ein Name der Quelle ist (etwa am Satzanfang, als Satzgegenstand, mit "
                + "einem Wort oder Zusatz hinter dem Namen oder in Klammern): " + weaknesses.getSpeakersRepeated()
                + "\n- Sätze, die mit \u201eSo\u201c und dem Namen einer zitierten Quelle begannen, mit \u201eLaut\u201c "
                + "begonnen: " + weaknesses.getSoOpenersTurned() + ", unverändert gelassen, wo \u201eLaut\u201c nicht "
                + "sicher liest (etwa vor einem Wort des Sagens oder Tuns, einem Komma oder \u201eund\u201c): "
                + weaknesses.getSoOpenersLeft()
                + "\n- Leere Einleitungen vor einem Doppelpunkt (\u201eZusätzliche Daten bestätigen diese Trends: Laut "
                + "\u2026\u201c), vom belegten Satz dahinter genommen: " + weaknesses.getLeadInsCut()
                + "\n- Abschnitte mit weniger als " + BookRunExport.MIN_SENTENCES + " Sätzen, in einen Nachbarn "
                + "eingefügt: " + weaknesses.getFolded()
                + "\n- Im Buch verbliebene Sätze, die eine Aussage je Quelle wiederholen: " + weaknesses.getRestated()
                + "\n- Im Buch verbliebene Abschnitte, deren erster Satz auf Früheres zeigt: "
                + weaknesses.getPointsBackAtStart()
                + "\n- Im Buch verbliebene Sätze mit zwei Satzbauplänen in einem: " + weaknesses.getBlended() + "\n"
                + shapeLine("Eine Aussage je Quelle wiederholt", PlanSectionWriter.SHAPE_RESTATES, shapes,
                weaknesses.getRestated())
                + shapeLine("Rückbezug am Abschnittsanfang", PlanSectionWriter.SHAPE_POINTS_BACK, shapes,
                weaknesses.getPointsBackAtStart())
                + shapeLine("Zwei Satzbaupläne in einem", PlanSectionWriter.SHAPE_BLENDED, shapes,
                weaknesses.getBlended())
                + "- Allein wegen der Form: " + shapes.getOrDefault("formNurAufrufe", 0) + " Neufassungen, "
                + shapes.getOrDefault("formNurPruefGefragt", 0) + " Fragen an die Satzprüfung, "
                + String.format(Locale.ROOT, "%.1f", shapes.getOrDefault("formNurMillis", 0) / 60000.0)
                + " Minuten (Summe über parallel geschriebene Abschnitte)\n";
    }

    /** The counts of the shape of sentences ({@code form…}) of all sections, summed. */
    static Map<String, Integer> shapeCounts(List<WrittenSection> sections) {
        Map<String, Integer> sums = new TreeMap<String, Integer>();
        for (WrittenSection section : sections) {
            for (Map.Entry<String, Integer> count : section.getCounts().entrySet()) {
                if (count.getKey().startsWith("form") && count.getValue() != null) {
                    sums.merge(count.getKey(), count.getValue(), Integer::sum);
                }
            }
        }
        return sums;
    }

    /** Why a rewrite of a sentence for its shape was not taken, by the name of its count. */
    private static final String[][] REFUSALS = {
            {"VerworfenFormBleibt", "Form bliebe"}, {"VerworfenDeckung", "schlechter gedeckt"},
            {"VerworfenFehlgeschlagen", "keine Antwort"}, {"VerworfenSatzgrenzen", "verschöbe die Satzgrenzen"},
            {"VerworfenSatzzeichen", "ohne Satzzeichen am Ende"}, {"VerworfenNichtGefunden", "Satz nicht gefunden"},
            {"VerworfenBuchstabe", "Quelle als Buchstabe"}, {"VerworfenWiederholung", "wiederholt einen anderen Satz"},
            {"VerworfenUnveraendert", "unverändert"}, {"VerworfenBelege", "andere Belege"},
            {"VerworfenMehrereSaetze", "mehrere Sätze"}, {"VerworfenUngueltig", "ungültig"}};

    /** One kind of shape: found in the drafts, sent back, put right, refused and why, left in the book. */
    private static String shapeLine(String label, String kind, Map<String, Integer> shapes, int left) {
        int refused = 0;
        StringBuilder why = new StringBuilder();
        for (String[] refusal : REFUSALS) {
            int n = shapes.getOrDefault(PlanSectionWriter.shapeCount(kind, refusal[0]), 0);
            if (n > 0) {
                refused += n;
                why.append(why.length() == 0 ? "" : ", ").append(refusal[1]).append(' ').append(n);
            }
        }
        return "- " + label + ": in den Entwürfen " + shapes.getOrDefault(PlanSectionWriter.shapeCount(kind, "Funde"), 0)
                + ", zum Schreiber zurück " + shapes.getOrDefault(PlanSectionWriter.shapeCount(kind, "Zurueck"), 0)
                + ", behoben " + shapes.getOrDefault(PlanSectionWriter.shapeCount(kind, "Behoben"), 0)
                + ", neu gefasst ohne die Form zu ändern "
                + shapes.getOrDefault(PlanSectionWriter.shapeCount(kind, "BehaltenFormBleibt"), 0)
                + ", verworfen " + refused + (why.length() == 0 ? "" : " (" + why + ")")
                + ", nicht zurück (ungeprüft) " + shapes.getOrDefault(PlanSectionWriter.shapeCount(kind,
                "NichtZurueck"), 0) + ", im Buch verblieben " + left + "\n";
    }

    /**
     * {@code zuschreibungen.md}: every sentence whose naming of a source the export changed, as the writer wrote it
     * and as the book prints it, with what the source list knows of the sources it cites; so a reader can weigh
     * whether the book reads better.
     */
    static String attributionChanges(String title, List<BookRunExport.AttributionChange> changes) {
        StringBuilder out = new StringBuilder("# Geänderte Zuschreibungen: ").append(title).append("\n\n");
        if (changes.isEmpty()) {
            return out.append("Der Export hat in keinem Satz die Nennung einer Quelle geändert.\n").toString();
        }
        out.append(count(changes.size(), "Satz", "Sätze")).append(", in denen der Export die Nennung einer Quelle ")
                .append("geändert hat: wie der Schreiber den Satz schrieb, wie das Buch ihn druckt, und was die ")
                .append("Quellenliste über die zitierten Quellen weiß.\n");
        String section = null;
        for (BookRunExport.AttributionChange change : changes) {
            if (!change.getSection().equals(section)) {
                section = change.getSection();
                out.append("\n## ").append(section).append("\n\n");
            }
            out.append("- ").append(String.join(", ", change.getKinds())).append('\n')
                    .append("  - vorher: ").append(change.getBefore()).append('\n')
                    .append("  - nachher: ").append(change.getAfter()).append('\n');
            for (String source : change.getSources()) {
                out.append("  - ").append(source).append('\n');
            }
        }
        return out.toString();
    }

    /** The most announcements of one source the report quotes. */
    private static final int STALE_PHRASES = 3;

    /** The passages set aside as saying nothing, counted by kind in the order of the first of each kind. */
    static Map<String, Integer> statementlessKinds(Map<String, String> statementless) {
        Map<String, Integer> kinds = new LinkedHashMap<String, Integer>();
        for (String kind : statementless.values()) {
            Integer count = kinds.get(kind);
            kinds.put(kind, count == null ? 1 : count + 1);
        }
        return kinds;
    }

    /**
     * The passages set aside before the run because they say nothing (navigation, a heading or a question alone, a
     * table of contents, the page frame), by kind; {@code ""} when none was.
     */
    static String statementlessReport(Map<String, String> statementless) {
        if (statementless.isEmpty()) {
            return "";
        }
        List<String> parts = new ArrayList<String>();
        for (Map.Entry<String, Integer> kind : statementlessKinds(statementless).entrySet()) {
            parts.add(kind.getValue() + " " + kind.getKey());
        }
        boolean one = statementless.size() == 1;
        return "\nPassagen ohne Aussage\n- " + statementless.size() + (one ? " Passage sagt" : " Passagen sagen")
                + " nichts, was ein Buch belegen kann, und " + (one ? "wurde" : "wurden")
                + " vor dem Lauf beiseitegelegt: " + String.join(", ", parts) + ".\n";
    }

    /**
     * The passages a kept verdict of direct evidence held inside the fence ({@link BookRun.Opening#getHeldInside()}),
     * for the report: per source its title (else its id), how many passages and why this run's source profile places
     * them outside. Empty when none was held.
     */
    static String heldReport(BookRun.Opening opening, SourceBasket basket) {
        Map<String, String> held = opening.getHeldInside();
        if (held.isEmpty()) {
            return "";
        }
        Map<String, String> titles = new LinkedHashMap<String, String>();
        for (SourceBasket.SourceRef source : basket == null ? new ArrayList<SourceBasket.SourceRef>()
                : basket.getSources()) {
            titles.put(source.getSourceId(), source.getTitle() == null ? "" : source.getTitle().trim());
        }
        Map<String, Integer> passages = new LinkedHashMap<String, Integer>();
        Map<String, Set<String>> reasons = new LinkedHashMap<String, Set<String>>();
        for (BookRun.BasketPassage passage : opening.getPassages()) {
            String reason = held.get(passage.getPassageId());
            if (reason != null) {
                String source = passage.getSourceId();
                passages.put(source, passages.containsKey(source) ? passages.get(source) + 1 : 1);
                if (!reasons.containsKey(source)) {
                    reasons.put(source, new LinkedHashSet<String>());
                }
                reasons.get(source).add(reason.endsWith(".") ? reason.substring(0, reason.length() - 1) : reason);
            }
        }
        boolean one = held.size() == 1;
        StringBuilder report = new StringBuilder("\nIm Weidezaun gehalten\n- ")
                .append(count(held.size(), "Passage", "Passagen"))
                .append(one ? " liegt" : " liegen").append(" nach der Quellenbewertung dieses Laufs außerhalb des "
                        + "Weidezauns und ").append(one ? "blieb" : "blieben").append(" doch darin: Die Belegprüfung "
                        + "des letzten Laufs fand in ").append(one ? "ihrem Text" : "ihren Texten")
                .append(" einen direkten Beleg zu einer Frage dieses Laufs, und ein direkter Beleg bleibt Beleg seiner "
                        + "Frage, solange seine Passage im Korb liegt:\n");
        for (Map.Entry<String, Integer> source : passages.entrySet()) {
            String title = titles.get(source.getKey());
            report.append("- ").append(title == null || title.isEmpty() ? source.getKey() : title).append(": ")
                    .append(count(source.getValue(), "Passage", "Passagen")).append(" (")
                    .append(String.join("; ", reasons.get(source.getKey()))).append(")\n");
        }
        return report.toString();
    }

    /**
     * The passages left out as out of date, for the report; {@code ""} when none was. Per source its title (else
     * its id), the number of its passages and the words that announce the date, so that a reader can see why.
     */
    static String staleReport(List<StalePassages.Dropped> stale, SourceBasket basket) {
        if (stale.isEmpty()) {
            return "";
        }
        Map<String, String> titles = new LinkedHashMap<String, String>();
        for (SourceBasket.SourceRef source : basket == null ? new ArrayList<SourceBasket.SourceRef>()
                : basket.getSources()) {
            titles.put(source.getSourceId(), source.getTitle() == null ? "" : source.getTitle().trim());
        }
        Map<String, List<StalePassages.Dropped>> bySource = new LinkedHashMap<String, List<StalePassages.Dropped>>();
        for (StalePassages.Dropped dropped : stale) {
            List<StalePassages.Dropped> list = bySource.get(dropped.getSourceId());
            if (list == null) {
                list = new ArrayList<StalePassages.Dropped>();
                bySource.put(dropped.getSourceId(), list);
            }
            list.add(dropped);
        }
        boolean one = stale.size() == 1;
        StringBuilder report = new StringBuilder("\nVeraltete Passagen\n- ").append(stale.size())
                .append(one ? " Passage kündigt" : " Passagen kündigen")
                .append(" ein Datum als bevorstehend an, das vor dem Tag des Laufs liegt. ")
                .append(one ? "Sie wurde nicht geprüft und ist" : "Sie wurden nicht geprüft und sind")
                .append(" weder Beleg noch Hinweis:\n");
        for (Map.Entry<String, List<StalePassages.Dropped>> source : bySource.entrySet()) {
            String title = titles.get(source.getKey());
            Set<String> phrases = new LinkedHashSet<String>();
            for (StalePassages.Dropped dropped : source.getValue()) {
                if (phrases.size() < STALE_PHRASES) {
                    phrases.add('„' + dropped.getPhrase() + '“');
                }
            }
            report.append("- ").append(title == null || title.isEmpty() ? source.getKey() : title).append(": ")
                    .append(count(source.getValue().size(), "Passage", "Passagen")).append(" (")
                    .append(String.join(", ", phrases)).append(")\n");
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
        /** The line that offers the follow-up research for the questions left open; empty when none is. */
        String gaps = "";
        /** What the follow-up research of the last run changed per question ({@link FollowUpEffect}); or empty. */
        String effect = "";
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
        String effect = report.effect.isEmpty() ? "" : "\n" + report.effect;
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
                    + "\n" + report.figures + effect + "\n" + where, null);
        }
        String head = "Buchlauf abgeschlossen: „" + report.title + "“\n";
        // what the follow-up research changed describes this run, wherever its files land
        String tail = "\n" + report.figures + "\nDaneben im selben Ordner: " + REPORTS + effect;
        try {
            put(folder, report.files);
            File book = new File(folder, BOOK);
            // the follow-up research reads this folder only: its offer only when the run's files landed here
            return new Outcome(Outcome.Kind.FERTIG, head + "Buch: " + book.getAbsolutePath() + tail
                    + (report.gaps.isEmpty() ? "" : "\n" + report.gaps), book);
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
                        + " ließ sich nicht schreiben (" + second.reason() + ").\n" + report.figures + effect,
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

    /**
     * The book and its reports as texts and the lines of the summary; nothing is written here.
     *
     * @param repeated the attempts made again after a failed one ({@link Guarded}); the steps count such a call
     *                 once, by its last attempt
     * @param calmed   how often the run went on with one call at a time because the model service dropped calls
     *                 ({@link Run})
     */
    private static Report report(BookRun.Result result, WorkspaceBasket basket, BookRun.Settings settings,
                                 Models models, int repeated, int calmed, FollowUpEffect.Before followUp) {
        Report out = new Report();
        // what the follow-up research of the last run changed for the questions it searched for
        // with the evidence and the reading of this run: a change may come from reading deeper, not from the search
        // (settings() keeps the check's default passage length, by which it keys a text)
        FollowUpEffect effect = followUp == null ? null : followUp.after(result, basket, settings,
                EvidenceBundleJudge.Options.defaults().getPassageChars());
        String title = basket.getTitle().isEmpty() ? result.getOpening().getTitle() : basket.getTitle();
        if (title.isEmpty()) {
            title = "Buch";
        }

        int words = 0;
        int written = 0;
        Set<String> cited = new LinkedHashSet<String>();
        for (WrittenSection section : result.getSections()) {
            // written is what the book prints: a section whose every sentence the check found uncovered, or none of
            // which cites a passage, leaves no text in the export, and a run of such sections alone is no book (it
            // must not replace an earlier one); its words are those the book prints
            String printed = section.isOk() ? BookRunExport.withoutUncovered(section) : "";
            if (printed.isEmpty()) {
                continue;
            }
            written++;
            words += printedWords(printed);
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
        BookRunExport.Book book = BookRunExport.book(basket.getTitle(), result, basket.getBasket(),
                basket.getLanguage());
        out.files.put(BOOK, book.getMarkdown());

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
                    questions.append(" → Abschnitt „").append(book.headingOf(line)).append('“');
                }
                if (line.getDirectSources() > 0) {
                    questions.append(", direkte Belege aus ").append(count(line.getDirectSources(), "Quelle",
                            "Quellen"));
                }
                if (!line.getReason().isEmpty()) {
                    questions.append(" (").append(line.getReason()).append(')');
                }
                questions.append('\n');
            }
            questions.append('\n');
        }
        out.files.put(QUESTIONS, questions.toString());

        // bericht.txt: the mission report, then the questions line by line; a sentence it lists as a claim stated as
        // a fact says where the book prints it
        StringBuilder report = new StringBuilder(result.getReport().text(ZoneId.systemDefault(), book));
        report.append("\n\nFragen des Buchs\n");
        for (BookRun.QuestionLine line : result.getQuestionLines()) {
            report.append("- ").append(line.getQuestion().getId()).append(' ').append(line.getState()).append(": ")
                    .append(line.getQuestion().getText())
                    .append(line.getSection().isEmpty() ? "" : " → " + book.headingOf(line))
                    .append(line.getReason().isEmpty() ? "" : " (" + line.getReason() + ")").append('\n');
        }
        if (effect != null) {
            report.append('\n').append(effect.text(Integer.MAX_VALUE)).append('\n');
        }
        // the settings of the run and what it did to the evidence and to the written text
        report.append(closingReport(result, basket.getBasket(), settings, book));
        out.files.put(REPORT, report.toString());

        // zuschreibungen.md: every sentence whose naming of a source the export changed, before and after
        out.files.put(ATTRIBUTIONS, attributionChanges(title, book.getAttributionChanges()));

        // ergebnis.json: the figures
        JsonObject json = new JsonObject();
        json.addProperty("titel", title);
        json.addProperty("sprache", basket.getLanguage());
        json.addProperty("zielWoerter", basket.getTargetWords());
        json.addProperty("verlangtMinWoerter", settings.getRequestedMinWords());
        json.addProperty("verlangtMaxWoerter", settings.getRequestedMaxWords());
        JsonObject run = new JsonObject();
        run.addProperty("auftragsgefuehrt", settings.isMissionLed());
        run.addProperty("belegAufrufe", settings.getEvidenceCalls());
        run.add("belegRegel", evidenceRule(settings));
        run.addProperty("quellenrang", settings.isSourceTiers());
        run.addProperty("rangJeHost", settings.isHostTiers());
        run.addProperty("doppelteEntfernen", settings.isDuplicatesDropped());
        run.addProperty("veralteteAuslassen", settings.isStaleDropped());
        run.addProperty("ohneAussageAuslassen", settings.isStatementlessDropped());
        run.addProperty("kapazitaet", models.capacity);
        run.addProperty("kontextTokens", models.contextTokens);
        run.addProperty("gliederungAusLetztemLauf", result.getOpening().isKept());
        run.addProperty("urteileAusLetztemLauf", EvidenceRounds.totals(result.getReadings().values()).getKept());
        run.addProperty("steckbriefeAusLetztemLauf", result.getOpening().getProfilesKept().size());
        run.addProperty("steckbriefeNeu", result.getOpening().getProfilesDrawn());
        run.addProperty("steckbriefeOhneErgebnis", result.getOpening().getProfilesFailed());
        run.addProperty("modell", models.research.modelName());
        run.addProperty("schreibModell", models.writer.modelName());
        run.addProperty("pruefModell", models.check.modelName());
        json.add("lauf", run);
        JsonObject stock = new JsonObject();
        stock.addProperty("quellen", basket.getBasket().getSources().size());
        stock.addProperty("passagen", basket.getPassageCount());
        stock.addProperty("passagenAusserhalbWeidezaun", result.getOpening().getSetAside().size());
        stock.addProperty("passagenImWeidezaunGehalten", result.getOpening().getHeldInside().size());
        stock.addProperty("passagenVeraltet", result.getStalePassages().size());
        stock.addProperty("passagenOhneAussage", result.getOpening().getStatementless().size());
        JsonObject statementlessKinds = new JsonObject();
        for (Map.Entry<String, Integer> kind : statementlessKinds(result.getOpening().getStatementless()).entrySet()) {
            statementlessKinds.addProperty(kind.getKey(), kind.getValue());
        }
        stock.add("passagenOhneAussageNachArt", statementlessKinds);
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
        figures.addProperty("abschnitteGliederung", outlineSections(result));
        JsonArray withoutText = new JsonArray();
        for (String section : withoutText(result)) {
            withoutText.add(section);
        }
        figures.add("abschnitteOhneText", withoutText);
        figures.addProperty("zitierteQuellen", cited.size());
        figures.addProperty("zitiertAusserhalbWeidezaun", result.getCitedOutsideFence());
        figures.addProperty("doppelteSaetzeEntfernt", result.getDuplicates().size());
        figures.addProperty("prozentangabenMitQuellenzusatz", book.getFigureNotes());
        figures.addProperty("fragenAusEinerQuelle", book.getSingleSourceQuestions());
        JsonObject weak = new JsonObject();
        BookRunExport.Weaknesses weaknesses = book.getWeaknesses();
        weak.addProperty("quellenwortErsetzt", weaknesses.getSitesNamed());
        weak.addProperty("sprecherErsetzt", weaknesses.getSpeakersNamed());
        weak.addProperty("zitiertNach", weaknesses.getQuotesCredited());
        weak.addProperty("sprecherOffen", weaknesses.getSpeakersLeft());
        weak.addProperty("sprecherImAbsatzHerausgenommen", weaknesses.getSpeakersOnce());
        weak.addProperty("sprecherImAbsatzWiederholt", weaknesses.getSpeakersRepeated());
        weak.addProperty("einleitungVorDoppelpunktEntfernt", weaknesses.getLeadInsCut());
        weak.addProperty("soAmSatzanfangAlsLaut", weaknesses.getSoOpenersTurned());
        weak.addProperty("soAmSatzanfangBelassen", weaknesses.getSoOpenersLeft());
        weak.addProperty("abschnitteEingefuegt", weaknesses.getFolded());
        weak.addProperty("aussageJeQuelle", weaknesses.getRestated());
        weak.addProperty("gleicheAussageFolgenImBuch", weaknesses.getSameStatementRuns());
        weak.addProperty("gleicheAussageSaetzeImBuch", weaknesses.getSameStatementSentences());
        weak.addProperty("rueckbezugAmAnfang", weaknesses.getPointsBackAtStart());
        weak.addProperty("zweiSatzbauplaene", weaknesses.getBlended());
        weak.addProperty("zuschreibungenGeaendert", book.getAttributionChanges().size());
        JsonObject shapeFigures = new JsonObject();
        for (Map.Entry<String, Integer> count : shapeCounts(result.getSections()).entrySet()) {
            shapeFigures.addProperty(count.getKey(), count.getValue());
        }
        weak.add("satzform", shapeFigures);
        figures.add("textschwaechen", weak);
        JsonObject tiers = new JsonObject();
        tiers.addProperty("direkteBelege", result.getEvidenceTiers().total());
        for (int tier = 1; tier <= SourceTiers.TIERS; tier++) {
            tiers.addProperty("rang" + tier, result.getEvidenceTiers().count(tier));
            tiers.addProperty("rang" + tier + "Prozent", result.getEvidenceTiers().percent(tier));
        }
        figures.add("belegeNachQuellenrang", tiers);
        figures.add("belegeNachRangImLauf", runTierFigures(result));
        // every cited source as the run rated it: the run keeps its ratings only in memory, and without them the
        // sentences of the book cannot be told apart by the kind of source they cite
        JsonArray sources = new JsonArray();
        Map<String, SourceRating> profiles = result.getOpening().getProfiles();
        for (String id : cited) {
            SourceRating profile = profiles.get(id);
            boolean rated = profile != null && profile.isOk() && profile.getKind() != null;
            JsonObject source = new JsonObject();
            source.addProperty("quelleId", id);
            source.addProperty("adresse", profile == null ? "" : profile.getAddress());
            source.addProperty("quellenart", rated ? profile.getKind().name() : "");
            // the rater's own answer (JA, NEIN, UNKLAR) under the name the rating log gives it, and whether the
            // writer is told to name the source as the speaker (a maker, seller or association)
            source.addProperty("eigeninteresse", rated && profile.getSelfInterest() != null
                    ? profile.getSelfInterest().name() : "");
            source.addProperty("zuschreibungVerlangt", rated && profile.needsAttribution());
            source.addProperty("rang", SourceTiers.tierOf(profile));
            source.addProperty("rangImLauf", result.getRunTiers().tierOf(id));
            source.addProperty("rangBegrenztWegenDomain", result.getRunTiers().isCapped(id));
            sources.add(source);
        }
        figures.add("quellen", sources);
        figures.add("alsTatsache", statedAsFact(result.getReport(), book, profiles));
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
            // the heading the book prints it under: a section of too few sentences stands under its neighbour's
            q.addProperty("abschnittImBuch", book.headingOf(line));
            q.addProperty("grund", line.getReason());
            q.addProperty("belegt", line.getDirect());
            q.addProperty("belegtQuellen", line.getDirectSources());
            q.addProperty("hinweise", line.getLeads());
            q.addProperty("ohneUrteil", line.getFailed());
            readingFields(q, result.getReadings().get(line.getQuestion().getId()));
            lines.add(q);
        }
        json.add("fragen", lines);
        json.add("lesung", readingTotals(result));
        // the outline and questions with their verdicts, so the next run of this mission and fence can take them
        KeptOutline keep = settings.isMissionLed() ? KeptOutline.of(result.getOpening(), settings.getLanguage(),
                BookRun.outlineSections(settings.getTargetWords()), models.research.modelName(),
                models.boundResearchModel) : null;
        if (keep != null) {
            json.add(KeptOutline.KEY, keep.toJson());
            // the verdicts of the check beside it, for the next run that takes this outline; the result names them
            Map<String, String> wording = new LinkedHashMap<String, String>();
            for (BookRun.Question question : result.getOpening().getQuestions()) {
                wording.put(question.getId(), question.getText());
            }
            String verdicts = KeptVerdicts.of(wording, result.getVerdicts(), settings.getKeptVerdicts(),
                    models.boundResearchModel, settings.getLanguage(), settings.getEvidencePassageChars())
                    .toJsonText();
            out.files.put(KeptVerdicts.FILE, verdicts);
            run.addProperty(KeptVerdicts.CHECKSUM_KEY, KeptVerdicts.sha256(verdicts));
            // the source profiles beside them: the next run that takes this outline keeps a source on its side of
            // the fence as long as its request is unchanged
            String keptProfiles = KeptProfiles.of(result.getOpening().getProfiles(),
                    result.getOpening().getProfileRequests(), settings.getKeptProfiles(), models.boundResearchModel,
                    settings.getLanguage()).toJsonText();
            out.files.put(KeptProfiles.FILE, keptProfiles);
            run.addProperty(KeptProfiles.CHECKSUM_KEY, KeptVerdicts.sha256(keptProfiles));
        }
        if (effect != null) {
            json.add(FollowUpEffect.KEY, effect.toJson());
        }
        json.add("schritte", steps);
        json.addProperty("aufrufe", calls);
        json.addProperty("fehlgeschlageneAufrufe", failedCalls);
        json.addProperty("wiederholteVersuche", repeated);
        json.addProperty("phasenMitEinemAufruf", calmed);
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
        List<String> untold = withoutText(result);
        int outline = outlineSections(result);
        StringBuilder text = new StringBuilder();
        text.append("Umfang: ").append(count(words, "Wort", "Wörter")).append(" in ")
                .append(outline > 0 ? (untold.isEmpty() ? count(outline, "Abschnitt", "Abschnitten")
                        + " der Gliederung" : (outline - untold.size()) + " von " + count(outline,
                        "Abschnitt", "Abschnitten") + " der Gliederung; ohne Text: " + quoted(untold))
                        : written == planned ? count(written, "Abschnitt", "Abschnitten")
                        : written + " von " + count(planned, "geplantem Abschnitt", "geplanten Abschnitten"))
                .append(outline > 0 && !untold.isEmpty() ? ";" : ",").append(" ").append(count(cited.size(), "zitierte Quelle", "zitierte Quellen")).append(" von ")
                .append(basket.getBasket().getSources().size()).append(" im Korb.\n");
        text.append("Fragen: ").append(coverage(states)).append(".\n");
        if (result.getOpening().isKept()) {
            text.append(KEPT_SUMMARY).append('\n');
        }
        EvidenceRounds.Totals reading = EvidenceRounds.totals(result.getReadings().values());
        if (reading.getKept() > 0) {
            text.append(keptVerdictsSummary(reading)).append('\n');
        }
        if (result.getOpening().isProfilesOffered()) {
            text.append(keptProfilesSummary(result.getOpening())).append('\n');
        }
        if (!result.getOpening().getHeldInside().isEmpty()) {
            text.append(heldInsideSummary(result.getOpening().getHeldInside().size())).append('\n');
        }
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
        if (calmed > 0) {
            text.append(" Phasen mit einem Aufruf zur Zeit nach abgebrochenen Modellaufrufen: ").append(calmed)
                    .append('.');
        }
        if (repeated > 0) {
            // not among the calls: a call made again counts once, so a run that lost none can still have waited
            text.append(" Wiederholte Versuche nach ausgefallenen Modellaufrufen: ").append(repeated).append('.');
        }
        out.title = title;
        out.written = written;
        out.figures = text.toString();
        out.gaps = gapsLine(result.getQuestionLines());
        out.effect = effect == null ? "" : effect.text(FollowUpEffect.CHAT_LINES);
        return out;
    }

    /**
     * The offer of the follow-up research ({@code /research-book-gaps}) for the questions this run left without
     * direct evidence or answered from one source ({@link OpenQuestions#kindOf}); empty when there are none.
     */
    static String gapsLine(List<BookRun.QuestionLine> lines) {
        int without = 0;
        int single = 0;
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (BookRun.QuestionLine line : lines) {
            // the rule of the command itself: a question of the same wording counts once, one without none
            OpenQuestions.Kind kind = OpenQuestions.counted(line.getQuestion().getText(), line.getState().name(),
                    line.getDirect(), line.getDirectSources(), seen);
            if (kind == OpenQuestions.Kind.OHNE_BELEG) {
                without++;
            } else if (kind == OpenQuestions.Kind.EINE_QUELLE) {
                single++;
            }
        }
        if (without + single == 0) {
            return "";
        }
        StringBuilder text = new StringBuilder("Nachrecherche: ");
        if (without > 0) {
            text.append(count(without, "Frage", "Fragen")).append(" ohne direkten Beleg");
        }
        if (single > 0) {
            text.append(without > 0 ? ", " : "").append(count(single, "Frage", "Fragen"))
                    .append(" aus nur einer Quelle");
        }
        return text.append(". /research-book-gaps sucht Quellen dafür; du gibst die Funde frei, dann schreibt "
                + "/start-book-run das Buch mit denselben Fragen erneut.").toString();
    }

    /** The sections of the outline of a run led by the mission; 0 for a run the basket led. */
    static int outlineSections(BookRun.Result result) {
        int n = 0;
        for (BookRun.Group group : result.getOpening().getGroups()) {
            n += group.getChapterId().isEmpty() ? 0 : 1;
        }
        return n;
    }

    /**
     * The titles of the sections of the outline the book prints no text for, in the order of the outline (round 4 of
     * 11.12.2026: the summary said 19 sections in both books, and nowhere that one of the 20 was left without text,
     * let alone which): a section the plan left out (none of its questions has direct evidence) or one whose text the
     * writer or the check lost. A section folded into its neighbour has text. Empty for a run the basket led.
     */
    static List<String> withoutText(BookRun.Result result) {
        Map<String, com.aresstack.askai.research.sectionplan.SectionPlan.Section> plan =
                new LinkedHashMap<String, com.aresstack.askai.research.sectionplan.SectionPlan.Section>();
        for (com.aresstack.askai.research.sectionplan.SectionPlan.Section section : result.getPlan().getSections()) {
            plan.put(section.getId(), section);
        }
        Set<String> told = new LinkedHashSet<String>();
        for (WrittenSection section : result.getSections()) {
            com.aresstack.askai.research.sectionplan.SectionPlan.Section planned = plan.get(section.getSectionId());
            if (planned == null || !section.isOk() || BookRunExport.withoutUncovered(section).isEmpty()) {
                continue;
            }
            told.add(planned.getTopicId());
            told.addAll(planned.getTopicIds());
        }
        List<String> out = new ArrayList<String>();
        for (BookRun.Group group : result.getOpening().getGroups()) {
            if (!group.getChapterId().isEmpty() && !told.contains(group.getId())) {
                out.add(group.getTitle().isEmpty() ? group.getId() : group.getTitle());
            }
        }
        return out;
    }

    /** {@code „A“, „B“}. */
    private static String quoted(List<String> titles) {
        List<String> out = new ArrayList<String>();
        for (String title : titles) {
            out.add("„" + title + "“");
        }
        return String.join(", ", out);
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

    /**
     * A model of a run. Once the run is stopped it answers every call at once as failed, without the model. A call
     * that fails because the model service did not answer is made again, since a local model service that restarts
     * (it does when its host runs out of memory) is back after seconds and a section must not be lost to it: a
     * provider failure up to {@value #PROVIDER_REPEATS} times, after {@value #FIRST_WAIT_MILLIS} and
     * {@value #SECOND_WAIT_MILLIS} ms; an empty answer once, at once. The two are counted apart, so a provider
     * failure behind an empty answer still has both its waits. Not repeated, because the same call would end the
     * same way: a time-out, an answer cut off at its budget (one whose budget went into reasoning is cut off too),
     * and a refusal of the model port that no waiting changes ({@link #REFUSALS}). After {@value #GIVE_UP_AFTER}
     * calls in a row that still ended in a provider failure after their repeats, nothing is repeated until a call
     * succeeds again, so that a service that is down for good does not cost the run a minute per call; a call that
     * only came back empty says nothing about the service and is not among them. When that happens before any call
     * of the run was answered, the run ends there ({@link Run#down}).
     * <p>
     * Every attempt tells the run how it came back, and in a run the model service drops calls of, a call is made
     * in the one turn of the run ({@link Run}): it takes the turn before its next attempt and keeps it until it is
     * over, also through the wait before a repeat, so that no other call goes to a service that is not back yet.
     * Waiting for the turn is no failure: nothing is counted and no attempt is announced until the turn is there. A
     * stop meanwhile ends the call like any call of a stopped run.
     */
    static final class Guarded implements MainModelChat {
        static final int PROVIDER_REPEATS = 2;
        static final int EMPTY_REPEATS = 1;
        static final long FIRST_WAIT_MILLIS = 10_000L;
        static final long SECOND_WAIT_MILLIS = 45_000L;
        static final int GIVE_UP_AFTER = 3;
        /**
         * The refusals of the model port the same call meets again: no model behind the slot, a context the model
         * does not have, no free place within the port's own wait (which the repeat would wait out again), a closed
         * port, a cancelled call. Every other kind (the endpoint unreachable, an error of the provider) may pass.
         */
        static final Set<ModelFailure.Kind> REFUSALS = EnumSet.of(ModelFailure.Kind.NO_BINDING,
                ModelFailure.Kind.CONTEXT_TOO_LARGE, ModelFailure.Kind.CAPACITY_TIMEOUT,
                ModelFailure.Kind.PORT_CLOSED, ModelFailure.Kind.CANCELLED);
        /** The kind of a failure of the model port as {@link PortMainModelChat} writes it into the detail. */
        private static final Pattern PORT_KIND = Pattern.compile("^main-model call failed: ([A-Z_]+)(?![A-Za-z_])");

        private interface Call {
            MainModelChatResult once();
        }

        private final MainModelChat chat;
        private final Run run;

        Guarded(MainModelChat chat, Run run) {
            this.chat = chat;
            this.run = run;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return repeated(() -> chat.complete(messages, temperature, maxOutputTokens));
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            return repeated(() -> chat.completeJson(messages, temperature, maxOutputTokens, schemaJson));
        }

        private MainModelChatResult repeated(Call call) {
            if (run.stopped) {
                return stopped();
            }
            MainModelChatResult result = null;
            int providerRepeats = 0;
            int emptyRepeats = 0;
            String follows = null;
            boolean turn = false;
            try {
                while (true) {
                    if (!turn) {
                        try {
                            turn = run.takeTurn();
                        } catch (InterruptedException interrupted) {
                            // like an interrupt during the wait before a repeat: no attempt follows
                            Thread.currentThread().interrupt();
                            return run.stopped ? stopped() : result != null ? result : MainModelChatResult.failure(
                                    MainModelChatResult.Status.PROVIDER_FAILURE,
                                    "book run: interrupted before the call");
                        }
                    }
                    if (run.stopped) {
                        return stopped();
                    }
                    if (follows != null) {
                        // said once the waits are over: a stop or an interrupt during them means that no attempt
                        // follows
                        run.log.accept(follows);
                        run.repeated.incrementAndGet();
                    }
                    result = call.once();
                    if (result == null || run.stopped) {
                        break; // a call the stop aborted says nothing about the model service
                    }
                    boolean provider = result.getStatus() == MainModelChatResult.Status.PROVIDER_FAILURE
                            && !refused(result);
                    boolean empty = result.getStatus() == MainModelChatResult.Status.INVALID_RESPONSE
                            && !cutOff(result);
                    if (provider) {
                        run.dropped(providerRepeats > 0);
                    } else if (result.isOk()) {
                        run.answered();
                    } else if (result.getStatus() == MainModelChatResult.Status.TIMEOUT) {
                        run.timedOut();
                    }
                    if (result.isOk() || run.givenUp.get() >= GIVE_UP_AFTER
                            || !(provider && providerRepeats < PROVIDER_REPEATS)
                            && !(empty && emptyRepeats < EMPTY_REPEATS)) {
                        break;
                    }
                    if (provider && !run.waited(providerRepeats == 0 ? FIRST_WAIT_MILLIS : SECOND_WAIT_MILLIS)) {
                        return run.stopped ? stopped() : result;
                    }
                    follows = "book run: a call of " + chat.modelName() + " failed (" + result.getStatus()
                            + "), attempt " + (providerRepeats + emptyRepeats + 2) + " follows";
                    if (provider) {
                        providerRepeats++;
                    } else {
                        emptyRepeats++;
                    }
                }
            } finally {
                // however the call ends, also with an exception of the chat: a turn that stayed taken would leave
                // every further call of the run waiting
                if (turn) {
                    run.giveTurn();
                }
            }
            if (result != null && result.isOk()) {
                run.givenUp.set(0);
                run.everAnswered = true;
            } else if (providerRepeats > 0 && result != null
                    && result.getStatus() == MainModelChatResult.Status.PROVIDER_FAILURE) {
                if (run.givenUp.incrementAndGet() >= GIVE_UP_AFTER) {
                    run.down(result.getDetail());
                }
            }
            return result;
        }

        /** Whether a provider failure is a refusal of the model port that the same call meets again. */
        private static boolean refused(MainModelChatResult result) {
            Matcher kind = PORT_KIND.matcher(result.getDetail() == null ? "" : result.getDetail());
            if (!kind.find()) {
                return false;
            }
            for (ModelFailure.Kind refusal : REFUSALS) {
                if (refusal.name().equals(kind.group(1))) {
                    return true;
                }
            }
            return false;
        }

        /**
         * An answer that ended at its token budget: by its metrics, or by the words of a chat that gives none. The
         * model port reports an answer whose whole budget went into reasoning as "reasoning only", with no reason
         * why it ended.
         */
        private static boolean cutOff(MainModelChatResult result) {
            String detail = result.getDetail() == null ? "" : result.getDetail();
            return result.isCutOff() || detail.contains("cut off") || detail.contains("reasoning only");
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
