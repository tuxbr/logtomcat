# Painel de logs do Tomcat (catalina) — Design

Data: 2026-12-18

## 1. Intenção e porquê

Hoje, para ler o `catalina` de um Tomcat, desenvolvedores, infra e suporte
precisam de acesso ao servidor (SSH) ou de pedir o arquivo para a infra.
O objetivo é **parar de dar acesso aos servidores só para ler log**: um painel
web único, com login próprio, onde qualquer usuário autorizado escolhe um
servidor e lê o log dele.

Ambiente: **6 a 20 servidores Linux**, com **Tomcat 9 e Tomcat 10**. Alguns
Tomcat 9 rodam em **Java 8 ou 11**.

Usuários: desenvolvedores, equipe de infra/ops, suporte/service desk.

## 2. Objetivos

1. Painel web (Angular) com login de usuários cadastrados no próprio app.
2. Cadastro de servidores (nome, URL do agente, versão do Tomcat, token).
3. Para o servidor escolhido, listar os arquivos `catalina.out` e
   `catalina.AAAA-MM-DD.log` da pasta `logs`.
4. Três formas de ver um arquivo:
   - **Ao vivo**: as linhas novas aparecem sozinhas (equivalente a `tail -f`).
   - **Últimas N linhas** (N escolhido pelo usuário, com limite).
   - **Filtro**: por texto qualquer e/ou por intervalo de data/hora.
5. Baixar o arquivo.

## 3. Fora do escopo (não-objetivos)

- Outros arquivos da pasta `logs` (`localhost.*`, `access_log`, logs das
  aplicações). Só `catalina.*`.
- Permissões por servidor ou grupo: **todos os usuários logados veem todos os
  servidores**. (substituído por 2026-12-19-acesso-servidores-por-grupo-design.md)
- Integração com AD/LDAP/SSO.
- Indexação, armazenamento centralizado ou retenção de logs (não é um
  Graylog/ELK). Os logs continuam só nos servidores.
- Busca em vários servidores ao mesmo tempo.
- Alertas e notificações.
- Mascarar dados sensíveis no conteúdo do log.
- **Ver o log de um Tomcat parado.** O agente roda dentro do Tomcat, então
  com o Tomcat fora do ar o painel mostra o servidor como offline. Decisão
  explícita do usuário: não haverá modo independente.

## 4. Anti-objetivos (seria fracasso mesmo funcionando)

- O agente expor os logs para qualquer pessoa na rede sem autenticação.
- Ler um arquivo grande (o `catalina.out` pode ter GBs) derrubar ou deixar
  lento o Tomcat monitorado, ou travar o navegador.
- Ter que manter usuários e senhas em cada servidor.

## 5. Abordagens consideradas

| Abordagem | Resumo | Prós | Contras |
|---|---|---|---|
| **A. Backend central + agente `.war`** *(escolhida)* | O Angular fala só com um backend central (login, servidores). O backend repassa as chamadas a um agente `.war` em cada Tomcat. | Login e cadastro num lugar só; os agentes não ficam expostos aos navegadores; nada novo para instalar além de um `.war`. | Uma peça a mais (backend central); sem log quando o Tomcat está parado. |
| B. Só `.war`, Angular direto | O Angular chama o `.war` de cada servidor. | Menos peças. | Login espalhado ou duplicado em 6 a 20 servidores; CORS; endpoints expostos. |
| C. Backend central via SSH | Nada instalado nos servidores; o backend lê os arquivos por SSH. | Funciona com o Tomcat parado. | Exige gerenciar chaves SSH; filtrar arquivos grandes por SSH é mais lento. |

**Escolha do usuário: A**, com o agente instalado como `.war` no Tomcat.

Na conversa foi levantado que um `.war` fica fora do ar justamente quando o
Tomcat não sobe. Também foi oferecido um modo independente (systemd). O
usuário **recusou**: aceita que, com o Tomcat parado, o log não fica
acessível pelo painel.

## 6. Arquitetura

```
Navegador (Angular)
      │ HTTPS, sessão do usuário (JWT)
      ▼
Backend central  ── banco (usuários, servidores)
      │ HTTPS/HTTP, token por servidor no header
      ▼
Agente (.war instalado em cada Tomcat)
      │ leitura somente
      ▼
$CATALINA_BASE/logs/catalina.*
```

### 6.1 Agente

**Restrição decidida:** alguns Tomcat 9 rodam em Java 8, e o Tomcat 10 usa
`jakarta.*` em vez de `javax.*`. Por isso:

