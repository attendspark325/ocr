import { GoogleGenAI } from '@google/genai';
import * as XLSX from 'xlsx';
import type {
  BookStructureMetadata,
  CharacterAlternative,
  DocumentPageResult,
  ExamQuestionRule,
  ExtractedEquation,
  ExtractedTable,
  LanguageDetectionSummary,
  QuestionEvaluation,
  TextRegion,
} from '../src/types/platform.ts';

export const OCR_MODEL = process.env.GEMINI_MODEL || 'gemini-4-hydrogen';

function parseModelJson<T>(raw: string | undefined, what: string): T {
  const text = raw?.trim();
  if (!text) throw new Error(`${what}: the model returned an empty response.`);
  try {
    return JSON.parse(text) as T;
  } catch {
    throw new Error(`${what}: the model returned malformed JSON. Please retry.`);
  }
}

function clamp01(n: unknown): number {
  const v = Number(n);
  if (!Number.isFinite(v)) return 0;
  // Some model outputs use 0-100 instead of 0-1.
  const scaled = v > 1 ? v / 100 : v;
  return Math.min(1, Math.max(0, scaled));
}

/** A page with dense tables can take a while, but a call must never hang a job forever. */
const CLOUD_TIMEOUT_MS = 120_000;
/** Retries are handled by CloudGuard, which also knows when to stop trying. */
const REQUEST_OPTIONS = { timeout: CLOUD_TIMEOUT_MS, maxRetries: 0 };

export function isCloudConfigured(): boolean {
  const key = process.env.GEMINI_API_KEY;
  return Boolean(key && key !== 'MY_GEMINI_API_KEY');
}

function getAiClient() {
  const apiKey = process.env.GEMINI_API_KEY;
  if (!isCloudConfigured()) {
    throw new Error(
      'GEMINI_API_KEY is not configured. Please add your Gemini API key in Settings > Secrets.',
    );
  }
  return new GoogleGenAI({
    apiKey,
    httpOptions: { headers: { 'User-Agent': 'aistudio-build' } },
  });
}

const OCR_PAGE_SCHEMA = {
  type: 'object',
  properties: {
    primaryLanguage: { type: 'string' },
    scriptsDetected: { type: 'array', items: { type: 'string' } },
    languages: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          language: { type: 'string' },
          script: { type: 'string' },
          percentage: { type: 'number' },
          confidence: { type: 'number' },
        },
        required: ['language', 'script', 'percentage', 'confidence'],
      },
    },
    qualityScore: { type: 'number' },
    handwritingDetected: { type: 'boolean' },
    handwritingPercentage: { type: 'number' },
    averageConfidence: { type: 'number' },
    rawText: { type: 'string' },
    markdownText: { type: 'string' },
    summary: { type: 'string' },
    regions: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          id: { type: 'string' },
          type: { type: 'string' },
          text: { type: 'string' },
          language: { type: 'string' },
          script: { type: 'string' },
          isHandwritten: { type: 'boolean' },
          confidence: { type: 'number' },
          readingOrder: { type: 'integer' },
          bbox: {
            type: 'object',
            properties: {
              x: { type: 'number' },
              y: { type: 'number' },
              width: { type: 'number' },
              height: { type: 'number' },
            },
            required: ['x', 'y', 'width', 'height'],
          },
          alternatives: { type: 'array', items: { type: 'string' } },
          uncertainSpans: { type: 'array', items: { type: 'string' } },
        },
        required: ['id', 'type', 'text', 'language', 'script', 'isHandwritten', 'confidence', 'readingOrder', 'bbox'],
      },
    },
    tables: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          id: { type: 'string' },
          title: { type: 'string' },
          headers: { type: 'array', items: { type: 'string' } },
          rows: { type: 'array', items: { type: 'array', items: { type: 'string' } } },
          confidence: { type: 'number' },
        },
        required: ['id', 'headers', 'rows', 'confidence'],
      },
    },
    equations: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          id: { type: 'string' },
          rawText: { type: 'string' },
          latex: { type: 'string' },
          description: { type: 'string' },
        },
        required: ['id', 'rawText', 'latex', 'description'],
      },
    },
    characterDisambiguations: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          original: { type: 'string' },
          candidates: {
            type: 'array',
            items: {
              type: 'object',
              properties: {
                char: { type: 'string' },
                confidence: { type: 'number' },
              },
              required: ['char', 'confidence'],
            },
          },
          reason: { type: 'string' },
          contextSnippet: { type: 'string' },
        },
        required: ['original', 'candidates', 'reason', 'contextSnippet'],
      },
    },
    bookMetadata: {
      type: 'object',
      properties: {
        title: { type: 'string' },
        author: { type: 'string' },
        publisher: { type: 'string' },
        edition: { type: 'string' },
        publicationYear: { type: 'string' },
        isbn: { type: 'string' },
        chapters: {
          type: 'array',
          items: {
            type: 'object',
            properties: {
              title: { type: 'string' },
              startPage: { type: 'integer' },
              level: { type: 'integer' },
            },
            required: ['title', 'startPage', 'level'],
          },
        },
        hasBibliography: { type: 'boolean' },
        hasIndex: { type: 'boolean' },
        reconstructionQualityNote: { type: 'string' },
      },
    },
  },
  required: [
    'primaryLanguage',
    'scriptsDetected',
    'languages',
    'qualityScore',
    'handwritingDetected',
    'handwritingPercentage',
    'averageConfidence',
    'rawText',
    'markdownText',
    'summary',
    'regions',
    'tables',
    'equations',
    'characterDisambiguations',
  ],
};

