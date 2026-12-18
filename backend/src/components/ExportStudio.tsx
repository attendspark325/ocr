import React, { useMemo, useState } from 'react';
import {
  CheckCircle2,
  Download,
  FileText,
  Loader2,
  Redo2,
  RotateCcw,
  Undo2,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import type {
  ExportFormat,
  ExportJobRecord,
  ExportSettings,
  OcrDocument,
  PageSize,
} from '../types/platform';

interface ExportStudioProps {
  documents: OcrDocument[];
  exports: ExportJobRecord[];
  initialDocId: string | null;
  onRefresh: () => Promise<void>;
  onNavigateToOcr: () => void;
}

const DEFAULT_SETTINGS: ExportSettings = {
  format: 'PDF',
  presetName: 'Standard Document',
  pageSize: 'A4',
  customWidthMm: 210,
  customHeightMm: 297,
  orientation: 'portrait',
  columns: 1,
  marginsMm: { top: 20, right: 18, bottom: 20, left: 18 },
  fontFamily: 'Plus Jakarta Sans',
  fontSizePt: 11,
  lineHeight: 1.5,
  letterSpacingPx: 0,
  paragraphSpacingPt: 8,
  textAlign: 'left',
  textColor: '#0F172A',
  headingColor: '#1E3A8A',
  tableHeaderColor: '#F1F5F9',
  backgroundColor: '#FFFFFF',
  borderColor: '#CBD5E1',
  headerText: 'Scriptum AI — Verified Document Export',
  footerText: 'Digitized Archive',
  showPageNumbers: true,
  watermarkText: '',
  showTableBorders: true,
  includeTables: true,
  includeEquations: true,
  includeHeadersFooters: true,
  includeMetadata: true,
  pdfSearchableLayer: true,
  pdfCompression: 'standard',
  docxIncludeToc: true,
  xlsxFreezeHeader: true,
  xlsxAutoFilter: true,
  pptxChapterSlides: true,
  csvDelimiter: ',',
};

const PRESETS: Array<{ label: string; group: string; patch: Partial<ExportSettings> }> = [
  {
    label: 'Complete Book (Library)',
    group: 'Library',
    patch: {
      presetName: 'Complete Book',
      format: 'DOCX',
      pageSize: 'A5',
      orientation: 'portrait',
      fontFamily: 'Noto Serif',
      fontSizePt: 11,
      lineHeight: 1.6,
      textAlign: 'justify',
      headingColor: '#0F172A',
      showPageNumbers: true,
      headerText: 'Digital Library Edition',
    },
  },
  {
    label: 'Research Paper (2-Col)',
    group: 'Library',
    patch: {
      presetName: 'Research Paper',
      format: 'PDF',
      pageSize: 'A4',
      columns: 2,
      fontFamily: 'Times New Roman',
      fontSizePt: 10,
      lineHeight: 1.4,
      textAlign: 'justify',
    },
  },
  {
    label: 'Student Marksheet (School)',
    group: 'School',
    patch: {
      presetName: 'Student Marksheet',
      format: 'PDF',
      pageSize: 'A4',
      columns: 1,
      fontFamily: 'Plus Jakarta Sans',
      fontSizePt: 10.5,
      headingColor: '#1D4ED8',
      tableHeaderColor: '#EFF6FF',
      headerText: 'Official Academic Evaluation Report',
      watermarkText: 'VERIFIED',
    },
  },
  {
    label: 'Class Ledger (Excel)',
    group: 'School',
    patch: {
      presetName: 'Class Ledger',
      format: 'XLSX',
      xlsxFreezeHeader: true,
      xlsxAutoFilter: true,
      includeTables: true,
    },
  },
];

const PAGE_DIMENSIONS_MM: Record<string, [number, number]> = {
  A4: [210, 297],
  A3: [297, 420],
  A5: [148, 210],
  Letter: [215.9, 279.4],
  Legal: [215.9, 355.6],
};

export const ExportStudio: React.FC<ExportStudioProps> = ({
  documents,
  exports,
  initialDocId,
  onRefresh,
  onNavigateToOcr,
}) => {
  const completedDocs = documents.filter((d) => d.status === 'COMPLETED');
  const [selectedDocId, setSelectedDocId] = useState<string>(
    initialDocId || completedDocs[0]?.id || '',
  );

  const [history, setHistory] = useState<ExportSettings[]>([DEFAULT_SETTINGS]);
  const [historyIdx, setHistoryIdx] = useState(0);
  const settings = history[historyIdx];

  const [previewZoom, setPreviewZoom] = useState(0.75);
  const [previewPageIdx, setPreviewPageIdx] = useState(0);
  const [exportStatus, setExportStatus] = useState<'IDLE' | 'VALIDATING' | 'EXPORTING' | 'VALIDATING_OUTPUT' | 'COMPLETED' | 'FAILED'>('IDLE');
  const [latestJob, setLatestJob] = useState<ExportJobRecord | null>(null);
  const [exportError, setExportError] = useState<string | null>(null);

  const activeDoc =
    completedDocs.find((d) => d.id === selectedDocId) || completedDocs[0] || null;

  const updateSettings = (patch: Partial<ExportSettings>) => {
    const next = { ...settings, ...patch };
    const sliced = history.slice(0, historyIdx + 1);
    setHistory([...sliced, next]);
    setHistoryIdx(sliced.length);
  };

  const canUndo = historyIdx > 0;
  const canRedo = historyIdx < history.length - 1;

  const pageGeometry = useMemo(() => {
    const base = PAGE_DIMENSIONS_MM[settings.pageSize] || [
      settings.customWidthMm || 210,
      settings.customHeightMm || 297,
    ];
    const widthMm =
      settings.orientation === 'landscape' ? Math.max(base[0], base[1]) : Math.min(base[0], base[1]);
    const heightMm =
      settings.orientation === 'landscape' ? Math.min(base[0], base[1]) : Math.max(base[0], base[1]);
    // 1 mm ~ 3.2px at 100% preview scale
    return {
      widthMm,
      heightMm,
      pxWidth: Math.round(widthMm * 3.2),
      pxHeight: Math.round(heightMm * 3.2),
    };
  }, [settings.pageSize, settings.customWidthMm, settings.customHeightMm, settings.orientation]);

  const handleGenerateExport = async () => {
    if (!activeDoc) return;
    setExportError(null);
    setExportStatus('VALIDATING');
    try {
      setTimeout(() => setExportStatus((s) => (s === 'VALIDATING' ? 'EXPORTING' : s)), 250);
      const res = await fetch('/api/v1/export/create', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ documentId: activeDoc.id, settings }),
      });
      setExportStatus('VALIDATING_OUTPUT');
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || 'Export generation failed');
      setLatestJob(data.exportJob);
      setExportStatus('COMPLETED');
      await onRefresh();
    } catch (err) {
      setExportError(err instanceof Error ? err.message : 'Export failed');
      setExportStatus('FAILED');
    }
  };

  const activePage = activeDoc?.pages?.[previewPageIdx] || activeDoc?.pages?.[0] || null;

  return (
    <div className="space-y-4">
      {/* Top Toolbar */}
      <div className="bg-white border border-slate-200 rounded-xl p-4 flex flex-wrap items-center justify-between gap-4">
        <div className="flex flex-wrap items-center gap-3">
          <div>
            <h1 className="text-base font-semibold text-slate-900">Real-Time Export Studio</h1>
            <p className="text-xs text-slate-500">
              Live synchronized preview using actual extracted document content
            </p>
          </div>
          {completedDocs.length > 0 && (
            <select
              value={activeDoc?.id || ''}
              onChange={(e) => {
                setSelectedDocId(e.target.value);
                setPreviewPageIdx(0);
              }}
              className="text-xs border border-slate-200 rounded-lg px-3 py-1.5 bg-white font-medium text-slate-900 max-w-[260px]"
            >
              {completedDocs.map((d) => (
                <option key={d.id} value={d.id}>
                  {d.fileName} ({d.primaryLanguage})
                </option>
              ))}
            </select>
          )}
        </div>

        <div className="flex items-center gap-2">
          <button
            type="button"
            disabled={!canUndo}
            onClick={() => setHistoryIdx((i) => Math.max(0, i - 1))}
            className="p-2 border border-slate-200 rounded-lg disabled:opacity-40 hover:bg-slate-50 text-slate-700"
            title="Undo"
          >
            <Undo2 className="w-3.5 h-3.5" />
          </button>
          <button
            type="button"
            disabled={!canRedo}
            onClick={() => setHistoryIdx((i) => Math.min(history.length - 1, i + 1))}
            className="p-2 border border-slate-200 rounded-lg disabled:opacity-40 hover:bg-slate-50 text-slate-700"
            title="Redo"
          >
            <Redo2 className="w-3.5 h-3.5" />
          </button>
          <button
            type="button"
            onClick={() => updateSettings(DEFAULT_SETTINGS)}
            className="inline-flex items-center gap-1 px-3 py-2 border border-slate-200 rounded-lg hover:bg-slate-50 text-xs font-medium text-slate-700"
          >
            <RotateCcw className="w-3.5 h-3.5" />
            Reset
          </button>
          <button
            type="button"
            disabled={!activeDoc || exportStatus === 'VALIDATING' || exportStatus === 'EXPORTING' || exportStatus === 'VALIDATING_OUTPUT'}
            onClick={handleGenerateExport}
            className="inline-flex items-center gap-2 px-4 py-2 bg-blue-700 hover:bg-blue-800 disabled:opacity-50 text-white text-xs font-medium rounded-lg transition-colors whitespace-nowrap"
          >
            {exportStatus === 'VALIDATING' || exportStatus === 'EXPORTING' || exportStatus === 'VALIDATING_OUTPUT' ? (
              <Loader2 className="w-4 h-4 animate-spin" />
            ) : (
              <Download className="w-4 h-4" />
            )}
            Generate & Verify {settings.format}
          </button>
        </div>
      </div>

      {/* Export Validation Banner */}
      {latestJob && exportStatus === 'COMPLETED' && (
        <div className="bg-emerald-50 border border-emerald-200 rounded-xl p-3.5 flex flex-wrap items-center justify-between gap-3 text-xs">
          <div className="flex items-center gap-2 text-emerald-900">
            <CheckCircle2 className="w-4 h-4 text-emerald-700 shrink-0" />
            <span>
              <strong>{latestJob.fileName}</strong> verified ({(latestJob.fileSizeBytes / 1024).toFixed(1)} KB ·{' '}
              {latestJob.pageCount} page/sheet(s)). {latestJob.validationNotes}
            </span>
          </div>
          <a
            href={latestJob.downloadUrl}
            className="inline-flex items-center gap-1.5 px-3 py-1.5 bg-emerald-700 hover:bg-emerald-800 text-white font-medium rounded-lg"
          >
            <Download className="w-3.5 h-3.5" />
            Download Verified File
          </a>
        </div>
      )}

      {exportError && (
        <div className="bg-red-50 border border-red-200 rounded-xl p-3 text-xs text-red-800">
          {exportError}
        </div>
      )}

      {!activeDoc ? (
        <div className="bg-white border border-slate-200 rounded-xl p-12 text-center space-y-3">
          <FileText className="w-8 h-8 text-slate-300 mx-auto" />
          <p className="text-sm font-medium text-slate-900">No OCR documents ready for export</p>
          <p className="text-xs text-slate-500 max-w-md mx-auto">
            Process a document in the OCR Workspace first. Export Studio renders live previews from
            your actual extracted text, tables, and equations.
          </p>
          <button
            type="button"
            onClick={onNavigateToOcr}
            className="px-4 py-2 bg-blue-700 hover:bg-blue-800 text-white text-xs font-medium rounded-lg"
          >
            Go to OCR Workspace
          </button>
        </div>
      ) : (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
          {/* LEFT PANEL: Universal & Format-Specific Export Settings */}
          <div className="lg:col-span-5 bg-white border border-slate-200 rounded-xl p-4 space-y-5 max-h-[760px] overflow-y-auto text-xs">
            {/* Format Selection */}
            <div className="space-y-2">
              <p className="font-semibold text-slate-900">Output Format</p>
              <div className="grid grid-cols-4 gap-1.5">
                {(['PDF', 'DOCX', 'XLSX', 'PPTX', 'CSV', 'TXT', 'HTML', 'JSON'] as ExportFormat[]).map(
                  (fmt) => (
                    <button
                      key={fmt}
                      type="button"
                      onClick={() => updateSettings({ format: fmt })}
                      className={`py-1.5 px-2 rounded-md border font-medium transition-colors ${
                        settings.format === fmt
                          ? 'bg-blue-700 border-blue-700 text-white'
                          : 'bg-white border-slate-200 text-slate-700 hover:bg-slate-50'
                      }`}
                    >
                      {fmt}
                    </button>
                  ),
                )}
              </div>
            </div>

            {/* Presets */}
            <div className="space-y-2 border-t border-slate-100 pt-4">
              <p className="font-semibold text-slate-900">Library & School Presets</p>
              <div className="grid grid-cols-2 gap-1.5">
                {PRESETS.map((p) => (
                  <button
                    key={p.label}
                    type="button"
                    onClick={() => updateSettings(p.patch)}
                    className={`text-left px-2.5 py-2 rounded-lg border transition-colors ${
                      settings.presetName === p.patch.presetName
                        ? 'border-blue-600 bg-blue-50 text-blue-900'
                        : 'border-slate-200 hover:bg-slate-50 text-slate-700'
                    }`}
                  >
                    <div className="font-medium truncate">{p.label}</div>
                    <div className="text-[10px] text-slate-500">{p.group}</div>
                  </button>
                ))}
              </div>
            </div>

            {/* Page Settings */}
            <div className="space-y-3 border-t border-slate-100 pt-4">
              <p className="font-semibold text-slate-900">Page Dimensions & Layout</p>
              <div className="grid grid-cols-3 gap-2">
                <label className="space-y-1">
                  <span className="text-slate-500">Page Size</span>
                  <select
                    value={settings.pageSize}
                    onChange={(e) => updateSettings({ pageSize: e.target.value as PageSize })}
                    className="w-full border border-slate-200 rounded-md px-2 py-1.5 bg-white"
                  >
                    {(['A4', 'A3', 'A5', 'Letter', 'Legal', 'Custom'] as PageSize[]).map((sz) => (
                      <option key={sz} value={sz}>
                        {sz}
                      </option>
                    ))}
                  </select>
                </label>
                <label className="space-y-1">
                  <span className="text-slate-500">Orientation</span>
                  <select
                    value={settings.orientation}
                    onChange={(e) =>
                      updateSettings({ orientation: e.target.value as 'portrait' | 'landscape' })
                    }
                    className="w-full border border-slate-200 rounded-md px-2 py-1.5 bg-white"
                  >
                    <option value="portrait">Portrait</option>
                    <option value="landscape">Landscape</option>
                  </select>
                </label>
                <label className="space-y-1">
                  <span className="text-slate-500">Columns</span>
                  <select
                    value={settings.columns}
                    onChange={(e) => updateSettings({ columns: Number(e.target.value) as 1 | 2 })}
                    className="w-full border border-slate-200 rounded-md px-2 py-1.5 bg-white"
                  >
                    <option value={1}>1 Column</option>
                    <option value={2}>2 Columns</option>
                  </select>
                </label>
              </div>

              {settings.pageSize === 'Custom' && (
                <div className="grid grid-cols-2 gap-2">
                  <label className="space-y-1">
                    <span className="text-slate-500">Width (mm)</span>
                    <input
                      type="number"
                      value={settings.customWidthMm}
                      onChange={(e) => updateSettings({ customWidthMm: Number(e.target.value) })}
                      className="w-full border border-slate-200 rounded-md px-2 py-1"
                    />
                  </label>
                  <label className="space-y-1">
                    <span className="text-slate-500">Height (mm)</span>
                    <input
                      type="number"
                      value={settings.customHeightMm}
                      onChange={(e) => updateSettings({ customHeightMm: Number(e.target.value) })}
                      className="w-full border border-slate-200 rounded-md px-2 py-1"
                    />
                  </label>
                </div>
              )}

              <div className="grid grid-cols-4 gap-2">
                {(['top', 'right', 'bottom', 'left'] as const).map((side) => (
                  <label key={side} className="space-y-1">
                    <span className="text-[11px] text-slate-500 capitalize">{side} (mm)</span>
                    <input
                      type="number"
                      min={5}
                      max={50}
                      value={settings.marginsMm[side]}
                      onChange={(e) =>
                        updateSettings({
                          marginsMm: { ...settings.marginsMm, [side]: Number(e.target.value) },
                        })
                      }
                      className="w-full border border-slate-200 rounded-md px-2 py-1 tabular-nums"
                    />
                  </label>
                ))}
              </div>
            </div>

            {/* Typography */}
            <div className="space-y-3 border-t border-slate-100 pt-4">
              <p className="font-semibold text-slate-900">Typography & Spacing</p>
              <div className="grid grid-cols-2 gap-2">
                <label className="space-y-1">
                  <span className="text-slate-500">Font Family</span>
                  <select
                    value={settings.fontFamily}
                    onChange={(e) =>
                      updateSettings({
                        fontFamily: e.target.value as ExportSettings['fontFamily'],
                      })
                    }
                    className="w-full border border-slate-200 rounded-md px-2 py-1.5 bg-white"
                  >
                    <option value="Plus Jakarta Sans">Plus Jakarta Sans</option>
                    <option value="Noto Sans">Noto Sans (Multilingual)</option>
                    <option value="Noto Serif">Noto Serif</option>
                    <option value="Times New Roman">Times New Roman</option>
                    <option value="Calibri">Calibri</option>
                    <option value="Arial">Arial</option>
                    <option value="JetBrains Mono">JetBrains Mono</option>
                  </select>
                </label>
                <label className="space-y-1">
                  <span className="text-slate-500">Alignment</span>
                  <select
                    value={settings.textAlign}
                    onChange={(e) =>
                      updateSettings({
                        textAlign: e.target.value as ExportSettings['textAlign'],
                      })
                    }
                    className="w-full border border-slate-200 rounded-md px-2 py-1.5 bg-white"
                  >
                    <option value="left">Left</option>
                    <option value="justify">Justified</option>
                    <option value="center">Center</option>
                  </select>
                </label>
              </div>
              <div className="grid grid-cols-2 gap-3">
                <label className="space-y-1">
                  <span className="text-slate-500">Font Size ({settings.fontSizePt} pt)</span>
                  <input
                    type="range"
                    min={8}
                    max={20}
                    step={0.5}
                    value={settings.fontSizePt}
                    onChange={(e) => updateSettings({ fontSizePt: Number(e.target.value) })}
                    className="w-full accent-blue-700"
                  />
                </label>
                <label className="space-y-1">
                  <span className="text-slate-500">Line Height ({settings.lineHeight})</span>
                  <input
                    type="range"
                    min={1.1}
                    max={2.2}
                    step={0.1}
                    value={settings.lineHeight}
                    onChange={(e) => updateSettings({ lineHeight: Number(e.target.value) })}
                    className="w-full accent-blue-700"
                  />
                </label>
              </div>
            </div>

            {/* Color Palette */}
            <div className="space-y-2.5 border-t border-slate-100 pt-4">
              <p className="font-semibold text-slate-900">Colors</p>
              <div className="grid grid-cols-5 gap-2">
                {(
                  [
                    ['textColor', 'Text'],
                    ['headingColor', 'Head'],
                    ['tableHeaderColor', 'Tbl Hdr'],
                    ['backgroundColor', 'Page Bg'],
                    ['borderColor', 'Border'],
                  ] as const
                ).map(([field, label]) => (
                  <label key={field} className="space-y-1 text-center">
                    <input
                      type="color"
                      value={settings[field]}
                      onChange={(e) => updateSettings({ [field]: e.target.value })}
                      className="w-full h-7 rounded border border-slate-200 cursor-pointer"
                    />
                    <span className="block text-[10px] text-slate-500">{label}</span>
                  </label>
                ))}
              </div>
            </div>

            {/* Headers, Footers, Watermark & Content */}
            <div className="space-y-2.5 border-t border-slate-100 pt-4">
              <p className="font-semibold text-slate-900">Branding, Headers & Content</p>
              <input
                type="text"
                placeholder="Header text"
                value={settings.headerText}
                onChange={(e) => updateSettings({ headerText: e.target.value })}
                className="w-full border border-slate-200 rounded-md px-2.5 py-1.5"
              />
              <div className="grid grid-cols-2 gap-2">
                <input
                  type="text"
                  placeholder="Footer text"
                  value={settings.footerText}
                  onChange={(e) => updateSettings({ footerText: e.target.value })}
                  className="border border-slate-200 rounded-md px-2.5 py-1.5"
                />
                <input
                  type="text"
                  placeholder="Watermark (optional)"
                  value={settings.watermarkText}
                  onChange={(e) => updateSettings({ watermarkText: e.target.value })}
                  className="border border-slate-200 rounded-md px-2.5 py-1.5"
                />
              </div>
              <div className="grid grid-cols-2 gap-2 pt-1 text-slate-700">
                <label className="inline-flex items-center gap-1.5">
                  <input
                    type="checkbox"
                    checked={settings.showPageNumbers}
                    onChange={(e) => updateSettings({ showPageNumbers: e.target.checked })}
                  />
                  Page Numbers
                </label>
                <label className="inline-flex items-center gap-1.5">
                  <input
                    type="checkbox"
                    checked={settings.includeTables}
                    onChange={(e) => updateSettings({ includeTables: e.target.checked })}
                  />
                  Include Tables
                </label>
                <label className="inline-flex items-center gap-1.5">
                  <input
                    type="checkbox"
                    checked={settings.includeHeadersFooters}
                    onChange={(e) => updateSettings({ includeHeadersFooters: e.target.checked })}
                  />
                  Headers & Footers
                </label>
                <label className="inline-flex items-center gap-1.5">
                  <input
                    type="checkbox"
                    checked={settings.includeMetadata}
                    onChange={(e) => updateSettings({ includeMetadata: e.target.checked })}
                  />
                  Document Metadata
                </label>
              </div>
            </div>

            {/* Export History */}
            {exports.length > 0 && (
              <div className="space-y-2 border-t border-slate-100 pt-4">
                <p className="font-semibold text-slate-900">Verified Export History</p>
                <div className="space-y-1.5">
                  {exports.slice(0, 5).map((ex) => (
                    <div
                      key={ex.id}
                      className="flex items-center justify-between p-2 bg-slate-50 border border-slate-200 rounded-lg"
                    >
                      <div className="min-w-0">
                        <p className="font-medium text-slate-800 truncate">{ex.fileName}</p>
                        <p className="text-[11px] text-slate-500 tabular-nums">
                          {ex.format} · {(ex.fileSizeBytes / 1024).toFixed(1)} KB
                        </p>
                      </div>
                      <a
                        href={ex.downloadUrl}
                        className="text-blue-700 hover:underline font-medium shrink-0"
                      >
                        Download
                      </a>
                    </div>
                  ))}
                </div>
              </div>
            )}
          </div>

          {/* RIGHT PANEL: Real-Time Live Document Preview */}
          <div className="lg:col-span-7 bg-slate-100 border border-slate-200 rounded-xl flex flex-col overflow-hidden">
            <div className="px-4 py-2.5 bg-white border-b border-slate-200 flex flex-wrap items-center justify-between gap-2 text-xs">
              <div className="flex items-center gap-2 text-slate-600 tabular-nums">
                <span className="font-semibold text-slate-900">Live Preview</span>
                <span>·</span>
                <span>
                  {settings.pageSize} ({pageGeometry.widthMm} × {pageGeometry.heightMm} mm)
                </span>
                <span>·</span>
                <span className="capitalize">{settings.orientation}</span>
              </div>

              <div className="flex items-center gap-2">
                {activeDoc.pages.length > 1 && (
                  <div className="flex items-center gap-1">
                    <button
                      type="button"
                      disabled={previewPageIdx === 0}
                      onClick={() => setPreviewPageIdx((i) => Math.max(0, i - 1))}
                      className="px-2 py-0.5 border border-slate-200 rounded disabled:opacity-40"
                    >
                      Prev
                    </button>
                    <span className="tabular-nums">
                      {previewPageIdx + 1}/{activeDoc.pages.length}
                    </span>
                    <button
                      type="button"
                      disabled={previewPageIdx >= activeDoc.pages.length - 1}
                      onClick={() =>
                        setPreviewPageIdx((i) => Math.min(activeDoc.pages.length - 1, i + 1))
                      }
                      className="px-2 py-0.5 border border-slate-200 rounded disabled:opacity-40"
                    >
                      Next
                    </button>
                  </div>
                )}

                <button
                  type="button"
                  onClick={() => setPreviewZoom((z) => Math.max(0.45, z - 0.1))}
                  className="p-1 border border-slate-200 rounded hover:bg-slate-50"
                >
                  <ZoomOut className="w-3.5 h-3.5" />
                </button>
                <span className="font-mono tabular-nums w-10 text-center">
                  {Math.round(previewZoom * 100)}%
                </span>
                <button
                  type="button"
                  onClick={() => setPreviewZoom((z) => Math.min(1.25, z + 0.1))}
                  className="p-1 border border-slate-200 rounded hover:bg-slate-50"
                >
                  <ZoomIn className="w-3.5 h-3.5" />
                </button>
              </div>
            </div>

            <div className="flex-1 overflow-auto p-6 flex justify-center items-start max-h-[710px]">
              <div
                style={{
                  width: `${pageGeometry.pxWidth}px`,
                  minHeight: `${pageGeometry.pxHeight}px`,
                  transform: `scale(${previewZoom})`,
                  transformOrigin: 'top center',
                  backgroundColor: settings.backgroundColor,
                  color: settings.textColor,
                  fontFamily: settings.fontFamily,
                  fontSize: `${settings.fontSizePt}pt`,
                  lineHeight: settings.lineHeight,
                  letterSpacing: `${settings.letterSpacingPx}px`,
                  textAlign: settings.textAlign,
                  paddingTop: `${settings.marginsMm.top * 3.2}px`,
                  paddingRight: `${settings.marginsMm.right * 3.2}px`,
                  paddingBottom: `${settings.marginsMm.bottom * 3.2}px`,
                  paddingLeft: `${settings.marginsMm.left * 3.2}px`,
                }}
                className="relative shadow-md border border-slate-300 flex flex-col justify-between transition-all duration-150"
              >
                {/* Watermark Overlay */}
                {settings.watermarkText && (
                  <div className="pointer-events-none absolute inset-0 flex items-center justify-center overflow-hidden">
                    <span className="text-5xl font-bold tracking-widest text-slate-300/40 -rotate-30 select-none">
                      {settings.watermarkText}
                    </span>
                  </div>
                )}

                <div>
                  {/* Header */}
                  {settings.includeHeadersFooters && settings.headerText && (
                    <div className="text-[9pt] text-slate-500 border-b border-slate-200 pb-2 mb-4">
                      {settings.headerText}
                    </div>
                  )}

                  {/* Metadata Title Block */}
                  {settings.includeMetadata && (
                    <div className="mb-4 pb-3 border-b border-slate-200">
                      <h1
                        style={{ color: settings.headingColor }}
                        className="text-xl font-bold leading-snug"
                      >
                        {activeDoc.bookMetadata?.title || activeDoc.fileName}
                      </h1>
                      <p className="text-[9pt] text-slate-500 mt-1">
                        Language: {activeDoc.primaryLanguage} · Confidence:{' '}
                        {Math.round(activeDoc.averageConfidence * 100)}%
                      </p>
                    </div>
                  )}

                  {/* Document Body Content */}
                  <div
                    style={{
                      columnCount: settings.columns,
                      columnGap: '20px',
                    }}
                  >
                    {activePage?.regions && activePage.regions.length > 0 ? (
                      activePage.regions.map((r) => {
                        if (r.type === 'table' && !settings.includeTables) return null;
                        const isHead =
                          r.type === 'title' || r.type === 'heading' || r.type === 'subheading';
                        return (
                          <div
                            key={r.id}
                            style={{
                              marginBottom: `${settings.paragraphSpacingPt}pt`,
                              color: isHead ? settings.headingColor : settings.textColor,
                              fontWeight: isHead ? 700 : 400,
                              fontSize: isHead
                                ? `${settings.fontSizePt + 3}pt`
                                : `${settings.fontSizePt}pt`,
                            }}
                            className="whitespace-pre-wrap break-words"
                          >
                            {r.text}
                          </div>
                        );
                      })
                    ) : (
                      <p className="whitespace-pre-wrap">{activePage?.rawText || ''}</p>
                    )}
                  </div>

                  {/* Extracted Tables */}
                  {settings.includeTables &&
                    activePage?.tables?.map((tbl) => (
                      <div key={tbl.id} className="my-4 overflow-x-auto">
                        {tbl.title && (
                          <p
                            style={{ color: settings.headingColor }}
                            className="font-semibold mb-1.5"
                          >
                            {tbl.title}
                          </p>
                        )}
                        <table
                          style={{
                            borderColor: settings.borderColor,
                          }}
                          className={`w-full text-left border-collapse ${
                            settings.showTableBorders ? 'border' : ''
                          }`}
                        >
                          <thead>
                            <tr style={{ backgroundColor: settings.tableHeaderColor }}>
                              {tbl.headers.map((h, i) => (
                                <th
                                  key={i}
                                  style={{
                                    borderColor: settings.borderColor,
                                  }}
                                  className={`p-2 font-semibold ${
                                    settings.showTableBorders ? 'border' : ''
                                  }`}
                                >
                                  {h}
                                </th>
                              ))}
                            </tr>
                          </thead>
                          <tbody>
                            {tbl.rows.map((row, ri) => (
                              <tr key={ri}>
                                {row.map((cell, ci) => (
                                  <td
                                    key={ci}
                                    style={{ borderColor: settings.borderColor }}
                                    className={`p-2 ${settings.showTableBorders ? 'border' : ''}`}
                                  >
                                    {cell}
                                  </td>
                                ))}
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      </div>
                    ))}
                </div>

                {/* Footer */}
                {settings.includeHeadersFooters &&
                  (settings.footerText || settings.showPageNumbers) && (
                    <div className="text-[9pt] text-slate-500 border-t border-slate-200 pt-2 mt-6 flex items-center justify-between">
                      <span>{settings.footerText}</span>
                      {settings.showPageNumbers && (
                        <span>Page {activePage?.pageNumber || 1}</span>
                      )}
                    </div>
                  )}
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
