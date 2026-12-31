# ADR-010: Stable renewal operation identity

- Status: PROPOSED
- Date: 2026-12-31

## Context

`renew(ownerId)` previously derived the billing period from mutable subscription expiration. A delayed retry could purchase the next period.

## Decision

Persist an immutable renewal command with owner, command identity, expected period, and plan. Payment-attempt identity remains distinct. Replay uses the captured command. Provider calls stay outside the database transaction.

## Consequences

The same logical command stays idempotent after commit. This does not claim exactly-once external payment without provider support.
