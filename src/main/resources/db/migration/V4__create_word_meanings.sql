create table word_meanings (
    word_id uuid not null,
    position integer not null,
    meaning varchar(300) not null,
    constraint pk_word_meanings primary key (word_id, position),
    constraint fk_word_meanings_word
        foreign key (word_id) references words (id) on delete cascade,
    constraint ck_word_meanings_position check (position >= 0),
    constraint ck_word_meanings_not_blank check (char_length(btrim(meaning)) > 0)
);
