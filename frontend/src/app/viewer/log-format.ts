import { LogFileInfo } from '../core/models';

export type LevelClass = 'sev' | 'warn' | '';

export interface Segment {
  text: string;
  hit: boolean;
}

const SEV = / (SEVERE|ERROR) /;
const WARN = / (WARNING|WARN) /;

/** Classe CSS da linha pelo nível de log. */
export function levelClass(line: string): LevelClass {
  if (SEV.test(line)) return 'sev';
  if (WARN.test(line)) return 'warn';
  return '';
}

/** Divide a linha em trechos, marcando os que casam com o termo (sem diferenciar maiúsculas). */
export function highlight(line: string, term: string, regex: boolean): Segment[] {
  const whole: Segment[] = [{ text: line, hit: false }];
  if (!term) return whole;
  let re: RegExp;
  try {
    re = new RegExp(regex ? term : escapeRegex(term), 'gi');
  } catch {
    return whole;
  }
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

/** Se a linha casa com o termo (literal ou regex, sem diferenciar maiúsculas). Termo vazio ou regex inválida casam tudo. */
export function matches(line: string, term: string, regex: boolean): boolean {
  if (!term) return true;
  try {
    return new RegExp(regex ? term : escapeRegex(term), 'i').test(line);
  } catch {
    return true;
  }
}

/** Nome do arquivo do dia, na data local do navegador: catalina.AAAA-MM-DD.log. */
export function todayLogName(d: Date = new Date()): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `catalina.${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}.log`;
}

/** Arquivo aberto por padrão: o de hoje; senão catalina.out; senão o primeiro da lista. */
export function pickDefaultFile(files: LogFileInfo[], today: string): string | null {
  if (files.some((f) => f.name === today)) return today;
  if (files.some((f) => f.name === 'catalina.out')) return 'catalina.out';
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
