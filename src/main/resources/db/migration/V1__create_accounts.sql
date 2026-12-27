create table accounts (
    id uuid not null default gen_random_uuid(),
    email varchar(254) not null,
    password_hash text not null,
    time_zone text not null,
    premium boolean not null default false,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_accounts primary key (id),
    constraint uq_accounts_email unique (email),
    constraint ck_accounts_email_not_blank check (char_length(btrim(email)) > 0)
);