export interface OcrInferenceOutput {
  primaryLanguage: string;
  scriptsDetected: string[];
  handwritingPercentage: number;
  averageConfidence: number;
  summary: string;
  page: DocumentPageResult;
  bookMetadata?: BookStructureMetadata;
}

/** Spreadsheets and text files already contain their text. Returns null for files that need OCR. */
export function readStructuredFile(params: {
  buffer: Buffer;
  mimeType: string;
  fileName: string;
  imageUrl?: string;
  pageNumber?: number;
}): OcrInferenceOutput | null {
  const { buffer, mimeType, fileName, imageUrl, pageNumber = 1 } = params;
  const ext = fileName.split('.').pop()?.toLowerCase() || '';

  // Handle non-rasterized structured text / spreadsheet formats directly
  if (ext === 'csv' || ext === 'xlsx' || ext === 'xls') {
    const workbook = XLSX.read(buffer, { type: 'buffer' });
    const tables: ExtractedTable[] = [];
    const textParts: string[] = [];
    workbook.SheetNames.forEach((sheetName, idx) => {
      const sheet = workbook.Sheets[sheetName];
      const rows = XLSX.utils.sheet_to_json<string[]>(sheet, { header: 1, defval: '' }) as string[][];
      const cleanRows = rows.map((r) => r.map((c) => String(c ?? '')));
      const headers = cleanRows[0] || [];
      const bodyRows = cleanRows.slice(1);
      tables.push({
        id: `tbl_${idx + 1}`,
        title: sheetName,
        headers,
        rows: bodyRows,
        confidence: 1.0,
        pageNumber,
      });
      textParts.push(`### Sheet: ${sheetName}\n` + cleanRows.map((r) => r.join(' | ')).join('\n'));
    });

    const rawText = textParts.join('\n\n');
    const regions: TextRegion[] = tables.map((t, i) => ({
      id: `reg_tbl_${i + 1}`,
      type: 'table',
      text: [t.headers.join(' | '), ...t.rows.map((r) => r.join(' | '))].join('\n'),
      language: 'English',
      script: 'Latin',
      isHandwritten: false,
      confidence: 1.0,
      readingOrder: i + 1,
      bbox: { x: 5, y: 5 + i * 25, width: 90, height: 22 },
    }));

    return {
      primaryLanguage: 'English',
      scriptsDetected: ['Latin'],
      handwritingPercentage: 0,
      averageConfidence: 1.0,
      summary: `Structured ${ext.toUpperCase()} document parsed natively across ${workbook.SheetNames.length} worksheet(s).`,
      page: {
        pageNumber,
        imageUrl,
        mimeType,
        qualityScore: 100,
        rawText,
        markdownText: rawText,
        languages: [{ language: 'English', script: 'Latin', percentage: 100, confidence: 1.0 }],
        handwritingDetected: false,
        averageConfidence: 1.0,
        regions,
        tables,
        equations: [],
        characterDisambiguations: [],
      },
    };
  }

  if (ext === 'txt' || mimeType === 'text/plain') {
    const text = buffer.toString('utf8');
    const lines = text.split(/\r?\n/).filter((l) => l.trim().length > 0);
    const regions: TextRegion[] = lines.map((line, i) => ({
      id: `reg_txt_${i + 1}`,
      type: i === 0 ? 'heading' : 'paragraph',
      text: line,
      language: 'Auto-detected',
      script: /[\u0C00-\u0C7F]/.test(line)
        ? 'Telugu'
        : /[\u0900-\u097F]/.test(line)
          ? 'Devanagari'
          : 'Latin',
      isHandwritten: false,
      confidence: 1.0,
      readingOrder: i + 1,
      bbox: { x: 6, y: Math.min(92, 6 + i * 6), width: 88, height: 5 },
    }));

    return {
      primaryLanguage: regions[0]?.script === 'Telugu' ? 'Telugu' : regions[0]?.script === 'Devanagari' ? 'Hindi' : 'English',
      scriptsDetected: Array.from(new Set(regions.map((r) => r.script))),
      handwritingPercentage: 0,
      averageConfidence: 1.0,
      summary: `Plain text file ingested (${lines.length} non-empty lines).`,
      page: {
        pageNumber,
        imageUrl,
        mimeType,
        qualityScore: 100,
        rawText: text,
        markdownText: text,
        languages: [{ language: 'UTF-8 Text', script: regions[0]?.script || 'Latin', percentage: 100, confidence: 1.0 }],
        handwritingDetected: false,
        averageConfidence: 1.0,
        regions,
        tables: [],
        equations: [],
        characterDisambiguations: [],
      },
    };
  }

  return null;
}

