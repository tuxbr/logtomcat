# Perfis de usuário e acesso direto a servidores (design)

> **Nota:** o acesso direto a servidores foi retirado e o usuário inicial passou a ser administrador permanente. Veja
> `2026-12-19-admin-inicial-e-servidor-so-grupos-design.md`.

Data: 2026-12-19
Evolui `2026-12-19-acesso-servidores-por-grupo-design.md`. Os grupos, as ações, a checagem de acesso e a revogação
imediata continuam valendo como estão lá. Este documento diz só o que muda.

## 1. Intenção

Separar os usuários **por função na equipe** (desenvolvedor, testador, analista...) e dar acesso aos servidores por
essa função. Exemplo do pedido: o usuário marcado como desenvolvedor entra, pelo perfil, tanto no grupo de servidores
de desenvolvimento quanto no de homologação. Quem recebe o perfil ganha os acessos, e quem perde o perfil perde os
acessos, sem precisar mexer em cada grupo.

O papel de administrador também vira um perfil, para que vários usuários possam administrar a aplicação.

Às vezes uma pessoa ou um perfil precisa de acesso a um único servidor. Para esses casos, o servidor aceita também
**atribuições diretas** de usuário ou de perfil, sem exigir a criação de um grupo.

O sistema ainda não está em produção. Não há dados a converter.

## 2. Objetivos

- **Perfis**: o admin cadastra perfis com nome e descrição opcional. Um usuário pode ter **vários** perfis.
- **Perfil Administrador**:
  - Já vem criado.
  - Quem tem esse perfil administra a aplicação: usuários, perfis, servidores, grupos e auditoria. Vê todos os
    servidores e pode fazer todas as ações. Na prática está incluído em todos os grupos, sem precisar ser posto em
    nenhum.
  - Pode haver vários administradores.
- **Grupos**: além de usuários, recebem **um ou mais perfis**. Todos os usuários com esses perfis são membros do grupo.
- **Servidor**:
  - Pode estar em **vários grupos**, escolhidos também na tela do servidor. Hoje isso só é possível pela tela do
    grupo.
  - Aceita **atribuições diretas** de usuários e de perfis. Cada atribuição tem as próprias ações: Ver (sempre), Buscar,
    Ao vivo e Baixar.
- **A permissão efetiva é a soma de quatro fontes.** Para cada par usuário e servidor, as ações liberadas são a união de:
  1. grupos em que o usuário está diretamente;
  2. grupos que contêm algum perfil do usuário;
  3. atribuições diretas do servidor ao usuário;
  4. atribuições diretas do servidor a algum perfil do usuário.
- **Revogar continua tendo efeito imediato.** As conexões abertas que perderam a permissão são fechadas na hora quando:
  - o usuário perde um perfil;
  - um perfil sai de um grupo;
  - um perfil é excluído;
  - uma atribuição direta é removida ou perde ações;
  - um grupo deixa de conter o servidor, alterado pela tela do servidor ou pela do grupo.
- **Toda mudança de perfil, de vínculo de perfil e de atribuição direta é auditada** na aba "Administração".

## 3. Não-objetivos

- Perfis vindos de AD/LDAP.
- Perfis com poderes administrativos parciais, como um "admin de grupo". Só o Administrador administra.
- Ações diferentes por servidor dentro de um mesmo grupo. Para isso existe a atribuição direta.
- Hierarquia de perfis, em que um perfil herda de outro.
- Converter dados existentes.

## 4. Anti-objetivos (falharia mesmo "funcionando")

- Um usuário recebe poder de administração por um caminho que não seja o perfil Administrador. Exemplo: um perfil
  renomeado para "Administrador".
- A aplicação fica sem nenhum administrador ativo, por exclusão, remoção do perfil ou desativação.
- Um usuário que perdeu um perfil continua com uma transmissão ao vivo aberta de um servidor que só aquele perfil
  liberava.
- Uma atribuição direta concede uma ação que não foi marcada.
- A tela mostra um acesso que o backend nega, ou o backend permite um acesso que a tela não mostra.

## 5. Abordagens consideradas

