# Current-state versus target-state gap analysis

HEAD inspected for this documentation: see repository history after Phase 7. Current code is the IMPLEMENTED baseline.

## Summary

The backend is a working vocabulary API with quotas and client-created reminder plans. The approved product is a multilingual learning system with subscriptions, devices, AI completion, challenges, server-side notifications, offline study, and optional app restrictions. Most target capabilities are not implemented.

## Domain gaps

| Area | Current IMPLEMENTED | Target APPROVED | Gap |
|---|---|---|---|
| Membership | Subscriptions + EntitlementService; `accounts.premium` dropped | Subscriptions + EntitlementService; clean drop of the boolean | IMPLEMENTED in Phase 8.5 |
| Payments | Mock provider in local/test | Mock provider, later stores | Mock lifecycle IMPLEMENTED; real stores remain later |
| Devices | Unbounded sessions | Free 1 / Premium 3 | Phase 9 |
| Vocabulary | Optional `language` string | Source/target BCP 47 pairs | Phase 10 |
| Synonyms | Word-level, one list | Sense-level, source and target | Phase 10 |
| Antonyms / examples | Absent | Optional content | Phase 10 |
| Duplicates | Allowed | Prohibited per pair | Phase 10 |
| Delete | Hard delete | 30-day recycle bin | Phase 10 |
| AI | Absent | Premium completion + shared dictionary | Phase 11 |
| Flashcards | Native sample list UI | Backend learning history | Phase 12 |
| Selection | Plan shuffle of current IDs | Non-repeating cycles; Premium SRS | Phase 12 |
| Learned words | Absent | Manual + suggestion | Phase 12 |
| Challenge | Absent | 20-word eligibility, daily target | Phase 13 |
| Study settings | Client one-shot plans | Recurring daily settings | Phase 14 |
| Notifications | Client local scheduling | Server scheduler + provider | Phase 14 |
| Questions | Absent | MCQ, backend evaluation | Phase 13/14 |
| Offline | Absent | Premium signed authorization | Phase 15 |
| App restrictions | Absent | Native feasibility first | Phase 16 |
| Ads | None | None | No gap |

## Quota gap

| Counter | Current | Target |
|---|---|---|
| Word additions | Free 10 / Premium uncapped | Same commercial limits |
| Reminders / questions | Free 10 reminder charges when a plan is stored | Free 10 new scheduled questions; reminders do not extra-charge |
| AI generations | Absent | Premium 50 successful new generations / local day |
| Challenge progress | Absent | Separate from notification quota |

Current Premium bypasses both implemented caps. Target Premium still has no commercial cap on additions or scheduled questions, but AI remains 50/day.

## API gap

Preserve current public contract until an approved change:

- `POST /v1/register`, `/login`, `/logout`
- `GET /v1/me` with `premium`
- Word CRUD with `{word, meanings, synonyms, language}`
- `PUT /v1/plans/{id}`
- Empty error bodies

Target features need new endpoints. Duplicate detection that returns an existing entry ID conflicts with empty error bodies and needs OD-004.

## Plan model gap

Current plans are client-initiated, one-shot, and charged at creation. Target study is preference-driven, generated daily by the backend, and delivered through a notification provider. Existing generated plans must follow previously approved completion rules where compatible. Reconciliation is OD-009. Do not drop or freeze `plans` / `plan_events` without that review.

## Security and operations gaps

Already documented in Phase 7 review: no TLS in local Compose, no login rate limit, no email verification, expired session cleanup absent. Those remain production limitations and are outside Phase 7.1 product scope.

## Contradictions to resolve before coding

1. Current `language` is optional free text; target requires source and target languages.
2. Current delete is permanent; target is recycle-then-purge.
3. Current words are not unique; target uniqueness needs normalization (OD-001).
4. Current `GET /v1/me.premium` must survive entitlement migration (MEM-007). The boolean column itself is not preserved as an authorization source (MEM-006, MEM-009). Existing test Premium flags are not backfilled.
5. Current reminder charge happens at plan creation; target charges new scheduled questions and must not multiply by device count.
6. Current sessions are not device-limited.
7. Current error bodies are empty; some target flows need richer client payloads.
8. `AGENTS.md` currently requires preserving quotas and plan replay; later phases must update that rule only when the approved contract changes.

## Premium transition

APPROVED: clean transition. No customer Premium grants exist. Do not add a compatibility read of `accounts.premium` after entitlement resolution lands. Fixture updates belong to the implementation phase that removes the column.

## Historical documentation

Keep [../architecture.md](../architecture.md), [../refactoring-progress.md](../refactoring-progress.md), [../review/](../review/), and quality/performance records. This gap analysis does not replace them.
