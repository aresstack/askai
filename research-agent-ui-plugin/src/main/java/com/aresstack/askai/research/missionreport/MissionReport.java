package com.aresstack.askai.research.missionreport;

import com.aresstack.askai.research.memory.QuestionEvidence;
import com.aresstack.askai.research.memory.ResearchQuestion;
import com.aresstack.askai.research.memory.ResearchTopic;
import com.aresstack.askai.research.sentencecheck.SentenceVerdict.Verdict;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The mission report (component 18): what the stored data and the text of the book hold, listed against the mission.
 * Every concept topic with its fate and its covered sentences, every topic the research found with its fate and the
 * reason, every question with its direct evidence, leads or "Kein Beleg gefunden", the open contradictions, the kinds
 * of sources the text cites, and the length asked for and written.
 * <p>
 * A topic counts as treated ("behandelt") only with at least one sentence of the text that the sentence check
 * (component 11) judged GEDECKT and that cites a passage linked to the topic; a heading alone does not count. The
 * report lists; it never says that the book or the research is done, and it judges nothing. The user releases the
 * book, not the report. Built by {@link MissionCheck}, without a language model.
 */
public final class MissionReport {

    /** Sentences by the sentence check's verdict. */
    public static final class Counts {
        private int sentences;
        private int covered;
        private int partial;
        private int notCovered;
        private int unchecked;
        private int uncited;

        void add(Verdict verdict, boolean cited) {
            sentences++;
            if (!cited) {
                uncited++;
            } else if (verdict == Verdict.GEDECKT) {
                covered++;
            } else if (verdict == Verdict.TEILWEISE) {
                partial++;
            } else if (verdict == Verdict.NICHT_GEDECKT) {
                notCovered++;
            } else {
                unchecked++;
            }
        }

        public int getSentences() {
            return sentences;
        }

        public int getCovered() {
            return covered;
        }

        public int getPartial() {
            return partial;
        }

        public int getNotCovered() {
            return notCovered;
        }

        /** Cited sentences without a verdict on every passage they cite (or with a failed check). */
        public int getUnchecked() {
            return unchecked;
        }

        /** Sentences without a marker that names a passage. */
        public int getUncited() {
            return uncited;
        }

        JsonObject toJson() {
            JsonObject json = new JsonObject();
            json.addProperty("saetze", sentences);
            json.addProperty("gedeckt", covered);
            json.addProperty("teilweise", partial);
            json.addProperty("nichtGedeckt", notCovered);
            json.addProperty("nichtGeprueft", unchecked);
            json.addProperty("ohneQuellenangabe", uncited);
            return json;
        }

        String describe() {
            StringBuilder out = new StringBuilder(number(sentences)).append(sentences == 1 ? " Satz" : " Sätze");
            if (sentences == 0) {
                return out.toString();
            }
            out.append(": ").append(number(covered)).append(" gedeckt, ").append(number(partial))
                    .append(" teilweise, ").append(number(notCovered)).append(" nicht gedeckt, ")
                    .append(number(unchecked)).append(" nicht geprüft");
            if (uncited > 0) {
                out.append(", ").append(number(uncited)).append(" ohne Quellenangabe");
            }
            return out.toString();
        }
    }

    /** One section of the text: the words it was written for and has, and its sentences. */
    public static final class SectionLine {
        private final String sectionId;
        private final String title;
        private final int targetWords;
        private final int writtenWords;
        private final Counts counts;

        SectionLine(String sectionId, String title, int targetWords, int writtenWords, Counts counts) {
            this.sectionId = sectionId;
            this.title = title;
            this.targetWords = targetWords;
            this.writtenWords = writtenWords;
            this.counts = counts;
        }

        public String getSectionId() {
            return sectionId;
        }

        public String getTitle() {
            return title;
        }

        public int getTargetWords() {
            return targetWords;
        }

        public int getWrittenWords() {
            return writtenWords;
        }

        public Counts getCounts() {
            return counts;
        }
    }

    /** One topic: its fate in the section plan, its fence, its evidence and the sentences linked to it. */
    public static final class TopicLine {
        private final ResearchTopic topic;
        private final Placement placement;
        private final String sectionTitle;
        private final int questions;
        private final int direct;
        private final int leads;
        private final int sources;
        private final int findings;
        private final Counts counts;

        TopicLine(ResearchTopic topic, Placement placement, String sectionTitle, int questions, int direct, int leads,
                  int sources, int findings, Counts counts) {
            this.topic = topic;
            this.placement = placement;
            this.sectionTitle = sectionTitle;
            this.questions = questions;
            this.direct = direct;
            this.leads = leads;
            this.sources = sources;
            this.findings = findings;
            this.counts = counts;
        }

        public ResearchTopic getTopic() {
            return topic;
        }

        /** The fate the section plan gave the topic, {@code null} when it names none. */
        public Placement getPlacement() {
            return placement;
        }

        /** The title of the placement's section, its id when the text has no such section; empty without one. */
        public String getSectionTitle() {
            return sectionTitle;
        }

        public int getQuestions() {
            return questions;
        }

        public int getDirect() {
            return direct;
        }

        public int getLeads() {
            return leads;
        }

        public int getSources() {
            return sources;
        }

        public int getFindings() {
            return findings;
        }

