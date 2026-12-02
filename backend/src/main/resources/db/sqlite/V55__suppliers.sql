CREATE TABLE suppliers (
    id INTEGER PRIMARY KEY AUTOINCREMENT,
    shop_id INTEGER NOT NULL REFERENCES shops(id),
    name TEXT NOT NULL,
    name_key TEXT NOT NULL,
    phone TEXT,
    note TEXT,
    UNIQUE(shop_id, name_key)
);

ALTER TABLE stock_documents ADD COLUMN supplier_id INTEGER REFERENCES suppliers(id);
CREATE INDEX idx_stock_documents_supplier ON stock_documents(shop_id, supplier_id);
