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

import br.isgh.logtomcat.audit.AdminAuditRepository;
import br.isgh.logtomcat.group.AccessGroupRepository;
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
            assertThat(n.get("status").asString()).isEqualTo(n.get("name").asString().equals("on") ? "ONLINE" : "OFFLINE");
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
                .content("{\"name\":\"  trim  \",\"baseUrl\":\"http://127.0.0.1:1\",\"token\":\"t\",\"groupIds\":[]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.name").value("trim"));
    }

    @Test
    void criaServidorNormalizaUrlECifraToken() throws Exception {
        fake.respond("/api/info", 200, INFO);
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"s1\",\"baseUrl\":\"" + fake.baseUrl() + "/\",\"tomcatVersion\":\"9\",\"token\":\"abc\",\"groupIds\":[]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.baseUrl").value(fake.baseUrl()))
                .andExpect(jsonPath("$.status").value("ONLINE"))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsStringIgnoringCase("token"))));
        Server s = servers.findAll().get(0);
        assertThat(s.getTokenEnc()).isNotEqualTo("abc");
        assertThat(cipher.decrypt(s.getTokenEnc())).isEqualTo("abc");
    }

    private String criar(String extra) throws Exception {
        return mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"t1\",\"baseUrl\":\"" + fake.baseUrl() + "\"," + extra
                        + "\"token\":\"abc\",\"groupIds\":[]}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void criaServidorDockerDevolveTipoEGravaVersaoNula() throws Exception {
        fake.respond("/api/info", 200, INFO);
        String json = criar("\"type\":\"DOCKER\",\"tomcatVersion\":\"9\",");
        assertThat(json).contains("\"type\":\"DOCKER\"");
        Server s = servers.findAll().get(0);
        assertThat(s.getType()).isEqualTo(ServerType.DOCKER);
        assertThat(s.getTomcatVersion()).isNull();
    }

    @Test
    void criaServidorSemTipoViraTomcat() throws Exception {
        fake.respond("/api/info", 200, INFO);
        String json = criar("\"tomcatVersion\":\"9\",");
        assertThat(json).contains("\"type\":\"TOMCAT\"");
        Server s = servers.findAll().get(0);
        assertThat(s.getType()).isEqualTo(ServerType.TOMCAT);
        assertThat(s.getTomcatVersion()).isEqualTo("9");
    }

    @Test
    void criaEListaCategoria() throws Exception {
        fake.respond("/api/info", 200, INFO);
        assertThat(criar("\"category\":\"PRODUCAO\",")).contains("\"category\":\"PRODUCAO\"");
        Server s = servers.findAll().get(0);
        assertThat(s.getCategory()).isEqualTo(ServerCategory.PRODUCAO);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].category").value("PRODUCAO"));
    }

    @Test
    void categoriaEhOpcional() throws Exception {
        fake.respond("/api/info", 200, INFO);
        criar("");
        assertThat(servers.findAll().get(0).getCategory()).isNull();
    }

    @Test
    void putTrocaELimpaCategoria() throws Exception {
        Server s = save("a", CLOSED);
        String json = "{\"name\":\"a\",\"baseUrl\":\"" + CLOSED + "\",\"category\":%s,\"groupIds\":[]}";
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.formatted("\"TESTE\"")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.category").value("TESTE"));
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(json.formatted("null")))
                .andExpect(status().isOk());
        assertThat(servers.findById(s.getId()).orElseThrow().getCategory()).isNull();
    }

    @Test
    void categoriaInvalidaDa400() throws Exception {
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"t1\",\"baseUrl\":\"http://h:1\",\"category\":\"XYZ\",\"token\":\"t\",\"groupIds\":[]}"))
                .andExpect(status().isBadRequest());
        assertThat(servers.count()).isZero();
    }

    @Test
    void tipoInvalidoDa400() throws Exception {
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"t1\",\"baseUrl\":\"http://h:1\",\"type\":\"XYZ\",\"token\":\"t\",\"groupIds\":[]}"))
                .andExpect(status().isBadRequest());
        assertThat(servers.count()).isZero();
    }

    @Test
    void putTrocaTipoParaDockerELimpaVersao() throws Exception {
        fake.respond("/api/info", 200, INFO);
        Server s = save("a", fake.baseUrl());
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a\",\"baseUrl\":\"" + fake.baseUrl()
                        + "\",\"type\":\"DOCKER\",\"tomcatVersion\":\"10\",\"token\":\"\",\"groupIds\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.type").value("DOCKER"));
        Server depois = servers.findById(s.getId()).orElseThrow();
        assertThat(depois.getType()).isEqualTo(ServerType.DOCKER);
        assertThat(depois.getTomcatVersion()).isNull();
    }

    @Test
    void validacoesDeCriacao() throws Exception {
        for (String json : new String[] {
                "{\"name\":\"\",\"baseUrl\":\"http://h:1\",\"token\":\"t\",\"groupIds\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"\",\"token\":\"t\",\"groupIds\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"http://h:1\",\"token\":\" \",\"groupIds\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"ftp://h:1\",\"token\":\"t\",\"groupIds\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"/relativa\",\"token\":\"t\",\"groupIds\":[]}",
                "{\"name\":\"n\",\"baseUrl\":\"nao e url\",\"token\":\"t\",\"groupIds\":[]}"}) {
            mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON).content(json))
                    .andExpect(status().isBadRequest());
        }
        for (String url : new String[] {"http://h:1/x?a=1", "http://h:1/#f", "http://u:p@h:1"}) {
            mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"name\":\"n\",\"baseUrl\":\"" + url + "\",\"token\":\"t\",\"groupIds\":[]}"))
                    .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_URL"));
        }
        assertThat(servers.count()).isZero();
    }

    @Test
    void nomeDuplicado409() throws Exception {
        save("dup", CLOSED);
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"dup\",\"baseUrl\":\"http://h:1\",\"token\":\"t\",\"groupIds\":[]}"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("NAME_TAKEN"));
    }

    @Test
    void putComTokenVazioMantemToken() throws Exception {
        Server s = save("a", CLOSED);
        String before = s.getTokenEnc();
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a2\",\"baseUrl\":\"http://h:2/\",\"tomcatVersion\":\"10\",\"token\":\"\",\"groupIds\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("a2"))
                .andExpect(jsonPath("$.baseUrl").value("http://h:2"));
        Server after = servers.findById(s.getId()).get();
        assertThat(after.getTokenEnc()).isEqualTo(before);
        assertThat(after.getName()).isEqualTo("a2");

        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a2\",\"baseUrl\":\"http://h:2\",\"token\":\"novo\",\"groupIds\":[]}")).andExpect(status().isOk());
        assertThat(cipher.decrypt(servers.findById(s.getId()).get().getTokenEnc())).isEqualTo("novo");
    }

    @Test
    void putNomeDuplicado409() throws Exception {
        save("x", CLOSED);
        Server b = save("y", CLOSED);
        mvc.perform(csrf(put("/api/servers/" + b.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\",\"baseUrl\":\"http://h:2\",\"groupIds\":[]}")).andExpect(status().isConflict());
    }

    @Test
    void excluirServidorComGruposLimpaVinculos() throws Exception {
        Server s = save("a", CLOSED);
        Server outro = save("b", CLOSED);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s, outro), List.of(leitorUser));

        mvc.perform(csrf(delete("/api/servers/" + s.getId())).session(admin)).andExpect(status().isNoContent());

        assertThat(servers.findById(s.getId())).isEmpty();
        assertThat(groups.findByServersId(s.getId())).isEmpty();
        assertThat(groups.findByServersId(outro.getId())).hasSize(1);
    }

    @Test
    void deleteEIdInexistente() throws Exception {
        Server s = save("a", CLOSED);
        mvc.perform(csrf(delete("/api/servers/" + s.getId())).session(admin)).andExpect(status().isNoContent());
        assertThat(servers.count()).isZero();
        mvc.perform(csrf(delete("/api/servers/" + s.getId())).session(admin)).andExpect(status().isNotFound());
        mvc.perform(csrf(put("/api/servers/99999")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a\",\"baseUrl\":\"http://h:2\",\"groupIds\":[]}")).andExpect(status().isNotFound());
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

    private org.springframework.test.web.servlet.ResultActions testarRascunho(MockHttpSession session, String json)
            throws Exception {
        return mvc.perform(csrf(post("/api/servers/test")).session(session)
                .contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void testarConexaoDoFormularioSemGravar() throws Exception {
        fake.respond("/api/info", 200, INFO);
        testarRascunho(admin, "{\"baseUrl\":\"" + fake.baseUrl() + "/\",\"token\":\"tok-x\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.ok").value(true))
                .andExpect(jsonPath("$.info.serverInfo").value("Apache Tomcat/9.0.1"));
        assertThat(fake.lastAuthorization()).isEqualTo("Bearer tok-x");
        assertThat(servers.count()).isZero();

        testarRascunho(admin, "{\"baseUrl\":\"" + CLOSED + "\",\"token\":\"t\"}")
                .andExpect(jsonPath("$.ok").value(false)).andExpect(jsonPath("$.error").value("Agente inacessível"));
        testarRascunho(admin, "{\"baseUrl\":\"ftp://h:1\",\"token\":\"t\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_URL"));
        testarRascunho(admin, "{\"baseUrl\":\"http://h:1\",\"token\":\"\"}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("TOKEN_REQUIRED"));
        testarRascunho(leitor, "{\"baseUrl\":\"http://h:1\",\"token\":\"t\"}").andExpect(status().isForbidden());
    }

    @Test
    void testarConexaoDoFormularioUsaTokenGuardadoAoEditar() throws Exception {
        fake.respond("/api/info", 200, INFO);
        Server s = save("a", CLOSED);
        testarRascunho(admin, "{\"id\":" + s.getId() + ",\"baseUrl\":\"" + fake.baseUrl() + "\",\"token\":\"\"}")
                .andExpect(jsonPath("$.ok").value(true));
        assertThat(fake.lastAuthorization()).isEqualTo("Bearer tok-a");
        assertThat(servers.findById(s.getId()).orElseThrow().getBaseUrl()).isEqualTo(CLOSED);
        testarRascunho(admin, "{\"id\":99999,\"baseUrl\":\"http://h:1\"}").andExpect(status().isNotFound());
    }

    @Test
    void leitorSoLeServidores() throws Exception {
        Server s = save("a", CLOSED);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(csrf(post("/api/servers")).session(leitor).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"n\",\"baseUrl\":\"http://h:1\",\"token\":\"t\",\"groupIds\":[]}")).andExpect(status().isForbidden());
        mvc.perform(csrf(post("/api/servers/" + s.getId() + "/test")).session(leitor)).andExpect(status().isForbidden());
        mvc.perform(csrf(delete("/api/servers/" + s.getId())).session(leitor)).andExpect(status().isForbidden());
    }

    private List<String> auditLines(String action) {
        return audits.findAll().stream().filter(e -> e.getAction().equals(action))
                .map(e -> e.getTargetType() + ":" + e.getTargetName() + ":" + e.getDetails()).toList();
    }

    private String body(String name, String groupIds) {
        return "{\"name\":\"" + name + "\",\"baseUrl\":\"http://h:1\",\"token\":\"t\",\"groupIds\":" + groupIds + "}";
    }

    @Test
    void criaServidorComGrupos() throws Exception {
        var dev = Grants.grant(groups, "Dev", Set.of(ServerAction.SEARCH), List.of(), List.of());
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body("novo", "[" + dev.getId() + "]")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.groups[0].name").value("Dev"))
                .andExpect(jsonPath("$.grants").doesNotExist());
        assertThat(auditLines("GROUP_SERVER_ADDED")).containsExactly("GROUP:Dev:novo");
    }

    @Test
    void grupoDesconhecidoNaoGravaServidor() throws Exception {
        mvc.perform(csrf(post("/api/servers")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body("x", "[999999]")))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("UNKNOWN_GROUP"));
        assertThat(servers.count()).isZero();
    }

    @Test
    void tirarGrupoDoServidorAudita() throws Exception {
        Server s = save("a", CLOSED);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        audits.deleteAll();
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body("a", "[]"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.groups.length()").value(0));
        assertThat(auditLines("GROUP_SERVER_REMOVED")).containsExactly("GROUP:g:a");
    }

    @Test
    void adminVeSeGrupoRestringeContainers() throws Exception {
        Server s = save("a", CLOSED);
        var restrito = Grants.grant(groups, "restrito", Set.of(ServerAction.SEARCH), List.of(s), List.of());
        groups.save(Grants.hide(restrito, s, "web"));
        Grants.grant(groups, "livre", Set.of(ServerAction.SEARCH), List.of(s), List.of());
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].groups[?(@.name=='restrito')].partial").value(true))
                .andExpect(jsonPath("$[0].groups[?(@.name=='livre')].partial").value(false));
    }

    @Test
    void naoTrocaDockerParaTomcatComContainersEscolhidos() throws Exception {
        Server s = save("a", CLOSED);
        s.setType(ServerType.DOCKER);
        s = servers.save(s);
        var g = Grants.grant(groups, "restrito", Set.of(ServerAction.SEARCH), List.of(s), List.of());
        groups.save(Grants.hide(g, s, "web"));
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a\",\"baseUrl\":\"http://h:1\",\"type\":\"TOMCAT\",\"token\":\"\",\"groupIds\":["
                        + g.getId() + "]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("SERVER_HAS_CONTAINER_RESTRICTIONS"));
        assertThat(servers.findById(s.getId()).orElseThrow().getType()).isEqualTo(ServerType.DOCKER);
        assertThat(groups.existsHiddenFiles(s.getId())).isTrue();
    }

    @Test
    void trocaDockerParaTomcatSemRestricoes() throws Exception {
        Server s = save("a", CLOSED);
        s.setType(ServerType.DOCKER);
        s = servers.save(s);
        Grants.grant(groups, "livre", Set.of(ServerAction.SEARCH), List.of(s), List.of());
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"a\",\"baseUrl\":\"http://h:1\",\"type\":\"TOMCAT\",\"token\":\"\",\"groupIds\":[]}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.type").value("TOMCAT"));
    }

    @Test
    void leitorNaoVeGrupos() throws Exception {
        Server s = save("a", CLOSED);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].groups").doesNotExist());
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].groups[0].name").value("g"));
    }
    private org.springframework.test.web.servlet.ResultActions setActive(Server s, boolean active,
                                                                        MockHttpSession who) throws Exception {
        return mvc.perform(csrf(put("/api/servers/" + s.getId() + "/active")).session(who)
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":" + active + "}"));
    }

    @Test
    void desativarEscondeDoLeitorEAdminVeDesativadoSemConsultarAgente() throws Exception {
        fake.respond("/api/info", 200, INFO);
        Server s = save("a", fake.baseUrl());
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        setActive(s, false, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.status").value("DISABLED"));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));
        int before = fake.requestCount();
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].active").value(false))
                .andExpect(jsonPath("$[0].status").value("DISABLED"))
                .andExpect(jsonPath("$[0].groups[0].name").value("g"));
        assertThat(fake.requestCount()).isEqualTo(before);
        assertThat(auditLines("SERVER_DEACTIVATED")).containsExactly("SERVER:a:null");
    }

    @Test
    void ativarDevolveAoLeitorEAudita() throws Exception {
        Server s = save("a", CLOSED);
        s.setActive(false);
        s = servers.save(s);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        setActive(s, true, admin).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.status").value("OFFLINE"));
        mvc.perform(get("/api/servers").session(leitor)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("a"))
                .andExpect(jsonPath("$[0].active").value(true));
        assertThat(auditLines("SERVER_ACTIVATED")).containsExactly("SERVER:a:null");
    }

    @Test
    void repetirOMesmoEstadoNaoAudita() throws Exception {
        Server s = save("a", CLOSED);
        setActive(s, true, admin).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));
        assertThat(auditLines("SERVER_ACTIVATED")).isEmpty();
    }

    @Test
    void ativoSoPeloAdminEIdInexistente404() throws Exception {
        Server s = save("a", CLOSED);
        Grants.grant(groups, "g", Set.of(ServerAction.SEARCH), List.of(s), List.of(leitorUser));
        setActive(s, false, leitor).andExpect(status().isForbidden());
        assertThat(servers.findById(s.getId()).orElseThrow().isActive()).isTrue();
        mvc.perform(csrf(put("/api/servers/999999/active")).session(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isNotFound());
        mvc.perform(csrf(put("/api/servers/" + s.getId() + "/active")).session(admin)
                .contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void editarServidorDesativadoMantemDesativado() throws Exception {
        Server s = save("a", CLOSED);
        s.setActive(false);
        s = servers.save(s);
        mvc.perform(csrf(put("/api/servers/" + s.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(body("b", "[]"))).andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.status").value("DISABLED"));
    }
}
