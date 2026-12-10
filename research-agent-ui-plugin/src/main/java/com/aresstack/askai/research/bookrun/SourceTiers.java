package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.runtime.sourcerating.SourceRating;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/**
 * The rank of a source by what its profile says it is, used where the candidates of a question are put in order. The
 * evidence check reads only as many of the nearest passages as its calls hold; a vendor's page that words the
 * question almost as it was asked stood before the authority's leaflet and took its place. Among the
 * {@link #WINDOW} nearest candidates the passages of the better kind of source therefore come first; within a tier
 * the order by nearness stays, and beyond the window nothing moves, so a passage far from the question is never
 * lifted over a near one for its source alone.
 *
 * <p>The window is wider than what the check reads: one call holds 5 to 14 passages, the window 60. Ordered whole,
 * the passages read would all be of the first tier whenever the window holds that many, however far from the
 * question, and the nearest passages of a maker would not be read at all, also where only a maker answers. The book
 * run therefore leaves the nearest in their place, half of what its calls read ({@link #keptOf}), and orders the rest
 * of the window behind them: one half of the check goes to the nearest passages, the other to the better sources.
 *
 * <p>The tier comes from the kind the source rating gave the source ({@link SourceRating.Kind}) and from nothing
 * else: no name, no address, no word of the text.
 * <ol>
 * <li>statute and norm, authority and accident insurer, science;</li>
 * <li>trade press, law firm and consultancy, association; a source of another kind or without a usable profile
 * stands here as well, neither lifted nor set back;</li>
 * <li>maker and seller, reference work.</li>
 * </ol>
 */
public final class SourceTiers {

    /** The nearest candidates that are put in order by tier; the candidates after them keep their place. */
    public static final int WINDOW = 60;
    public static final int TIERS = 3;

    private SourceTiers() {
    }

    /** The tier of a source profile, 1 (first) to {@link #TIERS}; 2 without a usable profile. */
    public static int tierOf(SourceRating profile) {
        return tierOf(profile == null || !profile.isOk() ? null : profile.getKind());
    }

    /** The tier of a kind of source, 1 (first) to {@link #TIERS}; 2 for {@code null} and for a kind without a rank. */
    public static int tierOf(SourceRating.Kind kind) {
        if (kind == null) {
            return 2;
        }
        switch (kind) {
            case GESETZ_NORM:
            case BEHOERDE_UNFALLVERSICHERUNG:
            case WISSENSCHAFT:
                return 1;
            case HERSTELLER_HANDEL:
            case NACHSCHLAGEWERK:
                return 3;
            default:
                return 2;
        }
    }

    /**
     * The candidates of a question, nearest first, with the first {@link #WINDOW} put in order by tier.
     *
     * @param nearest the candidates, nearest to the question first
     * @param tier    the tier of a candidate, 1 first
     */
    public static <T> List<T> rank(List<T> nearest, Function<? super T, Integer> tier) {
        return rank(nearest, tier, 0);
    }

    /** The nearest candidates that stay in their place when the evidence check reads {@code read} of them: half. */
    public static int keptOf(int read) {
        return Math.max(0, (read + 1) / 2);
    }

    /**
     * The candidates of a question, nearest first: the first {@code kept} stay in their place whatever their tier,
     * the candidates after them up to the {@link #WINDOW}th are put in order by tier, the rest keeps its place.
     *
     * @param kept the nearest candidates that are read whatever their source ({@link #keptOf})
     */
    public static <T> List<T> rank(List<T> nearest, Function<? super T, Integer> tier, int kept) {
        int head = Math.max(0, Math.min(WINDOW, nearest.size()));
        int fixed = Math.max(0, Math.min(kept, head));
        List<T> out = new ArrayList<T>(nearest.size());
        out.addAll(nearest.subList(0, fixed));
        for (int wanted = 1; wanted <= TIERS; wanted++) {
            for (T candidate : nearest.subList(fixed, head)) {
                if (clamp(tier.apply(candidate)) == wanted) {
                    out.add(candidate);
                }
            }
        }
        out.addAll(nearest.subList(head, nearest.size()));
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
