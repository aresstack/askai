package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.IdSequence;
import com.aresstack.askai.research.domain.Passage;
import com.aresstack.askai.research.domain.TopicProposal;
import com.aresstack.askai.research.domain.basket.BasketReader;
import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.evidence.EvidenceJudge;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.knowledge.StatementlessText;
import com.aresstack.askai.research.knowledge.TopicClusterer;
import com.aresstack.askai.research.knowledge.VectorMath;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.memory.QuestionEvidence;
import com.aresstack.askai.research.memory.ResearchMemory;
import com.aresstack.askai.research.memory.ResearchQuestion;
import com.aresstack.askai.research.memory.ResearchTopic;
import com.aresstack.askai.research.missionreport.BookSection;
import com.aresstack.askai.research.missionreport.MissionCheck;
import com.aresstack.askai.research.missionreport.MissionReport;
import com.aresstack.askai.research.planwriter.PassageLookup;
import com.aresstack.askai.research.planwriter.PlanSectionWriter;
import com.aresstack.askai.research.planwriter.WrittenSection;
import com.aresstack.askai.research.planwriter.WrittenSections;
import com.aresstack.askai.research.runtime.sourcerating.KnownDomains;
import com.aresstack.askai.research.runtime.sourcerating.SourceRater;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.sourcerating.SourceSample;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.ModelCallMetrics;
import com.aresstack.askai.research.runtime.writer.CitationValidator;
import com.aresstack.askai.research.sectionplan.SectionPlan;
import com.aresstack.askai.research.sectionplan.SectionPlanner;
import com.aresstack.askai.research.sentencecheck.SentenceVerdicts;

