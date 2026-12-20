package br.isgh.logtomcat.security;

import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

@Component
public class AdminBootstrap implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);

    private final UserRepository users;
    private final ProfileRepository profiles;
    private final PasswordEncoder encoder;
    private final String adminUser;
    private final String adminPassword;

    public AdminBootstrap(UserRepository users, ProfileRepository profiles, PasswordEncoder encoder,
                          @Value("${logsmonitor.admin.user:}") String adminUser,
                          @Value("${logsmonitor.admin.password:}") String adminPassword) {
        this.users = users;
        this.profiles = profiles;
        this.encoder = encoder;
        this.adminUser = adminUser;
        this.adminPassword = adminPassword;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (users.count() > 0) {
            return;
        }
        if (adminUser.isBlank() || adminPassword.isBlank()) {
            log.warn("Nenhum usuario cadastrado e LOGSMONITOR_ADMIN_USER/LOGSMONITOR_ADMIN_PASSWORD nao definidos: ninguem conseguira entrar");
            return;
        }
        AppUser admin = new AppUser(adminUser, adminUser, encoder.encode(adminPassword));
        admin.getProfiles().add(profiles.findBySystemProfileTrue().orElseThrow());
        admin.markInitialAdmin();
        users.save(admin);
        log.info("Usuario administrador '{}' criado", adminUser);
    }
}
