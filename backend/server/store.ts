import fs from 'fs';
import path from 'path';
import crypto from 'crypto';
import type {
  ApiKeyRecord,
  ExaminationConfig,
  ExportJobRecord,
  JobEvent,
  LibraryBook,
  OcrDocument,
  OcrEngineSettings,
  StudentAnswerSheet,
  SubscriptionPlan,
  WorkspaceMode,
  StoredUser,
  AuthSession,
} from '../src/types/platform.ts';

const DATA_DIR = path.resolve(process.cwd(), '.data');
const UPLOADS_DIR = path.join(DATA_DIR, 'uploads');
const EXPORTS_DIR = path.join(DATA_DIR, 'exports');
const STORE_FILE = path.join(DATA_DIR, 'platform-store.json');

export interface PlatformStoreData {
  organization: {
    id: string;
    name: string;
    workspaceMode: WorkspaceMode;
    planId: string;
    billingCycle: 'monthly' | 'annual';
    pageQuota: number;
    pagesUsed: number;
  };
  documents: OcrDocument[];
  books: LibraryBook[];
  exams: ExaminationConfig[];
  answerSheets: StudentAnswerSheet[];
  exports: ExportJobRecord[];
  apiKeys: ApiKeyRecord[];
  users: StoredUser[];
  sessions: AuthSession[];
  ocrEngine: OcrEngineSettings;
}

export const SUBSCRIPTION_PLANS: SubscriptionPlan[] = [
  {
    id: 'general-free',
    category: 'General',
    name: 'Free',
    monthlyPriceInr: 0,
    annualPriceInr: 0,
    pageQuota: 50,
    features: ['50 OCR pages / month', 'Printed text recognition', 'TXT & JSON exports'],
  },
  {
    id: 'general-starter',
    category: 'General',
    name: 'Starter',
    monthlyPriceInr: 299,
    annualPriceInr: 2990,
    pageQuota: 1000,
    features: ['1,000 OCR pages / month', 'Multilingual script detection', 'PDF, DOCX & CSV exports'],
  },
  {
    id: 'general-pro',
    category: 'General',
    name: 'Professional',
    monthlyPriceInr: 999,
    annualPriceInr: 9990,
    pageQuota: 5000,
    features: ['5,000 OCR pages / month', 'Handwriting & equation OCR', 'Batch processing & XLSX/PPTX'],
  },
  {
    id: 'general-business',
    category: 'General',
    name: 'Business',
    monthlyPriceInr: 2999,
    annualPriceInr: 29990,
    pageQuota: 25000,
    features: ['25,000 OCR pages / month', 'REST API access & keys', 'Team workspace & analytics'],
  },
  {
    id: 'library-basic',
    category: 'Library',
    name: 'Library Basic',
    monthlyPriceInr: 1499,
    annualPriceInr: 14990,
    pageQuota: 10000,
    features: ['10,000 book pages / month', 'Chapter & metadata extraction', 'Full-text archive search'],
  },
  {
    id: 'library-pro',
    category: 'Library',
    name: 'Library Professional',
    monthlyPriceInr: 3999,
    annualPriceInr: 39990,
    pageQuota: 50000,
    features: ['50,000 book pages / month', 'Chapter-wise & ZIP archives', 'Multi-volume book indexing'],
  },
  {
    id: 'school-basic',
    category: 'School',
    name: 'School Basic',
    monthlyPriceInr: 2499,
    annualPriceInr: 24990,
    pageQuota: 15000,
    features: ['15,000 answer sheets / month', 'Handwritten answer extraction', 'Teacher verification portal'],
  },
  {
    id: 'school-pro',
    category: 'School',
    name: 'School Professional',
    monthlyPriceInr: 4999,
    annualPriceInr: 49990,
    pageQuota: 50000,
    features: ['50,000 answer sheets / month', 'AI rubric & step evaluation', 'Class marksheets & audit trail'],
  },
  {
    id: 'school-advanced',
    category: 'School',
    name: 'School Advanced',
    monthlyPriceInr: 9999,
    annualPriceInr: 99990,
    pageQuota: 150000,
    features: ['150,000 answer sheets / month', 'Multi-branch tenant isolation', 'Priority queue & API access'],
  },
];

