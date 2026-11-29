package com.aluminum.manager.backup;

import com.aluminum.manager.backup.BackupDtos.BackupLogDto;
import com.aluminum.manager.backup.BackupDtos.BackupSettingsDto;
import com.aluminum.manager.backup.BackupDtos.BackupStatusDto;
import com.aluminum.manager.backup.BackupDtos.RestoreRequest;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.security.CurrentAdmin;
import com.aluminum.manager.system.AuditService;
import com.aluminum.manager.system.SettingsService;
import com.aluminum.manager.system.ShopSettings;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BackupService {

	private static final Logger log = LoggerFactory.getLogger(BackupService.class);
	private static final String BACKUP_HEADER = "-- ALUMINUM_MANAGER_BACKUP_V2";
	private static final String BACKUP_FOOTER = "-- ALUMINUM_MANAGER_BACKUP_END";
	private static final DateTimeFormatter FILE_TS = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS");
	private static final int LOCAL_BACKUP_LIMIT = 50;

	private final JdbcTemplate jdbc;
	private final boolean sqlite;
	private final DataSource dataSource;
	private final SettingsService settingsService;
	private final AuditService audit;
	private final Clock clock;
	private final RecoveryKeyService recoveryKey;
	private final EncryptedBackupCodec codec;
	private final BackupFrequencyService frequency;
	private final CloudBackupService cloudBackups;
	@Value("${ALUMINUM_IMAGE_DIR:image}")
	private String imageDirectory;
	@Value("${aluminum.backup.scheduled-enabled:true}")
	private boolean scheduledEnabled = true;
	private boolean firstScheduledTick = true;
	// Authentication and backup history belong to this installation, not the business restore.
	private static final Set<String> LOCAL_TABLES = Set.of("flyway_schema_history", "backup_logs",
			"admin_users", "revoked_login_sessions");

	public BackupService(
			JdbcTemplate jdbc,
			DataSource dataSource,
			SettingsService settingsService,
			AuditService audit,
			Clock clock,
			RecoveryKeyService recoveryKey,
			EncryptedBackupCodec codec,
			BackupFrequencyService frequency,
			CloudBackupService cloudBackups) {
		this.jdbc = jdbc;
		this.sqlite = SqlDialect.isSqlite(dataSource);
		this.dataSource = dataSource;
		this.settingsService = settingsService;
		this.audit = audit;
		this.clock = clock;
		this.recoveryKey = recoveryKey;
		this.codec = codec;
		this.frequency = frequency;
		this.cloudBackups = cloudBackups;
	}

	@Transactional(readOnly = true)
	public List<BackupLogDto> listBackups() {
		return jdbc.query("""
				SELECT * FROM backup_logs ORDER BY started_at DESC, id DESC LIMIT 200
				""", (rs, i) -> mapLog(rs));
	}

	@Transactional(readOnly = true)
	public BackupStatusDto status() {
		ShopSettings settings = settingsService.get();
		List<BackupLogDto> latestList = jdbc.query(
				"SELECT * FROM backup_logs ORDER BY started_at DESC, id DESC LIMIT 1",
				(rs, i) -> mapLog(rs));
		BackupLogDto latest = latestList.isEmpty() ? null : latestList.get(0);
		LocalDateTime next = latest == null ? LocalDateTime.now(clock)
				: latest.startedAt().plusHours(frequency.get());
		boolean failed = latest != null && "FAILED".equals(latest.status());
		String warning = failed
				? "Lần sao lưu gần nhất đã thất bại: " + (latest.errorMessage() == null ? "Không rõ lỗi" : latest.errorMessage())
				: null;
		return new BackupStatusDto(
				latest,
				failed,
				warning,
				settings.backupTime(),
				frequency.get(),
				next,
				settings.backupRetentionDays(),
				resolveBackupDirectory(settings.backupDirectory()).toAbsolutePath().toString());
	}

	@Transactional(readOnly = true)
	public BackupSettingsDto getSettings() {
		ShopSettings s = settingsService.get();
		return new BackupSettingsDto(s.backupTime(), frequency.get(), s.backupRetentionDays(), s.backupDirectory());
	}

	@Transactional
	public BackupSettingsDto updateSettings(BackupSettingsDto request) {
		ShopSettings current = settingsService.get();
		frequency.set(request.frequencyHours());
		ShopSettings updated = settingsService.update(new ShopSettings(
				current.shopName(),
				current.shopAddress(),
				current.shopPhone(),
				request.backupTime().trim(),
				request.backupRetentionDays(),
				request.backupDirectory() == null ? "" : request.backupDirectory().trim()));
		return new BackupSettingsDto(
				updated.backupTime(), frequency.get(), updated.backupRetentionDays(), updated.backupDirectory());
	}

	public BackupLogDto createManualBackup() {
		Long adminId = CurrentAdmin.get().id();
		BackupLogDto result = performBackup("manual", adminId);
		if ("FAILED".equals(result.status())) {
			throw new BusinessException(ErrorCode.INTERNAL_ERROR,
					"Sao lưu thất bại: " + result.errorMessage(), null);
		}
		return result;
	}

	public void verifyLocal(long id) {
		verifiedArchive(id);
	}

	public void createShutdownBackup() {
		if (!scheduledEnabled) return;
		BackupLogDto result = performBackup("shutdown", null);
		if ("FAILED".equals(result.status())) log.error("Sao lưu khi đóng ứng dụng thất bại: {}", result.errorMessage());
		else cloudBackups.syncPending();
	}

	public BackupLogDto createDesktopBackup(String reason) {
		if (!scheduledEnabled) throw new IllegalStateException("Sao lưu tự động đang tắt");
		if (!"startup".equals(reason) && !"shutdown".equals(reason))
			throw new IllegalArgumentException("Thời điểm sao lưu không hợp lệ");
		BackupLogDto result = performBackup(reason, null);
		if ("shutdown".equals(reason) && "SUCCESS".equals(result.status())) cloudBackups.syncPending();
		return result;
	}

	public Path verifiedArchive(long id) {
		List<BackupLogDto> rows = jdbc.query("SELECT * FROM backup_logs WHERE id = ?",
				(rs, i) -> mapLog(rs), id);
		if (rows.isEmpty() || !"SUCCESS".equals(rows.get(0).status()))
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy bản sao lưu thành công", null);
		BackupLogDto backup = rows.get(0);
		Path file = Paths.get(backup.backupPath());
		try {
			if (!Files.isRegularFile(file) || !sha256(file).equalsIgnoreCase(backup.checksumSha256()))
				throw new IOException("Checksum bản sao lưu không khớp");
			codec.decrypt(file, recoveryKey.key(), java.io.OutputStream.nullOutputStream());
		} catch (IOException e) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Bản sao lưu không giải mã hoặc kiểm tra toàn vẹn được", null);
		}
		return file;
	}

	@Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
	public void scheduledBackupTick() {
		if (!scheduledEnabled) return;
		try {
			LocalDateTime latest = jdbc.query("SELECT started_at FROM backup_logs ORDER BY started_at DESC, id DESC LIMIT 1",
					rs -> rs.next() ? SqlDialect.readDateTime(sqlite, rs, 1) : null);
			if (!backupDue(latest, LocalDateTime.now(clock), frequency.get(), firstScheduledTick)) {
				firstScheduledTick = false;
				return;
			}
			performBackup("scheduled", null);
			firstScheduledTick = false;
		} catch (Exception ex) {
			log.warn("Không chạy được lịch sao lưu tự động", ex);
		}
	}

	static boolean backupDue(LocalDateTime latest, LocalDateTime now, int frequencyHours, boolean firstTick) {
		if (latest == null) return true;
		if (firstTick && !latest.plusMinutes(5).isAfter(now)) return true;
		return !latest.plusHours(frequencyHours).isAfter(now);
	}

	public synchronized BackupLogDto restoreBackup(long backupId, RestoreRequest request) {
		if (!"KHOI PHUC".equals(request.confirmText().trim().toUpperCase())) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Cần nhập đúng chuỗi xác nhận: KHOI PHUC", null);
		}
		List<BackupLogDto> rows = jdbc.query(
				"SELECT * FROM backup_logs WHERE id = ?", (rs, i) -> mapLog(rs), backupId);
		if (rows.isEmpty()) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không tìm thấy bản ghi sao lưu", null);
		}
		BackupLogDto target = rows.get(0);
		if (!"SUCCESS".equals(target.status()) || target.backupPath() == null) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Chỉ phục hồi được từ bản sao lưu ở trạng thái thành công", null);
		}

		Path file = Paths.get(target.backupPath());
		if (!Files.isRegularFile(file)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Không tìm thấy file sao lưu trên ổ đĩa: " + target.backupPath(), null);
		}

		String content;
		byte[] bytes;
		try {
			bytes = Files.readAllBytes(file);
			content = new String(bytes, StandardCharsets.UTF_8);
		} catch (IOException ex) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không đọc được file sao lưu", null);
		}

		if (bytes.length == 0
				|| !content.startsWith(BACKUP_HEADER)
				|| !content.trim().endsWith(BACKUP_FOOTER)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"Bản sao lưu không đầy đủ, thuộc định dạng cũ hoặc bị cắt cụt; cần bản V2 để phục hồi an toàn", null);
		}

		String actualSha = sha256(bytes);
		if (target.checksumSha256() != null && !target.checksumSha256().equalsIgnoreCase(actualSha)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR,
					"File sao lưu bị hỏng hoặc đã bị chỉnh sửa (lệch SHA-256), từ chối phục hồi", null);
		}

		Long adminId = CurrentAdmin.get().id();
		BackupLogDto preBackup = performBackup("pre-restore", adminId);
		if (!"SUCCESS".equals(preBackup.status())) {
			throw new BusinessException(ErrorCode.INTERNAL_ERROR,
					"Không tạo được bản sao lưu an toàn trước khi phục hồi: " + preBackup.errorMessage(), null);
		}

		try {
			restoreImages(content);
		} catch (IOException ex) {
			throw new BusinessException(ErrorCode.INTERNAL_ERROR, "Không phục hồi được ảnh: " + ex.getMessage(), null);
		}
		executeRestoreSql(content);
		audit.record(adminId, "RESTORE_BACKUP", "backup_logs", String.valueOf(backupId),
				"Phục hồi từ " + target.backupPath() + ". Lý do: " + request.reason().trim()
						+ ". Bản sao lưu trước phục hồi: #" + preBackup.id());
		return target;
	}

	private synchronized BackupLogDto performBackup(String prefix, Long adminId) {
		ShopSettings settings = settingsService.get();
		Path dir = resolveBackupDirectory(settings.backupDirectory());
		LocalDateTime started = LocalDateTime.now(clock);
		String filename = "aluminum-" + prefix + "-" + started.format(FILE_TS) + ".ndbak";
		Path file = dir.resolve(filename);
		while (Files.exists(file)) {
			started = started.plusNanos(1_000_000L);
			filename = "aluminum-" + prefix + "-" + started.format(FILE_TS) + ".ndbak";
			file = dir.resolve(filename);
		}

		long logId = insertLog(file.toAbsolutePath().toString(), started);
		try {
			Files.createDirectories(dir);
			Path temp = Files.createTempFile(dir, "backup-", ".tmp");
			EncryptedBackupCodec.EncryptedResult encrypted;
			try {
				LocalDateTime snapshotStarted = started;
				encrypted = codec.encryptStream(recoveryKey.key(), temp, out -> {
					var writer = new BoundedDumpWriter(new java.io.BufferedWriter(
							new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8), 65536), BoundedSqlDump.MAX_CHARACTERS);
					try {
						writeDatabaseDump(snapshotStarted, writer);
					} catch (IOException io) {
						throw io;
					} catch (Exception ex) {
						throw new IOException(ex.getMessage() == null ? "Không xuất được dữ liệu sao lưu" : ex.getMessage(), ex);
					}
					writer.flush();
				});
				try { Files.move(temp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE); }
				catch (java.nio.file.AtomicMoveNotSupportedException e) {
					Files.move(temp, file);
				}
			} finally { Files.deleteIfExists(temp); }
			if (!Files.isRegularFile(file) || encrypted.sizeBytes() == 0 || Files.size(file) != encrypted.sizeBytes()) {
				throw new IOException("File sao lưu rỗng hoặc không khớp kích thước sau khi ghi");
			}
			codec.decrypt(file, recoveryKey.key(), java.io.OutputStream.nullOutputStream());
			String checksum = encrypted.sha256();
			LocalDateTime completed = LocalDateTime.now(clock);
			jdbc.update("""
					UPDATE backup_logs
					SET completed_at = ?, status = 'SUCCESS', file_size_bytes = ?, checksum_sha256 = ?
					WHERE id = ?
					""", SqlDialect.bindTimestamp(sqlite, completed), encrypted.sizeBytes(), checksum, logId);
			if (adminId != null) {
				audit.record(adminId, "CREATE_BACKUP", "backup_logs", String.valueOf(logId),
						"Sao lưu thành công (" + prefix + "): " + file.getFileName());
			}
		} catch (Exception ex) {
			log.error("Backup failed", ex);
			LocalDateTime completed = LocalDateTime.now(clock);
			jdbc.update("""
					UPDATE backup_logs
					SET completed_at = ?, status = 'FAILED', error_message = ?
					WHERE id = ?
					""", SqlDialect.bindTimestamp(sqlite, completed), ex.getMessage(), logId);
		}
		BackupLogDto result = jdbc.query("SELECT * FROM backup_logs WHERE id = ?", (rs, i) -> mapLog(rs), logId).get(0);
		if ("SUCCESS".equals(result.status())) {
			try {
				pruneLocalBackups(dir, result.id());
			} catch (Exception ex) {
				log.warn("Không dọn hết được bản sao lưu cũ", ex);
			}
			cloudBackups.syncAfterBackup();
		}
		return result;
	}

	private void writeDatabaseDump(LocalDateTime started, BoundedDumpWriter sb) throws Exception {
		sb.append(BACKUP_HEADER).append("\n");
		sb.append("-- Generated at: ").append(started).append("\n");
		sb.append("SET FOREIGN_KEY_CHECKS = 0;\n");

		try (Connection conn = dataSource.getConnection();
				Statement stmt = conn.createStatement()) {
			boolean sqlite = "SQLite".equals(conn.getMetaData().getDatabaseProductName());
			boolean deferredStarted = false;
			if (sqlite) {
				// Use DEFERRED read snapshot instead of DataSource's IMMEDIATE write lock during read-only backup.
				stmt.execute("BEGIN DEFERRED");
				deferredStarted = true;
			} else {
				conn.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
				conn.setAutoCommit(false);
				stmt.execute("START TRANSACTION WITH CONSISTENT SNAPSHOT");
			}
			try {
			// Keep the three login identities with the encrypted business backup so recovery retains passwords.
			try (ResultSet users = stmt.executeQuery("""
					SELECT id, username, role, shop_code, password_hash, is_active,
					       must_change_password, last_login_at, created_at
					FROM admin_users WHERE username IN ('admin', 'phanphoi', 'xuong') ORDER BY id
					""")) {
				while (users.next()) {
					sb.append("INSERT INTO `admin_users` (`id`, `username`, `role`, `shop_code`, `password_hash`, `is_active`, `must_change_password`, `last_login_at`, `created_at`) VALUES (")
							.append(users.getLong("id")).append(", ").append(toSqlLiteral(users.getString("username")))
							.append(", ").append(toSqlLiteral(users.getString("role")))
							.append(", ").append(toSqlLiteral(users.getString("shop_code")))
							.append(", ").append(toSqlLiteral(users.getString("password_hash")))
							.append(", ").append(users.getBoolean("is_active") ? "TRUE" : "FALSE")
							.append(", ").append(users.getBoolean("must_change_password") ? "TRUE" : "FALSE")
							.append(", ").append(toSqlLiteral(users.getObject("last_login_at")))
							.append(", ").append(toSqlLiteral(users.getObject("created_at"))).append(");\n");
				}
			}
			// Other referenced identities remain disabled historical actors.
			try (ResultSet actors = stmt.executeQuery("""
					SELECT u.id, COALESCE(u.historical_username, u.username) actor_name, u.created_at
					FROM admin_users u WHERE u.username NOT IN ('admin', 'phanphoi', 'xuong') AND u.id IN (
					    SELECT closed_by_admin_id FROM payroll_periods
					    UNION SELECT reopened_by_admin_id FROM payroll_periods
					    UNION SELECT locked_by_admin_id FROM attendance_day_locks
					    UNION SELECT contacted_by_admin_id FROM customer_leads
					    UNION SELECT admin_user_id FROM audit_logs
					) ORDER BY u.id
					""")) {
				while (actors.next()) {
					long actorId = actors.getLong("id");
					sb.append("INSERT INTO `admin_users` (`id`, `username`, `password_hash`, `is_active`, `historical_username`, `created_at`) VALUES (")
							.append(actorId).append(", ").append(toSqlLiteral("__historical_" + actorId))
							.append(", '!HISTORICAL_ACTOR', FALSE, ").append(toSqlLiteral(actors.getString("actor_name")))
							.append(", ").append(toSqlLiteral(actors.getObject("created_at"))).append(");\n");
				}
			}
			List<String> tables = new ArrayList<>();
			String listTables = sqlite
					? "SELECT name FROM sqlite_schema WHERE type = 'table' AND name NOT GLOB 'sqlite_*' ORDER BY name"
					: "SHOW FULL TABLES WHERE Table_type = 'BASE TABLE'";
			try (ResultSet rs = stmt.executeQuery(listTables)) {
				while (rs.next()) if (!LOCAL_TABLES.contains(rs.getString(1))) tables.add(rs.getString(1));
			}
			// Product insert triggers create default units; restore products before replacing those rows.
			tables.sort(java.util.Comparator.comparingInt(t -> "products".equals(t) ? 0 : 1));
			sb.append("-- Tables: ").append(String.join(",", tables)).append("\n");
			for (int i = tables.size() - 1; i >= 0; i--) {
				sb.append("DELETE FROM `").append(tables.get(i)).append("`;\n");
			}
			Set<String> images = new java.util.HashSet<>();
			for (String table : tables) {
				if ("product_units".equals(table) || "stock_balances".equals(table)) {
					sb.append("DELETE FROM `").append(table).append("`;\n");
				}
				List<String> writableCols = new ArrayList<>();
				Set<String> decimalCols = new java.util.HashSet<>();
				String columns = sqlite
						? "SELECT name AS Field, type FROM pragma_table_xinfo('" + table + "') WHERE hidden = 0 ORDER BY cid"
						: "SHOW COLUMNS FROM `" + table + "`";
				if (!table.matches("[a-z_][a-z0-9_]*")) throw new IOException("Tên bảng sao lưu không hợp lệ");
				try (ResultSet colRs = stmt.executeQuery(columns)) {
					while (colRs.next()) {
						if (sqlite) {
							String name = colRs.getString("Field");
							writableCols.add(name);
							if (colRs.getString("type").startsWith("DECIMAL_TEXT")) decimalCols.add(name);
							continue;
						}
						String extra = colRs.getString("Extra");
						// DEFAULT_GENERATED is a writable default (e.g. historical timestamps).
						// Only computed columns must be omitted from INSERT statements.
						String generation = extra == null ? "" : extra.toUpperCase(java.util.Locale.ROOT);
						if (!generation.contains("STORED GENERATED") && !generation.contains("VIRTUAL GENERATED")) {
							writableCols.add(colRs.getString("Field"));
						}
					}
				}
				String colList = String.join(", ", writableCols.stream().map(c -> "`" + c + "`").toList());
				try (ResultSet rs = stmt.executeQuery("SELECT " + colList + " FROM `" + table + "`")) {
					ResultSetMetaData meta = rs.getMetaData();
					int cols = meta.getColumnCount();
					while (rs.next()) {
						sb.append("INSERT INTO `").append(table).append("` (").append(colList).append(") VALUES (");
						for (int c = 1; c <= cols; c++) {
							if (c > 1) {
								sb.append(", ");
							}
							Object val = decimalCols.contains(writableCols.get(c - 1)) ? rs.getBigDecimal(c) : rs.getObject(c);
							if ((val instanceof byte[] binary && (long) binary.length * 2 + 3 > sb.remaining())
									|| (val instanceof String text && text.length() > sb.remaining()))
								throw new IOException("Một trường dữ liệu vượt giới hạn sao lưu an toàn");
							if (val instanceof String value && value.startsWith("product-image:")) images.add(value.substring(14));
							sb.append(toSqlLiteral(val));
						}
						sb.append(");\n");
					}
				}
			}
			for (String image : images) {
				Path imagePath = safeImagePath(image);
				long imageSize = Files.size(imagePath);
				if (imageSize > (long) sb.remaining() / 4 * 3)
					throw new IOException("Ảnh vượt dung lượng còn lại của bản sao lưu");
				sb.append("-- IMAGE ").append(image).append(' ');
				streamBase64(imagePath, sb);
				sb.append('\n');
			}
			if (sqlite) {
				stmt.execute("COMMIT");
				deferredStarted = false;
			} else {
				conn.commit();
			}
			} finally {
				if (deferredStarted) {
					try { stmt.execute("ROLLBACK"); } catch (Exception ignored) {}
				}
			}
		}

		sb.append("SET FOREIGN_KEY_CHECKS = 1;\n");
		sb.append(BACKUP_FOOTER).append("\n");
	}

	private void executeRestoreSql(String content) {
		try (Connection conn = dataSource.getConnection()) {
			if ("SQLite".equals(conn.getMetaData().getDatabaseProductName())) {
				SqliteArchiveImport.importArchive(conn, content);
				return;
			}
			String[] lines = content.split("\\r?\\n");
			boolean prevAutoCommit = conn.getAutoCommit();
			conn.setAutoCommit(false);
			try (Statement stmt = conn.createStatement()) {
				for (String rawLine : lines) {
					String line = rawLine.trim();
					if (line.isEmpty() || line.startsWith("--")) {
						continue;
					}
					if (line.endsWith(";")) {
						line = line.substring(0, line.length() - 1);
					}
					stmt.execute(line);
				}
				conn.commit();
			} catch (Exception ex) {
				conn.rollback();
				throw new BusinessException(ErrorCode.INTERNAL_ERROR,
						"Lỗi khi phục hồi dữ liệu: " + ex.getMessage(), null);
			} finally {
				try (Statement reset = conn.createStatement()) { reset.execute("SET FOREIGN_KEY_CHECKS = 1"); }
				conn.setAutoCommit(prevAutoCommit);
			}
		} catch (BusinessException ex) {
			throw ex;
		} catch (Exception ex) {
			throw new BusinessException(ErrorCode.INTERNAL_ERROR,
					"Không kết nối được cơ sở dữ liệu để phục hồi: " + ex.getMessage(), null);
		}
	}

	void pruneLocalBackups(Path directory, long newestId) throws IOException {
		Path configured = directory.toAbsolutePath().normalize();
		Path realDirectory = configured.toRealPath();
		List<BackupLogDto> backups = jdbc.query("""
				SELECT * FROM backup_logs WHERE status = 'SUCCESS' AND backup_path LIKE '%.ndbak'
				ORDER BY CASE WHEN id = ? THEN 0 ELSE 1 END, started_at DESC, id DESC
				""", (rs, i) -> mapLog(rs), newestId);
		Set<Path> seen = new java.util.HashSet<>();
		for (BackupLogDto backup : backups) {
			Path recorded = Path.of(backup.backupPath()).toAbsolutePath().normalize();
			if (!configured.equals(recorded.getParent()) ||
					!recorded.getFileName().toString().matches("aluminum-[a-z-]+-[0-9]{8}-[0-9]{6}-[0-9]{3}\\.ndbak")) continue;
			Path file = realDirectory.resolve(recorded.getFileName());
			if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS) ||
					!seen.add(file) || seen.size() <= LOCAL_BACKUP_LIMIT) continue;
			try {
				if (!sha256(file).equalsIgnoreCase(backup.checksumSha256())) {
					log.warn("Bỏ qua dọn bản sao có mã kiểm tra không khớp: {}", file);
					continue;
				}
				Files.delete(file);
				jdbc.update("UPDATE backup_logs SET status = 'PRUNED' WHERE id = ? AND status = 'SUCCESS'", backup.id());
			} catch (IOException ex) {
				log.warn("Không dọn được bản sao lưu cũ: {}", file, ex);
			}
		}
	}

	private Path safeImagePath(String name) throws IOException {
		if (!name.matches("[a-f0-9-]{36}\\.[a-zA-Z0-9.+-]+")) throw new IOException("Tên ảnh không hợp lệ");
		return Path.of(imageDirectory).toAbsolutePath().normalize().resolve(name);
	}

	private void restoreImages(String content) throws IOException {
		for (String line : content.split("\\r?\\n")) {
			if (!line.startsWith("-- IMAGE ")) continue;
			String[] parts = line.substring(9).split(" ", 2);
			if (parts.length != 2) throw new IOException("Ảnh trong bản sao lưu không đầy đủ");
			Path target = safeImagePath(parts[0]);
			byte[] bytes = Base64.getDecoder().decode(parts[1]);
			String expected = java.util.UUID.nameUUIDFromBytes(bytes).toString();
			if (!parts[0].startsWith(expected + ".")) throw new IOException("Nội dung ảnh không khớp tên");
			Files.createDirectories(target.getParent());
			Path temp = Files.createTempFile(target.getParent(), "restore-", ".tmp");
			try {
				Files.write(temp, bytes);
				Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			} finally { Files.deleteIfExists(temp); }
		}
	}

	private Path resolveBackupDirectory(String configured) {
		if (configured != null && !configured.isBlank()) {
			return Paths.get(configured.trim());
		}
		String appData = System.getenv("APPDATA");
		if (appData != null && !appData.isBlank()) {
			return Paths.get(appData, "AluminumManager", "backups");
		}
		return Paths.get("backups");
	}

	private long insertLog(String path, LocalDateTime started) {
		GeneratedKeyHolder keys = new GeneratedKeyHolder();
		jdbc.update(connection -> {
			PreparedStatement ps = connection.prepareStatement("""
					INSERT INTO backup_logs (backup_path, started_at, status)
					VALUES (?, ?, 'RUNNING')
					""", Statement.RETURN_GENERATED_KEYS);
			ps.setString(1, path);
			ps.setObject(2, SqlDialect.bindTimestamp(sqlite, started));
			return ps;
		}, keys);
		return keys.getKey().longValue();
	}

	private BackupLogDto mapLog(ResultSet rs) throws java.sql.SQLException {
		return new BackupLogDto(
				rs.getLong("id"),
				rs.getString("backup_path"),
				SqlDialect.readDateTime(sqlite, rs, "started_at"),
				SqlDialect.readDateTime(sqlite, rs, "completed_at"),
				rs.getString("status"),
				SqlDialect.readNullableLong(rs, "file_size_bytes"),
				rs.getString("checksum_sha256"),
				rs.getString("error_message"),
				SqlDialect.readDateTime(sqlite, rs, "created_at"));
	}

	private static String toSqlLiteral(Object val) {
		if (val == null) {
			return "NULL";
		}
		if (val instanceof Boolean b) {
			return b ? "1" : "0";
		}
		if (val instanceof java.math.BigDecimal decimal) {
			return decimal.toPlainString();
		}
		if (val instanceof Number n) {
			return n.toString();
		}
		if (val instanceof byte[] binary) {
			return "X'" + HexFormat.of().formatHex(binary) + "'";
		}
		if (val instanceof Timestamp ts) {
			return "'" + ts.toLocalDateTime().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")) + "'";
		}
		if (val instanceof LocalDateTime ldt) {
			return "'" + ldt.format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS")) + "'";
		}
		String str = val.toString()
				.replace("\\", "\\\\")
				.replace("'", "\\'")
				.replace("\r", "\\r")
				.replace("\n", "\\n");
		return "'" + str + "'";
	}

	private static String sha256(byte[] bytes) {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			return HexFormat.of().formatHex(md.digest(bytes));
		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static String sha256(Path file) throws IOException {
		try {
			MessageDigest md = MessageDigest.getInstance("SHA-256");
			byte[] buffer = new byte[8192];
			try (var in = Files.newInputStream(file)) {
				int read;
				while ((read = in.read(buffer)) != -1) {
					md.update(buffer, 0, read);
				}
			}
			return HexFormat.of().formatHex(md.digest());
		} catch (IOException ex) {
			throw ex;
		} catch (Exception ex) {
			throw new IllegalStateException(ex);
		}
	}

	private static void streamBase64(Path imagePath, BoundedDumpWriter sink) throws IOException {
		// 48 KB is a multiple of 3 bytes so each chunk encodes independently without padding until the final chunk.
		byte[] buffer = new byte[48 * 1024];
		var encoder = Base64.getEncoder();
		try (var in = Files.newInputStream(imagePath)) {
			while (true) {
				int offset = 0;
				while (offset < buffer.length) {
					int read = in.read(buffer, offset, buffer.length - offset);
					if (read == -1) break;
					offset += read;
				}
				if (offset == 0) break;
				byte[] chunk = offset == buffer.length ? buffer : java.util.Arrays.copyOf(buffer, offset);
				sink.append(encoder.encodeToString(chunk));
				if (offset < buffer.length) break;
			}
		}
	}

	private static final class BoundedDumpWriter {
		private final java.io.Writer delegate;
		private final int limit;
		private int written;

		BoundedDumpWriter(java.io.Writer delegate, int limit) {
			this.delegate = delegate;
			this.limit = limit;
		}

		BoundedDumpWriter append(Object value) throws IOException {
			String text = String.valueOf(value);
			if (text.length() > remaining()) {
				throw new IOException("Dữ liệu sao lưu vượt giới hạn bộ nhớ an toàn; cần sao lưu MySQL chuyên dụng cho dữ liệu lớn");
			}
			delegate.write(text);
			written += text.length();
			return this;
		}

		int remaining() {
			return limit - written;
		}

		void flush() throws IOException {
			delegate.flush();
		}
	}
}
