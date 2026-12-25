/** Downloads and verifies every local OCR model, then loads the engine once to prove it works. */
import { LocalEngine } from '../server/ocr/localEngine.ts';
import { MODEL_DIR } from '../server/ocr/models.ts';

const engine = new LocalEngine();
if (process.argv.includes('--max')) engine.setQuality('max');
const { models } = engine.status();
const mb = (n: number) => `${Math.round(n / 1_000_000)} MB`;
console.log(`Model folder: ${MODEL_DIR}`);
console.log(models.missingBytes ? `Downloading ${mb(models.missingBytes)} of ${mb(models.totalBytes)}...` : 'All models are already downloaded.');
const start = Date.now();
try {
  await engine.warm();
  console.log(`Local OCR engine ready in ${((Date.now() - start) / 1000).toFixed(1)} s.`);
} catch (err) {
  console.error(err instanceof Error ? err.message : err);
  process.exitCode = 1;
} finally {
  engine.stop();
}
