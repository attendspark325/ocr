/** Reads real images with the local engine. Needs the models: npm run ocr:setup */
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { after, before, test } from 'node:test';
import { LocalEngine } from '../../server/ocr/localEngine.ts';

const fixtures = new URL('./fixtures/', import.meta.url);
const read = (name: string) => fs.readFileSync(new URL(name, fixtures));
const truth = JSON.parse(read('truth.json').toString()) as Record<string, string>;
const MAX_ERROR = 0.04;

/** Character error rate: edits needed to correct the text, per character. Spacing is not counted. */
function errorRate(expected: string, actual: string): number {
  const clean = (s: string) => [...s.normalize('NFC').replace(/\s+/g, '')];
  const [a, b] = [clean(expected), clean(actual)];
  let row = Array.from({ length: b.length + 1 }, (_, i) => i);
  a.forEach((char, i) => {
    const next = [i + 1];
    b.forEach((other, j) => next.push(Math.min(next[j] + 1, row[j + 1] + 1, row[j] + (char === other ? 0 : 1))));
    row = next;
  });
  return row[b.length] / a.length;
}

const engine = new LocalEngine();
before(() => engine.warm());
after(() => engine.stop());

const image = (name: string) => ({ buffer: read(name), mimeType: 'image/jpeg', pageNumber: 1, isPdf: false });

for (const language of Object.keys(truth)) {
  test(`${language}: photo as a document and as a live frame`, async (t) => {
    const [output] = await engine.readDocument(image(`${language}_photo.jpg`));
    const start = performance.now();
    const live = await engine.readLive(read(`${language}_photo.jpg`), []);
    const ms = Math.round(performance.now() - start);
    const document = errorRate(truth[language], output.page.rawText);
    const frame = errorRate(truth[language], live.lines.map((l) => l.text).join(' '));
    t.diagnostic(`errors: document ${(document * 100).toFixed(1)}%, live ${(frame * 100).toFixed(1)}% in ${ms} ms`);
    assert.ok(document <= MAX_ERROR && frame <= MAX_ERROR);
  });
}

for (const [name, language] of [['en_r8', 'en'], ['te_r15', 'te'], ['te_r90', 'te'], ['te_r180', 'te']]) {
  test(`${name}: turned page`, async (t) => {
    const [output] = await engine.readDocument(image(`${name}.jpg`));
    const errors = errorRate(truth[language], output.page.rawText);
    t.diagnostic(`errors: ${(errors * 100).toFixed(1)}%`);
    assert.ok(errors <= MAX_ERROR);
    for (const { bbox } of output.page.regions) {
      assert.ok(bbox.x >= 0 && bbox.y >= 0 && bbox.x + bbox.width <= 100.01 && bbox.y + bbox.height <= 100.01);
    }
  });
}

test('tables keep their rows and columns, in images and PDFs', async () => {
  for (const [name, isPdf] of [['table.png', false], ['invoice.pdf', true]] as const) {
    const [output] = await engine.readDocument({ ...image(name), isPdf });
    const [table] = output.page.tables;
    assert.deepEqual(table.headers, ['Item', 'Qty', 'Rate', 'Amount']);
    assert.deepEqual(table.rows.map((r) => r.slice(1)), [['12', '45.50', '546.00'], ['30', '9.75', '292.50'], ['4', '120.00', '480.00']]);
  }
});
