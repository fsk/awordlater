create table learning_retention (
    word_id uuid not null,
    owner_id uuid not null,
    retention_stage integer not null,
    next_retention_at timestamptz,
    last_retention_at timestamptz,
    retention_algorithm_version varchar(16) not null,
    active boolean not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_learning_retention primary key (word_id),
    constraint fk_learning_retention_owner_word
        foreign key (owner_id, word_id) references words (owner_id, id) on delete cascade,
    constraint fk_learning_retention_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_learning_retention_stage check (retention_stage >= 0)
);

create index idx_learning_retention_owner_due
  on learning_retention (owner_id, next_retention_at, word_id)
  where active = true;

insert into learning_retention(
    word_id, owner_id, retention_stage, next_retention_at, last_retention_at,
    retention_algorithm_version, active, created_at, updated_at, version)
select
    w.id,
    w.owner_id,
    0,
    w.learned_at + interval '30 days',
    null,
    '1',
    true,
    w.learned_at,
    w.learned_at,
    0
from words w
where w.learned_at is not null;
