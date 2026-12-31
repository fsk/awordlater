alter table account_language_pairs
  add column selection_locked boolean not null default false,
  add column locked_at timestamptz;

update account_language_pairs
set selection_locked = true,
    locked_at = updated_at
where selection_required = false
  and source_language is not null
  and target_language is not null;

alter table account_language_pairs
  add constraint ck_account_language_pairs_lock
    check (
      (selection_locked = false and locked_at is null)
      or (selection_locked = true and locked_at is not null)
    );
