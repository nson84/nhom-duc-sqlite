CREATE TABLE customer_service_charges (
    request_id TEXT PRIMARY KEY,
    customer_id INTEGER NOT NULL REFERENCES customers(id),
    service_date TEXT NOT NULL,
    amount INTEGER NOT NULL CHECK (amount > 0),
    description TEXT NOT NULL
);
CREATE INDEX customer_service_charges_customer_date ON customer_service_charges(customer_id, service_date);
