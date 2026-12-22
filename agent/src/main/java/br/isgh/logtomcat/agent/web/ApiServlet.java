package br.isgh.logtomcat.agent.web;

import br.isgh.logtomcat.agent.AgentConfig;
import br.isgh.logtomcat.agent.EntryParser;
import br.isgh.logtomcat.agent.LogFiles;
import br.isgh.logtomcat.agent.LogFollower;
import br.isgh.logtomcat.agent.LogSearcher;
import br.isgh.logtomcat.agent.SearchQuery;
import br.isgh.logtomcat.agent.SearchResult;
import br.isgh.logtomcat.agent.TailReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.servlet.ServletContext;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;

/** API do agente: /api/info, /api/files e /api/files/{name}/(tail|search|stream|download). */
public class ApiServlet extends HttpServlet {

    private static final long serialVersionUID = 1L;

    static final String AGENT_VERSION = "1.0.0";
    private static final int DEFAULT_LINES = 500;
    private static final int DEFAULT_LIMIT = 1000;
    private static final DateTimeFormatter DATE_PARAM = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm[:ss]")
            .withResolverStyle(ResolverStyle.STRICT);
    private static final Logger LOG = Logger.getLogger(ApiServlet.class.getName());

    private AgentConfig config;
    private LogFiles files;
    private TailReader tailReader;
    private LogSearcher searcher;
    private ScheduledExecutorService executor;
    private final AtomicInteger activeStreams = new AtomicInteger();
    private final Set<StreamHandler> streams = Collections.newSetFromMap(new ConcurrentHashMap<StreamHandler, Boolean>());

    @Override
    public void init() {
        ServletContext ctx = getServletContext();
        config = (AgentConfig) ctx.getAttribute(AgentContextListener.CONFIG);
        files = (LogFiles) ctx.getAttribute(AgentContextListener.FILES);
        executor = (ScheduledExecutorService) ctx.getAttribute(AgentContextListener.EXECUTOR);
        tailReader = new TailReader(config.charset(), config.maxTailBytes());
        searcher = new LogSearcher(new EntryParser(config.timestampPattern()), config.charset(),
                config.maxScanBytes(), config.maxTailBytes());
    }

    @Override
    public void destroy() {
        for (StreamHandler h : streams) {
            h.close();
        }
    }

    /**
     * HEAD não é suportado: o HttpServlet o implementa chamando doGet com um corpo descartado, e um
     * stream nessa resposta nunca falharia ao escrever, prendendo a vaga para sempre.
     */
    @Override
    protected void doHead(HttpServletRequest req, HttpServletResponse resp) {
        resp.setStatus(HttpServletResponse.SC_METHOD_NOT_ALLOWED);
        resp.setHeader("Allow", "GET");
    }

