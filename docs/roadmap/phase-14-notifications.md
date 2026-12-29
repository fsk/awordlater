# Phase 14 — Notification and scheduling

## Objective

Replace or evolve client-created one-shot plans into backend-generated daily study schedules and reliable notification delivery.

## Scope

- Recurring study settings
- Existing plan model evolution
- Daily schedule generation
- Spring Scheduler
- PostgreSQL work claiming
- Mock notification provider
- Multi-device delivery tracking
- Persistent reminders

## Out of scope

FCM production integration, RabbitMQ/Kafka/Quartz, offline local scheduling.

## Dependencies

Phase 9 devices and notification preferences. Phase 12 selection. Phase 13 answer evaluation. Phase 8 Premium persistent mode and question quota.

## Expected database impact

Study settings, scheduled jobs, logical questions, deliveries, reminder state. Decide reuse versus evolution of `plans` / `plan_events` (OD-009). New Flyway files. Keep historical word IDs without a words FK unless later approved.

## Expected API impact

Study settings, pause/resume, missed questions, answer submit. Current `PUT /v1/plans/{id}` remains until an approved deprecation.

## Business invariants

NTF-001–NTF-015, DEV-007, DEV-008, CHL-007, CHL-010. Free 10 new scheduled questions per local day. Reminders do not extra-charge. One logical charge across devices. First valid answer wins.

## Unit tests

Working hours, DST, reminder presets, quota versus reminder distinction.

## Integration tests

Daily generation, mock delivery, answer cancels reminders, Premium persistent mode, Free quota.

## Concurrency tests

Multi-instance `SKIP LOCKED` claiming, duplicate answer submit, claim recovery.

## Security considerations

Token invalidation, no lock during provider calls, mock provider isolation.

## Acceptance criteria

- User configures study settings once.
- Backend generates the daily schedule.
- Multi-device delivery does not multiply quota.
- Persistent reminders stay inside working hours.

## Outstanding decisions

OD-009, OD-014. Legacy plan completion rules.
