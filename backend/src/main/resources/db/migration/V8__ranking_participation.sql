-- NULL is the default for all existing and future owners. Demo scores remain private.
ALTER TABLE demo_owner ADD COLUMN ranking_alias varchar(24);
CREATE INDEX portfolio_monthly_sales ON portfolio_transaction (owner_id, executed_at) WHERE side = 'SELL';
