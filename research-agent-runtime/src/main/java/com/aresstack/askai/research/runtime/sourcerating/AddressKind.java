package com.aresstack.askai.research.runtime.sourcerating;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * What the address of a search hit alone says about the kind of its source, before the page is read: a tier of
 * {@link SourceTier} and the rule that gave it. A search reads only so many of its hits; this guess lets the better
 * kinds of source be among them ({@code SourceKindOrder}). It is a guess from the address and nothing else, and it
 * decides no evidence: once a page is read, the book run rates the source from its text ({@link SourceRater}).
 *
 * <p>The rules name kinds of publisher and shapes of address, never a site chosen for one subject:
 * <ol>
 * <li>a host the shipped list of public institutions, law databases, publishers and reference works knows
 * ({@link KnownDomains}) gets the tier of its listed kind;</li>
 * <li>a public domain ({@code .gov}, {@code gov.uk}, {@code gouv.fr}, {@code gv.at}, {@code .edu}, {@code ac.uk},
 * {@code bund.de}, {@code europa.eu}, {@code admin.ch}), a host named as a public body (it starts with
 * {@code bundes}, but not {@code bundesverband}, or holds {@code ministerium}, {@code bundesamt}, {@code landesamt},
 * or ends in {@code register}) and a consumer advice centre ({@code verbraucherzentrale}, {@code vzbv}) are tier 1;
 * the name of a public body or a consumer advice centre counts only where such a body may have it: under a country
 * code ({@code .de}, {@code .at}, ...) that is neither a commercial second level ({@code co.uk}, {@code com.au})
 * nor one sold as a brand ({@code .io}, {@code .co}, ...), under a regional ending a state or city administration
 * uses ({@code .nrw}, {@code .bayern}, {@code .wien}, ...), under {@code .int} or a non-Latin ending; such a name on
 * {@code .com}, {@code .net}, {@code .org}, {@code .info}, {@code .shop} or another generic domain anyone can buy
 * is a private site and gets no tier from it (a public body there must be on the list); text glued to a host
 * ({@code bundesnetzagentur.de›DE›Vportal}, {@code bmf.gv.at,}) is not read as part of it;
 * </li>
 * <li>an address shaped like a shop or a company blog (a path part {@code shop}, {@code produkt}, {@code products},
 * {@code collections}, {@code kaufen}, {@code blog}, {@code blogs}, a first path part {@code pages}, ..., a host under
 * {@code .blog}) and a site
 * named after the subject of the search (its name holds a subject word, see {@code SourceKindOrder}) are tier 3:
 * that is how shops and the affiliate portals around them build their pages;</li>
 * <li>every other address is tier 2, neither lifted nor set back: the press, associations, advice portals.</li>
 * </ol>
 * A rule higher in the list wins. Immutable.
 */
public final class AddressKind {

    /** Which rule gave the tier. */
    public enum Reason {
        LISTED, PUBLIC_DOMAIN, PUBLIC_BODY_NAME, CONSUMER_ADVICE, SHOP_ADDRESS, BLOG_ADDRESS, SUBJECT_IN_NAME, NONE
    }

    /** One guess; immutable. */
    public static final class Guess {
        private final int tier;
        private final Reason reason;
        private final String detail;

        Guess(int tier, Reason reason, String detail) {
            this.tier = SourceTier.clamp(tier);
            this.reason = reason;
            this.detail = detail == null ? "" : detail;
        }

        /** 1 (first) to {@link SourceTier#TIERS}. */
        public int getTier() {
            return tier;
        }

        public Reason getReason() {
            return reason;
        }

        /** What matched: the listed domain, the name part, the path part or the subject word; may be empty. */
        public String getDetail() {
            return detail;
        }