- O agente é escrito em **Java 8, servlet puro (`javax.servlet`), sem Spring**.
  Dependências mínimas (de preferência nenhuma além de uma lib JSON pequena).
- **Tomcat 9**: o `.war` é instalado em `webapps/`.
- **Tomcat 10**: o mesmo `.war` vai em `webapps-javaee/`, e o Tomcat o
  converte automaticamente para `jakarta`.
  - *Chamada minha:* o build também gera uma versão já convertida (com o
    Apache Tomcat Migration Tool for Jakarta EE), para quem preferir colocar
    em `webapps/`.
- A lógica de leitura de log fica separada da camada servlet, para ser
  testada sem container.

Configuração do agente (arquivo `.properties` ou variáveis de ambiente):

- `logs.dir`: padrão `${catalina.base}/logs`.
- `auth.token`: segredo compartilhado com o backend central.
- `charset`: padrão `UTF-8` (alguns Tomcats gravam em ISO-8859-1).
- `max.lines`: padrão 10.000. `max.scan.bytes`: limite de leitura por busca.

API do agente (todas exigem o header `Authorization: Bearer <token>`; sem
token válido a resposta é `401`):

| Método | Caminho | Descrição |
|---|---|---|
| GET | `/api/info` | Versão do agente, `logs.dir`, versão do Tomcat (via `ServletContext.getServerInfo()`). |
| GET | `/api/files` | Lista `catalina.out` e `catalina.*.log`: nome, tamanho, data de modificação. |
| GET | `/api/files/{nome}/tail?lines=N` | Últimas N linhas. |
| GET | `/api/files/{nome}/search?text=&regex=false&from=&to=&limit=` | Filtro por texto e/ou intervalo de data/hora. |
| GET | `/api/files/{nome}/stream` | Ao vivo via **SSE**: envia as linhas novas conforme o arquivo cresce. |
| GET | `/api/files/{nome}/download` | Arquivo bruto. |

Regras do agente:

- **Segurança de caminho**: `{nome}` precisa casar com
  `^catalina(\.\d{4}-\d{2}-\d{2})?\.(log|out)$` (ajustar para o caso exato de
  `catalina.out`) e ser resolvido dentro de `logs.dir`. Nada de `..`.
- **Tail eficiente**: ler do fim do arquivo em blocos (`RandomAccessFile`),
  nunca o arquivo inteiro.
- **Linhas de log com várias linhas** (stack traces): uma "entrada" começa numa
  linha com timestamp do Tomcat; as linhas seguintes sem timestamp pertencem
  à entrada anterior. O filtro por texto e por data devolve **entradas
  inteiras**, para o stack trace não ser cortado.
- **Formato do timestamp**: o padrão do Tomcat 9 e 10 é
  `dd-MMM-yyyy HH:mm:ss.SSS` (ex.: `18-Dec-2026 14:05:43.998`), com mês em
  inglês. *Chamada minha:* o formato pode ser configurado no agente.
- **Filtro por data**: a data escolhe o arquivo (`catalina.AAAA-MM-DD.log`), e
  o intervalo `from`/`to` (hora) filtra as entradas dentro dele.
  - *Chamada minha:* na v1, um filtro vale para um arquivo por vez.
  - O `catalina.out`, que tem vários dias, aceita `from`/`to` com data
    completa.
- **Limites**: a busca para em `limit` entradas ou em `max.scan.bytes` e avisa
  na resposta (`truncated: true`), para nunca travar.
- **Ao vivo**:
  - Verificar o tamanho a cada ~1 s.
  - Se o arquivo encolheu (`logrotate copytruncate` no `catalina.out`),
    recomeçar do início.
  - Se o usuário está vendo o "arquivo do dia" e o dia virou, avisar o
    cliente com um evento SSE `rotated`.
- Só leitura: o agente nunca escreve, apaga ou muda nada na pasta `logs`.

### 6.2 Backend central

*Chamada minha:* **Spring Boot 3 / Java 21**. É um servidor novo, então não
tem a restrição de Java 8.

- **Banco**: *chamada minha:* PostgreSQL se já houver um disponível; senão, H2
  em arquivo. Usar JPA com migrações (Flyway), para poder trocar depois.
- **Usuários**:
  - Login e senha próprios, com hash bcrypt. O login gera um JWT de vida
    curta (ou uma sessão).
  - *Chamada minha:* dois papéis.
    - **ADMIN**: gerencia usuários e servidores.
    - **LEITOR**: só vê logs.

    Todos os leitores veem todos os servidores, como decidido. (substituído por 2026-12-19-acesso-servidores-por-grupo-design.md)
  - O primeiro admin é criado na primeira inicialização, via variável de
    ambiente.
