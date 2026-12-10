UPDATE stock_documents
SET paper_source = 1
WHERE document_type IN ('PURCHASE', 'SALE') AND is_internal = 0 AND paper_source = 0;
