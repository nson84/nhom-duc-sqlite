package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.system.AuditService;
import com.aluminum.manager.system.SettingsService;
import com.aluminum.manager.system.ShopSettings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.util.ReflectionTestUtils;

/** Migrated from BackupCapacityMysqlIT: verifies SQLite dump capacity limits and safe failure retention. */
class BackupCapacitySqliteTest {
	@TempDir Path directory;

	@Test
	void nearLimitRestoresAndOverLimitRetainsLastValidArchiveWithoutUploadingFailure() throws Exception {
		var source = SqliteDatabase.at(directory.resolve("capacity.sqlite"));
		Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
		var jdbc = new JdbcTemplate(source);
		String payload = "x".repeat(64000);
		var batch = new ArrayList<Object[]>();
		for (int i = 0; i < 520; i++) batch.add(new Object[]{"capacity." + i, payload});
		jdbc.batchUpdate("INSERT INTO app_settings (setting_key, setting_value) VALUES (?, ?)", batch);

		var settings = mock(SettingsService.class);
		when(settings.get()).thenReturn(new ShopSettings("Test", "", "", "23:00", 30, directory.resolve("backups").toString()));
		byte[] key = new byte[32];
		Arrays.fill(key, (byte) 9);
		var recovery = mock(RecoveryKeyService.class);
		when(recovery.key()).thenReturn(key);
		var cloud = mock(CloudBackupService.class);
		var service = new BackupService(jdbc, source, settings, mock(AuditService.class),
				Clock.systemUTC(), recovery, new EncryptedBackupCodec(), mock(BackupFrequencyService.class), cloud);

		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(
						new AuthenticatedAdmin(1L, "test", false, UserRole.ADMIN, null), null, List.of()));
		try {
			var backup = service.createManualBackup();
			assertEquals("SUCCESS", backup.status());
			Path archive = service.verifiedArchive(backup.id());
			byte[] original = Files.readAllBytes(archive);

			var stagedService = new StagedRestoreService(new EncryptedBackupCodec(), recovery);
			ReflectionTestUtils.setField(stagedService, "configuredStagingDir", directory.resolve("staging").toString());
			var staged = stagedService.prepare(archive, null);
			var restored = new JdbcTemplate(SqliteDatabase.at(
					Path.of(staged.profilePath()).resolveSibling(staged.databaseName() + ".sqlite")));
			assertEquals(520, restored.queryForObject("SELECT COUNT(*) FROM app_settings WHERE setting_key LIKE 'capacity.%'", Integer.class));
			assertEquals(520L * 64000, restored.queryForObject("SELECT SUM(LENGTH(setting_value)) FROM app_settings WHERE setting_key LIKE 'capacity.%'", Long.class));

			batch.clear();
			for (int i = 520; i < 540; i++) batch.add(new Object[]{"capacity." + i, payload});
			jdbc.batchUpdate("INSERT INTO app_settings (setting_key, setting_value) VALUES (?, ?)", batch);
			var failure = assertThrows(BusinessException.class, service::createManualBackup);
			assertTrue(failure.getMessage().contains("giới hạn"));
			assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM backup_logs WHERE status = 'FAILED'", Integer.class));
			assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM backup_logs WHERE status = 'SUCCESS'", Integer.class));
			assertArrayEquals(original, Files.readAllBytes(archive));
			verify(cloud, times(1)).syncAfterBackup();
			try (var files = Files.list(directory.resolve("backups"))) {
				assertEquals(1, files.count());
			}
		} finally {
			SecurityContextHolder.clearContext();
		}
	}
}
