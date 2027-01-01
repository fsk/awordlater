alter table shared_dictionary_entries
  add column content_revision bigint not null default 0;

alter table shared_dictionary_entries
  add constraint ck_shared_dictionary_entries_content_revision
    check (content_revision >= 0);

alter table shared_dictionary_versions
  add column content_origin varchar(32);

update shared_dictionary_versions
set content_origin = 'MOCK'
where content_origin is null;

alter table shared_dictionary_versions
  alter column content_origin set not null;

alter table shared_dictionary_versions
  add constraint ck_shared_dictionary_versions_content_origin
    check (content_origin in ('MOCK', 'AI_GENERATED'));

update shared_dictionary_entries
set content_revision = 1
where current_version_id is not null
  and content_revision = 0;
