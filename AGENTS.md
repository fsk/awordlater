# AWordLater agent rules

- Root package: `life.awordlater`. Feature packages: `account`, `word`, `plan`, `usage`, `subscription`, `device`, `ai`. Shared code lives in `shared`.
- Controllers talk to services. Services own transactions. Repositories persist. MapStruct mappers only transform.
- Do not reintroduce JSONB, `JsonNode`, `Map<String, Object>` API responses, Liquibase, or composite IDs.
- Supported public application APIs use `/v1`. Do not restore obsolete `/v2` aliases or unclassified vocabulary contracts. Preserve status codes, request/response JSON names, empty error bodies, quotas, and plan replay for the consolidated `/v1` contract.
- Schema changes go in new Flyway files under `src/main/resources/db/migration`. Never edit applied migrations.
- Do not add a foreign key from `plan_events.word_id` to `words.id`.
- Vocabulary meanings, lexical relations, and examples live in the sense-aware tables. Do not restore legacy `word_meanings`, `word_synonyms`, or `synonyms_specified`.
- Use the injected `Clock`. Do not call `Instant.now()` in business logic.
- Verify with `./mvnw clean verify`. Do not commit unless asked.

## Product documentation

- Before implementing a feature, read `docs/product/README.md`, the relevant product specification, and the matching `docs/roadmap/` phase.
- Respect approved business rules. Distinguish IMPLEMENTED, APPROVED, PROPOSED, OPEN, and DEFERRED. Do not treat planned behavior as already implemented.
- Preserve existing engineering conventions. Do not silently change product behavior or implement unrelated future phases.
- Update documentation when approved behavior changes. Preserve applied Flyway migrations.
- After implementation, run the appropriate verification and report deviations and unresolved decisions.
- Current Premium authorization uses subscriptions and `EntitlementService`. `accounts.premium` is removed. Do not backfill test Premium flags. Preserve `GET /v1/me.premium`. Membership changes never reset daily usage counters. Read `docs/product/membership-and-subscriptions.md` and `docs/design/subscription/README.md` before membership or subscription changes.
