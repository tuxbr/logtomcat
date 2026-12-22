package br.isgh.logtomcat.user;

import static br.isgh.logtomcat.support.Http.csrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import br.isgh.logtomcat.audit.AdminAuditEvent;
import br.isgh.logtomcat.audit.AdminAuditRepository;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.profile.ProfileRepository;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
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
    @Autowired UserService userService;
    @Autowired AdminAuditRepository adminAudit;

    Long adminId;
    Long adminProfileId;
    MockHttpSession admin;

    @BeforeEach
    void seed() throws Exception {
        adminAudit.deleteAll();
        users.deleteAll();
        profiles.findAll().stream().filter(p -> !p.isSystemProfile()).forEach(profiles::delete);
        adminId = Users.admin(users, profiles, "admin", "senha123", encoder).getId();
        adminProfileId = profiles.findBySystemProfileTrue().orElseThrow().getId();
        Users.leitor(users, "leitor", "senha123", encoder);
        admin = Http.login(mvc, "admin", "senha123");
    }

    private String create(String user, String pass, String profileIds) throws Exception {
        return mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + user + "\",\"fullName\":\"Nome\",\"password\":\"" + pass + "\",\"profileIds\":[" + profileIds + "]}"))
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
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("passwordHash"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("$2"))));
    }

    @Test
    void adminCriaUsuario() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"fullName\":\"Nome\",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.username").value("novo"))
                .andExpect(jsonPath("$.admin").value(false))
                .andExpect(jsonPath("$.active").value(true))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("passwordHash"))))
                .andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("$2"))));
        assertThat(encoder.matches("12345678", users.findByUsername("novo").get().getPasswordHash())).isTrue();
    }

    @Test
    void usernameDuplicado409() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"leitor\",\"fullName\":\"Nome\",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("USERNAME_TAKEN"));
    }

    @Test
    void senhaCurta400() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"fullName\":\"Nome\",\"password\":\"1234567\",\"profileIds\":[]}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void usernameEmBrancoOuLongo400() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"  \",\"fullName\":\"Nome\",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + "a".repeat(101) + "\",\"fullName\":\"Nome\",\"password\":\"12345678\",\"profileIds\":[]}"))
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
                .content("{\"username\":\"chefe\",\"fullName\":\"Nome\",\"password\":\"12345678\",\"profileIds\":[" + adminProfileId + "]}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.admin").value(true))
                .andExpect(jsonPath("$.profiles[0].name").value("Administrador"));
    }

    @Test
    void perfilDesconhecido400() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"fullName\":\"Nome\",\"password\":\"12345678\",\"profileIds\":[999999]}"))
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
    void adminExcluiOutroUsuario() throws Exception {
        Long id = users.findByUsername("leitor").get().getId();
        mvc.perform(csrf(delete("/api/users/" + id)).session(admin)).andExpect(status().isNoContent());
        assertThat(users.findById(id)).isEmpty();
        assertThat(adminAudit.findAll().stream().filter(e -> e.getAction().equals("USER_DELETED"))
                .map(AdminAuditEvent::getTargetName)).containsExactly("leitor");
    }

    @Test
    void adminNaoPodeExcluirASiMesmo() throws Exception {
        mvc.perform(csrf(delete("/api/users/" + adminId)).session(admin))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("CANNOT_CHANGE_SELF"));
        assertThat(users.findById(adminId)).isPresent();
    }

    @Test
    void exclusaoRecusadaParaAdminInicial() throws Exception {
        Long ini = Users.initialAdmin(users, profiles, "inicial", "senha123", encoder).getId();
        mvc.perform(csrf(delete("/api/users/" + ini)).session(admin))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("INITIAL_ADMIN"));
    }

    @Test
    void exclusaoDeIdInexistente404() throws Exception {
        mvc.perform(csrf(delete("/api/users/99999")).session(admin)).andExpect(status().isNotFound());
    }

    @Test
    void usuarioExcluidoPerdeASessao() throws Exception {
        Long id = users.findByUsername("leitor").get().getId();
        MockHttpSession leitor = Http.login(mvc, "leitor", "senha123");
        mvc.perform(csrf(delete("/api/users/" + id)).session(admin)).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").session(leitor)).andExpect(status().isUnauthorized());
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
                .content("{\"username\":\"novo\",\"fullName\":\"Nome\",\"password\":\"1234567\",\"profileIds\":[]}"))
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
                .content("{\"username\":\"  fulano \",\"fullName\":\"Nome\",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.username").value("fulano"));
    }

    @Test
    void criaComNomeAparadoEListaONome() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"fulano\",\"fullName\":\"  Fulano de Tal \",\"password\":\"12345678\",\"profileIds\":[]}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.fullName").value("Fulano de Tal"));
        mvc.perform(get("/api/users").session(admin))
                .andExpect(jsonPath("$[?(@.username=='fulano')].fullName").value("Fulano de Tal"));
    }

    @Test
    void nomeObrigatorioENoMaximo150() throws Exception {
        for (String nome : List.of("", "\"fullName\":\"  \",", "\"fullName\":\"" + "x".repeat(151) + "\",")) {
            mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                    .content("{\"username\":\"fulano\"," + nome + "\"password\":\"12345678\",\"profileIds\":[]}"))
                    .andExpect(status().isBadRequest());
        }
        assertThat(users.findByUsername("fulano")).isEmpty();
    }

    @Test
    void alteraONomeComAuditoria() throws Exception {
        Long id = users.findByUsername("leitor").get().getId();
        mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\" Leitor Silva \"}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("Leitor Silva"));
        // sem fullName no corpo, o nome fica
        mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":true}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.fullName").value("Leitor Silva"));
        // em branco nao apaga
        mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"fullName\":\"  \"}"))
                .andExpect(status().isBadRequest());
        assertThat(adminAudit.findAll().stream().filter(e -> e.getAction().equals("USER_RENAMED"))
                .map(AdminAuditEvent::getDetails).toList())
                .containsExactly("leitor \u2192 Leitor Silva");
    }

    private static String codeOf(Throwable t) {
        while (t instanceof java.util.concurrent.ExecutionException && t.getCause() != null) {
            t = t.getCause();
        }
        return t instanceof UserException e ? e.code() : t.toString();
    }

    @Test
    void desativarOutroAdminComDoisAtivosFunciona() throws Exception {
        Long b = Users.admin(users, profiles, "b", "senha123", encoder).getId();
        mvc.perform(csrf(put("/api/users/" + b)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":false}")).andExpect(status().isOk());
    }

    @Test
    void ultimoAdminAtivoNaoPerdePerfilNemEhDesativado() throws Exception {
        Long b = Users.admin(users, profiles, "b", "senha123", encoder).getId();
        users.findById(b).ifPresent(u -> { u.setActive(false); users.save(u); });
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                userService.update(adminId, new UserController.UpdateRequest(Set.of(), null, null), "sistema"))
                .isInstanceOf(UserException.class).extracting(e -> ((UserException) e).code()).isEqualTo("LAST_ADMIN");
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                userService.update(adminId, new UserController.UpdateRequest(null, false, null), "sistema"))
                .isInstanceOf(UserException.class).extracting(e -> ((UserException) e).code()).isEqualTo("LAST_ADMIN");
        mvc.perform(csrf(put("/api/users/" + adminId)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"active\":true}")).andExpect(status().isOk());
    }

    // O H2 nao reproduz o comportamento de snapshot do PostgreSQL; o que serializa as duas chamadas e o mutex na
    // linha do perfil de sistema (ProfileRepository.lockSystemProfile).
    @Test
    void doisAdminsRemovendoUmAoOutroMantemUm() throws Exception {
        users.deleteAll();
        Long a = Users.admin(users, profiles, "a", "senha123", encoder).getId();
        Long b = Users.admin(users, profiles, "b", "senha123", encoder).getId();
        CountDownLatch gate = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                gate.await();
                return userService.update(b, new UserController.UpdateRequest(Set.of(), null, null), "a");
            });
            Future<?> f2 = pool.submit(() -> {
                gate.await();
                return userService.update(a, new UserController.UpdateRequest(Set.of(), null, null), "b");
            });
            gate.countDown();
            List<String> results = new java.util.ArrayList<>();
            for (Future<?> f : List.of(f1, f2)) {
                try {
                    f.get(30, java.util.concurrent.TimeUnit.SECONDS);
                    results.add("OK");
                } catch (java.util.concurrent.ExecutionException e) {
                    results.add(codeOf(e));
                }
            }
            assertThat(results).containsExactlyInAnyOrder("OK", "LAST_ADMIN");
        } finally {
            pool.shutdownNow();
        }
        assertThat(users.findAll().stream().filter(u -> u.isActive() && u.isAdmin()).count()).isEqualTo(1);
    }

    @Test
    void mudancaDePerfisAudita() throws Exception {
        Profile dev = profiles.save(new Profile("Dev", null));
        Profile teste = profiles.save(new Profile("Teste", null));
        Long id = users.findByUsername("leitor").get().getId();
        userService.update(id, new UserController.UpdateRequest(Set.of(teste.getId()), null, null), "admin");
        long before = adminAudit.count();
        userService.update(id, new UserController.UpdateRequest(Set.of(dev.getId()), null, null), "admin");
        List<AdminAuditEvent> all = adminAudit.findAll().stream().sorted(java.util.Comparator.comparing(AdminAuditEvent::getId)).toList();
        List<AdminAuditEvent> last = all.subList((int) before, all.size());
        assertThat(last).extracting(AdminAuditEvent::getAction, AdminAuditEvent::getTargetType,
                AdminAuditEvent::getTargetName, AdminAuditEvent::getDetails, AdminAuditEvent::getActor)
                .containsExactlyInAnyOrder(
                        org.assertj.core.groups.Tuple.tuple("USER_PROFILE_ADDED", "USER", "leitor", "Dev", "admin"),
                        org.assertj.core.groups.Tuple.tuple("USER_PROFILE_REMOVED", "USER", "leitor", "Teste", "admin"));
    }

    @Test
    void criacaoAuditaUmPorPerfil() throws Exception {
        long before = adminAudit.count();
        create("novo", "12345678", String.valueOf(adminProfileId));
        assertThat(adminAudit.count() - before).isEqualTo(1);
    }

    @Test
    void profileIdsNuloNaLista400() throws Exception {
        Long id = users.findByUsername("leitor").get().getId();
        mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[null]}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("VALIDATION"));
    }

    private Long inicial() {
        return Users.initialAdmin(users, profiles, "inicial", "senha123", encoder).getId();
    }

    private org.springframework.test.web.servlet.ResultActions putUser(Long id, String json) throws Exception {
        return mvc.perform(csrf(put("/api/users/" + id)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content(json));
    }

    @Test
    void tirarAdministradorDoInicialDaInitialAdmin() throws Exception {
        Long id = inicial();
        putUser(id, "{\"profileIds\":[]}").andExpect(status().isConflict())
                .andExpect(content().json("{\"error\":\"INITIAL_ADMIN\"}"));
        assertThat(users.findWithProfilesById(id).orElseThrow().isAdmin()).isTrue();
    }

    @Test
    void desativarInicialDaInitialAdmin() throws Exception {
        Long id = inicial();
        putUser(id, "{\"active\":false}").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INITIAL_ADMIN"));
        assertThat(users.findById(id).orElseThrow().isActive()).isTrue();
    }

    @Test
    void inicialPodeGanharEPerderOutrosPerfis() throws Exception {
        Long id = inicial();
        Long dev = profiles.save(new Profile("Dev", null)).getId();
        putUser(id, "{\"profileIds\":[" + adminProfileId + "," + dev + "]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(2));
        putUser(id, "{\"profileIds\":[" + adminProfileId + "]}").andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(1));
    }

    @Test
    void senhaDoInicialPodeSerRedefinida() throws Exception {
        Long id = inicial();
        mvc.perform(csrf(post("/api/users/" + id + "/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"novasenha1\"}")).andExpect(status().isNoContent());
        assertThat(encoder.matches("novasenha1", users.findById(id).orElseThrow().getPasswordHash())).isTrue();
    }

    @Test
    void listaMostraInitialAdmin() throws Exception {
        inicial();
        mvc.perform(get("/api/users").session(admin)).andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.username=='inicial')].initialAdmin").value(true))
                .andExpect(jsonPath("$[?(@.username=='admin')].initialAdmin").value(false));
    }

    @Test
    void criaUsuarioComTrocaObrigatoria() throws Exception {
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"fullName\":\"Nome\",\"password\":\"senha1234\",\"profileIds\":[],\"mustChangePassword\":true}"))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.mustChangePassword").value(true));
        assertThat(users.findByUsername("novo").get().isMustChangePassword()).isTrue();
    }

    @Test
    void criacaoSemCampoNaoObrigaTroca() throws Exception {
        create("novo", "senha1234", "");
        assertThat(users.findByUsername("novo").get().isMustChangePassword()).isFalse();
    }

    @Test
    void resetComMarcaObrigaTroca() throws Exception {
        Long id = users.findByUsername("leitor").get().getId();
        mvc.perform(csrf(post("/api/users/" + id + "/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"novasenha1\",\"mustChangePassword\":true}")).andExpect(status().isNoContent());
        assertThat(users.findById(id).get().isMustChangePassword()).isTrue();
    }

    @Test
    void resetSemMarcaLimpaMarcaAnterior() throws Exception {
        AppUser l = users.findByUsername("leitor").get();
        l.setMustChangePassword(true);
        users.save(l);
        mvc.perform(csrf(post("/api/users/" + l.getId() + "/password")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"novasenha1\"}")).andExpect(status().isNoContent());
        assertThat(users.findById(l.getId()).get().isMustChangePassword()).isFalse();
    }

    @Test
    void listaMostraMustChangePassword() throws Exception {
        mvc.perform(get("/api/users").session(admin))
                .andExpect(jsonPath("$[?(@.username=='leitor')].mustChangePassword").value(false));
    }

    private long inactiveProfile(String name) {
        Profile p = new Profile(name, null);
        p.setActive(false);
        return profiles.save(p).getId();
    }

    @Test
    void perfilInativoNaoRecebeNovoUsuarioNaCriacao() throws Exception {
        long dev = inactiveProfile("Dev");
        mvc.perform(csrf(post("/api/users")).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"novo\",\"fullName\":\"Nome\",\"password\":\"12345678\",\"profileIds\":[" + dev + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INACTIVE_PROFILE"));
        assertThat(users.findByUsername("novo")).isEmpty();
    }

    @Test
    void perfilInativoNaoRecebeUsuarioExistente() throws Exception {
        long dev = inactiveProfile("Dev");
        Long leitorId = users.findByUsername("leitor").orElseThrow().getId();
        mvc.perform(csrf(put("/api/users/" + leitorId)).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[" + dev + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INACTIVE_PROFILE"));
        assertThat(users.findWithProfilesById(leitorId).orElseThrow().getProfiles()).isEmpty();
    }

    @Test
    void quemJaTemPerfilInativoContinuaComEleNasEdicoes() throws Exception {
        Profile dev = profiles.save(new Profile("Dev", null));
        Profile ops = profiles.save(new Profile("Ops", null));
        AppUser leitor = users.findWithProfilesByUsername("leitor").orElseThrow();
        leitor.getProfiles().add(dev);
        users.save(leitor);
        dev.setActive(false);
        profiles.save(dev);
        mvc.perform(csrf(put("/api/users/" + leitor.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[" + dev.getId() + "," + ops.getId() + "]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profiles.length()").value(2));
        mvc.perform(csrf(put("/api/users/" + leitor.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[]}"))
                .andExpect(status().isOk());
        mvc.perform(csrf(put("/api/users/" + leitor.getId())).session(admin).contentType(MediaType.APPLICATION_JSON)
                .content("{\"profileIds\":[" + dev.getId() + "]}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INACTIVE_PROFILE"));
    }
}
