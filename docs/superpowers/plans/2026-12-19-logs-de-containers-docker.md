# Logs de containers Docker — Plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** O painel passa a mostrar o log de containers e services Docker, com permissão por container dentro de cada servidor Docker.

**Architecture:** Um novo módulo `docker-agent/` (Spring Boot 4, Java 25) lê o socket do Docker e responde na mesma API HTTP do `logagent`, com cada container/service fazendo o papel de um "arquivo". O backend ganha o tipo do servidor (`TOMCAT`/`DOCKER`) e uma restrição opcional por arquivo no vínculo grupo–servidor (`access_group_server_file`), aplicada no cálculo do acesso, no proxy e no corte de streams. O front ganha o campo Tipo e, na tela de Grupos, a escolha de containers.

**Tech Stack:** Java 25, Spring Boot 4.2.1 (webmvc), docker-java (`docker-java-core` + `docker-java-transport-httpclient5`, versão 3.5.x mais recente), JUnit 5/AssertJ/MockMvc, Flyway, Angular 21 (signals, zoneless) com Vitest.

**Spec:** `docs/superpowers/specs/2026-12-19-logs-de-containers-docker-design.md`

## Global Constraints

- Agente Docker: Java 25, empacotado como imagem; roda como usuário não root.
- Só rotas `GET` da Engine API: `/version`, `/info`, `/containers/json`, `/containers/{id}/json`, `/containers/{id}/logs`, `/services`, `/services/{id}/logs`. Nenhuma outra chamada ao Docker.
- Contrato HTTP idêntico ao `logagent`: rotas `/api/info`, `/api/files`, `/api/files/{nome}/{tail|search|stream|download}`; `Authorization: Bearer`; erros JSON `{"error":"CODIGO"}`; `400 BAD_REQUEST`, `401`, `404 NOT_FOUND`, `429 TOO_MANY_STREAMS`, `503 NOT_CONFIGURED`. Novos: `503 NOT_A_MANAGER`, `503 LOG_DRIVER_UNSUPPORTED`, `403` (IP fora de `LOGAGENT_ALLOWED_IPS`).
- Formatos: `tail` → `{"lines":[...]}`; `search` → `{"entries":[{"timestamp":"yyyy-MM-dd'T'HH:mm:ss.SSS","level":...,"text":...}],"truncated":bool}`; `from`/`to` em `uuuu-MM-dd'T'HH:mm[:ss]`; `tail` padrão 500 linhas, `limit` padrão 1000; SSE `event: lines` / `event: reset`, comentário `: ping` a cada 15 s.
- Variáveis: `LOGAGENT_AUTH_TOKEN` (obrigatória), `LOGAGENT_CONTAINERS`, `LOGAGENT_SERVICES`, `LOGAGENT_TIMEZONE` (padrão: fuso do container), `LOGAGENT_MAX_LINES=10000`, `LOGAGENT_MAX_SCAN_LINES=200000`, `LOGAGENT_MAX_STREAMS=10`, `LOGAGENT_DOCKER_HOST=unix:///var/run/docker.sock`, `LOGAGENT_ALLOWED_IPS` (vazio = todos).
- Busca cortada em 10 s; `size` em `/api/files` é sempre `-1`.
- Backend: vínculo grupo–servidor sem linhas em `access_group_server_file` = todos os arquivos (comportamento atual preservado). Container não liberado → `404 NOT_FOUND`; ação não liberada → `403 FORBIDDEN_ACTION`.
- Mensagens de commit curtas, em português, no padrão Conventional Commits, sem corpo (skill `commit-curto`), com a linha `Co-Authored-By` exigida pela sessão.
- Front: signals e zoneless; nada de Signal Forms.
- Testes: cada tarefa roda **só os testes do que mudou** (o comando de cada Step). A suíte completa dos três módulos roda uma vez, na Task 14.
- Sem arquivos novos de migração: o app não foi publicado, então as mudanças de schema vão nos scripts existentes.

**Desvios do spec (decisões do plano):** **sem migração nova** (decisão do usuário: o app ainda não foi publicado): a coluna `server.type` entra no `create table server` de `V1__schema.sql`, e a tabela `access_group_server_file` entra em `V2__grupos.sql`, logo após `access_group_server`. Bancos H2 locais de desenvolvimento (`./data`) precisam ser apagados depois disso (o checksum do Flyway muda). O vínculo com restrição vai na API de grupos como o campo `serverFiles: { [serverId]: string[] }` ao lado de `serverIds`, em vez de trocar `serverIds` por uma lista de objetos: o contrato atual não quebra. O spec pedia "—" para `size < 0` no front, mas o visualizador não mostra tamanho, então não há o que mudar.

## Review Focus

1. **Container recriado com o mesmo nome durante um stream:** o usuário espera ver `reset` e as linhas do container novo, não um stream parado. Teste em Task 5.
2. **Usuário com grupo "todos os containers" sem Buscar e outro grupo com só `chatbot-api` e Buscar:** espera poder buscar no `chatbot-api` e não nos outros. Teste em Task 8.
3. **Admin tira um container de um grupo enquanto um membro acompanha esse container ao vivo:** o stream fecha na hora; streams de outros containers do mesmo servidor continuam. Teste em Task 10.
4. **Linha de log com caracteres não ASCII (acentos) ou linha vazia no meio de um stack trace:** o texto chega íntegro e a linha vazia continua na mesma entrada. Teste em Task 2.
5. **Remover um servidor de um grupo que tinha containers escolhidos:** nada quebra (sem erro de chave estrangeira) e as restrições desse vínculo somem. Teste em Task 9.

