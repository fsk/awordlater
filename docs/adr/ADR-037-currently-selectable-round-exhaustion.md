# ADR-037 Currently selectable round exhaustion

Status: APPROVED

## Context

Round exhaustion previously counted unselected words even when they were not currently due. Future reviews could keep a round open after the only currently selectable card had been skipped, producing an incorrect `NO_DUE`.

## Decision

Currently selectable vocabulary is the same set for category availability, selection, round exhaustion, rollover, `NO_DUE`, and earliest next review:

- due failed retries
- due ordinary reviews
- new words
- due retention reviews
- pending reactivation checks

Future scheduled cards do not block rollover. After a skip, if currently selectable cards still exist but none remain unshown, a new round begins and the skipped card may appear again. If nothing is currently selectable anywhere, the service returns `NO_DUE` and does not delete and recreate the same round.

Eligibility synchronization uses a monotonic `words.eligibility_revision` and `word_eligibility_state.revision` instead of a timestamp watermark.

## Consequences

Skipped cards stay consumed only while other currently selectable unshown cards remain. Repeated `NO_DUE` requests keep the existing round.