        /**
         * Whether the address names a primary publisher: a listed host of the first tier (a law or standards text, an
         * authority, a scientific publisher), a public domain or a host named as a public body. A consumer advice
         * centre is of the first tier too, but it retells what the law and the authorities say: no primary address.
         */
        public boolean isPrimary() {
            return tier == 1
                    && (reason == Reason.LISTED || reason == Reason.PUBLIC_DOMAIN || reason == Reason.PUBLIC_BODY_NAME);
        }

        @Override
        public String toString() {
            return "tier " + tier + " " + reason + (detail.isEmpty() ? "" : " (" + detail + ")");
        }
    }

    private static final Guess NEUTRAL = new Guess(2, Reason.NONE, "");

    /** Second-level labels under a country code that only public bodies and universities get. */
    private static final List<String> PUBLIC_SECOND_LEVEL =
            Collections.unmodifiableList(java.util.Arrays.asList("gov", "gouv", "govt", "gv", "gob", "gc", "ac", "edu"));
    /**
     * Country codes sold worldwide as brand domains ({@code .io}, {@code .co}, ...): a name like a public body there
     * says as little as under {@code .com}.
     */
    private static final List<String> BRAND_COUNTRY_CODES = Collections.unmodifiableList(
            java.util.Arrays.asList("io", "co", "me", "tv", "cc", "ai", "ws", "to", "fm", "ly"));
    /** Second levels under a country code that anyone can register a business under ({@code co.uk}, {@code com.au}). */
    private static final List<String> COMMERCIAL_SECOND_LEVEL =
            Collections.unmodifiableList(java.util.Arrays.asList("co", "com", "net"));
    /**
     * The generic top-level domain only treaty organisations get; {@code .gov}, {@code .edu} and {@code .mil} are
     * public domains. Every other generic domain, {@code .org} too, anyone can buy.
     */
    private static final String TREATY_DOMAIN = "int";
    /**
     * Regional endings that state and city administrations use for themselves ({@code land.nrw},
     * {@code schulministerium.nrw}, {@code verbraucherzentrale.nrw}): read like a country code.
     */
    private static final List<String> REGIONAL_ENDINGS = Collections.unmodifiableList(java.util.Arrays.asList(
            "nrw", "bayern", "berlin", "hamburg", "saarland", "koeln", "cologne", "ruhr", "wien", "tirol", "swiss",
            "brussels", "vlaanderen", "cat", "gal", "eus", "bzh", "scot", "wales", "cymru", "quebec"));
    /** Public domains that are not a top-level suffix but a public second level. */
    private static final List<String> PUBLIC_DOMAINS =
            Collections.unmodifiableList(java.util.Arrays.asList("bund.de", "europa.eu", "admin.ch"));
    private static final List<String> SHOP_PARTS = Collections.unmodifiableList(java.util.Arrays.asList(
            "shop", "shops", "produkt", "produkte", "product", "products", "collections", "kaufen", "warenkorb",
            "cart", "checkout", "angebot", "angebote", "loesung", "loesungen", "solution", "solutions"));
    private static final List<String> BLOG_PARTS = Collections.unmodifiableList(java.util.Arrays.asList(
            "blog", "blogs"));
    /** A first path part that shop systems give their content pages ({@code /pages/...}). */
    private static final String SHOP_PAGES = "pages";

    private static final Object SHIPPED_LOCK = new Object();
    private static volatile AddressKind shipped;

    private final KnownDomains known;

    /** @param known the list of known domains; {@link KnownDomains#none()} for the address rules alone */
    public AddressKind(KnownDomains known) {
        this.known = known == null ? KnownDomains.none() : known;
    }

    /** The rules with the list shipped with the app, read once. */
    public static AddressKind shipped() {
        AddressKind result = shipped;
        if (result == null) {
            synchronized (SHIPPED_LOCK) {
                result = shipped;
                if (result == null) {
                    result = new AddressKind(KnownDomains.shipped());
                    shipped = result;
                }
            }
        }
        return result;
    }

    /** The guess for an address without subject words. */
    public Guess of(String address) {
        return of(address, Collections.<String>emptyList());
    }

