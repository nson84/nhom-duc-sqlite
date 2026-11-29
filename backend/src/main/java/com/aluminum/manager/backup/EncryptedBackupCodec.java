package com.aluminum.manager.backup;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import javax.crypto.Cipher;
import javax.crypto.CipherInputStream;
import javax.crypto.CipherOutputStream;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

@Component
public class EncryptedBackupCodec {
	private static final byte[] MAGIC = { 'N', 'D', 'B', 'A', 'K', 1 };
	private static final int IV_SIZE = 12;
	private static final long MAX_PLAINTEXT_BYTES = 256L * 1024 * 1024;

	public record EncryptedResult(long sizeBytes, String sha256) {}

	@FunctionalInterface
	public interface PlaintextWriter {
		void write(OutputStream out) throws IOException;
	}

	public void encrypt(byte[] plain, byte[] key, Path target) throws IOException {
		if (plain.length > MAX_PLAINTEXT_BYTES) throw new IOException("Dữ liệu sao lưu vượt giới hạn 256 MB");
		encryptStream(key, target, out -> out.write(plain));
	}

	public EncryptedResult encryptStream(byte[] key, Path target, PlaintextWriter writer) throws IOException {
		byte[] iv = new byte[IV_SIZE];
		new SecureRandom().nextBytes(iv);
		try {
			java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
			long[] written = { 0L };
			try (OutputStream rawFile = new java.io.BufferedOutputStream(Files.newOutputStream(target), 65536)) {
				OutputStream countingDigest = new OutputStream() {
					@Override public void write(int b) throws IOException {
						digest.update((byte) b);
						rawFile.write(b);
						written[0]++;
					}
					@Override public void write(byte[] b, int off, int len) throws IOException {
						digest.update(b, off, len);
						rawFile.write(b, off, len);
						written[0] += len;
					}
					@Override public void flush() throws IOException { rawFile.flush(); }
				};
				countingDigest.write(MAGIC);
				countingDigest.write(iv);
				Cipher cipher = init(Cipher.ENCRYPT_MODE, key, iv);
				cipher.updateAAD(MAGIC);
				try (GZIPOutputStream gzip = new GZIPOutputStream(new CipherOutputStream(countingDigest, cipher))) {
					OutputStream limited = new OutputStream() {
						private long plainTotal = 0;
						@Override public void write(int b) throws IOException {
							if (++plainTotal > MAX_PLAINTEXT_BYTES) throw new IOException("Dữ liệu sao lưu vượt giới hạn 256 MB");
							gzip.write(b);
						}
						@Override public void write(byte[] b, int off, int len) throws IOException {
							plainTotal += len;
							if (plainTotal > MAX_PLAINTEXT_BYTES) throw new IOException("Dữ liệu sao lưu vượt giới hạn 256 MB");
							gzip.write(b, off, len);
						}
						@Override public void flush() throws IOException { gzip.flush(); }
					};
					writer.write(limited);
					limited.flush();
				}
				countingDigest.flush();
			}
			return new EncryptedResult(written[0], java.util.HexFormat.of().formatHex(digest.digest()));
		} catch (GeneralSecurityException e) {
			throw new IOException("Không mã hóa được bản sao lưu", e);
		}
	}

	public void decrypt(Path source, byte[] key, OutputStream target) throws IOException {
		try (InputStream file = Files.newInputStream(source)) {
			byte[] magic = file.readNBytes(MAGIC.length);
			if (!Arrays.equals(magic, MAGIC)) throw new IOException("Định dạng backup không hợp lệ");
			byte[] iv = file.readNBytes(IV_SIZE);
			if (iv.length != IV_SIZE) throw new IOException("Bản backup bị cắt cụt");
			Cipher cipher = init(Cipher.DECRYPT_MODE, key, iv);
			cipher.updateAAD(MAGIC);
			try (GZIPInputStream gzip = new GZIPInputStream(new CipherInputStream(file, cipher))) {
				copyLimited(gzip, target, MAX_PLAINTEXT_BYTES);
			}
		} catch (GeneralSecurityException e) {
			throw new IOException("Không giải mã được bản sao lưu", e);
		}
	}

	static void copyLimited(InputStream source, OutputStream target, long limit) throws IOException {
		byte[] buffer = new byte[8192];
		long total = 0;
		int read;
		while ((read = source.read(buffer)) != -1) {
			total += read;
			if (total > limit) throw new IOException("Dữ liệu giải nén vượt giới hạn an toàn");
			target.write(buffer, 0, read);
		}
	}

	private static Cipher init(int mode, byte[] key, byte[] iv) throws GeneralSecurityException {
		if (key.length != 32) throw new GeneralSecurityException("Khóa phải dài 256 bit");
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
		return cipher;
	}
}
