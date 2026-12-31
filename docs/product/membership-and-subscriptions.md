# Membership and subscriptions

Authoritative product rules for tiers, paid products, lifecycle, grace, refunds, and the clean Premium transition. Physical schema and service design live in [../design/subscription/](../design/subscription/README.md). Entitlement resolution lives in [../design/entitlement-architecture.md](../design/entitlement-architecture.md).

## Current implementation

IMPLEMENTED:

- `accounts.premium` is physically removed. New accounts are Free because they have no eligible paid coverage.
- `GET /v1/me` returns `premium` derived from `EntitlementService`.
- Premium bypasses the free daily addition and reminder caps and still records usage.
- Subscription persistence, entitlement resolution, mock lifecycle orchestration, and public membership integration exist. Authentication identifies the account only.
- A full Lifetime refund restores the directly replaced recurring subscription when remaining unended paid coverage still exists, with automatic renewal disabled. Refunded or expired previous periods are not restored.
- Purchase eligibility is checked before a mock provider charge. Early renewal extends paid access without moving the entitlement start into the future. Cumulative partial refunds that equal the original payment apply the same entitlement consequences as a full refund of that payment. Applied payment periods are the paid-coverage source of truth. A subscription may keep an arbitrary number of disconnected paid periods. A fully refunded period does not grant Premium. Future paid coverage does not grant access before its start. Renewal does not restore a previously refunded period. A historical refund does not clear an unrelated 72-hour grace deadline. Refunds of expired or superseded subscriptions update financial history without reactivating those rows. Disabling automatic renewal keeps a confirmed paid future plan change and clears only an unpaid scheduled change. These mock-provider rules are not finalized commercial or legal policy.

`accounts.premium` is removed. Public membership remains `GET /v1/me.premium`, derived from `EntitlementService`.

## Target membership

APPROVED:

- Tiers: FREE, PREMIUM.
- Paid products: MONTHLY, YEARLY, LIFETIME.
- All Premium products provide the same core features.
- Offline authorization validity is the approved exception: MONTHLY 7 days, YEARLY 30 days, LIFETIME 90 days. See [offline-learning.md](offline-learning.md).
- Feature matrix: [feature-matrix.md](feature-matrix.md).

These four concepts are distinct and must not be treated as interchangeable:

| Concept | Values | Meaning |
|---|---|---|
| Membership tier | FREE, PREMIUM | Effective commercial tier after entitlement resolution |
| Subscription product | MONTHLY, YEARLY, LIFETIME | What was purchased |
| Subscription lifecycle status | Proposed in Phase 8.1; see design docs | Persisted state of one subscription row |
| Effective entitlement | Premium or Free rights at `now` | Time-aware access derived from valid grants |

A subscription ending does not automatically imply FREE membership when another valid entitlement exists (SUB-021).

## Entitlement source of truth

APPROVED:

- Subscription records are the business source of truth for subscription-derived rights (SUB-016).
- `EntitlementService` is the single application-level decision point for membership and feature availability (MEM-010).
- After the Phase 8 transition, `accounts.premium` is not an authorization source (MEM-006).
- Do not implement fallback logic equivalent to `account.premium() || subscription.isActive()`.
- The public `premium` response field on `GET /v1/me` is preserved (MEM-007). Its value is derived from effective entitlement.
- Avoid persisted entitlement duplication.
- Do not introduce a `subscription_plan_features` table, `subscription_plans` table, `account_entitlements` table, or `membership_tiers` table.
- Numeric limits are modeled separately from boolean feature availability.

Conceptual components, not implemented: MembershipTier, SubscriptionPlan, SubscriptionStatus, SubscriptionProvider, SubscriptionEntity, SubscriptionTransactionEntity, SubscriptionService, EntitlementService, Feature, PaymentProvider, MockPaymentProvider.

Boolean feature candidates used by later design: OFFLINE_STUDY, OFFLINE_SYNC, AI_WORD_COMPLETION, SPACED_REPETITION, PERSISTENT_NOTIFICATIONS, MULTIPLE_LANGUAGE_PAIRS, CUSTOM_CHALLENGE_TARGET.

