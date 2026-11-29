package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.shop.ShopContext;
import com.aluminum.manager.system.SettingsService;
import com.aluminum.manager.system.ShopSettings;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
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
class BackupRetentionAuditTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("retention.sqlite").toString());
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
	@Autowired private SettingsService settings;
	@Autowired private BackupService backups;
	@Autowired private R2CloudService r2Cloud;
	@Autowired private CloudBackupService cloudBackups;
	@Autowired private StagedRestoreService stagedRestore;
	@Autowired private EncryptedBackupCodec codec;
	@Autowired private RecoveryKeyService recoveryKey;

	@AfterEach
	void clearContexts() {
		SecurityContextHolder.clearContext();
		ShopContext.clear();
	}

	private void actAsAdmin() {
		Long userId = jdbc.queryForObject("SELECT id FROM admin_users WHERE username = 'admin'", Long.class);
		var actor = new AuthenticatedAdmin(userId, "admin", false, UserRole.ADMIN, null);
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(actor, null, List.of()));
		ShopContext.clear();
	}

	@Test
	void localRetention_prunesBeyond50PreservesOutsideLegacyAndTamperedFilesAndKeepsLocalOnFailedR2Sync() throws Exception {
		Path backupDir = tempDir.resolve("managed-backups");
		Path outsideDir = tempDir.resolve("outside-dir");
		Files.createDirectories(backupDir);
		Files.createDirectories(outsideDir);

		actAsAdmin();
		var cur = settings.get();
		settings.update(new ShopSettings(cur.shopName(), cur.shopAddress(), cur.shopPhone(),
				cur.backupTime(), cur.backupRetentionDays(), backupDir.toString()));

		// Configure an unreachable R2 endpoint to simulate offline R2 sync failure
		r2Cloud.save(new R2CloudService.Input(
				"https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
				"aluminum-offline-test", "test-access-key", "test-secret-key"));

		// Seed 53 historical managed .ndbak backups + 1 outside-dir .ndbak + 1 legacy .sql + 1 tampered .ndbak
		DateTimeFormatter fileTs = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
		DateTimeFormatter dbTs = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");
		LocalDateTime base = LocalDateTime.of(2026, 1, 1, 10, 0, 0);

		Path outsideFile = outsideDir.resolve("aluminum-manual-20250101-000000-000.ndbak");
		byte[] outsideBytes = "outside-backup".getBytes(StandardCharsets.UTF_8);
		Files.write(outsideFile, outsideBytes);
		jdbc.update("""
				INSERT INTO backup_logs (backup_path, started_at, completed_at, status, file_size_bytes, checksum_sha256)
				VALUES (?, ?, ?, 'SUCCESS', ?, ?)
				""", outsideFile.toAbsolutePath().toString(), dbTs.format(base.minusDays(5)),
				dbTs.format(base.minusDays(5)), outsideBytes.length, sha256(outsideBytes));

		Path legacySql = backupDir.resolve("aluminum-manual-20250101-000000-000.sql");
		Files.writeString(legacySql, "-- legacy sql", StandardCharsets.UTF_8);

		Path tamperedOld = backupDir.resolve("aluminum-manual-20250601-000000-000.ndbak");
		Files.writeString(tamperedOld, "tampered-content", StandardCharsets.UTF_8);
		jdbc.update("""
				INSERT INTO backup_logs (backup_path, started_at, completed_at, status, file_size_bytes, checksum_sha256)
				VALUES (?, ?, ?, 'SUCCESS', 16, ?)
				""", tamperedOld.toAbsolutePath().toString(), dbTs.format(base.minusDays(2)),
				dbTs.format(base.minusDays(2)), "0".repeat(64));

		for (int i = 0; i < 53; i++) {
			LocalDateTime ts = base.plusMinutes(i);
			Path f = backupDir.resolve("aluminum-manual-" + ts.format(fileTs) + ".ndbak");
			byte[] payload = ("dummy-ndbak-" + i).getBytes(StandardCharsets.UTF_8);
			Files.write(f, payload);
			jdbc.update("""
					INSERT INTO backup_logs (backup_path, started_at, completed_at, status, file_size_bytes, checksum_sha256)
					VALUES (?, ?, ?, 'SUCCESS', ?, ?)
					""", f.toAbsolutePath().toString(), dbTs.format(ts), dbTs.format(ts), payload.length, sha256(payload));
		}

		// Create 1 real manual backup (#54) -> triggers pruneLocalBackups(dir, newestId)
		var newest = backups.createManualBackup();
		assertEquals("SUCCESS", newest.status());
		assertTrue(Files.isRegularFile(Path.of(newest.backupPath())));

		// Verify pruning results:
		// 53 seeded + 1 newest = 54 valid managed .ndbak files -> oldest 4 pruned (tamperedOld stays skipped -> 50 kept including newest + tamperedOld)
		Integer prunedCount = jdbc.queryForObject("SELECT COUNT(*) FROM backup_logs WHERE status = 'PRUNED'", Integer.class);
		assertEquals(4, prunedCount, "Exactly 4 oldest valid managed backups beyond the 50-file limit must be PRUNED");

		// Files outside managed directory, legacy .sql, and tampered checksum file MUST remain untouched
		assertTrue(Files.isRegularFile(outsideFile), "Files outside managed backup directory must never be deleted");
		assertTrue(Files.isRegularFile(legacySql), "Legacy .sql files must never be deleted");
		assertTrue(Files.isRegularFile(tamperedOld), "Files with mismatched checksum must not be deleted by pruning");

		// Failed R2 sync (unreachable endpoint / invalid dummy files) MUST keep the newest real local backup intact
		int uploaded = cloudBackups.syncPending();
		assertEquals(0, uploaded);
		assertTrue(Files.isRegularFile(Path.of(newest.backupPath())),
				"Failed R2 upload must never delete the local backup file");
		assertEquals("SUCCESS", jdbc.queryForObject("SELECT status FROM backup_logs WHERE id = ?", String.class, newest.id()));

		// Failed staging cleanup must NOT disturb an existing verified staging directory
		var verified = stagedRestore.prepare(Path.of(newest.backupPath()), null);
		Path verifiedDir = Path.of(verified.profilePath()).getParent();
		assertTrue(Files.isDirectory(verifiedDir));

		Path invalidArchive = tempDir.resolve("bad-stage.ndbak");
		String badDump = """
				-- ALUMINUM_MANAGER_BACKUP_V2
				SET FOREIGN_KEY_CHECKS = 0;
				DELETE FROM `shops`;
				INSERT INTO `shops` (`id`, `code`, `name`, `has_payroll`) VALUES (1, 'MANUFACTURING', 'Xưởng', 1);
				INSERT INTO `products` (`id`, `product_code`, `name`, `base_unit_name`, `sell_mode`, `reference_purchase_price`, `default_selling_price`, `default_selling_price_ta`, `default_selling_price_m2`, `image_path`, `is_active`, `shop_id`) VALUES (99, 'NH-BAD', 'Bad', 'kg', 'WEIGHT', 0, 0, 0, 0, 'product-image:22222222-2222-2222-2222-222222222222.png', 1, 1);
				SET FOREIGN_KEY_CHECKS = 1;
				-- ALUMINUM_MANAGER_BACKUP_END
				""";
		codec.encrypt(badDump.getBytes(StandardCharsets.UTF_8), recoveryKey.key(), invalidArchive);
		assertThrows(Exception.class, () -> stagedRestore.prepare(invalidArchive, null));
		assertTrue(Files.isDirectory(verifiedDir), "Previously verified staging directory must remain untouched");
		assertTrue(Files.isRegularFile(Path.of(verified.profilePath())));
		try (var dirs = Files.list(tempDir.resolve("staging"))) {
			assertEquals(1, dirs.filter(Files::isDirectory).count(),
					"Only the previously verified staging directory should remain; failed one must be cleaned up");
		}
	}

	private static String sha256(byte[] bytes) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
	}
}
