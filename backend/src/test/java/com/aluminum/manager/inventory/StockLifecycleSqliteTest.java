package com.aluminum.manager.inventory;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.aluminum.manager.attendance.AttendanceDtos;
import com.aluminum.manager.attendance.AttendanceService;
import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.catalog.CatalogDtos;
import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.catalog.PurchasePriceService;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.dashboard.DashboardService;
import com.aluminum.manager.dashboard.InventoryCarryoverService;
import com.aluminum.manager.dashboard.MonthlyBookController;
import com.aluminum.manager.dashboard.MonthlyInventoryValuation;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.finance.FinanceDtos;
import com.aluminum.manager.finance.FinanceService;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.system.AuditService;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.mockito.Mockito;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import tools.jackson.databind.ObjectMapper;

/** Migrated from StockLifecycleMysqlIT: comprehensive stock, finance, period, payroll, and concurrency lifecycle on SQLite. */
class StockLifecycleSqliteTest {
	@TempDir Path directory;
	private JdbcTemplate jdbc;
	private TransactionTemplate transactions;
	private StockDocumentService service;
	private long product;
	private long category;
	private long unit;
	private long customer;
	private ShopAccess shops;
	private YearEndBalanceService periods;
	private Clock clock;
	private final LocalDateTime day = LocalDateTime.of(2025, 2, 18, 10, 0);

