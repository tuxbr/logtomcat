# Login pelo TOTVS Identity

Data: 2026-12-25.

Marcas usadas: *(decidido)* = definido pelo dono do painel; *(minha decisão)* = proposta de quem escreveu, a conferir.

## 1. Intenção

A tela de login passa a oferecer dois caminhos: entrar com o TOTVS Identity ou com o usuário local, como hoje.
As pessoas usam a conta corporativa, sem mais uma senha para criar e redefinir, e o acesso local continua como reserva
se o Identity estiver fora do ar. *(O motivo é leitura minha, apresentada e não corrigida.)*

**Objetivos**
- Só entra pelo Identity quem pertence a um grupo específico de lá. *(decidido)*
- Quem está no grupo e não tem cadastro é cadastrado sozinho, sem ver nenhum servidor. *(decidido)*
- Quem já tem usuário mantém o mesmo cadastro, com permissões e histórico. *(decidido)*

**Fora do escopo**
- Dar perfis ou grupos do painel a partir dos grupos do Identity.
- Sair do Identity ao sair do painel (logout único).
- Tela para configurar a integração.
- Login pelo Identity nos agentes.

**Seria uma falha**
- Alguém de fora do grupo entrar pelo Identity.
- Alguém assumir a conta de outra pessoa, principalmente a de um administrador.
- Um erro na configuração do Identity impedir o login local.

## 2. Abordagens

- **A) Painel ligado direto ao Identity por SAML, configurado por variáveis na stack (escolhida).** Segue o padrão atual
  de configuração e é o menor trabalho. Trocar o grupo exige atualizar a stack.
- **B) Igual, com tela de admin para configurar.** Muda sem reiniciar, mas é mais uma tela para construir e proteger, e
  um erro nela derruba o login pelo Identity.
- **C) Servidor de login no meio (ex.: Keycloak).** Bom se outros sistemas usarem o mesmo login, mas é mais um serviço
  para manter no ar.

SAML porque é a forma documentada pela TOTVS para aplicativos próprios; não encontramos o Identity documentado como
provedor OpenID Connect.

## 3. Regras

### 3.1 Quem entra

A cada login pelo Identity, nesta ordem:

1. A resposta precisa ser válida (assinatura, emissor, destinatário, validade) e responder a um pedido feito por aquele
   navegador.
2. Precisa trazer um e-mail. Ele é normalizado: sem espaços nas pontas e em minúsculas.
3. A pessoa precisa pertencer ao grupo exigido. Senão, a entrada é recusada e nada é gravado.
4. O painel procura o usuário (3.2) e o cria se não existir.
5. Usuário desativado no painel é recusado, mesmo estando no grupo.

Quem sai do grupo não entra mais pelo Identity a partir do próximo login. Uma sessão aberta continua até a pessoa sair
ou a sessão expirar (8 h sem uso); para cortar na hora, o admin desativa o usuário.

**Limite conhecido:** quem também tem senha local e sai do grupo ainda entra com ela. Para bloquear de vez, o admin
desativa o usuário.

### 3.2 Como o usuário é encontrado

1. **Pelo e-mail** gravado no cadastro.
2. **Pelo login**, sem diferenciar maiúsculas, igual ao texto antes do `@` *(decidido)* ou ao e-mail inteiro. Ao achar,
   grava o e-mail no cadastro; dali em diante vale o passo 1.
3. **Não achou:** cria um usuário novo.

Travas do passo 2 *(minha decisão, pois `admin@qualquer-dominio` cairia no usuário `admin`)*:
- só vale para os domínios de e-mail configurados; sem domínios configurados, o passo 2 não acontece;
- usuário que já tem outro e-mail não é considerado encontrado;
- se o usuário encontrado for administrador, a entrada é recusada com aviso e nada é gravado: o e-mail de
  administradores é preenchido à mão;
- se houver mais de um candidato (ex.: `Maria` e `maria`), também é recusada com aviso;
- usuário encontrado e desativado é recusado, sem gravar o e-mail.

### 3.3 Usuário criado pelo Identity

