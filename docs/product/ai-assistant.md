# AI assistant

Status: APPROVED. Mock generation and shared dictionary infrastructure are IMPLEMENTED. Real AI providers remain DEFERRED.

## Scope

AI is used for exactly one feature in the initial product: AI-assisted vocabulary completion.

AI must not be used for:

- Generating daily challenges
- Generating notification questions
- Selecting study words
- Calculating spaced repetition
- Evaluating multiple-choice answers
- Scheduling notifications
- Making entitlement decisions

## Completion flow

APPROVED:

- Premium-only.
- The user provides word, source language, and target language.
- AI may populate meanings, source-language synonyms, target-language synonyms, source-language antonyms, target-language antonyms, example sentences, and example sentence translations.
- The user must review and edit generated content before saving.
- Do not automatically add generated vocabulary to the personal collection without user confirmation.

## Daily AI quota

APPROVED:

- 50 successful new AI generations per user per local day.
- Shared across all language pairs.
- Cache hits do not consume quota.
- Shared dictionary hits do not consume quota.
- Failed AI requests do not consume quota.
- Manual vocabulary creation does not consume AI quota.
- The AI quota is independent of the daily word addition quota.

## Shared dictionary

Reuse generated general vocabulary across users. Lookup key: `normalized_word`, `source_language`, `target_language`.

Example: User A requests `abandon` / `en` / `tr`. After generation and validation, the result is stored in the shared dictionary. User B requesting the same key receives the shared result with no new provider request and no AI quota consumption. User C requesting `abandon` / `en` / `de` is a different pair and may require generation.

The shared dictionary must never contain user-specific edits, personal learning history, account identifiers as vocabulary content, private user annotations, authentication data, or other unrelated personal information. User edits affect only the user's personal vocabulary.

Lookup flow and concurrency: [../design/ai-dictionary-architecture.md](../design/ai-dictionary-architecture.md).

## Providers

APPROVED: initially use a mock AI provider during development. Do not choose or integrate a paid AI provider in this documentation phase (DF-004).

Caffeine is APPROVED for local approved-content caching. Redis is DEFERRED. Mock providers run only in exclusive `local` or `test` profiles. Production without a real provider fails closed and does not serve mock dictionary content.
