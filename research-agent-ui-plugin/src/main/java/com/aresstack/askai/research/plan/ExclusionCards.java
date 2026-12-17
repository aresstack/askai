package com.aresstack.askai.research.plan;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * First-level cards of a concept that hold what the mission leaves out of the book, not a theme to research: a
 * model writing the concept sometimes files the mission's exclusions under a card of their own ("Ausschlüsse",
 * "Nicht Teil des Buchs", "Out of scope"; round 6T). The search plan gives such a card no base query, no coverage
 * demand and no primary-source cycle ({@link ConceptPlanNodes}); its direct sub-cards that the mission itself
 * leaves out go to the blacklist at submit.
 *
 * <p>The concept has no kind for a card, so the words decide, for no subject. Dropping a theme costs the book more
 * than researching an exclusion card, and an insurance or warranty guide has a real theme "Ausschlüsse", so a card
 * counts only on what the mission says:
 * <ol>
 * <li>Its title holds an exclusion word as a whole word ({@code Ausschluss}, {@code Ausschlüsse}, {@code
 * ausgeschlossen}, {@code außerhalb}, {@code nicht Teil}, {@code nicht behandelt}, {@code kein Thema}, {@code nicht im
 * Buch}, {@code exclusion}, {@code out of scope}, {@code not covered}, ...) and every other word speaks about the
 * book, numbers it or links words ({@code des Buchs}, {@code Themen}, {@code Kapitel 6}, {@code VI.}); a part after
 * a colon, a bracket, a dash or a slash names the excluded things and is not read, unless the part before it says
 * nothing ({@code Kapitel 6: Ausschlüsse (Steuerrecht)}).</li>
 * <li>The mission does not use the exclusion noun of the title as a subject ({@code Leistungen, Ausschlüsse und
 * Kündigung}, {@code Ausschluss}, an outline item {@code 2. Ausschlüsse}); a heading of the mission's own exclusions
 * is no such use ({@code Ausschlüsse:}, {@code Ausschlüsse (nicht behandelt):}). Nor does it ask what is or is not
 * covered or excluded ({@code was abgedeckt ist} beside a card {@code Was nicht abgedeckt ist}, {@code was
 * ausgeschlossen ist} beside an empty {@code Ausschlüsse}).</li>
 * <li>No sub-card is named where the mission sets the book's subject: a sub-card named outside every passage that
 * leaves something out keeps the card a theme ({@code Ratgeber zur Hausratversicherung: was sie bei grober
 * Fahrlässigkeit zahlt}).</li>
 * <li>A card with sub-cards counts when the mission leaves out at least half of them by name; at exactly half, one
 * of them must stand in a scope statement or under a heading, not only after {@code ohne} or {@code Not for} (an
 * audience note). A word that only ends in the exclusion noun ({@code Leistungsausschlüsse}) then gives way. A card
 * without sub-cards counts when the mission states what the book leaves out (a scope statement, below) and does not
 * use the exclusion noun at all.</li>
 * </ol>
 *
 * <p>Where the mission leaves something out ({@link Reading}): a scope statement ({@code gehören nicht zum Buch},
 * {@code sind kein Thema}, {@code nicht behandelt}, {@code is not covered}, {@code out of scope}, {@code außen vor},
 * {@code sind ausgeschlossen}) covers its clause and a list of short items before it ({@code A, B und C gehören nicht
 * zum Buch}), or after it when the book or its authors speak ({@code Das Buch behandelt nicht A, B oder C}); an
 * exclusion heading ({@code Ausschlüsse:}, {@code Nicht behandelt werden:}, {@code Out of scope:}, {@code Das Buch
 * behandelt nicht:}) covers what follows it, also list lines below it; {@code ohne}, {@code außer}, {@code statt},
 * {@code without}, {@code except}, a negation that opens a clause ({@code nicht für Vermieter}, {@code Kein
 * Steuerrecht}, {@code Nothing about baking}) and the authors' wish ({@code Ich möchte keine X}) cover the words after
 * them and a list of short items; a relative clause after the book ({@code Ein Ratgeber, der X nicht behandelt})
 * states the scope too. A short item ends at a finite verb or a contrast ({@code keine Gewerbemiete, Kaution ist
 * zentral}, {@code dafür}, {@code nur}, {@code rather}), and a wish ends at a cause or a place ({@code keine
 * Überraschungen wegen X}, {@code no tobacco in my portfolio}). Nothing is left out by a question ({@code was nicht
 * abgedeckt ist}, {@code erkläre, warum X ausgeschlossen ist}, {@code explain that X is excluded}), a relative clause
 * after a subject ({@code Schäden, die nicht abgedeckt sind}), a negation of degree ({@code nicht nur}, {@code nicht
 * zu technisch}), a negated verb of leaving out ({@code der X nicht ausspart}, {@code does not skip X}), a negation
 * that describes ({@code der X als nicht versichert behandelt}), a rhetorical {@code Nichts ist teurer als} or a fact
 * about a policy or a fund: someone other than the book or its authors who leaves out ({@code not covered by most
 * policies}, {@code von der Kasse nicht abgedeckt}, {@code vom Versicherungsschutz ausgenommen}), a hedge ({@code sind
 * meist ausgeschlossen}, {@code sind grundsätzlich ausgeschlossen}, {@code are typically excluded}), a negation before
 * the participle ({@code darf nicht ausgeschlossen werden}), a verb of holding with no book or author before it
 * ({@code Der Basistarif umfasst keine}, {@code Most funds exclude}), {@code Keine Leistung bei X}, or {@code Not
 * included:} beside {@code Included:}. A bullet heading without a colon takes only bullets indented below it, a line
 * that ends a sentence opens no list unless it names the book ({@code Not covered in this book.}), a question opens one
 * only when it names the book or what a book does ({@code Was wird nicht behandelt?}, not {@code What's not
 * covered?}), a scope heading that names a thing after its negation opens none ({@code Not covered by the policy:},
 * {@code Folgende Schäden sind nicht abgedeckt:}), and after a heading line only its items are left out, not the text
 * after them, a profile line ({@code Zielgruppe: Mieter}) or an arrow note ({@code → dafür ausführlich X}). The
 * exclusion noun beside a heading's other parts is a use ({@code Ausschlüsse (Fokus des Buchs)}, {@code Exclusions
 * (chapter 4)}) unless each part marks, names the bounds or only says for which book or how deliberately ({@code
 * Ausschlüsse (nicht behandelt)}, {@code Exclusions (for this book)}).
 *
 * <p>Further readings of the subject: a section between plain sections of the book's own outline ({@code -
 * Leistungen\n- Ausschlüsse\n  - Hochwasser\n- Schadensfall}) is a chapter, not a heading of what is left out; a fact
 * with a place outside the book ({@code not covered in most policies}, {@code bei der Kasse nicht abgedeckt}, {@code
 * waren vom Wahlrecht ausgeschlossen}) or a classification ({@code gelten als ausgeschlossen}, {@code count as not
 * covered}) is about the subject; a question after the book's own words ({@code This guide explains what is and is
 * not covered}, {@code for homeowners whose policies do not cover X}) asks for it; {@code Kein Kapitel zu X, das gehört
 * zu Y} places X elsewhere in the book, {@code Kein Kapitel ohne Beispiele} and {@code Nichts über X auslassen} keep
 * it; a wish about how X is treated ({@code I do not want X to get short shrift}) keeps X, while a wish against the
 * book's treatment of X ({@code We don't want any discussion of X}, {@code Bitte kein Kapitel über X}) leaves it out.
 * A relative pronoun refers to the book only when no closer noun agrees with it ({@code für jeden Versicherten, der}
 * is the insured person), and a hedge does not hold when the book closes the frame ({@code gehören grundsätzlich nicht
 * zum Buch}).
 *
 * <p>A sub-card is named where all its words stand in one clause: numbers and short words as they are, longer words by
 * their start, so endings may differ ({@code große}/{@code großer}) but {@code Kindergeld} is not {@code Kindern}.
 *
 * <p>So the card of round 6T ({@code Ausschlüsse} without sub-cards, mission {@code Große Dachanlagen und
 * Inselanlagen gehören nicht zum Buch}) is no theme, while the {@code Ausschlüsse} of an insurance guide, {@code
 * Haftungsausschluss} and any card deeper in the concept stay themes. Sub-cards the mission does not name where it
 * leaves something out, and sub-cards that a theme card names (whole or as part of its title, also with another
 * ending), go to no blacklist; an exclusion title that stays a theme is such a theme card.
 */
public final class ExclusionCards {

    /** Exclusion words that mark a title on their own, lower case. */
    private static final Set<String> MARKS = new HashSet<String>(Arrays.asList(
            "ausschluss", "ausschluß", "ausschlüsse", "ausschluesse", "ausschlüssen", "ausschluessen",
            "ausgeschlossen", "ausgeschlossene", "ausgeschlossenen", "ausgeschlossener", "ausgeschlossenes",
            "ausgenommen", "ausgenommene", "ausgenommenen", "ausgenommener", "ausgenommenes",
            "ausgeklammert", "ausgeklammerte", "ausgeklammerten", "außerhalb", "ausserhalb",
            "exclusion", "exclusions", "excluded", "exclude"));

    /** The exclusion nouns, folded ({@link #fold}): the title's noun that the mission must not use as a subject. */
    private static final Set<String> NOUNS = new HashSet<String>(Arrays.asList(
            "ausschluss", "ausschlusses", "ausschlusse", "ausschlussen", "ausschluesse", "ausschluessen", "exclusion",
            "exclusions"));

    /** What a mission word holds when it uses the exclusion noun, folded: "Leistungsausschlüsse", "Ausschlussklausel". */
    private static final String[] NOUN_STEMS = {"ausschluss", "ausschluess", "exclusion"};

    /** A negation that marks a title together with one of {@link #NEGATED}: "nicht Teil", "not covered". */
    private static final Set<String> NEGATIONS = new HashSet<String>(Arrays.asList(
            "nicht", "kein", "keine", "keinen", "not", "no", "non"));

