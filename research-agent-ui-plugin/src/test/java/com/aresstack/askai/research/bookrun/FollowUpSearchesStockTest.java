package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.domain.scope.ResearchScopeDraft;
import com.aresstack.askai.research.domain.scope.TypedBlacklist;
import com.aresstack.askai.research.plan.SearchHygiene;
import com.aresstack.askai.research.plan.SearchPlanEntry;
import com.aresstack.askai.research.plan.SearchPlanStore;
import com.aresstack.askai.research.planwriter.OllamaStockChat;
import com.aresstack.askai.research.planwriter.OpenAiStockChat;
import com.aresstack.askai.research.runtime.team.MainModelChat;
import com.aresstack.askai.research.scope.ResearchScopeCoordinator;
import com.aresstack.askai.research.store.FileResearchScopeDraftStore;
import com.aresstack.askai.research.store.FileResearchTaskStore;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.Assert.assertTrue;

/**
 * The follow-up research's planning on a real book run with a real model: the questions a run left open
 * ({@code ergebnis.json}) and the searches its workspace already ran or planned (the search plan), planned by the
 * search planner as {@code /research-book-gaps} plans them. Nothing is searched and nothing is written into the
 * workspace: the plan goes to {@code out}.
 *
 * <pre>
 *   ./gradlew :research-agent-ui-plugin:componentStockTest --tests '*FollowUpSearchesStockTest*' \
 *       -Daskai.stock.gaps.ergebnis=C:/.../book-run/ergebnis.json \
 *       -Daskai.stock.gaps.workspace=C:/.../ws-job-lokal3     (its search plan, mission and blacklist; read only)
 *       -Daskai.stock.gaps.model=gemma4:e2b                   (the app's planner slot; default)
 *       -Daskai.stock.gaps.api=ollama|openai                   (openai: apiUrl, key from the variable apiKeyEnv)
 *       -Daskai.stock.gaps.out=build/nachrecherche
 * </pre>
 *
 * <p>Checks: K1 every question gets a search; K2 no search repeats one the workspace ran or planned, none hits the
 * blacklist; K3 (reported) how many the model wrote, how many came from key words; K4 (reported) the time.</p>
 */
public class FollowUpSearchesStockTest {

    private static final String P = "askai.stock.gaps.";

