# Phase 8.2 subscription persistence review resolution

Reviewed architecture commit: `edaf5d17efdd6522671c362ba6360e6dd0ed711d`.

This record covers R-07 through R-17. Persistence guarantees can be RESOLVED while business orchestration remains DEFERRED.

| Finding | Status | Persistence result | Remaining service work |
|---|---|---|---|
| R-07 Expired ACTIVE conflicts | PARTIALLY_RESOLVED | Occupying index still includes persisted ACTIVE. Entity `expire` plus flush releases the slot. Rollback restores the original ACTIVE row. | Purchase orchestration must lock, evaluate time, expire, flush, then insert. Entitlement must ignore stale ACTIVE. |
| R-08 Lifetime replacement | PARTIALLY_RESOLVED | SUPERSEDED status, preserved billing timestamps, auto-renew disabled, pending plan cleared, flush-before-insert, rollback on failed Lifetime insert. No `superseded_at`. | Lifetime refund restoration policy remains OPEN (OD-025). Full purchase service is Phase 8.4. |
| R-09 Monetary precision | RESOLVED | `NUMERIC(19,4)`, `VARCHAR(3)`, Java scale rejection, pair/null/zero rules. JDBC proves PostgreSQL rounds excess scale. | Currency minor units remain a provider responsibility. |
| R-10 Cross-account history ownership | RESOLVED | Composite FK `(owner_id, subscription_id, provider)` to `subscriptions(owner_id, id, provider)`. | None for ownership integrity. |
| R-11 Grace period timing | PARTIALLY_RESOLVED | Exclusive grace window, no extension, Lifetime blocked, voluntary cancel blocked. 72 hours is entity/docs policy, not a CHECK. | Provider mapping and Clock-based orchestration remain Phase 8.4. OD-012 stays OPEN for later providers. |
| R-12 Append-only history | PARTIALLY_RESOLVED | `@Immutable`, no setters, insert-oriented repository, no delete API. | Database triggers/roles not added. JDBC can still UPDATE/DELETE. |
| R-13 Transaction ordering | PARTIALLY_RESOLVED | Docs now use one order. Persistence tests prove atomic subscription + history rollback. | Full purchase service flow is Phase 8.4. |
| R-14 Provider event fingerprint | PARTIALLY_RESOLVED | Column, format check, canonical SHA-256 helper, duplicate/conflict detectability. | Binding to verified provider events and conflict handling are Phase 8.4. |
| R-15 One provider event, one history entry | RESOLVED | `GRACE_STARTED` removed. Unique `(provider, provider_event_id)`. INTERNAL origin for future non-provider rows. | Service must persist one row per verified event. |
| R-16 PENDING occupying conflicts | RESOLVED | Occupying index is ACTIVE and GRACE_PERIOD only. PENDING may coexist with ACTIVE. | Abandoned PENDING and charge idempotency remain Phase 8.4. |
| R-17 Grace database integrity | RESOLVED | GRACE_PERIOD requires recurring plan, expiry, deadline, and deadline after expiry. NULL deadline is rejected. Historical grace on terminal rows remains possible. | None for the CHECK itself. |

## Decisions

- Occupying uniqueness excludes PENDING.
- SUPERSEDED is the Lifetime replacement terminal status.
- `superseded_at` is not stored.
- History immutability is ORM-level in this phase.
- Composite ownership includes provider.
- Fingerprint generation helper exists; provider adapter binding does not.
- `accounts.premium` remains. No backfill. No LEGACY provider.

## Verification

`./mvnw -B -ntp clean verify` succeeded: Surefire 179, Failsafe 117, merged JaCoCo line 839/874 (96.0%), branch 407/481 (84.6%), Checkstyle 0, SpotBugs 0. PIT: 325 mutations, 313 killed (96%), 0 without coverage. `SubscriptionConcurrencyIT` passed five additional repeats. Isolated `smoke.py` passed on port 18080 against disposable PostgreSQL on 55432.
