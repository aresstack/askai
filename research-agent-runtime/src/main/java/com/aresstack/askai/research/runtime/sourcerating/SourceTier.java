package com.aresstack.askai.research.runtime.sourcerating;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * The rank of a kind of source, 1 (first) to {@link #TIERS}: one rule for every place that puts sources in order by
 * what they are, the search that decides which hits are read ({@link AddressKind}) and the book run that decides
 * which passages its evidence check reads first and which of a section's evidence its writer is given ({@link #rank}).
 * <ol>
 * <li>statute and norm, authority and accident insurer, science;</li>
 * <li>trade press, law firm and consultancy, association, anything else; a source without a usable kind stands here
 * as well, neither lifted nor set back;</li>
 * <li>maker and seller, reference work.</li>
 * </ol>
 */
public final class SourceTier {

    public static final int TIERS = 3;

    private SourceTier() {
    }

    /** The tier of a kind of source, 1 (first) to {@link #TIERS}; 2 for {@code null} and for a kind without a rank. */
    public static int of(SourceRating.Kind kind) {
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
     * The tier of a source by its kind and by whether its publisher sells what the text is about: a source of the
     * second tier whose rating says self-interest {@link SourceRating.SelfInterest#JA} counts as the third, like a
     * maker or seller (A17: guide portals that earn by what they recommend stood in the second tier and met the tier
     * clause of the book run's evidence rule). A source of the first tier keeps it: a statute, norm, authority or
     * science text stays first even where its publisher sells it, as a norm publisher sells the norm it describes.
     * {@code null} for either counts as unknown: the kind's tier stands.
     */
    public static int of(SourceRating.Kind kind, SourceRating.SelfInterest selfInterest) {
        int tier = of(kind);
        return kind != null && tier == 2 && selfInterest == SourceRating.SelfInterest.JA ? 3 : tier;
    }

    /** A tier forced into 1 to {@link #TIERS}; 2 for {@code null}. */
    public static int clamp(Integer tier) {
        return tier == null ? 2 : Math.max(1, Math.min(TIERS, tier.intValue()));
    }

    /** The nearest of {@code read} candidates that stay in their place whatever their source ({@link #rank}): half. */
    public static int keptOf(int read) {
        return Math.max(0, (read + 1) / 2);
    }

    /**
     * Candidates in the order they are read when only the first ones are read: the first {@code kept} stay in their
     * place whatever their source, so what only a maker answers is still read; then the nearest candidate of every
     * host that has none among them, by tier (1 first) and then nearness; then the rest in nearness order. Nothing is
     * dropped and nothing is doubled. The book run's evidence check reads a question's candidates in this order, and
     * its writer gets a key point's evidence in it.
     *
     * @param nearest the candidates, nearest (strongest) first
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
}
