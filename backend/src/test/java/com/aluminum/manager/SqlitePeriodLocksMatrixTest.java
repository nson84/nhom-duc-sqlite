package com.aluminum.manager;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.backup.TestSecretProtectorConfiguration;
import com.aluminum.manager.catalog.CatalogDtos.*;
import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.customer.CustomerDtos.*;
import com.aluminum.manager.customer.CustomerService;
import com.aluminum.manager.dashboard.DashboardService;
import com.aluminum.manager.dashboard.MonthlyBookController;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.finance.FinanceDtos.*;
import com.aluminum.manager.finance.FinanceService;
import com.aluminum.manager.inventory.StockDocumentService;
import com.aluminum.manager.inventory.StockDtos.*;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.shop.ShopContext;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@SpringBootTest
@ActiveProfiles("sqlite")
@Import(TestSecretProtectorConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SqlitePeriodLocksMatrixTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("period-locks.sqlite").toString());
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
	@Autowired private FinanceService finance;
	@Autowired private DashboardService dashboard;
	@Autowired private MonthlyBookController monthlyBook;

	@AfterEach
	void clearContexts() {
		RequestContextHolder.resetRequestAttributes();
		SecurityContextHolder.clearContext();
		ShopContext.clear();
	}

	private void actAsDist(Integer workingYear) {
		Long userId = jdbc.queryForObject("SELECT id FROM admin_users WHERE username = 'phanphoi'", Long.class);
		var actor = new AuthenticatedAdmin(userId, "phanphoi", false, UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(actor, null, List.of()));
		ShopContext.set(ShopContext.DISTRIBUTION);
		if (workingYear != null) {
			MockHttpServletRequest req = new MockHttpServletRequest();
			req.setParameter("workingYear", String.valueOf(workingYear));
			RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
		} else {
			RequestContextHolder.resetRequestAttributes();
		}
	}

	@Test
	void periodLockMatrix_coversOpenLockedMonthlyBookReopenedClosedYearCarryoverAndSplitMonth() {
		YearMonth mNow = YearMonth.now();
		YearMonth m1 = mNow.minusMonths(3);
		YearMonth m2 = mNow.minusMonths(2); // Split calendar month: Kỳ A ends day 14, Kỳ B starts day 15
		YearMonth m3 = mNow.minusMonths(1);
		int yA = m1.getYear();
		int yB = yA + 1;

		actAsDist(yA);
		yearPeriods.saveStart(yA, m1.atDay(1), "Kỳ A");
		yearPeriods.saveDraftPeriod(yA, m1.atDay(1), m2.atDay(14));
		yearPeriods.openMonth(yA, m1);

		var cat = catalog.createCategory(new CategoryRequest(
				"Nhôm Khóa Kỳ", null, true,
				new BigDecimal("60000"), new BigDecimal("90000"),
				new BigDecimal("9000000"), new BigDecimal("90000000"), null));
		jdbc.update("UPDATE category_purchase_prices SET effective_from = ? WHERE category_id = ?",
				m1.atDay(1).toString(), cat.id());
		var prod = catalog.createProduct(new ProductRequest("NH-LOCK", "Nhôm Thanh", cat.id(), null, null, true));
		long tonId = prod.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();
		var cust = customers.create(new CustomerRequest("Khách Khóa Kỳ", "0901000222", null, true));

		// === 1. OPEN MONTH (m1): all write operations succeed ===
		var purchase = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(5).atTime(9, 0), "NCC A", null,
				"Admin", "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Nhập m1",
				"lock-p1", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
						new BigDecimal("2"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());

		var saleM1 = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(10).atTime(10, 0), cust.name(), cust.id(),
				"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Bán m1",
				"lock-s1", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
						new BigDecimal("0.5"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());

		var expM1 = finance.createTransaction(new CreateTransactionRequest(
				m1.atDay(12).atTime(11, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("500000"), "Chi điện m1", "Kế toán", "lock-exp1", false));

		// === 2. OPTIONAL MONTHLY BOOK CLOSED (while m1 is STILL OPEN) ===
		monthlyBook.close(new MonthlyBookController.Input(
				yA, m1.toString(),
				List.of(new MonthlyBookController.Count(cat.id(), cat.name(), new BigDecimal("1500"), BigDecimal.ZERO, BigDecimal.ZERO, null)),
				null));

		// Editing or voiding existing manual expense in closed monthly book MUST fail
		assertThrows(BusinessException.class, () -> finance.updateManualExpense(expM1.id(), new CreateTransactionRequest(
				m1.atDay(12).atTime(12, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("600000"), "Sửa sau chốt sổ tháng", "Kế toán", null, false)));
		assertThrows(BusinessException.class, () -> finance.voidTransaction(expM1.id(), "Hủy sau chốt sổ tháng"));

		// Creating a NEW manual expense or stock doc in an OPEN month with optional monthly_book MUST still succeed
		var expAfterBook = finance.createTransaction(new CreateTransactionRequest(
				m1.atDay(15).atTime(9, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("100000"), "Chi thêm khi tháng còn mở", "Kế toán", "lock-exp2", false));
		assertNotNull(expAfterBook.id());

		var paymentM1 = stockDocs.addPayment(saleM1.id(), new PaymentRequest(
				new BigDecimal("10000000"), "CASH", m1.atDay(16).atTime(10, 0),
				"Thu đợt 1", "lock-pay1", "Thu ngân", null));
		long paymentM1Id = paymentM1.payments().get(0).id();

		// === 3. LOCKED MONTH (m1 closed) ===
		yearPeriods.closeMonth(yA, m1);

		// Normal writes in locked month m1 are blocked
		assertThrows(BusinessException.class, () -> stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(20).atTime(10, 0), cust.name(), cust.id(),
				"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Bị chặn",
				null, List.of(new ItemRequest(prod.id(), cat.id(), tonId,
						new BigDecimal("0.1"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)));
		assertThrows(BusinessException.class, () -> stockDocs.reverse(saleM1.id(), "Đảo tháng đã khóa"));
		assertThrows(BusinessException.class, () -> finance.createTransaction(new CreateTransactionRequest(
				m1.atDay(20).atTime(10, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("100000"), "Chi tháng khóa", "Kế toán", null, false)));
		assertThrows(BusinessException.class, () -> stockDocs.addPayment(saleM1.id(), new PaymentRequest(
				new BigDecimal("5000000"), "CASH", m1.atDay(20).atTime(10, 0),
				"Thu tháng khóa", "lock-pay-blocked", "Thu ngân", null)));

		// editPaymentDate in locked month (year open) IS allowed
		stockDocs.editPaymentDate(saleM1.id(), paymentM1Id, m1.atDay(18));
		assertEquals(m1.atDay(18), stockDocs.get(saleM1.id()).payments().get(0).paymentDate().toLocalDate());

		// applyPhysicalCount in locked month (year open, no later movements) IS allowed
		stockDocs.applyPhysicalCount(
				List.of(new InventoryCountItemRequest(prod.id(), cat.id(), new BigDecimal("1500"), BigDecimal.ZERO)),
				m1.atEndOfMonth().atTime(18, 0));

		// reopenMonth(yA, m1) MUST be blocked because m1 has a monthly_books closing
		assertThrows(BusinessException.class, () -> yearPeriods.reopenMonth(yA, m1));

		// === 4. SPLIT MONTH PART 1 (m2: day 1..14 in Kỳ A) + REOPEN MONTH + CLOSE YEAR yA ===
		yearPeriods.openMonth(yA, m2);
		var expM2A = finance.createTransaction(new CreateTransactionRequest(
				m2.atDay(5).atTime(9, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("200000"), "Chi nửa đầu m2", "Kế toán", "lock-exp-m2a", false));
		// Lock m2 (no monthly_book yet), then REOPEN m2 -> void succeeds!
		yearPeriods.closeMonth(yA, m2);
		assertTrue(yearPeriods.reopenMonth(yA, m2));
		assertEquals("VOID", finance.voidTransaction(expM2A.id(), "Hủy sau mở lại tháng").status());

		// Re-count at m2 day 14 and close Kỳ A (ends m2 day 14)
		stockDocs.applyPhysicalCount(
				List.of(new InventoryCountItemRequest(prod.id(), cat.id(), new BigDecimal("1500"), BigDecimal.ZERO)),
				m2.atDay(14).atTime(18, 0));
		yearPeriods.closeMonth(yA, m2);
		dashboard.closeDistribution(m1.atDay(1), m2.atDay(14), true, yA);

		// === 5. CLOSED YEAR (yA): even editPaymentDate & applyPhysicalCount on yA dates are blocked ===
		assertThrows(BusinessException.class, () -> stockDocs.editPaymentDate(saleM1.id(), paymentM1Id, m1.atDay(19)));
		assertThrows(BusinessException.class, () -> stockDocs.applyPhysicalCount(
				List.of(new InventoryCountItemRequest(prod.id(), cat.id(), new BigDecimal("1500"), BigDecimal.ZERO)),
				m2.atDay(14).atTime(19, 0)));

		// === 6. SPLIT MONTH PART 2 (Kỳ B starts m2 day 15) + CARRYOVER PAYMENT IN LOCKED MONTH ===
		actAsDist(yB);
		yearPeriods.saveStart(yB, m2.atDay(15), "Kỳ B");
		yearPeriods.openMonth(yB, m2);

		// Date in Kỳ A half (day 10) is blocked while working in Kỳ B
		assertThrows(BusinessException.class, () -> finance.createTransaction(new CreateTransactionRequest(
				m2.atDay(10).atTime(9, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("100000"), "Sai nửa kỳ", "Kế toán", null, false)));

		// Date in Kỳ B half (day 20) succeeds independently of Kỳ A's closed m2!
		var saleM2B = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m2.atDay(20).atTime(10, 0), cust.name(), cust.id(),
				"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Bán Kỳ B nửa sau m2",
				"lock-s-m2b", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
						new BigDecimal("0.2"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());
		assertEquals("CONFIRMED", saleM2B.status());

		// Lock m2 in Kỳ B and open m3 in Kỳ B
		yearPeriods.closeMonth(yB, m2);
		yearPeriods.openMonth(yB, m3);

		// Carryover payment into LOCKED month m2 of Kỳ B:
		// - Allowed with confirmLockedCarryoverMonth = true for pre-Kỳ-B invoice (saleM1)
		var paidCarryover = stockDocs.addPayment(saleM1.id(), new PaymentRequest(
				new BigDecimal("5000000"), "CASH", m2.atDay(22).atTime(10, 0),
				"Thu nợ chuyển kỳ qua khóa tháng", "lock-carry-ok", "Thu ngân", null, true));
		assertEquals(2, paidCarryover.payments().size());

		// - Blocked with confirmLockedCarryoverMonth = true for IN-PERIOD invoice (saleM2B)
		assertThrows(BusinessException.class, () -> stockDocs.addPayment(saleM2B.id(), new PaymentRequest(
				new BigDecimal("5000000"), "CASH", m2.atDay(23).atTime(10, 0),
				"Không phải nợ chuyển kỳ", "lock-carry-bad", "Thu ngân", null, true)));
	}
}
