import type { OcrEngineMode, OcrEngineSettings } from '../../src/types/platform.ts';
import {
  detectLanguageInference,
  evaluateExamAnswerSheet,
  isCloudConfigured,
  OCR_MODEL,
  runGeminiOcr,
  readStructuredFile,
  type OcrInferenceOutput,
} from '../ocrEngine.ts';
import { store } from '../store.ts';
import { CloudGuard, CloudUnavailableError } from './cloudGuard.ts';
import { LocalEngine } from './localEngine.ts';
import { EngineMetrics } from './metrics.ts';
import { summarizeLanguages } from './scripts.ts';

const MODES: readonly OcrEngineMode[] = ['auto', 'cloud', 'local'];
const HANDWRITING_PROFILES = new Set(['handwriting', 'mixed', 'exam']);
const OFFICE_EXTENSIONS = new Set(['doc', 'docx', 'ppt', 'pptx']);

export interface OcrRequest {
  buffer: Buffer;
  mimeType: string;
  fileName: string;
  ocrProfile: string;
  mode: string;
  imageUrl?: string;
  pageNumber: number;
  languageHints?: string[];
}

const extensionOf = (name: string) => name.split('.').pop()?.toLowerCase() ?? '';
export const isPdfFile = (f: { mimeType: string; fileName: string }) =>
  f.mimeType === 'application/pdf' || extensionOf(f.fileName) === 'pdf';

/** Chooses an engine for every OCR request, falls back when one fails, and reports how both are doing. */
class OcrManager {
  private local = new LocalEngine();
  private cloud = new CloudGuard();
  private metrics = { cloud: new EngineMetrics(), local: new EngineMetrics(), live: new EngineMetrics() };
  private fallbacks = 0;

  constructor() {
    this.local.setQuality(this.settings.quality);
  }

  get settings(): OcrEngineSettings {
    return store.getState().ocrEngine;
  }

  updateSettings(patch: Record<string, unknown>): OcrEngineSettings {
    const next = { ...this.settings };
    if (patch.mode !== undefined) {
      if (!MODES.includes(patch.mode as OcrEngineMode)) throw new Error('mode must be auto, cloud or local.');
      if (patch.mode === 'cloud' && !isCloudConfigured()) throw new Error('Set GEMINI_API_KEY on the server before choosing the cloud engine.');
      next.mode = patch.mode as OcrEngineMode;
    }
    if (patch.quality !== undefined) {
      if (patch.quality !== 'balanced' && patch.quality !== 'max') throw new Error('quality must be balanced or max.');
      next.quality = patch.quality;
    }
    if (patch.liveEnabled !== undefined) {
      if (typeof patch.liveEnabled !== 'boolean') throw new Error('liveEnabled must be true or false.');
      next.liveEnabled = patch.liveEnabled;
    }
    store.getState().ocrEngine = next;
    store.persist();
    this.local.setQuality(next.quality);
    this.cloud.reset();
    return next;
  }

  private readWithCloud(req: OcrRequest): Promise<OcrInferenceOutput> {
    return this.metrics.cloud.measure(() => this.cloud.call(() => runGeminiOcr(req)));
  }

  private readWithLocal(req: OcrRequest, onPage?: (o: OcrInferenceOutput) => void): Promise<OcrInferenceOutput[]> {
    return this.metrics.local.measure(() => this.local.readDocument({ ...req, isPdf: isPdfFile(req) }, onPage));
  }

  /** Reads one file. A PDF read by the local engine gives one result per page. */
  async recognize(req: OcrRequest, onPage: (o: OcrInferenceOutput) => void = () => {}): Promise<OcrInferenceOutput[]> {
    const structured = readStructuredFile(req);
    if (structured) {
      onPage(structured);
      return [structured];
    }
    if (OFFICE_EXTENSIONS.has(extensionOf(req.fileName))) {
      throw new Error(`"${req.fileName}" is an Office file. Save it as PDF and upload the PDF to read it.`);
    }

    const { mode } = this.settings;
    let cloudError: string | null = null;
    if (mode === 'cloud' || (mode === 'auto' && isCloudConfigured())) {
      try {
        const output = await this.readWithCloud(req);
        onPage(output);
        return [output];
      } catch (err) {
        if (mode === 'cloud') throw err;
        cloudError = err instanceof Error ? err.message : String(err);
        console.warn(`Cloud OCR failed, using the local engine: ${cloudError}`);
        this.fallbacks += 1;
      }
    }

    const notices: string[] = [];
    if (cloudError) notices.push('The cloud engine was unavailable, so this was read by the local engine.');
    if (HANDWRITING_PROFILES.has(req.ocrProfile)) {
      notices.push('The local engine reads printed text only, so check any handwriting by hand.');
    }
    const annotate = (o: OcrInferenceOutput): OcrInferenceOutput =>
      notices.length && o.page.pageNumber === req.pageNumber ? { ...o, summary: `${notices.join(' ')} ${o.summary}` } : o;
    const outputs = await this.readWithLocal(req, (o) => onPage(annotate(o)));
    return outputs.map(annotate);
  }

