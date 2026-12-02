ALTER TABLE stock_document_items ADD COLUMN pricing_basis TEXT
    CHECK (pricing_basis IN ('LINE', 'KG', 'TA', 'TON'));
