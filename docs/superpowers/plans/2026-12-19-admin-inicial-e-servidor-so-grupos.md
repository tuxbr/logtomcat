# Administrador inicial e servidor só com grupos: plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Tornar o usuário inicial administrador permanente e não desativável, e reduzir o acesso a servidor a grupos.

**Architecture:**
- **Remoção do acesso direto.** A V4 apaga as tabelas de atribuição direta. `ServerAccessService` volta a somar duas
  fontes, e o servidor só grava grupos.
- **Administrador inicial.** A V5 cria `app_user.initial_admin`. `UserService.update` passa a recusar a perda do
  Administrador e a desativação desse usuário.
- **Frontend.** Remove a seção de acesso direto e trava os controles do usuário inicial.

**Tech Stack:** Spring Boot 4.2 / Java 25 / Flyway / H2 e PostgreSQL; Angular 21 LTS com signals e zoneless.

**Spec:** `docs/superpowers/specs/2026-12-19-admin-inicial-e-servidor-so-grupos-design.md`

## Global Constraints

- O usuário inicial é identificado por `app_user.initial_admin = true`, nunca pelo nome.
- Código de erro: `INITIAL_ADMIN` (409), com a mensagem "O administrador inicial não pode perder o perfil Administrador
  nem ser desativado.".
- Ordem em `UserService.update`: 404 → `UNKNOWN_PROFILE` → `CANNOT_CHANGE_SELF` → `INITIAL_ADMIN` → `LAST_ADMIN`.
- O acesso é a união de duas fontes: os grupos em que o usuário está diretamente e os grupos que têm algum perfil dele.
  O Administrador vê tudo, e VIEW é implícita.
- Somem de todo o código: `ServerGrant`, `server_grant`, `SERVER_GRANT_*`, `INVALID_GRANT`, `DUPLICATE_GRANT`,
  `grants` (servidor), `GrantInput`, "Acesso direto" e "Diretos".
- Build: o backend usa `./mvnw` a partir de `backend/`, no JDK 25, nunca `mvn`. O front usa `npx ng test --watch=false`
  e `npx ng build`.
- Testes, por regra do usuário: rodar só a classe que se está mexendo e fazer uma única rodada completa no final, sem
  `clean`.

## Review Focus

1. **Usuário inicial que é o último admin.** A resposta é `INITIAL_ADMIN`, e não `LAST_ADMIN`, porque `INITIAL_ADMIN`
   vem antes. Teste: `desativarInicialDaInitialAdmin`.
2. **PUT de usuário que mantém o Administrador do inicial e muda outros perfis.** Deve passar. Teste:
   `inicialPodeGanharEPerderOutrosPerfis`.
3. **Corpo antigo com `grants` no servidor.** Campo desconhecido é ignorado pelo Jackson, então não quebra. Sem teste
   novo.
4. **V5 num banco sem nenhum administrador.** Nenhuma linha é marcada e a migração não falha. Teste:
   `FlywayMigrationTest.v5MarcaAdminDeMenorId`, que cobre o caso com admins.
5. **Tirar um grupo do servidor continua fechando o stream de quem está no grupo por perfil.** Teste:
   `tirarGrupoPelaTelaDoServidorFechaStream`, que continua existindo.

---

### Task 1: Remover o acesso direto (backend)

**Files:**
- Create: `backend/src/main/resources/db/migration/V4__remove_acesso_direto.sql`, com
  `drop table server_grant_action; drop table server_grant;`
- Delete: `group/ServerGrant.java`, `group/ServerGrantRepository.java`
- Modify:
  - `group/ServerAccessService.java`, que deixa de consultar atribuições;
  - `server/ServerAccessAdminService.java`, que fica só com grupos: `apply(Server, Set<Long> groupIds, String actor)`;
  - `server/ServerController.java`, que tira `GrantRequest`, `GrantView` e `grants`;
  - `audit/AdminAuditService.java`, que tira as `SERVER_GRANT_*`.
- Test:
  - `ServerAccessServiceTest`: remove os testes de atribuição direta e ajusta o limite de consultas para no máximo 2;
  - `ServerControllerTest`: remove `grants` dos corpos, os testes de grant e o teste de cascata de grant;
  - `ProfileControllerTest`: o teste de cascata passa a usar só o grupo;
  - `LogProxyRevocationTest`: remove `removerDiretoFechaStream`;
  - `support/Grants.java`: remove `direct`.

- [ ] **Step 1:** Ajustar os testes. `criaServidorComGruposEDiretos` vira `criaServidorComGrupos`: responde 201,
  `$.groups[0].name == "Dev"`, `$.grants` não existe e grava `GROUP_SERVER_ADDED`.
