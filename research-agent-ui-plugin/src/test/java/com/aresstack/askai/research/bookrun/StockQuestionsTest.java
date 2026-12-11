package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.runtime.team.ChatMessage;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.runtime.team.MainModelChatResult;
import com.aresstack.askai.research.runtime.team.ModelCallMetrics;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The questions from mission and groups and their check against mission and fence. Made-up texts (city traffic). */
public class StockQuestionsTest {

    private static final ResearchFence FENCE = new ResearchFence("Ein Sachbuch für Stadtplaner über Verkehrssicherheit "
            + "in Innenstädten.", "Nur der Verkehr in der Stadt.", Collections.singletonList("Tempo 30"),
            Collections.singletonList("Autobahnen"), "Deutschland", "");

    @Test
    public void theDraftOfAGroupShowsFenceAndPassagesAndNoConcept() {
        Answers chat = new Answers("{\"titel\":\"Tempo 30\",\"fragen\":[\"Wie wirkt Tempo 30 auf Unfälle?\","
                + "\" Wie wirkt Tempo 30 auf Unfälle? \",\"\"]}");
        StockQuestions.Drafted drafted = new StockQuestions(chat, FENCE, "de", null, null).draft("gruppe-1",
                Arrays.asList(new StockQuestions.Passage("p1", "Bericht > Unfälle", "Nach Tempo 30 sank die Zahl "
                        + "schwerer Unfälle."), new StockQuestions.Passage("p2", "", "")));

        assertEquals("Tempo 30", drafted.getTitle());
        assertEquals("the same question once, none empty", Collections.singletonList("Wie wirkt Tempo 30 auf "
                + "Unfälle?"), drafted.getQuestions());
        String prompt = chat.prompts.get(0);
        assertTrue(prompt, prompt.startsWith("Buchauftrag:\nEin Sachbuch für Stadtplaner"));
        assertTrue(prompt, prompt.contains("Ausgeschlossen:\n- Autobahnen"));
        assertTrue(prompt, prompt.contains("[1] Überschrift: Bericht > Unfälle\n\"\"\"\nNach Tempo 30 sank"));
        assertFalse("an empty passage is not shown", prompt.contains("[2]"));
        assertFalse("no concept", prompt.contains("Karte") || prompt.contains("Mindmap"));
    }

    @Test
    public void aGroupLargerThanTheContextIsAskedInParts() {
        StockQuestions questions = new StockQuestions(new Answers(), FENCE, "de",
                StockQuestions.Options.defaults().withContextTokens(3000), null);
        List<StockQuestions.Passage> passages = new ArrayList<StockQuestions.Passage>();
        for (int i = 0; i < 12; i++) {
            passages.add(new StockQuestions.Passage("p" + i, "", repeat("Ein langer Satz über den Verkehr. ", 40)));
        }
        List<List<StockQuestions.Passage>> parts = questions.parts(passages);
        assertTrue(parts.size() > 1);
        int total = 0;
        for (List<StockQuestions.Passage> part : parts) {
            assertFalse(part.isEmpty());
            total += part.size();
        }
        assertEquals("every passage in a part", 12, total);
    }

    @Test
    public void theMissionQuestionsComeFromTheFenceAlone() {
        Answers chat = new Answers("{\"titel\":\"Sichere Innenstädte\",\"fragen\":[\"Wie wirkt Tempo 30?\"]}");
        StockQuestions.Drafted demanded = new StockQuestions(chat, FENCE, "de", null, null).draftMission();

        assertEquals(Collections.singletonList("Wie wirkt Tempo 30?"), demanded.getQuestions());
        assertTrue(chat.systems.get(0).startsWith("Du planst ein Sachbuch"));
        assertTrue(chat.prompts.get(0).contains("Rand des Themas:\nNur der Verkehr in der Stadt."));
        assertTrue(chat.prompts.get(0).contains("Zusammen decken die Fragen alles ab, was der Auftrag verlangt"));
    }

