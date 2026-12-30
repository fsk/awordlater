# Payment provider

Status: PROPOSED. Mock-only operation is APPROVED. Real stores are DEFERRED (DF-002).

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

  VerifiedPaymentEvent verify(ProviderEventEnvelope envelope);
}
```

User HTTP requests are not payment proof. A client may request cancel, resume, or plan change. Only a verified provider event, or an explicitly enabled mock simulation, may activate Premium.

## Provider-neutral event

```java
public record VerifiedPaymentEvent(
    SubscriptionProvider provider,
    String providerEventId,
    String providerSubscriptionId,
    String providerTransactionId,
    PaymentEventType eventType,
    Instant occurredAt,
    SubscriptionPlan plan,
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

PROPOSED configuration, default disabled:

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

PROPOSED: invalid mock configuration fails application startup. Silent ignore is weaker than fail-closed.

Allowed profiles for mock: `local` and `test` only, and only when `awordlater.payment.mock.enabled=true`.

## No public mock endpoints

Do not add unauthenticated or ordinary authenticated URLs that activate Premium.

Local developers simulate purchases through:

- Automated tests that call `MockPaymentProvider` in-process
- An optional local-only mechanism bound to the `local` profile, not registered otherwise

Exact local simulation transport is PROPOSED. It must be absent from production security configuration.

## Logging

Log provider, event id, event type, owner id, and outcome. Do not log raw provider payloads, tokens, or payment secrets.

## Prices

Mock fixtures may use synthetic amounts. Those amounts are not commercial prices (SUB-019, OD-011).
