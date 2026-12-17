package com.triage;

import com.triage.tools.LogSearchTool;
import com.triage.tools.SqlDiagnosticTool;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Offline tests (no LLM call, no API key needed) for the guardrails and failure handling. */
class GuardrailTest {

    private final Scenario leak = Scenario.loadAll().get("01-db-connection-leak");

    @Test
    void allTwentyScenariosLoad() {
        assertEquals(20, Scenario.loadAll().size());
    }

    @Test
    void sqlToolAllowsSelect() throws Exception {
        String out = new SqlDiagnosticTool(leak).run(Map.of("query", "SELECT service, active, max_size FROM connection_pool"));
        assertTrue(out.contains("checkout-service | 50 | 50"), out);
    }

    @Test
    void sqlToolRegexBlocksWrites() throws Exception {
        SqlDiagnosticTool sql = new SqlDiagnosticTool(leak);
        assertThrows(IllegalArgumentException.class, () -> sql.run(Map.of("query", "DELETE FROM active_queries")));
        assertThrows(IllegalArgumentException.class, () -> sql.run(Map.of("query", "SELECT 1; DROP TABLE connection_pool")));
    }

    @Test
    void databasePermissionsBlockWhatTheRegexMisses() throws Exception {
        // Passes the regex (it is "just a SELECT") but tries to write a file. The SELECT-only DB user stops it.
        SqlDiagnosticTool sql = new SqlDiagnosticTool(leak);
        assertThrows(Exception.class, () -> sql.run(Map.of("query", "SELECT CSVWRITE('leak.csv', 'SELECT 1')")));
    }

    @Test
    void emptyLogSearchTellsAgentToWidenWindow() {
        String out = new LogSearchTool(leak).run(Map.of("from", "2026-12-01T10:00:00", "to", "2026-12-01T10:30:00"));
        assertTrue(out.startsWith("No log lines found"), out);
    }

    @Test
    void noisyLogSearchIsTruncated() {
        Scenario noisy = Scenario.loadAll().get("15-noisy-logs-connection-leak");
        String out = new LogSearchTool(noisy).run(Map.of("from", "2026-12-15T07:00:00", "to", "2026-12-15T07:40:00"));
        assertTrue(out.contains("more lines not shown"), out);
    }

    @Test
    void hallucinatedCitationsAreRemoved() {
        TriageAgent agent = new TriageAgent(null, 6);
        TriageResult r = agent.verify(leak, Map.of(
                "status", "RESOLVED",
                "category", "DB_CONNECTION_LEAK",
                "root_cause", "test",
                "evidence", List.of(
                        "Connection leak detection triggered for conn-17",     // real
                        "ERROR OutOfMemoryError in checkout-service heap dump")), // invented
                3, List.of());
        assertEquals(1, r.evidence().size());
        assertEquals(1, r.badCitations().size());
    }

    @Test
    void reportWithOnlyInventedEvidenceIsEscalated() {
        TriageAgent agent = new TriageAgent(null, 6);
        TriageResult r = agent.verify(leak, Map.of("status", "RESOLVED", "category", "BAD_DEPLOY",
                "root_cause", "test", "evidence", List.of("NullPointerException at Foo.java:12 in checkout")), 2, List.of());
        assertEquals("INCONCLUSIVE", r.status());
    }
}
