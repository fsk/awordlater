alter table words
  add column learned_at timestamptz;

create index idx_words_owner_learned_active
  on words (owner_id, learned_at)
  where deleted_at is null;

create table learning_progress (
    word_id uuid not null,
    owner_id uuid not null,
    recall_level integer not null,
    remembered_count integer not null,
    not_remembered_count integer not null,
    last_studied_at timestamptz,
    last_outcome varchar(32),
    next_review_at timestamptz,
    algorithm_version varchar(16) not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_learning_progress primary key (word_id),
    constraint fk_learning_progress_word
        foreign key (word_id) references words (id) on delete cascade,
    constraint fk_learning_progress_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_learning_progress_recall_level
        check (recall_level >= 0 and recall_level <= 7),
    constraint ck_learning_progress_remembered_count check (remembered_count >= 0),
    constraint ck_learning_progress_not_remembered_count check (not_remembered_count >= 0),
    constraint ck_learning_progress_last_outcome
        check (last_outcome is null or last_outcome in ('REMEMBERED', 'NOT_REMEMBERED'))
);

create index idx_learning_progress_owner_due
  on learning_progress (owner_id, next_review_at, word_id);

create table learning_interactions (
    id uuid not null,
    owner_id uuid not null,
    request_id uuid not null,
    word_id uuid not null,
    mode varchar(32) not null,
    delivered_at timestamptz not null,
    assessed_at timestamptz,
    assessment varchar(32),
    constraint pk_learning_interactions primary key (id),
    constraint fk_learning_interactions_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint fk_learning_interactions_word
        foreign key (word_id) references words (id) on delete cascade,
    constraint uq_learning_interactions_owner_request unique (owner_id, request_id),
    constraint ck_learning_interactions_mode
        check (mode in ('RANDOM', 'SPACED_REPETITION')),
    constraint ck_learning_interactions_assessment
        check (assessment is null or assessment in ('REMEMBERED', 'NOT_REMEMBERED'))
);

create index idx_learning_interactions_owner_delivered
  on learning_interactions (owner_id, delivered_at desc, id);

create table learning_history (
    id uuid not null,
    owner_id uuid not null,
    word_id uuid not null,
    interaction_id uuid,
    mode varchar(32) not null,
    outcome varchar(32) not null,
    outcome_source varchar(32) not null,
    occurred_at timestamptz not null,
    local_date date not null,
    content_revision bigint,
    constraint pk_learning_history primary key (id),
    constraint fk_learning_history_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint fk_learning_history_word
        foreign key (word_id) references words (id) on delete cascade,
    constraint fk_learning_history_interaction
        foreign key (interaction_id) references learning_interactions (id) on delete set null,
    constraint uq_learning_history_interaction unique (interaction_id),
    constraint ck_learning_history_mode
        check (mode in ('RANDOM', 'SPACED_REPETITION', 'OBJECTIVE')),
    constraint ck_learning_history_outcome
        check (outcome in ('REMEMBERED', 'NOT_REMEMBERED', 'OBJECTIVE_CORRECT')),
    constraint ck_learning_history_source
        check (outcome_source in ('SELF_ASSESSMENT', 'OBJECTIVE'))
);

create index idx_learning_history_owner_occurred
  on learning_history (owner_id, occurred_at desc, id);

create table learning_random_cycles (
    owner_id uuid not null,
    cycle_id uuid not null,
    started_at timestamptz not null,
    previous_word_id uuid,
    constraint pk_learning_random_cycles primary key (owner_id),
    constraint fk_learning_random_cycles_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint uq_learning_random_cycles_cycle unique (cycle_id)
);

create table learning_random_cycle_words (
    cycle_id uuid not null,
    owner_id uuid not null,
    word_id uuid not null,
    selection_key bigint not null,
    selected_at timestamptz,
    constraint pk_learning_random_cycle_words primary key (cycle_id, word_id),
    constraint fk_learning_random_cycle_words_cycle
        foreign key (cycle_id) references learning_random_cycles (cycle_id) on delete cascade,
    constraint fk_learning_random_cycle_words_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint fk_learning_random_cycle_words_word
        foreign key (word_id) references words (id) on delete cascade
);

create index idx_learning_random_cycle_words_pick
  on learning_random_cycle_words (cycle_id, selected_at, selection_key, word_id);

create table learning_objective_days (
    owner_id uuid not null,
    word_id uuid not null,
    local_date date not null,
    recorded_at timestamptz not null,
    constraint pk_learning_objective_days primary key (owner_id, word_id, local_date),
    constraint fk_learning_objective_days_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint fk_learning_objective_days_word
        foreign key (word_id) references words (id) on delete cascade
);
