ALTER TABLE financial_transactions ADD COLUMN supplier_discount_amount DECIMAL_TEXT(19,4)
    NOT NULL DEFAULT '0.0000'
    CHECK (decimal_fits(supplier_discount_amount, 19, 4) AND decimal_compare(supplier_discount_amount, '0') >= 0
        AND (decimal_compare(supplier_discount_amount, '0') = 0 OR category = 'PURCHASE_PAYMENT'));
