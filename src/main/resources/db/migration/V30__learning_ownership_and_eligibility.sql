alter table words
  add constraint uq_words_owner_id unique (owner_id, id);

alter table words
  add column eligibility_changed_at timestamptz not null default now();

create index idx_words_owner_eligibility_changed
  on words (owner_id, eligibility_changed_at, id);

alter table learning_progress
  add column scheduled_kind varchar(32);

update learning_progress
set scheduled_kind = case
  when last_outcome = 'NOT_REMEMBERED' then 'FAILED_RETRY'
  when next_review_at is not null then 'REVIEW'
  else null
end;

alter table learning_progress
  add constraint ck_learning_progress_scheduled_kind
    check (
      scheduled_kind is null
      or scheduled_kind in ('FAILED_RETRY', 'REVIEW')
    );

alter table learning_progress
  drop constraint fk_learning_progress_word;

alter table learning_progress
  add constraint fk_learning_progress_owner_word
    foreign key (owner_id, word_id) references words (owner_id, id) on delete cascade;

alter table learning_interactions
  drop constraint fk_learning_interactions_word;

alter table learning_interactions
  add constraint fk_learning_interactions_owner_word
    foreign key (owner_id, word_id) references words (owner_id, id) on delete cascade;

alter table learning_history
  drop constraint fk_learning_history_word;

alter table learning_history
  add constraint fk_learning_history_owner_word
    foreign key (owner_id, word_id) references words (owner_id, id) on delete cascade;

alter table learning_random_cycle_words
  drop constraint fk_learning_random_cycle_words_word;

alter table learning_random_cycle_words
  add constraint fk_learning_random_cycle_words_owner_word
    foreign key (owner_id, word_id) references words (owner_id, id) on delete cascade;

alter table learning_objective_days
  drop constraint fk_learning_objective_days_word;

alter table learning_objective_days
  add constraint fk_learning_objective_days_owner_word
    foreign key (owner_id, word_id) references words (owner_id, id) on delete cascade;

alter table learning_random_cycles
  add constraint uq_learning_random_cycles_owner_cycle unique (owner_id, cycle_id);

alter table learning_random_cycle_words
  drop constraint fk_learning_random_cycle_words_cycle;

alter table learning_random_cycle_words
  add constraint fk_learning_random_cycle_words_owner_cycle
    foreign key (owner_id, cycle_id)
    references learning_random_cycles (owner_id, cycle_id)
    on delete cascade;

create index idx_learning_progress_owner_failed_due
  on learning_progress (owner_id, next_review_at, word_id)
  where scheduled_kind = 'FAILED_RETRY';
