alter table shared_dictionary_versions
  add constraint uq_shared_dictionary_versions_id_entry
    unique (id, dictionary_entry_id);

alter table shared_dictionary_entries
  drop constraint fk_shared_dictionary_entries_current_version;

alter table shared_dictionary_entries
  add constraint fk_shared_dictionary_entries_current_version
    foreign key (current_version_id, id)
    references shared_dictionary_versions (id, dictionary_entry_id);
