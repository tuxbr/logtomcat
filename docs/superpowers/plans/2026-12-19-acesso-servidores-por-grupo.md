# Acesso aos servidores por grupo — plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** LEITORes passam a ver só os servidores e as ações (buscar, ao vivo, baixar) liberados pelos grupos a que
pertencem. O ADMIN continua vendo tudo, e toda mudança de grupo vai para a auditoria.

**Architecture:**
- Um `ServerAccessService` monta, numa consulta, o `UserAccess` do usuário: um mapa de servidor para conjunto de ações.
- `ServerController.list()` e `LogProxyController.json()`/`streamed()` consultam esse `UserAccess`.
- Os grupos são entidades JPA (`AccessGroup`) com três tabelas de vínculo: ações, servidores e usuários.
- `GroupService` aplica as mudanças, grava a auditoria administrativa e publica `GroupAccessChangedEvent`.
  `OpenStreams` escuta o evento depois do commit e fecha só as conexões que perderam o acesso.

**Tech Stack:** Spring Boot 4.2 / Java 25, Spring Data JPA, Flyway, H2/PostgreSQL; Angular 21 + Angular Material,
signals, zoneless.

**Spec:** `docs/superpowers/specs/2026-12-19-acesso-servidores-por-grupo-design.md`

## Global Constraints

- Angular 21 LTS, com signals e zoneless e sem Signal Forms. Componentes standalone com `ChangeDetectionStrategy.OnPush`,
  seguindo o padrão de `admin/servers.component.ts`.
- `ddl-auto: validate`: cada entidade precisa casar exatamente com a migração `V2__grupos.sql`, que tem de rodar em H2
  (modo PostgreSQL) e em PostgreSQL.
- A migração **não** cria grupos.
- O agente (`agent/`) não muda.
- Ações gravadas: só `SEARCH`, `STREAM` e `DOWNLOAD`. `VIEW` é implícita no acesso ao servidor.
- Respostas negadas:
  - sem acesso ao servidor: `404 {"error":"NOT_FOUND"}`, ou evento SSE `NOT_FOUND` no stream;
  - sem a ação: `403 {"error":"FORBIDDEN_ACTION"}`, ou evento SSE `FORBIDDEN_ACTION` no stream.
  - Nenhum dos dois grava `audit_event` nem chama o agente.
- Textos de tela em português, no tom das telas atuais.
- Comandos de teste:
  - backend: `cd backend && mvn -q test -Dtest=<Classe>`, e a suíte inteira com `mvn -q test`;
  - frontend: `cd frontend && npx ng test --watch=false`.
