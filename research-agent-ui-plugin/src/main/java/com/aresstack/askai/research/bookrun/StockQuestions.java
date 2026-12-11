package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * The questions of a book from two sides (Phase 4, Angelo 27.11.2026): the questions the mission itself demands
 * (Pflichtfragen), and per group of the clustering of the basket the questions of fact its passages answer
 * (Befundfragen); then every question checked against the mission and its Weidezaun. A demanded question the basket
 * does not answer stays visible, so a part of the mission missing from the basket is not lost. Only mission and fence
 * are the measure; the concept (the mind map) is not asked and not shown.
 * <ul>
 * <li>{@link #draftMission}: one call with the fence alone, the questions the book must answer by its mission.</li>
 * <li>{@link #draft}: one call per group with the fence and the group's passages (heading path and text); a group
 * larger than one context is asked in parts, the questions of the parts are joined. The model names the group and
 * gives as many questions as the passages answer, none of the book's structure and none of opinion.</li>
 * <li>{@link #check}: all questions in bundles that fit the context, {@link Options#getParallel()} bundles at a time,
 * each question with INNEN, AUSSEN or UNKLAR and a reason.
 * A question the answer misses is asked once more; a question still without a verdict stays in the book's question
 * list as not checked (nothing is dropped by a failure).</li>
 * </ul>
 * Every size is a setting of the context window; there is no fixed number of questions, groups or calls.
 */
public final class StockQuestions {

    /** A passage of a group as the model reads it. */
    public static final class Passage {
        private final String passageId;
        private final String heading;
        private final String text;

        public Passage(String passageId, String heading, String text) {
            this.passageId = passageId;
            this.heading = heading == null ? "" : heading.trim();
            this.text = text == null ? "" : text.trim();
        }

        public String getPassageId() {
            return passageId;
        }
    }

    /** What the drafting of one group gave: its name and its questions. */
    public static final class Drafted {
        private final String groupId;
        private final String title;
        private final List<String> questions;
        private final String problem;

        Drafted(String groupId, String title, List<String> questions, String problem) {
            this.groupId = groupId;
            this.title = title;
            this.questions = Collections.unmodifiableList(new ArrayList<String>(questions));
            this.problem = problem;
        }

        public String getGroupId() {
            return groupId;
        }

        /** The name of the group as the model gave it; {@code ""} when no call succeeded. */
        public String getTitle() {
            return title;
        }

        public List<String> getQuestions() {
            return questions;
        }

        /** Why a part of the group got no questions; {@code ""} when every call succeeded. */
        public String getProblem() {
            return problem;
        }
    }

    /** A section of the outline the mission gives: its title and the questions it answers. */
    public static final class OutlineSection {
        private final String title;
        private final List<String> questions;

        OutlineSection(String title, List<String> questions) {
            this.title = title;
            this.questions = Collections.unmodifiableList(new ArrayList<String>(questions));
        }

        public String getTitle() {
            return title;
        }

        public List<String> getQuestions() {
            return questions;
        }
    }

    /** A chapter of the outline the mission gives. */
    public static final class OutlineChapter {
        private final String title;
        private final List<OutlineSection> sections;

        OutlineChapter(String title, List<OutlineSection> sections) {
            this.title = title;
            this.sections = Collections.unmodifiableList(new ArrayList<OutlineSection>(sections));
        }

        public String getTitle() {
            return title;
        }

        public List<OutlineSection> getSections() {
            return sections;
        }
    }

    /** The outline drafted from mission and fence alone: chapters, sections and the questions of each section. */
    public static final class Outline {
        private final String title;
        private final List<OutlineChapter> chapters;
        private final String problem;

        Outline(String title, List<OutlineChapter> chapters, String problem) {
            this.title = title;
            this.chapters = Collections.unmodifiableList(new ArrayList<OutlineChapter>(chapters));
            this.problem = problem;
        }

        /** The title of the book as the model gave it; {@code ""} when no call succeeded. */
        public String getTitle() {
            return title;
        }

        public List<OutlineChapter> getChapters() {
            return chapters;
        }

        /** Why there is no outline; {@code ""} when the drafting succeeded. */
        public String getProblem() {
            return problem;
        }

        public int sectionCount() {
            int n = 0;
            for (OutlineChapter chapter : chapters) {
                n += chapter.sections.size();
            }
            return n;
        }

        public int questionCount() {
            int n = 0;
            for (OutlineChapter chapter : chapters) {
                for (OutlineSection section : chapter.sections) {
                    n += section.questions.size();
                }
            }
            return n;
        }
    }

    /** A question's relation to the mission and its fence. */
    public enum Relation { INNEN, AUSSEN, UNKLAR, UNGEPRUEFT }

    /** The verdict on one question. */
    public static final class Verdict {
        private final Relation relation;
        private final String reason;

        Verdict(Relation relation, String reason) {
            this.relation = relation;
            this.reason = reason;
        }

        public Relation getRelation() {
            return relation;
        }

        public String getReason() {
            return reason;
        }
    }

    /** Sizes from the context window; immutable. Every value is a setting, none a limit of the method. */
    public static final class Options {
        public static final int DEFAULT_PARALLEL = 1;
        public static final int DEFAULT_CONTEXT_TOKENS = 8192;
        public static final double DEFAULT_CHARS_PER_TOKEN = 3.0;
        public static final int DEFAULT_PASSAGE_CHARS = 1500;
        public static final int DEFAULT_DRAFT_ANSWER_TOKENS = 1500;
        public static final int DEFAULT_CHECK_ANSWER_TOKENS_PER_QUESTION = 120;

        private final int parallel;
        private final int contextTokens;
        private final double charsPerToken;
        private final int passageChars;
        private final int draftAnswerTokens;
        private final int checkAnswerTokensPerQuestion;

        public Options(int parallel, int contextTokens, double charsPerToken, int passageChars,
                       int draftAnswerTokens, int checkAnswerTokensPerQuestion) {
            if (parallel < 1 || contextTokens < 1024 || charsPerToken <= 0 || passageChars < 100
                    || draftAnswerTokens < 100 || checkAnswerTokensPerQuestion < 30) {
                throw new IllegalArgumentException("parallel >= 1, contextTokens >= 1024, charsPerToken > 0, "
                        + "passageChars >= 100, draftAnswerTokens >= 100, checkAnswerTokensPerQuestion >= 30 expected");
            }
            this.parallel = parallel;
            this.contextTokens = contextTokens;
            this.charsPerToken = charsPerToken;
            this.passageChars = passageChars;
            this.draftAnswerTokens = draftAnswerTokens;
            this.checkAnswerTokensPerQuestion = checkAnswerTokensPerQuestion;
        }

        public static Options defaults() {
            return new Options(DEFAULT_PARALLEL, DEFAULT_CONTEXT_TOKENS, DEFAULT_CHARS_PER_TOKEN,
                    DEFAULT_PASSAGE_CHARS, DEFAULT_DRAFT_ANSWER_TOKENS, DEFAULT_CHECK_ANSWER_TOKENS_PER_QUESTION);
        }

        public Options withParallel(int value) {
            return new Options(value, contextTokens, charsPerToken, passageChars, draftAnswerTokens,
                    checkAnswerTokensPerQuestion);
        }

        public Options withContextTokens(int value) {
            return new Options(parallel, value, charsPerToken, passageChars, draftAnswerTokens,
                    checkAnswerTokensPerQuestion);
        }

        public int getParallel() {
            return parallel;
        }

        public int getContextTokens() {
            return contextTokens;
        }
    }

    static final double TEMPERATURE = 0.0;
    static final int ATTEMPTS = 2;
    private static final int MISSION_CHARS = 2000;
    private static final int REASON_CHARS = 300;
    /** Tokens of the fixed parts of a prompt besides the fence and the material (instructions). */
    private static final int FIXED_PROMPT_TOKENS = 600;

    static final String DRAFT_SYSTEM_DE = "Du erschließt einen Wissensbestand für ein Sachbuch: Du liest eine Gruppe "
            + "von Passagen und sagst, welche Sachfragen des Buchauftrags sie beantworten. Du erfindest nichts. "
            + "Antworte nur mit JSON.";
    static final String DRAFT_SYSTEM_EN = "You open up a stock of knowledge for a non-fiction book: you read a group "
            + "of passages and say which questions of fact of the book's mission they answer. You invent nothing. "
            + "Answer only with JSON.";
    static final String MISSION_SYSTEM_DE = "Du planst ein Sachbuch: Du sagst, welche Sachfragen das Buch nach seinem "
            + "Auftrag beantworten muss. Antworte nur mit JSON.";
    static final String MISSION_SYSTEM_EN = "You plan a non-fiction book: you say which questions of fact the book must "
            + "answer by its mission. Answer only with JSON.";
    static final String OUTLINE_SYSTEM_DE = "Du planst ein Sachbuch: Aus dem Buchauftrag entwirfst du die "
            + "Gliederung, mit Kapiteln, Abschnitten und den Sachfragen, die jeder Abschnitt beantwortet. Antworte nur "
            + "mit JSON.";
    static final String OUTLINE_SYSTEM_EN = "You plan a non-fiction book: from the book's mission you draft the "
            + "outline, with chapters, sections and the questions of fact each section answers. Answer only with JSON.";
    /** Answer tokens the outline call gets per section it is asked for, besides the title. */
    static final int OUTLINE_ANSWER_TOKENS_PER_SECTION = 220;
    static final String CHECK_SYSTEM_DE = "Du prüfst Fragen eines Sachbuchs gegen den Buchauftrag und seinen "
            + "Weidezaun. Antworte nur mit JSON.";
    static final String CHECK_SYSTEM_EN = "You check questions of a non-fiction book against the book's mission and "
            + "its fence. Answer only with JSON.";

    private final MainModelChat chat;
    private final ResearchFence fence;
    private final boolean german;
    private final Options options;
    private final Consumer<String> log;

    public StockQuestions(MainModelChat chat, ResearchFence fence, String language, Options options,
                          Consumer<String> log) {
        if (chat == null) {
            throw new IllegalArgumentException("the questions need a model");
        }
        this.chat = chat;
        this.fence = fence == null ? ResearchFence.of("") : fence;
        this.german = !"en".equalsIgnoreCase(language == null ? "" : language.trim());
        this.options = options == null ? Options.defaults() : options;
        this.log = log == null ? line -> {
        } : log;
    }

    // ------------------------------------------------------------------------------------------------- mission

    /**
     * The questions the mission demands, from mission and fence alone (one call, one more when the answer is no valid
     * list).
     */
    public Drafted draftMission() {
        String problem = "";
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            MainModelChatResult result = call(german ? MISSION_SYSTEM_DE : MISSION_SYSTEM_EN, missionPrompt(),
                    options.draftAnswerTokens, draftSchema());
            if (!result.isOk()) {
                problem = "model call failed (" + result.getStatus() + "): " + result.getDetail();
                continue;
            }
            JsonObject answer = object(result.getText());
            if (answer == null || !answer.has("fragen") || !answer.get("fragen").isJsonArray()) {
                problem = "the answer is no object with a list \"fragen\"";
                continue;
            }
            Set<String> questions = new LinkedHashSet<String>();
            for (JsonElement question : answer.getAsJsonArray("fragen")) {
                String text = question.isJsonPrimitive() ? clean(question.getAsString()) : "";
                if (!text.isEmpty()) {
                    questions.add(text);
                }
            }
            log.accept("questions of the mission: " + questions.size());
            return new Drafted("", text(answer, "titel"), new ArrayList<String>(questions), "");
        }
        log.accept("questions of the mission failed: " + problem);
        return new Drafted("", "", Collections.<String>emptyList(), problem);
    }

    String missionPrompt() {
        StringBuilder text = new StringBuilder(fence.describe(german, MISSION_CHARS));
        if (german) {
            text.append("Welche Sachfragen muss dieses Buch nach seinem Auftrag beantworten?\n"
                    + "- Jede Frage ist ein vollständiger Fragesatz und fragt nach Tatsachen, die sich mit Quellen "
                    + "belegen lassen.\n"
                    + "- Jede Frage bleibt innerhalb von Rand, Ausschlüssen, räumlichem und zeitlichem Rahmen.\n"
                    + "- Zusammen decken die Fragen alles ab, was der Auftrag verlangt; keine Frage zum Aufbau des "
                    + "Buchs, keine Meinungsfrage, keine Frage zweimal.\n"
                    + "Antworte nur mit JSON: \"titel\" (ein kurzer Arbeitstitel des Buchs) und \"fragen\" (Liste "
                    + "der Fragen).");
        } else {
            text.append("Which questions of fact must this book answer by its mission?\n"
                    + "- Every question is a complete question and asks for facts that sources can support.\n"
                    + "- Every question stays within the edge, the exclusions, place and time.\n"
                    + "- Together the questions cover everything the mission demands; no question about the "
                    + "structure of the book, none of opinion, no question twice.\n"
                    + "Answer only with JSON: \"titel\" (a short working title of the book) and \"fragen\" (the list "
                    + "of questions).");
        }
        return text.toString();
    }

    // ------------------------------------------------------------------------------------------------- outline

    /**
     * The outline of the book from mission and fence alone (one call, one more when the answer is no valid outline):
     * the chapters follow the main themes the mission names, every section has a title and the questions of fact it
     * answers. No passage is read: what the stock does not answer shows later as a gap, not as a missing section of
     * the plan.
     *
     * <p>Both calls send the same request at temperature 0, so the same request in the same budget would bring the
     * same answer once more. An answer that was cut off, or that is no outline, is therefore asked for again with
     * twice the room for the answer, as far as the context window holds it beside the prompt; a call that failed
     * for another reason (time, provider) is repeated as it was.
     *
     * @param sections the number of sections the book's length holds (a wish to the model, not a limit of the
     *                 method); at least 1
     */
    public Outline draftOutline(int sections) {
        int wanted = Math.max(1, sections);
        int answerTokens = Math.max(options.draftAnswerTokens, 400 + OUTLINE_ANSWER_TOKENS_PER_SECTION * wanted);
        String system = german ? OUTLINE_SYSTEM_DE : OUTLINE_SYSTEM_EN;
        String prompt = outlinePrompt(wanted);
        int widened = widened(answerTokens, system, prompt);
        String problem = "";
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            MainModelChatResult result = call(system, prompt, answerTokens, outlineSchema());
            if (!result.isOk()) {
                problem = "model call failed (" + result.getStatus() + "): " + result.getDetail();
                if (result.getStatus() == MainModelChatResult.Status.INVALID_RESPONSE || result.isCutOff()) {
                    answerTokens = widened;
                }
                continue;
            }
            JsonObject answer = object(result.getText());
            if (answer == null || !answer.has("kapitel") || !answer.get("kapitel").isJsonArray()) {
                problem = result.isCutOff() ? "the answer was cut off at " + answerTokens + " tokens"
                        : "the answer is no object with a list \"kapitel\"";
                answerTokens = widened;
                continue;
            }
            Set<String> seen = new LinkedHashSet<String>();
            List<OutlineChapter> chapters = new ArrayList<OutlineChapter>();
            for (JsonElement c : answer.getAsJsonArray("kapitel")) {
                if (!c.isJsonObject()) {
                    continue;
                }
                JsonObject chapter = c.getAsJsonObject();
                List<OutlineSection> list = new ArrayList<OutlineSection>();
                JsonElement sectionList = chapter.get("abschnitte");
                if (sectionList != null && sectionList.isJsonArray()) {
                    for (JsonElement e : sectionList.getAsJsonArray()) {
                        if (!e.isJsonObject()) {
                            continue;
                        }
                        JsonObject section = e.getAsJsonObject();
                        List<String> questions = new ArrayList<String>();
                        JsonElement questionList = section.get("fragen");
                        if (questionList != null && questionList.isJsonArray()) {
                            for (JsonElement q : questionList.getAsJsonArray()) {
                                String text = q.isJsonPrimitive() ? clean(q.getAsString()) : "";
                                // a question stands once in the book: its first section keeps it
                                if (!text.isEmpty() && seen.add(wording(text))) {
                                    questions.add(text);
                                }
                            }
                        }
                        String title = text(section, "titel");
                        if (!title.isEmpty() && !questions.isEmpty()) {
                            list.add(new OutlineSection(title, questions));
                        }
                    }
                }
                String title = text(chapter, "titel");
                if (!title.isEmpty() && !list.isEmpty()) {
                    chapters.add(new OutlineChapter(title, list));
                }
            }
            if (chapters.isEmpty()) {
                problem = "the outline has no chapter with a section and a question";
                answerTokens = widened;
                continue;
            }
            Outline outline = new Outline(text(answer, "titel"), chapters, "");
            log.accept("outline of the mission: " + chapters.size() + " chapters, " + outline.sectionCount()
                    + " sections, " + outline.questionCount() + " questions");
            return outline;
        }
        log.accept("outline of the mission failed: " + problem);
        return new Outline("", Collections.<OutlineChapter>emptyList(), problem);
    }

    /**
     * The room for the answer of a second attempt: twice the first, as far as the context window holds it beside
     * system text and prompt, and never less than the first.
     */
    private int widened(int answerTokens, String system, String prompt) {
        int promptTokens = (int) Math.ceil((system.length() + prompt.length()) / options.charsPerToken);
        long room = Math.min(2L * answerTokens, (long) options.contextTokens - promptTokens);
        return (int) Math.max(answerTokens, room);
    }

    /**
     * What makes two questions of an outline the same question: letters and digits compared, case and punctuation
     * ignored. This is how the research memory compares wordings when it takes a question in; a question the outline
     * repeated in other punctuation would be merged there into its first wording and then stand in no section of the
     * plan under its own id.
     */
    static String wording(String text) {
        return text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /**
     * What keeps the questions of the chapters on law and cost with the book: without it the model asked about the
     * law at large ("Welche Informationspflichten haben Arbeitgeber gegenüber den Beschäftigten?" in a book on
     * wearables), and the passages nearest to such a question never name what the book is about.
     */
    static final String OUTLINE_SUBJECT_DE =
            "Jede Frage nennt den Gegenstand des Buchs beim Namen, auch in Rechts- und Kostenkapiteln.";
    static final String OUTLINE_SUBJECT_EN =
            "Every question names the subject of the book by its name, also in chapters on law and cost.";

    /**
     * What keeps the outline to what the mission orders and every matter in one place (the review of the second real
     * book, 10.12.2026): the outline spent its second largest section of a chapter on an outlook no one had asked
     * for, and it planned sections that asked about the same matter, which then drew the same passages and told them
     * twice. The second sentence of the one-place rule (job B4, 11.12.2026): the Hanse book asked about the decisions
     * of the Hanseatic diets in a section on the league's order, beside the section whose title named the diets, so
     * both told the same; a question goes to the section whose title names its matter. Changing it changes the
     * fingerprint of the request, so every kept outline is drafted anew once.
     */
    static final String OUTLINE_NO_OUTLOOK_DE = "kein Ausblick (außer der Auftrag verlangt einen)";
    static final String OUTLINE_NO_OUTLOOK_EN = "no outlook unless the mission asks for one";
    static final String OUTLINE_ONE_PLACE_DE =
            "Jede Sache gehört in genau einen Abschnitt; zwei Abschnitte fragen nie nach demselben. Eine Frage "
                    + "steht in dem Abschnitt, dessen Titel ihre Sache nennt; nennt der Titel eines Abschnitts eine "
                    + "Sache, fragt kein anderer Abschnitt nach ihr.";
    static final String OUTLINE_ONE_PLACE_EN =
            "Every matter belongs to exactly one section; two sections never ask about the same thing. A question "
                    + "stands in the section whose title names its matter; when a section's title names a matter, no "
                    + "other section asks about it.";

    String outlinePrompt(int sections) {
        return outlinePrompt(fence, german, sections);
    }

    /**
     * The whole request of the outline but the model: system text, prompt and schema. A kept outline
     * ({@link KeptOutline}) remembers its fingerprint, so a run whose request differs (another fence, language or
     * length, or rules of the outline changed by a new version of the program) drafts anew.
     */
    static String outlineRequest(ResearchFence fence, String language, int sections) {
        boolean german = !"en".equalsIgnoreCase(language == null ? "" : language.trim());
        return (german ? OUTLINE_SYSTEM_DE : OUTLINE_SYSTEM_EN) + "\n" + outlinePrompt(fence == null
                ? ResearchFence.of("") : fence, german, Math.max(1, sections)) + "\n" + outlineSchema();
    }

    private static String outlinePrompt(ResearchFence fence, boolean german, int sections) {
        StringBuilder text = new StringBuilder(fence.describe(german, MISSION_CHARS));
        if (german) {
            text.append("Entwirf die Gliederung dieses Buchs aus seinem Auftrag.\n"
                    + "- Die Kapitel folgen den Hauptthemen, die der Auftrag nennt, in seiner Reihenfolge. Nennt er "
                    + "keine, bilde die Kapitel so, dass sie zusammen alles abdecken, was der Auftrag verlangt.\n"
                    + "- Das ganze Buch hat etwa ").append(sections).append(sections == 1 ? " Abschnitt" : " Abschnitte")
                    .append(", ungefähr gleich auf die Kapitel verteilt.\n"
                    + "- Jeder Abschnitt hat einen kurzen Titel und ein oder zwei Sachfragen, die er beantwortet. "
                    + "Jede Frage ist ein vollständiger Fragesatz, der für sich allein verständlich ist und nach "
                    + "Tatsachen fragt, die sich mit Quellen belegen lassen. " + OUTLINE_SUBJECT_DE + "\n"
                    + "- Alles bleibt innerhalb von Rand, Ausschlüssen, räumlichem und zeitlichem Rahmen.\n"
                    + "- Keine Einleitung, kein Fazit, " + OUTLINE_NO_OUTLOOK_DE + ", kein Abschnitt über das Buch "
                    + "selbst, keine Meinungsfrage, keine Frage zweimal.\n"
                    + "- " + OUTLINE_ONE_PLACE_DE + "\n"
                    + "Antworte nur mit JSON: \"titel\" (der Titel des Buchs) und \"kapitel\" (Liste; je Kapitel "
                    + "\"titel\" und \"abschnitte\"; je Abschnitt \"titel\" und \"fragen\").");
        } else {
            text.append("Draft the outline of this book from its mission.\n"
                    + "- The chapters follow the main themes the mission names, in its order. If it names none, form "
                    + "the chapters so that together they cover everything the mission demands.\n"
                    + "- The whole book has about ").append(sections).append(sections == 1 ? " section" : " sections")
                    .append(", spread about evenly over the chapters.\n"
                    + "- Every section has a short title and one or two questions of fact it answers. Every question "
                    + "is a complete question that stands on its own and asks for facts that sources can support. "
                    + OUTLINE_SUBJECT_EN + "\n"
                    + "- Everything stays within the edge, the exclusions, place and time.\n"
                    + "- No introduction, no conclusion, " + OUTLINE_NO_OUTLOOK_EN + ", no section about the book "
                    + "itself, no question of opinion, no question twice.\n"
                    + "- " + OUTLINE_ONE_PLACE_EN + "\n"
                    + "Answer only with JSON: \"titel\" (the title of the book) and \"kapitel\" (a list; per chapter "
                    + "\"titel\" and \"abschnitte\"; per section \"titel\" and \"fragen\").");
        }
        return text.toString();
    }

    static String outlineSchema() {
        JsonObject string = new JsonObject();
        string.addProperty("type", "string");
        JsonObject questions = new JsonObject();
        questions.addProperty("type", "array");
        questions.add("items", string.deepCopy());
        JsonObject sectionProperties = new JsonObject();
        sectionProperties.add("titel", string.deepCopy());
        sectionProperties.add("fragen", questions);
        JsonObject sections = new JsonObject();
        sections.addProperty("type", "array");
        sections.add("items", object(sectionProperties, "titel", "fragen"));
        JsonObject chapterProperties = new JsonObject();
        chapterProperties.add("titel", string.deepCopy());
        chapterProperties.add("abschnitte", sections);
        JsonObject chapters = new JsonObject();
        chapters.addProperty("type", "array");
        chapters.add("items", object(chapterProperties, "titel", "abschnitte"));
        JsonObject properties = new JsonObject();
        properties.add("titel", string);
        properties.add("kapitel", chapters);
        return object(properties, "titel", "kapitel").toString();
    }

    // ------------------------------------------------------------------------------------------------- draft

    /** Every group, {@link Options#getParallel()} groups at a time; one result per group in the given order. */
    public List<Drafted> draftAll(Map<String, List<Passage>> groups) {
        List<Drafted> out = new ArrayList<Drafted>();
        if (groups.isEmpty()) {
            return out;
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(options.parallel, groups.size()));
        List<Future<Drafted>> running = new ArrayList<Future<Drafted>>();
        try {
            for (final Map.Entry<String, List<Passage>> group : groups.entrySet()) {
                running.add(pool.submit(() -> draft(group.getKey(), group.getValue())));
            }
            for (Future<Drafted> result : running) {
                out.add(result.get());
            }
        } catch (ExecutionException crashed) {
            throw new IllegalStateException("question draft crashed", crashed.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("question draft interrupted", interrupted);
        } finally {
            pool.shutdownNow();
        }
        return out;
    }

    /** One group: one call per part that fits the context, the questions of all parts joined without repeats. */
    public Drafted draft(String groupId, List<Passage> passages) {
        String title = "";
        Set<String> questions = new LinkedHashSet<String>();
        List<String> problems = new ArrayList<String>();
        for (List<Passage> part : parts(passages)) {
            String problem = "";
            JsonObject answer = null;
            for (int attempt = 1; attempt <= ATTEMPTS && answer == null; attempt++) {
                MainModelChatResult result = call(german ? DRAFT_SYSTEM_DE : DRAFT_SYSTEM_EN, draftPrompt(part),
                        options.draftAnswerTokens, draftSchema());
                if (!result.isOk()) {
                    problem = "model call failed (" + result.getStatus() + "): " + result.getDetail();
                    continue;
                }
                answer = object(result.getText());
                if (answer == null || !answer.has("fragen") || !answer.get("fragen").isJsonArray()) {
                    answer = null;
                    problem = "the answer is no object with a list \"fragen\"";
                }
            }
            if (answer == null) {
                problems.add(problem);
                continue;
            }
            if (title.isEmpty()) {
                title = text(answer, "titel");
            }
            for (JsonElement question : answer.getAsJsonArray("fragen")) {
                String text = question.isJsonPrimitive() ? clean(question.getAsString()) : "";
                if (!text.isEmpty()) {
                    questions.add(text);
                }
            }
        }
        log.accept("questions of group " + groupId + ": " + questions.size()
                + (problems.isEmpty() ? "" : ", " + problems.size() + " parts failed"));
        return new Drafted(groupId, title, new ArrayList<String>(questions), String.join("; ", problems));
    }

    /** The passages in parts whose prompt and answer fit the context; at least one passage each. */
    List<List<Passage>> parts(List<Passage> passages) {
        int budget = (int) ((options.contextTokens - FIXED_PROMPT_TOKENS - options.draftAnswerTokens)
                * options.charsPerToken) - fence.describe(german, MISSION_CHARS).length();
        List<List<Passage>> out = new ArrayList<List<Passage>>();
        List<Passage> current = new ArrayList<Passage>();
        int used = 0;
        for (Passage passage : passages) {
            if (passage.text.isEmpty()) {
                continue;
            }
            int size = block(passage, 0).length();
            if (!current.isEmpty() && used + size > budget) {
                out.add(current);
                current = new ArrayList<Passage>();
                used = 0;
            }
            current.add(passage);
            used += size;
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }

    String draftPrompt(List<Passage> part) {
        StringBuilder text = new StringBuilder(fence.describe(german, MISSION_CHARS));
        text.append(german ? "Passagen einer Gruppe aus dem Bestand:\n\n" : "Passages of one group of the stock:\n\n");
        for (int i = 0; i < part.size(); i++) {
            text.append(block(part.get(i), i + 1));
        }
        if (german) {
            text.append("\nWelche Sachfragen des Buchauftrags beantworten diese Passagen?\n"
                    + "- Jede Frage ist ein vollständiger Fragesatz, den mindestens eine der Passagen beantwortet.\n"
                    + "- Nur Fragen, die zum Gegenstand des Buchauftrags gehören; was die Passagen sonst noch "
                    + "behandeln, fragst du nicht.\n"
                    + "- Keine Fragen zum Aufbau des Buchs, keine Meinungsfragen, keine Frage zweimal.\n"
                    + "- So viele Fragen, wie die Passagen beantworten, und keine Frage, die sie nicht beantworten.\n"
                    + "Antworte nur mit JSON: \"titel\" (ein kurzer Name für das, wovon die Gruppe handelt) und "
                    + "\"fragen\" (Liste der Fragen; leer, wenn die Passagen nichts zum Buchauftrag sagen).");
        } else {
            text.append("\nWhich questions of fact of the book's mission do these passages answer?\n"
                    + "- Every question is a complete question that at least one of the passages answers.\n"
                    + "- Only questions that belong to the subject of the mission; do not ask about what else the "
                    + "passages treat.\n"
                    + "- No questions about the structure of the book, none of opinion, no question twice.\n"
                    + "- As many questions as the passages answer, and none they do not answer.\n"
                    + "Answer only with JSON: \"titel\" (a short name for what the group is about) and \"fragen\" "
                    + "(the list of questions; empty when the passages say nothing about the mission).");
        }
        return text.toString();
    }

    private String block(Passage passage, int number) {
        StringBuilder text = new StringBuilder();
        text.append('[').append(number).append(']');
        if (!passage.heading.isEmpty()) {
            text.append(' ').append(german ? "Überschrift: " : "Heading: ").append(passage.heading);
        }
        String body = passage.text.replaceAll("\\s+", " ");
        boolean cut = body.length() > options.passageChars;
        text.append("\n\"\"\"\n").append(cut ? ResearchFence.cut(body, options.passageChars) : body)
                .append("\n\"\"\"\n");
        return text.toString();
    }

    static String draftSchema() {
        JsonObject string = new JsonObject();
        string.addProperty("type", "string");
        JsonObject list = new JsonObject();
        list.addProperty("type", "array");
        list.add("items", string.deepCopy());
        JsonObject properties = new JsonObject();
        properties.add("titel", string);
        properties.add("fragen", list);
        return object(properties, "titel", "fragen").toString();
    }

    // ------------------------------------------------------------------------------------------------- check

    /**
     * Every question against mission and fence, in bundles that fit the context.
     *
     * @return the verdict per question, in the given order; a question without a valid verdict is
     * {@link Relation#UNGEPRUEFT} with the cause
     */
    public List<Verdict> check(final List<String> questions) {
        final Map<Integer, Verdict> done = new java.util.concurrent.ConcurrentHashMap<Integer, Verdict>();
        List<List<Integer>> bundles = bundles(questions);
        if (bundles.isEmpty()) {
            return new ArrayList<Verdict>();
        }
        ExecutorService pool = Executors.newFixedThreadPool(Math.min(options.parallel, bundles.size()));
        List<Future<?>> running = new ArrayList<Future<?>>();
        try {
            for (final List<Integer> bundle : bundles) {
                running.add(pool.submit(() -> checkBundle(questions, bundle, done)));
            }
            for (Future<?> result : running) {
                result.get();
            }
        } catch (ExecutionException crashed) {
            throw new IllegalStateException("question check crashed", crashed.getCause());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("question check interrupted", interrupted);
        } finally {
            pool.shutdownNow();
        }
        List<Verdict> out = new ArrayList<Verdict>();
        for (int i = 0; i < questions.size(); i++) {
            out.add(done.get(i));
        }
        return out;
    }

    /** One bundle: the call, then one more for the questions the answer missed; the rest is not checked. */
    private void checkBundle(List<String> questions, List<Integer> bundle, Map<Integer, Verdict> done) {
        List<Integer> open = new ArrayList<Integer>(bundle);
        String problem = "";
        for (int attempt = 1; attempt <= ATTEMPTS && !open.isEmpty(); attempt++) {
            MainModelChatResult result = call(german ? CHECK_SYSTEM_DE : CHECK_SYSTEM_EN,
                    checkPrompt(questions, open), options.checkAnswerTokensPerQuestion * open.size(),
                    checkSchema());
            if (!result.isOk()) {
                problem = "model call failed (" + result.getStatus() + "): " + result.getDetail();
                continue;
            }
            Map<String, JsonObject> answers = entries(result.getText());
            List<Integer> still = new ArrayList<Integer>();
            for (int i = 0; i < open.size(); i++) {
                JsonObject answer = answers.get("F" + (i + 1));
                Relation relation = answer == null ? null : relationOf(text(answer, "urteil"));
                if (relation == null) {
                    still.add(open.get(i));
                } else {
                    done.put(open.get(i), new Verdict(relation, cut(text(answer, "grund"), REASON_CHARS)));
                }
            }
            problem = still.isEmpty() ? "" : "the answer missed " + still.size() + " of " + open.size()
                    + " questions or gave no valid verdict for them";
            open = still;
        }
        for (Integer index : open) {
            done.put(index, new Verdict(Relation.UNGEPRUEFT, problem));
        }
    }

    /** The question indexes in bundles whose prompt and answer fit the context; at least one question each. */
    List<List<Integer>> bundles(List<String> questions) {
        int budget = (int) ((options.contextTokens - FIXED_PROMPT_TOKENS) * options.charsPerToken)
                - fence.describe(german, MISSION_CHARS).length();
        int answerChars = (int) (options.checkAnswerTokensPerQuestion * options.charsPerToken);
        List<List<Integer>> out = new ArrayList<List<Integer>>();
        List<Integer> current = new ArrayList<Integer>();
        int used = 0;
        for (int i = 0; i < questions.size(); i++) {
            int size = questions.get(i).length() + answerChars;
            if (!current.isEmpty() && used + size > budget) {
                out.add(current);
                current = new ArrayList<Integer>();
                used = 0;
            }
            current.add(i);
            used += size;
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }

    String checkPrompt(List<String> questions, List<Integer> open) {
        StringBuilder text = new StringBuilder(fence.describe(german, MISSION_CHARS));
        text.append(german ? "Fragen:\n" : "Questions:\n");
        for (int i = 0; i < open.size(); i++) {
            text.append("[F").append(i + 1).append("] ").append(questions.get(open.get(i))).append('\n');
        }
        if (german) {
            text.append("\nGehört jede Frage in dieses Buch? Maßstab sind allein der Buchauftrag und sein Weidezaun, "
                    + "wie oben angegeben.\n"
                    + "- \"INNEN\": Die Frage betrifft den Gegenstand des Buchauftrags und liegt innerhalb von Rand, "
                    + "Ausschlüssen, räumlichem und zeitlichem Rahmen.\n"
                    + "- \"AUSSEN\": Die Frage betrifft einen anderen Gegenstand, etwas Ausgeschlossenes oder einen "
                    + "anderen räumlichen oder zeitlichen Rahmen.\n"
                    + "- \"UNKLAR\": Das lässt sich aus Auftrag und Weidezaun nicht entscheiden.\n"
                    + "Antworte nur mit JSON: \"urteile\", für jede Frage ein Eintrag mit \"nr\" (F1, F2, …), "
                    + "\"grund\" (ein Satz) und \"urteil\".");
        } else {
            text.append("\nDoes each question belong in this book? The only measure is the book's mission and its "
                    + "fence as given above.\n"
                    + "- \"INNEN\": the question concerns the subject of the mission and lies within the edge, the "
                    + "exclusions, place and time.\n"
                    + "- \"AUSSEN\": the question concerns another subject, something excluded, or another place or "
                    + "time.\n"
                    + "- \"UNKLAR\": mission and fence do not decide it.\n"
                    + "Answer only with JSON: \"urteile\", one entry per question with \"nr\" (F1, F2, …), \"grund\" "
                    + "(one sentence) and \"urteil\".");
        }
        return text.toString();
    }

    static String checkSchema() {
        JsonObject string = new JsonObject();
        string.addProperty("type", "string");
        JsonObject verdict = new JsonObject();
        verdict.addProperty("type", "string");
        JsonArray values = new JsonArray();
        for (Relation relation : new Relation[]{Relation.INNEN, Relation.AUSSEN, Relation.UNKLAR}) {
            values.add(relation.name());
        }
        verdict.add("enum", values);
        JsonObject properties = new JsonObject();
        properties.add("nr", string);
        properties.add("grund", string.deepCopy());
        properties.add("urteil", verdict);
        JsonObject list = new JsonObject();
        list.addProperty("type", "array");
        list.add("items", object(properties, "nr", "grund", "urteil"));
        JsonObject top = new JsonObject();
        top.add("urteile", list);
        return object(top, "urteile").toString();
    }

    static Relation relationOf(String value) {
        String v = value.toUpperCase(Locale.ROOT).replace("Ä", "AE").replace("ß", "SS");
        if (v.equals("INNEN")) {
            return Relation.INNEN;
        }
        if (v.equals("AUSSEN")) {
            return Relation.AUSSEN;
        }
        return v.equals("UNKLAR") ? Relation.UNKLAR : null;
    }

    // ------------------------------------------------------------------------------------------------- shared

    private MainModelChatResult call(String system, String prompt, int answerTokens, String schema) {
        List<ChatMessage> messages = new ArrayList<ChatMessage>();
        messages.add(ChatMessage.system(system));
        messages.add(ChatMessage.user(prompt));
        try {
            MainModelChatResult result = chat.completeJson(messages, TEMPERATURE, answerTokens, schema);
            return result == null ? MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE,
                    "model call returned nothing") : result;
        } catch (RuntimeException failed) {
            return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE,
                    failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage());
        }
    }

    private static JsonObject object(String answer) {
        try {
            JsonElement element = JsonParser.parseString(answer == null ? "" : answer.trim());
            return element.isJsonObject() ? element.getAsJsonObject() : null;
        } catch (RuntimeException notJson) {
            return null;
        }
    }

    /** The entries of an answer list by their label ({@code F1}, …; a bare number counts as well). */
    static Map<String, JsonObject> entries(String answer) {
        Map<String, JsonObject> out = new LinkedHashMap<String, JsonObject>();
        JsonObject top = object(answer);
        JsonElement list = top == null ? null : top.get("urteile");
        if (list == null || !list.isJsonArray()) {
            return out;
        }
        for (JsonElement entry : list.getAsJsonArray()) {
            if (entry.isJsonObject()) {
                String label = text(entry.getAsJsonObject(), "nr").toUpperCase(Locale.ROOT).replaceAll("[\\s\\[\\]]",
                        "");
                if (label.matches("\\d+")) {
                    label = "F" + label;
                }
                if (!label.isEmpty() && !out.containsKey(label)) {
                    out.put(label, entry.getAsJsonObject());
                }
            }
        }
        return out;
    }

    private static JsonObject object(JsonObject properties, String... required) {
        JsonArray names = new JsonArray();
        for (String name : required) {
            names.add(name);
        }
        JsonObject o = new JsonObject();
        o.addProperty("type", "object");
        o.add("properties", properties);
        o.add("required", names);
        o.addProperty("additionalProperties", false);
        return o;
    }

    private static String text(JsonObject json, String field) {
        JsonElement value = json.get(field);
        return value != null && value.isJsonPrimitive() ? clean(value.getAsString()) : "";
    }

    private static String clean(String text) {
        return text == null ? "" : text.replaceAll("\\s+", " ").trim();
    }

    private static String cut(String text, int max) {
        return text.length() <= max ? text : ResearchFence.cut(text, max);
    }
}