        /** The cited sentences of the text linked to the topic. */
        public Counts getCounts() {
            return counts;
        }

        /** At least one sentence of the text linked to the topic is covered. */
        public boolean isTreated() {
            return counts.getCovered() > 0;
        }
    }

    /** One question: what the memory holds for it and the sentences of the text that cite its evidence. */
    public static final class QuestionLine {
        private final QuestionEvidence evidence;
        private final String topicName;
        private final int citedSentences;
        private final int coveredSentences;
        private final String sectionId;
        private final String sectionTitle;

        QuestionLine(QuestionEvidence evidence, String topicName, int citedSentences, int coveredSentences) {
            this(evidence, topicName, citedSentences, coveredSentences, "", "");
        }

        QuestionLine(QuestionEvidence evidence, String topicName, int citedSentences, int coveredSentences,
                     String sectionId, String sectionTitle) {
            this.evidence = evidence;
            this.topicName = topicName;
            this.citedSentences = citedSentences;
            this.coveredSentences = coveredSentences;
            this.sectionId = sectionId;
            this.sectionTitle = sectionTitle;
        }

        public QuestionEvidence getEvidence() {
            return evidence;
        }

        public ResearchQuestion getQuestion() {
            return evidence.getQuestion();
        }

        public String getTopicName() {
            return topicName;
        }

        /**
         * The section the plan gave the question, when the report counts by sections
         * ({@link MissionCheck#questionSections}); {@code ""} when it does not or the plan has none for it.
         */
        public String getSectionId() {
            return sectionId;
        }

        /** The title of {@link #getSectionId()}; {@code ""} without one. */
        public String getSectionTitle() {
            return sectionTitle;
        }

        /**
         * Sentences that cite a direct evidence or a lead of the question: of its section when it has one
         * ({@link #getSectionId()}), else of the whole text.
         */
        public int getCitedSentences() {
            return citedSentences;
        }

        /** Those of them the sentence check judged GEDECKT. */
        public int getCoveredSentences() {
            return coveredSentences;
        }
    }

    /** One open contradiction between two passages on a question or a topic. */
    public static final class ContradictionLine {
        private final MissionCheck.ContradictionRecord record;
        private final String scopeName;

        ContradictionLine(MissionCheck.ContradictionRecord record, String scopeName) {
            this.record = record;
            this.scopeName = scopeName;
        }

        public MissionCheck.ContradictionRecord getRecord() {
            return record;
        }

        /** The question's text or the topic's name, the id when the memory does not know it. */
        public String getScopeName() {
            return scopeName;
        }
    }

    /** A cited passage whose claim a sentence states as a fact, with what the source rating says of its source. */
    public static final class FactSource {
        private final int marker;
        private final String passageId;
        private final String sourceId;
        private final String address;
        private final String kind;

        FactSource(int marker, String passageId, String sourceId, String address, String kind) {
            this.marker = marker;
            this.passageId = passageId;
            this.sourceId = sourceId;
            this.address = address;
            this.kind = kind;
        }

        /** The marker of the section that cites the passage. */
        public int getMarker() {
            return marker;
        }

        public String getPassageId() {
            return passageId;
        }

        public String getSourceId() {
            return sourceId;
        }

        /** The address of the source as the rating read it; empty when no rating gave one. */
        public String getAddress() {
            return address;
        }

        /** The kind of the source as the run rated it; {@link MissionCheck#UNRATED} without a rating. */
        public String getKind() {
            return kind;
        }
    }

    /**
     * A sentence that states a claim of a maker, trader or association as a fact, as the sentence check judged it:
     * the report counts these ({@link #getStatedAsFact()}), and lists each where it counts it.
     */
    public static final class FactLine {
        private final String sectionId;
        private final String sectionTitle;
        private final String sentence;
        private final Verdict verdict;
        private final List<FactSource> sources;

        FactLine(String sectionId, String sectionTitle, String sentence, Verdict verdict, List<FactSource> sources) {
            this.sectionId = sectionId;
            this.sectionTitle = sectionTitle;
            this.sentence = sentence;
            this.verdict = verdict;
            this.sources = Collections.unmodifiableList(new ArrayList<FactSource>(sources));
        }

        public String getSectionId() {
            return sectionId;
        }

        /** The title of the section, its id when it has none. */
        public String getSectionTitle() {
            return sectionTitle;
        }

        /** The sentence as the check judged it, with the markers of its section. */
        public String getSentence() {
            return sentence;
        }

        /** The sentence check's verdict, {@code null} when it is not checked against every passage it cites. */
        public Verdict getVerdict() {
            return verdict;
        }

        /**
         * The cited passages whose claim the sentence states as a fact; empty when the sentence check's finding does
         * not say which ({@link SentenceLookup.State#getStatedAsFactBy()}).
         */
        public List<FactSource> getSources() {
            return sources;
        }
    }

    /**
     * Where the printed book holds a sentence of the text. The book is made of the text by an export that numbers
     * the sources through the whole book, leaves out sentences the check found not covered and may rename a speaker,
     * so a sentence of the report can read otherwise there, or not stand there at all.
     */
    public static final class BookPlace {
        private final String section;
        private final boolean printed;
        private final String sentence;

