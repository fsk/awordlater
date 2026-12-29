# Phase 4.3 corrected results

These numbers come from the corrected harness. Phase 4.2 measurements are SUPERSEDED and are not used as a comparable baseline. HEAVY plan-creation numbers from Phase 4.2 are INVALID_FIXTURE.

Phase 5 later marked the session, listing warm-up, ordinary-only HEAVY replay, and concurrent-workload numbers below as SUPERSEDED. Listing-batch warm-up also ran twice in `ListingBatchTuningPerf`. JDBC batch numbers were not remeasured in Phase 5.

Machine-readable files:

- `docs/performance/results/phase-4-3-measurements.json`
- `docs/performance/results/phase-4-3-listing-batch.json`
- `docs/performance/results/phase-4-3-jdbc-batch.json`
- `docs/performance/results/phase-4-3-concurrent-workloads.json`

## Environment

Measured:

- Host: Apple M1 Pro, 8 CPU cores, 16 GB RAM, macOS 15.2, aarch64
- JVM: Java 21.0.2, max heap 4 GB
- Database: disposable Testcontainers PostgreSQL 17
- Docker: 8 CPUs, 8,392,990,720 bytes RAM
- Connection pool: Hikari default, configured maximum 10
- Mode: full

These Testcontainers results describe this local environment. They are not production capacity claims.

## Datasets

All requested datasets completed, including the added 10,000-word fixture. `limitations` is empty.

| Dataset | Generation | Accounts | Sessions | Words | Meanings | Synonyms | Plans | Plan events | Usage rows |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| SMALL | 90 ms | 10 | 20 | 1,000 | 2,000 | 1,334 | 10 | 71 | 70 |
| MEDIUM | 427 ms | 100 | 200 | 10,000 | 20,000 | 13,334 | 100 | 700 | 700 |
| LARGE | 2,780 ms | 100 | 200 | 100,000 | 200,000 | 133,334 | 100 | 700 | 700 |
| VERY LARGE | 29,480 ms | 1,000 | 2,000 | 1,000,000 | 2,000,000 | 1,333,334 | 1,000 | 7,000 | 7,000 |
| TEN THOUSAND | 427 ms | 11 | 21 | 11,000 | 22,000 | 14,668 | 10 | 71 | 77 |
| HEAVY PREMIUM | 2,588 ms | 11 | 21 | 101,000 | 202,000 | 134,668 | 10 | 71 | 77 |

HEAVY listing and HEAVY plan creation used the extra premium account with 100,000 words, timezone UTC, and `premium=true`. Ordinary account 1 remained a free 100-word account in `Europe/Istanbul`.

## Session projection

Valid lookup, 500 measured samples after 50 warm-ups. Principals from the current join and the previous two-query path were equal. Current lookup issued 1 prepared query. Previous lookup issued 2.

| Dataset | Current p50 / p95 / p99 | Previous two-query p50 / p95 / p99 |
|---|---|---|
| SMALL | 1.13 / 2.15 / 6.10 ms | 1.76 / 2.93 / 4.83 ms |
| HEAVY PREMIUM | 0.40 / 0.64 / 1.93 ms | 0.55 / 0.90 / 1.07 ms |

The join projection remains justified.

## Collection batch size

Each variant verified `requestedBatchSize == verifiedEffectiveBatchSize`. Listing used 5 warm-ups and 30 measured samples.

| Batch | 100 words p50 / p95 | 1,000 words p50 / p95 | 10,000 words p50 / p95 | 100,000 words p50 / p95 | 100,000-word prepared statements |
|---|---|---|---|---|---|
| 16 | 2.65 / 3.49 ms | 20.13 / 25.91 ms | 205.54 / 216.08 ms | 2,421.04 / 2,550.61 ms | 12,312 |
| 32 | 2.03 / 2.59 ms | 13.60 / 20.18 ms | 135.13 / 149.96 ms | 1,695.20 / 1,807.58 ms | 6,157 |
| 64 | 1.69 / 1.98 ms | 10.27 / 16.01 ms | 106.49 / 145.14 ms | 1,392.46 / 1,585.35 ms | 3,115 |
| 128 | 1.39 / 1.62 ms | 9.42 / 12.86 ms | 92.43 / 114.39 ms | 1,201.84 / 1,440.69 ms | 1,559 |

128 remains the measured default. 100,000-word listing still loads 100,000 `WordEntity` rows.

## JDBC batching

SMALL premium account, 5 warm-ups and 30 measured samples. Logical inserts for a 1,440-event plan stayed 1,443. Persisted event rows stayed 1,440.

