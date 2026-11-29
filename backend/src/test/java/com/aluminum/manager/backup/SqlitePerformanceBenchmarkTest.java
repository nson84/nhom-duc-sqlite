package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.catalog.CatalogDtos.*;
import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.customer.CustomerDtos.*;
import com.aluminum.manager.customer.CustomerService;
import com.aluminum.manager.dashboard.DashboardService;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.finance.FinanceService;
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
class SqlitePerformanceBenchmarkTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("perf-bench.sqlite").toString());
		registry.add("aluminum.bootstrap.dev-password", () -> "dev-pass-12345");
		registry.add("aluminum.bootstrap.credential-directory", () -> tempDir.resolve("creds").toString());
		registry.add("aluminum.desktop-backup.token-dir", () -> tempDir.resolve("tokens").toString());
		registry.add("aluminum.backup.recovery-key-path", () -> tempDir.resolve("recovery.bin").toString());
		registry.add("aluminum.backup.r2-config-path", () -> tempDir.resolve("r2.properties").toString());
		registry.add("aluminum.restore.staging-dir", () -> tempDir.resolve("staging").toString());
		registry.add("ALUMINUM_IMAGE_DIR", () -> tempDir.resolve("images").toString());
		registry.add("aluminum.jwt.secret", () -> "0123456789abcdef0123456789abcdef0123456789abcdef");
		registry.add("aluminum.backup.scheduled-enabled", () -> "false");
	}

	@Autowired private JdbcTemplate jdbc;
	@Autowired private YearEndBalanceService yearPeriods;
	@Autowired private CatalogService catalog;
	@Autowired private CustomerService customers;
	@Autowired private StockDocumentService stockDocs;
	@Autowired private DashboardService dashboard;
	@Autowired private FinanceService finance;
	@Autowired private SettingsService settings;
	@Autowired private BackupService backups;
	@Autowired private StagedRestoreService stagedRestore;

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

	@Test
	void measureBackupVerifyRestoreAndReportMetrics() throws Exception {
		Path backupDir = tempDir.resolve("backups");
		Files.createDirectories(backupDir);
		actAs("admin", UserRole.ADMIN, null);
		var s = settings.get();
		settings.update(new ShopSettings(s.shopName(), s.shopAddress(), s.shopPhone(),
				s.backupTime(), s.backupRetentionDays(), backupDir.toString()));

		YearMonth m1 = YearMonth.now().minusMonths(1);
		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		yearPeriods.saveStart(m1.getYear(), m1.atDay(1), "Kỳ Bench");
		yearPeriods.openMonth(m1.getYear(), m1);

		var cat = catalog.createCategory(new CategoryRequest("Nhôm Bench", null, true,
				new BigDecimal("60000"), new BigDecimal("90000"),
				new BigDecimal("9000000"), new BigDecimal("90000000"), null));
		jdbc.update("UPDATE category_purchase_prices SET effective_from = ? WHERE category_id = ?",
				m1.atDay(1).toString(), cat.id());
		var prod = catalog.createProduct(new ProductRequest("NH-BENCH", "Nhôm Benchmark", cat.id(), null, null, true));
		long tonId = prod.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();
		var cust = customers.create(new CustomerRequest("Khách Benchmark", "0909000111", null, true));

		// Seed 1 purchase + 200 confirmed sales (200 documents + 200 items + 200 movements + 200 audit logs)
		stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(1).atTime(8, 0), "NCC Bench", null,
				"Admin", "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Nhập lớn",
				"bench-p1", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
						new BigDecimal("500"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());
		for (int i = 0; i < 200; i++) {
			int day = 1 + (i % 25);
			stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
					"SALE", m1.atDay(day).atTime(9 + (i % 8), i % 60), cust.name(), cust.id(),
					"PP", "Khách", null, BigDecimal.ZERO, "CASH", "Bán #" + i,
					"bench-s-" + i, List.of(new ItemRequest(prod.id(), cat.id(), tonId,
							new BigDecimal("0.5"), new BigDecimal("90000000"), BigDecimal.ZERO, null, null, null, null, null)),
					false)).id());
		}

		// Measure report queries on 200+ docs
		long tReportStart = System.nanoTime();
		var dashSummary = dashboard.summary(m1.atDay(1), m1.atEndOfMonth());
		var profitReport = finance.profitReport(m1.atDay(1), m1.atEndOfMonth());
		var byProduct = finance.salesByProduct(m1.atDay(1), m1.atEndOfMonth(), null, null);
		long reportMs = (System.nanoTime() - tReportStart) / 1_000_000;
		assertEquals(1, byProduct.size());
		assertNotNull(dashSummary);
		assertNotNull(profitReport);

		// Measure backup + heap
		actAs("admin", UserRole.ADMIN, null);
		System.gc();
		long heapBefore = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
		long tBackupStart = System.nanoTime();
		var backup = backups.createManualBackup();
		long backupMs = (System.nanoTime() - tBackupStart) / 1_000_000;
		long heapAfter = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
		assertEquals("SUCCESS", backup.status());

		// Measure verify
		long tVerifyStart = System.nanoTime();
		backups.verifyLocal(backup.id());
		long verifyMs = (System.nanoTime() - tVerifyStart) / 1_000_000;

		// Measure staged restore
		long tRestoreStart = System.nanoTime();
		var prepared = stagedRestore.prepare(Path.of(backup.backupPath()), null);
		long restoreMs = (System.nanoTime() - tRestoreStart) / 1_000_000;
		assertTrue(prepared.sqlStatements() > 600);

		System.out.printf("PERF_METRICS|docs=201|archiveBytes=%d|reportMs=%d|backupMs=%d|verifyMs=%d|restoreMs=%d|heapBeforeKB=%d|heapAfterKB=%d|heapDeltaKB=%d%n",
				backup.fileSizeBytes(), reportMs, backupMs, verifyMs, restoreMs,
				heapBefore / 1024, heapAfter / 1024, (heapAfter - heapBefore) / 1024);
	}
}
