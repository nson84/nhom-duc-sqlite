CREATE TEMP TABLE customer_advance_receipt_codes AS
WITH advances AS (
    SELECT f.id, strftime('%Y%m', f.transaction_date) AS period_key
    FROM financial_transactions f
    JOIN shops s ON s.id = f.shop_id AND s.code = 'DISTRIBUTION'
    WHERE f.reference_type = 'CUSTOMER_RECEIPT' AND f.category = 'SALE_RECEIPT'
      AND f.transaction_code = f.idempotency_key AND f.idempotency_key GLOB 'batch-*-advance'
      AND strftime('%Y%m', f.transaction_date) IS NOT NULL
)
SELECT a.id, a.period_key,
       MAX(
           COALESCE((SELECT last_number FROM document_sequences
                     WHERE document_type = 'PP_FINANCE_INCOME' AND period_key = a.period_key), 0),
           COALESCE((SELECT MAX(CAST(substr(f.transaction_code, 14) AS INTEGER)) FROM financial_transactions f
                     WHERE f.transaction_code GLOB ('PP-PT-' || a.period_key || '-[0-9]*')), 0)
       ) + row_number() OVER (PARTITION BY a.period_key ORDER BY a.id) AS receipt_number
FROM advances a;

UPDATE financial_transactions
SET transaction_code = (
    SELECT printf('PP-PT-%s-%04d', a.period_key, a.receipt_number)
    FROM customer_advance_receipt_codes a WHERE a.id = financial_transactions.id
)
WHERE id IN (SELECT id FROM customer_advance_receipt_codes);

INSERT INTO document_sequences (document_type, period_key, last_number)
SELECT 'PP_FINANCE_INCOME', period_key, MAX(receipt_number)
FROM customer_advance_receipt_codes
GROUP BY period_key
ON CONFLICT(document_type, period_key) DO UPDATE SET last_number = excluded.last_number;

DROP TABLE customer_advance_receipt_codes;
