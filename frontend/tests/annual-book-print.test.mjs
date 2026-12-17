import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import vm from 'node:vm';
import ts from 'typescript';

function loadModule(path) {
  const source = readFileSync(path, 'utf8');
  const js = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 } }).outputText;
  const exports = {};
  vm.runInNewContext(js, { exports, require: name => loadModule(resolve(dirname(path), `${name}.ts`)) });
  return exports;
}
const { buildAnnualBookHtml } = loadModule(fileURLToPath(new URL('../src/features/annual-book/annual-book-print.ts', import.meta.url)));

function fixture(shopCode) {
  const sales = Array.from({ length: 40 }, (_, i) => ({
    id: i + 1, customerId: i < 20 ? 1 : 2, customerName: i < 20 ? 'Nguyễn Hải <script>' : 'Trần Thuấn',
    code: `TEST-${String(i + 1).padStart(3, '0')}`, date: `2025-02-${String(18 + i % 3).padStart(2, '0')}T10:00:00`,
    seller: 'Hải', receiver: 'Thuấn', total: 100000, paidAsOf: i % 2 ? 50000 : 100000,
    paidNow: i % 2 ? 50000 : 100000, openingPaid: 0, notes: 'Đối chiếu từng hóa đơn, không cộng tiền chuyển nội bộ vào công nợ.',
  }));
  return {
    year: 2025, periodName: 'Kỳ 2025', periodFrom: '2025-02-18', periodTo: '2025-02-28', shopCode,
    shopName: shopCode === 'DISTRIBUTION' ? 'Phân phối nhôm khối' : 'Xưởng sản xuất',
    customers: [1, 2].map(id => ({ id, name: id === 1 ? 'Nguyễn Hải <script>' : 'Trần Thuấn', phone: '0900000000', note: null, openingDebt: 0, sales: 2000000, receipts: 1500000, closingDebt: 500000 })),
    sales,
    saleItems: sales.flatMap(s => {
      const count = s.id === 1 ? 65 : 2;
      return Array.from({ length: count }, (_, i) => {
        const amount = i === count - 1 ? 100000 - Math.floor(100000 / count) * (count - 1) : Math.floor(100000 / count);
        return { documentId: s.id, product: `Nhôm đúc cửa cổng – chi tiết ${i + 1}`, category: 'Loại 1', quantity: 1, unit: 'kg', quantityKg: 1, unitPrice: amount, amount };
      });
    }),
    payments: sales.map(s => ({ documentId: s.id, date: '2025-02-21T09:00:00', amount: s.paidNow, method: 'CASH', collector: 'Hải', note: 'Khách trả sau ngày giao hàng' })),
    purchases: [{ id: 100, supplier: 'Phân phối', code: 'NOI-BO-001', date: '2025-02-18', total: 1000000, paidAsOf: 0, notes: '', internal: true }],
    purchaseItems: [{ documentId: 100, product: 'Nhôm 1', category: 'Loại 1', quantity: 100, unit: 'kg', quantityKg: 100, unitPrice: 10000, amount: 1000000 }],
    transfersOut: [{ id: 101, code: 'CHUYEN-NOI-BO-001', date: '2025-02-20', total: 1000000 }],
    transferItems: [{ documentId: 101, product: 'Nhôm 1', category: 'Loại 1', quantity: 100, unit: 'kg', quantityKg: 100, unitPrice: 10000, amount: 1000000 }],
    receipts: [], expenses: [], stock: [{ product: 'Nhôm 1', category: 'Loại 1', quantityKg: 600, value: 6000000 }],
    wages: [{ year: 2025, month: 2, employeeId: 1, employee: 'Thợ Nguyễn Văn Nam', days: 22, basePay: 7700000, overtimePay: 200000, bonusPay: 100000, allowances: 50000, deductions: 0, advanceAmount: 1000000, totalPay: 7050000 }],
    wageEvents: [{ year: 2025, month: 2, employeeId: 1, employee: 'Thợ Nguyễn Văn Nam', date: '2025-02-20', kind: 'Ứng lương', amount: 1000000, note: 'Đã nhận tiền mặt', received: true }],
    inventoryValue: 6000000, profit: null, closed: false,
  };
}

