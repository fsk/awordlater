# ADR-007: Offline entitlement architecture

- Status: APPROVED
- Date: 2026-12-30

## Context

Offline learning is Premium-only. Devices may be disconnected when subscriptions expire or other devices are revoked.

## Decision

Issue backend-signed offline authorization and backend-prepared study packages. Maximum offline windows are Monthly 7 days, Yearly 30 days, Lifetime 90 days, and must not exceed current entitlement validity. Refresh authorization when online. The backend remains the source of truth for online rules.

Cryptographic details and the synchronization protocol are OPEN and are not decided by this ADR. Previously recorded offline answers must not be silently discarded when Premium expires.

## Consequences

- Delayed revocation and delayed device removal are accepted limitations.
- Offline multiple-choice evaluation needs a trusted-boundary design in Phase 15.
- Free users do not receive offline learning.
