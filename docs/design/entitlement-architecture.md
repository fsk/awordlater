# Entitlement architecture

Status: IMPLEMENTED for current membership resolution and public `/v1/me` derivation. Later features such as devices, AI, and offline learning remain unimplemented. Design notes: [subscription/04-entitlement-resolution.md](subscription/04-entitlement-resolution.md).

## Decision

Subscriptions are the business source of truth for paid rights. `EntitlementService` is the single application-level decision point for membership and feature availability. Numeric limits are separate from boolean features. See [../adr/ADR-002-centralized-entitlement-resolution.md](../adr/ADR-002-centralized-entitlement-resolution.md), [../adr/ADR-003-subscription-lifecycle-and-history.md](../adr/ADR-003-subscription-lifecycle-and-history.md), and [../adr/ADR-008-clean-premium-transition.md](../adr/ADR-008-clean-premium-transition.md).

Do not authorize with `account.premium() || subscription.isActive()`. After the Phase 8 transition, `accounts.premium` is not an authorization source.

## Resolution flow

```mermaid
sequenceDiagram
  participant Client
  participant API
  participant EntitlementService
  participant SubscriptionStore
  Client->>API: authenticated request
  API->>EntitlementService: resolve(accountId)
  EntitlementService->>SubscriptionStore: grants for account
  SubscriptionStore-->>EntitlementService: subscription rows
  EntitlementService-->>API: MembershipSnapshot
```

Authentication identifies the account. It does not carry a long-lived Premium flag. Each business operation that needs membership resolves a fresh snapshot.

A persisted `ACTIVE` row whose validity boundary has passed must not grant Premium. Cleanup jobs may update status later. See SUB-022.

## Conceptual model

| Concept | Responsibility |
|---|---|
| MembershipTier | FREE or PREMIUM |
| SubscriptionPlan | MONTHLY, YEARLY, LIFETIME |
| SubscriptionStatus | Lifecycle state of one subscription |
| SubscriptionProvider | MOCK initially; Apple/Google later |
| SubscriptionEntity | Current lifecycle |
| SubscriptionTransactionEntity | Append-only history |
| SubscriptionService | Lifecycle transitions |
| EntitlementService | Feature and limit resolution |
| Feature | Boolean capability |
| MembershipLimits | Numeric finite or unlimited limits |
| PaymentProvider / MockPaymentProvider | Purchase and event intake |

Do not persist a duplicated entitlement row per feature. Do not create `subscription_plan_features`, `subscription_plans`, `account_entitlements`, or `membership_tiers`.

Membership tier, subscription product, lifecycle status, and effective entitlement are distinct. See [../product/membership-and-subscriptions.md](../product/membership-and-subscriptions.md).

## Features and limits

Boolean features: OFFLINE_STUDY, OFFLINE_SYNC, AI_WORD_COMPLETION, SPACED_REPETITION, PERSISTENT_NOTIFICATIONS, MULTIPLE_LANGUAGE_PAIRS, CUSTOM_CHALLENGE_TARGET.

Numeric limits modeled separately: daily word additions, daily vocabulary questions, language pair count, active devices, restricted applications, AI generations per day, challenge targets.

Unlimited commercial limits are explicit. Do not use `Integer.MAX_VALUE` as the business definition of unlimited.

## Usage counters

APPROVED (MEM-011): membership changes never reset daily usage counters. Remaining finite quota is `max(0, limit - used)`.

## Mock provider boundary

Mock purchase and webhook simulation exist only in explicitly permitted local and test environments. Production configuration must fail closed: mock events must not grant Premium.

## Transition of `accounts.premium`

APPROVED clean transition (MEM-006, MEM-009):

1. Introduce subscriptions and entitlement resolution.
2. Do not backfill existing `premium = true` test accounts.
3. Do not dual-write or dual-read the boolean as an authorization source.
4. Derive the public `GET /v1/me.premium` field from effective entitlement.
5. Drop the column only after Java mappings, queries, projections, fixtures, and API derivation have moved, in the same compatible implementation step.

IMPLEMENTED in Phase 8.5: V18 drops `accounts.premium`. Existing test accounts without valid paid coverage resolve as Free. Unrelated account and vocabulary data remain. Historical Phase 7.1 backfill text is SUPERSEDED.

## Money and audit

APPROVED concerns: `BigDecimal` amounts, currency, provider identifiers, event identifiers, optimistic locking, audit timestamps, refund history, expiration, payment failure handling, idempotent event processing.

Physical columns are PROPOSED in [subscription/02-database-design.md](subscription/02-database-design.md) and remain OPEN under OD-010 until implementation review.
