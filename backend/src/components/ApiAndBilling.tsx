import React, { useState } from 'react';
import { Check, KeyRound, Play, Plus, Trash2 } from 'lucide-react';
import type { ApiKeyRecord, SubscriptionPlan } from '../types/platform';

interface ApiPlatformProps {
  apiKeys: ApiKeyRecord[];
  onRefresh: () => Promise<void>;
}

const API_ENDPOINTS = [
  { method: 'POST', path: '/api/v1/ocr/extract', desc: 'Extract printed text, handwriting, tables, equations, and bounding boxes' },
  { method: 'POST', path: '/api/v1/ocr/detect-language', desc: 'Detect primary and secondary languages and Unicode scripts' },
  { method: 'POST', path: '/api/v1/ocr/batch', desc: 'Queue up to 20 files for asynchronous batch OCR processing' },
  { method: 'GET', path: '/api/v1/jobs/{jobId}/stream', desc: 'Subscribe to live SSE processing stage transitions' },
  { method: 'GET', path: '/api/v1/library/search', desc: 'Search digitized books, authors, ISBNs, and page snippets' },
  { method: 'POST', path: '/api/v1/exams/evaluate', desc: 'Evaluate student answer sheet against configured marking rubric' },
  { method: 'POST', path: '/api/v1/exams/approve', desc: 'Record teacher override or final result approval in audit trail' },
  { method: 'POST', path: '/api/v1/export/create', desc: 'Generate and validate PDF, DOCX, XLSX, PPTX, CSV, HTML, TXT, JSON' },
];

