package br.isgh.logtomcat.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Agente falso para testes: respostas programaveis por caminho, atraso e modo SSE. */
public class FakeAgent implements AutoCloseable {
    private record Reply(int status, String body, String contentType, long delayMs, List<String> sseChunks, boolean stall,
                         Map<String, String> headers, boolean silentAfterChunks) {}

    private final HttpServer server;
    private final Map<String, Reply> routes = new ConcurrentHashMap<>();
    private final AtomicInteger requests = new AtomicInteger();
    private volatile String lastPath;
    private volatile String lastRawPath;
    private volatile String lastQuery;
    private volatile String lastAuthorization;
    private volatile CountDownLatch disconnected = new CountDownLatch(1);

    public FakeAgent() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.setExecutor(Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-agent");
            t.setDaemon(true);
            return t;
        }));
        server.createContext("/", this::handle);
        server.start();
    }

    public String baseUrl() { return "http://127.0.0.1:" + server.getAddress().getPort(); }
    public String lastPath() { return lastPath; }
    /** Caminho como chegou na linha de requisicao, sem decodificar %XX. */
    public String lastRawPath() { return lastRawPath; }
    public String lastQuery() { return lastQuery; }
    public String lastAuthorization() { return lastAuthorization; }
    public int requestCount() { return requests.get(); }

    public FakeAgent respond(String path, int status, String body) {
        return respond(path, status, body, "application/json", 0);
    }

    public FakeAgent respond(String path, int status, String body, String contentType, long delayMs) {
        routes.put(path, new Reply(status, body, contentType, delayMs, null, false, Map.of(), false));
        return this;
    }

    /** Resposta com cabecalhos extras (ex.: Content-Disposition). */
    public FakeAgent respondWithHeaders(String path, int status, String body, String contentType, Map<String, String> headers) {
        routes.put(path, new Reply(status, body, contentType, 0, null, false, Map.copyOf(headers), false));
        return this;
    }

    /** Modo SSE: escreve os chunks e mantem a conexao aberta ate o cliente desconectar. */
    public FakeAgent sse(String path, List<String> chunks) {
        routes.put(path, new Reply(200, null, "text/event-stream", 0, chunks, false, Map.of(), false));
        return this;
    }

    /** Modo SSE que so responde (cabecalhos e chunks) depois de delayMs. */
    public FakeAgent sseDelayed(String path, List<String> chunks, long delayMs) {
        routes.put(path, new Reply(200, null, "text/event-stream", delayMs, chunks, false, Map.of(), false));
        return this;
    }

    /** Modo SSE de agente travado: escreve os chunks e depois fica em silencio (sem ping), com a conexao aberta. */
    public FakeAgent sseThenSilent(String path, List<String> chunks) {
        routes.put(path, new Reply(200, null, "text/event-stream", 0, chunks, false, Map.of(), true));
        return this;
    }

    /** Envia os cabecalhos (Content-Length 100) e trava o corpo por stallMs. */
    public FakeAgent stallBody(String path, long stallMs) {
        routes.put(path, new Reply(200, "", "application/json", stallMs, null, true, Map.of(), false));
        return this;
    }

    public boolean awaitDisconnect(long timeoutMs) throws InterruptedException {
        return disconnected.await(timeoutMs, TimeUnit.MILLISECONDS);
    }

    private void handle(HttpExchange ex) throws IOException {
        requests.incrementAndGet();
        String path = ex.getRequestURI().getPath();
        lastPath = path;
        lastRawPath = ex.getRequestURI().getRawPath();
        lastQuery = ex.getRequestURI().getRawQuery();
        lastAuthorization = ex.getRequestHeaders().getFirst("Authorization");
        Reply r = routes.get(path); // variavel local: lastPath e sobrescrito por requisicoes concorrentes
        try (ex) {
            if (r == null) {
                send(ex, 404, "{\"error\":\"NOT_FOUND\"}", "application/json");
                return;
            }
            if (r.stall()) {
                ex.getResponseHeaders().set("Content-Type", r.contentType());
                ex.sendResponseHeaders(200, 100);
                ex.getResponseBody().flush();
                try {
                    Thread.sleep(r.delayMs());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return;
            }
            if (r.delayMs() > 0) {
                try {
                    Thread.sleep(r.delayMs());
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
            if (r.sseChunks() != null) {
                streamSse(ex, r);
            } else {
                r.headers().forEach((k, v) -> ex.getResponseHeaders().set(k, v));
                send(ex, r.status(), r.body(), r.contentType());
            }
        }
    }

    private void streamSse(HttpExchange ex, Reply r) throws IOException {
        disconnected = new CountDownLatch(1);
        ex.getResponseHeaders().set("Content-Type", r.contentType());
        ex.sendResponseHeaders(200, 0);
        OutputStream out = ex.getResponseBody();
        try {
            for (String c : r.sseChunks()) {
                out.write(c.getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
            if (r.silentAfterChunks()) {
                Thread.sleep(60_000); // agente pendurado: nem dados nem ping
                return;
            }
            while (true) {
                Thread.sleep(50);
                out.write(": ping\n\n".getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (IOException e) {
            disconnected.countDown();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void send(HttpExchange ex, int status, String body, String contentType) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    @Override
    public void close() { server.stop(0); }
}
