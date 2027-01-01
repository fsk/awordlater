# ADR-017: PostgreSQL generation coordination

- Status: APPROVED
- Date: 2026-12-31

## Context

Many Premium users may request the same missing dictionary key at once, including across application instances.

## Decision

PostgreSQL uniqueness, a short lease, attempt UUID, and fencing token elect one generation owner. Provider calls run outside database transactions. Local locks are not the authority.

## Consequences

- Exactly-once external provider invocation is not claimed after arbitrary crashes.
