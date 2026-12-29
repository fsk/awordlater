# ADR-006: PostgreSQL-backed notification scheduling

- Status: APPROVED
- Date: 2026-12-30

## Context

The current backend stores client-created plans and does not send push notifications. The target product needs reliable daily scheduling across backend instances.

## Decision

Use Spring Scheduler and PostgreSQL with `FOR UPDATE SKIP LOCKED` for work claiming. Abstract delivery behind `NotificationProvider`, starting with a mock provider. Do not introduce RabbitMQ, Kafka, or Quartz in the initial design.

Do not hold database locks during external notification calls. Do not promise exactly-once push delivery. One logical question may fan out to multiple devices and may consume quota only once.

## Consequences

- Phase 14 must reconcile current `plans` / `plan_events`.
- FCM remains a later integration.
- Claim recovery, retry, and backoff are required implementation work.