- **1. Tabelas novas ao lado das atuais (escolhida).** O modelo ganha:
  - um cadastro de perfis e o vínculo usuário↔perfil;
  - o vínculo grupo↔perfil;
  - uma tabela de atribuições diretas por servidor, com as ações de cada uma.

  O `ServerAccessService` soma as quatro fontes. O banco garante a integridade (FKs com `on delete cascade`). A
  checagem e a revogação continuam num ponto só.
- **2. Uma tabela genérica de "quem acessa o quê"** (tipo do sujeito, id, tipo do alvo, id, ações). É flexível, mas o
  banco não garante que os ids existem, e excluir um perfil deixa lixo. Descartada.
- **3. A atribuição direta vira um grupo escondido por servidor.** Reaproveita a regra atual, mas cria grupos
  fantasmas na auditoria, nas contagens e na edição. Descartada.
- **Administrador como perfil (decisão do usuário)** em vez de manter o campo ADMIN/LEITOR separado. Fica uma
  marcação só. O risco é apagar ou renomear o perfil por engano, e isso é coberto pelas proteções da seção 6.2.
- **Ações na atribuição direta: por atribuição (decisão do usuário)**, com as mesmas caixas do grupo. Descartadas:
  liberar todas as ações, que exige um grupo para dar acesso limitado, e liberar só Ver, que exige um grupo para
  qualquer ação.

## 6. Design

### 6.1 Banco (migração V3)

A V3 entra como migração nova, sem alterar V1 e V2: alterar migrações já aplicadas quebra os bancos de
desenvolvimento e de teste existentes (decisão do controlador).

```sql
create table profile (
    id          bigint generated by default as identity primary key,
    name        varchar(100) not null unique,
    description varchar(500),
    system      boolean not null default false   -- true só para Administrador
);

create table user_profile (
    user_id    bigint not null references app_user(id) on delete cascade,
    profile_id bigint not null references profile(id) on delete cascade,
    primary key (user_id, profile_id)
);

create table access_group_profile (
    group_id   bigint not null references access_group(id) on delete cascade,
    profile_id bigint not null references profile(id) on delete cascade,
    primary key (group_id, profile_id)
);

create table server_grant (
    id         bigint generated by default as identity primary key,
    server_id  bigint not null references server(id) on delete cascade,
    user_id    bigint references app_user(id) on delete cascade,
    profile_id bigint references profile(id) on delete cascade,
    constraint ck_server_grant_subject check ((user_id is null) <> (profile_id is null)),
    constraint uq_server_grant_user unique (server_id, user_id),
    constraint uq_server_grant_profile unique (server_id, profile_id)
);

create table server_grant_action (
    grant_id bigint not null references server_grant(id) on delete cascade,
    action   varchar(20) not null,
    primary key (grant_id, action)
);

insert into profile (name, description, system) values ('Administrador', 'Administra a aplicação', true);
insert into user_profile (user_id, profile_id)
    select u.id, p.id from app_user u, profile p where u.role = 'ADMIN' and p.system = true;

alter table app_user drop column role;
```

- O `insert ... select` só mantém os bancos de desenvolvimento e de teste coerentes. Não é uma migração de produção.
- A coluna `role` sai. O enum `Role` deixa de existir no domínio.
- As ações guardadas em `server_grant_action` seguem a mesma regra de `access_group_action`: só SEARCH, STREAM e
  DOWNLOAD. VIEW é implícito.
- Os nomes exatos das tabelas e constraints ficam a critério do builder, contanto que mantenham as garantias acima:
  - unicidade;
  - exatamente um sujeito por atribuição;
  - cascatas.

### 6.2 Perfil Administrador e regras de proteção

- **Como é identificado:** o perfil Administrador é a linha com `system = true`. Ele é reconhecido por essa marca,
  nunca pelo nome.
- **O que não se pode fazer com ele:**
  - excluir o perfil;
  - renomear o perfil (a descrição pode ser editada);
  - colocá-lo num grupo ou numa atribuição direta. Ele já vê tudo, então isso não teria efeito e só confundiria.
- **Pelo menos um administrador ativo.** São recusadas com `409 {"error":"LAST_ADMIN"}` as operações que deixariam
  a aplicação com **zero** usuários ativos com o perfil Administrador:
  - remover o perfil de um usuário;
  - desativar um usuário;
  - excluir um usuário, se existir exclusão.
