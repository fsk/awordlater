# Phase 4.2 baseline measurements

**SUPERSEDED.** Independent Phase 4.3 review found fixture, sample-count, replay-boundary, batch-size labeling, Hikari sampling, and SQL-count problems. HEAVY plan creation is **INVALID_FIXTURE**. These historical numbers remain for traceability and are not a comparable baseline for Phase 4.3.

These numbers were collected **before** production performance optimizations. Review findings B1–B5 were already implemented. Word listing still used `WordEntity` loading with `@BatchSize(32)`. Session authentication still issued two queries. Hibernate JDBC batching was disabled.

Machine-readable source: `docs/performance/results/phase-4-2-baseline.json`.

## Environment

Measured, not estimated:

- Host: Apple M1 Pro, 8 CPU cores, 16 GB RAM, macOS 15.2, aarch64
- JVM: Java 21.0.2, max heap 4 GB as reported by the benchmark process
- Database: disposable Testcontainers PostgreSQL 17 (`postgres:17`, server 17.12)
- Docker: 8 CPUs, 8,392,990,720 bytes RAM
- Connection pool: Spring Boot / Hikari default, measured total 10 connections
- Clock for business timestamps: fixed test clock. Elapsed time used `System.nanoTime()`

These Testcontainers results describe this local environment. They are not production capacity claims.

## Datasets

All requested datasets completed. Row counts are actual `COUNT(*)` values after `ANALYZE`.

| Dataset | Generation | Accounts | Sessions | Words | Meanings | Synonyms | Plans | Plan events | Usage rows |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|
| SMALL | 86 ms | 10 | 20 | 1,000 | 2,000 | 1,334 | 10 | 71 | 70 |
| MEDIUM | 368 ms | 100 | 200 | 10,000 | 20,000 | 13,334 | 100 | 700 | 700 |
| LARGE | 2,695 ms | 100 | 200 | 100,000 | 200,000 | 133,334 | 100 | 700 | 700 |
| VERY LARGE | 27,317 ms | 1,000 | 2,000 | 1,000,000 | 2,000,000 | 1,333,334 | 1,000 | 7,000 | 7,000 |
| HEAVY PREMIUM | 2,475 ms | 11 | 21 | 101,000 | 202,000 | 134,668 | 10 | 71 | 77 |

No dataset was silently reduced. `limitations` in the baseline JSON is empty.

## Methodology

- Warm-up: 3 iterations
- Measured listing / ID projection samples: 8
- Concurrency samples: 4 × worker count
- P99 is omitted because sample counts are below 100
- Setup and dataset generation are excluded from operation latency
- Query counts come from `SqlStatementCapture` prepared-statement recording

## Word listing

| Dictionary | p50 | p95 | SQL | Entity loads | Meaning queries | Returned words | Serialized bytes |
|---|---:|---:|---:|---:|---:|---:|---:|
| 100 words (SMALL) | 10.17 ms | 17.73 ms | 9 | 100 | 4 | 100 | 17,910 |
| 1,000 words (LARGE ordinary) | 22.84 ms | 32.86 ms | 64 | 1,000 | 32 | 1,000 | 183,215 |
| 1,000 words (VERY LARGE ordinary) | 25.37 ms | 37.34 ms | 64 | 1,000 | 32 | 1,000 | n/a in this excerpt |
| 100,000 words (HEAVY PREMIUM) | 1,536.55 ms | 1,702.10 ms | 6,157 | 100,000 | 3,125 | 100,000 | 19,618,559 |

`@BatchSize(32)` worked: 100 words produced 4 meaning queries, 1,000 words produced 32. The 100,000-word dictionary produced 3,125 meaning queries and 3,031 synonym queries. Heap used after listing 100,000 words was 622,856,192 bytes. That heap figure is a process snapshot, not an allocation profiler measurement.

A later JDBC projection candidate, measured after the baseline run and before production listing changes, loaded the same 100,000-word dictionary in 3 queries with p50 245.77 ms. That candidate measurement is stored in `docs/performance/results/phase-4-2-listing-batch-128.json`.

## Word ID projection

| Dataset | Returned IDs | p50 | Entity loads | Collection loads | SQL |
|---|---:|---:|---:|---:|---:|
| SMALL | 100 | 1.22 ms | 0 | 0 | 1 |
| LARGE | 1,000 | 0.85 ms | 0 | 0 | 1 |
| VERY LARGE | 1,000 | 0.84 ms | 0 | 0 | 1 |
| HEAVY PREMIUM | 100,000 | 22.14 ms | 0 | 0 | 1 |

Loading every identifier for a 100,000-word dictionary costs about 22 ms. Plan creation still needs the full identifier list because `ReminderPlanner` shuffles the complete deck.

## Plan creation and replay

SMALL dataset, premium-capable measurement account:

