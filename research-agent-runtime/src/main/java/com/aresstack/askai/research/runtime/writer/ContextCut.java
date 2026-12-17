package com.aresstack.askai.research.runtime.writer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * What the fit check of one writer call took out so that the call fits the writer's context ({@link PromptFit}):
 * the call, its estimate before and after (prompt and answer budget, in tokens), the memory lines left out, the
 * passages cut to a shorter text and those left out of the call, whether the text of the earlier parts was cut, how
 * far the plan lines of the other parts were clipped, and whether the call fits now and was sent. Passage numbers
 * are the section's pack numbers. Immutable.
 */
public final class ContextCut {

    private final String call;
    private final String part;
    private final int context;
    private final int before;
    private final int after;
    private final int memoryLeftOut;
    private final int passageChars;
    private final List<Integer> shortened;
    private final List<Integer> leftOut;
    private final boolean soFarCut;
    private final int planLineChars;
    private final boolean fits;
    private final boolean sent;

    ContextCut(String call, String part, int context, int before, int after, int memoryLeftOut, int passageChars,
               List<Integer> shortened, List<Integer> leftOut, boolean soFarCut, int planLineChars, boolean fits,
               boolean sent) {
        this.call = call == null ? "" : call;
        this.part = part == null ? "" : part;
        this.context = context;
        this.before = before;
        this.after = after;
        this.memoryLeftOut = memoryLeftOut;
        this.passageChars = passageChars;
        this.shortened = Collections.unmodifiableList(new ArrayList<Integer>(shortened));
        this.leftOut = Collections.unmodifiableList(new ArrayList<Integer>(leftOut));
        this.soFarCut = soFarCut;
        this.planLineChars = planLineChars;
        this.fits = fits;
        this.sent = sent;
    }

    /** The same cut with the passage numbers of the section's pack ({@code packed.get(i - 1)} for call number i). */
    ContextCut inPack(List<EvidencePassage> packed) {
        return new ContextCut(call, part, context, before, after, memoryLeftOut, passageChars,
                toPack(shortened, packed), toPack(leftOut, packed), soFarCut, planLineChars, fits, sent);
    }

    /**
     * The same cut, not sent: a continuation, repair or top-up that does not fit even after every step, or a top-up
     * that fits only without every passage it would add.
     */
    ContextCut notSent() {
        return new ContextCut(call, part, context, before, after, memoryLeftOut, passageChars, shortened, leftOut,
                soFarCut, planLineChars, fits, false);
    }

    /**
     * What the cuts of one section add up to for the report: the calls cut, the distinct passages given with a
     * shorter text and left out, the most memory lines one call left out, and the calls that did not fit even then.
     * What a call lost counts only when it went out: a call that is not sent lost nothing the writer saw.
     */
    public static Totals totals(List<ContextCut> cuts) {
        java.util.Set<Integer> shortened = new java.util.TreeSet<Integer>();
        java.util.Set<Integer> leftOut = new java.util.TreeSet<Integer>();
        int memory = 0;
        int tooLarge = 0;
        for (ContextCut cut : cuts) {
            if (cut.sent) {
                shortened.addAll(cut.shortened);
                leftOut.addAll(cut.leftOut);
                memory = Math.max(memory, cut.memoryLeftOut);
            }
            tooLarge += cut.fits ? 0 : 1;
        }
        return new Totals(cuts.size(), shortened.size(), leftOut.size(), memory, tooLarge);
    }

    /** {@link #totals}: the counts of a section's cuts. */
    public static final class Totals {
        public final int calls;
        public final int shortened;
        public final int leftOut;
        public final int memory;
        public final int tooLarge;

        Totals(int calls, int shortened, int leftOut, int memory, int tooLarge) {
            this.calls = calls;
            this.shortened = shortened;
            this.leftOut = leftOut;
            this.memory = memory;
            this.tooLarge = tooLarge;
        }
    }

    private static List<Integer> toPack(List<Integer> numbers, List<EvidencePassage> packed) {
        List<Integer> out = new ArrayList<Integer>();
        for (Integer n : numbers) {
            out.add(n >= 1 && n <= packed.size() ? packed.get(n - 1).getNumber() : n);
        }
        return out;
    }

    /** "first", "continuation", "repair", "repair continuation" or "top-up". */
    public String getCall() {
        return call;
    }

    /** "part 2 of 3" for a section written in parts, else empty. */
    public String getPart() {
        return part;
    }

    /** The writer's context in tokens the call was fitted to. */
    public int getContext() {
        return context;
    }

    /** Estimated prompt plus answer budget before the cut, in tokens. */
    public int getBefore() {
        return before;
    }

    /** Estimated prompt plus answer budget as sent (or as it would have been sent), in tokens. */
    public int getAfter() {
        return after;
    }

    /** Memory lines, glossary entries and sentences of the previous section's end left out. */
    public int getMemoryLeftOut() {
        return memoryLeftOut;
    }

    /** The length the longest passage texts were cut to, 0 when no passage was cut. */
    public int getPassageChars() {
        return passageChars;
    }

    /** The pack numbers of the passages given to the call with a shorter text. */
    public List<Integer> getShortened() {
        return shortened;
    }

    /** The pack numbers of the passages left out of the call. */
    public List<Integer> getLeftOut() {
        return leftOut;
    }

    /** Whether the text of the section's earlier parts the call reads was cut. */
    public boolean isSoFarCut() {
        return soFarCut;
    }

    /**
     * The length the key points of the section's other parts were clipped to in the section plan a part call shows,
     * 0 when none was clipped. The key points of the call's own part are never clipped.
     */
    public int getPlanLineChars() {
        return planLineChars;
    }

    /** Whether the call fits the context after the cut. */
    public boolean isFits() {
        return fits;
    }

    /** Whether the call was sent: a first call always is; another call only when it fits. */
    public boolean isSent() {
        return sent;
    }

    /** One log line without any source text. */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append("the ").append(call).append(" call").append(part.isEmpty() ? "" : " of " + part)
                .append(" did not fit the writer's context of ").append(context).append(" tokens (")
                .append(before).append(" with its answer budget)");
        List<String> steps = new ArrayList<String>();
        if (memoryLeftOut > 0) {
            steps.add("left out " + memoryLeftOut + " memory lines");
        }
        if (!shortened.isEmpty()) {
            steps.add("cut passages " + markers(shortened) + " to " + passageChars + " characters");
        }
        if (soFarCut) {
            steps.add("cut the text of the earlier parts");
        }
        if (planLineChars > 0) {
            steps.add("clipped the plan lines of the other parts to " + planLineChars + " characters");
        }
        if (!leftOut.isEmpty()) {
            steps.add("left out passages " + markers(leftOut));
        }
        sb.append(steps.isEmpty() ? "" : ": " + String.join(", ", steps)).append("; ")
                .append(fits ? "now " + after + (sent ? "" : ", not sent")
                        : "still " + after + ", " + (sent ? "sent as it is" : "not sent"));
        return sb.toString();
    }

    private static String markers(List<Integer> numbers) {
        StringBuilder sb = new StringBuilder();
        for (Integer n : numbers) {
            sb.append(sb.length() == 0 ? "" : ", ").append('[').append(n).append(']');
        }
        return sb.toString();
    }
}
