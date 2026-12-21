# logagent-docker

Agente que expõe os logs de containers Docker (e de services do Docker Swarm) pela mesma API do `logagent`
(agente Tomcat): `/api/info`, `/api/files`, `/api/files/{nome}/tail|search|stream|download`. Aqui "arquivo"
significa "container" ou "service" exposto (listado por nome ou descoberto pelo curinga `*`). O backend do LogTomcat o trata como qualquer outro agente.

O agente só chama rotas `GET` da Engine API: `/version`, `/info`, `/containers/json`, `/containers/{id}/json`,
`/containers/{id}/logs`, `/services` e `/services/{id}/logs`.

## Variáveis de ambiente

| Variável | Padrão | Descrição |
|---|---|---|
| `LOGAGENT_AUTH_TOKEN` | (obrigatória) | Token Bearer. Sem ele, `503 NOT_CONFIGURED`, como o agente Tomcat. |
| `LOGAGENT_CONTAINERS` | vazio | Nomes de containers expostos, separados por vírgula (ex.: `chatbot-api,portal`), ou `*` para todos os containers em execução. |
| `LOGAGENT_SERVICES` | vazio | Nomes de services do Swarm expostos (ex.: `chatbot_api`), ou `*` para todos os services. |
| `LOGAGENT_EXCLUDE` | vazio | Nomes de containers/services escondidos do curinga `*`, exatos ou máscaras: `*` casa qualquer sequência e `?` um caractere, diferenciando maiúsculas (ex.: `logagent-docker,docker-proxy,pgadmin*`). No Compose, use o nome do container (`projeto-servico-1`, ou o `container_name`), não o nome do serviço; `projeto-*` esconde todos os do projeto. Não afeta nomes listados. |
| `LOGAGENT_TIMEZONE` | fuso do container | Fuso usado para mostrar datas e interpretar `from`/`to`. |
| `LOGAGENT_MAX_LINES` | `10000` | Igual ao agente Tomcat. |
| `LOGAGENT_MAX_SCAN_LINES` | `200000` | Máximo de linhas lidas do Docker numa busca. |
| `LOGAGENT_MAX_STREAMS` | `10` | Igual ao agente Tomcat. |
| `LOGAGENT_DOCKER_HOST` | `unix:///var/run/docker.sock` | Endereço do Docker; aceita `tcp://` para um proxy de socket. |
| `LOGAGENT_ALLOWED_IPS` | vazio (todos) | IPs/CIDRs (IPv4 ou IPv6, literais) que podem chamar o agente; os demais recebem 403. Hostname ou regra malformada impede a subida. |

Um nome não pode aparecer em `LOGAGENT_CONTAINERS` e `LOGAGENT_SERVICES` ao mesmo tempo, e `*` precisa ser o
único valor da variável (`*,portal` não é aceito): nesses casos o agente não sobe. Só o que está nas listas (ou é
descoberto pelo curinga) existe para a API; qualquer outro nome responde `404 NOT_FOUND`.

## Segurança

> **Montar `/var/run/docker.sock` dá controle total do Docker, mesmo com `:ro`.** O `:ro` não restringe a API
> do Docker. A garantia de "somente leitura" é o código do agente, que só chama as rotas `GET` listadas acima.

- **Proxy de socket (recomendado como reforço).** Coloque um proxy que só libere leitura entre o agente e o Docker,
  por exemplo `tecnativa/docker-socket-proxy`:

  ```yaml
  services:
    docker-proxy:
      image: tecnativa/docker-socket-proxy
      environment:
        CONTAINERS: 1
        SERVICES: 1
        TASKS: 1
        NODES: 1
        INFO: 1
        VERSION: 1
        # todas as demais rotas ficam em 0 (padrão)
      volumes:
        - /var/run/docker.sock:/var/run/docker.sock:ro
    logagent-docker:
      image: logagent-docker
      environment:
        LOGAGENT_DOCKER_HOST: tcp://docker-proxy:2375
        LOGAGENT_AUTH_TOKEN: troque-por-um-token-longo
        LOGAGENT_CONTAINERS: chatbot-api
  ```

  Nesse arranjo o agente não precisa montar o socket nem de `group_add`.
