package com.aresstack.askai.research.runtime.writer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The result of writing one section (plan PR 28): the checked text with its local {@code [n]} markers, the passage
 * of every cited number (source id, checksum, passage text as the writer saw it), the claim-check flags, the open
 * points of the {@code GAP:} lines, the markers that were stripped, the model label and the hash of the first
 * prompt. A failed draft carries only the reason. Immutable.
 */
public final class SectionDraft {

    private final boolean ok;
    private final String failure;
    private final String text;
    private final Map<Integer, EvidencePassage> citations;
    private final List<ClaimFlag> flags;
    private final List<String> gaps;
    private final List<String> strippedMarkers;
    private final String modelLabel;
    private final String promptHash;
    private final int calls;
    private final int wordCount;
    private final List<ContextCut> contextCuts;
    private final int secondAttempts;
    private final int uncitedParts;

    SectionDraft(boolean ok, String failure, String text, Map<Integer, EvidencePassage> citations,
                 List<ClaimFlag> flags, List<String> gaps, List<String> strippedMarkers, String modelLabel,
                 String promptHash, int calls, int wordCount) {
        this(ok, failure, text, citations, flags, gaps, strippedMarkers, modelLabel, promptHash, calls, wordCount,
                Collections.<ContextCut>emptyList());
    }

    SectionDraft(boolean ok, String failure, String text, Map<Integer, EvidencePassage> citations,
                 List<ClaimFlag> flags, List<String> gaps, List<String> strippedMarkers, String modelLabel,
                 String promptHash, int calls, int wordCount, List<ContextCut> contextCuts) {
        this(ok, failure, text, citations, flags, gaps, strippedMarkers, modelLabel, promptHash, calls, wordCount,
                contextCuts, 0, 0);
    }

    /**
     * @param secondAttempts the parts whose answer cited no passage and that were written once more, each sent
     *                       second attempt once ({@link SectionWriterPrompt#everySentenceCited})
     * @param uncitedParts   the parts whose kept answer cites no passage even so: none of their sentences is printed
     */
    SectionDraft(boolean ok, String failure, String text, Map<Integer, EvidencePassage> citations,
                 List<ClaimFlag> flags, List<String> gaps, List<String> strippedMarkers, String modelLabel,
                 String promptHash, int calls, int wordCount, List<ContextCut> contextCuts, int secondAttempts,
                 int uncitedParts) {
        this.ok = ok;
        this.failure = failure == null ? "" : failure;
        this.text = text == null ? "" : text;
        this.citations = Collections.unmodifiableMap(new LinkedHashMap<Integer, EvidencePassage>(citations));
        this.flags = Collections.unmodifiableList(new ArrayList<ClaimFlag>(flags));
        this.gaps = Collections.unmodifiableList(new ArrayList<String>(gaps));
        this.strippedMarkers = Collections.unmodifiableList(new ArrayList<String>(strippedMarkers));
        this.modelLabel = modelLabel == null ? "" : modelLabel;
        this.promptHash = promptHash == null ? "" : promptHash;
        this.calls = calls;
        this.wordCount = wordCount;
        this.contextCuts = Collections.unmodifiableList(new ArrayList<ContextCut>(
                contextCuts == null ? Collections.<ContextCut>emptyList() : contextCuts));
        this.secondAttempts = Math.max(0, secondAttempts);
        this.uncitedParts = Math.max(0, uncitedParts);
    }

    static SectionDraft failed(String reason, String promptHash, int calls) {
        return failed(reason, promptHash, calls, Collections.<ContextCut>emptyList());
    }

    /** A failed draft that keeps the cuts its calls took to fit the writer's context, so the report counts them. */
    static SectionDraft failed(String reason, String promptHash, int calls, List<ContextCut> contextCuts) {
        return new SectionDraft(false, reason, "", Collections.<Integer, EvidencePassage>emptyMap(),
                Collections.<ClaimFlag>emptyList(), Collections.<String>emptyList(),
                Collections.<String>emptyList(), "", promptHash, calls, 0, contextCuts);
    }

    public boolean isOk() {
        return ok;
    }

    public String getFailure() {
        return failure;
    }

    public String getText() {
        return text;
    }

    /** Local number to the cited passage, for the citation map of the section revision (PR 26). */
    public Map<Integer, EvidencePassage> getCitations() {
        return citations;
    }

    public List<ClaimFlag> getFlags() {
        return flags;
    }

    public List<ClaimFlag> flagsOf(ClaimFlag.Kind kind) {
        List<ClaimFlag> out = new ArrayList<ClaimFlag>();
        for (ClaimFlag flag : flags) {
            if (flag.getKind() == kind) {
                out.add(flag);
            }
        }
        return out;
    }

    public List<String> getGaps() {
        return gaps;
    }

    public List<String> getStrippedMarkers() {
        return strippedMarkers;
    }

    public String getModelLabel() {
        return modelLabel;
    }

    public String getPromptHash() {
        return promptHash;
    }

    /** Model calls this draft took (first call, continuations, repair). */
    public int getCalls() {
        return calls;
    }

    public int getWordCount() {
        return wordCount;
    }

    /**
     * What the fit check took out of the calls that did not fit the writer's context ({@link PromptFit}), one entry
     * per such call with the section's pack numbers; empty when every call fitted.
     */
    public List<ContextCut> getContextCuts() {
        return contextCuts;
    }

    /**
     * The parts whose answer, after its repair, cited no passage at all and that were written once more with the
     * rule that every sentence needs its citation (A18 of the closing run, 12.12.2026); 0 when every part cited.
     */
    public int getSecondAttempts() {
        return secondAttempts;
    }

    /**
     * The parts whose kept answer cites no passage even after the second attempt (or because it did not fit the
     * writer's context): their text stays in the draft, and a book prints none of its sentences.
     */
    public int getUncitedParts() {
        return uncitedParts;
    }
}
