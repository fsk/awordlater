# Offline learning

Status: APPROVED target. Not implemented.

## Availability

APPROVED:

- Offline learning is Premium-only.
- Maximum offline authorization periods: MONTHLY 7 days, YEARLY 30 days, LIFETIME 90 days.
- Offline authorization must not exceed the current entitlement validity boundary.

## Conceptual design

APPROVED concepts, not a finalized protocol:

- Backend-issued signed offline authorization
- Backend-prepared study packages
- Local storage on the mobile device
- Local scheduling when offline
- Local recording of answers
- Synchronization after connectivity returns
- Backend reconciliation of learning history
- Authorization refresh when online

The backend remains the source of truth for online business rules.

Do not finalize cryptographic implementation details in this documentation phase. Do not invent an offline synchronization protocol without documenting its assumptions (OD-015).

## Unavoidable limitations

- Delayed subscription revocation
- Delayed remote device removal
- Device clock manipulation
- Duplicate answer synchronization
- Conflicts between devices
- Online push and offline notification duplication
- Expired offline authorization
- Unsynchronized learning records

Previously recorded offline answers must not be silently discarded when Premium expires.

Offline evaluation of multiple-choice answers is a trusted-boundary design concern for Phase 15. Online question responses must not expose the correct answer before submission; see [flashcards-and-learning.md](flashcards-and-learning.md).
