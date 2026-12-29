# ADR-005: Shared AI dictionary and caching

- Status: APPROVED for shared dictionary and mock provider; PROPOSED for Caffeine; DEFERRED for Redis
- Date: 2026-12-30

## Context

AI-assisted completion should reuse general vocabulary across users and must not leak personal data. Paid AI providers are not selected.

## Decision

Store validated general AI vocabulary in a shared PostgreSQL dictionary keyed by normalized word and language pair. Use a mock AI provider first. Call the provider outside long-lived database transactions. Coordinate concurrent generation of the same missing key.

Caffeine is the proposed local cache. Redis is deferred until measured need. Exactly-once external provider execution is not promised.

## Consequences

- Cache and dictionary hits do not consume the 50/day AI quota.
- User edits stay in personal vocabulary.
- Multi-instance coordination is required.
