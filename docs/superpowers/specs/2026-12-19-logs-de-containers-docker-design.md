# Logs de containers Docker no painel

Data: 2026-12-19.

## 1. Intenção

Hoje o painel lê só os arquivos `catalina.*` dos Tomcats, por meio do `logagent` instalado em cada Tomcat. Há
aplicações (ex.: `chatbot-api`, Spring Boot) que rodam em containers Docker, e o log delas só é visto pelo Portainer
ou por `docker logs`.

O painel passa a mostrar também o log desses containers, **na mesma tela e com as mesmas regras** dos Tomcats:
grupos, ações (Ver, Buscar, Ao vivo, Baixar), auditoria e encerramento de streams quando uma permissão é removida.

Por que (dito pelo usuário):
- **Tudo num lugar só:** quem já usa o painel não precisa abrir o Portainer.
- **Controle de acesso:** quem só precisa ler log não deve ganhar acesso ao Portainer (que permite reiniciar,
  remover, abrir console etc.).

- **Fora do escopo:** guardar histórico além do que o Docker mantém (removido o container, o log some do painel);
  integração com a API do Portainer; qualquer ação sobre containers (reiniciar, parar, console); descobrir
  containers automaticamente.
- **Seria uma falha:** o agente permitir, por qualquer rota, algo além de ler log dos containers listados na
  configuração dele; um usuário ver o log de um container a que não chega por nenhum grupo.

Implantação no ambiente (dito pelo usuário): **os dois** modelos existem: hosts com compose/containers avulsos e
stacks no Docker Swarm.

## 2. Abordagens

- **A) Agente Docker por host, com a mesma API do `logagent` (escolhida).** Um container pequeno lê o socket do
  Docker e responde em `/api/info`, `/api/files`, `tail`, `search`, `stream`, `download`. O backend continua falando
  com "agentes" e quase nada muda nele nem no front. Não depende do Portainer. Custo: uma instalação por host
  (compose) ou por Swarm, e o acesso ao socket do Docker equivale a root no host, o que exige cuidado (seção 3.6).
- **B) API do Portainer.** Cadastrar URL e token do Portainer uma vez e escolher ambiente e container pelo nome. Nada
  a instalar nos hosts, mas o painel passa a depender do Portainer e o backend ganha um segundo tipo de cliente com
  outro contrato. Não escolhida.
- **C) API do Docker direto (TCP/TLS) a partir do backend.** Expõe o controle total do daemon pela rede e exige
  certificados em cada host. Descartada.

**Permissão (decidido pelo usuário):**
- **Por container (escolhida).** O agente é um servidor e o grupo escolhe quais containers dele libera (ou todos).
  Exige uma tabela nova e mudanças no cálculo do acesso, no proxy, no corte de streams e na tela de Grupos.
- **Por agente.** Manter o modelo de hoje e rodar um agente por público no mesmo host. O backend quase não muda, mas
  multiplica agentes, portas e tokens. Não escolhida.

## 3. Design

### 3.1 Novo módulo `docker-agent/`

- Aplicação própria, empacotada como imagem Docker (`docker-agent/Dockerfile`), Java 25. *(Minha decisão: o agente
  Tomcat precisa rodar em Java 8 dentro do Tomcat; este roda no seu próprio container, então pode usar o mesmo Java
  do backend.)*
- Fala com o Docker pelo socket `/var/run/docker.sock` (montado no container). Usa **apenas** rotas `GET` da Engine
  API: `/version`, `/containers/json`, `/containers/{id}/json`, `/containers/{id}/logs`, `/services`,
  `/services/{id}/logs`. Nenhuma outra rota é chamada. *(A biblioteca e o framework HTTP ficam com o construtor;
  observação: o `HttpClient` do JDK não fala com unix socket.)*
- Os logs da Engine API vêm multiplexados (cabeçalho de 8 bytes por quadro, stdout/stderr) quando o container não
  tem TTY; o agente precisa desmultiplexar. Com TTY, vêm crus.

### 3.2 Configuração

Por variáveis de ambiente, no mesmo estilo do `logagent` (`LOGAGENT_*`):