	@BeforeEach
	void createIsolatedDatabase() throws Exception {
		var source = SqliteDatabase.at(directory.resolve("stock-" + UUID.randomUUID() + ".sqlite"));
		Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
		jdbc = new JdbcTemplate(source);
		jdbc.setExceptionTranslator(SqliteDatabase.exceptionTranslator(source));
		transactions = new TransactionTemplate(new DataSourceTransactionManager(source));
		ShopContext.set(ShopContext.DISTRIBUTION);
		shops = new ShopAccess(jdbc);
		clock = Clock.fixed(Instant.parse("2025-02-20T10:00:00Z"), ZoneOffset.UTC);
		periods = new YearEndBalanceService(jdbc, shops);
		service = new StockDocumentService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class),
				new PurchasePriceService(jdbc, clock), clock, shops, periods);
		long shopId = shops.currentId();
		jdbc.update("INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, 2025, '2025-02-18', 'Test')", shopId);
		jdbc.update("INSERT INTO shop_month_periods (shop_id, month_start, period_year, opened_at) VALUES (?, '2025-02-01', 2025, " + SqlDialect.nowExpr() + ")", shopId);
		jdbc.update("INSERT INTO product_categories (shop_id, name) VALUES (?, 'Test aluminium')", shopId);
		category = jdbc.queryForObject("SELECT id FROM product_categories WHERE shop_id = ? AND name = 'Test aluminium'", Long.class, shopId);
		jdbc.update("INSERT INTO products (shop_id, product_code, name, category_id, base_unit_name) VALUES (?, 'TEST-AL', 'Test aluminium', ?, 'kg')", shopId, category);
		product = jdbc.queryForObject("SELECT id FROM products WHERE shop_id = ? AND product_code = 'TEST-AL'", Long.class, shopId);
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM product_units WHERE product_id = ? AND unit_name = 'kg'", Integer.class, product));
		jdbc.update("INSERT INTO product_units (product_id, unit_name, factor_to_base) VALUES (?, 'tấn', '1000.00000000')", product);
		unit = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'tấn'", Long.class, product);
		jdbc.update("INSERT INTO customers (shop_id, name) VALUES (?, 'Test customer')", shopId);
		customer = jdbc.queryForObject("SELECT id FROM customers WHERE shop_id = ? AND name = 'Test customer'", Long.class, shopId);
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				new AuthenticatedAdmin(1L, "test", false, UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION), null, List.of()));
	}

	@Test
	void customerReceiptIsCountedOnceAndAllowsAdvance() {
		useFixtureShop(ShopContext.MANUFACTURING);
		jdbc.update("INSERT INTO customers(shop_id,name) VALUES (?, 'Receipt test')", shops.currentId());
		long id = jdbc.queryForObject("SELECT id FROM customers WHERE name='Receipt test'", Long.class);
		var accounts = new com.aluminum.manager.customer.CustomerService(jdbc, mock(AuditService.class), shops);
		var input = new com.aluminum.manager.customer.CustomerService.ReceiptInput(UUID.randomUUID(),
				day.toLocalDate(), new BigDecimal("50000000"), "TRANSFER", null, "Minh", "Hải");
		assertEquals(accounts.receive(id, input), accounts.receive(id, input));
		assertEquals(1, accounts.receipts(id).size());
        assertEquals("Minh", accounts.receipts(id).get(0).payer());
        assertEquals("Hải", accounts.receipts(id).get(0).receiver());
        assertEquals("TRANSFER", accounts.receipts(id).get(0).method());
		assertEquals(0, input.amount().compareTo(accounts.get(id).receivedAmount()));
		assertEquals(0, input.amount().negate().compareTo(accounts.get(id).outstandingDebt()));
        var change = new com.aluminum.manager.customer.CustomerService.ReceiptInput(UUID.randomUUID(), day.toLocalDate(),
                new BigDecimal("60000000"), "CASH", "Sửa", "Minh", "Thuấn");
        accounts.updateReceipt(id, accounts.receipts(id).get(0).code(), change);
        assertEquals(1, accounts.receipts(id).size());
        assertEquals(0, change.amount().compareTo(accounts.get(id).receivedAmount()));
        var sale = confirm("SALE", "0.5", "96000000");
        var statement = accounts.debtStatement(customer, day.toLocalDate(), day.toLocalDate());
        assertEquals(1, statement.items().size());
        assertEquals(sale.id().longValue(), statement.items().get(0).documentId());
        assertEquals(0, sale.totalAmount().compareTo(statement.closing()));
        var annualBook = new com.aluminum.manager.finance.AnnualBookService(jdbc, shops, periods, accounts)
                .book(2025, ShopContext.MANUFACTURING);
        assertEquals("Thuấn", annualBook.receipts().stream()
                .filter(receipt -> receipt.amount().compareTo(change.amount()) == 0)
                .findFirst().orElseThrow().receiptReceiver());
        var receiptOnlyCustomer = annualBook.customers().stream().filter(row -> row.id() == id).findFirst().orElseThrow();
        assertEquals(0, change.amount().compareTo(receiptOnlyCustomer.receipts()));
        assertEquals(0, change.amount().compareTo(receiptOnlyCustomer.receivedNow()));
        assertEquals(0, change.amount().negate().compareTo(receiptOnlyCustomer.currentDebt()));
	}

	@AfterEach
	void clearContext() {
		ShopContext.clear();
		SecurityContextHolder.clearContext();
	}

	private <T> T transaction(Supplier<T> action) {
		return transactions.execute(status -> action.get());
	}

	private BigDecimal decimalQuery(String sql, Object... args) {
		String raw = jdbc.queryForObject(sql, String.class, args);
		return raw == null ? BigDecimal.ZERO : new BigDecimal(raw);
	}

	private StockDtos.DocumentRequest request(String type, String tons, String price) {
		return new StockDtos.DocumentRequest(type, day, "Test customer", customer, "Hải", "Thuấn",
				"Integration test", BigDecimal.ZERO, "CASH", null, UUID.randomUUID().toString(),
				List.of(new StockDtos.ItemRequest(product, category, unit, new BigDecimal(tons),
						new BigDecimal(price), BigDecimal.ZERO, "kg", null, null, null, null)), false);
	}

	private StockDtos.DocumentDto confirm(String type, String tons, String price) {
		return transaction(() -> service.confirm(service.createDraft(request(type, tons, price)).id()));
	}

	@Test
	void distributionMonthlyPurchasesKeepEachBlockAndRollbackIfOneDayFails() {
		var firstBlock = new StockDtos.ItemRequest(product, category, unit, new BigDecimal("0.125"),
				new BigDecimal("70000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "KG", null);
		var secondBlock = new StockDtos.ItemRequest(product, category, unit, new BigDecimal("0.075"),
				new BigDecimal("70000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "KG", null);
		var first = new StockDtos.DocumentRequest("PURCHASE", day, "Test supplier", null, "Supplier", "Hải",
				null, BigDecimal.ZERO, null, null, "first-day", List.of(firstBlock, secondBlock), false);
		var invalid = new StockDtos.DocumentRequest("PURCHASE", day.plusDays(1), "Test supplier", null, "Supplier", null,
				null, BigDecimal.ZERO, null, null, "next-day", List.of(firstBlock), false);
		assertThrows(BusinessException.class, () -> transaction(() -> service.createMonthlyPurchases(List.of(first, invalid))));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class));

		var next = new StockDtos.DocumentRequest("PURCHASE", day.plusDays(1), "Test supplier", null, "Supplier", "Hải",
				null, BigDecimal.ZERO, null, null, "next-day", List.of(firstBlock), false);
		var saved = transaction(() -> service.createMonthlyPurchases(List.of(first, next)));
		assertEquals(List.of(day, day.plusDays(1)), saved.stream().map(StockDtos.DocumentDto::documentDate).toList());
		assertEquals(List.of("DRAFT", "DRAFT"), saved.stream().map(StockDtos.DocumentDto::status).toList());
		assertEquals(2, saved.get(0).items().size());
		assertEquals(0, new BigDecimal("14000000").compareTo(saved.get(0).totalAmount()));
		var retry = transaction(() -> service.createMonthlyPurchases(List.of(first, next)));
		assertEquals(saved.stream().map(StockDtos.DocumentDto::id).toList(),
				retry.stream().map(StockDtos.DocumentDto::id).toList());
	}

	@Test
	void distributionPurchaseBatchConfirmsStockAndFreightAtomically() {
		var base = request("PURCHASE", "1", "75000000");
		var withFreight = new StockDtos.DocumentRequest("PURCHASE", day, base.counterpartyName(), null,
				base.issuedBy(), base.receivedBy(), null, BigDecimal.ZERO, null, null,
				base.idempotencyKey(), base.items(), false, false, new BigDecimal("250000"));
		var first = transaction(() -> service.createDraft(withFreight));
		var second = transaction(() -> service.createDraft(request("PURCHASE", "2", "75000000")));

		assertThrows(BusinessException.class, () -> transaction(() -> service.confirmPurchases(List.of(first.id(), Long.MAX_VALUE))));
		assertEquals("DRAFT", service.get(first.id()).status());
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements", Integer.class));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions", Integer.class));

		assertEquals(2, transaction(() -> service.confirmPurchases(List.of(second.id(), first.id(), first.id()))));
		assertEquals("CONFIRMED", service.get(first.id()).status());
		assertEquals("CONFIRMED", service.get(second.id()).status());
		assertEquals(0, new BigDecimal("3000").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
		assertThrows(BusinessException.class, () -> transaction(() -> service.confirmPurchases(List.of(first.id(), second.id()))));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements", Integer.class));
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE reference_id = ? AND category = 'OPERATING_EXPENSE'", Integer.class, first.id()));
	}

	@Test
	void workshopPurchaseBatchConfirmsAllDraftsOrRollsBack() {
		useFixtureShop(ShopContext.MANUFACTURING);
		var first = transaction(() -> service.createDraft(request("PURCHASE", "1", "75000000")));
		var second = transaction(() -> service.createDraft(request("PURCHASE", "2", "75000000")));
		assertTrue(first.paperSource());
		assertTrue(second.paperSource());

		assertThrows(BusinessException.class,
				() -> transaction(() -> service.confirmPurchases(List.of(first.id(), Long.MAX_VALUE))));
		assertEquals("DRAFT", service.get(first.id()).status());
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements", Integer.class));

		assertEquals(2, transaction(() -> service.confirmPurchases(List.of(first.id(), second.id()))));
		assertEquals("CONFIRMED", service.get(first.id()).status());
		assertEquals("CONFIRMED", service.get(second.id()).status());
		assertEquals(0, new BigDecimal("3000").compareTo(decimalQuery(
				"SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
	}

	@Test
	void distributionSalesListIncludesAllRowsOfSelectedPeriodAcrossMonths() {
		assertCompleteSalesListAcrossMonths();
	}

	@Test
	void workshopSalesListIncludesAllRowsOfSelectedPeriodAcrossMonths() {
		useFixtureShop(ShopContext.MANUFACTURING);
		assertCompleteSalesListAcrossMonths();
	}

	private void assertCompleteSalesListAcrossMonths() {
		jdbc.update("""
				WITH RECURSIVE numbers(n) AS (SELECT 1 UNION ALL SELECT n + 1 FROM numbers WHERE n < 502)
				INSERT INTO stock_documents(shop_id, document_code, document_type, document_date)
				SELECT ?, 'TEST-LIST-' || n, 'SALE', CASE n WHEN 501 THEN '2025-03-04 10:00:00.000'
					WHEN 502 THEN '2025-02-10 10:00:00.000' ELSE '2025-02-18 10:00:00.000' END FROM numbers
				""", shops.currentId());
		var request = new MockHttpServletRequest();
		request.setParameter("workingYear", "2025");
		request.setParameter("workingMonth", "2025-04");
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
		try {
			var from = LocalDate.of(2025, 2, 1);
			var to = LocalDate.of(2025, 3, 31);
			assertEquals(500, service.list("SALE", "all", from, to, null).size());
			var all = service.list("SALE", "all", from, to, null, null, true);
			assertEquals(501, all.size());
			assertEquals("TEST-LIST-501", all.get(0).documentCode());
			assertEquals(500, service.list("SALE", "all", from, LocalDate.of(2025, 2, 28), null, null, true).size());
			assertTrue(service.list("SALE", "all", from, to, "TEST-LIST-502", null, true).isEmpty());
		} finally {
			RequestContextHolder.resetRequestAttributes();
		}
	}

	@Test
	void distributionMonthlySaleUsesNetWeightAndKeepsExactEnteredTotal() {
		confirm("PURCHASE", "10", "75000000");
		long kg = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'kg'", Long.class, product);
		var line = new StockDtos.ItemRequest(product, category, kg, new BigDecimal("6597"), new BigDecimal("481158000"),
				BigDecimal.ZERO, "kg", null, null, null, null, null, "LINE", "Giao cho khách");
		var request = new StockDtos.DocumentRequest("SALE", day, null, customer, "Hải", "Khách",
				null, new BigDecimal("8000"), null, null, UUID.randomUUID().toString(), List.of(line), false);
		var saved = transaction(() -> service.createMonthlySales(List.of(request))).get(0);
		assertEquals("CONFIRMED", saved.status());
		assertEquals(0, new BigDecimal("6597").compareTo(saved.items().get(0).quantityBase()));
		assertEquals(0, new BigDecimal("481150000").compareTo(saved.totalAmount()));
		assertEquals("Giao cho khách", saved.items().get(0).lineNote());
	}

	@Test
	void distributionYearReportSeparatesCountLossFromSalesCost() {
		confirm("PURCHASE", "0.1", "70000000");
		confirm("SALE", "0.06", "90000000");
		var count = new StockDtos.InventoryCountItemRequest(product, category, new BigDecimal("38"), BigDecimal.ZERO);
		transaction(() -> service.applyPhysicalCount(List.of(count), day.plusDays(1)));
		var dashboard = new DashboardService(jdbc, clock, shops, periods);
		var report = dashboard.distributionYearReport(2025);
		assertEquals(0, new BigDecimal("140000").compareTo(report.shrinkageValue()));
		assertEquals(0, new BigDecimal("4200000").compareTo(report.materialCost().subtract(report.shrinkageValue())));
		assertEquals(0, new BigDecimal("1060000").compareTo(report.profit()));
	}

	@Test
	void supplierDiscountReducesDebtWithoutIncreasingCashOutflow() {
		var suppliers = new SupplierController(jdbc, shops, mock(AuditService.class), service);
		var purchase = confirm("PURCHASE", "1", "33008000");
		var supplier = transaction(() -> suppliers.save(new SupplierController.SaveRequest("Test supplier", null, null, purchase.id())).data());
		var input = new SupplierController.SupplierPaymentRequest(UUID.randomUUID(), day.toLocalDate(),
				new BigDecimal("33000000"), "TRANSFER", "Hải", "Test supplier", null,
				List.of(new SupplierController.PaymentTarget(purchase.id(), new BigDecimal("33008000"))), new BigDecimal("8000"));
		var recorded = transaction(() -> service.paySupplier(supplier.id(), input));
		assertEquals(recorded, transaction(() -> service.paySupplier(supplier.id(), input)));
		assertEquals(0, new BigDecimal("8000").compareTo(recorded.discountAmount()));
		assertEquals(0, new BigDecimal("33000000").compareTo(decimalQuery("SELECT decimal_sum(amount) FROM financial_transactions WHERE category = 'PURCHASE_PAYMENT'")));
		assertEquals(0, suppliers.detail(supplier.id()).data().purchases().get(0).debt().signum());
		assertEquals("PAID", service.get(purchase.id()).paymentStatus());
		assertEquals(0, new BigDecimal("8000").compareTo(service.get(purchase.id()).payments().get(0).supplierDiscountAmount()));
	}

	@Test
	void supplierHistoryIncludesPaymentsPreviouslyRecordedOnIndividualPurchases() {
		var suppliers = new SupplierController(jdbc, shops, mock(AuditService.class), service);
		var purchase = confirm("PURCHASE", "1", "75000000");
		var supplier = transaction(() -> suppliers.save(new SupplierController.SaveRequest("Test supplier", null, null, purchase.id())).data());
		transaction(() -> service.addPayment(purchase.id(), new StockDtos.PaymentRequest(
				new BigDecimal("40000000"), "TRANSFER", day, null, "old-payment-1", null, null)));
		transaction(() -> service.addPayment(purchase.id(), new StockDtos.PaymentRequest(
				new BigDecimal("20000000"), "TRANSFER", day, null, "old-payment-2", null, null)));
		var history = suppliers.detail(supplier.id()).data().payments();
		assertEquals(2, history.size());
		assertTrue(history.stream().allMatch(payment -> payment.allocations().size() == 1
				&& payment.allocations().get(0).documentId() == purchase.id()));
		assertEquals(0, new BigDecimal("60000000").compareTo(history.stream()
				.map(StockDocumentService.SupplierPayment::amount).reduce(BigDecimal.ZERO, BigDecimal::add)));
		var correction = new SupplierController.SupplierPaymentDate(day.toLocalDate(), day.toLocalDate().plusDays(1));
		transaction(() -> suppliers.updatePaymentDate(supplier.id(), history.get(0).id(), correction));
		var updated = suppliers.detail(supplier.id()).data().payments();
		assertEquals(correction.date(), updated.get(0).paymentDate().toLocalDate());
		assertEquals(history.get(1), updated.get(1));
	}

	@Test
	void distributionSupplierPaymentAllocatesOldestFirstAndKeepsOneHistoryEntry() {
		jdbc.update("INSERT INTO suppliers(shop_id, name, name_key) VALUES (?, 'Test supplier', 'test supplier')", shops.currentId());
		long supplier = jdbc.queryForObject("SELECT id FROM suppliers WHERE shop_id = ? AND name = 'Test supplier'", Long.class, shops.currentId());
		var base = request("PURCHASE", "1", "70288000");
		var first = new StockDtos.DocumentRequest("PURCHASE", day, "Test supplier", null, base.issuedBy(),
				base.receivedBy(), null, BigDecimal.ZERO, null, null, UUID.randomUUID().toString(), base.items(), false);
		var next = new StockDtos.DocumentRequest("PURCHASE", day.plusDays(4), "Test supplier", null, base.issuedBy(),
				base.receivedBy(), null, BigDecimal.ZERO, null, null, UUID.randomUUID().toString(),
				request("PURCHASE", "1", "612720000").items(), false);
		var firstId = transaction(() -> service.confirm(service.createDraft(first).id())).id();
		var nextId = transaction(() -> service.confirm(service.createDraft(next).id())).id();
		var targets = List.of(new SupplierController.PaymentTarget(nextId, new BigDecimal("612720000")),
				new SupplierController.PaymentTarget(firstId, new BigDecimal("70288000")));
		var input = new SupplierController.SupplierPaymentRequest(UUID.randomUUID(), day.toLocalDate().plusDays(5),
				new BigDecimal("350000000"), "TRANSFER", null, null, "Bank reference", targets);
		var testClock = Clock.fixed(Instant.parse("2025-03-10T10:00:00Z"), ZoneOffset.UTC);
		var payments = new StockDocumentService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class),
				new PurchasePriceService(jdbc, testClock), testClock, shops, periods);

		var saved = transaction(() -> payments.paySupplier(supplier, input));
		assertEquals(2, saved.allocations().size());
		assertEquals(0, new BigDecimal("70288000").compareTo(service.get(firstId).paidAmount()));
		assertEquals(0, new BigDecimal("279712000").compareTo(service.get(nextId).paidAmount()));
		assertEquals(0, input.amount().compareTo(service.get(nextId).payments().get(0).supplierPaymentTotal()));
		assertEquals(saved, transaction(() -> payments.paySupplier(supplier, input)));
		assertEquals(List.of(saved), payments.supplierPayments(supplier));
		var withParticipants = transaction(() -> payments.updateSupplierPaymentParticipants(supplier, input.paymentId(),
				new SupplierController.PaymentParticipants("Hải", "Test supplier")));
		assertEquals("Chuyển khoản. Người trả: Hải. Người thu: Test supplier", withParticipants.paymentMethod());
		assertEquals(saved.allocations(), withParticipants.allocations());
		assertEquals(saved.note(), withParticipants.note());
		assertEquals(withParticipants, transaction(() -> payments.paySupplier(supplier, input)));
		assertEquals(0, new BigDecimal("350000000").compareTo(decimalQuery(
				"SELECT decimal_sum(amount) FROM financial_transactions WHERE category = 'PURCHASE_PAYMENT'")));

		var stale = new SupplierController.SupplierPaymentRequest(UUID.randomUUID(), input.paymentDate(),
				new BigDecimal("300000000"), "TRANSFER", "Hải", "Test supplier", null, targets);
		assertThrows(BusinessException.class, () -> transaction(() -> payments.paySupplier(supplier, stale)));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE category = 'PURCHASE_PAYMENT'", Integer.class));

		var tooEarly = new SupplierController.SupplierPaymentDate(input.paymentDate(), day.toLocalDate().plusDays(3));
		assertThrows(BusinessException.class, () -> transactions.executeWithoutResult(status -> payments.editSupplierPaymentDate(supplier, saved.id(), tooEarly)));
		assertEquals(List.of(withParticipants), payments.supplierPayments(supplier));
		var correction = new SupplierController.SupplierPaymentDate(input.paymentDate(), LocalDate.of(2025, 3, 1));
		assertThrows(BusinessException.class, () -> transactions.executeWithoutResult(status -> payments.editSupplierPaymentDate(supplier + 1, saved.id(), correction)));
		assertThrows(BusinessException.class, () -> transactions.executeWithoutResult(status -> payments.editSupplierPaymentDate(supplier, saved.id(), correction)));
		transaction(() -> periods.closeMonth(2025, YearMonth.of(2025, 2)));
		transaction(() -> periods.openMonth(2025, YearMonth.of(2025, 3)));
		transactions.executeWithoutResult(status -> payments.editSupplierPaymentDate(supplier, saved.id(), correction));
		transactions.executeWithoutResult(status -> payments.editSupplierPaymentDate(supplier, saved.id(), correction));
		var corrected = payments.supplierPayments(supplier).get(0);
		assertEquals(correction.date(), corrected.paymentDate().toLocalDate());
		assertEquals(withParticipants.allocations(), corrected.allocations());
		assertEquals(withParticipants.amount(), corrected.amount());
		assertEquals(withParticipants.paymentMethod(), corrected.paymentMethod());
		assertEquals(withParticipants.note(), corrected.note());
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE category = 'PURCHASE_PAYMENT' AND date(transaction_date) = ?",
				Integer.class, correction.date().toString()));
		jdbc.update("INSERT INTO monthly_books(shop_id, month_start, period_year, snapshot_json) VALUES (?, '2025-03-01', 2025, '{}')", shops.currentId());
		var locked = new SupplierController.SupplierPaymentDate(correction.date(), correction.date().plusDays(1));
		assertThrows(BusinessException.class, () -> transactions.executeWithoutResult(status -> payments.editSupplierPaymentDate(supplier, saved.id(), locked)));
		assertEquals(List.of(corrected), payments.supplierPayments(supplier));
	}

	@Test
	void saleDraftKeepsDeliveryNotesAndAppliesInvoiceDiscount() {
		var item = new StockDtos.ItemRequest(product, category, unit, new BigDecimal("0.037"),
				new BigDecimal("92000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "KG", "B nhận dòng này");
		var input = new StockDtos.DocumentRequest("SALE", day, "Test customer", customer, "Hải", "B",
				null, new BigDecimal("4000"), null, "B nhận thay khách", UUID.randomUUID().toString(), List.of(item), false);
		var draft = transaction(() -> service.createDraft(input));
		assertEquals(0, new BigDecimal("3404000").compareTo(draft.subtotal()));
		assertEquals(0, new BigDecimal("3400000").compareTo(draft.totalAmount()));
		assertEquals("B", draft.receivedBy());
		assertEquals("B nhận thay khách", draft.notes());
		assertEquals("B nhận dòng này", draft.items().get(0).lineNote());
	}

	@Test
	void collectsSelectedCustomerInvoicesAtomicallyAndDoesNotChargeAgainOnRetry() {
		confirm("PURCHASE", "10", "75000000");
		var first = confirm("SALE", "1", "76000000");
		var second = confirm("SALE", "1", "77000000");
		var other = confirm("SALE", "1", "78000000");
		transaction(() -> periods.closeMonth(2025, YearMonth.of(2025, 2)));
		transaction(() -> periods.openMonth(2025, YearMonth.of(2025, 3)));
		LocalDateTime receiptDate = LocalDateTime.of(2025, 3, 6, 10, 0);
		var key = UUID.randomUUID();
		var line1 = new StockDtos.BatchCollectionLine(first.id(), first.totalAmount());
		var stale = new StockDtos.BatchCollectionLine(second.id(), second.totalAmount().subtract(BigDecimal.ONE));
		var invalid = new StockDtos.BatchCollectionRequest(customer, receiptDate, "CASH", "Hải", key, List.of(line1, stale));
		assertThrows(BusinessException.class, () -> transaction(() -> service.collectBatch(invalid)));
		assertEquals("UNPAID", service.get(first.id()).paymentStatus(), "Earlier invoice must roll back");

		var valid = new StockDtos.BatchCollectionRequest(customer, receiptDate, "CASH", "Hải", key,
				List.of(line1, new StockDtos.BatchCollectionLine(second.id(), second.totalAmount())));
		assertEquals(2, transaction(() -> service.collectBatch(valid)).size());
		assertEquals(2, transaction(() -> service.collectBatch(valid)).size());
		assertEquals("PAID", service.get(first.id()).paymentStatus());
		assertEquals("PAID", service.get(second.id()).paymentStatus());
		assertEquals("UNPAID", service.get(other.id()).paymentStatus());
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments", Integer.class));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE category = 'SALE_RECEIPT'", Integer.class));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE transaction_date >= '2025-03-01' AND transaction_date < '2025-04-01'", Integer.class));
	}

	@Test
	void recordsCustomerOverpaymentAndCarriesItIntoLaterPeriod() {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "1", "76000000");
		var request = new StockDtos.BatchCollectionRequest(customer, day, "TRANSFER", "Hải", UUID.randomUUID(),
				List.of(new StockDtos.BatchCollectionLine(sale.id(), sale.totalAmount(), sale.totalAmount())),
				"Khách mua", null, new BigDecimal("20000000"));
		transaction(() -> service.collectMultiple(List.of(request)));
		transaction(() -> service.collectMultiple(List.of(request)));
		var accounts = new com.aluminum.manager.customer.CustomerService(jdbc, mock(AuditService.class), shops);
		var history = accounts.receipts(customer);
		assertEquals(1, history.size());
		assertEquals(0, new BigDecimal("96000000").compareTo(history.get(0).amount()));
		assertTrue(jdbc.queryForObject("""
				SELECT transaction_code FROM financial_transactions
				WHERE reference_type='CUSTOMER_RECEIPT' AND reference_id=?
				""", String.class, customer).matches("PP-PT-202502-[0-9]{4}"));
		assertEquals("PAID", service.get(sale.id()).paymentStatus());
		assertEquals(0, new BigDecimal("-20000000").compareTo(accounts.get(customer).outstandingDebt()));
		jdbc.update("UPDATE stock_documents SET document_date=? WHERE id=?", "2025-03-01T00:00:00",
				confirm("SALE", "1", "77000000").id());
		var nextMonth = java.time.LocalDate.of(2025, 3, 1);
		assertEquals(0, new BigDecimal("57000000").compareTo(accounts.get(customer, nextMonth, nextMonth).outstandingDebt()));
	}

	@Test
	void collectsMultipleCustomerPaymentsAtomicallyInDateOrder() {
		confirm("PURCHASE", "10", "75000000");
		var first = confirm("SALE", "1", "76000000");
		var second = confirm("SALE", "1", "77000000");
		var transfer = new StockDtos.BatchCollectionRequest(customer, day, "TRANSFER", "Hải", UUID.randomUUID(),
				List.of(new StockDtos.BatchCollectionLine(first.id(), new BigDecimal("20000000"), first.totalAmount())));
		var cashId = UUID.randomUUID();
		var clearsFirst = new StockDtos.BatchCollectionLine(first.id(), new BigDecimal("56000000"), new BigDecimal("56000000"));
		var stale = new StockDtos.BatchCollectionRequest(customer, day.plusDays(1), "CASH", "Hải", cashId,
				List.of(clearsFirst, new StockDtos.BatchCollectionLine(second.id(), new BigDecimal("44000000"), new BigDecimal("78000000"))));
		assertThrows(RuntimeException.class, () -> transaction(() -> service.collectMultiple(List.of(stale, transfer))));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments", Integer.class));
		var cash = new StockDtos.BatchCollectionRequest(customer, day.plusDays(1), "CASH", "Hải", cashId,
				List.of(clearsFirst, new StockDtos.BatchCollectionLine(second.id(), new BigDecimal("44000000"), second.totalAmount())));
		var requests = List.of(cash, transfer);
		assertEquals(List.of(1, 2), transaction(() -> service.collectMultiple(requests)).stream().map(List::size).toList());
		transaction(() -> service.collectMultiple(requests));
		assertEquals(3, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments", Integer.class));
		assertEquals("PAID", service.get(first.id()).paymentStatus());
		assertEquals("PARTIAL", service.get(second.id()).paymentStatus());
		var history = new com.aluminum.manager.customer.CustomerService(jdbc, mock(AuditService.class), shops).receipts(customer);
		assertEquals(2, history.size());
		assertTrue(history.stream().anyMatch(row -> row.amount().compareTo(new BigDecimal("20000000")) == 0));
		assertTrue(history.stream().anyMatch(row -> row.amount().compareTo(new BigDecimal("100000000")) == 0));
	}

	@Test
	void collectsPartialAmountAcrossSelectedInvoicesWithoutDuplicatingReceipts() {
		confirm("PURCHASE", "10", "75000000");
		var first = confirm("SALE", "1", "76000000");
		var second = confirm("SALE", "1", "77000000");
		var request = new StockDtos.BatchCollectionRequest(customer, day, "TRANSFER", "Hải", UUID.randomUUID(),
				List.of(new StockDtos.BatchCollectionLine(first.id(), first.totalAmount(), first.totalAmount()),
						new StockDtos.BatchCollectionLine(second.id(), new BigDecimal("24000000"), second.totalAmount(), 100000L)),
				"Khách mua", "Chuyển khoản đợt một");
		assertEquals(2, transaction(() -> service.collectBatch(request)).size());
		assertEquals(2, transaction(() -> service.collectBatch(request)).size());
		assertEquals("PAID", service.get(first.id()).paymentStatus());
		assertEquals("PARTIAL", service.get(second.id()).paymentStatus());
		assertEquals(0, new BigDecimal("24100000").compareTo(service.get(second.id()).paidAmount()));
		assertEquals(0, new BigDecimal("24000000").compareTo(service.get(second.id()).payments().get(0).amount()));
		assertEquals(100000L, service.get(second.id()).payments().get(0).customerDiscountAmount());
		assertEquals(0, new BigDecimal("24000000").compareTo(decimalQuery(
				"SELECT amount FROM financial_transactions WHERE reference_id = ? AND category = 'SALE_RECEIPT'", second.id())));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments", Integer.class));
		transaction(() -> service.collectBatch(new StockDtos.BatchCollectionRequest(customer, day, "TRANSFER", "Hải",
				UUID.randomUUID(), List.of(new StockDtos.BatchCollectionLine(second.id(), new BigDecimal("40000000"),
						new BigDecimal("52900000"))))));
		var accounts = new com.aluminum.manager.customer.CustomerService(jdbc, mock(AuditService.class), shops);
		var history = accounts.receipts(customer);
		assertEquals(2, history.size());
		assertTrue(history.stream().anyMatch(row -> row.amount().compareTo(new BigDecimal("100000000")) == 0
				&& row.discount() == 100000L));
		assertTrue(history.stream().anyMatch(row -> row.amount().compareTo(new BigDecimal("40000000")) == 0));
		var statement = accounts.debtStatement(customer, day.toLocalDate(), day.toLocalDate());
		assertEquals(2, statement.documents().size());
		assertTrue(statement.documents().stream().anyMatch(row -> "PAID".equals(row.paymentStatus())));
		assertEquals(2, statement.receipts().size());
		assertEquals(0, new BigDecimal("12900000").compareTo(statement.closing()));
		var following = accounts.debtStatement(customer, day.toLocalDate().plusDays(1), day.toLocalDate().plusDays(1));
		assertEquals(0, statement.closing().compareTo(following.opening()));
		assertTrue(following.receipts().isEmpty());
		long paymentId = service.get(first.id()).payments().get(0).id();
		var correctedDay = day.toLocalDate().plusDays(1);
		assertThrows(BusinessException.class, () -> transaction(() -> {
			service.editCustomerPayment(customer, paymentId, new StockDtos.CustomerPaymentEdit(day.toLocalDate(),
					correctedDay, "CASH", "Người trả mới", "Người nhận mới", "Đã đối chiếu", new BigDecimal("1000000")));
			return null;
		}));
		transaction(() -> {
			service.editCustomerPayment(customer, paymentId, new StockDtos.CustomerPaymentEdit(day.toLocalDate(),
					correctedDay, "CASH", "Người trả mới", "Người nhận mới", "Đã đối chiếu", null));
			return null;
		});
		var edited = accounts.receipts(customer).stream().filter(row -> row.date().startsWith(correctedDay.toString())).findFirst().orElseThrow();
		assertEquals("Người trả mới", edited.payer());
		assertEquals("Người nhận mới", edited.receiver());
		assertEquals("Đã đối chiếu", edited.note());
		assertFalse(edited.amountEditable());
		assertEquals(0, new BigDecimal("100000000").compareTo(edited.amount()));
		assertEquals(correctedDay, service.get(first.id()).payments().get(0).paymentDate().toLocalDate());
		assertEquals(1, service.get(second.id()).payments().stream()
				.filter(payment -> payment.paymentDate().toLocalDate().equals(correctedDay)).count());
		assertEquals(2, jdbc.queryForObject("""
				SELECT COUNT(*) FROM financial_transactions
				WHERE category = 'SALE_RECEIPT' AND DATE(transaction_date) = ?
				""", Integer.class, correctedDay.toString()));
		assertEquals(2, accounts.receipts(customer).size());
		transaction(() -> {
			service.voidCustomerPayment(customer, paymentId, correctedDay);
			return null;
		});
		assertEquals("UNPAID", service.get(first.id()).paymentStatus());
		assertEquals(0, new BigDecimal("40000000").compareTo(service.get(second.id()).paidAmount()));
		assertEquals(2, jdbc.queryForObject("""
				SELECT COUNT(*) FROM financial_transactions
				WHERE category = 'SALE_RECEIPT' AND status = 'VOID'
				""", Integer.class));
		assertEquals(1, accounts.receipts(customer).stream().filter(row -> "VOID".equals(row.status())
				&& row.amount().compareTo(new BigDecimal("100000000")) == 0 && row.discount() == 100000L).count());
		long remainingPayment = service.get(second.id()).payments().get(0).id();
		transaction(() -> {
			service.editCustomerPayment(customer, remainingPayment, new StockDtos.CustomerPaymentEdit(day.toLocalDate(),
					day.toLocalDate(), "TRANSFER", "Khách mua", "Hải", "Sửa số tiền", new BigDecimal("41000000")));
			return null;
		});
		assertEquals(0, new BigDecimal("41000000").compareTo(service.get(second.id()).paidAmount()));
		assertEquals("PARTIAL", service.get(second.id()).paymentStatus());
		assertEquals(0, new BigDecimal("41000000").compareTo(decimalQuery(
				"SELECT amount FROM financial_transactions WHERE reference_id=? AND status='CONFIRMED'", second.id())));
		assertThrows(BusinessException.class, () -> transaction(() -> service.collectBatch(request)));
	}

	@Test
	void distributionReceiptHistoryReadsNewAndLegacyPayerNames() {
		confirm("PURCHASE", "5", "75000000");
		var first = confirm("SALE", "1", "76000000");
		var second = confirm("SALE", "1", "77000000");
		transaction(() -> service.collectBatch(new StockDtos.BatchCollectionRequest(customer, day, "CASH", "Hải",
				UUID.randomUUID(), List.of(new StockDtos.BatchCollectionLine(first.id(), first.totalAmount())), "Người trả A", null)));
		transaction(() -> service.collectBatch(new StockDtos.BatchCollectionRequest(customer, day, "CASH", "Hải",
				UUID.randomUUID(), List.of(new StockDtos.BatchCollectionLine(second.id(), second.totalAmount())), "Người trả B", null)));
		jdbc.update("UPDATE financial_transactions SET receipt_payer = NULL WHERE category = 'SALE_RECEIPT' AND reference_id = ?", second.id());
		var accounts = new com.aluminum.manager.customer.CustomerService(jdbc, mock(AuditService.class), shops);
		assertEquals(List.of("Người trả A", "Người trả B"),
				accounts.receipts(customer).stream().map(row -> row.payer()).sorted().toList());
	}

	@Test
	void manualExpenseEditKeepsCodeAndRejectsLockedMonth() {
		var finance = new FinanceService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), clock, shops, periods);
		var original = new FinanceDtos.CreateTransactionRequest(
				day, "EXPENSE", "OPERATING_EXPENSE", new BigDecimal("30000"), "Tiền điện", "Hải", null, false);
		var changed = new FinanceDtos.CreateTransactionRequest(
				day.plusDays(1), "EXPENSE", "MAINTENANCE", new BigDecimal("40000"), "Bảo dưỡng", "Thuấn", null, false, true);
		var created = transaction(() -> finance.createTransaction(original));
		var updated = transaction(() -> finance.updateManualExpense(created.id(), changed));
		assertEquals(created.transactionCode(), updated.transactionCode());
		assertEquals("Thuấn", updated.spentBy());
		assertTrue(finance.getTransaction(updated.id()).paperSource());
		assertFalse(updated.monthlySummary());
		assertEquals(day.plusDays(1), updated.transactionDate());
		assertFalse(created.paperSource());
		assertEquals(0, new BigDecimal("40000").compareTo(updated.amount()));
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions", Integer.class));
		jdbc.update("UPDATE shop_month_periods SET closed_at = " + SqlDialect.nowExpr() + " WHERE shop_id = ?", shops.currentId());
		assertThrows(BusinessException.class, () -> transaction(() -> finance.updateManualExpense(created.id(), original)));
	}

	@Test
	void plannedEndCannotExcludeRecordedActivity() {
		var from = day.toLocalDate();
		var later = day.plusDays(1);
		var receipt = request("PURCHASE", "1", "75000000");
		var dated = new StockDtos.DocumentRequest(receipt.documentType(), later, receipt.counterpartyName(),
				receipt.customerId(), receipt.issuedBy(), receipt.receivedBy(), receipt.reason(), receipt.discountAmount(),
				receipt.paymentMethod(), receipt.notes(), receipt.idempotencyKey(), receipt.items(), receipt.internal());
		transaction(() -> service.confirm(service.createDraft(dated).id()));
		assertThrows(BusinessException.class, () -> transaction(() -> periods.saveDraftPeriod(2025, from, from)));
		var saved = transaction(() -> periods.saveDraftPeriod(2025, from, later.toLocalDate()));
		assertEquals(later.toLocalDate(), saved.plannedEnd());
		assertThrows(BusinessException.class, () -> transaction(() -> periods.saveStart(2025, later.toLocalDate(), "Changed")));
	}

	@Test
	void unusedWrongYearCanBeRemovedBeforeStartingCorrectYear() {
		var from = day.toLocalDate();
		assertThrows(BusinessException.class, () -> transaction(() -> periods.deleteUnusedPeriod(2025, from)));
		assertTrue(periods.period(2025).started());
		jdbc.update("DELETE FROM shop_month_periods WHERE shop_id = ? AND period_year = 2025", shops.currentId());
		var wrongStart = from.plusYears(1);
		transaction(() -> periods.saveStart(2025, wrongStart, "Kỳ chọn nhầm"));
		assertThrows(BusinessException.class, () -> transaction(() -> periods.saveStart(2026, wrongStart, "Kỳ đúng")));
		assertFalse(transaction(() -> periods.deleteUnusedPeriod(2025, wrongStart)).started());
		assertTrue(transaction(() -> periods.saveStart(2026, wrongStart, "Kỳ đúng")).started());
	}

	@Test
	void monthReconciliationCarriesMeasuredStockWithoutDeductingTwice() {
		confirm("PURCHASE", "1", "75000000");
		var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(),
				new MonthlyInventoryValuation(jdbc, shops), service,
				new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
		var count = new StockDtos.InventoryCountItemRequest(product, category, new BigDecimal("970"), new BigDecimal("10"));
		var input = new MonthlyBookController.ReconcileInput(2025, "2025-02", List.of(count));
		var snapshot = transaction(() -> book.reconcile(input)).data();
		assertEquals(0, new BigDecimal("970").compareTo(snapshot.counts().get(0).rawKg()));
		assertEquals(0, new BigDecimal("970").compareTo(service.balances(null, false).get(0).quantityBase()));
		assertEquals(0, new BigDecimal("20").compareTo(service.balances(null, false).get(0).latestCountLossKg()));
		assertThrows(BusinessException.class, () -> transaction(() -> book.reconcile(input)));
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents WHERE document_type = 'ADJUSTMENT_OUT'", Integer.class));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM year_end_balances", Integer.class));
	}

	@Test
	void physicalInventoryCountAndShortYearCloseWorkInLockedMonth() {
		confirm("PURCHASE", "1", "75000000");
		transaction(() -> periods.closeMonth(2025, YearMonth.of(2025, 2)));
		assertThrows(BusinessException.class, () -> transaction(() -> service.createDraft(request("PURCHASE", "1", "75000000"))));
		var countDate = LocalDateTime.of(2025, 2, 28, 23, 59, 59);
		var count = new StockDtos.InventoryCountItemRequest(product, category, new BigDecimal("970"), new BigDecimal("10"));
		var result = transaction(() -> service.applyPhysicalCount(List.of(count), countDate));
		assertEquals(1, result.adjustedItems());
		assertEquals(0, new BigDecimal("970").compareTo(service.balances(null, false).get(0).quantityBase()));
		assertEquals(0, new BigDecimal("20").compareTo(service.balances(null, false).get(0).latestCountLossKg()));
		var closingClock = Clock.fixed(Instant.parse("2025-03-01T10:00:00Z"), ZoneOffset.UTC);
		var dashboard = new DashboardService(jdbc, closingClock, shops, periods);
		var end = LocalDate.of(2025, 2, 28);
		transaction(() -> periods.saveDraftPeriod(2025, day.toLocalDate(), end));
		transaction(() -> dashboard.closeDistribution(day.toLocalDate(), end, true, 2025));
		assertTrue(periods.period(2025).closed());
		assertThrows(BusinessException.class, () -> transaction(() -> service.applyPhysicalCount(List.of(count), countDate)));
	}

	@Test
	void physicalInventoryCountRejectsBackdatingAfterLaterMovements() {
		confirm("PURCHASE", "1", "75000000");
		transaction(() -> periods.closeMonth(2025, YearMonth.of(2025, 2)));
		transaction(() -> periods.openMonth(2025, YearMonth.of(2025, 3)));
		var marchBase = request("PURCHASE", "1", "75000000");
		var marchReq = new StockDtos.DocumentRequest(marchBase.documentType(), LocalDateTime.of(2025, 3, 5, 10, 0),
				marchBase.counterpartyName(), marchBase.customerId(), marchBase.issuedBy(), marchBase.receivedBy(),
				marchBase.reason(), marchBase.discountAmount(), marchBase.paymentMethod(), marchBase.notes(),
				marchBase.idempotencyKey(), marchBase.items(), marchBase.internal());
		transaction(() -> service.confirm(service.createDraft(marchReq).id()));
		var count = new StockDtos.InventoryCountItemRequest(product, category, new BigDecimal("1950"), BigDecimal.ZERO);
		var failed = assertThrows(BusinessException.class, () -> transaction(() ->
				service.applyPhysicalCount(List.of(count), LocalDateTime.of(2025, 2, 28, 23, 59, 59))));
		assertTrue(failed.getMessage().contains("biến động sau ngày"));
	}

	@Test
	void physicalInventoryCountRejectsSurplusAboveBookMinusScrap() {
		confirm("PURCHASE", "1", "75000000");
		var countDate = LocalDateTime.of(2025, 2, 28, 23, 59, 59);
		var surplus = new StockDtos.InventoryCountItemRequest(product, category, new BigDecimal("1001"), BigDecimal.ZERO);
		var surplusFailure = assertThrows(BusinessException.class, () -> transaction(() ->
				service.applyPhysicalCount(List.of(surplus), countDate)));
		assertTrue(surplusFailure.getMessage().contains("không được lớn hơn tồn sổ"));
		var exceedsMinusScrap = new StockDtos.InventoryCountItemRequest(product, category, new BigDecimal("990"), new BigDecimal("20"));
		assertThrows(BusinessException.class, () -> transaction(() ->
				service.applyPhysicalCount(List.of(exceedsMinusScrap), countDate)));
	}

	@Test
	void monthlyCountNeedsOnlyRawKgAndAnnualScrapCanStillBeRecordedLater() {
		confirm("PURCHASE", "1", "75000000");
		var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(),
				new MonthlyInventoryValuation(jdbc, shops), service,
				new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
		var input = new MonthlyBookController.Input(2025, "2025-02", List.of(
				new MonthlyBookController.Count(category, "Test aluminium", new BigDecimal("600"), null, null, null)), null);
		var saved = transaction(() -> book.close(input)).data();
		assertTrue(saved.closed());
		assertEquals(0, new BigDecimal("600").compareTo(saved.counts().get(0).rawKg()));
		assertEquals(0, BigDecimal.ZERO.compareTo(saved.counts().get(0).scrapKg()));
		assertNull(saved.profit(), "Do not invent profit when opening valuation is unknown");
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM year_end_balances", Integer.class));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM distribution_inventory_count_evidence", Integer.class));
		var scrapInput = new MonthlyBookController.Input(2025, "2025-03", List.of(
				new MonthlyBookController.Count(category, "Test aluminium", new BigDecimal("600"), new BigDecimal("10"), null, null)), null);
		var unvalued = transaction(() -> book.close(scrapInput)).data();
		assertEquals(0, new BigDecimal("10").compareTo(unvalued.counts().get(0).scrapKg()));
		assertNull(unvalued.endingValue(), "Do not carry unknown scrap value into next month as zero");
		assertNull(unvalued.profit());
		assertNull(book.get(2025, "2025-04").data().openingValue());
	}

	private long addSecondCategoryWithReceipt() {
		long originalProduct = product, originalCategory = category, originalUnit = unit;
		try {
			jdbc.update("INSERT INTO product_categories (shop_id, name) VALUES (?, 'Second aluminium')", shops.currentId());
			category = jdbc.queryForObject("SELECT id FROM product_categories WHERE shop_id = ? AND name = 'Second aluminium'", Long.class, shops.currentId());
			jdbc.update("INSERT INTO products (shop_id, product_code, name, category_id, base_unit_name) VALUES (?, 'TEST-SECOND', 'Second aluminium', ?, 'kg')", shops.currentId(), category);
			product = jdbc.queryForObject("SELECT id FROM products WHERE shop_id = ? AND product_code = 'TEST-SECOND'", Long.class, shops.currentId());
			jdbc.update("INSERT INTO product_units (product_id, unit_name, factor_to_base) VALUES (?, 'tấn', '1000.00000000')", product);
			unit = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'tấn'", Long.class, product);
			confirm("PURCHASE", "0.4", "70000000");
			return category;
		} finally {
			product = originalProduct;
			category = originalCategory;
			unit = originalUnit;
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {ShopContext.DISTRIBUTION, ShopContext.MANUFACTURING})
	void carriesSixHundredKgByCategoryIntoNextMonthWithoutCreatingReceipts(String shop) {
		useFixtureShop(shop);
		confirm("PURCHASE", "0.2", "75000000");
		long second = addSecondCategoryWithReceipt();
		if (!shops.isDistribution()) jdbc.update("INSERT INTO payroll_periods (period_year, period_month, status) VALUES (2025, 2, 'CLOSED')");
		var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(),
				new MonthlyInventoryValuation(jdbc, shops), service,
				new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
		var counts = List.of(
				new MonthlyBookController.Count(category, "Test aluminium", new BigDecimal("200"), BigDecimal.ZERO, BigDecimal.ZERO, null),
				new MonthlyBookController.Count(second, "Second aluminium", new BigDecimal("400"), BigDecimal.ZERO, BigDecimal.ZERO, null));
		transaction(() -> book.close(new MonthlyBookController.Input(2025, "2025-02", counts, BigDecimal.ZERO)));
		int documents = jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class);
		var carry = new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper());
		for (int i = 0; i < 2; i++) {
			var opening = carry.get(2025, "2025-03");
			assertTrue(opening.available());
			assertEquals(0, new BigDecimal("600").compareTo(opening.totalRawKg()));
			assertEquals(0, new BigDecimal("200").compareTo(opening.rows().stream().filter(r -> r.categoryId() == category).findFirst().orElseThrow().rawKg()));
			assertEquals(0, new BigDecimal("400").compareTo(opening.rows().stream().filter(r -> r.categoryId() == second).findFirst().orElseThrow().rawKg()));
		}
		assertEquals(documents, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class));
		assertFalse(carry.get(2025, "2025-04").available());
	}

	@ParameterizedTest
	@ValueSource(strings = {ShopContext.DISTRIBUTION, ShopContext.MANUFACTURING})
	void carriesSixHundredKgByCategoryIntoNextFiscalYear(String shop) {
		useFixtureShop(shop);
		confirm("PURCHASE", "0.2", "75000000");
		long second = addSecondCategoryWithReceipt();
		if (!shops.isDistribution()) {
			jdbc.update("INSERT INTO factory_raw_counts (year_number, category_id, quantity_kg, value_amount) VALUES (2025, ?, '200.000000', '15000000.0000'), (2025, ?, '400.000000', '28000000.0000')", category, second);
			jdbc.update("INSERT INTO payroll_periods (period_year, period_month, status) VALUES (2025, 2, 'CLOSED')");
		}
		var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(),
				new MonthlyInventoryValuation(jdbc, shops), service,
				new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
		var counts = List.of(
				new MonthlyBookController.Count(category, "Test aluminium", new BigDecimal("200"), BigDecimal.ZERO, BigDecimal.ZERO, null),
				new MonthlyBookController.Count(second, "Second aluminium", new BigDecimal("400"), BigDecimal.ZERO, BigDecimal.ZERO, null));
		transaction(() -> book.close(new MonthlyBookController.Input(2025, "2025-02", counts, BigDecimal.ZERO)));
		jdbc.update("INSERT INTO year_period_drafts (shop_id, year_number, period_from, period_to) VALUES (?, 2025, '2025-02-18', '2025-02-28')", shops.currentId());
		transactions.executeWithoutResult(status -> periods.save(2025, day.toLocalDate(), LocalDate.of(2025, 2, 28), new BigDecimal("600"), new BigDecimal("43000000"), BigDecimal.ZERO));
		jdbc.update("INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, 2026, '2025-03-01', 'Next fiscal year')", shops.currentId());
		var carry = new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper());
		var opening = carry.get(2026, null);
		assertTrue(opening.available());
		assertEquals("YEAR", opening.source());
		assertEquals(2, opening.rows().size());
		assertEquals(0, new BigDecimal("600").compareTo(opening.totalRawKg()));
		assertEquals(0, new BigDecimal("200").compareTo(opening.rows().stream().filter(r -> r.categoryId() == category).findFirst().orElseThrow().rawKg()));
		assertEquals(0, new BigDecimal("400").compareTo(opening.rows().stream().filter(r -> r.categoryId() == second).findFirst().orElseThrow().rawKg()));
		assertEquals(0, new BigDecimal("43000000").compareTo(book.get(2026, "2025-03").data().openingValue()));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class));
	}

	private void useFixtureShop(String shop) {
		if (ShopContext.DISTRIBUTION.equals(shop)) return;
		long factory = shops.idOf(shop);
		jdbc.update("UPDATE product_categories SET shop_id = ? WHERE id = ?", factory, category);
		jdbc.update("UPDATE products SET shop_id = ? WHERE id = ?", factory, product);
		jdbc.update("UPDATE customers SET shop_id = ? WHERE id = ?", factory, customer);
		jdbc.update("UPDATE year_period_starts SET shop_id = ?", factory);
		jdbc.update("UPDATE shop_month_periods SET shop_id = ?", factory);
		ShopContext.set(shop);
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				new AuthenticatedAdmin(1L, "test", false, UserRole.MANUFACTURING, shop), null, List.of()));
	}

	private void createFactoryMirror() {
		long factory = shops.idOf(ShopContext.MANUFACTURING);
		jdbc.update("INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, 2025, '2025-02-18', 'Test')", factory);
		jdbc.update("INSERT INTO shop_month_periods (shop_id, month_start, period_year, opened_at) VALUES (?, '2025-02-01', 2025, " + SqlDialect.nowExpr() + ")", factory);
		jdbc.update("INSERT INTO product_categories (shop_id, name) VALUES (?, 'Test aluminium')", factory);
		long factoryCategory = jdbc.queryForObject("SELECT id FROM product_categories WHERE shop_id = ? AND name = 'Test aluminium'", Long.class, factory);
		jdbc.update("INSERT INTO products (shop_id, product_code, name, category_id, base_unit_name) VALUES (?, 'TEST-AL', 'Test aluminium', ?, 'kg')", factory, factoryCategory);
		long factoryProduct = jdbc.queryForObject("SELECT id FROM products WHERE shop_id = ? AND product_code = 'TEST-AL'", Long.class, factory);
		jdbc.update("INSERT INTO product_units (product_id, unit_name, factor_to_base) VALUES (?, 'tấn', '1000.00000000')", factoryProduct);
	}

	@Test
	void workshopMultiCustomerSalesSaveAndConfirmIndependentVouchers() {
		useFixtureShop(ShopContext.MANUFACTURING);
		long secondCustomer = jdbc.queryForObject("""
				INSERT INTO customers(shop_id, name) VALUES (?, 'Second test customer') RETURNING id
				""", Long.class, shops.currentId());
		long kg = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id=? AND unit_name='kg'", Long.class, product);
		var a = workshopBatchRequest(customer, day.toLocalDate().atStartOfDay(), kg, "43.5", "93000", "500", "a");
		var b = workshopBatchRequest(secondCustomer, day.toLocalDate().atStartOfDay(), kg, "18", "92000", "0", "b");
		var invalidCustomer = workshopBatchRequest(999999, b.documentDate(), kg, "18", "92000", "0", "invalid");
		assertThrows(BusinessException.class, () -> transaction(() -> service.createWorkshopSaleDrafts(List.of(a, invalidCustomer))));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class));
		var differentDate = workshopBatchRequest(secondCustomer, b.documentDate().plusDays(1), kg, "18", "92000", "0", "b");
		assertThrows(BusinessException.class, () -> transaction(() -> service.createWorkshopSaleDrafts(List.of(a, differentDate))));
		var saved = transaction(() -> service.createWorkshopSaleDrafts(List.of(a, b)));
		assertEquals(List.of(customer, secondCustomer), saved.stream().map(StockDtos.DocumentDto::customerId).toList());
		assertTrue(saved.stream().allMatch(doc -> "DRAFT".equals(doc.status()) && a.documentDate().equals(doc.documentDate())));
		assertEquals(0, new BigDecimal("4045000").compareTo(saved.get(0).totalAmount()));
		assertEquals(0, new BigDecimal("1656000").compareTo(saved.get(1).totalAmount()));
		assertNotEquals(saved.get(0).documentCode(), saved.get(1).documentCode());
		var ids = saved.stream().map(StockDtos.DocumentDto::id).toList();
		assertEquals(ids, transaction(() -> service.createWorkshopSaleDrafts(List.of(a, b))).stream().map(StockDtos.DocumentDto::id).toList());
		var edited = workshopBatchRequest(secondCustomer, b.documentDate(), kg, "19", "92000", "0", "b");
		assertThrows(BusinessException.class, () -> transaction(() -> service.createWorkshopSaleDrafts(List.of(a, edited))));
		assertEquals(2, transaction(() -> service.confirmSales(ids)));
		assertTrue(ids.stream().allMatch(id -> "CONFIRMED".equals(service.get(id).status())));
	}

	private StockDtos.DocumentRequest workshopBatchRequest(long customerId, LocalDateTime date, long kgUnitId,
			String quantity, String price, String discount, String key) {
		var item = new StockDtos.ItemRequest(product, category, kgUnitId, new BigDecimal(quantity),
				new BigDecimal(price), BigDecimal.ZERO, "kg", null, null, null, null, null, "KG");
		return new StockDtos.DocumentRequest("SALE", date, null, customerId, "Hải", "Khách", null,
				new BigDecimal(discount), null, null, "workshop-sale:" + key, List.of(item), false);
	}

	@Test
	void workshopRejectsInternalPurchaseBatches() {
		createFactoryMirror();
		confirm("PURCHASE", "1", "70000000");
		long factory = shops.idOf(ShopContext.MANUFACTURING);
		long factoryProduct = jdbc.queryForObject("SELECT id FROM products WHERE shop_id = ? AND product_code = 'TEST-AL'", Long.class, factory);
		long factoryCategory = jdbc.queryForObject("SELECT category_id FROM products WHERE id = ?", Long.class, factoryProduct);
		long factoryUnit = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'kg'", Long.class, factoryProduct);
		ShopContext.set(ShopContext.MANUFACTURING);
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				new AuthenticatedAdmin(1L, "test", false, UserRole.MANUFACTURING, ShopContext.MANUFACTURING), null, List.of()));
		var block = new StockDtos.ItemRequest(factoryProduct, factoryCategory, factoryUnit, new BigDecimal("300"),
				new BigDecimal("70000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "KG", null);
		var first = new StockDtos.DocumentRequest("PURCHASE", day, null, null, null, "Hải",
				null, BigDecimal.ZERO, null, null, "workshop-first", List.of(block, block), true);
		var second = new StockDtos.DocumentRequest("PURCHASE", day.plusDays(1), null, null, null, "Hải",
				null, BigDecimal.ZERO, null, null, "workshop-next", List.of(block, block), true);
		assertThrows(BusinessException.class, () -> transaction(() -> service.createMonthlyPurchases(List.of(first, second))));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents WHERE is_internal = 1", Integer.class));
		assertEquals(0, new BigDecimal("1000").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ?", product)));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions", Integer.class));
	}

	@Test
	void workshopMonthlyBuybackKeepsEachBlockAndCreatesLotsOnlyOnConfirmation() {
		useFixtureShop(ShopContext.MANUFACTURING);
		var block = new StockDtos.ItemRequest(product, category, unit, new BigDecimal("0.125"),
				new BigDecimal("55000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "KG", null, true, null, null, null);
		var purchase = new StockDtos.DocumentRequest("PURCHASE", day, "Khách bán lại", null, "Khách bán lại", "Hải",
				null, BigDecimal.ZERO, null, null, "workshop-buyback", List.of(block, block), false);
		var draft = transaction(() -> service.createMonthlyPurchases(List.of(purchase))).get(0);
		assertEquals("DRAFT", draft.status());
		assertTrue(draft.items().stream().allMatch(StockDtos.ItemDto::buyback));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM buyback_lots", Integer.class));
		transaction(() -> service.confirm(draft.id()));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM buyback_lots", Integer.class));
		assertEquals(0, new BigDecimal("250").compareTo(decimalQuery("SELECT decimal_sum(remaining) FROM buyback_lots")));
	}

	private StockDtos.DocumentDto internalTransfer() {
		var sale = confirm("SALE", "2", "75000000");
		long workshop = shops.idOf(ShopContext.MANUFACTURING);
		long workshopProduct = jdbc.queryForObject("SELECT id FROM products WHERE shop_id = ? AND product_code = 'TEST-AL'", Long.class, workshop);
		long workshopCategory = jdbc.queryForObject("SELECT category_id FROM products WHERE id = ?", Long.class, workshopProduct);
		long workshopUnit = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'kg'", Long.class, workshopProduct);
		ShopContext.set(ShopContext.MANUFACTURING);
		long pair;
		try {
			var line = new StockDtos.ItemRequest(workshopProduct, workshopCategory, workshopUnit, new BigDecimal("2000"),
					new BigDecimal("75000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "KG", null);
			var request = new StockDtos.DocumentRequest("PURCHASE", day, "Phân phối", null, "Hải", "Kho",
					null, BigDecimal.ZERO, null, null, null, List.of(line), false);
			pair = transaction(() -> service.confirm(service.createDraft(request).id())).id();
		} finally {
			ShopContext.set(ShopContext.DISTRIBUTION);
		}
		jdbc.update("UPDATE stock_documents SET is_internal = 1, payment_status = 'PAID', customer_id = NULL, internal_pair_document_id = ? WHERE id = ?", pair, sale.id());
		jdbc.update("UPDATE stock_documents SET is_internal = 1, payment_status = 'PAID', internal_pair_document_id = ? WHERE id = ?", sale.id(), pair);
		return service.get(sale.id());
	}

	@Test
	void internalTransferHasNoRevenueOrDebtAndDoesNotReduceAnnualProfit() {
		createFactoryMirror();
		confirm("PURCHASE", "10", "75000000");
		var transfer = internalTransfer();
		assertTrue(transfer.internal());
		assertNotNull(transfer.internalPairDocumentId());
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE reference_id = ? AND reference_type = 'STOCK_DOCUMENT'", Integer.class, transfer.id()));
		confirm("SALE", "2", "76000000");
		jdbc.update("INSERT INTO distribution_inventory_count_evidence (shop_id, product_id, category_id, counted_quantity_kg, counted_at) VALUES (?, ?, ?, '6000.000000', " + SqlDialect.nowExpr() + ")", shops.currentId(), product, category);
		var dashboard = new DashboardService(jdbc, clock, shops, periods);
		var end = day.toLocalDate().plusDays(2);
		transaction(() -> periods.saveDraftPeriod(2025, day.toLocalDate(), end));
		var failure = assertThrows(BusinessException.class,
				() -> transaction(() -> dashboard.closeDistribution(day.toLocalDate(), end, true, 2025)));
		assertTrue(failure.getMessage().contains("02/2025"));
		transaction(() -> periods.closeMonth(2025, YearMonth.from(day)));
		var closing = transaction(() -> dashboard.closeDistribution(day.toLocalDate(), end, true, 2025));
		assertEquals(0, new BigDecimal("2000000").compareTo(closing.profit()));
		assertTrue(periods.period(2025).closed());
		assertEquals(end, periods.period(2025).periodTo());
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM monthly_books", Integer.class));
	}

	@Test
	void reversingInternalPairRestoresBothInventoriesWithoutCash() {
		createFactoryMirror();
		confirm("PURCHASE", "10", "75000000");
		var transfer = internalTransfer();
		transaction(() -> service.reverse(transfer.id(), "Reverse internal pair"));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents WHERE reversal_of_document_id IN (?, ?)", Integer.class, transfer.id(), transfer.internalPairDocumentId()));
		assertEquals(0, new BigDecimal("10000").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions", Integer.class));
	}

	@Test
	void uncategorizedProductUsesEachDocumentCategoryInReports() {
		jdbc.update("UPDATE products SET category_id = NULL WHERE id = ?", product);
		long firstCategory = category;
		confirm("PURCHASE", "10", "75000000");
		confirm("SALE", "2", "76000000");
		jdbc.update("INSERT INTO product_categories (shop_id, name) VALUES (?, 'Second aluminium')", shops.currentId());
		category = jdbc.queryForObject("SELECT id FROM product_categories WHERE shop_id = ? AND name = 'Second aluminium'", Long.class, shops.currentId());
		confirm("PURCHASE", "5", "75000000");
		confirm("SALE", "1", "76000000");

		var finance = new FinanceService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), clock, shops, periods);
		var date = day.toLocalDate();
		assertEquals(2, finance.salesByProduct(date, date, product, null).size());
		var sales = finance.salesByProduct(date, date, product, category);
		assertEquals(1, sales.size());
		assertEquals("Second aluminium", sales.get(0).categoryName());
		assertEquals(0, new BigDecimal("76000000").compareTo(sales.get(0).revenue()));

		var stock = finance.inventoryReport(date, date, firstCategory);
		assertEquals(1, stock.size());
		assertEquals("Test aluminium", stock.get(0).categoryName());
		assertEquals(0, new BigDecimal("8000").compareTo(stock.get(0).closingQuantityBase()));
		assertEquals(0, new BigDecimal("600000000").compareTo(stock.get(0).inventoryValue()));
		assertTrue(finance.inventoryReport(date.minusDays(1), date.minusDays(1), firstCategory).isEmpty());
	}

	@Test
	void dailyReportDoesNotInventProfitWhenCostSnapshotIsMissing() {
		confirm("PURCHASE", "10", "75000000");
		confirm("SALE", "2", "76000000");
		var finance = new FinanceService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), clock, shops, periods);
		var report = finance.profitReport(day.toLocalDate(), day.toLocalDate());
		assertEquals(1, report.dailyRows().size());
		assertNull(report.dailyRows().get(0).cogs());
		assertNull(report.dailyRows().get(0).grossProfit());
		assertEquals(0, new BigDecimal("152000000").compareTo(report.dailyRows().get(0).revenue()));
		jdbc.update("UPDATE stock_document_items SET standard_cost_total_snapshot = '0.0000' WHERE document_id IN (SELECT id FROM stock_documents WHERE document_type = 'SALE')");
		var zeroReference = finance.profitReport(day.toLocalDate(), day.toLocalDate());
		assertFalse(zeroReference.standardCostComplete());
		assertNull(zeroReference.standardGrossProfit());
		assertNull(zeroReference.dailyRows().get(0).standardGrossProfit());
	}

	@Test
	void paperSaleKeepsCostAndCorrectsCashDateAcrossMonths() {
		confirm("PURCHASE", "2", "75000000");
		var original = request("SALE", "1", "90000000");
		var line = new StockDtos.ItemRequest(product, category, unit, BigDecimal.ONE,
				new BigDecimal("90000000"), BigDecimal.ZERO, "kg", null, null, null, null, new BigDecimal("80000"));
		var paper = new StockDtos.DocumentRequest(original.documentType(), day, original.counterpartyName(),
				customer, original.issuedBy(), original.receivedBy(), original.reason(), BigDecimal.ZERO,
				null, null, original.idempotencyKey(), List.of(line), false, false);
		var sale = transaction(() -> service.confirm(service.createDraft(paper).id()));
		assertTrue(sale.paperSource());
		assertEquals(0, new BigDecimal("80000").compareTo(sale.items().get(0).enteredCostPerKg()));

		var earlyPayment = new StockDtos.PaymentRequest(new BigDecimal("1000000"), "TRANSFER", day.minusDays(1),
				null, UUID.randomUUID().toString(), "Hải", "Test customer");
		var error = assertThrows(BusinessException.class, () -> transaction(() -> service.addPayment(sale.id(), earlyPayment)));
		assertEquals("Ngày thanh toán không được trước ngày lập phiếu", error.getMessage());

		jdbc.update("UPDATE shop_month_periods SET closed_at = " + SqlDialect.nowExpr() + " WHERE shop_id = ?", shops.currentId());
		jdbc.update("INSERT INTO shop_month_periods (shop_id, month_start, period_year, opened_at) VALUES (?, '2025-03-01', 2025, " + SqlDialect.nowExpr() + ")", shops.currentId());
		var payment = new StockDtos.PaymentRequest(new BigDecimal("1000000"), "TRANSFER", day.plusMonths(1),
				null, UUID.randomUUID().toString(), "Hải", "Test customer");
		var paid = transaction(() -> service.addPayment(sale.id(), payment));
		var corrected = transaction(() -> service.editPaymentDate(sale.id(), paid.payments().get(0).id(), day.toLocalDate()));
		assertEquals(paid.paidAmount(), corrected.paidAmount());
		assertEquals(day.toLocalDate(), corrected.payments().get(0).paymentDate().toLocalDate());
		assertEquals(day.toLocalDate(), SqlDialect.parseDate(jdbc.queryForObject(
				"SELECT substr(transaction_date, 1, 10) FROM financial_transactions WHERE reference_id = ?",
				String.class, sale.id())));

		jdbc.update("""
				INSERT INTO financial_transactions (transaction_code, transaction_date, transaction_type,
				    category, amount, reference_type, status, shop_id, monthly_summary)
				VALUES ('TEST-MAINT', '2025-02-18 00:00:00.000', 'EXPENSE', 'MAINTENANCE', '2000000.0000', 'MANUAL', 'CONFIRMED', ?, 1)
				""", shops.currentId());
		var finance = new FinanceService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), clock, shops, periods);
		var month = finance.monthlyMargins(day.toLocalDate(), day.toLocalDate().withDayOfMonth(28)).get(0);
		assertEquals(0, new BigDecimal("15000000").compareTo(month.grossProfit()));
		assertEquals(0, new BigDecimal("13000000").compareTo(month.profitAfterExpenses()));
	}

	@Test
	void successfulEditPreservesPaymentsAndOriginalConfirmationDeadline() {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		var confirmedAt = sale.confirmedAt();
		var payment = new StockDtos.PaymentRequest(new BigDecimal("50000000"), "CASH", day,
				"Partial", UUID.randomUUID().toString(), "Hải", "Customer");
		transaction(() -> service.addPayment(sale.id(), payment));
		var edited = transaction(() -> service.editConfirmed(sale.id(), request("SALE", "3", "76000000")));
		assertEquals(confirmedAt, edited.confirmedAt());
		assertEquals("PARTIAL", edited.paymentStatus());
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments WHERE document_id = ?", Integer.class, sale.id()));
		assertEquals(0, new BigDecimal("7000").compareTo(decimalQuery(
				"SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
	}

	@Test
	void purchaseCanIncreaseAfterSalesButCannotLeaveNegativeFinalInventory() {
		var purchase = confirm("PURCHASE", "10", "75000000");
		confirm("SALE", "2", "76000000");
		transaction(() -> service.editConfirmed(purchase.id(), request("PURCHASE", "12", "75000000")));
		assertEquals(0, new BigDecimal("10000").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
		assertThrows(BusinessException.class, () -> transaction(() -> service.editConfirmed(purchase.id(), request("PURCHASE", "1", "75000000"))));
		assertEquals(0, new BigDecimal("10000").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
		assertEquals(0, new BigDecimal("900000000").compareTo(service.get(purchase.id()).totalAmount()));
	}

	@Test
	void concurrentPaymentRetriesCreateOneReceipt() throws Exception {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		var payment = new StockDtos.PaymentRequest(new BigDecimal("50000000"), "CASH", day, "Concurrent retry", UUID.randomUUID().toString(), "Hải", "Customer");
		var executor = Executors.newFixedThreadPool(2);
		var start = new CountDownLatch(1);
		try {
			Callable<Void> action = () -> withDistributionContext(() -> {
				try {
					start.await();
					transaction(() -> service.addPayment(sale.id(), payment));
					return null;
				} catch (InterruptedException e) {
					throw new RuntimeException(e);
				}
			});
			var first = executor.submit(action);
			var second = executor.submit(action);
			start.countDown();
			first.get(15, TimeUnit.SECONDS);
			second.get(15, TimeUnit.SECONDS);
		} finally {
			executor.shutdownNow();
		}
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments WHERE document_id = ?", Integer.class, sale.id()));
		assertEquals(0, new BigDecimal("50000000").compareTo(service.get(sale.id()).paidAmount()));
	}

	@Test
	void unpaidSaleReversesExactlyOnceAndRestoresStock() {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		transaction(() -> service.reverse(sale.id(), "Test reversal"));
		assertThrows(BusinessException.class, () -> transaction(() -> service.reverse(sale.id(), "Retry")));
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents WHERE reversal_of_document_id = ?", Integer.class, sale.id()));
		assertEquals(0, new BigDecimal("10000").compareTo(decimalQuery(
				"SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
	}

	@Test
	void paymentInFollowingPeriodDoesNotRewriteClosedYearDebt() {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		jdbc.update("INSERT INTO year_period_drafts (shop_id, year_number, period_from, period_to) VALUES (?, 2025, '2025-02-18', '2025-02-28')", shops.currentId());
		transactions.executeWithoutResult(status -> periods.save(2025, day.toLocalDate(), LocalDate.of(2025, 2, 28), new BigDecimal("8000"), new BigDecimal("600000000"), new BigDecimal("2000000")));
		jdbc.update("UPDATE shop_month_periods SET closed_at = " + SqlDialect.nowExpr() + " WHERE shop_id = ?", shops.currentId());
		assertThrows(BusinessException.class, () -> transaction(() -> service.editConfirmed(sale.id(), request("SALE", "3", "76000000"))));
		jdbc.update("INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, 2026, '2025-03-01', 'Next fiscal year')", shops.currentId());
		transaction(() -> periods.openMonth(2026, YearMonth.of(2025, 3)));
		var payment = new StockDtos.PaymentRequest(new BigDecimal("50000000"), "CASH", LocalDateTime.of(2025, 3, 2, 10, 0),
				"Old debt", UUID.randomUUID().toString(), "Hải", "Customer");
		var paid = transaction(() -> service.addPayment(sale.id(), payment));
		assertEquals(0, new BigDecimal("50000000").compareTo(paid.paidAmount()));
		assertEquals(0, new BigDecimal("152000000").compareTo(decimalQuery("SELECT customer_debt FROM year_end_balances WHERE shop_id = ? AND year_number = 2025", shops.currentId())));
		assertThrows(BusinessException.class, () -> transactions.executeWithoutResult(status -> periods.save(2025, day.toLocalDate(), LocalDate.of(2025, 2, 28), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO)));
	}

	@Test
	void optionalMonthlySnapshotDoesNotChangeWhenAnotherInvoiceIsAdded() {
		confirm("PURCHASE", "10", "75000000");
		confirm("SALE", "2", "76000000");
		var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(),
				new MonthlyInventoryValuation(jdbc, shops), service,
				new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
		var input = new MonthlyBookController.Input(2025, "2025-02", List.of(
				new MonthlyBookController.Count(category, "Test aluminium", new BigDecimal("8000"), BigDecimal.ZERO, BigDecimal.ZERO, null)), BigDecimal.ZERO);
		var saved = transaction(() -> book.close(input).data());
		confirm("SALE", "1", "76000000");
		assertEquals(saved, book.get(2025, "2025-02").data());
		assertThrows(BusinessException.class, () -> book.close(input));
	}

	@Test
	void paymentIdempotencyAndFailedEditPreserveStockAndDebt() {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		assertEquals(0, new BigDecimal("8000").compareTo(decimalQuery(
				"SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
		var payment = new StockDtos.PaymentRequest(new BigDecimal("50000000"), "CASH", day,
				"Partial payment", UUID.randomUUID().toString(), "Hải", "Test customer");
		transaction(() -> service.addPayment(sale.id(), payment));
		transaction(() -> service.addPayment(sale.id(), payment));
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments WHERE document_id = ?", Integer.class, sale.id()));
		assertThrows(BusinessException.class, () -> transaction(() -> service.editConfirmed(sale.id(), request("SALE", "0.1", "76000000"))));
		assertEquals(0, new BigDecimal("8000").compareTo(decimalQuery(
				"SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
		assertEquals(0, new BigDecimal("50000000").compareTo(service.get(sale.id()).paidAmount()));
	}

	@Test
	void distributionInvoiceAndMonthlyMarginReadActualPurchasePrices() {
		confirm("PURCHASE", "10", "50000000");
		var sale = confirm("SALE", "1", "76000000");
		var sameDay = lotRequest("PURCHASE", "10", "60000000", false, null, null, day.plusHours(5));
		var later = lotRequest("PURCHASE", "10", "65000000", false, null, null, day.plusDays(1));
		transaction(() -> service.confirm(service.createDraft(sameDay).id()));
		transaction(() -> service.confirm(service.createDraft(later).id()));
		var finance = new FinanceService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), clock, shops, periods);
		var date = day.toLocalDate();
		var invoice = finance.invoiceGrossMargins(date, date).get(0);
		assertEquals(sale.id(), invoice.documentId());
		assertEquals(0, new BigDecimal("16000000").compareTo(invoice.estimatedGrossProfit()));
		assertEquals(0, new BigDecimal("16000000").compareTo(finance.monthlyMargins(date, date).get(0).grossProfit()));
	}

	@Test
	void factoryInvoiceAndMonthlyMarginUseLatestConfirmedPurchaseByDay() {
		useFixtureShop(ShopContext.MANUFACTURING);
		unit = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id=? AND unit_name='kg'", Long.class, product);
		var saleTime = day.plusDays(1);
		var previous = lotRequest("PURCHASE", "10", "50000", false, null, null, day);
		var sameDay = lotRequest("PURCHASE", "10", "60000", false, null, null, saleTime.plusHours(5));
		var later = lotRequest("PURCHASE", "10", "65000", false, null, null, saleTime.plusDays(1));
		transaction(() -> service.confirm(service.createDraft(previous).id()));
		transaction(() -> service.confirm(service.createDraft(sameDay).id()));
		transaction(() -> service.confirm(service.createDraft(later).id()));
		var saleRequest = lotRequest("SALE", "2", "95000", false, null, null, saleTime);
		var sale = transaction(() -> service.confirm(service.createDraft(saleRequest).id()));
		assertEquals(0, new BigDecimal("60000").compareTo(sale.items().get(0).factoryReferenceCostPerKg()));
		var finance = new FinanceService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), clock, shops, periods);
		var date = saleTime.toLocalDate();
		assertEquals(0, new BigDecimal("70000").compareTo(finance.invoiceGrossMargins(date, date).get(0).estimatedGrossProfit()));
		assertEquals(0, new BigDecimal("70000").compareTo(finance.monthlyMargins(date, date).get(0).grossProfit()));
	}

	@Test
	void buybackSplitsCostAndReleasesOnlyUponReversal() {
		useFixtureShop(ShopContext.MANUFACTURING);
		unit = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id=? AND unit_name='kg'",Long.class,product);
		confirm("PURCHASE","20","76000");
		long lot = transaction(() -> service.confirm(service.createDraft(lotRequest("PURCHASE","6","55000",true,null,null)).id())).items().get(0).id();
		var plain = transaction(() -> service.createDraft(request("SALE","1","95000")));
		assertEquals(0,new BigDecimal("76000").compareTo(plain.items().get(0).factoryReferenceCostPerKg()));
		var futureReceipt = lotRequest("PURCHASE", "6", "55000", true, null, null, day.plusDays(1));
		long futureLot = transaction(() -> service.confirm(service.createDraft(futureReceipt).id())).items().get(0).id();
		assertThrows(BusinessException.class,
				() -> transaction(() -> service.createDraft(lotRequest("SALE", "6", "95000", false, futureLot, "6"))));
		var sale = transaction(() -> service.createDraft(lotRequest("SALE","10","95000",false,lot,"6")));
		var competing = transaction(() -> service.createDraft(lotRequest("SALE","1","95000",false,lot,"1")));
		assertEquals(1, service.list("PURCHASE", "all", null, null, null, "standard").size());
		var buybacks = service.list("PURCHASE", "all", null, null, null, "customer");
		assertEquals(2, buybacks.size());
		assertTrue(buybacks.stream().allMatch(StockDtos.DocumentSummary::buyback));
		var purchaseLot = new StockController(service, jdbc, shops).buybackLots().data().stream()
				.filter(row -> row.id() == lot).findFirst().orElseThrow();
		assertTrue(buybacks.stream().anyMatch(row -> row.id() == purchaseLot.documentId()));
		assertEquals(0, new BigDecimal("55000").compareTo(purchaseLot.cost()));
		assertEquals(0, new BigDecimal("330000").compareTo(purchaseLot.amount()));
		assertEquals(0,new BigDecimal("6").compareTo(decimalQuery("SELECT remaining FROM buyback_lots WHERE id=?",lot)));
		var confirmed = transaction(() -> service.confirm(sale.id()));
		assertEquals(0,new BigDecimal("63400").compareTo(confirmed.items().get(0).factoryReferenceCostPerKg()));
		assertEquals(0,decimalQuery("SELECT remaining FROM buyback_lots WHERE id=?",lot).signum());
		assertThrows(BusinessException.class,()->transaction(()->service.confirm(competing.id())));
		transaction(()->service.reverse(sale.id(),"Trả lại vật tư"));
		assertEquals(0,new BigDecimal("6").compareTo(decimalQuery("SELECT remaining FROM buyback_lots WHERE id=?",lot)));
		transaction(()->service.confirm(competing.id()));
		assertThrows(BusinessException.class,()->transaction(()->service.reverse(
				jdbc.queryForObject("SELECT document_id FROM stock_document_items WHERE id=?",Long.class,lot),"Đã xuất")));
	}

	@Test
	void historicalBuybackStartsOnlyAfterCountingActualRemainder() {
		useFixtureShop(ShopContext.MANUFACTURING);
		unit=jdbc.queryForObject("SELECT id FROM product_units WHERE product_id=? AND unit_name='kg'",Long.class,product);
		var source=transaction(()->service.confirm(service.createDraft(lotRequest("PURCHASE","1222","55000",true,null,null)).id()));
		long lot=source.items().get(0).id();
		jdbc.update("UPDATE stock_document_items SET buyback_opening_kg=NULL WHERE id=?",lot);
		assertThrows(BusinessException.class,()->transaction(()->service.createDraft(lotRequest("SALE","10","95000",false,lot,"6"))));
		service.reconcileBuyback(lot,new BigDecimal("6"));
		assertThrows(BusinessException.class,()->service.reconcileBuyback(lot,new BigDecimal("1222")));
		assertEquals(0,new BigDecimal("6").compareTo(decimalQuery("SELECT remaining FROM buyback_lots WHERE id=?",lot)));
	}

	private StockDtos.DocumentRequest lotRequest(String type,String kg,String price,boolean purchase,Long lot,String used) {
		return lotRequest(type, kg, price, purchase, lot, used, day);
	}

	private StockDtos.DocumentRequest lotRequest(String type, String kg, String price, boolean purchase, Long lot, String used, LocalDateTime documentDate) {
		var item = new StockDtos.ItemRequest(product,category,unit,new BigDecimal(kg),new BigDecimal(price),BigDecimal.ZERO,
				"kg",null,null,null,null,null,null,null,purchase,lot,used==null?null:new BigDecimal(used),null);
		return new StockDtos.DocumentRequest(type,documentDate,"Test customer",customer,"Hải","Thuấn",null,BigDecimal.ZERO,
				"CASH",null,UUID.randomUUID().toString(),List.of(item),false);
	}

	@Test
	void workshopAnnualBookGroupsSuppliersAndAppliesOffsetsAtCutoff() {
		useFixtureShop(ShopContext.MANUFACTURING);
		var purchase = confirm("PURCHASE", "2", "60000");
		long supplierId = jdbc.queryForObject("""
				INSERT INTO suppliers(shop_id,name,name_key) VALUES(?,'Nhôm Nhà','nhom nha') RETURNING id
				""", Long.class, shops.currentId());
		jdbc.update("UPDATE stock_documents SET supplier_id=? WHERE id=?", supplierId, purchase.id());
		jdbc.update("""
				INSERT INTO customer_supplier_offsets(request_id,customer_id,purchase_id,effective_date,settlement_from,settlement_to,amount)
				VALUES ('annual-offset', ?, ?, '2025-02-18', '2025-02-18', '2025-02-18', 10000)
				""", customer, purchase.id());
		var accounts = new com.aluminum.manager.customer.CustomerService(jdbc, mock(AuditService.class), shops);
		var annual = new com.aluminum.manager.finance.AnnualBookService(jdbc, shops, periods, accounts);
		var summary = annual.book(2025, ShopContext.MANUFACTURING).purchases().get(0);
		assertEquals(supplierId, summary.supplierId());
		assertEquals("Nhôm Nhà", summary.supplierName());
		assertEquals(0, new BigDecimal("10000").compareTo(summary.paidAsOf()));
		jdbc.update("UPDATE customer_supplier_offsets SET void_reason='Test' WHERE request_id='annual-offset'");
		assertEquals(0, annual.book(2025, ShopContext.MANUFACTURING).purchases().get(0).paidAsOf().signum());
	}

	@Test
	void purchasePaymentStatusIncludesOnlyActiveOffsets() {
		var purchase = confirm("PURCHASE", "1", "67210000");
		jdbc.update("""
				INSERT INTO customer_supplier_offsets(request_id,customer_id,purchase_id,effective_date,settlement_from,settlement_to,amount)
				VALUES ('offset-test', ?, ?, '2025-02-18', '2025-02-18', '2025-02-18', 67210000)
				""", customer, purchase.id());
		var settled = service.get(purchase.id());
		assertEquals("PAID", settled.paymentStatus());
		assertEquals(0, settled.offsetAmount().compareTo(new BigDecimal("67210000")));
		assertEquals(purchase.id(), service.list("PURCHASE", "paid", null, null, null).get(0).id());
		assertTrue(service.list("PURCHASE", "unpaid", null, null, null).isEmpty());
		jdbc.update("UPDATE customer_supplier_offsets SET amount=10000000 WHERE request_id='offset-test'");
		assertEquals("PARTIAL", service.get(purchase.id()).paymentStatus());
		jdbc.update("UPDATE customer_supplier_offsets SET void_reason='Test' WHERE request_id='offset-test'");
		assertEquals("UNPAID", service.get(purchase.id()).paymentStatus());
	}

	@Test
	void manufacturingSaleKeepsRawInventoryUnchanged() {
		useFixtureShop(ShopContext.MANUFACTURING);
		confirm("PURCHASE", "10", "75000000");
		confirm("SALE", "2", "100000000");
		assertEquals(0, new BigDecimal("10000").compareTo(decimalQuery(
				"SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
	}

	@Test
	void insufficientSaleRollsBackDraftAndMovement() {
		confirm("PURCHASE", "1", "75000000");
		int before = jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class);
		assertThrows(BusinessException.class, () -> confirm("SALE", "2", "76000000"));
		assertEquals(before, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class));
		assertEquals(0, new BigDecimal("1000").compareTo(decimalQuery(
				"SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
	}

	@Test
	void fullPaymentRetryDoesNotCreateCashOrMovementsTwice() {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		var first = new StockDtos.PaymentRequest(new BigDecimal("50000000"), "CASH", day, "Partial", UUID.randomUUID().toString(), "Hải", "Customer");
		var rest = new StockDtos.PaymentRequest(new BigDecimal("102000000"), "CASH", day, "Balance", UUID.randomUUID().toString(), "Thuấn", "Customer");
		transaction(() -> service.addPayment(sale.id(), first));
		transaction(() -> service.addPayment(sale.id(), rest));
		transaction(() -> service.addPayment(sale.id(), rest));
		assertEquals("PAID", service.get(sale.id()).paymentStatus());
		assertEquals(0, new BigDecimal("152000000").compareTo(service.get(sale.id()).paidAmount()));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments WHERE document_id = ?", Integer.class, sale.id()));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements", Integer.class));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE reference_id = ? AND category = 'SALE_RECEIPT'", Integer.class, sale.id()));
	}

	@Test
	void decemberCarryoverKeepsSnapshotNamesInactiveCategoriesAndShopIsolation() {
		confirm("PURCHASE", "1", "75000000");
		long second = addSecondCategoryWithReceipt();
		var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(),
				new MonthlyInventoryValuation(jdbc, shops), service,
				new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
		var input = new MonthlyBookController.Input(2025, "2025-12", List.of(
				new MonthlyBookController.Count(category, "Original name", new BigDecimal("200"), null, null, null),
				new MonthlyBookController.Count(second, "Second name", new BigDecimal("400"), null, null, null)), null);
		transaction(() -> book.close(input));
		jdbc.update("UPDATE product_categories SET name = 'Renamed inactive', is_active = 0 WHERE id = ?", category);
		var carryover = new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper());
		var opening = carryover.get(2025, "2026-01");
		assertTrue(opening.available());
		assertEquals("MONTH", opening.source());
		assertEquals(0, new BigDecimal("600").compareTo(opening.totalRawKg()));
		assertTrue(opening.rows().stream().anyMatch(r -> r.categoryId() == category && r.category().equals("Test aluminium")));
		assertFalse(carryover.get(2025, "2026-02").available());
		ShopContext.set(ShopContext.MANUFACTURING);
		try {
			assertFalse(carryover.get(2025, "2026-01").available());
		} finally {
			ShopContext.set(ShopContext.DISTRIBUTION);
		}
	}

	@Test
	void multilineSaleCanReorderChangeQuantityAndRejectUnavailableCategoryAtomically() {
		confirm("PURCHASE", "10", "75000000");
		long second = addSecondCategoryWithReceipt();
		long otherProduct = jdbc.queryForObject("SELECT id FROM products WHERE product_code = 'TEST-SECOND'", Long.class);
		long otherUnit = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'tấn'", Long.class, otherProduct);
		var a = request("SALE", "2", "76000000").items().get(0);
		var b = new StockDtos.ItemRequest(otherProduct, second, otherUnit, new BigDecimal("0.1"), new BigDecimal("71000000"), BigDecimal.ZERO, "kg", null, null, null, null);
		var input = new StockDtos.DocumentRequest("SALE", day, "Customer", customer, "Hải", "Customer", "Two lines", BigDecimal.ZERO, "CASH", null, UUID.randomUUID().toString(), List.of(a, b), false);
		var sale = transaction(() -> service.confirm(service.createDraft(input).id()));
		var larger = request("SALE", "3", "76000000").items().get(0);
		var reordered = new StockDtos.DocumentRequest("SALE", day, "Customer", customer, "Hải", "Customer", "Reordered", BigDecimal.ZERO, "CASH", null, UUID.randomUUID().toString(), List.of(b, larger), false);
		transaction(() -> service.editConfirmed(sale.id(), reordered));
		assertEquals(0, new BigDecimal("7000").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
		assertEquals(0, new BigDecimal("300").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", otherProduct, second)));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements WHERE document_id = ?", Integer.class, sale.id()));
		var before = jdbc.queryForList("SELECT * FROM stock_balances ORDER BY product_id, category_id");
		var unavailable = new StockDtos.ItemRequest(product, second, unit, new BigDecimal("3"), new BigDecimal("76000000"), BigDecimal.ZERO, "kg", null, null, null, null);
		var changed = new StockDtos.DocumentRequest("SALE", day, "Customer", customer, "Hải", "Customer", "Unavailable", BigDecimal.ZERO, "CASH", null, UUID.randomUUID().toString(), List.of(unavailable, b), false);
		assertThrows(BusinessException.class, () -> transaction(() -> service.editConfirmed(sale.id(), changed)));
		assertEquals(before, jdbc.queryForList("SELECT * FROM stock_balances ORDER BY product_id, category_id"));
		assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements WHERE document_id = ?", Integer.class, sale.id()));
	}

	@Test
	void lockedMonthRejectsCreateEditCancelConfirmAndReverseWithoutChangingData() {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		var draft = transaction(() -> service.createDraft(request("SALE", "1", "76000000")));
		var before = jdbc.queryForList("SELECT * FROM stock_documents ORDER BY id");
		var stock = jdbc.queryForList("SELECT * FROM stock_balances ORDER BY product_id, category_id");
		jdbc.update("UPDATE shop_month_periods SET closed_at = " + SqlDialect.nowExpr() + " WHERE shop_id = ?", shops.currentId());
		assertThrows(BusinessException.class, () -> transaction(() -> service.createDraft(request("SALE", "1", "76000000"))));
		assertThrows(BusinessException.class, () -> transaction(() -> service.editConfirmed(sale.id(), request("SALE", "1", "76000000"))));
		assertThrows(BusinessException.class, () -> transaction(() -> service.cancelDraft(draft.id())));
		assertThrows(BusinessException.class, () -> transaction(() -> service.confirm(draft.id())));
		assertThrows(BusinessException.class, () -> transaction(() -> service.reverse(sale.id(), "Locked month")));
		assertEquals(before, jdbc.queryForList("SELECT * FROM stock_documents ORDER BY id"));
		assertEquals(stock, jdbc.queryForList("SELECT * FROM stock_balances ORDER BY product_id, category_id"));
	}

	@Test
	void factoryPayrollCountsApprovedOvertimeAndAdvanceOnceThenLocks() {
		useFixtureShop(ShopContext.MANUFACTURING);
		jdbc.update("INSERT INTO admin_users (id, username, password_hash) VALUES (1, 'test', 'not-a-login-hash')");
		jdbc.update("INSERT INTO employees (id, shop_id, employee_code, full_name) VALUES (101, ?, 'TEST-EMP', 'Thợ thử')", shops.currentId());
		jdbc.update("INSERT INTO employee_pay_rates (employee_id, effective_from, daily_rate) VALUES (101, '2025-02-01', '400000.0000')");
		jdbc.update("INSERT INTO attendance_records (id, employee_id, work_date, attendance_status, credited_days, daily_rate_snapshot) VALUES (101, 101, '2025-02-18', 'PRESENT', '1.00', '400000.0000')");
		jdbc.update("INSERT INTO overtime_records (attendance_id, overtime_type, overtime_hours, hourly_rate_snapshot, amount, is_approved) VALUES (101, 'WEEKDAY', '2.00', '25000.0000', '50000.0000', 1), (101, 'WEEKDAY', '1.00', '25000.0000', '25000.0000', 0)");
		var attendance = new AttendanceService(jdbc, mock(AuditService.class), new DocumentSequenceService(jdbc), clock, shops, periods);
		var payroll = transaction(() -> attendance.createOrGetPeriod(new AttendanceDtos.PayrollPeriodRequest(2025, 2, "Test")));
		long periodId = payroll.id();
		var calculated = transaction(() -> attendance.calculatePayroll(periodId));
		assertEquals(0, new BigDecimal("450000").compareTo(calculated.grandTotalPay()));
		assertEquals(0, new BigDecimal("50000").compareTo(calculated.totalOvertimePay()));
		long detail = calculated.details().get(0).id();
		var advance = new AttendanceDtos.PayrollAdvanceRequest(day.toLocalDate(), new BigDecimal("50000"), "Ứng thử", UUID.randomUUID().toString());
		transaction(() -> attendance.addPayrollAdvance(periodId, detail, advance));
		transaction(() -> attendance.addPayrollAdvance(periodId, detail, advance));
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payroll_advance_entries", Integer.class));
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions WHERE reference_type = 'PAYROLL_ADVANCE'", Integer.class));
		assertThrows(BusinessException.class, () -> transaction(() -> attendance.addPayrollAdvance(periodId, detail,
				new AttendanceDtos.PayrollAdvanceRequest(day.toLocalDate(), new BigDecimal("500000"), "Too much", UUID.randomUUID().toString()))));
		var closed = transaction(() -> attendance.closePeriod(periodId));
		assertEquals("CLOSED", closed.status());
		assertEquals(0, new BigDecimal("400000").compareTo(closed.grandTotalPay()));
		assertThrows(BusinessException.class, () -> transaction(() -> attendance.calculatePayroll(periodId)));
		assertThrows(BusinessException.class, () -> transaction(() -> attendance.addPayrollAdvance(periodId, detail, advance)));
		var payout = new AttendanceDtos.PayPayrollRequest(new BigDecimal("400000"), "Trả phần còn lại", UUID.randomUUID().toString());
		transaction(() -> attendance.payPeriod(periodId, payout));
		transaction(() -> attendance.payPeriod(periodId, payout));
		assertEquals(0, new BigDecimal("400000").compareTo(attendance.getPayrollPeriod(periodId).paidAmount()));
		assertEquals(0, new BigDecimal("450000").compareTo(decimalQuery("SELECT decimal_sum(amount) FROM financial_transactions WHERE category = 'PAYROLL' AND status = 'CONFIRMED'")));
		var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(),
				new MonthlyInventoryValuation(jdbc, shops), service,
				new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
		assertEquals(0, new BigDecimal("450000").compareTo(book.get(2025, "2025-02").data().expenses()));
		var finance = new FinanceService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), clock, shops, periods);
		var paper = new FinanceDtos.CreateTransactionRequest(day, "EXPENSE", "PAYROLL",
				new BigDecimal("200000"), "Công thợ đã trả đủ từ sổ giấy: Thợ B", null, UUID.randomUUID().toString(), true);
		var paperExpense = transaction(() -> finance.createTransaction(paper));
		assertTrue(paperExpense.monthlySummary());
		assertTrue(paperExpense.paperSource());
		var month = finance.monthlyMargins(day.toLocalDate(), day.toLocalDate().withDayOfMonth(28)).get(0);
		assertEquals(0, new BigDecimal("650000").compareTo(month.payrollCost()));
		assertEquals(0, new BigDecimal("-650000").compareTo(month.profitAfterExpenses()));

		var manual = new FinanceDtos.CreateTransactionRequest(day, "EXPENSE", "OTHER_EXPENSE",
				new BigDecimal("30000"), "Chi khác", null, null, false);
		var workerPay = new FinanceDtos.CreateTransactionRequest(day, "EXPENSE", "PAYROLL",
				new BigDecimal("30000"), "Tiền công thợ: Thợ A", null, null, false);
		var holiday = new FinanceDtos.CreateTransactionRequest(day, "EXPENSE", "PAYROLL",
				new BigDecimal("40000"), "Thưởng lễ", null, null, false);
		var expense = transaction(() -> finance.createTransaction(manual));
		assertEquals("PAYROLL", transaction(() -> finance.updateManualExpense(expense.id(), workerPay)).category());
		var updated = transaction(() -> finance.updateManualExpense(expense.id(), holiday));
		assertEquals(expense.transactionCode(), updated.transactionCode());
		assertEquals("Thưởng lễ", updated.description());
		assertThrows(BusinessException.class, () -> transaction(() -> finance.updateManualExpense(paperExpense.id(), holiday)));
		assertThrows(BusinessException.class, () -> transaction(() -> finance.updateManualExpense(expense.id(), paper)));
	}

	@Test
	void monthCannotCloseBetweenWriteValidationAndDraftInsert() throws Exception {
		var checked = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		var guarded = Mockito.spy(periods);
		Mockito.doAnswer(invocation -> {
			invocation.callRealMethod();
			checked.countDown();
			assertTrue(release.await(5, TimeUnit.SECONDS));
			return null;
		}).when(guarded).requireWorkingDate(ArgumentMatchers.any());
		var writer = new StockDocumentService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class),
				new PurchasePriceService(jdbc, clock), clock, shops, guarded);
		var executor = Executors.newFixedThreadPool(2);
		try {
			var writing = executor.submit(() -> withDistributionContext(() -> transaction(() -> writer.createDraft(request("PURCHASE", "1", "75000000")))));
			assertTrue(checked.await(5, TimeUnit.SECONDS));
			var closing = executor.submit(() -> withDistributionContext(() -> transaction(() -> periods.closeMonth(2025, YearMonth.of(2025, 2)))));
			assertThrows(TimeoutException.class, () -> closing.get(500, TimeUnit.MILLISECONDS));
			release.countDown();
			writing.get(5, TimeUnit.SECONDS);
			var failed = assertThrows(ExecutionException.class, () -> closing.get(5, TimeUnit.SECONDS));
			assertInstanceOf(BusinessException.class, failed.getCause());
			assertEquals("OPEN", periods.monthStatus(YearMonth.of(2025, 2)));
		} finally {
			release.countDown();
			executor.shutdownNow();
		}
	}

	@Test
	void priceHistoryKeepsIndependentSellingPricesAndAppliesAnOlderSet() {
		var pricing = new PurchasePriceService(jdbc, clock);
		var catalog = new CatalogService(jdbc, mock(AuditService.class), pricing, clock, shops, null);
		var first = new CatalogDtos.CategoryRequest("Test price set", null, true,
				new BigDecimal("75000"), new BigDecimal("80000"), new BigDecimal("7900000"), new BigDecimal("78000000"), BigDecimal.ZERO);
		var created = transaction(() -> catalog.createCategory(first));
		long firstId = catalog.purchasePriceHistory(created.id()).get(0).id();
		jdbc.update("""
				UPDATE category_purchase_prices
				SET selling_price_kg = NULL, selling_price_ta = NULL, selling_price_ton = NULL WHERE id = ?
				""", firstId);
		var legacy = catalog.purchasePriceHistory(created.id()).get(0);
		assertEquals(0, first.defaultSellingPrice().compareTo(legacy.sellingPriceKg()));
		assertEquals(0, first.defaultSellingPriceTa().compareTo(legacy.sellingPriceTa()));
		assertEquals(0, first.defaultSellingPriceTon().compareTo(legacy.sellingPriceTon()));
		transaction(() -> catalog.updateCategory(created.id(), first));
		assertEquals(1, catalog.purchasePriceHistory(created.id()).size());
		var second = new CatalogDtos.CategoryRequest(first.name(), null, true,
				first.referencePurchasePrice(), new BigDecimal("82000"), first.defaultSellingPriceTa(), first.defaultSellingPriceTon(), BigDecimal.ZERO);
		transaction(() -> catalog.updateCategory(created.id(), second));
		assertEquals(2, catalog.purchasePriceHistory(created.id()).size());
		var applied = transaction(() -> catalog.applyPriceSet(created.id(), firstId));
		assertEquals(3, applied.size());
		assertTrue(applied.get(0).open());
		assertEquals(0, first.defaultSellingPrice().compareTo(applied.get(0).sellingPriceKg()));
		assertEquals(0, first.defaultSellingPriceTa().compareTo(applied.get(0).sellingPriceTa()));
		assertEquals(0, first.defaultSellingPriceTon().compareTo(catalog.category(created.id()).defaultSellingPriceTon()));
	}

	@Test
	void openMonthIgnoresUnclosedMonthFromFinalizedYear() {
		var march = YearMonth.of(2025, 3);
		var end = LocalDate.of(2025, 2, 28);
		jdbc.update("INSERT INTO year_period_drafts (shop_id, year_number, period_from, period_to) VALUES (?, 2025, ?, ?)",
				shops.currentId(), SqlDialect.bindDate(day.toLocalDate()), SqlDialect.bindDate(end));
		transaction(() -> {
			periods.save(2025, day.toLocalDate(), end, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
			return true;
		});
		jdbc.update("INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, 2026, ?, 'Next')",
				shops.currentId(), SqlDialect.bindDate(march.atDay(1)));
		assertEquals("OPEN", transaction(() -> periods.openMonth(2026, march)));
		var failure = assertThrows(BusinessException.class,
				() -> transaction(() -> periods.openMonth(2026, march.plusMonths(1))));
		assertTrue(failure.getMessage().contains("2025-03"));
	}

	@Test
	void octoberInvoiceNovemberCollectionKeepsCashDatesAndClosedDebtDistinct() {
		clock = Clock.fixed(Instant.parse("2025-11-11T10:00:00Z"), ZoneOffset.UTC);
		service = new StockDocumentService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), new PurchasePriceService(jdbc, clock), clock, shops, periods);
		confirm("PURCHASE", "10", "75000000");
		transaction(() -> periods.closeMonth(2025, YearMonth.of(2025, 2)));
		for (int month = 3; month < 10; month++) {
			var next = YearMonth.of(2025, month);
			transaction(() -> periods.openMonth(2025, next));
			transaction(() -> periods.closeMonth(2025, next));
		}
		transaction(() -> periods.openMonth(2025, YearMonth.of(2025, 10)));
		var october = LocalDateTime.of(2025, 10, 30, 10, 0);
		var base = request("SALE", "2", "76000000");
		var input = new StockDtos.DocumentRequest(base.documentType(), october, base.counterpartyName(), customer, "Hải", "Customer", null, BigDecimal.ZERO, "CASH", null, UUID.randomUUID().toString(), base.items(), false);
		var sale = transaction(() -> service.confirm(service.createDraft(input).id()));
		transaction(() -> service.addPayment(sale.id(), new StockDtos.PaymentRequest(new BigDecimal("50000000"), "CASH", october, null, UUID.randomUUID().toString(), "Hải", "Customer")));
		transaction(() -> periods.closeMonth(2025, YearMonth.of(2025, 10)));
		jdbc.update("INSERT INTO year_period_drafts (shop_id, year_number, period_from, period_to) VALUES (?, 2025, '2025-02-18', '2025-10-31')", shops.currentId());
		transactions.executeWithoutResult(status -> periods.save(2025, day.toLocalDate(), LocalDate.of(2025, 10, 31), new BigDecimal("8000"), new BigDecimal("600000000"), BigDecimal.ZERO));
		jdbc.update("INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, 2026, '2025-11-01', 'Next')", shops.currentId());
		transaction(() -> periods.openMonth(2026, YearMonth.of(2025, 11)));
		transaction(() -> service.addPayment(sale.id(), new StockDtos.PaymentRequest(new BigDecimal("102000000"), "CASH", LocalDateTime.of(2025, 11, 10, 10, 0), null, UUID.randomUUID().toString(), "Thuấn", "Customer")));
		var finance = new FinanceService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), clock, shops, periods);
		var report = finance.profitReport(LocalDate.of(2025, 10, 1), LocalDate.of(2025, 10, 31));
		assertEquals(0, new BigDecimal("152000000").compareTo(report.revenue()));
		assertEquals(0, new BigDecimal("152000000").compareTo(report.cashCollected()));
		assertEquals(0, new BigDecimal("50000000").compareTo(decimalQuery("SELECT decimal_sum(amount) FROM financial_transactions WHERE category = 'SALE_RECEIPT' AND transaction_date >= '2025-10-01' AND transaction_date < '2025-11-01'")));
		assertEquals(0, new BigDecimal("102000000").compareTo(decimalQuery("SELECT decimal_sum(amount) FROM financial_transactions WHERE category = 'SALE_RECEIPT' AND transaction_date >= '2025-11-01' AND transaction_date < '2025-12-01'")));
		assertEquals(0, new BigDecimal("102000000").compareTo(periods.get(2025).customerDebt()));
		assertEquals("PAID", service.get(sale.id()).paymentStatus());
	}

	private <T> T withDistributionContext(Supplier<T> action) {
		ShopContext.set(ShopContext.DISTRIBUTION);
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				new AuthenticatedAdmin(1L, "test", false, UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION), null, List.of()));
		try {
			return action.get();
		} finally {
			ShopContext.clear();
			SecurityContextHolder.clearContext();
		}
	}

	@ParameterizedTest
	@ValueSource(strings = {"year-draft", "year-payment", "month-snapshot"})
	void yearAndMonthlySnapshotWaitForInFlightWrites(String scenario) throws Exception {
		confirm("PURCHASE", "10", "75000000");
		var sale = scenario.equals("year-payment") ? confirm("SALE", "2", "76000000") : null;
		jdbc.update("INSERT INTO year_period_drafts (shop_id, year_number, period_from, period_to) VALUES (?, 2025, '2025-02-18', '2025-02-28')", shops.currentId());
		var checked = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		var guarded = Mockito.spy(periods);
		Mockito.doAnswer(invocation -> {
			invocation.callRealMethod();
			checked.countDown();
			assertTrue(release.await(5, TimeUnit.SECONDS));
			return null;
		}).when(guarded).requireWorkingDate(ArgumentMatchers.any());
		var writer = new StockDocumentService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), new PurchasePriceService(jdbc, clock), clock, shops, guarded);
		var executor = Executors.newFixedThreadPool(2);
		try {
			var writing = executor.submit(() -> withDistributionContext(() -> transaction(() -> sale == null
					? writer.createDraft(request("SALE", "1", "76000000"))
					: writer.addPayment(sale.id(), new StockDtos.PaymentRequest(new BigDecimal("50000000"), "CASH", day, "Before close", UUID.randomUUID().toString(), "Hải", "Customer")))));
			assertTrue(checked.await(5, TimeUnit.SECONDS));
			var closing = executor.submit(() -> withDistributionContext(() -> transaction(() -> {
				if (scenario.equals("month-snapshot")) {
					var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(), new MonthlyInventoryValuation(jdbc, shops), service,
							new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
					return book.close(new MonthlyBookController.Input(2025, "2025-02", List.of(new MonthlyBookController.Count(category, "Test aluminium", new BigDecimal("10000"), null, null, null)), null)).data();
				}
				periods.save(2025, day.toLocalDate(), LocalDate.of(2025, 2, 28), new BigDecimal(sale == null ? "10000" : "8000"), BigDecimal.ZERO, BigDecimal.ZERO);
				return periods.get(2025);
			})));
			assertThrows(TimeoutException.class, () -> closing.get(500, TimeUnit.MILLISECONDS));
			release.countDown();
			writing.get(5, TimeUnit.SECONDS);
			if (sale == null) {
				var failure = assertThrows(ExecutionException.class, () -> closing.get(5, TimeUnit.SECONDS));
				assertInstanceOf(BusinessException.class, failure.getCause());
				assertNull(periods.get(2025));
				assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM monthly_books", Integer.class));
			} else {
				closing.get(5, TimeUnit.SECONDS);
				assertEquals(0, new BigDecimal("102000000").compareTo(periods.get(2025).customerDebt()));
				assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments", Integer.class));
			}
		} finally {
			release.countDown();
			executor.shutdownNow();
		}
	}

	@Test
	void simultaneousMonthlySnapshotsCreateOnlyOneBookAndDoNotLockTheOperatingMonth() throws Exception {
		confirm("PURCHASE", "1", "75000000");
		var book = new MonthlyBookController(jdbc, shops, periods, new ObjectMapper(),
				new MonthlyInventoryValuation(jdbc, shops), service,
				new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()));
		var input = new MonthlyBookController.Input(2025, "2025-02", List.of(new MonthlyBookController.Count(category, "Test aluminium", new BigDecimal("600"), null, null, null)), null);
		var start = new CountDownLatch(1);
		var executor = Executors.newFixedThreadPool(2);
		Callable<Boolean> action = () -> withDistributionContext(() -> {
			try {
				start.await();
				transaction(() -> book.close(input));
				return true;
			} catch (BusinessException expected) {
				return false;
			} catch (InterruptedException e) {
				throw new RuntimeException(e);
			}
		});
		try {
			var first = executor.submit(action);
			var second = executor.submit(action);
			start.countDown();
			assertNotEquals(first.get(5, TimeUnit.SECONDS), second.get(5, TimeUnit.SECONDS));
			assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM monthly_books", Integer.class));
			assertEquals("OPEN", periods.monthStatus(YearMonth.of(2025, 2)));
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void paymentDatedInsideClosedYearIsRejectedWithoutMutatingClosedDebt() {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		jdbc.update("INSERT INTO year_period_drafts (shop_id, year_number, period_from, period_to) VALUES (?, 2025, '2025-02-18', '2025-02-28')", shops.currentId());
		transactions.executeWithoutResult(status -> periods.save(2025, day.toLocalDate(), LocalDate.of(2025, 2, 28), new BigDecimal("8000"), BigDecimal.ZERO, BigDecimal.ZERO));
		assertThrows(BusinessException.class, () -> transaction(() -> service.addPayment(
				sale.id(), new StockDtos.PaymentRequest(new BigDecimal("50000000"), "CASH", day, "Too late", UUID.randomUUID().toString(), "Hải", "Customer"))));
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments", Integer.class));
		assertEquals(0, new BigDecimal("152000000").compareTo(periods.get(2025).customerDebt()));
	}

	@Test
	void reversingHistoricalInvoiceKeepsWorkingDateAndBlocksMonthClosing() throws Exception {
		confirm("PURCHASE", "10", "75000000");
		var sale = confirm("SALE", "2", "76000000");
		var checked = new CountDownLatch(1);
		var release = new CountDownLatch(1);
		var guarded = Mockito.spy(periods);
		Mockito.doAnswer(invocation -> {
			invocation.callRealMethod();
			checked.countDown();
			assertTrue(release.await(5, TimeUnit.SECONDS));
			return null;
		}).when(guarded).requireWorkingDate(ArgumentMatchers.any());
		var futureClock = Clock.fixed(Instant.parse("2026-11-14T10:00:00Z"), ZoneOffset.UTC);
		var writer = new StockDocumentService(jdbc, new DocumentSequenceService(jdbc), mock(AuditService.class), new PurchasePriceService(jdbc, futureClock), futureClock, shops, guarded);
		var executor = Executors.newFixedThreadPool(2);
		try {
			var reversing = executor.submit(() -> withDistributionContext(() -> transaction(() -> writer.reverse(sale.id(), "Historical correction"))));
			assertTrue(checked.await(3, TimeUnit.SECONDS), "Reversal must use the shared working-period guard");
			var closing = executor.submit(() -> withDistributionContext(() -> transaction(() -> periods.closeMonth(2025, YearMonth.of(2025, 2)))));
			assertThrows(TimeoutException.class, () -> closing.get(400, TimeUnit.MILLISECONDS));
			release.countDown();
			var reversed = reversing.get(5, TimeUnit.SECONDS);
			assertEquals(day, SqlDialect.queryDateTime(jdbc, "SELECT document_date FROM stock_documents WHERE id = ?", reversed.id()));
			assertEquals(day, SqlDialect.queryDateTime(jdbc, "SELECT movement_at FROM stock_movements WHERE document_id = ?", reversed.id()));
			assertTrue(closing.get(5, TimeUnit.SECONDS));
			assertEquals(0, new BigDecimal("10000").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
		} finally {
			release.countDown();
			executor.shutdownNow();
		}
	}

	@ParameterizedTest
	@ValueSource(booleans = {false, true})
	void simultaneousInternalPairReversalsLeaveBothInventoriesConsistent(boolean oppositeEnds) throws Exception {
		createFactoryMirror();
		confirm("PURCHASE", "10", "75000000");
		var transfer = internalTransfer();
		long pair = jdbc.queryForObject("SELECT internal_pair_document_id FROM stock_documents WHERE id = ?", Long.class, transfer.id());
		var start = new CountDownLatch(1);
		var executor = Executors.newFixedThreadPool(2);
		try {
			var invocation = new AtomicInteger();
			Callable<Boolean> action = () -> withDistributionContext(() -> {
				boolean factoryEnd = oppositeEnds && invocation.getAndIncrement() == 1;
				if (factoryEnd) {
					ShopContext.set(ShopContext.MANUFACTURING);
					SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
							new AuthenticatedAdmin(1L, "factory-test", false, UserRole.MANUFACTURING, ShopContext.MANUFACTURING), null, List.of()));
				}
				try {
					start.await();
					transaction(() -> service.reverse(factoryEnd ? pair : transfer.id(), "Concurrent reversal"));
					return true;
				} catch (BusinessException expected) {
					return false;
				} catch (InterruptedException e) {
					throw new RuntimeException(e);
				}
			});
			var first = executor.submit(action);
			var second = executor.submit(action);
			start.countDown();
			assertTrue(first.get(5, TimeUnit.SECONDS) | second.get(5, TimeUnit.SECONDS));
			assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents WHERE reversal_of_document_id IN (?, ?)", Integer.class, transfer.id(), pair));
			assertEquals(0, new BigDecimal("10000").compareTo(decimalQuery("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?", product, category)));
			assertEquals(0, BigDecimal.ZERO.compareTo(decimalQuery("SELECT decimal_sum(b.quantity_base) FROM stock_balances b JOIN products p ON p.id = b.product_id WHERE p.shop_id = ?", shops.idOf(ShopContext.MANUFACTURING))));
			assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions", Integer.class));
		} finally {
			executor.shutdownNow();
		}
	}

	@Test
	void draftInternalDocumentCannotBeReversedBeforeConfirmation() {
		createFactoryMirror();
		confirm("PURCHASE", "10", "75000000");
		var req = request("SALE", "1", "75000000");
		assertThrows(BusinessException.class, () -> transaction(() -> service.createDraft(new StockDtos.DocumentRequest(req.documentType(), req.documentDate(),
				req.counterpartyName(), req.customerId(), req.issuedBy(), req.receivedBy(), req.reason(), req.discountAmount(),
				req.paymentMethod(), req.notes(), req.idempotencyKey(), req.items(), true))));
		var draft = transaction(() -> service.createDraft(req));
		jdbc.update("UPDATE stock_documents SET is_internal = 1 WHERE id = ?", draft.id());
		assertThrows(BusinessException.class, () -> transaction(() -> service.confirm(draft.id())));
		assertThrows(BusinessException.class, () -> transaction(() -> service.reverse(draft.id(), "Cannot reverse draft")));
		assertEquals("DRAFT", service.get(draft.id()).status());
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents WHERE reversal_of_document_id IS NOT NULL", Integer.class));
	}
}
