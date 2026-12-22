package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Request;
import software.amazon.awssdk.services.s3.model.ListObjectsV2Response;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.model.S3Exception;
import software.amazon.awssdk.services.s3.model.S3Object;

class CloudBackupServiceTest {
	@TempDir Path directory;

	@Test void verifiesV2MarkersWithoutRetainingPlaintextAndRejectsInvalidArchives() throws Exception {
		byte[] key = new byte[32];
		java.util.Arrays.fill(key, (byte) 7);
		EncryptedBackupCodec codec = new EncryptedBackupCodec();
		RecoveryKeyService recovery = mock(RecoveryKeyService.class);
		when(recovery.key()).thenReturn(key);
		CloudBackupService service = new CloudBackupService(mock(JdbcTemplate.class),
				mock(R2CloudService.class), codec, recovery);
		Path archive = directory.resolve("markers.ndbak");
		String header = "-- ALUMINUM_MANAGER_BACKUP_V2\n";
		String footer = "-- ALUMINUM_MANAGER_BACKUP_END";
		var utf8 = java.nio.charset.StandardCharsets.UTF_8;
		String valid = header + "Nhôm".repeat(4000) + "\n" + footer + " \r\n\t";
		codec.encrypt(valid.getBytes(utf8), key, archive);
		assertDoesNotThrow(() -> service.verify(archive, null));
		assertDoesNotThrow(() -> service.verify(archive,
				java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(key)));
		for (String invalid : List.of("", "bad header\n" + footer, header,
				header + footer + "\nextra", header + footer + "\u00a0",
				header + footer.substring(0, footer.length() - 1))) {
			codec.encrypt(invalid.getBytes(utf8), key, archive);
			assertThrows(java.io.IOException.class, () -> service.verify(archive, null));
		}
		codec.encrypt(valid.getBytes(utf8), key, archive);
		byte[] damaged = Files.readAllBytes(archive);
		damaged[damaged.length - 1] ^= 1;
		Files.write(archive, damaged);
		assertThrows(java.io.IOException.class, () -> service.verify(archive, null));
	}