- **Não publique a porta do agente para fora.** Só o backend deve alcançá-lo: use uma rede Docker compartilhada
  e/ou `LOGAGENT_ALLOWED_IPS`. Não use `ports:` nos exemplos.
- A imagem roda com usuário não root. Para ler o socket, passe o grupo dele com `group_add`, usando o GID do
  `docker.sock` no host (`stat -c '%g' /var/run/docker.sock`).

## Drivers de log

A Engine API só devolve log com os drivers `json-file`, `local` ou `journald` (ou com "dual logging", Docker
20.10+). Com outro driver as operações respondem `503 LOG_DRIVER_UNSUPPORTED`. Recomenda-se `json-file` ou `local`
com rotação, por exemplo `--log-opt max-size=10m --log-opt max-file=5` (ou `logging.options` no compose).

## Resolução dos nomes

- **Container:** o container com esse nome exato (incluindo parados). Se não houver, o container cujo rótulo
  `com.docker.compose.service` é igual ao nome (o em execução mais recente, se houver vários).
- **Service:** o service do Swarm com esse nome, com o log de todas as réplicas juntas. Exige que o Docker do
  agente seja um manager; caso contrário, `503 NOT_A_MANAGER`.

### Curinga `*`

- **`LOGAGENT_CONTAINERS=*`:** a lista (`/api/files`) mostra os containers em execução, pelo nome do container
  (no Compose, `projeto-servico-1`), em ordem alfabética, sem os de `LOGAGENT_EXCLUDE`. Abrir um nome aceita
  qualquer container com esse nome exato, inclusive parado: quem estava vendo um container que parou continua
  vendo o log. Não há a busca pelo rótulo `com.docker.compose.service`. Num nó do Swarm, os containers das
  réplicas daquele nó aparecem também (ex.: `servico.1.abc123`), a menos que o service delas já esteja na
  lista (com `LOGAGENT_SERVICES=*` num manager): aí só o service aparece.
- **`LOGAGENT_SERVICES=*`:** a lista mostra todos os services do Swarm, em ordem alfabética, sem os de
  `LOGAGENT_EXCLUDE`. Se o Docker do agente não for manager, os services são omitidos da lista.
- **Mesmo nome em container e service:** o service ganha; o container com esse nome não aparece.
- Os novos containers e services aparecem sem reiniciar o agente.

## Exemplos

- Um host com Compose: [`examples/compose.yml`](examples/compose.yml)
- Swarm (1 réplica em `node.role == manager`): [`examples/stack.yml`](examples/stack.yml)

Construir a imagem a partir da raiz do repositório:

```bash
docker build -t logagent-docker docker-agent
```

Um host que também é nó do Swarm pode ter um único agente com `LOGAGENT_CONTAINERS` e `LOGAGENT_SERVICES`.

## Verificação

De dentro da rede Docker (o agente não publica porta):

```bash
curl -s -H "Authorization: Bearer $TOKEN" http://logagent-docker:8080/api/info
curl -s -H "Authorization: Bearer $TOKEN" http://logagent-docker:8080/api/files
curl -s -H "Authorization: Bearer $TOKEN" "http://logagent-docker:8080/api/files/chatbot-api/tail?lines=50"
```

`/api/info` deve devolver `serverInfo` como `Docker 27.x.x` e `logsDir` como `docker`.

## API

A mesma do `logagent` (mesmas rotas, parâmetros, JSON, eventos SSE e códigos de erro). Diferenças: `size` é `-1`
(o Docker não informa o tamanho do log), `rotated` nunca é emitido, e o evento `reset` indica que o container foi
recriado ou o service atualizado.
