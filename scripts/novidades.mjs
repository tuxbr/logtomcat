// Gera o rascunho das novidades a partir dos commits. Uso: node scripts/novidades.mjs [commit-inicial]
import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const IGNORED = ['test', 'chore', 'build', 'docs'];
const TYPES = { feat: 'NOVO', fix: 'CORRECAO' };

/** Item sugerido para um título de commit; null quando o tipo não interessa ao usuário. */
export function toItem(subject) {
  const match = /^([a-z]+)(?:\([^)]*\))?!?:\s*(.+)$/i.exec(subject);
  const type = match?.[1].toLowerCase();
  if (IGNORED.includes(type)) return null;
  const text = match ? match[2] : subject;
  return { type: TYPES[type] ?? 'MELHORIA', text: text.charAt(0).toUpperCase() + text.slice(1) };
}

/** Data local em yyyy-MM-dd (toISOString usaria UTC e viraria o dia à noite). */
export function localDate(date) {
  const pad = (n) => String(n).padStart(2, '0');
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}`;
}

/** Acrescenta o rascunho ao arquivo e devolve a mensagem para o usuário. */
export function run({ cwd, file, since, now = new Date() }) {
  const git = (...args) => execFileSync('git', args, { cwd, encoding: 'utf8', stdio: 'pipe' }).trim();
  const releases = JSON.parse(readFileSync(file, 'utf8'));
  if (releases.some((r) => r.draft)) {
    throw new Error('Já existe um rascunho em changelog.json. Revise-o e remova "draft" antes de gerar outro.');
  }

  const last = releases.reduce((a, b) => (a && a.id > b.id ? a : b), undefined);
  const base = since ?? last?.lastCommit;
  if (!base) throw new Error('Ainda não há publicação. Informe o commit inicial: node scripts/novidades.mjs <commit>');
  if (!isAncestor(git, base)) {
    throw new Error(`O commit ${base} não está no histórico atual. Informe o commit inicial: node scripts/novidades.mjs <commit>`);
  }

  const log = git('log', '--no-merges', '--reverse', '--format=%s', `${base}..HEAD`);
  const items = log.split('\n').filter(Boolean).map(toItem).filter(Boolean);
  if (items.length === 0) return `Nenhuma mudança a publicar desde ${base}.`;

  const draft = { id: (last?.id ?? 0) + 1, date: localDate(now), lastCommit: git('rev-parse', 'HEAD'), draft: true, items };
  writeFileSync(file, `${JSON.stringify([...releases, draft], null, 2)}\n`);
  return `Rascunho ${draft.id} criado com ${items.length} item(ns). Revise os textos e remova "draft" para publicar.`;
}

function isAncestor(git, commit) {
  try {
    git('merge-base', '--is-ancestor', commit, 'HEAD');
    return true;
  } catch {
    return false;
  }
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  const root = resolve(dirname(fileURLToPath(import.meta.url)), '..');
  try {
    console.log(run({ cwd: root, file: resolve(root, 'backend/src/main/resources/changelog.json'), since: process.argv[2] }));
  } catch (e) {
    console.error(e.message);
    process.exitCode = 1;
  }
}
