# Notifications and daily study

## Current implementation

IMPLEMENTED:

- The client creates a one-shot plan with `PUT /v1/plans/{clientPlanId}`.
- The backend shuffles word IDs, assigns random times, stores `plans` and `plan_events`, and charges reminder quota.
- The mobile client is expected to schedule local notifications. The backend does not send push notifications.
- Free reminder quota is 10 per local day. Premium bypasses the cap.
- Plan replay is idempotent for the same client plan ID and payload.

This is not the target recurring daily study model. Do not assume `plans` and `plan_events` must be dropped or reused unchanged. See [../design/current-state-gap-analysis.md](../design/current-state-gap-analysis.md) and OD-009.

## Daily study settings

APPROVED conceptual fields:

- Start time
- End time
- Daily question count
- Enabled
- Study mode
- Persistent reminder level
- Time zone obtained from the account

The user configures preferences once. The system automatically generates daily schedules. Users can pause and resume notifications.

Do not introduce user-created weekly schedules, complex future plan management, holiday alarm modes, bootcamp mode, hardcore mode, or separate weekend configurations.

The backend determines daily study schedule, random notification times, vocabulary selection, usage accounting, notification content, and answer evaluation.

Free users receive up to 10 new scheduled vocabulary questions per local day. Premium users have no commercial daily question quota.

When Premium expires:

- Preserve previous study preferences.
- Apply Free limits to future generation.
- Existing generated plans should follow previously approved completion rules where compatible with the redesigned model.
- Reconcile legacy plan behavior before implementation (OD-009).

## Infrastructure

APPROVED: Spring Scheduler, PostgreSQL, `FOR UPDATE SKIP LOCKED`, `NotificationProvider` abstraction, `MockNotificationProvider` initially, Firebase Cloud Messaging in a future integration.

Do not introduce RabbitMQ, Kafka, or Quartz in the initial design.

Design: [../design/notification-architecture.md](../design/notification-architecture.md).

## Persistent notification mode

APPROVED modes: NORMAL (everyone), PERSISTENT (Premium-only).

Approved reminder presets:

| Preset | Interval | Maximum reminders |
|---|---|---|
| LIGHT | 30 minutes | 2 |
| NORMAL | 15 minutes | 3 |
| INTENSIVE | 10 minutes | 3 |

Reminder settings must be configurable from the backend.

Rules:

- Reminder attempts do not consume additional daily quota.
- Reminders belong to the original logical question.
- Accepted answers cancel future reminders.
- Stop reminders across devices when an answer is accepted.
- Never send reminders outside configured working hours.
- Unanswered questions appear in the missed questions section.
- Support snoozing in Persistent mode.

OPEN (OD-014): reminder overlap, snooze behavior, and notification overload prevention.

Do not add aggressive alarms or operating-system restriction bypasses.

## Delivery guarantees

APPROVED:

- Do not claim that provider acceptance guarantees actual device delivery.
- Do not promise exactly-once push notification delivery.
- A logical question can have multiple device deliveries.
- Only one logical usage charge is allowed.
- The first valid accepted answer determines the outcome.
- Subsequent submissions must not duplicate learning history or challenge progress.
- Notification cancellation across other devices is best effort.
