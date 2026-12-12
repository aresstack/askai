package com.aresstack.askai.research.capture;

import com.aresstack.askai.research.sources.InMemoryResearchSourceRepository;
import com.aresstack.askai.research.sources.ResearchSourceRecord;
import com.aresstack.askai.research.store.FileResearchSourceRepository;
import org.junit.Test;

import java.io.File;

import static org.junit.Assert.assertEquals;

/**
 * Plan PR 14: every accepted source carries the query, the phase and the plan entry of the search that found it,
 * resolved from its {@code search_request_id}, and the tags survive a reload.
 */
public class SourcePhaseTagTest {

    private static final SourceAcceptanceService.SourceTagger TAGGER = new SourceAcceptanceService.SourceTagger() {
        public String phaseFor(String searchRequestId) {
            return "req-plan".equals(searchRequestId) ? "research" : "outline";
        }

        public String planEntryFor(String searchRequestId) {
            return "req-plan".equals(searchRequestId) ? "plan-0001" : "";
        }
    };

    @Test
    public void aPlannedQueryTagsItsSourcesWithPhaseAndEntry() {
        CaptureStore captures = new CaptureStore(10, 1000L);
        final InMemoryResearchSourceRepository repo = InMemoryResearchSourceRepository.empty();
        SourceAcceptanceService service = new SourceAcceptanceService(captures, repo,
                new SourceAcceptanceService.SourceCreator() {
                    public void create(ResearchSourceRecord record) {
                        repo.put(record);
                    }
                }, new ResearchSearchIndex.InMemory());
        service.setSourceTagger(TAGGER);
        VisitedCapture planned = captures.record("https://example.com/a", "A", "Alpha body text.");
        VisitedCapture typed = captures.record("https://example.org/b", "B", "Beta body text.");
        ResearchSourceRecord a = repo.get(service.accept(planned.getCaptureId(), "Classloader Java", false, "de",
                "req-plan").sourceId);
        ResearchSourceRecord b = repo.get(service.accept(typed.getCaptureId(), "jpms", false, "de",
                "req-typed").sourceId);
        assertEquals("Classloader Java", a.getSearchQuery());
        assertEquals("research", a.getPhaseTag());
        assertEquals("plan-0001", a.getPlanEntryId());
        assertEquals("outline", b.getPhaseTag());
        assertEquals("", b.getPlanEntryId());
    }

    @Test
    public void aParkedHitReadByALaterPlannedSearchBelongsToTheSearchThatReadIt() {
        CaptureStore captures = new CaptureStore(10, 1000L);
        final InMemoryResearchSourceRepository repo = InMemoryResearchSourceRepository.empty();
        SourceAcceptanceService service = new SourceAcceptanceService(captures, repo,
                new SourceAcceptanceService.SourceCreator() {
                    public void create(ResearchSourceRecord record) {
                        repo.put(record);
                    }
                }, new ResearchSearchIndex.InMemory());
        service.setSourceTagger(new SourceAcceptanceService.SourceTagger() {
            public String phaseFor(String searchRequestId) {
                return searchRequestId.startsWith("req-plan") ? "research" : "outline";
            }

            public String planEntryFor(String searchRequestId) {
                return "req-plan-cycle".equals(searchRequestId) ? "plan-0009"
                        : "req-plan".equals(searchRequestId) ? "plan-0001" : "";
            }
        });
        // parked by an early typed search, read by a later search of the plan: it is the plan search's now
        String parked = service.park("https://www.example.gov/rules", "Rules", "snippet", 0.8, "early query",
                "req-typed").sourceId;
        VisitedCapture visit = captures.record("https://www.example.gov/rules", "Rules", "The rules text.");
        assertEquals(parked, service.accept(visit.getCaptureId(), "rules site:example.gov", false, "de",
                "req-plan-cycle").sourceId);
        ResearchSourceRecord read = repo.get(parked);
        assertEquals("req-plan-cycle", read.getSearchRequestId());
        assertEquals("plan-0009", read.getPlanEntryId());
        assertEquals("research", read.getPhaseTag());
        assertEquals("req-typed", read.getParkedBy());
        assertEquals("req-typed", read.getFoundByRequestId());
        assertEquals("early query", read.getSearchQuery());
        assertEquals(0.8, read.getRerankScore(), 0.0);
        // parked and read by the same search: nothing moves, no first finder apart
        String own = service.park("https://www.example.gov/own", "Own", "", 0.5, "plan query", "req-plan").sourceId;
        VisitedCapture ownVisit = captures.record("https://www.example.gov/own", "Own", "Own text.");
        service.accept(ownVisit.getCaptureId(), "plan query", false, "de", "req-plan");
        assertEquals("req-plan", repo.get(own).getSearchRequestId());
        assertEquals("plan-0001", repo.get(own).getPlanEntryId());
        assertEquals("", repo.get(own).getParkedBy());
        assertEquals("req-plan", repo.get(own).getFoundByRequestId());
        // read without a request (the agent path): the search that parked it keeps it
        String agent = service.park("https://www.example.gov/agent", "Agent", "", 0.5, "plan query",
                "req-plan").sourceId;
        VisitedCapture agentVisit = captures.record("https://www.example.gov/agent", "Agent", "Agent text.");
        service.accept(agentVisit.getCaptureId(), "", false, "de", "");
        assertEquals("req-plan", repo.get(agent).getSearchRequestId());
        assertEquals("plan-0001", repo.get(agent).getPlanEntryId());
        assertEquals("", repo.get(agent).getParkedBy());
    }

    @Test
    public void theTagsSurviveAReload() throws Exception {
        File dir = java.nio.file.Files.createTempDirectory("askai-tags").toFile();
        new FileResearchSourceRepository(dir).put(ResearchSourceRecord.builder("source-1").url("https://a.example")
                .phaseTag("research").planEntryId("plan-0007").searchRequestId("req-cycle").parkedBy("req-early")
                .revision(1L).build());
        new FileResearchSourceRepository(dir).put(ResearchSourceRecord.builder("source-2").url("https://b.example")
                .searchRequestId("req-own").revision(1L).build());
        ResearchSourceRecord reloaded = new FileResearchSourceRepository(dir).get("source-1");
        assertEquals("research", reloaded.getPhaseTag());
        assertEquals("plan-0007", reloaded.getPlanEntryId());
        assertEquals("req-early", reloaded.getParkedBy());
        assertEquals("req-early", reloaded.getFoundByRequestId());
        ResearchSourceRecord plain = new FileResearchSourceRepository(dir).get("source-2");
        assertEquals("", plain.getParkedBy());
        assertEquals("req-own", plain.getFoundByRequestId());
        String written = new String(java.nio.file.Files.readAllBytes(
                new File(dir, "source-2.properties").toPath()), "UTF-8");
        assertEquals(written, -1, written.indexOf("parkedBy"));
    }
}
