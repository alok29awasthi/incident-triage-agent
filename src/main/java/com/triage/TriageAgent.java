package com.triage;

import com.triage.tools.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.*;

import static com.triage.tools.DiagnosticTool.param;

/**
 * The agent. The whole "agentic" part is the loop in investigate():
 *
 *   1. Send the alert + tool definitions to the LLM.
 *   2. The LLM answers with either a tool request ("run search_logs with from=..., to=...") or submit_report.
 *   3. We run the requested tool in Java and send the output back.
 *   4. Repeat until it submits a report, or until the tool-call cap is hit.
 *   5. Verify the report: every cited log line must really exist in the logs.
 */
@Service
public class TriageAgent {

    private static final Logger log = LoggerFactory.getLogger(TriageAgent.class);

    static final List<String> CATEGORIES = List.of(
            "DB_CONNECTION_LEAK", "DB_LOCK_CONTENTION", "SLOW_QUERY", "BAD_TIMEOUT_CONFIG", "RATE_LIMIT_MISCONFIG",
            "THREAD_POOL_EXHAUSTION", "RETRY_STORM", "DOWNSTREAM_FAILURE", "CACHE_FAILURE", "MEMORY_LEAK",
            "BAD_DEPLOY", "CONFIG_ERROR", "DNS_FAILURE", "TLS_CERT_EXPIRED", "DISK_FULL");

    private static final String SYSTEM_PROMPT = """
            You are an on-call SRE investigating a production incident in a microservice system.
            Use the diagnostic tools to find the root cause. All tools are read-only.

            Rules:
            - You may use at most %d diagnostic tool calls in total. Plan them and do not repeat a call.
            - Only conclude from evidence you actually saw in tool output. Never invent log lines.
            - If a log search returns nothing, widen the time window instead of guessing.
            - The time in the alert is when the page fired; the problem may have started earlier.
            - Always call search_logs at least once before submitting: the report is rejected without log evidence.
            - Finish by calling submit_report exactly once.
            - In "evidence", copy 1-4 supporting lines from search_logs output exactly as they appeared
              (full line, including the timestamp). SQL, health or commit output does not count as evidence.
            - Use status INCONCLUSIVE when the evidence points to two or more different causes with no way
              to tell which one is primary, or when there is no clear evidence at all. A wrong confident
              answer is worse than escalating to a human.

            Pick the most specific category:
            DB_CONNECTION_LEAK (connections taken and never returned, pool exhausted), DB_LOCK_CONTENTION
            (queries blocked by locks held by another transaction), SLOW_QUERY (individual queries slow, e.g.
            missing index), BAD_TIMEOUT_CONFIG (a timeout value set wrong), RATE_LIMIT_MISCONFIG (a rate limit set
            wrong rejects real traffic), THREAD_POOL_EXHAUSTION (request threads used up), RETRY_STORM (aggressive
            retries multiply load), DOWNSTREAM_FAILURE (a dependency is down or returning 5xx), CACHE_FAILURE (cache
            unavailable, load falls through to the DB), MEMORY_LEAK (heap grows until GC thrash or OOM), BAD_DEPLOY
            (a code bug in new code throws exceptions), CONFIG_ERROR (invalid config stops the service starting),
            DNS_FAILURE, TLS_CERT_EXPIRED, DISK_FULL.
            """;

    private final LlmClient llm;
    private final int maxToolCalls;

    public TriageAgent(LlmClient llm, @Value("${triage.max-tool-calls}") int maxToolCalls) {
        this.llm = llm;
        this.maxToolCalls = maxToolCalls;
    }

