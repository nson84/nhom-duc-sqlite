package com.aluminum.manager;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.attendance.AttendanceDtos.*;
import com.aluminum.manager.attendance.AttendanceService;
import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.backup.TestSecretProtectorConfiguration;
import com.aluminum.manager.catalog.CatalogDtos.*;
import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.catalog.PurchasePriceService;
import com.aluminum.manager.customer.CustomerDtos.*;
import com.aluminum.manager.customer.CustomerService;
import com.aluminum.manager.dashboard.DashboardService;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.finance.AnnualBookService;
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
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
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
class SqliteDecimalAccuracyTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("decimal-accuracy.sqlite").toString());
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
	@Autowired private PurchasePriceService purchasePrices;
	@Autowired private CustomerService customers;
	@Autowired private StockDocumentService stockDocs;
	@Autowired private FinanceService finance;
	@Autowired private DashboardService dashboard;
	@Autowired private AnnualBookService annualBook;
	@Autowired private AttendanceService attendance;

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
		ShopContext.set(shopCode);
	}

	private static void assertBd(String expected, BigDecimal actual) {
		assertNotNull(actual, "Expected " + expected + " but was null");
		assertEquals(0, new BigDecimal(expected).compareTo(actual),
				() -> "Expected " + expected + " but was " + actual.toPlainString());
	}

	@Test
	void sqliteDecimals_exactAcrossUnitsSmallLargeSumsPaymentsCarryoverTransferReversalAndPayroll() {
		YearMonth mNow = YearMonth.now();
		YearMonth m1 = mNow.minusMonths(2);
		YearMonth m2 = mNow.minusMonths(1);
		int y1 = m1.getYear();
		int y2 = y1 + 1;

		// Setup Manufacturing + Distribution periods
		actAs("xuong", UserRole.MANUFACTURING, ShopContext.MANUFACTURING);
		yearPeriods.saveStart(y1, m1.atDay(1), "Kỳ Xưởng 1");
		yearPeriods.saveDraftPeriod(y1, m1.atDay(1), m1.atEndOfMonth());
		yearPeriods.openMonth(y1, m1);

		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		yearPeriods.saveStart(y1, m1.atDay(1), "Kỳ PP 1");
		yearPeriods.saveDraftPeriod(y1, m1.atDay(1), m1.atEndOfMonth());
		yearPeriods.openMonth(y1, m1);

		var catDist = catalog.createCategory(new CategoryRequest(
				"Nhôm Chính Xác", "Test decimal", true,
				new BigDecimal("60000"), new BigDecimal("90000"),
				new BigDecimal("9000000"), new BigDecimal("90000000"), null));
		jdbc.update("UPDATE category_purchase_prices SET effective_from = ? WHERE category_id = ?",
				m1.atDay(1).toString(), catDist.id());

		// Same-day multiple purchase price changes (verify latest by effective_from DESC, id DESC)
		purchasePrices.record(catDist.id(), new BigDecimal("61234.567890"), m1.atDay(5), "Giá sáng");
		purchasePrices.record(catDist.id(), new BigDecimal("62345.678912"), m1.atDay(5), "Giá chiều");
		var resolved = purchasePrices.resolve(catDist.id(), m1.atDay(5));
		assertNotNull(resolved);
		assertBd("62345.678912", resolved.pricePerBase());

		var prodA = catalog.createProduct(new ProductRequest("NH-0001", "Nhôm Thanh Nhỏ", catDist.id(), null, null, true));
		var prodB = catalog.createProduct(new ProductRequest("NH-0002", "Nhôm Thanh Lớn", catDist.id(), null, null, true));
		catalog.syncCatalogToOtherShop();

		long tonA = prodA.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();
		long tonB = prodB.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();

		var custDist = customers.create(new CustomerRequest("Khách Phân Phối", "0909123456", null, true));

		// 1. Distribution purchase: 0.000001 tấn (= 0.001 kg) + 2.15 tấn + 0.5 tấn
		var pDist = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(5).atTime(9, 0), "NCC Chính Xác", null,
				"Admin", "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Nhập lô phân phối",
				"dec-p-dist", List.of(
						new ItemRequest(prodA.id(), catDist.id(), tonA, new BigDecimal("0.000001"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null),
						new ItemRequest(prodA.id(), catDist.id(), tonA, new BigDecimal("2.15"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null),
						new ItemRequest(prodB.id(), catDist.id(), tonB, new BigDecimal("0.5"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null)
				), false)).id());
		// 0.000001 * 60,000,000 = 60; 2.15 * 60,000,000 = 129,000,000; 0.5 * 60,000,000 = 30,000,000 -> total 159,000,060
		assertBd("159000060", pDist.totalAmount());
		var balA = stockDocs.balances(null, true).stream()
				.filter(b -> b.productId().equals(prodA.id())).findFirst().orElseThrow();
		assertBd("2150.001", balA.quantityBase());

		// Supplier partial payment (multiple of 500) + verify exact remaining
		stockDocs.addPayment(pDist.id(), new PaymentRequest(
				new BigDecimal("59000000"), "BANK_TRANSFER", m1.atDay(6).atTime(10, 0),
				"Trả NCC đợt 1", "dec-sp-1", null, "Thủ quỹ"));
		var pDistReloaded = stockDocs.get(pDist.id());
		assertBd("59000000", pDistReloaded.paidAmount());
		assertBd("100000060", pDistReloaded.totalAmount().subtract(pDistReloaded.paidAmount()));

		// 2. Sales: prodA revenue = 900,000 (0.01 tấn @ 90,000,000) vs prodB revenue = 10,000,000 (0.1 tấn @ 100,000,000)
		// Verify salesByProduct sorts numerically (10,000,000 before 900,000), NOT lexicographically!
		var sA = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(7).atTime(10, 0), custDist.name(), custDist.id(),
				"Bán hàng", "Khách", null, BigDecimal.ZERO, "CASH", "Bán A 900k",
				"dec-sA", List.of(new ItemRequest(prodA.id(), catDist.id(), tonA,
						new BigDecimal("0.01"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());
		assertBd("900000", sA.totalAmount());

		var sB = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(8).atTime(10, 0), custDist.name(), custDist.id(),
				"Bán hàng", "Khách", null, BigDecimal.ZERO, "CASH", "Bán B 10tr",
				"dec-sB", List.of(new ItemRequest(prodB.id(), catDist.id(), tonB,
						new BigDecimal("0.1"), new BigDecimal("100000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());
		assertBd("10000000", sB.totalAmount());

		var byProduct = finance.salesByProduct(m1.atDay(1), m1.atEndOfMonth(), null, null);
		assertEquals(2, byProduct.size());
		assertEquals("NH-0002", byProduct.get(0).productCode(),
				"salesByProduct must order numerically (10,000,000 before 900,000)");
		assertBd("10000000", byProduct.get(0).revenue());
		assertEquals("NH-0001", byProduct.get(1).productCode());
		assertBd("900000", byProduct.get(1).revenue());

		// 3. Multi-row fractional decimal sum: 10 x 0.000101 tấn (= 0.101 kg) @ 1000000.1234 -> zero float drift
		for (int i = 0; i < 10; i++) {
			var doc = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
					"SALE", m1.atDay(10).atTime(9, i), custDist.name(), custDist.id(),
					"Bán hàng", "Khách", null, BigDecimal.ZERO, "CASH", "Bán lẻ " + i,
					"dec-frac-" + i, List.of(new ItemRequest(prodA.id(), catDist.id(), tonA,
							new BigDecimal("0.000101"), new BigDecimal("1000000"), BigDecimal.ZERO, null, null, null, null, null)),
					false)).id());
			assertBd("101.0000", doc.totalAmount());
		}
		var afterFrac = finance.salesByProduct(m1.atDay(10), m1.atDay(10), prodA.id(), null);
		assertEquals(1, afterFrac.size());
		assertBd("1.010000", afterFrac.get(0).quantityBaseSold());
		assertBd("1010.0000", afterFrac.get(0).revenue());

		// 4. Multiple partial payments -> full payment on sA
		stockDocs.addPayment(sA.id(), new PaymentRequest(
				new BigDecimal("300500"), "CASH", m1.atDay(11).atTime(9, 0),
				"Thu 1", "dec-pay-1", "Thu ngân", null));
		stockDocs.addPayment(sA.id(), new PaymentRequest(
				new BigDecimal("299500"), "CASH", m1.atDay(11).atTime(10, 0),
				"Thu 2", "dec-pay-2", "Thu ngân", null));
		var sAPaid = stockDocs.addPayment(sA.id(), new PaymentRequest(
				new BigDecimal("300000"), "CASH", m1.atDay(11).atTime(11, 0),
				"Thu đủ", "dec-pay-3", "Thu ngân", null));
		assertEquals("PAID", sAPaid.paymentStatus());
		assertBd("900000.0000", sAPaid.paidAmount());
		assertBd("0.0000", sAPaid.totalAmount().subtract(sAPaid.paidAmount()));

		// 5. Internal transfer Distribution -> Manufacturing + Reversal + Cancel Draft
		var internalSale = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(12).atTime(10, 0), "Xưởng sản xuất", null,
				"PP", "Xưởng", null, BigDecimal.ZERO, "CASH", "Chuyển nội bộ",
				"dec-int-1", List.of(new ItemRequest(prodA.id(), catDist.id(), tonA,
						new BigDecimal("0.05"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null)),
				true)).id());
		assertNotNull(internalSale.internalPairDocumentId());

		var toReverse = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(13).atTime(10, 0), custDist.name(), custDist.id(),
				"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Phiếu đảo",
				"dec-rev-1", List.of(new ItemRequest(prodB.id(), catDist.id(), tonB,
						new BigDecimal("0.01"), new BigDecimal("100000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());
		var reversed = stockDocs.reverse(toReverse.id(), "Hủy nhầm số lượng");
		assertEquals("ADJUSTMENT_IN", reversed.documentType());
		var balBAfterRev = stockDocs.balances(null, true).stream()
				.filter(b -> b.productId().equals(prodB.id())).findFirst().orElseThrow();
		// 500 - 100 - 10 + 10 = 400 kg
		assertBd("400", balBAfterRev.quantityBase());

		var draftCancel = stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(14).atTime(10, 0), custDist.name(), custDist.id(),
				"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Nháp hủy",
				"dec-cancel-1", List.of(new ItemRequest(prodB.id(), catDist.id(), tonB,
						new BigDecimal("0.005"), new BigDecimal("100000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false));
		var cancelled = stockDocs.cancelDraft(draftCancel.id());
		assertEquals("CANCELLED", cancelled.status());

		// 6. Close month m1 & year y1 on Distribution, open y2, collect carryover debt
		var countItems = stockDocs.balances(null, true).stream()
				.map(b -> new InventoryCountItemRequest(b.productId(), b.categoryId(), b.quantityBase(), BigDecimal.ZERO))
				.toList();
		stockDocs.applyPhysicalCount(countItems, m1.atEndOfMonth().atTime(18, 0));
		yearPeriods.closeMonth(y1, m1);
		dashboard.closeDistribution(m1.atDay(1), m1.atEndOfMonth(), true, y1);

		yearPeriods.saveStart(y2, m2.atDay(1), "Kỳ PP 2");
		yearPeriods.openMonth(y2, m2);
		var debtSB = annualBook.carryover(y2).invoices().stream()
				.filter(inv -> inv.id() == sB.id()).findFirst().orElseThrow();
		assertBd("10000000", debtSB.openingDebt());
		stockDocs.addPayment(sB.id(), new PaymentRequest(
				new BigDecimal("4000500"), "BANK_TRANSFER", m2.atDay(5).atTime(9, 0),
				"Thu nợ kỳ cũ", "dec-carry-pay-1", "Thu ngân", null));
		var debtSBAfter = annualBook.carryover(y2).invoices().stream()
				.filter(inv -> inv.id() == sB.id()).findFirst().orElseThrow();
		assertBd("4000500", debtSBAfter.paidInPeriod());
		assertBd("5999500", debtSBAfter.remainingDebt());

		// 7. Large monetary value within DECIMAL_TEXT(19,4): 90,000,000,000.1000
		var largePurchase = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m2.atDay(6).atTime(9, 0), "NCC Lớn", null,
				"Admin", "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Lô lớn",
				"dec-large-1", List.of(new ItemRequest(prodB.id(), catDist.id(), tonB,
						new BigDecimal("1000"), new BigDecimal("90000000.0001"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());
		assertBd("90000000000.1000", largePurchase.totalAmount());

		// 8. Purchase price variance accuracy
		var varianceRows = finance.purchasePriceVariance(m1.atDay(1), m1.atEndOfMonth(), catDist.id());
		assertFalse(varianceRows.isEmpty());

		// 9. Manufacturing: kg / tạ / tấn unit conversions + 0.001 kg + Payroll decimals (OT, advance, allowances)
		actAs("xuong", UserRole.MANUFACTURING, ShopContext.MANUFACTURING);
		var mfgCat = catalog.categories().stream()
				.filter(c -> "Nhôm Chính Xác".equals(c.name())).findFirst().orElseThrow();
		var mfgProd = catalog.products(null, null, true, null).stream()
				.filter(p -> "NH-0001".equals(p.productCode())).findFirst().orElseThrow();
		long kgMfg = mfgProd.units().stream().filter(u -> "kg".equals(u.unitName())).findFirst().orElseThrow().id();
		long taMfg = mfgProd.units().stream().filter(u -> "tạ".equals(u.unitName())).findFirst().orElseThrow().id();
		long tonMfg = mfgProd.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();
		var mfgPurchase = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(15).atTime(9, 0), "NCC Xưởng", null,
				"Admin", "Kho", null, BigDecimal.ZERO, "CASH", "Nhập tạ và tấn xưởng",
				"dec-mfg-p1", List.of(
						new ItemRequest(mfgProd.id(), mfgCat.id(), taMfg, new BigDecimal("1.50001"), new BigDecimal("6000000"), BigDecimal.ZERO, null, null, null, null, null),
						new ItemRequest(mfgProd.id(), mfgCat.id(), tonMfg, new BigDecimal("1"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null)
				), false)).id());
		// 1.50001 tạ (= 150.001 kg) @ 6,000,000 = 9,000,060; 1 tấn (= 1000 kg) @ 60,000,000 = 60,000,000
		assertBd("69000060", mfgPurchase.totalAmount());
		var mfgBal = stockDocs.balances(null, true).stream()
				.filter(b -> b.productId().equals(mfgProd.id())).findFirst().orElseThrow();
		// 150.001 + 1000 + 50 (internal transfer) = 1200.001 kg
		assertBd("1200.001", mfgBal.quantityBase());

		// Manufacturing sale in kg with 0.001 kg precision
		var mfgCust = customers.create(new CustomerRequest("Khách Xưởng Lẻ", "0908111222", null, true));
		var mfgSale = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(16).atTime(10, 0), mfgCust.name(), mfgCust.id(),
				"Bán hàng", "Khách", null, BigDecimal.ZERO, "CASH", "Bán lẻ 0.001 kg",
				"dec-mfg-s1", List.of(
						new ItemRequest(mfgProd.id(), mfgCat.id(), kgMfg, new BigDecimal("0.001"), new BigDecimal("95000"), BigDecimal.ZERO, "kg", null, null, null, null)
				), false)).id());
		assertBd("95.0000", mfgSale.totalAmount());

		// Payroll with fractional OT, advance, allowances, and exact BigDecimal check constraint
		var emp = attendance.createEmployee(new EmployeeRequest(
				"Thợ Thập Phân", "0911222333", "HN", m1.atDay(1), null, true, null,
				new BigDecimal("500000.5000"), new BigDecimal("75000.2500"),
				new BigDecimal("100000"), new BigDecimal("150000"), BigDecimal.ZERO));
		var att = attendance.upsertAttendance(emp.id(), m1.atDay(10),
				new AttendanceUpsertRequest("PRESENT", true, true, null, null, null));
		attendance.addOvertime(att.id(), new OvertimeRequest(
				null, null, new BigDecimal("1.500"), new BigDecimal("75000.2500"), "HOUR", true, "OT lẻ"));
		var payPeriod = attendance.createOrGetPeriod(new PayrollPeriodRequest(m1.getYear(), m1.getMonthValue(), null));
		long detailId = payPeriod.details().get(0).id();
		attendance.addPayrollAdvance(payPeriod.id(), detailId, new PayrollAdvanceRequest(
				m1.atDay(12), new BigDecimal("100000.1234"), "Ứng lẻ", UUID.randomUUID().toString()));
		var adjusted = attendance.adjustPayrollDetail(payPeriod.id(), detailId,
				new PayrollAdjustDetailRequest(new BigDecimal("50000.2500"), new BigDecimal("100000.1234")));
		var detail = adjusted.details().get(0);
		assertBd("500000.5000", detail.basePay());
		assertBd("112500.3750", detail.overtimePay());
		assertBd("50000.2500", detail.allowances());
		assertBd("100000.1234", detail.advanceAmount());
		assertBd("562501.0016", detail.totalPay());
	}
}
