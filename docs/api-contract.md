# API contract

This inventory records the public HTTP contract currently implemented by the backend. Supported application endpoints use `/v1`. `/v2` is not exposed.

Common behavior:

- JSON request and response bodies use the field names below.
- Most error responses keep an empty body. Clients must use the HTTP status.
- Documented conflicts may return a JSON body: device limit `{code, selectionToken, devices}` and vocabulary duplicate `{code, wordId, deleted}`.
- Every response includes `X-Trace-Id`. A supplied value is kept when it matches `[A-Za-z0-9._-]{8,64}`; otherwise the server generates a UUID.
- Authenticated endpoints require `Authorization: Bearer <64 lowercase hex characters>`.
- Ownership is enforced from the authenticated account. Another account's word or device is reported as `404`.
- There is no generic response wrapper.

Synthetic examples only.

## POST /v1/register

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
- A device-free registration is rejected.

```json
{
  "email": "demo@example.org",
  "password": "sample-pass-123",
  "zone": "Europe/Istanbul",
  "installationId": "11111111-1111-1111-1111-111111111111",
  "displayName": "Demo phone",
  "platform": "IOS"
}
```

```json
{
  "token": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
  "deviceId": "22222222-2222-2222-2222-222222222222",
  "deviceCredential": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
}
```

## POST /v1/login

- Authentication: none
- Request fields: `email`, `password`, `installationId`, optional `deviceCredential`, `displayName`, `platform`
- Success: `200` `{ token, deviceId, deviceCredential }`
- Limit reached: `409` `{ code: "DEVICE_LIMIT_REACHED", selectionToken, devices }`
- Errors: `400` validation, `401` unknown email, wrong password, missing installation proof, or revoked installation credentials
- An existing installation with an active session reuses its slot. An existing installation without an active session must pass the current device-capacity check.

## POST /v1/login/replace

- Authentication: none; requires a usable selection token
- Request: `{ selectionToken, deviceId }`
- Success: `200` `{ token, deviceId, deviceCredential }`
- Errors: `401` expired or consumed token, `404` unknown device, `409` capacity still exceeded
- The evaluation instant is captured after the account lock.

## POST /v1/logout

- Authentication: optional `Authorization` header; invalid or missing token returns `401`
- Success: `204` empty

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

## Device management

- `GET /v1/me/devices`
- `PATCH /v1/me/devices/{deviceId}`
- `DELETE /v1/me/devices/{deviceId}`
- `POST /v1/me/devices/retain`

These routes remain available during device-selection recovery.

## GET /v1/words

- Authentication: required
- Query: optional `limit` 1–100 and `offset` multiple of `limit`
- Success: `200` `{ items, limit, offset }`
- Free accounts see only the retained language pair. Locked pairs are omitted.

```json
{
  "items": [
    {
      "id": "11111111-1111-1111-1111-111111111111",
      "word": "abandon",
      "sourceLanguage": "en",
      "targetLanguage": "tr",
      "meanings": [
        {
          "id": "33333333-3333-3333-3333-333333333333",
          "meaning": "terk etmek",
          "sourceSynonyms": ["leave"],
          "targetSynonyms": ["bırakmak"],
          "sourceAntonyms": [],
          "targetAntonyms": [],
          "examples": [{"sentence": "They abandoned it.", "translation": "Onu terk ettiler."}]
        }
      ],
      "deletedAt": null
    }
  ],
  "limit": 50,
  "offset": 0
}
```

## POST /v1/words

- Authentication: required
- Request fields:
  - `word` required, not blank, max 150
  - `sourceLanguage` and `targetLanguage` required BCP 47 tags
  - `meanings` required, 1–40 items
- Success: `201`
- Duplicate: `409` `{ code, wordId, deleted }`
- Errors: `400`, `401`, `409` pair or duplicate conflict, `429` free daily addition limit
- Creation does not accept client-assigned sense identifiers.

## PUT /v1/words/{id}

- Authentication: required
- Request: same identity fields as create. Each meaning may include an optional existing `id`.
- Success: `200`
- Existing sense identifiers are preserved when supplied. Omitted existing senses are removed. New senses receive new UUIDs.
- Lexical relations and examples are replaceable value objects.

## DELETE /v1/words/{id}

- Moves an accessible active word to the recycle bin.
- Success: `204`
- Quota is not refunded.

## Recycle bin

- `GET /v1/words/recycle-bin` lists unexpired recycled words the caller may access.
- `POST /v1/words/{id}/restore` restores only while `now < deletedAt + 30 days`.
- `DELETE /v1/words/{id}/permanent` physically deletes a recycled word the caller may access. Locked recycled words stay preserved.
- Expired recycled rows are omitted from listing and cannot be restored. A later legitimate insert may reuse the identity after the expired row is removed.

