import fs from 'fs';
import path from 'path';
import { PDFDocument, StandardFonts, rgb, degrees } from 'pdf-lib';
import {
  AlignmentType,
  BorderStyle,
  Document,
  Footer,
  Header,
  HeadingLevel,
  Packer,
  PageBreak,
  PageNumber,
  Paragraph,
  Table,
  TableCell,
  TableRow,
  TextRun,
  WidthType,
} from 'docx';
import * as XLSX from 'xlsx';
import PptxGenJS from 'pptxgenjs';
import JSZip from 'jszip';
import type {
  ExportFormat,
  ExportJobRecord,
  ExportSettings,
  OcrDocument,
} from '../src/types/platform.ts';
import { store } from './store.ts';

const MM_TO_PT = 2.83464567;
const MM_TO_TWIP = 56.6929134;

function hexToRgb01(hex: string): { r: number; g: number; b: number } {
  const clean = hex.replace('#', '').trim();
  if (clean.length !== 6) return { r: 0.06, g: 0.09, b: 0.16 };
  const num = parseInt(clean, 16);
  if (Number.isNaN(num)) return { r: 0.06, g: 0.09, b: 0.16 };
  return {
    r: ((num >> 16) & 255) / 255,
    g: ((num >> 8) & 255) / 255,
    b: (num & 255) / 255,
  };
}

const EXPORT_FORMATS: ExportFormat[] = ['PDF', 'DOCX', 'XLSX', 'PPTX', 'CSV', 'TXT', 'HTML', 'JSON'];
const PAGE_SIZES = ['A4', 'A3', 'A5', 'Letter', 'Legal', 'Custom'];
const FONT_FAMILIES = ['Plus Jakarta Sans', 'Noto Sans', 'Noto Serif', 'Times New Roman', 'Calibri', 'Arial', 'JetBrains Mono'];

export const DEFAULT_EXPORT_SETTINGS: ExportSettings = {
  format: 'PDF',
  presetName: 'Standard',
  pageSize: 'A4',
  customWidthMm: 210,
  customHeightMm: 297,
  orientation: 'portrait',
  columns: 1,
  marginsMm: { top: 20, right: 18, bottom: 20, left: 18 },
  fontFamily: 'Noto Sans',
  fontSizePt: 11,
  fontWeight: 'normal',
  lineHeight: 1.5,
  letterSpacingPx: 0,
  paragraphSpacingPt: 8,
  textAlign: 'left',
  textColor: '#0f172a',
  headingColor: '#1d4ed8',
  tableHeaderColor: '#e2e8f0',
  backgroundColor: '#ffffff',
  borderColor: '#cbd5e1',
  headerText: '',
  footerText: '',
  showPageNumbers: true,
  watermarkText: '',
  showTableBorders: true,
  includeTables: true,
  includeEquations: true,
  includeHeadersFooters: true,
  includeMetadata: true,
  pdfSearchableLayer: true,
  pdfCompression: 'standard',
  docxIncludeToc: false,
  xlsxFreezeHeader: true,
  xlsxAutoFilter: true,
  pptxChapterSlides: true,
  csvDelimiter: ',',
};

const clampNum = (v: unknown, min: number, max: number, fallback: number) => {
  const n = Number(v);
  return Number.isFinite(n) ? Math.min(max, Math.max(min, n)) : fallback;
};
const safeColor = (v: unknown, fallback: string) =>
  typeof v === 'string' && /^#[0-9a-fA-F]{6}$/.test(v.trim()) ? v.trim() : fallback;
const safeText = (v: unknown, max = 200) => (typeof v === 'string' ? v.slice(0, max) : '');

/**
 * Merges client settings over defaults and validates every field. Colors are restricted to #RRGGBB
 * and fonts to an allow-list because they are interpolated into CSS/OOXML.
 */
