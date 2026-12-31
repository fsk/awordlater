# ADR-013: Initial public API consolidation under /v1

## Status

Accepted

## Context

AWordLater has not been released. There are no production customers, released mobile clients, or real financial transactions. The repository previously exposed two public contracts:

- A legacy `/v1` authentication and vocabulary API that could create unclassified words.
- A device-aware `/v2` authentication API and a multilingual `/v2` vocabulary API.

Keeping both contracts would preserve a data model the product no longer accepts.

## Decision

The project owner approved OPTION C.

- Every supported application endpoint uses `/v1`.
- The device-aware authentication implementation is the only authentication implementation.
- The multilingual sense-aware vocabulary implementation is the only vocabulary implementation.
- Obsolete `/v1` implementations are removed.
- `/v2` aliases, redirects, and `/v3` are not introduced.
- Unreleased clients do not receive compatibility adapters.
- Infrastructure and management endpoints stay outside `/v1`.
- A future incompatible production contract may introduce a new API version when released clients exist.

## Consequences

- `V22` removes legacy `word_meanings`, `word_synonyms`, `words.language`, and `words.synonyms_specified` only after every remaining word is classified. Unclassified pre-production rows fail the migration with an explicit diagnostic. Languages are not invented.
- Active vocabulary identity is unique on `(owner_id, normalized_word, source_language, target_language)`, including recycled rows.
- A completed Free language pair stays locked until a later Premium membership lifecycle reopens selection.
- An existing installation without an active session must pass the current device-capacity check.
- Recycle restoration independently enforces the 30-day retention window.
- Renewal recovery does not issue a second charge unless the provider contract explicitly supports idempotent replay of the same payment attempt.
- Sense updates may preserve existing sense identifiers. Lexical relations and examples remain replaceable value objects.
