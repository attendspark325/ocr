/**
 * OCR child process. Native inference and image decoding run here, so a slow page never blocks the
 * web server, and a crash or a hang only costs this process (localEngine.ts restarts it).
 */
import path from 'path';
import { createCanvas, loadImage, type Canvas } from '@napi-rs/canvas';
import { PaddleOcrService, type DocumentBlock, type DocumentHooks, type DocumentResult, type ModelPathOptions } from 'ppu-paddle-ocr';
import { countPdfPages, recognizePdfStream, type DocumentRecognizer } from 'ppu-paddle-ocr/pdf';
import { measureTilt, rotationOf } from './geometry.ts';
import type { ScriptReader } from './modelManifest.ts';
import type { LiveResult, PageBlock, PageRead, PixelBox, ReadLine, WorkerConfig, WorkerReply, WorkerRequest } from './protocol.ts';
import { chooseReading, isNativeReading, toReadingOrder } from './scripts.ts';


const config = JSON.parse(process.argv[2]) as WorkerConfig;
const file = (p: string) => path.join(config.modelDir, p);
const session = { intraOpNumThreads: config.threads };

/** Live frames are scaled to this, which keeps a frame well under half a second on a laptop CPU. */
const LIVE_MAX_SIDE = 1280;
const PAGE_MAX_SIDE = 4000;
/** Below this the base model is probably looking at a script it does not know. */
const DOUBTFUL = 0.85;
const PROBE_LINES = 6;
/** A probe reads only the start of a line: width as a multiple of its height. */
const PROBE_ASPECT = 10;
const MIN_CONFIDENCE = 0.5;
const MIN_TILT = 0.75;
const TILT_SIDE = 900;
/** A page read with less certainty than this gets a second try, turned around and flattened. */
const RETRY_BELOW = 0.85;

const TIERS = { live: 'tiny', balanced: 'small', max: 'medium' } as const;
const tier = TIERS[config.role === 'live' ? 'live' : config.quality];

const DETECTOR = file('detection/ort/PP-OCRv6_tiny_det.ort');

const baseModel: ModelPathOptions = {
  // The tiny detector finds every line on our test pages, so all tiers share it.
  detection: DETECTOR,
  recognition: file(`recognition/ort/PP-OCRv6_${tier}_rec.ort`),
  charactersDictionary: file(`recognition/ppocrv6_${tier === 'tiny' ? 'tiny_' : ''}dict.txt`),
};

const documentModels: ModelPathOptions = {
  layout: file('layout/PP-DocLayoutV3.onnx'),
  orientation: file('correction/PP-LCNet_x1_0_doc_ori.onnx'),
  textlineOrientation: file('correction/PP-LCNet_x0_25_textline_ori.onnx'),
  unwarping: file('correction/UVDoc_grid.onnx'),
  table: file('table/SLANet_plus_official.onnx'),
  formulaEncoder: file('formula/pix2text-mfr-int8_encoder.onnx'),
  formulaDecoder: file('formula/pix2text-mfr-int8_decoder.onnx'),
  formulaDecoderWithPast: file('formula/pix2text-mfr-int8_decoder_with_past.onnx'),
  formulaTokenizer: file('formula/pix2text-mfr_tokenizer.json'),
};

const READER_FILES: Record<ScriptReader, string> = {
  devanagari: 'devanagari',
  telugu: 'te',
  tamil: 'ta',
  arabic: 'arabic',
  korean: 'korean',
  cyrillic: 'cyrillic',
};

function lazy<T>(create: () => Promise<T>): () => Promise<T> {
  let value: Promise<T> | undefined;
  return () => {
    value ??= create().catch((err) => {
      value = undefined;
      throw err;
    });
    return value;
  };
}

const base = lazy(async () => {
  const isDocument = config.role === 'document';
  const service = new PaddleOcrService({
    model: isDocument ? { ...baseModel, ...documentModels } : baseModel,
    session,
    ...(isDocument ? { document: { enabled: true }, unwarping: { enabled: true } } : {}),
  });
  await service.initialize();
  return service;
});

