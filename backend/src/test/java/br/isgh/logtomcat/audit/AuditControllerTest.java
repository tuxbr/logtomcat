package br.isgh.logtomcat.audit;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.support.Http;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.UserRepository;
import java.time.LocalDateTime;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class AuditControllerTest {
    @Autowired MockMvc mvc;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired AuditRepository audits;
    @Autowired AdminAuditRepository adminAudits;
    @Autowired PasswordEncoder encoder;

    MockHttpSession admin;
    MockHttpSession leitor;

    @BeforeEach
    void seed() throws Exception {
        audits.deleteAll();
        adminAudits.deleteAll();
        users.deleteAll();
        Users.admin(users, profiles, "admin", "senha123", encoder);
        Users.leitor(users, "leitor", "senha123", encoder);
        admin = Http.login(mvc, "admin", "senha123");
        leitor = Http.login(mvc, "leitor", "senha123");
        LocalDateTime base = LocalDateTime.of(2026, 12, 18, 10, 0, 0);
        audits.save(new AuditEvent(base, "joao", 1L, "srv1", "catalina.out", "TAIL"));
        audits.save(new AuditEvent(base.plusMinutes(5), "maria", 1L, "srv1", null, "LIST"));
        audits.save(new AuditEvent(base.plusMinutes(10), "joao", 2L, "srv2", "catalina.2026-12-18.log", "DOWNLOAD"));
        audits.save(new AuditEvent(base.plusMinutes(10), "joao", 1L, "srv1", "catalina.out", "STREAM"));
    }

    @Test
    void filtraPorUsuarioEOrdenaDesc() throws Exception {
        mvc.perform(get("/api/audit").param("username", "joao").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.content.length()").value(3))
                // mesmo instante: desempata por id desc (STREAM foi gravado depois de DOWNLOAD)
                .andExpect(jsonPath("$.content[0].action").value("STREAM"))
                .andExpect(jsonPath("$.content[0].at").value("2026-12-18T10:10:00Z"))
                .andExpect(jsonPath("$.content[0].serverName").value("srv1"))
                .andExpect(jsonPath("$.content[0].file").value("catalina.out"))
                .andExpect(jsonPath("$.content[0].username").value("joao"))
                .andExpect(jsonPath("$.content[1].action").value("DOWNLOAD"))
                .andExpect(jsonPath("$.content[2].action").value("TAIL"));
    }

    @Test
    void semFiltroEPorServidor() throws Exception {
        mvc.perform(get("/api/audit").param("username", "").session(admin))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.content[3].action").value("TAIL"));
        mvc.perform(get("/api/audit").param("serverId", "2").session(admin))
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].serverName").value("srv2"));
    }

    @Test
    void paginaELimitaTamanho() throws Exception {
        mvc.perform(get("/api/audit").param("page", "1").param("size", "2").session(admin))
                .andExpect(jsonPath("$.totalElements").value(4))
                .andExpect(jsonPath("$.page").value(1))
                .andExpect(jsonPath("$.size").value(2))
                .andExpect(jsonPath("$.content.length()").value(2))
                .andExpect(jsonPath("$.content[0].action").value("LIST"));
        mvc.perform(get("/api/audit").param("size", "1000").session(admin))
                .andExpect(jsonPath("$.size").value(200));
        mvc.perform(get("/api/audit").param("size", "0").session(admin))
                .andExpect(jsonPath("$.size").value(1));
    }

    @Test
    void leitorRecebe403() throws Exception {
        mvc.perform(get("/api/audit").session(leitor)).andExpect(status().isForbidden());
    }

    @Test
    void auditoriaAdminPaginaEFiltraPorActor() throws Exception {
        LocalDateTime base = LocalDateTime.of(2026, 12, 18, 10, 0, 0);
        adminAudits.save(new AdminAuditEvent(base, "admin", "GROUP_CREATED", "GROUP", "Infra", null));
        adminAudits.save(new AdminAuditEvent(base.plusMinutes(1), "outro", "GROUP_DELETED", "GROUP", "Infra", null));
        adminAudits.save(new AdminAuditEvent(base.plusMinutes(2), "admin", "GROUP_USER_ADDED", "GROUP", "Infra", "joao"));

        mvc.perform(get("/api/audit/admin").param("actor", "admin").session(admin))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.page").value(0))
                .andExpect(jsonPath("$.size").value(50))
                .andExpect(jsonPath("$.content[0].action").value("GROUP_USER_ADDED"))
                .andExpect(jsonPath("$.content[0].at").value("2026-12-18T10:02:00Z"))
                .andExpect(jsonPath("$.content[0].details").value("joao"))
                .andExpect(jsonPath("$.content[0].targetType").value("GROUP"))
                .andExpect(jsonPath("$.content[1].action").value("GROUP_CREATED"));
        mvc.perform(get("/api/audit/admin").param("page", "1").param("size", "2").session(admin))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.content.length()").value(1));
        mvc.perform(get("/api/audit/admin").session(leitor)).andExpect(status().isForbidden());
    }
}
