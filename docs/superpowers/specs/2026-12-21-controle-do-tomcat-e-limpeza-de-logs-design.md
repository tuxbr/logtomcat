# Agente fora do Tomcat: controle do serviço e limpeza de logs

Data: 2026-12-21.

## 1. Intenção

Hoje o painel só lê logs, por meio do `logagent.war`, que roda **dentro** de cada Tomcat. Para parar, iniciar ou
reiniciar um Tomcat, matar um Tomcat travado (`kill -9`) ou liberar disco apagando logs, alguém entra por SSH no
servidor. Todos os servidores Tomcat são Linux e o Tomcat roda como serviço do **systemd**.

O painel passa a permitir, em servidores do tipo `TOMCAT`:

- **Iniciar, parar e reiniciar** o Tomcat;
- **Forçar parada** (equivalente ao `kill -9`), em botão separado;
- **Apagar logs antigos** (`catalina.AAAA-MM-DD.log`), escolhendo-os na lista;
- **Zerar o `catalina.out`** (esvaziar sem apagar o arquivo).

Por que (dito pelo usuário):
- **Tirar o acesso SSH** da rotina da equipe;
- **Disco enchendo** com logs;
- **Tomcat travando**, às vezes só parando com `kill -9`.

Consequência de projeto: um agente dentro do Tomcat trava e morre junto com ele, e não consegue iniciá-lo. As
ações precisam de um processo **fora do Tomcat**. **Iniciar um Tomcat parado é essencial** (dito pelo usuário).
Como isso exige instalar um serviço separado, o usuário decidiu que **as funções de leitura do `logagent.war`
também passam para ele**: um único agente por servidor, fora do Tomcat, que lê e controla. Ganho extra: o log fica
legível com o Tomcat parado ou travado — justamente quando mais se precisa dele.

### Metas
- Um agente standalone por servidor com a API de leitura atual + controle + limpeza.
- Todas as ações funcionam com o Tomcat em execução, parado ou travado.
- Permissão por grupo e registro de cada ação na auditoria, como já ocorre com as leituras.
- Migração servidor a servidor: o backend continua funcionando com servidores ainda no `logagent.war`
  (só leitura) enquanto os outros já usam o agente novo.

### Fora do escopo
- Servidores `DOCKER` e o `docker-agent` (inalterados).
- Limpeza automática/agendada ou regra "mais de N dias" (o usuário escolheu só a seleção manual).
- Arquivos que não sejam `catalina.*` (ex.: `localhost_access_log.*`, `manager.*`).
- Deploy de war, edição de configuração, console/shell.
- Tomcat sem systemd.

### Seria uma falha
- O agente aceitar qualquer coisa além da API fixa abaixo (execução de comando arbitrário, caminho de arquivo
  livre, nome de serviço vindo da requisição).
- Apagar ou zerar arquivo fora da pasta de logs, apagar o `catalina.out` ou o log datado do dia.
- O agente rodar como root.
- Um usuário executar ação sem a permissão correspondente, ou uma ação não ficar na auditoria.
- A leitura de logs regredir (busca, tail, ao vivo, download) em relação ao `logagent.war`.

## 2. Abordagens

- **A) Agente standalone por servidor, fora do Tomcat (escolhida).** Um `.jar` com serviço systemd próprio,
  rodando com o usuário do Tomcat, com token e API fixa, incluindo as rotas de leitura do `logagent.war`. Chama
  `systemctl` por uma regra de `sudoers` restrita aos comandos exatos. Custo: instalar o serviço e o `sudoers` em
  cada servidor e desinstalar o `logagent.war`.
- **B) SSH a partir do backend.** Nada instalado nos servidores além de chave e `sudoers`, mas o backend guardaria
  chaves SSH de todos os servidores (comprometido o backend, todos os servidores ficam acessíveis) e montaria
  comandos de shell. Não escolhida.
- **C) Ações dentro do `logagent.war`.** Descartada: morre ou trava junto com o Tomcat e não consegue iniciá-lo.
- **A') Serviço de controle separado mantendo o `logagent.war` para leitura.** Primeira versão deste desenho;
  substituída por decisão do usuário: se é para instalar um serviço, ele faz tudo.

