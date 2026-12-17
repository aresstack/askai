package com.aresstack.askai.research.sectionplan;

import com.aresstack.askai.research.memory.EvidenceVerdict;
import com.aresstack.askai.research.memory.QuestionEvidence;
import com.aresstack.askai.research.memory.ResearchMemory;
import com.aresstack.askai.research.memory.ResearchQuestion;
import com.aresstack.askai.research.memory.ResearchTopic;
import com.aresstack.askai.research.missionreport.MissionCheck;
import com.aresstack.askai.research.missionreport.Placement;
import org.junit.Test;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The section plan on self-written research memories about city traffic. */
public class SectionPlannerTest {

    static final long TIME = 1_763_800_000_000L;

    final ResearchMemory memory = new ResearchMemory();
    private int texts;
    private int questions;

    // ------------------------------------------------------------------------------------------------- data

    void card(String id, String name, double share) throws IOException {
        memory.addTopic(ResearchTopic.ofCard(id, name, "anchor-concept-" + id, share, TIME));
    }

    void found(String id, String name, ResearchTopic.Fence fence) throws IOException {
        found(id, name, "", fence, "");
    }

    void found(String id, String name, String description, ResearchTopic.Fence fence, String cardAnchorId)
            throws IOException {
        memory.addTopic(new ResearchTopic(id, name, description, ResearchTopic.Origin.GEFUNDEN, cardAnchorId, null,
                null, fence, fence == ResearchTopic.Fence.UNGEPRUEFT ? "" : "Prüfung des Zauns", 0, "", TIME));
    }

    String question(String topicId) throws IOException {
        String id = "frage-" + (++questions);
        memory.addQuestion(ResearchQuestion.open(id, "Was gilt für " + topicId + " (" + questions + ")?", topicId,
                ResearchQuestion.Origin.KONZEPT, TIME));
        return id;
    }

    static String text(int number) {
        return "Text " + number + ": Radfahrer müssen in der Stadt auf Fußgänger achten und genug Abstand halten.";
    }

    /** A question on the topic with {@code direct} texts of direct evidence from {@code sources} sources. */
    List<String> evidence(String topicId, int direct, int sources) throws IOException {
        String questionId = question(topicId);
        List<String> written = new ArrayList<String>();
        for (int i = 0; i < direct; i++) {
            String text = text(++texts);
            verdict(questionId, "p" + texts, topicId + "-q" + (i % sources), text, EvidenceVerdict.Kind.BELEGT);
            written.add(text);
        }
        return written;
    }

    void verdict(String questionId, String passageId, String source, String text, EvidenceVerdict.Kind kind)
            throws IOException {
        memory.record(EvidenceVerdict.judged(questionId, passageId, source, "https://" + source + ".example/a", text,
                kind, text, "die Passage trägt die Frage", "test", 1, TIME));
    }

    /** The words of step 5a alone; the bound by material has tests of its own ({@link #bounded}). */
    SectionPlanner planner(int words) {
        return new SectionPlanner(memory).targetWords(words).wordsPerPassage(0);
    }

    /** With the bound by material, as in the product. */
    SectionPlanner bounded(int words) {
        return new SectionPlanner(memory).targetWords(words);
    }

    static Placement placement(SectionPlan plan, String topicId) {
        SectionPlan.TopicLine line = plan.topic(topicId);
        assertNotNull("no line for " + topicId, line);
        return line.getPlacement();
    }

    static List<String> chapterIds(SectionPlan plan) {
        List<String> ids = new ArrayList<String>();
        for (SectionPlan.Chapter chapter : plan.getChapters()) {
            ids.add(chapter.getId());
        }
        return ids;
    }

