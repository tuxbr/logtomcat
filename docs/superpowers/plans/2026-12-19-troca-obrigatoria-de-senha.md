# Troca obrigatória de senha — Plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** O administrador pode marcar, ao criar usuário ou redefinir senha, que o usuário troque a senha no próximo login (até trocar, ele só alcança a tela de troca); e qualquer usuário pode trocar a própria senha quando quiser.

**Architecture:** Coluna `must_change_password` em `app_user`. O `SessionUserFilter`, que já relê o usuário a cada requisição, responde 403 `PASSWORD_CHANGE_REQUIRED` para toda `/api/**` fora de uma lista curta. Novo `POST /api/auth/password` para o próprio usuário. No front, guard + interceptor levam para a rota `/trocar-senha`.

**Tech Stack:** Spring Boot 4 / Spring Security / Flyway / JPA (H2 nos testes, PostgreSQL em produção); Angular 21 com signals, zoneless, Angular Material, `@angular/build:unit-test`.

**Spec:** `docs/superpowers/specs/2026-12-19-troca-obrigatoria-de-senha-design.md`

## Global Constraints

- Senha nova: 8 a 72 caracteres (mesmo limite de `CreateRequest`/`PasswordRequest`).
- O checkbox de obrigar a troca vem **desmarcado** por padrão, na criação e na redefinição.
- Rótulo do checkbox: "Obrigar troca de senha no próximo login". Marca na lista: "Troca pendente".
- Código de bloqueio: 403 `{"error":"PASSWORD_CHANGE_REQUIRED"}`. Erros da troca: 400 `INVALID_CURRENT_PASSWORD`, 400 `SAME_PASSWORD`.
- Liberados durante o bloqueio: `GET /api/auth/me`, `POST /api/auth/logout`, `POST /api/auth/password` (e `/api/health`, que já é público).
- Nenhuma senha aparece em resposta ou log (padrão do `ValidationAdvice`).
- Link "Trocar senha" no cabeçalho do shell, para todos. Sem auditoria da troca.
- Front: signals e zoneless; nada de Signal Forms (projeto fica no Angular 21 LTS).
- Commits: título curto em português, Conventional Commits, terminando com `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. **Usuário marcado com a sessão aberta** (admin redefine a senha com a marca enquanto ele navega): a próxima chamada à API deve dar 403, sem derrubar a sessão. → teste `marcadoComSessaoAbertaPassaASerBarrado` (Task 2).
2. **Páginas e arquivos fora de `/api`** (o `index.html`, os `.js`, a própria rota `/trocar-senha` no refresh): não podem ser barrados, senão a tela de troca nem carrega. → teste `bloqueioNaoAtingeForaDaApi` (Task 2).
3. **Usuário marcado e inativo:** continua 401 (inativo vence a marca). → teste `inativoMarcadoContinua401` (Task 2).
4. **Nova senha rejeitada por tamanho:** não vaza no log nem na resposta. → teste `novaSenhaCurtaNaoVaza` (Task 2).
5. **403 por outro motivo** (leitor chamando rota de admin): o interceptor não pode mandar para `/trocar-senha`. → teste "403 comum não redireciona" (Task 3).

---

### Task 1: Backend — marca no usuário e opção na administração

**Files:**
- Create: `backend/src/main/resources/db/migration/V6__troca_de_senha.sql`
- Modify: `backend/src/main/java/br/isgh/logtomcat/user/AppUser.java`
- Modify: `backend/src/main/java/br/isgh/logtomcat/user/UserController.java`
- Modify: `backend/src/main/java/br/isgh/logtomcat/user/UserService.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/user/UserControllerTest.java`

**Interfaces:**
- Produces: `AppUser.isMustChangePassword(): boolean`, `AppUser.setMustChangePassword(boolean)`; `UserView` ganha `boolean mustChangePassword` como último componente; `CreateRequest` e `PasswordRequest` ganham `Boolean mustChangePassword` (último componente, opcional, `null` = falso).

- [ ] **Step 1: Escrever os testes que falham** em `UserControllerTest`

```java
@Test
void criaUsuarioComTrocaObrigatoria() throws Exception {
    mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
            .content("{\"username\":\"novo\",\"password\":\"senha1234\",\"profileIds\":[],\"mustChangePassword\":true}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.mustChangePassword").value(true));
    assertThat(users.findByUsername("novo").get().isMustChangePassword()).isTrue();
}

