# logagent

## O que é

Pequena aplicação web (.war) que roda dentro de cada Tomcat e expõe, via HTTP somente leitura, os arquivos `catalina.*` da pasta de logs: lista de arquivos, últimas linhas, busca por texto/regex/data, acompanhamento contínuo (SSE) e download. É consumida pelo backend central do painel de logs; não deve ser exposta aos usuários finais.

## Requisitos

- Java 8 ou superior
- Tomcat 9 ou 10.x

## Instalação Tomcat 9

1. Copie `logagent.war` (gerado por `mvn package`) para `$CATALINA_BASE/webapps/`.
2. Crie `$CATALINA_BASE/conf/logagent.properties` (veja Configuração). Sem `auth.token` o agente responde `503 NOT_CONFIGURED`.

## Instalação Tomcat 10

O Tomcat 10 usa `jakarta.servlet`, então o war original (`javax.servlet`) precisa ser convertido.

**Rota principal: war convertido.** Gere `target/logagent-jakarta.war` com `./build-jakarta.sh` e copie para `webapps/` com o nome `logagent.war`:

```sh
cp target/logagent-jakarta.war $CATALINA_BASE/webapps/logagent.war
```

**Alternativa: `webapps-javaee/`.** O Tomcat 10.1 converte automaticamente wars colocados em `webapps-javaee/` (legacyAppBase). Copie o `logagent.war` original para `$CATALINA_BASE/webapps-javaee/` (crie a pasta se não existir). Testado com `tomcat:10.1-jdk11`: o Tomcat converte e implanta em `webapps/`.

Em ambos os casos, crie `conf/logagent.properties`.

## Configuração

Arquivo: `${catalina.base}/conf/logagent.properties`. Cada chave também pode ser definida por variável de ambiente `LOGAGENT_<CHAVE_EM_MAIUSCULAS_COM_UNDERSCORE>`, que tem prioridade sobre o arquivo.

| Chave | Variável | Padrão | Descrição |
|---|---|---|---|
| `auth.token` | `LOGAGENT_AUTH_TOKEN` | (nenhum, obrigatório) | Token Bearer exigido nas requisições |
| `logs.dir` | `LOGAGENT_LOGS_DIR` | `${catalina.base}/logs` | Pasta dos logs |
| `charset` | `LOGAGENT_CHARSET` | `UTF-8` | Codificação dos logs (compatível com ASCII) |
| `max.lines` | `LOGAGENT_MAX_LINES` | `10000` | Máximo de linhas/entradas por resposta (tail usa 500 por padrão) |
| `max.scan.bytes` | `LOGAGENT_MAX_SCAN_BYTES` | `268435456` (256 MiB) | Máximo de bytes varridos numa busca |
| `max.tail.bytes` | `LOGAGENT_MAX_TAIL_BYTES` | `16777216` (16 MiB) | Máximo de bytes lidos do fim do arquivo no tail |
| `max.streams` | `LOGAGENT_MAX_STREAMS` | `10` | Conexões de acompanhamento simultâneas |
| `timestamp.pattern` | `LOGAGENT_TIMESTAMP_PATTERN` | `dd-MMM-yyyy HH:mm:ss.SSS` | Formato do timestamp no início de cada entrada |

Exemplo mínimo:

```properties
auth.token=troque-por-um-token-longo
# charset=ISO-8859-1
```

## Restringir acesso por IP

Crie `conf/Catalina/localhost/logagent.xml` permitindo apenas o IP do backend (ajuste o IP):

```xml
<Context>
  <Valve className="org.apache.catalina.valves.RemoteAddrValve"
         allow="10\.0\.0\.5" />
</Context>
```

Para Tomcat implantado por `webapps-javaee/`, o mesmo arquivo vale (contexto `logagent`). O valor de `allow` é uma expressão regular.

## Verificação

```sh
curl -H "Authorization: Bearer SEU_TOKEN" http://host:8080/logagent/api/info
# {"agentVersion":"1.0.0","logsDir":"/opt/tomcat/logs","serverInfo":"Apache Tomcat/10.1.63"}
```

## API

Contexto `/logagent`, rotas sob `/api`, todas com `Authorization: Bearer <token>`.

| Rota | Descrição |
|---|---|
| `GET /api/info` | Versão do agente, pasta de logs e versão do Tomcat |
| `GET /api/files` | Arquivos `catalina.*` (`catalina.out` primeiro; depois do mais novo ao mais antigo) |
| `GET /api/files/{nome}/tail?lines=N` | Últimas N linhas |
| `GET /api/files/{nome}/search?text=&regex=false&from=&to=&limit=` | Busca; `from`/`to` em `yyyy-MM-dd'T'HH:mm[:ss]` (hora local do servidor) |
| `GET /api/files/{nome}/stream` | Acompanhamento contínuo (`text/event-stream`) |
| `GET /api/files/{nome}/download` | Download do arquivo |

Erros: `400 BAD_REQUEST`, `401`, `404 NOT_FOUND`, `429 TOO_MANY_STREAMS`, `503 NOT_CONFIGURED`.

Onde a busca começa (o log é cronológico):

- com `from`: uma busca binária por posição no arquivo acha a primeira entrada com data ≥ `from`, e a varredura segue dali, até `max.scan.bytes`;
- sem `from`, num arquivo (ou trecho até `to`) maior que `max.scan.bytes`: varre só os últimos `max.scan.bytes` (as entradas mais recentes) e responde `truncated: true`;
- `stream` só anuncia `rotated` para quem começou seguindo o arquivo do dia (ou o de ontem, enquanto o do dia não existe); um arquivo datado antigo nunca rotaciona.

## Limitações

- Com o Tomcat parado, o log fica indisponível (o agente roda dentro dele).
- `timestamp.pattern` deve ter largura fixa e não pode ter literais entre aspas.
- Valores pequenos de `max.scan.bytes` (menos de 16 KiB) são aproximados, por causa da leitura antecipada.
- Configuração inválida faz a aplicação falhar no deploy, com log SEVERE citando o arquivo de configuração.
- O charset deve ser compatível com ASCII (UTF-8 ou ISO-8859-1).
- Buscas são interrompidas após 10 s.

## Build

```sh
export MAVEN_OPTS="-Djavax.net.ssl.trustStoreType=Windows-ROOT"   # só no Windows, se houver erro PKIX
mvn package            # gera target/logagent.war (roda testes unitários)
./build-jakarta.sh     # gera target/logagent-jakarta.war
```

`mvn verify` também roda os testes de integração em um Tomcat 9 embutido. O `build-jakarta.sh` baixa (e guarda em `target/`) o `jakartaee-migration-1.0.8-shaded.jar` do Maven Central.
