package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.runtime.sourcerating.SourceRater;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.sourcerating.SourceRatingLog;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/** The record of the source profiles a run keeps for the next run that takes its outline. */
public class KeptProfilesTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void aRunKeepsItsOwnValidProfilesWithTheirRequestThenTheTakenOnesOfSourcesNotInItsBasket()
            throws Exception {
        Map<String, SourceRating> profiles = new LinkedHashMap<String, SourceRating>();
        profiles.put("s1", profile("s1", "https://a.example/1", "INNEN"));
        profiles.put("s2", failed("s2", "https://b.example/2"));
        profiles.put("s3", profile("s3", "https://c.example/3", "AUSSEN"));
        profiles.put("s4", profile("s4", "https://d.example/4", "INNEN"));
        Map<String, String> requests = new LinkedHashMap<String, String>();
        requests.put("s1", "r1");
        requests.put("s2", "r2");
        requests.put("s3", "r3");
        // s4 has no request: a profile without one is never taken again
        Map<String, KeptProfiles.Kept> earlier = new LinkedHashMap<String, KeptProfiles.Kept>();
        earlier.put("s1", new KeptProfiles.Kept("r1-alt", profile("s1", "https://a.example/1", "AUSSEN")));
        earlier.put("s9", new KeptProfiles.Kept("r9", profile("s9", "https://e.example/9", "GEMISCHT")));

        KeptProfiles kept = KeptProfiles.of(profiles, requests, earlier, "m-1", "de");

        assertEquals(Arrays.asList("s1", "s3", "s9"), new java.util.ArrayList<String>(kept.getProfiles().keySet()));
        assertEquals("this run's profile and request stand", "r1", kept.getProfiles().get("s1").getRequest());
        assertEquals(SourceRating.Relation.INNEN,
                kept.getProfiles().get("s1").getProfile().getFit().getRelation());
        assertEquals("a source not in this basket keeps its profile", "r9",
                kept.getProfiles().get("s9").getRequest());
        assertEquals("m-1", kept.getBoundModel());
        assertEquals(2, KeptProfiles.of(profiles, requests, null, "m-1", "de").size());
    }

    @Test
    public void theRecordReadsBackWithTheRawProfileOnlyWhenTheResultNamesIt() throws IOException {
        Map<String, SourceRating> profiles = new LinkedHashMap<String, SourceRating>();
        profiles.put("s1", profile("s1", "https://a.example/1", "GEMISCHT"));
        KeptProfiles kept = KeptProfiles.of(profiles, Collections.singletonMap("s1", "r1"),
                Collections.<String, KeptProfiles.Kept>emptyMap(), "m-1", "de");
        File folder = temp.newFolder();
        String text = kept.toJsonText();
        Files.write(new File(folder, KeptProfiles.FILE).toPath(), text.getBytes(StandardCharsets.UTF_8));

        assertNull("no result names it", KeptProfiles.read(folder, KeptProfiles.checksumOf(folder)));
        result(folder, KeptVerdicts.sha256(text));
        assertEquals(KeptVerdicts.sha256(text), KeptProfiles.checksumOf(folder));
        KeptProfiles back = KeptProfiles.read(folder, KeptProfiles.checksumOf(folder));
        assertEquals(1, back.size());
        assertEquals("r1", back.getProfiles().get("s1").getRequest());
        SourceRating again = back.getProfiles().get("s1").getProfile();
        assertEquals(SourceRatingLog.line(profiles.get("s1")), SourceRatingLog.line(again));
        assertEquals(SourceRating.Relation.GEMISCHT, again.getFit().getRelation());
        assertEquals(Collections.singletonList("Preise"), again.getFit().getOutsideParts());
        assertEquals(SourceRating.SelfInterest.JA, again.getSelfInterest());
        assertEquals("", back.whyNot("m-1", "de"));
        assertEquals(text, back.toJsonText());

        assertNull("another record than the result names", KeptProfiles.read(folder, KeptVerdicts.sha256("x")));
        Files.write(new File(folder, KeptProfiles.FILE).toPath(), "{\"quellen\":[{\"quelleId\":\"s1\"}]}"
                .getBytes(StandardCharsets.UTF_8));
        try {
            KeptProfiles.read(folder, KeptVerdicts.sha256("{\"quellen\":[{\"quelleId\":\"s1\"}]}"));
            fail("a source without request and profile is no valid record");
        } catch (IOException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("no valid record of source profiles"));
        }
    }

    @Test
    public void aFailedProfileOrOneOfAnotherSourceIsNoValidRecord() {
        for (String line : Arrays.asList(SourceRatingLog.line(failed("s1", "https://a.example/1")),
                SourceRatingLog.line(profile("s2", "https://a.example/2", "INNEN")))) {
            JsonObject json = JsonParser.parseString("{\"modellKennung\":\"m-1\",\"quellen\":[{\"quelleId\":\"s1\","
                    + "\"anfrage\":\"r1\",\"steckbrief\":" + line + "}]}").getAsJsonObject();
            try {
                KeptProfiles.fromJson(json);
                fail("taken: " + line);
            } catch (IOException | IllegalArgumentException expected) {
                // the record is refused
            }
        }
    }

    @Test
    public void theProfilesHoldOnlyForTheSameModelAndTheSameRules() {
        KeptProfiles kept = new KeptProfiles("m-1", KeptProfiles.rules("de"),
                Collections.<String, KeptProfiles.Kept>emptyMap());
        assertEquals("", kept.whyNot("m-1", "de"));
        assertEquals(" m-1 ", "", kept.whyNot(" m-1 ", "de"));
        String model = "Das Modell der Quellensteckbriefe ist nicht sicher dasselbe wie im letzten Lauf.";
        assertEquals(model, kept.whyNot("m-2", "de"));
        assertEquals(model, kept.whyNot("", "de"));
        assertEquals(model, kept.whyNot(null, "de"));
        assertEquals(model, new KeptProfiles("", KeptProfiles.rules("de"),
                Collections.<String, KeptProfiles.Kept>emptyMap()).whyNot("", "de"));
        assertEquals("Die Vorgaben der Quellensteckbriefe haben sich mit einer neuen Programmversion geändert.",
                kept.whyNot("m-1", "en"));
        assertFalse(KeptProfiles.rules("de").equals(KeptProfiles.rules("en")));
        assertEquals(KeptVerdicts.sha256(SourceRater.rules("de")), KeptProfiles.rules("de"));
    }

    /** A valid profile of a source with a fence verdict, as the rating's log writes it. */
    static SourceRating profile(String id, String url, String fence) {
        try {
            return SourceRatingLog.parse("{\"v\":1,\"art\":\"quelle\",\"quelleId\":\"" + id + "\",\"adresse\":\""
                    + url + "\",\"domain\":\"" + java.net.URI.create(url).getHost() + "\",\"titel\":\"Titel " + id
                    + "\",\"quellenart\":\"HERSTELLER_HANDEL\",\"rechtsraum\":\"DE\",\"datum\":\"2024-03\","
                    + "\"eigeninteresse\":\"JA\",\"anbieter\":\"Anbieter\",\"grund\":\"Grund.\",\"modell\":\"m\","
                    + "\"zeit\":\"2026-12-12T01:00:00Z\",\"status\":\"OK\",\"fehler\":\"\",\"beispiel\":\"" + id
                    + "\",\"rohantworten\":[\"{}\"],\"gegenstand\":\"Balkonkraftwerke\",\"zaun\":\"" + fence
                    + "\",\"aussenTeile\":[\"Preise\"]}");
        } catch (SourceRatingLog.NewerVersionException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** A failed profile: no fence verdict, nothing to keep. */
    static SourceRating failed(String id, String url) {
        try {
            return SourceRatingLog.parse("{\"v\":1,\"art\":\"quelle\",\"quelleId\":\"" + id + "\",\"adresse\":\""
                    + url + "\",\"domain\":\"x\",\"titel\":\"\",\"quellenart\":\"\",\"rechtsraum\":\"\","
                    + "\"datum\":\"\",\"eigeninteresse\":\"\",\"anbieter\":\"\",\"grund\":\"\",\"modell\":\"m\","
                    + "\"zeit\":\"2026-12-12T01:00:00Z\",\"status\":\"FEHLER\",\"fehler\":\"kaputt\","
                    + "\"beispiel\":\"" + id + "\",\"rohantworten\":[]}");
        } catch (SourceRatingLog.NewerVersionException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static void result(File folder, String checksum) throws IOException {
        JsonObject run = new JsonObject();
        run.addProperty(KeptProfiles.CHECKSUM_KEY, checksum);
        JsonObject result = new JsonObject();
        result.add("lauf", run);
        Files.write(new File(folder, KeptOutline.FILE).toPath(), result.toString().getBytes(StandardCharsets.UTF_8));
    }
}