    @Override
    protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        try {
            route(req, resp);
        } catch (BadRequest e) {
            Json.error(resp, HttpServletResponse.SC_BAD_REQUEST, "BAD_REQUEST", e.getMessage());
        } catch (NoSuchFileException e) {
            // o arquivo sumiu (rotação) entre a resolução e a leitura
            if (!resp.isCommitted()) {
                resp.reset();
                notFound(resp);
            }
        } catch (IOException | RuntimeException | StackOverflowError e) {
            // nunca deixa um stack trace chegar à página de erro do Tomcat
            LOG.log(Level.WARNING, "logagent: falha em " + req.getPathInfo(), e);
            if (!resp.isCommitted()) {
                resp.reset();
                Json.error(resp, HttpServletResponse.SC_INTERNAL_SERVER_ERROR, "INTERNAL");
            }
        }
    }

    private void route(HttpServletRequest req, HttpServletResponse resp) throws IOException {
        String path = req.getPathInfo();
        if ("/info".equals(path)) {
            info(resp);
            return;
        }
        if ("/files".equals(path)) {
            Json.send(resp, HttpServletResponse.SC_OK, files.list());
            return;
        }
        String[] parts = path == null ? new String[0] : path.split("/", -1);
        // "/files/{name}/{action}" -> ["", "files", name, action]
        if (parts.length != 4 || !parts[0].isEmpty() || !"files".equals(parts[1])) {
            notFound(resp);
            return;
        }
        String name = parts[2];
        String action = parts[3];
        if (!"tail".equals(action) && !"search".equals(action) && !"stream".equals(action)
                && !"download".equals(action)) {
            notFound(resp);
            return;
        }
        Optional<Path> file = files.resolve(name);
        if (!file.isPresent()) {
            notFound(resp);
            return;
        }
        switch (action) {
            case "tail":
                tail(req, resp, file.get());
                break;
            case "search":
                search(req, resp, file.get());
                break;
            case "stream":
                stream(req, resp, name);
                break;
            default:
                download(resp, file.get(), name);
        }
    }

    private void info(HttpServletResponse resp) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agentVersion", AGENT_VERSION);
        body.put("logsDir", config.logsDir().toString());
        body.put("serverInfo", getServletContext().getServerInfo());
        Json.send(resp, HttpServletResponse.SC_OK, body);
    }

    private void tail(HttpServletRequest req, HttpServletResponse resp, Path file) throws IOException {
        int lines = intParam(req, "lines", DEFAULT_LINES);
        List<String> result = tailReader.tail(file, lines);
        Json.send(resp, HttpServletResponse.SC_OK, Collections.singletonMap("lines", result));
    }

    private void search(HttpServletRequest req, HttpServletResponse resp, Path file) throws IOException {
        SearchQuery query;
        try {
            query = new SearchQuery(req.getParameter("text"), "true".equalsIgnoreCase(req.getParameter("regex")),
                    dateParam(req, "from"), dateParam(req, "to"), intParam(req, "limit", DEFAULT_LIMIT));
            query.compile();
        } catch (IllegalArgumentException e) {
            throw new BadRequest(e.getMessage());
        }
        SearchResult result = searcher.search(file, query);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("entries", Json.entries(result.getEntries()));
        body.put("truncated", result.isTruncated());
        Json.send(resp, HttpServletResponse.SC_OK, body);
    }

    private void stream(HttpServletRequest req, HttpServletResponse resp, String name) throws IOException {
        LogFollower follower;
        try {
            follower = new LogFollower(files, name, config.charset(), LocalDate::now);
        } catch (IllegalArgumentException e) {
            notFound(resp);
            return;
        }
        if (activeStreams.incrementAndGet() > config.maxStreams()) {
            activeStreams.decrementAndGet();
            Json.error(resp, 429, "TOO_MANY_STREAMS");
            return;
        }
        StreamHandler handler = new StreamHandler(follower, activeStreams, streams, executor);
        handler.start(req, resp);
    }

    private void download(HttpServletResponse resp, Path file, String name) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            long remaining = Files.size(file); // copia só o tamanho anunciado, mesmo que o arquivo cresça
            resp.setContentType("text/plain; charset=" + config.charset().name());
            resp.setHeader("Content-Disposition", "attachment; filename=\"" + name + "\"");
            resp.setContentLengthLong(remaining);
            OutputStream out = resp.getOutputStream();
            byte[] buf = new byte[8192];
            while (remaining > 0) {
                int n = in.read(buf, 0, (int) Math.min(buf.length, remaining));
                if (n < 0) break;
                out.write(buf, 0, n);
                remaining -= n;
            }
        }
    }

    private int intParam(HttpServletRequest req, String name, int def) {
        String v = req.getParameter(name);
        long n;
        if (v == null || v.isEmpty()) {
            n = def;
        } else {
            try {
                n = Long.parseLong(v.trim());
            } catch (NumberFormatException e) {
                throw new BadRequest("Parâmetro " + name + " inválido");
            }
        }
        return (int) Math.max(1, Math.min(n, config.maxLines()));
    }

    private static LocalDateTime dateParam(HttpServletRequest req, String name) {
        String v = req.getParameter(name);
        if (v == null || v.isEmpty()) return null;
        try {
            return LocalDateTime.parse(v, DATE_PARAM);
        } catch (DateTimeParseException e) {
            throw new BadRequest("Parâmetro " + name + " inválido; use yyyy-MM-dd'T'HH:mm[:ss]");
        }
    }

    private static void notFound(HttpServletResponse resp) throws IOException {
        Json.error(resp, HttpServletResponse.SC_NOT_FOUND, "NOT_FOUND");
    }

    private static final class BadRequest extends IllegalArgumentException {
        private static final long serialVersionUID = 1L;

        BadRequest(String message) {
            super(message);
        }
    }
}