export const ApiPlatform: React.FC<ApiPlatformProps> = ({ apiKeys, onRefresh }) => {
  const [newKeyName, setNewKeyName] = useState('');
  const [testText, setTestText] = useState(
    'నమస్కారం, Scriptum AI supports multilingual Telugu, हिन्दी, and English OCR.',
  );
  const [testResult, setTestResult] = useState<string>('');
  const [testing, setTesting] = useState(false);

  const handleCreateKey = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!newKeyName.trim()) return;
    await fetch('/api/v1/api-keys', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ name: newKeyName }),
    });
    setNewKeyName('');
    await onRefresh();
  };

  const handleDeleteKey = async (id: string) => {
    await fetch(`/api/v1/api-keys/${id}`, { method: 'DELETE' });
    await onRefresh();
  };

  const runLiveApiTest = async () => {
    setTesting(true);
    setTestResult('');
    try {
      const res = await fetch('/api/v1/ocr/detect-language', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ text: testText }),
      });
      const data = await res.json();
      setTestResult(JSON.stringify(data, null, 2));
    } catch (err) {
      setTestResult(err instanceof Error ? err.message : 'Request failed');
    } finally {
      setTesting(false);
    }
  };

  return (
    <div className="space-y-6">
      <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
        <div>
          <h1 className="text-lg font-semibold text-slate-900">REST API Management & Keys</h1>
          <p className="text-xs text-slate-500">
            Independent versioned endpoints for external Library Management, ERP, and School
            Examination systems.
          </p>
        </div>

        <form onSubmit={handleCreateKey} className="flex flex-wrap gap-2">
          <input
            type="text"
            value={newKeyName}
            onChange={(e) => setNewKeyName(e.target.value)}
            placeholder="New API Key label (e.g. Campus Library Sync)"
            className="flex-1 min-w-[220px] text-xs border border-slate-200 rounded-lg px-3 py-2"
          />
          <button
            type="submit"
            className="inline-flex items-center gap-1.5 px-4 py-2 bg-blue-700 hover:bg-blue-800 text-white text-xs font-medium rounded-lg"
          >
            <Plus className="w-3.5 h-3.5" />
            Generate Key
          </button>
        </form>

        <div className="border border-slate-200 rounded-lg overflow-hidden">
          <table className="w-full text-left text-xs border-collapse">
            <thead>
              <tr className="bg-slate-50 border-b border-slate-200 text-slate-500 font-medium">
                <th className="py-2.5 px-4">Key Name</th>
                <th className="py-2.5 px-4">Prefix</th>
                <th className="py-2.5 px-4 text-right">Rate Limit</th>
                <th className="py-2.5 px-4 text-right">Created</th>
                <th className="py-2.5 px-4 text-right">Action</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100 tabular-nums">
              {apiKeys.map((k) => (
                <tr key={k.id}>
                  <td className="py-2.5 px-4 font-medium text-slate-900 flex items-center gap-2">
                    <KeyRound className="w-3.5 h-3.5 text-slate-400" />
                    {k.name}
                  </td>
                  <td className="py-2.5 px-4 font-mono text-slate-700">{k.prefix}••••</td>
                  <td className="py-2.5 px-4 text-right text-slate-600">{k.rateLimitPerMin}/min</td>
                  <td className="py-2.5 px-4 text-right text-slate-500">
                    {new Date(k.createdAt).toLocaleDateString()}
                  </td>
                  <td className="py-2.5 px-4 text-right">
                    <button
                      type="button"
                      onClick={() => handleDeleteKey(k.id)}
                      className="text-slate-400 hover:text-red-600"
                    >
                      <Trash2 className="w-3.5 h-3.5 inline" />
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>

      {/* Live Endpoint Explorer */}
      <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
        <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
          <h2 className="text-sm font-semibold text-slate-900">Versioned Endpoints (/api/v1)</h2>
          <div className="divide-y divide-slate-100 text-xs">
            {API_ENDPOINTS.map((ep) => (
              <div key={ep.path} className="py-2.5 space-y-0.5">
                <div className="font-mono font-semibold text-slate-900">
                  <span className="text-blue-700 mr-2">{ep.method}</span>
                  {ep.path}
                </div>
                <p className="text-slate-600">{ep.desc}</p>
              </div>
            ))}
          </div>
        </div>

        <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
          <h2 className="text-sm font-semibold text-slate-900">
            Live Endpoint Tester (POST /api/v1/ocr/detect-language)
          </h2>
          <textarea
            value={testText}
            onChange={(e) => setTestText(e.target.value)}
            rows={4}
            className="w-full text-xs border border-slate-200 rounded-lg p-3"
          />
          <button
            type="button"
            onClick={runLiveApiTest}
            disabled={testing}
            className="inline-flex items-center gap-1.5 px-4 py-2 bg-slate-900 hover:bg-slate-800 text-white text-xs font-medium rounded-lg"
          >
            <Play className="w-3.5 h-3.5" />
            {testing ? 'Executing...' : 'Send Live API Request'}
          </button>
          {testResult && (
            <pre className="text-[11px] font-mono bg-slate-50 border border-slate-200 rounded-lg p-3 overflow-x-auto text-slate-800">
              {testResult}
            </pre>
          )}
        </div>
      </div>
    </div>
  );
};

interface SubscriptionBillingProps {
  plans: SubscriptionPlan[];
  organization: {
    id: string;
    name: string;
    planId: string;
    billingCycle: 'monthly' | 'annual';
    pageQuota: number;
    pagesUsed: number;
  };
  onUpdatePlan: (planId: string, billingCycle: 'monthly' | 'annual') => Promise<void>;
}

export const SubscriptionBilling: React.FC<SubscriptionBillingProps> = ({
  plans,
  organization,
  onUpdatePlan,
}) => {
  const [cycle, setCycle] = useState<'monthly' | 'annual'>(organization.billingCycle || 'monthly');
  const [categoryFilter, setCategoryFilter] = useState<'All' | 'General' | 'Library' | 'School'>('All');

  const visiblePlans =
    categoryFilter === 'All' ? plans : plans.filter((p) => p.category === categoryFilter);

  return (
    <div className="space-y-6">
      <div className="bg-white border border-slate-200 rounded-xl p-5 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
        <div>
          <h1 className="text-lg font-semibold text-slate-900">SaaS Subscriptions & Quotas</h1>
          <p className="text-xs text-slate-500 tabular-nums">
            Current Usage: {organization.pagesUsed} / {organization.pageQuota} pages this billing
            period
          </p>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <div className="inline-flex items-center p-1 bg-slate-100 rounded-lg border border-slate-200">
            {(['All', 'General', 'Library', 'School'] as const).map((cat) => (
              <button
                key={cat}
                type="button"
                onClick={() => setCategoryFilter(cat)}
                className={`px-2.5 py-1 text-xs font-medium rounded-md ${
                  categoryFilter === cat ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
                }`}
              >
                {cat}
              </button>
            ))}
          </div>

          <div className="inline-flex items-center p-1 bg-slate-100 rounded-lg border border-slate-200">
            {(['monthly', 'annual'] as const).map((c) => (
              <button
                key={c}
                type="button"
                onClick={() => setCycle(c)}
                className={`px-2.5 py-1 text-xs font-medium rounded-md capitalize ${
                  cycle === c ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600'
                }`}
              >
                {c}
              </button>
            ))}
          </div>
        </div>
      </div>

      <div className="grid grid-cols-1 md:grid-cols-2 lg:grid-cols-3 gap-4">
        {visiblePlans.map((plan) => {
          const isCurrent = organization.planId === plan.id;
          const price = cycle === 'monthly' ? plan.monthlyPriceInr : plan.annualPriceInr;
          return (
            <div
              key={plan.id}
              className={`bg-white border rounded-xl p-5 flex flex-col justify-between space-y-4 ${
                isCurrent ? 'border-blue-600' : 'border-slate-200'
              }`}
            >
              <div className="space-y-2">
                <div className="flex items-center justify-between text-xs text-slate-500">
                  <span>{plan.category} Solution</span>
                  {isCurrent && <span className="font-semibold text-blue-700">Active Plan</span>}
                </div>
                <h2 className="text-base font-semibold text-slate-900">{plan.name}</h2>
                <div className="text-2xl font-semibold text-slate-900 tabular-nums">
                  {price === null ? 'Custom' : `₹${price.toLocaleString('en-IN')}`}
                  {price !== null && (
                    <span className="text-xs font-normal text-slate-500">
                      /{cycle === 'monthly' ? 'mo' : 'yr'}
                    </span>
                  )}
                </div>
                <ul className="space-y-1.5 pt-2 border-t border-slate-100 text-xs text-slate-700">
                  {plan.features.map((feat) => (
                    <li key={feat} className="flex items-start gap-2">
                      <Check className="w-3.5 h-3.5 text-blue-700 shrink-0 mt-0.5" />
                      <span>{feat}</span>
                    </li>
                  ))}
                </ul>
              </div>

              <button
                type="button"
                disabled={isCurrent}
                onClick={() => onUpdatePlan(plan.id, cycle)}
                className={`w-full py-2 text-xs font-medium rounded-lg transition-colors ${
                  isCurrent
                    ? 'bg-slate-100 text-slate-500 cursor-default'
                    : 'bg-slate-900 hover:bg-slate-800 text-white'
                }`}
              >
                {isCurrent ? 'Current Plan' : 'Switch to Plan'}
              </button>
            </div>
          );
        })}
      </div>
    </div>
  );
};
