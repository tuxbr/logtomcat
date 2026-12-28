package br.isgh.logtomcat.user;

import static br.isgh.logtomcat.support.Http.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.support.Users;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
class TutorialControllerTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired PasswordEncoder encoder;

    private MockHttpSession admin;
    private MockHttpSession ana;

    @BeforeEach
    void seed() throws Exception {
        users.deleteAll();
        Users.admin(users, profiles, "admin", "senha123", encoder);
        Users.leitor(users, "ana", "senha123", encoder);
        admin = Http.login(mvc, "admin", "senha123");
        ana = Http.login(mvc, "ana", "senha123");
    }

    private ResultActions seen(MockHttpSession session) throws Exception {
        return mvc.perform(csrf(put("/api/tutorial/seen")).session(session));
    }

    private void expectSeen(MockHttpSession session, boolean value) throws Exception {
        mvc.perform(get("/api/auth/me").session(session)).andExpect(jsonPath("$.tutorialSeen").value(value));
    }

    @Test
    void usuarioComecaSemTerVisto() throws Exception {
        expectSeen(ana, false);
    }

    @Test
    void marcaSoOProprioUsuarioEPodeRepetir() throws Exception {
        seen(ana).andExpect(status().isNoContent());
        seen(ana).andExpect(status().isNoContent());
        expectSeen(ana, true);
        expectSeen(admin, false);
    }

    @Test
    void loginInformaQueJaViu() throws Exception {
        seen(ana);
        mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"ana\",\"password\":\"senha123\"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.tutorialSeen").value(true));
    }

    @Test
    void edicaoPeloAdministradorPreservaAMarca() throws Exception {
        seen(ana);
        long id = users.findByUsername("ana").orElseThrow().getId();
        mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"Ana Maria\"}")).andExpect(status().is2xxSuccessful());
        assertThat(users.findByUsername("ana").orElseThrow().isTutorialSeen()).isTrue();
    }

    @Test
    void exigeLoginECsrf() throws Exception {
        mvc.perform(csrf(put("/api/tutorial/seen"))).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/tutorial/seen").session(ana)).andExpect(status().isForbidden());
    }
}
