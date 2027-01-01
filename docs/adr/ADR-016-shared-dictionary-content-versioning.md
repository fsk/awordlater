# ADR-016: Shared dictionary content versioning

- Status: APPROVED
- Date: 2026-12-31

## Context

Shared vocabulary must remain reusable until an explicit quality decision.

## Decision

Published revisions are immutable. A correction creates a new version. Personal vocabulary is independent of later shared revisions. Invalidated content is not served.

## Consequences

- Cache expiration is not dictionary expiration.
- Cross-instance freshness uses the monotonically increasing `content_revision` token. Equal timestamps cannot hide a newer revision.
- Cache hits still execute one bounded revision lookup. A cache hit is not database-free.
