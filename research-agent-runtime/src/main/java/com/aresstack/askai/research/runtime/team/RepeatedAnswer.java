package com.aresstack.askai.research.runtime.team;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import com.google.gson.stream.JsonReader;

import java.io.StringReader;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Whether an answer repeats an earlier answer of the conversation: most of its runs of {@value #RUN} words stand in
 * one earlier answer. A live run showed the post-search review writing the same paragraph after seven different
 * searches; a fresh answer on other material shares a phrase here and there, never most of its word runs.
 * Stateless.
 */
final class RepeatedAnswer {

    /** Words per run. */
    static final int RUN = 4;
    /** Share of the answer's word runs that must stand in one earlier answer. */
    static final double SHARE = 0.6;
    /** Answers with fewer word runs are not judged (a short acknowledgement may well repeat). */
    static final int MIN_RUNS = 8;

    private RepeatedAnswer() {
    }

    /** {@code true} when most of {@code answer}'s word runs stand in one of {@code earlier}. */
    static boolean repeats(String answer, List<String> earlier) {
        Set<String> runs = runs(answer);
        if (runs.size() < MIN_RUNS) {
            return false;
        }
        for (String before : earlier) {
            Set<String> other = runs(before);
            int shared = 0;
            for (String run : runs) {
                if (other.contains(run)) {
                    shared++;
                }
            }
            if (shared >= SHARE * runs.size()) {
                return true;
            }
        }
        return false;
    }

    /** The visible answers of the given history entries: the assistantMessage of each stored answer. */
    static List<String> visibleAnswers(List<ChatMessage> history) {
        List<String> out = new ArrayList<String>();
        for (ChatMessage entry : history) {
            if (entry.getKind() == ChatMessage.Kind.FINAL) {
                String message = assistantMessageOf(entry.getContent());
                if (!message.isEmpty()) {
                    out.add(message);
                }
            }
        }
        return out;
    }

    /** The assistantMessage of a stored answer (its JSON, maybe followed by a receipt line), else "". */
    static String assistantMessageOf(String stored) {
        int start = stored == null ? -1 : stored.indexOf('{');
        if (start < 0) {
            return "";
        }
        try {
            JsonReader reader = new JsonReader(new StringReader(stored.substring(start)));
            reader.setLenient(true);
            JsonElement answer = JsonParser.parseReader(reader);
            JsonElement message = answer.isJsonObject() ? answer.getAsJsonObject().get("assistantMessage") : null;
            return message == null || !message.isJsonPrimitive() ? "" : message.getAsString();
        } catch (RuntimeException unreadable) {
            return "";
        }
    }

    private static Set<String> runs(String text) {
        String plain = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        List<String> words = new ArrayList<String>();
        for (String word : plain.split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty()) {
                words.add(word);
            }
        }
        Set<String> out = new HashSet<String>();
        for (int i = 0; i + RUN <= words.size(); i++) {
            out.add(String.join(" ", words.subList(i, i + RUN)));
        }
        return out;
    }
}
