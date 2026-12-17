package com.triage.tools;

import com.triage.Scenario;

import java.util.Map;

import static com.triage.tools.DiagnosticTool.param;

/** Tool 4: ping a service's health endpoint (simulated: the answer comes from the scenario file). */
public class HealthCheckTool implements DiagnosticTool {

    private final Map<String, String> health;

    public HealthCheckTool(Scenario scenario) {
        this.health = scenario.health();
    }

    @Override
    public Map<String, Object> definition() {
        return DiagnosticTool.define("health_check",
                "Ping a service's /health endpoint. Returns status and latency.",
                Map.of("service", param("string", "Service name, e.g. payment-service")),
                "service");
    }

    @Override
    public String run(Map<String, Object> input) {
        String service = (String) input.get("service");
        String result = health.get(service);
        return result != null ? service + ": " + result
                              : "Unknown service '" + service + "'. Known services: " + String.join(", ", health.keySet());
    }
}
