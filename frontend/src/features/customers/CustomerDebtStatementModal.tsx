import { Alert, Modal } from "antd";
import { useEffect, useState } from "react";
import { PrintDocument } from "../../components/print-document";
import { toApiError } from "../../services/error-handler";
import type { CustomerSummary } from "./customers-api";
import { getDebtStatement, prepareWorkshopDebtStatement } from "./debt-print-data";
import { renderWorkshopDebtStatement, workshopDebtPrintTitle } from "./workshop-debt-print";
import { DebtStatementMismatch } from "./debt-statement";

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
        const data = await getDebtStatement(id, from, to, controller.signal, scope);
        if (controller.signal.aborted) return;
        const printInput = prepareWorkshopDebtStatement(name, from, to, data);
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
