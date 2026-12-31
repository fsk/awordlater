# ADR-012: Versioned multilingual vocabulary API

- Status: PROPOSED
- Date: 2026-12-31

## Context

Legacy `/v1/words` cannot represent source/target pairs, senses, or recycle semantics without silently reinterpreting free-text `language`.

## Decision

Add `/v2/words` for classified multilingual writes. Keep historical languages null. Do not default rows to English and Turkish. Keep `synonyms_specified` for the legacy contract.

## Consequences

OD-001, OD-004, and OD-019 are working assumptions documented in product files. They are not marked owner-approved.
