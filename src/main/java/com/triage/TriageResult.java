package com.triage;

import java.util.List;

/** What the agent hands back after an investigation. */
public record TriageResult(
        String scenarioId,
        String status,              // RESOLVED or INCONCLUSIVE
        String category,            // e.g. DB_CONNECTION_LEAK
        String rootCause,           // one-paragraph human summary
        List<String> evidence,      // log lines the agent cited that really exist in the logs
        List<String> badCitations,  // cited lines that do NOT exist (hallucinated) -> removed
        int toolCalls,              // how many diagnostic tools it used
        List<String> steps          // trace: which tool was called with what input
) {
    public static TriageResult inconclusive(String scenarioId, String reason, int toolCalls, List<String> steps) {
        return new TriageResult(scenarioId, "INCONCLUSIVE", "ESCALATE_TO_HUMAN",
                "Inconclusive - escalate to human. " + reason, List.of(), List.of(), toolCalls, steps);
    }
}
