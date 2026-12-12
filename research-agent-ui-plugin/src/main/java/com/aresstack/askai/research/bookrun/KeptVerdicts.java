package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.evidence.EvidenceBundleJudge;
import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.google.gson.GsonBuilder;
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
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The evidence check's verdicts of a finished book run, kept for the next run that takes its outline
 * ({@link KeptOutline}): round 4 of the live run (11.12.2026) kept the outline and its 38 questions, but the check
 * started without the verdicts of the first book, so the same two calls on the same passages gave a question 10 and 7
 * direct texts, a question answered from 3 sources lost them all and its section, and 3 of the 4 questions that needed
 * a follow-up research after the second book came from that variance. A run that takes the outline takes these
 * verdicts too: a question's verdict on a text that is still among its candidates stands, and the model is asked only
 * for texts without one ({@link EvidenceRounds}).
 *
 * <p>Stored beside the run's {@code ergebnis.json} as {@value #FILE}, written with it; {@code ergebnis.json} names
 * the file's SHA-256 ({@code lauf.belegurteile}), so verdicts that do not belong to the last result (a folder only
 * partly written) are never taken. The file holds the identity of the model the platform bound to the slot of the
 * check ({@code modellKennung}), the fingerprint of the check's fixed request ({@link EvidenceBundleJudge#rules}),
 * how many characters of a passage the check reads (the text key depends on it), and per question its id, its
 * wording and its verdicts (text key, passage, source, both classes, quote, reason, model, round, time). A verdict
 * without a verdict (FEHLER) is not kept: its text is asked again. Immutable.</p>
 */
public final class KeptVerdicts {

    /** The file beside {@code ergebnis.json}. */
    public static final String FILE = "belegurteile.json";
    /** The key in the block {@code lauf} of {@code ergebnis.json} that holds the SHA-256 of {@value #FILE}. */
    public static final String CHECKSUM_KEY = "belegurteile";

    private final String boundModel;
    private final String rules;
    private final int passageChars;
    /** question id to its wording and its verdicts in the order they were given */
    private final Map<String, String> wording;
    private final Map<String, List<EvidenceVerdict>> verdicts;

    KeptVerdicts(String boundModel, String rules, int passageChars, Map<String, String> wording,
                 Map<String, List<EvidenceVerdict>> verdicts) {
        this.boundModel = boundModel == null ? "" : boundModel.trim();
        this.rules = rules == null ? "" : rules;
        this.passageChars = passageChars;
        this.wording = Collections.unmodifiableMap(new LinkedHashMap<String, String>(wording));
        Map<String, List<EvidenceVerdict>> copy = new LinkedHashMap<String, List<EvidenceVerdict>>();
        for (Map.Entry<String, List<EvidenceVerdict>> entry : verdicts.entrySet()) {
            copy.put(entry.getKey(), Collections.unmodifiableList(new ArrayList<EvidenceVerdict>(entry.getValue())));
        }
        this.verdicts = Collections.unmodifiableMap(copy);
    }

    /**
     * The verdicts a run keeps for the next: its own, without FEHLER ones, the first per question and text; then
     * those of the verdicts it took over ({@code earlier}) whose text this run's check did not meet (a text that left
     * a question's candidates, as the nearest passages shift with a growing basket, may come back). Only questions of
     * {@code questions} (id to wording); a verdict of another wording of the same id is left out.
     *
     * @param questions    the run's questions by id, with their wording
     * @param given        the verdicts of the run
     * @param earlier      the verdicts the run took from the last one; empty for none
     * @param boundModel   the identity of the model bound to the slot of the check; {@code ""} when unknown
     * @param language     the language of the run (the check's rules depend on it)
     * @param passageChars the characters of a passage the check reads
     */
    static KeptVerdicts of(Map<String, String> questions, Collection<EvidenceVerdict> given,
                           Collection<EvidenceVerdict> earlier, String boundModel, String language,
                           int passageChars) {
        Map<String, List<EvidenceVerdict>> out = new LinkedHashMap<String, List<EvidenceVerdict>>();
        Map<String, Set<String>> seen = new LinkedHashMap<String, Set<String>>();
        for (String id : questions.keySet()) {
            out.put(id, new ArrayList<EvidenceVerdict>());
            seen.put(id, new HashSet<String>());
        }
        for (Collection<EvidenceVerdict> part : java.util.Arrays.asList(given, earlier)) {
            if (part == null) {
                continue;
            }
            for (EvidenceVerdict verdict : part) {
                List<EvidenceVerdict> list = out.get(verdict.getQuestionId());
                if (list == null || verdict.getKind() == EvidenceVerdict.Kind.FEHLER
                        || verdict.getTextKey().startsWith("passage:")
                        || !seen.get(verdict.getQuestionId()).add(verdict.getTextKey())) {
                    continue;
                }
                list.add(verdict);
            }
        }
        return new KeptVerdicts(boundModel, rules(language), passageChars, questions, out);
    }

