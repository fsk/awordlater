update learning_retention r
set next_retention_at = (
      (
        ((w.learned_at at time zone a.time_zone)::date + 30)
        + (w.learned_at at time zone a.time_zone)::time
      ) at time zone a.time_zone
    ),
    updated_at = r.updated_at
from words w
join accounts a on a.id = w.owner_id
where r.word_id = w.id
  and r.owner_id = w.owner_id
  and r.retention_stage = 0
  and r.last_retention_at is null
  and r.active = true
  and w.learned_at is not null
  and r.next_retention_at = w.learned_at + interval '30 days'
  and r.next_retention_at is distinct from (
      (
        ((w.learned_at at time zone a.time_zone)::date + 30)
        + (w.learned_at at time zone a.time_zone)::time
      ) at time zone a.time_zone
    );
