import 'dotenv/config';
import express from 'express';
import fs from 'fs';
import path from 'path';
import multer from 'multer';
import crypto from 'crypto';
import { createServer as createViteServer } from 'vite';
import { store, SUBSCRIPTION_PLANS } from './server/store.ts';
import { isCloudConfigured, type OcrInferenceOutput } from './server/ocrEngine.ts';
import { BusyError } from './server/ocr/limiter.ts';
import { isPdfFile, ocrManager } from './server/ocr/manager.ts';
import {
  generateAndValidateExport,
  generateLibraryArchiveZip,
  getExportFilePath,
  normalizeExportSettings,
} from './server/exportEngine.ts';
import {
  attachUser,
  blockGuests,
  extractToken,
  GUEST_TTL_MS,
  isGuest,
  revokeAllTokensForUser,
  hashPassword,
  issueToken,
  rateLimit,
  requireAuthUnlessPublic,
  requireRole,
  revokeToken,
  toPublicUser,
  verifyPassword,
  type AuthedRequest,
} from './server/auth.ts';
import type {
  DocumentPageResult,
  ExaminationConfig,
  ExportSettings,
  JobEvent,
  JobStage,
  OcrDocument,
  PlatformOverviewStats,
  StudentAnswerSheet,
  UserRole,
  WorkspaceMode,
} from './src/types/platform.ts';

const app = express();
app.use(express.json({ limit: '50mb' }));
app.use(express.urlencoded({ extended: true, limit: '50mb' }));
app.set('trust proxy', process.env.TRUST_PROXY === 'true');
app.use(attachUser);
app.use(requireAuthUnlessPublic);
// Features that need a full account.
app.use(['/api/v1/library', '/api/v1/exams', '/api/v1/organization', '/api/v1/api-keys', '/api/v1/users'], blockGuests);

const upload = multer({
  storage: multer.memoryStorage(),
  limits: { fileSize: 30 * 1024 * 1024, files: 50 },
});

const SUPPORTED_EXTENSIONS = new Set([
  'pdf',
  'jpg',
  'jpeg',
  'png',
  'webp',
  'tiff',
  'bmp',
  'heic',
  'doc',
  'docx',
  'xls',
  'xlsx',
  'ppt',
  'pptx',
  'txt',
  'csv',
]);

/** Multer decodes multipart filenames as latin1; re-decode as UTF-8 so Telugu/Hindi/CJK names survive. */
function decodeUploadName(name: string): string {
  try {
    const decoded = Buffer.from(name, 'latin1').toString('utf8');
    return decoded.includes('\uFFFD') ? name : decoded;
  } catch {
    return name;
  }
}

function saveUploadedAsset(fileName: string, buffer: Buffer): string {
  const safeName = `${Date.now()}_${crypto.randomBytes(4).toString('hex')}_${fileName.replace(/[^a-zA-Z0-9._-]/g, '_')}`;
  const fullPath = path.join(store.uploadsDir, safeName);
  fs.writeFileSync(fullPath, buffer);
  return `/api/v1/uploads/${safeName}`;
}

interface UploadPart {
  buffer: Buffer;
  fileName: string;
  mimeType: string;
  imageUrl?: string;
  /** Pages in this file. More than one only for PDFs. */
  pageCount: number;
}

const MAX_PDF_PAGES = Math.max(1, Number(process.env.OCR_MAX_PDF_PAGES) || 300);

/** Counts pages up front so quotas cover every page of a PDF. Throws a user-facing message for bad files. */
async function countUploadPages(file: { buffer: Buffer; mimeType: string; fileName: string }): Promise<number> {
  if (!isPdfFile(file)) return 1;
  const pages = await ocrManager.countPages(file).catch(() => {
    throw new UploadError(`"${file.fileName}" could not be opened. It may be damaged or password protected.`);
  });
  if (pages > MAX_PDF_PAGES) {
    throw new UploadError(`"${file.fileName}" has ${pages} pages. The limit is ${MAX_PDF_PAGES} pages per PDF.`);
  }
  return pages;
}

class UploadError extends Error {}

function isTerminal(stage: JobStage) {
  return stage === 'COMPLETED' || stage === 'FAILED' || stage === 'CANCELLED';
}

function quotaRemaining(): number {
  const org = store.getState().organization;
  return Math.max(0, org.pageQuota - org.pagesUsed);
}

// ---- Guest mode ----
// Guests can scan, run OCR, edit and export their OWN documents without registering.
// Their documents are invisible to everyone else (and vice versa), they get a small page
// allowance, and the account plus its data is deleted when the guest signs out or 7 days pass.
const GUEST_PAGE_LIMIT = Math.max(0, Number(process.env.GUEST_PAGE_LIMIT ?? 10) || 0);

function guestIds(): Set<string> {
  return new Set(store.getState().users.filter((u) => u.role === 'guest').map((u) => u.id));
}

function canSeeDoc(req: AuthedRequest, doc: OcrDocument, guests: Set<string> = guestIds()): boolean {
  if (isGuest(req)) return doc.ownerId === req.user!.id;
  return !doc.ownerId || !guests.has(doc.ownerId);
}

function visibleDocs(req: AuthedRequest): OcrDocument[] {
  const guests = guestIds();
  return store.getState().documents.filter((d) => canSeeDoc(req, d, guests));
}

/** Finds a document the caller may access. Documents of other guests look like they do not exist. */
function findDocFor(req: AuthedRequest, docId: string): OcrDocument | undefined {
  const doc = store.getState().documents.find((d) => d.id === docId);
  return doc && canSeeDoc(req, doc) ? doc : undefined;
}

function guestUsage(req: AuthedRequest) {
  if (!isGuest(req)) return undefined;
  const user = store.getState().users.find((u) => u.id === req.user!.id);
  const used = user?.guestPagesUsed || 0;
  const session = store.getState().sessions.find((x) => x.userId === req.user!.id);
  return { pageLimit: GUEST_PAGE_LIMIT, pagesUsed: used, pagesRemaining: Math.max(0, GUEST_PAGE_LIMIT - used), expiresAt: session?.expiresAt };
}

/** Returns an error message if the caller cannot process `pages` more pages, else null. */
function pageQuotaError(req: AuthedRequest, pages: number): string | null {
  const usage = guestUsage(req);
  if (usage && usage.pagesRemaining < pages) {
    return `Guest mode allows ${usage.pageLimit} pages (${usage.pagesUsed} used). Create a free account to keep scanning.`;
  }
  if (quotaRemaining() < pages) {
    const org = store.getState().organization;
    return `Monthly page quota reached (${org.pagesUsed}/${org.pageQuota} pages used). Upgrade your plan in Subscription settings.`;
  }
  return null;
}

function chargeGuestPages(req: AuthedRequest, pages: number) {
  if (!isGuest(req)) return;
  const user = store.getState().users.find((u) => u.id === req.user!.id);
  if (user) user.guestPagesUsed = (user.guestPagesUsed || 0) + pages;
}

