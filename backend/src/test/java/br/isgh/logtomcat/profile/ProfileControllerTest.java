package br.isgh.logtomcat.profile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.audit.AdminAuditEvent;
import br.isgh.logtomcat.audit.AdminAuditRepository;
import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.GroupAccessChangedEvent;
import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.user.AppUser;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
@RecordApplicationEvents
class ProfileControllerTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired AccessGroupRepository groups;
    @Autowired br.isgh.logtomcat.server.ServerRepository servers;
    @Autowired br.isgh.logtomcat.server.TokenCipher cipher;
    @Autowired AdminAuditRepository audits;
    @Autowired PasswordEncoder encoder;
    @Autowired ApplicationEvents events;

    MockHttpSession admin;
    MockHttpSession leitor;
    AppUser joao;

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
        admin = Http.login(mvc, "admin", "senha123");
        leitor = Http.login(mvc, "leitor", "senha123");
    }

    private ResultActions send(MockHttpServletRequestBuilder b, String json) throws Exception {
        return mvc.perform(Http.csrf(b).session(admin).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String body(String name, String description) {
        return "{\"name\":\"" + name + "\",\"description\":" + (description == null ? "null" : "\"" + description + "\"")
                + "}";
    }

    private long create(String name) throws Exception {
        String res = send(post("/api/profiles"), body(name, null)).andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return ((Number) com.jayway.jsonpath.JsonPath.read(res, "$.id")).longValue();
    }

    private List<AdminAuditEvent> audit() {
        return audits.findAll().stream().sorted(Comparator.comparing(AdminAuditEvent::getId)).toList();
    }

    private void give(String username, long profileId) {
        AppUser u = users.findWithProfilesByUsername(username).orElseThrow();
        u.getProfiles().add(profiles.findById(profileId).orElseThrow());
        users.save(u);
    }

    @Test
    void leitorNaoAcessaPerfis() throws Exception {
        mvc.perform(get("/api/profiles").session(leitor)).andExpect(status().isForbidden());
    }

    @Test
    void criaPerfilEAudita() throws Exception {
        send(post("/api/profiles"), body(" Dev ", "Time de dev")).andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Dev"))
                .andExpect(jsonPath("$.system").value(false))
                .andExpect(jsonPath("$.userCount").value(0));
        assertThat(audit()).singleElement().satisfies(e -> {
            assertThat(e.getAction()).isEqualTo("PROFILE_CREATED");
            assertThat(e.getActor()).isEqualTo("admin");
            assertThat(e.getTargetType()).isEqualTo("PROFILE");
            assertThat(e.getTargetName()).isEqualTo("Dev");
        });
    }

    @Test
    void listaOrdenadaComContagemDeUsuarios() throws Exception {
        long dev = create("Dev");
        give("joao", dev);
        give("leitor", dev);
        mvc.perform(get("/api/profiles").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Administrador"))
                .andExpect(jsonPath("$[0].system").value(true))
                .andExpect(jsonPath("$[0].userCount").value(1))
                .andExpect(jsonPath("$[1].name").value("Dev"))
                .andExpect(jsonPath("$[1].userCount").value(2));
    }

    @Test
    void nomeRepetidoIgnorandoCaixa() throws Exception {
        create("Dev");
        send(post("/api/profiles"), body("dev", null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("PROFILE_NAME_TAKEN"));
        long other = create("Ops");
        send(put("/api/profiles/" + other), body("DEV", null)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("PROFILE_NAME_TAKEN"));
    }

    @Test
    void naoRenomeiaNemExcluiAdministrador() throws Exception {
        long id = profiles.findBySystemProfileTrue().orElseThrow().getId();
        send(put("/api/profiles/" + id), body("Outro", null)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("SYSTEM_PROFILE"));
        mvc.perform(Http.csrf(delete("/api/profiles/" + id)).session(admin)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("SYSTEM_PROFILE"));
        send(put("/api/profiles/" + id), body("Administrador", "Nova descricao")).andExpect(status().isOk())
                .andExpect(jsonPath("$.description").value("Nova descricao"));
        assertThat(audit()).isEmpty();
    }

    @Test
    void perfilComNomeAdministradorNaoDaAdmin() throws Exception {
        long dev = create("Dev");
        give("joao", dev);
        send(put("/api/profiles/" + dev), body("ADMIN", null)).andExpect(status().isOk());
        MockHttpSession s = Http.login(mvc, "joao", "senha123");
        mvc.perform(post("/api/auth/login").cookie(new jakarta.servlet.http.Cookie("XSRF-TOKEN", "tok"))
                .header("X-XSRF-TOKEN", "tok").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"joao\",\"password\":\"senha123\"}"))
                .andExpect(jsonPath("$.role").value("LEITOR"));
        mvc.perform(get("/api/users").session(s)).andExpect(status().isForbidden());
    }

    @Test
    void perfilDeSistemaAceitaMesmoNomeComOutraCaixa() throws Exception {
        long id = profiles.findBySystemProfileTrue().orElseThrow().getId();
        send(put("/api/profiles/" + id), body(" administrador ", "Outra descricao")).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Administrador"))
                .andExpect(jsonPath("$.description").value("Outra descricao"));
        assertThat(profiles.findById(id).orElseThrow().getName()).isEqualTo("Administrador");
        assertThat(audit()).isEmpty();
    }

    @Test
    void mudarSoACaixaDePerfilComumRenomeiaEAudita() throws Exception {
        long id = create("dev");
        send(put("/api/profiles/" + id), body("Dev", null)).andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Dev"));
        assertThat(audit()).hasSize(2);
        AdminAuditEvent e = audit().get(1);
        assertThat(e.getAction()).isEqualTo("PROFILE_RENAMED");
        assertThat(e.getDetails()).isEqualTo("dev \u2192 Dev");
    }

    @Test
    void renomearGravaAntigoENovo() throws Exception {
        long dev = create("Dev");
        send(put("/api/profiles/" + dev), body("Desenvolvimento", null)).andExpect(status().isOk());
        assertThat(audit()).hasSize(2);
        AdminAuditEvent e = audit().get(1);
        assertThat(e.getAction()).isEqualTo("PROFILE_RENAMED");
        assertThat(e.getTargetName()).isEqualTo("Desenvolvimento");
        assertThat(e.getDetails()).isEqualTo("Dev \u2192 Desenvolvimento");
    }

    @Test
    void excluirPublicaEventoComMembros() throws Exception {
        long dev = create("Dev");
        give("joao", dev);
        events.clear();
        mvc.perform(Http.csrf(delete("/api/profiles/" + dev)).session(admin)).andExpect(status().isNoContent());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList())
                .containsExactly(new GroupAccessChangedEvent(Set.of("joao")));
        assertThat(profiles.findById(dev)).isEmpty();
        assertThat(users.findWithProfilesByUsername("joao").orElseThrow().getProfiles()).isEmpty();
        assertThat(audit().get(audit().size() - 1).getAction()).isEqualTo("PROFILE_DELETED");
    }

    @Test
    void excluirSemMembrosNaoPublicaEvento() throws Exception {
        long dev = create("Dev");
        events.clear();
        mvc.perform(Http.csrf(delete("/api/profiles/" + dev)).session(admin)).andExpect(status().isNoContent());
        assertThat(events.stream(GroupAccessChangedEvent.class).toList()).isEmpty();
    }

    @Test
    void excluirPerfilEmGrupoLimpaVinculo() throws Exception {
        var server = servers.save(new br.isgh.logtomcat.server.Server("s", "http://h:1", "9", cipher.encrypt("t")));
        long dev = create("Dev");
        long outro = create("Outro");
        var devProfile = profiles.findById(dev).orElseThrow();
        var outroProfile = profiles.findById(outro).orElseThrow();
        var group = br.isgh.logtomcat.support.Grants.profileGroup(groups, "g",
                Set.of(br.isgh.logtomcat.group.ServerAction.SEARCH), List.of(server), List.of(devProfile, outroProfile));

        mvc.perform(Http.csrf(delete("/api/profiles/" + dev)).session(admin)).andExpect(status().isNoContent());

        mvc.perform(get("/api/groups").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[0].id").value(group.getId()))
                .andExpect(jsonPath("$[0].profiles.length()").value(1))
                .andExpect(jsonPath("$[0].profiles[0].name").value("Outro"));
    }

    @Test
    void desativaEReativaPerfilComAuditoria() throws Exception {
        long dev = create("Dev");
        give("joao", dev);
        audits.deleteAll();
        send(put("/api/profiles/" + dev + "/active"), "{\"active\":false}").andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(false))
                .andExpect(jsonPath("$.userCount").value(1));
        send(put("/api/profiles/" + dev + "/active"), "{\"active\":false}").andExpect(status().isOk());
        mvc.perform(get("/api/profiles").session(admin))
                .andExpect(jsonPath("$[?(@.name=='Dev')].active").value(false));
        assertThat(users.findWithProfilesByUsername("joao").orElseThrow().getProfiles())
                .extracting(Profile::getName).containsExactly("Dev");
        send(put("/api/profiles/" + dev + "/active"), "{\"active\":true}").andExpect(status().isOk())
                .andExpect(jsonPath("$.active").value(true));
        assertThat(audit()).extracting(AdminAuditEvent::getAction)
                .containsExactly("PROFILE_DEACTIVATED", "PROFILE_ACTIVATED");
    }

    @Test
    void naoDesativaAdministrador() throws Exception {
        long id = profiles.findBySystemProfileTrue().orElseThrow().getId();
        send(put("/api/profiles/" + id + "/active"), "{\"active\":false}").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("SYSTEM_PROFILE"));
        assertThat(profiles.findById(id).orElseThrow().isActive()).isTrue();
    }

    @Test
    void ativacaoExigeCampoEPerfilExistente() throws Exception {
        long dev = create("Dev");
        send(put("/api/profiles/" + dev + "/active"), "{}").andExpect(status().isBadRequest());
        send(put("/api/profiles/999999/active"), "{\"active\":false}").andExpect(status().isNotFound());
        mvc.perform(Http.csrf(put("/api/profiles/" + dev + "/active")).session(leitor)
                .contentType(MediaType.APPLICATION_JSON).content("{\"active\":false}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void novoPerfilNasceAtivo() throws Exception {
        send(post("/api/profiles"), body("Dev", null)).andExpect(jsonPath("$.active").value(true));
    }
}
