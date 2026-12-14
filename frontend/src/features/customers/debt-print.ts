import dayjs from "dayjs";
import { formatMoney } from "../../utils/money";
import { formatQtyInput } from "../../utils/vnd-input";
import { vndToWords } from "../../utils/vnd-words";
import { bankName, buildVietQrPayload, toTransferNote, TRANSFER_NOTE_MAX, vietQrDataUrl } from "../../utils/vietqr";
import type { BankAccount } from "../settings/bank-accounts-api";
import type { ShopSettings } from "../settings/settings-api";
import { KG_PER_TA, KG_PER_TON } from "../products/product-stock-unit";
import type { DocumentItem, StockDocument } from "../stock/stock-api";
import type { CustomerDocument, CustomerSummary } from "./customers-api";

const PAYMENT_STATUS: Record<string, { text: string; tone: string }> = {
  UNPAID: { text: "Chưa thanh toán", tone: "unpaid" },
  PARTIAL: { text: "Thanh toán một phần", tone: "partial" },
  PAID: { text: "Đã thanh toán", tone: "paid" },
};

function paymentMethodLabel(raw: string | null | undefined): string {
  if (!raw) return "";
  const value = raw.trim();
  const upper = value.toUpperCase();
  if (upper === "CASH" || upper.includes("CASH") || value === "Tiền mặt") return "Tiền mặt";
  if (upper === "TRANSFER" || upper.includes("TRANSFER") || value === "Chuyển khoản") return "Chuyển khoản";
  if (upper === "OTHER" || value === "Khác") return "Khác";
  return value;
}

function lineQty(item: DocumentItem): string {
  const byArea = item.billingUnit === "m2" || item.unitName === "m²";
  if (byArea && item.widthM && item.heightM) {
    return `${formatQtyInput(item.quantityDocument)} m² (${formatQtyInput(item.widthM)}×${formatQtyInput(item.heightM)})`;
  }
  if (byArea) return `${formatQtyInput(item.quantityDocument)} m²`;
  return `${formatQtyInput(item.quantityDocument)} ${item.unitName || ""}`.trim();
}

const priceKgFormat = new Intl.NumberFormat("en-US", { maximumFractionDigits: 4 });

