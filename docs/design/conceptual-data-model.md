# Conceptual data model

This is a conceptual model for implementation review. It is not executable DDL. Phase 8 subscription tables are implemented; later-phase physical columns remain OPEN.

## Existing tables

IMPLEMENTED:

| Table | Role |
|---|---|
| `accounts` | Identity, password hash, IANA zone |
| `sessions` | Token digest sessions, no device identity |
| `words` | Personal entries with optional free-text `language` |
| `word_meanings` | Ordered meanings |
| `word_synonyms` | Ordered word-level synonyms |
| `plans` | Client-created one-shot reminder plans |
| `plan_events` | Scheduled word IDs without FK to `words` |
| `usage_daily` | Local-date addition and reminder counters |

```mermaid
erDiagram
    accounts ||--o{ sessions : owns
    accounts ||--o{ words : owns
    accounts ||--o{ plans : owns
    accounts ||--o{ usage_daily : owns
    words ||--o{ word_meanings : has
    words ||--o{ word_synonyms : has
    plans ||--o{ plan_events : has
```

## Evolution

| Concept | Disposition |
|---|---|
| Accounts | Identity and zone only. `premium` was dropped in V18. No compatibility authorization path |
| Sessions | Evolve or complement with device-bound sessions in Phase 9 |
| Devices | Proposed new |
| Subscriptions | IMPLEMENTED; schema in [subscription/02-database-design.md](subscription/02-database-design.md) |
| Subscription transactions | IMPLEMENTED, append-only |
| Vocabulary entries | Evolve `words` toward source/target languages, recycle, learned |
| Language pairs | Proposed: account selection and lock state, not a second dictionary |
| Meanings | Evolve `word_meanings` toward sense-level relationships |
| Synonyms / antonyms | Evolve; current synonyms are word-level and language-undifferentiated |
| Example sentences | Proposed new |
| Shared AI dictionary | Proposed new, not user-owned |
| Shared dictionary relationships | Proposed; may share tables with dictionary entries after review |
| Study settings | Proposed new; distinct from current one-shot `plans` |
| Learning progress / history | Proposed new |
| Daily challenges / answers | Proposed new |
| Scheduled study plans | Evolve or replace `plans` after OD-009 |
| Logical questions | Proposed new |
| Notification deliveries | Proposed new |
| Daily usage | Evolve `usage_daily`; AI and challenge counters may be separate tables |
| Offline synchronization | Proposed new |

Do not blindly create one table per concept. Implementation review may combine closely related structures.

## Target conceptual relationships

```mermaid
erDiagram
    accounts ||--o{ sessions : authenticates
    accounts ||--o{ devices : registers
    accounts ||--o{ subscriptions : holds
    accounts ||--o{ subscription_transactions : records
    subscriptions ||--o{ subscription_transactions : records
    accounts ||--o{ vocabulary_entries : owns
    vocabulary_entries ||--o{ meanings : has
    meanings ||--o{ semantic_relations : has
    vocabulary_entries ||--o{ example_sentences : has
    accounts ||--o{ study_settings : configures
    accounts ||--o{ learning_history : records
    accounts ||--o{ daily_challenges : attempts
    accounts ||--o{ logical_questions : receives
    logical_questions ||--o{ notification_deliveries : fans_out
    shared_dictionary_entries ||--o{ shared_dictionary_relations : has
```

Names above are conceptual.

## Ownership boundaries

- User-owned: accounts, sessions, devices, subscriptions, vocabulary, study settings, learning history, challenges, questions, usage, offline sync records.
- Shared, not user-owned: AI dictionary content.
- Provider-owned identifiers live on subscription and delivery records, not in vocabulary content.

## Uniqueness

IMPLEMENTED:

- `accounts.email`
- `sessions.token_digest`
- `plans(owner_id, client_plan_id)`
- `usage_daily(owner_id, usage_date)`

APPROVED future:

- Vocabulary: owner + normalized word + source language + target language, including recycled rows according to Phase 10 design
- Shared dictionary: normalized word + source language + target language
- Provider event identifiers for subscription processing: unique `(provider, provider_event_id)`
- Occupying subscription rows per owner, subject to Phase 8.1 review
- Logical question answer acceptance: first valid answer wins

## Lifecycle and retention

- Sessions: expire after configured TTL; expired rows are not currently purged.
- Recycle bin: 30 days, then permanent deletion.
- Subscription transactions: append-only history.
- Plan events: historical word IDs survive word deletion.
- Shared dictionary: versioning considered; retention policy OPEN.

## Indexing considerations

Current secondary index: `idx_words_owner_updated`. Future indexes should follow measured query paths: owner + language pair, recycle expiry, due notification claims, provider event IDs, shared dictionary lookup key. Do not add indexes in this documentation phase.

## Constraints that must remain until explicitly changed

- No FK from `plan_events.word_id` to `words.id`
- `synonyms_specified` while the current API remains
- Applied Flyway V1–V9 files stay immutable
