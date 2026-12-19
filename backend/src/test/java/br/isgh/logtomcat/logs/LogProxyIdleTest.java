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
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Agente que para de responder no meio do stream (JVM travada, host desligado, rede cortada): sem bytes por
 * logtomcat.stream.idle-timeout, o backend fecha a conexao com o agente, encerra a resposta e libera a vaga.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"logtomcat.stream.max-concurrent=1", "logtomcat.stream.idle-timeout=1s"})
class LogProxyIdleTest {
    private static final String EVENT = "event: lines\ndata: [\"a\"]\n\n";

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

    @Test
    void agenteMudoNoMeioDoStreamEncerraARespostaELiberaAVaga() throws Exception {
        HttpClient client = loggedClient();
        fake.sseThenSilent("/api/files/catalina.out/stream", List.of(EVENT));
        Server s = servers.save(new Server("a", fake.baseUrl(), "9", cipher.encrypt("tok")));
        Grants.grant(groups, "todos", ServerAction.GRANTABLE, List.of(s), List.of(joao));
        HttpRequest stream = HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/stream")))
                .timeout(Duration.ofSeconds(20)).GET().build();

        HttpResponse<InputStream> r = client.send(stream, HttpResponse.BodyHandlers.ofInputStream());
        assertThat(r.statusCode()).isEqualTo(200);
        long t0;
        String body;
        try (InputStream in = r.body()) {
            byte[] first = in.readNBytes(EVENT.length());
            assertThat(new String(first, StandardCharsets.UTF_8)).isEqualTo(EVENT);
            t0 = System.nanoTime();
            body = new String(in.readAllBytes(), StandardCharsets.UTF_8); // EOF quando o vigia age
        }
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertThat(ms).as("stream encerrado pelo vigia de inatividade").isLessThan(5000);
        assertThat(body).doesNotContain("event: lines");

        // a vaga (limite 1) volta: um novo stream e atendido pelo agente, nao recusado
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        String next = "";
        while (System.nanoTime() < deadline) {
            HttpResponse<InputStream> again = client.send(stream, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream in = again.body()) {
                next = again.statusCode() + " " + new String(in.readNBytes(EVENT.length()), StandardCharsets.UTF_8);
            }
            if (next.equals("200 " + EVENT)) {
                break;
            }
            Thread.sleep(100);
        }
        assertThat(next).isEqualTo("200 " + EVENT);
    }
}
