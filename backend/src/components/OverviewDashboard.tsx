import React, { useState } from 'react';
import {
  ArrowRight,
  BookOpen,
  FileCheck2,
  FileText,
  GraduationCap,
  Layers,
  ScanText,
  ShieldCheck,
  Upload,
} from 'lucide-react';
import type {
  ExportJobRecord,
  OcrDocument,
  PlatformOverviewStats,
  WorkspaceMode,
} from '../types/platform';

interface OverviewDashboardProps {
  overview: PlatformOverviewStats | null;
  organization: {
    id: string;
    name: string;
    workspaceMode: WorkspaceMode;
    planId: string;
    pageQuota: number;
    pagesUsed: number;
  };
  documents: OcrDocument[];
  exports: ExportJobRecord[];
  onSwitchMode: (mode: WorkspaceMode) => void;
  onNavigate: (tab: string) => void;
  onOpenDocument: (docId: string) => void;
}

const SUPPORTED_SCRIPTS = [
  { language: 'English', script: 'Latin', printed: 'Supported', handwriting: 'Supported' },
  { language: 'Telugu (తెలుగు)', script: 'Telugu', printed: 'Supported', handwriting: 'Supported' },
  { language: 'Hindi (हिन्दी)', script: 'Devanagari', printed: 'Supported', handwriting: 'Supported' },
  { language: 'Tamil (தமிழ்)', script: 'Tamil', printed: 'Supported', handwriting: 'Supported' },
  { language: 'Kannada (ಕನ್ನಡ)', script: 'Kannada', printed: 'Supported', handwriting: 'Supported' },
  { language: 'Malayalam (മലയാളം)', script: 'Malayalam', printed: 'Supported', handwriting: 'Supported' },
  { language: 'Marathi / Sanskrit', script: 'Devanagari', printed: 'Supported', handwriting: 'Supported' },
  { language: 'Bengali / Gujarati / Punjabi', script: 'Indic', printed: 'Supported', handwriting: 'Beta' },
  { language: 'Urdu / Arabic', script: 'Arabic', printed: 'Supported', handwriting: 'Beta' },
  { language: 'Chinese / Japanese / Korean', script: 'CJK', printed: 'Supported', handwriting: 'Beta' },
  { language: 'French / German / Spanish / Russian', script: 'Latin / Cyrillic', printed: 'Supported', handwriting: 'Supported' },
];

