# Notification architecture

Status: APPROVED infrastructure direction. Not implemented. Current backend only stores client-created plans.

See [../product/notifications.md](../product/notifications.md) and [../adr/ADR-006-postgresql-notification-scheduling.md](../adr/ADR-006-postgresql-notification-scheduling.md).

## Approved infrastructure

- Spring Scheduler
- PostgreSQL
- `FOR UPDATE SKIP LOCKED`
- `NotificationProvider` abstraction
- `MockNotificationProvider` initially
- Firebase Cloud Messaging later

Do not introduce RabbitMQ, Kafka, or Quartz in the initial design.

## Conceptual responsibilities

| Component | Responsibility |
|---|---|
| DailyStudyPlanService | Generate the local-day schedule from study settings |
| WordSelectionService | Select eligible vocabulary |
| NotificationScheduler | Claim due work |
| NotificationService | Build logical questions and evaluate answers |
| NotificationProvider | Deliver to a device token |
| NotificationDelivery | Per-device delivery tracking |

Names are conceptual until Phase 14.

## Processing requirements

APPROVED:

- Persistent scheduled jobs
- Atomic work claiming
- Bounded batch processing
- Multi-instance execution
- Claim expiration or recovery
- Bounded retry and backoff
- Permanent failure handling
- Idempotent state transitions
- Logical question identifiers
- Delivery tracking per device
- Duplicate notification mitigation
- Provider token invalidation
- Time-zone-aware scheduling
- Daylight saving time behavior
- Working-hours enforcement

Do not hold database locks during external notification calls.

## Logical question versus delivery

```mermaid
flowchart TD
  Q[Logical question]
  Q --> D1[Device A delivery]
  Q --> D2[Device B delivery]
  Q --> D3[Device C delivery]
  Q --> U[One usage charge]
  Q --> A[First valid accepted answer]
```

Provider acceptance is not device delivery. Exactly-once push is not promised. Cross-device cancellation is best effort.

## Current plan model

IMPLEMENTED `plans` / `plan_events` remain in production. Phase 14 must reconcile them (OD-009). `plan_events.word_id` must keep no foreign key to `words.id` unless a later approved schema change says otherwise.
