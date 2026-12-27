-- Verified legacy schema previously applied by Liquibase changeset awordlater:1.
-- Fresh databases receive this schema first. Existing installations already have it.

create table if not exists accounts (
    id uuid primary key default gen_random_uuid(),
    email text unique not null,
    password_hash text not null,
    zone text not null,
    premium boolean not null default false
);

create table if not exists sessions (
    digest text primary key,
    owner uuid not null references accounts on delete cascade,
    expires timestamptz not null default now() + interval '30 days'
);

create table if not exists words (
    id uuid primary key default gen_random_uuid(),
    owner uuid not null references accounts on delete cascade,
    content jsonb not null,
    updated timestamptz not null default now()
);

create index if not exists words_owner on words (owner, updated);

create table if not exists usage_daily (
    owner uuid references accounts on delete cascade,
    day date,
    additions integer not null default 0,
    reminders integer not null default 0,
    primary key (owner, day)
);

create table if not exists plans (
    owner uuid references accounts on delete cascade,
    id uuid,
    request jsonb not null,
    events jsonb not null,
    primary key (owner, id)
);