**Forçar parada (decidido pelo usuário):** botão separado, não escalada automática. Parar e Reiniciar tentam o
normal; se o Tomcat não parar no prazo, o painel avisa e oferece "Forçar parada", com confirmação e permissão
própria. Implementado com `systemctl kill --signal=SIGKILL <serviço>`, que mata todo o cgroup do serviço sem
precisar descobrir PID.

**Apagar logs (decidido pelo usuário):** marcar arquivos na lista; o painel mostra o espaço que será liberado.

**Permissões (decidido pelo usuário):** três novas ações concedíveis a grupos:
`CONTROL` (iniciar/parar/reiniciar), `FORCE_STOP` (forçar parada) e `CLEAN_LOGS` (apagar antigos e zerar
`catalina.out`). Administradores têm todas, como hoje.

## 3. Desenho

### 3.1 O agente standalone

**Código.** O módulo `agent/` passa a gerar um `.jar` executável (`logagent.jar`).
- Reaproveita sem mudança de comportamento o núcleo que já não depende de servlet: `LogFiles`, `TailReader`,
  `LogSearcher`, `LogFollower`, `EntryParser`, `SearchQuery` e seus testes.
- Mantém a camada web de servlet (`ApiServlet`, `AuthFilter`, `StreamHandler`) e a executa num **Tomcat 9
  embutido** como biblioteca (`tomcat-embed-core`, a mesma que o teste de integração já usa), empacotado num jar
  único. *Decisão nossa, revista ao ler o código:* o `StreamHandler` usa escrita não bloqueante de servlet e trata
  cliente lento, desconexão e limite de streams; reescrevê-lo para o servidor HTTP do JDK seria o maior risco do
  projeto, e o Tomcat embutido o elimina. Java 8 continua sendo o mínimo. Esse Tomcat embutido é só o servidor
  HTTP do agente: não tem relação com o Tomcat da aplicação.
- O `.war` e o `build-jakarta.sh` deixam de ser produzidos (*decisão nossa*). Servidores ainda não migrados
  continuam com o war já instalado até serem trocados.

**Processo.** Serviço systemd próprio (`logagent.service`), com o **mesmo usuário do Tomcat** (dono dos logs).
Reiniciar ou matar o Tomcat não o afeta.

**Configuração.** `/etc/logagent/logagent.properties`, com variáveis `LOGAGENT_*` tendo prioridade (mesmo
`AgentConfig` de hoje, estendido). Chaves atuais mantidas (`auth.token`, `charset`, `max.*`,
`timestamp.pattern`); mudanças e novas:

| Chave | Padrão | Descrição |
|---|---|---|
| `logs.dir` | (agora obrigatório) | Pasta dos `catalina.*` — não há mais `catalina.base` para deduzir |
| `bind.address` / `port` | `0.0.0.0` / `8099` | Onde escuta |
| `allow.from` | (nenhum = todos) | Regex de IP permitido (substitui o `RemoteAddrValve`) |
| `service.name` | `tomcat` | Unidade systemd do Tomcat; **fixo na configuração, nunca vem da requisição** |
| `systemctl` | `/usr/bin/systemctl` | Caminho absoluto |

`serverInfo` do `/api/info`, que hoje é a versão do Tomcat onde o war roda, passa a ser
`"<service.name> (<ActiveState>)"` (ex.: `tomcat (active)`), lido do `systemctl show` (*decisão nossa*: é o que
ajuda no "Testar conexão" do cadastro). O arquivo de configuração é indicado pela propriedade de sistema
`logagent.config`, padrão `/etc/logagent/logagent.properties`.

**Execução de comandos.** Sempre `sudo -n <systemctl> <verbo> [--no-block] <service.name>` via `ProcessBuilder`
com lista de argumentos (sem shell) e tempo limite de 15 s. `sudoers` documentado no README (exemplo para
`service.name=tomcat` e usuário `tomcat`):

```
tomcat ALL=(root) NOPASSWD: /usr/bin/systemctl start --no-block tomcat, \
    /usr/bin/systemctl stop --no-block tomcat, /usr/bin/systemctl restart --no-block tomcat, \
    /usr/bin/systemctl kill --signal=SIGKILL tomcat
```
O status usa `systemctl show` sem sudo.

#### API (contexto raiz, rotas sob `/api`, todas com `Authorization: Bearer`)

