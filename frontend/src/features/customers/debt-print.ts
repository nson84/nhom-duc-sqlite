import dayjs from "dayjs";
import { formatMoney } from "../../utils/money";
import { formatQtyInput } from "../../utils/vnd-input";
import { vndToWords } from "../../utils/vnd-words";
import { bankName, buildVietQrPayload, toTransferNote, TRANSFER_NOTE_MAX, vietQrDataUrl } from "../../utils/vietqr";
import type { BankAccount } from "../settings/bank-accounts-api";
import type { ShopSettings } from "../settings/settings-api";
import { KG_PER_TA, KG_PER_TON } from "../products/product-stock-unit";
import type { StatementItem } from "./workshop-debt-print";
import { DebtStatementMismatch, renderMonthlyDebtCalculation, shouldPrintDebtReduction, type StatementReceipt } from "./debt-statement";
import type { CustomerDocument, CustomerSummary } from "./customers-api";

function paymentMethodLabel(raw: string | null | undefined): string {
  if (!raw) return "";
  const value = raw.trim();
  const upper = value.toUpperCase();
  if (upper === "CASH" || upper.includes("CASH") || value === "Tiền mặt") return "Tiền mặt";
  if (upper === "TRANSFER" || upper.includes("TRANSFER") || value === "Chuyển khoản") return "Chuyển khoản";
  if (upper === "OTHER" || value === "Khác") return "Khác";
  return value;
}

const priceKgFormat = new Intl.NumberFormat("en-US", { maximumFractionDigits: 4 });

function distributionUnitPrice(item: StatementItem): string {
  const kg = Number(item.quantityBase);
  const price = Number(item.unitPrice);
  const perKg = item.pricingBasis === "KG" ? price
    : item.pricingBasis === "TA" ? price / KG_PER_TA
    : item.pricingBasis === "TON" ? price / KG_PER_TON
    : kg > 0 ? Number(item.lineTotal) / kg : NaN;
  if (!Number.isFinite(perKg)) return "—";
  const approximate = Number(perKg.toFixed(4)) !== perKg;
  return `${approximate ? "≈ " : ""}${priceKgFormat.format(perKg)} đ/kg`;
}

function escapeHtml(value: string | null | undefined) {
  return (value ?? "").replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
}

export function hasBankAccount(account: BankAccount | null | undefined): account is BankAccount {
  return Boolean(account?.bankBin && account.accountNo);
}

/** "KHACH A tra 7500000 18h05 05-11-2026" — cắt bớt tên để vừa giới hạn ký tự của ngân hàng. */
export function debtTransferNote(customerName: string, amount: number, at: dayjs.Dayjs): string {
  const suffix = ` tra ${Math.round(amount)} ${at.format("HH[h]mm DD-MM-YYYY")}`;
  const name = toTransferNote(customerName).slice(0, Math.max(0, TRANSFER_NOTE_MAX - suffix.length)).trim();
  return toTransferNote(`${name}${suffix}`);
}

export type DistributionStatementData = {
  opening: number;
  closing: number;
  documents: CustomerDocument[];
  items: StatementItem[];
  receipts: StatementReceipt[];
};

