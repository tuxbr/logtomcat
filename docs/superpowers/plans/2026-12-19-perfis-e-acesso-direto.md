# Perfis e acesso direto: plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Usuários passam a ter vários perfis, e o Administrador vira um perfil de sistema. Os grupos recebem perfis,
e os servidores recebem grupos e atribuições diretas de usuário ou perfil, com ações. O acesso efetivo é a soma das
quatro fontes, e a revogação continua imediata.

**Architecture:** A migração V3 cria as tabelas `profile`, `user_profile`, `access_group_profile`, `server_grant` e
`server_grant_action` e remove `app_user.role`. O `ServerAccessService` continua sendo o único ponto da regra. Cada
mudança administrativa passa por um serviço transacional, no molde do `GroupService`, que calcula as diferenças,
audita e publica `GroupAccessChangedEvent` com os usernames afetados. O front ganha a tela Perfis e estende as telas
Usuários, Grupos e Servidores.

**Tech Stack:** Spring Boot 4.2 (Java 25, JPA, Flyway, H2 em modo PostgreSQL) e Angular 21 LTS (standalone, signals,
zoneless, Material).

**Spec:** `docs/superpowers/specs/2026-12-19-perfis-e-acesso-direto-design.md`. O comportamento herdado está em
`docs/superpowers/specs/2026-12-19-acesso-servidores-por-grupo-design.md`.

## Global Constraints

- O perfil Administrador é identificado pela coluna `system_profile = true`, **nunca pelo nome**. Ele é inserido pela
  V3 com o nome `Administrador` e a descrição `Administra a aplicação`.
- Autoridades: quem tem o perfil Administrador recebe `ROLE_ADMIN`, os demais recebem `ROLE_LEITOR`. Os matchers do
  `SecurityConfig` não mudam, exceto pelo acréscimo de `/api/profiles/**` como ADMIN.
- `/api/auth/me` e o login continuam devolvendo `role: 'ADMIN' | 'LEITOR'` e passam a devolver também
  `profiles: string[]`, os nomes em ordem alfabética.
- As ações guardadas só podem ser `SEARCH`, `STREAM` e `DOWNLOAD`. `VIEW` é implícita. Enviar `VIEW` em qualquer lista
  de ações responde 400 `INVALID_ACTION`.
- O acesso é a união de quatro fontes:
  - grupos em que o usuário está diretamente;
  - grupos que têm algum perfil do usuário;
  - atribuições diretas ao usuário;
  - atribuições diretas a algum perfil do usuário.
- Os códigos de erro são fixos: `PROFILE_NAME_TAKEN` (409), `SYSTEM_PROFILE` (400), `LAST_ADMIN` (409),
  `UNKNOWN_PROFILE` (400), `UNKNOWN_GROUP` (400), `INVALID_GRANT` (400), `DUPLICATE_GRANT` (400). Os já existentes
  continuam como estão.
- As ações novas da auditoria administrativa são: `PROFILE_CREATED`, `PROFILE_DELETED`, `PROFILE_RENAMED`,
  `USER_PROFILE_ADDED`, `USER_PROFILE_REMOVED`, `GROUP_PROFILE_ADDED`, `GROUP_PROFILE_REMOVED`, `SERVER_GRANT_ADDED`,
  `SERVER_GRANT_REMOVED`, `SERVER_GRANT_CHANGED`. Os novos targetType são `PROFILE`, `USER` e `SERVER`.
- Mudanças de vínculo servidor↔grupo, feitas por qualquer das telas, gravam `GROUP_SERVER_ADDED` ou
  `GROUP_SERVER_REMOVED` com o grupo como alvo.
- Só a perda de acesso publica `GroupAccessChangedEvent`. Os perfis são expandidos em usernames lidos **antes** da
  mudança. O evento é publicado dentro da transação, e o listener roda depois do commit.
- O texto das telas e das mensagens é copiado da seção 6.7 do spec, sem mudanças.
- Build: o backend roda com `./mvnw` a partir de `backend/`, no JDK 25, nunca com `mvn`. O front roda
  `npx ng test --watch=false` e `npx ng build` a partir de `frontend/`.
