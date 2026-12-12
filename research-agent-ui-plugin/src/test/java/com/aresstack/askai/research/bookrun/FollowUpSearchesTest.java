package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.scope.TypedBlacklist;
import com.aresstack.askai.research.plan.SearchHygiene;
import com.aresstack.askai.research.plan.SearchKeywords;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * The searches of the follow-up research: the search planner writes them per open question, the hygiene keeps out
 * repeats and the blacklist, a question left without one gets a key-word search, and the record keeps which plan
 * entry belongs to which question.
 */
public class FollowUpSearchesTest {

    private static final String MISSION = "Ein Praxisbuch über smarte Schutzausrüstung auf Baustellen.";
    private static final String SUBJECT = "Smarte Schutzausrüstung";

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void withoutAModelEveryQuestionGetsOneSearchFromItsKeyWords() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0),
                OpenQuestionsTest.line("F001", "Wie genau ist die Funkortung von Helmen?", "BEANTWORTET", 3, 1));

        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());

        assertEquals(2, plan.getSearches().size());
        assertEquals(SearchKeywords.gapQuery("Welche Normen gelten für Exoskelette am Bau?", SUBJECT,
                Collections.<String>emptyList()), plan.getSearches().get(0).getQuery());
        assertEquals("F002", plan.getSearches().get(0).getQuestion().getId());
        assertEquals("F001", plan.getSearches().get(1).getQuestion().getId());
        assertEquals(FollowUpSearches.Origin.STICHWORTE, plan.getSearches().get(1).getOrigin());
        assertEquals(2, plan.count(FollowUpSearches.Origin.STICHWORTE));
        assertEquals(2, plan.questions());
        assertEquals("", plan.getModel());
        assertTrue(plan.getNotes().toString(), plan.getNotes().get(0).startsWith("Kein Modell für den Suchplaner"));
    }

    @Test
    public void aKeyWordSearchLeavesTheSubjectOutWhenTheQuestionNamesIt() throws IOException {
        OpenQuestions.Result open = open(OpenQuestionsTest.line("F016", "Welche Grenzwerte für die Körpertemperatur "
                + "werden durch Wearables auf Baustellen überwacht?", "NACHRECHERCHE", 0, 0));
        String title = "Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz";

        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION, title,
                Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());

        String query = plan.getSearches().get(0).getQuery();
        assertTrue(query, query.startsWith("Grenzwerte Körpertemperatur Wearables Baustellen"));
        assertFalse(query, query.contains("Datenschutz"));
        assertTrue(FollowUpSearches.anchored("Was kostet eine Zisterne im Garten?", "Eine Zisterne im Garten"));
        assertEquals("only the subject's word the question lacks", "Garten",
                FollowUpSearches.missingSubject("Was kostet eine Zisterne?", "Eine Zisterne im Garten",
                        Collections.<String>emptyList()));
        assertFalse("a word like \"welche\" names no subject",
                FollowUpSearches.anchored("Welche Normen gelten?", "Welche Wege führen nach Rom"));
    }

    /**
     * Review of PR #297: a question that shares only one of the title's narrowing words ("Datenschutz") still gets
     * the title's core ("Wearables Baustellen"), never the narrowing words; another ending of a core word counts as
     * named ("Baustelle"), a longer word does not ("Daten" is no "Datenschutz").
     */
    @Test
    public void aKeyWordSearchTakesTheTitlesCoreAndNeverItsNarrowingWords() throws IOException {
        String title = "Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz";
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F010", "Welche Anforderungen stellt die DSGVO an den Datenschutz von "
                        + "Beschäftigten?", "NACHRECHERCHE", 0, 0),
                OpenQuestionsTest.line("F011", "Wie warm wird ein Wearable auf der Baustelle im Sommer?", "OFFEN", 0,
                        0));

        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION, title,
                Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());

        String gdpr = searchOf(plan, "F010").getQuery();
        assertTrue(gdpr, gdpr.endsWith("Wearables Baustellen"));
        assertFalse(gdpr, gdpr.contains("Sicherheit") || gdpr.contains("Sensorik"));
        String warm = searchOf(plan, "F011").getQuery();
        assertFalse(warm, warm.contains("Baustellen") || warm.contains("Wearables"));
        assertEquals("Wearables auf Baustellen", FollowUpSearches.core(title));
        assertEquals("Regenwasser im Haus", FollowUpSearches.core("Regenwasser im Haus – Anlage und Pflichten"));
        assertEquals("Datenschutz", FollowUpSearches.missingSubject("Welche Daten sammelt ein Helm?",
                "Datenschutz am Bau", Collections.<String>emptyList()));
    }

    /**
     * A compound of a core word names it ("Regenwasseranlagen"). When the key-word search with the subject ran before
     * (an earlier follow-up research of the same run, or the workspace's own plan), a question that names a core word
     * itself takes its key words alone; one that names none gets no search, since a repeat finds nothing new.
     */
    @Test
    public void aKeyWordSearchThatRanBeforeGivesWayToTheQuestionsKeyWordsAlone() throws IOException {
        String title = "Regenwasser im eigenen Haus";
        assertEquals("eigenen Haus", FollowUpSearches.missingSubject("Welche Förderprogramme gibt es für "
                + "Regenwasseranlagen?", title, Collections.<String>emptyList()));
        assertEquals("the head of a compound names it too", "",
                FollowUpSearches.missingSubject("Wer haftet auf der Großbaustelle?", "Baustelle",
                        Collections.<String>emptyList()));
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F007", "Welche Förderprogramme gibt es für Regenwasseranlagen?",
                        "NACHRECHERCHE", 0, 0),
                OpenQuestionsTest.line("F003", "Muss ich die Anlage anzeigen, bevor sie in Betrieb geht?", "OFFEN",
                        0, 0));
        List<String> earlier = Arrays.asList("Förderprogramme gibt Regenwasseranlagen eigenen Haus",
                "muss Anlage anzeigen bevor Betrieb geht Regenwasser eigenen Haus");

        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION, title,
                earlier, TypedBlacklist.empty(), Collections.<String>emptyList());

        assertEquals(1, plan.getSearches().size());
        assertEquals("Förderprogramme gibt Regenwasseranlagen", searchOf(plan, "F007").getQuery());
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("F003 bekommt keine Suche: wiederholt die "
                + "Suche „muss Anlage anzeigen bevor Betrieb geht Regenwasser eigenen Haus“"));
    }

    @Test
    public void thePlannersSearchesComeFirstEveryQuestionOnceThenTheSecondOnes() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0),
                OpenQuestionsTest.line("F004", "Wer haftet bei einem Fehlalarm des Helms?", "OFFEN", 0, 0),
                OpenQuestionsTest.line("F001", "Wie genau ist die Funkortung von Helmen?", "BEANTWORTET", 3, 1));
        Map<String, String[]> script = new LinkedHashMap<String, String[]>();
        script.put("F002", new String[]{"DIN EN 17996 Exoskelett Norm", "Exoskelett Baustelle Normung DGUV"});
        script.put("F004", new String[]{"Haftung Fehlalarm Sicherheitshelm", "Produkthaftung smarter Helm Urteil"});
        script.put("F001", new String[]{"Funkortung Helm Genauigkeit Studie", "UWB Ortung Baustelle Messgenauigkeit"});
        Scripted chat = new Scripted(byQuestion(script));

        FollowUpSearches.Plan plan = new FollowUpSearches(chat, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());

        List<String> queries = queries(plan);
        assertEquals("first searches of all three, then the second ones of the open questions; one from one source",
                Arrays.asList("DIN EN 17996 Exoskelett Norm", "Haftung Fehlalarm Sicherheitshelm",
                        "Funkortung Helm Genauigkeit Studie", "Exoskelett Baustelle Normung DGUV",
                        "Produkthaftung smarter Helm Urteil"), queries);
        assertEquals(5, plan.count(FollowUpSearches.Origin.MODELL));
        assertEquals("test-model", plan.getModel());
        assertFalse(plan.getSearches().get(0).getPurpose().isEmpty());
        String forOpen = prompt(chat, "F002");
        assertTrue(forOpen, forOpen.contains("Vorgabe: Unter den gesammelten Quellen beantwortet keine diese Frage "
                + "direkt."));
        assertTrue(forOpen, forOpen.contains(MISSION));
        String forSingle = prompt(chat, "F001");
        assertTrue(forSingle, forSingle.contains("Vorgabe: Das Buch beantwortet diese Frage bisher aus nur einer "
                + "Quelle (die Zeile zu den Belegen unten kennt nur diese Planung, nicht das Buch). Gesucht ist eine "
                + "zweite, unabhängige Quelle"));
        // each kind in a round of its own, with its own number of searches per question
        assertTrue(forSingle, forSingle.contains("Schreibe 1 bis 1 Websuchen"));
        assertTrue(forOpen, forOpen.contains("Schreibe 1 bis 2 Websuchen"));
    }

    @Test
    public void noSearchRepeatsAnEarlierOneOrTheBlacklistAndTheKeyWordsStepIn() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0),
                OpenQuestionsTest.line("F004", "Wer haftet bei einem Fehlalarm des Helms?", "OFFEN", 0, 0));
        Map<String, String[]> script = new LinkedHashMap<String, String[]>();
        script.put("F002", new String[]{"exoskelett norm din", "Exoskelett Norm kaufen shop"});
        script.put("F004", new String[]{"Haftung Fehlalarm Sicherheitshelm"});
        Scripted chat = new Scripted(byQuestion(script));
        List<String> earlier = Arrays.asList("DIN Norm Exoskelett", "Haftung Helm");

        FollowUpSearches.Plan plan = new FollowUpSearches(chat, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, earlier, TypedBlacklist.of(Collections.singletonList("shop")),
                Collections.singletonList("shop"));

        for (FollowUpSearches.Search search : plan.getSearches()) {
            assertTrue(search.getQuery(), SearchHygiene.check(search.getQuery(), earlier,
                    TypedBlacklist.of(Collections.singletonList("shop"))).isAdmitted());
        }
        assertEquals("Haftung Fehlalarm Sicherheitshelm", searchOf(plan, "F004").getQuery());
        FollowUpSearches.Search forNorms = searchOf(plan, "F002");
        assertEquals("both of the planner's searches fell out: the key words step in",
                FollowUpSearches.Origin.STICHWORTE, forNorms.getOrigin());
        assertEquals(1, countFor(plan, "F002"));
        assertTrue(plan.getNotes().toString(), String.join("\n", plan.getNotes()).contains("shop"));
    }

    @Test
    public void aFailingPlannerLeavesKeyWordSearchesAndSaysSo() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0));
        Scripted chat = new Scripted(messages -> MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE,
                "connection refused"));

        FollowUpSearches.Plan plan = new FollowUpSearches(chat, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());

        assertEquals(1, plan.getSearches().size());
        assertEquals(FollowUpSearches.Origin.STICHWORTE, plan.getSearches().get(0).getOrigin());
        assertEquals("the planner's English problem stays in the log", "Der Suchplaner schrieb für F002 keine "
                + "brauchbare Suche (Einzelheiten im Protokoll).", plan.getNotes().get(0));
    }

    /** A cancelled start does not ask the planner's next round (the single-source questions). */
    @Test
    public void aCancelledPlanningAsksNoFurtherRound() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0),
                OpenQuestionsTest.line("F001", "Wie genau ist die Funkortung von Helmen?", "BEANTWORTET", 3, 1));
        final Scripted chat = new Scripted(messages -> MainModelChatResult.ok("{\"suchen\":[]}"));

        new FollowUpSearches(chat, "de", null, () -> !chat.requests.isEmpty()).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());

        assertFalse("the first round ran", chat.requests.isEmpty());
        synchronized (chat.requests) {
            for (List<ChatMessage> request : chat.requests) {
                String text = request.get(request.size() - 1).getContent();
                assertFalse("no call for the second round", text.contains("- F001 "));
            }
        }
    }

    @Test
    public void oneFollowUpResearchPlansAtMostThirtySearches() throws IOException {
        JsonObject[] lines = new JsonObject[20];
        Map<String, String[]> script = new LinkedHashMap<String, String[]>();
        String[] things = {"Helm", "Weste", "Brille", "Handschuh", "Stiefel", "Gurt", "Maske", "Gehörschutz",
                "Knieschoner", "Exoskelett", "Sensor", "Funkchip", "Kamera", "Akku", "Display", "Lampe", "Kragen",
                "Jacke", "Hose", "Rucksack"};
        for (int i = 0; i < lines.length; i++) {
            String id = String.format("F%03d", i + 1);
            lines[i] = OpenQuestionsTest.line(id, "Welche Prüfnorm gilt für smarte " + things[i] + "?",
                    "NACHRECHERCHE", 0, 0);
            script.put(id, new String[]{things[i] + " Prüfnorm Baustelle", things[i] + " Zulassung Schutzausrüstung"});
        }
        OpenQuestions.Result open = open(lines);

        FollowUpSearches.Plan plan = new FollowUpSearches(new Scripted(byQuestion(script)), "en", null).plan(
                open.getQuestions(), MISSION, SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(),
                Collections.<String>emptyList());

        assertEquals(FollowUpSearches.MAX_SEARCHES, plan.getSearches().size());
        assertEquals("every question has its first search", 20, plan.questions());
        // the notes are German, as every chat line of the follow-up research
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("10 weitere Suchen liegen über der Obergrenze von 30 Suchen je "
                        + "Nachrecherche."));
    }

    /**
     * Review of PR #297: only the first thirty questions can get a search (first every question one), so only they
     * are planned; the others are named in a note and cost no call of the planner.
     */
    @Test
    public void questionsPastTheLimitAreNotPlannedAndNamedInANote() throws IOException {
        JsonObject[] lines = new JsonObject[33];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = OpenQuestionsTest.line(String.format("F%03d", i + 1), "Welche Prüfnorm gilt für Bauteil "
                    + "Nummer" + (char) ('A' + i % 26) + (i / 26) + " Varianten" + i + "?", "NACHRECHERCHE", 0, 0);
        }
        OpenQuestions.Result open = open(lines);
        Scripted chat = new Scripted(messages -> MainModelChatResult.ok("{\"suchen\":[]}"));

        FollowUpSearches.Plan plan = new FollowUpSearches(chat, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());

        assertEquals(FollowUpSearches.MAX_SEARCHES, plan.getSearches().size());
        for (List<ChatMessage> request : chat.requests) {
            String text = request.get(request.size() - 1).getContent();
            assertFalse("F031 to F033 are not planned", text.contains("- F031 ") || text.contains("- F033 "));
        }
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("3 Fragen liegen über der Obergrenze von 30 "
                + "Suchen je Nachrecherche und bekommen keine Suche: F031, F032, F033."));
    }

    /**
     * Review of PR #297: a question within the first thirty that gets no search (every search of it ran before)
     * leaves its place to the next one, so the thirty-first question is planned and no note names it.
     */
    @Test
    public void aQuestionLeftWithoutASearchLeavesItsPlaceToTheNext() throws IOException {
        JsonObject[] lines = new JsonObject[31];
        for (int i = 0; i < lines.length; i++) {
            lines[i] = OpenQuestionsTest.line(String.format("F%03d", i + 1), "Welche Prüfnorm gilt für Bauteil "
                    + "Nummer" + (char) ('A' + i % 26) + (i / 26) + " Varianten" + i + "?", "NACHRECHERCHE", 0, 0);
        }
        OpenQuestions.Result open = open(lines);
        List<String> earlier = FollowUpSearches.keyWordQueries(open.getQuestions().get(4).getText(), SUBJECT,
                Collections.<String>emptyList());

        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, earlier, TypedBlacklist.empty(), Collections.<String>emptyList());

        assertEquals(30, plan.getSearches().size());
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("F005 bekommt keine Suche: wiederholt die "
                + "Suche „" + earlier.get(0) + "“"));
        assertEquals("F031", plan.getSearches().get(29).getQuestion().getId());
        for (String note : plan.getNotes()) {
            assertFalse(note, note.contains("Obergrenze"));
        }
    }

    /**
     * Review of PR #297: a title's core that only names the kind of text ("Ratgeber:") gives no subject; the whole
     * title's words stand in. A mission's quoted title is its subject.
     */
    @Test
    public void aTitleThatStartsWithItsKindStillGivesItsSubject() {
        assertEquals("[Regenwasser, eigenen, Haus]", FollowUpSearches.subjectWords(
                "Ratgeber: Regenwasser im eigenen Haus", Collections.<String>emptyList()).toString());
        assertEquals("[Regenwasser, eigenen, Haus]", FollowUpSearches.subjectWords(
                "Praxisleitfaden: Regenwasser im eigenen Haus", Collections.<String>emptyList()).toString());
        assertEquals("[Regenwasser, eigenen, Haus]", FollowUpSearches.subjectWords(
                "Schreibe ein Buch: „Regenwasser im eigenen Haus“", Collections.<String>emptyList()).toString());
        assertEquals("[Wearables, Baustellen]", FollowUpSearches.subjectWords(
                "Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz", Collections.<String>emptyList())
                .toString());
        List<String> queries = FollowUpSearches.keyWordQueries("Muss ich die Anlage anzeigen, bevor sie in Betrieb "
                + "geht?", "Ratgeber: Regenwasser im eigenen Haus", Collections.<String>emptyList());
        assertTrue(queries.toString(), queries.get(0).endsWith("Regenwasser eigenen Haus"));
        // the part after a label stands in, never the narrowing parts after it
        assertEquals("[Zisternen, Garten]", FollowUpSearches.subjectWords(
                "Ratgeber: Zisternen im Garten – Planung, Bau und Förderung", Collections.<String>emptyList())
                .toString());
        assertEquals("[Zisternen]", FollowUpSearches.subjectWords("Leitfaden: Zisternen: Planung und Bau",
                Collections.<String>emptyList()).toString());
        // a quoted phrase elsewhere in a title does not replace its core
        assertEquals("[Wearables, Baustellen]", FollowUpSearches.subjectWords(
                "Wearables auf Baustellen: „Safety first“ in der Praxis", Collections.<String>emptyList()).toString());
        assertEquals("[Regenwasser, eigenen, Haus]", FollowUpSearches.subjectWords(
                "Regenwasser im eigenen Haus: Die „graue Energie“ sparen", Collections.<String>emptyList())
                .toString());
        assertEquals("[Regenwasser, eigenen, Haus]", FollowUpSearches.subjectWords(
                "Ein Ratgeber über Regenwasser im eigenen Haus, „kompakt und verständlich“ geschrieben",
                Collections.<String>emptyList()).toString());
    }

    @Test
    public void aMissionThatQuotesItsTitleGivesTheTitleNotTheWordsAroundIt() {
        String run4 = "Erstelle das Konzept für ein kompaktes, vollständig belegtes deutsches Praxisbuch „Wearables "
                + "auf Baustellen: Sicherheit, Sensorik und Datenschutz“ für Sicherheitsfachkräfte, Umfang 20–30 Seiten.";
        String dash = "Schreibe ein kompaktes, vollständig belegtes Sachbuch für Hausbesitzer – Titel „Regenwasser im "
                + "eigenen Haus“.";
        String colon = "Auftrag für Hausbesitzer: ein Ratgeber „Regenwasser im eigenen Haus“";
        List<String> none = Collections.<String>emptyList();
        assertEquals("Wearables auf Baustellen: Sicherheit, Sensorik und Datenschutz",
                FollowUpSearches.subjectOf("", "", run4));
        assertEquals("[Wearables, Baustellen]", FollowUpSearches.subjectWords(
                FollowUpSearches.subjectOf("", null, run4), none).toString());
        assertEquals("[Regenwasser, eigenen, Haus]", FollowUpSearches.subjectWords(
                FollowUpSearches.subjectOf(null, "", dash), none).toString());
        assertEquals("[Regenwasser, eigenen, Haus]", FollowUpSearches.subjectWords(
                FollowUpSearches.subjectOf("", " ", colon), none).toString());
        List<String> queries = FollowUpSearches.keyWordQueries("Welche Normen gelten für Exoskelette?",
                FollowUpSearches.subjectOf("", "", run4), none);
        assertTrue(queries.toString(), queries.get(0).endsWith("Wearables Baustellen"));
        assertFalse(queries.toString(), queries.get(0).contains("Praxisbuch"));
        // the run's title first, then the approved one; a mission that quotes none is taken whole
        assertEquals("Zisternen im Garten", FollowUpSearches.subjectOf(" Zisternen im Garten ", "Anderes", run4));
        assertEquals("Sicher bauen mit Wearables", FollowUpSearches.subjectOf("", "Sicher bauen mit Wearables", run4));
        assertEquals(MISSION, FollowUpSearches.subjectOf("", "", " " + MISSION));
        assertEquals("", FollowUpSearches.subjectOf(null, null, null));
    }

    @Test
    public void theQuotedTitleIsTheSubjectWhereverTheMissionPutsItAndTheReadersNeverJoinIt() {
        // the app's own rule for the book's title: the mission's first quote of two words or more
        List<String> none = Collections.<String>emptyList();
        String[][] cases = {
                {"Erstelle für Sicherheitsfachkräfte ein kompaktes Praxisbuch „Wearables auf Baustellen: Sicherheit, "
                        + "Sensorik und Datenschutz“, Umfang 20–30 Seiten.", "[Wearables, Baustellen]"},
                {"Schreibe für Hausbesitzer ein Sachbuch „Regenwasser im eigenen Haus: Ein Leitfaden für "
                        + "Hausbesitzer“", "[Regenwasser, eigenen, Haus]"},
                {"Ein Buch für Hausbesitzer: „Regenwasser im eigenen Haus“.", "[Regenwasser, eigenen, Haus]"},
                {"Write a guide for homeowners, with a title like \"Rainwater at Home\".", "[Rainwater, Home]"},
                {"Band 2 der Reihe: „Zisternen im Garten“", "[Zisternen, Garten]"},
                {"Ein Ratgeber über das sogenannte „Smart Home“ für Senioren.", "[Smart, Home]"},
                {"Eine Einführung in den Begriff „Künstliche Intelligenz“.", "[Künstliche, Intelligenz]"},
        };
        for (String[] c : cases) {
            assertEquals(c[0], c[1], FollowUpSearches.subjectWords(FollowUpSearches.subjectOf("", "", c[0]), none)
                    .toString());
        }
        assertEquals("[Zisternen, Garten]", FollowUpSearches.subjectWords(FollowUpSearches.subjectOf(
                "Zisternen im Garten: Ein Ratgeber für Hausbesitzer", "", "Schreibe einen Ratgeber für Hausbesitzer "
                        + "über die Nutzung von Regenwasser."), none).toString());
    }

    /**
     * A11 of round 4: the record keeps the sources the workspace held when the research began, and once it ended the
     * new sources none of its searches counted, so the next book run counts what the basket gained by it.
     */
    @Test
    public void theRecordKeepsTheSourcesBeforeTheResearchAndTheFurtherOnesAfterIt() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0));
        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());
        File file = FollowUpSearches.recordFile(open.getFile().getParentFile().getParentFile());

        FollowUpSearches.Recorded older = FollowUpSearches.Recorded.read(write(file, FollowUpSearches.record(open,
                plan, Arrays.asList("nachrecherche-x-1"), open.getBasis(), null, 1_000L)));
        assertNull("an older record does not say", older.getSourcesBefore());
        assertNull(older.getFurtherSources());
        assertNull("not given at the end either", FollowUpSearches.Recorded.read(write(file, older.finished(null, "",
                2_000L))).getFurtherSources());

        FollowUpSearches.Recorded recorded = FollowUpSearches.Recorded.read(write(file, FollowUpSearches.record(open,
                plan, Arrays.asList("nachrecherche-x-1"), open.getBasis(), null, 1_000L,
                Arrays.asList("q-2", " q-1 ", "", null))));
        assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList("q-1", "q-2")), recorded.getSourcesBefore());
        assertNull("not ended", recorded.getFurtherSources());
        FollowUpSearches.Recorded done = FollowUpSearches.Recorded.read(write(file, recorded.finished(null, "",
                2_000L, Arrays.asList("q-9"))));
        assertEquals(Collections.singleton("q-9"), done.getFurtherSources());
        assertNull("no request named", done.getSearches().get(0).getRequestIds());
        Map<String, FollowUpSearches.EntryResult> results = new LinkedHashMap<String, FollowUpSearches.EntryResult>();
        results.put("nachrecherche-x-1", new FollowUpSearches.EntryResult("DONE", Arrays.asList("q-7"), "", "")
                .withRequests(Arrays.asList("r1", " ", "r2", "r1")));
        FollowUpSearches.Recorded withRequests = FollowUpSearches.Recorded.read(write(file, recorded.finished(
                results, "", 2_000L, Collections.<String>emptyList())));
        assertEquals("every request that ran for it, once each", Arrays.asList("r1", "r2"),
                withRequests.getSearches().get(0).getRequestIds());
        assertEquals("kept at the end", 2, done.getSourcesBefore().size());
        assertTrue(done.isFinished());
        assertEquals(Collections.emptySet(), FollowUpSearches.Recorded.read(write(file, recorded.finished(null, "",
                2_000L, Collections.<String>emptyList()))).getFurtherSources());
    }

    /**
     * What the searches brought in, counted when the research ends: a source of a search's request that became
     * evidence after the search ended joins that search; a new source of no request of the research (found over a
     * link) is a further one; a source the workspace held before is neither.
     */
    @Test
    public void theAdditionsOfAnEndedResearchTakeLateSourcesOfItsRequestsAndTheFurtherNewOnes() {
        Map<String, java.util.Set<String>> accepted = new LinkedHashMap<String, java.util.Set<String>>();
        accepted.put("e1", new java.util.LinkedHashSet<String>(Arrays.asList("q-5")));
        accepted.put("e2", new java.util.LinkedHashSet<String>());
        Map<String, java.util.Set<String>> requests = new LinkedHashMap<String, java.util.Set<String>>();
        requests.put("e1", new java.util.LinkedHashSet<String>(Arrays.asList("r1", "r1b")));
        requests.put("e2", new java.util.LinkedHashSet<String>(Arrays.asList("r2")));
        Map<String, String> evidence = new LinkedHashMap<String, String>();
        evidence.put("q-1", "r0");     // there before the research
        evidence.put("q-5", "r1");     // accepted when its search ended
        evidence.put("q-6", "r1b");    // of the retry's request, evidence only after it ended
        evidence.put("q-7", "r2");     // of e2's request, evidence only after it ended
        evidence.put("q-8", "");       // new, found over a link
        evidence.put("q-9", "r-other"); // new, from a search outside the research

        FollowUpSearches.Additions added = FollowUpSearches.Additions.of(accepted, requests, evidence,
                Arrays.asList("q-1", "q-2"));
        assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList("q-5", "q-6")), added.getBySearch().get("e1"));
        assertEquals(Collections.singleton("q-7"), added.getBySearch().get("e2"));
        assertEquals(new java.util.TreeSet<String>(Arrays.asList("q-8", "q-9")), added.getFurther());

        FollowUpSearches.Additions unknown = FollowUpSearches.Additions.of(accepted, requests, evidence, null);
        assertEquals("without the sources before, its requests still count", 2,
                unknown.getBySearch().get("e1").size());
        assertTrue("but nothing is a further new one", unknown.getFurther().isEmpty());
        assertEquals("an old source of a request stays out", Collections.<String>emptySet(),
                FollowUpSearches.Additions.of(accepted, requests, Collections.singletonMap("q-1", "r2"),
                        Arrays.asList("q-1")).getBySearch().get("e2"));

        // every source and the searches outside the research: a source of one of them is not the research's
        Map<String, String> all = new LinkedHashMap<String, String>(evidence);
        all.put("q-2", "r0");       // there before the research, not evidence
        all.put("q-10", "");        // new, found over a link, not evidence yet
        all.put("q-11", "r-other"); // new, from a search outside the research, not evidence
        FollowUpSearches.Additions exact = FollowUpSearches.Additions.of(accepted, requests, evidence,
                Arrays.asList("q-1", "q-2"), all, Arrays.asList("r-other", "", " "));
        assertEquals(added.getBySearch(), exact.getBySearch());
        assertEquals("not the other search's", Collections.singleton("q-8"), exact.getFurther());
        assertEquals("what came in with the research, evidence or not", new java.util.TreeSet<String>(Arrays.asList(
                "q-10", "q-5", "q-6", "q-7", "q-8")), exact.getCame());
        assertEquals("the old call counts no other search", new java.util.TreeSet<String>(Arrays.asList("q-5", "q-6",
                "q-7", "q-8", "q-9")), added.getCame());
        assertTrue("nothing came in when nothing was known before", unknown.getCame().isEmpty());
        assertNull("not told which have text", exact.getCameWithoutText());

        // told which sources have text: a hit parked and never read is kept apart
        java.util.Set<String> withText = new java.util.HashSet<String>(all.keySet());
        withText.remove("q-10");
        withText.remove("q-2");
        FollowUpSearches.Additions told = FollowUpSearches.Additions.of(accepted, requests, evidence,
                Arrays.asList("q-1", "q-2"), all, Arrays.asList("r-other", "", " "), withText);
        assertEquals(exact.getCame(), told.getCame());
        assertEquals(Collections.singleton("q-10"), told.getCameWithoutText());
    }

    /**
     * The closing run of 12.12.2026: the record named 9 new sources, 6 of them search hits parked and never read. It
     * names the sources with text under {@code neueQuellenIds} and keeps the hits without text apart; the next book
     * run still counts both as the research's, since a hit read later came in with it. A search that ends after the
     * research reads what it accepts: its hit leaves the unread ones.
     */
    @Test
    public void theRecordNamesTheNewSourcesWithTextAndKeepsTheUnreadHitsApart() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0));
        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());
        File file = FollowUpSearches.recordFile(open.getFile().getParentFile().getParentFile());
        FollowUpSearches.Recorded recorded = FollowUpSearches.Recorded.read(write(file, FollowUpSearches.record(open,
                plan, Arrays.asList("nachrecherche-x-1"), open.getBasis(), null, 1_000L, Arrays.asList("q-1"))));
        Map<String, FollowUpSearches.EntryResult> held = new LinkedHashMap<String, FollowUpSearches.EntryResult>();
        held.put("nachrecherche-x-1", new FollowUpSearches.EntryResult("PENDING", Collections.<String>emptyList(), "",
                "").withRequests(Collections.<String>emptyList()));
        FollowUpSearches.Recorded ended = FollowUpSearches.Recorded.read(write(file, recorded.finished(held, "",
                2_000L, Arrays.asList("q-8"), Arrays.asList("q-8", "q-9", "q-10", "q-11"),
                Arrays.asList("q-10", "q-11", "q-99"))));
        JsonObject json = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("only sources with text", Arrays.asList("q-8", "q-9"), strings(json.getAsJsonArray(
                "neueQuellenIds")));
        assertEquals("the hits without text apart, none that did not come in", Arrays.asList("q-10", "q-11"),
                strings(json.getAsJsonArray("neueTrefferOhneTextIds")));
        assertEquals("the next run counts both", new java.util.HashSet<String>(Arrays.asList("q-8", "q-9", "q-10",
                "q-11")), ended.getNewSources());
        assertEquals(new java.util.HashSet<String>(Arrays.asList("q-10", "q-11")), ended.getNewSourcesWithoutText());

        Map<String, FollowUpSearches.EntryResult> late = new LinkedHashMap<String, FollowUpSearches.EntryResult>();
        late.put("nachrecherche-x-1", new FollowUpSearches.EntryResult("DONE", Arrays.asList("q-10", "q-12"), "", "")
                .withRequests(Arrays.asList("r7")));
        FollowUpSearches.Recorded after = FollowUpSearches.Recorded.read(write(file, ended.updated(late,
                Arrays.asList("q-10", "q-12"))));
        json = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertEquals(Arrays.asList("q-10", "q-12", "q-8", "q-9"), strings(json.getAsJsonArray("neueQuellenIds")));
        assertEquals("the late search read q-10", Arrays.asList("q-11"), strings(json.getAsJsonArray(
                "neueTrefferOhneTextIds")));
        assertEquals(new java.util.HashSet<String>(Arrays.asList("q-8", "q-9", "q-10", "q-11", "q-12")),
                after.getNewSources());

        // a record that does not keep them apart keeps every new source under neueQuellenIds
        FollowUpSearches.Recorded whole = FollowUpSearches.Recorded.read(write(file, recorded.finished(held, "",
                2_000L, Arrays.asList("q-8"), Arrays.asList("q-8", "q-10"))));
        assertNull(whole.getNewSourcesWithoutText());
        assertEquals(new java.util.HashSet<String>(Arrays.asList("q-8", "q-10")), whole.getNewSources());
        FollowUpSearches.Recorded.read(write(file, whole.updated(late, Arrays.asList("q-12"))));
        json = JsonParser.parseString(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8))
                .getAsJsonObject();
        assertFalse(json.has("neueTrefferOhneTextIds"));
        assertEquals(Arrays.asList("q-10", "q-12", "q-8"), strings(json.getAsJsonArray("neueQuellenIds")));
    }

    private static List<String> strings(JsonArray array) {
        List<String> out = new ArrayList<String>();
        for (com.google.gson.JsonElement element : array) {
            out.add(element.getAsString());
        }
        return out;
    }

    /**
     * Review of PR #297: a search the research's source limit held back runs after the research ended, once the user
     * raised the limit. The record takes its outcome and marks it; its sources leave the further ones and count as
     * come in with the research; the end stays.
     */
    @Test
    public void aSearchThatEndsAfterTheResearchGoesIntoTheEndedRecord() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0));
        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());
        File file = FollowUpSearches.recordFile(open.getFile().getParentFile().getParentFile());
        FollowUpSearches.Recorded recorded = FollowUpSearches.Recorded.read(write(file, FollowUpSearches.record(open,
                plan, Arrays.asList("nachrecherche-x-1"), open.getBasis(), null, 1_000L, Arrays.asList("q-1"))));
        Map<String, FollowUpSearches.EntryResult> held = new LinkedHashMap<String, FollowUpSearches.EntryResult>();
        held.put("nachrecherche-x-1", new FollowUpSearches.EntryResult("PENDING", Collections.<String>emptyList(), "",
                "").withRequests(Collections.<String>emptyList()));
        FollowUpSearches.Recorded ended = FollowUpSearches.Recorded.read(write(file, recorded.finished(held, "",
                2_000L, Arrays.asList("q-8", "q-9"), Arrays.asList("q-8", "q-9"))));
        assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList("q-8", "q-9")), ended.getNewSources());
        assertEquals(0, ended.getLateSearches());
        String end = ended.getTime();

        Map<String, FollowUpSearches.EntryResult> late = new LinkedHashMap<String, FollowUpSearches.EntryResult>();
        late.put("nachrecherche-x-1", new FollowUpSearches.EntryResult("DONE", Arrays.asList("q-9", "q-12"), "", "")
                .withRequests(Arrays.asList("r7")));
        FollowUpSearches.Recorded after = FollowUpSearches.Recorded.read(write(file, ended.updated(late,
                Arrays.asList("q-9", "q-12", "q-1"))));
        assertTrue(after.isFinished());
        assertEquals(end, after.getTime());
        assertEquals("", after.getAborted());
        assertEquals(1, after.getLateSearches());
        FollowUpSearches.RecordedSearch search = after.getSearches().get(0);
        assertEquals("DONE", search.getStatus());
        assertEquals(Arrays.asList("q-9", "q-12"), search.getSourceIds());
        assertEquals(Arrays.asList("r7"), search.getRequestIds());
        assertEquals("its sources are no further ones", Collections.singleton("q-8"), after.getFurtherSources());
        assertEquals("they came in with the research; one held before did not", new java.util.LinkedHashSet<String>(
                Arrays.asList("q-12", "q-8", "q-9")), after.getNewSources());
        assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList("q-1")), after.getSourcesBefore());
        // a record that names neither keeps naming neither
        FollowUpSearches.Recorded bare = FollowUpSearches.Recorded.read(write(file, FollowUpSearches.Recorded.read(
                write(file, recorded.finished(held, "", 2_000L))).updated(late, Arrays.asList("q-9"))));
        assertNull(bare.getFurtherSources());
        assertNull(bare.getNewSources());
        assertEquals(1, bare.getLateSearches());
    }

    @Test
    public void theRecordKeepsEveryEntryWithItsQuestionAndWhatItBroughtIn() throws IOException {
        OpenQuestions.Result open = open(
                OpenQuestionsTest.line("F002", "Welche Normen gelten für Exoskelette am Bau?", "NACHRECHERCHE", 0, 0),
                OpenQuestionsTest.line("F001", "Wie genau ist die Funkortung von Helmen?", "BEANTWORTET", 3, 1));
        FollowUpSearches.Plan plan = new FollowUpSearches(null, "de", null).plan(open.getQuestions(), MISSION,
                SUBJECT, Collections.<String>emptyList(), TypedBlacklist.empty(), Collections.<String>emptyList());
        File ws = open.getFile().getParentFile().getParentFile();
        File file = FollowUpSearches.recordFile(ws);
        assertNull(FollowUpSearches.Recorded.read(file));

        String json = FollowUpSearches.record(open, plan, Arrays.asList("nachrecherche-x-1", "nachrecherche-x-2"),
                open.getBasis(), null, 1_000L);
        Files.write(file.toPath(), json.getBytes(StandardCharsets.UTF_8));
        FollowUpSearches.Recorded recorded = FollowUpSearches.Recorded.read(file);

        assertEquals(open.getBasis(), recorded.getBasis());
        assertFalse(recorded.isFinished());
        assertEquals(Arrays.asList("nachrecherche-x-1", "nachrecherche-x-2"), recorded.getEntries());
        assertEquals("F001", recorded.getQuestions().get("nachrecherche-x-2")[0]);
        assertEquals("Wie genau ist die Funkortung von Helmen?", recorded.getQuestions().get("nachrecherche-x-2")[1]);
        assertEquals("EINE_QUELLE", recorded.getQuestions().get("nachrecherche-x-2")[2]);
        JsonObject written = JsonParser.parseString(json).getAsJsonObject();
        assertEquals(1, written.get("fragenOhneBeleg").getAsInt());
        assertEquals(1, written.get("fragenAusEinerQuelle").getAsInt());
        assertEquals("STICHWORTE", written.getAsJsonArray("suchen").get(0).getAsJsonObject().get("herkunft")
                .getAsString());

        Map<String, FollowUpSearches.EntryResult> results = new LinkedHashMap<String, FollowUpSearches.EntryResult>();
        results.put("nachrecherche-x-1", new FollowUpSearches.EntryResult("DONE", 2, ""));
        results.put("nachrecherche-x-2", new FollowUpSearches.EntryResult("FAILED", 0, "engine blocked"));
        String finished = recorded.finished(results, "", 2_000L);
        Files.write(file.toPath(), finished.getBytes(StandardCharsets.UTF_8));
        FollowUpSearches.Recorded done = FollowUpSearches.Recorded.read(file);
        assertTrue(done.isFinished());
        assertEquals("", done.getAborted());
        JsonArray searches = JsonParser.parseString(finished).getAsJsonObject().getAsJsonArray("suchen");
        assertEquals("DONE", searches.get(0).getAsJsonObject().get("stand").getAsString());
        assertEquals(2, searches.get(0).getAsJsonObject().get("quellen").getAsInt());
        assertEquals("engine blocked", searches.get(1).getAsJsonObject().get("hinweis").getAsString());
        assertEquals("only the number known, no ids", null, done.getSearches().get(0).getSourceIds());
        assertEquals(2, done.getSearches().get(0).getSources());

        // the sources by id, so the next book run can tell whether they reached its basket
        results.put("nachrecherche-x-1", new FollowUpSearches.EntryResult("DONE", Arrays.asList("q-7", "q-9"), "",
                "nachrecherche-x-1b"));
        FollowUpSearches.Recorded withIds = FollowUpSearches.Recorded.read(write(file, recorded.finished(results, "",
                3_000L)));
        FollowUpSearches.RecordedSearch first = withIds.getSearches().get(0);
        assertEquals("nachrecherche-x-1", first.getEntry());
        assertEquals("F002", first.getQuestionId());
        assertEquals("Welche Normen gelten für Exoskelette am Bau?", first.getQuestionText());
        assertEquals("OHNE_BELEG", first.getKind());
        assertEquals("DONE", first.getStatus());
        assertEquals(2, first.getSources());
        assertEquals(Arrays.asList("q-7", "q-9"), first.getSourceIds());
        assertEquals("nachrecherche-x-1b", JsonParser.parseString(new String(Files.readAllBytes(file.toPath()),
                StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("suchen").get(0).getAsJsonObject()
                .get("liefAls").getAsString());
        assertEquals("a search not ended has no number", -1, FollowUpSearches.Recorded.read(write(file,
                json)).getSearches().get(0).getSources());

        FollowUpSearches.Recorded given = FollowUpSearches.Recorded.read(write(file, recorded.finished(null,
                "Cancelled by /stop-search-plan before it ran (/research-book-gaps)", 4_000L)));
        assertEquals("Cancelled by /stop-search-plan before it ran (/research-book-gaps)", given.getAborted());
    }

    private static File write(File file, String json) throws IOException {
        Files.write(file.toPath(), json.getBytes(StandardCharsets.UTF_8));
        return file;
    }

    // ------------------------------------------------------------------------------------------- helpers

    private OpenQuestions.Result open(JsonObject... lines) throws IOException {
        File ws = temp.newFolder();
        JsonArray array = new JsonArray();
        for (JsonObject line : lines) {
            array.add(line);
        }
        JsonObject json = new JsonObject();
        json.addProperty("titel", SUBJECT);
        json.add("fragen", array);
        OpenQuestionsTest.write(ws, json.toString());
        return OpenQuestions.read(ws);
    }

    private static List<String> queries(FollowUpSearches.Plan plan) {
        List<String> out = new ArrayList<String>();
        for (FollowUpSearches.Search search : plan.getSearches()) {
            out.add(search.getQuery());
        }
        return out;
    }

    private static FollowUpSearches.Search searchOf(FollowUpSearches.Plan plan, String id) {
        for (FollowUpSearches.Search search : plan.getSearches()) {
            if (search.getQuestion().getId().equals(id)) {
                return search;
            }
        }
        throw new AssertionError("no search for " + id + ": " + queries(plan));
    }

    private static int countFor(FollowUpSearches.Plan plan, String id) {
        int n = 0;
        for (FollowUpSearches.Search search : plan.getSearches()) {
            if (search.getQuestion().getId().equals(id)) {
                n++;
            }
        }
        return n;
    }

    /** The prompt of the planner's call for one question. */
    private static String prompt(Scripted chat, String id) {
        synchronized (chat.requests) {
            for (List<ChatMessage> request : chat.requests) {
                String text = request.get(request.size() - 1).getContent();
                if (text.contains("- " + id + " ")) {
                    return text;
                }
            }
        }
        throw new AssertionError("no call for " + id);
    }

    /** Answers each task with the scripted searches of the question its prompt names. */
    private static Function<List<ChatMessage>, MainModelChatResult> byQuestion(final Map<String, String[]> script) {
        return messages -> {
            String text = messages.get(messages.size() - 1).getContent();
            for (Map.Entry<String, String[]> entry : script.entrySet()) {
                if (text.contains("- " + entry.getKey() + " ")) {
                    StringBuilder json = new StringBuilder("{\"suchen\":[");
                    String[] queries = entry.getValue();
                    for (int i = 0; i < queries.length; i++) {
                        JsonObject search = new JsonObject();
                        search.addProperty("frage", entry.getKey());
                        search.addProperty("zweck", "Quellen, die die Frage direkt beantworten");
                        search.addProperty("anfrage", queries[i]);
                        json.append(i == 0 ? "" : ",").append(search);
                    }
                    return MainModelChatResult.ok(json.append("]}").toString());
                }
            }
            return MainModelChatResult.ok("{\"suchen\":[]}");
        };
    }

    static final class Scripted implements MainModelChat {
        final Function<List<ChatMessage>, MainModelChatResult> answers;
        final List<List<ChatMessage>> requests = Collections.synchronizedList(new ArrayList<List<ChatMessage>>());

        Scripted(Function<List<ChatMessage>, MainModelChatResult> answers) {
            this.answers = answers;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            requests.add(new ArrayList<ChatMessage>(messages));
            return answers.apply(messages);
        }

        @Override
        public String modelName() {
            return "test-model";
        }
    }
}
