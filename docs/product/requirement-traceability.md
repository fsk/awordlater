# Requirement traceability

Single source of requirement IDs. Domain documents own the full rule text.

Implementation status uses IMPLEMENTED, PARTIAL, or NOT_IMPLEMENTED.

Approval uses APPROVED, PROPOSED, OPEN, DEFERRED, or SUPERSEDED.

| ID | Description | Approval | Implementation | Phase | Existing reference | Verification |
|---|---|---|---|---|---|---|
| MEM-001 | FREE and PREMIUM tiers | APPROVED | IMPLEMENTED | 8 | `MembershipTier`; `GET /v1/me.premium` from `EntitlementService` | Entitlement and membership ITs |
| MEM-002 | Monthly, Yearly, Lifetime share Premium features | APPROVED | NOT_IMPLEMENTED | 8 | none | Feature matrix tests |
| MEM-003 | Feature matrix in feature-matrix.md | APPROVED | PARTIAL | 8–16 | quotas 10/10 | Matrix review |
| MEM-004 | No advertisements | APPROVED | IMPLEMENTED | current | absence of ads | Product review |
| MEM-005 | Unlimited usage still allows abuse protection | APPROVED | NOT_IMPLEMENTED | 8+ | none | Policy review; limits OPEN |
| MEM-006 | Replace `accounts.premium` through a clean transition; drop the column after Java and fixture migration | APPROVED | IMPLEMENTED | 8 | V18 drops `accounts.premium` | `AccountsPremiumDropIT` |
| MEM-007 | Preserve public `premium` field where required | APPROVED | IMPLEMENTED | 8 | `GET /v1/me` | API contract tests |
| MEM-008 | Preserve existing Premium accounts in transition | SUPERSEDED | NOT_IMPLEMENTED | 8 | historical Phase 7.1 | Historical record only |
| MEM-009 | Clean transition: no Premium backfill, synthetic Lifetime, LEGACY provider, dual-write, or dual-read | APPROVED | IMPLEMENTED | 8 | V18 drops the column without backfill | `AccountsPremiumDropIT` |
| MEM-010 | EntitlementService is the single application decision point for membership and features | APPROVED | IMPLEMENTED | 8 | `UsageService` resolves `EntitlementService` | Architecture and membership ITs |
| MEM-011 | Membership changes never reset daily usage counters | APPROVED | IMPLEMENTED | 8 | `usage_daily` survives upgrade and downgrade | `MembershipIntegrationIT` |
| SUB-001 | MockPaymentProvider only in permitted local/test | APPROVED | IMPLEMENTED | 8 | `MockPaymentAccess`; default disabled | Environment tests |
| SUB-002 | Production never grants Premium via mock | APPROVED | IMPLEMENTED | 8 | `EntitlementService` fail-closed MOCK grants | Security tests |
| SUB-003 | Free to Monthly/Yearly/Lifetime activates immediately | APPROVED | IMPLEMENTED | 8 | `SubscriptionService.purchase` | Lifecycle tests |
| SUB-004 | Monthly↔Yearly activates at period end | APPROVED | IMPLEMENTED | 8 | `pending_plan` applied on confirmed renewal | Lifecycle tests |
| SUB-005 | Monthly/Yearly to Lifetime activates immediately | APPROVED | IMPLEMENTED | 8 | Lifetime upgrade supersedes occupying recurring grant | Lifecycle tests |
| SUB-006 | Lifetime cannot buy another subscription while valid | APPROVED | IMPLEMENTED | 8 | occupying Lifetime conflict; eligibility is checked before a mock charge | Lifecycle tests |
| SUB-007 | Cancel auto-renew keeps access until period end | APPROVED | IMPLEMENTED | 8 | `cancelAutoRenewal` | Lifecycle tests |
| SUB-008 | Cancellation reversal where supported | APPROVED | IMPLEMENTED | 8 | `restoreAutoRenewal` | Lifecycle tests |
| SUB-009 | 72-hour grace for failed recurring renewal | APPROVED | IMPLEMENTED | 8 | `Duration.ofHours(72)` from `expiresAt` | Lifecycle tests |
| SUB-010 | Repeated failures do not extend original grace | APPROVED | IMPLEMENTED | 8 | `SubscriptionEntity.enterGracePeriod` | Entity and lifecycle tests |
| SUB-011 | Voluntary non-renewal does not start grace | APPROVED | IMPLEMENTED | 8 | `auto_renew_enabled` guard | Entity and lifecycle tests |
| SUB-012 | Lifetime does not use grace | APPROVED | IMPLEMENTED | 8 | `ck_subscriptions_lifetime` | Persistence and lifecycle tests |
| SUB-013 | Support legally required and provider-approved refunds | APPROVED | PARTIAL | 8 | mock refunds preserve original currency and remaining amount; cumulative equality applies full-refund entitlement consequences; refunds use explicit payment coverage; expired and superseded refunds do not reactivate unrelated grants; legal review remains OPEN | Refund tests |
| SUB-014 | Preserve vocabulary and history on refund | APPROVED | IMPLEMENTED | 8 | refund does not delete words | Refund ITs |
| SUB-015 | Recalculate entitlements from remaining valid grants | APPROVED | IMPLEMENTED | 8 | `EntitlementService` after lifecycle commit | Entitlement tests |
| SUB-016 | Subscriptions are paid-rights source of truth | APPROVED | IMPLEMENTED | 8 | `EntitlementService` reads paid coverage | Architecture and membership ITs |
| SUB-017 | Append-only subscription transactions | APPROVED | PARTIAL | 8 | `subscription_transactions` | Persistence ITs; ORM immutability only |
| SUB-018 | No `subscription_plan_features` table | APPROVED | IMPLEMENTED | 8 | schema has no such table | Schema review |
| SUB-019 | Do not finalize unapproved prices | APPROVED | NOT_IMPLEMENTED | 8 | none | Review |
| SUB-020 | Lifetime never auto-renews, never enters grace, never expires through recurring billing | APPROVED | IMPLEMENTED | 8 | `ck_subscriptions_lifetime`; Lifetime purchase and refund paths | Persistence and lifecycle tests |
| SUB-021 | Ending one subscription does not imply FREE if another valid grant exists | APPROVED | IMPLEMENTED | 8 | Lifetime refund restores an eligible replaced recurring grant | Restoration tests |
| SUB-022 | Entitlement correctness does not depend on a scheduler running at expiry | APPROVED | IMPLEMENTED | 8 | `EntitlementService` evaluates timestamps; stale occupying rows are reconciled on write | Entitlement and purchase-after-expiry tests |
| DEV-001 | Free 1 device, Premium 3 devices | APPROVED | IMPLEMENTED | 9 | `DeviceService` + `MembershipSnapshot` | `DeviceManagementIT` |
| DEV-002 | Same registered device login does not consume extra slot | APPROVED | IMPLEMENTED | 9 | installation + credential proof | `DeviceManagementIT` |
| DEV-003 | Do not auto-remove devices at the limit | APPROVED | IMPLEMENTED | 9 | `DEVICE_LIMIT_REACHED` | `DeviceManagementIT` |
| DEV-004 | User chooses a device to remove, then register new | APPROVED | IMPLEMENTED | 9 | `POST /v1/login/replace` | `DeviceManagementIT` |
| DEV-005 | My Devices capabilities | APPROVED | IMPLEMENTED | 9 | `/v1/me/devices` | `DeviceManagementIT` |
| DEV-006 | Separate device identity from credentials | APPROVED | IMPLEMENTED | 9 | credential digest | `DeviceManagementIT` |
| DEV-007 | Same logical question to notification-enabled devices | APPROVED | NOT_IMPLEMENTED | 14 | none | Delivery tests |
| DEV-008 | One quota charge per logical question | APPROVED | NOT_IMPLEMENTED | 14 | plan reminder charge | Quota ITs |
| DEV-009 | Premium expiry: user retains one device | APPROVED | IMPLEMENTED | 9 | `POST /v1/me/devices/retain` | `DeviceManagementIT` |
| DEV-010 | Offline device cannot immediately receive revocation | APPROVED | PARTIAL | 9/15 | server sessions revoked immediately; offline clients documented | Documented limitation |
| VOC-001 | Single personal vocabulary | APPROVED | IMPLEMENTED | current | `words.owner_id` | Word ITs |
| VOC-002 | No decks, folders, categories, or packages | APPROVED | IMPLEMENTED | current | schema | Architecture review |
| VOC-003 | Arbitrary source/target BCP 47 language pairs | APPROVED | IMPLEMENTED | 10 | `/v1/words` | `VocabularyIT` |
| VOC-004 | Free: one fixed language pair | APPROVED | IMPLEMENTED | 10 | `account_language_pairs` | `VocabularyIT` |
| VOC-005 | Premium: unlimited pairs and mixed study | APPROVED | IMPLEMENTED | 10/12 | Premium writes many pairs; learning selection uses accessible pairs | `VocabularyIT`, `LearningIT` |
| VOC-006 | Downgrade locks other pairs and preserves data | APPROVED | IMPLEMENTED | 10 | retain pair; locked rows stay stored | `VocabularyIT` |
| VOC-007 | Required word, source, target, one meaning | APPROVED | IMPLEMENTED | 10 | `/v1/words` validation | `VocabularyIT` |
| VOC-008 | Optional synonyms, antonyms, examples | APPROVED | IMPLEMENTED | 10 | sense-level relations and examples | `VocabularyIT` |
| VOC-009 | No notes, images, or audio uploads | APPROVED | IMPLEMENTED | current | schema | Architecture review |
| VOC-010 | Native TTS pronunciation for both tiers | APPROVED | NOT_IMPLEMENTED | 12 | none | Mobile tests |
| VOC-011 | Unique owner + normalized word + language pair | APPROVED | IMPLEMENTED | 10 | `uq_words_owner_normalized_pair` | `VocabularyIT` |
| VOC-012 | Duplicate returns existing entry, no quota | APPROVED | IMPLEMENTED | 10 | 409 `{code,wordId,deleted}` | `VocabularyIT` |
| VOC-013 | Language-aware normalization | APPROVED | IMPLEMENTED | 10 | `WordNormalizationPolicy` | `WordNormalizationPolicyTest` |
| VOC-014 | Database constraint is final duplicate protection | APPROVED | IMPLEMENTED | 10 | unique partial index | `VocabularyConcurrencyIT` |
| VOC-015 | 30-day recycle bin for both tiers | APPROVED | IMPLEMENTED | 10 | `deleted_at` | `VocabularyIT` |
| VOC-016 | Restore does not consume addition quota | APPROVED | IMPLEMENTED | 10 | restore path | `VocabularyIT` |
| VOC-017 | Recycled duplicate offers restore | APPROVED | IMPLEMENTED | 10 | `WORD_IN_RECYCLE_BIN` | `VocabularyIT` |
| VOC-018 | Permanent delete after 30 days or explicit action | APPROVED | IMPLEMENTED | 10 | cleanup + `/permanent` | `RecycleBinCleanupIT` |
| AI-001 | AI only for vocabulary completion | APPROVED | IMPLEMENTED | 11 | `AiDictionaryService` | Architecture review |
| AI-002 | AI completion is Premium-only | APPROVED | IMPLEMENTED | 11 | `Feature.AI_WORD_COMPLETION` | `AiDictionaryIT` |
| AI-003 | User reviews generated content before save | APPROVED | IMPLEMENTED | 11 | completion does not insert `words` | `AiDictionaryIT` |
| AI-004 | 50 successful new AI generations per local day | APPROVED | IMPLEMENTED | 11 | `MembershipProperties` / `AiQuotaService` | `AiDictionaryReliabilityIT` |
| AI-005 | Cache and shared dictionary hits skip AI quota | APPROVED | IMPLEMENTED | 11 | lookup before reservation | `AiDictionaryIT` |
| AI-006 | Failed AI requests skip AI quota | APPROVED | IMPLEMENTED | 11 | reservation release | `AiDictionaryReliabilityIT` |
| AI-007 | AI quota independent of word-addition quota | APPROVED | IMPLEMENTED | 11 | `ai_usage_daily` | `AiDictionaryReliabilityIT` |
| AI-008 | Shared dictionary reuse across users | APPROVED | IMPLEMENTED | 11 | shared key | `AiDictionaryConcurrencyIT` |
| AI-009 | Shared dictionary excludes personal data | APPROVED | IMPLEMENTED | 11 | shared tables | `AiDictionaryReliabilityIT` |
| AI-010 | Mock AI provider initially | APPROVED | IMPLEMENTED | 11 | `local`/`test` only | `AiProviderAccessTest` |
| AI-011 | Do not integrate a paid AI provider in Phase 7.1/11 start | APPROVED | IMPLEMENTED | 11 | no AI SDK | Review |
| LRN-001 | Unlimited flashcard practice both tiers | APPROVED | IMPLEMENTED | 12 | `/v1/learning` | `LearningIT` |
| LRN-002 | Remembered / Did not remember only | APPROVED | IMPLEMENTED | 12 | assessment API | `LearningIT` |
| LRN-003 | Self-assessment to history, not challenge counter | APPROVED | IMPLEMENTED | 12/13 | history rows; challenge not implemented | `LearningIT` |
| LRN-004 | Free non-repeating random until pool exhausted | APPROVED | IMPLEMENTED | 12 | study round tables | `LearningAlgorithmIT` |
| LRN-005 | Premium spaced repetition | APPROVED | IMPLEMENTED | 12/12.3 | scheduling version 1, selection version 2 | `SpacedRepetitionPolicyTest` |
| LRN-014 | Skipped flashcards do not change statistics or schedule | APPROVED | IMPLEMENTED | 12.2 | durable study rounds | `LearningHardeningIT` |
| LRN-015 | Premium adaptive weighted selection | APPROVED | IMPLEMENTED | 12.3 | `learning_selection_state` | `WeightedCategorySelectorTest` |
| LRN-016 | Premium long-term retention checks | APPROVED | IMPLEMENTED | 12.4 | `learning_retention` | `LearningRetentionIT` |
| LRN-017 | Memory-check reactivation of learned words | APPROVED | IMPLEMENTED | 12.7 | `reactivation_pending` | `LearningLifecycleIT` |
| LRN-018 | Currently selectable round exhaustion | APPROVED | IMPLEMENTED | 12.7 | due/new/retention/reactivation set | `LearningLifecycleIT` |
| LRN-006 | Backend owns learning algorithm | APPROVED | IMPLEMENTED | 12 | `SpacedRepetitionPolicy` | Architecture review |
| LRN-007 | Manual learned mark | APPROVED | IMPLEMENTED | 12 | `words.learned_at` | `LearningIT` |
| LRN-008 | Suggest learned after 5 distinct local correct days | APPROVED | IMPLEMENTED | 12 | `learning_objective_days` | `LearningIT` |
| LRN-009 | Suggestion does not auto-change learned state | APPROVED | IMPLEMENTED | 12 | suggestion flag only | `LearningIT` |
| LRN-010 | Learned words excluded from active study | APPROVED | IMPLEMENTED | 12 | eligibility SQL | `LearningIT` |
| LRN-011 | MCQ: 1 correct + 3 same-pair distractors, no AI | APPROVED | NOT_IMPLEMENTED | 13/14 | none | Question tests |
| LRN-012 | Backend evaluates answers | APPROVED | NOT_IMPLEMENTED | 13 | none | Answer ITs |
| LRN-013 | Do not expose correct answer before online submit | APPROVED | NOT_IMPLEMENTED | 13 | none | API contract tests |
| CHL-001 | Challenge available at 20 eligible entries | APPROVED | NOT_IMPLEMENTED | 13 | none | Eligibility tests |
| CHL-002 | Free challenge target 10 | APPROVED | NOT_IMPLEMENTED | 13 | none | Challenge tests |
| CHL-003 | Premium targets 5/10/15/20/30, default 10 | APPROVED | NOT_IMPLEMENTED | 13 | none | Challenge tests |
| CHL-004 | Challenge resets on local calendar day | APPROVED | NOT_IMPLEMENTED | 13 | usage dates | Clock tests |
| CHL-005 | Incorrect answers do not reduce progress | APPROVED | NOT_IMPLEMENTED | 13 | none | Scoring tests |
| CHL-006 | Flashcard self-assessment does not contribute | APPROVED | NOT_IMPLEMENTED | 13 | none | Scoring tests |
| CHL-007 | Correct notification and challenge answers contribute | APPROVED | NOT_IMPLEMENTED | 13/14 | none | Scoring tests |
| CHL-008 | Logical question contributes at most once | APPROVED | NOT_IMPLEMENTED | 13 | none | Idempotency tests |
| CHL-009 | Completion unlocks restricted apps for the local day | APPROVED | NOT_IMPLEMENTED | 13/16 | none | Integration tests |
| CHL-010 | Notification quota separate from challenge | APPROVED | NOT_IMPLEMENTED | 13/14 | reminder quota | Quota tests |
| CHL-011 | Do not permanently block apps if questions cannot be generated | APPROVED | NOT_IMPLEMENTED | 13/16 | none | Eligibility tests |
| CHL-012 | Challenge unlock counts learned accessible entries; study pool still excludes learned words | PROPOSED | NOT_IMPLEMENTED | 13 | none | Eligibility tests after confirmation |
| NTF-001 | Recurring daily study settings | APPROVED | NOT_IMPLEMENTED | 14 | client plans | Settings ITs |
| NTF-002 | No weekly/holiday/bootcamp/weekend modes | APPROVED | NOT_IMPLEMENTED | 14 | none | Scope review |
| NTF-003 | Backend owns schedule, selection, usage, evaluation | APPROVED | PARTIAL | 14 | `PlanService` | Architecture tests |
| NTF-004 | Free: 10 new scheduled questions per local day | APPROVED | PARTIAL | 14 | reminder quota 10 | Quota ITs |
| NTF-005 | Premium: no commercial daily question quota | APPROVED | PARTIAL | 14 | premium bypass | Quota ITs |
| NTF-006 | Spring Scheduler + PostgreSQL SKIP LOCKED | APPROVED | NOT_IMPLEMENTED | 14 | none | Scheduler ITs |
| NTF-007 | MockNotificationProvider initially | APPROVED | NOT_IMPLEMENTED | 14 | none | Test profile |
| NTF-008 | FCM in a future integration | APPROVED | NOT_IMPLEMENTED | later | none | Provider tests |
| NTF-009 | No RabbitMQ, Kafka, or Quartz initially | APPROVED | IMPLEMENTED | current | pom.xml | Dependency review |
| NTF-010 | NORMAL and PERSISTENT modes | APPROVED | NOT_IMPLEMENTED | 14 | none | Settings tests |
| NTF-011 | Persistent mode Premium-only | APPROVED | NOT_IMPLEMENTED | 14 | none | Entitlement tests |
| NTF-012 | LIGHT/NORMAL/INTENSIVE reminder presets | APPROVED | NOT_IMPLEMENTED | 14 | none | Reminder tests |
| NTF-013 | Reminders do not consume extra daily quota | APPROVED | NOT_IMPLEMENTED | 14 | none | Quota ITs |
| NTF-014 | No reminders outside working hours | APPROVED | NOT_IMPLEMENTED | 14 | none | Scheduler tests |
| NTF-015 | No exactly-once push delivery promise | APPROVED | NOT_IMPLEMENTED | 14 | none | Design review |
| OFF-001 | Offline learning Premium-only | APPROVED | NOT_IMPLEMENTED | 15 | none | Entitlement tests |
| OFF-002 | Offline auth 7/30/90 days by product | APPROVED | NOT_IMPLEMENTED | 15 | none | Authorization tests |
| OFF-003 | Offline auth cannot exceed entitlement validity | APPROVED | NOT_IMPLEMENTED | 15 | none | Authorization tests |
| OFF-004 | Backend remains online source of truth | APPROVED | NOT_IMPLEMENTED | 15 | none | Sync tests |
| OFF-005 | Do not silently discard offline answers on expiry | APPROVED | NOT_IMPLEMENTED | 15 | none | Sync tests |
| RST-001 | Optional user-authorized restriction | APPROVED | NOT_IMPLEMENTED | 16 | none | Consent tests |
| RST-002 | Free 1 app, Premium 3 apps | APPROVED | NOT_IMPLEMENTED | 16 | none | Entitlement tests |
| RST-003 | Explicit user authorization | APPROVED | NOT_IMPLEMENTED | 16 | none | Consent tests |
| RST-004 | Disable path and emergency access | APPROVED | NOT_IMPLEMENTED | 16 | none | Safety review |
| RST-005 | Tied to Daily Challenge eligibility | APPROVED | NOT_IMPLEMENTED | 16 | none | Integration tests |
| RST-006 | Never restrict emergency or critical functions | APPROVED | NOT_IMPLEMENTED | 16 | none | Safety review |
| RST-007 | Backend cannot directly block mobile apps | APPROVED | NOT_IMPLEMENTED | 16 | none | Architecture review |
| RST-008 | Native prototype required | APPROVED | NOT_IMPLEMENTED | 16 | none | Feasibility report |

## Counts

| Prefix | Active IDs | Including SUPERSEDED / PROPOSED |
|---|---:|---:|
| MEM | 10 APPROVED + 1 SUPERSEDED | 11 |
| SUB | 22 | 22 |
| DEV | 10 | 10 |
| VOC | 18 | 18 |
| AI | 11 | 11 |
| LRN | 13 | 13 |
| CHL | 11 APPROVED + 1 PROPOSED | 12 |
| NTF | 15 | 15 |
| OFF | 5 | 5 |
| RST | 8 | 8 |
| Total rows |  | 125 |

MEM-008 remains reserved as a SUPERSEDED identifier. It must not be reused for an unrelated requirement.
