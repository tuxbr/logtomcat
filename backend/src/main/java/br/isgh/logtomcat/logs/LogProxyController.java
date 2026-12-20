package br.isgh.logtomcat.logs;

import br.isgh.logtomcat.agent.AgentClient;
import br.isgh.logtomcat.agent.AgentUnavailableException;
import br.isgh.logtomcat.audit.AuditService;
import br.isgh.logtomcat.group.ServerAccessService;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.group.UserAccess;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.web.AsyncHandoffFilter;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Duration;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Repassa as leituras de log ao agente do servidor. Grava a auditoria antes de chamar o agente
 * (a tentativa de visualizacao e o que importa). Nunca repassa 401: o SPA o trata como sessao expirada.
 * Rotas JSON (files, tail, search) leem o corpo inteiro com prazo total; stream e download sao repassados
 * sem buffer pelo executor async dedicado (ver AsyncConfig).
 * <p>Erros do stream (que ainda nao comecou) nao usam status HTTP: o EventSource do navegador nao o enxerga. Vao
 * como 200 text/event-stream com um unico evento {@code error} ({@code data: {"error":"CODIGO"}}) e a resposta
 * termina. O download continua com status HTTP e JSON.
 * <p>503 do agente com um codigo de {@link #AGENT_UNAVAILABLE_CODES} (situacoes do agente Docker que o usuario precisa
 * ler) e repassado: 503 com o mesmo JSON, ou evento {@code error} com o codigo no stream. Demais 5xx viram 502.
 */
@RestController
@RequestMapping("/api/servers/{id}/files")
public class LogProxyController {
    private static final Duration SHORT = Duration.ofSeconds(3);
    /** O agente limita a busca a 10 s; folga para a resposta chegar. */
    private static final Duration SEARCH = Duration.ofSeconds(15);
    private static final int MAX_JSON_BODY = 32 * 1024 * 1024;
    private static final int BUFFER = 8192;
    private static final int MAX_ERROR_BODY = 64 * 1024;
    /** Stream do agente ainda nao entregue ao executor; fechado se a tarefa for rejeitada. */
    private static final String UPSTREAM_ATTR = LogProxyController.class.getName() + ".upstream";
    /** Tipo da transferencia em andamento, para o tratamento de BUSY. */
    private static final String KIND_ATTR = LogProxyController.class.getName() + ".kind";

    private enum Kind { STREAM, DOWNLOAD }

    /** Codigos que o agente responde com 503 e que chegam ao usuario sem virar AGENT_ERROR. */
    static final Set<String> AGENT_UNAVAILABLE_CODES = Set.of("LOG_DRIVER_UNSUPPORTED", "NOT_A_MANAGER", "NOT_CONFIGURED");

    private final ServerRepository servers;
    private final AgentClient agent;
    private final AuditService audit;
    private final OpenStreams openStreams;
    private final ServerAccessService access;
    private final ObjectMapper mapper;

    public LogProxyController(ServerRepository servers, AgentClient agent, AuditService audit, OpenStreams openStreams,
                              ServerAccessService access, ObjectMapper mapper) {
        this.mapper = mapper;
        this.access = access;
        this.openStreams = openStreams;
        this.servers = servers;
        this.agent = agent;
        this.audit = audit;
    }

    @GetMapping
    public ResponseEntity<byte[]> files(@PathVariable Long id, HttpServletRequest req, Principal user) {
        return json(id, null, null, AuditService.LIST, ServerAction.VIEW, SHORT, req, user);
    }

    @GetMapping("/{name}/tail")
    public ResponseEntity<byte[]> tail(@PathVariable Long id, @PathVariable String name,
                                       HttpServletRequest req, Principal user) {
        return json(id, name, "tail", AuditService.TAIL, ServerAction.VIEW, SHORT, req, user);
    }

    @GetMapping("/{name}/search")
    public ResponseEntity<byte[]> search(@PathVariable Long id, @PathVariable String name,
                                         HttpServletRequest req, Principal user) {
        return json(id, name, "search", AuditService.SEARCH, ServerAction.SEARCH, SEARCH, req, user);
    }

