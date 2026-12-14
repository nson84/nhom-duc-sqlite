import { zipSync } from "fflate";
import { toApiError } from "../../services/error-handler";
import { listBankAccounts } from "../settings/bank-accounts-api";
import { getSettings } from "../settings/settings-api";
import type { ShopCode } from "../shop/shop-store";
import { buildDebtListHtml } from "./debt-print";
import { getDebtStatement, listDebtExportCustomers, prepareWorkshopDebtStatement } from "./debt-print-data";
import { DebtStatementMismatch } from "./debt-statement";
import { renderWorkshopDebtStatement } from "./workshop-debt-print";
import { debtHtmlToPdf } from "./debt-pdf";

export function debtPdfFilename(name: string, shopLabel: string, id: number, used: Set<string>) {
  const customer = Array.from(name.normalize("NFC").trim())
    .slice(0, 120).join("").replace(/[<>:"/\\|?*\p{Cc}]/gu, " ").replace(/\s+/g, " ").replace(/[. ]+$/g, "");
  const stem = `Khách hàng ${customer || id} ${shopLabel}`;
  let filename = `${stem}.pdf`;
  let attempt = 0;
  while (used.has(filename.toLowerCase())) {
    attempt++;
    filename = `${stem} (KH-${id}${attempt > 1 ? `-${attempt}` : ""}).pdf`;
  }
  used.add(filename.toLowerCase());
  return filename;
}

export async function exportCustomerDebtPdfs(shop: ShopCode, from: string, to: string, signal: AbortSignal,
  onProgress: (done: number, total: number) => void) {
  const workshop = shop === "MANUFACTURING";
  const label = workshop ? "Xưởng" : "Phân phối";
  const customers = await listDebtExportCustomers(signal);
  const [settings, banks] = workshop || customers.length === 0 ? [null, []] : await Promise.all([
    getSettings(), listBankAccounts(),
  ]);
  const bank = banks.find(item => item.isDefault) ?? banks[0] ?? null;
  const files: Record<string, Uint8Array> = {};
  const used = new Set<string>();
  const failures: { name: string; message: string }[] = [];
  let exported = 0;
  onProgress(0, customers.length);
  for (const [index, customer] of customers.entries()) {
    signal.throwIfAborted();
    try {
      const data = await getDebtStatement(customer.id, from, to, signal);
      if (Number(data.closing) > 0) {
        const html = workshop ? renderWorkshopDebtStatement({
          ...prepareWorkshopDebtStatement(customer.name, from, to, data), includeSettled: true,
        }) : await buildDebtListHtml({ customer, statement: data, from, to, shop: settings, bank, withQr: true });
        const bytes = await debtHtmlToPdf(html, workshop, signal);
        files[debtPdfFilename(customer.name, label, customer.id, used)] = bytes;
        exported++;
      }
    } catch (error) {
      signal.throwIfAborted();
      failures.push({ name: customer.name, message: error instanceof DebtStatementMismatch ? error.message : toApiError(error).message });
    }
    onProgress(index + 1, customers.length);
  }
  signal.throwIfAborted();
  if (exported) {
    const url = URL.createObjectURL(new Blob([zipSync(files, { level: 0 }).slice().buffer], { type: "application/zip" }));
    const link = document.createElement("a");
    link.href = url;
    link.download = `Công nợ ${label} - ${to}.zip`;
    document.body.append(link);
    link.click();
    link.remove();
    window.setTimeout(() => URL.revokeObjectURL(url), 30_000);
  }
  return { exported, failures };
}
