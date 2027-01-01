# ADR-018: AI quota reservation

- Status: APPROVED
- Date: 2026-12-31

## Context

Successful new generations consume one Premium daily AI unit. Concurrent requests must not exceed the configured limit.

## Decision

Reserve quota under the account lock before provider invocation. Finalize consumption in the same local transaction as dictionary publication. Attribute consumption to the reservation usage date. Cache and database hits do not reserve quota.

## Consequences

- Membership changes do not reset AI counters.
- Failed generation releases the reservation.
