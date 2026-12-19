# Troca obrigatória de senha no próximo login

Data: 2026-12-19.

## 1. Intenção

Quando o administrador cria um usuário ou redefine a senha de alguém, ele pode marcar "Obrigar troca de senha no
próximo login". O usuário marcado entra no sistema, mas só consegue trocar a senha (ou sair) até fazer a troca.

Além disso, qualquer usuário logado pode trocar a própria senha quando quiser, pelo link "Trocar senha" no cabeçalho.

- **Fora do escopo:** desativar usuário (já existe); ação avulsa na lista para marcar alguém; auditoria da troca;
  política de senha além do mínimo atual de 8 caracteres.
- **Seria uma falha:** o usuário marcado conseguir usar qualquer parte da API antes de trocar, mesmo chamando a API
  direto.

## 2. Abordagens

- **A) Entra e fica preso na tela de troca (escolhida).** O login funciona, o backend barra toda a API menos `me`,
  `logout` e a troca de senha, e o front leva para a tela de troca. Segue o padrão do `SessionUserFilter`, que já
  relê o usuário a cada requisição, e também alcança quem já estava logado quando foi marcado.
- **B) O login recusa e pede a nova senha na própria tela de login.** Nunca existe sessão sem a troca, mas a tela de
  login fica mais complexa e não alcança quem já está logado. Não escolhida.
- **Bloquear só no front:** descartada, a API ficaria aberta para chamadas diretas.

## 3. Design

**Dados.** Migração `V6`: `app_user.must_change_password boolean not null default false`. `AppUser` ganha o campo.

**Administração (decidido):**
- `CreateRequest` e `PasswordRequest` ganham `mustChangePassword: boolean`, opcional, falso quando ausente.
- Na tela de Usuários, a criação ganha o checkbox "Obrigar troca de senha no próximo login", desmarcado.
- A redefinição de senha deixa de usar `prompt()` e passa a usar um pequeno diálogo com a nova senha e o mesmo
  checkbox, desmarcado. *(Minha decisão: `prompt()` não comporta um checkbox.)*
- Redefinir sem marcar o checkbox limpa a marca, se houver. *(Minha decisão: a senha que o admin acabou de definir
  passa a ser a valendo.)*
- `UserView` ganha `mustChangePassword`. A lista mostra a marca "Troca pendente" ao lado do nome. *(Minha decisão.)*

**Bloqueio no backend:**
- No `SessionUserFilter`, depois das checagens atuais: se o usuário tem `mustChangePassword`, toda requisição fora de
  `GET /api/auth/me`, `POST /api/auth/logout` e `POST /api/auth/password` recebe 403 `{"error":"PASSWORD_CHANGE_REQUIRED"}`.
  A sessão não é invalidada.
- `UserInfo` (login e `me`) ganha `mustChangePassword`.

**Troca pelo próprio usuário:**
- `POST /api/auth/password` com `{ currentPassword, newPassword }`, `newPassword` com 8 a 72 caracteres.
- Erros: 400 `INVALID_CURRENT_PASSWORD` se a senha atual não confere; 400 `SAME_PASSWORD` se a nova é igual à atual.
  *(Minha decisão: sem isso, o usuário "troca" pela mesma senha e a obrigação perde o sentido.)*
- Sucesso: grava o hash, limpa a marca, responde 204. A sessão atual continua.
- O endpoint vale para qualquer usuário logado, marcado ou não. É usado tanto na troca obrigatória quanto na troca
  voluntária.

**Front:**
- Rota `/trocar-senha`, fora do shell, como o login. Campos: senha atual, nova senha, confirmação.
- A mesma tela atende os dois casos:
  - **Obrigatória** (usuário marcado): texto "Defina uma nova senha para continuar." e botão "Sair".
  - **Voluntária** (não marcado): texto "Escolha uma nova senha." e botão "Cancelar", que volta para a página de onde
    a pessoa veio (o link passa a URL atual em `?voltar=`; sem ela, ou se não começar com `/`, volta para `/`).
- O cabeçalho do shell ganha o link "Trocar senha", ao lado do nome e de "Sair", para todos os usuários.
- `authGuard`: usuário com `mustChangePassword` vai para `/trocar-senha`. A rota `/trocar-senha` aceita qualquer
  usuário logado; sem sessão, vai para `/login`.
- O interceptor trata 403 `PASSWORD_CHANGE_REQUIRED` levando para `/trocar-senha` (cobre quem foi marcado com a sessão
  aberta).
- Depois de trocar, atualiza o usuário (`me`) e vai para `/`.

## 4. Fica com quem implementar

Textos exatos das mensagens de erro, layout do diálogo e da tela de troca (seguindo o estilo da tela de login), e
os testes de cada parte.