@Test
void criacaoSemCampoNaoObrigaTroca() throws Exception {
    create("novo", "senha1234", "");
    assertThat(users.findByUsername("novo").get().isMustChangePassword()).isFalse();
}

@Test
void resetComMarcaObrigaTroca() throws Exception {
    Long id = users.findByUsername("leitor").get().getId();
    mvc.perform(csrf(post("/api/users/" + id + "/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
            .content("{\"password\":\"novasenha1\",\"mustChangePassword\":true}")).andExpect(status().isNoContent());
    assertThat(users.findById(id).get().isMustChangePassword()).isTrue();
}

@Test
void resetSemMarcaLimpaMarcaAnterior() throws Exception {
    AppUser l = users.findByUsername("leitor").get();
    l.setMustChangePassword(true);
    users.save(l);
    mvc.perform(csrf(post("/api/users/" + l.getId() + "/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
            .content("{\"password\":\"novasenha1\"}")).andExpect(status().isNoContent());
    assertThat(users.findById(l.getId()).get().isMustChangePassword()).isFalse();
}

@Test
void listaMostraMustChangePassword() throws Exception {
    mvc.perform(get("/api/users").session(admin))
            .andExpect(jsonPath("$[?(@.username=='leitor')].mustChangePassword").value(false));
}
```

- [ ] **Step 2: Rodar e ver falhar**

Run (em `backend/`): `./mvnw -q test -Dtest=UserControllerTest`
Expected: FAIL de compilação (`isMustChangePassword` não existe).

- [ ] **Step 3: Implementar**
  - `V6__troca_de_senha.sql`: `alter table app_user add column must_change_password boolean not null default false;`
  - `AppUser`: campo `@Column(name = "must_change_password", nullable = false) private boolean mustChangePassword;` + getter/setter.
  - `UserService.create`: `created.setMustChangePassword(Boolean.TRUE.equals(req.mustChangePassword()))`.
  - `UserController.resetPassword`: `u.setMustChangePassword(Boolean.TRUE.equals(body.mustChangePassword()))` antes do `save`.
  - `UserService.view`: passa `u.isMustChangePassword()`.
  - Ajustar quaisquer `new UserView(...)`/`new CreateRequest(...)` existentes em testes para o novo componente.

- [ ] **Step 4: Rodar e ver passar**

Run: `./mvnw -q test -Dtest=UserControllerTest,FlywayMigrationTest`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add backend/src
git commit -m "feat: marca de troca obrigatória na criação e no reset de senha"
```

---

### Task 2: Backend — bloqueio da API e troca pelo próprio usuário

**Files:**
- Modify: `backend/src/main/java/br/isgh/logtomcat/security/SessionUserFilter.java`
- Modify: `backend/src/main/java/br/isgh/logtomcat/security/AuthController.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/security/PasswordChangeTest.java` (novo, `@SpringBootTest @AutoConfigureMockMvc @ExtendWith(OutputCaptureExtension.class)`, seed como em `UserControllerTest`: `users.deleteAll()`, `Users.admin(... "admin", "senha123")`, um leitor `"ana"/"senha123"` com `setMustChangePassword(true)`; usa `support.Http.csrf/login`)

**Interfaces:**
- Consumes: `AppUser.isMustChangePassword()/setMustChangePassword` (Task 1).
- Produces: `UserInfo(String username, String role, List<String> profiles, boolean mustChangePassword)`; `POST /api/auth/password` com corpo `ChangePasswordRequest(@NotNull String currentPassword, @NotNull @Size(min = 8, max = 72) String newPassword)` → 204 / 400 `{"error": código}`.

- [ ] **Step 1: Escrever os testes que falham** em `PasswordChangeTest`

```java
@Test void loginDeMarcadoInformaFlag()            // login("ana") → 200, $.mustChangePassword == true; admin → false
@Test void marcadoSoAlcancaMeLogoutETroca()       // sessão da ana: GET /api/auth/me 200; GET /api/servers 403 com $.error == "PASSWORD_CHANGE_REQUIRED"
@Test void trocaOkLimpaMarcaELibera()             // POST /api/auth/password {"currentPassword":"senha123","newPassword":"outrasenha1"} → 204;
                                                  // encoder.matches("outrasenha1", hash) == true; isMustChangePassword() == false;
                                                  // mesma sessão: GET /api/servers 200; GET /api/auth/me → $.mustChangePassword == false
@Test void senhaAtualErrada400()                  // currentPassword "errada99" → 400 INVALID_CURRENT_PASSWORD; hash inalterado; marca continua
@Test void senhaIgualAAtual400()                  // newPassword "senha123" → 400 SAME_PASSWORD
@Test void naoLogadoNaoTroca()                    // sem sessão → 401
@Test void marcadoComSessaoAbertaPassaASerBarrado() // login("admin", não marcado) → /api/servers 200; marca no banco; mesma sessão → 403 PASSWORD_CHANGE_REQUIRED; GET /api/auth/me 200 (sessão viva)
@Test void bloqueioNaoAtingeForaDaApi()           // sessão da ana: GET /trocar-senha e GET / → status != 403
@Test void inativoMarcadoContinua401()            // ana.setActive(false) com sessão aberta → GET /api/auth/me 401
@Test void novaSenhaCurtaNaoVaza(CapturedOutput out) // newPassword "curta12" → 400 VALIDATION, fields ["newPassword"]; resposta e out.getAll() não contêm "curta12"
```

Cada teste com as asserções descritas no comentário, no estilo de `UserControllerTest`.

- [ ] **Step 2: Rodar e ver falhar**

Run: `./mvnw -q test -Dtest=PasswordChangeTest`
Expected: FAIL (endpoint inexistente, 404/sem bloqueio).

- [ ] **Step 3: Implementar**
  - `SessionUserFilter.doFilterInternal`: depois do bloco `!ok` existente, se `u.isMustChangePassword()` e a URI começa com `/api/` e não está em `{"/api/auth/me", "/api/auth/logout", "/api/auth/password", "/api/health"}` → `status 403`, `Content-Type: application/json`, corpo `{"error":"PASSWORD_CHANGE_REQUIRED"}`, `return` sem invalidar sessão. Atualizar o Javadoc da classe.
  - `AuthController`: `UserInfo` ganha `mustChangePassword` (lido do mesmo `findWithProfilesByUsername` de `toInfo`). Novo `@PostMapping("/password")` com `@Valid ChangePasswordRequest` e `Authentication auth`: `auth == null` → 401 `UNAUTHENTICATED`; `!encoder.matches(current, hash)` → 400 `INVALID_CURRENT_PASSWORD`; `encoder.matches(new, hash)` → 400 `SAME_PASSWORD`; senão grava `encoder.encode(new)`, `setMustChangePassword(false)`, `save`, 204. Injetar `PasswordEncoder` no construtor.

- [ ] **Step 4: Rodar e ver passar**

Run: `./mvnw -q test`
Expected: PASS (suíte toda: o filtro afeta todas as rotas).

- [ ] **Step 5: Commit**

```bash
git add backend/src
git commit -m "feat: bloqueio da API até a troca obrigatória de senha"
```

---

### Task 3: Front — estado do usuário, guards e interceptor

**Files:**
- Modify: `frontend/src/app/core/models.ts`
- Modify: `frontend/src/app/core/auth.service.ts`
- Modify: `frontend/src/app/core/auth.guard.ts`
- Modify: `frontend/src/app/core/auth.interceptor.ts`
- Test: `frontend/src/app/core/auth.guard.spec.ts`, `auth.interceptor.spec.ts`, `auth.service.spec.ts`

**Interfaces:**
- Consumes: `UserInfo.mustChangePassword`, `POST /api/auth/password` (Task 2).
- Produces:
  - `User.mustChangePassword: boolean`
  - `AuthService.changePassword(currentPassword: string, newPassword: string): Observable<void>`: posta `{ currentPassword, newPassword }` em `/api/auth/password`; no sucesso, `user.update(u => u && { ...u, mustChangePassword: false })` *(decisão do plano: atualiza localmente em vez de chamar `me` de novo; o efeito é o mesmo)*.
  - `authGuard`: sem usuário → `/login`; com `mustChangePassword` → `/trocar-senha`; senão `true`.
  - `passwordChangeGuard: CanActivateFn`: sem usuário → `/login`; qualquer usuário logado → `true`.

- [ ] **Step 1: Escrever os testes que falham**
  - guard: "authGuard manda marcado para /trocar-senha"; "passwordChangeGuard: sem usuário → /login, logado (marcado ou não) → true". Ajustar os `auth.user.set({...})` existentes para incluir `mustChangePassword: false`.
  - interceptor: "403 PASSWORD_CHANGE_REQUIRED marca o usuário e navega para /trocar-senha" (`auth.user().mustChangePassword === true`, `router.navigateByUrl` chamado com `/trocar-senha`); "403 comum não redireciona" (403 `{error:'FORBIDDEN'}` → `navigateByUrl` não chamado). O erro continua sendo repassado nos dois casos.
  - service: "changePassword posta e limpa a marca" (`expectOne('/api/auth/password')`, corpo exato, após `flush(null, {status:204, statusText:'No Content'})` → `user().mustChangePassword === false`).

- [ ] **Step 2: Rodar e ver falhar**

Run (em `frontend/`): `npx ng test --watch=false`
Expected: FAIL nos testes novos.

- [ ] **Step 3: Implementar** conforme Interfaces. No interceptor, novo ramo: `status === 403 && err.error?.error === 'PASSWORD_CHANGE_REQUIRED'` → `auth.user.update(u => u && { ...u, mustChangePassword: true })` e `navigateByUrl('/trocar-senha')`.

- [ ] **Step 4: Rodar e ver passar**

Run: `npx ng test --watch=false`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add frontend/src/app/core
git commit -m "feat: guard e interceptor da troca obrigatória de senha"
```

---

### Task 4: Front — tela "Trocar senha" (obrigatória e voluntária)

**Files:**
- Create: `frontend/src/app/login/change-password.component.ts`
- Create: `frontend/src/app/login/change-password.component.spec.ts`
- Modify: `frontend/src/app/app.routes.ts`
- Modify: `frontend/src/app/shell.component.ts` (+ seu spec, se existir)

**Interfaces:**
- Consumes: `AuthService.changePassword`, `AuthService.logout`, `passwordChangeGuard` (Task 3).
- Produces: `ChangePasswordComponent` (selector `app-change-password`), rota `{ path: 'trocar-senha', canActivate: [passwordChangeGuard], loadComponent: ... }` antes da rota `''`.

- [ ] **Step 1: Escrever os testes que falham** em `change-password.component.spec.ts`
  - "botão desabilitado até senha atual, nova (≥ 8) e confirmação iguais"
  - "confirmação diferente mostra 'As senhas não conferem.'"
  - "sucesso navega para /"
  - "INVALID_CURRENT_PASSWORD mostra 'Senha atual incorreta.'"
  - "SAME_PASSWORD mostra 'A nova senha precisa ser diferente da atual.'"
  - "outro erro mostra 'Não foi possível trocar a senha. Tente novamente.'"
  - "marcado: mostra 'Defina uma nova senha para continuar.' e 'Sair'; Sair chama /api/auth/logout e navega para /login"
  - "não marcado: mostra 'Escolha uma nova senha.' e 'Cancelar'; Cancelar navega para o `?voltar=` (ex.: `/admin/grupos`)"
  - "Cancelar sem `voltar`, ou com valor que não começa com `/` (ex.: `https://x`), navega para /"
  - shell: "cabeçalho tem link 'Trocar senha' para /trocar-senha com `voltar` = URL atual"

- [ ] **Step 2: Rodar e ver falhar**

Run: `npx ng test --watch=false`
Expected: FAIL (componente não existe).

- [ ] **Step 3: Implementar** no mesmo molde de `login.component.ts` (cartão, fundo, estilos, signals `currentPassword`, `newPassword`, `confirm`, `busy`, `error`; `canSubmit` computed). Título "Trocar senha", texto "Defina uma nova senha para continuar." Campos com `autocomplete="current-password"` / `"new-password"`. Botão principal "Salvar nova senha" (`Salvando…` quando ocupado). Modo vem de `auth.user()?.mustChangePassword`: marcado → texto "Defina uma nova senha para continuar." e botão de texto "Sair"; não marcado → "Escolha uma nova senha." e "Cancelar" (lê `voltar` de `ActivatedRoute.snapshot.queryParamMap`; usa só se começar com `/` e não com `//`). No shell, ao lado de "Sair": `<a routerLink="/trocar-senha" [queryParams]="{ voltar: router.url }">Trocar senha</a>`, no mesmo estilo do botão "Sair".

- [ ] **Step 4: Rodar e ver passar**

Run: `npx ng test --watch=false && npx ng build`
Expected: PASS e build sem erros.

- [ ] **Step 5: Commit**

```bash
git add frontend/src/app/login frontend/src/app/app.routes.ts frontend/src/app/shell.component*
git commit -m "feat: tela de troca de senha e link no cabeçalho"
```

---

### Task 5: Front — opção na tela de Usuários

**Files:**
- Create: `frontend/src/app/admin/reset-password-dialog.component.ts`
- Modify: `frontend/src/app/admin/users.component.ts`
- Modify: `frontend/src/app/core/api.service.ts`
- Modify: `frontend/src/app/core/models.ts`
- Test: `frontend/src/app/admin/users.component.spec.ts`

**Interfaces:**
- Produces:
  - `AppUserRow.mustChangePassword: boolean`; `NewUser.mustChangePassword: boolean`.
  - `ApiService.resetPassword(id: number, password: string, mustChangePassword: boolean): Observable<void>` → corpo `{ password, mustChangePassword }`.
  - `ResetPasswordDialogComponent` (MatDialog): `data: { username: string }`; fecha com `{ password: string; mustChangePassword: boolean }` ou `undefined` ao cancelar. Campo de senha (mín. 8, botão "Redefinir" desabilitado abaixo disso) e o checkbox desmarcado.

- [ ] **Step 1: Escrever os testes que falham** em `users.component.spec.ts` (trocar o provider de `PROMPT` por `{ provide: MatDialog, useValue: { open: () => ({ afterClosed: () => of(dialogResult) }) } }`; incluir `mustChangePassword: false` em `LIST`)
  - "cria usuário enviando mustChangePassword desmarcado por padrão" (corpo do POST tem `mustChangePassword: false`)
  - "cria usuário com o checkbox marcado envia true"
  - "mostra 'Troca pendente' para usuário marcado"
  - "redefinir senha envia senha e marca do diálogo" (`dialogResult = { password: '12345678', mustChangePassword: true }` → POST `/api/users/2/password` com esse corpo; mensagem "Senha de ana redefinida.")
  - "cancelar o diálogo não chama a API"
  - Remover/adaptar os testes antigos baseados em `promptAnswer`.

- [ ] **Step 2: Rodar e ver falhar**

Run: `npx ng test --watch=false`
Expected: FAIL nos testes novos.

- [ ] **Step 3: Implementar**
  - `users.component.ts`: signal `newMustChange = signal(false)`, `<mat-checkbox>` "Obrigar troca de senha no próximo login" na seção de criação, enviado em `createUser` e zerado após sucesso; marca `<span class="tag">Troca pendente</span>` ao lado do nome; `resetPassword(u)` abre o diálogo e, com resultado, chama `api.resetPassword(u.id, r.password, r.mustChangePassword)` e recarrega a lista. Remove `PROMPT` deste componente (o token continua em `core/dialogs.ts`).

- [ ] **Step 4: Rodar e ver passar**

Run: `npx ng test --watch=false && npx ng build`
Expected: PASS e build sem erros.

- [ ] **Step 5: Commit**

```bash
git add frontend/src/app
git commit -m "feat: opção de troca obrigatória na tela de usuários"
```
