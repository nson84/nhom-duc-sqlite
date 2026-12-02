package com.aluminum.manager.backup;

import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.common.SqlDialect;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Statement;
import java.util.Base64;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Service;

/** Builds a separate SQLite database for archive verification. */
@Service
public class StagedRestoreService {
	public record Prepared(String databaseName, int sqlStatements, int imagesVerified, String imageDirectory, String profilePath) {}
	private final EncryptedBackupCodec codec;
	private final RecoveryKeyService recoveryKey;
	@Value("${aluminum.restore.staging-dir:}")
	private String configuredStagingDir;

	public StagedRestoreService(EncryptedBackupCodec codec, RecoveryKeyService recoveryKey) {
		this.codec = codec;
		this.recoveryKey = recoveryKey;
	}

	public Prepared prepare(Path archive, String suppliedKey) throws IOException {
		byte[] key = suppliedKey == null || suppliedKey.isBlank()
				? recoveryKey.key() : RecoveryKeyService.parse(suppliedKey);
		ByteArrayOutputStream plain = new ByteArrayOutputStream();
		codec.decrypt(archive, key, plain);
		String sql = plain.toString(StandardCharsets.UTF_8);
		if (!sql.startsWith("-- ALUMINUM_MANAGER_BACKUP_V2")
				|| !sql.trim().endsWith("-- ALUMINUM_MANAGER_BACKUP_END"))
			throw new IOException("Bản sao lưu không đầy đủ");
		var validationLines = sql.lines().iterator();
		while (validationLines.hasNext()) {
			BackupSqlPolicy.validate(validationLines.next().trim());
		}
		int images = verifyImages(sql);
		return stage(sql, images, null);
	}

	public Prepared prepareBlank(BackupDtos.BackupLogDto protection) throws IOException {
		return stage(null, 0, protection);
	}

	private Prepared stage(String sql, int images, BackupDtos.BackupLogDto protection) throws IOException {
		String database = "aluminum_restore_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
		String stagingDirectory = configuredStagingDir != null && !configuredStagingDir.isBlank()
				? configuredStagingDir
				: System.getenv("ALUMINUM_RESTORE_STAGING_DIR");
		Path stagingRoot = stagingDirectory == null || stagingDirectory.isBlank()
				? Path.of(System.getenv().getOrDefault("APPDATA", System.getProperty("user.home")),
						"AluminumManager", "restore-staging")
				: Path.of(stagingDirectory);
		Path stageDir = stagingRoot.resolve(database);
		Path imageDirectory = stageDir.resolve("image");
		Files.createDirectories(imageDirectory);
		boolean completed = false;
		try {
			R2CloudService.setOwnerOnly(stageDir);
			R2CloudService.setOwnerOnly(imageDirectory);
			if (sql != null) {
				writeImages(sql, imageDirectory);
			}
			Path databaseFile = stageDir.resolve(database + ".sqlite").toAbsolutePath();
			var source = SqliteDatabase.at(databaseFile);
			String stageUrl = source.getUrl();
			int statements = 0;
			try {
				Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
				R2CloudService.setOwnerOnly(databaseFile);
				try (var connection = source.getConnection(); var query = connection.createStatement()) {
					if (sql != null) {
						statements = SqliteArchiveImport.importArchive(connection, sql);
						ScriptUtils.executeSqlScript(connection,
								new ClassPathResource("db/sqlite/V53__normalize_product_codes.sql"));
					} else {
						try (var check = query.executeQuery("PRAGMA integrity_check")) {
							if (!check.next() || !"ok".equals(check.getString(1)) || check.next()) {
								throw new IOException("SQLite trống không vượt qua kiểm tra toàn vẹn");
							}
						}
						// Carry only the verified protection archive's catalog entry across the switch.
						try (var insert = connection.prepareStatement("""
								INSERT INTO backup_logs
								    (backup_path, started_at, completed_at, status, file_size_bytes, checksum_sha256)
								VALUES (?, ?, ?, 'SUCCESS', ?, ?)
								""")) {
							insert.setString(1, protection.backupPath());
							insert.setObject(2, SqlDialect.bindDateTime(protection.startedAt()));
							insert.setObject(3, SqlDialect.bindDateTime(protection.completedAt()));
							insert.setLong(4, protection.fileSizeBytes());
							insert.setString(5, protection.checksumSha256());
							insert.executeUpdate();
						}
					}
					verifyProductImages(query, imageDirectory);
				}
			} catch (Exception e) {
				throw new IOException("Khôi phục thử trên SQLite riêng thất bại: " + database, e);
			}
			Path profile = stageDir.resolve("verified-recovery.json");
			Files.writeString(profile, new tools.jackson.databind.ObjectMapper().writeValueAsString(Map.of(
					"databaseName", database, "jdbcUrl", stageUrl, "imageDirectory", imageDirectory.toString(), "verified", true)), StandardCharsets.UTF_8);
			R2CloudService.setOwnerOnly(profile);
			completed = true;
			return new Prepared(database, statements, images, imageDirectory.toString(), profile.toString());
		} finally {
			if (!completed) {
				cleanupFailedStaging(stagingRoot, stageDir, database);
			}
		}
	}

