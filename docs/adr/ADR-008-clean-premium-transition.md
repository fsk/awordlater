# ADR-008: Clean transition from `accounts.premium`

- Status: APPROVED
- Date: 2026-12-30

## Context

Phase 7.1 assumed existing Premium accounts had to keep Premium access through backfill and a compatibility period. The application has not been released. There are no real customers, paid subscriptions, or payment infrastructure.

## Decision

Use a clean transition from `accounts.premium` to subscriptions and centralized entitlements.

- Do not migrate existing Premium test accounts.
- Do not create synthetic Lifetime subscriptions.
- Do not introduce a LEGACY payment provider.
- Do not backfill historical Premium.
- Do not dual-write or dual-read `accounts.premium` as an authorization source.
- Do not add feature flags solely for legacy migration.
- Remove `accounts.premium` in a future Flyway migration after Java mappings, queries, projections, fixtures, and API derivation have moved in the same compatible step. Phase 8.5 implemented that drop in `V18__drop_accounts_premium.sql`.
- Existing test accounts may lose Premium.
- Preserve unrelated account and vocabulary data.
- Preserve `GET /v1/me.premium`.
- Keep Flyway V1–V9 immutable.

MEM-008 is SUPERSEDED. MEM-006 and MEM-009 record the current approved direction.

## Consequences

- Local and benchmark fixtures must create subscription rows, or accept Free access, during Phase 8 implementation.
- Intermediate commits must remain buildable. Drop the column only after code no longer maps it.
- Historical Phase 7.1 documents keep the superseded requirement visible as history.