- No front: Angular 21 LTS, signals com zoneless, sem Signal Forms. Os rótulos das ações vêm de `ACTION_LABEL` e
  `GRANTABLE_ACTIONS` em `core/models.ts`.

## Review Focus

1. **Usuário com dois perfis em que um deles libera o servidor:** perder o outro perfil não pode fechar a conexão. O
   teste fica na Task 4: `perderPerfilQueNaoLiberavaMantemStream`.
2. **O mesmo servidor liberado por grupo e por atribuição direta:** remover só a atribuição direta mantém as ações que
   vêm do grupo. O teste fica na Task 2: `diretoEGrupoSomamERemoverDiretoMantemGrupo`.
3. **Admin desativando o único outro admin enquanto ele próprio é o último:** não pode deixar a aplicação sem nenhum
   administrador ativo, nem com duas requisições simultâneas. O teste fica na Task 4:
   `doisAdminsRemovendoUmAoOutroMantemUm`.
4. **Um perfil de nome "administrador" criado por um admin:** não dá poder de administração. O teste fica na Task 3:
   `perfilComNomeAdministradorNaoDaAdmin`.
5. **Atribuição direta com lista de ações vazia:** libera só Ver. O teste fica na Task 2:
   `atribuicaoSemAcoesLiberaSoVer`.

---

### Task 1: Administrador vira perfil (schema, entidades, segurança)

**Files:**
- Create: `backend/src/main/resources/db/migration/V3__perfis.sql`
- Create: `backend/src/main/java/br/isgh/logtomcat/profile/Profile.java`, `ProfileRepository.java`
- Modify: `user/AppUser.java` e `user/UserRepository.java`
- Delete: `user/Role.java`
- Modify: `security/AppUserDetailsService.java`, `SessionUserFilter.java`, `AuthController.java`, `AdminBootstrap.java`
- Modify: `group/ServerAccessService.java`, só a checagem de admin
- Modify: `user/UserController.java`, com `role` trocado por `profileIds`
- Create: `backend/src/test/java/br/isgh/logtomcat/support/Users.java`
- Modify: os 14 testes que hoje fazem `new AppUser(..., Role.X)`
- Test: `FlywayMigrationTest`, `security/AuthControllerTest`, `user/UserControllerTest`

**Interfaces:**
- Produces:
  - Entidade `Profile` (tabela `profile`):
    - campos: `id`, `name` (100, único), `description` (500), `systemProfile` (`system_profile`);
    - `boolean isSystemProfile()`.
  - `ProfileRepository extends JpaRepository<Profile, Long>`, com:
    - `Optional<Profile> findBySystemProfileTrue()`;
    - `boolean existsByNameIgnoreCase(String)`;
    - `boolean existsByNameIgnoreCaseAndIdNot(String, Long)`;
    - `List<Profile> findAllByOrderByNameAsc()`.
  - `AppUser`:
    - construtor `AppUser(String username, String passwordHash)`;
    - `Set<Profile> getProfiles()`: `@ManyToMany` em `user_profile`, carregado em LAZY;
    - `boolean isAdmin()`: algum perfil com `isSystemProfile()`.
  - `UserRepository`:
    - `@EntityGraph(attributePaths="profiles") Optional<AppUser> findWithProfilesByUsername(String)`;
    - `List<String> findUsernamesByProfileIds(Collection<Long> ids)`: JPQL com `distinct`.
  - Test helper `Users`:
    - `static AppUser admin(UserRepository, ProfileRepository, String username, String rawPassword, PasswordEncoder)`;
    - `static AppUser leitor(UserRepository, String username, String rawPassword, PasswordEncoder)`.
    - Os testes que não fazem login podem passar uma senha qualquer.
  - `UserController`:
    - `UserView(Long id, String username, List<Ref> profiles, boolean admin, boolean active)`, com `Ref(Long id,
      String name)` e os perfis ordenados por nome;
    - `CreateRequest(username, password, @NotNull Set<@NotNull Long> profileIds)`;
    - `UpdateRequest(Set<@NotNull Long> profileIds, Boolean active)`. Um campo `null` significa que não muda.
- A V3 segue a seção 6.1 do spec com estas diferenças:
  - a coluna se chama `system_profile`;
  - o `insert ... select` converte `role = 'ADMIN'` antes do `drop column`.

