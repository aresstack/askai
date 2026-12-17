package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.runtime.sourcerating.KnownDomains;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.sourcerating.SourceRatingLog;
import com.aresstack.askai.research.runtime.sourcerating.SourceTier;
import com.google.gson.JsonObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

/** The order of a question's candidates by the kind of their source. */
public class SourceTiersTest {

    @Rule
    public TemporaryFolder scratch = new TemporaryFolder();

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
        assertEquals("8 direkte Belege: 2 im ersten Rang (25 %), 1 im zweiten Rang (13 %), 5 im dritten Rang (63 %)",
                shares.describeRanks());
        assertEquals("keine direkten Belege", SourceTiers.shares(null).describeRanks());
        assertEquals(0, SourceTiers.shares(null).percent(3));
    }

    /**
     * A17: a source of the second tier whose rating says its publisher sells or earns by what the text is about counts
     * as the third; a source of the first tier keeps it (a norm publisher sells the norm it describes); no or an
     * unclear self-interest and a missing kind leave the kind's tier.
     */
    @Test
    public void aSecondTierSourceWithSelfInterestCountsAsTheThird() {
        SourceRating.SelfInterest ja = SourceRating.SelfInterest.JA;
        assertEquals(3, SourceTier.of(SourceRating.Kind.KANZLEI_BERATUNG, ja));
        assertEquals(3, SourceTier.of(SourceRating.Kind.FACHPRESSE, ja));
        assertEquals(3, SourceTier.of(SourceRating.Kind.VERBAND, ja));
        assertEquals(3, SourceTier.of(SourceRating.Kind.SONSTIGE, ja));
        assertEquals(3, SourceTier.of(SourceRating.Kind.HERSTELLER_HANDEL, SourceRating.SelfInterest.NEIN));
        assertEquals(1, SourceTier.of(SourceRating.Kind.GESETZ_NORM, ja));
        assertEquals(1, SourceTier.of(SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG, ja));
        assertEquals(2, SourceTier.of(SourceRating.Kind.KANZLEI_BERATUNG, SourceRating.SelfInterest.NEIN));
        assertEquals(2, SourceTier.of(SourceRating.Kind.KANZLEI_BERATUNG, SourceRating.SelfInterest.UNKLAR));
        assertEquals(2, SourceTier.of(SourceRating.Kind.KANZLEI_BERATUNG, null));
        assertEquals(2, SourceTier.of(null, ja));
    }

    /**
     * One tier per host inside a run: the tier most of its rated pages have (by kind, a self-interested page in the
     * third), the lower tier on a tie; an unrated page of a rated host takes the host's tier, an unrated page of an
     * unknown host keeps 2; a source without a host is a host of its own. Off, every source keeps its kind's tier.
     */
    @Test
    public void everyPageOfAHostGetsTheTierMostOfItsRatedPagesHaveTheLowerOnATie() throws Exception {
        Map<String, SourceRating> profiles = profiles(
                rating("s1", "https://portal.example/a", "KANZLEI_BERATUNG", "JA"),
                rating("s2", "https://portal.example/b", "HERSTELLER_HANDEL", "JA"),
                rating("s3", "https://portal.example/c", "FACHPRESSE", "NEIN"),
                rating("a1", "https://amt.example/a", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("a2", "https://amt.example/b", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("a3", "https://amt.example/c", "SONSTIGE", "UNKLAR"),
                rating("t1", "https://tie.example/a", "FACHPRESSE", "NEIN"),
                rating("t2", "https://tie.example/b", "KANZLEI_BERATUNG", "JA"),
                rating("n1", "https://norm.example/a", "GESETZ_NORM", "JA"),
                rating("f1", "datei:bericht.pdf", "WISSENSCHAFT", "NEIN"));
        Map<String, String> hosts = new LinkedHashMap<String, String>();
        for (String id : Arrays.asList("s1", "s2")) {
            hosts.put(id, "portal.example");
        }
        hosts.put("s3", "Portal.Example "); // the same host, whatever its case and spaces
        for (String id : Arrays.asList("a1", "a2", "a3", "u1")) {
            hosts.put(id, "amt.example");
        }
        hosts.put("t1", "tie.example");
        hosts.put("t2", "tie.example");
        hosts.put("n1", "norm.example");
        hosts.put("u2", "nowhere.example");
        hosts.put("f1", "");

        SourceTiers.RunTiers run = SourceTiers.ofRun(profiles, hosts, true);

        assertTrue(run.isByHost());
        assertEquals(Arrays.asList(3, 3, 3, 1, 1, 1, 3, 3, 1, 1, 1, 2, 2),
                tiers(run, "s1", "s2", "s3", "a1", "a2", "a3", "t1", "t2", "n1", "f1", "u1", "u2", "unknown"));
        assertEquals("portal, amt and tie have pages in several tiers", 3, run.getMixedHosts());
        assertArrayEquals("a3 lifted; s1 and t2 set back for self-interest, s3 and t1 by their host",
                new int[]{1, 2, 2}, run.moves());
        assertEquals("source tiers by host (3 hosts with pages in several tiers): 2 sources set back for "
                + "self-interest, 2 set back and 1 lifted by the tier of their host", run.describe());

        SourceTiers.RunTiers byKind = SourceTiers.ofRun(profiles, hosts, false);
        assertFalse(byKind.isByHost());
        assertEquals(Arrays.asList(2, 3, 2, 1, 1, 2, 2, 2, 1, 1, 2, 2, 2),
                tiers(byKind, "s1", "s2", "s3", "a1", "a2", "a3", "t1", "t2", "n1", "f1", "u1", "u2", "unknown"));
        assertArrayEquals(new int[]{0, 0, 0}, byKind.moves());
        assertEquals("source tiers by the kind of each source", byKind.describe());
        assertEquals(tiers(byKind, "s1", "s2", "a3", "n1"),
                tiers(SourceTiers.RunTiers.ofKinds(profiles), "s1", "s2", "a3", "n1"));
        assertEquals("nothing rated: every source in the second tier", 2,
                SourceTiers.ofRun(null, hosts, true).tierOf("s1"));
    }

    /**
     * Round 6S: a commercial site with an authority's name (bundesstelle-verbraucherschutz.com), rated an authority
     * by the model, stood in the first tier with 16 of the book's 40 first-tier citations. A source rated an
     * authority or a statute or norm whose web address lies under a buyable domain that the list of known domains does
     * not name as an authority, a norm body, science or an association stands at most in the second tier, by host and
     * by kind. It counts as a source of the second tier: it votes for its host with the second tier, with the third
     * when its publisher sells what it is about, it stays at best in the second whatever its host's other pages say,
     * and a host set back further takes it along. Listed hosts (iso.org and its subdomains, lasi-info.com, vde.com),
     * public and country domains, science on .com, other schemes and other kinds keep their tier; a host the list
     * names as a platform or a reference work (medium.com, wikipedia.org) does not.
     */
    @Test
    public void anAuthorityOrNormOnABuyableUnlistedDomainStandsAtMostInTheSecondTier() throws Exception {
        Map<String, SourceRating> profiles = profiles(
                rating("c1", "https://www.bundesstelle-verbraucherschutz.com/a", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("c2", "https://bundesstelle-verbraucherschutz.com/b", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("c3", "https://normen-portal.org/x", "GESETZ_NORM", "NEIN"),
                rating("j1", "https://amtsportal.info/x", "BEHOERDE_UNFALLVERSICHERUNG", "JA"),
                rating("w1", "https://link.springer.com/x", "WISSENSCHAFT", "NEIN"),
                rating("w2", "https://studien-blog.com/x", "WISSENSCHAFT", "NEIN"),
                rating("i1", "https://www.iso.org/standard/1", "GESETZ_NORM", "NEIN"),
                rating("i2", "https://standards.iso.org/ittf/x", "GESETZ_NORM", "NEIN"),
                rating("l1", "https://lasi-info.com/x", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("v1", "https://www.vde.com/de/fnn/x", "GESETZ_NORM", "NEIN"),
                rating("g1", "https://www.energy.gov/x", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("d1", "https://www.bundesnetzagentur.de/x", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("u1", "https://www.hse.gov.uk/x", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("f1", "ftp://verordnung.com/x", "GESETZ_NORM", "NEIN"),
                rating("p1", "https://medium.com/@bundesstelle/x", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("e1", "https://de.wikipedia.org/wiki/Gesetz", "GESETZ_NORM", "NEIN"),
                rating("m1", "https://mixed.com/a", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("m2", "https://mixed.com/b", "WISSENSCHAFT", "NEIN"),
                rating("m3", "https://mixed.com/c", "WISSENSCHAFT", "NEIN"),
                rating("r1", "https://ratgeber-amt.net/a", "BEHOERDE_UNFALLVERSICHERUNG", "NEIN"),
                rating("r2", "https://ratgeber-amt.net/b", "KANZLEI_BERATUNG", "JA"),
                rating("r3", "https://ratgeber-amt.net/c", "KANZLEI_BERATUNG", "JA"),
                rating("k1", "https://kanzlei.com/x", "KANZLEI_BERATUNG", "NEIN"));
        Map<String, String> hosts = new LinkedHashMap<String, String>();
        for (Map.Entry<String, SourceRating> profile : profiles.entrySet()) {
            String url = profile.getValue().getAddress();
            hosts.put(profile.getKey(), url.startsWith("https://") ? url.replaceFirst("^https://(www\\.)?", "")
                    .replaceFirst("/.*$", "") : "");
        }
        String[] ids = {"c1", "c2", "c3", "j1", "w1", "w2", "i1", "i2", "l1", "v1", "g1", "d1", "u1", "f1", "p1", "e1",
                "m1", "m2", "m3", "r1", "r2", "r3", "k1"};
        List<String> capped = Arrays.asList("c1", "c2", "c3", "j1", "p1", "e1", "m1", "r1");

        SourceTiers.RunTiers run = SourceTiers.ofRun(profiles, hosts, true);

        assertEquals(Arrays.asList(2, 2, 2, 3, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 3, 3, 3, 2),
                tiers(run, ids));
        assertEquals(8, run.getCapped());
        assertEquals(Arrays.asList("amtsportal.info", "bundesstelle-verbraucherschutz.com", "de.wikipedia.org",
                "medium.com", "mixed.com", "normen-portal.org", "ratgeber-amt.net"), run.getCappedHosts());
        for (String id : ids) {
            assertEquals(id, capped.contains(id), run.isCapped(id));
        }
        assertFalse(run.isCapped(null));
        assertEquals("mixed.com and ratgeber-amt.net vote in two tiers", 2, run.getMixedHosts());
        assertArrayEquals("j1, r2 and r3 set back for self-interest, r1 from the second tier by its host",
                new int[]{0, 3, 1}, run.moves());
        assertEquals("source tiers by host (2 hosts with pages in several tiers): 3 sources set back for "
                + "self-interest, 1 set back and 0 lifted by the tier of their host; 8 sources capped at the second "
                + "tier for their domain [amtsportal.info, bundesstelle-verbraucherschutz.com, de.wikipedia.org, "
                + "medium.com, mixed.com, normen-portal.org, ratgeber-amt.net]", run.describe());

        SourceTiers.RunTiers byKind = SourceTiers.ofRun(profiles, hosts, false);
        assertEquals(Arrays.asList(2, 2, 2, 2, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 2, 2, 2, 1, 1, 2, 2, 2, 2),
                tiers(byKind, ids));
        assertEquals(8, byKind.getCapped());
        assertArrayEquals(new int[]{0, 0, 0}, byKind.moves());
        assertTrue(byKind.describe(), byKind.describe().startsWith("source tiers by the kind of each source; 8 "
                + "sources capped at the second tier for their domain"));

        // nothing capped: the lines read as before
        SourceTiers.RunTiers none = SourceTiers.ofRun(profiles(rating("k1", "https://kanzlei.com/x",
                "KANZLEI_BERATUNG", "NEIN")), hosts, true);
        assertEquals(0, none.getCapped());
        assertEquals(Collections.emptyList(), none.getCappedHosts());
        assertFalse(none.describe(), none.describe().contains("capped"));

        // the list is what keeps iso.org and lasi-info.com: without it they are capped like any other .org or .com
        assertNull(SourceTiers.cappedHostOf(profiles.get("i1")));
        assertNull(SourceTiers.cappedHostOf(profiles.get("i2")));
        assertNull(SourceTiers.cappedHostOf(profiles.get("v1")));
        assertEquals("iso.org", SourceTiers.cappedHostOf(profiles.get("i1"), KnownDomains.none()));
        assertEquals("lasi-info.com", SourceTiers.cappedHostOf(profiles.get("l1"), KnownDomains.none()));
        assertEquals("bundesstelle-verbraucherschutz.com", SourceTiers.cappedHostOf(profiles.get("c1")));
        assertEquals("medium.com", SourceTiers.cappedHostOf(profiles.get("p1")));
        assertNull("another scheme", SourceTiers.cappedHostOf(profiles.get("f1"), KnownDomains.none()));
        assertNull(SourceTiers.cappedHostOf(profiles.get("w2")));
        assertNull(SourceTiers.cappedHostOf(null));
        // the attribution reads the capped tier, the figures by kind keep the kind's tier
        assertEquals(1, SourceTiers.tierOf(profiles.get("c1")));
        assertEquals(2, SourceTiers.cappedTierOf(profiles.get("c1")));
        assertEquals(1, SourceTiers.cappedTierOf(profiles.get("i1")));
        assertEquals(2, SourceTiers.cappedTierOf(profiles.get("k1")));
        assertEquals(2, SourceTiers.cappedTierOf(null));
    }

    private static List<Integer> tiers(SourceTiers.RunTiers run, String... ids) {
        List<Integer> tiers = new ArrayList<Integer>();
        for (String id : ids) {
            tiers.add(run.tierOf(id));
        }
        return tiers;
    }

    private static JsonObject rating(String id, String url, String kind, String interest) {
        JsonObject json = new JsonObject();
        json.addProperty("v", SourceRatingLog.VERSION);
        json.addProperty("art", "quelle");
        json.addProperty("status", "OK");
        json.addProperty("quelleId", id);
        json.addProperty("adresse", url);
        json.addProperty("domain", url.replaceFirst("^https://", "").replaceFirst("/.*$", ""));
        json.addProperty("titel", "");
        json.addProperty("quellenart", kind);
        json.addProperty("rechtsraum", "DE");
        json.addProperty("eigeninteresse", interest);
        json.addProperty("datum", "");
        json.addProperty("anbieter", "");
        json.addProperty("grund", "");
        json.addProperty("modell", "modell");
        json.addProperty("zeit", "2026-12-12T05:00:00Z");
        return json;
    }

    private Map<String, SourceRating> profiles(JsonObject... ratings) throws Exception {
        File research = scratch.newFolder();
        SourceRatingLog log = new SourceRatingLog(research.toPath());
        Files.createDirectories(log.getFile().getParent());
        StringBuilder lines = new StringBuilder();
        for (JsonObject rating : ratings) {
            lines.append(rating).append('\n');
        }
        Files.write(log.getFile(), lines.toString().getBytes(StandardCharsets.UTF_8));
        return log.latestBySource();
    }
}