    /** The fingerprint of the check's fixed request in a language: SHA-256 of {@link EvidenceBundleJudge#rules}. */
    static String rules(String language) {
        return sha256(EvidenceBundleJudge.rules(language));
    }

    /** The identity of the model bound to the slot of the check; {@code ""} when the host could not tell. */
    public String getBoundModel() {
        return boundModel;
    }

    /** The characters of a passage the check read. */
    public int getPassageChars() {
        return passageChars;
    }

    /** The verdicts kept, over all questions. */
    public int size() {
        int n = 0;
        for (List<EvidenceVerdict> list : verdicts.values()) {
            n += list.size();
        }
        return n;
    }

    /**
     * Why these verdicts do not hold for a run, in German, or {@code ""} when they do: the model of the check is not
     * known to be the same (its identity is unknown in either run, or differs), its rules changed with a new version
     * of the program, or it reads another length of a passage.
     */
    public String whyNot(String boundModel, String language, int passageChars) {
        String bound = boundModel == null ? "" : boundModel.trim();
        if (this.boundModel.isEmpty() || bound.isEmpty() || !this.boundModel.equals(bound)) {
            return "Das Modell der Belegprüfung ist nicht sicher dasselbe wie im letzten Lauf.";
        }
        if (!this.rules.equals(rules(language)) || this.passageChars != passageChars) {
            return "Die Vorgaben der Belegprüfung haben sich mit einer neuen Programmversion geändert.";
        }
        return "";
    }

    /**
     * The verdicts of the questions of an outline: for every question of it the verdicts of the same id and the same
     * wording, in the order of the outline.
     */
    public List<EvidenceVerdict> of(KeptOutline outline) {
        List<EvidenceVerdict> out = new ArrayList<EvidenceVerdict>();
        if (outline == null) {
            return out;
        }
        for (KeptOutline.KeptSection section : outline.getOutline()) {
            for (KeptOutline.KeptQuestion question : section.getQuestions()) {
                List<EvidenceVerdict> list = verdicts.get(question.getId());
                if (list != null && question.getText().equals(wording.get(question.getId()))) {
                    out.addAll(list);
                }
            }
        }
        return out;
    }

