# AWordLater agent rules

- Root package: `life.awordlater`. Feature packages: `account`, `word`, `plan`, `usage`. Shared code lives in `shared`.
- Controllers talk to services. Services own transactions. Repositories persist. MapStruct mappers only transform.
- Do not reintroduce JSONB, `JsonNode`, `Map<String, Object>` API responses, Liquibase, or composite IDs.
- Preserve public HTTP paths, methods, status codes, request/response JSON names, empty error bodies, quotas, and plan replay.
- Schema changes go in new Flyway files under `src/main/resources/db/migration`. Never edit applied migrations.
- Do not add a foreign key from `plan_events.word_id` to `words.id`.
- Keep `synonyms_specified` so API `synonyms: null` stays distinct from `[]`.
- Use the injected `Clock`. Do not call `Instant.now()` in business logic.
- Verify with `./mvnw clean verify`. Do not commit unless asked.
