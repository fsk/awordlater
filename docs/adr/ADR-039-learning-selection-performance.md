# ADR-039 Learning selection performance strategy

Status: APPROVED

## Context

Random next-card selection previously filtered round rows with a correlated `EXISTS` predicate and `OFFSET 0`. On a 100,000-word round the historical plan scanned almost the entire round before returning one card.

## Decision

Steady-state selection walks unselected round rows and checks word eligibility with a primary-key `EXISTS` predicate. A direct join from round rows to `words` was measured and rejected: PostgreSQL chose a nested loop with a join filter and scanned the owner's vocabulary once per unselected round row.

Eligibility synchronization inserts only words whose `eligibility_revision` is newer than the round watermark, except when a new round or a scope change requires a full eligible insert.

Premium, selected-pair, and single-pair eligibility predicates are chosen in Java. The language-pair `EXISTS` scan is omitted for Premium accounts so a generic prepared plan cannot evaluate that correlated subquery for every vocabulary row.

The service does not scan the full vocabulary on every next request, does not order by `random()` over the complete vocabulary, and does not materialize the round in Java. V40 adds `idx_learning_study_round_words_unselected` on `(round_id, selection_key, word_id) WHERE selected_at IS NULL` so the ordered `LIMIT 1` pick can stop at the first eligible unselected card.

Account locking remains the concurrency boundary. Selection correctness does not depend on JVM locks or in-memory caches.

## Consequences

Query counts stay bounded as vocabulary grows. Local latency targets are engineering measurements, not permission to weaken eligibility or round semantics. If a measured target is missed, the actual plan and remaining bottleneck are recorded.