## Language pair

- `GET /v1/me/language-pair`
- `POST /v1/me/language-pair` with `{ sourceLanguage, targetLanguage }`
- The first successful Free insertion selects the pair. The completed selection cannot be changed while the account remains Free.
- After a Premium-to-Free transition with multiple pairs, one retention selection is allowed. Repeating the same selection is idempotent. A different later selection is rejected until another Premium lifecycle reopens selection.

## PUT /v1/plans/{id}

- Authentication: required
- Request fields: `start`, `minutes`, `count`
- Success: `200` array of `{ "at": "...", "wordId": "..." }`
- Plan selection never includes inaccessible words.

## Restricted recovery allowlist

When the account exceeds its active-device limit, only these routes remain available:

- `GET /v1/me`
- `POST /v1/logout`
- `GET /v1/me/devices`
- `PATCH /v1/me/devices/{deviceId}`
- `DELETE /v1/me/devices/{deviceId}`
- `POST /v1/me/devices/retain`
- `GET /v1/me/language-pair`
- `POST /v1/me/language-pair`
- `GET /v1/words/recycle-bin`

## POST /v1/ai/dictionary/complete

- Authentication: required session and device access
- Membership: effective Premium
- Request: `{ word, sourceLanguage, targetLanguage, confirmSpelling?, confirmedWord? }`
- Success: `200` completed suggestion or spelling suggestion. Does not create a personal word.
- Cache and PostgreSQL hits do not consume AI quota. A Premium account that already used 50 generations may still read approved shared content.
- Errors: `401`, `403` Free membership, `409` generation in progress, `422` rejected content, `429` daily AI quota, `503` provider unavailable

## POST /v1/learning/flashcards/next

- Authentication: required
- Request: `{ requestId, mode }` where `mode` is `RANDOM` or `SPACED_REPETITION`
- Success: `200` delivered card or documented empty/`NO_DUE` state
- Delivered cards include additive `purpose`: `STANDARD` or `RETENTION`
- Free `SPACED_REPETITION`: `403`
- Same `requestId` and mode replay the original interaction, including the original `nextReviewAt`
- Same `requestId` and different mode: `409`
- A new `requestId` skips an unassessed card without changing learning statistics
- New words and pending reactivation checks return `nextReviewAt` as null
- Replay after an educational content change: `409`
- `NO_DUE` is returned when no currently selectable card exists; future reviews do not keep a round open

## POST /v1/learning/flashcards/{interactionId}/assessment

- Authentication: required
- Request: `{ result }` with `REMEMBERED` or `NOT_REMEMBERED`
- Success: `200` progress snapshot, including additive `purpose`
- Replay of the same result returns the original snapshot
- Contradictory replay: `409`
- Unassessed card after educational content change: `409`
- Stale interaction after a later assessment, learned-state change, reactivation, retention transition, recycle, or restore: `409`
- Foreign interaction: `404`

## GET /v1/learning/progress

- Authentication: required
- Success: `200` counts, last studied time, available modes

## GET /v1/learning/history

- Authentication: required
- Query: `limit`, `offset`
- Success: `200` `{ items, limit, offset }`

## PUT /v1/words/{wordId}/learned

- Authentication: required
- Request: `{ learned }`
- Success: `200` vocabulary response including `learned`
- Idempotent

## GET /v1/me/ai-usage

- Authentication: required
- Success: `200` `{ date, timeZone, limit, used, remaining, reserved }`
- `remaining` subtracts successful generations and active reservations.

## POST /v1/ai/dictionary/{dictionaryEntryId}/reports

- Authentication: required
- Request: `{ version, category, description? }`
- Success: `204`
- A report does not invalidate shared content.

## Error statuses

| Status | Typical cause | Body |
|---:|---|---|
| 400 | Validation, malformed JSON, invalid UUID, invalid zone or plan window | empty |
| 401 | Missing or invalid session, failed login | empty |
| 403 | Authenticated request outside `/v1` | empty |
| 404 | Word or device missing or owned by another account | empty |
| 405 | Unsupported method | empty |
| 409 | Duplicate email, empty dictionary, plan replay mismatch, optimistic lock, device limit, vocabulary duplicate, language-pair conflict | empty, or documented JSON for device-limit and duplicate conflicts |
| 429 | Free daily quota | empty |
| 500 | Unexpected persistence or application failure | empty |

## Client compatibility

- `smoke.py` uses the consolidated `/v1` contract.
- Native study screens that still decode the obsolete `{id, content}` wrapper must be updated before they can consume `GET /v1/words`.
