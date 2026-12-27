create table words (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    word varchar(150) not null,
    language varchar(60),
    synonyms_specified boolean not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    version bigint not null,
    constraint pk_words primary key (id),
    constraint fk_words_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_words_word_not_blank check (char_length(btrim(word)) > 0)
);
