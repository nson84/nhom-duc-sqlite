import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import ts from 'typescript';

function loadErrorHandler() {
  const source = readFileSync(new URL('../src/services/error-handler.ts', import.meta.url), 'utf8');
  const js = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  }).outputText;
  const exports = {};
  vm.runInNewContext(js, {
    exports,
    require(name) {
      assert.equal(name, 'axios');
      return {
        __esModule: true,
        default: { isAxiosError: (err) => Boolean(err && err.isAxiosError) },
      };
    },
  });
  return exports;
}

function loadSystemApi(payload) {
  const source = readFileSync(new URL('../src/features/system/system-api.ts', import.meta.url), 'utf8');
  const js = ts.transpileModule(source, {
    compilerOptions: { module: ts.ModuleKind.CommonJS, target: ts.ScriptTarget.ES2022, esModuleInterop: true },
  }).outputText;
  const exports = {};
  vm.runInNewContext(js, {
    exports,
    require(name) {
      if (name === '../../services/api-base-url') return { apiBaseUrl: 'http://127.0.0.1:18080' };
      return { __esModule: true, default: { async get() { return { data: payload }; } } };
    },
    Date: { now: () => 0 },
    DOMException,
    window: { setTimeout: (cb) => { queueMicrotask(cb); return 1; }, clearTimeout() {} },
  });
  return exports;
}

test('toApiError surfaces clear Vietnamese message on HTTP 503 DATABASE_BUSY', () => {
  const { toApiError } = loadErrorHandler();
  const busy = toApiError({ isAxiosError: true, response: { status: 503, data: { code: 'DATABASE_BUSY' } } });
  assert.equal(busy.code, 'DATABASE_BUSY');
  assert.equal(busy.status, 503);
  assert.match(busy.message, /bận/);
});

test('toApiError preserves server Vietnamese message on DATABASE_BUSY and handles network error', () => {
  const { toApiError } = loadErrorHandler();
  const withMsg = toApiError({
    isAxiosError: true,
    response: { status: 503, data: { code: 'DATABASE_BUSY', message: 'CSDL đang bận, thử lại sau' } },
  });
  assert.equal(withMsg.message, 'CSDL đang bận, thử lại sau');

  const offline = toApiError({ isAxiosError: true, response: undefined });
  assert.equal(offline.code, 'NETWORK');
  assert.match(offline.message, /Không kết nối được máy chủ/);
});

test('waitUntilReady records SQLite engine and databaseName on runningBackend', async () => {
  const { waitUntilReady, runningBackend } = loadSystemApi({
    success: true,
    data: {
      status: 'UP',
      database: 'UP',
      application: 'aluminum-manager',
      version: '0.1.0',
      revision: 'abc123',
      schemaVersion: '50',
      databaseEngine: 'sqlite',
      databaseName: 'aluminum_app_sqlite',
    },
  });
  await waitUntilReady(new AbortController().signal);
  assert.equal(runningBackend.databaseEngine, 'sqlite');
  assert.equal(runningBackend.databaseName, 'aluminum_app_sqlite');
});
