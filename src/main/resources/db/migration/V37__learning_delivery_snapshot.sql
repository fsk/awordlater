alter table learning_interactions
  add column delivered_next_review_at timestamptz,
  add column learning_revision bigint,
  add column delivery_verified boolean not null default true;

update learning_interactions
set learning_revision = 0
where learning_revision is null;

update learning_interactions
set delivery_verified = false
where assessed_at is null;

alter table learning_interactions
  alter column learning_revision set not null;

alter table learning_interactions
  add constraint ck_learning_interactions_learning_revision
    check (learning_revision >= 0);