/** Multimodal Gemini OCR & document intelligence for images and PDFs. */
export async function runGeminiOcr(params: {
  buffer: Buffer;
  mimeType: string;
  fileName: string;
  ocrProfile: string;
  mode: string;
  imageUrl?: string;
  pageNumber?: number;
  languageHints?: string[];
}): Promise<OcrInferenceOutput> {
  const { buffer, mimeType, fileName, ocrProfile, mode, imageUrl, pageNumber = 1, languageHints = [] } = params;
  const ext = fileName.split('.').pop()?.toLowerCase() || '';
  const ai = getAiClient();
  const base64Data = buffer.toString('base64');
  const isPdf = mimeType === 'application/pdf' || ext === 'pdf';
  const inputBlock = isPdf
    ? { type: 'document' as const, mime_type: 'application/pdf', data: base64Data }
    : { type: 'image' as const, mime_type: mimeType.startsWith('image/') ? mimeType : 'image/png', data: base64Data };

  const systemInstruction = `You are Scriptum AI's Universal OCR & Document Intelligence Engine.
Perform high-precision optical character recognition, handwriting recognition, script & language identification, layout reconstruction, table extraction, and mathematical equation extraction.
CRITICAL RULES:
1. Extract ONLY what is actually visible in the document. NEVER fabricate or invent text if a region is illegible; mark uncertain spans in uncertainSpans and give alternatives.
2. Support all multilingual scripts accurately in native Unicode (English, Telugu తెలుగు, Hindi हिन्दी, Tamil, Kannada, Malayalam, Marathi, Bengali, Gujarati, Punjabi, Urdu, Sanskrit, Arabic, Chinese, Japanese, Korean, Russian, European languages). Preserve exact native script characters without transliterating unless present in source.
3. For regions, estimate normalized bounding boxes bbox {x, y, width, height} on a 0 to 100 scale representing percentages of page width/height.
4. Set region type accurately from: title, heading, subheading, paragraph, list, table, equation, caption, footnote, header, footer, page_number, handwriting, signature, stamp, diagram.
5. Note any ambiguous characters (O/0, I/l/1, B/8, S/5, Z/2 or faint handwritten glyphs) in characterDisambiguations with realistic candidate confidences (0.0 to 1.0).
6. Output valid JSON matching the requested schema.`;

  const prompt = `Analyze this uploaded document ("${fileName}").
OCR Profile: ${ocrProfile}.
Workspace Mode: ${mode}.${languageHints.length ? `\nExpected languages (hint from the user, still report what is actually present): ${languageHints.join(', ')}.` : ''}
Extract complete text, multilingual script breakdown, layout regions with normalized 0-100 bounding boxes, tables, mathematical equations (with LaTeX), character disambiguations, and${mode === 'library' || ocrProfile === 'book' ? ' complete book metadata and chapter hierarchy in bookMetadata' : ' any structural metadata if present'}.`;

  const interaction = await ai.interactions.create({
    model: OCR_MODEL,
    system_instruction: systemInstruction,
    input: [
      inputBlock,
      { type: 'text', text: prompt },
    ],
    store: false,
    response_format: {
      type: 'text',
      mime_type: 'application/json',
      schema: OCR_PAGE_SCHEMA,
    },
  }, REQUEST_OPTIONS);

  const parsed = parseModelJson<{
    primaryLanguage: string;
    scriptsDetected: string[];
    languages: LanguageDetectionSummary[];
    qualityScore: number;
    handwritingDetected: boolean;
    handwritingPercentage: number;
    averageConfidence: number;
    rawText: string;
    markdownText: string;
    summary: string;
    regions: TextRegion[];
    tables: Omit<ExtractedTable, 'pageNumber'>[];
    equations: Omit<ExtractedEquation, 'pageNumber'>[];
    characterDisambiguations: CharacterAlternative[];
    bookMetadata?: BookStructureMetadata;
  }>(interaction.output_text, 'OCR');

  // Never invent confidence/quality values: missing values are reported as 0 so the UI flags them for review.
  const avgConfidence = clamp01(parsed.averageConfidence);
  return {
    primaryLanguage: parsed.primaryLanguage || 'Unknown',
    scriptsDetected: parsed.scriptsDetected?.length ? parsed.scriptsDetected : [],
    handwritingPercentage: Math.min(100, Math.max(0, Number(parsed.handwritingPercentage) || 0)),
    averageConfidence: avgConfidence,
    summary: parsed.summary || 'Document processed successfully.',
    bookMetadata: parsed.bookMetadata,
    page: {
      pageNumber,
      imageUrl,
      mimeType,
      qualityScore: Math.min(100, Math.max(0, Number(parsed.qualityScore) || 0)),
      rawText: parsed.rawText || '',
      markdownText: parsed.markdownText || parsed.rawText || '',
      languages: parsed.languages || [],
      handwritingDetected: Boolean(parsed.handwritingDetected),
      averageConfidence: avgConfidence,
      regions: (parsed.regions || []).map((r, i) => ({
        ...r,
        confidence: clamp01(r.confidence),
        id: r.id || `reg_${i + 1}`,
        readingOrder: r.readingOrder ?? i + 1,
        bbox: r.bbox || { x: 8, y: 10 + i * 10, width: 84, height: 8 },
      })),
      tables: (parsed.tables || []).map((t, i) => ({
        ...t,
        id: t.id || `tbl_${i + 1}`,
        pageNumber,
      })),
      equations: (parsed.equations || []).map((eq, i) => ({
        ...eq,
        id: eq.id || `eq_${i + 1}`,
        pageNumber,
      })),
      characterDisambiguations: parsed.characterDisambiguations || [],
      engine: 'cloud',
    },
  };
}

