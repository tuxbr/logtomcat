package br.isgh.logtomcat.logs;

import br.isgh.logtomcat.agent.AgentClient;
import br.isgh.logtomcat.agent.AgentUnavailableException;
import br.isgh.logtomcat.audit.AuditService;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

/**
 * Repassa as leituras de log ao agente do servidor. Grava a auditoria antes de chamar o agente
 * (a tentativa de visualizacao e o que importa). Nunca repassa 401: o SPA o trata como sessao expirada.
 */
@RestController
@RequestMapping("/api/servers/{id}/files")
public class LogProxyController {
    private static final Duration SHORT = Duration.ofSeconds(3);
    /** O agente limita a busca a 10 s; folga para a resposta chegar. */
    private static final Duration SEARCH = Duration.ofSeconds(15);
    private static final int BUFFER = 8192;
    private static final int MAX_ERROR_BODY = 64 * 1024;

    private enum Kind { JSON, STREAM, DOWNLOAD }

    private final ServerRepository servers;
    private final AgentClient agent;
    private final AuditService audit;

    public LogProxyController(ServerRepository servers, AgentClient agent, AuditService audit) {
        this.servers = servers;
        this.agent = agent;
        this.audit = audit;
    }

    @GetMapping
    public ResponseEntity<StreamingResponseBody> files(@PathVariable Long id, HttpServletRequest req, Principal user) {
        return proxy(id, null, null, AuditService.LIST, SHORT, Kind.JSON, req, user);
    }

    @GetMapping("/{name}/tail")
    public ResponseEntity<StreamingResponseBody> tail(@PathVariable Long id, @PathVariable String name,
                                                      HttpServletRequest req, Principal user) {
        return proxy(id, name, "tail", AuditService.TAIL, SHORT, Kind.JSON, req, user);
    }

    @GetMapping("/{name}/search")
    public ResponseEntity<StreamingResponseBody> search(@PathVariable Long id, @PathVariable String name,
                                                        HttpServletRequest req, Principal user) {
        return proxy(id, name, "search", AuditService.SEARCH, SEARCH, Kind.JSON, req, user);
    }

    @GetMapping("/{name}/stream")
    public ResponseEntity<StreamingResponseBody> stream(@PathVariable Long id, @PathVariable String name,
                                                        HttpServletRequest req, Principal user) {
        return proxy(id, name, "stream", AuditService.STREAM, null, Kind.STREAM, req, user);
    }

    @GetMapping("/{name}/download")
    public ResponseEntity<StreamingResponseBody> download(@PathVariable Long id, @PathVariable String name,
                                                          HttpServletRequest req, Principal user) {
        return proxy(id, name, "download", AuditService.DOWNLOAD, null, Kind.DOWNLOAD, req, user);
    }

    private ResponseEntity<StreamingResponseBody> proxy(Long id, String name, String op, String action, Duration timeout,
                                                        Kind kind, HttpServletRequest req, Principal user) {
        Server s = servers.findById(id).orElse(null);
        if (s == null) {
            return error(HttpStatus.NOT_FOUND, "NOT_FOUND");
        }
        audit.record(user.getName(), s, name, action);

        String path = name == null ? "/api/files"
                : "/api/files/" + URLEncoder.encode(name, StandardCharsets.UTF_8).replace("+", "%20") + "/" + op;
        if (req.getQueryString() != null) {
            path += "?" + req.getQueryString();
        }
        HttpResponse<InputStream> r;
        try {
            r = agent.get(s, path, timeout);
        } catch (AgentUnavailableException e) {
            return error(HttpStatus.BAD_GATEWAY, "AGENT_UNAVAILABLE");
        }

        int status = r.statusCode();
        InputStream in = r.body();
        if (status >= 200 && status < 300) {
            return ResponseEntity.status(status).headers(successHeaders(kind, r)).body(copy(in));
        }
        if (status == 400 || status == 404 || status == 429) {
            byte[] body;
            try (in) {
                body = in.readNBytes(MAX_ERROR_BODY);
            } catch (IOException e) {
                return error(HttpStatus.BAD_GATEWAY, "AGENT_UNAVAILABLE");
            }
            String ct = r.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(MediaType.APPLICATION_JSON_VALUE);
            return ResponseEntity.status(status).header(HttpHeaders.CONTENT_TYPE, ct).body(out -> out.write(body));
        }
        closeQuietly(in);
        return error(HttpStatus.BAD_GATEWAY, status == 401 || status == 403 ? "AGENT_UNAUTHORIZED" : "AGENT_ERROR");
    }

    private static HttpHeaders successHeaders(Kind kind, HttpResponse<InputStream> r) {
        HttpHeaders h = new HttpHeaders();
        switch (kind) {
            case JSON -> h.setContentType(MediaType.APPLICATION_JSON);
            case STREAM -> {
                h.setContentType(MediaType.TEXT_EVENT_STREAM);
                h.setCacheControl("no-cache");
                h.set("X-Accel-Buffering", "no");
            }
            case DOWNLOAD -> {
                h.set(HttpHeaders.CONTENT_TYPE, r.headers().firstValue(HttpHeaders.CONTENT_TYPE)
                        .orElse(MediaType.APPLICATION_OCTET_STREAM_VALUE));
                r.headers().firstValue(HttpHeaders.CONTENT_DISPOSITION).ifPresent(v -> h.set(HttpHeaders.CONTENT_DISPOSITION, v));
                r.headers().firstValue(HttpHeaders.CONTENT_LENGTH).ifPresent(v -> h.set(HttpHeaders.CONTENT_LENGTH, v));
            }
        }
        return h;
    }

    /**
     * Copia sem bufferizar a resposta inteira. Se o cliente sair (erro ao escrever), fecha o stream do agente
     * na hora, o que derruba a conexao com ele. Erro ao ler do agente e relancado para abortar a resposta.
     */
    private static StreamingResponseBody copy(InputStream in) {
        return out -> {
            try (in) {
                byte[] buf = new byte[BUFFER];
                int n;
                while ((n = in.read(buf)) != -1) {
                    try {
                        out.write(buf, 0, n);
                        out.flush();
                    } catch (IOException clientGone) {
                        closeQuietly(in);
                        return;
                    }
                }
            }
        };
    }

    private static ResponseEntity<StreamingResponseBody> error(HttpStatus status, String code) {
        byte[] body = ("{\"error\":\"" + code + "\"}").getBytes(StandardCharsets.UTF_8);
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(out -> out.write(body));
    }

    private static void closeQuietly(InputStream in) {
        try {
            in.close();
        } catch (IOException ignored) {
            // conexao com o agente ja encerrada
        }
    }
}