- **Alterar a si mesmo:** a regra atual `CANNOT_CHANGE_SELF` continua. O próprio usuário não pode tirar o perfil
  Administrador de si nem se desativar.
- **Login e sessão:**
  - O usuário com o perfil Administrador recebe a autoridade `ROLE_ADMIN`. Os demais recebem `ROLE_LEITOR`. Os
    matchers do `SecurityConfig` não mudam.
  - O `SessionUserFilter` passa a comparar a autoridade da sessão com a que o usuário tem **agora**, recalculada pelo
    perfil. Ganhar ou perder o perfil Administrador derruba a sessão, como acontece hoje com a troca de papel.
- **Admin inicial:** o `AdminBootstrap` cria o primeiro usuário já com o perfil Administrador.

### 6.3 Regra de acesso (`ServerAccessService`)

- `forUser(username)`:
  - usuário inexistente ou inativo: `UserAccess.none()`;
  - usuário com o perfil Administrador: `admin = true`;
  - demais usuários: soma das quatro fontes da seção 2, por servidor, com VIEW sempre presente quando há qualquer
    fonte.
- **Consultas:** poucas consultas fixas, sem N+1. Por exemplo:
  - grupos por membro direto ou por perfil (uma consulta);
  - atribuições por usuário ou por perfil do usuário (uma consulta).
- **Interface pública:** `UserAccess` e `forUser` não mudam de assinatura. `LogProxyController`, `ServerController.list`
  e `OpenStreams` continuam funcionando sem alteração de contrato.

### 6.4 Revogação

- **Evento:** o evento atual `GroupAccessChangedEvent(Set<String> usernames)` é reaproveitado. O listener já recalcula
  `forUser` de cada usuário e fecha o que deixou de ser permitido. Isso continua correto com as fontes novas.
- **Usuários afetados por cada mudança**, que entram no evento. Perfis são expandidos para os usuários que os têm,
  lidos **antes** da mudança.

| Mudança | Usuários no evento |
|---|---|
| Usuário perde um perfil | o usuário |
| Perfil sai de um grupo | membros do perfil |
| Perfil excluído | membros do perfil (lidos antes da exclusão) |
| Grupo perde servidor, ação, usuário ou perfil | regra atual, mais os membros dos perfis do grupo |
| Grupo excluído | membros diretos e membros dos perfis |
| Atribuição direta removida, ou com ações retiradas | o usuário dela, ou os membros do perfil dela |
| Servidor sai de um grupo pela tela do servidor | membros diretos e membros dos perfis daquele grupo |

- **O que não publica evento:** ganhar acesso. Isso inclui adicionar perfil, vínculo, atribuição ou ação, e renomear.
- **Perfil Administrador:** ganhar ou perder esse perfil continua usando `UserAccessChangedEvent`, que fecha todas as
  conexões do usuário. A sessão cai pelo `SessionUserFilter`.
- **Janela de abertura:** a re-checagem depois de `register` em `LogProxyController.streamed()`, feita na correção
  final da mudança anterior, cobre também as fontes novas.

### 6.5 Auditoria administrativa

Novas ações em `AdminAuditService`, gravadas no mesmo formato. Rótulos em português para a aba "Administração":

| Ação | Alvo | Detalhe | Rótulo |
|---|---|---|---|
| `PROFILE_CREATED`, `PROFILE_DELETED` | PROFILE (nome) | — | "Perfil criado", "Perfil excluído" |
| `PROFILE_RENAMED` | PROFILE (nome novo) | "Antigo → Novo" | "Perfil renomeado" |
| `USER_PROFILE_ADDED`, `USER_PROFILE_REMOVED` | USER (username) | nome do perfil | "Perfil concedido", "Perfil retirado" |
| `GROUP_PROFILE_ADDED`, `GROUP_PROFILE_REMOVED` | GROUP (nome) | nome do perfil | "Perfil incluído", "Perfil retirado do grupo" |
| `SERVER_GRANT_ADDED`, `SERVER_GRANT_REMOVED` | SERVER (nome) | "usuário joao" ou "perfil Testador", com as ações | "Acesso direto concedido", "Acesso direto retirado" |
| `SERVER_GRANT_CHANGED` | SERVER (nome) | sujeito, mais as ações antes → depois | "Acesso direto alterado" |

