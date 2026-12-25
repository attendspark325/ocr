export type JobStage =
  | 'UPLOADED'
  | 'VALIDATING'
  | 'PREPROCESSING'
  | 'LANGUAGE_DETECTION'
  | 'TEXT_DETECTION'
  | 'TEXT_RECOGNITION'
  | 'DOCUMENT_UNDERSTANDING'
  | 'EXPORTING'
  | 'VALIDATING_OUTPUT'
  | 'COMPLETED'
  | 'FAILED'
  | 'CANCELLED';

/** auto: cloud when it works, else local. cloud: Gemini only. local: nothing leaves the server. */
export type OcrEngineMode = 'auto' | 'cloud' | 'local';

export interface OcrEngineSettings {
  mode: OcrEngineMode;
  /** Model size of the local engine. "max" is slower and more accurate on difficult photos. */
  quality: 'balanced' | 'max';
  liveEnabled: boolean;
}

export type WorkspaceMode = 'general' | 'library' | 'school';

export type RegionType =
  | 'title'
  | 'heading'
  | 'subheading'
  | 'paragraph'
  | 'list'
  | 'table'
  | 'equation'
  | 'caption'
  | 'footnote'
  | 'header'
  | 'footer'
  | 'page_number'
  | 'handwriting'
  | 'signature'
  | 'stamp'
  | 'diagram';

export interface CharacterAlternative {
  original: string;
  candidates: Array<{ char: string; confidence: number }>;
  reason: string;
  contextSnippet: string;
}

export interface TextRegion {
  id: string;
  type: RegionType;
  text: string;
  language: string;
  script: string;
  isHandwritten: boolean;
  confidence: number;
  readingOrder: number;
  // Normalized 0..100 coordinates on page
  bbox: { x: number; y: number; width: number; height: number };
  alternatives?: string[];
  uncertainSpans?: string[];
}

export interface ExtractedTable {
  id: string;
  title?: string;
  headers: string[];
  rows: string[][];
  confidence: number;
  pageNumber: number;
}

export interface ExtractedEquation {
  id: string;
  rawText: string;
  latex: string;
  description: string;
  pageNumber: number;
}

export interface LanguageDetectionSummary {
  language: string;
  script: string;
  percentage: number;
  confidence: number;
}

export interface BookStructureMetadata {
  title?: string;
  author?: string;
  publisher?: string;
  edition?: string;
  publicationYear?: string;
  isbn?: string;
  chapters: Array<{ title: string; startPage: number; level: number }>;
  hasBibliography: boolean;
  hasIndex: boolean;
  reconstructionQualityNote?: string;
}

export interface DocumentPageResult {
  pageNumber: number;
  imageUrl?: string;
  mimeType: string;
  width?: number;
  height?: number;
  qualityScore: number;
  rawText: string;
  markdownText: string;
  languages: LanguageDetectionSummary[];
  handwritingDetected: boolean;
  averageConfidence: number;
  regions: TextRegion[];
  tables: ExtractedTable[];
  equations: ExtractedEquation[];
  characterDisambiguations: CharacterAlternative[];
  /** Engine that read this page. Missing for files whose text was read directly. */
  engine?: 'cloud' | 'local';
}

export interface OcrDocument {
  id: string;
  tenantId: string;
  /** User who uploaded it. Guest-owned documents are private to that guest. */
  ownerId?: string;
  fileName: string;
  fileSize: number;
  mimeType: string;
  sourceFormat: string;
  mode: WorkspaceMode;
  ocrProfile: 'auto' | 'printed' | 'handwriting' | 'mixed' | 'table' | 'book' | 'exam';
  createdAt: string;
  updatedAt: string;
  status: JobStage;
  progress: number;
  error?: string;
  totalPages: number;
  primaryLanguage: string;
  scriptsDetected: string[];
  averageConfidence: number;
  handwritingPercentage: number;
  pages: DocumentPageResult[];
  bookMetadata?: BookStructureMetadata;
  summary?: string;
}

export interface JobEvent {
  jobId: string;
  documentId: string;
  stage: JobStage;
  progress: number;
  message: string;
  timestamp: string;
  error?: string;
  /** Sent as soon as one page is read, before the whole document is finished. */
  page?: { pageNumber: number; totalPages: number; text: string; confidence: number; engine?: 'cloud' | 'local' };
}

// Library Intelligence
export interface LibraryBook {
  id: string;
  documentId: string;
  title: string;
  author: string;
  publisher: string;
  edition: string;
  publicationYear: string;
  isbn: string;
  language: string;
  totalPages: number;
  chapters: Array<{ title: string; startPage: number; level: number }>;
  createdAt: string;
  qualityIndicator: 'High' | 'Moderate' | 'Manual Review Recommended';
}

// School Examination Intelligence
export interface ExamQuestionRule {
  id: string;
  questionNumber: string;
  prompt: string;
  referenceAnswer: string;
  keyConcepts: string[];
  markingScheme: string;
  maxMarks: number;
  partialCreditAllowed: boolean;
  negativeMarks: number;
  section: string;
}

export interface ExaminationConfig {
  id: string;
  academicYear: string;
  examName: string;
  className: string;
  section: string;
  subject: string;
  totalMaxMarks: number;
  passingMarks: number;
  createdAt: string;
  questions: ExamQuestionRule[];
}