---

## Estrutura de arquivos

**Novo módulo `docker-agent/`** (pacote `br.isgh.logtomcat.dockeragent`):

| Arquivo | Responsabilidade |
|---|---|
| `pom.xml`, `Dockerfile`, `README.md` | build, imagem, instalação |
| `DockerAgentApplication.java` | main |
| `config/AgentProperties.java` | `@ConfigurationProperties("logagent")` + validação |
| `web/AccessFilter.java` | token, IP, `NOT_CONFIGURED` |
| `web/ApiController.java` | rotas e JSON |
| `web/ApiErrors.java` | `AgentError` → JSON |
| `web/SseFollow.java` | stream SSE com ping e reset |
| `docker/DockerGateway.java` | interface sobre a Engine API (substituída por fake nos testes) |
| `docker/DockerJavaGateway.java` | implementação com docker-java |
| `docker/Target.java`, `ContainerRef.java`, `ServiceRef.java`, `LogRequest.java`, `LogSubscription.java` | tipos |
| `logs/DockerLine.java` | linha crua com carimbo do Docker → `(Instant, texto)` |
| `logs/EntryGrouper.java` | linhas → entradas (stack trace junto), com nível |
| `logs/TargetResolver.java` | nome configurado → `Target` |
| `logs/LogService.java` | files, tail, search, download, follow |
| `test/.../FakeGateway.java` | gateway em memória para os testes |

**Backend** (`backend/src/main/java/br/isgh/logtomcat/`): `server/Server.java`, `server/ServerType.java` (novo), `server/ServerController.java`, `group/AccessGroup.java`, `group/GroupServerFile.java` (novo), `group/UserAccess.java`, `group/ServerAccessService.java`, `group/GroupController.java`, `group/GroupService.java`, `audit/AdminAuditService.java`, `logs/LogProxyController.java`, `logs/OpenStreams.java`, migrações existentes `V1__schema.sql` e `V2__grupos.sql`.

**Front** (`frontend/src/app/`): `core/models.ts`, `core/api.service.ts`, `admin/servers.component.ts`, `admin/groups.component.ts`, `viewer/viewer.component.html`, `viewer/viewer.component.ts`.

---

### Task 1: Esqueleto do agente Docker, configuração e acesso

