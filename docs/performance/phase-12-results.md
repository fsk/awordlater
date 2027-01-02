# Phase 12.2–12.6 measurements

Measured on 2027-01-02 from an isolated source copy (`/tmp/awordlater-p12`) with `./mvnw -B -ntp clean verify`. Java 21.0.2, PostgreSQL 17 Testcontainers, mock AI providers. These numbers are local and noisy. They are not production SLOs and did not change production defaults.

## Random next-card SQL count

`LearningPerformanceIT` recorded one steady-state `FlashcardService.next` after one warm-up call. Prepared statement count stayed constant.

| Vocabulary | Prepared statements | Steady-state next |
|---:|---:|---:|
| 100 | 16 | 5.311 ms |
| 1,000 | 16 | 51.078 ms |
| 10,000 | 16 | 22.756 ms |
| 100,000 | 16 | 199.961 ms |

The 1,000-word sample was slower than the 10,000-word sample. The EXPLAIN plans below show different index choices, so the difference is not a linear vocabulary scan.

## Random next latency percentiles

Warm-up 5, samples 50, after the round was initialized. 100,000-word percentiles were not collected in this run.

| Vocabulary | p50 ms | p95 ms | p99 ms | max ms |
|---:|---:|---:|---:|---:|
| 100 | 4.056 | 7.493 | 17.771 | 17.771 |
| 1,000 | 54.678 | 67.454 | 69.814 | 69.814 |
| 10,000 | 4,445.957 | 4,596.521 | 4,720.841 | 4,720.841 |

The 10,000-word percentile loop is much slower than the single steady-state sample above. The same run also logged Hikari connection-refused warnings from earlier Testcontainer shutdowns. Treat the 10,000-word percentile row as contaminated, not as evidence for a production index change.

## Random pick EXPLAIN ANALYZE

The measured query reads one unselected round row and checks word eligibility.

| Vocabulary | Plan shape | Execution time |
|---:|---|---:|
| 100 | Index Only Scan `idx_learning_study_round_words_pick`, nested `idx_words_owner_eligibility_changed` | 0.264 ms |
| 1,000 | Same pick index, nested `idx_words_owner_updated` with 499 rows removed by filter | 44.515 ms |
| 10,000 | Same pick index, nested `uq_words_owner_id` | 11.517 ms |
| 100,000 | Bitmap Heap Scan on `pk_learning_study_round_words`, nested `uq_words_owner_id`, 99,998 rows | 144.257 ms |

No new production index was added from these plans. The 100,000-word plan still visits nearly the whole round before `LIMIT 1`.

## Adaptive selection distribution

`WeightedCategorySelector` is deterministic. With every listed category continuously available, smooth weighted round-robin produced these exact counts:

| Profile | Selections | Failed | Review | New | Retention |
|---|---:|---:|---:|---:|---:|
| NORMAL | 100 | 30 | 40 | 30 | — |
| NORMAL | 1,000 | 300 | 400 | 300 | — |
| NORMAL | 10,000 | 3,000 | 2,000 | 3,000 | 2,000 |
| HIGH_FAILURE | 1,000 | 500 | 300 | 200 | — |
| REVIEW_BACKLOG | 1,000 | 200 | 600 | 200 | — |
| HIGH_SUCCESS | 1,000 | 100 | 400 | 500 | — |
| NEW_USER | 100 | 0 | 0 | 100 | — |

The 10,000-selection NORMAL row includes retention, which receives half of the review weight.

## AI cache and dictionary scale

`AiCacheSqlMeasurementIT`:

| Path | Prepared statements | Notes |
|---|---:|---|
| In-memory cache hit | 19 | Freshness SQL count 1; meaning-collection SQL count 0 |
| Dictionary miss | 2 | Lookup only, no generation |
| Provider generation and publication | 23 | Mock `abandon` |
| Dictionary hit after cache invalidation | 5 | Loads approved meanings |

`AiDictionaryScaleIT` lookups stayed on `uq_shared_dictionary_entries_key`.

| Entries | Lookup | Freshness EXPLAIN | Lookup EXPLAIN | Generation lookup EXPLAIN |
|---:|---:|---:|---:|---:|
| 10,000 | 5.528 ms | 0.016 ms | 0.055 ms | 0.008 ms |
| 100,000 | 7.012 ms | 0.010 ms | 0.029 ms | 0.004 ms |

No new dictionary index was added. Cache hits still execute freshness validation.
