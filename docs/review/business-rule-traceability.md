# Business rule traceability

Approved free limits remain 10 daily word additions and 10 daily reminders. Premium bypasses the free cap and still records usage. No subscription or payment behavior is implemented.

| Rule | Production class / method | Database constraint | Automated test | Status | Limitation |
|---|---|---|---|---|---|
| Register with normalized lowercase email | `AccountService.register`, `CredentialsRequest.normalizedEmail` | `uq_accounts_email`, `ck_accounts_email_not_blank` | `ApiContractTest`, `ConcurrentRegistrationIT`, `BusinessRulesIT` | Verified | Email verification is not implemented |
| Duplicate email returns 409 | `AccountService.register`, `PersistenceExceptionClassifier` | `uq_accounts_email` | `ApiErrorContractIT`, `ConcurrentRegistrationIT` | Verified | |
| Password stored only as BCrypt hash | `AccountService.register`, `SecurityConfig` | `accounts.password_hash` | `AccountMapperTest`, `LoggingPrivacyIT` | Verified | |
| Login failure is indistinguishable 401 | `AccountService.login` | none | `BusinessRulesIT`, `ApiErrorContractIT` | Verified | No lockout or rate limit |
| Logout deletes the presented session digest | `AccountService.logout` | `uq_sessions_token_digest` | `smoke.py`, `SessionAuthenticationIT` | Verified | |
| Session expires after configured TTL | `SessionAccountLookup`, `SessionRepository.findActiveAccount` | `sessions.expires_at` | `SessionAuthenticationIT` | Verified | Expired rows are not purged automatically |
| Raw session token is never persisted | `TokenService.digest`, `AccountService.issueToken` | `sessions.token_digest` | `SessionMapperTest`, `LoggingPrivacyIT` | Verified | |
| Word create/list/edit/delete | `WordService` | `fk_words_owner`, `ck_words_word_not_blank` | `ApiContractTest`, `AccountIsolationIT`, `WordListingIT` | Verified | No pagination |
| Ordered meanings and synonyms | `WordEntity.updateContent` | `pk_word_meanings`, `pk_word_synonyms` | `WordMapperTest`, `PersistenceIT` | Verified | Duplicate collection entries are stored as given |
| `synonyms: null` stays distinct from `[]` | `WordEntity`, `synonyms_specified` | `words.synonyms_specified` | `WordMapperTest`, `ApiContractTest` | Verified | |
| Ownership mismatch is 404 | `WordService.edit/remove` | owner filters | `AccountIsolationIT`, `smoke.py` | Verified | |
| Plan window, duration, and count | `PlanService.isSchedulable`, `PlanRequest` | `ck_plans_minutes`, `ck_plans_reminder_count`, `ck_plans_count_lte_minutes` | `PlanScheduleRulesTest`, `BusinessRulesIT` | Verified | |
| Reminder shuffle and repetition | `ReminderPlanner.plan` | none | `ReminderPlannerTest` | Verified | Production uses `ThreadLocalRandom`; tests inject a seeded generator |
| Client plan id uniqueness and replay | `PlanService.createOrReplay` | `uq_plans_owner_client_plan` | `BusinessRulesIT`, `smoke.py` | Verified | |
| Plan events keep historical word ids | `PlanEventEntity.wordId` | no FK to `words.id` | `PersistenceIT`, `WordIdProjectionIT` | Verified | |
| Event order | `PlanEntity.addEvent`, `@OrderBy position` | `uq_plan_events_plan_position` | `PlanMapperTest`, `PlanInsertBatchingIT` | Verified | |
| Free daily addition limit 10 | `UsageService.chargeWordAddition` | `ck_usage_daily_addition_count` plus upsert predicate | `UsageQuotaIT`, `UsageConcurrencyIT`, `smoke.py` | Verified | |
| Free daily reminder limit 10 | `UsageService.chargeReminders` | `ck_usage_daily_reminder_count` plus upsert predicate | `UsageQuotaIT`, `UsageConcurrencyIT` | Verified | |
| Addition and reminder quotas are independent | native upsert in `UsageDailyRepository.charge` | `uq_usage_daily_owner_date` | `UsageQuotaIT` | Verified | |
| Premium bypasses the free cap and still records usage | `UsageService` resolves `EntitlementService`, then `UsageDailyRepository.charge` | same upsert | `UsageQuotaIT.premiumChargesMayExceedFreeLimit` | Verified | Premium comes from paid coverage |
| User-local calendar dates | `UsageService.currentUsageDate`, `ReminderPlanner` | `usage_daily.usage_date` | `UsageDateTest`, `ReminderPlannerTest` | Verified | |
| Atomic upsert and complete rollback | `UsageService`, service transactions | upsert + FK cascades | `UsageRollbackIT`, `RegistrationRollbackIT` | Verified | |
| Multi-day reminder allocation | `ReminderPlanner.remindersByDay`, `UsageService.chargeReminders` | one row per owner/date | `UsageConcurrencyIT`, `ReminderPlannerTest` | Verified | |
