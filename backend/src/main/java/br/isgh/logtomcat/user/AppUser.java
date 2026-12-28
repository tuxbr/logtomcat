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
    /** Nome da pessoa, para exibir. */
    @Column(name = "full_name", nullable = false, length = 150)
    private String fullName;
    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;
    @Column(nullable = false)
    private boolean active = true;
    /** Usuario criado na instalacao: nunca perde o perfil Administrador nem e desativado. */
    @Column(name = "initial_admin", nullable = false)
    private boolean initialAdmin;
    /** Marcado pelo administrador: ate trocar a senha, o usuario so alcanca a troca de senha. */
    @Column(name = "must_change_password", nullable = false)
    private boolean mustChangePassword;
    /** Ate qual publicacao de novidades o usuario pediu para nao ver de novo; nulo = nenhuma. */
    @Column(name = "changelog_dismissed_id")
    private Integer changelogDismissedId;
    /** Ja viu o tutorial do primeiro acesso. */
    @Column(name = "tutorial_seen", nullable = false)
    private boolean tutorialSeen;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "user_profile", joinColumns = @JoinColumn(name = "user_id"),
            inverseJoinColumns = @JoinColumn(name = "profile_id"))
    private Set<Profile> profiles = new HashSet<>();

    protected AppUser() {}

    public AppUser(String username, String fullName, String passwordHash) {
        this.username = username;
        this.fullName = fullName;
        this.passwordHash = passwordHash;
    }

    public Long getId() { return id; }
    public String getUsername() { return username; }
    public String getFullName() { return fullName; }
    public void setFullName(String fullName) { this.fullName = fullName; }
    public String getPasswordHash() { return passwordHash; }
    public void setPasswordHash(String passwordHash) { this.passwordHash = passwordHash; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Set<Profile> getProfiles() { return profiles; }
    public boolean isInitialAdmin() { return initialAdmin; }
    public void markInitialAdmin() { this.initialAdmin = true; }
    public boolean isMustChangePassword() { return mustChangePassword; }
    public void setMustChangePassword(boolean mustChangePassword) { this.mustChangePassword = mustChangePassword; }
    public Integer getChangelogDismissedId() { return changelogDismissedId; }
    public boolean isTutorialSeen() { return tutorialSeen; }
    /** Autoridade da sessao: ROLE_ADMIN para quem tem o perfil Administrador, ROLE_LEITOR para os demais. */
    public String authority() { return isAdmin() ? "ROLE_ADMIN" : "ROLE_LEITOR"; }
    public boolean isAdmin() { return profiles.stream().anyMatch(Profile::isSystemProfile); }
}
