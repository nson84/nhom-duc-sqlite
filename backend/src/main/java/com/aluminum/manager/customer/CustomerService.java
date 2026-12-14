package com.aluminum.manager.customer;

import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.NameValidation;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.customer.CustomerDtos.CustomerDocumentRow;
import com.aluminum.manager.customer.CustomerDtos.CustomerDto;
import com.aluminum.manager.customer.CustomerDtos.CustomerRequest;
import com.aluminum.manager.customer.CustomerDtos.CustomerSummary;
import com.aluminum.manager.customer.CustomerDtos.ReminderDto;
import com.aluminum.manager.customer.CustomerDtos.ReminderRequest;
import com.aluminum.manager.security.CurrentAdmin;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.shop.ShopScope;
import com.aluminum.manager.system.AuditService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class CustomerService {

	private static final int MONEY_SCALE = 0;
	private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

	private final JdbcTemplate jdbc;
	private final AuditService audit;
	private final ShopAccess shops;

	public CustomerService(JdbcTemplate jdbc, AuditService audit, ShopAccess shops) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.shops = shops;
	}

	private static final String PAPER_PENDING_SQL = """
			COALESCE((SELECT action FROM customer_paper_ledger
			  WHERE customer_id=c.id AND action IN ('PENDING','OPEN','EDIT','DELETE')
			    AND (? IS NULL OR effective_date<=?) ORDER BY id DESC LIMIT 1)='PENDING',0)
			""";
	@Transactional(readOnly = true)
	public List<CustomerDto> list(String q, Boolean activeOnly, LocalDate from, LocalDate to) {
		StringBuilder sql = new StringBuilder("""
				SELECT c.id, c.name, c.phone, c.note, c.is_active, s.code AS shop_code, s.name AS shop_name, %s AS paper_pending
				FROM customers c
				JOIN shops s ON s.id = c.shop_id
				WHERE 1 = 1
				""".formatted(PAPER_PENDING_SQL));
		List<Object> args = new ArrayList<>();
		args.add(SqlDialect.bindDate(to));
		args.add(SqlDialect.bindDate(to));
		appendShopFilter(sql, args, "c");
		if (activeOnly == null || activeOnly) {
			sql.append(" AND c.is_active = 1");
		}
		if (q != null && !q.isBlank()) {
			sql.append(" AND (search_key(c.name) LIKE search_key(?) OR IFNULL(c.phone, '') LIKE ?)");
			String like = "%" + q.trim() + "%";
			args.add(like);
			args.add(like);
		}
		if (from != null || to != null) {
			sql.append("""
					 AND (s.code = 'MANUFACTURING' OR EXISTS (
					    SELECT 1 FROM stock_documents d
					    WHERE d.customer_id = c.id
					      AND d.document_type = 'SALE'
					      AND d.status = 'CONFIRMED'
					      AND d.trashed_at IS NULL
					      AND d.reversal_of_document_id IS NULL
					      AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id = d.id)
					""");
			if (from != null) {
				sql.append(" AND d.document_date >= ?");
				args.add(SqlDialect.bindDateTime(from.atStartOfDay()));
			}
			if (to != null) {
				sql.append(" AND d.document_date < ?");
				args.add(SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay()));
			}
			sql.append("))");
		}
		sql.append(" ORDER BY c.name LIMIT 500");
		return jdbc.query(sql.toString(), (rs, i) -> {
			long id = rs.getLong("id");
			DebtTotals account = "MANUFACTURING".equals(rs.getString("shop_code"))
					? workshopPeriodTotals(id, from, to) : distributionPeriodTotals(id, from, to);
			return new CustomerDto(
					id,
					rs.getString("name"),
					rs.getString("phone"),
					rs.getString("note"),
					rs.getBoolean("is_active"),
					rs.getString("shop_code"),
					rs.getString("shop_name"),
					account.totalSales(),
					account.outstanding(),
					account.openCount(), account.receivedAmount(), account.deliveredKg(), account.internalCount() > 0, rs.getBoolean("paper_pending"));
		}, args.toArray());
	}

	@Transactional(readOnly = true)
	public CustomerSummary get(long id) {
		return get(id, null, null);
	}

	@Transactional(readOnly = true)
	public CustomerSummary get(long id, LocalDate from, LocalDate to) {
		CustomerRow row = requireCustomer(id, true);
		DebtTotals debt = "MANUFACTURING".equals(row.shopCode())
				? workshopPeriodTotals(id, from, to) : distributionPeriodTotals(id, from, to);
		var sales = jdbc.queryForObject("""
				SELECT COUNT(*) AS sale_count, COALESCE(decimal_sum(CASE
				  WHEN d.is_internal=0 AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL
				    AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id)
				  THEN decimal_subtract(d.subtotal,d.total_amount) ELSE '0' END),'0') AS invoice_discount
				FROM stock_documents d
				WHERE customer_id = ? AND document_type = 'SALE' AND status = 'CONFIRMED'
				  AND (? IS NULL OR document_date >= ?)
				  AND (? IS NULL OR document_date < ?)
				""", (rs, i) -> new SalesSummary(rs.getInt("sale_count"), rs.getBigDecimal("invoice_discount")), id, SqlDialect.bindDate(from),
				from == null ? null : SqlDialect.bindDateTime(from.atStartOfDay()),
				SqlDialect.bindDate(to),
				to == null ? null : SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay()));
		return new CustomerSummary(
				row.id(), row.name(), row.phone(), row.note(), row.active(),
				row.shopCode(), row.shopName(),
				debt.totalSales(), sales.invoiceDiscount(), serviceTotal(id, from, to), debt.outstanding(),
				sales.count(),
				debt.openCount(), debt.receivedAmount(), debt.deliveredKg(), debt.internalCount() > 0);
	}

	private record SalesSummary(int count, BigDecimal invoiceDiscount) {}

	@Transactional
	public CustomerDto create(CustomerRequest request) {
		NameValidation.requireNoLeadingDigit("Tên khách hàng", request.name());
		String name = request.name().trim();
		String phone = blank(request.phone());
		String note = blank(request.note());
		boolean active = request.active() == null || request.active();
		long id;
		try {
			id = insert("""
					INSERT INTO customers (shop_id, name, phone, note, is_active)
					VALUES (?, ?, ?, ?, ?)
					""", shops.currentId(), name, phone, note, active);
		} catch (DuplicateKeyException ex) {
			throw new BusinessException(ErrorCode.DUPLICATE_PRODUCT_CODE, "Tên khách đã có trong cửa hàng này", null);
		}
		audit.record(CurrentAdmin.get().id(), "CREATE_CUSTOMER", "customers", String.valueOf(id), name);
		return toDto(requireCustomer(id, false));
	}

	@Transactional
	public CustomerDto update(long id, CustomerRequest request) {
		CustomerRow existing = requireCustomer(id, false);
		if (existing.shopId() != shops.currentId()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không sửa khách cửa hàng khác", null);
		}
		NameValidation.requireNoLeadingDigit("Tên khách hàng", request.name());
		String name = request.name().trim();
		try {
			jdbc.update("""
					UPDATE customers SET name = ?, phone = ?, note = ?, is_active = ?
					WHERE id = ?
					""", name, blank(request.phone()), blank(request.note()),
					request.active() == null || request.active(), id);
		} catch (DuplicateKeyException ex) {
			throw new BusinessException(ErrorCode.DUPLICATE_PRODUCT_CODE, "Tên khách đã có trong cửa hàng này", null);
		}
		audit.record(CurrentAdmin.get().id(), "UPDATE_CUSTOMER", "customers", String.valueOf(id), name);
		return toDto(requireCustomer(id, false));
	}

	@Transactional(readOnly = true)
	public List<CustomerDocumentRow> documents(long customerId, String paymentStatus) {
		return documents(customerId, paymentStatus, null, null);
	}

	@Transactional(readOnly = true)
	public List<CustomerDocumentRow> documents(long customerId, String paymentStatus, LocalDate from, LocalDate to) {
		return documents(customerId, paymentStatus, from, to, false);
	}

	private List<CustomerDocumentRow> documents(long customerId, String paymentStatus, LocalDate from, LocalDate to, boolean statement) {
		var customer = requireCustomer(customerId, true);
		StringBuilder sql = new StringBuilder("""
				SELECT d.id, d.document_code, d.document_date, d.status, d.total_amount, d.payment_status, d.is_internal,
				       COALESCE((SELECT decimal_sum(p.amount) FROM sales_payments p WHERE p.document_id = d.id), '0') AS paid_amount,
				       COALESCE((SELECT decimal_sum(f.discount_vnd) FROM sales_payments p
				                 JOIN financial_transactions f ON f.id = p.financial_transaction_id WHERE p.document_id = d.id), '0') AS payment_discount,
                       COALESCE((SELECT decimal_sum(i.quantity_base) FROM stock_document_items i WHERE i.document_id=d.id),'0') AS quantity_kg
				FROM stock_documents d
				WHERE d.customer_id = ? AND d.document_type = 'SALE'
				""");
		List<Object> args = new ArrayList<>();
		args.add(customerId);
        if (statement || "MANUFACTURING".equals(customer.shopCode())) {
            sql.append(" AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id)");
        }
		if (statement) sql.append(" AND d.status = 'CONFIRMED' AND d.is_internal = 0");
		if (from != null) { sql.append(" AND d.document_date >= ?"); args.add(SqlDialect.bindDateTime(from.atStartOfDay())); }
		if (to != null) { sql.append(" AND d.document_date < ?"); args.add(SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay())); }
		if (paymentStatus != null && !paymentStatus.isBlank()) {
			if ("OPEN".equalsIgnoreCase(paymentStatus)) {
				sql.append(" AND d.payment_status IN ('UNPAID', 'PARTIAL') AND d.status = 'CONFIRMED'");
			} else {
				sql.append(" AND d.payment_status = ?");
				args.add(paymentStatus);
			}
		}
		sql.append(" ORDER BY d.document_date DESC, d.id DESC");
		return jdbc.query(sql.toString(), (rs, i) -> {
			boolean internal = rs.getBoolean("is_internal");
			BigDecimal total = internal ? scale(BigDecimal.ZERO) : scale(rs.getBigDecimal("total_amount"));
			BigDecimal paid = internal ? scale(BigDecimal.ZERO) : scale(rs.getBigDecimal("paid_amount"));
			BigDecimal remaining = internal ? BigDecimal.ZERO : total.subtract(paid).subtract(rs.getBigDecimal("payment_discount")).max(BigDecimal.ZERO);
			return new CustomerDocumentRow(
					rs.getLong("id"),
					rs.getString("document_code"),
					SqlDialect.readDateTime(rs, "document_date"),
					rs.getString("status"),
					total,
					paid,
					remaining,
					rs.getString("payment_status"), internal, rs.getBigDecimal("quantity_kg"));
		}, args.toArray());
	}

	public record StatementItem(long documentId, String productName, BigDecimal quantityBase, BigDecimal unitPrice,
			BigDecimal lineTotal, String pricingBasis, String billingUnit, String unitName, String lineNote) {}

	public record DebtStatementData(BigDecimal opening, BigDecimal closing, List<CustomerDocumentRow> documents,
			List<StatementItem> items, List<ReceiptRow> receipts, List<ServiceCharge> charges,
			List<OffsetRow> offsets, List<PaperEntry> paperEntries) {}
	public record DebtExportCustomer(long id, String name, String phone) {}

	@Transactional(readOnly = true)
	public List<DebtExportCustomer> debtExportCustomers() {
		return jdbc.query("""
				SELECT id, name, phone FROM customers WHERE shop_id=? ORDER BY name, id
				""", (row, index) -> new DebtExportCustomer(row.getLong(1), row.getString(2), row.getString(3)), shops.currentId());
	}

	@Transactional(readOnly = true)
	public DebtStatementData debtStatement(long id, LocalDate from, LocalDate to) {
		var customer = requireCustomer(id, true);
		checkPaper(from != null && to != null && !from.isAfter(to), "Khoảng ngày in bảng kê không hợp lệ");
		var items = jdbc.query("""
				SELECT i.document_id, i.product_name_snapshot, i.quantity_base, i.unit_price, i.line_total,
				       i.pricing_basis, i.billing_unit, i.unit_name_snapshot, i.line_note
				FROM stock_document_items i JOIN stock_documents d ON d.id=i.document_id
				WHERE d.customer_id=? AND d.shop_id=? AND d.document_type='SALE' AND d.status='CONFIRMED'
				  AND d.is_internal=0 AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL
				  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id)
				  AND d.document_date>=? AND d.document_date<?
				ORDER BY i.document_id,i.id
				""", (rs, index) -> new StatementItem(rs.getLong(1), rs.getString(2), rs.getBigDecimal(3),
				rs.getBigDecimal(4), rs.getBigDecimal(5), rs.getString(6), rs.getString(7),
				rs.getString(8), rs.getString(9)), id, customer.shopId(), SqlDialect.bindDateTime(from.atStartOfDay()),
				SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay()));
		LocalDate prior = from.minusDays(1);
		if (ShopContext.DISTRIBUTION.equals(customer.shopCode())) {
			var documents = documents(id, null, from, to, true);
			var receipts = receipts(id).stream().filter(row -> "CONFIRMED".equals(row.status())).toList();
			BigDecimal opening = debtTotals(id, null, prior).totalSales().subtract(statementCredits(receipts, null, prior));
			BigDecimal sales = documents.stream().map(CustomerDocumentRow::totalAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
			BigDecimal closing = opening.add(sales).subtract(statementCredits(receipts, from, to));
			return new DebtStatementData(opening, closing, documents, items,
					receipts.stream().filter(row -> inStatementRange(row, from, to)).toList(), List.of(), List.of(), List.of());
		}
		return new DebtStatementData(workshopPeriodTotals(id, prior, prior).outstanding(),
				workshopPeriodTotals(id, from, to).outstanding(), documents(id, null, from, to), items,
				receipts(id), serviceCharges(id), offsets(id), paperEntries(id, to));
	}

	private static boolean inStatementRange(ReceiptRow row, LocalDate from, LocalDate to) {
		LocalDate date = LocalDate.parse(row.date().substring(0, 10));
		return (from == null || !date.isBefore(from)) && !date.isAfter(to);
	}

	private static BigDecimal statementCredits(List<ReceiptRow> receipts, LocalDate from, LocalDate to) {
		return receipts.stream().filter(row -> inStatementRange(row, from, to))
				.map(row -> row.amount().add(BigDecimal.valueOf(row.discount())))
				.reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	@Transactional(readOnly = true)
	public List<ReminderDto> reminders(long customerId) {
		requireCustomer(customerId, true);
		return jdbc.query("""
				SELECT r.id, r.customer_id, c.name AS customer_name, r.document_id, d.document_code,
				       r.remind_on, r.note, r.is_done, s.code AS shop_code, s.name AS shop_name
				FROM customer_payment_reminders r
				JOIN customers c ON c.id = r.customer_id
				JOIN shops s ON s.id = c.shop_id
				LEFT JOIN stock_documents d ON d.id = r.document_id
				WHERE r.customer_id = ?
				ORDER BY r.remind_on ASC, r.id ASC
				""", (rs, i) -> mapReminder(rs), customerId);
	}

	@Transactional(readOnly = true)
	public List<ReminderDto> dueReminders() {
		StringBuilder sql = new StringBuilder("""
				SELECT r.id, r.customer_id, c.name AS customer_name, r.document_id, d.document_code,
				       r.remind_on, r.note, r.is_done, s.code AS shop_code, s.name AS shop_name
				FROM customer_payment_reminders r
				JOIN customers c ON c.id = r.customer_id
				JOIN shops s ON s.id = c.shop_id
				LEFT JOIN stock_documents d ON d.id = r.document_id
				WHERE r.is_done = 0 AND r.remind_on <= ?
				""");
		List<Object> args = new ArrayList<>();
		args.add(SqlDialect.bindDate(LocalDate.now()));
		appendShopFilter(sql, args, "c");
		sql.append(" ORDER BY r.remind_on ASC, r.id ASC LIMIT 200");
		return jdbc.query(sql.toString(), (rs, i) -> mapReminder(rs), args.toArray());
	}

	@Transactional
	public ReminderDto createReminder(long customerId, ReminderRequest request) {
		CustomerRow customer = requireCustomer(customerId, false);
		if (customer.shopId() != shops.currentId()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tạo nhắc cho khách cửa hàng khác", null);
		}
		Long documentId = request.documentId();
		if (documentId != null) {
			Integer ok = jdbc.queryForObject("""
					SELECT COUNT(*) FROM stock_documents
					WHERE id = ? AND customer_id = ? AND document_type = 'SALE'
					""", Integer.class, documentId, customerId);
			if (ok == null || ok == 0) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phiếu không thuộc khách này", null);
			}
		}
		long id = insert("""
				INSERT INTO customer_payment_reminders (customer_id, document_id, remind_on, note, is_done)
				VALUES (?, ?, ?, ?, 0)
				""", customerId, documentId, SqlDialect.bindDate(request.remindOn()), blank(request.note()));
		audit.record(CurrentAdmin.get().id(), "CREATE_REMINDER", "customer_payment_reminders",
				String.valueOf(id), "Nhắc " + customer.name() + " ngày " + request.remindOn());
		return reminders(customerId).stream().filter(r -> r.id().equals(id)).findFirst()
				.orElseThrow(() -> new BusinessException(ErrorCode.INTERNAL_ERROR, "Không tải được nhắc", null));
	}

	@Transactional
	public ReminderDto markReminderDone(long customerId, long reminderId, boolean done) {
		requireCustomer(customerId, false);
		int updated = jdbc.update("""
				UPDATE customer_payment_reminders SET is_done = ?
				WHERE id = ? AND customer_id = ?
				""", done, reminderId, customerId);
		if (updated == 0) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy lịch nhắc", null);
		}
		audit.record(CurrentAdmin.get().id(), done ? "DONE_REMINDER" : "REOPEN_REMINDER",
				"customer_payment_reminders", String.valueOf(reminderId), null);
		return reminders(customerId).stream().filter(r -> r.id().equals(reminderId)).findFirst()
				.orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy lịch nhắc", null));
	}

	/** Gắn / gỡ khách trên phiếu bán (nháp hoặc đã xác nhận). */
	@Transactional
	public void linkDocument(long documentId, Long customerId) {
		DocLink doc = jdbc.query("""
				SELECT id, shop_id, document_type, counterparty_name FROM stock_documents WHERE id = ?
				""", (rs, i) -> new DocLink(
				rs.getLong("id"),
				rs.getLong("shop_id"),
				rs.getString("document_type"),
				rs.getString("counterparty_name")), documentId).stream().findFirst()
				.orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy phiếu", null));
		if (!"SALE".equals(doc.type())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chỉ gắn khách cho phiếu bán", null);
		}
		if (doc.shopId() != shops.currentId()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không sửa phiếu cửa hàng khác", null);
		}
		if (customerId == null) {
			jdbc.update("UPDATE stock_documents SET customer_id = NULL WHERE id = ?", documentId);
			return;
		}
		CustomerRow customer = requireCustomer(customerId, false);
		if (customer.shopId() != doc.shopId()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Khách không thuộc cửa hàng của phiếu", null);
		}
		jdbc.update("UPDATE stock_documents SET customer_id = ?, counterparty_name = ? WHERE id = ?",
				customerId, customer.name(), documentId);
		audit.record(CurrentAdmin.get().id(), "LINK_CUSTOMER", "stock_documents",
				String.valueOf(documentId), "Khách #" + customerId);
	}

	public Long findIdByNameInCurrentShop(String name) {
		if (name == null || name.isBlank()) {
			return null;
		}
		return jdbc.query("SELECT id FROM customers WHERE shop_id = ? AND name COLLATE customer_name = ? LIMIT 1",
				(rs, i) -> rs.getLong("id"), shops.currentId(), name.trim())
				.stream().findFirst().orElse(null);
	}

	public void requireOwnedByCurrentShop(long customerId) {
		CustomerRow row = requireCustomer(customerId, false);
		if (row.shopId() != shops.currentId()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Khách không thuộc cửa hàng hiện tại", null);
		}
	}

	private CustomerDto toDto(CustomerRow row) {
		DebtTotals debt = debtTotals(row.id());
		return new CustomerDto(
				row.id(), row.name(), row.phone(), row.note(), row.active(),
				row.shopCode(), row.shopName(),
				debt.totalSales(), debt.outstanding(), debt.openCount(), debt.receivedAmount(), debt.deliveredKg(), debt.internalCount() > 0, jdbc.queryForObject("SELECT "+PAPER_PENDING_SQL+" FROM customers c WHERE c.id=?", Boolean.class,null,null,row.id()));
	}

	/**
	 * @param forRead khi true và Admin {@code scope=all}: được đọc khách mọi shop.
	 *                Ghi luôn yêu cầu đúng shop hiện tại (trừ khi đã check riêng).
	 */
	private CustomerRow requireCustomer(long id, boolean forRead) {
		List<CustomerRow> rows = jdbc.query("""
				SELECT c.id, c.shop_id, c.name, c.phone, c.note, c.is_active, s.code AS shop_code, s.name AS shop_name
				FROM customers c
				JOIN shops s ON s.id = c.shop_id
				WHERE c.id = ?
				""", (rs, i) -> new CustomerRow(
				rs.getLong("id"),
				rs.getLong("shop_id"),
				rs.getString("name"),
				rs.getString("phone"),
				rs.getString("note"),
				rs.getBoolean("is_active"),
				rs.getString("shop_code"),
				rs.getString("shop_name")), id);
		if (rows.isEmpty()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy khách hàng", null);
		}
		CustomerRow row = rows.get(0);
		if (forRead && ShopScope.all()) {
			return row;
		}
		if (row.shopId() != shops.currentId()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy khách hàng", null);
		}
		return row;
	}

	private void appendShopFilter(StringBuilder sql, List<Object> args, String alias) {
		if (ShopScope.all()) {
			return;
		}
		sql.append(" AND ").append(alias).append(".shop_id = ?");
		args.add(shops.currentId());
	}

	public record PaperEntry(long id, LocalDate date, String action, long amount, String paperDate, Long receiptId, String note) {}
	public record PaperInput(String action, LocalDate date, Long amount, LocalDate paperDate, Long receiptId, String note, Long lastId) {}

	public List<PaperEntry> paperEntries(long id, LocalDate to) {
		requireCustomer(id, true);
		return jdbc.query("""
				SELECT * FROM customer_paper_ledger WHERE customer_id=? AND effective_date<=? ORDER BY id
				""", (rs,n) -> new PaperEntry(rs.getLong("id"), LocalDate.parse(rs.getString("effective_date")),
				rs.getString("action"),rs.getLong("amount"),rs.getString("paper_date"),
				SqlDialect.readNullableLong(rs,"receipt_id"),rs.getString("note")),id,to.toString());
	}

	private void checkPaper(boolean valid, String message) {
		if (!valid) throw new BusinessException(ErrorCode.VALIDATION_ERROR,message,null);
	}

	@Transactional
	public void recordPaper(long id, PaperInput input) {
		var customer = requireCustomer(id,false);
		checkPaper("MANUFACTURING".equals(customer.shopCode()),"Chỉ áp dụng cho khách Xưởng");
		var date = LocalDate.now();
		checkPaper(input.date()!=null && !input.date().isAfter(date),"Ngày đối chiếu không hợp lệ");
		var day = date.toString();
		checkPaper(jdbc.queryForObject("""
				SELECT EXISTS(SELECT 1 FROM factory_year_counts WHERE status='CLOSED'
				  AND (? BETWEEN period_from AND period_to OR ? BETWEEN period_from AND period_to))
				""",Integer.class,day,input.date().toString())==0,"Kỳ quyết toán đã chốt");
		var history = paperEntries(id,LocalDate.of(9999,12,31));
		var last = history.isEmpty() ? null : history.get(history.size()-1);
		checkPaper(input.lastId()!=null && input.lastId()==(last==null ? 0L : last.id()),"Sổ đã thay đổi. Mở lại để đối chiếu");
		checkPaper(last==null || !date.isBefore(last.date()),"Ngày đối chiếu phải sau hoặc bằng lần gần nhất");
		long amount = input.amount()==null ? 0 : input.amount();
		var previous = history.stream().filter(e -> !e.action().equals("APPLY") && !e.action().equals("RELEASE"))
				.reduce((first,second) -> second).orElse(null);
		boolean hasBalance = previous != null && (previous.action().equals("OPEN") || previous.action().equals("EDIT"));
		boolean empty = previous == null || previous.action().equals("DELETE");
		checkPaper(input.action()!=null && input.receiptId()==null,"Thao tác không hợp lệ");
		switch(input.action()) {
			case "PENDING" -> checkPaper(empty,"Đã có sổ nợ ngoài kỳ");
			case "OPEN","EDIT" -> {
				checkPaper(hasBalance == input.action().equals("EDIT"),"Số dư đã thay đổi");
				String start=jdbc.queryForObject("SELECT MAX(period_from) FROM year_period_starts WHERE shop_id=? AND period_from<=?",String.class,customer.shopId(),day);
				LocalDate boundary=start==null ? date : LocalDate.parse(start);
				checkPaper(input.paperDate()!=null && input.paperDate().isBefore(boundary),"Ngày chốt nợ cũ phải trước ngày bắt đầu kỳ");
				checkPaper(input.amount()!=null && amount>=0 && amount<=9007199254740991L,"Số tiền nợ cũ không hợp lệ");
			}
			case "DELETE" -> checkPaper(!empty,"Không có nợ sổ cũ để xóa");
			default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR,"Thao tác không hợp lệ",null);
		}
		jdbc.update("INSERT INTO customer_paper_ledger(customer_id,effective_date,action,amount,paper_date,receipt_id,note) VALUES(?,?,?,?,?,?,?)",
				id,day,input.action(),amount,SqlDialect.bindDate(input.paperDate()),input.receiptId(),blank(input.note()));
		audit.record(CurrentAdmin.get().id(),"CUSTOMER_PAPER_"+input.action(),"customers",String.valueOf(id),day);
	}
    public record WorkshopBookTotals(BigDecimal openingDebt, BigDecimal sales, BigDecimal receipts,
                                     BigDecimal closingDebt, BigDecimal receivedNow, BigDecimal currentDebt) {}

    @Transactional(readOnly = true)
    public WorkshopBookTotals workshopBookTotals(long id, LocalDate from, LocalDate to, LocalDate today) {
        checkPaper("MANUFACTURING".equals(requireCustomer(id, true).shopCode()), "Chỉ áp dụng sổ khách của Xưởng");
        LocalDate prior = from.minusDays(1);
        DebtTotals opening = workshopPeriodTotals(id, prior, prior);
        DebtTotals closing = workshopPeriodTotals(id, from, to);
        DebtTotals current = today.equals(to) ? closing : workshopPeriodTotals(id, from, today);
        return new WorkshopBookTotals(opening.outstanding(), closing.totalSales(), closing.receivedAmount(),
                closing.outstanding(), current.receivedAmount(), current.outstanding());
    }

	@Transactional(readOnly = true)
	public BigDecimal workshopReceivablesAt(LocalDate to) {
		checkPaper(!shops.isDistribution(), "Chỉ áp dụng sổ khách của Xưởng");
		var ids = jdbc.queryForList("SELECT id FROM customers WHERE shop_id = ?", Long.class, shops.currentId());
		return ids.stream().map(id -> workshopPeriodTotals(id, to, to).outstanding().max(BigDecimal.ZERO))
				.reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	private DebtTotals workshopPeriodTotals(long customerId, LocalDate from, LocalDate to) {
		var opening = jdbc.query("""
				SELECT amount,paper_date,action FROM customer_paper_ledger
				WHERE customer_id=? AND action IN ('OPEN','EDIT','DELETE') AND (? IS NULL OR effective_date<=?)
				ORDER BY id DESC LIMIT 1
				""",(rs,n)->new PaperEntry(0,null,rs.getString("action"),rs.getLong("amount"),rs.getString("paper_date"),null,null),
				customerId,SqlDialect.bindDate(to),SqlDialect.bindDate(to)).stream().filter(e->!e.action().equals("DELETE")).findFirst();
		BigDecimal openingPaperDebt = BigDecimal.valueOf(opening.map(PaperEntry::amount).orElse(0L));
		LocalDate afterPaper = opening.map(e->LocalDate.parse(e.paperDate()).plusDays(1)).orElse(null);
		var cashStart = afterPaper==null ? null : SqlDialect.bindDateTime(afterPaper.atStartOfDay());
		DebtTotals period = debtTotals(customerId, from, to);
		BigDecimal salesThroughEnd = java.util.Objects.equals(from,afterPaper) ? period.totalSales() : debtTotals(customerId,afterPaper,to).totalSales();
		var start = from == null ? null : SqlDialect.bindDateTime(from.atStartOfDay());
		var end = to == null ? null : SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay());
		return jdbc.queryForObject("""
				WITH receipts AS (
				  SELECT amount, discount_vnd, transaction_date AS received_on FROM financial_transactions
				  WHERE reference_type='CUSTOMER_RECEIPT' AND reference_id=? AND status='CONFIRMED'
				  UNION ALL
				  SELECT p.amount, 0, p.payment_date FROM sales_payments p JOIN stock_documents d ON d.id=p.document_id
				  WHERE d.customer_id=? AND d.document_type='SALE' AND d.status='CONFIRMED'
				    AND d.is_internal=0 AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL
				    AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id)
				)
				SELECT decimal_sum(CASE WHEN ? IS NULL OR received_on>=? THEN decimal_add(amount,discount_vnd) ELSE '0' END) AS paid_through_end,
				       decimal_sum(CASE WHEN ? IS NULL OR received_on>=? THEN amount ELSE '0' END) AS paid_in_period
				FROM receipts WHERE ? IS NULL OR received_on<?
				""", (rs, i) -> new DebtTotals(period.totalSales(),
				salesThroughEnd.add(serviceTotal(customerId,afterPaper,to)).add(openingPaperDebt)
					.subtract(scale(rs.getBigDecimal("paid_through_end"))).subtract(offsetTotal(customerId,afterPaper,to)), period.openCount(),
				scale(rs.getBigDecimal("paid_in_period")), period.deliveredKg(), period.internalCount()),
				customerId, customerId, cashStart, cashStart, start, start, end, end);
	}

	private BigDecimal offsetTotal(long id,LocalDate from,LocalDate to) {
        return jdbc.queryForObject("""
            SELECT COALESCE(decimal_sum(amount),'0') FROM customer_supplier_offsets WHERE customer_id=? AND void_reason IS NULL
            AND (? IS NULL OR effective_date>=?) AND (? IS NULL OR effective_date<=?)
            """,BigDecimal.class,id,SqlDialect.bindDate(from),SqlDialect.bindDate(from),SqlDialect.bindDate(to),SqlDialect.bindDate(to));
    }

    private DebtTotals debtTotals(long customerId) {
		return debtTotals(customerId, null, null);
	}

	private DebtTotals distributionPeriodTotals(long customerId, LocalDate from, LocalDate to) {
		var current = debtTotals(customerId, from, to);
		if (from == null) return current;
		var priorCredit = debtTotals(customerId, null, from.minusDays(1)).outstanding().min(BigDecimal.ZERO);
		return new DebtTotals(current.totalSales(), current.outstanding().add(priorCredit), current.openCount(),
				current.receivedAmount(), current.deliveredKg(), current.internalCount());
	}

	private DebtTotals debtTotals(long customerId, LocalDate from, LocalDate to) {
		var start = from == null ? null : SqlDialect.bindDateTime(from.atStartOfDay());
		var end = to == null ? null : SqlDialect.bindDateTime(to.plusDays(1).atStartOfDay());
		BigDecimal receipts = jdbc.queryForObject("""
				SELECT COALESCE(decimal_sum(amount),'0') FROM financial_transactions
				WHERE reference_type='CUSTOMER_RECEIPT' AND reference_id=? AND status='CONFIRMED'
				  AND (? IS NULL OR transaction_date>=?) AND (? IS NULL OR transaction_date<?)
				""", BigDecimal.class, customerId, start, start, end, end);
		return jdbc.query("""
				SELECT
				  COALESCE(decimal_sum(CASE WHEN d.is_internal = 0 THEN
				      COALESCE((SELECT decimal_sum(p.amount) FROM sales_payments p WHERE p.document_id = d.id), '0')
				      ELSE '0' END), '0') AS received_amount,
				  COALESCE(decimal_sum((SELECT decimal_sum(i.quantity_base) FROM stock_document_items i WHERE i.document_id = d.id)), '0') AS delivered_kg,
				  COALESCE(decimal_sum(CASE WHEN d.is_internal = 0 THEN d.total_amount ELSE '0' END), '0') AS total_sales,
				  COALESCE(decimal_sum(CASE
				      WHEN d.is_internal = 0 AND d.payment_status IN ('UNPAID', 'PARTIAL')
				      THEN decimal_subtract(d.total_amount, COALESCE((
				          SELECT decimal_sum(decimal_add(p.amount, COALESCE(f.discount_vnd, 0)))
				          FROM sales_payments p LEFT JOIN financial_transactions f ON f.id = p.financial_transaction_id
				          WHERE p.document_id = d.id
				      ), '0'))
				      ELSE '0' END), '0') AS outstanding,
				  COALESCE(SUM(CASE
				      WHEN d.is_internal = 0 AND d.payment_status IN ('UNPAID', 'PARTIAL') THEN 1
				      ELSE 0 END), 0) AS open_count,
				  COALESCE(SUM(CASE WHEN d.is_internal = 1 THEN 1 ELSE 0 END), 0) AS internal_count
				FROM stock_documents d
				WHERE d.customer_id = ? AND d.document_type = 'SALE' AND d.status = 'CONFIRMED'
				  AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL
				  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id = d.id)
				  AND (? IS NULL OR d.document_date >= ?)
				  AND (? IS NULL OR d.document_date < ?)
				""", (rs, i) -> new DebtTotals(
				scale(rs.getBigDecimal("total_sales")),
				scale(rs.getBigDecimal("outstanding")).subtract(receipts),
				rs.getInt("open_count"), scale(rs.getBigDecimal("received_amount")).add(receipts),
				rs.getBigDecimal("delivered_kg"), rs.getInt("internal_count")), customerId, start, start, end, end).get(0);
	}

	private ReminderDto mapReminder(java.sql.ResultSet rs) throws java.sql.SQLException {
		return new ReminderDto(
				rs.getLong("id"),
				rs.getLong("customer_id"),
				rs.getString("customer_name"),
				SqlDialect.readNullableLong(rs, "document_id"),
				rs.getString("document_code"),
				SqlDialect.readDate(rs, "remind_on"),
				rs.getString("note"),
				rs.getBoolean("is_done"),
				rs.getString("shop_code"),
				rs.getString("shop_name"));
	}

	private long insert(String sql, Object... args) {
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

	private static BigDecimal scale(BigDecimal value) {
		return (value == null ? BigDecimal.ZERO : value).setScale(MONEY_SCALE, ROUNDING);
	}

	private static String blank(String value) {
		return value == null || value.isBlank() ? null : value.trim();
	}

	public record ReceiptRow(String code, String date, BigDecimal amount, String description, String status, String method, String payer, String receiver, Long transactionId, long discount, String settlementFrom, String settlementTo, String note, boolean amountEditable) {}

	@Transactional(readOnly = true)
	public List<ReceiptRow> receipts(long id) {
		var customer = requireCustomer(id, true);
		boolean distribution = ShopContext.DISTRIBUTION.equals(customer.shopCode());
		var receipts = new LinkedHashMap<String, ReceiptRow>();
		jdbc.query("""
				SELECT transaction_code, transaction_date, amount, description, status, receipt_method, receipt_payer,
				       receipt_receiver, id AS transaction_id, discount_vnd, settlement_from, settlement_to,
				       NULL AS legacy_description, idempotency_key AS payment_key, NULL AS payment_note
				FROM financial_transactions
				WHERE shop_id=? AND reference_type='CUSTOMER_RECEIPT' AND reference_id=?
				UNION ALL
                SELECT 'HD-' || p.id, p.payment_date, p.amount, d.document_code || ' · ' || CASE p.payment_method WHEN 'CASH' THEN 'Tiền mặt' WHEN 'TRANSFER' THEN 'Chuyển khoản' ELSE p.payment_method END,
                       'CONFIRMED', p.payment_method, f.receipt_payer, p.collected_by_name, NULL,
                       COALESCE(f.discount_vnd, 0), NULL, NULL, f.description, p.idempotency_key, p.note
                FROM sales_payments p JOIN stock_documents d ON d.id=p.document_id
                LEFT JOIN financial_transactions f ON f.id = p.financial_transaction_id
                WHERE d.customer_id=? AND d.shop_id=? AND d.document_type='SALE' AND d.status='CONFIRMED'
                  AND d.is_internal=0 AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL
                  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id)
                UNION ALL
                SELECT f.transaction_code, f.transaction_date, f.amount, d.document_code, f.status, f.receipt_method,
                       f.receipt_payer, f.receipt_receiver, NULL, f.discount_vnd, NULL, NULL, f.description, f.idempotency_key, NULL
                FROM financial_transactions f JOIN stock_documents d ON d.id = f.reference_id AND d.shop_id = f.shop_id
                WHERE ? = 1 AND d.customer_id = ? AND d.shop_id = ? AND d.document_type = 'SALE'
                  AND f.reference_type = 'STOCK_DOCUMENT' AND f.category = 'SALE_RECEIPT' AND f.status = 'VOID'
                ORDER BY 2 DESC, 1 DESC
				""", rs -> {
			String payer = rs.getString("receipt_payer");
			if (payer == null && distribution) {
				payer = legacyInvoicePayer(rs.getString("legacy_description"));
			}
			var row = new ReceiptRow(rs.getString(1), rs.getString(2), rs.getBigDecimal(3),
					rs.getString(4), rs.getString(5), rs.getString(6), payer, rs.getString(8),
					SqlDialect.readNullableLong(rs, "transaction_id"), rs.getLong(10), rs.getString(11), rs.getString(12), rs.getString("payment_note"), distribution && rs.getString(1).startsWith("HD-"));
			String key = rs.getString("payment_key");
			if (distribution && key != null && key.matches("batch-[0-9a-f-]{36}-(?:[0-9]+|advance)")) {
				String batch = key.substring(0, key.lastIndexOf('-'));
				receipts.merge(batch + "/" + row.date(), row, (first, next) -> new ReceiptRow(
						first.code().startsWith("HD-") ? first.code() : next.code(),
						first.date(), first.amount().add(next.amount()), first.description() + " / " + next.description(),
						first.status(), first.method(), first.payer() == null ? next.payer() : first.payer(), first.receiver(),
						null, first.discount() + next.discount(), null, null, first.note() != null ? first.note() : next.note(), false));
			} else {
				receipts.put(row.code(), row);
			}
		}, customer.shopId(), id, id, customer.shopId(), distribution ? 1 : 0, id, customer.shopId());
		return List.copyOf(receipts.values());
	}

	private static String legacyInvoicePayer(String description) {
		if (description == null) return null;
		String payerLabel = ". Người trả: ";
		int start = description.indexOf(payerLabel);
		int note = description.indexOf(". Ghi chú: ");
		if (start < 0 || (note >= 0 && start >= note)) return null;
		start += payerLabel.length();
		int end = description.indexOf(". Người thu: ", start);
		return end < 0 || (note >= 0 && end > note) ? null : blank(description.substring(start, end));
	}

	public record ReceiptInput(java.util.UUID requestId, LocalDate date, BigDecimal amount, String method, String note, String payer, String receiver, Long discount, LocalDate settlementFrom, LocalDate settlementTo) {
        public ReceiptInput(java.util.UUID requestId, LocalDate date, BigDecimal amount, String method, String note, String payer, String receiver) {
            this(requestId,date,amount,method,note,payer,receiver,0L,null,null);
        }
    }

	@Transactional
	public String receive(long id, ReceiptInput input) {
        return saveReceipt(id, input, null);
    }

    @Transactional
    public String updateReceipt(long id, String code, ReceiptInput input) {
        return saveReceipt(id, input, code);
    }

    public BigDecimal settlementBalance(long id, LocalDate from, LocalDate to, String excludeCode) {
        requireCustomer(id,true);
        checkPaper(from != null && to != null && !from.isAfter(to), "Khoảng đối chiếu không hợp lệ");
        checkPaper(!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM financial_transactions WHERE reference_type='CUSTOMER_RECEIPT'
              AND reference_id=? AND status='CONFIRMED' AND discount_vnd>0 AND settlement_from<=?
              AND settlement_to>=? AND (settlement_from<>? OR settlement_to<>?)
              AND (? IS NULL OR transaction_code<>?))
            """,Boolean.class,id,to.toString(),from.toString(),from.toString(),to.toString(),excludeCode,excludeCode)),
            "Khoảng ngày trùng một phần với đợt đã giảm. Chọn đúng đợt cũ hoặc chọn đợt riêng");
        BigDecimal goods = debtTotals(id,from,to).totalSales().add(serviceTotal(id,from,to));
        BigDecimal paid = jdbc.queryForObject("""
            SELECT COALESCE(decimal_sum(value),'0') FROM (
                SELECT decimal_add(amount,discount_vnd) AS value FROM financial_transactions
                WHERE reference_type='CUSTOMER_RECEIPT' AND reference_id=? AND status='CONFIRMED'
                  AND COALESCE(settlement_to,date(transaction_date)) BETWEEN ? AND ?
                  AND (? IS NULL OR transaction_code<>?)
                UNION ALL
                SELECT p.amount FROM sales_payments p JOIN stock_documents d ON d.id=p.document_id
                WHERE d.customer_id=? AND d.status='CONFIRMED' AND d.document_type='SALE'
                  AND d.is_internal=0 AND d.trashed_at IS NULL AND d.reversal_of_document_id IS NULL
                  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id)
                  AND date(d.document_date) BETWEEN ? AND ?
            )
            """,BigDecimal.class,id,from.toString(),to.toString(),excludeCode,excludeCode,id,from.toString(),to.toString());
        BigDecimal offsets = jdbc.queryForObject("""
            SELECT COALESCE(decimal_sum(amount),'0') FROM customer_supplier_offsets
            WHERE customer_id=? AND void_reason IS NULL AND settlement_to BETWEEN ? AND ?
            """,BigDecimal.class,id,from.toString(),to.toString());
        return goods.subtract(paid).subtract(offsets);
    }

    public record ServiceChargeInput(java.util.UUID requestId, LocalDate date, long amount, String description) {}
    public record ServiceCharge(String code, String date, long amount, String description) {}

    @Transactional(readOnly = true)
    public List<ServiceCharge> serviceCharges(long id) {
        requireCustomer(id,true);
        return jdbc.query("""
                SELECT request_id, service_date, amount, description FROM customer_service_charges
                WHERE customer_id=? ORDER BY service_date DESC, request_id
                """, (rs,i) -> new ServiceCharge(rs.getString(1),rs.getString(2),rs.getLong(3),rs.getString(4)),id);
    }

    @Transactional
    public void addServiceCharge(long id, ServiceChargeInput input) {
        var customer = requireCustomer(id,false);
        checkPaper(customer.shopId() == shops.currentId() && "MANUFACTURING".equals(customer.shopCode())
                && input.requestId()!=null && input.date()!=null && !input.date().isAfter(LocalDate.now())
                && input.amount()>0 && input.amount()<=999_999_999_999_999L
                && input.description()!=null && !input.description().isBlank() && input.description().length()<=500,
                "Kiểm tra ngày, số tiền và nội dung dịch vụ");
        String code = input.requestId().toString();
        String day = input.date().toString();
        String description = input.description().trim();
        int inserted = jdbc.update("""
                INSERT INTO customer_service_charges(request_id,customer_id,service_date,amount,description)
                VALUES(?,?,?,?,?) ON CONFLICT(request_id) DO NOTHING
                """,code,id,day,input.amount(),description);
        if (inserted == 0) {
            checkPaper(jdbc.queryForObject("""
                    SELECT COUNT(*) FROM customer_service_charges
                    WHERE request_id=? AND customer_id=? AND service_date=? AND amount=? AND description=?
                    """,Integer.class,code,id,day,input.amount(),description)==1,"Yêu cầu đã được ghi với thông tin khác");
            return;
        }
        requireDiscountMonthOpen(day,customer.shopId());
        checkPaper(jdbc.queryForObject("SELECT COUNT(*) FROM factory_year_counts WHERE status='CLOSED' AND ? BETWEEN period_from AND period_to",
                Integer.class,day)==0,"Ngày ghi phí thuộc kỳ đã chốt");
        audit.record(CurrentAdmin.get().id(),"CUSTOMER_SERVICE_CHARGE","customers",String.valueOf(id),code);
    }

    private BigDecimal serviceTotal(long id, LocalDate from, LocalDate to) {
        String start = SqlDialect.bindDate(from), end = SqlDialect.bindDate(to);
        return jdbc.queryForObject("""
                SELECT COALESCE(decimal_sum(amount),'0') FROM customer_service_charges
                WHERE customer_id=? AND (? IS NULL OR service_date>=?) AND (? IS NULL OR service_date<=?)
                """,BigDecimal.class,id,start,start,end,end);
    }

    public record OffsetInput(java.util.UUID requestId, long purchaseId, long supplierId, LocalDate date,
                              LocalDate from, LocalDate to, long amount) {}
    public record OffsetRow(String code, long purchaseId, String date, String from, String to, long amount, String voidReason) {}

    @Transactional(readOnly=true)
    public List<OffsetRow> offsets(long id) {
        requireCustomer(id,true);
        return jdbc.query("""
            SELECT * FROM customer_supplier_offsets WHERE customer_id=? ORDER BY effective_date DESC, request_id
            """,(rs,n)->new OffsetRow(rs.getString("request_id"),rs.getLong("purchase_id"),rs.getString("effective_date"),
                rs.getString("settlement_from"),rs.getString("settlement_to"),rs.getLong("amount"),rs.getString("void_reason")),id);
    }

    @Transactional
    public void offset(long id, OffsetInput input) {
        var customer = requireCustomer(id,false);
        checkPaper("MANUFACTURING".equals(customer.shopCode()) && customer.shopId()==shops.currentId()
            && input.requestId()!=null && input.amount()>0 && input.from()!=null && input.to()!=null
            && input.date()!=null && !input.from().isAfter(input.to()) && !input.to().isAfter(input.date())
            && !input.date().isAfter(LocalDate.now()),"Thông tin bù trừ chưa hợp lệ");
        String code=input.requestId().toString(), day=input.date().toString();
        int inserted=jdbc.update("""
            INSERT INTO customer_supplier_offsets(request_id,customer_id,purchase_id,effective_date,settlement_from,settlement_to,amount)
            SELECT ?,?,?,?,?,?,? FROM stock_documents d WHERE d.id=? AND d.shop_id=? AND d.supplier_id=?
              AND d.document_type='PURCHASE' AND d.status='CONFIRMED' AND d.is_internal=0 AND d.trashed_at IS NULL
              AND d.reversal_of_document_id IS NULL AND date(d.document_date)<=?
              AND NOT EXISTS(SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id=d.id)
            ON CONFLICT(request_id) DO NOTHING
            """,code,id,input.purchaseId(),day,input.from().toString(),input.to().toString(),input.amount(),
                input.purchaseId(),customer.shopId(),input.supplierId(),day);
        if(inserted==0) {
            checkPaper(offsets(id).contains(new OffsetRow(code,input.purchaseId(),day,input.from().toString(),input.to().toString(),input.amount(),null)),
                "Phiếu nhập hoặc yêu cầu bù trừ không hợp lệ");
            return;
        }
        requireOffsetDateOpen(day,customer.shopId());
        jdbc.update("INSERT INTO customer_supplier_offset_links(customer_id,supplier_id) VALUES(?,?) ON CONFLICT DO NOTHING",id,input.supplierId());
        checkPaper(jdbc.queryForObject("SELECT COUNT(*) FROM customer_supplier_offset_links WHERE customer_id=? AND supplier_id=?",
            Integer.class,id,input.supplierId())==1,"Khách hoặc nhà cung cấp đã liên kết với hồ sơ khác");
        checkPaper(jdbc.queryForObject("""
            SELECT COUNT(*) FROM customer_supplier_offsets WHERE customer_id=? AND request_id<>? AND void_reason IS NULL
            AND settlement_from<=? AND settlement_to>=? AND (settlement_from<>? OR settlement_to<>?)
            """,Integer.class,id,code,input.to().toString(),input.from().toString(),input.from().toString(),input.to().toString())==0,
            "Khoảng ngày trùng một phần với đợt đã bù trừ");
        var payable=jdbc.queryForObject("""
            SELECT decimal_subtract(d.total_amount,COALESCE((SELECT decimal_sum(amount) FROM (
                SELECT amount FROM financial_transactions WHERE reference_type='STOCK_DOCUMENT' AND reference_id=d.id
                  AND category='PURCHASE_PAYMENT' AND status='CONFIRMED'
                UNION ALL SELECT amount FROM customer_supplier_offsets WHERE purchase_id=d.id AND void_reason IS NULL
            )),'0')) FROM stock_documents d WHERE d.id=?
            """,BigDecimal.class,input.purchaseId());
        checkPaper(payable.signum()>=0,"Số bù trừ vượt số tiền còn phải trả trên phiếu nhập");
        checkPaper(settlementBalance(id,input.from(),input.to(),null).signum()>=0
            && workshopPeriodTotals(id,null,input.date()).outstanding().signum()>=0,"Số bù trừ vượt công nợ khách");
        audit.record(CurrentAdmin.get().id(),"CUSTOMER_OFFSET","customers",String.valueOf(id),code);
    }

    @Transactional
    public void voidOffset(long id,String code,String reason) {
        var customer=requireCustomer(id,false);
        checkPaper(customer.shopId()==shops.currentId() && reason!=null && !reason.isBlank() && reason.length()<=200,
            "Nhập lý do hủy bù trừ");
        var entry=offsets(id).stream().filter(row->row.code().equals(code) && row.voidReason()==null).findFirst();
        checkPaper(entry.isPresent(),"Không tìm thấy khoản bù trừ đang hiệu lực");
        requireOffsetDateOpen(entry.orElseThrow().date(),customer.shopId());
        checkPaper(jdbc.update("UPDATE customer_supplier_offsets SET void_reason=? WHERE request_id=? AND customer_id=? AND void_reason IS NULL",
            reason.trim(),code,id)==1,"Khoản bù trừ đã được hủy");
        audit.record(CurrentAdmin.get().id(),"VOID_CUSTOMER_OFFSET","customers",String.valueOf(id),code+" · "+reason.trim());
    }

    private void requireOffsetDateOpen(String day,long shopId) {
        requireDiscountMonthOpen(day,shopId);
        checkPaper(jdbc.queryForObject("SELECT COUNT(*) FROM factory_year_counts WHERE status='CLOSED' AND ? BETWEEN period_from AND period_to",
            Integer.class,day)==0,"Ngày bù trừ thuộc kỳ đã chốt");
    }

    private String saveReceipt(long id, ReceiptInput input, String editingCode) {
		var customer = requireCustomer(id, false);
		if (customer.shopId() != shops.currentId() || !"MANUFACTURING".equals(customer.shopCode())
				|| input.requestId() == null || input.date() == null || input.date().isAfter(LocalDate.now())
				|| input.amount() == null || input.amount().signum() <= 0 || input.amount().stripTrailingZeros().scale() > 0
				|| !("CASH".equals(input.method()) || "TRANSFER".equals(input.method()))
				|| blank(input.payer()) == null || input.payer().length() > 150
                || blank(input.receiver()) == null || input.receiver().length() > 150
                || (input.note() != null && input.note().length() > 200)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Thông tin phiếu thu chưa hợp lệ", null);
		}
		long discount = input.discount()==null ? 0 : input.discount();
        String start = SqlDialect.bindDate(input.settlementFrom()), end = SqlDialect.bindDate(input.settlementTo());
        checkPaper(discount>=0 && (discount==0 ? start==null && end==null :
            start!=null && end!=null && !input.settlementFrom().isAfter(input.settlementTo()) && !input.settlementTo().isAfter(input.date())),
            "Kiểm tra số tiền giảm và ngày đối chiếu");
        String day = SqlDialect.bindDate(input.date());
		if (jdbc.queryForObject("SELECT COUNT(*) FROM factory_year_counts WHERE status='CLOSED' AND period_from <= ? AND period_to >= ?", Integer.class, day, day) > 0)
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Ngày thu thuộc kỳ đã chốt", null);
		String code = "PT-KH-" + input.requestId();
		String description = customer.name() + " · " + ("CASH".equals(input.method()) ? "Tiền mặt" : "Chuyển khoản")
				+ (blank(input.note()) == null ? "" : " · " + input.note().trim());
		String date = SqlDialect.bindDateTime(input.date().atStartOfDay());
		if (discount>0 || editingCode!=null && Boolean.TRUE.equals(jdbc.queryForObject(
            "SELECT EXISTS(SELECT 1 FROM financial_transactions WHERE transaction_code=? AND discount_vnd>0)",Boolean.class,editingCode))) {
            requireDiscountMonthOpen(day,customer.shopId());
            if (editingCode!=null) jdbc.query("SELECT date(transaction_date) FROM financial_transactions WHERE transaction_code=?",
                (org.springframework.jdbc.core.RowCallbackHandler) rs -> requireDiscountMonthOpen(rs.getString(1),customer.shopId()),editingCode);
        }
        if (editingCode != null) {
            var prior = jdbc.query("""
                SELECT amount,discount_vnd FROM financial_transactions
                WHERE transaction_code=? AND shop_id=? AND reference_id=? AND reference_type='CUSTOMER_RECEIPT'
                """,(rs,n)->new BigDecimal[]{rs.getBigDecimal(1),rs.getBigDecimal(2)},editingCode,customer.shopId(),id);
            checkPaper(!prior.isEmpty(), "Không tìm thấy phiếu thu");
            checkPaper(prior.get(0)[1].signum()==0 || input.discount()!=null,
                "Hãy tải lại giao diện để sửa phiếu có giảm nợ");
            int updated = jdbc.update("""
                    UPDATE financial_transactions SET transaction_date=?, amount=?, description=?, receipt_method=?, receipt_payer=?, receipt_receiver=?, discount_vnd=?, settlement_from=?, settlement_to=?
                    WHERE transaction_code=? AND shop_id=? AND reference_id=? AND reference_type='CUSTOMER_RECEIPT' AND status='CONFIRMED'
                    AND NOT EXISTS (SELECT 1 FROM factory_year_counts WHERE status='CLOSED'
                      AND date(financial_transactions.transaction_date) BETWEEN period_from AND period_to)
                    """, date,input.amount(),description,input.method(),input.payer().trim(),input.receiver().trim(),discount,start,end,editingCode,customer.shopId(),id);
            if (updated != 1) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Phiếu không thể sửa hoặc kỳ đã chốt", null);
            validateDiscount(id,input,editingCode,discount);
            audit.record(CurrentAdmin.get().id(), "UPDATE_CUSTOMER_RECEIPT", "customers", String.valueOf(id), editingCode + " · thực thu " + prior.get(0)[0] + " → " + input.amount() + " · giảm " + prior.get(0)[1] + " → " + discount);
            return editingCode;
        }
        int inserted = jdbc.update("""
				INSERT INTO financial_transactions (shop_id, transaction_code, transaction_date, transaction_type,
				  category, amount, reference_type, reference_id, description, idempotency_key, receipt_method, receipt_payer, receipt_receiver, discount_vnd, settlement_from, settlement_to)
				VALUES (?, ?, ?, 'INCOME', 'SALE_RECEIPT', ?, 'CUSTOMER_RECEIPT', ?, ?, ?, ?, ?, ?, ?, ?, ?)
				ON CONFLICT(idempotency_key) DO NOTHING
				""", customer.shopId(), code, date, input.amount(), id, description, code, input.method(), input.payer().trim(), input.receiver().trim(),discount,start,end);
		if (inserted > 0) {
            validateDiscount(id,input,code,discount);
			audit.record(CurrentAdmin.get().id(), "CUSTOMER_RECEIPT", "customers", String.valueOf(id), code);
		} else if (jdbc.queryForObject("""
				SELECT COUNT(*) FROM financial_transactions WHERE idempotency_key=? AND shop_id=? AND reference_id=?
				  AND transaction_date=? AND decimal_compare(amount,?)=0 AND description=? AND receipt_method=? AND receipt_payer=? AND receipt_receiver=? AND discount_vnd=? AND settlement_from IS ? AND settlement_to IS ?
				""", Integer.class, code, customer.shopId(), id, date, input.amount(), description, input.method(), input.payer().trim(), input.receiver().trim(),discount,start,end) != 1) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Yêu cầu trước đã ghi với thông tin khác", null);
		}
		return code;
	}

    private void requireDiscountMonthOpen(String day,long shopId) {
        checkPaper(!Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM shop_month_periods m WHERE m.shop_id=? AND m.closed_at IS NOT NULL
              AND m.month_start=date(?,'start of month') AND m.period_year=COALESCE((
                SELECT year_number FROM year_period_starts WHERE shop_id=m.shop_id AND period_from<=?
                ORDER BY period_from DESC LIMIT 1),m.period_year))
            """,Boolean.class,shopId,day,day)), "Ngày ghi giảm thuộc tháng đã khóa");
    }

    private void validateDiscount(long id, ReceiptInput input, String code, long discount) {
        if (discount == 0) return;
        checkPaper(settlementBalance(id,input.settlementFrom(),input.settlementTo(),code)
            .compareTo(input.amount().add(BigDecimal.valueOf(discount)))>=0,
            "Tiền giảm vượt phần còn nợ của đợt sau khi trừ tiền khách trả");
        checkPaper(workshopPeriodTotals(id,null,input.date()).outstanding().signum()>=0,
            "Tiền giảm vượt tổng công nợ của khách");
    }

	private record CustomerRow(
			long id, long shopId, String name, String phone, String note, boolean active,
			String shopCode, String shopName
	) {
	}

	private record DebtTotals(BigDecimal totalSales, BigDecimal outstanding, int openCount,
			BigDecimal receivedAmount, BigDecimal deliveredKg, int internalCount) {
	}

	private record DocLink(long id, long shopId, String type, String counterpartyName) {
	}
}
