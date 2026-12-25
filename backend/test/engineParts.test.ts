import assert from 'node:assert/strict';
import { test } from 'node:test';
import { classifyFailure, CloudGuard, CloudUnavailableError } from '../server/ocr/cloudGuard.ts';
import { measureTilt, rotationOf } from '../server/ocr/geometry.ts';
import { imageSize } from '../server/ocr/imageInfo.ts';
import { BusyError, Limiter } from '../server/ocr/limiter.ts';
import { chooseReading, readersForHints, summarizeLanguages, toReadingOrder } from '../server/ocr/scripts.ts';

const failWith = (status: number) => async () => {
  throw Object.assign(new Error(`HTTP ${status}`), { status });
};

test('cloud guard retries temporary failures', async () => {
  let calls = 0;
  const guard = new CloudGuard({ baseDelayMs: 1 });
  const result = await guard.call(async () => {
    calls += 1;
    if (calls < 3) throw Object.assign(new Error('overloaded'), { status: 503 });
    return 'ok';
  });
  assert.equal(result, 'ok');
  assert.equal(calls, 3);
});

test('cloud guard pauses after repeated failures and recovers later', async () => {
  let now = 0;
  const guard = new CloudGuard({ retries: 0, failuresToOpen: 2, openMs: 1000, now: () => now });
  await assert.rejects(guard.call(failWith(503)));
  assert.equal(guard.available, true);
  await assert.rejects(guard.call(failWith(503)));
  assert.equal(guard.available, false);
  await assert.rejects(guard.call(async () => 'never runs'), CloudUnavailableError);
  now = 1001;
  assert.equal(await guard.call(async () => 'back'), 'back');
});

test('a bad key pauses the cloud at once, a rejected document does not', async () => {
  const badKey = new CloudGuard();
  await assert.rejects(badKey.call(failWith(403)));
  assert.equal(badKey.available, false);
  const badFile = new CloudGuard();
  await assert.rejects(badFile.call(failWith(400)));
  assert.equal(badFile.available, true);
  assert.equal(classifyFailure(new Error('Request timed out.')), 'temporary');
});

test('limiter runs one at a time and refuses when the line is full', async () => {
  const limiter = new Limiter(1, 1);
  let running = 0;
  let most = 0;
  const task = async () => {
    most = Math.max(most, ++running);
    await new Promise((r) => setTimeout(r, 5));
    running -= 1;
  };
  const accepted = [limiter.run(task), limiter.run(task)];
  await assert.rejects(limiter.run(task), BusyError);
  await Promise.all(accepted);
  await limiter.run(task);
  assert.equal(most, 1);
  assert.deepEqual(limiter.load, { active: 0, waiting: 0 });
});

test('a script recognizer wins only when it really reads its own script', () => {
  const base = { text: 'Cтoлица Poccии', confidence: 0.93 };
  const russian = { text: 'Столица России', confidence: 0.97 };
  assert.equal(chooseReading(base, [{ script: 'cyrillic', reading: russian }]).text, russian.text);
  const english = { text: 'Roll No: 48213', confidence: 0.9 };
  const lookalike = { text: 'Roll No: 48213', confidence: 0.99 };
  assert.equal(chooseReading(english, [{ script: 'telugu', reading: lookalike }]), english);
});

test('Arabic is put in reading order and numbers keep theirs', () => {
  assert.equal(toReadingOrder('2026 ضايرلا'), 'الرياض 2026');
  assert.equal(toReadingOrder('Invoice 2026'), 'Invoice 2026');
});

test('languages come from the text, and are not guessed without evidence', () => {
  assert.equal(summarizeLanguages('భారతదేశం', 1)[0].language, 'Telugu');
  assert.equal(summarizeLanguages('यह विद्यालय में है', 1)[0].language, 'Hindi');
  assert.equal(summarizeLanguages('SB-X', 1)[0].language, 'Latin script');
  assert.deepEqual(summarizeLanguages('12345', 1), []);
  assert.deepEqual(readersForHints(['Hindi', 'te']), ['devanagari', 'telugu']);
});

test('tilt is measured from the strokes of the text', () => {
  const size = 400;
  for (const tilt of [0, 6, -12]) {
    const gray = new Uint8Array(size * size).fill(230);
    const slope = Math.tan((tilt * Math.PI) / 180);
    for (let line = 0; line < 6; line++) {
      for (let x = 60; x < 340; x++) {
        if (x % 9 < 3) continue;
        const top = Math.round(110 + line * 34 + (x - 200) * slope);
        for (let y = top; y < top + 7; y++) gray[y * size + x] = 20;
      }
    }
    const found = measureTilt(gray, size, size, [{ x: 40, y: 20, width: 320, height: 200 }, { x: 40, y: 180, width: 320, height: 200 }]);
    assert.ok(Math.abs(found - tilt) <= 0.75, `expected ${tilt}, found ${found}`);
  }
});

test('boxes on a turned page map back to the original', () => {
  const { width, height, toSource } = rotationOf(200, 100, 90);
  assert.deepEqual([Math.round(width), Math.round(height)], [101, 200]);
  const centre = toSource({ x: width / 2 - 5, y: height / 2 - 5, width: 10, height: 10 });
  assert.ok(Math.abs(centre.x - 95) < 1 && Math.abs(centre.y - 45) < 1);
});

test('image size is read from the header', () => {
  const png = Buffer.alloc(24);
  png.writeUInt32BE(0x89504e47, 0);
  png.writeUInt32BE(640, 16);
  png.writeUInt32BE(480, 20);
  assert.deepEqual(imageSize(png), { width: 640, height: 480 });
  assert.equal(imageSize(Buffer.from('not an image')), null);
});
