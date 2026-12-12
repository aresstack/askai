package com.aresstack.askai.research.runtime.writer;

import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.PromptBlockMeter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntPredicate;

/**
 * The fit check of one writer call (the Architekt's decision of 12.12.2026 after job B4). Before a call is sent, its
 * request is measured ({@link SectionWriterPrompt#estimatedTokens}, three characters to a token) with its answer
 * budget against the writer's context. A call that does not fit is shortened in a fixed order, and measured again
 * after each step:
 * <ol>
 * <li>the lines of the writing memory: the synopsis line by line from its end (its outlook stands last), the glossary
 * entry by entry from its end, the end of the previous section sentence by sentence from its start;</li>
 * <li>the longest passage texts, each cut to one length from its end after a sentence that keeps at least
 * {@link #FLOOR_CHARS} characters, so that the longest lose most and a short one nothing; no passage keeps less than
 * the floor (a cut inside a sentence ends at a word, at most {@link #WORD_CHARS} characters short of it);</li>
 * <li>the text of the section's earlier parts a later part reads, from its start (at a paragraph, a sentence or a
 * word), never below {@link #FLOOR_CHARS} less a word;</li>
 * <li>the key points of the section's other parts in the section plan a part call shows ("already written", "a later
 * part"), all to one length, never below {@link #PLAN_FLOOR_CHARS}; the call's own key points stay whole;</li>
 * <li>passages left out, the last one first, never the first passage of a key point ({@code keep}); then the
 * passages that stay get back as much text as fits.</li>
 * </ol>
 * The call's own key points, the brief, the rules, the error list of a repair and the text a continuation goes on
 * from are never cut. What was cut is returned as a {@link ContextCut}, so the writer logs it and the report counts
 * it. The checks of the answer read the whole pack: a citation of a passage the call showed shortened, or of one it
 * left out, is checked against the passage's whole text like any other.
 *
 * <p>Measured on the stock of the book run (job B4 and the review of the merge of PR 296): the repair of a later part
 * with twelve findings came to 8,892 tokens of 8,192, a part with eleven key points (one passage each) to 9,062, a
 * part with long seller names and Austrian notes to 8,224 (8,379 with two contradictions; since the notes take their
 * room from the passage text, it is that part's repair that is over: 8,307 and 8,356), and the writing memory adds up
 * to about 630 tokens. A local model refuses or cuts such a request at its start, where the rules stand.</p>
 */
final class PromptFit {

    /** A passage keeps at least this many characters of its text: about four sentences, one statement with context. */
    static final int FLOOR_CHARS = 500;

    /** The longest word a cut at a word passes over; a longer token is cut through. */
    static final int WORD_CHARS = 40;

    /** A key point of another part keeps at least this many characters in the section plan: its subject. */
    static final int PLAN_FLOOR_CHARS = 40;

    /** A call as it goes out: the assignment its prompt shows, its messages and what was cut (null: nothing). */
    static final class Fitted {
        final SectionAssignment assignment;
        final List<ChatMessage> messages;
        final ContextCut cut;

        Fitted(SectionAssignment assignment, List<ChatMessage> messages, ContextCut cut) {
            this.assignment = assignment;
            this.messages = messages;
            this.cut = cut;
        }

        /** Whether the call fits the context, after a cut where one was needed. */
        boolean fits() {
            return cut == null || cut.isFits();
        }
    }

    private PromptFit() {
    }

