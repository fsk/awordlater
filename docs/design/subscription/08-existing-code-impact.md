# Existing code impact

Status: Phase 8.5 completed the inventory migration. Public membership now reads `EntitlementService`. `accounts.premium` is dropped in V18. Historical V1 still creates the column; later upgrade tests keep that historical insert.

Search covered `premium`, `AccountPrincipal`, `accounts.premium`, and native account inserts. Remaining `premium` occurrences are the public `/v1/me` field, membership configuration, entitlement snapshots, historical migrations, and tests. The inventory table below is the pre-migration snapshot; those production mappings are already removed.

## Transition rule

After Phase 8:

- Subscriptions are the paid-rights source of truth.
- `EntitlementService.resolve(ownerId)` is the decision point.
- `AccountPrincipal` carries identity and zone only.
- `GET /v1/me.premium` is derived.
- No `account.premium() || subscriptionActive` fallback.
- Drop `accounts.premium` in Phase 8.5 with the last code and fixture changes.

## Production inventory

| File | Class | Method / member | Current responsibility | Future change | Phase | Regression risk | Tests |
|---|---|---|---|---|---|---|---|
| `src/main/resources/db/migration/V1__create_accounts.sql` | n/a | `premium boolean` line 6 | Creates the column | Leave V1 immutable. Drop in V17 during 8.5 | 8.5 | High if edited | Migration IT |
| `src/main/java/life/awordlater/account/entity/AccountEntity.java` | `AccountEntity` | field `premium` lines 27-28; constructor lines 31-35 | Persists the flag | Remove field, constructor arg, getter use | 8.5 | High | PersistenceIT, Hibernate validate |
| `src/main/java/life/awordlater/account/mapper/AccountMapper.java` | `AccountMapper` | `toEntity(..., boolean premium)` lines 14-15 | Registration mapping, always `false` from service | Drop premium parameter | 8.5 | Medium | AccountServiceTest |
| `src/main/java/life/awordlater/account/service/AccountService.java` | `AccountService` | `register` lines 63-66 | Creates accounts with `premium=false` | Call mapper without premium | 8.5 | Low | Registration ITs |
| `src/main/java/life/awordlater/account/repository/ActiveAccountProjection.java` | `ActiveAccountProjection` | record line 5 | Session join projection includes premium | Remove premium component | 8.5 | High for auth | SessionAuthenticationIT |
| `src/main/java/life/awordlater/account/repository/SessionRepository.java` | `SessionRepository` | `findActiveAccount` lines 16-24 | One-query identity + premium | Select id and timeZone only | 8.5 | High | SessionAuthenticationIT, SessionLookupEquivalenceIT |
| `src/main/java/life/awordlater/account/service/SessionAccountLookup.java` | `SessionAccountLookup` | `findActiveByTokenDigest` lines 21-27 | Builds `AccountPrincipal` with premium | Stop copying premium | 8.5 | High | SessionAuthenticationIT |
| `src/main/java/life/awordlater/shared/security/AccountPrincipal.java` | `AccountPrincipal` | record line 6 | Authenticated identity including premium | `(UUID id, ZoneId zone)` | 8.5 | High | All controller/service tests using the principal |
| `src/main/java/life/awordlater/shared/security/AuthenticatedAccountLookup.java` | `AuthenticatedAccountLookup` | return type | Auth lookup contract | Unchanged signature; principal shape changes | 8.5 | Medium | BearerTokenFilterTest |
| `src/main/java/life/awordlater/shared/security/BearerTokenFilter.java` | `BearerTokenFilter` | `doFilterInternal` lines 47-54 | Stores principal in the security context | No premium read today; principal type change only | 8.5 | Medium | BearerTokenFilterTest |
| `src/main/java/life/awordlater/usage/service/UsageService.java` | `UsageService` | `currentUsage` line 40; `applyCharge` line 83; `validateCharge` lines 95-97 | Uses `account.premium()` for `/v1/me` and quota bypass | Resolve snapshot under account lock; pass unlimited flags into SQL | 8.5 | High | UsageServiceTest, UsageQuotaIT, UsageConcurrencyIT |
| `src/main/java/life/awordlater/usage/repository/UsageDailyRepository.java` | `UsageDailyRepository` | `charge` lines 46, 59, 72 | Native upsert bypasses cap when `:premium` is true | Replace `:premium` with explicit unlimited flags or skip cap predicates from resolved limits | 8.5 | High | UsageQuotaIT, SqlStatementCaptureIT |
| `src/main/java/life/awordlater/usage/mapper/UsageMapper.java` | `UsageMapper` | `toResponse` lines 13-17 | Maps boolean to JSON | Keep JSON `premium`; source becomes snapshot | 8.5 | Medium | UsageMapperTest, AccountIsolationIT |
| `src/main/java/life/awordlater/usage/dto/response/UsageResponse.java` | `UsageResponse` | record line 6 | Public `/v1/me` body | Keep `premium` field | 8.5 | High if renamed | AccountIsolationIT |
| `src/main/java/life/awordlater/usage/controller/UsageController.java` | `UsageController` | `me` lines 19-21 | Returns current usage | No direct premium read; service derives it | 8.5 | Medium | API contract tests |
| `src/main/java/life/awordlater/word/service/WordService.java` | `WordService` | `add` lines 32-35 | Charges addition through UsageService | No direct premium read; inherits UsageService change | 8.5 | High | Word ITs, quota ITs |
| `src/main/java/life/awordlater/plan/service/PlanService.java` | `PlanService` | `createOrReplay` lines 39-56 | Charges reminders through UsageService | Same as WordService; preserve replay | 8.5 | High | Plan replay ITs |
| `src/main/java/life/awordlater/word/controller/WordController.java` | `WordController` | principal injection | Passes principal through | Principal shape change | 8.5 | Medium | Word ITs |
| `src/main/java/life/awordlater/plan/controller/PlanController.java` | `PlanController` | principal injection | Passes principal through | Principal shape change | 8.5 | Medium | Plan ITs |
| `src/main/java/life/awordlater/shared/configuration/properties/UsageProperties.java` | `UsageProperties` | `dailyLimit` | Free cap 10 | Remain the live charging cap until Phase 8.5; membership properties already own resolver limits | 8.5 | Medium | Usage tests |
| `src/main/resources/application.yml` | n/a | `awordlater.usage.daily-limit` | Free daily cap | Keep until Phase 8.5; `awordlater.membership` now owns resolver limits | 8.5 | Medium | Config tests |
| `src/test/java/life/awordlater/architecture/ArchitectureTest.java` | `ArchitectureTest` | `sharedDoesNotDependOnFeatures` | Shared must not depend on feature packages | `subscription` is now in the forbidden feature list | 8.2 | Medium | ArchUnit |

