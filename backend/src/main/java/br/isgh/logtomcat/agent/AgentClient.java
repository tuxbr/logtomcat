package br.isgh.logtomcat.agent;

import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.TokenCipher;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import org.springframework.stereotype.Component;

@Component
public class AgentClient {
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

    /** Respostas nao 2xx sao devolvidas; I/O e timeout viram {@link AgentUnavailableException}. timeout nulo = sem limite. */
    public HttpResponse<InputStream> get(Server s, String pathAndQuery, Duration timeout) {
        if (pathAndQuery == null || !pathAndQuery.startsWith("/api/")) {
            throw new IllegalArgumentException("pathAndQuery deve comecar com /api/");
        }
        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(s.getBaseUrl() + pathAndQuery))
                .header("Authorization", "Bearer " + cipher.decrypt(s.getTokenEnc()))
                .GET();
        if (timeout != null) {
            rb.timeout(timeout);
        }
        try {
            return http.send(rb.build(), HttpResponse.BodyHandlers.ofInputStream());
        } catch (IOException e) { // inclui HttpTimeoutException e HttpConnectTimeoutException
            throw new AgentUnavailableException("Agente inacessivel: " + e.getClass().getSimpleName(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AgentUnavailableException("Interrompido", e);
        }
    }

    public JsonNode info(Server s) {
        HttpResponse<InputStream> r = get(s, "/api/info", Duration.ofSeconds(3));
        try (InputStream body = r.body()) {
            if (r.statusCode() != 200) {
                throw new AgentUnavailableException("HTTP " + r.statusCode());
            }
            return mapper.readTree(body);
        } catch (IOException e) {
            throw new AgentUnavailableException("Resposta invalida do agente", e);
        }
    }
}
