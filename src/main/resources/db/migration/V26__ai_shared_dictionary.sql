alter table words
  add column entry_type varchar(32),
  add column source_dictionary_version_id uuid;

alter table words
  add constraint ck_words_entry_type
    check (
      entry_type is null
      or entry_type in ('WORD', 'PHRASAL_VERB', 'IDIOM', 'EXPRESSION')
    );

alter table word_senses
  add column part_of_speech varchar(32);

alter table word_senses
  add constraint ck_word_senses_part_of_speech
    check (
      part_of_speech is null
      or part_of_speech in (
        'NOUN',
        'VERB',
        'ADJECTIVE',
        'ADVERB',
        'PRONOUN',
        'PREPOSITION',
        'CONJUNCTION',
        'INTERJECTION',
        'DETERMINER',
        'OTHER'
      )
    );

create table shared_dictionary_entries (
    id uuid not null default gen_random_uuid(),
    normalized_word varchar(150) not null,
    source_language varchar(35) not null,
    target_language varchar(35) not null,
    current_version_id uuid,
    status varchar(32) not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_shared_dictionary_entries primary key (id),
    constraint uq_shared_dictionary_entries_key
        unique (normalized_word, source_language, target_language),
    constraint ck_shared_dictionary_entries_status
        check (status in ('APPROVED', 'UNDER_REVIEW', 'INVALIDATED')),
    constraint ck_shared_dictionary_entries_normalized_word
        check (char_length(btrim(normalized_word)) > 0)
);

create table shared_dictionary_versions (
    id uuid not null default gen_random_uuid(),
    dictionary_entry_id uuid not null,
    version_number integer not null,
    display_word varchar(150) not null,
    entry_type varchar(32) not null,
    generator_provider varchar(32) not null,
    validator_provider varchar(32) not null,
    generation_policy_version varchar(32) not null,
    validation_policy_version varchar(32) not null,
    status varchar(32) not null,
    created_at timestamptz not null,
    constraint pk_shared_dictionary_versions primary key (id),
    constraint fk_shared_dictionary_versions_entry
        foreign key (dictionary_entry_id) references shared_dictionary_entries (id),
    constraint uq_shared_dictionary_versions_entry_number
        unique (dictionary_entry_id, version_number),
    constraint ck_shared_dictionary_versions_number check (version_number >= 1),
    constraint ck_shared_dictionary_versions_entry_type
        check (entry_type in ('WORD', 'PHRASAL_VERB', 'IDIOM', 'EXPRESSION')),
    constraint ck_shared_dictionary_versions_status
        check (status in ('APPROVED', 'SUPERSEDED', 'INVALIDATED'))
);

alter table shared_dictionary_entries
  add constraint fk_shared_dictionary_entries_current_version
    foreign key (current_version_id) references shared_dictionary_versions (id);

alter table words
  add constraint fk_words_source_dictionary_version
    foreign key (source_dictionary_version_id)
    references shared_dictionary_versions (id)
    on delete set null;

create table shared_dictionary_meanings (
    id uuid not null default gen_random_uuid(),
    version_id uuid not null,
    meaning varchar(300) not null,
    part_of_speech varchar(32) not null,
    position integer not null,
    constraint pk_shared_dictionary_meanings primary key (id),
    constraint fk_shared_dictionary_meanings_version
        foreign key (version_id) references shared_dictionary_versions (id),
    constraint uq_shared_dictionary_meanings_version_position unique (version_id, position),
    constraint ck_shared_dictionary_meanings_position check (position >= 0),
    constraint ck_shared_dictionary_meanings_meaning_not_blank
        check (char_length(btrim(meaning)) > 0),
    constraint ck_shared_dictionary_meanings_part_of_speech
        check (
          part_of_speech in (
            'NOUN',
            'VERB',
            'ADJECTIVE',
            'ADVERB',
            'PRONOUN',
            'PREPOSITION',
            'CONJUNCTION',
            'INTERJECTION',
            'DETERMINER',
            'OTHER'
          )
        )
);

create table shared_dictionary_relations (
    id uuid not null default gen_random_uuid(),
    meaning_id uuid not null,
    language_side varchar(16) not null,
    relation_type varchar(16) not null,
    text varchar(150) not null,
    position integer not null,
    constraint pk_shared_dictionary_relations primary key (id),
    constraint fk_shared_dictionary_relations_meaning
        foreign key (meaning_id) references shared_dictionary_meanings (id),
    constraint uq_shared_dictionary_relations_slot
        unique (meaning_id, relation_type, language_side, position),
    constraint ck_shared_dictionary_relations_side
        check (language_side in ('SOURCE', 'TARGET')),
    constraint ck_shared_dictionary_relations_type
        check (relation_type in ('SYNONYM', 'ANTONYM')),
    constraint ck_shared_dictionary_relations_position check (position >= 0),
    constraint ck_shared_dictionary_relations_text_not_blank
        check (char_length(btrim(text)) > 0)
);

