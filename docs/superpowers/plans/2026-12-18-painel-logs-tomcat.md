# Painel de logs do Tomcat — Plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Painel web único onde usuários logados leem o `catalina.out` e os
`catalina.AAAA-MM-DD.log` de 6 a 20 servidores Tomcat 9/10, sem acesso SSH.

**Architecture:** Três peças num monorepo.
- `agent/`: um `.war` em Java 8 com servlet puro, instalado em cada Tomcat.
  Lê a pasta `logs` e expõe uma API REST/SSE protegida por token.
- `backend/`: Spring Boot 3 central. Cuida de usuários, cadastro de
  servidores e auditoria, e repassa as chamadas aos agentes.
- `frontend/`: Angular, servido pelo próprio backend.

**Tech Stack:**
- Agente: Java 8 (`--release 8`), `javax.servlet-api` 4.0.1 (provided),
  Jackson 2.17, JUnit 5, `tomcat-embed-core` 9.0.x (somente testes).
- Backend: Java 21, Spring Boot 3.x (web, security, data-jpa, validation),
  Flyway, H2 (padrão) ou PostgreSQL, `java.net.http.HttpClient`.
- Frontend: Angular (versão estável atual, standalone), Angular Material,
  CDK virtual scroll.

**Spec:** [docs/superpowers/specs/2026-12-18-painel-logs-tomcat-design.md](../specs/2026-12-18-painel-logs-tomcat-design.md)

## Global Constraints

- Agente compila e roda em **Java 8**: build com `<maven.compiler.release>8</maven.compiler.release>`; sem APIs posteriores (nada de `var`, `List.of`, `Files.readString`, `String.isBlank`).
- Agente usa `javax.servlet`; para Tomcat 10 vai em `webapps-javaee/` ou numa versão convertida pelo Apache Tomcat Migration Tool for Jakarta EE.
- Agente: **somente leitura** na pasta de logs; nunca escreve, apaga ou renomeia.
- Arquivos expostos: apenas nomes que casam com `^catalina(\.out|\.\d{4}-\d{2}-\d{2}\.log)$`, resolvidos dentro de `logs.dir`.
- Timestamp do Tomcat: `dd-MMM-yyyy HH:mm:ss.SSS`, `Locale.ENGLISH` (ex.: `18-Dec-2026 14:05:43.998`); o formato pode ser configurado no agente (`timestamp.pattern`).
- Configuração do agente (padrões): `logs.dir=${catalina.base}/logs`, `charset=UTF-8`, `max.lines=10000`, `max.scan.bytes=268435456` (256 MiB), `max.streams=10`, `auth.token` (obrigatório; sem ele o agente responde 503 em tudo).
- Agente: toda requisição exige `Authorization: Bearer <auth.token>`, senão 401.
- Backend: papéis `ADMIN` e `LEITOR`; todo usuário logado vê todos os servidores.
- Status online/offline: timeout de 3 s, cache de 30 s.
- Frontend: no máximo 20.000 linhas em memória no modo ao vivo (descarta as mais antigas).
- Commits: Conventional Commits, título curto em português, sem corpo, com a linha `Co-Authored-By: Claude Opus 5.5 <noreply@anthropic.com>`.
- Fora do escopo: ver o log de um Tomcat parado, outros arquivos da pasta `logs`, permissões por servidor, AD/LDAP/SSO.

## Review Focus

1. **Nome de arquivo malicioso** (`../conf/tomcat-users.xml`, `catalina.out%2F..%2F..`, `catalina.2026-12-18.log.gz`): o agente responde 404, sem ler nada fora de `logs.dir`. Teste na Task 2 e na Task 6.
2. **`catalina.out` truncado por `logrotate copytruncate` durante o modo ao vivo**: o follower recomeça do início, envia o evento `reset` e não fica parado esperando o arquivo voltar ao tamanho antigo. Teste na Task 5.
3. **Navegador fecha a aba no modo ao vivo**: o backend fecha a conexão com o agente, e o agente encerra a tarefa agendada e libera a vaga de `max.streams`. Sem isso, threads vazam no Tomcat monitorado. Teste na Task 6 (agente) e na Task 10 (backend).
4. **Arquivo em ISO-8859-1, ou com bytes inválidos para o charset**: nenhuma exceção; os caracteres inválidos viram `\uFFFD`. Teste na Task 3.
5. **Agente offline ou lento** ao listar arquivos, ao fazer tail ou no meio do stream: o backend responde 502 com `{"error":"AGENT_UNAVAILABLE"}` em até ~3 s (no stream, fecha a conexão), e o frontend mostra que o servidor está offline. Teste na Task 10 e na Task 13.

---

## Estrutura de arquivos

```
agent/
  pom.xml                                    (packaging war, finalName logagent)
  build-jakarta.sh                           (gera logagent-jakarta.war)
  src/main/webapp/WEB-INF/web.xml
  src/main/java/br/isgh/logtomcat/agent/
    AgentConfig.java          leitura de configuração
    LogFiles.java             listagem e validação de nomes de arquivo
    LogEntry.java             entrada (timestamp, nível, texto multilinha)
    EntryParser.java          detecta início de entrada e agrupa linhas
    TailReader.java           últimas N linhas, lendo do fim
    LogSearcher.java          filtro por texto/regex/intervalo
    LogFollower.java          lógica de "ao vivo" (poll, reset, rotated)
    web/AgentContextListener.java   cria AgentConfig, LogFiles e o executor
    web/AuthFilter.java
    web/ApiServlet.java       roteia /api/*
    web/StreamHandler.java    SSE com AsyncContext
    web/Json.java
  src/test/java/...           um teste por classe + ApiIT (Tomcat embutido)
backend/
  pom.xml
  src/main/resources/application.yml, db/migration/V1__schema.sql
  src/main/java/br/isgh/logtomcat/
    LogTomcatApplication.java
    security/  SecurityConfig, AuthController, AppUserDetailsService, AdminBootstrap
    user/      AppUser, Role, UserRepository, UserController
    server/    Server, ServerRepository, ServerController, TokenCipher, ServerStatusService
    agent/     AgentClient, AgentUnavailableException
    logs/      LogProxyController
    audit/     AuditEvent, AuditRepository, AuditService, AuditController
  src/test/java/br/isgh/logtomcat/support/FakeAgent.java   agente falso (com.sun.net.httpserver)
frontend/
  proxy.conf.json
  src/app/
    core/      auth.service.ts, auth.guard.ts, admin.guard.ts, api.service.ts, models.ts
    login/     login.component.ts
    viewer/    viewer.component.ts, log-lines.component.ts, log-format.ts, live-stream.service.ts
    admin/     servers.component.ts, users.component.ts, audit.component.ts
    app.routes.ts, app.config.ts, shell.component.ts
README.md
```