| Variável | Padrão | Descrição |
|---|---|---|
| `LOGAGENT_AUTH_TOKEN` | (obrigatória) | Token Bearer. Sem ele, `503 NOT_CONFIGURED`, como o agente Tomcat. |
| `LOGAGENT_CONTAINERS` | vazio | Nomes de containers expostos, separados por vírgula (ex.: `chatbot-api,portal`). |
| `LOGAGENT_SERVICES` | vazio | Nomes de services do Swarm expostos (ex.: `chatbot_api`). |
| `LOGAGENT_TIMEZONE` | fuso do container | Fuso usado para mostrar datas e interpretar `from`/`to`. |
| `LOGAGENT_MAX_LINES` | `10000` | Igual ao agente Tomcat. |
| `LOGAGENT_MAX_SCAN_LINES` | `200000` | Máximo de linhas lidas do Docker numa busca (ver 3.4). |
| `LOGAGENT_MAX_STREAMS` | `10` | Igual ao agente Tomcat. |
| `LOGAGENT_DOCKER_HOST` | `unix:///var/run/docker.sock` | Endereço do Docker; aceita `tcp://` para um proxy de socket (3.8). |
| `LOGAGENT_ALLOWED_IPS` | vazio (todos) | IPs/CIDRs que podem chamar o agente; os demais recebem 403. Substitui a `RemoteAddrValve` do Tomcat. |

- Um nome não pode aparecer nas duas listas; se aparecer, o agente não sobe (log de erro claro). *(Minha decisão:
  o nome é a chave na API e na auditoria, não pode ser ambíguo.)*
- Só o que está nas listas existe para a API. Nome fora da lista: `404 NOT_FOUND`, igual a arquivo inexistente.

### 3.3 Mapeamento da API do agente

A API é a mesma do `logagent` (mesmas rotas, parâmetros, formatos JSON, eventos SSE e códigos de erro), com
"arquivo" significando "container ou service".

- **`GET /api/info`:** `agentVersion`, `serverInfo` = `"Docker <versão>"` (de `/version`), `logsDir` = `"docker"`.
- **`GET /api/files`:** um item por nome configurado, na ordem da configuração. `name` = nome configurado;
  `lastModified` = data do log mais recente se barato de obter, senão o início do container. `size` = `-1`
  (o Docker não informa o tamanho do log); o front mostra "—" quando `size < 0`. Nomes configurados que não existem
  no momento (container parado e removido, service inexistente) aparecem mesmo assim *(minha decisão: some-e-volta
  na lista confunde)*; as operações sobre eles respondem `404 NOT_FOUND`.
- **Resolução do nome:**
  - container: o container cujo nome é exatamente o configurado (incluindo parados, que ainda têm log). Se nenhum
    tiver esse nome, vale o container cujo rótulo `com.docker.compose.service` é igual ao nome (compose sem
    `container_name` gera nomes como `projeto-servico-1`); havendo vários, o em execução mais recente. *(Minha
    decisão.)*
  - service: o service do Swarm com esse nome, com o log de **todas as réplicas juntas** (como `docker service
    logs`). O `tail=N` da Engine API vale por réplica, então o agente junta, ordena por data e corta em N. Exige que
    o Docker do agente seja um **manager**; se não for, as operações respondem `503` com erro `NOT_A_MANAGER` e o
    agente registra o motivo no log. *(Minha decisão: réplicas juntas, não uma entrada por tarefa.)*
- **Driver de log:** a Engine API só devolve log com `json-file`, `local` ou `journald` (ou com "dual logging",
  Docker 20.10+). Com outro driver, as operações respondem `503` com erro `LOG_DRIVER_UNSUPPORTED`. O README
  recomenda `json-file` ou `local` com rotação (`max-size`/`max-file`).
- **Data de cada entrada:** sempre pedir os logs com `timestamps=true` e usar esse carimbo (UTC, convertido para
  `LOGAGENT_TIMEZONE`) como `timestamp` da entrada. O texto mostrado é a linha sem o carimbo do Docker. Assim a busca
  por data funciona com qualquer formato de log da aplicação.
- **Entradas de várias linhas (stack trace):** uma linha começa uma entrada nova quando o texto dela começa com um
  timestamp reconhecível ou um nível (`ERROR`, `WARN`, `INFO`, `DEBUG`, `TRACE`); senão é anexada à entrada
  anterior. O `level` vem do mesmo reconhecimento. *(As regras exatas ficam com o construtor, com testes sobre o
  formato padrão do Spring Boot e do Logback.)*
