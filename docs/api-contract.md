# API contract

This inventory records the public HTTP contract currently implemented by the backend. It does not add endpoints or change JSON names.

Legacy base path: `/v1`. Versioned device and vocabulary paths use `/v2` where noted.

Common behavior:

- JSON request and response bodies use the field names below.
- Legacy `/v1` error responses keep an empty body. Clients must use the HTTP status.
- Documented `/v2` conflicts may return a JSON body: device limit `{code, selectionToken, devices}` and vocabulary duplicate `{code, wordId, deleted}`.
- Every response includes `X-Trace-Id`. A supplied value is kept when it matches `[A-Za-z0-9._-]{8,64}`; otherwise the server generates a UUID.
- Authenticated endpoints require `Authorization: Bearer <64 lowercase hex characters>`.
- Ownership is enforced from the authenticated account. Another account's word is reported as `404`.
- There is no generic response wrapper.

Synthetic examples only.

## POST /v1/register

- Authentication: none
- Success: none. The route fails closed with `400` and does not issue a device-free session.
- Compatibility: use `POST /v2/register`.

## POST /v2/register

- Authentication: none
- Request fields:
  - `email` required, `@Email`, max 254
  - `password` required, length 8–72, UTF-8 bytes must not exceed 72
  - `zone` required in practice: must be a valid `ZoneId`
  - `installationId` required UUID
  - `displayName` required, 1–80 characters
  - `platform` required: `IOS` or `ANDROID`
- Success: `201` `{ token, deviceId, deviceCredential }`
- Errors: `400` validation, `409` duplicate normalized email
- Idempotency: not idempotent; a second identical registration returns `409`
- Ownership: creates a new account and first device
- Headers: `Content-Type: application/json`, response `X-Trace-Id`

```json
{"email":"demo@example.org","password":"sample-pass-123","zone":"Europe/Istanbul"}
```

```json
{"token":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"}
```

## POST /v1/login

- Authentication: none
- Success: none. The route fails closed with `400` and does not issue a device-free session.
- Compatibility: use `POST /v2/login`.

## POST /v2/login

- Authentication: none
- Request fields: `email`, `password`, `installationId`, optional `deviceCredential`, `displayName`, `platform`
- Success: `200` `{ token, deviceId, deviceCredential }`
- Limit reached: `409` `{ code: "DEVICE_LIMIT_REACHED", selectionToken, devices }`
- Errors: `400` validation, `401` unknown email, wrong password, or missing installation proof
- Idempotency: each success issues a new session on the same device slot
- Ownership: authenticates the matching account

```json
{"email":"demo@example.org","password":"sample-pass-123"}
```

## POST /v1/logout

- Authentication: optional `Authorization` header; invalid or missing token returns `401`
- Request body: none
- Success: `204` empty
- Errors: `401`
- Idempotency: deleting an already removed digest still returns `204` when the header is well-formed
- Ownership: deletes only the presented session digest

## GET /v1/me

- Authentication: required
- Success: `200`

```json
{
  "premium": false,
  "day": "2026-12-29",
  "zone": "Europe/Istanbul",
  "used": {"additions": 1, "reminders": 0}
}
```

- Errors: `401`
- Ownership: returns only the authenticated account's local-day usage
- Current implementation derives `premium` from `EntitlementService`. The JSON field name and boolean type stay unchanged.

## GET /v1/words

- Authentication: required
- Success: `200` array of word objects, newest `updatedAt` first
- Errors: `401`
- Ownership: lists only the caller's words

```json
[
  {
    "id": "11111111-1111-1111-1111-111111111111",
    "content": {
      "word": "Eventually",
      "meanings": ["sonunda", "nihayetinde"],
      "synonyms": ["ultimately"],
      "language": "İngilizce"
    }
  }
]
```

`synonyms: null` means the client omitted synonyms. `synonyms: []` means the client sent an empty list.

## POST /v1/words

- Authentication: required
- Request fields:
  - `word` required, not blank, max 150
  - `meanings` required, 1–40 items, each not blank, max 300
  - `synonyms` optional, max 40 items, each not blank, max 150
  - `language` optional, max 60
- Success: `201` word object
- Errors: `400`, `401`, `429` free daily addition limit
- Idempotency: not idempotent
- Ownership: created under the authenticated account
- Quota: free accounts consume one daily addition; premium accounts are tracked without the free cap

## PUT /v1/words/{id}

- Authentication: required
- Path: word UUID
- Request: same body as `POST /v1/words`
- Success: `200` updated word object
- Errors: `400`, `401`, `404`
- Idempotency: repeating the same body is a full replacement
- Ownership: another account receives `404`
- Quota: editing does not consume or refund the daily addition quota

## DELETE /v1/words/{id}

- Authentication: required
- Success: `204`
- Errors: `401`, `404`
- Ownership: another account receives `404`
- Quota: deletion does not refund the daily addition
- Historical `plan_events.word_id` values remain after deletion

## PUT /v1/plans/{id}

- Authentication: required
- Path: client-generated plan UUID
- Request fields:
  - `start` required Instant
  - `minutes` required, 1–1440
  - `count` required, 1–1440 and `count <= minutes`
- Additional server rules: `start` must be within the grace/horizon window; dictionary must be non-empty
- Success: `200` array of `{ "at": "...", "wordId": "..." }`
- Errors: `400`, `401`, `409` empty dictionary or idempotency conflict, `429` reminder quota
- Idempotency: same account, same plan UUID, and same payload replay the stored events; a different payload returns `409`
- Ownership: uniqueness is per account and client plan id

```json
{"start":"2030-01-01T08:00:00Z","minutes":600,"count":10}
```

```json
[{"at":"2030-01-01T08:12:00Z","wordId":"11111111-1111-1111-1111-111111111111"}]
```

## Device and vocabulary v2

- `POST /v2/login/replace` consumes a selection token and replaces one device.
- `GET/PATCH/DELETE /v1/me/devices` and `POST /v1/me/devices/retain` manage the caller's devices.
- `GET/POST/PUT/DELETE /v2/words`, recycle-bin, restore, and permanent delete use the multilingual model.
- `GET/POST /v2/me/language-pair` reports and retains the Free pair.
- Another account's device or word remains `404`.

## Error statuses

| Status | Typical cause | Body |
|---:|---|---|
| 400 | Validation, malformed JSON, invalid UUID, invalid zone or plan window | empty |
| 401 | Missing or invalid session, failed login | empty |
| 403 | Authenticated request outside `/v1` | empty |
| 404 | Word missing or owned by another account | empty |
| 405 | Unsupported method | empty |
| 409 | Duplicate email, empty dictionary, plan replay mismatch, optimistic lock, device limit, vocabulary duplicate | empty on `/v1`; documented JSON on `/v2` device-limit and duplicate conflicts |
| 429 | Free daily quota | empty |
| 500 | Unexpected persistence or application failure | empty |

## Client compatibility

- `smoke.py` uses these paths, status codes, empty error bodies, token field, word wrapper, plan array, replay, and logout.
- `native/ios/StudyView.swift` and `native/android/StudyScreen.kt` decode the `GET /v1/words` item shape `{id, content:{word, meanings, synonyms, language}}`.
- A future structured error body is not approved. See `docs/future-error-response.md`.
