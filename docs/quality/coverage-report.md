# Coverage report

JaCoCo 0.8.13 records unit and integration execution separately, then merges the raw execution data. Combined percentages are never computed by averaging the two reports.

## Methodology

`./mvnw clean verify` writes:

- `target/jacoco-unit.exec`
- `target/jacoco-integration.exec`
- `target/jacoco-merged.exec`

HTML, XML, and CSV reports:

- `target/site/jacoco-unit/`
- `target/site/jacoco-integration/`
- `target/site/jacoco-merged/`

The merge runs after Failsafe. Missing, empty, or unreadable unit, integration, or merged execution files fail the build. The merged XML report must also exist and contain LINE and BRANCH counters. `clean` removes stale execution data.

## Exclusions

Only generated MapStruct implementations are excluded: `**/*MapperImpl.class`.

Handwritten services, controllers, repositories, validators, classifiers, authentication, entities, scheduling, and quota logic remain in the report. Lombok-generated accessors are filtered by JaCoCo's default annotation filtering when present on the compiled classes.

## Measured coverage

Phase 8.6 isolated `./mvnw -B -ntp clean verify` on 2026-12-31 recorded merged line 2438/2604 (93.63%) and merged branch 1166/1475 (79.05%) across 102 classes. Later review reports own the current merged totals.

Numbers below come from the successful `./mvnw -B -ntp clean verify` on 2026-12-29 after Phase 7 tests were added.

| Scope | Class | Method | Line | Branch | Instruction |
|---|---|---|---|---|---|
| Unit | 55/55 | 139/152 | 529/596 (88.8%) | 257/323 (79.6%) | 2444/2784 (87.8%) |
| Integration | 55/55 | 143/152 | 530/596 (88.9%) | 211/323 (65.3%) | 2516/2784 (90.4%) |
| Merged | 55/55 | 147/152 | 571/596 (95.8%) | 274/323 (84.8%) | 2665/2784 (95.7%) |

Merged line coverage is above the 90% objective. Merged branch coverage is above the 75% objective. JaCoCo checks those two merged minima during `verify`.

## Package summary (merged)

| Package | Line | Branch |
|---|---|---|
| `life.awordlater` | 1/3 (33.3%) | n/a |
| `account.controller` | 4/4 (100%) | n/a |
| `account.dto.request` | 2/2 (100%) | n/a |
| `account.dto.response` | 1/1 (100%) | n/a |
| `account.entity` | 11/11 (100%) | n/a |
| `account.repository` | 8/9 (88.9%) | 6/8 (75.0%) |
| `account.service` | 45/45 (100%) | 19/22 (86.4%) |
| `plan.service` | 54/54 (100%) | 26/26 (100%) |
| `shared.configuration` | 8/8 (100%) | n/a |
| `shared.exception` | 213/225 (94.7%) | 135/161 (83.9%) |
| `shared.logging` | 49/51 (96.1%) | 40/44 (90.9%) |
| `shared.persistence` | 1/7 (14.3%) | 0/10 (0.0%) |
| `shared.security` | 69/71 (97.2%) | 8/10 (80.0%) |
| `usage.service` | 42/42 (100%) | 26/28 (92.9%) |
| `word.entity` | 17/17 (100%) | 6/6 (100%) |
| `word.service` | 13/13 (100%) | 2/2 (100%) |

## Lowest production classes

| Class | Line | Missed branches |
|---|---|---|
| `BaseEntity` | 1/7 (14.3%) | 10 |
| `AwordlaterApplication` | 1/3 (33.3%) | 0 |
| `GlobalExceptionHandler` | 43/54 (79.6%) | 12 |
| `TokenService` | 11/13 (84.6%) | 1 |
| `AccountLockRepository` | 7/8 (87.5%) | 2 |
| `PersistenceErrorTranslator` | 9/10 (90.0%) | 2 |
| `LoggingPrivacyConfiguration` | 11/12 (91.7%) | 1 |
| `RejectedValueLogFilter` | 27/28 (96.4%) | 3 |
| `AccountService` | 45/45 (100%) | 3 |

## Important uncovered business branches

These remaining gaps are real, but they sit mostly in defensive or framework paths rather than untested quota or scheduling rules:

1. `BaseEntity.equals` / `hashCode` identity branches for null, different type, and missing id.
2. `GlobalExceptionHandler` 5xx framework paths inherited from `ResponseEntityExceptionHandler`, including uncommon write failures.
3. `GlobalExceptionHandler.translatePersistence` connection versus unknown infrastructure mapping when the request is not a servlet request.
4. `PersistenceExceptionClassifier.choose` fallback when every collected SQLException lacks SQLSTATE.
5. `RejectedValueLogFilter` cyclic throwable walk and blank-text branches.
6. `AccountService.login` bcrypt byte-limit rejection after a matching account lookup.
7. `UsageService.validateCharge` premium path that still rejects negative or zero internal amounts.
8. `AccountLockRepository` missing-account lock branch.
9. `TokenService` malformed token branch that is already rejected by the authentication filter.
10. `PersistenceErrorTranslator` null-failure defensive branch.

No production class was excluded to raise the percentages. No trivial tests were added solely to execute `equals` or `main`.