- [ ] **Step 2:** Rodar `./mvnw -q test -Dtest=ServerControllerTest`. Esperado: FAIL, porque `$.grants` ainda existe.
- [ ] **Step 3:** Implementar as remoções acima.
- [ ] **Step 4:** Rodar
  `./mvnw -q test -Dtest=ServerControllerTest,ServerAccessServiceTest,ProfileControllerTest,LogProxyRevocationTest,FlywayMigrationTest`.
  Esperado: PASS.
- [ ] **Step 5:** Commit `refactor: servidor recebe apenas grupos`.

### Task 2: Administrador inicial (backend)

**Files:**
- Create: `backend/src/main/resources/db/migration/V5__admin_inicial.sql`:
  - `alter table app_user add column initial_admin boolean not null default false;`
  - um `update` que marca o menor id entre os usuários com perfil de sistema.
- Modify:
  - `user/AppUser.java`: `isInitialAdmin()` e `markInitialAdmin()`;
  - `security/AdminBootstrap.java`: chama `markInitialAdmin()`;
  - `user/UserService.java`: a checagem `INITIAL_ADMIN` entra depois de `CANNOT_CHANGE_SELF` e antes de `LAST_ADMIN`,
    disparando quando `u.isInitialAdmin() && (deactivates || losesSystem)`;
  - `user/UserController.java`: `UserView` ganha `boolean initialAdmin` como último componente.
- Test:
  - `UserControllerTest`:
    - `tirarAdministradorDoInicialDaInitialAdmin`: PUT com `profileIds` sem o sistema, feito por outro admin, responde
      409 `{"error":"INITIAL_ADMIN"}`;
    - `desativarInicialDaInitialAdmin`: PUT com `{active:false}` responde 409 `INITIAL_ADMIN`;
    - `inicialPodeGanharEPerderOutrosPerfis`: responde 200;
    - `senhaDoInicialPodeSerRedefinida`: responde 204/200, conforme o endpoint atual;
    - `listaMostraInitialAdmin`: `$[?(@.username=='inicial')].initialAdmin == true`.
  - `FlywayMigrationTest.v5MarcaAdminDeMenorId`.
  - Um teste do bootstrap, se já existir: o usuário criado tem `isInitialAdmin()`.
- [ ] **Step 1:** Escrever os testes. **Step 2:** Rodar `-Dtest=UserControllerTest`. Esperado: FAIL.
- [ ] **Step 3:** Implementar. **Step 4:** Rodar as classes tocadas. Esperado: PASS.
- [ ] **Step 5:** Commit `feat: administrador inicial permanente`.

### Task 3: Frontend

**Files:** `core/models.ts`, `admin/servers.component.ts` e o spec, `admin/users.component.ts` e o spec,
`admin/admin-errors.ts`, `admin/audit.component.ts` e o spec.

- `models.ts`:
  - tira `ServerGrant`, `GrantInput`, `ServerSummary.grants` e `ServerInput.grants`;
  - `AppUserRow` ganha `initialAdmin: boolean`.
- Servidores:
  - remove a seção "Acesso direto", a coluna "Diretos", as linhas e `canSave` por linha;
  - o PUT envia `{..., groupIds}` sem `grants`.
- Usuários: na linha com `initialAdmin`:
  - a marca "Inicial";
  - o `mat-option` do perfil de sistema com `[disabled]`;
  - o botão de desativar com `[disabled]`.
- Erros: entra `INITIAL_ADMIN` com o texto exato e saem `INVALID_GRANT` e `DUPLICATE_GRANT`.
- Auditoria: saem os três rótulos `SERVER_GRANT_*`.
- Testes:
  - `servers`: `salva grupos` (o corpo do PUT é igual a `{name, baseUrl, tomcatVersion, token:'', groupIds:[1]}`);
    `não há seção de acesso direto`;
  - `users`: `usuário inicial tem Administrador e desativar travados`; `mostra erro INITIAL_ADMIN`.
- [ ] **Step 1:** Escrever os testes. **Step 2:** Rodar só os specs tocados. Esperado: FAIL.
- [ ] **Step 3:** Implementar. **Step 4:** Rodar os specs tocados. Esperado: PASS.
- [ ] **Step 5:** Commit `feat: tela sem acesso direto e com administrador inicial travado`.

### Task 4: Documentação e verificação final

- README:
  - a seção Perfis ganha o administrador inicial;
  - a seção "Grupos e permissões" passa a ter duas fontes e perde o acesso direto;
  - os textos de revogação que citam acesso direto são ajustados.
- O spec `2026-12-19-perfis-e-acesso-direto-design.md` ganha uma nota no topo apontando para o spec novo.
- [ ] **Verificação única:** `./mvnw -q test` (backend), `npx ng test --watch=false` e `npx ng build`. Esperado: tudo
  PASS.
- [ ] Busca por `grep -ri "grant\|acesso direto"` no código de produção: só podem sobrar menções legítimas.
- [ ] Commit `docs: administrador inicial e servidor só com grupos`.
