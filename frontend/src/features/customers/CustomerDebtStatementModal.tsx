import { DatePicker, Form, Modal, message } from "antd";
import dayjs, { type Dayjs } from "dayjs";
import { useState } from "react";
import { PrintDocument, printDate, printEscape, printMoney, printPage } from "../../components/print-document";
import { api } from "../../services/api-client";
import { toApiError } from "../../services/error-handler";
import type { CustomerDocument, CustomerSummary } from "./customers-api";
import type { DocumentItem } from "../stock/stock-api";
import { formatStockItemPrice } from "../stock/document-print";
import { buildDebtStatement, DebtStatementMismatch, type StatementCharge, type StatementOffset, type StatementReceipt } from "./debt-statement";
import type { PaperEntry } from "./PaperLedger";

const title = "BẢNG KÊ CÔNG NỢ";

function paymentMethodLabel(method?: string | null) {
  return method === "CASH" ? "Tiền mặt" : method === "TRANSFER" ? "Chuyển khoản" : method === "OTHER" ? "Khác" : method || "—";
}

type StatementItem = Pick<DocumentItem,
  "productName" | "quantityBase" | "unitPrice" | "lineTotal" | "pricingBasis" | "billingUnit" | "unitName" | "lineNote"
> & { documentId: number };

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

const formatKg = (kg: number) => Number(kg).toLocaleString("en-US", { maximumFractionDigits: 6 });

function invoiceRows(doc: CustomerDocument, items: StatementItem[]) {
  const rows = items.map(item => `<tr>
    <td>${printEscape(doc.documentCode)}</td>
    <td>${printEscape(item.productName)}${item.lineNote ? `<div class="muted">${printEscape(item.lineNote)}</div>` : ""}</td>
    <td>${formatKg(item.quantityBase)} kg</td>
    <td>${printEscape(item.pricingBasis === "LINE" ? `${printMoney(Number(item.unitPrice))} / dòng`
      : formatStockItemPrice(item, { documentType: "SALE", internal: false }))}</td>
    <td>${printMoney(Number(item.lineTotal))}</td>
  </tr>`).join("");
  const discount = items.reduce((total, item) => total + Number(item.lineTotal), 0) - Number(doc.totalAmount);
  return rows + (discount > 0.0001
    ? `<tr><td>${printEscape(doc.documentCode)}</td><td colspan="3">Giảm giá trên phiếu</td><td>-${printMoney(discount)}</td></tr>`
    : "");
}

