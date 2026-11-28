package com.aluminum.manager.catalog;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.catalog.CatalogDtos.CategoryRequest;
import com.aluminum.manager.catalog.CatalogDtos.ProductRequest;
import com.aluminum.manager.catalog.CatalogDtos.UnitRequest;
import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.system.AuditService;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

class CatalogSqliteTest {
	@Test
	void maintainsExactCatalogValuesAndEffectiveDateHistory(@TempDir Path directory) throws Exception {
		var dataSource = SqliteDatabase.at(directory.resolve("catalog.sqlite"));
		Flyway.configure().dataSource(dataSource).locations("classpath:db/sqlite").load().migrate();
		var jdbc = new JdbcTemplate(dataSource);
		var clock = Clock.fixed(Instant.parse("2026-11-28T07:00:00Z"), ZoneOffset.UTC);
		var shops = mock(ShopAccess.class);
		when(shops.currentId()).thenReturn(2L);
		var prices = new PurchasePriceService(jdbc, clock);
		var environment = new MockEnvironment();
		environment.setActiveProfiles("sqlite");
		var catalog = new CatalogService(jdbc, mock(AuditService.class), prices, clock, shops,
				mock(ProductImages.class), environment);
		var actor = new AuthenticatedAdmin(1L, "catalog", false, UserRole.DISTRIBUTION, "DISTRIBUTION");
		SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(actor, null));
		try {
			var category = catalog.createCategory(new CategoryRequest("Nhôm", null, true, new BigDecimal("2.1234567"),
					new BigDecimal("999999999999999.99985"), BigDecimal.ZERO, BigDecimal.ZERO, null));
			assertEquals(new BigDecimal("999999999999999.9999"), category.defaultSellingPrice());
			assertEquals(new BigDecimal("2.123457"), category.referencePurchasePrice());
			assertEquals(new BigDecimal("999999999999999.9999"), prices.history(category.id()).get(0).sellingPriceKg());
			assertEquals("2.1235", jdbc.queryForObject(
					"SELECT reference_purchase_price FROM product_categories WHERE id = ?", String.class, category.id()));

			var product = catalog.createProduct(new ProductRequest(null, "Sản phẩm", null, null, null, true));
			assertEquals("NH-0001", product.productCode());
			assertEquals("NH-0002", catalog.nextProductCode());
			jdbc.update("INSERT INTO stock_balances (product_id, category_id, quantity_base) VALUES (?, ?, ?)",
					product.id(), category.id(), new BigDecimal("9000000000000.000001"));
			var updated = catalog.addUnit(product.id(), new UnitRequest("bao", new BigDecimal("2.000000005"), false, true));
			assertEquals(new BigDecimal("9000000000000.000001"), updated.quantityBase());
			assertEquals(new BigDecimal("2.00000001"), updated.units().get(1).factorToBase());
		} finally {
			SecurityContextHolder.clearContext();
		}
	}
}