create table shared_dictionary_examples (
    id uuid not null default gen_random_uuid(),
    meaning_id uuid not null,
    sentence varchar(500) not null,
    translation varchar(500) not null,
    position integer not null,
    constraint pk_shared_dictionary_examples primary key (id),
    constraint fk_shared_dictionary_examples_meaning
        foreign key (meaning_id) references shared_dictionary_meanings (id),
    constraint uq_shared_dictionary_examples_meaning_position unique (meaning_id, position),
    constraint ck_shared_dictionary_examples_position check (position >= 0),
    constraint ck_shared_dictionary_examples_sentence_not_blank
        check (char_length(btrim(sentence)) > 0),
    constraint ck_shared_dictionary_examples_translation_not_blank
        check (char_length(btrim(translation)) > 0)
);

create table shared_dictionary_generations (
    id uuid not null default gen_random_uuid(),
    normalized_word varchar(150) not null,
    source_language varchar(35) not null,
    target_language varchar(35) not null,
    attempt_id uuid not null,
    fencing_token bigint not null,
    status varchar(32) not null,
    lease_until timestamptz not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_shared_dictionary_generations primary key (id),
    constraint uq_shared_dictionary_generations_key
        unique (normalized_word, source_language, target_language),
    constraint ck_shared_dictionary_generations_status
        check (status in ('OWNED', 'COMPLETED', 'FAILED')),
    constraint ck_shared_dictionary_generations_fencing check (fencing_token >= 1)
);

create table ai_usage_daily (
    owner_id uuid not null,
    usage_date date not null,
    successful_count integer not null,
    created_at timestamptz not null,
    updated_at timestamptz not null,
    constraint pk_ai_usage_daily primary key (owner_id, usage_date),
    constraint fk_ai_usage_daily_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint ck_ai_usage_daily_successful_count check (successful_count >= 0)
);

create table ai_quota_reservations (
    id uuid not null default gen_random_uuid(),
    owner_id uuid not null,
    usage_date date not null,
    attempt_id uuid not null,
    status varchar(32) not null,
    reserved_at timestamptz not null,
    expires_at timestamptz not null,
    finalized_at timestamptz,
    constraint pk_ai_quota_reservations primary key (id),
    constraint fk_ai_quota_reservations_owner
        foreign key (owner_id) references accounts (id) on delete cascade,
    constraint uq_ai_quota_reservations_attempt unique (attempt_id),
    constraint ck_ai_quota_reservations_status
        check (status in ('RESERVED', 'CONSUMED', 'RELEASED', 'EXPIRED'))
);

create table shared_dictionary_reports (
    id uuid not null default gen_random_uuid(),
    dictionary_entry_id uuid not null,
    content_version_id uuid not null,
    reporter_id uuid not null,
    category varchar(32) not null,
    description varchar(500),
    status varchar(32) not null,
    created_at timestamptz not null,
    reviewed_at timestamptz,
    constraint pk_shared_dictionary_reports primary key (id),
    constraint fk_shared_dictionary_reports_entry
        foreign key (dictionary_entry_id) references shared_dictionary_entries (id),
    constraint fk_shared_dictionary_reports_version
        foreign key (content_version_id) references shared_dictionary_versions (id),
    constraint fk_shared_dictionary_reports_reporter
        foreign key (reporter_id) references accounts (id) on delete cascade,
    constraint uq_shared_dictionary_reports_reporter_version
        unique (reporter_id, content_version_id, category),
    constraint ck_shared_dictionary_reports_category
        check (
          category in (
            'INCORRECT_MEANING',
            'INCORRECT_TRANSLATION',
            'INCORRECT_SYNONYM',
            'INCORRECT_ANTONYM',
            'INCORRECT_EXAMPLE',
            'INCORRECT_PART_OF_SPEECH',
            'MISSPELLING',
            'OTHER'
          )
        ),
    constraint ck_shared_dictionary_reports_status
        check (status in ('OPEN', 'REVIEWED', 'DISMISSED'))
);

create index idx_shared_dictionary_versions_entry
  on shared_dictionary_versions (dictionary_entry_id, version_number desc);

create index idx_ai_quota_reservations_owner_date_status
  on ai_quota_reservations (owner_id, usage_date, status);

create index idx_shared_dictionary_generations_lease
  on shared_dictionary_generations (status, lease_until);
