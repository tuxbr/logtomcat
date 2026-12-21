# Agente standalone com controle do Tomcat e limpeza de logs — Plano de implementação

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Transformar o `logagent` num serviço standalone fora do Tomcat que lê logs, controla o serviço systemd do Tomcat e limpa logs, e expor isso no backend e no painel com permissões e auditoria.

**Architecture:** O módulo `agent/` passa a gerar um jar único que sobe um Tomcat 9 embutido (só como servidor HTTP) com os servlets atuais mais dois novos (`ControlServlet`, `CleanupServlet`). O controle chama `sudo -n systemctl …` por uma interface `Systemctl` substituível nos testes. O backend descobre as capacidades pelo `/api/info`, ganha três `ServerAction` e um `ServerControlController` que repassa ao agente e audita. O painel ganha uma barra de controle e um painel de limpeza no visualizador.

**Tech Stack:** Java 8 + Tomcat 9 embutido + Jackson (agente); Spring Boot / Java 25 (backend); Angular + Vitest (frontend).

**Spec:** `docs/superpowers/specs/2026-12-21-controle-do-tomcat-e-limpeza-de-logs-design.md`

## Global Constraints

- Agente: `maven.compiler.release` = `8`; nenhuma dependência nova além de `tomcat-embed-core` (já usada nos testes, versão `9.0.93`) passar a escopo de compilação.
- O agente nunca usa shell: `ProcessBuilder` com lista de argumentos; `service.name` vem só da configuração.
- Comandos exatos: `sudo -n <systemctl> start --no-block <svc>`, `… stop --no-block <svc>`, `… restart --no-block <svc>`, `… kill --signal=SIGKILL <svc>`; status: `<systemctl> show -p ActiveState,SubState,MainPID,ActiveEnterTimestamp,ActiveExitTimestamp <svc>` (sem sudo). Tempo limite de 15 s por chamada.
- Nomes de arquivo: `^catalina(\.out|\.\d{4}-\d{2}-\d{2}\.log)$`. Apagável: só datado com data < hoje (data local do servidor). Zerável: só `catalina.out`.
- Rotas de leitura do agente com contrato idêntico ao atual, agora na raiz (`/api/...`, sem `/logagent`).
- Ações novas: `CONTROL`, `FORCE_STOP`, `CLEAN_LOGS`; rótulos "Controlar Tomcat", "Forçar parada", "Limpar logs".
- Auditoria: `START`, `STOP`, `RESTART`, `KILL`, `DELETE_LOG`, `TRUNCATE_LOG`; falha = sufixo `_FAILED`.
- Painel: consulta de status a cada 2 s durante transição; aviso de "não parou" após 30 s em `deactivating`.
- Commits: uma linha, Conventional Commits em português, sem linha de coautor.
- Comandos de teste (Git Bash): agente `cd agent && export JAVA_HOME='C:\Java\jdk-25.0.1' && mvn -q verify`; backend `cd backend && export JAVA_HOME='C:\Java\jdk-25.0.1' && ./mvnw test -Dfrontend.skip=true`; frontend `cd frontend && npx ng test --watch=false`.

## Review Focus

- Nome de arquivo com `..`, `/`, `%2F` ou link simbólico apontando para fora de `logs.dir` no apagar/zerar → recusado, nada removido (teste na Task 3).
- `systemctl` que não termina (sudo pedindo senha, systemd travado) → resposta `502 SYSTEMCTL_FAILED` em ~15 s, processo destruído, agente segue respondendo (teste na Task 2).
- Virada do dia: o arquivo `catalina.<hoje>.log` nunca é apagável, mesmo que listado antes da meia-noite e apagado depois → a elegibilidade é recalculada no momento do apagar (teste na Task 3).
- Grupo que oculta `catalina.out` (máscara em `access_group_server_file`) → usuário com `CLEAN_LOGS` não consegue zerá-lo nem apagar arquivos ocultos (teste na Task 5).
- Servidor ainda com o war antigo (sem `capabilities`) ou do tipo `DOCKER` → rotas de controle respondem `409 NOT_SUPPORTED` e o painel não mostra os botões (testes nas Tasks 4, 5, 7 e 8).

