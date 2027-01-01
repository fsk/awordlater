# Phase 11 AI dictionary measurements

Measured on 2026-12-31 with isolated PostgreSQL 17 Testcontainers and deterministic mock providers. These numbers describe local mock orchestration and HTTP overhead. They are not evidence of real AI provider latency or linguistic quality.

## premiumAccessAfter query counts

`PremiumAccessAfterQueryCountIT` measured `EntitlementService.premiumAccessAfter` after a Free language-pair lock, with later expired paid coverage. Query count stayed bounded as history grew.

| Subscriptions | Prepared statements | Statements | Subscription entity loads | Nanos | Unlocked |
|---:|---:|---:|---:|---:|---|
| 1 | 2 | 2 | 0 | 8,909,583 | true |
| 5 | 2 | 2 | 0 | 1,478,000 | true |
| 10 | 2 | 2 | 0 | 1,549,792 | true |
| 50 | 2 | 2 | 0 | 1,445,541 | true |
| 100 | 2 | 2 | 0 | 1,903,917 | true |

The first sample includes cold-path cost. Later samples remain near 1.4–1.9 ms. No per-subscription payment or refund loop ran.

## AI lookup latency

`AiDictionaryPerformanceIT` used HTTP `POST /v1/ai/dictionary/complete` against a Premium test account.

| Scenario | Warm-up | Samples | p50 ms | p95 ms | p99 ms |
|---|---:|---:|---:|---:|---:|
| Caffeine hit | 5 | 40 | 16.000 | 21.279 | 22.021 |
| PostgreSQL hit, empty cache | 5 | 40 | 13.279 | 15.981 | 18.117 |
| New mock generation, unique words | 1 | 8 | 25.313 | 37.832 | 37.832 |
| PostgreSQL hit after 100 seeded entries | 3 | 20 | 10.280 | 13.137 | 13.246 |

After the run the isolated database held 110 dictionary entries. Cache counters were 111 hits and 22 misses. Dictionary sizes of 10,000 and 100,000 entries were not measured. `EXPLAIN ANALYZE` was not run.

Mock generator latency was configured as zero. Generation samples therefore measure application, validation, persistence, and HTTP overhead around the mock provider.
