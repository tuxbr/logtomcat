package br.isgh.logtomcat.dockeragent.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.LogDriverUnsupportedException;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "logagent.auth-token=segredo",
        "logagent.containers=chatbot-api",
        "logagent.services=svc"})
@Import(DownloadTest.Fake.class)
class DownloadTest {

    @TestConfiguration
    static class Fake {
        @Bean
        @Primary
        FakeGateway fakeGateway() {
            return new FakeGateway();
        }
    }

    @LocalServerPort int port;
    @Autowired FakeGateway gateway;

    private final HttpClient client = HttpClient.newHttpClient();

    @BeforeEach
    void setUp() {
        gateway.containers.clear();
        gateway.services.clear();
        gateway.lines.clear();
        gateway.manager(true);
        gateway.addContainer(new ContainerRef("c1", "chatbot-api", null, true, Instant.now()),
                List.of("2026-01-01T10:00:00Z primeira", "2026-01-01T10:00:01Z a\u00e7\u00e3o \u00e9 \u00fc"));
        gateway.addService(new ServiceRef("s1", "svc"), List.of(
                "2026-01-01T10:00:02Z r2", "2026-01-01T10:00:01Z r1"));
    }

    private HttpResponse<byte[]> get(String name) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(
                "http://localhost:" + port + "/api/files/" + name + "/download"))
                .header("Authorization", "Bearer segredo").build(), HttpResponse.BodyHandlers.ofByteArray());
    }

    @Test
    void cabecalhosECorpo() throws Exception {
        HttpResponse<byte[]> r = get("chatbot-api");
        assertThat(r.statusCode()).isEqualTo(200);
        // o Tomcat embutido normaliza o espaco antes de charset; o agente Tomcat tem o mesmo comportamento
        assertThat(r.headers().firstValue("Content-Type").orElse("").replace(" ", ""))
                .isEqualTo("text/plain;charset=UTF-8");
        assertThat(r.headers().firstValue("Content-Disposition")).hasValue("attachment; filename=\"chatbot-api.log\"");
        assertThat(r.headers().firstValue("Content-Length")).isEmpty();
        assertThat(new String(r.body(), StandardCharsets.UTF_8))
                .isEqualTo("primeira\na\u00e7\u00e3o \u00e9 \u00fc\n");
        assertThat(gateway.lastRequest().tail()).isNull();
        assertThat(gateway.lastRequest().follow()).isFalse();
    }

    @Test
    void serviceSaiNaOrdemDeChegada() throws Exception {
        assertThat(new String(get("svc").body(), StandardCharsets.UTF_8)).isEqualTo("r2\nr1\n");
    }

    @Test
    void comecaAEscreverAntesDaAssinaturaTerminar() throws Exception {
        gateway.hang = true; // a assinatura nao termina enquanto o teste nao liberar
        try {
            HttpResponse<java.io.InputStream> r = client.send(HttpRequest.newBuilder(URI.create(
                    "http://localhost:" + port + "/api/files/svc/download"))
                    .header("Authorization", "Bearer segredo").build(), HttpResponse.BodyHandlers.ofInputStream());
            try (java.io.InputStream in = r.body()) {
                byte[] first = in.readNBytes("r2\nr1\n".length());
                assertThat(new String(first, StandardCharsets.UTF_8)).isEqualTo("r2\nr1\n");
                gateway.hang = false;
                assertThat(in.readAllBytes()).isEmpty();
            }
        } finally {
            gateway.hang = false;
        }
    }

    @Test
    void naoConfigurado404SemCabecalhoDeAnexo() throws Exception {
        HttpResponse<byte[]> r = get("outro");
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.headers().firstValue("Content-Disposition")).isEmpty();
        assertThat(new String(r.body(), StandardCharsets.UTF_8)).contains("NOT_FOUND");
    }

    @Test
    void driverSemLeitura503() throws Exception {
        gateway.failLogs("c1", new LogDriverUnsupportedException("sem leitura"));
        HttpResponse<byte[]> r = get("chatbot-api");
        assertThat(r.statusCode()).isEqualTo(503);
        assertThat(r.headers().firstValue("Content-Disposition")).isEmpty();
    }
}
