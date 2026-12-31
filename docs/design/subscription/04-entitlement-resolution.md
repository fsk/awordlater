# Entitlement resolution

Status: IMPLEMENTED. Centralized resolution uses subscriptions as the source of truth. Public `GET /v1/me.premium` and quota charging read `EntitlementService`.

## API

Resolve once per business operation and reuse the snapshot.

```java
public MembershipSnapshot resolve(UUID ownerId);
```

Consumers call `resolve` once, then use `isPremium()`, `hasFeature(...)`, and `limits()`. Do not query subscriptions once per feature.

`GET /v1/me` uses `resolve(ownerId).isPremium()`. Quota charging resolves membership after the account write lock.

## Snapshot

```java
public record MembershipSnapshot(
    MembershipTier tier,
    SubscriptionPlan plan,
    Set<Feature> features,
    MembershipLimits limits,
    Instant validUntil) {

  public boolean isPremium() {
    return tier == MembershipTier.PREMIUM;
  }
}
```

`plan` and `validUntil` are null for FREE. Lifetime `validUntil` is null. Recurring Premium `validUntil` is the covering paid-period end, or `gracePeriodUntil` during grace.

The snapshot is immutable and valid only for the current operation. Do not store it on `AccountPrincipal` or in the session row.

## Resolution algorithm

1. Load the occupying `ACTIVE` or `GRACE_PERIOD` subscription for `ownerId`.
2. Load at most one covering paid period from applied payment coverage. The interval is half-open: `coverage_start_at <= now < coverage_end_at`. Lifetime coverage has no end.
3. A grant is effective when a remaining paid period covers `now`, or when the occupying row is inside a valid 72-hour renewal-failure grace window. Lifecycle status alone does not grant access during an unpaid gap.
4. Ignore PENDING, EXPIRED, REVOKED, REFUNDED, SUPERSEDED, and periods that do not cover `now`.
5. If any effective grant exists, tier is PREMIUM. If several exist, PREMIUM still applies; overlapping grants are OD-021 / OD-030.
6. Offline window uses the effective plan: MONTHLY 7 days, YEARLY 30 days, LIFETIME 90 days, and must not exceed remaining entitlement validity (OFF-002, OFF-003).
7. If no effective grant exists, tier is FREE.

Do not read `accounts.premium`. Do not OR it with subscription state.

## Feature enum

Only boolean capabilities:

```java
public enum Feature {
  AI_WORD_COMPLETION,
  OFFLINE_STUDY,
  OFFLINE_SYNC,
  SPACED_REPETITION,
  PERSISTENT_NOTIFICATIONS,
  CUSTOM_CHALLENGE_TARGET
}
```

Do not add `UNLIMITED_WORD_ADDITIONS` or `UNLIMITED_REMINDERS`. Those are numeric limits.

FREE has none of these features. PREMIUM has all of them. Device count, language-pair count, restricted-app count, and quotas are limits, not features.

## Limits

```java
public record UsageLimit(boolean unbounded, long finiteValue) {
  public static UsageLimit unlimited() { return new UsageLimit(true, 0); }
  public static UsageLimit limited(long value) { return new UsageLimit(false, value); }

  public boolean isUnlimited() { return unbounded; }

  public OptionalLong remaining(long used) {
    if (unbounded) {
      return OptionalLong.empty();
    }
    return OptionalLong.of(used >= finiteValue ? 0 : finiteValue - used);
  }
}

public record MembershipLimits(
    UsageLimit dailyWordAdditions,
    UsageLimit dailyScheduledQuestions,
    UsageLimit dailyAiGenerations,
    UsageLimit activeDevices,
    UsageLimit languagePairs,
    UsageLimit restrictedApplications,
    List<Integer> allowedChallengeTargets,
    int defaultChallengeTarget) {}
```

| Limit | FREE | PREMIUM |
|---|---|---|
| Daily word additions | 10 | unlimited |
| Daily scheduled questions | 10 | unlimited |
| Active devices | 1 | 3 |
| Language pairs | 1 | unlimited |
| Restricted applications | 1 | 3 |
| AI generations | unavailable (`limited(0)`) | 50 per local day |
| Challenge targets | fixed 10 | 5, 10, 15, 20, 30; default 10 |

Represent unavailable AI as `limited(0)` plus `hasFeature(AI_WORD_COMPLETION) == false`. Do not use a magic large number.

IMPLEMENTED: `awordlater.membership` owns product limits for `EntitlementService` and `UsageService`. `awordlater.usage.daily-limit` is removed. Do not copy `10`, `3`, and `50` into WordService, PlanService, and UsageService.

## Session lookup

Current optimized lookup is one `sessions`/`accounts` join returning id and zone:

- `SessionRepository.findActiveAccount`
- `ActiveAccountProjection`
- `SessionAccountLookup`
- `AccountPrincipal`

IMPLEMENTED: `AccountPrincipal` carries identity and zone only. The one-query identity lookup remains. Entitlements are resolved in the service that needs them.

Do not join subscriptions into every authenticated request if the endpoint does not need membership. `GET /v1/words` list does not need Premium today. `POST /v1/words` does, through usage charging.

Avoid N+1: one `resolve(ownerId)` per operation, not one query per feature check.

## Downgrade and counters

UsageService must receive limits from the snapshot resolved under the account lock. Membership change and charge share that lock so a downgrade cannot reset or bypass counters (MEM-011, OD-028).

## Configuration ownership

| Value | Owner |
|---|---|
| Free daily addition/question caps | membership limits configuration |
| Premium device/app/AI/challenge limits | membership limits configuration |
| Session TTL | existing session properties |
| Mock payment enablement | payment mock properties |

Hardcoding commercial limits in multiple services is forbidden after Phase 8.3.

Unknown owner IDs with no occupying grant resolve FREE. `EntitlementService` is not authentication.

A resolved snapshot is valid for one business operation. Later operations must resolve again. Do not cache membership in Redis, the session, or `AccountPrincipal`. Quota charging resolves after the account write lock and reuses that snapshot inside the same transaction.
