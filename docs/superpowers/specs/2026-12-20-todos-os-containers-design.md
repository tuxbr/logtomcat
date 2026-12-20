# Docker agent: todos os containers e services em execução

## Por quê

Hoje cada container e cada service do Swarm precisa ser listado em `LOGAGENT_CONTAINERS` / `LOGAGENT_SERVICES`.
A cada novo é preciso editar a variável e recriar o agente. A ideia é o agente mostrar sozinho tudo o que está
ativo no host (e no Swarm).

## Objetivos

- `LOGAGENT_CONTAINERS=*` expõe todos os containers em execução; `LOGAGENT_SERVICES=*` expõe todos os services
  do Swarm. Ambos descobertos a cada chamada, sem reiniciar o agente.
- `LOGAGENT_EXCLUDE` (opcional) esconde containers e services por nome exato (ex.: o próprio agente, o proxy de socket).
- Quem usa lista de nomes ou lista vazia não percebe mudança.

## Fora do escopo

- Filtro por rótulo, projeto do compose ou prefixo.
- Mudanças no backend: um grupo sem arquivos marcados já acessa todos os arquivos do servidor.
- Novas rotas da Engine API: listar services usa `/services`, que o agente já chama.

## Abordagens

- **A, escolhida:** curinga `*` nas variáveis existentes. É explícita, muda pouco e não afeta quem já usa o agente.
- B: lista vazia = todos. Descartada porque mudaria o comportamento de agentes já em uso
  (o `examples/stack.yml` usa `LOGAGENT_CONTAINERS: ""` para mostrar só services).
- C: variáveis novas (`LOGAGENT_ALL_CONTAINERS`...). Descartada porque seria uma segunda forma de dizer a mesma coisa.

## Comportamento

### Containers (`LOGAGENT_CONTAINERS=*`)

- **Listagem (`/api/files`):** os containers com `running=true`, pelo nome do container (no Compose,
  `projeto-servico-1`), menos os de `LOGAGENT_EXCLUDE`.
- **Abrir um nome (`tail`/`search`/`stream`/`download`):** aceita qualquer container existente com esse nome
  exato, parado ou não, que não esteja excluído. Assim quem estava vendo um container que parou continua vendo
  o log. Com `*` não há o fallback pelo rótulo `com.docker.compose.service`, porque a lista já mostra os nomes
  reais.
- Containers das réplicas do Swarm naquele nó aparecem também (ex.: `servico.1.abc123`).

### Services (`LOGAGENT_SERVICES=*`)

- **Listagem:** todos os services do Swarm, pelo nome, menos os de `LOGAGENT_EXCLUDE`. Cada um mostra o log de
  todas as réplicas juntas, como hoje.
- **Sem manager:** a listagem omite os services (para o painel não quebrar); abrir um nome que seria service
  segue o fluxo de container e, se não houver container com esse nome, `404 NOT_FOUND`.
- **Com manager, abrir um nome:** aceita qualquer service existente com esse nome que não esteja excluído.

### Regras comuns

- Nome excluído ou inexistente: `404 NOT_FOUND`.
- **Conflito de nome entre container e service:** o service ganha; o container com o mesmo nome não aparece e
  não é aberto por esse nome. Isso vale tanto com `*` quanto com listas, quando o service vier de `*`.
- Ordem da listagem: containers, depois services (como hoje); dentro de cada grupo, por nome.
- Com listas explícitas, `LOGAGENT_EXCLUDE` não tem efeito sobre os nomes listados.

## Validação na subida

- `*` junto com outros nomes na mesma variável (ex.: `*,portal`): o agente não sobe.
- A validação atual de nome repetido entre as duas listas continua valendo para listas explícitas.
- `LOGAGENT_EXCLUDE` sem nenhum `*` não tem efeito e não impede a subida.

## Documentação

Atualizar `docker-agent/README.md`, `docker-agent/examples/compose.yml`, `docker-agent/examples/stack.yml`,
o comentário do `docker-agent/Dockerfile` e `docker-compose.portainer.agent.yml` com o curinga e o
`LOGAGENT_EXCLUDE`.

## Fica a critério de quem implementar

Onde fica a lógica de "todos" (ex.: `AgentProperties.allContainers()/allServices()`, um `DockerGateway.services()`,
`LogService.files()` e `TargetResolver`) e a estrutura dos testes, seguindo os testes atuais do `docker-agent`.
