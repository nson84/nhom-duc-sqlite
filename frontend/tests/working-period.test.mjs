import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import ts from 'typescript';
import dayjs from 'dayjs';

function loadWorkingPeriod() {
  const source = readFileSync(new URL('../src/features/dashboard/working-period.ts', import.meta.url), 'utf8');
  const js = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  }).outputText;
  const exports = {};
  vm.runInNewContext(js, {
    exports,
    require(name) {
      if (name === 'dayjs') return { __esModule: true, default: dayjs };
      if (name === 'react') return { useEffect() {}, useState() { return [undefined, () => {}]; } };
      if (name === '../shop/shop-store') return { useShop() { return 'DISTRIBUTION'; } };
      if (name === './dashboard-api') return { listYearPeriods: async () => [] };
      throw new Error(`Unexpected require: ${name}`);
    },
  });
  return exports;
}

test('visiblePeriod clips July 2026 into first half for Kỳ 1 (plannedEnd 15/07) and second half for Kỳ 2 (16/07)', () => {
  const { visiblePeriod } = loadWorkingPeriod();
  const ky1 = {
    year: 2025,
    periodName: 'Kỳ 1',
    periodFrom: '2026-01-01',
    periodTo: '2026-11-29',
    closed: false,
    started: true,
    endSaved: true,
    plannedEnd: '2026-07-15',
  };
  const ky2 = {
    year: 2026,
    periodName: 'Kỳ 2',
    periodFrom: '2026-07-16',
    periodTo: '2026-09-15',
    closed: false,
    started: true,
    endSaved: true,
    plannedEnd: '2026-09-15',
  };

  const julyKy1 = visiblePeriod(ky1, '2026-07');
  assert.equal(julyKy1.periodFrom, '2026-07-01');
  assert.equal(julyKy1.periodTo, '2026-07-15');

  const julyKy2 = visiblePeriod(ky2, '2026-07');
  assert.equal(julyKy2.periodFrom, '2026-07-16');
  assert.equal(julyKy2.periodTo, '2026-07-31');
});

test('formatMonthSliceLabel shows date range only when month is split by period boundary', () => {
  const { formatMonthSliceLabel } = loadWorkingPeriod();
  const ky1 = {
    year: 2025,
    periodName: 'Kỳ 1',
    periodFrom: '2026-01-01',
    periodTo: '2026-07-15',
    closed: true,
    started: true,
    endSaved: true,
    plannedEnd: '2026-07-15',
  };
  const ky2 = {
    year: 2026,
    periodName: 'Kỳ 2',
    periodFrom: '2026-07-16',
    periodTo: '2026-09-15',
    closed: false,
    started: true,
    endSaved: true,
    plannedEnd: '2026-09-15',
  };

  assert.equal(formatMonthSliceLabel(ky1, '2026-07'), '07/2026 (01/07 – 15/07)');
  assert.equal(formatMonthSliceLabel(ky2, '2026-07'), '07/2026 (16/07 – 31/07)');
  assert.equal(formatMonthSliceLabel(ky2, '2026-08'), '08/2026');
});

test('workingMonthForPeriod hides a remembered month until the period starts', () => {
  const { workingMonthForPeriod } = loadWorkingPeriod();
  assert.equal(workingMonthForPeriod(null, '2026-03'), undefined);
  assert.equal(workingMonthForPeriod({ started: false }, '2026-03'), undefined);
  assert.equal(workingMonthForPeriod({ started: true }, '2026-03'), '2026-03');
});