---

## Mapa de arquivos

**Agente (`agent/`)**
- Modify `pom.xml` — packaging `jar`, `tomcat-embed-core` compile, `maven-shade-plugin` com `Main-Class: br.isgh.logtomcat.agent.Main`, `finalName` `logagent`.
- Create `src/main/java/br/isgh/logtomcat/agent/Main.java` — lê config e sobe `AgentServer`.
- Create `src/main/java/br/isgh/logtomcat/agent/web/AgentServer.java` — monta o Tomcat embutido.
- Modify `AgentConfig.java` — chaves novas; `logs.dir` obrigatório.
- Modify `web/AgentContextListener.java` — recebe `AgentConfig` pronto em vez de ler `catalina.base`.
- Create `src/main/java/br/isgh/logtomcat/agent/control/{Systemctl,ProcessSystemctl,ServiceStatus,ServiceControl}.java`.
- Create `web/ControlServlet.java`, `web/CleanupServlet.java`.
- Create `src/main/java/br/isgh/logtomcat/agent/LogCleaner.java`; modify `LogFiles.java`, `LogFileInfo.java`.
- Delete `src/main/webapp/WEB-INF/web.xml`, `build-jakarta.sh`.
- Create `dist/logagent.service`, `dist/logagent.sudoers`, `dist/logagent.properties`; rewrite `README.md`.

**Backend (`backend/`)**
- Modify `group/ServerAction.java`, `server/ServerStatusService.java`, `server/ServerController.java` (`ServerView.capabilities`), `agent/AgentClient.java` (POST), `audit/AuditService.java` (constantes).
- Create `control/ServerControlController.java`.
- Tests: `server/ServerStatusServiceTest.java`, `group/GroupControllerTest.java`, `control/ServerControlControllerTest.java`, `support/FakeAgent.java` (método e corpo).

**Frontend (`frontend/src/app/`)**
- Modify `core/models.ts`, `core/api.service.ts`, `admin/audit.component.ts`.
- Create `viewer/control-bar.component.{ts,html,scss,spec.ts}`, `viewer/cleanup-panel.component.{ts,html,scss,spec.ts}`.
- Modify `viewer/viewer.component.{ts,html}` — inclui os dois componentes e o estado "Tomcat parado".

---

### Task 1: Agente standalone (só leitura)

