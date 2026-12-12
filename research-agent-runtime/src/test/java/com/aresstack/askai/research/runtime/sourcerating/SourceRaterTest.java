package com.aresstack.askai.research.runtime.sourcerating;

import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.runtime.inference.ResearchModelSlots;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** Component 16: one call per source group, a fixed schema, one repair attempt, FEHLER instead of a guess. */
public class SourceRaterTest {

    static final Clock CLOCK = Clock.fixed(Instant.parse("2026-11-21T22:00:00Z"), ZoneOffset.UTC);

    /** A chat from a script: the first host marker found in the prompt picks the answer; thread-safe. */
    static final class Script implements MainModelChat {
        final Map<String, List<String>> byMarker = new LinkedHashMap<String, List<String>>();
        final AtomicInteger calls = new AtomicInteger();
        final List<List<ChatMessage>> requests = Collections.synchronizedList(new ArrayList<List<ChatMessage>>());
        final List<String> schemas = Collections.synchronizedList(new ArrayList<String>());
        volatile double temperature = -1;
        volatile int tokens;
        volatile boolean down;
        volatile CyclicBarrier barrier;

        /** Answers in order for prompts holding the marker; the last one repeats; {@code null} is a failed call. */
        Script answer(String marker, String... answers) {
            byMarker.put(marker, Arrays.asList(answers));
            return this;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return completeJson(messages, temperature, maxOutputTokens, null);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            calls.incrementAndGet();
            requests.add(new ArrayList<ChatMessage>(messages));
            schemas.add(schemaJson);
            this.temperature = temperature;
            this.tokens = maxOutputTokens;
            CyclicBarrier wait = barrier;
            if (wait != null) {
                try {
                    wait.await(5, TimeUnit.SECONDS);
                } catch (Exception notParallel) {
                    return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "not parallel");
                }
            }
            if (down) {
                return MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "model down");
            }
            String prompt = messages.get(1).getContent();
            int asked = (messages.size() - 2) / 2;
            for (Map.Entry<String, List<String>> entry : byMarker.entrySet()) {
                if (prompt.contains(entry.getKey())) {
                    List<String> answers = entry.getValue();
                    String answer = answers.get(Math.min(asked, answers.size() - 1));
                    return answer == null ? MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT, "slow")
                            : MainModelChatResult.ok(answer);
                }
            }
            return MainModelChatResult.ok(rating("Unbekannt", "SONSTIGE", "OHNE", "UNKLAR", ""));
        }

        @Override
        public String modelName() {
            return "slot phase.research.sources";
        }
    }

    static String rating(String publisher, String kind, String jurisdiction, String selfInterest, String date) {
        JsonObject o = new JsonObject();
        o.addProperty("anbieter", publisher);
        o.addProperty("grund", "Grund zu " + publisher + ".");
        o.addProperty("quellenart", kind);
        o.addProperty("rechtsraum", jurisdiction);
        o.addProperty("eigeninteresse", selfInterest);
        o.addProperty("datum", date);
        return o.toString();
    }

    static SourceSample sample(String id, String address, String title, String passage) {
        return new SourceSample(id, address, title, "", passage);
    }

    private static SourceRater rater(Script chat, KnownDomains known, int parallel) {
        return new SourceRater(chat, known, "de", new SourceRater.Options(parallel, 200), null, CLOCK);
    }

    private static final String DGUV_ANSWER = rating("Deutsche Gesetzliche Unfallversicherung",
            "BEHOERDE_UNFALLVERSICHERUNG", "DE", "NEIN", "2024-03");

    @Test
    public void oneCallWithTheSchemaAndTheSuggestion() {
        Script chat = new Script().answer("dguv.de", DGUV_ANSWER);
        StringBuilder longText = new StringBuilder();
        for (int i = 0; i < 40; i++) {
            longText.append("Wearables im Arbeitsschutz. ");
        }

        SourceRating rating = rater(chat, KnownDomains.shipped(), 1).rate(sample("source-1",
                "https://www.dguv.de/ifa/fachinfos/wearables/index.jsp", "Wearables  im\nArbeitsschutz",
                longText.toString()));

        assertEquals(1, chat.calls.get());
        assertEquals(0.0, chat.temperature, 0);
        assertEquals(400, chat.tokens);
        JsonObject schema = JsonParser.parseString(chat.schemas.get(0)).getAsJsonObject();
        assertEquals("[\"anbieter\",\"grund\",\"quellenart\",\"rechtsraum\",\"eigeninteresse\",\"datum\"]",
                schema.get("required").toString());
        assertFalse(schema.get("additionalProperties").getAsBoolean());
        assertEquals(9, schema.getAsJsonObject("properties").getAsJsonObject("quellenart").getAsJsonArray("enum")
                .size());
        List<ChatMessage> messages = chat.requests.get(0);
        assertEquals(SourceRater.SYSTEM_DE, messages.get(0).getContent());
        String prompt = messages.get(1).getContent();
        assertTrue(prompt.startsWith("Adresse: https://www.dguv.de/ifa/fachinfos/wearables/index.jsp\n"
                + "Domain: dguv.de\nTitel: Wearables im Arbeitsschutz\nAnfang des Textes:\n"));
        assertTrue("the passage is cut at 200 characters", prompt.contains("Arbeitsschutz. Wear …\n"));
        assertTrue(prompt.contains("Hinweis aus der Liste bekannter Anbieter: dguv.de = BEHOERDE_UNFALLVERSICHERUNG, "
                + "DE (Deutsche Gesetzliche Unfallversicherung). Übernimm das nur, wenn die Seite dazu passt."));
        assertTrue(prompt.endsWith("\"eigeninteresse\" und \"datum\"."));

        assertTrue(rating.isOk());
        assertEquals("source-1", rating.getSourceId());
        assertEquals("dguv.de", rating.getHost());
        assertEquals(SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG, rating.getKind());
        assertEquals(SourceRating.Jurisdiction.DE, rating.getJurisdiction());
        assertEquals(SourceRating.SelfInterest.NEIN, rating.getSelfInterest());
        assertEquals("2024-03", rating.getDate());
        assertEquals("Deutsche Gesetzliche Unfallversicherung", rating.getPublisher());
        assertEquals("Grund zu Deutsche Gesetzliche Unfallversicherung.", rating.getReason());
        assertEquals("dguv.de", rating.getSuggestion().getDomain());
        assertEquals("slot phase.research.sources", rating.getModel());
        assertEquals("2026-11-21T22:00:00Z", rating.getTime());
        assertEquals(Arrays.asList(DGUV_ANSWER), rating.getAnswers());
        assertFalse(rating.needsAttribution());
        assertEquals(ResearchModelSlots.PHASE_RESEARCH_SOURCES, SourceRater.ROLE.getSlot());
    }

    @Test
    public void withoutTheListThereIsNoSuggestion() {
        Script chat = new Script().answer("dguv.de", DGUV_ANSWER);

        SourceRating rating = rater(chat, KnownDomains.none(), 1).rate(sample("source-1", "https://dguv.de/x", "",
                ""));

        String prompt = chat.requests.get(0).get(1).getContent();
        assertFalse(prompt.contains("Hinweis aus der Liste"));
        assertTrue(prompt.contains("Titel: (keiner)\nAnfang des Textes:\n(kein Text)"));
        assertNull(rating.getSuggestion());
        assertTrue(rating.isOk());
    }

    @Test
    public void anInvalidAnswerGetsOneRepairAttempt() {
        String bad = "{\"anbieter\":\"Firma\",\"grund\":\"x\",\"quellenart\":\"BLOG\",\"rechtsraum\":\"DE\","
                + "\"eigeninteresse\":\"JA\",\"datum\":\"\"}";
        String good = rating("Wearable GmbH", "HERSTELLER_HANDEL", "OHNE", "JA", "");
        Script chat = new Script().answer("wearable-firma.com", bad, good);

        SourceRating rating = rater(chat, KnownDomains.none(), 1).rate(sample("source-2",
                "https://wearable-firma.com/blog/smartwatch", "Smartwatch für Monteure", "Unsere Uhr ..."));

        assertEquals(2, chat.calls.get());
        List<ChatMessage> second = chat.requests.get(1);
        assertEquals(4, second.size());
        assertEquals(bad, second.get(2).getContent());
        assertTrue(second.get(3).getContent().startsWith("Deine Antwort war ungültig: \"quellenart\" missing or not "
                + "one of the allowed values"));
        assertTrue(rating.isOk());
        assertEquals(SourceRating.Kind.HERSTELLER_HANDEL, rating.getKind());
        assertTrue(rating.needsAttribution());
        assertEquals(Arrays.asList(bad, good), rating.getAnswers());
    }

    @Test
    public void twoFailedCallsGiveFehlerNotAGuess() {
        Script chat = new Script();
        chat.down = true;

        SourceRating rating = rater(chat, KnownDomains.shipped(), 1).rate(sample("source-1",
                "https://www.dguv.de/x", "DGUV", "Text"));

        assertEquals(2, chat.calls.get());
        assertFalse(rating.isOk());
        assertEquals(SourceRating.Status.FEHLER, rating.getStatus());
        assertNull(rating.getKind());
        assertTrue(rating.getProblem(), rating.getProblem().startsWith("model call failed (TIMEOUT)"));
        assertEquals(Arrays.asList("", ""), rating.getAnswers());
        assertEquals("the suggestion stays recorded", "dguv.de", rating.getSuggestion().getDomain());
    }

    @Test
    public void wordsAreReadLenientlyAndAWrongDateIsDropped() {
        String answer = "{\"anbieter\":\"BAuA\",\"grund\":\"Bundesanstalt.\",\"quellenart\":\"behörde "
                + "unfallversicherung\",\"rechtsraum\":\"de\",\"eigeninteresse\":\"nein\",\"datum\":\"17.05.2023\"}";
        Script chat = new Script().answer("baua.de", answer);

        SourceRating rating = rater(chat, KnownDomains.none(), 1).rate(sample("source-5",
                "https://www.baua.de/DE/Angebote/2023/05/wearables.html", "Wearables", "Text"));

        assertTrue(rating.isOk());
        assertEquals(SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG, rating.getKind());
        assertEquals("the model's date is no JJJJ-MM-TT; the address shows a month", "2023-05", rating.getDate());
    }

    /** Review of PR #266: without the schema a transport may drop publisher or reason; such an answer is no rating. */
    @Test
    public void publisherAndReasonMustBeThereAsText() {
        String valid = "\"quellenart\":\"HERSTELLER_HANDEL\",\"rechtsraum\":\"DE\",\"eigeninteresse\":\"NEIN\"";
        for (String answer : new String[]{"{" + valid + "}", "{\"anbieter\":\"A\"," + valid + "}",
                "{\"anbieter\":{},\"grund\":\"x\"," + valid + "}",
                "{\"anbieter\":\"A\",\"grund\":\" \"," + valid + "}"}) {
            assertEquals(answer, "\"anbieter\" and \"grund\" must be texts, \"grund\" not empty",
                    SourceRater.parse(answer).problem);
        }
        assertEquals("an empty publisher is allowed", "",
                SourceRater.parse("{\"anbieter\":\"\",\"grund\":\"x\"," + valid + "}").problem);
    }

    /**
     * The Hanse book of 11.12.2026 listed a museum's calendar page as "19.11.1367" and a page on customs books as
     * "1371": the model gave the date of the event the page is about. A date before 1900 or after the day of the
     * rating is none; the address may still show one.
     */
    @Test
    public void aDateOfWhatThePageIsAboutIsNoDateOfTheSource() {
        Script chat = new Script()
                .answer("kalenderblatt", rating("Museum", "SONSTIGE", "OHNE", "NEIN", "1367-11-19"))
                .answer("pfundzoll", rating("Museum", "SONSTIGE", "OHNE", "NEIN", "1371"))
                .answer("zukunft", rating("Blog", "SONSTIGE", "OHNE", "NEIN", "2027-01"))
                .answer("adresse", rating("Zeitung", "FACHPRESSE", "DE", "NEIN", "1356"));
        SourceRater rater = rater(chat, KnownDomains.none(), 1);

        assertEquals("", rater.rate(sample("s15", "https://museum.example/kalenderblatt", "1367", "Text")).getDate());
        assertEquals("", rater.rate(sample("s49", "https://museum.example/pfundzoll", "Zollbücher", "Text"))
                .getDate());
        assertEquals("after the day of the rating", "",
                rater.rate(sample("s7", "https://blog.example/zukunft", "Ausblick", "Text")).getDate());
        assertEquals("the address shows the date", "2023-05",
                rater.rate(sample("s8", "https://zeitung.example/2023/05/adresse", "Artikel", "Text")).getDate());
        String prompt = chat.requests.get(0).get(1).getContent();
        assertTrue(prompt, prompt.contains("sonst leer. Nicht das Datum eines Ereignisses oder Zeitraums, von dem der "
                + "Text handelt.\n"));
        String english = SourceRater.prompt(sample("s1", "https://a.example/x", "T", "Text"), null, 200, false);
        assertTrue(english, english.contains("else empty. Not the date of an event or period the text is about.\n"));
    }

    @Test
    public void aDateIsKeptBetween1900AndTheDayOfTheRating() {
        String at = "2026-11-21T22:00:00Z";
        for (String kept : new String[]{"1900", "1999-12", "2024-02-29", "2026-11", "2026-11-21",
                "2026-11-22"}) {
            assertEquals(kept, kept, SourceRater.plausible(kept, at));
        }
        for (String none : new String[]{"1899", "1367-11-19", "2026-11-23", "2026-12", "2027", "2024-13",
                "2023-02-29", "2024-00", "", "17.05.2023", "2024-3"}) {
            assertEquals(none, "", SourceRater.plausible(none, at));
        }
        assertEquals("an address with a date after the rating", "",
                SourceRater.sourceDate("", "https://x.de/2099/01/artikel", at));
        assertEquals("2023-05", SourceRater.sourceDate("1371", "https://x.de/2023/05/artikel", at));
        assertEquals("2024", SourceRater.sourceDate("2024", "https://x.de/2023/05/artikel", at));
        assertEquals("no time of the rating: today is the end", "1990", SourceRater.plausible("1990", ""));
    }

    @Test
    public void datesFromAddresses() {
        assertEquals("2021-11-03", SourceRater.dateOf("https://x.de/news-2021-11-03.html"));
        assertEquals("2024-02-29", SourceRater.dateOf("https://x.de/2024/02/29/artikel"));
        assertEquals("2023-05", SourceRater.dateOf("https://x.de/2023/05/artikel"));
        assertEquals("a year alone is a document number as often as a date", "",
                SourceRater.dateOf("https://x.de/DIN-EN-ISO-9241-210-2019.pdf"));
        assertEquals("", SourceRater.dateOf(null));
    }

    @Test
    public void oneCallPerHostAndTheVerdictIsCopied() {
        Script chat = new Script().answer("dguv.de", DGUV_ANSWER)
                .answer("wearable-firma.com", rating("Wearable GmbH", "HERSTELLER_HANDEL", "OHNE", "JA", ""));
        List<SourceSample> sources = Arrays.asList(
                sample("source-1", "https://www.dguv.de/ifa/a.html", "DGUV A", "Text A"),
                sample("source-2", "https://wearable-firma.com/shop", "Shop", "Kaufen"),
                sample("source-3", "https://publikationen.dguv.de/2022/07/b.pdf", "DGUV B", "Text B"),
                sample("source-4", "https://dguv.de/c", "DGUV C", "Text C"));

        List<SourceRating> ratings = rater(chat, KnownDomains.shipped(), 2).rateAll(sources,
                Collections.<String, SourceRating>emptyMap());

        assertEquals("dguv.de and wearable-firma.com; publikationen.dguv.de is a host of its own", 3,
                chat.calls.get());
        assertEquals(4, ratings.size());
        SourceRating copy = ratings.get(3);
        assertEquals("source-4", copy.getSourceId());
        assertEquals("DGUV C", copy.getTitle());
        assertEquals("https://dguv.de/c", copy.getAddress());
        assertEquals("source-1", copy.getSampleId());
        assertEquals(SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG, copy.getKind());
        assertEquals("the date belongs to the page read, not to the group", "", copy.getDate());
        assertEquals("2024-03", ratings.get(0).getDate());
        assertEquals("publikationen.dguv.de", ratings.get(2).getHost());
        assertEquals("source-3", ratings.get(2).getSampleId());
        assertEquals(SourceRating.Kind.HERSTELLER_HANDEL, ratings.get(1).getKind());
    }

    @Test
    public void aGroupIsReadFromItsFirstSourceWithText() {
        Script chat = new Script().answer("Text B", DGUV_ANSWER);
        List<SourceSample> sources = Arrays.asList(
                sample("source-1", "https://dguv.de/leer", "Ohne Text", "  "),
                sample("source-2", "https://dguv.de/b", "Mit Text", "Text B"),
                sample("source-3", "https://dguv.de/c", "Auch mit Text", "Text C"));

        List<SourceRating> ratings = rater(chat, KnownDomains.none(), 1).rateAll(sources,
                Collections.<String, SourceRating>emptyMap());

        assertEquals(1, chat.calls.get());
        assertTrue(chat.requests.get(0).get(1).getContent().contains("Titel: Mit Text\n"));
        assertEquals("source-2", ratings.get(0).getSampleId());
        assertEquals("source-1", ratings.get(0).getSourceId());
        assertEquals(SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG, ratings.get(0).getKind());
        assertEquals("source-2", ratings.get(1).getSampleId());
        assertEquals("2024-03", ratings.get(1).getDate());
        assertEquals("source-2", ratings.get(2).getSampleId());

        Script empty = new Script();
        List<SourceRating> withoutText = rater(empty, KnownDomains.none(), 1).rateAll(Arrays.asList(
                sample("source-8", "https://a.example/1", "Eins", ""),
                sample("source-9", "https://a.example/2", "Zwei", "")), Collections.<String, SourceRating>emptyMap());
        assertTrue("no source has text: the first is read", empty.requests.get(0).get(1).getContent()
                .contains("Titel: Eins\n"));
        assertEquals("source-8", withoutText.get(1).getSampleId());
    }

    @Test
    public void aValidEarlierRatingIsReusedAFailedOneIsAskedAgain() {
        Script chat = new Script().answer("dguv.de", DGUV_ANSWER)
                .answer("wearable-firma.com", rating("Wearable GmbH", "HERSTELLER_HANDEL", "OHNE", "JA", ""));
        SourceRater rater = rater(chat, KnownDomains.none(), 1);
        SourceRating earlierOk = rater.rate(sample("source-1", "https://dguv.de/a", "A", "Text"));
        chat.down = true;
        SourceRating earlierFailed = rater.rate(sample("source-2", "https://wearable-firma.com/a", "B", "Text"));
        chat.down = false;
        chat.calls.set(0);
        Map<String, SourceRating> existing = new HashMap<String, SourceRating>();
        existing.put("dguv.de", earlierOk);
        existing.put("wearable-firma.com", earlierFailed);

        List<SourceRating> ratings = rater.rateAll(Arrays.asList(
                sample("source-1", "https://dguv.de/a", "A", "Text"),
                sample("source-7", "https://dguv.de/b", "B", "Text"),
                sample("source-2", "https://wearable-firma.com/a", "B", "Text")), existing);

        assertEquals("only the failed host is asked again", 1, chat.calls.get());
        assertTrue(ratings.get(2).isOk());
        assertEquals("source-7", ratings.get(1).getSourceId());
        assertEquals(earlierOk.getReason(), ratings.get(1).getReason());
    }

    @Test
    public void afterThreeFailedGroupsInARowTheRestIsNotAsked() {
        Script chat = new Script();
        chat.down = true;
        List<SourceSample> sources = new ArrayList<SourceSample>();
        for (int i = 1; i <= 5; i++) {
            sources.add(sample("source-" + i, "https://host" + i + ".example.org/", "T" + i, "Text"));
        }

        List<SourceRating> ratings = rater(chat, KnownDomains.none(), 1).rateAll(sources,
                Collections.<String, SourceRating>emptyMap());

        assertEquals("three groups, two calls each", 6, chat.calls.get());
        for (SourceRating rating : ratings) {
            assertFalse(rating.isOk());
        }
        assertTrue(ratings.get(2).getProblem().startsWith("model call failed"));
        assertEquals("not asked: the model failed 3 groups in a row; last: " + ratings.get(2).getProblem(),
                ratings.get(3).getProblem());
    }

    @Test
    public void groupsAreRatedInParallel() {
        Script chat = new Script();
        chat.barrier = new CyclicBarrier(4);
        List<SourceSample> sources = new ArrayList<SourceSample>();
        for (int i = 1; i <= 4; i++) {
            sources.add(sample("source-" + i, "https://host" + i + ".example.org/", "T" + i, "Text"));
        }

        List<SourceRating> ratings = rater(chat, KnownDomains.none(), 4).rateAll(sources,
                Collections.<String, SourceRating>emptyMap());

        assertEquals("four calls waited for each other", 4, chat.calls.get());
        for (int i = 0; i < 4; i++) {
            assertTrue(ratings.get(i).isOk());
            assertEquals("in the given order", "source-" + (i + 1), ratings.get(i).getSourceId());
        }
    }

    @Test
    public void englishPrompts() {
        Script chat = new Script().answer("dguv.de", DGUV_ANSWER);

        new SourceRater(chat, KnownDomains.shipped(), "en", null, null).rate(sample("source-1", "https://dguv.de/x",
                "T", "Text"));

        assertEquals(SourceRater.SYSTEM_EN, chat.requests.get(0).get(0).getContent());
        String prompt = chat.requests.get(0).get(1).getContent();
        assertTrue(prompt.startsWith("Address: https://dguv.de/x\nDomain: dguv.de\nTitle: T\n"));
        assertTrue(prompt.contains("Hint from the list of known publishers: dguv.de"));
    }

    @Test
    public void withAFenceEverySourceIsProfiledOnItsOwnWithItsHeadings() throws Exception {
        String mixed = rating("Stadtwerke Nord", "HERSTELLER_HANDEL", "DE", "JA", "").replace("}",
                ",\"gegenstand\":\"Ladegeräte für Akku- und Netzgeräte.\",\"zaun\":\"GEMISCHT\","
                        + "\"aussenTeile\":[\"2.3 Netzgeräte\"]}");
        String inside = rating("Stadtwerke Nord", "HERSTELLER_HANDEL", "DE", "JA", "").replace("}",
                ",\"gegenstand\":\"Akkugeräte.\",\"zaun\":\"INNEN\",\"aussenTeile\":[\"ignoriert\"]}");
        Script chat = new Script().answer("Teil A", mixed).answer("Teil B", inside);
        ResearchFence fence = new ResearchFence("Ein Buch über Akkugeräte in der Werkstatt.", "",
                Arrays.asList("Ladegeräte"), Arrays.asList("Netzgeräte"), "Deutschland", "");
        SourceRater rater = new SourceRater(chat, KnownDomains.none(), "de", new SourceRater.Options(1, 200), null,
                CLOCK, fence);

        List<SourceRating> ratings = rater.rateAll(Arrays.asList(
                new SourceSample("s1", "https://nord.example/a", "Teil A", "", "Text A",
                        Arrays.asList("2.3 Netzgeräte", "3.1 Akkugeräte", "3.1 Akkugeräte", " ")),
                new SourceSample("s2", "https://nord.example/b", "Teil B", "", "Text B", null)),
                Collections.<String, SourceRating>emptyMap());

        assertEquals("two sources of one host are two calls with a fence", 2, chat.calls.get());
        assertEquals(800, chat.tokens);
        JsonObject schema = JsonParser.parseString(chat.schemas.get(0)).getAsJsonObject();
        assertTrue(schema.get("required").toString().endsWith("\"gegenstand\",\"zaun\",\"aussenTeile\"]"));
        String prompt = chat.requests.get(0).get(1).getContent();
        assertTrue(prompt.contains("Weidezaun des Buchs:\nBuchauftrag:\nEin Buch über Akkugeräte in der Werkstatt."));
        assertTrue(prompt.contains("Ausgeschlossen:\n- Netzgeräte\n"));
        assertTrue(prompt.contains("Räumlicher Rahmen: Deutschland\n"));
        assertTrue(prompt.contains("Überschriften der Quelle:\n- 2.3 Netzgeräte\n- 3.1 Akkugeräte\n\n"));
        assertFalse("the cards are the concept, not the fence", prompt.contains("- Akku\n"));
        String other = chat.requests.get(1).get(1).getContent();
        assertTrue(other.contains("Überschriften der Quelle: (keine)"));

        SourceRating first = ratings.get(0);
        assertEquals(SourceRating.Relation.GEMISCHT, first.getFit().getRelation());
        assertEquals("Ladegeräte für Akku- und Netzgeräte.", first.getFit().getSubject());
        assertEquals(Arrays.asList("2.3 Netzgeräte"), first.getFit().getOutsideParts());
        assertEquals(SourceRating.Relation.INNEN, ratings.get(1).getFit().getRelation());
        assertTrue("parts outside only for a mixed source", ratings.get(1).getFit().getOutsideParts().isEmpty());

        SourceRating again = SourceRatingLog.parse(SourceRatingLog.line(first));
        assertEquals(SourceRating.Relation.GEMISCHT, again.getFit().getRelation());
        assertEquals(Arrays.asList("2.3 Netzgeräte"), again.getFit().getOutsideParts());
        assertFalse(SourceRatingLog.parse(SourceRatingLog.line(rater(new Script(), KnownDomains.none(), 1)
                .rate(sample("s3", "https://x.example", "", "")))).getFit().isAsked());
    }

    @Test
    public void withAFenceAnAnswerWithoutTheRelationIsRepaired() {
        String plain = rating("Nord", "SONSTIGE", "OHNE", "UNKLAR", "");
        String full = plain.replace("}", ",\"gegenstand\":\"x\",\"zaun\":\"UNKLAR\",\"aussenTeile\":[]}");
        Script chat = new Script().answer("nord.example", plain, full);
        SourceRater rater = new SourceRater(chat, KnownDomains.none(), "de", new SourceRater.Options(1, 200), null,
                CLOCK, ResearchFence.of("Auftrag"));

        SourceRating rating = rater.rate(sample("s1", "https://nord.example/a", "T", "P"));

        assertEquals(2, chat.calls.get());
        assertTrue(rating.isOk());
        assertEquals(SourceRating.Relation.UNKLAR, rating.getFit().getRelation());
    }

    /**
     * The request of a source is what its first call sends (system prompt, prompt, schema, answer budget and
     * temperature): the same source with the same fence asks the same, another start of the text, other headings,
     * another title or another fence ask otherwise, and the rules are part of every request.
     */
    @Test
    public void theRequestOfASourceIsWhatItsFirstCallSends() {
        final List<String> sent = new ArrayList<String>();
        MainModelChat chat = new MainModelChat() {
            public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
                throw new UnsupportedOperationException();
            }

            public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature,
                                                    int maxOutputTokens, String schemaJson) {
                if (sent.isEmpty()) {
                    sent.add(messages.get(0).getContent() + "\n\n" + messages.get(1).getContent() + "\n\n" + schemaJson
                            + "\n\n" + maxOutputTokens + " " + temperature);
                }
                return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "test");
            }

            public String modelName() {
                return "m";
            }
        };
        SourceRater rater = new SourceRater(chat, KnownDomains.none(), "de", new SourceRater.Options(1, 200), null,
                CLOCK, ResearchFence.of("Auftrag: Regenwasser im Haus"));
        SourceSample sample = new SourceSample("s1", "https://nord.example/a", "Titel", "", "Der Anfang.",
                Arrays.asList("A", "A > B"));
        rater.rate(sample);
        assertEquals(sent.get(0), rater.request(sample));
        assertTrue(rater.request(sample).startsWith(SourceRater.SYSTEM_DE));
        assertTrue(rater.request(sample).contains(SourceRater.schema(true)));
        assertEquals(rater.request(sample), rater.request(new SourceSample("s2", "https://nord.example/a", "Titel",
                "", "Der Anfang.", Arrays.asList("A", "A > B"))));
        for (SourceSample other : Arrays.asList(
                new SourceSample("s1", "https://nord.example/a", "Titel", "", "Ein anderer Anfang.",
                        Arrays.asList("A", "A > B")),
                new SourceSample("s1", "https://nord.example/a", "Titel", "", "Der Anfang.",
                        Arrays.asList("A", "A > C")),
                new SourceSample("s1", "https://nord.example/a", "Anderer Titel", "", "Der Anfang.",
                        Arrays.asList("A", "A > B")),
                new SourceSample("s1", "https://nord.example/b", "Titel", "", "Der Anfang.",
                        Arrays.asList("A", "A > B")))) {
            assertFalse(other.toString(), rater.request(sample).equals(rater.request(other)));
        }
        assertFalse("another fence", rater.request(sample).equals(new SourceRater(chat, KnownDomains.none(), "de",
                new SourceRater.Options(1, 200), null, CLOCK, ResearchFence.of("Auftrag: Brunnen")).request(sample)));
        assertTrue(SourceRater.rules("de").startsWith(SourceRater.SYSTEM_DE));
        assertTrue(SourceRater.rules("en").startsWith(SourceRater.SYSTEM_EN));
        assertTrue(SourceRater.rules("de").contains(SourceRater.schema(true)));
        // the rules hold the instructions of the prompt, so a version that changes them changes the rules
        String request = rater.request(sample);
        String kinds = request.substring(request.indexOf("Quellenarten:"), request.indexOf("Weidezaun des Buchs:"));
        assertTrue(kinds.contains("Eigeninteresse:") && kinds.contains("Datum:"));
        assertTrue(kinds, SourceRater.rules("de").contains(kinds));
        String verdict = request.substring(request.indexOf("gegenstand: in einem Satz"),
                request.indexOf(SourceRater.schema(true)));
        assertTrue(verdict.contains("Im Zweifel UNKLAR, nie AUSSEN."));
        assertTrue(verdict, SourceRater.rules("de").contains(verdict));
        SourceRater english = new SourceRater(chat, KnownDomains.none(), "en", new SourceRater.Options(1, 200), null,
                CLOCK, ResearchFence.of("Mission: rainwater in the house"));
        String englishRequest = english.request(sample);
        String englishKinds = englishRequest.substring(englishRequest.indexOf("Kinds of source"),
                englishRequest.indexOf("Weidezaun (fence) of the book:"));
        assertTrue(englishKinds, SourceRater.rules("en").contains(englishKinds));
        assertFalse(SourceRater.rules("de").contains("Kinds of source"));
        assertFalse(SourceRater.rules("de").contains("Regenwasser"));
        // and the turn that asks again after an invalid answer
        assertTrue(SourceRater.rules("de").contains(SourceRater.again("", true)));
        assertTrue(SourceRater.rules("en").contains(SourceRater.again("", false)));
        assertEquals("Deine Antwort war ungültig: kein JSON\nAntworte noch einmal, nur mit dem JSON-Objekt.",
                SourceRater.again("kein JSON", true));
    }
}
