import { LogFileInfo } from '../core/models';

export type LevelClass = 'sev' | 'warn' | '';

export type SeverityLevel = 'ERROR' | 'WARN' | 'INFO';

export const SEVERITY_LEVELS: readonly SeverityLevel[] = ['ERROR', 'WARN', 'INFO'];

export interface Segment {
  text: string;
  hit: boolean;
}

type RawLevel = SeverityLevel | 'OTHER';

const HEADER_SCAN = 120;
const LEVEL_TOKEN =
  /(?:^|[\s[])(SEVERE|ERROR|FATAL|WARNING|WARN|INFO|DEBUG|TRACE|CONFIG|FINE|FINER|FINEST)(?=[\s\]:]|$)/;
const ENTRY_START = /^(?:\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}|\d{2}-\w{3}-\d{4} \d{2}:|— )/;

function detectRawLevel(line: string): RawLevel | null {
  const head = line.length > HEADER_SCAN ? line.slice(0, HEADER_SCAN) : line;
  const match = LEVEL_TOKEN.exec(head);
  if (!match) return null;
  switch (match[1]) {
    case 'SEVERE':
    case 'ERROR':
    case 'FATAL':
      return 'ERROR';
    case 'WARNING':
    case 'WARN':
      return 'WARN';
    case 'INFO':
      return 'INFO';
    default:
      return 'OTHER';
  }
}

/** Severidade explícita no cabeçalho da linha (null em linhas de continuação ou níveis como DEBUG/TRACE). */
export function logSeverity(line: string): SeverityLevel | null {
  const raw = detectRawLevel(line);
  return raw === 'ERROR' || raw === 'WARN' || raw === 'INFO' ? raw : null;
}

/** Classe CSS da linha pelo nível de log. */
export function levelClass(line: string): LevelClass {
  const sev = logSeverity(line);
  if (sev === 'ERROR') return 'sev';
  if (sev === 'WARN') return 'warn';
  return '';
}

/** Conta ocorrências (linhas de cabeçalho) por severidade. */
export function countBySeverity(lines: readonly string[]): Record<SeverityLevel, number> {
  const counts: Record<SeverityLevel, number> = { ERROR: 0, WARN: 0, INFO: 0 };
  for (const line of lines) {
    const sev = logSeverity(line);
    if (sev) counts[sev]++;
  }
  return counts;
}

/**
 * Filtra linhas pelas severidades selecionadas; conjunto vazio devolve todas.
 * Linhas de continuação (ex.: stack trace) herdam a severidade da entrada imediatamente anterior.
 */
export function filterBySeverity(lines: string[], active: ReadonlySet<SeverityLevel>): string[] {
  if (active.size === 0) return lines;
  const out: string[] = [];
  let current: SeverityLevel | null = null;
  for (const line of lines) {
    const raw = detectRawLevel(line);
    if (raw === 'ERROR' || raw === 'WARN' || raw === 'INFO') {
      current = raw;
    } else if (raw === 'OTHER' || ENTRY_START.test(line)) {
      current = null;
    }
    if (current !== null && active.has(current)) out.push(line);
  }
  return out;
}

/** Compila o padrão de busca (sem flag global) uma única vez; devolve null se vazio ou regex inválida. */
export function compilePattern(term: string, regex: boolean): RegExp | null {
  if (!term) return null;
  try {
    return new RegExp(regex ? term : escapeRegex(term), 'i');
  } catch {
    return null;
  }
}

/** Divide a linha em trechos usando um padrão pré-compilado. */
export function highlightWithPattern(line: string, pattern: RegExp | null): Segment[] {
  const whole: Segment[] = [{ text: line, hit: false }];
  if (!pattern) return whole;
  const re = new RegExp(pattern.source, 'gi');
  const out: Segment[] = [];
  let last = 0;
  for (const m of line.matchAll(re)) {
    const start = m.index ?? 0;
    if (m[0] === '') return whole; // regex que casa vazio não destaca nada
    if (start > last) out.push({ text: line.slice(last, start), hit: false });
    out.push({ text: m[0], hit: true });
    last = start + m[0].length;
  }
  if (out.length === 0) return whole;
  if (last < line.length) out.push({ text: line.slice(last), hit: false });
  return out;
}

/** Divide a linha em trechos, marcando os que casam com o termo (sem diferenciar maiúsculas). */
export function highlight(line: string, term: string, regex: boolean): Segment[] {
  return highlightWithPattern(line, compilePattern(term, regex));
}

/** Se a linha casa com o termo (literal ou regex, sem diferenciar maiúsculas). Termo vazio ou regex inválida casam tudo. */
export function matches(line: string, term: string, regex: boolean): boolean {
  const pattern = compilePattern(term, regex);
  return pattern ? pattern.test(line) : true;
}

/** Nome do arquivo do dia, na data local do navegador: catalina.AAAA-MM-DD.log. */
export function todayLogName(d: Date = new Date()): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `catalina.${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}.log`;
}

/** Arquivo aberto por padrão: catalina.out; senão o de hoje; senão o primeiro da lista. */
export function pickDefaultFile(files: LogFileInfo[], today: string): string | null {
  if (files.some((f) => f.name === 'catalina.out')) return 'catalina.out';
  if (files.some((f) => f.name === today)) return today;
  return files[0]?.name ?? null;
}

const DATED = /^catalina\.\d{4}-\d{2}-\d{2}\.log$/;

/**
 * Arquivo que ainda cresce e pode ser acompanhado ao vivo: qualquer um que não seja datado (ex.: catalina.out) ou o
 * datado mais recente da lista. Datados mais antigos são histórico: abrem em "Últimas linhas".
 */
export function isCurrentFile(name: string, files: LogFileInfo[]): boolean {
  if (!DATED.test(name)) return true;
  const newest = files.map((f) => f.name).filter((n) => DATED.test(n)).sort().at(-1);
  return newest === undefined || name >= newest;
}

function escapeRegex(s: string): string {
  return s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
}
