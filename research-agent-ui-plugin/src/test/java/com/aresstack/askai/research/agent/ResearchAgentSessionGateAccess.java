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

    /** The gate message in German or English, with every reading of the plan and the follow-up research. */
    public static String gate(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                              java.util.List<String> unchecked, int stayedThinAfter, int pendingQueries,
                              int pendingFollowUp, java.util.List<String> unsearched, boolean afterFollowUp,
                              boolean german) {
        return gate(uncovered, thin, unchecked, stayedThinAfter, pendingQueries, pendingFollowUp, unsearched,
                afterFollowUp, false, german);
    }

    /** The gate message, also naming what the last cycle check found as from before the follow-up research. */
    public static String gate(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                              java.util.List<String> unchecked, int stayedThinAfter, int pendingQueries,
                              int pendingFollowUp, java.util.List<String> unsearched, boolean afterFollowUp,
                              boolean checkBefore, boolean german) {
        return ResearchAgentSession.gateCoverageText(uncovered, thin, unchecked, stayedThinAfter, pendingQueries,
                pendingFollowUp, unsearched, afterFollowUp, checkBefore, german);
    }

    /** The gate message with every input, the phase's source limit among them. */
    public static String gate(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                              java.util.List<String> unchecked, int stayedThinAfter, int pendingQueries,
                              int pendingFollowUp, java.util.List<String> unsearched, boolean afterFollowUp,
                              com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore before,
                              boolean capReached, boolean german) {
        return ResearchAgentSession.gateCoverageText(uncovered, thin, unchecked, stayedThinAfter, pendingQueries,
                pendingFollowUp, unsearched, afterFollowUp, before, capReached, german);
    }

    /** The gate message the session shows from the plan's outcome in the session's language. */
    public static String gate(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                              int pendingPlan, int pendingFollowUp, boolean german) {
        return ResearchAgentSession.gateCoverageText(outcome, pendingPlan, pendingFollowUp, german);
    }

    /** The same with the follow-up research's searches its source limit holds back. */
    public static String gate(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                              int pendingPlan, int pendingFollowUp, int heldFollowUp, boolean german) {
        return ResearchAgentSession.gateCoverageText(outcome, pendingPlan, pendingFollowUp, heldFollowUp, german);
    }

    /** The line that closes the plan's bubble when the plan ends, in German or English. */
    public static String planSummary(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                                     boolean german) {
        return ResearchAgentSession.planProgressSummary(outcome, german);
    }

    /**
     * What the session hands the search plan of a failed planned search: the runtime's reason token the mapper
     * keeps, or the event's text without one.
     */
    public static String planEventDetail(com.aresstack.askai.research.backend.ResearchBackendEvent event) {
        return ResearchAgentSession.planEventDetail(event);
    }

    /** The plan's activity line of a search event in the bubble, in German or English. */
    public static String planActivityLine(com.aresstack.askai.research.backend.ResearchBackendEvent event,
                                          boolean german) {
        return ResearchAgentSession.planActivityLine(event, german);
    }

    /** Why a page worker's suggested search was dropped, in German for the plan's bubble. */
    public static String teamRejectionGerman(String reason) {
        return ResearchAgentSession.teamRejectionGerman(reason);
    }

    /** The chat line of the queries the search hygiene turned away, in German or English. */
    public static String planRejectedLine(java.util.Map<String, String> rejected, boolean german) {
        return ResearchAgentSession.planRejectedLine(rejected, german);
    }

    /** The gate message the session shows from the plan's outcome (English). */
    public static String gate(com.aresstack.askai.research.plan.SearchPlanQueue.Outcome outcome,
                              int pendingQueries) {
        return ResearchAgentSession.gateCoverageText(outcome, pendingQueries);
    }

    /**
     * The gate message with every input and the follow-up research's searches its source limit holds back
     * ({@code heldFollowUp}, counted among {@code pendingFollowUp}).
     */
    public static String gate(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                              java.util.List<String> unchecked, int stayedThinAfter, int pendingQueries,
                              int pendingFollowUp, int heldFollowUp, java.util.List<String> unsearched,
                              boolean afterFollowUp, com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore before,
                              boolean capReached, boolean german) {
        return ResearchAgentSession.gateCoverageText(uncovered, thin, unchecked, stayedThinAfter, pendingQueries,
                pendingFollowUp, heldFollowUp, unsearched, afterFollowUp, before, capReached, german);
    }

    /**
     * The gate message with every input and the uncovered nodes of which no primary source was read
     * ({@code noPrimary}, named apart from the nodes without sources).
     */
    public static String gate(java.util.List<String> uncovered, java.util.Map<String, String> thin,
                              java.util.List<String> unchecked, java.util.List<String> noPrimary, int stayedThinAfter,
                              int pendingQueries, java.util.List<String> unsearched, boolean german) {
        return ResearchAgentSession.gateCoverageText(uncovered, thin, unchecked, noPrimary, stayedThinAfter,
                pendingQueries, 0, 0, unsearched, false,
                com.aresstack.askai.research.plan.SearchPlanQueue.CheckBefore.NONE, false, german);
    }

    /** The chat line for a held-back search of a follow-up research that ended later. */
    public static String lateLine(String question, com.aresstack.askai.research.plan.SearchPlanEntry.Status status,
                                  String note, int sources, boolean counted) {
        return ResearchAgentSession.bookGapLateLine(question, status, note, sources, counted);
    }
}
