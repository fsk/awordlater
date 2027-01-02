alter table learning_interactions
  add constraint uq_learning_interactions_owner_word_id unique (owner_id, word_id, id);

alter table learning_history
  drop constraint fk_learning_history_owner_interaction;

alter table learning_history
  add constraint fk_learning_history_owner_word_interaction
    foreign key (owner_id, word_id, interaction_id)
    references learning_interactions (owner_id, word_id, id)
    on delete set null (interaction_id);
