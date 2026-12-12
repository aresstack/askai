package com.aresstack.askai.research.runtime.orchestrator;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Job A16: every concept planner call fits the bound model's context (16,384 tokens, the product default of the
 * local model, and 8,192). The rule is the app's: prompt characters / 3, rounded up, + answer 256 + margin 1,024
 * must not exceed the context.
 */
public class QueryPlannerContextFitTest {

    private static final int[] CONTEXTS = {16384, 8192};
    private static final int ANSWER = 256;
    private static final int MARGIN = 1024;

    /** Answers from a script, reports a bound context, records every call it gets. */
    static final class BoundChat implements MainModelChat {
        final int context;
        final LinkedList<MainModelChatResult> answers = new LinkedList<MainModelChatResult>();
        final List<List<ChatMessage>> calls = new ArrayList<List<ChatMessage>>();
        final List<Integer> budgets = new ArrayList<Integer>();

        BoundChat(int context) {
            this.context = context;
        }

        BoundChat answer(String json) {
            answers.add(MainModelChatResult.ok(json));
            return this;
        }

        BoundChat answer(MainModelChatResult result) {
            answers.add(result);
            return this;
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            calls.add(new ArrayList<ChatMessage>(messages));
            budgets.add(maxOutputTokens);
            if (answers.isEmpty()) {
                throw new IllegalStateException("no scripted answer left");
            }
            return answers.removeFirst();
        }

        @Override
        public int contextTokens() {
            return context;
        }

        @Override
        public String modelName() {
            return "fake";
        }
    }

    /** What one planner run returned and what it wrote to the log. */
    static final class Run {
        final ConceptQueryPlan.Result result;
        final String log;

        Run(ConceptQueryPlan.Result result, String log) {
            this.result = result;
            this.log = log;
        }

        ConceptQueryPlan.NodePlan node() {
            return result.getNodes().get(0);
        }
    }

