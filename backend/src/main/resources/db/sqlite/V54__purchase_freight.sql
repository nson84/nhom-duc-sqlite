ALTER TABLE stock_documents ADD COLUMN freight_amount DECIMAL_TEXT(19,4) COLLATE decimal_text NOT NULL DEFAULT '0'
    CHECK (decimal_fits(freight_amount, 19, 4) AND decimal_compare(freight_amount, '0') >= 0);

CREATE UNIQUE INDEX uq_stock_document_freight ON financial_transactions(shop_id, reference_id)
    WHERE reference_type = 'STOCK_DOCUMENT' AND category = 'OPERATING_EXPENSE';
