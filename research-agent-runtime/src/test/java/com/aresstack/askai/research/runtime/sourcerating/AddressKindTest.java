package com.aresstack.askai.research.runtime.sourcerating;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/** Package C: what the address of a hit alone says about the kind of its source. */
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
