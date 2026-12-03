-- V3 and V4 are already deployed. Update their archived synthetic source labels in place.
UPDATE portfolio_transaction
SET trade_fx = jsonb_set(trade_fx, '{RUB,source,name}', to_jsonb('Учебные курсы Clarity'::text))
WHERE trade_fx #>> '{RUB,source,kind}' = 'SYNTHETIC'
  AND trade_fx #>> '{RUB,source,name}' LIKE 'Учебные курсы %';

UPDATE assistant_turn
SET response = jsonb_set(response, '{source,name}', to_jsonb('Учебные данные Clarity'::text))
WHERE legacy_instrument_id IS NOT NULL AND response #>> '{source,kind}' = 'SYNTHETIC';
