package com.aresstack.askai.research.runtime.sourcerating;

/**
 * The rank of a kind of source, 1 (first) to {@link #TIERS}: one rule for every place that puts sources in order by
 * what they are, the search that decides which hits are read ({@link AddressKind}) and the book run that decides
 * which passages its evidence check reads first.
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

    /** A tier forced into 1 to {@link #TIERS}; 2 for {@code null}. */
    public static int clamp(Integer tier) {
        return tier == null ? 2 : Math.max(1, Math.min(TIERS, tier.intValue()));
    }
}