export async function detectLanguageInference(params: {
  buffer?: Buffer;
  mimeType?: string;
  text?: string;
}) {
  const ai = getAiClient();
  const inputBlocks: Array<
    | { type: 'text'; text: string }
    | { type: 'image'; mime_type: string; data: string }
    | { type: 'document'; mime_type: string; data: string }
  > = [];

  if (params.buffer && params.mimeType) {
    const isPdf = params.mimeType === 'application/pdf';
    inputBlocks.push(
      isPdf
        ? { type: 'document', mime_type: 'application/pdf', data: params.buffer.toString('base64') }
        : { type: 'image', mime_type: params.mimeType, data: params.buffer.toString('base64') },
    );
  }

  inputBlocks.push({
    type: 'text',
    text: params.text
      ? `Detect all languages and scripts in this text:\n\n${params.text}`
      : 'Detect all languages and writing scripts present in this document.',
  });

  const interaction = await ai.interactions.create({
    model: OCR_MODEL,
    input: inputBlocks,
    store: false,
    response_format: {
      type: 'text',
      mime_type: 'application/json',
      schema: {
        type: 'object',
        properties: {
          primaryLanguage: { type: 'string' },
          languages: {
            type: 'array',
            items: {
              type: 'object',
              properties: {
                language: { type: 'string' },
                script: { type: 'string' },
                percentage: { type: 'number' },
                confidence: { type: 'number' },
              },
              required: ['language', 'script', 'percentage', 'confidence'],
            },
          },
          isMultilingual: { type: 'boolean' },
        },
        required: ['primaryLanguage', 'languages', 'isMultilingual'],
      },
    },
  }, REQUEST_OPTIONS);

  return parseModelJson<Record<string, unknown>>(interaction.output_text, 'Language detection');
}

