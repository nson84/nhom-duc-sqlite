package com.aluminum.manager.security;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.aluminum.manager.auth.AuthService;
import com.aluminum.manager.auth.LoginRequest;
import com.aluminum.manager.backup.R2CloudService;
import com.aluminum.manager.backup.TestSecretProtectorConfiguration;
import com.aluminum.manager.catalog.CatalogDtos.ProductRequest;
import com.aluminum.manager.catalog.CatalogService;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.customer.CustomerDtos.CustomerRequest;
import com.aluminum.manager.customer.CustomerService;
import com.aluminum.manager.shop.ShopContext;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import jakarta.servlet.Filter;

@SpringBootTest
@Import(TestSecretProtectorConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class SqliteSecurityAuditTest {

	@TempDir
	static Path tempDir;

	@DynamicPropertySource
	static void sqliteProperties(DynamicPropertyRegistry registry) {
		registry.add("aluminum.sqlite.path", () -> tempDir.resolve("security-audit.sqlite").toString());
		registry.add("aluminum.bootstrap.dev-password", () -> "dev-pass-12345");
		registry.add("aluminum.bootstrap.credential-directory", () -> tempDir.resolve("creds").toString());
		registry.add("aluminum.desktop-backup.token-dir", () -> tempDir.resolve("tokens").toString());
		registry.add("aluminum.backup.recovery-key-path", () -> tempDir.resolve("recovery.bin").toString());
		registry.add("aluminum.backup.r2-config-path", () -> tempDir.resolve("r2.properties").toString());
		registry.add("aluminum.restore.staging-dir", () -> tempDir.resolve("staging").toString());
		registry.add("ALUMINUM_IMAGE_DIR", () -> tempDir.resolve("images").toString());
		registry.add("aluminum.jwt.secret", () -> "0123456789abcdef0123456789abcdef0123456789abcdef");
		registry.add("aluminum.backup.scheduled-enabled", () -> "false");
	}

	@Autowired private WebApplicationContext context;
	@Autowired private Filter springSecurityFilterChain;
	@Autowired private AuthService auth;
	@Autowired private JdbcTemplate jdbc;
	@Autowired private R2CloudService r2Cloud;
	@Autowired private CustomerService customers;
	@Autowired private CatalogService catalog;

	private MockMvc mvc;

	@BeforeEach
	void setupMvc() {
		mvc = MockMvcBuilders.webAppContextSetup(context).addFilters(springSecurityFilterChain).build();
		// Mark operational accounts as not requiring password change so API auth flows can be tested directly
		jdbc.update("UPDATE admin_users SET must_change_password = 0");
	}

	@AfterEach
	void clear() {
		SecurityContextHolder.clearContext();
		ShopContext.clear();
	}

	@Test
	void enforcesRoleBoundsCrossShopIsolationSecretProtectionAndPathTraversalGuards() throws Exception {
		String adminToken = auth.login(new LoginRequest("admin", "dev-pass-12345")).token();
		String distToken = auth.login(new LoginRequest("phanphoi", "dev-pass-12345")).token();
		String mfgToken = auth.login(new LoginRequest("xuong", "dev-pass-12345")).token();

		// 1. Unauthenticated access rejected with 401
		mvc.perform(get("/api/v1/customers")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/v1/backups/status")).andExpect(status().isUnauthorized());

		// 2. Desktop backup control rejects missing/wrong token with 403
		mvc.perform(post("/api/v1/system/desktop-backup/startup").with(req -> { req.setRemoteAddr("127.0.0.1"); return req; }))
				.andExpect(status().isForbidden());
		mvc.perform(post("/api/v1/system/desktop-backup/startup")
				.header("X-Desktop-Backup-Token", "deadbeef")
				.with(req -> { req.setRemoteAddr("127.0.0.1"); return req; }))
				.andExpect(status().isForbidden());

		// 3. Admin role bounds: allowed on backups/settings, forbidden on business endpoints
		mvc.perform(get("/api/v1/backups/status").header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isOk());
		mvc.perform(get("/api/v1/customers").header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isForbidden());
		mvc.perform(get("/api/v1/stock-documents").header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isForbidden());
		mvc.perform(get("/api/v1/employees").header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isForbidden());

		// 4. R2 secret never leaked in API response; recovery-key endpoint sets no-store
		String secretValue = "SUPER_SECRET_R2_KEY_DO_NOT_LEAK";
		r2Cloud.save(new R2CloudService.Input(
				"https://0123456789abcdef0123456789abcdef.r2.cloudflarestorage.com",
				"my-secure-bucket", "PUBLIC_KEY_ID", secretValue));
		mvc.perform(get("/api/v1/backups/cloud").header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("PUBLIC_KEY_ID")))
				.andExpect(content().string(not(containsString(secretValue))));
		mvc.perform(get("/api/v1/backups/recovery-key").header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isOk())
				.andExpect(header().string("Cache-Control", containsString("no-store")));

		// 5. Non-admin cannot access backup endpoints; Distribution cannot access payroll/employees
		mvc.perform(get("/api/v1/backups/status").header("Authorization", "Bearer " + distToken))
				.andExpect(status().isForbidden());
		mvc.perform(get("/api/v1/backups/status").header("Authorization", "Bearer " + mfgToken))
				.andExpect(status().isForbidden());
		mvc.perform(get("/api/v1/employees").header("Authorization", "Bearer " + distToken))
				.andExpect(status().isForbidden());
		mvc.perform(get("/api/v1/payroll/periods").header("Authorization", "Bearer " + distToken))
				.andExpect(status().isForbidden());
		mvc.perform(get("/api/v1/reports/payroll").header("Authorization", "Bearer " + distToken))
				.andExpect(status().isForbidden());

		// 6. Cross-shop isolation: spoofing X-Shop-Code or scope=all cannot leak other shop's customer
		Long mfgUserId = jdbc.queryForObject("SELECT id FROM admin_users WHERE username = 'xuong'", Long.class);
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				new AuthenticatedAdmin(mfgUserId, "xuong", false, com.aluminum.manager.auth.UserRole.MANUFACTURING, ShopContext.MANUFACTURING),
				null, List.of()));
		ShopContext.set(ShopContext.MANUFACTURING);
		var mfgCust = customers.create(new CustomerRequest("Khách Bí Mật Xưởng", "0901222333", null, true));
		SecurityContextHolder.clearContext();
		ShopContext.clear();

		mvc.perform(get("/api/v1/customers")
				.header("Authorization", "Bearer " + distToken)
				.header("X-Shop-Code", "MANUFACTURING")
				.param("scope", "all"))
				.andExpect(status().isOk())
				.andExpect(content().string(not(containsString("Khách Bí Mật Xưởng"))));

		mvc.perform(get("/api/v1/customers/" + mfgCust.id())
				.header("Authorization", "Bearer " + distToken)
				.header("X-Shop-Code", "MANUFACTURING"))
				.andExpect(status().isBadRequest());
		mvc.perform(get("/api/v1/customers/debt-export-customers").header("Authorization", "Bearer " + adminToken))
				.andExpect(status().isForbidden());
		mvc.perform(get("/api/v1/customers/debt-export-customers").header("Authorization", "Bearer " + mfgToken))
				.andExpect(status().isOk()).andExpect(content().string(containsString("Khách Bí Mật Xưởng")));
		mvc.perform(get("/api/v1/customers/debt-export-customers").header("Authorization", "Bearer " + distToken)
				.header("X-Shop-Code", "MANUFACTURING").param("scope", "all"))
				.andExpect(status().isOk()).andExpect(content().string(not(containsString("Khách Bí Mật Xưởng"))));

		// 7. Path traversal in product-image reference rejected at save time
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
				new AuthenticatedAdmin(mfgUserId, "xuong", false, com.aluminum.manager.auth.UserRole.MANUFACTURING, ShopContext.MANUFACTURING),
				null, List.of()));
		ShopContext.set(ShopContext.MANUFACTURING);
		assertThrows(BusinessException.class, () -> catalog.createProduct(new ProductRequest(
				"NH-TRAV", "Sản phẩm độc hại", null, "product-image:../../backup-recovery-key.bin", null, true)));
		assertThrows(BusinessException.class, () -> catalog.createProduct(new ProductRequest(
				"NH-DOTS", "Sản phẩm hai chấm", null, "product-image:11111111-1111-1111-1111-111111111111.png..exe", null, true)));
	}
}