### Contratos HTTP (referência para todas as tasks)

**Agente** (contexto `/logagent`, todas as rotas sob `/api`):

| Rota | Resposta 200 |
|---|---|
| `GET /api/info` | `{"agentVersion":"1.0.0","logsDir":"...","serverInfo":"Apache Tomcat/9.0.x"}` |
| `GET /api/files` | `[{"name":"catalina.2026-12-18.log","size":1234,"lastModified":1734530000000}]`, do mais novo para o mais antigo; `catalina.out` sempre primeiro, se existir |
| `GET /api/files/{name}/tail?lines=N` | `{"lines":["..."]}`, com N limitado a `[1, max.lines]` (padrão 500) |
| `GET /api/files/{name}/search?text=&regex=false&from=&to=&limit=` | `{"entries":[{"timestamp":"2026-12-18T14:05:43.998","level":"SEVERE","text":"linha1\nlinha2"}],"truncated":false}`; `from`/`to` em `yyyy-MM-dd'T'HH:mm[:ss]` (hora local do servidor); `limit` padrão 1000, máximo `max.lines` |
| `GET /api/files/{name}/stream` | `text/event-stream`; eventos `lines` (data: array JSON de strings), `reset` (data `{}`), `rotated` (data `{"file":"catalina.2026-12-19.log"}`); comentário `: ping` a cada 15 s |
| `GET /api/files/{name}/download` | bytes do arquivo, `Content-Disposition: attachment` |

Erros do agente: `400 {"error":"BAD_REQUEST","message":...}` (regex inválida, data inválida), `401`, `404 {"error":"NOT_FOUND"}`, `429 {"error":"TOO_MANY_STREAMS"}`, `503 {"error":"NOT_CONFIGURED"}`.

**Backend** (mesma origem do frontend, sessão por cookie + CSRF via cookie `XSRF-TOKEN` / header `X-XSRF-TOKEN`):

| Rota | Quem | Descrição |
|---|---|---|
| `POST /api/auth/login` `{username,password}` | público | 200 `{username,role}` ou 401 |
| `POST /api/auth/logout` | logado | 204 |
| `GET /api/auth/me` | logado | `{username,role}` ou 401 |
| `GET /api/users`, `POST /api/users` `{username,password,role}`, `PUT /api/users/{id}` `{role,active}`, `POST /api/users/{id}/password` `{password}` | ADMIN | gestão de usuários |
| `GET /api/servers` | logado | `[{id,name,baseUrl,tomcatVersion,status:"ONLINE"\|"OFFLINE"}]` (sem token) |
| `POST/PUT /api/servers[/{id}]` `{name,baseUrl,tomcatVersion,token}`, `DELETE /api/servers/{id}` | ADMIN | em `PUT`, `token` vazio mantém o atual |
| `POST /api/servers/{id}/test` | ADMIN | `{ok:true,info:{...}}` ou `{ok:false,error:"..."}` |
| `GET /api/servers/{id}/files[/{name}/tail\|search\|stream\|download]` | logado | repassa ao agente; 502 `{"error":"AGENT_UNAVAILABLE"}` se o agente falhar |
| `GET /api/audit?username=&serverId=&page=0&size=50` | ADMIN | página de `{at,username,serverName,file,action}`, do mais novo para o mais antigo |

---

## Fase 1 — Agente

### Task 1: Projeto do agente, configuração e listagem de arquivos

**Files:**
- Create: `.gitignore`, `agent/pom.xml`, `agent/src/main/java/br/isgh/logtomcat/agent/AgentConfig.java`, `.../agent/LogFiles.java`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/LogFilesTest.java`, `AgentConfigTest.java`

**Interfaces:**
- Produces:
  - `AgentConfig.from(Properties props, Map<String,String> env, String catalinaBase)`. Prioridade: env `LOGAGENT_<CHAVE_MAIUSCULA_COM_UNDERSCORE>` > props > padrões das Global Constraints.
  - Getters de `AgentConfig`: `Path logsDir()`, `Charset charset()`, `int maxLines()`, `long maxScanBytes()`, `int maxStreams()`, `String authToken()` (pode ser `null`), `String timestampPattern()`.
  - `LogFiles(Path logsDir)` com:
    - `List<LogFileInfo> list()` (ordenação do contrato);
    - `Optional<Path> resolve(String name)` (vazio se o nome for inválido ou o arquivo não existir).
  - `LogFileInfo` com os campos `name`, `size`, `lastModified`.

- [ ] **Step 1:** `git init` na raiz. Criar o `.gitignore` (`target/`, `node_modules/`, `dist/`, `*.db`, `.angular/`) e o `agent/pom.xml`:
  - packaging `war`, `finalName` `logagent`, `maven.compiler.release` 8;
  - dependências `javax.servlet:javax.servlet-api:4.0.1` (provided), `com.fasterxml.jackson.core:jackson-databind:2.17.x`, JUnit Jupiter 5.10.x (test), `org.apache.tomcat.embed:tomcat-embed-core:9.0.x` (test);
  - `maven-war-plugin` com `failOnMissingWebXml=false`.
- [ ] **Step 2: Testes que falham**

```java
// LogFilesTest (usa @TempDir com: catalina.out, catalina.2026-12-17.log, catalina.2026-12-18.log,
//   localhost.2026-12-18.log, catalina.2026-12-18.log.gz; e ../segredo.txt fora do dir)
@Test void listaSoCatalinaComOutPrimeiroEDepoisMaisNovo() {
  assertEquals(Arrays.asList("catalina.out","catalina.2026-12-18.log","catalina.2026-12-17.log"), nomes(files.list()));
}
@Test void resolveRecusaNomesInvalidos() {
  for (String n : Arrays.asList("../segredo.txt","catalina.out/../../segredo.txt","localhost.2026-12-18.log",
                                "catalina.2026-12-18.log.gz","CATALINA.OUT","", "catalina.2026-12-19.log"))
    assertFalse(files.resolve(n).isPresent(), n);
}
@Test void resolveAceitaValido() { assertTrue(files.resolve("catalina.out").isPresent()); }
// AgentConfigTest
@Test void padroes() { /* from(new Properties(), emptyMap, "/opt/t") -> logsDir=/opt/t/logs, maxLines=10000,
  maxScanBytes=268435456, maxStreams=10, charset UTF-8, authToken null */ }
