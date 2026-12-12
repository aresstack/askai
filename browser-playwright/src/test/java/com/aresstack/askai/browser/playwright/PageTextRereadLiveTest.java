package com.aresstack.askai.browser.playwright;

import com.aresstack.askai.browser.BrowserLimits;
import com.aresstack.askai.browser.BrowserPageSnapshot;
import com.aresstack.askai.browser.BrowserSession;
import com.aresstack.askai.browser.search.LegacyBrowserSearchDefaults;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * A measuring tool, not a regression test (package D, 11 Dec 2026): re-reads a list of real pages the way the
 * research run reads them ({@code web_probe}, {@code web_dismiss_consent}, {@code web_read}) and keeps, from the
 * SAME load, the page text with the page-text script ({@link PageTextCapture}) and the plain {@code innerText} the
 * capture had before. One JSON file per page goes to the output folder; nothing of the pages enters the repository.
 *
 * <p>Runs only when {@code ASKAI_PAGETEXT_REREAD} names a list file (one {@code id<TAB>url} per line) and
 * {@code ASKAI_PAGETEXT_REREAD_OUT} an output folder; the browser is {@code ASKAI_TEST_BROWSER_CHANNEL}
 * (default chrome, {@code camoufox} reads through the research add-on as the app does).</p>
 */
public class PageTextRereadLiveTest {

    @Test
    public void rereadsEveryListedPageWithAndWithoutTheScript() throws Exception {
        String list = System.getenv("ASKAI_PAGETEXT_REREAD");
        String out = System.getenv("ASKAI_PAGETEXT_REREAD_OUT");
        assumeTrue("SKIPPED (measuring tool): ASKAI_PAGETEXT_REREAD and ASKAI_PAGETEXT_REREAD_OUT not set",
                list != null && !list.trim().isEmpty() && out != null && !out.trim().isEmpty());
        String channel = System.getenv().getOrDefault("ASKAI_TEST_BROWSER_CHANNEL", "chrome");
        PlaywrightReadiness readiness = new PlaywrightCapabilityProbe().probe(channel);
        assumeTrue("SKIPPED (environment-gated live test): " + readiness.render(), readiness.isReady());

        File folder = new File(out);
        assertTrue("cannot create " + folder, folder.isDirectory() || folder.mkdirs());
        List<String[]> pages = new ArrayList<String[]>();
        for (String line : Files.readAllLines(new File(list).toPath(), StandardCharsets.UTF_8)) {
            String[] cells = line.split("\t");
            if (cells.length >= 2 && !cells[0].trim().isEmpty() && cells[1].trim().startsWith("http")) {
                pages.add(new String[]{cells[0].trim(), cells[1].trim()});
            }
        }
        assertTrue("no pages in " + list, !pages.isEmpty());

        Gson gson = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
        PrintStream originalErr = System.err;
        Tee tee = new Tee(originalErr);
        System.setErr(new PrintStream(tee, true, "UTF-8"));
        int read = 0;
        try {
            BrowserSession session = PlaywrightSessionFactory.create(channel, true, true,
                    "http://127.0.0.1/find?q={query}", BrowserLimits.defaults(), LegacyBrowserSearchDefaults.create());
            try {
                for (String[] page : pages) {
                    JsonObject row = new JsonObject();
                    row.addProperty("id", page[0]);
                    row.addProperty("url", page[1]);
                    try {
                        session.probe(page[1]);
                        row.addProperty("consent", session.dismissConsent());
                        tee.reset();
                        System.clearProperty(PageTextCapture.SWITCH_PROPERTY);
                        long start = System.nanoTime();
                        BrowserPageSnapshot scripted = session.currentPage();
                        long scriptedMillis = (System.nanoTime() - start) / 1_000_000L;
                        String log = tee.pageTextLines();
                        System.setProperty(PageTextCapture.SWITCH_PROPERTY, "false");
                        start = System.nanoTime();
                        BrowserPageSnapshot plain = session.currentPage();
                        long plainMillis = (System.nanoTime() - start) / 1_000_000L;
                        // the first read of a page may pay for work the page still does (styles, late scripts); a
                        // second scripted read after the plain one shows the script's own cost
                        System.clearProperty(PageTextCapture.SWITCH_PROPERTY);
                        start = System.nanoTime();
                        session.currentPage();
                        long againMillis = (System.nanoTime() - start) / 1_000_000L;
                        row.addProperty("millisScriptedAgain", againMillis);
                        row.addProperty("finalUrl", scripted.getUrl());
                        row.addProperty("title", scripted.getTitle());
                        row.addProperty("pageTextLog", log);
                        row.addProperty("millisScripted", scriptedMillis);
                        row.addProperty("millisPlain", plainMillis);
                        row.addProperty("textNew", scripted.getText());
                        row.addProperty("textOld", plain.getText());
                        read++;
                    } catch (RuntimeException | com.aresstack.askai.browser.BrowserException failed) {
                        row.addProperty("error", String.valueOf(failed.getMessage()));
                    } finally {
                        System.clearProperty(PageTextCapture.SWITCH_PROPERTY);
                    }
                    Files.write(new File(folder, page[0] + ".json").toPath(),
                            gson.toJson(row).getBytes(StandardCharsets.UTF_8));
                    originalErr.println("[reread] " + page[0] + " " + (row.has("error") ? "error" : "ok"));
                }
            } finally {
                session.close();
            }
        } finally {
            System.setErr(originalErr);
        }
        assertTrue("no page could be read", read > 0);
    }

    /** Passes everything through and keeps the {@code [page-text]} lines since the last reset. */
    private static final class Tee extends OutputStream {
        private final PrintStream target;
        private final ByteArrayOutputStream kept = new ByteArrayOutputStream();

        Tee(PrintStream target) {
            this.target = target;
        }

        @Override
        public synchronized void write(int b) {
            target.write(b);
            kept.write(b);
        }

        @Override
        public synchronized void write(byte[] b, int off, int len) {
            target.write(b, off, len);
            kept.write(b, off, len);
        }

        synchronized void reset() {
            kept.reset();
        }

        synchronized String pageTextLines() throws IOException {
            StringBuilder lines = new StringBuilder();
            for (String line : new String(kept.toByteArray(), StandardCharsets.UTF_8).split("\\r?\\n")) {
                if (line.startsWith("[page-text]")) {
                    lines.append(line).append('\n');
                }
            }
            return lines.toString().trim();
        }
    }
}