| JDBC batch | 1 event p50 | 10 events p50 | 100 events p50 | 1,440 events p50 / p95 | 1,440 prepared statements | 1,440 batch calls | 1,440 batched statements |
|---|---:|---:|---:|---|---:|---:|---:|
| 0 | 7.40 ms | 9.35 ms | 23.59 ms | 197.55 / 313.06 ms | 1,447 | 0 | 0 |
| 25 | 5.17 ms | 4.94 ms | 7.27 ms | 46.50 / 72.29 ms | 8 | 59 | 1,441 |
| 50 | 4.15 ms | 4.36 ms | 6.12 ms | 40.62 / 70.32 ms | 8 | 30 | 1,441 |
| 100 | 4.54 ms | 3.66 ms | 6.69 ms | 38.45 / 63.98 ms | 8 | 16 | 1,441 |

Batch size 50 remains the approved production default. Size 100 was slightly faster on this local 1,440-event sample and was not adopted from one comparison. Disabling `order_inserts` or `order_updates` did not produce a material 1,440-event change: 38.40 ms and 39.19 ms versus 40.62 ms.

Prepared-statement counts are not logical database operations. A 1,440-event plan still inserts 1,440 event rows.

## Corrected dictionary and plan measurements

| Operation | Result |
|---|---|
| List 100 words, SMALL ordinary account p50 / p95 | 5.88 / 9.50 ms, 3 prepared queries, 100 entities |
| List 1,000 words, LARGE p50 / p95 | 9.47 / 11.63 ms, 17 prepared queries, 1,000 entities |
| List 10,000 words, extra premium p50 / p95 | 93.65 / 112.33 ms, 158 prepared queries, 10,000 entities |
| List 100,000 words, extra premium p50 / p95 | 1,134.07 / 1,288.73 ms, 1,559 prepared queries, 100,000 entities |
| 100,000 UUID projection p50 / p95 / p99 | 21.68 / 25.29 / 32.02 ms, 1 query, 0 entities |
| 100,000 ID scheduling load p50 / p95 / p99 | 22.64 / 35.23 / 44.33 ms |
| Create 1 reminder on 100,000 words p50 / p95 | 25.52 / 36.07 ms |
| Create 1,440 reminders on 100,000 words p50 / p95 | 63.99 / 75.72 ms, 1,440 persisted events |
| Replay 1,440 events p50 / p95 | 4.17–5.03 / 4.53–5.96 ms across datasets, quota unchanged, 4 prepared queries |

The isolated listing-batch harness measured the same 100,000-word dictionary at batch size 128 as 1,201.84 / 1,440.69 ms. That run used a separate Spring context. Both runs loaded 100,000 entities and issued 1,559 prepared statements.

The previous HEAVY 1,440-event plan latency of 46.75 ms measured a 100-word ordinary account and is INVALID_FIXTURE.

## Concurrent workloads

MEDIUM, premium accounts loaded from the database, 100 attempts per scenario. Unexpected failures: 0. Quota rejections: 0.

20 workers, different accounts:

| Scenario | p50 | p95 | p99 | successful/s | max active | max pending |
|---|---:|---:|---:|---:|---:|---:|
| Word creation | 2.57 ms | 13.45 ms | 22.92 ms | 3,791 | 3 | 0 |
| Plan creation | 4.58 ms | 26.44 ms | 40.75 ms | 2,166 | 10 | 11 |
| Plan replay | 2.57 ms | 5.46 ms | 7.48 ms | 6,459 | 0 | 0 |
| Usage charging | 2.40 ms | 5.20 ms | 5.97 ms | 5,632 | 0 | 0 |
| Mixed | 5.42 ms | 12.85 ms | 15.97 ms | 2,864 | 10 | 9 |

20 workers, same account:

| Scenario | p50 | p95 | p99 | successful/s | max active | max pending | max lock-wait sessions |
|---|---:|---:|---:|---:|---:|---:|---:|
| Word creation | 15.74 ms | 25.34 ms | 33.09 ms | 1,245 | 10 | 10 | 8 |
| Plan creation | 27.62 ms | 43.09 ms | 45.57 ms | 705 | 10 | 11 | 8 |
| Plan replay | 9.32 ms | 18.64 ms | 19.54 ms | 2,052 | 10 | 10 | 8 |
| Usage charging | 7.55 ms | 11.33 ms | 15.03 ms | 2,548 | 10 | 10 | 8 |
| Mixed | 21.16 ms | 35.20 ms | 36.15 ms | 886 | 10 | 10 | 8 |

Hikari pending threads and PostgreSQL lock waits were sampled independently. Same-account writes showed row-lock waits. Pool size was left at 10.

Short workloads can finish between 25 ms samples. A zero pending sample does not prove that no wait occurred.

## Production optimization decisions

Keep:

1. Session join projection
2. Collection batch fetch size 128, now configured as `hibernate.default_batch_fetch_size`
3. JDBC batch size 50 with ordered inserts and updates

No schema or index change was made.
