# Acesso aos servidores por grupo — design

> Evoluído por 2026-12-19-perfis-e-acesso-direto-design.md (perfis, Administrador como perfil, acesso direto). ADMIN/LEITOR dão lugar a perfis e os servidores ganham acesso direto.

Data: 2026-12-19
Substitui os não-objetivos "Permissões por servidor ou grupo" e "Todos os leitores veem todos os servidores" de
`2026-12-18-painel-logs-tomcat-design.md`.

## 1. Intenção

Hoje qualquer usuário logado (ADMIN ou LEITOR) lista, lê, busca, acompanha ao vivo e baixa logs de **todos** os
servidores. Queremos que o acesso de leitores seja concedido **por grupos**, por três motivos:

- **Separar equipes**: cada equipe (sistemas, infra, fornecedor) vê só os servidores dos seus sistemas.
- **Controle formal (auditoria/compliance)**: dá para saber quem tem acesso a quê e quem concedeu ou revogou, e quando.
- **Organização da tela**: o leitor vê só o que lhe interessa.

## 2. Objetivos

- O admin cadastra **grupos**. Cada grupo tem nome, descrição opcional, **ações permitidas**, **servidores** e
  **usuários**.
- Um usuário pode estar em vários grupos, e um servidor pode estar em vários grupos.
- Ações:
  - **Ver**: listar arquivos e ler o final do log (LIST e TAIL). Vem sempre junto com o acesso ao servidor.
  - **Buscar**, **Ao vivo** e **Baixar**: ligam e desligam independentemente, por grupo. Valem igualmente para todos os
    servidores do grupo.
- **A permissão efetiva é a soma dos grupos.** Para cada par usuário e servidor, as ações liberadas são a união das
  ações de todos os grupos do usuário que contêm aquele servidor.
- **O ADMIN vê tudo e pode tudo**, sem depender de grupos.
- **LEITOR sem grupo não vê nenhum servidor.** Servidor que não está em nenhum grupo fica visível só para o admin.
- **A regra vale no backend**: na lista de servidores e em todos os endpoints de log. A tela só reflete a regra,
  escondendo o que a pessoa não pode usar.
- **Revogar tem efeito imediato**, inclusive em transmissões ao vivo e downloads em andamento.
- **Todas as mudanças de grupo são auditadas**: quem fez, quando, o quê e em qual grupo.

## 3. Não-objetivos

- Permissões que variam por servidor dentro do mesmo grupo. Quem precisar de ações diferentes cria outro grupo.
- Grupos vindos de AD/LDAP. Os grupos são locais.
- Restringir o ADMIN por grupo, ou criar um papel de "admin de grupo" que gerencia só os próprios grupos.
- Permissão por arquivo de log.
- Auditar as outras mudanças do admin (CRUD de usuários e de servidores). Isso fica para depois. O modelo da
  auditoria administrativa (seção 6.5) já comporta essas mudanças.

## 4. Anti-objetivos (falharia mesmo "funcionando")

- Um leitor consegue acessar um servidor ou uma ação fora dos seus grupos chamando a API direto, mesmo que a tela
  esconda os botões.
- Um servidor recém-cadastrado aparece para todos os leitores sem que o admin tenha posto o servidor num grupo.
- Um leitor tirado de um grupo continua com uma transmissão ao vivo aberta daquele servidor.
- Uma mudança de grupo não deixa rastro na auditoria.

## 5. Abordagens consideradas

- **A. Serviço de acesso chamado nos controllers (escolhida).** Um `ServerAccessService` calcula as ações de cada par
  usuário e servidor. `ServerController.list()` filtra com ele. `LogProxyController.json()`/`streamed()`, por onde já
  passam os cinco endpoints de log, fazem a checagem logo depois do `findById`. Segue o padrão do código e deixa a
  regra num lugar só, fácil de testar.
- **B. `@PreAuthorize` com um `PermissionEvaluator` próprio.** É o jeito "oficial" do Spring, mas traz mais
  configuração e indireção. Ainda exigiria um serviço à parte para filtrar a lista e informar as ações para a tela, ou
  seja, a regra em dois lugares. Descartada.
- **Como guardar as ações:** numa tabela de ações por grupo, em vez de colunas booleanas. Uma ação nova vira uma linha,
  sem migração de coluna, e na auditoria o registro fica claro ("grupo X ganhou DOWNLOAD").

## 6. Design

### 6.1 Dados (migração `V2__grupos.sql`)

```
access_group        (id identity pk, name varchar(100) not null unique, description varchar(500))
access_group_action (group_id fk -> access_group on delete cascade, action varchar(20) not null,
                     primary key (group_id, action))      -- SEARCH | STREAM | DOWNLOAD
access_group_server (group_id fk -> access_group on delete cascade,
                     server_id fk -> server on delete cascade, primary key (group_id, server_id))
access_group_user   (group_id fk -> access_group on delete cascade,
                     user_id fk -> app_user on delete cascade, primary key (group_id, user_id))
admin_audit_event   (id identity pk, at timestamp not null, actor varchar(100) not null,
                     action varchar(40) not null, target_type varchar(20) not null,
                     target_name varchar(100) not null, details varchar(1000))
index on admin_audit_event(at desc)
```