| Reminders | Create latency | Create SQL | Replay latency | Replay SQL | Replay charged quota |
|---|---:|---:|---:|---:|---|
| 1 | 37.83 ms | 6 | 3.37 ms | 2 | no |
| 5 | 16.62 ms | 10 | n/a | n/a | n/a |
| 10 | 15.08 ms | 15 | 3.33 ms | 2 | no |
| 100 | 59.98 ms | 105 | 5.17 ms | 2 | no |
| 1,440 | 338.98 ms | 1,446 | 20.58 ms | 2 | no |

HEAVY PREMIUM 1,440-event creation: 324.90 ms, 1,446 SQL statements, 1 account write lock, 1 word-id query.

Replay used the existing `EntityGraph` and stayed at 2 SQL statements through 1,440 events.

## Session authentication

SMALL valid session: 2.93 ms, 2 SQL statements. Expired and missing sessions: 1 SQL statement. JDBC join candidate: 1.10 ms, 1 SQL statement.

## Word writes

Unchanged meaning/synonym updates issued:

1. word select by id and owner
2. meanings select
3. synonyms select
4. `update words set version=? where id=? and version=?`

Collections were not deleted and reinserted when content was unchanged. Changed collections issued additional writes. Ordering and duplicate values remain a persistence concern of `@OrderColumn`.

## Daily usage

SMALL:

- current usage projection: 8.10 ms, 1 SQL
- initial insert: 39.10 ms, 2 SQL
- existing update: 3.62 ms, 2 SQL
- premium update: 2.98 ms, 2 SQL
- multi-day charge: 3.77 ms, 3 SQL

The first insert latency includes first-use transaction cost on that dataset.

## Execution plans

Representative plans are stored under `docs/performance/execution-plans/`.

VERY LARGE observations:

- Word listing by owner and `updated_at`: Index Scan on `idx_words_owner_updated`, 0.152 ms, 1,000 rows
- Word ID projection: Index Scan, 0.128 ms, 1,000 rows
- Session lookup by token digest: Index Scan, 0.018 ms
- Session lookup by owner: Seq Scan, 0.187 ms, 1,998 rows removed by filter
- Account lookup by email: Index Scan, 0.083 ms
- Plan lookup by owner and client plan ID: Index Scan, 0.008 ms
- Daily usage lookup: Index Scan, 0.013 ms

SMALL tables often used Sequential Scan. Those scans were cheap because the tables were tiny. Sequential Scan was not treated as a defect by itself.

The first baseline run captured usage lookup plans. Atomic upsert `EXPLAIN ANALYZE` was added to the measurement harness after that run and is recorded in the after-optimization results.

## Candidate indexes

Temporary indexes were created only inside disposable benchmark databases.

| Candidate | VERY LARGE before | VERY LARGE after | Size | Decision |
|---|---|---|---:|---|
| `sessions(owner_id)` | Seq Scan 0.072 ms | Bitmap Heap Scan 0.018 ms | 73,728 bytes | Reject. Absolute gain is small. Current request path looks up sessions by token digest. |
| `words(owner_id, id)` | Index Scan 0.154 ms | Index Only Scan 0.149 ms | 49,758,208 bytes | Reject. Existing plan is already cheap. |
| covering `words(owner_id, updated_at DESC) INCLUDE (id)` | Index Scan 0.165 ms | Index Scan 0.264 ms | 58,908,672 bytes | Reject. Covering index was slower and redundant with `idx_words_owner_updated`. |
| session expiration index | no cleanup query exists | n/a | n/a | Reject. No production expiration scan. |

No V10 migration was created.

## Collection batch size comparison

Measured later on the HEAVY PREMIUM 100,000-word dictionary, still using entity listing:

| Batch size | p50 | SQL | Meaning queries |
|---|---:|---:|---:|
| 16 | 2,542.01 ms | 12,312 | 6,250 |
| 32 | 1,650.13 ms | 6,157 | 3,125 |
| 64 | 1,332.61 ms | 3,115 | 1,563 |
| 128 | 1,229.70 ms | 1,559 | 782 |

## JDBC batching comparison

1440-event plan creation on SMALL, first call, no warm-up:

| Configuration | Latency | Prepared statements | Single executions | Batch executions | Batched statements |
|---|---:|---:|---:|---:|---:|
| batching off | 655.68 ms | 1,446 | 1,446 | 0 | 0 |
| `batch_size=50`, `order_inserts=true` | 412.42 ms | 7 | 5 | 30 | 1,441 |

Prepared-statement count alone would have been insufficient. Execution and batch counters show that inserts actually ran in batches.

## Concurrency

HEAVY PREMIUM usage charging, Hikari total 10, pending 0 after the run:

| Workers | Same account p50 / p95 | Different accounts p50 / p95 | Failures |
|---|---|---|---:|
| 1 | 1.44 / 1.96 ms | 1.80 / 3.22 ms | 0 |
| 5 | 5.62 / 6.15 ms | 2.31 / 6.01 ms | 0 |
| 10 | 8.14 / 13.65 ms | 4.92 / 8.13 ms | 0 |
| 20 | 11.88 / 17.85 ms | 3.28 / 15.58 ms | 0 |

Account write locking was preserved. Pool size was not increased.
