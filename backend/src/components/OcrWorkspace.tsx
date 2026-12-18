import React, { useEffect, useRef, useState } from 'react';
import {
  AlertCircle,
  BookPlus,
  Camera,
  Check,
  Columns2,
  Eye,
  FileOutput,
  Loader2,
  RotateCw,
  Save,
  SlidersHorizontal,
  Trash2,
  Upload,
  X,
  ZoomIn,
  ZoomOut,
} from 'lucide-react';
import type { JobEvent, OcrDocument, TextRegion, WorkspaceMode } from '../types/platform';

interface OcrWorkspaceProps {
  documents: OcrDocument[];
  selectedDocId: string | null;
  workspaceMode: WorkspaceMode;
  onSelectDoc: (id: string) => void;
  onRefresh: () => Promise<void>;
  onSendToExport: (docId: string) => void;
}

const PIPELINE_STAGES = [
  'UPLOADED',
  'VALIDATING',
  'PREPROCESSING',
  'LANGUAGE_DETECTION',
  'TEXT_DETECTION',
  'TEXT_RECOGNITION',
  'DOCUMENT_UNDERSTANDING',
  'COMPLETED',
];

export const OcrWorkspace: React.FC<OcrWorkspaceProps> = ({
  documents,
  selectedDocId,
  workspaceMode,
  onSelectDoc,
  onRefresh,
  onSendToExport,
}) => {
  const [ocrProfile, setOcrProfile] = useState<OcrDocument['ocrProfile']>('auto');
  const [uploading, setUploading] = useState(false);
  const [uploadError, setUploadError] = useState<string | null>(null);
  const [liveEvent, setLiveEvent] = useState<JobEvent | null>(null);

  // Viewer & Preprocessing Controls
  const [viewMode, setViewMode] = useState<'original' | 'enhanced' | 'split'>('original');
  const [zoom, setZoom] = useState(1);
  const [rotation, setRotation] = useState(0);
  const [showBoxes, setShowBoxes] = useState(true);
  const [selectedRegionId, setSelectedRegionId] = useState<string | null>(null);

  // Real CV Preprocessing Filters
  const [contrast, setContrast] = useState(100);
  const [brightness, setBrightness] = useState(100);
  const [grayscale, setGrayscale] = useState(false);
  const [binarize, setBinarize] = useState(false);
  const [thresholdLevel, setThresholdLevel] = useState(138);
  const [sharpen, setSharpen] = useState(false);
  const [cvMetrics, setCvMetrics] = useState<{ quality: number; meanLuminance: number } | null>(null);

  // Right panel tabs & text editing
  const [rightTab, setRightTab] = useState<'text' | 'regions' | 'tables' | 'json'>('text');
  const [editedText, setEditedText] = useState('');
  const [savingText, setSavingText] = useState(false);
  const [savedNotice, setSavedNotice] = useState(false);

  // Camera capture modal
  const [cameraOpen, setCameraOpen] = useState(false);
  const videoRef = useRef<HTMLVideoElement | null>(null);
  const streamRef = useRef<MediaStream | null>(null);
  const enhancedCanvasRef = useRef<HTMLCanvasElement | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const selectedDoc = documents.find((d) => d.id === selectedDocId) || documents[0] || null;
  const activePage = selectedDoc?.pages?.[0] || null;

  useEffect(() => {
    if (activePage) {
      setEditedText(activePage.rawText || '');
    } else {
      setEditedText('');
    }
    setSelectedRegionId(null);
  }, [selectedDoc?.id, activePage?.rawText]);

  // Apply real HTML5 Canvas CV preprocessing whenever filters or source image change
  useEffect(() => {
    const imgUrl = activePage?.imageUrl;
    if (!imgUrl || !activePage?.mimeType.startsWith('image/')) {
      setCvMetrics(null);
      return;
    }

    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.onload = () => {
      const canvas = enhancedCanvasRef.current;
      if (!canvas) return;
      const ctx = canvas.getContext('2d');
      if (!ctx) return;

      canvas.width = img.naturalWidth || img.width;
      canvas.height = img.naturalHeight || img.height;
      ctx.drawImage(img, 0, 0);

      const imgData = ctx.getImageData(0, 0, canvas.width, canvas.height);
      const data = imgData.data;
      const contrastFactor = (259 * (contrast - 100 + 255)) / (255 * (259 - (contrast - 100)));
      const brightDelta = (brightness - 100) * 1.5;

      let luminanceSum = 0;
      for (let i = 0; i < data.length; i += 4) {
        let r = data[i];
        let g = data[i + 1];
        let b = data[i + 2];

        // Brightness + Contrast
        r = Math.min(255, Math.max(0, contrastFactor * (r + brightDelta - 128) + 128));
        g = Math.min(255, Math.max(0, contrastFactor * (g + brightDelta - 128) + 128));
        b = Math.min(255, Math.max(0, contrastFactor * (b + brightDelta - 128) + 128));

        const lum = 0.299 * r + 0.587 * g + 0.114 * b;
        luminanceSum += lum;

        if (binarize) {
          const val = lum >= thresholdLevel ? 255 : 0;
          r = g = b = val;
        } else if (grayscale) {
          r = g = b = lum;
        }

        data[i] = r;
        data[i + 1] = g;
        data[i + 2] = b;
      }

      if (sharpen && !binarize) {
        // Simple unsharp boost on high-frequency differences
        const copy = new Uint8ClampedArray(data);
        const w = canvas.width;
        const h = canvas.height;
        for (let y = 1; y < h - 1; y++) {
          for (let x = 1; x < w - 1; x++) {
            const idx = (y * w + x) * 4;
            for (let c = 0; c < 3; c++) {
              const center = copy[idx + c] * 5;
              const neighbors =
                copy[idx - 4 + c] +
                copy[idx + 4 + c] +
                copy[idx - w * 4 + c] +
                copy[idx + w * 4 + c];
              data[idx + c] = Math.min(255, Math.max(0, center - neighbors));
            }
          }
        }
      }

      ctx.putImageData(imgData, 0, 0);
      const meanLum = Math.round(luminanceSum / (data.length / 4));
      const estQuality = Math.min(100, Math.max(40, Math.round(70 + (contrast - 100) * 0.2)));
      setCvMetrics({ quality: estQuality, meanLuminance: meanLum });
    };
    img.src = imgUrl;
  }, [activePage?.imageUrl, activePage?.mimeType, contrast, brightness, grayscale, binarize, thresholdLevel, sharpen, viewMode]);

  const handleUploadFiles = async (files: FileList | null) => {
    if (!files || files.length === 0) return;
    setUploading(true);
    setUploadError(null);

    try {
      if (files.length === 1) {
        const formData = new FormData();
        formData.append('file', files[0]);
        formData.append('ocrProfile', ocrProfile);
        formData.append('mode', workspaceMode);
        formData.append('async', 'true');

        const res = await fetch('/api/v1/ocr/extract', { method: 'POST', body: formData });
        const data = await res.json();
        if (!res.ok) throw new Error(data.error || 'Upload failed');

        const jobId = data.jobId as string;
        onSelectDoc(jobId);
        await onRefresh();

        // Listen to real-time SSE stream
        const es = new EventSource(`/api/v1/jobs/${jobId}/stream`);
        es.onmessage = async (ev) => {
          const parsed = JSON.parse(ev.data) as JobEvent;
          setLiveEvent(parsed);
          if (parsed.stage === 'COMPLETED' || parsed.stage === 'FAILED' || parsed.stage === 'CANCELLED') {
            es.close();
            setUploading(false);
            await onRefresh();
          }
        };
        es.onerror = () => {
          es.close();
          setUploading(false);
        };
      } else {
        const formData = new FormData();
        Array.from(files).forEach((f) => formData.append('files', f));
        formData.append('ocrProfile', ocrProfile);
        formData.append('mode', workspaceMode);
        const res = await fetch('/api/v1/ocr/batch', { method: 'POST', body: formData });
        const data = await res.json();
        if (!res.ok) throw new Error(data.error || 'Batch upload failed');
        if (data.jobs?.[0]?.id) onSelectDoc(data.jobs[0].id);
        await onRefresh();
        setTimeout(() => {
          void onRefresh();
          setUploading(false);
        }, 3500);
      }
    } catch (err) {
      setUploadError(err instanceof Error ? err.message : 'Upload failed');
      setUploading(false);
    }
  };

  const handleRunOcrOnEnhanced = async () => {
    const canvas = enhancedCanvasRef.current;
    if (!canvas || !selectedDoc) return;
    setUploading(true);
    setUploadError(null);
    try {
      const dataUrl = canvas.toDataURL('image/png');
      const res = await fetch('/api/v1/ocr/extract', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          base64: dataUrl,
          fileName: `enhanced_${selectedDoc.fileName}`,
          mimeType: 'image/png',
          ocrProfile,
          mode: workspaceMode,
          async: false,
        }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || 'Enhanced OCR failed');
      onSelectDoc(data.jobId);
      await onRefresh();
    } catch (err) {
      setUploadError(err instanceof Error ? err.message : 'Enhanced OCR failed');
    } finally {
      setUploading(false);
    }
  };

  const handleSaveText = async () => {
    if (!selectedDoc || !activePage) return;
    setSavingText(true);
    try {
      await fetch(`/api/v1/documents/${selectedDoc.id}/pages/${activePage.pageNumber}`, {
        method: 'PATCH',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ rawText: editedText }),
      });
      await onRefresh();
      setSavedNotice(true);
      setTimeout(() => setSavedNotice(false), 2000);
    } finally {
      setSavingText(false);
    }
  };

  const handleIndexToLibrary = async () => {
    if (!selectedDoc) return;
    await fetch(`/api/v1/library/books/from-document/${selectedDoc.id}`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({}),
    });
    await onRefresh();
  };

  const handleDeleteDoc = async (docId: string) => {
    await fetch(`/api/v1/documents/${docId}`, { method: 'DELETE' });
    await onRefresh();
  };

  const startCamera = async () => {
    setCameraOpen(true);
    try {
      const stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: 'environment' } });
      streamRef.current = stream;
      if (videoRef.current) {
        videoRef.current.srcObject = stream;
      }
    } catch {
      setUploadError('Camera permission denied or unavailable on this device.');
      setCameraOpen(false);
    }
  };

  const stopCamera = () => {
    streamRef.current?.getTracks().forEach((t) => t.stop());
    streamRef.current = null;
    setCameraOpen(false);
  };

  const captureFromCamera = async () => {
    const video = videoRef.current;
    if (!video) return;
    const capCanvas = document.createElement('canvas');
    capCanvas.width = video.videoWidth || 1280;
    capCanvas.height = video.videoHeight || 720;
    capCanvas.getContext('2d')?.drawImage(video, 0, 0);
    const dataUrl = capCanvas.toDataURL('image/png');
    stopCamera();
    setUploading(true);
    try {
      const res = await fetch('/api/v1/ocr/extract', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          base64: dataUrl,
          fileName: `camera_scan_${Date.now()}.png`,
          mimeType: 'image/png',
          ocrProfile,
          mode: workspaceMode,
          async: false,
        }),
      });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || 'Camera OCR failed');
      onSelectDoc(data.jobId);
      await onRefresh();
    } catch (err) {
      setUploadError(err instanceof Error ? err.message : 'Camera OCR failed');
    } finally {
      setUploading(false);
    }
  };

  const applyDisambiguation = (original: string, chosen: string) => {
    if (!original) return;
    setEditedText((prev) => prev.replace(original, chosen));
  };

  return (
    <div className="space-y-4">
      {/* Top Action Toolbar */}
      <div className="bg-white border border-slate-200 rounded-xl p-4 flex flex-wrap items-center justify-between gap-4">
        <div className="flex flex-wrap items-center gap-3">
          <input
            ref={fileInputRef}
            type="file"
            multiple
            accept=".pdf,.jpg,.jpeg,.png,.webp,.bmp,.tiff,.txt,.csv,.xlsx,.xls,.docx"
            onChange={(e) => handleUploadFiles(e.target.files)}
            className="hidden"
          />
          <button
            type="button"
            onClick={() => fileInputRef.current?.click()}
            disabled={uploading}
            className="inline-flex items-center gap-2 px-4 py-2 bg-blue-700 hover:bg-blue-800 disabled:opacity-60 text-white text-xs font-medium rounded-lg transition-colors whitespace-nowrap shrink-0"
          >
            {uploading ? <Loader2 className="w-4 h-4 animate-spin" /> : <Upload className="w-4 h-4" />}
            Upload Files / Batch
          </button>

          <button
            type="button"
            onClick={startCamera}
            className="inline-flex items-center gap-2 px-3 py-2 bg-white border border-slate-200 hover:bg-slate-50 text-slate-700 text-xs font-medium rounded-lg transition-colors whitespace-nowrap shrink-0"
          >
            <Camera className="w-4 h-4" />
            Camera Scan
          </button>

          <div className="flex items-center gap-2">
            <label className="text-xs text-slate-500 whitespace-nowrap">OCR Profile:</label>
            <select
              value={ocrProfile}
              onChange={(e) => setOcrProfile(e.target.value as OcrDocument['ocrProfile'])}
              className="text-xs border border-slate-200 rounded-lg px-2.5 py-1.5 bg-white text-slate-800 focus:outline-none focus:ring-2 focus:ring-blue-600"
            >
              <option value="auto">Auto Detect (Printed + Handwritten)</option>
              <option value="printed">Printed Document</option>
              <option value="handwriting">Handwriting Specialized</option>
              <option value="table">Table & Form Extraction</option>
              <option value="book">Book / Archive Page</option>
              <option value="exam">Examination Answer Sheet</option>
            </select>
          </div>
        </div>

        {selectedDoc && selectedDoc.status === 'COMPLETED' && (
          <div className="flex items-center gap-2">
            <button
              type="button"
              onClick={handleIndexToLibrary}
              className="inline-flex items-center gap-1.5 px-3 py-2 border border-slate-200 hover:bg-slate-50 text-slate-700 text-xs font-medium rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              <BookPlus className="w-3.5 h-3.5" />
              Save to Library
            </button>
            <button
              type="button"
              onClick={() => onSendToExport(selectedDoc.id)}
              className="inline-flex items-center gap-1.5 px-3.5 py-2 bg-slate-900 hover:bg-slate-800 text-white text-xs font-medium rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              <FileOutput className="w-3.5 h-3.5" />
              Open in Export Studio
            </button>
          </div>
        )}
      </div>

      {/* Real-time Pipeline Progress Strip */}
      {(uploading || (selectedDoc && selectedDoc.status !== 'COMPLETED' && selectedDoc.status !== 'FAILED')) && (
        <div className="bg-white border border-slate-200 rounded-xl p-4 space-y-2.5">
          <div className="flex items-center justify-between text-xs">
            <div className="flex items-center gap-2">
              <Loader2 className="w-4 h-4 text-blue-700 animate-spin" />
              <span className="font-medium text-slate-900">
                {liveEvent?.message || `Processing ${selectedDoc?.fileName || 'document'}...`}
              </span>
            </div>
            <span className="font-mono text-slate-600 tabular-nums">
              {liveEvent?.stage || selectedDoc?.status || 'UPLOADED'} ·{' '}
              {liveEvent?.progress ?? selectedDoc?.progress ?? 10}%
            </span>
          </div>
          <div className="grid grid-cols-4 sm:grid-cols-8 gap-1.5">
            {PIPELINE_STAGES.map((stage) => {
              const currentStage = liveEvent?.stage || selectedDoc?.status || 'UPLOADED';
              const currentIdx = PIPELINE_STAGES.indexOf(currentStage);
              const thisIdx = PIPELINE_STAGES.indexOf(stage);
              const active = thisIdx <= currentIdx;
              return (
                <div key={stage} className="space-y-1">
                  <div
                    className={`h-1.5 rounded-full ${active ? 'bg-blue-700' : 'bg-slate-100'}`}
                  />
                  <p className="text-[10px] text-slate-500 truncate">{stage.replace('_', ' ')}</p>
                </div>
              );
            })}
          </div>
        </div>
      )}

      {(uploadError || selectedDoc?.error) && (
        <div className="bg-red-50 border border-red-200 rounded-xl p-3.5 flex items-center gap-2.5 text-xs text-red-800">
          <AlertCircle className="w-4 h-4 shrink-0" />
          <span>{uploadError || selectedDoc?.error}</span>
        </div>
      )}

      {/* Three-Panel OCR Workspace */}
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-4 min-h-[640px]">
        {/* LEFT PANEL: Document Queue & Pages */}
        <div className="lg:col-span-3 bg-white border border-slate-200 rounded-xl flex flex-col overflow-hidden">
          <div className="px-4 py-3 border-b border-slate-200 flex items-center justify-between">
            <h2 className="text-xs font-semibold text-slate-900">
              Documents ({documents.length})
            </h2>
            <span className="text-xs text-slate-500">Queue</span>
          </div>
          <div className="flex-1 overflow-y-auto divide-y divide-slate-100 max-h-[640px]">
            {documents.length === 0 ? (
              <div className="p-6 text-center text-xs text-slate-500 space-y-2">
                <p>Drop or upload a PDF, image, Word, Excel, or text file to begin extraction.</p>
              </div>
            ) : (
              documents.map((doc) => {
                const isSelected = doc.id === selectedDoc?.id;
                return (
                  <div
                    key={doc.id}
                    onClick={() => onSelectDoc(doc.id)}
                    className={`p-3 cursor-pointer transition-colors flex items-start justify-between gap-2 ${
                      isSelected ? 'bg-blue-50/70' : 'hover:bg-slate-50'
                    }`}
                  >
                    <div className="min-w-0 space-y-1">
                      <p className="text-xs font-medium text-slate-900 truncate">{doc.fileName}</p>
                      <p className="text-[11px] text-slate-500 tabular-nums">
                        {doc.sourceFormat} · {doc.primaryLanguage} ·{' '}
                        {doc.status === 'COMPLETED'
                          ? `${Math.round(doc.averageConfidence * 100)}%`
                          : doc.status}
                      </p>
                    </div>
                    <button
                      type="button"
                      onClick={(e) => {
                        e.stopPropagation();
                        void handleDeleteDoc(doc.id);
                      }}
                      title="Delete document"
                      className="text-slate-400 hover:text-red-600 p-1"
                    >
                      <Trash2 className="w-3.5 h-3.5" />
                    </button>
                  </div>
                );
              })
            )}
          </div>
        </div>

        {/* CENTER PANEL: Page Viewer, Bounding Boxes & CV Preprocessing */}
        <div className="lg:col-span-5 bg-white border border-slate-200 rounded-xl flex flex-col overflow-hidden">
          <div className="px-4 py-2.5 border-b border-slate-200 flex flex-wrap items-center justify-between gap-2">
            <div className="inline-flex items-center p-0.5 bg-slate-100 rounded-lg">
              {(['original', 'enhanced', 'split'] as const).map((m) => (
                <button
                  key={m}
                  type="button"
                  onClick={() => setViewMode(m)}
                  className={`px-2.5 py-1 text-xs font-medium rounded-md transition-colors capitalize ${
                    viewMode === m ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
                  }`}
                >
                  {m === 'split' ? 'Compare' : m}
                </button>
              ))}
            </div>

            <div className="flex items-center gap-1.5">
              <button
                type="button"
                onClick={() => setShowBoxes(!showBoxes)}
                className={`px-2 py-1 text-xs rounded border ${
                  showBoxes
                    ? 'border-blue-300 bg-blue-50 text-blue-800'
                    : 'border-slate-200 text-slate-600'
                }`}
              >
                <Eye className="w-3.5 h-3.5 inline mr-1" />
                Boxes
              </button>
              <button
                type="button"
                onClick={() => setZoom((z) => Math.max(0.5, z - 0.15))}
                className="p-1.5 border border-slate-200 rounded hover:bg-slate-50 text-slate-600"
                title="Zoom Out"
              >
                <ZoomOut className="w-3.5 h-3.5" />
              </button>
              <span className="text-xs font-mono text-slate-600 w-10 text-center tabular-nums">
                {Math.round(zoom * 100)}%
              </span>
              <button
                type="button"
                onClick={() => setZoom((z) => Math.min(2.2, z + 0.15))}
                className="p-1.5 border border-slate-200 rounded hover:bg-slate-50 text-slate-600"
                title="Zoom In"
              >
                <ZoomIn className="w-3.5 h-3.5" />
              </button>
              <button
                type="button"
                onClick={() => setRotation((r) => (r + 90) % 360)}
                className="p-1.5 border border-slate-200 rounded hover:bg-slate-50 text-slate-600"
                title="Rotate 90°"
              >
                <RotateCw className="w-3.5 h-3.5" />
              </button>
            </div>
          </div>

          {/* CV Preprocessing Controls Bar (shown in enhanced or split mode) */}
          {(viewMode === 'enhanced' || viewMode === 'split') && activePage?.mimeType.startsWith('image/') && (
            <div className="px-4 py-2.5 bg-slate-50 border-b border-slate-200 space-y-2 text-xs">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <span className="font-medium text-slate-800 inline-flex items-center gap-1.5">
                  <SlidersHorizontal className="w-3.5 h-3.5 text-blue-700" />
                  CV Image Preprocessing
                </span>
                {cvMetrics && (
                  <span className="text-slate-500 tabular-nums">
                    Quality: {cvMetrics.quality}/100 · Luminance: {cvMetrics.meanLuminance}
                  </span>
                )}
              </div>
              <div className="grid grid-cols-2 sm:grid-cols-3 gap-3">
                <label className="space-y-1">
                  <span className="text-[11px] text-slate-600">Contrast ({contrast}%)</span>
                  <input
                    type="range"
                    min={50}
                    max={220}
                    value={contrast}
                    onChange={(e) => setContrast(Number(e.target.value))}
                    className="w-full accent-blue-700"
                  />
                </label>
                <label className="space-y-1">
                  <span className="text-[11px] text-slate-600">Brightness ({brightness}%)</span>
                  <input
                    type="range"
                    min={50}
                    max={180}
                    value={brightness}
                    onChange={(e) => setBrightness(Number(e.target.value))}
                    className="w-full accent-blue-700"
                  />
                </label>
                <div className="flex flex-wrap items-center gap-2">
                  <label className="inline-flex items-center gap-1 text-[11px] text-slate-700">
                    <input
                      type="checkbox"
                      checked={grayscale}
                      onChange={(e) => setGrayscale(e.target.checked)}
                    />
                    Gray
                  </label>
                  <label className="inline-flex items-center gap-1 text-[11px] text-slate-700">
                    <input
                      type="checkbox"
                      checked={binarize}
                      onChange={(e) => setBinarize(e.target.checked)}
                    />
                    Threshold
                  </label>
                  <label className="inline-flex items-center gap-1 text-[11px] text-slate-700">
                    <input
                      type="checkbox"
                      checked={sharpen}
                      onChange={(e) => setSharpen(e.target.checked)}
                    />
                    Sharpen
                  </label>
                </div>
              </div>
              {binarize && (
                <label className="flex items-center gap-2">
                  <span className="text-[11px] text-slate-600 whitespace-nowrap">
                    Adaptive Threshold ({thresholdLevel}):
                  </span>
                  <input
                    type="range"
                    min={40}
                    max={220}
                    value={thresholdLevel}
                    onChange={(e) => setThresholdLevel(Number(e.target.value))}
                    className="w-full accent-blue-700"
                  />
                </label>
              )}
              <div className="flex items-center justify-between pt-1">
                <button
                  type="button"
                  onClick={() => {
                    setContrast(100);
                    setBrightness(100);
                    setGrayscale(false);
                    setBinarize(false);
                    setSharpen(false);
                  }}
                  className="text-slate-600 hover:text-slate-900 underline"
                >
                  Reset Filters
                </button>
                <button
                  type="button"
                  onClick={handleRunOcrOnEnhanced}
                  disabled={uploading}
                  className="px-2.5 py-1 bg-blue-700 hover:bg-blue-800 text-white rounded font-medium"
                >
                  Re-run OCR on Enhanced
                </button>
              </div>
            </div>
          )}

          {/* Document Canvas Area */}
          <div className="flex-1 bg-slate-100 overflow-auto p-4 flex items-start justify-center min-h-[480px]">
            {!selectedDoc ? (
              <div className="m-auto text-center text-xs text-slate-500">
                Select or upload a document to inspect its source layout and recognized regions.
              </div>
            ) : activePage?.imageUrl && activePage.mimeType.startsWith('image/') ? (
              <div
                className={`flex gap-4 ${viewMode === 'split' ? 'flex-col xl:flex-row' : ''}`}
                style={{ transform: `scale(${zoom}) rotate(${rotation}deg)`, transformOrigin: 'top center' }}
              >
                {(viewMode === 'original' || viewMode === 'split') && (
                  <div className="relative bg-white shadow-sm border border-slate-200 inline-block">
                    <img
                      src={activePage.imageUrl}
                      alt={selectedDoc.fileName}
                      className="max-w-[440px] w-full h-auto block"
                    />
                    {showBoxes &&
                      activePage.regions.map((r: TextRegion) => (
                        <div
                          key={r.id}
                          onClick={() => {
                            setSelectedRegionId(r.id);
                            setRightTab('regions');
                          }}
                          title={`${r.type} (${Math.round(r.confidence * 100)}%)`}
                          style={{
                            left: `${r.bbox.x}%`,
                            top: `${r.bbox.y}%`,
                            width: `${r.bbox.width}%`,
                            height: `${r.bbox.height}%`,
                          }}
                          className={`absolute border cursor-pointer transition-colors ${
                            selectedRegionId === r.id
                              ? 'border-blue-700 bg-blue-600/20'
                              : r.isHandwritten
                                ? 'border-amber-600/80 bg-amber-500/10 hover:bg-amber-500/20'
                                : 'border-blue-500/60 bg-blue-500/5 hover:bg-blue-500/15'
                          }`}
                        />
                      ))}
                  </div>
                )}

                <div
                  className={
                    viewMode === 'enhanced' || viewMode === 'split'
                      ? 'bg-white shadow-sm border border-slate-200 inline-block'
                      : 'hidden'
                  }
                >
                  <canvas ref={enhancedCanvasRef} className="max-w-[440px] w-full h-auto block" />
                </div>
              </div>
            ) : activePage?.imageUrl && activePage.mimeType === 'application/pdf' ? (
              <iframe
                src={activePage.imageUrl}
                title={selectedDoc.fileName}
                className="w-full h-[520px] bg-white border border-slate-200 rounded"
              />
            ) : (
              <div className="bg-white border border-slate-200 rounded-lg p-5 w-full max-w-lg text-xs text-slate-700 font-mono whitespace-pre-wrap">
                {activePage?.rawText || 'Processing document...'}
              </div>
            )}
          </div>
        </div>

        {/* RIGHT PANEL: Recognized Text, Disambiguations, Tables & JSON */}
        <div className="lg:col-span-4 bg-white border border-slate-200 rounded-xl flex flex-col overflow-hidden">
          <div className="px-4 py-2.5 border-b border-slate-200 flex items-center justify-between gap-2">
            <div className="inline-flex items-center p-0.5 bg-slate-100 rounded-lg">
              {(['text', 'regions', 'tables', 'json'] as const).map((t) => (
                <button
                  key={t}
                  type="button"
                  onClick={() => setRightTab(t)}
                  className={`px-2.5 py-1 text-xs font-medium rounded-md transition-colors capitalize ${
                    rightTab === t ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
                  }`}
                >
                  {t}
                </button>
              ))}
            </div>

            {selectedDoc && activePage && (
              <button
                type="button"
                onClick={handleSaveText}
                disabled={savingText}
                className="inline-flex items-center gap-1 px-2.5 py-1 bg-blue-700 hover:bg-blue-800 text-white text-xs font-medium rounded-md transition-colors"
              >
                {savedNotice ? <Check className="w-3.5 h-3.5" /> : <Save className="w-3.5 h-3.5" />}
                {savedNotice ? 'Saved' : 'Save Edits'}
              </button>
            )}
          </div>

          {selectedDoc && activePage && (
            <div className="px-4 py-2 border-b border-slate-100 bg-slate-50 text-xs text-slate-600 flex flex-wrap items-center gap-2 tabular-nums">
              <span className="font-medium text-slate-800">{selectedDoc.primaryLanguage}</span>
              <span aria-hidden="true">·</span>
              <span>{selectedDoc.scriptsDetected.join(', ') || 'Latin'}</span>
              <span aria-hidden="true">·</span>
              <span>Confidence {Math.round(selectedDoc.averageConfidence * 100)}%</span>
              {activePage.handwritingDetected && (
                <>
                  <span aria-hidden="true">·</span>
                  <span className="text-amber-700 font-medium">
                    Handwriting ({Math.round(selectedDoc.handwritingPercentage)}%)
                  </span>
                </>
              )}
            </div>
          )}

          <div className="flex-1 overflow-y-auto p-4 max-h-[580px]">
            {!activePage ? (
              <p className="text-xs text-slate-500">
                Extracted text, layout regions, tables, and character disambiguation candidates will
                appear here.
              </p>
            ) : rightTab === 'text' ? (
              <div className="space-y-3 h-full flex flex-col">
                <textarea
                  value={editedText}
                  onChange={(e) => setEditedText(e.target.value)}
                  rows={18}
                  className="w-full flex-1 text-xs leading-relaxed text-slate-900 border border-slate-200 rounded-lg p-3 focus:outline-none focus:ring-2 focus:ring-blue-600 font-sans"
                  placeholder="Recognized document text..."
                />
                {activePage.characterDisambiguations.length > 0 && (
                  <div className="border border-slate-200 rounded-lg p-3 space-y-2 bg-slate-50">
                    <p className="text-xs font-semibold text-slate-800">
                      Character Disambiguation Candidates
                    </p>
                    <div className="space-y-2">
                      {activePage.characterDisambiguations.map((d, idx) => (
                        <div key={idx} className="text-xs space-y-1 border-b border-slate-200 pb-2 last:border-none last:pb-0">
                          <div className="flex items-center justify-between">
                            <span className="font-mono text-slate-800">"{d.contextSnippet}"</span>
                            <span className="text-slate-500">{d.reason}</span>
                          </div>
                          <div className="flex flex-wrap gap-1.5">
                            {d.candidates.map((cand, ci) => (
                              <button
                                key={ci}
                                type="button"
                                onClick={() => applyDisambiguation(d.original, cand.char)}
                                className="px-2 py-0.5 bg-white border border-slate-200 hover:border-blue-400 rounded text-[11px] font-mono tabular-nums"
                              >
                                {cand.char} ({Math.round(cand.confidence * 100)}%)
                              </button>
                            ))}
                          </div>
                        </div>
                      ))}
                    </div>
                  </div>
                )}
              </div>
            ) : rightTab === 'regions' ? (
              <div className="space-y-2.5">
                {activePage.regions.map((r) => (
                  <div
                    key={r.id}
                    onClick={() => setSelectedRegionId(r.id)}
                    className={`p-3 rounded-lg border cursor-pointer text-xs space-y-1 ${
                      selectedRegionId === r.id
                        ? 'border-blue-500 bg-blue-50/50'
                        : 'border-slate-200 hover:bg-slate-50'
                    }`}
                  >
                    <div className="flex items-center justify-between text-[11px] text-slate-500 tabular-nums">
                      <span className="font-medium text-slate-800 capitalize">
                        #{r.readingOrder} · {r.type}
                      </span>
                      <span>
                        {r.language} · {Math.round(r.confidence * 100)}%
                      </span>
                    </div>
                    <p className="text-slate-900 whitespace-pre-wrap">{r.text}</p>
                  </div>
                ))}
              </div>
            ) : rightTab === 'tables' ? (
              <div className="space-y-4">
                {activePage.tables.length === 0 && activePage.equations.length === 0 ? (
                  <p className="text-xs text-slate-500">No tables or mathematical equations detected on this page.</p>
                ) : (
                  <>
                    {activePage.tables.map((t) => (
                      <div key={t.id} className="space-y-1.5">
                        <p className="text-xs font-semibold text-slate-900">{t.title || 'Extracted Table'}</p>
                        <div className="overflow-x-auto border border-slate-200 rounded-lg">
                          <table className="w-full text-left text-xs border-collapse">
                            <thead>
                              <tr className="bg-slate-50 border-b border-slate-200">
                                {t.headers.map((h, i) => (
                                  <th key={i} className="p-2 font-medium text-slate-700 border-r border-slate-200 last:border-r-0">
                                    {h}
                                  </th>
                                ))}
                              </tr>
                            </thead>
                            <tbody className="divide-y divide-slate-100">
                              {t.rows.map((row, ri) => (
                                <tr key={ri}>
                                  {row.map((cell, ci) => (
                                    <td key={ci} className="p-2 text-slate-700 border-r border-slate-100 last:border-r-0">
                                      {cell}
                                    </td>
                                  ))}
                                </tr>
                              ))}
                            </tbody>
                          </table>
                        </div>
                      </div>
                    ))}
                    {activePage.equations.map((eq) => (
                      <div key={eq.id} className="p-3 border border-slate-200 rounded-lg space-y-1 text-xs">
                        <p className="font-medium text-slate-800">{eq.description}</p>
                        <p className="font-mono text-blue-800 bg-slate-50 p-1.5 rounded">{eq.latex}</p>
                      </div>
                    ))}
                  </>
                )}
              </div>
            ) : (
              <pre className="text-[11px] font-mono text-slate-700 bg-slate-50 p-3 rounded-lg border border-slate-200 overflow-x-auto">
                {JSON.stringify(selectedDoc, null, 2)}
              </pre>
            )}
          </div>
        </div>
      </div>

      {/* Camera Scan Modal */}
      {cameraOpen && (
        <div className="fixed inset-0 z-50 bg-slate-900/60 flex items-center justify-center p-4">
          <div className="bg-white border border-slate-200 rounded-xl max-w-xl w-full overflow-hidden">
            <div className="px-4 py-3 border-b border-slate-200 flex items-center justify-between">
              <span className="text-sm font-semibold text-slate-900">Camera Document Capture</span>
              <button type="button" onClick={stopCamera} className="text-slate-400 hover:text-slate-700">
                <X className="w-4 h-4" />
              </button>
            </div>
            <div className="p-4 space-y-4">
              <video ref={videoRef} autoPlay playsInline className="w-full rounded-lg bg-slate-900" />
              <div className="flex justify-end gap-2">
                <button
                  type="button"
                  onClick={stopCamera}
                  className="px-4 py-2 text-xs font-medium text-slate-700 border border-slate-200 rounded-lg"
                >
                  Cancel
                </button>
                <button
                  type="button"
                  onClick={captureFromCamera}
                  className="px-4 py-2 text-xs font-medium text-white bg-blue-700 hover:bg-blue-800 rounded-lg inline-flex items-center gap-1.5"
                >
                  <Columns2 className="w-3.5 h-3.5" />
                  Capture & Run OCR
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
    </div>
  );
};
