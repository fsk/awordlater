alter table learning_study_rounds
  add column scope_premium boolean,
  add column scope_selection_required boolean,
  add column scope_source_language varchar(35),
  add column scope_target_language varchar(35);
