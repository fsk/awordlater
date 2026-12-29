# Membership and subscriptions

## Current implementation

IMPLEMENTED:

- `accounts.premium` is a boolean, default `false`.
- `GET /v1/me` returns `premium`.
- Premium bypasses the free daily addition and reminder caps and still records usage.
- There is no subscription, payment, entitlement, or refund model.

Do not remove or modify `accounts.premium` in documentation-only work. Replacement belongs to Phase 8.

## Target membership

APPROVED:

- Tiers: FREE, PREMIUM.
- Paid products: MONTHLY, YEARLY, LIFETIME.
- All Premium products provide the same core features.
- Offline authorization validity is the approved exception: MONTHLY 7 days, YEARLY 30 days, LIFETIME 90 days. See [offline-learning.md](offline-learning.md).
- Feature matrix: [feature-matrix.md](feature-matrix.md).

## Entitlement source of truth

APPROVED:

- Subscriptions are the business source of truth for paid rights.
- `accounts.premium` must eventually be replaced through a safe migration.
- Existing Premium accounts must keep Premium access during that transition.
- The public `premium` response field must be preserved where required for API compatibility.
- Avoid persisted entitlement duplication.
- Do not introduce a `subscription_plan_features` table.
- Numeric limits are modeled separately from boolean feature availability where appropriate.

Conceptual components, not implemented: MembershipTier, SubscriptionPlan, SubscriptionStatus, SubscriptionProvider, SubscriptionEntity, SubscriptionTransactionEntity, SubscriptionService, EntitlementService, Feature, PaymentProvider, MockPaymentProvider.

Feature candidates: OFFLINE_STUDY, OFFLINE_SYNC, UNLIMITED_WORD_ADDITIONS, UNLIMITED_REMINDERS, MULTIPLE_LANGUAGE_PAIRS, MULTIPLE_DEVICES, AI_WORD_COMPLETION, SPACED_REPETITION, PERSISTENT_NOTIFICATIONS, CUSTOM_CHALLENGE_TARGET.

Design: [../design/entitlement-architecture.md](../design/entitlement-architecture.md).

## Payment providers

APPROVED:

- There is currently no real payment infrastructure. The company has not been established.
- Initial implementation uses `MockPaymentProvider`.
- Mock payment is available only in explicitly permitted local and test environments.
- Production must never grant Premium through a mock provider.
- Future integrations may include Apple App Store and Google Play.
- Do not finalize subscription prices or hardcode unapproved commercial decisions.

Mock provider must support testing: successful purchase, failed purchase, successful renewal, failed renewal, cancellation, cancellation reversal, expiration, grace period, full refund, partial refund, revocation, duplicate provider events.

## Lifecycle

APPROVED mock-provider product policy:

| Transition | Timing |
|---|---|
| Free → Monthly | Immediate activation |
| Free → Yearly | Immediate activation |
| Free → Lifetime | Immediate activation |
| Monthly → Yearly | Activate at the end of the current paid period |
| Yearly → Monthly | Activate at the end of the current paid period |
| Monthly or Yearly → Lifetime | Immediate Lifetime activation |

Lifetime users cannot purchase another subscription while Lifetime entitlement remains valid.

Automatic renewal cancellation:

- Disable automatic renewal.
- Preserve access until the paid period expires.
- Allow cancellation reversal before expiration where supported.
- Record lifecycle changes in history.

Automatic renewal cancellation is not the only legally available termination mechanism. Statutory termination, refunds, and mandatory consumer rights are separate concerns requiring legal review before commercial launch. This document makes no definitive legal claims.

## Grace period

APPROVED mock-provider policy:

- Duration: 72 hours.
- Applies to failed recurring subscription renewals.
- Premium access remains available during the grace period.
- Repeated failures must not extend the original grace period.
- A successful renewal restores active status.
- Expiration of the grace period removes recurring Premium access.
- Voluntary non-renewal does not trigger a grace period.
- Lifetime subscriptions do not use grace periods.

Real payment provider rules and verified provider events must be reconciled during future integration.

## Refunds

APPROVED:

- No additional unconditional voluntary refund guarantee.
- Support legally required refunds.
- Support provider-approved refunds.
- Support full and partial refund events.
- Preserve user vocabulary and learning history.
- Recalculate entitlements from remaining valid grants.

```mermaid
stateDiagram-v2
  [*] --> Free
  Free --> ActivePaid: Monthly/Yearly/Lifetime purchase
  ActivePaid --> ActivePaid: successful renewal
  ActivePaid --> Grace: failed recurring renewal
  Grace --> ActivePaid: successful renewal
  Grace --> Free: grace expires
  ActivePaid --> CancelScheduled: auto-renew cancelled
  CancelScheduled --> ActivePaid: cancellation reversed
  CancelScheduled --> Free: paid period expires
  ActivePaid --> Lifetime: upgrade to Lifetime
  Lifetime --> Lifetime: remains valid
```

Voluntary non-renewal does not enter Grace. Lifetime does not use Grace. Exact provider status names remain OPEN until Phase 8 schema review.

## Unresolved lifecycle cases

OPEN: OD-010, OD-011, OD-012, OD-013. Also unresolved until Phase 8 review:

- Overlapping grants after a partial refund
- Clock and provider timestamp disagreement
- Purchase during an unfinished plan-change at period end
- Account deletion while a subscription is active

## Conceptual tables

APPROVED conceptually, not implemented:

- `subscriptions`: lifecycle state
- `subscription_transactions`: append-only historical records

Required concerns: provider identifiers, provider subscription identifiers, provider transaction identifiers, provider event identifiers, event deduplication, idempotent processing, transaction history, refund history, expiration, payment failure handling, optimistic locking, monetary amounts using `BigDecimal`, currency information, audit timestamps.

Physical columns remain OPEN until implementation review. No executable DDL is specified here.
