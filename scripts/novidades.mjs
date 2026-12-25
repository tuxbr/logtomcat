// Gera as novidades a partir dos commits. Uso: node scripts/novidades.mjs [--publicar] [commit-inicial]
// Sem --publicar cria um rascunho para revisar; com --publicar (usado no build) publica e comita o arquivo.
import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, relative, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { nextVersion } from './versao.mjs';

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

/** Acrescenta as novidades ao arquivo e devolve a mensagem para o usuário. */
export function run({ cwd, file, since, now = new Date(), publish = false, version }) {
  const git = (...args) => execFileSync('git', args, { cwd, encoding: 'utf8', stdio: 'pipe' }).trim();
  const original = readFileSync(file, 'utf8');
  const releases = JSON.parse(original);
  if (releases.some((r) => r.draft)) {
    throw new Error('Já existe um rascunho em changelog.json. Revise-o e remova "draft" antes de gerar outro.');
  }

  const path = relative(cwd, file);
  if (publish && git('status', '--porcelain', '--', path)) {
    throw new Error('Há alteração não comitada em changelog.json. Faça o commit ou desfaça antes de publicar.');
  }

  const last = releases.reduce((a, b) => (a && a.id > b.id ? a : b), undefined);
  const base = since ?? last?.lastCommit;
  if (!base) throw new Error('Ainda não há publicação. Informe o commit inicial: node scripts/novidades.mjs [--publicar] <commit>');
  if (!isAncestor(git, base)) {
    throw new Error(`O commit ${base} não está no histórico atual. Informe o commit inicial: node scripts/novidades.mjs [--publicar] <commit>`);
  }

  const log = git('log', '--no-merges', '--reverse', '--format=%s', `${base}..HEAD`);
  const seen = new Set();
  const items = log
    .split('\n')
    .filter(Boolean)
    .map(toItem)
    .filter((item) => item && !seen.has(item.text) && seen.add(item.text));
  if (items.length === 0) return `Nenhuma mudança a publicar desde ${base}.`;

  const release = {
    id: (last?.id ?? 0) + 1,
    version,
    date: localDate(now),
    lastCommit: git('rev-parse', 'HEAD'),
    ...(publish ? {} : { draft: true }),
    items,
  };
  writeFileSync(file, `${JSON.stringify([...releases, release], null, 2)}\n`);
  if (publish) {
    const date = release.date.split('-').reverse().join('/');
    try {
      git('commit', '-m', `docs: publica novidades de ${date}`, '--', path);
    } catch (e) {
      writeFileSync(file, original);
      throw new Error(`Não foi possível comitar as novidades: ${e.stderr || e.message}`);
    }
    return `Novidades de ${date} publicadas com ${items.length} item(ns). Lembre de enviar o commit (git push).`;
  }
  return `Rascunho ${release.id} criado com ${items.length} item(ns). Revise os textos e remova "draft" para publicar.`;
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
  const args = process.argv.slice(2);
  const publish = args.includes('--publicar');
  const since = args.find((a) => a !== '--publicar');
  try {
    const file = resolve(root, 'backend/src/main/resources/changelog.json');
    // As novidades mudam o painel; por isso versao.mjs, que roda em seguida, sempre soma 1
    console.log(run({ cwd: root, file, since, publish, version: nextVersion({ cwd: root }) }));
  } catch (e) {
    console.error(e.message);
    process.exitCode = 1;
  }
}
