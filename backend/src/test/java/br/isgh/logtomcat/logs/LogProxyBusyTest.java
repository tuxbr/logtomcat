package br.isgh.logtomcat.logs;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.server.TokenCipher;
import br.isgh.logtomcat.support.FakeAgent;
import br.isgh.logtomcat.support.Grants;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.Role;
import br.isgh.logtomcat.user.UserRepository;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Limite de 2 transferencias simultaneas, sem fila: a 3a e recusada na hora. Stream recebe 200 com evento SSE
 * {@code error} BUSY (o EventSource nao ve o status HTTP); download recebe 503 {"error":"BUSY"}.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "logtomcat.stream.max-concurrent=2")
class LogProxyBusyTest {
    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired ServerRepository servers;
    @Autowired AccessGroupRepository groups;
    AppUser joao;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;

    FakeAgent fake = new FakeAgent();

    @AfterEach
    void stop() { fake.close(); }

    private String url(String path) { return "http://127.0.0.1:" + port + path; }

    private HttpClient loggedClient() throws Exception {
        groups.deleteAll();
        servers.deleteAll();
        users.deleteAll();
        joao = users.save(new AppUser("joao", encoder.encode("senha123"), Role.LEITOR));
        CookieManager jar = new CookieManager();
        HttpClient client = HttpClient.newBuilder().cookieHandler(jar).version(HttpClient.Version.HTTP_1_1).build();
        client.send(HttpRequest.newBuilder(URI.create(url("/api/auth/me"))).GET().build(),
                HttpResponse.BodyHandlers.discarding());
        String xsrf = jar.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElseThrow();
        HttpResponse<String> login = client.send(HttpRequest.newBuilder(URI.create(url("/api/auth/login")))
                .header("Content-Type", "application/json").header("X-XSRF-TOKEN", xsrf)
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"joao\",\"password\":\"senha123\"}")).build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(login.statusCode()).isEqualTo(200);
        return client;
    }

    private HttpRequest streamRequest(Server s) {
        return HttpRequest.newBuilder(URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/stream")))
                .timeout(Duration.ofSeconds(10)).GET().build();
    }

    private static final String FIRST_EVENT = "event: lines\ndata: [\"a\"]\n\n";

    @Test
    void limiteDeStreamsRespondeEventoBusyEFechaOAgente() throws Exception {
        HttpClient client = loggedClient();
        fake.sse("/api/files/catalina.out/stream", List.of("event: lines\ndata: [\"a\"]\n\n"));
        Server s = servers.save(new Server("a", fake.baseUrl(), "9", cipher.encrypt("tok")));
        Grants.grant(groups, "todos", ServerAction.GRANTABLE, List.of(s), List.of(joao));

        HttpRequest stream = streamRequest(s);
        List<InputStream> open = new ArrayList<>();
        try {
            for (int i = 0; i < 2; i++) {
                HttpResponse<InputStream> r = client.send(stream, HttpResponse.BodyHandlers.ofInputStream());
                open.add(r.body());
                assertThat(r.statusCode()).isEqualTo(200);
                assertThat(r.body().read()).isNotEqualTo(-1);
            }
            long t0 = System.nanoTime();
            HttpResponse<String> busy = client.send(stream, HttpResponse.BodyHandlers.ofString());
            assertThat(busy.statusCode()).isEqualTo(200);
            assertThat(busy.body()).isEqualTo("event: error\ndata: {\"error\":\"BUSY\"}\n\n");
            assertThat(busy.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
            assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(4000);
            // o stream aberto com o agente para a requisicao rejeitada foi fechado
            assertThat(fake.awaitDisconnect(5000)).isTrue();

            // download no limite continua 503 JSON
            fake.respond("/api/files/catalina.out/download", 200, "conteudo", "text/plain", 0);
            HttpResponse<String> dl = client.send(HttpRequest.newBuilder(
                    URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/download")))
                    .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(dl.statusCode()).isEqualTo(503);
            assertThat(dl.body()).isEqualTo("{\"error\":\"BUSY\"}");
            assertThat(dl.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        } finally {
            for (InputStream in : open) {
                in.close();
            }
        }
    }

    @Test
    void vagaELiberadaQuandoOStreamTermina() throws Exception {
        HttpClient client = loggedClient();
        fake.sse("/api/files/catalina.out/stream", List.of("event: lines\ndata: [\"a\"]\n\n"));
        Server s = servers.save(new Server("a", fake.baseUrl(), "9", cipher.encrypt("tok")));
        Grants.grant(groups, "todos", ServerAction.GRANTABLE, List.of(s), List.of(joao));
        HttpRequest stream = streamRequest(s);

        HttpResponse<InputStream> first = client.send(stream, HttpResponse.BodyHandlers.ofInputStream());
        HttpResponse<InputStream> second = client.send(stream, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(first.body().read()).isNotEqualTo(-1);
        assertThat(second.body().read()).isNotEqualTo(-1);
        first.body().close();
        second.body().close();

        // as duas vagas voltam assim que o servidor percebe a saida dos clientes (BUSY tambem e 200: olha o evento)
        long deadline = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        String got = "";
        while (System.nanoTime() < deadline) {
            HttpResponse<InputStream> r = client.send(stream, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = r.body()) {
                got = r.statusCode() + " " + new String(in.readNBytes(FIRST_EVENT.length()),
                        java.nio.charset.StandardCharsets.UTF_8);
            }
            if (got.equals("200 " + FIRST_EVENT)) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(got).isEqualTo("200 " + FIRST_EVENT);
    }
}
