package com.aluminum.manager;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.backup.BackupService;
import com.aluminum.manager.backup.TestSecretProtectorConfiguration;
import com.aluminum.manager.catalog.CatalogDtos.*;
import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.GlobalExceptionHandler;
import com.aluminum.manager.customer.CustomerDtos.*;
import com.aluminum.manager.customer.CustomerService;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.inventory.StockDocumentService;
import com.aluminum.manager.inventory.StockDtos.*;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.system.SettingsService;
import com.aluminum.manager.system.ShopSettings;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.YearMonth;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@ActiveProfiles("sqlite")
@Import(TestSecretProtectorConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SqliteConcurrencyAndIdempotencyTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("concurrency.sqlite").toString());
		registry.add("aluminum.bootstrap.dev-password", () -> "dev-pass-12345");
		registry.add("aluminum.bootstrap.credential-directory", () -> tempDir.resolve("creds").toString());
		registry.add("aluminum.desktop-backup.token-dir", () -> tempDir.resolve("tokens").toString());
		registry.add("aluminum.backup.recovery-key-path", () -> tempDir.resolve("recovery.bin").toString());
		registry.add("aluminum.backup.r2-config-path", () -> tempDir.resolve("r2.properties").toString());
		registry.add("aluminum.restore.staging-dir", () -> tempDir.resolve("staging").toString());
		registry.add("aluminum.jwt.secret", () -> "0123456789abcdef0123456789abcdef0123456789abcdef");
		registry.add("aluminum.backup.scheduled-enabled", () -> "false");
	}

	@Autowired private JdbcTemplate jdbc;
	@Autowired private YearEndBalanceService yearPeriods;
	@Autowired private CatalogService catalog;
	@Autowired private CustomerService customers;
	@Autowired private StockDocumentService stockDocs;
	@Autowired private SettingsService settings;
	@Autowired private BackupService backups;

	@AfterEach
	void clearContexts() {
		SecurityContextHolder.clearContext();
		ShopContext.clear();
	}

	private void actAs(String username, UserRole role, String shopCode) {
		Long userId = jdbc.queryForObject("SELECT id FROM admin_users WHERE username = ?", Long.class, username);
		var actor = new AuthenticatedAdmin(userId, username, false, role, shopCode);
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(actor, null, List.of()));
		if (shopCode != null) ShopContext.set(shopCode);
		else ShopContext.clear();
	}

	private <T> Callable<T> asUser(String username, UserRole role, String shopCode, CountDownLatch gate, Callable<T> action) {
		return () -> {
			try {
				actAs(username, role, shopCode);
				gate.countDown();
				assertTrue(gate.await(10, TimeUnit.SECONDS));
				return action.call();
			} finally {
				SecurityContextHolder.clearContext();
				ShopContext.clear();
			}
		};
	}

	@Test
	void globalExceptionHandler_translatesCannotAcquireLockTo503DatabaseBusy() {
		var handler = new GlobalExceptionHandler();
		var response = handler.databaseBusy(new CannotAcquireLockException("SQLITE_BUSY"));
		assertEquals(HttpStatus.SERVICE_UNAVAILABLE, response.getStatusCode());
		assertNotNull(response.getBody());
		assertEquals(ErrorCode.DATABASE_BUSY.name(), response.getBody().code());
		assertTrue(response.getBody().message().contains("bận"));
	}

	@Test
	void realSqliteConcurrency_stockSaleDoubleConfirmIdempotentPaymentBackupMonthCloseAndRollback() throws Exception {
		Path backupDir = tempDir.resolve("backups");
		Files.createDirectories(backupDir);
		actAs("admin", UserRole.ADMIN, null);
		var cur = settings.get();
		settings.update(new ShopSettings(cur.shopName(), cur.shopAddress(), cur.shopPhone(),
				cur.backupTime(), cur.backupRetentionDays(), backupDir.toString()));

		YearMonth m1 = YearMonth.now().minusMonths(1);
		int y1 = m1.getYear();
		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		yearPeriods.saveStart(y1, m1.atDay(1), "Kỳ Đồng Thời");
		yearPeriods.openMonth(y1, m1);

		var cat = catalog.createCategory(new CategoryRequest("Nhôm Concurrency", null, true,
				new BigDecimal("60000"), new BigDecimal("90000"),
				new BigDecimal("9000000"), new BigDecimal("90000000"), null));
		jdbc.update("UPDATE category_purchase_prices SET effective_from = ? WHERE category_id = ?",
				m1.atDay(1).toString(), cat.id());
		var prod = catalog.createProduct(new ProductRequest("NH-CONC", "Nhôm Đồng Thời", cat.id(), null, null, true));
		long tonId = prod.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();
		var cust = customers.create(new CustomerRequest("Khách Đồng Thời", "0905111222", null, true));

		// Purchase exactly 1.0 tấn (1000 kg)
		stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(2).atTime(9, 0), "NCC Concurrency", null,
				"Admin", "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Nhập 1 tấn",
				"conc-p1", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
						new BigDecimal("1"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());

		var pool = Executors.newFixedThreadPool(4);
		try {
			// 1. Concurrent sales competing for the same 1000 kg (each wants 700 kg -> only ONE can succeed)
			var draft1 = stockDocs.createDraft(new DocumentRequest(
					"SALE", m1.atDay(5).atTime(10, 0), cust.name(), cust.id(),
					"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Bán đồng thời 1",
					"conc-s1", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
							new BigDecimal("0.7"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
					false));
			var draft2 = stockDocs.createDraft(new DocumentRequest(
					"SALE", m1.atDay(5).atTime(10, 1), cust.name(), cust.id(),
					"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Bán đồng thời 2",
					"conc-s2", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
							new BigDecimal("0.7"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
					false));

			CountDownLatch gate1 = new CountDownLatch(2);
			AtomicInteger saleSuccess = new AtomicInteger();
			AtomicInteger saleInsufficient = new AtomicInteger();
			Future<?> f1 = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate1, () -> {
				try {
					stockDocs.confirm(draft1.id());
					saleSuccess.incrementAndGet();
				} catch (BusinessException ex) {
					if (ex.getCode() == ErrorCode.INSUFFICIENT_STOCK) saleInsufficient.incrementAndGet();
					else throw ex;
				}
				return null;
			}));
			Future<?> f2 = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate1, () -> {
				try {
					stockDocs.confirm(draft2.id());
					saleSuccess.incrementAndGet();
				} catch (BusinessException ex) {
					if (ex.getCode() == ErrorCode.INSUFFICIENT_STOCK) saleInsufficient.incrementAndGet();
					else throw ex;
				}
				return null;
			}));
			f1.get(15, TimeUnit.SECONDS);
			f2.get(15, TimeUnit.SECONDS);
			assertEquals(1, saleSuccess.get(), "Exactly one concurrent overselling sale must succeed");
			assertEquals(1, saleInsufficient.get(), "Second concurrent overselling sale must fail with INSUFFICIENT_STOCK");
			BigDecimal balanceAfterSales = jdbc.queryForObject(
					"SELECT quantity_base FROM stock_balances WHERE product_id = ?", BigDecimal.class, prod.id());
			assertEquals(0, new BigDecimal("300").compareTo(balanceAfterSales));

			// Clean up the unconfirmed draft so closeMonth later won't be blocked by it
			long winnerId = "CONFIRMED".equals(stockDocs.get(draft1.id()).status()) ? draft1.id() : draft2.id();
			long loserId = winnerId == draft1.id() ? draft2.id() : draft1.id();
			stockDocs.cancelDraft(loserId);

			// 2. Double-confirm same draft concurrently -> exactly ONE succeeds, balance deducted once
			var doubleDraft = stockDocs.createDraft(new DocumentRequest(
					"SALE", m1.atDay(6).atTime(10, 0), cust.name(), cust.id(),
					"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Double confirm",
					"conc-dbl", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
							new BigDecimal("0.1"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
					false));
			CountDownLatch gate2 = new CountDownLatch(2);
			AtomicInteger confirmOk = new AtomicInteger();
			AtomicInteger confirmAlready = new AtomicInteger();
			Future<?> c1 = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate2, () -> {
				try { stockDocs.confirm(doubleDraft.id()); confirmOk.incrementAndGet(); }
				catch (BusinessException ex) { if (ex.getCode() == ErrorCode.DOCUMENT_ALREADY_CONFIRMED) confirmAlready.incrementAndGet(); else throw ex; }
				return null;
			}));
			Future<?> c2 = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate2, () -> {
				try { stockDocs.confirm(doubleDraft.id()); confirmOk.incrementAndGet(); }
				catch (BusinessException ex) { if (ex.getCode() == ErrorCode.DOCUMENT_ALREADY_CONFIRMED) confirmAlready.incrementAndGet(); else throw ex; }
				return null;
			}));
			c1.get(15, TimeUnit.SECONDS);
			c2.get(15, TimeUnit.SECONDS);
			assertEquals(1, confirmOk.get());
			assertEquals(1, confirmAlready.get());
			// 300 - 100 = 200 kg
			assertEquals(0, new BigDecimal("200").compareTo(
					jdbc.queryForObject("SELECT quantity_base FROM stock_balances WHERE product_id = ?", BigDecimal.class, prod.id())));

			// 3. Concurrent duplicate payment with SAME idempotency_key -> recorded ONCE
			CountDownLatch gate3 = new CountDownLatch(2);
			Future<DocumentDto> p1 = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate3, () ->
					stockDocs.addPayment(winnerId, new PaymentRequest(
							new BigDecimal("20000000"), "CASH", m1.atDay(7).atTime(11, 0),
							"Thu đồng thời", "same-idem-key-1", "Thu ngân", null))));
			Future<DocumentDto> p2 = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate3, () ->
					stockDocs.addPayment(winnerId, new PaymentRequest(
							new BigDecimal("20000000"), "CASH", m1.atDay(7).atTime(11, 0),
							"Thu đồng thời", "same-idem-key-1", "Thu ngân", null))));
			p1.get(15, TimeUnit.SECONDS);
			p2.get(15, TimeUnit.SECONDS);
			assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments WHERE document_id = ?", Integer.class, winnerId));
			assertEquals(0, new BigDecimal("20000000").compareTo(stockDocs.get(winnerId).paidAmount()));

			// 4. Backup concurrent with document creation -> both succeed cleanly
			CountDownLatch gate4 = new CountDownLatch(2);
			Future<?> bakFuture = pool.submit(asUser("admin", UserRole.ADMIN, null, gate4, () -> backups.createManualBackup()));
			Future<DocumentDto> docFuture = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate4, () ->
					stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
							"SALE", m1.atDay(8).atTime(10, 0), cust.name(), cust.id(),
							"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Bán song song backup",
							"conc-bak-sale", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
									new BigDecimal("0.05"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
							false)).id())));
			bakFuture.get(20, TimeUnit.SECONDS);
			assertEquals("CONFIRMED", docFuture.get(20, TimeUnit.SECONDS).status());

			// 5. Rollback on mid-transaction failure: editConfirmed exceeding available stock rolls back completely
			BigDecimal balanceBeforeEdit = jdbc.queryForObject(
					"SELECT quantity_base FROM stock_balances WHERE product_id = ?", BigDecimal.class, prod.id());
			assertThrows(BusinessException.class, () -> stockDocs.editConfirmed(doubleDraft.id(), new DocumentRequest(
					"SALE", m1.atDay(6).atTime(10, 0), cust.name(), cust.id(),
					"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Sửa vượt tồn",
					null, List.of(new ItemRequest(prod.id(), cat.id(), tonId,
							new BigDecimal("5.0"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
					false)));
			// Original balance and confirmed doc untouched
			assertEquals(0, balanceBeforeEdit.compareTo(
					jdbc.queryForObject("SELECT quantity_base FROM stock_balances WHERE product_id = ?", BigDecimal.class, prod.id())));
			assertEquals("CONFIRMED", stockDocs.get(doubleDraft.id()).status());

			// 6. Concurrent month close vs draft creation -> invariant: closed month NEVER contains a DRAFT
			CountDownLatch gate6 = new CountDownLatch(2);
			Future<Boolean> closeFuture = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate6, () -> {
				try { return yearPeriods.closeMonth(y1, m1); }
				catch (BusinessException ex) { return false; }
			}));
			Future<Boolean> draftFuture = pool.submit(asUser("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION, gate6, () -> {
				try {
					stockDocs.createDraft(new DocumentRequest(
							"SALE", m1.atDay(20).atTime(10, 0), cust.name(), cust.id(),
							"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Nháp đua closeMonth",
							"conc-race-draft", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
									new BigDecimal("0.01"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
							false));
					return true;
				} catch (BusinessException ex) {
					return false;
				}
			}));
			boolean closed = closeFuture.get(15, TimeUnit.SECONDS);
			boolean createdDraft = draftFuture.get(15, TimeUnit.SECONDS);
			assertFalse(closed && createdDraft,
					"Month close and draft creation in the same month must NEVER both succeed");
		} finally {
			pool.shutdownNow();
		}
	}
}
