# V22 vocabulary consolidation preflight

V22 drops `word_meanings` and `word_synonyms` after checking only that every word has a language classification. That check does not prove that legacy meanings and synonyms were copied into the sense-aware tables.

This preflight is read-only. It is intended for databases that have **not** yet applied V22.

## Required actions

1. Take a backup.
2. Run `docs/db/v22-preflight.sql`.
3. If any query returns rows, stop. Classify, copy, or explicitly remove the affected pre-production rows. Do not invent source languages, target languages, or meanings.
4. Re-run the preflight until every query is empty.
5. Apply Flyway, including V22.

## Already-applied V22 databases

If V22 has already run, the dropped legacy tables cannot be recovered from the current schema. Restore from a backup taken before V22 if legacy content must be inspected. Do not reset developer databases as part of this check.

## Clean installations

Empty databases and databases created from the current migration set are unaffected. They never contain the dropped legacy tables.
