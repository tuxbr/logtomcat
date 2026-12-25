// Incrementa a versão exibida no painel quando há código novo. Uso (no build): node scripts/versao.mjs
import { execFileSync } from 'node:child_process';
import { readFileSync, writeFileSync } from 'node:fs';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';

const FILE = 'frontend/src/app/core/version.ts';
/** O que entra na imagem do painel (veja o .dockerignore). */
const SOURCES = ['backend', 'frontend', 'docker', 'Dockerfile', ':(exclude)frontend/README.md'];

function read(file) {
  const text = readFileSync(file, 'utf8');
  const match = /APP_VERSION = '1\.0\.(\d+)'/.exec(text);
  if (!match) throw new Error(`Versão não encontrada em ${FILE}. O formato esperado é 1.0.N.`);
  return { text, declaration: match[0], current: Number(match[1]) };
}

/** Versão que a próxima publicação com código novo vai receber. */
export function nextVersion({ cwd }) {
  return `1.0.${read(join(cwd, FILE)).current + 1}`;
}

/** Soma 1 e comita se o código mudou desde a última versão. Devolve a mensagem para o usuário. */
export function run({ cwd }) {
  const git = (...args) => execFileSync('git', args, { cwd, encoding: 'utf8', stdio: 'pipe' }).trim();
  const file = join(cwd, FILE);
  const { text: original, declaration, current } = read(file);
  if (git('status', '--porcelain', '--', FILE)) {
    throw new Error(`Há alteração não comitada em ${FILE}. Faça o commit ou desfaça antes de publicar.`);
  }

  const dirty = git('status', '--porcelain', '--', ...SOURCES)
    ? '\nAviso: há alterações não comitadas, que entram na imagem mas não mudam a versão.'
    : '';
  // O último commit do arquivo é o da última versão; 1.0.0 ainda não foi publicada
  const base = git('log', '-1', '--format=%H', '--', FILE);
  if (current > 0 && !git('diff', '--name-only', base, 'HEAD', '--', ...SOURCES)) {
    return `Versão 1.0.${current} mantida: nenhum código novo desde a última publicação.${dirty}`;
  }

  const version = nextVersion({ cwd });
  writeFileSync(file, original.replace(declaration, `APP_VERSION = '${version}'`));
  try {
    git('commit', '-m', `chore: versão ${version}`, '--', FILE);
  } catch (e) {
    writeFileSync(file, original);
    throw new Error(`Não foi possível comitar a versão: ${e.stderr || e.message}`);
  }
  return `Versão ${version}. Lembre de enviar o commit (git push).${dirty}`;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    console.log(run({ cwd: resolve(dirname(fileURLToPath(import.meta.url)), '..') }));
  } catch (e) {
    console.error(e.message);
    process.exitCode = 1;
  }
}
