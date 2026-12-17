package com.aresstack.askai.browser.playwright;

import com.aresstack.askai.browser.BrowserException;
import com.aresstack.askai.browser.BrowserLimits;
import com.aresstack.askai.browser.UrlSafetyPolicy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.security.cert.CertPathValidatorException;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * A source whose certificate cannot be checked fails with one German line that names the cause, for a PDF the
 * reader fetches through Java and for a page the browser opens; every other failure keeps its own text.
 */
public class CertificateFailuresTest {

    private static final String NO_PATH = "PKIX path building failed: sun.security.provider.certpath."
            + "SunCertPathBuilderException: unable to find valid certification path to requested target";

    private static final BrowserLimits LIMITS = new BrowserLimits(64 * 1024, 40_000, 100, 10_000);

    @Before
    @After
    public void plainJavaConnections() {
        PdfPageReader.useConnector(null);
    }

    @Test
    public void aPdfWhoseIssuerJavaDoesNotKnowFailsWithTheGermanLine() throws Exception {
        try (SelfSignedHttpsServer server = new SelfSignedHttpsServer("application/pdf",
                TestPdfs.withText("Report", "Wearables warn workers before a fall."))) {
            String url = server.base() + "/report.pdf";
            PdfPageReader reader = new PdfPageReader(LIMITS, UrlSafetyPolicy.allowingPrivateNetworks());
            try {
                reader.read(PlaywrightPageState.downloadedDocument(url, "about:blank"));
                fail("a certificate no trust store knows was accepted");
            } catch (BrowserException refused) {
                assertEquals("PDF " + url + ": Zertifikat der Website nicht prüfbar, die Java-Version kennt den "
                        + "Aussteller nicht (Java " + System.getProperty("java.version") + ")", refused.getMessage());
                assertFalse("one line", refused.getMessage().contains("\n"));
                assertTrue("the JDK failure stays the cause for the log",
                        refused.getCause() instanceof SSLHandshakeException);
            }
        }
    }

    @Test
    public void onlyAMissingPathToATrustedRootCountsAsAnUnknownIssuer() {
        assertTrue(CertificateFailures.javaUnknownIssuer(handshake(new CertificateException(
                "PKIX path building failed: sun.security.provider.certpath.SunCertPathBuilderException: "
                        + "unable to find valid certification path to requested target"))));
        assertTrue(CertificateFailures.javaUnknownIssuer(handshake(new CertificateException("wrapped",
                new java.security.cert.CertPathBuilderException("no path")))));

        assertFalse("an expired or revoked certificate is another failure",
                CertificateFailures.javaUnknownIssuer(handshake(new CertificateException("PKIX path validation "
                        + "failed", new CertPathValidatorException("validity check failed")))));
        assertFalse(CertificateFailures.javaUnknownIssuer(
                new SSLHandshakeException("Received fatal alert: handshake_failure")));
        assertFalse(CertificateFailures.javaUnknownIssuer(new SocketTimeoutException("Read timed out")));
        assertFalse(CertificateFailures.javaUnknownIssuer(new IOException("Connection reset")));
        assertFalse(CertificateFailures.javaUnknownIssuer(null));
    }

    @Test
    public void aCauseChainThatLoopsEndsTheCheck() {
        IOException first = new IOException("first");
        IOException second = new IOException("second", first);
        first.initCause(second);
        assertFalse(CertificateFailures.javaUnknownIssuer(first));
    }

    @Test
    public void aStoreThatKnowsTheIssuerAndRefusesForAnotherReasonIsNoUnknownIssuer() {
        // The host's trust manager over cacerts and the Windows stores throws the last store's refusal and keeps the
        // earlier ones as suppressed.
        CertificateException lastStoreLacksTheRoot = new CertificateException(NO_PATH);
        lastStoreLacksTheRoot.addSuppressed(new CertificateException("PKIX path validation failed",
                new CertPathValidatorException("validity check failed")));
        assertFalse("cacerts found the certificate expired; a newer Java would not help",
                CertificateFailures.javaUnknownIssuer(handshake(lastStoreLacksTheRoot)));

        CertificateException noStoreKnowsTheRoot = new CertificateException(NO_PATH);
        noStoreKnowsTheRoot.addSuppressed(new CertificateException(NO_PATH));
        noStoreKnowsTheRoot.addSuppressed(new CertificateException("PKIX path building failed",
                new java.security.cert.CertPathBuilderException("no path")));
        assertTrue(CertificateFailures.javaUnknownIssuer(handshake(noStoreKnowsTheRoot)));

        assertEquals("the reason names the real fault, not the missing path",
                "PKIX path validation failed", CertificateFailures.otherFaultMessage(handshake(lastStoreLacksTheRoot)));
        assertNull(CertificateFailures.otherFaultMessage(handshake(noStoreKnowsTheRoot)));
        assertNull(CertificateFailures.otherFaultMessage(new IOException("Connection reset")));
    }