        private BookPlace(String section, boolean printed, String sentence) {
            this.section = section == null ? "" : section;
            this.printed = printed;
            this.sentence = sentence == null ? "" : sentence;
        }

        /**
         * @param section  the number and heading the book prints the section with: {@code 2.1 „Heading“}
         * @param sentence the sentence as the book prints it, with the book's numbers
         */
        public static BookPlace printed(String section, String sentence) {
            return new BookPlace(section, true, sentence);
        }

        /** The book prints the sentence, but not in a form that was found word for word. */
        public static BookPlace notFound(String section) {
            return new BookPlace(section, true, "");
        }

        /** The book leaves the sentence out; {@code section} is where it would have stood, empty for nowhere. */
        public static BookPlace notPrinted(String section) {
            return new BookPlace(section, false, "");
        }

        /** The number and heading of the section in the book, empty when the book prints no part of the section. */
        public String getSection() {
            return section;
        }

        public boolean isPrinted() {
            return printed;
        }

        /** The sentence as the book prints it; empty when it does not print it or it was not found word for word. */
        public String getSentence() {
            return sentence;
        }
    }

    /** Where the printed book holds the sentences and the sources of the text. */
    public interface BookPlaces {
        /** Where the book holds a sentence of a section, the sentence as the text holds it; never {@code null}. */
        BookPlace placeOf(String sectionId, String sentence);

        /** The number the book gives a source in its list, 0 when the book cites it nowhere. */
        int numberOf(String sourceId);
    }

    /** How the report is read: what a run that writes a whole book in one go told {@link MissionCheck}. */
    static final class Reading {
        static final Reading DEFAULT = new Reading(Collections.<String>emptyList(), false, false, false);

        private final List<String> headings;
        private final boolean bySections;
        private final boolean withoutConcept;
        private final boolean lastRound;