  async readLive(image: Buffer, languageHints: string[]) {
    const start = performance.now();
    const result = await this.metrics.live.measure(() => this.local.readLive(image, languageHints));
    const text = result.lines.map((l) => l.text).join('\n');
    const confidence = result.lines.length ? result.lines.reduce((a, l) => a + l.confidence, 0) / result.lines.length : 0;
    return {
      text,
      confidence,
      languages: summarizeLanguages(text, confidence),
      lines: result.lines.map((l) => ({
        text: l.text,
        confidence: l.confidence,
        bbox: {
          x: (l.box.x / result.width) * 100,
          y: (l.box.y / result.height) * 100,
          width: (l.box.width / result.width) * 100,
          height: (l.box.height / result.height) * 100,
        },
      })),
      elapsedMs: Math.round(performance.now() - start),
    };
  }

  async detectLanguage(params: { buffer?: Buffer; mimeType?: string; text?: string }) {
    if (this.settings.mode === 'cloud' || (this.settings.mode === 'auto' && isCloudConfigured())) {
      try {
        return await this.cloud.call(() => detectLanguageInference(params));
      } catch (err) {
        if (this.settings.mode === 'cloud') throw err;
        this.fallbacks += 1;
      }
    }
    let { text = '' } = params;
    let confidence = 1;
    if (params.buffer) {
      const isPdf = params.mimeType === 'application/pdf';
      if (isPdf) {
        const pages = await this.local.readDocument({ buffer: params.buffer, mimeType: 'application/pdf', pageNumber: 1, isPdf });
        text = pages.map((p) => p.page.rawText).join('\n');
        confidence = pages[0]?.averageConfidence ?? 0;
      } else {
        const live = await this.readLive(params.buffer, []);
        ({ text, confidence } = live);
      }
    }
    const languages = summarizeLanguages(text, confidence);
    return { primaryLanguage: languages[0]?.language ?? 'Unknown', languages, isMultilingual: languages.length > 1 };
  }

  /** Marking answers needs language understanding, so there is no local fallback. */
  evaluateExam(params: Parameters<typeof evaluateExamAnswerSheet>[0]) {
    if (this.settings.mode === 'local') {
      throw new Error('Answer sheet evaluation needs the cloud engine, but this server is set to local only.');
    }
    return this.cloud.call(() => evaluateExamAnswerSheet(params));
  }

  /** Pages a file will use. Only PDFs can hold more than one. */
  async countPages(file: { buffer: Buffer; mimeType: string; fileName: string }): Promise<number> {
    if (!isPdfFile(file)) return 1;
    return Math.max(1, await this.local.countPdfPages(file.buffer));
  }

  warm() {
    return this.local.warm();
  }

  stop() {
    this.local.stop();
  }

  status() {
    const local = this.local.status();
    const configured = isCloudConfigured();
    const cloud = { configured, model: OCR_MODEL, ...this.cloud.status() };
    const cloudUsable = configured && this.cloud.available;
    const { mode, liveEnabled } = this.settings;
    const usesCloud = mode !== 'local' && cloudUsable;
    return {
      settings: this.settings,
      activeEngine: usesCloud || mode === 'cloud' ? 'cloud' : 'local',
      ready: mode === 'cloud' ? cloudUsable : usesCloud || local.state !== 'error',
      liveReady: liveEnabled && local.state !== 'error',
      capabilities: {
        localScripts: ['Latin', 'Chinese', 'Japanese', 'Hindi', 'Telugu', 'Tamil', 'Arabic', 'Korean', 'Cyrillic'],
        handwriting: usesCloud,
        examEvaluation: usesCloud,
      },
      cloud,
      local,
      metrics: {
        cloud: this.metrics.cloud.snapshot(),
        local: this.metrics.local.snapshot(),
        live: this.metrics.live.snapshot(),
        fallbacks: this.fallbacks,
      },
    };
  }
}

export { CloudUnavailableError };
export const ocrManager = new OcrManager();
