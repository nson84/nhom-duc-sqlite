package com.aluminum.manager.dashboard;

import static org.junit.jupiter.api.Assertions.*;

import com.aluminum.manager.auth.UserRole;
import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.config.SqliteDatabase;
import com.aluminum.manager.finance.AnnualBookService;
import com.aluminum.manager.inventory.StockDocumentService;
import com.aluminum.manager.security.AuthenticatedAdmin;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.shop.ShopContext;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

class SqlitePeriodBoundaryTest {
    @TempDir Path directory;
    private JdbcTemplate jdbc;
    private ShopAccess shops;
    private YearEndBalanceService periods;

    @BeforeEach void setup() throws Exception {
        var source = SqliteDatabase.at(directory.resolve("periods.sqlite"));
        Flyway.configure().dataSource(source).locations("classpath:db/sqlite").load().migrate();
        jdbc = new JdbcTemplate(source);
        shops = new ShopAccess(jdbc);
        periods = new YearEndBalanceService(jdbc, shops);
        ShopContext.set(ShopContext.DISTRIBUTION);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                new AuthenticatedAdmin(1L, "qa", false, UserRole.DISTRIBUTION, ShopContext.DISTRIBUTION),
                null, List.of()));
    }

    @AfterEach void clearContext() {
        ShopContext.clear();
        SecurityContextHolder.clearContext();
    }

    @Test void blocksOverlappingPeriodsEvenWhenTheKeysAreNotConsecutive() {
        LocalDate start = LocalDate.now().minusDays(30);
        periods.saveStart(2023, start, "Kỳ hiện tại");
        assertThrows(BusinessException.class, () -> periods.saveStart(2025, start.plusDays(1), "Kỳ trùng"));
        assertFalse(periods.period(2025).started());
    }

    @Test void sharesCalendarMonthWithoutSharingRangesLocksDebtOrInventory() {
        var month = YearMonth.from(LocalDate.now()).minusMonths(1);
        LocalDate cut = month.atDay(15);
        LocalDate next = cut.plusDays(1);
        long shop = shops.currentId();
        periods.saveStart(2023, month.atDay(1), "Kỳ trước");
        periods.saveDraftPeriod(2023, month.atDay(1), cut);
        assertEquals("OPEN", periods.openMonth(2023, month));
        assertTrue(periods.closeMonth(2023, month));
        jdbc.update("""
                INSERT INTO year_end_balances(shop_id, year_number, inventory_kg, inventory_value, customer_debt,
                    supplier_debt, profit, closed_at, period_from, period_to)
                VALUES (?, 2023, '10.123456', '100', '90', '0', '0', ?, ?, ?)
                """, shop, cut + " 23:00:00.000", month.atDay(1).toString(), cut.toString());
        jdbc.update("INSERT INTO product_categories(id, shop_id, name) VALUES (301, ?, 'Nhôm thử')", shop);
        jdbc.update("""
                INSERT INTO year_end_inventory_categories(shop_id, year_number, category_id, category_name, raw_kg)
                VALUES (?, 2023, 301, 'Nhôm thử', '10.123456')
                """, shop);
        assertThrows(BusinessException.class, () -> periods.saveStart(2025, cut, "Ngày trùng"));
        periods.saveStart(2025, next, "Kỳ sau");
        assertEquals("OPEN", periods.openMonth(2025, month));
        assertEquals("CLOSED", periods.monthStatus(month, 2023));
        assertEquals("OPEN", periods.monthStatus(month, 2025));
        assertEquals("CLOSED", periods.monthStatusAt(cut));
        assertEquals("OPEN", periods.monthStatusAt(next));
        assertThrows(BusinessException.class, () -> periods.requireWorkingDate(cut.atTime(23, 59)));
        assertDoesNotThrow(() -> periods.requireWorkingDate(next.atStartOfDay()));
        assertThrows(BusinessException.class, () -> periods.reopenYear(2023));
        var opening = new InventoryCarryoverService(jdbc, shops, periods, new ObjectMapper()).get(2025, month.toString());
        assertEquals(next, opening.from());
        assertEquals(cut, opening.sourceTo());
        assertEquals(new BigDecimal("10.123456"), opening.totalRawKg());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM stock_movements", Integer.class));

        jdbc.update("""
                INSERT INTO stock_documents(id, shop_id, document_code, document_type, status, document_date, total_amount)
                VALUES (91, ?, 'LAST', 'SALE', 'CONFIRMED', ?, '100'), (92, ?, 'FIRST', 'SALE', 'CONFIRMED', ?, '200')
                """, shop, cut + " 23:59:59.999", shop, next + " 00:00:00.000");
        jdbc.update("""
                INSERT INTO sales_payments(document_id, payment_date, amount, payment_method)
                VALUES (91, ?, '10', 'CASH'), (91, ?, '20', 'CASH')
                """, cut + " 23:59:59.999", next + " 00:00:00.000");
        var dashboard = new DashboardService(jdbc, Clock.systemUTC(), shops, periods);
        assertEquals(new BigDecimal("100.0000"), dashboard.summary(month.atDay(1), cut).revenue());
        assertEquals(new BigDecimal("200.0000"), dashboard.summary(next, month.atEndOfMonth()).revenue());
        var debts = new AnnualBookService(jdbc, shops, periods, null).carryover(2025).invoices();
        assertEquals(1, debts.size());
        assertEquals(91L, debts.get(0).id());
        assertEquals(0, new BigDecimal("90").compareTo(debts.get(0).openingDebt()));
        assertEquals(0, new BigDecimal("20").compareTo(debts.get(0).paidInPeriod()));
        assertEquals(0, new BigDecimal("70").compareTo(debts.get(0).remainingDebt()));
    }

    @Test void historicalMovementFilterRunsBeforeTheRecentHistoryLimit() {
        long shop = shops.currentId();
        jdbc.update("INSERT INTO product_categories(id, shop_id, name) VALUES (301, ?, 'Nhôm thử')", shop);
        jdbc.update("""
                INSERT INTO products(id, shop_id, product_code, name, base_unit_name)
                VALUES (302, ?, 'QA', 'Nhôm thử', 'kg')
                """, shop);
        jdbc.update("""
                INSERT INTO stock_documents(id, shop_id, document_code, document_type, document_date)
                VALUES (91, ?, 'QA', 'PURCHASE', '2025-02-01 00:00:00.000')
                """, shop);
        jdbc.update("""
                WITH RECURSIVE ids(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM ids WHERE i < 502)
                INSERT INTO stock_document_items(id, document_id, product_id, category_id, product_code_snapshot,
                    product_name_snapshot, category_name_snapshot, unit_name_snapshot, quantity_document,
                    factor_to_base_snapshot, quantity_base, unit_price, line_total)
                SELECT i, 91, 302, 301, 'QA', 'Nhôm thử', 'Nhôm thử', 'kg', '1', '1', '1', '1', '1' FROM ids
                """);
        jdbc.update("""
                INSERT INTO stock_movements(document_id, document_item_id, product_id, category_id,
                    movement_type, quantity_delta_base, movement_at)
                SELECT 91, id, 302, 301, 'IN', '1',
                    CASE WHEN id = 1 THEN '2025-02-28 23:59:59.999' ELSE '2025-03-01 00:00:00.000' END
                FROM stock_document_items
                """);
        var stock = new StockDocumentService(jdbc, null, null, null, Clock.systemUTC(), shops, periods);
        assertEquals(500, stock.movements(302, null, null).size());
        assertEquals(1, stock.movements(302, LocalDate.parse("2025-02-01"), LocalDate.parse("2025-02-28")).size());
        assertEquals(501, stock.movements(302, LocalDate.parse("2025-03-01"), LocalDate.parse("2025-03-31")).size());
    }
}
