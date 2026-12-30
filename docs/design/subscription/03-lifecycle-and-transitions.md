# Lifecycle and transitions

Status: APPROVED product timing where cited. Persistence transitions needed for expiry, grace, SUPERSEDED replacement, and Lifetime restoration are IMPLEMENTED on `SubscriptionEntity`. Lifetime cannot enter EXPIRED. Purchase orchestration is IMPLEMENTED in Phase 8.4 through `SubscriptionService`.

## Time rules

- Inject `Clock`. Do not call `Instant.now()` in business logic.
- Persist `timestamptz`. Compare `Instant` values.
- Use account `ZoneId` only for local calendar quotas and challenge days.
- Recurring paid validity: `started_at <= now < expires_at`.
- At `expires_at`, paid access from that grant ends unless grace applies.
- At `grace_period_until`, grace access ends.
- PostgreSQL `timestamptz` stores microseconds. Truncate provider timestamps to microseconds if needed.
- Leap years and month-end billing: add calendar months in UTC with a documented rule. PROPOSED: `started_at.atZone(UTC).plusMonths(1 or 12).toInstant()`, with day-of-month clamped to the last valid day. Example: 31 January plus one month becomes 28 or 29 February.
- Time-zone and DST changes do not move `expires_at`. They affect only local-day quotas.
- Provider timestamp disagreement is OD-022.

### Grace start

APPROVED: 72 hours; repeated failures do not extend the original window; Lifetime has no grace.

APPROVED mock-provider timing for implementation: grace starts at the original paid-period expiration.

```
gracePeriodStart = expiresAt
gracePeriodUntil = expiresAt.plus(Duration.ofHours(72))
```

Example: paid period ends `2026-01-01T12:00:00Z`; grace begins at that instant and ends at `2026-01-04T12:00:00Z`. The end boundary is exclusive. Repeated failures must not extend the original deadline. Late failure notifications must not restart grace. Lifetime cannot enter grace. Voluntary non-renewal must not trigger grace.

The 72-hour duration is mock-provider policy. It is not hardcoded in database CHECK constraints. Later store mapping remains OPEN under OD-012.

## Entitlement does not wait for cleanup

A row may remain `ACTIVE` after `expires_at`. Entitlement resolution must treat that grant as inactive unless a valid grace window applies. A later cleanup may persist `EXPIRED`. SUB-022.

## State diagram

```mermaid
stateDiagram-v2
  [*] --> PENDING: purchase accepted
  PENDING --> ACTIVE: payment verified
  PENDING --> [*]: payment failed, no grant
  ACTIVE --> ACTIVE: renewal succeeded
  ACTIVE --> GRACE_PERIOD: recurring renewal failed
  GRACE_PERIOD --> ACTIVE: renewal recovered
  GRACE_PERIOD --> EXPIRED: grace ended
  ACTIVE --> ACTIVE: auto-renew disabled
  ACTIVE --> EXPIRED: period ended with auto-renew off
  ACTIVE --> ACTIVE: pending Monthly/Yearly applied
  ACTIVE --> REFUNDED: full refund
  GRACE_PERIOD --> REFUNDED: full refund
  ACTIVE --> REVOKED: revocation
  GRACE_PERIOD --> REVOKED: revocation
  ACTIVE --> SUPERSEDED: Lifetime replaces recurring
  GRACE_PERIOD --> SUPERSEDED: Lifetime replaces recurring
```

Lifetime rows stay ACTIVE until refund or revocation. They never enter GRACE_PERIOD.

## Transition matrix

