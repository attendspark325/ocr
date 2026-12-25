import crypto from 'crypto';
import fs from 'fs';
import path from 'path';
import { Readable, Transform } from 'stream';
import { pipeline } from 'stream/promises';
import { MODEL_FILES, MODEL_REVISION, type ModelFile, type ModelGroup } from './modelManifest.ts';

const REPO = 'PT-Perkasa-Pilar-Utama/ppu-paddle-ocr-models';
const DOWNLOAD_TIMEOUT_MS = 10 * 60 * 1000;
const PARALLEL_DOWNLOADS = 4;

export const MODEL_DIR = path.resolve(process.env.OCR_MODEL_DIR || path.join(process.cwd(), '.data', 'models'));

/** Where a file can be fetched, in order. The checksum makes every source equally trustworthy. */
function sourcesFor(file: ModelFile): string[] {
  const custom = process.env.OCR_MODEL_BASE_URL?.replace(/\/+$/, '');
  if (custom) return [`${custom}/${file.path}`];
  // Text files are plain git blobs; model weights are Git LFS objects on another host.
  const isText = /\.(txt|json)$/.test(file.path);
  const github = isText
    ? `https://raw.githubusercontent.com/${REPO}/${MODEL_REVISION}/${file.path}`
    : `https://media.githubusercontent.com/media/${REPO}/${MODEL_REVISION}/${file.path}`;
  return [github, `https://huggingface.co/snowfluke/ppu-paddle-ocr-models/resolve/main/${file.path}`];
}

export function modelPath(relative: string): string {
  return path.join(MODEL_DIR, relative);
}

export function filesFor(groups: readonly ModelGroup[]): ModelFile[] {
  return MODEL_FILES.filter((f) => groups.includes(f.group));
}

/** Files are checksummed once, when written, so their size is enough to know they are complete. */
function isPresent(file: ModelFile): boolean {
  try {
    return fs.statSync(modelPath(file.path)).size === file.bytes;
  } catch {
    return false;
  }
}

export function missingFiles(groups: readonly ModelGroup[]): ModelFile[] {
  return filesFor(groups).filter((f) => !isPresent(f));
}

async function downloadFile(file: ModelFile, onBytes: (n: number) => void): Promise<void> {
  const target = modelPath(file.path);
  fs.mkdirSync(path.dirname(target), { recursive: true });
  const failures: string[] = [];
  for (const url of sourcesFor(file)) {
    const tmp = `${target}.${crypto.randomBytes(4).toString('hex')}.part`;
    let received = 0;
    try {
      const res = await fetch(url, { signal: AbortSignal.timeout(DOWNLOAD_TIMEOUT_MS) });
      if (!res.ok || !res.body) throw new Error(`HTTP ${res.status}`);
      const hash = crypto.createHash('sha256');
      const meter = new Transform({
        transform(chunk: Buffer, _enc, done) {
          hash.update(chunk);
          received += chunk.length;
          onBytes(chunk.length);
          done(null, chunk);
        },
      });
      await pipeline(Readable.fromWeb(res.body as never), meter, fs.createWriteStream(tmp));
      if (hash.digest('hex') !== file.sha256) throw new Error('checksum mismatch');
      fs.renameSync(tmp, target);
      return;
    } catch (err) {
      onBytes(-received);
      fs.rmSync(tmp, { force: true });
      failures.push(`${new URL(url).host}: ${err instanceof Error ? err.message : String(err)}`);
    }
  }
  throw new Error(`Could not download OCR model ${path.basename(file.path)} (${failures.join('; ')}).`);
}

export interface DownloadProgress {
  receivedBytes: number;
  totalBytes: number;
}

const inFlight = new Map<string, Promise<void>>();

/** Makes sure every file of the given groups is on disk. Concurrent callers share one download per file. */
export async function ensureModels(
  groups: readonly ModelGroup[],
  onProgress: (p: DownloadProgress) => void = () => {},
): Promise<void> {
  const queue = missingFiles(groups);
  const progress = { receivedBytes: 0, totalBytes: queue.reduce((a, f) => a + f.bytes, 0) };
  const worker = async () => {
    for (let file = queue.shift(); file; file = queue.shift()) {
      const current = file;
      let job = inFlight.get(current.path);
      if (!job) {
        job = downloadFile(current, (n) => {
          progress.receivedBytes += n;
          onProgress({ ...progress });
        }).finally(() => inFlight.delete(current.path));
        inFlight.set(current.path, job);
      }
      await job;
    }
  };
  await Promise.all(Array.from({ length: PARALLEL_DOWNLOADS }, worker));
}
