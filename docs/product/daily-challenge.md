# Daily Challenge

Status: APPROVED target. Not implemented.

## Eligibility

APPROVED:

- Daily Challenge becomes available when the user has at least 20 eligible vocabulary entries.
- Before eligibility: display progress toward 20 words, do not enable application restrictions, allow ordinary flashcard practice.

Eligible entries exclude recycled, learned, and locked-language-pair vocabulary unless a later approved rule says otherwise. Learned exclusion follows [flashcards-and-learning.md](flashcards-and-learning.md).

## Targets

- Free: fixed daily target of 10 correct answers.
- Premium: configurable target of 5, 10, 15, 20, or 30 correct answers. Default target: 10.

## Business rules

APPROVED:

- Reset according to the user's local calendar day.
- Incorrect answers do not reduce accumulated correct answers.
- Flashcard self-assessment does not contribute.
- Correct multiple-choice notification answers contribute.
- Correct Daily Challenge answers contribute.
- A logical question contributes at most once.
- Multiple devices must not cause duplicate progress.
- Completion unlocks restricted applications for the rest of the day.
- The challenge is shared across accessible language pairs.

Notification quota and Daily Challenge participation are separate concepts. The Free daily notification quota must not accidentally prevent a user from completing the challenge through in-app questions.

Question generation: [flashcards-and-learning.md](flashcards-and-learning.md).

## Unresolved eligibility

OPEN (OD-007, OD-008):

- Fewer than 20 eligible words after deletion.
- Membership downgrade.
- Learned vocabulary exclusions.
- Multiple language pairs with insufficient distractors.
- Insufficient objectively answerable questions.
- Daily target changes during an active challenge.

Application access must not become permanently blocked because the product cannot generate enough valid questions.
