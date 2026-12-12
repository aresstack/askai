package com.aresstack.askai.research.runtime.acquire;

import com.aresstack.askai.research.runtime.inference.ResearchModelSlots;
import com.aresstack.askai.research.runtime.role.ResearchRole;
import com.aresstack.askai.research.runtime.role.RoleOutput;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.PromptBlockMeter;
import com.aresstack.askai.research.runtime.team.ResearchTeamAgent;
import com.aresstack.askai.research.runtime.team.mailbox.AgentMailbox;
import com.aresstack.askai.research.runtime.team.mailbox.AgentMessage;
import com.aresstack.askai.research.runtime.team.mailbox.MessagesForYouBlock;
import com.aresstack.askai.research.runtime.team.mailbox.WorkerAnswer;
import com.aresstack.askai.research.runtime.team.mailbox.WorkerAnswerParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * One page worker of the research team (plan T4, section 3): it gets one opened page, the node and the query it
 * belongs to, the candidate links and its inbox, and answers in plain labelled lines (SUMMARY, USEFUL, FOLLOW,
 * TO ORCHESTRATOR, TO WORKER n). Java does everything else: the prompt, the parsing with one repair, the routing
 * of its messages through the {@link AgentMailbox}, the decision about the source. No JSON, no state machine in
 * the prompt; one model call per page. Several page workers call the model at the same time, which is the point:
 * a small model answers many parallel requests with a higher total throughput.
 *
 * <p>Every call (the first and the repair) is fitted into the bound model's context before it is sent (A16): the
 * request is measured (three characters to a token) with the answer budget and a margin of
 * {@value ResearchTeamAgent#CONTEXT_MARGIN_TOKENS} tokens. A request that fits goes out unchanged. One that does not
 * is shortened in this order, measured again after each step: the page text down to {@value #FLOOR_CHARS}
 * characters, the candidate links (the last first) down to {@value #MIN_LINKS}, the inbox messages (the oldest first)
 * down to {@value #MIN_MESSAGES}; a message left out stays in the inbox for a later page. The system prompt, the area
 * of the book, the query and the page's address and title are never cut. When even that does not fit, nothing is
 * sent and the page gets no judgement, with the reason in the log. A call that failed gets no repair.</p>
 *
 * <p>Thread-safe per instance as long as one funnel run uses it (one page at a time); the mailbox is shared.</p>
 */
public final class PageWorker implements PageJudge {

    /** The model call of one page turn: system and user text in, the answer text out ({@code null} on failure). */
    public interface Model {
        String complete(List<Turn> messages);

        /**
         * The same call with the reason of a failure, so the worker can tell a call that failed (no repair then) from
         * an answer it cannot use. The default wraps {@link #complete}: {@code null} is a failure without a reason.
         */
        default Reply call(List<Turn> messages) {
            String text = complete(messages);
            return text == null ? Reply.failed("") : Reply.answer(text);
        }

        /**
         * The bound model's context in tokens, read before every call, so a new binding of the slot is seen;
         * 0 = unknown, then no fit runs and the request goes out as it is.
         */
        default int contextTokens() {
            return 0;
        }

        /**
         * The answer budget of every call in tokens; 0 = the model's own limit, the fit then reserves
         * {@value PageWorker#DEFAULT_ANSWER_TOKENS}.
         */
        default int answerTokens() {
            return 0;
        }
    }

    /** The outcome of one call: the answer text (possibly empty), or the reason the call failed. */
    public static final class Reply {
        private final String text;
        private final String failure;

        private Reply(String text, String failure) {
            this.text = text;
            this.failure = failure;
        }

        public static Reply answer(String text) {
            return new Reply(text == null ? "" : text, null);
        }

        /** @param reason status and detail of the failed call, "" when the transport gave none */
        public static Reply failed(String reason) {
            return new Reply(null, reason == null ? "" : reason);
        }

        public boolean isFailed() {
            return failure != null;
        }

        /** The answer text; {@code null} when the call failed. */
        public String getText() {
            return text;
        }

        /** Why the call failed; {@code null} when an answer came back. */
        public String getFailure() {
            return failure;
        }
    }

    /** One message of the page turn's conversation (the repair round adds two). */
    public static final class Turn {
        private final String role;
        private final String text;

        private Turn(String role, String text) {
            this.role = role;
            this.text = text;
        }

        public static Turn system(String text) {
            return new Turn("system", text);
        }

        public static Turn user(String text) {
            return new Turn("user", text);
        }

        public static Turn assistant(String text) {
            return new Turn("assistant", text);
        }

        public String getRole() {
            return role;
        }

        public String getText() {
            return text;
        }
    }

    /** Where the worker's lines go besides the mailbox (the technical log). */
    public interface Log {
        void line(String text);
    }

    static final String SYSTEM = "You inspect ONE web page for a book. You decide what the page states that matters "
            + "for the book's chapter node, whether the page is a useful source for it, and which of the listed links "
            + "are worth opening. Never invent content that is not on the page. You never search the web yourself; "
            + "if the node needs other sources, tell the orchestrator what to search for.\n"
            + "Answer with these lines only:\n"
            + "SUMMARY: what the page states that matters (2-5 sentences)\n"
            + "USEFUL: yes | partly | no - reason\n"
            + "FOLLOW: numbers of links worth opening, or none\n"
            + "SEARCH: a new search query the page suggests (a term, name, standard, study or publisher it names "
            + "that the book still needs), one per line, or none\n"
            + "TO ORCHESTRATOR: a message, or omit the line\n"
            + "TO WORKER <n>: a message for another worker, or omit the line";

    /** The page text keeps at least this many characters when a request is shortened to fit the context. */
    static final int FLOOR_CHARS = 2000;

    /** At least this many candidate links stay in a shortened request (when the page has them). */
    static final int MIN_LINKS = 2;

    /** At least this many inbox messages stay in a shortened request (when there are any). */
    static final int MIN_MESSAGES = 1;

    /** The answer budget the fit reserves when the call has no answer limit of its own (the setting's default). */
    static final int DEFAULT_ANSWER_TOKENS = 512;

    /** What the page's header line gets when its text is cut. */
    private static final String CUT_MARK = ", cut";

    /** The page worker role: the Sources phase's worker slot (falls back to the Sources model), thinking off. */
    public static final ResearchRole ROLE = ResearchRole.builder("page-worker", ResearchModelSlots.PHASE_RESEARCH_WORKER)
            .purpose("reads one opened page for the research team and judges it as a source")
            .systemPrompt(SYSTEM)
            .output(RoleOutput.text("PageWorker labelled lines"))
            .thinking(com.aresstack.askai.agent.model.port.ThinkingMode.OFF)
            .build();

    private final Model model;
    private final AgentMailbox mailbox;
    private final String taskId;
    private final String nodeLabel;
    private final String bookTitle;
    private final int maxFollow;
    private final int pageCharacters;
    private final int maxSearch;
    private final String area;
    private final Log log;
    private final List<String> summaries = new ArrayList<String>();
    private int pages;
    private int useful;

    /**
     * @param mailbox        the team's mailbox; {@code taskId} must be registered there
     * @param maxFollow      at most this many links the worker may pick per page (setting)
     * @param pageCharacters at most this much page text goes into the prompt (setting)
     */
    public PageWorker(Model model, AgentMailbox mailbox, String taskId, String nodeLabel, String bookTitle,
                      int maxFollow, int pageCharacters, Log log) {
        this(model, mailbox, taskId, nodeLabel, bookTitle, maxFollow, pageCharacters, 0, "", log);
    }

    /**
     * @param maxSearch at most this many new search queries the worker may suggest per page (setting; 0 = none)
     * @param area      the Weidezaun of the book; the worker suggests only queries inside it ("" = none given)
     */
    public PageWorker(Model model, AgentMailbox mailbox, String taskId, String nodeLabel, String bookTitle,
                      int maxFollow, int pageCharacters, int maxSearch, String area, Log log) {
        this.maxSearch = Math.max(0, maxSearch);
        this.area = area == null ? "" : area.trim();
        if (model == null || mailbox == null || taskId == null) {
            throw new IllegalArgumentException("model, mailbox and taskId are required");
        }
        this.model = model;
        this.mailbox = mailbox;
        this.taskId = taskId;
        this.nodeLabel = nodeLabel == null ? "" : nodeLabel.trim();
        this.bookTitle = bookTitle == null ? "" : bookTitle.trim();
        this.maxFollow = Math.max(0, maxFollow);
        this.pageCharacters = Math.max(1, pageCharacters);
        this.log = log;
    }

    /**
     * The page worker's calls over a team chat client (the page worker role's transport): every call goes out with
     * the answer budget {@code answerTokens} (0 = the model's own limit), a failed call comes back with its status
     * and detail, and the context is read from the client before every call.
     */
    public static Model chatModel(final MainModelChat chat, final int answerTokens) {
        return new Model() {
            public String complete(List<Turn> messages) {
                return call(messages).getText();
            }

            @Override
            public Reply call(List<Turn> turns) {
                List<ChatMessage> messages = new ArrayList<ChatMessage>();
                for (Turn turn : turns) {
                    messages.add("system".equals(turn.getRole()) ? ChatMessage.system(turn.getText())
                            : "assistant".equals(turn.getRole()) ? ChatMessage.assistant(turn.getText())
                            : ChatMessage.user(turn.getText()));
                }
                MainModelChatResult result = chat.complete(messages, 0.0, answerTokens);
                if (result.isOk()) {
                    return Reply.answer(result.getText());
                }
                return Reply.failed(result.getStatus().name()
                        + (result.getDetail().isEmpty() ? "" : ": " + result.getDetail()));
            }

            @Override
            public int contextTokens() {
                return chat.contextTokens();
            }

            @Override
            public int answerTokens() {
                return answerTokens;
            }
        };
    }

    @Override
    public Verdict judge(Page page) {
        List<AgentMessage> inbox = mailbox.takeInbox(taskId);
        String[] notSent = new String[1];
        Shape first = fit(page, inbox, new Shape(pageCharacters, page.getLinks().size(), 0), 0,
                "request for " + page.getUrl(), notSent);
        if (first == null) {
            mailbox.release(inbox); // shown again at the next page
            log("no usable answer for " + page.getUrl() + " (" + notSent[0] + ")");
            return null;
        }
        Reply outcome = model.call(turns(page, inbox, first));
        if (outcome.isFailed()) {
            // a call that failed gets no repair: the repair would be refused the same way
            mailbox.release(inbox); // shown again at the next page
            log("no usable answer for " + page.getUrl() + " (the call failed"
                    + (outcome.getFailure().isEmpty() ? "" : ": " + outcome.getFailure()) + "; no repair)");
            return null;
        }
        String answer = outcome.getText();
        // Each answer is read with the links its own call showed. A repair that was cut to fewer links reads its
        // answer with those, so a number it did not show never takes the place of a shown one among the FOLLOW picks.
        WorkerAnswerParser.Result parsed = new WorkerAnswerParser(maxFollow, first.links, maxSearch).parse(answer);
        Shape shape = first; // the shape of the call whose answer is used
        String repairFailure = null; // why the repair brought nothing
        if (!parsed.isOk()) {
            // the one repair of WorkerAnswerParser, fitted like the first call with the earlier answer counted
            String instruction = WorkerAnswerParser.REPAIR_INSTRUCTION;
            String[] repairNotSent = new String[1];
            Shape again = fit(page, inbox, first, answer.length() + instruction.length(),
                    "repair request for " + page.getUrl(), repairNotSent);
            if (again == null) {
                repairFailure = repairNotSent[0];
            } else {
                List<Turn> repair = turns(page, inbox, again);
                repair.add(Turn.assistant(answer));
                repair.add(Turn.user(instruction));
                Reply second = model.call(repair);
                if (second.isFailed()) {
                    repairFailure = "the repair call failed"
                            + (second.getFailure().isEmpty() ? "" : ": " + second.getFailure());
                } else {
                    parsed = new WorkerAnswerParser(maxFollow, again.links, maxSearch).parse(second.getText());
                    shape = again;
                }
            }
        }
        if (!parsed.isOk()) {
            mailbox.release(inbox); // shown again at the next page
            log("no usable answer for " + page.getUrl() + " (" + parsed.getFailure()
                    + (repairFailure == null ? "" : "; " + repairFailure) + ")");
            return null;
        }
        mailbox.acknowledge(shape.shown(inbox));
        mailbox.release(shape.leftOut(inbox)); // left out to fit the context: shown again at the next page
        WorkerAnswer worker = parsed.getAnswer();
        for (WorkerAnswer.Outgoing message : worker.getMessages()) {
            String reply = mailbox.send(taskId, message.getRecipient(), message.getText()).getReply();
            log("message to " + message.getRecipient() + ": " + reply);
        }
        List<Integer> follow = worker.getFollow();
        boolean isUseful = worker.getUsefulness() == WorkerAnswer.Usefulness.YES
                || worker.getUsefulness() == WorkerAnswer.Usefulness.PARTLY;
        synchronized (this) {
            pages++;
            if (isUseful) {
                useful++;
                summaries.add(page.getUrl() + ": " + worker.getSummary());
            }
        }
        log(page.getUrl() + " USEFUL " + worker.getUsefulness().name().toLowerCase(java.util.Locale.ROOT)
                + (worker.getUsefulReason().isEmpty() ? "" : " - " + worker.getUsefulReason())
                + " FOLLOW " + follow);
        return new Verdict(isUseful, worker.getUsefulReason(), follow, worker.getSearches());
    }

    /** The task id this worker is registered under in the mailbox (the planned query's request id). */
    public String taskId() {
        return taskId;
    }

    /** Ends this worker's task in the mailbox with what it found; idempotent there. */
    public String finish() {
        String summary;
        synchronized (this) {
            StringBuilder sb = new StringBuilder();
            sb.append(useful).append(" of ").append(pages).append(pages == 1 ? " page" : " pages")
                    .append(" useful for \"").append(nodeLabel).append("\".");
            for (String line : summaries) {
                sb.append(' ').append(line);
            }
            summary = sb.toString();
        }
        return mailbox.finishTask(taskId, summary);
    }

    /** The user text of one page turn (plan section 3). */
    String prompt(Page page, List<AgentMessage> inbox) {
        return prompt(page, inbox, pageCharacters, page.getLinks().size());
    }

    /**
     * The user text of one page turn with the page text cut to at most {@code textCap} characters and only the first
     * {@code linkCount} candidate links; with the configured cap and all links it is {@link #prompt(Page, List)}.
     */
    private String prompt(Page page, List<AgentMessage> inbox, int textCap, int linkCount) {
        StringBuilder sb = new StringBuilder();
        if (!bookTitle.isEmpty()) {
            sb.append("Book: ").append(bookTitle).append(". ");
        }
        if (!nodeLabel.isEmpty()) {
            sb.append("Chapter node: ").append(nodeLabel).append(". ");
        }
        if (!area.isEmpty()) {
            sb.append("\nAREA OF THE BOOK (suggest searches only inside it, never for what it excludes):\n")
                    .append(area).append('\n');
        }
        sb.append("Query that found the page: ").append(page.getQuery()).append("\n");
        Integer number = mailbox.workerNumber(taskId);
        if (number != null) {
            sb.append("You are worker ").append(number).append(".\n");
        }
        String text = page.getText();
        boolean cut = text.length() > textCap;
        sb.append("\nPAGE ").append(page.getUrl()).append(" (").append(page.getTitle()).append(", ")
                .append(text.length()).append(" characters").append(cut ? CUT_MARK : "").append("):\n")
                .append(cut ? text.substring(0, textCap) : text).append("\n");
        List<String> links = page.getLinks();
        sb.append("\nLINKS (numbered):\n");
        if (links.isEmpty()) {
            sb.append("(none)\n");
        }
        for (int i = 0; i < links.size() && i < linkCount; i++) {
            sb.append(i + 1).append(". ").append(links.get(i)).append('\n');
        }
        String messages = MessagesForYouBlock.render(inbox == null ? Collections.<AgentMessage>emptyList() : inbox);
        if (!messages.isEmpty()) {
            sb.append('\n').append(messages).append('\n');
        }
        sb.append("\nAnswer with the lines SUMMARY, USEFUL, FOLLOW (at most ").append(maxFollow).append(")");
        if (maxSearch > 0) {
            sb.append(", SEARCH (at most ").append(maxSearch).append(" new queries this page leads to, inside the "
                    + "area of the book, or none)");
        }
        sb.append(", and TO ORCHESTRATOR or TO WORKER <n> only when you have a message.");
        return sb.toString();
    }

    /** The messages of one call: the system prompt and the user text in {@code shape}. */
    private List<Turn> turns(Page page, List<AgentMessage> inbox, Shape shape) {
        List<Turn> turns = new ArrayList<Turn>();
        turns.add(Turn.system(SYSTEM));
        turns.add(Turn.user(prompt(page, shape.shown(inbox), shape.textCap, shape.links)));
        return turns;
    }

    /**
     * The shape of one call that fits the bound context (prompt + answer budget + margin), starting from
     * {@code start}: {@code start} itself when it fits or the context is unknown, so such a request goes out
     * unchanged. Otherwise the request is shortened in this order, measured again after each step: (1) the page
     * text down to {@value #FLOOR_CHARS} characters, to the longest that fits; (2) the candidate links, the last
     * first, down to {@value #MIN_LINKS}; (3) the inbox messages, the oldest first, down to {@value #MIN_MESSAGES}.
     * What the links and messages left out free beyond the need goes back to the page text. The cut is logged.
     * {@code null} when even the floor does not fit; then {@code why[0]} says why and nothing may be sent.
     *
     * <p>A message left out is not lost: the caller releases it instead of acknowledging it, so it stays pending in
     * the mailbox and is handed out again at the next page.</p>
     *
     * @param extraChars characters the call sends beyond the system prompt and the user text (the repair round's
     *                   earlier answer and instruction)
     * @param what       the call for the log ("request for ...", "repair request for ...")
     */
    private Shape fit(Page page, List<AgentMessage> inbox, Shape start, int extraChars, String what, String[] why) {
        int context = model.contextTokens();
        if (context <= 0) {
            return start;
        }
        int budget = model.answerTokens() > 0 ? model.answerTokens() : DEFAULT_ANSWER_TOKENS;
        PromptBlockMeter before = measure(page, inbox, start, extraChars);
        if (fits(before, context, budget)) {
            return start;
        }
        int textLength = page.getText().length();
        int fullText = Math.min(textLength, start.textCap);
        Shape shape = start;
        // 1. the page text, to the longest that fits, not below the floor
        if (fullText > FLOOR_CHARS) {
            shape = shape.withText(longestText(page, inbox, shape, extraChars, context, budget, FLOOR_CHARS,
                    fullText - 1));
        }
        // 2. the candidate links, the last first
        while (!fits(measure(page, inbox, shape, extraChars), context, budget) && shape.links > MIN_LINKS) {
            shape = shape.withLinks(shape.links - 1);
        }
        // 3. the inbox messages, the oldest first (they stay pending for a later page)
        while (!fits(measure(page, inbox, shape, extraChars), context, budget)
                && inbox.size() - shape.skipped > MIN_MESSAGES) {
            shape = shape.withSkipped(shape.skipped + 1);
        }
        PromptBlockMeter after = measure(page, inbox, shape, extraChars);
        if (!fits(after, context, budget)) {
            why[0] = "CONTEXT_TOO_LARGE: " + what + " does not fit the context of " + context + " tokens ("
                    + after.estimatedTokens() + " tokens at the floor + answer " + budget + " + margin "
                    + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS + "; page text " + Math.min(textLength, shape.textCap)
                    + " characters, " + shape.links + (shape.links == 1 ? " link, " : " links, ")
                    + (inbox.size() - shape.skipped) + (inbox.size() - shape.skipped == 1 ? " message" : " messages")
                    + "); not sent";
            return null;
        }
        boolean leftOut = shape.links < start.links || shape.skipped > start.skipped;
        if (leftOut && Math.min(textLength, shape.textCap) < fullText) {
            int longest = longestText(page, inbox, shape, extraChars, context, budget, shape.textCap, fullText);
            shape = shape.withText(longest >= fullText ? start.textCap : longest);
            after = measure(page, inbox, shape, extraChars);
        }
        List<String> parts = new ArrayList<String>();
        int shownText = Math.min(textLength, shape.textCap);
        if (shownText < fullText) {
            parts.add("page text cut from " + fullText + " to " + shownText + " characters");
        }
        if (shape.links < start.links) {
            parts.add("links cut from " + start.links + " to " + shape.links);
        }
        if (shape.skipped > start.skipped) {
            int left = shape.skipped - start.skipped;
            parts.add("the " + (left == 1 ? "oldest" : left + " oldest") + " of " + (inbox.size() - start.skipped)
                    + " messages left out (kept for a later page)");
        }
        log(what + " shortened from " + before.totalChars() + " to " + after.totalChars()
                + " characters to fit the context of " + context + " tokens: " + String.join(", ", parts)
                + " (prompt about " + after.estimatedTokens() + " tokens + answer " + budget + " + margin "
                + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS + ")");
        return shape;
    }

    /**
     * The longest page text in {@code [lo, hi]} with which the call fits; {@code lo} when even that does not fit
     * (the next step then goes on from there). {@code lo} is shorter than the page, so the text is cut there;
     * {@code hi} may be the whole page.
     *
     * <p>The call is built once, at {@code lo}, and the other lengths are derived from it: while the text is cut, the
     * call grows by exactly one character per character of page text, and the whole page drops the cut mark. So the
     * whole page is tried first, because without the mark it can fit where a text cut a few characters shorter does
     * not, and below it the search runs where the length only grows. The result is built and measured once more, so
     * a page of megabytes is never built over and over.</p>
     */
    private int longestText(Page page, List<AgentMessage> inbox, Shape shape, int extraChars, int context,
                            int budget, int lo, int hi) {
        int atLo = measure(page, inbox, shape.withText(lo), extraChars).totalChars();
        if (!fits(atLo, context, budget)) {
            return lo;
        }
        int textLength = page.getText().length();
        int longest;
        if (hi >= textLength && fits(atLo + (textLength - lo) - CUT_MARK.length(), context, budget)) {
            longest = hi; // the whole page
        } else {
            int good = lo;
            int bad = Math.min(hi, textLength - 1) + 1;
            while (bad - good > 1) {
                int mid = good + (bad - good) / 2;
                if (fits(atLo + (mid - lo), context, budget)) {
                    good = mid;
                } else {
                    bad = mid;
                }
            }
            longest = good;
        }
        // the derived length is exact; the measure only guards it
        return longest == lo || fits(measure(page, inbox, shape.withText(longest), extraChars), context, budget)
                ? longest : lo;
    }

    /** The blocks of one call in characters: the system prompt, the user text in {@code shape}, the rest. */
    private PromptBlockMeter measure(Page page, List<AgentMessage> inbox, Shape shape, int extraChars) {
        return new PromptBlockMeter()
                .add("system", SYSTEM.length())
                .add("page-turn", prompt(page, shape.shown(inbox), shape.textCap, shape.links).length())
                .add("repair", extraChars);
    }

    /** Prompt + answer budget + margin within the context (the fit rule of the team agent). */
    private static boolean fits(PromptBlockMeter meter, int context, int budget) {
        return meter.estimatedTokens() + budget + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS <= context;
    }

    /** The same rule for a call of {@code chars} characters. */
    private static boolean fits(int chars, int context, int budget) {
        return fits(new PromptBlockMeter().add("call", chars), context, budget);
    }

    /**
     * What one call shows: the page text cut to at most {@code textCap} characters, the first {@code links}
     * candidate links and the inbox without its {@code skipped} oldest messages.
     */
    private static final class Shape {
        final int textCap;
        final int links;
        final int skipped;

        Shape(int textCap, int links, int skipped) {
            this.textCap = textCap;
            this.links = links;
            this.skipped = skipped;
        }

        Shape withText(int cap) {
            return new Shape(cap, links, skipped);
        }

        Shape withLinks(int count) {
            return new Shape(textCap, count, skipped);
        }

        Shape withSkipped(int count) {
            return new Shape(textCap, links, count);
        }

        /** The messages this call shows, oldest first. */
        List<AgentMessage> shown(List<AgentMessage> inbox) {
            return inbox.subList(Math.min(skipped, inbox.size()), inbox.size());
        }

        /** The messages this call leaves out to fit the context. */
        List<AgentMessage> leftOut(List<AgentMessage> inbox) {
            return inbox.subList(0, Math.min(skipped, inbox.size()));
        }
    }

    private void log(String text) {
        if (log != null) {
            log.line("[page-worker " + taskId + "] " + text);
        }
    }
}
