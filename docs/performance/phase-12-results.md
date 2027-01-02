# Phase 12 measurements

## Phase 12.8 selection measurements

Measured on 2027-01-02 from the isolated source copy `/tmp/awordlater-p129` during `./mvnw -B -ntp clean verify`. Java 21.0.2, PostgreSQL 17 Testcontainers. Dataset: new active Premium vocabulary with one sense per word. Warm-up 10, samples 100. These numbers are local and noisy.

A direct join from round rows to `words` was measured first and rejected. At 10,000 words that plan used a nested-loop join filter, removed 49,981,044 rows, and executed in 6481.624 ms. Steady-state next then took 5480.090 ms.

After the rewrite, the 1,000 / 10,000 / 100,000-word plans use `idx_learning_study_round_words_unselected` and `pk_words`, return one candidate, and stop.

| Vocabulary | Prepared statements | Steady-state next | Pick execution |
|---:|---:|---:|---:|
| 100 | 17 | 5.835 ms | 0.083 ms |
| 1,000 | 17 | 10.910 ms | 0.058 ms |
| 10,000 | 17 | 11.920 ms | 0.065 ms |
| 100,000 | 17 | 12.750 ms | 0.107 ms |

| Mode | Vocabulary | p50 ms | p95 ms | p99 ms | max ms | avg ms | failed |
|---|---:|---:|---:|---:|---:|---:|---:|
| RANDOM | 100 | 7.897 | 22.926 | 55.102 | 97.805 | 11.033 | 0 |
| RANDOM | 1,000 | 3.951 | 5.759 | 7.594 | 9.120 | 4.176 | 0 |
| RANDOM | 10,000 | 4.715 | 11.180 | 16.444 | 18.350 | 5.609 | 0 |
| RANDOM | 100,000 | 4.114 | 11.308 | 19.255 | 20.286 | 4.911 | 0 |
| SPACED_REPETITION | 100 | 5.684 | 8.345 | 12.697 | 31.614 | 6.321 | 0 |
| SPACED_REPETITION | 1,000 | 5.501 | 7.399 | 8.759 | 8.960 | 5.672 | 0 |
| SPACED_REPETITION | 10,000 | 5.505 | 9.181 | 12.563 | 18.373 | 5.935 | 0 |
| SPACED_REPETITION | 100,000 | 7.545 | 14.878 | 26.777 | 31.728 | 8.512 | 0 |

The 100,000-word random p95 is below 50 ms. The 100,000-word spaced p95 is below 100 ms. The 100-word random p99 is noisier than the larger datasets.

The 100,000-word pick used `idx_learning_study_round_words_unselected` and `pk_words`, 10 shared buffer hits, 2 heap fetches, planning 0.389 ms, and execution 0.107 ms. Account-lock duration was not isolated from the rest of `FlashcardService.next`.

Empty vocabulary, initial round creation, near-exhausted rounds, rollover, continuous additions, reactivation, adaptive evaluation, retention selection, assessment, replay, `NO_DUE`, progress, and history pagination were not given separate percentile loops in this run.

## Phase 12.2–12.6 measurements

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