function distributionUnitPrice(item: DocumentItem): string {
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

function paymentBadge(doc: StockDocument): string {
  const status = PAYMENT_STATUS[doc.paymentStatus] ?? { text: doc.paymentStatus, tone: "unpaid" };
  const methods = [...new Set((doc.payments ?? []).map((p) => paymentMethodLabel(p.paymentMethod)).filter(Boolean))];
  const method = methods.length > 0 ? methods.join(", ") : paymentMethodLabel(doc.paymentMethod);
  const text = method ? `${status.text} · ${method}` : status.text;
  return `<span class="badge ${status.tone}">${escapeHtml(text)}</span>`;
}

function escapeHtml(value: string | null | undefined) {
  return (value ?? "").replace(/[&<>"']/g, (c) => `&#${c.charCodeAt(0)};`);
}

function outstandingAmount(doc: StockDocument) {
  return Math.max(0, Number(doc.totalAmount) - Number(doc.paidAmount));
}

/** Phiếu bán đã xác nhận còn nợ, cũ nhất trước. */
export function openDebtDocuments(docs: CustomerDocument[]): CustomerDocument[] {
  return docs
    .filter((d) => d.status === "CONFIRMED" && d.remainingAmount > 0)
    .sort((a, b) => dayjs(a.documentDate).valueOf() - dayjs(b.documentDate).valueOf());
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

export async function buildDebtListHtml(params: {
  customer: CustomerSummary;
  docs: StockDocument[];
  shop: ShopSettings | null;
  bank: BankAccount | null;
  withQr: boolean;
}): Promise<string> {
  const { customer, docs, shop, bank, withQr } = params;
  const now = dayjs();
  const distribution = customer.shopCode === "DISTRIBUTION";
  const total = docs.reduce((sum, doc) => sum + outstandingAmount(doc), 0);

  let qrBlock = "";
  if (withQr && hasBankAccount(bank) && total > 0) {
    const note = debtTransferNote(customer.name, total, now);
    const image = await vietQrDataUrl(
      buildVietQrPayload({ bankBin: bank.bankBin, accountNo: bank.accountNo, amount: total, note }),
    );
    qrBlock = `<div class="qr">
      <div class="qr-scan">
        <img src="${image}" alt="Mã QR chuyển khoản" />
      </div>
      <div class="qr-info">
        <div class="qr-title">Chuyển khoản VietQR</div>
        <table>
          <tr><td>Tài khoản</td><td><b>${escapeHtml(bank.label)}</b></td></tr>
          <tr><td>Ngân hàng</td><td><b>${escapeHtml(bankName(bank.bankBin))}</b></td></tr>
          <tr><td>Số tài khoản</td><td><b>${escapeHtml(bank.accountNo)}</b></td></tr>
          ${bank.accountName ? `<tr><td>Chủ tài khoản</td><td><b>${escapeHtml(bank.accountName)}</b></td></tr>` : ""}
          <tr><td>Số tiền</td><td><b>${formatMoney(total)}</b></td></tr>
          <tr><td>Nội dung</td><td><b>${escapeHtml(note)}</b></td></tr>
        </table>
      </div>
    </div>`;
  }

  const sorted = [...docs].sort((a, b) => a.documentDate.localeCompare(b.documentDate) || a.id - b.id);
  const months = new Map<string, StockDocument[]>();
  for (const doc of sorted) {
    const key = dayjs(doc.documentDate).format("MM/YYYY");
    const month = months.get(key) ?? [];
    month.push(doc);
    months.set(key, month);
  }
  const monthlyTables = [...months].map(([month, rows]) => {
    const lines = rows.map(doc => {
      const code = escapeHtml(doc.documentCode);
      const date = dayjs(doc.documentDate).format("DD/MM/YYYY");
      const itemRows = (doc.items ?? []).map((item, index) => `<tr>
        <td>${code}${index === 0 ? `${paymentBadge(doc)}<div class="people">Còn nợ: ${formatMoney(outstandingAmount(doc))}</div>` : ""}</td><td>${date}</td>
        <td>${escapeHtml(item.productName)}${item.categoryName ? `<div class="people">${escapeHtml(item.categoryName)}</div>` : ""}
          ${index === 0 && (doc.issuedBy || doc.receivedBy) ? `<div class="people">Xuất: ${escapeHtml(doc.issuedBy) || "—"} · Nhận: ${escapeHtml(doc.receivedBy) || "—"}</div>` : ""}</td>
        <td>${escapeHtml(lineQty(item))}</td><td>${distribution ? distributionUnitPrice(item) : formatMoney(item.unitPrice)}</td>
        <td>${formatMoney(item.lineTotal)}</td></tr>`).join("");
      return (itemRows || `<tr><td>${code}</td><td>${date}</td><td colspan="4">Không có dòng hàng</td></tr>`)
        + (Number(doc.discountAmount) > 0
          ? `<tr><td>${code}</td><td>${date}</td><td colspan="3">Giảm giá trên phiếu</td><td>-${formatMoney(doc.discountAmount)}</td></tr>`
          : "");
    }).join("");
    const sales = rows.reduce((sum, doc) => sum + Number(doc.totalAmount), 0);
    const due = rows.reduce((sum, doc) => sum + outstandingAmount(doc), 0);
    return `<section><h2>Tháng ${month}</h2>
      <table class="items"><thead><tr><th>Số phiếu</th><th>Ngày bán</th><th>Sản phẩm</th><th>Số lượng</th>
      <th>${distribution ? "Đơn giá (đ/kg)" : "Đơn giá"}</th><th>Thành tiền</th></tr></thead>
      <tbody>${lines}<tr class="total"><td colspan="5">Tổng tiền tháng</td><td>${formatMoney(sales)}</td></tr>
      <tr class="total"><td colspan="5">Còn nợ của các phiếu trong tháng</td><td>${formatMoney(due)}</td></tr></tbody></table></section>`;
  }).join("");

  const payments = sorted.flatMap(doc => (doc.payments ?? []).map(payment => ({ code: doc.documentCode, payment })))
    .sort((a, b) => a.payment.paymentDate.localeCompare(b.payment.paymentDate));
  const paymentTable = payments.length ? `<section><h2>Thu tiền phân bổ theo phiếu</h2>
    <table class="receipts"><thead><tr><th>Ngày</th><th>Số phiếu</th><th>Hình thức</th><th>Người thu</th><th>Số tiền</th></tr></thead>
    <tbody>${payments.map(({ code, payment }) => `<tr><td>${dayjs(payment.paymentDate).format("DD/MM/YYYY")}</td>
      <td>${escapeHtml(code)}</td><td>${escapeHtml(paymentMethodLabel(payment.paymentMethod)) || "—"}</td>
      <td>${escapeHtml(payment.collectedBy) || "—"}</td><td>${formatMoney(payment.amount)}</td></tr>`).join("")}</tbody></table></section>` : "";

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
      font-size: 12.5px;
      line-height: 1.35;
      -webkit-print-color-adjust: exact;
      print-color-adjust: exact;
    }
    .sheet { width: 100%; max-width: 190mm; margin: 0 auto; }
    .head { border-bottom: 1.5px solid #222; padding-bottom: 8px; }
    .shop-name { font-size: 15px; font-weight: 700; text-transform: uppercase; }
    .title { text-align: center; margin: 14px 0 4px; font-size: 20px; letter-spacing: 1px; }
    .sub { text-align: center; margin-bottom: 12px; }
    .meta td { padding: 2px 12px 2px 0; }
    table.items { width: 100%; border-collapse: collapse; margin-top: 8px; }
    .items th, .items td { border: 1px solid #222; padding: 5px 6px; vertical-align: middle; text-align: center; }
    .items th { background: #f2f2f2; }
    h2 { margin: 16px 0 4px; font-size: 15px; break-after: avoid; }
    .items, .receipts { table-layout: fixed; }
    .items th:nth-child(1) { width: 22%; }
    .items th:nth-child(2) { width: 13%; }
    .items th:nth-child(3) { width: 22%; }
    .items th:nth-child(4) { width: 12%; }
    .items th:nth-child(5) { width: 15%; }
    .items th:nth-child(6) { width: 16%; }
    .items td, .receipts td { overflow-wrap: anywhere; }
    tr { break-inside: avoid; }
    .people { margin-top: 2px; font-size: 11px; color: #444; }
    .badge { display: block; font-size: 11px; font-weight: 700; }
    .badge.unpaid { color: #8b162f; }
    .badge.partial { color: #884015; }
    .badge.paid { color: #166534; }
    .total td { font-weight: 700; background: #f5f5f5; }
    table.receipts { width: 100%; border-collapse: collapse; margin-top: 6px; }
    .receipts th, .receipts td { border: 1px solid #222; padding: 4px 6px; text-align: center; vertical-align: middle; }
    .receipts th { background: #f2f2f2; }
    .grand-debt { margin-top: 12px; text-align: center; font-size: 14px; font-weight: 700; border-top: 1.5px solid #222; padding-top: 6px; }
    .grand-debt strong { color: #8b162f; }
    .c { text-align: center; }
    .words { margin-top: 6px; font-style: italic; }
    .qr {
      display: flex; flex-wrap: wrap; gap: 14px; align-items: center;
      margin-top: 16px; padding: 10px; border: 1px dashed #555;
      page-break-inside: avoid;
    }
    .qr-card img { width: 120px; height: auto; border: 1px solid #ccc; border-radius: 6px; }
    .qr-scan { text-align: center; }
    .qr-scan img { width: 150px; height: 150px; }
    .qr-caption { font-size: 11px; color: #444; margin-top: 4px; max-width: 150px; }
    .qr-title { font-weight: 700; font-size: 14px; margin-bottom: 4px; }
    .qr-info td { padding: 2px 12px 2px 0; vertical-align: top; }
    .footer-note { margin-top: 18px; font-size: 11px; color: #444; border-top: 1px dashed #999; padding-top: 6px; }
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
    <h1 class="title">DANH SÁCH CÔNG NỢ KHÁCH HÀNG</h1>
    <div class="sub">Tính đến ${now.format("DD/MM/YYYY")}</div>
    <table class="meta">
      <tr><td>Khách hàng:</td><td><b>${escapeHtml(customer.name)}</b></td></tr>
      <tr><td>Số điện thoại:</td><td><b>${escapeHtml(customer.phone) || "—"}</b></td></tr>
      <tr><td>Số hóa đơn còn nợ:</td><td><b>${docs.length}</b></td></tr>
    </table>
    ${monthlyTables || `<p class="c">Khách không còn nợ</p>`}
    ${paymentTable}
    <div class="grand-debt">Tổng còn nợ: <strong>${formatMoney(total)}</strong></div>
    <div class="words"><b>Bằng chữ:</b> ${escapeHtml(vndToWords(total))}.</div>
    ${qrBlock}
    <div class="footer-note">In ngày ${now.format("DD/MM/YYYY")} · Phiếu còn nợ được nhóm theo tháng bán.</div>
  </div>
</body>
</html>`;
}
