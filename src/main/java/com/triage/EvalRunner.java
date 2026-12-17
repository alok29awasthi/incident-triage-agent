package com.triage;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Quality evaluation. Start the app with --eval to run the agent on all 20 scenarios
 * (or --eval=05 to run only scenarios whose id starts with 05), then print and save a score table.
 *
 * Metrics:
 *   - Root-cause accuracy: right category, or INCONCLUSIVE where the scenario is designed to be inconclusive
 *   - Citation precision: share of cited log lines that really exist in the logs
 *   - Average steps: tool calls per investigation
 */
@Component
public class EvalRunner implements ApplicationRunner {

    private final TriageAgent agent;
    private final ApplicationContext context;

    public EvalRunner(TriageAgent agent, ApplicationContext context) {
        this.agent = agent;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!args.containsOption("eval")) return; // normal start: just run the REST API
        String filter = args.getOptionValues("eval").isEmpty() ? "" : args.getOptionValues("eval").get(0);

        List<String> rows = new ArrayList<>();
        int total = 0, correct = 0, totalSteps = 0, cited = 0, verified = 0;

        for (Scenario scenario : Scenario.loadAll().values()) {
            if (!scenario.id().startsWith(filter)) continue;
            total++;
            String got;
            int steps = 0;
            boolean ok;
            String why = "";
            try {
                TriageResult r = agent.investigate(scenario);
                got = r.status().equals("RESOLVED") ? r.category() : "INCONCLUSIVE";
                ok = got.equals(scenario.expectedCategory());
                steps = r.toolCalls();
                cited += r.evidence().size() + r.badCitations().size();
                verified += r.evidence().size();
                why = r.rootCause();
            } catch (Exception e) {
                got = "ERROR: " + e.getMessage();
                ok = false;
            }
            if (ok) correct++;
            totalSteps += steps;
            String row = "| %s | %s | %s | %d | %s |".formatted(scenario.id(), scenario.expectedCategory(), got, steps, ok ? "PASS" : "FAIL");
            rows.add(row);
            System.out.println(row);
            if (!ok) System.out.println("    why: " + why);
        }

        String report = String.join("\n",
                "# Evaluation results", "",
                "| Scenario | Expected | Agent said | Steps | Result |",
                "|---|---|---|---|---|",
                String.join("\n", rows), "",
                "- Root-cause accuracy: %d/%d (%.0f%%)".formatted(correct, total, 100.0 * correct / Math.max(total, 1)),
                "- Citation precision: %d/%d cited log lines exist (%.0f%%)".formatted(verified, cited, 100.0 * verified / Math.max(cited, 1)),
                "- Average steps to resolution: %.1f tool calls".formatted((double) totalSteps / Math.max(total, 1)), "");
        System.out.println("\n" + report);
        Files.writeString(Path.of("eval-results.md"), report);
        System.out.println("Saved to eval-results.md");

        System.exit(SpringApplication.exit(context, () -> 0)); // eval mode: exit when done instead of serving HTTP
    }
}