- A migração **não** cria grupos. Depois do deploy, os leitores atuais ficam sem acesso até o admin montar os grupos.
  Essa foi uma decisão explícita. As notas de deploy precisam avisar isso.
- "Ver" (VIEW) não é guardado: o acesso ao servidor já o implica. O enum de ações no código é
  `VIEW, SEARCH, STREAM, DOWNLOAD`, mas só as três últimas podem ser gravadas.
- O nome `access_group` evita `group`, que é palavra reservada no SQL.

### 6.2 Regra de acesso (`ServerAccessService`)

- `Set<ServerAction> actions(user, serverId)`:
  - ADMIN: todas as ações.
  - LEITOR: vazio se nenhum grupo seu contém o servidor; senão VIEW mais a união das ações desses grupos.
- `Map<Long, Set<ServerAction>> visibleServers(user)`: o mesmo cálculo, para a lista, numa consulta só (sem N+1).
- O cálculo é feito a cada requisição, sem cache. O `SessionUserFilter` já consulta o banco a cada requisição, e o
  volume é pequeno. Assim nenhum cache precisa ser invalidado quando um grupo muda.

### 6.3 Onde a regra é aplicada

- **`GET /api/servers`**: retorna só os servidores visíveis. Cada item ganha
  `actions: ('VIEW'|'SEARCH'|'STREAM'|'DOWNLOAD')[]`.
- **`LogProxyController.json()`/`streamed()`**, logo depois do `findById` e **antes** de `audit.record(...)`:
  - **Sem acesso ao servidor**: a mesma resposta de servidor inexistente (404 `NOT_FOUND`; no stream, evento SSE
    `NOT_FOUND`). O leitor não consegue descobrir que o servidor existe.
  - **Com acesso, sem a ação**: 403 com `{"error":"FORBIDDEN_ACTION"}`. No stream, que é SSE e sempre responde 200, vai
    um evento `error` com `FORBIDDEN_ACTION`.
  - Correspondência entre endpoint e ação: LIST e TAIL exigem VIEW, `search` exige SEARCH, `stream` exige STREAM e
    `download` exige DOWNLOAD.
  - **Tentativas negadas não entram na auditoria de visualização.** A auditoria continua registrando só o que foi
    efetivamente acessado. (Decisão minha: registrar negações encheria a auditoria de ruído e exigiria outro campo de
    resultado.)
- **Outros `GET /api/servers/**`** que não sejam de log, se existirem, seguem a mesma regra de visibilidade. Rotas que
  não são GET continuam só para ADMIN, como hoje.

### 6.4 Revogação imediata

- O `OpenStreams.Upstream` passa a guardar `serverId` e a ação (STREAM ou DOWNLOAD), além do username.
- Um novo evento, `GroupAccessChangedEvent(Set<String> usernames)`, é publicado depois do commit de qualquer mudança
  que possa tirar acesso. Os usuários afetados são:
  - os membros do grupo, quando ele perde um servidor ou uma ação, ou é excluído;
  - o usuário removido do grupo.
- Ao receber o evento, `OpenStreams` revê cada conexão aberta desses usuários com `ServerAccessService.actions(...)` e
  fecha as que perderam o servidor ou a ação. As demais continuam.
- O `UserAccessChangedEvent` atual (rebaixamento, desativação, troca de senha) continua fechando todas as conexões do
  usuário.
- Excluir um servidor apaga seus vínculos com grupos em cascata. Hoje `ServerController.delete` não fecha as conexões
  abertas. Como `Upstream` passa a saber o `serverId`, a exclusão também fecha as conexões abertas daquele servidor, de
  todos os usuários. (Decisão minha.)

### 6.5 Auditoria administrativa

- Tabela `admin_audit_event` (seção 6.1). Um `AdminAuditService.record(actor, action, targetType, targetName,
  details)` é gravado na mesma transação da mudança.
- Ações registradas nesta entrega, todas com `target_type = GROUP` e `target_name` = nome do grupo:
  - `GROUP_CREATED` e `GROUP_DELETED`;
  - `GROUP_RENAMED`, com `details` "antigo → novo";
  - `GROUP_ACTION_ADDED` e `GROUP_ACTION_REMOVED` (`details` = ação);
  - `GROUP_SERVER_ADDED` e `GROUP_SERVER_REMOVED` (`details` = nome do servidor);
  - `GROUP_USER_ADDED` e `GROUP_USER_REMOVED` (`details` = username).
- Uma edição salva de uma vez gera um evento para cada diferença. Exemplo: adicionar dois servidores gera dois
  `GROUP_SERVER_ADDED`.
- Os nomes são gravados como texto, não como chave estrangeira, para que o registro sobreviva à exclusão do grupo, do
  servidor ou do usuário.
- `GET /api/audit/admin?actor&page&size` é só para ADMIN, coberto pelo matcher `/api/audit/**` que já existe.

### 6.6 API de grupos (ADMIN, `/api/groups/**`)

