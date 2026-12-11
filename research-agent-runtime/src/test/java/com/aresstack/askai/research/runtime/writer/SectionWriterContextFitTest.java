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
        Chat chat = new Chat().answer(uncited.toString()).answer("Repariert [1].");
        List<String> log = new ArrayList<String>();
        SectionDraft draft = new SectionWriter(chat, log::add).withContext(context).write(a);

        assertEquals("no repair call", 1, chat.requests.size());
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