    @Test
    public void aQuestionTheOutlineRepeatsStandsOnceWhateverItsCaseAndPunctuation() {
        Answers chat = new Answers("{\"titel\":\"Sichere Innenstädte\",\"kapitel\":["
                + "{\"titel\":\"Tempo\",\"abschnitte\":["
                + "{\"titel\":\"Unfälle\",\"fragen\":[\"Wie wirkt Tempo 30 auf schwere Unfälle?\"]},"
                + "{\"titel\":\"Unfallfolgen\",\"fragen\":[\"wie wirkt Tempo 30 auf schwere Unfälle\"]},"
                + "{\"titel\":\"Lärm\",\"fragen\":[\"Wie wirkt Tempo 30 auf den Lärm?\","
                + "\"Wie wirkt Tempo-30 auf schwere Unfälle ?\"]}]},"
                + "{\"titel\":\"Wiederholung\",\"abschnitte\":["
                + "{\"titel\":\"Noch einmal\",\"fragen\":[\"Wie wirkt Tempo 30 auf den Lärm?\"]}]}]}");
        StockQuestions.Outline outline = new StockQuestions(chat, FENCE, "de", null, null).draftOutline(4);

        assertEquals("", outline.getProblem());
        assertEquals("the chapter whose only question stands elsewhere is no chapter", 1,
                outline.getChapters().size());
        List<StockQuestions.OutlineSection> sections = outline.getChapters().get(0).getSections();
        assertEquals("the section whose only question stands elsewhere is no section", 2, sections.size());
        assertEquals(Collections.singletonList("Wie wirkt Tempo 30 auf schwere Unfälle?"),
                sections.get(0).getQuestions());
        assertEquals("Lärm", sections.get(1).getTitle());
        assertEquals("the first wording is kept, the repeat in other punctuation is no second question",
                Collections.singletonList("Wie wirkt Tempo 30 auf den Lärm?"), sections.get(1).getQuestions());
        assertEquals(2, outline.questionCount());
    }

    private static final String OUTLINE = "{\"titel\":\"Sichere Innenstädte\",\"kapitel\":["
            + "{\"titel\":\"Tempo\",\"abschnitte\":["
            + "{\"titel\":\"Unfälle\",\"fragen\":[\"Wie wirkt Tempo 30 in Innenstädten auf schwere Unfälle?\"]}]}]}";

    /**
     * The first real book (9.12.2026, wearables on building sites) asked in its chapter on law "Welche
     * Informationspflichten haben Arbeitgeber gegenüber den Beschäftigten?" and "Welche rechtlichen Konsequenzen hat
     * eine missbräuchliche Datennutzung?": neither names the wearables the book is about, so the passages nearest
     * to them are on labour law and data protection at large.
     */
    @Test
    public void theOutlineAsksForTheSubjectInEveryQuestion() {
        Answers german = new Answers(OUTLINE);
        new StockQuestions(german, FENCE, "de", null, null).draftOutline(4);
        assertTrue(german.prompts.get(0).contains("und nach Tatsachen fragt, die sich mit Quellen belegen lassen. "
                + "Jede Frage nennt den Gegenstand des Buchs beim Namen, auch in Rechts- und Kostenkapiteln.\n"));

        Answers english = new Answers(OUTLINE);
        new StockQuestions(english, FENCE, "en", null, null).draftOutline(4);
        assertTrue(english.prompts.get(0).contains("asks for facts that sources can support. Every question names "
                + "the subject of the book by its name, also in chapters on law and cost.\n"));
    }