    private static final Set<String> NEGATED = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "behandelt", "behandelte", "behandelten", "behandeln", "abgedeckt", "abgedeckte",
            "abgedeckten", "abdeckt", "abdecken", "enthalten", "enthaltene", "enthaltenen", "berücksichtigt",
            "berücksichtigte", "berücksichtigten", "betrachtet", "betrachtete", "betrachteten", "inbegriffen", "thema",
            "gegenstand", "gehört", "gehören", "gehoert", "gehoeren", "ziel", "ziele", "part", "covered", "cover",
            "covers", "included", "addressed", "discussed", "treated", "goals"));

    /** Words that may stand beside the exclusion word: the book, its parts, numbering, linking words. */
    private static final Set<String> FILLER = new HashSet<String>(Arrays.asList(
            // German
            "der", "die", "das", "des", "dem", "den", "ein", "eine", "einer", "eines", "und", "oder", "im", "in",
            "ins", "vom", "von", "zum", "zur", "aus", "dieses", "diesem", "dieser", "diese", "was", "ist", "sind",
            "wird", "werden", "bleibt", "bleiben", "steht", "stehen", "wir", "hier", "bewusst", "explizit",
            "explizite", "ausdrücklich", "buch", "buchs", "buches", "buchumfang", "buchumfangs", "ratgeber",
            "ratgebers", "leitfaden", "leitfadens", "werk", "werks", "thema", "themen", "themenbereich",
            "themenbereiche", "bereich", "bereiche", "inhalt", "inhalte", "umfang", "umfangs", "rahmen", "rahmens",
            "fokus", "aspekt", "aspekte", "abgrenzung", "abgrenzungen", "grenzen", "hinweis", "hinweise",
            "betrachtung", "recherche", "kapitel", "abschnitt", "punkt", "punkte", "teil", "anhang", "für", "fuer",
            "soll", "sollen", "sollte", "bitte", "bewusste", "thematische", "inhaltliche", "folgende", "folgenden",
            "folgendes", "following",
            // English
            "the", "of", "this", "these", "and", "or", "from", "in", "to", "for", "a", "an", "is", "are", "what",
            "does", "do", "will", "we", "here", "book", "guide", "topic", "topics", "scope", "content", "contents",
            "area", "areas", "limits", "limitations", "boundaries", "boundary", "note", "notes", "explicit",
            "explicitly", "research", "chapter", "section", "aspects", "focus", "part", "appendix", "be", "should",
            "please"));

    /**
     * Words that name the book or its bounds: a negation followed only by linking words counts in a title only
     * with one of them ({@code Nicht im Buch}, but not {@code Nicht hier} or {@code Keine Hinweise}).
     */
    private static final Set<String> BOOK_WORDS = new HashSet<String>(Arrays.asList(
            "buch", "buchs", "buches", "buchumfang", "buchumfangs", "ratgeber", "ratgebers", "leitfaden",
            "leitfadens", "werk", "werks", "umfang", "umfangs", "rahmen", "rahmens", "fokus", "book", "guide",
            "scope", "focus"));

    /** The words that name the book itself, not its scope or frame. */
    private static final Set<String> BOOK_NOUNS = new HashSet<String>(Arrays.asList(
            "buch", "buchs", "buches", "ratgeber", "ratgebers", "leitfaden", "leitfadens", "werk", "werks", "book",
            "guide"));

    /** Roman numerals that number a title ({@code VI. Ausschlüsse}). */
    private static final Set<String> ROMAN = new HashSet<String>(Arrays.asList(
            "i", "ii", "iii", "iv", "v", "vi", "vii", "viii", "ix", "x", "xi", "xii"));

    /** Negations in the mission. */
    private static final Set<String> MISSION_NEGATIONS = new HashSet<String>(Arrays.asList(
            "nicht", "kein", "keine", "keinen", "keiner", "keines", "keinem", "not", "no", "weder", "neither", "nor",
            "nichts", "nothing"));

    /** Words after a negation that make it speak of degree or manner, not of what is left out. */
    private static final Set<String> NOT_LEAVING_OUT = new HashSet<String>(Arrays.asList(
            "nur", "bloß", "bloss", "allein", "lediglich", "einfach", "zu", "so", "sehr", "ganz", "immer", "mehr",
            "weniger", "länger", "laenger", "unbedingt", "notwendigerweise", "only", "just", "merely", "simply",
            "too", "very", "always", "more", "less", "longer", "necessarily"));

    /** After "nicht zu" an article makes the negation one of belonging: "gehört nicht zu den Themen". */
    private static final Set<String> ARTICLES = new HashSet<String>(Arrays.asList(
            "der", "die", "das", "den", "dem", "des", "ein", "eine", "einen", "einem", "einer", "eines"));

    /** Words that make a negation speak about what the book holds: a scope statement. */
    private static final Set<String> SCOPE_WORDS = new HashSet<String>(Arrays.asList(
            "teil", "bestandteil", "thema", "themen", "gegenstand", "behandelt", "behandeln", "behandle",
            "abgedeckt", "enthalten", "berücksichtigt", "betrachtet", "eingegangen", "gehören", "gehört",
            "gehoeren", "gehoert", "umfasst", "part", "scope", "covered", "cover", "covers", "included", "include",
            "includes", "addressed", "address", "discussed", "discuss", "treated", "treat"));

    /** The predicative exclusion words of a scope statement: "Große Dachanlagen sind ausgeschlossen". */
    private static final Set<String> PREDICATIVE = new HashSet<String>(Arrays.asList(
            "ausgeschlossen", "ausgenommen", "ausgeklammert"));

    /** Words before "excluded" that make it predicative: "are excluded". */
    private static final Set<String> BE_WORDS = new HashSet<String>(Arrays.asList(
            "is", "are", "was", "were", "be", "been", "being", "remain", "remains", "stay", "stays", "will", "get",
            "gets"));

    /** Words that leave out what follows them in their clause: "ohne Gewerbemiete", "without off-grid systems". */
    private static final Set<String> PREPOSITIONS = new HashSet<String>(Arrays.asList(
            "ohne", "außer", "ausser", "statt", "anstatt", "anstelle", "without", "except", "excluding", "exclude",
            "excludes", "instead"));

    /**
     * Question words: a negation after one asks what is (not) covered, the subject of the book; "erkläre, warum X
     * ausgeschlossen ist" asks for X. Not "wie" or "wo", which also mean "such as" ("Themen wie X").
     */
    private static final Set<String> QUESTION_WORDS = new HashSet<String>(Arrays.asList(
            "was", "welche", "welcher", "welches", "welchen", "wann", "ob", "wofür", "wobei", "wovon", "warum",
            "wieso", "weshalb", "weswegen", "inwiefern", "inwieweit", "what", "which", "when", "whether", "why",
            "how", "where"));

    /** Words that may open a clause before its negation: "aber nicht für Vermieter". */
    private static final Set<String> OPENERS = new HashSet<String>(Arrays.asList(
            "aber", "und", "oder", "jedoch", "sondern", "auch", "also", "dagegen", "hingegen", "allerdings", "doch",
            "bewusst", "ausdrücklich", "explizit", "but", "and", "or", "however", "yet", "also", "deliberately",
            "explicitly", "do", "please", "bitte"));

    /**
     * Words of frequency that make an exclusion a fact about the subject, not about the book: "Vorerkrankungen
     * sind meist ausgeschlossen", "are typically excluded" (also "in der Regel").
     */
    private static final Set<String> HEDGES = new HashSet<String>(Arrays.asList(
            "typically", "usually", "often", "generally", "normally", "commonly", "mostly", "always", "sometimes",
            "meist", "meistens", "oft", "häufig", "haeufig", "normalerweise", "üblicherweise", "ueblicherweise",
            "manchmal", "immer", "grundsätzlich", "grundsaetzlich", "typischerweise", "standardmäßig",
            "standardmaessig", "gewöhnlich", "gewoehnlich", "überwiegend", "ueberwiegend", "zumeist", "oftmals",
            "vielfach", "frequently", "routinely", "regularly"));

    /** Verbs of holding that a policy or a fund uses as much as a book: they need the book or its authors. */
    private static final Set<String> ACTIVE_SCOPE = new HashSet<String>(Arrays.asList(
            "umfasst", "enthält", "enthaelt", "cover", "covers", "include", "includes", "exclude", "excludes"));

    /** Who may speak before such a verb for the book: "Es umfasst", "We exclude", "This does not cover". */
    private static final Set<String> SPEAKERS = new HashSet<String>(Arrays.asList(
            "it", "we", "i", "this", "es", "wir", "ich"));

    /** Parts of the book or the work on it that may stand as the subject before a verb of holding. */
    private static final Set<String> BOOK_PARTS = new HashSet<String>(Arrays.asList(
            "research", "recherche", "inhalte", "topics", "themen",
            "chapters", "kapitel", "outline", "gliederung"));

    /** The authors: "Wir behandeln nicht A, B oder C", "Ich möchte keine X". */
    private static final Set<String> AUTHORS = new HashSet<String>(Arrays.asList("wir", "we", "ich", "i"));

    /** Verbs of a wish between the authors and their negation: "Ich möchte keine X", "We do not need X". */
    private static final Set<String> WISH_VERBS = new HashSet<String>(Arrays.asList(
            "möchte", "möchten", "moechte", "moechten", "will", "wollen", "want", "need", "brauche", "brauchen",
            "do"));

    /** Words after a wished-away object that make it a cause or a place, not a topic: "wegen", "in my portfolio". */
    private static final Set<String> WISH_STOPS = new HashSet<String>(Arrays.asList(
            "in", "im", "wegen", "durch", "aus", "von", "vom", "due", "because", "of", "within", "inside"));

    /** Words that open a noun phrase after a negation: "nicht die folgenden Fragen", "not cover these tools". */
    private static final Set<String> PHRASE_OPENERS = new HashSet<String>(Arrays.asList(
            "the", "these", "those", "any", "such", "die", "diese", "dieser", "folgende", "folgenden", "solche",
            "all", "alle"));

    /** Words inside a noun phrase after a negation that make it no plain kind of topic: "nicht X sondern", "other than", "in depth". */
    private static final Set<String> NOUN_PHRASE_ENDS = new HashSet<String>(Arrays.asList(
            "in", "im", "ins", "vom", "von", "zum", "zur", "aus", "of", "from", "to", "for", "für", "fuer", "als",
            "than", "other", "andere", "anderen", "anderes", "anderer", "else", "beyond", "besides", "sondern", "nur",
            "only", "but", "rather", "instead", "stattdessen", "vielmehr", "dafür", "dafuer", "except", "außer",
            "ausser", "ohne", "without", "detail", "depth"));

    /** Words of a heading part beside the exclusion noun that only say for which book or how deliberately. */
    private static final Set<String> INTENT_PART = new HashSet<String>(Arrays.asList(
            "für", "fuer", "for", "this", "dieses", "diesen", "diesem", "dieser", "das", "den", "dem", "des", "the",
            "unser", "unseres", "our", "bewusst", "bewusste", "explizit", "explizite", "ausdrücklich", "explicit",
            "explicitly", "deliberately", "deliberate", "absichtlich", "intentional", "intentionally"));

    /** Words for the book's treatment of a topic: "no discussion of X", "kein Kapitel über X" leave X out. */
    private static final Set<String> TREATMENT = new HashSet<String>(Arrays.asList(
            "discussion", "coverage", "mention", "treatment", "chapter", "chapters", "section", "sections",
            "kapitel", "abschnitt", "abschnitte", "erwähnung", "themen", "inhalte",
            "topics", "content"));

    /** Words of a heading that name the book's bounds: "Ausschlüsse, Abgrenzung:". */
    private static final Set<String> LIMIT_WORDS = new HashSet<String>(Arrays.asList(
            "abgrenzung", "abgrenzungen", "grenzen", "limits", "limitations", "boundaries", "boundary"));

    /** Words that only a book does: a question with one of them may head a list ("Was wird nicht behandelt?"). */
    private static final Set<String> BOOK_VERBS = new HashSet<String>(Arrays.asList(
            "behandelt", "behandeln", "besprochen", "thema", "teil", "discussed", "treated", "addressed"));

    private static final Set<String> THAT = new HashSet<String>(Arrays.asList("dass", "daß", "that"));

    /** Verbs that ask the book to teach what follows "dass"/"that". */
    private static final Set<String> TEACH_VERBS = new HashSet<String>(Arrays.asList(
            "erkläre", "erklären", "erklärt", "erklaere", "erklaeren", "zeige", "zeigen", "zeigt", "beschreibe",
            "beschreiben", "verstehen", "versteht", "lernen", "lernt", "wissen", "weiß", "explain", "explains",
            "show", "shows", "describe", "describes", "learn", "understand", "know", "realize", "realise"));

    /** Words that open a relative clause: "Schäden, die nicht abgedeckt sind" describes the subject. */
    private static final Set<String> RELATIVES = new HashSet<String>(Arrays.asList(
            "der", "die", "das", "welche", "welcher", "welches", "who", "which", "that"));

    /** After "Kein Schutz" these name the case that is the subject: "Keine Leistung bei Vorerkrankungen". */
    private static final Set<String> CONDITIONS = new HashSet<String>(Arrays.asList("bei", "wenn", "falls"));

    /** Words of a price or a package: "Not included:" beside "Included:" lists what the subject holds. */
    private static final Set<String> PACKAGE_WORDS = new HashSet<String>(Arrays.asList(
            "inbegriffen", "included", "enthalten"));

    /** Finite verbs that make a clause a statement of its own, not a list item: "Kaution ist zentral". */
    private static final Set<String> FINITE = new HashSet<String>(Arrays.asList(
            "ist", "sind", "war", "waren", "wird", "werden", "bleibt", "bleiben", "steht", "stehen", "soll",
            "sollen", "sollte", "kann", "können", "is", "are", "was", "were", "will", "remains", "remain", "stays",
            "stay", "should", "can", "has", "have", "hat", "haben", "bildet", "bilden", "gilt", "gelten", "matter",
            "matters"));

    /** Words that open a contrast, not a list item: "keine Gewerbemiete, dafür Kaution". */
    private static final Set<String> CONTRAST = new HashSet<String>(Arrays.asList(
            "dafür", "dafuer", "stattdessen", "vielmehr", "hingegen", "dagegen", "rather"));

    /** Contractions of a preposition with a masculine or neuter article: "zum Tarif". */
    private static final Set<String> SINGULAR = new HashSet<String>(Arrays.asList(
            "zum", "vom", "im", "am", "beim", "ins", "ans", "aufs", "fürs", "übers", "ums"));

    /** Words that join the last item of a list: "A, B und C". */
    private static final Set<String> COORDINATORS = new HashSet<String>(Arrays.asList(
            "und", "oder", "sowie", "noch", "and", "or", "nor"));

    /** Words that open a new clause, not a list item: "ohne Vorkenntnisse, der erklärt ...". */
    private static final Set<String> CLAUSE_OPENERS = new HashSet<String>(Arrays.asList(
            "der", "die", "das", "dem", "den", "welche", "welcher", "welches", "sondern", "aber", "jedoch", "weil",
            "da", "wenn", "damit", "um", "so", "dann", "denn", "wie", "was", "who", "which", "that", "but",
            "because", "when", "if", "so", "then", "how", "what", "nur", "lediglich", "vielmehr", "stattdessen",
            "dafür", "dafuer", "only", "rather", "just"));

    /** Words of a sub-card that do not name it: prepositions and linking words. */
    private static final Set<String> LINK_WORDS = new HashSet<String>(Arrays.asList(
            "für", "fuer", "mit", "bei", "über", "ueber", "unter", "nach", "gegen", "auf", "an", "am", "um", "bis",
            "ab", "zu", "vor", "sowie", "plus", "with", "for", "over", "from", "under", "on", "at", "by", "into",
            "about", "as", "per", "vs", "than"));

    /** Words of an item that name nothing besides {@link #ARTICLES} and {@link #LINK_WORDS}: no verb, no "aber". */
    private static final Set<String> ITEM_FUNCTION_WORDS = new HashSet<String>(Arrays.asList(
            "the", "a", "an", "of", "in", "im", "von", "vom", "zum", "zur", "to", "z", "b", "e", "g", "u", "bspw",
            "beispielsweise", "etwa", "insbesondere", "insb", "such", "like", "including", "inkl"));

    /** Words after a negation that pick from a list and name nothing: "Themen wie:", "any of the following:". */
    private static final Set<String> LIST_PICKS = new HashSet<String>(Arrays.asList(
            "wie", "such", "any", "anything"));

    /** Verbs of leaving out that a negation before them cancels: "der X nicht ausspart", "that does not skip X". */
    private static final Set<String> CANCELLED = new HashSet<String>(Arrays.asList(
            "ausspart", "aussparen", "ausgespart", "auslässt", "auslaesst", "auslassen", "ausgelassen", "ausklammert",
            "ausklammern", "weglässt", "weglaesst", "weglassen", "weggelassen", "vergisst", "vergessen",
            "vernachlässigt", "vernachlaessigt", "vernachlässigen", "vernachlaessigen", "ignoriert", "ignorieren",
            "übergeht", "uebergeht", "übergehen", "uebergehen", "skip", "skips", "skipped", "omit", "omits",
            "omitted", "forget", "forgets", "forgotten", "neglect", "neglects", "ignore", "ignores", "overlook",
            "overlooks",
            // verbs of hiding or playing down: "Bitte keine Wartezeiten verschweigen", "no sugarcoating of X" keep X
            "verschweigen", "verschweigt", "verharmlosen", "verharmlost", "kleinreden", "kleinredet", "beschönigen",
            "beschoenigen", "beschönigt", "beschoenigt", "überspringen", "ueberspringen", "überspringt",
            "ueberspringt", "verheimlichen", "verheimlicht", "herunterspielen", "totschweigen", "vertuschen",
            "vertuscht", "unterschlagen", "unterschlägt", "unterschlaegt", "unerwähnt", "unerwaehnt", "ausblenden",
            "ausblendet", "verstecken", "unterschätzen", "unterschaetzen", "unterschätzt", "unterschaetzt", "hide",
            "hides", "hiding", "conceal", "conceals", "downplay", "downplays", "downplaying", "sugarcoat",
            "sugarcoats", "sugarcoating", "whitewash", "whitewashing", "understate", "understates", "schönreden",
            "schoenreden", "schönredet", "schoenredet", "schönfärben", "schoenfaerben", "bagatellisieren",
            "bagatellisiert", "verniedlichen", "verniedlicht"));

    /** German forms of "sein" and "werden" before an agent: "sind von der Police nicht abgedeckt". */
    private static final Set<String> PASSIVE_WORDS = new HashSet<String>(Arrays.asList(
            "ist", "sind", "wird", "werden", "wurde", "wurden", "bleibt", "bleiben", "sei", "seien"));

    /** Words between "by"/"von" and the one who leaves out: "by most policies", "von der Police". */
    private static final Set<String> AGENT_DETERMINERS = new HashSet<String>(Arrays.asList(
            "the", "a", "an", "this", "these", "that", "most", "many", "some", "all", "any", "standard", "typical",
            "your", "their", "its", "our", "meisten", "vielen", "allen", "manchen", "einigen", "ihre", "ihrer",
            "ihrem", "ihren", "seine", "seiner", "seinem", "unsere", "unserer", "unserem", "diese", "dieser",
            "diesem", "dieses", "jeder", "jedem", "jede", "of", "keinem", "keiner", "keine", "kein", "no", "none"));

    /** Words after "von"/"by" that make an adverb, not an agent: "von vornherein", "von Anfang an", "by default". */
    private static final Set<String> NO_AGENT = new HashSet<String>(Arrays.asList(
            "vornherein", "vorneherein", "anfang", "beginn", "choice", "intention", "intent"));

    /** Other names of the book or its parts: the book only where the agent ends with them ("this course", not "the course fee", "Section I of the policy"). */
    private static final Set<String> BOOK_SYNONYMS = new HashSet<String>(Arrays.asList(
            "manual", "course", "volume", "band", "anleitung", "kurs", "publikation", "publication", "chapter",
            "chapters", "section", "sections", "kapitel", "abschnitt", "analyse", "analysis", "untersuchung", "inhalt",
            "themenumfang"));

    /** At most this many words make a list item that a scope statement or "ohne" carries over a comma. */
    private static final int LIST_ITEM = 4;

    private static final int SCOPE_WINDOW = 3;

    /** A sub-card's word of this length or more is found by its start (see {@link #key}). */
    private static final int STEM_FROM = 4;
    private static final int STEM_MIN = 6;
    private static final int STEM_ENDING = 3;

    private ExclusionCards() {
    }

    /** What a concept's exclusion cards hold; immutable. */
    public static final class Found {
        private final List<String> cards;
        private final List<String> terms;
        private final List<String> skipped;

        Found(List<String> cards, List<String> terms, List<String> skipped) {
            this.cards = Collections.unmodifiableList(cards);
            this.terms = Collections.unmodifiableList(terms);
            this.skipped = Collections.unmodifiableList(skipped);
        }

        /** The titles of the exclusion cards, in concept order, each once. */
        public List<String> getCards() {
            return cards;
        }

        /**
         * Their direct sub-cards that the mission names where it leaves something out, each once whatever its case;
         * never one that a card elsewhere in the concept names, whole or as part of its title.
         */
        public List<String> getTerms() {
            return terms;
        }

        /**
         * Their other direct sub-cards: named by a card elsewhere in the concept, or not named where the mission
         * leaves something out; none goes to the blacklist.
         */
        public List<String> getSkipped() {
            return skipped;
        }
    }

    /** The exclusion cards of a concept document and their terms (see the class comment). */
    public static Found of(String document, String mission) {
        Reading reading = Reading.of(mission);
        Map<String, List<String>> candidates = new LinkedHashMap<String, List<String>>();
        Set<String> elsewhere = new HashSet<String>();
        for (JsonElement element : concept(document)) {
            if (element.isJsonPrimitive()) {
                String label = element.getAsString().trim();
                if (!label.isEmpty()) {
                    if (isExclusionTitle(label)) {
                        candidate(candidates, label);
                    } else {
                        elsewhere.add(label.toLowerCase(Locale.ROOT));
                    }
                }
            } else if (element.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                    String label = entry.getKey().trim();
                    if (label.isEmpty() || !entry.getValue().isJsonArray()) {
                        continue;
                    }
                    if (isExclusionTitle(label)) {
                        List<String> own = candidate(candidates, label);
                        for (JsonElement child : entry.getValue().getAsJsonArray()) {
                            own.addAll(labelsOf(child));
                        }
                    } else {
                        elsewhere.add(label.toLowerCase(Locale.ROOT));
                        collectAll(entry.getValue().getAsJsonArray(), elsewhere);
                    }
                }
            }
        }
        List<List<String>> elsewhereWords = new ArrayList<List<String>>();
        for (String name : elsewhere) {
            elsewhereWords.add(words(name));
        }
        Set<String> kept = new HashSet<String>();
        for (Map.Entry<String, List<String>> card : candidates.entrySet()) {
            if (decide(card.getKey(), distinct(card.getValue()), reading, elsewhere, elsewhereWords)) {
                kept.add(card.getKey());
            }
        }
        for (Map.Entry<String, List<String>> card : candidates.entrySet()) {
            if (!kept.contains(card.getKey())) { // a theme after all: what it names is no term either
                elsewhere.add(card.getKey().toLowerCase(Locale.ROOT));
                elsewhereWords.add(words(card.getKey()));
                for (String subCard : card.getValue()) {
                    elsewhere.add(subCard.toLowerCase(Locale.ROOT));
                    elsewhereWords.add(words(subCard));
                }
            }
        }
        List<String> cards = new ArrayList<String>();
        List<String> terms = new ArrayList<String>();
        List<String> skipped = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        for (Map.Entry<String, List<String>> card : candidates.entrySet()) {
            if (!kept.contains(card.getKey())) {
                continue;
            }
            List<String> subCards = distinct(card.getValue());
            cards.add(card.getKey());
            for (String subCard : subCards) {
                if (!seen.add(subCard.toLowerCase(Locale.ROOT))) {
                    continue;
                }
                if (!namedElsewhere(subCard, elsewhere, elsewhereWords) && !namedByStart(subCard, elsewhereWords)
                        && reading.leavesOut(keys(subCard))) {
                    terms.add(subCard);
                } else {
                    skipped.add(subCard);
                }
            }
        }
        return new Found(cards, terms, skipped);
    }

    /** Whether a first-level card without sub-cards is an exclusion card for this mission (class comment). */
    public static boolean isExclusionCard(String label, String mission) {
        return isExclusionCard(label, Collections.<String>emptyList(), mission);
    }

    /** Whether a first-level card with these direct sub-cards is an exclusion card for this mission. */
    public static boolean isExclusionCard(String label, List<String> subCards, String mission) {
        return isExclusionTitle(label) && decide(label, distinct(subCards), Reading.of(mission),
                Collections.<String>emptySet(), Collections.<List<String>>emptyList());
    }

    /** Rules 2 to 4 of the class comment for a card whose title is an exclusion title. */
    private static boolean decide(String label, List<String> subCards, Reading reading, Set<String> elsewhere,
                                  List<List<String>> elsewhereWords) {
        int noun = reading.nounUse(label);
        if (noun == NOUN_AS_WORD || reading.asksAboutTitleWord(label)) {
            return false;
        }
        int counted = 0;
        int leftOut = 0;
        int firmly = 0;
        for (String subCard : subCards) {
            List<String[]> keys = keys(subCard);
            if (keys.isEmpty()) {
                continue;
            }
            if (reading.namesAsSubject(keys)) {
                return false;
            }
            if (!namedElsewhere(subCard, elsewhere, elsewhereWords)) {
                counted++;
                if (reading.leavesOut(keys)) {
                    leftOut++;
                    if (reading.leavesOutFirmly(keys)) {
                        firmly++;
                    }
                }
            }
        }
        if (counted == 0) {
            return reading.statesScope && noun == NO_NOUN;
        }
        if (2 * leftOut == counted && firmly == 0) {
            return false; // a tie carried only by "ohne" or "Not for X" may be the audience, not the book's bounds
        }
        return leftOut > 0 && 2 * leftOut >= counted;
    }

    /** Rule 1: whether a card's title marks it as the mission's exclusions by its words alone. */
    public static boolean isExclusionTitle(String label) {
        String title = label == null ? "" : label.trim();
        int[] cut = cut(title);
        if (cut == null) {
            return marks(words(title)) == Boolean.TRUE;
        }
        Boolean head = marks(words(title.substring(0, cut[0])));
        if (head != null) {
            return head; // the part before the cut decides; what follows names the excluded things
        }
        return isExclusionTitle(title.substring(cut[0] + cut[1])); // "Kapitel 6: Ausschlüsse (Steuerrecht)"
    }

    /** Whether the mission leaves anything out (see the class comment), by a scope statement or otherwise. */
    public static boolean missionExcludes(String mission) {
        return Reading.of(mission).leavesAnythingOut;
    }

    private static final int NO_NOUN = 0;
    private static final int NOUN_IN_WORD = 1;
    private static final int NOUN_AS_WORD = 2;

    /** A clause of the mission: its words, folded, and which of them stand where the mission leaves something out. */
    private static final class Clause {
        final List<String> words;
        final boolean[] out;
        /** An exclusion heading, or a short item whose list the commas leave open: names in it count for nothing. */
        boolean neutral;
        /** Its words that a scope statement, a heading or "ohne" already covers. */
        boolean handled;
        /** Left out only by "ohne" or an opening negation ("Not for X"): too weak to carry a tie. */
        boolean weak;
        /** A scope statement stands in it. */
        boolean scoped;
        /** The clauses of the exclusion heading this clause closes, when it opens a list below. */
        List<Clause> group = Collections.emptyList();

        Clause(List<String> words) {
            this.words = words;
            this.out = new boolean[words.size()];
        }

        boolean has(Set<String> set) {
            for (String word : words) {
                if (set.contains(word)) {
                    return true;
                }
            }
            return false;
        }

        /**
         * A short item of a list: at most {@value #LIST_ITEM} words, or as many words that name something when it
         * does not start with a linking word ("Große Dachanlagen über 30 kWp"); no book word, no clause opener.
         */
        boolean listItem() {
            if (words.isEmpty() || has(BOOK_WORDS) || CLAUSE_OPENERS.contains(words.get(0))) {
                return false;
            }
            if (words.size() <= LIST_ITEM || LINK_WORDS.contains(words.get(0))) {
                return words.size() <= LIST_ITEM; // "mit vielen Beispielen zur groben Fahrlässigkeit" is no item
            }
            int content = 0;
            for (String word : words) {
                if (!ARTICLES.contains(word) && !ITEM_FUNCTION_WORDS.contains(word) && !LINK_WORDS.contains(word)
                        && !isNumber(word)) {
                    content++;
                }
            }
            return content <= LIST_ITEM;
        }

        /** Short items only, nothing that leaves out or asks: a line that lists what a heading above names. */
        boolean plainItem() {
            return listItem() && !has(MISSION_NEGATIONS) && !has(PREPOSITIONS) && !has(PREDICATIVE)
                    && !has(MARKS);
        }

        void leaveOut(int from) {
            for (int i = from; i < out.length; i++) {
                out[i] = true;
            }
        }
    }

    /** A part of a sentence up to a colon or a dash between spaces, as clauses split at commas and brackets. */
    private static final class Segment {
        final List<Clause> clauses = new ArrayList<Clause>();
        /** Whether a colon or a dash ends it. */
        boolean opensList;
    }

    /** How a mission reads: which words stand where it leaves something out. */
    static final class Reading {
        final List<Clause> clauses = new ArrayList<Clause>();
        /** A scope statement or an exclusion heading with something after it. */
        boolean statesScope;
        /** The line being read is a section of the book's own outline ("2. Ausschlüsse: X" among "1. Leistungen"). */
        boolean outline;
        boolean leavesAnythingOut;
        /** The words ending in "buch"/"book" that the mission's opening names the book by: "Ein veganes Kochbuch für". */
        final Set<String> bookNames = new HashSet<String>();
        /** The nouns of the book ("Ratgeber", "guide", "Buch") in the mission's first sentence: "Ein Docker-Buch für". */
        final Set<String> ownNouns = new HashSet<String>();

        /** Words ending in "buch"/"book" in the first sentence before its first linking word: the book's own noun. */
        private static Set<String> bookNames(String text) {
            Set<String> names = new HashSet<String>();
            String[] parts = text.split("[.!?\\n:]", 2);
            List<String> opening = words(parts.length == 0 ? "" : parts[0]);
            for (int j = 0; j < opening.size(); j++) {
                String word = opening.get(j);
                if (LINK_WORDS.contains(word) || "zum".equals(word) || "zur".equals(word) || "im".equals(word)
                        || "in".equals(word) || "of".equals(word) || "to".equals(word)) {
                    break;
                }
                if (word.length() > 4 && (word.endsWith("buch") || word.endsWith("book")) && headNoun(opening, j)) {
                    names.add(word);
                }
            }
            List<String> all = words(text); // "Für Einsteiger soll ein Kochbuch entstehen", "as a cookbook"
            for (int j = 0; j < all.size(); j++) {
                String word = all.get(j);
                if (word.length() > 4 && (word.endsWith("buch") || word.endsWith("book")) && headNoun(all, j)
                        && (INTRODUCERS.contains(at(all, j - 1)) && !"such".equals(at(all, j - 2))
                        || INTRODUCERS.contains(at(all, j - 2)))) {
                    names.add(word);
                }
            }
            Set<String> endings = new HashSet<String>();
            for (String name : names) { // "ein Familienkochbuch" names "im Kochbuch" too
                for (int k = 1; k < name.length() - 4; k++) {
                    endings.add(name.substring(k));
                }
            }
            names.addAll(endings);
            return names;
        }

        /**
         * Whether the word at {@code j} is the head of its noun phrase, not a modifier of the book's own noun: "ein
         * Kochbuch für", but not "A Facebook guide", "Ein Grundbuch-Ratgeber", "this MacBook manual".
         */
        private static boolean headNoun(List<String> words, int j) {
            String next = at(words, j + 1);
            return next == null || !BOOK_WORDS.contains(next) && !BOOK_NOUNS.contains(next) && !GENRES.contains(next)
                    && !BOOK_SYNONYMS.contains(next);
        }

        /** Words that introduce the work being written: "ein Kochbuch", "als Praxisbuch", "a cookbook", "this handbook". */
        private static final Set<String> INTRODUCERS = new HashSet<String>(Arrays.asList(
                "ein", "eine", "einen", "als", "a", "an", "as", "this", "dieses", "unser", "our", "my", "mein"));

        /**
         * Whether the clause ends in a verb that keeps what "nichts aus dem X" names: "Nichts aus dem Bereich Vorsorge
         * streichen / kürzen / zitieren"; not a verb that puts X in the book ("Nichts aus dem Bereich X behandeln /
         * aufnehmen / erwähnen") and not a noun ("Nichts aus dem Bereich Vorsorge, bitte", "... Vorsorge mehr").
         */
        private boolean keepingVerbAtEnd(List<String> w) {
            int last = w.size() - 1;
            while (last > 0 && CLAUSE_TAILS.contains(w.get(last))) {
                last--;
            }
            String word = w.get(last);
            if (!lowerWords.contains(word)) {
                return false; // "Nichts aus dem Bereich Vorsorge."
            }
            if (!INCLUDING.contains(word) && !SCOPE_WORDS.contains(word) && !TEACH_VERBS.contains(word)) {
                return true; // "streichen", "kürzen", "zitieren"
            }
            String before = at(w, last - 1); // "falsch darstellen", "vereinfacht darstellen": a manner, X stays
            return before != null && lowerWords.contains(before) && !ARTICLES.contains(before)
                    && !LINK_WORDS.contains(before) && !PREPOSITIONS.contains(before) && !FURTHER.contains(before)
                    && !CLAUSE_TAILS.contains(before) && !MISSION_NEGATIONS.contains(before);
        }

        /** Words that may close a clause after its verb or noun: "Nichts aus dem Bereich Vorsorge mehr, bitte". */
        private static final Set<String> CLAUSE_TAILS = new HashSet<String>(Arrays.asList(
                "mehr", "bitte", "also", "insgesamt", "generell", "grundsätzlich", "grundsaetzlich", "überhaupt",
                "ueberhaupt", "danke", "eben", "halt"));

        /** Verbs that put a thing in the book: "Nichts aus dem Bereich X behandeln / aufnehmen / erwähnen". */
        private static final Set<String> INCLUDING = new HashSet<String>(Arrays.asList(
                "aufnehmen", "reinnehmen", "hineinnehmen", "einbauen", "einbringen", "bringen", "erwähnen",
                "erwaehnen", "thematisieren", "ansprechen", "aufgreifen", "besprechen", "erläutern", "erlaeutern",
                "erzählen", "erzaehlen", "schreiben", "darstellen", "vorstellen", "berücksichtigen",
                "beruecksichtigen", "abdecken", "recherchieren", "vertiefen", "behandeln", "erklären", "erklaeren"));

        /** Package words the mission uses as a heading without a negation: "Included:", "Im Preis inbegriffen:". */
        final Set<String> positiveHeadings = new HashSet<String>();
        /** Whether the clause that {@link #cues} reads is the last of its segment: no "..., das kommt in Kapitel 9" after it. */
        private boolean lastClause;
        /** The words the mission writes in lower case somewhere: verbs and adjectives, no German noun. */
        final Set<String> lowerWords = new HashSet<String>();
        private static final Pattern LOWER_WORD = Pattern.compile("(?<![\\p{L}\\p{N}-])[a-zäöüß][\\p{L}]*");

        static Reading of(String mission) {
            Reading reading = new Reading();
            String text = normalizeMission(mission == null ? "" : mission);
            reading.bookNames.addAll(bookNames(text));
            for (String word : words(text.split("[.!?\\n:]", 2)[0])) {
                if (BOOK_NOUNS.contains(word)) {
                    reading.ownNouns.add(word);
                }
            }
            Matcher lower = LOWER_WORD.matcher(text); // German nouns are capitalized: "streichen" in "Nichts aus X streichen" is a verb
            while (!text.equals(text.toLowerCase(Locale.ROOT)) && lower.find()) { // not in a mission written all in lower case
                reading.lowerWords.add(lower.group());
            }
            Matcher positive = POSITIVE_HEADING.matcher(text);
            while (positive.find()) {
                String word = positive.group(2).toLowerCase(Locale.ROOT);
                if (positive.group(1) == null && PACKAGE_WORDS.contains(word)) {
                    reading.positiveHeadings.add(word);
                }
            }
            boolean inList = false;
            boolean takeNextLine = false;
            Clause heading = null;
            int openerIndent = -1;
            int itemIndent = -1;
            boolean plainTaken = false;
            Boolean itemArrow = null;
            String[] lines = text.split("\\r\\n|\\r|\\n");
            for (int lineNo = 0; lineNo < lines.length; lineNo++) {
                String raw = lines[lineNo];
                String line = raw.trim();
                if (line.isEmpty()) {
                    continue;
                }
                int indent = raw.length() - raw.replaceAll("^\\s+", "").length();
                Matcher bullet = BULLET.matcher(line);
                boolean isBullet = bullet.lookingAt();
                boolean arrow = isBullet && line.startsWith("→");
                if (isBullet) {
                    line = line.substring(bullet.end()).trim();
                }
                if (inList && arrow && itemArrow == Boolean.FALSE) {
                    for (List<Segment> sentence : sentences(line)) { // "- Kfz\n→ dafür Vorsatz": a note, the list goes on
                        reading.read(sentence);
                    }
                    continue;
                }
                // a bullet heading without a colon takes only bullets below it; a sibling is an outline item
                boolean nested = !isBullet || openerIndent < 0 || indent > openerIndent;
                if (isBullet && itemIndent >= 0 && indent < itemIndent) {
                    nested = false;
                }
                if (inList && isBullet && plainTaken && fieldLabel(line)) {
                    inList = false; // "Nicht behandelt:\nGewerbemiete.\n- Zielgruppe: Mieter": a profile line
                }
                if (inList && nested && (isBullet || takeNextLine)) {
                    List<List<Segment>> sentences = sentences(line);
                    int take = sentences.size();
                    if (!isBullet) { // a line after "Out of scope:": its items, then the text reads as text
                        plainTaken = true;
                        take = 1;
                        while (take < sentences.size() && plain(sentences.get(take))) {
                            take++;
                        }
                    } else if (itemIndent < 0) {
                        itemIndent = indent;
                        itemArrow = arrow;
                    }
                    for (int s = 0; s < take; s++) {
                        for (Segment segment : sentences.get(s)) {
                            for (Clause clause : segment.clauses) {
                                clause.leaveOut(0);
                                clause.handled = true;
                                reading.clauses.add(clause);
                            }
                        }
                    }
                    if (heading != null) {
                        for (Clause part : neutralGroup(heading)) {
                            part.neutral = true;
                        }
                        heading = null;
                        reading.statesScope = true;
                        reading.leavesAnythingOut = true;
                    }
                    takeNextLine = false;
                    if (take < sentences.size()) {
                        inList = false;
                        boolean endsText = line.matches(".*[.!][*_\"'“”»«)\\]]*$");
                        for (int s = take; s < sentences.size(); s++) {
                            Clause open = reading.read(sentences.get(s));
                            if (open != null && s == sentences.size() - 1 && !endsText && !holdsNoun(open.group)) {
                                inList = true; // "Gewerbemiete. Ebenfalls ausgeschlossen:" and the list below
                                heading = open;
                                takeNextLine = sentences.get(s).get(sentences.get(s).size() - 1).opensList;
                                openerIndent = -1;
                                itemIndent = -1;
                            }
                        }
                    }
                    continue;
                }
                inList = false;
                takeNextLine = false;
                heading = null;
                plainTaken = false;
                openerIndent = -1;
                itemIndent = -1;
                itemArrow = null;
                reading.outline = outlineSection(lines, lineNo);
                List<List<Segment>> sentences = sentences(line);
                // "... claims and exclusions." ends a sentence; "Was gehört nicht ins Buch?" may head a list
                boolean endsSentence = line.matches(".*[.!][*_\"'“”»«)\\]]*$") && !line.matches(".*(\\.\\.\\.|…)[*_\"'“”»«)\\]]*$");
                // "What's not covered?" asks for the subject; "Was gehört nicht ins Buch?" names the book
                boolean asksQuestion = line.matches(".*\\?[*_\"'“”»«)\\]]*$")
                        || line.matches(".*(\\.\\.\\.|…)[*_\"'“”»«)\\]]*$") && opensWithQuestionWord(line);
                for (int s = 0; s < sentences.size(); s++) {
                    List<Segment> sentence = sentences.get(s);
                    boolean last = s == sentences.size() - 1;
                    Clause open = reading.read(sentence);
                    if (open == null && last && asksQuestion) { // "Was gehört nicht ins Buch?", "Was behandelt das Buch nicht?"
                        Segment end = sentence.get(sentence.size() - 1);
                        Clause closing = end.clauses.get(end.clauses.size() - 1);
                        if (closing.scoped && (closing.has(BOOK_WORDS) || closing.has(AUTHORS)) && onlyScopeWords(closing)) {
                            open = closing;
                            open.group = Collections.singletonList(closing);
                        }
                    }
                    if (open != null && last && (!endsSentence || announces(open.group))
                            && !(asksQuestion && !groupHas(open, BOOK_WORDS) && !groupHas(open, AUTHORS)
                            && !groupHas(open, BOOK_VERBS))) {
                        inList = true;
                        heading = open;
                        takeNextLine = sentence.get(sentence.size() - 1).opensList;
                        openerIndent = isBullet && !takeNextLine ? indent : -1;
                    }
                }
                reading.outline = false;
            }
            return reading;
        }

        /** Mission meta headings: a sibling with one of them makes a list of the mission's parts, not the book's. */
        private static final Set<String> PROFILE_WORDS = new HashSet<String>(Arrays.asList(
                "zielgruppe", "audience", "ton", "tone", "stil", "style", "ziel", "ziele", "goal", "goals", "format",
                "länge", "laenge", "length", "sprache", "language", "mission", "hinweise", "hinweis", "notes", "note",
                "leser", "leserschaft", "readers", "reader", "umfang", "scope", "fokus", "focus", "schwerpunkt",
                "schwerpunkte", "struktur", "structure", "aufbau", "inhalt", "inhalte", "contents", "gliederung",
                "outline", "titel", "title", "quellen", "sources", "recherche", "research", "zweck", "purpose",
                "kontext", "context", "hintergrund", "background", "anforderungen", "requirements"));

        private static final Pattern PART_PREFIX = Pattern.compile(
                "(?iu)(teil|part|kapitel|chapter|abschnitt|section)\\s+\\d{1,2}\\s*[:.)]\\s*");

        /** The kind of an outline line: bullet, number, letter, markdown heading, "Teil 2:", or plain text. */
        private static char kind(String trimmed) {
            if (trimmed.startsWith("#")) {
                return 'h';
            }
            Matcher bullet = BULLET.matcher(trimmed);
            if (bullet.lookingAt()) {
                char c = trimmed.charAt(0);
                return Character.isDigit(c) ? 'n' : Character.isLetter(c) ? 'a' : 'b';
            }
            return PART_PREFIX.matcher(trimmed).lookingAt() ? 'p' : 't';
        }

        private static String content(String trimmed, char kind) {
            if (kind == 'h') {
                return trimmed.replaceAll("^#+\\s*", "");
            }
            if (kind == 'p') {
                Matcher part = PART_PREFIX.matcher(trimmed);
                return part.lookingAt() ? trimmed.substring(part.end()) : trimmed;
            }
            Matcher bullet = BULLET.matcher(trimmed);
            return bullet.lookingAt() ? trimmed.substring(bullet.end()).trim() : trimmed;
        }

        private static int indentOf(String raw) {
            return raw.length() - raw.replaceAll("^\\s+", "").length();
        }

        /**
         * Whether line {@code n} is a section of the book's own outline: its first part is a heading with the
         * exclusion noun ("2. Ausschlüsse: Hochwasser", "- Exclusions", "## Exclusions", "Teil 2: Ausschlüsse") and
         * a sibling of the same kind and depth names a plain section ("1. Leistungen", "## Coverage"); not a sibling
         * with a label ("- Zielgruppe: Mieter") or a meta heading ("## Zielgruppe"). Plain text lines need a sibling
         * on both sides ("Coverage\nExclusions\n- Floods\nClaims"), so a title line above does not count.
         */
        private static boolean outlineSection(String[] lines, int n) {
            String trimmed = lines[n].trim();
            char kind = kind(trimmed);
            List<List<Segment>> sentences = sentences(content(trimmed, kind));
            if (sentences.isEmpty()) {
                return false;
            }
            Segment first = sentences.get(0).get(0);
            List<String> all = new ArrayList<String>();
            for (Clause clause : first.clauses) {
                all.addAll(clause.words);
            }
            if (marks(all) != Boolean.TRUE) {
                return false;
            }
            boolean negated = false;
            for (String word : all) {
                negated |= MISSION_NEGATIONS.contains(word);
                if (negated && (BOOK_WORDS.contains(word) || "this".equals(word) || word.startsWith("dies"))) {
                    return false; // "2. Ausschlüsse (nicht im Buch):", "Exclusions (not in this book):"
                }
            }
            if (!holdsNoun(first.clauses)) { // "- Not covered" as a section, not "- Nicht im Buch", "- Out of scope"
                for (String word : all) {
                    if (BOOK_WORDS.contains(word) || BOOK_VERBS.contains(word) || AUTHORS.contains(word)
                            || "here".equals(word) || "hier".equals(word)) {
                        return false;
                    }
                }
            }
            boolean before = sibling(lines, n, -1, kind);
            boolean after = sibling(lines, n, 1, kind);
            return before && after; // in the middle of the outline: a last item "- Ausschlüsse: X" may close a topic list
        }

        private static boolean sibling(String[] lines, int n, int step, char kind) {
            int indent = indentOf(lines[n]);
            for (int j = n + step; j >= 0 && j < lines.length; j += step) {
                String trimmed = lines[j].trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                char other = kind(trimmed);
                int depth = indentOf(lines[j]);
                if (kind == 'h' || kind == 'p' || kind == 't') {
                    if (other != kind) {
                        if (kind == 't' && other != 'b' && other != 'n' && other != 'a') {
                            return false;
                        }
                        continue; // the items below a heading
                    }
                } else if (depth > indent || (kind == 'n' || kind == 'a') && other == 'b' && depth == indent) {
                    continue; // the sub-items of a sibling, also bullets flush under "2. Ausschlüsse:"
                }
                if (other != kind || depth != indent) {
                    return false;
                }
                String text = content(trimmed, other);
                if (qualityLine(text) && outlineList(lines, n, kind)) {
                    continue; // "4. Kurz und knapp", "- Up to date" between sections: look at the next sibling
                }
                return plainSection(text, kind);
            }
            return false;
        }

        /**
         * Whether the list of line {@code n} is made of headings or parts, or stands under a label that names an outline
         * ("Gliederung:", "Aufbau:", "Outline:"); not a list of wishes ("Wünsche:", "- Locker geschrieben").
         */
        private static boolean outlineList(String[] lines, int n, char kind) {
            if (kind == 'h' || kind == 'p') {
                return true;
            }
            int indent = indentOf(lines[n]);
            for (int j = n - 1; j >= 0; j--) {
                String trimmed = lines[j].trim();
                if (trimmed.isEmpty()) {
                    continue;
                }
                char other = kind(trimmed);
                int depth = indentOf(lines[j]);
                if (other == kind && depth == indent || depth > indent
                        || (kind == 'n' || kind == 'a') && other == 'b' && depth == indent) {
                    continue; // the items of the list and their sub-items
                }
                for (String word : words(trimmed)) {
                    if (OUTLINE_LABELS.contains(word)) {
                        return true;
                    }
                }
                return false;
            }
            return false;
        }

        /** Labels that put an outline of the book below them: "Gliederung:", "Aufbau:", "Outline:". */
        private static final Set<String> OUTLINE_LABELS = new HashSet<String>(Arrays.asList(
                "gliederung", "aufbau", "inhaltsverzeichnis", "kapitel", "kapitelstruktur", "struktur", "outline",
                "structure", "contents", "chapters", "toc"));

        /** Whether a sibling line is one short item that only says how the book is written ("Kompakt", "Up to date"). */
        private static boolean qualityLine(String text) {
            if (text.contains(":")) {
                return false;
            }
            List<List<Segment>> sentences = sentences(text);
            if (sentences.size() != 1 || sentences.get(0).size() != 1 || sentences.get(0).get(0).clauses.size() != 1) {
                return false;
            }
            Clause clause = sentences.get(0).get(0).clauses.get(0);
            return clause.plainItem() && quality(clause.words);
        }

        /** A plain section name: short items, no label colon, no exclusion, no meta word, no sentence. */
        private static boolean plainSection(String text, char kind) {
            if (text.contains(":") || kind == 't' && text.matches(".*[.!?]$")) {
                return false;
            }
            List<List<Segment>> sentences = sentences(text);
            if (sentences.size() != 1 || sentences.get(0).size() != 1) {
                return false;
            }
            for (Clause clause : sentences.get(0).get(0).clauses) {
                if (!clause.plainItem() || clause.has(PROFILE_WORDS) || LINK_WORDS.contains(clause.words.get(0))
                        || quality(clause.words)) {
                    return false;
                }
                for (String word : clause.words) {
                    if (metaWord(word)) {
                        return false;
                    }
                }
            }
            return true;
        }

        /**
         * Whether an item says how the book is written, not what it holds: a German adjective without ending that
         * opens it ("Praxisnah mit Compose", "Aktuell", "Leicht verständlich") or only words of manner ("Beginner
         * friendly", "Up to date", "Hands-on"); not "Simple claims", "Aktuelle Tarife", "Gesetzlich Versicherte".
         */
        private static boolean quality(List<String> words) {
            boolean content = false;
            boolean allManner = true;
            for (int i = 0; i < words.size(); i++) {
                String word = words.get(i);
                if (LINK_WORDS.contains(word) || ARTICLES.contains(word) || ITEM_FUNCTION_WORDS.contains(word)
                        || COORDINATORS.contains(word)) {
                    continue;
                }
                boolean german = germanQuality(fold(word));
                String next = at(words, i + 1);
                if (german && !content && (next == null || LINK_WORDS.contains(next) || COORDINATORS.contains(next))) {
                    return true; // "Praxisnah mit Compose", "Verständlich und kompakt"; not "Gesetzlich Versicherte"
                }
                content = true;
                allManner &= german || ENGLISH_QUALITIES.contains(word);
            }
            return content && allManner;
        }

        private static boolean germanQuality(String folded) {
            return GERMAN_QUALITIES.contains(folded) || folded.length() > 6 && folded.endsWith("nah");
            // no "-lich"/"-isch" rule: "Gesetzlich", "Medizinisch", "Typisch" name an outline's aspects
        }

        /** German adjectives without ending, folded, that say how a book is written. */
        private static final Set<String> GERMAN_QUALITIES = new HashSet<String>(Arrays.asList(
                "aktuell", "einfach", "kompakt", "kurz", "knapp", "locker", "anschaulich", "humorvoll", "sachlich",
                "leicht", "modern", "fundiert", "prazise", "unterhaltsam", "lebendig", "motivierend", "schnell",
                "gunstig", "witzig", "lustig", "kurzweilig", "verstandlich", "ubersichtlich", "ausfuhrlich",
                "praxisnah", "praxisorientiert", "bebildert", "illustriert", "einsteigerfreundlich", "geschrieben",
                "praktisch", "pragmatisch", "anschaulich", "leserfreundlich", "alltagstauglich", "wissenschaftlich",
                "personlich", "ehrlich", "empathisch", "realistisch", "verlasslich", "kompetent", "serios",
                "spannend", "inspirierend", "ermutigend", "zeitgemass", "unkompliziert", "nachvollziehbar"));

        /** English words of manner: an item made only of them says how the book is written. */
        private static final Set<String> ENGLISH_QUALITIES = new HashSet<String>(Arrays.asList(
                "friendly", "practical", "hands", "simple", "easy", "concise", "short", "clear", "current",
                "accessible", "detailed", "illustrated", "fun", "casual", "formal", "engaging", "conversational",
                "approachable", "actionable", "up", "date", "readable", "lighthearted", "humorous", "beginner",
                "plain", "brief", "light", "warm", "witty", "read", "follow", "understand", "jargon", "free",
                "written", "pragmatic", "upbeat"));

        /** Words of a brief's own sections, folded: "## Themen", "Kernthemen", "Constraints", "Must cover". */
        private static final Set<String> META = new HashSet<String>(Arrays.asList(
                "themen", "thema", "topic", "topics", "stil", "style", "ton", "tone", "tonalitat", "voice",
                "constraint", "constraints", "deliverable", "deliverables", "vorgaben", "anforderungen",
                "requirements", "besonderheiten", "wunsche", "wunsch", "wishes", "must", "nice", "optional",
                "extras", "sonstiges", "misc", "other", "others", "beispiele", "examples", "ubungen", "exercises",
                "budget", "deadline", "termine", "timeline", "zeitplan", "seiten", "pages", "kapitel", "chapter",
                "chapters", "perspektive", "perspective", "prioritaten", "priorities", "regeln", "rules", "dos",
                "donts", "tipps", "tips", "soll", "sollen", "should", "muss", "mussen", "kann", "can", "key",
                "core", "main", "pflicht", "kur", "rahmen", "abgrenzung", "abgrenzungen", "limits", "boundaries",
                "erwartungen", "expectations", "kriterien", "criteria", "hinweise", "notes", "zielgruppe",
                "audience", "leser", "leserschaft", "readers", "goals", "goal", "ziel", "ziele", "zweck", "purpose",
                "format", "lange", "length", "umfang", "scope", "fokus", "focus", "inhalt", "inhalte", "content",
                "contents", "quellen", "sources", "sprache", "language", "struktur", "structure", "aufbau",
                "gliederung", "outline", "kontext", "context", "hintergrund", "background", "mission", "titel",
                "title", "recherche", "research", "overview", "uberblick", "summary", "zusammenfassung", "beschreibung",
                "description", "guidelines", "richtlinien", "wichtig", "important", "anmerkungen", "notizen",
                "remarks", "comments", "details", "info", "infos", "allgemeines", "general", "misc", "sonstiges"));

        /** Endings of folded compound meta words: "Kernthemen", "Schreibstil", "Rahmenbedingungen". */
        private static final String[] META_ENDINGS = {
                "themen", "thema", "topics", "stil", "style", "tonalitat", "vorgaben", "bedingungen",
                "anforderungen", "requirements", "beispiele", "examples", "ubungen", "exercises", "gruppe", "quellen",
                "schwerpunkte", "schwerpunkt", "ziele", "inhalte", "kriterien", "hinweise", "profil", "profile",
                "richtlinien", "guidelines", "beschreibung", "description", "ubersicht", "uberblick"};

        private static boolean metaWord(String word) {
            String folded = fold(word);
            if (META.contains(folded) || SCOPE_WORDS.contains(word) || NEGATED.contains(word) || MARKS.contains(word)
                    || BOOK_PARTS.contains(word)) {
                return true;
            }
            for (String ending : META_ENDINGS) {
                if (folded.endsWith(ending)) {
                    return true;
                }
            }
            return false;
        }

        /** "Und was ist nicht abgedeckt ...": a question that trails off, read like one with a question mark. */
        private static boolean opensWithQuestionWord(String line) {
            List<List<Segment>> sentences = sentences(line);
            if (sentences.isEmpty()) {
                return false;
            }
            List<Segment> last = sentences.get(sentences.size() - 1);
            List<String> words = last.get(0).clauses.get(0).words;
            int first = 0;
            while (first < words.size() && OPENERS.contains(words.get(first))) {
                first++;
            }
            return first < words.size() && QUESTION_WORDS.contains(words.get(first));
        }

        /**
         * Whether a heading that ends a sentence still announces a list: it names the book or "folgende"/"following"
         * and holds no exclusion noun ("Not covered in this book.", "Folgende Themen sind ausgeschlossen.").
         */
        private static boolean announces(List<Clause> heading) {
            boolean names = false;
            boolean following = false;
            boolean topics = false;
            for (Clause clause : heading) {
                for (String word : clause.words) {
                    String folded = fold(word);
                    for (String stem : NOUN_STEMS) {
                        if (folded.contains(stem)) {
                            return false;
                        }
                    }
                    names |= BOOK_WORDS.contains(word);
                    following |= word.startsWith("folgend") || "following".equals(word);
                    topics |= "themen".equals(word) || "topics".equals(word) || "bereiche".equals(word)
                            || "areas".equals(word) || "punkte".equals(word) || "aspekte".equals(word);
                }
            }
            return names || following && topics;
        }

        /** Whether a question names only the book, its authors and its bounds: not "What does the book explain that ...". */
        private static boolean onlyScopeWords(Clause clause) {
            for (String word : clause.words) {
                if (!FILLER.contains(word) && !SCOPE_WORDS.contains(word) && !MISSION_NEGATIONS.contains(word)
                        && !QUESTION_WORDS.contains(word) && !BE_WORDS.contains(word) && !AUTHORS.contains(word)
                        && !OPENERS.contains(word)) {
                    return false;
                }
            }
            return true;
        }

        /** Whether a heading holds the exclusion noun: "Exclusions:" after an item may head a policy's list. */
        private static boolean holdsNoun(List<Clause> heading) {
            for (Clause clause : heading) {
                for (String word : clause.words) {
                    for (String stem : NOUN_STEMS) {
                        if (fold(word).contains(stem)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /**
         * The clauses of a heading that name no subject: all of them when each marks on its own or names the
         * bounds ("Ausschlüsse (nicht behandelt)", "Ausschlüsse, Abgrenzung"), else the closing clause only
         * ("Ausschlüsse (Fokus des Buchs)", "Exclusions (chapter 4)" use the noun as a subject).
         */
        private static List<Clause> neutralGroup(Clause heading) {
            for (Clause part : heading.group) {
                if (marks(part.words) != Boolean.TRUE && !part.has(LIMIT_WORDS) && !onlyBookOrIntent(part.words)) {
                    return Collections.singletonList(heading);
                }
            }
            return heading.group; // "Ausschlüsse (für dieses Buch)", "Exclusions (explicit)", "Ausschlüsse, bewusst"
        }

        /** Whether a heading part names only the book or that the leaving out is meant: "für dieses Buch", "bewusst". */
        private static boolean onlyBookOrIntent(List<String> words) {
            for (String word : words) {
                if (!BOOK_NOUNS.contains(word) && !INTENT_PART.contains(word)) {
                    return false; // "(Themenbereich)", "(research these)", "(im Buch)", "(Kapitel 4)": a subject
                }
            }
            return !words.isEmpty();
        }

        private static boolean groupHas(Clause open, Set<String> set) {
            for (Clause part : open.group) {
                if (part.has(set)) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a line starts with a short label and a colon: "Zielgruppe: Mieter", "Tone: friendly". */
        private static boolean fieldLabel(String line) {
            List<List<Segment>> sentences = sentences(line);
            if (sentences.isEmpty() || sentences.get(0).size() < 2) {
                return false;
            }
            Segment first = sentences.get(0).get(0);
            return first.opensList && first.clauses.size() == 1 && first.clauses.get(0).words.size() <= 2
                    && marks(first.clauses.get(0).words) == null || first.opensList && first.clauses.size() == 1
                    && first.clauses.get(0).words.size() <= 2 && marks(first.clauses.get(0).words) == Boolean.FALSE;
        }

        /** Whether a sentence is short items only: one segment, every clause a {@link Clause#plainItem}. */
        private static boolean plain(List<Segment> sentence) {
            if (sentence.size() != 1) {
                return false;
            }
            for (Clause clause : sentence.get(0).clauses) {
                if (!clause.plainItem()) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Read one sentence; returns the clause that closes it when the sentence ends in an exclusion heading or a
         * scope statement on the book with a colon and nothing after it, for list lines below.
         */
        private Clause read(List<Segment> sentence) {
            Clause open = null;
            for (int g = 0; g < sentence.size(); g++) {
                Segment segment = sentence.get(g);
                for (Clause clause : segment.clauses) {
                    clauses.add(clause);
                }
                if (outline && g == 0) {
                    for (Clause clause : segment.clauses) {
                        clause.handled = true; // "2. Ausschlüsse:", "- Not covered:" name a section of the outline
                    }
                }
                List<Clause> heading = outline ? Collections.<Clause>emptyList() : heading(segment);
                if (heading.isEmpty()) {
                    continue;
                }
                if (g == sentence.size() - 1) {
                    if (heading.size() == segment.clauses.size() || segment.opensList) {
                        open = heading.get(heading.size() - 1); // not the last item of "coverage, claims, exclusions"
                        open.group = heading;
                    }
                    continue;
                }
                for (Clause clause : heading) {
                    clause.neutral = true;
                    clause.handled = true;
                }
                statesScope = true;
                leavesAnythingOut = true;
                for (int h = g + 1; h < sentence.size(); h++) {
                    for (Clause clause : sentence.get(h).clauses) {
                        clause.leaveOut(0);
                        clause.handled = true;
                    }
                }
            }
            for (Segment segment : sentence) {
                for (int c = 0; c < segment.clauses.size(); c++) {
                    if (!segment.clauses.get(c).handled) {
                        cues(segment.clauses, c);
                    }
                }
            }
            Segment end = sentence.get(sentence.size() - 1);
            Clause closing = end.clauses.get(end.clauses.size() - 1);
            if (open == null && end.opensList && closing.scoped
                    && (end.clauses.size() == 1 || !CLAUSE_OPENERS.contains(closing.words.get(0)))
                    && (closing.has(BOOK_WORDS) || closing.has(AUTHORS) || onlyScopeBeforeNegation(closing.words)
                    && !announcesOnlyItems(closing.words))
                    && !(objectAfterNegation(closing.words) && !speakerBeforeNegation(closing.words))) {
                open = closing; // "Das Buch behandelt nicht:", "Do not include:", not "Folgende Schäden sind nicht abgedeckt:"
                open.group = Collections.singletonList(closing);
            }
            return open;
        }

        /**
         * Whether the book or its authors speak before the clause's first negation: "We will not cover the following
         * tools:", "Das Buch behandelt nicht die folgenden Fragen:" name a kind of topic after it, not a policy.
         */
        private static boolean speakerBeforeNegation(List<String> w) {
            for (int i = 0; i < w.size(); i++) {
                if (MISSION_NEGATIONS.contains(w.get(i))) {
                    if (!authorsSpeak(w, i)) {
                        return false;
                    }
                    String last = w.get(w.size() - 1);
                    boolean picks = "like".equals(last) || "wie".equals(last) || "including".equals(last)
                            || "as".equals(last); // "topics like:", "Sonderfälle wie:", "such as:"
                    boolean phrase = !"nicht".equals(w.get(i)) && !"not".equals(w.get(i)); // "keine Spezialgebiete"
                    int named = 0;
                    for (int j = i + 1; j < w.size(); j++) {
                        String word = w.get(j);
                        boolean pick = picks && (j == w.size() - 1 || "such".equals(word));
                        if (PHRASE_OPENERS.contains(word)) {
                            phrase = true; // "the following tools", "these technologies", "die folgenden Fragen"
                            continue;
                        }
                        if (pick) {
                            continue;
                        }
                        if (phrase && (NOUN_PHRASE_ENDS.contains(word) || LINK_WORDS.contains(word)
                                || PREPOSITIONS.contains(word) || CLAUSE_OPENERS.contains(word)
                                || word.length() > 4 && word.endsWith("ly"))) {
                            return false; // "keine Themen außer den folgenden", "the following in depth", "superficially"
                        }
                        if (!FILLER.contains(word) && !SCOPE_WORDS.contains(word) && !BE_WORDS.contains(word)
                                && !LINK_WORDS.contains(word) && !NEGATED.contains(word)
                                && !MISSION_NEGATIONS.contains(word)) {
                            if (!phrase && !picks) {
                                return false; // "Das Buch soll nicht stiefmütterlich behandeln:", "We will not cover lightly:"
                            }
                            named++;
                        }
                    }
                    return named <= 2;
                }
            }
            return false;
        }

        /** Whether a word that names something follows the clause's first negation: "Not covered by the policy:". */
        private static boolean objectAfterNegation(List<String> w) {
            for (int i = 0; i < w.size(); i++) {
                if (MISSION_NEGATIONS.contains(w.get(i))) {
                    List<String> rest = new ArrayList<String>();
                    for (String word : w.subList(i, w.size())) {
                        if (!LIST_PICKS.contains(word) && !CANCELLED.contains(word) && !MARKS.contains(word)
                                && !"bzw".equals(word) && !"beziehungsweise".equals(word)) { // "nicht behandelt bzw. ausgelassen:"
                            rest.add(word);
                        }
                    }
                    return objectAfter(rest, 0);
                }
            }
            return false;
        }

        /** Whether only filler, openers, be words, scope words or the authors stand before the clause's negation. */
        private static boolean onlyScopeBeforeNegation(List<String> w) {
            for (int i = 0; i < w.size(); i++) {
                if (MISSION_NEGATIONS.contains(w.get(i))) {
                    for (int j = 0; j < i; j++) {
                        String word = w.get(j);
                        if (!FILLER.contains(word) && !OPENERS.contains(word) && !BE_WORDS.contains(word)
                                && !SCOPE_WORDS.contains(word) && !AUTHORS.contains(word)) {
                            return false;
                        }
                    }
                    return true;
                }
            }
            return false;
        }

        /** The clauses of a segment that form an exclusion heading: the whole segment or its last clause. */
        private List<Clause> heading(Segment segment) {
            List<String> all = new ArrayList<String>();
            for (Clause clause : segment.clauses) {
                all.addAll(clause.words);
            }
            if (packageTwin(all)) {
                return Collections.emptyList(); // "Not included:" beside "Included:" lists what a price holds
            }
            if (marks(all) == Boolean.TRUE) {
                return segment.clauses;
            }
            int n = segment.clauses.size();
            Clause last = n == 0 ? null : segment.clauses.get(n - 1);
            if (last == null || marks(last.words) != Boolean.TRUE) {
                return Collections.emptyList();
            }
            if (n > 1 && RELATIVES.contains(last.words.get(0))) {
                return Collections.emptyList(); // "Schäden, die nicht abgedeckt sind:" describes the subject
            }
            if (last.has(COORDINATORS) || n >= 3 && segment.clauses.get(n - 2).listItem()
                    && segment.clauses.get(n - 3).listItem() && !(segment.opensList && namesTheBook(last.words))) {
                return Collections.emptyList(); // "Leistungen, Fristen, Ausschlüsse": the last item of a list
            }
            return Collections.singletonList(last);
        }

        /** "nicht im Buch", "not in this guide", "out of scope": the book's bounds, not a policy's "Umfang" or "scope". */
        private static boolean namesTheBook(List<String> words) {
            for (int i = 0; i < words.size(); i++) {
                if (BOOK_NOUNS.contains(words.get(i)) || "out".equals(words.get(i)) && "of".equals(at(words, i + 1))
                        && "scope".equals(at(words, i + 2))) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a negation stands before a package word the mission also uses as a heading without one. */
        private boolean packageTwin(List<String> words) {
            for (String word : words) {
                if (BOOK_WORDS.contains(word)) {
                    return false; // "Not included in the book:"
                }
            }
            for (int i = 1; i < words.size(); i++) {
                if (positiveHeadings.contains(words.get(i)) && NEGATIONS.contains(words.get(i - 1))) {
                    return true;
                }
            }
            return false;
        }

        /** Find what one clause leaves out and mark it, with the list items beside it. */
        private void cues(List<Clause> segment, int index) {
            Clause clause = segment.get(index);
            List<String> w = clause.words;
            lastClause = index + 1 >= segment.size();
            if (packageTwin(w)) {
                return;
            }
            // a relative clause after a subject describes it like a question: "Schäden, die nicht abgedeckt sind"
            boolean describes = index > 0 && RELATIVES.contains(w.get(0))
                    && marks(segment.get(index - 1).words) != null
                    && !refersToBook(segment.get(index - 1).words, w.get(0));
            boolean hedged = hedged(w) || principledFact(segment, index);
            int afterAt = -1;
            for (int i = 0; i < w.size(); i++) {
                String word = w.get(i);
                String next = at(w, i + 1);
                boolean asks = describes || asks(clause, i) || teaches(segment, index, i) || personBefore(w, i);
                boolean excluded = (PREDICATIVE.contains(word) || "excluded".equals(word)) && !asks && !hedged
                        && !negatedBefore(w, i) && !otherAgent(w, i) && !classifies(w, i - 1);
                if ("out".equals(word) && "of".equals(next) && "scope".equals(at(w, i + 2))
                        || ("beyond".equals(word) || "outside".equals(word)) && ("scope".equals(next)
                        || ("the".equals(next) || "this".equals(next)) && "scope".equals(at(w, i + 2)))
                        || ("außen".equals(word) || "aussen".equals(word)) && "vor".equals(next)
                        || excluded && PREDICATIVE.contains(word)
                        || excluded && "excluded".equals(word) && (next == null || "from".equals(next)
                        || BE_WORDS.contains(at(w, i - 1)) || BE_WORDS.contains(at(w, i - 2)))) {
                    scope(segment, index, i);
                    return;
                }
                if (PREPOSITIONS.contains(word) && !asks && !(("ohne".equals(word) || "without".equals(word))
                        && (MISSION_NEGATIONS.contains(at(w, i - 2)) || MISSION_NEGATIONS.contains(at(w, i - 1))))
                        && !(ACTIVE_SCOPE.contains(word) && (hedged || !bookSpeaksBefore(w, i)))
                        || "ausnahme".equals(word) && "mit".equals(at(w, i - 1))
                        || "abgesehen".equals(word) && "von".equals(next)
                        || "apart".equals(word) && "from".equals(next)) {
                    afterAt = afterAt < 0 ? i : afterAt; // "Most ESG funds exclude tobacco" is no such word
                    continue;
                }
                if (!MISSION_NEGATIONS.contains(word)) {
                    continue;
                }
                if (("nichts".equals(word) || "nothing".equals(word)) && !LINK_WORDS.contains(next)
                        && !"zum".equals(next) && !"zur".equals(next) && !"von".equals(next)
                        && !"vom".equals(next) && !"regarding".equals(next)
                        && !("aus".equals(next) && ARTICLES.contains(at(w, i + 2)) && nothingOn(w, i + 2)
                        && !keepingVerbAtEnd(w))) {
                    // not "Nichts aus dem Bereich X streichen / kürzen / zitieren": a verb ends the clause, X stays
                    // "Nichts aus dem Bereich X"; not "Nichts aus der Praxis ist so teuer", "Nichts aus Angst verschweigen"
                    continue; // "Nothing ruins a trip faster than", "Nichts ist teurer als": no topic left out
                }
                if (next != null && NOT_LEAVING_OUT.contains(next)
                        && !("zu".equals(next) && (ARTICLES.contains(at(w, i + 2))
                        || "nichts".equals(word) && nothingOn(w, i + 2)))) {
                    continue; // "nicht nur", "nicht zu technisch", "not only"
                }
                if (asks && !bookAfterAsk(w, i)) {
                    continue; // "was nicht abgedeckt ist", "This guide explains what is not covered": the subject
                }
                if (cancels(w, i) || classifies(w, i - 1)
                        || ("als".equals(at(w, i - 1)) || "as".equals(at(w, i - 1))) && next != null
                        && !SCOPE_WORDS.contains(next) && !NEGATED.contains(next) && !PREDICATIVE.contains(next)
                        && !"in".equals(next) && !"im".equals(next)) {
                    continue; // "der X nicht ausspart", "der X als nicht versichert behandelt": the book keeps X
                }
                if (scopeWordNear(w, i)) {
                    if (otherAgent(w, i)) {
                        continue; // "Floods are not covered by most policies": a fact about the policy
                    }
                    if (!hedged && !policyVerb(w, i) && !mannerBeforeScope(w, i, lastClause)) {
                        scope(segment, index, i);
                        return;
                    }
                }
                if (next != null && OWN.contains(next) && TREATMENT.contains(at(w, i + 2))
                        && !laterExcludes(segment, index, i + 3)) {
                    continue; // "Kein eigenes Kapitel zu X", "No separate chapter on X": X goes elsewhere in the book
                }
                if (next != null && (opens(w, i) && !imperative(w, i) || bookWordBefore(w, i) || wishes(w, i))
                        && !(namesTreatment(w, i) && (!opens(w, i) && continues(segment, index)
                        || pleads(w, i) && placedByReason(segment, index)))) {
                    // "Please no section on X, because chapter 3 already covers them": X stays in the book
                    afterAt = afterAt < 0 ? i : afterAt;
                }
            }
            if (afterAt >= 0 && MISSION_NEGATIONS.contains(w.get(afterAt)) && afterAt + 2 < w.size()
                    && !FILLER.contains(w.get(afterAt + 1)) && CONDITIONS.contains(w.get(afterAt + 2))) {
                leavesAnythingOut = true; // "Kein Schutz bei Vorerkrankungen": the case is the subject
                clause.out[afterAt] = true;
                clause.out[afterAt + 1] = true;
                clause.handled = true;
                clause.weak = true;
                return;
            }
            if (afterAt >= 0) {
                after(segment, index, afterAt);
            }
        }

        /**
         * Whether a German relative pronoun agrees with the book word that opens the clause before it: "Ein Ratgeber
         * für Mieter, der ...", "Ein Buch über Balkonkraftwerke, das ..."; not "Ein Ratgeber zur Hausratversicherung,
         * die ...".
         */
        private static boolean refersToBook(List<String> before, String pronoun) {
            for (int j = 0; j < before.size(); j++) {
                String word = before.get(j);
                if (BOOK_WORDS.contains(word)) {
                    for (int k = j + 1; k < before.size(); k++) {
                        if (ARTICLES.contains(before.get(k)) || SINGULAR.contains(before.get(k))
                                || agrees(before.get(k), pronoun)) {
                            return false; // "Ein Ratgeber zum Tarif, der ...", "für jeden Versicherten, der ..."
                        }
                    }
                    return "der".equals(pronoun) && (word.startsWith("ratgeber") || word.startsWith("leitfaden"))
                            || "das".equals(pronoun) && (word.startsWith("buch") || word.startsWith("werk"));
                }
                if (!ARTICLES.contains(word)) {
                    return false;
                }
            }
            return false;
        }

        /** Whether a determiner's noun may be what the pronoun refers to: "jeden Versicherten, der", not "jeden Einsteiger, das". */
        private static boolean agrees(String determiner, String pronoun) {
            if (!SINGULAR_DETERMINERS.contains(determiner)) {
                return false;
            }
            boolean dative = determiner.endsWith("em");
            boolean neuter = determiner.endsWith("es") && !"dieses".equals(determiner) || "dieses".equals(determiner);
            boolean masculine = determiner.endsWith("en") || "jeder".equals(determiner) || "dieser".equals(determiner);
            return "der".equals(pronoun) && (masculine || dative) || "das".equals(pronoun) && (neuter || dative);
        }

        /** Determiners of a singular noun that a relative pronoun may refer to: "für jeden Versicherten, der". */
        private static final Set<String> SINGULAR_DETERMINERS = new HashSet<String>(Arrays.asList(
                "jeden", "jedem", "jeder", "jedes", "jede", "keinen", "keinem", "keines", "meinen", "meinem",
                "deinen", "deinem", "seinen", "seinem", "ihren", "ihrem", "unseren", "unserem", "euren", "eurem",
                "diesen", "diesem", "dieses", "dieser", "jenen", "jenem", "welchen", "manchen", "solchen", "jenes",
                "welches", "manches", "solches", "keines"));

        /**
         * Whether "nichts zu" names topics from word {@code j} on: "Nichts zu Gewerbemiete oder Steuerrecht"; not a
         * degree before a link word, "Nichts zu Kompliziertes über X", "nichts zu lang zu X".
         */
        /**
         * Whether a word after "nichts zu" is an adjective used as a noun: "Scharfes", "Exotisches", "Kompliziertes";
         * not a borrowed plural or name like "Cookies", "Updates", "Websites", "Diabetes", "Kubernetes", "Services".
         */
        private static boolean degreeNoun(String word) {
            return word.length() > 4 && word.endsWith("es") && !word.endsWith("ies") && !word.endsWith("ates")
                    && !word.endsWith("ites") && !word.endsWith("etes") && !word.endsWith("ces");
        }

        private static boolean nothingOn(List<String> w, int j) {
            if (j >= w.size() || j == w.size() - 1 && degreeNoun(w.get(j))) {
                return false; // "Nichts zu Scharfes, X und Y": an adjective as a noun names a degree, no topic
            }
            for (int k = j; k < w.size(); k++) {
                if (LINK_WORDS.contains(w.get(k)) || PREPOSITIONS.contains(w.get(k)) || WISH_STOPS.contains(w.get(k))
                        || FINITE.contains(w.get(k))) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Whether a word of manner stands between "nicht" and the scope word after it: "der X nicht oberflächlich
         * behandelt", "nicht als Randthema behandelt", "nicht am Rande behandelt" negate how X is treated, not X;
         * not "nicht im Buch behandelt", "nicht weiter behandelt", "nicht explizit behandelt".
         */
        private static boolean mannerBeforeScope(List<String> w, int i, boolean additive) {
            if (!"nicht".equals(w.get(i))) {
                return false; // "kein Steuerrecht behandelt": the noun after "kein" is the topic
            }
            for (int j = i + 1; j <= Math.min(w.size() - 1, i + SCOPE_WINDOW); j++) {
                String word = w.get(j);
                if (SCOPE_WORDS.contains(word)) {
                    return false;
                }
                if (BOOK_WORDS.contains(word) || BOOK_SYNONYMS.contains(word) || GENRES.contains(word)
                        || BOOK_PARTS.contains(word) || DRAFT_WORDS.contains(word)
                        || word.startsWith("dies") || word.startsWith("vorliegend")
                        || "als".equals(word) && SCOPE_WORDS.contains(at(w, j + 1))) {
                    return false; // "nicht im Buch behandelt", "nicht in diesem Band", "nicht als Thema vorgesehen"
                }
                if (!FILLER.contains(word) && !ARTICLES.contains(word) && !LINK_WORDS.contains(word)
                        && !MISSION_NEGATIONS.contains(word) && !FURTHER.contains(word)
                        && !(additive && ADDITIVE.contains(word)) // "nicht auch noch behandelt."; not "..., das steht in Kapitel 2"
                        && !word.endsWith("gründen") && !word.endsWith("gruenden")) { // "nicht aus Platzgründen"
                    for (int k = j + 1; k <= Math.min(w.size() - 1, i + SCOPE_WINDOW); k++) {
                        if (SCOPE_WORDS.contains(w.get(k))) {
                            return true; // a scope word after the manner word
                        }
                    }
                    return false;
                }
            }
            return false;
        }

        /** The text of the book while it is written: "nicht im Manuskript enthalten", "nicht im Konzept". */
        private static final Set<String> DRAFT_WORDS = new HashSet<String>(Arrays.asList(
                "manuskript", "manuskripts", "konzept", "konzepts", "inhaltsverzeichnis", "text", "texts", "exposé",
                "expose", "entwurf", "entwurfs"));

        /**
         * Words of addition between "nicht" and the scope word: "Steuerrecht wird nicht auch noch behandelt." leaves out,
         * but only when no clause follows that may put X elsewhere ("..., die stehen schon in Kapitel 2").
         */
        private static final Set<String> ADDITIVE = new HashSet<String>(Arrays.asList(
                "auch", "noch", "ebenfalls", "zudem", "außerdem", "ausserdem"));

        /** Degree words between "nicht" and the scope word that still leave out: "nicht weiter behandelt". */
        private static final Set<String> FURTHER = new HashSet<String>(Arrays.asList(
                "weiter", "näher", "naeher", "genauer", "eigens", "extra", "gesondert", "ausführlich", "ausfuehrlich",
                "detail", "details", "tiefe", "vertieft", "zusätzlich", "zusaetzlich",
                // depth and detail like "näher": "nicht im Einzelnen / eingehend / detailliert behandelt"
                "einzelnen", "eingehend", "eingehender", "vertiefend", "vertiefender", "tiefer", "tiefergehend",
                "tiefgehend", "tiefgreifend", "detailliert", "detaillierter", "ausführlicher", "ausfuehrlicher",
                "genau", "erschöpfend", "erschoepfend", "intensiv", "weitergehend", "speziell", "spezifisch",
                "gezielt", "direkt", "wirklich", "eigentlich", "groß", "gross", "inhaltlich",
                // the speaker as an object: "nicht von mir behandelt"
                "mir", "mich",
                // the speaker: "nicht unser Thema", "nicht von uns behandelt"
                "uns", "unser", "unsere", "unseres", "mein", "meine", "meines"));

        /** Whether a hedge word stands in the clause: the exclusion is a fact about the subject. */
        private static boolean hedged(List<String> w) {
            for (int i = 0; i < w.size(); i++) {
                if (HEDGES.contains(w.get(i))
                        || "regel".equals(w.get(i)) && ("der".equals(at(w, i - 1)) || "aller".equals(at(w, i - 1)))
                        && "in".equals(at(w, i - 2))) {
                    return !bookIsSubject(w, i) && !fromTheBook(w) // "The book generally excludes", "from this book"
                            && !bookComplementAfter(w, i) // "grundsätzlich nicht Teil dieses Buchs", "not covered in this book"
                            && !(PRINCIPLED.contains(w.get(i)) && textSpeaks(w, i)); // "werden grundsätzlich nicht behandelt"
                }
            }
            return false;
        }

        /**
         * Whether a verb that only a text does stands beside the hedge at {@code i}, with no place in the world in
         * the clause: "Wir behandeln grundsätzlich nicht X", "X werden grundsätzlich nicht behandelt", "sind
         * grundsätzlich kein Thema" speak of the book; "Vorsatz ist grundsätzlich ausgeschlossen" and "werden im
         * Ausland grundsätzlich nicht behandelt" of a policy or a doctor.
         */
        private static boolean textSpeaks(List<String> w, int i) {
            for (int j = 0; j + 1 < w.size(); j++) {
                if (PLACES_BEFORE.contains(w.get(j)) && placeOutsideBook(w, j + 1)) {
                    return false; // "werden im Ausland grundsätzlich nicht behandelt": a doctor, not the book
                }
                if (("für".equals(w.get(j)) || "fuer".equals(w.get(j)) || "for".equals(w.get(j)))
                        && !bookAgentPhrase(w, j + 1)) {
                    return false; // "sind für Versicherer grundsätzlich kein Thema"; not "für dieses Buch"
                }
            }
            boolean writer = false; // "Wir behandeln grundsätzlich nicht", "werden im Ratgeber grundsätzlich nicht behandelt"
            for (int j = 0; j < w.size(); j++) {
                String word = w.get(j);
                if (("durch".equals(word) || "von".equals(word) || "vom".equals(word) || "by".equals(word))
                        && bookAgentPhrase(w, j + 1)) {
                    return true; // "werden durch diesen Ratgeber grundsätzlich nicht abgedeckt": the book leaves out
                }
                writer |= AUTHORS.contains(word) || BOOK_WORDS.contains(word) || DRAFT_WORDS.contains(word)
                        || TEXT_DEGREES.contains(word) || "uns".equals(word) && j > 0 && ("von".equals(w.get(j - 1))
                        || "durch".equals(w.get(j - 1)))
                        || PLACES_BEFORE.contains(word) && bookAgentPhrase(w, j + 1) && !"uns".equals(at(w, j + 1));
                // "von uns", not "bei uns" (a practice, a firm)
                // "nicht näher behandelt", "nicht im Manuskript", "nicht von uns behandelt", "in diesem Band"
            }
            for (int j = Math.max(0, i - SCOPE_WINDOW); j <= Math.min(w.size() - 1, i + SCOPE_WINDOW); j++) {
                if (TEXT_VERBS.contains(w.get(j)) && (writer || !TREATS.contains(w.get(j)))) {
                    return true; // "behandelt" alone may be a doctor's: "Vorerkrankungen werden grundsätzlich nicht behandelt"
                }
            }
            return false;
        }

        /** Degree words that only a text uses before its verb: "nicht näher behandelt", "nicht ausführlich". */
        private static final Set<String> TEXT_DEGREES = new HashSet<String>(Arrays.asList(
                "näher", "naeher", "ausführlich", "ausfuehrlich", "eingehend", "eingehender", "detailliert",
                "vertieft", "vertiefend", "einzelnen"));

        /**
         * Whether "grundsätzlich kein Thema" without the book or its authors states a fact of the world, as "kein Thema"
         * means "no issue": a time or a regret in the clause ("seit 2023 kein Thema mehr", "leider", "inzwischen") or a
         * condition or a relative clause after it ("..., solange man ehrlich antwortet", "..., wenn man richtig spült",
         * "..., über das Eltern sich schämen müssen"); not "sind grundsätzlich kein Thema, das wäre zu viel".
         */
        private static boolean principledFact(List<Clause> segment, int index) {
            List<String> w = segment.get(index).words;
            boolean principled = false;
            boolean thema = false;
            boolean time = false;
            for (String word : w) {
                if (AUTHORS.contains(word) || BOOK_WORDS.contains(word) || word.startsWith("dies")) {
                    return false; // "für dieses Buch grundsätzlich kein Thema"
                }
                principled |= PRINCIPLED.contains(word);
                thema |= "thema".equals(word) || "themen".equals(word);
                time |= WORLD_TIMES.contains(word);
            }
            if (!principled || !thema) {
                return false;
            }
            List<String> next = index + 1 < segment.size() ? segment.get(index + 1).words : null;
            boolean frame = false;
            boolean maker = false;
            if (next != null) {
                for (String word : next) {
                    frame |= BOOK_WORDS.contains(word) || "platz".equals(word) || word.startsWith("dies");
                    maker |= AUTHORS.contains(word) || SPEAKER_OBJECTS.contains(word) || MAKERS.contains(word);
                }
            }
            if (frame) {
                return false; // "..., dafür fehlt der Platz", "..., um das sich dieser Ratgeber kümmert"
            }
            if (time) {
                return true; // "seit 2023 kein Thema mehr", "leider ..., das wollen wir ändern"
            }
            return next != null && !maker && (FACT_CONDITIONS.contains(next.get(0))
                    || LINK_WORDS.contains(next.get(0)) && RELATIVES.contains(at(next, 1)));
            // not "..., über das wir schreiben", "..., wenn es nach mir geht", "..., solange der Verlag nichts sagt"
        }

        /** The speaker as an object: "wenn es nach mir geht", "für uns". */
        private static final Set<String> SPEAKER_OBJECTS = new HashSet<String>(Arrays.asList(
                "mir", "mich", "uns", "unser", "unsere", "unseren", "unserem", "unserer"));

        /** The people who make the book besides its authors: "solange der Verlag nichts anderes sagt". */
        private static final Set<String> MAKERS = new HashSet<String>(Arrays.asList(
                "verlag", "verlags", "lektorat", "lektor", "lektorin", "herausgeber", "herausgeberin"));

        /** Words of time or regret that make "kein Thema" a state of the world: "kein Thema mehr", "seit 2023", "leider". */
        private static final Set<String> WORLD_TIMES = new HashSet<String>(Arrays.asList(
                "mehr", "seit", "seitdem", "inzwischen", "mittlerweile", "längst", "laengst", "heute", "heutzutage",
                "leider", "glücklicherweise", "gluecklicherweise", "erfreulicherweise"));

        /** Words that open a condition on a fact: "..., solange man ehrlich antwortet", "..., wenn man früh abschließt". */
        private static final Set<String> FACT_CONDITIONS = new HashSet<String>(Arrays.asList(
                "solange", "sofern", "wenn", "falls", "sobald", "seit", "seitdem", "nachdem", "soweit", "insofern"));

        /** Text verbs that a doctor also uses: they speak of the book only beside the book or its authors. */
        private static final Set<String> TREATS = new HashSet<String>(Arrays.asList(
                "behandelt", "behandeln", "behandle"));

        /** Scope words that only a text uses, not a policy, a fund or a doctor ("treated", "Teil", "part" are shared). */
        private static final Set<String> TEXT_VERBS = new HashSet<String>(Arrays.asList(
                "behandelt", "behandeln", "behandle", "besprochen", "eingegangen", "thema", "themen"));

        /**
         * The hedge that authors also use for their own choice ("Steuerrecht wird grundsätzlich nicht behandelt"); the
         * others ("usually", "normalerweise", "standardmäßig") state a fact about the subject even beside a text verb.
         */
        private static final Set<String> PRINCIPLED = new HashSet<String>(Arrays.asList(
                "grundsätzlich", "grundsaetzlich"));

        /**
         * Whether the book stands after word {@code i} as the frame of the scope word: after a preposition ("im Buch",
         * "zum Buch", "in this book", "of this guide") or in the genitive ("Teil dieses Buchs"); not "and this guide
         * explains why".
         */
        private static boolean bookComplementAfter(List<String> w, int i) {
            for (int j = i + 1; j < w.size(); j++) {
                String word = w.get(j);
                if (COORDINATORS.contains(word) || "sondern".equals(word) || "aber".equals(word)
                        || "but".equals(word)) {
                    return false; // "meist nicht abgedeckt und im Buch ein wichtiges Thema": a second statement
                }
                if (!BOOK_NOUNS.contains(word)) {
                    if (!FILLER.contains(word) && !SCOPE_WORDS.contains(word) && !MISSION_NEGATIONS.contains(word)
                            && !BE_WORDS.contains(word) && !LINK_WORDS.contains(word) && !NEGATED.contains(word)
                            && !PREDICATIVE.contains(word) && !"excluded".equals(word)) {
                        return false; // "excluded from standard policies in this guide": the policies' frame
                    }
                    continue;
                }
                String after = at(w, j + 1); // the book closes the frame: not "this book's sample policy", "für das Buch zentral"
                if (after != null && !SCOPE_WORDS.contains(after) && !NEGATED.contains(after)
                        && !PREDICATIVE.contains(after) && !"excluded".equals(after)) {
                    return false;
                }
                if (word.endsWith("s") && !"buch".equals(word) && !word.equals("book")) {
                    return true; // "dieses Buchs", "des Ratgebers"
                }
                String prev = at(w, j - 1);
                String before = prev != null && (ARTICLES.contains(prev) || "this".equals(prev) || "the".equals(prev)
                        || "diesem".equals(prev) || "dieses".equals(prev) || "dieser".equals(prev)
                        || "our".equals(prev) || "unserem".equals(prev)) ? at(w, j - 2) : prev;
                if ("in".equals(before) || "im".equals(before) || "zum".equals(before) || "vom".equals(before)
                        || "aus".equals(before) || "of".equals(before) || "from".equals(before)
                        || "for".equals(before) || "für".equals(before) || "fuer".equals(before)
                        || "ins".equals(before) || "into".equals(before)) {
                    return true;
                }
            }
            return false;
        }

        /** Whether the book itself, not its authors, is the subject before word {@code i}: "The book generally". */
        private static boolean bookIsSubject(List<String> w, int i) {
            boolean book = false;
            for (int j = 0; j < i; j++) {
                String word = w.get(j);
                if (BOOK_NOUNS.contains(word)) {
                    book = true;
                } else if (!ARTICLES.contains(word) && !"the".equals(word) && !"this".equals(word)
                        && !"dieses".equals(word) && !"dieser".equals(word) && !OPENERS.contains(word)) {
                    return false;
                }
            }
            int next = i + 1;
            while (next < w.size() && (BE_WORDS.contains(w.get(next)) || "does".equals(w.get(next))
                    || "do".equals(w.get(next)) || "ist".equals(w.get(next)) || "sind".equals(w.get(next)))) {
                next++;
            }
            String verb = at(w, next); // "The book generally excludes", not "The guide typically shows"
            return book && verb != null && (MISSION_NEGATIONS.contains(verb) || SCOPE_WORDS.contains(verb)
                    || ACTIVE_SCOPE.contains(verb) || MARKS.contains(verb));
        }

        /** "excluded from this book", "aus dem Buch ausgeklammert": the book, not a scope or a frame. */
        private static boolean fromTheBook(List<String> w) {
            for (int i = 1; i < w.size(); i++) {
                if (BOOK_NOUNS.contains(w.get(i))) {
                    String prev = w.get(i - 1);
                    String before = ARTICLES.contains(prev) || "this".equals(prev) || "the".equals(prev)
                            || "diesem".equals(prev) ? at(w, i - 2) : prev;
                    if ("from".equals(before) || "aus".equals(before)) {
                        return true;
                    }
                }
            }
            return false;
        }

        /** "darf nicht ausgeschlossen werden", "cannot be excluded": a negation within reach before the word. */
        private static boolean negatedBefore(List<String> w, int i) {
            for (int j = Math.max(0, i - SCOPE_WINDOW); j < i; j++) {
                if (MISSION_NEGATIONS.contains(w.get(j))) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Whether the scope words near the negation at {@code i} are only verbs of holding with no one before them
         * who speaks for the book: "Die Police umfasst nicht Vorsatz" is about the policy, "Das Buch umfasst nicht
         * Steuerrecht" and "Es umfasst nicht" are about the book.
         */
        private static boolean policyVerb(List<String> w, int i) {
            int at = -1;
            for (int j = Math.max(0, i - SCOPE_WINDOW); j <= Math.min(w.size() - 1, i + SCOPE_WINDOW); j++) {
                if (j != i && SCOPE_WORDS.contains(w.get(j))) {
                    if (!ACTIVE_SCOPE.contains(w.get(j))) {
                        return false;
                    }
                    at = at < 0 ? j : at;
                }
            }
            return at >= 0 && !bookSpeaksBefore(w, Math.min(at, i));
        }

        /**
         * Whether the clause starts at word {@code i} (openers, negations, "does", "will") or the book or a speaker
         * for it stands before it.
         */
        private static boolean bookSpeaksBefore(List<String> w, int i) {
            boolean start = true;
            for (int j = 0; j < i; j++) {
                String word = w.get(j);
                if (BOOK_WORDS.contains(word) || SPEAKERS.contains(word)) {
                    return true;
                }
                start &= OPENERS.contains(word) || MISSION_NEGATIONS.contains(word) || "does".equals(word)
                        || "will".equals(word) || "bitte".equals(word);
            }
            if (start) {
                return true;
            }
            boolean part = false; // "The research should not include", "Die Recherche umfasst nicht"
            for (int j = 0; j < i; j++) {
                String word = w.get(j);
                if (BOOK_PARTS.contains(word)) {
                    part = true;
                } else if (!FILLER.contains(word) && !OPENERS.contains(word) && !BE_WORDS.contains(word)
                        && !MISSION_NEGATIONS.contains(word)) {
                    return false;
                }
            }
            return part;
        }

        /**
         * Whether "do" or "please" stands before word {@code i}: "Don't explain flood clauses in legal terms" and
         * "Don't be too formal" ask for a style; only a scope word ("Do not include") makes such a clause leave out.
         */
        private boolean imperative(List<String> w, int i) {
            boolean please = false;
            for (int j = 0; j < i; j++) {
                if ("do".equals(w.get(j))) {
                    return true;
                }
                please |= "please".equals(w.get(j)) || "bitte".equals(w.get(j));
            }
            if (please) { // "Please no Kubernetes", "Bitte keine Steuertipps"; not "Bitte keine Details zu Vorsatz"
                boolean treatment = false;
                for (int j = i + 1; j < w.size(); j++) {
                    if (treatment && mannerAfterTreatment(w.get(j))) {
                        return true; // "Bitte keine Kapitel zu X ohne Beispiele": a manner
                    }
                    if ("because".equals(w.get(j)) && !"of".equals(at(w, j + 1))) {
                        return placingReason(w.subList(j, w.size())); // "Please no crypto because it is too risky"
                    }
                    if (treatment && COORDINATORS.contains(w.get(j - 1))
                            && (LINK_WORDS.contains(w.get(j)) || MANNER_LINKS.contains(w.get(j)))) {
                        continue; // "Bitte keine Kapitel zum X oder zum Y": the second topic of the same chapters
                    }
                    if ((LINK_WORDS.contains(w.get(j)) || MANNER_LINKS.contains(w.get(j))) && !bookPlace(w, j)
                            || "when".equals(w.get(j)) || "while".equals(w.get(j)) || "wenn".equals(w.get(j))
                            || j > i + 1 && ("der".equals(w.get(j)) || "des".equals(w.get(j)))
                            && !COORDINATORS.contains(w.get(j - 1)) && !LINK_WORDS.contains(w.get(j - 1))
                            && !MANNER_LINKS.contains(w.get(j - 1)) && !WISH_STOPS.contains(w.get(j - 1))) { // "Auflistung der X"
                        if (!treatment && treatmentAfter(w, i, j - 1)) {
                            treatment = true; // "Bitte kein Kapitel über X": a part of the book names its topic
                            continue;
                        }
                        return true;
                    }
                }
            }
            return false;
        }

        /**
         * Words after "Bitte keine X" or "Please no X" that tie X to a topic or a place like a link word: "Bitte keine
         * Aufzählung von Wartezeiten", "kein Juristendeutsch im Kapitel Hochwasser", "Please no jargon in the flood
         * chapter", "no legalese when explaining X" ask for a manner; a place in the book ("in diesem Buch") does not.
         */
        private static final Set<String> MANNER_LINKS = new HashSet<String>(Arrays.asList(
                "in", "im", "von", "vom", "of", "zum", "zur", "beim", "ins", "within", "regarding",
                "concerning", "around", "wegen", "due", "because"));

        /**
         * Whether a clause after {@code index} leaves something out: "Kein eigenes Kapitel zu X, beides gehört nicht
         * ins Buch", "No separate chapter on X, that would be another book" leave X out after all.
         */
        private static boolean laterExcludes(List<Clause> segment, int index, int from) {
            for (int k = index; k < segment.size(); k++) {
                List<String> words = segment.get(k).words;
                boolean negated = false;
                boolean scoped = false;
                String prev = null;
                String prev2 = null;
                List<String> part = k == index ? words.subList(Math.min(from, words.size()), words.size()) : words;
                for (int p = 0; p < part.size(); p++) {
                    String word = part.get(p);
                    boolean otherPart = LATER_OUT.contains(word) && sectionWord(at(part, p + 1));
                    if (PREDICATIVE.contains(word) || LATER_OUT.contains(word) && !otherPart) {
                        return true; // not "da beides in den anderen Kapiteln vorkommt", "in other chapters"
                    }
                    if (FRAME_WORDS.contains(word) && "den".equals(prev) && !"in".equals(prev2)
                            || ("weit".equals(word) || "far".equals(word)) && ("zu".equals(prev) || "too".equals(prev))
                            && !MISSION_NEGATIONS.contains(prev2)) {
                        return true; // "das sprengt den Rahmen", "das würde zu weit führen", "that would go too far";
                        // not "im Rahmen von Kapitel 5", "passt in den Rahmen", "nicht zu weit weg"
                    }
                    prev2 = prev;
                    prev = word;
                    negated |= MISSION_NEGATIONS.contains(word);
                    scoped |= SCOPE_WORDS.contains(word) || NEGATED.contains(word) || BOOK_WORDS.contains(word)
                            || otherPart; // "auch nicht in anderen Kapiteln"
                }
                if (negated && scoped) {
                    return true; // "beides gehört nicht ins Buch", "they are not covered at all"; not "das ist nicht nötig"
                }
            }
            return false;
        }

        /** A part of the book in any case form: "Kapitel", "Kapiteln", "chapters", "Abschnitte", "sections". */
        private static boolean sectionWord(String word) {
            return word != null && (word.startsWith("kapitel") || word.startsWith("chapter")
                    || word.startsWith("abschnitt") || word.startsWith("section"));
        }

        /** The book's frame in a reason after "kein eigenes Kapitel zu X": "das sprengt den Rahmen". */
        private static final Set<String> FRAME_WORDS = new HashSet<String>(Arrays.asList(
                "rahmen", "rahmens"));

        /** Words after "no separate chapter on X" that send X out of the book: "another book", "out of scope". */
        private static final Set<String> LATER_OUT = new HashSet<String>(Arrays.asList(
                "excluded", "anderes", "anderen", "andere", "anderer", "another", "other", "scope", "außen", "aussen",
                "beyond", "outside", "außerhalb", "ausserhalb"));

        /** Words of a part of its own: "kein eigenes Kapitel", "no separate chapter" put X elsewhere in the book. */
        private static final Set<String> OWN = new HashSet<String>(Arrays.asList(
                "eigenes", "eigenen", "eigene", "eigener", "separates", "separaten", "separate", "gesondertes",
                "gesonderten", "gesonderte", "extra", "standalone", "dedicated", "own", "distinct", "eigenständiges",
                "eigenständigen", "eigenstaendiges", "eigenstaendigen"));

        /** Words after "no discussion of X" that make it a manner or a purpose: "that", "ohne", "too", "to scare". */
        private static boolean mannerAfterTreatment(String word) {
            return RELATIVES.contains(word) || PREPOSITIONS.contains(word) || NOT_LEAVING_OUT.contains(word)
                    || "to".equals(word);
        }

        /** Whether the negation at {@code i} names the book's treatment of a topic: "kein Kapitel über", "no discussion of". */
        private static boolean namesTreatment(List<String> w, int i) {
            for (int t = i + 1; t < w.size(); t++) {
                if (treatmentAfter(w, i, t)) {
                    return true;
                }
            }
            return false;
        }

        /** "Ich möchte keine X", "We do not need X": the authors' wish with a direct object, not "details about X". */
        private boolean wishes(List<String> w, int i) {
            if (i < 2 || !AUTHORS.contains(w.get(0))) {
                return false;
            }
            for (int j = 1; j < i; j++) {
                if (!WISH_VERBS.contains(w.get(j)) && !OPENERS.contains(w.get(j))) {
                    return false;
                }
            }
            boolean treatment = false;
            for (int j = i + 1; j < w.size(); j++) {
                if (treatment && mannerAfterTreatment(w.get(j))) {
                    return false; // "a discussion of X that is too technical", "any mention of X to scare readers"
                }
                if ((LINK_WORDS.contains(w.get(j)) || WISH_STOPS.contains(w.get(j)))
                        && !bookNext(w, j, WISH_STOPS.contains(w.get(j)))) { // "auf dem Notebook": not the book's name
                    if (treatmentAfter(w, i, j - 1)) { // "no discussion of X", "kein Kapitel über X"
                        treatment = true;
                        continue;
                    }
                    return false; // "keine Überraschungen wegen X", "no tobacco in my portfolio"
                }
                if ("to".equals(w.get(j)) && j > i + 1 && !WISH_VERBS.contains(w.get(j - 1))
                        && !scopeAfter(w, j) && neglectAfter(w, j)) {
                    return false; // "I don't want X to get short shrift": how X is treated, not X left out
                }
            }
            return true;
        }

        /** Words of an infinitive that wishes X good treatment, not absence: "to get short shrift", "to be overlooked". */
        private static final Set<String> NEGLECT = new HashSet<String>(Arrays.asList(
                "shrift", "overlooked", "ignored", "neglected", "forgotten", "missed", "underestimated", "underrated",
                "cracks", "afterthought", "surprise", "surprises", "sidelined", "glossed", "shortchanged", "slip",
                "slips", "brushed", "downplayed", "skipped", "omitted", "short"));

        private static boolean neglectAfter(List<String> w, int j) {
            for (int k = j + 1; k < Math.min(w.size(), j + 5); k++) {
                if (NEGLECT.contains(w.get(k)) || CANCELLED.contains(w.get(k))) {
                    return true;
                }
            }
            return false;
        }

        /** "X to be part of it", "X to be covered": a scope word after "to" keeps the wish about the book. */
        private static boolean scopeAfter(List<String> w, int j) {
            for (int k = j + 1; k < w.size(); k++) {
                if (SCOPE_WORDS.contains(w.get(k)) || NEGATED.contains(w.get(k)) || BOOK_WORDS.contains(w.get(k))) {
                    return true;
                }
            }
            return false;
        }

        /**
         * Whether word {@code t} names the book's treatment of a topic and only a wish verb or an indefinite word
         * stands between it and the negation at {@code i}: "kein Kapitel über", "don't want any discussion of"; not
         * "don't want the chapter on X to be too long".
         */
        private static boolean treatmentAfter(List<String> w, int i, int t) {
            if (t <= i || !TREATMENT.contains(w.get(t))) {
                return false;
            }
            for (int k = i + 1; k < t; k++) {
                String word = w.get(k);
                if (!WISH_VERBS.contains(word) && !"a".equals(word) && !"an".equals(word) && !"any".equals(word)
                        && !"ein".equals(word) && !"eine".equals(word) && !"einen".equals(word)) {
                    return false; // "no separate chapter on X", "kein eigenes Kapitel": X goes elsewhere in the book
                }
            }
            return true;
        }

        /** Whether the clause after {@code index} goes on about it: "..., die nur Klauseln auflisten", "..., because". */
        private static boolean continues(List<Clause> segment, int index) {
            if (index + 1 >= segment.size()) {
                return false;
            }
            String first = segment.get(index + 1).words.get(0);
            if (CAUSES.contains(first)) { // "..., because chapter 3 already covers them" puts X elsewhere in the book
                return placedByReason(segment, index);
            } // "..., weil das den Rahmen sprengt", "..., since it is too speculative": a reason, X stays left out
            return RELATIVES.contains(first) || CLAUSE_OPENERS.contains(first);
        }

        /**
         * Whether word {@code j} places the words before it in the book: "in my book", "in meinem Ratgeber", "in der
         * Recherche" or "in the chapters" at the clause's end; not "in den Kapiteln Riester und Rürup".
         */
        private boolean bookPlace(List<String> w, int j) {
            boolean inside = WISH_STOPS.contains(w.get(j)) || "ins".equals(w.get(j)) || "into".equals(w.get(j));
            // a book's own -buch/-book name only after "in"/"im"/"ins" ("ins Kochbuch"), not "auf dem Notebook"
            int k = j + 1;
            while (k < w.size() && (ARTICLES.contains(w.get(k)) || POSSESSIVES.contains(w.get(k)))) {
                k++;
            }
            if (k < w.size() && ownerOfPart(w, k)) {
                return false; // "für den Ratgeber-Einstieg", "for the guide's intro chapter": a part, X comes later in the book
            }
            if (bookNext(w, j, inside)) {
                return true;
            }
            if (k >= w.size()) {
                return false;
            }
            String word = w.get(k);
            return BOOK_WORDS.contains(word) || inside && bookNames.contains(word)
                    || k == w.size() - 1 && (BOOK_SYNONYMS.contains(word) || BOOK_PARTS.contains(word)
                    || GENRES.contains(word) || lastClause && textItem(word));
            // "Bitte kein Fisch in den Rezepten", "in the examples"; not "in den Beispielen, das kommt in Kapitel 9"
        }

        /** Items that make up a book's text at a clause's end: "in den Kapiteln", "in den Rezepten", "in the examples". */
        private static boolean textItem(String word) {
            return TREATMENT.contains(word) || BOOK_PARTS.contains(word) || word.startsWith("kapitel")
                    || word.startsWith("abschnitt") || word.endsWith("beispiel") || word.endsWith("beispiele")
                    || word.endsWith("beispielen") || word.endsWith("example") || word.endsWith("examples")
                    || word.startsWith("checklist") || word.endsWith("rezept") || word.endsWith("rezepten")
                    || word.endsWith("rezepte") || "recipe".equals(word) || "recipes".equals(word);
        }

        /**
         * Whether the word at {@code k} only owns or modifies a part of the book after it: "Ratgeber-Einstieg", "the
         * guide's intro chapter" ({@link #words} spells the possessive "s" as "is"), "this primer's example plan".
         */
        private static boolean ownerOfPart(List<String> w, int k) {
            String next = at(w, k + 1);
            if (next == null) {
                return false;
            }
            if ("is".equals(next)) {
                next = at(w, k + 2); // "the guide's intro", not "the guide is not", "the book's chapters"
            }
            return next != null && PART_NOUNS.contains(next);
        }

        /**
         * One place in a book's text after its name: "Ratgeber-Einstieg", "the guide's intro", "the book's opening
         * chapter", "the guide's first pages", "this primer's example plan"; not the whole text: "the guide's chapters",
         * "the book's recipes", "the book's examples", "the book's content".
         */
        private static final Set<String> PART_NOUNS = new HashSet<String>(Arrays.asList(
                "einstieg", "einleitung", "intro", "introduction", "vorwort", "foreword", "preface", "prologue",
                "prolog", "anfang", "beginning", "start", "opening", "first", "erste", "ersten", "erstes", "schluss",
                "ende", "end", "fazit", "conclusion", "nachwort", "afterword", "epilog", "epilogue", "anhang",
                "appendix", "glossar", "glossary", "beispiel", "example", "last", "final", "letzte", "letzten"));

        /** Words before the book that name its authors or point at it: "in my book", "in unserem Ratgeber". */
        private static final Set<String> POSSESSIVES = new HashSet<String>(Arrays.asList(
                "my", "our", "the", "this", "mein", "meinem", "meinen", "meiner", "meine", "unser", "unserem",
                "unseren", "unserer", "unsere", "diesem", "dieses", "diesen", "dieser", "diese"));

        /**
         * Whether the clause after {@code index} gives a reason that puts X elsewhere in the book: "..., because
         * chapter 3 already covers them", "..., as it is explained under water damage", "da das im Anhang steht".
         */
        private static boolean placedByReason(List<Clause> segment, int index) {
            if (index + 1 >= segment.size() || !CAUSES.contains(segment.get(index + 1).words.get(0))) {
                return false;
            }
            Clause reason = segment.get(index + 1); // "da das im Anhang steht"; "weil die sich durch das ganze Buch ziehen"
            return placingReason(reason.words) || !reason.has(MISSION_NEGATIONS) && placeInBook(reason.words);
        }

        /**
         * Whether the words of a reason, from its opener on, put X elsewhere in this book: "da das im Anhang steht",
         * "because chapter 3 already covers them"; not "da das in einen eigenen Band gehört", "because it is beyond
         * the scope", "da das Thema zu groß ist", "as discussed", "so we have room to cover bonds".
         */
        private static boolean placingReason(List<String> r) {
            if (r.size() < 2) {
                return false;
            }
            boolean part = false;
            boolean back = false;
            boolean filed = false;
            boolean already = false;
            for (String word : r) {
                part |= section(word) || BOOK_PLACES.contains(word);
                back |= PRONOUNS.contains(word);
                filed |= FILED_UNDER.contains(word);
                already |= ALREADY.contains(word);
            }
            for (int k = 0; k < r.size(); k++) {
                String word = r.get(k);
                if (MISSION_NEGATIONS.contains(word) || PREDICATIVE.contains(word)
                        || (OUTSIDE.contains(word) || LATER_OUT.contains(word)) && !section(at(r, k + 1))
                        || word.endsWith("band") && !part || "sequel".equals(word)) {
                    return false; // "in einen eigenen Band", "in another book"; not "in den anderen Kapiteln",
                }                 // "im Kapitel zum Mieterverband"
            }
            if ((EXPLAINED.contains(r.get(1)) || SCOPE_WORDS.contains(r.get(1))) && !part && !filed
                    || PURPOSES.contains(r.get(0)) && !back) {
                return false; // "..., as discussed"; "..., so we have room to cover bonds"; not "as covered under risks"
            }
            boolean place = part || already; // "da das ohnehin überall vorkommt"; not "da das selten vorkommt"
            for (String word : r) {
                place |= PLACE_WORDS.contains(word);
            }
            for (String word : r) {
                if (SCOPE_WORDS.contains(word) && !SCOPE_NOUNS.contains(word) || ACTIVE_SCOPE.contains(word)
                        || EXPLAINED.contains(word) && !GENERIC_VERBS.contains(word)
                        || (PLACING.contains(word) || GENERIC_VERBS.contains(word)) && place) {
                    return true; // "da das selten vorkommt", "as both rarely come up" place nothing
                }
            }
            return part; // "da das Thema zu groß ist": a noun of scope places nothing
        }

        /** Prepositions that file X under another topic of the book: "as covered under risks". */
        private static final Set<String> FILED_UNDER = new HashSet<String>(Arrays.asList(
                "under", "unter", "bei", "beim", "within", "innerhalb"));

        /** Words that say X comes up in the book anyway: "da das ohnehin überall vorkommt", "it comes up anyway". */
        private static final Set<String> ALREADY = new HashSet<String>(Arrays.asList(
                "überall", "ueberall", "everywhere", "throughout", "ohnehin", "sowieso", "anyway", "anyhow",
                "schon", "bereits", "already", "mehrfach", "repeatedly"));

        /** Verbs of a reason that place X only beside a place: "kommt im Anhang vor", "falls under water damage". */
        private static final Set<String> GENERIC_VERBS = new HashSet<String>(Arrays.asList(
                "appears", "appear", "comes", "come", "vorkommt", "vorkommen", "steht", "stehen", "auftaucht",
                "auftauchen", "handled", "handle", "handles", "dealt", "deals"));

        /** Prepositions that name a place for X: "im Kapitel", "unter Leistungen", "under water damage". */
        private static final Set<String> PLACE_WORDS = new HashSet<String>(Arrays.asList(
                "in", "im", "ins", "unter", "under", "bei", "beim", "zu", "zum", "zur", "to", "within", "into"));

        /** A part of the book in any case form: "Kapitel", "Kapiteln", "chapters", "Abschnitt", "section". */
        private static boolean section(String word) {
            return word != null && (word.startsWith("kapitel") || word.startsWith("abschnitt")
                    || word.startsWith("chapter") || word.startsWith("section") || "teil".equals(word)
                    || "teile".equals(word) || "teilen".equals(word) || "part".equals(word) || "parts".equals(word));
        }

        /** Openers of a purpose or a consequence: they place X only when they point back at it. */
        private static final Set<String> PURPOSES = new HashSet<String>(Arrays.asList(
                "damit", "um", "so", "dann", "then"));

        /** Pronouns that point back at what the clause before names: "so the guide explains how to drop those". */
        private static final Set<String> PRONOUNS = new HashSet<String>(Arrays.asList(
                "it", "them", "they", "those", "these", "es", "sie", "ihn", "ihnen", "dies", "dazu", "darauf",
                "darüber", "darueber", "davon"));

        /** Places in the book besides its parts: "im Anhang", "in the appendix". */
        private static final Set<String> BOOK_PLACES = new HashSet<String>(Arrays.asList(
                "anhang", "appendix", "einleitung", "glossar", "glossary", "introduction"));

        /** Scope words that are nouns: "das Thema ist zu groß" places nothing. */
        private static final Set<String> SCOPE_NOUNS = new HashSet<String>(Arrays.asList(
                "thema", "themen", "gegenstand", "scope"));


        /**
         * Whether a reason names a place inside the book: "weil die sich durch das ganze Buch ziehen", "because they
         * come up throughout the book", "in allen Kapiteln", "in den Fallbeispielen", "into every example",
         * "überall"; not "ein eigenes Buch", "a book of its own", "weil das Buch vegetarisch ist".
         */
        private static boolean placeInBook(List<String> w) {
            boolean refers = false;
            boolean um = false;
            boolean geht = false;
            boolean present = false;
            for (int k = 0; k < w.size(); k++) {
                String word = w.get(k);
                String next = at(w, k + 1);
                if (OUTSIDE.contains(word) || "too".equals(word) && next != null
                        || "zu".equals(word) && next != null && !ARTICLES.contains(next) && !ALL_OF.contains(next)
                        && !POSSESSIVES.contains(next) || WOULD.contains(word) || FOCUS.contains(word)
                        || "out".equals(word) && "of".equals(next)) {
                    return false; // "ein eigenes Buch", "im Buch zu weit führt", "würde den Rahmen sprengen", "out of place"
                }
                refers |= REASON_REFERENCES.contains(word);
                present |= PRESENT.contains(word);
                um |= "um".equals(word);
                geht |= "geht".equals(word) || "gehen".equals(word);
            }
            if (um && geht) {
                return false; // "da es in diesem Buch um Privatmieter geht"
            }
            for (int k = 0; k < w.size(); k++) {
                String word = w.get(k);
                if (EVERYWHERE.contains(word) && refers && (k == w.size() - 1 || present)) {
                    return true; // "because they show up throughout", "da die überall mit drin sind"; not "weil die Regeln überall anders sind"
                }
                boolean item = bookItem(word);
                if (!BOOK_WORDS.contains(word) && !item) {
                    continue;
                }
                for (int j = k - 1; j >= Math.max(0, k - 4); j--) {
                    String before = w.get(j);
                    if (ALL_OF.contains(before) && !item) {
                        break; // "in jedem Ratgeber", "in every guide": other books
                    }
                    if (item && ALL_OF.contains(before) && IN_PLACES.contains(at(w, j - 1))) {
                        return true; // "bei jedem Rezept", "in allen Kapiteln", "in every example": spread over the book
                    }
                    if (refers && (IN_PLACES.contains(before) || ALL_OF.contains(before))) {
                        return true; // "die sich durch das ganze Buch ziehen", "they are part of every case study"
                    }
                    if (!ARTICLES.contains(before) && !POSSESSIVES.contains(before) && !WHOLE.contains(before)) {
                        break;
                    }
                }
            }
            return false;
        }

        /** Words of a reason that point back at the things without a chapter: "weil die sich durch das Buch ziehen". */
        private static final Set<String> REASON_REFERENCES = new HashSet<String>(Arrays.asList(
                "die", "sie", "das", "diese", "dieses", "dies", "beide", "beides", "es", "ihnen", "darauf", "dazu",
                "darüber", "darueber", "davon", "daran", "darin", "drin", "they", "them", "it", "both", "these",
                "those", "that"));

        /** Words that say a thing is there: "da die überall mit drin sind", "weil das überall dabei ist". */
        private static final Set<String> PRESENT = new HashSet<String>(Arrays.asList(
                "drin", "mitdrin", "dabei", "vorhanden", "präsent", "praesent", "present", "included"));

        /** Words of a reason that only says what would happen: "weil das im Buch den Rahmen sprengen würde". */
        private static final Set<String> WOULD = new HashSet<String>(Arrays.asList(
                "würde", "würden", "wuerde", "wuerden", "wäre", "wären", "waere", "waeren", "könnte", "koennte",
                "would", "could", "might"));

        /** Words of a reason that says what the book is about instead: "weil wir uns im Buch auf Mieter konzentrieren". */
        private static final Set<String> FOCUS = new HashSet<String>(Arrays.asList(
                "konzentrieren", "konzentriert", "konzentriere", "beschränken", "beschränkt", "beschraenken",
                "beschraenkt", "fokussieren", "fokussiert", "focus", "focuses", "focused", "focusing", "concentrate",
                "concentrates", "stick", "sticks", "limit", "limited"));

        /** Items of a book's text: "Kapiteln", "Rechenbeispielen", "examples", "Checklisten", "recipes". */
        private static boolean bookItem(String word) {
            return TREATMENT.contains(word) || BOOK_PARTS.contains(word) || word.startsWith("kapitel")
                    || word.startsWith("abschnitt") || word.endsWith("beispiel") || word.endsWith("beispiele")
                    || word.endsWith("beispielen") || word.endsWith("example") || word.endsWith("examples")
                    || word.startsWith("checklist") || word.endsWith("rezept") || word.endsWith("rezepten")
                    || word.endsWith("rezepte") || "recipe".equals(word) || "recipes".equals(word)
                    || word.length() > 6 && word.endsWith("teil") && !NOT_PARTS.contains(word); // "im Praxisteil"
        }

        /** Words ending in "-teil" that name no part of a book: "im Urteil", "im Gegenteil", "im Vorteil". */
        private static final Set<String> NOT_PARTS = new HashSet<String>(Arrays.asList(
                "urteil", "gegenteil", "vorteil", "nachteil", "elternteil", "erbteil", "ersatzteil", "stadtteil",
                "ortsteil", "landesteil", "erdteil", "vorurteil"));

        /** Prepositions of a place inside the text: "durch das Buch", "throughout the book", "in den Beispielen". */
        private static final Set<String> IN_PLACES = new HashSet<String>(Arrays.asList(
                "in", "im", "ins", "into", "within", "inside", "throughout", "through", "durch", "across", "bei",
                "beim"));

        /** Words that spread a thing over all items of the text: "in jedem Kapitel", "every example". */
        private static final Set<String> ALL_OF = new HashSet<String>(Arrays.asList(
                "jedem", "jeder", "jedes", "allen", "alle", "every", "each", "all"));

        private static final Set<String> WHOLE = new HashSet<String>(Arrays.asList(
                "ganze", "ganzen", "gesamte", "gesamten", "whole", "entire", "claim", "case", "einzelnen",
                "einzelne"));

        /** Adverbs that spread a thing over the whole text: "überall", "everywhere", "throughout". */
        private static final Set<String> EVERYWHERE = new HashSet<String>(Arrays.asList(
                "überall", "ueberall", "everywhere", "throughout", "durchgehend", "durchweg", "durchgängig",
                "durchgaengig"));

        /** Whether "bitte" or "please" stands before word {@code i}: "Bitte kein Kapitel über X". */
        private static boolean pleads(List<String> w, int i) {
            for (int j = 0; j < i; j++) {
                if ("bitte".equals(w.get(j)) || "please".equals(w.get(j))) {
                    return true;
                }
            }
            return false;
        }

        /** Words of a reason that shows X elsewhere in the book: "since it is explained under", "da das im Anhang steht". */
        private static final Set<String> EXPLAINED = new HashSet<String>(Arrays.asList(
                "explained", "explain", "explains", "handled", "handle", "handles", "dealt", "deals", "appears",
                "appear", "mentioned", "comes", "come", "erklärt", "erklaert", "erklären", "erklaeren", "erläutert",
                "erlaeutert", "erläutern", "erlaeutern", "besprochen", "besprechen", "vorkommt", "vorkommen", "steht",
                "stehen", "auftaucht", "auftauchen", "mitbehandelt", "erwähnt", "erwaehnt", "angesprochen",
                "aufgegriffen", "anhang", "appendix", "einleitung", "glossar", "glossary"));

        /** Words that open a reason or a purpose after "no chapter on X". */
        private static final Set<String> CAUSES = new HashSet<String>(Arrays.asList(
                "weil", "da", "denn", "damit", "um", "so", "dann", "because", "since", "as", "then"));

        /** Whether the book or "it" follows word {@code j}, an article between: "in it", "im Buch", "in the book". */
        private boolean bookNext(List<String> w, int j, boolean inside) {
            String next = at(w, j + 1);
            int n = j + 1;
            boolean within = INSIDE.contains(w.get(j)); // "in"/"im"/"ins"/"into", not "from", "of", "vom"
            boolean owned = false;
            if (next != null && (ARTICLES.contains(next) || "the".equals(next) || "this".equals(next)
                    || "diesem".equals(next) || "dieses".equals(next))) {
                next = at(w, ++n);
            } else if (within && next != null && POSSESSIVES.contains(next)) {
                next = at(w, ++n); // "in unserem Ratgeber", "in our cookbook"
                owned = true;
            }
            if (next != null && (BOOK_WORDS.contains(next) || "it".equals(next) || "es".equals(next)
                    || "ihm".equals(next) || "here".equals(next) || "hier".equals(next)
                    || inside && bookNames.contains(next) && (!owned || phraseEnds(w, n + 1)))) {
                return true; // not "in my notebook portfolio"
            }
            // "im gedruckten Ratgeber", "im Facebook-Ratgeber", "in the Docker book": inside the book, up to two
            // modifiers before the noun the mission's opening calls the book by; not "in the land register book" of
            // "A guide for buyers", "from the old guide", "in einem anderen Ratgeber"
            for (int m = n + 1; within && next != null && m <= Math.min(n + 2, w.size() - 1); m++) {
                String before = w.get(m - 1);
                if (LINK_WORDS.contains(before) || MANNER_LINKS.contains(before) || COORDINATORS.contains(before)
                        || MISSION_NEGATIONS.contains(before) || WISH_STOPS.contains(before)
                        || OUTSIDE.contains(before)) {
                    break;
                }
                if ((ownNouns.contains(w.get(m)) || inside && bookNames.contains(w.get(m))) && phraseEnds(w, m + 1)) {
                    return true;
                }
            }
            return false;
            // "in here", "in this cookbook" and "im Kochbuch" when the mission calls the book so, not "im Grundbuch";
            // a name only after "in"/"im": "on Facebook", "auf dem Notebook" speak of the subject, as old read them
        }

        /** Words that put a thing inside a book: "in", "im", "ins", "into", "within". */
        private static final Set<String> INSIDE = new HashSet<String>(Arrays.asList(
                "in", "im", "ins", "into", "within", "inside", "innerhalb"));

        /** Whether a noun phrase ends before word {@code m}: the clause ends or a link word follows. */
        private static boolean phraseEnds(List<String> w, int m) {
            String after = at(w, m);
            return after == null || LINK_WORDS.contains(after) || MANNER_LINKS.contains(after)
                    || COORDINATORS.contains(after);
        }

        /** A scope statement at word {@code i}: its clause, and the list items before it or after it. */
        private void scope(List<Clause> segment, int index, int i) {
            statesScope = true;
            leavesAnythingOut = true;
            Clause clause = segment.get(index);
            clause.leaveOut(0);
            clause.handled = true;
            clause.scoped = true;
            int topic = partSpeaks(clause.words, i) ? sourceTopic(clause.words, i) : -1;
            if (topic > 0) { // "Research should not include blogs on flood": the kind of source, not its topic
                for (int k = topic; k < clause.out.length; k++) {
                    clause.out[k] = false;
                }
                return;
            }
            if (opens(clause.words, i) || authorsSpeak(clause.words, i) && objectAfter(clause.words, i)) {
                carryForward(segment, index, false); // "Das Buch behandelt nicht A, B oder C"
                return;
            }
            boolean joined = false;
            for (int j = 0; j < i; j++) {
                joined |= COORDINATORS.contains(clause.words.get(j));
            }
            for (int k = index - 1; k >= 0; k--) {
                Clause before = segment.get(k);
                if (before.handled || !before.listItem() || before.has(COORDINATORS)) {
                    break;
                }
                if (joined) {
                    before.leaveOut(0); // "A, B und C gehören nicht zum Buch"
                    before.handled = true;
                } else {
                    before.neutral = true; // "A, B gehören nicht zum Buch": A may be the subject or left out
                    break;
                }
            }
        }

        /**
         * Where the topic of a kind of source starts after the negation at {@code i}: "keine Foren zu Hochwasser",
         * "not include press releases about flood", "no blogs on X" leave out the source, not X; -1 when no source
         * word follows the negation before a link word.
         */
        /**
         * Whether a part of the work, not the book or its authors, is the subject before word {@code i}: "The
         * research should not include", "Die Recherche umfasst keine"; not "The book does not cover ads on X".
         */
        private static boolean partSpeaks(List<String> w, int i) {
            boolean part = false;
            for (int j = 0; j < i; j++) {
                String word = w.get(j);
                if (BOOK_WORDS.contains(word) || SPEAKERS.contains(word) || AUTHORS.contains(word)) {
                    return false;
                }
                part |= BOOK_PARTS.contains(word);
            }
            return part;
        }

        private static int sourceTopic(List<String> w, int i) {
            boolean source = false;
            for (int j = i + 1; j < Math.min(w.size(), i + 6); j++) {
                String word = w.get(j);
                if (SOURCE_KINDS.contains(word) || GENERIC_SOURCES.contains(word) && (j > i + 1
                        && !ARTICLES.contains(w.get(j - 1)) && !FILLER.contains(w.get(j - 1))
                        && !SCOPE_WORDS.contains(w.get(j - 1)) && !ACTIVE_SCOPE.contains(w.get(j - 1))
                        && !NOT_MODIFIERS.contains(w.get(j - 1)) || AGE_WORDS.contains(at(w, j + 1)))) {
                    source = true; // "keine Blogs zu X", "keine englischen Quellen zu X", "no sources older than"
                } else if (source && (LINK_WORDS.contains(word) || "of".equals(word) || "von".equals(word))) {
                    return j;
                }
            }
            return -1;
        }

        /** Words for sources in general: a kind only with a word before them or an age after them. */
        private static final Set<String> GENERIC_SOURCES = new HashSet<String>(Arrays.asList(
                "quellen", "sources", "literatur", "literature", "studien", "studies", "artikel", "articles",
                "material", "materialien", "materials"));

        /** Words before a source that name no kind of it: "any sources", "keine weiteren Quellen", "contain sources". */
        private static final Set<String> NOT_MODIFIERS = new HashSet<String>(Arrays.asList(
                "any", "irgendwelche", "weitere", "weiteren", "further", "additional", "other", "andere", "anderen",
                "zusätzliche", "zusätzlichen", "zusaetzliche", "zusaetzlichen", "contain", "contains", "use", "uses",
                "consider", "cite", "enthalten", "nutzen", "verwenden", "berücksichtigen", "beruecksichtigen"));

        /** Words of age after a source: "Quellen älter als 2015", "sources older than five years". */
        private static final Set<String> AGE_WORDS = new HashSet<String>(Arrays.asList(
                "älter", "aelter", "older", "newer", "neuer", "before", "vor", "prior"));

        /** Kinds of sources a research leaves out: "keine Blogs", "no press releases", "keine Werbung". */
        private static final Set<String> SOURCE_KINDS = new HashSet<String>(Arrays.asList(
                "blogs", "blog", "foren", "forum", "forums", "posts",
                "beiträge", "beitraege", "werbung", "werbematerial", "marketing", "pressemitteilungen", "releases",
                "broschüren", "broschueren", "brochures", "websites", "webseiten", "videos", "zitate", "quotes",
                "quotations", "werbebroschüren", "advertising", "ads",
                "podcasts", "kommentare", "comments", "bewertungen", "reviews", "erfahrungsberichte", "testimonials",
                "anekdoten", "anecdotes", "zeitungsartikel", "presseartikel", "news", "newspaper"));

        /** "ohne", "außer" or a negation opening a clause at word {@code i}: the words after it and list items. */
        private void after(List<Clause> segment, int index, int i) {
            Clause clause = segment.get(index);
            if ((chapterOn(clause.words, i) || namesTreatment(clause.words, i)) && index + 1 < segment.size()
                    && BACK_REFERENCES.contains(segment.get(index + 1).words.get(0))
                    && !hasCue(segment.get(index + 1)) && placedElsewhere(segment.get(index + 1).words)) {
                clause.handled = true; // "Kein Kapitel zu Schimmel, das gehört zu Leitungswasser": X stays in the book
                return;
            }
            leavesAnythingOut = true;
            clause.leaveOut(i);
            clause.handled = true;
            clause.weak = !chapterOn(clause.words, i);
            for (int k = i + 1; k < clause.words.size(); k++) {
                if ("because".equals(clause.words.get(k)) && !"of".equals(at(clause.words, k + 1))) {
                    for (int m = k; m < clause.out.length; m++) {
                        clause.out[m] = false; // "No crypto because flood ...": the reason is not left out
                    }
                    break;
                }
            }
            int topic = partSpeaks(clause.words, i) ? sourceTopic(clause.words, i) : -1;
            if (topic > 0) { // "Research should exclude blogs on flood": the kind of source, not its topic
                for (int k = topic; k < clause.out.length; k++) {
                    clause.out[k] = false;
                }
                return;
            }
            boolean closed = false;
            for (int j = i + 1; j < clause.words.size(); j++) {
                closed |= COORDINATORS.contains(clause.words.get(j));
            }
            boolean asked = false; // "Bitte keine Panikmache, Vorsatz ... sachlich": the wish ends at the comma
            for (int j = 0; j < i; j++) {
                asked |= "please".equals(clause.words.get(j)) || "bitte".equals(clause.words.get(j));
            }
            boolean source = "nichts".equals(clause.words.get(i)) && "aus".equals(at(clause.words, i + 1));
            if (!closed && !asked && (!source || orList(segment, index))) {
                // "Nichts aus der Dose, frisches Gemüse und Obst": only "A, B oder C" continues "Nichts aus dem A"
                carryForward(segment, index, true);
            }
        }

        /** "Kein Kapitel über X", "No chapter on X" at word {@code i}: the book's own part, no audience note. */
        private static boolean chapterOn(List<String> w, int i) {
            String part = at(w, i + 1);
            String link = at(w, i + 2);
            if (!("kapitel".equals(part) || "abschnitt".equals(part) || "chapter".equals(part)
                    || "chapters".equals(part) || "section".equals(part) || "sections".equals(part))
                    || !("über".equals(link) || "ueber".equals(link) || "zu".equals(link) || "zum".equals(link)
                    || "zur".equals(link) || "on".equals(link) || "about".equals(link))) {
                return false;
            }
            for (int j = i + 3; j < w.size(); j++) {
                if (PREPOSITIONS.contains(w.get(j)) || MISSION_NEGATIONS.contains(w.get(j))) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Whether the short items after clause {@code index} end in "oder"/"or" with one noun after it: "Nichts aus
         * dem Steuerrecht, Erbrecht oder dem Familienrecht"; not "Nichts aus der Dose, Gemüse und Obst frisch",
         * "..., frisches Gemüse und Obst".
         */
        private static boolean orList(List<Clause> segment, int index) {
            for (int k = index + 1; k < segment.size(); k++) {
                Clause item = segment.get(k);
                if (item.handled || !item.listItem() || hasCue(item) || item.has(FINITE)
                        || CONTRAST.contains(item.words.get(0))) {
                    return false;
                }
                int c = -1;
                for (int j = 0; j < item.words.size(); j++) {
                    c = COORDINATORS.contains(item.words.get(j)) ? j : c;
                }
                if (c >= 0) {
                    String coordinator = item.words.get(c);
                    int tail = 0;
                    for (int j = c + 1; j < item.words.size(); j++) {
                        String word = item.words.get(j);
                        tail += ARTICLES.contains(word) || "bitte".equals(word) || "please".equals(word) ? 0 : 1;
                    }
                    return ("oder".equals(coordinator) || "or".equals(coordinator)) && tail == 1;
                }
            }
            return false;
        }

        /** Carry what a clause leaves out over the list items after it, up to the item joined by "und". */
        private static void carryForward(List<Clause> segment, int index, boolean weak) {
            for (int k = index + 1; k < segment.size(); k++) {
                Clause item = segment.get(k);
                if (item.handled || !item.listItem() || hasCue(item) || item.has(FINITE)
                        || CONTRAST.contains(item.words.get(0))) {
                    return; // "Kaution ist aber zentral" is a clause of its own, no item
                }
                item.leaveOut(0);
                item.handled = true;
                item.weak = weak;
                if (item.has(COORDINATORS)) {
                    return;
                }
            }
        }

        /**
         * Whether the book or its authors speak before word {@code i}: a book word or "wir"/"we", and beside them
         * only filler, openers, be words and scope words; "It does not cover" and "Sie umfasst nicht" do not count.
         */
        private static boolean authorsSpeak(List<String> w, int i) {
            boolean speaker = false;
            for (int j = 0; j < i; j++) {
                String word = w.get(j);
                if (BOOK_WORDS.contains(word) || AUTHORS.contains(word)) {
                    speaker = true;
                } else if (!FILLER.contains(word) && !OPENERS.contains(word) && !BE_WORDS.contains(word)
                        && !SCOPE_WORDS.contains(word)) {
                    return false;
                }
            }
            return speaker;
        }

        /** Whether a word that names something follows word {@code i}: the object after the verb. */
        private static boolean objectAfter(List<String> w, int i) {
            for (int j = i + 1; j < w.size(); j++) {
                String word = w.get(j);
                if (!FILLER.contains(word) && !SCOPE_WORDS.contains(word) && !MISSION_NEGATIONS.contains(word)
                        && !BE_WORDS.contains(word) && !LINK_WORDS.contains(word) && !NEGATED.contains(word)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean hasCue(Clause clause) {
            return clause.has(MISSION_NEGATIONS) || clause.has(PREPOSITIONS) || clause.has(PREDICATIVE);
        }

        /**
         * Whether "dass"/"that" after a verb of explaining stands before word {@code i}: "Erkläre, dass Vorsatz
         * ausgeschlossen ist" and "Explain that flood is excluded" ask for the subject like "warum".
         */
        private static boolean teaches(List<Clause> segment, int index, int i) {
            List<String> w = segment.get(index).words;
            for (int j = 0; j < i; j++) {
                if (THAT.contains(w.get(j))) {
                    for (int k = 0; k < j; k++) {
                        if (TEACH_VERBS.contains(w.get(k))) {
                            return true;
                        }
                    }
                    return j == 0 && index > 0 && segment.get(index - 1).has(TEACH_VERBS);
                }
            }
            return false;
        }

        /**
         * Whether a book word follows the question word or "dass"/"that" before word {@code i}: "Was wird in diesem
         * Buch nicht behandelt" asks about the book, "This guide explains what is not covered" about the subject.
         */
        private static boolean bookAfterAsk(List<String> w, int i) {
            int from = 0;
            for (int j = 0; j < i; j++) {
                if (QUESTION_WORDS.contains(w.get(j)) || THAT.contains(w.get(j)) || PERSON_RELATIVES.contains(w.get(j))) {
                    from = j + 1;
                    break;
                }
            }
            for (int j = from; j < w.size(); j++) {
                if (BOOK_WORDS.contains(w.get(j))) {
                    return true;
                }
            }
            boolean bookBefore = false;
            for (int j = 0; j < from; j++) {
                bookBefore |= BOOK_WORDS.contains(w.get(j));
            }
            if (!bookBefore) {
                return false;
            }
            for (int j = from; j < i; j++) { // "a guide that explains what X can claim but does not cover Y"
                String word = w.get(j);
                if (CONTRASTS.contains(word) || ("and".equals(word) || "und".equals(word) || "or".equals(word)
                        || "oder".equals(word)) && ELIDED_SUBJECT.contains(at(w, j + 1))) {
                    return true; // the question ended: the book's own clause goes on
                }
            }
            for (int j = Math.max(0, i - SCOPE_WINDOW); j <= Math.min(w.size() - 1, i + SCOPE_WINDOW); j++) {
                if (BOOK_ONLY.contains(w.get(j))) {
                    return true; // "Der Ratgeber erklärt was Mieter dürfen und X nicht behandelt": only a book treats
                }
            }
            return false;
        }

        private static final Set<String> CONTRASTS = new HashSet<String>(Arrays.asList(
                "but", "aber", "sondern", "doch", "yet", "jedoch"));

        /** Words right after "and" that go on with the clause's own subject: "and does not cover", "und behandelt". */
        private static final Set<String> ELIDED_SUBJECT = new HashSet<String>(Arrays.asList(
                "does", "do", "did", "will", "would", "should", "shall", "can", "cannot", "may", "must", "has", "have",
                "that", "which", "der", "die", "das", "welcher", "welche", "welches", "covers", "explains", "shows",
                "discusses", "treats", "leaves", "skips", "omits", "excludes", "behandelt", "deckt", "erklärt",
                "erklaert", "zeigt", "geht", "umfasst", "enthält", "enthaelt", "bietet", "lässt", "laesst", "klammert",
                "spart", "soll", "sollte", "wird", "kann", "darf", "muss"));

        /** Scope words that only a book uses: "behandelt", "Teil", "discuss". */
        private static final Set<String> BOOK_ONLY = new HashSet<String>(Arrays.asList(
                "teil", "bestandteil", "thema", "themen", "gegenstand", "behandelt", "behandeln", "behandle",
                "eingegangen", "part", "scope", "addressed", "address", "discussed", "discuss", "treated", "treat"));

        /** Relative pronouns of people and owners: "homeowners whose policies do not cover X". */
        private static final Set<String> PERSON_RELATIVES = new HashSet<String>(Arrays.asList(
                "whose", "deren", "dessen"));

        /**
         * Whether a relative pronoun of people or owners stands before word {@code i}, after a word that is not the
         * book: "A guide for homeowners whose policies do not cover floods", "for travelers who are not covered";
         * the negation describes them, not the book ("A guide whose scope does not include X" is the book).
         */
        private static boolean personBefore(List<String> w, int i) {
            for (int j = 1; j < i; j++) {
                if (PERSON_RELATIVES.contains(w.get(j)) && !BOOK_WORDS.contains(w.get(j - 1))) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a question word stands before word {@code i} of the clause. */
        private static boolean asks(Clause clause, int i) {
            for (int j = 0; j < i; j++) {
                if (QUESTION_WORDS.contains(clause.words.get(j))) {
                    return true;
                }
            }
            return false;
        }

        /** Verbs that class a thing: "gelten als nicht abgedeckt", "count as not covered", "are considered excluded". */
        private static final Set<String> CLASSIFY = new HashSet<String>(Arrays.asList(
                "gilt", "gelten", "galt", "galten", "zählt", "zählen", "zaehlt", "zaehlen", "eingestuft", "gewertet",
                "angesehen", "count", "counts", "counted", "considered", "regarded", "deemed", "classed", "classified",
                "treated", "rated"));

        /**
         * Whether word {@code a} is "als"/"as" after a verb that classes the subject, with no book in the clause: "X
         * gelten als nicht abgedeckt" and "X are considered excluded" state a rule of the subject, while "X gelten als
         * nicht Teil des Buchs", "X count as out of scope" and "Consider X as not covered" state the book's bounds.
         */
        private static boolean classifies(List<String> w, int a) {
            if (!"als".equals(at(w, a)) && !"as".equals(at(w, a)) && !"considered".equals(at(w, a))
                    && !"deemed".equals(at(w, a))) {
                return false; // "are considered excluded" drops the "as"
            }
            boolean verb = false;
            for (int j = 1; j < w.size(); j++) {
                verb |= CLASSIFY.contains(w.get(j));
            }
            for (String word : w) {
                if (BOOK_WORDS.contains(word) || BOOK_ONLY_SCOPE_WORDS.contains(word) || AUTHORS.contains(word)
                        || "bitte".equals(word) || "please".equals(word) || SPEAKER_PLACES.contains(word)) {
                    return false; // "gelten hier als ausgeschlossen", "should be considered excluded"
                }
            }
            String predicate = at(w, a + 1);
            return verb && !(predicate != null && predicate.startsWith("ausgeklammert"));
        }

        /** Words that point at the book or its authors, or give an instruction: "hier", "für uns", "should". */
        private static final Set<String> SPEAKER_PLACES = new HashSet<String>(Arrays.asList(
                "hier", "here", "uns", "us", "our", "unser", "unsere", "unseren", "unserem", "should", "must", "shall",
                "soll", "sollen", "sollte", "sollten", "muss", "müssen", "muessen"));

        private static final Set<String> BOOK_ONLY_SCOPE_WORDS = new HashSet<String>(Arrays.asList(
                "teil", "bestandteil", "thema", "themen", "gegenstand", "behandelt", "behandeln", "eingegangen", "part",
                "scope", "addressed", "discussed", "treated"));

        /** Whether a verb of leaving out follows the negation at {@code i} within reach: "nicht ausspart". */
        private static boolean cancels(List<String> w, int i) {
            for (int j = i + 1; j <= Math.min(w.size() - 1, i + SCOPE_WINDOW); j++) {
                if (CANCELLED.contains(w.get(j))) {
                    return true;
                }
                if (COORDINATORS.contains(w.get(j)) || "bzw".equals(w.get(j))
                        || "beziehungsweise".equals(w.get(j))) {
                    break; // "nicht behandelt bzw. ausgelassen", "not covered and skipped": a second verb of leaving out
                }
            }
            for (int j = i + 1; j < w.size(); j++) { // "Nichts über X auslassen", "Nothing about X should be left out"
                if (SCOPE_WORDS.contains(w.get(j)) || NEGATED.contains(w.get(j)) || PREDICATIVE.contains(w.get(j))) {
                    break; // "sind kein Thema und dürfen fehlen", "not covered and left out": a scope statement
                }
                if (j == w.size() - 1 && (CANCELLED.contains(w.get(j)) || MISSING.contains(w.get(j)))
                        || "left".equals(w.get(j)) && "out".equals(at(w, j + 1)) && j + 1 == w.size() - 1
                        || MISSING.contains(w.get(j)) && j == w.size() - 2 && MODALS.contains(w.get(j + 1))
                        || CANCELLED.contains(w.get(j)) && j == w.size() - 2 && "lassen".equals(w.get(j + 1))) {
                    return true;
                }
            }
            String next = at(w, i + 1);
            String after = at(w, i + 2);
            return next != null && !"ohne".equals(next) && !"without".equals(next)
                    && ("ohne".equals(after) || "without".equals(after)); // "Kein Kapitel ohne Beispiele": every chapter has them
        }

        /** Words that end a clause saying that something is absent: "darf fehlen", "may be missing". */
        private static final Set<String> MISSING = new HashSet<String>(Arrays.asList(
                "fehlen", "fehlt", "missing", "overlooked", "übersehen", "uebersehen", "unterschlagen"));

        private static final Set<String> MODALS = new HashSet<String>(Arrays.asList(
                "darf", "dürfen", "duerfen", "soll", "sollen", "sollte", "sollten", "werden", "wird"));

        /** Verbs that put a thing under another part: "das gehört zu Leitungswasser", "it belongs under X". */
        private static final Set<String> PLACING = new HashSet<String>(Arrays.asList(
                "gehört", "gehoert", "gehören", "gehoeren", "kommt", "kommen", "fällt", "faellt", "fallen", "läuft",
                "laeuft", "belongs", "belong", "falls", "fall", "goes", "go", "sits", "fits"));

        /** Words that send a thing out of the book: "in einen anderen Band", "in a separate book". */
        private static final Set<String> OUTSIDE = new HashSet<String>(Arrays.asList(
                "anderen", "anderes", "andere", "anderer", "eigenen", "eigenes", "eigene", "eigener", "separaten",
                "separates", "separate", "another", "other", "own", "band", "volume", "reihe", "series", "nicht",
                "not", "kein", "keine", "keinen", "nirgends", "nowhere", "sequel", "fortsetzung", "beyond", "outside",
                "außerhalb", "ausserhalb", "jenseits"));

        /** Whether a back reference puts the thing under another part of the book: "das gehört zu Leitungswasser". */
        private static boolean placedElsewhere(List<String> words) {
            boolean placing = false;
            for (int j = 1; j < Math.min(words.size(), 4); j++) {
                placing |= PLACING.contains(words.get(j));
            }
            if (!placing) {
                return false;
            }
            for (int k = 0; k < words.size(); k++) {
                String word = words.get(k);
                if (OUTSIDE.contains(word) && !(sectionWord(at(words, k + 1)) && !MISSION_NEGATIONS.contains(word))
                        || BOOK_WORDS.contains(word) || BOOK_NOUNS.contains(word) || word.endsWith("buch")
                        || word.endsWith("book") || word.endsWith("band")) {
                    return false; // not "das gehört in die anderen Kapitel", "it belongs in another chapter"
                }
            }
            return true;
        }

        /** Words that open a clause pointing back at the thing before: "das gehört zu", "it belongs under". */
        private static final Set<String> BACK_REFERENCES = new HashSet<String>(Arrays.asList(
                "das", "dies", "es", "der", "die", "it", "this", "that", "which", "sie", "beides", "beide", "they",
                "those", "these", "both"));

        /**
         * Whether a scope or exclusion word at or near {@code i} names someone other than the book or its authors
         * as the one who leaves out: "not covered by most policies", "sind von der Police nicht abgedeckt", "are
         * excluded by standard plans"; not "by this book", "vom Buch", "von uns".
         */
        private static boolean otherAgent(List<String> w, int i) {
            for (int s = Math.max(0, i - SCOPE_WINDOW); s <= Math.min(w.size() - 1, i + SCOPE_WINDOW); s++) {
                String word = w.get(s);
                if (!(s == i || SCOPE_WORDS.contains(word) || PREDICATIVE.contains(word)
                        || "excluded".equals(word))) {
                    continue;
                }
                if ("by".equals(at(w, s + 1)) && !NO_AGENT.contains(at(w, s + 2))) { // not "by default"
                    return !bookAgentPhrase(w, s + 2);
                }
                if (!bookVerbNear(w, i) && PLACES_AFTER.contains(at(w, s + 1)) && placeOutsideBook(w, s + 2)
                        && ("under".equals(at(w, s + 1)) || quantified(w, s + 2) || pastBefore(w, s))) {
                    return true; // "not covered in most policies", "excluded under standard plans"
                }
                for (int j = s - 1; j >= Math.max(1, s - 5) && !bookVerbNear(w, i); j--) {
                    if (PLACES_BEFORE.contains(w.get(j)) && PASSIVE_WORDS.contains(w.get(j - 1))
                            && placeOutsideBook(w, j + 1) && (INSTITUTION_PLACES.contains(w.get(j)) || quantified(w, j + 1))) {
                        return true; // "sind in den meisten Policen nicht abgedeckt", "sind bei der Kasse ausgeschlossen"
                    }
                }
                for (int j = s - 1; j >= Math.max(0, s - 5) && PREDICATIVE.contains(word); j--) {
                    if (("von".equals(w.get(j)) || "vom".equals(w.get(j)) || "aus".equals(w.get(j)))
                            && placeOutsideBook(w, j + 1) && !"bis".equals(at(w, j + 2)) && !"bis".equals(at(w, j + 3))
                            && (quantified(w, j + 1) || pastBefore(w, j))) {
                        return true; // "waren bis 1918 vom Wahlrecht ausgeschlossen", not "aus dem Buch ausgeklammert"
                    }
                }
                for (int j = s - 1; j >= Math.max(1, s - 5); j--) {
                    String link = w.get(j);
                    if (("von".equals(link) || "vom".equals(link) || "durch".equals(link))
                            && passiveBefore(w, j) && !NO_AGENT.contains(at(w, j + 1))) {
                        return !bookAgentPhrase(w, j + 1); // not "von vornherein", "von Anfang an"
                    }
                }
            }
            return false;
        }

        /** Prepositions before an institution, not a book: "bei der Kasse", "unter dem Basistarif". */
        private static final Set<String> INSTITUTION_PLACES = new HashSet<String>(Arrays.asList(
                "bei", "beim", "unter", "über", "ueber"));

        /** Determiners that count many places, so none is the one book: "in most policies", "aus vielen Indizes". */
        private static final Set<String> QUANTIFIERS = new HashSet<String>(Arrays.asList(
                "most", "many", "some", "all", "several", "various", "numerous", "few", "meisten", "vielen",
                "manchen", "einigen", "allen", "etlichen", "zahlreichen", "mehreren", "wenigen", "gängigen",
                "gaengigen", "üblichen", "ueblichen", "typischen", "standard"));

        /** A past form of "sein": "Frauen waren bis 1918 vom Wahlrecht ausgeschlossen" tells history. */
        private static final Set<String> PAST_BE = new HashSet<String>(Arrays.asList(
                "war", "waren", "was", "were", "blieb", "blieben"));

        private static boolean quantified(List<String> w, int j) {
            for (int k = j; k < Math.min(w.size(), j + 3); k++) {
                if (QUANTIFIERS.contains(w.get(k)) || w.get(k).startsWith("standard")) {
                    return true; // "in most policies", "im Standardtarif", "from standard coverage"
                }
                if (!ARTICLES.contains(w.get(k)) && !AGENT_DETERMINERS.contains(w.get(k))) {
                    return false;
                }
            }
            return false;
        }

        private static boolean pastBefore(List<String> w, int j) {
            for (int k = Math.max(0, j - 6); k < j; k++) {
                if (PAST_BE.contains(w.get(k))) {
                    return true;
                }
            }
            return false;
        }

        /** Prepositions after an English scope word that name where the exclusion holds: "not covered in most plans". */
        private static final Set<String> PLACES_AFTER = new HashSet<String>(Arrays.asList(
                "in", "under", "within", "from"));

        /** German prepositions between "sind" and the participle: "sind bei der Kasse nicht abgedeckt". */
        private static final Set<String> PLACES_BEFORE = new HashSet<String>(Arrays.asList(
                "in", "im", "bei", "beim", "über", "ueber", "unter"));

        /** Scope words that only a book uses: a place beside them names the book's parts ("in Kapitel 3"). */
        private static final Set<String> BOOK_ONLY_SCOPE = new HashSet<String>(Arrays.asList(
                "teil", "bestandteil", "thema", "themen", "gegenstand", "behandelt", "behandeln", "behandle",
                "eingegangen", "part", "scope", "addressed", "address", "discussed", "discuss", "treated", "treat"));

        /** Words of manner or of the text itself after "in": "in detail", "im Folgenden", "in depth". */
        private static final Set<String> TEXT_PLACES = new HashSet<String>(Arrays.asList(
                "detail", "details", "depth", "tiefe", "folgenden", "weiteren", "einzelnen", "einzelnen", "general",
                "allgemeinen", "full", "here", "hier", "there", "short", "kürze", "kuerze", "brief", "particular",
                "chapter", "chapters", "kapitel", "section", "sections", "abschnitt", "abschnitten", "part", "teil",
                "volume", "band", "edition", "auflage", "text", "pages", "seiten", "course", "kurs", "series", "reihe",
                "plan", "outline", "gliederung", "concept", "konzept", "manuscript", "manuskript", "first", "erste", "ersten",
                "second", "zweiten", "next", "nächsten", "naechsten", "current", "aktuellen", "present", "vorliegenden"));

        /** Kinds of text that a mission may call the book: "in dieser Einführung", "in this primer". */
        private static final Set<String> GENRES = new HashSet<String>(Arrays.asList(
                "introduction", "einführung", "einfuehrung", "overview", "überblick", "ueberblick", "primer",
                "handbook", "handbuch", "manual", "tutorial", "report", "bericht", "study", "studie", "article",
                "artikel", "essay", "ebook", "publication", "publikation", "title", "titel", "ausgabe", "version",
                "work", "document", "dokument", "dossier", "whitepaper", "kompendium", "compendium", "sachbuch",
                "lehrbuch", "textbook", "lexikon", "workbook", "arbeitsbuch", "volume", "band", "edition"));

        private static boolean bookVerbNear(List<String> w, int i) {
            for (int j = Math.max(0, i - SCOPE_WINDOW); j <= Math.min(w.size() - 1, i + SCOPE_WINDOW); j++) {
                if (BOOK_ONLY_SCOPE.contains(w.get(j))) {
                    return true;
                }
            }
            return false;
        }

        /** Whether the noun from {@code j} on names a place outside the book: a policy, a plan, a fund, a tariff. */
        private static boolean placeOutsideBook(List<String> w, int j) {
            String place = agent(w, j);
            if (place == null) {
                return false;
            }
            for (int k = w.indexOf(place) < 0 ? j : Math.max(j, w.subList(j, w.size()).indexOf(place) + j);
                 k < Math.min(w.size(), j + 5); k++) {
                String word = w.get(k);
                if (bookAgent(word) || TEXT_PLACES.contains(word) || BOOK_PARTS.contains(word)
                        || GENRES.contains(word) || isNumber(word)) {
                    return false; // "in this beginner's book", "in unserem Mieter-Ratgeber"
                }
                if (LINK_WORDS.contains(word) || COORDINATORS.contains(word) || "of".equals(word)) {
                    break;
                }
            }
            for (String start : new String[]{"thema", "themen", "topic", "inhalt", "umfang", "rahmen", "fokus", "scope",
                    "focus", "content", "kapitel", "chapter"}) {
                if (place.startsWith(start)) {
                    return false; // "aus dem Themenspektrum ausgeklammert", "from the topic list"
                }
            }
            return true;
        }

        /**
         * Whether the agent from word {@code j} on is the book, its treatment or its authors: the first word after the
         * determiners, or the noun after one more word ("this short guide", "vom vorliegenden Ratgeber", "this
         * e-book"); a linking word ends the phrase ("by policies described in this book" is no book).
         */
        private static boolean bookAgentPhrase(List<String> w, int j) {
            int k = j;
            while (k < w.size() && (ARTICLES.contains(w.get(k)) || AGENT_DETERMINERS.contains(w.get(k))
                    || "diesen".equals(w.get(k)) || "unseren".equals(w.get(k)))) {
                k++; // "durch diesen kurzen Ratgeber", "von unseren Autoren"
            }
            String first = at(w, k);
            boolean pointed = first != null && (first.startsWith("vorliegend") || "present".equals(first)
                    || "e".equals(first)); // "vom vorliegenden Ratgeber", "the present book", "the e-book"
            for (int d = j; d < k; d++) {
                String det = w.get(d);
                pointed |= det.startsWith("dies") || det.startsWith("unser") || "this".equals(det)
                        || "these".equals(det) || "our".equals(det); // not "the index guide", "the warranty guide"
            }
            if (bookAgent(first) || (BOOK_SYNONYMS.contains(first) || pointed && BOOK_GENRES.contains(first)
                    && !SHARED_GENRES.contains(first)) && agentEnds(w, k + 1) && !ownerOfPart(w, k)) {
                return true; // "this primer", "diesen Band"; not "durch diese Auflage", "by this edition" of a policy
            }
            if (pointed && "is".equals(at(w, k + 1)) && BOOK_NOUNS.contains(at(w, k + 2))) {
                return true; // "this beginner's guide": words() spells the possessive as "is"; not "this fund's overview"
            }
            String second = at(w, k + 1);
            return pointed && second != null && !LINK_WORDS.contains(first) && !FILLER.contains(first)
                    && (BOOK_NOUNS.contains(second) || (BOOK_SYNONYMS.contains(second) || BOOK_GENRES.contains(second))
                    && agentEnds(w, k + 2));
        }

        /**
         * Genres that a rule, a policy or a fund shares: "diese Auflage" of an office, "diese Einführung" of a tariff,
         * "this edition" of a policy. They name the book only after a modifier: "this first edition", "diese kurze
         * Einführung".
         */
        private static final Set<String> SHARED_GENRES = new HashSet<String>(Arrays.asList(
                "introduction", "einführung", "einfuehrung", "overview", "überblick", "ueberblick", "edition",
                "ausgabe", "auflage"));

        /** Kinds of book that a mission may call its own work after "this"/"diese": "this primer", "this first edition". */
        private static final Set<String> BOOK_GENRES = new HashSet<String>(Arrays.asList(
                "introduction", "einführung", "einfuehrung", "overview", "überblick", "ueberblick", "primer",
                "handbook", "handbuch", "tutorial", "ebook", "edition", "ausgabe", "auflage", "volume", "band",
                "kompendium", "compendium", "sachbuch", "lehrbuch", "textbook", "workbook", "arbeitsbuch"));

        /** Whether the agent phrase ends before word {@code m}: no "fee", "I of the policy" or "der Bedingungen" after the noun. */
        private static boolean agentEnds(List<String> w, int m) {
            String word = at(w, m);
            return word == null || MISSION_NEGATIONS.contains(word) || SCOPE_WORDS.contains(word)
                    || NEGATED.contains(word) || PREDICATIVE.contains(word) || PASSIVE_WORDS.contains(word)
                    || BE_WORDS.contains(word) || COORDINATORS.contains(word) || "excluded".equals(word)
                    || HEDGES.contains(word); // "für diesen Band grundsätzlich kein Thema"
        }

        /**
         * Whether a form of "sein" or "werden" stands right before word {@code j}, past an adverb "von vornherein" or
         * "von Anfang an": "sind von vornherein vom Versicherungsschutz ausgenommen".
         */
        private static boolean passiveBefore(List<String> w, int j) {
            int p = j - 1;
            while (p >= 2) {
                if (("an".equals(w.get(p)) || "aus".equals(w.get(p)) || "auf".equals(w.get(p)))
                        && NO_AGENT.contains(w.get(p - 1)) && "von".equals(w.get(p - 2))) {
                    p -= 3;
                } else if (NO_AGENT.contains(w.get(p)) && "von".equals(w.get(p - 1))) {
                    p -= 2;
                } else {
                    break;
                }
            }
            return p >= 0 && PASSIVE_WORDS.contains(w.get(p));
        }

        /** The first word from {@code j} on that is no article or determiner. */
        private static String agent(List<String> w, int j) {
            while (j < w.size() && (ARTICLES.contains(w.get(j)) || AGENT_DETERMINERS.contains(w.get(j)))) {
                j++;
            }
            return at(w, j);
        }

        /**
         * Whether the one who leaves out is the book, its treatment or its authors: "this book", "Buch", "uns", "the
         * authors", "von der Betrachtung".
         */
        private static boolean bookAgent(String word) {
            return word == null || BOOK_WORDS.contains(word) || BOOK_NOUNS.contains(word) || AUTHORS.contains(word)
                    || "us".equals(word) || "uns".equals(word) || "me".equals(word) || "mir".equals(word)
                    || "mich".equals(word) || "it".equals(word) || "design".equals(word) || "betrachtung".equals(word)
                    || "darstellung".equals(word) || "behandlung".equals(word) || "recherche".equals(word)
                    || "research".equals(word) || "discussion".equals(word) || "consideration".equals(word)
                    || word.startsWith("author") || word.startsWith("autor") || word.endsWith("book")
                    || word.endsWith("buch");
        }

        private static boolean scopeWordNear(List<String> w, int i) {
            for (int j = Math.max(0, i - SCOPE_WINDOW); j <= Math.min(w.size() - 1, i + SCOPE_WINDOW); j++) {
                if (j != i && SCOPE_WORDS.contains(w.get(j))) {
                    return true;
                }
            }
            return false;
        }

        /** Whether only opening words stand before word {@code i}: the clause starts with it. */
        private static boolean opens(List<String> w, int i) {
            for (int j = 0; j < i; j++) {
                if (!OPENERS.contains(w.get(j))) {
                    return false;
                }
            }
            return true;
        }

        private static boolean bookWordBefore(List<String> w, int i) {
            for (int j = 0; j < i; j++) {
                if (BOOK_WORDS.contains(w.get(j))) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a sub-card stands in one clause on words the mission leaves out. */
        boolean leavesOut(List<String[]> keys) {
            for (Clause clause : clauses) {
                if (!clause.neutral && names(clause, keys, true)) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a sub-card stands left out in a clause of a scope statement or a heading, not only "ohne". */
        boolean leavesOutFirmly(List<String[]> keys) {
            for (Clause clause : clauses) {
                if (!clause.neutral && !clause.weak && names(clause, keys, true)) {
                    return true;
                }
            }
            return false;
        }

        /** Whether a sub-card stands in one clause on words the mission does not leave out: the book's subject. */
        boolean namesAsSubject(List<String[]> keys) {
            for (Clause clause : clauses) {
                if (!clause.neutral && names(clause, keys, false)) {
                    return true;
                }
            }
            return false;
        }

        private static boolean names(Clause clause, List<String[]> keys, boolean leftOut) {
            if (keys.isEmpty()) {
                return false;
            }
            for (String[] key : keys) {
                boolean found = false;
                for (int i = 0; i < clause.words.size() && !found; i++) {
                    if (clause.out[i] == leftOut && matches(fold(clause.words.get(i)), key)) {
                        found = true;
                    }
                }
                if (!found) {
                    return false;
                }
            }
            return true;
        }

        /**
         * How the mission uses the exclusion noun of a title: {@link #NOUN_AS_WORD} when a word is the noun
         * ("Leistungen, Ausschlüsse"), {@link #NOUN_IN_WORD} when a word holds it ("Leistungsausschlüsse",
         * "Ausschlussklauseln"), {@link #NO_NOUN} otherwise or when the title has none; a heading is no use.
         */
        int nounUse(String label) {
            boolean titleHasNoun = false;
            boolean titleHasMark = false;
            for (String word : words(label == null ? "" : label)) {
                titleHasNoun |= NOUNS.contains(fold(word));
                titleHasMark |= MARKS.contains(word);
            }
            if (!titleHasNoun && !titleHasMark) {
                return NO_NOUN;
            }
            int use = NO_NOUN;
            for (Clause clause : clauses) {
                if (clause.neutral) {
                    continue;
                }
                for (int i = 0; i < clause.words.size(); i++) {
                    String word = clause.words.get(i);
                    String folded = fold(word);
                    if (titleHasNoun && NOUNS.contains(folded)) {
                        return NOUN_AS_WORD;
                    }
                    for (String stem : NOUN_STEMS) {
                        if (titleHasNoun && folded.contains(stem)) {
                            use = NOUN_IN_WORD;
                        }
                    }
                    if ((MARKS.contains(word) || PREDICATIVE.contains(word)) && asks(clause, i)) {
                        use = NOUN_IN_WORD; // "was ausgeschlossen ist", "what's excluded": asked as a subject
                    }
                }
            }
            return use;
        }

        /**
         * Whether the mission asks what is covered in the word the title negates ("was abgedeckt ist" beside a card
         * "Was nicht abgedeckt ist", "what is covered" beside "Not covered"): what a policy or a price holds is then
         * the book's subject.
         */
        boolean asksAboutTitleWord(String label) {
            List<String> title = words(label == null ? "" : label);
            List<String> stems = new ArrayList<String>();
            for (int i = 1; i < title.size(); i++) {
                if (NEGATED.contains(title.get(i)) && NEGATIONS.contains(title.get(i - 1))) {
                    String folded = fold(title.get(i));
                    stems.add(folded.substring(0, Math.min(5, folded.length())));
                }
            }
            if (stems.isEmpty()) {
                return false;
            }
            for (Clause clause : clauses) {
                if (clause.neutral || !clause.has(QUESTION_WORDS) || clause.has(MISSION_NEGATIONS)) {
                    continue;
                }
                for (String word : clause.words) {
                    for (String stem : stems) {
                        if (fold(word).startsWith(stem)) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }
    }

    private static String at(List<String> words, int i) {
        return i >= 0 && i < words.size() ? words.get(i) : null;
    }

    /** A list line: "- ", "* ", "• ", "→ ", "1. ", "2) ", "a) ". */
    private static final Pattern BULLET = Pattern.compile("([-*•–—+→]|\\d{1,2}[.)]|[a-z]\\))\\s+");

    /** A heading word before a colon, with a negation before it or not: "Included:", "Not included:". */
    private static final Pattern POSITIVE_HEADING = Pattern.compile(
            "(?iu)(?<![\\p{L}])(?:(nicht|not|kein|keine|no)\\s+)?(\\p{L}+)[\\s*_]*:");

    /**
     * A line's sentences (ending at . ! ? ;), each as segments (ending at a colon or a dash between spaces), each
     * as clauses (ending at a comma or a bracket).
     */
    private static List<List<Segment>> sentences(String line) {
        List<List<Segment>> sentences = new ArrayList<List<Segment>>();
        for (String sentence : line.split("[.!?;]+")) {
            List<Segment> segments = new ArrayList<Segment>();
            Matcher end = SEGMENT_END.matcher(sentence);
            int from = 0;
            while (true) {
                boolean found = end.find();
                String part = found ? sentence.substring(from, end.start()) : sentence.substring(from);
                Segment segment = new Segment();
                segment.opensList = found;
                for (String piece : part.split("[,()\\[\\]]")) {
                    List<String> words = words(piece);
                    if (!words.isEmpty()) {
                        segment.clauses.add(new Clause(words));
                    }
                }
                if (!segment.clauses.isEmpty()) {
                    segments.add(segment);
                } else if (found && !segments.isEmpty()) {
                    segments.get(segments.size() - 1).opensList = true;
                }
                if (!found) {
                    break;
                }
                from = end.end();
            }
            if (!segments.isEmpty()) {
                sentences.add(segments);
            }
        }
        return sentences;
    }

    private static final Pattern SEGMENT_END = Pattern.compile(":|\\s[-–—]\\s|\\s[–—]|[–—]\\s");

    /** Abbreviations whose dots end no sentence. */
    private static final Pattern ABBREVIATION = Pattern.compile(
            "(?iu)(?<![\\p{L}])(z\\.\\s?b|u\\.\\s?a|d\\.\\s?h|z\\.\\s?t|u\\.\\s?u|e\\.\\s?g|i\\.\\s?e|v\\.\\s?chr"
                    + "|n\\.\\s?chr|u\\.\\s?s|u\\.\\s?k)\\."
                    + "|(?iu)(?<![\\p{L}])(bzw|ca|usw|etc|insb|inkl|ggf|evtl|bspw|sog|vgl|vs|incl|approx|bzgl|chr)\\."
                    + "|(?iu)(?<![\\p{L}])(abs|art|nr|ziff|kap|bd|s)\\.(?=\\s?\\d)"
                    // an ordinal after an article ("das 19. Jahrhundert"), not an age ("für Kinder ab 10.")
                    + "|(?iu)(?<=(?<![\\p{L}])(?:der|die|das|dem|den|des|im|am|vom|zum|zur|beim|ins)\\s)\\d{1,2}\\.(?=\\s)");

    /**
     * The mission's text with dots of abbreviations, ordinals, numbers and names ("Node.js", "2.x") taken out,
     * "no-nonsense" joined and "Kranken- und Pflegeversicherung" read as one item.
     */
    private static String normalizeMission(String mission) {
        Matcher abbreviation = ABBREVIATION.matcher(mission);
        StringBuffer out = new StringBuffer();
        while (abbreviation.find()) {
            abbreviation.appendReplacement(out, Matcher.quoteReplacement(abbreviation.group().replace('.', ' ')));
        }
        abbreviation.appendTail(out);
        return out.toString()
                .replaceAll("(\\d)[.,](\\d)", "$1·$2")
                .replaceAll("([\\p{L}\\d])\\.(\\p{Ll})", "$1·$2") // "Node.js", "2.x"; "Steuerrecht.Vorsatz" is two sentences
                .replaceAll("([\\p{Lu}\\d])\\.(\\p{Lu})", "$1·$2") // "ASP.NET"
                .replaceAll("(?iu)(\\p{L})-\\s+(und|oder|and|or)\\s+(\\p{L})", "$1- $3")
                .replaceAll("(?iu)(?<![\\p{L}])(no|non|not|nicht|kein)-(\\p{L})", "$1$2")
                .replaceAll("(?iu)(?<![\\p{L}])(know|how)-(how|to)(?![\\p{L}])", "$1$2"); // "how-to", "Know-how": nouns
    }

    /**
     * The keys of a sub-card: its words that name it, a number or short word as it is, a longer one by its start;
     * no words that only leave out or speak of the book ("Ohne Batteriespeicher", "Steuerrecht (nicht behandelt)").
     */
    private static List<String[]> keys(String subCard) {
        List<String[]> keys = new ArrayList<String[]>();
        String joined = subCard == null ? "" // "Non-profit organisations" as the mission reads it: "nonprofit"
                : subCard.replaceAll("(?iu)(?<![\\p{L}])(no|non|not|nicht|kein)-(\\p{L})", "$1$2");
        for (String word : words(joined)) {
            if (FILLER.contains(word) || LINK_WORDS.contains(word) || NEGATIONS.contains(word)
                    || MISSION_NEGATIONS.contains(word) || MARKS.contains(word) || PREPOSITIONS.contains(word)
                    || NEGATED.contains(word) || SCOPE_WORDS.contains(word)) {
                continue;
            }
            keys.add(key(fold(word)));
        }
        return keys;
    }

    /** {exact word} for a number or a word under {@value #STEM_FROM} letters, else {start, ""}. */
    private static String[] key(String folded) {
        if (folded.length() < STEM_FROM || isNumber(folded)) {
            return new String[]{folded};
        }
        int length = Math.min(folded.length(), Math.max(STEM_MIN, folded.length() - STEM_ENDING));
        return new String[]{folded.substring(0, length), ""};
    }

    private static boolean matches(String folded, String[] key) {
        return key.length == 1 ? folded.equals(key[0]) : folded.startsWith(key[0]);
    }

    private static boolean namedElsewhere(String subCard, Set<String> elsewhere, List<List<String>> elsewhereWords) {
        return elsewhere.contains(subCard.toLowerCase(Locale.ROOT)) || namedInside(words(subCard), elsewhereWords);
    }

    /** Whether the words of a term stand in a row inside one of the names. */
    private static boolean namedInside(List<String> term, List<List<String>> names) {
        if (term.isEmpty()) {
            return false;
        }
        for (List<String> name : names) {
            for (int start = 0; start + term.size() <= name.size(); start++) {
                if (name.subList(start, start + term.size()).equals(term)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Whether the words of a term stand in a row inside one of the names, each by its start as in the mission
     * ("Kriegsschäden" in "Kriegsschaden und Terror", "Speicher" in "Speicherlösungen"); only for the terms, so a
     * card's count stays as it is.
     */
    private static boolean namedByStart(String term, List<List<String>> names) {
        List<String> words = words(term);
        if (words.isEmpty()) {
            return false;
        }
        for (List<String> name : names) {
            for (int start = 0; start + words.size() <= name.size(); start++) {
                boolean all = true;
                for (int k = 0; k < words.size() && all; k++) {
                    all = matches(fold(name.get(start + k)), key(fold(words.get(k))));
                }
                if (all) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<String> candidate(Map<String, List<String>> candidates, String label) {
        for (Map.Entry<String, List<String>> entry : candidates.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(label)) {
                return entry.getValue();
            }
        }
        List<String> own = new ArrayList<String>();
        candidates.put(label, own);
        return own;
    }

    /** The sub-cards with words, each once whatever its case, in order. */
    private static List<String> distinct(List<String> subCards) {
        List<String> out = new ArrayList<String>();
        Set<String> seen = new HashSet<String>();
        if (subCards != null) {
            for (String subCard : subCards) {
                if (subCard != null && !words(subCard).isEmpty() && seen.add(subCard.trim().toLowerCase(Locale.ROOT))) {
                    out.add(subCard.trim());
                }
            }
        }
        return out;
    }

    /** The terms not yet among {@code present} (case does not matter), in order. */
    public static List<String> missing(List<String> terms, Collection<String> present) {
        Set<String> have = new HashSet<String>();
        if (present != null) {
            for (String term : present) {
                if (term != null) {
                    have.add(term.trim().toLowerCase(Locale.ROOT));
                }
            }
        }
        List<String> out = new ArrayList<String>();
        for (String term : terms) {
            if (have.add(term.trim().toLowerCase(Locale.ROOT))) {
                out.add(term);
            }
        }
        return out;
    }

    /**
     * The chat line at submit that says once how the plan takes the exclusion cards, or {@code null} when there
     * are none.
     *
     * @param cards  the titles of the exclusion cards ({@link Found#getCards})
     * @param listed their sub-cards that are on the blacklist now
     */
    public static String submitLine(boolean german, List<String> cards, List<String> listed) {
        if (cards == null || cards.isEmpty()) {
            return null;
        }
        boolean one = cards.size() == 1;
        StringBuilder line = new StringBuilder();
        if (german) {
            line.append("Der Suchplan behandelt ").append(one ? "die Karte " : "die Karten ")
                    .append(quoted(cards, "„", "“"))
                    .append(" als das, was die Mission ausschließt, nicht als Thema: keine Suche, keine Abdeckungsprüfung, ")
                    .append("keine Primärquelle.");
            if (listed != null && !listed.isEmpty()) {
                line.append(" Ihre Unterkarten stehen auf der Sperrliste: ")
                        .append(join(listed)).append('.');
            }
        } else {
            line.append("The search plan treats the card").append(one ? " " : "s ").append(quoted(cards, "\"", "\""))
                    .append(" as what the mission excludes, not as a theme: no search, no coverage check, ")
                    .append("no primary source.");
            if (listed != null && !listed.isEmpty()) {
                line.append(one ? " Its" : " Their").append(" sub-cards are on the blacklist: ").append(join(listed))
                        .append('.');
            }
        }
        return line.toString();
    }

    /**
     * Whether the words mark an exclusion title: {@code TRUE} when an exclusion word stands among words that only
     * speak about the book, {@code FALSE} when a word speaks of a subject, {@code null} when there are only such
     * book words or none.
     */
    static Boolean marks(List<String> words) {
        boolean marked = false;
        for (int i = 0; i < words.size(); i++) {
            String word = words.get(i);
            if (MARKS.contains(word)) {
                marked = true;
            } else if (NEGATIONS.contains(word)) {
                int next = i + 1;
                boolean book = false;
                while (next < words.size() && FILLER.contains(words.get(next))
                        && !NEGATED.contains(words.get(next))) {
                    book |= BOOK_WORDS.contains(words.get(next));
                    next++;
                }
                if (next < words.size() && !NEGATED.contains(words.get(next))) {
                    return Boolean.FALSE; // "nicht genehmigte Anlagen"
                }
                if (next == words.size() && !book) {
                    return Boolean.FALSE; // a bare "Nicht", "Nicht hier", "Keine Hinweise"
                }
                marked = true; // "nicht Teil", "nicht im Buch", "not covered here"
                i = next;
            } else if ("out".equals(word) && "of".equals(at(words, i + 1)) && "scope".equals(at(words, i + 2))) {
                marked = true;
                i += 2;
            } else if (("beyond".equals(word) || "outside".equals(word)) && "scope".equals(at(words, i + 1))) {
                marked = true; // "Beyond scope"; "Beyond the Book" is a closing chapter
                i += 1;
            } else if (("beyond".equals(word) || "outside".equals(word))
                    && ("the".equals(at(words, i + 1)) || "this".equals(at(words, i + 1)))
                    && "scope".equals(at(words, i + 2))) {
                marked = true;
                i += 2;
            } else if (!FILLER.contains(word) && !isNumber(word)) {
                return Boolean.FALSE;
            }
        }
        if (marked && announcesOnlyItems(words)) {
            return Boolean.FALSE; // "The following are not covered:" lists what a policy leaves out, "The following topics" the book
        }
        return marked ? Boolean.TRUE : null;
    }

    /** "folgende"/"following" with no word of the book, its topics or what only a book does ("behandelt") beside it. */
    private static boolean announcesOnlyItems(List<String> words) {
        boolean following = false;
        for (String word : words) {
            if (word.startsWith("folgend") || "following".equals(word)) {
                following = true;
            } else if (BOOK_WORDS.contains(word) || BOOK_VERBS.contains(word) && !"treated".equals(word)
                    || "themen".equals(word) || "thema".equals(word)
                    || "topics".equals(word) || "topic".equals(word) || "punkte".equals(word)
                    || "bereiche".equals(word) || "aspekte".equals(word) || "inhalte".equals(word)
                    || "areas".equals(word) || "aspects".equals(word)) {
                return false;
            }
        }
        return following;
    }

    /**
     * Where a title's head ends and how long the mark is: a colon, an opening bracket, a dash between spaces or
     * a long dash, or a slash between spaces; {@code null} when none.
     */
    private static int[] cut(String title) {
        int[] best = null;
        for (String mark : new String[]{":", "(", "[", " – ", " — ", " - ", "–", "—", " / "}) {
            int at = title.indexOf(mark);
            if (at > 0 && (best == null || at < best[0])) {
                best = new int[]{at, mark.length()};
            }
        }
        return best;
    }

    private static boolean isNumber(String word) {
        if (ROMAN.contains(word)) {
            return true;
        }
        for (int i = 0; i < word.length(); i++) {
            if (!Character.isDigit(word.charAt(i))) {
                return false;
            }
        }
        return !word.isEmpty();
    }

    /** The labels of a sub-card element: a plain item or the keys of an object of cards. */
    private static List<String> labelsOf(JsonElement element) {
        List<String> labels = new ArrayList<String>();
        if (element.isJsonPrimitive()) {
            String label = element.getAsString().trim();
            if (!label.isEmpty()) {
                labels.add(label);
            }
        } else if (element.isJsonObject()) {
            for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                String label = entry.getKey().trim();
                if (!label.isEmpty() && entry.getValue().isJsonArray()) {
                    labels.add(label);
                }
            }
        }
        return labels;
    }

    private static void collectAll(JsonArray level, Set<String> names) {
        for (JsonElement element : level) {
            if (element.isJsonPrimitive()) {
                String label = element.getAsString().trim();
                if (!label.isEmpty()) {
                    names.add(label.toLowerCase(Locale.ROOT));
                }
            } else if (element.isJsonObject()) {
                for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
                    if (entry.getValue().isJsonArray()) {
                        names.add(entry.getKey().trim().toLowerCase(Locale.ROOT));
                        collectAll(entry.getValue().getAsJsonArray(), names);
                    }
                }
            }
        }
    }

    private static JsonArray concept(String document) {
        try {
            JsonElement root = JsonParser.parseString(document == null ? "" : document);
            if (root != null && root.isJsonObject()) {
                JsonElement concept = ((JsonObject) root).get("concept");
                if (concept != null && concept.isJsonArray()) {
                    return concept.getAsJsonArray();
                }
            }
        } catch (RuntimeException unreadable) {
            // an unreadable document has no cards
        }
        return new JsonArray();
    }

    /** English contractions read as words: "doesn't" is "does not", "What's" is "What is". */
    private static final Pattern[] CONTRACTIONS = {
            Pattern.compile("(?iu)\\bwon['’]t\\b"), Pattern.compile("(?iu)\\bcan['’]t\\b"),
            Pattern.compile("(?iu)\\bcannot\\b"), Pattern.compile("(?iu)(\\p{L})n['’]t\\b"),
            Pattern.compile("(?iu)['’]s\\b"), Pattern.compile("(?iu)['’]re\\b"), Pattern.compile("(?iu)['’]ll\\b"),
            Pattern.compile("(?iu)['’]ve\\b"), Pattern.compile("(?iu)['’]d\\b")};
    private static final String[] EXPANSIONS = {"will not", "can not", "can not", "$1 not", " is", " are", " will",
            " have", " would"};

    /** The lower-case words of a text: runs of letters and digits, English contractions spelled out. */
    static List<String> words(String text) {
        String spelled = text;
        for (int i = 0; i < CONTRACTIONS.length; i++) {
            spelled = CONTRACTIONS[i].matcher(spelled).replaceAll(EXPANSIONS[i]);
        }
        List<String> words = new ArrayList<String>();
        StringBuilder word = new StringBuilder();
        String lower = spelled.toLowerCase(Locale.ROOT);
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                word.append(c);
            } else if (word.length() > 0) {
                words.add(word.toString());
                word.setLength(0);
            }
        }
        if (word.length() > 0) {
            words.add(word.toString());
        }
        return words;
    }

    /** A lower-case word with umlauts and ß spelled plain, so endings and spellings meet: "Kriegsschaden". */
    static String fold(String word) {
        return word.replace("ä", "a").replace("ö", "o").replace("ü", "u").replace("ß", "ss");
    }

    private static String quoted(List<String> names, String open, String close) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            out.append(i == 0 ? "" : ", ").append(open).append(names.get(i)).append(close);
        }
        return out.toString();
    }

    private static String join(List<String> names) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            out.append(i == 0 ? "" : ", ").append(names.get(i));
        }
        return out.toString();
    }
}