export const OverviewDashboard: React.FC<OverviewDashboardProps> = ({
  overview,
  organization,
  documents,
  exports,
  onSwitchMode,
  onNavigate,
  onOpenDocument,
}) => {
  const [showLanguageRegistry, setShowLanguageRegistry] = useState(false);

  const quotaPct =
    organization.pageQuota > 0
      ? Math.min(100, Math.round((organization.pagesUsed / organization.pageQuota) * 100))
      : 0;

  return (
    <div className="space-y-6">
      {/* Contextual Hero / Mode Strip */}
      <div className="bg-white border border-slate-200 rounded-xl p-6 flex flex-col lg:flex-row lg:items-center lg:justify-between gap-6">
        <div className="space-y-1.5 max-w-2xl">
          <p className="text-xs font-medium text-blue-700">
            Universal OCR & Document Intelligence Platform
          </p>
          <h1 className="text-2xl font-semibold tracking-tight text-slate-900">
            {organization.name}
          </h1>
          <p className="text-sm text-slate-600 leading-relaxed">
            Multilingual printed and handwritten recognition, library digitization, teacher-verified
            examination evaluation, and real-time document reconstruction.
          </p>
        </div>

        <div className="flex flex-col sm:flex-row items-stretch sm:items-center gap-3 shrink-0">
          <div className="inline-flex items-center p-1 bg-slate-100 rounded-lg border border-slate-200">
            {(['general', 'library', 'school'] as WorkspaceMode[]).map((mode) => (
              <button
                key={mode}
                type="button"
                onClick={() => onSwitchMode(mode)}
                className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 capitalize ${
                  organization.workspaceMode === mode
                    ? 'bg-white text-slate-900 shadow-xs'
                    : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                {mode === 'general' ? 'General OCR' : mode === 'library' ? 'Library' : 'School'}
              </button>
            ))}
          </div>

          <button
            type="button"
            onClick={() => onNavigate('ocr')}
            className="inline-flex items-center justify-center gap-2 px-4 py-2 bg-blue-700 hover:bg-blue-800 text-white text-sm font-medium rounded-lg transition-colors whitespace-nowrap shrink-0"
          >
            <Upload className="w-4 h-4" />
            New OCR Job
          </button>
        </div>
      </div>

      {/* 4-Column KPI Strip */}
      <div className="grid grid-cols-1 sm:grid-cols-2 xl:grid-cols-4 gap-4">
        <div className="bg-white border border-slate-200 rounded-xl p-5">
          <div className="flex items-center justify-between text-xs text-slate-500">
            <span>Documents Processed</span>
            <FileText className="w-4 h-4 text-slate-400" />
          </div>
          <div className="mt-2 flex items-baseline justify-between">
            <span className="text-2xl font-semibold text-slate-900 tabular-nums">
              {overview?.totalDocuments ?? 0}
            </span>
            <span className="text-xs text-slate-500 tabular-nums">
              {overview?.totalPages ?? 0} pages recognized
            </span>
          </div>
        </div>

        <div className="bg-white border border-slate-200 rounded-xl p-5">
          <div className="flex items-center justify-between text-xs text-slate-500">
            <span>Mean OCR Confidence</span>
            <ScanText className="w-4 h-4 text-slate-400" />
          </div>
          <div className="mt-2 flex items-baseline justify-between">
            <span className="text-2xl font-semibold text-slate-900 tabular-nums">
              {overview && overview.completedJobs > 0
                ? `${Math.round(overview.averageConfidence * 100)}%`
                : '—'}
            </span>
            <span className="text-xs text-slate-500 tabular-nums">
              {overview?.activeQueueCount ?? 0} active in queue
            </span>
          </div>
        </div>

        <div className="bg-white border border-slate-200 rounded-xl p-5">
          <div className="flex items-center justify-between text-xs text-slate-500">
            <span>
              {organization.workspaceMode === 'school'
                ? 'Exam Sheets Evaluated'
                : 'Books & Archives'}
            </span>
            {organization.workspaceMode === 'school' ? (
              <GraduationCap className="w-4 h-4 text-slate-400" />
            ) : (
              <BookOpen className="w-4 h-4 text-slate-400" />
            )}
          </div>
          <div className="mt-2 flex items-baseline justify-between">
            <span className="text-2xl font-semibold text-slate-900 tabular-nums">
              {organization.workspaceMode === 'school'
                ? overview?.totalAnswerSheets ?? 0
                : overview?.totalBooksDigitized ?? 0}
            </span>
            <span className="text-xs text-slate-500 tabular-nums">
              {organization.workspaceMode === 'school'
                ? `${overview?.approvedResultsCount ?? 0} teacher approved`
                : `${overview?.totalExports ?? 0} verified exports`}
            </span>
          </div>
        </div>

        <div className="bg-white border border-slate-200 rounded-xl p-5">
          <div className="flex items-center justify-between text-xs text-slate-500">
            <span>Monthly Page Quota</span>
            <ShieldCheck className="w-4 h-4 text-slate-400" />
          </div>
          <div className="mt-2 flex items-baseline justify-between">
            <span className="text-2xl font-semibold text-slate-900 tabular-nums">
              {organization.pagesUsed}
              <span className="text-sm font-normal text-slate-500"> / {organization.pageQuota}</span>
            </span>
            <span className="text-xs text-slate-500 tabular-nums">{quotaPct}% used</span>
          </div>
          <div className="mt-2.5 h-1.5 w-full bg-slate-100 rounded-full overflow-hidden">
            <div
              className="h-full bg-blue-700 rounded-full transition-all"
              style={{ width: `${quotaPct}%` }}
            />
          </div>
        </div>
      </div>

      {/* Primary Workflow Launchers */}
      <div className="grid grid-cols-1 md:grid-cols-3 gap-4">
        <button
          type="button"
          onClick={() => onNavigate('ocr')}
          className="text-left bg-white border border-slate-200 hover:border-blue-300 rounded-xl p-5 transition-colors group"
        >
          <div className="flex items-center justify-between">
            <span className="text-sm font-semibold text-slate-900">OCR & Preprocessing Studio</span>
            <ArrowRight className="w-4 h-4 text-slate-400 group-hover:text-blue-700 transition-colors" />
          </div>
          <p className="mt-1.5 text-xs text-slate-600 leading-relaxed">
            Upload scans, PDFs, spreadsheets, or capture via camera. Run contrast/deskew CV filters
            and inspect bounding boxes.
          </p>
          <p className="mt-3 text-xs text-slate-500">
            Printed · Cursive Handwriting · Tables · Equations
          </p>
        </button>

        <button
          type="button"
          onClick={() => onNavigate('library')}
          className="text-left bg-white border border-slate-200 hover:border-blue-300 rounded-xl p-5 transition-colors group"
        >
          <div className="flex items-center justify-between">
            <span className="text-sm font-semibold text-slate-900">Library Digitization</span>
            <ArrowRight className="w-4 h-4 text-slate-400 group-hover:text-blue-700 transition-colors" />
          </div>
          <p className="mt-1.5 text-xs text-slate-600 leading-relaxed">
            Extract book metadata, chapters, and bibliography. Search across full-text archives and
            export chapter ZIP bundles.
          </p>
          <p className="mt-3 text-xs text-slate-500">
            {overview?.totalBooksDigitized ?? 0} books indexed · Full-text search
          </p>
        </button>

        <button
          type="button"
          onClick={() => onNavigate('exams')}
          className="text-left bg-white border border-slate-200 hover:border-blue-300 rounded-xl p-5 transition-colors group"
        >
          <div className="flex items-center justify-between">
            <span className="text-sm font-semibold text-slate-900">Examination Evaluation</span>
            <ArrowRight className="w-4 h-4 text-slate-400 group-hover:text-blue-700 transition-colors" />
          </div>
          <p className="mt-1.5 text-xs text-slate-600 leading-relaxed">
            Evaluate handwritten answer scripts against marking schemes with 3-panel teacher
            verification and immutable audit logs.
          </p>
          <p className="mt-3 text-xs text-slate-500">
            {overview?.totalAnswerSheets ?? 0} scripts · Teacher approval enforced
          </p>
        </button>
      </div>

      {/* Main Content Split: Recent Documents + Language Distribution */}
      <div className="grid grid-cols-1 lg:grid-cols-3 gap-6">
        <div className="lg:col-span-2 bg-white border border-slate-200 rounded-xl overflow-hidden">
          <div className="px-5 py-4 border-b border-slate-200 flex items-center justify-between">
            <div>
              <h2 className="text-sm font-semibold text-slate-900">Recent OCR Processing Jobs</h2>
              <p className="text-xs text-slate-500">
                Real-time backend extraction history and confidence audit
              </p>
            </div>
            <button
              type="button"
              onClick={() => onNavigate('ocr')}
              className="text-xs font-medium text-blue-700 hover:text-blue-800 whitespace-nowrap shrink-0"
            >
              Open Workspace
            </button>
          </div>

          {documents.length === 0 ? (
            <div className="p-10 text-center space-y-3">
              <Layers className="w-8 h-8 text-slate-300 mx-auto" />
              <div className="space-y-1">
                <p className="text-sm font-medium text-slate-900">No documents processed yet</p>
                <p className="text-xs text-slate-500 max-w-md mx-auto">
                  Upload a scanned page, handwritten note, PDF, CSV, or XLSX spreadsheet in the OCR
                  Workspace to run real-time extraction.
                </p>
              </div>
              <button
                type="button"
                onClick={() => onNavigate('ocr')}
                className="inline-flex items-center gap-2 px-4 py-2 bg-blue-700 hover:bg-blue-800 text-white text-xs font-medium rounded-lg transition-colors"
              >
                <Upload className="w-3.5 h-3.5" />
                Upload First Document
              </button>
            </div>
          ) : (
            <div className="overflow-x-auto">
              <table className="w-full text-left border-collapse">
                <thead>
                  <tr className="border-b border-slate-200 bg-slate-50 text-xs font-medium text-slate-500">
                    <th className="py-2.5 px-4">Document</th>
                    <th className="py-2.5 px-4">Language</th>
                    <th className="py-2.5 px-4">Status</th>
                    <th className="py-2.5 px-4 text-right">Confidence</th>
                    <th className="py-2.5 px-4 text-right">Action</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 text-xs">
                  {documents.slice(0, 8).map((doc) => (
                    <tr key={doc.id} className="hover:bg-slate-50 transition-colors">
                      <td className="py-2.5 px-4 font-medium text-slate-900 max-w-[220px] truncate">
                        {doc.fileName}
                      </td>
                      <td className="py-2.5 px-4 text-slate-600">{doc.primaryLanguage}</td>
                      <td className="py-2.5 px-4">
                        <span
                          className={`font-medium ${
                            doc.status === 'COMPLETED'
                              ? 'text-emerald-700'
                              : doc.status === 'FAILED'
                                ? 'text-red-700'
                                : 'text-blue-700'
                          }`}
                        >
                          {doc.status}
                        </span>
                      </td>
                      <td className="py-2.5 px-4 text-right text-slate-700 tabular-nums">
                        {doc.status === 'COMPLETED'
                          ? `${Math.round(doc.averageConfidence * 100)}%`
                          : `${doc.progress}%`}
                      </td>
                      <td className="py-2.5 px-4 text-right">
                        <button
                          type="button"
                          onClick={() => onOpenDocument(doc.id)}
                          className="text-blue-700 hover:underline font-medium"
                        >
                          Inspect
                        </button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          )}
        </div>

        {/* Right Column: Language Distribution & Verified Exports */}
        <div className="space-y-6">
          <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
            <div className="flex items-center justify-between">
              <h2 className="text-sm font-semibold text-slate-900">Language Distribution</h2>
              <button
                type="button"
                onClick={() => setShowLanguageRegistry(!showLanguageRegistry)}
                className="text-xs font-medium text-blue-700 hover:underline"
              >
                {showLanguageRegistry ? 'Hide Registry' : 'View Scripts'}
              </button>
            </div>

            {overview && overview.languageDistribution.length > 0 ? (
              <div className="space-y-3">
                {overview.languageDistribution.map((item) => (
                  <div key={item.language} className="space-y-1">
                    <div className="flex justify-between text-xs">
                      <span className="font-medium text-slate-800">{item.language}</span>
                      <span className="text-slate-500 tabular-nums">
                        {item.pages} pg · {item.percentage}%
                      </span>
                    </div>
                    <div className="h-1.5 bg-slate-100 rounded-full overflow-hidden">
                      <div
                        className="h-full bg-blue-700 rounded-full"
                        style={{ width: `${item.percentage}%` }}
                      />
                    </div>
                  </div>
                ))}
              </div>
            ) : (
              <p className="text-xs text-slate-500 leading-relaxed">
                Language and Unicode script statistics appear automatically as documents are
                processed. Supports English, Telugu, Hindi, Tamil, Kannada, Malayalam, Arabic, CJK,
                and European scripts.
              </p>
            )}
          </div>

          <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
            <div className="flex items-center justify-between">
              <h2 className="text-sm font-semibold text-slate-900">Recent Verified Exports</h2>
              <button
                type="button"
                onClick={() => onNavigate('export')}
                className="text-xs font-medium text-blue-700 hover:underline"
              >
                Export Studio
              </button>
            </div>
            {exports.length === 0 ? (
              <p className="text-xs text-slate-500">
                No exported files yet. Customize page layout, fonts, and formats in Export Studio.
              </p>
            ) : (
              <div className="divide-y divide-slate-100">
                {exports.slice(0, 4).map((exp) => (
                  <div key={exp.id} className="py-2 flex items-center justify-between gap-3">
                    <div className="min-w-0">
                      <p className="text-xs font-medium text-slate-900 truncate">{exp.fileName}</p>
                      <p className="text-xs text-slate-500 tabular-nums">
                        {exp.format} · {(exp.fileSizeBytes / 1024).toFixed(1)} KB · {exp.pageCount} pg
                      </p>
                    </div>
                    <a
                      href={exp.downloadUrl}
                      className="inline-flex items-center gap-1 text-xs font-medium text-blue-700 hover:underline shrink-0"
                    >
                      <FileCheck2 className="w-3.5 h-3.5" />
                      Download
                    </a>
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Expandable Supported Language Registry Table */}
      {showLanguageRegistry && (
        <div className="bg-white border border-slate-200 rounded-xl overflow-hidden">
          <div className="px-5 py-4 border-b border-slate-200">
            <h2 className="text-sm font-semibold text-slate-900">
              Extensible Language & Script Registry
            </h2>
            <p className="text-xs text-slate-500">
              Automatic detection across single-language and mixed-script pages
            </p>
          </div>
          <div className="overflow-x-auto">
            <table className="w-full text-left border-collapse text-xs">
              <thead>
                <tr className="bg-slate-50 border-b border-slate-200 text-slate-500 font-medium">
                  <th className="py-2.5 px-4">Language</th>
                  <th className="py-2.5 px-4">Writing Script</th>
                  <th className="py-2.5 px-4">Printed OCR</th>
                  <th className="py-2.5 px-4">Handwriting OCR</th>
                </tr>
              </thead>
              <tbody className="divide-y divide-slate-100">
                {SUPPORTED_SCRIPTS.map((row) => (
                  <tr key={row.language}>
                    <td className="py-2.5 px-4 font-medium text-slate-900">{row.language}</td>
                    <td className="py-2.5 px-4 text-slate-600">{row.script}</td>
                    <td className="py-2.5 px-4 text-emerald-700 font-medium">{row.printed}</td>
                    <td className="py-2.5 px-4 text-slate-700">{row.handwriting}</td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </div>
  );
};
