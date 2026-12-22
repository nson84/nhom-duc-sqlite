import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import ts from 'typescript';

const source = readFileSync(new URL('../src/utils/vnd-input.ts', import.meta.url), 'utf8');
const { outputText } = ts.transpileModule(source, {
  compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
});
const exports = {};
vm.runInNewContext(outputText, { exports });
const { formatWeightInput, parsePurchaseWeightInput } = exports;

test('weight fields keep partial decimals while typing and group thousands on blur', () => {
  assert.equal(formatWeightInput(4, { userTyping: true, input: '4.' }), '4.');
  assert.equal(formatWeightInput(4.5, { userTyping: true, input: '4.50' }), '4.50');
  for (const [input, expected] of [
    ['4.5', '4.5'], ['4,5', '4.5'], ['4.500', '4.5'], ['4,500', '4,500'],
    ['1234.5', '1,234.5'], ['1,234.5', '1,234.5'], ['0.000001', '0.000001'],
  ]) {
    const kg = parsePurchaseWeightInput(input);
    assert.equal(formatWeightInput(kg, { userTyping: false, input }), expected);
    assert.equal(parsePurchaseWeightInput(expected), kg);
  }
});

test('voucher and batch weight totals use the same decimal point without padding integers', () => {
  assert.equal(formatWeightInput(null), '');
  assert.equal(formatWeightInput(0), '0');
  assert.equal(formatWeightInput(600), '600');
  assert.equal(formatWeightInput(49 + 4.5), '53.5');
  assert.equal(formatWeightInput(1230 + 4.5), '1,234.5');
});
