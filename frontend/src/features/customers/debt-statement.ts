import type { CustomerDocument } from "./customers-api";

export type StatementReceipt = {
  code: string;
  date: string;
  amount: number;
  status: string;
  method?: string | null;
  payer?: string | null;
  receiver?: string | null;
  discount?: number;
  transactionId?: number | null;
  settlementFrom?: string;
  settlementTo?: string;
};

export type StatementCharge = { code: string; date: string; amount: number; description: string };
export type StatementOffset = { code: string; date: string; amount: number; voidReason?: string | null };
type Credit = { date: string; code: string; amount: number; label: string };

export class DebtStatementMismatch extends Error {}

export function shouldPrintDebtReduction(amount: number) {
  return amount > 50_000;
}

export function renderMonthlyDebtCalculation({ month, from, sales, opening, services = 0, collected, adjustments,
  adjustmentLabel, closing, formatAmount }: {
  month: string;
  from: string;
  sales: number;
  opening: number;
  services?: number;
  collected: number;
  adjustments: number;
  adjustmentLabel: string;
  closing: number;
  formatAmount: (amount: number) => string;
}) {
  const monthNumber = Number(month.slice(5));
  const previousMonth = monthNumber === 1 ? `12/${Number(month.slice(0, 4)) - 1}` : String(monthNumber - 1);
  const carryPeriod = from.slice(0, 7) === month && from.slice(8) !== "01" ? "đầu khoảng in" : `chuyển từ tháng ${previousMonth}`;
  const closingLabel = closing < 0 ? `Khách còn dư cuối tháng ${monthNumber}` : `Tổng nợ còn lại trong tháng ${monthNumber}`;
  const row = (label: string, amount: number, sign = "") =>
    `<tr><th scope="row">${label}</th><td>${sign}${formatAmount(amount)}</td></tr>`;
  return `<table class="month-calculation" aria-label="Tính số dư tháng ${monthNumber}"><tbody>
      ${row(`Tổng tiền hàng trong tháng ${monthNumber}`, sales)}
      ${opening ? row(`${opening > 0 ? "Nợ" : "Tiền dư"} ${carryPeriod}`, Math.abs(opening), opening > 0 ? "+ " : "− ") : ""}
      ${services ? row("Phí dịch vụ", services, "+ ") : ""}
      ${collected ? row("Khách đã trả trong tháng", collected, "− ") : ""}
      ${adjustments ? row(adjustmentLabel, adjustments, "− ") : ""}
    </tbody><tfoot><tr class="month-balance"><th scope="row">${closingLabel}</th><td>${formatAmount(Math.abs(closing))}</td></tr></tfoot></table>`;
}

