# Phase 15 — Offline learning

## Objective

Allow Premium users to study offline within product-specific authorization windows and reconcile answers later.

## Scope

- Offline authorization
- Study packages
- Synchronization
- Conflict resolution
- Membership expiration handling

## Out of scope

Finalizing cryptography in this documentation phase; inventing a protocol without documented assumptions; Free offline study.

## Dependencies

Phase 8 entitlement validity and 7/30/90-day windows. Phase 9 devices. Phase 12/13 learning and answers.

## Expected database impact

Offline authorization records, sync batches, conflict logs. New Flyway files.

## Expected API impact

Authorization issue/refresh, package download, answer upload. Online question secrecy rules still apply when online.

## Business invariants

OFF-001–OFF-005, DEV-010. Authorization cannot exceed entitlement validity. Previously recorded offline answers are not silently discarded on expiry.

## Unit tests

Window calculation against Monthly/Yearly/Lifetime and remaining entitlement.

## Integration tests

Download, offline answer upload, duplicate sync, expiry during unsynced work.

## Concurrency tests

Two devices uploading overlapping answers; online and offline duplicate logical questions.

## Security considerations

Signed authorization, clock manipulation, delayed revocation, trusted-boundary evaluation offline.

## Acceptance criteria

- Free users cannot obtain offline authorization.
- Monthly/Yearly/Lifetime windows are 7/30/90 days and clipped to entitlement end.
- Sync preserves learning history.

## Outstanding decisions

OD-015 cryptography and protocol assumptions.
