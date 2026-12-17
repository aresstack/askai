package com.aresstack.askai.research.runtime.writer;

import com.aresstack.askai.research.runtime.team.ChatMessage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * The fit check of a writer call outside the section writer that shows the passages a sentence cites, such as the
 * plan writer's rewrite of one sentence: when its request with its answer budget is larger than the writer's
 * context, the passage texts are cut to one length from their end, so that the longest lose most and a short one
 * nothing, never below {@link PromptFit#FLOOR_CHARS} ({@link PromptFit#cut}). No passage is left out, because the
 * sentence cites each: a call that does not fit with every passage at the floor is not sent. Immutable.
 */
public final class PassageFit {

    private final List<EvidencePassage> passages;
    private final int context;
    private final int before;
    private final int after;
    private final int passageChars;
    private final List<Integer> shortened;

    private PassageFit(List<EvidencePassage> passages, int context, int before, int after, int passageChars,
                       List<Integer> shortened) {
        this.passages = Collections.unmodifiableList(new ArrayList<EvidencePassage>(passages));
        this.context = context;
        this.before = before;
        this.after = after;
        this.passageChars = passageChars;
        this.shortened = Collections.unmodifiableList(new ArrayList<Integer>(shortened));
    }

    /**
     * @param passages     the passages the call shows, in its order
     * @param build        the call's messages from its passages
     * @param answerTokens the call's answer budget
     * @param context      the writer's context in tokens; 0 or less: no check
     */
    public static PassageFit fit(List<EvidencePassage> passages,
                                 Function<List<EvidencePassage>, List<ChatMessage>> build, int answerTokens,
                                 int context) {
        int before = SectionWriterPrompt.estimatedTokens(build.apply(passages)) + answerTokens;
        if (context <= 0 || before <= context) {
            return new PassageFit(passages, context, before, before, 0, Collections.<Integer>emptyList());
        }
        int longest = 0;
        for (EvidencePassage passage : passages) {
            longest = Math.max(longest, passage.getText().length());
        }
        int cap = longest > PromptFit.FLOOR_CHARS ? PromptFit.largest(PromptFit.FLOOR_CHARS, longest - 1,
                chars -> SectionWriterPrompt.estimatedTokens(build.apply(cut(passages, chars))) + answerTokens
                        <= context, PromptFit.FLOOR_CHARS) : Integer.MAX_VALUE;
        List<EvidencePassage> out = cap == Integer.MAX_VALUE ? passages : cut(passages, cap);
        List<Integer> shortened = new ArrayList<Integer>();
        for (EvidencePassage passage : passages) {
            if (cap < Integer.MAX_VALUE && PromptFit.shortens(passage.getText(), cap, false)) {
                shortened.add(passage.getNumber());
            }
        }
        int after = SectionWriterPrompt.estimatedTokens(build.apply(out)) + answerTokens;
        return new PassageFit(out, context, before, after, shortened.isEmpty() ? 0 : cap, shortened);
    }

    private static List<EvidencePassage> cut(List<EvidencePassage> passages, int chars) {
        List<EvidencePassage> out = new ArrayList<EvidencePassage>();
        for (EvidencePassage p : passages) {
            String text = PromptFit.cut(p.getText(), chars, false);
            out.add(text.equals(p.getText()) ? p : new EvidencePassage(p.getNumber(), p.getSourceId(),
                    p.getSourceChecksum(), p.getPassageId(), text, p.getNote()));
        }
        return out;
    }

    /** The passages as the call shows them, cut where the call did not fit. */
    public List<EvidencePassage> getPassages() {
        return passages;
    }

    /** Whether the call was larger than the context before the cut. */
    public boolean isOver() {
        return context > 0 && before > context;
    }

    /** Whether the call fits the context, after the cut where one was needed. */
    public boolean fits() {
        return context <= 0 || after <= context;
    }

    /** Estimated prompt plus answer budget before the cut, in tokens. */
    public int getBefore() {
        return before;
    }

    /** Estimated prompt plus answer budget as sent (or as it would have been sent), in tokens. */
    public int getAfter() {
        return after;
    }

    /** The numbers of the passages shown with a shorter text. */
    public List<Integer> getShortened() {
        return shortened;
    }

    /** The length the longest passage texts were cut to, 0 when none was cut. */
    public int getPassageChars() {
        return passageChars;
    }

    /** One log line without any source text, for a call that was over ({@link #isOver()}). */
    public String describe(String call) {
        StringBuilder sb = new StringBuilder();
        sb.append("the ").append(call).append(" call did not fit the writer's context of ").append(context)
                .append(" tokens (").append(before).append(" with its answer budget)");
        if (!shortened.isEmpty()) {
            sb.append(": cut passages ");
            for (int i = 0; i < shortened.size(); i++) {
                sb.append(i == 0 ? "" : ", ").append('[').append(shortened.get(i)).append(']');
            }
            sb.append(" to ").append(passageChars).append(" characters");
        }
        return sb.append("; ").append(fits() ? "now " + after : "still " + after + ", not sent").toString();
    }
}
