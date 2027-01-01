# ADR-015: Independent semantic validation

- Status: APPROVED
- Date: 2026-12-31

## Context

Raw generator output must not be published.

## Decision

Every new generation passes deterministic structural validation and a separate `AiDictionaryValidator`. At most one correction cycle is allowed. Mock validation proves orchestration only, not linguistic accuracy.

## Consequences

- Rejected or invalid content is not cached or charged as a successful generation.
