create table learning_selection_state (
    owner_id uuid not null,
    profile varchar(32) not null,
    current_failed integer not null,
    current_review integer not null,
    current_new integer not null,
    current_retention integer not null,
    recent_assessment_count integer not null,
    recent_success_count integer not null,
    selection_algorithm_version varchar(16) not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_learning_selection_state primary key (owner_id),
    constraint fk_learning_selection_state_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_learning_selection_state_profile
        check (
          profile in (
            'NEW_USER',
            'NORMAL',
            'HIGH_FAILURE',
            'REVIEW_BACKLOG',
            'HIGH_SUCCESS'
          )
        ),
    constraint ck_learning_selection_state_recent_counts
        check (
          recent_assessment_count >= 0
          and recent_success_count >= 0
          and recent_success_count <= recent_assessment_count
        )
);

create index idx_learning_history_owner_self_occurred
  on learning_history (owner_id, occurred_at desc, id)
  where outcome_source = 'SELF_ASSESSMENT';
