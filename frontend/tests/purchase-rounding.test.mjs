import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import ts from 'typescript';

const source = readFileSync(new URL('../src/utils/money.ts', import.meta.url), 'utf8');
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
});
const exports = {};
vm.runInNewContext(outputText, { exports });
const { halfThousandRoundingDiscount, allocateRoundingDiscount } = exports;

test('deducts exactly 500 once from a batch whose total ends in 500', () => {
  const totals = [518_880_000, 660_796_500];
  const sum = totals.reduce((total, amount) => total + amount, 0);
  const discount = halfThousandRoundingDiscount(sum);
  assert.equal(sum - discount, 1_179_676_000);
  assert.deepEqual(Array.from(allocateRoundingDiscount(totals, discount)), [0, 500]);
});

test('never allocates more than the payable amount of the last voucher', () => {
  assert.deepEqual(Array.from(allocateRoundingDiscount([1_300, 200, 0], 500)), [300, 200, 0]);
  assert.deepEqual(Array.from(allocateRoundingDiscount([1_500, 1_500], halfThousandRoundingDiscount(3_000))), [0, 0]);
});
