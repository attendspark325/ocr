import type { LanguageDetectionSummary } from '../../src/types/platform.ts';
import type { ScriptReader } from './modelManifest.ts';

export interface Reading {
  text: string;
  confidence: number;
}

/** Letters that only the matching recognizer can produce. */
export const NATIVE_LETTERS: Record<ScriptReader, RegExp> = {
  devanagari: /[\p{Script=Devanagari}]/gu,
  telugu: /[\p{Script=Telugu}]/gu,
  tamil: /[\p{Script=Tamil}]/gu,
  arabic: /[\p{Script=Arabic}]/gu,
  korean: /[\p{Script=Hangul}]/gu,
  cyrillic: /[\p{Script=Cyrillic}]/gu,
};

export const SCRIPT_READERS = Object.keys(NATIVE_LETTERS) as ScriptReader[];

const CONTENT = /[\p{L}\p{M}\p{N}]/gu;
const count = (text: string, re: RegExp) => text.match(re)?.length ?? 0;

const MIN_NATIVE_LETTERS = 2;
const MIN_NATIVE_SHARE = 0.3;
const MIN_NATIVE_CONFIDENCE = 0.6;
/** A recognizer that finds its own script is more believable than one forced to use look-alikes. */
const NATIVE_BONUS = 1.1;

/** Whether a reading really is in the script of the recognizer that produced it. */
export function isNativeReading(script: ScriptReader, reading: Reading): boolean {
  const native = count(reading.text, NATIVE_LETTERS[script]);
  return (
    native >= MIN_NATIVE_LETTERS &&
    reading.confidence >= MIN_NATIVE_CONFIDENCE &&
    native / Math.max(1, count(reading.text, CONTENT)) >= MIN_NATIVE_SHARE
  );
}

/** Picks the most believable reading of one text line. */
export function chooseReading(base: Reading, others: Array<{ script: ScriptReader; reading: Reading }>): Reading {
  const native = others.filter((o) => isNativeReading(o.script, o.reading));
  if (native.length === 0) return base;
  const candidates = [
    { reading: base, weight: 1 },
    ...native.map((o) => ({ reading: o.reading, weight: NATIVE_BONUS })),
  ];
  const longest = Math.max(...candidates.map((c) => count(c.reading.text, CONTENT)), 1);
  const score = (c: (typeof candidates)[number]) =>
    c.weight * c.reading.confidence * Math.sqrt(count(c.reading.text, CONTENT) / longest);
  return candidates.reduce((best, c) => (score(c) > score(best) ? c : best)).reading;
}