/** Deletes a guest account with all of its documents, exports and stored files. */
function deleteGuestAccount(userId: string) {
  const state = store.getState();
  const user = state.users.find((u) => u.id === userId);
  if (!user || user.role !== 'guest') return;
  const docIds = new Set(state.documents.filter((d) => d.ownerId === userId).map((d) => d.id));
  for (const doc of state.documents) {
    if (!docIds.has(doc.id)) continue;
    store.cancelJob(doc.id);
    for (const page of doc.pages) {
      const m = page.imageUrl?.match(/\/api\/v1\/uploads\/([^/?#]+)$/);
      if (m) fs.rmSync(path.join(store.uploadsDir, path.basename(m[1])), { force: true });
    }
  }
  for (const job of state.exports.filter((e) => docIds.has(e.documentId))) {
    fs.rmSync(getExportFilePath(job.id, job.format), { force: true });
  }
  state.exports = state.exports.filter((e) => !docIds.has(e.documentId));
  state.books = state.books.filter((b) => !docIds.has(b.documentId));
  state.documents = state.documents.filter((d) => !docIds.has(d.id));
  state.users = state.users.filter((u) => u.id !== userId);
  revokeAllTokensForUser(userId);
  store.persist();
}

function pruneExpiredGuests() {
  const state = store.getState();
  const now = Date.now();
  const live = new Set(state.sessions.filter((x) => Date.parse(x.expiresAt) > now).map((x) => x.userId));
  state.users
    .filter((u) => u.role === 'guest' && !live.has(u.id) && now - Date.parse(u.createdAt) > 60 * 60 * 1000)
    .map((u) => u.id)
    .forEach(deleteGuestAccount);
}
pruneExpiredGuests();
setInterval(pruneExpiredGuests, 60 * 60 * 1000).unref();

/**
 * Runs OCR for every page of a document sequentially, emitting real progress events.
 * A document can be one file (image/PDF/office) or several captured page images from the mobile scanner.
 */
async function processOcrDocumentAsync(params: {
  docId: string;
  parts: UploadPart[];
  ocrProfile: string;
  mode: WorkspaceMode;
  languageHints?: string[];
}) {
  const { docId, parts, ocrProfile, mode, languageHints } = params;

  const emitStage = (stage: JobStage, progress: number, message: string, error?: string, page?: JobEvent['page']) => {
    const doc = store.getState().documents.find((d) => d.id === docId);
    if (!doc) return;
    if (store.isCancelled(docId) && stage !== 'CANCELLED') return;
    doc.status = stage;
    doc.progress = progress;
    doc.updatedAt = new Date().toISOString();
    doc.error = error;
    store.persist();
    store.emitJobEvent({
      jobId: docId,
      documentId: docId,
      stage,
      progress,
      message,
      timestamp: new Date().toISOString(),
      error,
      page,
    });
  };

  try {
    if (store.isCancelled(docId)) return;
    emitStage('VALIDATING', 8, 'Validating file headers and formats...');

    for (const part of parts) {
      const ext = part.fileName.split('.').pop()?.toLowerCase() || '';
      if (!SUPPORTED_EXTENSIONS.has(ext) && !part.mimeType.startsWith('image/')) {
        throw new Error(`Unsupported file format (.${ext}) in "${part.fileName}".`);
      }
      if (part.buffer.length === 0) {
        throw new Error(`"${part.fileName}" is empty.`);
      }
    }

    if (store.isCancelled(docId)) return;
    emitStage('PREPROCESSING', 14, `Preparing ${parts.length} page(s) for recognition...`);

    const results: OcrInferenceOutput[] = [];
    const billablePages = parts.reduce((a, p) => a + p.pageCount, 0);
    const span = 74; // progress 14 -> 88 across pages
    const progressAt = (done: number) => 14 + Math.round(span * Math.min(1, done / billablePages));
    const readingMessage = (done: number) =>
      billablePages > 1
        ? `Reading page ${Math.min(done + 1, billablePages)} of ${billablePages}...`
        : 'Detecting languages and recognizing text, tables and equations...';

    emitStage('TEXT_RECOGNITION', progressAt(0), readingMessage(0));
    for (const part of parts) {
      if (store.isCancelled(docId)) return;
      const firstPage = results.length + 1;
      let read = 0;
      const outputs = await ocrManager.recognize(
        {
          buffer: part.buffer,
          mimeType: part.mimeType,
          fileName: part.fileName,
          ocrProfile,
          mode,
          imageUrl: part.imageUrl,
          pageNumber: firstPage,
          languageHints,
        },
        ({ page }) => {
          read += 1;
          const done = results.length + read;
          emitStage('TEXT_RECOGNITION', progressAt(done), readingMessage(done), undefined, {
            pageNumber: page.pageNumber,
            totalPages: billablePages,
            text: page.rawText,
            confidence: page.averageConfidence,
            engine: page.engine,
          });
        },
      );
      results.push(...outputs);
    }
    const pages: DocumentPageResult[] = results.map((r) => r.page);

    if (store.isCancelled(docId)) return;
    emitStage('DOCUMENT_UNDERSTANDING', 90, 'Reconstructing reading order and document structure...');

    const doc = store.getState().documents.find((d) => d.id === docId);
    if (!doc) return;

    const langCounts = new Map<string, number>();
    results.forEach((r) => langCounts.set(r.primaryLanguage, (langCounts.get(r.primaryLanguage) || 0) + 1));
    const primaryLanguage = [...langCounts.entries()].sort((a, b) => b[1] - a[1])[0]?.[0] || 'Unknown';

    doc.pages = pages;
    doc.totalPages = pages.length;
    doc.primaryLanguage = primaryLanguage;
    doc.scriptsDetected = Array.from(new Set(results.flatMap((r) => r.scriptsDetected)));
    doc.averageConfidence = results.reduce((a, r) => a + r.averageConfidence, 0) / Math.max(1, results.length);
    doc.handwritingPercentage = results.reduce((a, r) => a + r.handwritingPercentage, 0) / Math.max(1, results.length);
    doc.summary = results.map((r) => r.summary).filter(Boolean).join(' ');
    const bookMetadata = results.find((r) => r.bookMetadata)?.bookMetadata;
    if (bookMetadata) doc.bookMetadata = bookMetadata;

    store.getState().organization.pagesUsed += Math.max(pages.length, billablePages);

    if (mode === 'library') {
      const existingBook = store.getState().books.find((b) => b.documentId === doc.id);
      if (!existingBook) {
        store.getState().books.unshift({
          id: store.generateId('book'),
          documentId: doc.id,
          title: bookMetadata?.title || doc.fileName.replace(/\.[^/.]+$/, ''),
          author: bookMetadata?.author || 'Unattributed / Pending Metadata',
          publisher: bookMetadata?.publisher || 'Unspecified',
          edition: bookMetadata?.edition || '1st',
          publicationYear: bookMetadata?.publicationYear || 'Unknown',
          isbn: bookMetadata?.isbn || '—',
          language: primaryLanguage,
          totalPages: doc.totalPages,
          chapters: bookMetadata?.chapters?.length ? bookMetadata.chapters : [{ title: 'Section 1', startPage: 1, level: 1 }],
          createdAt: new Date().toISOString(),
          qualityIndicator:
            doc.averageConfidence >= 0.88 ? 'High' : doc.averageConfidence >= 0.72 ? 'Moderate' : 'Manual Review Recommended',
        });
      }
    }

    emitStage('COMPLETED', 100, `OCR completed for ${pages.length} page(s).`);
  } catch (err) {
    const message = err instanceof Error ? err.message : 'OCR processing failed.';
    emitStage('FAILED', 0, message, message);
  }
}

function newDocumentRecord(params: {
  fileName: string;
  fileSize: number;
  mimeType: string;
  mode: WorkspaceMode;
  ocrProfile: OcrDocument['ocrProfile'];
  totalPages: number;
  ownerId?: string;
}): OcrDocument {
  const now = new Date().toISOString();
  return {
    id: store.generateId('doc'),
    tenantId: store.getState().organization.id,
    ownerId: params.ownerId,
    fileName: params.fileName,
    fileSize: params.fileSize,
    mimeType: params.mimeType,
    sourceFormat: params.fileName.split('.').pop()?.toUpperCase() || 'FILE',
    mode: params.mode,
    ocrProfile: params.ocrProfile,
    createdAt: now,
    updatedAt: now,
    status: 'UPLOADED',
    progress: 5,
    totalPages: params.totalPages,
    primaryLanguage: 'Detecting...',
    scriptsDetected: [],
    averageConfidence: 0,
    handwritingPercentage: 0,
    pages: [],
  };
}

const OCR_PROFILES = new Set(['auto', 'printed', 'handwriting', 'mixed', 'table', 'book', 'exam']);
const WORKSPACE_MODES = new Set(['general', 'library', 'school']);

function readProfileAndMode(body: Record<string, unknown> | undefined) {
  const profileRaw = String(body?.ocrProfile || 'auto');
  const modeRaw = String(body?.mode || store.getState().organization.workspaceMode || 'general');
  const ocrProfile = (OCR_PROFILES.has(profileRaw) ? profileRaw : 'auto') as OcrDocument['ocrProfile'];
  const mode = (WORKSPACE_MODES.has(modeRaw) ? modeRaw : 'general') as WorkspaceMode;
  const languageHints = String(body?.languageHints || '')
    .split(',')
    .map((s) => s.trim())
    .filter((s) => s && s.length <= 40)
    .slice(0, 10);
  return { ocrProfile, mode, languageHints };
}

// Authentication
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

app.post('/api/v1/auth/register', rateLimit(10, 15 * 60 * 1000), (req, res) => {
  const name = String(req.body?.name || '').trim();
  const email = String(req.body?.email || '').trim().toLowerCase();
  const password = String(req.body?.password || '');
  if (!name || name.length > 120) {
    res.status(400).json({ error: 'Please enter your name.' });
    return;
  }
  if (!EMAIL_RE.test(email)) {
    res.status(400).json({ error: 'Please enter a valid email address.' });
    return;
  }
  if (password.length < 8 || password.length > 256) {
    res.status(400).json({ error: 'Password must be at least 8 characters.' });
    return;
  }
  const state = store.getState();
  if (state.users.some((u) => u.email === email)) {
    res.status(409).json({ error: 'An account with this email already exists. Sign in instead.' });
    return;
  }
  // The first account on a fresh server becomes the workspace admin. Everyone else starts as a
  // member; an admin must explicitly grant the teacher role before they can approve marks.
  const role: UserRole = state.users.filter((u) => u.role !== 'guest').length === 0 ? 'admin' : 'member';
  const user = {
    id: store.generateId('usr'),
    email,
    name,
    role,
    createdAt: new Date().toISOString(),
    passwordHash: hashPassword(password),
  };
  state.users.push(user);
  store.persist();
  const session = issueToken(user.id);
  res.status(201).json({ ...session, user: toPublicUser(user) });
});

app.post('/api/v1/auth/login', rateLimit(10, 15 * 60 * 1000), (req, res) => {
  const email = String(req.body?.email || '').trim().toLowerCase();
  const password = String(req.body?.password || '');
  const user = store.getState().users.find((u) => u.email === email && u.role !== 'guest');
  if (!user?.passwordHash || !verifyPassword(password, user.passwordHash)) {
    res.status(401).json({ error: 'Incorrect email or password.' });
    return;
  }
  const session = issueToken(user.id);
  res.json({ ...session, user: toPublicUser(user) });
});

// Guest mode: a real, server-side account with no email/password, private data and a small page allowance.
app.post('/api/v1/auth/guest', rateLimit(5, 60 * 60 * 1000), (_req, res) => {
  // Guest access is opt-in on the server.
  if (process.env.ENABLE_GUEST_ACCESS !== 'true') {
    res.status(403).json({ error: 'Guest access is disabled on this server. Please create an account.' });
    return;
  }
  const state = store.getState();
  const id = store.generateId('guest');
  const user = {
    id,
    email: `${id}@guest.invalid`,
    name: 'Guest',
    role: 'guest' as UserRole,
    createdAt: new Date().toISOString(),
    passwordHash: '',
    guestPagesUsed: 0,
  };
  state.users.push(user);
  store.persist();
  const session = issueToken(id, GUEST_TTL_MS);
  res.status(201).json({
    ...session,
    user: toPublicUser(user),
    guest: { pageLimit: GUEST_PAGE_LIMIT, pagesUsed: 0, pagesRemaining: GUEST_PAGE_LIMIT, expiresAt: session.expiresAt },
  });
});

// Turns the current guest into a full account. All documents scanned as a guest are kept.
app.post('/api/v1/auth/guest/upgrade', rateLimit(10, 15 * 60 * 1000), (req: AuthedRequest, res) => {
  if (!isGuest(req)) {
    res.status(400).json({ error: 'Only a guest session can be upgraded.' });
    return;
  }
  const name = String(req.body?.name || '').trim();
  const email = String(req.body?.email || '').trim().toLowerCase();
  const password = String(req.body?.password || '');
  if (!name || name.length > 120) {
    res.status(400).json({ error: 'Please enter your name.' });
    return;
  }
  if (!EMAIL_RE.test(email)) {
    res.status(400).json({ error: 'Please enter a valid email address.' });
    return;
  }
  if (password.length < 8 || password.length > 256) {
    res.status(400).json({ error: 'Password must be at least 8 characters.' });
    return;
  }
  const state = store.getState();
  if (state.users.some((u) => u.email === email)) {
    res.status(409).json({ error: 'An account with this email already exists. Sign in instead.' });
    return;
  }
  const user = state.users.find((u) => u.id === req.user!.id);
  if (!user) {
    res.status(401).json({ error: 'Guest session expired.' });
    return;
  }
  const firstRealAccount = state.users.filter((u) => u.role !== 'guest').length === 0;
  user.name = name;
  user.email = email;
  user.passwordHash = hashPassword(password);
  user.role = firstRealAccount ? 'admin' : 'member';
  delete user.guestPagesUsed;
  // Replace the short guest session with a normal one.
  revokeAllTokensForUser(user.id);
  const session = issueToken(user.id);
  res.json({ ...session, user: toPublicUser(user) });
});

app.get('/api/v1/auth/me', (req: AuthedRequest, res) => {
  if (!req.user) {
    res.status(401).json({ error: 'Not signed in.' });
    return;
  }
  res.json({ user: req.user, guest: guestUsage(req) });
});

app.post('/api/v1/auth/logout', (req: AuthedRequest, res) => {
  const token = extractToken(req);
  if (isGuest(req)) {
    // Guest data only exists for this session; signing out discards it.
    deleteGuestAccount(req.user!.id);
    res.json({ ok: true, guestDataDeleted: true });
    return;
  }
  if (token) revokeToken(token);
  res.json({ ok: true });
});

app.get('/api/v1/users', requireRole('admin'), (_req, res) => {
  res.json({ users: store.getState().users.map(toPublicUser) });
});

app.patch('/api/v1/users/:userId/role', requireRole('admin'), (req: AuthedRequest, res) => {
  const role = String(req.body?.role || '') as UserRole;
  if (!['admin', 'teacher', 'member'].includes(role)) {
    res.status(400).json({ error: 'Role must be admin, teacher, or member.' });
    return;
  }
  const state = store.getState();
  const user = state.users.find((u) => u.id === req.params.userId);
  if (user?.role === 'guest') {
    res.status(409).json({ error: 'Guest accounts cannot be given a role. The guest must create an account first.' });
    return;
  }
  if (!user) {
    res.status(404).json({ error: 'User not found' });
    return;
  }
  if (user.role === 'admin' && role !== 'admin' && state.users.filter((u) => u.role === 'admin').length === 1) {
    res.status(400).json({ error: 'The workspace must keep at least one admin.' });
    return;
  }
  user.role = role;
  store.persist();
  res.json({ user: toPublicUser(user) });
});

// Serve uploaded source previews securely
app.get('/api/v1/uploads/:filename', (req, res) => {
  const safeFile = path.basename(req.params.filename);
  const target = path.join(store.uploadsDir, safeFile);
  if (!fs.existsSync(target)) {
    res.status(404).json({ error: 'File not found' });
    return;
  }
  res.sendFile(target);
});

// Health & Platform Overview
app.get('/api/v1/health', (_req, res) => {
  res.json({
    status: 'ok',
    geminiConfigured: isCloudConfigured(),
    ocrReady: ocrManager.status().ready,
    timestamp: new Date().toISOString(),
  });
});

app.get('/api/v1/overview', (req: AuthedRequest, res) => {
  const state = store.getState();
  const guest = isGuest(req);
  const docs = visibleDocs(req);
  const docIds = new Set(docs.map((d) => d.id));
  const exportsVisible = state.exports.filter((e) => docIds.has(e.documentId));
  const completedDocs = docs.filter((d) => d.status === 'COMPLETED');
  const failedDocs = docs.filter((d) => d.status === 'FAILED');
  const activeQueue = docs.filter(
    (d) => d.status !== 'COMPLETED' && d.status !== 'FAILED' && d.status !== 'CANCELLED',
  );

  const totalPages = completedDocs.reduce((acc, d) => acc + d.totalPages, 0);
  const avgConfidence =
    completedDocs.length > 0
      ? completedDocs.reduce((acc, d) => acc + d.averageConfidence, 0) / completedDocs.length
      : 0;
  const storageUsedBytes = docs.reduce((acc, d) => acc + d.fileSize, 0);

  const langCounts = new Map<string, number>();
  completedDocs.forEach((d) => {
    const lang = d.primaryLanguage || 'English';
    langCounts.set(lang, (langCounts.get(lang) || 0) + d.totalPages);
  });

  const languageDistribution = Array.from(langCounts.entries()).map(([language, pages]) => ({
    language,
    pages,
    percentage: totalPages > 0 ? Math.round((pages / totalPages) * 100) : 0,
  }));

  const overview: PlatformOverviewStats = {
    totalDocuments: docs.length,
    totalPages,
    completedJobs: completedDocs.length,
    failedJobs: failedDocs.length,
    activeQueueCount: activeQueue.length,
    averageConfidence: avgConfidence,
    totalBooksDigitized: guest ? 0 : state.books.length,
    totalAnswerSheets: guest ? 0 : state.answerSheets.length,
    approvedResultsCount: guest ? 0 : state.answerSheets.filter((s) => s.approvalStatus === 'TEACHER_APPROVED').length,
    totalExports: exportsVisible.length,
    storageUsedBytes,
    quotaLimitPages: guest ? GUEST_PAGE_LIMIT : state.organization.pageQuota,
    languageDistribution,
  };

  res.json({
    overview,
    organization: state.organization,
    plans: SUBSCRIPTION_PLANS,
    guest: guestUsage(req),
  });
});

app.patch('/api/v1/organization', requireRole('admin'), (req, res) => {
  const { workspaceMode, name, planId, billingCycle } = req.body as {
    workspaceMode?: WorkspaceMode;
    name?: string;
    planId?: string;
    billingCycle?: 'monthly' | 'annual';
  };
  const org = store.getState().organization;
  if (workspaceMode) org.workspaceMode = workspaceMode;
  if (name) org.name = name;
  if (billingCycle) org.billingCycle = billingCycle;
  if (planId) {
    const plan = SUBSCRIPTION_PLANS.find((p) => p.id === planId);
    if (plan) {
      org.planId = plan.id;
      org.pageQuota = plan.pageQuota;
    }
  }
  store.persist();
  res.json({ organization: org });
});

// Documents & OCR endpoints
app.get('/api/v1/documents', (req: AuthedRequest, res) => {
  res.json({ documents: visibleDocs(req) });
});

app.get('/api/v1/jobs/:jobId', (req: AuthedRequest, res) => {
  const doc = findDocFor(req, req.params.jobId);
  if (!doc) {
    res.status(404).json({ error: 'Job not found' });
    return;
  }
  res.json({ job: doc });
});

app.get('/api/v1/results/:jobId', (req: AuthedRequest, res) => {
  const doc = findDocFor(req, req.params.jobId);
  if (!doc) {
    res.status(404).json({ error: 'Result not found' });
    return;
  }
  res.json({ document: doc });
});

// SSE Real-time progress stream
app.get('/api/v1/jobs/:jobId/stream', (req: AuthedRequest, res) => {
  const jobId = req.params.jobId;
  const existing = findDocFor(req, jobId);
  if (!existing) {
    res.status(404).json({ error: 'Job not found' });
    return;
  }
  res.setHeader('Content-Type', 'text/event-stream');
  res.setHeader('Cache-Control', 'no-cache');
  res.setHeader('Connection', 'keep-alive');
  res.setHeader('X-Accel-Buffering', 'no');
  res.flushHeaders();

  const send = (payload: object) => res.write(`data: ${JSON.stringify(payload)}\n\n`);
  send({
    jobId,
    documentId: existing.id,
    stage: existing.status,
    progress: existing.progress,
    message: existing.error || `Current stage: ${existing.status}`,
    timestamp: existing.updatedAt,
    error: existing.error,
  });
  if (isTerminal(existing.status)) {
    res.end();
    return;
  }

  // Heartbeat keeps mobile/proxy connections from timing out during long model calls.
  const heartbeat = setInterval(() => res.write(': keep-alive\n\n'), 15000);
  const unsubscribe = store.subscribeJob(jobId, (event) => {
    send(event);
    if (isTerminal(event.stage)) {
      cleanup();
      res.end();
    }
  });
  const cleanup = () => {
    clearInterval(heartbeat);
    unsubscribe();
  };
  req.on('close', cleanup);
});

app.post('/api/v1/jobs/:jobId/cancel', (req: AuthedRequest, res) => {
  if (!findDocFor(req, req.params.jobId)) {
    res.status(404).json({ error: 'Job not found' });
    return;
  }
  store.cancelJob(req.params.jobId);
  res.json({ status: 'CANCELLED', jobId: req.params.jobId });
});

/**
 * Single-document OCR.
 * - multipart "file": one image / PDF / office / text file
 * - multipart "pages": several page images captured by the mobile scanner, combined into ONE document
 * - JSON { base64, fileName, mimeType }: legacy browser upload
 */
app.post(
  '/api/v1/ocr/extract',
  upload.fields([
    { name: 'file', maxCount: 1 },
    { name: 'pages', maxCount: 50 },
  ]),
  async (req, res) => {
    try {
      const files = (req.files || {}) as Record<string, Express.Multer.File[] | undefined>;
      const received: Array<Omit<UploadPart, 'pageCount'>> = [];

      const single = files.file?.[0];
      const pageFiles = files.pages || [];
      if (single) {
        received.push({ buffer: single.buffer, fileName: decodeUploadName(single.originalname), mimeType: single.mimetype });
      } else if (pageFiles.length > 0) {
        pageFiles.forEach((f) =>
          received.push({ buffer: f.buffer, fileName: decodeUploadName(f.originalname), mimeType: f.mimetype }),
        );
      } else if (req.body?.base64 && req.body?.fileName) {
        const cleanBase64 = String(req.body.base64).replace(/^data:[^;]+;base64,/, '');
        received.push({
          buffer: Buffer.from(cleanBase64, 'base64'),
          fileName: String(req.body.fileName),
          mimeType: String(req.body.mimeType || 'image/png'),
        });
      } else {
        res.status(400).json({ error: 'Provide a multipart "file", multipart "pages", or a base64 payload.' });
        return;
      }

      const parts: UploadPart[] = [];
      for (const file of received) parts.push({ ...file, pageCount: await countUploadPages(file) });
      const totalPages = parts.reduce((a, p) => a + p.pageCount, 0);

      const quotaMsg = pageQuotaError(req as AuthedRequest, totalPages);
      if (quotaMsg) {
        res.status(402).json({ error: quotaMsg, code: isGuest(req as AuthedRequest) ? 'GUEST_LIMIT' : 'QUOTA' });
        return;
      }
      chargeGuestPages(req as AuthedRequest, totalPages);

      parts.forEach((p) => {
        if (p.mimeType.startsWith('image/') || p.mimeType === 'application/pdf') {
          p.imageUrl = saveUploadedAsset(p.fileName, p.buffer);
        }
      });

      const { ocrProfile, mode, languageHints } = readProfileAndMode(req.body);
      const asyncMode = req.body?.async === 'true' || req.body?.async === true;
      const title = String(req.body?.title || '').trim();
      const fileName = parts.length > 1 ? `${title || `Scan_${new Date().toISOString().slice(0, 10)}`}.pdf` : parts[0].fileName;
      const newDoc = newDocumentRecord({
        fileName: parts.length > 1 ? fileName : title ? `${title}.${parts[0].fileName.split('.').pop()}` : fileName,
        fileSize: parts.reduce((a, p) => a + p.buffer.length, 0),
        mimeType: parts.length > 1 ? 'application/x-scriptum-multipage' : parts[0].mimeType,
        mode,
        ocrProfile,
        totalPages,
        ownerId: (req as AuthedRequest).user?.id,
      });

      store.getState().documents.unshift(newDoc);
      store.persist();

      if (asyncMode) {
        void processOcrDocumentAsync({ docId: newDoc.id, parts, ocrProfile, mode, languageHints });
        res.status(202).json({ jobId: newDoc.id, document: newDoc });
        return;
      }

      await processOcrDocumentAsync({ docId: newDoc.id, parts, ocrProfile, mode, languageHints });
      const updated = store.getState().documents.find((d) => d.id === newDoc.id);
      res.json({ jobId: newDoc.id, document: updated });
    } catch (err) {
      if (err instanceof UploadError) {
        res.status(400).json({ error: err.message });
        return;
      }
      res.status(500).json({ error: err instanceof Error ? err.message : 'OCR request failed' });
    }
  },
);

// Batch upload: every file becomes its own document/job.
app.post('/api/v1/ocr/batch', upload.array('files', 20), async (req: AuthedRequest, res) => {
  const files = req.files as Express.Multer.File[] | undefined;
  if (!files || files.length === 0) {
    res.status(400).json({ error: 'No files uploaded.' });
    return;
  }
  const parts: UploadPart[] = [];
  try {
    for (const file of files) {
      const part = { buffer: file.buffer, fileName: decodeUploadName(file.originalname), mimeType: file.mimetype };
      parts.push({ ...part, pageCount: await countUploadPages(part) });
    }
  } catch (err) {
    res.status(400).json({ error: err instanceof Error ? err.message : 'The files could not be read.' });
    return;
  }
  const totalPages = parts.reduce((a, p) => a + p.pageCount, 0);
  const quotaMsg = pageQuotaError(req, totalPages);
  if (quotaMsg) {
    res.status(402).json({ error: `Batch needs ${totalPages} pages. ${quotaMsg}`, code: isGuest(req) ? 'GUEST_LIMIT' : 'QUOTA' });
    return;
  }
  chargeGuestPages(req, totalPages);

  const { ocrProfile, mode, languageHints } = readProfileAndMode(req.body);
  const jobs: Array<{ doc: OcrDocument; part: UploadPart }> = [];

  for (const part of parts) {
    const { fileName, mimeType, buffer } = part;
    if (mimeType.startsWith('image/') || mimeType === 'application/pdf') {
      part.imageUrl = saveUploadedAsset(fileName, buffer);
    }
    const doc = newDocumentRecord({ fileName, fileSize: buffer.length, mimeType, mode, ocrProfile, totalPages: part.pageCount, ownerId: req.user?.id });
    store.getState().documents.unshift(doc);
    jobs.push({ doc, part });
  }
  store.persist();

  // Process sequentially in the background to avoid hammering the model with parallel requests.
  void (async () => {
    for (const job of jobs) {
      await processOcrDocumentAsync({ docId: job.doc.id, parts: [job.part], ocrProfile, mode, languageHints });
    }
  })();

  const createdJobs = jobs.map((j) => j.doc);
  res.status(202).json({ jobs: createdJobs });
});

// Update recognized text (manual teacher/editor correction)
app.patch('/api/v1/documents/:docId/pages/:pageNumber', (req: AuthedRequest, res) => {
  const doc = findDocFor(req, req.params.docId);
  if (!doc) {
    res.status(404).json({ error: 'Document not found' });
    return;
  }
  const pageNum = Number(req.params.pageNumber);
  const page = doc.pages.find((p) => p.pageNumber === pageNum);
  if (!page) {
    res.status(404).json({ error: 'Page not found' });
    return;
  }
  if (typeof req.body?.rawText === 'string') {
    page.rawText = req.body.rawText;
    page.markdownText = req.body.rawText;
  }
  if (Array.isArray(req.body?.regions)) {
    page.regions = req.body.regions;
  }
  doc.updatedAt = new Date().toISOString();
  store.persist();
  res.json({ document: doc });
});

app.delete('/api/v1/documents/:docId', (req: AuthedRequest, res) => {
  if (!findDocFor(req, req.params.docId)) {
    res.status(404).json({ error: 'Document not found' });
    return;
  }
  store.cancelJob(req.params.docId);
  const state = store.getState();
  state.documents = state.documents.filter((d) => d.id !== req.params.docId);
  state.books = state.books.filter((b) => b.documentId !== req.params.docId);
  store.persist();
  res.json({ deleted: true });
});

// ---- Live OCR ----
// The camera sends a frame, gets its text back, and nothing is stored or charged.
const liveRequests = new Map<string, number[]>();
const LIVE_LIMIT_PER_MINUTE = { user: 180, guest: 60 };

function liveLimitReached(req: AuthedRequest): boolean {
  const key = req.user?.id ?? req.ip ?? 'unknown';
  const now = Date.now();
  const recent = (liveRequests.get(key) ?? []).filter((t) => now - t < 60_000);
  const limit = !req.user || isGuest(req) ? LIVE_LIMIT_PER_MINUTE.guest : LIVE_LIMIT_PER_MINUTE.user;
  if (recent.length < limit) recent.push(now);
  else return true;
  liveRequests.set(key, recent);
  return false;
}
setInterval(() => {
  const now = Date.now();
  for (const [key, times] of liveRequests) if (now - (times.at(-1) ?? 0) > 60_000) liveRequests.delete(key);
}, 60_000).unref();

const frameUpload = multer({ storage: multer.memoryStorage(), limits: { fileSize: 4 * 1024 * 1024, files: 1 } });

app.post('/api/v1/ocr/live', frameUpload.single('frame'), async (req: AuthedRequest, res) => {
  if (!ocrManager.settings.liveEnabled) {
    res.status(403).json({ error: 'Live OCR is turned off on this server.', code: 'LIVE_DISABLED' });
    return;
  }
  if (!req.file) {
    res.status(400).json({ error: 'Send one camera frame as multipart "frame".' });
    return;
  }
  if (liveLimitReached(req)) {
    res.setHeader('Retry-After', '5');
    res.status(429).json({ error: 'Too many live frames. Slow down and try again.', code: 'LIVE_LIMIT' });
    return;
  }
  try {
    res.json(await ocrManager.readLive(req.file.buffer, readProfileAndMode(req.body).languageHints));
  } catch (err) {
    if (err instanceof BusyError) res.setHeader('Retry-After', '1');
    res.status(err instanceof BusyError ? 503 : 422).json({ error: err instanceof Error ? err.message : 'Live OCR failed' });
  }
});

// ---- OCR engine management ----
app.get('/api/v1/ocr/engine', (_req, res) => {
  res.json(ocrManager.status());
});

app.patch('/api/v1/ocr/engine', requireRole('admin'), (req, res) => {
  try {
    ocrManager.updateSettings(req.body ?? {});
    res.json(ocrManager.status());
  } catch (err) {
    res.status(400).json({ error: err instanceof Error ? err.message : 'Invalid engine settings.' });
  }
});

// Downloads missing models and loads them. Progress shows up in GET /api/v1/ocr/engine.
app.post('/api/v1/ocr/engine/prepare', requireRole('admin'), (_req, res) => {
  ocrManager.warm().catch((err) => console.error('OCR engine preparation failed:', err));
  res.status(202).json(ocrManager.status());
});

// Language Detection API endpoint
app.post('/api/v1/ocr/detect-language', upload.single('file'), async (req, res) => {
  try {
    const result = await ocrManager.detectLanguage({
      buffer: req.file?.buffer,
      mimeType: req.file?.mimetype,
      text: req.body?.text,
    });
    res.json(result);
  } catch (err) {
    res.status(500).json({ error: err instanceof Error ? err.message : 'Language detection failed' });
  }
});

// Library Intelligence endpoints
app.get('/api/v1/library/books', (_req, res) => {
  res.json({ books: store.getState().books });
});

app.post('/api/v1/library/books/from-document/:docId', (req: AuthedRequest, res) => {
  const state = store.getState();
  const doc = findDocFor(req, req.params.docId);
  if (!doc) {
    res.status(404).json({ error: 'Document not found' });
    return;
  }
  const existing = state.books.find((b) => b.documentId === doc.id);
  if (existing) {
    res.json({ book: existing });
    return;
  }
  const book = {
    id: store.generateId('book'),
    documentId: doc.id,
    title: req.body?.title || doc.bookMetadata?.title || doc.fileName.replace(/\.[^/.]+$/, ''),
    author: req.body?.author || doc.bookMetadata?.author || 'Unknown Author',
    publisher: req.body?.publisher || doc.bookMetadata?.publisher || 'Unspecified',
    edition: req.body?.edition || doc.bookMetadata?.edition || '1st',
    publicationYear: req.body?.publicationYear || doc.bookMetadata?.publicationYear || '—',
    isbn: req.body?.isbn || doc.bookMetadata?.isbn || '—',
    language: doc.primaryLanguage,
    totalPages: doc.totalPages,
    chapters: doc.bookMetadata?.chapters || [{ title: 'Chapter 1', startPage: 1, level: 1 }],
    createdAt: new Date().toISOString(),
    qualityIndicator: (doc.averageConfidence >= 0.85 ? 'High' : 'Moderate') as 'High' | 'Moderate',
  };
  state.books.unshift(book);
  store.persist();
  res.json({ book });
});

app.get('/api/v1/library/search', (req, res) => {
  const q = String(req.query.q || '').trim().toLowerCase();
  const langFilter = String(req.query.language || '').trim().toLowerCase();
  const state = store.getState();

  const matches: Array<{
    bookId: string;
    documentId: string;
    bookTitle: string;
    author: string;
    language: string;
    pageNumber: number;
    snippet: string;
    imageUrl?: string;
  }> = [];

  for (const book of state.books) {
    if (langFilter && book.language.toLowerCase() !== langFilter) continue;
    const doc = state.documents.find((d) => d.id === book.documentId);
    if (!doc) continue;

    for (const page of doc.pages) {
      const hay = `${book.title} ${book.author} ${book.isbn} ${page.rawText}`.toLowerCase();
      if (!q || hay.includes(q)) {
        const idx = q ? page.rawText.toLowerCase().indexOf(q) : 0;
        const start = Math.max(0, idx - 60);
        const snippet = page.rawText.slice(start, start + 220) || `${book.title} — ${book.author}`;
        matches.push({
          bookId: book.id,
          documentId: doc.id,
          bookTitle: book.title,
          author: book.author,
          language: book.language,
          pageNumber: page.pageNumber,
          snippet,
          imageUrl: page.imageUrl,
        });
      }
    }
  }

  res.json({ query: q, total: matches.length, matches });
});

app.get('/api/v1/library/books/:bookId/archive.zip', async (req, res) => {
  const book = store.getState().books.find((b) => b.id === req.params.bookId);
  if (!book) {
    res.status(404).json({ error: 'Book not found' });
    return;
  }
  const doc = store.getState().documents.find((d) => d.id === book.documentId);
  if (!doc) {
    res.status(404).json({ error: 'Source document not found' });
    return;
  }
  const zipBuf = await generateLibraryArchiveZip(doc);
  res.setHeader('Content-Type', 'application/zip');
  res.setHeader('Content-Disposition', `attachment; filename="${book.title.replace(/[^a-zA-Z0-9_-]/g, '_')}_archive.zip"`);
  res.send(zipBuf);
});

// School Examination Intelligence endpoints
app.get('/api/v1/exams', (_req, res) => {
  res.json({
    exams: store.getState().exams,
    answerSheets: store.getState().answerSheets,
  });
});

app.post('/api/v1/exams', requireRole('teacher', 'admin'), (req, res) => {
  const payload = req.body as Partial<ExaminationConfig>;
  if (!payload.examName || !payload.subject || !payload.questions?.length) {
    res.status(400).json({ error: 'Exam name, subject, and at least one question rubric are required.' });
    return;
  }
  const badQuestion = payload.questions.find((q) => !q.prompt || !(Number(q.maxMarks) > 0));
  if (badQuestion) {
    res.status(400).json({ error: 'Every question needs a prompt and max marks greater than 0.' });
    return;
  }
  const totalMaxMarks = payload.questions.reduce((acc, q) => acc + Number(q.maxMarks || 0), 0);
  const exam: ExaminationConfig = {
    id: store.generateId('exam'),
    academicYear: payload.academicYear || '2026-2027',
    examName: payload.examName,
    className: payload.className || 'Grade 10',
    section: payload.section || 'A',
    subject: payload.subject,
    totalMaxMarks,
    passingMarks: payload.passingMarks ?? Math.ceil(totalMaxMarks * 0.35),
    createdAt: new Date().toISOString(),
    questions: payload.questions.map((q, i) => ({
      ...q,
      id: q.id || `q_${i + 1}`,
      questionNumber: q.questionNumber || String(i + 1),
      maxMarks: Number(q.maxMarks),
      negativeMarks: Number(q.negativeMarks || 0),
      partialCreditAllowed: q.partialCreditAllowed !== false,
      keyConcepts: Array.isArray(q.keyConcepts) ? q.keyConcepts : [],
      referenceAnswer: q.referenceAnswer || '',
      markingScheme: q.markingScheme || '',
      section: q.section || '',
    })),
  };
  store.getState().exams.unshift(exam);
  store.persist();
  res.status(201).json({ exam });
});

app.post('/api/v1/exams/evaluate', requireRole('teacher', 'admin'), upload.single('file'), async (req, res) => {
  try {
    if (quotaRemaining() < 1) {
      res.status(402).json({ error: 'Monthly page quota reached. Upgrade your plan in Subscription settings.' });
      return;
    }
    const examId = String(req.body?.examId || '');
    const exam = store.getState().exams.find((e) => e.id === examId);
    if (!exam) {
      res.status(404).json({ error: 'Selected examination not found.' });
      return;
    }

    let buffer: Buffer | undefined;
    let mimeType: string | undefined;
    let pageImages: string[] = [];

    if (req.file) {
      buffer = req.file.buffer;
      mimeType = req.file.mimetype;
      if (mimeType.startsWith('image/') || mimeType === 'application/pdf') {
        pageImages = [saveUploadedAsset(decodeUploadName(req.file.originalname), buffer)];
      }
    }

    const rawTextFallback = req.body?.rawText ? String(req.body.rawText) : undefined;
    if (!buffer && !rawTextFallback) {
      res.status(400).json({ error: 'Upload an answer sheet image/PDF or provide transcribed answer text.' });
      return;
    }

    const result = await ocrManager.evaluateExam({
      buffer,
      mimeType,
      rawTextFallback,
      questions: exam.questions,
      defaultClassName: exam.className,
      defaultSection: exam.section,
      defaultSubject: exam.subject,
    });

    const provisionalTotal = result.evaluations.reduce((acc, ev) => acc + ev.aiSuggestedMarks, 0);
    const maxTotal = exam.totalMaxMarks;
    const percentage = maxTotal > 0 ? Math.round((provisionalTotal / maxTotal) * 1000) / 10 : 0;
    const grade =
      percentage >= 90 ? 'A+' : percentage >= 80 ? 'A' : percentage >= 70 ? 'B' : percentage >= 55 ? 'C' : percentage >= 35 ? 'D' : 'F';

    const sheet: StudentAnswerSheet = {
      id: store.generateId('sheet'),
      examId: exam.id,
      pageImages,
      studentName: result.studentName || 'Pending Verification',
      rollNumber: result.rollNumber || 'N/A',
      admissionNumber: result.admissionNumber || 'N/A',
      className: result.className || exam.className,
      section: result.section || exam.section,
      subject: result.subject || exam.subject,
      identificationConfidence: result.identificationConfidence,
      needsIdVerification: result.identificationConfidence < 0.85 || !result.studentName || !result.rollNumber,
      evaluations: result.evaluations,
      provisionalTotal,
      finalTotal: null,
      maxTotal,
      percentage,
      grade,
      passStatus: 'PENDING_APPROVAL',
      approvalStatus: 'PROVISIONAL',
      auditTrail: [
        {
          id: store.generateId('aud'),
          timestamp: new Date().toISOString(),
          actor: 'Scriptum AI Evaluation Engine',
          action: 'PROVISIONAL_EVALUATION_GENERATED',
          newValue: `${provisionalTotal}/${maxTotal} marks`,
          note: `Uploaded by ${(req as AuthedRequest).user?.name ?? 'unknown'}. Awaiting authorized teacher verification before publication.`,
        },
      ],
      createdAt: new Date().toISOString(),
    };

    store.getState().answerSheets.unshift(sheet);
    store.getState().organization.pagesUsed += 1;
    store.persist();
    res.json({ answerSheet: sheet });
  } catch (err) {
    res.status(500).json({ error: err instanceof Error ? err.message : 'Answer sheet evaluation failed' });
  }
});

function gradeFor(percentage: number): string {
  return percentage >= 90
    ? 'A+'
    : percentage >= 80
      ? 'A'
      : percentage >= 70
        ? 'B'
        : percentage >= 55
          ? 'C'
          : percentage >= 35
            ? 'D'
            : 'F';
}

/**
 * Teacher verification. Only authenticated teacher/admin accounts may change or finalize marks,
 * the audit actor is always the signed-in account (never a client-supplied name), and an approved
 * sheet is locked until it is explicitly re-opened.
 */
app.post('/api/v1/exams/approve', requireRole('teacher', 'admin'), (req: AuthedRequest, res) => {
  const body = req.body as {
    sheetId: string;
    questionId?: string;
    teacherMarks?: number | string | null;
    teacherComment?: string;
    extractedAnswer?: string;
    action: 'UPDATE_QUESTION' | 'APPROVE_SHEET' | 'REOPEN_SHEET' | 'UPDATE_IDENTITY';
    studentName?: string;
    rollNumber?: string;
    admissionNumber?: string;
  };
  const { sheetId, questionId, teacherComment, extractedAnswer, action, studentName, rollNumber, admissionNumber } = body;

  const state = store.getState();
  const sheet = state.answerSheets.find((s) => s.id === sheetId);
  if (!sheet) {
    res.status(404).json({ error: 'Answer sheet not found' });
    return;
  }
  const exam = state.exams.find((e) => e.id === sheet.examId);
  const actor = `${req.user!.name} <${req.user!.email}>`;
  const now = () => new Date().toISOString();

  if (!['UPDATE_QUESTION', 'APPROVE_SHEET', 'REOPEN_SHEET', 'UPDATE_IDENTITY'].includes(action)) {
    res.status(400).json({ error: 'Unknown action.' });
    return;
  }

  if (action === 'REOPEN_SHEET') {
    if (sheet.approvalStatus !== 'TEACHER_APPROVED') {
      res.status(409).json({ error: 'Sheet is not approved yet.' });
      return;
    }
    sheet.approvalStatus = 'PROVISIONAL';
    sheet.passStatus = 'PENDING_APPROVAL';
    sheet.finalTotal = null;
    sheet.approvedBy = undefined;
    sheet.approvedAt = undefined;
    sheet.auditTrail.unshift({ id: store.generateId('aud'), timestamp: now(), actor, action: 'RESULT_REOPENED', note: teacherComment });
    store.persist();
    res.json({ answerSheet: sheet });
    return;
  }

  if (sheet.approvalStatus === 'TEACHER_APPROVED') {
    res.status(409).json({ error: 'This result is already approved and locked. Re-open it before making changes.' });
    return;
  }

  if (studentName !== undefined || rollNumber !== undefined || admissionNumber !== undefined) {
    const prev = `${sheet.studentName} / ${sheet.rollNumber}`;
    if (studentName?.trim()) sheet.studentName = studentName.trim();
    if (rollNumber?.trim()) sheet.rollNumber = rollNumber.trim();
    if (admissionNumber?.trim()) sheet.admissionNumber = admissionNumber.trim();
    sheet.needsIdVerification = false;
    sheet.auditTrail.unshift({
      id: store.generateId('aud'),
      timestamp: now(),
      actor,
      action: 'STUDENT_IDENTITY_VERIFIED',
      previousValue: prev,
      newValue: `${sheet.studentName} / ${sheet.rollNumber}`,
    });
  }

  if (action === 'UPDATE_QUESTION') {
    const ev = sheet.evaluations.find((e) => e.questionId === questionId);
    if (!ev) {
      res.status(404).json({ error: 'Question evaluation not found' });
      return;
    }
    if (typeof extractedAnswer === 'string') {
      ev.extractedAnswer = extractedAnswer;
    }
    const prevMarks = ev.teacherMarks ?? ev.aiSuggestedMarks;
    const hasMarks = body.teacherMarks !== undefined && body.teacherMarks !== null && body.teacherMarks !== '';
    const parsedMarks = hasMarks ? Number(body.teacherMarks) : NaN;
    if (hasMarks && !Number.isFinite(parsedMarks)) {
      res.status(400).json({ error: 'Marks must be a number.' });
      return;
    }
    if (hasMarks) {
      const clamped = Math.min(ev.maxMarks, Math.max(0, parsedMarks));
      ev.teacherMarks = clamped;
      ev.status = clamped !== ev.aiSuggestedMarks ? 'OVERRIDDEN' : 'APPROVED';
      sheet.auditTrail.unshift({
        id: store.generateId('aud'),
        timestamp: now(),
        actor,
        action: clamped !== ev.aiSuggestedMarks ? 'TEACHER_MARKS_OVERRIDDEN' : 'TEACHER_QUESTION_APPROVED',
        questionNumber: ev.questionNumber,
        previousValue: String(prevMarks),
        newValue: String(clamped),
        note: teacherComment || undefined,
      });
    } else {
      ev.teacherMarks = ev.aiSuggestedMarks;
      ev.status = 'APPROVED';
      sheet.auditTrail.unshift({
        id: store.generateId('aud'),
        timestamp: now(),
        actor,
        action: 'TEACHER_QUESTION_APPROVED',
        questionNumber: ev.questionNumber,
        newValue: String(ev.aiSuggestedMarks),
      });
    }
    if (typeof teacherComment === 'string') {
      ev.teacherComment = teacherComment;
    }
    // Keep the provisional view consistent with teacher edits.
    const runningTotal = sheet.evaluations.reduce((acc, e) => acc + (e.teacherMarks ?? e.aiSuggestedMarks), 0);
    sheet.percentage = sheet.maxTotal > 0 ? Math.round((runningTotal / sheet.maxTotal) * 1000) / 10 : 0;
    sheet.grade = gradeFor(sheet.percentage);
  } else if (action === 'APPROVE_SHEET') {
    if (sheet.needsIdVerification) {
      res.status(409).json({ error: 'Verify the student name and roll number before approving this result.' });
      return;
    }
    sheet.evaluations.forEach((ev) => {
      if (ev.teacherMarks === null) {
        ev.teacherMarks = ev.aiSuggestedMarks;
      }
      if (ev.status === 'PENDING_REVIEW') {
        ev.status = 'APPROVED';
      }
    });
    const finalTotal = sheet.evaluations.reduce((acc, ev) => acc + (ev.teacherMarks ?? ev.aiSuggestedMarks), 0);
    sheet.finalTotal = finalTotal;
    sheet.percentage = sheet.maxTotal > 0 ? Math.round((finalTotal / sheet.maxTotal) * 1000) / 10 : 0;
    sheet.grade = gradeFor(sheet.percentage);
    const passMark = exam?.passingMarks ?? Math.ceil(sheet.maxTotal * 0.35);
    sheet.passStatus = finalTotal >= passMark ? 'PASS' : 'FAIL';
    sheet.approvalStatus = 'TEACHER_APPROVED';
    sheet.approvedBy = actor;
    sheet.approvedAt = now();
    sheet.auditTrail.unshift({
      id: store.generateId('aud'),
      timestamp: now(),
      actor,
      action: 'FINAL_RESULT_APPROVED',
      previousValue: `Provisional ${sheet.provisionalTotal}/${sheet.maxTotal}`,
      newValue: `Final ${finalTotal}/${sheet.maxTotal} (${sheet.passStatus})`,
    });
  }

  store.persist();
  res.json({ answerSheet: sheet });
});

/** Marksheet CSV. Only teacher-approved results carry final marks; provisional rows are clearly labelled. */
app.get('/api/v1/exams/:examId/marksheet.csv', (req, res) => {
  const state = store.getState();
  const exam = state.exams.find((e) => e.id === req.params.examId);
  if (!exam) {
    res.status(404).json({ error: 'Exam not found' });
    return;
  }
  const approvedOnly = req.query.approvedOnly !== 'false';
  const sheets = state.answerSheets.filter(
    (s) => s.examId === exam.id && (!approvedOnly || s.approvalStatus === 'TEACHER_APPROVED'),
  );
  const esc = (v: unknown) => {
    const str = String(v ?? '');
    // Prevent spreadsheet formula injection from OCR'd names.
    const safe = /^[=+\-@\t\r]/.test(str) ? `'${str}` : str;
    return /[",\n]/.test(safe) ? `"${safe.replace(/"/g, '""')}"` : safe;
  };
  const qHeaders = exam.questions.map((q) => `Q${q.questionNumber} (/${q.maxMarks})`);
  const rows = [
    ['Roll Number', 'Student Name', 'Admission Number', 'Class', 'Section', 'Subject', ...qHeaders, 'Total', 'Max', 'Percentage', 'Grade', 'Result', 'Status', 'Approved By', 'Approved At'],
    ...sheets.map((s) => [
      s.rollNumber,
      s.studentName,
      s.admissionNumber,
      s.className,
      s.section,
      s.subject,
      ...exam.questions.map((q) => {
        const ev = s.evaluations.find((e) => e.questionId === q.id);
        return ev ? (ev.teacherMarks ?? ev.aiSuggestedMarks) : '';
      }),
      s.finalTotal ?? s.provisionalTotal,
      s.maxTotal,
      s.percentage,
      s.grade,
      s.passStatus,
      s.approvalStatus === 'TEACHER_APPROVED' ? 'FINAL' : 'PROVISIONAL - NOT APPROVED',
      s.approvedBy ?? '',
      s.approvedAt ?? '',
    ]),
  ];
  const csv = '\uFEFF' + rows.map((r) => r.map(esc).join(',')).join('\r\n');
  res.setHeader('Content-Type', 'text/csv; charset=utf-8');
  res.setHeader(
    'Content-Disposition',
    `attachment; filename="${exam.examName.replace(/[^a-zA-Z0-9_-]/g, '_')}_marksheet.csv"`,
  );
  res.send(csv);
});

// Export Studio endpoints
app.post('/api/v1/export/create', async (req: AuthedRequest, res) => {
  try {
    const { documentId, settings: rawSettings } = req.body as { documentId: string; settings: Partial<ExportSettings> };
    const doc = findDocFor(req, String(documentId || ''));
    if (!doc) {
      res.status(404).json({ error: 'Source document not found for export.' });
      return;
    }
    if (doc.status !== 'COMPLETED' || doc.pages.length === 0) {
      res.status(409).json({ error: `Document is not ready for export (status: ${doc.status}).` });
      return;
    }
    let settings: ExportSettings;
    try {
      settings = normalizeExportSettings(rawSettings || {});
    } catch (e) {
      res.status(400).json({ error: e instanceof Error ? e.message : 'Invalid export settings.' });
      return;
    }
    const exportJob = await generateAndValidateExport({ document: doc, settings });
    res.json({ exportJob });
  } catch (err) {
    res.status(500).json({ error: err instanceof Error ? err.message : 'Export generation failed' });
  }
});

app.get('/api/v1/export/:exportId/download', (req: AuthedRequest, res) => {
  const job = store.getState().exports.find((e) => e.id === req.params.exportId);
  const sourceDoc = job ? store.getState().documents.find((d) => d.id === job.documentId) : undefined;
  const allowed = job && (sourceDoc ? canSeeDoc(req, sourceDoc) : !isGuest(req));
  if (!job || !allowed) {
    res.status(404).json({ error: 'Export job not found' });
    return;
  }
  const filePath = getExportFilePath(job.id, job.format);
  if (!fs.existsSync(filePath)) {
    res.status(404).json({ error: 'Generated export file missing on disk' });
    return;
  }
  res.download(filePath, job.fileName);
});

app.get('/api/v1/exports', (req: AuthedRequest, res) => {
  const state = store.getState();
  const visible = new Set(visibleDocs(req).map((d) => d.id));
  const known = new Set(state.documents.map((d) => d.id));
  // Exports whose source document was deleted stay visible to full accounts only.
  res.json({
    exports: state.exports.filter((e) => visible.has(e.documentId) || (!known.has(e.documentId) && !isGuest(req))),
  });
});

// API Keys endpoints
app.get('/api/v1/api-keys', requireRole('admin'), (_req, res) => {
  res.json({ apiKeys: store.getState().apiKeys });
});

app.post('/api/v1/api-keys', requireRole('admin'), (req, res) => {
  const name = String(req.body?.name || 'Integration Key').trim();
  const key = {
    id: store.generateId('key'),
    name,
    prefix: `sk_live_${store.generateId('').slice(1, 9)}`,
    createdAt: new Date().toISOString(),
    requestsCount: 0,
    rateLimitPerMin: 120,
    active: true,
  };
  store.getState().apiKeys.unshift(key);
  store.persist();
  res.status(201).json({ apiKey: key });
});

app.delete('/api/v1/api-keys/:keyId', requireRole('admin'), (req, res) => {
  store.getState().apiKeys = store.getState().apiKeys.filter((k) => k.id !== req.params.keyId);
  store.persist();
  res.json({ deleted: true });
});

// Unknown API routes return JSON 404s instead of the SPA HTML.
app.use('/api', (_req, res) => {
  res.status(404).json({ error: 'Endpoint not found' });
});

// Convert multer / body-parser errors into JSON responses the mobile client can display.
app.use((err: unknown, _req: express.Request, res: express.Response, next: express.NextFunction) => {
  if (res.headersSent) return next(err);
  if (err instanceof multer.MulterError) {
    const status = err.code === 'LIMIT_FILE_SIZE' ? 413 : 400;
    res.status(status).json({ error: err.code === 'LIMIT_FILE_SIZE' ? 'File is larger than the 30 MB limit.' : err.message });
    return;
  }
  const e = err as { status?: number; type?: string; message?: string };
  if (e?.type === 'entity.too.large') {
    res.status(413).json({ error: 'Request body is too large.' });
    return;
  }
  console.error(err);
  res.status(e?.status || 500).json({ error: e?.message || 'Internal server error' });
});

// Boot Vite middleware in development or serve dist in production
async function startServer() {
  const PORT = Number(process.env.PORT) || 3000;
  if (process.env.NODE_ENV !== 'production') {
    const vite = await createViteServer({
      server: { middlewareMode: true },
      appType: 'spa',
    });
    app.use(vite.middlewares);
  } else {
    const distDir = path.resolve(process.cwd(), 'dist');
    app.use(express.static(distDir));
    app.get('*', (_req, res) => {
      res.sendFile(path.join(distDir, 'index.html'));
    });
  }

  app.listen(PORT, '0.0.0.0', () => {
    console.log(`Scriptum AI Universal OCR Server running on http://0.0.0.0:${PORT}`);
    if (process.env.OCR_PRELOAD !== 'false') {
      ocrManager.warm().then(
        () => console.log('Local OCR engine ready.'),
        (err) => console.error(`Local OCR engine is not ready: ${err.message}`),
      );
    }
  });
}

startServer();