- **Vínculo servidor↔grupo pela tela do servidor:** grava os mesmos `GROUP_SERVER_ADDED`/`GROUP_SERVER_REMOVED` que
  já existem, com o grupo como alvo. Assim a auditoria é a mesma qualquer que seja a tela usada.
- **O que fica fora:** criar, desativar ou trocar a senha de um usuário continua sem auditoria administrativa, como no
  não-objetivo da mudança anterior. Os vínculos de perfil do usuário entram, porque mudam acesso.

### 6.6 API

- **Perfis** (`/api/profiles`, só ADMIN):
  - `GET`: lista por nome, com `id`, `name`, `description`, `system` e `userCount`.
  - `POST` responde 201. `PUT /{id}` responde 200. `DELETE /{id}` responde 204.
  - Erros:
    - 409 `PROFILE_NAME_TAKEN`: nome repetido, sem diferenciar maiúsculas e minúsculas, depois do trim;
    - 400 `SYSTEM_PROFILE`: renomear ou excluir o Administrador;
    - 404: perfil inexistente.
- **Usuários** (`/api/users`):
  - O campo `role` sai e entra `profileIds: number[]` no cadastro e na edição.
  - A visão traz `profiles: [{id, name}]` e `admin: boolean`.
  - Erros novos: 409 `LAST_ADMIN`, 400 `UNKNOWN_PROFILE`.
- **Auth** (`/api/auth/me` e login):
  - `role` continua sendo `'ADMIN' | 'LEITOR'`, derivado do perfil, para não mexer no guard nem no `isAdmin` da tela.
  - Ganha `profiles: string[]`.
  - Decisão do controlador: menor mudança no front.
- **Grupos** (`/api/groups`):
  - `GroupRequest` ganha `@NotNull Set<@NotNull Long> profileIds`. `GroupView` ganha `profiles: Ref[]`.
  - Incluir o perfil Administrador responde 400 `SYSTEM_PROFILE`.
  - Erro novo: 400 `UNKNOWN_PROFILE`.
- **Servidores** (`/api/servers`):
  - O cadastro e a edição ganham:
    - `groupIds: number[]`;
    - `grants: [{userId?: number, profileId?: number, actions: ServerAction[]}]`.
  - Cada item de `grants` tem exatamente um sujeito. `actions` não aceita VIEW e pode ser vazio, o que significa só
    Ver.
  - A visão de admin traz `groups: Ref[]` e `grants: [{id, user?: Ref, profile?: Ref, actions}]`.
  - A visão de leitor não ganha esses campos: ela já traz `actions`.
  - Erros:
    - 400 `INVALID_ACTION`, `UNKNOWN_GROUP`, `UNKNOWN_USER` ou `UNKNOWN_PROFILE`;
    - 400 `INVALID_GRANT`: nenhum sujeito, ou os dois sujeitos;
    - 400 `DUPLICATE_GRANT`: o mesmo sujeito duas vezes;
    - 400 `SYSTEM_PROFILE`: o Administrador como sujeito.
  - Para não espalhar a lógica de diferenças e eventos por vários controllers, o cálculo de diferenças, a auditoria e o
    evento ficam num serviço (`ServerAccessAdminService` ou nome equivalente, a critério do builder), no mesmo molde
    do `GroupService`.

### 6.7 Telas

- **Perfis** (nova, menu "Perfis" entre "Usuários" e "Grupos"):
  - Mesmo molde da tela de grupos: cabeçalho, botão "Novo perfil", formulário com Nome e Descrição, e tabela com as
    colunas Nome, Descrição e Usuários (quantidade).
  - O perfil Administrador aparece com a marca "Sistema", sem os botões Excluir e Renomear.
  - Excluir pede confirmação: "Excluir o perfil {nome}? {n} usuário(s) perderão os acessos dados por ele."
