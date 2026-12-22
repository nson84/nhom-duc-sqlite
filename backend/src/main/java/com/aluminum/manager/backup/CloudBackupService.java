package com.aluminum.manager.backup;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

@Service
public class CloudBackupService {
	private static final int CLOUD_BACKUP_LIMIT = 50;
	private static final Pattern MANAGED_KEY = Pattern.compile("backups/aluminum-[a-z-]+-([0-9]{8}-[0-9]{6}-[0-9]{3})\\.ndbak");
	private static final Comparator<String> NEWEST_FIRST = Comparator.comparing(CloudBackupService::backupTimestamp)
			.thenComparing(Comparator.naturalOrder()).reversed();
	private static final String MANIFEST_SUFFIX = ".manifest.json";
	private static final String SYNC_ERROR = "Có bản sao chưa đồng bộ; chưa dọn các bản cũ trên R2";
	private static final String PRUNE_ERROR = "Chưa dọn được bản cũ trên R2; kiểm tra quyền xóa và trạng thái các bản cần giữ";
	public record CloudObject(String key, long size, Instant uploadedAt) {}
	public record CloudStatus(boolean configured, int pending, String latestKey, String lastError, int retentionLimit, boolean dailyRetention) {}
	private record LocalBackup(Path path, String checksum) {
		String key() { return "backups/" + path.getFileName(); }
	}

	private final JdbcTemplate jdbc;
	private final R2CloudService cloud;
	private final EncryptedBackupCodec codec;
	private final RecoveryKeyService recoveryKey;
	private volatile String lastError;
	@org.springframework.beans.factory.annotation.Value("${aluminum.backup.scheduled-enabled:true}")
	private boolean scheduledEnabled = true;

	CloudBackupService(JdbcTemplate jdbc, R2CloudService cloud, EncryptedBackupCodec codec, RecoveryKeyService recoveryKey) {
		this.jdbc = jdbc;
		this.cloud = cloud;
		this.codec = codec;
		this.recoveryKey = recoveryKey;
	}

	public CloudStatus status() {
		List<LocalBackup> local = localBackups();
		if (!cloud.settings().configured())
			return new CloudStatus(false, uploadCandidates(local, List.of()).size(), null, null, CLOUD_BACKUP_LIMIT, true);
		try {
			List<CloudObject> objects = list();
			var keys = objects.stream().map(CloudObject::key).collect(Collectors.toSet());
			long pending = uploadCandidates(local, objects).stream().filter(b -> !keys.contains(b.key())).count();
			String latest = keys.stream().filter(CloudBackupService::isManaged).min(NEWEST_FIRST).orElse(null);
			return new CloudStatus(true, (int) pending, latest, lastError, CLOUD_BACKUP_LIMIT, true);
		} catch (Exception e) {
			return new CloudStatus(true, uploadCandidates(local, List.of()).size(), null,
					"Không truy cập được R2; sẽ thử lại khi có kết nối", CLOUD_BACKUP_LIMIT, true);
		}
	}

	public List<CloudObject> list() {
		if (!cloud.settings().configured()) return List.of();
		String bucket = cloud.settings().bucket();
		return cloud.withClient(client -> list(client, bucket));
	}

	private static List<CloudObject> list(S3Client client, String bucket) {
		List<CloudObject> result = new ArrayList<>();
		String token = null;
		do {
			var page = client.listObjectsV2(ListObjectsV2Request.builder().bucket(bucket)
					.prefix("backups/").continuationToken(token).build());
			for (var object : page.contents()) {
				if (object.key().endsWith(".ndbak"))
					result.add(new CloudObject(object.key(), object.size(), object.lastModified()));
			}
			token = page.nextContinuationToken();
		} while (token != null);
		result.sort((a, b) -> b.uploadedAt().compareTo(a.uploadedAt()));
		return result;
	}

	public synchronized int syncPending() {
		var settings = cloud.settings();
		if (!settings.configured()) return 0;
		try {
			return cloud.withClient(client -> sync(client, settings));
		} catch (RuntimeException e) {
			lastError = SYNC_ERROR;
			return 0;
		}
	}

	private int sync(S3Client client, R2CloudService.Settings settings) {
		if (!settings.equals(cloud.settings())) throw new IllegalStateException("Cấu hình R2 đã thay đổi");
		String bucket = settings.bucket();
		List<CloudObject> existing = list(client, bucket);
		int uploaded = 0;
		boolean failed = false;
		var candidates = uploadCandidates(localBackups(), existing);
		for (LocalBackup backup : candidates) {
			try {
				if (upload(client, bucket, backup)) uploaded++;
			} catch (Exception e) {
				failed = true;
			}
		}
		lastError = failed ? SYNC_ERROR : null;
		if (!failed) {
			try {
				pruneCloud(client, settings, uploaded == 0 ? existing : list(client, bucket), candidates);
			} catch (RuntimeException e) {
				lastError = PRUNE_ERROR;
			}
		}
		return uploaded;
	}