Leitura — **idêntica à do `logagent.war`** (mesmos caminhos, parâmetros, respostas e erros), para que o backend não
mude:

`GET /api/info`, `GET /api/files`, `GET /api/files/{nome}/tail|search|stream|download`.

Acréscimos:

| Rota | Efeito |
|---|---|
| `GET /api/info` | Ganha `capabilities: ["read","control","clean"]`; o war antigo não tem o campo → backend trata como só leitura |
| `GET /api/status` | `systemctl show -p ActiveState,SubState,MainPID,ActiveEnterTimestamp,ActiveExitTimestamp` → `{state, subState, pid, since}` |
| `POST /api/service/start` | `start --no-block` |
| `POST /api/service/stop` | `stop --no-block` |
| `POST /api/service/restart` | `restart --no-block` |
| `POST /api/service/kill` | `kill --signal=SIGKILL` |
| `GET /api/files` | Cada item ganha `deletable` e `truncatable`; a resposta passa a ser compatível com a atual (ver nota) |
| `GET /api/disk` | `{free, total}` da partição de `logs.dir` |
| `POST /api/files/delete` | Corpo `{"names": [...]}`; apaga só os elegíveis; responde por arquivo `{name, deleted, reason?}` e bytes liberados |
| `POST /api/files/catalina.out/truncate` | Zera o `catalina.out` com `FileChannel.truncate(0)` |

Nota: `/api/files` hoje devolve uma lista; os campos novos entram em cada item, sem mudar o formato da lista. O
espaço em disco fica numa rota própria por isso.

Regras de arquivo (apagar/zerar):
- Mesmo padrão de nome (`^catalina(\.out|\.\d{4}-\d{2}-\d{2}\.log)$`), resolvido dentro de `logs.dir`
  normalizado; nada de caminhos, `..` ou links simbólicos (`NOFOLLOW_LINKS`).
- **Apagável:** só `catalina.AAAA-MM-DD.log` com data **anterior a hoje** (data local do servidor).
- **Zerável:** só `catalina.out`.
- Ações de serviço respondem `202` com o status logo após o comando; quem acompanha a transição é o painel.
- Erros novos: `403` (IP fora de `allow.from`), `409 NOT_ELIGIBLE`, `502 SYSTEMCTL_FAILED` (com a saída de erro
  resumida). Métodos aceitos: `GET` nas leituras, `POST` nas ações; o resto `405`.

Requisito do servidor, documentado: o `catalina.out` precisa ser escrito em modo append (padrão do `catalina.sh`
com `>>`, ou `StandardOutput=append:` no systemd). Senão, após zerar, o Tomcat continua escrevendo na posição
antiga e o arquivo vira esparso.

### 3.2 Backend

- **Cadastro do servidor:** sem colunas novas. `base_url` passa a apontar para o agente novo
  (ex.: `http://host:8099` em vez de `http://host:8080/logagent`) e o token é o do agente novo.
- **Capacidades:** o backend lê `capabilities` do `/api/info` (já consultado pelo `ServerStatusService`) e só
  oferece controle/limpeza a servidores que as anunciam. Servidor ainda no war: só leitura, como hoje.
- **`ServerAction`:** `CONTROL`, `FORCE_STOP`, `CLEAN_LOGS` entram em `GRANTABLE`. Gravadas em
  `access_group_action` como as demais (a coluna tem 20 caracteres; os nomes cabem).
- **`AgentClient`:** ganha `POST` com corpo JSON e timeouts curtos.
- **Rotas** (exigem acesso ao servidor e a ação indicada):

| Rota | Ação exigida |
|---|---|
| `GET /api/servers/{id}/control/status` | `VIEW` |
| `POST /api/servers/{id}/control/{start\|stop\|restart}` | `CONTROL` |
| `POST /api/servers/{id}/control/kill` | `FORCE_STOP` |
| `GET /api/servers/{id}/disk` | `CLEAN_LOGS` |
| `POST /api/servers/{id}/files/delete` | `CLEAN_LOGS` |
| `POST /api/servers/{id}/files/catalina.out/truncate` | `CLEAN_LOGS` |

  Restrições de arquivo do grupo (`access_group_server_file`) também valem: só se apaga/zera um arquivo que o
  usuário enxerga.
