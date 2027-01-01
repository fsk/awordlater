# Shared AI dictionary architecture

Status: APPROVED flow. Caffeine local cache is IMPLEMENTED. Redis is DEFERRED. Mock providers only.

See [../product/ai-assistant.md](../product/ai-assistant.md) and [../adr/ADR-005-shared-ai-dictionary-and-caching.md](../adr/ADR-005-shared-ai-dictionary-and-caching.md).

## Lookup key

`normalized_word` + `source_language` + `target_language`.

Normalization must follow the same approved strategy as personal vocabulary uniqueness (OD-001).

## Lookup flow

```mermaid
sequenceDiagram
  participant User
  participant API
  participant Entitlement
  participant Cache
  participant Dict as Shared dictionary
  participant Coord as Generation coordinator
  participant Quota
  participant AI as AI provider
  User->>API: word, source, target
  API->>Entitlement: Premium required
  API->>API: normalize key
  API->>Cache: get
  alt cache hit
    Cache-->>API: content
  else cache miss
    API->>Dict: get
    alt dictionary hit
      Dict-->>API: content
      API->>Cache: put
    else miss
      API->>Coord: coordinate missing key
      Coord->>Dict: recheck
      alt still missing
        API->>Quota: reserve AI quota
        API->>AI: generate outside long DB transaction
        AI-->>API: structured result
        API->>API: validate
        API->>Dict: persist validated content
        API->>Quota: finalize consumption
        API->>Cache: put
      end
    end
  end
  API-->>User: editable content, not auto-saved
```

On failure: release quota reservations. Do not cache invalid provider responses.

## Caching

IMPLEMENTED:

- Caffeine for local in-memory cache
- PostgreSQL as durable shared dictionary
- Freshness uses `content_revision`, not millisecond timestamps
- Cache hits still perform one revision lookup so another instance can invalidate or replace content
- Mock-origin content is not served or cached when mock providers are not exclusively allowed
- Redis remains unused

## Concurrency and reliability

APPROVED requirements:

- Avoid cache stampedes.
- Coordinate identical concurrent generation requests.
- Support multiple backend instances.
- Avoid duplicate quota consumption.
- Avoid holding database transactions during external AI calls.
- Handle provider timeouts.
- Handle abandoned quota reservations.
- Validate structured provider output.
- Preserve provider and generation metadata where appropriate.
- Consider dictionary content versioning.
- Do not cache invalid provider responses.
- Do not promise exactly-once external provider execution under every failure scenario.

## Privacy boundary

The shared dictionary stores general vocabulary content only. Personal edits, learning history, account identifiers, annotations, and authentication data stay out of the shared store.
