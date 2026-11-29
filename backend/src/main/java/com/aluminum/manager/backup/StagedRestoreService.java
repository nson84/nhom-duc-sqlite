package com.aluminum.manager.backup;

import com.aluminum.manager.config.SqliteDatabase;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Files;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Builds a separate database for archive verification. */
@Service
public class StagedRestoreService {
	public record Prepared(String databaseName, int sqlStatements, int imagesVerified, String imageDirectory, String profilePath) {}
	private final EncryptedBackupCodec codec;
	private final RecoveryKeyService recoveryKey;
	private final String activeUrl;
	private final String username;
	private final String password;
	@Value("${aluminum.restore.staging-dir:}")
	private String configuredStagingDir;

	StagedRestoreService(EncryptedBackupCodec codec, RecoveryKeyService recoveryKey,
			@Value("${spring.datasource.url}") String activeUrl,
			@Value("${spring.datasource.username:}") String username,
			@Value("${spring.datasource.password:}") String password) {
		this.codec = codec;
		this.recoveryKey = recoveryKey;
		this.activeUrl = activeUrl;
		this.username = username;
		this.password = password;
	}

	public Prepared prepare(Path archive, String suppliedKey) throws IOException {
		return prepare(archive, suppliedKey, username, password);
	}

	public Prepared prepare(Path archive, String suppliedKey, String restoreUsername, String restorePassword) throws IOException {
		boolean sqlite = activeUrl.startsWith("jdbc:sqlite:");
		if (!sqlite && (restoreUsername == null || restoreUsername.isBlank() || restorePassword == null || restorePassword.isBlank()))
			throw new IOException("Cần tài khoản MySQL có quyền tạo database thử");
		byte[] key = suppliedKey == null || suppliedKey.isBlank()
				? recoveryKey.key() : RecoveryKeyService.parse(suppliedKey);
		ByteArrayOutputStream plain = new ByteArrayOutputStream();
		codec.decrypt(archive, key, plain);
		String sql = plain.toString(StandardCharsets.UTF_8);
		if (!sql.startsWith("-- ALUMINUM_MANAGER_BACKUP_V2")
				|| !sql.trim().endsWith("-- ALUMINUM_MANAGER_BACKUP_END"))
			throw new IOException("Bản sao lưu không đầy đủ");
		Map<String, Integer> expectedRows = new HashMap<>();
		var validationLines = sql.lines().iterator();
		while (validationLines.hasNext()) {
			var insert = BackupSqlPolicy.validate(validationLines.next().trim());
			if (insert != null) expectedRows.merge(insert.table(), 1, Integer::sum);
		}
		int images = verifyImages(sql);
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
			writeImages(sql, imageDirectory);
			String stageUrl;
			int statements;
			if (sqlite) {
				Path databaseFile = stageDir.resolve(database + ".sqlite").toAbsolutePath();
				var source = SqliteDatabase.at(databaseFile);
				stageUrl = source.getUrl();
				try {
					Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
					R2CloudService.setOwnerOnly(databaseFile);
					try (var connection = source.getConnection(); var query = connection.createStatement()) {
						statements = SqliteArchiveImport.importArchive(connection, sql);
						verifyProductImages(query, imageDirectory);
					}
				} catch (Exception e) {
					throw new IOException("Khôi phục thử trên SQLite riêng thất bại: " + database, e);
				}
			} else {
				stageUrl = stagingUrl(activeUrl, database);
				statements = restoreMysql(stageUrl, restoreUsername, restorePassword, sql, expectedRows, database, imageDirectory);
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
				for (Path path : walk.sorted(java.util.Comparator.reverseOrder()).toList()) {
					Files.deleteIfExists(path);
				}
			}
		} catch (IOException ignored) {
			// Best-effort cleanup of the newly created, unactivated staging directory only.
		}
	}

	private static int restoreMysql(String stageUrl, String restoreUsername, String restorePassword, String sql,
			Map<String, Integer> expectedRows, String database, Path imageDirectory) throws IOException {
		try {
			Flyway.configure().dataSource(stageUrl, restoreUsername, restorePassword)
					.locations("classpath:db/migration").load().migrate();
		} catch (RuntimeException e) {
			throw new IOException("Không tạo được database thử; kiểm tra quyền CREATE DATABASE của tài khoản MySQL", e);
		}
		int statements = 0;
		try (var connection = DriverManager.getConnection(stageUrl, restoreUsername, restorePassword);
				Statement stmt = connection.createStatement()) {
			// The writer escapes strings using MySQL backslash escapes, independently of server defaults.
			stmt.execute("SET SESSION sql_mode = TRIM(BOTH ',' FROM REPLACE(CONCAT(',', @@SESSION.sql_mode, ','), ',NO_BACKSLASH_ESCAPES,', ','))");
			var importLines = sql.lines().iterator();
			while (importLines.hasNext()) {
				String raw = importLines.next();
				String line = raw.trim();
				if (line.isEmpty() || line.startsWith("--")) continue;
				if (line.endsWith(";")) line = line.substring(0, line.length() - 1);
				stmt.execute(line);
				statements++;
			}
			stmt.execute("SET FOREIGN_KEY_CHECKS = 1");
			if (statements < 2) throw new IOException("Không có dữ liệu để khôi phục");
			for (var expected : expectedRows.entrySet()) {
				if (!expected.getKey().matches("[a-z_]+")) throw new IOException("Tên bảng không hợp lệ");
				try (var rs = stmt.executeQuery("SELECT COUNT(*) FROM `" + expected.getKey() + "`")) {
					rs.next();
					if (rs.getInt(1) != expected.getValue())
						throw new IOException("Số dòng khôi phục không khớp: " + expected.getKey());
				}
			}
			verifyForeignKeys(connection);
			verifyProductImages(stmt, imageDirectory);
		} catch (Exception e) {
			throw new IOException("Khôi phục thử trên database riêng thất bại: " + database, e);
		}
		return statements;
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

	// Re-enabling FOREIGN_KEY_CHECKS does not validate rows imported while it was disabled.
	private static void verifyForeignKeys(java.sql.Connection connection) throws java.sql.SQLException, IOException {
		var constraints = new java.util.LinkedHashMap<String, java.util.List<String[]>>();
		try (var query = connection.prepareStatement("""
				SELECT TABLE_NAME, COLUMN_NAME, REFERENCED_TABLE_NAME, REFERENCED_COLUMN_NAME, CONSTRAINT_NAME
				FROM information_schema.KEY_COLUMN_USAGE
				WHERE TABLE_SCHEMA = DATABASE() AND REFERENCED_TABLE_NAME IS NOT NULL
				ORDER BY TABLE_NAME, CONSTRAINT_NAME, ORDINAL_POSITION
				"""); var rows = query.executeQuery()) {
			while (rows.next()) {
				String[] column = {rows.getString(1), rows.getString(2), rows.getString(3), rows.getString(4)};
				constraints.computeIfAbsent(column[0] + "." + rows.getString(5), ignored -> new java.util.ArrayList<>()).add(column);
			}
		}
		for (var constraint : constraints.entrySet()) {
			var columns = constraint.getValue();
			String nonNull = columns.stream().map(c -> "c." + identifier(c[1]) + " IS NOT NULL").collect(java.util.stream.Collectors.joining(" AND "));
			String matches = columns.stream().map(c -> "p." + identifier(c[3]) + " = c." + identifier(c[1])).collect(java.util.stream.Collectors.joining(" AND "));
			String sql = "SELECT 1 FROM " + identifier(columns.get(0)[0]) + " c WHERE " + nonNull
					+ " AND NOT EXISTS (SELECT 1 FROM " + identifier(columns.get(0)[2]) + " p WHERE " + matches + ") LIMIT 1";
			try (var query = connection.createStatement(); var rows = query.executeQuery(sql)) {
				if (rows.next()) throw new IOException("Quan hệ dữ liệu khôi phục không hợp lệ: " + constraint.getKey());
			}
		}
	}

	private static String identifier(String value) {
		return "`" + value.replace("`", "``") + "`";
	}

	static String stagingUrl(String activeUrl, String database) {
		if (!database.matches("aluminum_restore_[a-f0-9]{12}"))
			throw new IllegalArgumentException("Tên database thử không hợp lệ");
		int slash = activeUrl.indexOf('/', "jdbc:mysql://".length());
		if (!activeUrl.startsWith("jdbc:mysql://") || slash < 0)
			throw new IllegalArgumentException("Chỉ hỗ trợ MySQL Local");
		int query = activeUrl.indexOf('?', slash);
		String options = query < 0 ? "?createDatabaseIfNotExist=true" : activeUrl.substring(query);
		if (options.contains("createDatabaseIfNotExist=false"))
			options = options.replace("createDatabaseIfNotExist=false", "createDatabaseIfNotExist=true");
		else if (!options.contains("createDatabaseIfNotExist=true")) options += "&createDatabaseIfNotExist=true";
		return activeUrl.substring(0, slash + 1) + database + options;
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
