# Daily Challenge

Status: APPROVED target. Not implemented. One eligibility clarification is PROPOSED (PR-003) and is not yet approved.

## Eligibility

APPROVED:

- Daily Challenge becomes available when the user has at least 20 eligible vocabulary entries.
- Before eligibility: display progress toward 20 words, do not enable application restrictions, allow ordinary flashcard practice.

The Phase 7.1 text treated eligible entries as excluding recycled, learned, and locked-language-pair vocabulary. That exclusion of learned words from the unlock threshold can remove Challenge access after successful learning. Example: 25 entries unlock Challenge; the user learns 10; 15 active study words remain. The user should not lose Challenge access merely because vocabulary was learned.

### Proposed clarification (PR-003)

PROPOSED, pending product confirmation. Do not implement this clarification as approved behavior until it is accepted.

Distinguish these sets:

| Set | Proposed meaning |
|---|---|
| Vocabulary ownership | All personal entries belonging to the account, including recycled and locked rows that still exist |
| Challenge unlock eligibility | At least 20 accessible, non-deleted vocabulary entries. Learned entries count. Recycled entries do not count. Locked language-pair entries do not count. |
| Active study eligibility | Ordinary study pool. Learned words remain excluded. Recycled and locked-language-pair entries remain excluded. |
| Multiple-choice question eligibility | Candidates that can form an unambiguous question with same-pair distractors |
| Application restriction eligibility | Restrictions begin only when Challenge unlock eligibility is satisfied, and must not permanently block the user when insufficient valid questions can be generated |

Active question generation:

- Learned words remain excluded from ordinary active study.
- Eligible question candidates must support unambiguous answers.
- Application restrictions must not block the user when insufficient valid questions can be generated.

Do not award Challenge progress for answers that the approved scoring rules do not accept. Flashcard self-assessment still does not contribute. A logical question still contributes at most once.

Until PR-003 is confirmed, OD-007 remains the open record for eligibility-drop UX.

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
- Learned vocabulary exclusions, pending PR-003 confirmation.
- Multiple language pairs with insufficient distractors.
- Insufficient objectively answerable questions.
- Daily target changes during an active challenge.

Application access must not become permanently blocked because the product cannot generate enough valid questions.
