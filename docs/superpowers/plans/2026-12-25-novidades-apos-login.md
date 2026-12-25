# Novidades após o login Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Mostrar após o login um modal com as mudanças do Logs Monitor, que o usuário pode dispensar até haver novidades e rever pelo menu.

**Architecture:** As publicações ficam em `changelog.json`, dentro do jar. O backend lê o arquivo na subida, marca as pendentes de cada usuário e guarda em `app_user` até qual `id` ele dispensou. O frontend abre o mesmo modal após o login (pendentes) ou pelo menu do usuário (todas). Um script Node gera o rascunho a partir dos commits.

**Tech Stack:** Spring Boot 4 / Java 25 (Jackson 3, `tools.jackson.*`), Flyway, JPA; Angular 21 zoneless com Material e vitest; Node 22 (`node:test`, sem dependências).

**Spec:** `docs/superpowers/specs/2026-12-25-novidades-apos-login-design.md`

## Global Constraints

- Branch `feat/novidades`. Commits em português, Conventional Commits, só título, sem `Co-Authored-By` nem outra atribuição. Sem push.
- Nenhuma dependência nova. `Dockerfile` não muda.
- Comentários Java sem acentos, como no código atual; textos de interface com acentos.
- Etiquetas: `NOVO` = "Novo", `MELHORIA` = "Melhoria", `CORRECAO` = "Correção".
- Textos exatos: "Novidades", "Não exibir novamente até haver novidades", "Fechar", "Nenhuma novidade publicada.", "Não foi possível carregar as novidades."
- Login mostra no máximo as 5 publicações pendentes mais recentes; o menu mostra todas. Mais recente primeiro.
- Testes do backend (Git Bash): `cd backend; export JAVA_HOME='C:\Java\jdk-25.0.1'; ./mvnw test -Dfrontend.skip=true`
- Testes do frontend: `cd frontend; npx ng test --watch=false`

## Review Focus

1. `changelog.json` inválido (erro na revisão manual; o build Docker pula os testes): o painel sobe normalmente, sem novidades, com aviso no log. (Task 1)
2. Sessão expira com o modal aberto ou a busca em andamento: o modal não fica sobre a tela de login. (Task 3)
3. Rascunho gerado à noite em UTC-3: a data é a local, não a do dia seguinte. (Task 2)
4. Commit base que ainda existe no repositório local, mas saiu do histórico após rebase: tratado como ausente. (Task 2)
5. Esc com a caixa marcada: vale como fechar com a caixa marcada, então dispensa. (Task 3)

## Estrutura de arquivos

| Arquivo | Papel |
|---|---|
| `backend/src/main/resources/changelog.json` | Publicações |
| `backend/src/main/java/br/isgh/logtomcat/changelog/Release.java` | Modelo do arquivo |
| `.../changelog/ChangelogCatalog.java` | Leitura do arquivo e lista publicada |
| `.../changelog/ChangelogController.java` | API |
| `scripts/novidades.mjs` | Gera o rascunho |
| `frontend/src/app/changelog/changelog-dialog.component.ts` | Modal |
| `frontend/src/app/changelog/changelog.service.ts` | Decide quando abrir e registra a dispensa |

---

### Task 1: API e dispensa por usuário

**Files:**
- Create: `Release.java`, `ChangelogCatalog.java`, `ChangelogController.java` (pacote `br.isgh.logtomcat.changelog`)
- Create: `backend/src/main/resources/changelog.json` com `[]`
- Create: `backend/src/main/resources/db/migration/V13__novidades_dispensadas.sql`
- Modify: `user/AppUser.java`, `user/UserRepository.java`, `META-INF/additional-spring-configuration-metadata.json`
- Test: `backend/src/test/java/br/isgh/logtomcat/changelog/ChangelogCatalogTest.java`, `ChangelogControllerTest.java`; `backend/src/test/resources/changelog-test.json`, `changelog-invalido.json`

