alter table words
  add column content_revision bigint not null default 0;

alter table words
  add constraint ck_words_content_revision
    check (content_revision >= 0);
