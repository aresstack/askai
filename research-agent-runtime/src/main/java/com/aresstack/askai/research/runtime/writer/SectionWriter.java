package com.aresstack.askai.research.runtime.writer;

import com.aresstack.askai.agent.model.port.ModelPort;
import com.aresstack.askai.research.runtime.inference.ResearchModelSlots;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.PortMainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * The section writer of the Document phase (plan D8, PR 28). It runs on the {@code phase.draft.writer} slot (which
 * inherits the model of {@code phase.draft}), asks for plain text with {@code [n]} markers and checks the answer in
 * code: {@link CitationValidator} strips unknown markers, flags uncited sentences and paragraphs, parses gaps and
 * takes label lines, repeated sentences (also those of the section's earlier parts and of every other written
 * section of the manuscript, word for word or nearly: {@link RepeatCheck}) and question-only paragraphs out of the
 * prose; {@link ClaimSupportCheck} flags numbers and quotations the cited passages do not contain;
 * {@link ClaimCarryCheck} (stage 2) flags sentences whose cited passages are no prose or share too few of their
 * words; {@link VoiceCheck} flags sentences that speak with a passage author's "we".
 *
 * <p>A cut-off answer gets exactly one continuation from its last full sentence; an answer with uncited sentences or
 * unsupported numbers or quotes gets exactly one repair, which sends the error list and never the failed answer. The
 * repaired answer is stored with whatever flags remain, unless it keeps fewer words in sentences without an error
 * than the first answer: then the first answer stays (live run 4: repairs cut parts from 97 words to none and from 123
 * to 42). A section longer than the word target of one call is split by its key points, one call per part, and each
 * part gets the passages of the pack that cover its key points best, those no earlier part took first, numbered
 * {@code [1]..[m]} in its prompt and renumbered to the pack's numbers in the section (live run 4: three parts of one
 * section saw the same eight passages, and up to 13 repeated sentences per part had to be taken out).
 * {@code WriterWorker} stays for the orchestrated path until PR 37.</p>
 *
 * <p>An open point names what the passages lack, never the writing itself (live run 4, book 5): a {@code GAP:} line
 * that names the call's word target ("Zielwert von 1100 Wörtern"), and a {@code GAP:} line of a repaired answer that
 * repeats a sentence the repair listed (the writer moved its uncited sentences there), are dropped like the gap lines
 * that repeat the text ({@link CitationValidator}). One log line per answer gives its words and errors, so a live run
 * shows what each call and each repair delivered.</p>
 *
 * <p>Every call is measured before it is sent ({@link PromptFit}): one that does not fit the writer's context with
 * its answer budget is shortened (memory lines first, then the longest passage texts down to a floor, then the text
 * of the earlier parts, then passages that are no key point's first), the log names the call and what was cut, and
 * the draft carries it ({@link SectionDraft#getContextCuts()}). A first call that still does not fit is sent as it
 * is; a continuation, repair or top-up that does not fit is not sent. The checks read the passages' full texts:
 * what the writer saw of a passage is its start, so whatever it took from there stands in the full text too.</p>
 */
public final class SectionWriter {

    static final double TEMPERATURE = 0.3;
    private static final String CLOSERS = "\"'\u201C\u201D\u2019\u00BB\u00AB)";

    private final MainModelChat chat;
    private final CitationValidator validator = new CitationValidator();
    private final ClaimSupportCheck claims = new ClaimSupportCheck();
    private final VoiceCheck voice = new VoiceCheck();
    private final Consumer<String> log;
    private final SentenceVectors sentences;
    private final SentenceSimilarity similarity;
    private final int contextTokens;
    /** Whether a sentence points back at the one before it; such a one goes with an uncited one ({@link #citedOnly}). */
    private final java.util.function.Predicate<String> pointsBack;

    /**
     * @param chat the transport of the {@code phase.draft.writer} slot ({@code ResearchModelSlots.PHASE_DRAFT_WRITER})
     * @param log  receives one line per stripped marker and per extra call; never source text
     */
    public SectionWriter(MainModelChat chat, Consumer<String> log) {
        this(chat, log, null, 0, null);
    }

    private SectionWriter(MainModelChat chat, Consumer<String> log, SentenceVectors sentences, int contextTokens,
                          java.util.function.Predicate<String> pointsBack) {
        if (chat == null) {
            throw new IllegalArgumentException("chat must not be null");
        }
        this.chat = chat;
        this.log = log == null ? new Consumer<String>() {
            public void accept(String line) {
            }
        } : log;
        this.sentences = sentences;
        this.similarity = sentences == null ? SentenceSimilarity.none() : new SentenceSimilarity(sentences, this.log);
        this.contextTokens = contextTokens;
        this.pointsBack = pointsBack;
    }

    /**
     * The same writer fitting every call into {@code tokens} of context with its answer budget ({@link PromptFit}):
     * the context the caller plans its prompts for (the role's context). Where the chat names a smaller context of
     * its bound model, that one counts. Without it ({@code 0}, the default), the chat's context counts; a chat that
     * names none gets no check.
     */
    public SectionWriter withContext(int tokens) {
        if (tokens < 0) {
            throw new IllegalArgumentException("context tokens must be >= 0");
        }
        return new SectionWriter(chat, log, sentences, tokens, pointsBack);
    }

    /**
     * The same writer that knows which sentences point back at the one before them ("Dies gilt auch …"): the book
     * leaves such a sentence out with an uncited one it follows, so the repeat memory of the section's later parts
     * does not hold it either ({@link #citedOnly}). Without it ({@code null}, the default) every cited sentence counts.
     */
    public SectionWriter withPointsBack(java.util.function.Predicate<String> pointsBack) {
        return new SectionWriter(chat, log, sentences, contextTokens, pointsBack);
    }

    /** The context the calls of one section are fitted into; 0 = none known, no check. */
    int context() {
        int bound;
        try {
            bound = Math.max(0, chat.contextTokens());
        } catch (RuntimeException unknown) {
            bound = 0;
        }
        if (contextTokens <= 0) {
            return bound;
        }
        return bound > 0 ? Math.min(contextTokens, bound) : contextTokens;
    }

    /**
     * The same writer with the sentence-embedding slot: the repeat check also takes out paraphrases of sentences the
     * book has ({@link RepeatCheck.Criteria#getMinSimilarity()}), and claim-check stage 2 counts a cited passage whose
     * sentence says the same in other words as carrying ({@link ClaimCarryCheck.Criteria#getMinSimilarity()}).
     */
    public SectionWriter withSentenceVectors(SentenceVectors sentences) {
        return new SectionWriter(chat, log, sentences, contextTokens, pointsBack);
    }

    /** A writer on the host's model port, bound to {@code phase.draft.writer} (falls back to {@code phase.draft}). */
    public static SectionWriter onPort(ModelPort port, Duration timeout, Consumer<String> log) {
        return new SectionWriter(new PortMainModelChat(port, ResearchModelSlots.PHASE_DRAFT_WRITER, timeout), log);
    }

    /** Writes the whole section; more words than one call's target are split by key points. */
    public SectionDraft write(SectionAssignment assignment) {
        List<SectionAssignment> parts = parts(assignment);
        // what the book already says: every other written section; each part adds its own sentences
        java.util.Set<String> written = new java.util.HashSet<String>();
        List<String> printed = new ArrayList<String>();
        for (String text : assignment.getWrittenSections()) {
            // a sentence that cites nothing is not printed (A18): a later sentence that says it with a citation is no
            // repeat of it
            printed.add(citedOnly(text, pointsBack));
            written.addAll(CitationValidator.sentenceKeys(citedOnly(text, pointsBack)));
        }
        RepeatCheck.Memory book = new RepeatCheck(assignment.getRepeats(), assignment.getCarry(), similarity)
                .memory(printed);
        if (!assignment.getWrittenSections().isEmpty()) {
            log.accept("section " + assignment.getSectionId() + ": repeat check against " + book.size()
                    + " sentences of " + assignment.getWrittenSections().size() + " other written sections");
        }
        int fit = context();
        List<List<EvidencePassage>> reserves = reserves(assignment, parts);
        if (parts.size() == 1 && consecutive(parts.get(0).getPassages()) && reserves.get(0).isEmpty()) {
            return writePart(parts.get(0), written, book, new Scope(fit,
                    firstPassages(assignment, 0, 1, parts.get(0).getPassages()), "", null));
        }
        List<ContextCut> cuts = new ArrayList<ContextCut>();
        StringBuilder text = new StringBuilder();
        Map<Integer, EvidencePassage> citations = new LinkedHashMap<Integer, EvidencePassage>();
        List<ClaimFlag> flags = new ArrayList<ClaimFlag>();
        List<String> gaps = new ArrayList<String>();
        List<String> stripped = new ArrayList<String>();
        String hash = "";
        String model = "";
        int calls = 0;
        int words = 0;
        int seconds = 0;
        int uncited = 0;
        int paragraphOffset = 0;
        String digest = assignment.getPreviousDigest();
        PartContextCriteria context = assignment.getPartContextCriteria();
        int to = 0;
        for (int index = 0; index < parts.size(); index++) {
            SectionAssignment part = parts.get(index);
            int from = to;
            to = from + part.getKeyPoints().size();
            List<EvidencePassage> packed = part.getPassages();
            // the part's passages and behind them those its top-ups may add, as its calls number them
            List<EvidencePassage> given = new ArrayList<EvidencePassage>(packed);
            given.addAll(reserves.get(index));
            // with the part context, a later part reads the section's text so far instead of the last sentences
            SectionAssignment call = part.part(part.getKeyPoints(), numbered(packed), part.getWordsPerCall(),
                    context.isEnabled() && index > 0 ? "" : digest);
            if (!reserves.get(index).isEmpty()) {
                call = call.withReserve(numbered(given).subList(packed.size(), given.size()));
            }
            if (context.isEnabled()) {
                call = call.inSection(new SectionAssignment.PartContext(index, parts.size(),
                        planLines(parts, index),
                        soFar(text.toString(), context.getSoFarChars())));
            }
            SectionDraft draft = writePart(call, written, book, new Scope(fit,
                    firstPassagesOf(assignment, from, to, packed),
                    parts.size() > 1 ? "part " + (index + 1) + " of " + parts.size() : "", given));
            calls += draft.getCalls();
            cuts.addAll(draft.getContextCuts());
            seconds += draft.getSecondAttempts();
            uncited += draft.getUncitedParts();
            if (hash.isEmpty()) {
                hash = draft.getPromptHash();
            }
            if (!draft.isOk()) {
                return SectionDraft.failed(draft.getFailure(), hash, calls, cuts);
            }
            if (text.length() > 0) {
                text.append("\n\n");
            }
            text.append(renumber(draft.getText(), given));
            for (Map.Entry<Integer, EvidencePassage> cited : draft.getCitations().entrySet()) {
                EvidencePassage passage = cited.getKey() >= 1 && cited.getKey() <= given.size()
                        ? given.get(cited.getKey() - 1) : cited.getValue();
                citations.put(passage.getNumber(), passage);
            }
            for (ClaimFlag f : draft.getFlags()) {
                flags.add(new ClaimFlag(f.getKind(), f.getParagraph() + paragraphOffset,
                        renumber(f.getSentence(), given), renumber(f.getDetail(), given)));
            }
            paragraphOffset += draft.getText().isEmpty() ? 0 : draft.getText().split("\n\n").length;
            gaps.addAll(draft.getGaps());
            stripped.addAll(draft.getStrippedMarkers());
            model = draft.getModelLabel().isEmpty() ? model : draft.getModelLabel();
            words += draft.getWordCount();
            digest = lastSentences(draft.getText());
            written.addAll(CitationValidator.sentenceKeys(citedOnly(draft.getText(), pointsBack)));
            book.rememberText(citedOnly(draft.getText(), pointsBack));
        }
        return new SectionDraft(true, "", text.toString(), new java.util.TreeMap<Integer, EvidencePassage>(citations),
                flags, gaps, stripped, model, hash, calls, words, cuts, seconds, uncited);
    }

    /**
     * The passages of part {@code index} of {@code count} no fit of its calls leaves out ({@link PromptFit}), as the
     * numbers the part's calls cite ({@code given} in order, from 1): the first passage of each of the part's key
     * points. A bound section names it (its binding, direct evidence first and in the order the evidence is read);
     * otherwise it is the given passage that covers most of the key point's content words, the first on a tie.
     *
     * @param section the whole section, as {@link #parts} splits it
     * @param given   the part's passages in the order its calls number them
     */
    static Set<Integer> firstPassages(SectionAssignment section, int index, int count, List<EvidencePassage> given) {
        int size = section.getKeyPoints().size();
        return firstPassagesOf(section, index * size / Math.max(1, count), (index + 1) * size / Math.max(1, count),
                given);
    }

    /** {@link #firstPassages} of the part that writes the key points {@code from} to {@code to} (exclusive). */
    static Set<Integer> firstPassagesOf(SectionAssignment section, int from, int to, List<EvidencePassage> given) {
        Set<Integer> keep = new java.util.TreeSet<Integer>();
        List<String> points = section.getKeyPoints();
        Map<Integer, Integer> callNumber = new java.util.HashMap<Integer, Integer>();
        for (int i = 0; i < given.size(); i++) {
            callNumber.put(given.get(i).getNumber(), i + 1);
        }
        if (section.isBound()) {
            for (int k = from; k < to; k++) {
                List<Integer> bound = section.getKeyPointPassages().get(k);
                if (!bound.isEmpty() && callNumber.containsKey(bound.get(0))) {
                    keep.add(callNumber.get(bound.get(0)));
                }
            }
            return keep;
        }
        ClaimCarryCheck measure = new ClaimCarryCheck(section.getCarry());
        for (int k = from; k < to; k++) {
            List<String> words = measure.contentWords(points.get(k));
            int best = -1;
            double most = -1;
            for (int i = 0; i < given.size(); i++) {
                double cover = measure.overlap(words, measure.stemsOf(given.get(i).getText()));
                if (cover > most) {
                    most = cover;
                    best = i;
                }
            }
            if (best >= 0) {
                keep.add(best + 1);
            }
        }
        return keep;
    }

    /** What the calls of one part share: the context, the passages no cut leaves out, the part's name, the cuts. */
    private static final class Scope {
        final int context;
        final Set<Integer> keep;
        final String part;
        /** The pack's passages in the order the part's calls number them; null where those are the pack's numbers. */
        final List<EvidencePassage> packed;
        final List<ContextCut> cuts = new ArrayList<ContextCut>();
        /** Second attempts sent for an answer that cited no passage ({@link #secondAttempt}). */
        int secondAttempts;
        /** The part with the passages its kept top-ups added ({@link #topUp}); null while it has none. */
        SectionAssignment grown;

        Scope(int context, Set<Integer> keep, String part, List<EvidencePassage> packed) {
            this.context = context;
            this.keep = keep;
            this.part = part;
            this.packed = packed;
        }
    }

    /**
     * The call as it goes out ({@link PromptFit}): where it does not fit the context, the log names the call and what
     * was cut, and the part's draft carries it with the pack's numbers.
     */
    private PromptFit.Fitted fit(SectionAssignment a, java.util.function.Function<SectionAssignment,
            List<ChatMessage>> build, String call, Scope scope) {
        return fit(a, build, call, scope, null);
    }

    /**
     * @param worth whether the fitted call is still worth sending (a top-up that shows an uncited passage); null:
     *              always. A cut of a call that is not sent is recorded as not sent, so the report does not count it.
     */
    private PromptFit.Fitted fit(SectionAssignment a, java.util.function.Function<SectionAssignment,
            List<ChatMessage>> build, String call, Scope scope,
                                 java.util.function.Predicate<SectionAssignment> worth) {
        PromptFit.Fitted fitted = PromptFit.fit(a, build, call, scope.part, scope.context, scope.keep);
        if (fitted.cut != null) {
            boolean sent = FIRST.equals(call)
                    || fitted.fits() && (worth == null || worth.test(fitted.assignment));
            ContextCut cut = sent ? fitted.cut : fitted.cut.notSent();
            cut = scope.packed == null ? cut : cut.inPack(scope.packed);
            scope.cuts.add(cut);
            log.accept("section " + a.getSectionId() + ": " + cut.describe());
        }
        return fitted;
    }

    private static final String FIRST = "first";

    /** The end of the plan line of a key point of the call's own part ({@link #planLines}). */
    static final String THIS_PART = " - this part";

    /**
     * The plan line of every key point of the section as part {@code index} sees it: written by an earlier part,
     * this part's, or a later part's. The state follows the part a point belongs to, not its text, so a key point
     * that appears twice keeps the state of each of its parts.
     */
    static List<String> planLines(List<SectionAssignment> parts, int index) {
        List<String> lines = new ArrayList<String>();
        for (int n = 0; n < parts.size(); n++) {
            String state = n < index ? " - already written" : n > index ? " - a later part" : THIS_PART;
            for (String point : parts.get(n).getKeyPoints()) {
                lines.add(point + state);
            }
        }
        return lines;
    }

    /**
     * The text of the earlier parts as a part call carries it: without markers (each part numbers its own passages),
     * and when it is longer than {@code maxChars}, its end from a paragraph or sentence start in its first half on.
     */
    static String soFar(String text, int maxChars) {
        return soFar(text, maxChars, maxChars / 2);
    }

    /**
     * {@link #soFar(String, int)} keeping at least {@code least} of the {@code maxChars} characters: the end starts at
     * a paragraph or a sentence that leaves that many, else at a word, at most one word short of it.
     */
    static String soFar(String text, int maxChars, int least) {
        String plain = SectionWriterPrompt.withoutMarkers(text == null ? "" : text);
        if (maxChars <= 0 || plain.length() <= maxChars) {
            return plain;
        }
        String tail = plain.substring(plain.length() - maxChars);
        int reach = Math.min(maxChars / 2, maxChars - least);
        int paragraph = tail.indexOf("\n\n");
        if (paragraph >= 0 && paragraph < reach) {
            return "[...]\n\n" + tail.substring(paragraph + 2).trim();
        }
        java.util.regex.Matcher sentence = java.util.regex.Pattern.compile("[.!?]\\s+").matcher(tail);
        if (sentence.find() && sentence.end() <= reach) {
            return "[...] " + tail.substring(sentence.end()).trim();
        }
        int space = tail.indexOf(' ');
        return "[...] " + (space >= 0 && space < Math.max(reach, PromptFit.WORD_CHARS) ? tail.substring(space + 1)
                : tail).trim();
    }

    /** One call's worth: first answer, at most one continuation, at most one repair (with its own continuation). */
    SectionDraft writePart(SectionAssignment a) {
        return writePart(a, java.util.Collections.<String>emptySet(), RepeatCheck.none());
    }

    /**
     * @param written the sentence keys of the book's other sections and of the section's earlier parts; this part
     *                leaves out what they say
     * @param book    the same sentences for the near-repeat check; not changed
     */
    SectionDraft writePart(SectionAssignment a, java.util.Set<String> written, RepeatCheck.Memory book) {
        return writePart(a, written, book, new Scope(context(), firstPassages(a, 0, 1, a.getPassages()), "", null));
    }

    private SectionDraft writePart(SectionAssignment a, java.util.Set<String> written, RepeatCheck.Memory book,
                                   Scope scope) {
        PromptFit.Fitted first = fit(a, SectionWriterPrompt::first, FIRST, scope);
        String hash = SectionWriterPrompt.hash(first.messages);
        int[] calls = {0};
        String[] model = {""};
        String answer = answer(a, first.messages, calls, model, scope, "continuation");
        if (answer == null) {
            return SectionDraft.failed(lastFailure, hash, calls[0], scope.cuts);
        }
        Checked checked = check(answer, a, written, book);
        final List<ClaimFlag> errors = checked.repairable();
        log.accept("section " + a.getSectionId() + ": answer of " + checked.result.wordCount() + " words (target "
                + a.getWordsPerCall() + "), " + errors.size() + " citation errors");
        if (!errors.isEmpty()) {
            log.accept("section " + a.getSectionId() + ": one repair for " + errors.size() + " citation errors");
            PromptFit.Fitted repair = fit(a, x -> SectionWriterPrompt.repair(x, errors), "repair", scope);
            String repaired = repair.fits() ? answer(a, repair.messages, calls, model, scope, "repair continuation")
                    : null;
            if (!repair.fits()) {
                log.accept("section " + a.getSectionId() + ": no repair, its call does not fit the writer's "
                        + "context; the first answer stays");
            }
            if (repaired != null) {
                final Set<String> listed = new HashSet<String>();
                for (ClaimFlag error : errors) {
                    listed.add(CitationValidator.pointKey(error.getSentence()));
                }
                Checked again = check(repaired, a, written, book);
                Checked fixed = new Checked(again.result.withoutGaps(new java.util.function.Predicate<String>() {
                    public boolean test(String point) {
                        return listed.contains(CitationValidator.pointKey(point));
                    }
                }), again.unsupported);
                log.accept("section " + a.getSectionId() + ": repaired answer of " + fixed.result.wordCount()
                        + " words, " + fixed.repairable().size() + " citation errors");
                int before = supportedWords(checked.result, errors);
                int after = supportedWords(fixed.result, fixed.repairable());
                if (after < before || after == before && uncited(fixed) && !checked.result.citedNumbers()
                        .isEmpty()) {
                    // on a tie the answer that cites stays: a book prints nothing of one that cites nothing (A18)
                    log.accept("section " + a.getSectionId() + ": kept the first answer (" + before
                            + " words without an error, the repaired one " + after + ")");
                } else {
                    checked = fixed;
                }
            }
        }
        checked = secondAttempt(a, checked, written, book, calls, model, scope);
        checked = topUp(a, checked, written, book, calls, model, scope);
        // a kept top-up may have added passages: the part's citations are read against them
        SectionAssignment grown = scope.grown == null ? a : scope.grown;
        for (String marker : checked.result.getStrippedMarkers()) {
            log.accept("section " + a.getSectionId() + ": stripped unknown marker " + marker + " (k = "
                    + grown.getPassages().size() + ")");
        }
        logRemoved(grown, checked.result);
        Map<Integer, EvidencePassage> citations = new java.util.TreeMap<Integer, EvidencePassage>();
        for (Integer n : checked.result.citedNumbers()) {
            EvidencePassage passage = byNumber(grown, n);
            if (passage != null) {
                citations.put(n, passage);
            }
        }
        return new SectionDraft(true, "", checked.result.text(), citations, checked.flags(),
                checked.result.getGaps(), checked.result.getStrippedMarkers(), model[0], hash, calls[0],
                checked.result.wordCount(), scope.cuts, scope.secondAttempts,
                uncited(checked) ? 1 : 0);
    }

    /**
     * The text with only its sentences that cite a passage, paragraph by paragraph: what a book prints of it (A18 of
     * the closing run, 12.12.2026). The repeat memory holds only these, so a sentence the book leaves out does not
     * make a later one that cites the same claim a repeat.
     */
    static String citedOnly(String text) {
        return citedOnly(text, null);
    }

    /**
     * {@link #citedOnly(String)} without the sentences that follow an uncited one in its paragraph and point back at
     * it ({@code pointsBack}), one after the other, as the book leaves them out with it.
     */
    static String citedOnly(String text, java.util.function.Predicate<String> pointsBack) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (String paragraph : text.split("\\n\\s*\\n")) {
            StringBuilder kept = new StringBuilder();
            boolean dropping = false;
            for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(paragraph)) {
                dropping = sentence.getCited().isEmpty()
                        || dropping && pointsBack != null && pointsBack.test(sentence.getText());
                if (!dropping) {
                    kept.append(kept.length() == 0 ? "" : " ").append(sentence.getText());
                }
            }
            if (kept.length() > 0) {
                out.append(out.length() == 0 ? "" : "\n\n").append(kept);
            }
        }
        return out.toString();
    }

    /** Whether a checked answer has prose and cites no passage of the part's pack (unknown numbers are stripped). */
    private static boolean uncited(Checked checked) {
        return checked.result.wordCount() > 0 && checked.result.citedNumbers().isEmpty();
    }

    /**
     * Whether a checked answer cites but has no word outside a sentence with a citation error
     * ({@link #citationErrors}): no valid citation either (the second review of B5, 12.12.2026: an answer whose every sentence is flagged, kept on a tie with its
     * uncited repair, had no second attempt).
     */
    private static boolean withoutSupport(Checked checked) {
        return checked.result.wordCount() > 0 && !checked.result.citedNumbers().isEmpty()
                && supportedWords(checked.result, citationErrors(checked)) == 0;
    }

    /**
     * The errors of a checked answer that make a citation invalid: no marker, a number or a quotation no cited passage
     * holds, a claim no cited passage carries; not the voice of a source, which a second attempt on citations does
     * not mend.
     */
    private static List<ClaimFlag> citationErrors(Checked checked) {
        List<ClaimFlag> out = new ArrayList<ClaimFlag>();
        for (ClaimFlag flag : checked.repairable()) {
            if (flag.getKind() != ClaimFlag.Kind.FIRST_PERSON_VOICE) {
                out.add(flag);
            }
        }
        return out;
    }

    /**
     * A part whose answer, after its repair, has prose and cites no passage counts as failed (A18 of the closing run,
     * 12.12.2026: the local writer wrote three sections with names instead of numbers, "…, so X.", and its repair did
     * not change that). It is written once more with the rule that every sentence needs its citation
     * ({@link SectionWriterPrompt#everySentenceCited}); that answer is checked like the first and kept when it cites a
     * passage. Otherwise the part keeps its answer: a book prints none of its sentences, and the draft counts the part
     * ({@link SectionDraft#getUncitedParts}). An answer of GAP lines only is no failure: it says the passages lack it.
     * An answer that cites but has no word outside a sentence with a citation error ({@link #withoutSupport}) has no
     * valid citation either and gets the same second attempt; it is replaced only by one with more such words.
     */
    private Checked secondAttempt(SectionAssignment a, Checked checked, java.util.Set<String> written,
                                  RepeatCheck.Memory book, int[] calls, String[] model, Scope scope) {
        boolean flagged = withoutSupport(checked);
        if (!uncited(checked) && !flagged) {
            return checked;
        }
        PromptFit.Fitted call = fit(a, SectionWriterPrompt::everySentenceCited, "second attempt", scope);
        if (!call.fits()) {
            log.accept("section " + a.getSectionId() + ": the answer cites no passage; no second attempt, its call "
                    + "does not fit the writer's context");
            return checked;
        }
        log.accept("section " + a.getSectionId() + (flagged ? ": every sentence of the answer has a citation "
                + "error" : ": the answer cites no passage") + "; a second attempt that cites every sentence");
        scope.secondAttempts++;
        String again = answer(a, call.messages, calls, model, scope, "second attempt continuation");
        if (again == null) {
            log.accept("section " + a.getSectionId() + ": the second attempt failed (" + lastFailure + "); none of "
                    + "the part's sentences cites a passage");
            return checked;
        }
        Checked second = check(again, a, written, book);
        if (flagged) {
            int before = supportedWords(checked.result, citationErrors(checked));
            int after = supportedWords(second.result, citationErrors(second));
            if (second.result.citedNumbers().isEmpty() || after <= before) {
                log.accept("section " + a.getSectionId() + ": kept the first answer (" + before + " words without an "
                        + "error, the second attempt " + after + ")");
                return checked;
            }
            log.accept("section " + a.getSectionId() + ": second attempt of " + second.result.wordCount() + " words "
                    + "citing " + second.result.citedNumbers().size() + " passages, " + after + " without an error");
            return second;
        }
        if (second.result.citedNumbers().isEmpty() && second.result.wordCount() == 0
                && !second.result.getGaps().isEmpty()) {
            // the second attempt left out what no passage states and named the open points: the passages lack it
            log.accept("section " + a.getSectionId() + ": the second attempt reports " + second.result.getGaps()
                    .size() + " open points and no sentence a passage states");
            return second;
        }
        if (second.result.citedNumbers().isEmpty()) {
            log.accept("section " + a.getSectionId() + ": the second attempt cites no passage either; none of the "
                    + "part's sentences cites a passage");
            return checked;
        }
        log.accept("section " + a.getSectionId() + ": second attempt of " + second.result.wordCount() + " words "
                + "citing " + second.result.citedNumbers().size() + " passages, " + second.repairable().size()
                + " citation errors");
        return second;
    }

    /**
     * Top-ups (live run 5: 256 of 367 words per call): while the checked answer keeps fewer words than the share of
     * the part's target ({@link TopUpCriteria}) and passages of the part are uncited, at most the set number of
     * further calls continue it from what is written. Each joined text is checked again like the first answer; a
     * top-up that adds no words without an error is dropped and ends the top-ups. Sentence tags (SUI-1) stay without
     * top-up, because the written text already carries numbered markers.
     */
    private Checked topUp(SectionAssignment a, Checked checked, java.util.Set<String> written,
                          RepeatCheck.Memory book, int[] calls, String[] model, Scope scope) {
        TopUpCriteria criteria = a.getTopUp();
        if (a.getCitationFormat() == CitationFormat.SENTENCE_TAGS) {
            return checked;
        }
        int target = a.getWordsPerCall();
        int minWords = criteria.minWords(target);
        // the part as its kept top-ups made it, and the passages of its key points no call was given yet
        SectionAssignment current = a;
        List<EvidencePassage> left = new ArrayList<EvidencePassage>(a.getReserve());
        for (int round = 0; round < criteria.getMaxCalls(); round++) {
            int have = checked.result.wordCount();
            if (have >= minWords) {
                break;
            }
            List<Integer> uncited = new ArrayList<Integer>();
            Set<Integer> cited = checked.result.citedNumbers();
            for (EvidencePassage passage : current.getPassages()) {
                // a lead is no evidence: a call is sent only for direct evidence not yet cited or not yet given
                if (!cited.contains(passage.getNumber()) && !a.getLeads().contains(passage.getNumber())) {
                    uncited.add(passage.getNumber());
                }
            }
            List<EvidencePassage> offer = new ArrayList<EvidencePassage>(
                    left.subList(0, Math.min(criteria.getNewPassages(), left.size())));
            boolean byPoints = criteria.getFocus() == TopUpCriteria.Focus.KEY_POINTS;
            // both foci end when the material is used up: without a new passage a top-up can only rephrase
            if (uncited.isEmpty() && offer.isEmpty()) {
                break;
            }
            SectionAssignment call = current;
            final List<Integer> named = new ArrayList<Integer>(uncited);
            if (!offer.isEmpty()) {
                List<EvidencePassage> more = new ArrayList<EvidencePassage>(current.getPassages());
                more.addAll(offer);
                call = current.toBuilder().passages(more).build();
                for (EvidencePassage passage : offer) {
                    named.add(passage.getNumber());
                }
            }
            String text = checked.result.text();
            log.accept("section " + a.getSectionId() + ": top-up " + (round + 1) + " for " + (target - have)
                    + " missing words (" + have + " of " + target + "), " + uncited.size() + " uncited passages"
                    + (offer.isEmpty() ? "" : ", " + offer.size() + " passages no call was given")
                    + (byPoints ? ", by key points" : ""));
            final int missing = target - have;
            PromptFit.Fitted fitted = fit(call, x -> byPoints
                            ? SectionWriterPrompt.topUpByKeyPoints(x, text, missing)
                            : SectionWriterPrompt.topUp(x, text, shown(named, x), missing), "top-up", scope,
                    x -> !shown(named, x).isEmpty());
            if (!fitted.fits()) {
                log.accept("section " + a.getSectionId() + ": no top-up, its call does not fit the writer's context");
                break;
            }
            if (shown(named, fitted.assignment).isEmpty()) {
                // the fit left out every uncited passage: the call would only rephrase what is written
                log.accept("section " + a.getSectionId() + ": no top-up, the fit to the writer's context left out "
                        + "every uncited passage");
                break;
            }
            MainModelChatResult more = chat.complete(fitted.messages, TEMPERATURE, a.getAnswerTokens());
            calls[0]++;
            if (!more.isOk()) {
                break;
            }
            remember(more, model);
            String rest = more.getText() == null ? "" : more.getText();
            if (more.isCutOff()) {
                rest = upToLastFullSentence(rest);
            }
            rest = withoutFlaggedSentences(call, text, rest, written, book);
            StringBuilder joined = new StringBuilder(join(text, rest));
            for (String gap : checked.result.getGaps()) {
                joined.append("\nGAP: ").append(gap);
            }
            Checked again = check(joined.toString(), call, written, book);
            int before = supportedWords(checked.result, checked.repairable());
            int after = supportedWords(again.result, again.repairable());
            if (after <= before) {
                log.accept("section " + a.getSectionId() + ": top-up dropped (" + after + " words without an error, "
                        + "before " + before + ")");
                break;
            }
            log.accept("section " + a.getSectionId() + ": topped up to " + again.result.wordCount() + " words");
            checked = again;
            current = call;
            left.removeAll(offer);
        }
        scope.grown = current == a ? null : current;
        return checked;
    }

    /**
     * A top-up gets no repair, so its sentences with an error (uncited, a number or paragraph or quote the cited
     * passage lacks, a citation that does not carry the claim, a source's "we") are left out before it is joined
     * (retest of #246: unsupported numbers 1 -> 6, all paragraph references, and uncarried claims 54 -> 67).
     */
    private String withoutFlaggedSentences(SectionAssignment a, String text, String rest,
                                           java.util.Set<String> written, RepeatCheck.Memory book) {
        java.util.Set<String> before = new java.util.HashSet<String>(written);
        before.addAll(CitationValidator.sentenceKeys(text));
        Checked own = check(rest, a, before, book);
        String kept = rest;
        int dropped = 0;
        for (ClaimFlag error : own.repairable()) {
            String sentence = error.getSentence();
            if (sentence != null && !sentence.trim().isEmpty() && kept.contains(sentence)) {
                kept = kept.replace(sentence, "");
                dropped++;
            }
        }
        if (dropped > 0) {
            log.accept("section " + a.getSectionId() + ": top-up left out " + dropped + " sentences with errors");
        }
        return kept.replaceAll("[ \t]{2,}", " ").trim();
    }

    /** The numbers among {@code numbers} whose passage the call shows (a fit may leave a passage out). */
    private static List<Integer> shown(List<Integer> numbers, SectionAssignment call) {
        Set<Integer> there = new HashSet<Integer>();
        for (EvidencePassage passage : call.getPassages()) {
            there.add(passage.getNumber());
        }
        List<Integer> out = new ArrayList<Integer>();
        for (Integer n : numbers) {
            if (there.contains(n)) {
                out.add(n);
            }
        }
        return out;
    }

    private String lastFailure = "";

    /**
     * One answer: a call and, when it was cut off, exactly one continuation. Null on a failed call. A continuation
     * that does not fit the context is not sent: the text up to its last full sentence stays.
     *
     * @param continuationCall the continuation's name for the log ("continuation", "repair continuation")
     */
    private String answer(SectionAssignment a, List<ChatMessage> messages, int[] calls, String[] model, Scope scope,
                          String continuationCall) {
        MainModelChatResult result = chat.complete(messages, TEMPERATURE, a.getAnswerTokens());
        calls[0]++;
        if (!result.isOk()) {
            lastFailure = result.getDetail();
            return null;
        }
        remember(result, model);
        String text = result.getText() == null ? "" : result.getText();
        if (!result.isCutOff()) {
            return text;
        }
        String cut = upToLastFullSentence(text);
        log.accept("section " + a.getSectionId() + ": answer cut off at " + a.getAnswerTokens()
                + " tokens, one continuation");
        PromptFit.Fitted call = fit(a, x -> SectionWriterPrompt.continuation(x, cut), continuationCall, scope);
        if (!call.fits()) {
            log.accept("section " + a.getSectionId() + ": no continuation, its call does not fit the writer's "
                    + "context; the answer up to its last full sentence stays");
            return cut;
        }
        MainModelChatResult more = chat.complete(call.messages, TEMPERATURE, a.getAnswerTokens());
        calls[0]++;
        if (!more.isOk()) {
            return cut; // the cut text up to its last full sentence stays usable
        }
        remember(more, model);
        String rest = more.getText() == null ? "" : more.getText();
        if (more.isCutOff()) {
            rest = upToLastFullSentence(rest); // no second continuation: the fragment is dropped
        }
        return join(cut, rest);
    }

    private static void remember(MainModelChatResult result, String[] model) {
        String label = result.getMetrics() == null ? "" : result.getMetrics().getModelLabel();
        if (label != null && !label.isEmpty()) {
            model[0] = label;
        }
    }

    /** The text up to and including its last sentence end (or its last complete line). */
    static String upToLastFullSentence(String text) {
        int end = -1;
        for (int i = text.length() - 1; i >= 0; i--) {
            char c = text.charAt(i);
            if (c == '.' || c == '!' || c == '?') {
                int after = i + 1;
                while (after < text.length() && CLOSERS.indexOf(text.charAt(after)) >= 0) {
                    after++; // a closing quote or bracket belongs to the sentence: "rose.” [1]"
                }
                if (after == text.length() || Character.isWhitespace(text.charAt(after))
                        || text.charAt(after) == '[') {
                    end = after;
                    break;
                }
            }
        }
        if (end < 0) {
            return "";
        }
        // keep markers written right after the full stop: "... rose. [2]"
        java.util.regex.Matcher tail = java.util.regex.Pattern.compile("^(\\s*\\[[\\d,; ]+\\])+")
                .matcher(text.substring(end));
        if (tail.find()) {
            end += tail.end();
        }
        return text.substring(0, end).trim();
    }

    /** Joins a continuation to the cut text, dropping sentences the continuation repeats. */
    static String join(String cut, String continuation) {
        String more = continuation.trim();
        List<CitationValidator.Sentence> written = CitationValidator.sentences(cut.replace('\n', ' '));
        List<CitationValidator.Sentence> next = CitationValidator.sentences(more.split("\n", 2)[0]);
        java.util.Set<String> seen = new java.util.HashSet<String>();
        for (CitationValidator.Sentence s : written) {
            seen.add(ClaimSupportCheck.normaliseText(s.plainText()));
        }
        int skip = 0;
        for (CitationValidator.Sentence s : next) {
            if (!seen.contains(ClaimSupportCheck.normaliseText(s.plainText()))) {
                break;
            }
            skip += 1;
        }
        if (skip > 0) {
            String firstLine = more.split("\n", 2)[0];
            StringBuilder kept = new StringBuilder();
            for (int i = skip; i < next.size(); i++) {
                kept.append(kept.length() == 0 ? "" : " ").append(next.get(i).getText());
            }
            more = kept + more.substring(firstLine.length());
            more = more.trim();
        }
        if (more.isEmpty()) {
            return cut;
        }
        boolean newParagraph = continuation.startsWith("\n");
        if (more.regionMatches(true, 0, "GAP", 0, 3) && more.substring(3).trim().startsWith(":")) {
            return cut + "\n" + more; // a gap line must start its own line to be parsed
        }
        return cut + (newParagraph ? "\n\n" : " ") + more;
    }

    private Checked check(String rawAnswer, SectionAssignment a, java.util.Set<String> written,
                          RepeatCheck.Memory book) {
        // a writer citing sentence tags (SUI-1) is read as [n] markers, so every check below stays one path
        String answer = a.getCitationFormat() == CitationFormat.SENTENCE_TAGS
                ? SentenceTags.of(a.getPassages()).toNumbered(rawAnswer) : rawAnswer;
        final int target = a.getWordsPerCall();
        // the target echoed back is no open point; a number the material names too may be one ("450 Beschäftigte")
        final boolean onlyTheTargetNamesIt = !namesNumber(SectionWriterPrompt.withoutWordTarget(a), target);
        CitationValidator.Result result = validator.validate(answer, a.getPassages().size(), written, book)
                .withoutGaps(new java.util.function.Predicate<String>() {
                    public boolean test(String point) {
                        return onlyTheTargetNamesIt && namesNumber(point, target);
                    }
                });
        List<ClaimFlag> unsupported = new ArrayList<ClaimFlag>(claims.check(result, a.getPassages()));
        unsupported.addAll(new ClaimCarryCheck(a.getCarry(), similarity).check(result, a.getPassages()));
        unsupported.addAll(voice.check(result));
        return new Checked(result, unsupported);
    }

    /** One count line for what the check took out of the prose (never the text itself). */
    private void logRemoved(SectionAssignment a, CitationValidator.Result result) {
        int labels = result.getLabelLines().size();
        int repeats = result.getRepeatedSentences().size();
        int questions = result.getQuestions().size();
        int gaps = result.getDroppedGaps().size();
        if (labels + repeats + questions + gaps > 0) {
            log.accept("section " + a.getSectionId() + ": removed " + labels + " label lines and " + repeats
                    + " repeated sentences, moved " + questions + " uncited questions to the open points, dropped "
                    + gaps + " gap lines that are no open point");
        }
    }

    /**
     * Whether a text names {@code number} as a number of its own ("1100", "1.100", "1 100"). An open point that names
     * the call's word target, while nothing else the writer read names that number, talks about the writing ("Zielwert
     * von 1100 Wörtern"), not about what the passages lack; structural, like the other checks, with no word list.
     */
    static boolean namesNumber(String text, int number) {
        java.util.regex.Matcher m = NUMBER.matcher(text == null ? "" : text);
        while (m.find()) {
            String digits = m.group().replaceAll("[^0-9]", "");
            if (digits.length() <= 9 && Integer.parseInt(digits) == number) {
                return true;
            }
        }
        return false;
    }

    /** A number with optional thousands separators (dot, comma, apostrophe, plain or narrow no-break space). */
    private static final java.util.regex.Pattern NUMBER = java.util.regex.Pattern.compile(
            "(?<![\\p{L}\\p{N}])\\d{1,3}(?:[.,'\u00a0\u202f ]\\d{3})+(?![\\p{L}\\p{N}])"
                    + "|(?<![\\p{L}\\p{N}.,])\\d+(?![\\p{L}\\p{N}])");

    private static EvidencePassage byNumber(SectionAssignment a, int n) {
        for (EvidencePassage p : a.getPassages()) {
            if (p.getNumber() == n) {
                return p;
            }
        }
        return null;
    }

    /**
     * Splits a section into key-point parts when it needs more words than one call writes; each part carries the
     * passages of the pack it gets ({@link #passagesFor}), with the pack's numbers, and in a rewrite its share of the
     * current text ({@link #currentTextShares}).
     */
    static List<SectionAssignment> parts(SectionAssignment a) {
        List<SectionAssignment> parts = new ArrayList<SectionAssignment>();
        int per = a.getWordsPerCall();
        List<String> points = a.getKeyPoints();
        int[] starts = partStarts(a);
        int count = starts.length - 1;
        int words = count == 1 ? Math.min(a.getSectionWords(), per)
                : Math.min(per, (a.getSectionWords() + count - 1) / count);
        // a part rewrites at most its own word target of the old text (SectionAssignment raises it to the minimum)
        List<String> shares = currentTextShares(a.getCurrentText(), count,
                Math.max(SectionAssignment.MIN_WORDS_PER_CALL, words));
        if (a.isBound()) {
            for (int i = 0; i < count; i++) {
                int from = starts[i];
                int to = starts[i + 1];
                parts.add(a.part(new ArrayList<String>(points.subList(from, to)), boundPassages(a, from, to), words,
                        a.getPreviousDigest(), shares.get(i)));
            }
            return parts;
        }
        if (count == 1) {
            parts.add(a.part(points, a.getPassages(), words, a.getPreviousDigest(), shares.get(0)));
            return parts;
        }
        ClaimCarryCheck measure = new ClaimCarryCheck(a.getCarry());
        Set<Integer> taken = new HashSet<Integer>();
        for (int i = 0; i < count; i++) {
            int from = starts[i];
            int to = starts[i + 1];
            List<String> partPoints = new ArrayList<String>(points.subList(from, to));
            parts.add(a.part(partPoints, passagesFor(a, partPoints, taken, measure), words, a.getPreviousDigest(),
                    shares.get(i)));
        }
        return parts;
    }

    /**
     * The share of a rewrite's current text that each of {@code count} parts rewrites (plan, "Rewrite section part":
     * the current text of the part, up to the per-call word target). The sentences keep their order; each goes to the
     * part in whose k-th of the text its middle lies, paragraph breaks stay, and a share takes no sentence beyond
     * {@code max} words. Live run 4: every part got the whole old section, copied its sentences (uncited, the old
     * markers are left out of the prompt) and repeated the other parts. Empty shares for a first draft.
     */
    static List<String> currentTextShares(String text, int count, int max) {
        List<String> sentences = new ArrayList<String>();
        List<Integer> paragraphs = new ArrayList<Integer>();
        List<Integer> sizes = new ArrayList<Integer>();
        int total = 0;
        String[] blocks = text == null || text.trim().isEmpty() ? new String[0] : text.trim().split("\\n\\s*\\n");
        for (int p = 0; p < blocks.length; p++) {
            for (CitationValidator.Sentence sentence : CitationValidator.sentences(blocks[p].replace('\n', ' '))) {
                String plain = sentence.plainText();
                int size = plain.isEmpty() ? 0 : plain.split("\\s+").length;
                sentences.add(sentence.getText());
                paragraphs.add(p);
                sizes.add(size);
                total += size;
            }
        }
        StringBuilder[] shares = new StringBuilder[count];
        int[] used = new int[count];
        int[] lastParagraph = new int[count];
        for (int i = 0; i < count; i++) {
            shares[i] = new StringBuilder();
            lastParagraph[i] = -1;
        }
        int before = 0;
        for (int j = 0; j < sentences.size(); j++) {
            int size = sizes.get(j);
            int part = (int) Math.min(count - 1, (2L * before + size) * count / (2L * Math.max(1, total)));
            before += size;
            if (used[part] + size > max) {
                continue;
            }
            if (shares[part].length() > 0) {
                shares[part].append(lastParagraph[part] == paragraphs.get(j) ? " " : "\n\n");
            }
            shares[part].append(sentences.get(j));
            used[part] += size;
            lastParagraph[part] = paragraphs.get(j);
        }
        List<String> out = new ArrayList<String>();
        for (StringBuilder share : shares) {
            out.add(share.toString());
        }
        return out;
    }

    /**
     * The passages of one part: every passage of the pack when it holds no more than one call gets, otherwise the
     * {@link SectionAssignment#getPassagesPerCall() passages per call} that cover the most content words of the
     * part's key points (the measure of claim-check stage 2), passages no earlier part took first, ties in pack
     * order (the pack is ranked by the section brief). In pack order, with the pack's numbers.
     *
     * @param taken the numbers earlier parts took; this part's numbers are added
     */
    static List<EvidencePassage> passagesFor(SectionAssignment a, List<String> partPoints, Set<Integer> taken,
                                             ClaimCarryCheck measure) {
        List<EvidencePassage> pack = a.getPassages();
        int count = a.getPassagesPerCall();
        if (count <= 0 || pack.size() <= count) {
            return pack;
        }
        StringBuilder points = new StringBuilder();
        for (String point : partPoints) {
            points.append(point).append(' ');
        }
        List<String> words = measure.contentWords(points.toString());
        final Map<Integer, Double> cover = new java.util.HashMap<Integer, Double>();
        for (EvidencePassage passage : pack) {
            cover.put(passage.getNumber(), measure.overlap(words, measure.stemsOf(passage.getText())));
        }
        final Set<Integer> earlier = new HashSet<Integer>(taken);
        List<EvidencePassage> ranked = new ArrayList<EvidencePassage>(pack);
        java.util.Collections.sort(ranked, new java.util.Comparator<EvidencePassage>() {
            public int compare(EvidencePassage x, EvidencePassage y) {
                boolean xTaken = earlier.contains(x.getNumber());
                if (xTaken != earlier.contains(y.getNumber())) {
                    return xTaken ? 1 : -1;
                }
                int byCover = Double.compare(cover.get(y.getNumber()), cover.get(x.getNumber()));
                return byCover != 0 ? byCover : Integer.compare(x.getNumber(), y.getNumber());
            }
        });
        List<EvidencePassage> chosen = new ArrayList<EvidencePassage>(ranked.subList(0, count));
        java.util.Collections.sort(chosen, new java.util.Comparator<EvidencePassage>() {
            public int compare(EvidencePassage x, EvidencePassage y) {
                return Integer.compare(x.getNumber(), y.getNumber());
            }
        });
        for (EvidencePassage passage : chosen) {
            taken.add(passage.getNumber());
        }
        return chosen;
    }

    /** The key-point parts a section is split in evenly ({@link SectionAssignment#partCount}), before any joins. */
    private static int partsOf(SectionAssignment a) {
        return SectionAssignment.partCount(a.getSectionWords(), a.getWordsPerCall(), a.getKeyPoints().size());
    }

    /**
     * Where the key-point parts of a section begin ({@link #parts}): one index of a key point per part and the number
     * of key points at the end. The key points are split evenly ({@link SectionAssignment#partCount}); in a bound
     * section a part after the first then joins the part before it while the passages it is given bring no direct
     * evidence that an earlier part is not given already (only leads, or direct passages an earlier part has): a
     * section gets another call only for direct evidence no call of it was offered yet. The local books of round 6
     * stayed under the length asked because each call wrote about two thirds of its target (job B9, 17.12.2026); more
     * calls of fewer words close that gap only where they bring evidence of their own. A part joins only while the
     * two hold at most {@link SectionAssignment#MAX_KEY_POINTS_PER_PART} key points together, so the call still fits
     * the writer's context.
     */
    static int[] partStarts(SectionAssignment a) {
        int count = partsOf(a);
        int n = a.getKeyPoints().size();
        List<Integer> starts = new ArrayList<Integer>();
        for (int i = 0; i <= count; i++) {
            starts.add(i * n / count);
        }
        boolean joined = a.isBound();
        while (joined && starts.size() > 2) {
            joined = false;
            Set<Integer> offered = new HashSet<Integer>();
            for (int i = 0; i + 1 < starts.size(); i++) {
                Set<Integer> given = bound(a.getKeyPointPassages(), starts.get(i), starts.get(i + 1),
                        a.getPassagesPerCall(), null);
                if (i > 0 && !bringsDirect(given, offered, a.getLeads())
                        && starts.get(i + 1) - starts.get(i - 1) <= SectionAssignment.MAX_KEY_POINTS_PER_PART) {
                    starts.remove(i);
                    joined = true;
                    break;
                }
                offered.addAll(given);
            }
        }
        int[] out = new int[starts.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = starts.get(i);
        }
        return out;
    }

    /** Whether {@code given} holds a passage that is no lead and not in {@code offered}. */
    private static boolean bringsDirect(Set<Integer> given, Set<Integer> offered, Set<Integer> leads) {
        for (Integer n : given) {
            if (!offered.contains(n) && !leads.contains(n)) {
                return true;
            }
        }
        return false;
    }

    /**
     * How many parts of an even split a bound section's writing joined to the part before them because they brought
     * no direct evidence of their own ({@link #partStarts}); 0 for one that is not bound.
     */
    public static int joinedParts(SectionAssignment a) {
        return partsOf(a) - writtenParts(a);
    }

    /** The key-point parts, one writer call each before any top-up, a section is written in ({@link #parts}). */
    public static int writtenParts(SectionAssignment a) {
        return partStarts(a).length - 1;
    }

    /**
     * The passages bound to the key points {@code from} to {@code to} (exclusive) of a bound assignment (component
     * 10): one passage of each key point in turn, each key point's in the order the binding gives (direct evidence
     * first), a passage bound to two key points once, up to {@link SectionAssignment#getPassagesPerCall()} (0 = all),
     * and never fewer than one turn for every key point of the part. Returned in pack order.
     */
    static List<EvidencePassage> boundPassages(SectionAssignment a, int from, int to) {
        Set<Integer> chosen = bound(a.getKeyPointPassages(), from, to, a.getPassagesPerCall(), null);
        List<EvidencePassage> out = new ArrayList<EvidencePassage>();
        for (Integer n : chosen) {
            EvidencePassage passage = byNumber(a, n);
            if (passage != null) {
                out.add(passage);
            }
        }
        return out;
    }

    /**
     * The pack's numbers a bound part takes ({@link #boundPassages}). A part with more key points than the cap still
     * gives each of them one turn: a key point without a passage is a question the writer is asked about with
     * nothing to say it from.
     *
     * @param reach where given, gets for each key point of the part how many of its passages, in binding order, the
     *              part went through (a passage another key point brought in counts as gone through)
     */
    private static Set<Integer> bound(List<List<Integer>> binding, int from, int to, int passagesPerCall,
                                      int[] reach) {
        int cap = passagesPerCall <= 0 ? 0 : Math.max(passagesPerCall, to - from);
        Set<Integer> chosen = new java.util.TreeSet<Integer>();
        boolean more = true;
        for (int round = 0; more && (cap <= 0 || chosen.size() < cap); round++) {
            more = false;
            for (int k = from; k < to && (cap <= 0 || chosen.size() < cap); k++) {
                List<Integer> numbers = binding.get(k);
                if (round < numbers.size()) {
                    more = true;
                    chosen.add(numbers.get(round));
                    if (reach != null) {
                        reach[k] = round + 1;
                    }
                }
            }
        }
        return chosen;
    }

    /**
     * For each part ({@link #parts}) the passages its top-ups may add ({@link TopUpCriteria#getNewPassages()}): the
     * direct evidence bound to the part's key points that no part of the section is given, one of each key point in
     * turn in binding order, a passage of two key points once (to the first part that has it), at most as many as the
     * part's top-ups may add in all. Leads ({@link SectionAssignment#getLeads()}) are never added. Empty lists for a
     * section that is not bound or whose top-ups add nothing new.
     */
    static List<List<EvidencePassage>> reserves(SectionAssignment a, List<SectionAssignment> parts) {
        List<List<EvidencePassage>> out = new ArrayList<List<EvidencePassage>>();
        TopUpCriteria criteria = a.getTopUp();
        int cap = criteria.getNewPassages() * criteria.getMaxCalls();
        boolean none = !a.isBound() || cap <= 0 || criteria.getMinShare() <= 0
                || a.getCitationFormat() == CitationFormat.SENTENCE_TAGS;
        Set<Integer> claimed = new HashSet<Integer>();
        for (SectionAssignment part : parts) {
            for (EvidencePassage passage : part.getPassages()) {
                claimed.add(passage.getNumber());
            }
        }
        int to = 0;
        for (SectionAssignment part : parts) {
            int from = to;
            to = from + part.getKeyPoints().size();
            List<EvidencePassage> reserve = new ArrayList<EvidencePassage>();
            if (!none) {
                boolean more = true;
                for (int round = 0; more && reserve.size() < cap; round++) {
                    more = false;
                    for (int k = from; k < to && reserve.size() < cap; k++) {
                        List<Integer> numbers = a.getKeyPointPassages().get(k);
                        if (round < numbers.size()) {
                            more = true;
                            Integer number = numbers.get(round);
                            EvidencePassage passage = byNumber(a, number);
                            if (passage != null && !a.getLeads().contains(number) && claimed.add(number)) {
                                reserve.add(passage);
                            }
                        }
                    }
                }
            }
            out.add(reserve);
        }
        return out;
    }

    /**
     * For each key point of a bound assignment, how many of its passages, in the order its binding gives them, the
     * part that writes it is given ({@link #parts}, {@link #boundPassages}); all zero for one that is not bound. So
     * the plan can put the passages of a key point in the order they are to be read before the pack is cut.
     */
    public static int[] boundReach(SectionAssignment a) {
        int[] reach = new int[a.getKeyPoints().size()];
        if (!a.isBound()) {
            return reach;
        }
        int[] starts = partStarts(a);
        for (int i = 0; i + 1 < starts.length; i++) {
            bound(a.getKeyPointPassages(), starts[i], starts[i + 1], a.getPassagesPerCall(), reach);
        }
        return reach;
    }

    /**
     * The pack's numbers each part of a bound assignment is given ({@link #parts}), part by part in pack order; empty
     * for one that is not bound. So a report can say how much of a section's pack its writer saw.
     */
    public static List<List<Integer>> boundNumbers(SectionAssignment a) {
        List<List<Integer>> out = new ArrayList<List<Integer>>();
        if (!a.isBound()) {
            return out;
        }
        int[] starts = partStarts(a);
        for (int i = 0; i + 1 < starts.length; i++) {
            out.add(new ArrayList<Integer>(bound(a.getKeyPointPassages(), starts[i], starts[i + 1],
                    a.getPassagesPerCall(), null)));
        }
        return out;
    }

    /**
     * Whether the passages are numbered {@code [1]..[m]} in their order; a bound part's choice keeps the pack's
     * numbers, so it is written like a part of several and its markers go back to them.
     */
    static boolean consecutive(List<EvidencePassage> passages) {
        for (int i = 0; i < passages.size(); i++) {
            if (passages.get(i).getNumber() != i + 1) {
                return false;
            }
        }
        return true;
    }

    /** The passages numbered {@code [1]..[m]} in their order, as one call's prompt lists them. */
    static List<EvidencePassage> numbered(List<EvidencePassage> passages) {
        List<EvidencePassage> out = new ArrayList<EvidencePassage>();
        for (EvidencePassage p : passages) {
            out.add(p.withNumber(out.size() + 1));
        }
        return out;
    }

    /** A part's markers {@code [i]} as the numbers of {@code packed.get(i - 1)}; other numbers stay. */
    static String renumber(String text, List<EvidencePassage> packed) {
        if (text == null || text.isEmpty()) {
            return text == null ? "" : text;
        }
        java.util.regex.Matcher m = CitationValidator.MARKER.matcher(text);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            List<String> numbers = new ArrayList<String>();
            for (String n : m.group(1).split("[,;]")) {
                int local = Integer.parseInt(n.trim());
                numbers.add(String.valueOf(local >= 1 && local <= packed.size()
                        ? packed.get(local - 1).getNumber() : local));
            }
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement("[" + String.join(", ", numbers)
                    + "]"));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** The words of an answer outside the sentences an error names; each sentence counts once. */
    static int supportedWords(CitationValidator.Result result, List<ClaimFlag> errors) {
        int words = result.wordCount();
        Set<String> counted = new HashSet<String>();
        for (ClaimFlag error : errors) {
            if (counted.add(CitationValidator.pointKey(error.getSentence()))) {
                String plain = CitationValidator.MARKER.matcher(error.getSentence()).replaceAll(" ").trim();
                words -= plain.isEmpty() ? 0 : plain.split("\\s+").length;
            }
        }
        return Math.max(0, words);
    }

    private static String lastSentences(String text) {
        List<CitationValidator.Sentence> s = CitationValidator.sentences(text.replace('\n', ' '));
        StringBuilder sb = new StringBuilder();
        for (int i = Math.max(0, s.size() - 3); i < s.size(); i++) {
            sb.append(sb.length() == 0 ? "" : " ").append(s.get(i).plainText());
        }
        return sb.toString();
    }

    private static final class Checked {
        final CitationValidator.Result result;
        final List<ClaimFlag> unsupported;

        Checked(CitationValidator.Result result, List<ClaimFlag> unsupported) {
            this.result = result;
            this.unsupported = unsupported;
        }

        List<ClaimFlag> flags() {
            List<ClaimFlag> all = new ArrayList<ClaimFlag>(result.getFlags());
            all.addAll(unsupported);
            return all;
        }

        /** What the repair lists: uncited sentences, unsupported numbers and quotes, and a source's voice. */
        List<ClaimFlag> repairable() {
            List<ClaimFlag> out = new ArrayList<ClaimFlag>();
            for (ClaimFlag f : flags()) {
                if (f.getKind() != ClaimFlag.Kind.UNCITED_PARAGRAPH) {
                    out.add(f);
                }
            }
            return out;
        }
    }
}