**Interfaces:**
- Produces:
  - Item do arquivo: `{"id":1,"date":"2026-12-25","lastCommit":"<hash>","draft":true,"items":[{"type":"NOVO","text":"..."}]}`; `draft` ausente = publicado.
  - `GET /api/changelog` → `[{"id":7,"date":"2026-12-25","pending":true,"items":[{"type":"NOVO","text":"..."}]}]`, `id` decrescente. Não devolve `lastCommit` nem `draft`.
  - `PUT /api/changelog/dismissed`, corpo `{"id":7}` → 204; `id` inexistente ou de rascunho → 400 `{"error":"UNKNOWN_RELEASE"}`.

- [ ] **Step 1: Criar as fixtures**

`changelog-test.json`: publicações `id` 1 a 7 (`date` `2026-12-01` a `2026-12-07`, um item `NOVO` com texto `item <id>`), fora de ordem no arquivo, e a 8 com `"draft": true`. `changelog-invalido.json`: `[{"id": 1,`.

- [ ] **Step 2: Escrever os testes que falham**

`ChangelogCatalogTest` (JUnit puro, `new ChangelogCatalog(new ClassPathResource(...), JsonMapper.builder().build())`):

```java
@Test void publicadasEmOrdemDecrescenteSemRascunho() {
    assertThat(catalog("changelog-test.json").published()).extracting(Release::id).containsExactly(7, 6, 5, 4, 3, 2, 1);
}
@Test void arquivoInvalidoResultaEmListaVazia() {
    assertThat(catalog("changelog-invalido.json").published()).isEmpty();
}
/** O build Docker pula os testes; aqui um erro de revisao no arquivo real aparece antes. */
@Test void arquivoRealEValido() throws Exception {
    Release[] all = JsonMapper.builder().build()
            .readValue(new ClassPathResource("changelog.json").getInputStream(), Release[].class);
    assertThat(all).extracting(Release::id).doesNotHaveDuplicates();
    assertThat(all).allSatisfy(r -> {
        assertThat(r.date()).isNotNull();
        assertThat(r.items()).isNotEmpty().allSatisfy(i -> {
            assertThat(i.type()).isNotNull();
            assertThat(i.text()).isNotBlank();
        });
    });
}
```

`ChangelogControllerTest` (mesmas anotações e `seed()` de `PasswordChangeTest`, com `@SpringBootTest(properties = "logsmonitor.changelog.location=classpath:changelog-test.json")` e a leitora `ana` sem troca de senha pendente; usa `Http.login` e `Http.csrf`). Auxiliar `dismiss(session, id)` faz o PUT:

```java
@Test void semDispensaMarcaAsCincoMaisRecentes() throws Exception {
    mvc.perform(get("/api/changelog").session(ana)).andExpect(status().isOk())
            .andExpect(jsonPath("$[*].id", contains(7, 6, 5, 4, 3, 2, 1)))
            .andExpect(jsonPath("$[?(@.pending == true)].id", contains(7, 6, 5, 4, 3)))
            .andExpect(jsonPath("$[0].date").value("2026-12-07"))
            .andExpect(jsonPath("$[0].items[0].type").value("NOVO"))
            .andExpect(jsonPath("$[0].lastCommit").doesNotExist());
}
@Test void dispensaDeixaPendenteSoOMaisNovo() throws Exception {
    dismiss(ana, 5).andExpect(status().isNoContent());
    mvc.perform(get("/api/changelog").session(ana))
            .andExpect(jsonPath("$[?(@.pending == true)].id", contains(7, 6)));
}
@Test void dispensaNaoVoltaParaIdMenor() throws Exception {
    dismiss(ana, 7).andExpect(status().isNoContent());
    dismiss(ana, 3).andExpect(status().isNoContent());
    assertThat(users.findByUsername("ana").orElseThrow().getChangelogDismissedId()).isEqualTo(7);
}
@Test void dispensaValeSoParaOProprioUsuario() throws Exception {
    dismiss(ana, 7);
    mvc.perform(get("/api/changelog").session(admin)).andExpect(jsonPath("$[0].pending").value(true));
}
@Test void recusaIdInexistenteERascunho() throws Exception {
    for (int id : new int[] {99, 8}) {
        dismiss(ana, id).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("UNKNOWN_RELEASE"));
    }
}
@Test void exigeLoginECsrf() throws Exception {
    mvc.perform(get("/api/changelog")).andExpect(status().isUnauthorized());
    mvc.perform(csrf(put("/api/changelog/dismissed")).contentType(MediaType.APPLICATION_JSON).content("{\"id\":7}"))
            .andExpect(status().isUnauthorized());
    mvc.perform(put("/api/changelog/dismissed").session(ana).contentType(MediaType.APPLICATION_JSON).content("{\"id\":7}"))
            .andExpect(status().isForbidden());
}
```

