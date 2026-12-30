# Feature matrix

Status: APPROVED target matrix. Current implementation is listed separately.

Unlimited membership usage does not prohibit reasonable technical safety limits or abuse protection. Specific technical limits are not defined in this documentation phase.

| Feature | FREE | PREMIUM | Current implementation |
|---|---|---|---|
| Flashcard practice | Unlimited | Unlimited | Native sample screens only; backend lists words |
| Daily word additions | 10 | Unlimited | IMPLEMENTED: 10/day free; Premium flag bypasses the cap. Phase 8.3 `MembershipLimits` records the same commercial limits without changing charging. Phase 8.4 keeps `UsageService` on the legacy limit and fails startup if it diverges from the Free membership quota. |
| Daily vocabulary questions | 10 | Unlimited | IMPLEMENTED as 10 reminder charges/day, not questions |
| Personal vocabulary | Single | Single | IMPLEMENTED |
| Language pairs | 1 | Unlimited | Not implemented; optional free-text `language` |
| Active devices | 1 | 3 | Not implemented; sessions are not device-bound |
| Daily challenge default target | 10 | 10 | Not implemented |
| Configurable challenge target | No | Yes | Not implemented |
| Application restriction limit | 1 | 3 | Not implemented |
| AI-assisted word completion | No | 50/day | Not implemented |
| Spaced repetition | No | Yes | Not implemented |
| Non-repeating random selection | Yes | Yes | Partial: plan shuffle cycles current word IDs |
| Persistent notifications | No | Yes | Not implemented |
| Offline learning | No | Yes | Not implemented |
| Pronunciation | Yes | Yes | Not implemented; native TTS planned |
| Learned word management | Yes | Yes | Not implemented |
| Recycle bin | Yes | Yes | Not implemented; delete is permanent |
| Advertisements | No | No | IMPLEMENTED as absence of ads |

Premium products MONTHLY, YEARLY, and LIFETIME share this Premium column. Offline authorization duration differs by product; see [offline-learning.md](offline-learning.md).

Unlimited daily additions and scheduled questions are commercial unlimited entitlements. They are not boolean feature flags and are not represented as `Integer.MAX_VALUE`. AI remains a finite Premium quota of 50 successful new generations per local day.

Membership changes do not reset the usage counters that implement these daily limits (MEM-011).

Requirement IDs: MEM-001 through MEM-007 and MEM-009 through MEM-011 in [requirement-traceability.md](requirement-traceability.md). MEM-008 is SUPERSEDED.
