package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.planwriter.VisibleAttribution;
import com.aresstack.askai.research.runtime.writer.CitationValidator;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * How a book names who speaks, put right in the finished text ({@link BookRunExport}), paragraph by paragraph and
 * without a model call. The writer names the speaker in every sentence that takes a claim from a source with an
 * interest of its own, as it is asked to; the book run of 9.12.2026 showed what that reads like: "Nach Angaben des
 * Herstellers Android …" seven sentences in a row, a role word before the name also where the source makes nothing,
 * and a nameless "nach Angaben des Herstellers" beside it. Three rules for a German book, each only where it is
 * sure:
 * <ul>
 * <li>a role word before a name of a source the sentence cites goes: "des Herstellers Compdocs" becomes "von
 * Compdocs", "der Hersteller Compdocs" becomes "Compdocs", "nach Angaben der Hersteller Compdocs und Univio" becomes
 * "nach Angaben von Compdocs und Univio". It stays where a relative clause hangs on it ("durch den Hersteller
 * Omniwot ergänzt, der betont"): without the role word the pronoun would have no noun;</li>
 * <li>"nach Angaben des Herstellers" without a name gets the name, when the sentence cites exactly one source with an
 * interest of its own, its verb follows the role word directly (after "des Herstellers der Smartwatch" the name
 * would stand for the wrong word) and the sentence does not use the name as a word of its own ("nach Angaben von
 * Betriebsrat hat der Betriebsrat" would make the works council the speaker);</li>
 * <li>a name taken from the address is written as the publisher writes it, when the letters are the same ("Hrtime"
 * becomes "HRTime").</li>
 * </ul>
 * No rule takes a name out. A former fourth rule put "Demnach" in place of every second opener of the same speaker;
 * the books of 11.12.2026 printed a maker's claim behind it as if the author drew the conclusion ("Demnach steigert
 * eine höhere Modulleistung den Jahresertrag"), a percentage in such a sentence kept neither the name nor a bracket,
 * and the sentence check and the report never saw the sentence that way. The writer now puts the speaker after the
 * verb or at the end of the sentence.
 * A fourth rule holds in a German and in an English book ({@link #withFigureNote}): a percentage that rests on one
 * source which is not of the first tier ({@link SourceTiers}) says whose figure it is, in a fixed bracket before the
 * marker: "um 40 % senkte (Angabe von baumeister.de) [8]". The book of 10.12.2026 printed its only two figures of
 * effect, 40 % from a magazine and 41 % from a post on a network, as plain facts; the rule labels such a figure, it
 * does not verify it. {@link #figureNotes()} counts the brackets for the run's report.
 *
 * <p>The names come from the sources of the run (address, rated publisher), never from a list. The text changes after
 * the sentence check, so only the export applies it: the written sections and the mission report keep the sentences
 * as they were judged. A book in another language than German or English gets the English bracket and nothing else.
 */
final class AttributionStyle {

    /** What the style knows of one cited source. */
    static final class Source {
        private final String name;
        private final String spelling;
        private final List<String> names;
        private final boolean ownInterest;
        private final int tier;
        private final String label;
        private final List<String> mentions;
        /** The publisher as the source list prints it, {@code ""} when it has none. */
        private final String publisher;
        /** The address of the source. */
        private final String url;
        /** The name the book gives the source instead of its site's own name ({@link SourceNames}), else {@code ""}. */
        private final String renamed;
        /** The texts of the source's passages the book cites so far: what the source itself says and quotes. */
        private final StringBuilder passages = new StringBuilder();

        /**
         * @param url         the address of the source; its site gives the name the writer was shown
         * @param publisher   the publisher as the source list prints it ({@link BookRunExport#publisher}), {@code ""}
         *                    when it has none or only its address
         * @param ownInterest whether the book attributes its claims (a maker, a seller, an association)
         * @param tier        the tier of the source by its kind ({@link SourceTiers#tierOf}), 1 the first
         */
        Source(String url, String publisher, boolean ownInterest, int tier) {
            this(url, publisher, ownInterest, tier, "");
        }

        /**
         * @param bookName the name the book gives the source ({@link SourceNames}); where it is not the site's own
         *                 name (the host of a site whose name is a word of the language), the book calls the source so
         */
        Source(String url, String publisher, boolean ownInterest, int tier, String bookName) {
            this.renamed = SourceNames.replaces(bookName, url) ? bookName.trim() : "";
            this.name = VisibleAttribution.nameOf(url);
            String given = publisher == null ? "" : publisher.trim();
            this.publisher = given;
            this.url = url == null ? "" : url.trim();
            // only a spelling, never another name: the letters must be the same; a legal form behind the publisher is
            // no part of the name ("Netze BW GmbH" spells netze-bw.de "Netze BW", not "Netze-Bw", round 5)
            String bare = LEGAL_FORM_BEHIND.matcher(given).replaceFirst("").trim();
            String spelled = letters(given).equals(letters(name)) ? given
                    : !bare.isEmpty() && letters(bare).equals(letters(name)) ? bare : "";
            this.spelling = !spelled.isEmpty() && !name.isEmpty() && !spelled.equals(name) ? spelled : "";
            Set<String> all = new LinkedHashSet<String>();
            for (String known : VisibleAttribution.namesOf(url)) {
                all.add(known);
            }
            all.add(name);
            all.add(given);
            all.add(renamed);
            all.remove("");
            List<String> sorted = new ArrayList<String>(all);
            Collections.sort(sorted, (a, b) -> b.length() - a.length());
            this.names = Collections.unmodifiableList(sorted);
            this.ownInterest = ownInterest;
            this.tier = tier;
            // the publisher without what stands in brackets behind it ("Matt Vanture (via LinkedIn)"); a source
            // without one is called by its host: a site's own name is often a word of the language ("Betriebsrat",
            // "Baumeister"), and "Angabe von Baumeister" would name a person
            int bracket = given.indexOf('(');
            String front = (bracket > 0 ? given.substring(0, bracket) : given).trim();
            this.label = !front.isEmpty() ? front : VisibleAttribution.hostOf(url);
            Set<String> said = new LinkedHashSet<String>(sorted);
            said.add(label);
            // the publisher's spelling of the site's name names the source as a speaker too: the book prints it
            // ({@link #shown}), so a repeated "laut Netze BW" is the same speaker as "netze-bw.de" (review of B8)
            said.add(spelling);
            said.remove("");
            this.mentions = Collections.unmodifiableList(new ArrayList<String>(said));
        }

        /**
         * The name a figure's bracket calls the source by ({@link AttributionStyle#withFigureNote}): its publisher as
         * the source list prints it, without a bracket behind it; its host when the list shows no publisher;
         * {@code ""} when neither is known.
         */
        String label() {
            return label;
        }

        /**
         * The name the book calls the source by: its site's own name, in the publisher's spelling when it has one; the
         * name the run gave it instead where that name is a word of the language.
         */
        String shown() {
            return !renamed.isEmpty() ? renamed : spelling.isEmpty() ? name : spelling;
        }

        /**
         * What the source list knows of the source, for a reader who weighs a name the style put in: the name the
         * book calls it by, its site's own name where that is another, its publisher, its address.
         */
        String describe() {
            StringBuilder out = new StringBuilder(shown());
            if (!name.isEmpty() && !name.equals(shown())) {
                out.append(" · eigener Name der Seite: ").append(name);
            }
            if (!publisher.isEmpty()) {
                out.append(" · Herausgeber: ").append(publisher);
            }
            return out.append(" · ").append(url).toString();
        }

        /** Takes the text of a passage of the source the book cites: what the source says, and whom it quotes. */
        void cites(String passageText) {
            if (passageText != null && !passageText.isEmpty() && passages.indexOf(passageText) < 0) {
                passages.append(passageText).append('\n');
            }
        }

        /**
         * The names by which a sentence may already name the source: its sites, its publisher, the name the book
         * gives it; not its site's own name where that is a word of the language ("ein Balkonkraftwerk" names no
         * site).
         */
        List<String> spokenNames() {
            List<String> out = new ArrayList<String>();
            for (String one : mentions) {
                // by its letters: "balkonkraftwerk" of the site's labels is that word too, the host is not
                if (renamed.isEmpty() || !letters(one).equals(letters(name))) {
                    out.add(one);
                }
            }
            return out;
        }
    }

    /** The words for a source with an interest of its own, as the writer's prompt and the check use them. */
    static final String ROLE = "(?:Hersteller|Anbieter|Händler|Verkäufer|Verband)";
    static final String ROLE_GENITIVE = "(?:Herstellers|Anbieters|Händlers|Verkäufers|Verbands|Verbandes)";
    /** What a speaker gives: "nach Angaben", "laut Darstellung". */
    static final String SAID = "(?:Angaben|Aussage|Aussagen|Auskunft|Darstellung|Einschätzung|Ansicht"
            + "|Auffassung)";
    private static final String NO_WORD_BEFORE = "(?<![\\p{L}\\d-])";
    private static final String NO_WORD_AFTER = "(?![\\p{L}\\d]|-[\\p{L}\\d])";
    /** {@link #NO_WORD_AFTER}, and no ending of a host behind: "balkonkraftwerk" of "balkonkraftwerk.blog" is none. */
    private static final String NO_HOST_AFTER = "(?![\\p{L}\\d]|[-.][\\p{L}\\d])";

    /**
     * "nach Angaben des Herstellers" and the word that follows, group 2: no name behind the role word. Whether the
     * word is the verb or an adverb, and not the start of an attribute of the role word ("der Smartwatch", "dieser
     * Geräte", "deutscher Ingenieure"), is asked of {@link #goesOn}.
     */
    private static final Pattern NAMELESS = Pattern.compile(NO_WORD_BEFORE + "((?:[Nn]ach|[Ll]aut)\\s+" + SAID
            + ")\\s+(?:des|eines)\\s+" + ROLE_GENITIVE + "(?=\\s+(\\p{Ll}\\p{L}*)" + NO_WORD_AFTER + ")");
    /** Adverbs that may stand between a nameless speaker and the rest of its sentence. */
    private static final Set<String> ADVERBS = new HashSet<String>(Arrays.asList("zudem", "auch", "außerdem",
            "jedoch", "allerdings", "bereits", "ferner", "zugleich", "hingegen", "dagegen", "somit", "daher"));
    /**
     * What may not follow a name that loses its role word: a relative clause on the role word, with nothing but small
     * words between the name and its comma ("den Hersteller Omniwot ergänzt, der betont"). A noun in between takes the
     * pronoun ("nennt den Spielrotationsvektor als einen Wert, der …"), then the role word may go.
     */
    private static final String NO_RELATIVE_CLAUSE = "(?!(?:\\s+\\p{Ll}[\\p{L}\\d-]*)*,\\s+(?:der|dessen|dem|den)\\s)";

    /** Small words that may follow a speaker and are no verb: the speaker's phrase goes on. */
    private static final Set<String> NO_VERB = new HashSet<String>(Arrays.asList("von", "vom", "in", "im", "an", "am",
            "den", "dem", "der", "des", "die", "das", "ein", "eine", "einen", "einem", "einer", "eines", "kein",
            "keinen", "sein", "seinen", "ihren", "diesen", "jenen", "allen", "vielen", "einigen", "anderen",
            "weiteren", "neben", "zwischen", "gegen", "wegen", "mit", "seit", "statt", "samt", "nicht", "erst",
            "selbst", "dort", "jetzt", "meist", "oft", "fast", "zuletzt", "man", "wenn", "denn", "dann", "schon",
            "nun", "eben", "laut", "soweit", "damit", "somit", "allein", "und", "oder", "sowie", "et", "bzw",
            "insgesamt", "bereits", "auch", "zudem", "jedoch", "aber", "heute", "deren", "denen", "dessen",
            "eigenen"));
    /** Finite verbs that do not end like one. */
    private static final Set<String> VERBS = new HashSet<String>(Arrays.asList("ist", "sind", "war", "waren", "hat",
            "kann", "muss", "darf", "soll", "will", "mag", "wird", "wurde", "gab", "lag", "kam", "stieg", "sank",
            "fiel", "ging", "stand", "blieb", "ließ", "gilt", "gibt"));

    /** A percentage in digits: "40 %", "41%", "99 Prozent", "5 percent", "5 per cent"; not the adjective "100%ig". */
    private static final Pattern FIGURE = Pattern.compile("\\d\\s*(?:%(?!\\p{L})|Prozent|percent|per\\s+cent)");
    /** A marker group of the book: the numbers of sources, and {@code ?} for a passage the section does not know. */
    private static final Pattern GROUP = Pattern.compile("\\[((?:\\d{1,3}|\\?)(?:, (?:\\d{1,3}|\\?))*)\\]");

    /** Adverbs between a speaker and its verb of saying. */
    private static final String ADVERB = "(?:zudem|auch|außerdem|ebenfalls|jedoch|allerdings|ferner|weiter|weiterhin"
            + "|darüber\\s+hinaus)";
    /**
     * Words between a separable verb and its particle; not a subject behind the verb ("Zudem gibt der Hersteller an").
     */
    private static final String BETWEEN = "(?:(?!(?:der|die|das|ein|eine|er|sie|es|man)\\s)[^\\s,;.\\[\\]]+\\s+)"
            + "{0,10}?";
    /**
     * A verb of saying with its speaker as the subject in front of it, a separable one with its particle: "gibt
     * zudem an", "betont", "stellt jedoch klar" (the second book of round 4 on 11.12.2026: "Der VDE FNN stellt jedoch
     * klar, dass …" was no speaker to the style).
     * Verbs a device may have too ("weist … hin" without "darauf", "stellt … fest", "warnt", "bestätigt") are none:
     * "Das System weist den Fahrer hin", "Das Gerät warnt, wenn …".
     */
    private static final String SAYS_SURE = "(?:(?:gibt|gab|führt|führte|teilt|teilte)\\s+" + BETWEEN
            + "(?:an|aus|mit)|betont|betonte|erklärt|erklärte|erläutert|erläuterte|schreibt|schrieb|berichtet"
            + "|berichtete|sagt|sagte|empfiehlt|empfahl|rät|riet)(?![\\p{L}])";
    /**
     * Verbs of saying a thing, a rule or a pronoun takes as often as a speaker ("Dies weist darauf hin", "Das Beispiel
     * macht deutlich", "Die Betriebsvereinbarung stellt klar", "Der Rechner schätzt", the review of 11.12.2026): their
     * subject is a speaker only where the cited passage names it as one ({@link #namedAsSpeaker}).
     */
    private static final String SAYS_TOO = "(?:(?:stellt|stellte)\\s+" + BETWEEN + "klar|(?:hebt|hob)\\s+" + BETWEEN
            + "hervor|(?:macht|machte)\\s+" + BETWEEN + "deutlich|(?:räumt|räumte)\\s+" + BETWEEN + "ein"
            + "|(?:rechnet|rechnete)\\s+" + BETWEEN + "vor|(?:weist|wies)\\s+" + BETWEEN + "darauf\\s+hin"
            + "|(?:verweist|verwies)\\s+" + BETWEEN + "darauf|fordert|forderte|kritisiert|kritisierte"
            + "|unterstreicht|unterstrich|schätzt|schätzte)(?![\\p{L}])";
    private static final String SAYS = "(?:" + SAYS_SURE + "|" + SAYS_TOO + ")";
    /**
     * Behind a speaker: its verb of saying and what it says, after a comma or a colon ("gibt an, dass", "erklärt, die
     * Anlage diene", "empfiehlt zudem, … zu regeln", "betont:"). An object without a comma ("gibt 800 Watt an das Netz
     * ab", "teilt seine Zustimmung mit") says nothing.
     */
    private static final String OPENS_WHAT_IT_SAYS = opens(SAYS);
    /** {@link #OPENS_WHAT_IT_SAYS} with the verbs a thing does not take ({@link #SAYS_SURE}). */
    private static final String OPENS_SURELY = opens(SAYS_SURE);

    private static String opens(String verbs) {
        return "(?=\\s+(?:" + ADVERB + "\\s+)?" + verbs + "(?:\\s+" + ADVERB + ")?\\s*[,:]";
    }
    /** A name of up to three words in capitals: "Verbraucherzentrale", "HTW Berlin". */
    private static final String NAME_PHRASE = "\\p{Lu}[\\p{L}\\d&.'’-]*(?:\\s+\\p{Lu}[\\p{L}\\d&.'’-]*){0,2}";
    /**
     * A speaker after "laut", "gemäß" or "nach Angaben": group 1 the frame, 2 the name or role word, 3 what hangs on a
     * role word ("eines Balkonkraftwerks"). "laut einem Anbieter eines Balkonkraftwerks", "laut HTW Berlin",
     * "nach Angaben von Compdocs".
     */
    private static final Pattern FRAMED = Pattern.compile(NO_WORD_BEFORE + "((?:(?:[Nn]ach|[Ll]aut)\\s+" + SAID
            + "|[Ll]aut|[Gg]emäß)(?:\\s+(?:von|vom))?)\\s+(?:(?:dem|der|den|des|einem|einer|eines|eine|ein)\\s+)?"
            + "(?:\\p{Ll}[\\p{L}-]*(?:e|en|er|es|em)\\s+)?(?!" + SAID + "(?![\\p{L}]))(" + NAME_PHRASE + ")"
            + "((?:\\s+(?:eines|einer|des|der)\\s+(?:\\p{Ll}[\\p{L}-]*\\s+)?\\p{Lu}[\\p{L}\\d-]*)?)");
    /**
     * The end of a sentence after a speaker, also after "weiter" ("so X weiter"): marker groups, the full stop, closing
     * quotation marks and brackets, in any order.
     */
    private static final String SENTENCE_END = "(?=(?:\\s+weiter)?(?:\\s*(?:\\[[^\\]]*\\]|[.!?…\"“”»’)]))*+\\s*$)";
    /** {@link #SENTENCE_END} as a pattern of its own: whether a speaker's words end the sentence. */
    private static final Pattern ENDS_SENTENCE = Pattern.compile(SENTENCE_END);
    /**
     * A speaker at the end of its sentence after ", so": ", so HTW Berlin [58].", ", so der Hersteller.", group 1
     * "so", 2 the article, 3 the name or role. The round-4 books of 11.12.2026 ended 63 and 44 sentences so; the style
     * read none of them, and ", so SolarEdge [28]" of a site that only describes the maker stayed unseen. The name is
     * the shortest that reaches the end, so its last word keeps no full stop; "so" before a list or a noun phrase in
     * the middle of the sentence names nobody ("so Photovoltaik, Solarthermie und Wärmepumpen"). Whether the words
     * name a speaker or an example is {@link #endSpeaker}'s question.
     */
    private static final Pattern END_TAG = Pattern.compile("(?<=,)\\s*(so)\\s+(?:(der|die|das|dem)\\s+)?(\\p{Lu}"
            + "[\\p{L}\\d&.'’-]*?(?:\\s+\\p{Lu}[\\p{L}\\d&.'’-]*?){0,2})" + SENTENCE_END);
    /** A speaker as the subject of a verb of saying that opens what it says: "Die Verbraucherzentrale gibt an, dass". */
    private static final Pattern SUBJECT = Pattern.compile("^(?:(?:Die|Der|Das)\\s+)?(" + NAME_PHRASE + ")"
            + OPENS_WHAT_IT_SAYS + ")");
    /** {@link #SUBJECT} with a verb of {@link #SAYS_SURE}. */
    private static final Pattern SUBJECT_SURELY = Pattern.compile("^(?:(?:Die|Der|Das)\\s+)?(" + NAME_PHRASE + ")"
            + OPENS_SURELY + ")");
    /**
     * Words that open a sentence as its subject and name nobody: a pronoun, an article without its noun ("Das
     * unterstreicht, …", "Dies weist darauf hin, …", "Ein Ausfall weist darauf hin, …").
     */
    private static final Pattern PRONOUN = Pattern.compile("Dies|Diese|Dieser|Dieses|Das|Der|Die|Es|Er|Sie|Man|Ein"
            + "|Eine|Einer|Eines|Jeder|Jede|Jedes|Alles|Beides|Letzteres|Ersteres|Folgendes|Hier|Dabei|Damit|Daher"
            + "|Dazu|Somit|Zudem|Auch");
    /** The words of a role a writer may put in place of a name: "einem Anbieter", "des Herstellers". */
    private static final Pattern ROLE_WORD = Pattern.compile("^(?:Hersteller|Anbieter|Händler|Verkäufer|Vertreiber"
            + "|Verband|Verbände|Verbänden)(?:s|es|n|en)?$");
    /**
     * A law or a rule by its short name or its kind: a short name with small letters inside and the G, V or VO of a
     * law ("BetrVG", "ArbSchG", "BaustellV"), one in capitals that ends so ("DSGVO", "BDSG", "BGB"); not "TÜV" or
     * "DGUV", who speak.
     */
    private static final Pattern STATUTE = Pattern.compile("DSGVO|GVO|BDSG|BGB|SGB|StGB|HGB|BetrVG|ArbSchG|GG"
            + "|\\p{L}*(?:gesetz|Gesetz|verordnung|Verordnung|richtlinie|Richtlinie|norm|Norm|ordnung|Ordnung"
            // a rule of a firm, a body or a contract by its kind: "Die Betriebsvereinbarung stellt klar", "Die
            // Anwendungsregel fordert", "Die Reform räumt … ein" (the review of 11.12.2026)
            + "|vereinbarung|Vereinbarung|regel|Regel|regelung|Regelung|vorschrift|Vorschrift|reform|Reform"
            + "|satzung|Satzung)(?:es|s|en)?");
    /** A quotation behind a colon: "Andreas Müller vom VDE: „…“", "Für den Verband ist klar: „…“". */
    private static final Pattern COLON_QUOTE = Pattern.compile(":\\s*[„\"»“‚]");
    /**
     * The words a writer puts for the cited source itself when it leaves out its name: "laut einer Quelle", "laut einer
     * Website" (the run of 11.12.2026: "laut einer Quelle … [14]"), and the words for a part of it the writer was
     * given: "laut der Passage … [10]", "laut der Beschreibung … [9]", "laut den Beschreibungen" (the Hanse books of
     * 11.12.2026). One source cited, its name takes their place.
     */
    private static final Pattern GENERIC = Pattern.compile("(?:Quelle|Webseite|Website|Internetseite|Onlinequelle"
            + "|Seite|Passage|Beschreibung)(?:n|en)?|Texte?s?");
    /** Whose part it is, behind the word: "laut der Beschreibung von Planet Wissen", "laut einer Quelle bei X". */
    private static final Pattern OWNER_BEHIND = Pattern.compile("\\s+(?:von|vom|bei|aus)\\s");
    /** The ending of a role word, taken off before the passages are asked for it. */
    private static final Pattern ROLE_ENDING = Pattern.compile("(?:es|s|n|en)$");
    /** What marks a quotation in a passage. */
    private static final Pattern QUOTATION = Pattern.compile("[„“”\"«»]");
    /** A number behind a name: the name is a reference ("Art. 9", "DIN VDE 0100"). */
    private static final Pattern DIGIT_NEXT = Pattern.compile("[.]?\\s*\\d");
    /** The sentences of passage texts, for {@link #speaks}. */
    private static final Pattern PASSAGE_SENTENCE = Pattern.compile("(?<=[.!?…])\\s+(?=[\\p{Lu}\\d„“\"«»(])|\\n+");

    private final Map<Integer, Source> sources;
    private final boolean german;
    /** The book's title: a word of it as a speaker is what the book is about, not a source ({@link #subject}). */
    private String title = "";
    private int figureNotes;
    private int sitesNamed;
    private int speakersNamed;
    private int quotesCredited;
    private int speakersLeft;
    /** The marker groups in a speaker's place ("laut [23] nicht grundlos") that got the source's name. */
    private int markersNamed;
    /** The speakers named again in a paragraph that the style took out ({@link #withoutRepeatedSpeaker}). */
    private int speakersOnce;
    /** The speakers named again in a paragraph that stayed: they open the sentence or are its subject. */
    private int speakersRepeated;
    /** The empty lead-ins before a colon that the style took off a cited sentence ({@link #withoutLeadIn}). */
    private int leadInsCut;
    /** The sentences that opened with "So X" and now open with "Laut X" ({@link #withLautForSo}). */
    private int soOpenersTurned;
    /** The sentences that open with "So X" where "Laut X" would not read ({@link #withLautForSo}): left as written. */
    private int soOpenersLeft;

    /**
     * The style of a German book.
     *
     * @param sources the sources of the book by the number the book cites them with
     */
    AttributionStyle(Map<Integer, Source> sources) {
        this(sources, true);
    }

    /**
     * @param sources the sources of the book by the number the book cites them with
     * @param german  whether the book is German: then all rules hold and the figure's bracket is German; otherwise
     *                only the figure's bracket, in English
     */
    AttributionStyle(Map<Integer, Source> sources, boolean german) {
        this.sources = new LinkedHashMap<Integer, Source>(sources);
        this.german = german;
    }

    /**
     * The book's title. A speaker that is a word of it ("laut der Hanse" in "Die Geschichte der Hanse") is what the
     * book is about: it is read against the passages of its own marker group even where the sentence cites a source
     * of that name further on, so it is quoted or counted ({@link #speakersLeft}), never passed over. The style puts
     * no name in its place: in a book on a law or a court the title word is a speaker the source quotes or a statute
     * ("gemäß der DSGVO", "laut dem Bundesarbeitsgericht").
     */
    AttributionStyle subject(String title) {
        this.title = title == null ? "" : title.trim();
        return this;
    }

    /** The brackets {@link #withFigureNote} has put into the paragraphs this style was given so far. */
    int figureNotes() {
        return figureNotes;
    }

    /**
     * The speakers named by the site's own name where that is a word of the language ("laut Balkonkraftwerk") that the
     * style named by the name the book gives the source ("laut balkonkraftwerk.blog").
     */
    int sitesNamed() {
        return sitesNamed;
    }

    /**
     * The roles in place of a name ("laut einem Anbieter …") and the made-up speakers of one word that the style
     * replaced by the source's name.
     */
    int speakersNamed() {
        return speakersNamed;
    }

    /** The speakers a source quotes that the style marked as quoted: "(zitiert nach Inoutic)". */
    int quotesCredited() {
        return quotesCredited;
    }

    /**
     * The speakers that are none of the cited sources and that the style left as they were: a name of several words
     * the passage does not hold, or a group of several sources.
     */
    int speakersLeft() {
        return speakersLeft;
    }

    /** The marker groups in a speaker's place that got the source's name ({@link #withNameBeforeGroup}). */
    int markersNamed() {
        return markersNamed;
    }

    /**
     * The speakers a paragraph named again for the source that already speaks in it and that the style took out
     * (A20 of the closing run, 12.12.2026): ", so X" at the end, "laut X" after the sentence's first words.
     */
    int speakersOnce() {
        return speakersOnce;
    }

    /**
     * The speakers a paragraph named again for the source that already speaks in it and that stayed: "Laut X" that
     * opens the sentence, X as its subject, where without them the verb would come first; and a speaker whose words
     * are not exactly a name of the source ("laut Stromdiagnose Ballast", "nach Angaben des Handwerksblatts"), where
     * the cut could take a word of the sentence with it (A34, B8 of 12.12.2026).
     */
    int speakersRepeated() {
        return speakersRepeated;
    }

    /**
     * The empty lead-ins the writer glued before a cited sentence with a colon that the style took off (B6 of
     * 12.12.2026): "Zusätzliche Daten bestätigen diese Trends: Laut Fotovoltaikshop …".
     */
    int leadInsCut() {
        return leadInsCut;
    }

    /** The sentences that opened with "So X" of a cited source and now open with "Laut X" (A34, B8 of 12.12.2026). */
    int soOpenersTurned() {
        return soOpenersTurned;
    }

    /**
     * The sentences that open with "So X" of a cited source and stayed as written: X is the subject of a verb of
     * saying ("So X empfiehlt, …"), or a comma or another word follows, so "Laut X" would not read.
     */
    int soOpenersLeft() {
        return soOpenersLeft;
    }

    /** A sentence the style changed: as the writer wrote it, as the book prints it, and which rules changed it. */
    static final class Change {
        final String before;
        final String after;
        final List<String> kinds;
        final Set<Integer> cited;

        Change(String before, String after, List<String> kinds, Set<Integer> cited) {
            this.before = before;
            this.after = after;
            this.kinds = Collections.unmodifiableList(new ArrayList<String>(kinds));
            this.cited = Collections.unmodifiableSet(new LinkedHashSet<Integer>(cited));
        }
    }

    /** The kinds of change a {@link Change} names. */
    static final String SITE_TO_NAME = "Quellwort durch Namen ersetzt";
    static final String ROLE_TO_NAME = "Rolle durch Namen ersetzt";
    static final String QUOTED = "zitiert nach";
    static final String SPELLING = "Schreibweise";
    static final String FIGURE_NOTE = "Angabe von";
    static final String OTHER = "Benennung";
    static final String MARKER_TO_NAME = "Name statt Nummer";
    static final String SPEAKER_ONCE = "Sprecher im Absatz schon genannt";
    static final String LEAD_IN = "Einleitung ohne Beleg vor Doppelpunkt";
    static final String SO_OPENER = "„So X“ am Satzanfang als „Laut X“";

    private final List<Change> changes = new ArrayList<Change>();

    /** Every sentence the style changed so far, in the order of the paragraphs it was given. */
    List<Change> changes() {
        return Collections.unmodifiableList(changes);
    }

    /** What the book's list says of the source with this number: the name the book calls it by, its publisher, its address. */
    String describe(int number) {
        Source source = sources.get(number);
        return source == null ? "" : source.describe();
    }

    /**
     * One paragraph of the book, its markers already the book's numbers; the same paragraph where no rule is sure. A
     * source is named once in a paragraph (A20 of the closing run, 12.12.2026): a sentence that cites only the one
     * source that speaks from the sentence before it loses a speaker that names it again, where the sentence stays
     * whole without it ({@link #withoutRepeatedSpeaker}); the writer's brief and the count of claims stated as a fact
     * read the paragraph by the same rule ({@code PlanSectionWriter.rememberSpeakers}).
     */
    String paragraph(String paragraph) {
        List<BookRunExport.Span> spans = BookRunExport.spans(paragraph);
        if (spans == null || spans.isEmpty()) {
            return paragraph;
        }
        StringBuilder out = new StringBuilder();
        int at = 0;
        // the numbers of the sources that speak into the next sentence: named, or carried without another source
        Set<Integer> speaking = new HashSet<Integer>();
        for (BookRunExport.Span span : spans) {
            out.append(paragraph, at, span.start);
            String sentence = paragraph.substring(span.start, span.end);
            String written = sentence;
            int sites = sitesNamed;
            int roles = speakersNamed;
            int quoted = quotesCredited;
            int notes = figureNotes;
            List<String> kinds = new ArrayList<String>();
            if (german) {
                // an empty lead-in before a colon goes first: the speaker behind it then opens the sentence
                String bare = withoutLeadIn(sentence, span.cited);
                if (!bare.equals(sentence)) {
                    leadInsCut++;
                    kinds.add(LEAD_IN);
                    sentence = bare;
                }
                int soLeft = soOpenersLeft;
                String laut = withLautForSo(sentence, span.cited);
                boolean soStays = soOpenersLeft > soLeft;
                if (!laut.equals(sentence)) {
                    soOpenersTurned++;
                    kinds.add(SO_OPENER);
                    sentence = laut;
                }
                // a misspelt name first: "laut [17] Balkonwerkguide" then moves as the right name
                String respelled = respelled(sentence, span.cited);
                if (!respelled.equals(sentence)) {
                    kinds.add(SPELLING);
                }
                int markers = markersNamed;
                sentence = withNameBeforeGroup(respelled, paragraph);
                if (markersNamed > markers) {
                    kinds.add(MARKER_TO_NAME);
                }
                sentence = withoutSoBeforeLaut(sentence);
                sentence = named(sentence, span.cited, paragraph);
                sentence = credited(sentence);
                String spelled = spelledEverywhere(sentence, span.cited);
                if (!spelled.equals(sentence) && !kinds.contains(SPELLING)) {
                    kinds.add(SPELLING);
                }
                sentence = spelled;
                Set<Integer> named = new HashSet<Integer>();
                for (Integer number : span.cited) {
                    Source source = sources.get(number);
                    if (source != null && namesAsSpeaker(sentence, source)) {
                        named.add(number);
                    }
                }
                boolean carried = !span.cited.isEmpty() && speaking.containsAll(span.cited);
                boolean repeated = false;
                if (carried && span.cited.size() == 1 && named.containsAll(span.cited)
                        && !sentence.contains("zitiert nach")) {
                    Source source = sources.get(span.cited.iterator().next());
                    String once = withoutRepeatedSpeaker(sentence, source);
                    if (!once.equals(sentence)) {
                        speakersOnce++;
                        kinds.add(SPEAKER_ONCE);
                        sentence = once;
                    } else if (!soStays) {
                        // a "So X" opener left as written is counted once, as such
                        speakersRepeated++;
                        repeated = true;
                    }
                }
                // the frame at the end in any spelling (B6 of 12.12.2026): ", so n-tv.de [6]." three times in a row
                if (span.cited.size() == 1 && !sentence.contains("zitiert nach")) {
                    Integer number = span.cited.iterator().next();
                    Source source = sources.get(number);
                    Matcher frame = source == null ? null : endFrame(sentence, source);
                    if (frame != null) {
                        named.add(number);
                        String before = sentence.substring(0, frame.start());
                        if (carried || speaksIn(before, source)) {
                            sentence = withoutEndFrame(sentence, frame, number);
                            speakersOnce++;
                            if (repeated) {
                                speakersRepeated--;
                            }
                            if (!kinds.contains(SPEAKER_ONCE)) {
                                kinds.add(SPEAKER_ONCE);
                            }
                        }
                    }
                }
                Set<Integer> next = new HashSet<Integer>(named);
                if (carried) {
                    next.addAll(span.cited);
                }
                speaking = next;
            }
            sentence = capitalised(withFigureNote(sentence), written);
            if (sitesNamed > sites) {
                kinds.add(0, SITE_TO_NAME);
            }
            if (speakersNamed > roles) {
                kinds.add(0, ROLE_TO_NAME);
            }
            if (quotesCredited > quoted) {
                kinds.add(QUOTED);
            }
            if (figureNotes > notes) {
                kinds.add(FIGURE_NOTE);
            }
            if (!sentence.equals(written)) {
                if (kinds.isEmpty()) {
                    kinds.add(OTHER);
                }
                changes.add(new Change(written, sentence, kinds, span.cited));
            }
            out.append(sentence);
            at = span.end;
        }
        return out.append(paragraph, at, paragraph.length()).toString();
    }

    /**
     * A speaker's frame at the end of a sentence, in any spelling of its name (B6 of 12.12.2026): ", so n-tv.de [6].",
     * ", laut Solartechnik-Helfer [30].". {@link #END_TAG} reads only "so" and a name in capitals: the local book of
     * 12.12.2026 ended three sentences in a row ", so n-tv.de [6]" and four ", so balkonkraftwerk.blog [31]", and the
     * style saw none of them. Group 1 the name of at most three words, 2 the number of the marker group, 3 the end of
     * the sentence behind it. Whether the name is the cited source's is {@link #endFrame}'s question.
     */
    private static final Pattern END_FRAME = Pattern.compile("\\s*,\\s*(?:so|laut)\\s+(?:(?:der|die|das|dem)\\s+)?"
            + "([\\p{L}\\d][\\p{L}\\d&.'’-]*(?:\\s+[\\p{L}\\d][\\p{L}\\d&.'’-]*){0,2}?)\\s*\\[(\\d{1,3})\\]"
            + "(\\s*[.!?…][\"“”»’)]*\\s*)$");
    /** A marker group at the end of the words before a frame: "… klein [2], so Blueparc [2]." */
    private static final Pattern GROUP_AT_END = Pattern.compile("\\s*\\[(\\d{1,3})\\]\\s*$");

    /**
     * The frame at the end of the sentence ({@link #END_FRAME}) whose name is one of the source's names as a whole
     * and whose marker group cites it; {@code null} for none. ", so viel wie möglich [3]" names nobody.
     */
    private static Matcher endFrame(String sentence, Source source) {
        Matcher frame = END_FRAME.matcher(sentence);
        if (!frame.find() || frame.start() == 0) {
            return null;
        }
        String said = frame.group(1).trim();
        for (String name : source.spokenNames()) {
            if (name.length() >= 3 && said.equalsIgnoreCase(name)) {
                return frame;
            }
        }
        return null;
    }

    /**
     * The sentence without its frame at the end, its marker group and its full stop kept: "… führen, so
     * balkonkraftwerk.blog [31]." becomes "… führen [31].". A group of the same number right before the frame stays
     * the only one.
     */
    private static String withoutEndFrame(String sentence, Matcher frame, int number) {
        String before = sentence.substring(0, frame.start());
        Matcher group = GROUP_AT_END.matcher(before);
        if (group.find() && Integer.parseInt(group.group(1)) == number) {
            return before + frame.group(3).replaceFirst("^\\s+", "");
        }
        return before + " [" + number + "]" + frame.group(3).replaceFirst("^\\s+", "");
    }

    /** Verbs of saying right before their speaker: "Zur Abhilfe empfiehlt balkonkraftwerk.blog eine Schattierung". */
    private static final String SAYS_BEFORE_SPEAKER = "(?:empfiehlt|empfahl|rät|riet|betont|betonte|erklärt|erklärte"
            + "|erläutert|erläuterte|schreibt|schrieb|berichtet|berichtete|sagt|sagte|nennt|nannte|beziffert"
            + "|bezifferte|schätzt|schätzte|warnt|warnte|fordert|forderte|kritisiert|kritisierte|meint|meinte|meldet"
            + "|meldete|gibt|gab|weist|wies|verweist|verwies|hebt|hob|stellt|stellte|rechnet|rechnete|sieht|sah|hält"
            + "|hielt|führt|führte|teilt|teilte|unterstreicht|unterstrich)";

    /**
     * Whether the words name the source as their speaker (B6 of 12.12.2026): as the subject that opens them
     * ("balkonkraftwerk.blog empfiehlt …"), behind "laut", "gemäß" or "nach Angaben von", before "zufolge", or right
     * behind a verb of saying ("Zur Abhilfe empfiehlt balkonkraftwerk.blog …"). A name in another place may be a
     * word of the sentence ("den Betriebsrat einbinden" of a source called Betriebsrat).
     */
    private static boolean speaksIn(String words, Source source) {
        if (opensAsSubject(words, source)) {
            return true;
        }
        for (String name : source.spokenNames()) {
            if (name.length() < 3) {
                continue;
            }
            String n = "(?iu:" + Pattern.quote(name) + ")";
            String article = "(?:(?:der|die|das|dem|den|des)\\s+)?";
            if (Pattern.compile(NO_WORD_BEFORE + "(?:[Ll]aut|[Gg]emäß|[Nn]ach\\s+(?:\\p{Ll}+\\s+)?" + SAID
                    + "\\s+(?:von|vom|des|der))\\s+" + article + n + NO_WORD_AFTER).matcher(words).find()
                    || Pattern.compile(NO_WORD_BEFORE + article + n + "\\s+zufolge" + NO_WORD_AFTER).matcher(words).find()
                    || Pattern.compile(NO_WORD_BEFORE + SAYS_BEFORE_SPEAKER + "\\s+(?:" + ADVERB + "\\s+)?" + article
                    + n + NO_WORD_AFTER).matcher(words).find()) {
                return true;
            }
        }
        return false;
    }

    /** Whether the words open with the source as their subject before a lowercase word: "EcoFlow beziffert …". */
    private static boolean opensAsSubject(String words, Source source) {
        for (String name : source.spokenNames()) {
            if (name.length() >= 3 && Pattern.compile("^\\s*(?:(?:Die|Der|Das)\\s+)?(?iu:" + Pattern.quote(name)
                    + ")(?:e?s)?\\s+(?:" + ADVERB + "\\s+)?\\p{Ll}").matcher(words).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * An empty lead-in before a colon at the start of a sentence (B6 of 12.12.2026): "Unterschiedliche Szenarien
     * führen zu weiteren Spezifikationen: ", "Zusätzliche Daten bestätigen diese Trends: ". Group 1 the lead-in.
     * No marker group, figure, quotation mark or bracket stands in it.
     */
    private static final Pattern LEAD_IN_COLON = Pattern.compile("^([^:;,\\[\\]\\d„“”\"»«()§%]{8,140}?):\\s+(?=\\p{Lu})");
    /**
     * What makes a lead-in a claim of its own: a rule, a negation, a number in words, a speaker. "Seit 2024 gilt: …",
     * "Für Mieter gibt es keine Pflicht: …", "Die Montage erfolgt in sieben Schritten: …", "Laut X lässt sich …: …".
     */
    private static final Pattern CLAIM_WORD = Pattern.compile("(?iu)(?<![\\p{L}])(?:muss|müssen|musste|mussten|darf"
            + "|dürfen|durfte|durften|soll|sollen|sollte|sollten|\\p{L}*pflicht\\p{L}*|\\p{L}*verbot\\p{L}*|erlaubt"
            + "|zulässig|unzulässig|erforderlich|vorgeschrieben|nötig|notwendig|verpflichtet\\p{L}*|gilt|gelten|galt"
            + "|nicht|kein\\p{L}*|nie|niemals|nichts|ohne|zwei|drei|vier|fünf|sechs|sieben|acht|neun|zehn|elf|zwölf"
            + "|zwanzig|dreißig|hundert|tausend|hälfte|drittel|viertel|doppelt\\p{L}*|dreifach\\p{L}*|prozent"
            + "|million\\p{L}*|milliard\\p{L}*|laut|gemäß|zufolge|angaben|zitiert)(?![\\p{L}])");
    /**
     * What makes a lead-in one that announces more of the same: "Unterschiedliche Szenarien", "Zusätzliche Daten",
     * "verschiedene Ansätze", "Neben der Absturzgefahr". "Die Kosten können jedoch auch deutlich höher ausfallen: …"
     * or "Im Sommer sieht es anders aus: …" says something of its own and stays.
     */
    private static final Pattern ANNOUNCES = Pattern.compile("(?iu)(?<![\\p{L}])(?:verschieden\\p{L}*"
            + "|unterschiedlich\\p{L}*|mehrere\\p{L}*|einige\\p{L}*|zahlreiche\\p{L}*|weiter\\p{L}*|zusätzlich\\p{L}*"
            + "|folgend\\p{L}*|ergänzend\\p{L}*|andere\\p{L}*|neben|beispiel\\p{L}*|spezifisch\\p{L}*)(?![\\p{L}])");
    /** A speaker that opens what follows the lead-in: "Laut Homeandsmart", "Nach Angaben von", "Gemäß". */
    private static final Pattern SPEAKER_OPENS = Pattern.compile("^(?:Laut|Gemäß|Nach\\s+(?:\\p{Ll}+\\s+)?"
            + SAID + ")\\s+\\S");

    /**
     * The sentence without an empty lead-in the writer glued before it with a colon (B6 of 12.12.2026). The local
     * book of 12.12.2026 left the sentences without a citation out (A18) and printed "Unterschiedliche Szenarien
     * führen zu weiteren Spezifikationen: Laut Homeandsmart benötigt …" and "Zusätzliche Daten bestätigen diese
     * Trends: Laut Fotovoltaikshop …": a lead-in of no claim that kept its place only by the citation of the sentence
     * behind it. It goes where it is two to fourteen words of one clause that announce more of the same
     * ({@link #ANNOUNCES}) without a figure, a rule, a negation or a speaker ({@link #CLAIM_WORD}) and name none of
     * the cited sources, and where what follows opens as a sentence of
     * its own with its speaker: "Laut X", "Nach Angaben von X", "Gemäß X", or a cited source as its subject ("EcoFlow
     * beziffert …"). A list behind the colon ("Zu den Komponenten gehören: Solarmodule, …") or a lowercase start stays.
     */
    String withoutLeadIn(String sentence, Set<Integer> cited) {
        if (cited.isEmpty()) {
            return sentence;
        }
        Matcher lead = LEAD_IN_COLON.matcher(sentence);
        if (!lead.find()) {
            return sentence;
        }
        String words = lead.group(1).trim();
        int count = words.split("\\s+").length;
        if (count < 2 || count > 14 || CLAIM_WORD.matcher(words).find() || !ANNOUNCES.matcher(words).find()) {
            return sentence;
        }
        String rest = sentence.substring(lead.end());
        boolean opens = SPEAKER_OPENS.matcher(rest).find();
        for (Integer number : cited) {
            Source source = sources.get(number);
            if (source == null) {
                continue;
            }
            if (mentions(words, source)) {
                return sentence;
            }
            opens = opens || opensAsSubject(rest, source);
        }
        return opens && GROUP.matcher(rest).find() ? rest : sentence;
    }

    /**
     * Whether the words are exactly one of the source's names, by their letters ({@link #letters}: "Netze BW" of a
     * publisher "Netze BW GmbH" whose site is netze-bw.de): "Stromdiagnose", not "Stromdiagnose Ballast".
     */
    private static boolean exactly(String said, Source source) {
        // a legal form behind the name is part of the name ("laut Stromdiagnose GmbH")
        String words = letters(LEGAL_FORM_BEHIND.matcher(said).replaceFirst(""));
        if (words.length() < 3) {
            return false;
        }
        List<String> names = new ArrayList<String>(source.spokenNames());
        names.add(source.shown());
        // the publisher without its legal form, also where its letters are not the site's ("Bundesverband
        // Solarwirtschaft" of "Bundesverband Solarwirtschaft e.V." on solarwirtschaft.de)
        names.add(LEGAL_FORM_BEHIND.matcher(source.publisher).replaceFirst("").trim());
        for (String name : names) {
            String known = letters(name);
            if (known.length() < 3) {
                continue;
            }
            // the name itself, or the name with the ending of its genitive or of a weak noun ("nach Angaben des
            // Photovoltaik-Ratgebers", "laut dem Bauprojektexperten"): a whole name all the same
            if (words.equals(known) || words.equals(known + "s") || words.equals(known + "es")
                    || words.equals(known + "n")) {
                return true;
            }
        }
        return false;
    }

    /**
     * The sentence with "Laut X" where it opens with "So X" before a word in lowercase and X is exactly the name of a
     * cited source (A34 of the closing run, 12.12.2026): the local writer wrote "So Stromdiagnose ist eine Halterung zu
     * wählen …" and "So Solartechnik-Helfer muss der Platz …", which is no German sentence. "So" before anything else
     * stays ("So lässt sich …", "So viel ist klar", "So X, …").
     */
    String withLautForSo(String sentence, Set<Integer> cited) {
        if (!sentence.startsWith("So ")) {
            return sentence;
        }
        String[] words = sentence.substring(3).trim().split("\\s+");
        StringBuilder name = new StringBuilder();
        // the name: up to three words, each without a comma, a bracket or a quotation mark behind it
        for (int k = 1; k <= 3 && k < words.length; k++) {
            if (!SO_NAME_WORD.matcher(words[k - 1]).matches()) {
                return sentence;
            }
            name.append(k > 1 ? " " : "").append(words[k - 1]);
            // a word in lower case is no name ("So viel ist klar"), a host is ("So n-tv.de ist")
            if (!Character.isUpperCase(name.charAt(0)) && name.indexOf(".") < 0) {
                return sentence;
            }
            String next = words[k];
            if (next.isEmpty() || !Character.isLowerCase(next.charAt(0)) || !namesCited(name.toString(), cited)) {
                continue;
            }
            // "Laut X" only before a verb that rarely takes a source as its subject: "sein", "werden", a modal, "gelten"
            // ("So Stromdiagnose ist eine Halterung zu wählen", "So Solartechnik-Helfer muss der Platz …"). X as the
            // subject of a verb of saying ("So X empfiehlt, …", "So X rät …"), of a verb of doing ("So X bietet eine
            // Halterung an"), a comma clause or no verb behind it ("So X und Y raten …"): "Laut X" would not read, the
            // sentence stays as written and is counted (review of B8)
            String word = next.replaceAll("[^\\p{L}]", "").toLowerCase(Locale.ROOT);
            if (next.endsWith(",") || !SO_CLAIM_VERBS.contains(word) || !subjectBehind(words, k + 1, word)) {
                soOpenersLeft++;
                return sentence;
            }
            return "Laut" + sentence.substring(2);
        }
        return sentence;
    }

    /** A word of a name after "So": letters, digits, a hyphen, a dot or "&" inside, nothing behind. */
    private static final Pattern SO_NAME_WORD = Pattern.compile("[\\p{L}\\d](?:[\\p{L}\\d&.-]*[\\p{L}\\d])?");
    /**
     * The verbs behind "So X" that make it "Laut X": "sein", "werden", the modals, "gelten", "liegen", "betragen",
     * "reichen", "sich lohnen", "es gibt"; what a claim says, not what a source does.
     */
    private static final Set<String> SO_CLAIM_VERBS = new HashSet<String>(Arrays.asList("ist", "sind", "war",
            "waren", "wäre", "wären", "wird", "werden", "wurde", "wurden", "muss", "müssen", "müsste", "müssten",
            "soll", "sollen", "sollte", "sollten", "kann", "können", "könnte", "könnten", "darf", "dürfen", "dürfte",
            "dürften", "gilt", "gelten", "liegt", "liegen", "beträgt", "betragen", "reicht", "reichen", "lohnt",
            "lohnen", "gibt"));

    /** Articles that open the subject of a clause behind its verb: "muss der Platz", "ist die Anmeldung". */
    private static final Set<String> SO_SUBJECT_ARTICLES = new HashSet<String>(Arrays.asList("der", "die", "das",
            "dieser", "diese", "dieses", "jeder", "jede", "jedes", "kein", "keine", "alle"));
    /** The verbs of "sein" and "werden": behind them "ein X" may be what the source is ("So X ist ein Ratgeber"). */
    private static final Set<String> SO_COPULAS = new HashSet<String>(Arrays.asList("ist", "sind", "war", "waren",
            "wäre", "wären", "wird", "werden", "wurde", "wurden"));
    /** Nouns of an opinion: "ist der Ansicht, dass" makes X the subject. */
    private static final Set<String> SO_OPINIONS = new HashSet<String>(Arrays.asList("Ansicht", "Meinung",
            "Auffassung", "Überzeugung", "Einschätzung"));
    /** "zu" before an infinitive in lower case: "ist eine Halterung zu wählen". */
    private static final Pattern ZU_INFINITIVE = Pattern.compile("\\szu\\s+\\p{Ll}");

    /**
     * Whether the clause behind "So X <verb>" has a subject of its own, so that X is no subject and "Laut X" reads
     * (review of B8, 12.12.2026): "es" or "man" ("So X gibt es …"), an article and a noun ("So X muss der Platz …",
     * "So X ist die Anmeldung kostenlos"), not an opinion ("So X ist der Ansicht, dass …"); after "sein" or "werden"
     * "ein X" only before "zu" and an infinitive ("So X ist eine Halterung zu wählen"), not "So X ist ein Ratgeber".
     * "gibt" only as "gibt es": "So X gibt an, dass …" is X speaking.
     */
    private static boolean subjectBehind(String[] words, int at, String verb) {
        int i = at;
        if (i < words.length && "sich".equals(words[i])) {
            i++;
        }
        if (i >= words.length || !words[i].matches("\\p{L}+")) {
            return false;
        }
        String first = words[i].toLowerCase(Locale.ROOT);
        if ("gibt".equals(verb)) {
            return "es".equals(first);
        }
        if ("es".equals(first) || "man".equals(first)) {
            return true;
        }
        if (i + 1 >= words.length || !Character.isUpperCase(words[i + 1].charAt(0))
                || SO_OPINIONS.contains(words[i + 1].replaceAll("[^\\p{L}]", ""))) {
            return false;
        }
        if (SO_SUBJECT_ARTICLES.contains(first)) {
            return true;
        }
        if (!"ein".equals(first) && !"eine".equals(first)) {
            return false;
        }
        if (!SO_COPULAS.contains(verb)) {
            return true;
        }
        StringBuilder clause = new StringBuilder();
        for (int j = i; j < words.length && !words[j].startsWith("["); j++) {
            clause.append(' ').append(words[j]);
            if (words[j].endsWith(",")) {
                break;
            }
        }
        return ZU_INFINITIVE.matcher(clause).find();
    }

    /** Whether the words are exactly a name of one of the cited sources ({@link #exactly}). */
    private boolean namesCited(String words, Set<Integer> cited) {
        for (Integer number : cited) {
            Source source = sources.get(number);
            if (source != null && exactly(words, source)) {
                return true;
            }
        }
        return false;
    }

    /** A focus word right before a frame: "nur laut X", "nicht nur laut X", "auch laut X", "zumindest laut X". */
    private static final Pattern FOCUS_BEFORE = Pattern.compile("(?iu)(?<![\\p{L}])(?:auch|nur|nicht|zumindest"
            + "|wenigstens|jedenfalls|selbst|sogar|allein|gerade|eben|insbesondere|allem|besonders)\\s+$");
    /** A focus word right behind a speaker's name: "laut X selbst", "laut X allein". */
    private static final Pattern FOCUS_AFTER = Pattern.compile("\\s+(?:selbst|allein)(?![\\p{L}])");

    /** Words that may stand before a speaker the style takes out: the sentence's own words before its verb. */
    private static final Pattern TWO_WORDS = Pattern.compile("\\p{L}[\\p{L}\\d-]*\\s+[^\\s]*\\p{L}");
    /**
     * A conjunction that opens the sentence ("Aber auch laut X ist …"): it holds no place of the verb, so the words
     * before a speaker are counted without it (review of B5, 12.12.2026).
     */
    private static final Pattern LEADING_CONJUNCTION = Pattern.compile("^\\s*(?:Aber|Und|Denn|Oder|Sondern"
            + "|But|And|Or)\\s+");

    /**
     * The sentence without the speaker that names the source again (A20 of the closing run, 12.12.2026), where it
     * stays whole without it: ", so X" at its end ("… klein, so Blueparc [2]." becomes "… klein [2]."), "laut X",
     * "gemäß X" or "nach Angaben von X" after the sentence's first two words, between blanks or commas ("… ist laut
     * Blueparc klein [2]."). A speaker that opens the sentence ("Laut Blueparc ist …", "Auch laut Blueparc ist …")
     * or is its subject ("Blueparc gibt an, dass …") stays: without it the verb would come first. A role ("laut dem
     * Hersteller") stays too. The same sentence where nothing can go.
     */
    static String withoutRepeatedSpeaker(String sentence, Source source) {
        List<Speaker> found = speakers(sentence);
        for (int k = found.size() - 1; k >= 0; k--) {
            Speaker speaker = found.get(k);
            // words of an article and a noun behind the name ({@link #FRAMED}, group 3) may be the sentence's subject
            // ("Zudem liegt laut Blueparc der Ertrag bei 600 kWh") as well as the speaker's attribute: the speaker
            // stays (the second review of B5, 12.12.2026)
            // only a whole frame whose name is exactly the source's: "laut Stromdiagnose Ballast oder eine
            // Verschraubung" read "Stromdiagnose Ballast" as the name, and the cut took the sentence's subject with it
            // (A34 of the closing run, 12.12.2026); such a speaker stays and is counted
            if (speaker.role || speaker.attribute || !exactly(speaker.said, source)) {
                continue;
            }
            // a legal form behind the name in lower case ("laut VDE e.V. …") is the rest of the name: the cut would
            // leave it behind (review of B8, 12.12.2026)
            if (LEGAL_FORM.matcher(sentence).region(speaker.end, sentence.length()).lookingAt()) {
                continue;
            }
            String before = sentence.substring(0, speaker.start);
            String after = sentence.substring(speaker.end);
            // a focus word belongs to the frame ("nicht nur laut X", "laut X selbst"): without the frame it would
            // speak of the claim; the speaker stays and is counted (review of B8, 12.12.2026)
            if (FOCUS_AFTER.matcher(after).lookingAt()
                    || !speaker.endTag() && FOCUS_BEFORE.matcher(before).find()) {
                continue;
            }
            if (speaker.endTag()) {
                int comma = before.lastIndexOf(',');
                if (comma < 0 || !before.substring(comma + 1).trim().isEmpty()) {
                    continue;
                }
                // ", so X weiter [n]": "weiter" belongs to the frame and goes with it
                String head = before.substring(0, comma);
                String tail = after.replaceFirst("^\\s+weiter(?![\\p{L}])", "");
                // "… notwendig [65], so X [65].": the group once
                Matcher own = Pattern.compile("(\\[[^\\]]+\\])\\s*$").matcher(head);
                Matcher its = Pattern.compile("^\\s*(\\[[^\\]]+\\])").matcher(tail);
                if (own.find() && its.find() && own.group(1).equals(its.group(1))) {
                    tail = tail.substring(its.end());
                }
                return head + tail;
            }
            if (speaker.frame.isEmpty()
                    || !TWO_WORDS.matcher(LEADING_CONJUNCTION.matcher(before).replaceFirst("")).find()) {
                continue;
            }
            if (before.endsWith(", ") && after.startsWith(", ")) {
                return before.substring(0, before.length() - 2) + " " + after.substring(2);
            }
            if (before.endsWith(", ") && (after.startsWith(" [") || after.startsWith("[")
                    || after.matches("^[.!?…].*"))) {
                return before.substring(0, before.length() - 2) + after;
            }
            if (!before.endsWith(" ")) {
                continue;
            }
            if (after.startsWith(" ") && !after.startsWith(" [") && !after.startsWith(" ,")) {
                return before + after.substring(1);
            }
            if (after.startsWith(" [") || after.startsWith("[") || after.matches("^[.!?…].*")) {
                return before.substring(0, before.length() - 1) + after;
            }
        }
        return sentence;
    }

    /**
     * "laut" with a marker group where the speaker's name belongs (the bkw1 runs of 11.12.2026: "laut [4]
     * Regional-Photovoltaik, laut [28] Blauarbeit", "laut [22] nicht grundlos", "laut [4, 8, 9, 20, 28] ein
     * grundsätzlicher Anspruch"). Group 1 "laut", 2 the group, 3 its numbers.
     */
    private static final Pattern LAUT_GROUP = Pattern.compile(NO_WORD_BEFORE + "([Ll]aut)\\s+(" + GROUP.pattern()
            + ")");
    /** The articles a speaker takes after "laut" ("laut [3] einer Studie"); "der" may be the subject's too. */
    private static final Set<String> SPEAKER_ARTICLES = new HashSet<String>(Arrays.asList("einem", "einer", "eines",
            "dem", "den", "der", "des", "von", "vom", "dieser", "diesem", "diesen", "dieses", "jener", "jenem", "jenen",
            "seiner", "seinem", "seinen", "ihrer", "ihrem", "ihren", "unserer", "unserem", "unseren", "eigener",
            "eigenem", "eigenen"));
    /**
     * The noun of what a speaker gives, behind its adjective: "laut [23] aktuellen Zahlen", "laut [17] eigenen
     * Angaben"; the group is then no speaker's place.
     */
    private static final Pattern GIVEN = Pattern.compile("(?:\\s+\\p{Ll}+(?:en|em|er|es|e))?\\s+\\p{Lu}\\p{L}*(?:"
            + SAID + "|ngaben|ahlen|aten|tudien|tudie|ungen|ung|ragen|rage|ationen|ericht|erichten|tatistik|tatistiken"
            + "|echt|echts|orgaben|egeln|egel|nalysen|rognosen|rgebnissen|rkenntnissen|uellen|xperten|achleuten"
            + "|orschern"
            + "|orschriften|orschrift|ests|estergebnissen|echtslage|age|ekunden|einung|ufassung|insicht|chätzung"
            + "|chätzungen|ussagen|ussage|ormen|orm|ichtlinien|ichtlinie)(?![\\p{L}])");
    /** Words behind "laut [n]" that join or open a clause: the group is no speaker's place. */
    private static final Set<String> PHRASE_GOES_ON = new HashSet<String>(Arrays.asList("und", "oder", "aber",
            "dass", "wenn", "weil", "da", "als", "wie", "sowie", "bzw", "doch", "sondern", "denn", "wobei"));
    /** Words before "laut" the adjective: "sehr laut", "so laut", "zu laut", "ist laut". */
    private static final Pattern LOUD = Pattern.compile("(?iu)(?:sehr|so|zu|ziemlich|recht|besonders|extrem|relativ"
            + "|eher|nicht|kaum|wie|genauso|ebenso|gleich|etwas|viel|ist|sind|war|waren|wird|werden|klingt|klingen"
            + "|brummt|brummen|rauscht|rauschen|summt|summen)\\s+$");

    /**
     * Whether "laut" at this place is the adjective, by the word before it: one of {@link #LOUD} or an adverb by its
     * ending ("unangenehm laut", "ohrenbetäubend laut", "ungewöhnlich laut", the second review of 11.12.2026);
     * "Laut" in capitals inside a sentence is the noun ("ein kurzer, schriller Laut").
     */
    private static boolean loud(String sentence, int at) {
        String before = sentence.substring(Math.max(0, at - 30), at);
        return LOUD.matcher(before).find() || ADVERB_BEFORE.matcher(before).find()
                || sentence.charAt(at) == 'L' && !SENTENCE_OPENS.matcher(sentence.substring(0, at)).find();
    }

    /** An adverb or adjective by its ending right before "laut". */
    private static final Pattern ADVERB_BEFORE = Pattern.compile("(?u)(?<![\\p{L}])\\p{Ll}+(?:end|lich|ig|isch|sam|bar"
            + "|haft|los|voll|nehm)\\s+$");
    /** What may stand before the first word of a sentence: nothing, quotation marks or brackets. */
    private static final Pattern SENTENCE_OPENS = Pattern.compile("^[\\s„“\"»«(\\[]*$|[.!?:;]\\s*[„“\"»«(]*\\s*$");

    /** A name after "laut": up to three words in capitals, or an address written small ("balkon.solar"). */
    private static final String LAUT_NAME = "(?:" + NAME_PHRASE + "|[\\p{Ll}\\d][\\p{L}\\d-]*(?:\\.[\\p{L}\\d-]+)+)";
    /**
     * ", so laut X" at the end of a sentence: two frames for one speaker (the B2 runs of 11.12.2026); ", laut X" keeps
     * one. Several names each with its group ("so laut Amazon [1] und Solakon [2]"). Not "so" before examples with a
     * speaker inside ("so laut Mieterbund Berlin und Bayern [23]"), not a clause of how loud ("so laut der Lüfter …
     * auch ist").
     */
    private static final Pattern SO_LAUT = Pattern.compile("(,\\s*)so\\s+(?=laut\\s+(?:(?:der|die|das|dem|den)\\s+)?"
            + LAUT_NAME + "(?:\\s*\\[[^\\]]*\\](?:\\s*(?:,|und)\\s+(?:laut\\s+)?" + LAUT_NAME
            + "\\s*\\[[^\\]]*\\])*)?" + SENTENCE_END + ")");
    /** One name of a list behind "so laut" with its group: group 1 the name, 2 the group's numbers. */
    private static final Pattern LAUT_ITEM = Pattern.compile("(?:^|\\s*(?:,|und)\\s+)(?:laut\\s+)?(?:(?:der|die|das"
            + "|dem|den)\\s+)?(" + LAUT_NAME + ")\\s*\\[([^\\]]*)\\]");

    /**
     * ", so laut X" without its "so" ({@link #SO_LAUT}); a list of names behind it only where every name is a name of
     * its own group's source ("so laut Amazon [1] und Solakon [2]"): "so laut Mieterbund [23] und Hamburg [26]" lists
     * Hamburg as an example of the ndr.de passage (the second review of 11.12.2026) and stays.
     */
    private String withoutSoBeforeLaut(String sentence) {
        Matcher so = SO_LAUT.matcher(sentence);
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (so.find()) {
            String list = sentence.substring(so.end()).replaceFirst("^laut\\s+", "");
            Matcher item = LAUT_ITEM.matcher(list);
            int items = 0;
            boolean own = true;
            int from = 0;
            while (item.find(from) && item.start() == from) {
                items++;
                own &= ofItsGroup(item.group(1), item.group(2));
                from = item.end();
            }
            if (items > 1 && !own) {
                continue;
            }
            out.append(sentence, at, so.start()).append(so.group(1));
            at = so.end();
        }
        return out.append(sentence.substring(at)).toString();
    }

    /** Whether the name is a name of a source of the group ({@link Source#spokenNames}). */
    private boolean ofItsGroup(String name, String numbers) {
        for (String part : numbers.split(",\\s*")) {
            Source source = part.matches("\\d{1,3}") ? sources.get(Integer.valueOf(part)) : null;
            if (source != null && namesAny(name, Collections.singletonList(source))) {
                return true;
            }
        }
        return false;
    }

    /** A word in capitals, with hyphens inside, that is no part of an address: a name a writer may misspell. */
    /**
     * The legal form behind a publisher's name: "Netze BW GmbH", "Die Hanse e.V.", "Muster AG", "Muster GmbH & Co.
     * KG". It is no part of the name the book calls the source by.
     */
    private static final Pattern LEGAL_FORM_BEHIND = Pattern.compile("(?:,\\s*|\\s+)(?:g?GmbH(?:\\s*&\\s*Co\\.?\\s*KG)?|mbH|AG"
            + "|SE|KGaA|KG|OHG|GbR|UG(?:\\s*\\(haftungsbeschränkt\\))?|e\\.\\s?V\\.?|eG|Ltd\\.?|Inc\\.?|LLC|B\\.V\\.)$");
    private static final Pattern CAPITAL_WORD = Pattern.compile(NO_WORD_BEFORE
            + "(\\p{Lu}[\\p{L}\\d]*(?:-[\\p{L}\\d]+)*)" + NO_HOST_AFTER);

    /**
     * The name in place of the group that stands where it belongs: a name of a source of the group right behind
     * "laut [n]" goes before the group ("laut Regional-Photovoltaik [4]", "laut Verbraucherzentrale NRW [5]"); with no
     * name behind, the group's one source by its name, several as "mehreren Quellen" ("laut mehreren Quellen [4, 8, 9,
     * 20, 28] ein grundsätzlicher Anspruch"). As written stay: a word in capitals that names no source of the group, a
     * speaker's own words behind the group (an article, "laut [23] aktuellen Zahlen", a name written small), "und" or
     * a conjunction behind it, "laut" the adjective ("sehr laut [5]"), a sentence that uses the source's name as a
     * word, a source without a name and a group with a passage the book does not know.
     */
    private String withNameBeforeGroup(String sentence, String paragraph) {
        Matcher m = LAUT_GROUP.matcher(sentence);
        StringBuilder out = new StringBuilder();
        int at = 0;
        int from = 0;
        while (from < sentence.length() && m.find(from)) {
            from = m.end();
            List<Source> its = new ArrayList<Source>();
            boolean unknown = false;
            for (String part : m.group(3).split(", ")) {
                Source one = "?".equals(part) ? null : sources.get(Integer.valueOf(part));
                unknown |= one == null;
                if (one != null && !its.contains(one)) {
                    its.add(one);
                }
            }
            if (unknown || its.isEmpty()) {
                continue;
            }
            String rest = sentence.substring(m.end());
            String name = null;
            int end = m.end();
            for (Source source : its) {
                for (String one : source.spokenNames()) {
                    Matcher behind = Pattern.compile("^\\s+((?iu:" + Pattern.quote(one) + "))" + NO_HOST_AFTER)
                            .matcher(rest);
                    if (name == null && one.length() >= 3 && behind.find()) {
                        name = behind.group(1);
                        end = m.end() + behind.end();
                    }
                }
            }
            if (name != null) {
                // words in capitals behind the name: the rest of it where a cited passage or the source's own name has
                // it so ("Verbraucherzentrale NRW", "Mieterbund e.V."); else, where "Laut" opens the sentence, the rest
                // of a name the style does not know ("Laut [5] Verbraucherzentrale Bayern lohnt sich", whose verb comes
                // next), and a legal form anywhere: the sentence as written. Inside a sentence another word
                // ("wobei laut [4] Regional-Photovoltaik Mieter …", "laut [9] Reduco WEG und Vermieter", the second
                // review of 11.12.2026) stays behind the group
                Matcher more = Pattern.compile("^(?:\\s+(?:\\p{Lu}[\\p{L}\\d-]*|e\\.\\s?V\\.)" + NO_WORD_AFTER + ")+")
                        .matcher(sentence.substring(end));
                if (more.find()) {
                    String behind = sentence.substring(end, end + more.end());
                    if (knownName(name + behind, its)) {
                        name = name + behind;
                        end += more.end();
                    } else if (SENTENCE_OPENS.matcher(sentence.substring(0, m.start())).find()
                            || LEGAL_FORM.matcher(behind).lookingAt()) {
                        continue;
                    }
                }
            }
            if (name == null) {
                // a word of the speaker's phrase behind the group: an article ("laut [3] einer Studie"), an adjective
                // before its noun ("laut [23] aktuellen Zahlen"), a name written small ("laut [58] co2online", "laut
                // [5] eprimo"), "und" before a second group; "laut" the adjective ("sehr laut [5], weshalb", "brummt
                // laut [17] und"), "Laut" the noun
                if (loud(sentence, m.start()) || !nameMayGoBefore(rest, its)) {
                    continue;
                }
                Matcher next = Pattern.compile("^\\s+(\\p{Ll}+)").matcher(rest);
                if (next.find() && PHRASE_GOES_ON.contains(next.group(1))) {
                    // "laut [23] und [2]": both groups by their names, or the sentence as written
                    Matcher second = Pattern.compile("^\\s+und\\s+" + GROUP.pattern()).matcher(rest);
                    Source one = its.size() == 1 ? its.get(0) : null;
                    Source two = second.find() && second.group(1).matches("\\d{1,3}")
                            ? sources.get(Integer.valueOf(second.group(1))) : null;
                    if (one == null || two == null || one == two || namesSource(sentence, one)
                            || namesSource(sentence, two) || !nameMayGoBefore(rest.substring(second.end()),
                            Collections.singletonList(two)) || PHRASE_GOES_ON.contains(firstWord(rest
                            .substring(second.end())))) {
                        continue;
                    }
                    String a = written(one, paragraph);
                    String b = written(two, paragraph);
                    if (a.isEmpty() || b.isEmpty()) {
                        continue;
                    }
                    markersNamed += 2;
                    out.append(sentence, at, m.start()).append(m.group(1)).append(' ').append(a).append(' ')
                            .append(m.group(2)).append(" und ").append(b).append(" [").append(second.group(1))
                            .append(']');
                    at = m.end() + second.end();
                    from = at;
                    continue;
                }
                name = its.size() == 1 ? written(its.get(0), paragraph) : "mehreren Quellen";
                // a sentence that names the source as a word of its own keeps it there: "Laut [23] rät der Deutsche
                // Mieterbund" would name it twice, "Laut [33] lohnt sich eine Solaranlage" make the word its name, "…
                // nach Angaben von Ecoflow" already names its speaker
                if (name.isEmpty() || its.size() == 1 && namesSource(sentence, its.get(0))) {
                    continue;
                }
                markersNamed++;
            }
            out.append(sentence, at, m.start()).append(m.group(1)).append(' ').append(name).append(' ')
                    .append(m.group(2));
            at = end;
            from = end;
        }
        return out.append(sentence.substring(at)).toString();
    }

    /**
     * Whether the words behind "laut [n]" let the source's name go before the group: a word written small that goes on
     * with the sentence ("laut [22] nicht grundlos", "laut [23] nichts."); not an article or a determiner ("laut [3]
     * einer Studie", "dieser Umfrage"), an adjective before what a speaker gives ("laut [23] aktuellen Zahlen",
     * "neuesten amtlichen Zahlen", "geltenden Vorschriften"), a word with other characters ("co2online") or a word
     * the cited passages give the word to ("laut [5] eprimo" where a passage says "laut eprimo", the second review
     * of 11.12.2026).
     */
    private static boolean nameMayGoBefore(String rest, List<Source> its) {
        Matcher next = Pattern.compile("^\\s+(\\p{Ll}[^\\s,;:!?.()\\[\\]]*)").matcher(rest);
        if (!next.find() || SPEAKER_ARTICLES.contains(next.group(1)) || !next.group(1).matches("\\p{Ll}+")
                || ZUFOLGE.matcher(rest).region(next.end(), rest.length()).lookingAt()) {
            return false;
        }
        String word = next.group(1);
        if (word.matches("\\p{Ll}+(?:en|em|er|es|e)") && GIVEN.matcher(rest.substring(next.end())).lookingAt()) {
            return false;
        }
        Pattern speaker = Pattern.compile("(?iu)(?:" + NO_WORD_BEFORE
                + "(?:laut|gemäß|angaben\\s+(?:von|vom|des|der))\\s+"
                + "(?:(?:der|die|das|dem|den)\\s+)?" + Pattern.quote(word) + NO_WORD_AFTER + "|" + NO_WORD_BEFORE
                + Pattern.quote(word) + "\\s+(?:zufolge|" + SAYING + "))");
        for (Source source : its) {
            if (speaker.matcher(source.passages).find()) {
                return false;
            }
        }
        return true;
    }

    /** A legal form behind a name: "e.V.", "GmbH". */
    private static final Pattern LEGAL_FORM = Pattern.compile("\\s+(?:e\\.\\s?V\\.|GmbH|gGmbH|AG|SE|KG|eG|mbH|UG)"
            + NO_WORD_AFTER);

    /** "zufolge" behind a word: the word is a speaker ("laut [2] eprimo zufolge"). */
    private static final Pattern ZUFOLGE = Pattern.compile("\\s+zufolge" + NO_WORD_AFTER);

    /** The first word behind a place, {@code ""} for none. */
    private static String firstWord(String rest) {
        Matcher next = Pattern.compile("^\\s+(\\p{L}+)").matcher(rest);
        return next.find() ? next.group(1) : "";
    }

    /** Whether the name of several words is the source's own or one its cited passages write. */
    private static boolean knownName(String whole, List<Source> its) {
        Pattern it = Pattern.compile(name(whole));
        for (Source source : its) {
            if (it.matcher(source.passages).find()) {
                return true;
            }
            for (String one : source.spokenNames()) {
                if (it.matcher(one).find()) {
                    return true;
                }
            }
            for (String one : source.mentions) {
                if (it.matcher(one).find()) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether the sentence names the source anywhere, also as a speaker already ("nach Angaben von Ecoflow"). */
    private static boolean namesSource(String sentence, Source source) {
        if (uses(sentence, source)) {
            return true;
        }
        for (String name : source.names) {
            if (Pattern.compile(NO_WORD_BEFORE + "(?iu:" + Pattern.quote(name) + ")").matcher(sentence).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * The words in front of a speaker's name: "laut", "gemäß", "nach Angaben von", with an article and a marker group
     * between ("laut [17]"); a verb only a speaker takes, with its article ("empfiehlt der Balkonwerkguide"). Not ",
     * so", which opens examples as often ("Smartwatches helfen in vielen Bereichen, so Arbeitssicherheit"), and not a
     * verb whose next words may be its object ("stellt die Arbeitssicherheit sicher", "räumt der Arbeitssicherheit
     * Vorrang ein", the second review of 11.12.2026).
     */
    private static final Pattern SPEAKER_BEFORE = Pattern.compile("(?:" + NO_WORD_BEFORE + "(?:[Ll]aut|[Gg]emäß)"
            + "|" + SAID + "(?:\\s+(?:von|vom))?)\\s+(?:(?:der|die|das|dem|den|des|einem|einer)\\s+)?"
            + "(?:\\[[^\\]]*\\]\\s+)?$|" + NO_WORD_BEFORE + "(?:sagt|sagte|empfiehlt|empfahl|rät|riet|schreibt|schrieb"
            + "|berichtet|berichtete)(?:\\s+" + ADVERB + ")?\\s+(?:der|die|das)\\s+$");
    /** The words in front of a speaker that opens the sentence as the subject of a verb of saying. */
    private static final Pattern OPENING = Pattern.compile("^(?:(?:Auch|Zudem|Die|Der|Das)\\s+)*$");
    /** Behind such a subject: a verb that only a speaker takes ({@link #OPENS_SURELY}). */
    private static final Pattern SAYS_BEHIND = Pattern.compile(OPENS_SURELY + ")");
    /**
     * Behind a word, the rest of a longer name: "Bundesagentur für Arbeit", "Verbraucherzentrale Bayern"; the word
     * alone is then no misspelt name (the second review of 11.12.2026).
     */
    private static final Pattern NAME_GOES_ON = Pattern.compile("\\s+(?:(?:für|der|des|von|vom|zur|zum)\\s+)?"
            + "\\p{Lu}\\p{Ll}");

    /**
     * A name of a cited source the writer misspelt, put right (the second book of round 4 on 11.12.2026: "der
     * Balkonwerkguide" for balkonkraftwerkguide.de, "laut Solanbieter-Vergleich" for solaranbieter-vergleich.com): a
     * word in capitals of at least eight letters in a speaker's place ({@link #SPEAKER_BEFORE}, or the subject of a
     * verb of saying), that is no name of any source of the book and that no cited passage holds, also with a hyphen
     * or a space inside ("Baustellen-Sicherheit"), whose letters are the letters of a name of exactly one source of
     * the sentence with some left out, at least seven in ten of them, and with the same first three and last three
     * or at most two left out and the same first one. Behind ", so" at the end of the sentence is a speaker's place
     * too ("so die Kanzlei-Herftner" of kanzlei-herfurtner.de), and a word with a hyphen that keeps one part of the
     * name is the name in any place ({@link #halfOfName}: "Das Balkonwerk-Kompendium führt … auf", round 5).
     * A word of the language in any other place stays: "Die Arbeitssicherheit verbesserte sich" of
     * arbeitsplatzsicherheit.de, "Ein Balkonkraftwerk darf" of a Balkon-Solarkraftwerk site (the review of
     * 11.12.2026).
     */
    private String respelled(String sentence, Set<Integer> cited) {
        List<Source> its = new ArrayList<Source>();
        StringBuilder held = new StringBuilder();
        for (Integer number : cited) {
            Source source = sources.get(number);
            if (source != null && !its.contains(source)) {
                held.append(letters(source.passages.toString())).append(' ');
                if (!source.shown().isEmpty()) {
                    its.add(source);
                }
            }
        }
        if (its.isEmpty()) {
            return sentence;
        }
        Matcher m = CAPITAL_WORD.matcher(sentence);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String word = m.group(1);
            boolean place = (speakersPlace(sentence, m.start(1), m.end(1)) || halfOfName(word, its))
                    && held.indexOf(letters(word)) < 0
                    && !NAME_GOES_ON.matcher(sentence).region(m.end(1), sentence.length()).lookingAt();
            Source to = place ? misspelt(word, its) : null;
            String right = to == null ? word : to.shown();
            if (to == null && place && word.endsWith("s")) {
                // the genitive: "nach Angaben des Balkonwerkguides"
                Source of = misspelt(word.substring(0, word.length() - 1), its);
                if (of != null && of.shown().matches(".*\\p{L}") && of.shown().indexOf('.') < 0) {
                    right = of.shown() + "s";
                }
            }
            m.appendReplacement(out, Matcher.quoteReplacement(right));
        }
        return m.appendTail(out).toString();
    }

    /**
     * Whether a word with a hyphen keeps one part of a name with a hyphen of a cited source letter for letter, with as
     * many parts: "Balkonwerk-Kompendium" of balkonkraftwerk-kompendium.de in the second book of round 5 ("Das
     * Balkonwerk-Kompendium führt … auf"). Such a word is the misspelt name in any place ({@link #respelled}); a word
     * of the language seldom has a hyphen, and the misspelling must still hold ({@link #misspelt}).
     */
    private static boolean halfOfName(String word, List<Source> its) {
        if (word.indexOf('-') <= 0) {
            return false;
        }
        String[] parts = word.toLowerCase(Locale.ROOT).split("-");
        for (Source source : its) {
            for (String name : source.mentions) {
                String[] known = name.toLowerCase(Locale.ROOT).replaceAll("\\.[\\p{L}]{2,}$", "").split("-");
                if (known.length != parts.length || name.equalsIgnoreCase(word) || inflected(parts, known)) {
                    continue;
                }
                for (int i = 0; i < parts.length; i++) {
                    if (parts[i].length() >= 4 && parts[i].equals(known[i])) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /**
     * Whether a part of the word differs from the name's only by an ending of up to two letters: "Solarmodul-Vergleich"
     * beside solarmodule-vergleich.de is a word of the language in its own form, not the name misspelt (the second
     * review of B5, 12.12.2026).
     */
    private static boolean inflected(String[] parts, String[] known) {
        for (int i = 0; i < parts.length; i++) {
            String a = parts[i];
            String b = known[i];
            if (!a.equals(b) && Math.abs(a.length() - b.length()) <= 2 && (a.startsWith(b) || b.startsWith(a))) {
                return true;
            }
        }
        return false;
    }

    /** Whether a word stands where a speaker's name stands ({@link #respelled}). */
    private static boolean speakersPlace(String sentence, int start, int end) {
        String before = sentence.substring(Math.max(0, start - 60), start);
        return SPEAKER_BEFORE.matcher(before).find() || OPENING.matcher(sentence.substring(0, start)).matches()
                && SAYS_BEHIND.matcher(sentence).region(end, sentence.length()).lookingAt()
                || SO_BEFORE_NAME.matcher(before).find() && ENDS_SENTENCE.matcher(sentence).region(end,
                sentence.length()).lookingAt();
    }

    /**
     * ", so" with an article or none right before the last word of a sentence: the speaker's place at its end ("…, so
     * die Kanzlei-Herftner [50]." of kanzlei-herfurtner.de in the second book of round 5).
     */
    private static final Pattern SO_BEFORE_NAME = Pattern.compile(",\\s*so\\s+(?:(?:der|die|das|dem)\\s+)?$");

    /** The one source of the sentence whose name the word misspells ({@link #respelled}); {@code null} for none. */
    private Source misspelt(String word, List<Source> its) {
        String w = letters(word);
        if (w.length() < 8) {
            return null;
        }
        Source found = null;
        for (Source source : its) {
            for (String name : source.mentions) {
                String n = letters(name);
                if (n.length() > w.length() && w.length() * 10 >= n.length() * 7 && n.startsWith(w.substring(0, 3))
                        && n.endsWith(w.substring(w.length() - 3)) && within(w, n)
                        || n.length() > w.length() && n.length() - w.length() <= 2 && w.length() * 10 >= n.length() * 7
                        && n.charAt(0) == w.charAt(0) && n.charAt(n.length() - 1) == w.charAt(w.length() - 1)
                        && !n.startsWith(w) && within(w, n)) {
                    if (found != null && found != source) {
                        return null;
                    }
                    found = source;
                }
            }
        }
        if (found == null) {
            return null;
        }
        for (Source source : sources.values()) {
            for (String name : source.mentions) {
                if (letters(name).equals(w)) {
                    return null;
                }
            }
        }
        return found;
    }

    /** Whether the letters of the first stand in the second in their order, with others between them. */
    private static boolean within(String shorter, String longer) {
        int at = 0;
        for (int i = 0; i < shorter.length(); i++) {
            at = longer.indexOf(shorter.charAt(i), at);
            if (at < 0) {
                return false;
            }
            at++;
        }
        return true;
    }

    /**
     * A sentence the style made begin with a small letter begins with a capital again: "Das
     * Bundeswirtschaftsministerium erklärt" became "bundeswirtschaftsministerium.de erklärt" in the first book of round
     * 4 on 11.12.2026; now "Bundeswirtschaftsministerium.de erklärt".
     */
    private static String capitalised(String sentence, String written) {
        if (sentence.equals(written) || sentence.isEmpty() || written.isEmpty()) {
            return sentence;
        }
        int first = sentence.codePointAt(0);
        if (!Character.isLowerCase(first) || !Character.isUpperCase(written.codePointAt(0))
                || sentence.matches("(?s)\\p{Ll}+\\p{Lu}.*")) {
            // a brand that writes itself so keeps its letters: "eSolarix erklärt"
            return sentence;
        }
        return new String(Character.toChars(Character.toUpperCase(first)))
                + sentence.substring(Character.charCount(first));
    }

    /**
     * The fourth rule on one sentence: when it holds a percentage in digits, all its markers name one and the same
     * source, that source is not of the first tier and the sentence does not name it as its speaker (by its site, its
     * publisher or the name the bracket would give it, {@link #namesAsSpeaker}), the bracket "(Angabe von …)", in English "(as stated by …)", is set before
     * the first marker that follows the percentage, else before the last marker. A source of which neither publisher
     * nor address is known is "eine einzelne Quelle", "a single source". The sentence as it is otherwise: a figure of
     * a statute, an authority, an accident insurer or a study, a figure two sources give, a sentence with a marker of
     * an unknown passage.
     */
    String withFigureNote(String sentence) {
        Matcher figure = FIGURE.matcher(sentence);
        if (!figure.find()) {
            return sentence;
        }
        Set<Integer> cited = new LinkedHashSet<Integer>();
        int at = -1;
        int last = -1;
        Matcher group = GROUP.matcher(sentence);
        while (group.find()) {
            for (String part : group.group(1).split(", ")) {
                if ("?".equals(part)) {
                    return sentence;
                }
                cited.add(Integer.valueOf(part));
            }
            if (at < 0 && group.start() >= figure.end()) {
                at = group.start();
            }
            last = group.start();
        }
        if (cited.size() != 1) {
            return sentence;
        }
        Source source = sources.get(cited.iterator().next());
        if (source == null || source.tier <= 1) {
            return sentence;
        }
        if (namesAsSpeaker(sentence, source)) {
            return sentence;
        }
        int place = at >= 0 ? at : last;
        int end = place;
        while (end > 0 && (sentence.charAt(end - 1) == ' ' || sentence.charAt(end - 1) == '\t')) {
            end--;
        }
        if (end == 0) {
            return sentence;
        }
        figureNotes++;
        return sentence.substring(0, end) + " " + figureNote(source.label, german) + " " + sentence.substring(place);
    }

    /**
     * Whether the sentence names the source as the one who speaks: one of its names, also with a genitive ending
     * ("des Handwerksblatts"), in a sentence that reports what somebody says ({@link VisibleAttribution#reported}:
     * "laut …", "nach Angaben …", "… stellt fest, dass"). A name that is a word of the language and stands as that
     * word names nobody: "wird der Betriebsrat informiert" of betriebsrat.com, "eine sichere Arbeit" of the magazine
     * "Sichere Arbeit".
     */
    private static boolean namesAsSpeaker(String sentence, Source source) {
        for (String name : source.spokenNames()) {
            // the subject of the sentence, before its verb: "Das Rechner-Portal zeigt am Beispiel …, dass …"
            if (Pattern.compile("^(?:(?:Die|Der|Das|The)\\s+)?(?iu:" + Pattern.quote(name) + ")(?:e?s)?\\s+\\p{Ll}")
                    .matcher(sentence).find()) {
                return true;
            }
        }
        if (!VisibleAttribution.reported(sentence)) {
            return false;
        }
        for (String name : source.spokenNames()) {
            if (Pattern.compile(NO_WORD_BEFORE + "(?iu:" + Pattern.quote(name) + ")(?:e?s)?" + NO_WORD_AFTER)
                    .matcher(sentence).find()) {
                return true;
            }
        }
        return false;
    }

    /** The bracket that says whose figure a sentence gives; the same wording every time. */
    static String figureNote(String label, boolean german) {
        if (label == null || label.trim().isEmpty()) {
            return german ? "(Angabe einer einzelnen Quelle)" : "(as stated by a single source)";
        }
        return (german ? "(Angabe von " : "(as stated by ") + label.trim() + ")";
    }

    /** The first three rules on one sentence: the role word before a name, the nameless speaker, the spelling. */
    private String named(String sentence, Set<Integer> cited, String paragraph) {
        List<Source> its = new ArrayList<Source>();
        for (Integer number : cited) {
            Source source = sources.get(number);
            if (source != null && !its.contains(source)) {
                its.add(source);
            }
        }
        if (its.isEmpty()) {
            return sentence;
        }
        String text = sentence;
        Source own = null;
        int owners = 0;
        for (Source source : its) {
            if (!source.spelling.isEmpty()) {
                text = Pattern.compile(NO_WORD_BEFORE + Pattern.quote(source.name) + NO_WORD_AFTER).matcher(text)
                        .replaceAll(Matcher.quoteReplacement(source.spelling));
            }
            if (source.ownInterest) {
                owners++;
                own = source;
            }
        }
        List<String> known = new ArrayList<String>();
        for (Source source : its) {
            for (String name : source.names) {
                known.add(Pattern.quote(name));
            }
        }
        if (!known.isEmpty()) {
            String name = "((?iu:" + String.join("|", known) + "))" + NO_WORD_AFTER + NO_RELATIVE_CLAUSE;
            // "nach Angaben des Herstellers Compdocs", "die Geräte des Anbieters Remato": the name alone
            text = Pattern.compile(NO_WORD_BEFORE + "des\\s+" + ROLE_GENITIVE + "\\s+" + name).matcher(text)
                    .replaceAll("von $1");
            // "nach Angaben der Hersteller Compdocs und Univio": the genitive of several, so "von" takes its place
            text = Pattern.compile(NO_WORD_BEFORE + "(" + SAID + ")\\s+der\\s+" + ROLE + "\\s+" + name).matcher(text)
                    .replaceAll("$1 von $2");
            // "gibt der Hersteller Compdocs an", "Der Hersteller Built-Smart-Hub führt aus", "laut dem Anbieter X"
            text = Pattern.compile(NO_WORD_BEFORE + "(?:[Dd]er|[Dd]em|[Dd]en)\\s+" + ROLE + "\\s+" + name)
                    .matcher(text).replaceAll("$1");
            text = Pattern.compile(NO_WORD_BEFORE + "([Ll]aut)\\s+" + ROLE + "\\s+" + name).matcher(text)
                    .replaceAll("$1 $2");
        }
        List<String> proper = new ArrayList<String>();
        for (Source source : its) {
            if (source.renamed.isEmpty()) {
                for (String one : source.names) {
                    proper.add(Pattern.quote(one));
                }
            }
        }
        if (!proper.isEmpty()) {
            // "laut einem Balkonkraftwerk-Fachhandel" of the site Balkonkraftwerk-Fachhandel: the indefinite article
            // makes the name a kind of shop; the name alone names the site (a word of the language is renamed above)
            Matcher one = Pattern.compile(NO_WORD_BEFORE + "([Ll]aut|[Gg]emäß)\\s+(?:einem|einer|eines)\\s+((?:"
                    + String.join("|", proper) + "))" + NO_WORD_AFTER).matcher(text);
            StringBuffer out = new StringBuffer();
            while (one.find()) {
                speakersNamed++;
                one.appendReplacement(out, "$1 $2");
            }
            text = one.appendTail(out).toString();
        }
        for (Integer number : cited) {
            Source source = sources.get(number);
            if (source != null && !source.renamed.isEmpty()) {
                text = siteNamed(text, source, number);
            }
        }
        if (owners == 1 && !own.shown().isEmpty() && !uses(text, own)) {
            Matcher nameless = NAMELESS.matcher(text);
            StringBuffer out = new StringBuffer();
            while (nameless.find()) {
                nameless.appendReplacement(out, Matcher.quoteReplacement(goesOn(nameless.group(2))
                        ? nameless.group(1) + " von " + written(own, paragraph) : nameless.group()));
            }
            text = nameless.appendTail(out).toString();
        }
        return text;
    }

    /**
     * The site's own name as a speaker, where it is a word of the language, put as the name the book gives the source:
     * "laut Balkonkraftwerk", "laut einem Balkonkraftwerk" become "laut balkonkraftwerk.blog", "nach Angaben von
     * Photovoltaik" becomes "nach Angaben von photovoltaik.info", "Die Betriebsrat gibt zudem an" becomes
     * "betriebsrat.com gibt zudem an", ", so Solaranlage" becomes ", so solaranlage.blog". The word as a word ("ein
     * Balkonkraftwerk besteht aus …", "der Betriebsrat hat ein Recht") stays: only a speaker's place changes.
     */
    private String siteNamed(String sentence, Source source, int number) {
        String name = "(?iu:" + Pattern.quote(source.name) + ")(?:s|es)?" + NO_HOST_AFTER;
        String to = Matcher.quoteReplacement(source.renamed);
        // the subject of a verb of saying only where what it says follows: "Das Balkonkraftwerk gibt 800 Watt an das
        // Hausnetz ab" and "Der Betriebsrat teilt seine Zustimmung mit" speak of the thing, not of the site
        // only the verbs a thing does not take: "Der Betriebsrat kritisiert, …" of the review of 11.12.2026 is the
        // works council a passage quotes, not the site
        String says = OPENS_SURELY + ")";
        // a word with its article and an attribute is the body, not the site: "laut dem Betriebsrat des
        // Unternehmens"; without an article only a genitive of "des" is one, since the subject of the clause may follow
        // ("wobei laut Balkonkraftwerk der Wechselrichter …")
        String alone = "(?!\\s+(?:des|der|eines|einer)\\s)";
        String bare = "(?!\\s+(?:des|eines)\\s)";
        // with its article the word is the thing ("Der Betriebsrat erklärt, dass er …"); with another one the site
        // ("Die Betriebsrat gibt an"), as the article the passages put before the word says
        List<String> unused = otherArticles(articlesOf(source.name));
        // an article no passage puts before the word: "(?!)" matches nothing where the passages use all three
        String others = unused.isEmpty() ? "(?!)" : String.join("|", unused);
        String text = sentence;
        String[][] rules = {
                {NO_WORD_BEFORE + "([Ll]aut|[Gg]emäß)\\s+(?:dem|der|den|des|einem|einer|eines|eine|ein)\\s+"
                        + name + alone, "$1 " + to},
                {NO_WORD_BEFORE + "([Ll]aut|[Gg]emäß)\\s+" + name + bare, "$1 " + to},
                {NO_WORD_BEFORE + "((?:[Nn]ach|[Ll]aut)\\s+" + SAID + ")\\s+(?:von\\s+(?:dem\\s+|einem\\s+)?|vom\\s+|des\\s+"
                        + "|der\\s+|eines\\s+|einer\\s+)" + name + alone, "$1 von " + to},
                {NO_WORD_BEFORE + "(?:" + others + ")\\s+" + name + says, to},
                {"^" + name + says, to},
                // a speaker at the end of the sentence only: "so" before a list or a noun phrase names nobody ("so
                // Photovoltaik, Solarthermie und Wärmepumpen", "so das Balkonkraftwerk mit 800 Watt")
                {"(,\\s*so)\\s+(?:der|die|das)\\s+" + name + alone + SENTENCE_END, "$1 " + to},
                {"(,\\s*so)\\s+" + name + bare + SENTENCE_END, "$1 " + to}};
        for (String[] rule : rules) {
            Matcher m = Pattern.compile(rule[0]).matcher(text);
            StringBuffer out = new StringBuffer();
            while (m.find()) {
                // only the speaker of the source's own claim: "Laut der Hanse … [11], wobei laut der Hanse … [24]"
                // names hanse.org [24] in its second place only
                if (!groupHolds(text, m.start(), m.end(), number)) {
                    continue;
                }
                sitesNamed++;
                m.appendReplacement(out, rule[1]);
            }
            text = m.appendTail(out).toString();
        }
        return text;
    }

    /** The frame of a next speaker in the sentence: "laut", "gemäß", "nach Angaben". */
    private static final Pattern NEXT_SPEAKER = Pattern.compile(NO_WORD_BEFORE + "(?:[Ll]aut|[Gg]emäß|[Nn]ach\\s+"
            + SAID + ")\\s");

    /**
     * Whether the marker groups of a speaker's claim cite the source with this number: the groups behind the speaker
     * up to the next speaker ("Laut der Hanse … [11], wobei laut der Hanse … [24]" names hanse.org [24] in its second
     * place only; "Laut Betriebsrat muss der Arbeitgeber, wie es § 87 BetrVG vorsieht [3], … abstimmen [34]" in its
     * first), or the last one before it where none follows (", so der Hersteller." after its group).
     */
    private static boolean groupHolds(String sentence, int start, int end, int number) {
        Matcher next = NEXT_SPEAKER.matcher(sentence);
        int limit = next.find(end) ? next.start() : sentence.length();
        Matcher group = GROUP.matcher(sentence);
        boolean behind = false;
        int from = end;
        while (from <= sentence.length() && group.find(from) && group.start() < limit) {
            behind = true;
            if (holdsNumber(group.group(1), number)) {
                return true;
            }
            from = group.end();
        }
        if (behind || group.find(end)) {
            return false;
        }
        String found = null;
        Matcher before = GROUP.matcher(sentence.substring(0, start));
        while (before.find()) {
            found = before.group(1);
        }
        return found != null && holdsNumber(found, number);
    }

    private static boolean holdsNumber(String group, int number) {
        for (String part : group.split(", ")) {
            if (part.equals(String.valueOf(number))) {
                return true;
            }
        }
        return false;
    }

    /**
     * The articles the passages of the book's sources put before a word, "der", "die", "das"; empty when they use
     * none. Any of them may be the word's own: "der Verbraucherzentrale" is its genitive, "die Verbraucherzentrale"
     * its subject.
     */
    private Set<String> articlesOf(String word) {
        Set<String> seen = new HashSet<String>();
        Pattern before = Pattern.compile(NO_WORD_BEFORE + "([Dd]er|[Dd]ie|[Dd]as)\\s+(?iu:" + Pattern.quote(word) + ")"
                + NO_HOST_AFTER);
        for (Source source : sources.values()) {
            Matcher m = before.matcher(source.passages);
            while (m.find()) {
                seen.add(m.group(1).toLowerCase(Locale.ROOT));
            }
        }
        return seen;
    }

    /** The articles none of the passages put before the word, as patterns of both cases; all three where they use none. */
    private static List<String> otherArticles(Set<String> seen) {
        List<String> out = new ArrayList<String>();
        for (String one : new String[]{"der", "die", "das"}) {
            if (!seen.contains(one)) {
                out.add("[" + Character.toUpperCase(one.charAt(0)) + one.charAt(0) + "]" + one.substring(1));
            }
        }
        return out;
    }

    /**
     * The publisher's spelling of a site's own name also in a sentence that does not cite the source: the book of
     * 10.12.2026 wrote "Sichere Arbeit" in the sentences that cite the magazine and "Sicherearbeit" in one that cites
     * another source; "Compdocs" beside "CompDocs". Only a name the book calls the source by, written exactly so, and
     * never one that is a word of the language.
     */
    private String spelledEverywhere(String sentence, Set<Integer> cited) {
        String text = sentence;
        for (Map.Entry<Integer, Source> entry : sources.entrySet()) {
            Source source = entry.getValue();
            if (cited.contains(entry.getKey()) || source.spelling.isEmpty() || !source.renamed.isEmpty()) {
                continue;
            }
            text = Pattern.compile(NO_WORD_BEFORE + Pattern.quote(source.name) + NO_WORD_AFTER).matcher(text)
                    .replaceAll(Matcher.quoteReplacement(source.spelling));
        }
        return text;
    }

    /** One speaker the sentence names: where its words stand, the name or role, and how a name would replace it. */
    private static final class Speaker {
        final int start;
        final int end;
        final String said;
        final String frame;
        final boolean role;
        /** Whether words hang on the role that say whose it is ("des Verbands der Privatangestellten"). */
        final boolean attribute;
        /** The article before a speaker at the end of the sentence (", so der Hersteller"); {@code ""} for none. */
        final String article;
        /**
         * Whether the words are a speaker by their frame alone: not so for the subject of a verb a thing takes too
         * ({@link #SAYS_TOO}).
         */
        boolean surely = true;

        Speaker(int start, int end, String said, String frame, boolean role, boolean attribute) {
            this(start, end, said, frame, role, attribute, "");
        }

        Speaker(int start, int end, String said, String frame, boolean role, boolean attribute, String article) {
            this.start = start;
            this.end = end;
            this.said = said;
            this.frame = frame;
            this.role = role;
            this.attribute = attribute;
            this.article = article == null ? "" : article;
        }

        /** Whether the speaker stands at the end of its sentence after ", so" ({@link #END_TAG}). */
        boolean endTag() {
            return "so".equals(frame);
        }

        /** The words that name the source in its place: "laut Stern", "nach Angaben von Stern", "Inoutic". */
        String replacement(String name) {
            if (frame.isEmpty()) {
                return name;
            }
            boolean of = frame.matches("(?s).*(?:" + SAID + ")$");
            // "nach Angaben vom Umweltbundesamt" takes a name as "nach Angaben von Tagesschau"
            return frame.replaceAll("\\svom$", " von") + (of ? " von " : " ") + name;
        }
    }

    /** The speakers of a sentence after "laut", "gemäß", "nach Angaben", and as the subject of a verb of saying. */
    private static List<Speaker> speakers(String sentence) {
        List<Speaker> out = new ArrayList<Speaker>();
        Matcher framed = FRAMED.matcher(sentence);
        while (framed.find()) {
            String said = framed.group(2);
            // "so laut" that {@link #SO_LAUT} left: a clause of how loud ("so laut der Lüfter auch ist") or a speaker
            // inside examples ("so laut Mieterbund Berlin und Bayern"); between commas it is a speaker ("Der Netzbezug
            // sinkt, so laut Verbraucherzentrale, um bis zu 20 Prozent", the second review of 11.12.2026)
            if (framed.group(1).matches("[Ll]aut") && SO_BEFORE.matcher(sentence.substring(Math.max(0,
                    framed.start() - 4), framed.start())).find() && !BETWEEN_COMMAS.matcher(sentence)
                    .region(framed.end(2), sentence.length()).lookingAt()) {
                continue;
            }
            // a statute or a norm is no speaker: "gemäß Art. 9 DSGVO", "gemäß DIN VDE 0100-551"
            if (said.endsWith(".") || DIGIT_NEXT.matcher(sentence).region(framed.end(2), sentence.length())
                    .lookingAt()) {
                continue;
            }
            boolean role = ROLE_WORD.matcher(said.split("\\s+")[0]).matches();
            // a role word with a name behind it is that name ("laut dem Anbieter Compdocs")
            if (role && said.indexOf(' ') > 0) {
                said = said.substring(said.indexOf(' ') + 1);
                role = false;
            }
            out.add(new Speaker(framed.start(), framed.end(), said, framed.group(1), role,
                    !framed.group(3).trim().isEmpty()));
        }
        Matcher tag = END_TAG.matcher(sentence);
        if (tag.find()) {
            String said = tag.group(3);
            boolean role = ROLE_WORD.matcher(said.split("\\s+")[0]).matches();
            if (role && said.indexOf(' ') > 0) {
                said = said.substring(said.indexOf(' ') + 1);
                role = false;
            }
            out.add(new Speaker(tag.start(1), tag.end(), said, tag.group(1), role, false, tag.group(2)));
        }
        Matcher subject = SUBJECT.matcher(sentence);
        if (subject.find()) {
            String said = subject.group(1);
            // a pronoun or an article without its noun names nobody ("Das unterstreicht, …", "Ein Ausfall weist
            // darauf hin, …")
            if (!PRONOUN.matcher(said.split("\\s+")[0]).matches()) {
                Speaker one = new Speaker(subject.start(), subject.end(), said, "",
                        ROLE_WORD.matcher(said.split("\\s+")[0]).matches(), said.indexOf(' ') > 0);
                one.surely = SUBJECT_SURELY.matcher(sentence).lookingAt();
                out.add(one);
            }
        }
        out.sort((a, b) -> a.start - b.start);
        return out;
    }

    /**
     * Whose words a sentence gives, put in line with the sources it cites. A speaker that is none of the cited sources
     * (the book of 10.12.2026: "Die Verbraucherzentrale gibt an, dass … [34]" where [34] is inoutic.de; "laut HTW Berlin
     * … [29]" where [29] is n-tv.de; "Laut einem Anbieter eines Balkonkraftwerks … [1]" where [1] is stern.de) is read
     * against the cited passages of the one source of the marker group behind it:
     * <ul>
     * <li>a role without a name and without words of its own behind it ("laut einem Anbieter"), of a source that speaks
     * for its own interest, is that source: its name takes the role's place, unless the sentence uses the name as a
     * word;</li>
     * <li>a name the passage holds, or a role of a source without an interest of its own whose passage holds a
     * quotation, is quoted by the source: the fixed bracket "(zitiert nach …)" before the group says so;</li>
     * <li>another source of the book after "laut" or "nach Angaben" for a claim of two or three sources none of whose
     * passages holds it is those sources, by their names ("laut Solarkasten [7, 61]" becomes "laut Rechner-Portal und
     * Cosci [7, 61]");</li>
     * <li>anything else stays and is counted ({@link #speakersLeft}).</li>
     * </ul>
     * A speaker that names a cited source (its site, its publisher, the name the book gives it, also as a part:
     * "Energieagentur" of "ThEGA - Energieagentur des Landes Thüringen"), a sentence that names the group's source
     * elsewhere or already says "zitiert nach", a group of several sources or of a passage the book does not know, and
     * a source whose passages the style was not given stay as they are.
     */
    String credited(String sentence) {
        if (sentence.contains("zitiert nach")) {
            return sentence;
        }
        List<Speaker> found = speakers(sentence);
        List<Source> all = new ArrayList<Source>();
        Matcher every = GROUP.matcher(sentence);
        while (every.find()) {
            for (String part : every.group(1).split(", ")) {
                Source one = "?".equals(part) ? null : sources.get(Integer.valueOf(part));
                if (one != null && !all.contains(one)) {
                    all.add(one);
                }
            }
        }
        String text = sentence;
        for (int k = found.size() - 1; k >= 0; k--) {
            Speaker speaker = found.get(k);
            Matcher group = GROUP.matcher(text);
            // the group of its claim: the next one behind the speaker, or, for a speaker that ends the sentence, the
            // last one before it ("… [58], so HTW Berlin.")
            boolean behind = group.find(speaker.end);
            String numbers = behind ? group.group(1) : null;
            if (!behind && ENDS_SENTENCE.matcher(text).region(speaker.end, text.length()).lookingAt()) {
                Matcher before = GROUP.matcher(text.substring(0, speaker.start));
                while (before.find()) {
                    numbers = before.group(1);
                }
            }
            if (numbers == null) {
                continue;
            }
            List<Source> its = new ArrayList<Source>();
            boolean unknown = false;
            for (String part : numbers.split(", ")) {
                Source one = "?".equals(part) ? null : sources.get(Integer.valueOf(part));
                unknown |= one == null;
                if (one != null && !its.contains(one)) {
                    its.add(one);
                }
            }
            // the source of its own claim stays; the word the book is about stays a speaker to look at even where the
            // sentence cites a source of that name further on ("Laut der Hanse … [11], … [24]" with hanse.org [24]);
            // another speaker that names a source the sentence cites elsewhere stays ({@link #subject})
            if (namesAny(speaker.said, its)) {
                continue;
            }
            boolean subject = !speaker.role && aboutSubject(speaker.said);
            if (!subject && namesAny(speaker.said, all)) {
                continue;
            }
            if (speaker.endTag() && !endSpeaker(speaker, its)) {
                // ", so" before an example of what the sentence names: "mehrere Faktoren …, so Standort", "mehrere
                // Akteure, so Verbände"; not counted, it is no speaker
                continue;
            }
            if (!speaker.surely && !speaker.role && !namedByAny(its, speaker.said)) {
                // the subject of a verb a thing takes too that no cited passage names as a speaker: "Die Smartwatch
                // weist darauf hin, wenn …", "Das Beispiel macht deutlich, …"; not counted, it is no speaker
                continue;
            }
            if (document(speaker)) {
                // a document the sentence follows is no speaker, for any number of cited sources: "gemäß der
                // Betriebsanleitung" of n-tv.de got "(zitiert nach n-tv.de)" (A34 of the closing run, 12.12.2026)
                continue;
            }
            if (GENERIC.matcher(speaker.said).matches() && its.size() > 1) {
                // "laut mehreren Quellen [4, 23]", as {@link #withNameBeforeGroup} writes it: the cited sources
                continue;
            }
            if (!unknown && its.size() > 1 && its.size() <= 3 && !speaker.frame.isEmpty() && !speaker.endTag()
                    && !speaker.role && !speaker.attribute && !colonAfter(text, speaker.end)
                    && otherSource(speaker.said, null) != null && !heldByAny(its, speaker.said)
                    && !heldByAny(its, speaker.said.split("\\s+")[0])) {
                // another source of the book after "laut" for a claim of several sources none of whose passages
                // names it ("Eine gute Ausrichtung trägt laut Solarkasten zu einem attraktiven Ertrag bei [7, 61]" of
                // rechner-portal.de and cosci.de, round 5): the sources that say it, each by its name and frame
                String outside = text.substring(0, speaker.start) + " " + text.substring(speaker.end);
                String names = namesOf(its, outside, speaker);
                if (!names.isEmpty()) {
                    text = text.substring(0, speaker.start) + names + text.substring(speaker.end);
                    speakersNamed++;
                    continue;
                }
            }
            if (unknown || its.size() != 1) {
                speakersLeft += speaker.role ? 0 : 1;
                continue;
            }
            Source source = its.get(0);
            String outside = text.substring(0, speaker.start) + " " + text.substring(speaker.end);
            if (GENERIC.matcher(speaker.said).matches() && !source.shown().isEmpty() && !usesName(outside, source)
                    && !speaker.attribute && !OWNER_BEHIND.matcher(text).region(speaker.end, text.length())
                    .lookingAt()) {
                // "laut einer Quelle [14]", "laut der Passage [10]": the source the marker names, by its name; a word
                // with its owner behind it ("laut der Beschreibung des Verbands", "… von X") stays
                text = text.substring(0, speaker.start) + speaker.replacement(source.shown())
                        + text.substring(speaker.end);
                speakersNamed++;
                continue;
            }
            String passages = source.passages.toString();
            // without the cited passages nothing is known of whom the source quotes
            if (source.shown().isEmpty() || passages.isEmpty() || mentions(outside, source)) {
                continue;
            }
            String first = speaker.said.split("\\s+")[0];
            if (ARTICLE.matcher(first).matches()) {
                // an article in capitals opens a title or a heading, not a name ("Laut DIE HANSE: Die Anfänge")
                speakersLeft++;
                continue;
            }
            if (!speaker.role && (statute(first, passages + "\n" + text)
                    || (speaker.endTag() || !speaker.surely) && LAW_LIKE.matcher(speaker.said).matches()
                    && !voiced(passages, speaker.said))) {
                // a law or a rule is no speaker: "laut BetrVG", "gemäß der DSGVO"
                continue;
            }
            if (!speaker.role && itself(first, passages, source)) {
                // the source by its short name or as "das Unternehmen" on its own page: nobody it quotes
                continue;
            }
            // at the end of the sentence another source of the book may be an example ("Mehrere Hersteller bieten
            // Speicher an, so Ecoflow [30]", "so Berlin" of berlin.de): its name stays
            Source other = speaker.frame.isEmpty() || speaker.endTag() ? null : otherSource(speaker.said, source);
            if (other != null && !speaker.attribute && !holds(passages, first) && !colonAfter(text, speaker.end)
                    && !usesName(outside, source)) {
                // another source of the book after "laut" or "nach Angaben", for a claim of a source whose passages
                // do not name it ("laut Sofatutor … [2]" of unserevorfahren.de): the source that says it, by its name.
                // Never the subject of a verb of saying: "Das Umweltbundesamt empfiehlt … [12]" quoted by a news site
                // must not become the news site's advice
                text = text.substring(0, speaker.start) + speaker.replacement(source.shown())
                        + text.substring(speaker.end);
                speakersNamed++;
                continue;
            }
            // a role the passage itself gives the word: quoted. On a site with an interest of its own only a role with
            // a name that is not the site's ("Der Verband VDE empfiehlt …" on a seller's site), not its own words
            // ("Wir empfehlen, nur Geräte eines zertifizierten Anbieters zu kaufen")
            String role = ROLE_ENDING.matcher(first).replaceAll("");
            boolean roleSpeaks = speaker.role && (source.ownInterest ? namedAsSpeaker(passages, role)
                    || roleWithOtherName(passages, role, source) : speaks(passages, role));
            if (speaker.role && source.ownInterest && !speaker.attribute && !usesName(outside, source)
                    && !roleSpeaks && !roleOfAnother(passages, role) && !othersSpeak(passages, source)) {
                // "laut einem Anbieter" of a maker's own site: the maker, by its name
                text = text.substring(0, speaker.start) + speaker.replacement(source.shown())
                        + text.substring(speaker.end);
                speakersNamed++;
                continue;
            }
            // the site's own word of a source the book calls by its host ("Laut Verbraucherzentrale", "Laut
            // Balkonkraftwerk") is quoted only where a passage names it as its speaker: "laut Verbraucherzentrale"
            // a speaker at the end of the sentence or of a verb a thing takes too only where the passage gives it the
            // word, by all its words ("so die Deutsche Umwelthilfe" is not "den deutschen Haushalten" of a passage)
            boolean tentative = speaker.endTag() || !speaker.surely;
            boolean quoted = speaker.role ? roleSpeaks || !source.ownInterest && QUOTATION.matcher(passages).find()
                    : tentative ? namedAsSpeaker(passages, speaker.said)
                    : siteWord(speaker.said) ? namedAsSpeaker(passages, first)
                    : speaks(passages, speaker.said.indexOf(' ') > 0 ? speaker.said : first);
            if (quoted && speaker.endTag() && (abbreviationAt(text, speaker)
                    || CLOSES.matcher(text).region(speaker.end, text.length()).lookingAt())) {
                // "so Tesla Inc." keeps the full stop of its name, "(„…“, so HTW Berlin)" its bracket: no bracket
                // between them
                quoted = false;
            }
            if (quoted && (!behind || speaker.endTag())) {
                // the bracket behind the speaker that ends the sentence: "…, so HTW Berlin (zitiert nach n-tv.de)."
                text = text.substring(0, speaker.end) + " (zitiert nach " + source.shown() + ")"
                        + text.substring(speaker.end);
                quotesCredited++;
            } else if (quoted) {
                int end = group.start();
                while (end > 0 && text.charAt(end - 1) == ' ') {
                    end--;
                }
                text = text.substring(0, end) + " (zitiert nach " + source.shown() + ") " + text.substring(group.start());
                quotesCredited++;
            } else if (!tentative || speaker.endTag() && nameLike(speaker.said)) {
                speakersLeft++;
            }
        }
        return text;
    }

    /**
     * The names of the sources as one speaker ("Rechner-Portal und Cosci"), {@code ""} where one of them has none or
     * the sentence already names one of them elsewhere.
     */
    private static String namesOf(List<Source> its, String outside, Speaker speaker) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < its.size(); i++) {
            Source source = its.get(i);
            if (source.shown().isEmpty() || mentions(outside, source) || usesName(outside, source)) {
                return "";
            }
            // each name with its own frame ("laut A und laut B"): one "laut" before two names would read as one
            // speaker of two names and is what the rule of one name per speaker counts as two speakers in one
            String named = speaker.replacement(source.shown());
            if (i > 0 && !speaker.frame.isEmpty()) {
                named = Character.toLowerCase(named.charAt(0)) + named.substring(1);
            }
            out.append(i == 0 ? "" : i == its.size() - 1 ? " und " : ", ").append(named);
        }
        return out.toString();
    }

    /** What ends a name with a full stop of its own: "Tesla Inc.", "Hansen & Co."; not "SolarCo". */
    private static final Pattern ABBREVIATION = Pattern.compile("(?:^|[\\s&])(?:Inc|Ltd|Corp|Co|Bros|Jr)$");
    /** A closing bracket right behind a speaker. */
    private static final Pattern CLOSES = Pattern.compile("\\s*\\)");

    /** Whether the speaker's last word is an abbreviation whose full stop the sentence's stop is too. */
    private static boolean abbreviationAt(String text, Speaker speaker) {
        return speaker.end < text.length() && text.charAt(speaker.end) == '.'
                && ABBREVIATION.matcher(speaker.said).find();
    }

    /** Whether a passage of one of the sources names the words as the one who speaks ({@link #namedAsSpeaker}). */
    private static boolean namedByAny(List<Source> its, String said) {
        for (Source source : its) {
            if (source.passages.length() > 0 && namedAsSpeaker(source.passages.toString(), said)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the passages use the role word for somebody else: as the end of another word ("Branchenverband",
     * "Modulhersteller") or before what such a party gives ("Herstellerangaben", "Herstellerhinweise"). On a seller's
     * page "so der Hersteller" is then the maker the seller cites, not the seller (the review of 11.12.2026). A thing
     * of the role is none ("Herstellergarantie" on the maker's own page, "Verbandsmitglieder", the second review).
     */
    private static boolean roleOfAnother(String passages, String role) {
        if (role.length() < 4) {
            return false;
        }
        Matcher word = Pattern.compile("(?iu)" + NO_WORD_BEFORE + "(?:([\\p{L}]{3,}-?)" + Pattern.quote(role)
                + "(?:s|es|n|en|in|innen)?|" + Pattern.quote(role) + "-?(?:angabe|information|hinweis|aussage"
                + "|empfehlung|datenblatt|dokumentation|anleitung|beschreibung|daten)\\p{L}*)" + NO_WORD_AFTER)
                .matcher(passages);
        return word.find();
    }

    /**
     * Whether the passages give the word to a speaker other than the source ({@link #speakers}: "Laut Hoymiles beträgt
     * die Garantie …" on a seller's page): "so der Hersteller" may then be that one, not the seller (the second review
     * of 11.12.2026). A statute, a norm and a role word are none.
     */
    private static boolean othersSpeak(String passages, Source source) {
        for (String one : PASSAGE_SENTENCE.split(passages)) {
            for (Speaker speaker : speakers(one)) {
                if (speaker.endTag() || !speaker.surely || speaker.role
                        || namesAny(speaker.said, Collections.singletonList(source))
                        || statute(speaker.said.split("\\s+")[0], one) || PRONOUN.matcher(speaker.said.split("\\s+")[0])
                        .matches()) {
                    continue;
                }
                return true;
            }
        }
        return false;
    }

    /**
     * Whether words after ", so" at the end of a sentence name a speaker and no example of what the sentence names
     * (the review of 11.12.2026 against reading such words at all: "Mehrere Faktoren bestimmen den Ertrag, so
     * Standort", "so Verbände"): a role in the singular ("so der Hersteller"); words the cited passages name as the
     * one who speaks, all of them ({@link #namedAsSpeaker}); one word that is a name by its letters ({@link #nameLike}:
     * "SolarEdge", "Solarspeicher24") and that no cited passage holds, as written and counted. Places, products, laws
     * and other sources of the book named as examples ("so Nordrhein-Westfalen", "so der Hoymiles HMS-800", "so das
     * EEG", "so Berlin" of berlin.de, "so der PowerStream" of a passage that names it among others, the second review
     * of 11.12.2026) are none of these.
     */
    private boolean endSpeaker(Speaker speaker, List<Source> its) {
        if (speaker.role) {
            return "der".equals(speaker.article);
        }
        return namedByAny(its, speaker.said) || nameLike(speaker.said) && !heldByAny(its, speaker.said);
    }

    /**
     * Whether one word is a name by its letters: a capital after a small letter ("SolarEdge", "BNetzA") or a digit
     * after a letter ("Solarspeicher24"). A place ("Nordrhein-Westfalen"), a short name in capitals ("NRW", "EEG")
     * and a noun are not, by their letters alone.
     */
    private static boolean nameLike(String said) {
        return said.indexOf(' ') < 0 && Pattern.compile("\\p{Ll}\\p{Lu}|\\p{L}\\d").matcher(said).find();
    }

    /** Whether a passage of one of the sources holds the words at all ({@link #holds}). */
    private static boolean heldByAny(List<Source> its, String said) {
        for (Source source : its) {
            if (holds(source.passages.toString(), said)) {
                return true;
            }
        }
        return false;
    }

    /** "so" right before a frame. */
    private static final Pattern SO_BEFORE = Pattern.compile("(?:^|[^\\p{L}])[Ss]o\\s+$");
    /** A speaker between commas, the sentence going on in small words: "…, so laut Verbraucherzentrale, um bis zu". */
    private static final Pattern BETWEEN_COMMAS = Pattern.compile("\\s*(?:\\[[^\\]]*\\]\\s*)?,\\s+\\p{Ll}");
    /**
     * A short name of a law by its letters: "EEG", "EnWG", "BauGB", "StVO". After ", so" or before a verb a thing takes
     * too it is no speaker the passage quotes ("so das EEG"); as the frame's speaker ("laut BSG") it stays a question
     * of {@link #statute}.
     */
    private static final Pattern LAW_LIKE = Pattern.compile("\\p{Lu}[\\p{L}]{1,4}(?:G|GB|VO)");

    /** An article, in any case: the first word of a heading taken for a speaker. */
    private static final Pattern ARTICLE = Pattern.compile("(?iu:der|die|das|dem|den|des|ein|eine|einem|einen|einer"
            + "|eines)");

    /** Whether the first word of a speaker is a word of the book's title ({@link #subject(String)}). */
    private boolean aboutSubject(String said) {
        String word = said.split("\\s+")[0].replaceAll("[^\\p{L}\\d-]", "");
        return word.length() >= 4 && SourceNames.ofSubject(word, title);
    }

    /**
     * Another source of the book that the words of a speaker name as a whole, by its site, its publisher or the name
     * the book gives it; {@code null} for none.
     */
    private Source otherSource(String said, Source cited) {
        String whole = letters(said);
        if (whole.length() < 4) {
            return null;
        }
        for (Source source : sources.values()) {
            if (source == cited) {
                continue;
            }
            for (String name : source.spokenNames()) {
                if (whole.equals(letters(name))) {
                    return source;
                }
            }
        }
        return null;
    }

    /** Whether a colon follows the speaker: it introduces what a heading or a quotation says. */
    private static boolean colonAfter(String text, int end) {
        int at = end;
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        return at < text.length() && text.charAt(at) == ':';
    }

    /** Whether the words of a speaker name one of the sources, by any of its names, as a whole or as a part. */
    private static boolean namesAny(String said, List<Source> sources) {
        String whole = letters(said);
        for (Source source : sources) {
            for (String name : source.spokenNames()) {
                String known = letters(name);
                if (known.length() < 3) {
                    continue;
                }
                if (whole.contains(known) || known.contains(whole)) {
                    return true;
                }
                for (String word : said.split("\\s+")) {
                    String part = letters(word);
                    if (part.length() >= 4 && known.contains(part)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** Whether the text names the source by a name a reader takes for it. */
    private static boolean mentions(String text, Source source) {
        for (String name : source.spokenNames()) {
            if (name.length() >= 3 && Pattern.compile(NO_WORD_BEFORE + "(?iu:" + Pattern.quote(name) + ")"
                    + NO_WORD_AFTER).matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the sentence uses the name the book calls the source by as a word of its own ("der Betriebsrat" of a
     * source called Betriebsrat): put in as the speaker, it would make that word the speaker.
     */
    private static boolean usesName(String sentence, Source source) {
        return Pattern.compile(NO_WORD_BEFORE + "(?iu:" + Pattern.quote(source.shown()) + ")").matcher(sentence).find();
    }

    /**
     * Whether a passage text holds a word as a word, in any case, with a genitive ending or none. A full stop inside
     * the word stays ("MachdeinStrom.de"): without it the word is one the passage never writes.
     */
    private static boolean holds(String passages, String word) {
        String w = clean(word);
        if (word.trim().indexOf(' ') > 0) {
            return w.length() >= 3 && Pattern.compile(name(word)).matcher(passages).find();
        }
        return w.length() >= 3 && Pattern.compile(NO_WORD_BEFORE + "(?iu:" + Pattern.quote(w) + ")(?:s|es|n|e|en)?"
                + NO_WORD_AFTER).matcher(passages).find();
    }

    /**
     * Whether the passages give the word to a speaker: a sentence of theirs holds it and reports what anyone says
     * ({@link VisibleAttribution#reported}) or quotes ("Die Verbraucherzentrale empfiehlt …", "„…“, sagt der
     * Verband"). A device or a thing the passage only names ("Die App zeigt die Werte") is none.
     */
    private static boolean speaks(String passages, String word) {
        for (String one : PASSAGE_SENTENCE.split(passages)) {
            // a quotation with its speaker is reported ("„…“, sagt der Verband"); a term in quotation marks is not
            if (holds(one, word) && (VisibleAttribution.reported(one) || COLON_QUOTE.matcher(one).find()
                    || credits(one, word))) {
                return true;
            }
        }
        return false;
    }

    /**
     * A line that names where a text comes from: "(Quelle: HTW Berlin)" behind a sentence of n-tv.de, "Quelle,
     * Newsletter von MachdeinStrom.de: https://…" behind a quotation on balkon.solar (the round-4 books of 11.12.2026,
     * where "Laut HTW Berlin … [58]" and "Laut MachdeinStrom.de … [22]" got no "zitiert nach").
     */
    private static final Pattern CREDIT = Pattern.compile(credit());
    /**
     * What a credit line names, up to 100 characters: its first item, not past a comma, its closing bracket or the end
     * of its sentence ("(Quelle: Verbraucherzentrale, Beispielrechnung für Berlin)" credits no Berlin, the second
     * review of 11.12.2026); a full stop inside a name stays ("MachdeinStrom.de").
     */
    private static final String CREDITED = "(?:[^\\n.!?),;]|[.!?](?=\\S)){0,100}?";

    /**
     * A credit line opens a line, a bracket or a sentence: "(Quelle: HTW Berlin)", "Quelle, Newsletter von …"; the
     * noun in a sentence is none ("eine kostenlose Quelle, die …", "Schriftliche Quellen, etwa aus Lübeck", the review
     * of 11.12.2026).
     */
    private static String credit() {
        return "(?:^|(?<=[\\n(])|(?<=[.!?:\"“”„»«)][ \\t]{0,3}))[ \\t]*(?:Quelle\\s*[:,]|Quellen\\s*:"
                + "|Quellenangabe\\s*:)";
    }

    /** Whether a sentence of the passages names the word as where it comes from, behind "Quelle:" ({@link #CREDIT}). */
    private static boolean credits(String passageSentence, String word) {
        Matcher credit = CREDIT.matcher(passageSentence);
        Pattern behind = Pattern.compile("^" + CREDITED + NO_WORD_BEFORE + name(word));
        while (credit.find()) {
            if (clean(word).length() >= 3 && behind.matcher(passageSentence.substring(credit.end())).find()) {
                return true;
            }
        }
        return false;
    }

    /** A word as a passage would write it: its letters, digits, "&", "-" and a full stop inside it. */
    private static String clean(String word) {
        return word.replaceAll("[^\\p{L}\\d&.-]", "").replaceAll("^\\.+|\\.+$", "");
    }

    /**
     * Whether a sentence of the passages has the words as its speaker ({@link #speakers}): "laut Verbraucherzentrale",
     * all words of a name of several ("nach Forschern der HTW Berlin", "der Deutschen Umwelthilfe" for "Deutsche
     * Umwelthilfe").
     */
    private static boolean namedAsSpeaker(String passages, String word) {
        return namedAsSpeaker(passages, word, false);
    }

    /**
     * Whether a sentence of the passages gives the words a verb of saying ("Die DLG fordert, …", "„…“, sagt das BAG"):
     * a short name like a law's is then a speaker ({@link #LAW_LIKE}), "laut EEG" in a passage makes none.
     */
    private static boolean voiced(String passages, String word) {
        return namedAsSpeaker(passages, word, true);
    }

    /** Verbs of saying of a speaker before or after them ({@link #namedAsSpeaker}). */
    private static final String SAYING = "(?:rechnet|warnt|warnte|rät|riet|empfiehlt|empfahl|betont|betonte|erklärt"
            + "|erklärte|kritisiert|kritisierte|fordert|forderte|schätzt|schätzte|hält|sieht|sagt|sagte|schreibt"
            + "|schrieb|berichtet|berichtete|meldet|meldete|meint|meinte|urteilt|urteilte|entschied)(?![\\p{L}])";
    /**
     * Who gives "nach …" its words: "nach Forschern der HTW Berlin", "Nach Berechnungen der Verbraucherzentrale"; not
     * "Nach Kriegen der Hanse", "Nach Erfahrungen der Niederlande" (the second review of 11.12.2026).
     */
    private static final String GIVERS = "(?:Forschern|Forscherinnen|Experten|Expertinnen|Fachleuten|Wissenschaftlern"
            + "|Berechnungen|Schätzungen|Einschätzungen|Erhebungen|Untersuchungen|Erkenntnissen|Messungen|Auswertungen"
            + "|Prognosen|Analysen|Ergebnissen|Daten|Zahlen|Studien)";

    private static boolean namedAsSpeaker(String passages, String word, boolean voicedOnly) {
        String w = letters(word);
        String clean = clean(word);
        if (clean.length() >= 3) {
            String it = name(word);
            // "Wie die Verbraucherzentrale betont,", "der Verbraucherzentrale zufolge", "Nach Berechnungen der
            // Verbraucherzentrale", "Die Verbraucherzentrale rechnet vor, dass", "„…“, sagt der Verband"
            // a verb a thing has too speaks only with its particle at the end of its clause: "gibt … an", "teilt …
            // mit", "weist … hin", "stellt … klar"; not "Die Hanse gab ihren Mitgliedern Schutz an den Küsten", "Das
            // Balkonkraftwerk gibt 800 Watt an das Hausnetz ab". "Wie X" takes a verb of saying: "Wie der Hersteller
            // mitteilt,". ", so X" at the end of a passage's sentence names examples as often as a speaker ("Einige
            // Hansestädte hatten besonderes Gewicht, so Lübeck.", the second review of 11.12.2026): none of these
            String particle = "(?:gibt|gab|teilt|teilte|weist|wies|stellt|stellte)\\s+(?:[^.!?;]{0,120}?\\s)?"
                    + "(?:an|mit|hin|klar)(?=\\s*(?:[,.;:!?]|$))";
            String voiced = "(?:^|[.!?]\\s+)[Ww]ie\\s+(?:(?:der|die|das)\\s+)?" + it + "(?:\\s+[^.!?;,]{0,60}?)?\\s+(?:"
                    + SAYING + "|(?:mitteilt|mitteilte|angibt|angab|hinweist|hinwies|ausführt|ausführte|feststellt"
                    + "|feststellte|hervorhebt|hervorhob|darlegt|darlegte|vorrechnet|vorrechnete|klarstellt"
                    + "|klarstellte)(?![\\p{L}]))"
                    + "|[,:“”\"»«]\\s*" + SAYING + "\\s+(?:(?:der|die|das)\\s+)?" + it
                    + "|(?:^|[.!?]\\s+|[“”\"»«]\\s*)(?:(?:Auch|Zudem|Ebenso)\\s+)?(?:Die|Der|Das|die|der|das)\\s+" + it
                    // what hangs on the word before its verb: "Der Verband der Elektrotechnik … (VDE) empfiehlt"
                    + "(?:[^.!?;]{0,100}?)?\\s+(?:" + ADVERB + "\\s+)?(?:" + SAYING + "|" + particle + ")";
            String framed = voiced
                    + "|" + NO_WORD_BEFORE + it + "\\s+zufolge"
                    // "(Quelle: Verbraucherzentrale)" ({@link #CREDIT})
                    + "|" + CREDIT.pattern() + CREDITED + NO_WORD_BEFORE + it
                    + "|" + NO_WORD_BEFORE + "[Nn]ach\\s+(?:" + SAID + "|" + GIVERS + ")\\s+"
                    + "(?:(?:der|des|von|vom)\\s+)?" + it;
            if (Pattern.compile(voicedOnly ? voiced : framed).matcher(passages).find()) {
                return true;
            }
        }
        if (voicedOnly) {
            return false;
        }
        boolean several = word.trim().indexOf(' ') > 0;
        for (String one : PASSAGE_SENTENCE.split(passages)) {
            for (Speaker speaker : speakers(one)) {
                if (speaker.endTag() || !speaker.surely) {
                    continue;
                }
                String said = letters(several ? speaker.said : speaker.said.split("\\s+")[0]);
                if (!w.isEmpty() && said.startsWith(w) && said.length() - w.length() <= 2) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * A name as passages write it: one word in any case with an ending ("Verbraucherzentrale", "des
     * Mieterbunds"); several words each with its capital and its ending, a hyphen or a space between them ("der
     * Deutschen Umwelthilfe" for "Deutsche Umwelthilfe", "HTW Berlin"), so an adjective written small is none ("den
     * deutschen Haushalten", the second review of 11.12.2026).
     */
    private static String name(String word) {
        List<String> parts = new ArrayList<String>();
        for (String one : word.trim().split("\\s+")) {
            if (!clean(one).isEmpty()) {
                parts.add(clean(one));
            }
        }
        if (parts.size() <= 1) {
            return "(?iu:" + Pattern.quote(clean(word)) + ")(?:s|es|n|en)?" + NO_WORD_AFTER;
        }
        List<String> out = new ArrayList<String>();
        for (String part : parts) {
            if (!part.matches("\\p{Lu}\\p{Ll}{3,}")) {
                // "HTW", "e.V.", "NRW", "Solarspeicher24": as written
                out.add(Pattern.quote(part) + "(?:s)?");
                continue;
            }
            String stem = part.replaceAll("(?:en|em|er|es|e)$", "");
            stem = stem.length() >= 4 ? stem : part;
            out.add(Pattern.quote(stem.substring(0, 1)) + "(?iu:" + Pattern.quote(stem.substring(1)) + ")"
                    + "(?:e|en|em|er|es|n|s)?");
        }
        return NO_WORD_BEFORE + String.join("[\\s-]+", out) + NO_WORD_AFTER;
    }

    /**
     * Whether a reported sentence of the passages names the role with a name behind it that is not the source's own
     * ("Der Verband VDE empfiehlt …").
     */
    private static boolean roleWithOtherName(String passages, String role, Source source) {
        Pattern named = Pattern.compile(NO_WORD_BEFORE + "(?iu:" + Pattern.quote(role) + ")(?:s|es|n|en|e)?\\s+("
                + NAME_PHRASE + ")");
        for (String one : PASSAGE_SENTENCE.split(passages)) {
            if (!VisibleAttribution.reported(one)) {
                continue;
            }
            Matcher m = named.matcher(one);
            while (m.find()) {
                if (!namesAny(m.group(1), Collections.singletonList(source))) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether a word names a law or a rule: by its kind ("Arbeitsschutzgesetz", "Richtlinie"), one of the short names
     * every reader knows as a law ("DSGVO", "BDSG", "BGB"), or a short name the texts cite with a paragraph or an
     * article ("§ 87 BetrVG", "Art. 9 DSGVO"). "DGB", "BSG" or "BVerfG" speak.
     */
    private static boolean statute(String word, String texts) {
        String w = word.replaceAll("[^\\p{L}]", "");
        if (w.isEmpty()) {
            return false;
        }
        return STATUTE.matcher(w).matches() || Pattern.compile("(?:§§?|Art\\.|Artikel)\\s*\\d+[a-z]?(?:\\s+(?:Abs\\.|Absatz)"
                + "\\s*\\d+)?(?:\\s+(?:S\\.|Satz)\\s*\\d+)?\\s+" + Pattern.quote(w) + NO_WORD_AFTER).matcher(texts)
                .find()
                // the short name the texts give a law: "Erneuerbare-Energien-Gesetz (EEG)"
                || Pattern.compile("(?iu:gesetz|gesetzes|verordnung|richtlinie)\\s*\\(\\s*" + Pattern.quote(w)
                + "\\s*\\)").matcher(texts).find();
    }

    /**
     * A document a sentence follows, by the word of a speaker: "gemäß der Betriebsanleitung", "laut Datenblatt",
     * "gemäß der Norm", "laut Mietvertrag". Nobody speaks in it whom a source could quote.
     */
    private static final Pattern DOCUMENT = Pattern.compile("(?iu)(?:[\\p{L}-]*(?:anleitung|anweisung|vorschrift"
            + "|richtlinie|verordnung|gesetz|regelung|bestimmung|vorgabe|datenblatt|datenblätter|handbuch|vertrag"
            + "|verträge|satzung|spezifikation|dokumentation|leitfaden|merkblatt|zulassung|genehmigung|plan|schild"
            + "|prüfbericht|testbericht|bedingung|hinweis)"
            // "Norm", "DIN-Norm", "Industrienorm"; not "Enorm" or "abnorm"
            + "|(?:\\p{L}{3,}|[\\p{L}-]*-)?norm)(?:en|n|es|s|e)?");

    /**
     * Whether the speaker is a document the sentence follows ({@link #DOCUMENT}): one word, hyphens inside allowed
     * ("gemäß der Betriebsanleitung", "laut VDE-Norm"), no source of the book. A name with a noun behind it ("laut
     * Verbraucherzentrale Vorgaben, die …") is a speaker and goes on to be counted (review of B8, 12.12.2026).
     */
    private boolean document(Speaker speaker) {
        String said = speaker.said.trim();
        if (speaker.role || speaker.attribute || said.isEmpty() || otherSource(said, null) != null) {
            // a document with its author behind it ("laut Leitfaden der Verbraucherzentrale") is a speaker
            return false;
        }
        String[] words = said.split("\\s+");
        // an adjective before it counts with it: "gemäß den Technischen Anschlussbedingungen"
        if (words.length == 2 && DOCUMENT_ADJECTIVE.matcher(words[0]).matches()) {
            words = new String[]{words[1]};
        }
        return words.length == 1 && DOCUMENT.matcher(words[0].replaceAll("[^\\p{L}-]", "")).matches();
    }

    /** An adjective in capitals before a document: "Technischen", "Allgemeinen", "Gesetzlichen". */
    private static final Pattern DOCUMENT_ADJECTIVE = Pattern.compile("\\p{Lu}\\p{Ll}+(?:isch|lich|ig|ell|iv|gemein)"
            + "(?:e|en|er|es|em)");

    /** Words a site with an interest of its own uses for itself: "Das Unternehmen betont, dass …". */
    private static final Pattern SELF = Pattern.compile("(?:Unternehmen|Firma|Konzern)");

    /**
     * Whether a speaker is the source itself: on its own page "das Unternehmen"; a short name in capitals of its
     * address ("BSI" of bsi.bund.de, "UBA" of umweltbundesamt.de); a name its passage gives that short name ("Das
     * Bundesamt für Sicherheit in der Informationstechnik (BSI)").
     */
    private static boolean itself(String word, String passages, Source source) {
        String w = word.replaceAll("[^\\p{L}]", "");
        if (w.isEmpty()) {
            return false;
        }
        if (source.ownInterest && SELF.matcher(w).matches()) {
            return true;
        }
        if (w.matches("\\p{Lu}{2,6}") && shortFor(w, source.url)) {
            return true;
        }
        Matcher named = Pattern.compile(NO_WORD_BEFORE + Pattern.quote(w) + "[^()\\n.]{0,80}\\((\\p{Lu}{2,6})\\)")
                .matcher(passages);
        while (named.find()) {
            if (shortFor(named.group(1), source.url)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a short name in capitals stands for the address: one of its labels, or the first one's initials in order. */
    private static boolean shortFor(String abbreviation, String url) {
        String host = VisibleAttribution.hostOf(url).toLowerCase(Locale.ROOT);
        String a = abbreviation.toLowerCase(Locale.ROOT);
        String[] labels = host.split("\\.");
        for (String label : labels) {
            if (label.equals(a)) {
                return true;
            }
        }
        String first = labels.length == 0 ? "" : labels[0];
        if (first.isEmpty() || first.charAt(0) != a.charAt(0)) {
            return false;
        }
        int at = 0;
        for (char c : a.toCharArray()) {
            at = first.indexOf(c, at);
            if (at < 0) {
                return false;
            }
            at++;
        }
        return true;
    }

    /** Whether a speaker is the site's own name of a source the book calls by its host: the word, not a speaker. */
    private boolean siteWord(String said) {
        String word = letters(said.split("\\s+")[0]);
        for (Source source : sources.values()) {
            String name = letters(source.name);
            if (!source.renamed.isEmpty() && !name.isEmpty() && word.startsWith(name)
                    && word.length() - name.length() <= 2) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the sentence uses a name of the source as a word of its own, in any case and any form that begins with
     * it: "der Betriebsrat", "des Betriebsrats" of betriebsrat.com. The name behind "von" or "laut" is the speaker
     * the sentence already names, not such a use.
     */
    private static boolean uses(String sentence, Source source) {
        for (String name : source.names) {
            if (Pattern.compile("(?<!von\\s|[Ll]aut\\s)" + NO_WORD_BEFORE + "(?iu:" + Pattern.quote(name) + ")")
                    .matcher(sentence).find()) {
                return true;
            }
        }
        return false;
    }

    /** Whether the word after a nameless speaker goes on with the sentence: its verb, or an adverb before it. */
    private static boolean goesOn(String word) {
        return verb(word) || ADVERBS.contains(word.toLowerCase(Locale.ROOT));
    }

    /** The source's name as the paragraph already writes it ("MOKOSmart"), else as the book calls it. */
    private static String written(Source source, String paragraph) {
        if (!source.renamed.isEmpty()) {
            return source.renamed;
        }
        for (String name : new String[]{source.shown(), source.name}) {
            if (name.isEmpty()) {
                continue;
            }
            Matcher m = Pattern.compile(NO_WORD_BEFORE + "(?iu:" + Pattern.quote(name) + ")" + NO_WORD_AFTER)
                    .matcher(paragraph);
            if (m.find() && Character.isUpperCase(m.group().codePointAt(0))) {
                return source.spelling.isEmpty() || !m.group().equals(source.name) ? m.group() : source.spelling;
            }
        }
        return source.shown();
    }

    /** Whether the word after an opener is the sentence's verb, as far as its form tells; unsure is no. */
    private static boolean verb(String word) {
        String w = word.toLowerCase(Locale.ROOT);
        if (NO_VERB.contains(w)) {
            return false;
        }
        return VERBS.contains(w) || w.endsWith("t") || w.endsWith("en") || w.endsWith("ern") || w.endsWith("eln")
                || w.endsWith("te");
    }

    /** The letters and digits of a name in lower case: "HRTime" and "Hrtime", "Built Smart Hub" and "Built-Smart-Hub". */
    static String letters(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\d]", "");
    }

    /** The sentences of a paragraph as the citation check reads them; for the tests. */
    static List<String> sentences(String paragraph) {
        List<String> out = new ArrayList<String>();
        for (CitationValidator.Sentence sentence : CitationValidator.sentencesOf(paragraph)) {
            out.add(sentence.getText());
        }
        return out;
    }
}