- Login = e-mail inteiro. *(Minha decisão: o texto antes do `@` poderia repetir entre domínios.)*
- Nome = o que o Identity enviar; na falta, o e-mail. Depois de criado, o Identity não altera mais o nome.
- Sem perfis nem grupos. Pertencer ao grupo do Identity nunca torna alguém administrador; isso é dado no painel.
- Sem senha local: não entra pelo formulário, não vê "Trocar senha", e o admin não vê "Redefinir senha" para ele.
- Se o login já existir, ou passar dos 100 caracteres do campo, a entrada é recusada com aviso. Dois primeiros acessos
  simultâneos da mesma pessoa resultam em um só cadastro.

### 3.4 Troca obrigatória de senha

Vale só para sessões abertas com a senha local. Quem entra pelo Identity não é levado à troca, e a marca permanece para
o próximo login local. *(minha decisão)*

### 3.5 Sair

"Sair" encerra só a sessão do painel. Se a pessoa ainda estiver logada no Identity, o próximo clique no botão entra sem
pedir senha.

## 4. Telas

**Login**

```
  Logs Monitor
  Entrar no painel

  [      Entrar com TOTVS Identity      ]

  ------- ou use um usuário local -------

  Usuário  [_____________________]
  Senha    [_____________________]
  [               Entrar               ]
             Versão 1.0.N
```

Sem a integração configurada, a tela fica como hoje. Avisos ao voltar do Identity:

| Situação | Aviso |
|---|---|
| Fora do grupo | Seu usuário não tem acesso ao painel. |
| Desativado no painel | Seu usuário está desativado. Fale com o administrador do painel. |
| Administrador sem e-mail, login repetido ou já em uso | Não foi possível ligar sua conta a um usuário do painel. Fale com o administrador. |
| Resposta inválida, expirada ou sem e-mail | Não foi possível entrar pelo TOTVS Identity. Tente novamente. |

**Usuários (admin)**
- Coluna "E-mail", editável na linha como o nome, e campo "E-mail" opcional em "Novo usuário".
- A busca também procura por e-mail.
- Etiqueta "Identity" em quem não tem senha local.
- O e-mail é único. Quem não tem senha local não pode ficar sem e-mail.

**Novidades:** o modal pós-login também abre para quem entra pelo Identity.

## 5. Como funciona

**Dados (`V15`)**
- `app_user.email varchar(254)`, nulo permitido, único, sempre gravado em minúsculas.
- `app_user.password_hash` passa a aceitar nulo; nulo = sem senha local.

**Configuração**

| Variável | Descrição |
|---|---|
| `LOGSMONITOR_IDENTITY_METADATA` | Arquivo de metadados do IdP, baixado no aplicativo do Identity, em base64. |
| `LOGSMONITOR_IDENTITY_BASE_URL` | Endereço do painel no navegador, sem barra no fim. |
| `LOGSMONITOR_IDENTITY_GROUP` | Grupo exigido: nome ou id, comparação exata. |
| `LOGSMONITOR_IDENTITY_EMAIL_DOMAINS` | Opcional. Domínios, separados por vírgula, para a busca pelo login. |
| `LOGSMONITOR_IDENTITY_EMAIL_ATTRIBUTE` | Opcional. Atributo do e-mail; padrão: o identificador (NameID). |
| `LOGSMONITOR_IDENTITY_GROUP_ATTRIBUTES` | Opcional. Atributos dos grupos; padrão: `Groupname,GroupId`. |

As três primeiras são obrigatórias juntas. Com nenhuma, a integração fica desligada. Com só parte delas, ou com
metadados inválidos, o painel sobe normalmente, sem o botão, e registra um erro claro no log.

**Endereços**
- `GET /api/auth/options`, público: `{"identity": true|false}`.
- `GET /api/auth/identity/start`: leva ao Identity.
- `POST /api/auth/identity/acs`: recebe a volta. Único endereço novo sem CSRF; a proteção é a própria resposta assinada,
  ligada ao pedido.
- `GET /api/auth/identity/metadata`: metadados do painel; esta URL é também o Entity ID.

Ficam sob `/api` para não cair nas rotas do Angular.

