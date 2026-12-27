create table plan_events (
    id uuid not null default gen_random_uuid(),
    plan_id uuid not null,
    word_id uuid not null,
    scheduled_at timestamptz not null,
    position integer not null,
    constraint pk_plan_events primary key (id),
    constraint uq_plan_events_plan_position unique (plan_id, position),
    constraint fk_plan_events_plan
        foreign key (plan_id) references plans (id) on delete cascade,
    constraint ck_plan_events_position check (position >= 0)
);
