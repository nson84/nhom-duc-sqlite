import { printDate, printEscape, printMoney, printPage } from "../../components/print-document";
import { formatStockItemPrice } from "../stock/document-print";
import type { DocumentItem } from "../stock/stock-api";
import { DebtStatementMismatch, renderMonthlyDebtCalculation, shouldPrintDebtReduction, type buildDebtStatement, type StatementReceipt } from "./debt-statement";

export const workshopDebtPrintTitle = "BẢNG KÊ CÔNG NỢ";

export type StatementItem = Pick<DocumentItem,
  "productName" | "quantityBase" | "unitPrice" | "lineTotal" | "pricingBasis" | "billingUnit" | "unitName" | "lineNote"
> & { documentId: number };

const formatKg = (kg: number) => kg.toLocaleString("en-US", { maximumFractionDigits: 6 });

function paymentMethodLabel(method?: string | null) {
  return method === "CASH" ? "Tiền mặt" : method === "TRANSFER" ? "Chuyển khoản" : method === "OTHER" ? "Khác" : method || "—";
}

function printTable(headings: string[], rows: string, className = "") {
  return `<table class="sales-print-table${className ? ` ${className}` : ""}"><thead><tr>${headings.map(heading => `<th>${heading}</th>`).join("")}</tr></thead><tbody>${rows}</tbody></table>`;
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

  const months = new Map<string, {
    lines: string[];
    kg: number;
    sales: number;
    charges: typeof statement.charges;
    credits: typeof credits;
  }>();
  function monthFor(date: string) {
    const key = date.slice(0, 7);
    let month = months.get(key);
    if (!month) {
      month = { lines: [], kg: 0, sales: 0, charges: [], credits: [] };
      months.set(key, month);
    }
    return month;
  }
  for (const doc of documents) {
    const lines = itemsByDocument.get(doc.id);
    if (!lines?.length) throw new DebtStatementMismatch("Một phiếu bán thiếu chi tiết sản phẩm.");
    const date = printDate(doc.documentDate.slice(0, 10));
    const number = printEscape(doc.documentCode);
    const month = monthFor(doc.documentDate);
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
    if (discount >= 10_000) {
      month.lines.push(`<tr><td>${number}</td><td>${date}</td><td colspan="3">Giảm giá trên phiếu</td><td>-${printMoney(discount)}</td></tr>`);
    }
    month.sales += Number(doc.totalAmount);
  }
  for (const charge of statement.charges) monthFor(charge.date).charges.push(charge);
  for (const credit of credits) monthFor(credit.date).credits.push(credit);

  const receiptDetails = new Map(receipts.map(row => [row.code, row]));
  const balanceText = (amount: number) => amount > 0 ? "Còn nợ" : amount < 0 ? "Khách còn dư" : "Đã cân bằng";
  const balanceLine = (label: string, amount: number, className: string) =>
    `<p class="${className}">${label} <strong>${balanceText(amount)} · ${printMoney(Math.abs(amount))}</strong></p>`;
  let balance = statement.opening;
  const monthlyTables = [...months].sort(([a], [b]) => a.localeCompare(b)).map(([key, month]) => {
    const opening = balance;
    const payments = month.credits.filter(row => row.label === "Đã thu");
    const adjustments = month.credits.filter(row => row.label !== "Đã thu");
    const serviceTotal = month.charges.reduce((sum, row) => sum + Number(row.amount), 0);
    const collected = payments.reduce((sum, row) => sum + row.amount, 0);
    const adjusted = adjustments.reduce((sum, row) => sum + row.amount, 0);
    balance = Number((opening + month.sales + serviceTotal - collected - adjusted).toFixed(4));
    const printedAdjustments = adjustments.filter(row => row.label !== "Giảm nợ" || shouldPrintDebtReduction(row.amount));
    const printedAdjustmentTotal = printedAdjustments.reduce((sum, row) => sum + row.amount, 0);
    return `<section><h2>Tháng ${key.slice(5)}/${key.slice(0, 4)}</h2>
    ${balanceLine("Số dư đầu tháng", opening, "month-opening")}
    ${month.lines.length ? printTable(["Số phiếu", "Ngày bán", "Sản phẩm", "Khối lượng", "Đơn giá", "Thành tiền"],
      month.lines.join("") + `<tr class="total"><td colspan="3">Tổng tiền hàng tháng</td><td>${formatKg(month.kg)} kg</td><td></td><td>${printMoney(month.sales)}</td></tr>`, "month-sales")
      : "<p>Không phát sinh tiền hàng.</p>"}
    ${month.charges.length ? `<h3>Phí dịch vụ</h3>${printTable(["Ngày", "Nội dung", "Số tiền"], month.charges.map(row => `<tr>
      <td>${printDate(row.date.slice(0, 10))}</td><td>${printEscape(row.description)}</td><td>${printMoney(Number(row.amount))}</td>
    </tr>`).join("") + `<tr class="total"><td colspan="2">Tổng phí dịch vụ</td><td>${printMoney(serviceTotal)}</td></tr>`)}` : ""}
    ${payments.length ? `<h3>Khách trả trong tháng</h3>${printTable(["Ngày thực nhận", "Người trả", "Người nhận", "Phương thức", "Số tiền"], payments.map(row => {
      const entry = receiptDetails.get(row.code);
      return `<tr><td>${printDate(row.date.slice(0, 10))}</td><td>${printEscape(entry?.payer?.trim() || "—")}</td>
        <td>${printEscape(entry?.receiver?.trim() || "—")}</td><td>${printEscape(paymentMethodLabel(entry?.method))}</td>
        <td>${printMoney(row.amount)}</td></tr>`;
    }).join("") + `<tr class="total"><td colspan="4">Tổng đã trả</td><td>${printMoney(collected)}</td></tr>`)}` : "<p>Không có lần trả trong tháng.</p>"}
    ${printedAdjustments.length ? `<h3>Giảm nợ và bù trừ</h3>${printTable(["Ngày", "Khoản", "Số tiền"], printedAdjustments.map(row => `<tr><td>${printDate(row.date.slice(0, 10))}</td>
      <td>${printEscape(row.label)}</td><td>${printMoney(row.amount)}</td></tr>`).join(""))}` : ""}
    ${renderMonthlyDebtCalculation({ month: key, from, sales: month.sales, opening, services: serviceTotal,
      collected, adjustments: printedAdjustmentTotal, adjustmentLabel: "Giảm nợ và bù trừ", closing: balance, formatAmount: printMoney })}</section>`;
  }).join("");
  if (Math.abs(balance - statement.closing) > 0.0001) {
    throw new DebtStatementMismatch("Số dư các tháng chưa khớp với tổng công nợ. Hãy tải lại dữ liệu trước khi in.");
  }
  const sum = (label: string) => credits.filter(row => row.label === label).reduce((total, row) => total + row.amount, 0);
  const summaryRow = (label: string, amount: number) => `<tr><td>${label}</td><td>${printMoney(amount)}</td></tr>`;
  const debtDiscount = credits.filter(row => row.label === "Giảm nợ" && shouldPrintDebtReduction(row.amount))
    .reduce((total, row) => total + row.amount, 0);
  const offsets = sum("Bù trừ công nợ");
  const balanceLabel = statement.closing < 0 ? "Khách còn dư" : "Còn phải trả";

  return printPage(workshopDebtPrintTitle, `<main class="workshop-debt"><header class="workshop-debt-header">
    <h1>${workshopDebtPrintTitle}</h1>
    <p><strong>Xưởng Nhôm</strong> · Khách hàng <strong>${printEscape(customerName)}</strong></p>
    <p>${includeSettled ? "Bảng kê đầy đủ" : "Bảng kê phần còn nợ"} · <strong>${printDate(from)} – ${printDate(to)}</strong></p>
    </header>
    ${monthlyTables || "<p>Không phát sinh giao dịch trong khoảng in.</p>"}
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
