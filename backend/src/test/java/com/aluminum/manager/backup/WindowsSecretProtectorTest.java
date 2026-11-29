package com.aluminum.manager.backup;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;

class WindowsSecretProtectorTest {

	@Test
	@EnabledOnOs(OS.WINDOWS)
	void windowsDpapiRoundTripsAndRejectsTamperedCiphertext() {
		var protector = new WindowsSecretProtector();
		byte[] secret = "recovery-key-dpapi-verification-32b".getBytes(StandardCharsets.UTF_8);

		byte[] protectedBytes = protector.protect(secret);
		assertFalse(Arrays.equals(secret, protectedBytes));
		assertArrayEquals(secret, protector.unprotect(protectedBytes));

		byte[] tampered = Arrays.copyOf(protectedBytes, protectedBytes.length);
		tampered[tampered.length - 1] ^= 0x5A;
		assertThrows(RuntimeException.class, () -> protector.unprotect(tampered));
	}

	@Test
	void ephemeralTestProtectorEncryptsRoundTripsAndRejectsTampering() {
		var protector = new TestSecretProtectorConfiguration.EphemeralAesGcmSecretProtector();
		byte[] secret = "recovery-key-linux-ci-verification".getBytes(StandardCharsets.UTF_8);

		byte[] protectedBytes = protector.protect(secret);
		assertFalse(Arrays.equals(secret, protectedBytes));
		assertArrayEquals(secret, protector.unprotect(protectedBytes));

		byte[] tampered = Arrays.copyOf(protectedBytes, protectedBytes.length);
		tampered[tampered.length - 1] ^= 0x5A;
		assertThrows(IllegalStateException.class, () -> protector.unprotect(tampered));
	}
}
