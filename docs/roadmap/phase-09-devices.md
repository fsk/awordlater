# Phase 9 — Device and session management

## Objective

Bind sessions to registered devices and enforce Free 1 / Premium 3 active devices.

## Scope

- Device registration
- Device identity
- Concurrent device limits
- Device removal
- Session revocation
- Premium downgrade handling

## Out of scope

Notification fan-out implementation (Phase 14), offline revocation protocol (Phase 15), multilingual vocabulary.

## Dependencies

Phase 8 entitlements for the Premium device limit.

## Expected database impact

Proposed `devices` table and session-to-device association via new Flyway files. Existing `sessions` evolve; applied migrations stay unchanged.

## Expected API impact

My Devices endpoints. Login may need a device registration payload. Current login contract remains until an approved change.

## Business invariants

DEV-001–DEV-006, DEV-009, DEV-010. Same device re-login does not consume another slot. Limit reached does not auto-remove a device.

## Unit tests

Limit calculation, same-device recognition, downgrade retain-one rule.

## Integration tests

Register, list, revoke, re-login, Premium 3-device cap, Free 1-device cap.

## Concurrency tests

Two logins racing for the last slot; revoke versus login.

## Security considerations

Do not trust hardware IDs. Separate device identity from credentials. Revoke server sessions. Document offline revocation delay.

## Acceptance criteria

- Free cannot keep two active devices.
- Premium can keep three.
- User chooses which device to remove.
- Vocabulary is preserved on downgrade.

## Status

IMPLEMENTED. V20 binds sessions to devices. `/v2/register` and `/v2/login` issue device-bound sessions. `/v1/register` and `/v1/login` fail closed.

## Outstanding decisions

OD-006 remains a working assumption: over-limit accounts must retain one device before ordinary access resumes. Hardware identifiers are not used.
