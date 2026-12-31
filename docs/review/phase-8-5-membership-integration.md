# Phase 8.5 membership integration

Phase 8.5 removes `accounts.premium` as the membership authority. `EntitlementService` is the single decision point. The public `GET /v1/me.premium` field remains.

## Source of truth

- Account persistence stores identity, credentials, and timezone.
- Subscription persistence stores lifecycle and financial history.
- `EntitlementService.resolve(accountId)` returns the effective `MembershipSnapshot`.
- Authentication principals carry account id and zone only.
- Session lookup remains one join query and no longer projects Premium.

## Quota behavior

`UsageService` resolves membership after the account write lock for charges. Free limits come from `awordlater.membership`. Premium additions and reminders are unlimited and still increment `usage_daily`. Membership changes never reset counters. Plan replay does not charge again.

## Migration

`V18__drop_accounts_premium.sql` drops the column. V1–V17 are unchanged. Historical Premium flags are not backfilled. An upgraded account with `premium=true` and no valid coverage resolves as Free.

## Remaining `premium` references

| Occurrence | Classification |
|---|---|
| `GET /v1/me` JSON `premium` | Public response field that must remain |
| `awordlater.membership.premium-*` | Central membership configuration |
| `MembershipSnapshot.premium` / `isPremium()` | Central entitlement model |
| `V1__create_accounts.sql` and V1–V17 upgrade inserts | Historical migration references |
| Test fixture `premium` flags | Test setup that now inserts paid coverage |

## Verification

Isolated `./mvnw -B -ntp clean verify` after Phases 8.5 and 8.6 succeeded. `AccountsPremiumDropIT` upgrades V17 databases without backfilling Premium. See [phase-8-6-concurrency-regression.md](phase-8-6-concurrency-regression.md).

## Out of scope

AI, device management, offline learning, notifications, challenges, and real payment providers remain unimplemented.