	private static void cleanupFailedStaging(Path stagingRoot, Path stageDir, String database) {
		try {
			Path normalizedRoot = stagingRoot.toAbsolutePath().normalize();
			Path normalizedStage = stageDir.toAbsolutePath().normalize();
			if (!normalizedStage.startsWith(normalizedRoot)
					|| !normalizedRoot.equals(normalizedStage.getParent())
					|| !database.startsWith("aluminum_restore_")
					|| !Files.exists(normalizedStage)) {
				return;
			}
			try (var walk = Files.walk(normalizedStage)) {
				for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(path);
				}
			}
		} catch (IOException ignored) {
			// Best-effort cleanup of the newly created, unactivated staging directory only.
		}
	}

	private static void verifyProductImages(Statement statement, Path imageDirectory) throws java.sql.SQLException, IOException {
		try (var rows = statement.executeQuery("SELECT image_path FROM products WHERE image_path LIKE 'product-image:%'")) {
			while (rows.next()) {
				String name = rows.getString(1).substring("product-image:".length());
				if (!name.matches("[a-f0-9-]{36}\\.[a-zA-Z0-9.+-]+") || !Files.isRegularFile(imageDirectory.resolve(name)))
					throw new IOException("Thiếu ảnh sản phẩm trong bản sao lưu: " + name);
			}
		}
	}

	private static int verifyImages(String sql) throws IOException {
		int count = 0;
		var it = sql.lines().iterator();
		while (it.hasNext()) {
			String line = it.next();
			if (!line.startsWith("-- IMAGE ")) continue;
			String[] parts = line.substring(9).split(" ", 2);
			if (parts.length != 2 || !parts[0].matches("[a-f0-9-]{36}\\.[a-zA-Z0-9.+-]+"))
				throw new IOException("Tên ảnh trong bản sao không hợp lệ");
			byte[] bytes = Base64.getDecoder().decode(parts[1]);
			if (!parts[0].startsWith(UUID.nameUUIDFromBytes(bytes).toString() + "."))
				throw new IOException("Ảnh trong bản sao không khớp nội dung");
			count++;
		}
		return count;
	}

	private static void writeImages(String sql, Path directory) throws IOException {
		var it = sql.lines().iterator();
		while (it.hasNext()) {
			String line = it.next();
			if (!line.startsWith("-- IMAGE ")) continue;
			String[] parts = line.substring(9).split(" ", 2);
			Path image = directory.resolve(parts[0]);
			Files.write(image, Base64.getDecoder().decode(parts[1]));
			R2CloudService.setOwnerOnly(image);
		}
	}
}
