package com.aluminum.manager.dashboard;

import java.math.BigDecimal;
import java.time.LocalDate;

public record DashboardSummary(
		LocalDate from,
		LocalDate to,
		BigDecimal revenue,
		BigDecimal cashCollected,
		BigDecimal cogs,
		BigDecimal grossProfit,
		BigDecimal operatingExpenses,
		BigDecimal inventoryValue,
		BigDecimal payroll,
		BigDecimal customerDebt,
		BigDecimal supplierDebt,
		BigDecimal cashExpenses,
		Closing closing,
		BigDecimal purchaseAmount,
		BigDecimal externalPurchaseAmount,
		BigDecimal internalTransferAmount,
		BigDecimal purchaseAfterInternalTransfer,
		BigDecimal purchaseKg,
		BigDecimal deliveredKg
) {
	public record Closing(BigDecimal quantityKg, BigDecimal inventoryValue, BigDecimal profit) {}
}
