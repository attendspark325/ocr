const WINDOW = 200;

/** Counts and recent timings of one engine since the server started. */
export class EngineMetrics {
  private ok = 0;
  private failed = 0;
  private recent: number[] = [];

  async measure<T>(task: () => Promise<T>): Promise<T> {
    const start = performance.now();
    try {
      const result = await task();
      this.ok += 1;
      this.recent.push(performance.now() - start);
      if (this.recent.length > WINDOW) this.recent.shift();
      return result;
    } catch (err) {
      this.failed += 1;
      throw err;
    }
  }

  snapshot() {
    const sorted = [...this.recent].sort((a, b) => a - b);
    const at = (q: number) => (sorted.length ? Math.round(sorted[Math.min(sorted.length - 1, Math.floor(q * sorted.length))]) : null);
    return { succeeded: this.ok, failed: this.failed, medianMs: at(0.5), p95Ms: at(0.95) };
  }
}
