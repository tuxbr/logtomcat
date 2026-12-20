# Docker agent: todos os containers e services — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `LOGAGENT_CONTAINERS=*` / `LOGAGENT_SERVICES=*` fazem o docker-agent expor todos os containers em execução / services do Swarm, com `LOGAGENT_EXCLUDE` para esconder nomes.

**Architecture:** `AgentProperties` passa a saber se cada lista é curinga e quais nomes excluir. `TargetResolver` vira a única fonte do que está exposto: `exposed()` para a listagem e `resolve(name)` para abrir. `LogService.files()` e `SseFollow` deixam de olhar `props.names()` direto. O gateway ganha `services()` (lista todos via `/services`).

**Tech Stack:** Java 25, Spring Boot, docker-java, JUnit 5 + AssertJ, Maven (`docker-agent/mvnw`).

**Spec:** `docs/superpowers/specs/2026-12-20-todos-os-containers-design.md`

## Global Constraints

- O curinga é exatamente `*`, sozinho na variável. `*` junto com outros nomes na mesma variável impede a subida (`IllegalStateException`).
- Listagem com `LOGAGENT_CONTAINERS=*`: só containers com `running=true`. Abrir: qualquer container existente com o nome exato (parado ou não). Sem fallback por `com.docker.compose.service` nesse modo.
- `LOGAGENT_SERVICES=*` sem manager: services omitidos da listagem; abrir um nome cai no fluxo de container.
- Nome em `LOGAGENT_EXCLUDE` (comparação exata) só afeta nomes vindos de `*`; nomes de listas explícitas não são afetados.
- Conflito container × service: o service ganha (some da listagem como container e abre como service).
- Ordem da listagem: containers e depois services. Nomes vindos de `*` ordenados por nome; listas explícitas na ordem configurada (comportamento atual).
- Nome excluído/inexistente: `404 NOT_FOUND`. Nenhuma rota nova da Engine API.
- Quem não usa `*`: comportamento idêntico ao atual (os testes existentes continuam passando sem mudança de expectativa).

## Review Focus

- Container parado com `*`: não aparece em `/api/files`, mas `tail` pelo nome exato funciona — teste `wildcardAbreContainerParado` (Task 2) e `tailDeContainerParado` (Task 3).
- Stream de nome excluído com `*` responde 404 e não consome vaga de stream — teste `streamDeNomeExcluido404` (Task 3).
- Agente sem manager com `services=*`: `/api/files` não falha e não lista services — teste `servicesCuringaSemManagerOmite` (Task 2).
- Container cujo nome é igual ao de um service: aparece uma vez só, como service — teste `serviceGanhaDoContainerComMesmoNome` (Task 2).
- `LOGAGENT_CONTAINERS` vazio continua não expondo nada (o `stack.yml` depende disso) — teste `listaVaziaNaoECuringa` (Task 1).

---

### Task 1: Configuração do curinga e da exclusão

**Files:**
- Modify: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/config/AgentProperties.java`
- Modify (construtor com 10 args): `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/logs/TargetResolverTest.java:21`, `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/web/AccessFilterTest.java:195`
- Test: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/config/AgentPropertiesTest.java`

**Interfaces:**
- Produces:
  - novo componente no fim do record: `List<String> exclude` (limpo com `clean`, como os outros). Construtor passa a ter 10 args: `(authToken, containers, services, timezone, maxLines, maxScanLines, maxStreams, dockerHost, allowedIps, exclude)`.
  - `public static final String WILDCARD = "*";`
  - `boolean allContainers()` / `boolean allServices()`: a lista é exatamente `["*"]`.
  - `boolean excluded(String name)`: `exclude.contains(name)`.
  - `boolean mayExpose(String name)`: `allContainers() || allServices() || names().contains(name)`.
  - `names()` e `isService(name)` mantêm o significado atual e **nunca** devolvem/consideram `*` (com curinga, `names()` não inclui `*`).

- [ ] **Step 1: Escrever os testes que falham** (em `AgentPropertiesTest`)

