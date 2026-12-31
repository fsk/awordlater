# Architecture

AWordLater is a single Spring Boot 3.5 / Java 21 API.

This document describes the current implementation. Target product architecture is in [design/target-architecture.md](design/target-architecture.md). Product specifications are in [product/README.md](product/README.md). Subscription persistence, entitlement resolution, mock subscription lifecycle orchestration, and public membership integration are implemented. Design notes are in [design/subscription/README.md](design/subscription/README.md). `accounts.premium` is removed. `EntitlementService` is the membership decision point. `GET /v1/me.premium` remains the public JSON field.

## Packages

```
life.awordlater
├── account/{controller,service,repository,entity,mapper,dto}
├── word/{controller,service,repository,entity,mapper,dto}
├── plan/{controller,service,repository,entity,mapper,dto}
├── usage/{controller,service,repository,entity,mapper,dto}
├── subscription/{entity,repository,model,service,provider,config}
├── device/{controller,service,repository,entity,mapper,dto,security,model}
└── shared/{configuration,exception,mapper,persistence,security,logging}
```

Empty packages are omitted. MapStruct mappers use `CentralMapperConfig`. Services keep validation, encoding, token handling, and transactions.

## Persistence

```mermaid
erDiagram
    accounts ||--o{ sessions : owns
    accounts ||--o{ words : owns
    accounts ||--o{ plans : owns
    accounts ||--o{ usage_daily : owns
    accounts ||--o{ subscriptions : owns
    accounts ||--o{ subscription_transactions : owns
    subscriptions ||--o{ subscription_transactions : records
    words ||--o{ word_meanings : has
    words ||--o{ word_synonyms : has
    plans ||--o{ plan_events : has
    accounts {
        uuid id PK
        varchar email UK
        text password_hash
        text time_zone
        timestamptz created_at
        timestamptz updated_at
        bigint version
    }
    sessions {
        uuid id PK
        text token_digest UK
        uuid owner_id FK
        timestamptz expires_at
    }
    words {
        uuid id PK
        uuid owner_id FK
        varchar word
        varchar language
        boolean synonyms_specified
        bigint version
    }
    word_meanings {
        uuid word_id PK
        int position PK
        varchar meaning
    }
    word_synonyms {
        uuid word_id PK
        int position PK
        varchar synonym
    }
    plans {
        uuid id PK
        uuid owner_id
        uuid client_plan_id
        timestamptz start_at
        int minutes
        int reminder_count
    }
    plan_events {
        uuid id PK
        uuid plan_id FK
        uuid word_id
        timestamptz scheduled_at
        int position
    }
    usage_daily {
        uuid id PK
        uuid owner_id
        date usage_date
        int addition_count
        int reminder_count
    }
    subscriptions {
        boolean pending_plan_confirmed
        uuid id PK
        uuid owner_id FK
        varchar plan
        varchar status
        varchar provider
        timestamptz started_at
        timestamptz expires_at
        timestamptz current_period_start
        bigint version
    }
    subscription_transactions {
        uuid id PK
        uuid owner_id FK
        uuid subscription_id FK
        varchar provider_event_id
        varchar event_fingerprint
        numeric amount
        timestamptz coverage_start_at
        timestamptz coverage_end_at
        varchar purchased_plan
    }
```

`plan_events.word_id` has no FK to `words.id`, so deleting a word leaves historical plan events intact.

## Entities

- `BaseEntity`: generated UUID id
- `AuditableEntity`: `createdAt`, `updatedAt`
- `VersionedEntity`: optimistic lock
- `AccountEntity`, `WordEntity`, `SubscriptionEntity` extend `VersionedEntity`
- `SessionEntity`, `PlanEntity`, `UsageDailyEntity` extend `AuditableEntity`
- `PlanEventEntity`, `SubscriptionTransactionEntity` extend `BaseEntity`
- `SubscriptionTransactionEntity` is immutable history

## API compatibility

Legacy `/v1` JSON is unchanged:

- Word responses remain `{id, content:{word, meanings, synonyms, language}}`
- Plan PUT still returns `[{at, wordId}, ...]`
- `GET /v1/me` still returns `{premium, day, zone, used:{additions, reminders}}`
- Legacy error responses keep empty bodies and the original status codes

Versioned additions:

- `POST /v2/register` and `POST /v2/login` bind sessions to devices
- `/v1/me/devices` lists and manages registered devices
- `/v2/words` stores multilingual senses; duplicate conflicts return `{code, wordId, deleted}`
- `POST /v1/register` and `POST /v1/login` fail closed

