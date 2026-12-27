-- Drop legacy keys and JSONB columns after verified data copy. Apply final constraints.

alter table sessions drop constraint sessions_pkey;
alter table sessions drop constraint sessions_owner_fkey;
alter table sessions drop column digest;
alter table sessions drop column owner;
alter table sessions drop column expires;
alter table sessions alter column id set not null;
alter table sessions alter column token_digest set not null;
alter table sessions alter column owner_id set not null;
alter table sessions alter column expires_at set not null;
alter table sessions alter column created_at set not null;
alter table sessions alter column updated_at set not null;
alter table sessions add constraint pk_sessions primary key (id);
alter table sessions add constraint uq_sessions_token_digest unique (token_digest);
alter table sessions add constraint fk_sessions_owner
    foreign key (owner_id) references accounts (id) on delete cascade;

alter table words drop constraint words_owner_fkey;
drop index if exists words_owner;
alter table words drop column owner;
alter table words drop column content;
alter table words drop column updated;
alter table words alter column owner_id set not null;
alter table words alter column word set not null;
alter table words alter column synonyms_specified set not null;
alter table words alter column created_at set not null;
alter table words alter column updated_at set not null;
alter table words alter column version set not null;
alter table words add constraint fk_words_owner
    foreign key (owner_id) references accounts (id) on delete cascade;
alter table words add constraint ck_words_word_not_blank check (char_length(btrim(word)) > 0);
alter table word_meanings add constraint fk_word_meanings_word
    foreign key (word_id) references words (id) on delete cascade;
alter table word_meanings add constraint ck_word_meanings_position check (position >= 0);
alter table word_meanings add constraint ck_word_meanings_not_blank check (char_length(btrim(meaning)) > 0);
alter table word_synonyms add constraint fk_word_synonyms_word
    foreign key (word_id) references words (id) on delete cascade;
alter table word_synonyms add constraint ck_word_synonyms_position check (position >= 0);
alter table word_synonyms add constraint ck_word_synonyms_not_blank check (char_length(btrim(synonym)) > 0);
create index idx_words_owner_updated on words (owner_id, updated_at desc);

alter table plan_events add constraint uq_plan_events_plan_position unique (plan_id, position);
alter table plan_events add constraint ck_plan_events_position check (position >= 0);

alter table plans drop constraint plans_pkey;
alter table plans drop constraint plans_owner_fkey;
alter table plans drop column owner;
alter table plans drop column id;
alter table plans drop column request;
alter table plans drop column events;
alter table plans rename column technical_id to id;
alter table plans alter column id set not null;
alter table plans alter column owner_id set not null;
alter table plans alter column client_plan_id set not null;
alter table plans alter column start_at set not null;
alter table plans alter column minutes set not null;
alter table plans alter column reminder_count set not null;
alter table plans alter column created_at set not null;
alter table plans alter column updated_at set not null;
alter table plans add constraint pk_plans primary key (id);
alter table plans add constraint uq_plans_owner_client_plan unique (owner_id, client_plan_id);
alter table plans add constraint fk_plans_owner
    foreign key (owner_id) references accounts (id) on delete cascade;
alter table plans add constraint ck_plans_minutes check (minutes between 1 and 1440);
alter table plans add constraint ck_plans_reminder_count check (reminder_count between 1 and 1440);
alter table plans add constraint ck_plans_count_lte_minutes check (reminder_count <= minutes);
alter table plan_events add constraint fk_plan_events_plan
    foreign key (plan_id) references plans (id) on delete cascade;

alter table usage_daily drop constraint usage_daily_pkey;
alter table usage_daily drop constraint usage_daily_owner_fkey;
alter table usage_daily drop column owner;
alter table usage_daily drop column day;
alter table usage_daily drop column additions;
alter table usage_daily drop column reminders;
alter table usage_daily alter column id set not null;
alter table usage_daily alter column owner_id set not null;
alter table usage_daily alter column usage_date set not null;
alter table usage_daily alter column addition_count set not null;
alter table usage_daily alter column reminder_count set not null;
alter table usage_daily alter column created_at set not null;
alter table usage_daily alter column updated_at set not null;
alter table usage_daily add constraint pk_usage_daily primary key (id);
alter table usage_daily add constraint uq_usage_daily_owner_date unique (owner_id, usage_date);
alter table usage_daily add constraint fk_usage_daily_owner
    foreign key (owner_id) references accounts (id) on delete cascade;
alter table usage_daily add constraint ck_usage_daily_addition_count check (addition_count >= 0);
alter table usage_daily add constraint ck_usage_daily_reminder_count check (reminder_count >= 0);

alter table accounts drop constraint accounts_email_key;
alter table accounts alter column created_at set not null;
alter table accounts alter column updated_at set not null;
alter table accounts alter column version set not null;
alter table accounts alter column email type varchar(254);
alter table accounts add constraint uq_accounts_email unique (email);
alter table accounts add constraint ck_accounts_email_not_blank check (char_length(btrim(email)) > 0);

alter table accounts rename constraint accounts_pkey to pk_accounts;

drop table if exists databasechangeloglock;
drop table if exists databasechangelog;
