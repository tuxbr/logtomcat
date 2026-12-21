package br.isgh.logtomcat.profile;

import jakarta.persistence.*;

/** Perfil de usuario. O perfil do sistema (Administrador) e reconhecido pela marca, nunca pelo nome. */
@Entity
@Table(name = "profile")
public class Profile {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 100)
    private String name;
    @Column(length = 500)
    private String description;
    @Column(name = "system_profile", nullable = false)
    private boolean systemProfile;
    /** Perfil inativo nao recebe novos usuarios; quem ja o tem continua com ele. */
    @Column(nullable = false)
    private boolean active = true;

    protected Profile() {}

    public Profile(String name, String description) {
        this.name = name;
        this.description = description;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public boolean isSystemProfile() { return systemProfile; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
}
