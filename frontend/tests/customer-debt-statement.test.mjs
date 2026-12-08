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

  const less = buildDebtStatement({
    ...matching, closing: 6_000_000,
    receipts: [matching.receipts[0], matching.receipts[1], { ...round, amount: 69_800_000 }],
  });
  assert.equal(less.settled.length, 0);
  assert.equal(less.documents.length, 2);
});