    @GetMapping("/{name}/stream")
    public ResponseEntity<StreamingResponseBody> stream(@PathVariable Long id, @PathVariable String name,
                                                        HttpServletRequest req, HttpServletResponse res,
                                                        Principal user) {
        return streamed(id, name, "stream", AuditService.STREAM, ServerAction.STREAM, Kind.STREAM, req, res, user);
    }

    @GetMapping("/{name}/download")
    public ResponseEntity<StreamingResponseBody> download(@PathVariable Long id, @PathVariable String name,
                                                          HttpServletRequest req, HttpServletResponse res,
                                                          Principal user) {
        return streamed(id, name, "download", AuditService.DOWNLOAD, ServerAction.DOWNLOAD, Kind.DOWNLOAD, req, res, user);
    }

    private ResponseEntity<byte[]> json(Long id, String name, String op, String action, ServerAction required,
                                        Duration deadline,
                                        HttpServletRequest req, Principal user) {
        Server s = servers.findById(id).orElse(null);
        UserAccess granted = access.forUser(user.getName());
        String denied = denial(granted, s, name, required);
        if (denied != null) {
            return error(statusOf(denied), denied);
        }
        audit.record(user.getName(), s, name, action);
        AgentClient.Buffered r;
        try {
            r = agent.getBuffered(s, agentPath(name, op, req), deadline, MAX_JSON_BODY);
        } catch (AgentUnavailableException e) {
            return error(HttpStatus.BAD_GATEWAY, "AGENT_UNAVAILABLE");
        }
        int status = r.status();
        if (r.tooLarge()) {
            return error(HttpStatus.BAD_GATEWAY, "AGENT_ERROR");
        }
        if (status >= 200 && status < 300) {
            byte[] body = r.body();
            if (name == null) {
                body = visibleOnly(body, granted, s.getId());
                if (body == null) {
                    return error(HttpStatus.BAD_GATEWAY, "AGENT_ERROR");
                }
            }
            return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(body);
        }
        if (passThrough(status)) {
            String ct = r.contentType() != null ? r.contentType() : MediaType.APPLICATION_JSON_VALUE;
            return ResponseEntity.status(status).header(HttpHeaders.CONTENT_TYPE, ct).body(r.body());
        }
        String known = knownUnavailable(status, r.body());
        if (known != null) {
            return error(HttpStatus.SERVICE_UNAVAILABLE, known);
        }
        return error(HttpStatus.BAD_GATEWAY, agentErrorCode(status));
    }

    private ResponseEntity<StreamingResponseBody> streamed(Long id, String name, String op, String action, ServerAction required,
                                                           Kind kind,
                                                           HttpServletRequest req, HttpServletResponse res,
                                                           Principal user) {
        // @GetMapping tambem atende HEAD; HEAD nao pode abrir um stream no agente nem gerar auditoria.
        if (!"GET".equals(req.getMethod())) {
            return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).header(HttpHeaders.ALLOW, "GET").build();
        }
        req.setAttribute(KIND_ATTR, kind);
        Server s = servers.findById(id).orElse(null);
        UserAccess granted = access.forUser(user.getName());
        String denied = denial(granted, s, name, required);
        if (denied != null) {
            return failed(kind, req, statusOf(denied), denied);
        }
        audit.record(user.getName(), s, name, action);
        HttpResponse<InputStream> r;
        try {
            r = agent.get(s, agentPath(name, op, req), null);
        } catch (AgentUnavailableException e) {
            return failed(kind, req, HttpStatus.BAD_GATEWAY, "AGENT_UNAVAILABLE");
        }