- [ ] **Step 3: Rodar e ver falhar**

Run: comando do backend com `-Dtest='Changelog*'`. Expected: erro de compilação (classes inexistentes).

- [ ] **Step 4: Implementar**

- `V13`: `alter table app_user add column changelog_dismissed_id integer;`
- `AppUser`: `private Integer changelogDismissedId` com getter; sem setter.
- `UserRepository`: `int dismissChangelog(@Param("username") String username, @Param("id") int id)`, com `@Modifying(clearAutomatically = true) @Transactional` e `update` JPQL que só grava se o valor atual for nulo ou menor que `:id`.
- `record Release(int id, LocalDate date, String lastCommit, Boolean draft, List<Item> items)`, com `record Item(Type type, String text)` e `enum Type { NOVO, MELHORIA, CORRECAO }` aninhados. `Boolean`, e não `boolean`, porque o campo pode faltar.
- `@Component ChangelogCatalog(@Value("${logsmonitor.changelog.location:classpath:changelog.json}") Resource file, JsonMapper json)`; `List<Release> published()`. Lê uma vez no construtor; qualquer erro de leitura vira `log.warn` e lista vazia.
- `ChangelogController`: pendente = `id` maior que o dispensado, entre os 5 mais recentes. `DismissRequest(@NotNull Integer id)` com `@Valid`.
- Documentar `logsmonitor.changelog.location` no arquivo de metadados.

- [ ] **Step 5: Rodar todos os testes do backend**

Expected: `BUILD SUCCESS`, incluindo `FlywayMigrationTest`.

- [ ] **Step 6: Commit**

`git add backend && git commit -m "feat(novidades): adiciona API de novidades por usuário"`

---

### Task 2: Script do rascunho

**Files:**
- Create: `scripts/novidades.mjs`, `scripts/novidades.test.mjs`
- Modify: `README.md` (seção "Publicando novidades", depois de "Docker")

**Interfaces:**
- Consumes: formato de `changelog.json` da Task 1.
- Produces: `node scripts/novidades.mjs [commit-inicial]`; exporta `toItem(subject)`, `localDate(date)` e `run({ cwd, file, since, now })`, que devolve a mensagem a imprimir e lança `Error` com mensagem pronta quando não pode seguir.

- [ ] **Step 1: Escrever os testes que falham** (`node:test`, `assert/strict`)

```js
test('toItem sugere o tipo e tira o prefixo', () => {
  assert.deepEqual(toItem('feat(viewer): adiciona busca'), { type: 'NOVO', text: 'Adiciona busca' });
  assert.deepEqual(toItem('fix: corrige foco'), { type: 'CORRECAO', text: 'Corrige foco' });
  assert.deepEqual(toItem('refactor(grupos): adiciona filtro'), { type: 'MELHORIA', text: 'Adiciona filtro' });
  assert.deepEqual(toItem('feat(api)!: muda rota'), { type: 'NOVO', text: 'Muda rota' });
  assert.deepEqual(toItem('ajuste sem prefixo'), { type: 'MELHORIA', text: 'Ajuste sem prefixo' });
});
test('toItem ignora test, chore, build e docs', () => {
  for (const s of ['test(auth): x', 'chore: x', 'build(backend): x', 'docs: x']) assert.equal(toItem(s), null);
});
test('localDate usa a data local', () => {
  assert.equal(localDate(new Date(2026, 11, 25, 22, 30)), '2026-12-25');
});
```

Testes de `run` em repositório git temporário (`mkdtemp`, `git init`, `user.name` e `user.email` locais, commits com `--allow-empty`):

