# Tutorial no primeiro acesso: plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Mostrar, após o primeiro login, uma janela de 5 passos sobre a consulta de logs, que pode ser revista pelo menu.

**Architecture:** O backend guarda `tutorial_seen` por usuário e o informa no login e em `/api/auth/me`. No frontend, um `TutorialService`, no padrão de `ChangelogService`, abre o modal e grava ao fechar. O `ShellComponent` decide, após o login, entre tutorial e novidades.

**Tech Stack:** Spring Boot 4, Java 25, Flyway, Angular 21 com Material, vitest. Nenhuma dependência nova.

**Spec:** `docs/superpowers/specs/2026-12-28-tutorial-primeiro-acesso-design.md`

## Global Constraints

- Títulos e textos dos 5 passos: copiar da tabela "Passos" da spec, sem alterar.
- Nota dos passos 2 a 4: "Alguns botões só aparecem se o seu acesso permitir."
- Ilustrações em HTML e CSS, com as variáveis `--lt-*`, sem imagens, dentro de elemento com `aria-hidden="true"` e sem controles focáveis.
- Commits: só o título, em português, Conventional Commits, sem corpo e sem coautor.
- Comentários Java sem acento; TypeScript com acento, como no código atual.
- Backend: rodar em `backend/`, com `export JAVA_HOME=/c/Java/jdk-25.0.5.0.3 PATH=/c/Java/jdk-25.0.5.0.3/bin:$PATH` na mesma chamada.

## Review Focus

- Administrador edita o usuário depois do tutorial: a marca de visto não pode ser perdida (Task 1).
- Tutorial aberto pelo menu com a busca de novidades ainda em andamento: as janelas não podem se sobrepor (Task 3).
- Tutorial reaberto depois de parar no meio: começa no passo 1 (Task 2).
- Sessão encerrada com o tutorial aberto: a janela some e nada é gravado (Tasks 2 e 3).
- Tela de 375 px: textos e botões visíveis, sem rolagem horizontal (Task 3, conferência no navegador).

---

### Task 1: Marca de visto no backend

**Files:**
- Create: `backend/src/main/resources/db/migration/V15__tutorial_visto.sql`
- Create: `backend/src/main/java/br/isgh/logtomcat/user/TutorialController.java`
- Modify: `AppUser.java` e `UserRepository.java` (pacote `user`), `security/AuthController.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/user/TutorialControllerTest.java`

**Interfaces:**
- Produces: `PUT /api/tutorial/seen`, sem corpo, responde 204; campo booleano `tutorialSeen` em `POST /api/auth/login` e `GET /api/auth/me`.

- [ ] **Step 1: Escrever os testes**

Mesma preparação de `ChangelogControllerTest` (admin, ana e sessões), sem a propriedade do changelog.

```java
private ResultActions seen(MockHttpSession s) throws Exception {
    return mvc.perform(csrf(put("/api/tutorial/seen")).session(s));
}
private void expectSeen(MockHttpSession s, boolean value) throws Exception {
    mvc.perform(get("/api/auth/me").session(s)).andExpect(jsonPath("$.tutorialSeen").value(value));
}

@Test void usuarioComecaSemTerVisto() throws Exception { expectSeen(ana, false); }

@Test void marcaSoOProprioUsuarioEPodeRepetir() throws Exception {
    seen(ana).andExpect(status().isNoContent());
    seen(ana).andExpect(status().isNoContent());
    expectSeen(ana, true);
    expectSeen(admin, false);
}

@Test void loginInformaQueJaViu() throws Exception {
    seen(ana);
    mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
            .content("{\"username\":\"ana\",\"password\":\"senha123\"}"))
            .andExpect(jsonPath("$.tutorialSeen").value(true));
}

@Test void edicaoPeloAdministradorPreservaAMarca() throws Exception {
    seen(ana);
    long id = users.findByUsername("ana").orElseThrow().getId();
    mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
            .content("{\"fullName\":\"Ana Maria\"}")).andExpect(status().is2xxSuccessful());
    assertThat(users.findByUsername("ana").orElseThrow().isTutorialSeen()).isTrue();
}

@Test void exigeLoginECsrf() throws Exception {
    mvc.perform(csrf(put("/api/tutorial/seen"))).andExpect(status().isUnauthorized());
    mvc.perform(put("/api/tutorial/seen").session(ana)).andExpect(status().isForbidden());
}
```

