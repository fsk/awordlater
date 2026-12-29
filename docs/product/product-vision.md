# Product vision

Status: APPROVED product direction. Most capabilities below are not implemented.

## Purpose

AwordLater is a mobile-first, multilingual vocabulary learning application centered on personal flashcards.

Users build their own vocabulary by adding words, meanings, synonyms, antonyms, and example sentences. The product helps them learn through:

- Unlimited flashcard practice
- Scheduled vocabulary notifications
- Multiple-choice questions
- Daily challenges
- Optional application restrictions
- Spaced repetition
- AI-assisted vocabulary completion
- Offline learning

## Product constraints

- Keep the product simple.
- Avoid unnecessary configuration screens, excessive gamification, complicated deck management, and unnecessary interactions.
- Native Android and iOS applications.
- The backend owns business rules wherever technically practical.
- No advertisements.

## Membership

Two tiers: FREE and PREMIUM. Paid products: MONTHLY, YEARLY, LIFETIME. All Premium products share the same core features. Offline authorization validity is the approved exception. See [feature-matrix.md](feature-matrix.md) and [membership-and-subscriptions.md](membership-and-subscriptions.md).

## What exists today

IMPLEMENTED today: account registration and login, one personal word list, meanings, optional synonyms, optional free-text `language`, client-created one-shot reminder plans, and daily quotas. Flashcards exist only as native sample screens that consume `GET /v1/words`. Daily challenge, AI, devices, subscriptions, recycle bin, offline learning, and application restrictions are not implemented.

## Non-goals for the initial product

- Advertisements
- Multiple user-created dictionaries, decks, folders, or categories
- Personal notes, image uploads, image generation, or audio file uploads
- AI for challenge generation, notification questions, study selection, spaced repetition, answer evaluation, scheduling, or entitlement decisions
