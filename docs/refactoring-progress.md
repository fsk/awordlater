# AWordLater refactoring progress

Baseline (Phase 0): `mvn -B test` → 5 tests, 0 failures. Git repository yok. Docker kullanılabilir.

| Phase | Status | Notes |
|---|---|---|
| 0 Repository analysis | COMPLETED | Liquibase + JSONB schema; API empty error bodies; no TypeScript frontend |
| 1 Fundamental principles | COMPLETED | |
| 2 Feature packages | COMPLETED | Empty packages omitted |
| 3 Database redesign | COMPLETED | JSONB removed; synonyms_specified preserves null vs [] |
| 4 Flyway migrations | COMPLETED | Replaced later by the clean V1–V9 greenfield history |
| 5 Base entity hierarchy | COMPLETED | |
| 6 Entity design and Lombok | COMPLETED | |
| 7 Entity relationships | COMPLETED | No FK from plan_events.word_id to words.id |
| 8 MapStruct | COMPLETED | |
| 9 DTO design | COMPLETED | External JSON names preserved |
| 10 Service and transactions | COMPLETED | |
| 11 Validation | COMPLETED | |
| 12 Exception handling | COMPLETED | Empty error bodies preserved; X-Trace-Id header |
| 13 REST API standards | COMPLETED | Plan PUT still returns event array |
| 14 Configuration | COMPLETED | |
| 15 Date and time | COMPLETED | Plan timestamps truncated to microseconds |
| 16 Logging and MDC | COMPLETED | |
| 17 Security compatibility | COMPLETED | |
| 18 Testing | COMPLETED | 21 tests, 0 failures |
| 19 Static analysis | COMPLETED | Checkstyle 0, SpotBugs 0 |
| 20 Persistence review | COMPLETED | BatchSize on word collections; plan events EntityGraph |
| 21 Documentation | COMPLETED | |
| 22 Final verification | COMPLETED | `./mvnw clean verify` SUCCESS; smoke.py blocked by occupied 8080/5432 |

## Documented conflicts

- Phase 12 structured `ErrorResponse` bodies would change the current empty error-body contract. HTTP status codes stay; error bodies remain empty. `traceId` is returned as `X-Trace-Id`.
- PUT `/v1/plans/{id}` returns a JSON array of events, not a `PlanResponse` object. Array shape is preserved.

## Backend improvement plan

The project has never been deployed. Development continues on a clean schema.