    @Test
    public void thePlannerWritesSearchesForTheOpenQuestionsOfARealRun() throws Exception {
        String ergebnis = System.getProperty(P + "ergebnis", "").trim();
        Assume.assumeTrue("skipped (no -D" + P + "ergebnis)", !ergebnis.isEmpty());
        File result = new File(ergebnis).getAbsoluteFile();
        String workspacePath = System.getProperty(P + "workspace", "").trim();
        File workspace = workspacePath.isEmpty() ? null : new File(workspacePath).getAbsoluteFile();
        if (workspace != null) {
            assertTrue("copies only: " + workspace, !workspace.getPath().replace('\\', '/')
                    .toLowerCase(Locale.ROOT).contains("/.askai/"));
        }

        // the run's file in a folder of its own, as OpenQuestions reads it from a workspace
        File out = new File(System.getProperty(P + "out", "build/nachrecherche")).getAbsoluteFile();
        File staged = new File(out, "eingabe");
        File stagedFile = OpenQuestions.file(staged);
        stagedFile.getParentFile().mkdirs();
        Files.copy(result.toPath(), stagedFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        OpenQuestions.Result open = OpenQuestions.read(staged);
        assertTrue("a result of a book run", open != null);
        System.out.println("[gaps] " + open.getAll() + " questions in the run, " + open.getQuestions().size()
                + " to search for: " + open.count(OpenQuestions.Kind.OHNE_BELEG) + " without direct evidence, "
                + open.count(OpenQuestions.Kind.EINE_QUELLE) + " from one source");

        List<String> earlier = new ArrayList<String>();
        String mission = System.getProperty(P + "mission", "").trim();
        TypedBlacklist blacklist = TypedBlacklist.empty();
        List<String> terms = new ArrayList<String>();
        if (workspace != null) {
            SearchPlanStore store = new SearchPlanStore(new FileResearchTaskStore(new File(workspace, "tasks")),
                    workspace);
            for (SearchPlanEntry entry : store.loadEntries().values()) {
                if (entry.getStatus() != SearchPlanEntry.Status.SKIPPED) {
                    earlier.add(entry.getQuery());
                }
            }
            ResearchScopeDraft draft = new ResearchScopeCoordinator(new FileResearchScopeDraftStore(workspace))
                    .current();
            if (mission.isEmpty()) {
                mission = draft.getMission();
            }
            blacklist = TypedBlacklist.of(draft);
            terms.addAll(blacklist.entries());
        }
        String subject = open.getTitle().isEmpty() ? mission : open.getTitle();
        System.out.println("[gaps] " + earlier.size() + " searches the workspace ran or planned, blacklist "
                + terms.size() + " entries");

        String model = System.getProperty(P + "model", "gemma4:e2b");
        int timeout = Integer.getInteger(P + "timeoutSeconds", 600) * 1000;
        String api = System.getProperty(P + "api", "ollama");
        String apiKeyEnv = System.getProperty(P + "apiKeyEnv", "OPENROUTER");
        Assume.assumeTrue("skipped (no key in " + apiKeyEnv + ")", !"openai".equals(api)
                || (System.getenv(apiKeyEnv) != null && !System.getenv(apiKeyEnv).isEmpty()));
        MainModelChat chat = "openai".equals(api)
                ? new OpenAiStockChat(System.getProperty(P + "apiUrl", "https://openrouter.ai/api/v1"),
                System.getenv(apiKeyEnv), model, timeout)
                : new OllamaStockChat(System.getProperty(P + "url", "http://127.0.0.1:11434"), model,
                Integer.getInteger(P + "numCtx", 8192), Boolean.FALSE, timeout);

        List<String> log = Collections.synchronizedList(new ArrayList<String>());
        FollowUpSearches.Plan plan = new FollowUpSearches(chat, System.getProperty(P + "language", "de"), line -> {
            log.add(line);
            System.out.println("[gaps] " + line);
        }).plan(open.getQuestions(), mission, subject, earlier, blacklist, terms);

        // K1: every question has a search; K2: none repeats an earlier one or hits the blacklist
        Set<String> asked = new LinkedHashSet<String>();
        List<String> repeats = new ArrayList<String>();
        for (FollowUpSearches.Search search : plan.getSearches()) {
            asked.add(search.getQuestion().getId());
            SearchHygiene.Verdict verdict = SearchHygiene.check(search.getQuery(), earlier, blacklist);
            if (!verdict.isAdmitted()) {
                repeats.add(search.getQuery() + " (" + verdict.text() + ")");
            }
        }
        List<String> without = new ArrayList<String>();
        for (OpenQuestions.Question question : open.getQuestions()) {
            if (!asked.contains(question.getId())) {
                without.add(question.getId() + " " + question.getText());
            }
        }
        List<String> ids = new ArrayList<String>();
        for (int i = 1; i <= plan.getSearches().size(); i++) {
            ids.add("stock-" + i);
        }
        JsonObject record = JsonParser.parseString(FollowUpSearches.record(open, plan, ids, open.getBasis(), null,
                System.currentTimeMillis())).getAsJsonObject();
        JsonObject checks = new JsonObject();
        checks.addProperty("K1_fragenOhneSuche", without.size());
        checks.add("K1_ohneSuche", array(without));
        checks.addProperty("K2_wiederholtOderSperrliste", repeats.size());
        checks.add("K2_treffer", array(repeats));
        checks.addProperty("K3_vomModell", plan.count(FollowUpSearches.Origin.MODELL));
        checks.addProperty("K3_ausStichwoertern", plan.count(FollowUpSearches.Origin.STICHWORTE));
        checks.addProperty("K4_sekunden", plan.getMillis() / 1000.0);
        record.add("pruefung", checks);
        record.addProperty("modellAufruf", model + " (" + api + ")");
        record.addProperty("bisherigeSuchen", earlier.size());
        record.add("protokoll", array(log));
        out.mkdirs();
        File written = new File(out, "nachrecherche-plan.json");
        Files.write(written.toPath(), new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create()
                .toJson(record).getBytes(StandardCharsets.UTF_8));

        StringBuilder text = new StringBuilder();
        for (FollowUpSearches.Search search : plan.getSearches()) {
            text.append(search.getQuestion().getId()).append(" [").append(search.getOrigin()).append("] ")
                    .append(search.getQuery()).append("   <- ").append(search.getQuestion().getText()).append('\n');
        }
        for (String note : plan.getNotes()) {
            text.append("Hinweis: ").append(note).append('\n');
        }
        Files.write(new File(out, "nachrecherche-plan.txt").toPath(), text.toString().getBytes(StandardCharsets.UTF_8));
        System.out.print(text);
        System.out.println("[gaps] K1 " + without.size() + " questions without a search, K2 " + repeats.size()
                + " repeats or blacklist hits, K3 " + plan.count(FollowUpSearches.Origin.MODELL) + " by the model / "
                + plan.count(FollowUpSearches.Origin.STICHWORTE) + " from key words, K4 " + plan.getMillis() / 1000
                + " s; " + written);
        assertTrue("K1: " + without, without.isEmpty());
        assertTrue("K2: " + repeats, repeats.isEmpty());
    }

    private static JsonArray array(List<String> values) {
        JsonArray array = new JsonArray();
        synchronized (values) {
            for (String value : values) {
                array.add(value);
            }
        }
        return array;
    }
}
