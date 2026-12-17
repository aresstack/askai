package com.aresstack.askai.research.runtime.sourcerating;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BuyableDomainTest {

    /** Generic endings, brand country codes and commercial second levels under a country code anyone can buy. */
    @Test
    public void genericEndingsBrandCountryCodesAndCommercialSecondLevelsAreBuyable() {
        for (String host : new String[]{"bundesstelle-verbraucherschutz.com", "www.x.com", "x.net",
                "verbraucherzentrale-finanzen.org", "x.info", "x.shop", "x.io", "x.co", "x.ai", "amt.tv",
                "x.co.uk", "x.com.au", "x.net.br", "a.b.co.uk", "X.COM", "bundesamt.onion"}) {
            assertTrue(host, BuyableDomain.isBuyable(host));
        }
    }

    /**
     * Not buyable: country domains and public second levels under them, the public and treaty endings, regional
     * endings of administrations, reserved and special-use names, non-Latin endings, hosts without an ending.
     */
    @Test
    public void countryPublicRegionalReservedAndNonLatinEndingsAreNot() {
        for (String host : new String[]{"bundesnetzagentur.de", "bmf.gv.at", "www.hse.gov.uk", "gov.uk",
                "energy.gov", "mit.edu", "army.mil", "who.int", "eur-lex.europa.eu", "bund.de", "admin.ch",
                "land.nrw", "verbraucherzentrale.nrw", "stadt.wien", "amt.example", "x.test", "x.invalid",
                "localhost", "x.localhost", "drucker.local", "in-addr.arpa", "xn--80ak6aa92e.xn--p1ai",
                "пример.рф", "intranet", "", "x.ac.uk", "gov.co", "minenergia.gov.co", "www.gov.me", "gov.ai",
                "192.168.1.1", "10.0.0.5", "193.0.0.10", "8.8.8.8"}) {
            assertFalse(host, BuyableDomain.isBuyable(host));
        }
        assertFalse(BuyableDomain.isBuyable((String) null));
    }

    /** An address counts by its host: scheme, {@code www.}, port, path and glued breadcrumbs do not matter. */
    @Test
    public void anAddressCountsByItsHost() {
        assertTrue(BuyableDomain.isBuyable("https://www.bundesstelle-verbraucherschutz.com/balkonkraftwerk/"));
        assertTrue(BuyableDomain.isBuyable("http://x.org:8080/a?b#c"));
        assertFalse(BuyableDomain.isBuyable("https://www.bundesnetzagentur.de/DE/Home/home.html"));
        assertFalse(BuyableDomain.isBuyable("https://bundesnetzagentur.de\u203ade\u203avportal"));
        assertTrue(BuyableDomain.isBuyable("x.com,"));
        assertFalse(BuyableDomain.isBuyable("https://192.168.1.1/verordnung.pdf"));
        assertFalse(BuyableDomain.isBuyable("http://10.0.0.5:8080/x"));
        assertEquals("bundesnetzagentur.de", BuyableDomain.hostPart("bundesnetzagentur.de\u203ade\u203avportal"));
        assertEquals("bmf.gv.at", BuyableDomain.hostPart("bmf.gv.at,"));
        assertEquals("x.de", BuyableDomain.hostPart("x.de.\u00a0y"));
        assertEquals("", BuyableDomain.hostPart("[2001"));
        assertEquals("", BuyableDomain.hostPart(null));
    }
}
