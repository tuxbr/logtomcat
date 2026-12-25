import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { chmodSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { localDate, run, toItem } from './novidades.mjs';

const now = new Date(2026, 11, 25, 22, 30);

/** Repositório git temporário com um changelog.json fora do controle de versão. */
function repo(t) {
  const cwd = mkdtempSync(join(tmpdir(), 'novidades-'));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const file = join(cwd, 'changelog.json');
  const git = (...args) => execFileSync('git', args, { cwd, encoding: 'utf8', stdio: 'pipe' }).trim();
  git('init', '-q', '-b', 'main');
  git('config', 'user.name', 'Teste');
  git('config', 'user.email', 'teste@example.com');
  git('config', 'commit.gpgsign', 'false');
  const commit = (subject) => {
    git('commit', '-q', '--allow-empty', '-m', subject);
    return git('rev-parse', 'HEAD');
  };
  const save = (releases) => writeFileSync(file, JSON.stringify(releases));
  return { cwd, file, git, commit, save, raw: () => readFileSync(file, 'utf8'), load: () => JSON.parse(readFileSync(file, 'utf8')) };
}

const published = (id, lastCommit) => ({ id, date: '2026-12-01', lastCommit, items: [{ type: 'NOVO', text: 'Antiga' }] });

test('toItem sugere o tipo e tira o prefixo', () => {
  assert.deepEqual(toItem('feat(viewer): adiciona busca'), { type: 'NOVO', text: 'Adiciona busca' });
  assert.deepEqual(toItem('fix: corrige foco'), { type: 'CORRECAO', text: 'Corrige foco' });
  assert.deepEqual(toItem('refactor(grupos): adiciona filtro'), { type: 'MELHORIA', text: 'Adiciona filtro' });
  assert.deepEqual(toItem('feat(api)!: muda rota'), { type: 'NOVO', text: 'Muda rota' });
  assert.deepEqual(toItem('ajuste sem prefixo'), { type: 'MELHORIA', text: 'Ajuste sem prefixo' });
});

test('toItem ignora test, chore, build e docs', () => {
  for (const s of ['test(auth): x', 'chore: x', 'build(backend): x', 'docs: x']) assert.equal(toItem(s), null);
});

test('localDate usa a data local', () => {
  assert.equal(localDate(now), '2026-12-25');
});

test('arquivo vazio com commit inicial gera o primeiro rascunho', (t) => {
  const r = repo(t);
  const since = r.commit('chore: inicio');
  r.commit('feat: primeira');
  const head = r.commit('fix: segunda');
  r.save([]);
  run({ cwd: r.cwd, file: r.file, since, now });
  assert.deepEqual(r.load(), [
    {
      id: 1,
      date: '2026-12-25',
      lastCommit: head,
      draft: true,
      items: [
        { type: 'NOVO', text: 'Primeira' },
        { type: 'CORRECAO', text: 'Segunda' },
      ],
    },
  ]);
});

test('continua da última publicação e preserva as anteriores', (t) => {
  const r = repo(t);
  r.commit('feat: antiga');
  const old = published(4, r.commit('feat: publicada'));
  r.commit('feat: nova');
  r.save([old]);
  run({ cwd: r.cwd, file: r.file, now });
  const releases = r.load();
  assert.equal(releases.length, 2);
  assert.deepEqual(releases.find((x) => x.id === 4), old);
  assert.deepEqual(releases.find((x) => x.id === 5).items, [{ type: 'NOVO', text: 'Nova' }]);
});

test('commit de merge não vira item', (t) => {
  const r = repo(t);
  const since = r.commit('chore: inicio');
  r.git('switch', '-q', '-c', 'outra');
  r.commit('feat: do ramo');
  r.git('switch', '-q', 'main');
  r.git('merge', '-q', '--no-ff', '-m', 'Merge da outra', 'outra');
  r.save([]);
  run({ cwd: r.cwd, file: r.file, since, now });
  assert.deepEqual(r.load()[0].items, [{ type: 'NOVO', text: 'Do ramo' }]);
});

test('rascunho pendente impede outro e mantém o arquivo', (t) => {
  const r = repo(t);
  const since = r.commit('feat: antiga');
  r.commit('feat: nova');
  r.save([{ ...published(1, since), draft: true }]);
  const before = r.raw();
  assert.throws(() => run({ cwd: r.cwd, file: r.file, now }), /rascunho/);
  assert.equal(r.raw(), before);
});

test('sem mudança visível mantém o arquivo', (t) => {
  const r = repo(t);
  const last = r.commit('feat: antiga');
  r.commit('docs: texto');
  r.save([published(1, last)]);
  const before = r.raw();
  assert.match(run({ cwd: r.cwd, file: r.file, now }), /Nenhuma mudança/);
  assert.equal(r.raw(), before);
});

test('commit base fora do histórico pede o commit inicial', (t) => {
  const r = repo(t);
  const since = r.commit('chore: inicio');
  const lost = r.commit('feat: antiga');
  r.git('commit', '-q', '--amend', '--allow-empty', '-m', 'feat: refeita');
  r.save([published(1, lost)]);
  const before = r.raw();
  assert.throws(() => run({ cwd: r.cwd, file: r.file, now }), /commit inicial/);
  assert.equal(r.raw(), before);
  run({ cwd: r.cwd, file: r.file, since, now });
  assert.deepEqual(r.load().find((x) => x.id === 2).items, [{ type: 'NOVO', text: 'Refeita' }]);
});

test('arquivo vazio sem commit inicial pede o commit inicial', (t) => {
  const r = repo(t);
  r.commit('feat: primeira');
  r.save([]);
  assert.throws(() => run({ cwd: r.cwd, file: r.file, now }), /commit inicial/);
});

test('títulos repetidos viram um item só', (t) => {
  const r = repo(t);
  const since = r.commit('chore: inicio');
  r.commit('feat: adiciona filtro');
  r.commit('feat: adiciona filtro');
  r.save([]);
  run({ cwd: r.cwd, file: r.file, since, now });
  assert.deepEqual(r.load()[0].items, [{ type: 'NOVO', text: 'Adiciona filtro' }]);
});

/** Repositório com changelog.json comitado e uma mudança nova ainda não publicada. */
function repoToPublish(t) {
  const r = repo(t);
  r.save([published(1, r.commit('feat: antiga'))]);
  r.git('add', 'changelog.json');
  r.git('commit', '-q', '-m', 'docs: novidades');
  const head = r.commit('feat: nova');
  return { ...r, head, publish: () => run({ cwd: r.cwd, file: r.file, now, publish: true }) };
}

test('publicar grava sem rascunho e comita só o arquivo', (t) => {
  const r = repoToPublish(t);
  writeFileSync(join(r.cwd, 'outro.txt'), 'em andamento');
  r.git('add', 'outro.txt');
  r.publish();
  assert.deepEqual(r.load()[1], { id: 2, date: '2026-12-25', lastCommit: r.head, items: [{ type: 'NOVO', text: 'Nova' }] });
  assert.equal(r.git('log', '-1', '--format=%s'), 'docs: publica novidades de 25/12/2026');
  assert.equal(r.git('show', '--name-only', '--format=', 'HEAD'), 'changelog.json');
  assert.equal(r.git('status', '--porcelain'), 'A  outro.txt');
});

test('grava a versão em que as novidades saem', (t) => {
  const r = repoToPublish(t);
  run({ cwd: r.cwd, file: r.file, now, publish: true, version: '1.0.5' });
  assert.equal(r.load()[1].version, '1.0.5');
});

test('publicar de novo sem mudança não cria commit', (t) => {
  const r = repoToPublish(t);
  r.publish();
  const head = r.git('rev-parse', 'HEAD');
  assert.match(r.publish(), /Nenhuma mudança/);
  assert.equal(r.git('rev-parse', 'HEAD'), head);
});

test('publicar recusa arquivo com alteração não comitada', (t) => {
  const r = repoToPublish(t);
  r.save([{ ...r.load()[0], date: '2026-12-02' }]);
  const before = r.raw();
  assert.throws(r.publish, /não comitada/);
  assert.equal(r.raw(), before);
});

test('se o commit falhar, publicar devolve o arquivo ao estado anterior', (t) => {
  const r = repoToPublish(t);
  const hook = join(r.cwd, '.git', 'hooks', 'pre-commit');
  writeFileSync(hook, '#!/bin/sh\nexit 1\n');
  chmodSync(hook, 0o755);
  const before = r.raw();
  assert.throws(r.publish, /comitar/);
  assert.equal(r.raw(), before);
  assert.equal(r.git('status', '--porcelain'), '');
});
