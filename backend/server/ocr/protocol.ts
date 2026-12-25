import type { ScriptReader } from './modelManifest.ts';

export type LocalQuality = 'balanced' | 'max';

export interface PixelBox {
  x: number;
  y: number;
  width: number;
  height: number;
}

export interface ReadLine {
  text: string;
  confidence: number;
  box: PixelBox;
}

export interface LiveResult {
  width: number;
  height: number;
  lines: ReadLine[];
}

export interface PageBlock {
  kind: 'text' | 'heading' | 'code' | 'table' | 'formula' | 'figure';
  /** Layout model label, for example "header", "footnote" or "number". */
  label: string;
  level?: number;
  text: string;
  box: PixelBox;
  /** Mean confidence of the lines inside the block, or null when nothing was scored. */
  confidence: number | null;
  latex?: string;
  /** Table text by row and column. The first row is the header. */
  grid?: string[][];
}

export interface PageRead {
  pageNumber: number;
  width: number;
  height: number;
  text: string;
  markdown: string;
  blocks: PageBlock[];
  lines: ReadLine[];
  /** "text-layer" when a PDF already contained its text. */
  source: 'ocr' | 'text-layer';
}

export type WorkerJob =
  | { op: 'warm'; readers: ScriptReader[] }
  | { op: 'live'; image: Uint8Array; readers: ScriptReader[]; hinted: ScriptReader[] }
  | { op: 'page'; image: Uint8Array; readers: ScriptReader[] }
  | { op: 'pdf'; pdf: Uint8Array; readers: ScriptReader[] }
  | { op: 'countPdf'; pdf: Uint8Array };

export type WorkerRequest = { id: number } & WorkerJob;

export type WorkerReply =
  | { id: number; type: 'page'; page: PageRead }
  | { id: number; type: 'done'; result: unknown }
  | { id: number; type: 'error'; message: string };

export interface WorkerConfig {
  role: 'live' | 'document';
  quality: LocalQuality;
  modelDir: string;
  threads: number;
}
