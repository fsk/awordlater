alter table words
    add column normalized_word varchar(150),
    add column source_language varchar(35),
    add column target_language varchar(35),
    add column deleted_at timestamptz;

alter table words
    add constraint ck_words_language_pair
        check (
            (source_language is null and target_language is null)
            or (
                source_language is not null
                and target_language is not null
                and char_length(btrim(source_language)) > 0
                and char_length(btrim(target_language)) > 0
            )
        );

alter table words
    add constraint ck_words_normalized_word
        check (
            normalized_word is null
            or char_length(btrim(normalized_word)) > 0
        );

create unique index uq_words_owner_normalized_pair
    on words (owner_id, normalized_word, source_language, target_language)
    where normalized_word is not null
      and source_language is not null
      and target_language is not null;

create index idx_words_owner_deleted_updated
    on words (owner_id, deleted_at, updated_at desc);

create index idx_words_deleted_at
    on words (deleted_at)
    where deleted_at is not null;

create table word_senses (
    id uuid not null default gen_random_uuid(),
    word_id uuid not null,
    meaning varchar(300) not null,
    position integer not null,
    constraint pk_word_senses primary key (id),
    constraint uq_word_senses_word_position unique (word_id, position),
    constraint fk_word_senses_word
        foreign key (word_id) references words (id) on delete cascade,
    constraint ck_word_senses_position check (position >= 0),
    constraint ck_word_senses_meaning_not_blank check (char_length(btrim(meaning)) > 0)
);

create table word_lexical_relations (
    id uuid not null default gen_random_uuid(),
    sense_id uuid not null,
    relation_type varchar(16) not null,
    language_side varchar(16) not null,
    text varchar(150) not null,
    position integer not null,
    constraint pk_word_lexical_relations primary key (id),
    constraint uq_word_lexical_relations_sense_slot
        unique (sense_id, relation_type, language_side, position),
    constraint fk_word_lexical_relations_sense
        foreign key (sense_id) references word_senses (id) on delete cascade,
    constraint ck_word_lexical_relations_type
        check (relation_type in ('SYNONYM', 'ANTONYM')),
    constraint ck_word_lexical_relations_side
        check (language_side in ('SOURCE', 'TARGET')),
    constraint ck_word_lexical_relations_position check (position >= 0),
    constraint ck_word_lexical_relations_text_not_blank
        check (char_length(btrim(text)) > 0)
);

create table word_examples (
    id uuid not null default gen_random_uuid(),
    sense_id uuid not null,
    sentence varchar(500) not null,
    translation varchar(500),
    position integer not null,
    constraint pk_word_examples primary key (id),
    constraint uq_word_examples_sense_position unique (sense_id, position),
    constraint fk_word_examples_sense
        foreign key (sense_id) references word_senses (id) on delete cascade,
    constraint ck_word_examples_position check (position >= 0),
    constraint ck_word_examples_sentence_not_blank
        check (char_length(btrim(sentence)) > 0)
);

create table account_language_pairs (
    owner_id uuid not null,
    source_language varchar(35),
    target_language varchar(35),
    selection_required boolean not null default false,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_account_language_pairs primary key (owner_id),
    constraint fk_account_language_pairs_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_account_language_pairs_pair
        check (
            (source_language is null and target_language is null)
            or (
                source_language is not null
                and target_language is not null
            )
        )
);

insert into word_senses (id, word_id, meaning, position)
select gen_random_uuid(), word_id, meaning, position
from word_meanings;
