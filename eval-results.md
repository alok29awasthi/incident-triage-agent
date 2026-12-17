# Evaluation results

| Scenario | Expected | Agent said | Steps | Result |
|---|---|---|---|---|
| 01-db-connection-leak | DB_CONNECTION_LEAK | DB_CONNECTION_LEAK | 2 | PASS |
| 02-bad-timeout-config | BAD_TIMEOUT_CONFIG | BAD_TIMEOUT_CONFIG | 3 | PASS |
| 03-downstream-503 | DOWNSTREAM_FAILURE | DOWNSTREAM_FAILURE | 2 | PASS |
| 04-db-lock-contention | DB_LOCK_CONTENTION | DB_LOCK_CONTENTION | 3 | PASS |
| 05-slow-query-missing-index | SLOW_QUERY | SLOW_QUERY | 4 | PASS |
| 06-thread-pool-exhaustion | THREAD_POOL_EXHAUSTION | THREAD_POOL_EXHAUSTION | 2 | PASS |
| 07-bad-deploy-npe | BAD_DEPLOY | BAD_DEPLOY | 2 | PASS |
| 08-memory-leak | MEMORY_LEAK | MEMORY_LEAK | 2 | PASS |
| 09-retry-storm | RETRY_STORM | INCONCLUSIVE | 3 | FAIL |
| 10-cache-failure | CACHE_FAILURE | DOWNSTREAM_FAILURE | 2 | FAIL |
| 11-dns-failure | DNS_FAILURE | DNS_FAILURE | 2 | PASS |
| 12-tls-cert-expired | TLS_CERT_EXPIRED | TLS_CERT_EXPIRED | 1 | PASS |
| 13-rate-limit-misconfig | RATE_LIMIT_MISCONFIG | RATE_LIMIT_MISCONFIG | 2 | PASS |
| 14-disk-full | DISK_FULL | DISK_FULL | 3 | PASS |
| 15-noisy-logs-connection-leak | DB_CONNECTION_LEAK | DB_CONNECTION_LEAK | 2 | PASS |
| 16-crash-loop-config-error | CONFIG_ERROR | CONFIG_ERROR | 1 | PASS |
| 17-conflicting-evidence | INCONCLUSIVE | DB_CONNECTION_LEAK | 4 | FAIL |
| 18-red-herring-commit | DOWNSTREAM_FAILURE | DOWNSTREAM_FAILURE | 3 | PASS |
| 19-no-clear-signal | INCONCLUSIVE | SLOW_QUERY | 4 | FAIL |
| 20-db-statement-timeout | BAD_TIMEOUT_CONFIG | BAD_TIMEOUT_CONFIG | 2 | PASS |

- Root-cause accuracy: 16/20 (80%)
- Citation precision: 37/43 cited log lines exist (86%)
- Average steps to resolution: 2.5 tool calls
