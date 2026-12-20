package br.isgh.logtomcat.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.audit.AdminAuditEvent;
import br.isgh.logtomcat.audit.AdminAuditRepository;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.server.TokenCipher;
import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.UserRepository;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class GroupControllerTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired ServerRepository servers;
    @Autowired AccessGroupRepository groups;
    @Autowired AdminAuditRepository audits;
    @Autowired ServerAccessService access;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;
    @Autowired ApplicationEvents events;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    MockHttpSession admin;
    MockHttpSession leitor;
    AppUser joao;
    AppUser maria;
    Profile dev;
    Server s1;
    Server s2;

    @BeforeEach
    void seed() throws Exception {
        audits.deleteAll();
        groups.deleteAll();
        servers.deleteAll();
        users.deleteAll();
        profiles.findAll().stream().filter(p -> !p.isSystemProfile()).forEach(profiles::delete);
        Users.admin(users, profiles, "admin", "senha123", encoder);
        Users.leitor(users, "leitor", "senha123", encoder);
        joao = Users.leitor(users, "joao", "senha123", encoder);
        maria = Users.leitor(users, "maria", "senha123", encoder);
        dev = profiles.save(new Profile("Dev", null));
        s1 = servers.save(new Server("s1", "http://127.0.0.1:1", "9", cipher.encrypt("tok")));
        s2 = servers.save(new Server("s2", "http://127.0.0.1:1", "9", cipher.encrypt("tok")));
        admin = Http.login(mvc, "admin", "senha123");
        leitor = Http.login(mvc, "leitor", "senha123");
    }

    private String body(String name, String actions, List<Long> serverIds, List<Long> userIds) {
        return body(name, actions, serverIds, userIds, List.of());
    }

    private String body(String name, String actions, List<Long> serverIds, List<Long> userIds,
                        List<Long> profileIds) {
        return "{\"name\":\"" + name + "\",\"actions\":" + actions + ",\"serverIds\":" + serverIds
                + ",\"userIds\":" + userIds + ",\"profileIds\":" + profileIds + "}";
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b,
                               String json) throws Exception {
        return mvc.perform(Http.csrf(b).session(admin).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private long create(String name, String actions, List<Long> serverIds, List<Long> userIds) throws Exception {
        return create(name, actions, serverIds, userIds, List.of());
    }

    private long create(String name, String actions, List<Long> serverIds, List<Long> userIds,
                        List<Long> profileIds) throws Exception {
        String res = send(post("/api/groups"), body(name, actions, serverIds, userIds, profileIds))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) com.jayway.jsonpath.JsonPath.read(res, "$.id")).longValue();
    }

    private List<AdminAuditEvent> audit() {
        return audits.findAll().stream().sorted(Comparator.comparing(AdminAuditEvent::getId)).toList();
    }

    private List<String> auditPairs() {
        return audit().stream().map(e -> e.getAction() + (e.getDetails() == null ? "" : " " + e.getDetails())).toList();
    }

    @Test
    void leitorNaoAcessaApiDeGrupos() throws Exception {
        mvc.perform(get("/api/groups").session(leitor)).andExpect(status().isForbidden());
    }

    @Test
    void criaGrupoEGravaAuditoria() throws Exception {
        send(post("/api/groups"), body(" Infra ", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Infra"))
                .andExpect(jsonPath("$.actions[0]").value("SEARCH"))
                .andExpect(jsonPath("$.servers[0].name").value("s1"))
                .andExpect(jsonPath("$.users[0].name").value("joao"));
        assertThat(auditPairs()).containsExactly("GROUP_CREATED", "GROUP_ACTION_ADDED SEARCH",
                "GROUP_SERVER_ADDED s1", "GROUP_USER_ADDED joao");
        assertThat(audit()).allSatisfy(e -> {
            assertThat(e.getActor()).isEqualTo("admin");
            assertThat(e.getTargetName()).isEqualTo("Infra");
            assertThat(e.getTargetType()).isEqualTo("GROUP");
        });
        mvc.perform(get("/api/groups").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Infra"))
                .andExpect(jsonPath("$[0].users[0].name").value("joao"));
    }

    @Test
    void nomeRepetidoIgnorandoCaixaEEspacos() throws Exception {
        create("Infra", "[\"SEARCH\"]", List.of(), List.of());
        send(post("/api/groups"), body(" infra ", "[\"SEARCH\"]", List.of(), List.of()))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("GROUP_NAME_TAKEN"));
    }

    @Test
    void idsRepetidosEListasVazias() throws Exception {
        send(post("/api/groups"), body("A", "[\"SEARCH\"]", List.of(s1.getId(), s1.getId()), List.of()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.servers.length()").value(1));
        assertThat(auditPairs().stream().filter(a -> a.startsWith("GROUP_SERVER_ADDED"))).hasSize(1);
        send(post("/api/groups"), body("B", "[]", List.of(), List.of())).andExpect(status().isCreated());
    }

    @Test
    void rejeitaVIEWEIdsInexistentes() throws Exception {
        send(post("/api/groups"), body("A", "[\"VIEW\"]", List.of(), List.of()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_ACTION"));
        send(post("/api/groups"), body("A", "[\"SEARCH\"]", List.of(999L), List.of()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("UNKNOWN_SERVER"));
        send(post("/api/groups"), body("A", "[\"SEARCH\"]", List.of(), List.of(999L)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("UNKNOWN_USER"));
        send(post("/api/groups"), "{\"name\":\"\",\"actions\":[],\"serverIds\":[],\"userIds\":[],\"profileIds\":[]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION"));
        assertThat(groups.count()).isZero();
        assertThat(audits.count()).isZero();
    }

    @Test
    void putGeraUmEventoPorDiferenca() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId()));
        audits.deleteAll();
        send(put("/api/groups/" + id), body("Infra", "[\"STREAM\"]", List.of(s1.getId(), s2.getId()),
                List.of(maria.getId()))).andExpect(status().isOk());
        assertThat(auditPairs()).containsExactlyInAnyOrder("GROUP_ACTION_REMOVED SEARCH",
                "GROUP_ACTION_ADDED STREAM", "GROUP_SERVER_ADDED s2", "GROUP_USER_REMOVED joao",
                "GROUP_USER_ADDED maria");
    }

    @Test
    void renomearGravaAntigoENovo() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(), List.of());
        audits.deleteAll();
        send(put("/api/groups/" + id), body("Infra2", "[\"SEARCH\"]", List.of(), List.of()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value("Infra2"));
        assertThat(audit()).hasSize(1);
        assertThat(audit().get(0).getAction()).isEqualTo("GROUP_RENAMED");
        assertThat(audit().get(0).getDetails()).isEqualTo("Infra \u2192 Infra2");
        assertThat(audit().get(0).getTargetName()).isEqualTo("Infra2");
    }

    @Test
    void renomearParaNomeDeOutroGrupoRetorna409() throws Exception {
        create("A", "[]", List.of(), List.of());
        long id = create("B", "[]", List.of(), List.of());
        send(put("/api/groups/" + id), body("a", "[]", List.of(), List.of()))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("GROUP_NAME_TAKEN"));
        send(put("/api/groups/99999"), body("Z", "[]", List.of(), List.of())).andExpect(status().isNotFound());
    }

    @Test
    void excluirGravaEventoEApagaVinculos() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId()));
        assertThat(access.forUser("joao").canSee(s1.getId())).isTrue();
        audits.deleteAll();
        mvc.perform(Http.csrf(delete("/api/groups/" + id)).session(admin)).andExpect(status().isNoContent());
        assertThat(auditPairs()).containsExactly("GROUP_DELETED");
        assertThat(audit().get(0).getTargetName()).isEqualTo("Infra");
        assertThat(access.forUser("joao").grants()).isEmpty();
        mvc.perform(Http.csrf(delete("/api/groups/" + id)).session(admin)).andExpect(status().isNotFound());
    }

    private ResultActions setActive(long id, String json) throws Exception {
        return send(put("/api/groups/" + id + "/active"), json);
    }

    @Test
    void desativarGrupoCortaAcessoAuditaEAvisaMembros() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId()), List.of(dev.getId()));
        comPerfil("maria", dev);
        assertThat(access.forUser("joao").canSee(s1.getId())).isTrue();
        assertThat(access.forUser("maria").canSee(s1.getId())).isTrue();
        audits.deleteAll();
        events.clear();

        setActive(id, "{\"active\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false));

        assertThat(access.forUser("joao").grants()).isEmpty();
        assertThat(access.forUser("maria").grants()).isEmpty();
        assertThat(auditPairs()).containsExactly("GROUP_DEACTIVATED");
        assertThat(audit().get(0).getTargetName()).isEqualTo("Infra");
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao", "maria")));
        mvc.perform(get("/api/groups").session(admin)).andExpect(jsonPath("$[0].active").value(false))
                .andExpect(jsonPath("$[0].users.length()").value(1));
    }

    @Test
    void reativarGrupoDevolveAcessoSemEvento() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId()));
        setActive(id, "{\"active\":false}").andExpect(status().isOk());
        audits.deleteAll();
        events.clear();

        setActive(id, "{\"active\":true}").andExpect(status().isOk()).andExpect(jsonPath("$.active").value(true));

        assertThat(access.forUser("joao").canSee(s1.getId())).isTrue();
        assertThat(auditPairs()).containsExactly("GROUP_ACTIVATED");
        assertThat(events.stream(GroupAccessChangedEvent.class).toList()).isEmpty();
    }

    @Test
    void mesmoEstadoNaoAuditaNemAvisa() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId()));
        audits.deleteAll();
        events.clear();
        setActive(id, "{\"active\":true}").andExpect(status().isOk());
        assertThat(audit()).isEmpty();
        assertThat(events.stream(GroupAccessChangedEvent.class).toList()).isEmpty();
    }

    @Test
    void editarGrupoInativoMantemInativo() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId()));
        setActive(id, "{\"active\":false}").andExpect(status().isOk());
        send(put("/api/groups/" + id), body("Infra2", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
        assertThat(access.forUser("joao").grants()).isEmpty();
    }

    @Test
    void ativacaoInvalidaOuGrupoInexistente() throws Exception {
        long id = create("Infra", "[]", List.of(), List.of());
        setActive(id, "{}").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION"));
        setActive(id + 999, "{\"active\":false}").andExpect(status().isNotFound());
        mvc.perform(Http.csrf(put("/api/groups/" + id + "/active")).session(leitor)
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void putPublicaEventoComAfetados() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId()));
        events.clear();
        send(put("/api/groups/" + id), body("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of()))
                .andExpect(status().isOk());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao")));

        events.clear();
        send(put("/api/groups/" + id), body("Infra", "[\"SEARCH\"]", List.of(s1.getId(), s2.getId()), List.of()))
                .andExpect(status().isOk());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList()).isEmpty();
    }

    @Test
    void elementoNuloNasListasRetorna400() throws Exception {
        send(post("/api/groups"), "{\"name\":\"A\",\"actions\":[null],\"serverIds\":[],\"userIds\":[],\"profileIds\":[]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION"));
        send(post("/api/groups"), "{\"name\":\"A\",\"actions\":[],\"serverIds\":[null],\"userIds\":[],\"profileIds\":[]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION"));
        send(post("/api/groups"), "{\"name\":\"A\",\"actions\":[],\"serverIds\":[],\"userIds\":[null],\"profileIds\":[]}")
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION"));
        assertThat(groups.count()).isZero();
    }

    @Test
    void removerServidorDoGrupoPublicaEventoComTodosOsMembros() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId(), s2.getId()), List.of(joao.getId(), maria.getId()));
        events.clear();
        send(put("/api/groups/" + id), body("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId(), maria.getId())))
                .andExpect(status().isOk());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao", "maria")));
    }

    @Test
    void removerAcaoDoGrupoPublicaEventoComTodosOsMembros() throws Exception {
        long id = create("Infra", "[\"SEARCH\",\"STREAM\"]", List.of(s1.getId()), List.of(joao.getId(), maria.getId()));
        events.clear();
        send(put("/api/groups/" + id), body("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId(), maria.getId())))
                .andExpect(status().isOk());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao", "maria")));
    }

    @Test
    void excluirGrupoPublicaEventoComTodosOsMembros() throws Exception {
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(joao.getId(), maria.getId()));
        events.clear();
        mvc.perform(Http.csrf(delete("/api/groups/" + id)).session(admin)).andExpect(status().isNoContent());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao", "maria")));
    }

    private AppUser comPerfil(String username, Profile p) {
        AppUser u = users.findWithProfilesByUsername(username).orElseThrow();
        u.getProfiles().add(p);
        return users.save(u);
    }

    @Test
    void criaGrupoComPerfil() throws Exception {
        send(post("/api/groups"), body("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(),
                List.of(dev.getId())))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.profiles[0].name").value("Dev"));
        assertThat(auditPairs()).contains("GROUP_PROFILE_ADDED Dev");
    }

    @Test
    void rejeitaAdministradorNoGrupo() throws Exception {
        Long adminProfile = profiles.findBySystemProfileTrue().orElseThrow().getId();
        send(post("/api/groups"), body("Infra", "[]", List.of(), List.of(), List.of(adminProfile)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("SYSTEM_PROFILE"));
        send(post("/api/groups"), body("Infra", "[]", List.of(), List.of(), List.of(999999L)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("UNKNOWN_PROFILE"));
        assertThat(groups.count()).isZero();
    }

    @Test
    void tirarPerfilPublicaMembrosDoPerfil() throws Exception {
        comPerfil("joao", dev);
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(), List.of(dev.getId()));
        events.clear();
        audits.deleteAll();
        send(put("/api/groups/" + id), body("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of()))
                .andExpect(status().isOk());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao")));
        assertThat(auditPairs()).containsExactly("GROUP_PROFILE_REMOVED Dev");
    }

    @Test
    void perderServidorIncluiMembrosPorPerfil() throws Exception {
        comPerfil("joao", dev);
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId(), s2.getId()), List.of(maria.getId()),
                List.of(dev.getId()));
        events.clear();
        send(put("/api/groups/" + id), body("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(maria.getId()),
                List.of(dev.getId()))).andExpect(status().isOk());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao", "maria")));
    }

    @Test
    void excluirGrupoIncluiMembrosPorPerfil() throws Exception {
        comPerfil("joao", dev);
        long id = create("Infra", "[\"SEARCH\"]", List.of(s1.getId()), List.of(maria.getId()),
                List.of(dev.getId()));
        events.clear();
        mvc.perform(Http.csrf(delete("/api/groups/" + id)).session(admin)).andExpect(status().isNoContent());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao", "maria")));
    }

    private Server docker(String name) {
        Server d = new Server(name, "http://127.0.0.1:1", "9", cipher.encrypt("tok"));
        d.setType(br.isgh.logtomcat.server.ServerType.DOCKER);
        return servers.save(d);
    }

    private String bodyFiles(List<Long> serverIds, String hiddenFiles, List<Long> userIds, List<Long> profileIds) {
        return "{\"name\":\"Infra\",\"actions\":[\"STREAM\"],\"serverIds\":" + serverIds
                + ",\"hiddenFiles\":" + hiddenFiles + ",\"userIds\":" + userIds
                + ",\"profileIds\":" + profileIds + "}";
    }

    private long createFiles(List<Long> serverIds, String hiddenFiles, List<Long> userIds, List<Long> profileIds)
            throws Exception {
        String res = send(post("/api/groups"), bodyFiles(serverIds, hiddenFiles, userIds, profileIds))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return ((Number) com.jayway.jsonpath.JsonPath.read(res, "$.id")).longValue();
    }

    private long fileRows(long serverId) {
        return jdbc.queryForObject("select count(*) from access_group_server_file where server_id = ?",
                Long.class, serverId);
    }

    @Test
    void criaComContainers() throws Exception {
        Server d = docker("D");
        send(post("/api/groups"), bodyFiles(List.of(d.getId()), "{\"" + d.getId() + "\":[\" chatbot-api \"]}",
                List.of(), List.of()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hiddenFiles['" + d.getId() + "'][0]").value("chatbot-api"))
                .andExpect(jsonPath("$.hiddenFiles['" + d.getId() + "'].length()").value(1));
        assertThat(auditPairs()).contains("GROUP_SERVER_FILES_CHANGED D: oculta chatbot-api");
    }

    @Test
    void chaveForaDeServerIds() throws Exception {
        Server d = docker("D");
        send(post("/api/groups"), bodyFiles(List.of(), "{\"" + d.getId() + "\":[\"a\"]}", List.of(), List.of()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_SERVER_FILES"));
        assertThat(groups.count()).isZero();
    }

    @Test
    void restricaoEmTomcat() throws Exception {
        send(post("/api/groups"), bodyFiles(List.of(s1.getId()), "{\"" + s1.getId() + "\":[\"a\"]}",
                List.of(), List.of()))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("INVALID_SERVER_FILES"));
        assertThat(groups.count()).isZero();
    }

    @Test
    void listaVaziaNaoOcultaNada() throws Exception {
        Server d = docker("D");
        send(post("/api/groups"), bodyFiles(List.of(d.getId()), "{\"" + d.getId() + "\":[]}", List.of(), List.of()))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.hiddenFiles['" + d.getId() + "']").doesNotExist());
        assertThat(fileRows(d.getId())).isZero();
        assertThat(auditPairs()).noneMatch(a -> a.startsWith("GROUP_SERVER_FILES_CHANGED"));
    }

    @Test
    void trocarContainersAvisaMembros() throws Exception {
        Server d = docker("D");
        comPerfil("joao", dev);
        String key = "\"" + d.getId() + "\"";
        long id = createFiles(List.of(d.getId()), "{" + key + ":[\"a\",\"b\"]}", List.of(maria.getId()),
                List.of(dev.getId()));
        events.clear();
        audits.deleteAll();
        send(put("/api/groups/" + id), bodyFiles(List.of(d.getId()), "{" + key + ":[\"a\"]}",
                List.of(maria.getId()), List.of(dev.getId()))).andExpect(status().isOk());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao", "maria")));
        assertThat(auditPairs()).containsExactly("GROUP_SERVER_FILES_CHANGED D: oculta a");

        audits.deleteAll();
        send(put("/api/groups/" + id), bodyFiles(List.of(d.getId()), "{}", List.of(maria.getId()),
                List.of(dev.getId()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.hiddenFiles['" + d.getId() + "']").doesNotExist());
        assertThat(auditPairs()).containsExactly("GROUP_SERVER_FILES_CHANGED D: nenhum oculto");
    }

    @Test
    void removerServidorComRestricao() throws Exception {
        Server d = docker("D");
        long id = createFiles(List.of(d.getId(), s1.getId()), "{\"" + d.getId() + "\":[\"a\"]}",
                List.of(joao.getId()), List.of());
        assertThat(fileRows(d.getId())).isEqualTo(1);
        send(put("/api/groups/" + id), bodyFiles(List.of(s1.getId()), "{}", List.of(joao.getId()), List.of()))
                .andExpect(status().isOk());
        assertThat(fileRows(d.getId())).isZero();
        mvc.perform(get("/api/groups").session(admin)).andExpect(jsonPath("$[0].servers.length()").value(1));
    }

    @Test
    void excluirServidorComRestricao() throws Exception {
        Server d = docker("D");
        long id = createFiles(List.of(d.getId(), s1.getId()), "{\"" + d.getId() + "\":[\"a\"]}",
                List.of(joao.getId()), List.of());
        mvc.perform(Http.csrf(delete("/api/servers/" + d.getId())).session(admin))
                .andExpect(status().is2xxSuccessful());
        assertThat(fileRows(d.getId())).isZero();
        mvc.perform(get("/api/groups").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].servers.length()").value(1))
                .andExpect(jsonPath("$[0].servers[0].name").value("s1"));
        send(put("/api/groups/" + id), bodyFiles(List.of(s1.getId()), "{}", List.of(joao.getId()), List.of()))
                .andExpect(status().isOk());
    }

    @Test
    void nomeEmBrancoOuGrandeNosArquivos() throws Exception {
        Server d = docker("D");
        send(post("/api/groups"), bodyFiles(List.of(d.getId()), "{\"" + d.getId() + "\":[\"  \"]}",
                List.of(), List.of())).andExpect(status().isBadRequest());
        send(post("/api/groups"), bodyFiles(List.of(d.getId()), "{\"" + d.getId() + "\":[\"" + "x".repeat(101)
                + "\"]}", List.of(), List.of())).andExpect(status().isBadRequest());
        assertThat(groups.count()).isZero();
    }
}
