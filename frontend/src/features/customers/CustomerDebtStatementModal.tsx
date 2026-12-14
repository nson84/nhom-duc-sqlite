import { Alert, Modal } from "antd";
import { useEffect, useState } from "react";
import { PrintDocument } from "../../components/print-document";
import { api } from "../../services/api-client";
import { toApiError } from "../../services/error-handler";
import type { CustomerDocument, CustomerSummary } from "./customers-api";
import { renderWorkshopDebtStatement, workshopDebtPrintTitle, type StatementItem } from "./workshop-debt-print";
import { buildDebtStatement, DebtStatementMismatch, type StatementCharge, type StatementOffset, type StatementReceipt } from "./debt-statement";
import type { PaperEntry } from "./PaperLedger";

type StatementData = {
  opening: number;
  closing: number;
  documents: CustomerDocument[];
  items: StatementItem[];
  receipts: StatementReceipt[];
  charges: StatementCharge[];
  offsets: StatementOffset[];
  paperEntries: PaperEntry[];
};

export function CustomerDebtStatementModal({ customer, scope, from, to, onClose }: {
  customer: CustomerSummary;
  scope?: "all";
  from: string;
  to: string;
  onClose: () => void;
}) {
  const [preview, setPreview] = useState<{ full: string; remaining: string } | { error: string }>();
  const { id, name } = customer;

  useEffect(() => {
    const controller = new AbortController();
    async function loadPreview() {
      setPreview(undefined);
      try {
        const response = await api.get<{ data: StatementData }>(`/api/v1/customers/${id}/debt-statement`, {
          params: { from, to, scope }, signal: controller.signal,
        });
        if (controller.signal.aborted) return;
        const { opening, closing, documents, items, receipts, charges, offsets, paperEntries } = response.data.data;
        const latest = paperEntries.filter(row => row.action !== "APPLY" && row.action !== "RELEASE").at(-1);
        if (latest?.action === "PENDING") {
          setPreview({ error: "Khách đang chờ đối chiếu nợ sổ cũ. Hãy đối chiếu trước khi in bảng kê." });
          return;
        }
        const paperDate = latest?.action === "OPEN" || latest?.action === "EDIT" ? latest.paperDate : undefined;
        const statement = buildDebtStatement({
          from, to, opening: Number(opening), closing: Number(closing),
          paperDate, documents, receipts, charges, offsets,
        });
        const printInput = { customerName: name, from, to, statement, items, receipts };
        setPreview({
          full: renderWorkshopDebtStatement({ ...printInput, includeSettled: true }),
          remaining: renderWorkshopDebtStatement({ ...printInput, includeSettled: false }),
        });
      } catch (error) {
        if (!controller.signal.aborted) {
          setPreview({ error: error instanceof DebtStatementMismatch ? error.message : toApiError(error).message });
        }
      }
    }
    void loadPreview();
    return () => controller.abort();
  }, [id, name, from, to, scope]);

  if (preview && "full" in preview) return <PrintDocument title={workshopDebtPrintTitle} html={preview.full}
    printLabel="In đầy đủ" additionalPrint={{ label: "In phần còn nợ", html: preview.remaining }} onClose={onClose} />;
  return <Modal open title={workshopDebtPrintTitle} onCancel={onClose} footer={null}>
    {preview ? <Alert type="error" showIcon message={preview.error} /> : <p role="status">Đang tải bảng kê nợ cả kỳ…</p>}
  </Modal>;
}
