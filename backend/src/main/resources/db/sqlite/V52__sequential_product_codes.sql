ALTER TABLE products ADD COLUMN common_material INTEGER NOT NULL DEFAULT 0;
UPDATE products SET common_material = 1, product_code = (SELECT printf('SP-%04d', COALESCE(MAX(CAST(substr(product_code,4) AS INTEGER)),0)+1) FROM products WHERE upper(substr(product_code,1,3)) IN ('NH-','SP-') AND substr(product_code,4) <> '' AND substr(product_code,4) NOT GLOB '*[^0-9]*') WHERE product_code = 'NHOM-CHUNG';
UPDATE stock_document_items SET product_code_snapshot = (SELECT product_code FROM products WHERE products.id = stock_document_items.product_id) WHERE product_code_snapshot = 'NHOM-CHUNG';
