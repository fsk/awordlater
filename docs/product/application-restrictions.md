# Application restrictions

Status: APPROVED product intent. Implementation feasibility requires a native mobile prototype (OD-016). Not implemented.

## Intent

Application restriction is an optional user-authorized accountability feature.

- Free: up to 1 selected application.
- Premium: up to 3 selected applications.
- The product may suggest frequently used applications where platform permissions and APIs permit.
- Restrictions require explicit user authorization.
- The user must retain a way to disable the feature and access emergency functionality.

## Business behavior

APPROVED:

- Restrictions are associated with the Daily Challenge.
- Restrictions begin only when challenge eligibility is satisfied.
- Completing the daily correct-answer target unlocks selected apps.
- Applications remain unlocked for the rest of the local day.
- Restrictions may resume on the next eligible local day.

Never restrict essential communication, emergency access, or critical system functionality.

Do not assume that the backend can directly block mobile applications.

Application access must not become permanently blocked because the product cannot generate enough valid questions. See [daily-challenge.md](daily-challenge.md).

Challenge unlock eligibility, active study eligibility, question eligibility, and restriction eligibility are distinct. The proposed unlock rule that learned words still count toward the 20-entry threshold is PR-003 and is not yet approved.

## Platform investigation

Required before implementation:

- Apple Screen Time API
- Family Controls
- Managed Settings
- Device Activity
- Android usage statistics
- Android application restriction feasibility
- App Store approval requirements
- Google Play policy compliance

Do not implement permission bypasses. Do not promise identical behavior across Android and iOS.