| Phase | Status | Notes |
|---|---|---|
| 1 Flyway greenfield schema | COMPLETED | V1–V9 create the final relational schema; baseline-on-migrate is false; Liquibase remains absent |
| 2 MapStruct and Lombok mapping | COMPLETED | Services no longer build entities or assemble usage responses by hand |
| 3 Daily usage quota consistency | COMPLETED | UsageService owns local dates and explicit charge APIs; PostgreSQL upsert enforces insert and update limits; word/plan writes share the quota transaction |
| 3.1 Quota review fixes | COMPLETED | Account locking is once per business operation; concurrency assertions are exact; service-level rollback and persistence-context reads are covered |
| 4.1 Repository and persistence review | COMPLETED | Word ID projection, account lock encapsulation, write/read lock classification, multi-day concurrency, rollback cause checks, and usage input validation |
| 4.2 Performance measurement and review fixes | COMPLETED | Review findings B1–B5 resolved. Baseline and after measurements recorded under `docs/performance/`. Evidence-based changes: session join projection, collection batch size 128, JDBC batch size 50. No V10 index migration. Phase 4.3 later marked those benchmark numbers SUPERSEDED. |
| 4.3 Benchmark correctness and methodology | COMPLETED | Seven review findings resolved. Corrected harness remeasured datasets, session projection, verified batch sizes 16/32/64/128, JDBC batch 0/25/50/100, and concurrent workloads. Production defaults kept: join projection, batch fetch 128, JDBC batch 50. Historical Phase 4.2 numbers are SUPERSEDED. |
| 5 Benchmark corrections and exception handling | COMPLETED | Session lookups share transactional proxies. Warm-up has one owner. Concurrent fixtures are restored per workload. HEAVY replay uses the 100,000-word premium account. Task timeouts use monotonic deadlines. Exception handling is centralized; public HTTP contracts stay unchanged. |
| 6 Quality, coverage, mutation testing, and CI | COMPLETED | Seven review findings resolved. Merged JaCoCo, focused PIT profile, API isolation tests, and GitHub Actions workflows added. Public HTTP contracts stay unchanged. |
| 7 Final backend review | COMPLETED | Six remaining review findings addressed. Logging privacy, unresolved-route diagnostics, classifier precedence, deterministic planner tests, and fail-closed coverage gates landed. Public HTTP contracts stay unchanged. |
| 8.1 Subscription architecture | COMPLETED | Documentation and review findings R-01–R-06. |
| 8.2 Subscription persistence | COMPLETED | V10–V12, entities, repositories, persistence tests, and R-07–R-17 persistence resolutions. `accounts.premium` remains. EntitlementService and payment orchestration are not started. |
| 8.3 Entitlement resolution | COMPLETED | V13 integrity corrections, membership models, EntitlementService, and R-18–R-24. Public API still uses `accounts.premium`. |
| 8.4 Subscription lifecycle | COMPLETED | V14 lifecycle integrity, SubscriptionService, MockPaymentProvider, and R-25–R-31. Public API still uses `accounts.premium`. Phase 8.5 is not started. |
| 8.4.1 Subscription lifecycle hardening | COMPLETED | V15 financial integrity and R-32–R-41. Public API still uses `accounts.premium`. Phase 8.5 is not started. |
| 8.4.2 Subscription financial consistency | COMPLETED | V16 payment coverage, paid plan transitions, purchase attempt fencing, and R42–R49. Public API still uses `accounts.premium`. Phase 8.5 is not started. |
| 8.4.3 Subscription coverage model | COMPLETED | V17 payment-period coverage, disconnected periods, grace isolation, expired and superseded refunds, and R50–R59. Public API still used `accounts.premium` at that phase. |
| 8.4.4 Final subscription corrections | COMPLETED | R60–R65: refunded-period repurchase identity, effective plan validation, stronger concurrency assertions, two-context restart recovery, mutation scope, and removal of `grantsPremiumAt`. |
| 8.5 Membership integration | COMPLETED | `EntitlementService` owns `/v1/me` and quotas. V18 drops `accounts.premium`. Authentication principal no longer carries Premium. |
| 8.6 Concurrency and regression verification | COMPLETED | Membership transition, quota concurrency, authorization, mock isolation, SQL measurement, and invariant suites. |
| 8.7 Final membership stabilization | COMPLETED | R66–R71. Independent daily quotas, durable renewal commands, confirmed-charge preservation after cancellation, focused refund queries, and consistent evaluation time. |
| 9 Device and session management | COMPLETED | V20 devices, installation credentials, Free 1 / Premium 3 limits, v2 login, selection tokens, and downgrade retain. |
| 10 Multilingual vocabulary | COMPLETED | V21 senses, lexical relations, examples, BCP 47 pairs, recycle bin, and `/v2/words`. |
| 10.1 API consolidation | COMPLETED | OPTION C. Supported application APIs moved to `/v1`. V22 drops unclassified vocabulary storage. V23 locks a completed Free language pair. |
| 10.2 Vocabulary and membership corrections | COMPLETED | R82–R88. V24 unknown renewal outcomes. V25 vocabulary content revision. |
| 11 AI dictionary infrastructure | COMPLETED | Mock generator/validator, shared dictionary, Caffeine, AI quota. V26–V27. Real providers remain deferred. |
| 11.1 AI reliability verification | COMPLETED | Concurrency, cache, quota, isolation, and mock-quality orchestration tests. |
| 11.2 AI reliability and consistency hardening | COMPLETED | R89–R100. V28 provenance and content revision. Dedicated provider executor. |
| 12 Flashcards and learning engine | COMPLETED | V29 learning progress, random cycles, spaced repetition, learned words. |
| 12.1 Learning reliability and verification | COMPLETED | Concurrency, restart, rollback, security, and measurement suites. |
| 12.2 Learning correctness and integrity | COMPLETED | R101–R110. Durable rounds, snapshots, ownership, stale cards. |
| 12.3 Adaptive weighted learning | COMPLETED | Selection version 2. Profiles and smooth weighted round-robin. |
| 12.4 Long-term memory retention | COMPLETED | Premium 30/60/90-day retention checks. |
| 12.5 Remaining AI reliability | COMPLETED | Cache SQL measurement, monotonic waits, multi-instance and scale checks. |
| 12.6 Performance, concurrency, durability | COMPLETED | Learning and AI measurement, concurrency, rollback, and security suites. |
| 12.7 Learning correctness and lifecycle | COMPLETED | R111–R120. Reactivation, learning revision, delivery snapshots, V36–V39. |
| 12.8 Performance and FlashcardService refactor | COMPLETED | PK eligibility checks, V40 unselected pick index, and orchestration split. |
| 12.9 Remaining findings and verification | COMPLETED | Remaining Phase 11/12 findings and lifecycle invariants. Phase 13 is not started. |

