import React, { useRef, useState } from 'react';
import {
  AlertTriangle,
  CheckCircle2,
  ChevronLeft,
  ChevronRight,
  ClipboardCheck,
  FileOutput,
  History,
  Loader2,
  Plus,
  Upload,
} from 'lucide-react';
import type {
  ExaminationConfig,
  ExamQuestionRule,
  StudentAnswerSheet,
} from '../types/platform';

interface ExaminationIntelligenceProps {
  exams: ExaminationConfig[];
  answerSheets: StudentAnswerSheet[];
  onRefresh: () => Promise<void>;
  onExportMarksheet: (sheet: StudentAnswerSheet) => void;
}

export const ExaminationIntelligence: React.FC<ExaminationIntelligenceProps> = ({
  exams,
  answerSheets,
  onRefresh,
  onExportMarksheet,
}) => {
  const [subTab, setSubTab] = useState<'review' | 'evaluate' | 'exams' | 'results'>('review');
  const [selectedExamId, setSelectedExamId] = useState<string>(exams[0]?.id || '');
  const [selectedSheetId, setSelectedSheetId] = useState<string>(answerSheets[0]?.id || '');
  const [activeQuestionIdx, setActiveQuestionIdx] = useState(0);

  // Evaluation upload state
  const [rawTextFallback, setRawTextFallback] = useState('');
  const [evaluating, setEvaluating] = useState(false);
  const [evalError, setEvalError] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  // Teacher review state
  const [teacherName, setTeacherName] = useState('Dr. Ananya Rao (Senior Examiner)');
  const [overrideMarks, setOverrideMarks] = useState<string>('');
  const [teacherComment, setTeacherComment] = useState('');
  const [editableAnswer, setEditableAnswer] = useState('');
  const [savingReview, setSavingReview] = useState(false);
  const [zoom, setZoom] = useState(1);

  // New exam form
  const [newExamName, setNewExamName] = useState('');
  const [newSubject, setNewSubject] = useState('');
  const [newClass, setNewClass] = useState('Grade 10');
  const [newQPrompt, setNewQPrompt] = useState('');
  const [newQRef, setNewQRef] = useState('');
  const [newQScheme, setNewQScheme] = useState('');
  const [newQMax, setNewQMax] = useState(5);

  const activeExam = exams.find((e) => e.id === selectedExamId) || exams[0] || null;
  const activeSheet = answerSheets.find((s) => s.id === selectedSheetId) || answerSheets[0] || null;
  const activeEvaluation = activeSheet?.evaluations?.[activeQuestionIdx] || null;
  const matchingExamForSheet = activeSheet
    ? exams.find((e) => e.id === activeSheet.examId) || activeExam
    : activeExam;
  const activeRule: ExamQuestionRule | undefined = matchingExamForSheet?.questions.find(
    (q) => q.id === activeEvaluation?.questionId || q.questionNumber === activeEvaluation?.questionNumber,
  );

  const selectSheet = (sheet: StudentAnswerSheet) => {
    setSelectedSheetId(sheet.id);
    setActiveQuestionIdx(0);
    const firstEv = sheet.evaluations[0];
    if (firstEv) {
      setOverrideMarks(String(firstEv.teacherMarks ?? firstEv.aiSuggestedMarks));
      setTeacherComment(firstEv.teacherComment || '');
      setEditableAnswer(firstEv.extractedAnswer || '');
    }
  };

  const selectQuestionIdx = (idx: number) => {
    if (!activeSheet) return;
    const clamped = Math.max(0, Math.min(activeSheet.evaluations.length - 1, idx));
    setActiveQuestionIdx(clamped);
    const ev = activeSheet.evaluations[clamped];
    if (ev) {
      setOverrideMarks(String(ev.teacherMarks ?? ev.aiSuggestedMarks));
      setTeacherComment(ev.teacherComment || '');
      setEditableAnswer(ev.extractedAnswer || '');
    }
  };

  const handleEvaluateFile = async (file?: File) => {
    if (!activeExam) return;
    setEvaluating(true);
    setEvalError(null);
    try {
      const formData = new FormData();
      formData.append('examId', activeExam.id);
      if (file) formData.append('file', file);
      if (rawTextFallback.trim()) formData.append('rawText', rawTextFallback.trim());

      const res = await fetch('/api/v1/exams/evaluate', { method: 'POST', body: formData });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || 'Evaluation failed');

      await onRefresh();
      if (data.answerSheet) {
        selectSheet(data.answerSheet);
        setSubTab('review');
      }
    } catch (err) {
      setEvalError(err instanceof Error ? err.message : 'Evaluation failed');
    } finally {
      setEvaluating(false);
    }
  };

  const handleTeacherQuestionSave = async () => {
    if (!activeSheet || !activeEvaluation) return;
    setSavingReview(true);
    try {
      const parsedMarks = Number(overrideMarks);
      const res = await fetch('/api/v1/exams/approve', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          sheetId: activeSheet.id,
          teacherName,
          questionId: activeEvaluation.questionId,
          teacherMarks: Number.isNaN(parsedMarks) ? activeEvaluation.aiSuggestedMarks : parsedMarks,
          teacherComment,
          extractedAnswer: editableAnswer,
          action: 'UPDATE_QUESTION',
        }),
      });
      await res.json();
      await onRefresh();
    } finally {
      setSavingReview(false);
    }
  };

  const handleApproveFullSheet = async () => {
    if (!activeSheet) return;
    setSavingReview(true);
    try {
      await fetch('/api/v1/exams/approve', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          sheetId: activeSheet.id,
          teacherName,
          action: 'APPROVE_SHEET',
        }),
      });
      await onRefresh();
    } finally {
      setSavingReview(false);
    }
  };

  const handleCreateExam = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newExamName || !newSubject || !newQPrompt) return;
    const res = await fetch('/api/v1/exams', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        examName: newExamName,
        subject: newSubject,
        className: newClass,
        questions: [
          {
            questionNumber: '1',
            section: 'Section A',
            prompt: newQPrompt,
            referenceAnswer: newQRef,
            keyConcepts: newQRef.split(',').map((s) => s.trim()).filter(Boolean),
            markingScheme: newQScheme || 'Award proportional marks for correct concepts.',
            maxMarks: Number(newQMax) || 5,
            partialCreditAllowed: true,
            negativeMarks: 0,
          },
        ],
      }),
    });
    if (res.ok) {
      setNewExamName('');
      setNewSubject('');
      setNewQPrompt('');
      setNewQRef('');
      setNewQScheme('');
      await onRefresh();
    }
  };

  return (
    <div className="space-y-5">
      {/* Header & Sub-Navigation */}
      <div className="bg-white border border-slate-200 rounded-xl p-5 flex flex-col lg:flex-row lg:items-center lg:justify-between gap-4">
        <div>
          <h1 className="text-lg font-semibold text-slate-900">
            School Examination & Evaluation Platform
          </h1>
          <p className="text-xs text-slate-500">
            Handwritten answer extraction, semantic rubric comparison, provisional marks, and
            mandatory teacher approval.
          </p>
        </div>

        <div className="inline-flex items-center p-1 bg-slate-100 rounded-lg border border-slate-200 self-start">
          {(
            [
              ['review', 'Teacher Review'],
              ['evaluate', 'Evaluate Sheet'],
              ['exams', 'Exams & Keys'],
              ['results', 'Marksheet & Audit'],
            ] as const
          ).map(([id, label]) => (
            <button
              key={id}
              type="button"
              onClick={() => setSubTab(id)}
              className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
                subTab === id ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              {label}
            </button>
          ))}
        </div>
      </div>

      {/* TAB 1: THREE-PANEL TEACHER REVIEW WORKSPACE */}
      {subTab === 'review' && (
        <div className="space-y-4">
          {answerSheets.length === 0 ? (
            <div className="bg-white border border-slate-200 rounded-xl p-10 text-center space-y-3">
              <ClipboardCheck className="w-8 h-8 text-slate-300 mx-auto" />
              <p className="text-sm font-medium text-slate-900">No answer sheets evaluated yet</p>
              <p className="text-xs text-slate-500 max-w-md mx-auto">
                Upload a scanned student answer sheet or paste handwritten transcription under
                "Evaluate Sheet" to generate provisional marks for teacher verification.
              </p>
              <button
                type="button"
                onClick={() => setSubTab('evaluate')}
                className="px-4 py-2 bg-blue-700 hover:bg-blue-800 text-white text-xs font-medium rounded-lg"
              >
                Evaluate First Answer Sheet
              </button>
            </div>
          ) : (
            <>
              {/* Student Selector & Approval Bar */}
              <div className="bg-white border border-slate-200 rounded-xl p-4 flex flex-wrap items-center justify-between gap-4">
                <div className="flex flex-wrap items-center gap-3">
                  <select
                    value={activeSheet?.id || ''}
                    onChange={(e) => {
                      const s = answerSheets.find((x) => x.id === e.target.value);
                      if (s) selectSheet(s);
                    }}
                    className="text-xs border border-slate-200 rounded-lg px-3 py-1.5 bg-white font-medium text-slate-900"
                  >
                    {answerSheets.map((s) => (
                      <option key={s.id} value={s.id}>
                        {s.studentName} (Roll {s.rollNumber}) · {s.approvalStatus}
                      </option>
                    ))}
                  </select>

                  {activeSheet && (
                    <span className="text-xs text-slate-600 tabular-nums">
                      {activeSheet.className}-{activeSheet.section} · {activeSheet.subject} ·
                      Provisional: {activeSheet.provisionalTotal}/{activeSheet.maxTotal}
                      {activeSheet.finalTotal !== null &&
                        ` · Final Approved: ${activeSheet.finalTotal}/${activeSheet.maxTotal} (${activeSheet.grade})`}
                    </span>
                  )}
                </div>

                {activeSheet && (
                  <div className="flex items-center gap-2">
                    <button
                      type="button"
                      onClick={() => onExportMarksheet(activeSheet)}
                      className="inline-flex items-center gap-1.5 px-3 py-1.5 border border-slate-200 hover:bg-slate-50 text-xs font-medium rounded-lg text-slate-700"
                    >
                      <FileOutput className="w-3.5 h-3.5" />
                      Export Marksheet
                    </button>
                    <button
                      type="button"
                      onClick={handleApproveFullSheet}
                      disabled={savingReview}
                      className="inline-flex items-center gap-1.5 px-3.5 py-1.5 bg-emerald-700 hover:bg-emerald-800 text-white text-xs font-medium rounded-lg"
                    >
                      <CheckCircle2 className="w-3.5 h-3.5" />
                      {activeSheet.approvalStatus === 'TEACHER_APPROVED'
                        ? 'Re-Approve Result'
                        : 'Approve & Publish Result'}
                    </button>
                  </div>
                )}
              </div>

              {/* Three-Panel Review Grid */}
              {activeSheet && activeEvaluation && (
                <div className="grid grid-cols-1 lg:grid-cols-12 gap-4">
                  {/* LEFT PANEL: Original Answer Sheet & Student ID */}
                  <div className="lg:col-span-4 bg-white border border-slate-200 rounded-xl p-4 space-y-4">
                    <div className="flex items-center justify-between">
                      <h2 className="text-xs font-semibold text-slate-900">Original Answer Sheet</h2>
                      <div className="flex items-center gap-1 text-xs">
                        <button
                          type="button"
                          onClick={() => setZoom((z) => Math.max(0.6, z - 0.15))}
                          className="px-2 py-0.5 border border-slate-200 rounded"
                        >
                          -
                        </button>
                        <span className="font-mono tabular-nums">{Math.round(zoom * 100)}%</span>
                        <button
                          type="button"
                          onClick={() => setZoom((z) => Math.min(2, z + 0.15))}
                          className="px-2 py-0.5 border border-slate-200 rounded"
                        >
                          +
                        </button>
                      </div>
                    </div>

                    <div className="bg-slate-50 border border-slate-200 rounded-lg p-3 text-xs space-y-1.5">
                      <div className="flex items-center justify-between">
                        <span className="font-semibold text-slate-800">Student Identification</span>
                        <span className="text-slate-500 tabular-nums">
                          {Math.round(activeSheet.identificationConfidence * 100)}% conf
                        </span>
                      </div>
                      <p className="text-slate-700">
                        {activeSheet.studentName} · Roll: {activeSheet.rollNumber} · Adm:{' '}
                        {activeSheet.admissionNumber}
                      </p>
                      {activeSheet.needsIdVerification && (
                        <p className="text-amber-700 inline-flex items-center gap-1">
                          <AlertTriangle className="w-3.5 h-3.5" />
                          Low ID confidence — verify before publishing.
                        </p>
                      )}
                    </div>

                    <div className="bg-slate-100 border border-slate-200 rounded-lg p-2 min-h-[340px] overflow-auto flex items-center justify-center">
                      {activeSheet.pageImages[0] ? (
                        <img
                          src={activeSheet.pageImages[0]}
                          alt="Student Answer Sheet"
                          style={{ transform: `scale(${zoom})`, transformOrigin: 'top center' }}
                          className="max-w-full rounded"
                        />
                      ) : (
                        <p className="text-xs text-slate-500 text-center px-4">
                          Evaluated from transcribed text submission (no source scan attached).
                        </p>
                      )}
                    </div>
                  </div>

                  {/* CENTER PANEL: Recognized Answer & Question Navigation */}
                  <div className="lg:col-span-4 bg-white border border-slate-200 rounded-xl p-4 flex flex-col space-y-3">
                    <div className="flex items-center justify-between">
                      <h2 className="text-xs font-semibold text-slate-900">
                        Question {activeEvaluation.questionNumber} of {activeSheet.evaluations.length}
                      </h2>
                      <div className="flex items-center gap-1.5">
                        <button
                          type="button"
                          onClick={() => selectQuestionIdx(activeQuestionIdx - 1)}
                          disabled={activeQuestionIdx === 0}
                          className="p-1 border border-slate-200 rounded disabled:opacity-40"
                        >
                          <ChevronLeft className="w-4 h-4" />
                        </button>
                        <button
                          type="button"
                          onClick={() => selectQuestionIdx(activeQuestionIdx + 1)}
                          disabled={activeQuestionIdx >= activeSheet.evaluations.length - 1}
                          className="p-1 border border-slate-200 rounded disabled:opacity-40"
                        >
                          <ChevronRight className="w-4 h-4" />
                        </button>
                      </div>
                    </div>

                    {activeRule && (
                      <div className="p-2.5 bg-slate-50 border border-slate-200 rounded-lg text-xs text-slate-700">
                        <span className="font-semibold text-slate-900">Prompt: </span>
                        {activeRule.prompt}
                      </div>
                    )}

                    <div className="flex items-center justify-between text-xs text-slate-500 tabular-nums">
                      <span>Recognized Student Answer (Editable)</span>
                      <span>OCR Conf: {Math.round(activeEvaluation.recognitionConfidence * 100)}%</span>
                    </div>

                    {activeEvaluation.crossedOutDetected && (
                      <div className="p-2 bg-amber-50 border border-amber-200 rounded text-xs text-amber-800 flex items-center gap-1.5">
                        <AlertTriangle className="w-3.5 h-3.5 shrink-0" />
                        Crossed-out or overwritten strokes detected in this answer region.
                      </div>
                    )}

                    <textarea
                      value={editableAnswer}
                      onChange={(e) => setEditableAnswer(e.target.value)}
                      rows={12}
                      className="w-full flex-1 text-xs leading-relaxed border border-slate-200 rounded-lg p-3 focus:outline-none focus:ring-2 focus:ring-blue-600"
                    />
                  </div>

                  {/* RIGHT PANEL: Reference Answer, AI Evaluation & Teacher Override */}
                  <div className="lg:col-span-4 bg-white border border-slate-200 rounded-xl p-4 space-y-3">
                    <div className="flex items-center justify-between">
                      <h2 className="text-xs font-semibold text-slate-900">
                        AI Evaluation & Teacher Verification
                      </h2>
                      <span className="text-xs font-medium text-blue-700">
                        {activeEvaluation.status}
                      </span>
                    </div>

                    {activeRule && (
                      <div className="p-3 bg-slate-50 border border-slate-200 rounded-lg space-y-1 text-xs">
                        <p className="font-semibold text-slate-900">Reference Answer & Scheme</p>
                        <p className="text-slate-700">{activeRule.referenceAnswer}</p>
                        <p className="text-slate-500 pt-1">Scheme: {activeRule.markingScheme}</p>
                      </div>
                    )}

                    <div className="p-3 border border-slate-200 rounded-lg space-y-2 text-xs">
                      <div className="flex items-center justify-between">
                        <span className="font-semibold text-slate-900">AI Evaluation Analysis</span>
                        <span className="font-mono text-slate-700 tabular-nums">
                          Suggested: {activeEvaluation.aiSuggestedMarks}/{activeEvaluation.maxMarks}
                        </span>
                      </div>
                      <p className="text-slate-700 leading-relaxed">
                        {activeEvaluation.aiExplanation}
                      </p>
                      <div className="text-[11px] text-slate-600 tabular-nums">
                        Concept Coverage: {activeEvaluation.conceptCoveragePercent}% · Logical
                        Steps: {activeEvaluation.logicalStepsValid ? 'Valid' : 'Incomplete'} · Math:{' '}
                        {activeEvaluation.mathematicalAccuracy}
                      </div>
                      {activeEvaluation.missingContent.length > 0 && (
                        <p className="text-[11px] text-amber-800">
                          Missing: {activeEvaluation.missingContent.join('; ')}
                        </p>
                      )}
                    </div>

                    {/* Teacher Override Form */}
                    <div className="border-t border-slate-200 pt-3 space-y-2.5 text-xs">
                      <div className="grid grid-cols-2 gap-3">
                        <label className="space-y-1">
                          <span className="text-slate-600 font-medium">
                            Teacher Marks (Max {activeEvaluation.maxMarks})
                          </span>
                          <input
                            type="number"
                            min={0}
                            max={activeEvaluation.maxMarks}
                            step={0.5}
                            value={overrideMarks}
                            onChange={(e) => setOverrideMarks(e.target.value)}
                            className="w-full border border-slate-200 rounded-lg px-2.5 py-1.5 font-mono tabular-nums"
                          />
                        </label>
                        <label className="space-y-1">
                          <span className="text-slate-600 font-medium">Reviewer</span>
                          <input
                            type="text"
                            value={teacherName}
                            onChange={(e) => setTeacherName(e.target.value)}
                            className="w-full border border-slate-200 rounded-lg px-2.5 py-1.5"
                          />
                        </label>
                      </div>
                      <label className="block space-y-1">
                        <span className="text-slate-600 font-medium">Teacher Feedback Note</span>
                        <input
                          type="text"
                          value={teacherComment}
                          onChange={(e) => setTeacherComment(e.target.value)}
                          placeholder="Reason for mark override or verification note..."
                          className="w-full border border-slate-200 rounded-lg px-2.5 py-1.5"
                        />
                      </label>
                      <button
                        type="button"
                        onClick={handleTeacherQuestionSave}
                        disabled={savingReview}
                        className="w-full py-2 bg-blue-700 hover:bg-blue-800 text-white font-medium rounded-lg transition-colors"
                      >
                        {savingReview ? 'Saving Decision...' : 'Save & Approve Question'}
                      </button>
                    </div>
                  </div>
                </div>
              )}
            </>
          )}
        </div>
      )}

      {/* TAB 2: UPLOAD & EVALUATE ANSWER SHEET */}
      {subTab === 'evaluate' && (
        <div className="bg-white border border-slate-200 rounded-xl p-6 max-w-3xl space-y-5">
          <div>
            <h2 className="text-sm font-semibold text-slate-900">
              Evaluate Student Answer Sheet
            </h2>
            <p className="text-xs text-slate-500">
              Upload a scanned handwritten or printed answer script, or paste text to test semantic
              evaluation against the active marking scheme.
            </p>
          </div>

          <div className="space-y-1.5">
            <label className="text-xs font-medium text-slate-700">Target Examination</label>
            <select
              value={activeExam?.id || ''}
              onChange={(e) => setSelectedExamId(e.target.value)}
              className="w-full text-xs border border-slate-200 rounded-lg px-3 py-2 bg-white"
            >
              {exams.map((ex) => (
                <option key={ex.id} value={ex.id}>
                  {ex.examName} — {ex.className} ({ex.subject}) · {ex.totalMaxMarks} Marks
                </option>
              ))}
            </select>
          </div>

          <div className="space-y-2">
            <input
              ref={fileInputRef}
              type="file"
              accept=".pdf,.jpg,.jpeg,.png,.webp"
              onChange={(e) => {
                if (e.target.files?.[0]) void handleEvaluateFile(e.target.files[0]);
              }}
              className="hidden"
            />
            <button
              type="button"
              onClick={() => fileInputRef.current?.click()}
              disabled={evaluating}
              className="w-full py-8 border-2 border-dashed border-slate-300 hover:border-blue-500 rounded-xl flex flex-col items-center justify-center gap-2 text-xs text-slate-600 transition-colors"
            >
              {evaluating ? (
                <Loader2 className="w-6 h-6 text-blue-700 animate-spin" />
              ) : (
                <Upload className="w-6 h-6 text-slate-400" />
              )}
              <span className="font-medium text-slate-800">
                {evaluating
                  ? 'Extracting handwriting & evaluating against rubric...'
                  : 'Click to upload Answer Sheet Image or PDF'}
              </span>
              <span className="text-slate-500">Supports English, Telugu, Hindi & mixed scripts</span>
            </button>
          </div>

          <div className="space-y-2">
            <label className="text-xs font-medium text-slate-700">
              Or Evaluate Transcribed Text Directly
            </label>
            <textarea
              value={rawTextFallback}
              onChange={(e) => setRawTextFallback(e.target.value)}
              rows={6}
              placeholder={`Student: Priya Sharma | Roll No: 104\nQ1: Newton's second law states rate of change of momentum is proportional to applied force. F = ma.\nQ2: x^2 - 5x + 6 = 0 -> (x-2)(x-3)=0 so x=2, 3.\nQ3: Plants use chlorophyll and sunlight to make glucose from CO2 and H2O.`}
              className="w-full text-xs border border-slate-200 rounded-lg p-3"
            />
            <button
              type="button"
              onClick={() => void handleEvaluateFile(undefined)}
              disabled={evaluating || !rawTextFallback.trim()}
              className="px-4 py-2 bg-slate-900 hover:bg-slate-800 disabled:opacity-50 text-white text-xs font-medium rounded-lg"
            >
              Run AI Rubric Evaluation
            </button>
          </div>

          {evalError && (
            <div className="p-3 bg-red-50 border border-red-200 rounded-lg text-xs text-red-800">
              {evalError}
            </div>
          )}
        </div>
      )}

      {/* TAB 3: EXAMS & MARKING SCHEMES */}
      {subTab === 'exams' && (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
          <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
            <h2 className="text-sm font-semibold text-slate-900">Configured Examinations</h2>
            <div className="space-y-3">
              {exams.map((ex) => (
                <div key={ex.id} className="border border-slate-200 rounded-lg p-4 space-y-2">
                  <div className="flex items-center justify-between">
                    <span className="text-xs font-semibold text-slate-900">{ex.examName}</span>
                    <span className="text-xs text-slate-500 tabular-nums">
                      {ex.totalMaxMarks} Marks · {ex.questions.length} Qs
                    </span>
                  </div>
                  <p className="text-xs text-slate-600">
                    {ex.className} {ex.section} · {ex.subject} · {ex.academicYear}
                  </p>
                  <div className="space-y-1 pt-2 border-t border-slate-100">
                    {ex.questions.map((q) => (
                      <p key={q.id} className="text-xs text-slate-700">
                        <span className="font-medium">Q{q.questionNumber}</span> ({q.maxMarks}m):{' '}
                        {q.prompt}
                      </p>
                    ))}
                  </div>
                </div>
              ))}
            </div>
          </div>

          <form
            onSubmit={handleCreateExam}
            className="bg-white border border-slate-200 rounded-xl p-5 space-y-3 text-xs"
          >
            <h2 className="text-sm font-semibold text-slate-900">Create New Examination Rubric</h2>
            <div className="grid grid-cols-2 gap-3">
              <input
                type="text"
                placeholder="Exam Name (e.g. Unit Test 2)"
                value={newExamName}
                onChange={(e) => setNewExamName(e.target.value)}
                required
                className="border border-slate-200 rounded-lg px-3 py-2"
              />
              <input
                type="text"
                placeholder="Subject (e.g. Biology)"
                value={newSubject}
                onChange={(e) => setNewSubject(e.target.value)}
                required
                className="border border-slate-200 rounded-lg px-3 py-2"
              />
            </div>
            <div className="grid grid-cols-2 gap-3">
              <input
                type="text"
                placeholder="Class (e.g. Grade 10)"
                value={newClass}
                onChange={(e) => setNewClass(e.target.value)}
                className="border border-slate-200 rounded-lg px-3 py-2"
              />
              <input
                type="number"
                placeholder="Max Marks"
                value={newQMax}
                onChange={(e) => setNewQMax(Number(e.target.value))}
                className="border border-slate-200 rounded-lg px-3 py-2"
              />
            </div>
            <input
              type="text"
              placeholder="Question 1 Prompt"
              value={newQPrompt}
              onChange={(e) => setNewQPrompt(e.target.value)}
              required
              className="w-full border border-slate-200 rounded-lg px-3 py-2"
            />
            <textarea
              placeholder="Reference Answer / Key Concepts (comma-separated)"
              value={newQRef}
              onChange={(e) => setNewQRef(e.target.value)}
              rows={3}
              required
              className="w-full border border-slate-200 rounded-lg px-3 py-2"
            />
            <input
              type="text"
              placeholder="Marking Scheme Rules"
              value={newQScheme}
              onChange={(e) => setNewQScheme(e.target.value)}
              className="w-full border border-slate-200 rounded-lg px-3 py-2"
            />
            <button
              type="submit"
              className="inline-flex items-center gap-1.5 px-4 py-2 bg-blue-700 hover:bg-blue-800 text-white font-medium rounded-lg"
            >
              <Plus className="w-4 h-4" />
              Save Examination Rubric
            </button>
          </form>
        </div>
      )}

      {/* TAB 4: CLASS MARKSHEET & IMMUTABLE AUDIT TRAIL */}
      {subTab === 'results' && (
        <div className="space-y-6">
          <div className="bg-white border border-slate-200 rounded-xl overflow-hidden">
            <div className="px-5 py-4 border-b border-slate-200">
              <h2 className="text-sm font-semibold text-slate-900">Class Marksheet Register</h2>
              <p className="text-xs text-slate-500">
                Final marks remain provisional until authorized teacher approval is recorded.
              </p>
            </div>
            <div className="overflow-x-auto">
              <table className="w-full text-left text-xs border-collapse">
                <thead>
                  <tr className="bg-slate-50 border-b border-slate-200 text-slate-500 font-medium">
                    <th className="py-2.5 px-4">Roll No</th>
                    <th className="py-2.5 px-4">Student Name</th>
                    <th className="py-2.5 px-4">Subject</th>
                    <th className="py-2.5 px-4 text-right">AI Provisional</th>
                    <th className="py-2.5 px-4 text-right">Teacher Final</th>
                    <th className="py-2.5 px-4 text-right">Grade</th>
                    <th className="py-2.5 px-4">Approval Status</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100 tabular-nums">
                  {answerSheets.map((s) => (
                    <tr key={s.id} className="hover:bg-slate-50">
                      <td className="py-2.5 px-4 font-mono">{s.rollNumber}</td>
                      <td className="py-2.5 px-4 font-medium text-slate-900">{s.studentName}</td>
                      <td className="py-2.5 px-4 text-slate-600">{s.subject}</td>
                      <td className="py-2.5 px-4 text-right">
                        {s.provisionalTotal}/{s.maxTotal}
                      </td>
                      <td className="py-2.5 px-4 text-right font-semibold">
                        {s.finalTotal !== null ? `${s.finalTotal}/${s.maxTotal}` : 'Pending'}
                      </td>
                      <td className="py-2.5 px-4 text-right">{s.grade}</td>
                      <td className="py-2.5 px-4">
                        <span
                          className={
                            s.approvalStatus === 'TEACHER_APPROVED'
                              ? 'text-emerald-700 font-medium'
                              : 'text-amber-700 font-medium'
                          }
                        >
                          {s.approvalStatus === 'TEACHER_APPROVED'
                            ? `Approved (${s.passStatus})`
                            : 'Provisional'}
                        </span>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
          </div>

          {activeSheet && (
            <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
              <div className="flex items-center gap-2 text-sm font-semibold text-slate-900">
                <History className="w-4 h-4 text-slate-500" />
                Immutable Audit Trail — {activeSheet.studentName}
              </div>
              <div className="divide-y divide-slate-100 text-xs">
                {activeSheet.auditTrail.map((aud) => (
                  <div key={aud.id} className="py-2 flex flex-wrap items-center justify-between gap-2">
                    <div>
                      <span className="font-medium text-slate-900">{aud.action}</span>
                      {aud.questionNumber && (
                        <span className="text-slate-600"> · Question {aud.questionNumber}</span>
                      )}
                      {aud.newValue && (
                        <span className="text-slate-700 font-mono"> · {aud.newValue}</span>
                      )}
                      {aud.note && <span className="text-slate-500"> · {aud.note}</span>}
                    </div>
                    <span className="text-slate-500 tabular-nums">
                      {aud.actor} · {new Date(aud.timestamp).toLocaleString()}
                    </span>
                  </div>
                ))}
              </div>
            </div>
          )}
        </div>
      )}
    </div>
  );
};
