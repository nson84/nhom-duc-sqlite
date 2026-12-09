import { api } from "../../services/api-client";

export type DashboardSummary = {
  from: string;
  to: string;
  revenue: string;
  cashCollected: string;
  purchaseAmount: string;
  externalPurchaseAmount: string;
  internalTransferAmount: string;
  purchaseAfterInternalTransfer: string | null;
  deliveredKg: string;
  purchaseKg: string;
  cogs: string;
  grossProfit: string;
  operatingExpenses: string;
  inventoryValue: string;
  payroll: string;
  customerDebt: number | null;
  supplierDebt: number | null;
  cashExpenses: number | null;
  closing: { quantityKg: number; inventoryValue: number; profit: number } | null;
};

export type DashboardPoint = {
  day: string;
  revenue: string;
  cashCollected: string;
  cogs: string;
  grossProfit: string;
};

type Envelope<T> = { success: boolean; data: T };

export type YearEndBalance = {
  year: number;
  periodFrom: string;
  periodTo: string;
  inventoryKg: number;
  inventoryValue: number;
  customerDebt: number;
  supplierDebt: number;
  profit: number;
  closedAt: string;
};

export type DistributionYearReport = {
  year: number;
  status: "NOT_STARTED" | "CLOSED" | "COUNTED" | "ESTIMATED" | "MISSING_COUNT";
  periodFrom: string;
  periodTo: string;
  uncountedItems: number;
  revenue: number;
  scrapRevenue: number;
  cashCollected: number;
  actualCashCollected?: number;
  customerDebt: number;
  supplierDebt: number;
  openingValue: number;
  purchaseValue: number;
  internalOutValue: number;
  endingKg: number | null;
  endingValue: number | null;
  materialCost: number | null;
  shrinkageKg?: number | null;
  shrinkageValue: number | null;
  operatingExpenses: number;
  profit: number | null;
};

export async function getDistributionYearReport(year: number): Promise<DistributionYearReport> {
  return (await api.get<Envelope<DistributionYearReport>>("/api/v1/dashboard/distribution-year-report", { params: { year } })).data.data;
}

export type YearPeriod = { year: number; periodName: string; periodFrom: string; periodTo: string; closed: boolean; started: boolean; endSaved: boolean; plannedEnd: string | null };

export async function listYearPeriods(): Promise<YearPeriod[]> {
  return (await api.get<Envelope<YearPeriod[]>>("/api/v1/dashboard/year-periods")).data.data;
}

export async function getYearPeriod(year: number): Promise<YearPeriod> {
  return (await api.get<Envelope<YearPeriod>>("/api/v1/dashboard/year-period", { params: { year } })).data.data;
}

export type MonthStatus = "NOT_OPEN" | "OPEN" | "CLOSED";

export async function getMonthStatus(month: string, date?: string): Promise<MonthStatus> {
  return (await api.get<Envelope<MonthStatus>>("/api/v1/dashboard/month-status", { params: { month, date } })).data.data;
}

export async function openMonth(year: number, month: string): Promise<MonthStatus> {
  return (await api.post<Envelope<MonthStatus>>("/api/v1/dashboard/month-open", null, { params: { year, month } })).data.data;
}

export async function closeMonth(year: number, month: string): Promise<boolean> {
  return (await api.post<Envelope<boolean>>("/api/v1/dashboard/month-close", null, { params: { year, month } })).data.data;
}

export async function reopenMonth(year: number, month: string): Promise<boolean> {
  return (await api.post<Envelope<boolean>>("/api/v1/dashboard/month-reopen", null, { params: { year, month } })).data.data;
}

export async function reopenYear(year: number): Promise<void> {
  await api.post("/api/v1/dashboard/year-reopen", null, { params: { year } });
}

export async function saveYearPeriod(year: number, from: string, to: string): Promise<YearPeriod> {
  return (await api.post<Envelope<YearPeriod>>("/api/v1/dashboard/year-period", null, { params: { year, from, to } })).data.data;
}

export async function saveYearStart(year: number, from: string, name: string): Promise<YearPeriod> {
  return (await api.post<Envelope<YearPeriod>>("/api/v1/dashboard/year-period/start", null, { params: { year, from, name } })).data.data;
}

export async function deleteYearPeriod(year: number, from: string): Promise<YearPeriod> {
  return (await api.delete<Envelope<YearPeriod>>("/api/v1/dashboard/year-period", { params: { year, from } })).data.data;
}

export async function getYearEndBalance(year: number): Promise<YearEndBalance | null> {
  return (await api.get<Envelope<YearEndBalance | null>>( "/api/v1/dashboard/year-end", { params: { year } })).data.data;
}

export async function getSummary(from: string, to: string): Promise<DashboardSummary> {
  const response = await api.get<Envelope<DashboardSummary>>("/api/v1/dashboard/summary", {
    params: { from, to },
  });
  return response.data.data;
}

export async function getCharts(from: string, to: string): Promise<DashboardPoint[]> {
  const response = await api.get<Envelope<DashboardPoint[]>>("/api/v1/dashboard/charts", {
    params: { from, to },
  });
  return response.data.data;
}

export async function closeDistribution(from: string, to: string, year: number,
  items: { productId: number; categoryId: number; countedQuantityKg: number; scrapKg: number }[]) {
  return (await api.post<Envelope<NonNullable<DashboardSummary["closing"]>>>(
    "/api/v1/dashboard/distribution-close/reconcile", { items }, { params: { from, to, year } },
  )).data.data;
}
