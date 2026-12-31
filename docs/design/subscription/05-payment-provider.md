# Payment provider

Status: IMPLEMENTED for the mock provider in Phase 8.4. Real stores are DEFERRED (DF-002).

## Minimal components

| Component | Needed? | Role |
|---|---|---|
| `PaymentProvider` | Yes | Verify or accept a provider-neutral event |
| `MockPaymentProvider` | Yes | Local/test event source |
| `SubscriptionService` | Yes | Apply verified events to lifecycle rows |
| `SubscriptionTransactionService` | No as a separate type | Append history inside `SubscriptionService` unless the class becomes too large |
| `PaymentEventProcessor` | No initially | Same reason |

Do not add Apple or Google classes. Do not add store SDKs.

```java
public interface PaymentProvider {
  SubscriptionProvider provider();

  VerifiedPaymentEvent purchase(PurchaseRequest request, UUID reservationId, Instant reservedAt);

  VerifiedPaymentEvent failPurchase(PurchaseRequest request, UUID reservationId, Instant reservedAt);

  VerifiedPaymentEvent renew(
      String providerSubscriptionId, SubscriptionPlan plan, Instant periodStart, Instant periodEnd);

  VerifiedPaymentEvent failRenewal(
      String providerSubscriptionId,
      SubscriptionPlan plan,
      Instant periodStart,
      Instant periodEnd,
      Instant occurredAt);

  VerifiedPaymentEvent refundFull(
      String providerSubscriptionId, String originalTransactionId, Instant occurredAt);

  VerifiedPaymentEvent refundPartial(
      String providerSubscriptionId,
      String originalTransactionId,
      String refundRequestId,
      String amount,
      Instant occurredAt);

  VerifiedPaymentEvent revoke(String providerSubscriptionId, Instant occurredAt);

  String fullRefundTransactionId(String originalTransactionId);

  String partialRefundTransactionId(String originalTransactionId, String refundRequestId);

  String revokeTransactionId(String providerSubscriptionId);
}
```

Applied purchase, renewal, and lifetime events persist coverage bounds. Refunds attach to the original payment. Entitlement reads those periods. User HTTP requests are not payment proof. A client may request cancel, resume, or plan change. Only a verified provider event, or an explicitly enabled mock simulation, may activate Premium.

## Provider-neutral event

```java
public record VerifiedPaymentEvent(
    SubscriptionProvider provider,
    String providerEventId,
    String providerSubscriptionId,
    String providerTransactionId,
    String originalProviderTransactionId,
    SubscriptionEventType eventType,
    SubscriptionPlan plan,
    Instant occurredAt,
    Instant periodStart,
    Instant periodEnd,
    BigDecimal amount,
    String currency) {}
```

`periodEnd` is null for Lifetime. Amount and currency are null when the event is not financial.

Distinguish:

- User-requested actions: cancel auto-renew, resume auto-renew, schedule Monthly↔Yearly
- Provider events: purchase, renewal, failure, refund, revocation
- Local/test simulation: mock-only intake
- Entitlement queries: `EntitlementService`

## Mock enablement

IMPLEMENTED configuration, default disabled:

```yaml
awordlater:
  payment:
    mock:
      enabled: false
```

Fail closed:

| Condition | Behavior |
|---|---|
| Default config, mock disabled | Mock cannot grant Premium |
| `prod` profile | Startup fails if mock is enabled |
| `staging` or unknown environment | Startup fails if mock is enabled |
| `local` or `test` and mock enabled | Mock simulation allowed |
| `local` + `prod` | Startup fails |
| `test` + `prod` | Startup fails |
| `local` + `staging` | Startup fails |
| default profile + mock enabled | Startup fails |

Invalid mock configuration fails application startup.

Allowed profiles for mock: `local` and `test` only, and only when `awordlater.payment.mock.enabled=true`.

## No public mock endpoints

Do not add unauthenticated or ordinary authenticated URLs that activate Premium.

Local developers simulate purchases through automated tests that call `SubscriptionService` and `MockPaymentProvider` in-process. No local HTTP simulation endpoint was added.

## Logging

Log provider, event id, event type, owner id, and outcome. Do not log raw provider payloads, tokens, or payment secrets.

## Mock idempotency

The mock provider keys purchase replay by reservation id, partial refund replay by refund request id, and full refund or revoke replay by the original financial identity. Reusing a key with an equivalent command returns the original event, including the original occurrence timestamp. Reusing a key with a different amount, original transaction, owner subscription, or plan raises `EVENT_PAYLOAD_CONFLICT`. Invalid commands are rejected before a cached result is returned. The in-memory cache is process-local. After restart, application replay reuses the persisted occurrence timestamp so the stored fingerprint still matches.

## Prices

Mock fixtures may use synthetic amounts. Those amounts are not commercial prices (SUB-019, OD-011).