## Exception handling

`life.awordlater.shared.exception` owns `ApplicationException`, `BusinessException`, `ErrorCode`, `PersistenceExceptionClassifier`, `PersistenceErrorTranslator`, and `GlobalExceptionHandler`. Controllers do not catch business exceptions. Repositories do not choose HTTP statuses. Known unique constraints map to 409 for `uq_accounts_email`, `uq_plans_owner_client_plan`, and classified `uq_words_owner_normalized_pair`. Other persistence failures stay 500. Authentication entry points return empty 401/403 bodies. Details are in `docs/exception-handling.md`. The public endpoint inventory is in `docs/api-contract.md`. Quality gates and CI are in `docs/quality/`.

## Time

Storage is UTC. Membership-sensitive writes capture one evaluation instant after the account lock. Daily quotas use `LocalDate.ofInstant(evaluatedAt, userZone)` from that instant.

## Quota locking and reads

Account write locking lives in `AccountLockRepository.lockIfPresent`. `AccountLockService` translates a missing account into `UNAUTHORIZED`. Word creation locks the account row once inside `UsageService.chargeWordAddition`. Plan creation locks the same account row first for idempotency; reminder charging reuses that persistence-context lock and does not issue another write lock. Multi-day reminder charges lock the account once, then apply daily upserts in chronological order.

The only secondary words index is `idx_words_owner_updated ON words(owner_id, updated_at DESC)`. There is no standalone `words(owner_id)` index.

`UsageService` validates reminder charges before sorting, locking, or writing. Validated date and count values are copied into immutable `Map.entry` snapshots before the account lock is acquired. After the lock, one evaluation instant resolves membership, local usage date, and charge timestamps. Plan creation reads eligible dictionary identifiers through `VocabularyService.eligiblePlanWordIds` and does not load full word collections for scheduling.

Session authentication loads `AccountPrincipal` through one `sessions`/`accounts` join projection and requires a bound `device_id`. Word listing still loads `WordEntity` rows and fetches meanings and synonyms with `hibernate.default_batch_fetch_size=128`. Hibernate JDBC inserts and updates use batch size 50 with ordered inserts and updates.

Native quota upserts still bypass Hibernate. `currentUsage()` reads counters through a constructor projection so a previously loaded `UsageDailyEntity` cannot return stale counts. `clearAutomatically` stays false, so unrelated managed entities remain managed.

## Flyway

Flyway is the only schema manager. Hibernate uses `ddl-auto: validate`. Baseline-on-migrate is disabled.

Fresh databases apply:

1. `V1__create_accounts.sql`
2. `V2__create_sessions.sql`
3. `V3__create_words.sql`
4. `V4__create_word_meanings.sql`
5. `V5__create_word_synonyms.sql`
6. `V6__create_plans.sql`
7. `V7__create_plan_events.sql`
8. `V8__create_usage_daily.sql`
9. `V9__create_indexes.sql`
10. `V10__create_subscriptions.sql`
11. `V11__create_subscription_transactions.sql`
12. `V12__create_subscription_indexes.sql`
13. `V13__strengthen_subscription_integrity.sql`
14. `V14__subscription_lifecycle_integrity.sql`
15. `V15__strengthen_subscription_financial_integrity.sql`
16. `V16__associate_payment_coverage_and_purchase_attempts.sql`
17. `V17__derive_coverage_from_payment_periods.sql`
18. `V18__drop_accounts_premium.sql`
19. `V19__create_subscription_renewal_requests.sql`
20. `V20__create_devices_and_bind_sessions.sql`
21. `V21__multilingual_vocabulary_and_recycle_bin.sql`

These files create the current relational schema directly. There is no JSONB, Liquibase, or legacy rename path. `accounts.premium` is removed. Membership is derived from paid coverage through `EntitlementService`.

Do not edit applied Flyway files. Later schema changes go in new versioned migrations.

### Local database reset

Development databases that already applied the previous history (`V1__legacy_schema` through `V4__relational_finalize`) cannot continue with this history. Flyway checksums and version names will not match.

Reset that local database explicitly, then start the application so Flyway can create the schema from empty. This repository does not drop databases or Docker volumes automatically.

For the Compose development database, stop the stack, remove only the local Postgres volume created for this project, then start Compose again. Confirm the volume name with `docker compose config` before deleting it. Do not reuse a database that still contains `flyway_schema_history` rows for the old V1–V4 scripts.