    /**
     * The guess for an address.
     *
     * @param address      the URL of the hit, or its host
     * @param subjectWords lower-case words naming the subject of the search; a site whose name holds one is tier 3
     */
    public Guess of(String address, Collection<String> subjectWords) {
        String host = hostPart(SourceSample.hostOf(address));
        if (host.isEmpty()) {
            return NEUTRAL;
        }
        KnownDomains.Entry entry = known.suggest(host);
        if (entry != null) {
            return new Guess(SourceTier.of(entry.getKind()), Reason.LISTED, entry.getDomain());
        }
        String[] labels = host.split("\\.");
        String publicDomain = publicDomain(host, labels);
        if (publicDomain != null) {
            return new Guess(1, Reason.PUBLIC_DOMAIN, publicDomain);
        }
        String name = registrableName(labels);
        String publicBody = publicBodyPart(name);
        if (publicBody != null && !commercialDomain(labels)) {
            return new Guess(1, Reason.PUBLIC_BODY_NAME, publicBody);
        }
        if ((name.contains("verbraucherzentrale") || "vzbv".equals(name)) && !commercialDomain(labels)) {
            return new Guess(1, Reason.CONSUMER_ADVICE, name);
        }
        List<String> parts = pathParts(address);
        for (String part : parts) {
            if (SHOP_PARTS.contains(part)) {
                return new Guess(3, Reason.SHOP_ADDRESS, part);
            }
        }
        if (!parts.isEmpty() && SHOP_PAGES.equals(parts.get(0))) {
            return new Guess(3, Reason.SHOP_ADDRESS, SHOP_PAGES);
        }
        for (String part : parts) {
            if (BLOG_PARTS.contains(part)) {
                return new Guess(3, Reason.BLOG_ADDRESS, part);
            }
        }
        if ("blog".equals(labels[labels.length - 1])) {
            return new Guess(3, Reason.BLOG_ADDRESS, ".blog");
        }
        String word = subjectWordIn(name, subjectWords);
        if (word != null) {
            return new Guess(3, Reason.SUBJECT_IN_NAME, word);
        }
        return NEUTRAL;
    }

    private static String publicDomain(String host, String[] labels) {
        String last = labels[labels.length - 1];
        if ("gov".equals(last) || "edu".equals(last) || "mil".equals(last)) {
            return "." + last;
        }
        // gov.uk and gv.at are the portals themselves, www.hse.gov.uk and bmf.gv.at their bodies
        if (labels.length >= 2 && last.length() == 2 && PUBLIC_SECOND_LEVEL.contains(labels[labels.length - 2])) {
            return labels[labels.length - 2] + "." + last;
        }
        for (String domain : PUBLIC_DOMAINS) {
            if (host.equals(domain) || host.endsWith("." + domain)) {
                return domain;
            }
        }
        return null;
    }

    /**
     * Whether the host lies under a domain anyone can buy for a business, so that a name like a public body says
     * nothing: a generic domain other than {@code .int} ({@code .com}, {@code .net}, {@code .org}, {@code .info},
     * {@code .shop}, ...), a country code sold as a brand ({@code .io}, {@code .co}, ...) or a commercial second level
     * under a country code ({@code co.uk}, {@code com.au}). None are: a plain country domain ({@code .de},
     * {@code .at}), a regional ending of an administration ({@code .nrw}), a non-Latin ending, in Unicode or in
     * punycode ({@code xn--p1ai}; country codes and generic endings are not told apart there), and a host without a
     * domain ending.
     */
    static boolean commercialDomain(String[] labels) {
        if (labels.length < 2) {
            return false;
        }
        String last = labels[labels.length - 1].toLowerCase(Locale.ROOT);
        if (last.isEmpty() || last.startsWith("xn--") || !last.matches("[a-z0-9-]+")) {
            return false;
        }
        if (last.length() != 2) {
            return !TREATY_DOMAIN.equals(last) && !REGIONAL_ENDINGS.contains(last);
        }
        if (BRAND_COUNTRY_CODES.contains(last)) {
            return true;
        }
        return labels.length >= 3 && COMMERCIAL_SECOND_LEVEL.contains(labels[labels.length - 2]);
    }

