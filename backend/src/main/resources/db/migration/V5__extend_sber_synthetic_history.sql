WITH anchor AS (
    SELECT (observed_at AT TIME ZONE 'UTC')::date AS snapshot_date,
           (observed_at AT TIME ZONE 'UTC')::time AS snapshot_time,
           (SELECT min(session_date) FROM synthetic_candle
            WHERE instrument_id = 'MOEX:TQBR:SBER') AS first_seed_date
    FROM synthetic_snapshot
), sessions AS (
    SELECT a.first_seed_date - g.days_back AS session_date, a.snapshot_time, g.days_back
    FROM anchor a
    CROSS JOIN LATERAL generate_series(
        1, a.first_seed_date - (a.snapshot_date - INTERVAL '1 year')::date
    ) AS g(days_back)
    WHERE extract(isodow FROM (a.first_seed_date - g.days_back)) BETWEEN 1 AND 5
), prices AS (
    SELECT session_date, snapshot_time, days_back,
           248.00 - days_back * 0.12 + (days_back % 11) * 0.23 AS close
    FROM sessions
), ohlc AS (
    SELECT session_date, snapshot_time, days_back, close,
           close - ((days_back % 7) - 3) * 0.24 AS open
    FROM prices
)
INSERT INTO synthetic_candle (instrument_id, observed_at, session_date, open, high, low, close, volume)
SELECT 'MOEX:TQBR:SBER', (session_date + snapshot_time) AT TIME ZONE 'UTC', session_date,
       open, greatest(open, close) + 1.25 + (days_back % 5) * 0.12,
       least(open, close) - 1.15 - (days_back % 4) * 0.10,
       close, 30000 + (days_back * 1103) % 22000
FROM ohlc;
