package com.aluminum.manager.backup;

import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * Test-only SecretProtector configuration.
 * On Windows, delegates to real WindowsSecretProtector (DPAPI).
 * On non-Windows (e.g. Linux CI runners), uses ephemeral AES-256-GCM in test scope
 * so RecoveryKeyService, BackupService, and StagedRestoreService run end-to-end without weakening production DPAPI.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestSecretProtectorConfiguration {

	@Bean
	@Primary
	SecretProtector testSecretProtector() {
		if (System.getProperty("os.name", "").toLowerCase().contains("windows")) {
			return new WindowsSecretProtector();
		}
		return new EphemeralAesGcmSecretProtector();
	}

	static final class EphemeralAesGcmSecretProtector implements SecretProtector {
		private static final int IV_BYTES = 12;
		private static final int TAG_BITS = 128;
		private final SecureRandom random = new SecureRandom();
		private final SecretKeySpec key;

		EphemeralAesGcmSecretProtector() {
			byte[] raw = new byte[32];
			random.nextBytes(raw);
			this.key = new SecretKeySpec(raw, "AES");
		}

		@Override
		public byte[] protect(byte[] plain) {
			try {
				byte[] iv = new byte[IV_BYTES];
				random.nextBytes(iv);
				Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
				cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
				byte[] encrypted = cipher.doFinal(plain);
				byte[] out = new byte[IV_BYTES + encrypted.length];
				System.arraycopy(iv, 0, out, 0, IV_BYTES);
				System.arraycopy(encrypted, 0, out, IV_BYTES, encrypted.length);
				return out;
			} catch (GeneralSecurityException e) {
				throw new IllegalStateException("Test secret protect failed", e);
			}
		}

		@Override
		public byte[] unprotect(byte[] encrypted) {
			if (encrypted == null || encrypted.length <= IV_BYTES) {
				throw new IllegalStateException("Test secret payload invalid");
			}
			try {
				byte[] iv = Arrays.copyOfRange(encrypted, 0, IV_BYTES);
				byte[] body = Arrays.copyOfRange(encrypted, IV_BYTES, encrypted.length);
				Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
				cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(TAG_BITS, iv));
				return cipher.doFinal(body);
			} catch (GeneralSecurityException e) {
				throw new IllegalStateException("Test secret unprotect failed", e);
			}
		}
	}
}
