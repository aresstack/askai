package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.memory.PassageText;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the follow-up research of the last book run ({@code /research-book-gaps}) changed, per question it searched
 * for: the next run of the same mission keeps that run's questions ({@link KeptOutline}) and checks every one for
 * evidence again on the grown basket, and this says for each searched question how the last run left it and how
 * this run leaves it: no direct evidence before and answered now, answered from one source before and from several
 * now, unchanged, or another change.
 *
 * <p>The state before comes from the files the last run and its follow-up research left in the book run folder,
 * read before this run writes its own: the last run's {@code ergebnis.json} and the record {@code nachrecherche.json}
 * of the follow-up research planned for exactly that file ({@link FollowUpSearches.Recorded#getBasis()}). A record
 * of an earlier file, or one given up before its searches ran, says nothing about this run and is left out. A
 * follow-up research the user stopped before its searches ended still counts: the block says it was stopped, and
 * names its questions as planned, not as searched.</p>
 *
 * <p>Questions are matched by id and wording while the outline was kept, by wording alone when it was drafted anew
 * (the ids of a new outline name other questions, so a line then names both: this run's id and the last run's).
 * Next to the searched questions it counts how many of the other
 * questions changed their state, and how many only their number of sources: the evidence check varies from run to
 * run on the same basket (two runs of the Hanse book on one basket: no state changed, 31 of 38 questions had another
 * number of sources), new sources reach every question's nearest passages, the sources are rated again and the
 * book is written again, so a change of a searched question is read against those figures. And it says which of the sources the searches found reached this run's basket: a source the user
 * left out, or one not yet split into passages, cannot change a question.</p>
 *
 * <p>A change need not come from the follow-up research: a run that reads deeper (more rounds of the evidence
 * check, {@link EvidenceRounds}, or a larger context) finds more evidence in the sources it had. So the block says,
 * per question, how many of the follow-up's sources directly evidence it now with a text no other source carries,
 * how many passages the check read before and now, and, once, when this run reads by another rule than the last
 * one.</p>
 */
public final class FollowUpEffect {

    /** The key of the block in {@code ergebnis.json}. */
    public static final String KEY = "nachrechercheWirkung";
    /** The searched questions the summary in the chat names one by one; {@code bericht.txt} holds all. */
    static final int CHAT_LINES = 12;

    /** What changed for a searched question between the last run and this one. */
    public enum Change {
        /** No direct evidence in the last run; this run answers it. */
        BEANTWORTET,
        /** The last run answered it from one source; this run from several. */
        MEHR_QUELLEN,
        /** Still without direct evidence, or still from one source. */
        UNVERAENDERT,
        /** The last run answered it; this run does not. */
        WENIGER,
        /** Another change: direct evidence the book does not print, outside the fence, a failed check. */
        ANDERS,
        /** Not among this run's questions: its outline was drafted anew without it. */
        FEHLT
    }

    /** A question of the last run as its result states it. Immutable. */
    static final class Line {
        final String id;
        final String text;
        final String wording;
        final String state;
        final int direct;
        final int directSources;
        /** The passages the evidence check read for it; -1 when the result does not say (an older version). */
        final int read;

        Line(String id, String text, String state, int direct, int directSources) {
            this(id, text, state, direct, directSources, -1);
        }

        Line(String id, String text, String state, int direct, int directSources, int read) {
            this.id = id == null ? "" : id.trim();
            this.text = text == null ? "" : text.replaceAll("\\s+", " ").trim();
            this.wording = OpenQuestions.wording(this.text);
            this.state = state == null ? "" : state.trim();
            this.direct = Math.max(0, direct);
            this.directSources = Math.max(0, directSources);
            this.read = read < 0 ? -1 : read;
        }
    }

    /**
     * How a run reads per question ({@link EvidenceRounds}): the first calls, the cap of calls, the rule of the
     * rounds and the context the bundles are sized for. Two runs that read by another rule find other evidence in the
     * same sources. Immutable.
     */
    static final class ReadingRule {
        final int calls;
        final int cap;
        final int minDirect;
        final int minSources;
        final int goodTier;
        final int context;
        /**
         * Whether the run set aside passages that say nothing before anything else (package D,
         * {@link BookRun.Settings#isStatementlessDropped()}); a result of a version before it read every passage.
         */
        boolean statementlessSetAside;
        /**
         * How many passages the run set aside as saying nothing ({@code korb.passagenOhneAussage}); -1 when unknown.
         * A run whose switch was on but that set none aside read like one with the switch off.
         */
        int statementlessCount = -1;

        /**
         * @param minDirect 0 when the run had no rounds (a version before them)
         * @param context   0 when unknown
         */
        ReadingRule(int calls, int cap, int minDirect, int minSources, int goodTier, int context) {
            this.calls = Math.max(0, calls);
            this.cap = Math.max(this.calls, cap);
            this.minDirect = Math.max(0, minDirect);
            this.minSources = Math.max(0, minSources);
            this.goodTier = Math.max(0, goodTier);
            this.context = Math.max(0, context);
        }

        /** The rule of a run with these settings, its bundles sized for {@code context} tokens (0 = unknown). */
        static ReadingRule of(BookRun.Settings settings, int context) {
            EvidenceRounds rounds = settings.getEvidenceRounds();
            return new ReadingRule(settings.getEvidenceCalls(), rounds.capOf(settings.getEvidenceCalls()),
                    rounds.getMinDirect(), rounds.getMinSources(), rounds.getGoodTier(), context)
                    .withStatementlessSetAside(settings.isStatementlessDropped());
        }

        /** This rule with passages that say nothing set aside or read; how many is unknown. */
        ReadingRule withStatementlessSetAside(boolean value) {
            return withStatementless(value, -1);
        }

        /**
         * This rule with passages that say nothing set aside or read.
         *
         * @param count how many the run set aside; -1 when unknown
         */
        ReadingRule withStatementless(boolean setAside, int count) {
            ReadingRule copy = new ReadingRule(calls, cap, minDirect, minSources, goodTier, context);
            copy.statementlessSetAside = setAside;
            copy.statementlessCount = count < 0 ? -1 : count;
            return copy;
        }

        /**
         * The rule a whole result states: its block {@code lauf}, with the number of passages it set aside as saying
         * nothing from {@code korb.passagenOhneAussage}; {@code null} when it states no rule.
         */
        static ReadingRule ofResult(JsonObject result) {
            JsonElement run = result == null ? null : result.get("lauf");
            ReadingRule rule = of(run != null && run.isJsonObject() ? run.getAsJsonObject() : null);
            if (rule == null) {
                return null;
            }
            JsonElement stock = result.get("korb");
            JsonElement count = stock != null && stock.isJsonObject()
                    ? stock.getAsJsonObject().get("passagenOhneAussage") : null;
            return rule.withStatementless(rule.statementlessSetAside, count != null && count.isJsonPrimitive()
                    && count.getAsJsonPrimitive().isNumber() ? count.getAsInt() : -1);
        }

        /** The rule the block {@code lauf} of a result states; {@code null} when it states none. */
        static ReadingRule of(JsonObject run) {
            if (run == null || !run.has("belegAufrufe")) {
                return null;
            }
            int calls = number(run, "belegAufrufe");
            JsonElement rule = run.get("belegRegel");
            JsonObject r = rule != null && rule.isJsonObject() ? rule.getAsJsonObject() : null;
            // the bundles were sized for the model's context when it was known, else for the check's default
            // (BookRunJob.settings); a result without the field leaves it unknown
            int context = !run.has("kontextTokens") ? 0 : number(run, "kontextTokens") >= BookRunJob.MIN_CONTEXT_TOKENS
                    ? number(run, "kontextTokens") : EvidenceBundleJudge.Options.DEFAULT_CONTEXT_TOKENS;
            JsonElement statementless = run.get("ohneAussageAuslassen");
            return new ReadingRule(calls, r == null ? calls : number(r, "aufrufeHoechstens"),
                    r == null ? 0 : number(r, "direkteBelege"), r == null ? 0 : number(r, "quellen"),
                    r == null ? 0 : number(r, "besteStufeHoechstens"), context)
                    .withStatementlessSetAside(statementless != null && statementless.isJsonPrimitive()
                            && statementless.getAsJsonPrimitive().isBoolean() && statementless.getAsBoolean());
        }

        /**
         * How this rule reads otherwise than an earlier one, in German, e.g. "bis zu 6 Aufrufe je Frage statt 2";
         * empty when they read alike.
         */
        List<String> differences(ReadingRule before) {
            List<String> out = new ArrayList<String>();
            if (before.cap != cap || before.calls != calls) {
                out.add("bis zu " + count(cap, "Aufruf", "Aufrufe") + " je Frage statt " + before.cap
                        + (before.minDirect == 0 ? " ohne weitere Runden" : ""));
            } else if (before.minDirect != minDirect || before.minSources != minSources
                    || before.goodTier != goodTier) {
                out.add("eine andere Regel, bis wann eine Frage weiter gelesen wird");
            }
            if (before.context > 0 && context > 0 && before.context != context) {
                out.add("Kontext " + context + " statt " + before.context + " Tokens");
            }
            // package D: a run that sets aside passages without a statement offers the check other passages, and
            // a question's number of passages read changes without any new source. Only a run that set some aside
            // read otherwise: with none set aside (e.g. the first run after package D on a basket without such
            // passages) both runs read the same passages
            if (statementlessSetAside && !before.statementlessSetAside && statementlessCount != 0) {
                out.add("Passagen ohne Aussage beiseitegelegt, der letzte Lauf las sie mit");
            } else if (!statementlessSetAside && before.statementlessSetAside && before.statementlessCount != 0) {
                out.add("Passagen ohne Aussage mitgelesen, der letzte Lauf legte sie beiseite");
            }
            return out;
        }
    }

    /**
     * What this run read and found per question, beside its question lines: the verdicts of its evidence check, its
     * readings ({@link BookRun.Result#getReadings}) and its reading rule. Immutable.
     */
    static final class Evidence {
        /** Nothing known: no attribution to the follow-up's sources, no reading compared. */
        static final Evidence NONE = new Evidence(null, Collections.<String, EvidenceRounds.Reading>emptyMap(), null,
                Collections.<String, Set<String>>emptyMap(), 0);

        /** Whether the verdicts are known; without them nothing is attributed to the follow-up's sources. */
        final boolean known;
        final List<EvidenceVerdict> verdicts;
        final Map<String, EvidenceRounds.Reading> readings;
        final ReadingRule rule;
        /** Per text key the basket's sources whose passages carry that text ({@link #carriers}). */
        final Map<String, Set<String>> carriers;
        /** The verdicts the check took from the last run ({@link KeptVerdicts}); 0 when it judged every text anew. */
        final int kept;
        /** The source profiles the run took from the last run ({@link KeptProfiles}); 0 when it drew every one. */
        final int profilesKept;

        Evidence(List<EvidenceVerdict> verdicts, Map<String, EvidenceRounds.Reading> readings, ReadingRule rule,
                 Map<String, Set<String>> carriers) {
            this(verdicts, readings, rule, carriers, 0);
        }

        /**
         * @param verdicts {@code null} when unknown
         * @param rule     {@code null} when unknown
         * @param carriers per text key the sources of the basket that carry it
         * @param kept     the verdicts the check took from the last run
         */
        Evidence(List<EvidenceVerdict> verdicts, Map<String, EvidenceRounds.Reading> readings, ReadingRule rule,
                 Map<String, Set<String>> carriers, int kept) {
            this(verdicts, readings, rule, carriers, kept, 0);
        }

        /** @param profilesKept the source profiles the run took from the last run */
        Evidence(List<EvidenceVerdict> verdicts, Map<String, EvidenceRounds.Reading> readings, ReadingRule rule,
                 Map<String, Set<String>> carriers, int kept, int profilesKept) {
            this.kept = Math.max(0, kept);
            this.profilesKept = Math.max(0, profilesKept);
            this.known = verdicts != null;
            this.verdicts = verdicts == null ? Collections.<EvidenceVerdict>emptyList() : verdicts;
            this.readings = readings == null ? Collections.<String, EvidenceRounds.Reading>emptyMap() : readings;
            this.rule = rule;
            this.carriers = carriers == null ? Collections.<String, Set<String>>emptyMap() : carriers;
        }

        /** The passages the check read for a question id; -1 when it did not read it. */
        int read(String id) {
            EvidenceRounds.Reading reading = readings.get(id);
            return reading == null ? -1 : reading.getPassages();
        }
    }

    /** One question the follow-up research searched for, with what its searches found. */
    static final class Searched {
        final Line before;
        final OpenQuestions.Kind kind;
        /** Its searches that ran (one that failed included), as the follow-up's own summary counts them. */
        int searches;
        /** Its searches the source limit of the bounded follow-up held back ({@code PENDING} when it ended). */
        int held;
        /** Its searches search hygiene skipped or the plan replaced ({@code SKIPPED}). */
        int skipped;
        private boolean ended = true;
        private int sum;
        /** The sources by id; {@code null} once a search does not name them. */
        private Set<String> ids = new LinkedHashSet<String>();
        /** The search requests that ran for its searches, as far as the record names them. */
        private final Set<String> requests = new LinkedHashSet<String>();

        Searched(Line before, OpenQuestions.Kind kind) {
            this.before = before;
            this.kind = kind;
        }

        /** The search requests that ran for it, as far as the record names them. */
        Set<String> requests() {
            return requests;
        }

        /**
         * The same with further sources of its requests (they became evidence after the research ended, A11 of round
         * 4); the copy counts them as found by its searches.
         */
        Searched with(Set<String> more) {
            Searched copy = new Searched(before, kind);
            copy.searches = searches;
            copy.held = held;
            copy.skipped = skipped;
            copy.ended = ended;
            copy.sum = sum + more.size();
            copy.ids = ids == null ? null : new LinkedHashSet<String>(ids);
            if (copy.ids != null) {
                copy.ids.addAll(more);
            }
            copy.requests.addAll(requests);
            return copy;
        }

        void add(FollowUpSearches.RecordedSearch search) {
            String status = search.getStatus() == null ? "" : search.getStatus().trim();
            if ("PENDING".equalsIgnoreCase(status)) {
                held++;
            } else if ("SKIPPED".equalsIgnoreCase(status)) {
                skipped++;
            } else {
                searches++;
            }
            if (search.getSources() < 0) {
                ended = false;
            } else {
                sum += search.getSources();
            }
            if (search.getSourceIds() == null) {
                ids = null;
            } else if (ids != null) {
                ids.addAll(search.getSourceIds());
            }
            if (search.getRequestIds() != null) {
                requests.addAll(search.getRequestIds());
            }
        }

        /** The sources its searches accepted, by id; {@code null} when a search does not name them. */
        Set<String> ids() {
            return ids;
        }

        /** The sources its searches accepted (a source two of them found counts once); -1 while one runs. */
        int found() {
            return !ended ? -1 : ids != null ? ids.size() : sum;
        }

        /** Whether none of its searches ran (all held back or skipped) and none brought a source. */
        boolean noneRan() {
            return ended && searches == 0 && found() == 0;
        }

        /** " (2 Suchen, 3 neue Quellen)" and the like; {@code ""} while its searches have not all ended. */
        String counts() {
            int found = found();
            if (found < 0) {
                return "";
            }
            List<String> parts = new ArrayList<String>();
            if (searches > 0) {
                parts.add(count(searches, "Suche", "Suchen") + ", " + count(found, "neue Quelle", "neue Quellen"));
            } else if (found > 0) {
                parts.add(count(found, "neue Quelle", "neue Quellen"));
            }
            if (held > 0) {
                parts.add(count(held, "Suche", "Suchen") + " wegen der Quellengrenze nicht gelaufen");
            }
            if (skipped > 0) {
                parts.add(count(skipped, "Suche", "Suchen") + " übersprungen");
            }
            return parts.isEmpty() ? "" : " (" + String.join("; ", parts) + ")";
        }
    }

    /** What the last run and its follow-up research left, read before this run writes its files. Immutable. */
    public static final class Before {
        private final String time;
        private final boolean finished;
        private final List<Searched> searched;
        private final List<Line> earlier;
        private final Set<String> sources;
        private final ReadingRule rule;
        /** The ids of every source the workspace held when the follow-up research began; {@code null} unknown. */
        private Set<String> before;
        /**
         * The ids of the sources that came in while it ran, except those of a search outside it
         * ({@link FollowUpSearches.Recorded#getNewSources()}); {@code null} unknown (it did not end, or an older
         * record): then every source new since it began counts as its own.
         */
        private Set<String> came;

        Before(String time, boolean finished, List<Searched> searched, List<Line> earlier, Set<String> sources) {
            this(time, finished, searched, earlier, sources, null);
        }

        /**
         * The same with the sources the workspace held when the follow-up research began
         * ({@link FollowUpSearches.Recorded#getSourcesBefore()}): a source of this run's basket that was not among
         * them came in with the follow-up research, also one no search of it counted (found over a link).
         */
        Before withSourcesBefore(Set<String> ids) {
            Before copy = new Before(time, finished, searched, earlier, sources, rule);
            copy.before = ids == null ? null : Collections.unmodifiableSet(new LinkedHashSet<String>(ids));
            copy.came = came;
            return copy;
        }

        /**
         * The same with the sources that came in while the follow-up research ran: a source new since it began that
         * is not among them came later, from a search of the plan's own (after the gate's „Request changes“), and
         * is not the research's.
         */
        Before withNewSources(Set<String> ids) {
            Before copy = withSourcesBefore(before);
            copy.came = ids == null ? null : Collections.unmodifiableSet(new LinkedHashSet<String>(ids));
            return copy;
        }

        /**
         * @param finished whether the follow-up research ended; {@code false} when the user stopped it before
         * @param rule     how the last run read ({@link ReadingRule#of(JsonObject)}); {@code null} when its result
         *                 does not say
         */
        Before(String time, boolean finished, List<Searched> searched, List<Line> earlier, Set<String> sources,
               ReadingRule rule) {
            this.time = time == null ? "" : time;
            this.finished = finished;
            this.rule = rule;
            this.searched = Collections.unmodifiableList(new ArrayList<Searched>(searched));
            this.earlier = Collections.unmodifiableList(new ArrayList<Line>(earlier));
            this.sources = sources == null ? null : Collections.unmodifiableSet(new LinkedHashSet<String>(sources));
        }

        /** How many questions the follow-up research searched for. */
        public int size() {
            return searched.size();
        }

        /**
         * What this run made of them, on its basket: its question lines, the verdicts of its evidence check, what
         * the check read per question, and the passages it could be offered.
         *
         * @param settings     the run's settings; its bundles are sized for
         *                     {@link BookRun.Settings#getBundleContextTokens()}
         * @param passageChars what the check reads of a passage, by which it keys a text
         *                     ({@link EvidenceBundleJudge#textKey})
         */
        public FollowUpEffect after(BookRun.Result result, WorkspaceBasket basket, BookRun.Settings settings,
                                    int passageChars) {
            Set<String> stale = new HashSet<String>();
            for (StalePassages.Dropped dropped : result.getStalePassages()) {
                stale.add(dropped.getPassageId());
            }
            return after(result.getQuestionLines(), result.getOpening().isKept(), basket, new Evidence(
                    result.getVerdicts(), result.getReadings(), ReadingRule.of(settings,
                    settings.getBundleContextTokens()).withStatementless(settings.isStatementlessDropped(),
                    result.getOpening().getStatementless().size()), carriers(result.getOpening().getPassages(), stale,
                    passageChars), EvidenceRounds.totals(result.getReadings().values()).getKept(),
                    result.getOpening().getProfilesKept().size()));
        }

        /** What this run made of them, on its basket. */
        public FollowUpEffect after(List<BookRun.QuestionLine> lines, boolean kept, WorkspaceBasket basket) {
            return after(lines, kept, basket, Evidence.NONE);
        }

        private FollowUpEffect after(List<BookRun.QuestionLine> lines, boolean kept, WorkspaceBasket basket,
                                     Evidence evidence) {
            Set<String> basketIds = new LinkedHashSet<String>();
            for (SourceBasket.SourceRef ref : basket.getBasket().getSources()) {
                basketIds.add(ref.getSourceId());
            }
            Set<String> notSplit = new LinkedHashSet<String>();
            for (SourceBasket.SourceRef ref : basket.getSourcesWithoutPassages()) {
                notSplit.add(ref.getSourceId());
            }
            return after(lines, kept, basketIds, notSplit, evidence, basket.getSearchRequests());
        }

        FollowUpEffect after(List<BookRun.QuestionLine> lines, boolean kept, Set<String> basketIds,
                             Set<String> notSplit) {
            return after(lines, kept, basketIds, notSplit, Evidence.NONE);
        }

        /**
         * What this run made of them.
         *
         * @param basketIds the sources of the run's basket
         * @param notSplit  the sources that count but have no passages yet
         * @param evidence  what the run read and found per question
         */
        FollowUpEffect after(List<BookRun.QuestionLine> lines, boolean kept, Set<String> basketIds,
                             Set<String> notSplit, Evidence evidence) {
            return after(lines, kept, basketIds, notSplit, evidence, Collections.<String, String>emptyMap());
        }

        /**
         * What this run made of them.
         *
         * @param requestOf per source of the basket the search request it came from: a source of a search's request
         *                  that became evidence only after the research ended is that search's
         */
        FollowUpEffect after(List<BookRun.QuestionLine> lines, boolean kept, Set<String> basketIds,
                             Set<String> notSplit, Evidence evidence, Map<String, String> requestOf) {
            // a source of a search's request that became evidence after the research ended (fetched in full later,
            // A11 of round 4) is that search's: its question's own and the follow-up's
            List<Searched> searched = new ArrayList<Searched>();
            Set<String> late = new LinkedHashSet<String>();
            for (Searched question : this.searched) {
                Set<String> more = new LinkedHashSet<String>();
                if (question.ids() != null && !question.requests().isEmpty()) {
                    for (Set<String> ids : java.util.Arrays.asList(basketIds, notSplit)) {
                        for (String id : ids) {
                            String request = requestOf.get(id);
                            if (request != null && question.requests().contains(request)
                                    && !question.ids().contains(id) && (before == null || !before.contains(id))) {
                                more.add(id);
                            }
                        }
                    }
                }
                late.addAll(more);
                searched.add(more.isEmpty() ? question : question.with(more));
            }
            // the follow-up's sources: what its searches counted, and what the basket gained since it began (a source
            // found over a link counts for no search of it, A11 of round 4: it carried 12 of 19 citations of a section)
            Set<String> found = sources == null ? null : new LinkedHashSet<String>(sources);
            if (found != null) {
                found.addAll(late);
            }
            Set<String> withoutSearch = new LinkedHashSet<String>();
            if (found != null && before != null) {
                for (Set<String> ids : java.util.Arrays.asList(basketIds, notSplit)) {
                    for (String id : ids) {
                        if (!before.contains(id) && (came == null || came.contains(id)) && found.add(id)) {
                            withoutSearch.add(id);
                        }
                    }
                }
            }
            if (found != null) {
                for (String id : found) {
                    if (!bySearch(searched, id)) {
                        withoutSearch.add(id);
                    }
                }
            }
            Map<String, Map<String, Set<String>>> credit = credited(evidence.verdicts, found, evidence.carriers);
            Map<String, Set<String>> attributed = new HashMap<String, Set<String>>();
            for (Map.Entry<String, Map<String, Set<String>>> question : credit.entrySet()) {
                attributed.put(question.getKey(), question.getValue().keySet());
            }
            boolean attributable = found != null && evidence.known;
            Map<String, BookRun.QuestionLine> byId = new HashMap<String, BookRun.QuestionLine>();
            Map<String, BookRun.QuestionLine> byWording = new HashMap<String, BookRun.QuestionLine>();
            for (BookRun.QuestionLine line : lines) {
                byId.putIfAbsent(line.getQuestion().getId(), line);
                String wording = OpenQuestions.wording(line.getQuestion().getText());
                if (!wording.isEmpty()) {
                    byWording.putIfAbsent(wording, line);
                }
            }
            List<Entry> entries = new ArrayList<Entry>();
            Set<String> searchedWordings = new LinkedHashSet<String>();
            for (Searched question : searched) {
                searchedWordings.add(question.before.wording);
                BookRun.QuestionLine now = find(question.before, kept, byId, byWording);
                String id = now == null ? "" : now.getQuestion().getId();
                boolean known = attributable && now != null && judged(now, evidence, attributed);
                Map<String, Set<String>> credited = credit.getOrDefault(id,
                        Collections.<String, Set<String>>emptyMap());
                int own = -1;
                if (known && question.ids() != null) {
                    // a credited source is the question's own when its searches brought the text: the check credits
                    // a text to the source it asked first, whichever of its carriers that is
                    own = 0;
                    for (Set<String> carriers : credited.values()) {
                        own += Collections.disjoint(carriers, question.ids()) ? 0 : 1;
                    }
                }
                entries.add(new Entry(question, now, known ? credited.size() : -1, own,
                        now == null ? -1 : evidence.read(id)));
            }
            int compared = 0;
            int changed = 0;
            int stateChanged = 0;
            int changedByFound = 0;
            int changedUnjudged = 0;
            int gained = 0;
            List<Moved> moved = new ArrayList<Moved>();
            List<Moved> thinner = new ArrayList<Moved>();
            for (Line line : earlier) {
                if (searchedWordings.contains(line.wording)) {
                    continue;
                }
                BookRun.QuestionLine now = find(line, kept, byId, byWording);
                if (now == null) {
                    continue;
                }
                compared++;
                int sourcesNow = now.getDirect() == 0 ? 0 : now.getDirectSources();
                int sourcesBefore = line.direct == 0 ? 0 : line.directSources;
                boolean otherState = !now.getState().name().equalsIgnoreCase(line.state);
                if (otherState || sourcesNow != sourcesBefore) {
                    changed++;
                    stateChanged += otherState ? 1 : 0;
                    if (otherState) {
                        moved.add(new Moved(line, now));
                    } else if (sourcesNow > sourcesBefore) {
                        gained++;
                    } else {
                        thinner.add(new Moved(line, now));
                    }
                    if (judged(now, evidence, attributed)) {
                        changedByFound += attributed.containsKey(now.getQuestion().getId()) ? 1 : 0;
                    } else {
                        changedUnjudged++;
                    }
                }
            }
            List<String> readsOtherwise = new ArrayList<String>();
            if (evidence.rule != null) {
                if (rule == null) {
                    readsOtherwise.add("der letzte Lauf hat nicht festgehalten, wie er las");
                } else {
                    readsOtherwise.addAll(evidence.rule.differences(rule));
                }
            }
            int inBasket = 0;
            int withoutPassages = 0;
            int outside = 0;
            int inBasketWithoutSearch = 0;
            if (found != null) {
                for (String id : found) {
                    if (basketIds.contains(id)) {
                        inBasket++;
                        inBasketWithoutSearch += withoutSearch.contains(id) ? 1 : 0;
                    } else if (notSplit.contains(id)) {
                        withoutPassages++;
                    } else {
                        outside++;
                    }
                }
            }
            return new FollowUpEffect(time, finished, kept, entries, compared, changed, stateChanged,
                    attributable ? changedByFound : -1, attributable ? changedUnjudged : 0, readsOtherwise,
                    found != null, inBasket, withoutPassages, outside).with(moved, inBasketWithoutSearch,
                    evidence.kept).withSources(gained, thinner).withProfiles(evidence.profilesKept);
        }

        /** Whether a search of the follow-up counted the source. */
        private static boolean bySearch(List<Searched> searched, String id) {
            for (Searched question : searched) {
                if (question.ids() != null && question.ids().contains(id)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Whether this run judged the question so far that "no source of the follow-up evidences it" holds: it read
         * the question, the question is inside the fence and its check did not fail; a question with a failed call
         * and no evidence from the follow-up's sources is not fully judged.
         */
        private static boolean judged(BookRun.QuestionLine now, Evidence evidence,
                                      Map<String, Set<String>> attributed) {
            String id = now.getQuestion().getId();
            if (attributed.containsKey(id)) {
                return true;
            }
            if (evidence.read(id) < 0 || now.getState() == BookRun.QuestionLine.State.AUSSERHALB
                    || now.getState() == BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN) {
                return false;
            }
            for (EvidenceVerdict verdict : evidence.verdicts) {
                if (verdict.getQuestionId().equals(id) && verdict.getKind() == EvidenceVerdict.Kind.FEHLER) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Per question id, how many of the follow-up's sources directly evidence it in this run with a text no other
         * source the check could read carries (a found source that only repeats a text the basket had adds nothing).
         * The check asks a text once and gives every candidate that repeats it the same verdict, under the source
         * asked first, so the other carriers of a text come from the passages the check could be offered
         * ({@code carriers}), not from the verdicts; and a text counts once, for the source the check credited, as
         * the question's own count of sources takes sources with the same text as one. Per question the credited
         * sources, by id; a question without one is left out. Empty when the found sources are not known.
         */
        static Map<String, Set<String>> attributed(List<EvidenceVerdict> verdicts, Set<String> found,
                                                   Map<String, Set<String>> carriersOfText) {
            Map<String, Set<String>> out = new HashMap<String, Set<String>>();
            for (Map.Entry<String, Map<String, Set<String>>> question : credited(verdicts, found, carriersOfText)
                    .entrySet()) {
                out.put(question.getKey(), new LinkedHashSet<String>(question.getValue().keySet()));
            }
            return out;
        }

        /**
         * {@link #attributed} with, per credited source, the carriers of the texts credited to it: the sources that
         * carry them in the basket (all of them the follow-up's).
         */
        static Map<String, Map<String, Set<String>>> credited(List<EvidenceVerdict> verdicts, Set<String> found,
                                                              Map<String, Set<String>> carriersOfText) {
            Map<String, Map<String, Set<String>>> out = new HashMap<String, Map<String, Set<String>>>();
            if (found == null || found.isEmpty()) {
                return out;
            }
            // per question: per text of direct evidence, the sources that carry it; and the source credited with it
            Map<String, Map<String, Set<String>>> texts = new LinkedHashMap<String, Map<String, Set<String>>>();
            Map<String, String> credited = new HashMap<String, String>();
            for (EvidenceVerdict verdict : verdicts) {
                if (verdict.getKind() != EvidenceVerdict.Kind.BELEGT) {
                    continue;
                }
                Map<String, Set<String>> byText = texts.get(verdict.getQuestionId());
                if (byText == null) {
                    byText = new LinkedHashMap<String, Set<String>>();
                    texts.put(verdict.getQuestionId(), byText);
                }
                Set<String> carriers = byText.get(verdict.getTextKey());
                if (carriers == null) {
                    carriers = new LinkedHashSet<String>();
                    Set<String> inBasket = carriersOfText.get(verdict.getTextKey());
                    if (inBasket != null) {
                        carriers.addAll(inBasket);
                    }
                    byText.put(verdict.getTextKey(), carriers);
                    credited.put(verdict.getQuestionId() + "\n" + verdict.getTextKey(), verdict.getSourceId());
                }
                carriers.add(verdict.getSourceId());
            }
            for (Map.Entry<String, Map<String, Set<String>>> question : texts.entrySet()) {
                Map<String, Set<String>> adding = new LinkedHashMap<String, Set<String>>();
                for (Map.Entry<String, Set<String>> text : question.getValue().entrySet()) {
                    if (found.containsAll(text.getValue())) {
                        adding.computeIfAbsent(credited.get(question.getKey() + "\n" + text.getKey()),
                                k -> new LinkedHashSet<String>()).addAll(text.getValue());
                    }
                }
                if (!adding.isEmpty()) {
                    out.put(question.getKey(), adding);
                }
            }
            return out;
        }

        /** The question of this run that is the last run's: the same id and wording while kept, else the wording. */
        private static BookRun.QuestionLine find(Line before, boolean kept, Map<String, BookRun.QuestionLine> byId,
                                                 Map<String, BookRun.QuestionLine> byWording) {
            if (kept) {
                BookRun.QuestionLine same = byId.get(before.id);
                if (same != null && OpenQuestions.wording(same.getQuestion().getText()).equals(before.wording)) {
                    return same;
                }
            }
            return before.wording.isEmpty() ? null : byWording.get(before.wording);
        }
    }

    /**
     * Per text key, the sources whose passages the evidence check could be offered and carry that text, keyed as the
     * check keys a candidate ({@link EvidenceBundleJudge#textKey}: {@link PassageText#key} of what it reads of the
     * passage). A copy set aside (outside the fence by its source's profile or heading, {@link BookRun.Opening}) or
     * left out as out of date ({@code leftOut}) was no evidence the run could use.
     *
     * @param passages the passages inside the fence ({@link BookRun.Opening#getPassages})
     * @param leftOut  ids of passages left out as out of date ({@link BookRun.Result#getStalePassages})
     */
    static Map<String, Set<String>> carriers(List<BookRun.BasketPassage> passages, Set<String> leftOut,
                                             int passageChars) {
        Map<String, Set<String>> out = new HashMap<String, Set<String>>();
        for (BookRun.BasketPassage passage : passages) {
            if (leftOut.contains(passage.getPassageId())) {
                continue;
            }
            String text = passage.getText();
            String key = PassageText.key(text.length() <= passageChars ? text : text.substring(0,
                    Math.max(0, passageChars)));
            if (key.isEmpty()) {
                continue;
            }
            Set<String> sources = out.get(key);
            if (sources == null) {
                sources = new LinkedHashSet<String>();
                out.put(key, sources);
            }
            sources.add(passage.getSourceId());
        }
        return out;
    }

    /**
     * A question nobody searched for whose state changed between the last run and this one (round 4: a question
     * answered from 3 sources lost its answer and its section, and the block said only "1 of 34 changed its state").
     * Immutable.
     */
    static final class Moved {
        final Line before;
        final BookRun.QuestionLine now;

        Moved(Line before, BookRun.QuestionLine now) {
            this.before = before;
            this.now = now;
        }

        /** "F028 „Wie rechnet sich …“: vorher beantwortet aus 3 Quellen, jetzt ohne direkten Beleg". */
        String describe() {
            String id = now.getQuestion().getId();
            String label = before.id.isEmpty() || before.id.equals(id) ? id : id + " (vorher " + before.id + ")";
            return label + " „" + before.text + "“: vorher " + state(before.state, before.direct,
                    before.directSources) + ", jetzt " + state(now.getState().name(), now.getDirect(),
                    now.getDirectSources());
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("id", now.getQuestion().getId());
            json.addProperty("idVorher", before.id);
            json.addProperty("frage", before.text);
            JsonObject was = new JsonObject();
            was.addProperty("stand", before.state);
            was.addProperty("belegt", before.direct);
            was.addProperty("belegtQuellen", before.direct == 0 ? 0 : before.directSources);
            json.add("vorher", was);
            JsonObject is = new JsonObject();
            is.addProperty("stand", now.getState().name());
            is.addProperty("belegt", now.getDirect());
            is.addProperty("belegtQuellen", now.getDirect() == 0 ? 0 : now.getDirectSources());
            json.add("jetzt", is);
            return json;
        }

        /** A state of a question line as the block says it, in German. */
        static String state(String state, int direct, int sources) {
            String name = state == null ? "" : state.trim().toUpperCase(java.util.Locale.ROOT);
            if ("BEANTWORTET".equals(name)) {
                return "beantwortet" + (direct > 0 && sources > 0 ? " aus " + count(sources, "Quelle", "Quellen")
                        : "");
            }
            if ("NUR_HINWEISE".equals(name)) {
                return "nur mit Hinweisen";
            }
            if ("NACHRECHERCHE".equals(name) && direct == 0) {
                // apart from OFFEN: after a new outline a question can change between the two, and both have none
                return "ohne direkten Beleg (vom Auftrag verlangt)";
            }
            if ("AUSSERHALB".equals(name)) {
                return "außerhalb des Weidezauns";
            }
            if ("PRUEFUNG_FEHLGESCHLAGEN".equals(name)) {
                return "ohne Ergebnis der Belegprüfung";
            }
            if (direct == 0) {
                return "ohne direkten Beleg";
            }
            return count(direct, "direkter Beleg", "direkte Belege") + (sources > 0 ? " aus "
                    + count(sources, "Quelle", "Quellen") : "") + ", im Buch nicht beantwortet";
        }
    }

    /** One searched question, before and now. Immutable. */
    public static final class Entry {
        private final Searched question;
        private final BookRun.QuestionLine now;
        private final Change change;
        private final int byFound;
        private final int own;
        private final int read;

        Entry(Searched question, BookRun.QuestionLine now) {
            this(question, now, -1, -1);
        }

        Entry(Searched question, BookRun.QuestionLine now, int byFound, int read) {
            this(question, now, byFound, -1, read);
        }

        /**
         * @param byFound the follow-up's sources that directly evidence it now with a text of their own; -1 when not
         *                known
         * @param own     of those, the ones its own searches found; -1 when not known
         * @param read    the passages this run's evidence check read for it; -1 when not known
         */
        Entry(Searched question, BookRun.QuestionLine now, int byFound, int own, int read) {
            this.question = question;
            this.now = now;
            this.change = change(question, now);
            this.byFound = byFound;
            this.own = byFound < 0 ? -1 : Math.min(own, byFound);
            this.read = read;
        }

        /**
         * Of the follow-up's sources that directly evidence the question with a text of their own, how many the
         * searches for this question found (the others came from the searches for other questions, or over a link);
         * -1 when not known.
         */
        public int getOwn() {
            return own;
        }

        /**
         * How many of the follow-up's sources directly evidence the question in this run with a text no other source
         * carries; -1 when not known (no source ids recorded, or the question is not asked).
         */
        public int getByFound() {
            return byFound;
        }

        public Change getChange() {
            return change;
        }

        /** The id of the question in this run; {@code ""} when this run does not ask it. */
        public String getId() {
            return now != null ? now.getQuestion().getId() : "";
        }

        /** The id of the question in the last run. */
        public String getEarlierId() {
            return question.before.id;
        }

        /**
         * How a line names the question: its id in this run, with the last run's when that differs (a new outline
         * numbers its questions anew), "(vorher F001)" for one this run does not ask.
         */
        String label() {
            String earlier = question.before.id;
            if (now == null) {
                return earlier.isEmpty() ? "(nicht mehr gefragt)" : "(vorher " + earlier + ")";
            }
            String id = now.getQuestion().getId();
            return earlier.isEmpty() || earlier.equals(id) ? id : id + " (vorher " + earlier + ")";
        }

        public String getText() {
            return question.before.text;
        }

        /** "vorher aus einer Quelle, jetzt aus 3 Quellen" and the like. */
        public String describe() {
            String sources = question.counts();
            List<String> more = new ArrayList<String>();
            if (byFound >= 0) {
                more.add(byFound == 0 ? "kein neuer direkter Beleg aus der Nachrecherche" : (byFound == 1
                        ? "neuer direkter Beleg aus 1 Quelle" : "neue direkte Belege aus " + byFound + " Quellen")
                        + " der Nachrecherche" + ownShare());
            }
            if (read >= 0 && question.before.read >= 0 && read != question.before.read) {
                more.add("gelesen vorher " + question.before.read + ", jetzt " + count(read, "Passage",
                        "Passagen"));
            }
            if (!more.isEmpty()) {
                String joined = String.join("; ", more);
                sources = sources.isEmpty() ? " (" + joined + ")"
                        : sources.substring(0, sources.length() - 1) + "; " + joined + ")";
            }
            String before = question.kind == OpenQuestions.Kind.EINE_QUELLE ? "aus einer Quelle"
                    : "ohne direkten Beleg";
            switch (change) {
                case BEANTWORTET:
                    return "vorher ohne direkten Beleg, jetzt beantwortet aus " + sourcesNow() + sources;
                case MEHR_QUELLEN:
                    return "vorher aus einer Quelle, jetzt aus " + sourcesNow() + sources;
                case UNVERAENDERT:
                    return "unverändert " + before + sources;
                case WENIGER:
                    return "vorher aus einer Quelle beantwortet, jetzt nicht beantwortet (" + now.getReason() + ")"
                            + sources;
                case FEHLT:
                    return "vorher " + before + ", in diesem Buch nicht mehr gefragt" + sources;
                default:
                    return "vorher " + before + ", jetzt " + stateNow() + sources;
            }
        }

        /**
         * ", davon 3 aus den Suchen zu dieser Frage" and the like (A10 of round 4: "3 neue Quellen; neue direkte
         * Belege aus 4 Quellen der Nachrecherche" read as if the own search had brought 4); {@code ""} when unknown.
         */
        private String ownShare() {
            if (own < 0 || byFound <= 0) {
                return "";
            }
            String searches = question.searches <= 1 ? "der Suche zu dieser Frage" : "den Suchen zu dieser Frage";
            if (byFound == 1) {
                return own == 1 ? ", aus " + searches : ", nicht aus " + searches;
            }
            return own == byFound ? ", alle aus " + searches : own == 0 ? ", keine aus " + searches
                    : ", davon " + own + " aus " + searches;
        }

        private String sourcesNow() {
            int n = now.getDirectSources();
            return n <= 0 ? "Quellen unbekannter Zahl" : count(n, "Quelle", "Quellen");
        }

        private String stateNow() {
            switch (now.getState()) {
                case AUSSERHALB:
                    return "außerhalb des Weidezauns";
                case PRUEFUNG_FEHLGESCHLAGEN:
                    return "ohne Ergebnis der Belegprüfung (" + now.getReason() + ")";
                default:
                    return count(now.getDirect(), "direkter Beleg", "direkte Belege")
                            + (now.getDirectSources() > 0 ? " aus " + count(now.getDirectSources(), "Quelle",
                            "Quellen") : "") + ", im Buch aber nicht beantwortet (" + now.getReason() + ")";
            }
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("id", getId());
            json.addProperty("idVorher", question.before.id);
            json.addProperty("frage", question.before.text);
            json.addProperty("art", question.kind.name());
            JsonObject before = new JsonObject();
            before.addProperty("stand", question.before.state);
            before.addProperty("belegt", question.before.direct);
            before.addProperty("belegtQuellen", question.before.directSources);
            if (question.before.read >= 0) {
                before.addProperty("gelesenePassagen", question.before.read);
            }
            json.add("vorher", before);
            if (now != null) {
                JsonObject after = new JsonObject();
                after.addProperty("stand", now.getState().name());
                after.addProperty("belegt", now.getDirect());
                after.addProperty("belegtQuellen", now.getDirect() == 0 ? 0 : now.getDirectSources());
                if (read >= 0) {
                    after.addProperty("gelesenePassagen", read);
                }
                json.add("jetzt", after);
            }
            json.addProperty("aenderung", change.name());
            json.addProperty("suchen", question.searches);
            json.addProperty("nichtGelaufen", question.held);
            json.addProperty("uebersprungen", question.skipped);
            if (question.found() >= 0) {
                json.addProperty("neueQuellen", question.found());
            }
            if (byFound >= 0) {
                json.addProperty("direktAusNachrecherche", byFound);
            }
            if (own >= 0) {
                json.addProperty("direktAusEigenenSuchen", own);
            }
            return json;
        }

        static Change change(Searched question, BookRun.QuestionLine now) {
            if (now == null) {
                return Change.FEHLT;
            }
            BookRun.QuestionLine.State state = now.getState();
            boolean answered = state == BookRun.QuestionLine.State.BEANTWORTET && now.getDirect() > 0;
            if (question.kind == OpenQuestions.Kind.EINE_QUELLE) {
                if (!answered) {
                    return state == BookRun.QuestionLine.State.AUSSERHALB
                            || state == BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN ? Change.ANDERS
                            : Change.WENIGER;
                }
                return now.getDirectSources() > 1 ? Change.MEHR_QUELLEN : Change.UNVERAENDERT;
            }
            if (answered) {
                return Change.BEANTWORTET;
            }
            // still no direct evidence; outside the fence and a failed check are other changes
            boolean stillWithout = now.getDirect() == 0 && state != BookRun.QuestionLine.State.AUSSERHALB
                    && state != BookRun.QuestionLine.State.PRUEFUNG_FEHLGESCHLAGEN;
            return stillWithout ? Change.UNVERAENDERT : Change.ANDERS;
        }
    }

    private final String time;
    private final boolean finished;
    private final boolean kept;
    private final List<Entry> entries;
    private final int compared;
    private final int changed;
    /** Of the changed other questions, those whose state changed (the rest changed only their number of sources). */
    private final int stateChanged;
    private final int changedByFound;
    /** Of the changed other questions, how many this run did not fully judge (no attribution either way). */
    private final int changedUnjudged;
    private final List<String> readsOtherwise;
    private final boolean sourcesKnown;
    private final int inBasket;
    private final int withoutPassages;
    private final int outside;
    /** The other questions whose state changed, in the order of the last run. */
    private List<Moved> moved = Collections.emptyList();
    /** Of the follow-up's sources in this run's basket, those no search of it counted (found over a link). */
    private int inBasketWithoutSearch;
    /** The verdicts this run's check took from the last run. */
    private int keptVerdicts;
    /** Of the other questions that changed only their number of sources, those that have more now. */
    private int gainedSources;
    /** Of the other questions that changed only their number of sources, those that have fewer now, in order. */
    private List<Moved> thinner = Collections.emptyList();
    /** The source profiles this run took from the last run. */
    private int profilesKept;

    FollowUpEffect(String time, boolean finished, boolean kept, List<Entry> entries, int compared, int changed,
                   int stateChanged, int changedByFound, int changedUnjudged, List<String> readsOtherwise, boolean sourcesKnown,
                   int inBasket, int withoutPassages, int outside) {
        this.time = time;
        this.finished = finished;
        this.kept = kept;
        this.entries = Collections.unmodifiableList(new ArrayList<Entry>(entries));
        this.compared = compared;
        this.changed = changed;
        this.stateChanged = stateChanged;
        this.changedByFound = changedByFound;
        this.changedUnjudged = changedUnjudged;
        this.readsOtherwise = Collections.unmodifiableList(new ArrayList<String>(readsOtherwise));
        this.sourcesKnown = sourcesKnown;
        this.inBasket = inBasket;
        this.withoutPassages = withoutPassages;
        this.outside = outside;
    }

    /**
     * This block with the direction of the other questions that changed only their number of sources: how many have
     * more now, and those that have fewer (the closing run of 12.12.2026 said "15 nur die Zahl ihrer Quellen" where 12
     * had more and 3 fewer; research must never make an answer thinner, so a loss is named).
     */
    FollowUpEffect withSources(int gained, List<Moved> fewer) {
        this.gainedSources = gained;
        this.thinner = Collections.unmodifiableList(new ArrayList<Moved>(fewer));
        return this;
    }

    /**
     * This block with the number of source profiles the run took from the last one: then only the sources without a
     * kept profile were rated anew, and the block does not name a new rating of all sources as a cause.
     */
    FollowUpEffect withProfiles(int kept) {
        this.profilesKept = Math.max(0, kept);
        return this;
    }

    /** This block with the other questions whose state changed, the sources without a search, the kept verdicts. */
    FollowUpEffect with(List<Moved> changedState, int withoutSearch, int kept) {
        this.moved = Collections.unmodifiableList(new ArrayList<Moved>(changedState));
        this.inBasketWithoutSearch = withoutSearch;
        this.keptVerdicts = kept;
        return this;
    }

    /** The searched questions in the order of the record. */
    public List<Entry> getEntries() {
        return entries;
    }

    /** How many searched questions came to the change. */
    public int count(Change change) {
        int n = 0;
        for (Entry entry : entries) {
            if (entry.change == change) {
                n++;
            }
        }
        return n;
    }

    /** The other questions of the last run that this run asks again. */
    public int getCompared() {
        return compared;
    }

    /** Of those, the ones whose state or number of sources changed. */
    public int getChanged() {
        return changed;
    }

    /** Of those, the ones whose state changed. */
    public int getStateChanged() {
        return stateChanged;
    }

    /** How this run reads otherwise than the last one, in German; empty when alike or not known. */
    public List<String> getReadsOtherwise() {
        return readsOtherwise;
    }

    /**
     * The block for the chat or the report: a head line, one line per searched question (at most {@code limit}, the
     * rest counted), the other questions and the sources the searches found.
     */
    public String text(int limit) {
        StringBuilder text = new StringBuilder("Wirkung der Nachrecherche (");
        if (!finished) {
            text.append(count(entries.size(), "geplante Frage", "geplante Fragen"))
                    .append("; sie wurde angehalten, bevor alle Suchen liefen");
        } else {
            text.append(count(entries.size(), "gesuchte Frage", "gesuchte Fragen"));
            int noneRan = 0;
            for (Entry entry : entries) {
                if (entry.question.noneRan()) {
                    noneRan++;
                }
            }
            if (noneRan > 0) {
                text.append(", für ").append(noneRan).append(" davon lief keine Suche");
            }
        }
        text.append("): ");
        List<String> parts = new ArrayList<String>();
        for (Change change : new Change[]{Change.BEANTWORTET, Change.MEHR_QUELLEN, Change.UNVERAENDERT,
                Change.WENIGER, Change.ANDERS, Change.FEHLT}) {
            int n = count(change);
            if (n > 0) {
                parts.add(n + " " + LABELS.get(change));
            }
        }
        text.append(String.join(", ", parts));
        int byFound = 0;
        int unjudged = 0;
        boolean known = false;
        for (Entry entry : entries) {
            known |= entry.byFound >= 0;
            byFound += entry.byFound > 0 ? 1 : 0;
            unjudged += entry.now != null && entry.byFound < 0 ? 1 : 0;
        }
        if (known) {
            text.append("; Quellen der Nachrecherche bringen bei ").append(byFound == 0 ? "keiner gesuchten Frage"
                    : byFound + (byFound == 1 ? " gesuchten Frage" : " gesuchten Fragen"))
                    .append(" einen neuen direkten Beleg (einen Text, den keine andere Quelle des Korbs trägt)");
            if (unjudged > 0) {
                text.append("; ").append(unjudged).append(unjudged == 1 ? " gesuchte Frage ist"
                        : " gesuchte Fragen sind").append(" nicht vollständig geprüft");
            }
        }
        text.append('.');
        if (!readsOtherwise.isEmpty()) {
            text.append(" Dieser Lauf liest anders als der letzte (").append(String.join("; ", readsOtherwise))
                    .append("): ein Teil der Änderungen kann vom anderen Lesen kommen, nicht von der Nachrecherche.");
        }
        if (!kept) {
            text.append(" Die Gliederung wurde neu entworfen: verglichen wird, was mit gleichem Wortlaut wieder "
                    + "gefragt ist.");
        }
        int shown = 0;
        for (Entry entry : entries) {
            if (shown == limit) {
                text.append("\n- … und ").append(entries.size() - shown).append(" weitere in ").append("bericht.txt.");
                break;
            }
            text.append("\n- ").append(entry.label()).append(" „").append(entry.getText()).append("“: ")
                    .append(entry.describe()).append('.');
            shown++;
        }
        if (compared > 0) {
            int onlySources = changed - stateChanged;
            text.append("\nÜbrige Fragen: ").append(stateChanged).append(" von ").append(compared)
                    .append(stateChanged == 1 ? " hat" : " haben").append(" ihren Stand geändert, ")
                    .append(onlySources > 0 ? onlySources + " nur" : stateChanged > 0 ? "keine weitere" : "keine")
                    .append(" die Zahl ihrer Quellen");
            if (changed > 0) {
                text.append(" (");
                if (onlySources > 0) {
                    // "keine mehr" would read as "none any more": the numbers say it
                    text.append(gainedSources).append(" jetzt mit mehr, ").append(thinner.size())
                            .append(" mit weniger; ");
                }
                // with the profiles of the last run only sources without a kept profile were rated anew
                String rating = profilesKept > 0 ? "die Bewertung der Quellen ohne übernommenen Steckbrief"
                        : "die neue Bewertung der Quellen";
                text.append(keptVerdicts > 0 ? "die Belegprüfung hat " + count(keptVerdicts, "Urteil", "Urteile")
                        + " des letzten Laufs übernommen und nur Texte ohne Urteil neu gelesen; es wirken neue "
                        + "Quellen, " + rating
                        : "die Belegprüfung schwankt schon zwischen zwei Läufen auf demselben Korb; dazu wirken "
                        + "neue Quellen, " + rating)
                        .append(readsOtherwise.isEmpty() ? " und das neue Schreiben" : ", das neue Schreiben und "
                                + "das andere Lesen")
                        .append(" auf alle Fragen)");
            }
            if (changedByFound >= 0 && changed > changedUnjudged) {
                text.append("; Quellen der Nachrecherche bringen bei ").append(changedByFound == 0 ? "keiner"
                        : changedByFound).append(" der geänderten")
                        .append(" einen neuen direkten Beleg");
                if (changedUnjudged > 0) {
                    text.append(", ").append(changedUnjudged).append(changedUnjudged == 1 ? " ist" : " sind")
                            .append(" nicht vollständig geprüft");
                }
            }
            text.append('.');
            int named = 0;
            for (Moved question : moved) {
                if (named == limit) {
                    text.append("\n- … und ").append(moved.size() - named).append(" weitere mit neuem Stand in "
                            + "bericht.txt.");
                    break;
                }
                text.append("\n- ").append(question.describe()).append('.');
                named++;
            }
            named = 0;
            for (Moved question : thinner) {
                if (named == limit) {
                    text.append("\n- … und ").append(thinner.size() - named).append(" weitere mit weniger Quellen in "
                            + "bericht.txt.");
                    break;
                }
                text.append("\n- ").append(question.describe()).append('.');
                named++;
            }
        }
        if (sourcesKnown && inBasket + withoutPassages + outside > 0) {
            text.append("\nQuellen der Nachrecherche: ").append(inBasket).append(" im Korb dieses Laufs");
            if (inBasketWithoutSearch > 0) {
                text.append(" (").append(inBasketWithoutSearch).append(" davon von keiner ihrer Suchen gezählt, seit "
                        + "ihrem Beginn neu, etwa über einen Link gefunden)");
            }
            if (withoutPassages > 0) {
                text.append(", ").append(withoutPassages).append(" noch ohne Passagen (")
                        .append(withoutPassages == 1 ? "fehlt" : "fehlen")
                        .append(" in diesem Lauf; ").append(withoutPassages == 1 ? "sie wird" : "sie werden")
                        .append(" im Hintergrund zerlegt)");
            }
            if (outside > 0) {
                text.append(", ").append(outside).append(" nicht im Korb (ausgeschlossen oder nicht freigegeben)");
            }
            text.append('.');
        }
        return text.toString();
    }

    /** The block for {@code ergebnis.json}. */
    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("nachrecherche", time);
        json.addProperty("beendet", finished);
        json.addProperty("gliederungAusLetztemLauf", kept);
        JsonArray questions = new JsonArray();
        for (Entry entry : entries) {
            questions.add(entry.toJson());
        }
        json.add("fragen", questions);
        JsonObject counts = new JsonObject();
        for (Change change : Change.values()) {
            counts.addProperty(change.name(), count(change));
        }
        json.add("aenderungen", counts);
        json.addProperty("uebrigeVerglichen", compared);
        json.addProperty("uebrigeGeaendert", changed);
        json.addProperty("uebrigeStandGeaendert", stateChanged);
        JsonArray changedState = new JsonArray();
        for (Moved question : moved) {
            changedState.add(question.toJson());
        }
        json.add("uebrigeMitNeuemStand", changedState);
        json.addProperty("uebrigeMitMehrQuellen", gainedSources);
        json.addProperty("uebrigeMitWenigerQuellen", thinner.size());
        JsonArray fewer = new JsonArray();
        for (Moved question : thinner) {
            fewer.add(question.toJson());
        }
        json.add("uebrigeMitWenigerQuellenListe", fewer);
        json.addProperty("urteileAusLetztemLauf", keptVerdicts);
        json.addProperty("steckbriefeAusLetztemLauf", profilesKept);
        if (changedByFound >= 0) {
            json.addProperty("uebrigeGeaendertMitQuellenDerNachrecherche", changedByFound);
            if (changedUnjudged > 0) {
                json.addProperty("uebrigeGeaendertNichtVollstaendigGeprueft", changedUnjudged);
            }
        }
        JsonArray otherwise = new JsonArray();
        for (String difference : readsOtherwise) {
            otherwise.add(difference);
        }
        json.add("liestAnders", otherwise);
        if (sourcesKnown) {
            JsonObject sources = new JsonObject();
            sources.addProperty("imKorb", inBasket);
            sources.addProperty("imKorbOhneEigeneSuche", inBasketWithoutSearch);
            sources.addProperty("ohnePassagen", withoutPassages);
            sources.addProperty("nichtImKorb", outside);
            json.add("quellen", sources);
        }
        return json;
    }

    private static final Map<Change, String> LABELS = new LinkedHashMap<Change, String>();

    static {
        LABELS.put(Change.BEANTWORTET, "jetzt beantwortet");
        LABELS.put(Change.MEHR_QUELLEN, "jetzt aus mehreren Quellen");
        LABELS.put(Change.UNVERAENDERT, "unverändert");
        LABELS.put(Change.WENIGER, "nicht mehr beantwortet");
        LABELS.put(Change.ANDERS, "anders verändert");
        LABELS.put(Change.FEHLT, "nicht mehr gefragt");
    }

    // ------------------------------------------------------------------------------------------- reading

    /**
     * The state the last run and its follow-up research left in the book run folder.
     *
     * @return {@code null} when there is nothing to compare: no finished run, no record of a follow-up research,
     * one planned for an earlier result, one given up, or one without a search; a follow-up research stopped before
     * its searches ended is read, marked as not finished
     * @throws IOException when the result or the record cannot be read
     */
    /**
     * Whether the run's result in {@code folder} is still the one the follow-up research was planned for (its mark
     * {@link FollowUpSearches.Recorded#getBasis()}): only then does the next book run compare against it and count
     * the research's sources as its own.
     */
    public static boolean plannedForTheResult(File folder, FollowUpSearches.Recorded record) {
        File result = new File(folder, OpenQuestions.FILE);
        return record != null && result.isFile()
                && record.getBasis().equals(result.lastModified() + ":" + result.length());
    }

    public static Before read(File folder) throws IOException {
        File result = new File(folder, OpenQuestions.FILE);
        FollowUpSearches.Recorded record = FollowUpSearches.Recorded.read(new File(folder, FollowUpSearches.RECORD));
        if (!result.isFile() || record == null) {
            return null;
        }
        // the mark of the result the research was planned for: a newer run (or none) since then, nothing to compare
        if (!plannedForTheResult(folder, record) || !record.getAborted().isEmpty()) {
            return null;
        }
        JsonObject last = json(result);
        List<Line> earlier = lines(last);
        Map<String, Line> byId = new HashMap<String, Line>();
        Map<String, Line> byWording = new HashMap<String, Line>();
        for (Line line : earlier) {
            byId.putIfAbsent(line.id, line);
            if (!line.wording.isEmpty()) {
                byWording.putIfAbsent(line.wording, line);
            }
        }
        Map<String, Searched> searched = new LinkedHashMap<String, Searched>();
        Set<String> sources = new LinkedHashSet<String>();
        boolean idsKnown = false;
        for (FollowUpSearches.RecordedSearch search : record.getSearches()) {
            Line line = new Line(search.getQuestionId(), search.getQuestionText(), "", 0, 0);
            if (line.wording.isEmpty()) {
                continue;
            }
            Searched question = searched.get(line.wording);
            if (question == null) {
                OpenQuestions.Kind kind = kind(search.getKind());
                Line before = byId.get(line.id);
                if (before == null || !before.wording.equals(line.wording)) {
                    before = byWording.get(line.wording);
                }
                if (before == null) {
                    // not in the result it was planned for: what the record knows of it
                    before = new Line(line.id, line.text, kind == OpenQuestions.Kind.EINE_QUELLE ? "BEANTWORTET"
                            : "NACHRECHERCHE", kind == OpenQuestions.Kind.EINE_QUELLE ? 1 : 0,
                            kind == OpenQuestions.Kind.EINE_QUELLE ? 1 : 0);
                }
                question = new Searched(before, kind);
                searched.put(line.wording, question);
            }
            question.add(search);
            if (search.getSourceIds() != null) {
                idsKnown = true;
                sources.addAll(search.getSourceIds());
            }
        }
        if (searched.isEmpty()) {
            return null;
        }
        if (idsKnown && record.getFurtherSources() != null) {
            sources.addAll(record.getFurtherSources()); // found over a link: no search of it counted them
        }
        return new Before(record.getTime(), record.isFinished(), new ArrayList<Searched>(searched.values()),
                earlier, idsKnown ? sources : null, ReadingRule.ofResult(last))
                .withSourcesBefore(record.getSourcesBefore()).withNewSources(record.getNewSources());
    }

    private static OpenQuestions.Kind kind(String name) {
        return OpenQuestions.Kind.EINE_QUELLE.name().equalsIgnoreCase(name == null ? "" : name.trim())
                ? OpenQuestions.Kind.EINE_QUELLE : OpenQuestions.Kind.OHNE_BELEG;
    }

    /** A result as a JSON object. */
    private static JsonObject json(File result) throws IOException {
        try {
            JsonElement parsed = JsonParser.parseString(new String(Files.readAllBytes(result.toPath()),
                    StandardCharsets.UTF_8));
            if (parsed == null || !parsed.isJsonObject()) {
                throw new IOException(result + " holds no JSON object");
            }
            return parsed.getAsJsonObject();
        } catch (JsonSyntaxException | IllegalStateException broken) {
            throw new IOException(result + " is no valid JSON: " + broken.getMessage(), broken);
        }
    }

    /** The question lines of a result. */
    private static List<Line> lines(JsonObject json) {
        List<Line> out = new ArrayList<Line>();
        JsonElement lines = json.get("fragen");
        if (lines == null || !lines.isJsonArray()) {
            return out;
        }
        for (JsonElement element : lines.getAsJsonArray()) {
            if (element == null || !element.isJsonObject()) {
                continue;
            }
            JsonObject line = element.getAsJsonObject();
            out.add(new Line(string(line, "id"), string(line, "frage"), string(line, "stand"),
                    number(line, "belegt"), number(line, "belegtQuellen"),
                    line.has("gelesenePassagen") ? number(line, "gelesenePassagen") : -1));
        }
        return out;
    }

    private static String string(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString();
    }

    private static int number(JsonObject json, String key) {
        JsonElement value = json.get(key);
        if (value == null || !value.isJsonPrimitive()) {
            return 0;
        }
        try {
            return value.getAsInt();
        } catch (NumberFormatException notANumber) {
            return 0;
        }
    }

    private static String count(int n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }
}
