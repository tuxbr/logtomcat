import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { chmodSync, mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';
import { nextVersion, run } from './versao.mjs';

const FILE = 'frontend/src/app/core/version.ts';
const content = (version) => `/** Versão */\nexport const APP_VERSION = '${version}';\n`;

/** Repositório git temporário com o arquivo de versão comitado. */
function repo(t, version = '1.0.4') {
  const cwd = mkdtempSync(join(tmpdir(), 'versao-'));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args) => execFileSync('git', args, { cwd, encoding: 'utf8', stdio: 'pipe' }).trim();
  const write = (path, text) => {
    mkdirSync(dirname(join(cwd, path)), { recursive: true });
    writeFileSync(join(cwd, path), text);
  };
  const commit = (path, text = 'x') => {
    write(path, text);
    git('add', path);
    git('commit', '-q', '-m', `feat: muda ${path}`);
  };
  git('init', '-q', '-b', 'main');
  git('config', 'user.name', 'Teste');
  git('config', 'user.email', 'teste@example.com');
  git('config', 'commit.gpgsign', 'false');
  git('config', 'core.autocrlf', 'false');
  commit(FILE, content(version));
  const raw = () => readFileSync(join(cwd, FILE), 'utf8');
  return { cwd, git, write, commit, raw, publish: () => run({ cwd }) };
}

test('código novo soma 1 e comita só o arquivo da versão', (t) => {
  const r = repo(t, '1.0.9');
  r.commit('backend/a.txt');
  r.write('outro.txt', 'em andamento');
  r.git('add', 'outro.txt');
  assert.match(r.publish(), /1\.0\.10/);
  assert.equal(r.raw(), content('1.0.10'));
  assert.equal(r.git('log', '-1', '--format=%s'), 'chore: versão 1.0.10');
  assert.equal(r.git('show', '--name-only', '--format=', 'HEAD'), FILE);
  assert.equal(r.git('status', '--porcelain'), 'A  outro.txt');
});

test('tudo que entra na imagem conta como código', (t) => {
  const r = repo(t);
  ['backend/a', 'frontend/a', 'docker/a', 'Dockerfile'].forEach((path, i) => {
    r.commit(path);
    r.publish();
    assert.equal(r.raw(), content(`1.0.${5 + i}`));
  });
});

test('publicar o mesmo código de novo mantém a versão', (t) => {
  const r = repo(t);
  r.commit('backend/a.txt');
  r.publish();
  const head = r.git('rev-parse', 'HEAD');
  assert.match(r.publish(), /1\.0\.5 mantida/);
  assert.equal(r.git('rev-parse', 'HEAD'), head);
});

test('nextVersion antecipa a versão que a publicação vai gravar', (t) => {
  const r = repo(t, '1.0.9');
  const next = nextVersion({ cwd: r.cwd });
  assert.equal(next, '1.0.10');
  r.commit('backend/src/main/resources/changelog.json');
  r.publish();
  assert.equal(r.raw(), content(next));
});

test('documentação e agentes não contam', (t) => {
  const r = repo(t);
  for (const path of ['README.md', 'docs/a.md', 'agent/a', 'docker-agent/a', 'frontend/README.md']) r.commit(path);
  r.publish();
  assert.equal(r.raw(), content('1.0.4'));
});

test('a primeira publicação sai como 1.0.1 mesmo sem código novo', (t) => {
  const r = repo(t, '1.0.0');
  r.publish();
  assert.equal(r.raw(), content('1.0.1'));
});

test('ramo antigo mesclado depois da versão conta como código novo', (t) => {
  const r = repo(t);
  r.git('switch', '-q', '-c', 'antigo');
  r.commit('backend/antigo.txt');
  r.git('switch', '-q', 'main');
  r.commit('backend/a.txt');
  r.publish();
  r.git('merge', '-q', '--no-ff', '-m', 'Merge do antigo', 'antigo');
  r.publish();
  assert.equal(r.raw(), content('1.0.6'));
});

test('alteração não comitada avisa e não soma', (t) => {
  const r = repo(t);
  r.write('backend/a.txt', 'x');
  assert.match(r.publish(), /não comitadas/);
  assert.equal(r.raw(), content('1.0.4'));
});

test('recusa arquivo de versão com alteração não comitada', (t) => {
  const r = repo(t);
  r.write(FILE, content('1.0.7'));
  assert.throws(r.publish, /version\.ts/);
  assert.equal(r.raw(), content('1.0.7'));
});

test('formato inesperado é erro', (t) => {
  const r = repo(t, 'abc');
  r.commit('backend/a.txt');
  assert.throws(r.publish, /1\.0\.N/);
  assert.equal(r.raw(), content('abc'));
});

test('se o commit falhar, devolve o arquivo ao estado anterior', (t) => {
  const r = repo(t);
  r.commit('backend/a.txt');
  const hook = join(r.cwd, '.git', 'hooks', 'pre-commit');
  mkdirSync(dirname(hook), { recursive: true });
  writeFileSync(hook, '#!/bin/sh\nexit 1\n');
  chmodSync(hook, 0o755);
  assert.throws(r.publish, /comitar/);
  assert.equal(r.raw(), content('1.0.4'));
  assert.equal(r.git('status', '--porcelain'), '');
});
