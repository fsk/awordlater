-- Deterministic migration policy for missing historical timestamps:
-- accounts, plans, usage_daily: migration execution time (now()).
-- words: created_at and updated_at copy the existing updated timestamp.
-- sessions: created_at reconstructed as expires - 30 days, matching the issued TTL.

update accounts
set created_at = now(),
    updated_at = now(),
    version = 0
where created_at is null;

update sessions
set id = gen_random_uuid(),
    token_digest = digest,
    owner_id = owner,
    expires_at = expires,
    created_at = expires - interval '30 days',
    updated_at = expires - interval '30 days'
where id is null;

update words
set owner_id = owner,
    word = content ->> 'word',
    language = content ->> 'language',
    synonyms_specified = (content -> 'synonyms') is not null
        and jsonb_typeof(content -> 'synonyms') <> 'null',
    created_at = updated,
    updated_at = updated,
    version = 0
where owner_id is null;

insert into word_meanings (word_id, position, meaning)
select words.id, (entry.ordinality - 1)::integer, entry.value
from words
cross join lateral jsonb_array_elements_text(words.content -> 'meanings')
    with ordinality as entry(value, ordinality);

insert into word_synonyms (word_id, position, synonym)
select words.id, (entry.ordinality - 1)::integer, entry.value
from words
cross join lateral jsonb_array_elements_text(words.content -> 'synonyms')
    with ordinality as entry(value, ordinality)
where words.synonyms_specified
  and jsonb_typeof(words.content -> 'synonyms') = 'array';

update plans
set technical_id = gen_random_uuid(),
    owner_id = owner,
    client_plan_id = id,
    start_at = (request ->> 'start')::timestamptz,
    minutes = (request ->> 'minutes')::integer,
    reminder_count = (request ->> 'count')::integer,
    created_at = now(),
    updated_at = now()
where technical_id is null;

insert into plan_events (id, plan_id, word_id, scheduled_at, position)
select gen_random_uuid(),
       plans.technical_id,
       (entry.value ->> 'wordId')::uuid,
       (entry.value ->> 'at')::timestamptz,
       (entry.ordinality - 1)::integer
from plans
cross join lateral jsonb_array_elements(plans.events)
    with ordinality as entry(value, ordinality);

update usage_daily
set id = gen_random_uuid(),
    owner_id = owner,
    usage_date = day,
    addition_count = additions,
    reminder_count = reminders,
    created_at = now(),
    updated_at = now()
where id is null;

do $$
begin
    if exists (select 1 from accounts where created_at is null or version is null) then
        raise exception 'accounts migration incomplete';
    end if;
    if exists (select 1 from sessions where id is null or token_digest is null or owner_id is null) then
        raise exception 'sessions migration incomplete';
    end if;
    if exists (select 1 from words where owner_id is null or word is null or synonyms_specified is null) then
        raise exception 'words migration incomplete';
    end if;
    if exists (
        select 1 from words w
        where jsonb_array_length(w.content -> 'meanings')
            <> (select count(*) from word_meanings m where m.word_id = w.id)
    ) then
        raise exception 'word meanings migration mismatch';
    end if;
    if exists (select 1 from plans where technical_id is null or client_plan_id is null) then
        raise exception 'plans migration incomplete';
    end if;
    if exists (
        select 1 from plans p
        where jsonb_array_length(p.events)
            <> (select count(*) from plan_events e where e.plan_id = p.technical_id)
    ) then
        raise exception 'plan events migration mismatch';
    end if;
    if exists (select 1 from usage_daily where id is null or owner_id is null) then
        raise exception 'usage_daily migration incomplete';
    end if;
end $$;
