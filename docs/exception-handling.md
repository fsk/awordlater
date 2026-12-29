# Exception handling

Public HTTP paths, methods, status codes, and empty error bodies are unchanged. `X-Trace-Id` remains the correlation header. A structured JSON error envelope is not part of the current API. See `docs/future-error-response.md`.

## Hierarchy

```
RuntimeException
└── ApplicationException          stable ErrorCode, optional cause
    └── BusinessException         expected business rejection
```

`GlobalExceptionHandler` (`@RestControllerAdvice`) extends Spring MVC `ResponseEntityExceptionHandler` and translates exceptions to empty responses. Framework client errors keep their status codes and headers. `PersistenceExceptionClassifier` reads SQLSTATE and PostgreSQL constraint names from the same `SQLException`. `PersistenceErrorTranslator` maps known persistence classifications to application error codes. `SafeDiagnostics` builds log fields without raw database messages.

Services throw `BusinessException` for known business cases. They do not throw raw `RuntimeException` for those cases. Persistence failures that are not known business conflicts stay `ApplicationException` or reach the handler as data-access exceptions.

## Error codes

| ErrorCode | HTTP | Used for |
|---|---:|---|
| `VALIDATION_ERROR` | 400 | Bean validation, malformed JSON, invalid UUID, invalid zone, invalid plan window |
| `UNAUTHORIZED` | 401 | Missing/invalid session, failed login, missing account lock |
| `WORD_NOT_FOUND` | 404 | Word missing or owned by another account |
| `CONFLICT` | 409 | Retained for compatibility; new throws use a more specific code |
| `EMAIL_ALREADY_EXISTS` | 409 | Duplicate normalized email |
| `EMPTY_DICTIONARY` | 409 | Plan creation with no words |
| `PLAN_IDEMPOTENCY_CONFLICT` | 409 | Same `clientPlanId` with a different payload |
| `OPTIMISTIC_LOCK_CONFLICT` | 409 | Stale `@Version` update |
| `DAILY_LIMIT_EXCEEDED` | 429 | Free-account daily quota |
| `DATA_INTEGRITY_ERROR` | 500 | Unexpected integrity failure |
| `DATABASE_UNAVAILABLE` | 500 | Connection or resource failure |
| `INTERNAL_SERVER_ERROR` | 500 | Unexpected application failure |

Authentication failures stay `UNAUTHORIZED`. The API does not distinguish unknown email, wrong password, expired session, or deleted account.

## HTTP mapping

| Condition | Status | Body |
|---|---:|---|
| Validation / unreadable JSON / type mismatch | 400 | empty |
| Missing or invalid authentication | 401 | empty |
| Authenticated denial of a non-`/v1` path | 403 | empty |
| Missing owned word | 404 | empty |
| Unsupported method | 405 | empty, `Allow` preserved |
| Not acceptable media type | 406 | empty |
| Duplicate email, empty dictionary, plan replay mismatch, optimistic lock | 409 | empty |
| Payload too large | 413 | empty |
| Unsupported media type | 415 | empty |
| Daily limit | 429 | empty |
| Unexpected persistence or application failure | 500 | empty |

## Validation

Jakarta validation failures, unreadable bodies, missing bodies, missing headers or parameters, invalid UUIDs, and invalid collection elements return 400. Rejected values are not written to logs or responses. `IllegalArgumentException` and `NullPointerException` are not treated as validation errors.

`HandlerMethodValidationException` and `ConstraintViolationException` return 400 for invalid client input. Controller return-value validation failures return 500. Database check constraints are persistence failures, not request-validation failures.

## Authentication

`BearerTokenFilter` authenticates a well-formed `Bearer` token. Missing header, malformed header, unknown token, expired session, and deleted account leave the request unauthenticated. `EmptyAuthenticationEntryPoint` returns 401 with an empty body. `EmptyAccessDeniedHandler` returns 403 with an empty body.

A database failure during session lookup is not mapped to 401. The filter returns 500 and logs `authentication_persistence_failure` without the token or digest. Connection and transaction-creation failures use `DATABASE_UNAVAILABLE`. Other persistence failures use `INTERNAL_SERVER_ERROR`.

Ownership mismatches for words remain 404.

## PostgreSQL classification