Numeric limits stay numeric: daily word additions, daily scheduled questions, active devices, language pairs, restricted applications, AI generations, challenge targets. Do not encode unlimited commercial usage as `Integer.MAX_VALUE`.

Design: [../design/entitlement-architecture.md](../design/entitlement-architecture.md) and [../design/subscription/04-entitlement-resolution.md](../design/subscription/04-entitlement-resolution.md).

## Clean transition from `accounts.premium`

APPROVED (Phase 7.2, 2026-12-30). AwordLater has not been released. There are no real customers, paid subscriptions, or payment infrastructure.

- Do not migrate existing Premium test accounts.
- Do not create synthetic Lifetime subscriptions.
- Do not introduce a LEGACY payment provider.
- Do not implement historical Premium backfill.
- Do not introduce dual-write or dual-read compatibility for `accounts.premium`.
- Do not introduce feature flags solely for legacy migration.
- `accounts.premium` was removed in Flyway V18 after Java mappings, queries, projections, fixtures, and API derivation moved in the same compatible implementation step.
- Existing test accounts may lose their Premium designation.
- Preserve unrelated account and vocabulary data.
- Update test fixtures during the implementation phase.
- Preserve the public `/v1/me` `premium` JSON field.

Existing Flyway V1–V9 files remain immutable. Future schema changes begin at the next available version after inspecting the repository (currently V10).

Historical Phase 7.1 text required preserving existing Premium accounts and backfilling grants. That direction is SUPERSEDED. See MEM-008.

## Payment providers

APPROVED:

- There is currently no real payment infrastructure. The company has not been established.
- Initial implementation uses `MockPaymentProvider`.
- Mock payment is available only in explicitly permitted local and test environments.
- Production must never grant Premium through a mock provider.
- Future integrations may include Apple App Store and Google Play.
- Do not finalize subscription prices or hardcode unapproved commercial decisions.

Mock provider must support testing: successful purchase, failed purchase, successful renewal, failed renewal, cancellation, cancellation reversal, expiration, grace period, full refund, partial refund, revocation, duplicate provider events.

Never trust user-submitted subscription state as proof of payment.

## Lifecycle

APPROVED mock-provider product policy:

| Transition | Timing |
|---|---|
| Free → Monthly | Immediate recurring Premium activation |
| Free → Yearly | Immediate recurring Premium activation |
| Free → Lifetime | Immediate Lifetime activation |
| Monthly → Yearly | Scheduled transition at the current paid period boundary |
| Yearly → Monthly | Scheduled transition at the current paid period boundary |
| Monthly or Yearly → Lifetime | Immediate Lifetime activation |

Lifetime users cannot purchase another subscription while Lifetime entitlement remains valid.

Lifetime subscriptions:

- Never automatically renew.
- Never enter a grace period.
- Never expire through recurring billing rules.
- Cannot purchase additional subscriptions while valid.
- May be revoked or refunded.
- Must trigger entitlement recalculation after revocation or refund.

Automatic renewal cancellation:

- Disable automatic renewal.
- Preserve access until the paid period expires.
- Preserve already purchased coverage and a confirmed paid future plan change.
- Allow cancellation reversal before expiration where supported.
- Record lifecycle changes in history.
- Do not introduce a CANCELLED lifecycle status that would remove remaining paid access.

Automatic renewal cancellation is not the only legally available termination mechanism. Statutory termination, refunds, and mandatory consumer rights are separate concerns requiring legal review before commercial launch. This document makes no definitive legal claims.

### Conceptual state diagram

The diagram below separates membership, product, lifecycle, and entitlement. It is conceptual. Exact persisted status names are PROPOSED in Phase 8.1 and remain subject to implementation review (OD-010).

