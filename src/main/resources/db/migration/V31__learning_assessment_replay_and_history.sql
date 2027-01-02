alter table learning_interactions
  add column content_revision bigint,
  add column purpose varchar(32) not null default 'STANDARD',
  add column snapshot_remembered_count integer,
  add column snapshot_not_remembered_count integer,
  add column snapshot_learned boolean,
  add column snapshot_learned_suggested boolean,
  add column snapshot_next_review_at timestamptz,
  add column snapshot_purpose varchar(32),
  add column scheduling_algorithm_version varchar(16),
  add column selection_algorithm_version varchar(16);

update learning_interactions i
set content_revision = w.content_revision
from words w
where w.id = i.word_id
  and i.content_revision is null;

alter table learning_interactions
  alter column content_revision set not null;

alter table learning_interactions
  add constraint ck_learning_interactions_purpose
    check (purpose in ('STANDARD', 'RETENTION'));

alter table learning_interactions
  add constraint ck_learning_interactions_snapshot_purpose
    check (
      snapshot_purpose is null
      or snapshot_purpose in ('STANDARD', 'RETENTION')
    );

alter table learning_interactions
  add constraint uq_learning_interactions_owner_id unique (owner_id, id);

alter table learning_history
  add column scheduling_algorithm_version varchar(16),
  add column selection_algorithm_version varchar(16),
  add column retention_algorithm_version varchar(16);

alter table learning_history
  drop constraint fk_learning_history_interaction;

alter table learning_history
  add constraint fk_learning_history_owner_interaction
    foreign key (owner_id, interaction_id)
    references learning_interactions (owner_id, id)
    on delete set null (interaction_id);

alter table learning_history
  add constraint ck_learning_history_scheduling_version
    check (
      scheduling_algorithm_version is null
      or char_length(btrim(scheduling_algorithm_version)) > 0
    );

create table learning_objective_sources (
    owner_id uuid not null,
    source_type varchar(32) not null,
    source_id uuid not null,
    word_id uuid not null,
    recorded_at timestamptz not null,
    constraint pk_learning_objective_sources primary key (owner_id, source_type, source_id),
    constraint fk_learning_objective_sources_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint fk_learning_objective_sources_owner_word
        foreign key (owner_id, word_id) references words (owner_id, id) on delete cascade,
    constraint ck_learning_objective_sources_type
        check (char_length(btrim(source_type)) > 0)
);
