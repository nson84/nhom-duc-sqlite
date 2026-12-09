package com.aluminum.manager.dashboard;

import com.aluminum.manager.common.BusinessException;
import com.aluminum.manager.common.ErrorCode;
import com.aluminum.manager.common.SqlDialect;
import com.aluminum.manager.shop.ShopAccess;
import com.aluminum.manager.shop.ShopContext;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class DashboardService {

	private static final int MONEY_SCALE = 4;
	private static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

	private final JdbcTemplate jdbc;
	private final Clock clock;
	private final ShopAccess shops;
	private final YearEndBalanceService yearEndBalances;

	public DashboardService(JdbcTemplate jdbc, Clock clock, ShopAccess shops, YearEndBalanceService yearEndBalances) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.shops = shops;
		this.yearEndBalances = yearEndBalances;
	}

	@Transactional(readOnly = true)
	public DashboardSummary summary(LocalDate from, LocalDate to) {
		DateRange range = range(from, to);
		BigDecimal revenue = money("""
				SELECT COALESCE(decimal_sum(total_amount), '0')
				FROM stock_documents
				WHERE document_type = 'SALE'
				  AND status = 'CONFIRMED'
				  AND is_internal = 0
				  AND document_date >= ? AND document_date < ?
				""", range);
		revenue = revenue.subtract(money("""
                SELECT COALESCE(decimal_sum(discount_vnd),'0') FROM financial_transactions
                WHERE status='CONFIRMED' AND transaction_date>=? AND transaction_date<?
                """,range));
        BigDecimal purchaseAmount = money("""
				SELECT COALESCE(decimal_sum(total_amount), '0') FROM stock_documents
				WHERE document_type = 'PURCHASE' AND status = 'CONFIRMED'
				  AND document_date >= ? AND document_date < ?
				""", range);
		BigDecimal externalPurchaseAmount = money("""
				SELECT COALESCE(decimal_sum(total_amount), '0') FROM stock_documents
				WHERE document_type = 'PURCHASE' AND status = 'CONFIRMED' AND is_internal = 0
				  AND document_date >= ? AND document_date < ?
				""", range);
		BigDecimal internalTransferAmount = internalTransferAmount(range, shops.idOf(ShopContext.DISTRIBUTION));
		BigDecimal deliveredKg = money("""
				SELECT COALESCE(decimal_sum(i.quantity_base), '0')
				FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
				WHERE d.document_type = 'SALE' AND d.status = 'CONFIRMED'
				  AND d.document_date >= ? AND d.document_date < ?
				""", range);
		BigDecimal purchaseKg = money("""
				SELECT COALESCE(decimal_sum(i.quantity_base), '0')
				FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
				WHERE d.document_type = 'PURCHASE' AND d.status = 'CONFIRMED'
				  AND d.document_date >= ? AND d.document_date < ?
				""", range);
		BigDecimal cogs = jdbc.queryForObject(shops.apply("""
				SELECT CASE WHEN COUNT(*) = COUNT(i.cost_total_snapshot) THEN COALESCE(decimal_sum(i.cost_total_snapshot), '0') ELSE NULL END
				FROM stock_document_items i
				JOIN stock_documents d ON d.id = i.document_id
				WHERE d.document_type = 'SALE'
				  AND d.status = 'CONFIRMED'
				  AND d.is_internal = 0
				  AND d.document_date >= ? AND d.document_date < ?
				"""), BigDecimal.class,
				SqlDialect.bindDateTime(range.from().atStartOfDay()),
				SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay()));
		BigDecimal cash = money("""
				SELECT COALESCE(decimal_sum(p.amount), '0')
				FROM sales_payments p
				JOIN stock_documents d ON d.id = p.document_id
				WHERE d.document_type = 'SALE' AND d.status = 'CONFIRMED' AND d.is_internal = 0
				  AND d.document_date >= ? AND d.document_date < ?
				""", range);
		cash = cash.add(money("""
                SELECT COALESCE(decimal_sum(amount),'0') FROM financial_transactions
                WHERE reference_type='CUSTOMER_RECEIPT' AND status='CONFIRMED' AND transaction_date>=? AND transaction_date<?
                """,range));
        BigDecimal expenses = money("""
				SELECT COALESCE(decimal_sum(amount), '0')
				FROM financial_transactions
				WHERE transaction_type = 'EXPENSE'
				  AND status = 'CONFIRMED'
				  AND category IN ('OPERATING_EXPENSE', 'MAINTENANCE', 'PAYROLL', 'OTHER_EXPENSE')
				  AND transaction_date >= ? AND transaction_date < ?
				""", range);
		BigDecimal inventory = scale(jdbc.queryForObject("""
				SELECT COALESCE(decimal_sum(decimal_multiply(b.quantity_base, b.average_cost_per_base)), '0')
				FROM stock_balances b
				JOIN products p ON p.id = b.product_id
				WHERE p.shop_id = ?
				""", BigDecimal.class, shops.currentId()));
		String payrollMonthEnd = SqlDialect.monthEndExpr("pp.period_year", "pp.period_month");
		BigDecimal payroll = shops.isDistribution()
				? BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING)
				: scale(jdbc.queryForObject("""
				SELECT COALESCE(decimal_sum(pd.total_pay), '0')
				FROM payroll_details pd
				JOIN payroll_periods pp ON pp.id = pd.payroll_period_id
				WHERE
				""" + " " + payrollMonthEnd + " >= ? AND " + payrollMonthEnd + " <= ?",
				BigDecimal.class, SqlDialect.bindDate(range.from()), SqlDialect.bindDate(range.to())));
		return new DashboardSummary(
				range.from(),
				range.to(),
				revenue,
				cash,
				cogs,
				cogs == null ? null : revenue.subtract(cogs).setScale(MONEY_SCALE, ROUNDING),
				expenses,
				inventory,
				payroll,
				revenue.subtract(cash).max(BigDecimal.ZERO).setScale(MONEY_SCALE, ROUNDING),
				supplierDebt(range),
				shops.isDistribution() ? cashExpenses(range) : null,
				shops.isDistribution() ? closing(range) : null,
				purchaseAmount,
				externalPurchaseAmount,
				internalTransferAmount,
				shops.isDistribution() ? externalPurchaseAmount.subtract(internalTransferAmount) : null,
				purchaseKg,
				deliveredKg);
	}

	private BigDecimal cashExpenses(DateRange range) {
		return money("""
				SELECT COALESCE(decimal_sum(amount), '0') FROM financial_transactions
				WHERE transaction_type = 'EXPENSE' AND status = 'CONFIRMED'
				  AND transaction_date >= ? AND transaction_date < ?
				""", range);
	}

	private BigDecimal supplierDebt(DateRange range) {
		String end = SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay());
		return jdbc.queryForObject("""
				SELECT COALESCE(decimal_sum(decimal_max(decimal_subtract(d.total_amount, COALESCE((
				    SELECT decimal_sum(amount) FROM (
				        SELECT decimal_add(f.amount, f.supplier_discount_amount) AS amount FROM financial_transactions f
				        WHERE f.reference_type = 'STOCK_DOCUMENT' AND f.reference_id = d.id
				          AND f.category = 'PURCHASE_PAYMENT' AND f.status = 'CONFIRMED'
				        UNION ALL
				        SELECT o.amount FROM customer_supplier_offsets o
				        WHERE o.purchase_id=d.id AND o.void_reason IS NULL AND o.effective_date<date(?)
				    )
				), '0')), '0')), '0') FROM stock_documents d
				WHERE d.shop_id = ? AND d.document_type = 'PURCHASE' AND d.status = 'CONFIRMED'
				  AND d.is_internal = 0 AND d.document_date >= ? AND d.document_date < ?
				""", BigDecimal.class, end, shops.currentId(),
				SqlDialect.bindDateTime(range.from().atStartOfDay()), end);
	}

	private DashboardSummary.Closing closing(DateRange range) {
		return jdbc.query("""
				SELECT quantity_kg, inventory_value, profit FROM distribution_period_closings
				WHERE shop_id = ? AND period_from = ? AND period_to = ?
				""", (rs, i) -> new DashboardSummary.Closing(rs.getBigDecimal(1), rs.getBigDecimal(2), rs.getBigDecimal(3)),
				shops.currentId(), SqlDialect.bindDate(range.from()), SqlDialect.bindDate(range.to()))
				.stream().findFirst().orElse(null);
	}

	@Transactional
	public DashboardSummary.Closing closeDistribution(LocalDate from, LocalDate to, boolean annual, Integer year) {
		if (!shops.isDistribution()) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chỉ chốt kỳ Phân phối tại đây", null);
		jdbc.queryForObject("SELECT id FROM shops WHERE id = ?", Long.class, shops.currentId());
		DateRange range = range(from, to);
		if (range.to().isAfter(LocalDate.now(clock))) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Không chốt ngày tương lai", null);
		if (annual || (range.from().equals(range.to().withDayOfYear(1))
				&& range.to().equals(range.to().withMonth(12).withDayOfMonth(31)))) {
			yearEndBalances.requireMonthsClosed(annual && year != null ? year : range.to().getYear(), range.from(), range.to());
		}
		String cutoff = SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay());
		Integer missing = jdbc.queryForObject("""
				SELECT COUNT(*) FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
				WHERE d.shop_id = ? AND d.document_type IN ('PURCHASE', 'SALE')
				  AND d.status = 'CONFIRMED' AND d.document_date < ?
				  AND NOT EXISTS (SELECT 1 FROM stock_movements m WHERE m.document_item_id = i.id)
				""", Integer.class, shops.currentId(), cutoff);
		if (missing != null && missing > 0) throw new BusinessException(ErrorCode.VALIDATION_ERROR,
				"Có phiếu cũ thiếu biến động kho. Cần đối chiếu tồn trước khi chốt", null);
		// Không chốt nếu chưa cân đủ từng cặp SP/loại đã có giao dịch kho.
		// Số kiểm kê phải là dữ liệu mới nhất và tồn thực tế phải còn khớp.
		// Không dùng kiểm kê ngày hôm nay để giả định số tồn của một ngày quá khứ
		// nếu đã phát sinh giao dịch kho sau ngày kết thúc kỳ.
		Integer uncounted = jdbc.queryForObject("""
				SELECT COUNT(*) FROM stock_balances b
				JOIN products p ON p.id = b.product_id
				LEFT JOIN distribution_inventory_count_evidence c
				  ON c.shop_id = p.shop_id AND c.product_id = b.product_id AND c.category_id = b.category_id
				WHERE p.shop_id = ?
				  AND EXISTS (SELECT 1 FROM stock_movements m WHERE m.product_id = b.product_id
				              AND m.category_id = b.category_id AND m.movement_at < ?)
				  AND (c.counted_at IS NULL OR c.counted_at < ?
				    OR decimal_compare(c.counted_quantity_kg, b.quantity_base) <> 0
				    OR EXISTS (SELECT 1 FROM stock_movements m WHERE m.product_id = b.product_id
				       AND m.category_id = b.category_id
				       AND (m.created_at > c.counted_at OR m.movement_at > c.counted_at)))
				""", Integer.class, shops.currentId(), cutoff, SqlDialect.bindDateTime(range.to().atStartOfDay()));
		if (uncounted != null && uncounted > 0) throw new BusinessException(
				ErrorCode.VALIDATION_ERROR,
				"Chưa kiểm kê đầy đủ hoặc đã phát sinh biến động kho sau kiểm kê: "
				+ uncounted + " cặp sản phẩm/loại. Vào Tồn kho → Kiểm kê để cân lại trước khi chốt", null);
		Integer laterMovements = jdbc.queryForObject("""
				SELECT COUNT(*) FROM stock_movements m JOIN products p ON p.id = m.product_id
				WHERE p.shop_id = ? AND m.movement_at >= ?
				""", Integer.class, shops.currentId(), cutoff);
		if (laterMovements != null && laterMovements > 0) throw new BusinessException(
				ErrorCode.VALIDATION_ERROR,
				"Đã có biến động kho sau ngày chốt; không thể lấy số cân hiện tại làm tồn cuối kỳ quá khứ. "
				+ "Cần đối chiếu kiểm kê theo đúng ngày kết thúc kỳ", null);
		Valuation opening = valuation(range.from());
		Valuation ending = valuation(range.to().plusDays(1));
		BigDecimal purchases = money("""
				SELECT COALESCE(decimal_sum(total_amount), '0') FROM stock_documents
				WHERE document_type = 'PURCHASE' AND status = 'CONFIRMED'
				  AND document_date >= ? AND document_date < ?
				""", range);
		DashboardSummary summary = summary(from, to);
		BigDecimal internalOut = internalTransferAmount(range, shops.currentId());
		BigDecimal profit = summary.revenue().add(distributionScrapRevenue(range))
				.subtract(opening.value()).subtract(purchases).add(internalOut).add(ending.value())
				.subtract(distributionOperatingExpenses(range));
		jdbc.update("""
				INSERT INTO distribution_period_closings(shop_id, period_from, period_to, quantity_kg, inventory_value, profit)
				VALUES (?, ?, ?, ?, ?, ?) ON CONFLICT (shop_id, period_from, period_to) DO UPDATE SET
				    quantity_kg = excluded.quantity_kg,
				    inventory_value = excluded.inventory_value,
				    profit = excluded.profit
				""", shops.currentId(), SqlDialect.bindDate(range.from()), SqlDialect.bindDate(range.to()),
				SqlDialect.scaleQty(ending.quantity()),
				SqlDialect.scaleMoney(ending.value()),
				SqlDialect.scaleMoney(profit));
		boolean calendarYear = range.from().equals(LocalDate.of(range.to().getYear(), 1, 1))
				&& range.to().equals(LocalDate.of(range.to().getYear(), 12, 31));
		if (annual || calendarYear) {
			int closingYear = annual && year != null ? year : range.to().getYear();
			if (closingYear < 2000 || closingYear > 2100) throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Chọn tên năm chốt hợp lệ", null);
			yearEndBalances.save(closingYear, range.from(), range.to(), ending.quantity(), ending.value(), profit);
		}
		return closing(range);
	}

	private Valuation valuation(LocalDate cutoff) {
		String end = SqlDialect.bindDateTime(cutoff.atStartOfDay());
		var balances = jdbc.query("""
				SELECT m.product_id, m.category_id, decimal_sum(m.quantity_delta_base) AS qty
				FROM stock_movements m JOIN products p ON p.id = m.product_id
				WHERE p.shop_id = ? AND m.movement_at < ?
				GROUP BY m.product_id, m.category_id
				HAVING decimal_compare(decimal_sum(m.quantity_delta_base), '0') <> 0
				""", (rs, i) -> new Object[]{rs.getLong("product_id"), rs.getLong("category_id"), rs.getBigDecimal("qty")},
				shops.currentId(), end);
		BigDecimal quantity = BigDecimal.ZERO;
		BigDecimal value = BigDecimal.ZERO;
		for (var balance : balances) {
			long productId = (Long) balance[0];
			long categoryId = (Long) balance[1];
			BigDecimal qty = (BigDecimal) balance[2];
			if (qty.signum() < 0) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Tồn kho không khớp lịch sử phiếu nhập tại " + cutoff.minusDays(1) + ". Hãy đối chiếu trước khi chốt", null);
			}
			var layers = jdbc.query("""
					SELECT i.quantity_base, i.line_total
					FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
					WHERE d.shop_id = ? AND i.product_id = ? AND i.category_id = ?
					  AND d.document_type = 'PURCHASE' AND d.document_date < ?
					  AND d.confirmed_at IS NOT NULL AND decimal_compare(i.quantity_base, '0') > 0
					  AND NOT EXISTS (
					    SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id = d.id AND r.document_date < ?
					  )
					ORDER BY d.document_date DESC, d.id DESC, i.id DESC
					""", (rs, i) -> new BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2)},
					shops.currentId(), productId, categoryId, end, end);
			BigDecimal layerValue = valueOfLayers(qty, layers);
			if (layerValue == null) {
				throw new BusinessException(ErrorCode.VALIDATION_ERROR,
						"Tồn kho không khớp lịch sử phiếu nhập tại " + cutoff.minusDays(1) + ". Hãy đối chiếu trước khi chốt", null);
			}
			value = value.add(layerValue);
			quantity = quantity.add(qty);
		}
		return new Valuation(quantity.setScale(6, ROUNDING), scale(value));
	}

	private record Valuation(BigDecimal quantity, BigDecimal value) {}

	private static BigDecimal valueOfLayers(BigDecimal quantity, List<BigDecimal[]> layers) {
		if (quantity.signum() < 0) return null;
		BigDecimal remaining = quantity;
		BigDecimal value = BigDecimal.ZERO;
		for (var layer : layers) {
			BigDecimal allocated = remaining.min(layer[0]);
			value = value.add(allocated.multiply(layer[1]).divide(layer[0], 12, ROUNDING));
			remaining = remaining.subtract(allocated);
			if (remaining.signum() == 0) break;
		}
		return remaining.signum() == 0 ? value : null;
	}

	private record CountMovement(long productId, long categoryId, long documentId, String date,
	                             BigDecimal before, BigDecimal change) {}

	private record InventoryShrinkage(BigDecimal kg, BigDecimal value) {}

	private InventoryShrinkage inventoryShrinkage(DateRange range) {
		long shopId = shops.currentId();
		var movements = jdbc.query("""
				SELECT m.product_id, m.category_id, d.id, m.movement_at, m.quantity_delta_base,
				       COALESCE((SELECT decimal_sum(prior.quantity_delta_base) FROM stock_movements prior
				           WHERE prior.product_id = m.product_id AND prior.category_id = m.category_id
				             AND (prior.movement_at, prior.id) < (m.movement_at, m.id)), '0') AS quantity_before
				FROM stock_movements m JOIN stock_documents d ON d.id = m.document_id
				LEFT JOIN stock_documents original ON original.id = d.reversal_of_document_id
				WHERE d.shop_id = ? AND m.movement_at >= ? AND m.movement_at < ?
				  AND d.document_type IN ('ADJUSTMENT_OUT', 'ADJUSTMENT_IN')
				  AND COALESCE(original.reason, d.reason) = 'Kiểm kê tồn kho Phân phối'
				""", (rs, i) -> new CountMovement(rs.getLong(1), rs.getLong(2), rs.getLong(3), rs.getString(4),
				rs.getBigDecimal(6), rs.getBigDecimal(5)), shopId, SqlDialect.bindDateTime(range.from().atStartOfDay()),
				SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay()));
		BigDecimal kg = movements.stream().map(CountMovement::change).reduce(BigDecimal.ZERO, BigDecimal::add).negate();
		BigDecimal value = BigDecimal.ZERO;
		for (var movement : movements) {
			var layers = jdbc.query("""
					SELECT i.quantity_base, i.line_total
					FROM stock_document_items i JOIN stock_documents d ON d.id = i.document_id
					WHERE d.shop_id = ? AND i.product_id = ? AND i.category_id = ?
					  AND d.document_type = 'PURCHASE' AND (d.document_date, d.id) < (?, ?)
					  AND d.confirmed_at IS NOT NULL AND decimal_compare(i.quantity_base, '0') > 0
					  AND NOT EXISTS (SELECT 1 FROM stock_documents r WHERE r.reversal_of_document_id = d.id
					      AND (r.document_date, r.id) < (?, ?))
					ORDER BY d.document_date DESC, d.id DESC, i.id DESC
					""", (rs, i) -> new BigDecimal[]{rs.getBigDecimal(1), rs.getBigDecimal(2)},
					shopId, movement.productId(), movement.categoryId(), movement.date(), movement.documentId(), movement.date(), movement.documentId());
			BigDecimal before = valueOfLayers(movement.before(), layers);
			BigDecimal after = valueOfLayers(movement.before().add(movement.change()), layers);
			if (before == null || after == null) return new InventoryShrinkage(kg, null);
			value = value.add(before.subtract(after));
		}
		return new InventoryShrinkage(kg, scale(value));
	}

	public record DistributionYearReport(
			int year,
			String status,
			LocalDate periodFrom,
			LocalDate periodTo,
			int uncountedItems,
			BigDecimal revenue,
			BigDecimal scrapRevenue,
			BigDecimal cashCollected,
			BigDecimal actualCashCollected,
			BigDecimal customerDebt,
			BigDecimal supplierDebt,
			BigDecimal openingValue,
			BigDecimal purchaseValue,
			BigDecimal internalOutValue,
			BigDecimal endingKg,
			BigDecimal endingValue,
			BigDecimal materialCost,
			BigDecimal shrinkageKg,
			BigDecimal shrinkageValue,
			BigDecimal operatingExpenses,
			BigDecimal profit) {}

	@Transactional(readOnly = true)
	public DistributionYearReport distributionYearReport(int year) {
		YearEndBalanceService.Period period = yearEndBalances.period(year);
		if (!period.started()) {
			return new DistributionYearReport(year, "NOT_STARTED", period.periodFrom(), period.periodTo(), 0,
					BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
					BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, null, null, null, null, null, BigDecimal.ZERO, null);
		}
		LocalDate from = period.periodFrom();
		LocalDate today = LocalDate.now(clock);
		LocalDate to = period.closed()
				? period.periodTo()
				: (period.plannedEnd() != null && !period.plannedEnd().isAfter(today) ? period.plannedEnd() : period.periodTo());
		DateRange range = range(from, to);
		DashboardSummary sum = summary(from, to);
		BigDecimal scrapRevenue = distributionScrapRevenue(range);
		BigDecimal actualCashCollected = money("""
				SELECT COALESCE(decimal_sum(amount), '0') FROM financial_transactions
				WHERE transaction_type = 'INCOME' AND status = 'CONFIRMED' AND is_internal = 0
				  AND (category = 'SALE_RECEIPT' OR reference_type = 'SCRAP_SALE')
				  AND transaction_date >= ? AND transaction_date < ?
				""", range);
		BigDecimal operatingExpenses = distributionOperatingExpenses(range);
		BigDecimal purchases = money("""
				SELECT COALESCE(decimal_sum(total_amount), '0') FROM stock_documents
				WHERE document_type = 'PURCHASE' AND status = 'CONFIRMED'
				  AND document_date >= ? AND document_date < ?
				""", range);
		BigDecimal internalOut = internalTransferAmount(range, shops.currentId());
		Valuation opening = safeValuation(range.from());
		BigDecimal openingVal = opening != null ? opening.value() : BigDecimal.ZERO;
		InventoryShrinkage shrinkage = inventoryShrinkage(range);
		if (period.closed()) {
			YearEndBalanceService.Balance bal = yearEndBalances.get(year);
			BigDecimal endingKg = bal != null ? bal.inventoryKg() : BigDecimal.ZERO;
			BigDecimal endingValue = bal != null ? bal.inventoryValue() : BigDecimal.ZERO;
			BigDecimal profit = bal != null ? bal.profit() : null;
			BigDecimal materialCost = openingVal.add(purchases).subtract(internalOut).subtract(endingValue);
			return new DistributionYearReport(year, "CLOSED", from, to, 0,
					sum.revenue(), scrapRevenue, sum.cashCollected(), actualCashCollected,
					bal != null ? bal.customerDebt() : sum.customerDebt(),
					bal != null ? bal.supplierDebt() : sum.supplierDebt(),
					openingVal, purchases, internalOut, endingKg, endingValue,
					materialCost, shrinkage.kg(), shrinkage.value(), operatingExpenses, profit);
		}
		String cutoff = SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay());
		Integer uncounted = jdbc.queryForObject("""
				SELECT COUNT(*) FROM stock_balances b
				JOIN products p ON p.id = b.product_id
				LEFT JOIN distribution_inventory_count_evidence c
				  ON c.shop_id = p.shop_id AND c.product_id = b.product_id AND c.category_id = b.category_id
				WHERE p.shop_id = ?
				  AND EXISTS (SELECT 1 FROM stock_movements m WHERE m.product_id = b.product_id
				              AND m.category_id = b.category_id AND m.movement_at < ?)
				  AND (c.counted_at IS NULL OR c.counted_at < ?
				    OR decimal_compare(c.counted_quantity_kg, b.quantity_base) <> 0
				    OR EXISTS (SELECT 1 FROM stock_movements m WHERE m.product_id = b.product_id
				       AND m.category_id = b.category_id
				       AND (m.created_at > c.counted_at OR m.movement_at > c.counted_at)))
				""", Integer.class, shops.currentId(), cutoff, SqlDialect.bindDateTime(range.to().atStartOfDay()));
		Valuation ending = safeValuation(range.to().plusDays(1));
		int remainingUncounted = uncounted == null ? 0 : uncounted;
		if (opening == null || ending == null) {
			return new DistributionYearReport(year, "MISSING_COUNT", from, to, remainingUncounted,
					sum.revenue(), scrapRevenue, sum.cashCollected(), actualCashCollected, sum.customerDebt(), sum.supplierDebt(),
					openingVal, purchases, internalOut, null, null, null, shrinkage.kg(), shrinkage.value(), operatingExpenses, null);
		}
		BigDecimal materialCost = opening.value().add(purchases).subtract(internalOut).subtract(ending.value());
		BigDecimal profit = sum.revenue().add(scrapRevenue).subtract(materialCost).subtract(operatingExpenses);
		String status = remainingUncounted == 0 ? "COUNTED" : "ESTIMATED";
		return new DistributionYearReport(year, status, from, to, remainingUncounted,
				sum.revenue(), scrapRevenue, sum.cashCollected(), actualCashCollected, sum.customerDebt(), sum.supplierDebt(),
				opening.value(), purchases, internalOut, ending.quantity(), ending.value(),
				materialCost, shrinkage.kg(), shrinkage.value(), operatingExpenses, profit);
	}

	private BigDecimal distributionScrapRevenue(DateRange range) {
		return scale(jdbc.queryForObject("""
				SELECT COALESCE(decimal_sum(total_amount), '0') FROM factory_scrap_sales
				WHERE shop_id = ? AND status = 'CONFIRMED' AND sale_date >= ? AND sale_date < ?
				""", BigDecimal.class, shops.currentId(),
				SqlDialect.bindDateTime(range.from().atStartOfDay()),
				SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay())));
	}

	private BigDecimal distributionOperatingExpenses(DateRange range) {
		return money("""
				SELECT COALESCE(decimal_sum(amount), '0') FROM financial_transactions
				WHERE transaction_type = 'EXPENSE' AND status = 'CONFIRMED'
				  AND category IN ('OPERATING_EXPENSE', 'MAINTENANCE', 'OTHER_EXPENSE')
				  AND transaction_date >= ? AND transaction_date < ?
				""", range);
	}

	private Valuation safeValuation(LocalDate cutoff) {
		try {
			return valuation(cutoff);
		} catch (BusinessException ex) {
			return null;
		}
	}

	@Transactional(readOnly = true)
	public List<DashboardPoint> charts(LocalDate from, LocalDate to) {
		DateRange range = range(from, to);
		String start = SqlDialect.bindDateTime(range.from().atStartOfDay());
		String end = SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay());
		Map<LocalDate, MutablePoint> points = new LinkedHashMap<>();
		for (LocalDate day = range.from(); !day.isAfter(range.to()); day = day.plusDays(1)) {
			points.put(day, new MutablePoint());
		}
		jdbc.query(shops.apply("""
				SELECT DATE(document_date) AS day,
				       COALESCE(decimal_sum(total_amount), '0') AS revenue
				FROM stock_documents
				WHERE document_type = 'SALE'
				  AND status = 'CONFIRMED'
				  AND is_internal = 0
				  AND document_date >= ? AND document_date < ?
				GROUP BY DATE(document_date)
				"""), rs -> {
			LocalDate day = SqlDialect.readDate(rs, "day");
			MutablePoint point = points.get(day);
			if (point != null) {
				point.revenue = scale(rs.getBigDecimal("revenue"));
			}
		}, start, end);
		jdbc.query(shops.apply("""
				SELECT date(transaction_date) AS day, decimal_sum(discount_vnd) AS discount FROM financial_transactions
                WHERE status='CONFIRMED' AND discount_vnd>0 AND transaction_date>=? AND transaction_date<?
                GROUP BY date(transaction_date)
                """), rs -> {
            MutablePoint point = points.get(SqlDialect.readDate(rs,"day"));
            if (point != null) point.revenue = point.revenue.subtract(rs.getBigDecimal("discount"));
        },start,end);
        jdbc.query(shops.apply("""
                SELECT DATE(d.document_date) AS day,
				       CASE WHEN COUNT(*) = COUNT(i.cost_total_snapshot) THEN COALESCE(decimal_sum(i.cost_total_snapshot), '0') ELSE NULL END AS cogs
				FROM stock_document_items i
				JOIN stock_documents d ON d.id = i.document_id
				WHERE d.document_type = 'SALE'
				  AND d.status = 'CONFIRMED'
				  AND d.is_internal = 0
				  AND d.document_date >= ? AND d.document_date < ?
				GROUP BY DATE(d.document_date)
				"""), rs -> {
			LocalDate day = SqlDialect.readDate(rs, "day");
			MutablePoint point = points.get(day);
			if (point != null) {
				point.cogs = rs.getBigDecimal("cogs");
			}
		}, start, end);
		jdbc.query(shops.apply("""
				SELECT DATE(d.document_date) AS day, COALESCE(decimal_sum(p.amount), '0') AS cash_collected
				FROM sales_payments p
				JOIN stock_documents d ON d.id = p.document_id
				WHERE d.document_type = 'SALE' AND d.status = 'CONFIRMED' AND d.is_internal = 0
				  AND d.document_date >= ? AND d.document_date < ?
				GROUP BY DATE(d.document_date)
				"""), rs -> {
			LocalDate day = SqlDialect.readDate(rs, "day");
			MutablePoint point = points.get(day);
			if (point != null) {
				point.cash = scale(rs.getBigDecimal("cash_collected"));
			}
		}, start, end);
		jdbc.query(shops.apply("""
            SELECT date(transaction_date) AS day, decimal_sum(amount) AS cash FROM financial_transactions
            WHERE reference_type='CUSTOMER_RECEIPT' AND status='CONFIRMED' AND transaction_date>=? AND transaction_date<?
            GROUP BY date(transaction_date)
            """), rs -> {
            MutablePoint point = points.get(SqlDialect.readDate(rs,"day"));
            if (point != null) point.cash = point.cash.add(rs.getBigDecimal("cash"));
        },start,end);
        List<DashboardPoint> result = new ArrayList<>();
		points.forEach((day, point) -> result.add(new DashboardPoint(
				day,
				point.revenue,
				point.cash,
				point.cogs,
				point.cogs == null ? null : point.revenue.subtract(point.cogs).setScale(MONEY_SCALE, ROUNDING))));
		return result;
	}

	private BigDecimal internalTransferAmount(DateRange range, long shopId) {
		return scale(jdbc.queryForObject("""
				SELECT COALESCE(decimal_sum(total_amount), '0') FROM stock_documents
				WHERE document_type = 'SALE' AND is_internal = 1 AND status = 'CONFIRMED'
				  AND document_date >= ? AND document_date < ? AND shop_id = ?
				""", BigDecimal.class,
				SqlDialect.bindDateTime(range.from().atStartOfDay()),
				SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay()),
				shopId));
	}

	private BigDecimal money(String sql, DateRange range) {
		return scale(jdbc.queryForObject(
				shops.apply(sql),
				BigDecimal.class,
				SqlDialect.bindDateTime(range.from().atStartOfDay()),
				SqlDialect.bindDateTime(range.to().plusDays(1).atStartOfDay())));
	}

	private DateRange range(LocalDate from, LocalDate to) {
		LocalDate today = LocalDate.now(clock);
		LocalDate start = from == null ? today.withDayOfMonth(1) : from;
		LocalDate end = to == null ? today : to;
		if (end.isBefore(start)) {
			throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Ngày kết thúc phải sau hoặc bằng ngày bắt đầu", null);
		}
		return new DateRange(start, end);
	}

	private static BigDecimal scale(BigDecimal value) {
		if (value == null) {
			return BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
		}
		return value.setScale(MONEY_SCALE, ROUNDING);
	}

	private record DateRange(LocalDate from, LocalDate to) {
	}

	private static final class MutablePoint {
		private BigDecimal revenue = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
		private BigDecimal cash = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
		private BigDecimal cogs = BigDecimal.ZERO.setScale(MONEY_SCALE, ROUNDING);
	}
}
