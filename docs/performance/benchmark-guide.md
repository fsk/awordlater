# Benchmark guide

## Ordinary verification

```bash
./mvnw clean verify
```

This lifecycle runs unit, integration, architecture, and benchmark-correctness tests. It does not run `*Perf` classes.

Correctness tests added in Phase 4.3:

- `LatencyStatsTest`
- `WorkloadStatsTest`
- `SqlStatementCaptureIT`
- `DatasetFixtureSelectionIT`
- `CollectionBatchSizeIT`
- `ReplayMeasurementIT`

Correctness tests added in Phase 5:

- `RepeatedMeasurementsTest`
- `ConcurrentWorkloadRunnerTest`
- `SessionLookupEquivalenceIT`

## Fast performance suite

```bash
./mvnw -Pperformance-fast verify
```

Fast mode uses smaller warm-up and sample counts and runs SMALL, TEN_THOUSAND, and HEAVY_PREMIUM for the main measurement class. Listing batch comparison uses 32 and 128. JDBC comparison uses event counts 1, 100, and 1,440.

## Full performance suite

```bash
./mvnw -Pperformance verify
```

The performance profiles skip Failsafe integration tests and run:

- `life.awordlater.performance.Phase43MeasurementPerf`
- `life.awordlater.performance.ListingBatchTuningPerf`
- `life.awordlater.performance.JdbcBatchTuningPerf`
- `life.awordlater.performance.ConcurrentWorkloadPerf`

All databases are disposable Testcontainers PostgreSQL 17 instances. Do not point these tests at a developer or production database.

## Datasets

`DatasetGenerator` truncates the disposable schema, inserts deterministic rows with `generate_series`, then runs `ANALYZE`.

| Dataset | Accounts | Words |
|---|---|---|
| SMALL | 10 | 1,000 |
| MEDIUM | 100 | 10,000 |
| LARGE | 100 | 100,000 |
| VERY LARGE | 1,000 | 1,000,000 |
| TEN THOUSAND | 11 | 11,000 including one 10,000-word premium account |
| HEAVY PREMIUM | 11 | 101,000 including one 100,000-word premium account |

Ordinary account `n` uses UUID `10000000-0000-4000-8000-` plus 12 hex digits. The extra premium dictionary uses `10000000-0000-4000-8000-00000000ffff`.

`BenchmarkAccounts` loads timezone, paid-coverage presence, and dictionary size from the database. Benchmarks fail if the selected dictionary size differs from the fixture.

## Methodology

- Warm-up and sample counts live in `BenchmarkIterations`
- `RepeatedMeasurements.measure()` is the owner of warm-up. Callers must not warm up again before `measure()`.
- Full-mode defaults: session 50/500, UUID projection 10/100, listing 5/30, plan creation 5/30, plan replay 10/100, usage 20/200, word writes 5/30
- Concurrent workloads restore words, plans, and usage for the measured premium accounts before each independent scenario. Restoration is outside the timed block.
- Concurrent task timeout starts when the worker begins the task. Queue wait is bounded by the overall workload deadline.
- Elapsed time uses `System.nanoTime()`
- Business timestamps use the injected clock
- Percentiles use nearest-rank: `index = min(n-1, max(0, ceil(p * n) - 1))`
- P95 is reported when the sample count is at least 20
- P99 is reported when the sample count is at least 100
- Successful latency excludes rejections, timeouts, and unexpected failures
- Throughput uses the same wall-clock workload duration for attempted and successful rates
- Fixture preparation stays outside timed replay and delete operations
- Collection batch variants start isolated Spring contexts and verify `CollectionPersister.getBatchSize()`

## Batch-size variants

```bash
./mvnw -Pperformance verify -Dtest=ListingBatchTuningPerf
```

The class starts one isolated context per requested size: 16, 32, 64, 128. Production default remains 128.

## JDBC batch variants

```bash
./mvnw -Pperformance verify -Dtest=JdbcBatchTuningPerf
```

The class measures JDBC batch sizes 0, 25, 50, and 100. Full mode also isolates `order_inserts` and `order_updates`.

## Output

- Corrected measurements: `docs/performance/results/phase-4-3-measurements.json`
- Listing batch comparison: `docs/performance/results/phase-4-3-listing-batch.json`
- JDBC batch comparison: `docs/performance/results/phase-4-3-jdbc-batch.json`
- Concurrent workloads: `docs/performance/results/phase-4-3-concurrent-workloads.json`
- Phase 5 remeasurements: `docs/performance/results/phase-5-measurements.json` and `docs/performance/results/phase-5-concurrent-workloads.json`

Override output files with `-Dperformance.output`, `-Dperformance.listing.output`, `-Dperformance.jdbc.output`, and `-Dperformance.concurrent.output`.

## Historical Phase 4.2 files

Phase 4.2 JSON and markdown remain for traceability. Treat them as SUPERSEDED. HEAVY plan-creation numbers are INVALID_FIXTURE. Single-shot and 8-sample conclusions are INSUFFICIENT_SAMPLES. Replay timings that included JDBC fixture lookups are MEASUREMENT_BOUNDARY_ERROR.

## Reproduction notes

Use the same JVM, PostgreSQL image, and Hikari defaults. Keep setup time separate from measured calls. Local Testcontainers latency is not a production capacity number.
