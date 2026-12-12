package com.aresstack.askai.browser.playwright;

import java.security.cert.CertPathBuilderException;
import java.security.cert.CertificateException;
import java.util.regex.Pattern;

/**
 * A source that fails because its certificate cannot be checked says so in one readable German line, in the failure
 * reason of the read and in the log, instead of a raw PKIX or browser error text (package D, 11 Dec 2026).
 *
 * <p>Two places check certificates: Java, for documents the PDF reader fetches over the host's network path, and the
 * browser, for pages. A failure to build a path to a trusted root usually means the trust store does not know the
 * issuer: for Java a root newer than the Java runtime (Java 21.0.1 lacks the Telekom Security TLS RSA Root 2023 that
 * German federal sites use; a current Java 21 has it). Nothing here follows addresses out of a certificate or
 * relaxes a check; it only names the failure.</p>
 */
final class CertificateFailures {

    /** Java could not build a path from the server's certificate to a root it trusts. */
    static final String JAVA_UNKNOWN_ISSUER =
            "Zertifikat der Website nicht prüfbar, die Java-Version kennt den Aussteller nicht";

    /** The browser could not build a path from the server's certificate to a root it trusts. */
    static final String BROWSER_UNKNOWN_ISSUER =
            "Zertifikat der Website nicht prüfbar, der Browser kennt den Aussteller nicht";

    /**
     * Navigation error codes for a certificate whose issuer the browser does not trust: Chromium's, and the NSS
     * names Firefox (Camoufox, over WebDriver BiDi) puts into its error text. Other certificate errors (expired, wrong
     * name) keep their own text.
     */
    private static final String[] BROWSER_UNKNOWN_ISSUER_CODES = {
            "net::ERR_CERT_AUTHORITY_INVALID",
            "SEC_ERROR_UNKNOWN_ISSUER",
            "SEC_ERROR_UNTRUSTED_ISSUER",
            "MOZILLA_PKIX_ERROR_SELF_SIGNED_CERT"};

    /** An absolute address in an error line: scheme, "://", everything up to a space or a quote. */
    private static final Pattern ADDRESS = Pattern.compile("[A-Za-z][A-Za-z0-9+.-]*://[^\\s\"']*");

    /** Playwright's prefix for the browser's own text after a WebDriver BiDi protocol error. */
    private static final String BIDI_DETAIL = "Message:";

    /** How far down the cause chain to look; a cycle cannot hold the check up. */
    private static final int MAX_CAUSES = 12;

    private CertificateFailures() {
    }

    /**
     * True when a Java connection failed because no path to a trusted root could be built, and no trust store that
     * was asked refused the certificate for another reason: the host's trust manager over several stores keeps each
     * store's refusal as suppressed, and a store that knows the issuer but finds the certificate expired or too weak
     * names the real fault, which a newer Java would not cure.
     */
    static boolean javaUnknownIssuer(Throwable failure) {
        if (otherFault(failure) != null) {
            return false;
        }
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
            if (isNoPath(cause)) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    /**
     * The text of a trust store that knows the issuer and refused the certificate for another reason (expired, weak
     * algorithm), kept as suppressed behind a later store that only lacks the root; {@code null} when there is none.
     * The thrown failure itself names the missing path, so without this the reason would hide the real fault.
     */
    static String otherFaultMessage(Throwable failure) {
        Throwable other = otherFault(failure);
        return other == null ? null : String.valueOf(other.getMessage());
    }

    private static Throwable otherFault(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
            for (Throwable other : cause.getSuppressed()) {
                if (other instanceof CertificateException && !namesNoPath(other)) {
                    return other;
                }
            }
            cause = cause.getCause();
        }
        return null;
    }

    private static boolean namesNoPath(Throwable failure) {
        Throwable cause = failure;
        for (int depth = 0; cause != null && depth < MAX_CAUSES; depth++) {
            if (isNoPath(cause)) {
                return true;
            }
            cause = cause.getCause();
        }
        return false;
    }

    private static boolean isNoPath(Throwable failure) {
        if (failure instanceof CertPathBuilderException) {
            return true;
        }
        String message = failure.getMessage();
        return message != null && message.contains("unable to find valid certification path");
    }

    /** The German line for a Java connection, with the running Java version (the thing to update). */
    static String javaUnknownIssuerLine() {
        return JAVA_UNKNOWN_ISSUER + " (Java " + System.getProperty("java.version") + ")";
    }

    /**
     * The German line for a browser failure whose error names an unknown-issuer code, with the browser's line that
     * holds the code in parentheses; {@code null} for every other failure.
     *
     * <p>{@code message} is Playwright's whole failure text. Chromium names the code in its first line
     * ({@code net::ERR_CERT_AUTHORITY_INVALID at <address>}); Firefox over WebDriver BiDi puts a generic first line
     * ({@code Protocol error (browsingContext.navigate): unknown error}) and the NSS name in the {@code Message:}
     * line right after it. Nothing further down (stack, call log) is read: it repeats addresses, not errors.</p>
     */
    static String browserUnknownIssuerLine(String message) {
        if (message == null) {
            return null;
        }
        String text = message;
        // Playwright for Java wraps driver errors as "Error {\n  message='...": the error starts after it.
        int wrapped = text.startsWith("Error {") ? text.indexOf("message='") : -1;
        if (wrapped > 0) {
            text = text.substring(wrapped + "message='".length());
        }
        String[] lines = text.split("\n", 3);
        String first = lines[0].trim();
        if (namesUnknownIssuer(first)) {
            return BROWSER_UNKNOWN_ISSUER + " (" + first + ")";
        }
        if (lines.length > 1 && lines[1].trim().startsWith(BIDI_DETAIL)) {
            String detail = lines[1].trim().substring(BIDI_DETAIL.length()).trim();
            if (namesUnknownIssuer(detail)) {
                return BROWSER_UNKNOWN_ISSUER + " (" + detail + ")";
            }
        }
        return null;
    }

    private static boolean namesUnknownIssuer(String errorLine) {
        String error = withoutTarget(errorLine);
        for (String code : BROWSER_UNKNOWN_ISSUER_CODES) {
            if (error.contains(code)) {
                return true;
            }
        }
        return false;
    }

    /**
     * The line without its addresses: Playwright names the target after {@code " at "} or in quotes ({@code
     * Navigation to "<address>" is interrupted ...}), and a code that only stands in an address (a search for it, say)
     * is not the browser's error. An address runs from its scheme to the next space or quote.
     */
    private static String withoutTarget(String line) {
        return ADDRESS.matcher(line).replaceAll("");
    }
}
