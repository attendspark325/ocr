import os from 'os';
import type { DocumentPageResult, ExtractedTable, RegionType, TextRegion } from '../../src/types/platform.ts';
import type { OcrInferenceOutput } from '../ocrEngine.ts';
import { assertReadableImage } from './imageInfo.ts';
import { Limiter } from './limiter.ts';
import type { ModelGroup, ScriptReader } from './modelManifest.ts';
import { ensureModels, filesFor, missingFiles, MODEL_DIR, type DownloadProgress } from './models.ts';
import type { LiveResult, LocalQuality, PageBlock, PageRead, PixelBox } from './protocol.ts';
import { readersForHints, SCRIPT_READERS, summarizeLanguages } from './scripts.ts';
import { WorkerProcess } from './workerProcess.ts';

const PAGE_TIMEOUT_MS = 3 * 60 * 1000;
const LIVE_TIMEOUT_MS = 15 * 1000;
const WARM_TIMEOUT_MS = 2 * 60 * 1000;
const LIVE_MAX_WAITING = 4;

const cpus = os.availableParallelism();

function modelGroups(role: 'live' | 'document', quality: LocalQuality): ModelGroup[] {
  const readers = SCRIPT_READERS.map((s): ModelGroup => `script:${s}`);
  // The script recognizers reuse the small live detector.
  return role === 'live' ? ['live', ...readers] : [quality, 'dictionary', 'document', 'live', ...readers];
}

const LABEL_TYPES: Record<string, RegionType> = {
  header: 'header',
  footer: 'footer',
  footnote: 'footnote',
  number: 'page_number',
  figure_title: 'caption',
  seal: 'stamp',
};

function regionType(block: PageBlock): RegionType {
  if (block.kind === 'heading') return block.level === 1 ? 'title' : block.level === 2 ? 'heading' : 'subheading';
  if (block.kind === 'table') return 'table';
  if (block.kind === 'formula') return 'equation';
  if (LABEL_TYPES[block.label]) return LABEL_TYPES[block.label];
  return block.kind === 'figure' ? 'diagram' : 'paragraph';
}

function percentBox(box: PixelBox, width: number, height: number) {
  const pct = (v: number, total: number) => Math.min(100, Math.max(0, Math.round((v / total) * 10000) / 100));
  const x = pct(box.x, width);
  const y = pct(box.y, height);
  return { x, y, width: Math.min(100 - x, pct(box.width, width)), height: Math.min(100 - y, pct(box.height, height)) };
}

function toOutput(page: PageRead, params: { mimeType: string; imageUrl?: string; pageNumber: number }): OcrInferenceOutput {
  const { pageNumber } = params;
  const scored = page.blocks.filter((b) => b.confidence !== null && b.text.trim() !== '');
  const letters = scored.reduce((a, b) => a + b.text.length, 0);
  const confidence = letters ? scored.reduce((a, b) => a + (b.confidence ?? 0) * b.text.length, 0) / letters : 0;
  const languages = summarizeLanguages(page.text, confidence);

  const regions = page.blocks
    .filter((b) => b.text.trim() !== '')
    .map((block, i): TextRegion => {
      const [top] = summarizeLanguages(block.text, 0);
      return {
        id: `reg_${i + 1}`,
        type: regionType(block),
        text: block.text,
        language: top?.language ?? 'Unknown',
        script: top?.script ?? 'Unknown',
        isHandwritten: false,
        confidence: block.confidence ?? 0,
        readingOrder: i + 1,
        bbox: percentBox(block.box, page.width, page.height),
      };
    });

  const tables = page.blocks
    .filter((b) => b.grid && b.grid.length > 0)
    .map((b, i): ExtractedTable => ({
      id: `tbl_${i + 1}`,
      headers: b.grid![0],
      rows: b.grid!.slice(1),
      confidence: b.confidence ?? 0,
      pageNumber,
    }));
  const equations = page.blocks
    .filter((b) => b.latex)
    .map((b, i) => ({ id: `eq_${i + 1}`, rawText: b.text, latex: b.latex!, description: '', pageNumber }));

  const result: DocumentPageResult = {
    pageNumber,
    imageUrl: params.imageUrl,
    mimeType: params.mimeType,
    width: Math.round(page.width),
    height: Math.round(page.height),
    // The local engine has no separate image-quality model; how clearly it could read the page is the honest proxy.
    qualityScore: Math.round(confidence * 100),
    rawText: page.text,
    markdownText: page.markdown || page.text,
    languages,
    handwritingDetected: false,
    averageConfidence: confidence,
    regions,
    tables,
    equations,
    characterDisambiguations: [],
    engine: 'local',
  };
  const parts = [`${regions.length} text block(s)`];
  if (tables.length) parts.push(`${tables.length} table(s)`);
  if (equations.length) parts.push(`${equations.length} equation(s)`);
  return {
    primaryLanguage: languages[0]?.language ?? 'Unknown',
    scriptsDetected: languages.map((l) => l.script),
    handwritingPercentage: 0,
    averageConfidence: confidence,
    summary: regions.length ? `Page ${pageNumber}: ${parts.join(', ')}.` : `Page ${pageNumber}: no text found.`,
    page: result,
  };
}

