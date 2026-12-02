package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.dashboard.MonthlyBookController;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.system.AuditService;
import com.aluminum.manager.system.SettingsService;
import com.aluminum.manager.system.ShopSettings;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.ObjectMapper;

/** Migrated from BackupBusinessMysqlIT: full multi-ledger SQLite backup and staged restore roundtrip. */
class BackupBusinessSqliteTest {
	@TempDir Path directory;

	@AfterEach
	void clearAuthentication() {
		SecurityContextHolder.clearContext();
	}

	private StagedRestoreService stagedRestore(RecoveryKeyService recovery) {
		var staged = new StagedRestoreService(new EncryptedBackupCodec(), recovery);
		ReflectionTestUtils.setField(staged, "configuredStagingDir", directory.resolve("staging").toString());
		return staged;
	}

	@Test
	void roundTripPreservesBothLedgersRelationsImagesHistoricalTimestampsAndActors() throws Exception {
		Path sourceFile = directory.resolve("source.sqlite");
		var source = SqliteDatabase.at(sourceFile);
		Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
		var jdbc = new JdbcTemplate(source);
		jdbc.setExceptionTranslator(SqliteDatabase.exceptionTranslator(source));

		var encoder = new BCryptPasswordEncoder();
		for (String account : List.of("admin", "phanphoi", "xuong")) {
			String role = account.equals("admin") ? "ADMIN" : account.equals("phanphoi") ? "DISTRIBUTION" : "MANUFACTURING";
			String shop = account.equals("admin") ? null : role;
			jdbc.update("INSERT INTO admin_users (username, role, shop_code, password_hash, must_change_password) VALUES (?, ?, ?, ?, 0)",
					account, role, shop, encoder.encode("existing-password-123"));
		}

		byte[] image = Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aO7sAAAAASUVORK5CYII=");
		String imageName = UUID.nameUUIDFromBytes(image) + ".png";
		Path images = Files.createDirectory(directory.resolve("images"));
		Files.write(images.resolve(imageName), image);

		for (long shop : jdbc.queryForList("SELECT id FROM shops ORDER BY id", Long.class)) {
			jdbc.update("INSERT INTO product_categories (id, shop_id, name) VALUES (?, ?, 'Nhôm thử')", shop + 100, shop);
			jdbc.update("INSERT INTO products (id, shop_id, product_code, name, category_id, base_unit_name, image_path, created_at, updated_at) VALUES (?, ?, ?, 'Nhôm có ảnh', ?, 'kg', ?, '2025-02-18 09:00:00.123', '2025-02-19 10:00:00.456')",
					shop + 100, shop, "SP-%04d".formatted(shop), shop + 100, "product-image:" + imageName);
			jdbc.update("INSERT INTO customers (id, shop_id, name) VALUES (?, ?, 'Khách thử')", shop + 100, shop);
			jdbc.update("INSERT INTO stock_documents (id, shop_id, customer_id, document_code, document_type, status, document_date, subtotal, total_amount, created_at) VALUES (?, ?, ?, ?, 'SALE', 'CONFIRMED', '2025-02-18', '100000000.0000', '100000000.0000', '2025-02-18 09:00:00.123')",
					shop + 100, shop, shop + 100, "SALE-" + shop);
			jdbc.update("INSERT INTO stock_document_items (id, document_id, product_id, category_id, product_code_snapshot, product_name_snapshot, category_name_snapshot, unit_name_snapshot, quantity_document, factor_to_base_snapshot, quantity_base, unit_price, line_total) VALUES (?, ?, ?, ?, 'TEST', 'Nhôm thử', 'Loại thử', 'kg', '1000.000000', '1.00000000', '1000.000000', '100000.0000', '100000000.0000')",
					shop + 100, shop + 100, shop + 100, shop + 100);
			jdbc.update("INSERT INTO financial_transactions (id, shop_id, transaction_code, transaction_date, transaction_type, category, amount, reference_type, reference_id) VALUES (?, ?, ?, '2025-02-18', 'INCOME', 'SALE_RECEIPT', '50000000.0000', 'STOCK_DOCUMENT', ?)",
					shop + 100, shop, "RECEIPT-" + shop, shop + 100);
			jdbc.update("INSERT INTO sales_payments (document_id, payment_date, amount, payment_method, financial_transaction_id) VALUES (?, '2025-02-18', '50000000.0000', 'CASH', ?)",
					shop + 100, shop + 100);
			jdbc.update("INSERT INTO stock_documents (id, shop_id, document_code, document_type, status, document_date, subtotal, total_amount) VALUES (?, ?, ?, 'PURCHASE', 'CONFIRMED', '2025-02-18', '750000000.0000', '750000000.0000')",
					shop + 200, shop, "PURCHASE-" + shop);
			jdbc.update("INSERT INTO stock_document_items (id, document_id, product_id, category_id, product_code_snapshot, product_name_snapshot, category_name_snapshot, unit_name_snapshot, quantity_document, factor_to_base_snapshot, quantity_base, unit_price, line_total) VALUES (?, ?, ?, ?, 'TEST', 'Nhôm thử', 'Loại thử', 'kg', '10000.000000', '1.00000000', '10000.000000', '75000.0000', '750000000.0000')",
					shop + 200, shop + 200, shop + 100, shop + 100);
			jdbc.update("INSERT INTO stock_movements (document_id, document_item_id, product_id, category_id, movement_type, quantity_delta_base, unit_cost, movement_at) VALUES (?, ?, ?, ?, 'IN', '10000.000000', '75000.0000', '2025-02-18')",
					shop + 200, shop + 200, shop + 100, shop + 100);
			boolean distribution = "DISTRIBUTION".equals(jdbc.queryForObject("SELECT code FROM shops WHERE id = ?", String.class, shop));
			if (distribution) {
				long saleItem = jdbc.queryForObject("SELECT id FROM stock_document_items WHERE document_id = ?", Long.class, shop + 100);
				jdbc.update("INSERT INTO stock_movements (document_id, document_item_id, product_id, category_id, movement_type, quantity_delta_base, unit_cost, movement_at) VALUES (?, ?, ?, ?, 'OUT', '-1000.000000', '75000.0000', '2025-02-18')",
						shop + 100, saleItem, shop + 100, shop + 100);
			}
			jdbc.update("UPDATE stock_balances SET quantity_base = ? WHERE product_id = ? AND category_id = ?",
					distribution ? "9000.000000" : "10000.000000", shop + 100, shop + 100);
		}

		long factory = jdbc.queryForObject("SELECT id FROM shops WHERE code = 'MANUFACTURING'", Long.class);
		long distribution = jdbc.queryForObject("SELECT id FROM shops WHERE code = 'DISTRIBUTION'", Long.class);
		jdbc.update("UPDATE stock_documents SET payment_status = 'PARTIAL' WHERE id IN (?, ?)", factory + 100, distribution + 100);
		jdbc.update("INSERT INTO financial_transactions (id, shop_id, transaction_code, transaction_date, transaction_type, category, amount, reference_type, reference_id) VALUES (995, ?, 'FULL-PAYMENT', '2025-02-20', 'INCOME', 'SALE_RECEIPT', '50000000.0000', 'STOCK_DOCUMENT', ?)",
				distribution, distribution + 100);
		jdbc.update("INSERT INTO sales_payments (document_id, payment_date, amount, payment_method, financial_transaction_id) VALUES (?, '2025-02-20', '50000000.0000', 'CASH', 995)",
				distribution + 100);
		jdbc.update("UPDATE stock_documents SET payment_status = 'PAID' WHERE id = ?", distribution + 100);
		jdbc.update("INSERT INTO stock_documents (id, shop_id, document_code, document_type, status, document_date, subtotal, total_amount, payment_status, is_internal) VALUES (801, ?, 'INTERNAL-OUT', 'SALE', 'CONFIRMED', '2025-02-19', '75000000.0000', '75000000.0000', 'PAID', 1)",
				distribution);
		jdbc.update("INSERT INTO stock_documents (id, shop_id, document_code, document_type, status, document_date, subtotal, total_amount, payment_status, is_internal, internal_pair_document_id) VALUES (802, ?, 'INTERNAL-IN', 'PURCHASE', 'CONFIRMED', '2025-02-19', '75000000.0000', '75000000.0000', 'PAID', 1, 801)",
				factory);
		jdbc.update("UPDATE stock_documents SET internal_pair_document_id = 802 WHERE id = 801");
		for (long shop : new long[]{distribution, factory}) {
			long id = shop == distribution ? 801 : 802;
			jdbc.update("INSERT INTO stock_document_items (id, document_id, product_id, category_id, product_code_snapshot, product_name_snapshot, category_name_snapshot, unit_name_snapshot, quantity_document, factor_to_base_snapshot, quantity_base, unit_price, line_total) VALUES (?, ?, ?, ?, 'TEST', 'Nhôm thử', 'Nhôm thử', 'kg', '1000.000000', '1.00000000', '1000.000000', '75000.0000', '75000000.0000')",
					id, id, shop + 100, shop + 100);
			jdbc.update("INSERT INTO stock_movements (document_id, document_item_id, product_id, category_id, movement_type, quantity_delta_base, unit_cost, movement_at) VALUES (?, ?, ?, ?, ?, ?, '75000.0000', '2025-02-19')",
					id, id, shop + 100, shop + 100, shop == distribution ? "OUT" : "IN", shop == distribution ? "-1000.000000" : "1000.000000");
			jdbc.update("UPDATE stock_balances SET quantity_base = decimal_add(quantity_base, ?) WHERE product_id = ? AND category_id = ?",
					shop == distribution ? "-1000.000000" : "1000.000000", shop + 100, shop + 100);
		}

		jdbc.update("INSERT INTO employees (id, shop_id, employee_code, full_name) VALUES (101, ?, 'TEST-WORKER', 'Thợ thử')", factory);
		jdbc.update("INSERT INTO employee_pay_rates (employee_id, effective_from, daily_rate) VALUES (101, '2025-02-01', '400000.0000')");
		jdbc.update("INSERT INTO attendance_records (id, employee_id, work_date, attendance_status, credited_days, daily_rate_snapshot) VALUES (101, 101, '2025-02-18', 'PRESENT', '1.00', '400000.0000')");
		jdbc.update("INSERT INTO overtime_records (attendance_id, overtime_type, overtime_hours, hourly_rate_snapshot, amount, is_approved) VALUES (101, 'WEEKDAY', '2.00', '25000.0000', '50000.0000', 1)");
		jdbc.update("INSERT INTO payroll_periods (id, period_year, period_month) VALUES (101, 2025, 2)");
		jdbc.update("INSERT INTO payroll_details (id, payroll_period_id, employee_id, credited_days, base_pay, overtime_pay, advance_amount, total_pay) VALUES (101, 101, 101, '1.00', '400000.0000', '50000.0000', '50000.0000', '400000.0000')");
		jdbc.update("INSERT INTO payroll_advance_entries (payroll_detail_id, advance_date, amount, note, idempotency_key) VALUES (101, '2025-02-18', '50000.0000', 'Ứng thử', 'test-advance')");
		jdbc.update("INSERT INTO financial_transactions (shop_id, transaction_code, transaction_date, transaction_type, category, amount, reference_type, reference_id) VALUES (?, 'ADVANCE-TEST', '2025-02-18', 'EXPENSE', 'PAYROLL', '50000.0000', 'PAYROLL_ADVANCE', 1)", factory);
		jdbc.update("INSERT INTO financial_transactions (shop_id, transaction_code, transaction_date, transaction_type, category, amount, reference_type, reference_id) VALUES (?, 'PAYROLL-TEST', '2025-02-28', 'EXPENSE', 'PAYROLL', '400000.0000', 'PAYROLL_PERIOD', 101)", factory);
		jdbc.update("INSERT INTO factory_year_counts (year_number, period_from, period_to, raw_kg, raw_value, status, closed_at, closed_payroll_cost) VALUES (2025, '2025-02-18', '2025-02-28', '9990.000000', '749250000.0000', 'CLOSED', '2025-02-28 18:00:00', '450000.0000')");
		jdbc.update("INSERT INTO factory_raw_counts (year_number, category_id, quantity_kg, value_amount) VALUES (2025, ?, '9990.000000', '749250000.0000')", factory + 100);
		jdbc.update("INSERT INTO factory_raw_count_layers (year_number, category_id, purchase_item_id, quantity_kg, unit_cost_per_kg, value_amount) VALUES (2025, ?, ?, '8990.000000', '75000.0000', '674250000.0000')", factory + 100, factory + 200);
		jdbc.update("INSERT INTO factory_raw_count_layers (year_number, category_id, purchase_item_id, quantity_kg, unit_cost_per_kg, value_amount) VALUES (2025, ?, 802, '1000.000000', '75000.0000', '75000000.0000')", factory + 100);
		jdbc.update("INSERT INTO factory_scrap_sales (id, shop_id, sale_date, buyer_name, seller_name, quantity_kg, unit_price, total_amount) VALUES (901, ?, '2025-02-20', 'Khách phế liệu', 'Hải', '10.000000', '10000.0000', '100000.0000')", factory);
		jdbc.update("INSERT INTO financial_transactions (id, shop_id, transaction_code, transaction_date, transaction_type, category, amount, reference_type, reference_id) VALUES (991, ?, 'SCRAP-TEST', '2025-02-20', 'INCOME', 'OTHER_INCOME', '100000.0000', 'FACTORY_SCRAP_SALE', 901)", factory);
		jdbc.update("INSERT INTO factory_scrap_payments (scrap_sale_id, payment_date, amount, payment_method, collected_by, financial_transaction_id) VALUES (901, '2025-02-20', '100000.0000', 'CASH', 'Thuấn', 991)");

		var mapper = new ObjectMapper();
		for (long shop : jdbc.queryForList("SELECT id FROM shops ORDER BY id", Long.class)) {
			BigDecimal raw = new BigDecimal(shop == factory ? "9990.000000" : "8000.000000");
			BigDecimal rawValue = raw.multiply(new BigDecimal("75000")).setScale(4);
			jdbc.update("INSERT INTO product_categories (shop_id, name) VALUES (?, 'Loại thứ hai')", shop);
			jdbc.update("INSERT INTO year_end_balances (shop_id, year_number, period_from, period_to, inventory_kg, inventory_value, customer_debt, supplier_debt, profit, closed_at) VALUES (?, 2025, '2025-02-18', '2025-02-28', ?, ?, ?, '750000000.0000', ?, '2025-02-28 18:00:00')",
					shop, raw.toPlainString(), rawValue.toPlainString(),
					shop == factory ? "50000000.0000" : "0.0000",
					shop == factory ? "23900000.0000" : "25000000.0000");
			jdbc.update("INSERT INTO year_end_inventory_categories (shop_id, year_number, category_id, category_name, raw_kg) VALUES (?, 2025, ?, 'Nhôm thử', ?)",
					shop, shop + 100, raw.toPlainString());
			var snapshot = new MonthlyBookController.Snapshot(
					2025, "2025-02", LocalDate.of(2025, 2, 18), LocalDate.of(2025, 2, 28),
					List.of(new MonthlyBookController.Count(shop + 100, "Nhôm thử", raw, BigDecimal.ZERO, null, rawValue)),
					new BigDecimal("100000000"),
					new BigDecimal(shop == factory ? "825000000" : "750000000"),
					new BigDecimal(shop == factory ? "450000" : "0"),
					true, BigDecimal.ZERO, rawValue,
					new BigDecimal(shop == factory ? "0" : "75000000"),
					new BigDecimal(shop == factory ? "23800000" : "25000000"),
					null, null, null);
			jdbc.update("INSERT INTO monthly_books (shop_id, month_start, period_year, snapshot_json, closed_at) VALUES (?, '2025-02-01', 2025, ?, '2025-02-28 18:00:00')",
					shop, mapper.writeValueAsString(snapshot));
		}

		byte[] key = new byte[32];
		Arrays.fill(key, (byte) 7);
		var recovery = mock(RecoveryKeyService.class);
		when(recovery.key()).thenReturn(key);
		var settings = mock(SettingsService.class);
		when(settings.get()).thenReturn(new ShopSettings("Test", "", "", "23:00", 30, directory.resolve("backups").toString()));
		var service = new BackupService(jdbc, source, settings, mock(AuditService.class),
				Clock.systemUTC(), recovery, new EncryptedBackupCodec(), mock(BackupFrequencyService.class), mock(CloudBackupService.class));
		ReflectionTestUtils.setField(service, "imageDirectory", images.toString());
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(
						new AuthenticatedAdmin(1000L, "test", false, UserRole.ADMIN, null), null, List.of()));