const readers = Object.fromEntries(
  Object.entries(READER_FILES).map(([script, dir]) => [
    script,
    lazy(async () => {
      const service = new PaddleOcrService({
        model: {
          detection: DETECTOR,
          recognition: file(`recognition/multi/${dir}/v5/${dir}_PP-OCRv5_mobile_rec_infer.onnx`),
          charactersDictionary: file(`recognition/multi/${dir}/v5/ppocrv5_${dir}_dict.txt`),
        },
        session,
      });
      await service.initialize();
      return service;
    }),
  ]),
) as Record<ScriptReader, () => Promise<PaddleOcrService>>;

/** Decodes an image and caps its size. Phone photos far above the cap only slow the models down. */
async function decode(bytes: Uint8Array, maxSide: number): Promise<{ canvas: Canvas; scale: number }> {
  const img = await loadImage(Buffer.from(bytes)).catch(() => {
    throw new Error('The image could not be decoded. It may be damaged or in an unsupported format.');
  });
  const scale = Math.min(1, maxSide / Math.max(img.width, img.height));
  const canvas: Canvas = createCanvas(
    Math.max(1, Math.round(img.width * scale)),
    Math.max(1, Math.round(img.height * scale)),
  );
  const ctx = canvas.getContext('2d');
  // Transparent PNGs would otherwise turn into black text on black.
  ctx.fillStyle = '#ffffff';
  ctx.fillRect(0, 0, canvas.width, canvas.height);
  ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
  return { canvas, scale };
}

function canvasFromPixels(page: { width: number; height: number; data: ArrayLike<number> }): Canvas {
  const canvas = createCanvas(page.width, page.height);
  const ctx = canvas.getContext('2d');
  const pixels = ctx.createImageData(page.width, page.height);
  pixels.data.set(page.data);
  ctx.putImageData(pixels, 0, 0);
  return canvas;
}

/**
 * Reads text lines with the base model, then lets script recognizers compete for each line.
 * A few lines are probed first, so a page in one script does not pay for every recognizer.
 */
async function readBoxes(
  canvas: Canvas,
  boxes: PixelBox[],
  scripts: readonly ScriptReader[],
  live?: { hinted: readonly ScriptReader[] },
): Promise<ReadLine[]> {
  if (boxes.length === 0) return [];
  const service = await base();
  const first = await service.recognizeBoxes(canvas as never, boxes);

  const widest = boxes.map((b, i) => ({ i, w: b.width })).sort((a, b) => b.w - a.w).slice(0, PROBE_LINES);
  const doubtful = first.map((r, i) => ({ i, c: r.confidence })).filter((r) => r.c < DOUBTFUL).slice(0, PROBE_LINES);
  const probe = [...new Set([...widest, ...doubtful].map((x) => x.i))];

  const others: Array<Array<{ script: ScriptReader; reading: { text: string; confidence: number } }>> = boxes.map(() => []);
  const hinted = live?.hinted ?? [];
  // Live frames only try other scripts when asked to, or when the base model is unsure.
  const active = hinted.length > 0 || (live && doubtful.length === 0) ? hinted : scripts;
  for (const script of active) {
    const reader = await readers[script]();
    if (!hinted.includes(script)) {
      const starts = probe.map((i) => ({ ...boxes[i], width: Math.min(boxes[i].width, boxes[i].height * PROBE_ASPECT) }));
      const probed = await reader.recognizeBoxes(canvas as never, starts);
      if (!probed.some((r) => isNativeReading(script, r))) continue;
    }
    const readings = await reader.recognizeBoxes(canvas as never, boxes);
    readings.forEach((reading, i) => others[i].push({ script, reading }));
  }

  return boxes
    .map((box, i) => {
      const best = chooseReading(first[i], others[i]);
      return { box, text: toReadingOrder(best.text).trim(), confidence: best.confidence };
    })
    .filter((l) => l.text !== '' && l.confidence >= MIN_CONFIDENCE);
}

async function findLines(canvas: Canvas): Promise<PixelBox[]> {
  // The document service flattens pages by default, which would move the boxes.
  return (await (await base()).detect(canvas as never, { unwarp: false })).boxes;
}

interface Turned {
  canvas: Canvas;
  /** True once the lines are known to be horizontal, so only "upside down" is still possible. */
  levelled: boolean;
  toSource: (box: PixelBox) => PixelBox;
}

