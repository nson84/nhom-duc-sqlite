CREATE TABLE customer_supplier_offset_links (
    customer_id INTEGER PRIMARY KEY REFERENCES customers(id),
    supplier_id INTEGER NOT NULL UNIQUE REFERENCES suppliers(id)
);

CREATE TRIGGER protect_offset_sale
BEFORE UPDATE OF customer_id, total_amount, status, trashed_at, document_date ON stock_documents
WHEN OLD.document_type='SALE' AND OLD.status='CONFIRMED' AND OLD.is_internal=0
 AND EXISTS (SELECT 1 FROM customer_supplier_offsets o WHERE o.customer_id=OLD.customer_id AND o.void_reason IS NULL
             AND date(OLD.document_date) BETWEEN o.settlement_from AND o.settlement_to)
 AND (NEW.customer_id IS NOT OLD.customer_id OR NEW.total_amount IS NOT OLD.total_amount OR NEW.status IS NOT OLD.status
      OR NEW.trashed_at IS NOT OLD.trashed_at OR NEW.document_date IS NOT OLD.document_date)
BEGIN
    SELECT RAISE(ABORT, 'Hủy bù trừ trước khi sửa phiếu bán');
END;

CREATE TRIGGER protect_offset_reversal
BEFORE INSERT ON stock_documents
WHEN EXISTS (
    SELECT 1 FROM stock_documents d JOIN customer_supplier_offsets o
      ON o.purchase_id=d.id OR (d.document_type='SALE' AND o.customer_id=d.customer_id
                              AND date(d.document_date) BETWEEN o.settlement_from AND o.settlement_to)
    WHERE d.id=NEW.reversal_of_document_id AND o.void_reason IS NULL
)
BEGIN
    SELECT RAISE(ABORT, 'Hủy bù trừ trước khi đảo phiếu');
END;
