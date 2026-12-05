CREATE TABLE customer_supplier_offsets (
    request_id TEXT PRIMARY KEY,
    customer_id INTEGER NOT NULL REFERENCES customers(id),
    purchase_id INTEGER NOT NULL REFERENCES stock_documents(id),
    effective_date TEXT NOT NULL,
    settlement_from TEXT NOT NULL,
    settlement_to TEXT NOT NULL,
    amount INTEGER NOT NULL CHECK(amount > 0),
    void_reason TEXT
);
CREATE INDEX customer_offsets_customer ON customer_supplier_offsets(customer_id, effective_date);
CREATE INDEX customer_offsets_purchase ON customer_supplier_offsets(purchase_id);

CREATE TRIGGER protect_offset_purchase
BEFORE UPDATE OF supplier_id, total_amount, status, trashed_at, document_date ON stock_documents
WHEN EXISTS (SELECT 1 FROM customer_supplier_offsets o WHERE o.purchase_id=OLD.id AND o.void_reason IS NULL)
 AND (NEW.supplier_id IS NOT OLD.supplier_id OR NEW.total_amount IS NOT OLD.total_amount OR NEW.status IS NOT OLD.status
      OR NEW.trashed_at IS NOT OLD.trashed_at OR NEW.document_date IS NOT OLD.document_date)
BEGIN
    SELECT RAISE(ABORT, 'Hủy bù trừ trước khi sửa phiếu nhập');
END;