- [ ] **Step 2: Rodar e ver falhar**

Run: `./mvnw test -Dfrontend.skip=true -Dtest=TutorialControllerTest`. Expected: erro de compilação em `isTutorialSeen`.

- [ ] **Step 3: Implementar**

- Migração: `alter table app_user add column tutorial_seen boolean not null default false;` (vale também para os usuários existentes).
- `AppUser`: campo `tutorialSeen`, coluna não nula, e `boolean isTutorialSeen()`.
- `UserRepository`: `int markTutorialSeen(@Param("username") String username)`, um `update` só dessa coluna, com as mesmas anotações de `dismissChangelog`.
- `TutorialController`: `@PutMapping("/api/tutorial/seen") ResponseEntity<Void> seen(Authentication auth)`.
- `AuthController.UserInfo`: novo último componente `boolean tutorialSeen`; `false` se o usuário não for encontrado.

- [ ] **Step 4: Rodar todos os testes do backend**

Run: `./mvnw test -Dfrontend.skip=true`. Expected: BUILD SUCCESS.

- [ ] **Step 5: Commit**

`git add backend && git commit -m "feat(tutorial): registra quem já viu o tutorial"`

---

### Task 2: Janela do tutorial

**Files:**
- Create: `frontend/src/app/tutorial/tutorial-dialog.component.ts`
- Create: `frontend/src/app/tutorial/tutorial.service.ts`
- Modify: `frontend/src/app/core/models.ts`, `frontend/src/app/core/api.service.ts`
- Modify: specs que montam um `User` (`auth.guard`, `auth.interceptor`, `auth.service`, `change-password`, `login`, `shell`, `viewer`)
- Test: `frontend/src/app/tutorial/tutorial.service.spec.ts`

**Interfaces:**
- Consumes: `PUT /api/tutorial/seen` e `tutorialSeen` (Task 1).
- Produces: `User.tutorialSeen: boolean`; `ApiService.markTutorialSeen(): Observable<void>`; `TutorialService` com `showFirst(): void` (grava ao fechar), `show(): void` (não grava) e `close(): void` (fecha sem gravar).

- [ ] **Step 1: Escrever os testes**

Preparação e auxiliares (`stable`, `modal`, `closed`) como em `changelog.service.spec.ts`; `button(text)` localiza o botão do modal pelo texto. `title()` é o texto do `h2`.

| Caso | Asserções |
|---|---|
| `percorre os 5 passos` | títulos na ordem da spec; contador de "1 de 5" a "5 de 5"; "Voltar" ausente no 1 e, no 2, leva ao 1 |
| `último passo troca os botões` | no 5 há "Concluir"; não há "Próximo" nem "Pular" |
| `nota de permissão só nos passos 2 a 4` | texto exato da nota presente só neles |
| `foco vai para o título ao trocar de passo` | após "Próximo", `document.activeElement` é o `h2` |
| `showFirst grava uma vez ao fechar` | para "Concluir", "Pular", Esc e clique em `.cdk-overlay-backdrop`: um único `PUT /api/tutorial/seen` |
| `close não grava` | `showFirst()`, `close()`: modal fechado, `expectNone('/api/tutorial/seen')` |
| `show não grava` | `show()`, "Pular": `expectNone` |
| `reabrir começa no passo 1` | `show()`, "Próximo", "Pular", `show()`: "1 de 5" |
| `falha ao gravar é silenciosa` | PUT com status 500: modal fechado, sem erro lançado nem `[role=alert]` |

- [ ] **Step 2: Rodar e ver falhar**

