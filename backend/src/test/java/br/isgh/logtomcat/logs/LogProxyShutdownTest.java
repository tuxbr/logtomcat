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
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import br.isgh.logtomcat.LogTomcatApplication;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Ao fechar o contexto, streams abertos terminam na hora em vez de segurar o desligamento gracioso.
 * Sobe um contexto proprio (nao o do cache do Spring Test), pois o teste o fecha.
 */
class LogProxyShutdownTest {
    ConfigurableApplicationContext ctx;
    int port;
    FakeAgent fake = new FakeAgent();

    @AfterEach
    void stop() {
        fake.close();
        if (ctx != null) {
            ctx.close();
        }
    }

    private String url(String path) { return "http://127.0.0.1:" + port + path; }

    @Test
    void fecharOContextoEncerraStreamAbertoRapido() throws Exception {
        ctx = new SpringApplicationBuilder(LogTomcatApplication.class)
                .run("--server.port=0",
                        "--spring.datasource.url=jdbc:h2:mem:shutdown-test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1");
        port = ctx.getEnvironment().getProperty("local.server.port", Integer.class);
        UserRepository users = ctx.getBean(UserRepository.class);
        ServerRepository servers = ctx.getBean(ServerRepository.class);
        AccessGroupRepository groups = ctx.getBean(AccessGroupRepository.class);
        TokenCipher cipher = ctx.getBean(TokenCipher.class);
        PasswordEncoder encoder = ctx.getBean(PasswordEncoder.class);
        AppUser joao = users.save(new AppUser("joao", encoder.encode("senha123"), Role.LEITOR));
        fake.sse("/api/files/big.log/stream", List.of("data: oi\n\n"));
        Server s = servers.save(new Server("a", fake.baseUrl(), "9", cipher.encrypt("tok")));
        Grants.grant(groups, "todos", ServerAction.GRANTABLE, List.of(s), List.of(joao));

        CookieManager jar = new CookieManager();
        HttpClient client = HttpClient.newBuilder().cookieHandler(jar).version(HttpClient.Version.HTTP_1_1).build();
        client.send(HttpRequest.newBuilder(URI.create(url("/api/auth/me"))).GET().build(),
                HttpResponse.BodyHandlers.discarding());
        String xsrf = jar.getCookieStore().getCookies().stream().filter(c -> c.getName().equals("XSRF-TOKEN"))
                .map(HttpCookie::getValue).findFirst().orElseThrow();
        assertThat(client.send(HttpRequest.newBuilder(URI.create(url("/api/auth/login")))
                .header("Content-Type", "application/json").header("X-XSRF-TOKEN", xsrf)
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"joao\",\"password\":\"senha123\"}")).build(),
                HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200);

        HttpResponse<InputStream> r = client.send(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + s.getId() + "/files/big.log/stream"))).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body().readNBytes(10)).isNotEmpty(); // stream ativo e entregando

        long t0 = System.nanoTime();
        ctx.close();
        long closeMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

        // o corpo do stream precisa ter terminado (EOF ou reset), nao ficado pendurado
        long t1 = System.nanoTime();
        try {
            while (r.body().read() != -1) { /* drena */ }
        } catch (java.io.IOException fim) {
            // reset tambem encerra o stream
        }
        long drainMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t1);
        assertThat(closeMs).as("ctx.close()").isLessThan(2500);
        assertThat(drainMs).as("fim do corpo no cliente").isLessThan(2500);
    }
}
