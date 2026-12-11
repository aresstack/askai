package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.Passage;
import com.aresstack.askai.research.domain.Sentence;
import com.aresstack.askai.research.domain.SourceCapture;
import com.aresstack.askai.research.domain.basket.BasketReader;
import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.domain.scope.ResearchDeliverable;
import com.aresstack.askai.research.domain.scope.ResearchScopeDraft;
import com.aresstack.askai.research.domain.scope.ScopeFacet;
import com.aresstack.askai.research.domain.scope.SynthesisPolicy;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.knowledge.processing.FilePassageVectorStore;
import com.aresstack.askai.research.knowledge.processing.FileResearchProjectRepository;
import com.aresstack.askai.research.knowledge.processing.ResearchProjectPassageStore;
import com.aresstack.askai.research.sources.ResearchSourceRecord;
import com.aresstack.askai.research.sources.SourceStatus;
import com.aresstack.askai.research.store.ResearchProjectContext;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * The basket of a workspace as the app leaves it on disk. Every file is written by the app's own writers: the scope
 * by the scope store, the sources by the source repository, captures, passages and vectors by the passage store of
 * the knowledge processing.
 */
public class WorkspaceBasketTest {

    private static final String PROJECT = "chat-1";
    private static final String MISSION = "Wie machen Städte den Schulweg von Kindern sicherer?";
    private static final String LONG_TEXT = String.join(" ", Collections.nCopies(120, "Schulstraßen sperren."));

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    // --------------------------------------------------------------------------------------------- a full workspace

