import { api } from "../../services/api-client";
import type { Customer } from "./customers-api";
import type { DistributionStatementData } from "./debt-print";
import { buildDebtStatement, DebtStatementMismatch, type StatementCharge, type StatementOffset } from "./debt-statement";
import type { PaperEntry } from "./PaperLedger";

export type ExportCustomer = Pick<Customer, "id" | "name" | "phone">;
type DebtStatementData = DistributionStatementData & {
  charges: StatementCharge[];
  offsets: StatementOffset[];
  paperEntries: PaperEntry[];
};

export async function listDebtExportCustomers(signal: AbortSignal): Promise<ExportCustomer[]> {
  return (await api.get<{ data: ExportCustomer[] }>("/api/v1/customers/debt-export-customers", { signal })).data.data;
}

export async function getDebtStatement(id: number, from: string, to: string, signal: AbortSignal, scope?: "all") {
  return (await api.get<{ data: DebtStatementData }>(`/api/v1/customers/${id}/debt-statement`, {
    params: { from, to, scope }, signal,
  })).data.data;
}

export function prepareWorkshopDebtStatement(customerName: string, from: string, to: string, data: DebtStatementData) {
  const { opening, closing, documents, items, receipts, charges, offsets, paperEntries } = data;
  const latest = paperEntries.filter(row => row.action !== "APPLY" && row.action !== "RELEASE").at(-1);
  if (latest?.action === "PENDING") {
    throw new DebtStatementMismatch("Khách đang chờ đối chiếu nợ sổ cũ. Hãy đối chiếu trước khi in bảng kê.");
  }
  const paperDate = latest?.action === "OPEN" || latest?.action === "EDIT" ? latest.paperDate : undefined;
  const statement = buildDebtStatement({
    from, to, opening: Number(opening), closing: Number(closing), paperDate, documents, receipts, charges, offsets,
  });
  return { customerName, from, to, statement, items, receipts };
}
