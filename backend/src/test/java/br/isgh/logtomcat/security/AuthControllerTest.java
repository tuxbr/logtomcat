package br.isgh.logtomcat.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class AuthControllerTest {
    // Nao usa o post-processor csrf(): ele troca o repositorio do CsrfFilter compartilhado entre os testes.
    private static final jakarta.servlet.http.Cookie XSRF = new jakarta.servlet.http.Cookie("XSRF-TOKEN", "tok");

    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired PasswordEncoder encoder;

    @BeforeEach
    void seed() {
        users.deleteAll();
        Users.admin(users, profiles, "admin", "senha", encoder);
        AppUser inativo = new AppUser("inativo", "inativo", encoder.encode("senha"));
        inativo.setActive(false);
        users.save(inativo);
    }

    private MockHttpServletRequestBuilder login(String user, String pass) {
        return post("/api/auth/login").cookie(XSRF).header("X-XSRF-TOKEN", "tok").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\"}");
    }

    @Test
    void loginOk() throws Exception {
        mvc.perform(login("admin", "senha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.role").value("ADMIN"));
    }

    @Test
    void loginDeAdminPorPerfilDevolveRoleAdmin() throws Exception {
        mvc.perform(login("admin", "senha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("ADMIN"))
                .andExpect(jsonPath("$.profiles.length()").value(1))
                .andExpect(jsonPath("$.profiles[0]").value("Administrador"));
    }

    @Test
    void loginSemPerfilDevolveRoleLeitor() throws Exception {
        Users.leitor(users, "leitor", "senha", encoder);
        mvc.perform(login("leitor", "senha"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("LEITOR"))
                .andExpect(jsonPath("$.profiles.length()").value(0));
    }

    @Test
    void perderPerfilAdministradorDerrubaSessao() throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(login("admin", "senha"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isOk());
        AppUser u = users.findWithProfilesByUsername("admin").orElseThrow();
        u.getProfiles().clear();
        users.save(u);
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void loginRotacionaTokenCsrf() throws Exception {
        String setCookie = mvc.perform(login("admin", "senha")).andExpect(status().isOk())
                .andReturn().getResponse().getHeaders("Set-Cookie").stream()
                .filter(c -> c.startsWith("XSRF-TOKEN=")).findFirst().orElse(null);
        assertThat(setCookie).isNotNull();
        assertThat(setCookie).doesNotStartWith("XSRF-TOKEN=tok;");
        assertThat(setCookie.substring("XSRF-TOKEN=".length(), setCookie.indexOf(';'))).isNotEqualTo("tok").isNotEmpty();
    }

    @Test
    void loginSenhaErrada() throws Exception {
        mvc.perform(login("admin", "errada"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"));
    }

    @Test
    void loginUsuarioInativo() throws Exception {
        mvc.perform(login("inativo", "senha"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").value("INVALID_CREDENTIALS"));
    }

    @Test
    void loginUsuarioInexistente() throws Exception {
        mvc.perform(login("ninguem", "senha")).andExpect(status().isUnauthorized());
    }

    @Test
    void loginCorpoVazioDa400() throws Exception {
        mvc.perform(login("", "")).andExpect(status().isBadRequest());
    }

    @Test
    void loginSemCsrfDa403() throws Exception {
        mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"admin\",\"password\":\"senha\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void meSemSessao() throws Exception {
        mvc.perform(get("/api/auth/me"))
                .andExpect(status().isUnauthorized())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl(null));
    }

    @Test
    void meComSessao() throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(login("admin", "senha"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        assertThat(session).isNotNull();
        mvc.perform(get("/api/auth/me").session(session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.username").value("admin"))
                .andExpect(jsonPath("$.role").value("ADMIN"));
    }

    @Test
    void getMeEmiteCookieXsrf() throws Exception {
        mvc.perform(get("/api/auth/me"))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.startsWith("XSRF-TOKEN=")))
                .andExpect(header().string("Set-Cookie", org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("HttpOnly"))));
    }

    @Test
    void postSemCsrfDa403() throws Exception {
        mvc.perform(post("/api/auth/logout")).andExpect(status().isForbidden());
    }

    @Test
    void logoutInvalidaSessao() throws Exception {
        MockHttpSession session = (MockHttpSession) mvc.perform(login("admin", "senha"))
                .andReturn().getRequest().getSession(false);
        mvc.perform(post("/api/auth/logout").cookie(XSRF).header("X-XSRF-TOKEN", "tok").session(session)).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void rotaAdminNegadaParaLeitor() throws Exception {
        Users.leitor(users, "leitor", "senha", encoder);
        MockHttpSession session = (MockHttpSession) mvc.perform(login("leitor", "senha"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        mvc.perform(get("/api/users").session(session)).andExpect(status().isForbidden());
    }

    @Test
    void bootstrapCriaAdminSoQuandoVazio() throws Exception {
        users.deleteAll();
        new AdminBootstrap(users, profiles, encoder, "novo", "pw").run(null);
        assertThat(users.findByUsername("novo")).isPresent();
        assertThat(users.findWithProfilesByUsername("novo").get().isAdmin()).isTrue();

        new AdminBootstrap(users, profiles, encoder, "outro", "pw").run(null);
        assertThat(users.findByUsername("outro")).isEmpty();
        assertThat(users.count()).isEqualTo(1);

        users.deleteAll();
        new AdminBootstrap(users, profiles, encoder, "", "").run(null);
        assertThat(users.count()).isZero();
    }
}
