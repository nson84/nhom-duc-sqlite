CREATE TABLE customer_paper_ledger (
    id INTEGER PRIMARY KEY,
    customer_id INTEGER NOT NULL REFERENCES customers(id),
    effective_date TEXT NOT NULL,
    action TEXT NOT NULL CHECK(action IN ('PENDING','OPEN','APPLY','RELEASE')),
    amount INTEGER NOT NULL CHECK(amount >= 0),
    paper_date TEXT,
    receipt_id INTEGER REFERENCES financial_transactions(id),
    note TEXT,
    CHECK ((action IN ('APPLY','RELEASE')) = (receipt_id IS NOT NULL))
);
CREATE INDEX paper_ledger_customer_date ON customer_paper_ledger(customer_id,effective_date,id);
CREATE UNIQUE INDEX paper_open_once ON customer_paper_ledger(customer_id) WHERE action='OPEN';
CREATE UNIQUE INDEX paper_pending_once ON customer_paper_ledger(customer_id) WHERE action='PENDING';
CREATE TRIGGER protect_allocated_receipt BEFORE UPDATE OF status,amount,transaction_date ON financial_transactions
WHEN (NEW.status<>OLD.status OR NEW.amount<>OLD.amount OR NEW.transaction_date<>OLD.transaction_date)
 AND (SELECT COALESCE(SUM(CASE action WHEN 'APPLY' THEN amount ELSE -amount END),0)
      FROM customer_paper_ledger WHERE receipt_id=OLD.id)>0
BEGIN
    SELECT RAISE(ABORT,'Receipt allocated to paper debt');
END;
