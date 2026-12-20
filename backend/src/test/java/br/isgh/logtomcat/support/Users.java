package br.isgh.logtomcat.support;

import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import org.springframework.security.crypto.password.PasswordEncoder;

/** Cria usuarios de teste: administrador (perfil do sistema) e leitor (sem perfil). */
public final class Users {
    private Users() {}

    public static AppUser admin(UserRepository users, ProfileRepository profiles, String username,
                                String rawPassword, PasswordEncoder encoder) {
        AppUser u = new AppUser(username, username, encoder.encode(rawPassword));
        u.getProfiles().add(profiles.findBySystemProfileTrue().orElseThrow());
        return users.save(u);
    }

    /** Administrador marcado como usuario inicial (o criado na instalacao). */
    public static AppUser initialAdmin(UserRepository users, ProfileRepository profiles, String username,
                                       String rawPassword, PasswordEncoder encoder) {
        AppUser u = new AppUser(username, username, encoder.encode(rawPassword));
        u.getProfiles().add(profiles.findBySystemProfileTrue().orElseThrow());
        u.markInitialAdmin();
        return users.save(u);
    }

    public static AppUser leitor(UserRepository users, String username, String rawPassword, PasswordEncoder encoder) {
        return users.save(new AppUser(username, username, encoder.encode(rawPassword)));
    }
}
