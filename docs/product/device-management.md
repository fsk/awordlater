# Device management

Status: APPROVED target. Not implemented.

## Current implementation

IMPLEMENTED: sessions store a SHA-256 token digest, owner, and expiry. Login issues a new session. Logout deletes the presented digest. There is no device identity, device limit, or My Devices screen. Multiple concurrent sessions are currently allowed.

## Limits

APPROVED:

- Free: 1 active device.
- Premium: 3 active devices, regardless of subscription duration.
- Repeated login from the same registered device must not consume another device slot.

## Limit reached

APPROVED:

- Do not automatically remove an existing device.
- Allow the authenticated user to choose an existing device to remove.
- Revoke the selected device's server-side sessions.
- Then allow registration of the new device.

## My Devices

APPROVED capabilities:

- Device identification
- Device display name
- Platform
- Last activity
- Remote session revocation
- Notification preferences

Do not assume hardware identifiers are trustworthy. Separate device identity from authentication credentials.

## Notifications and quota

APPROVED:

- All notification-enabled active devices should receive the same scheduled vocabulary question.
- A logical question must not consume usage quota multiple times because of multiple delivery targets.

## Premium expiry

APPROVED:

- Allow the user to select one device to retain.
- Revoke other device sessions after selection.
- Preserve all vocabulary and learning history.

OPEN (OD-006): behavior before device selection is completed, including whether extra devices remain usable, whether new logins are blocked, and how notifications are delivered.

## Offline limitation

APPROVED limitation: an offline device cannot immediately receive a server-side revocation. See [offline-learning.md](offline-learning.md).
