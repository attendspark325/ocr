import { Limiter } from './limiter.ts';

/** Thrown without calling the service, because recent calls show it cannot work right now. */
export class CloudUnavailableError extends Error {}

type FailureKind = 'temporary' | 'setup' | 'request';

function statusOf(err: unknown): number | undefined {
  const e = err as { status?: unknown; statusCode?: unknown; code?: unknown };
  return [e?.status, e?.statusCode, e?.code].find((v): v is number => typeof v === 'number');
}

export function classifyFailure(err: unknown): FailureKind {
  const status = statusOf(err);
  if (status === undefined) {
    const text = err instanceof Error ? `${err.name} ${err.message}` : String(err);
    return /timeout|timed out|abort|network|fetch failed|connection|ECONN|ENOTFOUND|EAI_AGAIN|socket|empty response|malformed JSON/i.test(text)
      ? 'temporary'
      : 'request';
  }
  if (status === 408 || status === 429 || status >= 500) return 'temporary';
  // Bad key, no permission or unknown model: every call will fail until someone fixes the setup.
  if (status === 401 || status === 403 || status === 404) return 'setup';
  return 'request';
}

export interface CloudGuardOptions {
  retries?: number;
  baseDelayMs?: number;
  failuresToOpen?: number;
  openMs?: number;
  setupOpenMs?: number;
  concurrency?: number;
  now?: () => number;
}

/** Retries short outages, and stops calling a service that keeps failing so users get a fast fallback. */
export class CloudGuard {
  private failures = 0;
  private openUntil = 0;
  private lastError: string | null = null;
  private readonly limiter: Limiter;
  private readonly o: Required<CloudGuardOptions>;

  constructor(options: CloudGuardOptions = {}) {
    this.o = {
      retries: 2,
      baseDelayMs: 800,
      failuresToOpen: 3,
      openMs: 60_000,
      setupOpenMs: 5 * 60_000,
      concurrency: 3,
      now: Date.now,
      ...options,
    };
    this.limiter = new Limiter(this.o.concurrency);
  }

  get available(): boolean {
    return this.o.now() >= this.openUntil;
  }

  status() {
    return {
      state: this.available ? 'ok' : 'paused',
      retryAt: this.available ? null : new Date(this.openUntil).toISOString(),
      lastError: this.lastError,
      queue: this.limiter.load,
    } as const;
  }

  reset() {
    this.failures = 0;
    this.openUntil = 0;
    this.lastError = null;
  }

  call<T>(task: () => Promise<T>): Promise<T> {
    return this.limiter.run(async () => {
      for (let attempt = 0; ; attempt++) {
        if (!this.available) throw new CloudUnavailableError(`The cloud OCR engine is paused after repeated errors: ${this.lastError}`);
        try {
          const result = await task();
          this.reset();
          return result;
        } catch (err) {
          const kind = classifyFailure(err);
          // A document the model rejects says nothing about the health of the service.
          if (kind === 'request') throw err;
          this.lastError = err instanceof Error ? err.message.slice(0, 300) : String(err);
          if (kind === 'setup') {
            this.openUntil = this.o.now() + this.o.setupOpenMs;
            throw err;
          }
          if (attempt < this.o.retries) {
            const delay = this.o.baseDelayMs * 2 ** attempt;
            await new Promise((r) => setTimeout(r, delay + Math.random() * delay));
            continue;
          }
          this.failures += 1;
          if (this.failures >= this.o.failuresToOpen) {
            this.failures = 0;
            this.openUntil = this.o.now() + this.o.openMs;
          }
          throw err;
        }
      }
    });
  }
}
