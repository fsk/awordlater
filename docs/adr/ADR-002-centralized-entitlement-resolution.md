# ADR-002: Centralized entitlement resolution

- Status: APPROVED
- Date: 2026-12-30
- Updated: 2026-12-30 (Phase 7.2)

## Context

Phase 7 stored Premium in `accounts.premium`. Phase 8.5 removed that column. The product has two tiers, three paid products, boolean features, and numeric limits.

## Decision

Resolve paid rights through a centralized entitlement service. Subscriptions are the business source of truth. `EntitlementService` is the single application-level decision point. Model numeric limits separately from boolean features. Do not add a `subscription_plan_features` table. Avoid unnecessary persisted entitlement duplication.

Do not authorize with a fallback such as `account.premium() || subscription.isActive()`. Preserve the public `premium` response field. Derive that field from effective entitlement.

The Phase 7.1 instruction to preserve existing Premium accounts during migration is SUPERSEDED by [ADR-008](ADR-008-clean-premium-transition.md). `accounts.premium` is no longer an authorization source.

## Consequences

- Feature checks must not scatter new boolean reads of `accounts.premium`.
- Session principals must not become a long-lived Premium cache.
- `/v1/me.premium` remains a derived public field.
- Physical schema remains a Phase 8.1 proposal under OD-010 until implementation review.
