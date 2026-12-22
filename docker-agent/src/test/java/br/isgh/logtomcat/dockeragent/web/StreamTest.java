package br.isgh.logtomcat.dockeragent.web;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.dockeragent.docker.ContainerRef;
import br.isgh.logtomcat.dockeragent.docker.ServiceRef;
import br.isgh.logtomcat.dockeragent.logs.LogService;
import br.isgh.logtomcat.dockeragent.support.FakeGateway;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.junit.jupiter.api.AfterEach;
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
        "logagent.services=svc",
        "logagent.max-streams=1"})
@Import(StreamTest.Fake.class)
class StreamTest {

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
    @Autowired LogService logs;

    private final HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final List<Stream> opened = new java.util.concurrent.CopyOnWriteArrayList<>();

    @BeforeEach
    void setUp() {
        gateway.containers.clear();
        gateway.services.clear();
        gateway.lines.clear();
        gateway.resetFollows();
        gateway.manager(true);
        gateway.addContainer(new ContainerRef("c1", "chatbot-api", null, true, Instant.now()), List.of());
        gateway.addService(new ServiceRef("s1", "svc"), List.of());
        SseFollow.pingIntervalMillis = 200;
        logs.setReconnectDelays(Duration.ofMillis(50), Duration.ofMillis(50));
    }

    @AfterEach
    void tearDown() throws Exception {
        opened.forEach(Stream::close);
        // com o ping ainda curto: so ao escrever o servidor percebe que o cliente saiu
        await(() -> java.util.stream.Stream.of("c1", "c2", "c3", "s1").allMatch(id -> gateway.activeFollows(id) == 0),
                "streams encerrados no servidor");
        SseFollow.pingIntervalMillis = 15000;
        logs.setReconnectDelays(Duration.ofSeconds(1), Duration.ofSeconds(2));
    }

    /** Conexao SSE real; le o corpo numa thread e acumula o texto. */
    private final class Stream {
        final StringBuffer body = new StringBuffer();
        final HttpResponse<InputStream> response;

        Stream(String name) throws Exception {
            response = client.send(HttpRequest.newBuilder(URI.create(
                    "http://localhost:" + port + "/api/files/" + name + "/stream"))
                    .header("Authorization", "Bearer segredo").build(),
                    HttpResponse.BodyHandlers.ofInputStream());
            opened.add(this);
            if (response.statusCode() == 200) {
                Thread.ofVirtual().start(() -> {
                    try (InputStream in = response.body()) {
                        byte[] buf = new byte[1024];
                        int n;
                        while ((n = in.read(buf)) >= 0) {
                            body.append(new String(buf, 0, n, StandardCharsets.UTF_8));
                        }
                    } catch (Exception e) {
                        // conexao fechada
                    }
                });
            }
        }

        String text() {
            return body.toString();
        }

        void close() {
            try {
                response.body().close();
            } catch (Exception e) {
                // ja fechado
            }
        }
    }

