create table sessions (
    id uuid not null default gen_random_uuid(),
    token_digest text not null,
    owner_id uuid not null,
    expires_at timestamptz not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_sessions primary key (id),
    constraint uq_sessions_token_digest unique (token_digest),
    constraint fk_sessions_owner
        foreign key (owner_id) references accounts (id) on delete cascade
);
