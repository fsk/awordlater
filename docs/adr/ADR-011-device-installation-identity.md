# ADR-011: Device installation identity and limits

- Status: PROPOSED
- Date: 2026-12-31

## Context

Phase 9 requires Free 1 / Premium 3 active devices without trusting hardware identifiers.

## Decision

Identify an installation with a client UUID and a server-issued credential. Store only the credential digest. Bind sessions to devices. Count an active slot only when a non-revoked device has an unexpired session. Do not auto-evict devices at the limit.

## Consequences

`/v1` login cannot issue unbound sessions. OD-006 downgrade selection is a working assumption until owner approval.
