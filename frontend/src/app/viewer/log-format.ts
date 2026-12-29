import { LogFileInfo } from '../core/models';

export type LevelClass = 'sev' | 'warn' | 'info' | '';

export type SeverityLevel = 'ERROR' | 'WARN' | 'INFO';

export const SEVERITY_LEVELS: readonly SeverityLevel[] = ['ERROR', 'WARN', 'INFO'];

export interface Segment {
  text: string;
  hit: boolean;
}

const HEADER_SCAN = 120;
const LEVEL_EN = 'SEVERE|ERROR|FATAL|WARNING|WARN|INFO|DEBUG|TRACE|CONFIG|FINE|FINER|FINEST';
/** Níveis do java.util.logging em JVM pt-BR (Java 8). */
const LEVEL_PT =
  'GRAVE|ADVERTÊNCIA|INFORMAÇÕES|CONFIGURAÇÃO|DETALHADO|MAIS DETALHADO|O MAIS DETALHADO';
/** Em português só no início da linha seguido de dois-pontos, pois "GRAVE" também é palavra comum no texto. */
const LEVEL_TOKEN = new RegExp(`(?:^|[\\s[])(${LEVEL_EN})(?=[\\s\\]:]|$)|^(${LEVEL_PT})(?=:)`);
/** Em qualquer caixa (ex.: `[info]` do RabbitMQ), só em posição de nível: logo após a data ou entre colchetes. */
const LEVEL_TOKEN_ANY_CASE = new RegExp(
  `^(?:\\d{4}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}|\\d{2}-\\w{3}-\\d{4} \\d{2}:)\\S*\\s+(${LEVEL_EN}|${LEVEL_PT})(?=[\\s\\]:]|$)|\\[(${LEVEL_EN}|${LEVEL_PT})\\]`,
  'i',
);

/** Nível no cabeçalho da linha: uma das severidades, 'OTHER' (DEBUG, TRACE...) ou null em linhas de continuação. */
function headerLevel(line: string): SeverityLevel | 'OTHER' | null {
  const head = line.length > HEADER_SCAN ? line.slice(0, HEADER_SCAN) : line;
  const upper = LEVEL_TOKEN.exec(head);
  const anyCase = LEVEL_TOKEN_ANY_CASE.exec(head);
  // o primeiro nível da linha prevalece
  const match = anyCase && (!upper || anyCase.index <= upper.index) ? anyCase : upper;
  if (!match) return null;
  switch ((match[1] ?? match[2]).toUpperCase()) {
    case 'SEVERE':
    case 'ERROR':
    case 'FATAL':
    case 'GRAVE':
      return 'ERROR';
    case 'WARNING':
    case 'WARN':
    case 'ADVERTÊNCIA':
      return 'WARN';
    case 'INFO':
    case 'INFORMAÇÕES':
      return 'INFO';
    default:
      return 'OTHER';
  }
}

/** Severidade explícita no cabeçalho da linha (null em linhas de continuação ou níveis como DEBUG/TRACE). */
export function logSeverity(line: string): SeverityLevel | null {
  const level = headerLevel(line);
  return level === 'OTHER' ? null : level;
}

/**
 * Linhas das severidades pedidas que passam em `accept`. Linhas de continuação (ex.: stack trace) seguem o último
 * cabeçalho, mesmo que ele próprio não passe em `accept`.
 */
export function filterBySeverity(
  lines: readonly string[],
  severities: ReadonlySet<SeverityLevel>,
  accept: (line: string) => boolean = () => true,
): string[] {
  let keep = false;
  return lines.filter((line) => {
    const level = headerLevel(line);
    if (level !== null) keep = level !== 'OTHER' && severities.has(level);
    return keep && accept(line);
  });
}

/** Classe CSS da linha pelo nível de log. */
export function levelClass(line: string): LevelClass {
  const sev = logSeverity(line);
  if (sev === 'ERROR') return 'sev';
  if (sev === 'WARN') return 'warn';
  if (sev === 'INFO') return 'info';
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