| # | Current status | Product | Event | Preconditions | Next status | Entitlement effect | Persistence | Rejected when | Audit event |
|---|---|---|---|---|---|---|---|---|---|
| 1 | none | MONTHLY | purchase success | Free; no occupying grant | ACTIVE | Immediate Premium | insert subscription; append purchase | occupying grant exists | PURCHASE_SUCCEEDED |
| 2 | none | YEARLY | purchase success | same | ACTIVE | Immediate Premium | same | same | PURCHASE_SUCCEEDED |
| 3 | none | LIFETIME | purchase success | same | ACTIVE | Immediate Lifetime Premium | `expires_at` null; auto-renew false | same | LIFETIME_ACTIVATED |
| 4 | ACTIVE | MONTHLY/YEARLY | renewal success | within period or grace; event new | ACTIVE | Premium continues; new `expires_at` | update period; clear grace | Lifetime; terminal status | RENEWAL_SUCCEEDED |
| 5 | ACTIVE | MONTHLY/YEARLY | renewal failure | auto-renew was expected | GRACE_PERIOD | Premium remains | set grace window once; one history row | Lifetime; voluntary non-renewal | RENEWAL_FAILED |
| 6 | GRACE_PERIOD | MONTHLY/YEARLY | renewal success | grace still valid | ACTIVE | Premium restored as active | clear grace; new period | grace already expired | GRACE_RECOVERED |
| 7 | GRACE_PERIOD | MONTHLY/YEARLY | grace end / cleanup | `now >= grace_period_until` | EXPIRED | Recalculate; Free if no other grant | persist EXPIRED | n/a | GRACE_EXPIRED |
| 8 | GRACE_PERIOD | MONTHLY/YEARLY | repeated failure | original grace exists | GRACE_PERIOD | unchanged | append failure; do not extend grace | n/a | RENEWAL_FAILED |
| 9 | ACTIVE | MONTHLY/YEARLY | cancel auto-renew | currently renewing | ACTIVE | Premium until `expires_at` | `auto_renew_enabled=false`; `cancelled_at` | Lifetime | AUTO_RENEW_DISABLED |
| 10 | ACTIVE | MONTHLY/YEARLY | cancel reversal | cancelled; period not ended | ACTIVE | unchanged Premium | restore auto-renew; clear `cancelled_at` | period already ended | AUTO_RENEW_ENABLED |
| 11 | ACTIVE | MONTHLY | change to YEARLY | no pending conflict | ACTIVE | Premium continues on Monthly until boundary | set pending YEARLY at `expires_at` | Lifetime; OD-023 | PLAN_CHANGE_SCHEDULED |
| 12 | ACTIVE | YEARLY | change to MONTHLY | same | ACTIVE | Premium continues on Yearly until boundary | set pending MONTHLY | same | PLAN_CHANGE_SCHEDULED |
| 13 | ACTIVE or GRACE_PERIOD | MONTHLY/YEARLY | Lifetime purchase | Lifetime not already valid | current recurring row SUPERSEDED; new Lifetime ACTIVE | Immediate Lifetime | preserve original billing timestamps; disable auto-renew; clear pending plan; flush; insert Lifetime | valid Lifetime exists | LIFETIME_ACTIVATED |
| 14 | ACTIVE | LIFETIME | any new purchase | Lifetime valid | unchanged | unchanged Premium | reject | always while valid | IGNORED or reject |
| 15 | ACTIVE/GRACE | any | full refund | provider-approved or legally required | REFUNDED | Recalculate remaining grants | `refunded_at`; status REFUNDED | already terminal without remaining grant rules | REFUND_FULL |
| 16 | ACTIVE | any | partial refund | OD-021 | OPEN | Recalculate after product rule | append refund; grant mutation OPEN | n/a | REFUND_PARTIAL |
| 17 | ACTIVE/GRACE | any | revocation | provider or operator revoke | REVOKED | Recalculate | `revoked_at` | already revoked | REVOKED |
| 18 | any | any | duplicate event | same provider event id | unchanged | unchanged | no second business effect | payload conflict OPEN | none or IGNORED |
| 19 | any | any | out-of-order event | older than applied state | unchanged or reject | must not rewind a newer grant | append IGNORED or reject | OD-026 | IGNORED |
| 20 | ACTIVE with pending plan | MONTHLY/YEARLY | new purchase | OD-023 | OPEN | OPEN | OPEN | OPEN | OPEN |
| 21 | ACTIVE Lifetime | MONTHLY/YEARLY leftover | recurring renewal | Lifetime already active | Lifetime unchanged | Lifetime Premium remains | reject or ignore renewal | OD-030 | IGNORED |
| 22 | EXPIRED/REFUNDED/REVOKED | any | membership downgrade | no other valid grant | terminal | FREE limits apply; counters unchanged | entitlement read | n/a | EXPIRED or existing terminal event |
| 23 | ACTIVE | MONTHLY/YEARLY | time passes `expires_at` without job | auto-renew off or renewal not confirmed | persisted ACTIVE allowed | entitlement denies paid period; grace only if started | cleanup optional | n/a | none until cleanup |
| 24 | REFUNDED one grant | other grant valid | refund | another occupying valid grant | refunded row terminal | Premium remains from the other grant | recalculate | n/a | REFUND_FULL |

Voluntary non-renewal does not enter grace (SUB-011). After `expires_at`, entitlement is Free unless another grant exists.

Cancellation during grace is OD-031.

## One external event, one history entry

A verified external provider event produces at most one provider-backed `subscription_transactions` row. Purchase success and activation, renewal success and grace recovery, Lifetime purchase and replacement, and refund plus entitlement recalculation follow the same rule. Internal lifecycle rows, when later required, use `event_origin = INTERNAL` and a null `provider_event_id`. Do not fabricate external payment identifiers.

A full Lifetime refund restores the directly replaced recurring subscription when its original paid period is still valid and the grant was not separately refunded or revoked. Automatic renewal stays disabled. This is the approved OD-025 rule.

## Unresolved product rules

OD-012, OD-021, OD-022, OD-023, OD-026, OD-030, OD-031.
