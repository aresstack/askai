package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.runtime.sourcerating.BuyableDomain;
import com.aresstack.askai.research.runtime.sourcerating.KnownDomains;
import com.aresstack.askai.research.runtime.sourcerating.SourceRating;
import com.aresstack.askai.research.runtime.sourcerating.SourceSample;
import com.aresstack.askai.research.runtime.sourcerating.SourceTier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;

/**
 * The rank of a source by what its profile says it is, used where the candidates of a question are put in order. The
 * evidence check reads only as many of the nearest passages as its calls hold; a vendor's page that words the
 * question almost as it was asked stood before the authority's leaflet and took its place.
 *
 * <p>The order ({@link #rank}): the nearest half of what the check reads stays in its place, whatever its source
 * ({@link #keptOf}), so a question only a maker answers still gets its answer read. Behind it every further host gets
 * one seat: the nearest passage of each host none of whose passages is in that half, the better tier first and
 * within a tier the nearer first. Behind the seats the rest follows by nearness. Until 11.12.2026 the passages of the
 * {@code 60} nearest behind the kept half were put in order by tier instead; with the check reading 117 passages per
 * question on a 16,384-token context and about 835 on 131,072, that window moved 2 places or none. On the basket of
 * the first real book the host seats bring into the reading what norm bodies and consumer advice say (stock replay of
 * 11.12.2026: in the two calls of a 16,384-token check 10 direct evidence texts of norm bodies, publishers of norms and
 * grid operators and 8 of consumer advice against none of either); lifting every first-tier passage would have
 * filled the reading with register pages and authorities' navigation, which hold almost no answer as captured.
 *
 * <p>The tier comes from the kind the source rating gave the source ({@link SourceRating.Kind}) and from nothing
 * else: no name, no address, no word of the text. The host is the passage's address host, nothing more. One rule
 * reads the address all the same, and it only ever sets a source back ({@link #cappedHostOf}): a source rated a
 * statute or norm or an authority whose web address lies under a domain anyone can buy ({@link BuyableDomain}) and
 * which the list of known domains does not name as such a publisher stands at most in the second tier. A commercial
 * site with an authority's name had stood in the first with 16 of the 40 first-tier citations of the book of round 6S
 * (bundesstelle-verbraucherschutz.com, 12.12.2026). Most authorities and norm bodies publish under a country domain,
 * a public one or a listed one and keep their tier; one on a generic ending that the list does not name is capped as
 * well, and the list is where it gets named.
 * <ol>
 * <li>statute and norm, authority and accident insurer, science;</li>
 * <li>trade press, law firm and consultancy, association; a source of another kind or without a usable profile
 * stands here as well, neither lifted nor set back;</li>
 * <li>maker and seller, reference work.</li>
 * </ol>
 */
public final class SourceTiers {

    public static final int TIERS = 3;

    private SourceTiers() {
    }

    /** The tier of a source profile, 1 (first) to {@link #TIERS}; 2 without a usable profile. */
    public static int tierOf(SourceRating profile) {
        return tierOf(profile == null || !profile.isOk() ? null : profile.getKind());
    }

    /** The tier of a kind of source, 1 (first) to {@link #TIERS}; 2 for {@code null} and for a kind without a rank. */
    public static int tierOf(SourceRating.Kind kind) {
        // One mapping for the book run and for the reading order of a search (SourceKindOrder).
        return SourceTier.of(kind);
    }

    /** The tier of a source profile by its kind, capped at the second for its domain ({@link #cappedHostOf}). */
    public static int cappedTierOf(SourceRating profile) {
        int tier = tierOf(profile);
        return cappedHostOf(profile) == null ? tier : Math.max(2, tier);
    }

