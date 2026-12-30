# Phase 8.3 entitlement resolution review

Reviewed persistence commit: `7d5f125738baad664d193f8bbd8d014a647fe205`.

Phase 8.3 implements centralized membership resolution and review corrections R-18 through R-24. Current public HTTP authorization still uses `accounts.premium` until Phase 8.5.

## Review findings

| Finding | Status | Result |
|---|---|---|
| R-18 Redundant unique constraint | RESOLVED | V13 drops `uq_subscriptions_owner_id`. `pk_subscriptions` and `uq_subscriptions_owner_id_provider` remain. The composite history foreign key still uses `(owner_id, id, provider)`. |
| R-19 Terminal auto-renewal | RESOLVED | `ck_subscriptions_terminal_auto_renew` rejects `auto_renew_enabled = true` on EXPIRED, REFUNDED, REVOKED, and SUPERSEDED. Entity terminal transitions already disable renewal. Historical `cancelled_at` remains allowed. |
| R-20 Lifetime expiration | RESOLVED | Lifetime rows may be ACTIVE, REVOKED, or REFUNDED only. PENDING Lifetime is not persisted. `expire(...)` rejects Lifetime. Abandoned recurring PENDING behavior is unchanged. |
| R-21 Monetary precision | RESOLVED | `SubscriptionMoney` enforces `NUMERIC(19,4)`: non-negative, scale at most 4, at most 15 integer digits, no silent rounding. |
| R-22 Concurrency classification | RESOLVED | Concurrency tests accept only SQLSTATE `23505` plus the expected unique constraint, or an optimistic-lock exception. Foreign-key, check, and generic integrity failures are rejected. |
| R-23 Effective Premium validity | RESOLVED | `SubscriptionEntity.grantsPremiumAt(Instant)` is the single-subscription authorization rule. Occupying a uniqueness slot is not proof of Premium. |
| R-24 Provider identifier canonicalization | RESOLVED | External identifiers are opaque and case-sensitive. Null, empty, blank, padded, and over-length values are rejected. Fingerprints use the same policy. |

## Database

V13: `V13__strengthen_subscription_integrity.sql`.

Removed index: `uq_subscriptions_owner_id` on `(owner_id, id)`. Primary-key lookup already identifies a row. The remaining three-column unique key is the parent of `fk_subscription_transactions_subscription_owner`.

Added constraints:

- `ck_subscriptions_terminal_auto_renew`
- `ck_subscriptions_lifetime_status`
- strengthened `ck_subscriptions_provider_subscription_id`
- strengthened `ck_subscription_transactions_provider_event`
- strengthened `ck_subscription_transactions_provider_transaction_id`

V13 does not rewrite financial history. If a V12 database already contains a terminal row with auto-renew enabled, a Lifetime PENDING or EXPIRED row, or a padded provider identifier, Flyway fails and leaves the inconsistent row in place for explicit repair.

The future `accounts.premium` removal migration is V15 in Phase 8.5.

PostgreSQL `[[:space:]]` checks reject ASCII padding. Java `Character.isWhitespace` also rejects additional Unicode separators such as NBSP. Application validation is therefore at least as strict as the database.

## Membership model

- `MembershipTier`: `FREE`, `PREMIUM`
- `Feature`: `AI_WORD_COMPLETION`, `OFFLINE_STUDY`, `OFFLINE_SYNC`, `SPACED_REPETITION`, `PERSISTENT_NOTIFICATIONS`, `CUSTOM_CHALLENGE_TARGET`
- Numeric language-pair, device, restricted-app, and quota limits are not boolean features.
- `UsageLimit.limited(n)` / `UsageLimit.unlimited()`; unlimited is not `-1` or `Integer.MAX_VALUE`.
- `MembershipSnapshot` is immutable. FREE has no product and no `validUntil`. Lifetime Premium has a null `validUntil`. Recurring Premium uses `expiresAt`, or `gracePeriodUntil` while in grace.

## EntitlementService

Public API: `MembershipSnapshot resolve(UUID ownerId)`.

Resolution loads occupying `ACTIVE` / `GRACE_PERIOD` rows with `findByOwnerIdAndStatusIn`, evaluates `grantsPremiumAt(clock.instant())`, and otherwise returns FREE. It never reads `accounts.premium`. It does not expire stale rows, lock accounts, or load history.

Unknown owner IDs with no occupying grant resolve FREE. The resolver is not an authentication mechanism. Callers must already possess an authenticated account ID.

During the Phase 8.3–8.4 transition:

- `accounts.premium = true` without a subscription resolves FREE in `EntitlementService`.
- A valid subscription with `accounts.premium = false` resolves PREMIUM in `EntitlementService`.
- Existing `/v1/me`, usage charging, and `AccountPrincipal` continue to use the legacy boolean until Phase 8.5.

## Configuration

`awordlater.membership` owns product limits and offline authorization caps. `awordlater.usage.daily-limit` remains the live Free charging cap until Phase 8.5. Both default to 10.

Offline caps: MONTHLY 7 days, YEARLY 30 days, LIFETIME 90 days. Later issuance must also cap the document by remaining entitlement validity. This phase does not issue offline documents.

## Remaining work

Phase 8.4: SubscriptionService, mock payment, purchase orchestration, abandoned PENDING cleanup.

Phase 8.5: migrate authenticated callers to `EntitlementService`, derive `GET /v1/me.premium`, drop `accounts.premium` in V15.

## Verification

Isolated `./mvnw -B -ntp clean verify` succeeded: Surefire 219, Failsafe 134, merged JaCoCo line 972/1011 (96.1%), branch 484/560 (86.4%), Checkstyle 0, SpotBugs 0. PIT: 382 mutations, 373 killed (98%), 0 without coverage. Entitlement resolution issued one subscription SELECT per `resolve` call. `SubscriptionConcurrencyIT` and `EntitlementConcurrencyIT` passed five additional repeats. Isolated `smoke.py` passed on port 18080 against disposable PostgreSQL on 55432. Workspace `target/` remained exposed to IDE ECJ MapStruct stub overwrite, so verification ran from an isolated source copy.
