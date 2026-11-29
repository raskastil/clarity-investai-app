ALTER TABLE demo_owner
    ALTER COLUMN token_hash DROP NOT NULL,
    ADD COLUMN owner_type text NOT NULL DEFAULT 'DEMO' CHECK (owner_type IN ('DEMO', 'REGISTERED')),
    ADD COLUMN demo_expires_at timestamptz,
    ADD COLUMN email text UNIQUE,
    ADD COLUMN password_hash text,
    ADD COLUMN email_verified_at timestamptz,
    ADD COLUMN base_currency text NOT NULL DEFAULT 'RUB' CHECK (base_currency ~ '^[A-Z]{3}$'),
    ADD COLUMN theme text NOT NULL DEFAULT 'SYSTEM' CHECK (theme IN ('SYSTEM', 'LIGHT', 'DARK')),
    ADD COLUMN first_name text,
    ADD COLUMN last_name text,
    ADD COLUMN age_band text,
    ADD COLUMN preferred_markets text[] NOT NULL DEFAULT '{}',
    ADD COLUMN allow_external_models boolean NOT NULL DEFAULT false,
    ADD COLUMN onboarding_completed_at timestamptz,
    ADD COLUMN risk_level text CHECK (risk_level IN ('CONSERVATIVE', 'BALANCED', 'AGGRESSIVE')),
    ADD COLUMN risk_version text,
    ADD COLUMN risk_answers jsonb,
    ADD COLUMN risk_assessed_at timestamptz,
    ADD CONSTRAINT owner_account_credentials CHECK (
        (owner_type = 'DEMO' AND token_hash IS NOT NULL AND email IS NULL AND password_hash IS NULL)
        OR (owner_type = 'REGISTERED' AND token_hash IS NULL AND email IS NOT NULL AND password_hash IS NOT NULL)
    );

UPDATE demo_owner SET demo_expires_at = now() + interval '7 days' WHERE owner_type = 'DEMO';

CREATE TABLE account_secret (
    owner_id uuid NOT NULL REFERENCES demo_owner (id) ON DELETE CASCADE,
    purpose text NOT NULL CHECK (purpose IN ('VERIFY', 'RESET')),
    digest bytea NOT NULL UNIQUE CHECK (octet_length(digest) = 32),
    expires_at timestamptz NOT NULL,
    PRIMARY KEY (owner_id, purpose)
);

CREATE TABLE account_session (
    id uuid PRIMARY KEY,
    owner_id uuid NOT NULL REFERENCES demo_owner (id) ON DELETE CASCADE,
    access_digest bytea NOT NULL UNIQUE CHECK (octet_length(access_digest) = 32),
    refresh_digest bytea NOT NULL UNIQUE CHECK (octet_length(refresh_digest) = 32),
    access_expires_at timestamptz NOT NULL,
    refresh_expires_at timestamptz NOT NULL
);
CREATE INDEX account_session_by_owner ON account_session (owner_id);

CREATE TABLE portfolio_ledger_instrument (
    id text PRIMARY KEY,
    market_id text NOT NULL,
    symbol text NOT NULL,
    name text NOT NULL,
    kind text NOT NULL CHECK (kind IN ('STOCK', 'FUND', 'CRYPTO')),
    currency text NOT NULL CHECK (currency ~ '^[A-Z]{3}$')
);
INSERT INTO portfolio_ledger_instrument (id, market_id, symbol, name, kind, currency)
    SELECT id, market_id, symbol, name, kind, currency FROM instrument;

ALTER TABLE portfolio_transaction
    DROP CONSTRAINT portfolio_transaction_instrument_id_fkey,
    ADD FOREIGN KEY (instrument_id) REFERENCES portfolio_ledger_instrument (id),
    ADD COLUMN ledger_order bigint GENERATED ALWAYS AS IDENTITY,
    ADD COLUMN executed_submicro smallint NOT NULL DEFAULT 0 CHECK (executed_submicro BETWEEN 0 AND 999),
    ADD COLUMN request_fingerprint text,
    ADD COLUMN original_response jsonb,
    ADD COLUMN trade_fx jsonb NOT NULL DEFAULT '{}';

CREATE INDEX portfolio_transaction_owner_order
    ON portfolio_transaction (owner_id, instrument_id, executed_at, executed_submicro, ledger_order);

-- Existing synthetic transactions already used the fixed training rate.
UPDATE portfolio_transaction AS tx
SET trade_fx = jsonb_build_object(
    'RUB', jsonb_build_object(
        'fromCurrency', tx.currency, 'toCurrency', 'RUB', 'rate', i.fx_to_rub::text,
        'source', jsonb_build_object(
            'kind', 'SYNTHETIC', 'name', 'Учебные курсы ИнвестНавигатора',
            'timestamp', to_char(tx.executed_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS"Z"'),
            'freshness', 'SNAPSHOT'
        )
    )
)
FROM instrument AS i
WHERE i.id = tx.instrument_id AND tx.currency <> 'RUB';
