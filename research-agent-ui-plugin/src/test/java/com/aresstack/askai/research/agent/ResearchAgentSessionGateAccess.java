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
}
