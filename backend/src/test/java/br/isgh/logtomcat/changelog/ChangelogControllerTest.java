package br.isgh.logtomcat.changelog;

import static br.isgh.logtomcat.support.Http.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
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
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest(properties = "logsmonitor.changelog.location=classpath:changelog-test.json")
@AutoConfigureMockMvc
class ChangelogControllerTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired PasswordEncoder encoder;
    @Autowired ChangelogCatalog catalog;
    @Autowired ChangelogDates dates;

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

    private ResultActions dismiss(MockHttpSession session, int id) throws Exception {
        return mvc.perform(csrf(put("/api/changelog/dismissed")).session(session)
                .contentType(MediaType.APPLICATION_JSON).content("{\"id\":" + id + "}"));
    }

    @Test
    void semDispensaMarcaAsCincoMaisRecentes() throws Exception {
        mvc.perform(get("/api/changelog").session(ana)).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].id", contains(7, 6, 5, 4, 3, 2, 1)))
                .andExpect(jsonPath("$[?(@.pending == true)].id", contains(7, 6, 5, 4, 3)))
                .andExpect(jsonPath("$[0].date").value(dates.of(catalog.published().getFirst()).toString()))
                .andExpect(jsonPath("$[0].version").value("1.0.2"))
                .andExpect(jsonPath("$[1].version").isEmpty())
                .andExpect(jsonPath("$[0].items[0].type").value("NOVO"))
                .andExpect(jsonPath("$[0].items[0].text").value("item 7"))
                .andExpect(jsonPath("$[0].lastCommit").doesNotExist())
                .andExpect(jsonPath("$[0].draft").doesNotExist());
    }

    @Test
    void dispensaDeixaPendenteSoOMaisNovo() throws Exception {
        dismiss(ana, 5).andExpect(status().isNoContent());
        mvc.perform(get("/api/changelog").session(ana))
                .andExpect(jsonPath("$[?(@.pending == true)].id", contains(7, 6)));
    }

    @Test
    void dispensaNaoVoltaParaIdMenor() throws Exception {
        dismiss(ana, 7).andExpect(status().isNoContent());
        dismiss(ana, 3).andExpect(status().isNoContent());
        assertThat(users.findByUsername("ana").orElseThrow().getChangelogDismissedId()).isEqualTo(7);
    }

    @Test
    void dispensaValeSoParaOProprioUsuario() throws Exception {
        dismiss(ana, 7).andExpect(status().isNoContent());
        mvc.perform(get("/api/changelog").session(admin)).andExpect(jsonPath("$[0].pending").value(true));
    }

    @Test
    void recusaIdInexistenteERascunho() throws Exception {
        for (int id : new int[] {99, 8}) {
            dismiss(ana, id).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error").value("UNKNOWN_RELEASE"));
        }
    }

    @Test
    void exigeLoginECsrf() throws Exception {
        mvc.perform(get("/api/changelog")).andExpect(status().isUnauthorized());
        mvc.perform(csrf(put("/api/changelog/dismissed")).contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":7}")).andExpect(status().isUnauthorized());
        mvc.perform(put("/api/changelog/dismissed").session(ana).contentType(MediaType.APPLICATION_JSON)
                .content("{\"id\":7}")).andExpect(status().isForbidden());
    }
}
