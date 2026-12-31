# Current-state versus target-state gap analysis

HEAD inspected for this documentation: see repository history after Phase 7. Current code is the IMPLEMENTED baseline.

## Summary

The backend is a working vocabulary API with quotas and client-created reminder plans. The approved product is a multilingual learning system with subscriptions, devices, AI completion, challenges, server-side notifications, offline study, and optional app restrictions. Most target capabilities are not implemented.

## Domain gaps

| Area | Current IMPLEMENTED | Target APPROVED | Gap |
|---|---|---|---|
| Membership | Subscriptions + EntitlementService; `accounts.premium` dropped | Subscriptions + EntitlementService; clean drop of the boolean | IMPLEMENTED in Phase 8.5 |
| Payments | Mock provider in local/test | Mock provider, later stores | Mock lifecycle IMPLEMENTED; real stores remain later |
| Devices | Device-bound sessions, Free 1 / Premium 3 | Free 1 / Premium 3 | IMPLEMENTED in Phase 9; inactive reactivation hardened in 10.1 |
| Vocabulary | Source/target BCP 47 pairs on `/v1/words` | Source/target BCP 47 pairs | IMPLEMENTED in Phase 10; `/v1` consolidation in 10.1 |
| Synonyms | Sense-level, source and target | Sense-level, source and target | IMPLEMENTED |
| Antonyms / examples | Optional content | Optional content | IMPLEMENTED |
| Duplicates | Prohibited per pair | Prohibited per pair | IMPLEMENTED |
| Delete | 30-day recycle bin | 30-day recycle bin | IMPLEMENTED |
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

The owner-approved OPTION C consolidation is IMPLEMENTED. Supported application APIs use `/v1`:

- `POST /v1/register`, `/login`, `/login/replace`, `/logout`
- `GET /v1/me` with `premium`
- Device-bound sessions and `/v1/me/devices`
- Multilingual `/v1/words` with senses, recycle bin, and language-pair selection
- `PUT /v1/plans/{id}`
- Empty error bodies, except documented device-limit and vocabulary-duplicate conflicts

`/v2` is not exposed. Target features still need new endpoints. Duplicate detection returns `{code, wordId, deleted}` as the working assumption in OD-004.

## Plan model gap

Current plans are client-initiated, one-shot, and charged at creation. Target study is preference-driven, generated daily by the backend, and delivered through a notification provider. Existing generated plans must follow previously approved completion rules where compatible. Reconciliation is OD-009. Do not drop or freeze `plans` / `plan_events` without that review.

## Security and operations gaps

Already documented in Phase 7 review: no TLS in local Compose, no login rate limit, no email verification, expired session cleanup absent. Those remain production limitations and are outside Phase 7.1 product scope.

## Remaining contradictions

1. Current reminder charge happens at plan creation; target charges new scheduled questions and must not multiply by device count.
2. Current error bodies are empty; some target flows need richer client payloads.
3. OD-001, OD-004, OD-006, and OD-019 remain working assumptions rather than owner-approved product decisions.

Resolved in implementation: source/target languages, recycle-then-purge, classified uniqueness, `GET /v1/me.premium` after dropping `accounts.premium`, and device-limited sessions.

## Premium transition

APPROVED: clean transition. No customer Premium grants exist. Do not add a compatibility read of `accounts.premium` after entitlement resolution lands. Fixture updates belong to the implementation phase that removes the column.

## Historical documentation

Keep [../architecture.md](../architecture.md), [../refactoring-progress.md](../refactoring-progress.md), [../review/](../review/), and quality/performance records. This gap analysis does not replace them.
