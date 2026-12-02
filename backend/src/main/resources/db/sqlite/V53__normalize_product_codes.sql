CREATE TEMP TABLE product_code_upgrade AS
WITH codes AS (
    SELECT DISTINCT product_code AS old_code FROM products
), numbered AS (
    SELECT old_code,
           CASE WHEN upper(substr(old_code, 1, 3)) IN ('NH-', 'SP-')
                     AND substr(old_code, 4) <> ''
                     AND substr(old_code, 4) NOT GLOB '*[^0-9]*'
                     AND length(ltrim(substr(old_code, 4), '0')) <= 16
                THEN CAST(substr(old_code, 4) AS INTEGER) END AS number
    FROM codes
), ranked AS (
    SELECT old_code, number,
           row_number() OVER (
               PARTITION BY number ORDER BY old_code <> printf('SP-%04d', number), old_code
           ) AS priority
    FROM numbered
)
SELECT old_code, printf('SP-%04d', number) AS new_code
FROM ranked WHERE number > 0 AND priority = 1
UNION ALL
SELECT old_code, printf('SP-%04d',
    (SELECT coalesce(max(number), 0) FROM numbered) + row_number() OVER (ORDER BY old_code))
FROM ranked WHERE number IS NULL OR number = 0 OR priority > 1;

UPDATE stock_document_items AS item
SET product_code_snapshot = mapping.new_code
FROM product_code_upgrade AS mapping
WHERE item.product_code_snapshot = mapping.old_code AND mapping.old_code <> mapping.new_code;

UPDATE products AS product
SET product_code = mapping.new_code,
    common_material = CASE WHEN mapping.old_code = 'NHOM-CHUNG' THEN 1 ELSE product.common_material END
FROM product_code_upgrade AS mapping
WHERE product.product_code = mapping.old_code AND mapping.old_code <> mapping.new_code;

DROP TABLE product_code_upgrade;
