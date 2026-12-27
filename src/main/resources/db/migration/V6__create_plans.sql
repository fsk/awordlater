create table plans (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    client_plan_id uuid not null,
    start_at timestamptz not null,
    minutes integer not null,
    reminder_count integer not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_plans primary key (id),
    constraint uq_plans_owner_client_plan unique (owner_id, client_plan_id),
    constraint fk_plans_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_plans_minutes check (minutes between 1 and 1440),
    constraint ck_plans_reminder_count check (reminder_count between 1 and 1440),
    constraint ck_plans_count_lte_minutes check (reminder_count <= minutes)
);
