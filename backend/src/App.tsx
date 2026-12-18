/**
 * @license
 * SPDX-License-Identifier: Apache-2.0
 */

import React, { useCallback, useEffect, useState } from 'react';
import {
  BookOpen,
  CreditCard,
  FileOutput,
  GraduationCap,
  KeyRound,
  LayoutDashboard,
  Menu,
  ScanText,
  Settings as SettingsIcon,
  Upload,
  X,
} from 'lucide-react';
import { OverviewDashboard } from './components/OverviewDashboard';
import { OcrWorkspace } from './components/OcrWorkspace';
import { LibraryIntelligence } from './components/LibraryIntelligence';
import { ExaminationIntelligence } from './components/ExaminationIntelligence';
import { ExportStudio } from './components/ExportStudio';
import { ApiPlatform, SubscriptionBilling } from './components/ApiAndBilling';
import type {
  ApiKeyRecord,
  ExaminationConfig,
  ExportJobRecord,
  LibraryBook,
  OcrDocument,
  PlatformOverviewStats,
  StudentAnswerSheet,
  SubscriptionPlan,
  WorkspaceMode,
} from './types/platform';

type NavTab = 'overview' | 'ocr' | 'library' | 'exams' | 'export' | 'api' | 'billing' | 'settings';

const NAV_ITEMS: Array<{ id: NavTab; label: string; icon: React.ComponentType<{ className?: string }> }> = [
  { id: 'overview', label: 'Overview', icon: LayoutDashboard },
  { id: 'ocr', label: 'OCR Workspace', icon: ScanText },
  { id: 'library', label: 'Library Intelligence', icon: BookOpen },
  { id: 'exams', label: 'Examination Portal', icon: GraduationCap },
  { id: 'export', label: 'Export Studio', icon: FileOutput },
  { id: 'api', label: 'API Platform', icon: KeyRound },
  { id: 'billing', label: 'Subscription', icon: CreditCard },
  { id: 'settings', label: 'Settings', icon: SettingsIcon },
];