        Reading(List<String> headings, boolean bySections, boolean withoutConcept, boolean lastRound) {
            this.headings = Collections.unmodifiableList(new ArrayList<String>(headings));
            this.bySections = bySections;
            this.withoutConcept = withoutConcept;
            this.lastRound = lastRound;
        }
    }

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm 'Uhr'",
            Locale.GERMANY);
    /** A marker of the text and the blanks before it: {@code  [3]}, {@code  [1, 4]}. */
    private static final Pattern MARKER = Pattern.compile("\\s*\\[\\d{1,3}(?:\\s*[,;]\\s*\\d{1,3})*\\]");

    private final long timeMillis;
    private final int requestedMinWords;
    private final int requestedMaxWords;
    private final int writtenWords;
    private final List<SectionLine> sections;
    private final Counts sentences;
    private final int statedAsFact;
    private final int foreignRuleUnmarked;
    private final int unknownMarkers;
    private final List<TopicLine> conceptTopics;
    private final List<TopicLine> foundTopics;
    private final List<String> unknownPlacements;
    private final List<QuestionLine> questions;
    private final List<ContradictionLine> openContradictions;
    private final Map<String, Integer> contradictionStates;
    private final boolean contradictionsChecked;
    private final int citations;
    private final Map<String, Integer> citationsByKind;
    private final Map<String, Integer> citationsByJurisdiction;
    private final int citedSources;
    private final Reading reading;
    private final List<FactLine> statedAsFactLines;

    MissionReport(long timeMillis, int requestedMinWords, int requestedMaxWords, int writtenWords,
                  List<SectionLine> sections, Counts sentences, int statedAsFact, int foreignRuleUnmarked,
                  int unknownMarkers, List<TopicLine> conceptTopics, List<TopicLine> foundTopics,
                  List<String> unknownPlacements, List<QuestionLine> questions,
                  List<ContradictionLine> openContradictions, Map<String, Integer> contradictionStates,
                  boolean contradictionsChecked, int citations, Map<String, Integer> citationsByKind,
                  Map<String, Integer> citationsByJurisdiction, int citedSources) {
        this(timeMillis, requestedMinWords, requestedMaxWords, writtenWords, sections, sentences, statedAsFact,
                foreignRuleUnmarked, unknownMarkers, conceptTopics, foundTopics, unknownPlacements, questions,
                openContradictions, contradictionStates, contradictionsChecked, citations, citationsByKind,
                citationsByJurisdiction, citedSources, Reading.DEFAULT);
    }

    MissionReport(long timeMillis, int requestedMinWords, int requestedMaxWords, int writtenWords,
                  List<SectionLine> sections, Counts sentences, int statedAsFact, int foreignRuleUnmarked,
                  int unknownMarkers, List<TopicLine> conceptTopics, List<TopicLine> foundTopics,
                  List<String> unknownPlacements, List<QuestionLine> questions,
                  List<ContradictionLine> openContradictions, Map<String, Integer> contradictionStates,
                  boolean contradictionsChecked, int citations, Map<String, Integer> citationsByKind,
                  Map<String, Integer> citationsByJurisdiction, int citedSources, Reading reading) {
        this(timeMillis, requestedMinWords, requestedMaxWords, writtenWords, sections, sentences, statedAsFact,
                foreignRuleUnmarked, unknownMarkers, conceptTopics, foundTopics, unknownPlacements, questions,
                openContradictions, contradictionStates, contradictionsChecked, citations, citationsByKind,
                citationsByJurisdiction, citedSources, reading, Collections.<FactLine>emptyList());
    }

    /** @param statedAsFactLines the sentences {@code statedAsFact} counts, one line each, in the order of the text */
    MissionReport(long timeMillis, int requestedMinWords, int requestedMaxWords, int writtenWords,
                  List<SectionLine> sections, Counts sentences, int statedAsFact, int foreignRuleUnmarked,
                  int unknownMarkers, List<TopicLine> conceptTopics, List<TopicLine> foundTopics,
                  List<String> unknownPlacements, List<QuestionLine> questions,
                  List<ContradictionLine> openContradictions, Map<String, Integer> contradictionStates,
                  boolean contradictionsChecked, int citations, Map<String, Integer> citationsByKind,
                  Map<String, Integer> citationsByJurisdiction, int citedSources, Reading reading,
                  List<FactLine> statedAsFactLines) {
        this.statedAsFactLines = Collections.unmodifiableList(new ArrayList<FactLine>(statedAsFactLines));
        this.reading = reading == null ? Reading.DEFAULT : reading;
        this.timeMillis = timeMillis;
        this.requestedMinWords = requestedMinWords;
        this.requestedMaxWords = requestedMaxWords;
        this.writtenWords = writtenWords;
        this.sections = Collections.unmodifiableList(new ArrayList<SectionLine>(sections));
        this.sentences = sentences;
        this.statedAsFact = statedAsFact;
        this.foreignRuleUnmarked = foreignRuleUnmarked;
        this.unknownMarkers = unknownMarkers;
        this.conceptTopics = Collections.unmodifiableList(new ArrayList<TopicLine>(conceptTopics));
        this.foundTopics = Collections.unmodifiableList(new ArrayList<TopicLine>(foundTopics));
        this.unknownPlacements = Collections.unmodifiableList(new ArrayList<String>(unknownPlacements));
        this.questions = Collections.unmodifiableList(new ArrayList<QuestionLine>(questions));
        this.openContradictions = Collections.unmodifiableList(new ArrayList<ContradictionLine>(openContradictions));
        this.contradictionStates = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(contradictionStates));
        this.contradictionsChecked = contradictionsChecked;
        this.citations = citations;
        this.citationsByKind = Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(citationsByKind));
        this.citationsByJurisdiction = Collections.unmodifiableMap(
                new LinkedHashMap<String, Integer>(citationsByJurisdiction));
        this.citedSources = citedSources;
    }

    public long getTimeMillis() {
        return timeMillis;
    }

    /** The fewest words the mission asks for, 0 when it names no length. */
    public int getRequestedMinWords() {
        return requestedMinWords;
    }

    /** The most words the mission asks for, 0 when it names no length. */
    public int getRequestedMaxWords() {
        return requestedMaxWords;
    }

    /** The words of the text, markers not counted. */
    public int getWrittenWords() {
        return writtenWords;
    }

    public List<SectionLine> getSections() {
        return sections;
    }

    /** Every sentence of the text. */
    public Counts getSentences() {
        return sentences;
    }

    /** Sentences that state a claim of a maker, trader or association as a fact. */
    public int getStatedAsFact() {
        return statedAsFact;
    }

    /**
     * The sentences {@link #getStatedAsFact()} counts, one line each, as the sentence check judged them and in the
     * order of the text.
     */
    public List<FactLine> getStatedAsFactLines() {
        return statedAsFactLines;
    }

    /** Sentences that give a rule of another legal space without saying where it holds. */
    public int getForeignRuleUnmarked() {
        return foreignRuleUnmarked;
    }

    /** Markers of the text whose section names no passage for them. */
    public int getUnknownMarkers() {
        return unknownMarkers;
    }

    public List<TopicLine> getConceptTopics() {
        return conceptTopics;
    }

    public List<TopicLine> getFoundTopics() {
        return foundTopics;
    }

    /** Topic ids the section plan names that the memory does not know. */
    public List<String> getUnknownPlacements() {
        return unknownPlacements;
    }

    public List<QuestionLine> getQuestions() {
        return questions;
    }

    public List<ContradictionLine> getOpenContradictions() {
        return openContradictions;
    }

    /** The contradictions that are no longer open or never were, by state or verdict. */
    public Map<String, Integer> getContradictionStates() {
        return contradictionStates;
    }

    /** Whether the contradiction check delivered anything at all (an empty list counts). */
    public boolean isContradictionsChecked() {
        return contradictionsChecked;
    }

    /** The sentence and passage pairs the markers of the text name. */
    public int getCitations() {
        return citations;
    }

    /** {@link #getCitations()} by the source's kind; {@link MissionCheck#UNRATED} for a source without a rating. */
    public Map<String, Integer> getCitationsByKind() {
        return citationsByKind;
    }

    public Map<String, Integer> getCitationsByJurisdiction() {
        return citationsByJurisdiction;
    }

    /** The different sources the text cites. */
    public int getCitedSources() {
        return citedSources;
    }

    /** The names of the topics that only head others (the chapters of an outline), see {@link MissionCheck#headings}. */
    public List<String> getHeadings() {
        return reading.headings;
    }

    /** Whether questions and placed topics count the sentences of their own section only. */
    public boolean isCountedBySections() {
        return reading.bySections;
    }

    // ------------------------------------------------------------------------------------------------- text

    /** The report as a plain German text, dated in the given zone. */
    public String text(ZoneId zone) {
        return text(zone, null);
    }

    /**
     * The report as a plain German text, dated in the given zone; each sentence it lists as a claim stated as a fact
     * says where the printed book holds it.
     *
     * @param book where the book holds the sentences and sources of the text; {@code null} for a text without a book
     */
    public String text(ZoneId zone, BookPlaces book) {
        StringBuilder out = new StringBuilder();
        out.append("Auftragsabgleich vom ").append(DATE.format(Instant.ofEpochMilli(timeMillis).atZone(zone)))
                .append("\n\n");
        out.append("Dieser Bericht listet, was gespeichert ist und was im Text steht. Er bewertet nicht; die Freigabe "
                + "des Buchs liegt beim Nutzer.\n");
        out.append("„Behandelt“ heißt: mindestens ein Satz im Text, den der Satzprüfer als gedeckt beurteilt hat und "
                + "der eine Passage des Themas zitiert. Eine Überschrift allein zählt nicht.\n");
        if (reading.bySections) {
            out.append("Gezählt wird je Frage und je Thema im eigenen Abschnitt: Zitiert ein anderer Abschnitt dieselbe "
                    + "Passage, zählt das dort, nicht hier.\n");
        }

        out.append("\nLänge\n");
        out.append("  Verlangt: ").append(requested()).append(". Geschrieben: ").append(number(writtenWords))
                .append(" Wörter in ").append(number(sections.size()))
                .append(sections.size() == 1 ? " Abschnitt.\n" : " Abschnitten.\n");
        for (SectionLine section : sections) {
            out.append("  ").append(quoted(section.getTitle().isEmpty() ? section.getSectionId() : section.getTitle()))
                    .append(": ");
            if (section.getTargetWords() > 0) {
                out.append("Ziel ").append(number(section.getTargetWords())).append(" Wörter, ");
            }
            out.append("geschrieben ").append(number(section.getWrittenWords())).append("; ")
                    .append(section.getCounts().describe()).append('\n');
        }

        out.append("\nSätze\n");
        out.append("  ").append(sentences.describe()).append(".\n");
        out.append("  Aussagen von Herstellern, Händlern oder Verbänden als Tatsache wiedergegeben: ")
                .append(number(statedAsFact)).append(". Regeln eines anderen Rechtsraums ohne Angabe, wo sie gelten: ")
                .append(number(foreignRuleUnmarked)).append(".\n");
        appendStatedAsFact(out, book);
        if (unknownMarkers > 0) {
            out.append("  Quellenangaben ohne Passage: ").append(number(unknownMarkers)).append(".\n");
        }

        if (!reading.withoutConcept || !conceptTopics.isEmpty()) {
            out.append("\nThemen des Konzepts (").append(number(conceptTopics.size())).append(")\n");
            appendTopics(out, conceptTopics);
        }
        out.append(reading.withoutConcept ? "\nThemen (" : "\nNeu gefundene Themen (")
                .append(number(foundTopics.size())).append(")\n");
        if (!reading.headings.isEmpty()) {
            List<String> names = new ArrayList<String>();
            for (String name : reading.headings) {
                names.add(quoted(name));
            }
            out.append("  Kapitel der Gliederung (").append(number(names.size())).append("): ")
                    .append(String.join(", ", names)).append(names.size() == 1
                            ? ". Es ist die Überschrift über seinen Abschnitten und kein eigenes Thema.\n"
                            : ". Sie sind Überschriften über ihren Abschnitten und keine eigenen Themen.\n");
        }
        appendTopics(out, foundTopics);
        if (!unknownPlacements.isEmpty()) {
            out.append("  Der Abschnittsplan nennt ").append(number(unknownPlacements.size()))
                    .append(unknownPlacements.size() == 1 ? " Thema, das" : " Themen, die")
                    .append(" das Gedächtnis nicht kennt: ").append(String.join(", ", unknownPlacements)).append(".\n");
        }

        out.append("\nFragen (").append(number(questions.size())).append(")\n");
        for (QuestionLine line : questions) {
            ResearchQuestion question = line.getQuestion();
            QuestionEvidence evidence = line.getEvidence();
            out.append("  ").append(question.getId()).append(' ').append(question.getText());
            if (!line.getTopicName().isEmpty()) {
                out.append(" [").append(line.getTopicName()).append(']');
            }
            if (question.getState() == ResearchQuestion.State.ZURUECKGESTELLT) {
                out.append(" (zurückgestellt)");
            }
            out.append(": ").append(evidence.summary());
            if (evidence.getDirectCount() == 0 && evidence.getLeadCount() == 0) {
                out.append(" (").append(number(evidence.getJudgedPassages()))
                        .append(evidence.getJudgedPassages() == 1 ? " Passage geprüft)" : " Passagen geprüft)");
            }
            out.append(!reading.bySections ? ". Im Text zitiert: "
                    : line.getSectionId().isEmpty() ? ". Ohne Abschnitt im Plan; im Text zitiert: "
                    : ". Im Abschnitt " + quoted(line.getSectionTitle()) + " zitiert: ")
                    .append(number(line.getCitedSentences()))
                    .append(line.getCitedSentences() == 1 ? " Satz" : " Sätze");
            if (line.getCitedSentences() > 0) {
                out.append(", davon ").append(number(line.getCoveredSentences())).append(" gedeckt");
            }
            out.append('.');
            if (evidence.getErrors() > 0 && reading.lastRound) {
                out.append(" Fehler bei ").append(number(evidence.getErrors()))
                        .append(evidence.getErrors() == 1 ? " Passage" : " Passagen")
                        .append(": Die Belegprüfung gab für sie kein Urteil.");
            } else if (evidence.getErrors() > 0) {
                out.append(" Fehler bei ").append(number(evidence.getErrors()))
                        .append(evidence.getErrors() == 1 ? " Passage, sie wird" : " Passagen, sie werden")
                        .append(" erneut geprüft.");
            }
            out.append('\n');
        }

        out.append("\nOffene Widersprüche (").append(number(openContradictions.size())).append(")\n");
        if (!contradictionsChecked) {
            out.append("  Keine Widerspruchsprüfung gespeichert.\n");
        } else if (openContradictions.isEmpty()) {
            out.append("  Keine offenen Widersprüche gespeichert.\n");
        }
        for (ContradictionLine line : openContradictions) {
            MissionCheck.ContradictionRecord record = line.getRecord();
            out.append("  ").append("THEMA".equals(record.getScope()) ? "Thema " : "Frage ")
                    .append(quoted(line.getScopeName())).append(": ").append(record.getSourceA()).append(" und ")
                    .append(record.getSourceB()).append(" (")
                    .append("UNKLAR".equals(record.getVerdict()) ? "unklar" : "Widerspruch").append(")\n");
        }
        if (!contradictionStates.isEmpty()) {
            out.append("  Sonst: ");
            List<String> parts = new ArrayList<String>();
            for (Map.Entry<String, Integer> entry : contradictionStates.entrySet()) {
                parts.add(stateName(entry.getKey()) + " " + number(entry.getValue()));
            }
            out.append(String.join(", ", parts)).append(".\n");
        }

        out.append("\nQuellenarten im Text\n");
        out.append("  ").append(number(citations)).append(citations == 1 ? " Quellenangabe" : " Quellenangaben")
                .append(" aus ").append(number(citedSources)).append(citedSources == 1 ? " Quelle" : " Quellen");
        out.append(citations == 0 ? ".\n" : ": " + shares(citationsByKind) + ".\n");
        if (!citationsByJurisdiction.isEmpty()) {
            out.append("  Rechtsraum: ").append(shares(citationsByJurisdiction)).append(".\n");
        }
        return out.toString();
    }

    /**
     * The sentences counted as claims stated as a fact, each as the check judged it (without the markers of its
     * section, which mean nothing to a reader of the book), the sources of the claims, and where the book holds it.
     */
    private void appendStatedAsFact(StringBuilder out, BookPlaces book) {
        if (statedAsFactLines.isEmpty()) {
            return;
        }
        out.append(book == null ? "  Die als Tatsache wiedergegebenen Sätze (wie geprüft):\n"
                : "  Die als Tatsache wiedergegebenen Sätze (wie geprüft; Fundstelle im Buch):\n");
        for (FactLine line : statedAsFactLines) {
            out.append("  - ").append(quoted(line.getSectionTitle())).append(": ")
                    .append(MARKER.matcher(line.getSentence()).replaceAll("").trim()).append('\n');
            List<String> names = new ArrayList<String>();
            List<String> seen = new ArrayList<String>();
            for (FactSource source : line.getSources()) {
                String id = source.getSourceId().isEmpty() ? "passage:" + source.getPassageId() : source.getSourceId();
                if (seen.contains(id)) {
                    continue; // two passages of one source: the source once
                }
                seen.add(id);
                int number = book == null || source.getSourceId().isEmpty() ? 0 : book.numberOf(source.getSourceId());
                String name = !source.getAddress().isEmpty() ? source.getAddress()
                        : !source.getSourceId().isEmpty() ? source.getSourceId() : "Passage " + source.getPassageId();
                names.add((number > 0 ? "[" + number + "] " : "") + name + " (" + source.getKind() + ")");
            }
            out.append(names.size() > 1 ? "    Quellen: " : "    Quelle: ")
                    .append(names.isEmpty() ? "nicht angegeben" : String.join("; ", names)).append('\n');
            if (book == null) {
                continue;
            }
            BookPlace place = book.placeOf(line.getSectionId(), line.getSentence());
            if (place == null || (place.isPrinted() && place.getSentence().isEmpty())) {
                out.append("    im Buch nicht wörtlich gefunden").append(place == null || place.getSection().isEmpty()
                        ? "" : " (Abschnitt " + place.getSection() + ")").append('\n');
            } else if (place.isPrinted()) {
                out.append(place.getSection().isEmpty() ? "    im Buch: " : "    im Buch " + place.getSection() + ": ")
                        .append(place.getSentence()).append('\n');
            } else {
                out.append("    nicht im Buch gedruckt (nicht gedeckt oder mit einem nicht gedeckten Satz "
                        + "entfernt)\n");
            }
        }
    }

    private void appendTopics(StringBuilder out, List<TopicLine> topics) {
        for (TopicLine line : topics) {
            ResearchTopic topic = line.getTopic();
            Counts counts = line.getCounts();
            out.append("  ").append(topic.getName()).append(": ");
            if (line.isTreated()) {
                out.append("behandelt, ").append(number(counts.getCovered()))
                        .append(counts.getCovered() == 1 ? " gedeckter Satz" : " gedeckte Sätze");
            } else {
                out.append("nicht behandelt, kein gedeckter Satz");
            }
            out.append(" (").append(number(counts.getPartial())).append(" teilweise, ")
                    .append(number(counts.getNotCovered())).append(" nicht gedeckt, ")
                    .append(number(counts.getUnchecked())).append(" nicht geprüft). ");
            out.append(fate(line)).append(". ");
            if (topic.getOrigin() == ResearchTopic.Origin.GEFUNDEN) {
                out.append("Zaun: ").append(fence(topic)).append(". ");
                if (!topic.getMergedFrom().isEmpty()) {
                    out.append("Zusammengeführt aus ").append(number(topic.getMergedFrom().size() + 1))
                            .append(" Vorschlägen. ");
                }
                out.append("Fundstellen: ").append(number(line.getFindings())).append(". ");
            }
            out.append(number(line.getQuestions())).append(line.getQuestions() == 1 ? " Frage; " : " Fragen; ");
            if (line.getDirect() == 0 && line.getLeads() == 0) {
                out.append(QuestionEvidence.LABEL_NONE);
            } else {
                out.append(QuestionEvidence.LABEL_DIRECT).append(": ").append(number(line.getDirect()));
                if (line.getDirect() > 0) {
                    out.append(" (").append(number(line.getSources()))
                            .append(line.getSources() == 1 ? " Quelle)" : " Quellen)");
                }
                out.append(" · ").append(QuestionEvidence.LABEL_LEAD).append(": ").append(number(line.getLeads()));
            }
            out.append(".\n");
        }
    }

    static String fate(TopicLine line) {
        Placement placement = line.getPlacement();
        ResearchTopic topic = line.getTopic();
        if (placement == null) {
            if (topic.getFence() == ResearchTopic.Fence.AUSSEN) {
                return "Nicht im Buch: außerhalb des Weidezauns" + reason(topic.getFenceReason());
            }
            if (topic.getFence() == ResearchTopic.Fence.UNKLAR) {
                return "Nicht im Buch: Zugehörigkeit unklar, wartet auf eine Entscheidung"
                        + reason(topic.getFenceReason());
            }
            return "Kein Verbleib im Abschnittsplan vermerkt";
        }
        switch (placement.getFate()) {
            case EIGENER_ABSCHNITT:
                return "Eigener Abschnitt " + quoted(line.getSectionTitle());
            case AUFGEGANGEN_IN:
                return "Aufgegangen in " + quoted(line.getSectionTitle()) + reason(placement.getReason());
            default:
                return "Nicht aufgenommen: " + placement.getReason();
        }
    }

    private static String fence(ResearchTopic topic) {
        switch (topic.getFence()) {
            case INNEN:
                return "innen";
            case AUSSEN:
                return "außen";
            case UNKLAR:
                return "unklar";
            default:
                return "ungeprüft";
        }
    }

    private static String reason(String reason) {
        return reason == null || reason.trim().isEmpty() ? "" : " (" + reason.trim() + ")";
    }

    private static String stateName(String state) {
        switch (state) {
            case "IM_TEXT_DARGESTELLT":
                return "im Text dargestellt";
            case "VOM_NUTZER_ENTSCHIEDEN":
                return "vom Nutzer entschieden";
            case "VEREINBAR":
                return "vereinbar";
            case "UNBEURTEILT":
                return "nicht beurteilt";
            default:
                return state.toLowerCase(Locale.ROOT);
        }
    }

    private String requested() {
        if (requestedMinWords <= 0 && requestedMaxWords <= 0) {
            return "keine Länge angegeben";
        }
        if (requestedMinWords > 0 && requestedMaxWords > 0 && requestedMinWords != requestedMaxWords) {
            return number(requestedMinWords) + " bis " + number(requestedMaxWords) + " Wörter";
        }
        return number(Math.max(requestedMinWords, requestedMaxWords)) + " Wörter";
    }

    private String shares(Map<String, Integer> counts) {
        int total = 0;
        for (int count : counts.values()) {
            total += count;
        }
        List<String> parts = new ArrayList<String>();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            long percent = total == 0 ? 0 : Math.round(entry.getValue() * 100.0 / total);
            parts.add(entry.getKey() + " " + number(entry.getValue()) + " (" + percent + " %)");
        }
        return String.join(", ", parts);
    }

    static String number(int value) {
        return String.format(Locale.GERMANY, "%,d", value);
    }

    private static String quoted(String text) {
        return "„" + text + "“";
    }

    // ------------------------------------------------------------------------------------------------- JSON

    /** The report as JSON: ids, names, question texts and counts, no sentence and no passage text. */
    public JsonObject toJson() {
        JsonObject json = new JsonObject();
        json.addProperty("zeit", timeMillis);
        JsonObject length = new JsonObject();
        length.addProperty("verlangtMin", requestedMinWords);
        length.addProperty("verlangtMax", requestedMaxWords);
        length.addProperty("geschrieben", writtenWords);
        JsonArray sectionArray = new JsonArray();
        for (SectionLine section : sections) {
            JsonObject s = section.getCounts().toJson();
            s.addProperty("abschnitt", section.getSectionId());
            s.addProperty("titel", section.getTitle());
            s.addProperty("zielWoerter", section.getTargetWords());
            s.addProperty("woerter", section.getWrittenWords());
            sectionArray.add(s);
        }
        length.add("abschnitte", sectionArray);
        json.add("laenge", length);
        JsonObject sentenceJson = sentences.toJson();
        sentenceJson.addProperty("alsTatsache", statedAsFact);
        sentenceJson.addProperty("fremdeRegelOhneAngabe", foreignRuleUnmarked);
        sentenceJson.addProperty("quellenangabenOhnePassage", unknownMarkers);
        json.add("saetze", sentenceJson);
        json.add("konzeptThemen", topicsJson(conceptTopics));
        json.add("gefundeneThemen", topicsJson(foundTopics));
        if (!reading.headings.isEmpty()) {
            JsonArray headingArray = new JsonArray();
            for (String name : reading.headings) {
                headingArray.add(name);
            }
            json.add("kapitelDerGliederung", headingArray);
        }
        JsonArray unknown = new JsonArray();
        for (String id : unknownPlacements) {
            unknown.add(id);
        }
        json.add("unbekannteThemenImPlan", unknown);
        JsonArray questionArray = new JsonArray();
        for (QuestionLine line : questions) {
            QuestionEvidence evidence = line.getEvidence();
            JsonObject q = new JsonObject();
            q.addProperty("frage", line.getQuestion().getId());
            q.addProperty("text", line.getQuestion().getText());
            q.addProperty("thema", line.getQuestion().getTopicId());
            q.addProperty("herkunft", line.getQuestion().getOrigin().name());
            q.addProperty("zustand", line.getQuestion().getState().name());
            q.addProperty("stand", evidence.getDirectCount() > 0 ? "BELEGT"
                    : evidence.getLeadCount() > 0 ? "HINWEIS" : "KEIN_BELEG");
            for (Map.Entry<String, Integer> count : evidence.counts().entrySet()) {
                q.addProperty(count.getKey(), count.getValue());
            }
            if (reading.bySections) {
                q.addProperty("abschnitt", line.getSectionId());
            }
            q.addProperty("zitiertInSaetzen", line.getCitedSentences());
            q.addProperty("davonGedeckt", line.getCoveredSentences());
            questionArray.add(q);
        }
        json.add("fragen", questionArray);
        JsonObject contradictions = new JsonObject();
        contradictions.addProperty("geprueft", contradictionsChecked);
        JsonArray open = new JsonArray();
        for (ContradictionLine line : openContradictions) {
            MissionCheck.ContradictionRecord record = line.getRecord();
            JsonObject c = new JsonObject();
            c.addProperty("id", record.getId());
            c.addProperty("bereich", record.getScope());
            c.addProperty("bereichId", record.getScopeId());
            c.addProperty("quelleA", record.getSourceA());
            c.addProperty("quelleB", record.getSourceB());
            c.addProperty("urteil", record.getVerdict());
            open.add(c);
        }
        contradictions.add("offen", open);
        JsonObject states = new JsonObject();
        for (Map.Entry<String, Integer> entry : contradictionStates.entrySet()) {
            states.addProperty(entry.getKey(), entry.getValue());
        }
        contradictions.add("sonst", states);
        json.add("widersprueche", contradictions);
        JsonObject mix = new JsonObject();
        mix.addProperty("quellenangaben", citations);
        mix.addProperty("quellen", citedSources);
        mix.add("jeArt", counts(citationsByKind));
        mix.add("jeRechtsraum", counts(citationsByJurisdiction));
        json.add("quellenarten", mix);
        return json;
    }

    private static JsonArray topicsJson(List<TopicLine> topics) {
        JsonArray array = new JsonArray();
        for (TopicLine line : topics) {
            ResearchTopic topic = line.getTopic();
            JsonObject t = line.getCounts().toJson();
            t.addProperty("thema", topic.getId());
            t.addProperty("name", topic.getName());
            t.addProperty("herkunft", topic.getOrigin().name());
            t.addProperty("zaun", topic.getFence().name());
            t.addProperty("behandelt", line.isTreated());
            Placement placement = line.getPlacement();
            t.addProperty("verbleib", placement == null ? "" : placement.getFate().name());
            t.addProperty("abschnitt", placement == null ? "" : placement.getSectionId());
            t.addProperty("grund", placement == null ? topic.getFenceReason() : placement.getReason());
            t.addProperty("zusammengefuehrt", topic.getMergedFrom().size());
            t.addProperty("fragen", line.getQuestions());
            t.addProperty("direkt", line.getDirect());
            t.addProperty("hinweise", line.getLeads());
            t.addProperty("quellen", line.getSources());
            t.addProperty("fundstellen", line.getFindings());
            array.add(t);
        }
        return array;
    }

    private static JsonObject counts(Map<String, Integer> counts) {
        JsonObject json = new JsonObject();
        for (Map.Entry<String, Integer> entry : counts.entrySet()) {
            json.addProperty(entry.getKey(), entry.getValue());
        }
        return json;
    }
}
