import { DatePicker, Form, Modal, message } from "antd";
import dayjs, { type Dayjs } from "dayjs";
import { useState } from "react";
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
  const [form] = Form.useForm<{ from: Dayjs; to: Dayjs }>();
  const [loading, setLoading] = useState(false);
  const [printDocuments, setPrintDocuments] = useState<{ full: string; remaining: string }>();

  async function preview(values: { from: Dayjs; to: Dayjs }) {
    if (loading) return;
    const start = values.from.format("YYYY-MM-DD");
    const end = values.to.format("YYYY-MM-DD");
    if (start < from || end > to || end < start) {
      message.warning("Chọn khoảng ngày hợp lệ trong kỳ đang xem.");
      return;
    }

    setLoading(true);
    try {
      const response = await api.get<{ data: StatementData }>(`/api/v1/customers/${customer.id}/debt-statement`, {
        params: { from: start, to: end, scope },
      });
      const { opening, closing, documents, items, receipts, charges, offsets, paperEntries } = response.data.data;
      const latest = paperEntries.filter(row => row.action !== "APPLY" && row.action !== "RELEASE").at(-1);
      if (latest?.action === "PENDING") {
        message.warning("Khách đang chờ đối chiếu nợ sổ cũ. Hãy đối chiếu trước khi in bảng kê.");
        return;
      }
      const paperDate = latest?.action === "OPEN" || latest?.action === "EDIT" ? latest.paperDate : undefined;
      const statement = buildDebtStatement({
        from: start, to: end, opening: Number(opening), closing: Number(closing),
        paperDate, documents, receipts, charges, offsets,
      });
      const printInput = { customerName: customer.name, from: start, to: end, statement, items, receipts };
      setPrintDocuments({
        full: renderWorkshopDebtStatement({ ...printInput, includeSettled: true }),
        remaining: renderWorkshopDebtStatement({ ...printInput, includeSettled: false }),
      });
    } catch (error) {
      message.error(error instanceof DebtStatementMismatch ? error.message : toApiError(error).message);
    } finally {
      setLoading(false);
    }
  }

  if (printDocuments) return <PrintDocument title={workshopDebtPrintTitle} html={printDocuments.full}
    printLabel="In đầy đủ" additionalPrint={{ label: "In phần còn nợ", html: printDocuments.remaining }}
    onClose={() => setPrintDocuments(undefined)} />;
  return <Modal open title="In bảng kê nợ" onCancel={onClose} onOk={() => form.submit()}
    okText="Xem trước" cancelText="Đóng" confirmLoading={loading}>
    <Form form={form} layout="vertical" onFinish={preview} initialValues={{ from: dayjs(from), to: dayjs(to) }}>
      <Form.Item name="from" label="Đợt in từ ngày" extra="Phiếu trước ngày này được tổng hợp vào số dư đầu đợt."
        rules={[{ required: true, message: "Chọn ngày bắt đầu" }]}>
        <DatePicker format="DD/MM/YYYY" minDate={dayjs(from)} maxDate={dayjs(to)} />
      </Form.Item>
      <Form.Item name="to" label="Tính đến hết ngày" rules={[{ required: true, message: "Chọn ngày kết thúc" }]}>
        <DatePicker format="DD/MM/YYYY" minDate={dayjs(from)} maxDate={dayjs(to)} />
      </Form.Item>
    </Form>
  </Modal>;
}
