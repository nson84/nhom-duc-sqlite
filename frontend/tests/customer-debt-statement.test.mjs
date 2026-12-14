import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import vm from 'node:vm';
import ts from 'typescript';

const exports = {};
const source = readFileSync(new URL('../src/features/customers/debt-statement.ts', import.meta.url), 'utf8');
vm.runInNewContext(ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
}).outputText, { exports });
const { buildDebtStatement } = exports;

function loadPrintModule(path, dependencies = {}) {
  const compiled = ts.transpileModule(readFileSync(new URL(path, import.meta.url), 'utf8'), {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, jsx: ts.JsxEmit.ReactJSX },
  }).outputText;
  const moduleExports = {};
  vm.runInNewContext(compiled, { exports: moduleExports, require: name => dependencies[name] ?? {} });
  return moduleExports;
}

const print = loadPrintModule('../src/components/print-document.tsx');
const { renderWorkshopDebtStatement } = loadPrintModule('../src/features/customers/workshop-debt-print.ts', {
  '../../components/print-document': print,
  '../stock/document-print': { formatStockItemPrice: item => `${print.printMoney(item.unitPrice)} / kg` },
  './debt-statement': exports,
});

const invoice = { id: 1, documentCode: 'PX-001', documentDate: '2026-03-02', status: 'CONFIRMED', totalAmount: 5_000_000 };
const receipt = { code: 'PT-001', transactionId: 1, date: '2026-02-25', status: 'CONFIRMED', amount: 70_000_000 };
const input = {
  from: '2026-03-02',
  to: '2026-04-01',
  opening: -1_000_000,
  closing: 4_000_000,
  documents: [invoice, { ...invoice, id: 2, documentDate: '2026-03-01', totalAmount: 69_000_000 }],
  receipts: [receipt, { ...receipt, code: 'PT-HUY', transactionId: 2, date: '2026-02-26', status: 'CANCELLED' }],
  charges: [],
  offsets: [],
};

test('prints only the new sales and attributes 1 million in advance to the original receipt', () => {
  const result = buildDebtStatement(input);
  assert.equal(result.documents.length, 1);
  assert.equal(result.documents[0].totalAmount, 5_000_000);
  assert.equal(result.carried[0].date, '2026-02-25');
  assert.equal(result.carried[0].amount, 1_000_000);
  assert.equal(result.closing, 4_000_000);
  assert.equal(result.credits.length, 0);
});

test('reconciles current receipts, discounts, service charges and offsets together', () => {
  const result = buildDebtStatement({
    ...input,
    closing: 3_600_000,
    receipts: [...input.receipts, { ...receipt, code: 'PT-002', date: '2026-03-04', amount: 500_000, discount: 100_000 }],
    charges: [{ code: 'DV-001', date: '2026-03-04', amount: 500_000 }],
    offsets: [{ code: 'BT-001', date: '2026-03-04', amount: 300_000 }],
  });
  assert.equal(result.credits.length, 3);
  assert.equal(result.closing, 3_600_000);
});

test('stops printing a statement that does not reconcile with the ledger', () => {
  assert.throws(() => buildDebtStatement({ ...input, closing: 3_000_000 }), /chưa khớp/);
});

test('moves only a fully reconciled recorded round to settled history', () => {
  const first = { ...invoice, id: 2, documentDate: '2026-03-24', totalAmount: 171_888_000 };
  const second = { ...invoice, id: 3, documentDate: '2026-04-09', totalAmount: 5_000_000 };
  const confirmed = (code, date, amount) => ({ ...receipt, code, date, amount });
  const round = confirmed('PT-3', '2026-04-08', 70_800_000);
  round.discount = 88_000;
  round.settlementFrom = '2026-03-24';
  round.settlementTo = '2026-04-08';
  const matching = {
    ...input,
    from: '2026-03-24', to: '2026-04-10', opening: 0, closing: 5_000_000,
    documents: [first, second],
    receipts: [confirmed('PT-1', '2026-03-24', 56_000_000), confirmed('PT-2', '2026-04-08', 45_000_000), round],
  };
  const result = buildDebtStatement(matching);
  assert.equal(result.documents.length, 1);
  assert.equal(result.documents[0].id, second.id);
  assert.equal(result.credits.length, 0);
  assert.equal(result.sales, 5_000_000);
  assert.equal(result.settled[0].total, 171_888_000);
  assert.equal(result.period.documents.length, 2);
  assert.equal(result.period.sales, 176_888_000);
  assert.equal(result.period.credits.filter(row => row.label === 'Đã thu').length, 3);
  const remainingHtml = renderWorkshopDebtStatement({ customerName: 'Khách A', from: matching.from, to: matching.to,
    statement: result, items: [{ documentId: second.id, productName: 'Cổng', quantityBase: 50,
      pricingBasis: 'KG', unitPrice: 100_000, lineTotal: second.totalAmount }], receipts: matching.receipts, includeSettled: false });
  assert.doesNotMatch(remainingHtml, /Tháng 03\/2026/);
  assert.match(remainingHtml, /Tháng 04\/2026[\s\S]*Tổng nợ còn lại trong tháng 4<\/th><td>5\.000\.000 đ/);
  assert.doesNotMatch(remainingHtml, /Nợ chuyển từ tháng|Khách đã trả trong tháng/);

  const less = buildDebtStatement({
    ...matching, closing: 6_000_000,
    receipts: [matching.receipts[0], matching.receipts[1], { ...round, amount: 69_800_000 }],
  });
  assert.equal(less.settled.length, 0);
  assert.equal(less.documents.length, 2);
});

