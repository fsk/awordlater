# Open decisions

These items are OPEN or DEFERRED. They are not approved implementation choices.

## OPEN

| ID | Topic | Notes |
|---|---|---|
| OD-001 | Word normalization algorithm | Unicode, locale case, Turkish dotted/dotless I, accents. See vocabulary spec. |
| OD-002 | Spaced repetition algorithm | Backend-owned; no formula chosen. |
| OD-003 | Learned-word counting | Five distinct local days of correct answers is approved as a suggestion trigger. Exact definition of an objectively correct answer versus flashcard self-assessment remains open. |
| OD-004 | Duplicate-word API payload | Must return enough information to open the existing entry. Exact JSON is not approved. Current error bodies are empty. |
| OD-005 | Recycle-bin restore conflict | Concurrent restore versus new insert. |
| OD-006 | Device selection incomplete | Behavior after Premium expiry or device-limit hit, before the user selects a device. |
| OD-007 | Challenge eligibility drop | Fewer than 20 eligible words after deletion, downgrade, learned exclusions, insufficient distractors. Access must not stay permanently blocked. Exact UX is open. |
| OD-008 | Challenge target change mid-day | Premium target change during an active challenge. |
| OD-009 | Legacy plan reconciliation | Existing `plans` / `plan_events` versus recurring daily study settings. |
| OD-010 | Subscription physical schema | Conceptual tables only. No finalized columns. |
| OD-011 | Subscription prices | Not approved. |
| OD-012 | Grace-period provider mapping | Mock policy is approved. Real provider events need later reconciliation. |
| OD-013 | Statutory termination and refunds | Legal review required before commercial launch. |
| OD-014 | Persistent reminder overlap and snooze | Implementation review required. |
| OD-015 | Offline cryptography and sync protocol | Assumptions must be documented in Phase 15. |
| OD-016 | Application restriction feasibility | Native prototype required. Android and iOS may differ. |
| OD-017 | Technical safety limits | Abuse protection is allowed; numeric safety limits are not set here. |
| OD-018 | Time-zone change during a local day | Quota and challenge day boundary after a zone change. |
| OD-019 | First language-pair selection | When a Free user chooses the pair: registration versus first word. |
| OD-020 | Question skip policy | Exact algorithm when a candidate cannot form an unambiguous question. |

## DEFERRED

| ID | Topic | Notes |
|---|---|---|
| DF-001 | Redis | Deferred until measured need. |
| DF-002 | Apple App Store / Google Play billing | After company and provider readiness. |
| DF-003 | Firebase Cloud Messaging | After mock notification provider. |
| DF-004 | Paid AI provider | Mock provider first. |
| DF-005 | RabbitMQ, Kafka, Quartz | Not in the initial notification design. |

## PROPOSED

| ID | Topic | Notes |
|---|---|---|
| PR-001 | Caffeine local cache | Proposed for shared AI dictionary lookup. |
| PR-002 | Conceptual component names | `EntitlementService`, `MockPaymentProvider`, and similar names are conceptual until implementation. |
