do $$
begin
  if exists (
    select 1
    from words
    where normalized_word is null
       or source_language is null
       or target_language is null
  ) then
    raise exception
      'V22 blocked: unclassified vocabulary exists. Classify or explicitly remove those pre-production rows, then retry. Source and target languages are not invented.';
  end if;
end
$$;

drop table if exists word_meanings;
drop table if exists word_synonyms;

alter table words
  drop column if exists language,
  drop column if exists synonyms_specified;

alter table words
  alter column normalized_word set not null,
  alter column source_language set not null,
  alter column target_language set not null;

alter table words
  drop constraint if exists ck_words_language_pair,
  drop constraint if exists ck_words_normalized_word;

alter table words
  add constraint ck_words_normalized_word
    check (char_length(btrim(normalized_word)) > 0),
  add constraint ck_words_language_pair
    check (
      char_length(btrim(source_language)) > 0
      and char_length(btrim(target_language)) > 0
    );

drop index if exists uq_words_owner_normalized_pair;

alter table words
  add constraint uq_words_owner_normalized_pair
    unique (owner_id, normalized_word, source_language, target_language);