    /** Four cards, subtopics under three of them, a heavy free topic, a small one with shared evidence, a stray one. */
    void city() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        card("karte-fuss", "Fußverkehr", 0);
        card("karte-parken", "Parken", 0);
        card("karte-recht", "Recht", 0);
        found("t-lastenrad", "Lastenräder", ResearchTopic.Fence.INNEN);
        found("t-radweg", "Radwege", ResearchTopic.Fence.INNEN);
        found("t-schulweg", "Schulwege", ResearchTopic.Fence.INNEN);
        found("t-anwohner", "Anwohnerparken", ResearchTopic.Fence.INNEN);
        found("t-bussgeld", "Bußgelder", ResearchTopic.Fence.INNEN);
        found("t-tempo30", "Tempo 30 in Wohngebieten", ResearchTopic.Fence.INNEN);
        found("t-carsharing", "Carsharing", ResearchTopic.Fence.INNEN);
        found("t-laerm", "Lärm an Hauptstraßen", ResearchTopic.Fence.INNEN);
        evidence("karte-rad", 8, 4);
        evidence("karte-fuss", 6, 3);
        List<String> parking = evidence("karte-parken", 4, 2);
        evidence("karte-recht", 5, 5);
        evidence("t-lastenrad", 5, 3);
        evidence("t-radweg", 2, 1);
        evidence("t-schulweg", 4, 2);
        evidence("t-anwohner", 1, 1);
        evidence("t-bussgeld", 3, 3);
        evidence("t-tempo30", 10, 6);
        verdict(question("t-carsharing"), "p-car", "carsharing-q0", parking.get(0), EvidenceVerdict.Kind.BELEGT);
        evidence("t-laerm", 1, 1);
    }

    static final Map<String, String> CITY_PARENTS = new HashMap<String, String>();

    static {
        CITY_PARENTS.put("t-lastenrad", "karte-rad");
        CITY_PARENTS.put("t-radweg", "karte-rad");
        CITY_PARENTS.put("t-schulweg", "karte-fuss");
        CITY_PARENTS.put("t-anwohner", "karte-parken");
        CITY_PARENTS.put("t-bussgeld", "karte-recht");
    }

    static String parent(String id) {
        return CITY_PARENTS.getOrDefault(id, "");
    }

    // ------------------------------------------------------------------------------------------------- tests

    @Test
    public void everyTopicHasAFateAndALeftOutTopicItsReason() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        card("karte-kosten", "Kosten", 0);
        found("t-aussen", "Autobahnbau", ResearchTopic.Fence.AUSSEN);
        found("t-unklar", "Elektroroller", ResearchTopic.Fence.UNKLAR);
        found("t-neu", "Ampelphasen", ResearchTopic.Fence.UNGEPRUEFT);
        found("t-leer", "Fahrradstraßen", ResearchTopic.Fence.INNEN);
        found("t-hinweis", "Abbiegeassistenten", ResearchTopic.Fence.INNEN);
        found("t-nichts", "Radschnellwege", ResearchTopic.Fence.INNEN);
        evidence("karte-rad", 3, 2);
        question("karte-kosten");
        evidence("t-aussen", 4, 4);
        evidence("t-unklar", 2, 2);
        evidence("t-neu", 2, 2);
        verdict(question("t-hinweis"), "p-h", "hinweis-q", text(900), EvidenceVerdict.Kind.HINWEIS);
        verdict(question("t-nichts"), "p-k", "kein-q", text(901), EvidenceVerdict.Kind.KEIN);

        SectionPlan plan = planner(1000).plan(TIME);

        assertEquals(8, plan.getTopics().size());
        assertEquals(Placement.Fate.EIGENER_ABSCHNITT, placement(plan, "karte-rad").getFate());
        assertEquals("abschnitt-karte-rad", placement(plan, "karte-rad").getSectionId());
        Map<String, String> reasons = new HashMap<String, String>();
        reasons.put("karte-kosten", "Kein Beleg gefunden");
        reasons.put("t-aussen", "außerhalb des Weidezauns: Prüfung des Zauns");
        reasons.put("t-unklar", "Weidezaun unklar: Prüfung des Zauns");
        reasons.put("t-neu", "Weidezaun noch nicht geprüft");
        reasons.put("t-leer", "noch keine Frage zu diesem Thema gestellt");
        reasons.put("t-hinweis", "keine direkten Belege, nur weiterführende Hinweise");
        reasons.put("t-nichts", QuestionEvidence.LABEL_NONE);
        for (Map.Entry<String, String> expected : reasons.entrySet()) {
            Placement placement = placement(plan, expected.getKey());
            assertEquals(expected.getKey(), Placement.Fate.NICHT_AUFGENOMMEN, placement.getFate());
            assertEquals(expected.getKey(), expected.getValue(), placement.getReason());
        }
        assertEquals(Collections.singletonList("kapitel-karte-rad"), chapterIds(plan));
        assertEquals(1000, plan.getPlannedWords());
        assertEquals(5L, plan.topic("karte-rad").getWeight());
        assertEquals(0L, plan.topic("t-aussen").getWeight());
    }

    @Test
    public void cardsFoundChaptersAndTheCollectionFollowTheBudget() throws IOException {
        city();

        SectionPlan plan = planner(7500).parents(SectionPlannerTest::parent).plan(TIME);

        assertEquals(Arrays.asList("kapitel-karte-rad", "kapitel-karte-fuss", "kapitel-karte-parken",
                "kapitel-karte-recht", "kapitel-t-tempo30", SectionPlanner.COLLECTION_ID), chapterIds(plan));
        List<SectionPlan.Chapter> chapters = plan.getChapters();
        assertEquals(SectionPlan.ChapterKind.KARTE, chapters.get(0).getKind());
        assertEquals(SectionPlan.ChapterKind.GEFUNDEN, chapters.get(4).getKind());
        assertEquals("Tempo 30 in Wohngebieten", chapters.get(4).getTitle());
        assertEquals(SectionPlan.ChapterKind.SAMMEL, chapters.get(5).getKind());
        assertEquals(SectionPlanner.COLLECTION_TITLE, chapters.get(5).getTitle());

        assertEquals(7500, plan.getPlannedWords());
        int sections = 0;
        for (SectionPlan.Section section : plan.getSections()) {
            sections++;
            assertTrue(section.getId() + " has " + section.getWords(), section.getWords() >= 350);
        }
        assertTrue(sections <= 7500 / 450);
        // Chapter weights 23, 15, 10 (Parken with Carsharing, which joined it), 16, 16, 2: 350 each, the remaining
        // 5,400 by weight.
        assertEquals(1864, chapters.get(0).getWords());
        assertEquals(1008, chapters.get(2).getWords());
        assertEquals(482, chapters.get(5).getWords());

        assertEquals(Arrays.asList("abschnitt-karte-rad", "abschnitt-t-lastenrad", "abschnitt-t-radweg"),
                sectionIds(chapters.get(0)));
        assertEquals(Arrays.asList("abschnitt-karte-parken", "abschnitt-t-anwohner"), sectionIds(chapters.get(2)));
        assertEquals(Placement.Fate.EIGENER_ABSCHNITT, placement(plan, "t-anwohner").getFate());

        Placement carsharing = placement(plan, "t-carsharing");
        assertEquals(Placement.Fate.AUFGEGANGEN_IN, carsharing.getFate());
        assertEquals("abschnitt-karte-parken", carsharing.getSectionId());
        assertEquals("kein eigener Abschnitt: das Kapitel hat Wörter für 2 Abschnitte, Gewicht 2; gemeinsame Belege "
                + "mit „Parken“", carsharing.getReason());
        assertEquals(Arrays.asList("karte-parken", "t-carsharing"),
                plan.section("abschnitt-karte-parken").getTopicIds());

        assertEquals(Placement.Fate.EIGENER_ABSCHNITT, placement(plan, "t-laerm").getFate());
        assertEquals("abschnitt-t-laerm", placement(plan, "t-laerm").getSectionId());
        assertEquals(Placement.Fate.EIGENER_ABSCHNITT, placement(plan, "t-tempo30").getFate());
        for (SectionPlan.TopicLine line : plan.getTopics()) {
            assertFalse(line.getTopicId(), line.getPlacement().getFate() == Placement.Fate.NICHT_AUFGENOMMEN);
        }
    }

    static List<String> sectionIds(SectionPlan.Chapter chapter) {
        List<String> ids = new ArrayList<String>();
        for (SectionPlan.Section section : chapter.getSections()) {
            ids.add(section.getId());
        }
        return ids;
    }

    /** Four cards with shares, subtopics under two of them, and two found topics that fit no chapter. */
    void sharedCity(double fourth) throws IOException {
        card("k1", "Radverkehr", 0.4);
        card("k2", "Fußverkehr", 0.3);
        card("k3", "Parken", 0.2);
        card("k4", "Recht", fourth);
        for (String[] sub : new String[][]{{"s-lasten", "Lastenräder", "k1"}, {"s-wege", "Radwege", "k1"},
                {"s-helm", "Fahrradhelme", "k1"}, {"s-geh", "Gehwege", "k2"}, {"s-zebra", "Zebrastreifen", "k2"}}) {
            found(sub[0], sub[1], "", ResearchTopic.Fence.INNEN, "anchor-concept-" + sub[2]);
            evidence(sub[0], 2, 1);
        }
        found("t-laerm", "Lärmschutz an Schulen", ResearchTopic.Fence.INNEN);
        found("t-bau", "Baustellen im Winter", ResearchTopic.Fence.INNEN);
        evidence("k1", 6, 3);
        evidence("k2", 5, 3);
        evidence("k3", 4, 2);
        evidence("k4", 3, 2);
        evidence("t-laerm", 3, 2);
        evidence("t-bau", 2, 2);
    }

    @Test
    public void sharesHoldForTheWholeBookAndFoundTopicsTakeTheirWordsFromTheCards() throws IOException {
        sharedCity(0.1);

        SectionPlan plan = planner(7500).plan(TIME);

        // No collection: the shares fill the book, so it would take its words from them.
        assertEquals(Arrays.asList("kapitel-k1", "kapitel-k2", "kapitel-k3", "kapitel-k4"), chapterIds(plan));
        int[] expected = {3000, 2250, 1500, 750};
        for (int i = 0; i < expected.length; i++) {
            assertEquals(plan.getChapters().get(i).getId(), expected[i], plan.getChapters().get(i).getWords());
        }
        // Words per topic before: Radverkehr 3000 / 5, Fußverkehr 2250 / 4, Parken 1500 / 2, Recht 750 / 2. The
        // heavier topic goes to Parken; then Parken has 1500 / 3 and the next one goes to Radverkehr.
        assertEquals("kapitel-k3", chapterOf(plan, placement(plan, "t-laerm").getSectionId()));
        assertEquals("kapitel-k1", chapterOf(plan, placement(plan, "t-bau").getSectionId()));
        assertEquals(Placement.Fate.EIGENER_ABSCHNITT, placement(plan, "t-laerm").getFate());
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Die Anteile der Karten lassen kein Kapitel "
                + "„Weitere Themen aus der Recherche“ zu (frei bleiben 0 Wörter, ein Kapitel braucht mindestens 350); "
                + "2 gefundene Themen ohne passendes Kapitel stehen deshalb in den Kapiteln mit den meisten Wörtern je "
                + "Thema."));
        for (SectionPlan.TopicLine line : plan.getTopics()) {
            assertFalse(line.getTopicId(), line.getPlacement().getFate() == Placement.Fate.NICHT_AUFGENOMMEN);
        }
    }

    @Test
    public void theCollectionOnlyTakesTheWordsTheSharesLeave() throws IOException {
        sharedCity(Double.NaN);

        SectionPlan plan = planner(7500).plan(TIME);

        assertEquals(Arrays.asList("kapitel-k1", "kapitel-k2", "kapitel-k3", "kapitel-k4",
                SectionPlanner.COLLECTION_ID), chapterIds(plan));
        assertEquals(3000, plan.getChapters().get(0).getWords());
        assertEquals(2250, plan.getChapters().get(1).getWords());
        assertEquals(1500, plan.getChapters().get(2).getWords());
        // The card without a share and the collection share the remaining 750 words: 350 each, 50 by weight 5 to 9.
        assertEquals(368, plan.getChapters().get(3).getWords());
        assertEquals(382, plan.getChapters().get(4).getWords());
    }

    @Test
    public void sharesThatCannotHoldChangeInTheSameRatioAndSaySo() throws IOException {
        card("karte-rad", "Radverkehr", 0.6);
        card("karte-fuss", "Fußverkehr", 0.6);
        evidence("karte-rad", 3, 2);
        evidence("karte-fuss", 3, 2);

        SectionPlan over = planner(3000).plan(TIME);

        assertEquals(1500, over.getChapters().get(0).getWords());
        assertTrue(over.getNotes().toString(), over.getNotes().contains("Die Anteile der Karten ergeben zusammen "
                + "120 %; sie werden im selben Verhältnis auf 100 % verkleinert."));

        card("karte-recht", "Recht", 0);
        evidence("karte-recht", 2, 2);
        memory.updateTopic(memory.topic("karte-rad").withWeight(0.5, TIME));
        memory.updateTopic(memory.topic("karte-fuss").withWeight(0.45, TIME));

        SectionPlan squeezed = planner(4000).plan(TIME);

        assertEquals(1921, squeezed.getChapters().get(0).getWords());
        assertEquals(1729, squeezed.getChapters().get(1).getWords());
        assertEquals(350, squeezed.getChapters().get(2).getWords());
        assertTrue(squeezed.getNotes().toString(), squeezed.getNotes().contains("Die Anteile der Karten (zusammen "
                + "95 %) lassen den Kapiteln ohne Anteil nur 200 Wörter, weniger als 350 je Kapitel; sie werden im "
                + "selben Verhältnis auf zusammen 91 % verkleinert."));
    }

    @Test
    public void aHeavySectionIsSplitByItsQuestionsWithDirectEvidence() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        String first = evidenceQuestion("karte-rad", 4, 2);
        String second = evidenceQuestion("karte-rad", 3, 3);
        String third = evidenceQuestion("karte-rad", 2, 1);
        String fourth = evidenceQuestion("karte-rad", 1, 1);
        String lead = question("karte-rad");
        verdict(lead, "p-h", "hinweis-q", text(900), EvidenceVerdict.Kind.HINWEIS);
        List<MissionCheck.ContradictionRecord> records = Arrays.asList(
                new MissionCheck.ContradictionRecord("w1", "FRAGE", third, "a.example", "b.example", "WIDERSPRUCH",
                        "OFFEN"),
                new MissionCheck.ContradictionRecord("w2", "THEMA", "karte-rad", "c.example", "d.example", "UNKLAR",
                        "OFFEN"));

        SectionPlan plan = planner(2000).contradictions(records).plan(TIME);

        // 2000 words hold four sections; the card is the only topic, and its four questions with direct evidence
        // carry four parts of at least 450 words.
        List<SectionPlan.Section> sections = plan.getSections();
        assertEquals(Arrays.asList("abschnitt-karte-rad", "abschnitt-karte-rad-teil-2", "abschnitt-karte-rad-teil-3",
                "abschnitt-karte-rad-teil-4"), sectionIds(plan.getChapters().get(0)));
        assertEquals("Radverkehr", sections.get(0).getTitle());
        assertEquals(memory.question(second).getText(), sections.get(1).getTitle());
        assertEquals(Arrays.asList(first, lead), questionIds(sections.get(0)));
        assertEquals(Collections.singletonList(second), questionIds(sections.get(1)));
        assertEquals(Collections.singletonList(third), questionIds(sections.get(2)));
        assertEquals(Collections.singletonList(fourth), questionIds(sections.get(3)));
        // Weights 6, 6, 3, 2: 350 each, the remaining 600 by weight.
        assertEquals(Arrays.asList(562, 562, 456, 420), words(sections));
        assertEquals(4, sections.get(0).getEvidence().size());
        assertEquals(1, sections.get(0).getLeads().size());
        for (SectionPlan.Section section : sections) {
            assertEquals("karte-rad", section.getTopicId());
        }
        assertEquals("w2", sections.get(0).getContradictions().get(0).getId());
        assertEquals("w1", sections.get(2).getContradictions().get(0).getId());
        assertEquals(1, sections.get(2).getContradictions().size());
        Placement card = placement(plan, "karte-rad");
        assertEquals(Placement.Fate.EIGENER_ABSCHNITT, card.getFate());
        assertEquals("abschnitt-karte-rad", card.getSectionId());
        assertEquals(10, card.getPassageIds().size());
        assertEquals(plan.toJson(), SectionPlan.fromJson(plan.toJson()).toJson());
    }

    @Test
    public void whereNothingCanBeSplitTheSectionsGrowLongerAndANoteSaysWhy() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        evidence("karte-rad", 5, 3);

        SectionPlan plan = planner(1000).plan(TIME);

        assertEquals(Collections.singletonList("abschnitt-karte-rad"), sectionIds(plan.getChapters().get(0)));
        assertEquals(1000, plan.getSections().get(0).getWords());
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Das Kapitel „Radverkehr“ hat Wörter für 2 "
                + "Abschnitte, bildet aber nur 1: zu wenige Themen und Fragen mit direkten Belegen; seine Abschnitte "
                + "werden länger als 450 Wörter."));

        // Three questions with direct evidence, but a second part of the card's 783 words would stay under 450.
        found("t-helm", "Helmpflicht", "", ResearchTopic.Fence.INNEN, "anchor-concept-karte-rad");
        evidence("t-helm", 3, 3);
        evidence("karte-rad", 2, 1);
        evidence("karte-rad", 2, 1);

        SectionPlan shorter = planner(1350).plan(TIME);

        assertEquals(Arrays.asList("abschnitt-karte-rad", "abschnitt-t-helm"),
                sectionIds(shorter.getChapters().get(0)));
        assertTrue(shorter.getSections().get(0).getWords() / 2 < SectionPlanner.SECTION_WORDS);
        assertTrue(shorter.getNotes().toString(), shorter.getNotes().contains("Das Kapitel „Radverkehr“ hat Wörter "
                + "für 3 Abschnitte, bildet aber nur 2: ein weiterer Teil nach Fragen bliebe unter 450 Wörtern; seine "
                + "Abschnitte werden länger als 450 Wörter."));
    }

    /** Angelo, 22.11.2026, "Nach Stoff begrenzen": a section plans at most 70 words per passage of its material. */
    @Test
    public void aSectionPlansNoMoreWordsThanItsMaterialHolds() throws IOException {
        card("karte-rad", "Radverkehr", 0.5);
        card("karte-fuss", "Fußverkehr", 0.5);
        found("t-helm", "Helmpflicht", "", ResearchTopic.Fence.INNEN, "anchor-concept-karte-rad");
        evidence("karte-rad", 30, 10);
        evidence("t-helm", 2, 2);
        String lead = question("t-helm");
        verdict(lead, "p-h", "hinweis-q", text(900), EvidenceVerdict.Kind.HINWEIS);
        evidence("karte-fuss", 3, 2);

        SectionPlan plan = bounded(3000).plan(TIME);

        assertEquals(SectionPlanner.WORDS_PER_PASSAGE, plan.getWordsPerPassage());
        SectionPlan.Chapter rad = plan.getChapters().get(0);
        SectionPlan.Chapter fuss = plan.getChapters().get(1);
        assertEquals(1500, rad.getWords());
        assertEquals(1500, fuss.getWords());
        // Helmpflicht: two texts of direct evidence hold 140 words, under the floor of 350; the card's section takes
        // the words it gives up, as its 30 texts hold 2100. The lead of its other question, which has no direct
        // evidence, is no material since 10.12.2026 (it held 70 words more until then): the writer of the plan does
        // not get it.
        SectionPlan.Section helm = plan.section("abschnitt-t-helm");
        assertEquals(140, helm.getWords());
        assertEquals(1, helm.getLeads().size());
        assertEquals(1360, plan.section("abschnitt-karte-rad").getWords());
        assertEquals(1500, rad.getPlannedWords());
        assertEquals(0, rad.getShortfall());
        // Fußverkehr: three texts hold 210 of its 1500 words; the other chapter does not get them.
        assertEquals(Collections.singletonList(210), words(fuss.getSections()));
        assertEquals(210, fuss.getPlannedWords());
        assertEquals(1290, fuss.getShortfall());
        assertEquals(1710, plan.getPlannedWords());
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Das Kapitel „Fußverkehr“ hat Stoff für 210 "
                + "seiner 1500 Wörter (höchstens 70 je Passage mit Text); es fehlen 1290 Wörter, seine Abschnitte "
                + "werden kürzer."));
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Nach Stoff begrenzt (höchstens 70 Wörter "
                + "je Passage mit Text): geplant sind 1710 von 3000 Wörtern, es fehlen 1290."));
        for (SectionPlan.Section section : plan.getSections()) {
            assertTrue(section.getId(), section.getWords() <= SectionPlanner.WORDS_PER_PASSAGE * material(section));
        }
        assertEquals(1290, plan.toJson().get("fehlendeWoerter").getAsInt());
        assertEquals(1290, plan.toJson().getAsJsonArray("kapitel").get(1).getAsJsonObject()
                .get("fehlendeWoerter").getAsInt());
        assertEquals(plan.toJson(), SectionPlan.fromJson(plan.toJson()).toJson());

        SectionPlan unbounded = bounded(3000).wordsPerPassage(0).plan(TIME);

        assertEquals(3000, unbounded.getPlannedWords());
        assertEquals(0, unbounded.getWordsPerPassage());
    }

    /** The bound comes before the 450 words of a split part: a section splits only where its material holds them. */
    @Test
    public void theBoundComesBeforeTheSplit() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        evidenceQuestion("karte-rad", 8, 4);
        evidenceQuestion("karte-rad", 4, 2);
        evidenceQuestion("karte-rad", 2, 1);

        // Without the bound 2000 words make three parts (see the split test); 14 texts hold 980 words: two parts
        // of at least 450, each within the bound of its own texts.
        SectionPlan plan = bounded(2000).wordsPerPassage(70).plan(TIME);

        List<SectionPlan.Section> sections = plan.getSections();
        assertEquals(Arrays.asList("abschnitt-karte-rad", "abschnitt-karte-rad-teil-2"),
                sectionIds(plan.getChapters().get(0)));
        int planned = 0;
        for (SectionPlan.Section section : sections) {
            assertTrue(section.getId() + " " + section.getWords(), section.getWords()
                    <= 70 * (section.getEvidence().size() + section.getLeads().size()));
            planned += section.getWords();
        }
        assertEquals(980, planned);
        assertEquals(1020, plan.getChapters().get(0).getShortfall());
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Das Kapitel „Radverkehr“ hat Stoff für 980 "
                + "seiner 2000 Wörter (höchstens 70 je Passage mit Text); es fehlen 1020 Wörter, seine Abschnitte "
                + "werden kürzer."));
    }

    /** Like {@link #evidence}, but returns the question's id. */
    String evidenceQuestion(String topicId, int direct, int sources) throws IOException {
        evidence(topicId, direct, sources);
        return "frage-" + questions;
    }

    static List<String> questionIds(SectionPlan.Section section) {
        List<String> ids = new ArrayList<String>();
        for (SectionPlan.Question question : section.getQuestions()) {
            ids.add(question.getId());
        }
        return ids;
    }

    static List<Integer> words(List<SectionPlan.Section> sections) {
        List<Integer> words = new ArrayList<Integer>();
        for (SectionPlan.Section section : sections) {
            words.add(section.getWords());
        }
        return words;
    }

    @Test
    public void theCardKeepsItsSectionAndOnlyLighterTopicsGoIntoOthers() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        found("t-a", "Lastenräder", ResearchTopic.Fence.INNEN);
        found("t-b", "Radwege", ResearchTopic.Fence.INNEN);
        found("t-c", "Fahrradparken", ResearchTopic.Fence.INNEN);
        found("t-d", "Radverleih", ResearchTopic.Fence.INNEN);
        evidence("karte-rad", 2, 2);
        evidence("t-a", 5, 4);
        evidence("t-b", 4, 3);
        evidence("t-c", 3, 2);
        evidence("t-d", 2, 1);
        Map<String, String> parents = new HashMap<String, String>();
        for (String id : Arrays.asList("t-a", "t-b", "t-c", "t-d")) {
            parents.put(id, "karte-rad");
        }

        SectionPlan plan = planner(1400).parents(id -> parents.getOrDefault(id, "")).plan(TIME);

        SectionPlan.Chapter chapter = plan.getChapters().get(0);
        assertEquals(Arrays.asList("abschnitt-karte-rad", "abschnitt-t-a", "abschnitt-t-b"), sectionIds(chapter));
        for (String light : Arrays.asList("t-c", "t-d")) {
            Placement placement = placement(plan, light);
            assertEquals(Placement.Fate.AUFGEGANGEN_IN, placement.getFate());
            assertTrue(placement.getReason(), placement.getReason().startsWith("kein eigener Abschnitt: das Kapitel "
                    + "hat Wörter für 3 Abschnitte, Gewicht " + plan.topic(light).getWeight() + "; "));
        }
        assertTrue(plan.topic("t-b").getWeight() > plan.topic("t-c").getWeight());
        assertEquals(1400, plan.getPlannedWords());
    }

    @Test
    public void aCardsShareFixesItsWordsAndAShareWithoutEvidenceIsNoted() throws IOException {
        card("karte-rad", "Radverkehr", 0.5);
        card("karte-fuss", "Fußverkehr", 0);
        card("karte-kosten", "Kosten", 0.3);
        evidence("karte-rad", 2, 1);
        evidence("karte-fuss", 9, 6);

        SectionPlan plan = planner(4000).plan(TIME);

        assertEquals(2, plan.getChapters().size());
        assertEquals(2000, plan.getChapters().get(0).getWords());
        assertEquals(0.5, plan.getChapters().get(0).getShare(), 1e-9);
        assertEquals(2000, plan.getChapters().get(1).getWords());
        assertTrue(Double.isNaN(plan.getChapters().get(1).getShare()));
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Die Karte „Kosten“ hat einen Anteil von "
                + "30 %, aber keine direkten Belege; ihr Anteil geht an die übrigen Kapitel."));
    }

    @Test
    public void aFoundTopicNamingACardByItsAnchorStandsUnderThatCard() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        found("t-helm", "Helmpflicht", "", ResearchTopic.Fence.INNEN, "anchor-concept-karte-rad");
        evidence("karte-rad", 6, 3);
        evidence("t-helm", 1, 1);

        SectionPlan plan = planner(800).plan(TIME);

        assertEquals(Collections.singletonList("kapitel-karte-rad"), chapterIds(plan));
        assertEquals(Arrays.asList("karte-rad", "t-helm"), plan.getSections().get(0).getTopicIds());
        assertEquals(Placement.Fate.AUFGEGANGEN_IN, placement(plan, "t-helm").getFate());
    }

    @Test
    public void aFoundTopicWithItsSubtopicsIsAChapterOfItsOwn() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        found("t-tempo30", "Tempo 30 in Wohngebieten", ResearchTopic.Fence.INNEN);
        found("t-zone", "Zonen vor Schulen", ResearchTopic.Fence.INNEN);
        found("t-weg", "Autobahnbau", ResearchTopic.Fence.AUSSEN);
        found("t-kind", "Spielstraßen", ResearchTopic.Fence.INNEN);
        evidence("karte-rad", 4, 2);
        evidence("t-tempo30", 8, 5);
        evidence("t-zone", 6, 4);
        evidence("t-weg", 3, 3);
        evidence("t-kind", 5, 4);
        Map<String, String> parents = new HashMap<String, String>();
        parents.put("t-zone", "t-tempo30");
        parents.put("t-kind", "t-weg");

        SectionPlan plan = planner(4500).parents(id -> parents.getOrDefault(id, "")).plan(TIME);

        SectionPlan.Chapter tempo = plan.getChapters().get(1);
        assertEquals("kapitel-t-tempo30", tempo.getId());
        assertEquals(Arrays.asList("abschnitt-t-tempo30", "abschnitt-t-zone"), sectionIds(tempo));
        // A parent outside the fence carries no chapter: the subtopic stands on its own.
        assertEquals("kapitel-t-kind", plan.getChapters().get(2).getId());
        assertEquals(Placement.Fate.NICHT_AUFGENOMMEN, placement(plan, "t-weg").getFate());
    }

    @Test
    public void aMergedTopicFollowsTheTopicItWentInto() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        card("karte-kosten", "Kosten", 0);
        found("t-dup", "Radfahren in der Stadt", ResearchTopic.Fence.INNEN);
        found("t-preis", "Preise", ResearchTopic.Fence.INNEN);
        evidence("karte-rad", 3, 2);
        evidence("t-dup", 2, 2);
        question("karte-kosten");
        memory.updateTopic(memory.topic("karte-rad").withMerged(Collections.singletonList(memory.topic("t-dup")),
                "test", TIME));
        memory.updateTopic(memory.topic("karte-kosten").withMerged(Collections.singletonList(memory.topic("t-preis")),
                "test", TIME));

        SectionPlan plan = planner(1000).plan(TIME);

        Placement dup = placement(plan, "t-dup");
        assertEquals(Placement.Fate.AUFGEGANGEN_IN, dup.getFate());
        assertEquals("abschnitt-karte-rad", dup.getSectionId());
        assertEquals("zusammengeführt mit „Radverkehr“", dup.getReason());
        Placement price = placement(plan, "t-preis");
        assertEquals(Placement.Fate.NICHT_AUFGENOMMEN, price.getFate());
        assertEquals("zusammengeführt mit „Kosten“: Kein Beleg gefunden", price.getReason());
        assertEquals(4, plan.getTopics().size());
        // The merged topic's evidence counts for the card it went into.
        assertEquals(5, plan.topic("karte-rad").getDirect());
    }

    /** A chooser that answers from a map: topic name to the chosen name, "" for none, null for a failure. */
    static final class MapChooser implements HostChooser {
        final Map<String, String> answers = new HashMap<String, String>();
        final List<List<String>> asked = new ArrayList<List<String>>();

        public Choice choose(Option topic, List<Option> candidates) {
            List<String> names = new ArrayList<String>();
            for (Option candidate : candidates) {
                names.add(candidate.getName() + "|" + candidate.getChapterTitle());
            }
            asked.add(names);
            String wanted = answers.get(topic.getName());
            if (wanted == null) {
                return Choice.failed("Zeitüberschreitung", null);
            }
            for (Option candidate : candidates) {
                if (candidate.getName().equals(wanted)) {
                    return Choice.of(candidate.getTopicId(), "passt zum Radverkehr", null);
                }
            }
            return Choice.none("passt nirgends", null);
        }

        public String modelName() {
            return "skript";
        }
    }

    @Test
    public void theModelNamesTheSectionWhenNoEvidenceIsShared() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        card("karte-parken", "Parken", 0);
        found("t-helm", "Helme für Kinder", ResearchTopic.Fence.INNEN);
        found("t-park", "Parken von Fahrrädern", ResearchTopic.Fence.INNEN);
        found("t-licht", "Fahrradbeleuchtung", ResearchTopic.Fence.INNEN);
        evidence("karte-rad", 6, 3);
        evidence("karte-parken", 6, 3);
        evidence("t-helm", 1, 1);
        evidence("t-park", 1, 1);
        evidence("t-licht", 1, 1);
        MapChooser chooser = new MapChooser();
        chooser.answers.put("Helme für Kinder", "Radverkehr");
        chooser.answers.put("Parken von Fahrrädern", "");

        SectionPlan plan = planner(1800).hostChooser(chooser).plan(TIME);

        Placement helmet = placement(plan, "t-helm");
        assertEquals("abschnitt-karte-rad", helmet.getSectionId());
        assertEquals("kein eigener Abschnitt: das Kapitel hat Wörter für 1 Abschnitt, Gewicht 2; Wahl des Modells: "
                + "passt zum Radverkehr", helmet.getReason());
        // "None" is the model's answer: shared words ("parken") do not overrule it.
        Placement parking = placement(plan, "t-park");
        assertEquals(Placement.Fate.EIGENER_ABSCHNITT, parking.getFate());
        assertEquals(SectionPlanner.COLLECTION_ID, chapterOf(plan, parking.getSectionId()));
        // A failed choice falls back to shared words; here none, so the collection takes it.
        assertEquals(SectionPlanner.COLLECTION_ID, chapterOf(plan, placement(plan, "t-licht").getSectionId()));
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Die Wahl des Abschnitts für "
                + "„Fahrradbeleuchtung“ ist fehlgeschlagen (Zeitüberschreitung); gemeinsame Wörter entschieden."));
        assertEquals("skript", plan.getModel());
        assertEquals(Arrays.asList("Radverkehr|Radverkehr", "Parken|Parken"), chooser.asked.get(0));
    }

    static String chapterOf(SectionPlan plan, String sectionId) {
        for (SectionPlan.Chapter chapter : plan.getChapters()) {
            for (SectionPlan.Section section : chapter.getSections()) {
                if (section.getId().equals(sectionId)) {
                    return chapter.getId();
                }
            }
        }
        return null;
    }

    @Test
    public void withoutAModelSharedWordsPlaceASmallFoundTopic() throws IOException {
        card("karte-parken", "Parken in der Innenstadt", 0);
        found("t-park", "Parken am Bahnhof", ResearchTopic.Fence.INNEN);
        evidence("karte-parken", 6, 3);
        evidence("t-park", 1, 1);

        SectionPlan plan = planner(800).plan(TIME);

        assertNull(chapterOf(plan, "abschnitt-t-park"));
        assertEquals("abschnitt-karte-parken", placement(plan, "t-park").getSectionId());
        assertTrue(placement(plan, "t-park").getReason(), placement(plan, "t-park").getReason()
                .endsWith("; gemeinsame Wörter mit „Parken in der Innenstadt“"));
        assertTrue(SectionPlanner.sameStem("parken", "parkenden"));
        assertFalse(SectionPlanner.sameStem("park", "parkgebühren"));
    }

    @Test
    public void aSectionListsItsEvidenceOncePerTextWithTheQuestionsAndKeepsLeadsApart() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        String first = question("karte-rad");
        String second = question("karte-rad");
        String third = question("karte-rad");
        verdict(first, "p1", "quelle-a", text(1), EvidenceVerdict.Kind.BELEGT);
        verdict(second, "p1b", "quelle-b", text(1), EvidenceVerdict.Kind.BELEGT);
        verdict(second, "p2", "quelle-c", text(2), EvidenceVerdict.Kind.HINWEIS);
        verdict(first, "p3", "quelle-d", text(3), EvidenceVerdict.Kind.HINWEIS);
        verdict(second, "p3b", "quelle-d", text(3), EvidenceVerdict.Kind.BELEGT);

        SectionPlan plan = planner(500).plan(TIME);

        SectionPlan.Section section = plan.getSections().get(0);
        assertEquals(2, section.getEvidence().size());
        SectionPlan.Evidence shared = section.getEvidence().get(0);
        assertEquals("p1", shared.getPassageId());
        assertEquals(Arrays.asList(first, second), shared.getQuestionIds());
        assertEquals(Collections.singletonList("karte-rad"), shared.getTopicIds());
        assertEquals("p3b", section.getEvidence().get(1).getPassageId());
        assertEquals(1, section.getLeads().size());
        assertEquals("p2", section.getLeads().get(0).getPassageId());
        assertEquals(3, section.getQuestions().size());
        assertEquals(QuestionEvidence.LABEL_DIRECT, section.getQuestions().get(0).getStanding());
        assertEquals(QuestionEvidence.LABEL_NONE, section.getQuestions().get(2).getStanding());
        assertEquals(third, section.getQuestions().get(2).getId());
        assertEquals(Arrays.asList("p1", "p3b"), placement(plan, "karte-rad").getPassageIds());
    }

    @Test
    public void openContradictionsGoToTheSectionOfTheirQuestionOrTopic() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        found("t-weg", "Autobahnbau", ResearchTopic.Fence.AUSSEN);
        evidence("karte-rad", 4, 2);
        String questionId = memory.questions().get(0).getId();
        List<MissionCheck.ContradictionRecord> records = Arrays.asList(
                new MissionCheck.ContradictionRecord("w1", "FRAGE", questionId, "a.example", "b.example",
                        "WIDERSPRUCH", "OFFEN"),
                new MissionCheck.ContradictionRecord("w2", "THEMA", "karte-rad", "c.example", "d.example",
                        "VEREINBAR", "OFFEN"),
                new MissionCheck.ContradictionRecord("w3", "THEMA", "t-weg", "e.example", "f.example", "UNKLAR",
                        "OFFEN"),
                new MissionCheck.ContradictionRecord("w4", "THEMA", "karte-rad", "g.example", "h.example",
                        "WIDERSPRUCH", "IM_TEXT_DARGESTELLT"));

        SectionPlan plan = planner(500).contradictions(records).plan(TIME);

        List<SectionPlan.Contradiction> open = plan.getSections().get(0).getContradictions();
        assertEquals(1, open.size());
        assertEquals("w1", open.get(0).getId());
        assertEquals("a.example", open.get(0).getSourceA());
        assertEquals("WIDERSPRUCH", open.get(0).getVerdict());
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Der offene Widerspruch w3 gehört zu keinem "
                + "Abschnitt der Gliederung."));
    }

    @Test
    public void withoutALengthEveryTopicWithEvidenceEarnsASectionsWorth() throws IOException {
        city();

        SectionPlan plan = planner(0).parents(SectionPlannerTest::parent).plan(TIME);

        assertFalse(plan.isTargetGiven());
        assertEquals(12 * SectionPlanner.SECTION_WORDS, plan.getTargetWords());
        assertEquals(12 * SectionPlanner.SECTION_WORDS, plan.getPlannedWords());
        assertTrue(plan.getNotes().toString(), plan.getNotes().contains("Kein Umfang vorgegeben: angenommen werden "
                + "450 Wörter je Thema mit direkten Belegen (12 Themen, 5400 Wörter)."));
    }

    @Test
    public void anEmptyMemoryGivesAnEmptyPlanThatSaysSo() {
        SectionPlan plan = planner(7500).plan(TIME);

        assertTrue(plan.getChapters().isEmpty());
        assertEquals(Collections.singletonList("Kein Thema hat direkte Belege; die Gliederung ist leer."),
                plan.getNotes());
    }

    // ------------------------------------------------------------------------------------------------- outline

    /**
     * The outline of the first real book (9.12.2026, "Wearables auf Baustellen") with what its run found: per chapter
     * its title, then per section the title and, for each of its two questions, the texts of direct evidence and
     * their sources as the mission report of the run lists them ("0/0": the question only had leads).
     */
    static final String[][] WEARABLES = {
            {"Technologien und Sensortypen",
                    "Biometrische Sensoren", "11/6", "5/5",
                    "Umweltsensorik in Wearables", "10/7", "0/0",
                    "Positions- und Bewegungserfassung", "0/0", "1/1",
                    "Kommunikationsinfrastruktur", "6/5", "2/1",
                    "Systemarchitektur", "3/3", "1/1"},
            {"Arbeitsschutz-Gefährdungen und Wirksamkeit",
                    "Prävention von Sturzunfällen", "1/1", "4/4",
                    "Überwachung von Hitze und Erschöpfung", "3/3", "0/0",
                    "Schutz vor Gefahrenzonen", "5/4", "0/0",
                    "Lärm- und Vibrationsschutz", "2/2", "0/0",
                    "Wirksamkeitsprüfung", "2/2", "0/0"},
            {"Recht, Datenschutz und Betriebsrat",
                    "Rechtlicher Rahmen in Deutschland", "16/8", "6/5",
                    "Datenschutz und DSGVO", "8/4", "2/1",
                    "Mitbestimmung des Betriebsrats", "9/7", "1/1",
                    "Transparenz und Information", "9/5", "1/1",
                    "Verbot der Verhaltensüberwachung", "13/5", "4/4"},
            {"Implementierung und Praxis",
                    "Kosten-Nutzen-Analyse", "1/1", "0/0",
                    "Technische Integration", "2/2", "4/4",
                    "Schulung und Akzeptanz", "2/2", "0/0",
                    "Praxisbeispiele und Fallstudien", "8/3", "3/3"}};

    /** The outline as the book run puts it into the memory: chapters and sections as found topics, in order. */
    Map<String, String> outline(String[][] rows) throws IOException {
        Map<String, String> parents = new java.util.LinkedHashMap<String, String>();
        for (int c = 0; c < rows.length; c++) {
            found("teil-" + (c + 1), rows[c][0], ResearchTopic.Fence.INNEN);
        }
        for (int c = 0; c < rows.length; c++) {
            for (int i = 1, n = 1; i < rows[c].length; i += 3, n++) {
                String id = "thema-" + (c + 1) + "-" + n;
                found(id, rows[c][i], ResearchTopic.Fence.INNEN);
                parents.put(id, "teil-" + (c + 1));
                for (String figures : new String[]{rows[c][i + 1], rows[c][i + 2]}) {
                    int direct = Integer.parseInt(figures.split("/")[0]);
                    if (direct > 0) {
                        evidence(id, direct, Integer.parseInt(figures.split("/")[1]));
                    } else {
                        verdict(question(id), "p-hinweis-" + questions, id + "-hinweis", text(1000 + questions),
                                EvidenceVerdict.Kind.HINWEIS);
                    }
                }
            }
        }
        return parents;
    }

    static List<String> titles(List<SectionPlan.Section> sections) {
        List<String> titles = new ArrayList<String>();
        for (SectionPlan.Section section : sections) {
            titles.add(section.getTitle());
        }
        return titles;
    }

    /**
     * The first real book lost three sections of its outline: its chapters had 62, 31, 99 and 34 of the weight, so
     * chapters 2 and 4 had words for three sections and their lightest topics ("Lärm- und Vibrationsschutz",
     * "Wirksamkeitsprüfung", "Kosten-Nutzen-Analyse") went into other sections, while chapter 3 had words to spare,
     * split a section by its questions and put a question over the part as its heading.
     */
    @Test
    public void anOutlineKeepsEverySectionAndNoQuestionBecomesAHeading() throws IOException {
        final Map<String, String> parents = outline(WEARABLES);
        List<String> chapters = Arrays.asList("teil-1", "teil-2", "teil-3", "teil-4");

        SectionPlan plan = bounded(9000).parents(id -> parents.getOrDefault(id, "")).outlineChapters(chapters)
                .givenOrder(true).plan(TIME);

        List<String> expected = new ArrayList<String>();
        for (String[] row : WEARABLES) {
            for (int i = 1; i < row.length; i += 3) {
                expected.add(row[i]);
            }
        }
        assertEquals(19, expected.size());
        assertEquals("every section of the outline, in its order", expected, titles(plan.getSections()));
        for (SectionPlan.Section section : plan.getSections()) {
            assertFalse("no part of a split section: " + section.getId(), section.getId().contains("-teil-"));
            assertFalse("no question as a heading: " + section.getTitle(), section.getTitle().endsWith("?"));
            assertEquals("one topic per section", Collections.singletonList(section.getTopicId()),
                    section.getTopicIds());
            assertEquals("both questions of the outline stay with their section", 2, section.getQuestions().size());
            assertTrue("bound by its material: " + section.getTitle(),
                    section.getWords() <= SectionPlanner.WORDS_PER_PASSAGE * material(section));
        }
        for (String id : parents.keySet()) {
            assertEquals(id, Placement.Fate.EIGENER_ABSCHNITT, placement(plan, id).getFate());
        }
        // The chapters weigh by their sections, 5, 5, 5 and 4 of 19, not by 62, 31, 99 and 34 of the evidence; the
        // work list rounds every chapter down (2,368 / 2,368 / 2,368 / 1,895), the plan gives the word left over to
        // the first, so that the chapters add up to the book.
        List<Integer> chapterWords = new ArrayList<Integer>();
        for (SectionPlan.Chapter chapter : plan.getChapters()) {
            assertEquals(SectionPlan.ChapterKind.GLIEDERUNG, chapter.getKind());
            chapterWords.add(chapter.getWords());
        }
        assertEquals(Arrays.asList(2369, 2368, 2368, 1895), chapterWords);
        // A thin section is short, not padded: one text of direct evidence holds 70 words. The lead of its other
        // question, which nothing answers, held 70 more until 10.12.2026; the writer does not get it.
        assertEquals(70, plan.section("abschnitt-thema-4-1").getWords());
        assertEquals(1, plan.section("abschnitt-thema-4-1").getLeads().size());
        assertEquals("Kosten-Nutzen-Analyse", plan.section("abschnitt-thema-4-1").getTitle());
        for (String note : plan.getNotes()) {
            assertFalse(note, note.contains("kein eigener Abschnitt") || note.contains("bildet aber nur"));
        }
        for (String id : chapters) {
            assertEquals("a chapter is a heading, not a topic without a question", SectionPlanner.OUTLINE_HEADING,
                    placement(plan, id).getReason());
        }
        assertEquals(plan.toJson(), SectionPlan.fromJson(plan.toJson()).toJson());
        assertEquals(plan.toJson(), bounded(9000).parents(id -> parents.getOrDefault(id, ""))
                .outlineChapters(chapters).givenOrder(true).plan(TIME).toJson());
    }

    /**
     * The same outline with fewer words than the floor of 350 for each of its 19 sections (6,000 words are 316 per
     * section). An outline keeps every section, so the floor cannot hold; without any floor the words went by the
     * evidence alone and "Positions- und Bewegungserfassung" got 52 words though its material held 140 (70 since
     * 10.12.2026: the lead of its question without direct evidence is no material).
     */
    @Test
    public void anOutlineWithLessThanTheFloorPerSectionStillGivesEverySectionHalfTheAverage() throws IOException {
        final Map<String, String> parents = outline(WEARABLES);
        List<String> chapters = Arrays.asList("teil-1", "teil-2", "teil-3", "teil-4");

        for (int total : new int[]{6000, 4000}) {
            SectionPlan plan = bounded(total).parents(id -> parents.getOrDefault(id, "")).outlineChapters(chapters)
                    .givenOrder(true).plan(TIME);

            assertEquals(19, plan.getSections().size());
            for (SectionPlan.Chapter chapter : plan.getChapters()) {
                int average = chapter.getWords() / chapter.getSections().size();
                assertTrue("the case of this test: " + average, average < SectionPlanner.SECTION_FLOOR);
                for (SectionPlan.Section section : chapter.getSections()) {
                    int material = SectionPlanner.WORDS_PER_PASSAGE * material(section);
                    assertTrue(total + " words, " + section.getTitle() + ": " + section.getWords(),
                            section.getWords() >= Math.min(material, average / 2));
                    assertTrue(section.getTitle(), section.getWords() <= material);
                }
            }
            if (total == 6000) {
                assertEquals("its one text of direct evidence holds 70 words", 70,
                        plan.section("abschnitt-thema-1-3").getWords());
                assertEquals("Positions- und Bewegungserfassung", plan.section("abschnitt-thema-1-3").getTitle());
                assertEquals(70, plan.section("abschnitt-thema-4-1").getWords());
            }
        }
    }

    /**
     * Leads are no content (the review of the second real book, 10.12.2026): a section of the outline whose
     * questions only have leads is not planned, as any topic without direct evidence. Before, it kept its place and
     * was written from the leads.
     */
    @Test
    public void anOutlineSectionWithLeadsAloneIsNotPlannedAndNeitherIsOneWithoutAnyEvidence() throws IOException {
        found("teil-1", "Implementierung und Praxis", ResearchTopic.Fence.INNEN);
        found("thema-1", "Technische Integration", ResearchTopic.Fence.INNEN);
        found("thema-2", "Kosten-Nutzen-Analyse", ResearchTopic.Fence.INNEN);
        found("thema-3", "Förderprogramme", ResearchTopic.Fence.INNEN);
        final Map<String, String> parents = new HashMap<String, String>();
        for (String id : new String[]{"thema-1", "thema-2", "thema-3"}) {
            parents.put(id, "teil-1");
        }
        evidence("thema-1", 4, 4);
        String roi = question("thema-2");
        verdict(roi, "p-l1", "hinweis-a", text(901), EvidenceVerdict.Kind.HINWEIS);
        verdict(roi, "p-l2", "hinweis-b", text(902), EvidenceVerdict.Kind.HINWEIS);
        String funding = question("thema-3");
        verdict(funding, "p-k1", "kein-a", text(903), EvidenceVerdict.Kind.KEIN);

        SectionPlan plan = bounded(2000).parents(id -> parents.getOrDefault(id, ""))
                .outlineChapters(Collections.singletonList("teil-1")).givenOrder(true).plan(TIME);

        assertEquals(Collections.singletonList("Technische Integration"), titles(plan.getSections()));
        Placement leads = placement(plan, "thema-2");
        assertEquals("leads alone are nothing to write a section from", Placement.Fate.NICHT_AUFGENOMMEN,
                leads.getFate());
        assertEquals("keine direkten Belege, nur weiterführende Hinweise", leads.getReason());
        Placement none = placement(plan, "thema-3");
        assertEquals("nothing to write from", Placement.Fate.NICHT_AUFGENOMMEN, none.getFate());
        assertEquals(QuestionEvidence.LABEL_NONE, none.getReason());
        for (SectionPlan.Section section : plan.getSections()) {
            for (SectionPlan.Question listed : section.getQuestions()) {
                assertFalse("no section takes the question that only has leads", listed.getId().equals(roi));
            }
        }

        // The same memory without a given outline: the same fate, as it always was.
        SectionPlan free = bounded(2000).parents(id -> parents.getOrDefault(id, "")).plan(TIME);
        assertEquals(Collections.singletonList("Technische Integration"), titles(free.getSections()));
        assertEquals("keine direkten Belege, nur weiterführende Hinweise", placement(free, "thema-2").getReason());
        assertEquals("noch keine Frage zu diesem Thema gestellt", placement(free, "teil-1").getReason());
    }

    /**
     * Chapters 3 and 4 of the second real book (10.12.2026) with what its run found, in the form of
     * {@link #WEARABLES}. "Dokumentationspflichten" had no direct evidence, ten leads, and was written from them: six
     * sentences, none on its subject.
     */
    static final String[][] SECOND_BOOK = {
            {"Recht, Datenschutz und Betriebsrat in Deutschland",
                    "Datenschutzrechtliche Grundlagen", "2/2", "4/1",
                    "Mitbestimmung des Betriebsrats", "2/2", "8/4",
                    "Arbeitsrechtliche Grenzen", "6/2", "1/1",
                    "Dokumentationspflichten", "0/0", "0/0",
                    "Transparenz und Information", "3/3", "2/1"},
            {"Implementierung, Kosten und Praxis",
                    "Kosten-Nutzen-Analyse", "1/1", "1/1",
                    "Implementierungsstrategien", "1/1", "1/1",
                    "Praxisbeispiele und Fallstudien", "3/3", "2/1",
                    "Grenzen der Technologie", "1/1", "1/1",
                    "Zukunftsausblick", "4/2", "1/1"}};

    @Test
    public void theWordsOfAnOutlineSectionWithLeadsAloneGoToTheOtherSectionsOfItsChapter() throws IOException {
        final Map<String, String> parents = outline(SECOND_BOOK);
        List<String> chapters = Arrays.asList("teil-1", "teil-2");

        SectionPlan plan = bounded(3000).parents(id -> parents.getOrDefault(id, "")).outlineChapters(chapters)
                .givenOrder(true).plan(TIME);

        assertEquals("the outline without the section that only has leads", Arrays.asList(
                "Datenschutzrechtliche Grundlagen", "Mitbestimmung des Betriebsrats", "Arbeitsrechtliche Grenzen",
                "Transparenz und Information", "Kosten-Nutzen-Analyse", "Implementierungsstrategien",
                "Praxisbeispiele und Fallstudien", "Grenzen der Technologie", "Zukunftsausblick"),
                titles(plan.getSections()));
        Placement out = placement(plan, "thema-1-4");
        assertEquals(Placement.Fate.NICHT_AUFGENOMMEN, out.getFate());
        assertEquals("keine direkten Belege, nur weiterführende Hinweise", out.getReason());
        for (SectionPlan.Section section : plan.getSections()) {
            for (SectionPlan.Question listed : section.getQuestions()) {
                assertFalse("its questions stand in no section: " + listed.getId(),
                        "thema-1-4".equals(listed.getTopicId()));
            }
        }
        // Both chapters have five sections in the outline, so each keeps half the book: the chapter with four
        // planned sections is not cut to four ninths, and its four sections share what the fifth would have had.
        SectionPlan.Chapter law = plan.getChapters().get(0);
        SectionPlan.Chapter practice = plan.getChapters().get(1);
        assertEquals(1500, law.getWords());
        assertEquals(1500, practice.getWords());
        assertEquals(4, law.getSections().size());
        int planned = 0;
        for (SectionPlan.Section section : law.getSections()) {
            planned += section.getWords();
            assertTrue(section.getTitle() + ": " + section.getWords(), section.getWords() > 1500 / 5);
        }
        assertEquals("the material of the four sections holds the chapter's words", 1500, planned);
        assertEquals(0, law.getShortfall());
    }

    @Test
    public void anOutlineWhoseStockOnlyHoldsLeadsGivesNoSectionAndThePlanSaysSo() throws IOException {
        found("teil-1", "Implementierung und Praxis", ResearchTopic.Fence.INNEN);
        found("teil-2", "Kosten", ResearchTopic.Fence.INNEN);
        found("thema-1", "Schulung und Akzeptanz", ResearchTopic.Fence.INNEN);
        found("thema-2", "Kosten-Nutzen-Analyse", ResearchTopic.Fence.INNEN);
        final Map<String, String> parents = new HashMap<String, String>();
        parents.put("thema-1", "teil-1");
        parents.put("thema-2", "teil-2");
        verdict(question("thema-1"), "p-l1", "hinweis-a", text(911), EvidenceVerdict.Kind.HINWEIS);
        verdict(question("thema-2"), "p-l2", "hinweis-b", text(912), EvidenceVerdict.Kind.HINWEIS);
        verdict(question("thema-2"), "p-l3", "hinweis-c", text(913), EvidenceVerdict.Kind.HINWEIS);

        SectionPlan plan = bounded(3000).parents(id -> parents.getOrDefault(id, ""))
                .outlineChapters(Arrays.asList("teil-1", "teil-2")).givenOrder(true).plan(TIME);

        assertTrue("leads are no content: no section", plan.getSections().isEmpty());
        assertTrue(plan.getChapters().isEmpty());
        assertEquals(Collections.singletonList("Kein Thema hat direkte Belege; die Gliederung ist leer."),
                plan.getNotes());
        for (String id : parents.keySet()) {
            assertEquals("keine direkten Belege, nur weiterführende Hinweise", placement(plan, id).getReason());
        }
    }

    /**
     * The second real book told one passage on geofencing in three sections: it was direct evidence of one question
     * and only a lead of two others, and the sections with the lead come first in the book. A text that answers a
     * question in one planned section is no lead of another.
     */
    @Test
    public void aTextThatIsDirectEvidenceOfOneSectionIsNoLeadOfAnother() throws IOException {
        String geofencing = "Mittels GPS-Tracking und Geofencing kann sichergestellt werden, dass Beschäftigte in "
                + "festgelegten Sicherheitszonen verbleiben.";
        found("teil-1", "Technologien und Sensortypen", ResearchTopic.Fence.INNEN);
        found("teil-2", "Arbeitsschutz-Gefährdungen und praktische Wirksamkeit", ResearchTopic.Fence.INNEN);
        found("thema-1-1", "Sensorische Grundlagen", ResearchTopic.Fence.INNEN);
        found("thema-2-1", "Physische Gefährdungen", ResearchTopic.Fence.INNEN);
        found("thema-2-3", "Umgebungsmonitoring", ResearchTopic.Fence.INNEN);
        final Map<String, String> parents = new HashMap<String, String>();
        parents.put("thema-1-1", "teil-1");
        parents.put("thema-2-1", "teil-2");
        parents.put("thema-2-3", "teil-2");
        String sensors = question("thema-1-1");
        verdict(sensors, "p-sensor", "quelle-1", text(1), EvidenceVerdict.Kind.BELEGT);
        verdict(sensors, "p-geo", "quelle-2", geofencing, EvidenceVerdict.Kind.HINWEIS);
        verdict(sensors, "p-eigen", "quelle-4", text(2), EvidenceVerdict.Kind.HINWEIS);
        verdict(sensors, "p-beide", "quelle-5", text(3), EvidenceVerdict.Kind.HINWEIS);
        String hazards = question("thema-2-1");
        verdict(hazards, "p-gefahr", "quelle-3", text(4), EvidenceVerdict.Kind.BELEGT);
        verdict(hazards, "p-geo", "quelle-2", geofencing, EvidenceVerdict.Kind.HINWEIS);
        verdict(hazards, "p-beide", "quelle-5", text(3), EvidenceVerdict.Kind.HINWEIS);
        String zones = question("thema-2-3");
        verdict(zones, "p-geo", "quelle-2", geofencing, EvidenceVerdict.Kind.BELEGT);

        SectionPlan plan = bounded(3000).parents(id -> parents.getOrDefault(id, ""))
                .outlineChapters(Arrays.asList("teil-1", "teil-2")).givenOrder(true).plan(TIME);

        assertEquals(Arrays.asList("Sensorische Grundlagen", "Physische Gefährdungen", "Umgebungsmonitoring"),
                titles(plan.getSections()));
        SectionPlan.Section first = plan.section("abschnitt-thema-1-1");
        SectionPlan.Section second = plan.section("abschnitt-thema-2-1");
        SectionPlan.Section third = plan.section("abschnitt-thema-2-3");
        assertEquals("the section it answers a question in keeps it", Collections.singletonList("p-geo"),
                passageIds(third.getEvidence()));
        assertTrue(third.getLeads().isEmpty());
        assertEquals("its own lead and the one it shares with another section, not the text told elsewhere",
                Arrays.asList("p-eigen", "p-beide"), passageIds(first.getLeads()));
        assertEquals("a lead that is direct evidence nowhere stays a lead of every section that has it",
                Collections.singletonList("p-beide"), passageIds(second.getLeads()));
        assertEquals(Collections.singletonList("p-sensor"), passageIds(first.getEvidence()));
        // the text left out is no material of the section: three and two texts, not four and three
        assertEquals(3 * SectionPlanner.WORDS_PER_PASSAGE, first.getWords());
        assertEquals(2 * SectionPlanner.WORDS_PER_PASSAGE, second.getWords());
        assertEquals(SectionPlanner.WORDS_PER_PASSAGE, third.getWords());
    }

    /**
     * The writer of the plan leaves out the leads of a question without direct evidence wherever the section has an
     * answered question. The plan counted them as material all the same: a section with two direct passages and ten
     * such leads was planned with 840 words, of which the writer got two passages, and the report then read "Ziel
     * 840" against some 150 written. The section's words follow what is handed over; a lead of the answered question
     * still counts.
     */
    @Test
    public void theLeadsOfAQuestionWithoutDirectEvidenceAreNoMaterialOfItsSection() throws IOException {
        found("teil-1", "Technologien und Sensortypen", ResearchTopic.Fence.INNEN);
        found("thema-1-1", "Sensorische Grundlagen", ResearchTopic.Fence.INNEN);
        found("thema-1-2", "Datenübertragung", ResearchTopic.Fence.INNEN);
        final Map<String, String> parents = new HashMap<String, String>();
        parents.put("thema-1-1", "teil-1");
        parents.put("thema-1-2", "teil-1");
        String answered = question("thema-1-1");
        verdict(answered, "p-d1", "quelle-1", text(1), EvidenceVerdict.Kind.BELEGT);
        verdict(answered, "p-d2", "quelle-2", text(2), EvidenceVerdict.Kind.BELEGT);
        verdict(answered, "p-own-lead", "quelle-3", text(3), EvidenceVerdict.Kind.HINWEIS);
        String open = question("thema-1-1");
        for (int i = 0; i < 10; i++) {
            verdict(open, "p-l" + i, "quelle-" + (10 + i), text(10 + i), EvidenceVerdict.Kind.HINWEIS);
        }
        // a lead both questions share counts once, through the answered one
        verdict(answered, "p-shared", "quelle-4", text(30), EvidenceVerdict.Kind.HINWEIS);
        verdict(open, "p-shared", "quelle-4", text(30), EvidenceVerdict.Kind.HINWEIS);
        String radio = question("thema-1-2");
        for (int i = 0; i < 8; i++) {
            verdict(radio, "p-r" + i, "quelle-" + (40 + i), text(40 + i), EvidenceVerdict.Kind.BELEGT);
        }

        SectionPlan plan = bounded(3000).parents(id -> parents.getOrDefault(id, ""))
                .outlineChapters(Collections.singletonList("teil-1")).givenOrder(true).plan(TIME);

        SectionPlan.Section first = plan.section("abschnitt-thema-1-1");
        SectionPlan.Section second = plan.section("abschnitt-thema-1-2");
        assertEquals("two direct passages, the answered question's own lead and the shared one: not 14 texts",
                4 * SectionPlanner.WORDS_PER_PASSAGE, first.getWords());
        assertEquals(8 * SectionPlanner.WORDS_PER_PASSAGE, second.getWords());
        assertEquals("the plan still lists the leads; the writer decides what it hands over", 12,
                first.getLeads().size());
    }

    /**
     * The passages of a section the writer of the plan is handed: its direct evidence and the leads that serve a
     * question with direct evidence. The leads of a question nothing answers stay in the plan and are left out there.
     */
    static int material(SectionPlan.Section section) {
        java.util.Set<String> answered = new java.util.HashSet<String>();
        for (SectionPlan.Evidence direct : section.getEvidence()) {
            answered.addAll(direct.getQuestionIds());
        }
        int passages = section.getEvidence().size();
        for (SectionPlan.Evidence lead : section.getLeads()) {
            passages += Collections.disjoint(lead.getQuestionIds(), answered) ? 0 : 1;
        }
        return passages;
    }

    static List<String> passageIds(List<SectionPlan.Evidence> entries) {
        List<String> ids = new ArrayList<String>();
        for (SectionPlan.Evidence entry : entries) {
            ids.add(entry.getPassageId());
        }
        return ids;
    }

    /** A card beside the chapters of an outline keeps the words its weight earns; only the outline shares anew. */
    @Test
    public void theChaptersOfAnOutlineShareByTheirSectionsWhatTheirEvidenceEarnsTogether() throws IOException {
        card("karte-rad", "Radverkehr", 0);
        evidence("karte-rad", 6, 4);
        found("teil-1", "Recht", ResearchTopic.Fence.INNEN);
        found("teil-2", "Kosten", ResearchTopic.Fence.INNEN);
        final Map<String, String> parents = new HashMap<String, String>();
        for (String id : new String[]{"recht-a", "recht-b", "recht-c"}) {
            found(id, "Recht " + id, ResearchTopic.Fence.INNEN);
            parents.put(id, "teil-1");
            evidence(id, 5, 3);
        }
        found("kosten-a", "Kosten a", ResearchTopic.Fence.INNEN);
        parents.put("kosten-a", "teil-2");
        evidence("kosten-a", 1, 1);

        SectionPlan plan = planner(4500).parents(id -> parents.getOrDefault(id, ""))
                .outlineChapters(Arrays.asList("teil-1", "teil-2")).plan(TIME);

        // Weights 10, 24 and 2: the card gets 350 + 3450 * 10 / 36 words as before; the outline's 3192 go three to
        // one by its sections, not twelve to one by its evidence.
        assertEquals(Arrays.asList("kapitel-karte-rad", "kapitel-teil-1", "kapitel-teil-2"), chapterIds(plan));
        assertEquals(1308, plan.getChapters().get(0).getWords());
        assertEquals(2394, plan.getChapters().get(1).getWords());
        assertEquals(798, plan.getChapters().get(2).getWords());
        assertEquals("the card's chapter still splits by its questions and words, as before",
                SectionPlan.ChapterKind.KARTE, plan.getChapters().get(0).getKind());
        assertEquals(3, plan.getChapters().get(1).getSections().size());
    }

    @Test
    public void thePlanIsTheSameEveryTimeAndSurvivesItsJson() throws IOException {
        city();
        List<MissionCheck.ContradictionRecord> records = Collections.singletonList(
                new MissionCheck.ContradictionRecord("w1", "THEMA", "t-tempo30", "a.example", "b.example", "UNKLAR",
                        "OFFEN"));

        SectionPlan plan = planner(7500).parents(SectionPlannerTest::parent).contradictions(records).plan(TIME);
        SectionPlan again = planner(7500).parents(SectionPlannerTest::parent).contradictions(records).plan(TIME);

        assertEquals(plan.toJson(), again.toJson());
        SectionPlan read = SectionPlan.fromJson(plan.toJson());
        assertEquals(plan.toJson(), read.toJson());
        assertEquals(plan.getPlacements().size(), read.getPlacements().size());
        assertEquals(Placement.Fate.AUFGEGANGEN_IN, placement(read, "t-carsharing").getFate());
        assertEquals("w1", read.section("abschnitt-t-tempo30").getContradictions().get(0).getId());
    }
}
