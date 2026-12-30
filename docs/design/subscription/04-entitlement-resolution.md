# Entitlement resolution

Status: PROPOSED service design. APPROVED direction: centralized resolution, subscriptions as source of truth. Phase 8.2 persisted occupying rows and timestamp fields. EntitlementService is not implemented.

## API

Resolve once per business operation and reuse the snapshot.

```java
public MembershipSnapshot resolve(UUID ownerId);

public MembershipTier resolveMembership(UUID ownerId);

public boolean hasFeature(UUID ownerId, Feature feature);

public MembershipLimits resolveLimits(UUID ownerId);
```

`resolveMembership`, `hasFeature`, and `resolveLimits` must call `resolve` internally or accept an already resolved snapshot. Do not query subscriptions once per feature.

`GET /v1/me` uses `resolve(ownerId).premium()` for the public boolean.

## Snapshot

```java
public record MembershipSnapshot(
    UUID ownerId,
    MembershipTier tier,
    SubscriptionPlan activePlan,
    Instant evaluatedAt,
    Instant entitlementValidUntil,
    Set<Feature> features,
    MembershipLimits limits) {

  public boolean premium() {
    return tier == MembershipTier.PREMIUM;
  }
}
```

`activePlan` and `entitlementValidUntil` are null for FREE. Lifetime `entitlementValidUntil` is null.

The snapshot is immutable and valid only for the current operation. Do not store it on `AccountPrincipal` or in the session row.

## Resolution algorithm

1. Load occupying subscription rows for `ownerId`. One query is enough.
2. Evaluate each row against `clock.instant()`.
3. A grant is effective when status is ACTIVE and the paid interval contains `now`, or status is GRACE_PERIOD and the grace interval contains `now`.
4. Ignore PENDING, EXPIRED, REVOKED, REFUNDED, SUPERSEDED, and stale ACTIVE rows past their boundary.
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
  MULTIPLE_LANGUAGE_PAIRS,
  CUSTOM_CHALLENGE_TARGET
}
```

Do not add `UNLIMITED_WORD_ADDITIONS` or `UNLIMITED_REMINDERS`. Those are numeric limits.

FREE has none of these features. PREMIUM has all of them. Device count, language-pair count, restricted-app count, and quotas are limits, not features.

## Limits

```java
public record Limit(boolean unlimited, Integer finiteValue) {
  public static Limit unlimited() { return new Limit(true, null); }
  public static Limit finite(int value) { return new Limit(false, value); }

  public int remaining(int used) {
    if (unlimited) {
      throw new IllegalStateException("unlimited has no remaining count");
    }
    return Math.max(0, finiteValue - used);
  }
}

public record MembershipLimits(
    Limit dailyWordAdditions,
    Limit dailyScheduledQuestions,
    Limit activeDevices,
    Limit languagePairs,
    Limit restrictedApplications,
    Limit dailyAiGenerations,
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
| AI generations | unavailable (`finite(0)` or a dedicated unavailable flag) | 50 per local day |
| Challenge targets | fixed 10 | 5, 10, 15, 20, 30; default 10 |

Represent unavailable AI as `finite(0)` plus `hasFeature(AI_WORD_COMPLETION) == false`. Do not use a magic large number.

Current `awordlater.usage.daily-limit: 10` remains the implemented Free cap until Phase 8.5. After centralization, membership limits should have one configuration owner. PROPOSED: `MembershipLimitProperties` under `awordlater.membership`. Do not copy `10`, `3`, and `50` into WordService, PlanService, and UsageService.

## Session lookup

Current optimized lookup is one `sessions`/`accounts` join returning id, zone, and premium:

- `SessionRepository.findActiveAccount`
- `ActiveAccountProjection`
- `SessionAccountLookup`
- `AccountPrincipal`

PROPOSED: drop `premium` from the principal. Keep the one-query identity lookup. Resolve entitlements in the service that needs them.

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