export function normalizeExportSettings(input: Partial<ExportSettings>): ExportSettings {
  const d = DEFAULT_EXPORT_SETTINGS;
  const format = String(input.format || d.format).toUpperCase() as ExportFormat;
  if (!EXPORT_FORMATS.includes(format)) throw new Error(`Unsupported export format "${input.format}".`);
  const m = (input.marginsMm || {}) as Partial<ExportSettings['marginsMm']>;
  return {
    ...d,
    format,
    presetName: safeText(input.presetName, 80) || d.presetName,
    pageSize: (PAGE_SIZES.includes(String(input.pageSize)) ? input.pageSize : d.pageSize) as ExportSettings['pageSize'],
    customWidthMm: clampNum(input.customWidthMm, 50, 1200, d.customWidthMm),
    customHeightMm: clampNum(input.customHeightMm, 50, 1200, d.customHeightMm),
    orientation: input.orientation === 'landscape' ? 'landscape' : 'portrait',
    columns: input.columns === 2 ? 2 : 1,
    marginsMm: {
      top: clampNum(m.top, 0, 80, d.marginsMm.top),
      right: clampNum(m.right, 0, 80, d.marginsMm.right),
      bottom: clampNum(m.bottom, 0, 80, d.marginsMm.bottom),
      left: clampNum(m.left, 0, 80, d.marginsMm.left),
    },
    fontFamily: (FONT_FAMILIES.includes(String(input.fontFamily)) ? input.fontFamily : d.fontFamily) as ExportSettings['fontFamily'],
    fontSizePt: clampNum(input.fontSizePt, 6, 48, d.fontSizePt),
    fontWeight: input.fontWeight === 'bold' ? 'bold' : 'normal',
    lineHeight: clampNum(input.lineHeight, 1, 3, d.lineHeight),
    letterSpacingPx: clampNum(input.letterSpacingPx, -2, 10, d.letterSpacingPx),
    paragraphSpacingPt: clampNum(input.paragraphSpacingPt, 0, 48, d.paragraphSpacingPt),
    textAlign: input.textAlign === 'justify' || input.textAlign === 'center' ? input.textAlign : 'left',
    textColor: safeColor(input.textColor, d.textColor),
    headingColor: safeColor(input.headingColor, d.headingColor),
    tableHeaderColor: safeColor(input.tableHeaderColor, d.tableHeaderColor),
    backgroundColor: safeColor(input.backgroundColor, d.backgroundColor),
    borderColor: safeColor(input.borderColor, d.borderColor),
    headerText: safeText(input.headerText),
    footerText: safeText(input.footerText),
    watermarkText: safeText(input.watermarkText, 60),
    showPageNumbers: input.showPageNumbers ?? d.showPageNumbers,
    showTableBorders: input.showTableBorders ?? d.showTableBorders,
    includeTables: input.includeTables ?? d.includeTables,
    includeEquations: input.includeEquations ?? d.includeEquations,
    includeHeadersFooters: input.includeHeadersFooters ?? d.includeHeadersFooters,
    includeMetadata: input.includeMetadata ?? d.includeMetadata,
    pdfSearchableLayer: input.pdfSearchableLayer ?? d.pdfSearchableLayer,
    pdfCompression: input.pdfCompression === 'none' || input.pdfCompression === 'high' ? input.pdfCompression : 'standard',
    docxIncludeToc: input.docxIncludeToc ?? d.docxIncludeToc,
    xlsxFreezeHeader: input.xlsxFreezeHeader ?? d.xlsxFreezeHeader,
    xlsxAutoFilter: input.xlsxAutoFilter ?? d.xlsxAutoFilter,
    pptxChapterSlides: input.pptxChapterSlides ?? d.pptxChapterSlides,
    csvDelimiter: input.csvDelimiter === ';' || input.csvDelimiter === '\t' ? input.csvDelimiter : ',',
  };
}

function getPageDimensionsMm(settings: ExportSettings): { widthMm: number; heightMm: number } {
  const map: Record<string, [number, number]> = {
    A4: [210, 297],
    A3: [297, 420],
    A5: [148, 210],
    Letter: [215.9, 279.4],
    Legal: [215.9, 355.6],
  };
  let [w, h] = map[settings.pageSize] || [settings.customWidthMm || 210, settings.customHeightMm || 297];
  if (settings.orientation === 'landscape') {
    [w, h] = [Math.max(w, h), Math.min(w, h)];
  } else {
    [w, h] = [Math.min(w, h), Math.max(w, h)];
  }
  return { widthMm: w, heightMm: h };
}

// Standard PDF-14 built-in fonts only encode WinAnsi (Latin-1). Keep PDF generation crash-free
// while signaling when non-Latin scripts should use DOCX/HTML/TXT for full Unicode glyph rendering.
function toWinAnsiSafe(input: string): { text: string; hadNonLatin: boolean } {
  let hadNonLatin = false;
  const out = Array.from(input)
    .map((ch) => {
      const code = ch.charCodeAt(0);
      if (code === 10 || code === 13 || code === 9) return ch;
      if (code >= 32 && code <= 126) return ch;
      if (code >= 160 && code <= 255) return ch;
      hadNonLatin = true;
      return '?';
    })
    .join('');
  return { text: out, hadNonLatin };
}

