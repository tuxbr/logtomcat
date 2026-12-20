package br.isgh.logtomcat.security;

import static br.isgh.logtomcat.support.Http.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserAccessChangedEvent;
import br.isgh.logtomcat.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
@ExtendWith(OutputCaptureExtension.class)
@RecordApplicationEvents
class PasswordChangeTest {
    @Autowired ApplicationEvents events;
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired PasswordEncoder encoder;

    @BeforeEach
    void seed() {
        users.deleteAll();
        Users.admin(users, profiles, "admin", "senha123", encoder);
        AppUser ana = new AppUser("ana", "ana", encoder.encode("senha123"));
        ana.setMustChangePassword(true);
        users.save(ana);
    }

    private ResultActions change(MockHttpSession session, String current, String next) throws Exception {
        var req = csrf(post("/api/auth/password")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next + "\"}");
        return mvc.perform(session == null ? req : req.session(session));
    }

    private void mark(String username, boolean value) {
        AppUser u = users.findByUsername(username).orElseThrow();
        u.setMustChangePassword(value);
        users.save(u);
    }

    @Test
    void loginDeMarcadoInformaFlag() throws Exception {
        mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"ana\",\"password\":\"senha123\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(true));
        mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"admin\",\"password\":\"senha123\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.mustChangePassword").value(false));
    }

    @Test
    void marcadoSoAlcancaMeLogoutETroca() throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        mvc.perform(get("/api/auth/me").session(ana)).andExpect(status().isOk());
        mvc.perform(get("/api/servers").session(ana)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PASSWORD_CHANGE_REQUIRED"));
    }

    @Test
    void trocaOkLimpaMarcaELibera() throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        change(ana, "senha123", "outrasenha1").andExpect(status().isNoContent());
        AppUser u = users.findByUsername("ana").orElseThrow();
        assertThat(encoder.matches("outrasenha1", u.getPasswordHash())).isTrue();
        assertThat(u.isMustChangePassword()).isFalse();
        mvc.perform(get("/api/servers").session(ana)).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").session(ana)).andExpect(jsonPath("$.mustChangePassword").value(false));
    }

    @Test
    void trocaVoluntariaDeNaoMarcado() throws Exception {
        MockHttpSession admin = Http.login(mvc, "admin", "senha123");
        change(admin, "senha123", "outrasenha1").andExpect(status().isNoContent());
        assertThat(encoder.matches("outrasenha1", users.findByUsername("admin").orElseThrow().getPasswordHash())).isTrue();
    }

    @Test
    void trocaFechaStreamsDoUsuario() throws Exception {
        MockHttpSession admin = Http.login(mvc, "admin", "senha123");
        change(admin, "senha123", "outrasenha1").andExpect(status().isNoContent());
        assertThat(events.stream(UserAccessChangedEvent.class).map(UserAccessChangedEvent::username))
                .containsExactly("admin");
    }

    @Test
    void marcadoPodeSair() throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        mvc.perform(csrf(post("/api/auth/logout")).session(ana)).andExpect(status().isNoContent());
    }

    @Test
    void senhaAtualErrada400() throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        String before = users.findByUsername("ana").orElseThrow().getPasswordHash();
        change(ana, "errada99", "outrasenha1").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_CURRENT_PASSWORD"));
        AppUser u = users.findByUsername("ana").orElseThrow();
        assertThat(u.getPasswordHash()).isEqualTo(before);
        assertThat(u.isMustChangePassword()).isTrue();
    }

    @Test
    void senhaIgualAAtual400() throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        change(ana, "senha123", "senha123").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("SAME_PASSWORD"));
    }

    @Test
    void naoLogadoNaoTroca() throws Exception {
        change(null, "senha123", "outrasenha1").andExpect(status().isUnauthorized());
    }

    @Test
    void marcadoComSessaoAbertaPassaASerBarrado() throws Exception {
        MockHttpSession admin = Http.login(mvc, "admin", "senha123");
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isOk());
        mark("admin", true);
        mvc.perform(get("/api/servers").session(admin)).andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("PASSWORD_CHANGE_REQUIRED"));
        mvc.perform(get("/api/auth/me").session(admin)).andExpect(status().isOk());
    }

    @Test
    void bloqueioNaoAtingeForaDaApi() throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        int spa = mvc.perform(get("/trocar-senha").session(ana)).andReturn().getResponse().getStatus();
        int root = mvc.perform(get("/").session(ana)).andReturn().getResponse().getStatus();
        assertThat(spa).isNotEqualTo(403);
        assertThat(root).isNotEqualTo(403);
    }

    @Test
    void inativoMarcadoContinua401() throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        AppUser u = users.findByUsername("ana").orElseThrow();
        u.setActive(false);
        users.save(u);
        mvc.perform(get("/api/auth/me").session(ana)).andExpect(status().isUnauthorized());
    }

    @Test
    void novaSenhaCurtaNaoVaza(CapturedOutput out) throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        String resp = change(ana, "senha123", "curta12").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION"))
                .andExpect(jsonPath("$.fields[0]").value("newPassword"))
                .andReturn().getResponse().getContentAsString();
        assertThat(resp).doesNotContain("curta12");
        assertThat(out.getAll()).doesNotContain("curta12");
    }
}