    /**
     * @param a       the call's assignment, its passages numbered as the call cites them
     * @param build   the call's messages from an assignment ({@link SectionWriterPrompt#first} and the like)
     * @param call    the call's name for the log ("first", "repair", …)
     * @param part    "part 2 of 3" for a part of a section, else empty
     * @param context the writer's context in tokens; 0 or less: no check
     * @param keep    the call numbers of the passages no cut leaves out (each key point's first passage)
     */
    static Fitted fit(SectionAssignment a, Function<SectionAssignment, List<ChatMessage>> build, String call,
                      String part, int context, Set<Integer> keep) {
        List<ChatMessage> messages = build.apply(a);
        int answer = a.getAnswerTokens();
        int before = SectionWriterPrompt.estimatedTokens(messages) + answer;
        if (context <= 0 || before <= context) {
            return new Fitted(a, messages, null);
        }
        Shape shape = new Shape(a, keep);
        Measure measure = new Measure(shape, build, answer);
        // 1. the writing memory, unit by unit; a unit the prompt did not show (beyond the synopsis' clip) is no cut
        int chars = measure.chars();
        while (measure.tokens() > context && shape.dropMemoryUnit()) {
            measure.dirty();
            shape.memoryLeftOut += measure.chars() < chars ? 1 : 0;
            chars = measure.chars();
        }
        // 2. the longest passage texts, all to one length, down to the floor
        int longest = shape.longest();
        if (measure.tokens() > context && longest > FLOOR_CHARS) {
            shape.cap = largest(FLOOR_CHARS, longest - 1, cap -> {
                shape.cap = cap;
                return measure.fresh() <= context;
            }, FLOOR_CHARS);
            measure.dirty();
        }
        // 3. the text of the earlier parts, from its start, down to the floor
        int soFar = shape.soFarLength();
        if (measure.tokens() > context && soFar > FLOOR_CHARS) {
            shape.soFarChars = largest(FLOOR_CHARS, soFar - 1, length -> {
                shape.soFarChars = length;
                return measure.fresh() <= context;
            }, FLOOR_CHARS);
            measure.dirty();
        }
        // 4. the key points of the other parts in the section plan, all to one length, down to their floor
        int planPoint = shape.longestOtherPoint();
        if (measure.tokens() > context && planPoint > PLAN_FLOOR_CHARS) {
            shape.planCap = largest(PLAN_FLOOR_CHARS, planPoint - 1, length -> {
                shape.planCap = length;
                return measure.fresh() <= context;
            }, PLAN_FLOOR_CHARS);
            measure.dirty();
        }
        // 5. passages left out, the last first, never a key point's first; the rest get back what fits
        if (measure.tokens() > context) {
            for (Integer number : shape.droppable()) {
                shape.dropped.add(number);
                measure.dirty();
                if (measure.tokens() <= context) {
                    break;
                }
            }
            if (!shape.dropped.isEmpty() && measure.tokens() <= context && shape.cap < longest) {
                final int floor = shape.cap;
                shape.cap = largest(floor, longest, cap -> {
                    shape.cap = cap;
                    return measure.fresh() <= context;
                }, floor);
                shape.cap = shape.cap >= longest ? Integer.MAX_VALUE : shape.cap;
                measure.dirty();
            }
        }
        SectionAssignment fitted = shape.build();
        List<ChatMessage> sent = build.apply(fitted);
        int after = SectionWriterPrompt.estimatedTokens(sent) + answer;
        List<Integer> shortened = shape.shortened();
        ContextCut cut = new ContextCut(call, part, context, before, after, shape.memoryLeftOut,
                shortened.isEmpty() ? 0 : shape.cap, shortened, new ArrayList<Integer>(shape.dropped),
                shape.soFarChars < soFar, shape.planLinesClipped() ? shape.planCap : 0, after <= context, true);
        return new Fitted(fitted, sent, cut);
    }

    /**
     * The largest value in {@code [lo, hi]} for which {@code fits} holds, the measure growing with the value; {@code
     * none} when even {@code lo} does not fit. The check of each value sets it, so the caller sets the result again.
     */
    static int largest(int lo, int hi, IntPredicate fits, int none) {
        if (hi < lo || !fits.test(lo)) {
            return none;
        }
        int good = lo;
        int bad = hi + 1;
        while (bad - good > 1) {
            int mid = good + (bad - good) / 2;
            if (fits.test(mid)) {
                good = mid;
            } else {
                bad = mid;
            }
        }
        return good;
    }