for (const shopCode of ['DISTRIBUTION', 'MANUFACTURING']) {
  test(`${shopCode}: customer summaries replace linked invoices and keep totals and safe names`, () => {
    const html = buildAnnualBookHtml([fixture(shopCode)]);
    assert.doesNotMatch(html, /TEST-\d{3}/);
    assert.equal((html.match(/class="annual-customer-summary"/g) ?? []).length, 2);
    assert.match(html, /Khoản trả theo ngày/);
    assert.ok(html.includes('Nguyễn Hải &lt;script&gt;'));
    assert.ok(!html.includes('<script>'));
    assert.ok(html.includes('4.000.000'));
    assert.ok(html.includes('3.000.000'));
    assert.ok(html.includes('1.000.000'));
    assert.equal(html.includes('Thợ Nguyễn Văn Nam'), shopCode === 'MANUFACTURING');
    if (shopCode === 'DISTRIBUTION') {
      const debtTable = /<table class="customer-debt-summary">([\s\S]*?)<\/table>/.exec(html)?.[1];
      assert.ok(debtTable);
      assert.equal((debtTable.match(/<tr>/g) ?? []).length, 3);
      assert.match(debtTable, /<td>Nguyễn Hải &lt;script&gt;<\/td><td>1\.000\.000 đ<\/td><td>500\.000 đ<\/td><td>500\.000 đ<\/td>/);
      assert.match(html, /21\/02\/2025 · 1\.500\.000 đ/);
      assert.match(html, /CHUYEN-NOI-BO-001 · 20\/0?2\/2025 · Nội bộ/);
      assert.ok(!html.includes('Phiếu chưa gắn khách còn nợ đến lúc in <b>1.000.000'));
    }
    if (process.env.AUDIT_PDF_DIRECTORY) {
      mkdirSync(process.env.AUDIT_PDF_DIRECTORY, { recursive: true });
      writeFileSync(resolve(process.env.AUDIT_PDF_DIRECTORY, `${shopCode}.html`), html);
    }
  });
}

test('workshop leaves the internal receipt chapter and its contents out of the annual book', () => {
  const book = fixture('MANUFACTURING');
  book.purchases[0].date = '2025-02-10';
  const html = buildAnnualBookHtml([book]);
  assert.doesNotMatch(html, /Nhập nhôm nội bộ từ Phân phối|NOI-BO-001|Tổng nhôm nhập nội bộ trong kỳ/);
});

test('both shops group receipts by supplier and keep prior receipts out of period totals', () => {
  const book = fixture('MANUFACTURING');
  book.purchases.push(
    { id: 101, supplier: 'Tên cũ', supplierId: 7, supplierName: 'Nhôm & Nhà', code: 'PN-02', date: '2025-02-27', total: 999500, paidAsOf: 200000 },
    { id: 102, supplier: 'Nhôm & Nhà', code: 'PN-01', date: '2025-02-19', total: 200000, paidAsOf: 50000 },
    { id: 103, supplier: 'Tên cũ', supplierId: 7, supplierName: 'Nhôm & Nhà', code: 'PN-CU', date: '2025-01-10', total: 400000, paidAsOf: 250000 },
    { id: 104, supplier: 'NCC khác', supplierId: 8, supplierName: 'NCC khác', code: 'PN-KHAC', date: '2025-02-22', total: 50000, paidAsOf: 50000 },
  );
  book.purchaseItems.push(...[
    [101, 6.125, 600000], [101, 4.000125, 400000], [102, 2, 200000], [103, 4, 400000], [104, 1, 50000],
  ].map(([documentId, quantityKg, amount]) => ({ documentId, quantityKg, product: 'Nhôm <thử>', amount })));
  for (const shopCode of ['MANUFACTURING', 'DISTRIBUTION']) {
    const html = buildAnnualBookHtml([{ ...book, shopCode }]);
    assert.equal((html.match(/class="supplier-purchase-table"/g) ?? []).length, 2);
    const group = /<h3 class="supplier-heading">Nhôm &amp; Nhà<\/h3>\s*<table[\s\S]*?<\/table>/.exec(html)?.[0];
    assert.ok(group);
    assert.ok(group.indexOf('PN-01') < group.indexOf('PN-02'));
    assert.match(group, /Phiếu trước kỳ có liên quan[\s\S]*PN-CU/);
    assert.match(group, /Nhôm &lt;thử&gt;/);
    assert.match(group, /Điều chỉnh tiền phiếu.*-500 đ/);
    assert.match(group, /12,125125 kg/);
    assert.match(group, /Tiền hàng trong kỳ<\/span><strong>1\.199\.500 đ/);
    assert.match(group, shopCode === 'MANUFACTURING'
      ? /Đã trả \/ giảm \/ bù trừ<\/span><strong>500\.000 đ/
      : /Đã trả \/ giảm<\/span><strong>500\.000 đ/);
    assert.match(group, /Còn nợ nhà cung cấp<\/span><strong>1\.099\.500 đ/);
    assert.doesNotMatch(group, /PN-KHAC|NOI-BO/);
  }
});

