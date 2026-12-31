create table devices (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    installation_id uuid not null,
    credential_digest text not null,
    display_name varchar(80) not null,
    platform varchar(16) not null,
    notifications_enabled boolean not null default true,
    registered_at timestamptz not null,
    last_seen_at timestamptz not null,
    revoked_at timestamptz,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_devices primary key (id),
    constraint uq_devices_owner_id unique (owner_id, id),
    constraint fk_devices_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_devices_platform
        check (platform in ('IOS', 'ANDROID')),
    constraint ck_devices_display_name
        check (
            char_length(btrim(display_name)) > 0
            and char_length(display_name) <= 80
        ),
    constraint ck_devices_credential_digest
        check (credential_digest ~ '^[0-9a-f]{64}$'),
    constraint ck_devices_revoked_after_registered
        check (revoked_at is null or revoked_at >= registered_at)
);

create unique index uq_devices_owner_active_installation
    on devices (owner_id, installation_id)
    where revoked_at is null;

create index idx_devices_owner_revoked
    on devices (owner_id, revoked_at);

alter table sessions
    add column device_id uuid;

alter table sessions
    add constraint fk_sessions_owner_device
        foreign key (owner_id, device_id)
        references devices (owner_id, id)
        on delete restrict;

create index idx_sessions_device_id
    on sessions (device_id)
    where device_id is not null;

create table device_selection_tokens (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    token_digest text not null,
    installation_id uuid not null,
    display_name varchar(80) not null,
    platform varchar(16) not null,
    expires_at timestamptz not null,
    consumed_at timestamptz,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_device_selection_tokens primary key (id),
    constraint uq_device_selection_tokens_digest unique (token_digest),
    constraint fk_device_selection_tokens_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_device_selection_tokens_digest
        check (token_digest ~ '^[0-9a-f]{64}$'),
    constraint ck_device_selection_tokens_platform
        check (platform in ('IOS', 'ANDROID')),
    constraint ck_device_selection_tokens_display_name
        check (
            char_length(btrim(display_name)) > 0
            and char_length(display_name) <= 80
        )
);

create index idx_device_selection_tokens_owner
    on device_selection_tokens (owner_id, expires_at);