- [ ] **Step 1: Write the failing tests:**
  - `FlywayMigrationTest.v3CriaPerfilAdministradorEConverteAdmins`: existe exatamente um `profile` com
    `system_profile = true` e nome `Administrador`, e a coluna `app_user.role` não existe mais.
  - `AuthControllerTest`:
    - `loginDeAdminPorPerfilDevolveRoleAdmin`: `role == "ADMIN"` e `profiles == ["Administrador"]`;
    - `loginSemPerfilDevolveRoleLeitor`.
  - `AuthControllerTest.perderPerfilAdministradorDerrubaSessao`: com a sessão aberta, o perfil é removido pelo
    repositório, e o próximo `GET /api/auth/me` responde 401.
  - `UserControllerTest`:
    - `criaUsuarioComPerfis`: `POST {username, password, profileIds:[adminId]}` responde 201 com `admin == true`;
    - `naoTiraAdministradorDeSiMesmo`: `PUT` em si mesmo com `profileIds:[]` responde 400 `CANNOT_CHANGE_SELF`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=FlywayMigrationTest,AuthControllerTest,UserControllerTest`. Expected: FAIL,
  porque o código não compila ou os testes falham.
- [ ] **Step 3: Implement.**
  - Autoridade: `"ROLE_" + (u.isAdmin() ? "ADMIN" : "LEITOR")`.
    - Usada em `AppUserDetailsService`.
    - Usada em `SessionUserFilter`, recalculada a cada requisição com `findWithProfilesByUsername`.
  - `UserController.update` publica `UserAccessChangedEvent` quando `isAdmin()` muda ou quando o usuário é desativado.
  - O `AdminBootstrap` cria o primeiro usuário com o perfil obtido por `findBySystemProfileTrue()`. O teste atual do
    bootstrap passa a conferir `isAdmin()`.
  - Substitua as construções de `AppUser` com `Role` nos testes por `Users.admin(...)` e `Users.leitor(...)`. A intenção
    de cada teste não muda.
- [ ] **Step 4: Run** `./mvnw -q test`. Expected: tudo PASS. Se um recurso parecer ignorado, use `./mvnw clean test`.
- [ ] **Step 5: Commit:** `feat: administrador passa a ser perfil`.

### Task 2: Regra de acesso com perfis e atribuições diretas

**Files:**
- Create: `group/ServerGrant.java`, `group/ServerGrantRepository.java`
- Modify: `group/AccessGroup.java`, que ganha `profiles`
- Modify: `group/AccessGroupRepository.java`, `group/ServerAccessService.java`
- Modify: `test/.../support/Grants.java`
- Test: `group/ServerAccessServiceTest.java`

**Interfaces:**
- Consumes: `Profile` e `AppUser.getProfiles()`, da Task 1.
- Produces:
  - `AccessGroup.getProfiles()`: `Set<Profile>`, `@ManyToMany` em `access_group_profile`.
  - Entidade `ServerGrant`:
    - campos: `id`, `Server server`, `AppUser user` (nullable), `Profile profile` (nullable), e `Set<ServerAction>
      actions` como `@ElementCollection` em `server_grant_action`, coluna `action`;
    - construtores `ServerGrant(Server, AppUser, Set<ServerAction>)` e `ServerGrant(Server, Profile,
      Set<ServerAction>)`.
  - `ServerGrantRepository`:
    - `List<ServerGrant> findBySubject(String username, Collection<Long> profileIds)`, com `@EntityGraph` em
      `actions` e `server`;
    - `List<ServerGrant> findByServerId(Long)`.
  - `AccessGroupRepository.findByMemberOrProfiles(String username, Collection<Long> profileIds)` substitui
    `findByMember`. O `@EntityGraph` em servers e actions e o `distinct` continuam.
  - `Grants`:
    - novo `profileGroup(AccessGroupRepository, String name, Set<ServerAction>, List<Server>, List<Profile>)`;
    - novo `direct(ServerGrantRepository, Server, AppUser|Profile, Set<ServerAction>)`;
    - `grant(...)` continua como está.
- A assinatura de `ServerAccessService.forUser(String)` e o tipo `UserAccess` não mudam.
- O cálculo faz no máximo três consultas por chamada: usuário com perfis, grupos e atribuições.
- Quando a lista de perfis é vazia, a consulta não pode quebrar o `IN`: use uma lista sentinela ou um ramo próprio.

- [ ] **Step 1: Write the failing tests** em `ServerAccessServiceTest`:
  - `grupoPorPerfilLiberaServidor`: joao tem o perfil dev, e o grupo g1 tem o perfil dev, o servidor s1 e a ação
    SEARCH. `can(s1, SEARCH)` é verdadeiro e `can(s1, STREAM)` é falso.
  - `atribuicaoDiretaAoUsuario`: uma atribuição direta s1→joao com {STREAM} faz `can(s1, STREAM)` verdadeiro e
    `canSee(s2)` falso.
  - `atribuicaoDiretaAoPerfil`.
  - `atribuicaoSemAcoesLiberaSoVer` (Review Focus 5): `on(s1)` é igual a `{VIEW}`.
  - `diretoEGrupoSomamERemoverDiretoMantemGrupo` (Review Focus 2):
    - o grupo dá {SEARCH} e a atribuição direta dá {STREAM}, então `on(s1)` é igual a {VIEW, SEARCH, STREAM};
    - depois de apagar a atribuição, `on(s1)` é igual a {VIEW, SEARCH}.
  - `usuarioSemPerfilENemGrupoNaoVeNada`.
  - `administradorPorPerfilVeTudo`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=ServerAccessServiceTest`. Expected: os testes novos FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat: acesso soma perfis e atribuições diretas`.

### Task 3: API de perfis

**Files:**
- Create: `profile/ProfileService.java`, `profile/ProfileController.java`
- Modify: `audit/AdminAuditService.java`, para as constantes novas
- Modify: `security/SecurityConfig.java`, para incluir `/api/profiles/**` como ADMIN
- Test: `profile/ProfileControllerTest.java`

**Interfaces:**
- Consumes: `ProfileRepository` e `UserRepository.findUsernamesByProfileIds`, da Task 1.
- Produces:
  - `/api/profiles`:
    - `GET`: `[ProfileView(Long id, String name, String description, boolean system, long userCount)]`, ordenado por
      nome;
    - `POST ProfileRequest(@NotBlank @Size(max=100) name, @Size(max=500) description)`: responde 201;
    - `PUT /{id}`: responde 200;
    - `DELETE /{id}`: responde 204.
  - `ProfileService`, `@Transactional`:
    - `create(ProfileRequest, String actor)`;
    - `update(Long id, ProfileRequest, String actor)`;
    - `delete(Long id, String actor)`.
  - Regras:
    - nome com trim;
    - nome duplicado sem diferenciar maiúsculas e minúsculas: 409 `PROFILE_NAME_TAKEN`, inclusive pela
      `DataIntegrityViolationException`;
    - renomear ou excluir o perfil de sistema: 400 `SYSTEM_PROFILE`;
    - editar a descrição do perfil de sistema é permitido.
  - O DELETE lê os usernames do perfil antes de excluir, grava `PROFILE_DELETED` e publica
    `GroupAccessChangedEvent(usernames)` quando a lista não é vazia.

- [ ] **Step 1: Write the failing tests** em `ProfileControllerTest`:
  - `leitorNaoAcessaPerfis`: responde 403.
  - `criaPerfilEAudita`: o nome `" Dev "` vira `"Dev"`, e é gravado `PROFILE_CREATED`, actor `admin`, targetType
    `PROFILE`.
  - `nomeRepetidoIgnorandoCaixa`: responde 409.
  - `naoRenomeiaNemExcluiAdministrador`: os dois respondem 400 `SYSTEM_PROFILE`. Editar só a descrição responde 200.
  - `perfilComNomeAdministradorNaoDaAdmin` (Review Focus 4):
    - o admin renomeia "Dev" para "administrador";
    - joao, que tem esse perfil, faz login e recebe `role == "LEITOR"`;
    - `GET /api/users` como joao responde 403.
  - `renomearGravaAntigoENovo`: o detalhe gravado é `"Dev → Desenvolvimento"`.
  - `excluirPublicaEventoComMembros`: com `@RecordApplicationEvents`, o evento é
    `GroupAccessChangedEvent({"joao"})`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=ProfileControllerTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat: API de perfis com auditoria`.

### Task 4: Perfis do usuário com auditoria, revogação e último administrador

**Files:**
- Create: `user/UserService.java`
- Modify: `user/UserController.java`, que passa a delegar ao serviço
- Modify: `user/UserRepository.java`
- Test: `user/UserControllerTest.java`, `logs/LogProxyRevocationTest.java`

**Interfaces:**
- Consumes: Task 1 e `AdminAuditService`, da Task 3.
- Produces:
  - `UserRepository`: `@Lock(PESSIMISTIC_WRITE)` em `List<AppUser> lockActiveAdmins()`, com JPQL que junta os perfis
    com `systemProfile = true` e `active = true`.
  - `UserService`, `@Transactional`:
    - `create(CreateRequest, String actor)`;
    - `update(Long id, UpdateRequest, String actor)`.
  - Regras:
    - `profileIds` desconhecido: 400 `UNKNOWN_PROFILE`;
    - antes de remover o perfil de sistema ou de desativar um admin, chame `lockActiveAdmins()`. Se a mudança deixar
      zero administradores ativos, responda 409 `LAST_ADMIN`;
    - `CANNOT_CHANGE_SELF` continua antes de `LAST_ADMIN`;
    - grava `USER_PROFILE_ADDED` ou `USER_PROFILE_REMOVED` (targetType `USER`, targetName username, detalhe nome do
      perfil), um por diferença. Na criação, grava um `USER_PROFILE_ADDED` por perfil;
    - perder um perfil comum publica `GroupAccessChangedEvent(Set.of(username))`;
    - mudar `isAdmin()` ou desativar publica `UserAccessChangedEvent`, como na Task 1.

- [ ] **Step 1: Write the failing tests:**
  - `UserControllerTest`:
    - `desativarOutroAdminComDoisAtivosFunciona`: com os admins a e b ativos, a desativa b via `PUT` e recebe 200.
    - `naoTiraPerfilDoUltimoAdminAtivo`: com o admin a ativo e o admin b inativo, chamar diretamente
      `userService.update(a, {profileIds:[]}, "sistema")`, um actor diferente de a para não cair em
      `CANNOT_CHANGE_SELF`, lança ou responde `LAST_ADMIN`. O mesmo vale para `{active:false}`.
    - `doisAdminsRemovendoUmAoOutroMantemUm` (Review Focus 3):
      - a e b são os únicos admins ativos;
      - duas threads chamam ao mesmo tempo `userService.update(b, {profileIds:[]}, "a")` e
        `userService.update(a, {profileIds:[]}, "b")`, liberadas juntas por um `CountDownLatch`;
      - uma termina com sucesso e a outra com `LAST_ADMIN`;
      - no fim, `lockActiveAdmins().size() == 1`.
    - `mudancaDePerfisAudita`: o resultado é `USER_PROFILE_ADDED Dev` e `USER_PROFILE_REMOVED Teste`.
  - `LogProxyRevocationTest`:
    - `perderPerfilFechaStreamQueSoElePermitia`: joao tem o perfil dev, e dev está num grupo com STREAM em s1. O admin
      faz `PUT /api/users/{joao}` com `profileIds:[]`. O stream termina em até 5 s.
    - `perderPerfilQueNaoLiberavaMantemStream` (Review Focus 1): joao tem dev e qa, e só dev libera s1. Remover qa
      mantém o stream aberto e com dados chegando.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=UserControllerTest,LogProxyRevocationTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat: perfis do usuário com auditoria e último administrador`.

### Task 5: Grupos recebem perfis

**Files:**
- Modify: `group/GroupController.java`, `group/GroupService.java`
- Test: `group/GroupControllerTest.java`

**Interfaces:**
- Consumes: `AccessGroup.getProfiles()`, da Task 2, e `UserRepository.findUsernamesByProfileIds`, da Task 1.
- Produces:
  - `GroupRequest` ganha `@NotNull Set<@NotNull Long> profileIds`.
  - `GroupView` ganha `List<Ref> profiles`, ordenado por nome.
  - Erros: perfil de sistema na lista dá 400 `SYSTEM_PROFILE`, e id desconhecido dá 400 `UNKNOWN_PROFILE`.
  - Auditoria: `GROUP_PROFILE_ADDED` e `GROUP_PROFILE_REMOVED`, com o nome do perfil no detalhe.
  - Usuários afetados:
    - removidos diretos;
    - membros dos perfis removidos;
    - todos os membros diretos e por perfil, antigos e atuais, se o grupo perdeu algum servidor ou ação;
    - todos os membros diretos e por perfil, na exclusão.

- [ ] **Step 1: Write the failing tests:**
  - `criaGrupoComPerfil`: o resultado é `GROUP_PROFILE_ADDED Dev`.
  - `rejeitaAdministradorNoGrupo`: responde 400 `SYSTEM_PROFILE`.
  - `tirarPerfilPublicaMembrosDoPerfil`: o evento é `GroupAccessChangedEvent({"joao"})`, em que joao está no grupo só
    pelo perfil.
  - `perderServidorIncluiMembrosPorPerfil`.
  - Ajuste os testes atuais para enviar `profileIds: []`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=GroupControllerTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat: grupos com perfis`.

### Task 6: Servidor com grupos e atribuições diretas

**Files:**
- Create: `server/ServerAccessAdminService.java`
- Modify: `server/ServerController.java`
- Test: `server/ServerControllerTest.java`, `logs/LogProxyRevocationTest.java`

**Interfaces:**
- Consumes: as Tasks 2 e 3, `AccessGroupRepository` e `AdminAuditService`.
- Produces:
  - `CreateRequest` e `UpdateRequest` ganham:
    - `@NotNull Set<@NotNull Long> groupIds`;
    - `@NotNull List<@NotNull @Valid GrantRequest> grants`, com `GrantRequest(Long userId, Long profileId,
      @NotNull Set<@NotNull ServerAction> actions)`.
  - Para admin, `ServerView` ganha `List<Ref> groups` e `List<GrantView> grants`, com `GrantView(Long id, Ref user,
    Ref profile, List<String> actions)`. Para leitor, os dois vêm `null` e são omitidos no JSON.
  - `ServerAccessAdminService.apply(Server s, Set<Long> groupIds, List<GrantRequest> grants, String actor)`, chamado
    na mesma transação do create e do update. Ele valida, nesta ordem:
    1. `INVALID_GRANT`: nenhum sujeito, ou os dois;
    2. `INVALID_ACTION`: VIEW;
    3. `SYSTEM_PROFILE`;
    4. `DUPLICATE_GRANT`;
    5. `UNKNOWN_GROUP`, `UNKNOWN_USER` e `UNKNOWN_PROFILE`.
  - O que o serviço grava:
    - as diferenças de grupos, auditadas como `GROUP_SERVER_ADDED` ou `GROUP_SERVER_REMOVED`, com o alvo `GROUP` e o
      nome do grupo, e o detalhe com o nome do servidor;
    - as diferenças de atribuições, com o sujeito como chave:
      - `SERVER_GRANT_ADDED` e `SERVER_GRANT_REMOVED`, com o detalhe `"usuário joao: Buscar, Ao vivo"` ou
        `"perfil Testador: Ver"`;
      - `SERVER_GRANT_CHANGED`, com o detalhe `"usuário joao: Buscar → Buscar, Baixar"`;
      - nos detalhes, as ações usam rótulos em português na ordem do enum, e VIEW aparece só quando não há outra ação.
    - Publica os usuários afetados:
      - membros diretos e por perfil dos grupos removidos;
      - o sujeito, expandido se for um perfil, de cada atribuição removida ou que perdeu ações.
  - `@Transactional` no controller, ou um serviço que envolva `save` + `apply`. A resposta de create/update já traz
    `groups` e `grants`.

- [ ] **Step 1: Write the failing tests:**
  - `ServerControllerTest`:
    - `criaServidorComGruposEDiretos`: responde 201, `$.groups[0].name == "Dev"` e `$.grants[0].user.name == "joao"`.
      Grava `GROUP_SERVER_ADDED` e `SERVER_GRANT_ADDED`.
    - `rejeitaGrantInvalido`: os dois sujeitos dão `INVALID_GRANT`, joao repetido dá `DUPLICATE_GRANT`, VIEW dá
      `INVALID_ACTION` e o Administrador dá `SYSTEM_PROFILE`.
    - `alterarAcoesDoDiretoAudita`: o resultado é `SERVER_GRANT_CHANGED` com `"usuário joao: Buscar → Buscar,
      Baixar"`.
    - `leitorNaoVeGruposNemDiretos`: na visão do leitor, `$[0].groups` não existe.
  - `LogProxyRevocationTest`:
    - `removerDiretoFechaStream`: o PUT no servidor sem a atribuição de joao faz o stream terminar em até 5 s.
    - `tirarGrupoPelaTelaDoServidorFechaStream`.
  - Ajuste os testes atuais de create e update para enviar `groupIds: []` e `grants: []`.
- [ ] **Step 2: Run** `./mvnw -q test -Dtest=ServerControllerTest,LogProxyRevocationTest`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `./mvnw -q test`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat: servidor com grupos e acesso direto`.

### Task 7: Front: modelos, API e tela Perfis

**Files:**
- Modify: `frontend/src/app/core/models.ts`, `core/api.service.ts`, `admin/admin-errors.ts`
- Create: `admin/profiles.component.ts`, `admin/profiles.component.spec.ts`
- Modify: `app.routes.ts`, com a rota `perfis`, e `shell.component.ts`, com o link "Perfis" entre "Usuários" e "Grupos"

**Interfaces:**
- Produces, em `models.ts`:
  - `interface Profile { id: number; name: string; description: string | null; system: boolean; userCount: number }`;
  - `interface ProfileInput { name: string; description?: string }`;
  - `User`, o usuário do auth, ganha `profiles: string[]`;
  - `AppUserRow` troca `role` por `profiles: Ref[]; admin: boolean`;
  - `NewUser` troca `role` por `profileIds: number[]`;
  - `AccessGroup` ganha `profiles: Ref[]`, e `GroupInput` ganha `profileIds: number[]`;
  - `ServerSummary` ganha `groups?: Ref[]; grants?: ServerGrant[]`, com `interface ServerGrant { id: number; user:
    Ref | null; profile: Ref | null; actions: ServerAction[] }`;
  - `ServerInput` ganha `groupIds: number[]; grants: GrantInput[]`, com `interface GrantInput { userId?: number;
    profileId?: number; actions: ServerAction[] }`.
- `api.service.ts`:
  - novos `listProfiles()`, `createProfile(body)`, `updateProfile(id, body)` e `deleteProfile(id)`;
  - `updateUser(id, body: { profileIds?: number[]; active?: boolean })`.
- `adminErrorMessage` recebe as sete mensagens da seção 6.7 do spec, sem mudar o texto.
- A tela Perfis tem:
  - cabeçalho e o botão "Novo perfil";
  - um formulário com Nome e Descrição;
  - uma tabela com Nome, Descrição e Usuários.
- O perfil de sistema aparece com a marca "Sistema", sem o botão Excluir, e com o campo Nome desabilitado na edição.
- A confirmação de exclusão diz "Excluir o perfil {nome}? {n} usuário(s) perderão os acessos dados por ele."

- [ ] **Step 1: Write the failing tests** em `profiles.component.spec.ts`:
  - `lista perfis com contagem e marca Sistema`;
  - `cria perfil`: o corpo do POST é `{name:'Dev'}`;
  - `Administrador não tem Excluir e nome fica desabilitado`;
  - `mostra erro de nome repetido`: o texto é "Já existe um perfil com esse nome.";
  - `excluir pede confirmação com contagem`.
- [ ] **Step 2: Run** `npx ng test --watch=false`. Expected: os testes novos FAIL.
- [ ] **Step 3: Implement.** Ajuste os mocks dos specs atuais que usam `AppUserRow.role`, mas só para compilar. A tela
  de usuários muda na Task 8.
- [ ] **Step 4: Run** `npx ng test --watch=false && npx ng build`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat: tela de perfis`.

### Task 8: Front: usuários e grupos com perfis

**Files:**
- Modify: `admin/users.component.ts`, `admin/users.component.spec.ts`
- Modify: `admin/groups.component.ts`, `admin/groups.component.spec.ts`

**Interfaces:**
- Consumes: Task 7.
- Usuários:
  - o seletor de papel é trocado por "Perfis", um `mat-select multiple` com todos os perfis;
  - a tabela mostra os nomes separados por " · ";
  - `LAST_ADMIN` mostra a mensagem da Task 7.
- Grupos:
  - o campo "Perfis" é um `mat-select multiple` sem o perfil de sistema;
  - abaixo dele fica o texto fixo "Administradores já veem todos os servidores.". Ele substitui a dica que hoje só
    aparecia ao selecionar um admin;
  - a tabela ganha a coluna Perfis, com a quantidade;
  - `profileIds` é enviado no POST e no PUT.

- [ ] **Step 1: Write the failing tests:**
  - `users`:
    - `cria usuário com perfis`: o corpo do POST é `{username, password, profileIds:[1,2]}`;
    - `lista perfis unidos`;
    - `mostra erro LAST_ADMIN`.
  - `groups`:
    - `cria grupo com perfis`: o corpo inclui `profileIds:[3]`;
    - `lista de perfis não oferece Administrador`;
    - `mostra coluna Perfis`.
- [ ] **Step 2: Run** `npx ng test --watch=false`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npx ng test --watch=false && npx ng build`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat: usuários e grupos com perfis`.

### Task 9: Front: servidor com grupos e acesso direto

**Files:**
- Modify: `admin/servers.component.ts`, `admin/servers.component.spec.ts`

**Interfaces:**
- Consumes: Task 7, que traz `listGroups`, `listUsers` e `listProfiles`.
- O formulário ganha o campo "Grupos" (`mat-select multiple`) e a seção "Acesso direto":
  - Cada linha tem:
    - tipo (Usuário ou Perfil);
    - o seletor do usuário ou perfil. O de perfis não oferece o perfil de sistema;
    - as caixas "Ver (sempre)", desabilitada e marcada, e Buscar, Ao vivo e Baixar, com rótulos de `ACTION_LABEL`;
    - o botão remover.
  - O botão "Adicionar acesso direto" fica no fim da seção.
- A tabela ganha as colunas Grupos e Diretos, com as quantidades.
- Ao salvar, envia `groupIds` e `grants`, com `userId` ou `profileId` conforme o tipo. Uma linha sem sujeito
  escolhido bloqueia o Salvar.

- [ ] **Step 1: Write the failing tests:**
  - `salva grupos e acessos diretos`: o corpo do PUT é `{..., groupIds:[1], grants:[{userId:2, actions:['SEARCH']},
    {profileId:3, actions:[]}]}`;
  - `edição carrega grupos e diretos existentes`;
  - `linha sem sujeito bloqueia salvar`;
  - `mostra erro DUPLICATE_GRANT`.
- [ ] **Step 2: Run** `npx ng test --watch=false`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npx ng test --watch=false && npx ng build`. Expected: PASS.
- [ ] **Step 5: Commit:** `feat: servidor com grupos e acesso direto na tela`.

### Task 10: Auditoria, documentação e verificação final

**Files:**
- Modify: `frontend/src/app/admin/audit.component.ts` e o spec, com os rótulos novos da seção 6.5 do spec
- Modify: `README.md`, nas seções "Perfis" e "Grupos e permissões"
- Modify: `docs/superpowers/specs/2026-12-19-acesso-servidores-por-grupo-design.md`, que recebe uma nota no topo

- [ ] **Step 1: Write the failing test** em `audit.component.spec.ts`: `traduz ações de perfil e acesso direto`.
  `PROFILE_CREATED` vira "Perfil criado", e `SERVER_GRANT_CHANGED` vira "Acesso direto alterado".
- [ ] **Step 2: Run** `npx ng test --watch=false`. Expected: FAIL.
- [ ] **Step 3: Implement** os rótulos, o README da seção 6.8 do spec e a nota no spec anterior.
- [ ] **Step 4: Run** `cd backend && ./mvnw -q test` e `cd frontend && npx ng test --watch=false && npx ng build`.
  Expected: tudo PASS.
- [ ] **Step 5: Commit:** `docs: perfis e acesso direto no README`.
