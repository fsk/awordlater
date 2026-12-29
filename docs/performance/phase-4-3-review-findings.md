# Phase 4.3 review findings

Independent review of Phase 4.2 identified seven benchmark correctness and methodology problems. Historical Phase 4.2 numbers remain in `docs/performance/` for traceability. They are not comparable to the corrected Phase 4.3 harness.

| Finding | Severity | Status | Historical label |
|---|---|---|---|
| 1. HEAVY premium account selection | HIGH | RESOLVED | INVALID_FIXTURE |
| 2. Failed requests recorded as zero latency | HIGH | RESOLVED | MEASUREMENT_BOUNDARY_ERROR |
| 3. Insufficient sample counts | MEDIUM | RESOLVED | INSUFFICIENT_SAMPLES |
| 4. Plan replay included fixture preparation | MEDIUM | RESOLVED | MEASUREMENT_BOUNDARY_ERROR |
| 5. Batch size benchmark reproducibility | HIGH | RESOLVED | SUPERSEDED |
| 6. HikariCP metrics collected after workload | MEDIUM | RESOLVED | MEASUREMENT_BOUNDARY_ERROR |
| 7. Misleading SQL count reporting | MEDIUM | RESOLVED | SUPERSEDED |

## Finding 1 — HEAVY premium account selection

Root cause: `Phase42MeasurementPerf.measurePlanCreation` always built `new AccountPrincipal(ordinaryOwner(1), UTC, true)`. On `HEAVY_PREMIUM` that selected a free ordinary account with 100 words and a timezone that did not match the persisted `Europe/Istanbul` value.

Correction: `BenchmarkAccounts` loads owner id, persisted timezone, persisted premium flag, and dictionary size from PostgreSQL. Plan creation on the heavy dataset uses `10000000-0000-4000-8000-00000000ffff`. Dictionary size is verified before timing. `DatasetFixtureSelectionIT` fails if the heavy account is not the 100,000-word premium fixture.

## Finding 2 — Failed requests recorded as zero latency

Root cause: concurrent usage capture stored `samples[i] = 0` after any exception.

Correction: `RequestResult` / `WorkloadStats` record SUCCESS, EXPECTED_QUOTA_REJECTION, EXPECTED_CONFLICT, TIMEOUT, and UNEXPECTED_FAILURE. Failed samples never enter successful percentiles. Unexpected failures fail the benchmark after diagnostics are written. Deterministic coverage is in `WorkloadStatsTest` and `LatencyStatsTest`.

## Finding 3 — Insufficient sample counts

Root cause: several operations used one timed call; listing and plan samples were 8.

Correction: `BenchmarkIterations` centralizes warm-up and sample counts. Full mode uses the recommended minima. P95 requires at least 20 samples. P99 requires at least 100 samples. Percentiles use nearest-rank.

## Finding 4 — Plan replay included fixture preparation

Root cause: `ConcurrentWorkloadPerf.replayPlan` ran three JDBC lookups inside the timed block.

Correction: replay requests are loaded once before workers start. The timed operation is only `PlanService.createOrReplay`. `ReplayMeasurementIT` asserts no dictionary query, no fixture SELECT, unchanged plan count, and unchanged quota.

## Finding 5 — Batch size benchmark reproducibility

Root cause: `ListingBatchTuningPerf` reported `System.getProperty("performance.batchSize", "128")` while `WordEntity` kept `@BatchSize(128)`. A reporting property is not evidence of Hibernate behavior.

Correction: collection batch fetch size is now `hibernate.default_batch_fetch_size=128`. Isolated benchmark contexts override that property. Each variant records `requestedBatchSize` and `verifiedEffectiveBatchSize` from `CollectionPersister.getBatchSize()`. A mismatch fails the benchmark.

## Finding 6 — HikariCP metrics collected after workload

Root cause: pool gauges were read after workers finished.

Correction: `HikariSampler` starts before workers and samples every 25 ms until the workload ends. PostgreSQL lock waits are sampled separately. A zero pending sample is documented as incomplete evidence of no wait.

## Finding 7 — Misleading SQL count reporting

Root cause: reports treated prepared-statement list size as SQL cost and described JDBC batching as “1,446 SQL -> 7 SQL”.

Correction: `SqlStatementCapture` records prepared statements, `execute` / `executeQuery` / `executeUpdate`, batch calls, batched statements, logical row counts, and failed executions. Reports state that JDBC invocation counts are not network round trips. Plan creation still persists 1,440 event rows.