    @Test
    public void readsMissionFenceLengthSourcesAndPassages() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION)
                .putFacet(new ScopeFacet("schulstrassen", "Schulstraßen", ScopeFacet.Status.CONFIRMED, ""))
                .putFacet(new ScopeFacet("tempo", "Tempo 30", ScopeFacet.Status.PROVISIONAL, ""))
                .putFacet(new ScopeFacet("elterntaxi", "Elterntaxis auf dem Land", ScopeFacet.Status.EXCLUDED, ""))
                .addExclusion("Kaufberatung für Fahrräder")
                .geographicScope("Deutschland und Österreich")
                .temporalScope("seit 2015")
                .deliverable(new ResearchDeliverable(20, 30, ResearchDeliverable.LengthUnit.PAGES,
                        SynthesisPolicy.defaults())));
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/schulstrassen", SourceStatus.NEW,
                LONG_TEXT);
        source(project, "src-b", "Tempo 30 vor Schulen", "https://adac.example/tempo30", SourceStatus.ACCEPTED,
                LONG_TEXT);
        // twelve passages: the tenth must not come before the second
        List<String> texts = new ArrayList<String>();
        for (int i = 0; i < 12; i++) {
            texts.add("Absatz " + i + " über Schulstraßen.");
        }
        passages(project, "cap-a", "src-a", 10L, "de", texts);
        passages(project, "cap-b", "src-b", 10L, "de", Arrays.asList("Tempo 30 senkt die Unfallzahlen."));

        WorkspaceBasket basket = WorkspaceBasket.read(project, "de");

        assertEquals("the scope carries no title", "", basket.getTitle());
        assertEquals("de", basket.getLanguage());
        assertEquals(MISSION, basket.getMission());
        assertEquals(MISSION, basket.getFence().getMission());
        assertEquals("only a confirmed facet is a boundary", Arrays.asList("Schulstraßen"),
                basket.getFence().getIncluded());
        assertEquals(Arrays.asList("Elterntaxis auf dem Land", "Kaufberatung für Fahrräder"),
                basket.getFence().getExcluded());
        assertEquals("Deutschland und Österreich", basket.getFence().getPlace());
        assertEquals("seit 2015", basket.getFence().getTime());
        assertEquals("20 to 30 pages: the upper end, 30 pages of 300 words", 9000, basket.getTargetWords());
        assertEquals("the range the scope asks for: 20 pages", 6000, basket.getRequestedMinWords());
        assertEquals("and 30 pages", 9000, basket.getRequestedMaxWords());
        assertEquals("a title changes nothing of the length", 6000,
                basket.withTitle("Sichere Schulwege").getRequestedMinWords());
        assertEquals(9000, basket.withTitle("Sichere Schulwege").getRequestedMaxWords());
        assertEquals(9000, basket.withTitle("Sichere Schulwege").getTargetWords());

        List<SourceBasket.SourceRef> sources = basket.getBasket().getSources();
        assertEquals(2, sources.size());
        assertEquals("src-a", sources.get(0).getSourceId());
        assertEquals("Schulstraßen in Wien", sources.get(0).getTitle());
        assertEquals("https://wien.example/schulstrassen", sources.get(0).getUrl());
        assertEquals("src-b", sources.get(1).getSourceId());
        assertEquals("Tempo 30 vor Schulen", sources.get(1).getTitle());
        assertEquals("https://adac.example/tempo30", sources.get(1).getUrl());

        List<BasketReader.Passage> read = basket.getReader().passages(sources.get(0));
        assertEquals(12, read.size());
        for (int i = 0; i < 12; i++) {
            assertEquals("reading order", "Absatz " + i + " über Schulstraßen.", read.get(i).getText());
            assertEquals("cap-a#p" + i, read.get(i).getPassageId());
            assertEquals("Kapitel " + i, read.get(i).getHeading());
        }
        assertEquals(1, basket.getReader().passages(sources.get(1)).size());
        assertEquals(13, basket.getPassageCount());
        assertTrue(basket.getSourcesWithoutPassages().isEmpty());
        assertTrue("the app's files are where the app writes them",
                new File(project.getProjectDirectory(), "scope-draft.json").isFile()
                        && new File(project.getProjectDirectory(), "sources/src-a.properties").isFile()
                        && new File(project.getProjectDirectory(), "knowledge/project.properties").isFile());
    }

    @Test
    public void readsTheSameFromTheProjectDirectoryAlone() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/a", SourceStatus.REVIEWED, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "de", Arrays.asList("Ein Absatz.", "Noch ein Absatz."));

        WorkspaceBasket byId = WorkspaceBasket.read(project.getProjectDirectory(), PROJECT, "de");
        WorkspaceBasket anyProject = WorkspaceBasket.read(project.getProjectDirectory(), null, null);

        assertEquals(2, byId.getPassageCount());
        assertEquals(2, anyProject.getPassageCount());
        assertEquals("src-a", anyProject.getBasket().getSources().get(0).getSourceId());
        assertFalse("a mission alone is a fence without bounds", byId.getFence().hasBounds());
    }

    // --------------------------------------------------------------------------------------------- which sources count

    @Test
    public void onlyReadSourcesThatAreNotSetAsideAreInTheBasket() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-new", "Neu gelesen", "https://a.example/1", SourceStatus.NEW, LONG_TEXT);
        source(project, "src-reviewed", "Geprüft", "https://a.example/2", SourceStatus.REVIEWED, LONG_TEXT);
        source(project, "src-accepted", "Übernommen", "https://a.example/3", SourceStatus.ACCEPTED, LONG_TEXT);
        source(project, "src-excluded", "Ausgeschlossen", "https://a.example/4", SourceStatus.EXCLUDED, LONG_TEXT);
        source(project, "src-duplicate", "Doppelt", "https://a.example/5", SourceStatus.DUPLICATE, LONG_TEXT);
        source(project, "src-superseded", "Ersetzt", "https://a.example/6", SourceStatus.SUPERSEDED, LONG_TEXT);
        source(project, "src-parked", "Geparkt", "https://a.example/7", SourceStatus.PARKED, "");
        source(project, "src-unprocessed", "Noch nicht verarbeitet", "https://a.example/8", SourceStatus.NEW,
                LONG_TEXT);
        for (String id : Arrays.asList("new", "reviewed", "accepted", "excluded", "duplicate", "superseded")) {
            passages(project, "cap-" + id, "src-" + id, 10L, "de", Arrays.asList("Absatz aus " + id + "."));
        }
        // a capture whose source the repository does not know: its passages belong to no source of the basket
        passages(project, "cap-unknown", "src-unknown", 10L, "de", Arrays.asList("Absatz ohne Quelle."));

        WorkspaceBasket basket = WorkspaceBasket.read(project, "de");

        assertEquals(Arrays.asList("src-accepted", "src-new", "src-reviewed"), ids(basket.getBasket().getSources()));
        assertEquals(3, basket.getPassageCount());
        assertEquals("a source that counts but has no passage is named, not dropped silently",
                Arrays.asList("src-unprocessed"), ids(basket.getSourcesWithoutPassages()));
        assertEquals("Noch nicht verarbeitet", basket.getSourcesWithoutPassages().get(0).getTitle());
        assertTrue("no passage of a source outside the basket", basket.getReader().passages(
                new SourceBasket.SourceRef("src-excluded", "", "", "")).isEmpty());
    }

    @Test
    public void aSourceReadAgainGivesOnlyThePassagesOfItsNewestCapture() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/a", SourceStatus.NEW, LONG_TEXT);
        passages(project, "cap-old", "src-a", 10L, "de", Arrays.asList("Der alte Stand.", "Noch der alte Stand."));
        passages(project, "cap-new", "src-a", 20L, "de", Arrays.asList("Der neue Stand."));

        WorkspaceBasket basket = WorkspaceBasket.read(project, "de");

        List<BasketReader.Passage> read = basket.getReader().passages(basket.getBasket().getSources().get(0));
        assertEquals(1, read.size());
        assertEquals("Der neue Stand.", read.get(0).getText());
    }

    /**
     * The follow-up's effect credits a found source only with a text no other source of the basket carries, keyed as
     * the evidence check keys it: by what the check reads of a passage. Two passages alike in what it reads are one
     * text, whatever follows.
     */
    @Test
    public void theCarriersOfATextAreTheSourcesWhosePassagesReadAlikeAsFarAsTheCheckReads() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        String shared = String.join(" ", Collections.nCopies(20, "Schulstraßen sperren den Verkehr."));
        source(project, "src-a", "A", "https://a.example/1", SourceStatus.NEW, LONG_TEXT);
        source(project, "src-b", "B", "https://b.example/1", SourceStatus.ACCEPTED, LONG_TEXT);
        source(project, "src-c", "C", "https://c.example/1", SourceStatus.NEW, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "de", Arrays.asList(shared + " Wien zuerst."));
        passages(project, "cap-b", "src-b", 10L, "de", Arrays.asList(shared + " Dann Graz."));
        passages(project, "cap-c", "src-c", 10L, "de", Arrays.asList("Tempo 30 senkt die Unfallzahlen."));
        WorkspaceBasket basket = WorkspaceBasket.read(project, "de");

        java.util.Map<String, java.util.Set<String>> carriers = FollowUpEffect.carriers(basket, shared.length());

        assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList("src-a", "src-b")),
                carriers.get(com.aresstack.askai.research.memory.PassageText.key(shared)));
        assertEquals(new java.util.LinkedHashSet<String>(Arrays.asList("src-c")),
                carriers.get(com.aresstack.askai.research.memory.PassageText.key("Tempo 30 senkt die Unfallzahlen.")));
        assertEquals(2, carriers.size());
        assertEquals("read whole, the two passages are two texts", 3, FollowUpEffect.carriers(basket, 4000).size());
    }

    @Test
    public void theCaptureFillsWhatTheSourceRecordLacks() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-a", "", "", SourceStatus.ACCEPTED, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "de", Arrays.asList("Ein Absatz."));

        SourceBasket.SourceRef source = WorkspaceBasket.read(project, "de").getBasket().getSources().get(0);

        assertEquals("Titel von cap-a", source.getTitle());
        assertEquals("https://capture.example/cap-a", source.getUrl());
    }

    // --------------------------------------------------------------------------------------------- length, language, title

    @Test
    public void theLengthComesFromTheDeliverableElseFromTheMissionElseItIsOpen() {
        assertEquals("words are taken as they are", 8000, WorkspaceBasket.targetWords(ResearchScopeDraft.builder()
                .mission(MISSION).deliverable(new ResearchDeliverable(8000, 8000,
                        ResearchDeliverable.LengthUnit.WORDS, SynthesisPolicy.defaults())).build()));
        assertEquals("the deliverable goes before the mission", 3000, WorkspaceBasket.targetWords(
                ResearchScopeDraft.builder().mission(MISSION + " Umfang: 40 Seiten.")
                        .deliverable(new ResearchDeliverable(10, 10, ResearchDeliverable.LengthUnit.PAGES,
                                SynthesisPolicy.defaults())).build()));
        assertEquals("the mission names the length when the deliverable has none", 9000,
                WorkspaceBasket.targetWords(ResearchScopeDraft.builder()
                        .mission(MISSION + " Das Buch soll 20 bis 30 Seiten haben.").build()));
        assertEquals("no length: the run takes its default", 0,
                WorkspaceBasket.targetWords(ResearchScopeDraft.builder().mission(MISSION).build()));

        // the bounds of a range: the report states the range, the plan works with its upper end
        assertArrayEquals("the mission of the second real book: 20 to 30 pages", new int[]{6000, 9000, 9000},
                WorkspaceBasket.lengthWords(ResearchScopeDraft.builder()
                        .mission(MISSION + " Das Buch soll 20 bis 30 Seiten haben.").build()));
        assertArrayEquals(new int[]{5000, 8000, 8000}, WorkspaceBasket.lengthWords(ResearchScopeDraft.builder()
                .mission(MISSION).deliverable(new ResearchDeliverable(5000, 8000,
                        ResearchDeliverable.LengthUnit.WORDS, SynthesisPolicy.defaults())).build()));
        assertArrayEquals("one number is both bounds", new int[]{3000, 3000, 3000},
                WorkspaceBasket.lengthWords(ResearchScopeDraft.builder().mission(MISSION)
                        .deliverable(new ResearchDeliverable(10, 10, ResearchDeliverable.LengthUnit.PAGES,
                                SynthesisPolicy.defaults())).build()));
        assertArrayEquals("no length, no bounds", new int[]{0, 0, 0},
                WorkspaceBasket.lengthWords(ResearchScopeDraft.builder().mission(MISSION).build()));
    }

    @Test
    public void withoutAGivenLanguageThePassagesSayIt() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission("How do cities make the way to school safer?"));
        source(project, "src-a", "School streets", "https://a.example/1", SourceStatus.NEW, LONG_TEXT);
        source(project, "src-b", "Schulstraßen", "https://a.example/2", SourceStatus.NEW, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "en", Arrays.asList("One.", "Two.", "Three."));
        passages(project, "cap-b", "src-b", 10L, "de", Arrays.asList("Eins."));

        assertEquals("en", WorkspaceBasket.read(project, null).getLanguage());
        assertEquals("en", WorkspaceBasket.read(project, "  ").getLanguage());
        assertEquals("the session's language goes first", "de", WorkspaceBasket.read(project, "DE").getLanguage());
    }

    @Test
    public void aTitleOfTheUserIsKeptBesideEverythingRead() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/a", SourceStatus.NEW, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "de", Arrays.asList("Ein Absatz."));

        WorkspaceBasket titled = WorkspaceBasket.read(project, "de").withTitle("  Sichere Schulwege ");

        assertEquals("Sichere Schulwege", titled.getTitle());
        assertEquals(MISSION, titled.getMission());
        assertEquals(1, titled.getPassageCount());
    }

    // --------------------------------------------------------------------------------------------- only mission and fence

    @Test
    public void nothingButScopeSourcesAndPassagesIsRead() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/a", SourceStatus.NEW, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "de", Arrays.asList("Ein Absatz."));
        // damaged approval records, mind map and outline: a reader that opened them would fail
        File root = project.getProjectDirectory();
        write(new File(root, "book.json"), "{ not json");
        write(new File(root, "concept/working.json"), "{ not json");
        write(new File(root, "concept.json"), "{ not json");
        write(new File(root, "outline/outline.json"), "{ not json");
        write(new File(root, "artifacts/outline.md"), "\u0000");
        write(new File(root, "state/transitions.jsonl"), "{ not json\n");

        WorkspaceBasket basket = WorkspaceBasket.read(project, "de");

        assertEquals(MISSION, basket.getMission());
        assertEquals(1, basket.getPassageCount());
    }

    // --------------------------------------------------------------------------------------------- not ready

    @Test
    public void aMissingDirectoryIsRefusedAndNotCreated() {
        File missing = new File(folder.getRoot(), "gibt-es-nicht");

        WorkspaceBasket.NotReadyException refused = refused(missing);

        assertEquals(WorkspaceBasket.Problem.NO_WORKSPACE, refused.getProblem());
        assertTrue(refused.getMessage(), refused.getMessage().startsWith("Der Arbeitsbereich wurde nicht gefunden"));
        assertFalse("reading creates no workspace", missing.exists());
    }

    @Test
    public void aWorkspaceWithoutScopeOrMissionIsRefused() throws Exception {
        ResearchProjectContext project = project();
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/a", SourceStatus.NEW, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "de", Arrays.asList("Ein Absatz."));

        WorkspaceBasket.NotReadyException noScope = refused(project.getProjectDirectory());
        assertEquals(WorkspaceBasket.Problem.NO_MISSION, noScope.getProblem());
        assertTrue(noScope.getMessage(), noScope.getMessage().contains("keinen Buchauftrag"));
        assertTrue(noScope.getMessage(), noScope.getMessage().contains("Weidezaun"));

        // a scope with bounds but without a mission is no measure either
        scope(project, ResearchScopeDraft.builder().mission("  ").addExclusion("Kaufberatung"));
        assertEquals(WorkspaceBasket.Problem.NO_MISSION, refused(project.getProjectDirectory()).getProblem());
    }

    @Test
    public void aDamagedScopeIsRefusedAndNeverReadAsEmpty() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/a", SourceStatus.NEW, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "de", Arrays.asList("Ein Absatz."));
        write(project.getScopeDraftStore().getFile(), "{\"schemaVersion\": 2, \"mission\": ");

        WorkspaceBasket.NotReadyException refused = refused(project.getProjectDirectory());

        assertEquals(WorkspaceBasket.Problem.SCOPE_UNREADABLE, refused.getProblem());
        assertTrue(refused.getMessage(), refused.getMessage().startsWith(
                "Buchauftrag und Weidezaun können nicht gelesen werden: Die Datei scope-draft.json"));
    }

    @Test
    public void aWorkspaceWithoutCountingSourcesIsRefused() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));

        WorkspaceBasket.NotReadyException none = refused(project.getProjectDirectory());
        assertEquals(WorkspaceBasket.Problem.NO_SOURCES, none.getProblem());
        assertTrue(none.getMessage(), none.getMessage().startsWith("Der Korb ist leer"));

        source(project, "src-x", "Ausgeschlossen", "https://a.example/x", SourceStatus.EXCLUDED, LONG_TEXT);
        passages(project, "cap-x", "src-x", 10L, "de", Arrays.asList("Ein Absatz."));
        assertEquals("an excluded source with passages is no basket", WorkspaceBasket.Problem.NO_SOURCES,
                refused(project.getProjectDirectory()).getProblem());
    }

    @Test
    public void aWorkspaceWithoutPassagesIsRefused() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/a", SourceStatus.NEW, LONG_TEXT);

        WorkspaceBasket.NotReadyException one = refused(project.getProjectDirectory());
        assertEquals(WorkspaceBasket.Problem.NO_PASSAGES, one.getProblem());
        assertTrue(one.getMessage(), one.getMessage().startsWith(
                "Zur einzigen Quelle des Korbs liegen noch keine Passagen vor."));

        source(project, "src-b", "Tempo 30", "https://a.example/b", SourceStatus.ACCEPTED, LONG_TEXT);
        // a passage without text is none
        passages(project, "cap-b", "src-b", 10L, "de", Arrays.asList("   "));
        WorkspaceBasket.NotReadyException two = refused(project.getProjectDirectory());
        assertEquals(WorkspaceBasket.Problem.NO_PASSAGES, two.getProblem());
        assertTrue(two.getMessage(), two.getMessage().startsWith(
                "Zu keiner der 2 Quellen des Korbs liegen schon Passagen vor."));
    }

    @Test
    public void aKnowledgeStoreOfAnotherProjectOrVersionIsRefused() throws Exception {
        ResearchProjectContext project = project();
        scope(project, ResearchScopeDraft.builder().mission(MISSION));
        source(project, "src-a", "Schulstraßen in Wien", "https://wien.example/a", SourceStatus.NEW, LONG_TEXT);
        passages(project, "cap-a", "src-a", 10L, "de", Arrays.asList("Ein Absatz."));

        try {
            WorkspaceBasket.read(project.getProjectDirectory(), "another-chat", "de");
            fail("the passages of another project must not be read");
        } catch (WorkspaceBasket.NotReadyException refused) {
            assertEquals(WorkspaceBasket.Problem.PASSAGES_UNREADABLE, refused.getProblem());
            assertTrue(refused.getMessage(), refused.getMessage().startsWith(
                    "Die Passagen des Arbeitsbereichs können nicht gelesen werden: "));
        }
    }

    // --------------------------------------------------------------------------------------------- the app's writers

    private ResearchProjectContext project() throws IOException {
        return ResearchProjectContext.open(PROJECT, folder.newFolder("workspace"));
    }

    private static void scope(ResearchProjectContext project, ResearchScopeDraft.Builder draft) throws IOException {
        project.getScopeDraftStore().save(draft.build());
    }

    private static void source(ResearchProjectContext project, String id, String title, String url,
                               SourceStatus status, String fullText) throws IOException {
        project.getFileSourceRepository().put(ResearchSourceRecord.builder(id).title(title).url(url).status(status)
                .fullText(fullText).checksum(fullText.isEmpty() ? "" : "sum-" + id).capturedAt(1L).build());
    }

    /** One processed capture of a source: capture, sentences, passages and vectors as one generation. */
    private static void passages(ResearchProjectContext project, String captureId, String sourceId, long capturedAt,
                                 String language, List<String> texts) {
        File root = project.getProjectDirectory();
        List<SourceCapture.StructuralBlock> blocks = new ArrayList<SourceCapture.StructuralBlock>();
        List<Sentence> sentences = new ArrayList<Sentence>();
        List<Passage> passages = new ArrayList<Passage>();
        Map<String, EmbeddingPort.EmbeddingVector> vectors = new LinkedHashMap<String, EmbeddingPort.EmbeddingVector>();
        for (int i = 0; i < texts.size(); i++) {
            String heading = "Kapitel " + i;
            blocks.add(new SourceCapture.StructuralBlock("b" + i, SourceCapture.BlockKind.PARAGRAPH, heading,
                    texts.get(i)));
            sentences.add(new Sentence(captureId + "#s" + i, captureId, "b" + i, 0, texts.get(i)));
            String passageId = captureId + "#p" + i;
            passages.add(new Passage(passageId, captureId, Arrays.asList(captureId + "#s" + i), heading,
                    texts.get(i), "fp-test", "seg-v1", language));
            vectors.put(passageId, new EmbeddingPort.EmbeddingVector("test", "fp-test", new float[]{0.1f, i}));
        }
        SourceCapture capture = new SourceCapture(captureId, sourceId, "https://capture.example/" + captureId,
                capturedAt, "sum-" + captureId, "Titel von " + captureId, "", blocks);
        new ResearchProjectPassageStore(new FileResearchProjectRepository(root), project.getProjectId(),
                new FilePassageVectorStore(root)).store(capture, sentences, passages, vectors);
    }

    private static void write(File file, String content) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
    }

    private static WorkspaceBasket.NotReadyException refused(File directory) {
        try {
            WorkspaceBasket.read(directory, PROJECT, "de");
        } catch (WorkspaceBasket.NotReadyException refused) {
            return refused;
        }
        throw new AssertionError("the workspace must be refused");
    }

    private static List<String> ids(List<SourceBasket.SourceRef> sources) {
        List<String> ids = new ArrayList<String>();
        for (SourceBasket.SourceRef source : sources) {
            ids.add(source.getSourceId());
        }
        return ids;
    }
}
