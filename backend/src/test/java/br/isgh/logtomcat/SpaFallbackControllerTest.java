package br.isgh.logtomcat;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.forwardedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class SpaFallbackControllerTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired PasswordEncoder encoder;

    MockHttpSession admin;

    @BeforeEach
    void seed() throws Exception {
        users.deleteAll();
        Users.admin(users, profiles, "admin", "senha123", encoder);
        admin = Http.login(mvc, "admin", "senha123");
    }

    @Test
    void rotaDoSpaServeIndex() throws Exception {
        mvc.perform(get("/admin/servidores")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/servidores/1/logs")).andExpect(forwardedUrl("/index.html"));
        mvc.perform(get("/login")).andExpect(forwardedUrl("/index.html"));
    }

    @Test
    void apiInexistenteContinua404() throws Exception {
        mvc.perform(get("/api/naoexiste").session(admin))
                .andExpect(status().isNotFound())
                .andExpect(forwardedUrl(null));
        mvc.perform(get("/api/naoexiste/outro").session(admin))
                .andExpect(status().isNotFound())
                .andExpect(forwardedUrl(null));
    }

    @Test
    void arquivoComExtensaoNaoCaiNoFallback() throws Exception {
        mvc.perform(get("/main-ABC123.js")).andExpect(forwardedUrl(null));
        mvc.perform(get("/assets/x/foo.css")).andExpect(forwardedUrl(null));
    }

    @Test
    void healthSemLogin() throws Exception {
        mvc.perform(get("/api/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }
}
