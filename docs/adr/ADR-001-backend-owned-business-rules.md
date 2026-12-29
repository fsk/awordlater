# ADR-001: Backend-owned business rules

- Status: APPROVED
- Date: 2026-12-30

## Context

AwordLater will have native Android and iOS clients, online and later offline use, quotas, entitlements, and answer evaluation. Clients can be modified or offline.

## Decision

The backend owns business rules wherever technically practical: entitlements, quotas, vocabulary constraints, schedule generation, question evaluation, and online learning accounting.

Native clients own presentation, Text-to-Speech, local storage, and platform APIs such as application restriction. Offline evaluation is a separate trusted-boundary design for Phase 15.

## Consequences

- Clients must not be the authority for Premium rights, quota, or online correct answers.
- Offline limitations such as delayed revocation are accepted and documented.
- Current client-created plans are an IMPLEMENTED exception that Phase 14 must reconcile.