	private boolean upload(S3Client client, String bucket, LocalBackup backup) throws IOException {
		String key = backup.key();
		var head = headOrNull(client, bucket, key);
		boolean changed = head == null;
		if (changed) {
			if (!backup.checksum().equalsIgnoreCase(sha256(backup.path())))
				throw new IllegalStateException("Checksum bản local không khớp");
			codec.decrypt(backup.path(), recoveryKey.key(), OutputStream.nullOutputStream());
			client.putObject(PutObjectRequest.builder().bucket(bucket).key(key)
					.metadata(Map.of("sha256", backup.checksum(), "format", "ndbak-v1"))
					.contentType("application/octet-stream").build(), RequestBody.fromFile(backup.path()));
			head = headOrNull(client, bucket, key);
		}
		if (head == null || !backup.checksum().equalsIgnoreCase(head.metadata().get("sha256"))
				|| head.contentLength() != Files.size(backup.path()))
			throw new IllegalStateException("R2 trả về kích thước hoặc checksum không khớp");
		putManifestIfMissing(client, bucket, key, backup);
		return changed;
	}

	private static List<LocalBackup> uploadCandidates(List<LocalBackup> local, List<CloudObject> remote) {
		var byKey = new LinkedHashMap<String, LocalBackup>();
		for (LocalBackup backup : local) {
			if (isManaged(backup.key()) && Files.isRegularFile(backup.path())) byKey.putIfAbsent(backup.key(), backup);
		}
		return dailyKeys(Stream.concat(byKey.keySet().stream(), remote.stream().map(CloudObject::key)))
				.stream().map(byKey::get).filter(Objects::nonNull).toList();
	}

	// BackupService names archives using the shop clock. Upload time can be days later after an outage.
	private static List<String> dailyKeys(Stream<String> keys) {
		var newestByDay = new LinkedHashMap<String, String>();
		for (String key : keys.filter(CloudBackupService::isManaged).sorted(NEWEST_FIRST).toList()) {
			newestByDay.putIfAbsent(backupTimestamp(key).substring(0, 8), key);
			if (newestByDay.size() == CLOUD_BACKUP_LIMIT) break;
		}
		return List.copyOf(newestByDay.values());
	}

