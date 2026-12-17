package com.aresstack.askai.research.capture;

import com.aresstack.askai.research.domain.Passage;
import com.aresstack.askai.research.domain.SourceCapture;
import com.aresstack.askai.research.knowledge.EmbeddingPort;
import com.aresstack.askai.research.knowledge.PassageSegmentation;
import com.aresstack.askai.research.knowledge.RegexSentenceSegmenter;
import com.aresstack.askai.research.knowledge.StatementlessText;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

/**
 * A measuring tool, not a regression test (package D, 11 Dec 2026): cuts the pages that
 * {@code PageTextRereadLiveTest} re-read into passages twice, as the capture did before and as it does now.
 * BEFORE: the plain {@code innerText}, one block per blank-line paragraph, every piece a passage. AFTER: the
 * page-text capture, lead paragraphs joined to the paragraph after them, pieces without a statement left out.
 * Both sides cut with the same sentence segmenter and only the source structure as boundary (no embedding model),
 * so the difference is the change alone. One JSON per page goes to the output folder, with every left-out passage
 * and its kind.
 *
 * <p>Runs only when {@code ASKAI_PAGETEXT_REREAD_OUT} names the re-read folder and {@code ASKAI_PAGETEXT_CUT_OUT}
 * an output folder.</p>
 */
public class PageTextRereadCutStockTest {

    @Test
    public void cutsEveryRereadPageBeforeAndAfter() throws Exception {
        String in = System.getenv("ASKAI_PAGETEXT_REREAD_OUT");
        String out = System.getenv("ASKAI_PAGETEXT_CUT_OUT");
        assumeTrue("SKIPPED (measuring tool): ASKAI_PAGETEXT_REREAD_OUT and ASKAI_PAGETEXT_CUT_OUT not set",
                in != null && !in.trim().isEmpty() && out != null && !out.trim().isEmpty());
        File[] pages = new File(in).listFiles((dir, name) -> name.endsWith(".json"));
        assumeTrue("no re-read pages in " + in, pages != null && pages.length > 0);
        Arrays.sort(pages);
        File folder = new File(out);
        assertTrue("cannot create " + folder, folder.isDirectory() || folder.mkdirs());

        PassageSegmentation keepAll;
        System.setProperty(PassageSegmentation.KEEP_STATEMENTLESS_PROPERTY, "true");
        try {
            keepAll = segmentation();
        } finally {
            System.clearProperty(PassageSegmentation.KEEP_STATEMENTLESS_PROPERTY);
        }
        PassageSegmentation filtered = segmentation();
        Gson gson = new GsonBuilder().disableHtmlEscaping().setPrettyPrinting().create();
        StringBuilder summary = new StringBuilder(
                "id\tcharsOld\tcharsNew\tpassagesBefore\tpassagesAfter\tleftOut\tpageTextLog\n");
        for (File page : pages) {
            JsonObject row = JsonParser.parseString(new String(Files.readAllBytes(page.toPath()),
                    StandardCharsets.UTF_8)).getAsJsonObject();
            if (row.has("error") || !row.has("textNew")) {
                continue;
            }
            String id = row.get("id").getAsString();
            // before package D every text, PDFs too, was cut at the page limit; the re-read used today's limits
            String textOld = capped(row.get("textOld").getAsString());
            String textNew = row.get("textNew").getAsString();
            List<String> before = texts(keepAll.segment(capture(id, oldBlocks(textOld))).getPassages());
            SourceCapture after = capture(id, VisitedCaptureSourceCaptureAdapter.paragraphBlocks(textNew));
            List<String> all = texts(keepAll.segment(after).getPassages());
            List<String> kept = texts(filtered.segment(after).getPassages());
            // the segmentation judges whole paragraph blocks: list each left-out block with its kind, by the same
            // rules the segmentation applies (the neighbour rules keep a question with its answer and an announced list)
            JsonArray leftOut = new JsonArray();
            boolean[] drop = PassageSegmentation.statementlessBlocks(after.getBlocks());
            for (int b = 0; b < drop.length; b++) {
                SourceCapture.StructuralBlock block = after.getBlocks().get(b);
                if (drop[b]) {
                    JsonObject dropped = new JsonObject();
                    dropped.addProperty("kind", StatementlessText.classify(block.getText()).label());
                    dropped.addProperty("text", block.getText());
                    leftOut.add(dropped);
                }
            }
            JsonObject cut = new JsonObject();
            cut.addProperty("id", id);
            cut.addProperty("url", row.get("url").getAsString());
            cut.add("before", array(before));
            cut.add("after", array(kept));
            cut.add("leftOut", leftOut);
            cut.addProperty("leftOutPassages", all.size() - kept.size());
            Files.write(new File(folder, id + ".json").toPath(), gson.toJson(cut).getBytes(StandardCharsets.UTF_8));
            summary.append(id).append('\t').append(textOld.length()).append('\t').append(textNew.length())
                    .append('\t').append(before.size()).append('\t').append(kept.size()).append('\t')
                    .append(leftOut.size()).append('\t')
                    .append(row.has("pageTextLog") ? row.get("pageTextLog").getAsString().replace('\n', ' ') : "")
                    .append('\n');
        }
        Files.write(new File(folder, "summary.tsv").toPath(), summary.toString().getBytes(StandardCharsets.UTF_8));
    }

    /** The text limit of every read before package D (BrowserLimits.defaults().maxTextChars()). */
    static final int OLD_TEXT_LIMIT = 40_000;

    static String capped(String text) {
        return text.length() > OLD_TEXT_LIMIT ? text.substring(0, OLD_TEXT_LIMIT) : text;
    }

    /** The capture's blocks as they were before package D: one per blank-line paragraph, nothing joined. */
    static List<SourceCapture.StructuralBlock> oldBlocks(String text) {
        List<SourceCapture.StructuralBlock> blocks = new ArrayList<SourceCapture.StructuralBlock>();
        int index = 0;
        for (String paragraph : (text == null ? "" : text).split("\\r?\\n[ \\t]*\\r?\\n+")) {
            if (!paragraph.trim().isEmpty()) {
                blocks.add(new SourceCapture.StructuralBlock("block-" + index++, SourceCapture.BlockKind.PARAGRAPH,
                        "", paragraph.trim()));
            }
        }
        return blocks;
    }

    private static PassageSegmentation segmentation() {
        return new PassageSegmentation(new RegexSentenceSegmenter(), new FlatEmbedder(), "seg-v2", "de", 3, 0.35, 2,
                8, PassageSegmentation.BoundaryMode.STRUCTURE_ONLY);
    }

    private static SourceCapture capture(String id, List<SourceCapture.StructuralBlock> blocks) {
        return new SourceCapture("reread-" + id, id, "", 0L, "", "", "", blocks);
    }

    private static List<String> texts(List<Passage> passages) {
        List<String> texts = new ArrayList<String>();
        for (Passage passage : passages) {
            texts.add(passage.getText());
        }
        return texts;
    }

    private static JsonArray array(List<String> texts) {
        JsonArray array = new JsonArray();
        for (String text : texts) {
            array.add(text);
        }
        return array;
    }

    /** No model: every text gets the same vector (the structure alone sets the boundaries). */
    private static final class FlatEmbedder implements EmbeddingPort {
        public List<EmbeddingVector> embed(Role role, List<String> texts) {
            List<EmbeddingVector> vectors = new ArrayList<EmbeddingVector>();
            for (int i = 0; i < texts.size(); i++) {
                vectors.add(new EmbeddingVector("flat", "flat-1", new float[]{1f, 0f}));
            }
            return vectors;
        }
    }
}