```java
@Test
void curingaNosContainers() {
    AgentProperties p = bind(Map.of("logagent.containers", "*"));
    assertThat(p.allContainers()).isTrue();
    assertThat(p.allServices()).isFalse();
    assertThat(p.names()).isEmpty();
    assertThat(p.mayExpose("qualquer")).isTrue();
}

@Test
void curingaNosServices() {
    AgentProperties p = bind(Map.of("logagent.services", "*", "logagent.containers", "portal"));
    assertThat(p.allServices()).isTrue();
    assertThat(p.names()).containsExactly("portal");
}

@Test
void curingaComOutrosNomesImpedeASubida() {
    assertThatThrownBy(() -> bind(Map.of("logagent.containers", "*,portal")))
            .hasRootCauseInstanceOf(IllegalStateException.class)
            .hasStackTraceContaining("*");
    assertThatThrownBy(() -> bind(Map.of("logagent.services", "svc,*")))
            .hasRootCauseInstanceOf(IllegalStateException.class);
}

@Test
void exclusao() {
    AgentProperties p = bind(Map.of("logagent.containers", "*", "logagent.exclude", "logagent-docker, proxy"));
    assertThat(p.exclude()).containsExactly("logagent-docker", "proxy");
    assertThat(p.excluded("proxy")).isTrue();
    assertThat(p.excluded("portal")).isFalse();
}

@Test
void listaVaziaNaoECuringa() {
    AgentProperties p = bind(Map.of("logagent.containers", ""));
    assertThat(p.allContainers()).isFalse();
    assertThat(p.mayExpose("qualquer")).isFalse();
}
```

Atualizar `nomeNasDuasListasImpedeASubida` e as outras chamadas diretas ao construtor para passar `null` como 10º argumento.

- [ ] **Step 2: Rodar e ver falhar**

Run: `cd docker-agent && ./mvnw -q test -Dtest=AgentPropertiesTest`
Expected: falha de compilação (`allContainers`, `exclude` não existem).

- [ ] **Step 3: Implementar em `AgentProperties`** os membros do bloco Interfaces. A validação do curinga entra no construtor compacto, antes da validação de nomes repetidos (que deve ignorar `*`), com mensagem contendo `*`.

- [ ] **Step 4: Rodar a suíte do módulo**

Run: `cd docker-agent && ./mvnw -q test`
Expected: BUILD SUCCESS (testes existentes inalterados passam).

- [ ] **Step 5: Commit**

```bash
git add docker-agent/src
git commit -m "feat(docker-agent): curinga e exclusao na configuracao"
```

---

### Task 2: Gateway `services()` e resolução com curinga

**Files:**
- Modify: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/docker/DockerGateway.java`, `DockerJavaGateway.java:97-102`
- Create: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/logs/Exposed.java`
- Modify: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/logs/TargetResolver.java`
- Modify: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/support/FakeGateway.java`
- Test: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/logs/TargetResolverTest.java`

**Interfaces:**
- Consumes: `AgentProperties.allContainers()`, `allServices()`, `excluded(String)`, `names()`, `isService(String)`, construtor de 10 args (Task 1).
- Produces:
  - `DockerGateway.services(): List<ServiceRef>` — todos os services (`client.listServicesCmd().exec()`, mapeado como em `service(name)`). Só é chamado quando `isSwarmManager()`. `FakeGateway.services()` devolve `List.copyOf(services)` (o campo público `services` já existe; método e campo coexistem em Java).
  - `record Exposed(String name, Instant created)` em `logs` — `created` é `null` para services e para container explícito inexistente.
  - `TargetResolver.exposed(): List<Exposed>` — o que `/api/files` lista, seguindo as Global Constraints. Containers explícitos: na ordem da config, `created` via `container(name)` (como `LogService.files()` faz hoje), inclusive inexistentes. Containers de `*`: `running`, não excluídos, ordenados por nome. Em ambos, removidos os nomes que são services expostos. Services explícitos: ordem da config, sempre listados (como hoje). Services de `*`: só se manager, não excluídos, por nome.
  - `TargetResolver.resolve(String name): Target` — ordem: (1) service explícito → caminho atual (503 `NOT_A_MANAGER` sem manager); (2) `allServices() && !excluded && manager && gateway.service(name)` presente → SERVICE; (3) container explícito → `container(name)` atual (com fallback do compose); (4) `allContainers() && !excluded` → container com nome exato, qualquer estado; (5) `404 NOT_FOUND`.

- [ ] **Step 1: Escrever os testes que falham** (em `TargetResolverTest`; o helper `resolver(...)` ganha uma sobrecarga `resolver(containers, services, exclude)`)

```java
@Test
void wildcardListaSoOsEmExecucaoPorNomeSemExcluidos() {
    gateway.addContainer(ref("c1", "zeta", null, true, 10), List.of());
    gateway.addContainer(ref("c2", "alfa", null, true, 20), List.of());
    gateway.addContainer(ref("c3", "parado", null, false, 30), List.of());
    gateway.addContainer(ref("c4", "logagent-docker", null, true, 40), List.of());
    assertThat(resolver(List.of("*"), List.of(), List.of("logagent-docker")).exposed())
            .extracting(Exposed::name).containsExactly("alfa", "zeta");
}