const EXAM_EVAL_SCHEMA = {
  type: 'object',
  properties: {
    studentName: { type: 'string' },
    rollNumber: { type: 'string' },
    admissionNumber: { type: 'string' },
    className: { type: 'string' },
    section: { type: 'string' },
    subject: { type: 'string' },
    identificationConfidence: { type: 'number' },
    evaluations: {
      type: 'array',
      items: {
        type: 'object',
        properties: {
          questionId: { type: 'string' },
          questionNumber: { type: 'string' },
          extractedAnswer: { type: 'string' },
          crossedOutDetected: { type: 'boolean' },
          recognitionConfidence: { type: 'number' },
          aiSuggestedMarks: { type: 'number' },
          maxMarks: { type: 'number' },
          conceptCoveragePercent: { type: 'number' },
          logicalStepsValid: { type: 'boolean' },
          mathematicalAccuracy: { type: 'string' },
          missingContent: { type: 'array', items: { type: 'string' } },
          incorrectContent: { type: 'array', items: { type: 'string' } },
          aiExplanation: { type: 'string' },
        },
        required: [
          'questionId',
          'questionNumber',
          'extractedAnswer',
          'crossedOutDetected',
          'recognitionConfidence',
          'aiSuggestedMarks',
          'maxMarks',
          'conceptCoveragePercent',
          'logicalStepsValid',
          'mathematicalAccuracy',
          'missingContent',
          'incorrectContent',
          'aiExplanation',
        ],
      },
    },
  },
  required: [
    'studentName',
    'rollNumber',
    'admissionNumber',
    'className',
    'section',
    'subject',
    'identificationConfidence',
    'evaluations',
  ],
};

