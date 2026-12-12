package com.aresstack.askai.research.runtime.acquire;

import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.ResearchTeamAgent;
import com.aresstack.askai.research.runtime.team.mailbox.AgentMailbox;
import com.aresstack.askai.research.runtime.team.mailbox.AgentMessage;
import com.aresstack.askai.research.runtime.team.mailbox.InMemoryMailboxStore;
import com.aresstack.askai.research.runtime.team.mailbox.WorkerAnswerParser;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/**
 * A16: every page worker call fits the bound model's context (prompt at three characters a token + answer budget +
 * margin). The worker runs with its real prompt builder over {@link PageWorker#chatModel} and a fake team chat that
 * reports a bound context of 16,384 (the product default) or 8,192 tokens and records what was sent.
 */
public class PageWorkerContextFitTest {

    private static final int BUDGET = 512;
    private static final int MARGIN = ResearchTeamAgent.CONTEXT_MARGIN_TOKENS;
    private static final int[] CONTEXTS = {16384, 8192};
    private static final String URL = "https://a.example/ratgeber";
    private static final String GOOD = "SUMMARY: Die Seite erklärt die Anmeldung beim Netzbetreiber.\n"
            + "USEFUL: yes - konkret und aktuell\nFOLLOW: 1, 2\nSEARCH: none";

    /** A team chat with a bound context: records each request and its budget, answers from a script. */
    private static final class FakeChat implements MainModelChat {
        int context;
        final List<List<ChatMessage>> sent = new ArrayList<List<ChatMessage>>();
        final List<Integer> budgets = new ArrayList<Integer>();
        final List<MainModelChatResult> script = new ArrayList<MainModelChatResult>();

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            sent.add(new ArrayList<ChatMessage>(messages));
            budgets.add(maxOutputTokens);
            return script.isEmpty() ? MainModelChatResult.ok(GOOD) : script.remove(0);
        }

        @Override
        public int contextTokens() {
            return context;
        }

