# Versão do app Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task.

**Goal:** Mostrar `Versão 1.0.N` no painel, incrementada a cada publicação com código novo.

**Architecture:** `version.ts` guarda o número; um script Node o incrementa e comita antes do `docker build`.

**Tech Stack:** Node 22 (`node:test`), Angular 21, vitest.

**Spec:** `docs/superpowers/specs/2026-12-25-versao-do-app-design.md`

## Global Constraints

- Branch `feat/versao-do-app`; commits em português, só título, sem atribuição; sem push.
- Nenhuma dependência nova. `Dockerfile` e backend não mudam.

## Review Focus

1. Commit da versão falha: o arquivo volta ao estado anterior. (Task 1)
2. Ramo antigo mesclado após a última versão: conta como código novo. (Task 1)
3. Arquivo com formato inesperado: erro, sem gravar. (Task 1)
4. Alterações preparadas no git não entram no commit da versão. (Task 1)
5. Menu lateral mais alto que a tela: a versão continua visível. (Task 2, conferência visual)

### Task 1: Script e build

**Files:** Create `scripts/versao.mjs`, `scripts/versao.test.mjs`, `frontend/src/app/core/version.ts`; Modify os dois `.bat` do logsmonitor, `README.md`.

**Interfaces:** Produces `APP_VERSION: string` em `version.ts`; `run({ cwd }): string` em `versao.mjs`.

- [ ] Testes em `versao.test.mjs`, um por regra da spec e por item do Review Focus; rodar e ver falhar
- [ ] Implementar `run`; `node --test scripts/*.test.mjs` passa
- [ ] Chamar o script nos `.bat` e documentar no README; commit

### Task 2: Telas

**Files:** Modify `login.component.ts`, `shell.component.ts`, `changelog-dialog.component.ts` e seus specs.

**Interfaces:** Consumes `APP_VERSION`.

- [ ] Teste em cada tela: `.version` contém `Versão ${APP_VERSION}`; ver falhar
- [ ] Implementar; `npx ng test --watch=false` e `npx ng build` passam; commit
