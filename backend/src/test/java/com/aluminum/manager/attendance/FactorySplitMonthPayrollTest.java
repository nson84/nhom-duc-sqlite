package com.aluminum.manager.attendance;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.attendance.AttendanceDtos.*;
import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.dashboard.MonthlyBookController;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.factory.FactoryService;
import com.aluminum.manager.finance.FinanceService;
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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import com.aluminum.manager.backup.TestSecretProtectorConfiguration;

@SpringBootTest
@ActiveProfiles("sqlite")
@Import(TestSecretProtectorConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class FactorySplitMonthPayrollTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("payroll-split.sqlite").toString());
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
	@Autowired private AttendanceService attendance;
	@Autowired private MonthlyBookController monthlyBook;
	@Autowired private FinanceService finance;
	@Autowired private FactoryService factory;

	@AfterEach
	void clearContexts() {
		RequestContextHolder.resetRequestAttributes();
		SecurityContextHolder.clearContext();
		ShopContext.clear();
	}

	private void actAsFactory(int workingYear) {
		Long userId = jdbc.queryForObject("SELECT id FROM admin_users WHERE username = 'xuong'", Long.class);
		var actor = new AuthenticatedAdmin(userId, "xuong", false, UserRole.MANUFACTURING, ShopContext.MANUFACTURING);
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(actor, null, List.of()));
		ShopContext.set(ShopContext.MANUFACTURING);
		MockHttpServletRequest req = new MockHttpServletRequest();
		req.setParameter("workingYear", String.valueOf(workingYear));
		RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));
	}

	@Test
	void splitMonthFebruary_preservesBothHalvesAttendanceOvertimeAdvancesAndPeriodIsolation() {
		// Kỳ A (2025): 01/01/2026 - 14/02/2026
		actAsFactory(2025);
		Long shopId = jdbc.queryForObject("SELECT id FROM shops WHERE code = 'MANUFACTURING'", Long.class);
		yearPeriods.saveStart(2025, LocalDate.of(2026, 1, 1), "Kỳ A");
		yearPeriods.saveDraftPeriod(2025, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 14));
		yearPeriods.openMonth(2025, YearMonth.of(2026, 1));
		// Tạo nhân viên và mức công 500,000/ngày, tăng ca 100,000/giờ
		var emp = attendance.createEmployee(new EmployeeRequest(
				"Nguyễn Văn Thợ", "0901111222", "Hà Nội",
				LocalDate.of(2026, 1, 1), null, true, null,
				new BigDecimal("500000"), new BigDecimal("100000"),
				new BigDecimal("150000"), new BigDecimal("200000"), BigDecimal.ZERO));

		// Đóng tháng 01/2026 (tháng bình thường)
		var janPayroll = attendance.createOrGetPeriod(new PayrollPeriodRequest(2026, 1, null));
		attendance.closePeriod(janPayroll.id());
		yearPeriods.closeMonth(2025, YearMonth.of(2026, 1));

		// Mở tháng 02/2026 trong Kỳ A (01/02 - 14/02/2026)
		yearPeriods.openMonth(2025, YearMonth.of(2026, 2));

		// Chấm công + tăng ca trong nửa đầu tháng 02 (10/02/2026): 1 công (500k) + 2h tăng ca (200k) = 700k
		var attA = attendance.upsertAttendance(emp.id(), LocalDate.of(2026, 2, 10),
				new AttendanceUpsertRequest("PRESENT", true, true, null, null, null));
		attendance.addOvertime(attA.id(), new OvertimeRequest(null, null, new BigDecimal("2"), new BigDecimal("100000"), "HOUR", true, "Tăng ca kỳ A"));

		// Lập kỳ công 02/2026 và ứng lương 100k ngày 10/02 trong Kỳ A
		var febPayrollA = attendance.createOrGetPeriod(new PayrollPeriodRequest(2026, 2, null));
		long detailId = febPayrollA.details().get(0).id();
		attendance.addPayrollAdvance(febPayrollA.id(), detailId, new PayrollAdvanceRequest(
				LocalDate.of(2026, 2, 10), new BigDecimal("100000"), "Ứng kỳ A", UUID.randomUUID().toString()));

		// Chốt sổ tháng 02/2026 cho Kỳ A (01/02-14/02): không được bắt chốt kỳ công tháng 2 và không cộng lương tháng 2
		var bookA = monthlyBook.close(new MonthlyBookController.Input(2025, "2026-02", List.of(), null)).data();
		assertEquals(LocalDate.of(2026, 2, 1), bookA.from());
		assertEquals(LocalDate.of(2026, 2, 14), bookA.to());
		assertEquals(0, BigDecimal.ZERO.compareTo(bookA.expenses()));

		// Khóa tháng 02/2026 Kỳ A và chốt năm Kỳ A (kết thúc 14/02/2026)
		assertTrue(yearPeriods.closeMonth(2025, YearMonth.of(2026, 2)));
		jdbc.update("""
				INSERT INTO year_end_balances (shop_id, year_number, period_from, period_to, inventory_kg, inventory_value, customer_debt, supplier_debt, profit, closed_at)
				VALUES (?, 2025, '2026-01-01', '2026-02-14', '0', '0', '0', '0', '0', '2026-02-14 23:59:59.000')
				""", shopId);

		// Sang Kỳ B (2026): 15/02/2026 - 31/05/2026
		actAsFactory(2026);
		yearPeriods.saveStart(2026, LocalDate.of(2026, 2, 15), "Kỳ B");
		yearPeriods.saveDraftPeriod(2026, LocalDate.of(2026, 2, 15), LocalDate.of(2026, 5, 31));
		assertEquals("OPEN", yearPeriods.openMonth(2026, YearMonth.of(2026, 2)));

		// Chấm công + tăng ca trong nửa sau tháng 02 (20/02/2026): 1 công (500k) + 1h tăng ca (100k) = 600k
		var attB = attendance.upsertAttendance(emp.id(), LocalDate.of(2026, 2, 20),
				new AttendanceUpsertRequest("PRESENT", true, true, null, null, null));
		attendance.addOvertime(attB.id(), new OvertimeRequest(null, null, new BigDecimal("1"), new BigDecimal("100000"), "HOUR", true, "Tăng ca kỳ B"));

		// Tính lại kỳ công tháng 02/2026 trong Kỳ B: phải giữ ĐỦ công & tăng ca của CẢ 10/02 (Kỳ A) VÀ 20/02 (Kỳ B)!
		var febPayrollB = attendance.calculatePayroll(febPayrollA.id());
		var detailB = febPayrollB.details().get(0);
		assertEquals(0, new BigDecimal("2").compareTo(detailB.creditedDays()), "Phải cộng đủ 2 công (10/02 + 20/02)");
		assertEquals(0, new BigDecimal("1000000").compareTo(detailB.basePay()), "Base pay phải là 1,000,000 (2 ngày)");
		assertEquals(0, new BigDecimal("300000").compareTo(detailB.overtimePay()), "Overtime phải là 300,000 (2h + 1h)");
		assertEquals(0, new BigDecimal("100000").compareTo(detailB.advanceAmount()), "Ứng kỳ A 100,000 phải được bảo toàn");

		// Ghi thêm ứng lương 200k ngày 20/02 và phụ cấp 50k trong Kỳ B
		attendance.addPayrollAdvance(febPayrollB.id(), detailB.id(), new PayrollAdvanceRequest(
				LocalDate.of(2026, 2, 20), new BigDecimal("200000"), "Ứng kỳ B", UUID.randomUUID().toString()));
		var adjusted = attendance.adjustPayrollDetail(febPayrollB.id(), detailB.id(),
				new PayrollAdjustDetailRequest(new BigDecimal("50000"), new BigDecimal("300000")));
		var afterAdjust = adjusted.details().get(0);
		// Tổng lĩnh = 1,000,000 + 300,000 + 50,000 - 300,000 = 1,050,000
		assertEquals(0, new BigDecimal("1050000").compareTo(afterAdjust.totalPay()));
		assertEquals(2, afterAdjust.advances().size());

		// Chốt kỳ công 02/2026 và mở lại: không được mở khóa attendance ngày 10/02 (thuộc Kỳ A đã chốt)
		attendance.closePeriod(febPayrollB.id());
		attendance.reopenPeriod(febPayrollB.id(), "Kiểm tra mở lại");
		Boolean lockedAttA = jdbc.queryForObject("SELECT is_locked FROM attendance_records WHERE id = ?", Boolean.class, attA.id());
		Boolean lockedAttB = jdbc.queryForObject("SELECT is_locked FROM attendance_records WHERE id = ?", Boolean.class, attB.id());
		assertTrue(Boolean.TRUE.equals(lockedAttA), "Ngày công thuộc Kỳ A đã chốt phải giữ is_locked = 1");
		assertFalse(Boolean.TRUE.equals(lockedAttB), "Ngày công thuộc Kỳ B đang mở phải được mở khóa");
		assertThrows(BusinessException.class, () -> attendance.upsertAttendance(emp.id(), LocalDate.of(2026, 2, 10),
				new AttendanceUpsertRequest("HALF_DAY", true, false, null, null, null)));

		// Chốt lại kỳ công và kiểm tra báo cáo tiền công theo kỳ
		attendance.closePeriod(febPayrollB.id());
		var reportA = finance.payrollReport(null, LocalDate.of(2026, 1, 1), LocalDate.of(2026, 2, 14));
		assertEquals(1, reportA.size());
		assertEquals(1, reportA.get(0).month(), "Kỳ A chỉ lấy kỳ công tháng 1 (không lấy tháng 2)");

		var reportB = finance.payrollReport(null, LocalDate.of(2026, 2, 15), LocalDate.of(2026, 5, 31));
		assertEquals(1, reportB.size());
		assertEquals(2, reportB.get(0).month(), "Kỳ B lấy đúng kỳ công tháng 2");
		assertEquals(0, new BigDecimal("1050000").compareTo(reportB.get(0).grandTotalPay()));

		// Tháng bình thường 03/2026 trong Kỳ B vẫn hoạt động bình thường
		yearPeriods.closeMonth(2026, YearMonth.of(2026, 2));
		assertEquals("OPEN", yearPeriods.openMonth(2026, YearMonth.of(2026, 3)));
		var marPayroll = attendance.createOrGetPeriod(new PayrollPeriodRequest(2026, 3, null));
		assertEquals(3, marPayroll.month());
	}
}
