package br.isgh.logtomcat.dockeragent.web;

import br.isgh.logtomcat.dockeragent.config.AgentProperties;
import br.isgh.logtomcat.dockeragent.docker.DockerGateway;
import br.isgh.logtomcat.dockeragent.logs.LogService;
import br.isgh.logtomcat.dockeragent.logs.LogEntry;
import br.isgh.logtomcat.dockeragent.logs.SearchResult;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
public class ApiController {

    static final String AGENT_VERSION = "1.0.0";
    static final int DEFAULT_LINES = 500;
    static final int DEFAULT_LIMIT = 1000;
    private static final DateTimeFormatter DATE_PARAM = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm[:ss]")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS");

    private final DockerGateway gateway;
    private final LogService logs;
    private final AgentProperties props;
    private final SseFollow sse;

    public ApiController(DockerGateway gateway, LogService logs, AgentProperties props, SseFollow sse) {
        this.gateway = gateway;
        this.logs = logs;
        this.props = props;
        this.sse = sse;
    }

    @GetMapping("/info")
    public Map<String, Object> info() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agentVersion", AGENT_VERSION);
        body.put("logsDir", "docker");
        body.put("serverInfo", "Docker " + gateway.version());
        return body;
    }

    @GetMapping("/files")
    public List<Map<String, Object>> files() {
        return logs.files();
    }

    @GetMapping("/files/{name}/stream")
    public void stream(@PathVariable String name, HttpServletResponse resp) throws IOException {
        sse.stream(name, resp);
    }

    /** Cabecalhos so saem na primeira escrita: erro antes disso ainda vira JSON; sem Content-Length (chunked). */
    @GetMapping("/files/{name}/download")
    public void download(@PathVariable String name, HttpServletResponse resp) throws IOException {
        OutputStream out = new OutputStream() {
            private OutputStream target;

            private OutputStream target() throws IOException {
                if (target == null) {
                    resp.setStatus(HttpServletResponse.SC_OK);
                    resp.setContentType("text/plain; charset=UTF-8");
                    resp.setHeader("Content-Disposition", "attachment; filename=\"" + name + ".log\"");
                    target = resp.getOutputStream();
                }
                return target;
            }

            @Override
            public void write(int b) throws IOException {
                target().write(b);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                target().write(b, off, len);
            }

            @Override
            public void flush() throws IOException {
                target().flush();
            }
        };
        logs.download(name, out);
        out.flush(); // confirma os cabecalhos mesmo com log vazio e evita Content-Length automatico
    }

    @GetMapping("/files/{name}/{action}")
    public Map<String, Object> action(@PathVariable String name, @PathVariable String action,
            @RequestParam(required = false) String lines,
            @RequestParam(required = false) String text,
            @RequestParam(required = false) String regex,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String limit) {
        if ("tail".equals(action)) {
            return Map.of("lines", logs.tail(name, intParam("lines", lines, DEFAULT_LINES)));
        }
        if ("search".equals(action)) {
            return search(name, text, regex, from, to, limit);
        }
        throw new AgentError(404, "NOT_FOUND");
    }

    private Map<String, Object> search(String name, String text, String regex, String from, String to,
            String limit) {
        boolean isRegex = "true".equalsIgnoreCase(regex);
        LocalDateTime start = dateParam("from", from);
        LocalDateTime end = dateParam("to", to);
        int max = intParam("limit", limit, DEFAULT_LIMIT);
        try {
            LogService.compile(text, isRegex);
        } catch (IllegalArgumentException e) {
            throw new AgentError(400, "BAD_REQUEST", e.getMessage());
        }
        SearchResult result = logs.search(name, text, isRegex, start, end, max);
        List<Map<String, Object>> entries = new ArrayList<>();
        for (LogEntry e : result.entries()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("timestamp", e.timestamp() == null ? null : TIMESTAMP.format(e.timestamp()));
            m.put("level", e.level());
            m.put("text", e.text());
            entries.add(m);
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entries", entries);
        body.put("truncated", result.truncated());
        return body;
    }

    private static LocalDateTime dateParam(String param, String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        try {
            return LocalDateTime.parse(value, DATE_PARAM);
        } catch (DateTimeParseException e) {
            throw new AgentError(400, "BAD_REQUEST",
                    "Par\u00e2metro " + param + " inv\u00e1lido; use yyyy-MM-dd'T'HH:mm[:ss]");
        }
    }

    /** Como o agente Tomcat: vazio usa o padrao, lixo e 400, numeros sao limitados a [1, maxLines]. */
    private int intParam(String param, String value, int def) {
        long n = def;
        if (value != null && !value.isEmpty()) {
            try {
                n = Long.parseLong(value.trim());
            } catch (NumberFormatException e) {
                throw new AgentError(400, "BAD_REQUEST", "Par\u00e2metro " + param + " inv\u00e1lido");
            }
        }
        return (int) Math.max(1, Math.min(n, props.maxLines()));
    }
}