        int status = r.statusCode();
        InputStream in = r.body();
        if (status >= 200 && status < 300) {
            req.setAttribute(UPSTREAM_ATTR, in);
            OpenStreams.Upstream upstream = openStreams.register(in, user.getName(), s.getId(), name, required);
            // Revalida depois de registrar: uma revogacao confirmada entre a checagem e o registro nao viu este stream.
            // O listener roda apos o commit, entao ou ele ve o registro ou esta leitura ve a revogacao.
            UserAccess current = access.forUser(user.getName());
            // Relido do banco: pega tambem uma desativacao do servidor confirmada nesse meio tempo.
            String revoked = denial(current, servers.findById(s.getId()).orElse(null), name, required);
            if (revoked != null) {
                openStreams.unregister(in);
                closeQuietly(in);
                req.removeAttribute(UPSTREAM_ATTR);
                return failed(kind, req, statusOf(revoked), revoked);
            }
            return ResponseEntity.status(status).headers(successHeaders(kind, r))
                    .body(copy(in, upstream, kind == Kind.DOWNLOAD, req, res, openStreams));
        }
        String known = status == 503 ? knownUnavailable(status, readErrorBody(in)) : null;
        if (kind == Kind.STREAM) {
            closeQuietly(in);
            return sseError(req, known != null ? known : streamErrorCode(status));
        }
        if (known != null) {
            closeQuietly(in);
            return streamedError(req, HttpStatus.SERVICE_UNAVAILABLE, known);
        }
        if (passThrough(status)) {
            byte[] body;
            try (in) {
                body = in.readNBytes(MAX_ERROR_BODY);
            } catch (IOException e) {
                return streamedError(req, HttpStatus.BAD_GATEWAY, "AGENT_UNAVAILABLE");
            }
            String ct = r.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(MediaType.APPLICATION_JSON_VALUE);
            return ResponseEntity.status(status).header(HttpHeaders.CONTENT_TYPE, ct).body(afterRequestThread(req, out -> out.write(body)));
        }
        closeQuietly(in);
        return streamedError(req, HttpStatus.BAD_GATEWAY, agentErrorCode(status));
    }

    /**
     * Codigo de recusa ou nulo se liberado. Sem arquivo (listagem) vale o servidor; com arquivo, o container
     * nao liberado some (NOT_FOUND) e a acao nao liberada nele e FORBIDDEN_ACTION. Servidor desativado some para o
     * leitor (o acesso dele ja o ignora) e da SERVER_DISABLED ao admin.
     */
    private static String denial(UserAccess granted, Server s, String file, ServerAction required) {
        if (s == null) {
            return "NOT_FOUND";
        }
        if (!s.isActive()) {
            return granted.admin() ? "SERVER_DISABLED" : "NOT_FOUND";
        }
        long serverId = s.getId();
        if (file == null ? !granted.canSee(serverId) : !granted.canSee(serverId, file)) {
            return "NOT_FOUND";
        }
        return granted.can(serverId, file, required) ? null : "FORBIDDEN_ACTION";
    }

    private static HttpStatus statusOf(String denied) {
        return switch (denied) {
            case "NOT_FOUND" -> HttpStatus.NOT_FOUND;
            case "SERVER_DISABLED" -> HttpStatus.CONFLICT;
            default -> HttpStatus.FORBIDDEN;
        };
    }

    /** Remove da listagem do agente os arquivos que o usuario nao ve; nulo se o corpo nao for um array JSON. */
    private byte[] visibleOnly(byte[] body, UserAccess granted, long serverId) {
        if (granted.admin()) {
            return body;
        }
        try {
            JsonNode root = mapper.readTree(body);
            if (root == null || !root.isArray()) {
                return null;
            }
            ArrayNode kept = mapper.createArrayNode();
            for (JsonNode item : root) {
                JsonNode name = item.get("name");
                if (name != null && name.isString() && granted.canSee(serverId, name.asString())) {
                    kept.add(item);
                }
            }
            return mapper.writeValueAsBytes(kept);
        } catch (JacksonException e) {
            return null;
        }
    }

    private static ResponseEntity<StreamingResponseBody> failed(Kind kind, HttpServletRequest req, HttpStatus status,
                                                                String code) {
        return kind == Kind.STREAM ? sseError(req, code) : streamedError(req, status, code);
    }

    /** Codigo de {@link #AGENT_UNAVAILABLE_CODES} num 503 do agente ({"error":CODIGO}); nulo nos demais casos. */
    private String knownUnavailable(int status, byte[] body) {
        if (status != 503 || body == null || body.length == 0) {
            return null;
        }
        try {
            JsonNode root = mapper.readTree(body);
            JsonNode code = root == null || !root.isObject() ? null : root.get("error");
            if (code != null && code.isString() && AGENT_UNAVAILABLE_CODES.contains(code.asString())) {
                return code.asString();
            }
        } catch (JacksonException e) {
            // corpo que nao e JSON: segue como erro generico do agente
        }
        return null;
    }

    /** Le no maximo MAX_ERROR_BODY do corpo de erro; nulo se a leitura falhar. */
    private static byte[] readErrorBody(InputStream in) {
        try {
            return in.readNBytes(MAX_ERROR_BODY);
        } catch (IOException e) {
            return null;
        }
    }

    private static String streamErrorCode(int status) {
        return switch (status) {
            case 400 -> "BAD_REQUEST";
            case 404 -> "NOT_FOUND";
            case 429 -> "TOO_MANY_STREAMS";
            default -> agentErrorCode(status);
        };
    }

    /**
     * Executor async lotado: a tarefa do StreamingResponseBody foi rejeitada. Fecha o stream ja aberto com o
     * agente e responde BUSY (a resposta ainda nao foi enviada; reset descarta os cabecalhos de sucesso): no stream,
     * 200 com evento SSE {@code error}; no download, 503 JSON.
     */
    @ExceptionHandler({TaskRejectedException.class, RejectedExecutionException.class})
    public void busy(HttpServletRequest req, HttpServletResponse res) throws IOException {
        Object upstream = req.getAttribute(UPSTREAM_ATTR);
        if (upstream instanceof InputStream in) {
            openStreams.unregister(in);
            closeQuietly(in);
        }
        if (res.isCommitted()) {
            return;
        }
        res.reset();
        if (req.getAttribute(KIND_ATTR) == Kind.STREAM) {
            res.setStatus(HttpStatus.OK.value());
            res.setContentType(MediaType.TEXT_EVENT_STREAM_VALUE);
            res.setHeader(HttpHeaders.CACHE_CONTROL, "no-cache");
            res.getOutputStream().write(sseErrorBody("BUSY"));
            return;
        }
        res.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getOutputStream().write(errorBody("BUSY"));
    }

    private static String agentPath(String name, String op, HttpServletRequest req) {
        String path = name == null ? "/api/files"
                : "/api/files/" + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20") + "/" + op;
        return req.getQueryString() != null ? path + "?" + req.getQueryString() : path;
    }

    private static boolean passThrough(int status) {
        return status == 400 || status == 404 || status == 429;
    }

    private static String agentErrorCode(int status) {
        return status == 401 || status == 403 ? "AGENT_UNAUTHORIZED" : "AGENT_ERROR";
    }

    private static HttpHeaders successHeaders(Kind kind, HttpResponse<InputStream> r) {
        HttpHeaders h = new HttpHeaders();
        if (kind == Kind.STREAM) {
            h.setContentType(MediaType.TEXT_EVENT_STREAM);
            h.setCacheControl("no-cache");
            h.set("X-Accel-Buffering", "no");
        } else {
            h.set(HttpHeaders.CONTENT_TYPE, r.headers().firstValue(HttpHeaders.CONTENT_TYPE)
                    .orElse(MediaType.APPLICATION_OCTET_STREAM_VALUE));
            r.headers().firstValue(HttpHeaders.CONTENT_DISPOSITION).ifPresent(v -> h.set(HttpHeaders.CONTENT_DISPOSITION, v));
            r.headers().firstValue(HttpHeaders.CONTENT_LENGTH).ifPresent(v -> h.set(HttpHeaders.CONTENT_LENGTH, v));
        }
        return h;
    }

    /**
     * Copia sem bufferizar a resposta inteira. Se o cliente sair (erro ao escrever), fecha o stream do agente
     * na hora, o que derruba a conexao com ele. Se a leitura do agente falhar:
     * <ul>
     * <li>download: lanca {@link UpstreamAbortedException} para o Tomcat derrubar a conexao e o arquivo nao
     * parecer completo. Uma IOException seria tomada pelo Spring como "cliente saiu" e a resposta terminaria
     * normalmente, curta (ou completa, se chunked).</li>
     * <li>stream: apenas encerra; SSE nao tem "completo" e o EventSource reconecta (ex.: agente reiniciado).</li>
     * </ul>
     * A espera por bytes do agente e marcada em {@code upstream}: {@link OpenStreams} fecha o stream se o agente
     * ficar mudo alem do limite, e a leitura falha como acima.
     */
    private static StreamingResponseBody copy(InputStream in, OpenStreams.Upstream upstream, boolean abortOnUpstreamFailure,
                                              HttpServletRequest req, HttpServletResponse res,
                                              OpenStreams openStreams) {
        // O Spring 7 entrega ao StreamingResponseBody um OutputStream cujo flush() nao faz nada; sem flush real cada
        // evento SSE ficaria preso no buffer do Tomcat. Por isso escreve-se direto no stream do servlet.
        return afterRequestThread(req, ignored -> {
            OutputStream out = res.getOutputStream();
            try (in) {
                byte[] buf = new byte[BUFFER];
                while (true) {
                    int n;
                    upstream.reading();
                    try {
                        n = in.read(buf);
                    } catch (IOException upstreamFailed) { // inclui EOF antes do Content-Length e o vigia de inatividade
                        if (abortOnUpstreamFailure) {
                            throw new UpstreamAbortedException();
                        }
                        return;
                    } finally {
                        upstream.idle();
                    }
                    if (n == -1) {
                        return;
                    }
                    try {
                        out.write(buf, 0, n);
                        out.flush();
                    } catch (IOException clientGone) {
                        closeQuietly(in);
                        return;
                    }
                }
            } finally {
                openStreams.unregister(in);
            }
        });
    }

    /**
     * O agente encerrou a resposta antes do fim (caiu no meio de um stream ou download). Sem causa encadeada de
     * proposito: o DisconnectedClientHelper do Spring procura EOFException na cadeia (o HttpClient a usa) e
     * engoliria a excecao como se o cliente tivesse saido. Sem stack trace: o Tomcat registra uma linha por
     * transferencia abortada.
     */
    static class UpstreamAbortedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        UpstreamAbortedException() {
            super("Agente encerrou a resposta antes do fim", null, false, false);
        }
    }

    /**
     * Todo corpo async passa por aqui: a tarefa espera a thread do Tomcat sair dos filtros antes de tocar na
     * resposta (ver {@link AsyncHandoffFilter}). Nenhum corpo deve ser entregue ao Spring sem este wrapper.
     */
    private static StreamingResponseBody afterRequestThread(HttpServletRequest req, StreamingResponseBody body) {
        return out -> {
            AsyncHandoffFilter.awaitRequestThread(req);
            body.writeTo(out);
        };
    }

    private static byte[] errorBody(String code) {
        return ("{\"error\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] sseErrorBody(String code) {
        return ("event: error\ndata: {\"error\":\"" + code + "\"}\n\n").getBytes(StandardCharsets.UTF_8);
    }

    /** Stream que nao pode comecar: 200 text/event-stream com um evento error e fim. */
    private static ResponseEntity<StreamingResponseBody> sseError(HttpServletRequest req, String code) {
        byte[] body = sseErrorBody(code);
        return ResponseEntity.ok().contentType(MediaType.TEXT_EVENT_STREAM).cacheControl(CacheControl.noCache())
                .body(afterRequestThread(req, out -> out.write(body)));
    }

    private static ResponseEntity<byte[]> error(HttpStatus status, String code) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(errorBody(code));
    }

    private static ResponseEntity<StreamingResponseBody> streamedError(HttpServletRequest req, HttpStatus status, String code) {
        byte[] body = errorBody(code);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(afterRequestThread(req, out -> out.write(body)));
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // conexao com o agente ja encerrada
        }
    }
}
