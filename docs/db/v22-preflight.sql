-- Read-only V22 upgrade preflight.
-- Run this against a database that has not yet applied V22.
-- Do not run Flyway clean. Do not invent languages or meanings.
-- If any query returns rows, stop and repair the data explicitly before migrating.

-- 1. Unclassified historical vocabulary.
select id, owner_id, word, language, normalized_word, source_language, target_language
from words
where normalized_word is null
   or source_language is null
   or target_language is null
order by owner_id, id;

-- 2. Classified words that have no modern sense rows.
select w.id, w.owner_id, w.word, w.source_language, w.target_language
from words w
where not exists (
    select 1 from word_senses s where s.word_id = w.id
)
order by w.owner_id, w.id;

-- 3. Legacy meanings that are missing from the modern sense table.
select m.word_id, m.meaning, m.position
from word_meanings m
where not exists (
    select 1
    from word_senses s
    where s.word_id = m.word_id
      and s.meaning = m.meaning
      and s.position = m.position
)
order by m.word_id, m.position;

-- 4. Modern senses that conflict with a legacy meaning at the same position.
select s.word_id, s.position, s.meaning as modern_meaning, m.meaning as legacy_meaning
from word_senses s
join word_meanings m
  on m.word_id = s.word_id
 and m.position = s.position
where s.meaning <> m.meaning
order by s.word_id, s.position;

-- 5. Legacy synonym rows. V22 drops word_synonyms; confirm they were copied
-- into word_lexical_relations before consolidation.
select syn.word_id, syn.synonym
from word_synonyms syn
where not exists (
    select 1
    from word_senses s
    join word_lexical_relations r on r.sense_id = s.id
    where s.word_id = syn.word_id
      and r.relation_type = 'SYNONYM'
      and r.language_side = 'SOURCE'
      and r.text = syn.synonym
)
order by syn.word_id, syn.synonym;
