CREATE TABLE customer_paper_events (
 id INTEGER PRIMARY KEY,
 customer_id INTEGER NOT NULL REFERENCES customers(id),
 effective_date TEXT NOT NULL,
 action TEXT NOT NULL CHECK(action IN ('PENDING','OPEN','EDIT','DELETE','APPLY','RELEASE')),
 amount INTEGER NOT NULL CHECK(amount >= 0),
 paper_date TEXT,
 receipt_id INTEGER REFERENCES financial_transactions(id),
 note TEXT
);
INSERT INTO customer_paper_events SELECT id,customer_id,effective_date,action,amount,paper_date,receipt_id,note FROM customer_paper_ledger;
DROP TRIGGER protect_allocated_receipt;
DROP TABLE customer_paper_ledger;
ALTER TABLE customer_paper_events RENAME TO customer_paper_ledger;
CREATE INDEX paper_ledger_customer_date ON customer_paper_ledger(customer_id,effective_date,id);
