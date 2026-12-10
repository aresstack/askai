package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** The order of a question's candidates by the kind of their source. */
public class SourceTiersTest {

    /** Seventy candidates, nearest first; all trade press but those the test names. */
    private static List<String> candidates() {
        List<String> ids = new ArrayList<String>();
        for (int rank = 1; rank <= 70; rank++) {
            ids.add("p-" + rank);
        }
        return ids;
    }

    @Test
    public void vendorsComeAfterBetterSourcesOnlyAmongTheNearest() {
        final Map<String, SourceRating.Kind> kinds = new HashMap<String, SourceRating.Kind>();
        kinds.put("p-3", SourceRating.Kind.HERSTELLER_HANDEL);
        kinds.put("p-40", SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG);
        kinds.put("p-61", SourceRating.Kind.HERSTELLER_HANDEL);
        kinds.put("p-65", SourceRating.Kind.GESETZ_NORM);
        List<String> nearest = candidates();

        List<String> ranked = SourceTiers.rank(nearest, id -> SourceTiers.tierOf(kinds.containsKey(id)
                ? kinds.get(id) : SourceRating.Kind.FACHPRESSE));

        assertEquals("the authority at rank 40 is read first", "p-40", ranked.get(0));
        assertEquals("the vendor at rank 3 is the last of the nearest sixty", "p-3", ranked.get(59));
        assertTrue(ranked.indexOf("p-3") > ranked.indexOf("p-40"));
        assertEquals("the vendor at rank 61 stays where it was", 60, ranked.indexOf("p-61"));
        assertEquals("and so does the statute at rank 65: beyond the nearest sixty nothing moves", 64,
                ranked.indexOf("p-65"));
        assertEquals(nearest.subList(60, 70), ranked.subList(60, 70));
        // within a tier the order by nearness stays
        List<String> middle = new ArrayList<String>(nearest.subList(0, 60));
        middle.remove("p-3");
        middle.remove("p-40");
        assertEquals(middle, ranked.subList(1, 59));
        assertEquals("nobody is lost and nobody twice", new java.util.TreeSet<String>(nearest),
                new java.util.TreeSet<String>(ranked));
        assertEquals(70, ranked.size());
        assertEquals("the list given is left as it was", candidates(), nearest);
    }

    @Test
    public void theTierComesFromTheKindOfTheSourceProfileAlone() {
        assertEquals(1, SourceTiers.tierOf(SourceRating.Kind.GESETZ_NORM));
        assertEquals(1, SourceTiers.tierOf(SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG));
        assertEquals(1, SourceTiers.tierOf(SourceRating.Kind.WISSENSCHAFT));
        assertEquals(2, SourceTiers.tierOf(SourceRating.Kind.FACHPRESSE));
        assertEquals(2, SourceTiers.tierOf(SourceRating.Kind.KANZLEI_BERATUNG));
        assertEquals(2, SourceTiers.tierOf(SourceRating.Kind.VERBAND));
        assertEquals(3, SourceTiers.tierOf(SourceRating.Kind.HERSTELLER_HANDEL));
        assertEquals(3, SourceTiers.tierOf(SourceRating.Kind.NACHSCHLAGEWERK));
        // a source of no named kind, or without a usable profile, is neither lifted nor set back
        assertEquals(2, SourceTiers.tierOf(SourceRating.Kind.SONSTIGE));
        assertEquals(2, SourceTiers.tierOf((SourceRating.Kind) null));
        assertEquals(2, SourceTiers.tierOf((SourceRating) null));
        assertEquals("every kind has a tier", SourceRating.Kind.values().length,
                Arrays.stream(SourceRating.Kind.values()).mapToInt(SourceTiers::tierOf).filter(t -> t >= 1 && t <= 3)
                        .toArray().length);
    }

    @Test
    public void aShortListIsRankedWholeAndTheSharesOfTheDirectEvidenceAddUp() {
        List<String> ranked = SourceTiers.rank(Arrays.asList("hersteller", "presse", "behoerde"),
                id -> id.equals("hersteller") ? 3 : id.equals("behoerde") ? 1 : 2);
        assertEquals(Arrays.asList("behoerde", "presse", "hersteller"), ranked);

        SourceTiers.Shares shares = SourceTiers.shares(Arrays.asList(1, 1, 2, 3, 3, 3, 3, 3));
        assertEquals(8, shares.total());
        assertEquals(2, shares.count(1));
        assertEquals(25, shares.percent(1));
        assertEquals(13, shares.percent(2));
        assertEquals(63, shares.percent(3));
        assertEquals("8 direkte Belege: 2 aus Gesetz, Behörde, Unfallversicherung und Wissenschaft (25 %), 1 aus "
                + "Fachpresse, Kanzlei, Verband und sonstigen Quellen (13 %), 5 von Herstellern, Händlern und aus "
                + "Nachschlagewerken (63 %)", shares.describe());
        assertEquals("keine direkten Belege", SourceTiers.shares(new ArrayList<Integer>()).describe());
        assertEquals(0, SourceTiers.shares(null).percent(3));
    }
}