        public String modelName() {
            return "slot phase.research.worker";
        }
    }

    /** One worker of one team query with its own mailbox; worker 2 has written {@code messages} messages to it. */
    private static final class Run {
        final AgentMailbox mailbox;
        final FakeChat chat = new FakeChat();
        final List<String> log = new ArrayList<String>();
        final PageWorker worker;

        Run(int context, int pageCharacters, String area, int messages) throws IOException {
            mailbox = AgentMailbox.open("run", new InMemoryMailboxStore());
            mailbox.registerWorker("q1");
            mailbox.registerWorker("q2");
            for (int i = 1; i <= messages; i++) {
                assertTrue(mailbox.send("q2", "worker 1", message(i)).isAccepted());
            }
            chat.context = context;
            worker = new PageWorker(PageWorker.chatModel(chat, BUDGET), mailbox, "q1", "Anmeldung und Zähler",
                    "Balkonkraftwerk im Mietshaus", 2, pageCharacters, 2, area, new PageWorker.Log() {
                        public void line(String text) {
                            log.add(text);
                        }
                    });
        }

        String user(int call) {
            return chat.sent.get(call).get(1).getContent();
        }

        String logged(String part) {
            for (String line : log) {
                if (line.contains(part)) {
                    return line;
                }
            }
            return null;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // (a) a request that fits goes out unchanged

    @Test
    public void aRequestWithTheDefaultsFitsAndIsSentUnchanged() throws IOException {
        for (int context : CONTEXTS) {
            // the defaults: 12,000 characters of a longer page, a modest area, five links, a full inbox
            Run today = new Run(0, 12000, area(1500), 5);
            Run fitted = new Run(context, 12000, area(1500), 5);
            assertNotNull(today.worker.judge(page(20000)));
            PageJudge.Verdict verdict = fitted.worker.judge(page(20000));
            assertNotNull(verdict);
            assertEquals(1, fitted.chat.sent.size());
            assertEquals(texts(today.chat.sent.get(0)), texts(fitted.chat.sent.get(0))); // byte-identical
            assertFits(fitted.chat.sent.get(0), context);
            assertEquals(Integer.valueOf(BUDGET), fitted.chat.budgets.get(0));
            assertTrue(fitted.user(0).contains("20000 characters, cut):"));
            assertEquals(12000, shownText(fitted.user(0)).length());
            assertNull(fitted.logged("shortened"));
            assertTrue(fitted.mailbox.takeInbox("q1").isEmpty()); // all five messages were processed
        }
    }

    @Test
    public void anUnknownContextSendsTheRequestAsItIs() throws IOException {
        Run today = new Run(0, 40000, area(30000), 5);
        assertNotNull(today.worker.judge(page(40000)));
        assertEquals(today.worker.prompt(page(40000), handedOut(today, 5)), today.user(0));
        assertNull(today.logged("shortened"));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // (b) an oversized request is cut in the order of the spec, fits and is cut no further than needed

    @Test
    public void aFortyThousandCharacterPageIsCutToTheLongestTextThatFits() throws IOException {
        for (int context : CONTEXTS) {
            Run run = new Run(context, 40000, area(3000), 5); // the page-text setting raised to 40,000
            Run today = new Run(0, 40000, area(3000), 5);
            assertNotNull(today.worker.judge(page(40000)));
            int before = chars(today.chat.sent.get(0));
            assertTrue(tokens(before) + BUDGET + MARGIN > context); // today it would be refused

            PageJudge.Verdict verdict = run.worker.judge(page(40000));
            assertNotNull(verdict);
            assertTrue(verdict.isUseful());
            assertEquals(1, run.chat.sent.size());
            List<ChatMessage> sent = run.chat.sent.get(0);
            assertFits(sent, context);
            String user = run.user(0);
            int shown = shownText(user).length();
            assertTrue(shown < 40000 && shown >= PageWorker.FLOOR_CHARS);
            assertTrue(user.contains("40000 characters, cut):"));
            // cut no further than needed: one more character of page text would not fit
            assertTrue(tokens(chars(sent) + 1) + BUDGET + MARGIN > context);
            // only the page text was cut: all links and all messages are there, the system prompt is whole
            assertEquals(5, linksShown(user));
            assertEquals(5, messagesShown(user));
            assertEquals(PageWorker.SYSTEM, sent.get(0).getContent());
            assertTrue(user.contains(area(3000)));
            String line = run.logged("shortened");
            assertEquals("[page-worker q1] request for " + URL + " shortened from " + before + " to " + chars(sent)
                    + " characters to fit the context of " + context + " tokens: page text cut from 40000 to "
                    + shown + " characters (prompt about " + tokens(chars(sent)) + " tokens + answer " + BUDGET
                    + " + margin " + MARGIN + ")", line);
            assertTrue(run.mailbox.takeInbox("q1").isEmpty());
        }
    }

    @Test
    public void aLargeAreaAndAFullInboxAreCutInOrderAndTheMessagesLeftOutStayInTheInbox() throws IOException {
        for (int context : CONTEXTS) {
            // the area fills the room so that the page text at its floor and two links are not enough
            int fence = (context - BUDGET - MARGIN) * 3 - 5500;
            Run run = new Run(context, 12000, area(fence), 5);
            PageJudge.Verdict verdict = run.worker.judge(page(15000));
            assertNotNull(verdict);
            assertEquals(1, run.chat.sent.size());
            List<ChatMessage> sent = run.chat.sent.get(0);
            assertFits(sent, context);
            String user = run.user(0);
            // never cut: system prompt, area, query, address and title
            assertEquals(PageWorker.SYSTEM, sent.get(0).getContent());
            assertTrue(user.contains(area(fence)));
            assertTrue(user.contains("Query that found the page: Balkonkraftwerk Mietshaus Genehmigung"));
            assertTrue(user.contains("PAGE " + URL + " (Ratgeber, 15000 characters, cut):"));
            // 1. page text to its floor (it gets back only what the messages left out free beyond the need)
            int shown = shownText(user).length();
            assertTrue(shown >= PageWorker.FLOOR_CHARS && shown < 12000);
            // 2. links down to two
            assertEquals(2, linksShown(user));
            // 3. the oldest messages left out, at least one kept
            int kept = messagesShown(user);
            assertTrue("kept " + kept, kept >= 1 && kept < 5);
            int left = 5 - kept;
            for (int i = 1; i <= 5; i++) {
                assertEquals(i > left, user.contains(message(i)));
            }
            // cut no further than needed: at the floor, the newest message left out back would not fit
            int withIt = chars(sent) - (shown - PageWorker.FLOOR_CHARS) + ("\n- worker 2: " + message(left)).length();
            assertTrue(tokens(withIt) + BUDGET + MARGIN > context);
            String line = run.logged("shortened");
            assertNotNull(line);
            assertTrue(line, line.contains("to fit the context of " + context + " tokens: page text cut from 12000 to "
                    + shown + " characters, links cut from 5 to 2, the "
                    + (left == 1 ? "oldest" : left + " oldest") + " of 5 messages left out (kept for a later page)"));
            // the messages left out are not lost: they come back at the next page, the shown ones are delivered
            List<AgentMessage> again = run.mailbox.takeInbox("q1");
            assertEquals(left, again.size());
            for (int i = 0; i < left; i++) {
                assertEquals(message(i + 1), again.get(i).getText());
            }
            // the answer can only pick links that were shown
            assertEquals(Arrays.asList(1, 2), verdict.getFollow());
        }
    }

    @Test
    public void theWholePageIsGivenBackWhenItFitsWithoutTheCutMark() throws IOException {
        for (int context : CONTEXTS) {
            int room = (context - BUDGET - MARGIN) * 3; // characters the call may have
            // the target: the whole 2,600-character page (no cut mark), two links, the newest of two messages; the
            // area is sized so that the target just fits and the text cut by one character (cut mark) would not
            int fence = room - 4000;
            int target = targetChars(context, fence);
            fence += room - target;
            while ((target = targetChars(context, fence)) > room) {
                fence--;
            }
            assertTrue("target " + target + " of " + room, target > room - 4);
            Run run = new Run(context, 12000, area(fence), 2);
            PageJudge.Verdict verdict = run.worker.judge(page(2600));
            assertNotNull(verdict);
            List<ChatMessage> sent = run.chat.sent.get(0);
            assertFits(sent, context);
            assertEquals(target, chars(sent));
            String user = run.user(0);
            assertTrue(user, user.contains("PAGE " + URL + " (Ratgeber, 2600 characters):"));
            assertEquals(2600, shownText(user).length());
            assertEquals(2, linksShown(user));
            assertEquals(1, messagesShown(user));
            assertTrue(user.contains(message(2)));
            String line = run.logged("shortened");
            assertNotNull(line);
            assertTrue(line, line.contains("to fit the context of " + context + " tokens: links cut from 5 to 2, "
                    + "the oldest of 2 messages left out (kept for a later page) ("));
            assertFalse(line, line.contains("page text cut"));
        }
    }

    @Test
    public void anUnboundedPageTextSettingIsCutToTheLongestTextThatFits() throws IOException {
        for (int context : CONTEXTS) {
            // the page-text setting 0 (no limit) reaches the worker as Integer.MAX_VALUE
            Run run = new Run(context, Integer.MAX_VALUE, area(3000), 5);
            PageJudge.Verdict verdict = run.worker.judge(page(2000000));
            assertNotNull(verdict);
            List<ChatMessage> sent = run.chat.sent.get(0);
            assertFits(sent, context);
            assertTrue(tokens(chars(sent) + 1) + BUDGET + MARGIN > context); // no further than needed
            String user = run.user(0);
            assertTrue(user.contains("2000000 characters, cut):"));
            assertEquals(5, linksShown(user));
            assertEquals(5, messagesShown(user));
            assertNotNull(run.logged("page text cut from 2000000 to " + shownText(user).length() + " characters ("));
        }
    }

    @Test
    public void theContextIsReadBeforeEveryCall() throws IOException {
        Run run = new Run(16384, 40000, area(3000), 0);
        assertNotNull(run.worker.judge(page(30000)));
        assertNull(run.logged("shortened")); // fits 16,384
        run.chat.context = 8192; // the binding was reloaded with a smaller context
        assertNotNull(run.worker.judge(page(30000)));
        assertFits(run.chat.sent.get(1), 8192);
        assertNotNull(run.logged("to fit the context of 8192 tokens: page text cut from 30000 to "));
    }

    // ---------------------------------------------------------------------------------------------------------------
    // (c) below the floor nothing is sent, and the log says why

    @Test
    public void belowTheFloorNothingIsSentAndTheLogNamesTheCause() throws IOException {
        for (int context : CONTEXTS) {
            int fence = (context - BUDGET - MARGIN) * 3; // the area alone fills the room
            Run run = new Run(context, 12000, area(fence), 5);
            assertNull(run.worker.judge(page(15000))); // no judgement: the funnel decides as it always did
            assertTrue(run.chat.sent.isEmpty());
            String line = run.logged("no usable answer");
            assertNotNull(line);
            assertTrue(line, line.startsWith("[page-worker q1] no usable answer for " + URL
                    + " (CONTEXT_TOO_LARGE: request for " + URL + " does not fit the context of " + context
                    + " tokens ("));
            assertTrue(line, line.contains(" tokens at the floor + answer " + BUDGET + " + margin " + MARGIN
                    + "; page text " + PageWorker.FLOOR_CHARS + " characters, 2 links, 1 message); not sent)"));
            int atFloor = Integer.parseInt(line.replaceAll(".* tokens \\((\\d+) tokens at the floor.*", "$1"));
            assertTrue(atFloor + BUDGET + MARGIN > context);
            assertEquals(5, run.mailbox.takeInbox("q1").size()); // all messages stay for the next page
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // the repair round

    @Test
    public void aFailedCallGetsNoRepairAndTheLogKeepsItsCause() throws IOException {
        for (int context : CONTEXTS) {
            Run run = new Run(context, 12000, area(1500), 2);
            run.chat.script.add(MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE,
                    "main-model call failed: HTTP 500 input length exceeds the context length"));
            assertNull(run.worker.judge(page(15000)));
            assertEquals(1, run.chat.sent.size()); // no repair of a call that failed
            assertEquals("[page-worker q1] no usable answer for " + URL + " (the call failed: PROVIDER_FAILURE: "
                    + "main-model call failed: HTTP 500 input length exceeds the context length; no repair)",
                    run.logged("no usable answer"));
            assertEquals(2, run.mailbox.takeInbox("q1").size());
        }
    }

    @Test
    public void anAnswerWithoutSummaryGetsItsRepairAndTheRepairIsFittedToo() throws IOException {
        for (int context : CONTEXTS) {
            Run run = new Run(context, 40000, area(3000), 3);
            run.chat.script.add(MainModelChatResult.ok("I think the page is fine and worth reading."));
            PageJudge.Verdict verdict = run.worker.judge(page(40000));
            assertNotNull(verdict);
            assertEquals(2, run.chat.sent.size());
            List<ChatMessage> repair = run.chat.sent.get(1);
            assertEquals(4, repair.size());
            assertEquals("I think the page is fine and worth reading.", repair.get(2).getContent());
            assertFits(run.chat.sent.get(0), context);
            assertFits(repair, context);
            assertTrue(tokens(chars(repair) + 1) + BUDGET + MARGIN > context); // no further than needed
            assertTrue(shownText(run.user(1)).length() < shownText(run.user(0)).length());
            String line = run.logged("repair request for " + URL + " shortened from " + (chars(run.chat.sent.get(0))
                    + repair.get(2).getContent().length() + repair.get(3).getContent().length()) + " to "
                    + chars(repair) + " characters to fit the context of " + context + " tokens: page text cut from "
                    + shownText(run.user(0)).length() + " to " + shownText(run.user(1)).length() + " characters");
            assertNotNull(run.log.toString(), line);
            assertTrue(run.mailbox.takeInbox("q1").isEmpty());
        }
    }

    @Test
    public void aRepairThatDoesNotFitEvenAtTheFloorIsNotSent() throws IOException {
        for (int context : CONTEXTS) {
            Run run = new Run(context, 40000, area(3000), 3);
            // a long answer without SUMMARY: the repair round would have to carry it
            run.chat.script.add(MainModelChatResult.ok(words((context - BUDGET - MARGIN) * 3)));
            assertNull(run.worker.judge(page(40000)));
            assertEquals(1, run.chat.sent.size());
            String line = run.logged("no usable answer");
            assertNotNull(line);
            assertTrue(line, line.startsWith("[page-worker q1] no usable answer for " + URL
                    + " (MISSING_SUMMARY; CONTEXT_TOO_LARGE: repair request for " + URL
                    + " does not fit the context of " + context + " tokens ("));
            assertTrue(line, line.endsWith("); not sent)"));
            assertEquals(3, run.mailbox.takeInbox("q1").size());
        }
    }

    @Test
    public void aRepairCutToFewerLinksReadsItsFollowPicksWithThoseLinks() throws IOException {
        for (int context : CONTEXTS) {
            int room = (context - BUDGET - MARGIN) * 3;
            // the repair at the floor with two links, without the earlier answer
            Run floor = new Run(0, PageWorker.FLOOR_CHARS, area(1500), 0);
            int repairBase = PageWorker.SYSTEM.length()
                    + floor.worker.prompt(page(15000, 2), new ArrayList<AgentMessage>()).length()
                    + WorkerAnswerParser.REPAIR_INSTRUCTION.length();
            // an earlier answer without SUMMARY so long that the repair keeps only two links (a third would not fit)
            String first = words(room - repairBase - 10);
            Run run = new Run(context, 12000, area(1500), 0);
            run.chat.script.add(MainModelChatResult.ok(first));
            run.chat.script.add(MainModelChatResult.ok("SUMMARY: Die Seite erklärt die Anmeldung beim Netzbetreiber.\n"
                    + "USEFUL: yes - konkret\nFOLLOW: 5, 4, 1, 2\nSEARCH: none"));
            PageJudge.Verdict verdict = run.worker.judge(page(15000));
            assertNotNull(verdict);
            assertEquals(2, run.chat.sent.size());
            assertEquals(5, linksShown(run.user(0))); // the first call fits as it is
            List<ChatMessage> repair = run.chat.sent.get(1);
            assertEquals(first, repair.get(2).getContent());
            assertFits(repair, context);
            assertEquals(2, linksShown(run.user(1)));
            // 5 and 4 were not shown in the repair: they take no FOLLOW place, the shown picks 1 and 2 are kept
            assertEquals(Arrays.asList(1, 2), verdict.getFollow());
            assertNotNull(run.logged(URL + " USEFUL yes - konkret FOLLOW [1, 2]"));
            String line = run.logged("repair request for " + URL + " shortened");
            assertNotNull(run.log.toString(), line);
            assertTrue(line, line.contains("links cut from 5 to 2"));
        }
    }

    @Test
    public void aFailedRepairCallIsLoggedWithItsCause() throws IOException {
        for (int context : CONTEXTS) {
            Run run = new Run(context, 12000, area(1500), 0);
            run.chat.script.add(MainModelChatResult.ok("I think the page is fine."));
            run.chat.script.add(MainModelChatResult.failure(MainModelChatResult.Status.TIMEOUT,
                    "no answer within 120 s"));
            assertNull(run.worker.judge(page(15000)));
            assertEquals(2, run.chat.sent.size());
            assertFits(run.chat.sent.get(1), context);
            assertEquals("[page-worker q1] no usable answer for " + URL + " (MISSING_SUMMARY; the repair call failed: "
                    + "TIMEOUT: no answer within 120 s)", run.logged("no usable answer"));
        }
    }

    // ---------------------------------------------------------------------------------------------------------------

    /**
     * The characters of a call with the area {@code fence}: the whole 2,600-character page (not cut), its first two
     * links and the newest of worker 2's two messages.
     */
    private static int targetChars(int context, int fence) throws IOException {
        Run probe = new Run(context, 12000, area(fence), 2);
        return PageWorker.SYSTEM.length()
                + probe.worker.prompt(page(2600, 2), handedOut(probe, 2).subList(1, 2)).length();
    }

    private static PageJudge.Page page(int textChars) {
        return page(textChars, 5);
    }

    private static PageJudge.Page page(int textChars, int linkCount) {
        List<String> links = new ArrayList<String>();
        for (int i = 1; i <= linkCount; i++) {
            links.add("https://quelle" + i + ".example/balkonkraftwerk/mietshaus/anmeldung/ratgeber-teil-" + i);
        }
        return new PageJudge.Page("Balkonkraftwerk Mietshaus Genehmigung", URL, "Ratgeber", words(textChars), links);
    }

    /** Running German text of exactly {@code chars} characters. */
    private static String words(int chars) {
        String sentence = "Ein Balkonkraftwerk im Mietshaus braucht die Zustimmung des Vermieters und eine Anmeldung. ";
        StringBuilder sb = new StringBuilder();
        while (sb.length() < chars) {
            sb.append(sentence);
        }
        return sb.substring(0, chars);
    }

    /** An area of the book of about {@code chars} characters. */
    private static String area(int chars) {
        String line = "IN: Balkonkraftwerk, Wechselrichter, Einspeisung, Mietrecht, Zählerwechsel. ";
        StringBuilder sb = new StringBuilder();
        while (sb.length() < chars) {
            sb.append(line);
        }
        return sb.substring(0, chars).trim();
    }

    /** Message {@code i} of worker 2: 600 characters, the mailbox's longest. */
    private static String message(int i) {
        StringBuilder sb = new StringBuilder("Nachricht " + i + ": Link " + i + " nennt die Regeln des Netzbetreibers.");
        while (sb.length() < 600) {
            sb.append(" Mehr dazu");
        }
        return sb.substring(0, 600);
    }

    /** The inbox of a run as it was handed out (the first {@code n} messages of worker 2, oldest first). */
    private static List<AgentMessage> handedOut(Run run, int n) {
        List<AgentMessage> out = new ArrayList<AgentMessage>();
        for (AgentMessage m : run.mailbox.messages()) {
            if (out.size() < n && "q1".equals(m.getRecipientTaskId())) {
                out.add(m);
            }
        }
        return out;
    }

    private static List<String> texts(List<ChatMessage> messages) {
        List<String> out = new ArrayList<String>();
        for (ChatMessage m : messages) {
            out.add(m.getRole() + ": " + m.getContent());
        }
        return out;
    }

    private static int chars(List<ChatMessage> messages) {
        int chars = 0;
        for (ChatMessage m : messages) {
            chars += m.getContent().length();
        }
        return chars;
    }

    /** The app's estimate: characters / 3, rounded up. */
    private static int tokens(int chars) {
        return (chars + 2) / 3;
    }

    private static void assertFits(List<ChatMessage> sent, int context) {
        int prompt = tokens(chars(sent));
        assertTrue("prompt " + prompt + " + answer " + BUDGET + " + margin " + MARGIN + " > " + context,
                prompt + BUDGET + MARGIN <= context);
    }

    private static String shownText(String user) {
        int start = user.indexOf("):\n", user.indexOf("\nPAGE ")) + 3;
        return user.substring(start, user.indexOf("\n\nLINKS (numbered):", start));
    }

    private static int linksShown(String user) {
        int count = 0;
        for (String line : user.split("\n")) {
            if (line.matches("\\d+\\. https://.*")) {
                count++;
            }
        }
        return count;
    }

    private static int messagesShown(String user) {
        return user.split("\n- worker 2: ", -1).length - 1;
    }

    @Test
    public void theHelpersMeasureWhatTheyClaim() {
        assertEquals(600, message(3).length());
        assertEquals(40000, words(40000).length());
        assertFalse(area(3000).endsWith(" "));
    }
}
