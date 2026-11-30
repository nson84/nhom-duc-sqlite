package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aluminum.manager.config.SqliteDatabase;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;

class StagedRestoreServiceTest {
	@TempDir Path directory;

	private StagedRestoreService service(byte[] key) {
		var recovery = mock(RecoveryKeyService.class);
		when(recovery.key()).thenReturn(key);
		var service = new StagedRestoreService(new EncryptedBackupCodec(), recovery);
		ReflectionTestUtils.setField(service, "configuredStagingDir", directory.resolve("staging").toString());
		return service;
	}

	@Test
	void stagesFreshSchemaWithOnlyTheProtectionArchiveInTheBackupCatalog() throws Exception {
		var time = LocalDateTime.of(2025, 2, 18, 10, 30);
		String backup = directory.resolve("aluminum-before-blank-restore-test.ndbak").toString();
		var protection = new BackupDtos.BackupLogDto(42L, backup, time, time, "SUCCESS", 123L, "checksum", null, time);
		var result = service(new byte[32]).prepareBlank(protection);
		Path sqlite = Path.of(result.profilePath()).resolveSibling(result.databaseName() + ".sqlite");
		var jdbc = new JdbcTemplate(SqliteDatabase.at(sqlite));
		for (String table : java.util.List.of("admin_users", "customers", "products", "product_categories",
				"stock_documents", "stock_balances", "stock_movements", "sales_payments", "financial_transactions")) {
			assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class), table);
		}
		assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM shops", Integer.class));
		assertEquals(backup, jdbc.queryForObject("SELECT backup_path FROM backup_logs", String.class));
		assertEquals(0, result.imagesVerified());
	}

	@Test
	void refusesCatalogSwitchBeforeOpeningAnyDatabaseConnection() throws Exception {
		byte[] key = new byte[32];
		Arrays.fill(key, (byte) 7);
		var archive = directory.resolve("unsafe.ndbak");
		new EncryptedBackupCodec().encrypt(
				"-- ALUMINUM_MANAGER_BACKUP_V2\nUSE aluminum_app;\n-- ALUMINUM_MANAGER_BACKUP_END\n"
						.getBytes(StandardCharsets.UTF_8), key, archive);
		var refused = assertThrows(IOException.class, () -> service(key).prepare(archive, null));
		assertTrue(refused.getMessage().contains("định dạng sao lưu an toàn"));
		assertFalse(Files.exists(directory.resolve("staging")));
	}

	@Test
	void rejectsRowsWithBrokenForeignKeysEvenWhenImportDisabledChecks() throws Exception {
		byte[] key = new byte[32];
		Arrays.fill(key, (byte) 7);
		Path archive = directory.resolve("broken-fk.ndbak");
		String sql = "-- ALUMINUM_MANAGER_BACKUP_V2\nSET FOREIGN_KEY_CHECKS = 0;\n"
				+ "INSERT INTO `sales_payments` (`document_id`, `payment_date`, `amount`, `payment_method`) VALUES (999999, '2025-02-18', 1000, 'CASH');\n"
				+ "SET FOREIGN_KEY_CHECKS = 1;\n-- ALUMINUM_MANAGER_BACKUP_END\n";
		new EncryptedBackupCodec().encrypt(sql.getBytes(StandardCharsets.UTF_8), key, archive);
		assertThrows(IOException.class, () -> service(key).prepare(archive, null));
		Path stagingRoot = directory.resolve("staging");
		if (Files.exists(stagingRoot)) {
			try (var dirs = Files.list(stagingRoot)) {
				assertEquals(0, dirs.count(), "Failed FK restore must clean up its staging directory");
			}
		}
	}

	@Test
	void restoresSqlWithLegacyEscapingAndImagesIntoFreshSqliteDatabase() throws Exception {
		byte[] key = new byte[32];
		Arrays.fill(key, (byte) 7);
		Path archive = directory.resolve("fixture.ndbak");
		byte[] image = "Test image bytes".getBytes(StandardCharsets.UTF_8);
		String imageName = UUID.nameUUIDFromBytes(image) + ".png";
		new EncryptedBackupCodec().encrypt(("-- ALUMINUM_MANAGER_BACKUP_V2\n"
				+ "SET FOREIGN_KEY_CHECKS = 0;\n"
				+ "DELETE FROM `app_settings`;\n"
				+ "INSERT INTO `app_settings` (`setting_key`, `setting_value`) VALUES ('shop.name', 'Nhôm O\\'Brien');\n"
				+ "SET FOREIGN_KEY_CHECKS = 1;\n"
				+ "-- IMAGE " + imageName + " " + Base64.getEncoder().encodeToString(image) + "\n"
				+ "-- ALUMINUM_MANAGER_BACKUP_END\n").getBytes(StandardCharsets.UTF_8), key, archive);

		var result = service(key).prepare(archive, null);
		assertTrue(result.databaseName().startsWith("aluminum_restore_"));
		assertTrue(result.sqlStatements() >= 2);
		assertEquals(1, result.imagesVerified());
		assertTrue(Files.isRegularFile(Path.of(result.profilePath())));
		Path restoredFile = Path.of(result.profilePath()).resolveSibling(result.databaseName() + ".sqlite");
		var restored = new JdbcTemplate(SqliteDatabase.at(restoredFile));
		assertEquals("Nhôm O'Brien",
				restored.queryForObject("SELECT setting_value FROM app_settings WHERE setting_key = 'shop.name'", String.class));
		assertTrue(Files.isDirectory(Path.of(result.imageDirectory())));
		assertArrayEquals(image, Files.readAllBytes(Path.of(result.imageDirectory()).resolve(imageName)));
	}
}