**Volta do Identity.** O cookie de sessão é `SameSite=Lax`, então o navegador não o envia no POST vindo de outro site, e
o pedido original, guardado na sessão, não seria achado. Na primeira chegada, o painel responde com uma página mínima que
reenvia o mesmo formulário a partir dele próprio, desta vez com o cookie. *(Minha decisão: mantém o cookie como está e
a ligação entre pedido e navegador; `SameSite=None` enfraqueceria a sessão toda, e guardar o pedido fora da sessão
permitiria logar a vítima na conta do atacante.)* O reenvio ocorre uma única vez, e os valores são escapados no HTML.

**Entrada pelo portal do Identity.** Clicar no ícone do painel no portal gera uma resposta sem pedido. O painel não a
aceita como login: recomeça pelo `start`, uma única vez, e a pessoa entra sem redigitar a senha.

**Sessão.** Depois das regras da seção 3, a sessão é igual à local: mesmo nome de usuário e mesma autoridade, com id de
sessão e CSRF renovados. Assim, filtros, permissões, auditoria e encerramento de streams não mudam. A sessão guarda
também a origem do login, usada em 3.4. No sucesso, volta para `/` com um sinal que o front consome e remove da URL (para
abrir as novidades); na recusa, para `/login` com o código do aviso.

**API existente**
- `UserInfo` ganha `hasPassword`; `mustChangePassword` só é verdadeiro em sessão local.
- `UserView` ganha `email` e `hasPassword`; criação e edição aceitam `email` (na edição, ausente = não muda, vazio =
  limpa).
- Erros novos: 409 `EMAIL_TAKEN`; 409 `EMAIL_REQUIRED`; 409 `NO_LOCAL_PASSWORD`, ao trocar ou redefinir a senha de quem
  não tem.
- No login local, usuário sem senha recebe o mesmo `INVALID_CREDENTIALS` de sempre.

**Auditoria (aba Administração):** usuário criado pelo Identity, e-mail ligado pelo login e e-mail alterado pelo admin.

**Log.** Em recusas, registra o motivo e os nomes dos atributos recebidos, nunca a resposta completa.

**Dependência.** O suporte SAML do Spring Security usa o OpenSAML 5, publicado só no repositório Maven do Shibboleth
(`https://build.shibboleth.net/maven/releases/`). Ele entra no `pom.xml`, e a máquina de build precisa alcançá-lo.

## 6. No TOTVS Identity

Feito por um administrador do Identity e documentado no README:
1. Criar um aplicativo "Padrão" com SAML na aba "Entrar".
2. URL do consumidor de asserções e destinatário: `<painel>/api/auth/identity/acs`. Público e emissor SP:
   `<painel>/api/auth/identity/metadata`.
3. Manter a resposta ou a asserção assinada.
4. Ligar "Enviar grupos pelo SAMLResponse".
5. Liberar o aplicativo para o grupo e baixar os metadados do IdP.

## 7. A confirmar com o Identity real

A documentação não esclarece estes pontos. O primeiro passo da implantação é um login de teste para conferi-los:
- nomes dos atributos de grupo e formato quando há vários (os nomes são ajustáveis por variável);
- se o identificador enviado é o e-mail;
- se a resposta informa a qual pedido responde (`InResponseTo`). O painel exige isso; se o Identity não enviar, a regra
  precisa ser rediscutida, não afrouxada em silêncio;
- se o Identity aceita um painel em `http://`. HTTPS é o recomendado, pois a resposta do login passa pela rede.

## 8. Testes

Um IdP falso nos testes, com chave própria, gera respostas assinadas. Cobrir:
- cada regra e trava da seção 3, com atenção a administrador, domínio fora da lista e e-mail já ligado;
- resposta sem assinatura, com assinatura de outra chave, expirada, para outro destinatário, repetida e sem pedido;
- reenvio único na volta e escape dos valores;
- painel sem configuração, com configuração parcial e com metadados inválidos: o login local funciona;
- migração em banco com usuários existentes;
- telas de login e de usuários.

## 9. Fica com quem implementar

Organização das classes, visual exato do botão e do separador (no estilo da tela atual), nomes das ações de auditoria,
códigos dos avisos na URL, validação do formato do e-mail, e a atualização do README, do `docker-compose.yml` e do
`docker-compose.portainer.yml` com as novas variáveis.
