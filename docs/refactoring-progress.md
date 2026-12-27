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

## Verification

- `./mvnw clean verify` → BUILD SUCCESS
- Surefire: 46 tests, Failsafe: 33 tests
- Checkstyle: 0
- SpotBugs: 0
- JaCoCo surefire line 286/313 (91.4%), branch 61/96 (63.5%)
- JaCoCo integration line 188/313 (60.1%), branch 36/96 (37.5%)
- `UsageConcurrencyIT` repeated 3 additional times after the successful verify; 9/9 each run
- Improvement plan Phase 3: daily quota charging is atomic, chronological across days, and rolled back with the business write
- Flyway V1–V9 files were left unchanged
- smoke.py not executed: localhost:8080 and :5432 already in use
