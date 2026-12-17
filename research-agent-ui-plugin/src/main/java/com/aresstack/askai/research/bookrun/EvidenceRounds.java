package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.evidence.EvidenceJudge;
import com.aresstack.askai.research.memory.EvidenceVerdict;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * How much the evidence check of a book run reads per question: the first reading (the calls the run gives every
 * question, {@link BookRun.Settings#withEvidenceCalls}), then further rounds of one context-sized call each (without
 * a small remainder call, {@link #withoutSmallRemainder}), only for the questions that still lack what a section needs, until the rule is met, the cap is reached or the question's
 * candidates are used up. A round asks all short questions at once ({@link EvidenceBundleJudge#judgeAll}); a question
 * that has what it needs gets no further call. The call of a round holds texts the question has no verdict for yet:
 * a candidate that repeats a judged text rides along and takes no room, since the check takes the verdict over.
 *
 * <p>The rule: at least {@link #getMinDirect()} texts of direct evidence from at least {@link #getMinSources()}
 * sources, one of them of tier {@link #getGoodTier()} or better ({@link SourceTiers}). A text counts once whatever
 * source carries it (its text key), for the source the evidence check gave it. The cap counts the calls of the
 * reading, the first ones included: context-sized bundles, not the model's attempts (a bundle the bound on one answer
 * splits or a call that is repaired costs more attempts, which the reading reports apart). Nothing in the rule or the
 * cap depends on the model or its context: on a large context the first reading already holds hundreds of passages
 * per question and the rule is met at once; on a small one the rounds go on where a question is still short.
 *
 * <p>Why (stock replay of the first real book, 11.12.2026, 33 questions): on a 16,384-token context the two calls of
 * the check read 117 passages per question and found direct evidence for 25 questions, for 23 from two sources; with
 * these rounds 137 calls instead of 66 found it for all 33, all from two sources. A question the cap leaves without
 * direct evidence stays a gap; nothing is padded.
 *
 * <p>Verdicts of the last run ({@link #read(EvidenceBundleJudge, Map, Set, int, Collection, Function,
 * BooleanSupplier, Consumer)}, a run that keeps the last run's outline and questions): a question's kept verdict on a
 * text that is still among its candidates stands for that text, on the first candidate that carries it now, and the
 * model is not asked for it again; the rule counts it from the start, and in the reading a candidate with such a text
 * rides along like a judged one. The model is asked only for texts without a verdict, so a second run loses no
 * answer by the variance of the check (round 4 of 11.12.2026: the same two calls on the same passages gave a question
 * 10 and 7 direct texts, and a question answered from 3 sources lost all of them) and its check costs only the new
 * texts. A kept FEHLER is no verdict and is asked again.
 */
public final class EvidenceRounds {

    public static final int DEFAULT_MAX_CALLS = 6;
    public static final int DEFAULT_MIN_DIRECT = 6;
    public static final int DEFAULT_MIN_SOURCES = 3;
    public static final int DEFAULT_GOOD_TIER = 2;

    /** Why the reading of a question ended. */
    public enum End {
        /** The question has what the rule asks. */
        REGEL_ERFUELLT,
        /** The cap of calls is reached and the rule is not met. */
        DECKEL,
        /** Every candidate of the question is read and the rule is not met. */
        KORB_ERSCHOEPFT
    }

    private final int maxCalls;
    private final int minDirect;
    private final int minSources;
    private final int goodTier;

    /**
     * @param maxCalls   the calls of the reading at most, the first reading included; at or below the first reading no
     *                   further round runs
     * @param minDirect  texts of direct evidence the rule asks for (at least 1)
     * @param minSources sources of that direct evidence the rule asks for (at least 1)
     * @param goodTier   the tier one of those sources must have or better (1 to {@link SourceTiers#TIERS}; the last
     *                   tier asks nothing of the kind)
     */
    public EvidenceRounds(int maxCalls, int minDirect, int minSources, int goodTier) {
        this.maxCalls = Math.max(0, maxCalls);
        this.minDirect = Math.max(1, minDirect);
        this.minSources = Math.max(1, minSources);
        this.goodTier = Math.max(1, Math.min(SourceTiers.TIERS, goodTier));
    }

    /** At most 6 calls; 6 texts of direct evidence from 3 sources, one of the first or second tier. */
    public static EvidenceRounds defaults() {
        return new EvidenceRounds(DEFAULT_MAX_CALLS, DEFAULT_MIN_DIRECT, DEFAULT_MIN_SOURCES, DEFAULT_GOOD_TIER);
    }

    /** The first reading only, no further round; the rule of {@link #defaults} is still reported per question. */
    public static EvidenceRounds none() {
        return new EvidenceRounds(0, DEFAULT_MIN_DIRECT, DEFAULT_MIN_SOURCES, DEFAULT_GOOD_TIER);
    }

    public int getMaxCalls() {
        return maxCalls;
    }

    public int getMinDirect() {
        return minDirect;
    }

    public int getMinSources() {
        return minSources;
    }

    public int getGoodTier() {
        return goodTier;
    }

    /** The calls of the reading at most when the first reading is {@code firstCalls}. */
    public int capOf(int firstCalls) {
        return Math.max(Math.max(1, firstCalls), maxCalls);
    }

    /** Whether further rounds run after a first reading of {@code firstCalls}. */
    public boolean roundsAfter(int firstCalls) {
        return capOf(firstCalls) > Math.max(1, firstCalls);
    }

    /**
     * Whether the verdicts of one question meet the rule.
     *
     * @param verdicts     the question's verdicts so far
     * @param tierOfSource the tier of a source by its id ({@link SourceTiers#tierOf})
     */
    public boolean met(Collection<EvidenceVerdict> verdicts, Function<String, Integer> tierOfSource) {
        Map<String, EvidenceVerdict> texts = new LinkedHashMap<String, EvidenceVerdict>();
        for (EvidenceVerdict verdict : verdicts) {
            if (verdict.getKind() == EvidenceVerdict.Kind.BELEGT) {
                String key = verdict.getTextKey().isEmpty() ? "#" + verdict.getPassageId() : verdict.getTextKey();
                if (!texts.containsKey(key)) {
                    texts.put(key, verdict);
                }
            }
        }
        Set<String> sources = new LinkedHashSet<String>();
        boolean good = false;
        for (EvidenceVerdict verdict : texts.values()) {
            sources.add(verdict.getSourceId());
            Integer tier = tierOfSource.apply(verdict.getSourceId());
            good |= (tier == null ? 2 : tier.intValue()) <= goodTier;
        }
        return texts.size() >= minDirect && sources.size() >= minSources && good;
    }

    /** The rule for the report of the run, in German. */
    public String describe(int firstCalls) {
        int first = Math.max(1, firstCalls);
        String reading = first == 1 ? "die ein Aufruf im Kontext fasst" : "die " + first + " Aufrufe im Kontext fassen";
        String tier = goodTier < SourceTiers.TIERS ? (goodTier == 1 ? "der ersten Stufe" : "der ersten oder zweiten Stufe")
                : "";
        String rule = (minDirect == 1 ? "einen direkten Beleg" : minDirect + " direkte Belege")
                + (minSources == 1 ? " aus einer Quelle" + (tier.isEmpty() ? "" : " " + tier)
                : " aus " + minSources + " Quellen" + (tier.isEmpty() ? "" : " (eine davon " + tier + ")"));
        if (!roundsAfter(first)) {
            return "Belegprüfung je Frage: die nächsten Passagen, " + reading + ", gefragt in Aufrufen mit begrenzter "
                    + "Antwort; keine weiteren Runden. Gezählt wird, ob eine Frage " + rule + " hat.";
        }
        return "Belegprüfung je Frage in Runden: zuerst die nächsten Passagen, " + reading + ", dann je Runde ein "
                + "weiterer Aufruf mit noch nicht geprüften Texten, bis die Frage " + rule + " hat, höchstens "
                + capOf(first) + " Aufrufe je Frage; gefragt in Aufrufen mit begrenzter Antwort.";
    }

    /** What the check read of one question and why it stopped. */
    public static final class Reading {
        private final int calls;
        private final int passages;
        private final int modelCalls;
        private final End end;
        private final int kept;
        private final int fresh;

        Reading(int calls, int passages, int modelCalls, End end) {
            this(calls, passages, modelCalls, end, 0, 0);
        }

        Reading(int calls, int passages, int modelCalls, End end, int kept, int fresh) {
            this.calls = calls;
            this.passages = passages;
            this.modelCalls = modelCalls;
            this.end = end;
            this.kept = Math.max(0, kept);
            this.fresh = Math.max(0, fresh);
        }

        /** The context-sized calls of the reading (bundles), the first reading included. */
        public int getCalls() {
            return calls;
        }

        /** The candidates handed to the check, the same text twice included. */
        public int getPassages() {
            return passages;
        }

        /** The model's attempts for this question: splits of a bundle, repairs and second tries included. */
        public int getModelCalls() {
            return modelCalls;
        }

        public End getEnd() {
            return end;
        }

        /** The texts whose verdict came from the last run: the model was not asked for them. */
        public int getKept() {
            return kept;
        }

        /** The texts the model gave a verdict on in this run (a text the check could not judge left out). */
        public int getFresh() {
            return fresh;
        }

        /**
         * {@code "117 Passagen in 2 Aufrufen, Regel erfüllt"}; with verdicts of the last run
         * {@code "117 Passagen in 1 Aufruf, 40 Urteile aus dem letzten Lauf, Regel erfüllt"}.
         */
        public String describe() {
            return passages + (passages == 1 ? " Passage" : " Passagen") + " in " + calls
                    + (calls == 1 ? " Aufruf" : " Aufrufen") + (kept == 0 ? "" : ", " + kept
                    + (kept == 1 ? " Urteil" : " Urteile") + " aus dem letzten Lauf") + ", " + label(end);
        }

        static String label(End end) {
            switch (end) {
                case REGEL_ERFUELLT:
                    return "Regel erfüllt";
                case DECKEL:
                    return "Deckel erreicht";
                default:
                    return "Korb erschöpft";
            }
        }
    }

    /** The readings of all questions added up. */
    public static final class Totals {
        private final int questions;
        private final int calls;
        private final int passages;
        private final int modelCalls;
        private final int met;
        private final int capped;
        private final int exhausted;
        private final int kept;
        private final int fresh;

        Totals(int questions, int calls, int passages, int modelCalls, int met, int capped, int exhausted, int kept,
               int fresh) {
            this.kept = kept;
            this.fresh = fresh;
            this.questions = questions;
            this.calls = calls;
            this.passages = passages;
            this.modelCalls = modelCalls;
            this.met = met;
            this.capped = capped;
            this.exhausted = exhausted;
        }

        public int getQuestions() {
            return questions;
        }

        public int getCalls() {
            return calls;
        }

        public int getPassages() {
            return passages;
        }

        public int getModelCalls() {
            return modelCalls;
        }

        /** The questions whose reading ended with the rule met. */
        public int getMet() {
            return met;
        }

        /** The questions whose reading ended at the cap. */
        public int getCapped() {
            return capped;
        }

        /** The questions whose reading ended with every candidate read. */
        public int getExhausted() {
            return exhausted;
        }

        /** The verdicts taken from the last run ({@link Reading#getKept()}). */
        public int getKept() {
            return kept;
        }

        /** The texts the model gave a verdict on in this run ({@link Reading#getFresh()}). */
        public int getFresh() {
            return fresh;
        }

        /** {@code "33 Fragen: 7360 Passagen in 137 Aufrufen; Regel erfüllt bei 31, ..."}, in German. */
        public String describe() {
            return questions + (questions == 1 ? " Frage: " : " Fragen: ") + passages
                    + (passages == 1 ? " Passage" : " Passagen") + " in " + calls + (calls == 1 ? " Aufruf"
                    : " Aufrufen") + "; Regel erfüllt bei " + met + ", Deckel erreicht bei " + capped
                    + ", Korb erschöpft bei " + exhausted;
        }
    }

    /** The readings added up; a {@code null} reading is left out. */
    public static Totals totals(Collection<Reading> readings) {
        int questions = 0;
        int calls = 0;
        int passages = 0;
        int modelCalls = 0;
        int met = 0;
        int capped = 0;
        int exhausted = 0;
        int kept = 0;
        int fresh = 0;
        for (Reading reading : readings) {
            if (reading == null) {
                continue;
            }
            questions++;
            calls += reading.getCalls();
            passages += reading.getPassages();
            modelCalls += reading.getModelCalls();
            met += reading.getEnd() == End.REGEL_ERFUELLT ? 1 : 0;
            capped += reading.getEnd() == End.DECKEL ? 1 : 0;
            exhausted += reading.getEnd() == End.KORB_ERSCHOEPFT ? 1 : 0;
            kept += reading.getKept();
            fresh += reading.getFresh();
        }
        return new Totals(questions, calls, passages, modelCalls, met, capped, exhausted, kept, fresh);
    }

    /** The outcome of the check over all questions. */
    public static final class Outcome {
        private final List<EvidenceVerdict> verdicts;
        private final Map<String, Reading> readings;
        private final Set<String> failedQuestions;
        private final int withoutVerdict;
        private final int rounds;

        Outcome(List<EvidenceVerdict> verdicts, Map<String, Reading> readings, Set<String> failedQuestions,
                int withoutVerdict, int rounds) {
            this.verdicts = Collections.unmodifiableList(new ArrayList<EvidenceVerdict>(verdicts));
            this.readings = Collections.unmodifiableMap(new LinkedHashMap<String, Reading>(readings));
            this.failedQuestions = Collections.unmodifiableSet(new LinkedHashSet<String>(failedQuestions));
            this.withoutVerdict = withoutVerdict;
            this.rounds = rounds;
        }

        /** The verdicts in the order they came: the first reading as the check gave it, then round by round. */
        public List<EvidenceVerdict> getVerdicts() {
            return verdicts;
        }

        /** The reading per question id, in the order the questions were given. */
        public Map<String, Reading> getReadings() {
            return readings;
        }

        /** The questions with at least one passage the check gave no verdict on. */
        public Set<String> getFailedQuestions() {
            return failedQuestions;
        }

        /** The passages without a verdict over all questions. */
        public int getWithoutVerdict() {
            return withoutVerdict;
        }

        /** The rounds after the first reading that asked at least one question. */
        public int getRounds() {
            return rounds;
        }
    }

    /**
     * Reads every question: its first reading, then the rounds.
     *
     * @param judge        the evidence check
     * @param ordered      per question its candidates in the order they are read
     * @param whole        the questions whose candidates are read whole in the first reading (a question of a group:
     *                     its group's passages); the others read what {@code firstCalls} calls hold
     * @param firstCalls   the calls of the first reading
     * @param tierOfSource the tier of a source by its id
     * @param stop         asked before every round; {@code true} ends the reading where it is
     * @param log          a line per round; {@code null} for none
     */
    public Outcome read(EvidenceBundleJudge judge, Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>>
            ordered, Set<EvidenceJudge.Question> whole, int firstCalls, Function<String, Integer> tierOfSource,
                        BooleanSupplier stop, Consumer<String> log) {
        return read(judge, ordered, whole, firstCalls, Collections.<EvidenceVerdict>emptyList(), tierOfSource, stop,
                log);
    }

    /**
     * Reads every question as {@link #read(EvidenceBundleJudge, Map, Set, int, Function, BooleanSupplier, Consumer)}
     * does, with the verdicts of the last run: a question's verdict on a text still among its candidates is taken, on
     * the first candidate that carries the text now, and the model is asked only for texts without one. The rule
     * counts the taken verdicts from the start; the first reading reads the same candidates as without them, and
     * asks the model only for those without a verdict; its calls are the calls those texts take.
     *
     * @param kept the verdicts of the last run; FEHLER ones and those of other questions are left out; may be empty
     */
    public Outcome read(EvidenceBundleJudge judge, Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>>
            ordered, Set<EvidenceJudge.Question> whole, int firstCalls, Collection<EvidenceVerdict> kept,
                        Function<String, Integer> tierOfSource, BooleanSupplier stop, Consumer<String> log) {
        int first = Math.max(1, firstCalls);
        int cap = capOf(first);
        Map<String, Map<String, EvidenceVerdict>> keptOf = byText(kept);
        Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> work =
                new LinkedHashMap<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>>();
        // calls, passages read, model calls, verdicts taken from the last run
        Map<String, int[]> state = new LinkedHashMap<String, int[]>();
        List<EvidenceVerdict> verdicts = new ArrayList<EvidenceVerdict>();
        Map<String, List<EvidenceVerdict>> byQuestion = new LinkedHashMap<String, List<EvidenceVerdict>>();
        Set<EvidenceVerdict> recorded = Collections.newSetFromMap(new IdentityHashMap<EvidenceVerdict, Boolean>());
        Set<EvidenceVerdict> taken = Collections.newSetFromMap(new IdentityHashMap<EvidenceVerdict, Boolean>());
        for (Map.Entry<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> entry : ordered.entrySet()) {
            String id = entry.getKey().getId();
            List<EvidenceBundleJudge.Candidate> candidates = entry.getValue();
            List<EvidenceBundleJudge.Candidate> read = whole != null && whole.contains(entry.getKey()) ? candidates
                    : judge.fitting(entry.getKey(), candidates, first);
            work.put(entry.getKey(), read);
            List<EvidenceVerdict> own = carried(judge, candidates, keptOf.get(id));
            for (EvidenceVerdict verdict : own) {
                recorded.add(verdict);
                taken.add(verdict);
                verdicts.add(verdict);
                byQuestion.computeIfAbsent(id, k -> new ArrayList<EvidenceVerdict>()).add(verdict);
            }
            int calls = own.isEmpty() ? callsOf(judge, entry.getKey(), read)
                    : callsOf(judge, entry.getKey(), asked(judge, read, own));
            state.put(id, new int[]{calls, read.size(), 0, own.size()});
        }
        Set<String> failedQuestions = new LinkedHashSet<String>();
        int[] withoutVerdict = new int[1];
        // the first reading as the check has always recorded it: a text read twice in it gives its verdict twice; a
        // verdict taken from the last run is recorded once, above
        take(judge.judgeAll(work, new ArrayList<EvidenceVerdict>(taken), 1), work, taken, verdicts, byQuestion,
                recorded, state, failedQuestions, withoutVerdict);

        Map<String, End> ended = new LinkedHashMap<String, End>();
        int rounds = 0;
        while (true) {
            Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> next =
                    new LinkedHashMap<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>>();
            for (Map.Entry<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> entry : ordered.entrySet()) {
                String id = entry.getKey().getId();
                if (ended.containsKey(id)) {
                    continue;
                }
                int[] s = state.get(id);
                List<EvidenceVerdict> own = byQuestion.getOrDefault(id, Collections.<EvidenceVerdict>emptyList());
                if (met(own, tierOfSource)) {
                    ended.put(id, End.REGEL_ERFUELLT);
                } else if (s[1] >= entry.getValue().size()) {
                    ended.put(id, End.KORB_ERSCHOEPFT);
                } else if (s[0] >= cap) {
                    ended.put(id, End.DECKEL);
                } else {
                    List<EvidenceBundleJudge.Candidate> window = window(judge, entry.getKey(), entry.getValue(),
                            s[1], own);
                    if (window.isEmpty()) {
                        // what is left only repeats texts the question has a verdict for: nothing new to read
                        s[1] = entry.getValue().size();
                        ended.put(id, End.KORB_ERSCHOEPFT);
                    } else {
                        next.put(entry.getKey(), window);
                    }
                }
            }
            if (next.isEmpty() || (stop != null && stop.getAsBoolean())) {
                for (EvidenceJudge.Question question : next.keySet()) {
                    ended.put(question.getId(), End.DECKEL);
                }
                break;
            }
            rounds++;
            if (log != null) {
                log.accept("book run: evidence round " + (first + rounds) + ": " + next.size() + " of "
                        + ordered.size() + " questions still short of " + minDirect + " direct evidence texts from "
                        + minSources + " sources");
            }
            for (Map.Entry<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> entry : next.entrySet()) {
                int[] s = state.get(entry.getKey().getId());
                s[0]++;
                s[1] += entry.getValue().size();
            }
            take(judge.judgeAll(next, verdicts, 1), next, recorded, verdicts, byQuestion, recorded, state,
                    failedQuestions, withoutVerdict);
        }
        Map<String, Reading> readings = new LinkedHashMap<String, Reading>();
        for (EvidenceJudge.Question question : ordered.keySet()) {
            int[] s = state.get(question.getId());
            Set<String> fresh = new java.util.HashSet<String>();
            for (EvidenceVerdict verdict : byQuestion.getOrDefault(question.getId(),
                    Collections.<EvidenceVerdict>emptyList())) {
                if (!taken.contains(verdict) && verdict.getKind() != EvidenceVerdict.Kind.FEHLER) {
                    fresh.add(verdict.getTextKey());
                }
            }
            readings.put(question.getId(), new Reading(s[0], s[1], s[2], ended.get(question.getId()), s[3],
                    fresh.size()));
        }
        inReadingOrder(verdicts, byQuestion, ordered, taken);
        return new Outcome(verdicts, readings, failedQuestions, withoutVerdict[0], rounds);
    }

    /**
     * Puts each question's verdicts back in the order of its candidates where verdicts of the last run were taken.
     * They are recorded before the first reading, so they would stand ahead of every verdict of this run; but the
     * order of the verdicts is the order the writer's pack is cut in (the stronger half in front, one seat per
     * further host: {@code SourceTier.rank}), and it must follow the reading: new direct evidence on the nearest
     * candidate comes first, as in a run without them. Each question keeps the places its verdicts hold in the list;
     * the order of a question without a taken verdict is left as it is.
     */
    static void inReadingOrder(List<EvidenceVerdict> verdicts, Map<String, List<EvidenceVerdict>> byQuestion,
                               Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> ordered,
                               Set<EvidenceVerdict> taken) {
        if (taken.isEmpty()) {
            return;
        }
        Map<EvidenceVerdict, String> questionOf = new IdentityHashMap<EvidenceVerdict, String>();
        for (Map.Entry<String, List<EvidenceVerdict>> question : byQuestion.entrySet()) {
            for (EvidenceVerdict verdict : question.getValue()) {
                questionOf.put(verdict, question.getKey());
            }
        }
        for (Map.Entry<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> entry : ordered.entrySet()) {
            String id = entry.getKey().getId();
            List<EvidenceVerdict> own = byQuestion.getOrDefault(id, Collections.<EvidenceVerdict>emptyList());
            boolean anyTaken = false;
            for (EvidenceVerdict verdict : own) {
                anyTaken |= taken.contains(verdict);
            }
            if (!anyTaken) {
                continue;
            }
            final Map<String, Integer> position = new java.util.HashMap<String, Integer>();
            for (EvidenceBundleJudge.Candidate candidate : entry.getValue()) {
                position.putIfAbsent(candidate.getPassage().getPassageId(), position.size());
            }
            List<Integer> slots = new ArrayList<Integer>();
            List<EvidenceVerdict> mine = new ArrayList<EvidenceVerdict>();
            for (int i = 0; i < verdicts.size(); i++) {
                if (id.equals(questionOf.get(verdicts.get(i)))) {
                    slots.add(i);
                    mine.add(verdicts.get(i));
                }
            }
            // stable: two verdicts on one passage (a text read twice) keep their order
            Collections.sort(mine, new java.util.Comparator<EvidenceVerdict>() {
                public int compare(EvidenceVerdict a, EvidenceVerdict b) {
                    return Integer.compare(position.getOrDefault(a.getPassageId(), Integer.MAX_VALUE),
                            position.getOrDefault(b.getPassageId(), Integer.MAX_VALUE));
                }
            });
            for (int i = 0; i < slots.size(); i++) {
                verdicts.set(slots.get(i), mine.get(i));
            }
        }
    }

    /**
     * The results of one round into the verdicts. A verdict among {@code skip} is not recorded again: in a later round
     * one the check took over from an earlier round (same question, same text), which would only move that evidence
     * behind the new one; in the first reading one taken from the last run, recorded before it.
     */
    private static void take(List<EvidenceBundleJudge.Result> results,
                             Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> asked,
                             Set<EvidenceVerdict> skip, List<EvidenceVerdict> verdicts,
                             Map<String, List<EvidenceVerdict>> byQuestion, Set<EvidenceVerdict> recorded,
                             Map<String, int[]> state, Set<String> failedQuestions, int[] withoutVerdict) {
        List<EvidenceJudge.Question> questions = new ArrayList<EvidenceJudge.Question>(asked.keySet());
        for (int i = 0; i < results.size() && i < questions.size(); i++) {
            String id = questions.get(i).getId();
            EvidenceBundleJudge.Result result = results.get(i);
            int attempts = 0;
            for (EvidenceBundleJudge.Call call : result.getCalls()) {
                attempts += call.getAttempts();
            }
            state.get(id)[2] += attempts;
            int failed = 0;
            for (EvidenceVerdict verdict : result.getVerdicts()) {
                if (skip.contains(verdict)) {
                    continue;
                }
                recorded.add(verdict);
                verdicts.add(verdict);
                byQuestion.computeIfAbsent(id, k -> new ArrayList<EvidenceVerdict>()).add(verdict);
                failed += verdict.getKind() == EvidenceVerdict.Kind.FEHLER ? 1 : 0;
            }
            if (failed > 0) {
                failedQuestions.add(id);
                withoutVerdict[0] += failed;
            }
        }
    }

    /** The kept verdicts by question id and text key, the first per text; FEHLER and keyless ones left out. */
    static Map<String, Map<String, EvidenceVerdict>> byText(Collection<EvidenceVerdict> kept) {
        Map<String, Map<String, EvidenceVerdict>> out = new java.util.HashMap<String, Map<String, EvidenceVerdict>>();
        if (kept == null) {
            return out;
        }
        for (EvidenceVerdict verdict : kept) {
            if (verdict.getKind() != EvidenceVerdict.Kind.FEHLER && !verdict.getTextKey().startsWith("passage:")) {
                out.computeIfAbsent(verdict.getQuestionId(), k -> new java.util.HashMap<String, EvidenceVerdict>())
                        .putIfAbsent(verdict.getTextKey(), verdict);
            }
        }
        return out;
    }

    /**
     * The kept verdicts of one question whose text is among its candidates, each on the first candidate that carries
     * the text now, in the order of the candidates; empty without kept verdicts.
     */
    static List<EvidenceVerdict> carried(EvidenceBundleJudge judge, List<EvidenceBundleJudge.Candidate> candidates,
                                         Map<String, EvidenceVerdict> kept) {
        List<EvidenceVerdict> out = new ArrayList<EvidenceVerdict>();
        if (kept == null || kept.isEmpty()) {
            return out;
        }
        Set<String> seen = new java.util.HashSet<String>();
        for (EvidenceBundleJudge.Candidate candidate : candidates) {
            String key = judge.textKey(candidate);
            EvidenceVerdict verdict = key.isEmpty() ? null : kept.get(key);
            if (verdict != null && seen.add(key)) {
                EvidenceJudge.Passage passage = candidate.getPassage();
                out.add(verdict.atPassage(passage.getPassageId(), passage.getSourceId(), passage.getSourceUrl()));
            }
        }
        return out;
    }

    /**
     * The candidates of a reading the model is asked for: those whose text has no verdict among {@code known} and is
     * not one asked before it in the same reading (a passage without words is always asked).
     */
    static List<EvidenceBundleJudge.Candidate> asked(EvidenceBundleJudge judge,
                                                     List<EvidenceBundleJudge.Candidate> read,
                                                     Collection<EvidenceVerdict> known) {
        Set<String> keys = new java.util.HashSet<String>();
        for (EvidenceVerdict verdict : known) {
            keys.add(verdict.getTextKey());
        }
        List<EvidenceBundleJudge.Candidate> out = new ArrayList<EvidenceBundleJudge.Candidate>();
        for (EvidenceBundleJudge.Candidate candidate : read) {
            String key = judge.textKey(candidate);
            if (key.isEmpty() || keys.add(key)) {
                out.add(candidate);
            }
        }
        return out;
    }

    /**
     * The candidates of the next round of one question, from {@code from} on: as many not yet judged texts as one
     * context-sized call holds, without a small remainder call ({@link #withoutSmallRemainder}) while further new
     * texts are left behind them, with the candidates between them that repeat a text the question already has a
     * verdict for (the check takes that verdict over and asks nothing
     * for them, so they take no room). Empty when no candidate from {@code from} on has a new text.
     */
    static List<EvidenceBundleJudge.Candidate> window(EvidenceBundleJudge judge, EvidenceJudge.Question question,
                                                      List<EvidenceBundleJudge.Candidate> candidates, int from,
                                                      Collection<EvidenceVerdict> own) {
        Set<String> known = new java.util.HashSet<String>();
        for (EvidenceVerdict verdict : own) {
            if (verdict.getKind() != EvidenceVerdict.Kind.FEHLER) {
                known.add(verdict.getTextKey());
            }
        }
        List<EvidenceBundleJudge.Candidate> fresh = new ArrayList<EvidenceBundleJudge.Candidate>();
        List<Integer> at = new ArrayList<Integer>();
        Set<String> taken = new java.util.HashSet<String>();
        for (int i = from; i < candidates.size(); i++) {
            String key = judge.textKey(candidates.get(i));
            if (!key.isEmpty() && (known.contains(key) || !taken.add(key))) {
                continue; // a text already judged, or twice among the new ones: asked once, taken over for the rest
            }
            fresh.add(candidates.get(i));
            at.add(i);
        }
        int fits = judge.fitting(question, fresh, 1).size();
        if (fits < fresh.size()) {
            // the last new texts of a question are read in this round, a remainder call or not: no round for them
            fits = withoutSmallRemainder(fits, judge.passagesPerAnswer());
        }
        if (fits == 0) {
            return new ArrayList<EvidenceBundleJudge.Candidate>();
        }
        return new ArrayList<EvidenceBundleJudge.Candidate>(candidates.subList(from, at.get(fits - 1) + 1));
    }

    /**
     * What a round reads of the {@code fits} new texts one context holds when more are left behind them: the check
     * asks them in calls of {@code perAnswer} passages (the bound on one answer), and a last call of less than half an
     * answer is left to the next round, which reads those texts in a full call; a larger remainder is read. Stock
     * replay of the first real book (11.12.2026, 16,384 tokens): the context held about 58 new texts and one answer
     * 51, so every round asked a second call of about 7 texts beside its full one; the rounds took 135 context-sized
     * calls but 221 model calls, against 66 and 71 without rounds.
     */
    static int withoutSmallRemainder(int fits, int perAnswer) {
        int remainder = perAnswer < 1 ? 0 : fits % perAnswer;
        return fits > perAnswer && remainder < (perAnswer + 1) / 2 ? fits - remainder : fits;
    }

    /** The context-sized calls a reading of these candidates takes, in their order. */
    static int callsOf(EvidenceBundleJudge judge, EvidenceJudge.Question question,
                       List<EvidenceBundleJudge.Candidate> read) {
        int calls = 0;
        int from = 0;
        while (from < read.size()) {
            int taken = judge.fitting(question, read.subList(from, read.size()), 1).size();
            from += Math.max(1, taken);
            calls++;
        }
        return calls;
    }
}