@Test void envSobrepoeProps() { /* props max.lines=5, env LOGAGENT_MAX_LINES=7 -> 7 */ }
```

- [ ] **Step 3:** `cd agent && mvn -q test`. Esperado: falha de compilação/teste.
- [ ] **Step 4:** Implementar. Em `resolve`:
  - validar o nome com a regex das Global Constraints;
  - fazer `logsDir.resolve(name).normalize()`, exigir `startsWith(logsDir)` e `Files.isRegularFile`.
- [ ] **Step 5:** `mvn -q test`. Esperado: tudo passa.
- [ ] **Step 6:** Commit, incluindo `docs/superpowers/` (spec e plano): `feat: cria agente com configuração e listagem de logs`

### Task 2: Parser de entradas do log

**Files:**
- Create: `agent/src/main/java/br/isgh/logtomcat/agent/LogEntry.java`, `EntryParser.java`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/EntryParserTest.java`

**Interfaces:**
- Produces:
  - `EntryParser(String timestampPattern)` com:
    - `LocalDateTime parseTimestamp(String line)`: `null` se a linha não começa com timestamp;
    - `String parseLevel(String line)`: o token logo após o timestamp, se for `SEVERE|WARNING|INFO|CONFIG|FINE|FINER|FINEST`; senão `null`.
  - `LogEntry` com `LocalDateTime timestamp` (pode ser `null`), `String level`, `String text` (linhas unidas com `\n`), e o método `LogEntry append(String line)`.

- [ ] **Step 1: Testes que falham**

```java
EntryParser p = new EntryParser("dd-MMM-yyyy HH:mm:ss.SSS");
@Test void timestamp() { assertEquals(LocalDateTime.of(2026,12,18,14,5,43,998_000_000),
    p.parseTimestamp("18-Dec-2026 14:05:43.998 SEVERE [main] x")); }
@Test void semTimestamp() { assertNull(p.parseTimestamp("\tat com.x.Y.z(Y.java:42)")); assertNull(p.parseTimestamp("")); }
@Test void nivel() { assertEquals("SEVERE", p.parseLevel("18-Dec-2026 14:05:43.998 SEVERE [main] x"));
                     assertNull(p.parseLevel("18-Dec-2026 14:05:43.998 [main] x")); }
@Test void independeDoLocaleDaJvm() { Locale.setDefault(new Locale("pt","BR")); /* "Dec" ainda é reconhecido */ }
```

- [ ] **Step 2:** `mvn -q test -Dtest=EntryParserTest`. Esperado: FAIL.
- [ ] **Step 3:** Implementar com `DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH)`, aplicado ao prefixo da linha com o mesmo comprimento do padrão; em caso de exceção, retornar `null`.
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: adiciona parser de entradas do catalina`

### Task 3: Tail (últimas N linhas)

**Files:**
- Create: `agent/src/main/java/br/isgh/logtomcat/agent/TailReader.java`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/TailReaderTest.java`

**Interfaces:**
- Produces: `TailReader(Charset charset)`, com `List<String> tail(Path file, int n)`, em ordem cronológica.

- [ ] **Step 1: Testes que falham**

```java
@Test void ultimasN() { /* arquivo "a\nb\nc\nd\n" -> tail(2) == [c, d] */ }
@Test void semQuebraNoFim() { /* "a\nb\nc" -> tail(2) == [b, c] */ }
@Test void menosLinhasQueN() { /* "a\n" -> tail(500) == [a] */ }
@Test void vazio() { /* "" -> [] */ }
@Test void crlf() { /* "a\r\nb\r\n" -> [a, b] */ }
@Test void linhaMaiorQueBloco() { /* linha de 100_000 chars + "\nfim\n" -> tail(2) devolve a linha inteira e "fim" */ }
@Test void iso88591EBytesInvalidos() { /* bytes "ação" em ISO-8859-1 lidos com charset ISO -> "ação";
     lidos com UTF-8 -> contém '\uFFFD' e não lança exceção */ }
@Test void naoLeArquivoInteiro() { /* arquivo esparso de 2 GB (RandomAccessFile.setLength) com "x\ny\n" no fim:
     tail(2) == [x, y] em < 1 s */ }
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar com `RandomAccessFile`, lendo blocos de 64 KiB do fim para o início até contar N+1 quebras `\n`. Depois decodificar só o trecho final com `CharsetDecoder` em modo `REPLACE` e remover os `\r` finais.
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: adiciona leitura das últimas linhas do log`

### Task 4: Busca por texto e intervalo