    /** The text of {@value #FILE}. */
    public String toJsonText() {
        JsonObject json = new JsonObject();
        json.addProperty("modellKennung", boundModel);
        json.addProperty("pruefRegeln", rules);
        json.addProperty("passagenZeichen", passageChars);
        JsonArray questions = new JsonArray();
        for (Map.Entry<String, List<EvidenceVerdict>> entry : verdicts.entrySet()) {
            JsonObject question = new JsonObject();
            question.addProperty("id", entry.getKey());
            question.addProperty("frage", wording.get(entry.getKey()));
            JsonArray list = new JsonArray();
            for (EvidenceVerdict verdict : entry.getValue()) {
                JsonObject v = new JsonObject();
                v.addProperty("textSchluessel", verdict.getTextKey());
                v.addProperty("passageId", verdict.getPassageId());
                v.addProperty("quelleId", verdict.getSourceId());
                v.addProperty("quelleUrl", verdict.getSourceUrl());
                v.addProperty("urteilModell", verdict.getJudgedKind().name());
                v.addProperty("urteil", verdict.getKind().name());
                v.addProperty("zitat", verdict.getQuote());
                v.addProperty("grund", verdict.getReason());
                v.addProperty("modell", verdict.getModel());
                v.addProperty("runde", verdict.getRound());
                v.addProperty("zeit", verdict.getTimeMillis());
                list.add(v);
            }
            question.add("urteile", list);
            questions.add(question);
        }
        json.add("fragen", questions);
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json);
    }

    /**
     * The verdicts of the last finished run in a book run folder.
     *
     * @param checksum the SHA-256 {@code ergebnis.json} names for them ({@link #CHECKSUM_KEY}); {@code ""} when it
     *                 names none
     * @return {@code null} when there is no such file, the result names none, or the file is not the one it names
     * @throws IOException when the file cannot be read or is no valid record
     */
    public static KeptVerdicts read(File folder, String checksum) throws IOException {
        File file = new File(folder, FILE);
        if (checksum == null || checksum.trim().isEmpty() || !file.isFile()) {
            return null;
        }
        byte[] bytes = Files.readAllBytes(file.toPath());
        String text = new String(bytes, StandardCharsets.UTF_8);
        if (!sha256(text).equals(checksum.trim())) {
            return null; // verdicts of another run than the last result: never taken
        }
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (parsed == null || !parsed.isJsonObject()) {
                throw new IOException(file + " holds no JSON object");
            }
            return fromJson(parsed.getAsJsonObject());
        } catch (RuntimeException broken) {
            // unparsable JSON, a missing field, an unknown class: the record is no valid one
            throw new IOException(file + " is no valid record of verdicts: " + broken, broken);
        }
    }

    /**
     * The SHA-256 {@code ergebnis.json} of a book run folder names for its verdicts; {@code ""} when it names none or
     * there is no result.
     */
    public static String checksumOf(File folder) throws IOException {
        return checksumIn(folder, CHECKSUM_KEY);
    }

    /**
     * The SHA-256 {@code ergebnis.json} of a book run folder names under a key of its block {@code lauf}; {@code ""}
     * when it names none or there is no result.
     */
    static String checksumIn(File folder, String key) throws IOException {
        File file = new File(folder, KeptOutline.FILE);
        if (!file.isFile()) {
            return "";
        }
        try {
            JsonElement parsed = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8));
            if (parsed == null || !parsed.isJsonObject()) {
                return "";
            }
            JsonElement run = parsed.getAsJsonObject().get("lauf");
            JsonElement sum = run == null || !run.isJsonObject() ? null : run.getAsJsonObject().get(key);
            return sum == null || !sum.isJsonPrimitive() ? "" : sum.getAsString().trim();
        } catch (JsonSyntaxException | IllegalStateException broken) {
            throw new IOException(file + " is no valid JSON: " + broken.getMessage(), broken);
        }
    }

    static KeptVerdicts fromJson(JsonObject json) {
        Map<String, String> wording = new LinkedHashMap<String, String>();
        Map<String, List<EvidenceVerdict>> verdicts = new LinkedHashMap<String, List<EvidenceVerdict>>();
        JsonElement questions = json.get("fragen");
        if (questions != null && questions.isJsonArray()) {
            for (JsonElement q : questions.getAsJsonArray()) {
                JsonObject question = q.getAsJsonObject();
                String id = string(question, "id");
                if (id.isEmpty() || wording.containsKey(id)) {
                    throw new IllegalArgumentException("a question without id or twice: " + id);
                }
                wording.put(id, string(question, "frage"));
                List<EvidenceVerdict> list = new ArrayList<EvidenceVerdict>();
                JsonElement given = question.get("urteile");
                if (given != null && given.isJsonArray()) {
                    for (JsonElement v : given.getAsJsonArray()) {
                        JsonObject verdict = v.getAsJsonObject();
                        EvidenceVerdict.Kind holds = EvidenceVerdict.Kind.valueOf(string(verdict, "urteil"));
                        String key = string(verdict, "textSchluessel");
                        if (holds == EvidenceVerdict.Kind.FEHLER || key.isEmpty()) {
                            continue;
                        }
                        list.add(EvidenceVerdict.restored(id, string(verdict, "passageId"),
                                string(verdict, "quelleId"), string(verdict, "quelleUrl"), key,
                                EvidenceVerdict.Kind.valueOf(string(verdict, "urteilModell")), holds,
                                string(verdict, "zitat"), string(verdict, "grund"), string(verdict, "modell"),
                                verdict.get("runde").getAsInt(), verdict.get("zeit").getAsLong()));
                    }
                }
                verdicts.put(id, list);
            }
        }
        JsonElement chars = json.get("passagenZeichen");
        return new KeptVerdicts(string(json, "modellKennung"), string(json, "pruefRegeln"),
                chars == null || !chars.isJsonPrimitive() ? 0 : chars.getAsInt(), wording, verdicts);
    }

    /** SHA-256 of a text in UTF-8, hex. */
    static String sha256(String text) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) {
                hex.append(String.format("%02x", b & 0xff));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is part of every Java platform", impossible);
        }
    }

    private static String string(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString().trim();
    }
}