    @SuppressWarnings("unchecked")
    public TriageResult investigate(Scenario scenario) throws Exception {
        // The four read-only tools, each looking at this scenario's data
        Map<String, DiagnosticTool> tools = new LinkedHashMap<>();
        for (DiagnosticTool t : List.of(new LogSearchTool(scenario), new SqlDiagnosticTool(scenario),
                                        new GitDiffTool(scenario), new HealthCheckTool(scenario))) {
            tools.put(t.name(), t);
        }
        List<Map<String, Object>> toolDefinitions = new ArrayList<>();
        tools.values().forEach(t -> toolDefinitions.add(t.definition()));
        toolDefinitions.add(submitReportTool());

        // The conversation: a plain list of messages that grows every round
        List<Map<String, Object>> conversation = new ArrayList<>();
        conversation.add(Map.of("role", "system", "content", SYSTEM_PROMPT.formatted(maxToolCalls)));
        conversation.add(Map.of("role", "user", "content",
                "ALERT: " + scenario.alert() + "\nKnown services: " + String.join(", ", scenario.health().keySet())));

        int toolCalls = 0;
        boolean reminded = false;
        List<String> steps = new ArrayList<>();

        while (true) { // ends because every round returns, uses up capped tool calls, or uses the one reminder
            Map<String, Object> reply = llm.chat(conversation, toolDefinitions);
            conversation.add(reply); // keep the LLM's reply in the history

            List<Map<String, Object>> requests = (List<Map<String, Object>>) reply.get("tool_calls");
            if (requests == null || requests.isEmpty()) {
                // The model answered in plain text instead of calling a tool. Remind it once, then give up.
                if (reminded) {
                    return TriageResult.inconclusive(scenario.id(), "The model stopped without submitting a report.", toolCalls, steps);
                }
                reminded = true;
                conversation.add(Map.of("role", "user", "content", "Call submit_report now with your conclusion."));
                continue;
            }

            for (Map<String, Object> request : requests) {
                String name = (String) ((Map<String, Object>) request.get("function")).get("name");
                Map<String, Object> input = LlmClient.arguments(request);

                if (name.equals("submit_report")) {
                    return verify(scenario, input, toolCalls, steps);
                }
                // Guardrail: hard cap on tool calls
                if (toolCalls >= maxToolCalls) {
                    return TriageResult.inconclusive(scenario.id(),
                            "Hit the limit of " + maxToolCalls + " tool calls without a conclusion.", toolCalls, steps);
                }
                toolCalls++;
                steps.add(toolCalls + ". " + name + " " + input);
                log.info("[{}] step {}: {} {}", scenario.id(), toolCalls, name, input);

                String output;
                try {
                    DiagnosticTool tool = tools.get(name);
                    if (tool == null) throw new IllegalArgumentException("unknown tool " + name);
                    output = tool.run(input);
                } catch (Exception e) { // bad input, rejected SQL, bad regex... the LLM sees the error and can retry
                    output = "Tool error: " + e;
                }
                conversation.add(Map.of("role", "tool", "tool_call_id", String.valueOf(request.get("id")), "content", output));
            }
            if (toolCalls >= maxToolCalls) {
                conversation.add(Map.of("role", "user", "content",
                        "You have used all " + maxToolCalls + " tool calls. Call submit_report now."));
            }
        }
    }

    /** Verification: keep only evidence lines that really exist in the logs. No real evidence -> escalate. */
    @SuppressWarnings("unchecked")
    TriageResult verify(Scenario scenario, Map<String, Object> report, int toolCalls, List<String> steps) {
        List<String> cited = (List<String>) report.getOrDefault("evidence", List.of());
        List<String> verified = new ArrayList<>();
        List<String> bad = new ArrayList<>();
        for (String line : cited) {
            String text = line.trim();
            boolean exists = text.length() >= 20 && scenario.logs().stream().anyMatch(l -> l.contains(text));
            (exists ? verified : bad).add(text);
        }

        String status = (String) report.get("status");
        String category = (String) report.get("category");
        if (!"RESOLVED".equals(status)) {
            return TriageResult.inconclusive(scenario.id(), String.valueOf(report.get("root_cause")), toolCalls, steps);
        }
        if (!CATEGORIES.contains(category)) {
            return TriageResult.inconclusive(scenario.id(), "The report used an unknown category: " + category, toolCalls, steps);
        }
        if (verified.isEmpty()) {
            return TriageResult.inconclusive(scenario.id(), "The report cited no log lines that exist.", toolCalls, steps);
        }
        return new TriageResult(scenario.id(), "RESOLVED", category,
                (String) report.get("root_cause"), verified, bad, toolCalls, steps);
    }

    /** The "final answer" tool. Making the answer a tool call gives us structured JSON instead of free text. */
    private static Map<String, Object> submitReportTool() {
        return DiagnosticTool.define("submit_report",
                "Submit the final root-cause report. Call exactly once, at the end.",
                Map.of("status", Map.of("type", "string", "enum", List.of("RESOLVED", "INCONCLUSIVE")),
                       "category", Map.of("type", "string", "enum", CATEGORIES),
                       "root_cause", param("string", "2-4 sentences: what broke, why, and the evidence"),
                       "evidence", Map.of("type", "array", "items", Map.of("type", "string"),
                                          "description", "Supporting log lines, copied exactly")),
                "status", "category", "root_cause", "evidence");
    }
}
