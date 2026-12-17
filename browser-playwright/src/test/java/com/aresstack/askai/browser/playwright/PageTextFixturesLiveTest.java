package com.aresstack.askai.browser.playwright;

import com.aresstack.askai.browser.BrowserLimits;
import com.aresstack.askai.browser.BrowserSession;
import com.aresstack.askai.browser.search.LegacyBrowserSearchDefaults;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * The page text rules of {@link PageTextCapture} in a REAL browser, on short pages written for this test
 * ({@code src/test/resources/page-text/*.html}, no third-party text). Environment-gated like the other live tests:
 * Chrome by default, {@code ASKAI_TEST_BROWSER_CHANNEL=camoufox} reads through the research add-on as the app does.
 * Each fixture carries its expectation as JSON in {@code <script id="expect">}: texts that must stand in the capture
 * ({@code contains}, a fold-out answer right under its question), texts that must not ({@code absent}: navigation,
 * link lists, consent, a hidden form), texts that must stand exactly once ({@code once}: no duplicate of what is
 * already visible) and {@code equalsInnerText} (a page without fold-outs or chrome reads exactly as before).
 */
public class PageTextFixturesLiveTest {

    static final String[] FIXTURES = {"01-details", "02-aria-accordion", "03-collapse-classes", "04-tabs",
            "05-sibling-answer", "06-mega-menu", "07-hidden-duplicate", "08-consent-layer", "09-link-lists",
            "10-plain-article", "11-page-footer", "12-hidden-form-and-dialog", "13-read-more",
            "14-heading-class-accordion", "15-widget-accordion", "16-faq-data", "17-faq-data-visible",
            "18-popup-dialog", "19-wizard-step", "20-fixed-page-wrapper", "21-line-breaks",
            "22-button-accordion-in-fold", "23-result-variants", "24-faq-data-html-visible", "25-card-links",
            "26-icon-sprite", "27-responsive-copy", "28-inline-hosts", "29-section-header-footer",
            "30-tab-list-links", "31-tables-with-folds", "32-details-in-list", "33-question-before-nested-answer",
            "34-faq-data-at-question", "35-list-names-and-unseen", "36-faq-data-order-and-names",
            "37-names-that-are-no-names", "38-panel-repeats-its-question"};

    private static final Pattern EXPECT = Pattern.compile(
            "<script type=\"application/json\" id=\"expect\">(.*?)</script>", Pattern.DOTALL);

    @Test
    public void everyFixtureReadsAsExpected() throws Exception {
        String channel = System.getenv().getOrDefault("ASKAI_TEST_BROWSER_CHANNEL", "chrome");
        PlaywrightReadiness readiness = new PlaywrightCapabilityProbe().probe(channel);
        assumeTrue("SKIPPED (environment-gated live test): " + readiness.render(), readiness.isReady());

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        for (String fixture : FIXTURES) {
            final byte[] body = resource("page-text/" + fixture + ".html").getBytes(StandardCharsets.UTF_8);
            server.createContext("/" + fixture, exchange -> {
                exchange.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            });
        }
        server.start();
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        List<String> failures = new ArrayList<String>();
        try {
            BrowserSession session = PlaywrightSessionFactory.create(channel, true, true,
                    base + "/find?q={query}", BrowserLimits.defaults(), LegacyBrowserSearchDefaults.create());
            try {
                for (String fixture : FIXTURES) {
                    JsonObject expect = expectation(resource("page-text/" + fixture + ".html"));
                    String text = session.open(base + "/" + fixture).getText();
                    for (String wanted : strings(expect, "contains")) {
                        if (!text.contains(wanted)) {
                            failures.add(fixture + ": missing " + quoted(wanted) + " in " + quoted(text));
                        }
                    }
                    for (String unwanted : strings(expect, "absent")) {
                        if (text.contains(unwanted)) {
                            failures.add(fixture + ": must not read " + quoted(unwanted));
                        }
                    }
                    for (String single : strings(expect, "once")) {
                        int count = text.split(Pattern.quote(single), -1).length - 1;
                        if (count != 1) {
                            failures.add(fixture + ": " + count + " times " + quoted(single));
                        }
                    }
                    if (expect.has("equalsInnerText") && expect.get("equalsInnerText").getAsBoolean()) {
                        System.setProperty(PageTextCapture.SWITCH_PROPERTY, "false");
                        try {
                            String plain = session.open(base + "/" + fixture).getText();
                            if (!plain.equals(text)) {
                                failures.add(fixture + ": differs from innerText " + quoted(plain) + " vs "
                                        + quoted(text));
                            }
                        } finally {
                            System.clearProperty(PageTextCapture.SWITCH_PROPERTY);
                        }
                    }
                }
            } finally {
                session.close();
            }
        } finally {
            server.stop(0);
        }
        assertTrue(String.join("\n", failures), failures.isEmpty());
    }

    static JsonObject expectation(String html) {
        Matcher matcher = EXPECT.matcher(html);
        assertTrue("fixture without expectation", matcher.find());
        return JsonParser.parseString(matcher.group(1)).getAsJsonObject();
    }

    private static List<String> strings(JsonObject expect, String key) {
        List<String> out = new ArrayList<String>();
        if (expect.has(key)) {
            JsonArray array = expect.getAsJsonArray(key);
            for (JsonElement element : array) {
                out.add(element.getAsString());
            }
        }
        return out;
    }

    private static String quoted(String text) {
        return "\"" + text.replace("\n", "\\n") + "\"";
    }

    static String resource(String name) throws IOException {
        InputStream in = PageTextFixturesLiveTest.class.getClassLoader().getResourceAsStream(name);
        assertNotNull("missing test resource " + name, in);
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                bytes.write(buffer, 0, read);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            in.close();
        }
    }
}
