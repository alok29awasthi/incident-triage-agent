package com.triage.tools;

import com.triage.Scenario;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.triage.tools.DiagnosticTool.param;

/** Tool 1: search log lines inside a time window, optionally filtered by a regex. */
public class LogSearchTool implements DiagnosticTool {

    private static final int MAX_LINES = 30;          // noisy logs get cut off, the agent is told to narrow down
    private static final int MAX_PATTERN_LENGTH = 100; // regex guardrail

    private final List<String> logs;

    public LogSearchTool(Scenario scenario) {
        this.logs = scenario.logs();
    }

    @Override
    public Map<String, Object> definition() {
        return DiagnosticTool.define("search_logs",
                "Search application logs between two timestamps (ISO-8601, e.g. 2026-12-01T14:05:00). "
                        + "Optionally filter with a Java regex such as 'ERROR|Exception'. Returns at most " + MAX_LINES + " lines.",
                Map.of("from", param("string", "Window start, e.g. 2026-12-01T14:00:00"),
                       "to", param("string", "Window end, e.g. 2026-12-01T14:15:00"),
                       "pattern", param("string", "Optional regex filter, max " + MAX_PATTERN_LENGTH + " characters")),
                "from", "to");
    }

    @Override
    public String run(Map<String, Object> input) {
        LocalDateTime from = LocalDateTime.parse((String) input.get("from"));
        LocalDateTime to = LocalDateTime.parse((String) input.get("to"));
        Pattern filter = compileSafely((String) input.get("pattern"));

        List<String> hits = logs.stream()
                .filter(line -> {
                    LocalDateTime time = LocalDateTime.parse(line.substring(0, 19)); // every line starts with a timestamp
                    return !time.isBefore(from) && !time.isAfter(to);
                })
                .filter(line -> filter == null || filter.matcher(line).find())
                .toList();

        // Failure handling: empty result -> tell the agent to widen the window instead of guessing
        if (hits.isEmpty()) {
            return "No log lines found between " + from + " and " + to
                    + ". Widen the time window (for example start 30 minutes earlier) or loosen the pattern.";
        }
        // Failure handling: noisy result -> show the first lines and ask the agent to narrow down
        if (hits.size() > MAX_LINES) {
            return String.join("\n", hits.subList(0, MAX_LINES))
                    + "\n... " + (hits.size() - MAX_LINES) + " more lines not shown. Narrow the window or add a pattern such as 'ERROR'.";
        }
        return String.join("\n", hits);
    }

    private static Pattern compileSafely(String pattern) {
        if (pattern == null || pattern.isBlank()) return null;
        if (pattern.length() > MAX_PATTERN_LENGTH) {
            throw new IllegalArgumentException("Pattern rejected: longer than " + MAX_PATTERN_LENGTH + " characters.");
        }
        return Pattern.compile(pattern); // an invalid regex throws, and the agent sees the error
    }
}
