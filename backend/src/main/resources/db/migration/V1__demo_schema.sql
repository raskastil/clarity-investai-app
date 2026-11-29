CREATE TABLE market (
    id text PRIMARY KEY,
    name text NOT NULL
);

CREATE TABLE instrument (
    id text PRIMARY KEY,
    market_id text NOT NULL REFERENCES market (id),
    symbol text NOT NULL,
    name text NOT NULL,
    kind text NOT NULL CHECK (kind IN ('STOCK', 'FUND', 'CRYPTO')),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    price numeric(20, 8) NOT NULL CHECK (price > 0),
    previous_close numeric(20, 8) NOT NULL CHECK (previous_close > 0),
    fx_to_rub numeric(20, 8) NOT NULL CHECK (fx_to_rub > 0),
    change_period text NOT NULL CHECK (change_period IN ('PREVIOUS_CLOSE', 'ROLLING_24H'))
);

CREATE TABLE synthetic_snapshot (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    observed_at timestamptz NOT NULL
);

CREATE TABLE synthetic_candle (
    instrument_id text NOT NULL REFERENCES instrument (id),
    observed_at timestamptz NOT NULL,
    session_date date NOT NULL,
    open numeric(20, 8) NOT NULL CHECK (open > 0),
    high numeric(20, 8) NOT NULL CHECK (high >= open),
    low numeric(20, 8) NOT NULL CHECK (low > 0 AND low <= open),
    close numeric(20, 8) NOT NULL CHECK (close BETWEEN low AND high),
    volume numeric(24, 8) NOT NULL CHECK (volume >= 0),
    PRIMARY KEY (instrument_id, observed_at),
    UNIQUE (instrument_id, session_date)
);

CREATE TABLE demo_owner (
    id uuid PRIMARY KEY,
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    mode text NOT NULL CHECK (mode IN ('BEGINNER', 'PRO')),
    created_at timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE demo_position_seed (
    instrument_id text PRIMARY KEY REFERENCES instrument (id),
    quantity numeric(24, 8) NOT NULL CHECK (quantity > 0),
    cost_basis_rub numeric(20, 2) NOT NULL CHECK (cost_basis_rub > 0),
    unit_price numeric(20, 8) NOT NULL CHECK (unit_price > 0),
    transaction_id uuid NOT NULL UNIQUE,
    acquired_at timestamptz NOT NULL
);

CREATE TABLE portfolio_position (
    owner_id uuid NOT NULL REFERENCES demo_owner (id) ON DELETE CASCADE,
    instrument_id text NOT NULL REFERENCES instrument (id),
    quantity numeric(24, 8) NOT NULL CHECK (quantity > 0),
    cost_basis_rub numeric(20, 2) NOT NULL CHECK (cost_basis_rub >= 0),
    PRIMARY KEY (owner_id, instrument_id)
);

CREATE TABLE portfolio_transaction (
    owner_id uuid NOT NULL REFERENCES demo_owner (id) ON DELETE CASCADE,
    id uuid NOT NULL,
    instrument_id text NOT NULL REFERENCES instrument (id),
    side text NOT NULL CHECK (side IN ('BUY', 'SELL')),
    quantity numeric(24, 8) NOT NULL CHECK (quantity > 0),
    unit_price numeric(20, 8) NOT NULL CHECK (unit_price > 0),
    fee numeric(20, 8) NOT NULL CHECK (fee >= 0),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    executed_at timestamptz NOT NULL,
    recorded_at timestamptz NOT NULL,
    realized_gain_rub numeric(20, 2),
    PRIMARY KEY (owner_id, id)
);

CREATE TABLE chat_turn (
    owner_id uuid NOT NULL REFERENCES demo_owner (id) ON DELETE CASCADE,
    conversation_id uuid NOT NULL,
    message_id uuid NOT NULL,
    instrument_id text NOT NULL REFERENCES instrument (id),
    question text NOT NULL CHECK (char_length(question) BETWEEN 1 AND 600),
    answer_id uuid NOT NULL UNIQUE,
    answer text NOT NULL,
    mode text NOT NULL CHECK (mode IN ('BEGINNER', 'PRO')),
    observed_at timestamptz NOT NULL,
    sequence_id bigint GENERATED ALWAYS AS IDENTITY,
    PRIMARY KEY (owner_id, conversation_id, message_id)
);
