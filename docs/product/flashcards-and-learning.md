# Flashcards and learning

## Current implementation

IMPLEMENTED: backend flashcard selection, assessment, history, learned-word management, Free/Premium random practice, Premium adaptive spaced repetition, skipped-card rounds, and Premium retention checks. See [../design/learning-architecture.md](../design/learning-architecture.md).

Daily Challenge scoring is not implemented. Flashcard self-assessment writes learning history and does not increment a challenge counter.

Working assumptions for previously OPEN items:

- OD-002: scheduling algorithm version `1` with intervals 1, 3, 7, 14, 30, 60, 90 days. Failed recall resets to level 0 and retries after 10 minutes. Early practice does not advance the level.
- OD-003: flashcard Remembered does not count toward the five-day suggestion.
- Newly added eligible words join the current study round.
- Reactivating a learned word restores eligibility without deleting history. The next applicable assessment is a memory check: remembered keeps the previous positive recall level or starts at 1; forgotten resets to 0 and retries after 10 minutes; skip leaves the check pending.
- Users may skip a card. A skip is not remembered or forgotten.
- Premium selection uses adaptive weights recorded in ADR-029. Thresholds are implementation assumptions.
- Premium retention uses 30/60/90 local days, then every 90 days. Recurring 90-day checks and Premium resumption are implementation assumptions.

## Flashcards

APPROVED:

- Primary application experience.
- Available to Free and Premium.
- Unlimited practice for both tiers.

Front side: vocabulary word, language information, pronunciation action, reveal answer action.

Back side: meanings, synonyms, antonyms, example sentences, translations.

Self-assessment actions: Remembered, Did not remember. Do not introduce unnecessary additional assessment buttons.

Flashcard self-assessment contributes to learning history. It does not increase the Daily Challenge correct-answer counter.

Pronunciation: [multilingual-vocabulary.md](multilingual-vocabulary.md).

## Word selection

FREE (APPROVED):

- Non-repeating random selection.
- A word should not repeat until the eligible vocabulary pool has been exhausted.
- After exhaustion, begin a new shuffled cycle.

Eligibility effects to document in implementation:

- Additions enter the current random cycle. This is the implemented working rule.
- Deletions and recycle-bin entries leave the eligible pool.
- Restored words re-enter the eligible pool.
- Learned words are excluded from active study selection.
- Locked language-pair vocabulary is excluded.
- Recycled words are excluded.

PREMIUM (APPROVED):

- Support non-repeating random selection and spaced repetition.
- Spaced repetition considers prior learning outcomes.
- Words remembered successfully should generally appear less often.
- Words remembered unsuccessfully should generally appear more often.
- The backend owns the learning algorithm.

The initial interval formula is a working implementation decision recorded in ADR-022. It is not claimed to be scientifically optimized.

## Learned words

APPROVED for Free and Premium:

- Users may manually mark vocabulary entries as learned.
- After correct answers on five distinct local calendar days, the application should suggest marking a word as learned.
- The suggestion must not automatically change the learned state.

Learned vocabulary:

- Remains in the personal vocabulary.
- Preserves learning history.
- Is excluded from active study selection.
- Can be displayed using a learned vocabulary filter.
- Can be returned to the active study pool.

Flashcard self-assessment does not count toward the five-day suggestion. Trusted objective outcomes are recorded internally for future Daily Challenge use.

## Multiple-choice questions

APPROVED for vocabulary notifications and Daily Challenge:

- One correct answer and three incorrect answers.
- Incorrect answers come from the user's own accessible vocabulary within the same language pair.
- AI must not be used.

Avoid duplicate choices, semantically equivalent correct choices, known synonyms of correct answers, multiple valid answers, and obviously identical normalized choices.

Do not assume semantic ambiguity can always be eliminated. If an unambiguous question cannot be generated, skip that candidate and select another eligible word.

Insufficient vocabulary: notifications and challenge generation must handle too few eligible words or too few same-pair distractors. Challenge unlock currently requires 20 eligible entries; see [daily-challenge.md](daily-challenge.md). Learned words remain excluded from ordinary active study (LRN-010). Whether learned words still count toward the Challenge unlock threshold is PROPOSED as PR-003 and is not yet approved.

The backend evaluates answers. Ordinary online question responses must not expose the correct answer before submission. Offline evaluation is a separate trusted-boundary concern for Phase 15.
