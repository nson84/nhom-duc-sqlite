package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.catalog.CatalogDtos.*;
import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.customer.CustomerDtos.*;
import com.aluminum.manager.customer.CustomerService;
import com.aluminum.manager.dashboard.YearEndBalanceService;
import com.aluminum.manager.inventory.StockDocumentService;
import com.aluminum.manager.inventory.StockDtos.*;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.system.SettingsService;
import com.aluminum.manager.system.ShopSettings;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.YearMonth;
import java.util.Base64;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@Import(TestSecretProtectorConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SqliteBackupRestoreAuditTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("backup-audit.sqlite").toString());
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
	@Autowired private SettingsService settings;
	@Autowired private BackupService backups;
	@Autowired private StagedRestoreService stagedRestore;
	@Autowired private EncryptedBackupCodec codec;
	@Autowired private RecoveryKeyService recoveryKey;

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
	void sqliteBackupAndStagedRestore_handlesVietnameseSpecialCharsImagesCorruptFilesWrongKeyMysqlDumpAndStagingCleanup() throws Exception {
		Path backupDir = tempDir.resolve("backups");
		Path stagingRoot = tempDir.resolve("staging");
		Path imageDir = tempDir.resolve("images");
		Files.createDirectories(backupDir);
		Files.createDirectories(imageDir);

		actAs("admin", UserRole.ADMIN, null);
		var currentSettings = settings.get();
		settings.update(new ShopSettings(
				currentSettings.shopName(), currentSettings.shopAddress(), currentSettings.shopPhone(),
				currentSettings.backupTime(), currentSettings.backupRetentionDays(), backupDir.toString()));

		YearMonth m1 = YearMonth.now().minusMonths(1);
		int y1 = m1.getYear();

		// Prepare data in Distribution with Vietnamese special characters + real PNG image
		actAs("phanphoi", UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION);
		yearPeriods.saveStart(y1, m1.atDay(1), "Kỳ Phục Hồi");
		yearPeriods.openMonth(y1, m1);

		var cat = catalog.createCategory(new CategoryRequest(
				"Nhôm 'Đức' \\ Đặc Biệt", "Dòng 1\nDòng 2", true,
				new BigDecimal("60000"), new BigDecimal("90000"),
				new BigDecimal("9000000"), new BigDecimal("90000000"), null));

		// Valid 1x1 PNG encoded as data URL -> saved into imageDir as product-image:<uuid>.png
		byte[] pngBytes = Base64.getDecoder().decode(
				"iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=");
		String dataUrl = "data:image/png;base64," + Base64.getEncoder().encodeToString(pngBytes);
		var prod = catalog.createProduct(new ProductRequest("NH-IMG", "Nhôm Có Ảnh 'VIP'", cat.id(), dataUrl, "Ghi chú \\ 'test'\nDòng 2", true));
		long tonId = prod.units().stream().filter(u -> "tấn".equals(u.unitName())).findFirst().orElseThrow().id();

		String specialCustomerName = "Công ty TNHH Đức 'An' \\ Việt Nam";
		var cust = customers.create(new CustomerRequest(specialCustomerName, "0909888777", "Ghi chú\nnhiều dòng", true));

		stockDocs.confirm(stockDocs.createDraft(new DocumentRequest(
				"PURCHASE", m1.atDay(5).atTime(9, 0), "NCC 'Nhôm' \\ Bắc", null,
				"Admin", "Kho", null, BigDecimal.ZERO, "BANK_TRANSFER", "Nhập có ảnh",
				"bak-p1", List.of(new ItemRequest(prod.id(), cat.id(), tonId,
						new BigDecimal("1.234"), new BigDecimal("60000000"), BigDecimal.ZERO, null, null, null, null, null)),
				false)).id());

		// 1. Rapid back-to-back backups -> unique filenames, all succeed
		actAs("admin", UserRole.ADMIN, null);
		var b1 = backups.createManualBackup();
		var b2 = backups.createManualBackup();
		BackupDtos.BackupLogDto b3;
		try (var wal = jdbc.getDataSource().getConnection(); var sql = wal.createStatement()) {
			try (var mode = sql.executeQuery("PRAGMA journal_mode=WAL")) {
				assertTrue(mode.next());
				assertEquals("wal", mode.getString(1));
			}
			sql.execute("PRAGMA wal_autocheckpoint=0");
			sql.executeUpdate("UPDATE customers SET phone = '0912345678' WHERE id = " + cust.id());
			String databaseFile = jdbc.queryForObject("SELECT file FROM pragma_database_list WHERE name = 'main'", String.class);
			assertTrue(Files.size(Path.of(databaseFile + "-wal")) > 32);
			b3 = backups.createManualBackup();
		}
		assertEquals("SUCCESS", b1.status());
		assertEquals("SUCCESS", b2.status());
		assertEquals("SUCCESS", b3.status());
		assertNotEquals(b1.backupPath(), b2.backupPath());
		assertNotEquals(b2.backupPath(), b3.backupPath());

		// 2. Staged restore SQLite -> SQLite + full parity & integrity check
		Path archivePath = Path.of(b3.backupPath());
		var prepared = stagedRestore.prepare(archivePath, null);
		assertEquals(1, prepared.imagesVerified());
		assertTrue(Files.isRegularFile(Path.of(prepared.profilePath())));

		Path restoredDb = Path.of(prepared.profilePath()).getParent().resolve(prepared.databaseName() + ".sqlite");
		var restoredSource = SqliteDatabase.at(restoredDb);
		var restoredJdbc = new JdbcTemplate(restoredSource);

		// Verify Vietnamese text with single quotes, backslashes, newlines survived identically
		assertEquals(specialCustomerName,
				restoredJdbc.queryForObject("SELECT name FROM customers WHERE id = ?", String.class, cust.id()));
		assertEquals("0912345678", restoredJdbc.queryForObject("SELECT phone FROM customers WHERE id = ?", String.class, cust.id()));
		assertEquals("Ghi chú\nnhiều dòng",
				restoredJdbc.queryForObject("SELECT note FROM customers WHERE id = ?", String.class, cust.id()));
		assertEquals("Ghi chú \\ 'test'\nDòng 2",
				restoredJdbc.queryForObject("SELECT description FROM products WHERE id = ?", String.class, prod.id()));

		// Verify exact decimal balance & password hashes preserved
		assertEquals(0, new BigDecimal("1234.000000").compareTo(
				restoredJdbc.queryForObject("SELECT quantity_base FROM stock_balances WHERE product_id = ?", BigDecimal.class, prod.id())));
		String origAdminHash = jdbc.queryForObject("SELECT password_hash FROM admin_users WHERE username = 'admin'", String.class);
		String restoredAdminHash = restoredJdbc.queryForObject("SELECT password_hash FROM admin_users WHERE username = 'admin'", String.class);
		assertEquals(origAdminHash, restoredAdminHash);

		// Verify product image extracted byte-for-byte
		String imageRef = restoredJdbc.queryForObject("SELECT image_path FROM products WHERE id = ?", String.class, prod.id());
		assertNotNull(imageRef);
		assertTrue(imageRef.startsWith("product-image:"));
		Path extractedImg = Path.of(prepared.imageDirectory()).resolve(imageRef.substring("product-image:".length()));
		assertArrayEquals(pngBytes, Files.readAllBytes(extractedImg));

		// Verify PRAGMA integrity_check & foreign_key_check on staged SQLite DB
		assertEquals("ok", restoredJdbc.queryForObject("PRAGMA integrity_check", String.class));
		assertTrue(restoredJdbc.queryForList("PRAGMA foreign_key_check").isEmpty());

		// 3. Wrong recovery key -> fails cleanly without creating orphaned staging directory
		long dirsBeforeWrongKey = countStagingDirs(stagingRoot);
		byte[] otherKey = new byte[32];
		new SecureRandom().nextBytes(otherKey);
		String wrongKeyText = Base64.getUrlEncoder().withoutPadding().encodeToString(otherKey);
		assertThrows(IOException.class, () -> stagedRestore.prepare(archivePath, wrongKeyText));
		assertEquals(dirsBeforeWrongKey, countStagingDirs(stagingRoot));

		// 4. Corrupted archive -> verifyLocal & stagedRestore fail without mutating active DB
		Path corrupted = tempDir.resolve("corrupted.ndbak");
		byte[] tamperedBytes = Files.readAllBytes(archivePath);
		tamperedBytes[tamperedBytes.length - 1] ^= 0x55;
		Files.write(corrupted, tamperedBytes);
		assertThrows(IOException.class, () -> stagedRestore.prepare(corrupted, null));
		assertEquals(dirsBeforeWrongKey, countStagingDirs(stagingRoot));

		// Also tamper b1 in place and verify verifyLocal catches checksum mismatch
		byte[] b1Bytes = Files.readAllBytes(Path.of(b1.backupPath()));
		b1Bytes[b1Bytes.length - 2] ^= 0x33;
		Files.write(Path.of(b1.backupPath()), b1Bytes);
		assertThrows(BusinessException.class, () -> backups.verifyLocal(b1.id()));

		// 5. Failed restore mid-way (archive references image without -- IMAGE payload) -> staging dir MUST be cleaned up!
		String brokenDump = """
				-- ALUMINUM_MANAGER_BACKUP_V2
				SET FOREIGN_KEY_CHECKS = 0;
				DELETE FROM `products`;
				DELETE FROM `shops`;
				INSERT INTO `shops` (`id`, `code`, `name`, `has_payroll`) VALUES (1, 'MANUFACTURING', 'Xưởng sản xuất', 1);
				INSERT INTO `products` (`id`, `product_code`, `name`, `base_unit_name`, `sell_mode`, `reference_purchase_price`, `default_selling_price`, `default_selling_price_ta`, `default_selling_price_m2`, `image_path`, `is_active`, `shop_id`) VALUES (10, 'NH-MISS', 'Thiếu ảnh', 'kg', 'WEIGHT', 0, 0, 0, 0, 'product-image:11111111-1111-1111-1111-111111111111.png', 1, 1);
				SET FOREIGN_KEY_CHECKS = 1;
				-- ALUMINUM_MANAGER_BACKUP_END
				""";
		Path brokenArchive = tempDir.resolve("missing-image.ndbak");
		codec.encrypt(brokenDump.getBytes(StandardCharsets.UTF_8), recoveryKey.key(), brokenArchive);
		assertThrows(IOException.class, () -> stagedRestore.prepare(brokenArchive, null));
		assertEquals(dirsBeforeWrongKey, countStagingDirs(stagingRoot),
				"Failed staging restore must clean up its newly created staging directory");

		// 6. Legacy MySQL dump fixture (missing newer optional columns like paper_source/entered_cost_per_kg) -> imports cleanly into SQLite!
		String legacyMysqlDump = """
				-- ALUMINUM_MANAGER_BACKUP_V2
				-- Generated at: 2026-01-10T10:00:00
				SET FOREIGN_KEY_CHECKS = 0;
				INSERT INTO `admin_users` (`id`, `username`, `role`, `shop_code`, `password_hash`, `is_active`, `must_change_password`, `last_login_at`, `created_at`) VALUES (1, 'admin', 'ADMIN', NULL, '$2a$10$dummyhashdummyhashdummyhashdummyhashdummyhashdummyha', TRUE, FALSE, NULL, '2026-01-01 00:00:00.000');
				DELETE FROM `customers`;
				DELETE FROM `shops`;
				INSERT INTO `shops` (`id`, `code`, `name`, `has_payroll`) VALUES (1, 'MANUFACTURING', 'Xưởng sản xuất', 1);
				INSERT INTO `shops` (`id`, `code`, `name`, `has_payroll`) VALUES (2, 'DISTRIBUTION', 'Phân phối nhôm khối', 0);
				INSERT INTO `customers` (`id`, `shop_id`, `name`, `phone`, `note`, `is_active`, `created_at`, `updated_at`) VALUES (5, 2, 'Khách MySQL \\'Cũ\\' \\\\ HN', '0911222333', 'Dòng 1\\nDòng 2', 1, '2026-01-05 08:00:00.000', '2026-01-05 08:00:00.000');
				SET FOREIGN_KEY_CHECKS = 1;
				-- ALUMINUM_MANAGER_BACKUP_END
				""";
		Path legacyArchive = tempDir.resolve("legacy-mysql.ndbak");
		codec.encrypt(legacyMysqlDump.getBytes(StandardCharsets.UTF_8), recoveryKey.key(), legacyArchive);
		var legacyPrepared = stagedRestore.prepare(legacyArchive, null);
		Path legacyDb = Path.of(legacyPrepared.profilePath()).getParent().resolve(legacyPrepared.databaseName() + ".sqlite");
		var legacyJdbc = new JdbcTemplate(SqliteDatabase.at(legacyDb));
		assertEquals("Khách MySQL 'Cũ' \\ HN",
				legacyJdbc.queryForObject("SELECT name FROM customers WHERE id = 5", String.class));
		assertEquals("Dòng 1\nDòng 2",
				legacyJdbc.queryForObject("SELECT note FROM customers WHERE id = 5", String.class));
		assertEquals("ok", legacyJdbc.queryForObject("PRAGMA integrity_check", String.class));

		// 7. Missing image file on disk during backup -> fails cleanly with FAILED log, active DB intact
		var protection = backups.createBeforeBlankRestore();
		var blank = stagedRestore.prepareBlank(protection);
		Path blankDb = Path.of(blank.profilePath()).resolveSibling(blank.databaseName() + ".sqlite");
		var blankJdbc = new JdbcTemplate(SqliteDatabase.at(blankDb));
		assertEquals(0, blankJdbc.queryForObject("SELECT count(*) FROM customers", Integer.class));
		assertEquals(protection.backupPath(), blankJdbc.queryForObject("SELECT backup_path FROM backup_logs", String.class));
		var recovered = stagedRestore.prepare(backups.verifiedArchive(protection.id()), null);
		Path recoveredDb = Path.of(recovered.profilePath()).resolveSibling(recovered.databaseName() + ".sqlite");
		assertEquals(specialCustomerName, new JdbcTemplate(SqliteDatabase.at(recoveredDb))
				.queryForObject("SELECT name FROM customers WHERE id = ?", String.class, cust.id()));

		Path activeImg = imageDir.resolve(imageRef.substring("product-image:".length()));
		Files.delete(activeImg);
		assertThrows(BusinessException.class, () -> backups.createBeforeBlankRestore());
		assertEquals("FAILED", backups.listBackups().get(0).status());

		// Restore image so active DB remains consistent
		Files.write(activeImg, pngBytes);
		// Active DB customer still completely untouched
		assertEquals(specialCustomerName,
				jdbc.queryForObject("SELECT name FROM customers WHERE id = ?", String.class, cust.id()));
	}

	private static long countStagingDirs(Path stagingRoot) throws IOException {
		if (!Files.exists(stagingRoot)) return 0;
		try (var stream = Files.list(stagingRoot)) {
			return stream.filter(Files::isDirectory).count();
		}
	}
}
