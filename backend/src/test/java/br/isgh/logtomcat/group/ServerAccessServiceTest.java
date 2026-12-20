package br.isgh.logtomcat.group;

import static br.isgh.logtomcat.support.Grants.grant;
import static br.isgh.logtomcat.support.Grants.profileGroup;
import static br.isgh.logtomcat.support.Grants.hide;
import static org.assertj.core.api.Assertions.assertThat;

import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.server.TokenCipher;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.support.Users;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.UserRepository;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.crypto.password.PasswordEncoder;

@SpringBootTest
class ServerAccessServiceTest {
    @Autowired ServerAccessService service;
    @Autowired AccessGroupRepository groups;
    @Autowired ServerRepository servers;
    @Autowired UserRepository users;
    @Autowired ProfileRepository profiles;
    @Autowired jakarta.persistence.EntityManagerFactory emf;
    @Autowired TokenCipher cipher;
    @Autowired PasswordEncoder encoder;

    Server s1;
    Server s2;
    AppUser leitor;

    @BeforeEach
    void seed() {
        groups.deleteAll();
        servers.deleteAll();
        users.deleteAll();
        profiles.findAll().stream().filter(p -> !p.isSystemProfile()).forEach(profiles::delete);
        Users.admin(users, profiles, "admin", "senha123", encoder);
        leitor = Users.leitor(users, "leitor", "senha123", encoder);
        s1 = servers.save(new Server("s1", "http://s1", "9", cipher.encrypt("tok")));
        s2 = servers.save(new Server("s2", "http://s2", "9", cipher.encrypt("tok")));
    }

    @Test
    void adminVeTudoSemGrupo() {
        assertThat(service.forUser("admin").on(s1.getId())).isEqualTo(ServerAction.ALL);
    }

    @Test
    void leitorSemGrupoNaoVeNada() {
        UserAccess access = service.forUser("leitor");
        assertThat(access.grants()).isEmpty();
        assertThat(access.canSee(s1.getId())).isFalse();
    }

