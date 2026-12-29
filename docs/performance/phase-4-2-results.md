# Phase 4.2 results

**SUPERSEDED.** Independent Phase 4.3 review found fixture, sample-count, replay-boundary, batch-size labeling, Hikari sampling, and SQL-count problems. HEAVY plan creation is **INVALID_FIXTURE**. Batch-size comparisons that labeled results from a system property are **SUPERSEDED**. These historical numbers remain for traceability.

These numbers were collected **after** the evidence-based production changes. Baseline numbers are in `docs/performance/phase-4-2-baseline.md`. Machine-readable after results: `docs/performance/results/phase-4-2-after.json`.

## Implemented changes

1. Session authentication now uses one join projection. Valid lookup SQL count went from 2 to 1.
2. Word collection `@BatchSize` increased from 32 to 128 after measuring 16 / 32 / 64 / 128.
3. Hibernate JDBC batching enabled: `batch_size=50`, `order_inserts=true`, `order_updates=true`.
4. Review findings B1–B5 remain in place.

No Flyway V10 was added. Listing still loads `WordEntity` rows. A three-query projection was measured and then rejected because it added complexity without a consistent latency win.

## Before / after

| Operation | Baseline | After | Notes |
|---|---|---|---|
| List 100 words, SMALL p50 | 10.17 ms, 9 SQL | 10.32 ms, 3 SQL | Latency similar; query count dropped |
| List 1,000 words, LARGE p50 | 22.84 ms, 64 SQL | 19.46 ms, 17 SQL | BatchSize 128 |
| List 1,000 words, VERY LARGE p50 | 25.37 ms, 64 SQL | 18.06 ms, 17 SQL | BatchSize 128 |
| List 100,000 words, HEAVY p50 | 1,536.55 ms, 6,157 SQL | 1,214.81 ms, 1,559 SQL | Still loads 100,000 entities |
| Valid session lookup, SMALL | 2.93 ms, 2 SQL | 1.31 ms, 1 SQL | Join projection |
| Create 1,440-event plan, SMALL | 338.98 ms, 1,446 SQL | 165.85 ms, 7 SQL | JDBC batching |
| Create 1,440-event plan, HEAVY | 324.90 ms, 1,446 SQL | 46.75 ms, 7 SQL | JDBC batching |
| Replay 1,440 events, SMALL | 20.58 ms, 2 SQL | 23.67 ms, 2 SQL | Quota unchanged |
| Word ID projection, 100,000 IDs | 22.14 ms | 22.30 ms | Unchanged algorithm |

Replay still does not charge quota. Account write locks remain 1 per plan creation.

## Rejected listing projection

A production listing projection was implemented temporarily and measured:

- HEAVY 100,000-word listing: p50 1,346.32 ms, 3 SQL, 0 entity loads
- LARGE 1,000-word listing: p50 35.80 ms, 3 SQL

That was slower than BatchSize 128 entity listing on the large dictionaries, so the projection was removed. The remaining 100,000-word listing cost is entity materialization plus 1,559 batched collection queries.

## Index decisions

Unchanged from baseline. Candidate indexes were not added. The live words index remains `idx_words_owner_updated ON words(owner_id, updated_at DESC)`.

## Execution plans after the change

VERY LARGE:

- Session/account join: Nested Loop, 0.019 ms, 1 row
- Usage upsert `EXPLAIN ANALYZE` inside a rolled-back transaction: ModifyTable, 0.088 ms
- Word listing projection SQL used only as a candidate plan: Index Scan, 0.161 ms, 1,000 rows

Summaries: `docs/performance/execution-plans/after-*-summary.json`.

## Concurrent workloads

`docs/performance/results/phase-4-2-concurrent-workloads.json` measured MEDIUM with premium accounts so quota exhaustion did not dominate.

All recorded scenarios had `failures=0` and `quotaRejections=0`. Hikari after the run: active 0, idle 10, pending 0, total 10.

20 workers, different accounts:

| Scenario | p50 | p95 |
|---|---:|---:|
| Word creation | 12.55 ms | 62.17 ms |
| Plan creation | 19.59 ms | 194.71 ms |
| Plan replay | 8.63 ms | 46.28 ms |
| Usage charging | 2.87 ms | 11.93 ms |
| Mixed word/plan | 12.48 ms | 41.89 ms |

20 workers, same account:

| Scenario | p50 | p95 |
|---|---:|---:|
| Word creation | 60.51 ms | 135.37 ms |
| Plan creation | 66.31 ms | 79.16 ms |
| Plan replay | 23.86 ms | 40.80 ms |
| Usage charging | 11.28 ms | 16.29 ms |
| Mixed word/plan | 35.72 ms | 42.17 ms |

P99 is omitted because sample counts are below 100. These concurrent workload numbers were collected after optimizations. The baseline concurrency series measured usage charging only.

## Remaining bottlenecks

- Listing 100,000 words still materializes 100,000 `WordEntity` instances and about 19.6 MB of JSON.
- Plan creation still loads every dictionary UUID before shuffling.
- Same-account writes serialize on the account row lock. That lock is required for quota and idempotency.
