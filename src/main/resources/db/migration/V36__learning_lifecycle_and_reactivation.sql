alter table words
  add column learning_revision bigint not null default 0,
  add column eligibility_revision bigint not null default 0;

alter table words
  add constraint ck_words_learning_revision check (learning_revision >= 0),
  add constraint ck_words_eligibility_revision check (eligibility_revision >= 0);

create table word_eligibility_state (
    owner_id uuid not null,
    revision bigint not null,
    constraint pk_word_eligibility_state primary key (owner_id),
    constraint fk_word_eligibility_state_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_word_eligibility_state_revision check (revision >= 0)
);

insert into word_eligibility_state(owner_id, revision)
select id, 1
from accounts;

update words
set eligibility_revision = 1
where eligibility_revision = 0;

create index idx_words_owner_eligibility_revision
  on words (owner_id, eligibility_revision, id);

alter table learning_study_rounds
  add column synced_eligibility_revision bigint not null default 0;

alter table learning_study_rounds
  add constraint ck_learning_study_rounds_synced_eligibility
    check (synced_eligibility_revision >= 0);

alter table learning_progress
  add column reactivation_pending boolean not null default false;

alter table learning_progress
  drop constraint ck_learning_progress_scheduled_kind;

alter table learning_progress
  add constraint ck_learning_progress_scheduled_kind
    check (
      scheduled_kind is null
      or scheduled_kind in ('FAILED_RETRY', 'REVIEW', 'REACTIVATION')
    );

alter table learning_progress
  add constraint ck_learning_progress_reactivation
    check (
      reactivation_pending = false
      or scheduled_kind = 'REACTIVATION'
    );

update learning_progress p
set reactivation_pending = true,
    scheduled_kind = 'REACTIVATION',
    next_review_at = null
from words w
where w.id = p.word_id
  and w.owner_id = p.owner_id
  and w.learned_at is null
  and (p.next_review_at is null or p.scheduled_kind is null);

insert into learning_progress(
    word_id, owner_id, recall_level, remembered_count, not_remembered_count,
    last_studied_at, last_outcome, next_review_at, algorithm_version, scheduled_kind,
    reactivation_pending, created_at, updated_at, version)
select
    w.id,
    w.owner_id,
    0,
    0,
    0,
    null,
    null,
    null,
    '1',
    'REACTIVATION',
    true,
    coalesce(w.updated_at, w.created_at),
    coalesce(w.updated_at, w.created_at),
    0
from words w
where w.learned_at is null
  and w.deleted_at is null
  and exists (
    select 1 from learning_retention r
    where r.word_id = w.id
  )
  and not exists (
    select 1 from learning_progress p
    where p.word_id = w.id
  );
