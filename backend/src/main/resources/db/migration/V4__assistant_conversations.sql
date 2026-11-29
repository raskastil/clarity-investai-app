CREATE TABLE assistant_conversation (
    owner_id uuid NOT NULL REFERENCES demo_owner (id) ON DELETE CASCADE,
    id uuid NOT NULL,
    context_kind text NOT NULL CHECK (context_kind IN ('INSTRUMENT', 'PORTFOLIO')),
    instrument_id text,
    title text CHECK (char_length(title) BETWEEN 1 AND 120),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (owner_id, id),
    CHECK (
        (context_kind = 'INSTRUMENT' AND instrument_id IS NOT NULL
            AND instrument_id ~ '^[A-Z0-9]{1,20}:[A-Z0-9]{1,20}:[A-Z0-9]{1,20}$')
        OR (context_kind = 'PORTFOLIO' AND instrument_id IS NULL)
    )
);

CREATE INDEX assistant_conversation_owner_recent
    ON assistant_conversation (owner_id, created_at DESC, id);

CREATE TABLE assistant_turn (
    owner_id uuid NOT NULL,
    conversation_id uuid NOT NULL,
    message_id uuid NOT NULL,
    sequence_id bigint GENERATED ALWAYS AS IDENTITY,
    question text NOT NULL CHECK (char_length(question) BETWEEN 1 AND 600),
    request_hash bytea CHECK (octet_length(request_hash) = 32),
    legacy_instrument_id text,
    answer_id uuid NOT NULL,
    mode text NOT NULL CHECK (mode IN ('BEGINNER', 'PRO')),
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    state text NOT NULL CHECK (state IN ('PENDING', 'COMPLETE')),
    lease_token uuid,
    lease_until timestamptz,
    response jsonb,
    PRIMARY KEY (owner_id, conversation_id, message_id),
    FOREIGN KEY (owner_id, conversation_id) REFERENCES assistant_conversation (owner_id, id) ON DELETE CASCADE,
    CHECK ((request_hash IS NULL) = (legacy_instrument_id IS NOT NULL)),
    CHECK (
        (state = 'PENDING' AND request_hash IS NOT NULL AND lease_token IS NOT NULL
            AND lease_until IS NOT NULL AND response IS NULL)
        OR (state = 'COMPLETE' AND lease_token IS NULL AND lease_until IS NULL AND response IS NOT NULL)
    )
);

CREATE INDEX assistant_turn_history
    ON assistant_turn (owner_id, conversation_id, sequence_id DESC) WHERE state = 'COMPLETE';

INSERT INTO assistant_conversation (owner_id, id, context_kind, instrument_id, created_at)
SELECT DISTINCT ON (owner_id, conversation_id)
    owner_id,
    conversation_id,
    CASE WHEN instrument_id ~ '^[A-Z0-9]{1,20}:[A-Z0-9]{1,20}:[A-Z0-9]{1,20}$'
        THEN 'INSTRUMENT' ELSE 'PORTFOLIO' END,
    CASE WHEN instrument_id ~ '^[A-Z0-9]{1,20}:[A-Z0-9]{1,20}:[A-Z0-9]{1,20}$'
        THEN instrument_id END,
    observed_at
FROM chat_turn
ORDER BY owner_id, conversation_id, sequence_id;

INSERT INTO assistant_turn (
    owner_id, conversation_id, message_id, question, legacy_instrument_id, answer_id,
    mode, created_at, state, response
)
SELECT
    owner_id, conversation_id, message_id, question, instrument_id, answer_id,
    mode, observed_at, 'COMPLETE',
    jsonb_build_object(
        'id', answer_id,
        'role', 'ASSISTANT',
        'text', answer,
        'answerText', answer,
        'timestamp', to_char(observed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
        'mode', mode,
        'source', jsonb_build_object(
            'kind', 'SYNTHETIC',
            'name', 'Учебные данные ИнвестНавигатора',
            'timestamp', to_char(observed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
            'freshness', 'SNAPSHOT'
        ),
        'evidence', jsonb_build_array(),
        'evidenceRefs', jsonb_build_array(),
        'cards', jsonb_build_array(),
        'questions', jsonb_build_array(),
        'warnings', jsonb_build_array('DEMO · Для архивного ответа сохранён исходный текст.'),
        'claims', jsonb_build_array(),
        'status', 'DEGRADED',
        'label', 'DEMO'
    )
FROM chat_turn
ORDER BY sequence_id;
