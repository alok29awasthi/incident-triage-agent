package com.triage;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.util.*;

/**
 * One simulated incident, loaded from src/main/resources/scenarios/NN-name.json.
 * It holds everything the four tools can "see": logs, database state, commits, health.
 */
public record Scenario(
        String id,
        String alert,                       // what the on-call engineer was paged with
        List<String> logs,                  // "2026-12-01T14:05:12 checkout-service ERROR ..."
        List<Map<String, Object>> activeQueries,   // rows for the active_queries table
        List<Map<String, Object>> connectionPool,  // rows for the connection_pool table
        List<Map<String, Object>> commits,         // sha, time, author, service, message, diff
        Map<String, String> health,                // service -> "UP latency=40ms"
        String expectedCategory                    // the right answer, used only by the evaluation
) {

    /** Loads every scenario file, sorted by id. */
    public static Map<String, Scenario> loadAll() {
        ObjectMapper json = new ObjectMapper();
        Map<String, Scenario> all = new TreeMap<>();
        try {
            for (Resource file : new PathMatchingResourcePatternResolver().getResources("classpath:scenarios/*.json")) {
                Scenario s = json.readValue(file.getInputStream(), Scenario.class);
                all.put(s.id(), s);
            }
        } catch (IOException e) {
            throw new IllegalStateException("Could not load scenarios", e);
        }
        return all;
    }
}
