package br.isgh.logtomcat.agent;

import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.TokenCipher;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.springframework.stereotype.Component;

@Component
public class AgentClient {
    private static final Duration INFO_TIMEOUT = Duration.ofSeconds(3);
    private static final int MAX_INFO_BYTES = 1024 * 1024;

    /** body so e preenchido quando status == 200. */
    public record InfoResponse(int status, JsonNode body) {}

    /** Resposta lida por inteiro. body e nulo quando tooLarge, ou quando o status nao foi lido. */
    public record Buffered(int status, String contentType, byte[] body, boolean tooLarge) {}

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(3))
            .version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();
    private final TokenCipher cipher;
    private final ObjectMapper mapper;

    public AgentClient(TokenCipher cipher, ObjectMapper mapper) {
        this.cipher = cipher;
        this.mapper = mapper;
    }

    private HttpRequest request(Server s, String pathAndQuery, Duration timeout) {
        if (pathAndQuery == null || !pathAndQuery.startsWith("/api/")) {
            throw new IllegalArgumentException("pathAndQuery deve comecar com /api/");
        }
        String token;
        try {
            token = cipher.decrypt(s.getTokenEnc());
        } catch (RuntimeException e) {
            throw new TokenDecryptException(e);
        }
        try {
            HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(s.getBaseUrl() + pathAndQuery))
                    .header("Authorization", "Bearer " + token).GET();
            if (timeout != null) {
                rb.timeout(timeout);
            }
            return rb.build();
        } catch (IllegalArgumentException e) {
            throw new AgentUnavailableException("URL do agente invalida", e);
        }
    }

    /** Respostas nao 2xx sao devolvidas; I/O e timeout viram {@link AgentUnavailableException}. timeout nulo = sem limite. */
    public HttpResponse<InputStream> get(Server s, String pathAndQuery, Duration timeout) {
        HttpRequest req = request(s, pathAndQuery, timeout);
        try {
            return http.send(req, HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) { // inclui HttpTimeoutException e HttpConnectTimeoutException
            throw new AgentUnavailableException("Agente inacessivel: " + e.getClass().getSimpleName(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentUnavailableException("Interrompido", e);
        }
    }

    /** GET /api/info com limite total de 3 s (cabecalhos e corpo) e corpo de ate 1 MiB. */
    public InfoResponse fetchInfo(Server s) {
        Buffered raw = send(request(s, "/api/info", INFO_TIMEOUT), INFO_TIMEOUT, MAX_INFO_BYTES, false);
        if (raw.status() != 200) {
            return new InfoResponse(raw.status(), null);
        }
        if (raw.tooLarge()) {
            throw new AgentUnavailableException("Resposta invalida do agente");
        }
        try {
            return new InfoResponse(200, mapper.readTree(raw.body()));
        } catch (JacksonException e) {
            throw new AgentUnavailableException("Resposta invalida do agente", e);
        }
    }

    /**
     * GET com prazo total (cabecalhos e corpo) e corpo lido por inteiro, de qualquer status, ate maxBytes.
     * Corpo maior que maxBytes volta com tooLarge=true e body nulo. I/O e prazo esgotado viram
     * {@link AgentUnavailableException}.
     */
    public Buffered getBuffered(Server s, String pathAndQuery, Duration deadline, int maxBytes) {
        return send(request(s, pathAndQuery, deadline), deadline, maxBytes, true);
    }

    private Buffered send(HttpRequest req, Duration deadline, int maxBytes, boolean readAnyStatus) {
        AtomicReference<InputStream> open = new AtomicReference<>();
        AtomicBoolean timedOut = new AtomicBoolean();
        CompletableFuture<Buffered> f = http.sendAsync(req, HttpResponse.BodyHandlers.ofInputStream()).thenApply(r -> {
            InputStream in = r.body();
            open.set(in);
            String contentType = r.headers().firstValue("Content-Type").orElse(null);
            try (in) {
                if (timedOut.get()) {
                    throw new IllegalStateException("timeout");
                }
                if (!readAnyStatus && r.statusCode() != 200) {
                    return new Buffered(r.statusCode(), contentType, null, false);
                }
                byte[] data = in.readNBytes(maxBytes + 1);
                if (data.length > maxBytes) {
                    return new Buffered(r.statusCode(), contentType, null, true);
                }
                return new Buffered(r.statusCode(), contentType, data, false);
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        try {
            return f.get(deadline.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            timedOut.set(true);
            f.cancel(true);
            closeQuietly(open.get());
            throw new AgentUnavailableException("Tempo esgotado", e);
        } catch (ExecutionException e) {
            closeQuietly(open.get());
            throw new AgentUnavailableException("Agente inacessivel", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            f.cancel(true);
            closeQuietly(open.get());
            throw new AgentUnavailableException("Interrompido", e);
        }
    }

    public JsonNode info(Server s) {
        InfoResponse r = fetchInfo(s);
        if (r.status() != 200) {
            throw new AgentUnavailableException("HTTP " + r.status());
        }
        return r.body();
    }

    private static void closeQuietly(InputStream in) {
        if (in != null) {
            try { in.close(); } catch (IOException ignored) { }
        }
    }
}
