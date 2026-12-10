package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.config.SqliteDatabase;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ResultSetExtractor;

/** Migrated from PayrollMigrationMysqlIT & ProductionCopyUpgradeIT for SQLite Flyway V48 -> V50. */
class SqliteMigrationUpgradeTest {
	@TempDir Path directory;

	@ParameterizedTest(name = "{0}")
	@CsvSource({
			"open,              OPEN,   400000.0000, 0.0000,     0.0000,     0.0000,     0.0000,    0.0000,     400000.0000, true",
			"components,        OPEN,   400000.0000, 50000.0000, 25000.0000, 10000.0000, 5000.0000, 0.0000,     480000.0000, true",
			"closed,            CLOSED, 400000.0000, 0.0000,     0.0000,     0.0000,     0.0000,    0.0000,     400000.0000, true",
			"paid,              CLOSED, 400000.0000, 0.0000,     0.0000,     0.0000,     0.0000,    0.0000,     400000.0000, true",
			"advance,           OPEN,   400000.0000, 50000.0000, 0.0000,     0.0000,     0.0000,    50000.0000, 450000.0000, false",
			"closedPaidAdvance, CLOSED, 400000.0000, 50000.0000, 25000.0000, 10000.0000, 5000.0000, 50000.0000, 480000.0000, false"
	})
	void enforcesPayrollTotalConstraintWithoutRewritingHistory(String scenario, String status,
			String base, String overtime, String bonus, String allowance,
			String deduction, String advance, String total, boolean compatible) throws Exception {
		var source = SqliteDatabase.at(directory.resolve("payroll-" + scenario + ".sqlite"));
		Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
		var jdbc = new JdbcTemplate(source);
		jdbc.setExceptionTranslator(SqliteDatabase.exceptionTranslator(source));
		jdbc.update("INSERT INTO admin_users (id, username, password_hash) VALUES (101, 'fixture-author', 'not-a-login-hash')");
		jdbc.update("INSERT INTO employees (id, shop_id, employee_code, full_name) VALUES (101, 1, 'FIXTURE', 'Thợ thử')");
		jdbc.update("INSERT INTO payroll_periods (id, period_year, period_month, status, closed_at, closed_by_admin_id) VALUES (101, 2025, 2, ?, ?, ?)",
				status, "CLOSED".equals(status) ? "2025-02-28 18:00:00" : null, "CLOSED".equals(status) ? 101 : null);

		if (compatible) {
			jdbc.update("INSERT INTO payroll_details (id, payroll_period_id, employee_id, base_pay, overtime_pay, bonus_pay, allowances, deductions, advance_amount, total_pay, created_at) VALUES (101, 101, 101, ?, ?, ?, ?, ?, ?, ?, '2025-02-28 17:00:00')",
					base, overtime, bonus, allowance, deduction, advance, total);
			assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM payroll_details WHERE id = 101", Integer.class));
		} else {
			assertThrows(DataIntegrityViolationException.class, () -> jdbc.update(
					"INSERT INTO payroll_details (id, payroll_period_id, employee_id, base_pay, overtime_pay, bonus_pay, allowances, deductions, advance_amount, total_pay, created_at) VALUES (101, 101, 101, ?, ?, ?, ?, ?, ?, ?, '2025-02-28 17:00:00')",
					base, overtime, bonus, allowance, deduction, advance, total));
			assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM payroll_details", Integer.class));
		}
	}