export async function evaluateExamAnswerSheet(params: {
  buffer?: Buffer;
  mimeType?: string;
  rawTextFallback?: string;
  questions: ExamQuestionRule[];
  defaultClassName: string;
  defaultSection: string;
  defaultSubject: string;
}) {
  const ai = getAiClient();
  const inputBlocks: Array<
    | { type: 'text'; text: string }
    | { type: 'image'; mime_type: string; data: string }
    | { type: 'document'; mime_type: string; data: string }
  > = [];

  if (params.buffer && params.mimeType) {
    const isPdf = params.mimeType === 'application/pdf';
    inputBlocks.push(
      isPdf
        ? { type: 'document', mime_type: 'application/pdf', data: params.buffer.toString('base64') }
        : { type: 'image', mime_type: params.mimeType, data: params.buffer.toString('base64') },
    );
  }

  const rubricSummary = params.questions
    .map(
      (q) =>
        `Question ${q.questionNumber} (id: ${q.id}, maxMarks: ${q.maxMarks}, partialCredit: ${q.partialCreditAllowed}):
Prompt: ${q.prompt}
Reference Answer: ${q.referenceAnswer}
Required Key Concepts: ${q.keyConcepts.join(', ')}
Marking Scheme: ${q.markingScheme}`,
    )
    .join('\n\n');

  inputBlocks.push({
    type: 'text',
    text: `${params.rawTextFallback ? `Transcribed Answer Sheet Text:\n${params.rawTextFallback}\n\n` : ''}Extract student identification (Name, Roll Number, Admission Number, Class, Section, Subject — default class "${params.defaultClassName}", section "${params.defaultSection}", subject "${params.defaultSubject}" if missing) and recognize each student answer on the sheet, mapping it to the exact questionId in the marking rubric below.

MARKING RUBRIC:
${rubricSummary}

Evaluate semantic understanding, concept coverage, mathematical steps, partial credit, missing content, and crossed-out answers. Never award marks exceeding maxMarks. Provide a clear, objective teacher-facing explanation for every question.`,
  });

  const interaction = await ai.interactions.create({
    model: OCR_MODEL,
    system_instruction:
      'You are an academic examination evaluation engine assisting teachers. Transcribe handwritten or printed student answers faithfully, check mathematical and conceptual correctness against the marking rubric, identify crossed-out answers or low-confidence handwriting, and propose provisional marks with transparent reasoning.',
    input: inputBlocks,
    store: false,
    response_format: {
      type: 'text',
      mime_type: 'application/json',
      schema: EXAM_EVAL_SCHEMA,
    },
  }, REQUEST_OPTIONS);

  const parsed = parseModelJson<{
    studentName: string;
    rollNumber: string;
    admissionNumber: string;
    className: string;
    section: string;
    subject: string;
    identificationConfidence: number;
    evaluations: Array<Omit<QuestionEvaluation, 'teacherMarks' | 'teacherComment' | 'status'>>;
  }>(interaction.output_text, 'Answer sheet evaluation');

  // Map model output back onto the authoritative rubric. Max marks always come from the rubric,
  // never from the model, and every rubric question gets exactly one evaluation row.
  const modelEvals = parsed.evaluations || [];
  const evaluations: QuestionEvaluation[] = params.questions.map((q) => {
    const ev =
      modelEvals.find((e) => e.questionId === q.id) ||
      modelEvals.find((e) => String(e.questionNumber).trim() === String(q.questionNumber).trim());
    if (!ev) {
      return {
        questionId: q.id,
        questionNumber: q.questionNumber,
        extractedAnswer: '',
        crossedOutDetected: false,
        recognitionConfidence: 0,
        aiSuggestedMarks: 0,
        maxMarks: q.maxMarks,
        conceptCoveragePercent: 0,
        logicalStepsValid: false,
        mathematicalAccuracy: 'Not evaluated',
        missingContent: [],
        incorrectContent: [],
        aiExplanation: 'No answer was recognized for this question. Please verify the answer sheet manually.',
        teacherMarks: null,
        teacherComment: '',
        status: 'PENDING_REVIEW' as const,
      };
    }
    let marks = Math.min(q.maxMarks, Math.max(0, Number(ev.aiSuggestedMarks) || 0));
    if (!q.partialCreditAllowed && marks < q.maxMarks) marks = 0;
    return {
      ...ev,
      questionId: q.id,
      questionNumber: q.questionNumber,
      maxMarks: q.maxMarks,
      aiSuggestedMarks: marks,
      recognitionConfidence: clamp01(ev.recognitionConfidence),
      conceptCoveragePercent: Math.min(100, Math.max(0, Number(ev.conceptCoveragePercent) || 0)),
      missingContent: ev.missingContent || [],
      incorrectContent: ev.incorrectContent || [],
      teacherMarks: null,
      teacherComment: '',
      status: 'PENDING_REVIEW' as const,
    };
  });

  return {
    ...parsed,
    identificationConfidence: clamp01(parsed.identificationConfidence),
    evaluations,
  };
}
