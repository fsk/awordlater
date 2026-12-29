# ADR-004: Multilingual vocabulary modeling

- Status: APPROVED
- Date: 2026-12-30

## Context

The current word model has an optional free-text `language` and word-level synonyms. The product must support arbitrary language pairs without decks or multiple dictionaries.

## Decision

Keep one personal vocabulary per user. Model entries with source language and target language using standardized identifiers, including BCP 47 tags. Do not hardcode English or Turkish field names. Associate synonyms and antonyms with the relevant sense where necessary.

Free users have one fixed language pair. Premium users may have unlimited pairs. Duplicate entries are prohibited per owner and language pair. Database constraints remain the final concurrent protection.

The normalization algorithm is OPEN (OD-001) and is not decided by this ADR.

## Consequences

- Current `language` API compatibility must be planned in Phase 10.
- Mixed Premium study and same-pair distractors follow from this model.
- Recycle bin and learned state attach to the same personal entries.