- Commits curtos em português, no padrão Conventional Commits, terminando com
  `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.

## Review Focus

1. **Usuário inativo ou inexistente ainda vinculado a um grupo:** o `UserAccess` dele é vazio e não é admin. Teste na
   Task 2.
2. **Nome de grupo repetido com caixa ou espaços diferentes** ("Infra" e " infra "): o nome é aparado (trim), a
   unicidade não diferencia maiúsculas e o repetido recebe 409 `GROUP_NAME_TAKEN`. Teste na Task 6.
3. **Ids repetidos em `serverIds`/`userIds`, ou listas vazias:** os ids viram um conjunto, não geram eventos de
   auditoria duplicados, e um grupo sem servidores ou sem usuários é válido. Teste na Task 6.
4. **Servidor presente em dois grupos do usuário, e o usuário sai de um deles:** a conexão ao vivo continua aberta,
   porque ele ainda tem acesso pelo outro grupo. Teste na Task 5.
5. **LEITOR sem STREAM abre o visualizador:** o modo padrão é "ao vivo", e o front não pode abrir o stream nem mostrar
   o botão. Ele cai em "Últimas linhas". Teste na Task 9.

---

### Task 1: Migração e entidades

**Files:**
- Create: `backend/src/main/resources/db/migration/V2__grupos.sql`
- Create: `backend/src/main/java/br/isgh/logtomcat/group/ServerAction.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/group/AccessGroup.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/group/AccessGroupRepository.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/audit/AdminAuditEvent.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/audit/AdminAuditRepository.java`
- Modify: `backend/src/test/java/br/isgh/logtomcat/FlywayMigrationTest.java`

**Interfaces:**
- Produces:
  - `enum ServerAction { VIEW, SEARCH, STREAM, DOWNLOAD; static final Set<ServerAction> GRANTABLE = EnumSet.of(SEARCH, STREAM, DOWNLOAD); static final Set<ServerAction> ALL = EnumSet.allOf(ServerAction.class); }`
  - `AccessGroup(String name, String description)` com getters e setters de `name` e `description`, e conjuntos
    mutáveis `Set<ServerAction> getActions()`, `Set<Server> getServers()` e `Set<AppUser> getUsers()`.
  - `AccessGroupRepository extends JpaRepository<AccessGroup, Long>` com:
    - `boolean existsByNameIgnoreCase(String name)`;
    - `boolean existsByNameIgnoreCaseAndIdNot(String name, Long id)`;
    - `@EntityGraph(attributePaths = {"servers", "actions"}) @Query("select distinct g from AccessGroup g join g.users u where u.username = :username") List<AccessGroup> findByMember(@Param("username") String username)`;
    - `@EntityGraph(attributePaths = {"servers", "actions", "users"}) List<AccessGroup> findAllByOrderByNameAsc()`.
  - `AdminAuditEvent(LocalDateTime at, String actor, String action, String targetType, String targetName, String details)`
    com getters.
  - `AdminAuditRepository extends JpaRepository<AdminAuditEvent, Long>, JpaSpecificationExecutor<AdminAuditEvent>`.

- [ ] **Step 1: Write the failing test.** Em `FlywayMigrationTest.migracoesRodaramNaSubidaECriaramOAdmin`, acrescente
  ao laço de tabelas `"access_group", "access_group_action", "access_group_server", "access_group_user", "admin_audit_event"`.
  Acrescente também
  `assertThat(jdbc.queryForObject("select count(*) from access_group", Integer.class)).isZero();`, que confirma que a
  migração não cria grupos.
- [ ] **Step 2: Run** `mvn -q test -Dtest=FlywayMigrationTest`. Expected: FAIL (a tabela não existe).
- [ ] **Step 3: Write `V2__grupos.sql`** exatamente com o DDL da seção 6.1 do spec.
  - Use `bigint generated by default as identity primary key`, como na V1.
  - Use `on delete cascade` em todas as FKs.
  - Crie o índice `ix_admin_audit_at on admin_audit_event(at desc)`.
- [ ] **Step 4: Write the entities.**
  - `AccessGroup`: `@Table(name="access_group")`.
    - `actions`: `@ElementCollection @Enumerated(STRING) @CollectionTable(name="access_group_action", joinColumns=@JoinColumn(name="group_id")) @Column(name="action", length=20)`.
    - `servers` e `users`: `@ManyToMany` com `@JoinTable(name="access_group_server"/"access_group_user", joinColumns=group_id, inverseJoinColumns=server_id/user_id)`.
    - `Server` e `AppUser` **não** ganham o lado inverso. A exclusão em cascata fica com o banco.
  - `AdminAuditEvent`: segue o modelo de `AuditEvent`, com os tamanhos das colunas do spec.
- [ ] **Step 5: Run** `mvn -q test -Dtest=FlywayMigrationTest`. Expected: PASS.
- [ ] **Step 6: Run** `mvn -q test`. Expected: tudo PASS. Os `deleteAll()` dos testes atuais continuam funcionando por
  causa do cascade no banco.
- [ ] **Step 7: Commit** com a mensagem `feat: tabelas e entidades de grupos de acesso`.

### Task 2: Regra de acesso (`ServerAccessService`)

**Files:**
- Create: `backend/src/main/java/br/isgh/logtomcat/group/UserAccess.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/group/ServerAccessService.java`
- Create: `backend/src/test/java/br/isgh/logtomcat/group/ServerAccessServiceTest.java`
- Create: `backend/src/test/java/br/isgh/logtomcat/support/Grants.java`

**Interfaces:**
- Consumes: Task 1.
- Produces:
  - `record UserAccess(boolean admin, Map<Long, Set<ServerAction>> grants)` com:
    - `Set<ServerAction> on(long serverId)`: admin recebe `ALL`; os outros recebem `grants.getOrDefault(id, Set.of())`;
    - `boolean canSee(long serverId)`: verdadeiro quando `on` não é vazio;
    - `boolean can(long serverId, ServerAction a)`;
    - `static UserAccess none()`.
  - `ServerAccessService.forUser(String username): UserAccess`.
    - Usuário inexistente ou inativo recebe `none()`. ADMIN ativo recebe `admin=true`.
    - LEITOR: uma chamada `findByMember`, e cada servidor de cada grupo recebe `VIEW` mais as ações do grupo, somadas
      entre os grupos.
    - `@Transactional(readOnly = true)`.
  - `support/Grants.java` (para os testes das próximas tasks):
    `static AccessGroup grant(AccessGroupRepository repo, String name, Set<ServerAction> actions, List<Server> servers, List<AppUser> users)`.

- [ ] **Step 1: Write the failing tests** em `ServerAccessServiceTest` (`@SpringBootTest`; no `@BeforeEach`, limpe
  `groups`, `servers` e `users` nessa ordem). Cada teste e o que ele verifica:
  - `adminVeTudoSemGrupo`: `forUser("admin").on(qualquerId)` é igual a `ServerAction.ALL`.
  - `leitorSemGrupoNaoVeNada`: `grants()` vazio e `canSee(s1)` falso.
  - `leitorNumGrupoVeServidoresComVIEWMaisAcoes`: grupo {SEARCH} com s1 resulta em `on(s1) == {VIEW, SEARCH}` e
    `canSee(s2)` falso.
  - `doisGruposSomamAcoesNoMesmoServidor`: g1 {SEARCH} com s1 e g2 {DOWNLOAD} com s1 resultam em
    `on(s1) == {VIEW, SEARCH, DOWNLOAD}`.
  - `servidorForaDeGrupoSoAdminVe`.
  - `usuarioInativoNoGrupoNaoVeNada` (Review Focus 1): leitor no grupo com `active=false` recebe `UserAccess.none()`.
  - `usuarioInexistenteNaoVeNada`.
- [ ] **Step 2: Run** `mvn -q test -Dtest=ServerAccessServiceTest`. Expected: FAIL (as classes não existem).
- [ ] **Step 3: Implement** `UserAccess`, `ServerAccessService` e `Grants`, com as assinaturas acima.
- [ ] **Step 4: Run** `mvn -q test -Dtest=ServerAccessServiceTest`. Expected: PASS.
- [ ] **Step 5: Commit** com a mensagem `feat: regra de acesso a servidores por grupo`.

### Task 3: Lista de servidores filtrada, com ações

**Files:**
- Modify: `backend/src/main/java/br/isgh/logtomcat/server/ServerController.java:21,42-47` (e o método `view`)
- Test: `backend/src/test/java/br/isgh/logtomcat/server/ServerControllerTest.java`

**Interfaces:**
- Consumes: `ServerAccessService.forUser`, `UserAccess.on`.
- Produces:
  - `ServerView` ganha um último componente, `List<String> actions`, em ordem `VIEW, SEARCH, STREAM, DOWNLOAD`.
  - `list(Principal user)` retorna só os servidores com `canSee`.
  - Create e update continuam retornando `ServerView`, com `actions` de admin (todas).

- [ ] **Step 1: Write the failing tests** em `ServerControllerTest`:
  - `leitorSoListaServidoresDosSeusGrupos`: s1 e s2 existem, e o grupo {SEARCH} tem s1 e o leitor. `GET /api/servers`
    como leitor resulta em `$.length()==1`, `$[0].name=="s1"` e `$[0].actions == ["VIEW","SEARCH"]`.
  - `leitorSemGrupoRecebeListaVazia`: `$.length()==0`.
  - `adminListaTodosComTodasAsAcoes`: `$[0].actions == ["VIEW","SEARCH","STREAM","DOWNLOAD"]`.
  - Os testes atuais que listam como leitor passam a pôr o leitor num grupo via `Grants.grant`, ou a listar como admin.
- [ ] **Step 2: Run** `mvn -q test -Dtest=ServerControllerTest`. Expected: os testes novos FAIL.
- [ ] **Step 3: Implement.** Filtre antes de `statusService.statuses(...)`, para não consultar o status de servidores
  invisíveis.
- [ ] **Step 4: Run** `mvn -q test -Dtest=ServerControllerTest`. Expected: PASS.
- [ ] **Step 5: Commit** com a mensagem `feat: lista de servidores filtrada por grupo`.

### Task 4: Endpoints de log exigem acesso e ação

**Files:**
- Modify: `backend/src/main/java/br/isgh/logtomcat/logs/LogProxyController.java` (`json()`, `streamed()` e os cinco
  métodos de rota)
- Test: `backend/src/test/java/br/isgh/logtomcat/logs/LogProxyControllerTest.java`
- Modify (só para conceder acesso no `@BeforeEach`): `LogProxyBusyTest`, `LogProxyIdleTest`, `LogProxyRevocationTest`,
  `LogProxyShutdownTest`, `LogProxyStarvationTest`, `audit/AuditControllerTest`, em
  `backend/src/test/java/br/isgh/logtomcat/`

**Interfaces:**
- Consumes: `ServerAccessService.forUser`, `UserAccess.canSee/can`.
- Produces: `json(...)` e `streamed(...)` recebem um `ServerAction required`, com o mapeamento LIST/TAIL→VIEW,
  search→SEARCH, stream→STREAM, download→DOWNLOAD. A checagem fica logo depois de `findById` e antes de
  `audit.record`.
  - Sem `canSee`: o mesmo caminho do servidor inexistente.
  - Sem `can`: `error(HttpStatus.FORBIDDEN, "FORBIDDEN_ACTION")`, ou `failed(kind, req, HttpStatus.FORBIDDEN, "FORBIDDEN_ACTION")`
    no stream e no download.

- [ ] **Step 1: Write the failing tests** em `LogProxyControllerTest`, um caso por endpoint (parametrizado à vontade):
  - `semAcessoAoServidorResponde404ESemAuditoria`: o leitor não está em grupo com o servidor. LIST, tail, search e
    download respondem 404 com `$.error=="NOT_FOUND"`. Stream responde 200 com corpo
    `event: error\ndata: {"error":"NOT_FOUND"}`. Ao final, `auditRepository.count()==0` e o `FakeAgent` não recebeu
    nenhuma requisição.
  - `comAcessoSemAcaoResponde403ESemAuditoria`: o grupo só tem VIEW (ações vazias) e contém o servidor. Search e
    download respondem 403 com `$.error=="FORBIDDEN_ACTION"`. Stream recebe o evento SSE `FORBIDDEN_ACTION`.
    `auditRepository.count()==0`.
  - `comVIEWListaETailPassam`: o mesmo grupo só com VIEW. LIST e tail respondem 200.
  - `adminAcessaSemGrupo`: search como admin responde 200.
- [ ] **Step 2: Run** `mvn -q test -Dtest=LogProxyControllerTest`. Expected: os testes novos FAIL.
- [ ] **Step 3: Implement** a checagem em `json()` e `streamed()`.
- [ ] **Step 4: Ajuste os testes existentes** que leem logs como LEITOR. No `@BeforeEach`, acrescente
  `Grants.grant(groups, "todos", ServerAction.GRANTABLE, List.of(server), List.of(leitor...))` e inclua
  `groups.deleteAll()` antes dos outros `deleteAll()`.
- [ ] **Step 5: Run** `mvn -q test`. Expected: tudo PASS.
- [ ] **Step 6: Commit** com a mensagem `feat: endpoints de log exigem acesso e ação do grupo`.

### Task 5: Revogação por servidor nas conexões abertas

**Files:**
- Create: `backend/src/main/java/br/isgh/logtomcat/group/GroupAccessChangedEvent.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/server/ServerDeletedEvent.java`
- Modify: `backend/src/main/java/br/isgh/logtomcat/logs/OpenStreams.java` (`Upstream`, `register`, os novos listeners)
- Modify: `backend/src/main/java/br/isgh/logtomcat/logs/LogProxyController.java` (a chamada de `register`)
- Modify: `backend/src/main/java/br/isgh/logtomcat/server/ServerController.java:97-105` (publica o evento no `delete`)
- Test: `backend/src/test/java/br/isgh/logtomcat/logs/LogProxyRevocationTest.java`

**Interfaces:**
- Consumes: `ServerAccessService.forUser`, `UserAccess.can`.
- Produces:
  - `record GroupAccessChangedEvent(Set<String> usernames)`.
  - `record ServerDeletedEvent(Long serverId)`.
  - `OpenStreams.register(InputStream in, String username, long serverId, ServerAction action)`. O stream registra
    `STREAM`; o download registra `DOWNLOAD`.
  - `OpenStreams.closeServer(long serverId)`.
  - Listener do evento de grupo: `@TransactionalEventListener(fallbackExecution = true) void onGroupAccessChanged(GroupAccessChangedEvent e)`.
    Para cada username do evento, chama `forUser` uma vez e fecha as conexões dele em que `!access.can(serverId, action)`.
  - Listener `@EventListener void onServerDeleted(ServerDeletedEvent e)`, que chama `closeServer`.
  - `ServerController.delete` publica `ServerDeletedEvent` depois de `deleteById`.

- [ ] **Step 1: Write the failing tests** em `LogProxyRevocationTest`. Nesta task os grupos são montados e alterados
  direto pelo repositório, e o teste publica o evento via `ApplicationEventPublisher`:
  - `sairDoGrupoFechaSoStreamDaqueleServidor`: joao tem dois streams abertos, em s1 (grupo g1) e em s2 (grupo g2). O
    teste remove joao de g1 e publica `GroupAccessChangedEvent(Set.of("joao"))`. O stream de s1 termina em até 5 s, e o
    de s2 continua recebendo.
  - `grupoPerdeSTREAMFechaStream`.
  - `servidorEmOutroGrupoMantemStream` (Review Focus 4): s1 está em g1 e em g2, e joao, que está nos dois, sai de g1. O
    stream continua aberto.
  - `excluirServidorFechaConexoesDeTodos`: joao e maria têm streams em s1. `DELETE /api/servers/{s1}` como admin
    encerra os dois.
- [ ] **Step 2: Run** `mvn -q test -Dtest=LogProxyRevocationTest`. Expected: os testes novos FAIL.
- [ ] **Step 3: Implement.** Os listeners de `UserAccessChangedEvent` e de encerramento do contexto continuam como
  estão.
- [ ] **Step 4: Run** `mvn -q test`. Expected: tudo PASS.
- [ ] **Step 5: Commit** com a mensagem `feat: revoga conexões abertas por servidor ao mudar grupos`.

### Task 6: API de grupos com auditoria administrativa

**Files:**
- Create: `backend/src/main/java/br/isgh/logtomcat/audit/AdminAuditService.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/group/GroupService.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/group/GroupController.java`
- Modify: `backend/src/main/java/br/isgh/logtomcat/audit/AuditController.java` (rota nova)
- Modify: `backend/src/main/java/br/isgh/logtomcat/security/SecurityConfig.java:68-74` (`/api/groups/**` só ADMIN)
- Test: `backend/src/test/java/br/isgh/logtomcat/group/GroupControllerTest.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/audit/AuditControllerTest.java`

**Interfaces:**
- Consumes: Task 1, `GroupAccessChangedEvent` (Task 5).
- Produces:
  - `AdminAuditService.record(String actor, String action, String targetType, String targetName, String details)`.
    Grava em UTC, como o `AuditService`, e corta `details` em 1000 caracteres. Constantes: `GROUP`, `GROUP_CREATED`,
    `GROUP_DELETED`, `GROUP_RENAMED`, `GROUP_ACTION_ADDED`, `GROUP_ACTION_REMOVED`, `GROUP_SERVER_ADDED`,
    `GROUP_SERVER_REMOVED`, `GROUP_USER_ADDED`, `GROUP_USER_REMOVED`.
  - `GroupController`, em `/api/groups`:
    - `record GroupRequest(@NotBlank @Size(max=100) String name, @Size(max=500) String description, @NotNull Set<ServerAction> actions, @NotNull Set<Long> serverIds, @NotNull Set<Long> userIds)`;
    - `record Ref(Long id, String name)`;
    - `record GroupView(Long id, String name, String description, List<String> actions, List<Ref> servers, List<Ref> users)`.
      Em `users`, o `name` é o username. As listas vêm ordenadas por nome, e `actions` na ordem do enum.
    - Rotas: `GET` (lista por nome), `POST` (201), `PUT /{id}` (200), `DELETE /{id}` (204).
  - Erros:
    - `400 {"error":"VALIDATION"}`, como faz o `ValidationAdvice`;
    - `400 {"error":"INVALID_ACTION"}` quando `actions` contém `VIEW`;
    - `400 {"error":"UNKNOWN_SERVER"}` ou `{"error":"UNKNOWN_USER"}` para ids inexistentes;
    - `409 {"error":"GROUP_NAME_TAKEN"}`;
    - `404` quando o grupo não existe.
  - `GroupService` (`@Transactional`) com `create`, `update(Long id, ...)` e `delete(Long id, String actor)`.
    - Apara o nome (trim). Calcula as diferenças entre o estado anterior e o novo e grava um evento de auditoria por
      diferença.
    - Publica `GroupAccessChangedEvent` com os usuários afetados: os removidos do grupo; todos os membros (antigos ou
      atuais), se algum servidor ou ação foi removido; todos os membros, na exclusão.
    - Não publica nada se ninguém perdeu acesso.
  - `GET /api/audit/admin?actor&page&size` retorna
    `{content:[{at, actor, action, targetType, targetName, details}], totalElements, page, size}`, com a mesma
    paginação e ordenação de `GET /api/audit`.

- [ ] **Step 1: Write the failing tests** em `GroupControllerTest` (MockMvc, com login de admin e de leitor via
  `Http.login`):
  - `leitorNaoAcessaApiDeGrupos`: `GET /api/groups` como leitor responde 403.
  - `criaGrupoEGravaAuditoria`: o POST de `{name:" Infra ", actions:[SEARCH], serverIds:[s1], userIds:[joao]}` responde
    201 com `$.name=="Infra"`. A auditoria fica com `GROUP_CREATED`, `GROUP_ACTION_ADDED` (details `SEARCH`),
    `GROUP_SERVER_ADDED` (details `s1`) e `GROUP_USER_ADDED` (details `joao`), todos com actor `admin` e targetName
    `Infra`.
  - `nomeRepetidoIgnorandoCaixaEEspacos` (Review Focus 2): com "Infra" já cadastrado, POST de `" infra "` responde 409
    `GROUP_NAME_TAKEN`.
  - `idsRepetidosEListasVazias` (Review Focus 3): POST com `serverIds:[s1,s1]` responde 201 com um único servidor e
    gera um único `GROUP_SERVER_ADDED`. POST com listas vazias responde 201.
  - `rejeitaVIEWEIdsInexistentes`: `actions:[VIEW]` responde 400 `INVALID_ACTION`; `serverIds:[999]` responde 400
    `UNKNOWN_SERVER`.
  - `putGeraUmEventoPorDiferenca`: o grupo {SEARCH} com s1 e joao passa por PUT para {STREAM}, com s1 e s2, e com
    maria. Resultado: `GROUP_ACTION_REMOVED SEARCH`, `GROUP_ACTION_ADDED STREAM`, `GROUP_SERVER_ADDED s2`,
    `GROUP_USER_REMOVED joao` e `GROUP_USER_ADDED maria`, e nada para s1.
  - `renomearGravaAntigoENovo`: details `"Infra → Infra2"`.
  - `excluirGravaEventoEApagaVinculos`: DELETE responde 204, grava `GROUP_DELETED`, e `forUser("joao")` fica vazio.
  - `putPublicaEventoComAfetados`: com um `@RecordApplicationEvents`, remover joao gera
    `GroupAccessChangedEvent({"joao"})`, e só adicionar um servidor não gera evento.
- [ ] **Step 2: Write the failing test** em `AuditControllerTest`: `auditoriaAdminPaginaEFiltraPorActor`. Grave três
  eventos com dois actors. `GET /api/audit/admin?actor=admin` responde com `totalElements==2`, o mais recente primeiro.
  Como leitor, responde 403.
- [ ] **Step 3: Run** `mvn -q test -Dtest=GroupControllerTest,AuditControllerTest`. Expected: os testes novos FAIL.
- [ ] **Step 4: Implement** `AdminAuditService`, `GroupService`, `GroupController`, a rota de auditoria e o matcher do
  `SecurityConfig`.
- [ ] **Step 5: Run** `mvn -q test`. Expected: tudo PASS.
- [ ] **Step 6: Commit** com a mensagem `feat: API de grupos com auditoria administrativa`.

### Task 7: Tela de grupos (front)

**Files:**
- Modify: `frontend/src/app/core/models.ts`, `frontend/src/app/core/api.service.ts`
- Modify: `frontend/src/app/admin/admin-errors.ts`
- Create: `frontend/src/app/admin/groups.component.ts`
- Create: `frontend/src/app/admin/groups.component.spec.ts`
- Modify: `frontend/src/app/app.routes.ts` (rota `grupos`), `frontend/src/app/shell.component.ts` (link "Grupos" depois
  de "Usuários")

**Interfaces:**
- Consumes: a API da Task 6, `GET /api/servers` e `GET /api/users`.
- Produces, em `models.ts`:
  - `type ServerAction = 'VIEW' | 'SEARCH' | 'STREAM' | 'DOWNLOAD'`;
  - `ServerSummary` ganha `actions: ServerAction[]`;
  - `interface Ref { id: number; name: string }`;
  - `interface AccessGroup { id: number; name: string; description: string | null; actions: ServerAction[]; servers: Ref[]; users: Ref[] }`;
  - `interface GroupInput { name: string; description?: string; actions: ServerAction[]; serverIds: number[]; userIds: number[] }`.
- Produces, em `api.service.ts`: `listGroups()`, `createGroup(body)`, `updateGroup(id, body)` e `deleteGroup(id)`, em
  `/api/groups`.
- `adminErrorMessage` ganha:
  - `GROUP_NAME_TAKEN`: "Já existe um grupo com esse nome."
  - `INVALID_ACTION`: "Ação inválida."
  - `UNKNOWN_SERVER`: "Um dos servidores não existe mais. Recarregue a página."
  - `UNKNOWN_USER`: "Um dos usuários não existe mais. Recarregue a página."
- Tela: segue `servers.component.ts`, com cabeçalho, botão "Novo grupo", um `mat-card` de formulário e uma tabela.
  - A tabela tem as colunas Nome, Ações (rótulos unidos por " · "), Servidores (quantidade) e Usuários (quantidade).
  - O formulário tem Nome; Descrição; Ações com uma checkbox "Ver (sempre)" desabilitada e marcada, mais Buscar, Ao
    vivo e Baixar; Servidores e Usuários com `mat-select multiple`.
  - Rótulos das ações: `VIEW` é "Ver", `SEARCH` é "Buscar", `STREAM` é "Ao vivo" e `DOWNLOAD` é "Baixar".
  - Quando um ADMIN está selecionado em Usuários, aparece a dica "Administradores já veem todos os servidores."
  - Excluir usa `CONFIRM`, com o texto "Excluir o grupo {nome}? {n} usuário(s) perderão o acesso dado por ele."

- [ ] **Step 1: Write the failing tests** em `groups.component.spec.ts`, no mesmo estilo de `servers.component.spec.ts`:
  - `lista grupos com ações e contagens`: `GET /api/groups` é atendido com um grupo, e a linha mostra
    "Ver · Buscar", "2" e "3".
  - `cria grupo enviando ações, servidores e usuários`: preencha o formulário e salve. O `POST /api/groups` deve ter o
    corpo `{name:'Infra', actions:['SEARCH'], serverIds:[1], userIds:[2]}`, sem `VIEW`.
  - `mostra erro de nome repetido`: o POST responde 409 `GROUP_NAME_TAKEN`, e aparece "Já existe um grupo com esse nome."
  - `avisa quando admin é selecionado`.
  - `excluir pede confirmação e chama DELETE`.
- [ ] **Step 2: Run** `npx ng test --watch=false`. Expected: os testes novos FAIL.
- [ ] **Step 3: Implement** os modelos, a API, as mensagens, o componente, a rota e o link. Ajuste os mocks de
  `ServerSummary` dos specs atuais, acrescentando `actions`.
- [ ] **Step 4: Run** `npx ng test --watch=false`. Expected: PASS.
- [ ] **Step 5: Commit** com a mensagem `feat: tela de grupos de acesso`.

### Task 8: Aba "Administração" na auditoria (front)

**Files:**
- Modify: `frontend/src/app/core/models.ts`, `frontend/src/app/core/api.service.ts`
- Modify: `frontend/src/app/admin/audit.component.ts`
- Test: `frontend/src/app/admin/audit.component.spec.ts`

**Interfaces:**
- Consumes: `GET /api/audit/admin` (Task 6).
- Produces:
  - `interface AdminAuditEvent { at: string; actor: string; action: string; targetType: string; targetName: string; details: string | null }`;
  - `AdminAuditPage`, no formato de `AuditPage`;
  - `adminAudit(f: { actor?: string; page?: number; size?: number }): Observable<AdminAuditPage>`.
- Tela: um `mat-tab-group` com as abas "Visualizações" (o conteúdo atual, sem mudanças) e "Administração".
  - A aba "Administração" tem filtro "Quem fez", uma tabela com Quando, Quem fez, Ação, Grupo e Detalhe, e o mesmo
    paginador traduzido.
  - Rótulos das ações:
    - `GROUP_CREATED`: "Grupo criado"
    - `GROUP_DELETED`: "Grupo excluído"
    - `GROUP_RENAMED`: "Grupo renomeado"
    - `GROUP_ACTION_ADDED`: "Ação concedida"
    - `GROUP_ACTION_REMOVED`: "Ação retirada"
    - `GROUP_SERVER_ADDED`: "Servidor incluído"
    - `GROUP_SERVER_REMOVED`: "Servidor retirado"
    - `GROUP_USER_ADDED`: "Usuário incluído"
    - `GROUP_USER_REMOVED`: "Usuário retirado"
  - No detalhe, as ações aparecem com os rótulos da Task 7 (por exemplo, `SEARCH` vira "Buscar").
  - A aba "Administração" só carrega dados quando é aberta.

- [ ] **Step 1: Write the failing tests:**
  - `aba Administração carrega e traduz ações`: abra a aba. `GET /api/audit/admin?page=0&size=50` é atendido com
    `{action:'GROUP_ACTION_ADDED', details:'SEARCH', ...}`, e a linha mostra "Ação concedida" e "Buscar".
  - `filtra por quem fez`.
- [ ] **Step 2: Run** `npx ng test --watch=false`. Expected: FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npx ng test --watch=false`. Expected: PASS.
- [ ] **Step 5: Commit** com a mensagem `feat: auditoria das mudanças de grupos`.

### Task 9: Visualizador respeita as ações

**Files:**
- Modify: `frontend/src/app/viewer/viewer.component.ts`, `frontend/src/app/viewer/viewer.component.html`
- Test: `frontend/src/app/viewer/viewer.component.spec.ts`

**Interfaces:**
- Consumes: `ServerSummary.actions` (Task 7).
- Produces:
  - `protected readonly can = computed(() => new Set(this.server()?.actions ?? []))`.
  - Os modos aparecem conforme as ações: o toggle "Ao vivo" só com STREAM, "Filtro" só com SEARCH, e "Baixar arquivo"
    só com DOWNLOAD. "Últimas linhas" aparece sempre.
  - Ao selecionar um arquivo ou servidor, quando o modo atual não é permitido, o visualizador cai em `'tail'`. A regra
    estende a que já existe em `selectFile` para arquivos antigos.
  - O estado vazio, quando `servers()` chega vazio:
    - título "Você ainda não tem acesso a nenhum servidor."
    - texto "Peça ao administrador para incluí-lo em um grupo."
  - `handleError`: um 403 com `err.error?.error === 'FORBIDDEN_ACTION'` mostra "Você não tem mais permissão para esta
    ação." e chama `loadServers()`.
  - `LIVE_ERRORS.FORBIDDEN_ACTION` é a mesma frase, e o encerramento do stream por esse motivo também chama
    `loadServers()`.

- [ ] **Step 1: Write the failing tests.** Os mocks de `SERVERS` ganham `actions`.
  - `sem STREAM abre em Últimas linhas e esconde Ao vivo` (Review Focus 5): o servidor tem `actions:['VIEW']`. Ao
    escolhê-lo, o front pede `/files` e depois `tail` (`expectTail`). Não é criada nenhuma `FakeEventSource`, e não há
    toggle "Ao vivo" nem link "Baixar arquivo" na tela.
  - `sem SEARCH esconde Filtro`.
  - `com todas as ações mostra tudo` (o comportamento atual).
  - `lista vazia mostra estado sem acesso`: `/api/servers` é atendido com `[]`, e o texto "Você ainda não tem acesso a
    nenhum servidor." aparece.
  - `403 FORBIDDEN_ACTION mostra mensagem e recarrega servidores`: a busca responde 403 com
    `{error:'FORBIDDEN_ACTION'}`. A mensagem aparece e há um novo `GET /api/servers`.
- [ ] **Step 2: Run** `npx ng test --watch=false`. Expected: os testes novos FAIL.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run** `npx ng test --watch=false`. Expected: PASS.
- [ ] **Step 5: Commit** com a mensagem `feat: visualizador respeita as ações do grupo`.

### Task 10: Documentação e verificação final

**Files:**
- Modify: `README.md` (nova seção "Grupos e permissões", depois de "Cadastrando servidores")
- Modify: `docs/superpowers/specs/2026-12-18-painel-logs-tomcat-design.md:34-36,161` (marca os itens como substituídos
  pelo spec de 2026-12-19)

- [ ] **Step 1: Write the README section.** Ela explica:
  - grupos dão acesso a servidores e ações;
  - o ADMIN vê tudo;
  - LEITOR sem grupo não vê nada;
  - **aviso de atualização:** depois do deploy desta versão, os leitores atuais ficam sem acesso até o admin criar os
    grupos.
- [ ] **Step 2: Mark the old spec.** Acrescente "(substituído por 2026-12-19-acesso-servidores-por-grupo-design.md)"
  nas linhas citadas.
- [ ] **Step 3: Run** `cd backend && mvn -q test` e `cd frontend && npx ng test --watch=false && npx ng build`.
  Expected: tudo PASS, e o build sem erros.
- [ ] **Step 4: Commit** com a mensagem `docs: grupos de acesso no README`.
