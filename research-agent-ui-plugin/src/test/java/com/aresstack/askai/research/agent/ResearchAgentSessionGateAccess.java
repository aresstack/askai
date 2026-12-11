package com.aresstack.askai.research.agent;

/** Test access to the package-private gate line of plan PR 14. */
public final class ResearchAgentSessionGateAccess {
    private ResearchAgentSessionGateAccess() {
    }

    public static String gate(java.util.List<String> uncovered) {
        return ResearchAgentSession.gateCoverageText(uncovered);
    }

    public static String gate(java.util.List<String> uncovered, int pendingQueries,
                              java.util.List<String> unsearched) {
        return ResearchAgentSession.gateCoverageText(uncovered, pendingQueries, unsearched);
    }

    public static String gate(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                              int stayedThinAfter, int pendingQueries, java.util.List<String> unsearched) {
        return ResearchAgentSession.gateCoverageText(uncovered, thin, stayedThinAfter, pendingQueries, unsearched);
    }

    /** The gate message the session shows from the plan's outcome. */
    public static String gate(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                              int pendingQueries) {
        return ResearchAgentSession.gateCoverageText(outcome, pendingQueries);
    }

    /** The gate message after an ended follow-up research of the book run. */
    public static String afterGaps(com.aresstack.askai.research.bookrun.FollowUpSearches.Recorded record,
                                   String basis,
                                   java.util.Collection<com.aresstack.askai.research.plan.SearchPlanEntry> entries,
                                   com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome, int pending,
                                   int held) {
        return ResearchAgentSession.bookGapGateText(record, basis, entries, outcome, pending, held);
    }

    /** The chat line for a held-back search of a follow-up research that ended later. */
    public static String lateLine(String question, com.aresstack.askai.research.plan.SearchPlanEntry.Status status,
                                  int sources) {
        return ResearchAgentSession.bookGapLateLine(question, status, sources);
    }
}