**Files:**
- Modify: `agent/pom.xml`, `agent/src/main/java/br/isgh/logtomcat/agent/AgentConfig.java`, `agent/src/main/java/br/isgh/logtomcat/agent/web/AgentContextListener.java`, `agent/README.md`
- Create: `agent/src/main/java/br/isgh/logtomcat/agent/Main.java`, `agent/src/main/java/br/isgh/logtomcat/agent/web/AgentServer.java`, `agent/dist/logagent.service`, `agent/dist/logagent.properties`
- Delete: `agent/src/main/webapp/WEB-INF/web.xml`, `agent/build-jakarta.sh`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/AgentConfigTest.java`, `agent/src/test/java/br/isgh/logtomcat/agent/web/ApiIT.java`

**Interfaces:**
- Produces:
  - `AgentConfig.from(Properties props, Map<String,String> env)` (remove o parâmetro `catalinaBase`); getters novos `String bindAddress()` (padrão `0.0.0.0`), `int port()` (`8099`), `Pattern allowFrom()` (nulo = todos), `String serviceName()` (`tomcat`), `String systemctl()` (`/usr/bin/systemctl`). `logs.dir` ausente → `IllegalArgumentException("logs.dir é obrigatório")`.
  - `AgentServer.start(AgentConfig config) throws Exception` → `AgentServer`; `int port()` (porta real; `port=0` escolhe livre); `void stop()`. Monta contexto `""` com `AgentContextListener(config)`, `AuthFilter` em `/api/*`, `ApiServlet` em `/api/*` (async-supported) e, se `allowFrom` existir, `RemoteAddrValve` com `allow` = regex e `denyStatus` 403.
  - `Main.main(String[])`: lê o arquivo da propriedade de sistema `logagent.config` (padrão `/etc/logagent/logagent.properties`), chama `AgentServer.start` e bloqueia até o desligamento (shutdown hook chama `stop()`).
  - `AgentContextListener(AgentConfig config)`: publica `CONFIG`, `FILES`, `EXECUTOR` como hoje.

- [ ] **Step 1: Testes de configuração que falham** — em `AgentConfigTest`: `logsDirObrigatorio` (sem `logs.dir` → `IllegalArgumentException`), `padroesNovos` (`port()==8099`, `bindAddress()=="0.0.0.0"`, `serviceName()=="tomcat"`, `systemctl()=="/usr/bin/systemctl"`, `allowFrom()==null`), `variavelTemPrioridade` (`LOGAGENT_PORT=9000` vence `port=8100`). Ajustar os testes existentes à nova assinatura.
- [ ] **Step 2: Rodar e ver falhar** — `mvn -q test -Dtest=AgentConfigTest` → falha de compilação/asserção.
- [ ] **Step 3: Implementar `AgentConfig`** conforme Interfaces.
- [ ] **Step 4: Adaptar `ApiIT.Server.start`** para escrever o `.properties` (com `port=0`) e chamar `AgentServer.start(AgentConfig.from(props, emptyMap))`; `get()` sem o prefixo `/logagent`. Adicionar teste `ipForaDoAllowFromDa403` (servidor aninhado com `allow.from=10\\.9\\.9\\.9` → `GET /api/info` com token responde 403).
- [ ] **Step 5: Implementar `AgentServer`, `Main`, `AgentContextListener(AgentConfig)`**; `pom.xml` (jar + shade); apagar `web.xml` e `build-jakarta.sh`.
- [ ] **Step 6: Rodar tudo** — `mvn -q verify` → todos os testes unitários e o `ApiIT` passam (mesmas asserções de leitura de antes); `target/logagent.jar` existe e `java -Dlogagent.config=<arquivo de teste> -jar target/logagent.jar` responde em `/api/info` (verificação manual rápida com `curl`).
- [ ] **Step 7: Docs** — `dist/logagent.service` (`User=tomcat`, `ExecStart=/usr/bin/java -Dlogagent.config=/etc/logagent/logagent.properties -jar /opt/logagent/logagent.jar`, `Restart=on-failure`), `dist/logagent.properties` de exemplo, README reescrito para instalação standalone (remove as seções de war/Tomcat 10/`RemoteAddrValve` em `conf/Catalina`; a limitação "com o Tomcat parado o log fica indisponível" sai).
- [ ] **Step 8: Commit** — `feat(agente): roda como serviço standalone fora do Tomcat`

### Task 2: Controle do serviço systemd

**Files:**
- Create: `agent/src/main/java/br/isgh/logtomcat/agent/control/Systemctl.java`, `ProcessSystemctl.java`, `ServiceStatus.java`, `ServiceControl.java`, `agent/src/main/java/br/isgh/logtomcat/agent/web/ControlServlet.java`, `agent/dist/logagent.sudoers`
- Modify: `agent/src/main/java/br/isgh/logtomcat/agent/web/AgentServer.java`, `agent/src/main/java/br/isgh/logtomcat/agent/web/ApiServlet.java` (`info`), `agent/README.md`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/control/ServiceControlTest.java`, `agent/src/test/java/br/isgh/logtomcat/agent/control/ProcessSystemctlTest.java`, `ApiIT.java`

**Interfaces:**
- Consumes: `AgentConfig.serviceName()`, `AgentConfig.systemctl()`, `AgentServer`.
- Produces:
  - `interface Systemctl { Result run(List<String> args) throws SystemctlException; }` com `final class Result { int exitCode; String stdout; String stderr; }`; `SystemctlException extends Exception` (timeout ou falha ao iniciar).
  - `ProcessSystemctl(long timeoutMillis)` — `ProcessBuilder(args)`, espera até o timeout, `destroyForcibly()` se estourar e lança `SystemctlException("timeout")`; stdout/stderr limitados a 4 KiB.
  - `ServiceStatus { String state; String subState; long pid; String since; }` (`since` = `ActiveEnterTimestamp` se ativo, senão `ActiveExitTimestamp`; vazio vira `null`).
  - `ServiceControl(AgentConfig config, Systemctl systemctl)`: `ServiceStatus status()`, `void start()`, `void stop()`, `void restart()`, `void kill()`; exit code ≠ 0 → `SystemctlException` com stderr resumido.
  - Rotas (`ControlServlet` em `/api/status` e `/api/service/*`): `GET /api/status` → `ServiceStatus` em JSON; `POST /api/service/{start|stop|restart|kill}` → `202` + `ServiceStatus`; verbo desconhecido → 404; método errado → 405; `SystemctlException` → `502 {"error":"SYSTEMCTL_FAILED","message":…}`.
  - `GET /api/info` ganha `"capabilities":["read","control","clean"]` e `serverInfo` = `"<svc> (<state>)"` (se `status()` falhar, `"<svc>"`).
  - `AgentServer.start(AgentConfig, Systemctl)` — sobrecarga usada pelos testes; a de um argumento usa `new ProcessSystemctl(15000)`.

- [ ] **Step 1: Testes de `ServiceControl` com `Systemctl` falso** — `startUsaSudoENoBlock` (args exatos `["sudo","-n","/usr/bin/systemctl","start","--no-block","tomcat"]`), idem `stop`/`restart`, `killUsaSigkill` (`["sudo","-n","/usr/bin/systemctl","kill","--signal=SIGKILL","tomcat"]`), `statusSemSudo` (args `["/usr/bin/systemctl","show","-p","ActiveState,SubState,MainPID,ActiveEnterTimestamp,ActiveExitTimestamp","tomcat"]` e parse de `ActiveState=active\nSubState=running\nMainPID=1234\nActiveEnterTimestamp=Mon 2026-12-21 08:14:02 -03\nActiveExitTimestamp=\n` → `state=active, pid=1234, since="Mon 2026-12-21 08:14:02 -03"`), `exitCodeDiferenteDeZeroViraErro`.
- [ ] **Step 2: Teste de `ProcessSystemctl`** — `timeoutDestroiProcesso`: com timeout 300 ms rodando `["java","-cp",<classpath de teste>,<classe que dorme 10 s>]`, lança `SystemctlException` em < 2 s. (Usar `java` em vez de `sleep` para rodar no Windows também.)
- [ ] **Step 3: Rodar e ver falhar.**
- [ ] **Step 4: Implementar** `Systemctl`, `ProcessSystemctl`, `ServiceStatus`, `ServiceControl`.
- [ ] **Step 5: Testes de rota no `ApiIT`** (servidor aninhado com `Systemctl` falso): `statusRetornaEstado`, `postStopDa202`, `getEmServiceDa405`, `verboDesconhecidoDa404`, `falhaDoSystemctlDa502`, `infoTemCapabilities`, `semTokenDa401NasRotasNovas`.
- [ ] **Step 6: Implementar `ControlServlet`** e registrar no `AgentServer`; ajustar `info`.
- [ ] **Step 7: Rodar** `mvn -q verify` → tudo passa.
- [ ] **Step 8: Docs** — `dist/logagent.sudoers` (as quatro linhas exatas do spec) e seção "Controle do Tomcat" no README.
- [ ] **Step 9: Commit** — `feat(agente): controla o serviço systemd do Tomcat`

### Task 3: Limpeza de logs no agente

**Files:**
- Modify: `agent/src/main/java/br/isgh/logtomcat/agent/LogFiles.java`, `LogFileInfo.java`, `web/AgentContextListener.java`, `web/AgentServer.java`, `agent/README.md`
- Create: `agent/src/main/java/br/isgh/logtomcat/agent/LogCleaner.java`, `agent/src/main/java/br/isgh/logtomcat/agent/web/CleanupServlet.java`
- Test: `agent/src/test/java/br/isgh/logtomcat/agent/LogCleanerTest.java`, `LogFilesTest.java`, `ApiIT.java`

**Interfaces:**
- Produces:
  - `LogFiles(Path logsDir, Supplier<LocalDate> today)` (o construtor de um argumento usa `LocalDate::now`); `LogFileInfo` ganha `boolean isDeletable()`, `boolean isTruncatable()` (serializados como `deletable`/`truncatable`).
  - `LogCleaner(LogFiles files, Supplier<LocalDate> today)`:
    - `DeleteResult delete(List<String> names)` — `DeleteResult { List<Item> items; long freedBytes; }`, `Item { String name; boolean deleted; String reason; }` com `reason` ∈ `NOT_FOUND`, `NOT_ELIGIBLE`, `IO_ERROR`. Elegibilidade recalculada na hora; `Files.delete` só após `files.resolve(name)` e checagem `!Files.isSymbolicLink`.
    - `void truncateOut() throws IOException` — `FileChannel.open(path, WRITE, NOFOLLOW_LINKS).truncate(0)`.
    - `Disk disk() throws IOException` — `Disk { long free; long total; }` de `Files.getFileStore(logsDir)` (`getUsableSpace`, `getTotalSpace`).
  - Rotas (`CleanupServlet` em `/api/disk`, `/api/files/delete`, `/api/files/catalina.out/truncate`): `GET /api/disk`; `POST /api/files/delete` com corpo `{"names":[…]}` (máx. 1000 nomes; corpo inválido → 400) → `200 DeleteResult`; `POST …/truncate` → `204`; métodos errados → 405.

- [ ] **Step 1: Testes de `LogCleaner`** (com `@TempDir` e `today = 2026-12-21`): `apagaDatadoAntigo` (deleted, `freedBytes` = tamanho), `naoApagaDoDia` (`catalina.2026-12-21.log` → `NOT_ELIGIBLE`, arquivo existe), `naoApagaCatalinaOut`, `naoApagaFuturo` (`2026-12-22`), `rejeitaTraversal` (`../x`, `catalina.2026-12-01.log/../../x` → `NOT_FOUND`, nada removido), `rejeitaLinkSimbolico` (link `catalina.2026-12-01.log` → arquivo fora; `NOT_ELIGIBLE`, alvo intacto; `assumeTrue` se o SO não permitir criar link), `elegibilidadeNaHora` (today mutável: lista em 21/12, muda para 20/12 antes do delete de `catalina.2026-12-20.log` → `NOT_ELIGIBLE`), `truncateZeraCatalinaOut`, `diskRetornaValoresPositivos`.
- [ ] **Step 2: Teste em `LogFilesTest`** — `listaMarcaApagaveisEZeravel`.
- [ ] **Step 3: Rodar e ver falhar.**
- [ ] **Step 4: Implementar** `LogFiles`/`LogFileInfo`/`LogCleaner`.
- [ ] **Step 5: Testes de rota no `ApiIT`**: `deleteApagaSoElegiveis`, `deleteCorpoInvalidoDa400`, `truncateDa204EZera`, `diskResponde`, `getEmDeleteDa405`, `filesTrazDeletable`.
- [ ] **Step 6: Implementar `CleanupServlet`** e registrar.
- [ ] **Step 7: Rodar** `mvn -q verify` → tudo passa.
- [ ] **Step 8: README** — seção "Limpeza" com o requisito do `catalina.out` em append (`>>` no `catalina.sh` ou `StandardOutput=append:`).
- [ ] **Step 9: Commit** — `feat(agente): apaga logs antigos e zera o catalina.out`

### Task 4: Backend — capacidades e permissões

**Files:**
- Modify: `backend/src/main/java/br/isgh/logtomcat/group/ServerAction.java`, `server/ServerStatusService.java`, `server/ServerController.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/server/ServerStatusServiceTest.java`, `server/ServerControllerTest.java`, `group/GroupControllerTest.java`

**Interfaces:**
- Produces:
  - `ServerAction { VIEW, SEARCH, STREAM, DOWNLOAD, CONTROL, FORCE_STOP, CLEAN_LOGS }`; `GRANTABLE` inclui as três novas.
  - `ServerStatusService.capabilities(Long serverId)` → `Set<String>` do último `/api/info` em cache (vazio se nunca consultado, OFFLINE ou sem o campo). O registro `Cached` passa a guardar `Set<String> capabilities`.
  - `ServerView` ganha `List<String> capabilities` (vazia para `DOCKER` e desativado).

- [ ] **Step 1: Testes** — `ServerStatusServiceTest.guardaCapabilitiesDoInfo` (info com `["read","control","clean"]` → set igual), `semCampoCapabilitiesVazio`; `ServerControllerTest.listaTrazCapabilities`, `dockerSemCapabilities`; `GroupControllerTest.aceitaAcoesNovas` (grupo com `CONTROL`, `FORCE_STOP`, `CLEAN_LOGS` salvo e devolvido).
- [ ] **Step 2: Rodar e ver falhar.**
- [ ] **Step 3: Implementar.**
- [ ] **Step 4: Rodar a suíte do backend** → tudo passa.
- [ ] **Step 5: Commit** — `feat(servidores): expõe capacidades do agente e novas permissões`

### Task 5: Backend — rotas de controle e limpeza

**Files:**
- Modify: `backend/src/main/java/br/isgh/logtomcat/agent/AgentClient.java`, `audit/AuditService.java`, `backend/src/test/java/br/isgh/logtomcat/support/FakeAgent.java`
- Create: `backend/src/main/java/br/isgh/logtomcat/control/ServerControlController.java`
- Test: `backend/src/test/java/br/isgh/logtomcat/control/ServerControlControllerTest.java`

**Interfaces:**
- Consumes: `ServerStatusService.capabilities`, `UserAccess.can(serverId, file, action)`, `AuditService.record(username, server, file, action)`.
- Produces:
  - `AgentClient.postBuffered(Server s, String path, byte[] jsonBody, Duration deadline, int maxBytes)` → `Buffered` (mesma semântica de `getBuffered`; `jsonBody` nulo = sem corpo). `request(...)` passa a receber o método.
  - `AuditService` constantes `START`, `STOP`, `RESTART`, `KILL`, `DELETE_LOG`, `TRUNCATE_LOG`; falha = constante + `"_FAILED"`.
  - `ServerControlController` em `/api/servers/{id}`:
    - `GET /control/status` (`VIEW`) → JSON do agente.
    - `POST /control/{start|stop|restart}` (`CONTROL`), `POST /control/kill` (`FORCE_STOP`) → status do agente; prazo 20 s.
    - `GET /disk` (`CLEAN_LOGS`).
    - `POST /files/delete` (`CLEAN_LOGS`), corpo `{"names":[…]}`: nomes que o usuário não enxerga ou sem `CLEAN_LOGS` naquele arquivo → 403 sem chamar o agente; um `AuditEvent` por item (`DELETE_LOG` se `deleted`, senão `DELETE_LOG_FAILED`).
    - `POST /files/{name}/truncate` (`CLEAN_LOGS` no arquivo; só `catalina.out`).
  - Recusas: servidor inexistente/invisível → 404; sem a ação → 403 `FORBIDDEN`; desativado, `DOCKER` ou sem a capacidade (`control` para `/control/*`, `clean` para limpeza) → 409 `NOT_SUPPORTED`; agente inacessível → 502 `AGENT_UNAVAILABLE`; 502 do agente repassado com o mesmo JSON. Auditoria gravada depois da resposta do agente; falha (não 2xx ou inacessível) grava `_FAILED`.

- [ ] **Step 1: `FakeAgent`** — registrar `lastMethod()` e `lastBody()`; responder por caminho independentemente do método.
- [ ] **Step 2: Testes** — `stopExigeControl` (leitor sem `CONTROL` → 403, agente não chamado), `stopRepassaEAudita` (`POST /api/service/stop` no fake, auditoria `STOP`), `killExigeForceStop`, `falhaDoAgenteAuditaFailed` (fake 502 → resposta 502 e auditoria `KILL_FAILED`), `semCapabilityDa409`, `dockerDa409`, `deleteAuditaPorArquivo` (2 nomes, 1 deletado → `DELETE_LOG` + `DELETE_LOG_FAILED`), `deleteDeArquivoOcultoDa403` (grupo oculta `catalina.2026-12-01.log`), `truncateDeArquivoOcultoDa403`, `truncateSoCatalinaOut` (outro nome → 400), `adminPodeTudo`, `csrfExigido` (POST sem token CSRF → 403).
- [ ] **Step 3: Rodar e ver falhar.**
- [ ] **Step 4: Implementar** `postBuffered`, constantes e `ServerControlController`.
- [ ] **Step 5: Rodar a suíte do backend** → tudo passa.
- [ ] **Step 6: Commit** — `feat(controle): rotas para controlar o Tomcat e limpar logs`

### Task 6: Frontend — modelos, API e administração

**Files:**
- Modify: `frontend/src/app/core/models.ts`, `frontend/src/app/core/api.service.ts`, `frontend/src/app/admin/audit.component.ts`
- Test: `frontend/src/app/admin/groups.component.spec.ts`, `frontend/src/app/admin/audit.component.spec.ts`

**Interfaces:**
- Produces (em `models.ts`):
  - `ServerAction` inclui `'CONTROL' | 'FORCE_STOP' | 'CLEAN_LOGS'`; `ACTION_LABEL` com "Controlar Tomcat", "Forçar parada", "Limpar logs"; `GRANTABLE_ACTIONS` acrescenta as três nessa ordem.
  - `ServerSummary.capabilities?: string[]`.
  - `ServiceStatus { state: 'active'|'activating'|'deactivating'|'inactive'|'failed'|string; subState: string; pid: number; since: string | null }`.
  - `LogFileInfo` ganha `deletable?: boolean; truncatable?: boolean`.
  - `DiskInfo { free: number; total: number }`; `DeleteResult { items: { name: string; deleted: boolean; reason?: string }[]; freedBytes: number }`.
  - `AuditEvent['action']` vira `string`; rótulos no `audit.component.ts`: Iniciar, Parar, Reiniciar, Forçar parada, Apagar log, Zerar log; `_FAILED` exibe o rótulo + " (falhou)".
- Produces (em `api.service.ts`): `controlStatus(id)`, `control(id, verb: 'start'|'stop'|'restart'|'kill')` → `Observable<ServiceStatus>`; `disk(id)` → `Observable<DiskInfo>`; `deleteFiles(id, names: string[])` → `Observable<DeleteResult>`; `truncate(id, name)` → `Observable<void>`.

- [ ] **Step 1: Testes** — `groups.component.spec`: os três rótulos aparecem como opções; `audit.component.spec`: `KILL_FAILED` exibe "Forçar parada (falhou)".
- [ ] **Step 2: Rodar e ver falhar.**
- [ ] **Step 3: Implementar.**
- [ ] **Step 4: Rodar** `npx ng test --watch=false` → tudo passa.
- [ ] **Step 5: Commit** — `feat(painel): permissões e auditoria do controle do Tomcat`

### Task 7: Frontend — barra de controle do Tomcat

**Files:**
- Create: `frontend/src/app/viewer/control-bar.component.{ts,html,scss,spec.ts}`
- Modify: `frontend/src/app/viewer/viewer.component.{ts,html}`, `frontend/src/app/viewer/viewer.component.spec.ts`

**Interfaces:**
- Consumes: `ApiService.controlStatus/control`, `CONFIRM` e `PROMPT` de `core/dialogs.ts`, `ServerSummary`.
- Produces: `<app-control-bar [server]="server()" (stateChange)="…">` — renderiza só se `server.capabilities` contém `control`. Emite `stateChange: ServiceStatus` (o visualizador usa para mostrar "Tomcat parado — os logs continuam disponíveis").

Comportamento (do spec): rótulos de estado `active`→"Em execução desde …", `activating`→"Iniciando", `deactivating`→"Parando", `inactive`→"Parado", `failed`→"Falhou". Botões por permissão e estado: Iniciar (`inactive`/`failed`, `CONTROL`), Reiniciar e Parar (`active`, `CONTROL`), Forçar parada (sempre que `FORCE_STOP` e estado ≠ `inactive`, discreto; destacado com aviso "O Tomcat não parou" após 30 s em `deactivating`). Parar/Reiniciar/Iniciar usam `CONFIRM` com o nome do servidor; Forçar parada usa `PROMPT` e só envia se o texto digitado for igual ao nome. Consulta a cada 2 s enquanto o estado for `activating`/`deactivating` ou até 60 s após uma ação; para ao trocar de servidor/destruir.

- [ ] **Step 1: Testes (Vitest, timers falsos)** — `mostraBotoesConformePermissao`, `semCapabilityNaoRenderiza`, `pararPedeConfirmacaoEChamaApi`, `pollingDuranteParando`, `apos30sMostraForcarParadaEmDestaque`, `forcarParadaExigeNomeDigitado` (texto diferente → API não chamada), `paraPollingAoTrocarServidor`.
- [ ] **Step 2: Rodar e ver falhar.**
- [ ] **Step 3: Implementar** o componente e incluí-lo no cabeçalho do visualizador; no visualizador, com `state` ≠ `active` e erro do agente ausente, mostrar o aviso "Tomcat parado".
- [ ] **Step 4: Rodar** `npx ng test --watch=false` → tudo passa.
- [ ] **Step 5: Commit** — `feat(visualizador): inicia, para e reinicia o Tomcat`

### Task 8: Frontend — painel de limpeza

**Files:**
- Create: `frontend/src/app/viewer/cleanup-panel.component.{ts,html,scss,spec.ts}`
- Modify: `frontend/src/app/viewer/viewer.component.{ts,html}`

**Interfaces:**
- Consumes: `ApiService.listFiles/disk/deleteFiles/truncate`, `CONFIRM`.
- Produces: `<app-cleanup-panel [server]="server()" (changed)="reloadFiles()">` — aberto por um botão "Limpar logs" na barra de ferramentas, visível só com `CLEAN_LOGS` e capacidade `clean`.

Comportamento: lista como no esboço do spec (nome, tamanho legível, data), caixa de seleção só em `deletable`, botão "Zerar" só em `truncatable`, linha do arquivo do dia com o texto "do dia, não pode ser apagado"; cabeçalho com "disco: X livres de Y"; "Apagar selecionados (soma)" desabilitado sem seleção; confirmação lista os nomes e o total; após apagar, mostra o resumo (`freedBytes` e falhas por nome) e recarrega lista e disco; "Zerar" com confirmação própria.

- [ ] **Step 1: Testes** — `soApagaveisTemCaixa`, `somaDaSelecao`, `confirmacaoListaArquivos`, `resumoMostraFalhas` (`reason: 'NOT_ELIGIBLE'`), `zerarPedeConfirmacao`, `semPermissaoNaoMostraBotao`, `dockerNaoMostraBotao`.
- [ ] **Step 2: Rodar e ver falhar.**
- [ ] **Step 3: Implementar.**
- [ ] **Step 4: Rodar** `npx ng test --watch=false` → tudo passa; `npx ng build` sem erros.
- [ ] **Step 5: Commit** — `feat(visualizador): apaga logs antigos e zera o catalina.out`

### Task 9: Validação em servidor real (feita pela equipe)

Não é código; é o roteiro que o README da Task 1–3 precisa permitir seguir.

- [ ] Instalar `logagent.jar`, `logagent.service`, `logagent.properties` e o `sudoers` (`visudo -cf` sem erro) num servidor de homologação.
- [ ] `curl /api/info` mostra `capabilities` e `serverInfo` = `tomcat (active)`.
- [ ] Trocar `base_url`/token no cadastro; leitura, busca, ao vivo e download funcionam como antes.
- [ ] Parar → "Parando" → "Parado"; logs seguem legíveis; Iniciar → "Em execução".
- [ ] Reiniciar; Forçar parada com o Tomcat em execução (systemd marca `failed`); Iniciar a partir de `failed`.
- [ ] Apagar dois logs antigos (espaço liberado confere com `df`); zerar `catalina.out` e confirmar que o Tomcat continua escrevendo no início do arquivo (`ls -ls` sem arquivo esparso).
- [ ] Auditoria mostra todas as ações; remover o `logagent.war` do Tomcat.
