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
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Revogacao imediata: desativar, mudar o papel ou trocar a senha de um usuario encerra os streams que ele tem abertos. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LogProxyRevocationTest {
    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired ServerRepository servers;
    @Autowired AccessGroupRepository groups;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;

    FakeAgent fake = new FakeAgent();
    AppUser joao;
    AppUser maria;
    Server server;

    @BeforeEach
    void seed() {
        groups.deleteAll();
        servers.deleteAll();
        users.deleteAll();
        joao = users.save(new AppUser("joao", encoder.encode("senha123"), Role.LEITOR));
        maria = users.save(new AppUser("maria", encoder.encode("senha123"), Role.LEITOR));
        users.save(new AppUser("admin", encoder.encode("senha123"), Role.ADMIN));
        fake.sse("/api/files/catalina.out/stream", List.of("event: lines\ndata: [\"a\"]\n\n"));
        server = servers.save(new Server("a", fake.baseUrl(), "9", cipher.encrypt("tok")));
        Grants.grant(groups, "todos", ServerAction.GRANTABLE, List.of(server), List.of(joao, maria));
    }

    @AfterEach
    void stop() { fake.close(); }

    private String url(String path) { return "http://127.0.0.1:" + port + path; }

    private record Session(HttpClient client, String xsrf) {}

    private Session login(String user) throws Exception {
        CookieManager jar = new CookieManager();
        HttpClient client = HttpClient.newBuilder().cookieHandler(jar).version(HttpClient.Version.HTTP_1_1).build();
        client.send(HttpRequest.newBuilder(URI.create(url("/api/auth/me"))).GET().build(),
                HttpResponse.BodyHandlers.discarding());
        String xsrf = jar.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElseThrow();
        HttpResponse<String> r = client.send(HttpRequest.newBuilder(URI.create(url("/api/auth/login")))
                .header("Content-Type", "application/json").header("X-XSRF-TOKEN", xsrf)
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"" + user + "\",\"password\":\"senha123\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        // o token CSRF muda no login: busca o novo
        client.send(HttpRequest.newBuilder(URI.create(url("/api/auth/me"))).GET().build(),
                HttpResponse.BodyHandlers.discarding());
        String fresh = jar.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElseThrow();
        return new Session(client, fresh);
    }

    private InputStream openStream(Session s) throws Exception {
        HttpResponse<InputStream> r = s.client().send(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + server.getId() + "/files/catalina.out/stream")))
                .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body().read()).isNotEqualTo(-1);
        return r.body();
    }

    /** Le ate o fim em segundo plano (os pings do agente falso chegam a cada 50 ms). */
    private static CompletableFuture<Void> drain(InputStream in) {
        return CompletableFuture.runAsync(() -> {
            try (in) {
                in.transferTo(java.io.OutputStream.nullOutputStream());
            } catch (java.io.IOException e) {
                // reset tambem encerra o stream
            }
        });
    }

    private void admin(Session admin, String method, String path, String json) throws Exception {
        HttpResponse<String> r = admin.client().send(HttpRequest.newBuilder(URI.create(url(path)))
                .header("Content-Type", "application/json").header("X-XSRF-TOKEN", admin.xsrf())
                .method(method, HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).as(r.body()).isBetween(200, 204);
    }

    private void assertStreamDoJoaoTerminaEDaMariaContinua(String method, String path, String json) throws Exception {
        CompletableFuture<Void> joaoStream = drain(openStream(login("joao")));
        InputStream mariaIn = openStream(login("maria"));
        CompletableFuture<Void> mariaStream = drain(mariaIn);
        Thread.sleep(200);
        assertThat(joaoStream).isNotDone();

        admin(login("admin"), method, path, json);

        joaoStream.get(3, TimeUnit.SECONDS); // TimeoutException se o stream continuar aberto
        Thread.sleep(300);
        assertThat(mariaStream).as("streams de outros usuarios seguem abertos").isNotDone();
        mariaIn.close();
    }

    @Test
    void desativarUsuarioEncerraOStreamAberto() throws Exception {
        assertStreamDoJoaoTerminaEDaMariaContinua("PUT", "/api/users/" + joao.getId(), "{\"active\":false}");
    }

    @Test
    void mudarPapelEncerraOStreamAberto() throws Exception {
        assertStreamDoJoaoTerminaEDaMariaContinua("PUT", "/api/users/" + joao.getId(), "{\"role\":\"ADMIN\"}");
    }

    @Test
    void trocarSenhaEncerraOStreamAberto() throws Exception {
        assertStreamDoJoaoTerminaEDaMariaContinua("POST", "/api/users/" + joao.getId() + "/password",
                "{\"password\":\"outrasenha1\"}");
    }
}
