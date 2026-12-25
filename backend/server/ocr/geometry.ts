import type { PixelBox } from './protocol.ts';

const middle = (b: PixelBox) => ({ x: b.x + b.width / 2, y: b.y + b.height / 2 });

const MAX_TILT = 30;
const COARSE_STEP = 1;
const FINE_STEP = 0.25;
/** Lines must stand out this much more at the found angle than at zero, or the page counts as level. */
const MIN_GAIN = 1.08;

/** Marks strokes: pixels clearly darker or lighter than their surroundings. Shadows change slowly, so they drop out. */
function strokePixels(gray: Uint8Array, width: number, height: number, inText: (x: number, y: number) => boolean) {
  const stride = width + 1;
  const sums = new Float64Array(stride * (height + 1));
  for (let y = 0; y < height; y++) {
    let row = 0;
    for (let x = 0; x < width; x++) {
      row += gray[y * width + x];
      sums[(y + 1) * stride + x + 1] = sums[y * stride + x + 1] + row;
    }
  }
  const radius = 10;
  const xs: number[] = [];
  const ys: number[] = [];
  for (let y = 0; y < height; y++) {
    const y0 = Math.max(0, y - radius);
    const y1 = Math.min(height, y + radius + 1);
    for (let x = 0; x < width; x++) {
      if (!inText(x, y)) continue;
      const x0 = Math.max(0, x - radius);
      const x1 = Math.min(width, x + radius + 1);
      const sum = sums[y1 * stride + x1] - sums[y0 * stride + x1] - sums[y1 * stride + x0] + sums[y0 * stride + x0];
      if (Math.abs(gray[y * width + x] - sum / ((x1 - x0) * (y1 - y0))) > 28) {
        xs.push(x);
        ys.push(y);
      }
    }
  }
  return { xs, ys };
}

/**
 * Tilt of the text in degrees, clockwise positive. Projects the strokes along every candidate angle and
 * keeps the one where text lines and the gaps between them separate best. Works for any script.
 * `boxes` are the detected text areas, so table tops and page edges do not count.
 */
export function measureTilt(gray: Uint8Array, width: number, height: number, boxes: readonly PixelBox[]): number {
  // On a page lying on its side the lines run up and down; the orientation model turns those.
  if (boxes.filter((b) => b.height > b.width).length * 2 > boxes.length) return 0;
  const mask = new Uint8Array(width * height);
  for (const b of boxes) {
    const x0 = Math.max(0, Math.floor(b.x));
    const x1 = Math.min(width, Math.ceil(b.x + b.width));
    const y1 = Math.min(height, Math.ceil(b.y + b.height));
    for (let y = Math.max(0, Math.floor(b.y)); y < y1; y++) mask.fill(1, y * width + x0, y * width + x1);
  }
  const { xs, ys } = strokePixels(gray, width, height, (x, y) => mask[y * width + x] === 1);
  if (xs.length < 200) return 0;

  const offset = width + height;
  const contrast = (degrees: number) => {
    const rad = (degrees * Math.PI) / 180;
    const cos = Math.cos(rad);
    const sin = Math.sin(rad);
    const rows = new Float64Array(2 * offset);
    for (let i = 0; i < xs.length; i++) rows[Math.round(ys[i] * cos - xs[i] * sin) + offset] += 1;
    let total = 0;
    for (let i = 1; i < rows.length; i++) total += (rows[i] - rows[i - 1]) ** 2;
    return total;
  };
  const search = (from: number, to: number, step: number) => {
    let best = { angle: 0, score: -1 };
    for (let angle = from; angle <= to; angle += step) {
      const score = contrast(angle);
      if (score > best.score) best = { angle, score };
    }
    return best;
  };
  const coarse = search(-MAX_TILT, MAX_TILT, COARSE_STEP);
  const fine = search(coarse.angle - COARSE_STEP, coarse.angle + COARSE_STEP, FINE_STEP);
  return fine.score >= contrast(0) * MIN_GAIN ? fine.angle : 0;
}

/** Size of the canvas that holds a page turned by `degrees`, and how to turn its boxes back. */
export function rotationOf(width: number, height: number, degrees: number) {
  const rad = (degrees * Math.PI) / 180;
  const cos = Math.cos(rad);
  const sin = Math.sin(rad);
  const outWidth = Math.ceil(Math.abs(width * cos) + Math.abs(height * sin));
  const outHeight = Math.ceil(Math.abs(width * sin) + Math.abs(height * cos));
  const toSource = (box: PixelBox): PixelBox => {
    const c = middle(box);
    const dx = c.x - outWidth / 2;
    const dy = c.y - outHeight / 2;
    const x = dx * cos + dy * sin + width / 2;
    const y = -dx * sin + dy * cos + height / 2;
    return { x: x - box.width / 2, y: y - box.height / 2, width: box.width, height: box.height };
  };
  return { radians: rad, width: outWidth, height: outHeight, toSource };
}