export function buildDebtStatement(input: {
  from: string;
  to: string;
  opening: number;
  closing: number;
  paperDate?: string;
  documents: CustomerDocument[];
  receipts: StatementReceipt[];
  charges: StatementCharge[];
  offsets: StatementOffset[];
}) {
  const { from, to, opening, closing, paperDate } = input;
  const inRange = (date: string) => date.slice(0, 10) >= from && date.slice(0, 10) <= to;
  const eligibleReceipt = (row: StatementReceipt) =>
    row.status === "CONFIRMED" && (!paperDate || row.date.slice(0, 10) > paperDate);

  const documents = input.documents.filter(row => row.status === "CONFIRMED" && !row.internalTransfer && inRange(row.documentDate))
    .sort((a, b) => a.documentDate.localeCompare(b.documentDate) || a.id - b.id);
  const charges = input.charges.filter(row => inRange(row.date));
  const credits: Credit[] = [];
  for (const row of input.receipts.filter(row => eligibleReceipt(row) && inRange(row.date))) {
    credits.push({ code: row.code, date: row.date, amount: Number(row.amount), label: "Đã thu" });
    if (Number(row.discount) > 0) {
      credits.push({ code: row.code, date: row.date, amount: Number(row.discount), label: "Giảm nợ" });
    }
  }
  for (const row of input.offsets.filter(row => !row.voidReason && inRange(row.date))) {
    credits.push({ code: row.code, date: row.date, amount: Number(row.amount), label: "Bù trừ công nợ" });
  }
  credits.sort((a, b) => a.date.localeCompare(b.date) || a.code.localeCompare(b.code));

  const sales = documents.reduce((total, row) => total + Number(row.totalAmount), 0);
  const services = charges.reduce((total, row) => total + Number(row.amount), 0);
  const periodCredits = credits.reduce((total, row) => total + row.amount, 0);
  if (Math.abs(opening + sales + services - periodCredits - closing) > 0.0001) {
    throw new DebtStatementMismatch("Số dư bảng kê chưa khớp sổ khách. Hãy kiểm tra nợ sổ cũ hoặc tải lại dữ liệu trước khi in.");
  }

  const settled: { from: string; to: string; documents: CustomerDocument[]; receipts: StatementReceipt[]; total: number }[] = [];
  const confirmedReceipts = input.receipts.filter(eligibleReceipt);
  const settledDocuments = new Set<number>();
  const settledReceipts = new Set<string>();
  for (const receipt of confirmedReceipts) {
    const start = receipt.settlementFrom;
    const end = receipt.settlementTo;
    if (!start || !end || start < from || end > to || start > end
      || !inRange(receipt.date) || (paperDate && start <= paperDate) || settledReceipts.has(receipt.code)) continue;

    const inRound = (date: string) => date.slice(0, 10) >= start && date.slice(0, 10) <= end;
    // Chỉ tách đợt ghi rõ khoảng đối chiếu. Các khoản chưa đủ căn cứ vẫn nằm trong bảng kê.
    if (confirmedReceipts.some(other => other.settlementFrom && other.settlementTo
      && (other.settlementFrom !== start || other.settlementTo !== end)
      && other.settlementFrom <= end && other.settlementTo >= start)) continue;

    const roundDocuments = documents.filter(doc => inRound(doc.documentDate));
    const roundReceipts = confirmedReceipts.filter(row => inRange(row.date) &&
      (row.settlementFrom === start && row.settlementTo === end || !row.settlementTo && inRound(row.date)));
    if (!roundDocuments.length || roundDocuments.some(doc => Number(doc.paidAmount ?? 0) > 0 || settledDocuments.has(doc.id))
      || roundReceipts.some(row => row.transactionId == null || settledReceipts.has(row.code))
      || charges.some(row => inRound(row.date))
      || input.offsets.some(row => !row.voidReason && inRound(row.date))) continue;

    const total = roundDocuments.reduce((sum, doc) => sum + Number(doc.totalAmount), 0);
    const cleared = roundReceipts.reduce((sum, row) => sum + Number(row.amount) + Number(row.discount ?? 0), 0);
    if (total <= 0 || Math.abs(total - cleared) > 0.0001) continue;

    settled.push({ from: start, to: end, documents: roundDocuments, receipts: roundReceipts, total });
    roundDocuments.forEach(doc => settledDocuments.add(doc.id));
    roundReceipts.forEach(row => settledReceipts.add(row.code));
  }

  // Tiền thu chung cũ được dùng theo thứ tự ngày nhận. Phần dư lấy từ cuối danh sách.
  const priorReceipts = input.receipts
    .filter(row => eligibleReceipt(row) && row.transactionId != null && !row.settlementTo && row.date.slice(0, 10) < from)
    .sort((a, b) => b.date.localeCompare(a.date) || b.code.localeCompare(a.code));
  const openingCredit = Math.max(0, -opening);
  let remainingCarry = Math.min(openingCredit, Math.max(0, sales + services - periodCredits));
  const carried: Credit[] = [];
  for (const row of priorReceipts) {
    if (remainingCarry <= 0) break;
    const amount = Math.min(remainingCarry, Number(row.amount));
    carried.push({ code: row.code, date: row.date, amount, label: "Trừ tiền trả trước từ lần nhận" });
    remainingCarry -= amount;
  }

  return { documents: documents.filter(doc => !settledDocuments.has(doc.id)), charges,
    period: { documents, credits, sales },
    credits: credits.filter(row => !settledReceipts.has(row.code)), carried, remainingCarry,
    sales: sales - settled.reduce((sum, round) => sum + round.total, 0), services, opening, closing,
    settled: settled.sort((a, b) => a.from.localeCompare(b.from)),
    unusedCarry: openingCredit - Math.min(openingCredit, Math.max(0, sales + services - periodCredits)) };
}
