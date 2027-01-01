// Offline download-page checks. No real release or proxy requests.
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { setImmediate } from 'node:timers/promises';
import { runInNewContext } from 'node:vm';

const html = readFileSync(new URL('../site/index.html', import.meta.url), 'utf8');
const script = readFileSync(new URL('../site/assets/site.js', import.meta.url), 'utf8');

async function render(response, hostname = 'example.org') {
  const elements = {};
  for (const id of ['dlVersion', 'heroVer', 'dlMain', 'dlSha', 'dlHint']) {
    assert.ok(html.includes('id="' + id + '"'), id);
    elements[id] = {};
  }
  const requests = [];
  runInNewContext(script, {
    location: { protocol: 'https:', hostname },
    window: { addEventListener() {} },
    document: {
      body: { appendChild() {} },
      createElement: () => ({ setAttribute() {}, addEventListener() {} }),
      getElementById: id => elements[id],
      querySelector: () => null,
      querySelectorAll: () => [],
    },
    async fetch(url, options) {
      requests.push([url, options.cache]);
      return response;
    },
  });
  await setImmediate();
  assert.deepEqual(requests, [['api/update.json', 'no-store']]);
  return elements;
}

test('use live release data with the project-relative update URL', async () => {
  const info = { versionName: '9.8.7', fileName: 'fixture.apk', sha256: 'a'.repeat(64) };
  const page = await render({ ok: true, json: async () => info });
  assert.equal(page.dlVersion.textContent, 'v9.8.7');
  assert.equal(page.heroVer.textContent, 'v9.8.7');
  assert.equal(page.dlMain.href, 'https://github.com/cyq114514/Re-BiliTerminal/releases/latest/download/fixture.apk');
  assert.equal(page.dlSha.textContent, info.sha256);
  assert.equal(page.dlHint.textContent, '');
});

test('proxy failure keeps the download link and warns only on hosted pages', async () => {
  const failure = { ok: false, status: 503 };
  const hosted = await render(failure);
  assert.match(hosted.dlMain.href, /\/releases\/latest\/download\/.+\.apk$/);
  assert.match(hosted.dlHint.textContent, /快照/);
  const local = await render(failure, 'localhost');
  assert.equal(local.dlMain.href, hosted.dlMain.href);
  assert.equal(local.dlHint.textContent, '');
});
