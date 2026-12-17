package com.triage.tools;

import com.triage.Scenario;

import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.triage.tools.DiagnosticTool.param;

/**
 * Tool 2: run a read-only SQL query against the database snapshot of the incident.
 * Tables: active_queries (what is running / waiting on locks) and connection_pool (pool usage per service).
 *
 * Two guardrails so the agent can never change data:
 *   Layer 1 - regex: only one SELECT statement, no write keywords.
 *   Layer 2 - the database itself: the agent logs in as user "agent", which only has SELECT permission.
 */
public class SqlDiagnosticTool implements DiagnosticTool {

    private static final Pattern SINGLE_SELECT = Pattern.compile("(?is)^\\s*select\\b[^;]*;?\\s*$");
    private static final Pattern WRITE_WORDS = Pattern.compile(
            "(?i)\\b(insert|update|delete|merge|drop|alter|create|truncate|grant|revoke|call|set|shutdown|script|runscript)\\b");
    private static final int MAX_ROWS = 50;

    private final String url;

    public SqlDiagnosticTool(Scenario scenario) throws SQLException {
        this.url = "jdbc:h2:mem:" + scenario.id();
        // Admin connection: build the snapshot tables, then create the restricted "agent" user.
        // DB_CLOSE_DELAY=-1 keeps the in-memory database alive after this connection closes.
        try (Connection admin = DriverManager.getConnection(url + ";DB_CLOSE_DELAY=-1", "sa", "");
             Statement st = admin.createStatement()) {
            st.execute("DROP ALL OBJECTS");
            st.execute("CREATE TABLE active_queries(pid INT, service VARCHAR, query_text VARCHAR, state VARCHAR, "
                    + "duration_sec INT, waiting_on_lock BOOLEAN, blocked_by_pid INT)");
            st.execute("CREATE TABLE connection_pool(service VARCHAR, active INT, idle INT, max_size INT, pending_requests INT)");
            insertRows(admin, "active_queries", scenario.activeQueries());
            insertRows(admin, "connection_pool", scenario.connectionPool());
            st.execute("CREATE USER IF NOT EXISTS agent PASSWORD 'agent'");
            st.execute("GRANT SELECT ON active_queries, connection_pool TO agent");
        }
    }

    @Override
    public Map<String, Object> definition() {
        return DiagnosticTool.define("run_sql",
                "Run ONE read-only SELECT on the incident database. Tables: "
                        + "active_queries(pid, service, query_text, state, duration_sec, waiting_on_lock, blocked_by_pid) and "
                        + "connection_pool(service, active, idle, max_size, pending_requests). Returns at most " + MAX_ROWS + " rows.",
                Map.of("query", param("string", "A single SELECT statement")),
                "query");
    }

    @Override
    public String run(Map<String, Object> input) throws SQLException {
        String query = (String) input.get("query");

        // Layer 1: regex guardrail
        if (!SINGLE_SELECT.matcher(query).matches() || WRITE_WORDS.matcher(query).find()) {
            throw new IllegalArgumentException("Query rejected: only a single read-only SELECT statement is allowed.");
        }

        // Layer 2: connect as the SELECT-only user
        try (Connection conn = DriverManager.getConnection(url, "agent", "agent");
             Statement st = conn.createStatement()) {
            st.setMaxRows(MAX_ROWS);
            st.setQueryTimeout(5);
            try (ResultSet rs = st.executeQuery(query)) {
                return format(rs);
            }
        }
    }

    /** Turns a result set into simple text: a header line, then one line per row. */
    private static String format(ResultSet rs) throws SQLException {
        int cols = rs.getMetaData().getColumnCount();
        List<String> lines = new ArrayList<>();
        List<String> header = new ArrayList<>();
        for (int i = 1; i <= cols; i++) header.add(rs.getMetaData().getColumnLabel(i).toLowerCase());
        lines.add(String.join(" | ", header));
        while (rs.next()) {
            List<String> row = new ArrayList<>();
            for (int i = 1; i <= cols; i++) row.add(String.valueOf(rs.getObject(i)));
            lines.add(String.join(" | ", row));
        }
        return lines.size() == 1 ? "Query returned 0 rows." : String.join("\n", lines);
    }

    /** Inserts JSON rows (column name -> value) into a table. */
    private static void insertRows(Connection conn, String table, List<Map<String, Object>> rows) throws SQLException {
        for (Map<String, Object> row : rows) {
            List<String> columns = new ArrayList<>(row.keySet());
            String sql = "INSERT INTO " + table + "(" + String.join(",", columns) + ") VALUES ("
                    + String.join(",", columns.stream().map(c -> "?").toList()) + ")";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (int i = 0; i < columns.size(); i++) ps.setObject(i + 1, row.get(columns.get(i)));
                ps.executeUpdate();
            }
        }
    }
}