/** PaddleOCR (PP-OCRv6 plus PP-OCRv5 script models) running on this server. Nothing leaves the machine. */
export class LocalEngine {
  private quality: LocalQuality = 'balanced';
  private download: DownloadProgress | null = null;
  private lastError: string | null = null;
  private pages = new Limiter(1);
  private frames = new Limiter(1, LIVE_MAX_WAITING);
  // Live frames get their own process so a long document never freezes the camera view.
  private liveWorker = new WorkerProcess(() => this.workerConfig('live'));
  private documentWorker = new WorkerProcess(() => this.workerConfig('document'));

  private workerConfig(role: 'live' | 'document') {
    const threads = role === 'live' ? Math.min(4, cpus) : Math.max(1, cpus - 1);
    return { role, quality: this.quality, modelDir: MODEL_DIR, threads };
  }

  setQuality(quality: LocalQuality) {
    if (quality === this.quality) return;
    this.quality = quality;
    // Let running pages finish; the next one starts a process with the new models.
    void this.pages.run(async () => this.documentWorker.stop());
  }

  private async prepare(role: 'live' | 'document') {
    try {
      const groups = modelGroups(role, this.quality);
      if (missingFiles(groups).length > 0) await ensureModels(groups, (p) => (this.download = p));
      this.lastError = null;
    } catch (err) {
      this.lastError = err instanceof Error ? err.message : String(err);
      throw err;
    } finally {
      this.download = null;
    }
  }

  /** Downloads models and loads them into memory, so the first request is already fast. */
  async warm(): Promise<void> {
    await this.prepare('live');
    await this.frames.run(() => this.liveWorker.run({ op: 'warm', readers: SCRIPT_READERS }, WARM_TIMEOUT_MS));
    await this.prepare('document');
    await this.pages.run(() => this.documentWorker.run({ op: 'warm', readers: SCRIPT_READERS }, WARM_TIMEOUT_MS));
  }

  async readLive(image: Buffer, hints: readonly string[]): Promise<LiveResult> {
    assertReadableImage(image);
    await this.prepare('live');
    const job = { op: 'live', image, readers: SCRIPT_READERS, hinted: readersForHints(hints) } as const;
    return this.frames.run(() => this.liveWorker.run<LiveResult>({ ...job, hinted: [...job.hinted] }, LIVE_TIMEOUT_MS));
  }

  /** Reads one image, or every page of a PDF. `onPage` fires as soon as each page is ready. */
  async readDocument(
    params: { buffer: Buffer; mimeType: string; imageUrl?: string; pageNumber: number; isPdf: boolean },
    onPage: (output: OcrInferenceOutput) => void = () => {},
  ): Promise<OcrInferenceOutput[]> {
    if (!params.isPdf) assertReadableImage(params.buffer);
    await this.prepare('document');
    return this.pages.run(async () => {
      const outputs: OcrInferenceOutput[] = [];
      const add = (page: PageRead) => {
        const output = toOutput(page, { ...params, pageNumber: params.pageNumber + outputs.length });
        outputs.push(output);
        onPage(output);
      };
      if (params.isPdf) {
        await this.documentWorker.run({ op: 'pdf', pdf: params.buffer, readers: SCRIPT_READERS }, PAGE_TIMEOUT_MS, add);
      } else {
        add(await this.documentWorker.run<PageRead>({ op: 'page', image: params.buffer, readers: SCRIPT_READERS }, PAGE_TIMEOUT_MS));
      }
      return outputs;
    });
  }

  /** Counts PDF pages. Needs no model, so it works before anything is downloaded. */
  countPdfPages(pdf: Buffer): Promise<number> {
    return this.liveWorker.run<number>({ op: 'countPdf', pdf }, LIVE_TIMEOUT_MS);
  }

  status() {
    const groups = [...new Set([...modelGroups('live', this.quality), ...modelGroups('document', this.quality)])];
    const missing = missingFiles(groups);
    const state = this.download ? 'downloading' : this.lastError ? 'error' : missing.length ? 'not_downloaded' : 'ready';
    return {
      state,
      error: this.lastError,
      quality: this.quality,
      models: {
        totalBytes: filesFor(groups).reduce((a, f) => a + f.bytes, 0),
        missingBytes: missing.reduce((a, f) => a + f.bytes, 0),
        download: this.download,
      },
      live: { running: this.liveWorker.running, restarts: this.liveWorker.restarts, queue: this.frames.load },
      document: { running: this.documentWorker.running, restarts: this.documentWorker.restarts, queue: this.pages.load },
    } as const;
  }

  stop() {
    this.liveWorker.stop();
    this.documentWorker.stop();
  }
}
