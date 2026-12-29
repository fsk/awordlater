# Multilingual vocabulary

## Current implementation

IMPLEMENTED:

- One personal word collection per account.
- Fields: `word`, `meanings`, optional `synonyms`, optional free-text `language`.
- `synonyms: null` remains distinct from `[]` via `synonyms_specified`.
- Delete is permanent and does not refund the daily addition quota.
- No uniqueness on word text. Duplicate words can be stored.
- No antonyms, example sentences, source/target languages, recycle bin, or learned flag.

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

OPEN (OD-019): when the Free language pair is first selected.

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

OPEN (OD-004): exact duplicate response payload. Current public errors have empty bodies.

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

Permanent deletion: users may explicitly permanently delete recycled entries. Entries are automatically permanently deleted after 30 days. A future Spring Scheduler cleanup process will handle expiration. Cleanup jobs are not implemented in this documentation phase.

Transactional and concurrency considerations: restore versus insert, restore versus permanent delete, and quota charging must be atomic with the vocabulary mutation. See OD-005.

Current IMPLEMENTED delete remains a hard delete until Phase 10.
