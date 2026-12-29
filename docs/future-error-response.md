# Future structured error response

This note is a proposal only. Phase 5 does not change the public API.

The current contract returns the HTTP status, an empty body, and `X-Trace-Id`. Clients already treat those statuses as the error signal.

A later public contract could add a JSON body without changing paths or methods:

```json
{
  "code": "EMAIL_ALREADY_EXISTS",
  "message": "Conflict",
  "traceId": "3f1c0a6e-2d44-4b0a-9c1e-7a8b9c0d1e2f"
}
```

Rules for that later change:

- Keep the current status codes.
- Keep `X-Trace-Id`.
- Use the internal `ErrorCode` names, or a smaller public subset.
- Do not include SQLSTATE, constraint names, stack traces, tokens, or rejected field values.
- Version the change. Existing mobile clients currently accept empty bodies.

Until that versioned change, handlers must continue to return empty error bodies.
