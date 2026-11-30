INSERT INTO market (id, name) VALUES ('DEMO', 'Учебный рынок Clarity');

INSERT INTO instrument
    (id, market_id, symbol, name, kind, currency, price, previous_close, fx_to_rub, change_period)
VALUES
    ('MOEX:TQBR:VTBR', 'MOEX', 'VTBR', 'ВТБ', 'STOCK', 'RUB', 122.30, 120, 1, 'PREVIOUS_CLOSE'),
    ('DEMOCRYPTO:ETH:USD', 'DEMOCRYPTO', 'ETH/USD', 'Эфир', 'CRYPTO', 'USD', 3000, 3021, 100, 'ROLLING_24H'),
    ('DEMO:FICTIONAL:BLB', 'DEMO', 'BLB', 'Билби (вымышленный фонд)', 'FUND', 'RUB', 16.25, 16.10, 1, 'PREVIOUS_CLOSE');

INSERT INTO portfolio_ledger_instrument (id, market_id, symbol, name, kind, currency)
SELECT id, market_id, symbol, name, kind, currency FROM instrument
WHERE id IN ('MOEX:TQBR:VTBR', 'DEMOCRYPTO:ETH:USD', 'DEMO:FICTIONAL:BLB');

-- Existing owners keep their ledger and instrument records. Only future seeds change.
DELETE FROM demo_position_seed
WHERE instrument_id IN ('MOEX:TQBR:LKOH', 'MOEX:TQTF:DEMOFUND', 'DEMOCRYPTO:BTC:USD');

INSERT INTO demo_position_seed
    (instrument_id, quantity, cost_basis_rub, unit_price, transaction_id, acquired_at)
VALUES
    ('MOEX:TQBR:VTBR', 1000, 107200, 107.20, 'a81c4ade-e582-4659-9c7d-b86ba96209c9', '2026-10-23T15:40:00Z'),
    ('DEMOCRYPTO:ETH:USD', 0.02, 6000, 3000, '4ace0146-ebd3-4d9b-a8c3-37074d801baf', '2026-10-23T15:40:00Z'),
    ('DEMOCRYPTO:BTC:USD', 0.004, 22000, 55000, 'fe98f95e-31ba-4333-be7a-fc9f62c870f9', '2026-10-23T15:40:00Z'),
    ('DEMO:FICTIONAL:BLB', 4000, 60000, 15, '64f84eb3-4d53-44a4-9eea-36902a5746cd', '2026-10-23T15:40:00Z');

-- Synthetic chart sessions share the snapshot anchor and its exact reference prices.
WITH anchor AS (
    SELECT (observed_at AT TIME ZONE 'UTC')::date AS snapshot_date,
           (observed_at AT TIME ZONE 'UTC')::time AS snapshot_time
    FROM synthetic_snapshot
), sessions AS (
    SELECT i.id, a.snapshot_date - g.days_back AS session_date, a.snapshot_time, g.days_back,
           CASE g.days_back
               WHEN 0 THEN i.price
               WHEN 1 THEN i.previous_close
               ELSE round(i.previous_close * (1 - g.days_back / 4000.0 + (g.days_back % 13 - 6) / 625.0), 2)
           END AS close
    FROM instrument i CROSS JOIN anchor a
    CROSS JOIN LATERAL generate_series(
        0, a.snapshot_date - (a.snapshot_date - INTERVAL '1 year')::date
    ) AS g(days_back)
    WHERE i.id IN ('MOEX:TQBR:VTBR', 'DEMOCRYPTO:ETH:USD', 'DEMOCRYPTO:BTC:USD', 'DEMO:FICTIONAL:BLB')
      AND (i.kind = 'CRYPTO' OR extract(isodow FROM a.snapshot_date - g.days_back) BETWEEN 1 AND 5)
), prices AS (
    SELECT *, round(close * (1 + (days_back % 7 - 3) / 500.0), 2) AS open
    FROM sessions
)
INSERT INTO synthetic_candle (instrument_id, observed_at, session_date, open, high, low, close, volume)
SELECT id, (session_date + snapshot_time) AT TIME ZONE 'UTC', session_date, open,
       round(greatest(open, close) * 1.01, 2), round(least(open, close) * 0.99, 2),
       close, 15000 + (days_back * 1103) % 20000
FROM prices;
