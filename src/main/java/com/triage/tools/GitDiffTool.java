package com.triage.tools;

import com.triage.Scenario;

import java.util.List;
import java.util.Map;

import static com.triage.tools.DiagnosticTool.param;

/** Tool 3: show recent commits (message + diff), optionally only for one service. */
public class GitDiffTool implements DiagnosticTool {

    private final List<Map<String, Object>> commits;

    public GitDiffTool(Scenario scenario) {
        this.commits = scenario.commits();
    }

    @Override
    public Map<String, Object> definition() {
        return DiagnosticTool.define("recent_commits",
                "List commits deployed in the last 24 hours with their diffs. Optionally filter by service name.",
                Map.of("service", param("string", "Optional service name, e.g. checkout-service")));
    }

    @Override
    public String run(Map<String, Object> input) {
        String service = (String) input.get("service");
        List<String> shown = commits.stream()
                .filter(c -> service == null || service.isBlank() || service.equals(c.get("service")))
                .map(c -> "commit " + c.get("sha") + "  " + c.get("time") + "  " + c.get("author") + "  [" + c.get("service") + "]\n"
                        + "    " + c.get("message") + "\n" + c.get("diff"))
                .toList();
        return shown.isEmpty() ? "No commits in the last 24 hours" + (service == null ? "." : " for " + service + ".")
                               : String.join("\n\n", shown);
    }
}
