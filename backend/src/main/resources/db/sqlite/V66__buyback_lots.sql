ALTER TABLE stock_document_items ADD COLUMN buyback INTEGER NOT NULL DEFAULT 0;
ALTER TABLE stock_document_items ADD COLUMN buyback_opening_kg TEXT;
ALTER TABLE stock_document_items ADD COLUMN buyback_lot_id INTEGER REFERENCES stock_document_items(id);
ALTER TABLE stock_document_items ADD COLUMN buyback_kg TEXT;
ALTER TABLE stock_document_items ADD COLUMN material_kg TEXT;
CREATE INDEX idx_buyback_lot ON stock_document_items(buyback_lot_id);

-- Historical offsets identify the lot, but do not prove its remaining physical stock.
UPDATE stock_document_items SET buyback=1
WHERE document_id IN (SELECT purchase_id FROM customer_supplier_offsets);

CREATE VIEW buyback_lots AS
SELECT p.id, p.category_id, d.shop_id, d.document_code, date(d.document_date) AS day,
       d.counterparty_name, p.quantity_base, p.buyback_opening_kg,
       decimal_divide(p.line_total,p.quantity_base,6) AS cost,
       CASE WHEN p.buyback_opening_kg IS NOT NULL THEN
         decimal_subtract(p.buyback_opening_kg, COALESCE((
           SELECT decimal_sum(s.buyback_kg) FROM stock_document_items s
           JOIN stock_documents sale ON sale.id=s.document_id
           WHERE s.buyback_lot_id=p.id AND sale.status='CONFIRMED' AND sale.document_type='SALE'
             AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=sale.id)
         ),'0')) END AS remaining
FROM stock_document_items p JOIN stock_documents d ON d.id=p.document_id
WHERE p.buyback=1 AND d.document_type='PURCHASE' AND d.status='CONFIRMED'
  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id);

CREATE TRIGGER check_buyback_confirmation BEFORE UPDATE OF status ON stock_documents
WHEN NEW.status='CONFIRMED' AND NEW.document_type='SALE' AND EXISTS (
  SELECT 1 FROM stock_document_items s LEFT JOIN buyback_lots l ON l.id=s.buyback_lot_id
  WHERE s.document_id=NEW.id AND s.buyback_lot_id IS NOT NULL
  GROUP BY s.buyback_lot_id
  HAVING l.remaining IS NULL OR l.shop_id<>NEW.shop_id OR l.day>date(NEW.document_date)
    OR decimal_compare(decimal_sum(s.buyback_kg),l.remaining)>0
)
BEGIN SELECT RAISE(ABORT,'Lô nhôm mua lại không còn đủ kg để xác nhận'); END;

CREATE TRIGGER protect_buyback_purchase BEFORE INSERT ON stock_documents
WHEN NEW.reversal_of_document_id IS NOT NULL AND EXISTS (
 SELECT 1 FROM buyback_lots l JOIN stock_document_items p ON p.id=l.id
 WHERE p.document_id=NEW.reversal_of_document_id AND decimal_compare(l.buyback_opening_kg,l.remaining)>0
)
BEGIN SELECT RAISE(ABORT,'Lô mua lại đã xuất bán'); END;
