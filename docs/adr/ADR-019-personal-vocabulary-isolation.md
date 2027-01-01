# ADR-019: Personal vocabulary isolation

- Status: APPROVED
- Date: 2026-12-31

## Context

AI completion returns an editable suggestion.

## Decision

Successful generation never creates a personal word. Users save through `POST /v1/words`. Personal edits and deletes do not change shared dictionary content. Shared revisions do not rewrite saved personal copies.

## Consequences

- Optional `sourceDictionaryVersionId` is provenance only and is set null if the shared version disappears.
