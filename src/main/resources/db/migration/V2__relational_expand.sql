-- Add relational columns and tables while legacy JSONB columns still exist.

alter table accounts rename column zone to time_zone;
alter table accounts add column created_at timestamptz;
alter table accounts add column updated_at timestamptz;
alter table accounts add column version bigint;

alter table sessions add column id uuid;
alter table sessions add column token_digest text;
alter table sessions add column owner_id uuid;
alter table sessions add column expires_at timestamptz;
alter table sessions add column created_at timestamptz;
alter table sessions add column updated_at timestamptz;

alter table words add column owner_id uuid;
alter table words add column word varchar(150);
alter table words add column language varchar(60);
alter table words add column synonyms_specified boolean;
alter table words add column created_at timestamptz;
alter table words add column updated_at timestamptz;
alter table words add column version bigint;

create table word_meanings (
    word_id uuid not null,
    position integer not null,
    meaning varchar(300) not null,
    constraint pk_word_meanings primary key (word_id, position)
);

create table word_synonyms (
    word_id uuid not null,
    position integer not null,
    synonym varchar(150) not null,
    constraint pk_word_synonyms primary key (word_id, position)
);

alter table plans add column technical_id uuid;
alter table plans add column owner_id uuid;
alter table plans add column client_plan_id uuid;
alter table plans add column start_at timestamptz;
alter table plans add column minutes integer;
alter table plans add column reminder_count integer;
alter table plans add column created_at timestamptz;
alter table plans add column updated_at timestamptz;

create table plan_events (
    id uuid not null,
    plan_id uuid not null,
    word_id uuid not null,
    scheduled_at timestamptz not null,
    position integer not null,
    constraint pk_plan_events primary key (id)
);

alter table usage_daily add column id uuid;
alter table usage_daily add column owner_id uuid;
alter table usage_daily add column usage_date date;
alter table usage_daily add column addition_count integer;
alter table usage_daily add column reminder_count integer;
alter table usage_daily add column created_at timestamptz;
alter table usage_daily add column updated_at timestamptz;