export interface QuestionEvaluation {
  questionId: string;
  questionNumber: string;
  extractedAnswer: string;
  crossedOutDetected: boolean;
  recognitionConfidence: number;
  aiSuggestedMarks: number;
  maxMarks: number;
  conceptCoveragePercent: number;
  logicalStepsValid: boolean;
  mathematicalAccuracy: string;
  missingContent: string[];
  incorrectContent: string[];
  aiExplanation: string;
  teacherMarks: number | null;
  teacherComment: string;
  status: 'PENDING_REVIEW' | 'APPROVED' | 'OVERRIDDEN' | 'REJECTED';
}

export interface AuditTrailEntry {
  id: string;
  timestamp: string;
  actor: string;
  action: string;
  questionNumber?: string;
  previousValue?: string;
  newValue?: string;
  note?: string;
}

export interface StudentAnswerSheet {
  id: string;
  examId: string;
  documentId?: string;
  pageImages: string[];
  studentName: string;
  rollNumber: string;
  admissionNumber: string;
  className: string;
  section: string;
  subject: string;
  identificationConfidence: number;
  needsIdVerification: boolean;
  evaluations: QuestionEvaluation[];
  provisionalTotal: number;
  finalTotal: number | null;
  maxTotal: number;
  percentage: number;
  grade: string;
  passStatus: 'PASS' | 'FAIL' | 'PENDING_APPROVAL';
  approvalStatus: 'PROVISIONAL' | 'TEACHER_APPROVED';
  approvedBy?: string;
  approvedAt?: string;
  auditTrail: AuditTrailEntry[];
  createdAt: string;
}

// Export Studio
export type ExportFormat = 'PDF' | 'DOCX' | 'XLSX' | 'PPTX' | 'CSV' | 'TXT' | 'HTML' | 'JSON';
export type PageSize = 'A4' | 'A3' | 'A5' | 'Letter' | 'Legal' | 'Custom';

export interface ExportSettings {
  format: ExportFormat;
  presetName: string;
  pageSize: PageSize;
  customWidthMm: number;
  customHeightMm: number;
  orientation: 'portrait' | 'landscape';
  columns: 1 | 2;
  marginsMm: { top: number; right: number; bottom: number; left: number };
  fontFamily: 'Plus Jakarta Sans' | 'Noto Sans' | 'Noto Serif' | 'Times New Roman' | 'Calibri' | 'Arial' | 'JetBrains Mono';
  fontSizePt: number;
  fontWeight?: 'normal' | 'bold';
  lineHeight: number;
  letterSpacingPx: number;
  paragraphSpacingPt: number;
  textAlign: 'left' | 'justify' | 'center';
  textColor: string;
  headingColor: string;
  tableHeaderColor: string;
  backgroundColor: string;
  borderColor: string;
  headerText: string;
  footerText: string;
  showPageNumbers: boolean;
  watermarkText: string;
  showTableBorders: boolean;
  includeTables: boolean;
  includeEquations: boolean;
  includeHeadersFooters: boolean;
  includeMetadata: boolean;
  // Format-specific
  pdfSearchableLayer: boolean;
  pdfCompression: 'none' | 'standard' | 'high';
  docxIncludeToc: boolean;
  xlsxFreezeHeader: boolean;
  xlsxAutoFilter: boolean;
  pptxChapterSlides: boolean;
  csvDelimiter: ',' | ';' | '\t';
}

export interface ExportJobRecord {
  id: string;
  documentId: string;
  fileName: string;
  format: ExportFormat;
  status: 'VALIDATING' | 'EXPORTING' | 'VALIDATING_OUTPUT' | 'COMPLETED' | 'FAILED';
  fileSizeBytes: number;
  pageCount: number;
  validatedIntegrity: boolean;
  validationNotes: string;
  createdAt: string;
  downloadUrl: string;
}

export interface ApiKeyRecord {
  id: string;
  name: string;
  prefix: string;
  createdAt: string;
  lastUsedAt?: string;
  requestsCount: number;
  rateLimitPerMin: number;
  active: boolean;
}

export interface SubscriptionPlan {
  id: string;
  category: 'General' | 'Library' | 'School';
  name: string;
  monthlyPriceInr: number | null;
  annualPriceInr: number | null;
  pageQuota: number;
  features: string[];
}

export interface PlatformOverviewStats {
  totalDocuments: number;
  totalPages: number;
  completedJobs: number;
  failedJobs: number;
  activeQueueCount: number;
  averageConfidence: number;
  totalBooksDigitized: number;
  totalAnswerSheets: number;
  approvedResultsCount: number;
  totalExports: number;
  storageUsedBytes: number;
  quotaLimitPages: number;
  languageDistribution: Array<{ language: string; pages: number; percentage: number }>;
}

// Authentication & roles
export type UserRole = 'admin' | 'teacher' | 'member' | 'guest';

export interface PublicUser {
  id: string;
  email: string;
  name: string;
  role: UserRole;
  createdAt: string;
}

export interface StoredUser extends PublicUser {
  /** Empty/absent for guest accounts. */
  passwordHash?: string;
  /** Pages processed while in guest mode (guests have their own small limit). */
  guestPagesUsed?: number;
}

export interface AuthSession {
  tokenHash: string;
  userId: string;
  expiresAt: string;
  createdAt: string;
}