## Phase 3.1 review findings

Independent review of `f762144c610082799173d6173c37ff3702629580` identified four issues.

1. Redundant pessimistic account locking. Plan creation locked the account, then `UsageService.charge()` locked it again for every reminder day. Multi-day plan creation issued 3 `FOR NO KEY UPDATE` statements. Fix: lock once in `chargeReminders`, skip a second lock when the persistence context already holds `PESSIMISTIC_WRITE`. After the fix both word creation and multi-day plan creation issue 1 account lock query.
2. Weak concurrency assertions. `concurrentWordAndPlanCreationForSameAccountDoesNotDeadlock` accepted any mix of success and rejection. Conflicting plan payloads only required at least one success. Fix: exact success/rejection counts, persisted rows, quota totals, and equivalent replayed events.
3. Rollback tests composed repository calls inside `TransactionTemplate`. They did not prove `WordService.add()` or `PlanService.createOrReplay()` transaction boundaries. Fix: invoke the Spring proxies directly and fail persistence with a blank meaning check or a test-only plan insert trigger.
4. Persistence-context stale reads. Native upsert left a previously loaded `UsageDailyEntity` unchanged. `currentUsage()` now uses a constructor projection. Characterization test shows the managed entity stays stale while JDBC and `currentUsage()` return the updated counters.

Lock order remains accounts → usage_daily → business rows. Plan idempotency still depends on `PlanService` taking the account lock before looking up `clientPlanId`.

## Phase 4.1 repository review

Independent follow-up after Phase 3.1 focused on repository queries, persistence responsibility, and remaining review findings.

1. Plan creation loaded full `WordEntity` rows only to collect identifiers. `WordRepository.findIdsByOwnerId` now selects `words.id`. Measured before: 1 query selecting all word columns and 2 `WordEntity` loads for a 2-word dictionary. Measured after: 1 query `select we1_0.id from words we1_0 where we1_0.owner_id=?`, 0 `WordEntity` loads, 0 collection loads.
2. `UsageService` inspected `EntityManager` lock modes. That persistence check moved to `AccountLockRepository`. Services no longer depend on `EntityManager`.
3. Repository review kept `existsByEmail`, `findByOwnerIdAndUsageDate`, and the native quota upsert. `WordRepository.findByOwnerId` was removed after the projection replaced its only production caller. `UsageMapper.toCounts(UsageDailyEntity)` was unused in production and removed.
4. SQL capture now separates account write locks (`FOR UPDATE`, `FOR NO KEY UPDATE`) from read locks (`FOR SHARE`, `FOR KEY SHARE`). Measured account write locks remain 1 and account SELECT counts remain 1 for word creation, single-day plan creation, multi-day plan creation, and plan replay. Account read locks measured 0.
5. Concurrency coverage now includes transactions that charge both calendar dates in one operation, including opposite input orders.
6. Rollback tests assert PostgreSQL constraint `ck_word_meanings_not_blank` / SQLSTATE `23514` and the test-only plan insert trigger identifier `AWORDLATER_TEST_PLAN_INSERT`.
7. `chargeReminders` rejects null maps, empty maps, null keys, null counts, zero counts, and negative counts before locking or quota writes.

## Phase 4.2 performance and review fixes

Independent follow-up after Phase 4.1 required review corrections, reproducible measurements, and only evidence-based optimizations.

1. `UsageConcurrencyIT` now covers the case where the second calendar day is the one with insufficient quota. Twelve concurrent multi-day charges produce exactly one success and eleven `DAILY_LIMIT_EXCEEDED` rejections, with final counts DAY=1 and NEXT_DAY=10.
2. `AccountLockRepository.lockIfPresent` reports whether the account exists. `AccountLockService` translates a missing account into `UNAUTHORIZED`. Repositories no longer depend on business exceptions.
3. `AccountLockRepository` keeps the `contains()` guard around `getLockMode()`. `AccountLockLifecycleIT` records that `getReference()` does not issue a hidden account SELECT on this Hibernate provider.
4. `UsageService.validatedReminderCharges()` copies immutable `Map.entry` snapshots before locking.
5. Documentation now names the actual words index `idx_words_owner_updated ON words(owner_id, updated_at DESC)`.

