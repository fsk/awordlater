# Flashcards and learning

## Current implementation

IMPLEMENTED: native sample screens can display word, meanings, and synonyms from `GET /v1/words`. There is no learning history, learned flag, spaced repetition, or backend flashcard API.

Current plan generation shuffles the owner's word IDs and cycles them. That is not the target non-repeating study selection model.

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

- Additions enter the current or next cycle according to the chosen algorithm. Exact insertion rule is OPEN if not decided in Phase 12.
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

OPEN (OD-002): specific algorithm, interval formula, and scoring model.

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

Distinguish objectively correct answers from flashcard self-assessment. OPEN (OD-003): whether flashcard "Remembered" counts toward the five-day suggestion. Do not invent that counting rule here.

## Multiple-choice questions

APPROVED for vocabulary notifications and Daily Challenge:

- One correct answer and three incorrect answers.
- Incorrect answers come from the user's own accessible vocabulary within the same language pair.
- AI must not be used.

Avoid duplicate choices, semantically equivalent correct choices, known synonyms of correct answers, multiple valid answers, and obviously identical normalized choices.

Do not assume semantic ambiguity can always be eliminated. If an unambiguous question cannot be generated, skip that candidate and select another eligible word.

Insufficient vocabulary: notifications and challenge generation must handle too few eligible words or too few same-pair distractors. Challenge unlock currently requires 20 eligible entries; see [daily-challenge.md](daily-challenge.md). Learned words remain excluded from ordinary active study (LRN-010). Whether learned words still count toward the Challenge unlock threshold is PROPOSED as PR-003 and is not yet approved.

The backend evaluates answers. Ordinary online question responses must not expose the correct answer before submission. Offline evaluation is a separate trusted-boundary concern for Phase 15.