**Files:**
- Create: `agent/src/main/java/br/isgh/logtomcat/agent/LogSearcher.java`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/LogSearcherTest.java`

**Interfaces:**
- Consumes: `EntryParser`, `LogEntry` (Task 2).
- Produces:
  - `LogSearcher(EntryParser parser, Charset charset, long maxScanBytes)`;
  - `SearchResult search(Path file, SearchQuery q)`;
  - `SearchQuery` com `String text` (pode ser `null`), `boolean regex`, `LocalDateTime from` e `to` (ambos podem ser `null`), `int limit`;
  - `SearchResult` com `List<LogEntry> entries` e `boolean truncated`;
  - `SearchQuery.compile()` lança `IllegalArgumentException` se a regex for inválida.

- [ ] **Step 1: Testes que falham** (arquivo de exemplo com 4 entradas, sendo uma SEVERE com stack trace de 3 linhas)

```java
@Test void textoDevolveEntradaInteira() { /* text="NullPointer" -> 1 entrada cujo text contém as 3 linhas "\tat ..." */ }
@Test void textoCaseInsensitive() { /* "nullpointer" encontra */ }
@Test void textoCasaEmLinhaDoStackTrace() { /* text="Servico.java:42" -> devolve a entrada SEVERE */ }
@Test void regex() { /* regex=true, "SEVERE|WARNING" -> 2 entradas */ }
@Test void regexInvalida() { assertThrows(IllegalArgumentException.class, () -> q("([", true).compile()); }
@Test void intervalo() { /* from=14:00, to=14:30 -> só entradas dentro; to é inclusivo */ }
@Test void intervaloIgnoraEntradaSemTimestampNoInicio() { /* arquivo que começa com "\tat ..." */ }
@Test void limit() { /* limit=1 -> 1 entrada, truncated=true */ }
@Test void maxScanBytes() { /* maxScanBytes=100 num arquivo maior -> truncated=true, sem exceção */ }
@Test void semFiltros() { /* devolve as primeiras `limit` entradas */ }
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar com leitura sequencial (`BufferedReader` sobre o decoder em modo `REPLACE`):
  - Agrupar as linhas em entradas: uma nova entrada começa quando `parseTimestamp != null`.
  - Avaliar cada entrada completa: texto e/ou regex com `Pattern.CASE_INSENSITIVE`, e intervalo comparando o timestamp.
  - Parar em `limit` resultados ou quando os bytes lidos passarem de `maxScanBytes`.
  - Otimização: se `to != null` e o timestamp da entrada for maior que `to`, parar sem marcar `truncated`.
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: adiciona busca por texto e intervalo no log`

### Task 5: Lógica do modo ao vivo

**Files:**
- Create: `agent/src/main/java/br/isgh/logtomcat/agent/LogFollower.java`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/LogFollowerTest.java`

**Interfaces:**
- Consumes: `LogFiles` (Task 1).
- Produces:
  - `LogFollower(LogFiles files, String fileName, Charset charset, Supplier<LocalDate> today)`; ele começa no fim do arquivo;
  - `List<FollowEvent> poll()`, chamado a cada ~1 s pelo `StreamHandler`;
  - `FollowEvent` com `Type type` (`LINES`, `RESET`, `ROTATED`), `List<String> lines` e `String file`.

- [ ] **Step 1: Testes que falham**

```java
@Test void semNovidade() { assertTrue(f.poll().isEmpty()); }
@Test void linhasNovas() { /* append "x\ny\n" -> [LINES [x,y]] */ }
@Test void linhaIncompletaEsperaQuebra() { /* append "x" -> []; append "yz\n" -> [LINES [xyz]] */ }
@Test void truncadoCopytruncate() { /* arquivo encolhe para 0 e recebe "novo\n" -> [RESET, LINES [novo]] */ }
@Test void rotacaoDoDia() { /* seguindo catalina.2026-12-18.log, today=19/12 e catalina.2026-12-19.log existe
     -> [ROTATED file=catalina.2026-12-19.log]; os polls seguintes não repetem ROTATED */ }
@Test void catalinaOutNuncaRotaciona() { /* seguindo catalina.out com today avançado -> sem ROTATED */ }
@Test void arquivoSumiu() { /* arquivo apagado -> poll() devolve [] sem exceção */ }
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar guardando `position` e um buffer de bytes da linha incompleta.
  - Se `size < position`: limpar o buffer e voltar `position` a 0, emitindo `RESET`.
  - `ROTATED` é emitido uma vez quando `fileName` termina em `.log` e existe `catalina.<today>.log` diferente de `fileName`.
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: adiciona acompanhamento ao vivo do log`

### Task 6: Camada HTTP do agente (servlet, auth, SSE)

**Files:**
- Create: `agent/src/main/webapp/WEB-INF/web.xml`, `.../agent/web/AgentContextListener.java`, `AuthFilter.java`, `ApiServlet.java`, `StreamHandler.java`, `Json.java`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/web/ApiIT.java` (Tomcat 9 embutido numa porta aleatória, `logs.dir` em `@TempDir`)

**Interfaces:**
- Consumes: Tasks 1–5.
- Produces: o contrato HTTP do agente, conforme a tabela acima.
  - `AgentContextListener` guarda no `ServletContext`: o atributo `logagent.config`, `logagent.files` e um `ScheduledExecutorService` de 2 threads daemon com nome `logagent-follow`.
  - A configuração vem de `${catalina.base}/conf/logagent.properties` (se existir) e das variáveis de ambiente `LOGAGENT_*`.
  - Em `contextDestroyed`, o listener chama `shutdownNow()` no executor.

- [ ] **Step 1: Testes que falham** (`ApiIT`, usando `HttpURLConnection`)

```java
@Test void semTokenDa401() / tokenErradoDa401()
@Test void semTokenConfiguradoDa503()
@Test void info() { /* 200, serverInfo começa com "Apache Tomcat/9" */ }
@Test void files() { /* JSON com catalina.out primeiro */ }
@Test void tail() { /* lines=2 -> {"lines":[...2]}; lines=999999 é limitado a max.lines; lines=abc -> 400 */ }
@Test void search() { /* text=SEVERE -> entries com timestamp ISO "2026-12-18T14:05:43.998"; regex "([" -> 400;
                        from=lixo -> 400 */ }
