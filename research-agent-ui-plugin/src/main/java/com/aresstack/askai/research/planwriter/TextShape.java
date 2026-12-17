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
            + "|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|million|billion|one|eins)");
    /**
     * The article that is the number one in a range or a list of figures ("bei einem bis fünf Jahren", "ein oder zwei
     * Module"); not the article before a noun ("eines Balkonkraftwerks").
     */
    private static final Pattern ONE = Pattern.compile("(?<![\\p{L}])(?iu:ein|eine|einem|einen|einer|eines)"
            + "\\s+(?:bis|oder|und|-|–)\\s");
    /** The article before a noun: the number one where a part before counts the same noun ("zwei Module", "ein Modul"). */
    private static final Pattern ONE_BEFORE = Pattern.compile("(?<![\\p{L}])(?iu:ein|eine|einem|einen|einer|eines)"
            + "\\s+(\\p{Lu}\\p{Ll}+)");
    /** A figure before a noun: "zwei Module", "800 Watt". */
    private static final Pattern COUNTED = Pattern.compile("(?<![\\p{L}\\d])(?:\\d+(?:[.,]\\d+)*|\\p{Ll}+)\\s+"
            + "(\\p{Lu}\\p{Ll}+)");
    private static final Pattern NO_NUMBER_WORD = Pattern.compile("(?iu:(?:ein|und|sech|sieb)+)");

    /**
     * A demonstrative before a word for the text itself points at the text, not back: "Dieser Abschnitt behandelt die
     * Rechte von Mietern …", "In diesem Kapitel …" (the run of 11.12.2026 opened two sections so). Such a sentence
     * announces its section; it refers to nothing before it.
     */
    private static final Pattern SELF = Pattern.compile("(?<![\\p{L}\\p{N}-])(?:[Ii]n\\s+)?[Dd]ies(?:e|er|es|em|en)\\s+"
            // not "Teil" or "Beitrag": "Dieser Teil der Anlage", "Dieser Beitrag wird monatlich fällig" point back
            + "(?:Abschnitt|Abschnitts|Unterabschnitt|Unterabschnitts|Kapitel|Kapitels)(?![\\p{L}\\p{N}-])");
    /** A sentence that opens so points back at the one before it. */
    public static final Pattern POINTS_BACK = Pattern.compile(
            "^[\"'„“”»«(]*(?:Dies(?:e|er|es|em|en)?|Dabei|This|These)(?![\\p{L}\\p{N}])");
    /** The same in an English book: "This", "These", "Those", "Such" as its first word ("Such as" lists). */
    private static final Pattern POINTS_BACK_ENGLISH = Pattern.compile(
            "^[\"'“”(]*(?:(?:This|These)" + "(?!\\s+(?:year|years|month|months|week|weeks|day|days|morning|evening"
            + "|century|decade|time)(?![\\p{L}]))|Those(?!\\s+(?:who|which|that|of)(?![\\p{L}]))"
            + "|Such(?!\\s+as(?![\\p{L}])))(?![\\p{L}\\p{N}])");
    /** What the start of an English book's sentence points back with plainly: "This", "These". */
    private static final Pattern POINTS_BACK_ENGLISH_PLAINLY = Pattern.compile(
            "^[\"'“”(]*(?:This|These)(?!\\s+(?:year|years|month|months|week|weeks|day|days|morning|evening"
            + "|century|decade|time)(?![\\p{L}]))(?![\\p{L}\\p{N}])");
    /** Words only a German sentence has: a sentence without them is not asked for German pointing words. */
    private static final Pattern GERMAN = Pattern.compile("(?<![\\p{L}])(?:der|das|den|dem|des|und|ist|sind|wird"
            + "|werden|nicht|eine|einen|einem|auch|sich|für|mit|von|zu|auf|bei|oder)(?![\\p{L}])");
    /** Words only an English sentence has. */
    private static final Pattern ENGLISH = Pattern.compile("(?<![\\p{L}])(?:the|and|of|is|are|was|were|with|for"
            + "|to|on|by|that|which|if|when|its|their|can|may|must)(?![\\p{L}])");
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
            + "|years|month|months|week|weeks|day|days|morning|evening|century|decade|time)(?![\\p{L}]))|[Tt]hese"
            // "those who …", "those of …", "than those": they say whom they mean
            + "|(?<!than\\s)[Tt]hose(?!\\s+(?:who|which|that|of)(?![\\p{L}]))"
            + "|[Ss]uch(?!\\s+as(?![\\p{L}])))(?![\\p{L}\\p{N}-])");
    /**
     * After "dabei" or "dadurch": the clause they announce ("hilft dabei, Kabel zu prüfen", "dadurch gekennzeichnet,
     * dass …"). The word then points forward, not back.
     */
    private static final Pattern ANNOUNCED = Pattern.compile("^(?:\\s+\\p{Ll}+)?\\s*,\\s*(?:(?:dass|ob|indem)"
            + "(?![\\p{L}])"
            // an infinitive with "zu" that closes the clause, not one of purpose ("um … zu", "ohne … zu"): "Kabel zu
            // prüfen", "Verschattung auszugleichen"
            + "|(?!(?:um|ohne|anstatt|statt)\\s)[^,;:]*(?:(?<![\\p{L}])zu\\s+\\p{Ll}+n|\\p{Ll}+zu\\p{Ll}{2,}"
            + "(?:en|ern|eln))\\s*(?:\\[[^\\]]*\\]\\s*)?(?:[,.;:!?]|$))");
    /**
     * "dadurch" inside a clause with "dass" or "indem" after the comma: the correlative ("kann dadurch erreicht werden,
     * dass …", "unterscheiden sich dadurch von …, dass …"); not where "so", "derart" or "es" own the clause ("steigt
     * dadurch so stark, dass …").
     */
    private static final Pattern CORRELATIVE = Pattern.compile("^(?:(?!(?:so|derart|dermaßen|es|zu|genug)(?![\\p{L}]))"
            + "[^,.;:])*,\\s*(?:dass|indem)(?![\\p{L}])");
    /** The words that point back plainly on their own, without a noun: what may go with a sentence across a paragraph. */
    private static final Pattern BARE_BACK_WORD = Pattern.compile(
            "^[^,]*(?<![\\p{L}\\p{N}-])(?:[Dd]ies|[Dd]abei|[Hh]ierbei|[Dd]adurch)(?![\\p{L}\\p{N}-])"
                    + "|^[\"'“”(]*This(?![\\p{L}\\p{N}-])");
    /** An impersonal "es" before the comma: "Es ist dabei wichtig, …" points back ("in doing so"). */
    private static final Pattern IMPERSONAL = Pattern.compile("(?<![\\p{L}])[Ee]s(?![\\p{L}])");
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
    /** Words that set a part against the ones before: a part with one says something else. */
    private static final Pattern CONTRAST = Pattern.compile("(?<![\\p{L}])(?iu:dagegen|hingegen|jedoch|aber|während"
            + "|anders|statt|sondern|gegensatz|unterschied|wohingegen|wogegen|demgegenüber|whereas|however|but|unlike"
            + "|while|whilst|contrast|instead)(?![\\p{L}])");
    /** Words that limit what a part says: a part with one the parts before lack says something else. */
    private static final Pattern LIMIT = Pattern.compile("(?<![\\p{L}])(?iu:nur|lediglich|außer|ohne|only|except"
            + "|without)(?![\\p{L}])");
    /** A negation: a part with one and a part without say opposite things, whichever comes first. */
    private static final Pattern NEGATION = Pattern.compile("(?<![\\p{L}])(?iu:nicht|kein|keine|keinen|keinem|keiner"
            + "|keines|nie|niemals|not|no|never)(?![\\p{L}])");
    /** A comparison after a marker: "einen höheren Wirkungsgrad [1] als polykristalline Module [2]". */
    private static final Pattern COMPARED = Pattern.compile("^\\s*(?iu:als|than)(?![\\p{L}])");
    /** A noun: a word in capitals that does not open the part. */
    private static final Pattern NOUN = Pattern.compile("(?<![\\p{L}\\d])\\p{Lu}\\p{Ll}[\\p{L}-]*");
    /**
     * The start of a sentence that sets its parts against each other: a clause of contrast ("Während ein Gerät …
     * [1], …", "Whereas …"), or a limit ("Ohne Speicher … [1], mit Speicher … [2]"); not "Während des Betriebs
     * wandelt …", where "während" is a preposition.
     */
    private static final Pattern OPENS_CONTRAST = Pattern.compile("^[\"'„“(]*(?:(?:Während|While|Whilst|Whereas"
            + "|Unlike|Anders\\s+als|Im\\s+Gegensatz)(?!\\s+(?:des|der|dem|eines|einer|einem)\\s+\\p{Lu}\\p{L}*\\s+\\p{Ll})"
            + "|Ohne|Nur|Nicht|Kein|Keine|Lediglich|Without|Only|Not)(?![\\p{L}])");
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
            + "(?!(?!(?:der|die|das|den|dem|des|ein|eine|einen|einem|einer|eines|einige|einigen|viele|vielen|mehrere"
            + "|mehreren)\\s)\\p{Ll}+\\s)"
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
            "will", "wollen", "mag", "möchte", "möchten", "gibt", "gilt", "geht", "sei", "seien", "wäre", "wären",
            "würde", "würden", "könnte", "könnten", "müsste", "müssten", "dürfte", "dürften", "wollte", "wollten",
            "durfte", "durften", "möge", "mochte", "hätte", "hätten"));
    private static final Set<String> ARTICLES = new HashSet<String>(Arrays.asList("der", "die", "das", "den", "dem",
            "des", "ein", "eine", "einen", "einem", "einer", "eines"));
    /** The endings of an adjective or an adverb that ends like a verb: "effizient", "konstant", "aktuell". */
    private static final Pattern ADJECTIVE_END = Pattern.compile("(?:zient|ent|ant|ell|haft|ig|lich|isch|bar|sam|iv)$");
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
            "weiterhin", "mittlerweile", "zunehmend", "ausreichend", "jeweils", "monatlich", "jährlich", "täglich",
            "fast", "fest", "konkret", "seinerzeit", "nebst", "sonst", "meisten", "letzten", "ersten", "besten",
            "neuesten", "weitesten", "höchsten", "spätesten", "frühesten", "bewusst", "gezielt", "dauerhaft",
            "permanent", "konstant", "explizit", "überhaupt", "korrekt", "exakt", "perfekt", "kompakt", "effizient",
            "intelligent", "transparent", "relevant", "gesamt", "sanft", "oft", "stets", "gern", "gerne", "ungern",
            "meistens", "wenigstens", "zuverlässig", "vorab", "bislang", "bisher", "komplett", "extrem", "massiv"));

    private TextShape() {
    }

    /**
     * Whether a sentence refers back to the one before it in any way ({@link #POINTS_BACK},
     * {@link #POINTS_BACK_INSIDE}): it keeps that one in the book, and it cannot open a section.
     */
    public static boolean pointsBack(String sentence) {
        return pointsBack(sentence, !english(sentence));
    }

    /** Whether a sentence is English: it has English words and none that only German has. */
    static boolean english(String sentence) {
        String t = sentence == null ? "" : sentence;
        return !GERMAN.matcher(t).find() && ENGLISH.matcher(t).find();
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
        t = SELF.matcher(t).replaceAll("").trim();
        return POINTS_BACK.matcher(t).find() || pointsAt(t, BACK_WORD);
    }

    /**
     * Whether a sentence points back plainly ({@link #POINTS_BACK}, {@link #POINTS_BACK_PLAINLY}): without the
     * sentence before it, it says "this" of another one, so it goes out of the book with it.
     */
    public static boolean pointsBackPlainly(String sentence) {
        String t = sentence == null ? "" : sentence;
        if (english(t)) {
            // "dies" is an English verb
            return POINTS_BACK_ENGLISH_PLAINLY.matcher(t).find();
        }
        return POINTS_BACK.matcher(t).find() || pointsAt(t, BACK_WORD_PLAIN);
    }

    /**
     * Whether a sentence points back plainly with a word that names nothing itself ("Dies", "Dabei", "dadurch", not
     * "Diese Systeme"): across a paragraph break only such a sentence goes with the one before it, since a
     * demonstrative with its noun at the head of a paragraph mostly takes up what the section is about.
     */
    public static boolean pointsBackBare(String sentence) {
        String t = sentence == null ? "" : sentence;
        return pointsBackPlainly(t) && BARE_BACK_WORD.matcher(t).find();
    }

    /**
     * Whether one of the pointing words stands before the first comma and points back: not "dabei" or "dadurch" that
     * announce the clause after the comma right behind them or their verb ({@link #ANNOUNCED}: "hilft dabei, … zu
     * prüfen", "dadurch gekennzeichnet, dass"), not "solche" or "derartige" before a relative clause
     * ({@link #RELATIVE}).
     */
    private static boolean pointsAt(String sentence, Pattern words) {
        int comma = sentence.indexOf(',');
        Matcher word = words.matcher(comma < 0 ? sentence : sentence.substring(0, comma));
        while (word.find()) {
            String found = word.group().toLowerCase(Locale.ROOT);
            String rest = sentence.substring(word.end());
            boolean impersonal = IMPERSONAL.matcher(sentence.substring(0, word.start())).find();
            if ((found.equals("dabei") || found.equals("dadurch")) && ANNOUNCED.matcher(rest).find() && !impersonal) {
                continue;
            }
            // inside the clause, not its first word: "kann dadurch erreicht werden, dass …"
            if (found.equals("dadurch") && !impersonal && sentence.substring(0, word.start()).codePoints()
                    .anyMatch(Character::isLetter) && CORRELATIVE.matcher(rest).find()) {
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
     * already said by the parts before, no figure the parts before lack (a number as a word counts: "drei"), no word
     * in it that sets it against them ("dagegen", "aber", "while"), no limit the parts before lack ("nicht", "nur",
     * "ohne"), and the sentence does not open with a contrast or a limit ("Während ein …", "Ohne Speicher …"). Who
     * speaks is no content ("laut Regional-Photovoltaik").
     */
    public static boolean restates(String sentence) {
        List<String> parts = parts(sentence);
        if (parts.size() < 2) {
            return false;
        }
        // a sentence that opens with a contrast or a limit sets its parts against each other ("Während … [1], … [2]")
        if (OPENS_CONTRAST.matcher(sentence).find()) {
            return false;
        }
        List<Set<String>> contents = new ArrayList<Set<String>>();
        List<Set<String>> figures = new ArrayList<Set<String>>();
        List<Set<String>> limits = new ArrayList<Set<String>>();
        List<Set<String>> negations = new ArrayList<Set<String>>();
        Set<String> counted = new HashSet<String>();
        for (String part : parts) {
            String plain = SPEAKER.matcher(part).replaceAll(" ");
            Set<String> its = figures(part);
            if (ONE.matcher(plain).find()) {
                // "bei einem bis fünf Jahren": the article is the number one
                its.add("1");
            }
            Matcher one = ONE_BEFORE.matcher(plain);
            while (one.find()) {
                // "zwei Module [1], ein Modul [2]": the article counts the noun a part before counted
                if (occurs(one.group(1).toLowerCase(Locale.ROOT), counted)) {
                    its.add("1");
                }
            }
            Matcher count = COUNTED.matcher(plain);
            while (count.find()) {
                String before = plain.substring(count.start()).split("\\s+")[0].toLowerCase(Locale.ROOT);
                if (FIGURE.matcher(before).matches() || NUMBER_WORD.matcher(before).matches()
                        && !NO_NUMBER_WORD.matcher(before).matches()) {
                    counted.add(count.group(1).toLowerCase(Locale.ROOT));
                }
            }
            contents.add(content(part));
            figures.add(its);
            limits.add(words(LIMIT, part));
            negations.add(words(NEGATION, part));
        }
        for (int i = 1; i < parts.size(); i++) {
            String part = parts.get(i);
            Set<String> content = contents.get(i);
            if (content.isEmpty() || CONTRAST.matcher(part).find() || COMPARED.matcher(part).find()) {
                continue;
            }
            String head = head(SPEAKER.matcher(part).replaceAll(" "));
            for (int j = 0; j < i; j++) {
                // a negation on one side only says the opposite; a limit the earlier part lacks says something else
                if (!negations.get(j).equals(negations.get(i)) || !limits.get(j).containsAll(limits.get(i))
                        || !figures.get(j).containsAll(figures.get(i))) {
                    continue;
                }
                Set<String> earlier = contents.get(j);
                int held = 0;
                for (String word : content) {
                    held += occurs(word, earlier) ? 1 : 0;
                }
                int fresh = 0;
                for (String noun : nouns(SPEAKER.matcher(part).replaceAll(" "))) {
                    fresh += content.contains(noun) && !occurs(noun, earlier) ? 1 : 0;
                }
                boolean same = held > 0 && held * 100 >= RESTATE_PERCENT * content.size()
                        // its noun is one said before: "das Herzstück des Balkonkraftwerks" after "das Herzstück der
                        // Anlage", not "die Weste misst die Temperatur" after "die Smartwatch misst den Puls"
                        && (head.isEmpty() || occurs(head, earlier))
                        // and it brings at most one noun of its own, or the same figure with two words said before
                        && (fresh <= 1 || !figures.get(i).isEmpty() && held >= 2);
                if (same) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a later sentence says the statement of an earlier one again (A19 of the closing run, 12.12.2026: section
     * 2.1 of book A said "die Anmeldung beim Netzbetreiber entfällt" six times in a row, once per source): of their
     * {@link #CONTENT_LETTERS}-letter content words, who speaks, a negation and "seit" aside, they share at least two,
     * and at least half of those of the shorter one ({@link #RESTATE_PERCENT}); a word counts as shared in another
     * form ({@link #sameWord}) or as the end of a compound ("Meldung" in "Anmeldung"). Figures do not differ where
     * both give some: they share one. A later sentence that sets itself against the earlier ("Im Gegensatz …",
     * "dagegen", "aber") says something else.
     */
    public static boolean sameStatement(String earlier, String later) {
        if (earlier == null || later == null) {
            return false;
        }
        String a = MARKER.matcher(earlier).replaceAll(" ");
        String b = MARKER.matcher(later).replaceAll(" ");
        if (OPENS_CONTRAST.matcher(b.trim()).find() || CONTRAST.matcher(SPEAKER.matcher(b).replaceAll(" ")).find()) {
            return false;
        }
        // the words of a negation or an absence are left out of the words compared, so that "entfällt" and "nicht
        // mehr nötig" say one thing; a sentence that denies what the other states is another statement (the review
        // of 12.12.2026)
        if (negative(a) != negative(b)) {
            return false;
        }
        Set<String> first = core(a);
        Set<String> second = core(b);
        if (first.isEmpty() || second.isEmpty()) {
            return false;
        }
        Set<String> figuresA = figures(a);
        Set<String> figuresB = figures(b);
        if (!figuresA.isEmpty() && !figuresB.isEmpty()) {
            Set<String> both = new HashSet<String>(figuresA);
            both.retainAll(figuresB);
            if (both.isEmpty()) {
                return false;
            }
        }
        int shared = 0;
        for (String word : second) {
            for (String other : first) {
                if (word.equals(other) || sameWord(word, other) || compoundEnd(word, other)) {
                    shared++;
                    break;
                }
            }
        }
        return shared >= 2 && shared * 100 >= RESTATE_PERCENT * Math.min(first.size(), second.size());
    }

    /**
     * The words that turn what a sentence says: a negation ("nicht", "kein", "ohne"; not "nicht nur", "not only"), or
     * a word that says something is not there or no longer holds ("entfällt", "abgeschafft", "befreit"; not
     * "entfällt auf", a share).
     */
    private static final Pattern POLAR = Pattern.compile("(?<![\\p{L}-])(?iu:nicht(?!\\s+(?:nur|allein|bloß|bloss)"
            + "(?![\\p{L}]))|kein|keine|keinen|keinem|keiner|keines|nie|niemals|nichts|weder|ohne|not(?!\\s+only"
            + "(?![\\p{L}]))|no|never|nothing|neither|without|entfällt|entfallen|entfiel|entfielen|wegfällt|wegfallen"
            + "|wegfiel|abgeschafft|aufgehoben|befreit|exempt|abolished|waived)(?![\\p{L}-])");
    /** A word of {@link #POLAR} that says something is gone. */
    private static final Pattern GONE = Pattern.compile("(?iu)entf.*");
    /** "entfällt auf", "Auf … entfallen": a share, not an absence. */
    private static final Pattern SHARE = Pattern.compile("(?iu)^\\s*auf\\s");

    /**
     * Whether a sentence turns what it says an odd number of times ({@link #POLAR}): "entfällt" and "nicht mehr nötig"
     * deny, "entfällt nicht" does not ({@link #sameStatement}).
     */
    private static boolean negative(String sentence) {
        int turns = 0;
        Matcher polar = POLAR.matcher(sentence);
        while (polar.find()) {
            boolean share = GONE.matcher(polar.group()).matches() && (SHARE.matcher(sentence).find()
                    || sentence.substring(polar.end()).matches("(?is)\\s+auf(?![\\p{L}]).*"));
            turns += share ? 0 : 1;
        }
        return turns % 2 == 1;
    }

    /** The content words of a sentence without a negation and "seit" ({@link #sameStatement}). */
    private static Set<String> core(String sentence) {
        Set<String> out = content(sentence);
        out.removeIf(word -> NEGATION.matcher(word).matches() || "seit".equals(word) || "since".equals(word));
        return out;
    }

    /** One word is the end of the other, a compound, with at least six letters: "meldung" of "anmeldung". */
    private static boolean compoundEnd(String a, String b) {
        String shorter = a.length() <= b.length() ? a : b;
        String longer = a.length() <= b.length() ? b : a;
        return shorter.length() >= 6 && longer.length() > shorter.length() && longer.endsWith(shorter);
    }

    /** The nouns of a part, lower case. */
    private static Set<String> nouns(String part) {
        Set<String> out = new LinkedHashSet<String>();
        Matcher noun = NOUN.matcher(part);
        while (noun.find()) {
            out.add(noun.group().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** The first noun of a part, lower case: what it speaks of; {@code ""} when it has none. */
    private static String head(String part) {
        Matcher noun = NOUN.matcher(part);
        while (noun.find()) {
            String word = noun.group().toLowerCase(Locale.ROOT);
            if (word.length() >= CONTENT_LETTERS && !FUNCTION_WORDS.contains(word) && !SPEAKER_WORDS.contains(word)) {
                return word;
            }
        }
        return "";
    }

    private static Set<String> words(Pattern pattern, String part) {
        Set<String> out = new HashSet<String>();
        Matcher m = pattern.matcher(part);
        while (m.find()) {
            out.add(m.group().toLowerCase(Locale.ROOT));
        }
        return out;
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
        if (AUXILIARIES.contains(last) || preterite(last) || finite(last) && !ADJECTIVE_END.matcher(last).find()) {
            // the clause ends in its verb, as a subordinate clause does ("Wenn die Anlage seit 2024 betrieben wird",
            // "Weil der Betreiber fast den gesamten Strom selbst verbrauchte"); a verb of the present at the end is
            // not asked for, an adjective ends so as often ("effizient", "ungern")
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

    /** A verb of the past at the end of a clause: "verbrauchte", "einreichten"; not an adverb ("selten"). */
    private static boolean preterite(String word) {
        return word.length() >= 5 && Character.isLowerCase(word.codePointAt(0)) && !NO_FINITE.contains(word)
                && (word.endsWith("te") || word.endsWith("ten"));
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
