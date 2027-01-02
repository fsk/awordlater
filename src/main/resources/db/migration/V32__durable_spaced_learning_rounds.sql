create table learning_study_rounds (
    owner_id uuid not null,
    mode varchar(32) not null,
    round_id uuid not null,
    started_at timestamptz not null,
    synced_at timestamptz not null,
    previous_word_id uuid,
    constraint pk_learning_study_rounds primary key (owner_id, mode),
    constraint fk_learning_study_rounds_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint uq_learning_study_rounds_round unique (round_id),
    constraint uq_learning_study_rounds_owner_round unique (owner_id, round_id),
    constraint ck_learning_study_rounds_mode
        check (mode in ('RANDOM', 'SPACED_REPETITION'))
);

create table learning_study_round_words (
    round_id uuid not null,
    owner_id uuid not null,
    word_id uuid not null,
    selection_key bigint not null,
    selected_at timestamptz,
    constraint pk_learning_study_round_words primary key (round_id, word_id),
    constraint fk_learning_study_round_words_owner_round
        foreign key (owner_id, round_id)
        references learning_study_rounds (owner_id, round_id)
        on delete cascade,
    constraint fk_learning_study_round_words_owner_word
        foreign key (owner_id, word_id) references words (owner_id, id) on delete cascade
);

create index idx_learning_study_round_words_pick
  on learning_study_round_words (round_id, selected_at, selection_key, word_id);

insert into learning_study_rounds(
    owner_id, mode, round_id, started_at, synced_at, previous_word_id)
select owner_id, 'RANDOM', cycle_id, started_at, started_at, previous_word_id
from learning_random_cycles;

insert into learning_study_round_words(
    round_id, owner_id, word_id, selection_key, selected_at)
select cycle_id, owner_id, word_id, selection_key, selected_at
from learning_random_cycle_words;

drop table learning_random_cycle_words;
drop table learning_random_cycles;
