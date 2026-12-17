package com.aresstack.askai.net;

import org.junit.Test;

import javax.net.ssl.X509TrustManager;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collections;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.fail;

/**
 * The trust manager over several stores accepts a chain when one store does; when all refuse, the refusal names
 * every store's reason, so a store that knows the issuer and refuses for another reason stays visible behind a store
 * that only lacks the root.
 */
public class CompositeTrustManagerTest {

    private static final X509Certificate[] CHAIN = new X509Certificate[0];

    @Test
    public void everyStoresRefusalStaysInTheFailure() {
        CertificateException expired = new CertificateException("PKIX path validation failed: validity check failed");
        CertificateException unknown = new CertificateException("PKIX path building failed: unable to find valid "
                + "certification path to requested target");
        SystemTrustSslSocketFactory.CompositeX509TrustManager trust =
                new SystemTrustSslSocketFactory.CompositeX509TrustManager(Arrays.asList(refusing(expired),
                        refusing(unknown)));
        try {
            trust.checkServerTrusted(CHAIN, "RSA");
            fail("both stores refused");
        } catch (CertificateException refused) {
            assertSame("the last store's refusal is thrown, as before", unknown, refused);
            assertEquals(1, refused.getSuppressed().length);
            assertSame("the first store's reason is kept", expired, refused.getSuppressed()[0]);
        }
    }

    @Test
    public void oneStoreThatAcceptsIsEnough() throws CertificateException {
        new SystemTrustSslSocketFactory.CompositeX509TrustManager(Arrays.asList(
                refusing(new CertificateException("unknown")), accepting())).checkServerTrusted(CHAIN, "RSA");
    }

    @Test
    public void aStoreThatRefusesTwiceWithTheSameFailureIsNotSuppressedByItself() {
        CertificateException same = new CertificateException("unknown");
        try {
            new SystemTrustSslSocketFactory.CompositeX509TrustManager(Arrays.asList(refusing(same), refusing(same)))
                    .checkServerTrusted(CHAIN, "RSA");
            fail("both stores refused");
        } catch (CertificateException refused) {
            assertSame(same, refused);
            assertEquals(0, refused.getSuppressed().length);
        }
    }

    @Test
    public void noStoreAtAllRefusesWithItsOwnText() {
        try {
            new SystemTrustSslSocketFactory.CompositeX509TrustManager(
                    Collections.<X509TrustManager>emptyList()).checkServerTrusted(CHAIN, "RSA");
            fail("no store accepted");
        } catch (CertificateException refused) {
            assertEquals("No trust manager accepted the server certificate chain.", refused.getMessage());
        }
    }

    private static X509TrustManager refusing(final CertificateException refusal) {
        return new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw refusal;
            }

            public void checkServerTrusted(X509Certificate[] chain, String authType) throws CertificateException {
                throw refusal;
            }

            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
    }

    private static X509TrustManager accepting() {
        return new X509TrustManager() {
            public void checkClientTrusted(X509Certificate[] chain, String authType) {
            }

            public void checkServerTrusted(X509Certificate[] chain, String authType) {
            }

            public X509Certificate[] getAcceptedIssuers() {
                return new X509Certificate[0];
            }
        };
    }
}