- **CSRF:** as rotas novas são `POST` e seguem a proteção CSRF já configurada (`CsrfCookieFilter`).
- **Auditoria:** cada ação vira um `AuditEvent` com ação `START`, `STOP`, `RESTART`, `KILL`, `DELETE_LOG` (um
  evento por arquivo apagado) ou `TRUNCATE_LOG`, gravado **depois** da resposta do agente. Na falha, a ação ganha
  o sufixo `_FAILED` (ex.: `KILL_FAILED`; o maior, `TRUNCATE_LOG_FAILED`, cabe nos 20 caracteres da coluna),
  sem migração (*decisão nossa*).
- **Status:** a visão do servidor inclui o estado do Tomcat vindo de `/api/status`, para o painel distinguir
  "Tomcat parado" (agente responde, serviço inativo) de "agente fora do ar".

### 3.3 Painel (frontend)

No visualizador, para o servidor selecionado, conforme capacidades e permissões:

```
 SRV-APP-01   ● Em execução desde 21/12 08:14       [Reiniciar] [Parar]          (Forçar parada)
 ───────────────────────────────────────────────────────────────────────────────────────────────
 Logs  —  disco: 3,1 GB livres de 50 GB                         [Apagar selecionados (1,2 GB)]
  ☐ catalina.out              820 MB   hoje 10:02                [Zerar]
     catalina.2026-12-21.log   40 MB   hoje 10:02   (do dia, não pode ser apagado)
  ☑ catalina.2026-12-20.log  610 MB   20/12
  ☑ catalina.2026-12-19.log  590 MB   19/12
```

- **Estados:** Em execução, Parando, Parado, Iniciando, Falhou. Durante transições o painel consulta o status a
  cada 2 s.
- **Parar/Reiniciar:** confirmação com o nome do servidor. Se o estado continuar em "Parando" por mais de 30 s
  (*decisão nossa*), aparece o aviso "O Tomcat não parou" com o botão **Forçar parada** em destaque. O botão
  também fica disponível o tempo todo para quem tem `FORCE_STOP`, de forma discreta.
- **Forçar parada:** confirmação pedindo que o usuário digite o nome do servidor (*decisão nossa*, por ser a
  ação mais destrutiva).
- **Iniciar:** aparece quando o estado é Parado ou Falhou.
- **Limpeza:** caixas de seleção só nos arquivos apagáveis e só para quem tem `CLEAN_LOGS`. A confirmação lista os
  arquivos e o total a liberar. "Zerar" pede confirmação própria. Após a ação, lista e disco são recarregados.
- Os logs continuam visíveis com o Tomcat parado (o agente está fora dele).
- **Admin:** as três permissões novas aparecem nos grupos com rótulos "Controlar Tomcat", "Forçar parada" e
  "Limpar logs". O cadastro de servidor não muda.

### 3.4 Implantação e migração

- No README do módulo: unidade `logagent.service` de exemplo, `sudoers` de exemplo, `logagent.properties` de
  exemplo, requisito do `catalina.out` em append, como restringir a porta ao IP do backend (`allow.from` e/ou
  firewall).
- Migração por servidor: instalar o serviço → testar com `curl /api/info` → trocar `base_url`/token no
  cadastro → remover `logagent.war` e `conf/logagent.properties` do Tomcat.

## 4. Testes

- Agente: os testes atuais do núcleo continuam passando; o teste de integração (`ApiIT`) passa a subir o agente
  pelo mesmo ponto de entrada do jar e cobre as mesmas rotas de leitura (contrato idêntico) e as novas.
- Execução do `systemctl` atrás de uma interface, com implementação falsa nos testes (argumentos exatos, timeout,
  erro). Regras de elegibilidade (do dia, `catalina.out`, `..`, link simbólico, nome fora do padrão); truncate;
  autenticação e `allow.from`.
- Backend: permissões por ação, restrição de arquivo do grupo, auditoria de sucesso e falha, servidor só leitura
  (sem `capabilities`), servidor `DOCKER`; `FakeAgent` estendido com as rotas novas.
- Frontend: botões conforme permissão, capacidade e estado; fluxo "não parou em 30 s → Forçar parada".

## 5. Deixado para o construtor

- Formato exato de exibição dos estados e textos de confirmação.
- Ordem de entrega interna (sugestão: agente standalone só com leitura → controle → limpeza → backend → painel).
