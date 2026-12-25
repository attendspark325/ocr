export class BusyError extends Error {}

/** Runs at most `size` tasks at once. Extra tasks wait, up to `maxWaiting`; past that they are refused. */
export class Limiter {
  private active = 0;
  private waiting: Array<() => void> = [];
  private readonly size: number;
  private readonly maxWaiting: number;

  constructor(size: number, maxWaiting = Infinity) {
    this.size = size;
    this.maxWaiting = maxWaiting;
  }

  get load() {
    return { active: this.active, waiting: this.waiting.length };
  }

  async run<T>(task: () => Promise<T>): Promise<T> {
    if (this.active >= this.size) {
      if (this.waiting.length >= this.maxWaiting) throw new BusyError('The OCR engine is busy. Try again in a moment.');
      // The finishing task hands its slot over, so `active` does not change here.
      await new Promise<void>((resolve) => this.waiting.push(resolve));
    } else {
      this.active += 1;
    }
    try {
      return await task();
    } finally {
      const next = this.waiting.shift();
      if (next) next();
      else this.active -= 1;
    }
  }
}