function turn(canvas: Canvas, degrees: number): Turned {
  const rotation = rotationOf(canvas.width, canvas.height, degrees);
  const out = createCanvas(rotation.width, rotation.height);
  const ctx = out.getContext('2d');
  ctx.fillStyle = '#ffffff';
  ctx.fillRect(0, 0, out.width, out.height);
  ctx.translate(out.width / 2, out.height / 2);
  ctx.rotate(rotation.radians);
  ctx.drawImage(canvas, -canvas.width / 2, -canvas.height / 2);
  return { canvas: out, levelled: true, toSource: rotation.toSource };
}

/** Levels a page photographed at an angle. */
async function level(canvas: Canvas): Promise<Turned> {
  const boxes = await findLines(canvas);
  const scale = Math.min(1, TILT_SIDE / Math.max(canvas.width, canvas.height));
  const small = createCanvas(Math.max(1, Math.round(canvas.width * scale)), Math.max(1, Math.round(canvas.height * scale)));
  const ctx = small.getContext('2d');
  ctx.drawImage(canvas, 0, 0, small.width, small.height);
  const { data } = ctx.getImageData(0, 0, small.width, small.height);
  const gray = new Uint8Array(small.width * small.height);
  for (let i = 0; i < gray.length; i++) gray[i] = (data[i * 4] * 77 + data[i * 4 + 1] * 150 + data[i * 4 + 2] * 29) >> 8;
  const tilt = measureTilt(gray, small.width, small.height, boxes.map((b) => unscale(b, 1 / scale)));
  return Math.abs(tilt) >= MIN_TILT ? turn(canvas, -tilt) : { canvas, levelled: false, toSource: (box) => box };
}

const unscale = (box: PixelBox, scale: number): PixelBox => ({
  x: box.x / scale,
  y: box.y / scale,
  width: box.width / scale,
  height: box.height / scale,
});

/** Top to bottom, then along the line. */
function inReadingOrder(lines: ReadLine[]): ReadLine[] {
  const rows: ReadLine[][] = [];
  for (const line of [...lines].sort((a, b) => a.box.y + a.box.height / 2 - (b.box.y + b.box.height / 2))) {
    const row = rows.at(-1);
    const middle = line.box.y + line.box.height / 2;
    if (row && middle < row[0].box.y + row[0].box.height * 0.8) row.push(line);
    else rows.push([line]);
  }
  return rows.flatMap((row) => row.sort((a, b) => a.box.x - b.box.x));
}

async function live(image: Uint8Array, scripts: ScriptReader[], hinted: ScriptReader[]): Promise<LiveResult> {
  const { canvas, scale } = await decode(image, LIVE_MAX_SIDE);
  const page = await level(canvas);
  const lines = await readBoxes(page.canvas, await findLines(page.canvas), scripts, { hinted });
  return {
    width: canvas.width / scale,
    height: canvas.height / scale,
    lines: inReadingOrder(lines).map((l) => ({ ...l, box: unscale(page.toSource(l.box), scale) })),
  };
}

function hooks(scripts: ScriptReader[]): DocumentHooks {
  return {
    textLines: async ({ canvas }) => {
      const page = canvas as unknown as Canvas;
      return readBoxes(page, await findLines(page), scripts);
    },
  };
}

/** How much text was read, and how surely. Used only to compare attempts at the same page. */
function scoreOf(doc: DocumentResult) {
  const items = doc.blocks.flatMap((b) => ('lines' in b ? b.lines.flat() : 'cells' in b ? [{ text: b.text, confidence: b.confidence }] : []));
  const letters = items.reduce((a, i) => a + i.text.length, 0);
  return {
    confidence: letters ? items.reduce((a, i) => a + i.confidence * i.text.length, 0) / letters : 0,
    evidence: items.reduce((a, i) => a + (i.confidence - MIN_CONFIDENCE) * i.text.length, 0),
  };
}

