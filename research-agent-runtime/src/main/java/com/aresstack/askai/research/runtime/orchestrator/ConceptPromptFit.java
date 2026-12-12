package com.aresstack.askai.research.runtime.orchestrator;

import com.aresstack.askai.research.domain.plan.ConceptQueryPlan;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.PromptBlockMeter;
import com.aresstack.askai.research.runtime.team.ResearchTeamAgent;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The fit check of one concept planner call (job A16). Before a call goes out, its messages are measured with the
 * rule of the team agent (characters / 3, rounded up, {@link PromptBlockMeter}) and, with the answer budget and the
 * margin of {@link ResearchTeamAgent#CONTEXT_MARGIN_TOKENS}, held against the context of the bound model. A call that
 * fits, or one whose context is unknown (0), goes out unchanged. Otherwise the prompt is shortened in this order,
 * measured again after each step, and each step takes out no more than the call needs:
 * <ol>
 * <li>ALREADY SEARCHED: the searches of the other nodes, oldest first; one line counts the ones left out. The node's
 * own lines always stay: its base query and the queries its evidence names as having found nothing (the request
 * names no node for the other queries run, so those are the ones it can tell apart);</li>
 * <li>the searches the page workers suggested that wait for this cycle (held searches), oldest first; the line
 * that counts the held searches not shown (the host's, or a new one) counts these too;</li>
 * <li>what the page workers reported, oldest first, down to {@value #TEAM_NOTES_FLOOR} reports;</li>
 * <li>DOMAINS FOUND SO FAR, from the end of the list, down to {@value #DOMAINS_FLOOR} (the host lists them in no
 * set order, so which ones stay says nothing about them);</li>
 * <li>the queries that found nothing in WHAT THE MATERIAL SHOWS, oldest first, down to {@value #FOUND_NOTHING_FLOOR};
 * </li>
 * <li>the AREA OF THE BOOK, from its end at a line boundary, down to about {@value #AREA_FLOOR_CHARS} characters,
 * with a line that says the rest is not shown.</li>
 * </ol>
 * Nothing else is cut: the system prompt, language, book, node, path, base query, research cycle, the node's own
 * queries, the other lists and the task line stay whole. When the call does not fit even then, it is not sent.
 * The answer check is not part of this: it always reads every known query, shown or not.
 */
final class ConceptPromptFit {

    /** The page worker reports a cut keeps (the newest). */
    static final int TEAM_NOTES_FLOOR = 2;
    /** The found domains a cut keeps: the first ones as the request lists them (the host sets no order). */
    static final int DOMAINS_FLOOR = 8;
    /** The queries that found nothing a cut keeps (the newest). */
    static final int FOUND_NOTHING_FLOOR = 1;
    /** The area of the book is cut at a line boundary to about this many characters at most. */
    static final int AREA_FLOOR_CHARS = 1500;

    /** The evidence line that names the node's queries that found nothing, oldest first, "; " between them. */
    static final String FOUND_NOTHING = "found nothing: ";
    private static final String FOUND_NOTHING_SEPARATOR = "; ";
    /** The line after a cut area. */
    static final String AREA_CUT_MARKER = "(the rest of the area is not shown)";

    /** What one concept prompt shows of its request and node: all of it, or what a cut left. */
    static final class Shown {
        final String area;
        final List<String> domains;
        final List<String> workerNotes;
        final List<String> evidence;
        final List<String> searched;
        /** The searches of the plan left out of ALREADY SEARCHED (the oldest of the other nodes). */
        final int searchedLeftOut;

        Shown(String area, List<String> domains, List<String> workerNotes, List<String> evidence,
              List<String> searched, int searchedLeftOut) {
            this.area = area;
            this.domains = domains;
            this.workerNotes = workerNotes;
            this.evidence = evidence;
            this.searched = searched;
            this.searchedLeftOut = searchedLeftOut;
        }

        /** Everything: the prompt as it always was. */
        static Shown whole(ConceptQueryPlan.Request request, ConceptQueryPlan.Node node,
                           Collection<String> searched) {
            return new Shown(request.getArea(), node.getFoundDomains(), node.getWorkerNotes(), node.getEvidence(),
                    new ArrayList<String>(searched), 0);
        }
    }

    /** A call as it goes out, or why it does not, and what was cut. */
    static final class Fitted {
        /** The messages to send; {@code null} when the call does not fit even after every cut. */
        final List<ChatMessage> messages;
        /** Which parts were cut, in the order of the steps; empty when nothing was. */
        final String parts;
        /** The characters of the planner prompt (the user message the cut shortens), before and after the cut. */
        final int fullChars;
        final int chars;
        /** The characters of every message of the call: system prompt, planner prompt and a repair's tail. */
        final int allChars;
        /** The estimated prompt tokens of the call as sent, or as it would have been sent: allChars / 3. */
        final int tokens;
        final int answerTokens;
        final int context;

        Fitted(List<ChatMessage> messages, String parts, int fullChars, int chars, int allChars, int tokens,
               int answerTokens, int context) {
            this.messages = messages;
            this.parts = parts;
            this.fullChars = fullChars;
            this.chars = chars;
            this.allChars = allChars;
            this.tokens = tokens;
            this.answerTokens = answerTokens;
            this.context = context;
        }

        boolean fits() {
            return messages != null;
        }

        boolean isCut() {
            return !parts.isEmpty();
        }

        /** The log line of a cut call: "{@code what} shortened from A to B characters to fit the context of …". */
        String describe(String what) {
            return what + " shortened from " + fullChars + " to " + chars + " characters to fit the context of "
                    + context + " tokens: " + parts + "; now prompt about " + tokens + " tokens (" + allChars
                    + " characters in all messages) + answer " + answerTokens + " + margin "
                    + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS;
        }

        /** Why a call that does not fit is not sent, with the sizes. */
        String detail() {
            return "prompt about " + tokens + " tokens (" + allChars + " characters in all messages, " + chars
                    + " of them the planner prompt) + answer " + answerTokens + " + margin "
                    + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS + " exceed the model's context of " + context + " tokens, "
                    + (parts.isEmpty() ? "and nothing in the prompt can be shortened"
                    : "even shortened as far as allowed (" + parts + ")");
        }
    }

    private ConceptPromptFit() {
    }

    /**
     * The call of one node: its system message, the prompt and {@code tail} (the answer and the rejection of a
     * repair, never cut), fitted into {@code context} tokens with {@code answerTokens} for the answer.
     *
     * @param known every query known to the plan, oldest first; what ALREADY SEARCHED lists when nothing is cut
     */
    static Fitted fit(String system, ConceptQueryPlan.Request request, ConceptQueryPlan.Node node, String base,
                      Collection<String> known, List<ChatMessage> tail, int answerTokens, int context) {
        String full = QueryPlanner.conceptPrompt(request, node, base, Shown.whole(request, node, known));
        List<ChatMessage> messages = messages(system, full, tail);
        int tokens = tokens(messages);
        if (context <= 0 || fits(tokens, answerTokens, context)) {
            return new Fitted(messages, "", full.length(), full.length(), chars(messages), tokens, answerTokens,
                    context);
        }
        final Shape shape = new Shape(system, request, node, base, known, tail, answerTokens, context);
        // 1. the searches of the other nodes, oldest first
        shape.othersOut = shape.fewest(shape.others(), new IntPredicate() {
            public boolean test(int out) {
                shape.othersOut = out;
                return shape.fits();
            }
        });
        // 2. the held searches, oldest first; only a later cycle shows the page workers' notes
        if (request.getCycle() > 1) {
            shape.heldOut = shape.fewest(shape.held.size(), new IntPredicate() {
                public boolean test(int out) {
                    shape.heldOut = out;
                    return shape.fits();
                }
            });
            // 3. the page workers' reports, oldest first, down to their floor
            shape.teamOut = shape.fewest(Math.max(0, shape.team.size() - TEAM_NOTES_FLOOR), new IntPredicate() {
                public boolean test(int out) {
                    shape.teamOut = out;
                    return shape.fits();
                }
            });
            // 4. the domains found, from the end, down to their floor
            shape.domainsOut = shape.fewest(Math.max(0, shape.domains.size() - DOMAINS_FLOOR), new IntPredicate() {
                public boolean test(int out) {
                    shape.domainsOut = out;
                    return shape.fits();
                }
            });
        }
        // 5. the queries that found nothing, oldest first, down to their floor
        shape.nothingOut = shape.fewest(Math.max(0, shape.nothing.size() - FOUND_NOTHING_FLOOR), new IntPredicate() {
            public boolean test(int out) {
                shape.nothingOut = out;
                return shape.fits();
            }
        });
        // 6. the area of the book, from its end at a line boundary, down to its floor
        shape.areaOut = shape.fewest(shape.areaCuts.size(), new IntPredicate() {
            public boolean test(int out) {
                shape.areaOut = out;
                return shape.fits();
            }
        });
        String prompt = shape.prompt();
        List<ChatMessage> sent = messages(system, prompt, tail);
        int after = tokens(sent);
        return new Fitted(fits(after, answerTokens, context) ? sent : null, shape.parts(), full.length(),
                prompt.length(), chars(sent), after, answerTokens, context);
    }

    private static List<ChatMessage> messages(String system, String prompt, List<ChatMessage> tail) {
        List<ChatMessage> messages = new ArrayList<ChatMessage>();
        messages.add(ChatMessage.system(system));
        messages.add(ChatMessage.user(prompt));
        messages.addAll(tail);
        return messages;
    }

    private static int chars(List<ChatMessage> messages) {
        int chars = 0;
        for (ChatMessage message : messages) {
            chars += message.getContent() == null ? 0 : message.getContent().length();
        }
        return chars;
    }

    /** The estimate of the app: characters / 3, rounded up. */
    static int tokens(List<ChatMessage> messages) {
        return new PromptBlockMeter().add("planner", messages).estimatedTokens();
    }

    static boolean fits(int promptTokens, int answerTokens, int context) {
        return promptTokens + answerTokens + ResearchTeamAgent.CONTEXT_MARGIN_TOKENS <= context;
    }

    /** True for a page worker note of a search held for the next cycle (as the host writes it). */
    static boolean isHeldNote(String note) {
        return note.startsWith("search \"") && note.contains("\" held for the next research cycle");
    }

    /** The host's last held note: how many more held searches wait than it lists (SearchPlanCycles.heldNotes). */
    private static final Pattern HELD_MORE = Pattern.compile(
            "(\\d{1,9}) more search(?:es)? the page workers suggested also waits? for this cycle");

    /** The number a count line of held searches names; 0 for any other note. */
    static int heldMore(String note) {
        Matcher matcher = HELD_MORE.matcher(note);
        return matcher.matches() ? Integer.parseInt(matcher.group(1)) : 0;
    }

    /** The count line of {@code count} held searches not shown, in the host's words. */
    static String heldMoreNote(int count) {
        return count + (count == 1 ? " more search the page workers suggested also waits"
                : " more searches the page workers suggested also wait") + " for this cycle";
    }

    /** The parts of one node's prompt a cut can shorten, and how far each one is cut right now. */
    private static final class Shape {
        private final String system;
        private final ConceptQueryPlan.Request request;
        private final ConceptQueryPlan.Node node;
        private final String base;
        private final List<ChatMessage> tail;
        private final int answerTokens;
        private final int context;

        /** The known queries, oldest first, and per line whether it is the node's own. */
        final List<String> searched;
        final boolean[] own;
        final List<String> team;
        /** The notes from the first held search on, as the request lists them: the held searches and the count. */
        final List<String> heldPart;
        /** The held searches alone, oldest first (without the host's line that counts the ones it left out). */
        final List<String> held;
        final List<String> domains;
        /** The queries that found nothing, oldest first, and the index of their evidence line (-1: none). */
        final List<String> nothing;
        final int nothingLine;
        /** The shorter areas, the longest first, the floor last (empty when the area is short enough). */
        final List<String> areaCuts;

        int othersOut;
        int heldOut;
        int teamOut;
        int domainsOut;
        int nothingOut;
        int areaOut;

        Shape(String system, ConceptQueryPlan.Request request, ConceptQueryPlan.Node node, String base,
              Collection<String> known, List<ChatMessage> tail, int answerTokens, int context) {
            this.system = system;
            this.request = request;
            this.node = node;
            this.base = base;
            this.tail = tail;
            this.answerTokens = answerTokens;
            this.context = context;
            int line = -1;
            List<String> failed = Collections.emptyList();
            for (int i = 0; i < node.getEvidence().size(); i++) {
                String finding = node.getEvidence().get(i);
                if (finding.startsWith(FOUND_NOTHING)) {
                    line = i;
                    failed = split(finding.substring(FOUND_NOTHING.length()));
                    break;
                }
            }
            this.nothingLine = line;
            this.nothing = failed;
            Set<String> ownKeys = new HashSet<String>();
            ownKeys.add(WorkerArtifacts.normalize(base));
            for (String query : failed) {
                ownKeys.add(WorkerArtifacts.normalize(query));
            }
            this.searched = new ArrayList<String>(known);
            this.own = new boolean[searched.size()];
            for (int i = 0; i < searched.size(); i++) {
                own[i] = ownKeys.contains(WorkerArtifacts.normalize(searched.get(i)));
            }
            // The host lists the reports first and the held searches after them, with a last line counting those
            // it left out (SearchPlanCycles.heldNotes). Everything from the first held search on is that part; only
            // the held searches themselves are cut, the count line stays and counts the ones a cut leaves out too.
            List<String> notes = node.getWorkerNotes();
            int firstHeld = notes.size();
            for (int i = 0; i < notes.size(); i++) {
                if (isHeldNote(notes.get(i))) {
                    firstHeld = i;
                    break;
                }
            }
            this.team = notes.subList(0, firstHeld);
            this.heldPart = notes.subList(firstHeld, notes.size());
            List<String> heldSearches = new ArrayList<String>();
            for (String note : heldPart) {
                if (isHeldNote(note)) {
                    heldSearches.add(note);
                }
            }
            this.held = heldSearches;
            this.domains = node.getFoundDomains();
            this.areaCuts = areaCuts(request.getArea());
        }

        int others() {
            int count = 0;
            for (boolean mine : own) {
                count += mine ? 0 : 1;
            }
            return count;
        }

        boolean fits() {
            return ConceptPromptFit.fits(tokens(messages(system, prompt(), tail)), answerTokens, context);
        }

        /**
         * The fewest of {@code max} units to take out so that the call fits; {@code max} when even all of them do
         * not suffice, 0 when the call already fits. The search needs the length to fall from one unit out on, not
         * from none: the first unit out of ALREADY SEARCHED or the held searches adds a count line, the first cut
         * of the area adds its marker, and either can be longer than what the unit takes out. So 0 out is tested
         * on its own first, and from 1 out on each further unit takes out a whole line (or more of the area).
         */
        int fewest(int max, IntPredicate fitsWithOut) {
            if (max <= 0 || fitsWithOut.test(0)) {
                return 0;
            }
            if (!fitsWithOut.test(max)) {
                return max;
            }
            int bad = 0;
            int good = max;
            while (good - bad > 1) {
                int mid = bad + (good - bad) / 2;
                if (fitsWithOut.test(mid)) {
                    good = mid;
                } else {
                    bad = mid;
                }
            }
            return good;
        }

        String prompt() {
            List<String> shownSearched = new ArrayList<String>();
            int skip = othersOut;
            for (int i = 0; i < searched.size(); i++) {
                if (!own[i] && skip > 0) {
                    skip--;
                    continue;
                }
                shownSearched.add(searched.get(i));
            }
            List<String> notes = new ArrayList<String>(team.subList(teamOut, team.size()));
            notes.addAll(heldNotes());
            List<String> evidence = node.getEvidence();
            if (nothingOut > 0 && nothingLine >= 0) {
                evidence = new ArrayList<String>(evidence);
                evidence.set(nothingLine, FOUND_NOTHING
                        + String.join(FOUND_NOTHING_SEPARATOR, nothing.subList(nothingOut, nothing.size())));
            }
            String area = areaOut == 0 ? request.getArea() : areaCuts.get(areaOut - 1);
            return QueryPlanner.conceptPrompt(request, node, base, new Shown(area,
                    domains.subList(0, domains.size() - domainsOut), notes, evidence, shownSearched, othersOut));
        }

        /**
         * The held searches the cut keeps, in their place, and the line that counts those not shown: the host's
         * count with the ones the cut left out added, or a new last line when the host had none. Without a cut the
         * notes as the request lists them.
         */
        List<String> heldNotes() {
            if (heldOut == 0) {
                return heldPart;
            }
            List<String> notes = new ArrayList<String>();
            int skip = heldOut;
            boolean counted = false;
            for (String note : heldPart) {
                if (isHeldNote(note)) {
                    if (skip > 0) {
                        skip--;
                    } else {
                        notes.add(note);
                    }
                    continue;
                }
                int more = heldMore(note);
                if (more > 0 && !counted) {
                    notes.add(heldMoreNote(more + heldOut));
                    counted = true;
                } else {
                    notes.add(note);
                }
            }
            if (!counted) {
                notes.add(heldMoreNote(heldOut));
            }
            return notes;
        }

        /** What the cut took out, step by step. */
        String parts() {
            List<String> parts = new ArrayList<String>();
            if (othersOut > 0) {
                int others = others();
                parts.add("ALREADY SEARCHED without the " + othersOut + " oldest of " + others
                        + " searches of other nodes (the node's own " + (searched.size() - others) + " kept)");
            }
            if (heldOut > 0) {
                parts.add("without the " + heldOut + " oldest of " + held.size() + " held searches");
            }
            if (teamOut > 0) {
                parts.add("without the " + teamOut + " oldest of " + team.size() + " page worker reports");
            }
            if (domainsOut > 0) {
                parts.add("DOMAINS FOUND SO FAR without the last " + domainsOut + " of " + domains.size());
            }
            if (nothingOut > 0) {
                parts.add("without the " + nothingOut + " oldest of " + nothing.size() + " queries that found nothing");
            }
            if (areaOut > 0) {
                parts.add("AREA OF THE BOOK cut from " + request.getArea().length() + " to "
                        + areaCuts.get(areaOut - 1).length() + " characters");
            }
            return String.join(", ", parts);
        }

        private static List<String> split(String queries) {
            List<String> out = new ArrayList<String>();
            for (String query : queries.split(FOUND_NOTHING_SEPARATOR)) {
                if (!query.trim().isEmpty()) {
                    out.add(query.trim());
                }
            }
            return out;
        }
    }

    /**
     * The shorter versions of the area, the longest first: cut at each line boundary from its end, down to the
     * longest start of whole lines of at most {@value #AREA_FLOOR_CHARS} characters (the floor, the last one; when the
     * first line alone is longer, its first {@value #AREA_FLOOR_CHARS} characters up to a space). Each ends with
     * {@link #AREA_CUT_MARKER}. Empty when the area is no longer than the floor.
     */
    static List<String> areaCuts(String area) {
        List<String> cuts = new ArrayList<String>();
        if (area.length() <= AREA_FLOOR_CHARS) {
            return cuts;
        }
        int floor = area.lastIndexOf('\n', AREA_FLOOR_CHARS);
        if (floor <= 0) {
            int space = area.lastIndexOf(' ', AREA_FLOOR_CHARS);
            floor = space > 0 ? space : AREA_FLOOR_CHARS;
        }
        for (int end = area.lastIndexOf('\n'); end > floor; end = area.lastIndexOf('\n', end - 1)) {
            cuts.add(area.substring(0, end).trim() + "\n" + AREA_CUT_MARKER);
        }
        cuts.add(area.substring(0, floor).trim() + "\n" + AREA_CUT_MARKER);
        return cuts;
    }
}