	private void pruneCloud(S3Client client, R2CloudService.Settings settings, List<CloudObject> objects,
			List<LocalBackup> candidates) {
		String bucket = settings.bucket();
		var managed = objects.stream().filter(object -> isManaged(object.key())).toList();
		var retained = Set.copyOf(dailyKeys(managed.stream().map(CloudObject::key)));
		if (managed.size() == retained.size()) return;
		if (candidates.stream().anyMatch(backup -> !retained.contains(backup.key())))
			throw new IllegalStateException("Danh sách R2 đã thay đổi trong lúc đồng bộ");
		for (CloudObject keep : managed) {
			if (!retained.contains(keep.key())) continue;
			var head = headOrNull(client, bucket, keep.key());
			if (head == null || keep.size() <= 0 || head.contentLength() != keep.size()
					|| !head.metadata().getOrDefault("sha256", "").matches("(?i)[0-9a-f]{64}")
					|| headOrNull(client, bucket, keep.key() + MANIFEST_SUFFIX) == null)
				throw new IllegalStateException("Chưa xác minh được các bản cần giữ trên R2");
		}
		if (!settings.equals(cloud.settings())) throw new IllegalStateException("Cấu hình R2 đã thay đổi");
		for (CloudObject old : managed) {
			if (retained.contains(old.key())) continue;
			// Delete the manifest first so a failed archive deletion can be retried with the same listing.
			client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(old.key() + MANIFEST_SUFFIX).build());
			client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(old.key()).build());
		}
	}

	private static boolean isManaged(String key) {
		return MANAGED_KEY.matcher(key).matches();
	}

	private static String backupTimestamp(String key) {
		var match = MANAGED_KEY.matcher(key);
		if (!match.matches()) throw new IllegalArgumentException("Tên bản sao trên R2 không hợp lệ");
		return match.group(1);
	}

	public Path download(String key) throws IOException {
		validateKey(key);
		String bucket = cloud.settings().bucket();
		Path directory = Path.of(System.getenv().getOrDefault("APPDATA", System.getProperty("user.home")),
				"AluminumManager", "cloud-downloads");
		Files.createDirectories(directory);
		Path target = directory.resolve(key.substring("backups/".length()));
		Path temp = Files.createTempFile(directory, "r2-download-", ".tmp");
		try {
			cloud.withClient(client -> {
				var head = client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
				try (var out = Files.newOutputStream(temp)) {
					client.getObject(software.amazon.awssdk.services.s3.model.GetObjectRequest.builder()
						.bucket(bucket).key(key).build(), software.amazon.awssdk.core.sync.ResponseTransformer.toOutputStream(out));
				} catch (IOException e) { throw new IllegalStateException(e); }
				try {
					if (Files.size(temp) != head.contentLength() || !sha256(temp).equalsIgnoreCase(head.metadata().get("sha256")))
						throw new IllegalStateException("Bản tải xuống không khớp checksum R2");
				} catch (IOException e) { throw new IllegalStateException(e); }
				return null;
			});
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
			return target;
		} finally { Files.deleteIfExists(temp); }
	}

	public void verify(Path archive, String suppliedKey) throws IOException {
		byte[] key = suppliedKey == null || suppliedKey.isBlank()
				? recoveryKey.key() : RecoveryKeyService.parse(suppliedKey);
		var markers = new ArchiveMarkerCheck();
		codec.decrypt(archive, key, markers);
		markers.requireComplete();
	}

	/** Verify the existing V2 envelope without retaining the decompressed SQL or images. */
	private static final class ArchiveMarkerCheck extends OutputStream {
		private static final byte[] HEADER = "-- ALUMINUM_MANAGER_BACKUP_V2".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
		private static final byte[] FOOTER = "-- ALUMINUM_MANAGER_BACKUP_END".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
		private final byte[] tail = new byte[FOOTER.length];
		private int headerRead;
		private int next;
		private int tailSize;
		private boolean validFooter;

		@Override public void write(int value) throws IOException {
			int b = value & 0xff;
			if (headerRead < HEADER.length) {
				if (b != (HEADER[headerRead++] & 0xff))
					throw new IOException("Nội dung backup thiếu đầu hoặc cuối");
			}
			tail[next] = (byte) b;
			next = (next + 1) % tail.length;
			if (tailSize < tail.length) tailSize++;
			// Match String.trim() from the previous implementation: ignore only
			// trailing characters <= U+0020, not arbitrary Unicode whitespace.
			if (b <= 0x20) return;
			validFooter = tailSize == tail.length && b == FOOTER[FOOTER.length - 1];
			if (validFooter) {
				for (int i = 0; i < FOOTER.length; i++) {
					if (tail[(next + i) % tail.length] != FOOTER[i]) {
						validFooter = false;
						break;
					}
				}
			}
		}

		void requireComplete() throws IOException {
			if (headerRead != HEADER.length || !validFooter)
				throw new IOException("Nội dung backup thiếu đầu hoặc cuối");
		}
	}

	@Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
	public void retryPending() {
		if (!scheduledEnabled) return;
		if (cloud.settings().configured()) syncPending();
	}

	@Async
	public void syncAfterBackup() {
		retryPending();
	}

	private List<LocalBackup> localBackups() {
		return jdbc.query("SELECT backup_path, checksum_sha256 FROM backup_logs WHERE status = 'SUCCESS' AND backup_path LIKE '%.ndbak' ORDER BY id DESC LIMIT 200",
				(rs, i) -> new LocalBackup(Path.of(rs.getString(1)), rs.getString(2)));
	}

	private static software.amazon.awssdk.services.s3.model.HeadObjectResponse headOrNull(
			software.amazon.awssdk.services.s3.S3Client client, String bucket, String key) {
		try { return client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build()); }
		catch (S3Exception e) { if (e.statusCode() == 404) return null; throw e; }
	}

	private static void putManifestIfMissing(software.amazon.awssdk.services.s3.S3Client client,
			String bucket, String key, LocalBackup backup) {
		String manifestKey = key + MANIFEST_SUFFIX;
		if (headOrNull(client, bucket, manifestKey) != null) return;
		String json = "{\"formatVersion\":1,\"encryption\":\"AES-256-GCM\",\"compression\":\"GZIP\","
				+ "\"sha256\":\"" + backup.checksum() + "\",\"sizeBytes\":" + backup.path().toFile().length() + "}";
		client.putObject(PutObjectRequest.builder().bucket(bucket).key(manifestKey)
				.contentType("application/json").build(), RequestBody.fromString(json));
		if (headOrNull(client, bucket, manifestKey) == null)
			throw new IllegalStateException("Chưa xác minh được manifest trên R2");
	}

	private static void validateKey(String key) {
		if (key == null || !key.matches("backups/aluminum-[a-z-]+-[0-9-]+\\.ndbak"))
			throw new IllegalArgumentException("Tên bản sao trên R2 không hợp lệ");
	}

	private static String sha256(Path file) throws IOException {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			try (var in = Files.newInputStream(file)) { in.transferTo(new java.security.DigestOutputStream(OutputStream.nullOutputStream(), digest)); }
			return HexFormat.of().formatHex(digest.digest());
		} catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
	}
}
