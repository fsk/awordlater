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

The merge runs after Failsafe. Missing unit or integration execution files fail the build instead of producing a partial merged report. `clean` removes stale execution data.

## Exclusions

Only generated MapStruct implementations are excluded: `**/*MapperImpl.class`.

Handwritten services, controllers, repositories, validators, classifiers, authentication, entities, scheduling, and quota logic remain in the report. Lombok-generated accessors are filtered by JaCoCo's default annotation filtering when present on the compiled classes.

## Measured coverage

Numbers below come from the successful `./mvnw -B -ntp clean verify` on 2026-12-29 after Phase 6 tests were added.

| Scope | Class | Method | Line | Branch | Instruction |
|---|---|---|---|---|---|
| Unit | 53/53 | 129/142 | 483/548 (88.1%) | 222/281 (79.0%) | 2266/2601 (87.1%) |
| Integration | 53/53 | 128/142 | 444/548 (81.0%) | 158/281 (56.2%) | 2144/2601 (82.4%) |
| Merged | 53/53 | 135/142 | 509/548 (92.9%) | 232/281 (82.6%) | 2405/2601 (92.5%) |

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
| `plan.*` | 67/67 (100%) | 28/28 (100%) |
| `shared.configuration` | 8/8 (100%) | n/a |
| `shared.exception` | 198/226 (87.6%) | 133/163 (81.6%) |
| `shared.logging` | 11/11 (100%) | 4/4 (100%) |
| `shared.persistence` | 1/7 (14.3%) | 0/10 (0.0%) |
| `shared.security` | 69/71 (97.2%) | 8/10 (80.0%) |
| `usage.service` | 42/42 (100%) | 26/28 (92.9%) |
| `word.*` | 38/38 (100%) | 8/8 (100%) |

## Lowest production classes

| Class | Line | Missed branches |
|---|---|---|
| `BaseEntity` | 1/7 (14.3%) | 10 |
| `AwordlaterApplication` | 1/3 (33.3%) | 0 |
| `GlobalExceptionHandler` | 29/54 (53.7%) | 15 |
| `TokenService` | 11/13 (84.6%) | 1 |
| `AccountLockRepository` | 7/8 (87.5%) | 2 |
| `PersistenceErrorTranslator` | 9/10 (90.0%) | 2 |
| `PersistenceExceptionClassifier` | 86/88 (97.7%) | 8 |
| `AccountService` | 45/45 (100%) | 3 |
| `SafeDiagnostics` | 32/32 (100%) | 3 |

## Important uncovered business branches

These remaining gaps are real, but they sit mostly in defensive or framework paths rather than untested quota or scheduling rules:

1. `BaseEntity.equals` / `hashCode` identity branches for null, different type, and missing id.
2. `GlobalExceptionHandler` 5xx framework paths inherited from `ResponseEntityExceptionHandler`, including uncommon write failures.
3. `GlobalExceptionHandler.translatePersistence` connection versus unknown infrastructure mapping when the request is not a servlet request.
4. `PersistenceExceptionClassifier.kind` SQLSTATE `08` branch, which is reached only if connection classification did not already return.
5. `PersistenceExceptionClassifier.choose` fallback when every collected SQLException lacks SQLSTATE.
6. `AccountService.login` bcrypt byte-limit rejection after a matching account lookup.
7. `UsageService.validateCharge` premium path that still rejects negative or zero internal amounts.
8. `AccountLockRepository` missing-account lock branch.
9. `TokenService` malformed token branch that is already rejected by the authentication filter.
10. `PersistenceErrorTranslator` null-failure defensive branch.

No production class was excluded to raise the percentages. No trivial tests were added solely to execute `equals` or `main`.
