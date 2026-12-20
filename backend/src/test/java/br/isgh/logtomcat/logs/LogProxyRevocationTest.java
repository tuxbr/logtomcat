package br.isgh.logtomcat.logs;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.group.AccessGroup;
import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.GroupAccessChangedEvent;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.server.TokenCipher;
import br.isgh.logtomcat.support.FakeAgent;
import br.isgh.logtomcat.support.Grants;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.UserRepository;
import java.io.InputStream;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Revogacao imediata: desativar, mudar o papel ou trocar a senha de um usuario encerra os streams que ele tem abertos. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LogProxyRevocationTest {
    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired ServerRepository servers;
    @Autowired AccessGroupRepository groups;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;
    @Autowired ApplicationEventPublisher events;

    static final java.util.List<Set<String>> GROUP_EVENTS = new java.util.concurrent.CopyOnWriteArrayList<>();

    @org.springframework.boot.test.context.TestConfiguration
    static class Recorder {
        @org.springframework.context.event.EventListener
        void on(GroupAccessChangedEvent e) { GROUP_EVENTS.add(e.usernames()); }
    }

    FakeAgent fake = new FakeAgent();
    AppUser joao;
    AppUser maria;
    Server server;

    @BeforeEach
    void seed() {
        groups.deleteAll();
        servers.deleteAll();
        users.deleteAll();
        profiles.findAll().stream().filter(p -> !p.isSystemProfile()).forEach(profiles::delete);
        joao = Users.leitor(users, "joao", "senha123", encoder);
        maria = Users.leitor(users, "maria", "senha123", encoder);
        Users.admin(users, profiles, "admin", "senha123", encoder);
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
        return openStream(s, server);
    }

    private InputStream openStream(Session s, Server target) throws Exception {
        return openStream(s, target, "catalina.out");
    }

    private InputStream openStream(Session s, Server target, String file) throws Exception {
        HttpResponse<InputStream> r = s.client().send(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + target.getId() + "/files/" + file + "/stream")))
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
    void ganharPerfilAdministradorEncerraOStreamAberto() throws Exception {
        assertStreamDoJoaoTerminaEDaMariaContinua("PUT", "/api/users/" + joao.getId(), "{\"profileIds\":[" + profiles.findBySystemProfileTrue().orElseThrow().getId() + "]}");
    }

    @Test
    void trocarSenhaEncerraOStreamAberto() throws Exception {
        assertStreamDoJoaoTerminaEDaMariaContinua("POST", "/api/users/" + joao.getId() + "/password",
                "{\"password\":\"outrasenha1\"}");
    }

    @Test
    void sairDoGrupoFechaSoStreamDaqueleServidor() throws Exception {
        groups.deleteAll();
        Server s2 = servers.save(new Server("b", fake.baseUrl(), "9", cipher.encrypt("tok")));
        AccessGroup g1 = Grants.grant(groups, "g1", ServerAction.GRANTABLE, List.of(server), List.of(joao));
        Grants.grant(groups, "g2", ServerAction.GRANTABLE, List.of(s2), List.of(joao));
        Session sessao = login("joao");
        CompletableFuture<Void> em1 = drain(openStream(sessao, server));
        InputStream in2 = openStream(sessao, s2);
        CompletableFuture<Void> em2 = drain(in2);
        Thread.sleep(200);
        assertThat(em1).isNotDone();

        g1.getUsers().remove(joao);
        groups.save(g1);
        events.publishEvent(new GroupAccessChangedEvent(Set.of("joao")));

        em1.get(5, TimeUnit.SECONDS);
        Thread.sleep(300);
        assertThat(em2).as("stream do outro servidor segue aberto").isNotDone();
        in2.close();
    }

    @Test
    void grupoPerdeSTREAMFechaStream() throws Exception {
        groups.deleteAll();
        AccessGroup g = Grants.grant(groups, "g", ServerAction.GRANTABLE, List.of(server), List.of(joao));
        CompletableFuture<Void> stream = drain(openStream(login("joao")));
        Thread.sleep(200);
        assertThat(stream).isNotDone();

        g.getActions().remove(ServerAction.STREAM);
        groups.save(g);
        events.publishEvent(new GroupAccessChangedEvent(Set.of("joao")));

        stream.get(5, TimeUnit.SECONDS);
    }

    @Test
    void revogacaoEntreChecagemERegistroEncerraOStream() throws Exception {
        groups.deleteAll();
        AccessGroup g = Grants.grant(groups, "g", ServerAction.GRANTABLE, List.of(server), List.of(joao));
        fake.sseDelayed("/api/files/catalina.out/stream", List.of("event: lines\ndata: [\"a\"]\n\n"), 1500);
        Session sessao = login("joao");
        CompletableFuture<HttpResponse<InputStream>> resposta = sessao.client().sendAsync(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + server.getId() + "/files/catalina.out/stream")))
                .timeout(Duration.ofSeconds(30)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        Thread.sleep(400); // acesso ja checado; o agente ainda nao respondeu, nada registrado

        g.getUsers().remove(joao);
        groups.save(g);
        events.publishEvent(new GroupAccessChangedEvent(Set.of("joao")));

        InputStream in = resposta.get(10, TimeUnit.SECONDS).body();
        drain(in).get(5, TimeUnit.SECONDS); // TimeoutException se o stream ficar aberto
    }

    @Test
    void revogacaoPorContainer() throws Exception {
        groups.deleteAll();
        fake.sse("/api/files/chatbot-api/stream", List.of("event: lines\ndata: [\"a\"]\n\n"));
        fake.sse("/api/files/portal/stream", List.of("event: lines\ndata: [\"p\"]\n\n"));
        Server docker = new Server("d", fake.baseUrl(), "9", cipher.encrypt("tok"));
        docker.setType(br.isgh.logtomcat.server.ServerType.DOCKER);
        docker = servers.save(docker);
        AccessGroup g = Grants.grant(groups, "g", ServerAction.GRANTABLE, List.of(docker), List.of(joao));
        groups.save(Grants.hide(g, docker, "outro"));
        Session sessao = login("joao");
        CompletableFuture<Void> chatbot = drain(openStream(sessao, docker, "chatbot-api"));
        InputStream portalIn = openStream(sessao, docker, "portal");
        CompletableFuture<Void> portal = drain(portalIn);
        Thread.sleep(200);
        assertThat(chatbot).isNotDone();

        admin(login("admin"), "PUT", "/api/groups/" + g.getId(), "{\"name\":\"g\",\"actions\":[\"SEARCH\",\"STREAM\",\"DOWNLOAD\"],"
                + "\"serverIds\":[" + docker.getId() + "],\"hiddenFiles\":{\"" + docker.getId() + "\":[\"chatbot-api\"]},"
                + "\"userIds\":[" + joao.getId() + "],\"profileIds\":[]}");

        chatbot.get(5, TimeUnit.SECONDS); // TimeoutException se o stream do container revogado seguir aberto
        Thread.sleep(300);
        assertThat(portal).as("stream do container ainda liberado segue aberto").isNotDone();
        portalIn.close();
    }

    @Test
    void servidorEmOutroGrupoMantemStream() throws Exception {
        groups.deleteAll();
        AccessGroup g1 = Grants.grant(groups, "g1", ServerAction.GRANTABLE, List.of(server), List.of(joao));
        Grants.grant(groups, "g2", EnumSet.of(ServerAction.STREAM), List.of(server), List.of(joao));
        InputStream in = openStream(login("joao"));
        CompletableFuture<Void> stream = drain(in);
        Thread.sleep(200);

        g1.getUsers().remove(joao);
        groups.save(g1);
        events.publishEvent(new GroupAccessChangedEvent(Set.of("joao")));

        Thread.sleep(500);
        assertThat(stream).as("g2 ainda da STREAM no mesmo servidor").isNotDone();
        in.close();
    }

    @Test
    void excluirServidorFechaConexoesDeTodos() throws Exception {
        CompletableFuture<Void> doJoao = drain(openStream(login("joao")));
        CompletableFuture<Void> daMaria = drain(openStream(login("maria")));
        Thread.sleep(200);
        assertThat(doJoao).isNotDone();

        Session adm = login("admin");
        HttpResponse<String> r = adm.client().send(HttpRequest.newBuilder(URI.create(url("/api/servers/" + server.getId())))
                .header("X-XSRF-TOKEN", adm.xsrf()).DELETE().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(204);

        doJoao.get(5, TimeUnit.SECONDS);
        daMaria.get(5, TimeUnit.SECONDS);
    }

    @Test
    void desativarServidorFechaConexoesDeTodos() throws Exception {
        CompletableFuture<Void> doJoao = drain(openStream(login("joao")));
        CompletableFuture<Void> daMaria = drain(openStream(login("maria")));
        Thread.sleep(200);
        assertThat(doJoao).isNotDone();

        admin(login("admin"), "PUT", "/api/servers/" + server.getId() + "/active", "{\"active\":false}");

        doJoao.get(5, TimeUnit.SECONDS);
        daMaria.get(5, TimeUnit.SECONDS);
    }

    @Test
    void removerDoGrupoViaApiFechaStreamAberto() throws Exception {
        groups.deleteAll();
        AccessGroup g = Grants.grant(groups, "g", ServerAction.GRANTABLE, List.of(server), List.of(joao, maria));
        CompletableFuture<Void> stream = drain(openStream(login("joao")));
        Thread.sleep(200);
        assertThat(stream).isNotDone();

        admin(login("admin"), "PUT", "/api/groups/" + g.getId(), "{\"name\":\"g\",\"actions\":[\"SEARCH\",\"STREAM\",\"DOWNLOAD\"],"
                + "\"serverIds\":[" + server.getId() + "],\"userIds\":[" + maria.getId() + "],\"profileIds\":[]}");

        stream.get(5, TimeUnit.SECONDS);
    }

    @Test
    void perderPerfilFechaStreamQueSoElePermitia() throws Exception {
        groups.deleteAll();
        Profile dev = profiles.save(new Profile("dev", null));
        joao = users.findWithProfilesByUsername("joao").orElseThrow();
        joao.getProfiles().add(dev);
        users.save(joao);
        Grants.profileGroup(groups, "gdev", ServerAction.GRANTABLE, List.of(server), List.of(dev));
        CompletableFuture<Void> stream = drain(openStream(login("joao")));
        Thread.sleep(200);
        assertThat(stream).isNotDone();

        admin(login("admin"), "PUT", "/api/users/" + joao.getId(), "{\"profileIds\":[]}");

        stream.get(5, TimeUnit.SECONDS);
    }

    @Test
    void perderPerfilQueNaoLiberavaMantemStream() throws Exception {
        groups.deleteAll();
        Profile dev = profiles.save(new Profile("dev", null));
        Profile qa = profiles.save(new Profile("qa", null));
        joao = users.findWithProfilesByUsername("joao").orElseThrow();
        joao.getProfiles().addAll(List.of(dev, qa));
        users.save(joao);
        Grants.profileGroup(groups, "gdev", ServerAction.GRANTABLE, List.of(server), List.of(dev));
        InputStream in = openStream(login("joao"));
        java.util.concurrent.atomic.AtomicLong bytes = new java.util.concurrent.atomic.AtomicLong();
        CompletableFuture<Void> stream = CompletableFuture.runAsync(() -> {
            try (in) {
                byte[] buf = new byte[256];
                int n;
                while ((n = in.read(buf)) != -1) {
                    bytes.addAndGet(n);
                }
            } catch (java.io.IOException e) {
                // reset tambem encerra o stream
            }
        });
        Thread.sleep(300); // esvazia o que ja estava em buffer antes da mudanca
        GROUP_EVENTS.clear();

        admin(login("admin"), "PUT", "/api/users/" + joao.getId(), "{\"profileIds\":[" + dev.getId() + "]}");

        assertThat(GROUP_EVENTS).as("revogacao foi reavaliada").anyMatch(u -> u.contains("joao"));
        long depois = bytes.get();
        // o agente falso manda ping a cada 50 ms: com o stream aberto, o contador cresce
        long limite = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (bytes.get() <= depois && System.nanoTime() < limite) {
            Thread.sleep(25);
        }
        assertThat(bytes.get()).as("chegaram dados depois da mudanca").isGreaterThan(depois);
        assertThat(stream).as("stream segue aberto").isNotDone();
        in.close();
    }

    @Test
    void tirarGrupoPelaTelaDoServidorFechaStream() throws Exception {
        groups.deleteAll();
        AccessGroup g = Grants.grant(groups, "g", ServerAction.GRANTABLE, List.of(server), List.of(joao));
        CompletableFuture<Void> stream = drain(openStream(login("joao")));
        Thread.sleep(200);
        assertThat(stream).isNotDone();

        admin(login("admin"), "PUT", "/api/servers/" + server.getId(), "{\"name\":\"a\",\"baseUrl\":\""
                + fake.baseUrl() + "\",\"groupIds\":[]}");

        stream.get(5, TimeUnit.SECONDS);
        assertThat(groups.findById(g.getId())).isPresent();
    }
}
