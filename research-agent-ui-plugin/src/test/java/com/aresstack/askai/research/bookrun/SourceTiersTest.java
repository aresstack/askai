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

    /** The host of a test candidate: the letters before its number ({@code "amt2"} is on host {@code "amt"}). */
    private static String hostOf(String id) {
        return id.replaceAll("[0-9]+$", "");
    }

    /**
     * Behind the kept half every host none of whose passages is in it gets one seat, its nearest passage, the better
     * tier first and within a tier the nearer first; then the rest in nearness order. A host in the kept half gets
     * no seat, a host's second passage none either.
     */
    @Test
    public void everyFurtherHostGetsOneSeatBehindTheKeptHalfTheBetterTierFirst() {
        final Map<String, Integer> tiers = new HashMap<String, Integer>();
        tiers.put("hersteller", 3);
        tiers.put("presse", 2);
        tiers.put("amt", 1);
        tiers.put("norm", 1);
        tiers.put("haendler", 3);
        List<String> nearest = Arrays.asList("hersteller1", "hersteller2", "presse1", "hersteller3", "amt1",
                "presse2", "norm1", "haendler1", "amt2");

        List<String> ranked = SourceTiers.rank(nearest, id -> tiers.get(hostOf(id)), SourceTiersTest::hostOf, 2);

        assertEquals(Arrays.asList("hersteller1", "hersteller2", // the kept half, whatever its source
                "amt1", "norm1", // a seat for each further host of the first tier, the nearer first
                "presse1", "haendler1", // then the second tier, then the third
                "hersteller3", "presse2", "amt2"), // the rest by nearness: the maker of the kept half gets no seat
                ranked);
        assertEquals("the list given is left as it was", Arrays.asList("hersteller1", "hersteller2", "presse1",
                "hersteller3", "amt1", "presse2", "norm1", "haendler1", "amt2"), nearest);
    }

    /**
     * A host counts whatever its case and spaces; a candidate without a host is a host of its own; a tier that is
     * missing counts as 2, one beyond the tiers as the last.
     */
    @Test
    public void hostsCountWithoutCaseAndACandidateWithoutHostIsAHostOfItsOwn() {
        final Map<String, String> hosts = new HashMap<String, String>();
        hosts.put("x1", "WWW.Example.org");
        hosts.put("x2", " www.example.org ");
        hosts.put("y1", null);
        hosts.put("y2", null);
        hosts.put("z1", "");
        hosts.put("w1", "laden.example");
        final Map<String, Integer> tiers = new HashMap<String, Integer>();
        tiers.put("x1", 1);
        tiers.put("x2", 1);
        tiers.put("y1", 7);
        tiers.put("y2", 2);
        tiers.put("w1", 0);
        List<String> nearest = Arrays.asList("x1", "x2", "y1", "y2", "z1", "w1");

        List<String> ranked = SourceTiers.rank(nearest, tiers::get, hosts::get, 0);

        assertEquals(Arrays.asList("x1", "w1", // tier 1 (0 counts as 1)
                "y2", "z1", // tier 2: y2 has no host, z1 an empty one and no tier
                "y1", // tier 7 counts as 3
                "x2"), // the second passage of the same host, whatever its case and spaces
                ranked);
    }

    /**
     * A question only makers answer: the twelve nearest passages are theirs, each on its own host, every fourth
     * passage behind them is an authority's on its own host, the rest one trade journal's. Of the nine passages one
     * call reads, the five nearest stay the makers'; the four behind them are the nearest authorities.
     */
    @Test
    public void theNearestPassagesACallReadsKeepTheirPlaceWhateverTheirSource() {
        List<String> nearest = new ArrayList<String>();
        final Map<String, Integer> tiers = new HashMap<String, Integer>();
        final Map<String, String> hosts = new HashMap<String, String>();
        for (int rank = 1; rank <= 70; rank++) {
            String id = "p-" + rank;
            nearest.add(id);
            tiers.put(id, SourceTiers.tierOf(rank <= 12 ? SourceRating.Kind.HERSTELLER_HANDEL
                    : rank % 4 == 0 ? SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG : SourceRating.Kind.FACHPRESSE));
            hosts.put(id, rank <= 12 ? "hersteller" + rank + ".example" : rank % 4 == 0 ? "amt" + rank + ".example"
                    : "zeitschrift.example");
        }
        int read = 9;
        assertEquals(5, SourceTiers.keptOf(read));

        List<String> ranked = SourceTiers.rank(nearest, tiers::get, hosts::get, SourceTiers.keptOf(read));

        assertEquals("half of what the call reads are the nearest, the other half the better sources",
                Arrays.asList("p-1", "p-2", "p-3", "p-4", "p-5", "p-16", "p-20", "p-24", "p-28"),
                ranked.subList(0, read));
        assertEquals("fourteen authorities, then the journal, then the seven makers behind the kept ones",
                Arrays.asList("p-13", "p-6", "p-7", "p-8", "p-9", "p-10", "p-11", "p-12"), ranked.subList(19, 27));
        assertEquals("then the journal's other passages by nearness", "p-14", ranked.get(27));
        assertEquals("nobody is lost and nobody twice", new java.util.TreeSet<String>(nearest),
                new java.util.TreeSet<String>(ranked));
        assertEquals(70, ranked.size());

        assertEquals(1, SourceTiers.keptOf(1));
        assertEquals(0, SourceTiers.keptOf(0));
        assertEquals("more kept than the list holds: the list as it is", Arrays.asList("a1", "b1"),
                SourceTiers.rank(Arrays.asList("a1", "b1"), id -> id.equals("a1") ? 3 : 1, SourceTiersTest::hostOf,
                        7));
        assertTrue(SourceTiers.rank(new ArrayList<String>(), id -> 1, id -> id, 3).isEmpty());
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
                id -> id.equals("hersteller") ? 3 : id.equals("behoerde") ? 1 : 2, id -> id, 0);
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