export async function buildDebtListHtml(params: {
  customer: Pick<CustomerSummary, "name" | "phone">;
  statement: DistributionStatementData;
  from: string;
  to: string;
  shop: ShopSettings | null;
  bank: BankAccount | null;
  withQr: boolean;
}): Promise<string> {
  const { customer, statement, from, to, shop, bank, withQr } = params;
  const now = dayjs();
  const total = Math.max(0, Number(statement.closing));

  let qrBlock = "";
  if (withQr && hasBankAccount(bank) && total > 0) {
    const note = debtTransferNote(customer.name, total, now);
    const image = await vietQrDataUrl(
      buildVietQrPayload({ bankBin: bank.bankBin, accountNo: bank.accountNo, amount: total, note }),
    );
    qrBlock = `<section class="transfer"><h2>Thông tin chuyển khoản</h2><div class="qr">
      <div class="qr-scan">
        <img src="${image}" alt="Mã QR chuyển khoản" />
      </div>
      <div class="qr-info">
        <table>
          <tr><td>Tài khoản</td><td><b>${escapeHtml(bank.label)}</b></td></tr>
          <tr><td>Ngân hàng</td><td><b>${escapeHtml(bankName(bank.bankBin))}</b></td></tr>
          <tr><td>Số tài khoản</td><td><b>${escapeHtml(bank.accountNo)}</b></td></tr>
          ${bank.accountName ? `<tr><td>Chủ tài khoản</td><td><b>${escapeHtml(bank.accountName)}</b></td></tr>` : ""}
          <tr><td>Số tiền</td><td><b>${formatMoney(total)}</b></td></tr>
          <tr><td>Nội dung</td><td><b>${escapeHtml(note)}</b></td></tr>
        </table>
      </div>
    </div></section>`;
  }

  const sorted = [...statement.documents].sort((a, b) => a.documentDate.localeCompare(b.documentDate) || a.id - b.id);
  const items = new Map<number, StatementItem[]>();
  for (const row of statement.items) {
    const lines = items.get(row.documentId) ?? [];
    lines.push(row);
    items.set(row.documentId, lines);
  }
  const months = new Map<string, { docs: CustomerDocument[]; receipts: StatementReceipt[] }>();
  const monthFor = (date: string) => {
    const key = date.slice(0, 7);
    let month = months.get(key);
    if (!month) {
      month = { docs: [], receipts: [] };
      months.set(key, month);
    }
    return month;
  };
  for (const doc of sorted) {
    monthFor(doc.documentDate).docs.push(doc);
  }
  const receipts = statement.receipts.filter(row => row.status === "CONFIRMED")
    .sort((a, b) => a.date.localeCompare(b.date) || a.code.localeCompare(b.code));
  for (const receipt of receipts) monthFor(receipt.date).receipts.push(receipt);
  const balanceText = (balance: number) => balance > 0 ? "Còn nợ" : balance < 0 ? "Khách còn dư" : "Đã cân bằng";
  let balance = Number(statement.opening);
  const monthlyTables = [...months].sort(([a], [b]) => a.localeCompare(b)).map(([month, { docs, receipts }]) => {
    const opening = balance;
    const lines = docs.map(doc => {
      const code = escapeHtml(doc.documentCode);
      const date = dayjs(doc.documentDate).format("DD/MM/YYYY");
      const documentItems = items.get(doc.id);
      if (!documentItems?.length) throw new DebtStatementMismatch("Một phiếu bán thiếu chi tiết sản phẩm.");
      const itemRows = documentItems.map(item => `<tr>
        <td>${code}</td><td>${date}</td><td>${escapeHtml(item.productName)}</td>
        <td>${formatQtyInput(Number(item.quantityBase))} kg</td><td>${distributionUnitPrice(item)}</td>
        <td>${formatMoney(item.lineTotal)}</td></tr>`).join("");
      const discount = documentItems.reduce((sum, item) => sum + Number(item.lineTotal), 0) - Number(doc.totalAmount);
      return itemRows + (discount >= 10_000
          ? `<tr><td>${code}</td><td>${date}</td><td colspan="3">Giảm giá trên phiếu</td><td>-${formatMoney(discount)}</td></tr>`
          : "");
    }).join("");
    const sales = docs.reduce((sum, doc) => sum + Number(doc.totalAmount), 0);
    const collected = receipts.reduce((sum, row) => sum + Number(row.amount), 0);
    const discounts = receipts.map(row => Number(row.discount ?? 0));
    const totalDiscounts = discounts.reduce((sum, amount) => sum + amount, 0);
    const printedDiscounts = discounts.filter(shouldPrintDebtReduction).reduce((sum, amount) => sum + amount, 0);
    balance = Number((opening + sales - collected - totalDiscounts).toFixed(4));
    const monthLabel = dayjs(month + "-01").format("MM/YYYY");
    return `<section><h2>Tháng ${monthLabel}</h2>
      <p>Số dư đầu tháng: <b>${balanceText(opening)} · ${formatMoney(Math.abs(opening))}</b></p>
      ${lines ? `<table class="items"><thead><tr><th>Số phiếu</th><th>Ngày bán</th><th>Sản phẩm</th><th>Khối lượng</th>
      <th>Đơn giá (đ/kg)</th><th>Thành tiền</th></tr></thead>
      <tbody>${lines}<tr class="total"><td colspan="5">Tổng tiền hàng tháng</td><td>${formatMoney(sales)}</td></tr></tbody></table>`
        : "<p>Không phát sinh tiền hàng.</p>"}
      ${receipts.length ? `<h3>Khách trả trong tháng</h3><table class="receipts"><thead><tr>
        <th>Ngày thực nhận</th><th>Người trả</th><th>Người nhận</th><th>Phương thức</th><th>Số tiền</th></tr></thead>
        <tbody>${receipts.map(row => `<tr><td>${dayjs(row.date).format("DD/MM/YYYY")}</td>
          <td>${escapeHtml(row.payer) || "—"}</td><td>${escapeHtml(row.receiver) || "—"}</td>
          <td>${escapeHtml(paymentMethodLabel(row.method)) || "—"}</td><td>${formatMoney(row.amount)}</td></tr>`).join("")}
        <tr class="total"><td colspan="4">Tổng đã trả</td><td>${formatMoney(collected)}</td></tr></tbody></table>`
        : "<p>Không có lần trả trong tháng.</p>"}
      ${renderMonthlyDebtCalculation({ month, from, sales, opening, collected, adjustments: printedDiscounts,
        adjustmentLabel: "Giảm nợ trong tháng", closing: balance, formatAmount: formatMoney })}
    </section>`;
  }).join("");
  if (Math.abs(balance - Number(statement.closing)) > 0.0001) {
    throw new DebtStatementMismatch("Số dư cuối bảng kê chưa khớp với dữ liệu công nợ.");
  }

  return `<!doctype html>
<html lang="vi">
<head>
  <meta charset="utf-8" />
  <title>Danh sách nợ - ${escapeHtml(customer.name)} - ${now.format("DD-MM-YYYY")}</title>
  <style>
    @page { size: A4; margin: 12mm 14mm; }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      color: #111;
      font-family: "Times New Roman", Times, serif;
      font-size: 16.25px;
      line-height: 1.35;
      -webkit-print-color-adjust: exact;
      print-color-adjust: exact;
    }
    .sheet { width: 100%; max-width: 190mm; margin: 0 auto; }
    .head { border-bottom: 1.5px solid #222; padding-bottom: 8px; }
    .shop-name { font-size: 19.5px; font-weight: 700; text-transform: uppercase; }
    .title { text-align: center; margin: 14px 0 4px; font-size: 26px; letter-spacing: 1px; }
    .sub { text-align: center; margin-bottom: 12px; }
    .meta td { padding: 2px 12px 2px 0; }
    table.items { width: 100%; border-collapse: collapse; margin-top: 8px; }
    .items th, .items td { border: 1px solid #222; padding: 5px 6px; vertical-align: middle; text-align: center; }
    .items th { background: #f2f2f2; }
    h2 { margin: 12px 0 4px; font-size: 19.5px; break-after: avoid; }
    h3 { margin: 8px 0 4px; font-size: 16.9px; break-after: avoid; }
    .items, .receipts { table-layout: fixed; }
    .items th:nth-child(1) { width: 22%; }
    .items th:nth-child(2) { width: 18%; }
    .items th:nth-child(3) { width: 17%; }
    .items th:nth-child(4) { width: 12%; }
    .items th:nth-child(5) { width: 15%; }
    .items th:nth-child(6) { width: 16%; }
    .items td, .receipts td { overflow-wrap: anywhere; }
    .items td:nth-child(2) { white-space: nowrap; }
    tr { break-inside: avoid; }
    .total td { font-weight: 700; background: #f5f5f5; }
    table.receipts { width: 100%; border-collapse: collapse; margin-top: 6px; }
    .receipts th, .receipts td { border: 1px solid #222; padding: 4px 6px; text-align: center; vertical-align: middle; }
    .receipts th { background: #f2f2f2; }
    .grand-debt { margin-top: 12px; text-align: center; font-size: 18.2px; font-weight: 700; border-top: 1.5px solid #222; padding-top: 6px; }
    .grand-debt strong { color: #8b162f; }
    .month-calculation { width: fit-content; max-width: 100%; margin: 6px 0 6px auto; border-collapse: collapse; break-inside: avoid; }
    .month-calculation th, .month-calculation td { padding: 3px 6px; }
    .month-calculation th { text-align: left; font-weight: normal; }
    .month-calculation td { text-align: right; white-space: nowrap; font-weight: bold; font-variant-numeric: tabular-nums; }
    .month-calculation .month-balance > * { border-top: 1px solid #333; font-weight: bold; }
    .c { text-align: center; }
    .words { margin-top: 6px; font-style: italic; }
    .qr {
      display: flex; flex-wrap: wrap; gap: 14px; align-items: center;
      padding: 8px 0;
    }
    .transfer { break-inside: avoid; }
    .qr-scan { text-align: center; }
    .qr-scan img { width: 150px; height: 150px; }
    .qr-info td { padding: 2px 12px 2px 0; vertical-align: top; }
    @media screen {
      body { background: #e8e8e8; padding: 16px; }
      .sheet { background: #fff; padding: 14mm 12mm; box-shadow: 0 2px 12px rgba(0,0,0,.18); }
    }
    @media print { body { background: #fff; padding: 0; } .sheet { padding: 0; box-shadow: none; } }
  </style>
</head>
<body>
  <div class="sheet">
    <div class="head">
      <div class="shop-name">${escapeHtml(shop?.shopName || "Cửa hàng nhôm")}</div>
      <div>${escapeHtml(shop?.shopAddress || "")}</div>
      ${shop?.shopPhone ? `<div>Điện thoại: ${escapeHtml(shop.shopPhone)}</div>` : ""}
    </div>
    <h1 class="title">BẢNG ĐỐI CHIẾU CÔNG NỢ</h1>
    <div class="sub"><strong>${dayjs(from).format("DD/MM/YYYY")} – ${dayjs(to).format("DD/MM/YYYY")}</strong></div>
    <table class="meta">
      <tr><td>Khách hàng:</td><td><b>${escapeHtml(customer.name)}</b></td></tr>
      <tr><td>Số điện thoại:</td><td><b>${escapeHtml(customer.phone) || "—"}</b></td></tr>
    </table>
    ${monthlyTables || `<p class="c">Không phát sinh giao dịch trong kỳ.</p>`}
    <div class="grand-debt">Số dư đến ${dayjs(to).format("DD/MM/YYYY")}: <strong>${balanceText(balance)} · ${formatMoney(Math.abs(balance))}</strong></div>
    <div class="words"><b>Bằng chữ:</b> ${escapeHtml(vndToWords(Math.abs(balance)))}.</div>
    ${qrBlock}
  </div>
</body>
</html>`;
}