`AccountRepository.findByIdForUpdate` does not read premium. Keep it as the account lock.

## Test and fixture inventory

| File | Current responsibility | Future change | Phase |
|---|---|---|---|
| `src/test/java/life/awordlater/usage/QuotaFixtures.java` lines 20-33 | Creates account with premium flag and principal | Create Free accounts by default; Premium fixtures insert a subscription after 8.2 | 8.5 |
| `src/test/java/life/awordlater/UsageQuotaIT.java` line 124 | Premium bypass IT | Drive Premium through EntitlementService / subscription fixture | 8.5 |
| `src/test/java/life/awordlater/usage/service/UsageServiceTest.java` lines 62, 222 | Principal premium true/false | Mock EntitlementService snapshot | 8.5 |
| `src/test/java/life/awordlater/plan/service/PlanServiceTest.java` line 70 | Free principal | Drop premium constructor arg | 8.5 |
| `src/test/java/life/awordlater/plan/service/PlanScheduleRulesTest.java` line 59 | Free principal | Same | 8.5 |
| `src/test/java/life/awordlater/account/service/AccountServiceTest.java` lines 83, 87 and similar | Builder and mapper premium false | Remove premium | 8.5 |
| `src/test/java/life/awordlater/PersistenceIT.java` lines 58, 95, 135, 176 | Builder premium false | Remove premium | 8.5 |
| `src/test/java/life/awordlater/SessionAuthenticationIT.java` lines 54-64 | Expects principal premium true from fixture | Expect identity only; Premium tested via entitlement | 8.5 |
| `src/test/java/life/awordlater/AccountIsolationIT.java` line 120 | `/v1/me` JSON keys include premium | Keep key assertion | 8.5 |
| `src/test/java/life/awordlater/usage/mapper/UsageMapperTest.java` | Maps premium | Keep JSON field | 8.5 |
| `src/test/java/life/awordlater/PersistenceClassificationIT.java` lines 40, 51, 136, 147 | Inserts `accounts.premium` | Drop column from INSERT after 8.5 | 8.5 |
| `src/test/java/life/awordlater/LoggingPrivacyIT.java` line 367 | Inserts `accounts.premium` | Same | 8.5 |
| `src/test/java/life/awordlater/performance/DatasetGenerator.java` lines 56-83 | Sets `g % 5 = 0` and extra premium account | Insert subscription rows or accept Free; keep dataset sizes | 8.5 |
| `src/test/java/life/awordlater/performance/BenchmarkAccounts.java` lines 29-116 | Reads `accounts.premium` | Read entitlement or fixture subscription | 8.5 |
| `src/test/java/life/awordlater/performance/DatasetFixtureSelectionIT.java` | Asserts premium fixtures | Align with new fixture source | 8.5 |
| `src/test/java/life/awordlater/performance/Phase43MeasurementPerf.java` lines 250, 542, 684 | Inserts/reads premium | Same | 8.5 |
| `src/test/java/life/awordlater/performance/ConcurrentWorkloadPerf.java` | Uses premium ordinary accounts | Same | 8.5 |
| `src/test/java/life/awordlater/performance/TwoQuerySessionLookup.java` lines 31-33 | Builds principal with `account.isPremium()` | Drop premium | 8.5 |
| `src/test/java/life/awordlater/performance/DatasetSpec.java` | `HEAVY_PREMIUM` dataset name | Name may stay as a large-dictionary dataset; access comes from subscription fixture | 8.5 |

## Documentation inventory

| File | Current statement | Future change |
|---|---|---|
| `docs/api-contract.md` | `/v1/me` returns `premium` | Keep field; note derivation after implementation |
| `docs/architecture.md` | Current ER includes `accounts.premium` | Update only when the column is actually dropped |
| `docs/review/business-rule-traceability.md` | Premium is an account flag | Update after implementation |
| `README.md` | Current Premium flag behavior | Update after implementation |

## Session lookup impact

Keep the one-query session join. Remove only the premium column from the projection. Entitlement is a second query only on operations that need membership. That avoids putting a 30-day session in charge of a time-bounded grant, and avoids an entitlement N+1.

## Freshness

Do not cache Premium on the principal. A cancelled or expired grant must be visible on the next charged operation. Resolve inside the business transaction after the account lock when the result affects a write.