**Files:**
- Create: `docker-agent/pom.xml`, `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/DockerAgentApplication.java`, `config/AgentProperties.java`, `web/AccessFilter.java`, `web/ApiController.java` (só `/api/info` por enquanto), `web/ApiErrors.java`, `docker/DockerGateway.java` e tipos, `docker-agent/src/main/resources/application.yml`
- Test: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/config/AgentPropertiesTest.java`, `web/AccessFilterTest.java`, `support/FakeGateway.java`

**Interfaces:**
- Produces:
  - `record AgentProperties(String authToken, List<String> containers, List<String> services, ZoneId timezone, int maxLines, int maxScanLines, int maxStreams, String dockerHost, List<String> allowedIps)`; `List<String> names()` = containers seguidos de services, na ordem da configuração; `boolean isService(String name)`.
  - `interface DockerGateway { String version(); boolean isSwarmManager(); List<ContainerRef> containers(); Optional<ServiceRef> service(String name); LogSubscription logs(Target target, LogRequest request, Consumer<String> onRawLine); }`
  - `record ContainerRef(String id, String name, String composeService, boolean running, Instant created)` (nome sem a `/` inicial; `composeService` = rótulo `com.docker.compose.service` ou `null`).
  - `record ServiceRef(String id, String name)`
  - `record Target(Kind kind, String id, String name) { enum Kind { CONTAINER, SERVICE } }`
  - `record LogRequest(Integer tail, Instant since, Instant until, boolean follow)` (sempre pede `timestamps=true`, stdout e stderr).
  - `interface LogSubscription extends AutoCloseable { boolean awaitCompletion(Duration timeout) throws InterruptedException; boolean isFinished(); void close(); }`
  - `class AgentError extends RuntimeException { AgentError(int status, String code) }`; `ApiErrors` a transforma em `{"error":code}` com o status.
  - `class LogDriverUnsupportedException extends RuntimeException` lançada pelo gateway quando o Docker recusa ler o log (driver sem leitura); vira `503 LOG_DRIVER_UNSUPPORTED`.

- [ ] **Step 1: Testes que falham**

`AgentPropertiesTest`:
- `nomeNasDuasListasImpedeASubida`: `containers=[a]`, `services=[a]` → a validação lança `IllegalStateException` com mensagem contendo `"a"`.
- `listasSeparadasPorVirgulaComEspacos`: `"chatbot-api, portal"` → `["chatbot-api","portal"]`.
- `padroes`: `maxLines=10000`, `maxScanLines=200000`, `maxStreams=10`, `dockerHost="unix:///var/run/docker.sock"`.

`AccessFilterTest` (`@SpringBootTest` + MockMvc, `FakeGateway` como bean `@Primary`, versão `"27.3.1"`):
- `semTokenConfigurado503`: `LOGAGENT_AUTH_TOKEN` vazio → `GET /api/info` = 503 `{"error":"NOT_CONFIGURED"}`.
- `tokenErrado401`: Bearer errado → 401.
- `ipForaDaLista403`: `allowedIps=["10.0.0.5"]`, remoto `10.0.0.9` → 403; remoto `10.0.0.5` → 200. CIDR `10.0.0.0/24` aceita `10.0.0.9`.
- `info`: 200 `{"agentVersion":"1.0.0","logsDir":"docker","serverInfo":"Docker 27.3.1"}`.

- [ ] **Step 2: Rodar e ver falhar**

Run: `cd docker-agent && ./mvnw test` (copie o `mvnw`/`.mvn` do `backend/`). Expected: falha de compilação/asserções.

- [ ] **Step 3: Implementar**

`pom.xml` com o mesmo parent do backend (`spring-boot-starter-parent 4.2.1`), `java.version` 25, `spring-boot-starter-webmvc`, docker-java core + transport-httpclient5, `spring-boot-starter-test`. Virtual threads ligadas (`spring.threads.virtual.enabled=true`), `spring.mvc.async.request-timeout=-1`. O filtro é um `OncePerRequestFilter` em `/api/*`, comparando o token em tempo constante (`MessageDigest.isEqual`). A validação de nomes duplicados roda no início (ex.: `@PostConstruct`/construtor compacto), de modo que a aplicação não sobe.

- [ ] **Step 4: Rodar e ver passar**

Run: `cd docker-agent && ./mvnw test`. Expected: tudo verde.

- [ ] **Step 5: Commit**

`git add docker-agent && git commit -m "feat: esqueleto do agente docker com token e ip"`

---

### Task 2: Linhas do Docker e agrupamento em entradas

**Files:**
- Create: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/logs/DockerLine.java`, `logs/EntryGrouper.java`, `logs/LogEntry.java`
- Test: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/logs/DockerLineTest.java`, `EntryGrouperTest.java`

**Interfaces:**
- Produces:
  - `record DockerLine(Instant timestamp, String text) { static DockerLine parse(String raw); }`: o carimbo é o RFC 3339 com nanos antes do primeiro espaço; uma linha sem carimbo válido vira `(null, raw)`. O `\n`/`\r\n` do fim é removido.
  - `record LogEntry(LocalDateTime timestamp, String level, String text)`
  - `class EntryGrouper { EntryGrouper(ZoneId zone); Optional<LogEntry> accept(DockerLine line); Optional<LogEntry> flush(); }`: `accept` devolve a entrada anterior quando a linha começa uma nova.

- [ ] **Step 1: Testes que falham**

`DockerLineTest`:
- `parse("2026-12-19T19:59:56.211234567Z hello")` → `Instant.parse("2026-12-19T19:59:56.211234567Z")`, `"hello"`.
- `parse("2026-12-19T19:59:56.2Z ação ñ\n")` → texto `"ação ñ"`.
- `parse("2026-12-19T19:59:56Z ")` → texto `""`.

`EntryGrouperTest` (zona `America/Fortaleza`):
- `springBootComStackTrace`: linhas `"2026-12-19T16:59:56.211-03:00 ERROR 1 --- [main] x : falhou"`, `"java.lang.IllegalStateException: boom"`, `"\tat a.B.c(B.java:10)"`, `""`, `"Caused by: java.io.IOException"`, e depois `"2026-12-19T16:59:57.000-03:00  INFO 1 --- [main] x : ok"` → duas entradas. A primeira tem `level="ERROR"`, timestamp = carimbo do Docker da primeira linha convertido para a zona (`19:59:56.211Z` → `16:59:56.211`) e texto com as 5 linhas unidas por `\n`, **incluindo a vazia**. A segunda tem `level="INFO"`.
- `nivelNoInicio`: `"WARN  algo"` começa entrada com `level="WARN"`; `"[ERROR] x"` → `"ERROR"`.
- `primeiraLinhaSemPadraoAbreEntrada`: primeira linha `"   at x"` → vira entrada com `level=null`.
- `flushDevolveAPendente`.

- [ ] **Step 2: Rodar e ver falhar** — `./mvnw test -Dtest='DockerLineTest,EntryGrouperTest'`; Expected: FAIL.

- [ ] **Step 3: Implementar**

Uma linha abre entrada nova quando o texto começa com uma data (`\d{4}-\d{2}-\d{2}[T ]\d{2}:\d{2}`, `\d{2}-\w{3}-\d{4} \d{2}:`), ou com nível, com ou sem colchetes (`TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|SEVERE`). O nível é a primeira ocorrência de `\b(TRACE|DEBUG|INFO|WARN|WARNING|ERROR|FATAL|SEVERE)\b` nos primeiros 80 caracteres da linha de abertura; `WARNING` vira `WARN` e `SEVERE` vira `ERROR`. Entrada com mais de 1 MiB de texto descarta o excedente (como `MAX_ENTRY_CHARS` do agente Tomcat).

- [ ] **Step 4: Rodar e ver passar** — mesmo comando; Expected: PASS.

- [ ] **Step 5: Commit** — `git commit -m "feat: agrupamento de linhas do log docker"`

---

### Task 3: Resolução de nomes, `/api/files` e `tail`

**Files:**
- Create: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/logs/TargetResolver.java`, `logs/LogService.java` (files, tail)
- Modify: `web/ApiController.java`
- Test: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/logs/TargetResolverTest.java`, `web/FilesAndTailTest.java`

**Interfaces:**
- Consumes: `DockerGateway`, `AgentProperties`, `DockerLine` (Tasks 1–2).
- Produces:
  - `class TargetResolver { Target resolve(String name); }`: nome fora da configuração → `AgentError(404,"NOT_FOUND")`; service sem manager → `AgentError(503,"NOT_A_MANAGER")`; inexistente → `AgentError(404,"NOT_FOUND")`.
  - `class LogService { List<Map<String,Object>> files(); List<String> tail(String name, int lines); }` (search, download e follow entram nas Tasks 4 e 5).
  - `FakeGateway`: `addContainer(ContainerRef, List<String> rawLines)`, `addService(ServiceRef, List<String> rawLines)`, `manager(boolean)`, `failLogs(String id, RuntimeException)`, `lastRequest()`.

- [ ] **Step 1: Testes que falham**

`TargetResolverTest`:
- `nomeExato`: containers `chatbot-api` (parado) e `outro` → `chatbot-api` resolve para o id dele, mesmo parado.
- `rotuloDoCompose`: nenhum container chamado `api`; `proj-api-1` (parado, criado antes) e `proj-api-2` (rodando), ambos com `composeService="api"` → `proj-api-2`. Sem nenhum rodando → o criado mais recentemente.
- `nomeExatoGanhaDoRotulo`.
- `foraDaConfiguracao404`, `inexistente404`, `serviceSemManager503`.

`FilesAndTailTest` (MockMvc, Bearer correto):
- `GET /api/files` → um item por nome configurado, na ordem, `size=-1`, inclusive os que não existem no Docker.
- `GET /api/files/chatbot-api/tail?lines=2` → `{"lines":[penúltima, última]}` sem o carimbo do Docker; `FakeGateway.lastRequest().tail()==2`.
- `tail` de service: duas réplicas com linhas intercaladas no tempo → as N mais recentes, ordenadas por carimbo.
- `GET /api/files/naoconfigurado/tail` → 404 `{"error":"NOT_FOUND"}`.
- `driverSemLeitura`: `failLogs(id, new LogDriverUnsupportedException())` → 503 `{"error":"LOG_DRIVER_UNSUPPORTED"}`.
- `lines=0` ou `lines=abc` → 400 `BAD_REQUEST`; `lines` acima de `maxLines` é limitado a `maxLines`.

- [ ] **Step 2: Rodar e ver falhar** — `./mvnw test -Dtest='TargetResolverTest,FilesAndTailTest'`; Expected: FAIL.

- [ ] **Step 3: Implementar** — `lastModified` em `/api/files` = `created` do container em epoch ms (ou `0` para service e para nome inexistente). A rota segue o ApiServlet do agente Tomcat: `/files/{nome}/{ação}`, e qualquer outra rota responde 404.

- [ ] **Step 4: Rodar e ver passar** — Expected: PASS.

- [ ] **Step 5: Commit** — `git commit -m "feat: lista de containers e tail no agente docker"`

---

### Task 4: Busca

**Files:**
- Modify: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/logs/LogService.java`, `web/ApiController.java`
- Test: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/web/SearchTest.java`

**Interfaces:**
- Produces: `record SearchResult(List<LogEntry> entries, boolean truncated)`; `SearchResult LogService.search(String name, String text, boolean regex, LocalDateTime from, LocalDateTime to, int limit)`.

- [ ] **Step 1: Testes que falham** (`SearchTest`, zona `America/Fortaleza`)
- `fromETo`: `from=2026-12-19T16:00`, `to=2026-12-19T17:00` → `lastRequest().since()==Instant.parse("2026-12-19T19:00:00Z")`, `until()==Instant.parse("2026-12-19T20:00:00Z")`, `tail()==null`.
- `semFromUsaTail`: `lastRequest().tail()==maxScanLines`; com `maxScanLines=3` e 3 linhas devolvidas → `truncated=true`; com 2 → `false`.
- `comFromParaNoLimite`: `maxScanLines=3` e 5 linhas a partir de `from` → só as 3 primeiras varridas, `truncated=true`.
- `textoSemDiferenciarMaiusculas`: `text=boom` acha a entrada com `"BOOM"` numa linha de continuação (o stack trace todo é a entrada).
- `regexInvalida` → 400; `regex=true&text=Fal(h|l)ou` acha.
- `limit=1` com duas correspondências → a primeira em ordem cronológica, `truncated=true`.
- JSON: `timestamp` no formato `yyyy-MM-dd'T'HH:mm:ss.SSS`.
- `corteEm10s`: gateway que não termina → resposta em até ~10 s com o que achou e `truncated=true` (o prazo deve ser configurável pelo teste, ex.: campo `searchTimeout` package-private, para o teste usar 200 ms).

- [ ] **Step 2: Rodar e ver falhar** — `./mvnw test -Dtest=SearchTest`; Expected: FAIL.

- [ ] **Step 3: Implementar** — o casamento é `Pattern.compile(regex ? text : Pattern.quote(text), CASE_INSENSITIVE)` aplicado ao texto da entrada, como o `SearchQuery` do agente Tomcat. Entradas fora de `[from,to]` (pelo carimbo do Docker) são descartadas. Ao estourar o prazo, a assinatura é fechada.

- [ ] **Step 4: Rodar e ver passar** — Expected: PASS.

- [ ] **Step 5: Commit** — `git commit -m "feat: busca no agente docker"`

---

### Task 5: Stream ao vivo e download

**Files:**
- Create: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/web/SseFollow.java`
- Modify: `logs/LogService.java`, `web/ApiController.java`
- Test: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/web/StreamTest.java`, `DownloadTest.java`

**Interfaces:**
- Produces: `void LogService.download(String name, OutputStream out)`; `LogSubscription LogService.follow(String name, Consumer<List<String>> onLines, Runnable onReset)`.

- [ ] **Step 1: Testes que falham**

`StreamTest` (cliente HTTP real contra `@SpringBootTest(webEnvironment = RANDOM_PORT)`):
- `linhasNovas`: depois de conectar, o fake emite 2 linhas → recebe `event: lines\ndata: ["a","b"]\n\n` (sem carimbo do Docker); `lastRequest().follow()==true`, `since` ≈ agora.
- `ping`: com o intervalo de ping ajustado pelo teste (campo estático package-private, padrão 15000 ms), recebe `: ping`.
- `recriadoComMesmoNome` (Review Focus 1): a assinatura termina, o resolver passa a achar outro id para o nome → `event: reset` seguido das linhas do container novo.
- `limiteDeStreams`: `maxStreams=1`, segundo stream → 429 `{"error":"TOO_MANY_STREAMS"}`; ao fechar o primeiro, a vaga volta.
- `clienteDesconecta`: a assinatura do gateway é fechada.

`DownloadTest`:
- `Content-Type: text/plain; charset=UTF-8`, `Content-Disposition: attachment; filename="chatbot-api.log"`, corpo = linhas sem carimbo, cada uma terminada em `\n`; sem `Content-Length` (é streaming).
- Acentos íntegros.

- [ ] **Step 2: Rodar e ver falhar** — `./mvnw test -Dtest='StreamTest,DownloadTest'`; Expected: FAIL.

- [ ] **Step 3: Implementar** — SSE escrito direto na resposta (`StreamingResponseBody` ou servlet async), com flush a cada evento. Ao terminar a assinatura sem o cliente ter saído: espera 1 s, resolve de novo e reconecta com `since` = carimbo da última linha enviada (+1 ns), emitindo `reset` quando o id do container mudou ou, para service, sempre que reconectar (uma atualização do service encerra o stream). Teste extra: `serviceAtualizado`, em que a assinatura do service termina e é reaberta, emite `reset`. Se o nome não resolver mais, tenta de novo a cada 2 s (sem fechar o stream). Download com `tail=null`, `follow=false`.

- [ ] **Step 4: Rodar e ver passar** — Expected: PASS.

- [ ] **Step 5: Commit** — `git commit -m "feat: stream e download no agente docker"`

---

### Task 6: Gateway real, imagem e documentação do agente

**Files:**
- Create: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/docker/DockerJavaGateway.java`, `docker-agent/Dockerfile`, `docker-agent/README.md`, `docker-agent/examples/compose.yml`, `docker-agent/examples/stack.yml`
- Test: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/docker/DockerJavaGatewayIT.java`

**Interfaces:**
- Consumes: `DockerGateway` (Task 1).

- [ ] **Step 1: Teste de integração** (Testcontainers ou Docker local, marcado com `@EnabledIf` quando houver Docker; senão é pulado): sobe `alpine` com `sh -c 'echo olá; echo erro >&2; sleep 60'` e nome fixo → `containers()` o encontra, `logs(tail=10)` devolve as duas linhas com carimbo, já desmultiplexadas. `version()` não é vazio.

- [ ] **Step 2: Implementar** — `DefaultDockerClientConfig` com `dockerHost` da configuração e `ApacheDockerHttpClient`. `logs` usa `logContainerCmd`/`logServiceCmd` com `withTimestamps(true)`, `withStdOut(true)`, `withStdErr(true)`, `withTail`/`withSince`/`withUntil`/`withFollowStream`, e entrega cada `Frame` como linha. Atenção: um frame pode ter mais de uma linha ou uma linha partida; reagrupe por `\n`. O `since` e o `until` da API são em segundos, então o agente também filtra pelo carimbo. Erro da API com "does not support reading" vira `LogDriverUnsupportedException`. `isSwarmManager` usa `/info` (`Swarm.ControlAvailable`).

- [ ] **Step 3: Dockerfile** — build em dois estágios como o da raiz (Maven + JDK 25 → `eclipse-temurin:25-jre`), usuário não root, `EXPOSE 8080`. O README explica que o grupo do socket deve ser passado com `group_add` (GID do `docker.sock` no host).

- [ ] **Step 4: README** — o que é; variáveis (tabela do spec 3.2 + `LOGAGENT_DOCKER_HOST`); aviso de que montar `docker.sock` (mesmo `:ro`) dá controle total do Docker; proxy de socket opcional (`tecnativa/docker-socket-proxy` com `CONTAINERS=1 SERVICES=1 TASKS=1 NODES=1 INFO=1 VERSION=1`, demais 0); drivers suportados e rotação recomendada (`json-file`/`local` com `max-size`/`max-file`); compose de um host; stack do Swarm com `node.role == manager` e 1 réplica; não publicar a porta para fora; verificação com `curl`; API (a mesma do `logagent`).

- [ ] **Step 5: Verificar** — `cd docker-agent && ./mvnw verify` (IT roda se houver Docker) e `docker build -t logagent-docker docker-agent`. Expected: build ok.

- [ ] **Step 6: Commit** — `git commit -m "feat: gateway docker, imagem e readme do agente"`

---

### Task 7: Tipo do servidor no backend

**Files:**
- Create: `backend/src/main/java/br/isgh/logtomcat/server/ServerType.java`
- Modify: `backend/src/main/resources/db/migration/V1__schema.sql`, `server/Server.java`, `server/ServerController.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/server/ServerControllerTest.java`

**Interfaces:**
- Produces: `enum ServerType { TOMCAT, DOCKER }`; `Server.getType()/setType(ServerType)`; `ServerView` e os requests de criar/editar ganham `ServerType type` (nos requests, ausente = `TOMCAT`).

- [ ] **Step 1: Testes que falham** — criar com `"type":"DOCKER"` → a view devolve `"type":"DOCKER"`; criar sem `type` → `"TOMCAT"`; criar DOCKER com `tomcatVersion` preenchida → grava `null`; `type` inválido → 400.
- [ ] **Step 2: Rodar e ver falhar** — `cd backend && ./mvnw test -Dfrontend.skip=true -Dtest=ServerControllerTest`; Expected: FAIL.
- [ ] **Step 3: Implementar** — em `V1__schema.sql`, acrescentar `type varchar(20) not null default 'TOMCAT'` ao `create table server` (sem arquivo novo de migração), e `@Enumerated(EnumType.STRING)` na entidade.
- [ ] **Step 4: Rodar e ver passar** — Expected: PASS.
- [ ] **Step 5: Commit** — `git commit -m "feat: tipo do servidor tomcat ou docker"`

---

### Task 8: Acesso por arquivo no cálculo de permissões

**Files:**
- Create: `backend/src/main/java/br/isgh/logtomcat/group/GroupServerFile.java`
- Modify: `backend/src/main/resources/db/migration/V2__grupos.sql`, `group/AccessGroup.java`, `group/AccessGroupRepository.java`, `group/UserAccess.java`, `group/ServerAccessService.java`, `backend/src/test/java/br/isgh/logtomcat/support/Grants.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/group/ServerAccessServiceTest.java`

**Interfaces:**
- Produces:
  - `@Embeddable record`/classe `GroupServerFile(Long serverId, String file)`; `AccessGroup.getServerFiles(): Set<GroupServerFile>` (`@ElementCollection`, tabela `access_group_server_file`, `joinColumns = group_id`).
  - `UserAccess`: `Set<ServerAction> on(long serverId)` = união de tudo no servidor (para os botões); `boolean canSee(long serverId)`; `boolean canSee(long serverId, String file)`; `boolean can(long serverId, String file, ServerAction action)`; `Set<ServerAction> on(long serverId, String file)`. Com `file == null` (rota `/files`, que lista), esses métodos usam a união do servidor, como `on(serverId)`. Admin: tudo. O método antigo `can(long, ServerAction)` sai; os usos passam para a versão com arquivo (Task 10).
  - `Grants.restrict(AccessGroup g, Server s, String... files)` para os testes.

- [ ] **Step 1: Testes que falham** (`ServerAccessServiceTest`)
- `semRestricaoVeTudo`: grupo com servidor S, sem arquivos → `canSee(S,"qualquer")`, ações do grupo em qualquer arquivo.
- `comRestricao`: grupo com S restrito a `chatbot-api` → `canSee(S)`, `canSee(S,"chatbot-api")`, `!canSee(S,"portal")`.
- `uniaoEntreGrupos` (Review Focus 2): G1 = S todos, sem ações extras; G2 = S só `chatbot-api`, com SEARCH → `can(S,"chatbot-api",SEARCH)`, `!can(S,"portal",SEARCH)`, `can(S,"portal",VIEW)`; `on(S)` contém SEARCH.
- `grupoInativoNaoConta` com restrição.
- `adminTudo`.
- [ ] **Step 2: Rodar e ver falhar** — `./mvnw test -Dfrontend.skip=true -Dtest=ServerAccessServiceTest`; Expected: FAIL.
- [ ] **Step 3: Implementar** — em `V2__grupos.sql`, logo após `access_group_server`, a tabela do spec 3.6 (sem arquivo novo de migração) (PK `(group_id, server_id, file)`, FK composta para `access_group_server(group_id, server_id) on delete cascade`). `findByMemberOrProfiles` passa a carregar `serverFiles` no `@EntityGraph`. `UserAccess` passa a guardar, por servidor, `Set<ServerAction> allFiles` (nulo se nenhum grupo sem restrição) e `Map<String, Set<ServerAction>> perFile`; `VIEW` sempre incluído.
- [ ] **Step 4: Rodar e ver passar** — `./mvnw test -Dfrontend.skip=true -Dtest='ServerAccessServiceTest,LogProxy*'` (o código de `LogProxyController`/`OpenStreams` ainda usa `can(long, ServerAction)` em `LogProxyController`/`OpenStreams`: troque esses usos por `can(id, null, action)` (união do servidor, o comportamento de hoje) só para compilar. A checagem por arquivo é da Task 10). Expected: PASS.
- [ ] **Step 5: Commit** — `git commit -m "feat: permissao por container no calculo de acesso"`

---

### Task 9: API e regras de grupo com containers escolhidos

**Files:**
- Modify: `group/GroupController.java`, `group/GroupService.java`, `audit/AdminAuditService.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/group/GroupControllerTest.java`

**Interfaces:**
- Consumes: `AccessGroup.getServerFiles()`, `ServerType` (Tasks 7–8).
- Produces:
  - `GroupRequest` ganha `Map<Long, Set<@NotBlank @Size(max = 100) String>> serverFiles` (opcional; ausente = `{}`).
  - `GroupView` ganha `Map<Long, List<String>> serverFiles` (só servidores com restrição; listas ordenadas).
  - `AdminAuditService.GROUP_SERVER_FILES_CHANGED = "GROUP_SERVER_FILES_CHANGED"`; `details` = `"<servidor>: a, b"` ou `"<servidor>: todos"`.

- [ ] **Step 1: Testes que falham**
- `criaComContainers`: servidor DOCKER D; `serverIds=[D]`, `serverFiles={D:["chatbot-api"]}` → view com `serverFiles[D]==["chatbot-api"]`; auditoria `GROUP_SERVER_FILES_CHANGED` com `"D: chatbot-api"`.
- `chaveForaDeServerIds` → 400 `{"error":"INVALID_SERVER_FILES"}`.
- `restricaoEmTomcat` → 400 `INVALID_SERVER_FILES`.
- `listaVaziaEhTodos`: `{D:[]}` = sem restrição; a view não traz `D`.
- `trocarContainersAvisaMembros`: mudar de `[a,b]` para `[a]` publica `GroupAccessChangedEvent` com os membros (diretos e por perfil).
- `removerServidorComRestricao` (Review Focus 5): grupo com D restrito; `update` sem D → 200, `access_group_server_file` sem linhas de D.
- `excluirServidorComRestricao`: `DELETE /api/servers/{D}` → 200 e o grupo continua válido.
- [ ] **Step 2: Rodar e ver falhar** — `./mvnw test -Dfrontend.skip=true -Dtest=GroupControllerTest`; Expected: FAIL.
- [ ] **Step 3: Implementar** — no `update`, primeiro remover de `serverFiles` as entradas de servidores que saíram, depois `servers.retainAll`, e então substituir as entradas restantes pelas do request. Quem muda a restrição de um servidor entra em `affected` como um servidor removido (todos os membros antigos e novos).
- [ ] **Step 4: Rodar e ver passar** — Expected: PASS.
- [ ] **Step 5: Commit** — `git commit -m "feat: escolha de containers no grupo"`

---

### Task 10: Proxy e corte de streams por container

**Files:**
- Modify: `logs/LogProxyController.java`, `logs/OpenStreams.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/logs/LogProxyControllerTest.java`, `LogProxyRevocationTest.java`

**Interfaces:**
- Consumes: `UserAccess.canSee(id, file)`, `can(id, file, action)` (Task 8).
- Produces: `OpenStreams.register(InputStream in, String username, long serverId, String file, ServerAction action)`.

- [ ] **Step 1: Testes que falham** (com `FakeAgent` respondendo `/api/files` com `chatbot-api` e `portal`)
- `listaFiltrada`: usuário restrito a `chatbot-api` → `GET /api/servers/{D}/files` devolve só `chatbot-api`; o resto do JSON de cada item é preservado.
- `tailDeContainerNaoLiberado` → 404 `NOT_FOUND`, sem chamada ao agente (`requestCount` igual) e sem auditoria.
- `acaoNaoLiberadaNoContainer` → 403 `FORBIDDEN_ACTION`.
- `streamDeContainerNaoLiberado` → evento SSE `error` com `NOT_FOUND`.
- `revogacaoPorContainer` (Review Focus 3, em `LogProxyRevocationTest`): usuário com dois streams abertos (`chatbot-api` e `portal`); o admin restringe o grupo a `portal` → o stream de `chatbot-api` fecha (`awaitDisconnect`) e o de `portal` continua recebendo.
- Testes existentes de Tomcat continuam passando sem mudança.
- [ ] **Step 2: Rodar e ver falhar** — `./mvnw test -Dfrontend.skip=true -Dtest='LogProxy*'`; Expected: FAIL.
- [ ] **Step 3: Implementar** — `files`: depois de 2xx, parse do array JSON (Jackson do backend), filtro por `canSee(id, name)` e serialização de novo. `json`/`streamed` com `name != null` checam `canSee(id, name)` (senão 404) e `can(id, name, required)` (senão 403), inclusive na rechecagem pós-registro. `OpenStreams.onGroupAccessChanged` usa `granted.can(u.serverId, u.file, u.action)`.
- [ ] **Step 4: Rodar e ver passar** — `./mvnw test -Dfrontend.skip=true -Dtest='LogProxy*,ServerAccessServiceTest'`. Expected: PASS.
- [ ] **Step 5: Commit** — `git commit -m "feat: proxy e streams respeitam permissao por container"`

---

### Task 11: Front — tipo do servidor e visualizador

**Files:**
- Modify: `frontend/src/app/core/models.ts`, `frontend/src/app/admin/servers.component.ts`, `frontend/src/app/viewer/viewer.component.html`, `frontend/src/app/viewer/viewer.component.ts`
- Test: `frontend/src/app/admin/servers.component.spec.ts`, `frontend/src/app/viewer/viewer.component.spec.ts`

**Interfaces:**
- Produces: `type ServerType = 'TOMCAT' | 'DOCKER'`; `ServerSummary.type: ServerType`; `ServerInput.type: ServerType`.

- [ ] **Step 1: Testes que falham**
- Servidores: o formulário tem o select "Tipo" (padrão Tomcat); com Docker, o campo de versão some e o `ServerInput` enviado tem `type:'DOCKER'` e `tomcatVersion` vazia; a lista mostra a coluna "Tipo" ("Tomcat"/"Docker").
- Visualizador: servidor DOCKER → cabeçalho "Docker" (e não "Tomcat …"), rótulo do seletor "Container"; Tomcat continua "Arquivo" e "Tomcat 10.1"; o texto vazio é "Escolha um servidor para ver os logs".
- [ ] **Step 2: Rodar e ver falhar** — `cd frontend && npx ng test --watch=false --include='src/app/admin/servers.component.spec.ts' --include='src/app/viewer/viewer.component.spec.ts'`; Expected: FAIL (Step 4 roda o mesmo comando).
- [ ] **Step 3: Implementar** — com signals, como o resto do componente.
- [ ] **Step 4: Rodar e ver passar** — Expected: PASS.
- [ ] **Step 5: Commit** — `git commit -m "feat: tipo docker nas telas de servidores e logs"`

---

### Task 12: Front — escolha de containers no grupo

**Files:**
- Modify: `frontend/src/app/core/models.ts`, `frontend/src/app/core/api.service.ts` (se precisar), `frontend/src/app/admin/groups.component.ts`, `frontend/src/app/admin/servers.component.ts`
- Test: `frontend/src/app/admin/groups.component.spec.ts`, `servers.component.spec.ts`

**Interfaces:**
- Consumes: `GroupView.serverFiles` / `GroupRequest.serverFiles` (Task 9); `ApiService.listFiles(serverId)` existente.
- Produces: `AccessGroup.serverFiles: Record<number, string[]>`; `GroupInput.serverFiles: Record<number, string[]>`.

- [ ] **Step 1: Testes que falham**
- Para cada servidor Docker selecionado no grupo aparece "Todos os containers" (padrão) / "Escolher". Ao escolher "Escolher", chama `listFiles(id)` e mostra os nomes como opções; o salvar envia `serverFiles: {id: [escolhidos]}`; com "Todos", não envia a chave.
- Servidor Tomcat selecionado: nada disso aparece.
- `listFiles` com erro: mostra o aviso "Agente fora do ar", os containers já gravados continuam marcados e há um campo para digitar um nome e adicioná-lo.
- Container gravado que não veio em `listFiles` aparece com a marca "não encontrado no agente" e pode ser desmarcado.
- Editar um grupo existente com `serverFiles` carrega o modo "Escolher" com os nomes.
- Tela Servidores: grupo que restringe o servidor aparece como "Nome do grupo (alguns containers)".
- [ ] **Step 2: Rodar e ver falhar** — `npx ng test --watch=false --include='src/app/admin/**'`; Expected: FAIL.
- [ ] **Step 3: Implementar** — estado com signals: `serverFiles = signal<Record<number, string[] | null>>({})` (`null` = todos). Para a tela Servidores, use o `groups` que o admin já recebe; se ele não indicar restrição, inclua na `Ref` do grupo dentro de `ServerSummary.groups` um `partial?: boolean`, preenchido no `ServerController` a partir de `serverFiles`, com teste no `ServerControllerTest`.
- [ ] **Step 4: Rodar e ver passar** — `npx ng test --watch=false --include='src/app/admin/**'` e, pelo `partial`, `cd backend && ./mvnw test -Dfrontend.skip=true -Dtest=ServerControllerTest`. Expected: PASS.
- [ ] **Step 5: Commit** — `git commit -m "feat: escolha de containers na tela de grupos"`

---

### Task 13: Documentação geral

**Files:**
- Modify: `README.md`

- [ ] **Step 1:** Na arquitetura, acrescentar o `logagent-docker` ao diagrama; nova seção "Containers Docker", que aponta para `docker-agent/README.md` e explica o cadastro (Tipo Docker, URL do agente, token); em "Grupos e permissões", explicar "Todos os containers" / "Escolher" e que tirar um container do grupo encerra os streams dele na hora.
- [ ] **Step 2: Commit** — `git commit -m "docs: logs de containers docker"`

---

### Task 14: Verificação completa

- [ ] **Step 1:** Apagar o H2 local de desenvolvimento, se existir (`backend/data/`), por causa da mudança em `V1`/`V2`.
- [ ] **Step 2:** `cd docker-agent && ./mvnw verify`. Expected: BUILD SUCCESS.
- [ ] **Step 3:** `cd backend && ./mvnw verify` (inclui `npm ci`, `ng build` e todos os testes do backend). Expected: BUILD SUCCESS.
- [ ] **Step 4:** `cd frontend && npx ng test --watch=false`. Expected: todos passam.
- [ ] **Step 5:** `cd agent && mvn verify` (o agente Tomcat não mudou; confirma que nada quebrou). Expected: BUILD SUCCESS.
- [ ] **Step 6:** Corrigir o que falhar, rodar de novo o comando que falhou e commitar as correções (`fix: ...`).