/** Reads a page as it is, and only when that goes badly tries it upside down and flattened. */
async function readPage(source: Canvas, scripts: ScriptReader[]): Promise<DocumentResult> {
  const service = await base();
  const attempt = async (page: Turned, unwarp: boolean) => {
    const doc = await service.recognizeDocument(page.canvas as never, {
      ...hooks(scripts),
      deskew: false,
      orientation: !page.levelled,
      unwarp,
    });
    const blocks = doc.blocks.map((b) => mapBlock(b, page.toSource));
    return { doc: { ...doc, blocks }, ...scoreOf(doc) };
  };
  const upright = await level(source);
  let best = await attempt(upright, false);
  if (best.confidence < RETRY_BELOW) {
    const flipped = turn(upright.canvas, 180);
    const alternatives: Array<[Turned, boolean]> = [
      [{ ...flipped, toSource: (box) => upright.toSource(flipped.toSource(box)) }, false],
      [upright, true],
    ];
    for (const [page, unwarp] of alternatives) {
      const next = await attempt(page, unwarp);
      if (next.evidence > best.evidence) best = next;
      if (best.confidence >= RETRY_BELOW) break;
    }
  }
  return best.doc;
}

function mapBlock(block: DocumentBlock, map: (box: PixelBox) => PixelBox): DocumentBlock {
  const box = map(block.box);
  if (!('lines' in block)) return { ...block, box };
  return { ...block, box, lines: block.lines.map((line) => line.map((i) => ({ ...i, box: map(i.box) }))) };
}

function gridOf(block: Extract<DocumentBlock, { type: 'table' }>): string[][] {
  const rows = Math.max(0, ...block.cells.map((c) => c.row + c.rowSpan));
  const columns = Math.max(0, ...block.cells.map((c) => c.column + c.columnSpan));
  const grid = Array.from({ length: rows }, () => Array<string>(columns).fill(''));
  for (const cell of block.cells) grid[cell.row][cell.column] = cell.text.replace(/\s*\n\s*/g, ' ').trim();
  return grid;
}

function toPage(
  doc: DocumentResult,
  size: { pageNumber: number; width: number; height: number; scale: number; source: PageRead['source'] },
): PageRead {
  const lines: ReadLine[] = [];
  const blocks = doc.blocks.map((block): PageBlock => {
    const items = 'lines' in block ? block.lines.flat() : [];
    items.forEach((i) => lines.push({ text: i.text, confidence: i.confidence, box: unscale(i.box, size.scale) }));
    const own = 'confidence' in block ? block.confidence : null;
    return {
      kind: block.type,
      label: block.label,
      text: block.text,
      box: unscale(block.box, size.scale),
      confidence: items.length ? items.reduce((a, i) => a + i.confidence, 0) / items.length : own,
      ...(block.type === 'heading' ? { level: block.level } : {}),
      ...(block.type === 'formula' ? { latex: block.latex } : {}),
      ...(block.type === 'table' ? { grid: gridOf(block) } : {}),
    };
  });
  return {
    pageNumber: size.pageNumber,
    width: size.width,
    height: size.height,
    text: doc.text,
    markdown: doc.markdown,
    blocks,
    lines,
    source: size.source,
  };
}

async function handle(req: WorkerRequest): Promise<unknown> {
  switch (req.op) {
    case 'warm':
      await base();
      for (const script of req.readers) await readers[script]();
      return null;
    case 'live':
      return live(req.image, req.readers, req.hinted);
    case 'page': {
      const { canvas, scale } = await decode(req.image, PAGE_MAX_SIDE);
      const doc = await readPage(canvas, req.readers);
      return toPage(doc, { pageNumber: 1, width: canvas.width / scale, height: canvas.height / scale, scale, source: 'ocr' });
    }
    case 'pdf': {
      const service = await base();
      const recognizer: DocumentRecognizer = {
        recognizeDocumentPage: async (page, options) => {
          if (page.knownText) return service.recognizeDocumentPage(page, options);
          return { ...(await readPage(canvasFromPixels(page), req.readers)), textSource: 'ocr' };
        },
      };
      let pages = 0;
      for await (const page of recognizePdfStream(recognizer, req.pdf, hooks(req.readers))) {
        pages += 1;
        reply({ id: req.id, type: 'page', page: toPage(page, { ...page, scale: 1 }) });
      }
      return pages;
    }
    case 'countPdf':
      return countPdfPages(req.pdf);
  }
}

function reply(message: WorkerReply) {
  process.send?.(message);
}

process.on('message', (req: WorkerRequest) => {
  handle(req).then(
    (result) => reply({ id: req.id, type: 'done', result }),
    (err) => reply({ id: req.id, type: 'error', message: err instanceof Error ? err.message : String(err) }),
  );
});
// Never outlive the web server.
process.on('disconnect', () => process.exit(0));
