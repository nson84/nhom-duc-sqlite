import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import vm from 'node:vm';
import ts from 'typescript';
import { EventEmitter } from 'node:events';
import { fileURLToPath } from 'node:url';
import { loadConfigFromFile } from 'vite';

function loadBaseUrl(desktop, webBaseUrl, dev = false) {
  const source = readFileSync(new URL('../src/services/api-base-url.ts', import.meta.url), 'utf8')
    .replaceAll('import.meta.env', 'viteEnv');
  const js = ts.transpileModule(source, { compilerOptions: { module: ts.ModuleKind.CommonJS } }).outputText;
  const exports = {};
  vm.runInNewContext(js, {
    exports,
    require: () => ({ isTauri: () => desktop }),
    viteEnv: { VITE_API_BASE_URL: webBaseUrl, DEV: dev },
  });
  return exports.apiBaseUrl;
}

test('desktop uses its dedicated port and the web uses its own configuration', () => {
  assert.equal(loadBaseUrl(true, 'https://example.com'), 'http://127.0.0.1:18080');
  assert.equal(loadBaseUrl(false), '');
  assert.equal(loadBaseUrl(false, 'https://example.com'), 'https://example.com');
  assert.equal(loadBaseUrl(false, undefined, true), '');
  assert.equal(loadBaseUrl(false, 'https://example.com', true), 'https://example.com');
});

test('web forwards same-origin requests to desktop and preserves external origins', async () => {
  const previous = process.env.ALUMINUM_WEB_API_TARGET;
  delete process.env.ALUMINUM_WEB_API_TARGET;
  try {
    const configPath = fileURLToPath(new URL('../vite.config.ts', import.meta.url));
    const { config } = await loadConfigFromFile({ command: 'serve', mode: 'development' }, configPath);
    const api = config.server.proxy['/api'];
    assert.equal(api.target, 'http://127.0.0.1:18080');
    assert.equal(api.changeOrigin, true);
    const proxy = new EventEmitter();
    api.configure(proxy);
    const forwarded = (origin) => {
      const headers = { origin };
      const request = { headers: { host: '127.0.0.1:15001', origin } };
      proxy.emit('proxyReq', { setHeader: (key, value) => { headers[key.toLowerCase()] = value; } }, request);
      return headers.origin;
    };
    assert.equal(forwarded('http://127.0.0.1:15001'), api.target);
    assert.equal(forwarded('http://127.0.0.1:9999'), 'http://127.0.0.1:9999');
    assert.equal(forwarded('https://example.invalid'), 'https://example.invalid');
    assert.equal(forwarded(undefined), undefined);
  } finally {
    if (previous !== undefined) process.env.ALUMINUM_WEB_API_TARGET = previous;
  }
});