| Teste | Esperado |
|---|---|
| arquivo `[]` e `since` = 1º commit | publicação `id` 1, `draft: true`, `lastCommit` = `git rev-parse HEAD`, itens em ordem cronológica |
| arquivo com publicação `id` 4 | nova publicação `id` 5, só com commits posteriores ao `lastCommit` da 4; a 4 fica intacta |
| merge com `--no-ff` | o commit de merge não vira item |
| já existe rascunho | lança `/rascunho/`; arquivo idêntico byte a byte |
| só há commits `docs` novos | devolve `/Nenhuma mudança/`; arquivo idêntico |
| `lastCommit` fora do histórico (commit refeito com `--amend`) | lança `/commit inicial/`; arquivo idêntico |
| mesmo caso, com `since` válido | gera o rascunho |
| arquivo `[]` sem `since` | lança `/commit inicial/` |

- [ ] **Step 2: Rodar e ver falhar**

Run: `node --test scripts/novidades.test.mjs`. Expected: FAIL, módulo inexistente.

- [ ] **Step 3: Implementar**

Git via `execFileSync` (sem shell). Pertence ao histórico = `git merge-base --is-ancestor <commit> HEAD`. Commits = `git log --no-merges --reverse --format=%s <base>..HEAD`. A base é `since` ou o `lastCommit` da publicação de maior `id`. Grava JSON com 2 espaços e `\n` final. O bloco principal só roda quando o arquivo é executado diretamente (comparar `process.argv[1]` via `pathToFileURL`), resolve os caminhos a partir da raiz do repositório e, em erro, imprime a mensagem e sai com código 1.

- [ ] **Step 4: Rodar e ver passar**

Run: `node --test scripts/novidades.test.mjs`. Expected: `fail 0`.

- [ ] **Step 5: Documentar no README**

Em até 10 linhas: rodar o comando antes de publicar; reescrever textos, remover itens e apagar `"draft": true`; comitar como `docs:`, para não entrar na próxima lista; rascunho nunca aparece no painel; quando informar o commit inicial.

- [ ] **Step 6: Commit**

`git add scripts README.md && git commit -m "feat(novidades): gera rascunho a partir dos commits"`

---

### Task 3: Modal após o login e pelo menu

**Files:**
- Create: `frontend/src/app/changelog/changelog-dialog.component.ts`, `changelog.service.ts`, `changelog.service.spec.ts`
- Modify: `core/models.ts`, `core/api.service.ts`, `core/auth.service.ts`, `shell.component.ts`
- Test: também `core/auth.service.spec.ts` e `shell.component.spec.ts`

**Interfaces:**
- Consumes: API da Task 1.
- Produces:

```ts
export type ChangelogType = 'NOVO' | 'MELHORIA' | 'CORRECAO';
export const CHANGELOG_LABEL: Record<ChangelogType, string>;
export interface ChangelogRelease { id: number; date: string; pending: boolean; items: { type: ChangelogType; text: string }[] }
// ApiService
changelog(): Observable<ChangelogRelease[]>;
dismissChangelog(id: number): Observable<void>;
// AuthService: true uma única vez após login(); loadMe(), logout() e clear() zeram
consumeLogin(): boolean;
// ChangelogService (root)
showPending(): void;
showAll(): void;
close(): void; // cancela a busca em andamento e fecha o modal sem dispensar
// MAT_DIALOG_DATA do modal; releases null = erro ao buscar; dismiss null = sem a caixa
export interface ChangelogDialogData { releases: ChangelogRelease[] | null; dismiss: WritableSignal<boolean> | null }
```

- [ ] **Step 1: Escrever os testes que falham**

`auth.service.spec.ts`: `consumeLogin()` é `false` no início e após `loadMe` com sucesso; após `login` é `true` e na segunda chamada `false`; após `login` + `logout` é `false`; após `login` + `changePassword` continua `true`.

`changelog.service.spec.ts` (`HttpTestingController`; o modal é lido em `document.querySelector('mat-dialog-container')`, com o overlay limpo entre os testes):

| Teste | Asserções |
|---|---|
| `showPending` só mostra as pendentes | textos das pendentes presentes, da dispensada ausente; data `25/12/2026`; etiquetas "Novo", "Melhoria", "Correção"; caixa presente e desmarcada |
| `showPending` sem pendentes | nenhum modal |
| `showPending` com erro 500 | nenhum modal |
| fechar com a caixa marcada | PUT em `/api/changelog/dismissed` com `{ id: 7 }`, o maior `id` exibido |
| Esc com a caixa marcada | mesmo PUT |
| fechar sem marcar | `expectNone('/api/changelog/dismissed')` |
| falha 500 no PUT | modal fechado, sem erro não tratado |
| `showAll` | todas as publicações, sem a caixa; fechar não faz PUT |
| `showAll` com lista vazia | "Nenhuma novidade publicada." |
| `showAll` com erro 500 | "Não foi possível carregar as novidades." |
| `close` durante a busca | requisição cancelada (`req.cancelled`), nenhum modal |
| `close` com a caixa marcada | modal fechado, sem PUT |

