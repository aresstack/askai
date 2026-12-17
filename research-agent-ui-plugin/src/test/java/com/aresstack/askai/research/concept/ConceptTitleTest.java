package com.aresstack.askai.research.concept;

import com.aresstack.askai.research.plan.ConceptPlanNodes;
import com.aresstack.askai.research.store.FileConceptStore;
import com.google.gson.JsonParser;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/**
 * The concept's title: no tool writes it, so the host carries the title the mission quotes into the envelope with
 * the concept's next change, and never over a title that is there.
 */
public class ConceptTitleTest {

    /** The mission of the live run of 2026-12-11, as the user wrote it. */
    static final String MISSION = "Erstelle das Konzept für ein kompaktes, vollständig belegtes deutsches Praxisbuch "
            + "\"Balkonkraftwerke: Technik, Recht und Wirtschaftlichkeit\" für Mieter und Eigentümer in Deutschland, "
            + "Umfang 20-30 Seiten. Vier Hauptthemen: (1) Technik und Komponenten von Steckersolargeräten, (2) "
            + "Rechtliche Regeln, Anmeldung und Normen in Deutschland.";
    static final String TITLE = "Balkonkraftwerke: Technik, Recht und Wirtschaftlichkeit";

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    private static ConceptBranchService.TitleSource source(final String title) {
        return new ConceptBranchService.TitleSource() {
            public String title() {
                return title;
            }
        };
    }

    private static String titleOf(ConceptBranchService service) {
        return JsonParser.parseString(service.snapshot().getDocumentJson()).getAsJsonObject().get("title")
                .getAsString();
    }

    @Test
    public void theMissionsQuotedTitleIsTheSource() {
        assertEquals(TITLE, ConceptPlanNodes.quotedTitle(MISSION));
    }

    @Test
    public void theFirstWriteOfTheConceptCarriesTheMissionsTitleInTheSameRevision() throws Exception {
        File dir = temp.newFolder("concept");
        ConceptBranchService service = new ConceptBranchService(new FileConceptStore(dir));
        service.setTitleSource(source(ConceptPlanNodes.quotedTitle(MISSION)));
        ConceptBranchService.AddCardsResult result = service.addCards(Collections.<String>emptyList(),
                Collections.singletonList("Balkonkraftwerke"));
        assertTrue(result.isApplied());
        assertEquals(1L, result.getNewRevision());
        assertEquals(TITLE, titleOf(service));
        // the stored pair stays valid: a restart reads the title and keeps writing
        ConceptBranchService reopened = new ConceptBranchService(new FileConceptStore(dir));
        assertEquals(TITLE, titleOf(reopened));
        assertTrue(reopened.addCards(Collections.singletonList("Balkonkraftwerke"),
                Arrays.asList("Technik und Komponenten", "Rechtliche Regeln und Anmeldung")).isApplied());
        assertEquals(2L, reopened.snapshot().getWorkingRevision());
        assertEquals(TITLE, titleOf(reopened));
    }

    @Test
    public void aTitleThatIsThereStays() throws Exception {
        ConceptBranchService service = new ConceptBranchService(new FileConceptStore(temp.newFolder("concept")));
        service.setTitleSource(source(TITLE));
        service.addCards(Collections.<String>emptyList(), Collections.singletonList("Balkonkraftwerke"));
        service.setTitleSource(source("Ein anderer Titel"));
        service.addCards(Collections.singletonList("Balkonkraftwerke"), Collections.singletonList("Montage"));
        assertEquals(TITLE, titleOf(service));
    }

    @Test
    public void withoutAQuotedTitleTheEnvelopeStaysAsItWas() throws Exception {
        ConceptBranchService service = new ConceptBranchService(new FileConceptStore(temp.newFolder("concept")));
        service.addCards(Collections.<String>emptyList(), Collections.singletonList("A"));
        assertEquals("", titleOf(service));
        service.setTitleSource(source(ConceptPlanNodes.quotedTitle("Ein Buch über Wärmepumpen, 40 Seiten.")));
        service.addCards(Collections.<String>emptyList(), Collections.singletonList("B"));
        assertEquals("", titleOf(service));
    }

    @Test
    public void theTitleAloneMakesNoRevision() throws Exception {
        ConceptBranchService service = new ConceptBranchService(new FileConceptStore(temp.newFolder("concept")));
        service.addCards(Collections.<String>emptyList(), Collections.singletonList("A"));
        service.setTitleSource(source(TITLE));
        // a repeat changes nothing: no revision for the title alone, it comes with the next change
        service.addCards(Collections.<String>emptyList(), Collections.singletonList("A"));
        assertEquals(1L, service.snapshot().getWorkingRevision());
        assertEquals("", titleOf(service));
        service.addCards(Collections.<String>emptyList(), Collections.singletonList("B"));
        assertEquals(2L, service.snapshot().getWorkingRevision());
        assertEquals(TITLE, titleOf(service));
    }
}