test('prints one table per sale month, full receipts, service charges and a final reconciled balance', () => {
  const documents = [
    { ...invoice, totalAmount: 1000 },
    { ...invoice, id: 2, documentCode: 'PX-002', documentDate: '2026-03-28', totalAmount: 500 },
    { ...invoice, id: 3, documentCode: 'PX-003', documentDate: '2026-05-02', totalAmount: 51_902 },
  ];
  const receipts = [
    { ...receipt, date: '2026-05-03', amount: 400, discount: 20, payer: 'Khách <A>', receiver: 'Hải', method: 'CASH' },
    { ...receipt, date: '2026-04-03', code: 'PT-002', transactionId: 2, amount: 1700, payer: 'Khách B', receiver: 'Thuấn', method: 'TRANSFER' },
    { ...receipt, date: '2026-05-05', code: 'PT-003', transactionId: 3, amount: 1, discount: 50_001 },
  ];
  const charges = [{ code: 'DV-001', date: '2026-03-05', amount: 50, description: 'Gia công' }];
  const statement = buildDebtStatement({
    ...input, from: '2026-03-01', to: '2026-05-31', opening: 100, closing: 1400,
    documents, receipts, charges, offsets: [{ code: 'BT-001', date: '2026-05-04', amount: 30 }],
  });
  const items = documents.map(doc => ({
    documentId: doc.id, productName: 'Cổng', quantityBase: 10, pricingBasis: 'KG', unitPrice: 100,
    lineTotal: doc.totalAmount + (doc.id === 2 ? 500 : doc.id === 3 ? 10_000 : 0),
  }));
  const printInput = { customerName: 'Khách A', from: '2026-03-01', to: '2026-05-31', items, receipts, includeSettled: true };
  const html = renderWorkshopDebtStatement({ ...printInput, statement });
  assert.equal((html.match(/Tổng tiền hàng tháng/g) ?? []).length, 2);
  assert.equal((html.match(/Giảm giá trên phiếu/g) ?? []).length, 1);
  assert.match(html, /Tháng 03\/2026[\s\S]*PX-001[\s\S]*PX-002[\s\S]*Tổng tiền hàng tháng[\s\S]*1\.500 đ[\s\S]*Phí dịch vụ[\s\S]*Gia công[\s\S]*Tổng tiền hàng trong tháng 3<\/th><td>1\.500 đ[\s\S]*Nợ chuyển từ tháng 2<\/th><td>\+ 100 đ[\s\S]*Phí dịch vụ<\/th><td>\+ 50 đ[\s\S]*Tổng nợ còn lại trong tháng 3<\/th><td>1\.650 đ/);
  assert.match(html, /Tháng 04\/2026[\s\S]*Còn nợ · 1\.650 đ[\s\S]*Không phát sinh tiền hàng[\s\S]*03\/04\/2026[\s\S]*Khách B<\/td>\s*<td>Thuấn[\s\S]*Chuyển khoản[\s\S]*Nợ chuyển từ tháng 3<\/th><td>\+ 1\.650 đ[\s\S]*Khách đã trả trong tháng<\/th><td>− 1\.700 đ[\s\S]*Khách còn dư cuối tháng 4<\/th><td>50 đ/);
  assert.match(html, /Tháng 05\/2026[\s\S]*Số dư đầu tháng <strong>Khách còn dư · 50 đ[\s\S]*Giảm giá trên phiếu<\/td><td>-10\.000 đ[\s\S]*Khách &lt;A&gt;<\/td>\s*<td>Hải[\s\S]*Tiền mặt[\s\S]*Tiền dư chuyển từ tháng 4<\/th><td>− 50 đ[\s\S]*Khách đã trả trong tháng<\/th><td>− 401 đ[\s\S]*Giảm nợ và bù trừ<\/th><td>− 50\.031 đ[\s\S]*Tổng nợ còn lại trong tháng 5<\/th><td>1\.400 đ/);
  assert.match(html, /Giảm nợ<\/td><td>50\.001 đ/);
  assert.doesNotMatch(html, /Giảm nợ<\/td><td>20 đ/);
  assert.match(html, /Đã giảm nợ<\/td><td>-50\.001 đ/);
  assert.match(html, /Còn phải trả<\/td><td>1\.400 đ<\/td><\/tr><\/tbody><\/table>\s*<\/main><\/body>/);
  const withAdvance = buildDebtStatement({
    ...input, from: '2026-03-01', to: '2026-05-31', opening: 0, closing: -220,
    documents: [], receipts: [{ ...receipts[0], amount: 200 }], charges: [], offsets: [],
  });
  const advanceHtml = renderWorkshopDebtStatement({ ...printInput, statement: withAdvance });
  assert.doesNotMatch(advanceHtml, /<h3>Phí dịch vụ/);
  assert.doesNotMatch(advanceHtml, /Giảm nợ và bù trừ|Đã giảm nợ/);
  assert.match(advanceHtml, /Khách còn dư<\/td><td>220 đ/);
});