import java.io.IOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase 4, from the basket to the book (Angelo 27.11.2026; later Writing4j). The input is the book idea (mission and
 * Weidezaun, {@link ResearchFence}), the basket ({@link SourceBasket}, references with a {@link BasketReader}) and the
 * writing settings; nothing else. The concept of the research is not an input: mission and fence are the only measure.
 * <ol>
 * <li>{@link #open}, opening up the basket: a profile per source against the fence ({@link SourceRater}); the
 * passages of a source outside the fence and of the parts of a mixed source outside it (by the profile's headings)
 * are set aside with their reason, mixed and unclear sources stay; the clustering of the remaining passages
 * ({@link TopicClusterer}); questions from two sides, those the mission demands (Pflichtfragen) and per group those
 * its passages answer (Befundfragen), then every question checked against mission and fence
 * ({@link StockQuestions}). Questions outside the fence stay in the question list with their reason and are not
 * pursued. A demanded question goes to the group whose passages lie nearest to it.</li>
 * <li>{@link #write}: per question one evidence check ({@link EvidenceBundleJudge}, applicability against the
 * fence) over the passages of its group, for a demanded question over the passages nearest to it, as many as one call
 * of the check holds (the vectors only choose the candidates, the context window how many); a passage that is out of
 * date by its own words ({@link StalePassages}) is no candidate; the groups as topics, their questions and the
 * verdicts in the research memory;
 * the section plan from questions and evidence ({@link SectionPlanner}); the sections in order with the writing
 * memory and the bundled sentence check ({@link PlanSectionWriter}); the mission report ({@link MissionCheck}) and
 * per question where it is answered or why it stays open; a demanded question without evidence in the basket is a
 * gap for a further search.</li>
 * </ol>
 * Two modes, one code (Angelo 27.11.2026): the host gives the number of concurrent calls its research model takes
 * ({@link Settings} {@code capacity}, from the model port's capacity: 1 for a large model alone on one graphics card,
 * many for a cloud service). With 1 every step runs call after call; with more, profiles, group questions, the
 * question check and the evidence check run that many calls at once. Bundling by the context window holds in both
 * modes. The logical order stays: the sections are written one after another with the writing memory whatever the
 * capacity. Every model call is counted per step: calls, failures, tokens, time and model switches.
 * <p>
 * A failed call does not pass for an answer (Angelo 9.12.2026): an evidence check that gave no verdict is a failed
 * check on the question's line ({@link QuestionLine.State#PRUEFUNG_FEHLGESCHLAGEN}), never "no evidence", and the run
 * goes on; an embedding call gets {@link #EMBEDDING_ATTEMPTS} attempts and then stops the run with a
 * {@link StepFailure} that names the step, and so does a run led by the mission whose outline the model did not
 * give, since no question and no section can follow. Every step says how many of its pieces of work ended without
 * their result ({@link Step#getFailedTasks()} of {@link Step#getTasks()}).
 * <p>
 * A host follows and stops a run through {@link #watch}: the {@link Listener} hears every step begin and end and
 * every section before it is written; the stop is asked before every step and before every section and ends the run
 * with {@link Cancelled}; an embedding step asks it as well, before every chunk of texts and before every wait for
 * another attempt. A call in flight is not interrupted by the run itself.
 */
public final class BookRun {

    /** A passage of the basket with its source. */
    public static final class BasketPassage {
        private final String passageId;
        private final SourceBasket.SourceRef source;
        private final String domain;
        private final String heading;
        private final String text;

        public BasketPassage(String passageId, SourceBasket.SourceRef source, String domain, String heading,
                             String text) {
            this.passageId = passageId;
            this.source = source;
            this.domain = domain == null || domain.isEmpty() ? SourceSample.hostOf(source.getUrl()) : domain;
            this.heading = heading == null ? "" : heading;
            this.text = text == null ? "" : text;
        }

        public String getPassageId() {
            return passageId;
        }

        public String getSourceId() {
            return source.getSourceId();
        }

        /** The address of the passage's source. */
        public String getUrl() {
            return source.getUrl();
        }

        public String getHeading() {
            return heading;
        }

        public String getText() {
            return text;
        }
    }

    /** The writing settings; every value is a setting of the component it goes to. */
    public static final class Settings {
        private final String language;
        private final int targetWords;
        private final double groupDistance;
        private final int capacity;
        private final SourceRater.Options rater;
        private final StockQuestions.Options questions;
        private final EvidenceBundleJudge.Options judge;
        private final PlanSectionWriter.Options writer;
        private boolean missionLed;
        private int evidenceCalls = 1;
        private EvidenceRounds rounds = EvidenceRounds.none();
        private boolean sourceTiers = true;
        private boolean hostTiers = true;
        private boolean duplicatesDropped = true;
        private boolean staleDropped = true;
        private boolean statementlessDropped = true;
        private int requestedMinWords;
        private int requestedMaxWords;
        private KeptOutline kept;
        private List<EvidenceVerdict> keptVerdicts = Collections.emptyList();
        private Map<String, KeptProfiles.Kept> keptProfiles = Collections.emptyMap();

        /**
         * @param targetWords   the length the book is planned for; also the length asked for, unless
         *                      {@link #withRequestedWords} gives a range
         * @param groupDistance passages joined at or below this cosine distance form one group (the setting of the
         *                      topic analysis, {@link TopicClusterer#DEFAULT_TOPIC_DISTANCE})
         * @param capacity      the concurrent calls the research model takes, as the host's model port gives it (at
         *                      least 1); it sets the parallelism of every step but the writing
         */
        public Settings(String language, int targetWords, double groupDistance, int capacity,
                        SourceRater.Options rater, StockQuestions.Options questions, EvidenceBundleJudge.Options judge,
                        PlanSectionWriter.Options writer) {
            this.language = language == null || language.trim().isEmpty() ? "de" : language.trim();
            this.targetWords = targetWords;
            this.requestedMinWords = Math.max(0, targetWords);
            this.requestedMaxWords = Math.max(0, targetWords);
            this.groupDistance = groupDistance > 0 ? groupDistance : TopicClusterer.DEFAULT_TOPIC_DISTANCE;
            this.capacity = Math.max(1, capacity);
            SourceRater.Options r = rater == null ? SourceRater.Options.defaults() : rater;
            this.rater = new SourceRater.Options(this.capacity, r.getPassageChars());
            this.questions = (questions == null ? StockQuestions.Options.defaults() : questions)
                    .withParallel(this.capacity);
            this.judge = (judge == null ? EvidenceBundleJudge.Options.defaults() : judge).withParallel(this.capacity);
            this.writer = (writer == null ? PlanSectionWriter.Options.defaults().withLanguage(this.language) : writer)
                    .withParallel(1).withCheckParallel(this.capacity).withCheckBundled(true)
                    .withAttributionTail(false);
        }

        /**
         * The book led by its mission (Angelo 9.12.2026, "what works"): the outline, chapters, sections and their
         * questions, comes from mission and fence alone; the basket is not clustered and no questions are drafted
         * from groups. Every question is judged against the passages nearest to it. The cost follows the length of
         * the book, not the size of the basket.
         */
        public Settings withMissionLed(boolean value) {
            Settings copy = copy();
            copy.missionLed = value;
            return copy;
        }

        /**
         * The context-sized calls of the evidence check a question demanded by the mission reads: its candidates are
         * the passages nearest to it, as many as that many calls hold in the context (at least 1); the evidence check
         * asks them in calls whose answer stays within its bound.
         */
        public Settings withEvidenceCalls(int value) {
            Settings copy = copy();
            copy.evidenceCalls = Math.max(1, value);
            return copy;
        }

        /**
         * The rounds the evidence check reads after the first reading of {@link #withEvidenceCalls}: for a question
         * still short of what its rule asks, one more context-sized call per round up to the cap
         * ({@link EvidenceRounds}). {@link EvidenceRounds#none()} (the default) reads the first reading only;
         * {@code null} counts as that. A question of a group in a run not led by the mission reads its group's
         * passages whole and gets no round.
         */
        public Settings withEvidenceRounds(EvidenceRounds value) {
            Settings copy = copy();
            copy.rounds = value == null ? EvidenceRounds.none() : value;
            return copy;
        }

        /**
         * Whether the candidates of a question led by the mission are put in order by the kind of their source
         * before the evidence check reads them ({@link SourceTiers}); on unless switched off. It has no effect on a
         * run that is not led by the mission: there a question is judged against the passages of its group, all of
         * them.
         */
        public Settings withSourceTiers(boolean value) {
            Settings copy = copy();
            copy.sourceTiers = value;
            return copy;
        }

        /**
         * Whether a source's tier is one per host inside the run, with a page whose publisher sells or earns by what
         * it is about counted as the third tier ({@link SourceTiers#ofRun}, A17); on unless switched off. The tier
         * counts where tiers count: the stop rule's tier clause of the evidence check ({@link EvidenceRounds}), the
         * seats of the hosts in the order the check reads ({@link #withSourceTiers}) and in the writer's package.
         * Off, each source keeps the tier of its kind alone, as before.
         */
        public Settings withHostTiers(boolean value) {
            Settings copy = copy();
            copy.hostTiers = value;
            return copy;
        }

        /**
         * Whether the later of two sentences that say the same from one passage is taken out of the written book
         * ({@link BookDuplicates}); on unless switched off.
         */
        public Settings withDuplicatesDropped(boolean value) {
            Settings copy = copy();
            copy.duplicatesDropped = value;
            return copy;
        }

        /**
         * Whether a passage that announces a date before the day of the run as coming is left out of the evidence
         * check ({@link StalePassages}): it becomes neither evidence nor lead, and the run counts it; on unless
         * switched off.
         */
        public Settings withStaleDropped(boolean value) {
            Settings copy = copy();
            copy.staleDropped = value;
            return copy;
        }

        /**
         * Whether a passage that says nothing ({@link StatementlessText}: navigation, a heading or a question alone, a
         * table of contents, the page frame) is set aside when the basket is opened: it gives no source profile, no
         * group, no candidate of the evidence check, and the run counts it by kind; on unless switched off.
         */
        public Settings withStatementlessDropped(boolean value) {
            Settings copy = copy();
            copy.statementlessDropped = value;
            return copy;
        }

        /**
         * The length the mission asks for as a range ("20 bis 30 Seiten" are 6,000 to 9,000 words). The report
         * states it; the plan keeps the one target of the constructor. Without this call both bounds are that
         * target. A bound of 0 or less is taken from the other; the two are put in order.
         */
        public Settings withRequestedWords(int minWords, int maxWords) {
            Settings copy = copy();
            int low = minWords > 0 ? minWords : maxWords;
            int high = maxWords > 0 ? maxWords : minWords;
            copy.requestedMinWords = Math.max(0, Math.min(low, high));
            copy.requestedMaxWords = Math.max(0, Math.max(low, high));
            return copy;
        }

        /**
         * The outline and the questions of the last finished run of the same mission, fence, language and length
         * ({@link KeptOutline#whyNot}), taken instead of drafting them: the chapters, sections and questions with
         * their ids and their verdicts against the fence. Only a question that run could not check is checked again;
         * the evidence check reads every question on the basket as it is now. It has no effect on a run that is not
         * led by the mission. {@code null} drafts them.
         */
        public Settings withKeptOutline(KeptOutline value) {
            Settings copy = copy();
            copy.kept = value;
            return copy;
        }

        /**
         * The evidence check's verdicts of the run whose outline this run takes ({@link #withKeptOutline}): a
         * question's verdict on a text still among its candidates stands, and the model is asked only for texts without
         * one ({@link EvidenceRounds}). They count only in a run that takes an outline; the caller hands over only
         * verdicts of that outline's questions, judged by the same model under the same rules. A passage of a source
         * with a text of their direct evidence in that source stays inside the fence even where this run's source
         * profile places it outside, as long as this run pursues a question of that verdict
         * ({@link BookRun#heldByDirectEvidence}). Empty or {@code null} for none.
         */
        public Settings withKeptVerdicts(Collection<EvidenceVerdict> value) {
            Settings copy = copy();
            copy.keptVerdicts = value == null ? Collections.<EvidenceVerdict>emptyList()
                    : Collections.unmodifiableList(new ArrayList<EvidenceVerdict>(value));
            return copy;
        }

        /**
         * The source profiles of the run whose outline this run takes ({@link #withKeptOutline}), by source id: a
         * source whose request is unchanged ({@link SourceRater#request}) keeps its profile, and the model is asked
         * only for new or changed sources, so the same source is not inside the fence in one run and outside in the
         * next. They count only in a run that takes an outline; the caller hands over only profiles drawn by the same
         * model under the same rules ({@link KeptProfiles#whyNot}). Empty or {@code null} for none.
         */
        public Settings withKeptProfiles(Map<String, KeptProfiles.Kept> value) {
            Settings copy = copy();
            copy.keptProfiles = value == null ? Collections.<String, KeptProfiles.Kept>emptyMap()
                    : Collections.unmodifiableMap(new LinkedHashMap<String, KeptProfiles.Kept>(value));
            return copy;
        }

        /**
         * These settings with the writer's options as {@code change} makes them (a stock test that measures the
         * writer); what the constructor fixes for a book run (one section at a time, the check bundled and in
         * parallel, no attribution tail) still holds.
         */
        public Settings withWriter(java.util.function.UnaryOperator<PlanSectionWriter.Options> change) {
            return change == null ? copy() : copy(change.apply(writer));
        }

        /** The writer's options of the run. */
        public PlanSectionWriter.Options getWriter() {
            return writer;
        }

        private Settings copy() {
            return copy(writer);
        }

        private Settings copy(PlanSectionWriter.Options writerOptions) {
            Settings copy = new Settings(language, targetWords, groupDistance, capacity, rater, questions, judge,
                    writerOptions);
            copy.kept = kept;
            copy.keptVerdicts = keptVerdicts;
            copy.keptProfiles = keptProfiles;
            copy.missionLed = missionLed;
            copy.evidenceCalls = evidenceCalls;
            copy.rounds = rounds;
            copy.sourceTiers = sourceTiers;
            copy.hostTiers = hostTiers;
            copy.duplicatesDropped = duplicatesDropped;
            copy.staleDropped = staleDropped;
            copy.statementlessDropped = statementlessDropped;
            copy.requestedMinWords = requestedMinWords;
            copy.requestedMaxWords = requestedMaxWords;
            return copy;
        }

        public boolean isMissionLed() {
            return missionLed;
        }

        /** The outline of an earlier run this run takes ({@link #withKeptOutline}); {@code null} when it drafts one. */
        public KeptOutline getKeptOutline() {
            return kept;
        }

        /** The verdicts of the run whose outline this run takes ({@link #withKeptVerdicts}); empty for none. */
        public List<EvidenceVerdict> getKeptVerdicts() {
            return keptVerdicts;
        }

        /** The profiles of the run whose outline this run takes ({@link #withKeptProfiles}); empty for none. */
        public Map<String, KeptProfiles.Kept> getKeptProfiles() {
            return keptProfiles;
        }

        /** The language of the book ({@code de} unless another is given). */
        public String getLanguage() {
            return language;
        }

        public boolean isSourceTiers() {
            return sourceTiers;
        }

        public boolean isHostTiers() {
            return hostTiers;
        }

        public boolean isDuplicatesDropped() {
            return duplicatesDropped;
        }

        public boolean isStaleDropped() {
            return staleDropped;
        }

        public boolean isStatementlessDropped() {
            return statementlessDropped;
        }

        /** The calls of the evidence check a question demanded by the mission gets. */
        public int getEvidenceCalls() {
            return evidenceCalls;
        }

        /** The rounds of the evidence check after the first reading ({@link #withEvidenceRounds}). */
        public EvidenceRounds getEvidenceRounds() {
            return rounds;
        }

        /** The context the bundles of the evidence check are sized for, in tokens. */
        public int getBundleContextTokens() {
            return judge.getContextTokens();
        }

        /** The characters of a passage the evidence check reads (its text key depends on them). */
        public int getEvidencePassageChars() {
            return judge.getPassageChars();
        }

        /** The length the book is planned for; 0 or less when none is given. */
        public int getTargetWords() {
            return targetWords;
        }

        /** The lower bound of the length asked for, in words; the target when no range was given. */
        public int getRequestedMinWords() {
            return requestedMinWords;
        }

        /** The upper bound of the length asked for, in words; the target when no range was given. */
        public int getRequestedMaxWords() {
            return requestedMaxWords;
        }

        public static Settings of(String language, int targetWords) {
            return new Settings(language, targetWords, 0, 1, null, null, null, null);
        }
    }

    /** What one step came to: its model calls and the pieces of work it had to do. */
    public static final class Step {
        private final String name;
        final AtomicInteger calls = new AtomicInteger();
        final AtomicInteger failures = new AtomicInteger();
        final AtomicInteger tasks = new AtomicInteger();
        final AtomicInteger failedTasks = new AtomicInteger();
        final AtomicInteger embeddingAttempts = new AtomicInteger();
        final AtomicInteger embeddingFailures = new AtomicInteger();
        final AtomicLong promptTokens = new AtomicLong();
        final AtomicLong answerTokens = new AtomicLong();
        final AtomicLong modelMillis = new AtomicLong();
        long millis;

        Step(String name) {
            this.name = name;
        }

        public String getName() {
            return name;
        }

        /** The calls of the step to a language model; an embedding call is none ({@link #getEmbeddingAttempts()}). */
        public int getCalls() {
            return calls.get();
        }

        /**
         * Those of {@link #getCalls()} that gave no usable answer (transport error, time-out, an answer cut off or
         * empty, an exception), those a retry or a repair of the components made good included. A call the model of
         * the run made again itself before it answered (the app's run does, {@link BookRunJob}) is one call here
         * and counts by its last attempt; the app reports those attempts apart. Never more than the calls: a failed
         * attempt to embed is counted apart ({@link #getEmbeddingFailures()}).
         */
        public int getFailures() {
            return failures.get();
        }

        /** The calls of the step to the embedding model: one per chunk of texts and attempt. */
        public int getEmbeddingAttempts() {
            return embeddingAttempts.get();
        }

        /**
         * Those of {@link #getEmbeddingAttempts()} that gave no vector per text, those a later attempt made good
         * included.
         */
        public int getEmbeddingFailures() {
            return embeddingFailures.get();
        }

        /**
         * The pieces of work of the step: the sources to profile, the outline or the groups to draft questions for,
         * the questions to check, the questions whose evidence is checked, the sections to write; 0 for a step that
         * calls no model (an embedding call that fails for good stops the run, see {@link StepFailure}).
         */
        public int getTasks() {
            return tasks.get();
        }

        /**
         * Those of {@link #getTasks()} that ended without their result after every retry and repair: a source without
         * a profile, a question left unchecked, a question with passages the evidence check gave no verdict on, a
         * section the writer failed on. A report says "3 von 40 Belegprüfungen fehlgeschlagen" from this.
         */
        public int getFailedTasks() {
            return failedTasks.get();
        }

        public long getPromptTokens() {
            return promptTokens.get();
        }

        public long getAnswerTokens() {
            return answerTokens.get();
        }

        public long getMillis() {
            return millis;
        }
    }

    /** A group of the clustering with its passages and the questions drafted from it. */
    public static final class Group {
        private final String id;
        private final String title;
        private final List<String> passageIds;
        private final String problem;
        private final String chapterId;
        private final String chapterTitle;

        Group(String id, String title, List<String> passageIds, String problem) {
            this(id, title, passageIds, problem, "", "");
        }

        /** A section of the outline the mission gives: a group without passages of its own, under its chapter. */
        Group(String id, String title, List<String> passageIds, String problem, String chapterId,
              String chapterTitle) {
            this.id = id;
            this.title = title;
            this.passageIds = Collections.unmodifiableList(new ArrayList<String>(passageIds));
            this.problem = problem;
            this.chapterId = chapterId;
            this.chapterTitle = chapterTitle;
        }

        /** The chapter of the mission's outline it stands in; {@code ""} for a group of the clustering. */
        public String getChapterId() {
            return chapterId;
        }

        public String getChapterTitle() {
            return chapterTitle;
        }

        public String getId() {
            return id;
        }

        public String getTitle() {
            return title;
        }

        public List<String> getPassageIds() {
            return passageIds;
        }

        /** Why (a part of) the group got no questions; {@code ""} when the drafting succeeded. */
        public String getProblem() {
            return problem;
        }
    }

    /** A question of the book, with its side and its verdict against mission and fence. */
    public static final class Question {
        /** Where it comes from: the mission demands it, or the passages of a group answer it. */
        public enum Origin { PFLICHT, BEFUND }

        private final String id;
        private final String text;
        private final Origin origin;
        private final String groupId;
        private final StockQuestions.Verdict verdict;
        /** The vector of a demanded question, to rank its candidates; {@code null} for a question of a group. */
        EmbeddingPort.EmbeddingVector vector;

        Question(String id, String text, Origin origin, String groupId, StockQuestions.Verdict verdict) {
            this.id = id;
            this.text = text;
            this.origin = origin;
            this.groupId = groupId;
            this.verdict = verdict;
        }

        public Origin getOrigin() {
            return origin;
        }

        public String getId() {
            return id;
        }

        public String getText() {
            return text;
        }

        /** The group whose passages are its candidates; {@code ""} when the basket has none. */
        public String getGroupId() {
            return groupId;
        }

        public StockQuestions.Verdict getVerdict() {
            return verdict;
        }

        /** Pursued: inside the fence, unclear (the evidence check decides per passage) or not checked. */
        public boolean isPursued() {
            return verdict.getRelation() != StockQuestions.Relation.AUSSEN;
        }
    }

    /** The basket opened up: profiles, groups and questions. */
    public static final class Opening {
        private final ResearchFence fence;
        private final List<BasketPassage> passages;
        private final Map<String, String> setAside;
        private final Map<String, EmbeddingPort.EmbeddingVector> vectors;
        private final Map<String, SourceRating> profiles;
        private final List<Group> groups;
        private final List<Question> questions;
        private final List<Step> steps;
        private final Switches switches;
        String title = "";
        /** Whether the outline and questions are an earlier run's ({@link Settings#withKeptOutline}). */
        boolean kept;
        /** Passages set aside as saying nothing, the kind by passage id ({@link Settings#withStatementlessDropped}). */
        Map<String, String> statementless = Collections.emptyMap();
        /** Passages kept inside by a kept verdict of direct evidence, the profile's reason by passage id. */
        Map<String, String> heldInside = Collections.emptyMap();
        /** The fingerprint of every profiled source's request, by source id ({@link SourceRater#request}). */
        Map<String, String> profileRequests = Collections.emptyMap();
        /** The sources whose profile this run took from the last run ({@link Settings#withKeptProfiles}). */
        Set<String> profilesKept = Collections.emptySet();
        /** Whether the last run's profiles were handed to this run, even when it took none of them. */
        boolean profilesOffered;
        private Map<String, String> sourceNames;

        Opening(ResearchFence fence, List<BasketPassage> passages, Map<String, String> setAside,
                Map<String, EmbeddingPort.EmbeddingVector> vectors, Map<String, SourceRating> profiles, List<Group> groups, List<Question> questions, List<Step> steps,
                Switches switches) {
            this.fence = fence;
            this.passages = Collections.unmodifiableList(new ArrayList<BasketPassage>(passages));
            this.setAside = Collections.unmodifiableMap(new LinkedHashMap<String, String>(setAside));
            this.vectors = vectors;
            this.profiles = Collections.unmodifiableMap(new LinkedHashMap<String, SourceRating>(profiles));
            this.groups = Collections.unmodifiableList(new ArrayList<Group>(groups));
            this.questions = Collections.unmodifiableList(new ArrayList<Question>(questions));
            this.steps = new ArrayList<Step>(steps);
            this.switches = switches;
        }

        /** Whether the outline and its questions are those of an earlier run, not drafted by this one. */
        public boolean isKept() {
            return kept;
        }

        /** The title of the book as the mission's outline gave it; {@code ""} when the run drafted none. */
        public String getTitle() {
            return title;
        }

        /**
         * The name the book gives each source, by source id ({@link SourceNames}): the site's own name, or its host
         * where that name is a word of the language; the writer's prompt and the export use the same.
         */
        public synchronized Map<String, String> getSourceNames() {
            if (sourceNames == null) {
                Map<String, String> publishers = new LinkedHashMap<String, String>();
                for (Map.Entry<String, SourceRating> profile : profiles.entrySet()) {
                    if (profile.getValue() != null && profile.getValue().isOk()
                            && profile.getValue().getPublisher() != null) {
                        publishers.put(profile.getKey(), profile.getValue().getPublisher());
                    }
                }
                sourceNames = Collections.unmodifiableMap(SourceNames.of(passages, publishers, title));
            }
            return sourceNames;
        }

        public ResearchFence getFence() {
            return fence;
        }

        public List<BasketPassage> getPassages() {
            return passages;
        }

        /** Passages outside the fence by their source's profile, not clustered: the reason by passage id. */
        public Map<String, String> getSetAside() {
            return setAside;
        }

        /**
         * Passages this run's source profile places outside the fence that stay inside all the same, because the last
         * run's evidence check found direct evidence in their text in their source for a question this run pursues
         * ({@link BookRun#heldByDirectEvidence}): the reason the profile gives by passage id, in basket order. They are among {@link #getPassages()} and not among
         * {@link #getSetAside()}; empty in a run that takes no verdicts of the last run.
         */
        public Map<String, String> getHeldInside() {
            return Collections.unmodifiableMap(heldInside);
        }

        /**
         * The SHA-256 of the whole request of every profiled source, by source id ({@link SourceRater#request}): the
         * next run takes a kept profile only for the same request. Empty in a run not led by the mission.
         */
        public Map<String, String> getProfileRequests() {
            return Collections.unmodifiableMap(profileRequests);
        }

        /** The sources whose profile this run took from the last run instead of asking the model; empty for none. */
        public Set<String> getProfilesKept() {
            return Collections.unmodifiableSet(profilesKept);
        }

        /**
         * Whether the last run's profiles were handed to this run ({@link Settings#withKeptProfiles}): a run that takes
         * the last run's outline, with a record of profiles by the same model under the same rules; then it says how
         * many it took and how many it drew, even when it took none.
         */
        public boolean isProfilesOffered() {
            return profilesOffered;
        }

        /** The profiles the model drew in this run and gave an answer for: not taken from the last run, not failed. */
        public int getProfilesDrawn() {
            int drawn = 0;
            for (Map.Entry<String, SourceRating> profile : profiles.entrySet()) {
                drawn += !profilesKept.contains(profile.getKey()) && profile.getValue() != null
                        && profile.getValue().isOk() ? 1 : 0;
            }
            return drawn;
        }

        /** The sources the model was asked to profile in this run without a valid answer. */
        public int getProfilesFailed() {
            return profiles.size() - profilesKept.size() - getProfilesDrawn();
        }

        /**
         * Passages of the basket that say nothing and were set aside before anything else: the kind
         * ({@link StatementlessText.Kind#label()}) by passage id, in basket order.
         */
        public Map<String, String> getStatementless() {
            return Collections.unmodifiableMap(statementless);
        }

        public Map<String, SourceRating> getProfiles() {
            return profiles;
        }

        public List<Group> getGroups() {
            return groups;
        }

        public List<Question> getQuestions() {
            return questions;
        }

        public List<Step> getSteps() {
            return Collections.unmodifiableList(steps);
        }

        public int getModelSwitches() {
            return switches.count;
        }
    }

    /** Where a question stands at the end. */
    public static final class QuestionLine {
        /**
         * NACHRECHERCHE: a question the mission demands without direct evidence in the basket.
         * PRUEFUNG_FEHLGESCHLAGEN: the evidence check gave no verdict on (some of) the question's passages and found
         * no direct evidence in the rest, so whether the basket answers the question is not known.
         */
        public enum State { BEANTWORTET, NUR_HINWEISE, OFFEN, NACHRECHERCHE, AUSSERHALB, PRUEFUNG_FEHLGESCHLAGEN }

        private final Question question;
        private final State state;
        private final String section;
        private final String reason;
        private final int direct;
        private final int leads;
        private final int failed;
        private final int directSources;
        private final String sectionId;
        private final boolean sectionUnprinted;

        QuestionLine(Question question, State state, String section, String reason, int direct, int leads,
                     int failed) {
            this(question, state, section, reason, direct, leads, failed, 0);
        }

        /** @param directSources the independent sources of the question's direct evidence; 0 when unknown */
        QuestionLine(Question question, State state, String section, String reason, int direct, int leads,
                     int failed, int directSources) {
            this(question, state, section, reason, direct, leads, failed, directSources, "");
        }

        /**
         * @param directSources the independent sources of the question's direct evidence; 0 when unknown
         * @param sectionId     the id of the section that answers it; {@code ""} when none does or it is not known
         */
        QuestionLine(Question question, State state, String section, String reason, int direct, int leads,
                     int failed, int directSources, String sectionId) {
            this(question, state, section, reason, direct, leads, failed, directSources, sectionId, false);
        }

        /**
         * @param sectionUnprinted whether the question's section was written and the book prints none of its
         *                         sentences because none cites a passage
         */
        QuestionLine(Question question, State state, String section, String reason, int direct, int leads,
                     int failed, int directSources, String sectionId, boolean sectionUnprinted) {
            this.question = question;
            this.state = state;
            this.section = section;
            this.reason = reason;
            this.direct = direct;
            this.leads = leads;
            this.failed = failed;
            this.directSources = Math.max(0, directSources);
            this.sectionId = sectionId == null ? "" : sectionId;
            this.sectionUnprinted = sectionUnprinted;
        }

        /**
         * Whether the question's section was written and the book prints none of its sentences for want of
         * citations: none of them cites a passage, its writer named its sources in words only (A18 of the closing
         * run), or the ones that cite point back at one that does not. Such a section
         * stands in the book as a gap, like one with leads only, not as text; its open questions say so.
         */
        public boolean isSectionUnprinted() {
            return sectionUnprinted;
        }

        public Question getQuestion() {
            return question;
        }

        public State getState() {
            return state;
        }

        /** The title of the section that answers it, {@code ""} when none does. */
        public String getSection() {
            return section;
        }

        /**
         * The id of the section that answers it: two sections of a book can carry one title, their ids differ.
         * {@code ""} when no section answers it, and for a line that only knows the title.
         */
        public String getSectionId() {
            return sectionId;
        }

        /** Why it stays open, only has leads or lies outside; {@code ""} when answered. */
        public String getReason() {
            return reason;
        }

        public int getDirect() {
            return direct;
        }

        public int getLeads() {
            return leads;
        }

        /**
         * The independent sources of the question's direct evidence
         * ({@link QuestionEvidence#getIndependentSources()}): an answered question with 1 rests on a single source.
         * 0 without direct evidence and when the number is not known.
         */
        public int getDirectSources() {
            return directSources;
        }

        /** The passages of the question the evidence check gave no verdict on (failed calls), whatever its state. */
        public int getFailed() {
            return failed;
        }
    }

    /** The outcome of a whole run. */
    public static final class Result {
        private final Opening opening;
        private final List<EvidenceVerdict> verdicts;
        private final SectionPlan plan;
        private final List<WrittenSection> sections;
        private final MissionReport report;
        private final List<QuestionLine> lines;
        private final List<Step> steps;
        private final int citedOutsideFence;
        private final List<BookDuplicates.Dropped> duplicates;
        private final SourceTiers.Shares evidenceTiers;
        private final SourceTiers.Shares evidenceRunTiers;
        private final SourceTiers.RunTiers runTiers;
        private final List<StalePassages.Dropped> stale;
        private final Map<String, EvidenceRounds.Reading> readings;

        Result(Opening opening, List<EvidenceVerdict> verdicts, SectionPlan plan, List<WrittenSection> sections,
               MissionReport report, List<QuestionLine> lines, List<Step> steps, int citedOutsideFence,
               List<BookDuplicates.Dropped> duplicates, SourceTiers.Shares evidenceTiers,
               SourceTiers.Shares evidenceRunTiers, SourceTiers.RunTiers runTiers,
               List<StalePassages.Dropped> stale, Map<String, EvidenceRounds.Reading> readings) {
            this.evidenceRunTiers = evidenceRunTiers;
            this.runTiers = runTiers;
            this.readings = Collections.unmodifiableMap(new LinkedHashMap<String, EvidenceRounds.Reading>(readings));
            this.duplicates = Collections.unmodifiableList(new ArrayList<BookDuplicates.Dropped>(duplicates));
            this.evidenceTiers = evidenceTiers;
            this.stale = Collections.unmodifiableList(new ArrayList<StalePassages.Dropped>(stale));
            this.opening = opening;
            this.verdicts = Collections.unmodifiableList(new ArrayList<EvidenceVerdict>(verdicts));
            this.plan = plan;
            this.sections = Collections.unmodifiableList(new ArrayList<WrittenSection>(sections));
            this.report = report;
            this.lines = Collections.unmodifiableList(new ArrayList<QuestionLine>(lines));
            this.steps = Collections.unmodifiableList(new ArrayList<Step>(steps));
            this.citedOutsideFence = citedOutsideFence;
        }

        public Opening getOpening() {
            return opening;
        }

        public List<EvidenceVerdict> getVerdicts() {
            return verdicts;
        }

        public SectionPlan getPlan() {
            return plan;
        }

        public List<WrittenSection> getSections() {
            return sections;
        }

        public MissionReport getReport() {
            return report;
        }

        public List<QuestionLine> getQuestionLines() {
            return lines;
        }

        /** The steps of the opening and the writing in order. */
        public List<Step> getSteps() {
            return steps;
        }

        public int getModelSwitches() {
            return opening.getModelSwitches();
        }

        /**
         * Distinct passages cited in the book whose source the profile places outside the fence. By construction this
         * is 0: the passages of such a source are set aside in {@link BookRun#open} and reach neither the evidence
         * check nor the writer's passage lookup, and a marker can only name a passage of that lookup. A passage a kept
         * verdict of direct evidence holds inside ({@link Opening#getHeldInside()}) is inside for this run and not
         * counted. The figure is the check of that invariant on the written text, not a measure that varies from run
         * to run.
         */
        public int getCitedOutsideFence() {
            return citedOutsideFence;
        }

        /**
         * The sentences taken out of the written book because an earlier sentence says the same from the same
         * passage ({@link BookDuplicates}); empty when the setting is off or nothing was said twice.
         */
        public List<BookDuplicates.Dropped> getDuplicates() {
            return duplicates;
        }

        /**
         * The direct evidence of the run by the tier of its source ({@link SourceTiers}): how much of what the book
         * can rest on comes from statute, authority and science, how much from trade press, law firm and
         * association, how much from makers, sellers and reference works.
         */
        public SourceTiers.Shares getEvidenceTiers() {
            return evidenceTiers;
        }

        /**
         * The direct evidence of the run by the tier the run gave its source ({@link #getRunTiers}): by host, with a
         * self-interested page in the third tier; the same as {@link #getEvidenceTiers} when the run's tiers follow
         * the kind alone.
         */
        public SourceTiers.Shares getEvidenceRunTiers() {
            return evidenceRunTiers;
        }

        /** The tier of every source in this run ({@link SourceTiers#ofRun}). */
        public SourceTiers.RunTiers getRunTiers() {
            return runTiers;
        }

        /**
         * The passages of the basket left out of the evidence check because they announce a date before the day of
         * the run as coming ({@link StalePassages}), in reading order; they are neither evidence nor lead. Empty
         * when the setting is off or no passage is out of date.
         */
        public List<StalePassages.Dropped> getStalePassages() {
            return stale;
        }

        /**
         * What the evidence check read per question id and why it stopped ({@link EvidenceRounds}), in the order the
         * questions were judged; a question the check did not read (not pursued, or without candidates for want of
         * vectors) has none.
         */
        public Map<String, EvidenceRounds.Reading> getReadings() {
            return readings;
        }

        /** The book as Markdown: chapter and section headings, the written text with its markers. */
        public String book() {
            StringBuilder out = new StringBuilder();
            String chapter = null;
            for (WrittenSection section : sections) {
                if (!section.getChapterTitle().equals(chapter)) {
                    chapter = section.getChapterTitle();
                    out.append("# ").append(chapter).append("\n\n");
                }
                out.append("## ").append(section.getTitle()).append("\n\n");
                out.append(section.isOk() ? section.getText().trim() : "(" + section.getStatus() + ": "
                        + section.getFailure() + ")").append("\n\n");
            }
            return out.toString();
        }
    }

    private final MainModelChat researchChat;
    private final MainModelChat writerChat;
    private final MainModelChat checkChat;
    private final EmbeddingPort embeddings;
    private final Settings settings;
    private final Clock clock;
    private final Consumer<String> log;
    private final Pause pause;
    private volatile Listener listener;
    private volatile BooleanSupplier stop;

    /** The wait between two attempts of a call; the run's own is {@link Thread#sleep(long)}. */
    public interface Pause {
        void millis(long millis) throws InterruptedException;
    }

    /**
     * What a host hears of a run while it goes on, on the thread of the run. A listener that throws is logged and
     * does not end the run.
     */
    public interface Listener {
        /** A step begins; the name is the one {@link Step#getName()} gives. */
        void stepStarted(String step);

        /** A step is done, with its calls, failures and pieces of work. */
        void stepFinished(Step step);

        /** A section is about to be written: its number from 1, the sections of the plan and its title. */
        void sectionStarted(int number, int total, String title);
    }

    /** The host stopped the run ({@link #watch}): nothing more is called, no result is given. */
    public static final class Cancelled extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String step;

        Cancelled(String step) {
            super("book run stopped before or in step " + step);
            this.step = step;
        }

        /** The step the run did not begin, or the writing it left between two sections. */
        public String getStep() {
            return step;
        }
    }

    /**
     * A step that could not be done after its retries: the run stops here. The message names the step and the cause
     * in German, as the user reads it.
     */
    public static final class StepFailure extends IllegalStateException {
        private static final long serialVersionUID = 1L;
        private final String step;
        private final int attempts;

        StepFailure(String step, int attempts, String message, Throwable cause) {
            super(message, cause);
            this.step = step;
            this.attempts = attempts;
        }

        /** The name of the step as {@link Step#getName()} gives it. */
        public String getStep() {
            return step;
        }

        public int getAttempts() {
            return attempts;
        }
    }

    /** The attempts an embedding call gets before the run stops. */
    static final int EMBEDDING_ATTEMPTS = 3;
    /** The wait before the second and the third attempt. */
    static final long EMBEDDING_PAUSE_MILLIS = 2000L;
    /** The texts of one embedding call; between two calls the run asks whether it is stopped. */
    static final int EMBEDDING_CHUNK = 32;

    /**
     * @param researchChat the model of profiles, questions and evidence check
     * @param writerChat   the model of the writer; the same as {@code researchChat} avoids a model switch
     * @param checkChat    the model of the sentence check; {@code null} leaves the sentences unchecked
     * @param embeddings   the vectors of the passages for the clustering (stored ones or freshly embedded)
     */
    public BookRun(MainModelChat researchChat, MainModelChat writerChat, MainModelChat checkChat,
                   EmbeddingPort embeddings, Settings settings, Clock clock, Consumer<String> log) {
        this(researchChat, writerChat, checkChat, embeddings, settings, clock, log, null);
    }

    /**
     * @param pause the wait between two attempts of an embedding call; {@code null} sleeps (a test passes one that
     *              returns at once)
     */
    public BookRun(MainModelChat researchChat, MainModelChat writerChat, MainModelChat checkChat,
                   EmbeddingPort embeddings, Settings settings, Clock clock, Consumer<String> log, Pause pause) {
        if (researchChat == null || writerChat == null || embeddings == null) {
            throw new IllegalArgumentException("the run needs a research model, a writer model and embeddings");
        }
        this.researchChat = researchChat;
        this.writerChat = writerChat;
        this.checkChat = checkChat;
        this.embeddings = embeddings;
        this.settings = settings == null ? Settings.of("de", 0) : settings;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.log = log == null ? line -> {
        } : log;
        this.pause = pause == null ? Thread::sleep : pause;
    }

    /**
     * Lets a host follow and stop the runs of this object.
     *
     * @param listener hears the steps and sections; {@code null} for none
     * @param stopped  asked before every step and before every section; {@code true} ends the run with
     *                 {@link Cancelled}; {@code null} never stops
     */
    public BookRun watch(Listener listener, BooleanSupplier stopped) {
        this.listener = listener;
        this.stop = stopped;
        return this;
    }

    /** The whole run: {@link #open}, then {@link #write}. */
    public Result run(ResearchFence fence, SourceBasket basket, BasketReader reader) throws IOException {
        return write(open(fence, basket, reader));
    }

    /** The ordinal and piece of a stored passage id ({@code <capture>#p<ordinal>[~<piece>]@<version>}). */
    private static final Pattern STORED_PASSAGE_ID = Pattern.compile("^(.*#p(\\d+))(?:~(\\d+))?(?:@.*)?$");

    /**
     * The passages of one source that say nothing, with their kind (package D). Stored passages were cut before the
     * rules existed, so a question and its answer, or a long sentence cut to the embedding budget, may be separate
     * passages. Every piece of a cut sentence stays (cutting judged the sentence as a whole), and the neighbour rules
     * of cutting apply in the order of the source ({@link StatementlessText#keptByNeighbours}): a passage with a
     * single question and its short answer stay; a question before a longer statement is its heading and is set
     * aside, the statement stays on its own; the passages a statement ending in a colon announces stay.
     */
    static Map<String, StatementlessText.Kind> statementlessKinds(List<BasketReader.Passage> reads) {
        int n = reads.size();
        long[] ordinal = new long[n];
        int[] piece = new int[n];
        boolean ordered = true;
        Set<String> cutSentences = new HashSet<String>();
        for (int i = 0; i < n; i++) {
            Matcher m = STORED_PASSAGE_ID.matcher(reads.get(i).getPassageId());
            if (!m.matches()) {
                ordered = false;
                continue;
            }
            try {
                ordinal[i] = Long.parseLong(m.group(2));
            } catch (NumberFormatException tooLong) {
                ordered = false;
            }
            piece[i] = m.group(3) == null ? 0 : Integer.parseInt(m.group(3));
            if (m.group(3) != null) {
                cutSentences.add(m.group(1));
            }
        }
        List<Integer> order = new ArrayList<Integer>();
        for (int i = 0; i < n; i++) {
            order.add(i);
        }
        if (ordered) {
            final long[] o = ordinal;
            final int[] p = piece;
            Collections.sort(order, (a, b) -> o[a] != o[b] ? Long.compare(o[a], o[b])
                    : p[a] != p[b] ? Integer.compare(p[a], p[b]) : Integer.compare(a, b));
        }
        StatementlessText.Kind[] kind = new StatementlessText.Kind[n];
        for (int i = 0; i < n; i++) {
            Matcher m = STORED_PASSAGE_ID.matcher(reads.get(i).getPassageId());
            boolean cut = m.matches() && cutSentences.contains(m.group(1));
            kind[i] = cut ? StatementlessText.Kind.STATEMENT : StatementlessText.classify(reads.get(i).getText());
        }
        List<String> texts = new ArrayList<String>(n);
        StatementlessText.Kind[] inOrder = new StatementlessText.Kind[n];
        for (int k = 0; k < n; k++) {
            texts.add(reads.get(order.get(k)).getText());
            inOrder[k] = kind[order.get(k)];
        }
        boolean[] kept = StatementlessText.keptByNeighbours(texts, inOrder, null);
        for (int k = 0; k < n; k++) {
            if (kept[k]) {
                kind[order.get(k)] = StatementlessText.Kind.STATEMENT;
            }
        }
        Map<String, StatementlessText.Kind> out = new LinkedHashMap<String, StatementlessText.Kind>();
        for (int i = 0; i < n; i++) {
            if (kind[i] != StatementlessText.Kind.STATEMENT) {
                out.put(reads.get(i).getPassageId(), kind[i]);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------- open

    /** Opening up the basket: profiles, groups, questions with their verdict against mission and fence. */
    public Opening open(ResearchFence fence, SourceBasket basket, BasketReader reader) {
        ResearchFence idea = fence == null ? ResearchFence.of("") : fence;
        Switches switches = new Switches();
        List<Step> steps = new ArrayList<Step>();
        List<BasketPassage> passages = new ArrayList<BasketPassage>();
        Map<String, List<BasketPassage>> bySource = new LinkedHashMap<String, List<BasketPassage>>();
        Set<String> seen = new LinkedHashSet<String>();
        Map<String, String> statementless = new LinkedHashMap<String, String>();
        for (SourceBasket.SourceRef source : basket.getSources()) {
            List<BasketReader.Passage> reads = new ArrayList<BasketReader.Passage>();
            for (BasketReader.Passage read : reader.passages(source)) {
                if (!read.getText().trim().isEmpty() && seen.add(read.getPassageId())) {
                    reads.add(read);
                }
            }
            // package D: a passage that says nothing is set aside first, so it neither profiles its source (the
            // profile reads the first passage) nor takes a seat among the nearest of a question
            Map<String, StatementlessText.Kind> kinds = settings.statementlessDropped
                    ? statementlessKinds(reads) : Collections.<String, StatementlessText.Kind>emptyMap();
            List<BasketPassage> list = new ArrayList<BasketPassage>();
            for (BasketReader.Passage read : reads) {
                StatementlessText.Kind kind = kinds.get(read.getPassageId());
                if (kind != null) {
                    statementless.put(read.getPassageId(), kind.label());
                    continue;
                }
                list.add(new BasketPassage(read.getPassageId(), source, "", read.getHeading(), read.getText()));
            }
            if (!list.isEmpty()) {
                bySource.put(source.getSourceId(), list);
                passages.addAll(list);
            }
        }

        // 1 source profiles
        Step profileStep = begin(steps, "quellensteckbriefe");
        long began = clock.millis();
        List<SourceSample> samples = new ArrayList<SourceSample>();
        for (List<BasketPassage> list : bySource.values()) {
            BasketPassage first = list.get(0);
            List<String> headings = new ArrayList<String>();
            for (BasketPassage passage : list) {
                headings.add(passage.heading);
            }
            samples.add(new SourceSample(first.getSourceId(), first.source.getUrl(), first.source.getTitle(),
                    first.domain, first.text, headings));
        }
        SourceRater rater = new SourceRater(new Metered(researchChat, profileStep, switches), KnownDomains.none(),
                settings.language, settings.rater, log, idea);
        // a run that takes the last run's outline takes the profile of every source whose request is unchanged
        Map<String, String> requests = new LinkedHashMap<String, String>();
        Map<String, SourceRating> taken = new LinkedHashMap<String, SourceRating>();
        List<SourceSample> ask = new ArrayList<SourceSample>();
        for (SourceSample sample : samples) {
            String request = KeptProfiles.request(rater.request(sample));
            requests.put(sample.getSourceId(), request);
            SourceRating kept = keptProfile(settings, sample.getSourceId(), request);
            if (kept != null) {
                taken.put(sample.getSourceId(), kept);
            } else {
                ask.add(sample);
            }
        }
        Map<String, SourceRating> drawn = new LinkedHashMap<String, SourceRating>();
        if (!ask.isEmpty()) {
            for (SourceRating rating : rater.rateAll(ask, Collections.<String, SourceRating>emptyMap())) {
                drawn.put(rating.getSourceId(), rating);
            }
        }
        Map<String, SourceRating> profiles = new LinkedHashMap<String, SourceRating>();
        int answered = 0;
        for (SourceSample sample : samples) {
            SourceRating rating = taken.containsKey(sample.getSourceId()) ? taken.get(sample.getSourceId())
                    : drawn.get(sample.getSourceId());
            profiles.put(sample.getSourceId(), rating);
            profileStep.failedTasks.addAndGet(rating != null && rating.isOk() ? 0 : 1);
            answered += !taken.containsKey(sample.getSourceId()) && rating != null && rating.isOk() ? 1 : 0;
        }
        profileStep.tasks.set(samples.size());
        finish(profileStep, began);
        boolean offered = settings.missionLed && settings.kept != null && !settings.keptProfiles.isEmpty();
        log.accept("book run: " + profiles.size() + " source profiles"
                + (offered ? " (" + taken.size() + " kept from the last run, " + answered + " drawn"
                + (ask.size() > answered ? ", " + (ask.size() - answered) + " without a profile" : "") + ")" : "")
                + failedNote(profileStep)
                + (statementless.isEmpty() ? "" : ", " + statementless.size() + " passages without a statement set aside"));

        // 2 passages outside the fence set aside by the profile and the heading path; the rest is clustered. In a
        // run that takes the last run's outline and verdicts (same mission, same fence), a passage with a text the
        // last run's check found direct evidence in, in the same source, stays inside, whatever this run's profile
        // says of its source, as long as a question this run pursues has that verdict
        Map<String, Set<String>> direct = keptDirectTexts(settings);
        LocalDate today = dayOfRun(clock, ZoneId.systemDefault());
        Map<String, String> setAside = new LinkedHashMap<String, String>();
        Map<String, String> heldInside = new LinkedHashMap<String, String>();
        Map<String, Set<String>> heldFor = new LinkedHashMap<String, Set<String>>();
        List<BasketPassage> inside = new ArrayList<BasketPassage>();
        for (BasketPassage passage : passages) {
            String reason = outside(passage, profiles.get(passage.getSourceId()));
            Set<String> questions = reason.isEmpty() ? Collections.<String>emptySet()
                    : heldByDirectEvidence(direct, passage.getSourceId(), passage.text, settings, today);
            if (reason.isEmpty()) {
                inside.add(passage);
            } else if (!questions.isEmpty()) {
                inside.add(passage);
                heldInside.put(passage.passageId, reason);
                heldFor.put(passage.passageId, questions);
            } else {
                setAside.put(passage.passageId, reason);
            }
        }
        if (settings.missionLed) {
            Opening byMission = openByMission(idea, passages, inside, setAside, profiles, steps, switches, heldInside,
                    heldFor);
            byMission.statementless = statementless;
            byMission.heldInside = heldInside;
            byMission.profileRequests = requests;
            byMission.profilesKept = taken.keySet();
            byMission.profilesOffered = offered;
            if (!heldInside.isEmpty()) {
                Set<String> held = new LinkedHashSet<String>();
                for (BasketPassage passage : inside) {
                    if (heldInside.containsKey(passage.passageId)) {
                        held.add(passage.getSourceId());
                    }
                }
                log.accept("book run: " + heldInside.size() + " passages of " + held.size() + " sources kept inside "
                        + "the fence although this run's source profile places them outside: the last run's evidence "
                        + "check found direct evidence in their text (" + String.join(", ", held) + ")");
            }
            return byMission;
        }
        Step groupStep = begin(steps, "gruppierung");
        began = clock.millis();
        Map<String, EmbeddingPort.EmbeddingVector> vectors = embed(groupStep, inside);
        List<Passage> clustered = new ArrayList<Passage>();
        for (BasketPassage passage : inside) {
            clustered.add(new Passage(passage.passageId, passage.getSourceId(), null, passage.heading, passage.text,
                    vectors.get(passage.passageId).getModelFingerprint()));
        }
        List<TopicProposal> proposals = clustered.isEmpty() ? Collections.<TopicProposal>emptyList()
                : new TopicClusterer(IdSequence.counting(), settings.groupDistance,
                TopicClusterer.DEFAULT_REPRESENTATIVES).cluster(clustered, vectors);
        finish(groupStep, began);
        log.accept("book run: " + inside.size() + " of " + passages.size() + " passages in " + proposals.size()
                + " groups, " + setAside.size() + " set aside outside the fence");

        // 3 questions from two sides: demanded by the mission, answered by a group
        Step questionStep = begin(steps, "fragen");
        began = clock.millis();
        Map<String, BasketPassage> byId = byId(inside);
        Map<String, List<StockQuestions.Passage>> work = new LinkedHashMap<String, List<StockQuestions.Passage>>();
        Map<String, List<String>> members = new LinkedHashMap<String, List<String>>();
        int number = 0;
        for (TopicProposal proposal : proposals) {
            String groupId = "gruppe-" + (++number);
            List<StockQuestions.Passage> list = new ArrayList<StockQuestions.Passage>();
            for (String id : proposal.getMemberPassageIds()) {
                BasketPassage passage = byId.get(id);
                list.add(new StockQuestions.Passage(id, passage.heading, passage.text));
            }
            work.put(groupId, list);
            members.put(groupId, proposal.getMemberPassageIds());
        }
        StockQuestions questions = new StockQuestions(new Metered(researchChat, questionStep, switches), idea,
                settings.language, settings.questions, log);
        List<String> drafted = new ArrayList<String>();
        List<Question.Origin> draftedOrigin = new ArrayList<Question.Origin>();
        List<String> draftedGroup = new ArrayList<String>();
        StockQuestions.Drafted demanded = questions.draftMission();
        List<EmbeddingPort.EmbeddingVector> demandedVectors = demanded.getQuestions().isEmpty() || inside.isEmpty()
                ? Collections.<EmbeddingPort.EmbeddingVector>emptyList()
                : embedded(questionStep, "Fragen", demanded.getQuestions());
        List<String> nearest = nearestGroups(demandedVectors, demanded.getQuestions().size(), members, vectors);
        for (int i = 0; i < demanded.getQuestions().size(); i++) {
            drafted.add(demanded.getQuestions().get(i));
            draftedOrigin.add(Question.Origin.PFLICHT);
            draftedGroup.add(nearest.get(i));
        }
        List<Group> groups = new ArrayList<Group>();
        questionStep.tasks.set(1 + work.size());
        questionStep.failedTasks.set(demanded.getProblem().isEmpty() ? 0 : 1);
        for (StockQuestions.Drafted result : questions.draftAll(work)) {
            questionStep.failedTasks.addAndGet(result.getProblem().isEmpty() ? 0 : 1);
            groups.add(new Group(result.getGroupId(), result.getTitle(), members.get(result.getGroupId()),
                    result.getProblem()));
            for (String question : result.getQuestions()) {
                if (drafted.contains(question)) {
                    continue; // the same question the mission demands: it stays one question
                }
                drafted.add(question);
                draftedOrigin.add(Question.Origin.BEFUND);
                draftedGroup.add(result.getGroupId());
            }
        }
        finish(questionStep, began);
        if (!demanded.getProblem().isEmpty()) {
            log.accept("book run: no questions of the mission: " + demanded.getProblem());
        }

        Step checkStep = begin(steps, "fragenpruefung");
        began = clock.millis();
        List<StockQuestions.Verdict> verdicts = drafted.isEmpty()
                ? Collections.<StockQuestions.Verdict>emptyList()
                : new StockQuestions(new Metered(researchChat, checkStep, switches), idea, settings.language,
                settings.questions, log).check(drafted);
        List<Question> list = new ArrayList<Question>();
        for (int i = 0; i < drafted.size(); i++) {
            Question question = new Question(String.format("F%03d", i + 1), drafted.get(i), draftedOrigin.get(i),
                    draftedGroup.get(i), verdicts.get(i));
            question.vector = i < demandedVectors.size() ? demandedVectors.get(i) : null;
            list.add(question);
        }
        countUnchecked(checkStep, list);
        finish(checkStep, began);
        int pursued = 0;
        for (Question question : list) {
            pursued += question.isPursued() ? 1 : 0;
        }
        log.accept("book run: " + list.size() + " questions (" + demanded.getQuestions().size()
                + " demanded by the mission), " + pursued + " pursued" + failedNote(checkStep));
        Opening byBasket = new Opening(idea, inside, setAside, vectors, profiles, groups, list, steps, switches);
        byBasket.statementless = statementless;
        return byBasket;
    }

    /**
     * The opening led by the mission: the outline from mission and fence alone, its sections as groups without
     * passages of their own under their chapters, every question with its vector so that the evidence check takes the
     * passages nearest to it. No clustering and no questions from groups.
     */
    private Opening openByMission(ResearchFence idea, List<BasketPassage> passages, List<BasketPassage> inside,
                                  Map<String, String> setAside, Map<String, SourceRating> profiles,
                                  List<Step> steps, Switches switches, Map<String, String> heldInside,
                                  Map<String, Set<String>> heldFor) {
        Step embedStep = begin(steps, "einbettung");
        long began = clock.millis();
        Map<String, EmbeddingPort.EmbeddingVector> vectors = embed(embedStep, inside);
        finish(embedStep, began);
        log.accept("book run: " + inside.size() + " of " + passages.size() + " passages embedded, "
                + setAside.size() + " set aside outside the fence");

        Step outlineStep = begin(steps, "gliederung");
        began = clock.millis();
        int wanted = outlineSections(settings.targetWords);
        KeptOutline kept = settings.kept;
        List<Group> groups = new ArrayList<Group>();
        List<String> drafted = new ArrayList<String>();
        List<String> draftedGroup = new ArrayList<String>();
        // an earlier run's ids and verdicts, in the order of its questions; empty when this run drafts its own
        List<String> keptIds = new ArrayList<String>();
        List<StockQuestions.Verdict> keptVerdicts = new ArrayList<StockQuestions.Verdict>();
        String title;
        int chapters;
        if (kept != null) {
            // the outline of the last finished run of this mission and fence: no call, the same ids and sections
            Set<String> chapterIds = new LinkedHashSet<String>();
            for (KeptOutline.KeptSection section : kept.getOutline()) {
                chapterIds.add(section.getChapterId());
                groups.add(new Group(section.getId(), section.getTitle(), Collections.<String>emptyList(), "",
                        section.getChapterId(), section.getChapterTitle()));
                for (KeptOutline.KeptQuestion question : section.getQuestions()) {
                    drafted.add(question.getText());
                    draftedGroup.add(section.getId());
                    keptIds.add(question.getId());
                    keptVerdicts.add(new StockQuestions.Verdict(question.getRelation(), question.getReason()));
                }
            }
            title = kept.getTitle();
            chapters = chapterIds.size();
        } else {
            StockQuestions.Outline outline = new StockQuestions(new Metered(researchChat, outlineStep, switches),
                    idea, settings.language, settings.questions, log).draftOutline(wanted);
            int c = 0;
            for (StockQuestions.OutlineChapter chapter : outline.getChapters()) {
                String chapterId = "teil-" + (++c);
                int n = 0;
                for (StockQuestions.OutlineSection section : chapter.getSections()) {
                    String groupId = "thema-" + c + "-" + (++n);
                    groups.add(new Group(groupId, section.getTitle(), Collections.<String>emptyList(), "", chapterId,
                            chapter.getTitle()));
                    for (String question : section.getQuestions()) {
                        drafted.add(question);
                        draftedGroup.add(groupId);
                    }
                }
            }
            outlineStep.tasks.set(1);
            outlineStep.failedTasks.set(outline.getProblem().isEmpty() ? 0 : 1);
            if (!outline.getProblem().isEmpty()) {
                finish(outlineStep, began);
                // without an outline there is no question, no evidence and no section: nothing can follow, and a run
                // that went on would end as a finished book without a line
                log.accept("book run: no outline of the mission: " + outline.getProblem());
                throw new StepFailure(outlineStep.getName(), outlineStep.getCalls(), "Schritt „"
                        + outlineStep.getName() + "“: Das Modell hat aus dem Auftrag keine Gliederung geliefert ("
                        + outline.getProblem() + "). Ohne Gliederung gibt es keine Fragen und kein Buch.", null);
            }
            title = outline.getTitle();
            chapters = outline.getChapters().size();
        }
        List<EmbeddingPort.EmbeddingVector> questionVectors = drafted.isEmpty() || inside.isEmpty()
                ? Collections.<EmbeddingPort.EmbeddingVector>emptyList() : embedded(outlineStep, "Fragen", drafted);
        finish(outlineStep, began);

        Step checkStep = begin(steps, "fragenpruefung");
        began = clock.millis();
        List<StockQuestions.Verdict> verdicts;
        if (kept != null) {
            // the verdicts of that run; only a question it could not check is asked again
            verdicts = new ArrayList<StockQuestions.Verdict>(keptVerdicts);
            List<Integer> again = new ArrayList<Integer>();
            List<String> againTexts = new ArrayList<String>();
            for (int i = 0; i < keptVerdicts.size(); i++) {
                if (keptVerdicts.get(i).getRelation() == StockQuestions.Relation.UNGEPRUEFT) {
                    again.add(i);
                    againTexts.add(drafted.get(i));
                }
            }
            if (!again.isEmpty()) {
                List<StockQuestions.Verdict> checked = new StockQuestions(new Metered(researchChat, checkStep,
                        switches), idea, settings.language, settings.questions, log).check(againTexts);
                for (int j = 0; j < again.size(); j++) {
                    verdicts.set(again.get(j), checked.get(j));
                }
            }
        } else {
            verdicts = drafted.isEmpty() ? Collections.<StockQuestions.Verdict>emptyList()
                    : new StockQuestions(new Metered(researchChat, checkStep, switches), idea, settings.language,
                    settings.questions, log).check(drafted);
        }
        List<Question> list = new ArrayList<Question>();
        int pursued = 0;
        for (int i = 0; i < drafted.size(); i++) {
            Question question = new Question(kept != null ? keptIds.get(i) : String.format("F%03d", i + 1),
                    drafted.get(i), Question.Origin.PFLICHT, draftedGroup.get(i), verdicts.get(i));
            question.vector = i < questionVectors.size() ? questionVectors.get(i) : null;
            list.add(question);
            pursued += question.isPursued() ? 1 : 0;
        }
        countUnchecked(checkStep, list);
        finish(checkStep, began);
        log.accept("book run: " + list.size() + " questions in " + groups.size() + " sections of " + chapters
                + " chapters" + (kept != null ? " kept from the last run" : "") + ", " + pursued + " pursued"
                + failedNote(checkStep));
        List<String> released = release(list, heldFor, heldInside, passages, inside, setAside, vectors);
        if (!released.isEmpty()) {
            log.accept("book run: " + released.size() + " passages held by a verdict of direct evidence set aside "
                    + "again: no question this run pursues has that verdict");
        }
        Opening opening = new Opening(idea, inside, setAside, vectors, profiles, groups, list, steps, switches);
        opening.title = title;
        opening.kept = kept != null;
        return opening;
    }

    /**
     * The number of sections the outline of a book of this length is asked for: one per {@link
     * SectionPlanner#SECTION_WORDS} words, at least 1; {@link #DEFAULT_OUTLINE_SECTIONS} without a length.
     */
    static int outlineSections(int targetWords) {
        return targetWords > 0 ? Math.max(1, targetWords / SectionPlanner.SECTION_WORDS) : DEFAULT_OUTLINE_SECTIONS;
    }

    /** The sections the mission's outline is asked for when the book has no length. */
    static final int DEFAULT_OUTLINE_SECTIONS = 12;

    // ------------------------------------------------------------------------------------------------- write

    /** From the opened basket to the book. */
    public Result write(Opening opening) throws IOException {
        List<Step> steps = new ArrayList<Step>(opening.steps);
        Switches switches = opening.switches;
        Map<String, BasketPassage> byId = byId(opening.passages);
        Map<String, Group> groups = new LinkedHashMap<String, Group>();
        for (Group group : opening.groups) {
            groups.put(group.id, group);
        }

        // 4 evidence check per pursued question over the passages of its group
        Step judgeStep = begin(steps, "belegpruefung");
        long began = clock.millis();
        // a passage that announces a date before today as coming is out of date by its own words: no question gets
        // it as a candidate, so it is neither evidence nor lead and no sentence of the book rests on it
        Map<String, StalePassages.Dropped> stale = new LinkedHashMap<String, StalePassages.Dropped>();
        if (settings.staleDropped) {
            LocalDate today = dayOfRun(clock, ZoneId.systemDefault());
            for (BasketPassage passage : opening.passages) {
                StalePassages.Announcement announced = StalePassages.announced(passage.text, today);
                if (announced != null) {
                    stale.put(passage.passageId, new StalePassages.Dropped(passage.passageId,
                            passage.getSourceId(), announced));
                }
            }
            if (!stale.isEmpty()) {
                log.accept("book run: " + stale.size() + " of " + opening.passages.size() + " passages left out as "
                        + "out of date: they announce a date before " + today + " as coming");
            }
        }
        SourceTiers.RunTiers runTiers = runTiers(opening, settings.hostTiers);
        log.accept("book run: " + runTiers.describe());
        EvidenceBundleJudge judge = new EvidenceBundleJudge(new Metered(researchChat, judgeStep, switches),
                opening.fence, settings.language, settings.judge, log);
        // per question its candidates in the order they are read; a question of a group reads its group whole
        Map<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>> ordered =
                new LinkedHashMap<EvidenceJudge.Question, List<EvidenceBundleJudge.Candidate>>();
        Set<EvidenceJudge.Question> whole = new LinkedHashSet<EvidenceJudge.Question>();
        for (Question question : opening.questions) {
            if (!question.isPursued()) {
                continue;
            }
            Group group = groups.get(question.groupId);
            if (question.vector == null && settings.missionLed) {
                continue; // without vectors (an empty basket) a question of the outline has no candidates
            }
            List<String> ids = question.vector == null
                    ? (group == null ? Collections.<String>emptyList() : group.passageIds)
                    : nearest(question.vector, opening);
            List<EvidenceBundleJudge.Candidate> candidates = new ArrayList<EvidenceBundleJudge.Candidate>();
            for (String id : ids) {
                if (stale.containsKey(id)) {
                    continue;
                }
                BasketPassage passage = byId.get(id);
                candidates.add(new EvidenceBundleJudge.Candidate(new EvidenceJudge.Passage(passage.passageId,
                        passage.getSourceId(), passage.source.getUrl(), passage.domain, passage.text),
                        passage.heading, profileLine(opening.profiles.get(passage.getSourceId()))));
            }
            EvidenceJudge.Question asked = new EvidenceJudge.Question(question.id, question.text);
            if (question.vector != null && settings.missionLed && settings.sourceTiers) {
                // half of what the first calls read stays the nearest whatever its source, so a question only a
                // maker answers still gets its answer read; behind it every further host gets one seat
                int kept = SourceTiers.keptOf(judge.fitting(asked, candidates, settings.evidenceCalls).size());
                candidates = SourceTiers.rank(candidates, candidate -> runTiers.tierOf(
                        candidate.getPassage().getSourceId()), BookRun::seatOf, kept);
            }
            ordered.put(asked, candidates);
            if (question.vector == null) {
                whole.add(asked);
            }
        }
        // the first reading, then a call per round for the questions still short of what the rule asks; a run that
        // takes the last run's outline takes its verdicts too and asks the model only for texts without one
        List<EvidenceVerdict> keptVerdicts = opening.isKept() ? settings.keptVerdicts
                : Collections.<EvidenceVerdict>emptyList();
        EvidenceRounds.Outcome read = settings.rounds.read(judge, ordered, whole, settings.evidenceCalls,
                keptVerdicts, runTiers::tierOf, this::stopped, log);
        if (stopped()) {
            throw new Cancelled(judgeStep.getName());
        }
        List<EvidenceVerdict> verdicts = new ArrayList<EvidenceVerdict>(read.getVerdicts());
        int withoutVerdict = read.getWithoutVerdict();
        // a check that gave no verdict is a failed check, not a passage without evidence: counted and kept
        judgeStep.failedTasks.set(read.getFailedQuestions().size());
        judgeStep.tasks.set(ordered.size());
        finish(judgeStep, began);
        if (read.getRounds() > 0) {
            log.accept("book run: " + readingsNote(read.getReadings().values()));
        }
        if (!keptVerdicts.isEmpty()) {
            EvidenceRounds.Totals totals = EvidenceRounds.totals(read.getReadings().values());
            log.accept("book run: " + totals.getKept() + " of " + keptVerdicts.size() + " verdicts of the last run "
                    + "taken (their text is still a candidate of its question), " + totals.getFresh()
                    + " texts judged anew");
        }
        List<Integer> tiersOfDirect = new ArrayList<Integer>();
        List<Integer> runTiersOfDirect = new ArrayList<Integer>();
        for (EvidenceVerdict verdict : verdicts) {
            if (verdict.getKind() == EvidenceVerdict.Kind.BELEGT) {
                BasketPassage passage = byId.get(verdict.getPassageId());
                tiersOfDirect.add(SourceTiers.tierOf(passage == null ? null
                        : opening.profiles.get(passage.getSourceId())));
                runTiersOfDirect.add(runTiers.tierOf(passage == null ? null : passage.getSourceId()));
            }
        }
        SourceTiers.Shares evidenceTiers = SourceTiers.shares(tiersOfDirect);
        SourceTiers.Shares evidenceRunTiers = SourceTiers.shares(runTiersOfDirect);
        log.accept("book run: " + evidenceTiers.describe());
        if (runTiers.isByHost()) {
            log.accept("book run: by the tiers of the run " + evidenceRunTiers.describeRanks());
        }
        if (withoutVerdict > 0) {
            log.accept("book run: the evidence check failed for " + judgeStep.getFailedTasks() + " of " + ordered.size()
                    + " questions, " + withoutVerdict + " passages are left without a verdict");
        }

        // 5 memory and section plan: the groups as topics, the pursued questions under them
        Step planStep = begin(steps, "abschnittsplan");
        began = clock.millis();
        ResearchMemory memory = new ResearchMemory();
        Set<String> withQuestions = new LinkedHashSet<String>();
        for (Question question : opening.questions) {
            if (question.isPursued() && groups.containsKey(question.groupId)) {
                withQuestions.add(question.groupId);
            }
        }
        // the chapters of the mission's outline as topics that head a chapter, their sections as topics under them
        Set<String> chapters = new LinkedHashSet<String>();
        final Map<String, String> parents = new LinkedHashMap<String, String>();
        for (Group group : opening.groups) {
            if (withQuestions.contains(group.id) && !group.chapterId.isEmpty() && chapters.add(group.chapterId)) {
                memory.addTopic(ResearchTopic.found(group.chapterId, group.chapterTitle.isEmpty() ? group.chapterId
                        : group.chapterTitle, "", null, researchChat.modelName(), clock.millis())
                        .withFence(ResearchTopic.Fence.INNEN, "Kapitel der Gliederung aus dem Auftrag",
                                researchChat.modelName(), clock.millis()));
            }
        }
        for (Group group : opening.groups) {
            if (withQuestions.contains(group.id)) {
                ResearchTopic topic = ResearchTopic.found(group.id, group.title.isEmpty() ? group.id : group.title,
                        "", null, researchChat.modelName(), clock.millis()).withFence(ResearchTopic.Fence.INNEN,
                        "Fragen der Gruppe im Weidezaun", researchChat.modelName(), clock.millis());
                if (!group.chapterId.isEmpty()) {
                    topic = topic.withParent(group.chapterId, researchChat.modelName(), clock.millis());
                    parents.put(group.id, group.chapterId);
                }
                memory.addTopic(topic);
            }
        }
        for (Question question : opening.questions) {
            if (question.isPursued() && withQuestions.contains(question.groupId)) {
                memory.addQuestion(ResearchQuestion.open(question.id, question.text, question.groupId,
                        ResearchQuestion.Origin.BESTAND, clock.millis()));
            }
        }
        for (EvidenceVerdict verdict : verdicts) {
            memory.record(verdict);
        }
        SectionPlan plan = new SectionPlanner(memory).targetWords(settings.targetWords)
                .parents(id -> parents.containsKey(id) ? parents.get(id) : "").outlineChapters(chapters)
                .givenOrder(!parents.isEmpty()).plan(clock.millis());
        finish(planStep, began);

        // 6 writing in order with the writing memory, bundled sentence check
        Step writeStep = begin(steps, "schreiben");
        began = clock.millis();
        List<PassageLookup.Passage> lookup = writerPassages(opening, runTiers);
        PlanSectionWriter writer = new PlanSectionWriter(new Metered(writerChat, writeStep, switches),
                checkChat == null ? null : new Metered(checkChat, writeStep, switches), PassageLookup.of(lookup),
                new SentenceVerdicts(), new WrittenSections(),
                // the writer's cut in the order of the evidence check, where the check reads by kind of source
                settings.writer.withReadingOrder(settings.writer.isReadingOrder() && settings.missionLed
                        && settings.sourceTiers), clock, log);
        // the stop is asked before every section; a stopped run gives no book
        writer.gate((section, number, total) -> {
            if (stopped()) {
                return false;
            }
            Listener hears = listener;
            if (hears != null) {
                try {
                    hears.sectionStarted(number, total, section.getTitle());
                } catch (RuntimeException failed) {
                    log.accept("book run: the listener failed before section " + number + ": " + failed);
                }
            }
            return true;
        });
        List<WrittenSection> written = writer.writeAll(plan);
        if (stopped()) {
            throw new Cancelled(writeStep.getName());
        }
        // what the book says twice from one passage is said once; the sentences that stay keep their wording, so the
        // verdicts of the sentence check, found by the text of a sentence, still belong to them
        BookDuplicates.Result duplicates = settings.duplicatesDropped ? BookDuplicates.drop(written)
                : BookDuplicates.none(written);
        List<WrittenSection> sections = duplicates.getSections();
        if (!duplicates.getDropped().isEmpty()) {
            log.accept("book run: " + duplicates.getDropped().size() + " sentences taken out that repeat an earlier "
                    + "sentence from the same passage");
        }
        writeStep.tasks.set(plan.getSections().size());
        for (WrittenSection section : sections) {
            writeStep.failedTasks.addAndGet(section.getStatus() == WrittenSection.Status.FEHLER ? 1 : 0);
        }
        finish(writeStep, began);

        // 7 report
        List<BookSection> book = new ArrayList<BookSection>();
        for (WrittenSection section : sections) {
            book.add(section.toBookSection());
        }
        Map<String, MissionCheck.SourceInfo> sourceInfo = new LinkedHashMap<String, MissionCheck.SourceInfo>();
        for (SourceRating profile : opening.profiles.values()) {
            if (profile.isOk()) {
                sourceInfo.put(profile.getSourceId(), new MissionCheck.SourceInfo(profile.getKind().name(),
                        profile.getJurisdiction().name(), profile.getAddress()));
            }
        }
        // the report of a run that has no concept and no later round: the chapters of the outline are headings, the
        // length asked for is the run's (a range where the mission gives one, else the target), and a question
        // counts the sentences of its own section
        Map<String, String> sectionOfQuestion = new LinkedHashMap<String, String>();
        for (SectionPlan.Section section : plan.getSections()) {
            for (SectionPlan.Question listed : section.getQuestions()) {
                sectionOfQuestion.put(listed.getId(), section.getId());
            }
        }
        MissionReport report = new MissionCheck(memory).sections(book).sentences(writer.sentenceLookup())
                .placements(plan.getPlacements()).sources(sourceInfo)
                .requested(settings.requestedMinWords, settings.requestedMaxWords)
                .headings(chapters).questionSections(sectionOfQuestion).withoutConcept(true).lastRound(true)
                .report(clock.millis());
        List<QuestionLine> lines = questionLines(opening.questions, memory, plan, sections, verdicts,
                duplicates.getDropped());
        log.accept("book run: " + sections.size() + " sections" + failedNote(writeStep) + ", " + switches.count
                + " model switches");
        return new Result(opening, verdicts, plan, sections, report, lines, steps,
                citedOutside(sections, opening.profiles, opening.heldInside.keySet()), duplicates.getDropped(),
                evidenceTiers, evidenceRunTiers, runTiers,
                new ArrayList<StalePassages.Dropped>(stale.values()), read.getReadings());
    }

    // ------------------------------------------------------------------------------------------------- helpers

    /** A step begins: the stop is asked first, then the listener hears its name. */
    private Step begin(List<Step> steps, String name) {
        if (stopped()) {
            throw new Cancelled(name);
        }
        Step step = new Step(name);
        steps.add(step);
        Listener hears = listener;
        if (hears != null) {
            try {
                hears.stepStarted(name);
            } catch (RuntimeException failed) {
                log.accept("book run: the listener failed at the start of " + name + ": " + failed);
            }
        }
        return step;
    }

    /** A step is done: its time is set and the listener hears what it came to. */
    private void finish(Step step, long began) {
        step.millis = clock.millis() - began;
        Listener hears = listener;
        if (hears != null) {
            try {
                hears.stepFinished(step);
            } catch (RuntimeException failed) {
                log.accept("book run: the listener failed at the end of " + step.getName() + ": " + failed);
            }
        }
    }

    /**
     * What gets one seat behind the kept half ({@link SourceTiers#rank}): the host of a web address; a source without
     * one (an imported file, an address without a host) counts as a host of its own, so its passages get one seat
     * together and not one each.
     */
    static String seatOf(EvidenceBundleJudge.Candidate candidate) {
        EvidenceJudge.Passage passage = candidate.getPassage();
        return seatOf(passage.getSourceUrl(), passage.getDomain(), passage.getSourceId());
    }

    /** The seat of a source by its address, its host and its id ({@link #seatOf(EvidenceBundleJudge.Candidate)}). */
    static String seatOf(String sourceUrl, String domain, String sourceId) {
        String url = sourceUrl == null ? "" : sourceUrl.trim().toLowerCase(Locale.ROOT);
        String host = domain == null ? "" : domain.trim();
        boolean web = url.startsWith("http://") || url.startsWith("https://");
        return web && !host.isEmpty() ? host : "quelle:" + sourceId;
    }

    /**
     * The tier of every source of the run (A17): with {@code byHost} one per host, the tier most of the host's rated
     * pages have, a self-interested page counted in the third ({@link SourceTiers#ofRun}); else each source's kind.
     * The run is the passages inside the fence: a source rated but with no passage in the run neither votes for its
     * host nor counts among the sources moved.
     */
    static SourceTiers.RunTiers runTiers(Opening opening, boolean byHost) {
        Map<String, String> seatOfSource = new LinkedHashMap<String, String>();
        for (BasketPassage passage : opening.passages) {
            if (!seatOfSource.containsKey(passage.getSourceId())) {
                seatOfSource.put(passage.getSourceId(), seatOf(passage.source.getUrl(), passage.domain,
                        passage.getSourceId()));
            }
        }
        Map<String, SourceRating> inRun = new LinkedHashMap<String, SourceRating>();
        for (Map.Entry<String, SourceRating> profile : opening.profiles.entrySet()) {
            if (seatOfSource.containsKey(profile.getKey())) {
                inRun.put(profile.getKey(), profile.getValue());
            }
        }
        return SourceTiers.ofRun(inRun, seatOfSource, byHost);
    }

    /**
     * The passages the writer's lookup holds: every passage of the run with the kind of its source and, where the run
     * tiers by host or capped the source for its domain ({@link SourceTiers#cappedHostOf}), the tier the run gave its
     * source, so the writer's package seats its hosts as the evidence check read them ({@link PlanSectionWriter#tierOf}).
     */
    static List<PassageLookup.Passage> writerPassages(Opening opening, SourceTiers.RunTiers runTiers) {
        List<PassageLookup.Passage> lookup = new ArrayList<PassageLookup.Passage>();
        for (BasketPassage passage : opening.passages) {
            SourceRating profile = opening.profiles.get(passage.getSourceId());
            // the host for a site whose own name is a word of the language; else the writer's own naming
            String name = opening.getSourceNames().getOrDefault(passage.getSourceId(), "");
            PassageLookup.Passage looked = new PassageLookup.Passage(passage.passageId, passage.getSourceId(),
                    passage.source.getUrl(), passage.text, profile == null || !profile.isOk() ? ""
                    : profile.getKind().name(), "", SourceNames.replaces(name, passage.source.getUrl()) ? name : "");
            lookup.add(runTiers.isByHost() || runTiers.isCapped(passage.getSourceId())
                    ? looked.withTier(runTiers.tierOf(passage.getSourceId())) : looked);
        }
        return lookup;
    }

    /** The readings of the evidence check in one line for the log. */
    static String readingsNote(Collection<EvidenceRounds.Reading> readings) {
        EvidenceRounds.Totals totals = EvidenceRounds.totals(readings);
        return "evidence check read " + totals.getPassages() + " passages in " + totals.getCalls() + " calls for "
                + totals.getQuestions() + " questions: rule met for " + totals.getMet() + ", cap reached for "
                + totals.getCapped() + ", candidates used up for " + totals.getExhausted();
    }

    private boolean stopped() {
        BooleanSupplier asked = stop;
        return asked != null && asked.getAsBoolean();
    }

    /**
     * The profile of the last run a run takes for a source ({@link Settings#withKeptProfiles}): only in a run led by
     * the mission that takes the last run's outline, only a valid one, and only for the same request ({@code request},
     * the fingerprint of {@link SourceRater#request}); {@code null} when the model is asked.
     */
    static SourceRating keptProfile(Settings settings, String sourceId, String request) {
        if (!settings.missionLed || settings.kept == null) {
            return null;
        }
        KeptProfiles.Kept kept = settings.keptProfiles.get(sourceId);
        return kept == null || kept.getProfile() == null || !kept.getProfile().isOk()
                || !kept.getRequest().equals(request) ? null : kept.getProfile();
    }

    /**
     * The texts of the last run's verdicts of direct evidence a run takes over ({@link Settings#withKeptVerdicts}),
     * each in the source it was judged in ({@link #heldKey}), with the questions it is direct evidence of: only in a
     * run led by the mission that takes the last run's outline, as {@link #write} takes those verdicts only there, and
     * only for a question of that outline its check did not place outside the fence; empty otherwise.
     */
    static Map<String, Set<String>> keptDirectTexts(Settings settings) {
        Map<String, Set<String>> out = new LinkedHashMap<String, Set<String>>();
        if (!settings.missionLed || settings.kept == null) {
            return out;
        }
        Set<String> asked = new HashSet<String>();
        for (KeptOutline.KeptSection section : settings.kept.getOutline()) {
            for (KeptOutline.KeptQuestion question : section.getQuestions()) {
                if (question.getRelation() != StockQuestions.Relation.AUSSEN) {
                    asked.add(question.getId());
                }
            }
        }
        for (EvidenceVerdict verdict : settings.keptVerdicts) {
            String key = verdict.getTextKey();
            if (verdict.getKind() == EvidenceVerdict.Kind.BELEGT && !key.isEmpty() && !key.startsWith("passage:")
                    && asked.contains(verdict.getQuestionId())) {
                String held = heldKey(verdict.getSourceId(), key);
                Set<String> questions = out.get(held);
                if (questions == null) {
                    questions = new java.util.TreeSet<String>();
                    out.put(held, questions);
                }
                questions.add(verdict.getQuestionId());
            }
        }
        return out;
    }

    /** A text in one source: the same text in another source is another passage, with no verdict of its own. */
    static String heldKey(String sourceId, String textKey) {
        return (sourceId == null ? "" : sourceId) + '\u0000' + textKey;
    }

    /**
     * The questions for which a passage this run's source profile places outside the fence stays inside: those whose
     * verdict of direct evidence the last run's check gave to its text in its source ({@link #keptDirectTexts}), read
     * as the check reads it; empty when it stays out. A kept verdict of direct evidence stays evidence of its question
     * as long as its passage is in the basket: the follow-up research must never make an answer thinner. The closing
     * run of 12.12.2026 lost a source for three questions after a follow-up research because the second book's
     * profile placed the whole source outside the fence that the first book's profile had placed inside, with the
     * same mission and the same fence; its 25 verdicts, 4 of them direct evidence, were in the verdicts of the last
     * run but no longer among the candidates. The same text in another source holds nothing: the verdict was given in
     * its own source. A passage that announces a past date as coming stays out ({@link StalePassages}): that is what
     * its text says, not a judgement that varies.
     */
    static Set<String> heldByDirectEvidence(Map<String, Set<String>> direct, String sourceId, String text,
                                            Settings settings, LocalDate today) {
        Set<String> questions = direct.isEmpty() ? null : direct.get(heldKey(sourceId,
                EvidenceBundleJudge.textKeyOf(text, settings.judge.getPassageChars())));
        if (questions == null || questions.isEmpty()
                || settings.staleDropped && StalePassages.announced(text, today) != null) {
            return Collections.emptySet();
        }
        return Collections.unmodifiableSet(questions);
    }

    /**
     * Sets aside again the held passages ({@code heldInside}) none of whose questions ({@code heldFor}) this run
     * pursues: a question the kept outline left unchecked and this run's check placed outside the fence holds
     * nothing. They leave {@code inside} and {@code vectors}, and {@code setAside} takes them back with the profile's
     * reason, in basket order. Returns their passage ids.
     */
    static List<String> release(List<Question> questions, Map<String, Set<String>> heldFor,
                                Map<String, String> heldInside, List<BasketPassage> passages,
                                List<BasketPassage> inside, Map<String, String> setAside,
                                Map<String, EmbeddingPort.EmbeddingVector> vectors) {
        List<String> released = new ArrayList<String>();
        if (heldInside.isEmpty()) {
            return released;
        }
        Set<String> pursued = new HashSet<String>();
        for (Question question : questions) {
            if (question.isPursued()) {
                pursued.add(question.getId());
            }
        }
        for (java.util.Iterator<BasketPassage> it = inside.iterator(); it.hasNext(); ) {
            BasketPassage passage = it.next();
            Set<String> held = heldFor.get(passage.passageId);
            if (held != null && heldInside.containsKey(passage.passageId) && Collections.disjoint(held, pursued)) {
                it.remove();
                vectors.remove(passage.passageId);
                released.add(passage.passageId);
            }
        }
        if (released.isEmpty()) {
            return released;
        }
        Map<String, String> reasons = new LinkedHashMap<String, String>(setAside);
        for (String id : released) {
            reasons.put(id, heldInside.remove(id));
        }
        setAside.clear();
        for (BasketPassage passage : passages) {
            if (reasons.containsKey(passage.passageId)) {
                setAside.put(passage.passageId, reasons.remove(passage.passageId));
            }
        }
        setAside.putAll(reasons);
        return released;
    }

    /**
     * Why a passage lies outside the fence by its source's profile: the whole source outside, or a part of a mixed
     * source the profile names by its heading (the heading itself or a heading below it); {@code ""} when it stays.
     */
    static String outside(BasketPassage passage, SourceRating profile) {
        if (profile == null || !profile.isOk() || !profile.getFit().isAsked()) {
            return "";
        }
        SourceRating.Fit fit = profile.getFit();
        if (fit.getRelation() == SourceRating.Relation.AUSSEN) {
            return "Quelle außerhalb des Weidezauns" + (fit.getSubject().isEmpty() ? "" : ": " + fit.getSubject());
        }
        if (fit.getRelation() == SourceRating.Relation.GEMISCHT) {
            String heading = passage.heading.trim();
            for (String part : fit.getOutsideParts()) {
                String p = part.trim();
                if (!p.isEmpty() && (heading.equals(p) || heading.startsWith(p + " >"))) {
                    return "Teil außerhalb des Weidezauns: " + p;
                }
            }
        }
        return "";
    }

    /** {@code ", 2 of 7 failed"} for a step with failed pieces of work, else {@code ""}: the log never looks whole. */
    private static String failedNote(Step step) {
        return step.getFailedTasks() == 0 ? "" : ", " + step.getFailedTasks() + " of " + step.getTasks() + " failed";
    }

    /** The questions the check against mission and fence left unchecked are the failed work of its step. */
    private static void countUnchecked(Step step, List<Question> questions) {
        step.tasks.set(questions.size());
        for (Question question : questions) {
            step.failedTasks.addAndGet(question.verdict.getRelation() == StockQuestions.Relation.UNGEPRUEFT ? 1 : 0);
        }
    }

    /** The vectors of the passages, heading path and text as one document each. */
    private Map<String, EmbeddingPort.EmbeddingVector> embed(Step step, List<BasketPassage> passages) {
        Map<String, EmbeddingPort.EmbeddingVector> out = new LinkedHashMap<String, EmbeddingPort.EmbeddingVector>();
        if (passages.isEmpty()) {
            return out;
        }
        List<String> texts = new ArrayList<String>();
        for (BasketPassage passage : passages) {
            texts.add(passage.heading.isEmpty() ? passage.text : passage.heading + "\n" + passage.text);
        }
        List<EmbeddingPort.EmbeddingVector> embedded = embedded(step, "Passagen", texts);
        for (int i = 0; i < passages.size(); i++) {
            out.put(passages.get(i).passageId, embedded.get(i));
        }
        return out;
    }

    /**
     * The vectors of texts, embedded in chunks of {@link #EMBEDDING_CHUNK}: a host that stops the run during a long
     * embedding step is heard before the next chunk, not after the last passage of the basket.
     *
     * @param what what is embedded, as the user reads it ("Passagen", "Fragen")
     */
    private List<EmbeddingPort.EmbeddingVector> embedded(Step step, String what, List<String> texts) {
        List<EmbeddingPort.EmbeddingVector> out = new ArrayList<EmbeddingPort.EmbeddingVector>(texts.size());
        for (int from = 0; from < texts.size(); from += EMBEDDING_CHUNK) {
            out.addAll(embeddedChunk(step, what, texts.size(),
                    texts.subList(from, Math.min(texts.size(), from + EMBEDDING_CHUNK))));
        }
        return out;
    }

    /**
     * One embedding call with {@link #EMBEDDING_ATTEMPTS} attempts and a pause between them: the embedding model may
     * be loading or the service busy. An answer that is no vector per text counts as failed. Every attempt and every
     * failed one is counted on the step, apart from its model calls; after the last the run stops with a
     * {@link StepFailure} that names the step. The stop of the host is asked before the call and before every pause
     * and ends the run with {@link Cancelled}.
     *
     * @param total the texts of the whole step, for the message
     */
    private List<EmbeddingPort.EmbeddingVector> embeddedChunk(Step step, String what, int total, List<String> texts) {
        String problem = "";
        RuntimeException cause = null;
        for (int attempt = 1; attempt <= EMBEDDING_ATTEMPTS; attempt++) {
            if (stopped()) {
                throw new Cancelled(step.getName());
            }
            if (attempt > 1) {
                try {
                    pause.millis(EMBEDDING_PAUSE_MILLIS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    if (stopped()) {
                        throw new Cancelled(step.getName());
                    }
                    throw new StepFailure(step.getName(), attempt - 1, "Schritt „" + step.getName()
                            + "“: Die Einbettung der " + total + " " + what + " wurde abgebrochen.", interrupted);
                }
                if (stopped()) {
                    throw new Cancelled(step.getName());
                }
            }
            step.embeddingAttempts.incrementAndGet();
            try {
                List<EmbeddingPort.EmbeddingVector> vectors = embeddings.embedDocuments(texts);
                int given = 0;
                for (EmbeddingPort.EmbeddingVector vector : vectors == null
                        ? Collections.<EmbeddingPort.EmbeddingVector>emptyList() : vectors) {
                    given += vector == null ? 0 : 1;
                }
                if (vectors != null && vectors.size() == texts.size() && given == texts.size()) {
                    return vectors;
                }
                problem = "die Antwort enthält nicht für jeden Text einen Vektor (" + given + " statt "
                        + texts.size() + ")";
                cause = null;
            } catch (RuntimeException failed) {
                problem = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage();
                cause = failed;
            }
            step.embeddingFailures.incrementAndGet();
            log.accept("book run: embedding " + texts.size() + " texts failed (attempt " + attempt + " of "
                    + EMBEDDING_ATTEMPTS + "): " + problem);
        }
        throw new StepFailure(step.getName(), EMBEDDING_ATTEMPTS, "Schritt „" + step.getName()
                + "“: Die Einbettung der " + total + " " + what + " ist nach " + EMBEDDING_ATTEMPTS
                + " Versuchen fehlgeschlagen: " + problem, cause);
    }

    /** Per question the group whose mean vector lies nearest to it; {@code ""} without groups. */
    private static List<String> nearestGroups(List<EmbeddingPort.EmbeddingVector> questions, int count,
                                              Map<String, List<String>> members,
                                              Map<String, EmbeddingPort.EmbeddingVector> vectors) {
        List<String> out = new ArrayList<String>();
        if (members.isEmpty() || questions.isEmpty()) {
            for (int i = 0; i < count; i++) {
                out.add("");
            }
            return out;
        }
        Map<String, EmbeddingPort.EmbeddingVector> centres = new LinkedHashMap<String, EmbeddingPort.EmbeddingVector>();
        for (Map.Entry<String, List<String>> group : members.entrySet()) {
            List<EmbeddingPort.EmbeddingVector> list = new ArrayList<EmbeddingPort.EmbeddingVector>();
            for (String id : group.getValue()) {
                list.add(vectors.get(id));
            }
            centres.put(group.getKey(), VectorMath.mean(list));
        }
        for (EmbeddingPort.EmbeddingVector question : questions) {
            String best = "";
            double bestSimilarity = Double.NEGATIVE_INFINITY;
            for (Map.Entry<String, EmbeddingPort.EmbeddingVector> centre : centres.entrySet()) {
                double similarity = VectorMath.cosine(question, centre.getValue());
                if (similarity > bestSimilarity) {
                    bestSimilarity = similarity;
                    best = centre.getKey();
                }
            }
            out.add(best);
        }
        return out;
    }

    /** The passages of the opening, nearest to the vector first (ties in reading order). */
    private static List<String> nearest(final EmbeddingPort.EmbeddingVector vector, Opening opening) {
        final Map<String, Double> similarity = new LinkedHashMap<String, Double>();
        for (BasketPassage passage : opening.passages) {
            similarity.put(passage.passageId, VectorMath.cosine(vector, opening.vectors.get(passage.passageId)));
        }
        List<String> ids = new ArrayList<String>(similarity.keySet());
        Collections.sort(ids, (a, b) -> Double.compare(similarity.get(b), similarity.get(a)));
        return ids;
    }

    private static Map<String, BasketPassage> byId(List<BasketPassage> passages) {
        Map<String, BasketPassage> out = new LinkedHashMap<String, BasketPassage>();
        for (BasketPassage passage : passages) {
            out.put(passage.passageId, passage);
        }
        return out;
    }

    /**
     * The day of the run as the book and its report date it: in the zone they are written in, not in the clock's.
     * The app's clock is UTC, and a run half an hour after midnight in Berlin dated its book the 11th and compared
     * its passages against the 10th.
     */
    static LocalDate dayOfRun(Clock clock, ZoneId zone) {
        return LocalDate.now(zone == null ? clock : clock.withZone(zone));
    }

    /** The profile of a source in one line for the evidence check; {@code ""} without a usable profile. */
    static String profileLine(SourceRating profile) {
        if (profile == null || !profile.isOk()) {
            return "";
        }
        List<String> parts = new ArrayList<String>();
        if (!profile.getPublisher().isEmpty()) {
            parts.add(profile.getPublisher());
        }
        parts.add(profile.getKind().name());
        parts.add(profile.getJurisdiction().name());
        if (!profile.getDate().isEmpty()) {
            parts.add(profile.getDate());
        }
        SourceRating.Fit fit = profile.getFit();
        if (fit.isAsked()) {
            if (!fit.getSubject().isEmpty()) {
                parts.add("Gegenstand: " + fit.getSubject());
            }
            parts.add("Bezug zum Weidezaun: " + fit.getRelation());
            if (!fit.getOutsideParts().isEmpty()) {
                parts.add("außerhalb: " + String.join("; ", fit.getOutsideParts()));
            }
        }
        return String.join(" · ", parts);
    }

    /**
     * Every question with where it is answered or why it stays open or outside. A question is answered where a
     * sentence the book prints cites one of its direct passages: a sentence the sentence check left marked as not
     * covered is not printed ({@link BookRunExport#withoutUncovered}) and answers nothing, nor does one without any
     * citation, nor a covered sentence taken out with one of them because it points back at it, so a question whose
     * only such sentences they were stays open. A question whose section was written and prints no sentence at all
     * says so ({@link QuestionLine#isSectionUnprinted}): the text treated it, without a source the book can name.
     * A question whose section lost its only sentence on a direct passage because an earlier section says the same
     * from that passage is answered there: the line names the section that keeps the sentence, and its reason says
     * that the question's own section does not hold it. That holds only where the kept sentence cites that passage
     * too; a repeat needs one shared passage, not all of them.
     */
    static List<QuestionLine> questionLines(List<Question> questions, ResearchMemory memory, SectionPlan plan,
                                            List<WrittenSection> sections, List<EvidenceVerdict> verdicts,
                                            List<BookDuplicates.Dropped> duplicates) {
        Map<String, WrittenSection> written = new LinkedHashMap<String, WrittenSection>();
        for (WrittenSection section : sections) {
            written.put(section.getSectionId(), section);
        }
        List<QuestionLine> out = new ArrayList<QuestionLine>();
        for (Question question : questions) {
            if (!question.isPursued()) {
                out.add(new QuestionLine(question, QuestionLine.State.AUSSERHALB, "", "außerhalb des Weidezauns: "
                        + question.verdict.getReason(), 0, 0, 0));
                continue;
            }
            int notApplicable = 0;
            int unclear = 0;
            int asked = 0;
            int failed = 0;
            for (EvidenceVerdict verdict : verdicts) {
                if (verdict.getQuestionId().equals(question.id)) {
                    asked++;
                    failed += verdict.getKind() == EvidenceVerdict.Kind.FEHLER ? 1 : 0;
                    notApplicable += verdict.getReason().startsWith("nicht anwendbar")
                            || verdict.getReason().startsWith("does not apply") ? 1 : 0;
                    unclear += verdict.getReason().startsWith("Anwendbarkeit unklar")
                            || verdict.getReason().startsWith("applicability unclear") ? 1 : 0;
                }
            }
            QuestionEvidence evidence = memory.evidenceOf(question.id);
            int direct = evidence == null ? 0 : evidence.getDirectCount();
            int leads = evidence == null ? 0 : evidence.getLeadCount();
            Set<String> directIds = new LinkedHashSet<String>();
            if (evidence != null) {
                for (EvidenceVerdict verdict : evidence.getDirect()) {
                    directIds.add(verdict.getPassageId());
                }
            }
            SectionPlan.Section planned = null;
            for (SectionPlan.Section section : plan.getSections()) {
                for (SectionPlan.Question listed : section.getQuestions()) {
                    if (listed.getId().equals(question.id)) {
                        planned = section;
                    }
                }
            }
            WrittenSection done = planned == null ? null : written.get(planned.getId());
            boolean cited = false;
            boolean uncovered = false;
            String answeredIn = planned == null ? "" : planned.getTitle();
            String answeredInId = planned == null ? "" : planned.getId();
            String elsewhere = "";
            boolean unprinted = false;
            if (done != null && done.isOk()) {
                Set<Integer> printed = new LinkedHashSet<Integer>();
                String left = BookRunExport.withoutUncovered(done);
                // the case of A18: written, and nothing printed for want of citations: no sentence cites a passage,
                // or the cited ones point back at one that does not (a section with an uncovered sentence keeps the
                // reason below)
                unprinted = left.isEmpty() && BookRunExport.emptiedByUncited(done);
                for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(left)) {
                    printed.addAll(sentence.getCited());
                }
                for (WrittenSection.Citation citation : done.getCitations().values()) {
                    if (directIds.contains(citation.getPassageId())) {
                        cited |= printed.contains(citation.getMarker());
                        uncovered |= !printed.contains(citation.getMarker());
                    }
                }
                for (BookDuplicates.Dropped dropped : duplicates) {
                    // the kept sentence must cite that passage itself: one shared passage makes a repeat, so a
                    // dropped sentence on "[4, 9]" can stand behind one on "[4]", which says nothing from passage 9
                    Set<String> both = new LinkedHashSet<String>(dropped.getPassageIds());
                    both.retainAll(dropped.getKeptPassageIds());
                    if (!cited && dropped.getSectionId().equals(done.getSectionId())
                            && !Collections.disjoint(directIds, both)) {
                        cited = true;
                        answeredIn = dropped.getKeptSectionTitle();
                        answeredInId = dropped.getKeptSectionId();
                        elsewhere = "im eigenen Abschnitt „" + done.getTitle() + "“ als Wiederholung entfernt, die "
                                + "Aussage steht in „" + dropped.getKeptSectionTitle() + "“";
                    }
                }
            }
            QuestionLine.State state;
            String reason;
            if (cited) {
                state = QuestionLine.State.BEANTWORTET;
                reason = elsewhere;
            } else if (direct == 0 && failed > 0) {
                // a failed check is not "no evidence": the passages were not judged, the basket may hold the answer
                state = QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN;
                reason = failed == asked ? "Belegprüfung fehlgeschlagen: Das Modell gab für "
                        + (asked == 1 ? "die eine Passage" : "keine der " + asked + " Passagen")
                        + (asked == 1 ? " kein" : " ein") + " Urteil; ob der Korb die Frage belegt, ist nicht geprüft"
                        : "Belegprüfung für " + failed + " von " + asked + " Passagen fehlgeschlagen (kein Urteil des "
                        + "Modells), in den geprüften kein direkter Beleg"
                        + (leads > 0 ? " (nur weiterführende Hinweise)" : "")
                        + "; ob der Korb die Frage belegt, ist nicht vollständig geprüft";
            } else if (direct == 0 && question.origin == Question.Origin.PFLICHT) {
                state = QuestionLine.State.NACHRECHERCHE;
                reason = "vom Auftrag verlangt, aber kein direkter Beleg im Korb"
                        + (leads > 0 ? " (nur weiterführende Hinweise)" : "") + ": Nachrecherche oder ehrliche Lücke";
            } else if (direct == 0 && leads > 0) {
                state = QuestionLine.State.NUR_HINWEISE;
                reason = "nur weiterführende Hinweise, kein direkter Beleg im Korb";
            } else {
                state = QuestionLine.State.OFFEN;
                reason = direct == 0 ? (unclear > 0 ? "Belege nur mit unklarer Anwendbarkeit"
                        : notApplicable > 0 ? "Fundstellen gelten außerhalb des Weidezauns"
                        : "kein Beleg im Korb")
                        : planned == null ? "nicht im Abschnittsplan"
                        : done == null || !done.isOk() ? "Abschnitt nicht geschrieben"
                        : unprinted && BookRunExport.uncitedOnly(done) ? "Abschnitt geschrieben, aber ohne eine "
                        + "Quellenangabe, also kein Satz davon im Buch"
                        : unprinted ? "Abschnitt geschrieben, aber seine Sätze mit Quellenangabe verwiesen auf "
                        + "solche ohne, also kein Satz davon im Buch"
                        // not all of them need be uncovered: a covered one that points back goes with one that is
                        : uncovered ? "Abschnitt zitiert den direkten Beleg der Frage nur in Sätzen, die nicht im "
                        + "Buch stehen (nicht gedeckt, ohne Quellenangabe oder mit einem solchen Satz entfernt)"
                        : "Abschnitt zitiert keinen direkten Beleg der Frage";
            }
            out.add(new QuestionLine(question, state, cited ? answeredIn : "", reason, direct, leads, failed,
                    evidence == null || direct == 0 ? 0 : evidence.getIndependentSources(),
                    cited ? answeredInId : "", !cited && unprinted));
        }
        return out;
    }

    /**
     * The cited passages of a source outside the fence. 0 by construction (see {@link Result#getCitedOutsideFence()});
     * counted from the written sections all the same, so a break of the invariant would show. A passage a kept verdict
     * of direct evidence holds inside ({@code heldInside}) is inside for this run and not counted.
     */
    static int citedOutside(List<WrittenSection> sections, Map<String, SourceRating> profiles,
                            Set<String> heldInside) {
        Set<String> outside = new LinkedHashSet<String>();
        for (WrittenSection section : sections) {
            for (WrittenSection.Citation citation : section.getCitations().values()) {
                SourceRating profile = profiles.get(citation.getSourceId());
                if (profile != null && profile.getFit().getRelation() == SourceRating.Relation.AUSSEN
                        && !heldInside.contains(citation.getPassageId())) {
                    outside.add(citation.getPassageId());
                }
            }
        }
        return outside.size();
    }

    /** The model switches of the whole run, by the model label of each answer; a call that names no model is none. */
    static final class Switches {
        private String last = "";
        int count;

        synchronized void saw(String label) {
            if (label == null || label.isEmpty()) {
                return;
            }
            if (!last.isEmpty() && !last.equals(label)) {
                count++;
            }
            last = label;
        }
    }

    /** A chat that counts its calls into a step; it passes everything through unchanged. */
    static final class Metered implements MainModelChat {
        private final MainModelChat chat;
        private final Step step;
        private final Switches switches;

        Metered(MainModelChat chat, Step step, Switches switches) {
            this.chat = chat;
            this.step = step;
            this.switches = switches;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            MainModelChatResult result;
            try {
                result = chat.complete(messages, temperature, maxOutputTokens);
            } catch (RuntimeException thrown) {
                throw thrown(thrown);
            }
            return count(result);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            MainModelChatResult result;
            try {
                result = chat.completeJson(messages, temperature, maxOutputTokens, schemaJson);
            } catch (RuntimeException thrown) {
                throw thrown(thrown);
            }
            return count(result);
        }

        /** A call that threw is a call and a failure like one that came back failed; the caller still gets it. */
        private RuntimeException thrown(RuntimeException thrown) {
            step.calls.incrementAndGet();
            step.failures.incrementAndGet();
            return thrown;
        }

        @Override
        public String modelName() {
            return chat.modelName();
        }

        private MainModelChatResult count(MainModelChatResult result) {
            step.calls.incrementAndGet();
            if (result == null || !result.isOk()) {
                step.failures.incrementAndGet();
            }
            ModelCallMetrics metrics = result == null ? null : result.getMetrics();
            if (metrics != null) {
                step.promptTokens.addAndGet(metrics.getPromptEvalCount());
                step.answerTokens.addAndGet(metrics.getEvalCount());
                step.modelMillis.addAndGet(metrics.getDurationMillis());
            }
            // A chat that does not label its answers is one model under its own name. A FAILED call without a label
            // names no model: the model port then gives only its slot, and counting that name would make every
            // failed call two switches, away from the model that answers and back to it.
            String label = metrics == null ? "" : metrics.getModelLabel();
            if (label.isEmpty() && result != null && result.isOk()) {
                label = chat.modelName();
            }
            switches.saw(label);
            return result;
        }
    }
}
