import React, { useEffect, useRef, useState } from 'react';
import {
  Archive,
  BookOpen,
  ExternalLink,
  FileOutput,
  Loader2,
  Search,
  Upload,
} from 'lucide-react';
import type { LibraryBook, OcrDocument } from '../types/platform';

interface LibraryIntelligenceProps {
  books: LibraryBook[];
  documents: OcrDocument[];
  onRefresh: () => Promise<void>;
  onOpenInOcr: (docId: string) => void;
  onSendToExport: (docId: string) => void;
}

interface SearchMatch {
  bookId: string;
  documentId: string;
  bookTitle: string;
  author: string;
  language: string;
  pageNumber: number;
  snippet: string;
  imageUrl?: string;
}

export const LibraryIntelligence: React.FC<LibraryIntelligenceProps> = ({
  books,
  documents,
  onRefresh,
  onOpenInOcr,
  onSendToExport,
}) => {
  const [searchQuery, setSearchQuery] = useState('');
  const [languageFilter, setLanguageFilter] = useState('');
  const [matches, setMatches] = useState<SearchMatch[]>([]);
  const [searching, setSearching] = useState(false);
  const [selectedBookId, setSelectedBookId] = useState<string | null>(null);
  const [uploading, setUploading] = useState(false);
  const [uploadError, setUploadError] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement | null>(null);

  const selectedBook = books.find((b) => b.id === selectedBookId) || books[0] || null;
  const selectedDoc = selectedBook
    ? documents.find((d) => d.id === selectedBook.documentId) || null
    : null;

  const runSearch = async (q: string, lang: string) => {
    setSearching(true);
    try {
      const params = new URLSearchParams();
      if (q) params.set('q', q);
      if (lang) params.set('language', lang);
      const res = await fetch(`/api/v1/library/search?${params.toString()}`);
      const data = await res.json();
      setMatches(data.matches || []);
    } finally {
      setSearching(false);
    }
  };

  useEffect(() => {
    void runSearch(searchQuery, languageFilter);
  }, [books.length]);

  const handleBookUpload = async (files: FileList | null) => {
    if (!files || files.length === 0) return;
    setUploading(true);
    setUploadError(null);
    try {
      const formData = new FormData();
      formData.append('file', files[0]);
      formData.append('mode', 'library');
      formData.append('ocrProfile', 'book');
      formData.append('async', 'false');
      const res = await fetch('/api/v1/ocr/extract', { method: 'POST', body: formData });
      const data = await res.json();
      if (!res.ok) throw new Error(data.error || 'Book digitization failed');
      await onRefresh();
    } catch (err) {
      setUploadError(err instanceof Error ? err.message : 'Book digitization failed');
    } finally {
      setUploading(false);
    }
  };

  const highlightText = (snippet: string, query: string) => {
    if (!query.trim()) return snippet;
    const parts = snippet.split(new RegExp(`(${query.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')})`, 'gi'));
    return parts.map((part, idx) =>
      part.toLowerCase() === query.toLowerCase() ? (
        <mark key={idx} className="bg-amber-200 text-slate-900 px-0.5 rounded-xs">
          {part}
        </mark>
      ) : (
        part
      ),
    );
  };

  const uniqueLanguages = Array.from(new Set(books.map((b) => b.language).filter(Boolean)));

  return (
    <div className="space-y-6">
      {/* Library Header & Upload */}
      <div className="bg-white border border-slate-200 rounded-xl p-5 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-4">
        <div>
          <h1 className="text-lg font-semibold text-slate-900">Library Digitization & Search</h1>
          <p className="text-xs text-slate-500">
            Ingest books, manuscripts, and archives with automatic chapter structure detection and
            full-text search.
          </p>
        </div>

        <div className="flex items-center gap-3 shrink-0">
          <input
            ref={fileInputRef}
            type="file"
            accept=".pdf,.jpg,.jpeg,.png,.webp,.tiff,.txt"
            onChange={(e) => handleBookUpload(e.target.files)}
            className="hidden"
          />
          <button
            type="button"
            onClick={() => fileInputRef.current?.click()}
            disabled={uploading}
            className="inline-flex items-center gap-2 px-4 py-2 bg-blue-700 hover:bg-blue-800 disabled:opacity-60 text-white text-xs font-medium rounded-lg transition-colors whitespace-nowrap"
          >
            {uploading ? <Loader2 className="w-4 h-4 animate-spin" /> : <Upload className="w-4 h-4" />}
            Digitize Book / Scan
          </button>
        </div>
      </div>

      {uploadError && (
        <div className="bg-red-50 border border-red-200 rounded-xl p-3 text-xs text-red-800">
          {uploadError}
        </div>
      )}

      {/* Full-Text Library Search Bar */}
      <div className="bg-white border border-slate-200 rounded-xl p-5 space-y-4">
        <form
          onSubmit={(e) => {
            e.preventDefault();
            void runSearch(searchQuery, languageFilter);
          }}
          className="flex flex-col sm:flex-row gap-3"
        >
          <div className="relative flex-1">
            <Search className="w-4 h-4 text-slate-400 absolute left-3 top-1/2 -translate-y-1/2" />
            <input
              type="text"
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              placeholder="Search by book title, author, ISBN, chapter, or keyword..."
              className="w-full pl-9 pr-3 py-2 text-xs border border-slate-200 rounded-lg focus:outline-none focus:ring-2 focus:ring-blue-600"
            />
          </div>
          <select
            value={languageFilter}
            onChange={(e) => {
              setLanguageFilter(e.target.value);
              void runSearch(searchQuery, e.target.value);
            }}
            className="text-xs border border-slate-200 rounded-lg px-3 py-2 bg-white text-slate-700"
          >
            <option value="">All Languages</option>
            {uniqueLanguages.map((lang) => (
              <option key={lang} value={lang}>
                {lang}
              </option>
            ))}
          </select>
          <button
            type="submit"
            disabled={searching}
            className="px-4 py-2 bg-slate-900 hover:bg-slate-800 text-white text-xs font-medium rounded-lg whitespace-nowrap"
          >
            {searching ? 'Searching...' : 'Search Archive'}
          </button>
        </form>

        {books.length === 0 ? (
          <div className="py-10 text-center space-y-2">
            <BookOpen className="w-8 h-8 text-slate-300 mx-auto" />
            <p className="text-sm font-medium text-slate-900">No digitized books in archive</p>
            <p className="text-xs text-slate-500 max-w-md mx-auto">
              Upload a scanned book page or PDF above, or click "Save to Library" on any document in
              the OCR Workspace.
            </p>
          </div>
        ) : (
          <div className="grid grid-cols-1 lg:grid-cols-12 gap-5">
            {/* Books Catalog & Search Results */}
            <div className="lg:col-span-7 space-y-4">
              <div className="border border-slate-200 rounded-lg overflow-hidden">
                <div className="px-4 py-2.5 bg-slate-50 border-b border-slate-200 text-xs font-semibold text-slate-800">
                  Indexed Library Volumes ({books.length})
                </div>
                <div className="divide-y divide-slate-100">
                  {books.map((book) => (
                    <div
                      key={book.id}
                      onClick={() => setSelectedBookId(book.id)}
                      className={`p-3.5 cursor-pointer flex items-center justify-between gap-3 transition-colors ${
                        selectedBook?.id === book.id ? 'bg-blue-50/70' : 'hover:bg-slate-50'
                      }`}
                    >
                      <div className="min-w-0 space-y-1">
                        <p className="text-xs font-semibold text-slate-900 truncate">
                          {book.title}
                        </p>
                        <p className="text-xs text-slate-500 tabular-nums">
                          {book.author} · {book.language} · {book.totalPages} page(s) · Quality:{' '}
                          {book.qualityIndicator}
                        </p>
                      </div>
                      <div className="flex items-center gap-2 shrink-0">
                        <a
                          href={`/api/v1/library/books/${book.id}/archive.zip`}
                          onClick={(e) => e.stopPropagation()}
                          className="inline-flex items-center gap-1 px-2.5 py-1 border border-slate-200 hover:bg-white rounded text-xs text-slate-700"
                        >
                          <Archive className="w-3.5 h-3.5" />
                          ZIP
                        </a>
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            onSendToExport(book.documentId);
                          }}
                          className="inline-flex items-center gap-1 px-2.5 py-1 bg-blue-700 hover:bg-blue-800 text-white rounded text-xs font-medium"
                        >
                          <FileOutput className="w-3.5 h-3.5" />
                          Export
                        </button>
                      </div>
                    </div>
                  ))}
                </div>
              </div>

              {/* Search Matches */}
              <div className="space-y-2">
                <p className="text-xs font-semibold text-slate-800">
                  Full-Text Page Matches ({matches.length})
                </p>
                {matches.map((m, idx) => (
                  <div
                    key={`${m.bookId}-${m.pageNumber}-${idx}`}
                    className="border border-slate-200 rounded-lg p-3.5 space-y-2 hover:border-blue-300 transition-colors"
                  >
                    <div className="flex items-center justify-between text-xs">
                      <span className="font-semibold text-slate-900">
                        {m.bookTitle} · Page {m.pageNumber}
                      </span>
                      <button
                        type="button"
                        onClick={() => onOpenInOcr(m.documentId)}
                        className="inline-flex items-center gap-1 text-blue-700 hover:underline font-medium"
                      >
                        Open Original Page
                        <ExternalLink className="w-3 h-3" />
                      </button>
                    </div>
                    <p className="text-xs text-slate-600 leading-relaxed">
                      {highlightText(m.snippet, searchQuery)}
                    </p>
                  </div>
                ))}
              </div>
            </div>

            {/* Selected Book Structure & Metadata Inspector */}
            <div className="lg:col-span-5 border border-slate-200 rounded-lg p-4 space-y-4 bg-slate-50/50">
              {selectedBook ? (
                <>
                  <div>
                    <p className="text-xs text-slate-500">Selected Volume Metadata</p>
                    <h3 className="text-sm font-semibold text-slate-900 mt-0.5">
                      {selectedBook.title}
                    </h3>
                  </div>
                  <dl className="grid grid-cols-2 gap-x-4 gap-y-2 text-xs border-y border-slate-200 py-3">
                    <div>
                      <dt className="text-slate-500">Author</dt>
                      <dd className="font-medium text-slate-900">{selectedBook.author}</dd>
                    </div>
                    <div>
                      <dt className="text-slate-500">Publisher</dt>
                      <dd className="font-medium text-slate-900">{selectedBook.publisher}</dd>
                    </div>
                    <div>
                      <dt className="text-slate-500">Edition / Year</dt>
                      <dd className="font-medium text-slate-900">
                        {selectedBook.edition} · {selectedBook.publicationYear}
                      </dd>
                    </div>
                    <div>
                      <dt className="text-slate-500">ISBN</dt>
                      <dd className="font-mono text-slate-900">{selectedBook.isbn}</dd>
                    </div>
                  </dl>

                  <div className="space-y-2">
                    <p className="text-xs font-semibold text-slate-800">Detected Chapters</p>
                    <ul className="space-y-1.5 text-xs">
                      {selectedBook.chapters.map((ch, idx) => (
                        <li
                          key={idx}
                          className="flex items-center justify-between bg-white border border-slate-200 rounded px-3 py-1.5"
                        >
                          <span className="text-slate-800">{ch.title}</span>
                          <span className="text-slate-500 tabular-nums">p. {ch.startPage}</span>
                        </li>
                      ))}
                    </ul>
                  </div>

                  {selectedDoc?.pages?.[0]?.imageUrl && (
                    <div className="space-y-1.5">
                      <p className="text-xs font-semibold text-slate-800">Original Page Scan</p>
                      <img
                        src={selectedDoc.pages[0].imageUrl}
                        alt={selectedBook.title}
                        className="w-full max-h-64 object-contain bg-white border border-slate-200 rounded"
                      />
                    </div>
                  )}
                </>
              ) : (
                <p className="text-xs text-slate-500">Select a book to inspect its structure.</p>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
};