    /**
     * The second real book (10.12.2026) spent a section on "Zukunftsausblick", which its mission had not ordered,
     * and planned sections that asked about the same matter ("Einschränkungen der Wirksamkeit" and "Grenzen der
     * Technologie"), which then told the same passages twice. Two general clauses, in both languages; no word of
     * any subject.
     */
    @Test
    public void theOutlineHasNoOutlookTheMissionDidNotOrderAndEveryMatterInOneSection() {
        Answers german = new Answers(OUTLINE);
        new StockQuestions(german, FENCE, "de", null, null).draftOutline(4);
        String prompt = german.prompts.get(0);
        // the condition stands in brackets: as "…, wenn der Auftrag keinen verlangt, kein Abschnitt …" it also read
        // as a condition on the bans behind it
        assertTrue(prompt, prompt.contains("\n- Keine Einleitung, kein Fazit, kein Ausblick (außer der Auftrag "
                + "verlangt einen), kein Abschnitt über das Buch selbst, keine Meinungsfrage, keine Frage zweimal.\n"
                + "- Jede Sache gehört in genau einen Abschnitt; zwei Abschnitte fragen nie nach demselben. Eine Frage "
                + "steht in dem Abschnitt, dessen Titel ihre Sache nennt; nennt der Titel eines Abschnitts eine Sache, "
                + "fragt kein anderer Abschnitt nach ihr.\n"
                + "Antworte nur mit JSON: "));

        Answers english = new Answers(OUTLINE);
        new StockQuestions(english, FENCE, "en", null, null).draftOutline(4);
        prompt = english.prompts.get(0);
        assertTrue(prompt, prompt.contains("\n- No introduction, no conclusion, no outlook unless the mission asks "
                + "for one, no section about the book itself, no question of opinion, no question twice.\n"
                + "- Every matter belongs to exactly one section; two sections never ask about the same thing. A "
                + "question stands in the section whose title names its matter; when a section's title names a matter, "
                + "no other section asks about it.\n"
                + "Answer only with JSON: "));
    }

    @Test
    public void anOutlineThatWasCutOffIsAskedAgainWithTwiceTheRoomForTheAnswer() {
        // The same request at temperature 0 in the same budget would be cut off at the same place once more.
        Answers chat = new Answers(OUTLINE.substring(0, OUTLINE.length() / 2), OUTLINE);
        chat.cutOff.add(Integer.valueOf(1));
        List<String> log = new ArrayList<String>();
        StockQuestions.Outline outline = new StockQuestions(chat, FENCE, "de",
                StockQuestions.Options.defaults().withContextTokens(32768), log::add).draftOutline(19);

        assertEquals("", outline.getProblem());
        assertEquals(1, outline.sectionCount());
        assertEquals("the identical request", chat.prompts.get(0), chat.prompts.get(1));
        assertEquals(chat.systems.get(0), chat.systems.get(1));
        assertEquals(Arrays.asList(Double.valueOf(0.0), Double.valueOf(0.0)), chat.temperatures);
        int first = chat.budgets.get(0).intValue();
        assertEquals("the room the length of the book asks for",
                Math.max(StockQuestions.Options.DEFAULT_DRAFT_ANSWER_TOKENS,
                        400 + StockQuestions.OUTLINE_ANSWER_TOKENS_PER_SECTION * 19), first);
        assertEquals("twice the room", 2 * first, chat.budgets.get(1).intValue());
    }

    @Test
    public void theSecondOutlineAttemptGetsNoMoreRoomThanTheContextHoldsAndNoneAfterAnotherFailure() {
        // An answer that is no JSON gets more room as well, but only what the window holds beside the prompt.
        Answers small = new Answers("keine Gliederung", OUTLINE);
        StockQuestions.Options narrow = StockQuestions.Options.defaults().withContextTokens(2048);
        StockQuestions questions = new StockQuestions(small, FENCE, "de", narrow, null);
        assertEquals("", questions.draftOutline(4).getProblem());
        int first = small.budgets.get(0).intValue();
        int promptTokens = (int) Math.ceil((small.systems.get(0).length() + small.prompts.get(0).length()) / 3.0);
        assertTrue("the prompt leaves less than twice the room", 2048 - promptTokens < 2 * first);
        assertEquals(Math.max(first, 2048 - promptTokens), small.budgets.get(1).intValue());

        // A call the provider failed is repeated as it was: more room would not have helped it.
        Answers failing = new Answers(OUTLINE);
        failing.failing.add(Integer.valueOf(1));
        assertEquals("", new StockQuestions(failing, FENCE, "de", null, null).draftOutline(4).getProblem());
        assertEquals(failing.budgets.get(0), failing.budgets.get(1));
    }