    /**
     * The host for which the run caps a source at the second tier, {@code null} when it does not: the source is
     * rated a statute or norm or an authority ({@link SourceRating.Kind#GESETZ_NORM},
     * {@link SourceRating.Kind#BEHOERDE_UNFALLVERSICHERUNG}), its address is a web address whose host lies under a
     * domain anyone can buy ({@link BuyableDomain}: {@code .com}, {@code .org}, {@code .info}, {@code .io},
     * {@code co.uk}, ...), and the list of known domains shipped with the app does not name the host or a domain
     * above it as a publisher that can speak for the state or a standard ({@link KnownDomains#suggest}: statute and
     * norm, authority, science, association). The list is read here although the book run rates without it: it is
     * what tells {@code iso.org}, {@code lasi-info.com} or {@code vde.com} from a site that only bears an
     * authority's name. A host the list names as a platform, a reference work, the press, a firm or a seller
     * ({@code medium.com}, {@code wikipedia.org}) is capped like an unlisted one: a page there rated an authority
     * contradicts the list. Science stays uncapped; many scientific publishers sit on {@code .com}.
     */
    public static String cappedHostOf(SourceRating profile) {
        return cappedHostOf(profile, shippedDomains());
    }

    static String cappedHostOf(SourceRating profile, KnownDomains known) {
        if (profile == null || !profile.isOk() || !claimsPublicBody(profile.getKind())) {
            return null;
        }
        String address = profile.getAddress() == null ? "" : profile.getAddress().trim();
        String lower = address.toLowerCase(Locale.ROOT);
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return null;
        }
        String host = BuyableDomain.hostPart(SourceSample.hostOf(address));
        if (host.isEmpty() || !BuyableDomain.isBuyable(host)) {
            return null;
        }
        KnownDomains.Entry listed = known == null ? null : known.suggest(host);
        return listed != null && speaksForStateOrStandard(listed.getKind()) ? null : host;
    }

    /** The listed kinds that keep a host's authority or norm pages in their tier. */
    private static boolean speaksForStateOrStandard(SourceRating.Kind kind) {
        return kind == SourceRating.Kind.GESETZ_NORM || kind == SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG
                || kind == SourceRating.Kind.WISSENSCHAFT || kind == SourceRating.Kind.VERBAND;
    }

    /** The kinds that claim to speak for the state or a standard: statute and norm, authority and accident insurer. */
    static boolean claimsPublicBody(SourceRating.Kind kind) {
        return kind == SourceRating.Kind.GESETZ_NORM || kind == SourceRating.Kind.BEHOERDE_UNFALLVERSICHERUNG;
    }

    private static final Object DOMAINS_LOCK = new Object();
    private static volatile KnownDomains shippedDomains;

    /** The list of known domains shipped with the app, read once. */
    private static KnownDomains shippedDomains() {
        KnownDomains result = shippedDomains;
        if (result == null) {
            synchronized (DOMAINS_LOCK) {
                result = shippedDomains;
                if (result == null) {
                    result = KnownDomains.shipped();
                    shippedDomains = result;
                }
            }
        }
        return result;
    }

    /** The nearest candidates that stay in their place when the evidence check reads {@code read} of them: half. */
    public static int keptOf(int read) {
        return SourceTier.keptOf(read);
    }

    /**
     * The candidates of a question, nearest first: the first {@code kept} stay in their place whatever their source;
     * then the nearest candidate of every host that has none among them, by tier (1 first) and then nearness; then
     * the rest in nearness order. Nothing is dropped and nothing is doubled. One code with the order of the evidence
     * a section's writer is given ({@link SourceTier#rank}).
     *
     * @param nearest the candidates, nearest to the question first
     * @param tier    the tier of a candidate, 1 first; {@code null} counts as 2
     * @param host    the host of a candidate; {@code null} or empty counts as a host of its own for that candidate
     * @param kept    the nearest candidates that are read whatever their source ({@link #keptOf})
     */
    public static <T> List<T> rank(List<T> nearest, Function<? super T, Integer> tier,
                                   Function<? super T, String> host, int kept) {
        return SourceTier.rank(nearest, tier, host, kept);
    }

    private static int clamp(Integer tier) {
        return SourceTier.clamp(tier);
    }

    /**
     * The tier of a source profile by its kind and its self-interest ({@link SourceTier#of(SourceRating.Kind,
     * SourceRating.SelfInterest)}): a second-tier source whose publisher sells what the text is about counts as the
     * third; 2 without a usable profile.
     */
    public static int tierWithInterestOf(SourceRating profile) {
        return profile == null || !profile.isOk() ? SourceTier.of(null)
                : SourceTier.of(profile.getKind(), profile.getSelfInterest());
    }

    /**
     * The tiers of a run's sources, one per host (A17): every page of a host gets the tier most of its rated pages
     * have, by kind and with a page whose publisher sells what it is about counted as the third tier
     * ({@link #tierWithInterestOf}); on a tie the lower tier (the larger number) wins. A guide portal rated a law firm
     * or consultancy on one page and a seller on the next is one portal, so it stands in one tier. A source whose host
     * has no rated page keeps tier 2, neither lifted nor set back. Nothing but the ratings decides: no name, no
     * address, no word of the text; the host is only what groups the pages. The one exception is the cap for the
     * domain ({@link #cappedHostOf}), with and without {@code byHost}: a capped source counts as a source of the
     * second tier, so it votes for its host with the second tier, or with the third when its publisher sells what it
     * is about, and stands in the second at best whatever its host's other pages say.
     *
     * @param profiles     the ratings of the run, by source id
     * @param hostOfSource the host (seat) of every source of the run, by source id ({@code BookRun.seatOf}); a
     *                     source without one counts as a host of its own
     * @param byHost       {@code false} keeps the tier of each source's kind alone, as before A17
     */
    public static RunTiers ofRun(Map<String, SourceRating> profiles, Map<String, String> hostOfSource,
                                 boolean byHost) {
        return ofRun(profiles, hostOfSource, byHost, shippedDomains());
    }

    static RunTiers ofRun(Map<String, SourceRating> profiles, Map<String, String> hostOfSource, boolean byHost,
                          KnownDomains known) {
        Map<String, SourceRating> rated = profiles == null ? Collections.<String, SourceRating>emptyMap() : profiles;
        Map<String, String> hosts = hostOfSource == null ? Collections.<String, String>emptyMap() : hostOfSource;
        Map<String, Integer> bySource = new LinkedHashMap<String, Integer>();
        Map<String, String> capped = new LinkedHashMap<String, String>();
        for (Map.Entry<String, SourceRating> profile : rated.entrySet()) {
            String host = cappedHostOf(profile.getValue(), known);
            if (host != null) {
                capped.put(profile.getKey(), host);
            }
        }
        if (!byHost) {
            for (Map.Entry<String, SourceRating> profile : rated.entrySet()) {
                int tier = tierOf(profile.getValue());
                bySource.put(profile.getKey(), capped.containsKey(profile.getKey()) ? Math.max(2, tier) : tier);
            }
            return new RunTiers(bySource, rated, false, 0, capped);
        }
        Map<String, int[]> counts = new LinkedHashMap<String, int[]>();
        java.util.Set<String> all = new java.util.LinkedHashSet<String>(hosts.keySet());
        all.addAll(rated.keySet());
        for (String sourceId : all) {
            SourceRating profile = rated.get(sourceId);
            if (profile == null || !profile.isOk() || profile.getKind() == null) {
                continue;
            }
            int[] count = counts.get(hostKey(sourceId, hosts));
            if (count == null) {
                count = new int[TIERS];
                counts.put(hostKey(sourceId, hosts), count);
            }
            count[voteTier(profile, capped.containsKey(sourceId)) - 1]++;
        }
        Map<String, Integer> tierOfHost = new LinkedHashMap<String, Integer>();
        int mixed = 0;
        for (Map.Entry<String, int[]> host : counts.entrySet()) {
            int best = 0;
            int kinds = 0;
            for (int tier = 1; tier <= TIERS; tier++) {
                int count = host.getValue()[tier - 1];
                kinds += count > 0 ? 1 : 0;
                if (count > 0 && count >= (best == 0 ? 0 : host.getValue()[best - 1])) {
                    best = tier; // a later (lower) tier wins a tie
                }
            }
            tierOfHost.put(host.getKey(), best);
            mixed += kinds > 1 ? 1 : 0;
        }
        for (String sourceId : all) {
            Integer tier = tierOfHost.get(hostKey(sourceId, hosts));
            if (tier != null) {
                bySource.put(sourceId, capped.containsKey(sourceId) ? Math.max(2, tier) : tier);
            }
        }
        return new RunTiers(bySource, rated, true, mixed, capped);
    }

    /**
     * The tier a rated source votes for its host with ({@link #ofRun}): by kind and self-interest; capped for its
     * domain, a source of the second tier, so the third with self-interest.
     */
    private static int voteTier(SourceRating profile, boolean capped) {
        int own = clamp(tierWithInterestOf(profile));
        if (!capped) {
            return own;
        }
        return profile.getSelfInterest() == SourceRating.SelfInterest.JA ? TIERS : Math.max(2, own);
    }

    private static String hostKey(String sourceId, Map<String, String> hosts) {
        String host = hosts.get(sourceId);
        return host == null || host.trim().isEmpty() ? "quelle:" + sourceId : host.trim().toLowerCase(Locale.ROOT);
    }

    /** The tier of every source of one run ({@link #ofRun}). */
    public static final class RunTiers {
        private final Map<String, Integer> bySource;
        private final Map<String, SourceRating> profiles;
        private final boolean byHost;
        private final int mixedHosts;
        private final Map<String, String> capped;

        RunTiers(Map<String, Integer> bySource, Map<String, SourceRating> profiles, boolean byHost, int mixedHosts,
                 Map<String, String> capped) {
            this.bySource = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(bySource));
            this.profiles = profiles;
            this.byHost = byHost;
            this.mixedHosts = mixedHosts;
            this.capped = Collections.unmodifiableMap(new LinkedHashMap<String, String>(capped));
        }

        /** The tiers of each source's kind alone, as before A17 ({@code byHost} off). */
        public static RunTiers ofKinds(Map<String, SourceRating> profiles) {
            return ofRun(profiles, Collections.<String, String>emptyMap(), false);
        }

        /** The tier of a source in this run, 1 (first) to {@link #TIERS}; 2 for a source the run knows no tier of. */
        public int tierOf(String sourceId) {
            Integer tier = sourceId == null ? null : bySource.get(sourceId);
            return tier == null ? 2 : tier.intValue();
        }

        /** Whether the tiers are one per host with self-interest counted ({@link #ofRun} with {@code byHost}). */
        public boolean isByHost() {
            return byHost;
        }

        /** The hosts whose rated pages fall in more than one tier (by kind and self-interest). */
        public int getMixedHosts() {
            return mixedHosts;
        }

        /** Whether the run capped the source at the second tier for its domain ({@link SourceTiers#cappedHostOf}). */
        public boolean isCapped(String sourceId) {
            return sourceId != null && capped.containsKey(sourceId);
        }

        /** The sources of the run capped at the second tier for their domain. */
        public int getCapped() {
            return capped.size();
        }

        /** The hosts of the capped sources, each once, in alphabetical order. */
        public List<String> getCappedHosts() {
            List<String> hosts = new ArrayList<String>(new java.util.TreeSet<String>(capped.values()));
            return Collections.unmodifiableList(hosts);
        }

        /**
         * Per rated source how its run tier differs from the tier of its kind alone: {@code [lifted, set back for
         * self-interest, set back by its host]}; a source set back by both counts for self-interest. A source capped
         * for its domain is measured from the second tier: the cap has its own count ({@link #getCapped}), a further
         * step back for self-interest or by its host counts here.
         */
        public int[] moves() {
            int lifted = 0;
            int interest = 0;
            int host = 0;
            for (Map.Entry<String, SourceRating> profile : profiles.entrySet()) {
                if (profile.getValue() == null || !profile.getValue().isOk()) {
                    continue;
                }
                boolean cap = isCapped(profile.getKey());
                int kind = cap ? Math.max(2, SourceTiers.tierOf(profile.getValue()))
                        : SourceTiers.tierOf(profile.getValue());
                int run = tierOf(profile.getKey());
                if (run < kind) {
                    lifted++;
                } else if (run > kind) {
                    if (voteTier(profile.getValue(), cap) > kind) {
                        interest++;
                    } else {
                        host++;
                    }
                }
            }
            return new int[]{lifted, interest, host};
        }

        /** One line for the log of the run. */
        public String describe() {
            String cap = capped.isEmpty() ? "" : "; " + capped.size() + (capped.size() == 1 ? " source" : " sources")
                    + " capped at the second tier for their domain " + getCappedHosts();
            if (!byHost) {
                return "source tiers by the kind of each source" + cap;
            }
            int[] moves = moves();
            return "source tiers by host (" + mixedHosts + (mixedHosts == 1 ? " host" : " hosts")
                    + " with pages in several tiers): " + moves[1] + " sources set back for self-interest, "
                    + moves[2] + " set back and " + moves[0] + " lifted by the tier of their host" + cap;
        }
    }

    /** How the direct evidence of a run spreads over the tiers. */
    public static final class Shares {
        private final int[] counts;

        Shares(int[] counts) {
            this.counts = counts.clone();
        }

        /** The texts of direct evidence from sources of the tier (1 to {@link #TIERS}). */
        public int count(int tier) {
            return tier < 1 || tier > TIERS ? 0 : counts[tier - 1];
        }

        public int total() {
            int sum = 0;
            for (int count : counts) {
                sum += count;
            }
            return sum;
        }

        /** The share of the tier in the direct evidence in percent, rounded; 0 without direct evidence. */
        public int percent(int tier) {
            int total = total();
            return total == 0 ? 0 : (int) Math.round(100.0 * count(tier) / total);
        }

        /**
         * One line for the reader of the report, in German, by rank alone: for the tiers of a run
         * ({@link RunTiers}), where a rank holds more than the kinds {@link #describe} names (a self-interested law
         * firm stands in the third, a page of an authority's host in the first).
         */
        public String describeRanks() {
            int total = total();
            if (total == 0) {
                return "keine direkten Belege";
            }
            return String.format(Locale.ROOT, "%d direkte Belege: %d im ersten Rang (%d %%), %d im zweiten Rang "
                    + "(%d %%), %d im dritten Rang (%d %%)", total, count(1), percent(1), count(2), percent(2),
                    count(3), percent(3));
        }

        /** One line for the reader of the report, in German. */
        public String describe() {
            int total = total();
            if (total == 0) {
                return "keine direkten Belege";
            }
            return String.format(Locale.ROOT, "%d direkte Belege: %d aus Gesetz, Behörde, Unfallversicherung und "
                    + "Wissenschaft (%d %%), %d aus Fachpresse, Kanzlei, Verband und sonstigen Quellen (%d %%), "
                    + "%d von Herstellern, Händlern und aus Nachschlagewerken (%d %%)", total, count(1), percent(1),
                    count(2), percent(2), count(3), percent(3));
        }
    }

    /**
     * The direct evidence by tier.
     *
     * @param tiersOfDirectEvidence the tier of the source of every text of direct evidence, one entry per text
     */
    public static Shares shares(List<Integer> tiersOfDirectEvidence) {
        int[] counts = new int[TIERS];
        for (Integer tier : tiersOfDirectEvidence == null ? Collections.<Integer>emptyList()
                : tiersOfDirectEvidence) {
            counts[clamp(tier) - 1]++;
        }
        return new Shares(counts);
    }
}
