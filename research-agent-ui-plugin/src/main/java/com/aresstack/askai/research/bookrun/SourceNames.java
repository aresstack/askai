package com.aresstack.askai.research.bookrun;

import com.aresstack.askai.research.planwriter.VisibleAttribution;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The name a book gives each of its sources, the same in the writer's prompt and in the finished text. It is the
 * site's own name without its ending ({@link VisibleAttribution#nameOf}: "Sturzwacht", "Regional-Photovoltaik"), unless
 * that name is a word of the language: then the host. The two books of 10.12.2026 named balkonkraftwerk.blog
 * "Balkonkraftwerk", photovoltaik.info "Photovoltaik", solaranlage.blog "Solaranlage" and betriebsrat.com "Betriebsrat";
 * "laut Balkonkraftwerk", "laut einem Balkonkraftwerk" and "Die Betriebsrat gibt an" read as a device or a works
 * council that speaks, not as a site. "laut balkonkraftwerk.blog" names the site.
 *
 * <p>A name is a word of the language when it is one word in capitals and small letters (no hyphen, no digit, no
 * capital inside) and the texts of the run use it as a word: with an article or another determiner before it and no
 * name behind it ("ein Balkonkraftwerk", "der Betriebsrat", "eine kleine Solaranlage"; not "die Garmin Venu"), in the
 * passages of at least {@link #MIN_HOSTS} sites. Nothing here knows a subject: the test reads only the run's own
 * passages.
 */
final class SourceNames {

    /** The sites whose passages must use a name as a word before it counts as one. */
    static final int MIN_HOSTS = 2;

    /** Articles and determiners before a German noun. */
    private static final String GERMAN_DETERMINER = "(?iu:der|die|das|dem|den|des|ein|eine|einem|einen|einer|eines"
            + "|kein|keine|keinem|keinen|keiner|keines|jede|jedem|jeden|jeder|jedes|diese|diesem|diesen|dieser|dieses"
            + "|ihr|ihre|ihrem|ihren|ihrer|ihres|sein|seine|seinem|seinen|seiner|seines|unser|unsere|unserem|unseren"
            + "|unserer|unseres)";
    /**
     * Articles and determiners before an English noun; not "an", a German preposition ("Anfrage an EcoFlow"), and not
     * "that", a conjunction ("said that Garmin will").
     */
    /** A German determiner that counts what follows: only a word of the language takes it. */
    private static final String COUNTING = "(?iu:ein|eine|einem|einen|einer|eines|kein|keine|keinem|keinen|keiner"
            + "|keines|jede|jedem|jeden|jeder|jedes)";
    private static final String ENGLISH_DETERMINER = "(?iu:the|a|this|every|its|their|our)";
    /** A German adjective with its ending, not a preposition that ends so ("unter", "neben"). */
    private static final String ADJECTIVE = "(?!(?:unter|über|hinter|neben|gegen|wegen|zwischen|außer|entgegen)\\s)"
            + "\\p{Ll}[\\p{L}-]*(?:e|en|er|es|em)";
    /** One word in capitals and small letters: the only kind of name that can be a word of the language. */
    private static final Pattern ONE_WORD = Pattern.compile("\\p{Lu}\\p{Ll}{3,}");

    private SourceNames() {
    }

    /**
     * The names of the sources of a run's opening, by source id; {@code ""} for a source without a site.
     *
     * @param passages the passages of the opening (all sources the run read)
     */
    static Map<String, String> of(List<BookRun.BasketPassage> passages) {
        return of(passages, java.util.Collections.<String, String>emptyMap());
    }

    /**
     * @param passages   the passages of the opening (all sources the run read)
     * @param publishers the publisher the source rating gave each source by its id; a site whose publisher bears its
     *                   name keeps the name ("Verbraucherzentrale" of the Verbraucherzentrale Bundesverband)
     */
    static Map<String, String> of(List<BookRun.BasketPassage> passages, Map<String, String> publishers) {
        Map<String, String> urls = new LinkedHashMap<String, String>();
        Map<String, StringBuilder> texts = new LinkedHashMap<String, StringBuilder>();
        for (BookRun.BasketPassage passage : passages) {
            urls.put(passage.getSourceId(), passage.getUrl());
            texts.computeIfAbsent(passage.getSourceId(), id -> new StringBuilder()).append(passage.getText())
                    .append('\n');
        }
        Map<String, String> plain = new LinkedHashMap<String, String>();
        for (Map.Entry<String, StringBuilder> text : texts.entrySet()) {
            plain.put(text.getKey(), text.getValue().toString());
        }
        return of(urls, plain, publishers);
    }

    /**
     * @param urls  the address of each source by its id
     * @param texts the text the run read of each source by its id
     */
    static Map<String, String> of(Map<String, String> urls, Map<String, String> texts) {
        return of(urls, texts, java.util.Collections.<String, String>emptyMap());
    }

    /**
     * @param urls       the address of each source by its id
     * @param texts      the text the run read of each source by its id
     * @param publishers the publisher of each source by its id, where the source rating gave one: a site whose
     *                   publisher bears its name is that name ("Deutsche Telekom" of telekom.com, "Umweltbundesamt" of
     *                   umweltbundesamt.de), however the texts use the word
     */
    static Map<String, String> of(Map<String, String> urls, Map<String, String> texts,
                                  Map<String, String> publishers) {
        Map<String, String> out = new LinkedHashMap<String, String>();
        Map<String, Boolean> words = new LinkedHashMap<String, Boolean>();
        for (Map.Entry<String, String> source : urls.entrySet()) {
            String url = source.getValue();
            String name = VisibleAttribution.nameOf(url);
            String host = VisibleAttribution.hostOf(url);
            if (name.isEmpty() || name.equals(host) || !ONE_WORD.matcher(name).matches()) {
                out.put(source.getKey(), name);
                continue;
            }
            // a publisher that only repeats the address ("Markus Hahn / energieersparnis.com", "Solaranlage Blog")
            // says nothing about the name; one that is the name alone keeps it unless the texts count the word
            // ("eine Solaranlage", never "ein Umweltbundesamt")
            String publisher = said(publishers.getOrDefault(source.getKey(), ""), host);
            if (!publisher.isEmpty() && publisher.contains(letters(name))
                    && (!publisher.equals(letters(name)) || !counted(name, urls, texts))) {
                out.put(source.getKey(), name);
                continue;
            }
            Boolean word = words.get(name);
            if (word == null) {
                word = usedAsWord(name, urls, texts);
                words.put(name, word);
            }
            out.put(source.getKey(), word ? host : name);
        }
        return out;
    }

    /**
     * Whether the passages of {@link #MIN_HOSTS} sites or more use the name as a word of the language: with a
     * determiner, or as the first part of a word written in one ("Photovoltaikanlage"). The run of 11.12.2026 printed
     * "Laut Photovoltaik" twice: 37 of its sites used the word, one with an article ("die Photovoltaik" is rare, it is
     * mostly said without one), 18 as the head of a compound. A name of a firm is joined with a hyphen
     * ("EcoFlow-App") or not at all; none of the 20 brand names of that run stood in a compound written in one.
     */
    static boolean usedAsWord(String name, Map<String, String> urls, Map<String, String> texts) {
        return usedWith(GERMAN_DETERMINER, name, urls, texts) || compounded(name, urls, texts);
    }

    /**
     * Whether the passages of {@link #MIN_HOSTS} sites or more begin a word written in one with the name, in its
     * capital ("Photovoltaikanlage", "Solaranlagenbetreiber"), other than the sites whose address holds the name: a
     * shop may join its own name to its words ("Balkonstromshop").
     */
    private static boolean compounded(String name, Map<String, String> urls, Map<String, String> texts) {
        Pattern head = Pattern.compile("(?<![\\p{L}\\d])" + Pattern.quote(name) + "(?=\\p{Ll}{3,})");
        String own = letters(name);
        Set<String> hosts = new HashSet<String>();
        for (Map.Entry<String, String> text : texts.entrySet()) {
            String host = VisibleAttribution.hostOf(urls.getOrDefault(text.getKey(), ""));
            if (hosts.contains(host) || letters(host).contains(own)) {
                continue;
            }
            if (head.matcher(text.getValue()).find()) {
                hosts.add(host);
                if (hosts.size() >= MIN_HOSTS) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Whether the passages of {@link #MIN_HOSTS} sites or more count the name ("eine Solaranlage", "jedes Balkonkraftwerk"). */
    private static boolean counted(String name, Map<String, String> urls, Map<String, String> texts) {
        return usedWith(COUNTING, name, urls, texts);
    }

    /**
     * The letters of what a publisher says beyond the source's address: {@code ""} for none or for the address
     * alone, spelled out or in words.
     */
    private static String said(String publisher, String host) {
        if (publisher == null || publisher.isBlank()) {
            return "";
        }
        String rest = host.isEmpty() ? publisher
                : publisher.replaceAll("(?iu)(?:https?://)?(?:www\\.)?" + Pattern.quote(host), " ");
        String out = letters(rest);
        return out.equals(letters(host)) ? "" : out;
    }

    private static boolean usedWith(String determiner, String name, Map<String, String> urls,
                                    Map<String, String> texts) {
        // between the determiner and the name only adjectives ("eine kleine Solaranlage"), no preposition: "Die von
        // EcoFlow entwickelte App" uses the brand as a name; an English determiner takes the word itself
        String name0 = "(?iu:" + Pattern.quote(name) + ")(?:s|es|e|en|n)?(?![\\p{L}\\d.@/-])(?!\\s+[\\p{Lu}\\d])";
        Pattern asWord = Pattern.compile("(?<![\\p{L}\\d])(?:" + determiner + "\\s+(?:" + ADJECTIVE
                + "\\s+){0,2}|" + (determiner.equals(COUNTING) ? "(?iu:a|an|every)" : ENGLISH_DETERMINER) + "\\s+)"
                + name0);
        Set<String> hosts = new HashSet<String>();
        for (Map.Entry<String, String> text : texts.entrySet()) {
            String host = VisibleAttribution.hostOf(urls.getOrDefault(text.getKey(), ""));
            if (!hosts.contains(host) && asWord.matcher(text.getValue()).find()) {
                hosts.add(host);
                if (hosts.size() >= MIN_HOSTS) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String letters(String text) {
        return text == null ? "" : text.toLowerCase(java.util.Locale.ROOT).replaceAll("[^\\p{L}\\d]", "");
    }

    /** Whether a name is one the book gives instead of the site's own name (a host for a word of the language). */
    static boolean replaces(String bookName, String url) {
        return bookName != null && !bookName.isEmpty() && !bookName.equals(VisibleAttribution.nameOf(url));
    }
}
