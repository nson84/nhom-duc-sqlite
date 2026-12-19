package com.aluminum.manager.inventory;

import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.catalog.PurchasePriceService;
import com.aluminum.manager.catalog.PurchasePriceService.ResolvedPrice;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.NameValidation;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.inventory.StockDtos.DocumentDto;
import com.aluminum.manager.inventory.StockDtos.DocumentRequest;
import com.aluminum.manager.inventory.StockDtos.DocumentSummary;
import com.aluminum.manager.inventory.StockDtos.ItemDto;
import com.aluminum.manager.inventory.StockDtos.ItemRequest;
import com.aluminum.manager.inventory.StockDtos.InventoryCountItemRequest;
import com.aluminum.manager.inventory.StockDtos.InventoryCountResult;
import com.aluminum.manager.inventory.StockDtos.MovementDto;
import com.aluminum.manager.inventory.StockDtos.PaymentDto;
import com.aluminum.manager.inventory.StockDtos.PaymentRequest;
import com.aluminum.manager.inventory.StockDtos.StockBalanceDto;
import com.aluminum.manager.security.CurrentAdmin;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.system.AuditService;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StockDocumentService {

	private static final Set<String> SUPPORTED = Set.of("PURCHASE", "SALE", "ADJUSTMENT_IN", "ADJUSTMENT_OUT");
	private static final String SUPPLIER_PAYMENT_KEY = "supplier-pay:";

	private final JdbcTemplate jdbc;
	private final DocumentSequenceService sequences;
	private final AuditService audit;
	private final PurchasePriceService purchasePrices;
	private final Clock clock;
	private final ShopAccess shops;
	private final YearEndBalanceService yearPeriods;

	public StockDocumentService(
			JdbcTemplate jdbc,
			DocumentSequenceService sequences,
			AuditService audit,
			PurchasePriceService purchasePrices,
			Clock clock,
			ShopAccess shops,
			YearEndBalanceService yearPeriods) {
		this.jdbc = jdbc;
		this.sequences = sequences;
		this.audit = audit;
		this.purchasePrices = purchasePrices;
		this.clock = clock;
		this.shops = shops;
		this.yearPeriods = yearPeriods;
	}

	private YearEndBalanceService.Period workingPeriod() {
		return yearPeriods.selectedWorkingPeriod();
	}

	private void requireWorkingDate(LocalDateTime date) {
		requireWorkingDate(date, false);
	}

	private void requireWorkingDate(LocalDateTime date, boolean allowLockedMonth) {
		if (allowLockedMonth) {
			yearPeriods.requireInventoryCountDate(date);
		} else {
			yearPeriods.requireWorkingDate(date);
		}
	}

	// ---------- Doc queries ----------

	private static final int TRASH_RETENTION_DAYS = 90;

	/**
	 * @param filter all|unpaid|partial|paid|draft|voided|trash — mặc định all
	 */
	@Transactional(readOnly = true)
	public List<DocumentSummary> list(String type, String filter, LocalDate from, LocalDate to, String query) {
		return list(type, filter, from, to, query, null);
	}

	public List<DocumentSummary> list(String type, String filter, LocalDate from, LocalDate to, String query, String purchaseSource) {
		return list(type, filter, from, to, query, purchaseSource, false);
	}

	public List<DocumentSummary> list(String type, String filter, LocalDate from, LocalDate to, String query,
			String purchaseSource, boolean completeRange) {
		String bucket = filter == null || filter.isBlank() ? "all" : filter.trim().toLowerCase();
		boolean internalHistory = "internal-history".equals(bucket);
		if (internalHistory) {
			shops.requireManufacturing();
			type = "PURCHASE";
		}
		YearEndBalanceService.Period working = internalHistory ? null : workingPeriod();
		if (working != null) {
			if (!working.started()) return List.of();
			if (from == null || from.isBefore(working.periodFrom())) from = working.periodFrom();
			if (to == null || to.isAfter(working.periodTo())) to = working.periodTo();
			if (from.isAfter(to)) return List.of();
		}
		if ("trash".equals(bucket)) {
			purgeExpiredTrash();
		}
		StringBuilder sql = new StringBuilder("""
				SELECT d.id, d.document_code, d.document_type, d.status, d.document_date, d.counterparty_name,
				       d.customer_id, d.total_amount, %s AS effective_payment_status, d.is_internal, d.internal_pair_document_id,
				       p.document_code AS pair_code, d.trashed_at,
				       EXISTS (SELECT 1 FROM stock_document_items i WHERE i.document_id=d.id AND i.buyback=1) AS buyback,
				       COALESCE((SELECT decimal_sum(i.quantity_base) FROM stock_document_items i WHERE i.document_id = d.id), '0') AS quantity_kg
				FROM stock_documents d
				LEFT JOIN stock_documents p ON p.id = d.internal_pair_document_id
				LEFT JOIN customers cust ON cust.id = d.customer_id
				WHERE 1 = 1
				""".formatted(EFFECTIVE_PAYMENT_STATUS) + shops.shopOnly("d"));
		List<Object> args = new ArrayList<>();
		if (type != null && !type.isBlank()) {
			sql.append(" AND d.document_type = ?");
			args.add(type);
		}
		if (!internalHistory && "PURCHASE".equals(type)) {
			String buybackExists = "EXISTS (SELECT 1 FROM stock_document_items i WHERE i.document_id=d.id AND i.buyback=1)";
			if ("customer".equals(purchaseSource)) sql.append(" AND ").append(buybackExists);
			if ("standard".equals(purchaseSource)) sql.append(" AND NOT ").append(buybackExists);
		}
		switch (bucket) {
			case "internal-history" -> sql.append(" AND d.is_internal = 1 AND d.status = 'CONFIRMED' AND d.trashed_at IS NULL");
			case "trash" -> sql.append(" AND d.trashed_at IS NOT NULL");
			case "draft" -> sql.append(" AND d.trashed_at IS NULL AND d.status = 'DRAFT'");
			case "voided" -> sql.append(" AND d.trashed_at IS NULL AND d.status = 'CANCELLED'");
			case "partial" -> sql.append(
					" AND d.trashed_at IS NULL AND d.status = 'CONFIRMED' AND effective_payment_status = 'PARTIAL'");
			case "paid" -> sql.append(
					" AND d.trashed_at IS NULL AND d.status = 'CONFIRMED' AND effective_payment_status = 'PAID'");
			case "unpaid" -> sql.append(
					" AND d.trashed_at IS NULL AND d.status = 'CONFIRMED' AND effective_payment_status = 'UNPAID'");
			default -> sql.append(" AND d.trashed_at IS NULL");
		}
		if (from != null) {
			sql.append(" AND d.document_date >= ?");
			args.add(SqlDialect.bindDateTime(from.atStartOfDay()));
		}
		if (to != null) {
			sql.append(" AND d.document_date < ?");
			args.add(SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay()));
		}
		if (query != null && !query.isBlank()) {
			sql.append("""
					 AND (d.document_code LIKE ?
					   OR search_key(d.counterparty_name) LIKE search_key(?)
					   OR search_key(cust.name) LIKE search_key(?)
					   OR IFNULL(cust.phone, '') LIKE ?)
					""");
			String like = "%" + query.trim() + "%";
			args.add(like);
			args.add(like);
			args.add(like);
			args.add(like);
		}
		if ("trash".equals(bucket)) {
			sql.append(" ORDER BY d.trashed_at DESC, d.id DESC LIMIT 500");
		} else {
			sql.append(" ORDER BY d.document_date DESC, d.id DESC");
			if (!(completeRange && working != null && "SALE".equals(type))) {
				sql.append(" LIMIT 500");
			}
		}
		return jdbc.query(sql.toString(), (rs, i) -> new DocumentSummary(
				rs.getLong("id"),
				rs.getString("document_code"),
				rs.getString("document_type"),
				rs.getString("status"),
				SqlDialect.readDateTime(rs, "document_date"),
				rs.getString("counterparty_name"),
				SqlDialect.readNullableLong(rs, "customer_id"),
				rs.getBigDecimal("total_amount"),
				rs.getString("effective_payment_status"),
				rs.getBoolean("is_internal"),
				SqlDialect.readNullableLong(rs, "internal_pair_document_id"),
				rs.getString("pair_code"),
				SqlDialect.readDateTime(rs, "trashed_at"),
				rs.getBigDecimal("quantity_kg"), rs.getBoolean("buyback")),
				args.toArray());
	}

	@Transactional
	public DocumentDto moveToTrash(long id) {
		DocRow doc = lock(id);
		boolean reversed = "CONFIRMED".equals(doc.status()) && reversedBy(id) != null;
		if (!"CANCELLED".equals(doc.status()) && !reversed) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Chỉ chuyển phiếu đã hủy hoặc đã đảo vào thùng rác", null);
		}
		LocalDateTime already = SqlDialect.queryDateTime(jdbc,
				"SELECT trashed_at FROM stock_documents WHERE id = ?", id);
		if (already != null) {
			return get(id);
		}
		jdbc.update("UPDATE stock_documents SET trashed_at = ? WHERE id = ?",
				SqlDialect.bindDateTime(LocalDateTime.now(clock)), id);
		audit.record(CurrentAdmin.get().id(), "TRASH_DOCUMENT", "stock_documents",
				String.valueOf(id), "Chuyển thùng rác " + doc.code());
		return get(id);
	}

	@Transactional
	public DocumentDto restoreFromTrash(long id) {
		DocRow doc = lock(id);
		LocalDateTime trashed = SqlDialect.queryDateTime(jdbc,
				"SELECT trashed_at FROM stock_documents WHERE id = ?", id);
		if (trashed == null) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phiếu không nằm trong thùng rác", null);
		}
		jdbc.update("UPDATE stock_documents SET trashed_at = NULL WHERE id = ?", id);
		audit.record(CurrentAdmin.get().id(), "RESTORE_DOCUMENT", "stock_documents",
				String.valueOf(id), "Khôi phục khỏi thùng rác " + doc.code());
		return get(id);
	}

	/** Xóa cứng phiếu trong thùng rác quá 90 ngày (chỉ khi không còn ràng buộc kho/thu). */
	@Transactional
	public int purgeExpiredTrash() {
		LocalDateTime cutoff = LocalDateTime.now(clock).minusDays(TRASH_RETENTION_DAYS);
		List<Long> ids = jdbc.queryForList("""
				SELECT d.id FROM stock_documents d
				WHERE d.trashed_at IS NOT NULL AND d.trashed_at < ?
				  AND d.status IN ('DRAFT', 'CANCELLED')
				  AND NOT EXISTS (SELECT 1 FROM stock_movements m WHERE m.document_id = d.id)
				  AND NOT EXISTS (SELECT 1 FROM sales_payments p WHERE p.document_id = d.id)
				""", Long.class, SqlDialect.bindDateTime(cutoff));
		int removed = 0;
		for (Long id : ids) {
			Long owner = jdbc.queryForObject("SELECT shop_id FROM stock_documents WHERE id = ?", Long.class, id);
			if (owner == null || owner != shops.currentId()) {
				continue;
			}
			jdbc.update("DELETE FROM stock_document_items WHERE document_id = ?", id);
			jdbc.update("""
					DELETE FROM financial_transactions
					WHERE reference_type = 'STOCK_DOCUMENT' AND reference_id = ?
					""", id);
			jdbc.update("DELETE FROM stock_documents WHERE id = ?", id);
			removed++;
		}
		if (removed > 0) {
			audit.record(CurrentAdmin.get().id(), "PURGE_TRASH", "stock_documents", null,
					"Xóa cứng " + removed + " phiếu quá " + TRASH_RETENTION_DAYS + " ngày trong thùng rác");
		}
		return removed;
	}

	@Transactional(readOnly = true)
	public DocumentDto get(long id) {
		DocumentDto dto = loadDocument(id);
		Long owner = jdbc.queryForObject("SELECT shop_id FROM stock_documents WHERE id = ?", Long.class, id);
		if (owner == null || owner != shops.currentId()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy phiếu", null);
		}
		return dto;
	}

	public DocumentDto getForView(long id) {
		DocumentDto dto = get(id);
		YearEndBalanceService.Period working = workingPeriod();
		if (working != null && (!working.started() || dto.documentDate().toLocalDate().isBefore(working.periodFrom())
				|| dto.documentDate().toLocalDate().isAfter(working.periodTo()))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phiếu không thuộc năm đang khóa", null);
		}
		return dto;
	}

	@Transactional(readOnly = true)
	public DocumentDto getSupplierPurchaseHistory(long id) {
		DocumentDto doc = get(id);
		if (!"PURCHASE".equals(doc.documentType()) || doc.internal() || doc.supplierId() == null
				|| doc.reversalOfDocumentId() != null || doc.trashedAt() != null) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy phiếu của nhà cung cấp", null);
		}
		return doc;
	}

	@Transactional(readOnly = true)
	public DocumentDto getInternalPurchaseHistory(long id) {
		shops.requireManufacturing();
		DocumentDto doc = get(id);
		if (!doc.internal() || !"PURCHASE".equals(doc.documentType()) || !"CONFIRMED".equals(doc.status()) || doc.trashedAt() != null) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy phiếu nhập nội bộ", null);
		}
		return doc;
	}

	private static final String PURCHASE_OFFSET = """
			COALESCE((SELECT decimal_sum(o.amount) FROM customer_supplier_offsets o
			          WHERE o.purchase_id=d.id AND o.void_reason IS NULL), '0')
			""";

	private static final String PURCHASE_SETTLED = """
			decimal_add(%s, COALESCE((
			    SELECT decimal_sum(decimal_add(f.amount, f.supplier_discount_amount)) FROM financial_transactions f
			    WHERE f.reference_type='STOCK_DOCUMENT' AND f.reference_id=d.id
			      AND f.category='PURCHASE_PAYMENT' AND f.status='CONFIRMED'
			), '0'))
			""".formatted(PURCHASE_OFFSET);

	private static final String EFFECTIVE_PAYMENT_STATUS = """
			CASE WHEN d.document_type='PURCHASE' AND d.status='CONFIRMED' AND d.is_internal=0
			      AND d.reversal_of_document_id IS NULL THEN
			    CASE WHEN decimal_compare(%s, d.total_amount)>=0 THEN 'PAID'
			         WHEN decimal_compare(%s, '0')>0 THEN 'PARTIAL' ELSE 'UNPAID' END
			     ELSE d.payment_status END
			""".formatted(PURCHASE_SETTLED, PURCHASE_SETTLED);

	private DocumentDto loadDocument(long id) {
		List<DocumentDto> rows = jdbc.query("""
				SELECT d.*, p.document_code AS pair_code, %s AS effective_payment_status,
				       CASE WHEN d.document_type='PURCHASE' THEN %s ELSE '0' END AS offset_amount
				FROM stock_documents d
				LEFT JOIN stock_documents p ON p.id = d.internal_pair_document_id
				WHERE d.id = ?
				""".formatted(EFFECTIVE_PAYMENT_STATUS, PURCHASE_OFFSET), (rs, i) -> new DocumentDto(
				rs.getLong("id"),
				rs.getString("document_code"),
				rs.getString("document_type"),
				rs.getString("status"),
				SqlDialect.readDateTime(rs, "document_date"),
				rs.getString("counterparty_name"),
				SqlDialect.readNullableLong(rs, "customer_id"),
				rs.getString("issued_by"),
				rs.getString("received_by"),
				rs.getString("reason"),
				rs.getBigDecimal("subtotal"),
				rs.getBigDecimal("discount_amount"),
				rs.getBigDecimal("total_amount"),
				paid(rs.getLong("id"), rs.getString("document_type")),
				rs.getString("effective_payment_status"),
				rs.getString("payment_method"),
				SqlDialect.readNullableLong(rs, "reversal_of_document_id"),
				reversedBy(rs.getLong("id")),
				SqlDialect.readDateTime(rs, "confirmed_at"),
				rs.getString("notes"),
				items(rs.getLong("id")),
				payments(rs.getLong("id"), rs.getString("document_type")),
				rs.getBoolean("is_internal"),
				SqlDialect.readNullableLong(rs, "internal_pair_document_id"),
				rs.getString("pair_code"),
				SqlDialect.readDateTime(rs, "trashed_at"),
				rs.getBoolean("paper_source"), SqlDialect.readNullableLong(rs, "supplier_id"), rs.getBigDecimal("freight_amount"),
				rs.getBigDecimal("offset_amount")), id);
		if (rows.isEmpty()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy phiếu", null);
		}
		return rows.get(0);
	}

	// ---------- Draft lifecycle ----------

	@Transactional
	public String ensureCommonAluminum() {
		jdbc.update("""
				INSERT INTO product_categories (shop_id, name)
				SELECT id, 'Nhôm chung' FROM shops WHERE code IN ('MANUFACTURING', 'DISTRIBUTION')
				ON CONFLICT(shop_id, name) DO NOTHING
				""");
		String code = jdbc.queryForObject("SELECT MIN(product_code) FROM products WHERE common_material = 1", String.class);
		if (code == null) code = jdbc.queryForObject("SELECT printf('SP-%04d', COALESCE(MAX(CAST(substr(product_code,4) AS INTEGER)),0)+1) FROM products WHERE upper(substr(product_code,1,3)) IN ('NH-','SP-') AND substr(product_code,4) <> '' AND substr(product_code,4) NOT GLOB '*[^0-9]*'", String.class);
		jdbc.update("""
				INSERT INTO products (shop_id, product_code, name, base_unit_name, common_material)
				SELECT id, ?, 'Nhôm chung', 'kg', 1 FROM shops WHERE code IN ('MANUFACTURING', 'DISTRIBUTION')
				ON CONFLICT(shop_id, product_code) DO NOTHING
				""", code);
		jdbc.update("""
				INSERT INTO product_units (product_id, unit_name, factor_to_base, is_base_unit, is_default_selling_unit)
				SELECT p.id, u.name, u.factor, u.is_base, u.is_default
				FROM products p
				CROSS JOIN (
				    SELECT 'tạ' AS name, '100' AS factor, 0 AS is_base, 0 AS is_default
				    UNION ALL SELECT 'tấn', '1000', 0, 0
				) u
				WHERE p.common_material = 1
				ON CONFLICT(product_id, unit_name) DO NOTHING
				""");
		return code;
	}

	@Transactional
	public DocumentDto saveAndConfirm(Long id, DocumentRequest request) {
		rejectInternalTransfer(request);
		if (!(shops.isDistribution() && "SALE".equals(request.documentType()))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chỉ áp dụng cho phiếu bán Phân phối", null);
		}
		DocumentDto saved = id == null ? createDraft(request) : updateDraft(id, request);
		return "CONFIRMED".equals(saved.status()) ? saved : confirm(saved.id());
	}

	@Transactional
	public List<DocumentDto> createMonthlySales(List<DocumentRequest> requests) {
		var month = java.time.YearMonth.from(requests.get(0).documentDate());
		var customer = requests.get(0).customerId();
		if (customer == null || requests.stream().anyMatch(request -> !"SALE".equals(request.documentType())
				|| Boolean.TRUE.equals(request.internal()) || !customer.equals(request.customerId())
				|| !month.equals(java.time.YearMonth.from(request.documentDate())))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chọn một khách hàng và các ngày giao trong cùng tháng", null);
		}
		return requests.stream().map(request -> shops.isDistribution()
				? saveAndConfirm(null, request) : createDraft(request)).toList();
	}

	@Transactional
	public List<DocumentDto> createWorkshopSaleDrafts(List<DocumentRequest> requests) {
		shops.requireManufacturing();
		LocalDate day = requests.get(0).documentDate().toLocalDate();
		var keys = new java.util.HashSet<String>();
		for (int index = 0; index < requests.size(); index++) {
			var request = requests.get(index);
			var firstLine = request.items().get(0);
			var price = firstLine == null ? BigDecimal.ZERO : firstLine.unitPrice();
			if (!"SALE".equals(request.documentType()) || Boolean.TRUE.equals(request.internal())
					|| request.customerId() == null || !day.equals(request.documentDate().toLocalDate())
					|| request.idempotencyKey() == null || !request.idempotencyKey().startsWith("workshop-sale:")
					|| !keys.add(request.idempotencyKey()) || price.signum() <= 0
					|| request.items().stream().anyMatch(item -> item == null || !"KG".equals(item.pricingBasis())
							|| !"kg".equals(item.billingUnit()) || item.unitPrice().compareTo(price) != 0)) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Phiếu " + (index + 1) + ": kiểm tra khách hàng, ngày giao chung và đơn giá theo kg.", null);
			}
		}
		return requests.stream().map(this::saveWorkshopSaleDraft).toList();
	}

	private DocumentDto saveWorkshopSaleDraft(DocumentRequest request) {
		List<Long> previous = jdbc.queryForList("SELECT id FROM stock_documents WHERE idempotency_key = ?",
				Long.class, request.idempotencyKey());
		if (previous.isEmpty()) return createDraft(request);
		var saved = get(previous.get(0));
		if (!"SALE".equals(saved.documentType()) || "CANCELLED".equals(saved.status())
				|| !java.util.Objects.equals(saved.customerId(), request.customerId())
				|| !saved.documentDate().equals(request.documentDate())
				|| !java.util.Objects.equals(saved.issuedBy(), blank(request.issuedBy()))
				|| !java.util.Objects.equals(saved.receivedBy(), blank(request.receivedBy()))
				|| saved.discountAmount().compareTo(java.util.Objects.requireNonNullElse(request.discountAmount(), BigDecimal.ZERO)) != 0
				|| saved.items().size() != request.items().size()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phiếu đã lưu trước đó. Hãy kiểm tra danh sách phiếu bán.", null);
		}
		for (int i = 0; i < saved.items().size(); i++) {
			var line = saved.items().get(i);
			var input = request.items().get(i);
			if (!line.productId().equals(input.productId()) || !line.categoryId().equals(input.categoryId())
					|| !line.unitId().equals(input.unitId()) || line.quantityDocument().compareTo(input.quantityDocument()) != 0
					|| line.unitPrice().compareTo(input.unitPrice()) != 0
					|| line.lineDiscount().compareTo(java.util.Objects.requireNonNullElse(input.lineDiscount(), BigDecimal.ZERO)) != 0) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Dòng hàng khác phiếu đã lưu. Hãy kiểm tra danh sách phiếu bán.", null);
			}
		}
		return saved;
	}

	@Transactional
	public List<DocumentDto> createMonthlyPurchases(List<DocumentRequest> requests) {
		var month = java.time.YearMonth.from(requests.get(0).documentDate());
		requests.forEach(StockDocumentService::rejectInternalTransfer);
		if (requests.stream().anyMatch(request -> !"PURCHASE".equals(request.documentType())
				|| !month.equals(java.time.YearMonth.from(request.documentDate())))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Các phiếu nhập phải cùng tháng", null);
		}
		return requests.stream().map(this::createDraft).toList();
	}

	@Transactional
	public DocumentDto createDraft(DocumentRequest request) {
		return createDraft(request, false);
	}

	private DocumentDto createDraft(DocumentRequest request, boolean allowLockedMonth) {
		rejectInternalTransfer(request);
		requireWorkingDate(request.documentDate(), allowLockedMonth);
		assertYearNotClosed(request.documentDate());
		requireSupported(request.documentType());
		requirePurchaseReceivedBy(request);
		if (!shops.isDistribution()) assertFactoryYearOpen(request.documentDate());
		if (request.idempotencyKey() != null && !request.idempotencyKey().isBlank()) {
			List<Long> existing = jdbc.queryForList(
					"SELECT id FROM stock_documents WHERE idempotency_key = ?", Long.class, request.idempotencyKey());
			if (!existing.isEmpty()) {
				return get(existing.get(0));
			}
		}
		List<Line> lines = buildLines(request);
		Totals totals = totals(lines, request.discountAmount());
		Long customerId = resolveCustomerId(request);
		String counterparty = resolveCounterpartyName(request, customerId);
		String code = sequences.nextCode(request.documentType(), request.documentDate().toLocalDate());
		long id = insertReturningId("""
				INSERT INTO stock_documents (document_code, document_type, status, document_date,
				    counterparty_name, customer_id, issued_by, received_by, reason, subtotal, discount_amount,
				    total_amount, payment_status, payment_method, idempotency_key, notes, shop_id, paper_source, freight_amount, supplier_id)
				VALUES (?, ?, 'DRAFT', ?, ?, ?, ?, ?, ?, ?, ?, ?, 'UNPAID', ?, ?, ?, ?, ?, ?, ?)
				""",
				code, request.documentType(), SqlDialect.bindDateTime(request.documentDate()),
				counterparty, customerId, blank(request.issuedBy()), blank(request.receivedBy()),
				blank(request.reason()), totals.subtotal(), totals.discount(), totals.total(),
				blank(request.paymentMethod()), blank(request.idempotencyKey()), blank(request.notes()),
				shops.currentId(), usesPaperSourceByDefault(request.documentType()) || Boolean.TRUE.equals(request.paperSource()),
				java.util.Objects.requireNonNullElse(freightFor(request), BigDecimal.ZERO),
				supplierFor(request, counterparty));
		insertLines(id, lines);
		audit.record(CurrentAdmin.get().id(), "CREATE_" + request.documentType(), "stock_documents",
				String.valueOf(id), "Tạo phiếu nháp " + code);
		return get(id);
	}

	@Transactional
	public DocumentDto updateDraft(long id, DocumentRequest request) {
		rejectInternalTransfer(request);
		DocRow doc = lock(id);
		requireExternalDraft(id);
		requireWorkingDate(doc.date());
		requireWorkingDate(request.documentDate());
		assertYearNotClosed(doc.date());
		assertYearNotClosed(request.documentDate());
		StockConfirmationPolicy.requireDraft(doc.status());
		if (!shops.isDistribution()) {
			assertFactoryYearOpen(doc.date());
			assertFactoryYearOpen(request.documentDate());
		}
		if (!doc.type().equals(request.documentType())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không đổi loại phiếu được", null);
		}
		requirePurchaseReceivedBy(request);
		List<Line> lines = buildLines(request);
		Totals totals = totals(lines, request.discountAmount());
		Long customerId = resolveCustomerId(request);
		String counterparty = resolveCounterpartyName(request, customerId);
		Long supplierId = supplierFor(request, counterparty);
		jdbc.update("""
				UPDATE stock_documents
				SET document_date = ?, counterparty_name = ?, customer_id = ?, issued_by = ?, received_by = ?, reason = ?,
				    subtotal = ?, discount_amount = ?, total_amount = ?, payment_method = ?, notes = ?,
				    paper_source = CASE WHEN document_type IN ('PURCHASE', 'SALE') THEN 1 ELSE COALESCE(?, paper_source) END,
				    freight_amount = COALESCE(?, freight_amount),
				    supplier_id = CASE WHEN document_type = 'PURCHASE' AND counterparty_name IS ?
				        THEN COALESCE(supplier_id, ?) ELSE ? END
				WHERE id = ?
				""",
				SqlDialect.bindDateTime(request.documentDate()), counterparty, customerId,
				blank(request.issuedBy()), blank(request.receivedBy()), blank(request.reason()),
				totals.subtotal(), totals.discount(), totals.total(), blank(request.paymentMethod()),
				blank(request.notes()), request.paperSource(), freightFor(request), counterparty, supplierId, supplierId, id);
		jdbc.update("DELETE FROM stock_document_items WHERE document_id = ?", id);
		insertLines(id, lines);
		audit.record(CurrentAdmin.get().id(), "UPDATE_" + doc.type(), "stock_documents",
				String.valueOf(id), "Sửa phiếu nháp " + doc.code());
		return get(id);
	}

	private Long supplierFor(DocumentRequest request, String counterparty) {
		return "PURCHASE".equals(request.documentType())
				? SupplierController.findByName(jdbc, shops.currentId(), counterparty) : null;
	}

	private static boolean usesPaperSourceByDefault(String type) {
		return "PURCHASE".equals(type) || "SALE".equals(type);
	}

	private BigDecimal freightFor(DocumentRequest request) {
		boolean eligible = "PURCHASE".equals(request.documentType());
		BigDecimal amount = request.freightAmount();
		if (amount != null && (amount.signum() < 0 || (!eligible && amount.signum() > 0))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Cước vận chuyển phải từ 0 trở lên và chỉ áp dụng cho phiếu nhập nhà cung cấp", null);
		}
		return eligible ? amount : BigDecimal.ZERO;
	}

	@Transactional
	public DocumentDto editConfirmed(long id, DocumentRequest request) {
		DocRow doc = lock(id);
		requireWorkingDate(doc.date());
		requireWorkingDate(request.documentDate());
		if (!"CONFIRMED".equals(doc.status()) || !Set.of("PURCHASE", "SALE").contains(doc.type())
				|| !doc.type().equals(request.documentType())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chỉ sửa phiếu nhập hoặc bán đã xác nhận", null);
		}
		LocalDateTime now = LocalDateTime.now(clock);
		LocalDateTime confirmedAt = SqlDialect.queryDateTime(jdbc,
				"SELECT confirmed_at FROM stock_documents WHERE id = ?", id);
		StockEditPolicy.requireValidConfirmation(confirmedAt, now);
		Boolean internal = jdbc.queryForObject("SELECT is_internal FROM stock_documents WHERE id = ?", Boolean.class, id);
		if (Boolean.TRUE.equals(internal) || Boolean.TRUE.equals(request.internal())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Phiếu chuyển nội bộ cần đảo cả cặp phiếu trước khi lập lại", null);
		}
		if (!shops.isDistribution()) {
			assertFactoryYearOpen(doc.date());
			assertFactoryYearOpen(request.documentDate());
		}
		assertYearNotClosed(doc.date());
		assertYearNotClosed(request.documentDate());
		if (request.documentDate().toLocalDate().isAfter(doc.date().toLocalDate())
				&& payments(id, doc.type()).stream().anyMatch(payment ->
						payment.paymentDate().toLocalDate().isBefore(request.documentDate().toLocalDate()))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Ngày lập phiếu không được sau ngày đã thanh toán", null);
		}
		BigDecimal paidAmount = paid(id, doc.type());
		if ("PURCHASE".equals(doc.type()) && Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS(SELECT 1 FROM stock_document_items p WHERE p.document_id=? AND p.buyback=1
				  AND (p.buyback_opening_kg IS NULL OR decimal_compare(p.buyback_opening_kg,p.quantity_base)<>0
				    OR EXISTS(SELECT 1 FROM stock_document_items s WHERE s.buyback_lot_id=p.id)))
				""", Boolean.class,id))) throw lotError("Lô mua lại đã đối chiếu hoặc đã gắn phiếu bán");
		BigDecimal newTotal = totals(buildLines(request), request.discountAmount()).total();
		if (paidAmount.compareTo(newTotal) > 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Tổng tiền sửa không được thấp hơn số tiền đã thanh toán", null);
		}
		List<StoredItem> oldItems = storedItems(id);
		var deferredPurchaseRemovals = new java.util.LinkedHashMap<StoredItem, BigDecimal>();
		oldItems.sort(Comparator.comparingLong(StoredItem::productId)
				.thenComparingLong(StoredItem::categoryId).thenComparingLong(StoredItem::id));
		for (StoredItem item : oldItems) {
			List<BigDecimal> deltas = jdbc.queryForList(
					"SELECT quantity_delta_base FROM stock_movements WHERE document_item_id = ?", BigDecimal.class, item.id());
			for (BigDecimal delta : deltas) {
				Balance balance = lockBalance(item.productId(), item.categoryId());
				BigDecimal quantity;
				if (shops.isDistribution() && "PURCHASE".equals(doc.type())) {
					quantity = balance.quantity().subtract(delta);
					if (quantity.signum() < 0) {
						// Rebuild the receipt before removing stock already delivered; the final check stays in this transaction.
						deferredPurchaseRemovals.merge(item, quantity.negate(), BigDecimal::add);
						quantity = BigDecimal.ZERO;
					}
				} else {
					quantity = InventoryMath.applyDelta(balance.quantity(), delta.negate());
				}
				BigDecimal cost = balance.cost();
				if (!shops.isDistribution() && "PURCHASE".equals(doc.type())) {
					BigDecimal oldCost = jdbc.queryForObject(
							"SELECT cost_per_base_snapshot FROM stock_document_items WHERE id = ?", BigDecimal.class, item.id());
					cost = InventoryMath.averageAfterRemoval(balance.quantity(), balance.cost(), delta, oldCost);
				}
				jdbc.update("UPDATE stock_balances SET quantity_base = ?, average_cost_per_base = ? WHERE product_id = ? AND category_id = ?",
						quantity, cost, item.productId(), item.categoryId());
			}
		}
		jdbc.update("DELETE FROM stock_movements WHERE document_id = ?", id);
		jdbc.update("UPDATE stock_documents SET status = 'DRAFT' WHERE id = ?", id);
		updateDraft(id, request);
		confirm(id);
		for (var deferred : deferredPurchaseRemovals.entrySet()) {
			StoredItem item = deferred.getKey();
			Balance balance = lockBalance(item.productId(), item.categoryId());
			BigDecimal quantity = InventoryMath.applyDelta(balance.quantity(), deferred.getValue().negate());
			jdbc.update("UPDATE stock_balances SET quantity_base = ? WHERE product_id = ? AND category_id = ?",
					quantity, item.productId(), item.categoryId());
		}
		jdbc.update("UPDATE stock_documents SET confirmed_at = ?, payment_status = ? WHERE id = ?",
				SqlDialect.bindDateTime(confirmedAt), newTotal.signum() == 0 || paidAmount.compareTo(newTotal) == 0 ? "PAID"
						: paidAmount.signum() > 0 ? "PARTIAL" : "UNPAID", id);
		audit.record(CurrentAdmin.get().id(), "EDIT_CONFIRMED_" + doc.type(), "stock_documents",
				String.valueOf(id), "Sửa phiếu " + doc.code());
		return get(id);
	}

	private void assertYearNotClosed(LocalDateTime date) {
		String day = SqlDialect.bindDate(date.toLocalDate());
		Integer closed = jdbc.queryForObject("""
				SELECT COUNT(*) FROM year_end_balances
				WHERE shop_id = ? AND period_from <= ? AND period_to >= ?
				""", Integer.class, shops.currentId(), day, day);
		if (closed != null && closed > 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Ngày phiếu thuộc kỳ đã chốt", null);
		}
		if (shops.isDistribution()) {
			Integer stockClosed = jdbc.queryForObject("""
					SELECT COUNT(*) FROM distribution_period_closings
					WHERE shop_id = ? AND period_from <= ? AND period_to >= ?
					""", Integer.class, shops.currentId(), day, day);
			if (stockClosed != null && stockClosed > 0) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Ngày phiếu thuộc kỳ đã chốt kho", null);
			}
		}
	}

	@Transactional
	public DocumentDto cancelDraft(long id) {
		DocRow doc = lock(id);
		requireWorkingDate(doc.date());
		StockConfirmationPolicy.requireDraft(doc.status());
		jdbc.update("UPDATE stock_documents SET status = 'CANCELLED', cancelled_at = ? WHERE id = ?",
				SqlDialect.bindDateTime(LocalDateTime.now(clock)), id);
		audit.record(CurrentAdmin.get().id(), "CANCEL_DRAFT", "stock_documents",
				String.valueOf(id), "Hủy phiếu nháp " + doc.code());
		return get(id);
	}

	// ---------- Confirm ----------

	@Transactional
	public DocumentDto confirm(long id) {
		return confirm(id, false);
	}

	@Transactional
	public int confirmSales(List<Long> ids) {
		return confirmDrafts(ids, "SALE", "bán");
	}

	@Transactional
	public int confirmPurchases(List<Long> ids) {
		return confirmDrafts(ids, "PURCHASE", "nhập");
	}

	private int confirmDrafts(List<Long> ids, String type, String label) {
		List<Long> uniqueIds = ids.stream().distinct().sorted().toList();
		for (long id : uniqueIds) {
			DocRow doc = lock(id);
			if (!type.equals(doc.type()) || !"DRAFT".equals(doc.status())) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Phiếu " + doc.code() + " không còn là phiếu " + label + " nháp.", null);
			}
			confirm(id);
		}
		return uniqueIds.size();
	}

	private DocumentDto confirm(long id, boolean allowLockedMonth) {
		DocRow doc = lock(id);
		requireWorkingDate(doc.date(), allowLockedMonth);
		requireExternalDraft(id);
		assertYearNotClosed(doc.date());
		StockConfirmationPolicy.requireDraft(doc.status());
		if (!shops.isDistribution()) assertFactoryYearOpen(doc.date());
		List<StoredItem> items = storedItems(id);
		if (items.isEmpty()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phiếu chưa có dòng hàng", null);
		}
		if ("SALE".equals(doc.type())) {
			if (Boolean.TRUE.equals(jdbc.queryForObject("""
					SELECT EXISTS(SELECT 1 FROM stock_document_items s LEFT JOIN buyback_lots l ON l.id=s.buyback_lot_id
					  WHERE s.document_id=? AND s.buyback_lot_id IS NOT NULL GROUP BY s.buyback_lot_id
					  HAVING l.remaining IS NULL OR decimal_compare(decimal_sum(s.buyback_kg),l.remaining)>0)
					""", Boolean.class,id))) throw lotError("Lô mua lại không còn đủ kg. Hãy sửa số kg trước khi xác nhận");
			Integer areaLines = jdbc.queryForObject("""
					SELECT COUNT(*) FROM stock_document_items
					WHERE document_id = ? AND (billing_unit = 'm2' OR unit_name_snapshot IN ('m²', 'm2'))
					""", Integer.class, id);
			if (areaLines != null && areaLines > 0) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Đã ngừng bán theo m². Hãy sửa phiếu nháp thành bán theo cân trước khi xác nhận", null);
			}
		}
		items.sort(Comparator
				.comparingLong(StoredItem::productId)
				.thenComparingLong(StoredItem::categoryId)
				.thenComparingLong(StoredItem::id));
		LocalDateTime now = LocalDateTime.now(clock);
		LocalDate documentDay = doc.date().toLocalDate();
		// Xưởng ghi khối lượng thành phẩm đã giao để quyết toán cuối năm.
		// Các phiếu cũ vẫn giữ biến động kho lịch sử; phiếu mới không trừ kho theo ngày.
		boolean periodicManufacturingSale = StockConfirmationPolicy.skipsStock(shops.isDistribution(), doc.type());
		if (periodicManufacturingSale) {
			Long customerId = jdbc.queryForObject(
					"SELECT customer_id FROM stock_documents WHERE id = ?", Long.class, id);
			if (customerId == null) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Gắn khách mua vào phiếu để thống kê kg và công nợ theo người", null);
			}
		}
		for (StoredItem item : items) {
			if (periodicManufacturingSale) {
				jdbc.update("""
					UPDATE stock_document_items
					SET cost_per_base_snapshot = NULL, cost_total_snapshot = NULL,
					    purchase_price_id = NULL, standard_cost_per_base_snapshot = NULL,
					    standard_cost_total_snapshot = NULL
					WHERE id = ?
					""", item.id());
				continue;
			}
			Balance balance = lockBalance(item.productId(), item.categoryId());
			BigDecimal costPerBase;
			BigDecimal delta;
			BigDecimal newQuantity;
			BigDecimal newCost;
			String movementType;
			if (shops.isDistribution()) {
				boolean incoming = "PURCHASE".equals(doc.type()) || "ADJUSTMENT_IN".equals(doc.type());
				delta = incoming ? item.quantityBase() : item.quantityBase().negate();
				try {
					newQuantity = InventoryMath.applyDelta(balance.quantity(), delta);
				} catch (BusinessException exception) {
					if ("SALE".equals(doc.type()) && exception.getCode() == ErrorCode.INSUFFICIENT_STOCK) {
						String productName = jdbc.queryForObject(
								"SELECT product_code_snapshot || ' - ' || product_name_snapshot || ' (loại ' || category_name_snapshot || ')' FROM stock_document_items WHERE id = ?",
								String.class, item.id());
						throw new BusinessException(ErrorCode.INSUFFICIENT_STOCK,
								"Không đủ hàng để bán hóa đơn này: " + productName + ". Tồn kho hiện còn "
										+ balance.quantity().stripTrailingZeros().toPlainString() + " kg; phiếu cần "
										+ item.quantityBase().stripTrailingZeros().toPlainString() + " kg.", exception.getDetails());
					}
					throw exception;
				}
				newCost = BigDecimal.ZERO;
				costPerBase = "PURCHASE".equals(doc.type())
						? item.lineTotal().divide(item.quantityBase(), InventoryMath.COST_SCALE, InventoryMath.ROUNDING)
						: BigDecimal.ZERO;
				movementType = incoming ? "IN" : "OUT";
			} else if ("PURCHASE".equals(doc.type()) || "ADJUSTMENT_IN".equals(doc.type())) {
				costPerBase = item.lineTotal().divide(item.quantityBase(), InventoryMath.COST_SCALE, InventoryMath.ROUNDING);
				if ("PURCHASE".equals(doc.type())) {
					newCost = InventoryMath.weightedAverageCost(
							balance.quantity(), balance.cost(), item.quantityBase(), costPerBase);
				} else {
					costPerBase = balance.cost();
					newCost = balance.cost();
				}
				newQuantity = InventoryMath.applyDelta(balance.quantity(), item.quantityBase());
				delta = item.quantityBase();
				movementType = "IN";
			} else {
				costPerBase = balance.cost();
				newQuantity = InventoryMath.applyDelta(balance.quantity(), item.quantityBase().negate());
				newCost = balance.cost();
				delta = item.quantityBase().negate();
				movementType = "OUT";
			}
			BigDecimal costTotal = "PURCHASE".equals(doc.type())
					? item.lineTotal()
					: InventoryMath.costTotal(item.quantityBase(), costPerBase);
			boolean recordCost = !shops.isDistribution() || "PURCHASE".equals(doc.type());
			ResolvedPrice standard = recordCost ? purchasePrices.resolve(item.categoryId(), documentDay) : null;
			BigDecimal standardPerBase = standard == null ? null : standard.pricePerBase();
			BigDecimal standardTotal = standardPerBase == null
					? null
					: InventoryMath.costTotal(item.quantityBase(), standardPerBase);
			jdbc.update("""
					UPDATE stock_document_items
					SET cost_per_base_snapshot = ?, cost_total_snapshot = ?,
					    purchase_price_id = ?, standard_cost_per_base_snapshot = ?,
					    standard_cost_total_snapshot = ?
					WHERE id = ?
					""", recordCost ? costPerBase : null, recordCost ? costTotal : null,
					standard == null ? null : standard.priceId(),
					standardPerBase, standardTotal, item.id());
			jdbc.update("""
					UPDATE stock_balances SET quantity_base = ?, average_cost_per_base = ?
					WHERE product_id = ? AND category_id = ?
					""", newQuantity, newCost, item.productId(), item.categoryId());
			jdbc.update("""
					INSERT INTO stock_movements (document_id, document_item_id, product_id, category_id,
					    movement_type, quantity_delta_base, unit_cost, movement_at)
					VALUES (?, ?, ?, ?, ?, ?, ?, ?)
					""", id, item.id(), item.productId(), item.categoryId(), movementType, delta, costPerBase,
					SqlDialect.bindDateTime(doc.date()));
		}
		jdbc.update("""
				UPDATE stock_documents
				SET status = 'CONFIRMED', confirmed_at = ?, version = version + 1,
				    payment_status = CASE WHEN decimal_compare(total_amount, '0') = 0 THEN 'PAID' ELSE payment_status END
				WHERE id = ?
				""", SqlDialect.bindDateTime(now), id);
		audit.record(CurrentAdmin.get().id(), "CONFIRM_" + doc.type(), "stock_documents",
				String.valueOf(id), "Xác nhận phiếu " + doc.code());
		DocumentDto confirmed = get(id);
		if ("PURCHASE".equals(doc.type())) recordPurchaseFreight(confirmed);
		return confirmed;
	}

	private void recordPurchaseFreight(DocumentDto document) {
		if (document.freightAmount().signum() == 0) {
			voidPurchaseFreight(document.id());
			return;
		}
		BigDecimal weight = document.items().stream().map(ItemDto::quantityBase).reduce(BigDecimal.ZERO, BigDecimal::add);
		String supplier = document.counterpartyName() == null ? "Chưa ghi" : document.counterpartyName();
		String description = "Cước vận chuyển · Phiếu " + document.documentCode() + " · NCC " + supplier
				+ " · Ngày nhập " + document.documentDate().format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
				+ " · Khối lượng " + weight.stripTrailingZeros().toPlainString() + " kg"
				+ " · Tiền hàng " + document.totalAmount().stripTrailingZeros().toPlainString() + " đ";
		String date = SqlDialect.bindDateTime(document.documentDate().toLocalDate().atStartOfDay());
		long shop = shops.currentId();
		int updated = jdbc.update("""
				UPDATE financial_transactions SET transaction_date = ?, amount = ?, description = ?, status = 'CONFIRMED'
				WHERE reference_type = 'STOCK_DOCUMENT' AND category = 'OPERATING_EXPENSE' AND reference_id = ? AND shop_id = ?
				""", date, document.freightAmount(), description, document.id(), shop);
		if (updated == 0) {
			jdbc.update("""
					INSERT INTO financial_transactions (transaction_code, transaction_date, transaction_type,
					    category, amount, description, reference_type, reference_id, shop_id)
					VALUES (?, ?, 'EXPENSE', 'OPERATING_EXPENSE', ?, ?, 'STOCK_DOCUMENT', ?, ?)
					""", sequences.nextCode("FINANCE_EXPENSE", document.documentDate().toLocalDate()),
					date, document.freightAmount(), description, document.id(), shop);
		}
	}

	private void voidPurchaseFreight(long documentId) {
		jdbc.update("""
				UPDATE financial_transactions SET status = 'VOID'
				WHERE reference_type = 'STOCK_DOCUMENT' AND category = 'OPERATING_EXPENSE' AND reference_id = ?
				  AND status = 'CONFIRMED'
				""", documentId);
	}

	// ---------- Reverse ----------

	@Transactional
	public DocumentDto reverse(long id, String reason) {
		// Take shop locks before document locks, in the same order from either end of a transfer.
		List<Long> affectedShops = jdbc.queryForList("""
				SELECT DISTINCT shop_id FROM stock_documents
				WHERE id = ? OR id = (SELECT internal_pair_document_id FROM stock_documents WHERE id = ? AND shop_id = ?)
				ORDER BY shop_id
				""", Long.class, id, id, shops.currentId());
		for (Long shopId : affectedShops)
			jdbc.queryForObject("SELECT id FROM shops WHERE id = ?", Long.class, shopId);
		List<Long> affectedDocuments = jdbc.queryForList("""
				SELECT id FROM stock_documents WHERE id = ?
				OR id = (SELECT internal_pair_document_id FROM stock_documents WHERE id = ? AND shop_id = ?)
				ORDER BY id
				""", Long.class, id, id, shops.currentId());
		for (Long documentId : affectedDocuments)
			jdbc.queryForObject("SELECT id FROM stock_documents WHERE id = ?", Long.class, documentId);
		DocRow original = lock(id);
		requireSupported(original.type());
		if ("PURCHASE".equals(original.type()) && Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS(SELECT 1 FROM buyback_lots l JOIN stock_document_items p ON p.id=l.id
				 WHERE p.document_id=? AND l.remaining IS NOT NULL AND decimal_compare(l.buyback_opening_kg,l.remaining)>0)
				""", Boolean.class,id))) throw lotError("Lô mua lại đã xuất bán");
		Long pairId = jdbc.queryForObject(
				"SELECT internal_pair_document_id FROM stock_documents WHERE id = ?", Long.class, id);
		Long expectedPair = affectedDocuments.stream().filter(documentId -> documentId != id).findFirst().orElse(null);
		if (!java.util.Objects.equals(pairId, expectedPair))
			throw new BusinessException(ErrorCode.DOCUMENT_NOT_REVERSIBLE,
					"Phiếu vừa thay đổi hoặc vừa xác nhận nội bộ; hãy tải lại trước khi đảo phiếu", null);
		if (pairId != null) {
			String thisType = original.type();
			long purchaseId = "PURCHASE".equals(thisType) ? id : pairId;
			long saleId = "SALE".equals(thisType) ? id : pairId;
			if ("CONFIRMED".equals(statusOf(purchaseId))) {
				reverseOne(purchaseId, reason);
			}
			if ("CONFIRMED".equals(statusOf(saleId))) {
				reverseOne(saleId, reason);
			}
			return get(findReversalId(id));
		}
		return get(reverseOne(id, reason));
	}

	private String statusOf(long documentId) {
		return jdbc.queryForObject("SELECT status FROM stock_documents WHERE id = ?", String.class, documentId);
	}

	private long findReversalId(long originalId) {
		List<Long> ids = jdbc.queryForList(
				"SELECT id FROM stock_documents WHERE reversal_of_document_id = ?", Long.class, originalId);
		if (ids.isEmpty()) {
			throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Không tìm thấy phiếu đảo", null);
		}
		return ids.get(0);
	}

	private long reverseOne(long id, String reason) {
		DocRow original = lockAny(id);
		String originalShop = jdbc.queryForObject("""
				SELECT s.code FROM stock_documents d JOIN shops s ON s.id = d.shop_id WHERE d.id = ?
				""", String.class, id);
		String requestShop = ShopContext.code();
		try {
			ShopContext.set(originalShop);
			requireWorkingDate(original.date());
		} finally { ShopContext.set(requestShop); }
		if (ShopContext.MANUFACTURING.equals(originalShop)) assertFactoryYearOpen(original.date());
		Integer reversed = jdbc.queryForObject(
				"SELECT COUNT(*) FROM stock_documents WHERE reversal_of_document_id = ?", Integer.class, id);
		StockConfirmationPolicy.requireReversible(original.status(), reversed != null && reversed > 0);
		boolean internal = Boolean.TRUE.equals(jdbc.queryForObject(
				"SELECT is_internal FROM stock_documents WHERE id = ?", Boolean.class, id));
		if (!internal && paid(id, original.type()).signum() > 0) {
			throw new BusinessException(ErrorCode.DOCUMENT_NOT_REVERSIBLE,
					"Phiếu đã có thanh toán nên chưa đảo được. Chỉ đảo phiếu chưa thu hoặc chưa chi tiền", null);
		}
		String shopCode = jdbc.queryForObject("""
				SELECT s.code FROM stock_documents d JOIN shops s ON s.id = d.shop_id WHERE d.id = ?
				""", String.class, id);
		boolean originalIncoming = "PURCHASE".equals(original.type()) || "ADJUSTMENT_IN".equals(original.type());
		String reversalType = originalIncoming ? "ADJUSTMENT_OUT" : "ADJUSTMENT_IN";
		LocalDateTime now = LocalDateTime.now(clock);
		String code = sequences.nextCode(reversalType, original.date().toLocalDate(), shopCode);
		long reversalId = insertReturningId("""
				INSERT INTO stock_documents (document_code, document_type, status, document_date,
				    counterparty_name, reason, subtotal, discount_amount, total_amount, payment_status,
				    reversal_of_document_id, confirmed_at, notes, shop_id, is_internal)
				SELECT ?, ?, 'CONFIRMED', ?, counterparty_name, ?, subtotal, discount_amount, total_amount,
				       'UNPAID', id, ?, ?, shop_id, is_internal
				FROM stock_documents WHERE id = ?
				""", code, reversalType, SqlDialect.bindDateTime(original.date()), reason.trim(),
				SqlDialect.bindDateTime(now), "Đảo phiếu " + original.code(), id);
		List<StoredItem> items = storedItems(id);
		items.sort(Comparator
				.comparingLong(StoredItem::productId)
				.thenComparingLong(StoredItem::categoryId)
				.thenComparingLong(StoredItem::id));
		for (StoredItem item : items) {
			long newItemId = insertReturningId("""
					INSERT INTO stock_document_items (document_id, product_id, category_id, unit_id,
					    product_code_snapshot, product_name_snapshot, category_name_snapshot,
					    unit_name_snapshot, billing_unit, width_m, height_m,
					    quantity_document, factor_to_base_snapshot,
					    quantity_base, unit_price, line_discount, line_total, cost_per_base_snapshot,
					    cost_total_snapshot, purchase_price_id, standard_cost_per_base_snapshot,
					    standard_cost_total_snapshot, pricing_basis, line_note)
					SELECT ?, product_id, category_id, unit_id, product_code_snapshot, product_name_snapshot,
					       category_name_snapshot, unit_name_snapshot, billing_unit, width_m, height_m,
					       quantity_document, factor_to_base_snapshot, quantity_base,
					       unit_price, line_discount, line_total, cost_per_base_snapshot,
					       cost_total_snapshot, purchase_price_id, standard_cost_per_base_snapshot,
					       standard_cost_total_snapshot, pricing_basis, line_note
					FROM stock_document_items WHERE id = ?
					""", reversalId, item.id());
			// Phiếu bán xưởng theo kiểm kê cuối kỳ không có biến động kho để đảo.
			Integer movementCount = jdbc.queryForObject(
					"SELECT COUNT(*) FROM stock_movements WHERE document_item_id = ?", Integer.class, item.id());
			if (movementCount == null || movementCount == 0) {
				continue;
			}
			Balance balance = lockBalance(item.productId(), item.categoryId());
			BigDecimal itemCost = jdbc.queryForObject(
					"SELECT cost_per_base_snapshot FROM stock_document_items WHERE id = ?", BigDecimal.class, item.id());
			BigDecimal originalDelta = originalIncoming
					? item.quantityBase() : item.quantityBase().negate();
			BigDecimal delta = InventoryMath.reversalDelta(originalDelta);
			BigDecimal newQuantity = InventoryMath.applyDelta(balance.quantity(), delta);
			BigDecimal newCost;
			if (ShopContext.DISTRIBUTION.equals(originalShop)) {
				newCost = BigDecimal.ZERO;
				itemCost = BigDecimal.ZERO;
			} else if (originalIncoming) {
				newCost = InventoryMath.averageAfterRemoval(
						balance.quantity(), balance.cost(), item.quantityBase(), itemCost);
			} else {
				newCost = InventoryMath.weightedAverageCost(
						balance.quantity(), balance.cost(), item.quantityBase(), itemCost);
			}
			jdbc.update("""
					UPDATE stock_balances SET quantity_base = ?, average_cost_per_base = ?
					WHERE product_id = ? AND category_id = ?
					""", newQuantity, newCost, item.productId(), item.categoryId());
			jdbc.update("""
					INSERT INTO stock_movements (document_id, document_item_id, product_id, category_id,
					    movement_type, quantity_delta_base, unit_cost, movement_at)
					VALUES (?, ?, ?, ?, ?, ?, ?, ?)
					""", reversalId, newItemId, item.productId(), item.categoryId(),
					delta.signum() > 0 ? "IN" : "OUT", delta, itemCost, SqlDialect.bindDateTime(original.date()));
		}
		jdbc.update("UPDATE stock_documents SET status = 'CANCELLED', cancelled_at = ? WHERE id = ?",
				SqlDialect.bindDateTime(now), id);
		if (!internal && "PURCHASE".equals(original.type())) voidPurchaseFreight(id);
		audit.record(CurrentAdmin.get().id(), "REVERSE_" + original.type(), "stock_documents",
				String.valueOf(id), "Đảo phiếu " + original.code() + " bằng " + code + ". Lý do: " + reason.trim());
		return reversalId;
	}

	// ---------- Payments ----------

	@Transactional
	public List<List<StockDtos.BatchCollectionItem>> collectMultiple(List<StockDtos.BatchCollectionRequest> payments) {
		if (!shops.isDistribution()) {
			throw new BusinessException(ErrorCode.FORBIDDEN, "Thu nợ nhiều lần chỉ dành cho Phân phối", null);
		}
		long customerId = payments.get(0).customerId();
		if (payments.stream().anyMatch(payment -> payment.customerId() != customerId)
				|| payments.stream().map(StockDtos.BatchCollectionRequest::receiptId).distinct().count() != payments.size()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Các lần thu phải thuộc cùng một khách và có mã riêng", null);
		}
		var sorted = payments.stream().sorted(Comparator.comparing(StockDtos.BatchCollectionRequest::paymentDate)).toList();
		return sorted.stream().map(this::collectBatch).toList();
	}

	@Transactional
	public List<StockDtos.BatchCollectionItem> collectBatch(StockDtos.BatchCollectionRequest request) {
		BigDecimal advance = request.advanceAmount() == null ? BigDecimal.ZERO : request.advanceAmount();
		if (advance.signum() < 0 || advance.signum() > 0 && !shops.isDistribution()
				|| advance.signum() == 0 && request.invoices().isEmpty()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Khoản trả trước hoặc danh sách phiếu không hợp lệ", null);
		}
		var lines = request.invoices().stream()
				.sorted(java.util.Comparator.comparingLong(StockDtos.BatchCollectionLine::documentId)).toList();
		if (lines.stream().map(StockDtos.BatchCollectionLine::documentId).distinct().count() != lines.size()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Danh sách có phiếu trùng", null);
		}
		if (!shops.isDistribution() && lines.stream().anyMatch(line -> line.expectedDebt() != null || line.discountAmount() != null)) {
			throw new BusinessException(ErrorCode.FORBIDDEN, "Thu một phần theo đợt chỉ dành cho Phân phối", null);
		}
		jdbc.queryForObject("SELECT id FROM shops WHERE id = ?", Long.class, shops.currentId());
		var documents = lines.stream().map(line -> lock(line.documentId())).toList();
		yearPeriods.requireWorkingDate(request.paymentDate());
		if (advance.signum() > 0) recordCustomerAdvance(request, advance);
		for (var doc : documents) {
			Integer valid = jdbc.queryForObject("""
					SELECT COUNT(*) FROM stock_documents
					WHERE id = ? AND customer_id = ? AND document_type = 'SALE'
					  AND status = 'CONFIRMED' AND is_internal = 0 AND trashed_at IS NULL
					  AND reversal_of_document_id IS NULL
					  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id = ? AND r.status = 'CONFIRMED')
					""", Integer.class, doc.id(), request.customerId(), doc.id());
			if (valid == null || valid != 1) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Có phiếu không còn hợp lệ để thu nợ của khách này", null);
			}
		}
		var result = new ArrayList<StockDtos.BatchCollectionItem>();
		for (int i = 0; i < lines.size(); i++) {
			var line = lines.get(i);
			var doc = documents.get(i);
			long discount = line.discountAmount() == null ? 0 : line.discountAmount();
			var key = "batch-" + request.receiptId() + "-" + doc.id();
			requireCustomerPaymentNotVoided(key);
			var existing = jdbc.query("""
					SELECT p.amount, p.payment_date, COALESCE(f.discount_vnd, 0) AS discount
					FROM sales_payments p LEFT JOIN financial_transactions f ON f.id = p.financial_transaction_id
					WHERE p.document_id = ? AND p.idempotency_key = ?
					""", (rs, index) -> new StockDtos.BatchCollectionItem(doc.id(), doc.code(),
						SqlDialect.readDateTime(rs, "payment_date"), rs.getBigDecimal("amount"), rs.getLong("discount")), doc.id(), key);
			if (!existing.isEmpty()) {
				var previous = existing.get(0);
				if (previous.amount().compareTo(line.amount()) != 0 || previous.discountAmount() != discount
						|| !previous.documentDate().equals(request.paymentDate())) {
					throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Đợt thu đã được ghi với thông tin khác", null);
				}
			} else {
				BigDecimal outstanding = jdbc.queryForObject("SELECT total_amount FROM stock_documents WHERE id = ?",
						BigDecimal.class, doc.id()).subtract(paid(doc.id(), doc.type()));
				BigDecimal expectedDebt = line.expectedDebt() == null ? line.amount() : line.expectedDebt();
				if (outstanding.compareTo(expectedDebt) != 0)
					throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Số còn nợ đã thay đổi. Hãy tải lại danh sách phiếu", null);
				if (discount < 0 || line.amount().add(BigDecimal.valueOf(discount)).compareTo(outstanding) > 0)
					throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Số tiền hoặc ngày thu không hợp lệ với phiếu bán", null);
				addPayment(doc.id(), new PaymentRequest(line.amount(), request.paymentMethod(), request.paymentDate(),
						request.note() == null || request.note().isBlank() ? "Thu nợ theo đợt " + request.receiptId() : request.note().trim(),
						key, request.collectedBy(), request.paidBy()), true, BigDecimal.ZERO, discount);
			}
			result.add(new StockDtos.BatchCollectionItem(doc.id(), doc.code(), doc.date(), line.amount(), discount));
		}
		return result;
	}

	private void recordCustomerAdvance(StockDtos.BatchCollectionRequest request, BigDecimal amount) {
		long shopId = shops.currentId();
		if (jdbc.queryForObject("SELECT COUNT(*) FROM customers WHERE id=? AND shop_id=?", Integer.class,
				request.customerId(), shopId) != 1 || !List.of("CASH", "TRANSFER").contains(request.paymentMethod())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Khách hàng hoặc phương thức thanh toán không hợp lệ", null);
		}
		String key = "batch-" + request.receiptId() + "-advance";
		String date = SqlDialect.bindDateTime(request.paymentDate());
		String description = "Khách trả trước" + (blank(request.note()) == null ? "" : " · " + request.note().trim());
		String existingCode = jdbc.query("""
				SELECT transaction_code FROM financial_transactions WHERE idempotency_key=?
				""", (rs, index) -> rs.getString(1), key).stream().findFirst().orElse(null);
		String code = existingCode == null
				? sequences.nextCode("FINANCE_INCOME", request.paymentDate().toLocalDate()) : existingCode;
		int inserted = jdbc.update("""
				INSERT INTO financial_transactions (shop_id, transaction_code, transaction_date, transaction_type,
				  category, amount, reference_type, reference_id, description, idempotency_key, receipt_method,
				  receipt_payer, receipt_receiver, status)
				VALUES (?, ?, ?, 'INCOME', 'SALE_RECEIPT', ?, 'CUSTOMER_RECEIPT', ?, ?, ?, ?, ?, ?, 'CONFIRMED')
				ON CONFLICT(idempotency_key) DO NOTHING
				""", shopId, code, date, amount, request.customerId(), description, key,
				request.paymentMethod(), blank(request.paidBy()), request.collectedBy().trim());
		if (inserted == 0 && jdbc.queryForObject("""
				SELECT COUNT(*) FROM financial_transactions WHERE shop_id=? AND reference_id=? AND idempotency_key=?
				  AND reference_type='CUSTOMER_RECEIPT' AND transaction_date=? AND status='CONFIRMED'
				  AND decimal_compare(amount,?)=0 AND receipt_method=? AND description=?
				  AND receipt_payer IS ? AND receipt_receiver=?
				""", Integer.class, shopId, request.customerId(), key, date, amount, request.paymentMethod(),
				description, blank(request.paidBy()), request.collectedBy().trim()) != 1) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Lần thu trước có thông tin khác hoặc đã hủy", null);
		}
		if (inserted > 0) audit.record(CurrentAdmin.get().id(), "CUSTOMER_RECEIPT", "customers",
				String.valueOf(request.customerId()), key + " · " + description);
	}

	@Transactional
	public DocumentDto addPayment(long id, PaymentRequest request) {
		return addPayment(id, request, true);
	}

	public record SupplierAllocation(long documentId, String documentCode, BigDecimal amount, BigDecimal discountAmount) {}
	public record SupplierPayment(String id, LocalDateTime paymentDate, BigDecimal amount, String paymentMethod,
			String note, List<SupplierAllocation> allocations, BigDecimal discountAmount) {}
	private record SupplierPaymentLine(String groupId, LocalDateTime date, String description, SupplierAllocation allocation) {}
	private record SupplierOutstanding(DocRow document, BigDecimal debt) {}
	private record SupplierPaymentDateLine(long id, LocalDateTime date, LocalDate documentDate, boolean eligible) {}

	public List<SupplierPayment> supplierPayments(long supplierId) {
		var lines = jdbc.query("""
				SELECT f.id, f.idempotency_key, f.transaction_date, f.amount, f.supplier_discount_amount, f.description, d.id AS document_id, d.document_code
				FROM financial_transactions f JOIN stock_documents d ON d.id = f.reference_id AND d.shop_id = f.shop_id
				WHERE d.shop_id = ? AND d.supplier_id = ? AND d.document_type = 'PURCHASE'
				  AND f.reference_type = 'STOCK_DOCUMENT' AND f.category = 'PURCHASE_PAYMENT' AND f.status = 'CONFIRMED'
				ORDER BY f.transaction_date DESC, f.id DESC
				""", (rs, i) -> {
			String key = rs.getString("idempotency_key");
			String group = key != null && key.startsWith(SUPPLIER_PAYMENT_KEY)
					? key.substring(0, key.lastIndexOf(':')) : "transaction:" + rs.getLong("id");
			return new SupplierPaymentLine(group, SqlDialect.readDateTime(rs, "transaction_date"), rs.getString("description"),
					new SupplierAllocation(rs.getLong("document_id"), rs.getString("document_code"), rs.getBigDecimal("amount"), rs.getBigDecimal("supplier_discount_amount")));
		}, shops.currentId(), supplierId);
		return lines.stream().collect(Collectors.groupingBy(SupplierPaymentLine::groupId, LinkedHashMap::new, Collectors.toList()))
				.values().stream().map(group -> {
					var first = group.get(0);
					var allocations = group.stream().map(SupplierPaymentLine::allocation)
							.sorted(Comparator.comparing(SupplierAllocation::documentCode)).toList();
					return new SupplierPayment(first.groupId(), first.date(),
							allocations.stream().map(SupplierAllocation::amount).reduce(BigDecimal.ZERO, BigDecimal::add),
							extractPaymentMethodFromDescription(first.description()),
							extractPaymentNoteFromDescription(first.description()), allocations,
							allocations.stream().map(SupplierAllocation::discountAmount).reduce(BigDecimal.ZERO, BigDecimal::add));
				}).toList();
	}

	@Transactional
	public SupplierPayment paySupplier(long supplierId, SupplierController.SupplierPaymentRequest request) {
		if (!shops.isDistribution()) throw new BusinessException(ErrorCode.FORBIDDEN, "Chức năng dành cho Phân phối", null);
		String groupId = SUPPLIER_PAYMENT_KEY + request.paymentId();
		BigDecimal discount = request.discountAmount() == null ? BigDecimal.ZERO : request.discountAmount();
		var previous = supplierPayments(supplierId).stream().filter(payment -> payment.id().equals(groupId)).findFirst();
		if (previous.isPresent()) {
			var saved = previous.get();
			if (saved.amount().compareTo(request.amount()) != 0 || saved.discountAmount().compareTo(discount) != 0
					|| !saved.paymentDate().toLocalDate().equals(request.paymentDate())
					|| !localizePaymentMethod(request.paymentMethod()).equals(supplierMethodOnly(saved.paymentMethod()))) {
				throw supplierPaymentError("Lần trả này đã được ghi với thông tin khác. Hãy tải lại lịch sử thanh toán.");
			}
			return saved;
		}
		if (request.paymentDate().isAfter(LocalDate.now(clock))) throw supplierPaymentError("Ngày trả không được sau hôm nay");
		var when = request.paymentDate().atStartOfDay();
		yearPeriods.requireWorkingDate(when);
		var selected = new ArrayList<SupplierOutstanding>();
		var ids = new java.util.HashSet<Long>();
		for (var target : request.targets()) {
			if (!ids.add(target.documentId())) throw supplierPaymentError("Phiếu nhập bị chọn trùng");
			var doc = lock(target.documentId());
			var total = jdbc.query("""
					SELECT total_amount FROM stock_documents WHERE id = ? AND supplier_id = ? AND document_type = 'PURCHASE'
					  AND status = 'CONFIRMED' AND is_internal = 0 AND trashed_at IS NULL
					  AND reversal_of_document_id IS NULL
					  AND NOT EXISTS (SELECT 1 FROM stock_documents reversal WHERE reversal.reversal_of_document_id = stock_documents.id)
					""", (rs, i) -> rs.getBigDecimal(1), doc.id(), supplierId).stream().findFirst();
			if (total.isEmpty() || doc.date().toLocalDate().isAfter(request.paymentDate())) {
				throw supplierPaymentError("Phiếu " + doc.code() + " không thuộc nhà cung cấp hoặc chưa đến ngày được trả");
			}
			BigDecimal debt = total.get().subtract(paid(doc.id(), "PURCHASE"));
			if (debt.signum() <= 0 || debt.compareTo(target.debt()) != 0) {
				throw supplierPaymentError("Dư nợ phiếu " + doc.code() + " đã thay đổi. Hãy tải lại danh sách phiếu.");
			}
			selected.add(new SupplierOutstanding(doc, debt));
		}
		selected.sort(Comparator.comparing((SupplierOutstanding item) -> item.document().date())
				.thenComparingLong(item -> item.document().id()));
		BigDecimal remaining = request.amount().add(discount);
		BigDecimal totalDebt = selected.stream().map(SupplierOutstanding::debt).reduce(BigDecimal.ZERO, BigDecimal::add);
		if (remaining.compareTo(totalDebt) > 0) throw supplierPaymentError("Tổng tiền trả và giảm giá vượt số nợ các phiếu đã chọn");
		if ("CASH".equals(request.paymentMethod()) && remaining.compareTo(totalDebt) != 0
				&& request.amount().remainder(BigDecimal.valueOf(500)).signum() != 0) {
			throw supplierPaymentError("Số tiền mặt phải là bội 500 đ (VD: 1,000 hoặc 1,500)");
		}
		var allocations = new ArrayList<SupplierOutstanding>();
		for (var item : selected) {
			if (remaining.signum() == 0) break;
			BigDecimal settled = remaining.min(item.debt());
			allocations.add(new SupplierOutstanding(item.document(), settled));
			remaining = remaining.subtract(settled);
		}
		BigDecimal cashLeft = request.amount();
		BigDecimal minimumCash = cashLeft.compareTo(BigDecimal.valueOf(allocations.size())) >= 0
				&& allocations.stream().allMatch(item -> item.debt().compareTo(BigDecimal.ONE) >= 0)
				? BigDecimal.ONE : new BigDecimal("0.0001");
		if (cashLeft.compareTo(minimumCash.multiply(BigDecimal.valueOf(allocations.size()))) < 0)
			throw supplierPaymentError("Số tiền thực trả quá nhỏ để phân bổ cho các phiếu đã chọn");
		for (int i = 0; i < allocations.size(); i++) {
			var item = allocations.get(i);
			var documentId = item.document().id();
			BigDecimal reserve = minimumCash.multiply(BigDecimal.valueOf(allocations.size() - i - 1));
			BigDecimal cash = cashLeft.subtract(reserve).min(item.debt());
			addPayment(documentId, new PaymentRequest(cash, request.paymentMethod(), when, request.note(),
					groupId + ":" + documentId, request.receivedBy(), request.paidBy()), false, item.debt().subtract(cash));
			cashLeft = cashLeft.subtract(cash);
		}
		return supplierPayments(supplierId).stream().filter(payment -> payment.id().equals(groupId)).findFirst().orElseThrow();
	}

	@Transactional
	public SupplierPayment updateSupplierPaymentParticipants(long supplierId, UUID paymentId, SupplierController.PaymentParticipants request) {
		if (!shops.isDistribution()) throw new BusinessException(ErrorCode.FORBIDDEN, "Chức năng dành cho Phân phối", null);
		String groupId = SUPPLIER_PAYMENT_KEY + paymentId;
		var payment = supplierPayments(supplierId).stream().filter(row -> row.id().equals(groupId)).findFirst()
				.orElseThrow(() -> supplierPaymentError("Không tìm thấy lần trả nợ của nhà cung cấp"));
		String method = payment.paymentMethod();
		if (method == null || supplierMethodOnly(method).isBlank()) {
			throw supplierPaymentError("Không tìm thấy phương thức thanh toán của lần trả nợ");
		}
		if (method.contains(". Người trả: ") && method.contains(". Người thu: ")) {
			throw supplierPaymentError("Lần trả nợ đã có người trả và người thu");
		}
		String description = ". Hình thức thanh toán: " + supplierMethodOnly(method)
				+ ". Người trả: " + request.paidBy().trim() + ". Người thu: " + request.receivedBy().trim()
				+ (payment.note() == null ? "" : ". Ghi chú: " + payment.note());
		long shopId = shops.currentId();
		for (var allocation : payment.allocations()) {
			int changed = jdbc.update("""
					UPDATE financial_transactions SET description = ?
					WHERE shop_id = ? AND idempotency_key = ? AND reference_type = 'STOCK_DOCUMENT'
					  AND reference_id = ? AND category = 'PURCHASE_PAYMENT' AND status = 'CONFIRMED'
					""", "Chi tiền phiếu " + allocation.documentCode() + description, shopId,
					groupId + ":" + allocation.documentId(), allocation.documentId());
			if (changed != 1) throw supplierPaymentError("Khoản phân bổ đã thay đổi. Hãy tải lại lịch sử thanh toán.");
		}
		audit.record(CurrentAdmin.get().id(), "UPDATE_SUPPLIER_PAYMENT_PARTICIPANTS", "financial_transactions",
				paymentId.toString(), description);
		return supplierPayments(supplierId).stream().filter(row -> row.id().equals(groupId)).findFirst().orElseThrow();
	}

	private static String supplierMethodOnly(String method) {
		if (method == null) return null;
		return method.split("\\. Người (?:trả|thu): ", 2)[0];
	}

	@Transactional
	public void editSupplierPaymentDate(long supplierId, String paymentId, SupplierController.SupplierPaymentDate request) {
		if (!shops.isDistribution()) throw new BusinessException(ErrorCode.FORBIDDEN, "Chức năng dành cho Phân phối", null);
		long shopId = shops.currentId();
		LocalDate date = request.date();
		var lines = jdbc.query("""
				SELECT f.id, f.transaction_date, d.document_date,
				       d.supplier_id = ? AND d.status = 'CONFIRMED' AND d.is_internal = 0 AND d.trashed_at IS NULL
				       AND d.reversal_of_document_id IS NULL AND NOT EXISTS (
				           SELECT 1 FROM stock_documents reversal WHERE reversal.reversal_of_document_id = d.id
				       ) AS eligible
				FROM financial_transactions f JOIN stock_documents d ON d.id = f.reference_id AND d.shop_id = f.shop_id
				WHERE f.shop_id = ? AND d.document_type = 'PURCHASE' AND f.reference_type = 'STOCK_DOCUMENT'
				  AND f.category = 'PURCHASE_PAYMENT' AND f.status = 'CONFIRMED' AND f.is_internal = 0
				  AND CASE WHEN COALESCE(f.idempotency_key, '') LIKE 'supplier-pay:%'
				      THEN f.idempotency_key = ? || ':' || d.id ELSE 'transaction:' || f.id = ? END
				""", (rs, i) -> new SupplierPaymentDateLine(rs.getLong("id"), SqlDialect.readDateTime(rs, "transaction_date"),
				SqlDialect.readDateTime(rs, "document_date").toLocalDate(), rs.getBoolean("eligible")), supplierId, shopId, paymentId, paymentId);
		if (lines.isEmpty() || lines.stream().anyMatch(line -> !line.eligible())) {
			throw supplierPaymentError("Không tìm thấy lần trả nợ hợp lệ của nhà cung cấp");
		}
		if (date.isAfter(LocalDate.now(clock)) || lines.stream().anyMatch(line -> date.isBefore(line.documentDate()))) {
			throw supplierPaymentError("Ngày thực trả phải từ ngày nhập muộn nhất của các phiếu đến hôm nay");
		}
		if (lines.stream().allMatch(line -> date.equals(line.date().toLocalDate()))) return;
		if (lines.stream().anyMatch(line -> !request.previousDate().equals(line.date().toLocalDate()))) {
			throw supplierPaymentError("Ngày thực trả đã thay đổi. Hãy tải lại lịch sử thanh toán.");
		}
		requireSupplierPaymentCorrectionDate(shopId, request.previousDate());
		requireSupplierPaymentCorrectionDate(shopId, date);
		for (var line : lines) {
			int changed = jdbc.update("""
					UPDATE financial_transactions SET transaction_date = ?
					WHERE id = ? AND shop_id = ? AND date(transaction_date) = ? AND status = 'CONFIRMED'
					""", SqlDialect.bindDateTime(date.atTime(line.date().toLocalTime())), line.id(), shopId,
					SqlDialect.bindDate(request.previousDate()));
			if (changed != 1) throw supplierPaymentError("Khoản phân bổ đã thay đổi. Hãy tải lại lịch sử thanh toán.");
		}
		audit.record(CurrentAdmin.get().id(), "EDIT_SUPPLIER_PAYMENT_DATE", "financial_transactions", paymentId,
				request.previousDate() + " → " + date);
	}

	private void requireSupplierPaymentCorrectionDate(long shopId, LocalDate date) {
		yearPeriods.requirePaymentDateCorrection(date.atStartOfDay());
		var period = yearPeriods.periodAt(date);
		Integer year = period == null ? null : period.year();
		String day = SqlDialect.bindDate(date);
		boolean closed = Boolean.TRUE.equals(jdbc.queryForObject("""
				SELECT EXISTS (SELECT 1 FROM monthly_books WHERE shop_id = ? AND month_start = ?
				               AND (? IS NULL OR period_year = ?))
				    OR EXISTS (SELECT 1 FROM distribution_period_closings WHERE shop_id = ? AND ? BETWEEN period_from AND period_to)
				""", Boolean.class, shopId, SqlDialect.bindDate(date.withDayOfMonth(1)), year, year, shopId, day));
		if (closed) throw supplierPaymentError("Ngày thực trả thuộc tháng hoặc kỳ đã chốt sổ");
	}

	private BusinessException supplierPaymentError(String message) {
		return new BusinessException(ErrorCode.VALIDATION_ERROR, message, null);
	}

	private DocumentDto addPayment(long id, PaymentRequest request, boolean enforceDenomination) {
		return addPayment(id, request, enforceDenomination, BigDecimal.ZERO);
	}
	private DocumentDto addPayment(long id, PaymentRequest request, boolean enforceDenomination, BigDecimal supplierDiscount) {
		return addPayment(id, request, enforceDenomination, supplierDiscount, 0);
	}

	private DocumentDto addPayment(long id, PaymentRequest request, boolean enforceDenomination, BigDecimal supplierDiscount,
			long customerDiscount) {
		DocRow doc = lock(id);
		if (!"CONFIRMED".equals(doc.status())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chỉ thu hoặc chi tiền cho phiếu đã xác nhận", null);
		}
		Boolean internal = jdbc.queryForObject(
				"SELECT is_internal FROM stock_documents WHERE id = ?", Boolean.class, id);
		if (Boolean.TRUE.equals(internal)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Phiếu nội bộ không ghi thu hoặc chi tiền riêng", null);
		}
		requireSupported(doc.type());
		boolean sale = "SALE".equals(doc.type());
		String key = blank(request.idempotencyKey());
		if (key != null) {
			if (sale) requireCustomerPaymentNotVoided(key);
			Integer duplicate = jdbc.queryForObject(sale
					? "SELECT COUNT(*) FROM sales_payments WHERE idempotency_key = ?"
					: "SELECT COUNT(*) FROM financial_transactions WHERE idempotency_key = ?", Integer.class, key);
			if (duplicate != null && duplicate > 0) {
				return get(id);
			}
		}
		BigDecimal total = jdbc.queryForObject(
				"SELECT total_amount FROM stock_documents WHERE id = ?", BigDecimal.class, id);
		BigDecimal alreadyPaid = paid(id, doc.type());
		BigDecimal amount = InventoryMath.snapshotMoney(request.amount());
		BigDecimal remaining = total.subtract(alreadyPaid);
		BigDecimal settlement = amount.add(supplierDiscount).add(BigDecimal.valueOf(customerDiscount));
		if (settlement.compareTo(remaining) > 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Số tiền vượt phần còn lại của phiếu (" + remaining.stripTrailingZeros().toPlainString() + ")", null);
		}
		// Tiền mặt VN: chỉ nhận bội 500 đ (…,000 hoặc …,500), không nhận số lẻ kiểu 1.111.
		if (enforceDenomination && settlement.compareTo(remaining) != 0 && amount.remainder(BigDecimal.valueOf(500)).signum() != 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Số tiền phải là bội 500 đ (VD: 1.000 hoặc 1.500)", null);
		}
		LocalDateTime when = request.paymentDate() == null ? LocalDateTime.now(clock) : request.paymentDate();
		if (when.toLocalDate().isBefore(doc.date().toLocalDate())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Ngày thanh toán không được trước ngày lập phiếu", null);
		}
		boolean confirmedLockedMonth = Boolean.TRUE.equals(request.confirmLockedCarryoverMonth());
		if (confirmedLockedMonth) {
			var period = workingPeriod();
			if (period == null) period = yearPeriods.periodAt(when.toLocalDate());
			if (period == null || !period.started() || !doc.date().toLocalDate().isBefore(period.periodFrom())) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Chỉ xác nhận thanh toán tháng đã khóa cho phiếu nợ chuyển kỳ", null);
			}
			yearPeriods.requireConfirmedCarryoverPaymentDate(when);
		} else {
			yearPeriods.requireWorkingDate(when);
		}
		if (!shops.isDistribution()) assertFactoryYearOpen(when);
		String methodVi = localizePaymentMethod(request.paymentMethod());
		String userNote = blank(request.note());
		String payer = blank(request.paidBy());
		String typedCollector = blank(request.collectedBy());
		String collector = sale ? (typedCollector != null ? typedCollector : CurrentAdmin.get().username()) : typedCollector;
		String financeCode = sequences.nextCode(sale ? "FINANCE_INCOME" : "FINANCE_EXPENSE", when.toLocalDate());
		String description = (sale ? "Thu tiền phiếu " : "Chi tiền phiếu ") + doc.code()
				+ ". Hình thức thanh toán: " + methodVi
				+ (payer == null ? "" : ". Người trả: " + payer)
				+ (collector == null ? "" : ". Người thu: " + collector)
				+ (userNote == null ? "" : ". Ghi chú: " + userNote);
		long financeId = insertReturningId("""
				INSERT INTO financial_transactions (transaction_code, transaction_date, transaction_type,
				    category, amount, description, reference_type, reference_id, status, idempotency_key,
				    shop_id, is_internal, supplier_discount_amount, discount_vnd, receipt_payer)
				VALUES (?, ?, ?, ?, ?, ?, 'STOCK_DOCUMENT', ?, 'CONFIRMED', ?, ?, ?, ?, ?, ?)
				""", financeCode, SqlDialect.bindDateTime(when), sale ? "INCOME" : "EXPENSE",
				sale ? "SALE_RECEIPT" : "PURCHASE_PAYMENT", amount, description, id, sale ? null : key,
				shops.currentId(), false, supplierDiscount, customerDiscount, sale && shops.isDistribution() ? payer : null);
		if (sale) {
			jdbc.update("""
					INSERT INTO sales_payments (document_id, payment_date, amount, payment_method, note,
					    collected_by_name, financial_transaction_id, idempotency_key)
					VALUES (?, ?, ?, ?, ?, ?, ?, ?)
					""", id, SqlDialect.bindDateTime(when), amount, methodVi,
					userNote, collector, financeId, key);
		}
		BigDecimal newPaid = alreadyPaid.add(settlement);
		String status = newPaid.compareTo(total) >= 0 ? "PAID" : "PARTIAL";
		jdbc.update("UPDATE stock_documents SET payment_status = ? WHERE id = ?", status, id);
		audit.record(CurrentAdmin.get().id(), sale ? "RECEIVE_PAYMENT" : "MAKE_PAYMENT", "stock_documents",
				String.valueOf(id), confirmedLockedMonth
						? "Xác nhận thanh toán nợ chuyển kỳ qua khóa tháng: " + description : description);
		return get(id);
	}

	// ---------- Stock views ----------

	@Transactional
	public void editCustomerPaymentDate(long customerId, long paymentId, LocalDate previousDate, LocalDate date) {
		var lines = customerPaymentLines(customerId, paymentId, previousDate);
		for (var line : lines) {
			editPaymentDate(line.documentId(), line.id(), date);
		}
		updateLinkedCustomerAdvance(customerId, lines.get(0), date);
	}

	@Transactional
	public void editCustomerPayment(long customerId, long paymentId, StockDtos.CustomerPaymentEdit request) {
		var lines = customerPaymentLines(customerId, paymentId, request.previousDate());
		var first = lines.get(0);
		String method = localizePaymentMethod(request.method());
		String payer = blank(request.payer());
		String receiver = blank(request.receiver());
		String note = blank(request.note());
		String key = customerAdvanceKey(first);
		String prior = SqlDialect.bindDateTime(first.date());
		String advanceFilter = """
				WHERE shop_id=? AND reference_id=? AND reference_type='CUSTOMER_RECEIPT'
				  AND idempotency_key=? AND transaction_date=? AND status='CONFIRMED'
				""";
		if (request.amount() != null && (lines.size() != 1 || key != null && Boolean.TRUE.equals(jdbc.queryForObject(
				"SELECT EXISTS(SELECT 1 FROM financial_transactions " + advanceFilter + ")",
				Boolean.class, shops.currentId(), customerId, key, prior)))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chỉ sửa số tiền của lần thu gắn một hóa đơn và không có tiền trả trước", null);
		}
		for (var line : lines) {
			DocRow doc = lock(line.documentId());
			yearPeriods.requirePaymentDateCorrection(line.date());
			yearPeriods.requirePaymentDateCorrection(line.financeDate());
			editPaymentDate(doc.id(), line.id(), request.date());
			if (request.amount() != null) updateSingleCustomerPaymentAmount(doc, line, request.amount());
			String description = "Thu tiền phiếu " + doc.code() + ". Hình thức thanh toán: " + method
					+ (payer == null ? "" : ". Người trả: " + payer)
					+ (receiver == null ? "" : ". Người thu: " + receiver)
					+ (note == null ? "" : ". Ghi chú: " + note);
			jdbc.update("UPDATE sales_payments SET payment_method=?, collected_by_name=?, note=? WHERE id=?",
					method, receiver, note, line.id());
			jdbc.update("UPDATE financial_transactions SET description=?, receipt_method=?, receipt_payer=?, receipt_receiver=? WHERE id=?",
					description, request.method(), payer, receiver, line.financeId());
			audit.record(CurrentAdmin.get().id(), "EDIT_CUSTOMER_PAYMENT", "financial_transactions",
					String.valueOf(line.financeId()), "Sửa lần thu của phiếu " + doc.code());
		}
		if (key != null) {
			jdbc.update("UPDATE financial_transactions SET receipt_method=?, receipt_payer=?, receipt_receiver=?, description=? " + advanceFilter,
					request.method(), payer, receiver, "Khách trả trước" + (note == null ? "" : " · " + note),
					shops.currentId(), customerId, key, prior);
		}
		if (!request.previousDate().equals(request.date())) updateLinkedCustomerAdvance(customerId, first, request.date());
	}

	private void updateSingleCustomerPaymentAmount(DocRow doc, CustomerPaymentDateLine line, BigDecimal amount) {
		BigDecimal total = jdbc.queryForObject("SELECT total_amount FROM stock_documents WHERE id=?", BigDecimal.class, doc.id());
		BigDecimal previous = jdbc.queryForObject("SELECT amount FROM sales_payments WHERE id=?", BigDecimal.class, line.id());
		long discount = jdbc.queryForObject("SELECT COALESCE(discount_vnd, 0) FROM financial_transactions WHERE id=?", Long.class, line.financeId());
		BigDecimal settled = paid(doc.id(), "SALE").subtract(previous).add(amount);
		if (settled.compareTo(total) > 0 || amount.signum() == 0 && discount == 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Số tiền phải dương và không vượt phần còn lại của phiếu", null);
		}
		BigDecimal stored = InventoryMath.snapshotMoney(amount);
		jdbc.update("UPDATE sales_payments SET amount=? WHERE id=?", stored, line.id());
		jdbc.update("UPDATE financial_transactions SET amount=? WHERE id=?", stored, line.financeId());
		String status = settled.compareTo(total) >= 0 ? "PAID" : settled.signum() > 0 ? "PARTIAL" : "UNPAID";
		jdbc.update("UPDATE stock_documents SET payment_status=? WHERE id=?", status, doc.id());
	}

	@Transactional
	public void voidCustomerPayment(long customerId, long paymentId, LocalDate previousDate) {
		var lines = customerPaymentLines(customerId, paymentId, previousDate);
		for (var line : lines) {
			DocRow doc = lock(line.documentId());
			if (reversedBy(doc.id()) != null) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không thể hủy thu của phiếu bán đã đảo", null);
			}
			yearPeriods.requirePaymentDateCorrection(line.date());
			yearPeriods.requirePaymentDateCorrection(line.financeDate());
			jdbc.update("""
					UPDATE financial_transactions SET status = 'VOID', idempotency_key = ?,
					  receipt_method = ?, receipt_receiver = ? WHERE id = ?
					""", line.key() == null ? "void-customer-payment-" + line.id() : line.key(),
					line.method(), line.collector(), line.financeId());
			jdbc.update("DELETE FROM sales_payments WHERE id = ?", line.id());
			BigDecimal total = jdbc.queryForObject("SELECT total_amount FROM stock_documents WHERE id = ?", BigDecimal.class, doc.id());
			BigDecimal settled = paid(doc.id(), "SALE");
			String status = settled.compareTo(total) >= 0 ? "PAID" : settled.signum() > 0 ? "PARTIAL" : "UNPAID";
			jdbc.update("UPDATE stock_documents SET payment_status = ? WHERE id = ?", status, doc.id());
			audit.record(CurrentAdmin.get().id(), "VOID_CUSTOMER_PAYMENT", "financial_transactions",
					String.valueOf(line.financeId()), "Hủy lần thu của phiếu " + doc.code());
		}
		updateLinkedCustomerAdvance(customerId, lines.get(0), null);
	}

	private void updateLinkedCustomerAdvance(long customerId, CustomerPaymentDateLine line, LocalDate date) {
		String advanceKey = customerAdvanceKey(line);
		if (advanceKey == null) return;
		String prior = SqlDialect.bindDateTime(line.date());
		if (date == null) {
			jdbc.update("""
					UPDATE financial_transactions SET status='VOID' WHERE shop_id=? AND reference_id=?
					AND reference_type='CUSTOMER_RECEIPT' AND idempotency_key=? AND transaction_date=? AND status='CONFIRMED'
					""", shops.currentId(), customerId, advanceKey, prior);
		} else {
			jdbc.update("""
					UPDATE financial_transactions SET transaction_date=? WHERE shop_id=? AND reference_id=?
					AND reference_type='CUSTOMER_RECEIPT' AND idempotency_key=? AND transaction_date=? AND status='CONFIRMED'
					""", SqlDialect.bindDateTime(date.atStartOfDay()), shops.currentId(), customerId, advanceKey, prior);
		}
	}

	private static String customerAdvanceKey(CustomerPaymentDateLine line) {
		String key = line.key();
		return key != null && key.matches("batch-[0-9a-f-]{36}-[0-9]+")
				? key.substring(0, key.lastIndexOf('-') + 1) + "advance" : null;
	}

	private void requireCustomerPaymentNotVoided(String key) {
		Integer count = jdbc.queryForObject("""
				SELECT COUNT(*) FROM financial_transactions
				WHERE shop_id = ? AND status = 'VOID' AND category = 'SALE_RECEIPT'
				  AND reference_type = 'STOCK_DOCUMENT' AND idempotency_key = ?
				""", Integer.class, shops.currentId(), key);
		if (count != null && count > 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Lần thu này đã hủy", null);
		}
	}

	private List<CustomerPaymentDateLine> customerPaymentLines(long customerId, long paymentId, LocalDate previousDate) {
		if (!shops.isDistribution()) {
			throw new BusinessException(ErrorCode.FORBIDDEN, "Chức năng dành cho Phân phối", null);
		}
		long shopId = shops.currentId();
		jdbc.queryForObject("SELECT id FROM shops WHERE id = ?", Long.class, shopId);
		String candidates = """
				SELECT p.id, p.document_id, p.idempotency_key, p.payment_date, p.payment_method, p.collected_by_name,
				       f.id AS finance_id, f.transaction_date
				FROM sales_payments p JOIN stock_documents d ON d.id = p.document_id
				JOIN financial_transactions f ON f.id = p.financial_transaction_id AND f.shop_id = d.shop_id
				  AND f.reference_id = d.id AND f.reference_type = 'STOCK_DOCUMENT'
				  AND f.category = 'SALE_RECEIPT' AND f.status = 'CONFIRMED' AND f.is_internal = 0
				WHERE d.shop_id = ? AND d.customer_id = ? AND d.document_type = 'SALE'
				  AND d.status = 'CONFIRMED' AND d.is_internal = 0 AND d.trashed_at IS NULL
				""";
		var mapper = (org.springframework.jdbc.core.RowMapper<CustomerPaymentDateLine>) (rs, index) ->
				new CustomerPaymentDateLine(rs.getLong("id"), rs.getLong("document_id"), rs.getString("idempotency_key"),
						SqlDialect.readDateTime(rs, "payment_date"), rs.getLong("finance_id"), SqlDialect.readDateTime(rs, "transaction_date"),
						rs.getString("payment_method"), rs.getString("collected_by_name"));
		var initial = jdbc.query(candidates + " AND p.id = ?", mapper, shopId, customerId, paymentId);
		if (initial.isEmpty()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy lần thu của khách hàng", null);
		}
		var first = initial.get(0);
		if (!previousDate.equals(first.date().toLocalDate())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Ngày thực nhận đã thay đổi. Hãy tải lại lịch sử thu tiền", null);
		}
		String key = first.key();
		return key != null && key.matches("batch-[0-9a-f-]{36}-[0-9]+")
				? jdbc.query(candidates + " AND p.idempotency_key LIKE ? AND p.payment_date = ? ORDER BY p.document_id",
						mapper, shopId, customerId, key.substring(0, key.lastIndexOf('-') + 1) + "%",
						SqlDialect.bindDateTime(first.date()))
				: initial;
	}

	private record CustomerPaymentDateLine(long id, long documentId, String key, LocalDateTime date,
			long financeId, LocalDateTime financeDate, String method, String collector) {}

	@Transactional
	public DocumentDto editPaymentDate(long id, long paymentId, LocalDate date) {
		jdbc.queryForObject("SELECT id FROM shops WHERE id = ?", Long.class, shops.currentId());
		DocRow doc = lock(id);
		requireSupported(doc.type());
		if (!"CONFIRMED".equals(doc.status()) || reversedBy(id) != null || date.isBefore(doc.date().toLocalDate())
				|| date.isAfter(LocalDate.now(clock))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Ngày trả phải từ ngày lập phiếu đến hôm nay", null);
		}
		boolean sale = "SALE".equals(doc.type());
		var links = jdbc.query(sale ? """
				SELECT f.id, f.transaction_date, p.payment_date
				FROM sales_payments p JOIN financial_transactions f ON f.id = p.financial_transaction_id
				WHERE p.id = ? AND f.reference_id = p.document_id
				  AND f.reference_type = 'STOCK_DOCUMENT' AND f.reference_id = ?
				  AND f.shop_id = ? AND f.category = 'SALE_RECEIPT' AND f.status = 'CONFIRMED'
				  AND f.is_internal = 0
				""" : """
				SELECT id, transaction_date, transaction_date AS payment_date FROM financial_transactions
				WHERE id = ? AND reference_type = 'STOCK_DOCUMENT' AND reference_id = ?
				  AND shop_id = ? AND category = 'PURCHASE_PAYMENT' AND status = 'CONFIRMED'
				  AND is_internal = 0
				""", (rs, index) -> new PaymentLink(rs.getLong("id"),
				SqlDialect.readDateTime(rs, "transaction_date"),
				SqlDialect.readDateTime(rs, "payment_date")), paymentId, id, shops.currentId());
		if (links.isEmpty()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy khoản thanh toán hợp lệ", null);
		}
		PaymentLink payment = links.get(0);
		if (date.equals(payment.paymentDate().toLocalDate()) && date.equals(payment.financeDate().toLocalDate())) {
			return get(id);
		}
		if (!sale) {
			String key = jdbc.queryForObject("SELECT idempotency_key FROM financial_transactions WHERE id = ?", String.class, payment.id());
			if (key != null && key.startsWith(SUPPLIER_PAYMENT_KEY)) {
				throw supplierPaymentError("Khoản này thuộc một lần trả nợ chung, không sửa ngày riêng trên từng phiếu");
			}
		}
		yearPeriods.requirePaymentDateCorrection(payment.paymentDate());
		yearPeriods.requirePaymentDateCorrection(payment.financeDate());
		yearPeriods.requirePaymentDateCorrection(date.atStartOfDay());
		if (!shops.isDistribution()) {
			assertFactoryYearOpen(payment.paymentDate());
			assertFactoryYearOpen(payment.financeDate());
			assertFactoryYearOpen(date.atStartOfDay());
		}
		String updated = SqlDialect.bindDateTime(date.atStartOfDay());
		jdbc.update("UPDATE financial_transactions SET transaction_date = ? WHERE id = ?", updated, payment.id());
		if (sale) jdbc.update("UPDATE sales_payments SET payment_date = ? WHERE id = ?", updated, paymentId);
		audit.record(CurrentAdmin.get().id(), "EDIT_PAYMENT_DATE", "financial_transactions",
				String.valueOf(payment.id()), payment.paymentDate().toLocalDate() + " → " + date);
		return get(id);
	}

	private record PaymentLink(long id, LocalDateTime financeDate, LocalDateTime paymentDate) {}

	@Transactional(readOnly = true)
	public List<StockBalanceDto> balances(String query, boolean onlyInStock) {
		StringBuilder sql = new StringBuilder("""
				SELECT p.id AS product_id, c.id AS category_id, p.product_code, p.name,
				       c.name AS category_name, p.base_unit_name,
				       b.quantity_base, b.average_cost_per_base,
				       COALESCE(flow.purchased_kg, '0') AS purchased_kg,
				       COALESCE(flow.purchased_value, '0') AS purchased_value,
				       COALESCE(flow.delivered_kg, '0') AS delivered_kg,
				       COALESCE(e.scrap_quantity_kg, '0') AS count_scrap_kg,
				       COALESCE(e.loss_quantity_kg, '0') AS count_loss_kg
				FROM stock_balances b
				JOIN products p ON p.id = b.product_id
				JOIN product_categories c ON c.id = b.category_id
				LEFT JOIN (
				    SELECT i.product_id, i.category_id,
				           COALESCE(decimal_sum(CASE WHEN d.document_type = 'PURCHASE' THEN i.quantity_base ELSE '0' END), '0') AS purchased_kg,
				           COALESCE(decimal_sum(CASE WHEN d.document_type = 'PURCHASE'
				             THEN COALESCE(decimal_divide(decimal_multiply(i.line_total, d.total_amount),
				                  CASE WHEN decimal_compare(d.subtotal, '0') = 0 THEN NULL ELSE d.subtotal END, 6), '0')
				             ELSE '0' END), '0') AS purchased_value,
				           COALESCE(decimal_sum(CASE WHEN d.document_type = 'SALE' THEN i.quantity_base ELSE '0' END), '0') AS delivered_kg
				    FROM stock_document_items i
				    JOIN stock_documents d ON d.id = i.document_id
				    WHERE d.status = 'CONFIRMED' AND d.document_type IN ('PURCHASE', 'SALE')
				      AND d.reversal_of_document_id IS NULL
				      AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id = d.id)
				    GROUP BY i.product_id, i.category_id
				) flow ON flow.product_id = b.product_id AND flow.category_id = b.category_id
				LEFT JOIN distribution_inventory_count_evidence e ON e.shop_id = p.shop_id
				  AND e.product_id = b.product_id AND e.category_id = b.category_id
				WHERE 1 = 1
				""" + shops.shopOnly("p"));
		List<Object> args = new ArrayList<>();
		if (query != null && !query.isBlank()) {
			sql.append(" AND (p.product_code LIKE ? OR p.name LIKE ? OR c.name LIKE ?)");
			String like = "%" + query.trim() + "%";
			args.add(like);
			args.add(like);
			args.add(like);
		}
		if (onlyInStock) {
			sql.append(" AND decimal_compare(b.quantity_base, '0') > 0");
		}
		sql.append(" ORDER BY p.product_code, c.name");
		return jdbc.query(sql.toString(), (rs, i) -> {
			BigDecimal quantity = rs.getBigDecimal("quantity_base");
			BigDecimal cost = rs.getBigDecimal("average_cost_per_base");
			return new StockBalanceDto(
					rs.getLong("product_id"), rs.getLong("category_id"),
					rs.getString("product_code"), rs.getString("name"),
					rs.getString("category_name"), rs.getString("base_unit_name"), quantity, cost,
					quantity.multiply(cost).setScale(InventoryMath.MONEY_SCALE, InventoryMath.ROUNDING),
					rs.getBigDecimal("purchased_kg"), rs.getBigDecimal("purchased_value"), rs.getBigDecimal("delivered_kg"),
					rs.getBigDecimal("count_scrap_kg"), rs.getBigDecimal("count_loss_kg"));
		}, args.toArray());
	}

	@Transactional
	public InventoryCountResult applyPhysicalCount(List<InventoryCountItemRequest> items, LocalDateTime countDate) {
		if (!shops.isDistribution()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chỉ Phân phối dùng kiểm kê hao hụt tồn kho", null);
		}
		Set<String> seen = new java.util.HashSet<>();
		yearPeriods.requireInventoryCountDate(countDate);
		assertYearNotClosed(countDate);
		Integer later = jdbc.queryForObject("""
				SELECT COUNT(*) FROM stock_movements m JOIN products p ON p.id = m.product_id
				WHERE p.shop_id = ? AND m.movement_at >= ?
				""", Integer.class, shops.currentId(), SqlDialect.bindDateTime(countDate.toLocalDate().plusDays(1).atStartOfDay()));
		if (later != null && later > 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Kho đã có biến động sau ngày " + countDate.toLocalDate().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))
					+ "; không thể dùng số cân hiện tại để kiểm kê lùi ngày", null);
		}
		List<String> codes = new ArrayList<>();
		BigDecimal shortage = BigDecimal.ZERO;
		BigDecimal surplus = BigDecimal.ZERO;
		String evidenceUpsert = """
				INSERT INTO distribution_inventory_count_evidence
				(shop_id, product_id, category_id, counted_quantity_kg, counted_at, scrap_quantity_kg, loss_quantity_kg)
				VALUES (?, ?, ?, ?, strftime('%Y-%m-%d %H:%M:%f', 'now', '+07:00'), ?, ?)
				ON CONFLICT (shop_id, product_id, category_id) DO UPDATE SET
				  counted_quantity_kg = excluded.counted_quantity_kg, counted_at = excluded.counted_at,
				  scrap_quantity_kg = excluded.scrap_quantity_kg, loss_quantity_kg = excluded.loss_quantity_kg
				""";
		for (InventoryCountItemRequest item : items) {
			String key = item.productId() + ":" + item.categoryId();
			if (!seen.add(key)) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Dòng kiểm kê bị trùng", null);
			Integer valid = jdbc.queryForObject("""
					SELECT COUNT(*) FROM products p JOIN product_categories c ON c.id = ?
					WHERE p.id = ? AND p.shop_id = ? AND c.shop_id = p.shop_id
					""", Integer.class, item.categoryId(), item.productId(), shops.currentId());
			if (valid == null || valid == 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Sản phẩm hoặc loại nhôm không thuộc cửa hàng hiện tại", null);
			Balance balance = lockBalance(item.productId(), item.categoryId());
			BigDecimal preCountQty = preCountQuantity(item.productId(), item.categoryId(), balance.quantity());
			BigDecimal counted = item.countedQuantityKg().setScale(InventoryMath.QTY_SCALE, InventoryMath.ROUNDING);
			BigDecimal deltaFromPreCount = counted.subtract(preCountQty).setScale(InventoryMath.QTY_SCALE, InventoryMath.ROUNDING);
			if (deltaFromPreCount.signum() > 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Khối lượng còn trong kho không được lớn hơn tồn sổ (" + preCountQty.stripTrailingZeros().toPlainString() + " kg)", null);
			BigDecimal scrap = item.scrapKg() == null ? BigDecimal.ZERO : item.scrapKg().setScale(InventoryMath.QTY_SCALE, InventoryMath.ROUNDING);
			BigDecimal shortageOfItem = deltaFromPreCount.abs();
			if (scrap.compareTo(shortageOfItem) > 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Vụn nhôm không thể lớn hơn khối lượng thiếu so với tồn sổ", null);
			BigDecimal pureLoss = shortageOfItem.subtract(scrap);
			BigDecimal delta = counted.subtract(balance.quantity()).setScale(InventoryMath.QTY_SCALE, InventoryMath.ROUNDING);
			if (delta.signum() == 0) {
				jdbc.update(evidenceUpsert, shops.currentId(), item.productId(), item.categoryId(), counted, scrap, pureLoss);
				continue;
			}
			Long unitIdValue = jdbc.queryForObject("""
					SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'tấn' AND is_active = 1
					""", Long.class, item.productId());
			long unitId = unitIdValue;
			BigDecimal quantityTon = delta.abs().divide(BigDecimal.valueOf(1000), 6, InventoryMath.ROUNDING);
			String type = delta.signum() < 0 ? "ADJUSTMENT_OUT" : "ADJUSTMENT_IN";
			DocumentRequest request = new DocumentRequest(type, countDate, null, null,
					null, null, "Kiểm kê tồn kho Phân phối", BigDecimal.ZERO, null, null, null,
					List.of(new ItemRequest(item.productId(), item.categoryId(), unitId, quantityTon,
							BigDecimal.ZERO, BigDecimal.ZERO, "kg", null, null, null, null)), false);
			DocumentDto draft = createDraft(request, true);
			DocumentDto confirmed = confirm(draft.id(), true);
			codes.add(confirmed.documentCode());
			jdbc.update(evidenceUpsert, shops.currentId(), item.productId(), item.categoryId(), counted, scrap, pureLoss);
			if (delta.signum() < 0) shortage = shortage.add(delta.abs()); else surplus = surplus.add(delta);
		}
		if (!codes.isEmpty()) audit.record(CurrentAdmin.get().id(), "DISTRIBUTION_INVENTORY_COUNT", "stock_balances",
				String.valueOf(shops.currentId()), "Điều chỉnh " + codes.size() + " dòng sau kiểm kê");
		return new InventoryCountResult(codes.size(), shortage, surplus, codes);
	}

	private BigDecimal preCountQuantity(long productId, long categoryId, BigDecimal currentBalance) {
		LocalDate lastClosed = jdbc.queryForObject("""
				SELECT MAX(period_to) FROM (
				    SELECT period_to FROM year_end_balances WHERE shop_id = ?
				    UNION ALL
				    SELECT period_to FROM distribution_period_closings WHERE shop_id = ?
				) closed
				""", (rs, i) -> SqlDialect.readDate(rs, 1),
				shops.currentId(), shops.currentId());
		BigDecimal netAdjustments = jdbc.queryForObject("""
				SELECT COALESCE(decimal_sum(m.quantity_delta_base), '0')
				FROM stock_movements m
				JOIN stock_documents d ON d.id = m.document_id
				WHERE d.shop_id = ? AND m.product_id = ? AND m.category_id = ?
				  AND d.document_type IN ('ADJUSTMENT_IN', 'ADJUSTMENT_OUT')
				  AND d.reversal_of_document_id IS NULL
				  AND d.status = 'CONFIRMED'
				  AND (? IS NULL OR m.movement_at >= ?)
				""", BigDecimal.class, shops.currentId(), productId, categoryId,
				SqlDialect.bindDate(lastClosed),
				lastClosed == null ? null : SqlDialect.bindDateTime(lastClosed.plusDays(1).atStartOfDay()));
		return currentBalance.subtract(netAdjustments == null ? BigDecimal.ZERO : netAdjustments)
				.setScale(InventoryMath.QTY_SCALE, InventoryMath.ROUNDING);
	}

	@Transactional(readOnly = true)
	public List<MovementDto> movements(long productId, LocalDate from, LocalDate to) {
		if ((from == null) != (to == null) || (from != null && to.isBefore(from)))
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Khoảng ngày biến động không hợp lệ", null);
		Integer owned = jdbc.queryForObject("SELECT COUNT(*) FROM products WHERE id = ? AND shop_id = ?",
				Integer.class, productId, shops.currentId());
		if (owned == null || owned == 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy sản phẩm", null);
		String dateFilter = from == null ? "" : " AND m.movement_at >= ? AND m.movement_at < ?";
		Object[] arguments = from == null ? new Object[]{productId} : new Object[]{productId,
				SqlDialect.bindDateTime(from.atStartOfDay()), SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay())};
		return jdbc.query("""
				SELECT m.id, m.movement_at, d.document_code, d.is_internal, m.movement_type, m.quantity_delta_base, m.unit_cost
				FROM stock_movements m
				JOIN stock_documents d ON d.id = m.document_id
				WHERE m.product_id = ?
				""" + dateFilter + """

				ORDER BY m.movement_at DESC, m.id DESC
				""" + (from == null ? " LIMIT 500" : ""), (rs, i) -> new MovementDto(
				rs.getLong("id"), SqlDialect.readDateTime(rs, "movement_at"), rs.getString("document_code"), rs.getBoolean("is_internal"),
				rs.getString("movement_type"), rs.getBigDecimal("quantity_delta_base"), rs.getBigDecimal("unit_cost")),
				arguments);
	}

	// ---------- Internals ----------

	private List<Line> buildLines(DocumentRequest request) {
		if (request.items().isEmpty()) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phiếu cần ít nhất một dòng hàng", null);
		ItemRequest firstItem = request.items().get(0);
		String pricingBasis = firstItem.pricingBasis();
		if ("SALE".equals(request.documentType()) && request.items().stream().anyMatch(item ->
				!java.util.Objects.equals(item.pricingBasis(), pricingBasis)
				|| (pricingBasis != null && !"LINE".equals(pricingBasis)
					&& !(!shops.isDistribution() && "KG".equals(pricingBasis))
					&& item.unitPrice().compareTo(firstItem.unitPrice()) != 0))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Phiếu phải dùng cùng cách tính tiền và cùng đơn giá khi tính theo tổng cân", null);
		}
		if (pricingBasis != null && !"PURCHASE".equals(request.documentType()) && !"SALE".equals(request.documentType())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Cách tính tiền không áp dụng cho phiếu này", null);
		}
		List<Line> lines = new ArrayList<>();
		for (ItemRequest item : request.items()) {
			String linePricingBasis = item.pricingBasis();
			if (item.categoryId() == null) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chọn loại nhôm cho từng dòng", null);
			}
			ProductInfo product = jdbc.query("""
					SELECT id, product_code, name, is_active, shop_id, sell_mode, kg_per_m2 FROM products WHERE id = ?
					""", (rs, i) -> new ProductInfo(
					rs.getLong("id"), rs.getString("product_code"), rs.getString("name"), rs.getBoolean("is_active"),
					rs.getLong("shop_id"), CatalogService.normalizeSellMode(rs.getString("sell_mode")),
					rs.getBigDecimal("kg_per_m2")),
					item.productId()).stream().findFirst()
					.orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR, "Sản phẩm không tồn tại", null));
			if (product.shopId() != shops.currentId()) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Sản phẩm " + product.code() + " không thuộc cửa hàng đang chọn", null);
			}
			if (!product.active()) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Sản phẩm " + product.code() + " đã ngừng dùng", null);
			}
			CategoryInfo category = jdbc.query("""
					SELECT id, name, is_active, shop_id FROM product_categories WHERE id = ?
					""", (rs, i) -> new CategoryInfo(
					rs.getLong("id"), rs.getString("name"), rs.getBoolean("is_active"), rs.getLong("shop_id")),
					item.categoryId()).stream().findFirst()
					.orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR, "Loại nhôm không tồn tại", null));
			if (category.shopId() != shops.currentId()) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Loại nhôm " + category.name() + " không thuộc cửa hàng đang chọn", null);
			}
			if (!category.active()) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Loại nhôm " + category.name() + " đã ngừng dùng", null);
			}
			UnitInfo unit = jdbc.query("""
					SELECT id, unit_name, factor_to_base, is_active FROM product_units
					WHERE id = ? AND product_id = ?
					""", (rs, i) -> new UnitInfo(
					rs.getLong("id"), rs.getString("unit_name"), rs.getBigDecimal("factor_to_base"),
					rs.getBoolean("is_active")), item.unitId(), item.productId()).stream().findFirst()
					.orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR,
							"Đơn vị không thuộc sản phẩm " + product.code(), null));
			if (!unit.active()) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Đơn vị " + unit.name() + " đã ngừng dùng", null);
			}
			String billing = normalizeBillingUnit(item.billingUnit(), unit.name(), request.documentType());
			if ("SALE".equals(request.documentType()) && "m2".equals(billing)) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Đã ngừng bán theo m²; chỉ bán theo cân", null);
			}
			BigDecimal width = null;
			BigDecimal height = null;
			BigDecimal quantity = item.quantityDocument();
			BigDecimal factor = unit.factor();
			BigDecimal quantityBase;
			String unitNameSnapshot = unit.name();
			if ("SALE".equals(request.documentType()) && "m2".equals(billing)) {
				unit = requireKgUnit(product.id(), product.code());
				width = item.widthM();
				height = item.heightM();
				BigDecimal stockKg = item.stockQuantityKg();
				if (width == null || height == null) {
					throw new BusinessException(ErrorCode.VALIDATION_ERROR,
							"Bán theo m² cần nhập chiều dài và chiều rộng (mét)", null);
				}
				if (stockKg == null || stockKg.signum() <= 0) {
					throw new BusinessException(ErrorCode.VALIDATION_ERROR,
							"Bán theo m² cần nhập khối lượng (kg) để trừ tồn kho", null);
				}
				quantity = width.multiply(height).setScale(InventoryMath.QTY_SCALE, InventoryMath.ROUNDING);
				if (quantity.signum() <= 0) {
					throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Diện tích phải lớn hơn 0", null);
				}
				stockKg = stockKg.setScale(InventoryMath.QTY_SCALE, InventoryMath.ROUNDING);
				factor = stockKg.divide(quantity, InventoryMath.COST_SCALE, InventoryMath.ROUNDING);
				quantityBase = stockKg;
				unitNameSnapshot = CatalogService.UNIT_AREA;
			} else if ("m2".equals(billing)) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Chỉ phiếu bán được tính tiền theo m²", null);
			} else {
				requireUnitForShop(request.documentType(), unit.name(), linePricingBasis != null);
				quantityBase = InventoryMath.toBaseQuantity(quantity, factor);
			}
			BigDecimal discount = BigDecimal.ZERO;
			BigDecimal lineTotal = pricedLineTotal(linePricingBasis, quantity, quantityBase, item.unitPrice());
			BigDecimal unitPrice = item.unitPrice();
			if ("PURCHASE".equals(request.documentType()) && "LINE".equals(linePricingBasis)) {
				if (quantityBase.signum() <= 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Nhập khối lượng lớn hơn 0", null);
				unitPrice = lineTotal.divide(quantityBase, InventoryMath.MONEY_SCALE, InventoryMath.ROUNDING);
			}
			BigDecimal referenceCost = null;
			Long sourceItemId = null;
			if (!shops.isDistribution() && "SALE".equals(request.documentType())) {
				var prices = jdbc.query("""
						SELECT i.id, decimal_divide(i.line_total, i.quantity_base, 6) AS cost_per_kg
						FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
						WHERE i.category_id = ? AND d.shop_id = ?
						  AND d.document_type = 'PURCHASE' AND d.status = 'CONFIRMED'
						  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id = d.id)
						  AND d.is_internal=0 AND i.buyback=0 AND d.document_date < ?
						ORDER BY DATE(d.document_date) DESC, d.id DESC, i.id DESC LIMIT 1
						""", (rs, row) -> new FactoryReference(rs.getLong("id"), rs.getBigDecimal("cost_per_kg")), category.id(),
						shops.currentId(), SqlDialect.bindDateTime(request.documentDate().toLocalDate().plusDays(1).atStartOfDay()));
				if (!prices.isEmpty()) {
					sourceItemId = prices.get(0).itemId();
					referenceCost = prices.get(0).costPerKg().setScale(6, InventoryMath.ROUNDING);
				}
			}
			boolean buyback = Boolean.TRUE.equals(item.buyback());
			if (buyback && (!"PURCHASE".equals(request.documentType()) || shops.isDistribution() || Boolean.TRUE.equals(request.internal())))
				throw lotError("Chỉ đánh dấu mua lại trên phiếu nhập ngoài của xưởng");
			if (item.buybackLotId()!=null || item.buybackKg()!=null || item.materialKg()!=null) {
				BigDecimal kg=item.buybackKg();
				BigDecimal material = item.materialKg()==null ? quantityBase : item.materialKg();
				if (!"SALE".equals(request.documentType()) || shops.isDistribution() || Boolean.TRUE.equals(request.internal()) || kg==null || item.buybackLotId()==null
						|| kg.signum()<=0 || kg.compareTo(material)>0)
					throw lotError("Số kg lấy từ lô phải lớn hơn 0 và tối đa bằng khối lượng vật tư sử dụng");
				var costs=jdbc.queryForList("""
						SELECT cost FROM buyback_lots WHERE id=? AND shop_id=? AND category_id=? AND day<=?
						  AND remaining IS NOT NULL
						""", BigDecimal.class,item.buybackLotId(),shops.currentId(),category.id(),request.documentDate().toLocalDate().toString());
				if (costs.isEmpty()) throw lotError("Lô mua lại chưa đối chiếu hoặc không phù hợp với ngày và loại nhôm");
				BigDecimal regularKg=material.subtract(kg);
				BigDecimal regular=referenceCost;
				if (regularKg.signum()>0 && regular==null) throw lotError("Thiếu giá vốn cho phần nhôm nguồn thường");
				referenceCost=kg.multiply(costs.get(0)).add(regularKg.multiply(regular==null ? BigDecimal.ZERO : regular))
						.divide(quantityBase,6,InventoryMath.ROUNDING);
			}
			lines.add(new Line(
					product, category, unit, billing, width, height, unitNameSnapshot, quantity, factor, quantityBase,
					unitPrice, discount, sourceItemId, referenceCost,
					"SALE".equals(request.documentType()) && item.buybackLotId()==null ? item.enteredCostPerKg() : null,
					lineTotal, linePricingBasis, blank(item.lineNote()),buyback,item.buybackLotId(),item.buybackKg(),item.materialKg()));
		}
		return lines;
	}

	@Transactional
	public void reconcileBuyback(long id, BigDecimal kg) {
		shops.requireManufacturing();
		if (kg==null || kg.signum()<0 || kg.scale()>6 || jdbc.update("""
				UPDATE stock_document_items SET buyback_opening_kg=?
				WHERE id=? AND id IN (SELECT id FROM buyback_lots WHERE shop_id=?)
				  AND buyback_opening_kg IS NULL AND decimal_compare(quantity_base,?)>=0
				""",SqlDialect.scaleQty(kg),id,shops.currentId(),SqlDialect.scaleQty(kg))!=1)
			throw lotError("Lô đã đối chiếu hoặc số kg vượt khối lượng nhập");
		audit.record(CurrentAdmin.get().id(),"RECONCILE_BUYBACK","stock_document_items",String.valueOf(id),"Kg thực còn: "+kg);
	}

	private static BusinessException lotError(String message) {
		return new BusinessException(ErrorCode.VALIDATION_ERROR,message,null);
	}

	private static BigDecimal pricedLineTotal(String pricingBasis, BigDecimal quantity, BigDecimal kg, BigDecimal price) {
		if (pricingBasis == null) return InventoryMath.lineTotal(quantity, price, BigDecimal.ZERO);
		BigDecimal billable = switch (pricingBasis) {
			case "LINE" -> BigDecimal.ONE;
			case "KG" -> kg;
			case "TA" -> kg.movePointLeft(2);
			case "TON" -> kg.movePointLeft(3);
			default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Đơn vị giá không hợp lệ", null);
		};
		return InventoryMath.lineTotal(billable, price, BigDecimal.ZERO);
	}

	private record FactoryReference(long itemId, BigDecimal costPerKg) {}

	private UnitInfo requireKgUnit(long productId, String productCode) {
		return jdbc.query("""
				SELECT id, unit_name, factor_to_base, is_active FROM product_units
				WHERE product_id = ? AND is_base_unit = 1 AND is_active = 1
				""", (rs, i) -> new UnitInfo(
				rs.getLong("id"), rs.getString("unit_name"), rs.getBigDecimal("factor_to_base"),
				rs.getBoolean("is_active")), productId).stream().findFirst()
				.filter(u -> "kg".equalsIgnoreCase(u.name()))
				.orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Sản phẩm " + productCode + " thiếu đơn vị kg để trừ tồn", null));
	}

	private Totals totals(List<Line> lines, BigDecimal discountAmount) {
		BigDecimal subtotal = lines.stream().map(Line::lineTotal)
				.reduce(BigDecimal.ZERO, BigDecimal::add)
				.setScale(InventoryMath.MONEY_SCALE, InventoryMath.ROUNDING);
		BigDecimal discount = discountAmount == null ? BigDecimal.ZERO : discountAmount;
		if (discount.compareTo(subtotal) > 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Giảm giá không được vượt tổng tiền hàng", null);
        }
        BigDecimal total = InventoryMath.documentTotal(subtotal, discount);
		return new Totals(subtotal, discount.setScale(InventoryMath.MONEY_SCALE, InventoryMath.ROUNDING), total);
	}

	private void insertLines(long documentId, List<Line> lines) {
		for (Line line : lines) {
			jdbc.update("""
					INSERT INTO stock_document_items (document_id, product_id, category_id, unit_id,
					    product_code_snapshot, product_name_snapshot, category_name_snapshot,
					    unit_name_snapshot, billing_unit, width_m, height_m,
					    quantity_document, factor_to_base_snapshot,
				    quantity_base, unit_price, line_discount, line_total,
				    factory_purchase_item_id, factory_reference_cost_per_kg, entered_cost_per_kg, pricing_basis, line_note, buyback, buyback_opening_kg, buyback_lot_id, buyback_kg, material_kg)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
					""", documentId, line.product().id(), line.category().id(), line.unit().id(),
					line.product().code(), line.product().name(), line.category().name(),
					line.unitNameSnapshot(), line.billingUnit(),
					SqlDialect.scaleQty(line.widthM()),
					SqlDialect.scaleQty(line.heightM()),
					SqlDialect.scaleQty(line.quantity()),
					SqlDialect.scale(line.factor(), 8),
					SqlDialect.scaleQty(line.quantityBase()),
					SqlDialect.scaleMoney(line.unitPrice()),
					SqlDialect.scaleMoney(line.discount()),
					SqlDialect.scaleMoney(line.lineTotal()),
					line.factoryPurchaseItemId(),
					SqlDialect.scaleQty(line.factoryReferenceCostPerKg()),
					SqlDialect.scaleQty(line.enteredCostPerKg()), line.pricingBasis(), line.lineNote(),line.buyback(),line.buyback()?SqlDialect.scaleQty(line.quantityBase()):null,
					line.buybackLotId(),SqlDialect.scaleQty(line.buybackKg()),SqlDialect.scaleQty(line.materialKg()));
		}
	}

	private DocRow lock(long id) {
		return jdbc.query("""
				SELECT id, document_code, document_type, status, document_date
				FROM stock_documents WHERE id = ? AND shop_id = ?
				""", (rs, i) -> new DocRow(
				rs.getLong("id"), rs.getString("document_code"), rs.getString("document_type"),
				rs.getString("status"), SqlDialect.readDateTime(rs, "document_date")), id, shops.currentId())
				.stream().findFirst()
				.orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy phiếu", null));
	}

	private DocRow lockAny(long id) {
		return jdbc.query("""
				SELECT id, document_code, document_type, status, document_date
				FROM stock_documents WHERE id = ?
				""", (rs, i) -> new DocRow(
				rs.getLong("id"), rs.getString("document_code"), rs.getString("document_type"),
				rs.getString("status"), SqlDialect.readDateTime(rs, "document_date")), id)
				.stream().findFirst()
				.orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy phiếu", null));
	}

	private void ensureBalance(long productId, long categoryId) {
		Integer count = jdbc.queryForObject(
				"SELECT COUNT(*) FROM stock_balances WHERE product_id = ? AND category_id = ?",
				Integer.class, productId, categoryId);
		if (count == null || count == 0) {
			jdbc.update("""
					INSERT INTO stock_balances (product_id, category_id, quantity_base, average_cost_per_base)
					VALUES (?, ?, 0, 0)
					""", productId, categoryId);
		}
	}

	private Balance lockBalance(long productId, long categoryId) {
		ensureBalance(productId, categoryId);
		return jdbc.query("""
				SELECT quantity_base, average_cost_per_base FROM stock_balances
				WHERE product_id = ? AND category_id = ?
				""", (rs, i) -> new Balance(rs.getBigDecimal("quantity_base"), rs.getBigDecimal("average_cost_per_base")),
				productId, categoryId).stream().findFirst()
				.orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR, "Thiếu số dư tồn kho", null));
	}

	private List<StoredItem> storedItems(long documentId) {
		return new ArrayList<>(jdbc.query("""
				SELECT id, product_id, category_id, quantity_base, line_total
				FROM stock_document_items WHERE document_id = ?
				""", (rs, i) -> new StoredItem(
				rs.getLong("id"), rs.getLong("product_id"), rs.getLong("category_id"),
				rs.getBigDecimal("quantity_base"), rs.getBigDecimal("line_total")), documentId));
	}

	private List<ItemDto> items(long documentId) {
		return jdbc.query("""
				SELECT * FROM stock_document_items WHERE document_id = ? ORDER BY id
				""", (rs, i) -> new ItemDto(
				rs.getLong("id"), rs.getLong("product_id"), rs.getLong("category_id"),
				SqlDialect.readNullableLong(rs, "unit_id"),
				rs.getString("product_code_snapshot"), rs.getString("product_name_snapshot"),
				rs.getString("category_name_snapshot"),
				rs.getString("unit_name_snapshot"),
				rs.getString("billing_unit"),
				rs.getBigDecimal("width_m"),
				rs.getBigDecimal("height_m"),
				rs.getBigDecimal("quantity_document"),
				rs.getBigDecimal("factor_to_base_snapshot"), rs.getBigDecimal("quantity_base"),
				rs.getBigDecimal("unit_price"), rs.getBigDecimal("line_discount"), rs.getBigDecimal("line_total"),
				rs.getBigDecimal("cost_per_base_snapshot"), rs.getBigDecimal("cost_total_snapshot"),
				SqlDialect.readNullableLong(rs, "purchase_price_id"),
				rs.getBigDecimal("standard_cost_per_base_snapshot"),
				rs.getBigDecimal("standard_cost_total_snapshot"),
				SqlDialect.readNullableLong(rs, "factory_purchase_item_id"),
				rs.getBigDecimal("factory_reference_cost_per_kg"), rs.getBigDecimal("entered_cost_per_kg"), rs.getString("pricing_basis"), rs.getString("line_note"),rs.getBoolean("buyback"),SqlDialect.readNullableLong(rs,"buyback_lot_id"),rs.getBigDecimal("buyback_kg"),rs.getBigDecimal("material_kg")), documentId);
	}

	private BigDecimal paid(long documentId, String type) {
		BigDecimal value = "SALE".equals(type)
				? jdbc.queryForObject(
						"""
						SELECT COALESCE(decimal_sum(decimal_add(p.amount, COALESCE(f.discount_vnd, 0))), '0')
						FROM sales_payments p LEFT JOIN financial_transactions f ON f.id = p.financial_transaction_id
						WHERE p.document_id = ?
						""",
						BigDecimal.class, documentId)
				: "PURCHASE".equals(type)
						? jdbc.queryForObject("""
								SELECT COALESCE(decimal_sum(amount), '0') FROM (
                                    SELECT decimal_add(amount, supplier_discount_amount) AS amount FROM financial_transactions WHERE reference_type='STOCK_DOCUMENT'
                                      AND reference_id=? AND category='PURCHASE_PAYMENT' AND status='CONFIRMED'
                                    UNION ALL SELECT amount FROM customer_supplier_offsets WHERE purchase_id=? AND void_reason IS NULL
                                )
								""", BigDecimal.class, documentId, documentId)
						: BigDecimal.ZERO;
		return value == null ? BigDecimal.ZERO : value;
	}

	private List<PaymentDto> payments(long documentId, String type) {
		if ("SALE".equals(type)) {
			return jdbc.query("""
					SELECT p.id, p.payment_date, p.amount, p.payment_method, p.note, p.collected_by_name,
					       COALESCE(f.discount_vnd, 0) AS discount
					FROM sales_payments p LEFT JOIN financial_transactions f ON f.id = p.financial_transaction_id
					WHERE p.document_id = ? ORDER BY p.payment_date, p.id
					""", (rs, i) -> new PaymentDto(
					rs.getLong("id"), SqlDialect.readDateTime(rs, "payment_date"), rs.getBigDecimal("amount"),
					localizePaymentMethod(rs.getString("payment_method")), rs.getString("note"),
					rs.getString("collected_by_name"), BigDecimal.ZERO, null, rs.getLong("discount")), documentId);
		}
		if ("PURCHASE".equals(type)) {
			return jdbc.query("""
					SELECT id, transaction_date, amount, description, supplier_discount_amount,
					       CASE WHEN f.idempotency_key LIKE 'supplier-pay:%' THEN (
					           SELECT decimal_sum(p.amount) FROM financial_transactions p
					           WHERE p.shop_id = f.shop_id AND p.category = 'PURCHASE_PAYMENT' AND p.status = 'CONFIRMED'
					             AND p.reference_type = 'STOCK_DOCUMENT'
					             AND p.idempotency_key = substr(f.idempotency_key, 1, length(f.idempotency_key) - length(f.reference_id)) || p.reference_id
					       ) END AS supplier_payment_total
					FROM financial_transactions f
					WHERE reference_type = 'STOCK_DOCUMENT' AND reference_id = ?
					  AND category = 'PURCHASE_PAYMENT' AND status = 'CONFIRMED'
					ORDER BY transaction_date, id
					""", (rs, i) -> {
				String description = rs.getString("description");
				return new PaymentDto(
						rs.getLong("id"),
						SqlDialect.readDateTime(rs, "transaction_date"),
						rs.getBigDecimal("amount"),
						extractPaymentMethodFromDescription(description),
						extractPaymentNoteFromDescription(description),
						null, rs.getBigDecimal("supplier_discount_amount"), rs.getBigDecimal("supplier_payment_total"), 0);
			}, documentId);
		}
		return List.of();
	}

	private static String localizePaymentMethod(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		String value = raw.trim();
		String upper = value.toUpperCase();
		if ("CASH".equals(upper) || "TIỀN MẶT".equalsIgnoreCase(value) || value.equalsIgnoreCase("Tien mat")) {
			return "Tiền mặt";
		}
		if ("TRANSFER".equals(upper) || "CHUYỂN KHOẢN".equalsIgnoreCase(value)
				|| value.equalsIgnoreCase("Chuyen khoan")) {
			return "Chuyển khoản";
		}
		if (upper.contains("CASH")) {
			return "Tiền mặt";
		}
		if (upper.contains("TRANSFER")) {
			return "Chuyển khoản";
		}
		return value;
	}

	private static String extractPaymentMethodFromDescription(String description) {
		if (description == null || description.isBlank()) {
			return null;
		}
		String marker = "Hình thức thanh toán: ";
		int start = description.indexOf(marker);
		if (start >= 0) {
			String rest = description.substring(start + marker.length());
			int end = rest.indexOf(". Ghi chú:");
			String raw = end >= 0 ? rest.substring(0, end) : rest;
			return localizePaymentMethod(raw.trim());
		}
		return localizePaymentMethod(description);
	}

	private static String extractPaymentNoteFromDescription(String description) {
		if (description == null || description.isBlank()) {
			return null;
		}
		String marker = "Ghi chú: ";
		int start = description.indexOf(marker);
		if (start < 0) {
			return null;
		}
		return description.substring(start + marker.length()).trim();
	}

	private Long reversedBy(long documentId) {
		List<Long> ids = jdbc.queryForList(
				"SELECT id FROM stock_documents WHERE reversal_of_document_id = ?", Long.class, documentId);
		return ids.isEmpty() ? null : ids.get(0);
	}

	private long insertReturningId(String sql, Object... args) {
		GeneratedKeyHolder keys = new GeneratedKeyHolder();
		jdbc.update(connection -> {
			PreparedStatement ps = connection.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS);
			for (int i = 0; i < args.length; i++) {
				ps.setObject(i + 1, args[i]);
			}
			return ps;
		}, keys);
		return keys.getKey().longValue();
	}

	private static void requireSupported(String type) {
		if (!SUPPORTED.contains(type)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Loại phiếu không hỗ trợ", null);
		}
	}

	/** Phiếu nhập bắt buộc người nhập; phiếu bán bắt buộc người xuất. Tên không bắt đầu bằng số. */
	private static void requirePurchaseReceivedBy(DocumentRequest request) {
		NameValidation.requireNoLeadingDigit(
				"PURCHASE".equals(request.documentType()) ? "Nhà cung cấp" : "Khách hàng",
				request.counterpartyName());
		NameValidation.requireNoLeadingDigit(
				"PURCHASE".equals(request.documentType()) ? "Người giao" : "Người xuất",
				request.issuedBy());
		NameValidation.requireNoLeadingDigit(
				"PURCHASE".equals(request.documentType()) ? "Người nhập" : "Người nhận",
				request.receivedBy());
		if ("SALE".equals(request.documentType())) {
			String issuedBy = blank(request.issuedBy());
			if (issuedBy == null) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Nhập người xuất", null);
			}
			if (issuedBy.length() > 150) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Người xuất tối đa 150 ký tự", null);
			}
			return;
		}
		if (!"PURCHASE".equals(request.documentType())) {
			return;
		}
		String receivedBy = blank(request.receivedBy());
		if (receivedBy == null) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Nhập người nhập", null);
		}
		if (receivedBy.length() > 50) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Người nhập tối đa 50 ký tự", null);
		}
	}

	private Long resolveCustomerId(DocumentRequest request) {
		if (!"SALE".equals(request.documentType()) || request.customerId() == null) {
			return null;
		}
		Integer ok = jdbc.queryForObject(
				"SELECT COUNT(*) FROM customers WHERE id = ? AND shop_id = ? AND is_active = 1",
				Integer.class, request.customerId(), shops.currentId());
		if (ok == null || ok == 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy khách hàng", null);
		}
		return request.customerId();
	}

	private String resolveCounterpartyName(DocumentRequest request, Long customerId) {
		if (customerId != null) {
			String name = jdbc.queryForObject("SELECT name FROM customers WHERE id = ?", String.class, customerId);
			if (name != null && !name.isBlank()) {
				return name.trim();
			}
		}
		return blank(request.counterpartyName());
	}

	private static String blank(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	private void assertFactoryYearOpen(LocalDateTime date) {
		String day = SqlDialect.bindDate(date.toLocalDate());
		Integer closed = jdbc.queryForObject("""
				SELECT COUNT(*) FROM factory_year_counts
				WHERE status = 'CLOSED' AND period_from <= ? AND period_to >= ?
				""", Integer.class, day, day);
		if (closed != null && closed > 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Ngày phiếu thuộc kỳ đã chốt kiểm kê xưởng; không thể sửa phiếu", null);
		}
	}

	private record DocRow(long id, String code, String type, String status, LocalDateTime date) {
	}

	private static void rejectInternalTransfer(DocumentRequest request) {
		if (Boolean.TRUE.equals(request.internal())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Đã ngừng lập phiếu giao dịch nội bộ", null);
		}
	}

	private void requireExternalDraft(long id) {
		if (Boolean.TRUE.equals(jdbc.queryForObject("SELECT is_internal FROM stock_documents WHERE id = ?", Boolean.class, id))) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Đã ngừng sửa và xác nhận phiếu giao dịch nội bộ", null);
		}
	}

	private void requireUnitForShop(String documentType, String unitName, boolean explicitPricing) {
		String unit = unitName == null ? "" : unitName.trim();
		if (isAreaUnit(unit)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Đã ngừng dùng đơn vị m² trên phiếu nhập/bán mới", null);
		}
		if (shops.isDistribution() && !"PURCHASE".equals(documentType) && !explicitPricing) {
			if (!"tấn".equals(unit)) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phân phối chỉ bán theo tấn", null);
			}
			return;
		}
		if ("SALE".equals(documentType)) {
			if (!"kg".equalsIgnoreCase(unit) && !"tạ".equals(unit) && !"tấn".equals(unit)) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Xưởng chỉ bán theo kg, tạ hoặc tấn", null);
			}
			return;
		}
		if ("PURCHASE".equals(documentType) && !"kg".equalsIgnoreCase(unit) && !"tấn".equals(unit) && !"tạ".equals(unit)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phiếu nhập dùng kg, tạ hoặc tấn", null);
		}
	}

	private static boolean isAreaUnit(String unitName) {
		if (unitName == null) {
			return false;
		}
		String u = unitName.trim();
		return CatalogService.UNIT_AREA.equals(u) || "m2".equalsIgnoreCase(u);
	}

	private static String normalizeBillingUnit(String billingUnit, String unitName, String documentType) {
		if (billingUnit != null && !billingUnit.isBlank()) {
			String b = billingUnit.trim().toLowerCase();
			if ("m2".equals(b) || "m²".equals(b)) {
				return "m2";
			}
			if ("kg".equals(b) || "tấn".equals(b) || "tạ".equals(b)) {
				return "kg";
			}
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Đơn vị tính tiền chỉ nhận kg hoặc m2", null);
		}
		if ("SALE".equals(documentType) && isAreaUnit(unitName)) {
			return "m2";
		}
		return "kg";
	}

	private record Balance(BigDecimal quantity, BigDecimal cost) {
	}


	private record StoredItem(
			long id, long productId, long categoryId, BigDecimal quantityBase, BigDecimal lineTotal) {
	}

	private record ProductInfo(
			long id, String code, String name, boolean active, long shopId, String sellMode, BigDecimal kgPerM2) {
	}

	private record CategoryInfo(long id, String name, boolean active, long shopId) {
	}

	private record UnitInfo(long id, String name, BigDecimal factor, boolean active) {
	}

	private record Line(
			ProductInfo product, CategoryInfo category, UnitInfo unit, String billingUnit,
			BigDecimal widthM, BigDecimal heightM,
			String unitNameSnapshot, BigDecimal quantity, BigDecimal factor, BigDecimal quantityBase,
			BigDecimal unitPrice, BigDecimal discount, Long factoryPurchaseItemId,
			BigDecimal factoryReferenceCostPerKg, BigDecimal enteredCostPerKg, BigDecimal lineTotal, String pricingBasis, String lineNote, boolean buyback, Long buybackLotId, BigDecimal buybackKg, BigDecimal materialKg) {
	}

	private record Totals(BigDecimal subtotal, BigDecimal discount, BigDecimal total) {
	}
}
