ALTER TABLE financial_transactions ADD COLUMN discount_vnd INTEGER NOT NULL DEFAULT 0 CHECK(discount_vnd >= 0);
ALTER TABLE financial_transactions ADD COLUMN settlement_from TEXT;
ALTER TABLE financial_transactions ADD COLUMN settlement_to TEXT;
