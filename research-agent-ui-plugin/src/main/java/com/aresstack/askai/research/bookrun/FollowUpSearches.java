package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.scope.TypedBlacklist;
import com.aresstack.askai.research.lead.LeadTask;
import com.aresstack.askai.research.lead.SearchStrategy;
import com.aresstack.askai.research.memory.LeadDecision;
import com.aresstack.askai.research.memory.ResearchMemory;
import com.aresstack.askai.research.memory.ResearchQuestion;
import com.aresstack.askai.research.memory.SearchRecord;
import com.aresstack.askai.research.plan.SearchHygiene;
import com.aresstack.askai.research.plan.SearchKeywords;
import com.aresstack.askai.research.plan.SourcePreference;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.searchplanner.PlannedSearch;
import com.aresstack.askai.research.searchplanner.Rejection;
import com.aresstack.askai.research.searchplanner.RoundPlan;
import com.aresstack.askai.research.searchplanner.SearchPlanner;
import com.aresstack.askai.research.searchplanner.TaskPlan;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The searches of a follow-up research ({@code /research-book-gaps}): the open questions of the last book run
 * ({@link OpenQuestions}) become web searches for the app's search plan.
 *
 * <p>The search planner (component 3, slot {@code phase.research.planner}) writes them: one task per question with
 * the standard strategy and a short instruction (sources that answer the question directly; for a question answered
 * from one source, a second, independent source). It sees every earlier search of the workspace as a search not to
 * repeat. A question without a usable search of the model gets one search from the key words of its wording and the
 * book's subject ({@link SearchKeywords#gapQuery}, as a writer's gap), so a model that is down or answers nothing
 * usable still leaves a search per question; the origin of every search is kept ({@link Origin}).</p>
 *
 * <p>The notes of a plan are German, as every chat line of the follow-up research.</p>
 *
 * <p>Every search passes the search hygiene against the workspace's earlier searches, the searches taken before it
 * and the blacklist ({@link SearchHygiene}); the search plan checks it once more before it runs. A question without
 * direct evidence gets up to {@link #PER_OPEN_QUESTION} searches, one answered from one source
 * {@link #PER_SINGLE_SOURCE_QUESTION}; first every question gets one, then the second ones follow, until
 * {@link #MAX_SEARCHES}. So only the first {@link #MAX_SEARCHES} questions are planned at all; the others are named
 * in a note.</p>
 */
public final class FollowUpSearches {

    /** The phase every follow-up search carries in the search plan: its own source budget, its own tag. */
    public static final String PHASE = "nachrecherche";
    /** The most searches one follow-up research plans. */
    public static final int MAX_SEARCHES = 30;
    /** Searches for a question without direct evidence. */
    public static final int PER_OPEN_QUESTION = 2;
    /** Searches for a question answered from one source. */
    public static final int PER_SINGLE_SOURCE_QUESTION = 1;
    /** The id of the memory's stand-in question that holds the workspace's earlier searches (never a task). */
    static final String EARLIER = "BISHER";

    /** Who wrote a search. */
    public enum Origin {
        /** The search planner. */
        MODELL,
        /** The key words of the question and the book's subject, without a model. */
        STICHWORTE
    }

    /** One planned search for one question. Immutable. */
    public static final class Search {
        private final OpenQuestions.Question question;
        private final String query;
        private final String purpose;
        private final Origin origin;

        Search(OpenQuestions.Question question, String query, String purpose, Origin origin) {
            this.question = question;
            this.query = query;
            this.purpose = purpose == null ? "" : purpose.trim();
            this.origin = origin;
        }

        public OpenQuestions.Question getQuestion() {
            return question;
        }

        public String getQuery() {
            return query;
        }

        /** What the search should find ({@code ""} for a key-word search). */
        public String getPurpose() {
            return purpose;
        }

        public Origin getOrigin() {
            return origin;
        }
    }

    /** The searches of one follow-up research and what fell out on the way. Immutable. */
    public static final class Plan {
        private final List<Search> searches;
        private final List<String> notes;
        private final String model;
        private final long millis;

        Plan(List<Search> searches, List<String> notes, String model, long millis) {
            this.searches = Collections.unmodifiableList(new ArrayList<Search>(searches));
            this.notes = Collections.unmodifiableList(new ArrayList<String>(notes));
            this.model = model == null ? "" : model;
            this.millis = millis;
        }

        /** In the order they should run: every question's first search, then the second ones. */
        public List<Search> getSearches() {
            return searches;
        }

        /** Searches that fell out (hygiene, budget, planner failures), one line each, in the language of the run. */
        public List<String> getNotes() {
            return notes;
        }

        /** The planner's model ({@code ""} without one). */
        public String getModel() {
            return model;
        }

        public long getMillis() {
            return millis;
        }

        public int count(Origin origin) {
            int n = 0;
            for (Search search : searches) {
                if (search.getOrigin() == origin) {
                    n++;
                }
            }
            return n;
        }

        /** How many questions got at least one search. */
        public int questions() {
            java.util.Set<String> asked = new java.util.HashSet<String>();
            for (Search search : searches) {
                asked.add(OpenQuestions.wording(search.getQuestion().getText()));
            }
            return asked.size();
        }
    }

    private final MainModelChat chat;
    private final boolean german;
    private final Consumer<String> log;
    private final java.util.function.BooleanSupplier stopped;

    /**
     * @param chat     the planner's model ({@code null}: key-word searches only)
     * @param language the run's language ({@code de} unless it starts with {@code en})
     */
    public FollowUpSearches(MainModelChat chat, String language, Consumer<String> log) {
        this(chat, language, log, null);
    }

    /**
     * @param stopped whether the start was cancelled: the planner's next round is not asked then ({@code null}:
     *                never)
     */
    public FollowUpSearches(MainModelChat chat, String language, Consumer<String> log,
                            java.util.function.BooleanSupplier stopped) {
        this.chat = chat;
        this.german = language == null || !language.trim().toLowerCase(java.util.Locale.ROOT).startsWith("en");
        this.log = log == null ? new Consumer<String>() {
            public void accept(String line) {
            }
        } : log;
        this.stopped = stopped == null ? new java.util.function.BooleanSupplier() {
            public boolean getAsBoolean() {
                return false;
            }
        } : stopped;
    }

    /**
     * Plans the searches. Blocks for the planner's calls (several minutes on a small model); never on the UI thread.
     *
     * @param questions the questions to search for ({@link OpenQuestions.Result#getQuestions()})
     * @param mission   the book's mission, shown to the planner
     * @param subject   the book's title or mission: its first content words join a key-word search
     * @param earlier   every search the workspace ran or plans: none is repeated
     * @param blacklist the blacklist of the scope (the hygiene's check)
     * @param terms     the blacklist terms a key-word search leaves out
     */
    public Plan plan(List<OpenQuestions.Question> questions, String mission, String subject,
                     Collection<String> earlier, TypedBlacklist blacklist, List<String> terms) {
        long start = System.currentTimeMillis();
        List<String> notes = new ArrayList<String>();
        List<OpenQuestions.Question> all = questions == null ? Collections.<OpenQuestions.Question>emptyList()
                : questions;
        TypedBlacklist fence = blacklist == null ? TypedBlacklist.empty() : blacklist;
        // the planner is asked for the first questions only: past the budget's first searches none of its would run
        Map<String, List<Candidate>> proposed = proposals(all.size() <= MAX_SEARCHES ? all
                : all.subList(0, MAX_SEARCHES), mission, earlier, notes);
        // the hygiene against everything searched or taken so far, then the key words for a question left without;
        // a question gets its turn until the budget's first searches are taken, so a question left without one
        // (every search of it ran before) leaves its place to the next
        Map<String, List<Candidate>> admitted = new LinkedHashMap<String, List<Candidate>>();
        List<String> seen = new ArrayList<String>(earlier == null ? Collections.<String>emptyList() : earlier);
        List<OpenQuestions.Question> asked = new ArrayList<OpenQuestions.Question>();
        int firsts = 0;
        for (OpenQuestions.Question question : all) {
            if (firsts >= MAX_SEARCHES) {
                break;
            }
            asked.add(question);
            List<Candidate> kept = new ArrayList<Candidate>();
            for (Candidate candidate : proposed.getOrDefault(question.getId(), Collections.<Candidate>emptyList())) {
                if (kept.size() >= quota(question)) {
                    break;
                }
                String why = hygiene(candidate.query, seen, fence);
                if (why != null) {
                    notes.add("„" + candidate.query + "“ (" + question.getId() + ") fällt weg: " + why);
                    continue;
                }
                kept.add(candidate);
                seen.add(candidate.query);
            }
            if (kept.isEmpty()) {
                String first = null;
                for (String words : keyWordQueries(question.getText(), subject, terms)) {
                    String why = words.isEmpty() ? "die Frage nennt kein Inhaltswort" : hygiene(words, seen, fence);
                    if (why == null) {
                        kept.add(new Candidate(words, "", Origin.STICHWORTE));
                        seen.add(words);
                        break;
                    }
                    first = first == null ? why : first;
                }
                if (kept.isEmpty()) {
                    notes.add(question.getId() + " bekommt keine Suche: " + first);
                }
            }
            admitted.put(question.getId(), kept);
            firsts += kept.isEmpty() ? 0 : 1;
        }
        if (asked.size() < all.size()) {
            notes.add(pastTheLimit(all.subList(asked.size(), all.size())));
        }
        // first every question's first search, then the second ones, until the budget is spent
        List<Search> searches = new ArrayList<Search>();
        int dropped = 0;
        for (int round = 0; round < PER_OPEN_QUESTION; round++) {
            for (OpenQuestions.Question question : asked) {
                List<Candidate> kept = admitted.get(question.getId());
                if (kept == null || kept.size() <= round) {
                    continue;
                }
                Candidate candidate = kept.get(round);
                if (searches.size() >= MAX_SEARCHES) {
                    dropped++;
                    continue;
                }
                searches.add(new Search(question, candidate.query, candidate.purpose, candidate.origin));
            }
        }
        if (dropped > 0) {
            notes.add(dropped + (dropped == 1 ? " weitere Suche liegt" : " weitere Suchen liegen")
                    + " über der Obergrenze von " + MAX_SEARCHES + " Suchen je Nachrecherche.");
        }
        long millis = System.currentTimeMillis() - start;
        log.accept("follow-up searches: " + searches.size() + " for " + all.size() + " questions in " + millis
                + " ms (" + countOf(searches, Origin.MODELL) + " by the planner, " + countOf(searches, Origin.STICHWORTE)
                + " from key words)");
        return new Plan(searches, notes, chat == null ? "" : chat.modelName(), millis);
    }

    /** The note on the questions that found no place within the limit: their ids, at most ten. */
    static String pastTheLimit(List<OpenQuestions.Question> left) {
        StringBuilder ids = new StringBuilder();
        for (int i = 0; i < left.size() && i < 10; i++) {
            ids.append(i == 0 ? "" : ", ").append(left.get(i).getId());
        }
        if (left.size() > 10) {
            ids.append(" und ").append(left.size() - 10).append(" weitere");
        }
        return left.size() + (left.size() == 1 ? " Frage liegt" : " Fragen liegen") + " über der Obergrenze von "
                + MAX_SEARCHES + " Suchen je Nachrecherche und " + (left.size() == 1 ? "bekommt" : "bekommen")
                + " keine Suche: " + ids + ".";
    }

    /**
     * The planner's searches per question id, in its order; empty without a model or when it failed. The questions
     * without direct evidence and the ones answered from one source are planned in two rounds of the planner, each
     * with its own number of searches per question ({@link #PER_OPEN_QUESTION}, {@link #PER_SINGLE_SOURCE_QUESTION}).
     */
    private Map<String, List<Candidate>> proposals(List<OpenQuestions.Question> questions, String mission,
                                                   Collection<String> earlier, List<String> notes) {
        Map<String, List<Candidate>> out = new LinkedHashMap<String, List<Candidate>>();
        if (chat == null || questions.isEmpty()) {
            if (!questions.isEmpty()) {
                notes.add("Kein Modell für den Suchplaner: Die Suchen kommen aus den Stichwörtern der Fragen.");
            }
            return out;
        }
        try {
            long now = System.currentTimeMillis();
            ResearchMemory memory = new ResearchMemory();
            Map<OpenQuestions.Kind, List<LeadTask>> tasks = new LinkedHashMap<OpenQuestions.Kind, List<LeadTask>>();
            for (OpenQuestions.Question question : questions) {
                ResearchQuestion held = memory.addQuestion(ResearchQuestion.open(question.getId(), question.getText(),
                        "", ResearchQuestion.Origin.BESTAND, now));
                if (!held.getId().equals(question.getId())) {
                    continue; // worded like another question: that one's task covers it
                }
                List<LeadTask> ofKind = tasks.get(question.getKind());
                if (ofKind == null) {
                    ofKind = new ArrayList<LeadTask>();
                    tasks.put(question.getKind(), ofKind);
                }
                ofKind.add(new LeadTask(1, LeadDecision.Target.FRAGE, question.getId(),
                        Collections.singletonList(question.getId()), SearchStrategy.STANDARD, instruction(question),
                        reason(question), LeadTask.Origin.REGEL));
            }
            // the workspace's earlier searches: a repeat of one is rejected and repaired by the planner itself
            memory.addQuestion(ResearchQuestion.open(EARLIER, say("Bisherige Suchen dieses Arbeitsbereichs",
                    "Earlier searches of this workspace"), "", ResearchQuestion.Origin.BESTAND, now));
            int n = 0;
            if (earlier != null) {
                for (String query : earlier) {
                    if (query != null && !query.trim().isEmpty()) {
                        memory.record(new SearchRecord("bisher-" + (++n), query.trim(),
                                Collections.singletonList(EARLIER), Collections.<String>emptyList(), "standard",
                                "APP", 1, null, now));
                    }
                }
            }
            for (Map.Entry<OpenQuestions.Kind, List<LeadTask>> kind : tasks.entrySet()) {
                if (stopped.getAsBoolean()) {
                    log.accept("follow-up searches: cancelled, the planner's next round is not asked");
                    break;
                }
                int perTask = kind.getKey() == OpenQuestions.Kind.EINE_QUELLE ? PER_SINGLE_SOURCE_QUESTION
                        : PER_OPEN_QUESTION;
                SearchPlanner planner = new SearchPlanner(chat, german ? "de" : "en",
                        SearchPlanner.Options.defaults().withSearchesPerTask(perTask), SourcePreference.NONE, log);
                RoundPlan round = planner.plan(memory, kind.getValue(), mission == null ? "" : mission,
                        kind.getValue().size() * perTask);
                for (PlannedSearch search : round.getSearches()) {
                    List<Candidate> list = out.get(search.getQuestionId());
                    if (list == null) {
                        list = new ArrayList<Candidate>();
                        out.put(search.getQuestionId(), list);
                    }
                    list.add(new Candidate(search.getQuery(), search.getPurpose(), Origin.MODELL));
                    // the next round of the planner knows it as an earlier search: it writes no repeat of it
                    memory.record(new SearchRecord("bisher-" + (++n), search.getQuery(),
                            Collections.singletonList(EARLIER), Collections.<String>emptyList(), "standard", "APP",
                            1, null, now));
                }
                for (TaskPlan task : round.getTasks()) {
                    if (task.getStatus() == TaskPlan.Status.FEHLER) {
                        // the planner's problem is English and technical: the log keeps it, the chat says what it means
                        log.accept("follow-up searches: the planner wrote no usable search for "
                                + task.getTask().getTargetId() + ": " + task.getProblem());
                        notes.add("Der Suchplaner schrieb für " + task.getTask().getTargetId()
                                + " keine brauchbare Suche (Einzelheiten im Protokoll).");
                    }
                    for (Rejection rejection : task.getRejected()) {
                        log.accept("follow-up searches: planner rejected \"" + rejection.getQuery() + "\" for "
                                + task.getTask().getTargetId() + ": " + rejection.getReason());
                    }
                }
            }
        } catch (IOException | RuntimeException failed) {
            log.accept("follow-up searches: the planner failed: " + failed);
            notes.add("Der Suchplaner ist ausgefallen (Einzelheiten im Protokoll): Die Suchen kommen aus den "
                    + "Stichwörtern der Fragen.");
            out.clear();
        }
        return out;
    }

    /**
     * The words of the book's subject a key-word search adds to a question: the key words of the subject's core (a
     * title's part before a colon or dash; at most {@link SearchKeywords#gapQuery}'s three) the question does not name
     * already, a different ending or a compound counted as named ("Baustelle" for "Baustellen" or "Großbaustelle").
     * {@code ""} when the question names all of them. The title's other words ("Sicherheit, Sensorik und Datenschutz"
     * after "Wearables auf Baustellen:") only narrow a search and are never added; a question that shares one of them
     * still gets the core.
     */
    static String missingSubject(String question, String subject, List<String> terms) {
        List<String> named = new ArrayList<String>();
        for (String word : SearchKeywords.missionKeywords(question, terms)) {
            named.add(word.toLowerCase(java.util.Locale.ROOT));
        }
        StringBuilder missing = new StringBuilder();
        for (String word : subjectWords(subject, terms)) {
            if (!namedIn(word.toLowerCase(java.util.Locale.ROOT), named)) {
                missing.append(missing.length() == 0 ? "" : " ").append(word);
            }
        }
        return missing.toString();
    }

    /**
     * The key-word searches for a question, the first that passes the hygiene runs: its key words with the subject's
     * missing core words ({@link #missingSubject}); then, when the question names a word of the core itself, its key
     * words alone. The second one matters when the first ran before: the workspace's own search plan searched a
     * question of the same wording with the subject already, and a repeat brings nothing new.
     */
    static List<String> keyWordQueries(String question, String subject, List<String> terms) {
        List<String> out = new ArrayList<String>();
        String missing = missingSubject(question, subject, terms);
        out.add(SearchKeywords.gapQuery(question, missing, terms));
        if (!missing.equals(coreWords(subject, terms))) {
            String alone = SearchKeywords.gapQuery(question, "", terms);
            if (!alone.isEmpty() && !out.contains(alone)) {
                out.add(alone);
            }
        }
        return out;
    }

    /** The key words of the subject a key-word search takes ({@link #subjectWords}), joined. */
    private static String coreWords(String subject, List<String> terms) {
        return String.join(" ", subjectWords(subject, terms));
    }

    /**
     * The book's subject for the key-word searches of a follow-up research: the run's title; without one (the run's
     * outline drafted none) the approved book title; then the title the mission quotes ("… ein Praxisbuch „Wearables
     * auf Baustellen: …“ für Sicherheitsfachkräfte"), as the approved book title takes it; the whole mission only when
     * it quotes none. The mission's other words (the kind of book, its readers) name no subject: "Sachbuch für
     * Hausbesitzer – Titel „Regenwasser im eigenen Haus“" is about rainwater, not about house owners.
     */
    public static String subjectOf(String runTitle, String bookTitle, String mission) {
        if (runTitle != null && !runTitle.trim().isEmpty()) {
            return runTitle.trim();
        }
        if (bookTitle != null && !bookTitle.trim().isEmpty()) {
            return bookTitle.trim();
        }
        String text = mission == null ? "" : mission.trim();
        String quoted = text.isEmpty() ? null : SearchKeywords.quotedTitle(text);
        return quoted != null ? quoted : text;
    }

    /**
     * The subject's words a key-word search may add, at most {@link #SUBJECT_WORDS}: the key words of its core,
     * without words that only name the kind of text ("Ratgeber", "Leitfaden", "Thema"). A quoted phrase in a later
     * part does not replace the core; a mission's quoted title is taken before it gets here ({@link #subjectOf}).
     * When the core has none ("Ratgeber: Regenwasser im eigenen Haus"), the next part of the title stands in, never
     * the parts after it ("Ratgeber: Zisternen im Garten – Planung und Bau" gives "Zisternen Garten"); the whole
     * subject's words only when no part has any.
     */
    static List<String> subjectWords(String subject, List<String> terms) {
        String whole = subject == null ? "" : subject.trim();
        String rest = whole;
        List<String> words = Collections.emptyList();
        while (!rest.isEmpty()) {
            String head = core(rest);
            words = withoutLabels(SearchKeywords.missionKeywords(head, terms));
            if (!words.isEmpty() || head.length() >= rest.length()) {
                break;
            }
            java.util.regex.Matcher cut = CUT.matcher(rest);
            if (!cut.find()) {
                break;
            }
            rest = rest.substring(cut.end()).trim();
        }
        if (words.isEmpty()) {
            words = withoutLabels(SearchKeywords.missionKeywords(whole, terms));
        }
        return words.size() <= SUBJECT_WORDS ? words : words.subList(0, SUBJECT_WORDS);
    }

    private static List<String> withoutLabels(List<String> words) {
        List<String> out = new ArrayList<String>();
        for (String word : words) {
            String lower = word.toLowerCase(java.util.Locale.ROOT);
            if (!LABELS.contains(lower) && !lower.endsWith("leitfaden") && !lower.endsWith("ratgeber")
                    && !lower.endsWith("handbuch")) {
                out.add(word);
            }
        }
        return out;
    }

    /** Words that name the kind of a text or its label, not its subject ("Ratgeber:", "Thema:"). */
    private static final java.util.Set<String> LABELS = new java.util.HashSet<String>(java.util.Arrays.asList(
            "ratgeber", "leitfaden", "handbuch", "sachbuch", "fachbuch", "buch", "einführung", "überblick",
            "grundlagen", "praxis", "titel", "thema", "auftrag", "guide", "handbook", "introduction", "overview",
            "book", "title", "topic", "mission"));

    /** Whether a question names the book's subject: no word of its core would be added ({@link #missingSubject}). */
    static boolean anchored(String question, String subject) {
        return missingSubject(question, subject, Collections.<String>emptyList()).isEmpty();
    }

    /** The subject words a key-word search takes at most, as many as a writer's gap search takes. */
    private static final int SUBJECT_WORDS = 3;

    /** Where a title's parts meet: a colon, or a dash between words. */
    private static final java.util.regex.Pattern CUT = java.util.regex.Pattern.compile(":|\\s[-–—]\\s");

    /** A title's core: the part before a colon or a dash between words; the whole text otherwise. */
    static String core(String subject) {
        String text = subject == null ? "" : subject.trim();
        java.util.regex.Matcher cut = CUT.matcher(text);
        if (cut.find() && cut.start() > 0) {
            return text.substring(0, cut.start()).trim();
        }
        return text;
    }

    private static boolean namedIn(String word, List<String> named) {
        for (String other : named) {
            String shorter = word.length() <= other.length() ? word : other;
            String longer = shorter == word ? other : word;
            // another ending of the same word ("Baustelle", "Baustellen")
            if (word.equals(other) || (shorter.length() >= 5 && longer.length() - shorter.length() <= 3
                    && longer.startsWith(shorter.substring(0, shorter.length() - 1)))) {
                return true;
            }
            // a compound of the subject's word ("Regenwasseranlagen", "Großbaustelle"); a shorter word of the
            // question does not name a longer word of the subject ("Daten" is not "Datenschutz")
            if (word.length() >= COMPOUND_PART && other.length() > word.length()
                    && (other.startsWith(word) || other.endsWith(word))) {
                return true;
            }
        }
        return false;
    }

    /** The fewest letters a subject word has to count as named inside a compound of the question. */
    private static final int COMPOUND_PART = 6;

    /** What the planner should find for a question. */
    private String instruction(OpenQuestions.Question question) {
        if (question.getKind() == OpenQuestions.Kind.EINE_QUELLE) {
            return say("Das Buch beantwortet diese Frage bisher aus nur einer Quelle (die Zeile zu den Belegen unten "
                    + "kennt nur diese Planung, nicht das Buch). Gesucht ist eine zweite, unabhängige Quelle, die "
                    + "dieselbe Frage direkt beantwortet, bei einem anderen Herausgeber.", "The book answers this "
                    + "question from one source only (the evidence line below knows only this planning, not the "
                    + "book). Wanted is a second, independent source from another publisher that answers it "
                    + "directly.");
        }
        return say("Unter den gesammelten Quellen beantwortet keine diese Frage direkt. Gesucht sind Quellen, die "
                + "sie direkt beantworten: Zahlen, Normen, Gesetze, Studien oder Angaben von Behörden und "
                + "Fachverbänden.", "None of the collected sources answers this question directly. Wanted are "
                + "sources that do: figures, standards, statutes, studies, or statements of authorities and "
                + "professional bodies.");
    }

    private String reason(OpenQuestions.Question question) {
        return question.getKind() == OpenQuestions.Kind.EINE_QUELLE ? "nur eine Quelle im letzten Buchlauf"
                : "kein direkter Beleg im letzten Buchlauf";
    }

    private static int quota(OpenQuestions.Question question) {
        return question.getKind() == OpenQuestions.Kind.EINE_QUELLE ? PER_SINGLE_SOURCE_QUESTION : PER_OPEN_QUESTION;
    }

    /** {@code null} when the query may run, else why not (the hygiene's reason, in German). */
    private static String hygiene(String query, Collection<String> earlier, TypedBlacklist blacklist) {
        SearchHygiene.Verdict verdict = SearchHygiene.check(query, earlier, blacklist);
        return verdict.isAdmitted() ? null : german(verdict);
    }

    /** The hygiene's reason in German, for the chat. */
    static String german(SearchHygiene.Verdict verdict) {
        switch (verdict.getReason()) {
            case NO_WORDS:
                return "kein Suchwort";
            case TOO_SHORT:
                return "kürzer als " + SearchHygiene.MIN_LENGTH + " Zeichen";
            case TOO_LONG:
                return "länger als " + SearchHygiene.MAX_LENGTH + " Zeichen";
            case REPEAT:
                return "wiederholt die Suche „" + verdict.getDetail() + "“";
            default:
                return "Sperrliste „" + verdict.getDetail() + "“";
        }
    }

    private static int countOf(List<Search> searches, Origin origin) {
        int n = 0;
        for (Search search : searches) {
            if (search.getOrigin() == origin) {
                n++;
            }
        }
        return n;
    }

    private String say(String de, String en) {
        return german ? de : en;
    }

    /** A search before the hygiene and the budget. */
    private static final class Candidate {
        final String query;
        final String purpose;
        final Origin origin;

        Candidate(String query, String purpose, Origin origin) {
            this.query = query == null ? "" : query.replaceAll("\\s+", " ").trim();
            this.purpose = purpose;
            this.origin = origin;
        }
    }

    // ------------------------------------------------------------------------------------------- the record

    /**
     * The record of a follow-up research, {@code book-run/nachrecherche.json}: which questions of which run, which
     * searches under which plan entries, and (once they ended) what each brought in. It stays beside the run's files:
     * the next book run overwrites only its own four.
     *
     * @param basis   the mark of the run's file ({@link OpenQuestions.Result#getBasis()})
     * @param entries the plan entry of every search, in the order of {@link Plan#getSearches()}
     * @param results per plan entry: its state and the sources it accepted ({@code null} while it has not ended)
     */
    public static String record(OpenQuestions.Result open, Plan plan, List<String> entries, String basis,
                                Map<String, EntryResult> results, long timeMillis) {
        return record(open, plan, entries, basis, results, timeMillis, null);
    }

    /**
     * The same with the ids of every source the workspace held when the research began ({@code quellenVorher}): the
     * next book run counts a source of its basket that was not among them as one the follow-up research brought in,
     * also one no search of it counted (found over a link, or fetched in full only after its search ended; A11 of
     * round 4: such a source carried 12 of 19 citations of a section and was counted as an old one).
     *
     * @param sourcesBefore {@code null} when not known
     */
    public static String record(OpenQuestions.Result open, Plan plan, List<String> entries, String basis,
                                Map<String, EntryResult> results, long timeMillis, Collection<String> sourcesBefore) {
        JsonObject json = new JsonObject();
        json.addProperty("zeit", java.time.Instant.ofEpochMilli(timeMillis).toString());
        json.addProperty("buchlauf", open.getFile().getName());
        json.addProperty("basis", basis);
        json.addProperty("titel", open.getTitle());
        json.addProperty("fragenImLauf", open.getAll());
        json.addProperty("fragenOhneBeleg", open.count(OpenQuestions.Kind.OHNE_BELEG));
        json.addProperty("fragenAusEinerQuelle", open.count(OpenQuestions.Kind.EINE_QUELLE));
        json.addProperty("fehlgeschlageneBelegpruefungen", open.getFailedChecks());
        json.addProperty("modell", plan.getModel());
        json.addProperty("planungSekunden", plan.getMillis() / 1000.0);
        JsonArray searches = new JsonArray();
        for (int i = 0; i < plan.getSearches().size(); i++) {
            Search search = plan.getSearches().get(i);
            JsonObject s = new JsonObject();
            String entry = i < entries.size() ? entries.get(i) : "";
            s.addProperty("eintrag", entry);
            s.addProperty("frage", search.getQuestion().getId());
            s.addProperty("frageText", search.getQuestion().getText());
            s.addProperty("art", search.getQuestion().getKind().name());
            s.addProperty("anfrage", search.getQuery());
            s.addProperty("zweck", search.getPurpose());
            s.addProperty("herkunft", search.getOrigin().name());
            EntryResult result = results == null ? null : results.get(entry);
            if (result != null) {
                result.into(s);
            }
            searches.add(s);
        }
        json.add("suchen", searches);
        JsonArray dropped = new JsonArray();
        for (String note : plan.getNotes()) {
            dropped.add(note);
        }
        json.add("hinweise", dropped);
        if (sourcesBefore != null) {
            json.add("quellenVorher", ids(sourcesBefore));
        }
        json.addProperty("beendet", false);
        return pretty(json);
    }

    private static JsonArray ids(Collection<String> ids) {
        JsonArray out = new JsonArray();
        for (String id : new java.util.TreeSet<String>(clean(ids))) {
            out.add(id);
        }
        return out;
    }

    private static Set<String> clean(Collection<String> ids) {
        Set<String> out = new java.util.LinkedHashSet<String>();
        if (ids != null) {
            for (String id : ids) {
                if (id != null && !id.trim().isEmpty()) {
                    out.add(id.trim());
                }
            }
        }
        return out;
    }

    /**
     * What the searches of an ended follow-up research brought in, counted when it ends: per search the sources it
     * accepted when it ended and the ones of its requests that became evidence only later (fetched in full after the
     * search ended); and the sources that are new since the research began and that none of its searches counted
     * (found over a link, A11 of round 4). Immutable.
     */
    public static final class Additions {
        private final Map<String, Set<String>> bySearch;
        private final Set<String> further;
        private final Set<String> came;
        /** Of {@link #came}, those without text when the research ended; {@code null} when not told. */
        private final Set<String> withoutText;

        Additions(Map<String, Set<String>> bySearch, Set<String> further, Set<String> came) {
            this(bySearch, further, came, null);
        }

        Additions(Map<String, Set<String>> bySearch, Set<String> further, Set<String> came, Set<String> withoutText) {
            this.bySearch = java.util.Collections.unmodifiableMap(bySearch);
            this.further = java.util.Collections.unmodifiableSet(further);
            this.came = java.util.Collections.unmodifiableSet(came);
            this.withoutText = withoutText == null ? null : java.util.Collections.unmodifiableSet(withoutText);
        }

        /**
         * Of {@link #getCame()}, the sources without text when the research ended: search hits parked and never read
         * (the closing run of 12.12.2026 recorded 9 new sources, 6 of them such hits). {@code null} when the caller
         * did not tell which sources have text.
         */
        public Set<String> getCameWithoutText() {
            return withoutText;
        }

        /**
         * Every source that came in while the research ran, whatever its state, except those of a search outside it
         * (a search of the plan's own that ran beside it); empty when the sources before the research are not known.
         * The next book run counts a source of its basket as the follow-up research's only if it is among them: one
         * a later search of the plan's own brought in is not the research's ({@link FollowUpEffect}).
         */
        public Set<String> getCame() {
            return came;
        }

        /** Per plan entry the sources of its search, in the order of the entries given. */
        public Map<String, Set<String>> getBySearch() {
            return bySearch;
        }

        /** The new sources no search counted; empty when the sources before the research are not known. */
        public Set<String> getFurther() {
            return further;
        }

        /**
         * Counts them.
         *
         * @param accepted per plan entry the sources its search accepted when it ended
         * @param requests per plan entry the search requests that ran for it
         * @param evidence every source of the workspace that counts as evidence now, with the request it came from
         *                 ({@code ""} when none)
         * @param before   the ids of every source the workspace held when the research began; {@code null} unknown
         */
        public static Additions of(Map<String, ? extends Collection<String>> accepted,
                                   Map<String, ? extends Collection<String>> requests, Map<String, String> evidence,
                                   Collection<String> before) {
            return of(accepted, requests, evidence, before, evidence, java.util.Collections.<String>emptySet());
        }

        /**
         * The same with every source of the workspace and the searches outside the research.
         *
         * @param all    every source of the workspace now, with the request it came from ({@code ""} when none)
         * @param others the search requests of the plan's entries that are not the research's: a source of one of
         *               them is neither a further source nor one that came in with the research
         */
        public static Additions of(Map<String, ? extends Collection<String>> accepted,
                                   Map<String, ? extends Collection<String>> requests, Map<String, String> evidence,
                                   Collection<String> before, Map<String, String> all, Collection<String> others) {
            return of(accepted, requests, evidence, before, all, others, null);
        }

        /**
         * The same, told which sources have text now: those of {@link #getCame()} without it are kept apart
         * ({@link #getCameWithoutText()}).
         *
         * @param withText the ids of every source of the workspace whose text is read now; {@code null} unknown
         */
        public static Additions of(Map<String, ? extends Collection<String>> accepted,
                                   Map<String, ? extends Collection<String>> requests, Map<String, String> evidence,
                                   Collection<String> before, Map<String, String> all, Collection<String> others,
                                   Collection<String> withText) {
            Set<String> foreign = clean(others);
            Map<String, Set<String>> bySearch = new LinkedHashMap<String, Set<String>>();
            Map<String, String> entryOfRequest = new HashMap<String, String>();
            for (Map.Entry<String, ? extends Collection<String>> entry : accepted.entrySet()) {
                bySearch.put(entry.getKey(), clean(entry.getValue()));
                Collection<String> ran = requests == null ? null : requests.get(entry.getKey());
                for (String request : clean(ran)) {
                    if (!entryOfRequest.containsKey(request)) {
                        entryOfRequest.put(request, entry.getKey());
                    }
                }
            }
            Set<String> old = before == null ? null : clean(before);
            Set<String> counted = new HashSet<String>();
            for (Set<String> ids : bySearch.values()) {
                counted.addAll(ids);
            }
            Set<String> further = new java.util.TreeSet<String>();
            for (Map.Entry<String, String> source : new java.util.TreeMap<String, String>(evidence).entrySet()) {
                String id = source.getKey() == null ? "" : source.getKey().trim();
                if (id.isEmpty() || counted.contains(id)) {
                    continue;
                }
                String request = source.getValue() == null ? "" : source.getValue().trim();
                String entry = entryOfRequest.get(request);
                if (entry != null && (old == null || !old.contains(id))) {
                    bySearch.get(entry).add(id); // a source of its request that became evidence after it ended
                    counted.add(id);
                } else if (old != null && !old.contains(id) && !foreign.contains(request)) {
                    further.add(id);
                }
            }
            Set<String> came = new java.util.TreeSet<String>();
            if (old != null) {
                for (Map.Entry<String, String> source : (all == null ? evidence : all).entrySet()) {
                    String id = source.getKey() == null ? "" : source.getKey().trim();
                    String request = source.getValue() == null ? "" : source.getValue().trim();
                    if (!id.isEmpty() && !old.contains(id) && (counted.contains(id) || !foreign.contains(request))) {
                        came.add(id);
                    }
                }
                came.addAll(counted); // what its searches accepted came in with it, wherever it stands now
                came.removeAll(old);
            }
            Set<String> unread = null;
            if (withText != null) {
                unread = new java.util.TreeSet<String>(came);
                unread.removeAll(clean(withText));
            }
            return new Additions(bySearch, further, came, unread);
        }
    }

    /** The file of the record of the last follow-up research of a workspace. */
    public static java.io.File recordFile(java.io.File projectDir) {
        return new java.io.File(new java.io.File(projectDir, BookRunJob.FOLDER), RECORD);
    }

    /** The name of the record inside {@link BookRunJob#FOLDER}. */
    public static final String RECORD = "nachrecherche.json";

    private static String pretty(JsonObject json) {
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json) + "\n";
    }

    /**
     * The record of a follow-up research as it was stored: the plan entries of its searches, the run it was planned
     * for and whether its searches have ended.
     */
    public static final class Recorded {
        private final JsonObject json;

        private Recorded(JsonObject json) {
            this.json = json;
        }

        /**
         * Reads a stored record.
         *
         * @return {@code null} when there is none
         * @throws IOException when it cannot be read or is no record
         */
        public static Recorded read(java.io.File file) throws IOException {
            if (file == null || !file.isFile()) {
                return null;
            }
            try {
                com.google.gson.JsonElement parsed = com.google.gson.JsonParser.parseString(new String(
                        java.nio.file.Files.readAllBytes(file.toPath()), java.nio.charset.StandardCharsets.UTF_8));
                if (parsed == null || !parsed.isJsonObject() || !parsed.getAsJsonObject().has("suchen")
                        || !parsed.getAsJsonObject().get("suchen").isJsonArray()) {
                    throw new IOException(file + " is no record of a follow-up research");
                }
                return new Recorded(parsed.getAsJsonObject());
            } catch (com.google.gson.JsonParseException | IllegalStateException broken) {
                throw new IOException(file + " is no valid JSON: " + broken.getMessage(), broken);
            }
        }

        /** The mark of the run's file it was planned for ({@link OpenQuestions.Result#getBasis()}). */
        public String getBasis() {
            return text(json, "basis");
        }

        /** When it was planned (ISO time), with {@link #getBasis()} the mark of one follow-up research. */
        public String getTime() {
            return text(json, "zeit");
        }

        /** Whether every search ended and the summary was given. */
        public boolean isFinished() {
            return json.has("beendet") && json.get("beendet").isJsonPrimitive() && json.get("beendet").getAsBoolean();
        }

        /** The plan entries of its searches, in their order. */
        public List<String> getEntries() {
            List<String> out = new ArrayList<String>();
            for (com.google.gson.JsonElement element : json.getAsJsonArray("suchen")) {
                if (element.isJsonObject()) {
                    String entry = text(element.getAsJsonObject(), "eintrag");
                    if (!entry.isEmpty()) {
                        out.add(entry);
                    }
                }
            }
            return out;
        }

        /** Why the research was given up ({@code abgebrochen}); {@code ""} when its searches ended or still run. */
        public String getAborted() {
            return text(json, "abgebrochen");
        }

        /**
         * The ids of every source the workspace held when the research began; {@code null} when the record does not
         * say (an older one).
         */
        public Set<String> getSourcesBefore() {
            return idSet("quellenVorher");
        }

        /**
         * The sources that came in while the research ran and that none of its searches counted (found over a link);
         * {@code null} when the record does not say (an older one, or one not ended).
         */
        public Set<String> getFurtherSources() {
            return idSet("weitereQuellenIds");
        }

        /**
         * Every source that came in while the research ran, except those of a search outside it
         * ({@link Additions#getCame()}), with text or without; {@code null} when the record does not say (an older
         * one, or one not ended). The record keeps them in two lists: {@code neueQuellenIds} with text when the
         * research ended, {@code neueTrefferOhneTextIds} without (search hits parked and not read).
         */
        public Set<String> getNewSources() {
            Set<String> withText = idSet("neueQuellenIds");
            Set<String> without = idSet("neueTrefferOhneTextIds");
            if (withText != null && without != null) {
                withText.addAll(without);
            }
            return withText;
        }

        /**
         * Of {@link #getNewSources()}, those without text when the research ended (search hits parked and not read);
         * {@code null} when the record does not keep them apart (an older one, or one not ended).
         */
        public Set<String> getNewSourcesWithoutText() {
            return idSet("neueTrefferOhneTextIds");
        }

        /** How many of its searches ended only after the research did ({@link #updated}). */
        public int getLateSearches() {
            int late = 0;
            for (com.google.gson.JsonElement element : json.getAsJsonArray("suchen")) {
                if (element.isJsonObject() && element.getAsJsonObject().has("nachtraeglich")
                        && element.getAsJsonObject().get("nachtraeglich").isJsonPrimitive()
                        && element.getAsJsonObject().get("nachtraeglich").getAsBoolean()) {
                    late++;
                }
            }
            return late;
        }

        private Set<String> idSet(String key) {
            if (!json.has(key) || !json.get(key).isJsonArray()) {
                return null;
            }
            Set<String> out = new java.util.LinkedHashSet<String>();
            for (com.google.gson.JsonElement id : json.getAsJsonArray(key)) {
                if (id.isJsonPrimitive() && !id.getAsString().trim().isEmpty()) {
                    out.add(id.getAsString().trim());
                }
            }
            return out;
        }

        /** The searches as stored, in their order, with what each came to once they ended. */
        public List<RecordedSearch> getSearches() {
            List<RecordedSearch> out = new ArrayList<RecordedSearch>();
            for (com.google.gson.JsonElement element : json.getAsJsonArray("suchen")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject s = element.getAsJsonObject();
                List<String> ids = null;
                if (s.has("quellenIds") && s.get("quellenIds").isJsonArray()) {
                    ids = new ArrayList<String>();
                    for (com.google.gson.JsonElement id : s.getAsJsonArray("quellenIds")) {
                        if (id.isJsonPrimitive() && !id.getAsString().trim().isEmpty()) {
                            ids.add(id.getAsString().trim());
                        }
                    }
                }
                int sources = -1;
                if (s.has("quellen") && s.get("quellen").isJsonPrimitive()) {
                    try {
                        sources = Math.max(0, s.get("quellen").getAsInt());
                    } catch (NumberFormatException notANumber) {
                        sources = -1;
                    }
                }
                List<String> requests = null;
                if (s.has("anfragen") && s.get("anfragen").isJsonArray()) {
                    requests = new ArrayList<String>();
                    for (com.google.gson.JsonElement id : s.getAsJsonArray("anfragen")) {
                        if (id.isJsonPrimitive() && !id.getAsString().trim().isEmpty()) {
                            requests.add(id.getAsString().trim());
                        }
                    }
                }
                com.google.gson.JsonElement late = s.get("nachtraeglich");
                out.add(new RecordedSearch(text(s, "eintrag"), text(s, "frage"), text(s, "frageText"),
                        text(s, "art"), text(s, "stand"), sources, ids).withRequests(requests)
                        .withLate(late != null && late.isJsonPrimitive() && late.getAsJsonPrimitive().isBoolean()
                                && late.getAsBoolean(), text(s, "liefAls")));
            }
            return out;
        }

        /** The searches as stored: per plan entry its question id, the question's wording and the kind. */
        public Map<String, String[]> getQuestions() {
            Map<String, String[]> out = new LinkedHashMap<String, String[]>();
            for (com.google.gson.JsonElement element : json.getAsJsonArray("suchen")) {
                if (element.isJsonObject()) {
                    JsonObject s = element.getAsJsonObject();
                    out.put(text(s, "eintrag"), new String[] {text(s, "frage"), text(s, "frageText"), text(s, "art")});
                }
            }
            return out;
        }

        /**
         * The record with the outcome of every search and marked as ended (or as given up for a newer one).
         *
         * @param results per plan entry its outcome; an entry without one keeps what it had
         * @param why     {@code ""} when the searches ended, else why the research was given up
         */
        public String finished(Map<String, EntryResult> results, String why, long timeMillis) {
            return finished(results, why, timeMillis, null);
        }

        /**
         * The same with the new sources none of its searches counted ({@link Additions#getFurther()}).
         *
         * @param further {@code null} when not counted
         */
        public String finished(Map<String, EntryResult> results, String why, long timeMillis,
                               Collection<String> further) {
            return finished(results, why, timeMillis, further, null);
        }

        /**
         * The same with every source that came in with the research ({@link Additions#getCame()}).
         *
         * @param came {@code null} when not counted
         */
        public String finished(Map<String, EntryResult> results, String why, long timeMillis,
                               Collection<String> further, Collection<String> came) {
            return finished(results, why, timeMillis, further, came, null);
        }

        /**
         * The same with the sources of {@code came} that had no text when the research ended
         * ({@link Additions#getCameWithoutText()}): {@code neueQuellenIds} names only sources with text, and
         * {@code neueTrefferOhneTextIds} the rest.
         *
         * @param withoutText {@code null} when not told: then {@code neueQuellenIds} names every source of {@code came}
         */
        public String finished(Map<String, EntryResult> results, String why, long timeMillis,
                               Collection<String> further, Collection<String> came, Collection<String> withoutText) {
            JsonObject copy = json.deepCopy();
            for (com.google.gson.JsonElement element : copy.getAsJsonArray("suchen")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject s = element.getAsJsonObject();
                EntryResult result = results == null ? null : results.get(text(s, "eintrag"));
                if (result != null) {
                    result.into(s);
                }
            }
            if (further != null) {
                copy.add("weitereQuellenIds", ids(further));
            }
            if (came != null) {
                Set<String> read = clean(came);
                if (withoutText != null) {
                    Set<String> unread = clean(withoutText);
                    unread.retainAll(read);
                    read.removeAll(unread);
                    copy.add("neueTrefferOhneTextIds", ids(new java.util.TreeSet<String>(unread)));
                }
                copy.add("neueQuellenIds", ids(new java.util.TreeSet<String>(read)));
            }
            copy.addProperty("beendet", true);
            copy.addProperty("ende", java.time.Instant.ofEpochMilli(timeMillis).toString());
            if (why != null && !why.isEmpty()) {
                copy.addProperty("abgebrochen", why);
            }
            return pretty(copy);
        }

        /**
         * The ended record with the outcome of searches that ended after it: a search its source limit held back
         * runs once the user raises the limit and the plan runs on. They are marked {@code nachtraeglich}; their
         * sources no longer count as further sources and count as come in with the research. The end stays.
         *
         * @param results per plan entry its outcome
         * @param sources the sources those searches brought
         */
        public String updated(Map<String, EntryResult> results, Collection<String> sources) {
            JsonObject copy = json.deepCopy();
            for (com.google.gson.JsonElement element : copy.getAsJsonArray("suchen")) {
                if (!element.isJsonObject()) {
                    continue;
                }
                JsonObject s = element.getAsJsonObject();
                EntryResult result = results == null ? null : results.get(text(s, "eintrag"));
                if (result != null) {
                    result.into(s);
                    s.addProperty("nachtraeglich", true);
                }
            }
            Set<String> brought = clean(sources);
            Set<String> further = getFurtherSources();
            if (further != null) {
                further.removeAll(brought);
                copy.add("weitereQuellenIds", ids(further));
            }
            Set<String> came = getNewSources();
            if (came != null) {
                came.addAll(brought);
                Set<String> before = getSourcesBefore();
                if (before != null) {
                    came.removeAll(before);
                }
                // a search accepts what it read: its sources have text; a hit still unread stays apart
                Set<String> unread = getNewSourcesWithoutText();
                if (unread != null) {
                    unread.removeAll(brought);
                    unread.retainAll(came);
                    came.removeAll(unread);
                    copy.add("neueTrefferOhneTextIds", ids(new java.util.TreeSet<String>(unread)));
                }
                copy.add("neueQuellenIds", ids(new java.util.TreeSet<String>(came)));
            }
            return pretty(copy);
        }

        private static String text(JsonObject json, String key) {
            com.google.gson.JsonElement value = json.get(key);
            return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
        }
    }

    /** One search of a stored record, as {@link Recorded#getSearches()} reads it. Immutable. */
    public static final class RecordedSearch {
        private final String entry;
        private final String questionId;
        private final String questionText;
        private final String kind;
        private final String status;
        private final int sources;
        private final List<String> sourceIds;

        RecordedSearch(String entry, String questionId, String questionText, String kind, String status, int sources,
                       List<String> sourceIds) {
            this.entry = entry;
            this.questionId = questionId;
            this.questionText = questionText;
            this.kind = kind;
            this.status = status;
            this.sources = sources;
            this.sourceIds = sourceIds == null ? null : java.util.Collections.unmodifiableList(
                    new ArrayList<String>(sourceIds));
        }

        public String getEntry() {
            return entry;
        }

        /** The id of the question in the run the research was planned for. */
        public String getQuestionId() {
            return questionId;
        }

        public String getQuestionText() {
            return questionText;
        }

        /** {@link OpenQuestions.Kind} by name. */
        public String getKind() {
            return kind;
        }

        /** The state of its plan entry once the searches ended; {@code ""} before. */
        public String getStatus() {
            return status;
        }

        /** The sources it accepted; -1 while it has not ended. */
        public int getSources() {
            return sources;
        }

        /** The ids of the sources it accepted; {@code null} when the record does not name them. */
        public List<String> getSourceIds() {
            return sourceIds;
        }

        private List<String> requests;

        RecordedSearch withRequests(List<String> ids) {
            this.requests = ids == null ? null : java.util.Collections.unmodifiableList(new ArrayList<String>(ids));
            return this;
        }

        /**
         * The search requests that ran for it (its entry and the ones that replaced it, each run of them); a source of
         * one of them that becomes evidence later belongs to it. {@code null} when the record does not name them.
         */
        public List<String> getRequestIds() {
            return requests;
        }

        private boolean late;
        private String ranAs = "";

        RecordedSearch withLate(boolean late, String ranAs) {
            this.late = late;
            this.ranAs = ranAs == null ? "" : ranAs;
            return this;
        }

        /** Whether its outcome was written after the research ended ({@code nachtraeglich}, {@link Recorded#updated}). */
        public boolean isLate() {
            return late;
        }

        /** The plan entry it ran as when another took its place ({@code liefAls}); empty when its own. */
        public String getRanAs() {
            return ranAs;
        }
    }

    /** What one plan entry of a follow-up search came to. */
    public static final class EntryResult {
        final String status;
        final int sources;
        final String note;
        final String ranAs;
        /** The accepted sources by id; {@code null} when only their number is known. */
        final List<String> sourceIds;
        /** The search requests that ran for it; {@code null} when not known. */
        private List<String> requests;

        /**
         * This result with the search requests that ran for its search: the next book run counts a source of one of
         * them that became evidence after the research ended as this search's.
         */
        public EntryResult withRequests(Collection<String> ids) {
            this.requests = ids == null ? null : java.util.Collections.unmodifiableList(new ArrayList<String>(
                    clean(ids)));
            return this;
        }

        public EntryResult(String status, int sources, String note) {
            this(status, sources, note, "");
        }

        /**
         * @param ranAs the plan entry that ran in the recorded one's place (the plan replaced it after its retries),
         *              {@code ""} when it ran under its own
         */
        public EntryResult(String status, int sources, String note, String ranAs) {
            this.status = status == null ? "" : status;
            this.sources = Math.max(0, sources);
            this.note = note == null ? "" : note;
            this.ranAs = ranAs == null ? "" : ranAs;
            this.sourceIds = null;
        }

        /**
         * @param sourceIds the sources the search accepted, by id: the next book run tells by them whether they
         *                  reached its basket ({@link FollowUpEffect})
         */
        public EntryResult(String status, Collection<String> sourceIds, String note, String ranAs) {
            this.status = status == null ? "" : status;
            this.sourceIds = sourceIds == null ? java.util.Collections.<String>emptyList()
                    : java.util.Collections.unmodifiableList(new ArrayList<String>(sourceIds));
            this.sources = this.sourceIds.size();
            this.note = note == null ? "" : note;
            this.ranAs = ranAs == null ? "" : ranAs;
        }

        void into(JsonObject search) {
            search.addProperty("stand", status);
            search.addProperty("quellen", sources);
            if (sourceIds != null) {
                JsonArray ids = new JsonArray();
                for (String id : sourceIds) {
                    ids.add(id);
                }
                search.add("quellenIds", ids);
            }
            // a later outcome replaces an earlier one whole (a late one over the first, a rerun over a late skip)
            if (!note.isEmpty()) {
                search.addProperty("hinweis", note);
            } else {
                search.remove("hinweis");
            }
            if (!ranAs.isEmpty()) {
                search.addProperty("liefAls", ranAs);
            } else {
                search.remove("liefAls");
            }
            if (requests != null) {
                JsonArray ids = new JsonArray();
                for (String id : requests) {
                    ids.add(id);
                }
                search.add("anfragen", ids);
            }
        }
    }
}