```mermaid
stateDiagram-v2
  [*] --> FreeMembership

  FreeMembership --> RecurringPremium: Monthly or Yearly purchase
  FreeMembership --> LifetimePremium: Lifetime purchase

  RecurringPremium --> RecurringPremium: successful renewal
  RecurringPremium --> RecurringGrace: failed recurring renewal
  RecurringGrace --> RecurringPremium: successful renewal
  RecurringGrace --> RecalculateEntitlement: grace expires
  RecurringPremium --> RecurringCancelScheduled: auto-renew cancelled
  RecurringCancelScheduled --> RecurringPremium: cancellation reversed
  RecurringCancelScheduled --> RecalculateEntitlement: paid period expires
  RecurringPremium --> RecurringPendingChange: Monthly to Yearly or Yearly to Monthly
  RecurringPendingChange --> RecurringPremium: period boundary applies pending plan
  RecurringPremium --> LifetimePremium: upgrade to Lifetime
  RecurringGrace --> LifetimePremium: upgrade to Lifetime

  LifetimePremium --> LifetimePremium: remains valid
  LifetimePremium --> RecalculateEntitlement: refund or revocation

  RecalculateEntitlement --> RecurringPremium: another valid recurring grant remains
  RecalculateEntitlement --> LifetimePremium: another valid Lifetime grant remains
  RecalculateEntitlement --> FreeMembership: no valid Premium grant remains
```

Rules encoded by the diagram:

- FREE to MONTHLY or YEARLY enters recurring Premium, not Lifetime.
- FREE to LIFETIME enters Lifetime Premium directly.
- Lifetime never enters RecurringGrace.
- Voluntary non-renewal does not enter RecurringGrace.
- Grace expiry, period expiry, refund, and revocation go to entitlement recalculation. FREE is the result only when no other valid grant remains.

## Grace period

APPROVED mock-provider policy:

- Duration: 72 hours.
- Applies to failed recurring subscription renewals.
- Premium access remains available during the grace period.
- Repeated failures must not extend the original grace period.
- A successful renewal restores active status.
- Expiration of the grace period removes recurring Premium access from that grant.
- Voluntary non-renewal does not trigger a grace period.
- Lifetime subscriptions do not use grace periods.

APPROVED mock-provider timing: grace starts at the original paid-period expiration. `gracePeriodUntil = expiresAt + 72 hours`. The end boundary is exclusive. Later store-provider mapping remains OPEN under OD-012.

Real payment provider rules and verified provider events must be reconciled during future integration.

## Refunds

APPROVED:

- No additional unconditional voluntary refund guarantee.
- Support legally required refunds.
- Support provider-approved refunds.
- Support full and partial refund events.
- Preserve user vocabulary and learning history.
- Recalculate entitlements from remaining valid grants.

Overlapping grants after a partial refund remain OPEN (OD-021).

## Usage counters and membership changes

APPROVED (MEM-011):

Membership changes never reset daily usage counters.

Example: a Premium user adds 75 words during a local day. Premium expires at 14:00. The Free daily addition limit is 10.

- Previously added words remain stored.
- Daily addition usage remains 75.
- Remaining Free additions equal zero.
- Subsequent additions are rejected until the next local day.
- Existing counters must not become negative.
- Existing content must not be deleted.

The same principle applies to daily vocabulary additions, scheduled vocabulary questions, and AI generation quota where applicable.

When a Free user upgrades to Premium:

- Preserve existing daily usage.
- Immediately apply Premium entitlements.
- Continue recording actual usage.
- Do not reset counters.

Repeated upgrades and downgrades on the same local day must keep usage monotonic. Membership changes must not provide additional daily quota.

Where a remaining quota is shown:

```
remaining = max(0, limit - used)
```

Unlimited entitlement is represented explicitly. Do not treat `Integer.MAX_VALUE` as the business definition of unlimited.

Membership changes and concurrent usage operations require transactional consistency. See [../design/subscription/06-concurrency-and-idempotency.md](../design/subscription/06-concurrency-and-idempotency.md).

## Unresolved lifecycle cases

OPEN items are centralized in [open-decisions.md](open-decisions.md). Relevant IDs include OD-010 through OD-013 and OD-021 through OD-031.

## Conceptual tables

APPROVED conceptually, not implemented:

- `subscriptions`: lifecycle state
- `subscription_transactions`: append-only historical records

Required concerns: provider identifiers, provider subscription identifiers, provider transaction identifiers, provider event identifiers, event deduplication, idempotent processing, transaction history, refund history, expiration, payment failure handling, optimistic locking, monetary amounts using `BigDecimal`, currency information, audit timestamps.

Phase 8.1 proposes a physical schema in [../design/subscription/02-database-design.md](../design/subscription/02-database-design.md). That proposal is not approved DDL. No executable migration is specified here.