function ensureDirs() {
  fs.mkdirSync(DATA_DIR, { recursive: true });
  fs.mkdirSync(UPLOADS_DIR, { recursive: true });
  fs.mkdirSync(EXPORTS_DIR, { recursive: true });
}

function createInitialStore(): PlatformStoreData {
  return {
    organization: {
      id: 'org_primary_01',
      name: 'Central Academic & Library Consortium',
      workspaceMode: 'general',
      planId: 'general-pro',
      billingCycle: 'monthly',
      pageQuota: 5000,
      pagesUsed: 0,
    },
    documents: [],
    books: [],
    exams: [
      {
        id: 'exam_sci_math_2026',
        academicYear: '2026-2027',
        examName: 'Mid-Term Assessment',
        className: 'Grade 10',
        section: 'A',
        subject: 'Physics & Mathematics',
        totalMaxMarks: 25,
        passingMarks: 10,
        createdAt: new Date().toISOString(),
        questions: [
          {
            id: 'q1',
            questionNumber: '1',
            section: 'Section A — Physics',
            prompt: "State Newton's Second Law of Motion and write its mathematical formula.",
            referenceAnswer:
              'The rate of change of momentum of a body is directly proportional to the applied unbalanced force and takes place in the direction in which the force acts. Mathematically, F = m * a (where F is net force, m is mass, and a is acceleration).',
            keyConcepts: ['rate of change of momentum', 'proportional to force', 'F = ma'],
            markingScheme: '3 marks for accurate statement mentioning momentum/proportionality; 2 marks for F = m * a and symbol definitions.',
            maxMarks: 5,
            partialCreditAllowed: true,
            negativeMarks: 0,
          },
          {
            id: 'q2',
            questionNumber: '2',
            section: 'Section B — Mathematics',
            prompt: 'Solve the quadratic equation x^2 - 5x + 6 = 0 and verify the roots.',
            referenceAnswer:
              'Factoring gives (x - 2)(x - 3) = 0, so x = 2 or x = 3. Verification: 2^2 - 5(2) + 6 = 0 and 3^2 - 5(3) + 6 = 0.',
            keyConcepts: ['factorization or quadratic formula', 'x = 2', 'x = 3', 'verification'],
            markingScheme: '4 marks for intermediate factorization/formula steps, 4 marks for both roots x=2 and x=3, 2 marks for verification.',
            maxMarks: 10,
            partialCreditAllowed: true,
            negativeMarks: 0,
          },
          {
            id: 'q3',
            questionNumber: '3',
            section: 'Section C — Chemistry',
            prompt: 'Explain the process of photosynthesis with a balanced chemical equation.',
            referenceAnswer:
              'Photosynthesis is the process by which green plants convert carbon dioxide and water into glucose and oxygen using sunlight and chlorophyll. Balanced equation: 6CO2 + 6H2O -> C6H12O6 + 6O2.',
            keyConcepts: ['chlorophyll', 'sunlight', 'carbon dioxide and water', 'glucose and oxygen', '6CO2 + 6H2O -> C6H12O6 + 6O2'],
            markingScheme: '5 marks for explanation mentioning chlorophyll, sunlight, reactants, and products; 5 marks for balanced chemical equation.',
            maxMarks: 10,
            partialCreditAllowed: true,
            negativeMarks: 0,
          },
        ],
      },
    ],
    answerSheets: [],
    exports: [],
    apiKeys: [
      {
        id: 'key_default_01',
        name: 'Default Workspace API Key',
        prefix: 'sk_live_scriptum_84a2',
        createdAt: new Date().toISOString(),
        requestsCount: 0,
        rateLimitPerMin: 120,
        active: true,
      },
    ],
    users: [],
    sessions: [],
    ocrEngine: { mode: 'auto', quality: 'balanced', liveEnabled: true },
  };
}

