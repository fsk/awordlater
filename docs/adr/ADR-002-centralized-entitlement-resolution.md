# ADR-002: Centralized entitlement resolution

- Status: APPROVED
- Date: 2026-12-30

## Context

Premium is currently `accounts.premium`. The target product has two tiers, three paid products, boolean features, and numeric limits.

## Decision

Resolve paid rights through a centralized entitlement service. Subscriptions are the business source of truth. Model numeric limits separately from boolean features. Do not add a `subscription_plan_features` table. Avoid unnecessary persisted entitlement duplication.

Preserve existing Premium accounts and the public `premium` response field during migration. Do not modify `accounts.premium` in Phase 7.1.

## Consequences

- Feature checks must not scatter new boolean reads of `accounts.premium` after Phase 8.
- Compatibility work is required for `/v1/me`.
- Physical schema remains OPEN until Phase 8 review.
