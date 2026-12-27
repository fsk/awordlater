# Benchmark guide

## Ordinary verification

```bash
./mvnw clean verify
```

This lifecycle does not run `*Perf` classes.

## Performance profile

```bash
./mvnw -Pperformance verify
```

The profile skips Failsafe integration tests and runs:

- `life.awordlater.performance.Phase42MeasurementPerf`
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
| HEAVY PREMIUM | 11 | 101,000 including one 100,000-word premium account |

Generated data includes sessions, meanings, null/empty/multiple synonyms, languages, free/premium accounts, time zones, plans, plan events, and usage history.

## Methodology

- Warm-up iterations run before measured samples
- Elapsed time uses `System.nanoTime()`
- Business timestamps use the injected clock
- P99 is reported only when the sample count is at least 100
- Query counts come from prepared-statement capture
- JDBC batching analysis also records single executions and `executeBatch` counts
- Candidate indexes are created and dropped only inside the disposable benchmark database

## Output

- Baseline: `docs/performance/results/phase-4-2-baseline.json`
- After: `docs/performance/results/phase-4-2-after.json`
- Concurrent workloads: `docs/performance/results/phase-4-2-concurrent-workloads.json`
- Execution plans: `docs/performance/execution-plans/`

Override the main measurement file with `-Dperformance.output=...`.

## Reproduction notes

Use the same JVM, PostgreSQL image, and Hikari defaults. Keep setup time separate from measured calls. Do not treat local Testcontainers latency as a production capacity number.
