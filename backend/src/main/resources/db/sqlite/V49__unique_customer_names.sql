-- Refuse to migrate if an existing SQLite database contains conflicting names.
-- Customer IDs and their document/payment references must be reconciled explicitly.
CREATE UNIQUE INDEX uq_customers_shop_name_collation
    ON customers (shop_id, name COLLATE customer_name);