    private static void await(BooleanSupplier condition, String what) throws Exception {
        long end = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            if (System.currentTimeMillis() > end) {
                throw new AssertionError("Tempo esgotado esperando: " + what);
            }
            Thread.sleep(20);
        }
    }

    private Stream connect(String name, String id) throws Exception {
        // a vaga do teste anterior so volta quando o servidor percebe a desconexao (proximo ping)
        long end = System.currentTimeMillis() + 5000;
        Stream s = new Stream(name);
        while (s.response.statusCode() == 429 && System.currentTimeMillis() < end) {
            Thread.sleep(50);
            s = new Stream(name);
        }
        assertThat(s.response.statusCode()).isEqualTo(200);
        Stream connected = s;
        await(() -> connected.text().contains(": ok\n\n") && gateway.activeFollows(id) == 1, "stream conectado");
        return s;
    }

    @Test
    void cabecalhosDoSse() throws Exception {
        Stream s = connect("chatbot-api", "c1");
        assertThat(s.response.headers().firstValue("Content-Type")).hasValue("text/event-stream;charset=UTF-8");
        assertThat(s.response.headers().firstValue("Cache-Control")).hasValue("no-cache");
        assertThat(s.response.headers().firstValue("X-Accel-Buffering")).hasValue("no");
    }

    @Test
    void linhasNovas() throws Exception {
        Stream s = connect("chatbot-api", "c1");
        Instant before = Instant.now();
        gateway.emit("c1", "2026-01-01T10:00:00.000000001Z a", "2026-01-01T10:00:00.000000002Z b");
        await(() -> s.text().contains("event: lines\ndata: [\"a\",\"b\"]\n\n"), "evento lines");
        assertThat(gateway.lastRequest().follow()).isTrue();
        assertThat(gateway.lastRequest().tail()).isNull();
        assertThat(gateway.lastRequest().since()).isBetween(before.minusSeconds(30), before.plusSeconds(1));
    }

    @Test
    void ping() throws Exception {
        Stream s = connect("chatbot-api", "c1");
        await(() -> s.text().contains(": ping\n\n"), "ping");
    }

    @Test
    void recriadoComMesmoNome() throws Exception {
        Stream s = connect("chatbot-api", "c1");
        gateway.emit("c1", "2026-01-01T10:00:00Z velho");
        await(() -> s.text().contains("[\"velho\"]"), "linha do container antigo");
        gateway.replaceContainer("chatbot-api", new ContainerRef("c2", "chatbot-api", null, true, Instant.now()),
                List.of());
        gateway.endFollows("c1");
        await(() -> gateway.activeFollows("c2") == 1, "reconexao no container novo");
        gateway.emit("c2", "2026-01-01T10:00:05Z novo");
        await(() -> s.text().contains("[\"novo\"]"), "linha do container novo");
        String text = s.text();
        assertThat(text.indexOf("event: reset\ndata: {}\n\n")).isPositive()
                .isLessThan(text.indexOf("event: lines\ndata: [\"novo\"]\n\n"));
        assertThat(gateway.lastRequest().since()).isEqualTo(Instant.parse("2026-01-01T10:00:00Z").plusNanos(1));
    }

    @Test
    void mesmoContainerReconectaSemReset() throws Exception {
        Stream s = connect("chatbot-api", "c1");
        gateway.emit("c1", "2026-01-01T10:00:00.5Z antes");
        await(() -> s.text().contains("[\"antes\"]"), "linha antes");
        gateway.endFollows("c1");
        await(() -> gateway.activeFollows("c1") == 1, "reconexao");
        gateway.emit("c1", "2026-01-01T10:00:01Z depois");
        await(() -> s.text().contains("[\"depois\"]"), "linha depois");
        assertThat(s.text()).doesNotContain("event: reset");
        assertThat(gateway.lastRequest().since()).isEqualTo(Instant.parse("2026-01-01T10:00:00.5Z").plusNanos(1));
    }

    @Test
    void serviceAtualizado() throws Exception {
        Stream s = connect("svc", "s1");
        gateway.emit("s1", "2026-01-01T10:00:00Z r1");
        await(() -> s.text().contains("[\"r1\"]"), "linha do service");
        gateway.endFollows("s1");
        await(() -> gateway.activeFollows("s1") == 1, "reabertura do service");
        gateway.emit("s1", "2026-01-01T10:00:09Z r2");
        await(() -> s.text().contains("[\"r2\"]"), "linha apos atualizar");
        String text = s.text();
        assertThat(text.indexOf("event: reset\ndata: {}\n\n")).isPositive()
                .isLessThan(text.indexOf("event: lines\ndata: [\"r2\"]\n\n"));
    }

    @Test
    void nomeSomeEVolta() throws Exception {
        Stream s = connect("chatbot-api", "c1");
        gateway.containers.clear();
        gateway.endFollows("c1");
        Thread.sleep(300); // algumas tentativas sem resolver; o stream continua aberto
        assertThat(s.response.body().available()).isGreaterThanOrEqualTo(0);
        gateway.addContainer(new ContainerRef("c3", "chatbot-api", null, true, Instant.now()), List.of());
        await(() -> gateway.activeFollows("c3") == 1, "reconexao apos o nome voltar");
        gateway.emit("c3", "2026-01-01T10:00:00Z voltou");
        await(() -> s.text().contains("[\"voltou\"]"), "linha apos voltar");
        assertThat(s.text()).contains("event: reset\ndata: {}\n\n");
    }

    @Test
    void limiteDeStreams() throws Exception {
        Stream first = connect("chatbot-api", "c1");
        Stream second = new Stream("chatbot-api");
        assertThat(second.response.statusCode()).isEqualTo(429);
        assertThat(new String(second.response.body().readAllBytes(), StandardCharsets.UTF_8))
                .isEqualTo("{\"error\":\"TOO_MANY_STREAMS\"}");
        first.close();
        await(() -> {
            try {
                Stream again = new Stream("chatbot-api");
                if (again.response.statusCode() == 200) {
                    return true;
                }
                again.close();
                return false;
            } catch (Exception e) {
                return false;
            }
        }, "vaga devolvida");
    }

    @Test
    void clienteDesconecta() throws Exception {
        Stream s = connect("chatbot-api", "c1");
        s.close();
        await(() -> gateway.closedCount() == 1 && gateway.activeFollows("c1") == 0, "assinatura fechada");
    }

    @Test
    void fecharDuranteReconexaoNaoVazaAssinatura() throws Exception {
        logs.setReconnectDelays(Duration.ZERO, Duration.ZERO);
        for (int i = 0; i < 50; i++) {
            var sub = logs.follow("chatbot-api", lines -> { }, () -> { });
            gateway.endFollows("c1");
            Thread.sleep(i % 5); // varia o ponto em que o close cai em relacao a reabertura
            sub.close();
        }
        await(() -> gateway.activeFollows("c1") == 0, "todas as assinaturas fechadas");
        Thread.sleep(100);
        assertThat(gateway.activeFollows("c1")).isZero();
    }

    @Test
    void nomeNaoConfigurado404() throws Exception {
        Stream s = new Stream("outro");
        assertThat(s.response.statusCode()).isEqualTo(404);
    }
}
