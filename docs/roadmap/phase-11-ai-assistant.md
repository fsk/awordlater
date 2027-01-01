# Phase 11 — AI assistant

## Objective

Add Premium AI-assisted vocabulary completion with a shared dictionary, mock provider, and daily quota.

## Scope

- AI provider abstraction
- Mock AI provider
- Shared dictionary
- Caffeine caching if still accepted
- Daily AI quota
- Concurrent generation coordination
- Response validation

## Out of scope

Paid AI provider selection, AI for challenges or scheduling, automatic save without user confirmation.

## Implementation status

IMPLEMENTED with deterministic mock providers. Real provider integration is not started.

## Dependencies

Phase 8 Premium entitlement. Phase 10 source/target language model and normalization.

## Expected database impact

Shared dictionary tables, AI usage or reservation records. New Flyway files. Shared tables must not store account-owned vocabulary as dictionary content.

## Expected API impact

Completion request/response that returns editable content. Does not create a personal word until the user saves through vocabulary APIs.

## Business invariants

AI-001–AI-011. 50 successful new generations per local day. Cache and dictionary hits skip quota. Failures skip quota. Independent of addition quota.

## Unit tests

Validation, quota reservation finalize/release, cache hit accounting.

## Integration tests

Premium gate, shared reuse across users, different language pair miss, mock provider failure.

## Concurrency tests

Two users requesting the same missing key; quota reservation races; multi-instance coordination.

## Security considerations

Premium check before generation. No personal data in the shared dictionary. Mock provider in permitted environments. Timeouts.

## Acceptance criteria

- Free users cannot generate.
- Second user reuses shared content without quota.
- User can edit before save.
- Invalid provider output is not cached.

## Outstanding decisions

OD-001 normalization. Caffeine confirmation (PR-001). Paid provider remains DEFERRED.