    @Test
    public void aPdfThatAnotherStoreRefusedAsExpiredSaysSoAndNotUnknownIssuer() throws Exception {
        // As the host's trust manager over cacerts and the Windows stores refuses: cacerts knows the root and finds
        // the certificate expired, the last store lacks the root.
        final String expired = "PKIX path validation failed: java.security.cert.CertPathValidatorException: "
                + "validity check failed";
        X509TrustManager hostTrust = new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw new CertificateException("client certificates are not used");
            }

            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                CertificateException lastStore = new CertificateException(NO_PATH);
                lastStore.addSuppressed(new CertificateException(expired));
                throw lastStore;
            }

            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
        final SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[]{hostTrust}, null);
        try (SelfSignedHttpsServer server = new SelfSignedHttpsServer("application/pdf",
                TestPdfs.withText("Report", "Wearables warn workers before a fall."))) {
            PdfPageReader.useConnector(address -> {
                HttpsURLConnection connection = (HttpsURLConnection) new URL(address).openConnection(Proxy.NO_PROXY);
                connection.setSSLSocketFactory(context.getSocketFactory());
                return connection;
            });
            String url = server.base() + "/report.pdf";
            try {
                new PdfPageReader(LIMITS, UrlSafetyPolicy.allowingPrivateNetworks())
                        .read(PlaywrightPageState.downloadedDocument(url, "about:blank"));
                fail("every store refused the certificate");
            } catch (BrowserException refused) {
                assertEquals("PDF " + url + " could not be read: " + expired, refused.getMessage());
            }
        }
    }

    @Test
    public void browserCodesForAnUnknownIssuerGetTheGermanLine() {
        // Chromium's first line as Playwright reports it (seen in a local check against a self-signed server)
        String chromium = "page.goto: net::ERR_CERT_AUTHORITY_INVALID at https://127.0.0.1:42457/";
        assertEquals("Zertifikat der Website nicht prüfbar, der Browser kennt den Aussteller nicht (" + chromium + ")",
                CertificateFailures.browserUnknownIssuerLine(chromium));
        assertEquals(CertificateFailures.BROWSER_UNKNOWN_ISSUER
                        + " (net::ERR_CERT_AUTHORITY_INVALID at https://127.0.0.1:42457/page.html)",
                CertificateFailures.browserUnknownIssuerLine(wrapped(
                        "net::ERR_CERT_AUTHORITY_INVALID at https://127.0.0.1:42457/page.html")));

        // Camoufox over WebDriver BiDi, as Playwright for Java reported it against a self-signed server (11 Dec)
        String camoufox = wrapped("Protocol error (browsingContext.navigate): unknown error\n"
                + "Message: Error: NS_ERROR_GENERATE_FAILURE(NS_ERROR_MODULE_SECURITY, "
                + "MOZILLA_PKIX_ERROR_SELF_SIGNED_CERT) at https://127.0.0.1:40377/page.html");
        assertEquals(CertificateFailures.BROWSER_UNKNOWN_ISSUER + " (Error: NS_ERROR_GENERATE_FAILURE("
                        + "NS_ERROR_MODULE_SECURITY, MOZILLA_PKIX_ERROR_SELF_SIGNED_CERT) at "
                        + "https://127.0.0.1:40377/page.html)",
                CertificateFailures.browserUnknownIssuerLine(camoufox));
        for (String nss : new String[]{"SEC_ERROR_UNKNOWN_ISSUER", "SEC_ERROR_UNTRUSTED_ISSUER"}) {
            assertTrue(nss, CertificateFailures.browserUnknownIssuerLine(wrapped(
                    "Protocol error (browsingContext.navigate): unknown error\nMessage: Error: "
                            + "NS_ERROR_GENERATE_FAILURE(NS_ERROR_MODULE_SECURITY, " + nss + ") at https://example.org/"))
                    .startsWith(CertificateFailures.BROWSER_UNKNOWN_ISSUER));
        }

        assertNull("an expired certificate keeps its own text",
                CertificateFailures.browserUnknownIssuerLine("net::ERR_CERT_DATE_INVALID at https://example.org/"));
        assertNull(CertificateFailures.browserUnknownIssuerLine(wrapped(
                "Protocol error (browsingContext.navigate): unknown error\nMessage: Error: "
                        + "NS_ERROR_GENERATE_FAILURE(NS_ERROR_MODULE_SECURITY, SSL_ERROR_BAD_CERT_DOMAIN) at "
                        + "https://example.org/")));
        assertNull(CertificateFailures.browserUnknownIssuerLine("net::ERR_NAME_NOT_RESOLVED at https://example.org/"));
        assertNull(CertificateFailures.browserUnknownIssuerLine(null));
    }

    @Test
    public void aCodeThatOnlyStandsInTheAddressIsNoCertificateFailure() {
        assertNull("a search for the code that timed out", CertificateFailures.browserUnknownIssuerLine(
                "net::ERR_TIMED_OUT at https://search.example/?q=SEC_ERROR_UNKNOWN_ISSUER"));
        assertNull(CertificateFailures.browserUnknownIssuerLine(wrapped(
                "Protocol error (browsingContext.navigate): unknown error\nMessage: Error: NS_ERROR_NET_TIMEOUT at "
                        + "https://wiki.example/net::ERR_CERT_AUTHORITY_INVALID")));
        assertNull("an address in quotes", CertificateFailures.browserUnknownIssuerLine(wrapped(
                "Navigation to \"https://search.example/html/?q=SEC_ERROR_UNKNOWN_ISSUER+firefox\" is interrupted by "
                        + "another navigation to \"https://search.example/?q=net::ERR_CERT_AUTHORITY_INVALID\"")));
        assertNull("the call log repeats the address, it is not read", CertificateFailures.browserUnknownIssuerLine(
                wrapped("Timeout 30000ms exceeded.") + "\nCall log:\n  - navigating to "
                        + "\"https://wiki.example/SEC_ERROR_UNKNOWN_ISSUER\", waiting until \"domcontentloaded\""));
    }

    @Test
    public void theDriverReportsTheGermanLineForCamoufoxAndKeepsEveryOtherFirstLine() {
        String camoufox = wrapped("Protocol error (browsingContext.navigate): unknown error\n"
                + "Message: Error: NS_ERROR_GENERATE_FAILURE(NS_ERROR_MODULE_SECURITY, "
                + "SEC_ERROR_UNKNOWN_ISSUER) at https://example.org/page.html");
        assertEquals("Navigation failed: " + CertificateFailures.BROWSER_UNKNOWN_ISSUER + " (Error: "
                        + "NS_ERROR_GENERATE_FAILURE(NS_ERROR_MODULE_SECURITY, SEC_ERROR_UNKNOWN_ISSUER) at "
                        + "https://example.org/page.html)",
                Playwright4jDriver.failureReason("Navigation failed", camoufox));
        assertEquals("Navigation failed: net::ERR_NAME_NOT_RESOLVED at https://example.org/",
                Playwright4jDriver.failureReason("Navigation failed",
                        wrapped("net::ERR_NAME_NOT_RESOLVED at https://example.org/")));
        assertEquals("Navigation failed: Protocol error (browsingContext.navigate): unknown error",
                Playwright4jDriver.failureReason("Navigation failed", wrapped(
                        "Protocol error (browsingContext.navigate): unknown error\nMessage: Error: "
                                + "NS_ERROR_NET_TIMEOUT at https://example.org/")));
    }

    /** How Playwright for Java wraps a driver error. */
    private static String wrapped(String error) {
        return "Error {\n  message='" + error + "\n  name='Error\n  stack='Error: " + error + "\n    at x\n}";
    }

    /** The way JSSE reports a trust manager's refusal: a handshake failure caused by it. */
    private static SSLHandshakeException handshake(CertificateException refusal) {
        SSLHandshakeException failure = new SSLHandshakeException(refusal.getMessage());
        failure.initCause(refusal);
        return failure;
    }
}
