package com.aresstack.askai.research.bookrun;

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
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * The questions a finished book run leaves for a follow-up research ({@code /research-book-gaps}), read from the
 * run's {@code book-run/ergebnis.json}: a question without direct evidence in the basket ({@link Kind#OHNE_BELEG})
 * and a question the book answers from one source only ({@link Kind#EINE_QUELLE}).
 *
 * <p>Left out are a question outside the Weidezaun (the fence said no), a question whose evidence check failed (a
 * model failure, not a gap of the sources: the next run checks it again) and a question with evidence that the book
 * did not print (a gap of the writing, which a search does not close). The rule is {@link #kindOf}; the summary of a
 * finished run counts with the same rule ({@code BookRunJob}), so the number it names is the number the command
 * searches for.</p>
 *
 * <p>Questions are matched by their wording, never by their id alone: a run of unchanged mission and fence keeps the
 * outline, the questions and their ids of the last one ({@link KeptOutline}), but a run that drafts its outline anew
 * gives the same id to another question.</p>
 */
public final class OpenQuestions {

    /** The file of a finished run this class reads, inside {@link BookRunJob#FOLDER}. */
    public static final String FILE = "ergebnis.json";

    /** Why a question is searched for again. */
    public enum Kind {
        /** No direct evidence in the basket: sources that answer it directly are wanted. */
        OHNE_BELEG,
        /** The book answers it, but every direct evidence comes from one source: a second, independent one is wanted. */
        EINE_QUELLE
    }

    /** One question of the run with what the run found for it. Immutable. */
    public static final class Question {
        private final String id;
        private final String text;
        private final Kind kind;
        private final String state;
        private final int direct;
        private final int directSources;

        Question(String id, String text, Kind kind, String state, int direct, int directSources) {
            this.id = id;
            this.text = text;
            this.kind = kind;
            this.state = state;
            this.direct = direct;
            this.directSources = directSources;
        }

        /**
         * The id in the run that wrote the file ({@code F001}); the next run keeps it while it keeps the outline
         * ({@link KeptOutline}), a run that drafts anew may give it to another question.
         */
        public String getId() {
            return id;
        }

        public String getText() {
            return text;
        }

        public Kind getKind() {
            return kind;
        }

        /** The run's state of the question ({@code NACHRECHERCHE}, {@code BEANTWORTET} ...). */
        public String getState() {
            return state;
        }

        /** The direct evidence the run found for it. */
        public int getDirect() {
            return direct;
        }

        /** The independent sources of that evidence. */
        public int getDirectSources() {
            return directSources;
        }
    }

    /** What the file of a run gives a follow-up research. Immutable. */
    public static final class Result {
        private final File file;
        private final String title;
        private final List<Question> questions;
        private final int all;
        private final int failedChecks;

        Result(File file, String title, List<Question> questions, int all, int failedChecks) {
            this.file = file;
            this.title = title;
            this.questions = Collections.unmodifiableList(new ArrayList<Question>(questions));
            this.all = all;
            this.failedChecks = failedChecks;
        }

        public File getFile() {
            return file;
        }

        /** The book's title in that run; {@code ""} when it gave none. */
        public String getTitle() {
            return title;
        }

        /** The questions to search for: those without direct evidence first, then those from one source. */
        public List<Question> getQuestions() {
            return questions;
        }

        /** How many questions the run had. */
        public int getAll() {
            return all;
        }

        /** The questions without direct evidence whose evidence check failed: the next run checks them again. */
        public int getFailedChecks() {
            return failedChecks;
        }

        public int count(Kind kind) {
            int n = 0;
            for (Question question : questions) {
                if (question.getKind() == kind) {
                    n++;
                }
            }
            return n;
        }

        /**
         * A mark of the file this result was read from (its time and size): a follow-up research remembers it, so
         * it can tell whether its pending searches still belong to the latest run.
         */
        public String getBasis() {
            return file.lastModified() + ":" + file.length();
        }
    }

    private OpenQuestions() {
    }

    /**
     * Why the run's question asks for a follow-up search, or {@code null} when it does not.
     *
     * @param state         the run's state name ({@code BookRun.QuestionLine.State})
     * @param direct        the direct evidence the run found
     * @param directSources the independent sources of that evidence (0 = unknown)
     */
    public static Kind kindOf(String state, int direct, int directSources) {
        String s = state == null ? "" : state.trim().toUpperCase(Locale.ROOT);
        if ("AUSSERHALB".equals(s) || "PRUEFUNG_FEHLGESCHLAGEN".equals(s)) {
            return null; // outside the fence, or a model failure the next run repeats
        }
        if (direct <= 0 && ("NACHRECHERCHE".equals(s) || "NUR_HINWEISE".equals(s) || "OFFEN".equals(s))) {
            return Kind.OHNE_BELEG;
        }
        if ("BEANTWORTET".equals(s) && direct > 0 && directSources == 1) {
            return Kind.EINE_QUELLE;
        }
        return null;
    }

    /** The file of the last finished run of a workspace. */
    public static File file(File projectDir) {
        return new File(new File(projectDir, BookRunJob.FOLDER), FILE);
    }

    /**
     * Reads the last finished run of a workspace.
     *
     * @return {@code null} when no run has finished there yet (no file)
     * @throws IOException when the file cannot be read or is no result of a book run
     */
    public static Result read(File projectDir) throws IOException {
        File file = file(projectDir);
        if (!file.isFile()) {
            return null;
        }
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        JsonObject json;
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (parsed == null || !parsed.isJsonObject()) {
                throw new IOException(file + " holds no JSON object");
            }
            json = parsed.getAsJsonObject();
        } catch (JsonSyntaxException | IllegalStateException broken) {
            throw new IOException(file + " is no valid JSON: " + broken.getMessage(), broken);
        }
        JsonElement lines = json.get("fragen");
        if (lines == null || !lines.isJsonArray()) {
            throw new IOException(file + " has no list \"fragen\"");
        }
        List<Question> without = new ArrayList<Question>();
        List<Question> single = new ArrayList<Question>();
        Set<String> seen = new HashSet<String>();
        int all = 0;
        int failed = 0;
        for (JsonElement element : (JsonArray) lines) {
            if (element == null || !element.isJsonObject()) {
                continue;
            }
            JsonObject line = element.getAsJsonObject();
            String questionText = string(line, "frage").replaceAll("\\s+", " ").trim();
            if (questionText.isEmpty()) {
                continue;
            }
            all++;
            String state = string(line, "stand");
            int direct = number(line, "belegt");
            if ("PRUEFUNG_FEHLGESCHLAGEN".equalsIgnoreCase(state.trim()) && direct <= 0) {
                failed++;
            }
            Kind kind = counted(questionText, state, direct, number(line, "belegtQuellen"), seen);
            if (kind == null) {
                continue;
            }
            Question question = new Question(string(line, "id"), questionText, kind, state.trim(), direct,
                    number(line, "belegtQuellen"));
            (kind == Kind.OHNE_BELEG ? without : single).add(question);
        }
        List<Question> questions = new ArrayList<Question>(without);
        questions.addAll(single);
        String title = string(json, "titel").trim();
        // a run without a title writes the stand-in "Buch" (BookRunJob.report): no subject for a search
        return new Result(file, UNTITLED.equals(title) ? "" : title, questions, all, failed);
    }

    /** The title a run without one writes into its result ({@code BookRunJob}). */
    static final String UNTITLED = "Buch";

    /**
     * Whether a question of a run counts for a follow-up research, by the same rule as {@link #read}: its kind
     * ({@link #kindOf}), a wording, and none of the same wording counted before ({@code seen} keeps them).
     *
     * @return its kind, or {@code null} when it does not count
     */
    static Kind counted(String text, String state, int direct, int directSources, Set<String> seen) {
        String wording = wording(text);
        Kind kind = kindOf(state, direct, directSources);
        if (kind == null || wording.isEmpty() || !seen.add(wording)) {
            return null;
        }
        return kind;
    }

    /** The wording of a question for matching: lower case, letters and digits only. */
    static String wording(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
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
}
