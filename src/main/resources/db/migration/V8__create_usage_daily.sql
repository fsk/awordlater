create table usage_daily (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    usage_date date not null,
    addition_count integer not null,
    reminder_count integer not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_usage_daily primary key (id),
    constraint uq_usage_daily_owner_date unique (owner_id, usage_date),
    constraint fk_usage_daily_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_usage_daily_addition_count check (addition_count >= 0),
    constraint ck_usage_daily_reminder_count check (reminder_count >= 0)
);