- `GET /api/groups`: lista com id, nome, descrição, ações, servidores (id e nome) e usuários (id e username).
- `POST /api/groups` com `{name, description?, actions[], serverIds[], userIds[]}`.
- `PUT /api/groups/{id}`: mesmo corpo. Substitui tudo, e o backend calcula as diferenças para a auditoria e para a
  revogação.
- `DELETE /api/groups/{id}`.
- Validação:
  - o nome é obrigatório e único, e um nome repetido retorna 409;
  - `actions` só aceita SEARCH, STREAM e DOWNLOAD;
  - ids de servidor ou usuário inexistentes retornam 400.
- Usuários ADMIN podem ser postos em grupos, mas isso não muda nada para eles. A tela mostra um aviso discreto nesse
  caso.

### 6.7 Telas

**Admin → Grupos** (`/admin/grupos`, protegida pelo `adminGuard`, com link no menu admin):

```
Grupos                                              [+ Novo grupo]
┌───────────────┬────────────────────────┬──────────┬──────────┐
│ Nome          │ Ações                  │ Servid.  │ Usuários │
├───────────────┼────────────────────────┼──────────┼──────────┤
│ Fornecedor X  │ Ver · Buscar           │ 2        │ 3        │  ✎ 🗑
│ Infra         │ Ver · Buscar · Ao vivo │ 12       │ 4        │  ✎ 🗑
│               │ · Baixar               │          │          │
└───────────────┴────────────────────────┴──────────┴──────────┘

Editar grupo
  Nome       [Fornecedor X        ]
  Descrição  [Equipe do sistema X ]
  Ações      [x] Ver (sempre)  [x] Buscar  [ ] Ao vivo  [ ] Baixar
  Servidores [ A  ×][ B  ×][ adicionar…      ]
  Usuários   [ joao ×][ maria ×][ adicionar… ]
                                     [Cancelar] [Salvar]
```

- A exclusão pede confirmação, dizendo quantos usuários vão perder acesso.

**Admin → Auditoria**: ganha uma segunda aba, **Administração**, com data, quem fez, ação (em português), grupo e
detalhe. Tem filtro por quem fez e o mesmo paginador traduzido da aba atual.

**Visualizador**:

- Os botões de Buscar, Ao vivo e Baixar ficam escondidos quando o servidor selecionado não tem a ação.
- O leitor sem nenhum servidor vê um estado vazio: "Você ainda não tem acesso a nenhum servidor. Peça ao administrador
  para incluí-lo em um grupo."
- Se o backend responder `FORBIDDEN_ACTION`, por exemplo porque a permissão foi revogada com a tela aberta, aparece uma
  mensagem e a lista de servidores é recarregada. Isso vale para a busca e para o ao vivo.
- O download continua sendo um link direto (`<a download>`), que transmite o arquivo sem passar pela memória da página.
  Se a permissão de baixar for revogada com a tela aberta, quem mostra o 403 é o gerenciador de downloads do navegador,
  e o app não fica sabendo. A limitação foi aceita: o botão some na próxima vez que a lista for recarregada. (Decisão
  minha.)
- Uma transmissão ao vivo fechada por revogação aparece como conexão encerrada, como já acontece hoje.

## 7. Restrições

- Mantém a stack atual: Spring Boot 4.2 / Java 25, JPA com `ddl-auto: validate`, Flyway e H2 (modo PostgreSQL) ou
  PostgreSQL.
- O front continua em Angular 21 LTS, com signals e zoneless, sem Signal Forms.
- A migração precisa rodar em H2 e em PostgreSQL. O `FlywayMigrationTest` cobre isso.
- O agente instalado nos Tomcats não muda. Toda a regra fica no backend.

## 8. Testes esperados

- `ServerAccessService`: ADMIN; LEITOR sem grupo; um grupo; união de dois grupos com ações diferentes no mesmo
  servidor; servidor fora de grupos.
- `ServerController`: a lista filtrada e o campo `actions`.
- `LogProxyController`, para cada endpoint: sem acesso → 404 (SSE `NOT_FOUND` no stream); sem a ação → 403 (SSE
  `FORBIDDEN_ACTION`); com acesso → passa. Além disso, nenhuma auditoria de visualização é gravada quando o acesso é
  negado.
- Revogação: tirar o usuário do grupo e tirar STREAM do grupo fecham só a conexão afetada, e outra conexão do mesmo
  usuário em outro servidor continua aberta.
- `GroupController`: CRUD, validação, 409 por nome duplicado e os eventos de auditoria gerados por um PUT com várias
  diferenças.
- Front: a tela de grupos, a aba de auditoria administrativa, os botões escondidos e o estado vazio no visualizador.

## 9. Fica a critério de quem implementar

- O nome dos pacotes e das classes, desde que siga o padrão do projeto (por exemplo, um pacote `group`).
- O componente de seleção múltipla na tela de grupos: chips com autocomplete ou uma lista com checkbox.
- A forma exata da consulta de `visibleServers`.
- Os textos das mensagens, em português e no tom das telas atuais.