    /**
     * A passage's text cut to at most {@code chars} characters (two more for the mark of a cut inside a sentence): its
     * start, up to a sentence end in the second half, else up to a word with " …". A cut to {@link #FLOOR_CHARS} or
     * more keeps the floor: its sentence end lies at the floor or later, a word cut ends at most {@link #WORD_CHARS}
     * characters short of the floor. With sentence tags only whole sentences, as {@link SentenceTags} splits them,
     * so every tag the call shows is the tag the check maps back; there the sentence that crosses the floor stays,
     * even beyond {@code chars}.
     */
    static String cut(String text, int chars, boolean wholeSentences) {
        if (text.length() <= chars) {
            return text;
        }
        int floor = chars >= FLOOR_CHARS ? FLOOR_CHARS : 0;
        if (wholeSentences) {
            StringBuilder out = new StringBuilder();
            for (String sentence : SentenceTags.sentences(text)) {
                if (out.length() >= Math.max(1, floor) && out.length() + 1 + sentence.length() > chars) {
                    break;
                }
                out.append(out.length() == 0 ? "" : " ").append(sentence);
            }
            return out.toString();
        }
        String t = text.replaceAll("\\s+", " ").trim();
        if (t.length() <= chars) {
            return t;
        }
        for (int i = chars - 1; i >= Math.max(chars / 2, floor - 1); i--) {
            char c = t.charAt(i);
            if ((c == '.' || c == '!' || c == '?' || c == '…') && Character.isWhitespace(t.charAt(i + 1))) {
                return t.substring(0, i + 1);
            }
        }
        // a word cut ends at most one ordinary word short of the cut (a long token such as an address is cut through)
        int space = t.lastIndexOf(' ', chars);
        boolean atWord = space > Math.max(chars / 2, floor > 0 ? floor - WORD_CHARS : 0);
        return (atWord ? t.substring(0, space) : t.substring(0, chars)) + " …";
    }

    /** Whether {@link #cut} gives less of the text than the call would show of it whole. */
    static boolean shortens(String text, int chars, boolean wholeSentences) {
        String whole = wholeSentences ? String.join(" ", SentenceTags.sentences(text))
                : text.replaceAll("\\s+", " ").trim();
        return cut(text, chars, wholeSentences).length() < whole.length();
    }

    /** The measure of the shape's call (prompt and answer budget), kept until the shape changes. */
    private static final class Measure {
        private final Shape shape;
        private final Function<SectionAssignment, List<ChatMessage>> build;
        private final int answer;
        private List<ChatMessage> messages;

        Measure(Shape shape, Function<SectionAssignment, List<ChatMessage>> build, int answer) {
            this.shape = shape;
            this.build = build;
            this.answer = answer;
        }

        private List<ChatMessage> messages() {
            if (messages == null) {
                messages = build.apply(shape.build());
            }
            return messages;
        }

        int tokens() {
            return SectionWriterPrompt.estimatedTokens(messages()) + answer;
        }

        int chars() {
            return PromptBlockMeter.charsOf(messages());
        }

        /** The measure of the shape as it is now, not kept (a trial value of a search). */
        int fresh() {
            dirty();
            return tokens();
        }

        void dirty() {
            messages = null;
        }
    }

    /** What the cut leaves of an assignment, changed step by step. */
    private static final class Shape {
        final SectionAssignment a;
        final Set<Integer> keep;
        final boolean wholeSentences;
        final List<String> synopsis;
        final boolean synopsisByLine;
        final List<String> glossary;
        final List<String> digest;
        int synopsisLeft;
        int glossaryLeft;
        int digestLeft;
        int memoryLeftOut;
        int cap = Integer.MAX_VALUE;
        int soFarChars = Integer.MAX_VALUE;
        int planCap = Integer.MAX_VALUE;
        final Set<Integer> dropped = new LinkedHashSet<Integer>();

        Shape(SectionAssignment a, Set<Integer> keep) {
            this.a = a;
            this.keep = keep == null ? Collections.<Integer>emptySet() : keep;
            this.wholeSentences = a.getCitationFormat() == CitationFormat.SENTENCE_TAGS;
            String text = a.getSynopsis().trim();
            this.synopsisByLine = text.contains("\n");
            this.synopsis = units(text, synopsisByLine);
            this.glossary = new ArrayList<String>(a.getGlossary());
            this.digest = units(a.getPreviousDigest().trim(), false);
            this.synopsisLeft = synopsis.size();
            this.glossaryLeft = glossary.size();
            this.digestLeft = digest.size();
        }

        private static List<String> units(String text, boolean byLine) {
            if (text.isEmpty()) {
                return new ArrayList<String>();
            }
            return new ArrayList<String>(byLine ? Arrays.asList(text.split("\\n+")) : SentenceTags.sentences(text));
        }

        /** Leaves out the next unit of the memory; false when none is left. */
        boolean dropMemoryUnit() {
            if (synopsisLeft > 0) {
                synopsisLeft--;
            } else if (glossaryLeft > 0) {
                glossaryLeft--;
            } else if (digestLeft > 0) {
                digestLeft--;
            } else {
                return false;
            }
            return true;
        }

