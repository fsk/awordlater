# Business rules

This file is the cross-cutting index. Domain documents own the detailed rules.

## Time and quotas

APPROVED:

- Keep the account IANA `ZoneId` model, for example `Europe/Istanbul`.
- Do not use a fixed GMT+3 offset as a universal business rule.
- Persist absolute timestamps as `Instant` / `timestamptz`.
- Use `LocalDate` for account-local daily accounting.
- Use `LocalTime` for recurring local study settings.
- Preserve atomic quota accounting, account locking, and rollback guarantees.

IMPLEMENTED today:

- Account `time_zone` is an IANA zone.
- Daily usage uses `LocalDate.now(clock.withZone(userZone))`.
- Free limits are 10 additions and 10 reminders per local day.
- Premium bypasses those caps and still records usage.
- Lock order is accounts → usage_daily → business rows.

APPROVED target (MEM-011):

- Membership changes never reset daily usage counters.
- Remaining finite quota is `max(0, limit - used)`.
- Unlimited entitlement is explicit and is not encoded as `Integer.MAX_VALUE`.
- Future lock order must stay consistent with account locking. Phase 8.1 proposes accounts → subscriptions → subscription_transactions → usage_daily → business rows. See [../design/subscription/06-concurrency-and-idempotency.md](../design/subscription/06-concurrency-and-idempotency.md).

Target usage metrics must distinguish word additions, new scheduled vocabulary questions, AI generations, and Daily Challenge progress. Those counters do not all need to live in one table.

Details: [notifications.md](notifications.md), [daily-challenge.md](daily-challenge.md), [ai-assistant.md](ai-assistant.md).

## Membership

See [membership-and-subscriptions.md](membership-and-subscriptions.md) and [feature-matrix.md](feature-matrix.md).

APPROVED:

- Subscriptions are the source of truth for paid rights.
- EntitlementService is the single application decision point after Phase 8.
- `accounts.premium` is removed by a clean transition. Existing test Premium flags are not backfilled.
- A full Lifetime refund restores the directly replaced recurring subscription until its original valid paid expiration, with automatic renewal disabled, when that grant remains otherwise eligible.
- Mock payment simulation is development-only and cannot grant Premium outside an exclusive `local` or `test` profile.

## Vocabulary

See [multilingual-vocabulary.md](multilingual-vocabulary.md).

## Learning, challenge, notifications, offline, restrictions

See the corresponding product documents.

## API compatibility

IMPLEMENTED contract: [../api-contract.md](../api-contract.md). Error bodies remain empty. `GET /v1/me` currently returns `premium`. Future entitlement work must preserve that field where required for compatibility (MEM-007).

Changing public paths, JSON names, status codes, or empty error bodies requires an explicit contract change.

## Current versus target quota names

| Current IMPLEMENTED counter | Target APPROVED counter |
|---|---|
| `usage_daily.addition_count` | Daily word additions |
| `usage_daily.reminder_count` | Daily vocabulary questions / scheduled questions |

These are related but not identical. Plan creation currently charges reminders when a client plan is stored. Target scheduling charges new scheduled questions. Reconciliation is OPEN and belongs to Phase 14. See [../design/current-state-gap-analysis.md](../design/current-state-gap-analysis.md).