export function CustomerDebtStatementModal({ customer, scope, from, to, onClose }: {
  customer: CustomerSummary;
  scope?: "all";
  from: string;
  to: string;
  onClose: () => void;
}) {
  const [form] = Form.useForm<{ from: Dayjs; to: Dayjs }>();
  const [loading, setLoading] = useState(false);
  const [printDocuments, setPrintDocuments] = useState<{ current: string; history?: string }>();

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
      const itemsByDocument = new Map<number, StatementItem[]>();
      for (const item of items) {
        const group = itemsByDocument.get(item.documentId) ?? [];
        group.push(item);
        itemsByDocument.set(item.documentId, group);
      }
      const renderProducts = (rows: CustomerDocument[]) => {
        if (!rows.length) return "<p>Không có phiếu bán trong phần này</p>";
        const days = new Map<string, { lines: string[]; kg: number; amount: number }>();
        for (const doc of rows) {
          const items = itemsByDocument.get(doc.id);
          if (!items?.length) throw new DebtStatementMismatch("Một phiếu bán thiếu chi tiết sản phẩm.");
          const date = doc.documentDate.slice(0, 10);
          const day = days.get(date) ?? { lines: [], kg: 0, amount: 0 };
          day.lines.push(invoiceRows(doc, items));
          day.kg += items.reduce((total, item) => total + Number(item.quantityBase), 0);
          day.amount += Number(doc.totalAmount);
          days.set(date, day);
        }
        return [...days].map(([date, day]) => `<section><h3>${printDate(date)}</h3>
          <table class="sales-print-table"><thead><tr>
          <th style="width:23%">Số phiếu</th><th style="width:24%">Sản phẩm</th>
          <th style="width:14%">Khối lượng</th><th style="width:21%">Đơn giá / đơn vị</th>
          <th style="width:18%">Thành tiền</th></tr></thead><tbody>${day.lines.join("")}
          <tr class="total"><td colspan="2">Tổng trong ngày</td><td>${formatKg(day.kg)} kg</td>
          <td></td><td>${printMoney(day.amount)}</td></tr></tbody></table></section>`).join("");
      };
      const tableRow = (label: string, amount: number) => `<tr><td style="text-align:center">${printEscape(label)}</td><td style="text-align:center">${printMoney(amount)}</td></tr>`;
      const receiptsByCode = new Map(receipts.map(row => [row.code, row]));
      const receiptTable = (rows: { date: string; label: string; amount: number; method?: string | null }[]) =>
        `<table style="text-align:center"><thead><tr><th style="text-align:center">Ngày</th>
        <th style="text-align:center">Khoản</th><th style="text-align:center">Hình thức</th>
        <th style="text-align:center">Số tiền</th></tr></thead><tbody>${rows.length ? rows.map(row => `<tr>
        <td style="text-align:center">${printDate(row.date.slice(0, 10))}</td>
        <td style="text-align:center">${printEscape(row.label)}</td>
        <td style="text-align:center">${printEscape(paymentMethodLabel(row.method))}</td>
        <td style="text-align:center">${printMoney(row.amount)}</td></tr>`).join("")
        : '<tr><td colspan="4" style="text-align:center">Không có khoản thu trong phần này</td></tr>'}</tbody></table>`;
      const productRows = renderProducts(statement.documents);
      const creditRows = statement.credits.map(row => ({
        ...row, method: row.label === "Đã thu" ? receiptsByCode.get(row.code)?.method : null,
      }));
      const creditTotal = (label: string) => creditRows.filter(row => row.label === label)
        .reduce((total, row) => total + row.amount, 0);
      const debtDiscount = creditTotal("Giảm nợ");
      const transferredCredit = statement.carried.reduce((total, row) => total + row.amount, statement.remainingCarry);
      const balanceLabel = statement.closing < 0 ? "Tiền khách trả trước còn dư" : "Khách còn phải trả";

      const customerHeading = `<p style="text-align:center"><strong>Xưởng Nhôm</strong> · Khách hàng ${printEscape(customer.name)}</p>`;
      const settledRounds = statement.settled.map(round => {
        const label = `Đã tất toán ${printDate(round.from)} – ${printDate(round.to)} · ${printMoney(round.total)}`;
        const content = `
        ${renderProducts(round.documents)}
        ${receiptTable(round.receipts.flatMap(row => [
          { ...row, label: "Đã thu", amount: Number(row.amount) },
          ...(Number(row.discount) > 0 ? [{ ...row, label: "Giảm nợ", amount: Number(row.discount), method: null }] : []),
        ]))}
        <p style="text-align:right"><strong>Còn phải trả: ${printMoney(0)}</strong></p>`;
        return { label, content };
      });
      const settledHistory = settledRounds.map(round => `<details><summary>✓ ${round.label}</summary>${round.content}</details>`).join("");
      const body = `<h1 style="text-align:center">${title}</h1>
        ${customerHeading}
        <p style="text-align:center">Phiếu bán từ ${printDate(start)} đến hết ${printDate(end)}</p>
        <h2>Tóm tắt công nợ</h2><table><thead><tr><th style="text-align:center;width:72%">Khoản</th><th style="text-align:center">Số tiền</th></tr></thead><tbody>
        ${tableRow("Nợ đầu kỳ", Math.max(0, statement.opening))}
        ${tableRow("Tiền hàng trong kỳ", statement.sales)}
        ${statement.charges.map(row => tableRow(`Phí dịch vụ ngày ${printDate(row.date)} · ${row.description}`, Number(row.amount))).join("")}
        ${tableRow("Đã thu tiền hàng trong kỳ", -creditTotal("Đã thu"))}
        ${debtDiscount > 0 ? tableRow("Đã giảm nợ", -debtDiscount) : ""}
        ${creditTotal("Bù trừ công nợ") ? tableRow("Đã bù trừ công nợ", -creditTotal("Bù trừ công nợ")) : ""}
        ${transferredCredit > 0 ? tableRow("Đã cấn tiền trả trước", -transferredCredit) : ""}
        ${statement.unusedCarry > 0 ? tableRow("Tiền trả trước chuyển sang chưa dùng", -statement.unusedCarry) : ""}
        <tr class="total"><td style="text-align:center">${balanceLabel}</td><td style="text-align:center">${printMoney(Math.abs(statement.closing))}</td></tr></tbody></table>
        <h2>Chi tiết phiếu bán</h2>
        ${productRows}
        <h2>Lịch sử thu tiền và cấn trừ</h2>
        ${receiptTable([...creditRows, ...statement.carried.map(row => ({
          ...row, label: "Cấn tiền trả trước từ lần nhận này", method: receiptsByCode.get(row.code)?.method,
        }))].sort((a, b) => a.date.localeCompare(b.date)))}
        ${statement.remainingCarry > 0 ? `<p>Tiền trả trước khác đã cấn: <strong>${printMoney(statement.remainingCarry)}</strong></p>` : ""}`;
      const current = printPage(title, body +
        (settledHistory ? `<section class="screen-only"><h2>Lịch sử đã tất toán</h2>${settledHistory}</section>` : ""));
      const history = printPage(title, body + `<section><h2>Lịch sử đã tất toán</h2>
        ${settledRounds.map(round => `<section><h3>${round.label}</h3>${round.content}</section>`).join("") || "<p>Không có đợt đã tất toán trong khoảng in.</p>"}</section>`);
      setPrintDocuments({ current, history });
    } catch (error) {
      message.error(error instanceof DebtStatementMismatch ? error.message : toApiError(error).message);
    } finally {
      setLoading(false);
    }
  }

  if (printDocuments) return <PrintDocument title={title} html={printDocuments.current}
    printLabel="In phần còn nợ" additionalPrint={{ label: "In kèm lịch sử", html: printDocuments.history }}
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