`shell.component.spec.ts`:
- com `consumeLogin` devolvendo `true`, há um GET em `/api/changelog`; sem login recente, `expectNone`;
- o menu do usuário lista, nesta ordem, "Novidades", "Trocar senha" e "Sair"; clicar em "Novidades" chama `showAll`;
- destruir o fixture chama `close`.

- [ ] **Step 2: Rodar e ver falhar**

Run: comando do frontend. Expected: falha de compilação dos specs novos.

- [ ] **Step 3: Implementar**

- Modal no padrão de `ShortcutsDialogComponent`: `h2 mat-dialog-title` "Novidades", `mat-dialog-content` rolável, `mat-checkbox` e botão "Fechar" nas ações. Data com `date: 'dd/MM/yyyy'`. Etiqueta com classe `change-tag` e `[attr.data-type]`, com estilos no componente, no formato de `.cat-tag`.
- Abrir com `{ width: '560px', maxWidth: '95vw', autoFocus: 'dialog' }`.
- `ChangelogService` lê `data.dismiss` em `afterClosed()`, o que cobre o botão, o Esc e o clique fora.
- `ShellComponent`: no construtor, `if (auth.consumeLogin()) changelog.showPending()`; ao destruir, `changelog.close()`. A troca obrigatória de senha acontece fora do shell, então a marca do login ainda vale quando ele é criado.
- "Novidades" é um `button mat-menu-item` antes de "Trocar senha".

- [ ] **Step 4: Rodar testes e build**

Run: `cd frontend; npx ng test --watch=false && npx ng build`. Expected: todos passam e o build termina sem erro.

- [ ] **Step 5: Commit**

`git add frontend && git commit -m "feat(novidades): mostra modal após o login e no menu"`

---

### Task 4: Primeira publicação

**Files:**
- Modify: `backend/src/main/resources/changelog.json`

- [ ] **Step 1: Gravar a publicação**

`id` 1, `date` `2026-12-25`, sem `draft`, `lastCommit` = saída de `git rev-parse HEAD`. Itens, nesta ordem e com estes textos:

| Tipo | Texto |
|---|---|
| NOVO | Novidades do sistema após o login, também disponíveis no menu do usuário |
| NOVO | Busca por nome ao escolher servidor, arquivo ou container no visualizador |
| NOVO | Teclas de atalho no visualizador; F1 mostra a lista |
| NOVO | Categoria do servidor (Produção, Homologação, Desenvolvimento ou Teste), com etiqueta e filtro |
| NOVO | Campo de pesquisa nas telas de Servidores, Usuários, Perfis e Grupos |
| MELHORIA | Novo layout do painel, com menu lateral agrupado por assunto |
| MELHORIA | Cadastro de servidores, usuários, perfis e grupos em janela própria |
| MELHORIA | Nome do servidor no rodapé do log |
| MELHORIA | Aviso da tecla Esc quando a área do log está expandida |
| CORRECAO | Listas de seleção do visualizador liberam o foco após a escolha, Enter ou Esc |

- [ ] **Step 2: Rodar todos os testes** (backend, script e frontend). Expected: todos passam; `arquivoRealEValido` agora valida conteúdo.

- [ ] **Step 3: Conferir no navegador**

Subir o backend com um banco H2 temporário, fora de `./data`, e o frontend com `npm start`. Conferir: o modal aparece após o login; não aparece com F5; fechar sem marcar faz voltar no próximo login; marcar impede de voltar; o menu mostra a lista sem a caixa; usuário com troca de senha obrigatória vê o modal só depois da troca. Encerrar apenas os processos iniciados aqui.

- [ ] **Step 4: Commit**

`git add backend/src/main/resources/changelog.json && git commit -m "docs: publica as primeiras novidades"`
