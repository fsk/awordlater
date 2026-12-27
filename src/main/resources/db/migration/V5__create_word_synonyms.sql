create table word_synonyms (
    word_id uuid not null,
    position integer not null,
    synonym varchar(150) not null,
    constraint pk_word_synonyms primary key (word_id, position),
    constraint fk_word_synonyms_word
        foreign key (word_id) references words (id) on delete cascade,
    constraint ck_word_synonyms_position check (position >= 0),
    constraint ck_word_synonyms_not_blank check (char_length(btrim(synonym)) > 0)
);
