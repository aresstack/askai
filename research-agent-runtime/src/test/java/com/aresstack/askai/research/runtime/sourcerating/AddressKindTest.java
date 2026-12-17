package com.aresstack.askai.research.runtime.sourcerating;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** What the address of a hit alone says about the kind of its source. */
public class AddressKindTest {

    private static final AddressKind RULES = new AddressKind(KnownDomains.none());
    private static final List<String> SUBJECT = Collections.singletonList("balkonkraftwerk");

    private static void assertGuess(int tier, AddressKind.Reason reason, AddressKind.Guess guess) {
        assertEquals(guess.toString(), tier, guess.getTier());
        assertEquals(guess.toString(), reason, guess.getReason());
    }

    @Test
    public void aListedHostGetsTheTierOfItsListedKind() {
        AddressKind shipped = AddressKind.shipped();
        assertGuess(1, AddressKind.Reason.LISTED, shipped.of("https://www.dguv.de/de/praevention/index.jsp"));
        assertGuess(1, AddressKind.Reason.LISTED, shipped.of("https://www.gesetze-im-internet.de/eeg_2014/"));
        assertGuess(2, AddressKind.Reason.LISTED, shipped.of("https://www.heise.de/news/x.html"));
        assertGuess(3, AddressKind.Reason.LISTED, shipped.of("https://de.wikipedia.org/wiki/Stecker-Solargerät"));
        assertSame(shipped, AddressKind.shipped());
    }

    @Test
    public void theListWinsOverTheAddressRules() {
        // a listed reference work keeps its tier although its path looks like a blog
        assertGuess(3, AddressKind.Reason.LISTED, AddressKind.shipped().of("https://de.wikipedia.org/blog/x"));
    }

    @Test
    public void publicDomainsAreFirst() {
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.energy.gov/eere/solar"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.hse.gov.uk/electricity/"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.gov.uk/guidance/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.economie.gouv.fr/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.oesterreich.gv.at/themen"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.ox.ac.uk/research"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.mit.edu/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.bafa.bund.de/DE/x.html"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://energy.ec.europa.eu/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("https://www.bfe.admin.ch/x"));
    }

