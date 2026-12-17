package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.Passage;
import com.aresstack.askai.research.domain.ResearchProject;
import com.aresstack.askai.research.domain.ResearchProjectRepository;
import com.aresstack.askai.research.domain.SourceCapture;
import com.aresstack.askai.research.domain.basket.BasketReader;
import com.aresstack.askai.research.domain.basket.SourceBasket;
import com.aresstack.askai.research.domain.scope.DeliverableLengthText;
import com.aresstack.askai.research.domain.scope.ResearchDeliverable;
import com.aresstack.askai.research.domain.scope.ResearchFence;
import com.aresstack.askai.research.domain.scope.ResearchScopeDraft;
import com.aresstack.askai.research.knowledge.processing.FileResearchProjectRepository;
import com.aresstack.askai.research.sources.ResearchSourceRecord;
import com.aresstack.askai.research.sources.ResearchSourceRepository;
import com.aresstack.askai.research.sources.SourceEligibility;
import com.aresstack.askai.research.sources.SourceQuery;
import com.aresstack.askai.research.store.FileResearchScopeDraftStore;
import com.aresstack.askai.research.store.ResearchProjectContext;
import com.aresstack.askai.research.store.ScopeDraftLoadResult;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The input of a {@link BookRun} read from a research workspace of the app: mission and Weidezaun from the scope of
 * Phase 1, the sources of the research as the basket, and their passages. Nothing else of the workspace is read: no
 * mind map, no outline, no approval record; mission and Weidezaun are the only measure of the book.
 * <p>
 * Every part comes through the reader the app itself uses, so no file format is read a second time:
 * <ul>
 * <li>{@code scope-draft.json} through {@link FileResearchScopeDraftStore}; the fence is
 * {@link ResearchFence#of(ResearchScopeDraft, String)} (confirmed facets belong to it, excluded facets and the
 * user's exclusions do not, place and time as stated; the scope has no field for an edge yet).</li>
 * <li>{@code sources/<id>.properties} through the project's {@link ResearchSourceRepository}. A source is in the
 * basket when {@link SourceEligibility#isResearchSource} holds, the app's one rule for "this source counts" (the
 * outline and the document of the old writing path read the same set): status NEW, REVIEWED or ACCEPTED and read.
 * PARKED candidates and EXCLUDED, DUPLICATE and SUPERSEDED sources are out.</li>
 * <li>{@code knowledge/} through {@link FileResearchProjectRepository}: of every source its one active capture and
 * of that capture its active generation ({@code passages.properties}), in the order the generation was written,
 * which is the reading order. Passages of every embedding world are taken: the run needs their text and embeds what
 * it compares itself.</li>
 * </ul>
 * A source that counts but has no passage yet (not processed, or nothing readable in it) is not in the basket and
 * is listed in {@link #getSourcesWithoutPassages()}. Reading fails with a {@link NotReadyException}, whose message
 * is German and meant for the user, when the workspace has no mission or no passages. Immutable.
 */
public final class WorkspaceBasket {

    /** The words of one page when the scope states the length of the book in pages. */
    public static final int WORDS_PER_PAGE = 300;

    /** Why a workspace cannot feed a book run. */
    public enum Problem {
        /** The project directory does not exist. */
        NO_WORKSPACE,
        /** {@code scope-draft.json} is damaged or written by a newer version. */
        SCOPE_UNREADABLE,
        /** No scope yet, or a scope without a mission: there is no measure for the book. */
        NO_MISSION,
        /** The source records cannot be read. */
        SOURCES_UNREADABLE,
        /** No source of the workspace counts. */
        NO_SOURCES,
        /** The stored passages cannot be read. */
        PASSAGES_UNREADABLE,
        /** Sources count, but none of them has a passage. */
        NO_PASSAGES
    }

    /** The workspace cannot feed a book run; {@link #getMessage()} is German and may be shown to the user. */
    public static final class NotReadyException extends IOException {
        private static final long serialVersionUID = 1L;

        private final Problem problem;

        NotReadyException(Problem problem, String message, Throwable cause) {
            super(message, cause);
            this.problem = problem;
        }

        public Problem getProblem() {
            return problem;
        }
    }

    private final String title;
    private final String language;
    private final ResearchFence fence;
    private final int targetWords;
    private final int requestedMinWords;
    private final int requestedMaxWords;
    private final SourceBasket basket;
    private final Stock reader;
    private final List<SourceBasket.SourceRef> withoutPassages;
    /** Per source of the basket (with passages or without) the search request it came from, where it names one. */
    private Map<String, String> requests = Collections.emptyMap();

    private WorkspaceBasket(String title, String language, ResearchFence fence, int[] words, SourceBasket basket,
                            Stock reader, List<SourceBasket.SourceRef> withoutPassages) {
        this.title = title;
        this.language = language;
        this.fence = fence;
        this.requestedMinWords = words[0];
        this.targetWords = words[1];
        this.requestedMaxWords = words[2];
        this.basket = basket;
        this.reader = reader;
        this.withoutPassages = withoutPassages;
    }

    // ------------------------------------------------------------------------------------------------- read

    /**
     * Reads the workspace a session works on.
     *
     * @param project  the session's project context ({@code ProductiveResearchSessionResources.getProjectContext()})
     * @param language the working language of the session ({@code "de"}, {@code "en"}); {@code null} or blank takes
     *                 the language most passages were segmented in, else {@code "de"}
     * @throws NotReadyException with a German message when the workspace has no mission or no passages
     */
    public static WorkspaceBasket read(ResearchProjectContext project, String language) throws NotReadyException {
        File directory = project == null ? null : project.getProjectDirectory();
        if (directory == null || !directory.isDirectory()) {
            throw new NotReadyException(Problem.NO_WORKSPACE, "Der Arbeitsbereich wurde nicht gefunden"
                    + (directory == null ? "." : ": " + directory.getPath()), null);
        }
        return read(project.getScopeDraftStore(), project.getSourceRepository(),
                new FileResearchProjectRepository(directory), project.getProjectId(), language);
    }

    /**
     * Reads the workspace in a project directory.
     *
     * @param projectId the id the workspace was written under (the session key); {@code null} or blank reads the
     *                  directory whatever project it holds
     * @see #read(ResearchProjectContext, String)
     */
    public static WorkspaceBasket read(File projectDirectory, String projectId, String language)
            throws NotReadyException {
        if (projectDirectory == null || !projectDirectory.isDirectory()) {
            // checked before the context is opened: opening creates the folders of a project
            throw new NotReadyException(Problem.NO_WORKSPACE, "Der Arbeitsbereich wurde nicht gefunden"
                    + (projectDirectory == null ? "." : ": " + projectDirectory.getPath()), null);
        }
        return read(ResearchProjectContext.open(projectId, projectDirectory), language);
    }

    private static WorkspaceBasket read(FileResearchScopeDraftStore scopeStore, ResearchSourceRepository sources,
                                        ResearchProjectRepository knowledge, String projectId, String language)
            throws NotReadyException {
        // 1 mission and fence: without them the book has no measure
        ScopeDraftLoadResult loaded = scopeStore.load();
        if (loaded.getStatus() == ScopeDraftLoadResult.Status.CORRUPT
                || loaded.getStatus() == ScopeDraftLoadResult.Status.UNSUPPORTED_SCHEMA) {
            throw new NotReadyException(Problem.SCOPE_UNREADABLE, "Buchauftrag und Weidezaun können nicht gelesen "
                    + "werden: Die Datei " + scopeStore.getFile().getName() + " ist beschädigt oder stammt aus einer "
                    + "neueren Version (" + loaded.getReason() + "). Ohne sie wird kein Buch geschrieben.", null);
        }
        ResearchScopeDraft scope = loaded.draftOrEmpty();
        if (scope.getMission().trim().isEmpty()) {
            throw new NotReadyException(Problem.NO_MISSION, "Der Arbeitsbereich hat noch keinen Buchauftrag. Lege "
                    + "zuerst Auftrag und Weidezaun fest; sie sind der einzige Maßstab des Buchs.", null);
        }
        ResearchFence fence = ResearchFence.of(scope, "");

        // 2 the sources that count, in the order of the repository
        Map<String, ResearchSourceRecord> counted = new LinkedHashMap<String, ResearchSourceRecord>();
        try {
            for (ResearchSourceRecord record : sources.find(SourceQuery.all())) {
                if (SourceEligibility.isResearchSource(record)) {
                    counted.put(record.getSourceId().trim(), record);
                }
            }
        } catch (RuntimeException unreadable) {
            throw new NotReadyException(Problem.SOURCES_UNREADABLE, "Die Quellen des Arbeitsbereichs können nicht "
                    + "gelesen werden: " + unreadable.getMessage(), unreadable);
        }
        if (counted.isEmpty()) {
            throw new NotReadyException(Problem.NO_SOURCES, "Der Korb ist leer: Der Arbeitsbereich enthält keine "
                    + "gelesene, nicht ausgeschlossene Quelle. Sammle zuerst Quellen in der Recherche.", null);
        }

        // 3 their passages: the active generation of the active capture of each source
        ResearchProject stock;
        try {
            stock = knowledge.load(projectId == null || projectId.trim().isEmpty() ? null : projectId);
        } catch (RuntimeException unreadable) {
            throw new NotReadyException(Problem.PASSAGES_UNREADABLE, "Die Passagen des Arbeitsbereichs können nicht "
                    + "gelesen werden: " + unreadable.getMessage(), unreadable);
        }
        Map<String, List<BasketReader.Passage>> bySource = new LinkedHashMap<String, List<BasketReader.Passage>>();
        Map<String, SourceCapture> captures = new LinkedHashMap<String, SourceCapture>();
        Map<String, Integer> languages = new LinkedHashMap<String, Integer>();
        for (Passage passage : stock.passages().values()) {
            SourceCapture capture = stock.captures().get(passage.getCaptureId());
            String sourceId = capture == null ? "" : capture.getSourceId().trim();
            if (!counted.containsKey(sourceId) || passage.getPassageId().trim().isEmpty()
                    || passage.getText().trim().isEmpty()) {
                continue;
            }
            List<BasketReader.Passage> list = bySource.get(sourceId);
            if (list == null) {
                list = new ArrayList<BasketReader.Passage>();
                bySource.put(sourceId, list);
                captures.put(sourceId, capture);
            }
            list.add(new BasketReader.Passage(passage.getPassageId(), passage.getHeadingPath(), passage.getText()));
            String code = passage.getLanguageCode().trim().toLowerCase(Locale.ROOT);
            if (!code.isEmpty()) {
                languages.merge(code, 1, Integer::sum);
            }
        }
        List<SourceBasket.SourceRef> in = new ArrayList<SourceBasket.SourceRef>();
        List<SourceBasket.SourceRef> without = new ArrayList<SourceBasket.SourceRef>();
        Map<String, List<BasketReader.Passage>> read = new LinkedHashMap<String, List<BasketReader.Passage>>();
        for (Map.Entry<String, ResearchSourceRecord> entry : counted.entrySet()) {
            ResearchSourceRecord record = entry.getValue();
            SourceCapture capture = captures.get(entry.getKey());
            // the record is what the user sees in the Sources list; the capture only fills what the record lacks
            String url = record.getUrl().trim().isEmpty() && capture != null ? capture.getCanonicalUrl()
                    : record.getUrl();
            String title = record.getTitle().trim().isEmpty() && capture != null ? capture.getTitle()
                    : record.getTitle();
            SourceBasket.SourceRef ref = new SourceBasket.SourceRef(entry.getKey(), url, title, "");
            List<BasketReader.Passage> list = bySource.get(entry.getKey());
            if (list == null) {
                without.add(ref);
            } else {
                in.add(ref);
                read.put(entry.getKey(), Collections.unmodifiableList(list));
            }
        }
        if (in.isEmpty()) {
            throw new NotReadyException(Problem.NO_PASSAGES, (counted.size() == 1
                    ? "Zur einzigen Quelle des Korbs liegen noch keine Passagen vor."
                    : "Zu keiner der " + counted.size() + " Quellen des Korbs liegen schon Passagen vor.")
                    + " Die Quellen müssen zuerst verarbeitet (in Passagen zerlegt) sein; warte, bis die "
                    + "Verarbeitung abgeschlossen ist, und starte dann erneut.", null);
        }
        WorkspaceBasket out = new WorkspaceBasket("", language(language, languages), fence, lengthWords(scope),
                new SourceBasket(in), new Stock(read), Collections.unmodifiableList(without));
        Map<String, String> requests = new LinkedHashMap<String, String>();
        for (Map.Entry<String, ResearchSourceRecord> entry : counted.entrySet()) {
            String request = entry.getValue().getFoundByRequestId(); // the search that brought it in first
            if (request != null && !request.trim().isEmpty()) {
                requests.put(entry.getKey(), request.trim());
            }
        }
        out.requests = Collections.unmodifiableMap(requests);
        return out;
    }

    /**
     * The length of the book in words: the length the scope's deliverable states, else the one its mission names
     * ("20 bis 30 Seiten", read by {@link DeliverableLengthText}); the upper end of a range, a page as
     * {@link #WORDS_PER_PAGE} words. {@code 0} when neither states one: the run then takes its default. The plan
     * aims at the upper end because a section is written from what its evidence holds and so stays under its plan:
     * a plan for the middle of the range ends under the range's lower end.
     */
    static int targetWords(ResearchScopeDraft scope) {
        return lengthWords(scope)[1];
    }

    /**
     * The length the scope asks for in words, as {@code {lower bound, target, upper bound}}: the two bounds of a
     * range ("20 bis 30 Seiten" are 6,000 and 9,000 words) and the target of {@link #targetWords}, its upper one.
     * A length that is one number gives it three times; no length gives three times {@code 0}.
     */
    static int[] lengthWords(ResearchScopeDraft scope) {
        ResearchDeliverable length = scope.getDeliverable();
        if (length == null || !length.hasTargetLength()) {
            length = DeliverableLengthText.read(scope.getMission());
        }
        if (length == null || !length.hasTargetLength()) {
            return new int[]{0, 0, 0};
        }
        long perUnit = length.getLengthUnit() == ResearchDeliverable.LengthUnit.PAGES ? WORDS_PER_PAGE : 1;
        // a stated length always has both ends, the lower one first (ResearchDeliverable)
        long low = length.getTargetLengthMin();
        long high = length.getTargetLengthMax();
        return new int[]{words(low * perUnit), words(high * perUnit), words(high * perUnit)};
    }

    private static int words(long words) {
        return (int) Math.max(0, Math.min(Integer.MAX_VALUE, words));
    }

    /** The language given, else the one most passages carry (the first of equals), else German. */
    private static String language(String given, Map<String, Integer> ofPassages) {
        if (given != null && !given.trim().isEmpty()) {
            return given.trim().toLowerCase(Locale.ROOT);
        }
        String most = "de";
        int count = 0;
        for (Map.Entry<String, Integer> entry : ofPassages.entrySet()) {
            if (entry.getValue() > count) {
                most = entry.getKey();
                count = entry.getValue();
            }
        }
        return most;
    }

    // ------------------------------------------------------------------------------------------------- what was read

    /**
     * The title of the book. The scope carries none, so a workspace gives {@code ""} unless {@link #withTitle} set
     * one; {@link BookRunExport#markdown} then takes the title the run's own outline drafted.
     */
    public String getTitle() {
        return title;
    }

    /** This basket under a title the user gave the book. */
    public WorkspaceBasket withTitle(String bookTitle) {
        WorkspaceBasket out = new WorkspaceBasket(bookTitle == null ? "" : bookTitle.trim(), language, fence,
                new int[]{requestedMinWords, targetWords, requestedMaxWords}, basket, reader, withoutPassages);
        out.requests = requests;
        return out;
    }

    /**
     * Per source of the basket (with passages or still without) the search request it came from, where its record
     * names one: a source a follow-up search's request brought in after the search ended counts as that search's
     * ({@link FollowUpEffect}).
     */
    public Map<String, String> getSearchRequests() {
        return requests;
    }

    /** The language of the book: {@code "de"} or {@code "en"}. */
    public String getLanguage() {
        return language;
    }

    /** The mission in the user's words; never empty. */
    public String getMission() {
        return fence.getMission();
    }

    /** Mission and Weidezaun: the first argument of {@link BookRun#open}. */
    public ResearchFence getFence() {
        return fence;
    }

    /** The length of the book in words, {@code 0} when the scope states none ({@link BookRun.Settings}). */
    public int getTargetWords() {
        return targetWords;
    }

    /**
     * The lower bound of the length the scope asks for, in words: of "20 bis 30 Seiten" the 20 pages. The same as
     * {@link #getTargetWords()} when the scope names one number, {@code 0} when it states no length.
     */
    public int getRequestedMinWords() {
        return requestedMinWords;
    }

    /** The upper bound of the length the scope asks for, in words; see {@link #getRequestedMinWords()}. */
    public int getRequestedMaxWords() {
        return requestedMaxWords;
    }

    /** The sources that count and have passages, with the title and address the Sources list shows. */
    public SourceBasket getBasket() {
        return basket;
    }

    /** The passages of the basket's sources in reading order; a snapshot of the moment of reading. */
    public BasketReader getReader() {
        return reader;
    }

    /** The passages of all sources of the basket. */
    public int getPassageCount() {
        return reader.count;
    }

    /** Sources that count but have no passage yet; they are not in the basket. */
    public List<SourceBasket.SourceRef> getSourcesWithoutPassages() {
        return withoutPassages;
    }

    /** The passages as they were read; no file is touched again. */
    private static final class Stock implements BasketReader {
        private final Map<String, List<BasketReader.Passage>> bySource;
        private final int count;

        Stock(Map<String, List<BasketReader.Passage>> bySource) {
            this.bySource = bySource;
            int n = 0;
            for (List<BasketReader.Passage> list : bySource.values()) {
                n += list.size();
            }
            this.count = n;
        }

        @Override
        public List<BasketReader.Passage> passages(SourceBasket.SourceRef source) {
            List<BasketReader.Passage> list = source == null ? null : bySource.get(source.getSourceId());
            return list == null ? Collections.<BasketReader.Passage>emptyList() : list;
        }
    }
}
