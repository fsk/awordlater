# ADR-020: AI content quality reporting

- Status: APPROVED
- Date: 2026-12-31

## Context

Users need a lightweight way to report published dictionary defects.

## Decision

Authenticated Premium users may report an exact published version. Duplicate reports for the same reporter, version, and category are ignored. A single report does not invalidate or regenerate content. No public moderation API is provided.

## Consequences

- Internal review remains an application-service concern for a later authorized workflow.
