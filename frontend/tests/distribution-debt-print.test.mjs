import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';
import dayjs from 'dayjs';
import ts from 'typescript';

function loadPrintModule(dependencies) {
  const source = readFileSync(new URL('../src/features/customers/debt-print.ts', import.meta.url), 'utf8');
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  });
  const exports = {};
  vm.runInNewContext(outputText, { exports, require: name => dependencies[name] });
  return exports;
}

test('prints one table per month with net totals, allocated receipts and QR for the outstanding balance', async () => {
  const money = value => `${new Intl.NumberFormat('vi-VN').format(Number(value))} đ`;
  let qrAmount;
  const { buildDebtListHtml } = loadPrintModule({
    dayjs,
    '../../utils/money': { formatMoney: money },
    '../../utils/vnd-input': { formatQtyInput: String },
    '../../utils/vnd-words': { vndToWords: String },
    '../../utils/vietqr': {
      bankName: String, TRANSFER_NOTE_MAX: 50, toTransferNote: String,
      buildVietQrPayload: ({ amount }) => { qrAmount = amount; return 'payload'; },
      vietQrDataUrl: async () => 'data:image/png;base64,TEST',
    },
    '../products/product-stock-unit': { KG_PER_TA: 100, KG_PER_TON: 1000 },
  });
  const voucher = (documentCode, documentDate, totalAmount, paidAmount, payment) => ({
    documentCode, documentDate, totalAmount, paidAmount, subtotal: totalAmount,
    items: [{ productName: 'Nhôm', categoryName: 'Nhôm chung', quantityBase: 10, quantityDocument: 10,
      unitName: 'kg', pricingBasis: 'KG', unitPrice: totalAmount / 10, lineTotal: totalAmount }],
    payments: payment ? [payment] : [],
  });
  const a = voucher('PP-01', '2026-11-02', 1000, 300, { paymentDate: '2026-12-01', amount: 300, collectedBy: 'Hải', paymentMethod: 'CASH' });
  a.discountAmount = 100;
  a.subtotal = 1100;
  a.items[0].lineTotal = 1100;
  const b = voucher('PP-02', '2026-11-20', 2000, 100, { paymentDate: '2026-12-01', amount: 100, collectedBy: 'Thuấn', paymentMethod: 'TRANSFER' });
  const c = voucher('PP-03', '2026-12-10', 3000, 0);
  const html = await buildDebtListHtml({
    customer: { name: 'Khách mẫu', shopCode: 'DISTRIBUTION' }, docs: [c, b, a],
    shop: null, bank: { bankBin: '1234', accountNo: '5678', label: 'Tài khoản mẫu' }, withQr: true,
  });
  assert.equal((html.match(/<table class="items">/g) ?? []).length, 2);
  assert.match(html, /Tháng 11\/2026[\s\S]*PP-01[\s\S]*Giảm giá trên phiếu[\s\S]*PP-02[\s\S]*Tổng tiền tháng[\s\S]*3\.000 đ[\s\S]*Tháng 12\/2026/);
  assert.match(html, /Thu tiền phân bổ theo phiếu[\s\S]*PP-01[\s\S]*Hải[\s\S]*PP-02[\s\S]*Thuấn/);
  assert.doesNotMatch(html, /class="badge|Còn nợ của các phiếu trong tháng/);
  assert.match(html, /Tổng kết công nợ[\s\S]*6\.000 đ[\s\S]*-400 đ[\s\S]*Tổng còn nợ: <strong>5\.600 đ<\/strong>[\s\S]*Thông tin chuyển khoản[\s\S]*<\/section>\s*<\/div>\s*<\/body>/);
  assert.equal(qrAmount, 5600);
});
