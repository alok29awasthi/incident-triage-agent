# Incident Triage Agent (Spring Boot + any LLM)

An on-call triage agent. You give it an alert ("checkout-service p99 latency 8s, 5xx 14%").
It investigates by calling four read-only diagnostic tools, and returns a root-cause report.
Every log line it cites is checked against the real logs.

The microservices are **simulated**: each incident is one JSON file with logs, a database snapshot,
recent commits and health results. 20 incidents are included for evaluation.

## Run it

You need Java 21+ and an LLM. By default it uses **Ollama**, a free model running on your own machine (no key).

```bash
OLLAMA_CONTEXT_LENGTH=16384 ollama serve      # terminal 1: start the local model server
ollama pull qwen3:8b                          # once: download the model (~5 GB)

./mvnw test                                   # offline guardrail tests, no LLM needed
./mvnw spring-boot:run                        # REST API on :8080
curl localhost:8080/scenarios
curl -X POST localhost:8080/triage/01-db-connection-leak
./mvnw spring-boot:run -Dspring-boot.run.arguments=--eval      # all 20 scenarios -> eval-results.md
./mvnw spring-boot:run -Dspring-boot.run.arguments=--eval=05   # just one scenario
```

### Switching the LLM (e.g. to Gemini)

`LlmClient` speaks the "OpenAI-compatible chat completions" format, which Ollama, Gemini, Groq and OpenAI all accept.
So switching provider is configuration only: base URL, model name, API key. No Java changes.

```bash
export GEMINI_API_KEY=...                      # free key from aistudio.google.com/apikey
./mvnw spring-boot:run -Dspring-boot.run.arguments="--eval --spring.profiles.active=gemini"
```

The Gemini settings live in `application-gemini.properties`. Adding another provider = one more properties file.
(`OLLAMA_CONTEXT_LENGTH=16384` matters: a smaller context window would silently cut off long conversations.)

## The files (that's all of it)

```
src/main/java/com/triage/
  TriageAgent.java        <- the agent loop, the 6-call cap, citation verification   (read this first)
  LlmClient.java          <- one HTTP call to the LLM; provider chosen by config
  tools/
    DiagnosticTool.java   <- interface: definition() is sent to the LLM, run() is our Java code
    LogSearchTool.java    <- search logs by time window + regex; handles empty / noisy results
    SqlDiagnosticTool.java<- read-only SQL on an H2 snapshot; two guardrail layers
    GitDiffTool.java      <- recent commits with diffs
    HealthCheckTool.java  <- service health + latency
  Scenario.java           <- loads one incident JSON file
  TriageResult.java       <- the report returned to the user
  TriageController.java   <- REST endpoints
  EvalRunner.java         <- runs the 20 scenarios and scores them
  TriageApplication.java  <- Spring Boot main
src/main/resources/scenarios/   <- 20 incidents (01-db-connection-leak.json ...)
src/test/java/com/triage/GuardrailTest.java  <- offline tests for guardrails
```

## How it works (the 60-second explanation)

```
alert ──► TriageAgent ──► LLM (system prompt + alert + 5 tool definitions)
               ▲                 │
               │                 ▼
               │        "call search_logs(from, to, pattern)"
               │                 │
               └── tool output ◄─┘   Java runs the tool, sends the text back. Repeat.
                                      ...
                        "call submit_report(status, category, root_cause, evidence)"
                                 │
                                 ▼
                    verify(): every evidence line must exist in the logs
                                 │
                                 ▼
                          TriageResult (RESOLVED or INCONCLUSIVE)
```

1. **The LLM never executes anything.** It only *asks* for a tool by name with JSON arguments.
   Our Java code decides whether to run it, runs it, and returns plain text.
2. **The loop** (`TriageAgent.investigate`): send conversation → if the reply asks for tools, run them,
   append results, send again → stop when it calls `submit_report`.
3. **The final answer is a tool call** (`submit_report`) so we get structured JSON
   (status, category from a fixed list, summary, evidence) instead of free text we would have to parse.

## Failure handling: where each one lives

