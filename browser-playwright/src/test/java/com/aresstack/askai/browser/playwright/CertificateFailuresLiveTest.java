package com.aresstack.askai.browser.playwright;

import com.aresstack.askai.browser.BrowserException;
import com.aresstack.askai.browser.BrowserLimits;
import com.aresstack.askai.browser.BrowserSession;
import com.aresstack.askai.browser.search.LegacyBrowserSearchDefaults;
import org.junit.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;
import static org.junit.Assume.assumeTrue;

/**
 * The real browser opens a page whose certificate no trust store knows: the read fails with the German line, not
 * with the browser's raw error code alone.
 */
public class CertificateFailuresLiveTest {

    @Test
    public void aPageWhoseIssuerTheBrowserDoesNotKnowFailsWithTheGermanLine() throws Exception {
        String channel = System.getenv().getOrDefault("ASKAI_TEST_BROWSER_CHANNEL", "chrome");
        PlaywrightReadiness readiness = new PlaywrightCapabilityProbe().probe(channel);
        assumeTrue("SKIPPED (environment-gated live test): " + readiness.render(), readiness.isReady());

        try (SelfSignedHttpsServer server = new SelfSignedHttpsServer("text/html; charset=utf-8",
                "<!doctype html><title>t</title><p>Self-signed page.</p>".getBytes(StandardCharsets.UTF_8))) {
            BrowserSession session = PlaywrightSessionFactory.create(channel, true, true,
                    server.base() + "/find?q={query}", BrowserLimits.defaults(), LegacyBrowserSearchDefaults.create());
            try {
                session.open(server.base() + "/page.html");
                fail("the browser opened a page whose certificate no trust store knows");
            } catch (BrowserException refused) {
                String message = String.valueOf(refused.getMessage());
                assertTrue(message, message.contains(CertificateFailures.BROWSER_UNKNOWN_ISSUER));
                assertTrue("one line: " + message, !message.contains("\n"));
            } finally {
                session.close();
            }
        }
    }
}