    @Test
    void leitorNumGrupoVeServidoresComVIEWMaisAcoes() {
        grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor));
        UserAccess access = service.forUser("leitor");
        assertThat(access.on(s1.getId())).isEqualTo(EnumSet.of(ServerAction.VIEW, ServerAction.SEARCH));
        assertThat(access.canSee(s2.getId())).isFalse();
    }

    @Test
    void doisGruposSomamAcoesNoMesmoServidor() {
        grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor));
        grant(groups, "g2", Set.of(ServerAction.DOWNLOAD), List.of(s1), List.of(leitor));
        assertThat(service.forUser("leitor").on(s1.getId()))
                .isEqualTo(EnumSet.of(ServerAction.VIEW, ServerAction.SEARCH, ServerAction.DOWNLOAD));
    }

    @Test
    void servidorForaDeGrupoSoAdminVe() {
        grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor));
        assertThat(service.forUser("leitor").canSee(s2.getId())).isFalse();
        assertThat(service.forUser("admin").canSee(s2.getId())).isTrue();
    }

    @Test
    void usuarioInativoNoGrupoNaoVeNada() {
        grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor));
        leitor.setActive(false);
        users.save(leitor);
        UserAccess access = service.forUser("leitor");
        assertThat(access).isEqualTo(UserAccess.none());
        assertThat(access.canSee(s1.getId())).isFalse();
    }

    @Test
    void usuarioInexistenteNaoVeNada() {
        assertThat(service.forUser("fantasma")).isEqualTo(UserAccess.none());
    }

    @Test
    void semRestricaoVeTudo() {
        grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor));
        UserAccess access = service.forUser("leitor");
        assertThat(access.canSee(s1.getId(), "qualquer")).isTrue();
        assertThat(access.can(s1.getId(), "qualquer", ServerAction.SEARCH)).isTrue();
        assertThat(access.can(s1.getId(), "qualquer", ServerAction.STREAM)).isFalse();
    }

    @Test
    void containerOcultoNaoAparece() {
        AccessGroup g = grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor));
        groups.save(hide(g, s1, "portal"));
        UserAccess access = service.forUser("leitor");
        assertThat(access.canSee(s1.getId())).isTrue();
        assertThat(access.canSee(s1.getId(), "chatbot-api")).isTrue();
        assertThat(access.canSee(s1.getId(), "portal")).isFalse();
    }

    @Test
    void uniaoEntreGrupos() {
        grant(groups, "g1", Set.of(), List.of(s1), List.of(leitor));
        AccessGroup g2 = grant(groups, "g2", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor));
        groups.save(hide(g2, s1, "portal"));
        UserAccess access = service.forUser("leitor");
        assertThat(access.can(s1.getId(), "chatbot-api", ServerAction.SEARCH)).isTrue();
        assertThat(access.can(s1.getId(), "portal", ServerAction.SEARCH)).isFalse();
        assertThat(access.can(s1.getId(), "portal", ServerAction.VIEW)).isTrue();
        assertThat(access.on(s1.getId())).contains(ServerAction.SEARCH);
    }

    @Test
    void doisGruposQueOcultamArquivosDiferentesNaoSeMisturam() {
        groups.save(hide(grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor)), s1, "b"));
        groups.save(hide(grant(groups, "g2", Set.of(ServerAction.DOWNLOAD), List.of(s1), List.of(leitor)), s1, "a"));
        UserAccess access = service.forUser("leitor");
        assertThat(access.can(s1.getId(), "a", ServerAction.SEARCH)).isTrue();
        assertThat(access.can(s1.getId(), "a", ServerAction.DOWNLOAD)).isFalse();
        assertThat(access.can(s1.getId(), "b", ServerAction.DOWNLOAD)).isTrue();
        assertThat(access.can(s1.getId(), "b", ServerAction.SEARCH)).isFalse();
    }

    @Test
    void grupoSemAcoesNaoVeOArquivoOculto() {
        groups.save(hide(grant(groups, "g1", Set.of(), List.of(s1), List.of(leitor)), s1, "b"));
        UserAccess access = service.forUser("leitor");
        assertThat(access.on(s1.getId(), "a")).isEqualTo(EnumSet.of(ServerAction.VIEW));
        assertThat(access.on(s1.getId(), "b")).isEmpty();
        assertThat(access.canSee(s1.getId(), "b")).isFalse();
    }

    @Test
    void grupoInativoNaoContaComRestricao() {
        AccessGroup g = grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor));
        hide(g, s1, "chatbot-api");
        g.setActive(false);
        groups.save(g);
        UserAccess access = service.forUser("leitor");
        assertThat(access.canSee(s1.getId())).isFalse();
        assertThat(access.canSee(s1.getId(), "chatbot-api")).isFalse();
    }

    @Test
    void outroGrupoDevolveOContainerOculto() {
        groups.save(hide(grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(leitor)), s1, "portal"));
        grant(groups, "g2", Set.of(), List.of(s1), List.of(leitor));
        UserAccess access = service.forUser("leitor");
        assertThat(access.on(s1.getId(), "portal")).isEqualTo(EnumSet.of(ServerAction.VIEW));
        assertThat(access.on(s1.getId(), "web")).isEqualTo(EnumSet.of(ServerAction.VIEW, ServerAction.SEARCH));
    }

    @Test
    void adminTudoPorArquivo() {
        UserAccess access = service.forUser("admin");
        assertThat(access.canSee(s1.getId(), "qualquer")).isTrue();
        assertThat(access.on(s1.getId(), "qualquer")).isEqualTo(ServerAction.ALL);
        assertThat(access.can(s1.getId(), "qualquer", ServerAction.DOWNLOAD)).isTrue();
    }

    private Profile devProfile(AppUser user) {
        Profile dev = profiles.save(new Profile("dev", null));
        AppUser u = users.findWithProfilesByUsername(user.getUsername()).orElseThrow();
        u.getProfiles().add(dev);
        users.save(u);
        return dev;
    }

    @Test
    void grupoPorPerfilLiberaServidor() {
        Profile dev = devProfile(leitor);
        profileGroup(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of(dev));
        UserAccess access = service.forUser("leitor");
        assertThat(access.can(s1.getId(), null, ServerAction.SEARCH)).isTrue();
        assertThat(access.can(s1.getId(), null, ServerAction.STREAM)).isFalse();
    }

    @Test
    void usuarioSemPerfilENemGrupoNaoVeNada() {
        grant(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1), List.of());
        UserAccess access = service.forUser("leitor");
        assertThat(access.grants()).isEmpty();
        assertThat(access.canSee(s1.getId())).isFalse();
    }

    @Test
    void administradorPorPerfilVeTudo() {
        UserAccess access = service.forUser("admin");
        assertThat(access.admin()).isTrue();
        assertThat(access.on(s2.getId())).isEqualTo(ServerAction.ALL);
    }

    @Test
    void forUserFazNoMaximoDuasConsultas() {
        Profile dev = devProfile(leitor);
        profileGroup(groups, "g1", Set.of(ServerAction.SEARCH), List.of(s1, s2), List.of(dev));
        grant(groups, "g2", Set.of(ServerAction.STREAM), List.of(s1), List.of(leitor));
        org.hibernate.stat.Statistics stats = emf.unwrap(org.hibernate.SessionFactory.class).getStatistics();
        stats.setStatisticsEnabled(true);
        stats.clear();
        service.forUser("leitor");
        long queries = stats.getPrepareStatementCount();
        stats.setStatisticsEnabled(false);
        assertThat(queries).isLessThanOrEqualTo(2);
    }
}
