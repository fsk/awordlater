# API proposal

Status: PROPOSED. Current contract remains [../../api-contract.md](../../api-contract.md). Do not change paths, JSON names, status codes, empty error bodies, or `X-Trace-Id` without an explicit contract change.

## Preserved contract

- `POST /v1/register`, `POST /v1/login`, `POST /v1/logout`
- `GET /v1/me` continues to return `premium`, `day`, `zone`, `used`
- Word and plan contracts
- Empty error bodies
- Bearer authentication

After Phase 8, `premium` is derived from `EntitlementService`. The JSON name and type stay boolean.

## Candidate endpoints

| Endpoint | Needed? | Reason |
|---|---|---|
| `GET /v1/subscriptions/current` | Yes, PROPOSED | Clients need product, renewal preference, and period end. `/v1/me.premium` is not enough for subscription management. |
| `POST /v1/subscriptions/cancel` | Yes, PROPOSED | User-requested auto-renew disable |
| `POST /v1/subscriptions/resume` | Yes, PROPOSED | Cancellation reversal where supported |
| `POST /v1/subscriptions/change-plan` | Yes, PROPOSED | Monthly↔Yearly schedule |
| Public mock purchase URL | No | Would be a privilege-escalation path |
| User-submitted “I am Premium” | No | Never trust client payment state |

Do not expose endpoints solely because they were listed in a planning prompt. The four management endpoints above are justified by approved cancel, resume, and plan-change behavior.

## Examples

`GET /v1/subscriptions/current`

```json
{
  "tier": "PREMIUM",
  "plan": "MONTHLY",
  "status": "ACTIVE",
  "autoRenewEnabled": true,
  "expiresAt": "2027-01-30T00:00:00Z",
  "pendingPlan": null,
  "pendingPlanEffectiveAt": null
}
```

Free account:

```json
{
  "tier": "FREE",
  "plan": null,
  "status": null,
  "autoRenewEnabled": false,
  "expiresAt": null,
  "pendingPlan": null,
  "pendingPlanEffectiveAt": null
}
```

`POST /v1/subscriptions/cancel` success: `204` empty.

`POST /v1/subscriptions/change-plan`

```json
{"plan":"YEARLY"}
```

Success: `204` empty. The change remains pending until the period boundary.

## Errors

Reuse existing codes where they fit:

| Case | Code | HTTP |
|---|---|---|
| Unauthenticated | `UNAUTHORIZED` | 401 |
| Invalid plan value | `VALIDATION_ERROR` | 400 |
| Lifetime purchase or change conflict | `CONFLICT` | 409 |
| No current subscription to cancel | `CONFLICT` | 409 |

PROPOSED new codes, only if implementation review finds reuse too ambiguous:

- `SUBSCRIPTION_CONFLICT` → 409
- `SUBSCRIPTION_NOT_FOUND` → 404

Empty bodies remain. Do not introduce a JSON error envelope in Phase 8.

## Mock simulation

No production route. Test code calls the mock provider directly. A local-only simulation, if added, must be profile-gated and absent from default and production configurations.
