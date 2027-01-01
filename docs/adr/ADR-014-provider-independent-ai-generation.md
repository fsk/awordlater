# ADR-014: Provider-independent AI generation

- Status: APPROVED
- Date: 2026-12-31

## Context

Phase 11 needs AI-assisted vocabulary completion without selecting a paid provider.

## Decision

Application services depend on `AiDictionaryGenerator`. The first implementation is a deterministic mock restricted to exclusive `local` and `test` profiles. Production without a real provider uses an unavailable generator and fails closed.

## Consequences

- No real AI SDK is introduced.
- Generator and validator providers can be selected independently later.