    @Test
    public void aHostNamedAsAPublicBodyIsFirst() {
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME,
                RULES.of("https://www.bundesnetzagentur.de/DE/Vportal/Energie/x.html"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.bundesregierung.de/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.sozialministerium.at/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.landesamt-fuer-x.de/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME,
                RULES.of("https://www.marktstammdatenregister.de/MaStRHilfe/files/x.pdf"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.handelsregister.de/"));
    }

    @Test
    public void aPublicBodyNameOnADomainAnyoneCanBuyIsNoPublicBody() {
        // round 6S: a private portal named like a federal office, on .com
        assertGuess(2, AddressKind.Reason.NONE,
                RULES.of("https://www.bundesstelle-verbraucherschutz.com/ratgeber/balkonkraftwerk/"));
        assertTrue(!RULES.of("https://www.bundesstelle-verbraucherschutz.com/x").isPrimary());
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://bundesamt-fuer-solar.net/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.landesamt-energie.info/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.bundesstelle-verbraucherschutz.org/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://umweltministerium.shop/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.solarregister.online/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://bundesnetz.io/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.bundes-solar.co.uk/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://bundesamt.com.au/x"));
        // the other rules still apply to such a host
        assertGuess(3, AddressKind.Reason.SUBJECT_IN_NAME,
                RULES.of("https://www.bundes-balkonkraftwerk.com/x", SUBJECT));
        assertGuess(3, AddressKind.Reason.SHOP_ADDRESS, RULES.of("https://www.bundesstelle-x.com/shop/set"));
    }

    @Test
    public void aPublicBodyNameOnACountryDomainOrIntStaysFirst() {
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.bundesnetzagentur.de/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.sozialministerium.at/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.bundesamt-x.ch/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.bundesministerium-x.eu/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.bundesamt-x.int/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://landesamt-x.or.at/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://bundesministerium.xn--p1ai/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("www.bundesnetzagentur.de › DE › Vportal"));
        // a regional ending a state administration uses for itself is read like a country code
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.schulministerium.nrw/x"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.landesamt-x.bayern/x"));
        // a non-Latin ending, in Unicode or punycode, is read like a country code (they are not told apart)
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://bundesamt.\u043e\u043d\u043b\u0430\u0439\u043d/x"));
        // text glued to the host is not read as part of it
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("www.bundesnetzagentur.de\u203aDE\u203aVportal"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME,
                RULES.of("www.bundesnetzagentur.de\u203aSharedDocs\u203aLeitfaden.pdf"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("bundesnetzagentur.de,"));
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("landesamt-x.or.at,"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("www.bmf.gv.at,"));
        assertGuess(1, AddressKind.Reason.PUBLIC_DOMAIN, RULES.of("www.hse.gov.uk\u203ax"));
    }

    @Test
    public void aConsumerAdviceNameOnADomainAnyoneCanBuyIsNoConsumerAdviceCentre() {
        // round 5 and 6S read it: a consumer advice name on .org
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.verbraucherzentrale-finanzen.org/"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://verbraucherzentrale-x.com/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://vzbv.shop/x"));
        assertGuess(1, AddressKind.Reason.CONSUMER_ADVICE, RULES.of("https://www.verbraucherzentrale.nrw/x"));
        assertGuess(1, AddressKind.Reason.CONSUMER_ADVICE,
                RULES.of("https://verbraucherzentrale-energieberatung.de/neue-norm/"));
    }

    @Test
    public void theHostEndsAtTheFirstCharacterAHostCannotHold() {
        assertEquals("bundesnetzagentur.de", AddressKind.hostPart("bundesnetzagentur.de\u203ade\u203avportal"));
        assertEquals("bmf.gv.at", AddressKind.hostPart("bmf.gv.at,"));
        assertEquals("x.de", AddressKind.hostPart("x.de.\u00a0y"));
        assertEquals("", AddressKind.hostPart("[2001"));
        assertEquals("b\u00fcndes-amt_x.de", AddressKind.hostPart("b\u00fcndes-amt_x.de"));
    }

    @Test
    public void aListedHostOnACommercialDomainKeepsItsListedKind() {
        AddressKind.Guess guess = AddressKind.shipped().of("https://link.springer.com/article/x");
        assertEquals(guess.toString(), AddressKind.Reason.LISTED, guess.getReason());
        assertTrue(guess.isPrimary());
        // a public body on a domain anyone can buy counts only through the list, and then fully
        AddressKind listed = new AddressKind(KnownDomains.parse("{\"domains\":[{\"domain\":\"bundesamt-x.com\","
                + "\"quellenart\":\"BEHOERDE_UNFALLVERSICHERUNG\",\"rechtsraum\":\"DE\"}]}"));
        assertGuess(1, AddressKind.Reason.LISTED, listed.of("https://www.bundesamt-x.com/x"));
        assertTrue(listed.of("https://www.bundesamt-x.com/x").isPrimary());
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.bundesamt-x.com/x"));
    }

    @Test
    public void onlyDomainsAnyoneCanBuyForABusinessAreCommercial() {
        assertTrue(AddressKind.commercialDomain("www.x.com".split("\\.")));
        assertTrue(AddressKind.commercialDomain("x.net".split("\\.")));
        assertTrue(AddressKind.commercialDomain("x.info".split("\\.")));
        assertTrue(AddressKind.commercialDomain("x.shop".split("\\.")));
        assertTrue(AddressKind.commercialDomain("x.io".split("\\.")));
        assertTrue(AddressKind.commercialDomain("x.co.uk".split("\\.")));
        assertTrue(AddressKind.commercialDomain("x.com.au".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("www.x.de".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("x.at".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("x.eu".split("\\.")));
        assertTrue(AddressKind.commercialDomain("x.org".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("x.int".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("x.xn--p1ai".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("x.de\u203ade\u203avportal".split("\\.")));
        assertTrue(!AddressKind.commercialDomain(new String[0]));
        assertTrue(AddressKind.commercialDomain(new String[]{"X", "COM"}));
        assertTrue(!AddressKind.commercialDomain("x.nrw".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("x.wien".split("\\.")));
        assertTrue(AddressKind.commercialDomain("x.berlin-shop".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("x.or.at".split("\\.")));
        assertTrue(!AddressKind.commercialDomain("localhost".split("\\.")));
    }

    @Test
    public void aTradeAssociationOrAShortRegisterNameIsNoPublicBody() {
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.bundesverband-solar.de/x"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.register.de/x"));
    }

    @Test
    public void aConsumerAdviceCentreIsFirst() {
        assertGuess(1, AddressKind.Reason.CONSUMER_ADVICE, RULES.of("https://www.verbraucherzentrale.de/x"));
        assertGuess(1, AddressKind.Reason.CONSUMER_ADVICE,
                RULES.of("https://www.verbraucherzentrale-energieberatung.de/x"));
        assertGuess(1, AddressKind.Reason.CONSUMER_ADVICE, RULES.of("https://www.vzbv.de/x"));
    }

    @Test
    public void shopAndBlogAddressesAreLast() {
        assertGuess(3, AddressKind.Reason.SHOP_ADDRESS, RULES.of("https://www.solarhandel.de/products/set-800"));
        assertGuess(3, AddressKind.Reason.SHOP_ADDRESS, RULES.of("https://www.x-energie.de/shop/wechselrichter"));
        assertGuess(3, AddressKind.Reason.SHOP_ADDRESS, RULES.of("https://www.x-energie.de/collections/alle"));
        assertGuess(3, AddressKind.Reason.SHOP_ADDRESS, RULES.of("https://www.x-energie.de/pages/anmeldung"));
        assertGuess(3, AddressKind.Reason.BLOG_ADDRESS, RULES.of("https://www.x-energie.de/blog/anmeldung"));
        assertGuess(3, AddressKind.Reason.BLOG_ADDRESS, RULES.of("https://www.x-energie.de/de/blogs/news/x"));
        assertGuess(3, AddressKind.Reason.BLOG_ADDRESS, RULES.of("https://solaranlage.blog/montage/"));
    }

    @Test
    public void aPagesPartDeeperInThePathIsNoShop() {
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.zeitung.de/wirtschaft/pages/x"));
    }

    @Test
    public void aPublicBodyKeepsTierOneWhateverItsPath() {
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("https://www.bundesnetzagentur.de/shop/x"));
        assertGuess(1, AddressKind.Reason.CONSUMER_ADVICE, RULES.of("https://www.verbraucherzentrale.de/blog/x"));
    }

    @Test
    public void aSiteNamedAfterTheSubjectIsLast() {
        assertGuess(3, AddressKind.Reason.SUBJECT_IN_NAME,
                RULES.of("https://www.balkonkraftwerk-ratgeber.de/anmeldung", SUBJECT));
        assertGuess(3, AddressKind.Reason.SUBJECT_IN_NAME,
                RULES.of("https://www.foerderung-finder.de/x", Collections.singletonList("förderung")));
        assertGuess(3, AddressKind.Reason.SUBJECT_IN_NAME,
                RULES.of("https://www.forderung24.de/x", Collections.singletonList("förderung")));
        // without subject words, or when the word is only in the path, the site stays neutral
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.balkonkraftwerk-ratgeber.de/anmeldung"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.zeitung.de/balkonkraftwerk-anmelden", SUBJECT));
    }

    @Test
    public void aPublicBodyNamedAfterTheSubjectStaysFirst() {
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME,
                RULES.of("https://www.marktstammdatenregister.de/x", Collections.singletonList("marktstammdaten")));
    }

    @Test
    public void everyOtherAddressIsNeutral() {
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("https://www.adac.de/rund-ums-haus/x/"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of("www.test.de"));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of(""));
        assertGuess(2, AddressKind.Reason.NONE, RULES.of(null));
    }

    @Test
    public void aPrimaryAddressIsAListedLawAuthorityOrScienceHostAPublicDomainOrAPublicBodyName() {
        AddressKind shipped = AddressKind.shipped();
        assertTrue(shipped.of("https://www.gesetze-im-internet.de/bgb/__554.html").isPrimary());
        assertTrue(shipped.of("https://www.dguv.de/de/praevention/index.jsp").isPrimary());
        assertTrue(shipped.of("https://link.springer.com/article/x").isPrimary());
        assertTrue(RULES.of("https://www.energy.gov/eere/solar").isPrimary());
        assertTrue(RULES.of("https://www.bmwk.bund.de/x").isPrimary());
        assertTrue(RULES.of("https://www.bundesnetzagentur.de/DE/x.html").isPrimary());
        assertTrue(RULES.of("https://www.bundeswirtschaftsministerium.de/x").isPrimary());
        assertTrue(RULES.of("https://www.marktstammdatenregister.de/x").isPrimary());
    }

    @Test
    public void aConsumerAdviceCentreIsTierOneButNoPrimaryAddress() {
        AddressKind.Guess guess = RULES.of("https://www.verbraucherzentrale.de/wissen/x");
        assertEquals(1, guess.getTier());
        assertTrue(!guess.isPrimary());
    }

    @Test
    public void associationsPressReferenceWorksAndPlainAddressesAreNoPrimaryAddress() {
        AddressKind shipped = AddressKind.shipped();
        assertTrue(!shipped.of("https://www.vdma.org/x").isPrimary());
        assertTrue(!shipped.of("https://www.heise.de/x").isPrimary());
        assertTrue(!shipped.of("https://de.wikipedia.org/wiki/x").isPrimary());
        assertTrue(!RULES.of("https://www.bundesverband-solar.de/x").isPrimary());
        assertTrue(!RULES.of("https://www.solarhandel.de/products/set-800").isPrimary());
        assertTrue(!RULES.of("https://www.adac.de/rund-ums-haus/x/").isPrimary());
        assertTrue(!RULES.of("").isPrimary());
    }

    @Test
    public void aQueryWordNamesAPublicBodyByTheHostCues() {
        assertTrue(AddressKind.namesPublicBody("Bundesnetzagentur"));
        assertTrue(AddressKind.namesPublicBody("Bundeswirtschaftsministerium"));
        assertTrue(AddressKind.namesPublicBody("Umweltbundesamt"));
        assertTrue(AddressKind.namesPublicBody("Landesamt"));
        assertTrue(AddressKind.namesPublicBody("Marktstammdatenregister"));
        assertTrue(AddressKind.namesPublicBody("Bundes-Netzagentur"));
        assertTrue(!AddressKind.namesPublicBody("Bundesverband"));
        assertTrue(!AddressKind.namesPublicBody("Register"));
        assertTrue(!AddressKind.namesPublicBody("Balkonkraftwerk"));
        assertTrue(!AddressKind.namesPublicBody(""));
        assertTrue(!AddressKind.namesPublicBody(null));
    }

    @Test
    public void aDisplayedDomainWithABreadcrumbIsReadAsItsHost() {
        assertGuess(1, AddressKind.Reason.PUBLIC_BODY_NAME, RULES.of("www.bundesnetzagentur.de › DE › Vportal"));
    }

    @Test
    public void pathPartsIgnoreQueryAndFragment() {
        assertEquals(Arrays.asList("x", "shop"), AddressKind.pathParts("https://a.de/x/Shop?q=1#frag"));
        assertTrue(AddressKind.pathParts("a.de").isEmpty());
        assertTrue(AddressKind.pathParts("https://a.de/").isEmpty());
    }

    @Test
    public void theRegistrableNameSkipsACountrySecondLevel() {
        assertEquals("example", AddressKind.registrableName(new String[]{"shop", "example", "co", "uk"}));
        assertEquals("verbraucherzentralebayern",
                AddressKind.registrableName(new String[]{"verbraucherzentrale-bayern", "de"}));
        assertEquals("localhost", AddressKind.registrableName(new String[]{"localhost"}));
    }

    @Test
    public void umlautsAreWrittenAsAHostWritesThem() {
        assertEquals("foerderung", AddressKind.transliterated("förderung"));
        assertEquals("strasse", AddressKind.transliterated("straße"));
    }
}
