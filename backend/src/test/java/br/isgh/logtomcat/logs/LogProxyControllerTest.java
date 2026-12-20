package br.isgh.logtomcat.logs;

import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.audit.AuditEvent;
import br.isgh.logtomcat.audit.AuditRepository;
import br.isgh.logtomcat.group.AccessGroup;
import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.server.TokenCipher;
import br.isgh.logtomcat.support.FakeAgent;
import br.isgh.logtomcat.support.Grants;
import br.isgh.logtomcat.support.TruncatedAgent;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.UserRepository;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Usa servidor real (porta aleatoria) e cliente HTTP real: MockMvc nao exercita streaming nem desconexao. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class LogProxyControllerTest {
    private static final String CLOSED = "http://127.0.0.1:1";

    @LocalServerPort int port;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired ServerRepository servers;
    @Autowired AccessGroupRepository groups;
    @Autowired AuditRepository audits;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;

    FakeAgent fake;
    AppUser joao;
    CookieManager cookies;
    HttpClient client;

    @BeforeEach
    void seed() throws Exception {
        audits.deleteAll();
        groups.deleteAll();
        servers.deleteAll();
        users.deleteAll();
        joao = Users.leitor(users, "joao", "senha123", encoder);
        Users.admin(users, profiles, "admin", "senha123", encoder);
        fake = new FakeAgent();
        cookies = new CookieManager();
        client = login(cookies, "joao", "senha123");
    }

    @AfterEach
    void stop() { fake.close(); }

    private String url(String path) { return "http://127.0.0.1:" + port + path; }

    /** Fluxo real: GET emite o cookie XSRF-TOKEN; o POST de login o devolve no cabecalho X-XSRF-TOKEN. */
    private HttpClient login(CookieManager jar, String user, String pass) throws Exception {
        HttpClient c = HttpClient.newBuilder().cookieHandler(jar).version(HttpClient.Version.HTTP_1_1).build();
        c.send(HttpRequest.newBuilder(URI.create(url("/api/auth/me"))).GET().build(),
                HttpResponse.BodyHandlers.discarding());
        String xsrf = cookie(jar, "XSRF-TOKEN");
        assertThat(xsrf).isNotNull();
        HttpResponse<String> r = c.send(HttpRequest.newBuilder(URI.create(url("/api/auth/login")))
                .header("Content-Type", "application/json").header("X-XSRF-TOKEN", xsrf)
                .POST(HttpRequest.BodyPublishers.ofString("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}"))
                .build(), HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(cookie(jar, "JSESSIONID")).isNotNull();
        return c;
    }

    private static String cookie(CookieManager jar, String name) {
        return jar.getCookieStore().getCookies().stream().filter(c -> c.getName().equals(name))
                .map(HttpCookie::getValue).findFirst().orElse(null);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(HttpRequest.newBuilder(URI.create(url(path))).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    /** Servidor fora de qualquer grupo. */
    private Server saveSemGrupo(String name, String baseUrl) {
        return servers.save(new Server(name, baseUrl, "9", cipher.encrypt("tok-" + name)));
    }

    /** Servidor com todas as acoes concedidas ao joao. */
    private Server save(String name, String baseUrl) {
        Server s = saveSemGrupo(name, baseUrl);
        Grants.grant(groups, "todos-" + name, ServerAction.GRANTABLE, List.of(s), List.of(joao));
        return s;
    }

    private static final String BASE = "/files/catalina.out/";

    @Test
    void semAcessoAoServidorResponde404ESemAuditoria() throws Exception {
        Server s = saveSemGrupo("a", fake.baseUrl());
        String root = "/api/servers/" + s.getId();
        for (String path : List.of("/files", BASE + "tail", BASE + "search?text=a", BASE + "download")) {
            HttpResponse<String> r = get(root + path);
            assertThat(r.statusCode()).as(path).isEqualTo(404);
            assertThat(r.body()).as(path).isEqualTo("{\"error\":\"NOT_FOUND\"}");
        }
        assertSseError(get(root + BASE + "stream"), "NOT_FOUND");
        assertThat(audits.count()).isZero();
        assertThat(fake.requestCount()).isZero();
    }

    @Test
    void comAcessoSemAcaoResponde403ESemAuditoria() throws Exception {
        Server s = saveSemGrupo("a", fake.baseUrl());
        Grants.grant(groups, "so-ver", Set.of(), List.of(s), List.of(joao));
        String root = "/api/servers/" + s.getId();
        for (String path : List.of(BASE + "search?text=a", BASE + "download")) {
            HttpResponse<String> r = get(root + path);
            assertThat(r.statusCode()).as(path).isEqualTo(403);
            assertThat(r.body()).as(path).isEqualTo("{\"error\":\"FORBIDDEN_ACTION\"}");
        }
        assertSseError(get(root + BASE + "stream"), "FORBIDDEN_ACTION");
        assertThat(audits.count()).isZero();
        assertThat(fake.requestCount()).isZero();
    }

    @Test
    void concessaoDeUmaSoAcaoLiberaApenasOEndpointDela() throws Exception {
        fake.respond("/api/files/catalina.out/search", 200, "{\"entries\":[],\"truncated\":false}");
        fake.respond("/api/files/catalina.out/download", 200, "dados", "application/octet-stream", 0);
        fake.sse("/api/files/catalina.out/stream", List.of("event: lines\ndata: []\n\n"));
        Map<ServerAction, String> endpoint = Map.of(ServerAction.STREAM, "stream",
                ServerAction.SEARCH, "search?text=a", ServerAction.DOWNLOAD, "download");
        for (ServerAction granted : ServerAction.GRANTABLE) {
            groups.deleteAll();
            servers.deleteAll();
            Server s = saveSemGrupo("s-" + granted, fake.baseUrl());
            Grants.grant(groups, "so-" + granted, Set.of(granted), List.of(s), List.of(joao));
            String root = "/api/servers/" + s.getId() + BASE;
            for (ServerAction action : ServerAction.GRANTABLE) {
                String path = root + endpoint.get(action);
                if (action == granted && action == ServerAction.STREAM) {
                    HttpResponse<InputStream> r = client.send(HttpRequest.newBuilder(URI.create(url(path))).GET().build(),
                            HttpResponse.BodyHandlers.ofInputStream());
                    assertThat(r.statusCode()).as(granted + " em " + action).isEqualTo(200);
                    r.body().close(); // o stream do agente falso nunca termina
                } else if (action == granted) {
                    assertThat(get(path).statusCode()).as(granted + " em " + action).isEqualTo(200);
                } else if (action == ServerAction.STREAM) {
                    assertSseError(get(path), "FORBIDDEN_ACTION");
                } else {
                    HttpResponse<String> r = get(path);
                    assertThat(r.statusCode()).as(granted + " em " + action).isEqualTo(403);
                    assertThat(r.body()).isEqualTo("{\"error\":\"FORBIDDEN_ACTION\"}");
                }
            }
        }
    }

    @Test
    void comVIEWListaETailPassam() throws Exception {
        fake.respond("/api/files", 200, "[]");
        fake.respond("/api/files/catalina.out/tail", 200, "{\"lines\":[]}");
        Server s = saveSemGrupo("a", fake.baseUrl());
        Grants.grant(groups, "so-ver", Set.of(), List.of(s), List.of(joao));
        String root = "/api/servers/" + s.getId();
        assertThat(get(root + "/files").statusCode()).isEqualTo(200);
        assertThat(get(root + BASE + "tail").statusCode()).isEqualTo(200);
    }

    @Test
    void adminAcessaSemGrupo() throws Exception {
        fake.respond("/api/files/catalina.out/search", 200, "{\"entries\":[],\"truncated\":false}");
        Server s = saveSemGrupo("a", fake.baseUrl());
        HttpClient admin = login(new CookieManager(), "admin", "senha123");
        HttpResponse<String> r = admin.send(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + s.getId() + BASE + "search?text=a"))).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(200);
    }

    @Test
    void servidorDesativadoResponde404AoLeitorE409AoAdminSemConsultarAgente() throws Exception {
        Server s = save("a", fake.baseUrl());
        s.setActive(false);
        servers.save(s);
        String root = "/api/servers/" + s.getId();
        for (String path : List.of("/files", BASE + "tail", BASE + "search?text=a", BASE + "download")) {
            HttpResponse<String> r = get(root + path);
            assertThat(r.statusCode()).as(path).isEqualTo(404);
        }
        assertSseError(get(root + BASE + "stream"), "NOT_FOUND");
        HttpClient admin = login(new CookieManager(), "admin", "senha123");
        HttpResponse<String> r = admin.send(HttpRequest.newBuilder(URI.create(url(root + BASE + "tail"))).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(409);
        assertThat(r.body()).isEqualTo("{\"error\":\"SERVER_DISABLED\"}");
        assertThat(audits.count()).isZero();
        assertThat(fake.requestCount()).isZero();
    }

    @Test
    void tailRepassaQueryEResposta() throws Exception {
        String body = "{\"lines\":[\"a\",\"b\"]}";
        fake.respond("/api/files/catalina.out/tail", 200, body);
        Server s = save("a", fake.baseUrl());
        HttpResponse<String> r = get("/api/servers/" + s.getId() + "/files/catalina.out/tail?lines=50");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).isEqualTo(body);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        assertThat(fake.lastRawPath()).isEqualTo("/api/files/catalina.out/tail");
        assertThat(fake.lastQuery()).isEqualTo("lines=50");
        assertThat(fake.lastAuthorization()).isEqualTo("Bearer tok-a");
    }

    @Test
    void listaArquivosERepassaBusca() throws Exception {
        fake.respond("/api/files", 200, "[{\"name\":\"catalina.out\",\"size\":1,\"lastModified\":2}]");
        fake.respond("/api/files/catalina.out/search", 200, "{\"entries\":[],\"truncated\":false}");
        Server s = save("a", fake.baseUrl());
        HttpResponse<String> list = get("/api/servers/" + s.getId() + "/files");
        assertThat(list.statusCode()).isEqualTo(200);
        assertThat(list.body()).contains("catalina.out");
        assertThat(fake.lastRawPath()).isEqualTo("/api/files");
        HttpResponse<String> search = get("/api/servers/" + s.getId() + "/files/catalina.out/search?text=a%20b&regex=false");
        assertThat(search.statusCode()).isEqualTo(200);
        assertThat(search.body()).isEqualTo("{\"entries\":[],\"truncated\":false}");
        assertThat(fake.lastQuery()).isEqualTo("text=a%20b&regex=false");
    }

    @Test
    void erro4xxDoAgenteEhRepassado() throws Exception {
        String bad = "{\"error\":\"BAD_REQUEST\",\"message\":\"regex invalida\"}";
        fake.respond("/api/files/catalina.out/search", 400, bad);
        fake.respond("/api/files/catalina.out/stream", 429, "{\"error\":\"TOO_MANY_STREAMS\"}");
        Server s = save("a", fake.baseUrl());
        HttpResponse<String> nf = get("/api/servers/" + s.getId() + "/files/nao.log/tail");
        assertThat(nf.statusCode()).isEqualTo(404);
        assertThat(nf.body()).isEqualTo("{\"error\":\"NOT_FOUND\"}");
        HttpResponse<String> br = get("/api/servers/" + s.getId() + "/files/catalina.out/search?regex=true&text=(");
        assertThat(br.statusCode()).isEqualTo(400);
        assertThat(br.body()).isEqualTo(bad);
        assertThat(br.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        // stream: o EventSource nao ve o status HTTP, entao o erro vem como evento SSE "error" numa resposta 200
        HttpResponse<String> tm = get("/api/servers/" + s.getId() + "/files/catalina.out/stream");
        assertThat(tm.statusCode()).isEqualTo(200);
        assertThat(tm.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        assertThat(tm.body()).isEqualTo("event: error\ndata: {\"error\":\"TOO_MANY_STREAMS\"}\n\n");
    }

    @Test
    void streamQueNaoPodeComecarRespondeEventoDeErro() throws Exception {
        fake.respond("/api/files/catalina.out/stream", 401, "");
        fake.respond("/api/files/ruim.log/stream", 500, "{}");
        Server s = save("a", fake.baseUrl());
        Server off = save("off", CLOSED);
        String base = "/api/servers/";
        assertSseError(get(base + off.getId() + "/files/catalina.out/stream"), "AGENT_UNAVAILABLE");
        assertSseError(get(base + s.getId() + "/files/catalina.out/stream"), "AGENT_UNAUTHORIZED");
        assertSseError(get(base + s.getId() + "/files/ruim.log/stream"), "AGENT_ERROR");
        assertSseError(get(base + s.getId() + "/files/nao.log/stream"), "NOT_FOUND");
        assertSseError(get(base + "999999/files/catalina.out/stream"), "NOT_FOUND");
        // download continua com status HTTP e JSON
        HttpResponse<String> dl = get(base + off.getId() + "/files/catalina.out/download");
        assertThat(dl.statusCode()).isEqualTo(502);
        assertThat(dl.body()).isEqualTo("{\"error\":\"AGENT_UNAVAILABLE\"}");
    }

    /** Servidor docker com um grupo do joao que oculta os containers dados. */
    private Server oculto(Set<ServerAction> actions, String... hidden) {
        Server s = saveSemGrupo("d", fake.baseUrl());
        AccessGroup g = Grants.grant(groups, "restrito", actions, List.of(s), List.of(joao));
        groups.save(Grants.hide(g, s, hidden));
        return s;
    }

    @Test
    void listaFiltradaPreservaOsCamposDosItens() throws Exception {
        fake.respond("/api/files", 200, "[{\"name\":\"chatbot-api\",\"size\":1,\"extra\":{\"k\":[1,2]}},"
                + "{\"name\":\"portal\",\"size\":2}]");
        Server s = oculto(ServerAction.GRANTABLE, "portal");
        HttpResponse<String> r = get("/api/servers/" + s.getId() + "/files");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        tools.jackson.databind.JsonNode json = new tools.jackson.databind.ObjectMapper().readTree(r.body());
        assertThat(json.size()).isEqualTo(1);
        assertThat(json.get(0).get("name").asString()).isEqualTo("chatbot-api");
        assertThat(json.get(0).get("size").asInt()).isEqualTo(1);
        assertThat(json.get(0).get("extra").get("k").size()).isEqualTo(2);
    }

    @Test
    void adminRecebeListaSemFiltro() throws Exception {
        fake.respond("/api/files", 200, "[{\"name\":\"chatbot-api\"},{\"name\":\"portal\"}]");
        Server s = saveSemGrupo("d", fake.baseUrl());
        HttpClient admin = login(new CookieManager(), "admin", "senha123");
        HttpResponse<String> r = admin.send(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + s.getId() + "/files"))).GET().build(), HttpResponse.BodyHandlers.ofString());
        assertThat(new tools.jackson.databind.ObjectMapper().readTree(r.body()).size()).isEqualTo(2);
    }

    @Test
    void listaQueNaoEhArrayVira502() throws Exception {
        Server s = oculto(ServerAction.GRANTABLE, "portal");
        for (String body : List.of("{\"name\":\"portal\"}", "nao eh json")) {
            fake.respond("/api/files", 200, body);
            HttpResponse<String> r = get("/api/servers/" + s.getId() + "/files");
            assertThat(r.statusCode()).as(body).isEqualTo(502);
            assertThat(r.body()).isEqualTo("{\"error\":\"AGENT_ERROR\"}");
        }
    }

    @Test
    void tailDeContainerNaoLiberadoResponde404SemChamarAgenteNemAuditar() throws Exception {
        fake.respond("/api/files/portal/tail", 200, "{\"lines\":[]}");
        Server s = oculto(ServerAction.GRANTABLE, "portal");
        String root = "/api/servers/" + s.getId() + "/files/portal/";
        for (String path : List.of("tail", "search?text=a", "download")) {
            HttpResponse<String> r = get(root + path);
            assertThat(r.statusCode()).as(path).isEqualTo(404);
            assertThat(r.body()).as(path).isEqualTo("{\"error\":\"NOT_FOUND\"}");
        }
        assertThat(fake.requestCount()).isZero();
        assertThat(audits.count()).isZero();
    }

    @Test
    void acaoNaoLiberadaNoContainerResponde403() throws Exception {
        fake.respond("/api/files/chatbot-api/tail", 200, "{\"lines\":[]}");
        Server s = oculto(Set.of(ServerAction.SEARCH), "portal");
        String root = "/api/servers/" + s.getId() + "/files/chatbot-api/";
        assertThat(get(root + "tail").statusCode()).isEqualTo(200);
        HttpResponse<String> r = get(root + "download");
        assertThat(r.statusCode()).isEqualTo(403);
        assertThat(r.body()).isEqualTo("{\"error\":\"FORBIDDEN_ACTION\"}");
        assertSseError(get(root + "stream"), "FORBIDDEN_ACTION");
    }

    @Test
    void streamDeContainerNaoLiberadoDaEventoNotFound() throws Exception {
        Server s = oculto(ServerAction.GRANTABLE, "portal");
        assertSseError(get("/api/servers/" + s.getId() + "/files/portal/stream"), "NOT_FOUND");
        assertThat(fake.requestCount()).isZero();
        assertThat(audits.count()).isZero();
    }

    @Test
    void doisGruposQueOcultamArquivosDiferentesNaoSeMisturam() throws Exception {
        fake.respond("/api/files/a/download", 200, "dados", "application/octet-stream", 0);
        fake.respond("/api/files/b/download", 200, "dados", "application/octet-stream", 0);
        Server s = saveSemGrupo("d", fake.baseUrl());
        groups.save(Grants.hide(Grants.grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s), List.of(joao)), s, "b"));
        groups.save(Grants.hide(Grants.grant(groups, "g2", Set.of(ServerAction.DOWNLOAD), List.of(s), List.of(joao)), s, "a"));
        String root = "/api/servers/" + s.getId() + "/files/";
        HttpResponse<String> negado = get(root + "a/download");
        assertThat(negado.statusCode()).isEqualTo(403);
        assertThat(negado.body()).isEqualTo("{\"error\":\"FORBIDDEN_ACTION\"}");
        assertThat(get(root + "b/download").statusCode()).isEqualTo(200);
        assertThat(get(root + "b/search?text=x").statusCode()).isEqualTo(403);
    }

    private static void assertSseError(HttpResponse<String> r, String code) {
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        assertThat(r.body()).isEqualTo("event: error\ndata: {\"error\":\"" + code + "\"}\n\n");
    }

    @Test
    void agente401Ou5xxVira502() throws Exception {
        fake.respond("/api/files/catalina.out/tail", 401, "");
        fake.respond("/api/files", 503, "{\"error\":\"OUTRO\"}");
        Server s = save("a", fake.baseUrl());
        HttpResponse<String> unauth = get("/api/servers/" + s.getId() + "/files/catalina.out/tail");
        assertThat(unauth.statusCode()).isEqualTo(502);
        assertThat(unauth.body()).isEqualTo("{\"error\":\"AGENT_UNAUTHORIZED\"}");
        HttpResponse<String> err = get("/api/servers/" + s.getId() + "/files");
        assertThat(err.statusCode()).isEqualTo(502);
        assertThat(err.body()).isEqualTo("{\"error\":\"AGENT_ERROR\"}");
    }

    @Test
    void erro503ConhecidoDoAgenteDockerEhRepassado() throws Exception {
        Server s = save("a", fake.baseUrl());
        String root = "/api/servers/" + s.getId() + "/files";
        for (String code : List.of("LOG_DRIVER_UNSUPPORTED", "NOT_A_MANAGER", "NOT_CONFIGURED")) {
            String body = "{\"error\":\"" + code + "\"}";
            for (String op : List.of("tail", "search", "stream", "download")) {
                fake.respond("/api/files/c1/" + op, 503, body);
            }
            fake.respond("/api/files", 503, body);
            for (String path : List.of("", "/c1/tail", "/c1/search?text=a", "/c1/download")) {
                HttpResponse<String> r = get(root + path);
                assertThat(r.statusCode()).as(code + " em " + path).isEqualTo(503);
                assertThat(r.body()).as(code + " em " + path).isEqualTo(body);
                assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
            }
            assertSseError(get(root + "/c1/stream"), code);
        }
    }

    @Test
    void erro503DesconhecidoContinua502() throws Exception {
        Server s = save("a", fake.baseUrl());
        String root = "/api/servers/" + s.getId() + "/files/c1/";
        for (String body : List.of("{\"error\":\"OUTRO\"}", "nao eh json", "", "[\"NOT_A_MANAGER\"]")) {
            for (String op : List.of("tail", "stream", "download")) {
                fake.respond("/api/files/c1/" + op, 503, body);
            }
            for (String op : List.of("tail", "download")) {
                HttpResponse<String> r = get(root + op);
                assertThat(r.statusCode()).as(body + " em " + op).isEqualTo(502);
                assertThat(r.body()).as(body + " em " + op).isEqualTo("{\"error\":\"AGENT_ERROR\"}");
            }
            assertSseError(get(root + "stream"), "AGENT_ERROR");
        }
        // o codigo conhecido so vale com 503
        fake.respond("/api/files/c1/tail", 500, "{\"error\":\"NOT_A_MANAGER\"}");
        assertThat(get(root + "tail").statusCode()).isEqualTo(502);
    }

    @Test
    void agenteForaDoAr502() throws Exception {
        Server s = save("off", CLOSED);
        HttpResponse<String> r = get("/api/servers/" + s.getId() + "/files/catalina.out/tail");
        assertThat(r.statusCode()).isEqualTo(502);
        assertThat(r.body()).isEqualTo("{\"error\":\"AGENT_UNAVAILABLE\"}");
    }

    @Test
    void agenteLento502EmAte4s() throws Exception {
        fake.respond("/api/files/catalina.out/tail", 200, "{\"lines\":[]}", "application/json", 10_000);
        Server s = save("lento", fake.baseUrl());
        long t0 = System.nanoTime();
        HttpResponse<String> r = get("/api/servers/" + s.getId() + "/files/catalina.out/tail");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertThat(r.statusCode()).isEqualTo(502);
        assertThat(r.body()).isEqualTo("{\"error\":\"AGENT_UNAVAILABLE\"}");
        assertThat(ms).isLessThan(4000);
    }

    @Test
    void servidorInexistente404() throws Exception {
        HttpResponse<String> r = get("/api/servers/999999/files/catalina.out/tail");
        assertThat(r.statusCode()).isEqualTo(404);
        assertThat(r.body()).isEqualTo("{\"error\":\"NOT_FOUND\"}");
        assertThat(fake.requestCount()).isZero();
    }

    /**
     * "../x" enviado como ..%2Fx: o Tomcat/firewall do Spring rejeita barra codificada (400) antes do controller,
     * entao o agente nunca recebe o caminho cru. Um nome com espaco prova que o nome vai codificado ao agente.
     */
    @Test
    void nomeDeArquivoEhCodificadoNaUrl() throws Exception {
        fake.respond("/api/files/a b.log/tail", 200, "{\"lines\":[]}");
        Server s = save("a", fake.baseUrl());
        HttpResponse<String> traversal = get("/api/servers/" + s.getId() + "/files/..%2Fx/tail");
        assertThat(traversal.statusCode()).isEqualTo(400);
        assertThat(fake.requestCount()).isZero();

        HttpResponse<String> r = get("/api/servers/" + s.getId() + "/files/a%20b.log/tail");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(fake.lastRawPath()).isEqualTo("/api/files/a%20b.log/tail");
        assertThat(fake.requestCount()).isEqualTo(1);
    }

    @Test
    void streamRepassaEventos() throws Exception {
        String ev = "event: lines\ndata: [\"a\"]\n\n";
        fake.sse("/api/files/catalina.out/stream", List.of(ev));
        Server s = save("a", fake.baseUrl());
        HttpResponse<InputStream> r = client.send(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/stream"))).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("text/event-stream");
        assertThat(r.headers().firstValue("Cache-Control").orElse("")).isEqualTo("no-cache");
        assertThat(r.headers().firstValue("X-Accel-Buffering").orElse("")).isEqualTo("no");
        try (InputStream in = r.body()) {
            byte[] got = in.readNBytes(ev.getBytes(StandardCharsets.UTF_8).length);
            assertThat(new String(got, StandardCharsets.UTF_8)).isEqualTo(ev);
        }
    }

    @Test
    void streamFechaAgenteQuandoClienteDesconecta() throws Exception {
        fake.sse("/api/files/catalina.out/stream", List.of("event: lines\ndata: [\"a\"]\n\n"));
        Server s = save("a", fake.baseUrl());
        String cookieHeader = cookies.getCookieStore().getCookies().stream()
                .map(c -> c.getName() + "=" + c.getValue()).collect(Collectors.joining("; "));
        try (Socket sock = new Socket("127.0.0.1", port)) {
            sock.setSoTimeout(10_000);
            OutputStream out = sock.getOutputStream();
            out.write(("GET /api/servers/" + s.getId() + "/files/catalina.out/stream HTTP/1.1\r\n"
                    + "Host: 127.0.0.1:" + port + "\r\nCookie: " + cookieHeader + "\r\nAccept: text/event-stream\r\n\r\n")
                    .getBytes(StandardCharsets.US_ASCII));
            out.flush();
            InputStream in = sock.getInputStream();
            ByteArrayOutputStream seen = new ByteArrayOutputStream();
            while (!seen.toString(StandardCharsets.UTF_8).contains("data: [\"a\"]")) {
                int b = in.read();
                assertThat(b).isNotEqualTo(-1);
                seen.write(b);
            }
            assertThat(seen.toString(StandardCharsets.UTF_8)).startsWith("HTTP/1.1 200");
        }
        long t0 = System.nanoTime();
        assertThat(fake.awaitDisconnect(5000)).isTrue();
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5000);
    }

    @Test
    void downloadRepassaHeaders() throws Exception {
        fake.respondWithHeaders("/api/files/catalina.out/download", 200, "conteudo do log",
                "application/octet-stream", Map.of("Content-Disposition", "attachment; filename=\"catalina.out\""));
        Server s = save("a", fake.baseUrl());
        HttpResponse<String> r = get("/api/servers/" + s.getId() + "/files/catalina.out/download");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).isEqualTo("conteudo do log");
        assertThat(r.headers().firstValue("Content-Type").orElse("")).isEqualTo("application/octet-stream");
        assertThat(r.headers().firstValue("Content-Disposition").orElse(""))
                .isEqualTo("attachment; filename=\"catalina.out\"");
        assertThat(r.headers().firstValue("Content-Length").orElse("")).isEqualTo("15");
    }

    @Test
    void auditoriaRegistra() throws Exception {
        fake.respond("/api/files/catalina.out/tail", 200, "{\"lines\":[]}");
        Server s = save("srv1", fake.baseUrl());
        get("/api/servers/" + s.getId() + "/files/catalina.out/tail?lines=10");
        get("/api/servers/" + s.getId() + "/files");
        List<AuditEvent> all = audits.findAll();
        assertThat(all).hasSize(2);
        AuditEvent tail = all.stream().filter(e -> e.getAction().equals("TAIL")).findFirst().orElseThrow();
        assertThat(tail.getUsername()).isEqualTo("joao");
        assertThat(tail.getFile()).isEqualTo("catalina.out");
        assertThat(tail.getServerId()).isEqualTo(s.getId());
        assertThat(tail.getServerName()).isEqualTo("srv1");
        assertThat(tail.getAt()).isNotNull();
        AuditEvent list = all.stream().filter(e -> e.getAction().equals("LIST")).findFirst().orElseThrow();
        assertThat(list.getFile()).isNull();
    }

    @Test
    void auditoriaRegistraMesmoComAgenteForaDoAr() throws Exception {
        Server s = save("off", CLOSED);
        get("/api/servers/" + s.getId() + "/files/catalina.out/download");
        assertThat(audits.findAll()).singleElement().extracting(AuditEvent::getAction).isEqualTo("DOWNLOAD");
    }

    @Test
    void semSessao401() throws Exception {
        Server s = save("a", fake.baseUrl());
        HttpResponse<String> r = HttpClient.newHttpClient().send(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + s.getId() + "/files"))).timeout(Duration.ofSeconds(5)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        assertThat(r.statusCode()).isEqualTo(401);
        assertThat(fake.requestCount()).isZero();
    }

    @Test
    void corpoTravadoNoTail502EmAte4s() throws Exception {
        fake.stallBody("/api/files/catalina.out/tail", 10_000);
        Server s = save("travado", fake.baseUrl());
        long t0 = System.nanoTime();
        HttpResponse<String> r = get("/api/servers/" + s.getId() + "/files/catalina.out/tail");
        long ms = (System.nanoTime() - t0) / 1_000_000;
        assertThat(r.statusCode()).isEqualTo(502);
        assertThat(r.body()).isEqualTo("{\"error\":\"AGENT_UNAVAILABLE\"}");
        assertThat(ms).isLessThan(4000);
    }

    /** Mais streams que o core antigo (8 threads) nao podem travar as demais rotas. */
    @Test
    void dezStreamsAbertosNaoTravamTail() throws Exception {
        fake.sse("/api/files/catalina.out/stream", List.of("event: lines\ndata: [\"a\"]\n\n"));
        fake.respond("/api/files/catalina.out/tail", 200, "{\"lines\":[]}");
        Server s = save("a", fake.baseUrl());
        List<InputStream> open = new ArrayList<>();
        try {
            for (int i = 0; i < 10; i++) {
                HttpResponse<InputStream> r = client.send(HttpRequest.newBuilder(
                        URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/stream"))).GET().build(),
                        HttpResponse.BodyHandlers.ofInputStream());
                open.add(r.body());
                assertThat(r.statusCode()).isEqualTo(200);
                assertThat(r.body().read()).isNotEqualTo(-1); // o stream ja esta sendo copiado por uma thread
            }
            long t0 = System.nanoTime();
            HttpResponse<String> tail = client.send(HttpRequest.newBuilder(
                    URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/tail")))
                    .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(tail.statusCode()).isEqualTo(200);
            assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(4000);
        } finally {
            for (InputStream in : open) {
                in.close();
            }
        }
    }

    @Test
    void headNoStream405SemChamarAgente() throws Exception {
        fake.sse("/api/files/catalina.out/stream", List.of("event: lines\ndata: [\"a\"]\n\n"));
        Server s = save("a", fake.baseUrl());
        // admin: um LEITOR ja recebe 403 do SecurityConfig, que so libera GET em /api/servers/** para logados
        HttpClient admin = login(new CookieManager(), "admin", "senha123");
        for (String op : List.of("stream", "download")) {
            HttpResponse<Void> r = admin.send(HttpRequest.newBuilder(
                    URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/" + op)))
                    .method("HEAD", HttpRequest.BodyPublishers.noBody()).timeout(Duration.ofSeconds(5)).build(),
                    HttpResponse.BodyHandlers.discarding());
            assertThat(r.statusCode()).isEqualTo(405);
        }
        assertThat(fake.requestCount()).isZero();
        assertThat(audits.count()).isZero();
    }

    @Test
    void downloadInterrompidoNoAgenteNaoChegaCompleto() throws Exception {
        try (TruncatedAgent agent = new TruncatedAgent(100, "0123456789")) {
            Server s = save("a", agent.baseUrl());
            assertDownloadAbortado(s);
        }
    }

    private void assertDownloadAbortado(Server s) throws Exception {
        HttpResponse<InputStream> r = client.send(HttpRequest.newBuilder(
                URI.create(url("/api/servers/" + s.getId() + "/files/catalina.out/download")))
                .timeout(Duration.ofSeconds(10)).GET().build(), HttpResponse.BodyHandlers.ofInputStream());
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Length").orElse("")).isEqualTo("100");
        long t0 = System.nanoTime();
        ByteArrayOutputStream got = new ByteArrayOutputStream();
        boolean aborted = false;
        try (InputStream in = r.body()) {
            in.transferTo(got);
        } catch (java.io.IOException e) {
            aborted = true;
        }
        assertThat(aborted || got.size() < 100).as("resposta abortada ou curta").isTrue();
        assertThat(got.size()).isLessThan(100);
        assertThat((System.nanoTime() - t0) / 1_000_000).as("aborta sem esperar o keep-alive").isLessThan(5000);
    }
}
