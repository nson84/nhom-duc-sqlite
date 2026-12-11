import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import ts from 'typescript';

function loadTotals() {
  const source = readFileSync(new URL('../src/features/finance/monthly-margin-totals.ts', import.meta.url), 'utf8');
  const { outputText } = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022 },
  });
  const exports = {};
  vm.runInNewContext(outputText, { exports });
  return exports.sumMonthlyMargins;
}

const january = { month: '2026-01', grossProfit: 100, operatingCost: 20, payrollCost: 10, profitAfterExpenses: 70 };
const february = { month: '2026-02', grossProfit: -10, operatingCost: 5, payrollCost: 15, profitAfterExpenses: -30 };

test('monthly margin totals include all months and retain losses', () => {
  const sumMonthlyMargins = loadTotals();
  assert.deepEqual({ ...sumMonthlyMargins([january, february]) }, {
    grossProfit: 90, operatingCost: 25, payrollCost: 25, profitAfterExpenses: 40,
  });
});

test('missing material cost leaves profit totals unknown but expenses still add up', () => {
  const sumMonthlyMargins = loadTotals();
  const missing = { ...february, grossProfit: null, profitAfterExpenses: null };
  assert.deepEqual({ ...sumMonthlyMargins([january, missing, february]) }, {
    grossProfit: null, operatingCost: 30, payrollCost: 40, profitAfterExpenses: null,
  });
});

test('totals match the displayed whole-dong amounts', () => {
  const sumMonthlyMargins = loadTotals();
  const januaryFractional = { ...january, grossProfit: 100.5, profitAfterExpenses: 70.5 };
  const februaryFractional = { ...february, grossProfit: -9.5, profitAfterExpenses: -29.5 };
  assert.deepEqual({ ...sumMonthlyMargins([januaryFractional, februaryFractional]) }, {
    grossProfit: 92, operatingCost: 25, payrollCost: 25, profitAfterExpenses: 42,
  });
});
