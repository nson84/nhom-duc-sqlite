package com.aluminum.manager;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.auth.AuthService;
import com.aluminum.manager.auth.ChangePasswordRequest;
import com.aluminum.manager.auth.LoginRequest;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.security.JwtService;
import com.aluminum.manager.system.ReadyStatus;
import com.aluminum.manager.system.SettingsService;
import com.aluminum.manager.system.SystemController;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest
@org.springframework.context.annotation.Import(com.aluminum.manager.backup.TestSecretProtectorConfiguration.class)
@org.springframework.test.annotation.DirtiesContext(classMode = org.springframework.test.annotation.DirtiesContext.ClassMode.AFTER_CLASS)
class SqliteSpringContextTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("spring-boot.sqlite").toString());
		registry.add("aluminum.bootstrap.dev-password", () -> "dev-pass-12345");
		registry.add("aluminum.bootstrap.credential-directory", () -> tempDir.toString());
		registry.add("aluminum.desktop-backup.token-dir", () -> tempDir.toString());
		registry.add("aluminum.jwt.secret", () -> "0123456789abcdef0123456789abcdef0123456789abcdef");
		registry.add("aluminum.backup.scheduled-enabled", () -> "false");
	}

	@Autowired
	private AuthService authService;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private SettingsService settingsService;

	@Autowired
	private SystemController systemController;

	@Autowired
	private org.springframework.jdbc.core.JdbcTemplate jdbc;

	@Test
	void sqliteSearchMatchesVietnameseNamesWithoutAccents() {
		assertEquals(Boolean.TRUE, jdbc.queryForObject(
			"SELECT search_key(?) LIKE search_key(?)", Boolean.class, "Chú Quân Hường", "%CHU QUAN HUONG%"));
		assertEquals("dang", jdbc.queryForObject("SELECT search_key(?)", String.class, "Đặng"));
	}

	@Test
	void bootsFullApplicationOnSqliteWithJpaAuthSettingsAndReadiness() {
		var ready = systemController.ready();
		assertNotNull(ready);
		assertNotNull(ready.data());
		assertEquals("UP", ready.data().status());
		assertEquals("68", ready.data().schemaVersion());
		assertEquals("sqlite", ready.data().databaseEngine());
		assertEquals("spring-boot", ready.data().databaseName());

		var login = authService.login(new LoginRequest("phanphoi", "dev-pass-12345"));
		assertNotNull(login.token());
		assertEquals("DISTRIBUTION", login.role());
		assertEquals("DISTRIBUTION", login.shopCode());

		var claims = jwtService.parse(login.token());
		assertEquals("phanphoi", claims.username());

		var actor = new AuthenticatedAdmin(claims.userId(), claims.username(), false,
				com.aluminum.manager.auth.UserRole.DISTRIBUTION, "DISTRIBUTION");
		SecurityContextHolder.getContext().setAuthentication(
				new UsernamePasswordAuthenticationToken(actor, null, List.of()));
		try {
			var settings = settingsService.get();
			assertNotNull(settings);
			var updated = settingsService.update(new com.aluminum.manager.system.ShopSettings(
					"Nhôm Đúc SQLite", "Hà Nội", "0909123456", "21:30", 14, ""));
			assertEquals("Nhôm Đúc SQLite", updated.shopName());
			assertEquals(14, updated.backupRetentionDays());

			var changed = authService.changePassword(
					new ChangePasswordRequest("dev-pass-12345", "new-pass-67890"), login.token());
			assertNotNull(changed.token());
			assertThrows(BusinessException.class, () -> jwtService.parse(login.token()));

			authService.logout(changed.token());
			assertThrows(BusinessException.class, () -> jwtService.parse(changed.token()));
		} finally {
			SecurityContextHolder.clearContext();
		}
	}
}
