# Device management

Status: APPROVED target. Phase 9 implementation is in place.

## Current implementation

IMPLEMENTED:

- Installation identity is a client-generated UUID plus a separately issued device credential.
- The server stores only a SHA-256 digest of the credential.
- Sessions bind to `devices.id`. Unbound sessions cannot authenticate.
- Free accounts may have one active device. Premium accounts may have three.
- An active slot is a non-revoked device with at least one unexpired session.
- Repeated login from the same installation with an active session reuses the slot. An installation without an active session must pass the current capacity check.
- Hitting the limit returns `409 DEVICE_LIMIT_REACHED` with a short-lived selection token and a minimal device list. Existing devices are not auto-removed.
- `POST /v1/login/replace` consumes the selection token, revokes the chosen device, and registers or reactivates the pending installation.
- `GET/PATCH/DELETE /v1/me/devices` lists, renames, toggles notifications, and revokes a device.
- Premium downgrade with more active devices than the Free limit blocks ordinary application access until `POST /v1/me/devices/retain`.
- `POST /v1/register` and `POST /v1/login` require device information and issue device-bound sessions.

Working assumption for OD-006: extra devices remain stored, ordinary vocabulary and plan operations return `DEVICE_SELECTION_REQUIRED`, and the user chooses the retained device. Authentication, `/v1/me`, device listing, retain, language-pair selection, recycle-bin listing, logout, and membership recovery remain available.

## Identity and storage

Do not treat IMEI, Android ID, advertising ID, MAC address, display name, User-Agent, or IP address as device identity. An installation UUID alone is not proof of possession.

Future mobile clients should store the installation UUID and device credential in iOS Keychain or Android Keystore-backed storage. This repository does not implement those clients.

An installation identity is not a guaranteed physical hardware identity. Reinstall or credential loss creates a new registration and consumes a slot if capacity remains. The previous installation cannot be reused without the credential.

## Limits

APPROVED:

- Free: 1 active device.
- Premium: 3 active devices, regardless of subscription duration.
- Repeated login from the same registered device must not consume another device slot.

Limits come from `MembershipSnapshot`. Application services do not hardcode 1 and 3.

## Notifications and quota

Per-device `notifications_enabled` is stored. FCM, APNs, scheduling, and fan-out are not implemented.

Future requirement: all eligible notification-enabled devices receive the same logical scheduled question. One logical question consumes quota only once.