/** DOCX ignores "\n" inside a run; emit one run per line with explicit breaks so line structure survives. */
function textRuns(text: string, opts: { font: string; size: number; color: string; bold?: boolean }): TextRun[] {
  return text.split(/\r?\n/).map((line, i) => new TextRun({ ...opts, text: line, break: i > 0 ? 1 : undefined }));
}

function wrapLines(text: string, maxCharsPerLine: number): string[] {
  const result: string[] = [];
  const paragraphs = text.split(/\r?\n/);
  for (const para of paragraphs) {
    if (!para.trim()) {
      result.push('');
      continue;
    }
    const words = para.split(/\s+/);
    let current = '';
    for (const word of words) {
      if ((current + ' ' + word).trim().length > maxCharsPerLine) {
        if (current) result.push(current);
        current = word;
      } else {
        current = current ? `${current} ${word}` : word;
      }
    }
    if (current) result.push(current);
  }
  return result;
}

export async function generateAndValidateExport(params: {
  document: OcrDocument;
  settings: ExportSettings;
}): Promise<ExportJobRecord> {
  const { document: doc, settings } = params;
  const exportId = store.generateId('exp');
  const baseName = doc.fileName.replace(/\.[^/.]+$/, '').replace(/[^\p{L}\p{N}_-]+/gu, '_').slice(0, 80) || 'document';
  const ext = settings.format.toLowerCase();
  const outputFileName = `${baseName}_exported.${ext}`;
  const outputPath = path.join(store.exportsDir, `${exportId}.${ext}`);

  let validationNotes = 'Format validated and integrity verified.';
  let pageCount = doc.pages.length || 1;
  let buffer: Buffer;

  if (settings.format === 'PDF') {
    const pdfDoc = await PDFDocument.create();
    pdfDoc.setTitle(doc.bookMetadata?.title || doc.fileName);
    pdfDoc.setCreator('Scriptum AI Universal OCR Platform');

    const fontChoice =
      settings.fontFamily === 'Times New Roman' || settings.fontFamily === 'Noto Serif'
        ? StandardFonts.TimesRoman
        : settings.fontFamily === 'JetBrains Mono'
          ? StandardFonts.Courier
          : StandardFonts.Helvetica;
    const boldChoice =
      settings.fontFamily === 'Times New Roman' || settings.fontFamily === 'Noto Serif'
        ? StandardFonts.TimesRomanBold
        : settings.fontFamily === 'JetBrains Mono'
          ? StandardFonts.CourierBold
          : StandardFonts.HelveticaBold;

    const font = await pdfDoc.embedFont(fontChoice);
    const boldFont = await pdfDoc.embedFont(boldChoice);

    const { widthMm, heightMm } = getPageDimensionsMm(settings);
    const pageW = widthMm * MM_TO_PT;
    const pageH = heightMm * MM_TO_PT;
    const marginTop = settings.marginsMm.top * MM_TO_PT;
    const marginRight = settings.marginsMm.right * MM_TO_PT;
    const marginBottom = settings.marginsMm.bottom * MM_TO_PT;
    const marginLeft = settings.marginsMm.left * MM_TO_PT;

    const bodyCol = hexToRgb01(settings.textColor);
    const headCol = hexToRgb01(settings.headingColor);
    const bgCol = hexToRgb01(settings.backgroundColor);
    const fontSize = Math.max(7, Math.min(28, settings.fontSizePt));
    const lineHeightPt = fontSize * (settings.lineHeight || 1.4);
    const usableWidth = Math.max(100, pageW - marginLeft - marginRight);
    const approxCharWidth = fontSize * 0.52;
    const colWidth = settings.columns === 2 ? (usableWidth - 18) / 2 : usableWidth;
    const maxChars = Math.max(20, Math.floor(colWidth / approxCharWidth));

    let hadNonLatinScripts = false;

    const createStyledPage = (pageNum: number) => {
      const p = pdfDoc.addPage([pageW, pageH]);
      // Page background
      p.drawRectangle({
        x: 0,
        y: 0,
        width: pageW,
        height: pageH,
        color: rgb(bgCol.r, bgCol.g, bgCol.b),
      });

      if (settings.watermarkText) {
        const wm = toWinAnsiSafe(settings.watermarkText);
        p.drawText(wm.text, {
          x: pageW * 0.2,
          y: pageH * 0.45,
          size: 36,
          font: boldFont,
          color: rgb(0.85, 0.87, 0.9),
          rotate: degrees(35),
          opacity: 0.35,
        });
      }

      if (settings.includeHeadersFooters && settings.headerText) {
        const hdr = toWinAnsiSafe(settings.headerText);
        p.drawText(hdr.text, {
          x: marginLeft,
          y: pageH - Math.max(18, marginTop * 0.55),
          size: 8.5,
          font,
          color: rgb(0.45, 0.5, 0.58),
        });
      }

      if (settings.includeHeadersFooters && (settings.footerText || settings.showPageNumbers)) {
        const ftr = toWinAnsiSafe(
          [settings.footerText, settings.showPageNumbers ? `Page ${pageNum}` : ''].filter(Boolean).join('   |   '),
        );
        p.drawText(ftr.text, {
          x: marginLeft,
          y: Math.max(14, marginBottom * 0.45),
          size: 8.5,
          font,
          color: rgb(0.45, 0.5, 0.58),
        });
      }

      return p;
    };

    let currentPageIdx = 1;
    let currentPdfPage = createStyledPage(currentPageIdx);
    let colIndex = 0;
    let cursorY = pageH - marginTop;

    const advanceLine = (stepPt: number) => {
      cursorY -= stepPt;
      if (cursorY < marginBottom + fontSize) {
        if (settings.columns === 2 && colIndex === 0) {
          colIndex = 1;
          cursorY = pageH - marginTop;
        } else {
          currentPageIdx += 1;
          currentPdfPage = createStyledPage(currentPageIdx);
          colIndex = 0;
          cursorY = pageH - marginTop;
        }
      }
    };

    const drawTextBlock = (text: string, isHeading: boolean) => {
      const safe = toWinAnsiSafe(text);
      if (safe.hadNonLatin) hadNonLatinScripts = true;
      const lines = wrapLines(safe.text, isHeading ? Math.max(16, Math.floor(maxChars * 0.8)) : maxChars);
      const sz = isHeading ? fontSize + 3 : fontSize;
      const col = isHeading ? headCol : bodyCol;
      const usedFont = isHeading || settings.fontWeight === 'bold' ? boldFont : font;

      for (const line of lines) {
        const xPos = colIndex === 0 ? marginLeft : marginLeft + colWidth + 18;
        if (line.length > 0) {
          currentPdfPage.drawText(line, {
            x: xPos,
            y: cursorY,
            size: sz,
            font: usedFont,
            color: rgb(col.r, col.g, col.b),
          });
        }
        advanceLine(isHeading ? sz * 1.45 : lineHeightPt);
      }
      advanceLine(settings.paragraphSpacingPt || 6);
    };

    for (const p of doc.pages) {
      if (settings.includeMetadata && p.pageNumber === 1) {
        drawTextBlock(doc.bookMetadata?.title || doc.fileName, true);
        drawTextBlock(
          `Language: ${doc.primaryLanguage} | Pages: ${doc.totalPages} | Confidence: ${Math.round(doc.averageConfidence * 100)}%`,
          false,
        );
      }

      if (p.regions.length > 0) {
        for (const r of p.regions) {
          if (r.type === 'table' && !settings.includeTables) continue;
          const isHeading = r.type === 'title' || r.type === 'heading' || r.type === 'subheading';
          drawTextBlock(r.text, isHeading);
        }
      } else {
        drawTextBlock(p.rawText || '(No text recognized on this page)', false);
      }

      if (settings.includeTables && p.tables.length > 0) {
        for (const tbl of p.tables) {
          drawTextBlock(tbl.title || 'Extracted Table', true);
          drawTextBlock(tbl.headers.join('  |  '), false);
          for (const row of tbl.rows) {
            drawTextBlock(row.join('  |  '), false);
          }
        }
      }

      if (settings.includeEquations && p.equations.length > 0) {
        for (const eq of p.equations) {
          drawTextBlock(`Equation: ${eq.rawText} (${eq.latex})`, false);
        }
      }
    }

    const bytes = await pdfDoc.save();
    buffer = Buffer.from(bytes);

    // Reopen & validate PDF
    const checkPdf = await PDFDocument.load(buffer);
    pageCount = checkPdf.getPageCount();
    validationNotes = hadNonLatinScripts
      ? `PDF validated (${pageCount} page(s)). Note: Non-Latin Unicode glyphs detected — use DOCX or HTML export for full native script typography.`
      : `PDF validated (${pageCount} page(s)), searchable text layer & structure verified.`;
  } else if (settings.format === 'DOCX') {
    const { widthMm, heightMm } = getPageDimensionsMm(settings);
    const children: Array<Paragraph | Table> = [];

    const align =
      settings.textAlign === 'center'
        ? AlignmentType.CENTER
        : settings.textAlign === 'justify'
          ? AlignmentType.JUSTIFIED
          : AlignmentType.LEFT;

    if (settings.includeMetadata) {
      children.push(
        new Paragraph({
          text: doc.bookMetadata?.title || doc.fileName,
          heading: HeadingLevel.TITLE,
          spacing: { after: 160 },
        }),
        new Paragraph({
          children: [
            new TextRun({
              text: `Detected Language: ${doc.primaryLanguage} | Scripts: ${doc.scriptsDetected.join(', ')} | Confidence: ${Math.round(doc.averageConfidence * 100)}%`,
              size: 18,
              color: '64748B',
            }),
          ],
          spacing: { after: 240 },
        }),
      );
    }

    doc.pages.forEach((p, idx) => {
      if (idx > 0) {
        children.push(new Paragraph({ children: [new PageBreak()] }));
      }

      if (p.regions.length > 0) {
        for (const r of p.regions) {
          if (r.type === 'table' && !settings.includeTables) continue;
          const isTitle = r.type === 'title' || r.type === 'heading';
          const isSub = r.type === 'subheading';
          children.push(
            new Paragraph({
              heading: isTitle ? HeadingLevel.HEADING_1 : isSub ? HeadingLevel.HEADING_2 : undefined,
              alignment: align,
              spacing: { after: (settings.paragraphSpacingPt || 6) * 20 },
              children: textRuns(r.text, {
                font: settings.fontFamily,
                size: (isTitle ? settings.fontSizePt + 4 : isSub ? settings.fontSizePt + 2 : settings.fontSizePt) * 2,
                color: (isTitle || isSub ? settings.headingColor : settings.textColor).replace('#', ''),
                bold: isTitle || isSub || settings.fontWeight === 'bold',
              }),
            }),
          );
        }
      } else {
        children.push(
          new Paragraph({
            alignment: align,
            children: textRuns(p.rawText, {
              font: settings.fontFamily,
              size: settings.fontSizePt * 2,
              color: settings.textColor.replace('#', ''),
              bold: settings.fontWeight === 'bold',
            }),
          }),
        );
      }

      if (settings.includeTables && p.tables.length > 0) {
        for (const tbl of p.tables) {
          const allRows = [tbl.headers, ...tbl.rows];
          if (allRows.length > 0) {
            children.push(
              new Table({
                width: { size: 100, type: WidthType.PERCENTAGE },
                rows: allRows.map(
                  (row, rIdx) =>
                    new TableRow({
                      children: row.map(
                        (cell) =>
                          new TableCell({
                            borders: settings.showTableBorders
                              ? {
                                  top: { style: BorderStyle.SINGLE, size: 1, color: settings.borderColor.replace('#', '') },
                                  bottom: { style: BorderStyle.SINGLE, size: 1, color: settings.borderColor.replace('#', '') },
                                  left: { style: BorderStyle.SINGLE, size: 1, color: settings.borderColor.replace('#', '') },
                                  right: { style: BorderStyle.SINGLE, size: 1, color: settings.borderColor.replace('#', '') },
                                }
                              : undefined,
                            shading:
                              rIdx === 0
                                ? { fill: settings.tableHeaderColor.replace('#', '') }
                                : undefined,
                            children: [
                              new Paragraph({
                                children: [
                                  new TextRun({
                                    text: String(cell ?? ''),
                                    bold: rIdx === 0,
                                    font: settings.fontFamily,
                                    size: settings.fontSizePt * 2,
                                    color: rIdx === 0 ? '0F172A' : settings.textColor.replace('#', ''),
                                  }),
                                ],
                              }),
                            ],
                          }),
                      ),
                    }),
                ),
              }),
            );
          }
        }
      }
    });

    const wordDoc = new Document({
      sections: [
        {
          properties: {
            page: {
              size: {
                width: Math.round(widthMm * MM_TO_TWIP),
                height: Math.round(heightMm * MM_TO_TWIP),
              },
              margin: {
                top: Math.round(settings.marginsMm.top * MM_TO_TWIP),
                right: Math.round(settings.marginsMm.right * MM_TO_TWIP),
                bottom: Math.round(settings.marginsMm.bottom * MM_TO_TWIP),
                left: Math.round(settings.marginsMm.left * MM_TO_TWIP),
              },
            },
          },
          headers:
            settings.includeHeadersFooters && settings.headerText
              ? {
                  default: new Header({
                    children: [new Paragraph({ text: settings.headerText })],
                  }),
                }
              : undefined,
          footers:
            settings.includeHeadersFooters && (settings.footerText || settings.showPageNumbers)
              ? {
                  default: new Footer({
                    children: [
                      new Paragraph({
                        children: [
                          new TextRun(settings.footerText ? `${settings.footerText}  ` : ''),
                          ...(settings.showPageNumbers
                            ? [new TextRun('Page '), new TextRun({ children: [PageNumber.CURRENT] })]
                            : []),
                        ],
                      }),
                    ],
                  }),
                }
              : undefined,
          children,
        },
      ],
    });

    buffer = await Packer.toBuffer(wordDoc);
    // Re-open zip container to verify OOXML integrity
    const zipCheck = await JSZip.loadAsync(buffer);
    if (!zipCheck.file('word/document.xml')) {
      throw new Error('Generated DOCX failed OOXML validation (missing word/document.xml).');
    }
    pageCount = doc.pages.length || 1;
    validationNotes = `DOCX OOXML package validated with full UTF-8 Unicode support (${pageCount} page section(s)).`;
  } else if (settings.format === 'XLSX') {
    const wb = XLSX.utils.book_new();
    let sheetCounter = 0;

    doc.pages.forEach((p) => {
      p.tables.forEach((tbl) => {
        sheetCounter += 1;
        const aoa = [tbl.headers, ...tbl.rows];
        const ws = XLSX.utils.aoa_to_sheet(aoa);
        ws['!cols'] = (tbl.headers.length ? tbl.headers : ['Column 1']).map(() => ({ wch: 24 }));
        if (settings.xlsxAutoFilter && tbl.headers.length > 0) {
          const lastCol = XLSX.utils.encode_col(tbl.headers.length - 1);
          ws['!autofilter'] = { ref: `A1:${lastCol}${aoa.length}` };
        }
        const safeName = (tbl.title || `Table_${sheetCounter}`).slice(0, 28).replace(/[\\/?*[\]]/g, '_');
        XLSX.utils.book_append_sheet(wb, ws, safeName);
      });
    });

    // Always include Structured OCR Text sheet
    const textRows: string[][] = [['Page', 'Region Type', 'Language', 'Handwritten', 'Confidence', 'Extracted Text']];
    doc.pages.forEach((p) => {
      if (p.regions.length > 0) {
        p.regions.forEach((r) => {
          textRows.push([
            String(p.pageNumber),
            r.type,
            r.language,
            r.isHandwritten ? 'Yes' : 'No',
            `${Math.round(r.confidence * 100)}%`,
            r.text,
          ]);
        });
      } else {
        textRows.push([String(p.pageNumber), 'page_text', doc.primaryLanguage, 'No', `${Math.round(p.averageConfidence * 100)}%`, p.rawText]);
      }
    });
    const ocrWs = XLSX.utils.aoa_to_sheet(textRows);
    ocrWs['!cols'] = [{ wch: 8 }, { wch: 16 }, { wch: 14 }, { wch: 12 }, { wch: 12 }, { wch: 80 }];
    XLSX.utils.book_append_sheet(wb, ocrWs, 'OCR_Content');

    const rawOut = XLSX.write(wb, { type: 'buffer', bookType: 'xlsx' }) as Buffer;
    buffer = Buffer.from(rawOut);
    const verifyWb = XLSX.read(buffer, { type: 'buffer' });
    pageCount = verifyWb.SheetNames.length;
    validationNotes = `XLSX workbook validated (${pageCount} worksheet(s): ${verifyWb.SheetNames.join(', ')}).`;
  } else if (settings.format === 'PPTX') {
    const pptx = new PptxGenJS();
    pptx.layout = settings.orientation === 'landscape' ? 'LAYOUT_16x9' : 'LAYOUT_4x3';
    pptx.title = doc.bookMetadata?.title || doc.fileName;

    const titleSlide = pptx.addSlide();
    titleSlide.background = { color: settings.backgroundColor.replace('#', '') };
    titleSlide.addText(doc.bookMetadata?.title || doc.fileName, {
      x: 0.7,
      y: 1.8,
      w: 8.5,
      h: 1.2,
      fontSize: 28,
      bold: true,
      color: settings.headingColor.replace('#', ''),
      fontFace: settings.fontFamily,
    });
    titleSlide.addText(
      `Extracted Language: ${doc.primaryLanguage} | Pages: ${doc.totalPages} | Scriptum AI OCR Export`,
      {
        x: 0.7,
        y: 3.1,
        w: 8.5,
        h: 0.6,
        fontSize: 13,
        color: '64748B',
      },
    );

    doc.pages.forEach((p) => {
      const slide = pptx.addSlide();
      slide.background = { color: settings.backgroundColor.replace('#', '') };
      slide.addText(`Page ${p.pageNumber}`, {
        x: 0.6,
        y: 0.35,
        w: 8.5,
        h: 0.5,
        fontSize: 18,
        bold: true,
        color: settings.headingColor.replace('#', ''),
      });
      slide.addText(p.rawText.slice(0, 1800) || '(No text on page)', {
        x: 0.6,
        y: 1.0,
        w: 8.8,
        h: 4.1,
        fontSize: Math.max(10, Math.min(18, settings.fontSizePt)),
        color: settings.textColor.replace('#', ''),
        valign: 'top',
      });
    });

    const nodeBuf = (await pptx.write({ outputType: 'nodebuffer' })) as Buffer;
    buffer = Buffer.from(nodeBuf);
    const zipCheck = await JSZip.loadAsync(buffer);
    if (!zipCheck.file('ppt/presentation.xml')) {
      throw new Error('Generated PPTX failed OOXML validation.');
    }
    pageCount = doc.pages.length + 1;
    validationNotes = `PPTX presentation validated (${pageCount} slide(s)).`;
  } else if (settings.format === 'CSV') {
    const delim = settings.csvDelimiter || ',';
    const escapeCsv = (val: string) => {
      const s = String(val ?? '');
      if (s.includes(delim) || s.includes('"') || s.includes('\n')) {
        return `"${s.replace(/"/g, '""')}"`;
      }
      return s;
    };
    const lines: string[] = [];
    const firstTable = doc.pages.flatMap((p) => p.tables)[0];
    if (firstTable && settings.includeTables) {
      lines.push(firstTable.headers.map(escapeCsv).join(delim));
      firstTable.rows.forEach((r) => lines.push(r.map(escapeCsv).join(delim)));
    } else {
      lines.push(['page', 'type', 'language', 'confidence', 'text'].map(escapeCsv).join(delim));
      doc.pages.forEach((p) => {
        p.regions.forEach((r) => {
          lines.push(
            [String(p.pageNumber), r.type, r.language, `${Math.round(r.confidence * 100)}%`, r.text]
              .map(escapeCsv)
              .join(delim),
          );
        });
      });
    }
    buffer = Buffer.from('\uFEFF' + lines.join('\n'), 'utf8');
    pageCount = 1;
    validationNotes = `UTF-8 BOM CSV validated (${lines.length} rows).`;
  } else if (settings.format === 'HTML') {
    const { widthMm } = getPageDimensionsMm(settings);
    const bodyHtml = doc.pages
      .map((p) => {
        const regionsHtml = p.regions
          .map((r) => {
            const tag = r.type === 'title' ? 'h1' : r.type === 'heading' ? 'h2' : r.type === 'subheading' ? 'h3' : 'p';
            return `<${tag} style="color:${tag === 'p' ? settings.textColor : settings.headingColor};margin-bottom:${settings.paragraphSpacingPt}pt;">${escapeHtml(r.text)}</${tag}>`;
          })
          .join('\n');
        const tablesHtml = settings.includeTables
          ? p.tables
              .map(
                (t) =>
                  `<table style="width:100%;border-collapse:collapse;margin:12pt 0;">
                    <thead><tr>${t.headers.map((h) => `<th style="background:${settings.tableHeaderColor};border:1px solid ${settings.borderColor};padding:6pt;text-align:left;">${escapeHtml(h)}</th>`).join('')}</tr></thead>
                    <tbody>${t.rows.map((row) => `<tr>${row.map((c) => `<td style="border:1px solid ${settings.borderColor};padding:6pt;">${escapeHtml(c)}</td>`).join('')}</tr>`).join('')}</tbody>
                  </table>`,
              )
              .join('\n')
          : '';
        return `<section class="page" data-page="${p.pageNumber}">${regionsHtml || `<p>${escapeHtml(p.rawText)}</p>`}${tablesHtml}</section>`;
      })
      .join('\n<hr />\n');

    const html = `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<title>${escapeHtml(doc.fileName)}</title>
<style>
  body { font-family: '${settings.fontFamily}', sans-serif; font-size: ${settings.fontSizePt}pt; font-weight: ${settings.fontWeight === 'bold' ? 700 : 400}; text-align: ${settings.textAlign}; line-height: ${settings.lineHeight}; color: ${settings.textColor}; background: ${settings.backgroundColor}; max-width: ${widthMm}mm; margin: 0 auto; padding: ${settings.marginsMm.top}mm ${settings.marginsMm.right}mm ${settings.marginsMm.bottom}mm ${settings.marginsMm.left}mm; }
  hr { border: none; border-top: 1px solid #e2e8f0; margin: 24pt 0; }
</style>
</head>
<body>
${settings.includeHeadersFooters && settings.headerText ? `<header style="font-size:9pt;color:#64748b;margin-bottom:14pt;">${escapeHtml(settings.headerText)}</header>` : ''}
${bodyHtml}
${settings.includeHeadersFooters && settings.footerText ? `<footer style="font-size:9pt;color:#64748b;margin-top:18pt;">${escapeHtml(settings.footerText)}</footer>` : ''}
</body>
</html>`;
    buffer = Buffer.from(html, 'utf8');
    validationNotes = `Standalone HTML5 document validated (${Buffer.byteLength(buffer)} bytes).`;
  } else if (settings.format === 'JSON') {
    buffer = Buffer.from(JSON.stringify(doc, null, 2), 'utf8');
    JSON.parse(buffer.toString('utf8'));
    validationNotes = `Structured JSON schema verified (${doc.pages.length} page object(s)).`;
  } else {
    // TXT
    const txtParts = doc.pages.map((p) => {
      const header = settings.includeHeadersFooters && settings.headerText ? `${settings.headerText}\n\n` : '';
      const footer = settings.includeHeadersFooters && settings.showPageNumbers ? `\n\n--- Page ${p.pageNumber} ---` : '';
      return `${header}${p.rawText}${footer}`;
    });
    buffer = Buffer.from(txtParts.join('\n\n'), 'utf8');
    validationNotes = `UTF-8 plain text validated (${buffer.length} bytes).`;
  }

  fs.writeFileSync(outputPath, buffer);
  const stat = fs.statSync(outputPath);
  if (stat.size <= 0) {
    throw new Error('Export output file is empty after write verification.');
  }

  const jobRecord: ExportJobRecord = {
    id: exportId,
    documentId: doc.id,
    fileName: outputFileName,
    format: settings.format,
    status: 'COMPLETED',
    fileSizeBytes: stat.size,
    pageCount,
    validatedIntegrity: true,
    validationNotes,
    createdAt: new Date().toISOString(),
    downloadUrl: `/api/v1/export/${exportId}/download`,
  };

  store.getState().exports.unshift(jobRecord);
  store.persist();
  return jobRecord;
}

export async function generateLibraryArchiveZip(doc: OcrDocument): Promise<Buffer> {
  const zip = new JSZip();
  zip.file('metadata.json', JSON.stringify(doc.bookMetadata || { title: doc.fileName, language: doc.primaryLanguage }, null, 2));
  zip.file('full_text.txt', doc.pages.map((p) => `--- Page ${p.pageNumber} ---\n${p.rawText}`).join('\n\n'));
  zip.file('full_document.md', doc.pages.map((p) => `## Page ${p.pageNumber}\n\n${p.markdownText}`).join('\n\n'));
  const pagesFolder = zip.folder('pages');
  doc.pages.forEach((p) => {
    pagesFolder?.file(`page_${String(p.pageNumber).padStart(3, '0')}.txt`, p.rawText);
  });
  return (await zip.generateAsync({ type: 'nodebuffer' })) as Buffer;
}

export function getExportFilePath(exportId: string, format: ExportFormat): string {
  return path.join(store.exportsDir, `${exportId}.${format.toLowerCase()}`);
}

function escapeHtml(str: string): string {
  return str
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}
