package com.aresstack.askai.browser.playwright;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * The text of a READ page (package D, 11 Dec 2026). The browser's {@code innerText} of the body leaves out every
 * answer that folds out (a closed {@code <details>}, an accordion panel, a hidden tab, a hidden answer under its
 * visible question), so a FAQ page was captured as a list of questions without answers; and it keeps navigation,
 * menus, link lists and consent layers, which then stood at the top of every question's nearest passages.
 *
 * <p>The page script ({@code /page-text/capture.js}) starts from the same {@code innerText} and changes it at those
 * places only: fold-out text is read from the document (nothing is clicked, nothing in the page changes) and put
 * right after its visible trigger, as one paragraph with it; link-dominated navigation, menus, pure link lists,
 * link-dominated page headers/footers and consent layers are left out. A page without such places reads exactly as
 * before. The rules are about page structure only (tags, ARIA roles and attributes, link share), never a site.</p>
 *
 * <p>Any failure of the script (no add-on and a script-free browser, an error, an unexpected answer) falls back
 * to the plain {@code innerText}, so the capture is never worse than before; after a read channel that does not
 * answer at all ({@link Unanswered}) the caller reads nothing more through it. {@value #SWITCH_PROPERTY}{@code =false}
 * switches the script off.</p>
 */
final class PageTextCapture {

    /** System property: {@code false} reads the plain {@code innerText} of the body as before. */
    static final String SWITCH_PROPERTY = "askai.browser.pageText.foldOuts";

    /** The read-only page script; it returns {text, folds, foldChars, drops, dropChars, reasons}. */
    static final String SCRIPT = load("/page-text/capture.js");

    /** The narrow seam to the page so the Java side is testable without a browser. */
    interface PageReads {
        /** Runs a read-only page script (a function expression) and returns its structured-clone result. */
        Object read(String script);

        /** The browser's own {@code innerText} of the body. */
        String innerText();
    }

    /**
     * A failure of the page read where the read channel did not answer at all: the next read through it would wait
     * as long again. The capture falls back to innerText (which does not use that channel) and says so in
     * {@link Result#channelSilent}, so the caller reads nothing more through it.
     */
    interface Unanswered {
    }

    /** What one capture produced: the text, and what the script changed (all zero for the fallback). */
    static final class Result {
        final String text;
        final boolean scripted;
        final int folds;
        final int foldChars;
        final int drops;
        final int dropChars;
        final String reasons;
        /** Why the script was not used ({@code ""} when it was). */
        final String fallbackReason;
        /** The read channel did not answer at all ({@link Unanswered}): read nothing more through it now. */
        final boolean channelSilent;

        Result(String text, boolean scripted, int folds, int foldChars, int drops, int dropChars, String reasons,
               String fallbackReason) {
            this(text, scripted, folds, foldChars, drops, dropChars, reasons, fallbackReason, false);
        }

        Result(String text, boolean scripted, int folds, int foldChars, int drops, int dropChars, String reasons,
               String fallbackReason, boolean channelSilent) {
            this.channelSilent = channelSilent;
            this.text = text == null ? "" : text;
            this.scripted = scripted;
            this.folds = folds;
            this.foldChars = foldChars;
            this.drops = drops;
            this.dropChars = dropChars;
            this.reasons = reasons == null ? "" : reasons;
            this.fallbackReason = fallbackReason == null ? "" : fallbackReason;
        }

        /** True when the script changed the text against plain innerText (something folded out or left out). */
        boolean changed() {
            return folds > 0 || drops > 0;
        }

        /** One diagnostic line for the browser log, or {@code ""} when nothing changed and nothing failed. */
        String logLine(String url) {
            if (!scripted) {
                return fallbackReason.isEmpty() ? "" : "[page-text] innerText only (" + fallbackReason + "): " + url;
            }
            if (!changed()) {
                return "";
            }
            return "[page-text] folds=" + folds + " (+" + foldChars + " chars) drops=" + drops + " (-" + dropChars
                    + " chars) " + reasons + ": " + url;
        }
    }

    private PageTextCapture() {
    }

    static boolean enabled() {
        return !"false".equalsIgnoreCase(System.getProperty(SWITCH_PROPERTY, "true").trim());
    }

    /**
     * The page text: the script's text when it answers with one, else the plain {@code innerText}. The fallback
     * itself is the old behaviour, so its failure propagates exactly as before.
     */
    static Result capture(PageReads page) {
        if (!enabled()) {
            return new Result(page.innerText(), false, 0, 0, 0, 0, "", "");
        }
        Object raw;
        try {
            raw = page.read(SCRIPT);
        } catch (RuntimeException failed) {
            return new Result(page.innerText(), false, 0, 0, 0, 0, "", "script failed: " + firstLine(failed),
                    failed instanceof Unanswered);
        }
        if (!(raw instanceof Map)) {
            return new Result(page.innerText(), false, 0, 0, 0, 0, "",
                    "script answered " + (raw == null ? "nothing" : raw.getClass().getSimpleName()));
        }
        Map<?, ?> map = (Map<?, ?>) raw;
        Object text = map.get("text");
        if (!(text instanceof String)) {
            return new Result(page.innerText(), false, 0, 0, 0, 0, "", "script answered without text");
        }
        if (((String) text).isBlank()) {
            // an empty capture of a page that shows text would park the page as unreadable: read it as before
            String plain = page.innerText();
            if (plain != null && !plain.isBlank()) {
                return new Result(plain, false, 0, 0, 0, 0, "", "script answered an empty text");
            }
        }
        return new Result((String) text, true, intOf(map.get("folds")), intOf(map.get("foldChars")),
                intOf(map.get("drops")), intOf(map.get("dropChars")), stringOf(map.get("reasons")), "");
    }

    private static int intOf(Object value) {
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        try {
            return value == null ? 0 : (int) Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException notANumber) {
            return 0;
        }
    }

    private static String stringOf(Object value) {
        return value == null ? "" : String.valueOf(value);
    }

    private static String firstLine(Throwable failed) {
        String message = failed.getMessage() == null ? failed.getClass().getSimpleName() : failed.getMessage();
        int newline = message.indexOf('\n');
        return (newline > 0 ? message.substring(0, newline) : message).trim();
    }

    private static String load(String resource) {
        try (InputStream in = PageTextCapture.class.getResourceAsStream(resource)) {
            if (in == null) {
                throw new IllegalStateException("page text script missing: " + resource);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) > 0) {
                bytes.write(buffer, 0, read);
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (IOException unreadable) {
            throw new IllegalStateException("page text script unreadable: " + resource, unreadable);
        }
    }
}
