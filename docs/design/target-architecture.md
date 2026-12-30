# Target architecture

Status: APPROVED direction. Current implementation remains [../architecture.md](../architecture.md).

## System context

```mermaid
flowchart LR
  Android[Native Android]
  iOS[Native iOS]
  API[AwordLater backend]
  DB[(PostgreSQL)]
  MockPay[MockPaymentProvider]
  MockAI[Mock AI provider]
  MockPush[MockNotificationProvider]
  Android --> API
  iOS --> API
  API --> DB
  API --> MockPay
  API --> MockAI
  API --> MockPush
```

Native clients own UI, TTS, local notifications when offline, and platform restriction APIs. The backend owns entitlements, quotas, vocabulary rules, question evaluation, schedule generation, and online business rules.

## Current packages

IMPLEMENTED: `account`, `word`, `plan`, `usage`, `shared`.

PROPOSED future feature packages, names not finalized: `subscription` (including membership and entitlement resolution), device, learning, challenge, notification, dictionary, offline. Phase 8.1 package proposal: [subscription/README.md](subscription/README.md).

Keep feature-based packages. Do not introduce generic service hierarchies, generic CRUD frameworks, unnecessary use-case interfaces, or premature microservices.

## Layering

IMPLEMENTED and retained:

- Controllers talk to services.
- Services own transactions.
- Repositories persist.
- MapStruct mappers only transform.
- Constructor injection.
- `CentralMapperConfig` with `ReportingPolicy.ERROR`.
- DTO records.
- Entity encapsulation, no public setters, no Lombok `@Data` on entities.
- Controlled builders and domain behavior methods.
- `BaseEntity`, `AuditableEntity`, `VersionedEntity`, optimistic locking.
- Flyway, PostgreSQL, Hibernate `ddl-auto: validate`.
- Testcontainers, ArchUnit, Spotless, Checkstyle, SpotBugs, JaCoCo, PIT.

Do not put business logic in MapStruct mappers. Do not replace relational vocabulary data with JSONB business models. Do not use manual setter chains.

## Engineering versions verified from the repository

| Item | Value |
|---|---|
| Java | 21 |
| Spring Boot | 3.5.15 |
| MapStruct | 1.6.3 |
| ArchUnit | 1.4.1 |
| Spotless plugin | 2.44.5 |
| google-java-format | 1.27.0 |
| Checkstyle plugin | 3.6.0 |
| SpotBugs plugin | 4.9.3.2 |
| JaCoCo | 0.8.13 |
| PIT plugin | 1.19.1 |
| Merged JaCoCo line gate | 90% |
| Merged JaCoCo branch gate | 75% |
| SpotBugs | Max effort / High threshold |

Quality gates: [../quality/quality-gates.md](../quality/quality-gates.md).

## API error contract

IMPLEMENTED: empty error bodies, status codes, `X-Trace-Id`. Preserve unless an explicit contract change is approved. See [../exception-handling.md](../exception-handling.md) and [../api-contract.md](../api-contract.md).

A structured error envelope remains future work: [../future-error-response.md](../future-error-response.md). Duplicate-word payloads that need existing-entry identifiers will require an approved contract change (OD-004).

## Cross-cutting target services

Conceptual, not implemented:

- Entitlement resolution: [entitlement-architecture.md](entitlement-architecture.md)
- Subscription architecture: [subscription/README.md](subscription/README.md)
- Shared AI dictionary: [ai-dictionary-architecture.md](ai-dictionary-architecture.md)
- Notification scheduling: [notification-architecture.md](notification-architecture.md)
- Conceptual data model: [conceptual-data-model.md](conceptual-data-model.md)

## Time

Retain account IANA zones, injected `Clock`, UTC storage, and local `LocalDate` accounting. See [../product/business-rules.md](../product/business-rules.md).