@Test void traversal() { /* GET /api/files/..%2Fconf%2Ftomcat-users.xml/tail e
                           /api/files/catalina.out%2F..%2F..%2Fx/tail -> 404, nunca 200 */ }
@Test void download() { /* bytes idênticos, Content-Disposition attachment; filename="catalina.out" */ }
@Test void streamRecebeLinhas() { /* abre stream, append "nova\n", lê "event: lines" com ["nova"] em até 3 s */ }
@Test void streamLiberaVagaAoDesconectar() { /* max.streams=1; abre e fecha o stream; um novo stream em até 3 s
                                               recebe 200 (não 429) */ }
@Test void streamAcimaDoLimiteDa429()
```

- [ ] **Step 2:** `mvn -q verify`. Esperado: FAIL.
- [ ] **Step 3:** Implementar:
  - Na resposta JSON, serializar o `timestamp` sempre com `yyyy-MM-dd'T'HH:mm:ss.SSS` (não usar `LocalDateTime.toString()`, que omite os milissegundos zerados).
  - O `AuthFilter` compara tokens com `MessageDigest.isEqual`.
  - O `ApiServlet` (mapeado em `/api/*`, `asyncSupported=true`) analisa `getPathInfo()` já decodificado e usa `LogFiles.resolve` para os nomes, que devolve 404 quando o nome é inválido.
  - O `StreamHandler`:
    - controla `max.streams` com um `AtomicInteger`;
    - faz `startAsync()` com timeout 0 e agenda `poll()` a cada 1 s e `: ping` a cada 15 s;
    - em qualquer `IOException` de escrita, em `onError` ou em `onComplete`, cancela o agendamento, decrementa o contador e completa o contexto, uma única vez (`AtomicBoolean`).
- [ ] **Step 4:** `mvn -q verify`. Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: expõe API http e stream sse do agente`

### Task 7: Versão Jakarta e instalação do agente

**Files:**
- Create: `agent/build-jakarta.sh`, `agent/README.md`

- [ ] **Step 1:** Escrever o `build-jakarta.sh`:
  - baixar (se ainda não estiver em `agent/target/`) o `jakartaee-migration-1.0.x-shaded.jar` da Apache;
  - executar `java -jar <jar> target/logagent.war target/logagent-jakarta.war`.
- [ ] **Step 2:** Verificar: `mvn -q package && ./build-jakarta.sh`. Os dois `.war` devem existir em `target/`, e `unzip -p target/logagent-jakarta.war WEB-INF/classes/br/isgh/logtomcat/agent/web/ApiServlet.class | strings | grep -c jakarta/servlet` deve ser maior que 0.
- [ ] **Step 3:** No `agent/README.md`, explicar a instalação:
  - **Tomcat 9:** copiar `logagent.war` para `webapps/`.
  - **Tomcat 10:** copiar `logagent.war` para `webapps-javaee/` ou `logagent-jakarta.war` (renomeado para `logagent.war`) para `webapps/`.
  - Criar `conf/logagent.properties` com `auth.token` e, se necessário, `charset`.
  - Exemplo de `RemoteAddrValve` em `conf/Catalina/localhost/logagent.xml`, liberando só o IP do backend.
  - Teste rápido com `curl -H "Authorization: Bearer ..." http://host:8080/logagent/api/info`.
- [ ] **Step 4:** Verificação manual (registrar o resultado no commit ou na PR): subir o `.war` num Tomcat 10 real (ou em `docker run tomcat:10.1`) e conferir que `/logagent/api/info` responde 200.
- [ ] **Step 5:** Commit: `build: gera war jakarta e documenta instalação do agente`

## Fase 2 — Backend central

### Task 8: Projeto do backend, esquema e autenticação

**Files:**
- Create: `backend/pom.xml`, `application.yml`, `db/migration/V1__schema.sql`, `LogTomcatApplication.java`, `security/*`, `user/AppUser.java`, `user/Role.java`, `user/UserRepository.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/security/AuthControllerTest.java`

**Interfaces:**
- Produces:
  - O esquema `V1__schema.sql`:

```sql
create table app_user (id bigint generated by default as identity primary key, username varchar(100) not null unique,
  password_hash varchar(100) not null, role varchar(10) not null, active boolean not null default true);
create table server (id bigint generated by default as identity primary key, name varchar(100) not null unique,
  base_url varchar(500) not null, tomcat_version varchar(20), token_enc varchar(500) not null);
create table audit_event (id bigint generated by default as identity primary key, at timestamp not null,
  username varchar(100) not null, server_id bigint, server_name varchar(100) not null,
  file varchar(100), action varchar(20) not null);
create index ix_audit_at on audit_event(at desc);
```

  - `Role` com os valores `ADMIN` e `LEITOR`; `AppUser` é a entidade JPA de `app_user`.
  - Usuário atual nos controllers via `Authentication.getName()`.
  - `application.yml`:
    - H2 em arquivo `./data/logtomcat` por padrão;
    - perfil `postgres` lendo `DB_URL`, `DB_USER` e `DB_PASSWORD`;
    - `server.servlet.session.timeout: 8h`.
  - O `AdminBootstrap` cria o usuário ADMIN com `LOGTOMCAT_ADMIN_USER` e `LOGTOMCAT_ADMIN_PASSWORD` quando `app_user` está vazia.

- [ ] **Step 1:** Gerar o projeto: Spring Boot 3.x, Java 21, dependências web, security, data-jpa, validation, flyway, h2, postgresql (runtime) e spring-security-test.
- [ ] **Step 2: Testes que falham** (`@SpringBootTest` + `MockMvc`)

```java
@Test void loginOk() { /* POST /api/auth/login com csrf() e admin/senha -> 200 {"username":"admin","role":"ADMIN"} */ }
@Test void loginSenhaErrada() { /* 401 */ }
@Test void loginUsuarioInativo() { /* 401 */ }
@Test void meSemSessao() { /* GET /api/auth/me -> 401 (não redireciona para página de login) */ }
@Test void meComSessao() { /* 200 */ }
@Test void postSemCsrfDa403() { /* POST /api/auth/logout sem token CSRF -> 403 */ }
@Test void bootstrapCriaAdminSoQuandoVazio()
```

- [ ] **Step 3:** Esperado: FAIL.
- [ ] **Step 4:** Implementar o `SecurityConfig`:
  - Sessão HTTP.
  - `CookieCsrfTokenRepository.withHttpOnlyFalse()` com `CsrfTokenRequestAttributeHandler`, para o Angular ler o cookie `XSRF-TOKEN`.
  - Regras de acesso:
    - `/api/auth/login` liberado;
    - `/api/users/**`, `/api/audit/**`, `POST/PUT/DELETE /api/servers/**` e `/api/servers/*/test` exigem ADMIN;
    - o restante de `/api/**` exige autenticação;
    - o resto, que é o SPA estático, é liberado.
  - Usar `HttpStatusEntryPoint(UNAUTHORIZED)`.
  - O login é programático: `AuthenticationManager` + `HttpSessionSecurityContextRepository`.
  - Senhas com BCrypt.
- [ ] **Step 5:** `cd backend && ./mvnw -q test`. Esperado: PASS.
- [ ] **Step 6:** Commit: `feat: cria backend com login e esquema inicial`

### Task 9: Gestão de usuários e servidores

**Files:**
- Create: `user/UserController.java`, `server/Server.java`, `ServerRepository.java`, `ServerController.java`, `TokenCipher.java`, `ServerStatusService.java`, `agent/AgentClient.java`, `agent/AgentUnavailableException.java`
- Test: `UserControllerTest.java`, `ServerControllerTest.java`, `TokenCipherTest.java`, `support/FakeAgent.java`

**Interfaces:**
- Produces:
  - `TokenCipher(@Value("${LOGTOMCAT_SECRET_KEY}") String base64Key)`, com AES-256-GCM e IV aleatório prefixado:
    - `String encrypt(String plain)`;
    - `String decrypt(String enc)`.
  - `AgentClient`, com `HttpClient` do JDK, `connectTimeout` de 3 s e `Authorization: Bearer <token decifrado>`:
    - `HttpResponse<InputStream> get(Server s, String pathAndQuery, Duration timeout)`, que lança `AgentUnavailableException` em erro de I/O ou timeout;
    - `JsonNode info(Server s)`.
  - `ServerStatusService.status(Server s)` devolve `"ONLINE"` ou `"OFFLINE"`, com cache de 30 s por id e timeout de 3 s.
  - `FakeAgent` (teste): `com.sun.net.httpserver` com respostas programáveis por rota, opção de atraso e de stream.

- [ ] **Step 1: Testes que falham**

```java
// UserControllerTest
@Test void leitorNaoAcessaUsuarios() { /* GET /api/users como LEITOR -> 403 */ }
@Test void adminCriaUsuario() { /* POST -> 201; resposta não contém password_hash */ }
@Test void usernameDuplicado409() / senhaCurta400() { /* mínimo 8 caracteres */ }
@Test void adminNaoPodeDesativarASiMesmo() { /* PUT /api/users/{proprioId} {active:false} -> 400 */ }
// TokenCipherTest
@Test void idaEVolta() / cifrasDiferentesParaMesmoTexto()
// ServerControllerTest
@Test void listaNaoExpoeToken() { /* GET /api/servers -> nenhum campo token/tokenEnc */ }
@Test void statusOnlineEOffline() { /* FakeAgent ok -> ONLINE; URL apontando para porta fechada -> OFFLINE */ }
@Test void putComTokenVazioMantemToken()
@Test void testarConexao() { /* POST /api/servers/{id}/test -> {ok:true, info:{serverInfo:...}};
                               FakeAgent devolvendo 401 -> {ok:false, error:"Token recusado pelo agente"} */ }
