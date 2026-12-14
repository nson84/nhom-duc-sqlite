import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';
import dayjs from 'dayjs';
import ts from 'typescript';
function loadModule(file, dependencies = {}) {
  const source = readFileSync(new URL(`../src/features/customers/${file}`, import.meta.url), 'utf8');
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  });
  const exports = {};
  vm.runInNewContext(outputText, { exports, require: name => dependencies[name] });
  return exports;
}

test('prints one table per month with opening credit, actual receipts and QR for the closing debt', async () => {
  const money = value => `${new Intl.NumberFormat('vi-VN').format(Number(value))} đ`;
  let qrAmount;
  const { buildDebtListHtml } = loadModule('debt-print.ts', {
    dayjs,
    './debt-statement': loadModule('debt-statement.ts'),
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
  const documents = [
    { id: 1, documentCode: 'PP-01', documentDate: '2026-10-19', totalAmount: 51_001 },
    { id: 2, documentCode: 'PP-02', documentDate: '2026-11-11', totalAmount: 52_900 },
  ];
  const lineTotals = [51_501, 62_900];
  const items = documents.map((doc, index) => ({ documentId: doc.id, productName: 'Nhôm', quantityBase: 10,
    pricingBasis: 'KG', unitPrice: lineTotals[index] / 10, lineTotal: lineTotals[index] }));
  const receipts = [
    { code: 'R1', date: '2026-10-21', status: 'CONFIRMED', amount: 1500, payer: 'Khách mẫu', receiver: 'Hải', method: 'TRANSFER', discount: 50_001 },
    { code: 'R2', date: '2026-11-25', status: 'CONFIRMED', amount: 1000, payer: 'Khách mẫu', receiver: 'Thuấn', method: 'CASH', discount: 50_000 },
    { code: 'R3', date: '2026-12-02', status: 'CONFIRMED', amount: 200 },
  ];
  const html = await buildDebtListHtml({
    customer: { name: 'Khách mẫu', shopCode: 'DISTRIBUTION' },
    statement: { opening: 200, closing: 1400, documents, items, receipts },
    from: '2026-10-01', to: '2026-12-14',
    shop: null, bank: { bankBin: '1234', accountNo: '5678', label: 'Tài khoản mẫu' }, withQr: true,
  });
  assert.equal((html.match(/<table class="items">/g) ?? []).length, 2);
  assert.equal((html.match(/Giảm giá trên phiếu/g) ?? []).length, 1);
  assert.match(html, /PP-02<\/td><td>11\/11\/2026<\/td><td colspan="3">Giảm giá trên phiếu<\/td><td>-10\.000 đ/);
  const [october, november, december] = html.match(/<section><h2>Tháng .*?<\/section>/gs);
  assert.match(october, /PP-01.*21\/10\/2026.*Hải.*Tổng tiền hàng trong tháng 10<\/th><td>51\.001 đ.*Nợ chuyển từ tháng 9<\/th><td>\+ 200 đ.*Khách đã trả trong tháng<\/th><td>− 1\.500 đ.*Giảm nợ trong tháng<\/th><td>− 50\.001 đ.*Khách còn dư cuối tháng 10<\/th><td>300 đ/s);
  assert.match(november, /PP-02.*Thuấn.*Tiền dư chuyển từ tháng 10<\/th><td>− 300 đ.*Tổng nợ còn lại trong tháng 11<\/th><td>1\.600 đ/s);
  assert.doesNotMatch(november, /Giảm nợ trong tháng|50\.000 đ/);
  assert.match(december, /Không phát sinh tiền hàng.*02\/12\/2026.*Nợ chuyển từ tháng 11<\/th><td>\+ 1\.600 đ.*Tổng nợ còn lại trong tháng 12<\/th><td>1\.400 đ/s);
  assert.match(html.slice(html.indexOf(december) + december.length), /Thông tin chuyển khoản/);
  assert.equal(qrAmount, 1400);
});
