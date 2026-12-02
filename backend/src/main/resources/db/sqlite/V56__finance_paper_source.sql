ALTER TABLE financial_transactions ADD COLUMN paper_source INTEGER NOT NULL DEFAULT 0
    CHECK (paper_source IN (0, 1));