@Test
void wildcardAbreContainerParado() {
    gateway.addContainer(ref("c3", "parado", null, false, 30), List.of());
    assertThat(resolver(List.of("*"), List.of(), List.of()).resolve("parado").id()).isEqualTo("c3");
}

@Test
void wildcardSemFallbackDoCompose() {
    gateway.addContainer(ref("c1", "proj-api-1", "api", true, 10), List.of());
    assertThatThrownBy(() -> resolver(List.of("*"), List.of(), List.of()).resolve("api"))
            .isInstanceOfSatisfying(AgentError.class, e -> assertThat(e.status()).isEqualTo(404));
}

@Test
void wildcardExcluido404() {
    gateway.addContainer(ref("c1", "proxy", null, true, 10), List.of());
    assertThatThrownBy(() -> resolver(List.of("*"), List.of(), List.of("proxy")).resolve("proxy"))
            .isInstanceOfSatisfying(AgentError.class, e -> assertThat(e.code()).isEqualTo("NOT_FOUND"));
}

@Test
void exclusaoNaoAfetaListaExplicita() {
    gateway.addContainer(ref("c1", "portal", null, true, 10), List.of());
    assertThat(resolver(List.of("portal"), List.of(), List.of("portal")).resolve("portal").id()).isEqualTo("c1");
}

@Test
void servicesCuringaComManager() {
    gateway.manager(true);
    gateway.services.add(new ServiceRef("s2", "web"));
    gateway.services.add(new ServiceRef("s1", "api"));
    TargetResolver r = resolver(List.of(), List.of("*"), List.of());
    assertThat(r.exposed()).extracting(Exposed::name).containsExactly("api", "web");
    assertThat(r.resolve("web").kind()).isEqualTo(Target.Kind.SERVICE);
}

@Test
void servicesCuringaSemManagerOmite() {
    gateway.services.add(new ServiceRef("s1", "api"));
    gateway.addContainer(ref("c1", "api", null, true, 10), List.of());
    TargetResolver r = resolver(List.of("*"), List.of("*"), List.of());
    assertThat(r.exposed()).extracting(Exposed::name).containsExactly("api");
    assertThat(r.resolve("api").kind()).isEqualTo(Target.Kind.CONTAINER);
}

@Test
void serviceGanhaDoContainerComMesmoNome() {
    gateway.manager(true);
    gateway.services.add(new ServiceRef("s1", "api"));
    gateway.addContainer(ref("c1", "api", null, true, 10), List.of());
    gateway.addContainer(ref("c2", "db", null, true, 10), List.of());
    TargetResolver r = resolver(List.of("*"), List.of("*"), List.of());
    assertThat(r.exposed()).extracting(Exposed::name).containsExactly("db", "api");
    assertThat(r.resolve("api").kind()).isEqualTo(Target.Kind.SERVICE);
}

@Test
void containerExplicitoPerdeParaServiceCuringa() {
    gateway.manager(true);
    gateway.services.add(new ServiceRef("s1", "api"));
    gateway.addContainer(ref("c1", "api", null, true, 10), List.of());
    TargetResolver r = resolver(List.of("api"), List.of("*"), List.of());
    assertThat(r.exposed()).extracting(Exposed::name).containsExactly("api");
    assertThat(r.resolve("api").kind()).isEqualTo(Target.Kind.SERVICE);
}
```

- [ ] **Step 2: Rodar e ver falhar**

Run: `cd docker-agent && ./mvnw -q test -Dtest=TargetResolverTest`
Expected: falha de compilação (`Exposed`, `exposed()` não existem).

- [ ] **Step 3: Implementar** `DockerGateway.services()` (interface, `DockerJavaGateway`, `FakeGateway`), `Exposed` e `TargetResolver.exposed()` / `resolve()` conforme o bloco Interfaces. Chamar `gateway.containers()` e `gateway.services()` no máximo uma vez cada por `exposed()`.

- [ ] **Step 4: Rodar a suíte do módulo**

Run: `cd docker-agent && ./mvnw -q test`
Expected: BUILD SUCCESS (inclui os testes antigos do resolver).

- [ ] **Step 5: Commit**

```bash
git add docker-agent/src
git commit -m "feat(docker-agent): resolve containers e services por curinga"
```

---

### Task 3: Listagem, stream e documentação

**Files:**
- Modify: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/logs/LogService.java:49-64` (`files()`)
- Modify: `docker-agent/src/main/java/br/isgh/logtomcat/dockeragent/web/SseFollow.java:48` (checagem prévia)
- Create: `docker-agent/src/test/java/br/isgh/logtomcat/dockeragent/web/WildcardTest.java`
- Modify docs: `docker-agent/README.md`, `docker-agent/examples/compose.yml`, `docker-agent/examples/stack.yml`, `docker-agent/Dockerfile` (comentário da linha 21), `docker-compose.portainer.agent.yml`

