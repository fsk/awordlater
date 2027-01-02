create index idx_learning_study_round_words_unselected
  on learning_study_round_words (round_id, selection_key, word_id)
  where selected_at is null;
