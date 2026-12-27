# Architecture

AWordLater is a single Spring Boot 3.5 / Java 21 API.

## Packages

```
life.awordlater
├── account/{controller,service,repository,entity,dto}
├── word/{controller,service,repository,entity,mapper,dto}
├── plan/{controller,service,repository,entity,mapper,dto}
├── usage/{controller,service,repository,entity,dto}
└── shared/{configuration,exception,mapper,persistence,security,logging}
```

Empty packages are omitted. Account mapping is trivial, so there is no account mapper.

## Persistence

```mermaid
erDiagram
    accounts ||--o{ sessions : owns
    accounts ||--o{ words : owns
    accounts ||--o{ plans : owns
    accounts ||--o{ usage_daily : owns
    words ||--o{ word_meanings : has
    words ||--o{ word_synonyms : has
    plans ||--o{ plan_events : has
    accounts {
        uuid id PK
        varchar email UK
        text password_hash
        text time_zone
        boolean premium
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
```

`plan_events.word_id` has no FK to `words.id`, so deleting a word leaves historical plan events intact.

## Entities

- `BaseEntity`: generated UUID id
- `AuditableEntity`: `createdAt`, `updatedAt`
- `VersionedEntity`: optimistic lock
- `AccountEntity`, `WordEntity` extend `VersionedEntity`
- `SessionEntity`, `PlanEntity`, `UsageDailyEntity` extend `AuditableEntity`
- `PlanEventEntity` extends `BaseEntity`

## API compatibility

External JSON is unchanged:

- Word responses remain `{id, content:{word, meanings, synonyms, language}}`
- Plan PUT still returns `[{at, wordId}, ...]`
- `GET /v1/me` still returns `{premium, day, zone, used:{additions, reminders}}`
- Error responses keep empty bodies and the original status codes

## Time

Storage is UTC. Daily quotas use `LocalDate.now(clock.withZone(userZone))`.

## Flyway upgrade

1. Back up the database.
2. Confirm the live schema matches the legacy Liquibase schema (`accounts.zone`, `words.content jsonb`, `plans.request/events jsonb`, `sessions.digest`).
3. Deploy the new application. Flyway baselines a non-empty legacy database at version 1, then applies V2–V4.
4. Fresh databases run V1–V4 from empty.
5. If migration fails, restore the backup. Do not edit applied Flyway files.

Legacy rows without creation timestamps receive the migration execution time, except:

- `words.created_at` / `updated_at` copy the previous `updated` value
- `sessions.created_at` is reconstructed as `expires_at - 30 days`
