package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.runtime.sourcerating.SourceRating;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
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
 * else: no name, no address, no word of the text. The host is the passage's address host, nothing more.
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
        return com.aresstack.askai.research.runtime.sourcerating.SourceTier.of(kind);
    }

    /** The nearest candidates that stay in their place when the evidence check reads {@code read} of them: half. */
    public static int keptOf(int read) {
        return Math.max(0, (read + 1) / 2);
    }

    /**
     * The candidates of a question, nearest first: the first {@code kept} stay in their place whatever their source;
     * then the nearest candidate of every host that has none among them, by tier (1 first) and then nearness; then
     * the rest in nearness order. Nothing is dropped and nothing is doubled.
     *
     * @param nearest the candidates, nearest to the question first
     * @param tier    the tier of a candidate, 1 first; {@code null} counts as 2
     * @param host    the host of a candidate; {@code null} or empty counts as a host of its own for that candidate
     * @param kept    the nearest candidates that are read whatever their source ({@link #keptOf})
     */
    public static <T> List<T> rank(List<T> nearest, Function<? super T, Integer> tier,
                                   Function<? super T, String> host, int kept) {
        int fixed = Math.max(0, Math.min(kept, nearest.size()));
        Set<String> seen = new HashSet<String>();
        List<Integer> seats = new ArrayList<Integer>();
        for (int i = 0; i < nearest.size(); i++) {
            String name = host.apply(nearest.get(i));
            String key = name == null || name.trim().isEmpty() ? "\u0000" + i : name.trim().toLowerCase(Locale.ROOT);
            if (seen.add(key) && i >= fixed) {
                seats.add(i);
            }
        }
        final List<T> list = nearest;
        final Function<? super T, Integer> tierOf = tier;
        Collections.sort(seats, (a, b) -> {
            int byTier = Integer.compare(clamp(tierOf.apply(list.get(a))), clamp(tierOf.apply(list.get(b))));
            return byTier != 0 ? byTier : Integer.compare(a, b);
        });
        List<T> out = new ArrayList<T>(nearest.size());
        boolean[] taken = new boolean[nearest.size()];
        for (int i = 0; i < fixed; i++) {
            out.add(nearest.get(i));
            taken[i] = true;
        }
        for (int i : seats) {
            out.add(nearest.get(i));
            taken[i] = true;
        }
        for (int i = fixed; i < nearest.size(); i++) {
            if (!taken[i]) {
                out.add(nearest.get(i));
            }
        }
        return out;
    }

    private static int clamp(Integer tier) {
        return tier == null ? 2 : Math.max(1, Math.min(TIERS, tier.intValue()));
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