	@Test
	void upgradesPopulatedV48DatabaseToLatestWithoutChangingExistingBusinessValuesAndIsIdempotent() throws Exception {
		var source = SqliteDatabase.at(directory.resolve("upgrade-v48-to-latest.sqlite"));
		Flyway.configure().dataSource(source).locations("classpath:db/sqlite").target("48").load().migrate();
		var jdbc = new JdbcTemplate(source);
		jdbc.setExceptionTranslator(SqliteDatabase.exceptionTranslator(source));

		long dist = jdbc.queryForObject("SELECT id FROM shops WHERE code = 'DISTRIBUTION'", Long.class);
		long mfg = jdbc.queryForObject("SELECT id FROM shops WHERE code = 'MANUFACTURING'", Long.class);
		jdbc.update("INSERT INTO admin_users (id, username, role, shop_code, password_hash) VALUES (10, 'admin', 'ADMIN', NULL, '$2a$10$hash')");
		jdbc.update("INSERT INTO year_period_starts (shop_id, year_number, period_from, period_name) VALUES (?, 2025, '2025-01-01', 'Kỳ 2025')", dist);
		jdbc.update("INSERT INTO shop_month_periods (shop_id, month_start, period_year, opened_at) VALUES (?, '2025-02-01', 2025, '2025-02-01 08:00:00')", dist);
		jdbc.update("INSERT INTO product_categories (id, shop_id, name) VALUES (10, ?, 'Nhôm thanh')", dist);
		jdbc.update("INSERT INTO products (id, shop_id, product_code, name, category_id, base_unit_name) VALUES (10, ?, 'NH-0001', 'Nhôm thanh 6063', 10, 'kg')", dist);
		jdbc.update("INSERT INTO customers (id, shop_id, name, phone) VALUES (10, ?, 'Công ty An Khang', '0901234567')", dist);
		jdbc.update("INSERT INTO customers (id, shop_id, name, phone) VALUES (11, ?, 'Công ty An Khang', '0909888777')", mfg);
		jdbc.update("INSERT INTO stock_documents (id, shop_id, customer_id, document_code, document_type, status, document_date, subtotal, total_amount) VALUES (10, ?, 10, 'XB-20250218-0001', 'SALE', 'CONFIRMED', '2025-02-18 09:00:00', '15000000.0000', '15000000.0000')", dist);
		jdbc.update("INSERT INTO stock_documents (id, shop_id, document_code, document_type, document_date) VALUES (11, ?, 'DC-20250218-0001', 'ADJUSTMENT_OUT', '2025-02-18 09:00:00')", dist);
		assertEquals(0, jdbc.queryForObject("SELECT paper_source FROM stock_documents WHERE id = 10", Integer.class));
		jdbc.update("INSERT INTO employees (id, shop_id, employee_code, full_name) VALUES (10, ?, 'NV-01', 'Nguyễn Văn A')", mfg);
		jdbc.update("INSERT INTO payroll_periods (id, period_year, period_month, status) VALUES (10, 2025, 2, 'OPEN')");
		jdbc.update("INSERT INTO payroll_details (id, payroll_period_id, employee_id, base_pay, overtime_pay, bonus_pay, allowances, deductions, advance_amount, total_pay) VALUES (10, 10, 10, '400000.0000', '50000.0000', '0.0000', '0.0000', '0.0000', '50000.0000', '400000.0000')");

		var tables = jdbc.queryForList("""
				SELECT name FROM sqlite_master
				WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name <> 'flyway_schema_history'
				ORDER BY name
				""", String.class);
		var columns = new LinkedHashMap<String, List<String>>();
		var before = new LinkedHashMap<String, List<String>>();
		for (String table : tables) {
			var names = jdbc.query("PRAGMA table_xinfo(" + quote(table) + ")",
					(rs, i) -> rs.getInt("hidden") == 0 ? rs.getString("name") : null)
					.stream().filter(java.util.Objects::nonNull).toList();
			if ("products".equals(table)) names = names.stream().filter(name -> !"product_code".equals(name)).toList();
			if ("stock_documents".equals(table)) names = names.stream().filter(name -> !"paper_source".equals(name)).toList();
			columns.put(table, names);
			before.put(table, rows(jdbc, table, names));
		}

		var flyway = Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load();
		int migrated = flyway.migrate().migrationsExecuted;
		assertTrue(migrated >= 2, "Expected V49 and V50 to apply");
		assertTrue(flyway.validateWithResult().validationSuccessful);
		for (String table : tables) {
			assertEquals(before.get(table), rows(jdbc, table, columns.get(table)),
					"Business history changed in " + table);
		}
		assertEquals("SP-0001", jdbc.queryForObject("SELECT product_code FROM products WHERE id = 10", String.class));
		assertEquals(1, jdbc.queryForObject("SELECT paper_source FROM stock_documents WHERE id = 10", Integer.class));
		assertEquals(0, jdbc.queryForObject("SELECT paper_source FROM stock_documents WHERE id = 11", Integer.class));
		assertEquals("ok", jdbc.queryForObject("PRAGMA integrity_check", String.class));
		assertTrue(jdbc.queryForList("PRAGMA foreign_key_check").isEmpty());
		assertEquals(0, flyway.migrate().migrationsExecuted, "A second upgrade must be idempotent");
	}

	private static String quote(String name) {
		return "\"" + name.replace("\"", "\"\"") + "\"";
	}

	private static List<String> rows(JdbcTemplate jdbc, String table, List<String> columns) {
		String select = columns.stream().map(SqliteMigrationUpgradeTest::quote).collect(Collectors.joining(", "));
		return jdbc.query("SELECT " + select + " FROM " + quote(table), (ResultSetExtractor<List<String>>) rs -> {
			var hashes = new ArrayList<String>();
			while (rs.next()) {
				var row = new StringBuilder();
				for (int i = 1; i <= columns.size(); i++) {
					Object value = rs.getObject(i);
					if (value == null) {
						row.append("N;");
						continue;
					}
					String text = value instanceof byte[] bytes ? HexFormat.of().formatHex(bytes)
							: value instanceof BigDecimal number ? number.toPlainString() : value.toString();
					row.append(text.length()).append(':').append(text).append(';');
				}
				try {
					hashes.add(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
							.digest(row.toString().getBytes(StandardCharsets.UTF_8))));
				} catch (java.security.NoSuchAlgorithmException e) {
					throw new IllegalStateException(e);
				}
			}
			Collections.sort(hashes);
			return hashes;
		});
	}
}
