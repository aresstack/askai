package com.aresstack.askai.research.runtime.sourcerating;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Whether a host lies under a domain anyone can buy for a business, so that what its name claims says nothing about
 * who publishes there: a generic ending ({@code .com}, {@code .net}, {@code .org}, {@code .info}, {@code .shop}, ...),
 * a country code sold worldwide as a brand ({@code .io}, {@code .co}, ...) or a commercial second level under a
 * country code ({@code co.uk}, {@code com.au}). None are: a plain country domain ({@code .de}, {@code .at}) and a
 * public second level under a country code, a brand one too ({@code gov.uk}, {@code gv.at}, {@code gov.co}); the
 * public generic endings {@code .gov}, {@code .edu} and {@code .mil} and the treaty ending {@code .int}; a regional
 * ending of an administration ({@code .nrw}); the endings no one can register, kept for tests and documentation
 * ({@code .example}, {@code .test}, {@code .invalid}, {@code .localhost}) or for networks of their own
 * ({@code .local}, {@code .arpa}); a non-Latin ending, in Unicode or in punycode ({@code xn--p1ai}; country codes and
 * generic endings are not told apart there); a numeric address ({@code 192.168.1.1}); and a host without a domain
 * ending. An onion address anyone can make, so {@code .onion} counts as buyable.
 *
 * <p>One rule for every place that asks: the book run caps a source rated a public body or a norm at the second rank
 * when its host lies under such a domain and the list of known domains does not name it (bookrun
 * {@code SourceTiers}). The bundesstelle-verbraucherschutz.com of round 6S, a commercial site with an authority's
 * name, had stood in the first rank there with 16 of the book's 40 citations of that rank.
 */
public final class BuyableDomain {

    /** Country codes sold worldwide as brand domains: a name like a public body there says as little as on .com. */
    private static final List<String> BRAND_COUNTRY_CODES = Collections.unmodifiableList(
            Arrays.asList("io", "co", "me", "tv", "cc", "ai", "ws", "to", "fm", "ly"));
    /**
     * Second levels under a country code that only public bodies and universities get ({@code gov.uk}, {@code gv.at},
     * {@code ac.uk}); the same as the public domains of the search's address guess (AddressKind).
     */
    static final List<String> PUBLIC_SECOND_LEVEL = Collections.unmodifiableList(
            Arrays.asList("gov", "gouv", "govt", "gv", "gob", "gc", "ac", "edu"));
    /** Second levels under a country code that anyone can register a business under ({@code co.uk}, {@code com.au}). */
    private static final List<String> COMMERCIAL_SECOND_LEVEL =
            Collections.unmodifiableList(Arrays.asList("co", "com", "net"));
    /**
     * Generic endings no business can buy: the public ones, the treaty one, and the special-use names that no
     * registry sells (RFC 2606, RFC 6761).
     */
    private static final List<String> NOT_FOR_SALE = Collections.unmodifiableList(Arrays.asList(
            "gov", "edu", "mil", "int", "example", "test", "invalid", "localhost", "local", "arpa"));
    /**
     * Regional endings that state and city administrations use for themselves ({@code land.nrw},
     * {@code schulministerium.nrw}, {@code verbraucherzentrale.nrw}): read like a country code.
     */
    private static final List<String> REGIONAL_ENDINGS = Collections.unmodifiableList(Arrays.asList(
            "nrw", "bayern", "berlin", "hamburg", "saarland", "koeln", "cologne", "ruhr", "wien", "tirol", "swiss",
            "brussels", "vlaanderen", "cat", "gal", "eus", "bzh", "scot", "wales", "cymru", "quebec"));

    private BuyableDomain() {
    }

    /**
     * Whether the host of an address (or a bare host) lies under a domain anyone can buy ({@link BuyableDomain}).
     * The host is the address's host without {@code www.} ({@link SourceSample#hostOf}), cut at the first character
     * a host name cannot hold ({@link #hostPart}).
     */
    public static boolean isBuyable(String hostOrAddress) {
        String host = hostPart(SourceSample.hostOf(hostOrAddress));
        return !host.isEmpty() && isBuyable(host.split("\\."));
    }

    /** The rule on the labels of a host, {@code ["www", "x", "co", "uk"]}. */
    static boolean isBuyable(String[] labels) {
        if (labels.length < 2) {
            return false;
        }
        String last = labels[labels.length - 1].toLowerCase(Locale.ROOT);
        if (last.isEmpty() || last.startsWith("xn--") || !last.matches("[a-z0-9-]+") || last.matches("[0-9]+")) {
            return false;
        }
        if (last.length() != 2) {
            return !NOT_FOR_SALE.contains(last) && !REGIONAL_ENDINGS.contains(last);
        }
        if (PUBLIC_SECOND_LEVEL.contains(labels[labels.length - 2].toLowerCase(Locale.ROOT))) {
            return false;
        }
        if (BRAND_COUNTRY_CODES.contains(last)) {
            return true;
        }
        return labels.length >= 3
                && COMMERCIAL_SECOND_LEVEL.contains(labels[labels.length - 2].toLowerCase(Locale.ROOT));
    }

    /**
     * The host up to the first character a host name cannot hold, without trailing dots: {@code
     * bundesnetzagentur.de} of {@code bundesnetzagentur.de›de›vportal}, {@code bmf.gv.at} of {@code bmf.gv.at,}.
     */
    public static String hostPart(String host) {
        String given = host == null ? "" : host;
        int end = 0;
        while (end < given.length()) {
            char c = given.charAt(end);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_')) {
                break;
            }
            end++;
        }
        String cut = given.substring(0, end);
        while (cut.endsWith(".")) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut;
    }
}