    private static Run plan(MainModelChat chat, ConceptQueryPlan.Request request) {
        PrintStream original = System.err;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try {
            System.setErr(new PrintStream(buffer, true, "UTF-8"));
        } catch (UnsupportedEncodingException impossible) {
            throw new IllegalStateException(impossible);
        }
        try {
            ConceptQueryPlan.Result result = QueryPlanner.planConcept(chat, request);
            return new Run(result, new String(buffer.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            System.setErr(original);
        }
    }

    // ------------------------------------------------------------------ the request of a long plan

    private static final String[] LABELS = {"Speicher", "Wechselrichter", "Anmeldung", "Montage", "Ertrag",
            "Sicherheit", "Kosten"};
    private static final int OWN = 2;
    private static final int ROUNDS = 100;

    /** The query of node {@code node} in round {@code round}; round 1 is the node's base query. */
    private static String query(int node, int round) {
        return String.format(Locale.ROOT, "Balkonkraftwerk %s Messreihe %03d Studie Praxiswerte Vergleich",
                LABELS[node], round);
    }

    /** 700 queries run, oldest first: round by round, the seven nodes in turn. */
    private static List<String> queriesRun() {
        List<String> run = new ArrayList<String>();
        for (int round = 1; round <= ROUNDS; round++) {
            for (int node = 0; node < LABELS.length; node++) {
                run.add(query(node, round));
            }
        }
        return run;
    }

    private static List<String> teamNotes() {
        List<String> notes = new ArrayList<String>();
        for (int i = 1; i <= 6; i++) {
            notes.add("worker " + i + " read https://example.org/bericht-" + i + ": the page lists the registration "
                    + "steps of the grid operator but no figures for 2024; suggests searching the register guidance");
        }
        return notes;
    }

    private static List<String> heldNotes() {
        List<String> notes = new ArrayList<String>();
        for (int i = 1; i <= 5; i++) {
            notes.add("search \"Balkonkraftwerk Anmeldung Netzbetreiber Formular " + i + "\" held for the next "
                    + "research cycle: the search budget of this cycle was spent");
        }
        notes.add("3 more searches the page workers suggested also wait for this cycle");
        return notes;
    }

    private static List<String> domains() {
        List<String> domains = new ArrayList<String>();
        for (int i = 1; i <= 20; i++) {
            domains.add(String.format(Locale.ROOT, "domain%02d.example.de", i));
        }
        return domains;
    }

    private static final String FOUND_NOTHING = "found nothing: " + query(OWN, 97) + "; " + query(OWN, 98) + "; "
            + query(OWN, 99) + "; " + query(OWN, 100);

    private static final int AREA_LINE = 84;

    /** About 4,000 characters: 47 lines of 84 characters. */
    private static String area() {
        StringBuilder area = new StringBuilder();
        for (int i = 1; i <= 47; i++) {
            area.append(i > 1 ? "\n" : "").append(String.format(Locale.ROOT,
                    "IN %02d: Balkonkraftwerke bis 800 W, Anmeldung, Betrieb und Ertrag im Mehrfamilienhaus", i));
        }
        return area.toString();
    }

    private static ConceptQueryPlan.Node ownNode() {
        List<String> notes = new ArrayList<String>(teamNotes());
        notes.addAll(heldNotes());
        return new ConceptQueryPlan.Node("n3", LABELS[OWN], Arrays.asList("Balkonkraftwerk", LABELS[OWN]), "root",
                query(OWN, 1), domains(), notes, Arrays.asList("THIN: 2 distinct passages from 1 sources",
                "the material so far is about: Anmeldung, Netzbetreiber, Marktstammdatenregister", FOUND_NOTHING));
    }

    private static ConceptQueryPlan.Request longPlan(List<String> newTopics) {
        return new ConceptQueryPlan.Request("de", "Balkonkraftwerk im Mehrfamilienhaus",
                Collections.singletonList(ownNode()), queriesRun(), Collections.singletonList("Werbung"), 3, 3)
                .withArea(area()).withNewTopics(newTopics);
    }

    private static List<String> topics(int chars) {
        List<String> topics = new ArrayList<String>();
        int left = chars;
        for (int i = 1; left > 0; i++) {
            String topic = String.format(Locale.ROOT, "Thema %03d: Mieterstrom, Zählerschrank, Messkonzept, "
                    + "Abrechnung, Hausverwaltung, Eigentümerversammlung", i);
            topics.add(topic);
            left -= topic.length() + 3;
        }
        return topics;
    }

    // ------------------------------------------------------------------ helpers over what was sent

    private static int chars(List<ChatMessage> messages) {
        int chars = 0;
        for (ChatMessage message : messages) {
            chars += message.getContent().length();
        }
        return chars;
    }

    /** The app's estimate, computed here on its own: characters / 3, rounded up. */
    private static int tokens(List<ChatMessage> messages) {
        return (chars(messages) + 2) / 3;
    }

    private static void assertFits(List<ChatMessage> sent, int context) {
        int need = tokens(sent) + ANSWER + MARGIN;
        assertTrue("prompt " + tokens(sent) + " + answer + margin = " + need + " > " + context, need <= context);
    }

    private static String section(String prompt, String title) {
        int start = prompt.indexOf(title + "\n");
        assertTrue(title + " missing", start >= 0);
        int end = prompt.indexOf("\n\n", start);
        return prompt.substring(start + title.length() + 1, end < 0 ? prompt.length() : end);
    }

    private static List<String> lines(String section) {
        List<String> lines = new ArrayList<String>();
        for (String line : section.split("\n")) {
            lines.add(line.startsWith("- ") ? line.substring(2) : line);
        }
        return lines;
    }

    private static List<String> others() {
        List<String> others = new ArrayList<String>();
        for (String query : queriesRun()) {
            if (!ownLines().contains(query)) {
                others.add(query);
            }
        }
        return others;
    }

    private static List<String> ownLines() {
        return Arrays.asList(query(OWN, 1), query(OWN, 97), query(OWN, 98), query(OWN, 99), query(OWN, 100));
    }

    private static int number(String text, String before, String after) {
        int start = text.indexOf(before);
        assertTrue("\"" + before + "\" missing in " + text, start >= 0);
        start += before.length();
        return Integer.parseInt(text.substring(start, text.indexOf(after, start)));
    }

    // ------------------------------------------------------------------ (a) a request that fits

    @Test
    public void aRequestThatFitsIsSentUnchanged() {
        String expected = "LANGUAGE\nGerman\n\n"
                + "BOOK\nJava-Plugins isolieren\n\n"
                + "NODE\nClassloader\nPATH\nJava-Plugins > Classloader\n\n"
                + "BASE QUERY\nJava Classloader Plugins\n\n"
                + "ALREADY SEARCHED\n- java classloader\n- Java Classloader Plugins\n\n"
                + "BLACKLIST\n- Spring\n\n"
                + "TASK: write at most 2 other search queries for the node, in German.";
        for (int context : CONTEXTS) {
            BoundChat chat = new BoundChat(context).answer("{\"queries\":[\"Classloader Hierarchie Plugins\"]}");
            Run run = plan(chat, new ConceptQueryPlan.Request("de", "Java-Plugins isolieren",
                    Collections.singletonList(new ConceptQueryPlan.Node("n1", "Classloader",
                            Arrays.asList("Java-Plugins", "Classloader"), "root", "Java Classloader Plugins")),
                    Collections.singletonList("java classloader"), Collections.singletonList("Spring"), 2));

            assertEquals(1, chat.calls.size());
            assertEquals(2, chat.calls.get(0).size());
            assertEquals(QueryPlanner.CONCEPT_SYSTEM, chat.calls.get(0).get(0).getContent());
            assertEquals(expected, chat.calls.get(0).get(1).getContent());
            assertEquals(Arrays.asList("Java Classloader Plugins", "Classloader Hierarchie Plugins"),
                    run.node().queries());
            assertFalse(run.log, run.log.contains("shortened"));
        }
    }

    @Test
    public void aLaterCycleRequestThatFitsIsTheSameAsWithoutAContext() {
        ConceptQueryPlan.Request request = new ConceptQueryPlan.Request("de", "Balkonkraftwerk im Mehrfamilienhaus",
                Collections.singletonList(ownNode()), queriesRun().subList(0, 70),
                Collections.singletonList("Werbung"), 3, 3).withArea(area());
        BoundChat unbound = new BoundChat(0).answer("not json")
                .answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
        plan(unbound, request);
        for (int context : CONTEXTS) {
            BoundChat chat = new BoundChat(context).answer("not json")
                    .answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
            Run run = plan(chat, request);
            assertEquals(2, chat.calls.size());
            for (int call = 0; call < 2; call++) {
                assertEquals(unbound.calls.get(call).size(), chat.calls.get(call).size());
                for (int m = 0; m < chat.calls.get(call).size(); m++) {
                    assertEquals(unbound.calls.get(call).get(m).getRole(), chat.calls.get(call).get(m).getRole());
                    assertEquals(unbound.calls.get(call).get(m).getContent(), chat.calls.get(call).get(m).getContent());
                }
                assertFits(chat.calls.get(call), context);
            }
            assertFalse(run.log, run.log.contains("shortened"));
        }
    }

    /**
     * The prompt of a later cycle with every part, pinned as the planner wrote it before job A16 (rendered by the
     * code of 1a3f2362), so a change to the prompt builder shows here and not only against itself.
     */
    @Test
    public void aLaterCycleRequestThatFitsIsSentAsBefore() {
        String expected = "LANGUAGE\nGerman\n\n"
                + "BOOK\nBalkonkraftwerk im Mehrfamilienhaus\n\n"
                + "AREA OF THE BOOK\n"
                + "IN SCOPE\n- Balkonkraftwerke bis 800 W im Mehrfamilienhaus\n\n"
                + "EXCLUSIONS\n- Freiflaechenanlagen\n\n"
                + "NODE\nAnmeldung\nPATH\nBalkonkraftwerk > Anmeldung\n\n"
                + "BASE QUERY\nBalkonkraftwerk Anmeldung Netzbetreiber\n\n"
                + "RESEARCH CYCLE\n2 (the queries under ALREADY SEARCHED left this node without enough sources)\n\n"
                + "DOMAINS FOUND SO FAR\n- bundesnetzagentur.de\n- verbraucherzentrale.de\n\n"
                + "WHAT THE PAGE WORKERS REPORTED\n"
                + "- worker 1 read https://example.org/anmeldung: lists the steps of the grid operator\n"
                + "- search \"Marktstammdatenregister Balkonkraftwerk Frist\" held for the next research cycle: "
                + "the search budget of this cycle was spent\n"
                + "- 1 more search the page workers suggested also waits for this cycle\n\n"
                + "WHAT THE MATERIAL SHOWS\n- THIN: 2 distinct passages from 1 sources\n"
                + "- found nothing: Balkonkraftwerk Anmeldung Formular\n\n"
                + "NEW TOPICS IN THE MATERIAL\n- Mieterstrom\n\n"
                + "PREFERRED SOURCES\n- bundesnetzagentur.de\n- Merkblatt\n\n"
                + "ALREADY SEARCHED\n- Balkonkraftwerk Anmeldung Netzbetreiber\n- Balkonkraftwerk Anmeldung Formular\n"
                + "- Balkonkraftwerk Ertrag Winter\n\n"
                + "BLACKLIST\n- Werbung\n\n"
                + "TASK: write at most 2 other search queries for the node, in German. Take another angle than the "
                + "queries already searched: other publishers of evidence, other kinds of document, other sub-aspects.";
        ConceptQueryPlan.Node node = new ConceptQueryPlan.Node("n2", "Anmeldung",
                Arrays.asList("Balkonkraftwerk", "Anmeldung"), "root", "Balkonkraftwerk Anmeldung Netzbetreiber",
                Arrays.asList("bundesnetzagentur.de", "verbraucherzentrale.de"),
                Arrays.asList("worker 1 read https://example.org/anmeldung: lists the steps of the grid operator",
                        "search \"Marktstammdatenregister Balkonkraftwerk Frist\" held for the next research cycle: "
                                + "the search budget of this cycle was spent",
                        "1 more search the page workers suggested also waits for this cycle"),
                Arrays.asList("THIN: 2 distinct passages from 1 sources",
                        "found nothing: Balkonkraftwerk Anmeldung Formular"));
        ConceptQueryPlan.Request request = new ConceptQueryPlan.Request("de", "Balkonkraftwerk im Mehrfamilienhaus",
                Collections.singletonList(node), Arrays.asList("Balkonkraftwerk Anmeldung Netzbetreiber",
                "Balkonkraftwerk Anmeldung Formular", "Balkonkraftwerk Ertrag Winter"),
                Collections.singletonList("Werbung"), 2, 2)
                .withArea("IN SCOPE\n- Balkonkraftwerke bis 800 W im Mehrfamilienhaus\n\nEXCLUSIONS\n"
                        + "- Freiflaechenanlagen")
                .withNewTopics(Collections.singletonList("Mieterstrom"))
                .withPreferredSources(Arrays.asList("bundesnetzagentur.de", "Merkblatt"));

        assertEquals(expected, QueryPlanner.conceptPrompt(request, node, node.getBaseQuery(),
                new LinkedHashSet<String>(request.getQueriesRun())));
        for (int context : new int[]{0, 16384, 8192}) {
            BoundChat chat = new BoundChat(context).answer("not json")
                    .answer("{\"queries\":[\"Balkonkraftwerk Anmeldung Frist\"]}");
            Run run = plan(chat, request);
            assertEquals(2, chat.calls.size());
            for (List<ChatMessage> call : chat.calls) {
                assertEquals(QueryPlanner.CONCEPT_SYSTEM, call.get(0).getContent());
                assertEquals(expected, call.get(1).getContent());
            }
            assertEquals(4, chat.calls.get(1).size());
            assertEquals("not json", chat.calls.get(1).get(2).getContent());
            assertFalse(run.log, run.log.contains("shortened"));
            assertEquals(Arrays.asList("Balkonkraftwerk Anmeldung Netzbetreiber", "Balkonkraftwerk Anmeldung Frist"),
                    run.node().queries());
        }
    }

    @Test
    public void anUnknownContextSendsTheLongRequestUnchanged() {
        BoundChat chat = new BoundChat(0).answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
        ConceptQueryPlan.Request request = longPlan(null);
        Run run = plan(chat, request);
        String prompt = chat.calls.get(0).get(1).getContent();
        LinkedHashSet<String> known = new LinkedHashSet<String>(request.getQueriesRun());
        assertEquals(QueryPlanner.conceptPrompt(request, request.getNodes().get(0), query(OWN, 1), known), prompt);
        assertEquals(700, lines(section(prompt, "ALREADY SEARCHED")).size());
        assertTrue(tokens(chat.calls.get(0)) + ANSWER + MARGIN > 16384);
        assertFalse(run.log, run.log.contains("shortened"));
    }

    // ------------------------------------------------------------------ (b) an oversized request is cut

    @Test
    public void theOldestSearchesOfTheOtherNodesGoFirstAndNoMoreThanNeeded() {
        for (int context : CONTEXTS) {
            BoundChat chat = new BoundChat(context).answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
            Run run = plan(chat, longPlan(null));

            assertEquals(1, chat.calls.size());
            assertEquals(Integer.valueOf(ANSWER), chat.budgets.get(0));
            List<ChatMessage> sent = chat.calls.get(0);
            assertFits(sent, context);
            String prompt = sent.get(1).getContent();
            List<String> searched = lines(section(prompt, "ALREADY SEARCHED"));
            int hidden = number(searched.get(0), "(", " earlier searches of the plan not shown)");
            List<String> shown = searched.subList(1, searched.size());

            // the node's own lines all stay, in their place; of the others the newest stay
            assertTrue(shown.containsAll(ownLines()));
            List<String> others = others();
            assertTrue("" + hidden, hidden > 0 && hidden < others.size());
            List<String> shownOthers = new ArrayList<String>(shown);
            shownOthers.removeAll(ownLines());
            assertEquals(others.subList(hidden, others.size()), shownOthers);
            assertFalse(prompt.contains("- " + query(0, 1) + "\n"));
            assertTrue(prompt.contains("- " + query(LABELS.length - 1, ROUNDS) + "\n"));

            // no more than needed: with the newest line left out shown again the call would not fit
            String next = others.get(hidden - 1);
            int oneMore = chars(sent) + ("- " + next + "\n").length() - 1;
            assertTrue(context + ": " + oneMore, (oneMore + 2) / 3 + ANSWER + MARGIN > context);

            // the later steps were not needed: every other part is whole
            assertTrue(prompt.contains("AREA OF THE BOOK\n" + area() + "\n\n"));
            assertEquals(ownNode().getWorkerNotes(), lines(section(prompt, "WHAT THE PAGE WORKERS REPORTED")));
            assertEquals(domains(), lines(section(prompt, "DOMAINS FOUND SO FAR")));
            assertTrue(prompt.contains("- " + FOUND_NOTHING + "\n"));
            assertTrue(prompt.contains("RESEARCH CYCLE\n3 "));
            assertTrue(prompt.endsWith("other kinds of document, other sub-aspects."));

            // the log says what was cut
            int full = QueryPlanner.conceptPrompt(longPlan(null), ownNode(), query(OWN, 1),
                    new LinkedHashSet<String>(queriesRun())).length();
            assertTrue(run.log, run.log.contains("[query-plan] concept planner prompt of node n3 shortened from "
                    + full + " to " + prompt.length() + " characters to fit the context of "
                    + context + " tokens: ALREADY SEARCHED without the " + hidden + " oldest of " + others.size()
                    + " searches of other nodes (the node's own 5 kept)"));
            assertTrue(run.log, run.log.contains("; now prompt about " + tokens(sent) + " tokens (" + chars(sent)
                    + " characters in all messages) + answer 256 + margin 1024"));
            assertFalse(run.log, run.log.contains("held searches"));
            assertEquals(Arrays.asList(query(OWN, 1), "Anmeldung Frist Netzbetreiber"), run.node().queries());
            assertEquals("", run.node().getNote());
        }
    }

    private static String heldSearch(int i) {
        return "search \"Balkonkraftwerk Anmeldung Formular " + i + "\" held for the next research cycle: the search "
                + "budget of this cycle was spent";
    }

    /** The count line of held searches not shown, in the host's words (SearchPlanCycles.heldNotes). */
    private static String heldCount(int count) {
        return count + (count == 1 ? " more search the page workers suggested also waits"
                : " more searches the page workers suggested also wait") + " for this cycle";
    }

    private static ConceptQueryPlan.Request heldPlan(int held, String count, int topicChars) {
        List<String> notes = new ArrayList<String>(Arrays.asList(
                "worker 1 read https://example.org/a: nothing new on the registration",
                "worker 2 read https://example.org/b: nothing new on the registration"));
        for (int i = 1; i <= held; i++) {
            notes.add(heldSearch(i));
        }
        if (count != null) {
            notes.add(count);
        }
        String base = "Balkonkraftwerk Anmeldung Netzbetreiber";
        ConceptQueryPlan.Node node = new ConceptQueryPlan.Node("n1", "Anmeldung", Arrays.asList("Anmeldung"), "",
                base, Collections.<String>emptyList(), notes, Collections.<String>emptyList());
        return new ConceptQueryPlan.Request("de", "Balkonkraftwerk", Collections.singletonList(node),
                Collections.singletonList(base), Collections.<String>emptyList(), 2, 3)
                .withNewTopics(Collections.singletonList(new String(new char[topicChars]).replace('\0', 'x')));
    }

    @Test
    public void theLineThatCountsTheHeldSearchesCountsTheOnesACutLeavesOut() {
        // {held searches, the host's count line (null: none), the number it names}
        Object[][] cases = {{9, heldCount(4), 4}, {9, heldCount(1), 1}, {5, null, 0}};
        for (int context : CONTEXTS) {
            for (Object[] c : cases) {
                int held = (Integer) c[0];
                String count = (String) c[1];
                int hostMore = (Integer) c[2];
                // two and a half held searches over: the size of the call is linear in the topic's length
                int probe = chars(probeCall(heldPlan(held, count, 100)));
                int line = ("- " + heldSearch(1) + "\n").length();
                int allowed = (context - ANSWER - MARGIN) * 3;
                int full = allowed + 2 * line + line / 2;
                ConceptQueryPlan.Request request = heldPlan(held, count, 100 + full - probe);
                assertEquals(full, chars(probeCall(request)));
                // the fewest held searches out that fit, with the count line as it then reads
                int oldCount = count == null ? 0 : ("- " + count + "\n").length();
                int out = 1;
                while (full - out * line - oldCount + ("- " + heldCount(hostMore + out) + "\n").length() > allowed) {
                    out++;
                }
                assertTrue(out > 1 && out < held);

                BoundChat chat = new BoundChat(context).answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
                Run run = plan(chat, request);
                assertEquals(1, chat.calls.size());
                List<ChatMessage> sent = chat.calls.get(0);
                assertFits(sent, context);
                List<String> expected = new ArrayList<String>(Arrays.asList(
                        "worker 1 read https://example.org/a: nothing new on the registration",
                        "worker 2 read https://example.org/b: nothing new on the registration"));
                for (int i = out + 1; i <= held; i++) {
                    expected.add(heldSearch(i));
                }
                expected.add(heldCount(hostMore + out));
                String prompt = sent.get(1).getContent();
                assertEquals(expected, lines(section(prompt, "WHAT THE PAGE WORKERS REPORTED")));
                assertTrue(run.log, run.log.contains("tokens: without the " + out + " oldest of " + held
                        + " held searches; now prompt about "));
            }
        }
    }

    /** The call a request makes when nothing bounds it. */
    private static List<ChatMessage> probeCall(ConceptQueryPlan.Request request) {
        BoundChat chat = new BoundChat(0).answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
        plan(chat, request);
        return chat.calls.get(0);
    }

    @Test
    public void aRepeatOfASearchNoLongerShownIsStillRefused() {
        for (int context : CONTEXTS) {
            String hiddenRepeat = query(0, 1);
            BoundChat chat = new BoundChat(context)
                    .answer("{\"queries\":[\"" + hiddenRepeat.toLowerCase(Locale.ROOT) + "\"]}")
                    .answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
            Run run = plan(chat, longPlan(null));

            assertEquals(2, chat.calls.size());
            assertFalse(chat.calls.get(0).get(1).getContent().contains(hiddenRepeat));
            List<ChatMessage> repair = chat.calls.get(1);
            assertEquals(4, repair.size());
            assertTrue(repair.get(3).getContent(), repair.get(3).getContent().startsWith("Your answer was rejected: "));
            assertTrue(repair.get(3).getContent(), repair.get(3).getContent().contains("(already searched)"));
            assertFits(repair, context);
            assertTrue(run.log, run.log.contains("concept planner repair of node n3 shortened from "));
            assertEquals(Arrays.asList(query(OWN, 1), "Anmeldung Frist Netzbetreiber"), run.node().queries());
        }
    }

    @Test
    public void theVariantsPlannedEarlierInTheRequestAreTheNewestAndStay() {
        ConceptQueryPlan.Node other = new ConceptQueryPlan.Node("n5", LABELS[4], Arrays.asList("Balkonkraftwerk",
                LABELS[4]), "root", query(4, 1));
        for (int context : CONTEXTS) {
            BoundChat chat = new BoundChat(context).answer("{\"queries\":[\"Ertrag Winter Messung Osthang\"]}")
                    .answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
            ConceptQueryPlan.Request request = new ConceptQueryPlan.Request("de", "Balkonkraftwerk",
                    Arrays.asList(other, ownNode()), queriesRun(), Collections.<String>emptyList(), 3, 3)
                    .withArea(area());
            plan(chat, request);
            String second = chat.calls.get(1).get(1).getContent();
            List<String> searched = lines(section(second, "ALREADY SEARCHED"));
            assertTrue(searched.get(0), searched.get(0).endsWith(" earlier searches of the plan not shown)"));
            assertEquals("Ertrag Winter Messung Osthang", searched.get(searched.size() - 1));
            assertFits(chat.calls.get(1), context);
        }
    }

    @Test
    public void everyStepRunsInItsOrderWhenTheEarlierOnesAreNotEnough() {
        String area = area();
        for (int context : CONTEXTS) {
            // the request without new topics, as the builder renders it
            BoundChat unbound = new BoundChat(0).answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
            plan(unbound, longPlan(null));
            int full = chars(unbound.calls.get(0));
            // what steps 1 to 5 can take out at most
            int steps = 0;
            for (String other : others()) {
                steps += ("- " + other + "\n").length();
            }
            steps -= ("(" + others().size() + " earlier searches of the plan not shown)\n").length();
            // the five held searches; their count line stays ("3 more" becomes "8 more", as long)
            for (String held : heldNotes().subList(0, 5)) {
                steps += ("- " + held + "\n").length();
            }
            for (String team : teamNotes().subList(0, 4)) {
                steps += ("- " + team + "\n").length();
            }
            for (String domain : domains().subList(8, 20)) {
                steps += ("- " + domain + "\n").length();
            }
            steps += 3 * (query(OWN, 97) + "; ").length();
            // new topics (never cut) so that after steps 1 to 5 about 1,400 characters of the area must go too
            int allowed = (context - ANSWER - MARGIN) * 3;
            int filler = allowed + 1400 - (full - steps) - "NEW TOPICS IN THE MATERIAL\n\n".length();
            BoundChat chat = new BoundChat(context).answer("{\"queries\":[\"Anmeldung Frist Netzbetreiber\"]}");
            Run run = plan(chat, longPlan(topics(filler)));

            assertEquals(1, chat.calls.size());
            List<ChatMessage> sent = chat.calls.get(0);
            assertFits(sent, context);
            String prompt = sent.get(1).getContent();
            // 1. every search of the other nodes left out, the node's own all kept
            List<String> searched = lines(section(prompt, "ALREADY SEARCHED"));
            assertEquals("(" + others().size() + " earlier searches of the plan not shown)", searched.get(0));
            assertEquals(ownLines(), searched.subList(1, searched.size()));
            // 3. the newest two reports; 2. no held search, the count line counts the five left out too
            List<String> reports = new ArrayList<String>(teamNotes().subList(4, 6));
            reports.add("8 more searches the page workers suggested also wait for this cycle");
            assertEquals(reports, lines(section(prompt, "WHAT THE PAGE WORKERS REPORTED")));
            // 4. the first eight domains
            assertEquals(domains().subList(0, 8), lines(section(prompt, "DOMAINS FOUND SO FAR")));
            // 5. the newest query that found nothing
            assertTrue(prompt.contains("- found nothing: " + query(OWN, 100) + "\n"));
            // 6. the area cut at a line, not below its floor, and no further than needed
            String shownArea = section(prompt, "AREA OF THE BOOK");
            assertTrue(shownArea.endsWith("\n(the rest of the area is not shown)"));
            String kept = shownArea.substring(0, shownArea.length() - "\n(the rest of the area is not shown)".length());
            assertTrue(area.startsWith(kept + "\n"));
            assertTrue(kept.length() + "", kept.length() >= 1400 && kept.length() < area.length() - 1000);
            int oneMoreLine = chars(sent) + AREA_LINE + 1;
            assertTrue((oneMoreLine + 2) / 3 + ANSWER + MARGIN > context);
            // never cut
            assertTrue(prompt.startsWith("LANGUAGE\nGerman\n\nBOOK\nBalkonkraftwerk im Mehrfamilienhaus\n\n"));
            assertTrue(prompt.contains("NODE\nAnmeldung\nPATH\nBalkonkraftwerk > Anmeldung\n\nBASE QUERY\n"
                    + query(OWN, 1) + "\n\nRESEARCH CYCLE\n3 "));
            assertTrue(prompt.contains("- THIN: 2 distinct passages from 1 sources\n"));
            assertTrue(prompt.contains("BLACKLIST\n- Werbung\n"));
            assertTrue(prompt.contains("TASK: write at most 3 other search queries for the node, in German."));
            assertEquals(QueryPlanner.CONCEPT_SYSTEM, sent.get(0).getContent());
            // the log names every step, in its order
            String[] order = {"ALREADY SEARCHED without the " + others().size() + " oldest of " + others().size(),
                    "without the 5 oldest of 5 held searches", "without the 4 oldest of 6 page worker reports",
                    "DOMAINS FOUND SO FAR without the last 12 of 20",
                    "without the 3 oldest of 4 queries that found nothing",
                    "AREA OF THE BOOK cut from " + area.length() + " to " + shownArea.length() + " characters"};
            int at = run.log.indexOf("characters to fit the context of " + context + " tokens: ");
            assertTrue(run.log, at >= 0);
            for (String step : order) {
                int next = run.log.indexOf(step, at);
                assertTrue(step + " in " + run.log, next > at);
                at = next;
            }
            assertEquals(2, run.node().queries().size());
        }
    }

    // ------------------------------------------------------------------ (c) below the floor nothing is sent

    @Test
    public void belowTheFloorNothingIsSentAndTheNoteSaysWhy() {
        for (int context : CONTEXTS) {
            // new topics, which are never cut, larger than the whole context
            BoundChat chat = new BoundChat(context);
            Run run = plan(chat, longPlan(topics(context * 3)));

            assertEquals(0, chat.calls.size());
            ConceptQueryPlan.NodePlan node = run.node();
            assertEquals(Collections.singletonList(query(OWN, 1)), node.queries());
            assertTrue(node.getNote(), node.getNote().startsWith(
                    "request too large for the model's context, nothing sent, base query only: prompt about "));
            assertTrue(node.getNote(), node.getNote().contains(" + answer 256 + margin 1024 exceed the model's "
                    + "context of " + context + " tokens, even shortened as far as allowed (ALREADY SEARCHED "));
            assertTrue(node.getNote(), node.getNote().contains("AREA OF THE BOOK cut from "));
            assertFalse(node.getNote(), node.getNote().contains("invalid planner answer"));
            assertEquals(ConceptQueryPlan.FAILURE_CONTEXT, node.getFailure());
            int tokens = number(node.getNote(), "prompt about ", " tokens");
            assertTrue(tokens + ANSWER + MARGIN > context);
            // the sizes add up by the stated rule: all characters / 3, of them the system prompt and the prompt
            int all = number(node.getNote(), " tokens (", " characters in all messages, ");
            int planner = number(node.getNote(), " characters in all messages, ", " of them the planner prompt)");
            assertEquals((all + 2) / 3, tokens);
            assertEquals(QueryPlanner.CONCEPT_SYSTEM.length(), all - planner);
            assertTrue(run.log, run.log.contains(
                    "[query-plan] concept planner prompt of node n3 not sent: prompt about "));
        }
    }

    @Test
    public void aRepairThatDoesNotFitIsNotSent() {
        for (int context : CONTEXTS) {
            // a first call 10 tokens below the limit: the repair adds the answer and the rejection, about 40 tokens
            ConceptQueryPlan.Node node = new ConceptQueryPlan.Node("n1", "Anmeldung", Arrays.asList("Anmeldung"),
                    "", "Balkonkraftwerk Anmeldung Netzbetreiber");
            ConceptQueryPlan.Request bare = new ConceptQueryPlan.Request("de", "Balkonkraftwerk",
                    Collections.singletonList(node), null, null, 2);
            int target = (context - ANSWER - MARGIN - 10) * 3;
            int left = target - QueryPlanner.CONCEPT_SYSTEM.length()
                    - QueryPlanner.conceptPrompt(bare, node, node.getBaseQuery(),
                    Collections.singletonList(node.getBaseQuery())).length()
                    - "NEW TOPICS IN THE MATERIAL\n\n".length();
            List<String> topics = new ArrayList<String>();
            while (left > 0) {
                String prefix = "Thema " + topics.size() + ": ";
                int body = Math.max(1, Math.min(150, left - 3 - prefix.length()));
                String topic = prefix + new String(new char[body]).replace('\0', 'x');
                topics.add(topic);
                left -= topic.length() + 3;
            }
            ConceptQueryPlan.Request request = bare.withNewTopics(topics);
            BoundChat chat = new BoundChat(context).answer("not json at all");
            Run run = plan(chat, request);

            assertEquals(1, chat.calls.size());
            int first = tokens(chat.calls.get(0));
            assertTrue(first + "", first + ANSWER + MARGIN <= context && first + ANSWER + MARGIN > context - 40);
            assertEquals(Collections.singletonList("Balkonkraftwerk Anmeldung Netzbetreiber"), run.node().queries());
            String note = run.node().getNote();
            assertTrue(note, note.startsWith("invalid planner answer, base query only: "));
            assertEquals(ConceptQueryPlan.FAILURE_INVALID, run.node().getFailure());
            assertTrue(note, note.contains("; the repair was not sent, it does not fit the model's context: prompt "
                    + "about "));
            assertTrue(note, note.endsWith("and nothing in the prompt can be shortened"));
            assertTrue(note, note.contains("exceed the model's context of " + context + " tokens"));
            // the repair's size counts its answer and rejection too, and adds up by the stated rule
            String sizes = note.substring(note.indexOf("; the repair was not sent"));
            int tokens = number(sizes, "prompt about ", " tokens");
            int all = number(sizes, " tokens (", " characters in all messages, ");
            int planner = number(sizes, " characters in all messages, ", " of them the planner prompt)");
            assertEquals((all + 2) / 3, tokens);
            assertEquals(chars(chat.calls.get(0)) - QueryPlanner.CONCEPT_SYSTEM.length(), planner);
            assertTrue(all - planner > QueryPlanner.CONCEPT_SYSTEM.length() + "not json at all".length());
            assertTrue(tokens + ANSWER + MARGIN > context);
            assertTrue(run.log, run.log.contains("[query-plan] concept planner repair of node n1 not sent: "));
        }
    }

    // ------------------------------------------------------------------ a failed call says so

    @Test
    public void aFailedCallSaysTheCallFailedNotThatTheAnswerWasInvalid() {
        for (int context : CONTEXTS) {
            BoundChat chat = new BoundChat(context)
                    .answer(MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "offline"));
            Run run = plan(chat, longPlan(null));
            String note = run.node().getNote();
            assertEquals("model call failed (PROVIDER_FAILURE), base query only: offline", note);
            assertEquals(ConceptQueryPlan.FAILURE_CALL, run.node().getFailure());
            assertEquals(1, chat.calls.size());

            BoundChat repairFails = new BoundChat(context).answer("not json")
                    .answer(MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "timeout"));
            assertEquals("model call failed (PROVIDER_FAILURE), base query only: timeout",
                    plan(repairFails, longPlan(null)).node().getNote());
        }
    }

    @Test
    public void theAreaIsCutAtALineToItsFloor() {
        List<String> cuts = ConceptPromptFit.areaCuts(area());
        assertNotNull(cuts);
        String floor = cuts.get(cuts.size() - 1);
        assertTrue(floor, floor.length() <= ConceptPromptFit.AREA_FLOOR_CHARS + 40);
        assertTrue(floor.endsWith("Mehrfamilienhaus\n(the rest of the area is not shown)"));
        for (int i = 1; i < cuts.size(); i++) {
            assertTrue(cuts.get(i).length() < cuts.get(i - 1).length());
        }
        assertTrue(ConceptPromptFit.areaCuts("IN: kurz\nOUT: lang").isEmpty());
        String oneLine = new String(new char[3000]).replace('\0', 'a').replaceAll("a{9}", "aaaaaaaa ");
        List<String> oneLineCuts = ConceptPromptFit.areaCuts(oneLine);
        assertEquals(1, oneLineCuts.size());
        assertTrue(oneLineCuts.get(0).length() <= ConceptPromptFit.AREA_FLOOR_CHARS + 40);
    }
}
