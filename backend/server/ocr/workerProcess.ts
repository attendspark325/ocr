import { fork, type ChildProcess } from 'child_process';
import { fileURLToPath } from 'url';
import type { PageRead, WorkerConfig, WorkerJob, WorkerReply } from './protocol.ts';

interface Pending {
  resolve: (value: unknown) => void;
  reject: (err: Error) => void;
  onPage?: (page: PageRead) => void;
  timer: NodeJS.Timeout;
  timeoutMs: number;
}

/** Raised when the engine itself broke, as opposed to a document it could not read. */
export class EngineCrashError extends Error {}

/** Owns one OCR child process: starts it on demand, times out jobs, and replaces it after a crash. */
export class WorkerProcess {
  private child: ChildProcess | null = null;
  private pending = new Map<number, Pending>();
  private nextId = 1;
  private readonly config: () => WorkerConfig;
  restarts = 0;

  constructor(config: () => WorkerConfig) {
    this.config = config;
  }

  get running(): boolean {
    return this.child !== null;
  }

  get pid(): number | undefined {
    return this.child?.pid;
  }

  private start(): ChildProcess {
    const child = fork(fileURLToPath(new URL('./worker.ts', import.meta.url)), [JSON.stringify(this.config())], {
      serialization: 'advanced',
      stdio: ['ignore', 'ignore', 'inherit', 'ipc'],
    });
    child.on('message', (msg: WorkerReply) => {
      const job = this.pending.get(msg.id);
      if (!job) return;
      if (msg.type === 'page') {
        // A long PDF is alive as long as pages keep coming.
        this.arm(msg.id, job);
        job.onPage?.(msg.page);
        return;
      }
      this.pending.delete(msg.id);
      clearTimeout(job.timer);
      if (msg.type === 'done') job.resolve(msg.result);
      else job.reject(new Error(msg.message));
    });
    const lost = (reason: string) => {
      if (this.child !== child) return;
      this.child = null;
      this.restarts += 1;
      this.failAll(new EngineCrashError(`The local OCR engine stopped (${reason}). It restarts on the next request.`));
    };
    child.on('error', (err) => lost(err.message));
    child.on('exit', (code, signal) => lost(signal ?? `exit code ${code}`));
    this.child = child;
    return child;
  }

  private failAll(err: Error) {
    for (const job of this.pending.values()) {
      clearTimeout(job.timer);
      job.reject(err);
    }
    this.pending.clear();
  }

  private arm(id: number, job: Pending) {
    clearTimeout(job.timer);
    job.timer = setTimeout(() => {
      this.pending.delete(id);
      job.reject(new EngineCrashError(`The local OCR engine did not answer within ${Math.round(job.timeoutMs / 1000)} s.`));
      // Native inference cannot be interrupted, so the process has to go.
      this.child?.kill('SIGKILL');
    }, job.timeoutMs);
  }

  run<T>(job: WorkerJob, timeoutMs: number, onPage?: (page: PageRead) => void): Promise<T> {
    const child = this.child ?? this.start();
    const id = this.nextId++;
    return new Promise<T>((resolve, reject) => {
      const entry: Pending = {
        resolve: resolve as (v: unknown) => void,
        reject,
        onPage,
        timeoutMs,
        timer: setTimeout(() => {}, 0),
      };
      this.pending.set(id, entry);
      this.arm(id, entry);
      child.send({ id, ...job }, (err) => {
        if (!err || !this.pending.delete(id)) return;
        clearTimeout(entry.timer);
        reject(new EngineCrashError(`The local OCR engine is not reachable (${err.message}).`));
      });
    });
  }

  /** Stops the process so the next job starts with fresh settings. */
  stop() {
    const child = this.child;
    this.child = null;
    child?.kill();
    this.failAll(new EngineCrashError('The local OCR engine was restarted with new settings.'));
  }
}
