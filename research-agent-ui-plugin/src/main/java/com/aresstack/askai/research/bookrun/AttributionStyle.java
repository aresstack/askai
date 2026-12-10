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
 * How a German book names who speaks, put right in the finished text ({@link BookRunExport}), paragraph by paragraph
 * and without a model call. The writer names the speaker in every sentence that takes a claim from a source with an
 * interest of its own, as it is asked to; the book run of 9.12.2026 showed what that reads like: "Nach Angaben des
 * Herstellers Android …" seven sentences in a row, a role word before the name also where the source makes nothing,
 * and a nameless "nach Angaben des Herstellers" beside it. Four rules, each only where it is sure:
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
 * becomes "HRTime");</li>
 * <li>where consecutive sentences open with the same speaker, every second opener becomes "Demnach". The verb stays in
 * second place; a sentence that does not go on with its verb right after the opener (a comma, an apposition, a second
 * speaker) is left as it is.</li>
 * </ul>
 * The names come from the sources of the run (address, rated publisher), never from a list. The text changes after
 * the sentence check, so only the export applies it: the written sections and the mission report keep the sentences
 * as they were judged. A book in another language than German is left alone.
 */
final class AttributionStyle {

    /** What the style knows of one cited source. */
    static final class Source {
        private final String name;
        private final String spelling;
        private final List<String> names;
        private final boolean ownInterest;

        /**
         * @param url         the address of the source; its site gives the name the writer was shown
         * @param publisher   the publisher as the source list prints it ({@link BookRunExport#publisher}), {@code ""}
         *                    when it has none or only its address
         * @param ownInterest whether the book attributes its claims (a maker, a seller, an association)
         */
        Source(String url, String publisher, boolean ownInterest) {
            this.name = VisibleAttribution.nameOf(url);
            String given = publisher == null ? "" : publisher.trim();
            // only a spelling, never another name: the letters must be the same
            this.spelling = !given.isEmpty() && !name.isEmpty() && !given.equals(name)
                    && letters(given).equals(letters(name)) ? given : "";
            Set<String> all = new LinkedHashSet<String>();
            for (String known : VisibleAttribution.namesOf(url)) {
                all.add(known);
            }
            all.add(name);
            all.add(given);
            all.remove("");
            List<String> sorted = new ArrayList<String>(all);
            Collections.sort(sorted, (a, b) -> b.length() - a.length());
            this.names = Collections.unmodifiableList(sorted);
            this.ownInterest = ownInterest;
        }

        /** The name the book calls the source by: its site's own name, in the publisher's spelling when it has one. */
        String shown() {
            return spelling.isEmpty() ? name : spelling;
        }
    }

    /** The words for a source with an interest of its own, as the writer's prompt and the check use them. */
    private static final String ROLE = "(?:Hersteller|Anbieter|Händler|Verkäufer|Verband)";
    private static final String ROLE_GENITIVE = "(?:Herstellers|Anbieters|Händlers|Verkäufers|Verbands|Verbandes)";
    /** What a speaker gives: "nach Angaben", "laut Darstellung". */
    private static final String SAID = "(?:Angaben|Aussage|Aussagen|Auskunft|Darstellung|Einschätzung|Ansicht"
            + "|Auffassung)";
    private static final String NO_WORD_BEFORE = "(?<![\\p{L}\\d-])";
    private static final String NO_WORD_AFTER = "(?![\\p{L}\\d]|-[\\p{L}\\d])";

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

    /**
     * A sentence that opens with its speaker and goes on with the verb: "Nach Angaben von Android liefert", "Laut
     * Univio werden", "Laut der Hinte-Messe können". Group 1 is the opener, 2 the speaker, 3 the word after it. A bare
     * "Nach …" is no opener ("Nach Feierabend ruht die Baustelle").
     */
    private static final Pattern OPENER = Pattern.compile("^((?:Nach\\s+" + SAID + "|Laut(?:\\s+" + SAID + ")?)"
            + "(?:\\s+(?:von|vom|des|der|dem|den|eines|einer|einem))?\\s+"
            + "((?:\\p{Lu}[\\p{L}\\d&.'’-]*|&)(?:\\s(?:\\p{Lu}[\\p{L}\\d&.'’-]*|&)){0,5}))\\s(\\p{Ll}\\p{L}+)(?=\\s)");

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

    private final Map<Integer, Source> sources;

    /** @param sources the sources of the book by the number the book cites them with */
    AttributionStyle(Map<Integer, Source> sources) {
        this.sources = new LinkedHashMap<Integer, Source>(sources);
    }

    /** One paragraph of the book, its markers already the book's numbers; the same paragraph where no rule is sure. */
    String paragraph(String paragraph) {
        List<BookRunExport.Span> spans = BookRunExport.spans(paragraph);
        if (spans == null || spans.isEmpty()) {
            return paragraph;
        }
        StringBuilder out = new StringBuilder();
        int at = 0;
        String speaker = null;
        int run = 0;
        for (BookRunExport.Span span : spans) {
            out.append(paragraph, at, span.start);
            String sentence = named(paragraph.substring(span.start, span.end), span.cited, paragraph);
            Matcher opener = OPENER.matcher(sentence);
            if (opener.find() && verb(opener.group(3))) {
                String key = letters(opener.group(2));
                run = key.equals(speaker) ? run + 1 : 1;
                speaker = key;
                if (run % 2 == 0) {
                    sentence = "Demnach" + sentence.substring(opener.end(1));
                }
            } else {
                speaker = null;
                run = 0;
            }
            out.append(sentence);
            at = span.end;
        }
        return out.append(paragraph, at, paragraph.length()).toString();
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
        for (String name : new String[]{source.shown(), source.name}) {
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