- **`tail?lines=N`:** `tail=N` da Engine API.
- **`search`:** ver 3.4.
- **`stream`:** `follow=true&since=<agora>`. Se o container reiniciar ou for recriado com o mesmo nome, o agente
  reconecta no novo e emite `reset`. Para service, o mesmo vale quando o stream termina por atualização do service
  (novas tarefas). `rotated` nunca é emitido. Ping a cada 15 s, como hoje (o backend encerra
  após 45 s sem bytes).
- **`download`:** o log inteiro como texto puro, sem o carimbo do Docker, nome do arquivo `<nome>.log`, enviado em
  streaming (nunca carregado inteiro em memória), como o backend já faz no repasse.

### 3.4 Busca

- `from`/`to` viram `since`/`until` da Engine API (filtro feito pelo Docker).
- O texto/regex é aplicado no agente, por entrada, como no agente Tomcat.
- **Sem `from`:** pede só as últimas `LOGAGENT_MAX_SCAN_LINES` linhas (`tail`) e responde `truncated: true` se o log
  tiver mais que isso *(o equivalente a "varre só os últimos `max.scan.bytes`" do agente Tomcat)*.
- **Com `from`:** lê a partir de `from`, até `LOGAGENT_MAX_SCAN_LINES` linhas; se parar no limite, `truncated: true`.
- Limite de `limit`/`LOGAGENT_MAX_LINES` entradas e corte em 10 s, como hoje.

### 3.5 Backend e front

- **Tipo do servidor:** migração `V8`: `server.type varchar(20) not null default 'TOMCAT'` (`TOMCAT` | `DOCKER`).
  `Server`, `ServerView` e os requests de criar/editar ganham `type`. Servidores existentes ficam `TOMCAT`.
- Auditoria: o campo `file` passa a ser o nome do container/service. O backend não valida nomes de arquivo, então
  esses nomes passam sem alteração.

### 3.6 Permissão por container (decidido pelo usuário)

Num servidor Docker, o grupo escolhe **quais containers** libera. Assim, num host com `chatbot-api` e `portal`, a
equipe do chatbot vê só o `chatbot-api`.

**Dados (mesma migração `V8`):**

```sql
create table access_group_server_file (
  group_id bigint not null, server_id bigint not null, file varchar(100) not null,
  primary key (group_id, server_id, file),
  foreign key (group_id, server_id) references access_group_server(group_id, server_id) on delete cascade);
```

- Vínculo grupo–servidor **sem** linhas nessa tabela = **todos** os arquivos/containers do servidor. Esse é o
  comportamento de hoje, então os Tomcats e os grupos existentes não mudam.
- Vínculo **com** linhas = só os containers listados.
- A restrição vale para qualquer tipo de servidor no modelo de dados, mas a tela só a oferece para servidores
  Docker. *(Minha decisão: para o Tomcat, liberar só alguns `catalina.*` não faz sentido.)*

**Cálculo do acesso (`ServerAccessService` / `UserAccess`):**
- As ações continuam sendo do grupo. Por servidor, o acesso guarda (a) as ações que valem para todos os arquivos,
  vindas de grupos sem restrição, e (b) por arquivo, as ações vindas de grupos que restringem.
- Ações num arquivo = (a) ∪ (b)[arquivo], com `VIEW` implícito. Admin continua com tudo.
- `canSee(servidor)` = existe algum grupo ligando o usuário ao servidor (com ou sem restrição).
- `canSee(servidor, arquivo)` / `can(servidor, arquivo, ação)` passam a ser a checagem usada no proxy.

**Proxy (`LogProxyController`):**
- `GET /files` filtra a lista do agente e devolve só os arquivos que o usuário pode ver.
- `tail`, `search`, `stream` e `download` checam o arquivo pedido: sem acesso ao arquivo, `404 NOT_FOUND` *(minha
  decisão: não revelar que o container existe)*; com acesso ao arquivo mas sem a ação, `403 FORBIDDEN_ACTION`, como
  hoje. A rechecagem que já existe antes de abrir stream/download passa a considerar o arquivo.
- A auditoria só registra acessos permitidos, como hoje.

**Corte de streams (`OpenStreams`):** o `Upstream` passa a guardar também o arquivo. Ao mudar um grupo (servidores,
containers, ações, membros, perfis, ativo), as conexões abertas são rechecadas por (usuário, servidor, arquivo,
ação), e as que perderam a permissão fecham na hora, como já acontece por servidor.