- **Usuários:**
  - O seletor ADMIN/LEITOR é trocado por "Perfis", um `mat-select multiple` com o Administrador incluído.
  - A tabela mostra os perfis separados por " · ".
  - O erro `LAST_ADMIN` mostra "É preciso manter pelo menos um administrador ativo."
- **Grupos:**
  - Ganha o campo "Perfis" (`mat-select multiple`, sem o Administrador).
  - Abaixo dele, uma linha fixa informativa: "Administradores já veem todos os servidores."
  - A tabela ganha a coluna Perfis (quantidade).
- **Servidores** (formulário de cadastro e edição):
  - Campo "Grupos" (`mat-select multiple`).
  - Seção "Acesso direto":
    - uma lista de linhas, cada uma com: tipo (Usuário ou Perfil), o seletor do usuário ou perfil, as caixas "Ver
      (sempre)" (desabilitada e marcada), Buscar, Ao vivo e Baixar, e um botão de remover a linha;
    - um botão "Adicionar acesso direto".
  - A tabela de servidores ganha as colunas Grupos (quantidade) e Diretos (quantidade).
- **Auditoria, aba "Administração":** os rótulos novos da seção 6.5. O detalhe das ações usa `ACTION_LABEL`.
- **Visualizador:** sem mudança. Ele já se guia por `ServerSummary.actions`.
- **Mensagens novas** em `adminErrorMessage`:
  - `PROFILE_NAME_TAKEN`: "Já existe um perfil com esse nome."
  - `SYSTEM_PROFILE`: "O perfil Administrador não pode ser alterado dessa forma."
  - `LAST_ADMIN`: "É preciso manter pelo menos um administrador ativo."
  - `UNKNOWN_PROFILE`: "Um dos perfis não existe mais. Recarregue a página."
  - `UNKNOWN_GROUP`: "Um dos grupos não existe mais. Recarregue a página."
  - `INVALID_GRANT`: "Escolha um usuário ou um perfil em cada acesso direto."
  - `DUPLICATE_GRANT`: "O mesmo usuário ou perfil aparece mais de uma vez nos acessos diretos."

### 6.8 Documentação

- **README:**
  - A seção "Grupos e permissões" passa a explicar perfis, grupos com perfis, acesso direto no servidor e a soma das
    quatro fontes.
  - A seção "Perfis" (ADMIN/LEITOR) vira a explicação do perfil Administrador.
- **Spec anterior:** o `2026-12-19-acesso-servidores-por-grupo-design.md` recebe uma nota no topo: "Evoluído por
  2026-12-19-perfis-e-acesso-direto-design.md (perfis, Administrador como perfil, acesso direto)."

## 7. Decisões do controlador (pontos menores)

- **`PUT /api/servers/{id}` substitui tudo.** `groupIds` e `grants` são obrigatórios, como em `GroupRequest`, e o que
  vier substitui o estado atual. Listas vazias são permitidas.
- **Exclusão em cascata audita só o registro principal.** Excluir um perfil grava só `PROFILE_DELETED`. Excluir um
  servidor continua sem auditoria administrativa. Os vínculos que somem junto não geram uma linha cada. Esse é o
  padrão atual: hoje, excluir um servidor não grava `GROUP_SERVER_REMOVED`.
- **A coluna Usuários da tela de Grupos conta só os usuários diretos.** Os perfis têm a própria coluna. É apenas
  exibição.
- **`LAST_ADMIN` sob concorrência.** A checagem de "último administrador ativo" roda na mesma transação que a mudança,
  com bloqueio pessimista: `select ... for update` nos usuários administradores ativos. Assim, dois admins removendo um
  ao outro ao mesmo tempo não deixam a aplicação sem administrador. Para a mesma garantia, o builder pode escolher
  outro mecanismo, contanto que tenha um teste.

## 8. Fica a critério do builder

- Os nomes de classes, tabelas e constraints, mantendo as garantias da seção 6.1.
- Se `profileIds` do usuário entra no `PUT` atual ou num endpoint próprio, contanto que o comportamento seja o mesmo.
- O layout fino da seção "Acesso direto", dentro do molde do formulário atual de servidores.
- As consultas exatas do `ServerAccessService`, sem N+1.
