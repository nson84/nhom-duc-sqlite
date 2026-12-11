import type { MonthlyMargin } from "./finance-api";

export function sumMonthlyMargins(rows: MonthlyMargin[]): Omit<MonthlyMargin, "month"> {
  // Match the whole-dong amounts displayed by formatMoney in each monthly row.
  return rows.reduce<Omit<MonthlyMargin, "month">>((total, row) => ({
    grossProfit: total.grossProfit == null || row.grossProfit == null
      ? null : total.grossProfit + Math.round(row.grossProfit),
    operatingCost: total.operatingCost + Math.round(row.operatingCost),
    payrollCost: total.payrollCost + Math.round(row.payrollCost),
    profitAfterExpenses: total.profitAfterExpenses == null || row.profitAfterExpenses == null
      ? null : total.profitAfterExpenses + Math.round(row.profitAfterExpenses),
  }), { grossProfit: 0, operatingCost: 0, payrollCost: 0, profitAfterExpenses: 0 });
}