export default function App() {
  const [activeTab, setActiveTab] = useState<NavTab>('overview');
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false);
  const [loading, setLoading] = useState(true);

  const [overview, setOverview] = useState<PlatformOverviewStats | null>(null);
  const [organization, setOrganization] = useState<{
    id: string;
    name: string;
    workspaceMode: WorkspaceMode;
    planId: string;
    billingCycle: 'monthly' | 'annual';
    pageQuota: number;
    pagesUsed: number;
  }>({
    id: 'org_primary_01',
    name: 'Central Academic & Library Consortium',
    workspaceMode: 'general',
    planId: 'general-pro',
    billingCycle: 'monthly',
    pageQuota: 5000,
    pagesUsed: 0,
  });
  const [plans, setPlans] = useState<SubscriptionPlan[]>([]);
  const [documents, setDocuments] = useState<OcrDocument[]>([]);
  const [books, setBooks] = useState<LibraryBook[]>([]);
  const [exams, setExams] = useState<ExaminationConfig[]>([]);
  const [answerSheets, setAnswerSheets] = useState<StudentAnswerSheet[]>([]);
  const [exportsList, setExportsList] = useState<ExportJobRecord[]>([]);
  const [apiKeys, setApiKeys] = useState<ApiKeyRecord[]>([]);

  const [selectedDocId, setSelectedDocId] = useState<string | null>(null);
  const [exportDocId, setExportDocId] = useState<string | null>(null);
  const [orgNameDraft, setOrgNameDraft] = useState('');

  const refreshAll = useCallback(async () => {
    try {
      const [ovRes, docRes, libRes, exRes, expRes, keyRes] = await Promise.all([
        fetch('/api/v1/overview'),
        fetch('/api/v1/documents'),
        fetch('/api/v1/library/books'),
        fetch('/api/v1/exams'),
        fetch('/api/v1/exports'),
        fetch('/api/v1/api-keys'),
      ]);

      if (ovRes.ok) {
        const ovData = await ovRes.json();
        setOverview(ovData.overview);
        setOrganization(ovData.organization);
        setOrgNameDraft(ovData.organization.name);
        setPlans(ovData.plans || []);
      }
      if (docRes.ok) {
        const dData = await docRes.json();
        setDocuments(dData.documents || []);
      }
      if (libRes.ok) {
        const lData = await libRes.json();
        setBooks(lData.books || []);
      }
      if (exRes.ok) {
        const eData = await exRes.json();
        setExams(eData.exams || []);
        setAnswerSheets(eData.answerSheets || []);
      }
      if (expRes.ok) {
        const xData = await expRes.json();
        setExportsList(xData.exports || []);
      }
      if (keyRes.ok) {
        const kData = await keyRes.json();
        setApiKeys(kData.apiKeys || []);
      }
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refreshAll();
  }, [refreshAll]);

  const handleSwitchMode = async (mode: WorkspaceMode) => {
    await fetch('/api/v1/organization', {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ workspaceMode: mode }),
    });
    await refreshAll();
  };

  const handleUpdatePlan = async (planId: string, billingCycle: 'monthly' | 'annual') => {
    await fetch('/api/v1/organization', {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ planId, billingCycle }),
    });
    await refreshAll();
  };

  const handleSaveOrgSettings = async (e: React.FormEvent) => {
    e.preventDefault();
    await fetch('/api/v1/organization', {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name: orgNameDraft }),
    });
    await refreshAll();
  };

  const handleExportMarksheet = async (sheet: StudentAnswerSheet) => {
    const csvRows = [
      ['Question', 'Max Marks', 'AI Suggested', 'Teacher Final', 'Status', 'Evaluation Notes'],
      ...sheet.evaluations.map((ev) => [
        `Q${ev.questionNumber}`,
        String(ev.maxMarks),
        String(ev.aiSuggestedMarks),
        String(ev.teacherMarks ?? ev.aiSuggestedMarks),
        ev.status,
        ev.aiExplanation.replace(/[\r\n,]+/g, ' '),
      ]),
    ];
    const csvContent = csvRows.map((r) => r.join(',')).join('\n');
    const file = new File(
      [csvContent],
      `${sheet.studentName.replace(/\s+/g, '_')}_Roll_${sheet.rollNumber}_Marksheet.csv`,
      { type: 'text/csv' },
    );
    const formData = new FormData();
    formData.append('file', file);
    formData.append('mode', 'school');
    formData.append('ocrProfile', 'table');
    formData.append('async', 'false');

    const res = await fetch('/api/v1/ocr/extract', { method: 'POST', body: formData });
    const data = await res.json();
    if (res.ok && data.jobId) {
      await refreshAll();
      setExportDocId(data.jobId);
      setActiveTab('export');
    }
  };

  const activeNavLabel = NAV_ITEMS.find((n) => n.id === activeTab)?.label || 'Overview';

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900 flex">
      {/* Desktop Sidebar */}
      <aside className="hidden lg:flex lg:flex-col w-64 bg-white border-r border-slate-200 shrink-0">
        <div className="h-14 px-5 border-b border-slate-200 flex items-center">
          <span className="font-display text-base font-bold tracking-tight text-slate-900 whitespace-nowrap">
            Scriptum AI
          </span>
        </div>

        <nav className="flex-1 p-3 space-y-1">
          {NAV_ITEMS.map((item) => {
            const Icon = item.icon;
            const active = activeTab === item.id;
            return (
              <button
                key={item.id}
                type="button"
                onClick={() => setActiveTab(item.id)}
                className={`w-full flex items-center gap-3 px-3 py-2 rounded-lg text-xs font-medium transition-colors whitespace-nowrap ${
                  active
                    ? 'bg-blue-50 text-blue-800'
                    : 'text-slate-600 hover:bg-slate-50 hover:text-slate-900'
                }`}
              >
                <Icon className={`w-4 h-4 shrink-0 ${active ? 'text-blue-700' : 'text-slate-400'}`} />
                {item.label}
              </button>
            );
          })}
        </nav>

        <div className="p-4 border-t border-slate-200 text-xs space-y-1.5">
          <p className="font-medium text-slate-800 truncate">{organization.name}</p>
          <p className="text-slate-500 tabular-nums">
            {organization.pagesUsed} / {organization.pageQuota} pages used
          </p>
        </div>
      </aside>

      {/* Mobile Navigation Drawer */}
      {mobileMenuOpen && (
        <div className="fixed inset-0 z-50 lg:hidden flex">
          <div className="fixed inset-0 bg-slate-900/40" onClick={() => setMobileMenuOpen(false)} />
          <aside className="relative w-64 bg-white border-r border-slate-200 flex flex-col z-10">
            <div className="h-14 px-4 border-b border-slate-200 flex items-center justify-between">
              <span className="font-display text-base font-bold text-slate-900">Scriptum AI</span>
              <button
                type="button"
                onClick={() => setMobileMenuOpen(false)}
                className="p-1.5 text-slate-500"
              >
                <X className="w-4 h-4" />
              </button>
            </div>
            <nav className="flex-1 p-3 space-y-1">
              {NAV_ITEMS.map((item) => {
                const Icon = item.icon;
                const active = activeTab === item.id;
                return (
                  <button
                    key={item.id}
                    type="button"
                    onClick={() => {
                      setActiveTab(item.id);
                      setMobileMenuOpen(false);
                    }}
                    className={`w-full flex items-center gap-3 px-3 py-2.5 rounded-lg text-xs font-medium ${
                      active ? 'bg-blue-50 text-blue-800' : 'text-slate-600'
                    }`}
                  >
                    <Icon className="w-4 h-4" />
                    {item.label}
                  </button>
                );
              })}
            </nav>
          </aside>
        </div>
      )}

      {/* Main Content Area */}
      <div className="flex-1 flex flex-col min-w-0">
        {/* Top Bar Contract */}
        <header className="h-14 bg-white border-b border-slate-200 px-4 lg:px-6 flex items-center justify-between gap-4 shrink-0">
          <div className="flex items-center gap-3 min-w-0">
            <button
              type="button"
              onClick={() => setMobileMenuOpen(true)}
              className="lg:hidden p-1.5 text-slate-600 hover:bg-slate-100 rounded-md"
              aria-label="Open navigation"
            >
              <Menu className="w-5 h-5" />
            </button>
            <div className="flex items-center gap-2 text-xs truncate">
              <span className="text-slate-500">Workspace</span>
              <span className="text-slate-300">/</span>
              <span className="font-semibold text-slate-900">{activeNavLabel}</span>
            </div>
          </div>

          <div className="flex items-center gap-3 shrink-0">
            <button
              type="button"
              onClick={() => setActiveTab('ocr')}
              className="inline-flex items-center gap-1.5 px-3.5 py-1.5 bg-blue-700 hover:bg-blue-800 text-white text-xs font-medium rounded-lg transition-colors whitespace-nowrap"
            >
              <Upload className="w-3.5 h-3.5" />
              New OCR Job
            </button>
          </div>
        </header>

        <main className="flex-1 p-4 lg:p-6 max-w-[1440px] w-full mx-auto">
          {loading ? (
            <div className="space-y-4">
              <div className="h-24 bg-white border border-slate-200 rounded-xl animate-pulse" />
              <div className="grid grid-cols-1 md:grid-cols-4 gap-4">
                {[1, 2, 3, 4].map((n) => (
                  <div key={n} className="h-24 bg-white border border-slate-200 rounded-xl animate-pulse" />
                ))}
              </div>
            </div>
          ) : (
            <>
              {activeTab === 'overview' && (
                <OverviewDashboard
                  overview={overview}
                  organization={organization}
                  documents={documents}
                  exports={exportsList}
                  onSwitchMode={handleSwitchMode}
                  onNavigate={(tab) => setActiveTab(tab as NavTab)}
                  onOpenDocument={(id) => {
                    setSelectedDocId(id);
                    setActiveTab('ocr');
                  }}
                />
              )}

              {activeTab === 'ocr' && (
                <OcrWorkspace
                  documents={documents}
                  selectedDocId={selectedDocId}
                  workspaceMode={organization.workspaceMode}
                  onSelectDoc={setSelectedDocId}
                  onRefresh={refreshAll}
                  onSendToExport={(id) => {
                    setExportDocId(id);
                    setActiveTab('export');
                  }}
                />
              )}

              {activeTab === 'library' && (
                <LibraryIntelligence
                  books={books}
                  documents={documents}
                  onRefresh={refreshAll}
                  onOpenInOcr={(docId) => {
                    setSelectedDocId(docId);
                    setActiveTab('ocr');
                  }}
                  onSendToExport={(docId) => {
                    setExportDocId(docId);
                    setActiveTab('export');
                  }}
                />
              )}

              {activeTab === 'exams' && (
                <ExaminationIntelligence
                  exams={exams}
                  answerSheets={answerSheets}
                  onRefresh={refreshAll}
                  onExportMarksheet={handleExportMarksheet}
                />
              )}

              {activeTab === 'export' && (
                <ExportStudio
                  documents={documents}
                  exports={exportsList}
                  initialDocId={exportDocId || selectedDocId}
                  onRefresh={refreshAll}
                  onNavigateToOcr={() => setActiveTab('ocr')}
                />
              )}

              {activeTab === 'api' && (
                <ApiPlatform apiKeys={apiKeys} onRefresh={refreshAll} />
              )}

              {activeTab === 'billing' && (
                <SubscriptionBilling
                  plans={plans}
                  organization={organization}
                  onUpdatePlan={handleUpdatePlan}
                />
              )}

              {activeTab === 'settings' && (
                <div className="bg-white border border-slate-200 rounded-xl p-6 max-w-2xl space-y-5">
                  <div>
                    <h1 className="text-lg font-semibold text-slate-900">
                      Organization & Tenant Settings
                    </h1>
                    <p className="text-xs text-slate-500">
                      Configure workspace branding, tenant isolation ID, and default processing mode.
                    </p>
                  </div>

                  <form onSubmit={handleSaveOrgSettings} className="space-y-4 text-xs">
                    <label className="block space-y-1.5">
                      <span className="font-medium text-slate-700">Organization / Institution Name</span>
                      <input
                        type="text"
                        value={orgNameDraft}
                        onChange={(e) => setOrgNameDraft(e.target.value)}
                        className="w-full border border-slate-200 rounded-lg px-3 py-2"
                      />
                    </label>
                    <div className="space-y-1.5">
                      <span className="font-medium text-slate-700">Tenant Isolation Identifier</span>
                      <p className="font-mono text-slate-600 bg-slate-50 border border-slate-200 rounded-lg px-3 py-2">
                        {organization.id}
                      </p>
                    </div>
                    <button
                      type="submit"
                      className="px-4 py-2 bg-blue-700 hover:bg-blue-800 text-white font-medium rounded-lg"
                    >
                      Save Organization Profile
                    </button>
                  </form>
                </div>
              )}
            </>
          )}
        </main>
      </div>
    </div>
  );
}
