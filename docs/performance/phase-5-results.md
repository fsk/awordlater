# Phase 5 corrected results

These numbers come from the Phase 5 harness. Phase 4.3 session, listing warm-up, ordinary-only HEAVY replay, listing-batch warm-up, and concurrent-workload numbers are SUPERSEDED.

Machine-readable files:

- `docs/performance/results/phase-5-measurements.json`
- `docs/performance/results/phase-5-concurrent-workloads.json`
- `docs/performance/results/phase-5-listing-batch.json`

JDBC batch numbers from Phase 4.3 were not remeasured. Production defaults stay: join projection, collection batch fetch 128, JDBC batch 50.

## Environment

- Host: Apple M1 Pro, 8 CPU cores, macOS 15.2, aarch64
- JVM: Java 21.0.2, max heap 4 GB
- Database: disposable Testcontainers PostgreSQL 17
- Mode: full
- Timestamp: 2026-12-29T11:58:51Z

These Testcontainers results describe this local environment. They are not production capacity claims.

## Warm-up ownership

`RepeatedMeasurements.measure()` performed the configured warm-up once. Recorded invocation counts:

| Scenario | Warm-up | Samples | Actual invocations |
|---|---:|---:|---:|
| Word listing | 5 | 30 | 35 |
| UUID projection | 10 | 100 | 110 |
| Session lookup | 50 | 500 | 550 |
| Plan replay | 10 | 100 | 110 |

## Session lookup

Both implementations ran through Spring transactional proxies with read-only transactions. Valid principals were equal. Expired, missing, and deleted-account lookups were empty on both paths. Current lookup issued 1 prepared query. Previous two-query lookup issued 2.

| Dataset | Current p50 / p95 / p99 | Previous two-query p50 / p95 / p99 |
|---|---|---|
| SMALL | 1.14 / 2.03 / 3.36 ms | 1.68 / 3.49 / 5.04 ms |
| HEAVY PREMIUM | 0.41 / 0.62 / 0.81 ms | 0.57 / 0.85 / 1.01 ms |

The join projection remains justified.

## Listing and UUID projection

| Operation | Result |
|---|---|
| List 100 words, SMALL ordinary p50 / p95 | 5.34 / 8.09 ms |
| List 10,000 words, extra premium p50 / p95 | 94.65 / 114.50 ms |
| List 100,000 words, extra premium p50 / p95 | 1,154.61 / 1,522.33 ms, 100,000 returned words |
| 100,000 UUID projection p50 / p95 / p99 | 21.10 / 24.85 / 36.30 ms |

## Collection batch size

Each variant verified `requestedBatchSize == verifiedEffectiveBatchSize`. Listing used 5 warm-ups, 30 measured samples, and 35 actual invocations.

| Batch | 100 words p50 / p95 | 1,000 words p50 / p95 | 10,000 words p50 / p95 | 100,000 words p50 / p95 | 100,000-word prepared statements |
|---|---|---|---|---|---|
| 16 | 9.72 / 14.85 ms | 27.16 / 33.79 ms | 207.83 / 231.29 ms | 2,431.84 / 2,609.63 ms | 12,312 |
| 32 | 3.33 / 4.94 ms | 15.95 / 40.91 ms | 143.23 / 163.90 ms | 1,722.10 / 2,021.21 ms | 6,157 |
| 64 | 2.54 / 2.99 ms | 13.62 / 62.04 ms | 107.85 / 180.00 ms | 1,291.80 / 1,479.01 ms | 3,115 |
| 128 | 2.11 / 3.19 ms | 11.44 / 16.53 ms | 102.50 / 155.28 ms | 1,145.28 / 1,301.81 ms | 1,559 |

128 remains the measured default.

## HEAVY premium plan replay

Replay used the extra premium account: role `extra-premium`, `premium=true`, timezone `UTC`, dictionary size 100,000.

| Events | p50 / p95 / p99 | Returned events | Quota unchanged | Plan count unchanged | Prepared statements |
|---|---|---:|---|---|---:|
| 1 | 1.28 / 1.71 / 1.79 ms | 1 | yes | yes | 4 |
| 10 | 1.25 / 1.80 / 2.14 ms | 10 | yes | yes | 4 |
| 100 | 1.18 / 1.57 / 1.63 ms | 100 | yes | yes | 4 |
| 1,440 | 4.57 / 5.57 / 6.56 ms | 1,440 | yes | yes | 4 |

The harness asserted that replay SQL contained no `from words` query and that returned events stayed ordered.

## Concurrent workloads

MEDIUM premium accounts, 100 attempts per scenario. Each independent workload restored words, meanings, synonyms, plans, plan events, and usage for the measured accounts. Every scenario started from:

- words 10,000
- word meanings 20,000
- word synonyms 13,334
- plans 100
- plan events 700
- usage rows 700

Unexpected failures: 0. Timeouts: 0.

20 workers, different accounts:

| Scenario | p50 | p95 | p99 | successful/s |
|---|---:|---:|---:|---:|
| Word creation | 4.61 ms | 10.47 ms | 12.34 ms | 3,539 |
| Plan creation | 6.59 ms | 12.36 ms | 13.66 ms | 2,661 |
| Plan replay | 2.39 ms | 7.16 ms | 9.55 ms | 5,915 |
| Usage charging | 2.13 ms | 6.46 ms | 7.68 ms | 6,709 |
| Mixed | 5.86 ms | 12.00 ms | 14.20 ms | 2,746 |

20 workers, same account:

| Scenario | p50 | p95 | p99 | successful/s |
|---|---:|---:|---:|---:|
| Word creation | 14.43 ms | 21.35 ms | 24.11 ms | 1,306 |
| Plan creation | 24.46 ms | 41.54 ms | 53.64 ms | 670 |
| Plan replay | 9.22 ms | 14.04 ms | 18.91 ms | 1,902 |
| Usage charging | 7.78 ms | 8.08 ms | 11.91 ms | 2,496 |
| Mixed | 20.28 ms | 32.20 ms | 63.17 ms | 946 |

Final counts after each mutating workload reflected only that workload. The next scenario restored the initial fixture counts before timing.

## Phase 6 timeout semantics

Phase 6 records submission, worker start, worker completion, and collection timestamps. A task that finishes after `min(start + taskTimeout, workloadDeadline)` is reported as a timeout even if collection happens later. A task that finished within its deadline stays successful when collected later. Cancellation does not claim to reverse an already committed business operation. The expensive Phase 5 benchmark suite was not rerun. Timeout correctness is covered by `ConcurrentWorkloadRunnerTest`.