**Tela de Grupos:**
- Para cada servidor Docker ligado ao grupo: opção "Todos os containers" (padrão) ou "Escolher", com a lista de
  containers buscada ao vivo do agente (`GET /api/files` pelo backend, como admin).
- Se o agente estiver fora do ar, mostrar os containers já gravados para o vínculo e permitir digitar um nome
  *(minha decisão: o admin não fica travado por um agente offline)*.
- Containers gravados que não aparecem mais no agente ficam visíveis na tela com a marca "não encontrado no agente",
  para o admin poder removê-los.
- Endpoints de grupo: o vínculo com servidor passa de lista de ids para lista de `{ serverId, files: [] }` (vazio =
  todos). Mudanças aparecem na auditoria de administração (`AdminAuditService`), como as demais.

**Tela Servidores:** a coluna/diálogo de grupos do servidor continua mostrando os grupos ligados a ele; nos
servidores Docker, mostra "(alguns containers)" ao lado do grupo que restringe.
### 3.7 Telas (fora a permissão)

- **Tela Servidores:** campo "Tipo" (Tomcat/Docker) no formulário; para Docker, o campo "Versão do Tomcat" some e o
  valor é gravado vazio. A lista ganha a coluna "Tipo" (ou o tipo aparece junto da versão; escolha do construtor).
- **Visualizador:**
  - cabeçalho: "Tomcat x.y" para Tomcat, "Docker" para Docker;
  - a lista de "arquivos" de um servidor Docker é a lista de containers/services; rótulo "Container" em vez de
    "Arquivo" quando o servidor é Docker *(minha decisão)*;
  - o padrão "abrir o arquivo do dia / `catalina.out`" já cai no primeiro da lista quando não acha esses nomes, e
    todo nome não datado é tratado como "pode acompanhar ao vivo": os dois comportamentos servem como estão;
  - texto vazio "Escolha um servidor para ver o catalina.log" passa a "Escolha um servidor para ver os logs";
  - tamanho `-1` exibido como "—".

### 3.8 Segurança e implantação

- Montar `/var/run/docker.sock`, mesmo com `:ro`, dá acesso total ao Docker (o `:ro` não restringe a API). A
  garantia de "só leitura" é o próprio código do agente, que só chama as rotas `GET` da seção 3.1. O README deve
  dizer isso claramente e recomendar, como reforço opcional, um proxy de socket que só libere `CONTAINERS`,
  `SERVICES`, `TASKS`, `NODES` e `VERSION` (ex.: `tecnativa/docker-socket-proxy`), com o agente apontando para ele
  (`LOGAGENT_DOCKER_HOST`, padrão `unix:///var/run/docker.sock`).
- O container do agente roda com usuário não root, no grupo do socket.
- O agente não deve ser publicado para fora: só o backend o acessa (`LOGAGENT_ALLOWED_IPS` e/ou rede Docker).
- Exemplos no `docker-agent/README.md`:
  - compose para um host (um serviço `logagent-docker` com o socket montado e a lista de containers);
  - stack do Swarm com `deploy.placement.constraints: [node.role == manager]` e uma réplica.
- Um host compose que também é nó do Swarm pode ter um único agente com as duas listas.

## 4. Testes esperados

- Agente: desmultiplexação, parse de timestamps do Docker e conversão de fuso, agrupamento de stack trace, lista de
  permitidos (nome fora da lista → 404; nome duplicado → não sobe), mapeamento de `from`/`to`/`tail`, `truncated`,
  reconexão do stream em restart. Teste de integração contra um Docker real fica opcional (Testcontainers), se o
  ambiente de build tiver Docker.
- Backend: migração, `type` no CRUD e na view; cálculo do acesso por arquivo (grupo sem restrição + grupo com
  restrição, ações diferentes por grupo, admin); `/files` filtrado; 404 para container não liberado e 403 para ação
  não liberada; corte de stream/download ao tirar um container do grupo; auditoria de administração da restrição.
- Front: campo Tipo, ocultar versão, rótulos do visualizador, `size < 0`; na tela de Grupos, "Todos"/"Escolher",
  lista vinda do agente, agente offline e container "não encontrado no agente".

## 5. O que fica com o construtor

Biblioteca/framework HTTP do agente, regras exatas de início de entrada, como obter `lastModified` de forma barata,
layout exato do campo Tipo, e a organização interna do módulo.
