# Phase 16 — Application restrictions

## Objective

Add optional, user-authorized application restriction tied to Daily Challenge completion, after native feasibility is proven.

## Scope

- Native platform feasibility validation
- Daily Challenge integration
- Application restriction entitlements
- Native enforcement
- Emergency access and user consent

## Out of scope

Permission bypasses, backend-side process killing, identical Android/iOS guarantees, restricting emergency or critical system functions.

## Dependencies

Phase 13 challenge eligibility and completion. Phase 8 Free 1 / Premium 3 app limits. Native prototype (RST-008).

## Expected database impact

Selected applications, consent, daily unlock state. New Flyway files if the backend stores preferences. Enforcement remains on device.

## Expected API impact

Preference sync and challenge unlock state. Backend cannot directly block apps.

## Business invariants

RST-001–RST-008, CHL-009, CHL-011. Restrictions start only after challenge eligibility. Completion unlocks for the rest of the local day. User can disable the feature.

## Unit tests

Entitlement limits, unlock-until-local-midnight, eligibility gate.

## Integration tests

Challenge completion unlock, next-day resume, disable feature.

## Concurrency tests

Multi-device challenge completion versus restriction state.

## Security considerations

Explicit consent, emergency access, store policy compliance, no bypasses.

## Acceptance criteria

- Native prototype documents platform limits.
- Free users can restrict one app; Premium three.
- Inability to generate questions does not permanently block access.
- Emergency functionality remains reachable.

## Outstanding decisions

OD-016 platform feasibility. Android versus iOS behavior differences.