    @Test
    public void theCheckAsksAMissedQuestionOnceMoreAndNeverDropsOne() {
        Answers chat = new Answers(
                "{\"urteile\":[{\"nr\":\"F1\",\"grund\":\"Gehört dazu.\",\"urteil\":\"INNEN\"},"
                        + "{\"nr\":\"2\",\"grund\":\"Autobahnen sind ausgeschlossen.\",\"urteil\":\"AUSSEN\"}]}",
                "kein JSON");
        List<StockQuestions.Verdict> verdicts = new StockQuestions(chat, FENCE, "de", null, null).check(Arrays.asList(
                "Wie wirkt Tempo 30?", "Wie sicher sind Autobahnen?", "Was kostet ein Zebrastreifen?"));

        assertEquals(3, verdicts.size());
        assertEquals(StockQuestions.Relation.INNEN, verdicts.get(0).getRelation());
        assertEquals(StockQuestions.Relation.AUSSEN, verdicts.get(1).getRelation());
        assertEquals("missed twice: kept, not checked", StockQuestions.Relation.UNGEPRUEFT,
                verdicts.get(2).getRelation());
        assertEquals(2, chat.prompts.size());
        assertTrue(chat.prompts.get(1), chat.prompts.get(1).contains("[F1] Was kostet ein Zebrastreifen?")
                && !chat.prompts.get(1).contains("Autobahnen?"));
    }

    private static String repeat(String text, int times) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < times; i++) {
            out.append(text);
        }
        return out.toString();
    }

    /** Answers in turn; records system and user prompt of every call. */
    static final class Answers implements MainModelChat {
        private final LinkedList<String> answers;
        final List<String> systems = new ArrayList<String>();
        final List<String> prompts = new ArrayList<String>();
        final List<Integer> budgets = new ArrayList<Integer>();
        final List<Double> temperatures = new ArrayList<Double>();
        /** The calls (counted from 1) whose answer stops at its token budget. */
        final List<Integer> cutOff = new ArrayList<Integer>();
        /** The calls (counted from 1) the provider fails; they take no answer from the list. */
        final List<Integer> failing = new ArrayList<Integer>();

        Answers(String... answers) {
            this.answers = new LinkedList<String>(Arrays.asList(answers));
        }

        @Override
        public MainModelChatResult complete(List<ChatMessage> messages, double temperature, int maxOutputTokens) {
            return completeJson(messages, temperature, maxOutputTokens, null);
        }

        @Override
        public MainModelChatResult completeJson(List<ChatMessage> messages, double temperature, int maxOutputTokens,
                                                String schemaJson) {
            systems.add(messages.get(0).getContent());
            prompts.add(messages.get(messages.size() - 1).getContent());
            budgets.add(Integer.valueOf(maxOutputTokens));
            temperatures.add(Double.valueOf(temperature));
            Integer call = Integer.valueOf(prompts.size());
            if (failing.contains(call)) {
                return MainModelChatResult.failure(MainModelChatResult.Status.PROVIDER_FAILURE, "HTTP 502");
            }
            if (cutOff.contains(call) && !answers.isEmpty()) {
                return MainModelChatResult.ok(answers.removeFirst(),
                        ModelCallMetrics.builder().doneReason("length").build());
            }
            return answers.isEmpty() ? MainModelChatResult.ok("{\"titel\":\"\",\"fragen\":[]}")
                    : MainModelChatResult.ok(answers.removeFirst());
        }

        @Override
        public String modelName() {
            return "answers";
        }
    }
}
