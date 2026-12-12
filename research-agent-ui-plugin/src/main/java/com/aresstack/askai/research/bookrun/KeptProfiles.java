package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.runtime.sourcerating.SourceRater;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.sourcerating.SourceRatingLog;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The source profiles (Quellensteckbriefe) of a finished book run, kept for the next run that takes its outline
 * ({@link KeptOutline}): the closing run of 12.12.2026 drew every profile anew after a follow-up research, and the
 * second book's profile placed a whole source outside the fence that the first book's profile had placed inside, with
 * the same mission, the same fence and the same text; three questions lost that source. The same source must not be
 * inside the fence in one run and outside in the next. A run that takes the outline takes the profile of every source
 * whose request is unchanged ({@link SourceRater#request}: address, title, the start of the text, the headings, the
 * fence and the rules), and asks the model only for new or changed sources. A kept verdict of direct evidence still
 * holds its passage inside ({@link BookRun#heldByDirectEvidence}) where a profile is drawn anew.
 *
 * <p>Stored beside the run's {@code ergebnis.json} as {@value #FILE}, written with it; {@code ergebnis.json} names the
 * file's SHA-256 ({@code lauf.quellensteckbriefe}), so profiles that do not belong to the last result are never taken.
 * The file holds the identity of the model the platform bound to the research model's slot ({@code modellKennung}),
 * the fingerprint of the rating's fixed rules ({@link SourceRater#rules}), and per source the fingerprint of its whole
 * request and the raw profile (kind, self-interest, legal space, date, publisher, the fence verdict and the parts
 * outside, as the source rating's log writes it, {@link SourceRatingLog#line}); the tier of a source is derived from
 * the profile when the run reads, not stored. A failed profile is not kept: its source is asked again. Immutable.</p>
 */
public final class KeptProfiles {

    /** The file beside {@code ergebnis.json}. */
    public static final String FILE = "quellensteckbriefe.json";
    /** The key in the block {@code lauf} of {@code ergebnis.json} that holds the SHA-256 of {@value #FILE}. */
    public static final String CHECKSUM_KEY = "quellensteckbriefe";

    /** A kept profile: the fingerprint of the request it answered, and the profile. */
    public static final class Kept {
        private final String request;
        private final SourceRating profile;

        Kept(String request, SourceRating profile) {
            this.request = request == null ? "" : request;
            this.profile = profile;
        }

        /** The SHA-256 of the whole request the profile answered ({@link SourceRater#request}). */
        public String getRequest() {
            return request;
        }

        public SourceRating getProfile() {
            return profile;
        }
    }

    private final String boundModel;
    private final String rules;
    /** source id to its kept profile, in the order of the basket */
    private final Map<String, Kept> profiles;

    KeptProfiles(String boundModel, String rules, Map<String, Kept> profiles) {
        this.boundModel = boundModel == null ? "" : boundModel.trim();
        this.rules = rules == null ? "" : rules;
        this.profiles = Collections.unmodifiableMap(new LinkedHashMap<String, Kept>(profiles));
    }

    /**
     * The profiles a run keeps for the next: its own valid ones with the fingerprint of their request, then those of
     * the profiles it took over ({@code earlier}) whose source was not in this run's basket (a source still without
     * passages may come back with the same text).
     *
     * @param profiles   the run's profiles by source id ({@link BookRun.Opening#getProfiles()})
     * @param requests   the fingerprint of each source's request ({@link BookRun.Opening#getProfileRequests()})
     * @param earlier    the profiles the run took from the last one; empty for none
     * @param boundModel the identity of the model bound to the research model's slot; {@code ""} when unknown
     * @param language   the language of the run (the rules depend on it)
     */
    static KeptProfiles of(Map<String, SourceRating> profiles, Map<String, String> requests,
                           Map<String, Kept> earlier, String boundModel, String language) {
        Map<String, Kept> out = new LinkedHashMap<String, Kept>();
        for (Map.Entry<String, SourceRating> profile : profiles.entrySet()) {
            String request = requests.get(profile.getKey());
            if (profile.getValue() != null && profile.getValue().isOk() && request != null && !request.isEmpty()) {
                out.put(profile.getKey(), new Kept(request, profile.getValue()));
            }
        }
        if (earlier != null) {
            for (Map.Entry<String, Kept> kept : earlier.entrySet()) {
                if (!profiles.containsKey(kept.getKey()) && !out.containsKey(kept.getKey())) {
                    out.put(kept.getKey(), kept.getValue());
                }
            }
        }
        return new KeptProfiles(boundModel, rules(language), out);
    }

    /** The fingerprint of the rating's fixed rules in a language: SHA-256 of {@link SourceRater#rules}. */
    static String rules(String language) {
        return KeptVerdicts.sha256(SourceRater.rules(language));
    }

    /** The fingerprint of one source's whole request ({@link SourceRater#request}). */
    static String request(String request) {
        return KeptVerdicts.sha256(request);
    }

    /** The identity of the model bound to the research model's slot; {@code ""} when the host could not tell. */
    public String getBoundModel() {
        return boundModel;
    }

    /** The kept profiles by source id. */
    public Map<String, Kept> getProfiles() {
        return profiles;
    }

    public int size() {
        return profiles.size();
    }

    /**
     * Why these profiles do not hold for a run, in German, or {@code ""} when they do: the model is not known to be
     * the same (its identity is unknown in either run, or differs), or the rules of the rating changed with a new
     * version of the program.
     */
    public String whyNot(String boundModel, String language) {
        String bound = boundModel == null ? "" : boundModel.trim();
        if (this.boundModel.isEmpty() || bound.isEmpty() || !this.boundModel.equals(bound)) {
            return "Das Modell der Quellensteckbriefe ist nicht sicher dasselbe wie im letzten Lauf.";
        }
        if (!this.rules.equals(rules(language))) {
            return "Die Vorgaben der Quellensteckbriefe haben sich mit einer neuen Programmversion geändert.";
        }
        return "";
    }

    /** The text of {@value #FILE}. */
    public String toJsonText() {
        JsonObject json = new JsonObject();
        json.addProperty("modellKennung", boundModel);
        json.addProperty("steckbriefRegeln", rules);
        JsonArray sources = new JsonArray();
        for (Map.Entry<String, Kept> entry : profiles.entrySet()) {
            JsonObject source = new JsonObject();
            source.addProperty("quelleId", entry.getKey());
            source.addProperty("anfrage", entry.getValue().getRequest());
            source.add("steckbrief", JsonParser.parseString(SourceRatingLog.line(entry.getValue().getProfile())));
            sources.add(source);
        }
        json.add("quellen", sources);
        return new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(json);
    }

    /**
     * The profiles of the last finished run in a book run folder.
     *
     * @param checksum the SHA-256 {@code ergebnis.json} names for them ({@link #CHECKSUM_KEY}); {@code ""} when it
     *                 names none
     * @return {@code null} when there is no such file, the result names none, or the file is not the one it names
     * @throws IOException when the file cannot be read or is no valid record
     */
    public static KeptProfiles read(File folder, String checksum) throws IOException {
        File file = new File(folder, FILE);
        if (checksum == null || checksum.trim().isEmpty() || !file.isFile()) {
            return null;
        }
        String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
        if (!KeptVerdicts.sha256(text).equals(checksum.trim())) {
            return null; // profiles of another run than the last result: never taken
        }
        try {
            JsonElement parsed = JsonParser.parseString(text);
            if (parsed == null || !parsed.isJsonObject()) {
                throw new IOException(file + " holds no JSON object");
            }
            return fromJson(parsed.getAsJsonObject());
        } catch (IOException broken) {
            throw broken;
        } catch (RuntimeException broken) {
            // unparsable JSON, a missing field, an unknown class: the record is no valid one
            throw new IOException(file + " is no valid record of source profiles: " + broken, broken);
        }
    }

    /**
     * The SHA-256 {@code ergebnis.json} of a book run folder names for its profiles; {@code ""} when it names none or
     * there is no result.
     */
    public static String checksumOf(File folder) throws IOException {
        return KeptVerdicts.checksumIn(folder, CHECKSUM_KEY);
    }

    static KeptProfiles fromJson(JsonObject json) throws IOException {
        Map<String, Kept> profiles = new LinkedHashMap<String, Kept>();
        JsonElement sources = json.get("quellen");
        if (sources != null && sources.isJsonArray()) {
            for (JsonElement s : sources.getAsJsonArray()) {
                JsonObject source = s.getAsJsonObject();
                String id = string(source, "quelleId");
                String request = string(source, "anfrage");
                JsonElement line = source.get("steckbrief");
                if (id.isEmpty() || request.isEmpty() || line == null || !line.isJsonObject()
                        || profiles.containsKey(id)) {
                    throw new IllegalArgumentException("a source without id, request or profile, or twice: " + id);
                }
                SourceRating profile = SourceRatingLog.parse(line.toString());
                if (!profile.isOk() || !profile.getSourceId().equals(id)) {
                    throw new IllegalArgumentException("a kept profile that failed or names another source: " + id);
                }
                profiles.put(id, new Kept(request, profile));
            }
        }
        return new KeptProfiles(string(json, "modellKennung"), string(json, "steckbriefRegeln"), profiles);
    }

    private static String string(JsonObject json, String key) {
        JsonElement value = json.get(key);
        return value == null || !value.isJsonPrimitive() ? "" : value.getAsString().trim();
    }
}
