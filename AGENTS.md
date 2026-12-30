# AWordLater agent rules

- Root package: `life.awordlater`. Feature packages: `account`, `word`, `plan`, `usage`. Shared code lives in `shared`. A future `subscription` package is proposed for Phase 8 and is not implemented yet.
- Controllers talk to services. Services own transactions. Repositories persist. MapStruct mappers only transform.
- Do not reintroduce JSONB, `JsonNode`, `Map<String, Object>` API responses, Liquibase, or composite IDs.
- Preserve public HTTP paths, methods, status codes, request/response JSON names, empty error bodies, quotas, and plan replay.
- Schema changes go in new Flyway files under `src/main/resources/db/migration`. Never edit applied migrations.
- Do not add a foreign key from `plan_events.word_id` to `words.id`.
- Keep `synonyms_specified` so API `synonyms: null` stays distinct from `[]`.
- Use the injected `Clock`. Do not call `Instant.now()` in business logic.
- Verify with `./mvnw clean verify`. Do not commit unless asked.

## Product documentation

- Before implementing a feature, read `docs/product/README.md`, the relevant product specification, and the matching `docs/roadmap/` phase.
- Respect approved business rules. Distinguish IMPLEMENTED, APPROVED, PROPOSED, OPEN, and DEFERRED. Do not treat planned behavior as already implemented.
- Preserve existing engineering conventions. Do not silently change product behavior or implement unrelated future phases.
- Update documentation when approved behavior changes. Preserve applied Flyway migrations.
- After implementation, run the appropriate verification and report deviations and unresolved decisions.
- Current Premium authorization still uses `accounts.premium`. Target Phase 8 rules: subscriptions are the paid-rights source of truth; `EntitlementService` is the single decision point; do not backfill test Premium flags; preserve `GET /v1/me.premium`; membership changes never reset daily usage counters. Read `docs/product/membership-and-subscriptions.md` and `docs/design/subscription/README.md` before Phase 8 implementation.
