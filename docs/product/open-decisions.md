# Open decisions

These items are OPEN, DEFERRED, or PROPOSED. They are not approved implementation choices unless a later record says so.

Each OPEN item records the problem, current approved constraints, a proposed resolution, the implementation phase, and whether it blocks that phase.

## OPEN

| ID | Topic | Problem | Current approved constraints | Proposed resolution | Phase | Blocks implementation |
|---|---|---|---|---|---|---|
| OD-001 | Word normalization algorithm | Duplicate detection needs a language-aware key. | Uniqueness is owner + normalized word + language pair. | Working assumption implemented: NFC, whitespace collapse, source-locale lowercasing. Not owner-approved. | 10 | Yes for Phase 10 uniqueness |
| OD-002 | Spaced repetition algorithm | Premium selection needs a backend-owned formula. | Backend owns the algorithm. | Working assumption implemented: scheduling version `1` intervals 1/3/7/14/30/60/90 days; selection version `2` adaptive weights. Not owner-approved as a scientific model. | 12 | No after Phase 12 working implementation |
| OD-003 | Learned-word counting | Five distinct local days of correct answers is a suggestion trigger. | Suggestion must not auto-change learned state. | Working assumption implemented: flashcard Remembered does not count. | 12 | No after Phase 12 working implementation |
| OD-004 | Duplicate-word API payload | Clients need the existing entry. | Current error bodies are empty. | Working assumption: `/v1/words` returns `{code,wordId,deleted}`. | 10 | Yes for duplicate API |
| OD-005 | Recycle-bin restore conflict | Concurrent restore versus new insert. | Database uniqueness remains the final protection. | Define conflict status and payload. | 10 | Yes for restore API |
| OD-006 | Device selection incomplete | Behavior after Premium expiry or device-limit hit, before the user selects a device. | User chooses the retained device. Data is preserved. | Working assumption: ordinary access is blocked until retain-one. Not owner-approved. | 9 | Yes for Phase 9 downgrade |
| OD-007 | Challenge eligibility drop | Access after deletion, downgrade, learned exclusions, or insufficient questions. | Application access must not stay permanently blocked. Exact UX is open. | After OD-007 product confirmation, align unlock, generation, and restriction rules. See also PR-003. | 13/16 | Yes for Phase 13 eligibility UX |
| OD-008 | Challenge target change mid-day | Premium target change during an active challenge. | Targets are 5/10/15/20/30. | Define whether the active day keeps the original target. | 13 | No for schema; yes for challenge UX |
| OD-009 | Legacy plan reconciliation | Existing `plans` / `plan_events` versus recurring daily study settings. | Do not drop or freeze plans without review. | Reconcile in Phase 14. | 14 | Yes for Phase 14 |
| OD-010 | Subscription physical schema | Phase 8.2 implemented V10–V12. Phase 8.3 added V13 integrity corrections. | Two conceptual tables; no `subscription_plan_features`. V1–V9 immutable. | Implemented schema is in [../design/subscription/02-database-design.md](../design/subscription/02-database-design.md). | 8.2 | No; schema landed |
| OD-011 | Subscription prices | Commercial amounts are not approved. | Do not hardcode unapproved prices. | Keep mock amounts as test fixtures only. | 8+ | No for mock lifecycle; yes for commercial launch |
| OD-012 | Grace-period provider mapping | Mock grace starts at paid-period expiration. Real provider events still need mapping. | 72 hours; repeated failures do not extend grace; Lifetime has no grace. | Reconcile real providers later. | 8.4 / later stores | No for mock persistence; yes for later stores |
| OD-013 | Statutory termination and refunds | Legal duties are not finalized. | Support legally required and provider-approved refunds. Preserve vocabulary. | Legal review before commercial launch. | commercial | No for mock Phase 8; yes for launch |
| OD-014 | Persistent reminder overlap and snooze | Implementation review required. | Persistent mode is Premium-only. | Specify overlap and snooze in Phase 14. | 14 | Yes for persistent reminders |
| OD-015 | Offline cryptography and sync protocol | Assumptions must be documented. | Offline windows 7/30/90; backend remains online source of truth. | Document protocol in Phase 15. | 15 | Yes for Phase 15 |
| OD-016 | Application restriction feasibility | Native prototype required. | Optional user-authorized restriction. | Android and iOS investigation. | 16 | Yes for Phase 16 |
| OD-017 | Technical safety limits | Abuse protection is allowed. | Unlimited membership usage does not prohibit safety limits. | Set numeric safety limits after measurement. | 8+ | No for commercial entitlement model |
| OD-018 | Time-zone change during a local day | Quota and challenge day boundary after a zone change. | Account IANA zone; local `LocalDate` accounting. | Define day-boundary behavior. | 8+ | No for Phase 8 schema |
| OD-019 | First language-pair selection | When a Free user chooses the pair. | Free has one fixed pair. | Working assumption: first successful `/v1/words` insert. Not owner-approved. | 10 | Yes for Phase 10 Free pair |
| OD-020 | Question skip policy | Exact algorithm when a candidate cannot form an unambiguous question. | Skip and select another eligible word. Do not permanently block. | Specify skip order in Phase 13. | 13 | Yes for question generation |
| OD-021 | Overlapping grants after partial refunds | A partial refund may leave more than one historically paid grant. | Recalculate entitlements from remaining valid grants. Preserve vocabulary. | Define whether a partial refund shortens, splits, or leaves the current grant, and how overlap is resolved. | 8.4 | Yes for partial-refund entitlement tests |
| OD-022 | Backend clock and provider timestamp disagreement | Provider `occurred_at` may disagree with the injected application `Clock`. | Business logic uses the injected `Clock`. Persist absolute timestamps as `timestamptz`. | Define which clock owns validity boundaries and how much skew is accepted. | 8.4 | Yes for boundary tests |
| OD-023 | Purchase during a scheduled plan transition | A new purchase or Lifetime upgrade may arrive while Monthly↔Yearly is pending. | Monthly↔Yearly applies at the period boundary. Lifetime activation is immediate. | Define whether a new purchase cancels, replaces, or waits for `pending_plan`. | 8.4 | Yes for transition tests |
| OD-024 | Account deletion during an active subscription | Deletion, retention, and provider cancellation interact. | Current FKs cascade user-owned operational rows. Financial history retention is unreviewed. | Decide deletion, anonymization, and provider cancellation before commercial release. Do not auto-cascade financial history without review. | 8.2 / commercial | Yes for account-deletion API; schema can proceed with RESTRICT pending review |
| OD-026 | Duplicate and out-of-order provider events | Providers may redeliver or reorder events. | Process events idempotently. Do not claim exactly-once delivery. | Persist processed event identity; ignore duplicates; define stale-event rejection. | 8.4/8.6 | Yes for event processor |
| OD-027 | Provider transaction identity versus event identity | Phase 8.2 implemented unique `(provider, provider_event_id)` and non-unique `provider_transaction_id`. Phase 8.4.1 added partial unique indexes for successfully applied MOCK charges and refunds. | Event identifiers are required for deduplication. Applied MOCK financial charges and refund operations are unique by `(provider, provider_transaction_id)`. | Future store-specific transaction scopes remain OPEN. | 8.2 / 8.4.1 | No for mock lifecycle; yes for later stores |
| OD-028 | Subscription expiration during an active usage transaction | A charge may start while Premium is valid and finish after expiry. | Membership changes never reset counters. Quota accounting stays atomic. | Resolve entitlement under the account lock at charge time; do not reset usage. | 8.5/8.6 | Yes for concurrency tests |
| OD-029 | Simultaneous subscription purchase requests | Two purchases may race for one account. | One effective paid path per account is the intended product rule; Lifetime cannot stack. | Serialize on the account row; reject the loser with a conflict. | 8.4/8.6 | Yes for purchase concurrency |
| OD-030 | Existing recurring subscription renewal after Lifetime activation | A store may still emit renewal events for a superseded recurring subscription. | Lifetime cannot purchase another subscription while valid. Recurring-to-Lifetime is immediate. | Ignore or record-and-reject renewals that would create a second valid grant. Provider cancellation of the old recurring subscription is a later store concern. | 8.4 | Yes for Lifetime conflict tests |
| OD-031 | Renewal cancellation during grace period | Auto-renew may be cancelled after a failed renewal. | Voluntary non-renewal does not start grace. Grace keeps Premium until it expires. Cancellation keeps access until the paid period expires. | Define whether cancel during grace ends access immediately, at `grace_period_until`, or is rejected. | 8.4 | Yes for grace cancellation tests |
| OD-032 | Subscription and financial history retention | Append-only payment history conflicts with naive account deletion and privacy erasure. | Preserve vocabulary on refund. No commercial launch yet. | Review retention, legal hold, and privacy before commercial release. | commercial | No for local mock Phase 8; yes for launch |
| OD-033 | Mock payment currency and minor units | Phase 8.2 stores `NUMERIC(19,4)` and `VARCHAR(3)`. Java rejects scale above 4. | Use `BigDecimal` / `NUMERIC`. Do not invent approved prices. | Currency-specific minor units remain a provider responsibility. | 8.2 / 8.4 | No for persistence |

## APPROVED

| ID | Topic | Decision |
|---|---|---|
| OD-025 | Lifetime refund after upgrading from a recurring subscription | Restore the directly replaced recurring subscription until its original valid paid expiration, with automatic renewal disabled, when that grant remains otherwise eligible. Do not extend the period, recharge, or restore a separately refunded or revoked grant. |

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
| PR-003 | Daily Challenge unlock versus study eligibility | Challenge unlock counts accessible, non-deleted entries, including learned entries. Recycled and locked-language-pair entries do not count. Learned entries remain excluded from ordinary active study. See [daily-challenge.md](daily-challenge.md). Pending product confirmation. |
| PR-004 | Phase 8 subscription architecture | Persistence schema and package are implemented. Entitlement, mock provider, API, and remaining lifecycle orchestration stay proposed until their phases land. See [../design/subscription/](../design/subscription/README.md). |
