INSERT INTO synthetic_snapshot (observed_at)
VALUES ('2026-10-30T15:40:00Z');

INSERT INTO market (id, name)
VALUES ('MOEX', 'Московская биржа'), ('DEMOCRYPTO', 'Учебный крипторынок');

INSERT INTO instrument
    (id, market_id, symbol, name, kind, currency, price, previous_close, fx_to_rub, change_period)
VALUES
    ('MOEX:TQBR:SBER', 'MOEX', 'SBER', 'Сбербанк', 'STOCK', 'RUB', 260, 254.65, 1, 'PREVIOUS_CLOSE'),
    ('MOEX:TQBR:LKOH', 'MOEX', 'LKOH', 'Лукойл', 'STOCK', 'RUB', 6115, 6050, 1, 'PREVIOUS_CLOSE'),
    ('MOEX:TQTF:DEMOFUND', 'MOEX', 'DEMOFUND', 'Учебный фонд', 'FUND', 'RUB', 16.25, 16, 1, 'PREVIOUS_CLOSE'),
    ('DEMOCRYPTO:BTC:USD', 'DEMOCRYPTO', 'BTC/USD', 'Биткоин', 'CRYPTO', 'USD', 60000, 59000, 100, 'ROLLING_24H');

INSERT INTO synthetic_candle
    (instrument_id, observed_at, session_date, open, high, low, close, volume)
VALUES
    ('MOEX:TQBR:SBER', '2026-10-23T15:40:00Z', '2026-10-23', 246.00, 250.00, 244.50, 248.90, 42000),
    ('MOEX:TQBR:SBER', '2026-10-26T15:40:00Z', '2026-10-26', 248.60, 252.35, 246.15, 251.10, 38000),
    ('MOEX:TQBR:SBER', '2026-10-27T15:40:00Z', '2026-10-27', 251.20, 254.20, 248.30, 249.80, 43700),
    ('MOEX:TQBR:SBER', '2026-10-28T15:40:00Z', '2026-10-28', 250.00, 254.50, 249.40, 252.75, 44000),
    ('MOEX:TQBR:SBER', '2026-10-29T15:40:00Z', '2026-10-29', 252.20, 256.75, 251.30, 254.65, 40000),
    ('MOEX:TQBR:SBER', '2026-10-30T15:40:00Z', '2026-10-30', 255.10, 262.40, 253.20, 260.00, 45000);

INSERT INTO demo_position_seed
    (instrument_id, quantity, cost_basis_rub, unit_price, transaction_id, acquired_at)
VALUES
    ('MOEX:TQBR:SBER', 120, 28800, 240, '9e089d76-659c-4806-a924-22c7ee15b869', '2026-10-23T15:40:00Z'),
    ('MOEX:TQBR:LKOH', 20, 107200, 5360, 'c23d023c-9da3-43ed-9501-6134e8cac4c8', '2026-10-23T15:40:00Z'),
    ('MOEX:TQTF:DEMOFUND', 4000, 60000, 15, 'c28291e7-dcdd-4272-a045-0359d13068d6', '2026-10-23T15:40:00Z'),
    ('DEMOCRYPTO:BTC:USD', 0.005, 28000, 56000, 'eb109b1d-0d60-4ac6-b55f-4169a2f08e0a', '2026-10-23T15:40:00Z');
