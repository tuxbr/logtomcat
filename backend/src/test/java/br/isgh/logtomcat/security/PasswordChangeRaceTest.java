package br.isgh.logtomcat.security;

import static br.isgh.logtomcat.support.Http.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.user.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;

/** Uma acao do administrador no meio de uma troca de senha (durante o bcrypt) nao pode ser desfeita pela troca. */
@SpringBootTest
@AutoConfigureMockMvc
class PasswordChangeRaceTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired JdbcTemplate jdbc;
    @MockitoSpyBean PasswordEncoder encoder;

    @BeforeEach
    void seed() {
        users.deleteAll();
        Users.admin(users, profiles, "admin", "senha123", encoder);
        Users.leitor(users, "ana", "senha123", encoder);
    }

    /** Simula o administrador desativando o usuario enquanto a nova senha e codificada. */
    private void deactivateWhileEncoding(String rawPassword, String username) {
        doAnswer(inv -> {
            jdbc.update("update app_user set active = false where username = ?", username);
            return inv.callRealMethod();
        }).when(encoder).encode(argThat((CharSequence s) -> s != null && rawPassword.contentEquals(s)));
    }

    @Test
    void trocaPropriaNaoReativaUsuarioDesativadoNoMeio() throws Exception {
        MockHttpSession ana = Http.login(mvc, "ana", "senha123");
        deactivateWhileEncoding("outrasenha1", "ana");
        mvc.perform(csrf(post("/api/auth/password")).session(ana).contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"senha123\",\"newPassword\":\"outrasenha1\"}"));
        assertThat(users.findByUsername("ana").orElseThrow().isActive()).isFalse();
    }

    @Test
    void resetDoAdminNaoReativaUsuarioDesativadoNoMeio() throws Exception {
        MockHttpSession admin = Http.login(mvc, "admin", "senha123");
        Long id = users.findByUsername("ana").orElseThrow().getId();
        deactivateWhileEncoding("novasenha1", "ana");
        mvc.perform(csrf(post("/api/users/" + id + "/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"novasenha1\",\"mustChangePassword\":true}")).andExpect(status().isNoContent());
        var u = users.findByUsername("ana").orElseThrow();
        assertThat(u.isActive()).isFalse();
        assertThat(u.isMustChangePassword()).isTrue();
    }
}