class PlatformStore {
  private data: PlatformStoreData;
  private sseSubscribers = new Map<string, Set<(event: JobEvent) => void>>();
  private cancelledJobs = new Set<string>();

  constructor() {
    ensureDirs();
    if (fs.existsSync(STORE_FILE)) {
      try {
        const raw = fs.readFileSync(STORE_FILE, 'utf8');
        const parsed = JSON.parse(raw) as Partial<PlatformStoreData>;
        const initial = createInitialStore();
        // Migrate older store files that predate newer collections (users, sessions).
        this.data = {
          ...initial,
          ...parsed,
          organization: { ...initial.organization, ...(parsed.organization || {}) },
          ocrEngine: { ...initial.ocrEngine, ...(parsed.ocrEngine || {}) },
        } as PlatformStoreData;
        this.data.users ??= [];
        this.data.sessions ??= [];
        this.failInterruptedJobs();
      } catch (err) {
        // Keep the unreadable file for recovery instead of silently overwriting the user's data.
        const backup = `${STORE_FILE}.corrupt-${Date.now()}`;
        fs.copyFileSync(STORE_FILE, backup);
        console.error(`platform-store.json could not be parsed; backed up to ${backup}`, err);
        this.data = createInitialStore();
        this.persist();
      }
    } else {
      this.data = createInitialStore();
      this.persist();
    }
  }

  /** Jobs run in memory, so whatever was running when the server stopped will never finish. */
  private failInterruptedJobs() {
    const finished = new Set(['COMPLETED', 'FAILED', 'CANCELLED']);
    const interrupted = this.data.documents.filter((d) => !finished.has(d.status));
    for (const doc of interrupted) {
      doc.status = 'FAILED';
      doc.progress = 0;
      doc.pages = [];
      doc.error = 'The server restarted while this document was being read. Please upload it again.';
    }
    if (interrupted.length > 0) this.persist();
  }

  get uploadsDir() {
    return UPLOADS_DIR;
  }

  get exportsDir() {
    return EXPORTS_DIR;
  }

  persist() {
    ensureDirs();
    // Write atomically so a crash mid-write cannot corrupt the store (which would reset all data).
    const tmp = `${STORE_FILE}.tmp`;
    fs.writeFileSync(tmp, JSON.stringify(this.data, null, 2), 'utf8');
    fs.renameSync(tmp, STORE_FILE);
  }

  getState(): PlatformStoreData {
    return this.data;
  }

  subscribeJob(jobId: string, listener: (event: JobEvent) => void) {
    if (!this.sseSubscribers.has(jobId)) {
      this.sseSubscribers.set(jobId, new Set());
    }
    this.sseSubscribers.get(jobId)!.add(listener);
    return () => {
      const set = this.sseSubscribers.get(jobId);
      if (set) {
        set.delete(listener);
        if (set.size === 0) this.sseSubscribers.delete(jobId);
      }
    };
  }

  emitJobEvent(event: JobEvent) {
    const set = this.sseSubscribers.get(event.jobId);
    if (set) {
      for (const listener of set) {
        listener(event);
      }
    }
  }

  cancelJob(jobId: string) {
    this.cancelledJobs.add(jobId);
    const doc = this.data.documents.find((d) => d.id === jobId);
    if (doc && doc.status !== 'COMPLETED' && doc.status !== 'FAILED') {
      doc.status = 'CANCELLED';
      doc.updatedAt = new Date().toISOString();
      this.persist();
      this.emitJobEvent({
        jobId,
        documentId: doc.id,
        stage: 'CANCELLED',
        progress: doc.progress,
        message: 'Processing cancelled by user.',
        timestamp: new Date().toISOString(),
      });
    }
  }

  isCancelled(jobId: string): boolean {
    return this.cancelledJobs.has(jobId);
  }

  generateId(prefix: string): string {
    return `${prefix}_${crypto.randomBytes(6).toString('hex')}`;
  }
}

export const store = new PlatformStore();
