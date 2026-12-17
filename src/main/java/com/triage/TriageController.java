package com.triage;

import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;
import java.util.Set;

import static org.springframework.http.HttpStatus.NOT_FOUND;

/**
 *   GET  /scenarios           -> list the 20 incident ids
 *   POST /triage/{scenarioId} -> run the agent on one incident, get the root-cause report as JSON
 */
@RestController
public class TriageController {

    private final TriageAgent agent;
    private final Map<String, Scenario> scenarios = Scenario.loadAll();

    public TriageController(TriageAgent agent) {
        this.agent = agent;
    }

    @GetMapping("/scenarios")
    public Set<String> list() {
        return scenarios.keySet();
    }

    @PostMapping("/triage/{scenarioId}")
    public TriageResult triage(@PathVariable String scenarioId) throws Exception {
        Scenario scenario = scenarios.get(scenarioId);
        if (scenario == null) throw new ResponseStatusException(NOT_FOUND, "Unknown scenario " + scenarioId);
        return agent.investigate(scenario);
    }
}