    /**
     * The host up to the first character a host name cannot hold, without trailing dots: {@code
     * bundesnetzagentur.de} of {@code bundesnetzagentur.de›de›vportal}, {@code bmf.gv.at} of {@code bmf.gv.at,}.
     */
    static String hostPart(String host) {
        int end = 0;
        while (end < host.length()) {
            char c = host.charAt(end);
            if (!(Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_')) {
                break;
            }
            end++;
        }
        String cut = host.substring(0, end);
        while (cut.endsWith(".")) {
            cut = cut.substring(0, cut.length() - 1);
        }
        return cut;
    }

    /** The name a host is registered under, without hyphens: {@code verbraucherzentrale-bayern.de} -> its first label. */
    static String registrableName(String[] labels) {
        if (labels.length < 2) {
            return labels[0].replace("-", "");
        }
        String last = labels[labels.length - 1];
        String second = labels[labels.length - 2];
        boolean countryWithSecondLevel = labels.length >= 3 && last.length() == 2
                && ("co".equals(second) || "com".equals(second) || "org".equals(second) || "net".equals(second)
                || "or".equals(second));
        String name = countryWithSecondLevel ? labels[labels.length - 3] : second;
        return name.replace("-", "");
    }

    /**
     * Whether a word names a public body by the same cues a host name does: it starts with {@code bundes} (but not
     * {@code bundesverband}), holds {@code ministerium}, {@code bundesamt} or {@code landesamt}, or ends in a long
     * {@code register}. Case, hyphens and umlauts do not matter. A search plan reads a suggested query with it.
     */
    public static boolean namesPublicBody(String word) {
        String name = transliterated((word == null ? "" : word.trim()).toLowerCase(Locale.ROOT)).replace("-", "");
        return !name.isEmpty() && publicBodyPart(name) != null;
    }

    private static String publicBodyPart(String name) {
        if (name.startsWith("bundes") && !name.startsWith("bundesverband")) {
            return "bundes";
        }
        for (String part : new String[]{"ministerium", "bundesamt", "landesamt"}) {
            if (name.contains(part)) {
                return part;
            }
        }
        if (name.endsWith("register") && name.length() >= "register".length() + 4) {
            return "register";
        }
        return null;
    }

    /** The lower-case parts of the address path; empty for a host or an address without a path. */
    static List<String> pathParts(String address) {
        String rest = (address == null ? "" : address.trim()).replaceFirst("^[a-zA-Z][a-zA-Z0-9+.-]*://", "");
        int slash = rest.indexOf('/');
        if (slash < 0) {
            return Collections.emptyList();
        }
        String path = rest.substring(slash);
        int cut = path.length();
        for (char stop : new char[]{'?', '#'}) {
            int at = path.indexOf(stop);
            if (at >= 0 && at < cut) {
                cut = at;
            }
        }
        List<String> parts = new ArrayList<String>();
        for (String part : path.substring(0, cut).toLowerCase(Locale.ROOT).split("/")) {
            if (!part.isEmpty()) {
                parts.add(part);
            }
        }
        return parts;
    }

    private static String subjectWordIn(String name, Collection<String> subjectWords) {
        if (subjectWords == null) {
            return null;
        }
        for (String word : subjectWords) {
            String w = word == null ? "" : word.trim().toLowerCase(Locale.ROOT);
            if (w.isEmpty()) {
                continue;
            }
            if (name.contains(w) || name.contains(transliterated(w)) || name.contains(stripped(w))) {
                return w;
            }
        }
        return null;
    }

    /** How a host writes an umlaut: "förderung" as "foerderung". */
    static String transliterated(String word) {
        return word.replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
    }

    private static String stripped(String word) {
        return word.replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("ß", "ss");
    }
}
