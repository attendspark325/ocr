/** Runs the real server against a fake Gemini that is down. Needs the models: npm run ocr:setup */
import assert from 'node:assert/strict';
import { execFileSync, spawn, type ChildProcess } from 'node:child_process';
import fs from 'node:fs';
import http from 'node:http';
import type { AddressInfo } from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { after, before, test } from 'node:test';
import { fileURLToPath } from 'node:url';

const root = fileURLToPath(new URL('../../', import.meta.url));
const fixture = (name: string) => new Blob([new Uint8Array(fs.readFileSync(path.join(root, 'test/ocr/fixtures', name)))]);
const PORT = 3917;
const base = `http://127.0.0.1:${PORT}/api/v1`;

let server: ChildProcess;
let gemini: http.Server;
let geminiCalls = 0;
let dir: string;
const tokens = { admin: '', guest: '' };

const call = (route: string, init: RequestInit = {}, token = tokens.admin) =>
  fetch(base + route, { ...init, headers: { authorization: `Bearer ${token}`, ...init.headers } });
const json = (body: unknown, method = 'POST'): RequestInit => ({ method, body: JSON.stringify(body), headers: { 'content-type': 'application/json' } });
const upload = (field: string, file: string, fields: Record<string, string> = {}) => {
  const form = new FormData();
  form.set(field, fixture(file), file);
  for (const [k, v] of Object.entries(fields)) form.set(k, v);
  return { method: 'POST', body: form };
};

async function startServer() {
  const tsx = import.meta.resolve('tsx');
  server = spawn(process.execPath, ['--import', tsx, path.join(root, 'server.ts')], {
    cwd: dir,
    stdio: ['ignore', 'ignore', 'inherit'],
    env: {
      ...process.env,
      PORT: String(PORT),
      NODE_ENV: 'production',
      OCR_PRELOAD: 'false',
      ENABLE_GUEST_ACCESS: 'true',
      OCR_MODEL_DIR: process.env.OCR_MODEL_DIR ?? path.join(root, '.data/models'),
      GEMINI_API_KEY: 'test-key',
      GOOGLE_GEMINI_BASE_URL: `http://127.0.0.1:${(gemini.address() as AddressInfo).port}`,
    },
  });
  for (let i = 0; i < 100; i++) {
    if (await fetch(`${base}/health`).then((r) => r.ok, () => false)) return;
    await new Promise((r) => setTimeout(r, 200));
  }
  throw new Error('server did not start');
}

before(async () => {
  dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ocr-server-'));
  gemini = http.createServer((_req, res) => {
    geminiCalls += 1;
    res.writeHead(503, { 'content-type': 'application/json' }).end('{"error":{"code":503,"message":"overloaded"}}');
  });
  await new Promise<void>((r) => gemini.listen(0, '127.0.0.1', r));
  await startServer();
  const register = await fetch(`${base}/auth/register`, json({ name: 'Admin', email: 'admin@example.org', password: 'long-password' }));
  tokens.admin = (await register.json()).token;
  tokens.guest = (await (await fetch(`${base}/auth/guest`, { method: 'POST' })).json()).token;
});

after(() => {
  server.kill();
  gemini.close();
  fs.rmSync(dir, { recursive: true, force: true });
});

test('auto mode falls back to the local engine when Gemini is down', async () => {
  const res = await call('/ocr/extract', upload('file', 'en_photo.jpg'));
  const { document } = await res.json();
  assert.equal(document.status, 'COMPLETED');
  assert.ok(geminiCalls >= 2, 'the cloud was retried first');
  assert.equal(document.pages[0].engine, 'local');
  assert.match(document.pages[0].rawText, /Station 14/);
  assert.match(document.summary, /cloud engine was unavailable/);
});

test('page text streams before the document is finished', async () => {
  const start = await call('/ocr/extract', upload('file', 'invoice.pdf', { async: 'true' }));
  const { jobId } = await start.json();
  const events = (await (await call(`/jobs/${jobId}/stream`)).text())
    .split('\n')
    .filter((l) => l.startsWith('data: '))
    .map((l) => JSON.parse(l.slice(6)));
  const pageAt = events.findIndex((e) => e.page);
  assert.match(events[pageAt].page.text, /Tax Invoice/);
  assert.ok(pageAt < events.findIndex((e) => e.stage === 'COMPLETED'));
});

test('only admins change the engine, and local mode never calls Gemini', async () => {
  assert.equal((await call('/ocr/engine', json({ mode: 'local' }, 'PATCH'), tokens.guest)).status, 403);
  assert.equal((await call('/ocr/engine', json({ mode: 'fast' }, 'PATCH'))).status, 400);
  const status = await (await call('/ocr/engine', json({ mode: 'local' }, 'PATCH'))).json();
  assert.equal(status.activeEngine, 'local');
  const seen = geminiCalls;
  const { document } = await (await call('/ocr/extract', upload('file', 'te_photo.jpg'))).json();
  assert.equal(document.primaryLanguage, 'Telugu');
  assert.equal(geminiCalls, seen);
});

test('live frames work for guests, cost no pages and can be turned off', async () => {
  const frame = await (await call('/ocr/live', upload('frame', 'hi_photo.jpg', { languageHints: 'Hindi' }), tokens.guest)).json();
  assert.match(frame.text, /राजधानी/);
  const me = await (await call('/auth/me', {}, tokens.guest)).json();
  assert.equal(me.guest.pagesUsed, 0);
  assert.equal((await fetch(`${base}/ocr/live`, upload('frame', 'hi_photo.jpg'))).status, 401);
  await call('/ocr/engine', json({ liveEnabled: false }, 'PATCH'));
  assert.equal((await call('/ocr/live', upload('frame', 'hi_photo.jpg'))).status, 403);
  await call('/ocr/engine', json({ liveEnabled: true }, 'PATCH'));
});

test('damaged and unsupported files give a clear message', async () => {
  const bad = new FormData();
  bad.set('file', new Blob(['%PDF-1.4 broken']), 'broken.pdf');
  const res = await call('/ocr/extract', { method: 'POST', body: bad });
  assert.equal(res.status, 400);
  assert.match((await res.json()).error, /could not be opened/);
  const garbage = new FormData();
  garbage.set('file', new Blob(['nonsense'], { type: 'image/png' }), 'x.png');
  const { document } = await (await call('/ocr/extract', { method: 'POST', body: garbage })).json();
  assert.equal(document.status, 'FAILED');
  assert.match(document.error, /not supported/);
});

test('the engine restarts by itself after its process is killed', async () => {
  const children = execFileSync('ps', ['-o', 'pid=,args=', '--ppid', String(server.pid)]).toString().split('\n');
  const workers = children.filter((l) => l.includes('worker.ts')).map((l) => Number.parseInt(l, 10));
  assert.equal(workers.length, 2);
  workers.forEach((pid) => process.kill(pid, 'SIGKILL'));
  await new Promise((r) => setTimeout(r, 300));
  const frame = await (await call('/ocr/live', upload('frame', 'en_photo.jpg'))).json();
  assert.match(frame.text, /Station 14/);
  const status = await (await call('/ocr/engine')).json();
  assert.equal(status.local.live.restarts, 1);
});

test('a job cut off by a server restart is marked failed, not left running', async () => {
  const { jobId } = await (await call('/ocr/extract', upload('file', 'en_photo.jpg', { async: 'true' }))).json();
  server.kill('SIGKILL');
  await new Promise((r) => server.once('exit', r));
  await startServer();
  const { job } = await (await call(`/jobs/${jobId}`)).json();
  assert.equal(job.status, 'FAILED');
  assert.match(job.error, /restarted/);
});