Classification uses `SQLException.getSQLState()` and `PSQLException.getServerErrorMessage().getConstraint()`. Message text is not parsed.

Precedence:

1. Structured SQLSTATE and PostgreSQL constraint metadata from the exception chain, including nested JDBC and `BatchUpdateException` links
2. Generic connection wrappers (`CannotGetJdbcConnectionException`, `DataAccessResourceFailureException`, `CannotCreateTransactionException`) only when no SQLSTATE is present
3. Unknown, when neither structured metadata nor a connection wrapper exists

A precise integrity SQLSTATE is not reclassified as `CONNECTION` merely because a transaction or resource wrapper is also present. Genuine connection failures without SQLSTATE remain `CONNECTION`. The original cause is preserved.

| SQLSTATE | Kind |
|---|---|
| 23505 | unique violation; constraint decides business mapping |
| 23503 | foreign key |
| 23502 | not null |
| 23514 | check |
| 40001 | serialization failure |
| 40P01 | deadlock |
| 55P03 | lock not available |
| 08xxx | connection |

| Constraint | Mapping |
|---|---|
| `uq_accounts_email` | `EMAIL_ALREADY_EXISTS` / 409 |
| `uq_plans_owner_client_plan` | `PLAN_IDEMPOTENCY_CONFLICT` / 409 if it reaches the handler |
| `uq_sessions_token_digest` | unexpected unique violation / 500 |
| other unique, FK, check, not-null | 500 |

Unknown persistence failures stay 500 and remain diagnosable through SQLSTATE, constraint name, and exception type. There is no automatic retry.

## Registration races

`AccountService.register` still checks `existsByEmail`, then inserts. `uq_accounts_email` is the final uniqueness source. A duplicate-email integrity failure becomes `EMAIL_ALREADY_EXISTS` and keeps the original cause. Any other integrity failure becomes `DATA_INTEGRITY_ERROR`. The failed transaction is not reused.

## Transactions

Business exceptions and persistence exceptions roll back the service transaction. Failed registration does not leave a second account or session. Failed word creation does not keep a quota charge. Failed plan creation does not keep a reminder charge. `REQUIRES_NEW` is not used.

## Logging

Expected 4xx business and validation failures are not logged at ERROR. Optimistic-lock conflicts are logged at INFO with error code, status, method, sanitized path, and trace id.

Unexpected integrity, persistence, authentication-store, and application failures are logged once at ERROR with:

- `event`
- `errorCode`
- `httpStatus`
- `exceptionType` or persistence diagnostics
- `method`
- sanitized `path`
- `traceId`

Logs never include passwords, password hashes, tokens, session digests, authorization headers, raw bodies, word contents, meanings, synonyms, SQL bind values, or raw PostgreSQL messages. Diagnostic paths prefer the Spring route template. When a trusted template is unavailable, logs use `UNRESOLVED_ROUTE` instead of the raw request URI. Control characters are removed and values are length-limited.

`RejectedValueLogFilter` drops log events whose message or throwable text contains PostgreSQL rejected-value details such as `Detail:`, `Key (`, or `Failing row`. Application logs still record SQLSTATE, constraint identifiers, error codes, and trace ids. Hibernate SQL and bind logging stay at WARN. PostgreSQL server-side logs remain outside application control.

## Trace identifiers

`TraceIdFilter` runs first. A supplied `X-Trace-Id` is kept when it matches `[A-Za-z0-9._-]{8,64}`. Otherwise a UUID is generated. The same value is stored in MDC as `traceId` and returned as `X-Trace-Id`. MDC is removed in `finally` after success and failure.

## Current error examples

```
POST /v1/register  duplicate email     -> 409, empty body, X-Trace-Id
POST /v1/words     meanings: []        -> 400, empty body, X-Trace-Id
GET  /v1/words     no Authorization    -> 401, empty body, X-Trace-Id
PUT  /v1/words/{id} other account      -> 404, empty body, X-Trace-Id
PUT  /v1/plans/{id} empty dictionary   -> 409, empty body, X-Trace-Id
POST /v1/words     daily limit         -> 429, empty body, X-Trace-Id
```

## Compatibility

Android, iOS, `smoke.py`, and `ApiContractTest` depend on status codes and empty error bodies. This phase does not add a JSON error object.
