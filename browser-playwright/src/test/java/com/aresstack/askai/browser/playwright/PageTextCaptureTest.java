package com.aresstack.askai.browser.playwright;

import org.junit.After;
import org.junit.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/** The Java side of {@link PageTextCapture}: the script's answer is used, every failure falls back to innerText. */
public class PageTextCaptureTest {

    @After
    public void switchBackOn() {
        System.clearProperty(PageTextCapture.SWITCH_PROPERTY);
    }

    /** A fake page: answers the script with a fixed value (or throws) and counts innerText reads. */
    private static final class FakePage implements PageTextCapture.PageReads {
        final Object answer;
        final RuntimeException failure;
        final List<String> scripts = new ArrayList<String>();
        int innerTextReads;

        FakePage(Object answer, RuntimeException failure) {
            this.answer = answer;
            this.failure = failure;
        }

        public Object read(String script) {
            scripts.add(script);
            if (failure != null) {
                throw failure;
            }
            return answer;
        }

        public String innerText() {
            innerTextReads++;
            return "Frage?\nnur sichtbar";
        }
    }

    private static Map<String, Object> answer(String text, double folds, double drops) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        map.put("text", text);
        // Through the add-on every number arrives as a Double (Gson); the page.evaluate path gives Integers.
        map.put("folds", folds);
        map.put("foldChars", 42.0);
        map.put("drops", drops);
        map.put("dropChars", 7);
        map.put("reasons", "aria:1,navigation:1");
        return map;
    }

    @Test
    public void theScriptsTextIsTheCapture() {
        FakePage page = new FakePage(answer("Frage?\nAntwort aus dem Dokument.", 1.0, 1.0), null);
        PageTextCapture.Result result = PageTextCapture.capture(page);
        assertTrue(result.scripted);
        assertEquals("Frage?\nAntwort aus dem Dokument.", result.text);
        assertEquals(1, result.folds);
        assertEquals(42, result.foldChars);
        assertEquals(1, result.drops);
        assertEquals(7, result.dropChars);
        assertEquals(0, page.innerTextReads);
        assertEquals(PageTextCapture.SCRIPT, page.scripts.get(0));
        assertTrue(result.logLine("https://example.org/faq").startsWith("[page-text] folds=1 (+42 chars) drops=1"));
    }

    @Test
    public void anEmptyCaptureOfAPageWithTextFallsBackToInnerText() {
        FakePage page = new FakePage(answer("  ", 0.0, 1.0), null);
        PageTextCapture.Result result = PageTextCapture.capture(page);
        assertFalse(result.scripted);
        assertEquals("Frage?\nnur sichtbar", result.text);
        assertEquals(1, page.innerTextReads);
        assertTrue(result.logLine("https://example.org/").contains("script answered an empty text"));
    }

    @Test
    public void aSilentReadChannelKeepsThePlainTextAndSaysSo() {
        final class Silent extends RuntimeException implements PageTextCapture.Unanswered {
            Silent() {
                super("The research add-on did not answer the page read within 30 s");
            }
        }
        FakePage page = new FakePage(null, new Silent());
        PageTextCapture.Result result = PageTextCapture.capture(page);
        assertEquals("innerText does not go through the silent channel", "Frage?\nnur sichtbar", result.text);
        assertEquals(1, page.innerTextReads);
        assertTrue("the caller reads nothing more through it", result.channelSilent);
        assertFalse(PageTextCapture.capture(new FakePage(null, new IllegalStateException("boom"))).channelSilent);
    }

    @Test
    public void anUnchangedPageLogsNothing() {
        PageTextCapture.Result result = PageTextCapture.capture(new FakePage(answer("Text", 0.0, 0.0), null));
        assertTrue(result.scripted);
        assertFalse(result.changed());
        assertEquals("", result.logLine("https://example.org/"));
    }

    @Test
    public void aFailingScriptFallsBackToInnerText() {
        FakePage page = new FakePage(null, new IllegalStateException("The research add-on did not answer\nstack"));
        PageTextCapture.Result result = PageTextCapture.capture(page);
        assertFalse(result.scripted);
        assertEquals("Frage?\nnur sichtbar", result.text);
        assertEquals(1, page.innerTextReads);
        assertEquals("script failed: The research add-on did not answer", result.fallbackReason);
        assertTrue(result.logLine("u").contains("innerText only"));
    }

    @Test
    public void anAnswerWithoutTextFallsBackToInnerText() {
        Map<String, Object> noText = answer("x", 0.0, 0.0);
        noText.remove("text");
        for (Object answer : new Object[]{null, "plain string", noText}) {
            FakePage page = new FakePage(answer, null);
            PageTextCapture.Result result = PageTextCapture.capture(page);
            assertFalse(String.valueOf(answer), result.scripted);
            assertEquals("Frage?\nnur sichtbar", result.text);
            assertEquals(1, page.innerTextReads);
        }
    }

    @Test
    public void theSwitchKeepsThePlainInnerText() {
        System.setProperty(PageTextCapture.SWITCH_PROPERTY, "false");
        FakePage page = new FakePage(answer("never used", 3.0, 0.0), null);
        PageTextCapture.Result result = PageTextCapture.capture(page);
        assertFalse(result.scripted);
        assertEquals("Frage?\nnur sichtbar", result.text);
        assertTrue(page.scripts.isEmpty());
        assertEquals("", result.logLine("u"));
    }

    /** The script is a read-only function expression: no interaction, no navigation, no write into the page. */
    @Test
    public void theScriptOnlyReads() {
        String script = PageTextCapture.SCRIPT;
        assertTrue(script.startsWith("() => {"));
        assertTrue(script.endsWith("}"));
        Pattern forbidden = Pattern.compile(PageScriptGateTest.PAGE_CHANGES
                + "|location\\s*(\\.|=)|window\\.open|document\\.write|\\bfetch\\s*\\(|XMLHttpRequest|localStorage");
        assertFalse("the page text script must only read: " + forbidden.matcher(script).results()
                .map(m -> m.group()).toList(), forbidden.matcher(script).find());
    }
}
