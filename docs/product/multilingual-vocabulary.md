# Multilingual vocabulary

## Current implementation

IMPLEMENTED:

- One personal word collection per account.
- `/v2/words` stores source language, target language, ordered senses, sense-level synonyms and antonyms, and examples.
- `/v1/words` remains for unclassified legacy rows. `synonyms: null` stays distinct from `[]` via `synonyms_specified`.
- Delete recycles the entry for 30 days and does not refund the daily addition quota.
- Classified duplicates are unique per owner, normalized word, and language pair.
- Historical rows keep null source/target languages. Migration does not invent `en`/`tr`.

Working assumptions, not owner-approved product decisions:

- OD-001: NFC, Unicode whitespace collapse, and source-language `Locale` lowercasing. Accents are preserved. Turkish `I`/`İ` use the Turkish locale.
- OD-004: `/v2/words` duplicate conflicts return `{code, wordId, deleted}`. Legacy `/v1` errors stay empty.
- OD-019: a Free pair is selected on the first successful `/v2/words` insert.

## Collection model

APPROVED:

- Each user has a single personal vocabulary collection.
- Do not introduce multiple user-created dictionaries, deck management, folder management, category management, or vocabulary packages.
- Entries support arbitrary language pairs.
- Do not hardcode English or Turkish field names.
- Use source language and target language concepts.
- Use standardized language identifiers with BCP 47 tags where applicable. Examples: `en`, `tr`, `de`, `fr`, `ru`, `hr`, `pt-BR`, `pt-PT`, `zh-Hans`.

Examples of pairs: English → Turkish, Turkish → English, Russian → French, German → Croatian, Japanese → Spanish, Arabic → German.

## Membership language rules

FREE (APPROVED):

- The user selects one language pair.
- The selected pair cannot subsequently be changed while Free.
- New vocabulary entries must belong to the active language pair.

PREMIUM (APPROVED):

- Unlimited language pairs.
- All accessible language pairs participate in mixed study sessions.
- No requirement to select an active study language.
- Display source and target language information on cards.
- Multiple-choice distractors must belong to the same language pair as the question.

PREMIUM DOWNGRADE (APPROVED):

- The user selects one language pair to retain.
- The selection becomes fixed while Free.
- Other language pairs are locked.
- Locked vocabulary is preserved.
- Locked learning history is preserved.
- Locked vocabulary is excluded from study sessions.
- Locked vocabulary is excluded from challenge eligibility.
- Reactivating Premium unlocks previously locked vocabulary.

Working assumption for OD-019: the Free pair is selected on the first successful classified insert and stays fixed after recycle or permanent delete.

## Entry content

Required (APPROVED): word, source language, target language, at least one meaning.

Optional (APPROVED): multiple meanings, source-language synonyms, target-language synonyms, source-language antonyms, target-language antonyms, example sentences, example sentence translations.

Do not add personal notes, image uploads, image generation, or audio file uploads.

Pronunciation uses native mobile Text-to-Speech. It is available to Free and Premium. Offline pronunciation depends on available device voice packages.

Synonyms and antonyms must be associated with the relevant sense where necessary. Do not assume every word has an antonym. Do not force generated or fabricated relationships.

## Duplicate prevention

APPROVED:

- Duplicate vocabulary entries are prohibited within the same user and language pair.
- Conceptual uniqueness: `owner_id`, `normalized_word`, `source_language`, `target_language`.
- Example: `abandon` / `en` / `tr` and `Abandon` / `en` / `tr` resolve to the same entry according to the approved normalization strategy.
- The same word with another language pair is allowed.

When a duplicate is detected (APPROVED):

- Return sufficient information to open the existing entry.
- Allow editing the existing entry.
- Preserve learning history.
- Do not consume daily word addition quota.

Normalization concerns (OPEN algorithm, OD-001): Unicode normalization, language-aware case handling, whitespace, locale-sensitive behavior, Turkish dotted and dotless I, accented characters, language-specific distinctions.

Do not use indiscriminate accent removal or universal lowercase conversion without reviewing language-specific behavior.

Database constraints remain the final protection against concurrent duplicate creation.

Working assumption for OD-004: `/v2/words` returns HTTP 409 with `WORD_ALREADY_EXISTS` or `WORD_IN_RECYCLE_BIN`. Legacy `/v1` bodies stay empty.

## Recycle bin

APPROVED for Free and Premium: 30-day recycle bin.

Deleting a vocabulary entry:

- Marks the entry as deleted.
- Preserves meanings and related content.
- Preserves learning history.
- Removes it from active study, notifications, and challenge eligibility.

Restoring:

- Restores previous content and learning history.
- Does not consume word addition quota.

When adding a word that already exists in the recycle bin: offer restoration; do not create another duplicate.

Permanent deletion: users may explicitly permanently delete recycled entries. Entries become eligible for automatic permanent deletion when `deleted_at <= now - 30 days`. Cleanup uses bounded `FOR UPDATE SKIP LOCKED` batches and the injected `Clock`. Tests disable the scheduler with `awordlater.recycle.enabled=false`.

Restore of a locked Free pair is rejected with `LANGUAGE_PAIR_REJECTED`. Recycled locked vocabulary stays stored.
