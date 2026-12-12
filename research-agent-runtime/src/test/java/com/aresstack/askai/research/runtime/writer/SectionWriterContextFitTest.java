package com.aresstack.askai.research.runtime.writer;

import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.ModelCallMetrics;
import org.junit.Test;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * The fit check of every writer call (the Architekt's decision of 12.12.2026 after job B4): a call that does not fit
 * the writer's context with its answer budget is shortened in a fixed order (memory lines, the longest passage texts
 * down to a floor, the text of the earlier parts, passages that are no key point's first), the log names the call and
 * what was cut, and the draft carries it. A continuation, repair or top-up that does not fit even then is not sent.
 */
public class SectionWriterContextFitTest {

    /** A transport that answers in order, records every request and names a context of its bound model. */
    static final class Chat implements MainModelChat {
        final Deque<MainModelChatResult> answers = new ArrayDeque<MainModelChatResult>();
        final List<List<ChatMessage>> requests = new ArrayList<List<ChatMessage>>();
        int context;

        Chat answer(String text) {
            answers.add(MainModelChatResult.ok(text, ModelCallMetrics.builder().doneReason("stop").build()));
            return this;
        }

        Chat cutOff(String text) {
            answers.add(MainModelChatResult.ok(text, ModelCallMetrics.builder().doneReason("length").build()));
            return this;
        }

        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            requests.add(new ArrayList<ChatMessage>(messages));
            return answers.isEmpty() ? MainModelChatResult.failure(MainModelChatResult.Status.INVALID_RESPONSE,
                    "no scripted answer") : answers.poll();
        }

        @Override
        public int contextTokens() {
            return context;
        }

        public String modelName() {
            return "slot phase.draft.writer";
        }
    }

    /** Sentences about {@code word} up to at least {@code chars} characters. */
    static String sentences(int chars, String word) {
        StringBuilder sb = new StringBuilder();
        int i = 0;
        while (sb.length() < chars) {
            sb.append(sb.length() == 0 ? "" : " ").append("Satz ").append(++i).append(" nennt ").append(word)
                    .append(" mit einigen weiteren Wörtern für die Länge.");
        }
        return sb.toString();
    }

    static EvidencePassage passage(int n, int chars) {
        return passage(n, chars, "Lärm");
    }

    static EvidencePassage passage(int n, int chars, String word) {
        return new EvidencePassage(n, "src-" + n, "sha-" + n, "p-" + n, "Passage " + n + ". " + sentences(chars, word));
    }

    static SectionAssignment.Builder section(EvidencePassage... passages) {
        return SectionAssignment.builder("s1").title("Lärm").brief("Wie laut es ist")
                .keyPoints(Collections.singletonList("Lärm")).passages(Arrays.asList(passages))
                .bookLanguage("German").wordsPerCall(450).answerTokens(1200);
    }

    static int tokens(List<ChatMessage> request, SectionAssignment a) {
        return SectionWriterPrompt.estimatedTokens(request) + a.getAnswerTokens();
    }

    static int firstCall(SectionAssignment a) {
        return tokens(SectionWriterPrompt.first(a), a);
    }

    /** The user prompt of a request: the one with the passages. */
    static String prompt(List<ChatMessage> request) {
        return request.get(1).getContent();
    }

    /** The text the prompt shows of passage {@code n}. */
    static String shown(String prompt, int n) {
        Matcher m = Pattern.compile("\\[" + n + "\\] \"\"\"(.*?)\"\"\"", Pattern.DOTALL).matcher(prompt);
        return m.find() ? m.group(1) : null;
    }

    /** The same assignment with every passage at most {@code chars} long, as the fit check cuts it. */
    static SectionAssignment cutTo(SectionAssignment a, int chars) {
        List<EvidencePassage> cut = new ArrayList<EvidencePassage>();
        for (EvidencePassage p : a.getPassages()) {
            cut.add(new EvidencePassage(p.getNumber(), p.getSourceId(), p.getSourceChecksum(), p.getPassageId(),
                    PromptFit.cut(p.getText(), chars, false), p.getNote()));
        }
        return a.toBuilder().passages(cut).build();
    }

    @Test
    public void aCallThatFitsIsSentAsItWas() {
        SectionAssignment a = SectionWriterTest.assignment(6);
        Chat plain = new Chat().answer("Die Rate stieg auf 15,5 % [1].");
        Chat fitted = new Chat().answer("Die Rate stieg auf 15,5 % [1].");
        SectionDraft before = new SectionWriter(plain, null).write(a);
        SectionDraft after = new SectionWriter(fitted, null).withContext(8192).write(a);
        assertEquals(contents(plain.requests), contents(fitted.requests));
        assertEquals(before.getPromptHash(), after.getPromptHash());
        assertTrue(after.getContextCuts().isEmpty());
    }

    @Test
    public void memoryLinesGoFirstTheOutlookBeforeTheLinesOnThisSection() {
        String first = "- Schon beantwortet in „Abschnitt A“ (darauf verweisen, nicht wiederholen): Wie laut ist es "
                + "am Tag?";
        String outlook = "- Folgt später, hier nicht vorwegnehmen: „Abschnitt Z“ (Was kostet die Umstellung auf "
                + "leisere Geräte?)";
        StringBuilder synopsis = new StringBuilder(first);
        for (int i = 1; i <= 4; i++) {
            synopsis.append("\n- Schon zitiert in „Abschnitt ").append(i).append("“: [").append(i)
                    .append("] (ihre Aussage nicht wiederholen, nur Neues daraus)");
        }
        synopsis.append('\n').append(outlook);
        SectionAssignment a = section(passage(1, 1200), passage(2, 1200), passage(3, 1200))
                .synopsis(synopsis.toString())
                .glossary(Arrays.asList("ABC: eine lange Form", "DEF: eine andere lange Form"))
                .previousDigest("Erster Satz des Endes. Zweiter Satz des Endes. Dritter Satz des Endes.").build();
        int context = firstCall(a) - 50;
        Chat chat = new Chat().answer("Es ist laut [1].");
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).withContext(context).write(a);

        assertTrue(tokens(chat.requests.get(0), a) + " of " + context, tokens(chat.requests.get(0), a) <= context);
        String prompt = prompt(chat.requests.get(0));
        for (EvidencePassage p : a.getPassages()) {
            assertEquals("the passages stay whole", p.getText(), shown(prompt, p.getNumber()));
        }
        assertFalse("the outlook stands last and goes first", prompt.contains("Abschnitt Z"));
        assertTrue(prompt.contains("Wie laut ist es am Tag?"));
        assertTrue("the glossary and the previous end stay", prompt.contains("ABC: eine lange Form")
                && prompt.contains("Erster Satz des Endes."));
        ContextCut cut = draft.getContextCuts().get(0);
        assertEquals("first", cut.getCall());
        assertTrue(cut.describe(), cut.getMemoryLeftOut() >= 1 && cut.getMemoryLeftOut() <= 3);
        assertTrue(cut.getShortened().isEmpty() && cut.getLeftOut().isEmpty() && cut.isFits() && cut.isSent());
        assertTrue(log.toString(), log.toString().contains("section s1: the first call did not fit the writer's "
                + "context of " + context + " tokens"));
        assertTrue(log.toString(), log.toString().contains("memory lines; now "));
    }

    @Test
    public void theLongestPassagesLoseMostAndAShortOneNothing() {
        SectionAssignment a = section(passage(1, 3000), passage(2, 2000), passage(3, 700), passage(4, 300)).build();
        int context = firstCall(a) - 600;
        Chat chat = new Chat().answer("Es ist laut [1].");
        SectionDraft draft = new SectionWriter(chat, null).withContext(context).write(a);

        String prompt = prompt(chat.requests.get(0));
        assertTrue(tokens(chat.requests.get(0), a) <= context);
        ContextCut cut = draft.getContextCuts().get(0);
        assertEquals(Arrays.asList(1, 2), cut.getShortened());
        assertTrue(cut.getLeftOut().isEmpty());
        assertTrue(cut.getPassageChars() + "", cut.getPassageChars() >= PromptFit.FLOOR_CHARS
                && cut.getPassageChars() < 2000);
        for (int n = 1; n <= 2; n++) {
            String text = shown(prompt, n);
            assertTrue("its start: " + text, text.startsWith("Passage " + n + ". Satz 1 nennt"));
            assertTrue(text.length() + " of " + cut.getPassageChars(), text.length() <= cut.getPassageChars() + 2);
        }
        assertEquals(a.getPassages().get(2).getText(), shown(prompt, 3));
        assertEquals(a.getPassages().get(3).getText(), shown(prompt, 4));
        assertEquals("the checks read the full texts", a.getPassages().get(0), draft.getCitations().get(1));
    }

    @Test
    public void passagesAreLeftOutOnlyBelowTheFloorAndNeverAKeyPointsFirstPassage() {
        List<EvidencePassage> pack = new ArrayList<EvidencePassage>();
        for (int i = 1; i <= 6; i++) {
            pack.add(passage(i, 2000));
        }
        SectionAssignment a = SectionAssignment.builder("s1").title("Lärm").keyPoints(Arrays.asList("Tag", "Nacht"))
                .passages(pack).keyPointPassages(Arrays.asList(Arrays.asList(1, 2, 3), Arrays.asList(4, 5, 6)))
                .bookLanguage("German").wordsPerCall(450).answerTokens(1200).build();
        int context = firstCall(cutTo(a, PromptFit.FLOOR_CHARS)) - 200;
        Chat chat = new Chat().answer("Am Tag ist es laut [1]. In der Nacht auch [4].");
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).withContext(context).write(a);

        String prompt = prompt(chat.requests.get(0));
        assertTrue(tokens(chat.requests.get(0), a) + " of " + context, tokens(chat.requests.get(0), a) <= context);
        assertTrue("each key point keeps its first passage", shown(prompt, 1) != null && shown(prompt, 4) != null);
        ContextCut cut = draft.getContextCuts().get(0);
        assertFalse(cut.describe(), cut.getLeftOut().isEmpty());
        assertEquals("the last one first", Integer.valueOf(6), cut.getLeftOut().get(0));
        assertFalse(cut.getLeftOut().contains(1) || cut.getLeftOut().contains(4));
        for (Integer n : cut.getLeftOut()) {
            assertEquals(null, shown(prompt, n));
        }
        assertTrue("the passages that stay get back what fits: " + cut.getPassageChars(),
                cut.getPassageChars() == 0 || cut.getPassageChars() >= PromptFit.FLOOR_CHARS);
        assertTrue(log.toString(), log.toString().contains("left out passages [6]")
                || log.toString().contains("left out passages [6, "));
        assertTrue(draft.getText().contains("[4]"));
    }

    @Test
    public void aRepairThatDoesNotFitIsNotSentAndTheFirstAnswerStays() {
        SectionAssignment a = section(passage(1, 200), passage(2, 200)).build();
        StringBuilder uncited = new StringBuilder();
        for (int i = 1; i <= 13; i++) {
            uncited.append(i == 1 ? "" : " ").append("Ohne Beleg steht hier der lange Satz Nummer ").append(i)
                    .append(", der von vielen Dingen erzählt, die keine Passage sagt, und der deshalb in der "
                            + "Liste der Fehler mit seinem ganzen Wortlaut auftaucht, was die Reparatur lang macht.");
        }
        uncited.append(" Es ist laut [1].");
        int context = firstCall(a) + 40;
        Chat chat = new Chat().answer(uncited.toString()).answer("Wieder ohne Beleg.");
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).withContext(context).write(a);

        // no repair call; no sentence of the answer is without an error, so the shorter second attempt that asks
        // for a citation in every sentence is sent (A18), and its uncited answer leaves the first one standing
        assertEquals("no repair call", 2, chat.requests.size());
        assertTrue(log.toString(), log.toString().contains("a second attempt that cites every sentence"));
        assertEquals(1, draft.getSecondAttempts());
        assertTrue(draft.isOk());
        assertTrue(draft.getText().contains("Ohne Beleg steht hier"));
        ContextCut cut = draft.getContextCuts().get(0);
        assertEquals("repair", cut.getCall());
        assertFalse(cut.isFits() || cut.isSent());
        assertEquals("the passage that answers the key point stays", Collections.singletonList(2), cut.getLeftOut());
        assertTrue(log.toString(), log.toString().contains("not sent")
                && log.toString().contains("no repair, its call does not fit"));
    }

    @Test
    public void aContinuationThatDoesNotFitIsNotSentAndTheTextUpToItsLastSentenceStays() {
        SectionAssignment a = section(passage(1, 200)).build();
        StringBuilder long_ = new StringBuilder();
        for (int i = 1; i <= 12; i++) {
            long_.append(i == 1 ? "" : " ").append("Am Messpunkt ").append(i).append(" ist es am Tag und in der "
                    + "Nacht laut, so laut, dass die Anwohner sich beschweren und die Stadt misst [1].");
        }
        String cutText = long_.toString();
        int context = firstCall(a) + 100;
        Chat chat = new Chat().cutOff(cutText + " Danach kam ein").answer("Rückgang [1].");
        SectionDraft draft = new SectionWriter(chat, null).withContext(context).write(a);

        assertEquals(1, chat.requests.size());
        assertEquals(cutText, draft.getText());
        ContextCut cut = draft.getContextCuts().get(0);
        assertEquals("continuation", cut.getCall());
        assertFalse(cut.isSent());
    }

    @Test
    public void theBoundModelsContextCountsAndTheSmallerOneWins() {
        SectionAssignment a = section(passage(1, 3000), passage(2, 3000)).build();
        int full = firstCall(a);
        Chat chat = new Chat().answer("Es ist laut [1].");
        chat.context = full - 300;
        SectionDraft draft = new SectionWriter(chat, null).write(a);
        assertEquals(full - 300, draft.getContextCuts().get(0).getContext());

        Chat smaller = new Chat().answer("Es ist laut [1].");
        smaller.context = full + 1000;
        draft = new SectionWriter(smaller, null).withContext(full - 500).write(a);
        assertEquals(full - 500, draft.getContextCuts().get(0).getContext());
        Chat bound = new Chat().answer("Es ist laut [1].");
        bound.context = full - 400;
        draft = new SectionWriter(bound, null).withContext(full + 1000).write(a);
        assertEquals(full - 400, draft.getContextCuts().get(0).getContext());

        Chat none = new Chat().answer("Es ist laut [1].");
        draft = new SectionWriter(none, null).write(a);
        assertTrue("no context known, no check", draft.getContextCuts().isEmpty());
        assertEquals(a.getPassages().get(0).getText(), shown(prompt(none.requests.get(0)), 1));
    }

    @Test
    public void sentenceTagsShowOnlyWholeSentencesSoEveryTagMapsBack() {
        SectionAssignment a = section(passage(1, 3000), passage(2, 3000)).citationFormat(CitationFormat.SENTENCE_TAGS)
                .build();
        SentenceTags all = SentenceTags.of(a.getPassages());
        Matcher firstTag = Pattern.compile("<([0-9a-f]{8})>").matcher(all.tagged(1));
        assertTrue(firstTag.find());
        int context = firstCall(a) - 700;
        Chat chat = new Chat().answer("Es ist laut [<" + firstTag.group(1) + ">].");
        SectionDraft draft = new SectionWriter(chat, null).withContext(context).write(a);

        String prompt = prompt(chat.requests.get(0));
        assertTrue(tokens(chat.requests.get(0), a) <= context);
        Set<String> known = new HashSet<String>();
        Matcher tags = Pattern.compile("<([0-9a-f]{8})>").matcher(all.tagged(1) + all.tagged(2));
        while (tags.find()) {
            known.add(tags.group(1));
        }
        Matcher shownTags = Pattern.compile("<([0-9a-f]{8})>").matcher(prompt);
        int count = 0;
        while (shownTags.find()) {
            assertTrue(shownTags.group(1), known.contains(shownTags.group(1)));
            count++;
        }
        assertTrue(count > 0 && count < known.size());
        assertTrue(draft.getStrippedMarkers().toString(), draft.getStrippedMarkers().isEmpty());
        assertEquals("Es ist laut [1].", draft.getText());
    }

    @Test
    public void aPartsCutNamesThePartAndThePacksNumbers() {
        List<EvidencePassage> pack = new ArrayList<EvidencePassage>();
        for (int i = 1; i <= 6; i++) {
            pack.add(passage(i, 2000));
        }
        SectionAssignment a = SectionAssignment.builder("s1").title("Lärm").keyPoints(Arrays.asList("Tag", "Nacht"))
                .passages(pack).keyPointPassages(Arrays.asList(Arrays.asList(1, 2, 3), Arrays.asList(4, 5, 6)))
                .bookLanguage("German").sectionWords(900).wordsPerCall(450).answerTokens(1200).build();
        List<SectionAssignment> parts = SectionWriter.parts(a);
        assertEquals(2, parts.size());
        int context = Math.min(firstCall(cutTo(parts.get(0), PromptFit.FLOOR_CHARS)),
                firstCall(cutTo(parts.get(1), PromptFit.FLOOR_CHARS))) - 150;
        String carried = "Satz 1 nennt Lärm mit einigen weiteren Wörtern für die Länge [1].";
        Chat chat = new Chat().answer(carried).answer(carried.replace("Satz 1", "Satz 2"));
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).withContext(context).write(a);

        assertTrue(draft.getFailure() + " " + log, draft.isOk());
        assertEquals(2, draft.getContextCuts().size());
        ContextCut later = draft.getContextCuts().get(1);
        assertEquals("part 2 of 2", later.getPart());
        assertFalse(later.getLeftOut().isEmpty());
        assertTrue("pack numbers, never the key point's first: " + later.getLeftOut(),
                Arrays.asList(5, 6).containsAll(later.getLeftOut()));
        assertEquals("part 1 of 2", draft.getContextCuts().get(0).getPart());
        assertTrue(Arrays.asList(2, 3).containsAll(draft.getContextCuts().get(0).getLeftOut()));
        assertTrue(log.toString(), log.toString().contains("the first call of part 2 of 2 did not fit"));
        assertTrue("the second part's [1] is the pack's [4]", draft.getText().contains("[4]"));
        for (List<ChatMessage> request : chat.requests) {
            assertTrue(tokens(request, a) <= context);
        }
    }

    @Test
    public void aCutEndsAfterASentenceInTheSecondHalfElseAtAWord() {
        assertEquals("Eins zwei drei. Vier fünf sechs.",
                PromptFit.cut("Eins zwei drei. Vier fünf sechs. Sieben acht neun.", 35, false));
        assertEquals("Eins zwei drei vier fünf …",
                PromptFit.cut("Eins zwei drei vier fünf sechs sieben acht neun.", 27, false));
        assertEquals("a text that fits stays as it is", "Kurz.", PromptFit.cut("Kurz.", 35, false));
        assertEquals("Eins zwei drei. Vier fünf sechs.",
                PromptFit.cut("Eins zwei drei. Vier fünf sechs. Sieben acht neun.", 40, true));
        assertEquals("a first sentence longer than the cut stays whole", "Eins zwei drei vier fünf sechs.",
                PromptFit.cut("Eins zwei drei vier fünf sechs. Sieben.", 10, true));
    }

    @Test
    public void anUnboundKeyPointKeepsThePassageThatCoversItBest() {
        SectionAssignment a = SectionAssignment.builder("s1").title("Umwelt")
                .keyPoints(Arrays.asList("Staub auf Baustellen", "Lärm in der Nacht"))
                .passages(Arrays.asList(passage(1, 300, "Wetter"), passage(2, 300, "Lärm in der Nacht"),
                        passage(3, 300, "Staub auf Baustellen")))
                .bookLanguage("German").wordsPerCall(450).answerTokens(1200).build();
        assertEquals(new java.util.TreeSet<Integer>(Arrays.asList(2, 3)),
                SectionWriter.firstPassages(a, 0, 1, a.getPassages()));
        assertEquals(Collections.singleton(3), SectionWriter.firstPassages(a.toBuilder().sectionWords(900).build(),
                0, 2, a.getPassages()));
    }

    // ------------------------------------------------------------------- the review of the fit check (12.12.2026)

    /** Words without a sentence end, up to at least {@code chars} characters. */
    static String words(int chars) {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < chars) {
            sb.append(sb.length() == 0 ? "" : " ").append("Wort");
        }
        return sb.toString();
    }

    @Test
    public void aCutKeepsTheFloorWhenTheOnlySentenceEndLiesBelowIt() {
        String early = "Erster Satz " + words(330) + ".";
        String text = early + " " + words(900) + " und ein Ende.";
        String cut = PromptFit.cut(text, 600, false);
        assertTrue(cut.length() + ": " + cut, cut.length() >= PromptFit.FLOOR_CHARS && cut.length() <= 602);
        assertTrue("at a word", cut.endsWith(" …"));
        String later = early + " " + words(200) + " Ende.";
        assertTrue(later.length() >= PromptFit.FLOOR_CHARS && later.length() < 600);
        assertEquals("a sentence end at the floor or later still ends the cut", later,
                PromptFit.cut(later + " " + words(900) + ".", 600, false));

        String heading = "Überschrift.";
        String tagged = heading + " Ein langer Satz " + words(800) + ". Ein dritter Satz.";
        String whole = PromptFit.cut(tagged, 600, true);
        assertTrue("the sentence that crosses the floor stays: " + whole.length(),
                whole.startsWith(heading + " Ein langer Satz") && whole.length() >= PromptFit.FLOOR_CHARS
                        && !whole.contains("dritter"));
        String address = early + " unter https://www." + "a".repeat(170) + ".gov.example/seite " + words(600) + ".";
        String through = PromptFit.cut(address, 500, false);
        assertTrue("a long token is cut through, the floor holds: " + through.length(),
                through.length() >= PromptFit.FLOOR_CHARS && through.length() <= 502);
        assertEquals("below the floor the old rule", "Eins zwei drei vier fünf sechs.",
                PromptFit.cut("Eins zwei drei vier fünf sechs. Sieben.", 10, true));
    }

    @Test
    public void onlyAPassageTheCutChangedCountsAsShortened() {
        String spaced = sentences(540, "Lärm").replace(" ", "  ");
        assertTrue(spaced.length() + " " + sentences(540, "Lärm").length(), spaced.length() > 600
                && sentences(540, "Lärm").length() <= 600);
        assertFalse("only its spaces", PromptFit.shortens(spaced, 600, false));
        String two = "Ein Satz " + words(290) + ". Noch ein Satz " + words(290) + ".";
        assertTrue(two.length() > 550);
        assertFalse("both sentences stay to keep the floor", PromptFit.shortens(two, 550, true));
        assertTrue(PromptFit.shortens(sentences(2000, "Lärm"), 600, false));
        assertTrue(PromptFit.shortens(sentences(2000, "Lärm"), 600, true));
    }

    @Test
    public void thePreviousEndLosesWholeSentencesAnAbbreviationStaysInItsSentence() {
        SectionAssignment a = section(passage(1, 200))
                .previousDigest("Das gilt z. B. für Balkone mit vielen Geräten. Zweiter Satz des Endes. "
                        + "Dritter Satz.")
                .build();
        java.util.function.Function<SectionAssignment, List<ChatMessage>> build = x -> Arrays.asList(
                ChatMessage.system("Regeln."), ChatMessage.user(x.getPreviousDigest()));
        int full = tokens(build.apply(a), a);
        PromptFit.Fitted fitted = PromptFit.fit(a, build, "first", "", full - 3, Collections.<Integer>emptySet());
        assertEquals("Zweiter Satz des Endes. Dritter Satz.", fitted.assignment.getPreviousDigest());
        assertEquals(1, fitted.cut.getMemoryLeftOut());
    }

    @Test
    public void theOtherPartsPlanLinesAreClippedAndThisPartsStayWhole() {
        String written = "Wie laut es in der Nacht an den großen Straßen der Stadt ist, wenn die Lastwagen fahren "
                + "und die Anwohner nicht schlafen können, gemessen an vielen Punkten";
        String own = "Was die Stadt gegen den Lärm der Lastwagen in der Nacht tun kann, mit allen Mitteln";
        String later = "Was die Umstellung auf leisere Lastwagen kostet und wer sie bezahlt, die Stadt, die "
                + "Spediteure oder die Bürger, und in welchen Jahren sie kommt, mit allen Zahlen";
        SectionAssignment a = section(passage(1, 300)).build().inSection(new SectionAssignment.PartContext(1, 3,
                Arrays.asList(written + " - already written", own + SectionWriter.THIS_PART,
                        later + " - a later part"), ""));
        int context = firstCall(a) - 30;
        PromptFit.Fitted fitted = PromptFit.fit(a, SectionWriterPrompt::first, "first", "part 2 of 3", context,
                Collections.<Integer>emptySet());

        assertTrue(fitted.cut.describe(), fitted.fits());
        String prompt = prompt(fitted.messages);
        assertTrue("this part's key point stays whole", prompt.contains("- " + own + " - this part\n"));
        assertFalse(prompt.contains(written) || prompt.contains(later));
        int clipped = fitted.cut.getPlanLineChars();
        assertTrue(clipped + "", clipped >= PromptFit.PLAN_FLOOR_CHARS && clipped < later.length());
        assertTrue(prompt, prompt.contains("- Wie laut es in der Nacht") && prompt.contains("- already written\n")
                && prompt.contains("- a later part\n"));
        assertTrue(fitted.cut.describe(), fitted.cut.describe().contains("clipped the plan lines of the other "
                + "parts to " + clipped + " characters"));
        assertEquals("the passage stays whole", a.getPassages().get(0).getText(), shown(prompt, 1));
    }

    @Test
    public void aFailedSectionKeepsTheCutsItsCallsTook() {
        SectionAssignment one = section(passage(1, 3000), passage(2, 3000)).build();
        SectionDraft failed = new SectionWriter(new Chat(), null).withContext(firstCall(one) - 300).write(one);
        assertFalse(failed.isOk());
        assertEquals(1, failed.getContextCuts().size());
        assertTrue(failed.getContextCuts().get(0).isSent());

        List<EvidencePassage> pack = new ArrayList<EvidencePassage>();
        for (int i = 1; i <= 6; i++) {
            pack.add(passage(i, 2000));
        }
        SectionAssignment two = SectionAssignment.builder("s1").title("Lärm").keyPoints(Arrays.asList("Tag", "Nacht"))
                .passages(pack).keyPointPassages(Arrays.asList(Arrays.asList(1, 2, 3), Arrays.asList(4, 5, 6)))
                .bookLanguage("German").sectionWords(900).wordsPerCall(450).answerTokens(1200).build();
        List<SectionAssignment> parts = SectionWriter.parts(two);
        int context = Math.min(firstCall(cutTo(parts.get(0), PromptFit.FLOOR_CHARS)),
                firstCall(cutTo(parts.get(1), PromptFit.FLOOR_CHARS))) - 150;
        Chat chat = new Chat().answer("Satz 1 nennt Lärm mit einigen weiteren Wörtern für die Länge [1].");
        SectionDraft second = new SectionWriter(chat, null).withContext(context).write(two);
        assertFalse("the second part has no answer", second.isOk());
        assertEquals(2, second.getContextCuts().size());
        assertEquals("part 2 of 2", second.getContextCuts().get(1).getPart());
    }

    @Test
    public void aTopUpThatWouldShowNoUncitedPassageIsNotSent() {
        List<EvidencePassage> pack = new ArrayList<EvidencePassage>();
        for (int i = 1; i <= 4; i++) {
            pack.add(passage(i, 2000));
        }
        SectionAssignment a = SectionAssignment.builder("s1").title("Lärm").keyPoints(Arrays.asList("Tag", "Nacht"))
                .passages(pack).keyPointPassages(Arrays.asList(Arrays.asList(1, 3), Arrays.asList(2, 4)))
                .bookLanguage("German").wordsPerCall(450).answerTokens(1200).topUp(new TopUpCriteria(0.85, 2))
                .build();
        String answer = "Satz 1 nennt Lärm mit einigen weiteren Wörtern für die Länge [1]. Satz 2 nennt Lärm mit "
                + "einigen weiteren Wörtern für die Länge [2].";
        // the top-up with the key points' first passages at the floor fits; with a third passage it would not
        List<EvidencePassage> kept = cutTo(a, PromptFit.FLOOR_CHARS).getPassages().subList(0, 2);
        SectionAssignment two = a.toBuilder().passages(kept)
                .keyPointPassages(Arrays.asList(Arrays.asList(1), Arrays.asList(2))).build();
        int context = tokens(SectionWriterPrompt.topUp(two, answer, Collections.<Integer>emptyList(), 400), a) + 10;
        assertTrue("the first call is over with every passage at the floor",
                firstCall(cutTo(a, PromptFit.FLOOR_CHARS)) > context);
        Chat chat = new Chat().answer(answer);
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).withContext(context).write(a);

        assertEquals("no top-up call: " + log, 1, chat.requests.size());
        assertTrue(log.toString(), log.toString().contains("no top-up, the fit to the writer's context left out "
                + "every uncited passage"));
        assertEquals(answer, draft.getText());
        ContextCut topUp = draft.getContextCuts().get(draft.getContextCuts().size() - 1);
        assertEquals("top-up", topUp.getCall());
        assertTrue(topUp.describe(), topUp.isFits() && !topUp.isSent() && topUp.describe().endsWith(", not sent"));
    }

    @Test
    public void aTopUpThatIsNotSentLeavesNoPassageOutOfTheReport() {
        SectionAssignment a = SectionAssignment.builder("s1").title("Lärm").keyPoints(Arrays.asList("Tag"))
                .passages(Arrays.asList(passage(1, 2000), passage(2, 2000)))
                .keyPointPassages(Collections.singletonList(Arrays.asList(1, 2))).bookLanguage("German")
                .wordsPerCall(450).answerTokens(1200).topUp(new TopUpCriteria(0.85, 2)).build();
        String answer = "Satz 1 nennt Lärm mit einigen weiteren Wörtern für die Länge [1].";
        // the top-up does not fit with both passages at the floor; the first call does, so it shows both
        int context = tokens(SectionWriterPrompt.topUp(cutTo(a, PromptFit.FLOOR_CHARS), answer,
                Collections.singletonList(2), 400), a) - 20;
        Chat chat = new Chat().answer(answer);
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).withContext(context).write(a);

        assertEquals("no top-up call: " + log, 1, chat.requests.size());
        assertTrue("the first call shows both", shown(prompt(chat.requests.get(0)), 2) != null);
        ContextCut topUp = draft.getContextCuts().get(draft.getContextCuts().size() - 1);
        assertEquals("top-up", topUp.getCall());
        assertEquals(Collections.singletonList(2), topUp.getLeftOut());
        assertFalse(topUp.isSent());
        ContextCut.Totals totals = ContextCut.totals(draft.getContextCuts());
        assertEquals("the only call sent left nothing out", 0, totals.leftOut);
        assertEquals(0, totals.tooLarge);
    }

    @Test
    public void theReportCountsWhatACallLostOnlyWhenItWasSent() {
        ContextCut first = new ContextCut("first", "", 8192, 8500, 8100, 2, 900, Arrays.asList(1, 2),
                Collections.singletonList(5), false, 0, true, true);
        ContextCut repair = new ContextCut("repair", "", 8192, 9900, 8600, 4, 500, Arrays.asList(1, 2, 3),
                Arrays.asList(4, 5, 6), true, 0, false, true).notSent();
        ContextCut.Totals totals = ContextCut.totals(Arrays.asList(first, repair));
        assertEquals(2, totals.calls);
        assertEquals("passages [1], [2]; the repair's [3] went nowhere", 2, totals.shortened);
        assertEquals(1, totals.leftOut);
        assertEquals(2, totals.memory);
        assertEquals(1, totals.tooLarge);
    }

    private static List<List<String>> contents(List<List<ChatMessage>> requests) {
        List<List<String>> out = new ArrayList<List<String>>();
        for (List<ChatMessage> request : requests) {
            List<String> texts = new ArrayList<String>();
            for (ChatMessage message : request) {
                texts.add(message.getRole() + ":" + message.getContent());
            }
            out.add(texts);
        }
        return out;
    }
}