test('distribution totals linked payments by receipt date and keeps unlinked sales printable', () => {
  const book = fixture('DISTRIBUTION');
  book.customers = [{ ...book.customers[0], sales: 100000, closingDebt: 170000 }];
  book.sales = [
    { ...book.sales[0], paidAsOf: 0, paidNow: 20000 },
    { ...book.sales[1], date: '2025-01-05', paidAsOf: 30000, paidNow: 60000 },
    { ...book.sales[2], customerId: null },
  ];
  book.saleItems = book.saleItems.filter(item => item.documentId === 1 || item.documentId === 2);
  const payment = book.payments[0];
  book.payments = [
    { ...payment, documentId: 2, date: '2025-01-30', amount: 30000 },
    { ...payment, documentId: 2, date: '2025-03-02', amount: 30000 },
    { ...payment, documentId: 1, date: '2025-03-02', amount: 20000 },
    { ...payment, documentId: 3 },
  ];
  const html = buildAnnualBookHtml([book]);
  const summary = /<section class="annual-customer-summary"[\s\S]*?<\/section>/.exec(html)?.[0];
  assert.ok(summary);
  assert.match(summary, /0,065 tấn/);
  assert.match(summary, /100\.000 đ<\/td><td>50\.000 đ<\/td>/);
  assert.match(summary, /02\/03\/2025 · 50\.000 đ/);
  assert.match(summary, /120\.000 đ<\/td>/);
  assert.match(summary, /Số dư tại ngày chốt .*170\.000 đ/);
  assert.doesNotMatch(summary, /30\/01\/2025|TEST-\d{3}/);
  assert.match(html, /Phiếu bán chưa gắn khách<\/h2>[\s\S]*TEST-003/);
  assert.match(html, /class="invoice-payment-table".*?<td>21\/02\/2025<\/td><td>100\.000 đ<\/td><td><span class="payment-method">Tiền mặt<\/span>/);
});

test('annual book prints the recorded receipt receiver and falls back to the legacy note', () => {
  const book = fixture('MANUFACTURING');
  const receipt = { date: '2025-02-21', category: 'SALE_RECEIPT', amount: 30000000, spentBy: null };
  book.receipts = [
    { ...receipt, code: 'PT-1', receiptReceiver: 'Hải', description: 'Chuyển khoản' },
    { ...receipt, code: 'PT-2', description: 'Tiền mặt. Người thu: Thuấn' },
  ];
  const html = buildAnnualBookHtml([book]);
  assert.match(html, /<td>PT-1<\/td><td>Hải<\/td><td>Chuyển khoản<\/td>/);
  assert.match(html, /<td>PT-2<\/td><td>Thuấn<\/td><td>Tiền mặt<\/td>/);
});

test('annual book customer summaries omit the duplicate weight for a single common aluminum category', () => {
  const book = fixture('MANUFACTURING');
  book.sales = [book.sales[0]];
  book.saleItems = [{ ...book.saleItems[0], category: 'Nhôm chung', quantity: 22, quantityKg: 22 }];
  const html = buildAnnualBookHtml([book]);
  assert.match(html, /<td><strong>0,022 tấn<\/strong><\/td>/);
  assert.doesNotMatch(html, /Nhôm chung: 0,022 tấn/);

  book.saleItems.push({ ...book.saleItems[0], category: 'Loại 1' });
  assert.match(buildAnnualBookHtml([book]), /<strong>0,044 tấn<\/strong><br>Nhôm chung: 0,022 tấn<br>Loại 1: 0,022 tấn/);
});

test('workshop prints customer-ledger receipts and credits without assigning them to invoices', () => {
  const book = fixture('MANUFACTURING');
  book.sales = book.sales.map(sale => ({ ...sale, paidAsOf: 0, paidNow: 0 }));
  book.payments = [];
  book.customers[0] = { ...book.customers[0], receipts: 1_500_000, receivedNow: 2_100_000,
    closingDebt: 500_000, currentDebt: -100_000,
    payments: [{ date: '2025-02-21', amount: 1_500_000 }, { date: '2025-03-02', amount: 600_000 }] };
  book.customers[1] = { ...book.customers[1], receivedNow: 1_800_000, currentDebt: 200_000 };
  const html = buildAnnualBookHtml([book]);
  assert.match(html, /2\.100\.000 đ<\/td><td>Trả trước 100\.000 đ/);
  assert.match(html, /Khách còn nợ đến lúc in <b>200\.000 đ/);
  assert.match(html, /Nợ khách tại ngày chốt <b>1\.000\.000 đ/);
  assert.match(html, /Khoản trả theo ngày/);
  assert.match(html, /21\/02\/2025 · 1\.500\.000 đ/);
  assert.match(html, /02\/03\/2025 · 600\.000 đ/);
  assert.doesNotMatch(html, /TEST-001/);
  assert.doesNotMatch(html, /⚠ Chưa thanh toán/);
});
