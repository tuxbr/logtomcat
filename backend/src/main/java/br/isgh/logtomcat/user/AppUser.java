package br.isgh.logtomcat.user;

import br.isgh.logtomcat.profile.Profile;
import jakarta.persistence.*;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "app_user")
public class AppUser {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 100)
    private String username;
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;
    @Column(nullable = false)
    private boolean active = true;
    /** Usuario criado na instalacao: nunca perde o perfil Administrador nem e desativado. */
    @Column(name = "initial_admin", nullable = false)
    private boolean initialAdmin;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "user_profile", joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "profile_id"))
    private Set<Profile> profiles = new HashSet<>();

    protected AppUser() {}

    public AppUser(String username, String passwordHash) {
        this.username = username;
        this.passwordHash = passwordHash;
    }

    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Set<Profile> getProfiles() { return profiles; }
    public boolean isInitialAdmin() { return initialAdmin; }
    public void markInitialAdmin() { this.initialAdmin = true; }
    /** Autoridade da sessao: ROLE_ADMIN para quem tem o perfil Administrador, ROLE_LEITOR para os demais. */
    public String authority() { return isAdmin() ? "ROLE_ADMIN" : "ROLE_LEITOR"; }
    public boolean isAdmin() { return profiles.stream().anyMatch(Profile::isSystemProfile); }
}
