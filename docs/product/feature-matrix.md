# Feature matrix

Status: APPROVED target matrix. Current implementation is listed separately.

Unlimited membership usage does not prohibit reasonable technical safety limits or abuse protection. Specific technical limits are not defined in this documentation phase.

| Feature | FREE | PREMIUM | Current implementation |
|---|---|---|---|
| Flashcard practice | Unlimited | Unlimited | IMPLEMENTED: `/v1/learning/flashcards/next` |
| Daily word additions | 10 | Unlimited | IMPLEMENTED: `UsageService` charges from `MembershipSnapshot` limits. Free is 10/day. Premium is unlimited and still records usage. |
| Daily vocabulary questions | 10 | Unlimited | IMPLEMENTED as 10 reminder charges/day, not questions |
| Personal vocabulary | Single | Single | IMPLEMENTED |
| Language pairs | 1 | Unlimited | IMPLEMENTED on `/v1/words`. |
| Active devices | 1 | 3 | IMPLEMENTED. Sessions bind to registered devices. |
| Daily challenge default target | 10 | 10 | Not implemented |
| Configurable challenge target | No | Yes | Not implemented |
| Application restriction limit | 1 | 3 | Not implemented |
| AI-assisted word completion | No | 50/day | IMPLEMENTED with mock providers in local/test. Real providers are not integrated. |
| Spaced repetition | No | Yes | IMPLEMENTED: Premium adaptive `SPACED_REPETITION` mode |
| Non-repeating random selection | Yes | Yes | IMPLEMENTED: durable account study round |
| Long-term retention checks | No | Yes | IMPLEMENTED: Premium learned-word retention schedule |
| Persistent notifications | No | Yes | Not implemented |
| Offline learning | No | Yes | Not implemented |
| Pronunciation | Yes | Yes | Not implemented; native TTS planned |
| Learned word management | Yes | Yes | IMPLEMENTED: `PUT /v1/words/{id}/learned` and `GET /v1/words?learned=` |
| Manual learned-word reactivation | Yes | Yes | IMPLEMENTED: unlearn requires a later memory check |
| Recycle bin | Yes | Yes | IMPLEMENTED: 30-day recycle, restore, permanent delete, and scheduled cleanup |
| Advertisements | No | No | IMPLEMENTED as absence of ads |

Premium products MONTHLY, YEARLY, and LIFETIME share this Premium column. Offline authorization duration differs by product; see [offline-learning.md](offline-learning.md).

Unlimited daily additions and scheduled questions are commercial unlimited entitlements. They are not boolean feature flags and are not represented as `Integer.MAX_VALUE`. AI remains a finite Premium quota of 50 successful new generations per local day.

Membership changes do not reset the usage counters that implement these daily limits (MEM-011).

Requirement IDs: MEM-001 through MEM-007 and MEM-009 through MEM-011 in [requirement-traceability.md](requirement-traceability.md). MEM-008 is SUPERSEDED.
