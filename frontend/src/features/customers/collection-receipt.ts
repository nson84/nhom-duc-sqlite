import { printDate, printEscape as e, printMoney, printPage } from "../../components/print-document";
import { bankName, buildVietQrPayload, vietQrDataUrl } from "../../utils/vietqr";
import type { BankAccount } from "../settings/bank-accounts-api";
import type { BatchCollectionItem } from "../stock/stock-api";
import { hasBankAccount } from "./debt-print";

export async function receivingAccountQr(bank: BankAccount | undefined) {
  if (!hasBankAccount(bank)) return "";
  const image = await vietQrDataUrl(buildVietQrPayload({ bankBin: bank.bankBin, accountNo: bank.accountNo, amount: 0, note: "" }))
    .catch(() => "");
  return `<section class="invoice"><h3>Tài khoản nhận của cửa hàng</h3>
    <p>${e(bankName(bank.bankBin))} · ${e(bank.accountNo)} · ${e(bank.accountName)}</p>
    ${image ? `<img src="${image}" width="110" height="110" alt="VietQR tài khoản nhận" />` : ""}
  </section>`;
}

type CollectionReceipt = {
  date: string; method: string; collector: string; items: BatchCollectionItem[];
  advanceAmount?: number;
};

function receiptSection(receipt: CollectionReceipt) {
  const advance = receipt.advanceAmount ?? 0;
  const amount = receipt.items.reduce((sum, item) => sum + Number(item.amount), advance);
  const discount = receipt.items.reduce((sum, item) => sum + Number(item.discountAmount ?? 0), 0);
  return `<section class="invoice">
    <p>Ngày thu: ${printDate(receipt.date.slice(0, 10))} · ${e(receipt.method)} · Người thu: ${e(receipt.collector)}</p>
    <table><thead><tr><th>Số phiếu</th><th>Ngày lập phiếu</th><th>Số tiền đã thu</th>${discount ? "<th>Giảm nợ</th>" : ""}</tr></thead><tbody>
      ${receipt.items.map(item => `<tr><td>${e(item.documentCode)}</td><td>${printDate(item.documentDate.slice(0, 10))}</td><td>${printMoney(item.amount)}</td>${discount ? `<td>${printMoney(item.discountAmount ?? 0)}</td>` : ""}</tr>`).join("")}
      ${advance > 0 ? `<tr><td colspan="2">Khách trả trước</td><td>${printMoney(advance)}</td>${discount ? "<td></td>" : ""}</tr>` : ""}
      <tr class="total"><td colspan="2">Tổng đã thu</td><td>${printMoney(amount)}</td>${discount ? `<td>${printMoney(discount)}</td>` : ""}</tr>
    </tbody></table></section>`;
}

export async function buildCollectionReceipt(customer: string, store: string, receipt: CollectionReceipt,
  bank?: BankAccount, additional: CollectionReceipt[] = []) {
  const qr = await receivingAccountQr(bank);
  return printPage("Biên nhận thu nợ", `<h1>Biên nhận thu nợ · Đã thu</h1>
    <p>${e(store)}</p><p>Khách hàng: <strong>${e(customer)}</strong></p>
    ${[receipt, ...additional].map(receiptSection).join("")}
    ${qr ? "<p>QR chỉ cung cấp thông tin tài khoản. Khoản tiền trên đã được ghi nhận.</p>" : ""}
    ${qr}`);
}
