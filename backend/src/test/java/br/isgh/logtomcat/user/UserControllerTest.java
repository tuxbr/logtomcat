package br.isgh.logtomcat.user;

import static br.isgh.logtomcat.support.Http.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.support.Users;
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
@org.junit.jupiter.api.extension.ExtendWith(org.springframework.boot.test.system.OutputCaptureExtension.class)
class UserControllerTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired PasswordEncoder encoder;

    Long adminId;
    Long adminProfileId;
    MockHttpSession admin;

    @BeforeEach
    void seed() throws Exception {
        users.deleteAll();
        adminId = Users.admin(users, profiles, "admin", "senha123", encoder).getId();
        adminProfileId = profiles.findBySystemProfileTrue().orElseThrow().getId();
        Users.leitor(users, "leitor", "senha123", encoder);
        admin = Http.login(mvc, "admin", "senha123");
    }

    private String create(String user, String pass, String profileIds) throws Exception {
        return mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"password\":\"" + pass + "\",\"profileIds\":[" + profileIds + "]}"))
                .andReturn().getResponse().getContentAsString();
    }

    @Test
    void leitorNaoAcessaUsuarios() throws Exception {
        MockHttpSession leitor = Http.login(mvc, "leitor", "senha123");
        mvc.perform(get("/api/users").session(leitor)).andExpect(status().isForbidden());
    }

    @Test
    void adminListaSemHash() throws Exception {
        mvc.perform(get("/api/users").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("assword"))));
    }

    @Test
    void adminCriaUsuario() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("novo"))
                .andExpect(jsonPath("$.admin").value(false))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("assword"))));
        assertThat(encoder.matches("12345678", users.findByUsername("novo").get().getPasswordHash())).isTrue();
    }

    @Test
    void usernameDuplicado409() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"leitor\",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("USERNAME_TAKEN"));
    }

    @Test
    void senhaCurta400() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"password\":\"1234567\",\"profileIds\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void usernameEmBrancoOuLongo400() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"  \",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + "a".repeat(101) + "\",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void adminNaoPodeDesativarASiMesmo() throws Exception {
        mvc.perform(csrf(put("/api/users/" + adminId)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("CANNOT_CHANGE_SELF"));
        assertThat(users.findById(adminId).get().isActive()).isTrue();
    }

    @Test
    void adminNaoPodeRemoverOProprioAdmin() throws Exception {
        mvc.perform(csrf(put("/api/users/" + adminId)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[],\"active\":true}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("CANNOT_CHANGE_SELF"));
    }

    @Test
    void criaUsuarioComPerfis() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"chefe\",\"password\":\"12345678\",\"profileIds\":[" + adminProfileId + "]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.admin").value(true))
                .andExpect(jsonPath("$.profiles[0].name").value("Administrador"));
    }

    @Test
    void perfilDesconhecido400() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"password\":\"12345678\",\"profileIds\":[999999]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("UNKNOWN_PROFILE"));
    }

    @Test
    void naoTiraAdministradorDeSiMesmo() throws Exception {
        mvc.perform(csrf(put("/api/users/" + adminId)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("CANNOT_CHANGE_SELF"));
    }

    @Test
    void adminAlteraOutroUsuario() throws Exception {
        Long id = users.findByUsername("leitor").get().getId();
        mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[" + adminProfileId + "],\"active\":false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.admin").value(true))
                .andExpect(jsonPath("$.active").value(false));
    }

    @Test
    void idInexistente404() throws Exception {
        mvc.perform(csrf(put("/api/users/99999")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isNotFound());
        mvc.perform(csrf(post("/api/users/99999/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"12345678\"}")).andExpect(status().isNotFound());
    }

    @Test
    void resetDeSenha() throws Exception {
        Long id = users.findByUsername("leitor").get().getId();
        mvc.perform(csrf(post("/api/users/" + id + "/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"curta\"}")).andExpect(status().isBadRequest());
        mvc.perform(csrf(post("/api/users/" + id + "/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"novasenha1\"}")).andExpect(status().isNoContent());
        assertThat(encoder.matches("novasenha1", users.findById(id).get().getPasswordHash())).isTrue();
    }

    @Test
    void senhaRejeitadaNaoVazaNoLogNemNaResposta(org.springframework.boot.test.system.CapturedOutput out) throws Exception {
        String resp = mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"password\":\"1234567\",\"profileIds\":[]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION"))
                .andExpect(jsonPath("$.fields[0]").value("password"))
                .andReturn().getResponse().getContentAsString();
        assertThat(resp).doesNotContain("1234567");
        assertThat(out.getAll()).doesNotContain("1234567");
    }

    @Test
    void usuarioDesativadoPerdeAcessoImediatamente() throws Exception {
        MockHttpSession leitor = Http.login(mvc, "leitor", "senha123");
        mvc.perform(get("/api/auth/me").session(leitor)).andExpect(status().isOk());
        Long id = users.findByUsername("leitor").get().getId();
        mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").session(leitor)).andExpect(status().isUnauthorized());
    }

    @Test
    void usuarioRebaixadoPerdeAcessoImediatamente() throws Exception {
        Users.admin(users, profiles, "outro", "senha123", encoder);
        MockHttpSession outro = Http.login(mvc, "outro", "senha123");
        mvc.perform(get("/api/users").session(outro)).andExpect(status().isOk());
        Long id = users.findByUsername("outro").get().getId();
        mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[]}")).andExpect(status().isOk());
        mvc.perform(get("/api/users").session(outro)).andExpect(status().isUnauthorized());
    }

    @Test
    void usernameEhAparado() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"  fulano \",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.username").value("fulano"));
    }
}