		var backup = service.createManualBackup();
		assertEquals("SUCCESS", backup.status());
		Path archive = service.verifiedArchive(backup.id());
		assertEquals(backup.checksumSha256(),
				HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive))));

		var plain = new ByteArrayOutputStream();
		new EncryptedBackupCodec().decrypt(archive, key, plain);
		String dump = plain.toString(StandardCharsets.UTF_8);

		byte[] wrongKey = new byte[32];
		Arrays.fill(wrongKey, (byte) 8);
		assertThrows(IOException.class, () -> new EncryptedBackupCodec().decrypt(archive, wrongKey, OutputStream.nullOutputStream()));

		Path truncated = directory.resolve("truncated.ndbak");
		byte[] validArchive = Files.readAllBytes(archive);
		Files.write(truncated, Arrays.copyOf(validArchive, validArchive.length / 2));
		assertThrows(IOException.class, () -> new EncryptedBackupCodec().decrypt(truncated, key, OutputStream.nullOutputStream()));

		var staged = stagedRestore(recovery).prepare(archive, null);
		var restoredSource = SqliteDatabase.at(Path.of(staged.profilePath()).resolveSibling(staged.databaseName() + ".sqlite"));
		var restored = new JdbcTemplate(restoredSource);
		for (String table : List.of("shops", "products", "product_categories", "product_units", "stock_balances",
				"customers", "stock_documents", "stock_document_items", "stock_movements", "financial_transactions",
				"sales_payments", "employees", "employee_pay_rates", "attendance_records", "overtime_records",
				"payroll_periods", "payroll_details", "payroll_advance_entries",
				"monthly_books", "year_end_balances", "year_end_inventory_categories",
				"factory_year_counts", "factory_raw_counts", "factory_raw_count_layers",
				"factory_scrap_sales", "factory_scrap_payments")) {
			assertEquals(jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Long.class),
					restored.queryForObject("SELECT COUNT(*) FROM " + table, Long.class), table);
			assertEquals(
					canonicalRows(jdbc, table),
					canonicalRows(restored, table),
					table + " complete rows");
		}
		assertEquals(
				jdbc.queryForList("SELECT id, created_at, updated_at FROM products ORDER BY id"),
				restored.queryForList("SELECT id, created_at, updated_at FROM products ORDER BY id"),
				"Restore must preserve historical timestamps");
		assertArrayEquals(image, Files.readAllBytes(Path.of(staged.imageDirectory()).resolve(imageName)));

		Path missingImage = directory.resolve("missing-image.ndbak");
		new EncryptedBackupCodec().encrypt(dump.replaceAll("(?m)^-- IMAGE .*\\r?\\n", "").getBytes(StandardCharsets.UTF_8), key, missingImage);
		assertThrows(IOException.class, () -> stagedRestore(recovery).prepare(missingImage, null),
				"An imported product must not silently reference a missing image");

		// Non-login historical actors stay disabled; the three operator accounts keep their hashes.
		jdbc.update("INSERT INTO admin_users (id, username, password_hash) VALUES (101, 'test-actor', 'not-a-login-hash')");
		jdbc.update("UPDATE payroll_periods SET status = 'CLOSED', closed_at = '2025-02-28', closed_by_admin_id = 101 WHERE id = 101");
		jdbc.update("UPDATE payroll_periods SET reopened_by_admin_id = 101, reopened_at = '2025-02-27' WHERE id = 101");
		jdbc.update("INSERT INTO attendance_day_locks (work_date, locked_at, locked_by_admin_id) VALUES ('2025-02-18', '2025-02-18 18:00:00', 101)");
		jdbc.update("INSERT INTO customer_leads (full_name, phone, contacted_by_admin_id) VALUES ('Khách lịch sử', '0900000000', 101)");
		jdbc.update("INSERT INTO audit_logs (admin_user_id, action, entity_type, entity_id, description) VALUES (101, 'CLOSE_PAYROLL', 'payroll_periods', '101', 'Đã chốt tháng 02/2025')");

		var closedBackup = service.createManualBackup();
		assertEquals("SUCCESS", closedBackup.status());
		Path closedArchive = service.verifiedArchive(closedBackup.id());
		var closedPlain = new ByteArrayOutputStream();
		new EncryptedBackupCodec().decrypt(closedArchive, key, closedPlain);
		String closedDump = closedPlain.toString(StandardCharsets.UTF_8);
		assertFalse(closedDump.contains("not-a-login-hash"), "Never archive a non-login actor hash");

		var closedResult = stagedRestore(recovery).prepare(closedArchive, null);
		var closedRestoredSource = SqliteDatabase.at(Path.of(closedResult.profilePath()).resolveSibling(closedResult.databaseName() + ".sqlite"));
		var closedRestored = new JdbcTemplate(closedRestoredSource);
		closedRestored.setExceptionTranslator(SqliteDatabase.exceptionTranslator(closedRestoredSource));

		for (String account : List.of("admin", "phanphoi", "xuong")) {
			assertEquals(
					jdbc.queryForObject("SELECT password_hash FROM admin_users WHERE username = ?", String.class, account),
					closedRestored.queryForObject("SELECT password_hash FROM admin_users WHERE username = ?", String.class, account));
			assertTrue(encoder.matches("existing-password-123",
					closedRestored.queryForObject("SELECT password_hash FROM admin_users WHERE username = ?", String.class, account)));
		}
		assertEquals(101L, closedRestored.queryForObject("SELECT closed_by_admin_id FROM payroll_periods WHERE id = 101", Long.class));
		assertEquals("test-actor", closedRestored.queryForObject("SELECT historical_username FROM admin_users WHERE id = 101", String.class));
		assertEquals(0, closedRestored.queryForObject("SELECT is_active FROM admin_users WHERE id = 101", Integer.class));
		assertNotEquals("test-actor", closedRestored.queryForObject("SELECT username FROM admin_users WHERE id = 101", String.class));
		assertThrows(DataAccessException.class,
				() -> closedRestored.update("UPDATE admin_users SET is_active = 1 WHERE id = 101"),
				"Historical identities can never become login accounts");
		assertEquals(101L, closedRestored.queryForObject("SELECT locked_by_admin_id FROM attendance_day_locks WHERE work_date = '2025-02-18'", Long.class));
		assertEquals(101L, closedRestored.queryForObject("SELECT contacted_by_admin_id FROM customer_leads WHERE phone = '0900000000'", Long.class));
		assertEquals(jdbc.queryForList("SELECT * FROM audit_logs"), closedRestored.queryForList("SELECT * FROM audit_logs"));

		// New-machine isolation: staging restore never mutates an unrelated active SQLite database.
		var newMachineSource = SqliteDatabase.at(directory.resolve("new-machine.sqlite"));
		Flyway.configure().dataSource(newMachineSource).locations("classpath:db/sqlite").load().migrate();
		var newMachine = new JdbcTemplate(newMachineSource);
		newMachine.update("INSERT INTO admin_users (id, username, password_hash) VALUES (101, 'different-machine-owner', 'not-the-old-password')");
		var machineUsers = newMachine.queryForList("SELECT * FROM admin_users");
		var newMachineResult = stagedRestore(recovery).prepare(closedArchive, null);
		assertEquals(machineUsers, newMachine.queryForList("SELECT * FROM admin_users"));
		String profileJson = Files.readString(Path.of(newMachineResult.profilePath()));
		assertTrue(profileJson.contains(newMachineResult.databaseName()));
		assertTrue(profileJson.contains("jdbc:sqlite:"));
	}

	private static List<String> canonicalRows(JdbcTemplate template, String table) {
		return template.queryForList("SELECT * FROM " + table).stream()
				.map(row -> row.entrySet().stream()
						.map(entry -> entry.getKey() + "=" + canonicalValue(entry.getValue()))
						.sorted()
						.toList()
						.toString())
				.sorted()
				.toList();
	}

	private static String canonicalValue(Object value) {
		if (value == null) return "null";
		String text = value.toString();
		if (text.matches("-?\\d+\\.\\d+")) {
			return new BigDecimal(text).stripTrailingZeros().toPlainString();
		}
		return text;
	}
}
