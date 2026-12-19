# Administrador inicial permanente e servidor só com grupos

Data: 2026-12-19. Complementa `2026-12-19-perfis-e-acesso-direto-design.md` e retira dele o acesso direto.

## 1. Intenção

- **O usuário criado na instalação é administrador para sempre e não pode ser desativado.** Assim, sempre existe
  pelo menos um administrador que consegue entrar.
- **O servidor recebe apenas grupos.** O acesso direto a usuário ou a perfil sai. Quem precisa de um servidor entra
  num grupo. O grupo continua aceitando usuários e perfis.

O sistema não está em produção, então não há migração de dados.

## 2. Regras do administrador inicial

| Ação no usuário inicial | Resultado |
|---|---|
| Tirar o perfil Administrador | 409 `INITIAL_ADMIN`, para qualquer ator |
| Desativar | 409 `INITIAL_ADMIN`, para qualquer ator |
| Dar ou tirar outros perfis | permitido |
| Redefinir a senha | permitido |

- **Identificação.** É pela coluna `app_user.initial_admin = true`, nunca pelo nome nem por `LOGTOMCAT_ADMIN_USER`.
- **Quem recebe a marca:**
  - o `AdminBootstrap` grava a marca ao criar o usuário;
  - a V4 marca o administrador de menor id, se houver algum. Assim, bancos de desenvolvimento que já existem também
    ganham um usuário inicial.
- **Ordem das checagens em `UserService.update`:** 404 → `UNKNOWN_PROFILE` → `CANNOT_CHANGE_SELF` → `INITIAL_ADMIN`
  → `LAST_ADMIN`.
- **API.** `UserView` ganha `initialAdmin: boolean`.
- **Tela de Usuários.** Na linha do usuário inicial:
  - a marca "Inicial" aparece ao lado do nome;
  - a opção Administrador do seletor de perfis fica desabilitada;
  - o botão de desativar fica desabilitado.
- **Mensagem.** `INITIAL_ADMIN`: "O administrador inicial não pode perder o perfil Administrador nem ser desativado."

## 3. Servidor só com grupos

**Regra de acesso.** É a união de duas fontes:

- os grupos em que o usuário está diretamente;
- os grupos que têm algum perfil do usuário.

O Administrador vê tudo. VIEW continua implícita.

**O que sai:**

- **Banco.** A V4 apaga as tabelas `server_grant_action` e `server_grant`.
- **Backend:**
  - `ServerGrant` e `ServerGrantRepository`;
  - a parte de atribuições em `ServerAccessAdminService`;
  - `grants` em `CreateRequest`, `UpdateRequest` e `ServerView`;
  - os erros `INVALID_GRANT` e `DUPLICATE_GRANT`;
  - as ações de auditoria `SERVER_GRANT_ADDED`, `SERVER_GRANT_REMOVED` e `SERVER_GRANT_CHANGED`.
- **Frontend:**
  - a seção "Acesso direto" e a coluna "Diretos" da tela de servidores;
  - `ServerGrant` e `GrantInput`;
  - as duas mensagens de erro e os três rótulos de auditoria.

**O que fica:**

- o campo "Grupos" da tela de servidores, com `groupIds`;
- a auditoria `GROUP_SERVER_ADDED` e `GROUP_SERVER_REMOVED`;
- `ServerView.groups`, só para o admin;
- tirar um grupo do servidor continua fechando os streams dos membros diretos e por perfil desse grupo.

## 4. Documentação

- **README.** A seção Perfis ganha o administrador inicial. A seção "Grupos e permissões" passa a ter duas fontes e
  perde o acesso direto.
- **Spec anterior.** O spec de perfis recebe uma nota no topo apontando para este.

## 5. Abordagens

- **Marca no banco (escolhida).** É estável e não depende da configuração.
- **Nome em `LOGTOMCAT_ADMIN_USER`.** Foi descartada porque a variável pode mudar ou ficar vazia depois da instalação.

## 6. Escolhas do executor

- A V4 marca o admin de menor id.
- A marca "Inicial" fica na tela.
- O erro é 409, no mesmo estilo de `LAST_ADMIN`.
- Os rótulos antigos `SERVER_GRANT_*` saem da tela de auditoria, porque não há dados em produção.
