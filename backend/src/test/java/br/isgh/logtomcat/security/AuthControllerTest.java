package br.isgh.logtomcat.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.Role;
import br.isgh.logtomcat.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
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
    @Autowired PasswordEncoder encoder;

    @BeforeEach
    void seed() {
        users.deleteAll();
        users.save(new AppUser("admin", encoder.encode("senha"), Role.ADMIN));
        AppUser inativo = new AppUser("inativo", encoder.encode("senha"), Role.LEITOR);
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
        users.save(new AppUser("leitor", encoder.encode("senha"), Role.LEITOR));
        MockHttpSession session = (MockHttpSession) mvc.perform(login("leitor", "senha"))
                .andExpect(status().isOk()).andReturn().getRequest().getSession(false);
        mvc.perform(get("/api/users").session(session)).andExpect(status().isForbidden());
    }

    @Test
    void bootstrapCriaAdminSoQuandoVazio() throws Exception {
        users.deleteAll();
        new AdminBootstrap(users, encoder, "novo", "pw").run(null);
        assertThat(users.findByUsername("novo")).isPresent();
        assertThat(users.findByUsername("novo").get().getRole()).isEqualTo(Role.ADMIN);

        new AdminBootstrap(users, encoder, "outro", "pw").run(null);
        assertThat(users.findByUsername("outro")).isEmpty();
        assertThat(users.count()).isEqualTo(1);

        users.deleteAll();
        new AdminBootstrap(users, encoder, "", "").run(null);
        assertThat(users.count()).isZero();
    }
}
