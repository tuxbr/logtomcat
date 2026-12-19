package br.isgh.logtomcat.server;

import static br.isgh.logtomcat.support.Http.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.audit.AdminAuditEvent;
import br.isgh.logtomcat.audit.AdminAuditRepository;
import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.ServerGrantRepository;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.support.FakeAgent;
import br.isgh.logtomcat.support.Grants;
import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.UserRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class ServerControllerTest {
    private static final String INFO = "{\"agentVersion\":\"1.0.0\",\"logsDir\":\"/l\",\"serverInfo\":\"Apache Tomcat/9.0.1\"}";
    private static final String CLOSED = "http://127.0.0.1:1";

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired AccessGroupRepository groups;
    @Autowired ServerRepository servers;
    @Autowired AdminAuditRepository audits;
    @Autowired ServerGrantRepository serverGrants;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;

    FakeAgent fake;
    MockHttpSession admin;
    MockHttpSession leitor;
    AppUser leitorUser;

    @BeforeEach
    void seed() throws Exception {
        audits.deleteAll();
        groups.deleteAll();
        servers.deleteAll();
        users.deleteAll();
        profiles.findAll().stream().filter(p -> !p.isSystemProfile()).forEach(profiles::delete);
        Users.admin(users, profiles, "admin", "senha123", encoder);
        leitorUser = Users.leitor(users, "leitor", "senha123", encoder);
        admin = Http.login(mvc, "admin", "senha123");
        leitor = Http.login(mvc, "leitor", "senha123");
        fake = new FakeAgent();
    }

    @AfterEach
    void stop() { fake.close(); }

    private Server save(String name, String url) {
        return servers.save(new Server(name, url, "9", cipher.encrypt("tok-" + name)));
    }

    @Test
    void listaNaoExpoeToken() throws Exception {
        fake.respond("/api/info", 200, INFO);
        Server a = save("a", fake.baseUrl());
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(a), List.of(leitorUser));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("a"))
                .andExpect(jsonPath("$[0].baseUrl").value(fake.baseUrl()))
                .andExpect(jsonPath("$[0].tomcatVersion").value("9"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsStringIgnoringCase("token"))));
    }

    @Test
    void leitorSoListaServidoresDosSeusGrupos() throws Exception {
        Server s1 = save("s1", CLOSED);
        save("s2", CLOSED);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitorUser));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("s1"))
                .andExpect(jsonPath("$[0].actions.length()").value(2))
                .andExpect(jsonPath("$[0].actions[0]").value("VIEW"))
                .andExpect(jsonPath("$[0].actions[1]").value("SEARCH"));
    }

    @Test
    void leitorSemGrupoRecebeListaVazia() throws Exception {
        save("s1", CLOSED);
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
    }

    @Test
    void adminListaTodosComTodasAsAcoes() throws Exception {
        save("s1", CLOSED);
        save("s2", CLOSED);
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].actions.length()").value(4))
                .andExpect(jsonPath("$[0].actions[0]").value("VIEW"))
                .andExpect(jsonPath("$[0].actions[1]").value("SEARCH"))
                .andExpect(jsonPath("$[0].actions[2]").value("STREAM"))
                .andExpect(jsonPath("$[0].actions[3]").value("DOWNLOAD"));
    }

    @Test
    void statusOnlineEOffline() throws Exception {
        fake.respond("/api/info", 200, INFO);
        save("on", fake.baseUrl());
        save("off", CLOSED);
        String body = mvc.perform(get("/api/servers").session(admin)).andReturn().getResponse().getContentAsString();
        tools.jackson.databind.JsonNode arr = new tools.jackson.databind.ObjectMapper().readTree(body);
        for (var n : arr) {
            assertThat(n.get("status").asText()).isEqualTo(n.get("name").asText().equals("on") ? "ONLINE" : "OFFLINE");
        }
        assertThat(fake.lastAuthorization()).isEqualTo("Bearer tok-on");
    }

    @Test
    void tresAgentesLentosRespondemEmParalelo() throws Exception {
        try (FakeAgent a1 = new FakeAgent(); FakeAgent a2 = new FakeAgent(); FakeAgent a3 = new FakeAgent()) {
            int n = 1;
            for (FakeAgent a : new FakeAgent[] {a1, a2, a3}) {
                a.respond("/api/info", 200, INFO, "application/json", 2500);
                save("l" + n++, a.baseUrl());
            }
            long t0 = System.nanoTime();
            mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk())
                    .andExpect(jsonPath("$[0].status").value("ONLINE"))
                    .andExpect(jsonPath("$[2].status").value("ONLINE"));
            assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(6000);
        }
    }

    @Test
    void corpoTravadoViraOfflineEm5s() throws Exception {
        fake.stallBody("/api/info", 10_000);
        Server s = save("stall", fake.baseUrl());
        long t0 = System.nanoTime();
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].status").value("OFFLINE"));
        assertThat((System.nanoTime() - t0) / 1_000_000).isLessThan(5000);
        mvc.perform(csrf(post("/api/servers/" + s.getId() + "/test")).session(admin))
                .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.error").value("Agente inacessível"));
    }

    @Test
    void tokenCorrompidoNaoQuebraALista() throws Exception {
        fake.respond("/api/info", 200, INFO);
        save("bom", fake.baseUrl());
        Server ruim = servers.save(new Server("ruim", fake.baseUrl(), "9", "lixo-nao-cifrado"));
        servers.save(new Server("urlruim", "http://exemplo invalido", "9", cipher.encrypt("t")));
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name=='bom')].status").value("ONLINE"))
                .andExpect(jsonPath("$[?(@.name=='ruim')].status").value("OFFLINE"))
                .andExpect(jsonPath("$[?(@.name=='urlruim')].status").value("OFFLINE"));
        mvc.perform(csrf(post("/api/servers/" + ruim.getId() + "/test")).session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(false))
                .andExpect(jsonPath("$.error").value("Token não pôde ser decifrado (chave alterada?)"));
    }

    @Test
    void nomeEComEspacosEhAparado() throws Exception {
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"  trim  \",\"baseUrl\":\"http://127.0.0.1:1\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("trim"));
    }

    @Test
    void criaServidorNormalizaUrlECifraToken() throws Exception {
        fake.respond("/api/info", 200, INFO);
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"s1\",\"baseUrl\":\"" + fake.baseUrl() + "/\",\"tomcatVersion\":\"9\",\"token\":\"abc\",\"groupIds\":[],\"grants\":[]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.baseUrl").value(fake.baseUrl()))
                .andExpect(jsonPath("$.status").value("ONLINE"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsStringIgnoringCase("token"))));
        Server s = servers.findAll().get(0);
        assertThat(s.getTokenEnc()).isNotEqualTo("abc");
        assertThat(cipher.decrypt(s.getTokenEnc())).isEqualTo("abc");
    }

    @Test
    void validacoesDeCriacao() throws Exception {
        for (String json : new String[] {
                "{\"name\":\"\",\"baseUrl\":\"http://h:1\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"http://h:1\",\"token\":\" \",\"groupIds\":[],\"grants\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"ftp://h:1\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"/relativa\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"nao e url\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}"}) {
            mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest());
        }
        for (String url : new String[] {"http://h:1/x?a=1", "http://h:1/#f", "http://u:p@h:1"}) {
            mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"n\",\"baseUrl\":\"" + url + "\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_URL"));
        }
        assertThat(servers.count()).isZero();
    }

    @Test
    void nomeDuplicado409() throws Exception {
        save("dup", CLOSED);
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"dup\",\"baseUrl\":\"http://h:1\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("NAME_TAKEN"));
    }

    @Test
    void putComTokenVazioMantemToken() throws Exception {
        Server s = save("a", CLOSED);
        String before = s.getTokenEnc();
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a2\",\"baseUrl\":\"http://h:2/\",\"tomcatVersion\":\"10\",\"token\":\"\",\"groupIds\":[],\"grants\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("a2"))
                .andExpect(jsonPath("$.baseUrl").value("http://h:2"));
        Server after = servers.findById(s.getId()).get();
        assertThat(after.getTokenEnc()).isEqualTo(before);
        assertThat(after.getName()).isEqualTo("a2");

        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a2\",\"baseUrl\":\"http://h:2\",\"token\":\"novo\",\"groupIds\":[],\"grants\":[]}")).andExpect(status().isOk());
        assertThat(cipher.decrypt(servers.findById(s.getId()).get().getTokenEnc())).isEqualTo("novo");
    }

    @Test
    void putNomeDuplicado409() throws Exception {
        save("x", CLOSED);
        Server b = save("y", CLOSED);
        mvc.perform(csrf(put("/api/servers/" + b.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\",\"baseUrl\":\"http://h:2\",\"groupIds\":[],\"grants\":[]}")).andExpect(status().isConflict());
    }

    @Test
    void excluirServidorComAcessosDiretosEGruposLimpaVinculos() throws Exception {
        Server s = save("a", CLOSED);
        Server outro = save("b", CLOSED);
        var dev = profiles.save(new br.isgh.logtomcat.profile.Profile("Dev", null));
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s, outro), List.of(leitorUser));
        Grants.direct(serverGrants, s, leitorUser, Set.of(ServerAction.SEARCH));
        Grants.direct(serverGrants, s, dev, Set.of(ServerAction.DOWNLOAD));
        Grants.direct(serverGrants, outro, dev, Set.of(ServerAction.DOWNLOAD));

        mvc.perform(csrf(delete("/api/servers/" + s.getId())).session(admin)).andExpect(status().isNoContent());

        assertThat(servers.findById(s.getId())).isEmpty();
        assertThat(serverGrants.findByServerId(s.getId())).isEmpty();
        assertThat(groups.findByServersId(s.getId())).isEmpty();
        assertThat(serverGrants.findByServerId(outro.getId())).hasSize(1);
        assertThat(groups.findByServersId(outro.getId())).hasSize(1);
    }

    @Test
    void deleteEIdInexistente() throws Exception {
        Server s = save("a", CLOSED);
        mvc.perform(csrf(delete("/api/servers/" + s.getId())).session(admin)).andExpect(status().isNoContent());
        assertThat(servers.count()).isZero();
        mvc.perform(csrf(delete("/api/servers/" + s.getId())).session(admin)).andExpect(status().isNotFound());
        mvc.perform(csrf(put("/api/servers/99999")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a\",\"baseUrl\":\"http://h:2\",\"groupIds\":[],\"grants\":[]}")).andExpect(status().isNotFound());
        mvc.perform(csrf(post("/api/servers/99999/test")).session(admin)).andExpect(status().isNotFound());
    }

    @Test
    void testarConexao() throws Exception {
        fake.respond("/api/info", 200, INFO);
        Server s = save("a", fake.baseUrl());
        mvc.perform(csrf(post("/api/servers/" + s.getId() + "/test")).session(admin))
                .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.info.serverInfo").value("Apache Tomcat/9.0.1"));

        fake.respond("/api/info", 401, "{}");
        mvc.perform(csrf(post("/api/servers/" + s.getId() + "/test")).session(admin))
                .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.error").value("Token recusado pelo agente"));

        fake.respond("/api/info", 500, "{}");
        mvc.perform(csrf(post("/api/servers/" + s.getId() + "/test")).session(admin))
                .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.error").value("Resposta inesperada: 500"));

        Server off = save("off", CLOSED);
        mvc.perform(csrf(post("/api/servers/" + off.getId() + "/test")).session(admin))
                .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.error").value("Agente inacessível"));
    }

    @Test
    void leitorSoLeServidores() throws Exception {
        Server s = save("a", CLOSED);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(csrf(post("/api/servers")).session(leitor).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"n\",\"baseUrl\":\"http://h:1\",\"token\":\"t\",\"groupIds\":[],\"grants\":[]}")).andExpect(status().isForbidden());
        mvc.perform(csrf(post("/api/servers/" + s.getId() + "/test")).session(leitor)).andExpect(status().isForbidden());
        mvc.perform(csrf(delete("/api/servers/" + s.getId())).session(leitor)).andExpect(status().isForbidden());
    }

    private List<String> auditLines(String action) {
        return audits.findAll().stream().filter(e -> e.getAction().equals(action))
                .map(e -> e.getTargetType() + ":" + e.getTargetName() + ":" + e.getDetails()).toList();
    }

    private String body(String name, String groupIds, String grants) {
        return "{\"name\":\"" + name + "\",\"baseUrl\":\"http://h:1\",\"token\":\"t\",\"groupIds\":" + groupIds
                + ",\"grants\":" + grants + "}";
    }

    @Test
    void criaServidorComGruposEDiretos() throws Exception {
        AppUser joao = Users.leitor(users, "joao", "senha123", encoder);
        var dev = Grants.grant(groups, "Dev", Set.of(ServerAction.SEARCH), List.of(), List.of());
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body("novo", "[" + dev.getId() + "]",
                        "[{\"userId\":" + joao.getId() + ",\"actions\":[\"SEARCH\",\"STREAM\"]}]")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.groups[0].name").value("Dev"))
                .andExpect(jsonPath("$.grants[0].user.name").value("joao"))
                .andExpect(jsonPath("$.grants[0].actions[0]").value("SEARCH"));
        assertThat(auditLines("GROUP_SERVER_ADDED")).containsExactly("GROUP:Dev:novo");
        assertThat(auditLines("SERVER_GRANT_ADDED")).containsExactly("SERVER:novo:usu\u00e1rio joao: Buscar, Ao vivo");
    }

    @Test
    void rejeitaGrantInvalido() throws Exception {
        AppUser joao = Users.leitor(users, "joao", "senha123", encoder);
        var testador = profiles.save(new br.isgh.logtomcat.profile.Profile("Testador", null));
        Long adm = profiles.findBySystemProfileTrue().orElseThrow().getId();
        String j = String.valueOf(joao.getId());
        String[][] casos = {
                {"[{\"userId\":" + j + ",\"profileId\":" + testador.getId() + ",\"actions\":[]}]", "INVALID_GRANT"},
                {"[{\"actions\":[]}]", "INVALID_GRANT"},
                {"[{\"userId\":" + j + ",\"actions\":[]},{\"userId\":" + j + ",\"actions\":[\"SEARCH\"]}]", "DUPLICATE_GRANT"},
                {"[{\"userId\":" + j + ",\"actions\":[\"VIEW\"]}]", "INVALID_ACTION"},
                {"[{\"profileId\":" + adm + ",\"actions\":[\"SEARCH\"]}]", "SYSTEM_PROFILE"},
                {"[{\"userId\":999999,\"actions\":[]}]", "UNKNOWN_USER"},
                {"[{\"profileId\":999999,\"actions\":[]}]", "UNKNOWN_PROFILE"}};
        for (String[] c : casos) {
            mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                    .content(body("x", "[]", c[0])))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(c[1]));
        }
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body("x", "[999999]", "[]")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("UNKNOWN_GROUP"));
        assertThat(servers.count()).isZero();
    }

    @Test
    void alterarAcoesDoDiretoAudita() throws Exception {
        AppUser joao = Users.leitor(users, "joao", "senha123", encoder);
        Server s = save("a", CLOSED);
        Grants.direct(serverGrants, s, joao, Set.of(ServerAction.SEARCH));
        audits.deleteAll();
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body("a", "[]", "[{\"userId\":" + joao.getId() + ",\"actions\":[\"SEARCH\",\"DOWNLOAD\"]}]")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.grants[0].actions.length()").value(2));
        assertThat(auditLines("SERVER_GRANT_CHANGED"))
                .containsExactly("SERVER:a:usu\u00e1rio joao: Buscar \u2192 Buscar, Baixar");
        assertThat(audits.count()).isEqualTo(1);

        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body("a", "[]", "[]"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.grants.length()").value(0));
        assertThat(auditLines("SERVER_GRANT_REMOVED")).containsExactly("SERVER:a:usu\u00e1rio joao: Buscar, Baixar");
        assertThat(serverGrants.count()).isZero();
    }

    @Test
    void leitorNaoVeGruposNemDiretos() throws Exception {
        Server s = save("a", CLOSED);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].groups").doesNotExist()).andExpect(jsonPath("$[0].grants").doesNotExist());
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].groups[0].name").value("g"));
    }
}
