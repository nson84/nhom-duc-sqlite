import { printDate, printEscape, printMoney, printPage } from "../../components/print-document";
import { formatStockItemPrice } from "../stock/document-print";
import type { DocumentItem } from "../stock/stock-api";
import { DebtStatementMismatch, type buildDebtStatement, type StatementReceipt } from "./debt-statement";

export const workshopDebtPrintTitle = "BẢNG KÊ CÔNG NỢ";

export type StatementItem = Pick<DocumentItem,
  "productName" | "quantityBase" | "unitPrice" | "lineTotal" | "pricingBasis" | "billingUnit" | "unitName" | "lineNote"
> & { documentId: number };

const formatKg = (kg: number) => kg.toLocaleString("en-US", { maximumFractionDigits: 6 });

function paymentMethodLabel(method?: string | null) {
  return method === "CASH" ? "Tiền mặt" : method === "TRANSFER" ? "Chuyển khoản" : method === "OTHER" ? "Khác" : method || "—";
}

function printTable(headings: string[], rows: string) {
  return `<table class="sales-print-table"><thead><tr>${headings.map(heading => `<th>${heading}</th>`).join("")}</tr></thead><tbody>${rows}</tbody></table>`;
}

export function renderWorkshopDebtStatement({ customerName, from, to, statement, items, receipts, includeSettled }: {
  customerName: string;
  from: string;
  to: string;
  statement: ReturnType<typeof buildDebtStatement>;
  items: StatementItem[];
  receipts: StatementReceipt[];
  includeSettled: boolean;
}) {
  const { documents, credits, sales } = includeSettled ? statement.period : statement;
  const itemsByDocument = new Map<number, StatementItem[]>();
  for (const item of items) {
    const group = itemsByDocument.get(item.documentId) ?? [];
    group.push(item);
    itemsByDocument.set(item.documentId, group);
  }

  const months = new Map<string, { lines: string[]; kg: number; amount: number }>();
  for (const doc of documents) {
    const lines = itemsByDocument.get(doc.id);
    if (!lines?.length) throw new DebtStatementMismatch("Một phiếu bán thiếu chi tiết sản phẩm.");
    const date = printDate(doc.documentDate.slice(0, 10));
    const number = printEscape(doc.documentCode);
    const key = doc.documentDate.slice(0, 7);
    const month = months.get(key) ?? { lines: [], kg: 0, amount: 0 };
    let lineTotal = 0;
    for (const item of lines) {
      const kg = Number(item.quantityBase);
      const amount = Number(item.lineTotal);
      const price = item.pricingBasis === "LINE" ? `${printMoney(Number(item.unitPrice))} / dòng`
        : formatStockItemPrice(item, { documentType: "SALE", internal: false });
      month.lines.push(`<tr><td>${number}</td><td>${date}</td>
        <td>${printEscape(item.productName)}${item.lineNote ? `<div class="muted">${printEscape(item.lineNote)}</div>` : ""}</td>
        <td>${formatKg(kg)} kg</td><td>${printEscape(price)}</td><td>${printMoney(amount)}</td></tr>`);
      month.kg += kg;
      lineTotal += amount;
    }
    const discount = lineTotal - Number(doc.totalAmount);
    if (discount > 0.0001) {
      month.lines.push(`<tr><td>${number}</td><td>${date}</td><td colspan="3">Giảm giá trên phiếu</td><td>-${printMoney(discount)}</td></tr>`);
    }
    month.amount += Number(doc.totalAmount);
    months.set(key, month);
  }
  const monthlyTables = [...months].map(([key, month]) => `<section><h3>Tháng ${key.slice(5)}/${key.slice(0, 4)}</h3>
    ${printTable(["Số phiếu", "Ngày bán", "Sản phẩm", "Khối lượng", "Đơn giá", "Thành tiền"],
      month.lines.join("") + `<tr class="total"><td colspan="3">Tổng trong tháng</td><td>${formatKg(month.kg)} kg</td><td></td><td>${printMoney(month.amount)}</td></tr>`)}</section>`).join("");

  const receiptDetails = new Map(receipts.map(row => [row.code, row]));
  const payments = credits.filter(row => row.label === "Đã thu");
  const adjustments = credits.filter(row => row.label !== "Đã thu");
  const sum = (label: string) => credits.filter(row => row.label === label).reduce((total, row) => total + row.amount, 0);
  const summaryRow = (label: string, amount: number) => `<tr><td>${label}</td><td>${printMoney(amount)}</td></tr>`;
  const debtDiscount = sum("Giảm nợ");
  const offsets = sum("Bù trừ công nợ");
  const balanceLabel = statement.closing < 0 ? "Khách còn dư" : "Còn phải trả";

  return printPage(workshopDebtPrintTitle, `<main class="workshop-debt"><header class="workshop-debt-header">
    <h1>${workshopDebtPrintTitle}</h1>
    <p><strong>Xưởng Nhôm</strong> · Khách hàng ${printEscape(customerName)}</p>
    <p>${includeSettled ? "Bảng kê đầy đủ" : "Bảng kê phần còn nợ"} · ${printDate(from)} – ${printDate(to)}</p>
    </header>
    <h2>Tiền hàng theo tháng</h2>
    ${monthlyTables || "<p>Không có phiếu bán trong phần này</p>"}
    ${statement.charges.length ? `<h2>Phí dịch vụ</h2>
    ${printTable(["Ngày", "Nội dung", "Số tiền"], statement.charges.map(row => `<tr>
      <td>${printDate(row.date.slice(0, 10))}</td><td>${printEscape(row.description)}</td><td>${printMoney(Number(row.amount))}</td>
    </tr>`).join(""))}` : ""}
    <h2>Lịch sử trả tiền</h2>
    ${payments.length ? printTable(["Ngày", "Người trả", "Người nhận", "Phương thức", "Số tiền"], payments.map(row => {
      const entry = receiptDetails.get(row.code);
      return `<tr><td>${printDate(row.date.slice(0, 10))}</td><td>${printEscape(entry?.payer?.trim() || "—")}</td>
        <td>${printEscape(entry?.receiver?.trim() || "—")}</td><td>${printEscape(paymentMethodLabel(entry?.method))}</td>
        <td>${printMoney(row.amount)}</td></tr>`;
    }).join("")) : "<p>Không có lần trả trong phần này</p>"}
    ${adjustments.length ? `<h2>Giảm nợ và bù trừ</h2>
    ${printTable(["Ngày", "Khoản", "Số tiền"], adjustments.map(row => `<tr><td>${printDate(row.date.slice(0, 10))}</td>
      <td>${printEscape(row.label)}</td><td>${printMoney(row.amount)}</td></tr>`).join(""))}` : ""}
    <h2>Tổng kết công nợ</h2>
    ${printTable(["Khoản", "Số tiền"], `
      ${statement.opening ? summaryRow(statement.opening > 0 ? "Nợ đầu kỳ" : "Tiền trả trước đầu kỳ", statement.opening) : ""}
      ${summaryRow("Tổng tiền hàng", sales)}
      ${statement.charges.length ? summaryRow("Tổng phí dịch vụ", statement.services) : ""}
      ${summaryRow("Đã trả", -sum("Đã thu") || 0)}
      ${debtDiscount ? summaryRow("Đã giảm nợ", -debtDiscount) : ""}
      ${offsets ? summaryRow("Đã bù trừ công nợ", -offsets) : ""}
      <tr class="total debt-balance${statement.closing > 0 ? " debt-balance-due" : ""}"><td>${balanceLabel}</td><td>${printMoney(Math.abs(statement.closing))}</td></tr>`)}
  </main>`);
}