- **Servidores**: CRUD (nome, URL base do agente, versão do Tomcat
  informativa, token do agente guardado criptografado ou em configuração) e um
  botão "testar conexão" (chama `/api/info`).
- **Repasse**: endpoints `/api/servers/{id}/files...` espelham a API do agente.
  - O backend adiciona o token do agente e repassa a resposta.
  - O SSE é repassado em streaming, sem acumular.
- **Status**: *chamada minha:* a lista de servidores mostra online/offline com
  um `GET /api/info`, com timeout curto e cache de ~30 s.
- **Auditoria**: *chamada minha:* registrar quem abriu qual log de qual
  servidor e quando, já que o painel substitui o acesso ao servidor. Na v1,
  é uma tabela simples com uma tela de consulta só para ADMIN.
- O backend também serve o build do Angular (um único deploy), ou fica atrás
  de um proxy. Fica a critério de quem construir.

### 6.3 Painel Angular

*Chamada minha:* Angular na versão estável atual, standalone components,
Angular Material.

Telas:

1. **Login**.
2. **Visualizador** (tela principal):

```
┌ Servidor: [srv-app01 (Tomcat 10) ● online ▾]  Arquivo: [catalina.2026-12-18.log ▾] ┐
│ Modo: (•) Ao vivo  ( ) Últimas [500] linhas  ( ) Filtro                            │
│ Texto: [NullPointer      ] [ ] regex   De: [14:00]  Até: [15:00]   [⏸] [⬇ baixar]  │
├────────────────────────────────────────────────────────────────────────────────────┤
│ 18-Dec-2026 14:02:11.120 INFO [main] ...Server startup in 4321 ms                  │
│ 18-Dec-2026 14:05:43.998 SEVERE [http-nio-8080-exec-3] ...                         │
│     at com.exemplo.Servico.metodo(Servico.java:42)                                 │
└────────────────────────────────────────────────────────────────────────────────────┘
```

   - O arquivo de hoje vem selecionado por padrão.
   - O modo "Ao vivo" rola automaticamente.
     - Rolar para cima pausa a rolagem automática.
     - O botão ⏸ pausa a exibição sem perder as linhas que chegam (buffer
       com limite).
   - No modo "Ao vivo", o campo de texto filtra **na tela** as linhas que
     chegam.
   - **Rolagem virtual** (CDK virtual scroll) e limite de linhas em memória
     (ex.: 20.000, descartando as mais antigas).
   - Destaque de cor por nível (SEVERE/ERROR em vermelho, WARNING em amarelo)
     e destaque do texto buscado.
   - Se o servidor estiver offline, mostrar mensagem clara: o Tomcat (ou o
     agente) pode estar fora do ar.
3. **Servidores** (ADMIN): lista, cadastro e "testar conexão".
4. **Usuários** (ADMIN): lista, cadastro, redefinir senha, ativar/desativar.
5. **Auditoria** (ADMIN): quem viu o quê.

## 7. Restrições

- Servidores Linux; Tomcat 9 (alguns em Java 8/11) e Tomcat 10.
- Um único código de agente, instalado como `.war` no Tomcat 9 e no 10.
- O agente deve ter impacto desprezível no Tomcat monitorado (memória, CPU,
  E/S).
- O tráfego entre o backend e os agentes passa pela rede interna.
  - *Chamada minha:* exigir HTTPS quando possível. No modo `.war`, recomendar
    uma `RemoteAddrValve` liberando só o IP do backend central.

## 8. O que fica a critério de quem construir

- Estrutura de pastas do repositório (sugestão: monorepo com `agent/`,
  `backend/`, `frontend/`) e ferramenta de build (Maven ou Gradle).
- Lib JSON do agente e como o adaptador servlet/HttpServer é organizado.
- JWT ou sessão com cookie no backend.
- Layout visual detalhado, respeitando a tela acima.
- Forma de empacotamento e deploy (Docker, systemd) do backend central.
- Documentação de instalação do agente no Tomcat 9 e no Tomcat 10.

## 9. Critérios de sucesso

- Um usuário do suporte sem acesso SSH consegue, pelo painel, achar o erro
  de hoje de um servidor qualquer em menos de um minuto.
- O tail das últimas 1.000 linhas de um `catalina.out` de 2 GB responde em
  menos de 1 s.
- O agente instalado como `.war` funciona sem alterações num Tomcat 9 com
  Java 8 e num Tomcat 10 (via `webapps-javaee`).