        int longest() {
            int longest = 0;
            for (EvidencePassage passage : a.getPassages()) {
                longest = Math.max(longest, passage.getText().length());
            }
            return longest;
        }

        int soFarLength() {
            SectionAssignment.PartContext part = a.getPartContext();
            return part == null ? 0 : part.soFar.length();
        }

        /** The longest key point of another part in the section plan, 0 without a plan. */
        int longestOtherPoint() {
            int longest = 0;
            SectionAssignment.PartContext part = a.getPartContext();
            for (String line : part == null ? Collections.<String>emptyList() : part.planLines) {
                int state = otherState(line);
                longest = Math.max(longest, state < 0 ? 0 : state);
            }
            return longest;
        }

        /** Where the state of another part's plan line starts (" - already written"), -1 for the call's own line. */
        private static int otherState(String line) {
            if (line.endsWith(SectionWriter.THIS_PART)) {
                return -1;
            }
            return line.lastIndexOf(" - ");
        }

        private List<String> planLines(List<String> lines) {
            List<String> out = new ArrayList<String>();
            for (String line : lines) {
                int state = otherState(line);
                out.add(state < 0 || planCap == Integer.MAX_VALUE ? line
                        : cut(line.substring(0, state), planCap, false) + line.substring(state));
            }
            return out;
        }

        boolean planLinesClipped() {
            SectionAssignment.PartContext part = a.getPartContext();
            return part != null && !planLines(part.planLines).equals(part.planLines);
        }

        /** The call numbers a cut may leave out, the last first; with nothing to keep, the first passage stays. */
        List<Integer> droppable() {
            List<Integer> out = new ArrayList<Integer>();
            List<EvidencePassage> passages = a.getPassages();
            for (int i = passages.size() - 1; i >= 0; i--) {
                int number = passages.get(i).getNumber();
                if (!keep.contains(number) && !(keep.isEmpty() && i == 0)) {
                    out.add(number);
                }
            }
            return out;
        }

        /** The call numbers of the passages given with a shorter text. */
        List<Integer> shortened() {
            List<Integer> out = new ArrayList<Integer>();
            for (EvidencePassage passage : a.getPassages()) {
                if (!dropped.contains(passage.getNumber()) && cap < Integer.MAX_VALUE
                        && shortens(passage.getText(), cap, wholeSentences)) {
                    out.add(passage.getNumber());
                }
            }
            return out;
        }

        SectionAssignment build() {
            List<EvidencePassage> passages = new ArrayList<EvidencePassage>();
            for (EvidencePassage p : a.getPassages()) {
                if (dropped.contains(p.getNumber())) {
                    continue;
                }
                String text = cap < Integer.MAX_VALUE ? cut(p.getText(), cap, wholeSentences) : p.getText();
                passages.add(text.equals(p.getText()) ? p : new EvidencePassage(p.getNumber(), p.getSourceId(),
                        p.getSourceChecksum(), p.getPassageId(), text, p.getNote()));
            }
            SectionAssignment.Builder b = a.toBuilder()
                    .synopsis(synopsisLeft == synopsis.size() ? a.getSynopsis()
                            : String.join(synopsisByLine ? "\n" : " ", synopsis.subList(0, synopsisLeft)))
                    .glossary(glossary.subList(0, glossaryLeft))
                    .previousDigest(digestLeft == digest.size() ? a.getPreviousDigest()
                            : String.join(" ", digest.subList(digest.size() - digestLeft, digest.size())))
                    .passages(passages);
            if (a.isBound() && !dropped.isEmpty()) {
                List<List<Integer>> binding = new ArrayList<List<Integer>>();
                for (List<Integer> numbers : a.getKeyPointPassages()) {
                    List<Integer> left = new ArrayList<Integer>(numbers);
                    left.removeAll(dropped);
                    binding.add(left);
                }
                b.keyPointPassages(binding);
            }
            SectionAssignment out = b.build();
            SectionAssignment.PartContext part = a.getPartContext();
            if (part != null && (soFarChars < part.soFar.length() || planCap < Integer.MAX_VALUE)) {
                out = out.inSection(new SectionAssignment.PartContext(part.index, part.count,
                        planLines(part.planLines), soFarChars < part.soFar.length()
                        ? SectionWriter.soFar(part.soFar, soFarChars, FLOOR_CHARS) : part.soFar));
            }
            return out;
        }
    }
}
