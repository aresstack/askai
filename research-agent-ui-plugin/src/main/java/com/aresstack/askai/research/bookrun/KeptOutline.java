package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The outline and the questions of a finished book run, kept for the next run of the same mission (the live run of
 * 11.12.2026: every run drafted a new outline with new questions, 33 in the first book, 40 others in the second, so a
 * question a follow-up research searched sources for did not exist in the next book, and the user got a different
 * book each time). A run led by the mission whose mission, Weidezaun, language, length, model and outline request are
 * unchanged since the last finished run takes that run's chapters, sections and questions with their ids and their
 * verdicts against the fence instead of drafting them; the evidence check then reads every question again on the
 * basket as it is now.
 *
 * <p>Stored in the run's {@code ergebnis.json} as {@code gliederung}: the fingerprint of mission and fence
 * ({@link com.aresstack.askai.research.domain.scope.ResearchFence#basis()}), the language, the number of sections the
 * length asked for, the model that drafted it (the name its chat gives and the opaque identity of the model the
 * platform binds to its slot), the fingerprint of the outline request
 * ({@link StockQuestions#outlineRequest}: its rules change with a new version of the program), the title, and per
 * chapter and section its id, title and questions (id, wording, verdict, reason). Immutable.</p>
 */
public final class KeptOutline {

    /** The key of the block in {@code ergebnis.json}. */
    public static final String KEY = "gliederung";
    /** The result of a finished run in its folder, which holds the block. */
    static final String FILE = "ergebnis.json";

    /** One question of a section, with its verdict against mission and fence. Immutable. */
    public static final class KeptQuestion {
        private final String id;
        private final String text;
        private final StockQuestions.Relation relation;
        private final String reason;

        KeptQuestion(String id, String text, StockQuestions.Relation relation, String reason) {
            this.id = id;
            this.text = text;
            this.relation = relation;
            this.reason = reason == null ? "" : reason;
        }

        public String getId() {
            return id;
        }

        public String getText() {
            return text;
        }

        public StockQuestions.Relation getRelation() {
            return relation;
        }

        public String getReason() {
            return reason;
        }
    }

    /** One section of the outline under its chapter. Immutable. */
    public static final class KeptSection {
        private final String id;
        private final String title;
        private final String chapterId;
        private final String chapterTitle;
        private final List<KeptQuestion> questions;

        KeptSection(String id, String title, String chapterId, String chapterTitle, List<KeptQuestion> questions) {
            this.id = id;
            this.title = title;
            this.chapterId = chapterId;
            this.chapterTitle = chapterTitle;
            this.questions = Collections.unmodifiableList(new ArrayList<KeptQuestion>(questions));
        }

        public String getId() {
            return id;
        }

        public String getTitle() {
            return title;
        }

        public String getChapterId() {
            return chapterId;
        }

        public String getChapterTitle() {
            return chapterTitle;
        }

        public List<KeptQuestion> getQuestions() {
            return questions;
        }
    }

    private final String basis;
    private final String language;
    private final int sections;
    private final String model;
    private final String boundModel;
    private final String request;
    private final String title;
    private final List<KeptSection> outline;

    KeptOutline(String basis, String language, int sections, String model, String boundModel, String request,
                String title, List<KeptSection> outline) {
        this.basis = basis == null ? "" : basis;
        this.language = language(language);
        this.sections = sections;
        this.model = model == null ? "" : model.trim();
        this.boundModel = boundModel == null ? "" : boundModel.trim();
        this.request = request == null ? "" : request;
        this.title = title == null ? "" : title;
        this.outline = Collections.unmodifiableList(new ArrayList<KeptSection>(outline));
    }

    /**
     * The fingerprint of the outline request of a run ({@link StockQuestions#outlineRequest}): SHA-256 of system
     * text, prompt and schema, hex.
     */
    static String request(ResearchFence fence, String language, int sections) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(StockQuestions.outlineRequest(fence, language,
                    sections).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is part of every Java platform", impossible);
        }
    }

    /**
     * The outline of a run led by the mission, to keep: its sections as the opening made them and every question
     * with its verdict, in the order of the opening.
     *
     * @param sections the number of sections the length asked the outline for ({@link BookRun#outlineSections})
     * @param model      the name of the model that drafts the outline
     * @param boundModel the identity of the model the platform binds to its slot ({@link BookRunJob.Models}),
     *                   {@code ""} when the host cannot tell
     * @return {@code null} for a run not led by the mission (its groups come from the basket, not the mission) or
     * without a question
     */
    static KeptOutline of(BookRun.Opening opening, String language, int sections, String model,
                          String boundModel) {
        if (opening == null || opening.getQuestions().isEmpty()) {
            return null;
        }
        Map<String, List<KeptQuestion>> byGroup = new LinkedHashMap<String, List<KeptQuestion>>();
        for (BookRun.Group group : opening.getGroups()) {
            if (group.getChapterId().isEmpty()) {
                return null; // a group of the clustering: the run was led by the basket
            }
            byGroup.put(group.getId(), new ArrayList<KeptQuestion>());
        }
        for (BookRun.Question question : opening.getQuestions()) {
            List<KeptQuestion> list = byGroup.get(question.getGroupId());
            if (list == null) {
                return null;
            }
            list.add(new KeptQuestion(question.getId(), question.getText(), question.getVerdict().getRelation(),
                    question.getVerdict().getReason()));
        }
        List<KeptSection> out = new ArrayList<KeptSection>();
        for (BookRun.Group group : opening.getGroups()) {
            out.add(new KeptSection(group.getId(), group.getTitle(), group.getChapterId(), group.getChapterTitle(),
                    byGroup.get(group.getId())));
        }
        return new KeptOutline(opening.getFence().basis(), language, sections, model, boundModel,
                request(opening.getFence(), language, sections), opening.getTitle(), out);
    }

    /** The fingerprint of mission and fence the outline was drafted from. */
    public String getBasis() {
        return basis;
    }

    public String getLanguage() {
        return language;
    }

    /** The number of sections the length of the book asked the outline for. */
    public int getSections() {
        return sections;
    }

    /** The name of the model that drafted the outline. */
    public String getModel() {
        return model;
    }

    /**
     * The opaque identity of the model the platform bound to the slot that drafted the outline; {@code ""} when the
     * host could not tell or the outline was kept by an older version of the program.
     */
    public String getBoundModel() {
        return boundModel;
    }

    /** The fingerprint of the outline request ({@link #request}). */
    public String getRequest() {
        return request;
    }

    /** The title of the book the outline gave; {@code ""} when it gave none. */
    public String getTitle() {
        return title;
    }

    /** The sections in the order of the book, each under its chapter. */
    public List<KeptSection> getOutline() {
        return outline;
    }

    /** All questions in the order of the book. */
    public int questionCount() {
        int n = 0;
        for (KeptSection section : outline) {
            n += section.questions.size();
        }
        return n;
    }

    /**
     * Why this outline does not fit a run, in German, or {@code ""} when it does: the mission or the fence, the
     * language, the length of the book, the model or the outline request changed since it was drafted.
     *
     * <p>The model counts as changed when its name changed, or when both runs know the identity of the model bound
     * to its slot and it differs: in the app the name is the slot's ({@code "slot …"}), the same in every run, and
     * only the identity tells another model in the slot. An outline kept without the identity (an older version of
     * the program) or a run whose host cannot tell it compares the name alone.</p>
     *
     * @param basis      the fingerprint of the run's mission and fence
     * @param language   the run's language
     * @param sections   the number of sections the run's length asks the outline for
     * @param model      the name of the model that would draft the run's outline
     * @param boundModel the identity of the model bound to its slot; {@code ""} when the host cannot tell
     * @param request    the fingerprint of the run's outline request ({@link #request})
     */
    public String whyNot(String basis, String language, int sections, String model, String boundModel,
                         String request) {
        if (!this.basis.equals(basis == null ? "" : basis)) {
            return "Auftrag oder Weidezaun haben sich seit dem letzten Buchlauf geändert.";
        }
        if (!this.language.equals(language(language))) {
            return "Die Sprache hat sich seit dem letzten Buchlauf geändert.";
        }
        if (this.sections != sections) {
            return "Der Umfang des Buchs hat sich seit dem letzten Buchlauf geändert.";
        }
        String bound = boundModel == null ? "" : boundModel.trim();
        if (!this.model.equals(model == null ? "" : model.trim())
                || !this.boundModel.isEmpty() && !bound.isEmpty() && !this.boundModel.equals(bound)) {
            return "Das Modell für Gliederung und Fragen hat sich seit dem letzten Buchlauf geändert.";
        }
        if (!this.request.equals(request == null ? "" : request)) {
            return "Die Vorgaben für Gliederung und Fragen haben sich mit einer neuen Programmversion geändert.";
        }
        return "";
    }

    private static String language(String language) {
        return language == null ? "" : language.trim().toLowerCase(Locale.ROOT);
    }

    /** The block for {@code ergebnis.json}. */
    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("basis", basis);
        json.addProperty("sprache", language);
        json.addProperty("abschnitteGewuenscht", sections);
        json.addProperty("modell", model);
        json.addProperty("modellKennung", boundModel);
        json.addProperty("anfrage", request);
        json.addProperty("titel", title);
        JsonArray chapters = new JsonArray();
        JsonObject chapter = null;
        for (KeptSection section : outline) {
            if (chapter == null || !chapter.get("id").getAsString().equals(section.chapterId)) {
                chapter = new JsonObject();
                chapter.addProperty("id", section.chapterId);
                chapter.addProperty("titel", section.chapterTitle);
                chapter.add("abschnitte", new JsonArray());
                chapters.add(chapter);
            }
            JsonObject s = new JsonObject();
            s.addProperty("id", section.id);
            s.addProperty("titel", section.title);
            JsonArray questions = new JsonArray();
            for (KeptQuestion question : section.questions) {
                JsonObject q = new JsonObject();
                q.addProperty("id", question.id);
                q.addProperty("frage", question.text);
                q.addProperty("weidezaun", question.relation.name());
                q.addProperty("grund", question.reason);
                questions.add(q);
            }
            s.add("fragen", questions);
            chapter.getAsJsonArray("abschnitte").add(s);
        }
        json.add("kapitel", chapters);
        return json;
    }

    /**
     * The outline a block of {@code ergebnis.json} holds.
     *
     * @return {@code null} when the block is missing or not whole: a section without id or title, a question without
     * id or wording, an id twice, or no question at all
     */
    static KeptOutline fromJson(JsonElement element) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        JsonObject json = element.getAsJsonObject();
        JsonElement chapters = json.get("kapitel");
        if (chapters == null || !chapters.isJsonArray()) {
            return null;
        }
        Set<String> ids = new HashSet<String>();
        List<KeptSection> outline = new ArrayList<KeptSection>();
        for (JsonElement c : chapters.getAsJsonArray()) {
            if (!c.isJsonObject()) {
                return null;
            }
            JsonObject chapter = c.getAsJsonObject();
            String chapterId = string(chapter, "id");
            JsonElement sections = chapter.get("abschnitte");
            if (chapterId.isEmpty() || sections == null || !sections.isJsonArray() || !ids.add(chapterId)) {
                return null;
            }
            for (JsonElement s : sections.getAsJsonArray()) {
                if (!s.isJsonObject()) {
                    return null;
                }
                JsonObject section = s.getAsJsonObject();
                String id = string(section, "id");
                String title = string(section, "titel");
                JsonElement questions = section.get("fragen");
                if (id.isEmpty() || title.isEmpty() || questions == null || !questions.isJsonArray()
                        || !ids.add(id)) {
                    return null;
                }
                List<KeptQuestion> list = new ArrayList<KeptQuestion>();
                for (JsonElement q : questions.getAsJsonArray()) {
                    if (!q.isJsonObject()) {
                        return null;
                    }
                    JsonObject question = q.getAsJsonObject();
                    String questionId = string(question, "id");
                    String text = string(question, "frage");
                    if (questionId.isEmpty() || text.isEmpty() || !ids.add(questionId)) {
                        return null;
                    }
                    list.add(new KeptQuestion(questionId, text, relation(string(question, "weidezaun")),
                            string(question, "grund")));
                }
                outline.add(new KeptSection(id, title, chapterId, string(chapter, "titel"), list));
            }
        }
        KeptOutline kept = new KeptOutline(string(json, "basis"), string(json, "sprache"),
                number(json, "abschnitteGewuenscht"), string(json, "modell"), string(json, "modellKennung"),
                string(json, "anfrage"), string(json, "titel"), outline);
        return kept.questionCount() == 0 || kept.basis.isEmpty() ? null : kept;
    }

    /**
     * The outline of the last finished run in a book run folder.
     *
     * @return {@code null} when no run finished there or its result keeps no outline (a run before outlines were
     * kept, or one not led by the mission)
     * @throws IOException when the result cannot be read or is no JSON object
     */
    public static KeptOutline read(File folder) throws IOException {
        File file = new File(folder, FILE);
        if (!file.isFile()) {
            return null;
        }
        try {
            JsonElement parsed = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8));
            if (parsed == null || !parsed.isJsonObject()) {
                throw new IOException(file + " holds no JSON object");
            }
            return fromJson(parsed.getAsJsonObject().get(KEY));
        } catch (JsonSyntaxException | IllegalStateException broken) {
            throw new IOException(file + " is no valid JSON: " + broken.getMessage(), broken);
        }
    }

    /** A stored verdict; one that cannot be read counts as not checked, so the run checks it again. */
    private static StockQuestions.Relation relation(String name) {
        try {
            return StockQuestions.Relation.valueOf(name.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            return StockQuestions.Relation.UNGEPRUEFT;
        }
    }

    private static String string(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString().trim();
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
}
