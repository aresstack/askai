package com.aresstack.askai.research.planwriter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The shape of a written sentence, asked without a model: three weaknesses the two real books of 10.12.2026 showed in
 * sentences the sentence check let pass, because each part of them is covered by its passage.
 * <ul>
 * <li>{@link #restates}: one statement strung together once per source ("Der Wechselrichter ist das Herzstück der
 * Anlage [1], das Herzstück des Balkonkraftwerks [2, 3] und das technische Herzstück der Solaranlage [4]."). The writer
 * is asked to say it once and cite the passages together.</li>
 * <li>{@link #pointsBack}: a sentence that points back at the one before it ("Eine Verweigerung dieser Erlaubnis …",
 * "Dies gilt …"); as the first sentence of a section it points at nothing a reader of the section has read.</li>
 * <li>{@link #blended}: two constructions run into one sentence ("Während der klassische Einsatz erfolgt das System am
 * Balkongeländer, so n-tv.de an, dass …").</li>
 * </ul>
 * Each test errs on the side of saying nothing: a sentence it flags goes back to the writer once, and the new sentence
 * is kept only when the sentence check judges it no worse and the weakness is gone ({@link PlanSectionWriter}); the
 * export counts what is left ({@code BookRunExport}).
 */
public final class TextShape {

    /** A marker group as the writer cites. */
    private static final Pattern MARKER = Pattern.compile("\\[\\d{1,3}(?:\\s*[,;]\\s*\\d{1,3})*\\]");
    /** A number that stands for itself, not the 2 of "CO2". */
    private static final Pattern FIGURE = Pattern.compile("(?<![\\p{L}\\d.,])\\d+(?:[.,]\\d+)*(?!\\p{L})");
    private static final Pattern NOT_A_WORD = Pattern.compile("[^\\p{L}\\p{N}]+");
    /**
     * A number written as a word ("drei", "zweiundzwanzig", "fünfzig", "twenty"): a figure as much as "3". The bare
     * "ein" is none, it is the article as often as the number.
     */
    private static final Pattern NUMBER_WORD = Pattern.compile("(?iu:(?:ein|zwei|drei|vier|fünf|sechs|sech|sieben|sieb"
            + "|acht|neun|zehn|elf|zwölf|zwanzig|dreißig|vierzig|fünfzig|sechzig|siebzig|achtzig|neunzig|hundert"
            + "|tausend|und|einhalb|anderthalb|eineinhalb)+|millionen|million|milliarden|milliarde|two|three|four|five"
            + "|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen|fifteen|sixteen|seventeen|eighteen|nineteen"
            + "|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|million|billion)");
    private static final Pattern NO_NUMBER_WORD = Pattern.compile("(?iu:(?:ein|und|sech|sieb)+)");

    /** A sentence that opens so points back at the one before it. */
    public static final Pattern POINTS_BACK = Pattern.compile(
            "^[\"'„“”»«(]*(?:Dies(?:e|er|es|em|en)?|Dabei|This|These)(?![\\p{L}\\p{N}])");
    /** The same in an English book: "This", "These", "Those", "Such" as its first word ("Such as" lists). */
    private static final Pattern POINTS_BACK_ENGLISH = Pattern.compile(
            "^[\"'“”(]*(?:This|These|Those|Such(?!\\s+as(?![\\p{L}])))(?![\\p{L}\\p{N}])");
    /**
     * The same further in, plainly: "dies", "dabei", "hierbei" or "dadurch" as a word of its own before the first comma
     * ("Nach Angaben eines Anbieters gilt dies für …", "… werden dabei insbesondere …"). A sentence that points back
     * so goes out of the book with the sentence it points at ({@code BookRunExport#withoutUncovered}).
     */
    public static final Pattern POINTS_BACK_PLAINLY = Pattern.compile(
            "^[^,]*(?<![\\p{L}\\p{N}-])(?:[Dd]ies|[Dd]abei|[Hh]ierbei|[Dd]adurch)(?![\\p{L}\\p{N}-])");
    /**
     * Any reference back before the first comma: the words of {@link #POINTS_BACK_PLAINLY}, or a demonstrative before
     * its noun ("Eine Verweigerung dieser Erlaubnis", "Zu solchen Geräten", "Zudem ermöglichen diese Geräte"). The book
     * of 10.12.2026 dropped the first sentence of a section as a repeat and kept its second, "Eine Verweigerung dieser
     * Erlaubnis …": the section then opened with a reference to nothing. Such a sentence keeps the one before it in
     * the book, and a section must not open with it; it does not go out with an unprinted sentence before it, since
     * a demonstrative often refers to what the section is about ("diese Geräte").
     */
    public static final Pattern POINTS_BACK_INSIDE = Pattern.compile(
            "^[^,]*(?<![\\p{L}\\p{N}-])(?:[Dd]ies(?:e|er|es|em|en)?|[Dd]abei|[Hh]ierbei|[Dd]adurch"
                    + "|[Ss]olche(?:r|s|m|n)?|[Dd]erartige(?:r|s|m|n)?|[Jj]ene(?:r|s|m|n)?)(?![\\p{L}\\p{N}-])");
    /** The pointing words of {@link #POINTS_BACK_PLAINLY}, each found on its own. */
    private static final Pattern BACK_WORD_PLAIN = Pattern.compile(
            "(?<![\\p{L}\\p{N}-])(?:[Dd]ies|[Dd]abei|[Hh]ierbei|[Dd]adurch)(?![\\p{L}\\p{N}-])");
    /** The pointing words of {@link #POINTS_BACK_INSIDE}, each found on its own. */
    private static final Pattern BACK_WORD = Pattern.compile(
            "(?<![\\p{L}\\p{N}-])(?:[Dd]ies(?:e|er|es|em|en)?|[Dd]abei|[Hh]ierbei|[Dd]adurch"
                    + "|[Ss]olche(?:r|s|m|n)?|[Dd]erartige(?:r|s|m|n)?|[Jj]ene(?:r|s|m|n)?)(?![\\p{L}\\p{N}-])");
    /** The pointing words of an English book further in: "this" (not of a time: "this year"), "these", "those", "such". */
    private static final Pattern BACK_WORD_ENGLISH = Pattern.compile("(?<![\\p{L}\\p{N}-])(?:[Tt]his(?!\\s+(?:year"
            + "|month|week|day|morning|evening|century|decade|time)(?![\\p{L}]))|[Tt]hese|[Tt]hose"
            + "|[Ss]uch(?!\\s+as(?![\\p{L}])))(?![\\p{L}\\p{N}-])");
    /**
     * After "dabei" or "dadurch": the clause they announce ("hilft dabei, Kabel zu prüfen", "dadurch gekennzeichnet,
     * dass …"). The word then points forward, not back.
     */
    private static final Pattern ANNOUNCED = Pattern.compile("^[^,.;:]*,\\s*(?:(?:dass|ob|indem)(?![\\p{L}])"
            // a clause with "zu" that is not one of purpose ("um … zu", "ohne … zu")
            + "|(?!(?:um|ohne|anstatt|statt)\\s)[^,.;:]*(?<![\\p{L}])zu\\s+\\p{Ll})");
    /** After "solche" or "derartige": a noun and the relative clause that says which ("solche Anlagen, die …"). */
    private static final Pattern RELATIVE = Pattern.compile("^(?:\\s+[^\\s,.;:]+){1,2}\\s*,\\s*(?:der|die|das|denen"
            + "|deren|dessen|welche|welcher|welches|welchen|welchem)(?![\\p{L}])");

    /**
     * Who speaks, taken out before the content words are compared: "laut Regional-Photovoltaik", "laut einem
     * Anbieter", "nach Angaben von Compdocs", "so n-tv.de", "according to Acme".
     */
    private static final Pattern SPEAKER = Pattern.compile("(?<![\\p{L}\\p{N}-])(?:"
            + "(?:[Ll]aut|[Gg]emäß|[Nn]ach\\s+(?:eigenen\\s+)?(?:Angaben|Aussage|Aussagen|Darstellung))"
            + "(?:\\s+(?:von|vom|des|der|dem|den|eines|einer|einem))?(?:\\s+\\p{Ll}[\\p{L}-]*(?:e|en|er|es|em))?"
            + "(?:\\s+[\\p{Lu}\\d][\\p{L}\\d&.'’-]*)+"
            + "|[Ss]o\\s+(?:der|die|das)?\\s*[\\p{Lu}\\p{Ll}][\\p{L}\\d&.'’-]*\\.?[\\p{L}]*"
            + "|[Aa]ccording\\s+to(?:\\s+the)?(?:\\s+[\\p{Lu}\\d][\\p{L}\\d&.'’-]*)+)");
    /** Words of a speaker that are no content: a role, a verb of saying. */
    private static final Set<String> SPEAKER_WORDS = new HashSet<String>(Arrays.asList("laut", "gemäß", "angaben",
            "hersteller", "herstellers", "anbieter", "anbieters", "händler", "händlers", "verband", "verbands",
            "verbandes", "quelle", "quellen", "angibt", "betont", "erklärt", "berichtet", "schreibt", "according",
            "states", "reports"));
    /** Words that set one part against another or limit it: a part with one says something else. */
    private static final Pattern CONTRAST = Pattern.compile("(?<![\\p{L}])(?iu:dagegen|hingegen|jedoch|aber|während"
            + "|anders|nicht|kein|keine|keinen|keinem|keiner|nur|lediglich|statt|sondern|gegensatz|außer|ohne"
            + "|whereas|however|but|not|only|unlike|except|without)(?![\\p{L}])");
    /** Words that carry no content of their own. */
    private static final Set<String> FUNCTION_WORDS = new HashSet<String>(Arrays.asList(
            "aber", "alle", "allem", "allen", "aller", "alles", "also", "auch", "beim", "bereits", "damit", "dabei",
            "dadurch", "dafür", "dann", "darauf", "daraus", "darin", "darüber", "dass", "davon", "dazu", "deren",
            "dessen", "denen", "denn", "diese", "diesem", "diesen", "dieser", "dieses", "doch", "dort", "durch",
            "eine", "einem", "einen", "einer", "eines", "etwa", "etwas", "falls", "für", "gegen", "haben", "hatte",
            "hatten", "hier", "ihre", "ihrem", "ihren", "ihrer", "ihres", "indem", "jede", "jedem", "jeden", "jeder",
            "jedes", "jedoch", "kann", "können", "könnte", "könnten", "mehr", "muss", "müssen", "nach", "noch",
            "oder", "sehr", "sein", "seine", "seinem", "seinen", "seiner", "seines", "sich", "sind", "sodass",
            "solche", "soll", "sollen", "sollte", "sowie", "sowohl", "über", "unter", "viele", "vielen", "wenn",
            "werden", "weil", "welche", "welchem", "welchen", "welcher", "welches", "wird", "wobei", "worden",
            "wurde", "wurden", "zudem", "zwischen", "zwar", "ebenfalls", "außerdem", "ebenso", "zugleich",
            "about", "after", "also", "among", "been", "being", "between", "both", "could", "does", "each", "from",
            "have", "having", "into", "more", "most", "must", "other", "over", "shall", "should", "such", "than",
            "that", "their", "them", "then", "there", "these", "they", "this", "those", "through", "under", "were",
            "what", "when", "where", "which", "while", "will", "with", "within", "would", "your"));
    /** A content word has at least this many letters. */
    static final int CONTENT_LETTERS = 4;
    /** The share of a later part's content words that earlier parts of the sentence hold for it to restate them. */
    public static final int RESTATE_PERCENT = 50;

    /**
     * ", so n-tv.de an," and the like: the tag of a speaker ("so n-tv.de") run into a separable verb of saying
     * ("gibt … an").
     */
    private static final Pattern TAG_WITH_PARTICLE = Pattern.compile(",\\s*so\\s+"
            // the first word after "so" is no verb: a whole clause ("so gibt der Hersteller an", "so fallen Kosten
            // an") is grammatical
            + "(?!(?!(?:der|die|das|den|dem|des)\\s)\\p{Ll}+\\s)"
            + "(?:[^\\s,;\\[\\]]+\\s+){1,3}?(?:an|aus|fest|hin|hervor|mit|dar)\\s*(?=[,.;:!?]|$)");
    /**
     * A subordinate clause at the start of a sentence; "Während", "Da" and "Damit" are left out, they open main
     * clauses too.
     */
    private static final Pattern SUBORDINATE = Pattern.compile("^(?:Obwohl|Weil|Nachdem|Indem|Falls|Sobald|Bevor"
            + "|Sofern|Solange|Wenn|Dass|Ob)\\s+([^,\\[]+)");
    /** Finite verbs a clause can end in that {@link #finite} does not know by their ending. */
    private static final Set<String> AUXILIARIES = new HashSet<String>(Arrays.asList("ist", "sind", "war", "waren",
            "hat", "haben", "hatte", "hatten", "wird", "werden", "wurde", "wurden", "kann", "können", "konnte",
            "konnten", "muss", "müssen", "musste", "mussten", "darf", "dürfen", "soll", "sollen", "sollte", "sollten",
            "will", "wollen", "mag", "möchte", "möchten", "gibt", "gilt", "geht", "sei", "seien", "wäre", "wären"));
    private static final Set<String> ARTICLES = new HashSet<String>(Arrays.asList("der", "die", "das", "den", "dem",
            "des", "ein", "eine", "einen", "einem", "einer", "eines"));
    /** Lowercase words with a verb's ending that are no finite verb. */
    private static final Set<String> NO_FINITE = new HashSet<String>(Arrays.asList("nicht", "jetzt", "meist",
            "erst", "selbst", "bereits", "zuletzt", "zunächst", "sicherlich", "mindestens", "höchstens", "spätestens",
            "frühestens", "längst", "zuerst", "zwischen", "neben", "gegen", "wegen", "oben", "unten", "innen",
            "außen", "binnen", "eben", "daneben", "dagegen", "deswegen", "seitens", "trotzdem", "gestern", "morgen",
            "allen", "vielen", "beiden", "anderen", "weiteren", "einigen", "meisten", "unseren", "ihren", "seinen",
            "diesen", "jenen", "welchen", "solchen", "manchen", "keinen", "deren", "denen", "insbesondere",
            "vorwiegend", "überwiegend", "entsprechend", "abhängig", "unabhängig", "bestehenden", "geltenden",
            "seit", "laut", "statt", "anstatt", "samt", "entgegen", "direkt", "erneut", "insgesamt", "derzeit",
            "zusammen", "inzwischen", "einen", "selten", "sofort", "vielleicht", "leicht", "recht", "zumindest",
            "weiterhin", "mittlerweile", "zunehmend", "ausreichend", "jeweils", "monatlich", "jährlich", "täglich"));

    private TextShape() {
    }

    /**
     * Whether a sentence refers back to the one before it in any way ({@link #POINTS_BACK},
     * {@link #POINTS_BACK_INSIDE}): it keeps that one in the book, and it cannot open a section.
     */
    public static boolean pointsBack(String sentence) {
        return pointsBack(sentence, true);
    }

    /**
     * {@link #pointsBack(String)} for a book of the language: an English book is asked for its own words ("This",
     * "these", "such"), not the German ones, since "dies" is an English verb.
     */
    public static boolean pointsBack(String sentence, boolean german) {
        String t = sentence == null ? "" : sentence;
        if (!german) {
            return POINTS_BACK_ENGLISH.matcher(t).find() || pointsAt(t, BACK_WORD_ENGLISH);
        }
        return POINTS_BACK.matcher(t).find() || pointsAt(t, BACK_WORD);
    }

    /**
     * Whether a sentence points back plainly ({@link #POINTS_BACK}, {@link #POINTS_BACK_PLAINLY}): without the
     * sentence before it, it says "this" of another one, so it goes out of the book with it.
     */
    public static boolean pointsBackPlainly(String sentence) {
        String t = sentence == null ? "" : sentence;
        return POINTS_BACK.matcher(t).find() || pointsAt(t, BACK_WORD_PLAIN);
    }

    /**
     * Whether one of the pointing words stands before the first comma and points back: not "dabei" or "dadurch" that
     * announce the clause after the comma ({@link #ANNOUNCED}), not "solche" or "derartige" before a relative clause
     * ({@link #RELATIVE}).
     */
    private static boolean pointsAt(String sentence, Pattern words) {
        int comma = sentence.indexOf(',');
        Matcher word = words.matcher(comma < 0 ? sentence : sentence.substring(0, comma));
        while (word.find()) {
            String found = word.group().toLowerCase(Locale.ROOT);
            String rest = sentence.substring(word.end());
            if ((found.equals("dabei") || found.equals("dadurch")) && ANNOUNCED.matcher(rest).find()) {
                continue;
            }
            if ((found.startsWith("solch") || found.startsWith("derartig")) && RELATIVE.matcher(rest).find()) {
                continue;
            }
            return true;
        }
        return false;
    }

    /**
     * Whether a sentence says one statement several times, once per source: of its parts that end in a marker, a later
     * one has {@link #CONTENT_LETTERS}-letter content words of its own, at least half of them ({@link #RESTATE_PERCENT})
     * already said by the parts before, no figure the parts before lack (a number as a word counts: "drei"), and no
     * word in it or before it that sets the parts against each other ("dagegen", "nicht", "nur", "Während"). Who
     * speaks is no content ("laut Regional-Photovoltaik").
     */
    public static boolean restates(String sentence) {
        List<String> parts = parts(sentence);
        if (parts.size() < 2) {
            return false;
        }
        Set<String> earlier = new LinkedHashSet<String>();
        Set<String> earlierFigures = new HashSet<String>();
        // a contrast anywhere before sets the parts against each other ("Während … [1], … [2]")
        boolean contrast = false;
        for (int i = 0; i < parts.size(); i++) {
            String part = parts.get(i);
            Set<String> content = content(part);
            Set<String> figures = figures(part);
            contrast |= CONTRAST.matcher(part).find();
            if (i > 0 && !content.isEmpty() && earlierFigures.containsAll(figures) && !contrast) {
                int held = 0;
                for (String word : content) {
                    held += occurs(word, earlier) ? 1 : 0;
                }
                if (held > 0 && held * 100 >= RESTATE_PERCENT * content.size()) {
                    return true;
                }
            }
            earlier.addAll(content);
            earlierFigures.addAll(figures);
        }
        return false;
    }

    /**
     * Whether a German sentence runs two constructions into one: the tag of a speaker with the particle of a verb of
     * saying (", so n-tv.de an,"), or a subordinate clause at its start whose verb stands second with more words behind
     * it ("Obwohl der Vermieter verweigert die Zustimmung nur selten, …").
     */
    public static boolean blended(String sentence) {
        String t = sentence == null ? "" : MARKER.matcher(sentence).replaceAll(" ").trim();
        if (TAG_WITH_PARTICLE.matcher(t).find()) {
            return true;
        }
        Matcher clause = SUBORDINATE.matcher(t);
        if (!clause.find()) {
            return false;
        }
        String[] words = clause.group(1).trim().split("\\s+");
        String last = words[words.length - 1].replaceAll("[^\\p{L}]", "");
        if (finite(last) || AUXILIARIES.contains(last)) {
            // the clause ends in its verb, as a subordinate clause does ("Wenn die Anlage seit 2024 betrieben wird")
            return false;
        }
        // the verb, an article, a noun and at least one word more before the comma
        for (int j = 2; j + 3 < words.length; j++) {
            if (finite(words[j]) && ARTICLES.contains(words[j + 1])) {
                for (int k = j + 2; k < words.length - 1; k++) {
                    if (Character.isUpperCase(words[k].codePointAt(0))) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** The parts of a sentence that end in a marker group; the words after the last group are none. */
    static List<String> parts(String sentence) {
        List<String> out = new ArrayList<String>();
        if (sentence == null) {
            return out;
        }
        Matcher marker = MARKER.matcher(sentence);
        int at = 0;
        while (marker.find()) {
            out.add(sentence.substring(at, marker.start()));
            at = marker.end();
        }
        return out;
    }

    /** The content words of a part, lower case, without who speaks. */
    static Set<String> content(String part) {
        String plain = SPEAKER.matcher(part).replaceAll(" ");
        Set<String> out = new LinkedHashSet<String>();
        for (String word : NOT_A_WORD.split(plain.toLowerCase(Locale.ROOT))) {
            if (word.length() >= CONTENT_LETTERS && !FUNCTION_WORDS.contains(word) && !SPEAKER_WORDS.contains(word)
                    && word.codePoints().allMatch(Character::isLetter)) {
                out.add(word);
            }
        }
        return out;
    }

    private static Set<String> figures(String part) {
        Set<String> out = new HashSet<String>();
        Matcher figure = FIGURE.matcher(part);
        while (figure.find()) {
            out.add(figure.group());
        }
        for (String word : NOT_A_WORD.split(part.toLowerCase(Locale.ROOT))) {
            if (NUMBER_WORD.matcher(word).matches() && !NO_NUMBER_WORD.matcher(word).matches()) {
                out.add(word);
            }
        }
        return out;
    }

    private static boolean finite(String word) {
        String w = word.replaceAll("[^\\p{L}]", "");
        if (w.length() < 4 || !Character.isLowerCase(w.codePointAt(0)) || NO_FINITE.contains(w)) {
            return false;
        }
        return w.endsWith("t") || w.endsWith("en") || w.endsWith("ern") || w.endsWith("eln");
    }

    private static boolean occurs(String word, Set<String> words) {
        if (words.contains(word)) {
            return true;
        }
        for (String other : words) {
            if (sameWord(word, other)) {
                return true;
            }
        }
        return false;
    }

    /** Two forms of one word: the longer adds at most three letters to the shorter, which has five or more. */
    static boolean sameWord(String a, String b) {
        String shorter = a.length() <= b.length() ? a : b;
        String longer = a.length() <= b.length() ? b : a;
        return shorter.length() >= 5 && longer.length() - shorter.length() <= 3 && longer.startsWith(shorter);
    }
}