**Interfaces:**
- Consumes: `TargetResolver.exposed(): List<Exposed>` (Task 2), `AgentProperties.mayExpose(String)` (Task 1).
- Produces: `/api/files` = um item por `Exposed`, `{"name", "size": -1, "lastModified": created?.toEpochMilli() ou 0}` (formato atual). `SseFollow.stream` troca `props.names().contains(name)` por `props.mayExpose(name)`; a resolução real (e o 404) fica com `LogService.follow` → `resolver.resolve`.

- [ ] **Step 1: Escrever os testes que falham** — `WildcardTest`, mesmo padrão de `FilesAndTailTest` (`@SpringBootTest` + `@AutoConfigureMockMvc` + `FakeGateway` `@Primary`), com propriedades `logagent.auth-token=segredo`, `logagent.containers=*`, `logagent.services=*`, `logagent.exclude=logagent-docker`, `logagent.max-streams=1`. No `@BeforeEach`: limpar o fake, `manager(true)`, containers `c1 "portal"` rodando (created 1000 ms), `c2 "parado"` parado com linha `"2026-01-01T10:00:00Z fim"`, `c3 "logagent-docker"` rodando, service `s1 "svc"`.

```java
@Test
void listaTodosOsAtivosMenosExcluidos() throws Exception {
    mvc.perform(auth(get("/api/files"))).andExpect(status().isOk()).andExpect(content().json("""
            [{"name":"portal","size":-1,"lastModified":1000},
             {"name":"svc","size":-1,"lastModified":0}]""", true));
}

@Test
void tailDeContainerParado() throws Exception {
    mvc.perform(auth(get("/api/files/parado/tail?lines=10")))
            .andExpect(status().isOk()).andExpect(content().string(containsString("fim")));
}

@Test
void excluido404() throws Exception {
    mvc.perform(auth(get("/api/files/logagent-docker/tail"))).andExpect(status().isNotFound());
}

@Test
void streamDeNomeExcluido404() throws Exception {
    mvc.perform(auth(get("/api/files/logagent-docker/stream"))).andExpect(status().isNotFound());
    mvc.perform(auth(get("/api/files/logagent-docker/stream"))).andExpect(status().isNotFound()); // não vazou a vaga (max-streams=1): segue 404, não 429
}
```

(Ajustar o formato esperado do tail ao que `FilesAndTailTest.tailSemCarimbo` já verifica.)

- [ ] **Step 2: Rodar e ver falhar**

Run: `cd docker-agent && ./mvnw -q test -Dtest=WildcardTest`
Expected: FAIL — `/api/files` lista `[]` (props.names() vazio) e o stream de nome com curinga não chega ao resolver.

- [ ] **Step 3: Implementar** `LogService.files()` sobre `resolver.exposed()` e a troca em `SseFollow`. Se o 404 do stream vazar a vaga, liberar o contador no caminho de erro de `logs.follow`.

- [ ] **Step 4: Rodar a suíte do módulo**

Run: `cd docker-agent && ./mvnw -q verify`
Expected: BUILD SUCCESS (o IT do Docker é pulado se não houver Docker).

- [ ] **Step 5: Atualizar a documentação**
  - README: na tabela, `LOGAGENT_CONTAINERS` / `LOGAGENT_SERVICES` aceitam `*`; nova linha `LOGAGENT_EXCLUDE` (vazio; nomes exatos, só vale para `*`). Na seção "Resolução dos nomes", as regras de `*` das Global Constraints (só em execução na lista, parado abre pelo nome, sem fallback do compose, services só com manager, service ganha no conflito, `*` com outros nomes impede a subida).
  - `examples/compose.yml`: `LOGAGENT_CONTAINERS: "*"` e `LOGAGENT_EXCLUDE: logagent-docker` com comentário de que a lista de nomes também funciona.
  - `examples/stack.yml`: comentário mostrando `LOGAGENT_SERVICES: "*"` como alternativa.
  - `Dockerfile` linha 21: incluir `LOGAGENT_EXCLUDE`.
  - `docker-compose.portainer.agent.yml`: comentário de `LOGAGENT_CONTAINERS` cita `*`; adicionar `LOGAGENT_SERVICES: ${LOGAGENT_SERVICES:-}` e `LOGAGENT_EXCLUDE: ${LOGAGENT_EXCLUDE:-}` ao `environment` e à lista de variáveis do cabeçalho.

- [ ] **Step 6: Commit**

```bash
git add docker-agent docker-compose.portainer.agent.yml
git commit -m "feat(docker-agent): lista todos os containers com curinga"
```