@Test void leitorNaoCadastraServidor() { /* POST -> 403 */ }
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar conforme o contrato HTTP. Para a mensagem do `test`, usar:
  - `401` → "Token recusado pelo agente";
  - timeout ou conexão recusada → "Agente inacessível";
  - outros status → "Resposta inesperada: <status>".
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: adiciona cadastro de usuários e servidores`

### Task 10: Repasse dos logs e auditoria

**Files:**
- Create: `logs/LogProxyController.java`, `audit/AuditEvent.java`, `AuditRepository.java`, `AuditService.java`, `AuditController.java`
- Test: `LogProxyControllerTest.java` (com `FakeAgent`), `AuditControllerTest.java`

**Interfaces:**
- Consumes: `AgentClient`, `ServerRepository` (Task 9).
- Produces:
  - `AuditService.record(String username, Server s, String file, String action)`, com `action` sendo `LIST`, `TAIL`, `SEARCH`, `STREAM` ou `DOWNLOAD`;
  - as rotas de repasse e `/api/audit` do contrato.

- [ ] **Step 1: Testes que falham**

```java
@Test void tailRepassaQueryEResposta() { /* FakeAgent recebe /api/files/catalina.out/tail?lines=50 com o Bearer certo;
                                         o corpo volta idêntico; status 200 */ }
