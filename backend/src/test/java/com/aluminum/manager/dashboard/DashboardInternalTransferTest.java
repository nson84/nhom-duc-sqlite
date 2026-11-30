package com.aluminum.manager.dashboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.shop.ShopContext;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;

class DashboardInternalTransferTest {
	@TempDir Path directory;

	@Test
	void reportsOneTransferAcrossBothLedgersInTheOriginalDocumentPeriod() throws Exception {
		var source = SqliteDatabase.at(directory.resolve("dashboard.sqlite"));
		Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
		var jdbc = new JdbcTemplate(source);
		var shops = new ShopAccess(jdbc);
		var service = new DashboardService(jdbc, Clock.systemUTC(), shops, mock(YearEndBalanceService.class));
		long distribution = shops.idOf(ShopContext.DISTRIBUTION);
		long factory = shops.idOf(ShopContext.MANUFACTURING);
		LocalDate december = LocalDate.of(2025, 12, 1);
		LocalDate yearEnd = december.withDayOfMonth(31);
		insert(jdbc, 101, distribution, "PURCHASE", "CONFIRMED", "2025-12-01", 806_000_000, false);
		insert(jdbc, 102, distribution, "SALE", "DRAFT", "2025-12-31", 216_000_000, true);
		insert(jdbc, 103, distribution, "SALE", "CANCELLED", "2025-12-31", 10_000_000, true);
		try {
			ShopContext.set(ShopContext.DISTRIBUTION);
			assertEquals(806_000_000, service.summary(december, yearEnd).purchaseAfterInternalTransfer().longValueExact());
			ShopContext.set(ShopContext.MANUFACTURING);
			assertEquals(0, service.summary(december, yearEnd).internalTransferAmount().longValueExact());

			insert(jdbc, 104, factory, "PURCHASE", "CONFIRMED", "2025-12-31", 216_000_000, true);
			jdbc.update("UPDATE stock_documents SET status = 'CONFIRMED', confirmed_at = '2026-01-02', internal_pair_document_id = 104 WHERE id = 102");
			jdbc.update("UPDATE stock_documents SET internal_pair_document_id = 102 WHERE id = 104");
			ShopContext.set(ShopContext.DISTRIBUTION);
			var distributed = service.summary(december, yearEnd);
			assertEquals(590_000_000, distributed.purchaseAfterInternalTransfer().longValueExact());
			assertEquals(806_000_000, distributed.purchaseAmount().longValueExact());
			ShopContext.set(ShopContext.MANUFACTURING);
			var received = service.summary(december, yearEnd);
			assertEquals(216_000_000, received.internalTransferAmount().longValueExact());
			assertEquals(806_000_000, received.externalPurchaseAmount().add(distributed.externalPurchaseAmount()).longValueExact());

			insert(jdbc, 105, factory, "PURCHASE", "CONFIRMED", "2025-12-20", 50_000_000, false);
			received = service.summary(december.withDayOfYear(1), yearEnd);
			assertEquals(216_000_000, received.internalTransferAmount().longValueExact());
			assertEquals(856_000_000, received.externalPurchaseAmount().add(distributed.externalPurchaseAmount()).longValueExact());
			assertEquals(0, service.summary(yearEnd.plusDays(1), yearEnd.plusDays(31)).internalTransferAmount().longValueExact());

			insert(jdbc, 106, distribution, "SALE", "CONFIRMED", "2025-12-30", 1_000_000, true);
			ShopContext.set(ShopContext.DISTRIBUTION);
			assertEquals(-217_000_000, service.summary(yearEnd.minusDays(1), yearEnd).purchaseAfterInternalTransfer().longValueExact());
			jdbc.update("UPDATE stock_documents SET status = 'CANCELLED' WHERE id IN (102, 104)");
			assertEquals(1_000_000, service.summary(december, yearEnd).internalTransferAmount().longValueExact());
		} finally {
			ShopContext.clear();
		}
	}

	private static void insert(JdbcTemplate jdbc, long id, long shop, String type, String status,
			String date, long amount, boolean internal) {
		jdbc.update("""
				INSERT INTO stock_documents (id, shop_id, document_code, document_type, status,
				    document_date, subtotal, total_amount, is_internal)
				VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
				""", id, shop, "TEST-" + id, type, status, date + " 12:00:00", amount, amount, internal);
	}
}