| Problem | What the code does | Where |
|---|---|---|
| Runaway loop / token cost | Hard cap of 6 diagnostic calls. At 6 the agent is told "submit now"; if it asks for another tool, the result is forced to INCONCLUSIVE | `TriageAgent.investigate`, `triage.max-tool-calls` |
| Agent tries to change data | Layer 1: regex allows only one `SELECT`, no write keywords. Layer 2: the agent connects as DB user `agent` that has only `SELECT` permission, so even a sneaky query like `SELECT CSVWRITE(...)` is refused by the database | `SqlDiagnosticTool` |
| Bad or expensive regex | Pattern max 100 chars; invalid regex returns an error the agent can fix | `LogSearchTool.compileSafely` |
| Empty log search | Returns "no lines, widen the window" instead of nothing | `LogSearchTool.run` |
| Noisy log search | Returns the first 30 lines + "N more, narrow the window or filter on ERROR" | `LogSearchTool.run` |
| Tool crashes / bad input | Exception text goes back to the LLM as an error result; it can retry with better input | `TriageAgent` try/catch |
| Model answers in plain text instead of a tool call | One reminder ("call submit_report now"); if it happens again, INCONCLUSIVE | `TriageAgent.investigate` |
| Model invents a category | Anything outside the fixed list becomes INCONCLUSIVE | `TriageAgent.verify` |
| Hallucinated evidence | Cited lines that don't exist in the logs are removed. No real evidence left → INCONCLUSIVE | `TriageAgent.verify` |
| Conflicting evidence | Prompt rule: two plausible causes with no way to pick → `INCONCLUSIVE`, returned as "escalate to human" | system prompt + `verify` |

## Evaluation

`--eval` runs all 20 scenarios and writes `eval-results.md`:

- **Root-cause accuracy**: the category matches the expected one (or INCONCLUSIVE, for the 2 scenarios
  designed to be unanswerable: `17-conflicting-evidence`, `19-no-clear-signal`).
- **Citation precision**: cited log lines that really exist ÷ all cited log lines.
- **Average steps**: tool calls per investigation.

Scenarios that test specific behaviour:
`15` noisy logs (57 lines, must narrow down) · `16` crash loop, nothing in the alert window (must widen) ·
`18` a recent commit that is a red herring · `05` full pool that is *not* a leak (slow queries) ·
`20` timeout errors that are *not* slow queries (timeout set to 50 ms).

**Latest run:** root-cause accuracy **16/20 (80%)**, citation precision **86%** (37 of 43 cited log lines exist), **2.5** tool calls per investigation on average. Full per-scenario table: [eval-results.md](eval-results.md).

## Design questions and answers

**What makes it "agentic" and not just one LLM call?**
The model decides which tool to call next based on what the previous tool returned. The path differs per
incident: for a leak it goes logs → pool stats → commits; for a 503 it goes logs → health check. I don't hard-code the order.

**Why 6 tool calls?**
Most scenarios need 3-4 calls (logs, one of SQL/commits/health, maybe a second log search). 6 leaves room for one
retry or a widened search, while still bounding cost per incident. It's a config value.

**How do you guarantee it can't run DELETE?**
Two layers. The regex is a fast first filter, but regexes can be bypassed, so the real guarantee is the database
user: it only has SELECT. The test `databasePermissionsBlockWhatTheRegexMisses` shows a query that passes the
regex and is still refused.

**How do you know the summary is true?**
The agent must cite log lines, and `verify()` checks each one exists in the logs. Invented lines are removed and
reported. A "resolved" report with no real evidence is downgraded to "escalate to human".

**Why write the loop yourself instead of LangChain4j / Spring AI?**
The loop is ~40 lines, and owning it made the guardrails easy: the cap, the forced final step, the verification.
A framework would hide exactly the parts I wanted to control.

**How do you switch LLMs?**
The agent only depends on `LlmClient`, which uses the OpenAI-compatible chat format most providers support.
Provider = Spring profile (`application-gemini.properties`). I developed against a free local model (Ollama)
and can point the same code at Gemini by changing config, which also let me compare models on the same 20 scenarios.

**Why is the final answer a tool?**
It gives typed fields and a fixed category list, so the evaluation can compare `category == expected` exactly.

**Where did it fail?**
4 of 20 (see [eval-results.md](eval-results.md)):
- `17-conflicting-evidence` and `19-no-clear-signal` are built to have no single answer; the agent should escalate but
  picked a cause anyway. Over-confidence when the evidence is weak is its main weakness, and the next thing to improve
  (e.g. require two independent pieces of evidence before RESOLVED).
- `10-cache-failure` was reported as a downstream failure: the cache *is* a downstream dependency, so the symptom
  matched but the category was too broad.
- `09-retry-storm` was escalated as INCONCLUSIVE instead of identified: the safe failure direction.

**What would you do next?**
Real data sources (Loki/Elasticsearch for logs, `pg_stat_activity` for Postgres, the GitHub API for commits),
a confidence score, and running the eval in CI so prompt changes can't silently reduce accuracy.