@Test void erro4xxDoAgenteEhRepassado() { /* agente 404 -> 404; agente 400 com body -> 400 com o mesmo body */ }
@Test void agenteForaDoAr502() { /* porta fechada -> 502 {"error":"AGENT_UNAVAILABLE"} */ }
@Test void agenteLento502EmAte4s() { /* FakeAgent atrasa 10 s em /tail -> 502 em < 4 s */ }
@Test void servidorInexistente404()
@Test void nomeDeArquivoEhCodificadoNaUrl() { /* name="../x" chega ao agente como ..%2Fx, nunca como caminho cru */ }
@Test void streamRepassaEventos() { /* FakeAgent emite "event: lines\ndata: [\"a\"]\n\n"; cliente lê o mesmo texto */ }
@Test void streamFechaAgenteQuandoClienteDesconecta() { /* cliente fecha; FakeAgent percebe a conexão fechada em < 5 s */ }
@Test void downloadRepassaHeaders() { /* Content-Disposition e Content-Type repassados */ }
@Test void auditoriaRegistra() { /* após tail como "joao" -> 1 audit_event(username=joao, action=TAIL, file=catalina.out) */ }
// AuditControllerTest
@Test void filtraPorUsuarioEOrdenaDesc() / leitorRecebe403()
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar:
  - Montar o caminho para o agente com `URLEncoder` no `{name}` e repassar a query string original.
  - Usar timeout de leitura de 3 s em tudo, exceto stream e download (sem timeout de leitura).
  - Responder com `StreamingResponseBody`, copiando o `InputStream` do agente com flush a cada leitura.
  - Quando a cópia lançar `IOException` (cliente saiu), fechar o `InputStream` do agente.
  - Configurar `spring.mvc.async.request-timeout: -1` para o stream.
  - Gravar a auditoria antes de abrir a resposta.
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: repassa logs dos agentes com auditoria`

## Fase 3 — Frontend

### Task 11: Projeto Angular, login e layout

**Files:**
- Create: `frontend/` (via CLI), `proxy.conf.json`, `src/app/core/*`, `login/login.component.ts`, `shell.component.ts`, `app.routes.ts`, `app.config.ts`
- Test: `auth.service.spec.ts`, `auth.guard.spec.ts`

**Interfaces:**
- Produces:
  - `models.ts` com os tipos:
    - `User {username:string; role:'ADMIN'|'LEITOR'}`;
    - `ServerSummary {id:number; name:string; baseUrl:string; tomcatVersion?:string; status:'ONLINE'|'OFFLINE'}`;
    - `LogFileInfo {name:string; size:number; lastModified:number}`;
    - `LogEntry {timestamp:string|null; level:string|null; text:string}`;
    - `SearchResult {entries:LogEntry[]; truncated:boolean}`.
  - `AuthService`:
    - `user = signal<User|null>`;
    - `login(u,p): Observable<User>`;
    - `logout()`;
    - `loadMe(): Promise<void>`, chamado via `provideAppInitializer`.
  - Guards `authGuard` (→ `/login`) e `adminGuard` (→ `/`).
  - `ApiService` com métodos tipados para cada rota do backend.
  - Rotas: `/login`; `/` (viewer); `/admin/servidores`, `/admin/usuarios` e `/admin/auditoria` com `adminGuard`.

- [ ] **Step 1:** Criar o projeto e configurar:
  - `npx @angular/cli@latest new frontend --routing --style=scss --skip-git`;
  - `ng add @angular/material`;
  - em `proxy.conf.json`, mandar `/api` para `http://localhost:8080`;
  - `provideHttpClient(withXsrfConfiguration({cookieName:'XSRF-TOKEN', headerName:'X-XSRF-TOKEN'}))`.
- [ ] **Step 2: Testes que falham**

```ts
it('login guarda o usuário', ...)          // HttpTestingController: POST /api/auth/login -> user() == {username:'ana',role:'LEITOR'}
it('loadMe com 401 deixa user null', ...)
it('authGuard redireciona para /login sem usuário', ...)
it('adminGuard bloqueia LEITOR', ...)
```

- [ ] **Step 3:** `ng test --watch=false`. Esperado: FAIL.
- [ ] **Step 4:** Implementar:
  - Login com usuário e senha, e mensagem "Usuário ou senha inválidos" em caso de 401.
  - Shell com barra superior (nome do usuário, links de admin só para ADMIN, botão Sair).
  - Interceptor: qualquer 401 fora de `/api/auth/*` limpa o usuário e navega para `/login`.
- [ ] **Step 5:** Esperado: PASS.
- [ ] **Step 6:** Commit: `feat: cria frontend com login e layout`

### Task 12: Visualizador — últimas linhas, filtro e download

**Files:**
- Create: `viewer/viewer.component.ts`, `viewer/log-lines.component.ts`, `viewer/log-format.ts`
- Test: `log-format.spec.ts`, `viewer.component.spec.ts`

**Interfaces:**
- Consumes: `ApiService`, `models.ts` (Task 11).
- Produces:
  - `levelClass(line: string): 'sev'|'warn'|''`, que reconhece ` SEVERE ` e ` ERROR ` como `sev` e ` WARNING ` / ` WARN ` como `warn`;
  - `highlight(line: string, term: string, regex: boolean): {text:string; hit:boolean}[]`;
  - `<app-log-lines [lines]="string[]" [term]="..." [regex]="..." [autoScroll]="boolean" (userScrolledUp)="...">`, com `cdk-virtual-scroll-viewport`, fonte monoespaçada e `white-space: pre`.

- [ ] **Step 1: Testes que falham**

```ts
it('levelClass', () => { expect(levelClass('18-Dec-2026 14:05:43.998 SEVERE [x] y')).toBe('sev'); expect(levelClass('\tat x')).toBe(''); });
it('highlight sem diferenciar maiúsculas', () => expect(highlight('Erro NULL aqui','null',false)).toEqual([{text:'Erro ',hit:false},{text:'NULL',hit:true},{text:' aqui',hit:false}]));
it('highlight com regex inválida não quebra', () => expect(highlight('a(b','(',true)).toEqual([{text:'a(b',hit:false}]));
it('ao escolher servidor carrega arquivos e seleciona o de hoje', ...)   // prefere catalina.<hoje>.log; senão catalina.out; senão o primeiro
it('modo últimas linhas chama tail com N', ...)
it('modo filtro envia text/regex/from/to e mostra aviso quando truncated', ...)   // "Resultado limitado: refine o filtro"
it('servidor OFFLINE mostra aviso e desabilita os controles', ...)       // "Servidor indisponível: o Tomcat pode estar fora do ar."
it('erro 502 mostra o mesmo aviso de servidor indisponível', ...)
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar a tela do spec §6.3:
  - seletores de servidor (com bolinha de status) e de arquivo;
  - modo (Ao vivo / Últimas N / Filtro), campo de texto, checkbox de regex e campos De/Até (`datetime-local`);
  - download via link `href` para `/api/servers/{id}/files/{name}/download`;
  - no modo filtro, as entradas são convertidas em linhas com `text.split('\n')`.

  Neste ponto, "Ao vivo" ainda fica desabilitado (vem na Task 13).
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: adiciona visualizador com tail e filtro`

### Task 13: Modo ao vivo

**Files:**
- Create: `viewer/live-stream.service.ts`
- Modify: `viewer/viewer.component.ts`
- Test: `live-stream.service.spec.ts`, `viewer.component.spec.ts`

**Interfaces:**
- Consumes: `ApiService`, `<app-log-lines>` (Task 12).
- Produces: `LiveStreamService.connect(serverId: number, file: string): Observable<LiveEvent>`.
  - Tipo `LiveEvent = {type:'lines'; lines:string[]} | {type:'reset'} | {type:'rotated'; file:string} | {type:'down'}`.
  - Usa `EventSource` em `/api/servers/{id}/files/{file}/stream`.
  - Unsubscribe chama `close()`.
  - `onerror` emite `down` e completa, sem reconexão automática do `EventSource`.

- [ ] **Step 1: Testes que falham** (com `EventSource` falso injetado por um token)

```ts
it('emite lines/reset/rotated a partir dos eventos SSE', ...)
it('unsubscribe fecha o EventSource', ...)
it('onerror emite down e fecha', ...)
it('buffer limita a 20000 linhas descartando as mais antigas', ...)
it('pausa acumula sem exibir e retomar exibe tudo', ...)
it('rotated troca o arquivo selecionado e reconecta', ...)
it('reset insere a linha "— arquivo reiniciado —"', ...)
it('down mostra "Conexão perdida" com botão Reconectar', ...)
it('texto no modo ao vivo filtra só na tela', ...)
it('trocar servidor/arquivo/modo ou sair da tela fecha o stream', ...)
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar.
  - O modo "Ao vivo" é o padrão ao abrir um arquivo: carrega primeiro `tail?lines=500` e depois conecta o stream.
  - Rolagem automática: ligada enquanto o usuário está no fim da lista; rolar para cima desliga; o botão "Ir para o fim" religa.
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: adiciona modo ao vivo no visualizador`

### Task 14: Telas de administração

**Files:**
- Create: `admin/servers.component.ts`, `admin/users.component.ts`, `admin/audit.component.ts`
- Test: um `.spec.ts` por componente

**Interfaces:**
- Consumes: `ApiService` (Task 11).

- [ ] **Step 1: Testes que falham**

```ts
// servers
it('lista servidores com status', ...)
it('salvar novo exige nome, URL e token', ...)
it('editar com token vazio envia token vazio (mantém o atual)', ...)
it('Testar conexão mostra serverInfo ou a mensagem de erro', ...)
it('excluir pede confirmação', ...)
// users
it('cria usuário com papel e senha mínima de 8', ...)
it('ativa/desativa e redefine senha', ...)
it('mostra erro 409 como "Usuário já existe"', ...)
// audit
it('filtra por usuário e servidor e pagina', ...)
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar com `mat-table`, formulários reativos em `MatDialog` e `mat-paginator`.
- [ ] **Step 4:** Esperado: PASS.
- [ ] **Step 5:** Commit: `feat: adiciona telas de administração`

## Fase 4 — Entrega

### Task 15: Empacotamento único e documentação

**Files:**
- Modify: `backend/pom.xml`, `frontend/angular.json`
- Create: `README.md`, `backend/src/main/java/br/isgh/logtomcat/SpaFallbackController.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/SpaFallbackControllerTest.java`

- [ ] **Step 1: Teste que falha**

```java
@Test void rotaDoSpaServeIndex() { /* GET /admin/servidores (sem extensão, fora de /api) -> forward:/index.html */ }
@Test void apiInexistenteContinua404() { /* GET /api/naoexiste -> 404, não index.html */ }
```

- [ ] **Step 2:** Esperado: FAIL.
- [ ] **Step 3:** Implementar e configurar o build:
  - `SpaFallbackController` com `@GetMapping("/{path:^(?!api)[^.]*}/**")` → `forward:/index.html`.
  - Adicionar o `frontend-maven-plugin` no `backend/pom.xml`, rodando `npm ci` e `ng build` e copiando `frontend/dist/frontend/browser` para `target/classes/static`.
- [ ] **Step 4:** `cd backend && ./mvnw -q verify`. Esperado: PASS, com `target/logtomcat-*.jar` contendo `static/index.html`.
- [ ] **Step 5:** Escrever o `README.md` com:
  - a visão geral (desenho da arquitetura);
  - um link para `agent/README.md`;
  - como rodar o backend: as variáveis `LOGTOMCAT_SECRET_KEY` (32 bytes em base64; gerar com `openssl rand -base64 32`), `LOGTOMCAT_ADMIN_USER`, `LOGTOMCAT_ADMIN_PASSWORD` e o perfil `postgres` opcional;
  - o aviso de que, com o Tomcat parado, o log não fica disponível.
- [ ] **Step 6:** Verificação ponta a ponta manual:
  1. Um Tomcat 9 local com o agente e `auth.token`.
  2. Backend: `java -jar`.
  3. Login como admin e cadastro do servidor; "Testar conexão" deve responder ok.
  4. Modo ao vivo: um `echo "18-Dec-2026 10:00:00.000 SEVERE [t] teste" >> catalina.out` deve aparecer em até 2 s, em vermelho.
  5. Filtrar "teste" deve achar a entrada; o download deve funcionar.
  6. A auditoria deve mostrar os acessos.
  7. Parar o Tomcat: em até 30 s o servidor deve aparecer OFFLINE com o aviso.
- [ ] **Step 7:** Commit: `build: empacota frontend no backend e documenta uso`
