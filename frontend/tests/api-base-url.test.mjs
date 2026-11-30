import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import ts from 'typescript';

function loadBaseUrl(desktop, webBaseUrl) {
  const source = readFileSync(new URL('../src/services/api-base-url.ts', import.meta.url), 'utf8')
    .replaceAll('import.meta.env.VITE_API_BASE_URL', JSON.stringify(webBaseUrl) ?? 'undefined');
  const js = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS } }).outputText;
  const exports = {};
  vm.runInNewContext(js, { exports, require: () => ({ isTauri: () => desktop }) });
  return exports.apiBaseUrl;
}

test('desktop uses its dedicated port and the web uses its own configuration', () => {
  assert.equal(loadBaseUrl(true, 'https://example.com'), 'http://127.0.0.1:18080');
  assert.equal(loadBaseUrl(false), 'http://127.0.0.1:8080');
  assert.equal(loadBaseUrl(false, 'https://example.com'), 'https://example.com');
});