	@Test void networkFailureRemainsRetryableAndNeverReportsAnUpload() throws Exception {
		byte[] key = new byte[32]; java.util.Arrays.fill(key, (byte) 3);
		Path archive = directory.resolve("aluminum-manual-20261115-120000-002.ndbak");
		EncryptedBackupCodec codec = new EncryptedBackupCodec();
		codec.encrypt("-- ALUMINUM_MANAGER_BACKUP_V2\n-- ALUMINUM_MANAGER_BACKUP_END\n".getBytes(), key, archive);
		String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive)));
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
			RowMapper<?> mapper = inv.getArgument(1);
			var rs = mock(java.sql.ResultSet.class);
			when(rs.getString(1)).thenReturn(archive.toString());
			when(rs.getString(2)).thenReturn(checksum);
			return List.of(mapper.mapRow(rs, 0));
		});
		S3Client s3 = mock(S3Client.class);
		Set<String> stored = new HashSet<>();
		when(s3.headObject(any(HeadObjectRequest.class))).thenAnswer(inv -> {
			HeadObjectRequest request = inv.getArgument(0);
			if (!stored.contains(request.key())) throw S3Exception.builder().statusCode(404).build();
			return HeadObjectResponse.builder().contentLength(Files.size(archive)).metadata(Map.of("sha256", checksum)).build();
		});
		when(s3.listObjectsV2(any(software.amazon.awssdk.services.s3.model.ListObjectsV2Request.class)))
				.thenReturn(software.amazon.awssdk.services.s3.model.ListObjectsV2Response.builder().build());
		when(s3.putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class)))
				.thenThrow(software.amazon.awssdk.core.exception.SdkClientException.create("Test network disconnect"))
				.thenAnswer(inv -> { stored.add(((PutObjectRequest) inv.getArgument(0)).key()); return PutObjectResponse.builder().build(); });
		R2CloudService cloud = new R2CloudService(mock(SecretProtector.class), directory.resolve("unused")) {
			@Override public Settings settings() { return new Settings("https://example", "bucket", "id", true); }
			@Override <T> T withClient(Function<S3Client, T> action) { return action.apply(s3); }
		};
		RecoveryKeyService recovery = mock(RecoveryKeyService.class);
		when(recovery.key()).thenReturn(key);
		CloudBackupService service = new CloudBackupService(jdbc, cloud, codec, recovery);
		assertEquals(0, service.syncPending());
		assertNotNull(service.status().lastError());
		assertEquals(1, service.status().pending());
		assertTrue(Files.isRegularFile(archive), "Network failure must retain the local archive");
		assertEquals(1, service.syncPending());
		assertNull(service.status().lastError());
		assertEquals(2, stored.size());
	}

	@Test void uploadsEncryptedArchiveAndManifestOnlyOnce() throws Exception {
		byte[] key = new byte[32]; java.util.Arrays.fill(key, (byte) 3);
		Path archive = directory.resolve("aluminum-manual-20261115-120000-001.ndbak");
		EncryptedBackupCodec codec = new EncryptedBackupCodec();
		codec.encrypt("-- ALUMINUM_MANAGER_BACKUP_V2\n-- ALUMINUM_MANAGER_BACKUP_END\n".getBytes(), key, archive);
		String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(archive)));
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
			RowMapper<?> mapper = inv.getArgument(1);
			var rs = mock(java.sql.ResultSet.class);
			when(rs.getString(1)).thenReturn(archive.toString());
			when(rs.getString(2)).thenReturn(checksum);
			return List.of(mapper.mapRow(rs, 0));
		});
		S3Client s3 = mock(S3Client.class);
		when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenReturn(ListObjectsV2Response.builder().build());
		Set<String> stored = new HashSet<>();
		when(s3.headObject(any(HeadObjectRequest.class))).thenAnswer(inv -> {
			HeadObjectRequest request = inv.getArgument(0);
			if (!stored.contains(request.key())) throw S3Exception.builder().statusCode(404).build();
			return HeadObjectResponse.builder().contentLength(Files.size(archive))
					.metadata(Map.of("sha256", checksum)).build();
		});
		when(s3.putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class)))
				.thenAnswer(inv -> { stored.add(((PutObjectRequest) inv.getArgument(0)).key()); return PutObjectResponse.builder().build(); });
		R2CloudService cloud = new R2CloudService(mock(SecretProtector.class), directory.resolve("unused")) {
			@Override public Settings settings() { return new Settings("https://example", "bucket", "id", true); }
			@Override <T> T withClient(Function<S3Client, T> action) { return action.apply(s3); }
		};
		RecoveryKeyService recovery = mock(RecoveryKeyService.class);
		when(recovery.key()).thenReturn(key);
		CloudBackupService service = new CloudBackupService(jdbc, cloud, codec, recovery);
		assertEquals(1, service.syncPending());
		assertEquals(2, stored.size());
		assertEquals(0, service.syncPending());
		verify(s3, times(2)).putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class));
	}

	@ParameterizedTest
	@ValueSource(ints = {1, 51})
	void keepsOneVerifiedPairPerDayForUpTo50Days(int previousDays) throws Exception {
		byte[] key = new byte[32];
		EncryptedBackupCodec codec = new EncryptedBackupCodec();
		RecoveryKeyService recovery = mock(RecoveryKeyService.class);
		when(recovery.key()).thenReturn(key);
		Path latest = directory.resolve("aluminum-manual-20261214-120100-000.ndbak");
		codec.encrypt("-- ALUMINUM_MANAGER_BACKUP_V2\n-- ALUMINUM_MANAGER_BACKUP_END\n".getBytes(), key, latest);
		Path oldest = Files.copy(latest, directory.resolve("aluminum-startup-20261214-115900-000.ndbak"));
		Path offline = Files.copy(latest, directory.resolve("aluminum-manual-20261214-120030-000.ndbak"));
		long size = Files.size(latest);
		String checksum = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(latest)));
		JdbcTemplate jdbc = mock(JdbcTemplate.class);
		when(jdbc.query(anyString(), any(RowMapper.class))).thenAnswer(inv -> {
			RowMapper<?> mapper = inv.getArgument(1);
			var newestRow = mock(java.sql.ResultSet.class);
			var oldestRow = mock(java.sql.ResultSet.class);
			when(newestRow.getString(1)).thenReturn(latest.toString());
			when(oldestRow.getString(1)).thenReturn(oldest.toString());
			when(newestRow.getString(2)).thenReturn(checksum);
			when(oldestRow.getString(2)).thenReturn(checksum);
			var offlineRow = mock(java.sql.ResultSet.class);
			when(offlineRow.getString(1)).thenReturn(offline.toString());
			when(offlineRow.getString(2)).thenReturn(checksum);
			return List.of(mapper.mapRow(offlineRow, 0), mapper.mapRow(newestRow, 1), mapper.mapRow(oldestRow, 2));
		});
		S3Client s3 = mock(S3Client.class);
		Set<String> stored = new HashSet<>();
		String oldFirst = "backups/" + oldest.getFileName();
		String oldSecond = "backups/aluminum-scheduled-20261214-120000-000.ndbak";
		String missingManifest = "backups/aluminum-scheduled-20261213-235959-999.ndbak.manifest.json";
		stored.addAll(List.of(oldFirst, oldFirst + ".manifest.json", oldSecond, oldSecond + ".manifest.json",
				"backups/handcrafted.ndbak", "backups/keep.txt"));
		LocalDate today = LocalDate.of(2026, 12, 14);
		for (int i = 1; i <= previousDays; i++) {
			String day = today.minusDays(i).format(DateTimeFormatter.BASIC_ISO_DATE);
			String archive = "backups/aluminum-scheduled-" + day + "-235959-999.ndbak";
			stored.add(archive);
			if (!(archive + ".manifest.json").equals(missingManifest)) stored.add(archive + ".manifest.json");
		}
		when(s3.listObjectsV2(any(ListObjectsV2Request.class))).thenAnswer(inv -> ListObjectsV2Response.builder()
				.contents(stored.stream().map(name -> S3Object.builder().key(name).size(size)
						.lastModified(name.equals(oldFirst) ? Instant.ofEpochSecond(2) : Instant.ofEpochSecond(1)).build()).toList()).build());
		when(s3.headObject(any(HeadObjectRequest.class))).thenAnswer(inv -> {
			HeadObjectRequest request = inv.getArgument(0);
			if (!stored.contains(request.key())) throw S3Exception.builder().statusCode(404).build();
			return HeadObjectResponse.builder().contentLength(size).metadata(Map.of("sha256", checksum)).build();
		});
		when(s3.putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class)))
				.thenThrow(software.amazon.awssdk.core.exception.SdkClientException.create("Test network disconnect"))
				.thenAnswer(inv -> { stored.add(((PutObjectRequest) inv.getArgument(0)).key()); return PutObjectResponse.builder().build(); });
		when(s3.deleteObject(any(DeleteObjectRequest.class))).thenAnswer(inv -> {
			stored.remove(((DeleteObjectRequest) inv.getArgument(0)).key());
			return DeleteObjectResponse.builder().build();
		});
		R2CloudService cloud = new R2CloudService(mock(SecretProtector.class), directory.resolve("unused")) {
			@Override public Settings settings() { return new Settings("https://example", "bucket", "id", true); }
			@Override <T> T withClient(Function<S3Client, T> action) { return action.apply(s3); }
		};
		CloudBackupService service = new CloudBackupService(jdbc, cloud, codec, recovery);
		assertTrue(service.status().dailyRetention());
		assertEquals(1, service.status().pending());
		assertEquals(0, service.syncPending());
		assertTrue(stored.contains(oldSecond));
		verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
		assertEquals(1, service.syncPending());
		verify(s3, never()).deleteObject(any(DeleteObjectRequest.class));
		assertNotNull(service.status().lastError());
		stored.add(missingManifest);
		assertEquals(0, service.syncPending());
		assertNull(service.status().lastError());
		assertFalse(stored.contains(oldFirst));
		assertFalse(stored.contains(oldFirst + ".manifest.json"));
		assertFalse(stored.contains(oldSecond));
		assertFalse(stored.contains(oldSecond + ".manifest.json"));
		assertTrue(stored.contains("backups/aluminum-scheduled-20261213-235959-999.ndbak"));
		if (previousDays > 49) {
			assertTrue(stored.contains("backups/aluminum-scheduled-20261026-235959-999.ndbak"));
			assertFalse(stored.contains("backups/aluminum-scheduled-20261025-235959-999.ndbak"));
			assertFalse(stored.contains("backups/aluminum-scheduled-20261025-235959-999.ndbak.manifest.json"));
		}
		assertTrue(stored.contains("backups/" + latest.getFileName()));
		assertTrue(stored.contains("backups/handcrafted.ndbak"));
		assertTrue(stored.contains("backups/keep.txt"));
		assertEquals(Math.min(50, previousDays + 1), stored.stream().filter(name -> name.endsWith(".ndbak") && !name.endsWith("handcrafted.ndbak")).count());
		assertTrue(Files.isRegularFile(oldest));
		assertTrue(Files.isRegularFile(offline));
		assertFalse(stored.contains("backups/" + offline.getFileName()));
		assertEquals(0, service.status().pending());
		assertEquals(0, service.syncPending());
		verify(s3, times(3)).putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class));

		// A later shutdown from another session must win over any older files still on this machine.
		String shutdown = "backups/aluminum-shutdown-20261214-235959-999.ndbak";
		stored.add(shutdown);
		assertEquals(0, service.syncPending());
		assertNotNull(service.status().lastError());
		assertTrue(stored.contains("backups/" + latest.getFileName()));
		stored.add(shutdown + ".manifest.json");
		assertEquals(0, service.syncPending());
		assertFalse(stored.contains("backups/" + latest.getFileName()));
		assertFalse(stored.contains("backups/" + latest.getFileName() + ".manifest.json"));
		assertEquals(shutdown, service.status().latestKey());
		assertEquals(0, service.status().pending());
		assertEquals(0, service.syncPending());
		verify(s3, times(3)).putObject(any(PutObjectRequest.class), any(software.amazon.awssdk.core.sync.RequestBody.class));
	}
}
