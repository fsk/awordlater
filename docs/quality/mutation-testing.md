# Mutation testing

PIT runs only with the `mutation` Maven profile. It is not part of `./mvnw clean verify`.

```sh
./mvnw -Pmutation clean test org.pitest:pitest-maven:mutationCoverage
```

PIT 1.19.1 and `pitest-junit5-plugin` 1.2.2 are required for the project's JUnit Platform 1.12.2. Earlier plugin 1.2.1 failed coverage minion startup.

## Scope

Mutated production classes:

- `ReminderPlanner`
- `PlanService`
- `PlanEntity`
- `UsageService`
- `AccountService`
- `CredentialsRequest`
- `WordEntity`
- `PersistenceExceptionClassifier`
- `PersistenceErrorTranslator`
- `SafeDiagnostics`

The run uses focused unit tests. Integration tests, MapStruct implementations, Spring configuration, DTOs without behavior, Lombok-generated methods, and benchmark infrastructure are outside the mutation scope.

Workers: 2. Timeout constant: 8000 ms. Reports: HTML and XML under `target/pit-reports/`.

## Baseline

Official Phase 6 run on 2026-12-29:

| Metric | Result |
|---|---|
| Generated mutations | 189 |
| Killed | 179 (95%) |
| Survived | 9 |
| No coverage | 1 |
| Timed out | 0 |
| Runtime errors | 0 |
| Line coverage of mutated classes | 285/298 (96%) |
| Test strength | 95% |

No mandatory mutation threshold is configured.

| Class | Killed | Survived | No coverage |
|---|---:|---:|---:|
| `AccountService` | 17/17 | 0 | 0 |
| `CredentialsRequest` | 1/1 | 0 | 0 |
| `PersistenceErrorTranslator` | 5/5 | 0 | 0 |
| `PersistenceExceptionClassifier` | 53/62 | 8 | 1 |
| `PlanEntity` | 5/5 | 0 | 0 |
| `PlanService` | 19/19 | 0 | 0 |
| `ReminderPlanner` | 13/13 | 0 | 0 |
| `SafeDiagnostics` | 32/32 | 0 | 0 |
| `UsageService` | 26/27 | 1 | 0 |
| `WordEntity` | 8/8 | 0 | 0 |

## Surviving mutation analysis

These remaining mutants did not change the observable `classify()` or quota outcome under the current production constants. They are documented rather than killed with weaker assertions.

1. `PersistenceExceptionClassifier.choose` line 88, three negated conditionals. A PostgreSQL constraint name is read only from `PSQLException`, and PostgreSQL unique violations include SQLSTATE. If the first preference branch is skipped, the later `postgresWithState` fallback still selects the same exception.
2. `PersistenceExceptionClassifier.choose` line 108, return `null` instead of the first SQLException. This branch runs only when no collected SQLException has SQLSTATE. `classify()` then reports a null SQLSTATE either way. Constraint metadata still requires a `PSQLException`, and those errors carry SQLSTATE in this application.
3. `PersistenceExceptionClassifier.isConnectionFailure` line 69, return `false` for SQLSTATE `08xxx`. `kind()` still maps `08` prefixes to `CONNECTION`, so the public classification stays the same.
4. `PersistenceExceptionClassifier.kind` line 43, `08` return, no coverage. Connection SQLSTATE is classified in `isConnectionFailure` before `kind()` runs. The `kind()` branch is defensive.
5. `PersistenceExceptionClassifier.walk` lines 144-145, `BatchUpdateException` next-exception enqueue. `BatchUpdateException` is a `SQLException`, so `getNextException()` is already visited. The extra branch is redundant.
6. `PersistenceExceptionClassifier.walk` line 124, empty list for a null throwable. `classify(null)` already returns `UNKNOWN` with an empty SQLException list.
7. `UsageService.chargeWordAddition` line 45, removed `validateCharge`. Word addition always charges `1`, and `dailyLimit` is at least `1`, so `validateCharge(account, 1, 0)` cannot reject a free-account word addition. The database upsert still enforces the daily limit.

High-impact survivors found in the first PIT run were killed with additional assertions: exact daily-limit and scheduling boundaries, plan event persistence, reminder-deck reshuffling, synonym replacement, classifier precedence, diagnostic fallbacks, and registration integrity mapping.
