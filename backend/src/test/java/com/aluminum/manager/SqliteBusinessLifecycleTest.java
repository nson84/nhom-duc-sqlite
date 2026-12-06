package com.aluminum.manager;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.attendance.AttendanceDtos.*;
import com.aluminum.manager.attendance.AttendanceService;
import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.backup.BackupService;
import com.aluminum.manager.backup.StagedRestoreService;
import com.aluminum.manager.backup.TestSecretProtectorConfiguration;
import com.aluminum.manager.catalog.CatalogDtos.*;
import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.catalog.PurchasePriceService;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.customer.CustomerDtos.*;
import com.aluminum.manager.customer.CustomerService;
import com.aluminum.manager.dashboard.DashboardService;
import com.aluminum.manager.dashboard.InventoryCarryoverService;
import com.aluminum.manager.dashboard.MonthlyBookController;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.factory.FactoryDtos.*;
import com.aluminum.manager.factory.FactoryService;
import com.aluminum.manager.factory.FactoryLayerAllocator;
import com.aluminum.manager.finance.AnnualBookService;
import com.aluminum.manager.finance.FinanceDtos.*;
import com.aluminum.manager.finance.FinanceService;
import com.aluminum.manager.inventory.StockController;
import com.aluminum.manager.inventory.SupplierController;
import com.aluminum.manager.inventory.StockDocumentService;
import com.aluminum.manager.inventory.StockDtos.*;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.system.BankReceivingAccountDtos.BankAccountRequest;
import com.aluminum.manager.system.BankReceivingAccountService;
import com.aluminum.manager.system.SettingsService;
import com.aluminum.manager.system.ShopSettings;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@org.springframework.context.annotation.Import(TestSecretProtectorConfiguration.class)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SqliteBusinessLifecycleTest {

    @Test
    @org.springframework.transaction.annotation.Transactional
    void serviceChargeEntersReceivableAndIsPaidWithGoods() {
        actAs("xuong",UserRole.MANUFACTURING,ShopContext.MANUFACTURING);
        long id=customers.create(new CustomerRequest("Khách dịch vụ thử",null,null,true)).id();
        LocalDate day=LocalDate.now().minusYears(5);
        jdbc.update("INSERT INTO stock_documents(shop_id,document_code,document_type,status,document_date,customer_id,total_amount,subtotal) SELECT shop_id,'SERVICE-SALE','SALE','CONFIRMED',?,id,'5000000','5000000' FROM customers WHERE id=?",
                com.aluminum.manager.common.SqlDialect.bindDateTime(day.atStartOfDay()),id);
        var charge=new CustomerService.ServiceChargeInput(UUID.randomUUID(),day,2000000,"Sửa cổng");
        customers.addServiceCharge(id,charge);
        customers.addServiceCharge(id,charge);
        assertEquals(1,customers.serviceCharges(id).size());
        assertEquals(2000000L,customers.get(id,day,day).serviceCharges().longValueExact());
        assertEquals(7000000L,customers.get(id,day,day).outstandingDebt().longValueExact());
        assertEquals(0L,customers.get(id,day,day).receivedAmount().longValueExact());
        customers.receive(id,new CustomerService.ReceiptInput(UUID.randomUUID(),day,new BigDecimal("7000000"),"CASH",null,"Khách","Hải"));
        assertEquals(0L,customers.get(id,day,day).outstandingDebt().longValueExact());
        assertEquals(7000000L,customers.get(id,day,day).receivedAmount().longValueExact());
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void offsetReducesDebtWithoutCreatingCashAndCanBeVoided() {
        actAs("xuong",UserRole.MANUFACTURING,ShopContext.MANUFACTURING);
        var customer=customers.create(new CustomerRequest("Offset customer",null,null,true));
        long shop=jdbc.queryForObject("SELECT shop_id FROM customers WHERE id=?",Long.class,customer.id());
        long supplier=jdbc.queryForObject("INSERT INTO suppliers(shop_id,name,name_key) VALUES(?,'Offset supplier','offset supplier') RETURNING id",Long.class,shop);
        LocalDate day=LocalDate.now().minusYears(5);
        String timestamp=com.aluminum.manager.common.SqlDialect.bindDateTime(day.atStartOfDay());
        jdbc.update("INSERT INTO stock_documents(shop_id,document_code,document_type,status,document_date,customer_id,total_amount) VALUES(?,'OFFSET-SALE','SALE','CONFIRMED',?,?,'176130000')",shop,timestamp,customer.id());
        long purchase=jdbc.queryForObject("INSERT INTO stock_documents(shop_id,document_code,document_type,status,document_date,supplier_id,total_amount) VALUES(?,'OFFSET-PURCHASE','PURCHASE','CONFIRMED',?,?,'67210000') RETURNING id",Long.class,shop,timestamp,supplier);
        var input=new CustomerService.OffsetInput(UUID.randomUUID(),purchase,supplier,day,day,day,67210000);
        int cashBefore=jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions",Integer.class);
        customers.offset(customer.id(),input);
        customers.offset(customer.id(),input);
        assertEquals(1,customers.offsets(customer.id()).size());
        assertEquals(108920000L,customers.get(customer.id()).outstandingDebt().longValueExact());
        assertEquals(cashBefore,jdbc.queryForObject("SELECT COUNT(*) FROM financial_transactions",Integer.class));
        customers.voidOffset(customer.id(),input.requestId().toString(),"Test");
        assertEquals(176130000L,customers.get(customer.id()).outstandingDebt().longValueExact());
    }

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("lifecycle.sqlite").toString());
		registry.add("aluminum.bootstrap.dev-password", () -> "dev-pass-12345");
		registry.add("aluminum.bootstrap.credential-directory", () -> tempDir.resolve("creds").toString());
		registry.add("aluminum.desktop-backup.token-dir", () -> tempDir.resolve("tokens").toString());
		registry.add("aluminum.backup.recovery-key-path", () -> tempDir.resolve("recovery.bin").toString());
		registry.add("aluminum.backup.r2-config-path", () -> tempDir.resolve("r2.properties").toString());
		registry.add("aluminum.restore.staging-dir", () -> tempDir.resolve("staging").toString());
		registry.add("aluminum.jwt.secret", () -> "0123456789abcdef0123456789abcdef0123456789abcdef");
		registry.add("aluminum.backup.scheduled-enabled", () -> "false");
		registry.add("spring.task.execution.pool.allow-core-thread-timeout", () -> "true");
		registry.add("spring.task.execution.pool.keep-alive", () -> "1s");
	}

	@Autowired private JdbcTemplate jdbc;
	@Autowired private YearEndBalanceService yearPeriods;
	@Autowired private CatalogService catalog;
	@Autowired private PurchasePriceService purchasePrices;
	@Autowired private CustomerService customers;
	@Autowired private StockDocumentService stockDocs;
	@Autowired private StockController stockController;
	@Autowired private SupplierController suppliers;
	@Autowired private MonthlyBookController monthlyBook;
	@Autowired private DashboardService dashboard;
	@Autowired private InventoryCarryoverService carryover;
	@Autowired private FactoryService factory;
	@Autowired private AttendanceService attendance;
	@Autowired private FinanceService finance;
	@Autowired private AnnualBookService annualBook;
	@Autowired private BankReceivingAccountService bankAccounts;
	@Autowired private SettingsService settings;
	@Autowired private BackupService backups;
	@Autowired private StagedRestoreService stagedRestore;

	@AfterEach
	void clearContexts() {
		SecurityContextHolder.clearContext();
		ShopContext.clear();
	}

    @Test
    void excessiveSettlementDiscountRollsBackReceipt() {
        actAs("xuong",UserRole.MANUFACTURING,ShopContext.MANUFACTURING);
        long id=customers.create(new CustomerRequest("Discount limit test",null,null,true)).id();
        LocalDate day=LocalDate.now().minusDays(5);
        var input=new CustomerService.ReceiptInput(UUID.randomUUID(),day,new BigDecimal("96500000"),"CASH",null,"Hiếu","Hải",146000L,day,day);
        assertThrows(BusinessException.class,()->customers.receive(id,input));
        assertTrue(customers.receipts(id).isEmpty());
        assertEquals(0L,customers.get(id).outstandingDebt().longValueExact());
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void settlementDiscountKeepsCashSeparateAndRetriesOnce() {
        actAs("xuong",UserRole.MANUFACTURING,ShopContext.MANUFACTURING);
        long id=customers.create(new CustomerRequest("Discount test",null,null,true)).id();
        LocalDate day=LocalDate.now().minusDays(2);
        jdbc.update("INSERT INTO stock_documents(shop_id,document_code,document_type,status,document_date,customer_id,total_amount) VALUES(?, 'DISCOUNT-TEST','SALE','CONFIRMED',?,?,'96646000')",jdbc.queryForObject("SELECT shop_id FROM customers WHERE id=?",Long.class,id),com.aluminum.manager.common.SqlDialect.bindDateTime(day.atStartOfDay()),id);
        var input=new CustomerService.ReceiptInput(UUID.randomUUID(),day.plusDays(1),new BigDecimal("96500000"),"TRANSFER",null,"Hiếu","Hải",146000L,day,day);
        assertEquals(96646000L,customers.settlementBalance(id,day,day,null).longValueExact());
        BigDecimal priorRevenue = finance.profitReport(day,day.plusDays(1)).revenue();
        String code=customers.receive(id,input);
        assertEquals(146000L,priorRevenue.subtract(finance.profitReport(day,day.plusDays(1)).revenue()).longValueExact());
        assertEquals(code,customers.receive(id,input));
        assertEquals(1,customers.receipts(id).size());
        assertThrows(BusinessException.class,()->customers.settlementBalance(id,day.minusDays(1),day,null));
        assertEquals(0L,customers.settlementBalance(id,day,day,null).longValueExact());
        assertEquals(0L,customers.get(id).outstandingDebt().longValueExact());
        assertEquals(96500000L,customers.get(id).receivedAmount().longValueExact());
        customers.updateReceipt(id,code,new CustomerService.ReceiptInput(UUID.randomUUID(),day.plusDays(1),input.amount(),"TRANSFER",null,"Hiếu","Hải"));
        assertEquals(146000L,customers.get(id).outstandingDebt().longValueExact());
        customers.updateReceipt(id,code,input);
        jdbc.update("UPDATE financial_transactions SET status='VOID' WHERE transaction_code=?",code);
        assertEquals(96646000L,customers.get(id).outstandingDebt().longValueExact());
        assertEquals(0L,customers.get(id).receivedAmount().longValueExact());
        assertEquals(0,priorRevenue.compareTo(finance.profitReport(day,day.plusDays(1)).revenue()));
    }

	@Test
	@org.springframework.transaction.annotation.Transactional
	void paperDebtConsumesOnlyUnallocatedCashAndPreservesHistory() {
		actAs("xuong",UserRole.MANUFACTURING,ShopContext.MANUFACTURING);
		long id=customers.create(new CustomerRequest("Khách đối chiếu",null,null,true)).id();
		LocalDate date=LocalDate.now().minusDays(2);
		jdbc.update("INSERT INTO stock_documents(document_code,document_type,status,document_date,customer_id,total_amount) VALUES('PAPER-TEST','SALE','CONFIRMED',?,?,'68541000')",date.atStartOfDay().toString().replace('T',' '),id);
		customers.receive(id,new CustomerService.ReceiptInput(UUID.randomUUID(),date,new BigDecimal("100000000"),"TRANSFER",null,"Khách","Hải"));
		LocalDate today=date.plusDays(2);
		LocalDate paperDate=date.minusYears(10);
		jdbc.update("INSERT INTO shop_month_periods(shop_id,month_start,period_year,closed_at) VALUES(1,?,?,CURRENT_TIMESTAMP) ON CONFLICT(shop_id,month_start,period_year) DO UPDATE SET closed_at=CURRENT_TIMESTAMP", today.withDayOfMonth(1).toString(),today.getYear());
		customers.recordPaper(id,new CustomerService.PaperInput("PENDING",date,null,null,null,null,0L));
		assertTrue(customers.paperEntries(id,date).isEmpty());
		assertTrue(customers.list("Khách đối chiếu",true,null,today).get(0).paperPending());
		long pending=customers.paperEntries(id,today).get(0).id();
		customers.recordPaper(id,new CustomerService.PaperInput("OPEN",today,120000000L,paperDate,null,null,pending));
		assertFalse(customers.list("Khách đối chiếu",true,null,today).get(0).paperPending());
		long opening=customers.paperEntries(id,today).get(1).id();
		assertEquals(-31459000L,customers.get(id,null,date).outstandingDebt().longValueExact());
		assertEquals(88541000L,customers.get(id,null,today).outstandingDebt().longValueExact());
		var edit=new CustomerService.PaperInput("EDIT",today,110000000L,paperDate,null,null,opening);
		customers.recordPaper(id,edit);
		assertThrows(BusinessException.class,()->customers.recordPaper(id,edit));
		assertEquals(78541000L,customers.get(id,null,today).outstandingDebt().longValueExact());
		long edited=customers.paperEntries(id,today).get(2).id();
		customers.recordPaper(id,new CustomerService.PaperInput("DELETE",today,null,null,null,null,edited));
		var account=customers.get(id,null,today);
		assertEquals(-31459000L,account.outstandingDebt().longValueExact());
		assertEquals(68541000L,account.totalSales().longValueExact());
		assertEquals(100000000L,account.receivedAmount().longValueExact());
		assertEquals(1,customers.receipts(id).size());
	}

	private void actAs(String username, UserRole role, String shopCode) {
		Long userId = jdbc.queryForObject("SELECT id FROM admin_users WHERE username = ?", Long.class, username);
		var actor = new AuthenticatedAdmin(userId, username, false, role, shopCode);
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(actor, null, List.of()));
		if (shopCode != null) {
			ShopContext.set(shopCode);
		} else {
			ShopContext.clear();
		}
	}

	private static void assertBd(String expected, BigDecimal actual) {
		assertNotNull(actual, "Expected " + expected + " but was null");
		assertEquals(0, new BigDecimal(expected).compareTo(actual),
				() -> "Expected " + expected + " but was " + actual.toPlainString());
	}

	@Test
	@Order(1)
	void manufacturingFullLifecyclePayrollAndFactoryClose() {
		actAs("xuong", UserRole.MANUFACTURING, ShopContext.MANUFACTURING);

		// Bank receiving accounts CRUD
		var bank1 = bankAccounts.create(new BankAccountRequest(
				"VCB Xưởng", "970436", "0011001234567", "Nguyen Van A", null, true));
		var bank2 = bankAccounts.create(new BankAccountRequest(
				"TCB Phụ", "970407", "1903007654321", "Nguyen Van B", null, false));
		assertTrue(bank1.isDefault());
		assertEquals(bank2.id(), bankAccounts.setDefault(bank2.id()).id());
		assertEquals("TCB Đổi Tên", bankAccounts.update(bank2.id(), new BankAccountRequest(
				"TCB Đổi Tên", "970407", "1903007654321", "Nguyen Van B", null, true)).label());
		bankAccounts.delete(bank2.id());
		assertEquals(bank1.id(), bankAccounts.getDefault().id());

		// Period y1 spans the two preceding completed months (m1..m2) so y2 opens the current month (mNow)
		YearMonth mNow = YearMonth.now();
		YearMonth m1 = mNow.minusMonths(2);
		YearMonth m2 = mNow.minusMonths(1);
		int y1 = m1.getYear();
		int y2 = y1 + 1;
		LocalDate periodFrom = m1.atDay(1);
		LocalDate periodTo = m2.atEndOfMonth();

		yearPeriods.saveStart(y1, periodFrom, "Kỳ " + y1 + " Xưởng");
		yearPeriods.saveDraftPeriod(y1, periodFrom, periodTo);
		yearPeriods.openMonth(y1, m1);

		// Catalog & customer
		var cat = catalog.createCategory(new CategoryRequest(
				"Nhôm Đúc Xưởng", "Loại xưởng", true,
				new BigDecimal("60000"), new BigDecimal("95000"),
				new BigDecimal("9500000"), new BigDecimal("95000000"), null));
		jdbc.update("UPDATE category_purchase_prices SET effective_from = ? WHERE category_id = ?", periodFrom.toString(), cat.id());
		purchasePrices.record(cat.id(), new BigDecimal("61000"), LocalDate.now().plusDays(1), "Giá dự kiến");
		var prod = catalog.createProduct(new ProductRequest(null, "Cổng Nhôm Đúc", cat.id(), null, null, true));
		long kgUnitId = prod.units().stream().filter(u -> "kg".equals(u.unitName())).findFirst().orElseThrow().id();
		long tonUnitId = prod.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();

		var cust = customers.create(new CustomerRequest("Công ty An Khang", "0912345678", "Khách xưởng", true));
		customers.update(cust.id(), new CustomerRequest("Công ty An Khang", "0912345679", "Khách quen", true));
		// Verify SQLite UNIQUE constraint translates to DuplicateKeyException -> BusinessException
		assertThrows(BusinessException.class, () -> customers.create(
				new CustomerRequest("Công ty An Khang", "0999999999", "Trùng tên", true)));
		assertEquals(cust.id(), customers.findIdByNameInCurrentShop("CÔNG TY AN KHANG"));
		assertEquals(cust.id(), customers.findIdByNameInCurrentShop("CONG TY AN KHANG"));
		assertThrows(BusinessException.class, () -> customers.create(
				new CustomerRequest("CÔNG TY AN KHANG", "0999999999", "Trùng tên", true)));

		// Purchase 1 tấn = 1,000 kg @ 60,000,000/tấn = 60,000,000
		var purchaseDraft = stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(5).atTime(9, 0), "NCC Nhôm Bắc", null,
				"Admin", "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Nhập lô 1",
				"mfg-p1", List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("1"), new BigDecimal("60000000"), BigDecimal.ZERO,
						null, null, null, null, null)), false));
		var purchase = stockDocs.confirm(purchaseDraft.id());
		assertEquals("CONFIRMED", purchase.status());
		assertBd("60000000", purchase.totalAmount());
		stockDocs.addPayment(purchase.id(), new PaymentRequest(
				new BigDecimal("40000000"), "BANK_TRANSFER", m1.atDay(6).atTime(10, 0),
				"Trả đợt 1", "mfg-pp1", null, "Thủ quỹ"));

		// Sale 400 kg @ 95,000 = 38,000,000
		long purchaseItemId = purchase.items().get(0).id();
		var saleDraft = stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(15).atTime(14, 0), cust.name(), cust.id(),
				"Bán hàng", "Khách", null, BigDecimal.ZERO, "CASH", "Giao lô 1",
				"mfg-s1", List.of(new ItemRequest(prod.id(), cat.id(), kgUnitId,
						new BigDecimal("400"), new BigDecimal("95000"), BigDecimal.ZERO,
						"kg", null, null, null, null)), false));
		var sale = stockDocs.confirm(saleDraft.id());
		assertBd("38000000", sale.totalAmount());

		// Factory purchase/sale reference cost tracking
		assertFalse(factory.purchaseCosts().isEmpty());
		jdbc.update("UPDATE stock_document_items SET quantity_base = ?, line_total = ? WHERE id = ?",
				"300.000000", "100000.0000", purchaseItemId);
		try {
			var layer = factory.purchaseCosts().stream().filter(row -> row.purchaseItemId() == purchaseItemId)
					.findFirst().orElseThrow();
			var allocated = FactoryLayerAllocator.allocate(new BigDecimal("200"), List.of(new RawLayerDto(
					layer.purchaseItemId(), layer.documentCode(), layer.documentDate(), layer.quantityKg(),
					layer.costPerKg(), new BigDecimal("100000.0000"))));
			assertBd("66666.6667", allocated.get(0).valueAmount());
		} finally {
			jdbc.update("UPDATE stock_document_items SET quantity_base = ?, line_total = ? WHERE id = ?",
					"1000.000000", "60000000.0000", purchaseItemId);
		}
		var saleCostBefore = factory.saleCosts(y1, cat.id(), null);
		assertEquals(1, saleCostBefore.rows().size());
		var saleCostAttached = factory.attachSaleCost(sale.items().get(0).id(), purchaseItemId);
		assertBd("24000000", saleCostAttached.referenceValue());

		// Sale payment + idempotent retry + editPaymentDate + customer reminder
		var paidSale = stockDocs.addPayment(sale.id(), new PaymentRequest(
				new BigDecimal("20000000"), "CASH", m1.atDay(20).atTime(11, 0),
				"Thu đợt 1", "mfg-sp1", "Thu ngân", null));
		var paidRetry = stockDocs.addPayment(sale.id(), new PaymentRequest(
				new BigDecimal("20000000"), "CASH", m1.atDay(20).atTime(11, 0),
				"Thu đợt 1", "mfg-sp1", "Thu ngân", null));
		assertEquals(paidSale.payments().size(), paidRetry.payments().size());
		stockDocs.editPaymentDate(sale.id(), paidSale.payments().get(0).id(), m1.atDay(21));

		var rem = customers.createReminder(cust.id(), new ReminderRequest(
				m2.atDay(1), sale.id(), "Nhắc thanh toán còn lại"));
		assertFalse(customers.dueReminders().isEmpty());
		customers.markReminderDone(cust.id(), rem.id(), true);
		assertBd("18000000", customers.get(cust.id()).outstandingDebt());
		assertEquals(1, customers.documents(cust.id(), "OPEN").size());

		// Attendance + Holidays (test SQLite ON CONFLICT (idempotency_key) DO UPDATE + VOID) + Payroll m1
		var emp = attendance.createEmployee(new EmployeeRequest(
				"Trần Văn Thợ", "0988111222", "Hà Nội", periodFrom, null, true, "Thợ chính",
				new BigDecimal("500000"), new BigDecimal("80000"), new BigDecimal("100000"),
				new BigDecimal("120000"), new BigDecimal("300000")));
		attendance.addPayRate(emp.id(), new PayRateRequest(
				m2.atDay(1), null, new BigDecimal("550000"), new BigDecimal("8"),
				new BigDecimal("85000"), new BigDecimal("105000"), new BigDecimal("125000"), new BigDecimal("320000")));
		attendance.savePolicy(new AttendancePolicyRequest(
				periodFrom, LocalTime.of(7, 30), LocalTime.of(17, 0),
				90, 10, 10, 15, new BigDecimal("4"), new BigDecimal("1"), new BigDecimal("0.5"), false, "Chính sách 2025"));

		// Holiday in m1 with paid dayPay (bonus payout with NOW() is tested in current open month mNow below)
		var holidayM1 = attendance.saveHoliday(null, new HolidayRequest(
				m1.atDay(1), "Ngày Lễ M1", "NATIONAL_HOLIDAY", true, "Lễ có lương",
				new BigDecimal("500000"), BigDecimal.ZERO, List.of()));
		assertEquals("NATIONAL_HOLIDAY", holidayM1.holidayType());

		// Attendance days, bulkUpsert, overtime (HOUR + SESSION), bonus
		var day1 = attendance.upsertAttendance(emp.id(), m1.atDay(2), new AttendanceUpsertRequest(
				"PRESENT", true, true,
				m1.atDay(2).atTime(7, 30), m1.atDay(2).atTime(17, 0), "Đủ công"));
		var dayWithOt = attendance.addOvertime(day1.id(), new OvertimeRequest(
				m1.atDay(2).atTime(17, 30), m1.atDay(2).atTime(19, 30),
				new BigDecimal("2"), new BigDecimal("80000"), "HOUR", true, "Tăng ca tối"));
		long otId = dayWithOt.overtimes().get(0).id();
		attendance.updateOvertime(otId, new OvertimeRequest(
				m1.atDay(2).atTime(17, 30), m1.atDay(2).atTime(20, 0),
				new BigDecimal("2.5"), new BigDecimal("80000"), "HOUR", true, "Tăng ca 2.5h"));
		attendance.addOvertime(day1.id(), new OvertimeRequest(
				null, null, new BigDecimal("1"), new BigDecimal("300000"), "SESSION", true, "1 buổi đêm"));
		attendance.saveBonus(day1.id(), new AttendanceBonusRequest(new BigDecimal("100000"), "Thưởng năng suất"));

		attendance.bulkUpsert(new BulkAttendanceRequest(List.of(
				new BulkAttendanceItem(emp.id(), m1.atDay(3), "PRESENT",
						m1.atDay(3).atTime(7, 30), m1.atDay(3).atTime(17, 0), "Chấm công hàng loạt"))));
		assertNotNull(attendance.monthlyBoard(m1.getYear(), m1.getMonthValue()));

		// Payroll m1: create -> calculate -> advance (+retry) -> adjust -> close -> reopen -> close
		var pM1 = attendance.createOrGetPeriod(new PayrollPeriodRequest(m1.getYear(), m1.getMonthValue(), "Lương M1"));
		pM1 = attendance.calculatePayroll(pM1.id());
		assertEquals(1, pM1.details().size());
		long m1DetailId = pM1.details().get(0).id();
		var advReq = new PayrollAdvanceRequest(
				m1.atDay(15), new BigDecimal("200000"), "Ứng giữa tháng", "adv-m1-1");
		pM1 = attendance.addPayrollAdvance(pM1.id(), m1DetailId, advReq);
		pM1 = attendance.addPayrollAdvance(pM1.id(), m1DetailId, advReq);
		assertEquals(1, pM1.details().get(0).advances().size());
		pM1 = attendance.adjustPayrollDetail(pM1.id(), m1DetailId,
				new PayrollAdjustDetailRequest(new BigDecimal("150000"), new BigDecimal("200000")));
		pM1 = attendance.closePeriod(pM1.id());
		assertEquals("CLOSED", pM1.status());
		pM1 = attendance.reopenPeriod(pM1.id(), "Kiểm tra lại");
		assertEquals("OPEN", pM1.status());
		pM1 = attendance.closePeriod(pM1.id());
		assertEquals("CLOSED", pM1.status());

		// Close m1 -> Open m2
		assertTrue(yearPeriods.closeMonth(y1, m1));
		yearPeriods.openMonth(y1, m2);

		// Scrap sales in m2: create, pay, create second & void
		var scrap1 = factory.createScrapSale(new ScrapSaleRequest(
				m2.atDay(5).atTime(15, 0), "Vựa Phế Liệu Minh", "Kho Xưởng",
				new BigDecimal("50"), new BigDecimal("30000"), "Bán vụn tháng 2", "scrap-1"));
		assertBd("1500000", scrap1.totalAmount());
		var scrapPaid = factory.payScrap(scrap1.id(), new ScrapPaymentRequest(
				m2.atDay(6).atTime(9, 0), new BigDecimal("1500000"), "CASH", "Thu ngân", "scrap-p1"));
		assertBd("1500000", scrapPaid.paidAmount());

		var scrap2 = factory.createScrapSale(new ScrapSaleRequest(
				m2.atDay(7).atTime(15, 0), "Vựa Nhầm", "Kho Xưởng",
				new BigDecimal("10"), new BigDecimal("25000"), "Nhập nhầm", "scrap-2"));
		assertEquals("VOID", factory.voidScrap(scrap2.id(), "Nhập sai khối lượng").status());

		// Payroll m2
		attendance.upsertAttendance(emp.id(), m2.atDay(10), new AttendanceUpsertRequest(
				"PRESENT", true, true, null, null, "Làm M2"));
		var pM2 = attendance.createOrGetPeriod(new PayrollPeriodRequest(m2.getYear(), m2.getMonthValue(), "Lương M2"));
		pM2 = attendance.calculatePayroll(pM2.id());
		pM2 = attendance.closePeriod(pM2.id());
		assertEquals("CLOSED", pM2.status());

		// Manual expense in m2
		var exp = finance.createTransaction(new CreateTransactionRequest(
				m2.atDay(12).atTime(10, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("500000"), "Tiền điện xưởng", "Quản lý", "mfg-exp-1", false));
		assertEquals("CONFIRMED", exp.status());

		// Close m2 & close Factory year y1
		assertTrue(yearPeriods.closeMonth(y1, m2));

		var closedCount = factory.saveInventory(y1, new InventorySaveRequest(
				new YearCountRequest(
						periodFrom, periodTo,
						BigDecimal.ZERO, BigDecimal.ZERO,
						new BigDecimal("500"), BigDecimal.ZERO,
						new BigDecimal("20"), new BigDecimal("600000"),
						BigDecimal.ZERO, BigDecimal.ZERO,
						BigDecimal.ZERO, BigDecimal.ZERO, "Kiểm kê cuối kỳ"),
				List.of(new RawCountInput(cat.id(), new BigDecimal("500"), new BigDecimal("60000")))), true);
		var savedRaw = factory.rawCounts(y1).stream().filter(row -> row.categoryId() == cat.id()).findFirst().orElseThrow();
		assertBd("60000", savedRaw.unitPricePerKg());
		assertTrue(savedRaw.layers().isEmpty());
		assertEquals("CLOSED", closedCount.status());
		assertBd("500", closedCount.rawKg());
		assertBd("30000000", closedCount.rawValue());

		// Verify Factory reports (including SQLite GROUP_CONCAT in settlement!)
		var yearRep = factory.yearReport(y1);
		assertEquals("CLOSED", yearRep.countStatus());
		assertBd("1000", yearRep.purchasedKg());
		assertBd("400", yearRep.finishedSoldKg());
		assertBd("50", yearRep.scrapSoldKg());
		assertBd("520", yearRep.closingKg());
		assertBd("30", yearRep.estimatedLossKg());
		assertBd("38000000", yearRep.finishedRevenue());
		assertBd("1500000", yearRep.scrapRevenue());

		var custYear = factory.customerYear(cust.id(), y1);
		assertBd("38000000", custYear.revenue());
		assertBd("20000000", custYear.paidAmount());
		assertBd("18000000", custYear.outstandingAmount());

		var settlement = factory.settlement(y1, null, null);
		assertEquals(1, settlement.customers().size());
		assertTrue(settlement.customers().get(0).invoices().get(0).products().contains("Cổng Nhôm Đúc"));
		assertBd("18000000", settlement.totalClosingDebt());
		assertBd("20000000", settlement.supplier().closingDebt());

		// Finance, Dashboard & Annual Book for Manufacturing
		assertNotNull(dashboard.summary(periodFrom, periodTo));
		assertFalse(finance.payrollReport(m1.getYear()).isEmpty());
		assertFalse(finance.inventoryReport(periodFrom, periodTo, null).isEmpty());
		assertNotNull(finance.summary(periodFrom, periodTo));
		assertNotNull(finance.profitReport(periodFrom, periodTo));
		assertTrue(finance.exportCsv("payroll", periodFrom, periodTo, null, null, m1.getYear())
				.contains("CLOSED"));

		var book = annualBook.book(y1, ShopContext.MANUFACTURING);
		assertEquals(y1, book.year());
		assertEquals(1, book.sales().size());
		assertEquals(1, book.purchases().size());

		// Start y2 at mNow.atDay(1) -> verify carryover, payPeriod (uses current clock!), and live rollCall/unlock
		yearPeriods.saveStart(y2, mNow.atDay(1), "Kỳ " + y2 + " Xưởng");
		yearPeriods.openMonth(y2, mNow);
		var mfgCarryover = carryover.get(y2, null);
		assertTrue(mfgCarryover.available());
		assertEquals("YEAR", mfgCarryover.source());
		assertBd("500", mfgCarryover.totalRawKg());
		assertEquals(2, annualBook.carryover(y2).invoices().size()); // unpaid sale + unpaid purchase

		pM1 = attendance.payPeriod(pM1.id(), new PayPayrollRequest(
				new BigDecimal("1000000"), "Chi lương M1", "pay-m1-1"));
		assertTrue(pM1.paidAmount().compareTo(BigDecimal.ZERO) > 0);
		attendance.saveRollCall(new RollCallRequest(
				LocalDate.now(), List.of(new RollCallItem(emp.id(), true, true, new BigDecimal("1")))));
		attendance.unlockRollCall(LocalDate.now());

		// Holiday bonus in current open month mNow: tick -> untick (VOID) -> re-tick (ON CONFLICT idempotency_key DO UPDATE)
		var holidayNow = attendance.saveHoliday(null, new HolidayRequest(
				LocalDate.now(), "Thưởng Lễ Hiện Tại", "NATIONAL_HOLIDAY", true, "Thưởng lễ",
				BigDecimal.ZERO, new BigDecimal("300000"), List.of(emp.id())));
		assertEquals(List.of(emp.id()), holidayNow.receivedEmployeeIds());
		attendance.saveHoliday(holidayNow.id(), new HolidayRequest(
				LocalDate.now(), "Thưởng Lễ Hiện Tại", "NATIONAL_HOLIDAY", true, "Bỏ tích tạm",
				BigDecimal.ZERO, new BigDecimal("300000"), List.of()));
		var holidayReticked = attendance.saveHoliday(holidayNow.id(), new HolidayRequest(
				LocalDate.now(), "Thưởng Lễ Hiện Tại", "NATIONAL_HOLIDAY", true, "Tích lại thưởng",
				BigDecimal.ZERO, new BigDecimal("300000"), List.of(emp.id())));
		assertEquals(List.of(emp.id()), holidayReticked.receivedEmployeeIds());
	}

	@Test
	@Order(2)
	void distributionFullLifecycleCarryoverInternalTransferAndRollback() {
		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);

		// Period 2025 spans m1..m2 so 2026 opens mNow (matching Manufacturing for internal transfer!)
		YearMonth mNow = YearMonth.now();
		YearMonth m1 = mNow.minusMonths(2);
		YearMonth m2 = mNow.minusMonths(1);
		LocalDate from = m1.atDay(1);
		LocalDate to = m2.atEndOfMonth();

		yearPeriods.saveStart(2025, from, "Năm 2025 PP");
		yearPeriods.saveDraftPeriod(2025, from, to);
		yearPeriods.openMonth(2025, m1);

		// Catalog & sync to manufacturing
		var cat = catalog.createCategory(new CategoryRequest(
				"Nhôm Thanh PP", "Nhôm khối phân phối", true,
				new BigDecimal("65000"), new BigDecimal("90000"),
				new BigDecimal("9000000"), new BigDecimal("90000000"), null));
		jdbc.update("UPDATE category_purchase_prices SET effective_from = ? WHERE category_id = ?", from.toString(), cat.id());
		purchasePrices.record(cat.id(), new BigDecimal("66000"), LocalDate.now().plusDays(1), "Giá dự kiến");
		var prod = catalog.createProduct(new ProductRequest(null, "Nhôm Khối 6063", cat.id(), null, null, true));
		long tonUnitId = prod.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();
		var prodWithPack = catalog.addUnit(prod.id(), new UnitRequest("bó", new BigDecimal("50"), false, true));
		assertTrue(prodWithPack.units().stream().anyMatch(u -> "bó".equals(u.unitName())));
		// Verify SQLite UNIQUE constraint translates cleanly on duplicate unit
		assertThrows(BusinessException.class, () -> catalog.addUnit(prod.id(),
				new UnitRequest("bó", new BigDecimal("50"), false, true)));

		var sync = catalog.syncCatalogToOtherShop();
		assertTrue(sync.categoriesCreated() >= 1);

		var cust = customers.create(new CustomerRequest("Khách Nhôm O'Brien", "0901234567", "Ghi chú 'đặc biệt'", true));

		// Draft -> cancelDraft -> moveToTrash -> restoreFromTrash (Distribution buys & sells by tấn)
		var trashDoc = stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(8).atTime(9, 0), "NCC Thử", null,
				null, "Kho", null, BigDecimal.ZERO, "CASH", "Nháp thử", "pp-draft-trash",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("0.01"), new BigDecimal("65000000"), BigDecimal.ZERO,
						null, null, null, null, null)), false));
		stockDocs.cancelDraft(trashDoc.id());
		var trashed = stockDocs.moveToTrash(trashDoc.id());
		assertNotNull(trashed.trashedAt());
		var restored = stockDocs.restoreFromTrash(trashDoc.id());
		assertNull(restored.trashedAt());

		// m1 Purchase: 0.2 tấn = 200 kg @ 65,000,000/tấn = 13,000,000
		var p1 = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(10).atTime(9, 0), "NCC Chính", null,
				null, "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Nhập M1", "pp-p1",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("0.2"), new BigDecimal("65000000"), BigDecimal.ZERO,
						null, null, null, null, null)), false)).id());
		assertBd("13000000", p1.totalAmount());
		assertBd("200", p1.items().get(0).quantityBase());

		// m1 Sale: 0.1 tấn (100 kg) @ 90,000,000/tấn = 9,000,000 (then editConfirmed within 24h -> 92,000,000/tấn = 9,200,000)
		var s1 = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m1.atDay(15).atTime(10, 0), cust.name(), cust.id(),
				"NV1", "Khách", null, BigDecimal.ZERO, "CASH", "Bán M1", "pp-s1",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("0.1"), new BigDecimal("90000000"), BigDecimal.ZERO,
						"kg", null, null, null, null, new BigDecimal("65000"))), false)).id());
		s1 = stockDocs.editConfirmed(s1.id(), new DocumentRequest(
				"SALE", m1.atDay(15).atTime(10, 0), cust.name(), cust.id(),
				"NV1", "Khách", null, BigDecimal.ZERO, "CASH", "Sửa giá M1", "pp-s1-edit",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("0.1"), new BigDecimal("92000000"), BigDecimal.ZERO,
						"kg", null, null, null, null, new BigDecimal("65000"))), false));
		final long s1Id = s1.id();
		assertBd("9200000", s1.totalAmount());

		// Reconcile m1 monthly book (before any m2 movements exist!), then close m1 & open m2
		var m1Snap = monthlyBook.reconcile(new MonthlyBookController.ReconcileInput(
				2025, m1.toString(),
				List.of(new InventoryCountItemRequest(prod.id(), cat.id(), new BigDecimal("100"), BigDecimal.ZERO)))).data();
		assertTrue(m1Snap.closed());
		assertBd("9200000", m1Snap.sales());
		assertBd("6500000", m1Snap.endingValue());

		assertTrue(yearPeriods.closeMonth(2025, m1));
		// Open m2, Purchase 0.3 tấn (300 kg) @ 70,000,000/tấn = 21,000,000, Sale 0.03 + 0.02 tấn = 4,750,000
		yearPeriods.openMonth(2025, m2);
		var p2 = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m2.atDay(5).atTime(9, 0), "NCC Chính", null,
				null, "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Nhập M2", "pp-p2",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("0.3"), new BigDecimal("70000000"), BigDecimal.ZERO,
						null, null, null, null, null)), false)).id());
		assertBd("21000000", p2.totalAmount());

		var s2a = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m2.atDay(10).atTime(14, 0), cust.name(), cust.id(),
				"NV1", "Khách", null, BigDecimal.ZERO, "CASH", "Bán M2a", "pp-s2a",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("0.03"), new BigDecimal("95000000"), BigDecimal.ZERO,
						"kg", null, null, null, null, new BigDecimal("70000"))), false)).id());
		assertBd("2850000", s2a.totalAmount());

		var s2b = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", m2.atDay(11).atTime(14, 0), cust.name(), cust.id(),
				"NV1", "Khách", null, BigDecimal.ZERO, "CASH", "Bán M2b", "pp-s2b",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("0.02"), new BigDecimal("95000000"), BigDecimal.ZERO,
						"kg", null, null, null, null, new BigDecimal("70000"))), false)).id());
		assertBd("1900000", s2b.totalAmount());

		// Partial payment on s1 (leaves 4,200,000 unpaid for 2026 debt carryover)
		stockDocs.addPayment(s1.id(), new PaymentRequest(
				new BigDecimal("5000000"), "BANK_TRANSFER", m2.atDay(14).atTime(10, 0),
				"Thu một phần M1", "pp-s1-pay", "Thu ngân", null));

		// Batch collection in full for s2a + s2b + idempotency retry
		UUID receiptId = UUID.randomUUID();
		var batchReq = new BatchCollectionRequest(
				cust.id(), m2.atDay(15).atTime(16, 0), "BANK_TRANSFER", "Thu ngân", receiptId,
				List.of(
						new BatchCollectionLine(s2a.id(), new BigDecimal("2850000")),
						new BatchCollectionLine(s2b.id(), new BigDecimal("1900000"))));
		var collected = stockDocs.collectBatch(batchReq);
		assertEquals(2, collected.size());
		assertEquals(2, stockDocs.collectBatch(batchReq).size());
		assertBd("4200000", customers.get(cust.id()).outstandingDebt());

		// Transaction rollback check 1: over-collection in collectBatch rolls back first line (s1) too
		int paymentCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments", Integer.class);
		assertThrows(BusinessException.class, () -> stockDocs.collectBatch(new BatchCollectionRequest(
				cust.id(), m2.atDay(16).atTime(10, 0), "CASH", "Thu ngân", UUID.randomUUID(),
				List.of(
						new BatchCollectionLine(s1Id, new BigDecimal("4200000")),
						new BatchCollectionLine(s2b.id(), new BigDecimal("100000")))))); // s2b already PAID!
		assertEquals(paymentCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM sales_payments", Integer.class));

		// Transaction rollback check 2: insufficient stock confirm rolls back cleanly
		var hugeSaleDraft = stockDocs.createDraft(new DocumentRequest(
				"SALE", m2.atDay(18).atTime(10, 0), cust.name(), cust.id(),
				"NV1", "Khách", null, BigDecimal.ZERO, "CASH", "Quá tồn", "pp-huge",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("10"), new BigDecimal("95000000"), BigDecimal.ZERO,
						"kg", null, null, null, null, null)), false));
		int movementCountBefore = jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements", Integer.class);
		assertThrows(BusinessException.class, () -> stockDocs.confirm(hugeSaleDraft.id()));
		assertEquals(movementCountBefore, jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements", Integer.class));
		stockDocs.cancelDraft(hugeSaleDraft.id());

		// Operating expense: create, update, create & void
		var exp1 = finance.createTransaction(new CreateTransactionRequest(
				m2.atDay(20).atTime(9, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("300000"), "Cước vận chuyển", "NV1", "pp-exp1", false));
		exp1 = finance.updateManualExpense(exp1.id(), new CreateTransactionRequest(
				m2.atDay(20).atTime(9, 0), "EXPENSE", "OPERATING_EXPENSE",
				new BigDecimal("350000"), "Cước vận chuyển (cập nhật)", "NV1", null, false));
		assertBd("350000", exp1.amount());
		var exp2 = finance.createTransaction(new CreateTransactionRequest(
				m2.atDay(21).atTime(9, 0), "EXPENSE", "OTHER_EXPENSE",
				new BigDecimal("100000"), "Chi nhầm", "NV1", "pp-exp2", false));
		assertEquals("VOID", finance.voidTransaction(exp2.id(), "Ghi nhầm").status());

		// Physical inventory count at end of m2: book = 350 kg, counted = 340 kg, scrap = 4 kg -> loss = 6 kg
		var countRes = stockDocs.applyPhysicalCount(
				List.of(new InventoryCountItemRequest(prod.id(), cat.id(), new BigDecimal("340"), new BigDecimal("4"))),
				to.atTime(23, 59, 59));
		assertEquals(1, countRes.adjustedItems());
		assertBd("10", countRes.shortageKg());

		// Month close -> reopen -> close
		assertTrue(yearPeriods.closeMonth(2025, m2));
		assertTrue(yearPeriods.reopenMonth(2025, m2));
		assertTrue(yearPeriods.closeMonth(2025, m2));

		// Dashboard & Year close (LIFO: 300 kg @ 70k = 21,000,000 + 40 kg @ 65k = 2,600,000 -> ending value = 23,600,000)
		assertNotNull(dashboard.summary(from, to));
		assertFalse(dashboard.charts(from, to).isEmpty());
		assertNotEquals("CLOSED", dashboard.distributionYearReport(2025).status());

		var closing = dashboard.closeDistribution(from, to, true, 2025);
		assertBd("340", closing.quantityKg());
		assertBd("23600000", closing.inventoryValue());
		// Profit = rev(13,950,000) - open(0) - purch(34,000,000) + internal(0) + end(23,600,000) - exp(350,000) = 3,200,000
		assertBd("3200000", closing.profit());

		var closedReport = dashboard.distributionYearReport(2025);
		assertEquals("CLOSED", closedReport.status());
		assertBd("3200000", closedReport.profit());

		// Finance reports on SQLite
		assertBd("13950000", finance.profitReport(from, to).revenue());
		assertEquals(3, finance.invoiceGrossMargins(from, to).size());
		assertEquals(2, finance.monthlyMargins(from, to).size());
		assertEquals(1, finance.salesByProduct(from, to, null, null).size());
		assertFalse(finance.purchasePriceVariance(from, to, null).isEmpty());
		var invReport = finance.inventoryReport(from, to, null);
		assertEquals(1, invReport.size());
		assertBd("340", invReport.get(0).closingQuantityBase());
		assertBd("23600000", invReport.get(0).inventoryValue());
		assertTrue(finance.exportCsv("profit", from, to, null, null, 2025).contains("13950000"));

		// Annual book, reopenYear -> re-close, and carryover to 2026
		var ppBook = annualBook.book(2025, ShopContext.DISTRIBUTION);
		assertEquals(3, ppBook.sales().size());
		assertEquals(2, ppBook.purchases().size());

		// Reopen 2025 before any 2026 stock movements, then re-close 2025
		yearPeriods.reopenYear(2025);
		assertNull(yearPeriods.get(2025));
		dashboard.closeDistribution(from, to, true, 2025);
		assertNotNull(yearPeriods.get(2025));

		// Start 2026 at mNow.atDay(1) (matches Manufacturing's open month for internal transfer!)
		yearPeriods.saveStart(2026, to.plusDays(1), "Năm 2026 PP");
		yearPeriods.openMonth(2026, mNow);
		var ppCarryover = carryover.get(2026, null);
		assertTrue(ppCarryover.available());
		assertEquals("YEAR", ppCarryover.source());
		assertBd("340", ppCarryover.totalRawKg());

		var debtCarryover = annualBook.carryover(2026);
		assertTrue(debtCarryover.invoices().stream().anyMatch(i -> i.id() == s1Id
				&& i.openingDebt().compareTo(new BigDecimal("4200000")) == 0));

		// Internal transfer DISTRIBUTION -> MANUFACTURING (both shops have mNow open)
		LocalDateTime transferAt = mNow.atDay(1).atStartOfDay();
		var internalDoc = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"SALE", transferAt, "Xưởng sản xuất", null,
				"NV PP", "Kho Xưởng", null, BigDecimal.ZERO, "CASH", "Chuyển nội bộ", "pp-int-1",
				List.of(new ItemRequest(prod.id(), cat.id(), tonUnitId,
						new BigDecimal("0.04"), new BigDecimal("70000000"), BigDecimal.ZERO,
						"kg", null, null, null, null, null)), true)).id());
		assertTrue(internalDoc.internal());
		assertNotNull(internalDoc.internalPairDocumentId());

		var delivered = stockController.deliveredByCategory(
				mNow.atDay(1), mNow.atEndOfMonth(), null, null).data();
		assertEquals(1, delivered.size());
		assertBd("40", delivered.get(0).quantityKg());

		// Manufacturing can view internal purchase history
		actAs("xuong", UserRole.MANUFACTURING, ShopContext.MANUFACTURING);
		var mfgInternal = stockDocs.getInternalPurchaseHistory(internalDoc.internalPairDocumentId());
		assertEquals("PURCHASE", mfgInternal.documentType());
		assertTrue(mfgInternal.internal());

		// Distribution reverses internal transfer pair cleanly
		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		var reversed = stockDocs.reverse(internalDoc.id(), "Hủy chuyển thử");
		assertNotNull(reversed.reversalOfDocumentId());
		// The workshop can initiate the same transfer and retry without recording it twice.
		actAs("xuong", UserRole.MANUFACTURING, ShopContext.MANUFACTURING);
		var line = mfgInternal.items().get(0);
		long kgUnit = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'kg'",
				Long.class, line.productId());
		var request = new DocumentRequest("PURCHASE", transferAt, "Phân phối", null,
				"Hải", "Kho Xưởng", null, BigDecimal.ZERO, null, null, "workshop-int-1",
				List.of(new ItemRequest(line.productId(), line.categoryId(), kgUnit,
						new BigDecimal("40"), new BigDecimal("70000000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "TON")), true);
		var purchase = stockDocs.saveAndConfirm(null, request);
		assertNotNull(purchase.internalPairDocumentId());
		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		var sale = stockDocs.getForView(purchase.internalPairDocumentId());
		assertTrue(sale.internal());
		assertEquals(purchase.id(), sale.internalPairDocumentId());
		assertEquals(0, purchase.totalAmount().compareTo(sale.totalAmount()));
		assertBd("40", sale.items().get(0).quantityBase());
		assertBd("2800000", sale.totalAmount());
		assertEquals("TON", sale.items().get(0).pricingBasis());
		actAs("xuong", UserRole.MANUFACTURING, ShopContext.MANUFACTURING);
		assertEquals(purchase.id(), stockDocs.saveAndConfirm(null, request).id());
		assertNotNull(stockDocs.reverse(purchase.id(), "Đảo phiếu nhập nội bộ").reversalOfDocumentId());
		stockDocs.ensureCommonAluminum();
		long rawCategory = jdbc.queryForObject("""
				SELECT c.id FROM product_categories c JOIN shops s ON s.id = c.shop_id
				WHERE c.name = 'Nhôm chung' AND s.code = 'MANUFACTURING'
				""", Long.class);
		long workshopCustomer = jdbc.queryForObject("""
				SELECT MIN(c.id) FROM customers c JOIN shops s ON s.id = c.shop_id WHERE s.code = 'MANUFACTURING'
				""", Long.class);
		var monthlyRows = java.util.stream.IntStream.range(0, 2).mapToObj(i -> new DocumentRequest(
				"SALE", transferAt.plusDays(i), null, workshopCustomer, "Hải", "Người nhận", null,
				BigDecimal.ZERO, null, null, "monthly-workshop-" + i,
				List.of(new ItemRequest(line.productId(), rawCategory, kgUnit, new BigDecimal("12"),
						new BigDecimal(i == 0 ? "95000" : "96000"), BigDecimal.ZERO,
						"kg", null, null, null, null, null, "KG")), false)).toList();
		var monthlySaved = stockDocs.createMonthlySales(monthlyRows);
		assertEquals(transferAt.toLocalDate(), monthlySaved.get(0).documentDate().toLocalDate());
		assertEquals(transferAt.plusDays(1).toLocalDate(), monthlySaved.get(1).documentDate().toLocalDate());
		assertBd("1140000", monthlySaved.get(0).totalAmount());
		assertBd("1152000", monthlySaved.get(1).totalAmount());
		assertEquals(monthlySaved.stream().map(d -> d.id()).toList(),
				stockDocs.createMonthlySales(monthlyRows).stream().map(d -> d.id()).toList());
		var monthlyIds = monthlySaved.stream().map(d -> d.id()).toList();
		assertThrows(com.aluminum.manager.common.BusinessException.class,
				() -> stockDocs.confirmSales(List.of(monthlyIds.get(0), Long.MAX_VALUE)));
		assertEquals("DRAFT", stockDocs.get(monthlyIds.get(0)).status());
		assertEquals(2, stockDocs.confirmSales(monthlyIds));
		for (long id : monthlyIds) {
			assertEquals("CONFIRMED", stockDocs.get(id).status());
			stockDocs.reverse(id, "Đảo phiếu thử xác nhận đợt");
		}
		for (String basis : List.of("LINE", "TON", "KG")) {
			var workshopSale = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest("SALE", transferAt, null, workshopCustomer,
					"Hải", "Người nhận", null, BigDecimal.ZERO, null, null, "workshop-price-" + basis,
					List.of(
							new ItemRequest(line.productId(), rawCategory, kgUnit, new BigDecimal("80"),
									new BigDecimal("LINE".equals(basis) ? "22000000" : "KG".equals(basis) ? "275000" : "270000000"),
									BigDecimal.ZERO, "kg", null, null, null, null, null, basis),
							new ItemRequest(line.productId(), rawCategory, kgUnit, new BigDecimal("20"),
									new BigDecimal("LINE".equals(basis) ? "5000000" : "KG".equals(basis) ? "250000" : "270000000"),
									BigDecimal.ZERO, "kg", null, null, null, null, null, basis)), false)).id());
			assertBd("27000000", workshopSale.totalAmount());
			assertEquals(basis, workshopSale.items().get(0).pricingBasis());
			stockDocs.reverse(workshopSale.id(), "Đảo phiếu thử cách tính tiền");
		}

		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		long rawProduct = jdbc.queryForObject("""
				SELECT p.id FROM products p JOIN shops s ON s.id = p.shop_id
				WHERE p.common_material = 1 AND s.code = 'DISTRIBUTION'
				""", Long.class);
		long rawDistCategory = jdbc.queryForObject("""
				SELECT c.id FROM product_categories c JOIN shops s ON s.id = c.shop_id
				WHERE c.name = 'Nhôm chung' AND s.code = 'DISTRIBUTION'
				""", Long.class);
		long rawKg = jdbc.queryForObject("SELECT id FROM product_units WHERE product_id = ? AND unit_name = 'kg'",
				Long.class, rawProduct);
		var freightDraft = stockDocs.createDraft(new DocumentRequest("PURCHASE", transferAt, "Dũng", null,
				"Dũng", "Hải", null, BigDecimal.ZERO, null, null, "raw-purchase-kg",
				List.of(new ItemRequest(rawProduct, rawDistCategory, rawKg, new BigDecimal("5896"),
						new BigDecimal("50000000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "TON")),
				false, false, new BigDecimal("650000")));
		String freightSql = " FROM financial_transactions WHERE reference_type = 'STOCK_DOCUMENT'"
				+ " AND category = 'OPERATING_EXPENSE' AND reference_id = ?";
		assertEquals(0, jdbc.queryForObject("SELECT COUNT(*)" + freightSql, Integer.class, freightDraft.id()));
		var received = stockDocs.confirm(freightDraft.id());
		assertBd("294800000", received.totalAmount());
		assertBd("650000", received.freightAmount());
		assertBd("0", received.paidAmount());
		assertTrue(received.payments().isEmpty());
		assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)" + freightSql, Integer.class, received.id()));
		assertBd("650000", jdbc.queryForObject("SELECT amount" + freightSql, BigDecimal.class, received.id()));
		var freightNote = jdbc.queryForObject("SELECT description" + freightSql, String.class, received.id());
		assertTrue(freightNote.contains(received.documentCode()));
		assertTrue(freightNote.contains("NCC Dũng"));
		assertTrue(freightNote.contains(transferAt.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy"))));
		assertTrue(freightNote.contains("5896 kg"));
		assertTrue(freightNote.contains("294800000 đ"));
		assertTrue(suppliers.unlinked().data().stream().anyMatch(row -> row.id() == received.id()));
		var supplier = suppliers.save(new SupplierController.SaveRequest("Dũng", "0900000000", null, received.id())).data();
		assertEquals(supplier.id(), stockDocs.getSupplierPurchaseHistory(received.id()).supplierId());
		assertBd("294800000", suppliers.detail(supplier.id()).data().purchases().get(0).debt());
		stockDocs.addPayment(received.id(), new PaymentRequest(
				new BigDecimal("40000000"), "CASH", transferAt, null, "supplier-payment-1", null, "Hải"));
		stockDocs.addPayment(received.id(), new PaymentRequest(
				new BigDecimal("20000000"), "CASH", transferAt, null, "supplier-payment-2", null, "Hải"));
		var supplierTotals = suppliers.list().data().get(0);
		assertBd("60000000", supplierTotals.paid());
		assertBd("234800000", supplierTotals.debt());
		assertBd("650000", suppliers.detail(supplier.id()).data().purchases().get(0).freight());
		assertBd("5896", suppliers.detail(supplier.id()).data().purchases().get(0).quantityKg());
		var secondDraft = stockDocs.createDraft(new DocumentRequest("PURCHASE", transferAt, "DŨNG", null,
				"Dũng", "Hải", null, BigDecimal.ZERO, null, null, "second-supplier-draft",
				List.of(new ItemRequest(rawProduct, rawDistCategory, rawKg, BigDecimal.ONE, new BigDecimal("50000"),
						BigDecimal.ZERO, "kg", null, null, null, null, null, "KG")), false));
		assertEquals(supplier.id(), secondDraft.supplierId());
		stockDocs.cancelDraft(secondDraft.id());
		var updatedSupplier = suppliers.update(supplier.id(), new SupplierController.UpdateRequest("Dũng Hưng Yên", "0912345678", "Nhà cung cấp nhôm")).data();
		assertEquals("0912345678", updatedSupplier.phone());
		assertEquals("Dũng", suppliers.detail(supplier.id()).data().purchases().get(0).supplierOnDocument());
		actAs("xuong", UserRole.MANUFACTURING, ShopContext.MANUFACTURING);
		assertTrue(suppliers.list().data().isEmpty());
		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		var pieces = List.of(120, 290, 130).stream().map(kg -> new ItemRequest(rawProduct, rawDistCategory, rawKg,
				BigDecimal.valueOf(kg), new BigDecimal("50000000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "TON")).toList();
		var pieceSale = stockDocs.saveAndConfirm(null, new DocumentRequest("SALE", transferAt, "Khách mua", null,
				"Thuấn", "Người nhận", null, BigDecimal.ZERO, null, null, "raw-sale-pieces", pieces, false));
		assertBd("27000000", pieceSale.totalAmount());
		assertBd("540", pieceSale.items().stream().map(item -> item.quantityBase()).reduce(BigDecimal.ZERO, BigDecimal::add));
		var rawBalance = jdbc.queryForObject("SELECT quantity_base FROM stock_balances WHERE product_id = ? AND category_id = ?",
				BigDecimal.class, rawProduct, rawDistCategory);
		assertBd("5356", rawBalance);

		var exactTotal = stockDocs.confirm(stockDocs.createDraft(new DocumentRequest("PURCHASE", transferAt, "Dũng Hưng Yên", null,
				"Dũng", "Hải", null, BigDecimal.ZERO, null, null, "purchase-enter-line-total",
				List.of(new ItemRequest(rawProduct, rawDistCategory, rawKg, new BigDecimal("5855"),
						new BigDecimal("390200000"), BigDecimal.ZERO, "kg", null, null, null, null, null, "LINE")),
				false, false, new BigDecimal("1000000"))).id());
		assertBd("390200000", exactTotal.totalAmount());
		assertBd("390200000", exactTotal.items().get(0).lineTotal());
		assertBd("66643.8941", exactTotal.items().get(0).unitPrice());
		assertBd("1000000", exactTotal.freightAmount());
		assertBd("0", exactTotal.paidAmount());
	}

	@Test
	@Order(3)
	void sqliteBackupAndStagedRestoreRoundtripPreservesAllData() throws Exception {
		actAs("admin", UserRole.ADMIN, null);

		Path backupDir = tempDir.resolve("backups");
		settings.update(new ShopSettings(
				"Nhôm Đúc Thử Nghiệm", "Hà Nội", "0900000000", "22:00", 30, backupDir.toString()));

		var log = backups.createManualBackup();
		assertEquals("SUCCESS", log.status());
		assertNotNull(log.checksumSha256());
		assertTrue(log.fileSizeBytes() != null && log.fileSizeBytes() > 0);
		Path archive = Path.of(log.backupPath());
		assertTrue(Files.isRegularFile(archive));

		backups.verifyLocal(log.id());
		assertFalse(backups.listBackups().isEmpty());
		assertFalse(backups.status().lastBackupFailed());

		// Stage restore into a brand-new isolated SQLite DB (verifies decrypt, BackupSqlPolicy, FK, integrity_check!)
		var prepared = stagedRestore.prepare(archive, null);
		assertTrue(prepared.sqlStatements() > 20);
		Path restoredDb = Path.of(prepared.imageDirectory()).getParent().resolve(prepared.databaseName() + ".sqlite");
		assertTrue(Files.isRegularFile(restoredDb));

		var restoredJdbc = new JdbcTemplate(SqliteDatabase.at(restoredDb));
		assertEquals(
				jdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class),
				restoredJdbc.queryForObject("SELECT COUNT(*) FROM stock_documents", Integer.class));
		assertEquals(
				jdbc.queryForObject("SELECT COUNT(*) FROM payroll_details", Integer.class),
				restoredJdbc.queryForObject("SELECT COUNT(*) FROM payroll_details", Integer.class));
		assertEquals(
				jdbc.queryForObject("SELECT COUNT(*) FROM year_end_balances", Integer.class),
				restoredJdbc.queryForObject("SELECT COUNT(*) FROM year_end_balances", Integer.class));
		assertEquals("Khách Nhôm O'Brien", restoredJdbc.queryForObject(
				"SELECT name FROM customers WHERE name LIKE '%Brien'", String.class));
		assertEquals("3200000.0000", restoredJdbc.queryForObject(
				"SELECT profit FROM year_end_balances WHERE year_number = 2025 AND shop_id = (SELECT id FROM shops WHERE code = 'DISTRIBUTION')",
				String.class));
		assertEquals(3, restoredJdbc.queryForObject(
				"SELECT COUNT(*) FROM admin_users WHERE username IN ('admin', 'phanphoi', 'xuong')", Integer.class));
	}

	@Test
	@Order(4)
	void exactDecimalPrecisionCustomFunctionsAndMultiGroupAggregation(@TempDir Path isolatedDir) throws Exception {
		var ds = SqliteDatabase.at(isolatedDir.resolve("precision.sqlite"));
		var isolatedJdbc = new JdbcTemplate(ds);
		isolatedJdbc.execute("CREATE TABLE t (grp TEXT, seq INTEGER, amt DECIMAL_TEXT(19, 4))");
		isolatedJdbc.update("INSERT INTO t VALUES ('A', 1, '100000000000000.0001')");
		isolatedJdbc.update("INSERT INTO t VALUES ('A', 2, '0.1000')");
		isolatedJdbc.update("INSERT INTO t VALUES ('A', 3, '0.2000')");
		isolatedJdbc.update("INSERT INTO t VALUES ('B', 1, '-50000000000000.0005')");
		isolatedJdbc.update("INSERT INTO t VALUES ('B', 2, '50000000000000.0005')");
		isolatedJdbc.update("INSERT INTO t VALUES ('C', 1, NULL)");

		// Verify 19-digit boundary value has zero IEEE-754 double drift
		assertEquals("100000000000000.3001", isolatedJdbc.queryForObject(
				"SELECT decimal_sum(amt) FROM t WHERE grp = 'A'", String.class));
		assertEquals("0.3", isolatedJdbc.queryForObject("SELECT decimal_add('0.1', '0.2')", String.class));
		assertEquals("1", isolatedJdbc.queryForObject("SELECT decimal_compare('100000000000000.0001', '100000000000000.0000')", String.class));
		assertEquals("-1", isolatedJdbc.queryForObject("SELECT decimal_compare('-0.0001', '0')", String.class));
		assertEquals("0", isolatedJdbc.queryForObject("SELECT decimal_compare('0.0000', '0')", String.class));
		assertEquals("50000000000000.0005", isolatedJdbc.queryForObject("SELECT decimal_max('0', '50000000000000.0005')", String.class));
		assertEquals("0.333333", isolatedJdbc.queryForObject("SELECT decimal_divide('1', '3', 6)", String.class));

		// Multi-group GROUP BY must not leak accumulator state across groups
		var grouped = isolatedJdbc.query(
				"SELECT grp, COALESCE(decimal_sum(amt), '0') AS s FROM t GROUP BY grp ORDER BY grp",
				(rs, i) -> rs.getString("grp") + "=" + rs.getString("s"));
		assertEquals(List.of("A=100000000000000.3001", "B=0.0000", "C=0"), grouped);

		// Window function OVER (PARTITION BY ... ORDER BY ...)
		var running = isolatedJdbc.query(
				"SELECT seq, decimal_sum(amt) OVER (PARTITION BY grp ORDER BY seq) AS run FROM t WHERE grp = 'A' ORDER BY seq",
				(rs, i) -> rs.getInt("seq") + ":" + rs.getString("run"));
		assertEquals(List.of(
				"1:100000000000000.0001",
				"2:100000000000000.1001",
				"3:100000000000000.3001"), running);
	}
}