const RTL = /[\p{Script=Arabic}\p{Script=Hebrew}]/gu;
const LTR_RUN = /[\p{Script=Latin}\p{N}]+(?:[.,:/_@&+'-][\p{Script=Latin}\p{N}]+)*/gu;
const MIRROR: Record<string, string> = { '(': ')', ')': '(', '[': ']', ']': '[', '{': '}', '}': '{', '«': '»', '»': '«' };

/** Recognizers read left to right, so Arabic comes out reversed. Puts it back in reading order. */
export function toReadingOrder(text: string): string {
  if (count(text, RTL) * 2 <= count(text, /\p{L}/gu)) return text;
  const reverse = (s: string) => (s.match(/\P{M}\p{M}*/gu) ?? []).reverse().join('');
  return Array.from(reverse(text).replace(LTR_RUN, reverse), (c) => MIRROR[c] ?? c).join('');
}

/** Script name -> language. `null` where one script serves many languages and the text must decide. */
const SCRIPTS: Array<{ script: string; language: string | null; re: RegExp }> = [
  { script: 'Latin', language: null, re: /\p{Script=Latin}/gu },
  { script: 'Devanagari', language: null, re: /\p{Script=Devanagari}/gu },
  { script: 'Telugu', language: 'Telugu', re: /\p{Script=Telugu}/gu },
  { script: 'Tamil', language: 'Tamil', re: /\p{Script=Tamil}/gu },
  { script: 'Kannada', language: 'Kannada', re: /\p{Script=Kannada}/gu },
  { script: 'Malayalam', language: 'Malayalam', re: /\p{Script=Malayalam}/gu },
  { script: 'Bengali', language: 'Bengali', re: /\p{Script=Bengali}/gu },
  { script: 'Gujarati', language: 'Gujarati', re: /\p{Script=Gujarati}/gu },
  { script: 'Gurmukhi', language: 'Punjabi', re: /\p{Script=Gurmukhi}/gu },
  { script: 'Arabic', language: null, re: /\p{Script=Arabic}/gu },
  { script: 'Hangul', language: 'Korean', re: /\p{Script=Hangul}/gu },
  { script: 'Kana', language: 'Japanese', re: /[\p{Script=Hiragana}\p{Script=Katakana}]/gu },
  { script: 'Han', language: 'Chinese', re: /\p{Script=Han}/gu },
  { script: 'Cyrillic', language: null, re: /\p{Script=Cyrillic}/gu },
];

/** Common words that tell apart languages sharing a script. */
const COMMON_WORDS: Record<string, Array<[string, RegExp]>> = {
  Latin: [
    ['English', /\b(the|and|of|to|is|in|for|was|with|on|by|are|date|name|total|no)\b/giu],
    ['French', /\b(le|la|les|des|est|une|et|dans|pour|du)\b/giu],
    ['German', /\b(der|die|das|und|ist|nicht|ein|mit|zu|von)\b/giu],
    ['Spanish', /\b(el|los|las|una|por|con|para|del|es|que)\b/giu],
  ],
  Devanagari: [
    ['Hindi', /(?<!\p{L})(है|हैं|का|की|के|में|और|से|ने|को)(?![\p{L}\p{M}])/gu],
    ['Marathi', /(?<!\p{L})(आहे|आहेत|आणि|चा|ची|चे|मध्ये|होते|नाही)(?![\p{L}\p{M}])/gu],
  ],
  Arabic: [
    ['Urdu', /[ٹڈڑںےہھگپچ]/gu],
    ['Arabic', /[ةىكي]/gu],
  ],
  Cyrillic: [
    ['Ukrainian', /[іїєґ]/giu],
    ['Russian', /[ыэъё]/giu],
  ],
};

function languageOf(script: string, text: string): string {
  const ranked = (COMMON_WORDS[script] ?? [])
    .map(([language, re]) => ({ language, hits: count(text, re) }))
    .sort((a, b) => b.hits - a.hits);
  // Without evidence, name the script instead of guessing a language.
  return ranked[0]?.hits ? ranked[0].language : `${script} script`;
}

/** Counts the scripts actually present in recognized text. Percentages are shares of letters. */
export function summarizeLanguages(text: string, confidence: number): LanguageDetectionSummary[] {
  const found = SCRIPTS.map((s) => ({ ...s, letters: count(text, s.re) })).filter((s) => s.letters > 0);
  // Japanese mixes Kana and Han; do not report its Han characters as Chinese.
  const kana = found.find((s) => s.script === 'Kana');
  const han = found.find((s) => s.script === 'Han');
  if (kana && han) {
    kana.letters += han.letters;
    found.splice(found.indexOf(han), 1);
  }
  const total = found.reduce((a, s) => a + s.letters, 0);
  return found
    .sort((a, b) => b.letters - a.letters)
    .map((s) => ({
      language: s.language ?? languageOf(s.script, text),
      script: s.script,
      percentage: Math.round((s.letters / total) * 100),
      confidence,
    }))
    .filter((s) => s.percentage > 0);
}

const HINTS: Array<[RegExp, ScriptReader]> = [
  [/hindi|marathi|sanskrit|nepali|devanagari|^(hi|mr|sa|ne)$/i, 'devanagari'],
  [/telugu|^te$/i, 'telugu'],
  [/tamil|^ta$/i, 'tamil'],
  [/arabic|urdu|persian|farsi|^(ar|ur|fa)$/i, 'arabic'],
  [/korean|hangul|^ko$/i, 'korean'],
  [/russian|ukrainian|bulgarian|serbian|cyrillic|^(ru|uk|bg|sr)$/i, 'cyrillic'],
];

/** Recognizers suggested by the user's language hints ("Hindi", "te", ...). */
export function readersForHints(hints: readonly string[]): ScriptReader[] {
  return [...new Set(hints.flatMap((h) => HINTS.filter(([re]) => re.test(h.trim())).map(([, s]) => s)))];
}
