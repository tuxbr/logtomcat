package br.isgh.logtomcat.logs;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.server.TokenCipher;
import br.isgh.logtomcat.support.FakeAgent;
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

/** Executor async com 2 threads e sem fila: o 3o stream simultaneo recebe 503 BUSY na hora. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"logtomcat.async.core-threads=2", "logtomcat.async.max-threads=2"})
class LogProxyBusyTest {
    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired ServerRepository servers;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;

    FakeAgent fake = new FakeAgent();

    @AfterEach
    void stop() { fake.close(); }

    private String url(String path) { return "http://127.0.0.1:" + port + path; }

    @Test
    void executorLotadoResponde503BusyEFechaOAgente() throws Exception {
        servers.deleteAll();
        users.deleteAll();
        users.save(new AppUser("joao", encoder.encode("senha123"), Role.LEITOR));
        fake.sse("/api/files/catalina.out/stream", List.of("event: lines\ndata: [\"a\"]\n\n"));
        Server s = servers.save(new Server("a", fake.baseUrl(), "9", cipher.encrypt("tok")));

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

        HttpRequest stream = HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/stream")))
                .timeout(Duration.ofSeconds(10)).GET().build();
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
            assertThat(busy.statusCode()).isEqualTo(503);
            assertThat(busy.body()).isEqualTo("{\"error\":\"BUSY\"}");
            assertThat(busy.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
            assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(4000);
            // o stream aberto com o agente para a requisicao rejeitada foi fechado
            assertThat(fake.awaitDisconnect(5000)).isTrue();
        } finally {
            for (InputStream in : open) {
                in.close();
            }
        }
    }
}