Measured production changes:

- Session authentication uses one join projection.
- Word collection `@BatchSize` is 128.
- Hibernate JDBC batch size is 50 with ordered inserts and updates.

Rejected candidates: new indexes, listing DTO projection, `ORDER BY RANDOM()` scheduling, and pool-size increases.

## Phase 5 review findings

Independent follow-up after Phase 4.3 required five remaining benchmark corrections and production-grade exception handling.

1. Historical `TwoQuerySessionLookup` is a Spring-managed test bean. Both session implementations now run through transactional proxies. `SessionLookupEquivalenceIT` checks valid, expired, missing, and deleted-account lookups.
2. `RepeatedMeasurements.measure()` is the only warm-up owner. Listing, UUID projection, plan replay, session authentication, and listing-batch comparison record `actualInvocations = warmup + samples`.
3. `ConcurrentWorkloadPerf` restores words, meanings, synonyms, plans, plan events, and usage before each independent workload. Restoration stays outside timed measurements. Every scenario started from 10,000 words.
4. HEAVY plan replay uses the extra premium account with 100,000 words, `premium=true`, and timezone UTC.
5. `ConcurrentWorkloadRunner` applies task timeout from execution start and workload timeout from monotonic elapsed time. Completed successes are not reclassified as timeouts.

Exception handling now classifies PostgreSQL failures by SQLSTATE and constraint name. Duplicate email remains 409. Unrelated integrity failures stay 500. Public error bodies remain empty.

## Verification

- `./mvnw clean verify` → BUILD SUCCESS
- Surefire: 91 tests, Failsafe: 75 tests, total 166
- Checkstyle: 0
- SpotBugs: 0
- Spotless: clean
- ArchUnit: 18 tests
- JaCoCo surefire line 387/484 (80.0%), branch 126/202 (62.4%)
- JaCoCo integration line 378/484 (78.1%), branch 110/202 (54.5%)
- `UsageConcurrencyIT`, `ConcurrentRegistrationIT`, and `OptimisticLockingIT` repeated 3 additional times after the successful verify; each run exited 0
- `./mvnw -Pperformance verify -Dtest=Phase43MeasurementPerf,ConcurrentWorkloadPerf` → SUCCESS
- `./mvnw -Pperformance verify -Dtest=ListingBatchTuningPerf` → SUCCESS
- Flyway V1–V9 files were left unchanged
- smoke.py passed against an isolated application on port 18080 and disposable PostgreSQL on port 55432
- localhost:8080 and :5432 were left running
- Phase 4.3 session, listing warm-up, HEAVY ordinary-only replay, listing-batch warm-up, and concurrent-workload numbers are marked SUPERSEDED

## Phase 11.2 / 12 / 12.1 verification

Isolated `./mvnw clean verify` on 2027-01-02:

- BUILD SUCCESS
- Surefire: 349 tests, Failsafe: 502 tests
- Checkstyle: 0
- SpotBugs: 0
- Spotless: 446 files clean
- ArchUnit: 41 tests
- Flyway current version: 35
- JaCoCo merged line 5344/5724, branch 2059/2647

Daily Challenge, notifications, offline sync, and real AI providers remain unimplemented.

## Phase 12.2–12.6 verification

Isolated `./mvnw -B -ntp clean verify` on 2027-01-02, after the IDE-corrupted workspace `target/` was left untouched:

- BUILD SUCCESS
- Surefire: 377 tests, Failsafe: 539 tests, total 916
- Checkstyle: 0
- SpotBugs: 0
- Spotless: clean
- ArchUnit: 42 tests
- Flyway current version: 35
- JaCoCo merged line 6,001/6,393 (93.87%), branch 2,222/2,842 (78.18%)
- PIT: 1,009 mutations, 955 killed (95%), 44 survived, 10 without coverage
- `LearningConcurrencyIT`: five additional Failsafe runs, 16 tests, 0 failures
- Isolated `smoke.py` passed on port 18080 against disposable PostgreSQL on 55432

Phase 13 Daily Challenge remains unimplemented.
