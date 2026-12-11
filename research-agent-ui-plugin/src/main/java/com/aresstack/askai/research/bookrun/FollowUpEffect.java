package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.basket.SourceBasket;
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
 * questions changed their state or their number of sources: new sources reach every question's nearest passages,
 * the sources are rated again and the book is written again, so a change of a searched question is read against
 * that figure. And it says which of the sources the searches found reached this run's basket: a source the user
 * left out, or one not yet split into passages, cannot change a question.</p>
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

        Line(String id, String text, String state, int direct, int directSources) {
            this.id = id == null ? "" : id.trim();
            this.text = text == null ? "" : text.replaceAll("\\s+", " ").trim();
            this.wording = OpenQuestions.wording(this.text);
            this.state = state == null ? "" : state.trim();
            this.direct = Math.max(0, direct);
            this.directSources = Math.max(0, directSources);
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

        Searched(Line before, OpenQuestions.Kind kind) {
            this.before = before;
            this.kind = kind;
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

        /**
         * @param finished whether the follow-up research ended; {@code false} when the user stopped it before
         */
        Before(String time, boolean finished, List<Searched> searched, List<Line> earlier, Set<String> sources) {
            this.time = time == null ? "" : time;
            this.finished = finished;
            this.searched = Collections.unmodifiableList(new ArrayList<Searched>(searched));
            this.earlier = Collections.unmodifiableList(new ArrayList<Line>(earlier));
            this.sources = sources == null ? null : Collections.unmodifiableSet(new LinkedHashSet<String>(sources));
        }

        /** How many questions the follow-up research searched for. */
        public int size() {
            return searched.size();
        }

        /** What this run made of them, on its basket. */
        public FollowUpEffect after(List<BookRun.QuestionLine> lines, boolean kept, WorkspaceBasket basket) {
            Set<String> basketIds = new LinkedHashSet<String>();
            for (SourceBasket.SourceRef ref : basket.getBasket().getSources()) {
                basketIds.add(ref.getSourceId());
            }
            Set<String> notSplit = new LinkedHashSet<String>();
            for (SourceBasket.SourceRef ref : basket.getSourcesWithoutPassages()) {
                notSplit.add(ref.getSourceId());
            }
            return after(lines, kept, basketIds, notSplit);
        }

        /**
         * What this run made of them.
         *
         * @param basketIds the sources of the run's basket
         * @param notSplit  the sources that count but have no passages yet
         */
        FollowUpEffect after(List<BookRun.QuestionLine> lines, boolean kept, Set<String> basketIds,
                             Set<String> notSplit) {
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
                entries.add(new Entry(question, now));
            }
            int compared = 0;
            int changed = 0;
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
                if (!now.getState().name().equalsIgnoreCase(line.state) || sourcesNow != sourcesBefore) {
                    changed++;
                }
            }
            int inBasket = 0;
            int withoutPassages = 0;
            int outside = 0;
            if (sources != null) {
                for (String id : sources) {
                    if (basketIds.contains(id)) {
                        inBasket++;
                    } else if (notSplit.contains(id)) {
                        withoutPassages++;
                    } else {
                        outside++;
                    }
                }
            }
            return new FollowUpEffect(time, finished, kept, entries, compared, changed, sources != null, inBasket,
                    withoutPassages, outside);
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

    /** One searched question, before and now. Immutable. */
    public static final class Entry {
        private final Searched question;
        private final BookRun.QuestionLine now;
        private final Change change;

        Entry(Searched question, BookRun.QuestionLine now) {
            this.question = question;
            this.now = now;
            this.change = change(question, now);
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
            json.add("vorher", before);
            if (now != null) {
                JsonObject after = new JsonObject();
                after.addProperty("stand", now.getState().name());
                after.addProperty("belegt", now.getDirect());
                after.addProperty("belegtQuellen", now.getDirect() == 0 ? 0 : now.getDirectSources());
                json.add("jetzt", after);
            }
            json.addProperty("aenderung", change.name());
            json.addProperty("suchen", question.searches);
            json.addProperty("nichtGelaufen", question.held);
            json.addProperty("uebersprungen", question.skipped);
            if (question.found() >= 0) {
                json.addProperty("neueQuellen", question.found());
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
    private final boolean sourcesKnown;
    private final int inBasket;
    private final int withoutPassages;
    private final int outside;

    FollowUpEffect(String time, boolean finished, boolean kept, List<Entry> entries, int compared, int changed,
                   boolean sourcesKnown, int inBasket, int withoutPassages, int outside) {
        this.time = time;
        this.finished = finished;
        this.kept = kept;
        this.entries = Collections.unmodifiableList(new ArrayList<Entry>(entries));
        this.compared = compared;
        this.changed = changed;
        this.sourcesKnown = sourcesKnown;
        this.inBasket = inBasket;
        this.withoutPassages = withoutPassages;
        this.outside = outside;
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
        text.append(String.join(", ", parts)).append('.');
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
            text.append("\nÜbrige Fragen: ").append(changed).append(" von ").append(compared)
                    .append(" haben Stand oder Zahl der Quellen geändert (neue Quellen, neue Bewertung der Quellen "
                            + "und das neue Schreiben wirken auf alle Fragen).");
        }
        if (sourcesKnown && inBasket + withoutPassages + outside > 0) {
            text.append("\nQuellen der Nachrecherche: ").append(inBasket).append(" im Korb dieses Laufs");
            if (withoutPassages > 0) {
                text.append(", ").append(withoutPassages).append(" noch ohne Passagen (")
                        .append(withoutPassages == 1 ? "fehlt" : "fehlen")
                        .append(" in diesem Lauf; sie werden im Hintergrund zerlegt)");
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
        if (sourcesKnown) {
            JsonObject sources = new JsonObject();
            sources.addProperty("imKorb", inBasket);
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
    public static Before read(File folder) throws IOException {
        File result = new File(folder, OpenQuestions.FILE);
        FollowUpSearches.Recorded record = FollowUpSearches.Recorded.read(new File(folder, FollowUpSearches.RECORD));
        if (!result.isFile() || record == null) {
            return null;
        }
        // the mark of the result the research was planned for: a newer run (or none) since then, nothing to compare
        if (!record.getBasis().equals(result.lastModified() + ":" + result.length())
                || !record.getAborted().isEmpty()) {
            return null;
        }
        List<Line> earlier = lines(result);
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
        return new Before(record.getTime(), record.isFinished(), new ArrayList<Searched>(searched.values()),
                earlier, idsKnown ? sources : null);
    }

    private static OpenQuestions.Kind kind(String name) {
        return OpenQuestions.Kind.EINE_QUELLE.name().equalsIgnoreCase(name == null ? "" : name.trim())
                ? OpenQuestions.Kind.EINE_QUELLE : OpenQuestions.Kind.OHNE_BELEG;
    }

    /** The question lines of a result. */
    private static List<Line> lines(File result) throws IOException {
        JsonObject json;
        try {
            JsonElement parsed = JsonParser.parseString(new String(Files.readAllBytes(result.toPath()),
                    StandardCharsets.UTF_8));
            if (parsed == null || !parsed.isJsonObject()) {
                throw new IOException(result + " holds no JSON object");
            }
            json = parsed.getAsJsonObject();
        } catch (JsonSyntaxException | IllegalStateException broken) {
            throw new IOException(result + " is no valid JSON: " + broken.getMessage(), broken);
        }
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
                    number(line, "belegt"), number(line, "belegtQuellen")));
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