Run (em `frontend/`): `npx ng test --watch=false`. Expected: falha de compilação do spec novo.

- [ ] **Step 3: Implementar**

- `User.tutorialSeen` é obrigatório. Nos specs existentes, acrescentar `tutorialSeen: true` aos objetos `User`.
- Componente: passo atual em `signal(0)`; passos em uma constante `{ title, text, note }`; ilustração por `@switch` no índice, com os controles da coluna "Ilustração" da spec. `h2 mat-dialog-title` com `tabindex="-1"`, focado após a renderização de cada troca de passo (`afterNextRender`).
- Área de conteúdo com altura mínima fixa, para os botões não mudarem de lugar entre os passos.
- Abrir com `{ width: '560px', maxWidth: '95vw', autoFocus: 'first-heading' }`.
- Serviço: seguir `ChangelogService`: `close()` limpa `this.ref` antes de fechar, e `afterClosed()` só grava se `this.ref === ref`.

- [ ] **Step 4: Rodar os testes do frontend**

Run: `npx ng test --watch=false`. Expected: todos passam.

- [ ] **Step 5: Commit**

`git add frontend && git commit -m "feat(tutorial): adiciona janela com os passos"`

---

### Task 3: Abertura após o login e pelo menu

**Files:**
- Modify: `frontend/src/app/shell.component.ts`
- Test: `frontend/src/app/shell.component.spec.ts`

**Interfaces:**
- Consumes: `TutorialService.showFirst()`, `show()`, `close()` e `User.tutorialSeen` (Task 2); `ChangelogService.close()`.

- [ ] **Step 1: Escrever os testes**

- `primeiro login abre o tutorial e não busca novidades`: login com `tutorialSeen: false`; `showFirst` chamado uma vez; `expectNone('/api/changelog')`.
- `quem já viu recebe as novidades`: login com `tutorialSeen: true`; `showFirst` não chamado; GET em `/api/changelog`. Ajustar o teste atual "busca as novidades só depois de um login" para este caso.
- `recarregar não abre o tutorial`: `user` com `tutorialSeen: false` sem login; `showFirst` não chamado.
- Menu: itens `['Tutorial', 'Novidades', 'Trocar senha', 'Sair']`. No teste atual de "Novidades", clicar em `items[1]`.
- `"Tutorial" cancela as novidades e abre sem gravar`: clicar em `items[0]` chama `ChangelogService.close` antes de `TutorialService.show`.
- `ao sair do painel fecha o tutorial`: destruir o fixture chama `TutorialService.close`.

- [ ] **Step 2: Rodar e ver falhar**

Run: `npx ng test --watch=false`. Expected: falham os casos novos do `ShellComponent`.

- [ ] **Step 3: Implementar**

No construtor, com `consumeLogin()` verdadeiro: `showFirst()` se `tutorialSeen` for falso; senão, `changelog.showPending()`. "Tutorial" é um `button mat-menu-item` antes de "Novidades", com ícone SVG no mesmo traço dos demais. A troca obrigatória de senha ocorre fora do shell, então a marca do login ainda vale depois dela.

- [ ] **Step 4: Rodar testes e build**

Run: `npx ng test --watch=false && npx ng build`. Expected: todos passam e o build termina sem erro.

- [ ] **Step 5: Conferir no navegador**

Subir o backend com H2 temporário fora de `./data` e o frontend com `npm start`. Conferir:
- o tutorial abre no primeiro login, sem Novidades; após "Pular" e novo login, abrem só as Novidades;
- F5 com o tutorial aberto não o reabre, mas o próximo login sim;
- usuário com troca de senha obrigatória vê o tutorial depois da troca;
- o menu reabre no passo 1, também em uma tela de administração;
- os 5 passos em 1280 px e em 375 px, sem corte nem rolagem horizontal.

Encerrar só os processos iniciados aqui.

- [ ] **Step 6: Commit**

`git add frontend && git commit -m "feat(tutorial): abre no primeiro acesso e pelo menu"`
