package br.isgh.logtomcat.group;

import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.user.AppUser;
import jakarta.persistence.*;
import java.util.HashSet;
import java.util.Set;

/** Grupo de acesso: liga usuarios a servidores e define as acoes permitidas. A exclusao em cascata fica no banco. */
@Entity
@Table(name = "access_group")
public class AccessGroup {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(nullable = false, unique = true, length = 100)
    private String name;
    @Column(length = 500)
    private String description;
    /** Grupo inativo guarda seus vinculos, mas nao concede acesso. */
    @Column(nullable = false)
    private boolean active = true;

    @ElementCollection
    @Enumerated(EnumType.STRING)
    @CollectionTable(name = "access_group_action", joinColumns = @JoinColumn(name = "group_id"))
    @Column(name = "action", length = 20)
    private Set<ServerAction> actions = new HashSet<>();

    @ManyToMany
    @JoinTable(name = "access_group_server", joinColumns = @JoinColumn(name = "group_id"),
            inverseJoinColumns = @JoinColumn(name = "server_id"))
    private Set<Server> servers = new HashSet<>();

    /** Arquivos liberados por servidor; sem linhas para um servidor, o vinculo vale para todos. */
    @ElementCollection
    @CollectionTable(name = "access_group_server_file", joinColumns = @JoinColumn(name = "group_id"))
    private Set<GroupServerFile> serverFiles = new HashSet<>();

    @ManyToMany
    @JoinTable(name = "access_group_user", joinColumns = @JoinColumn(name = "group_id"),
            inverseJoinColumns = @JoinColumn(name = "user_id"))
    private Set<AppUser> users = new HashSet<>();

    @ManyToMany
    @JoinTable(name = "access_group_profile", joinColumns = @JoinColumn(name = "group_id"),
            inverseJoinColumns = @JoinColumn(name = "profile_id"))
    private Set<Profile> profiles = new HashSet<>();

    protected AccessGroup() {}

    public AccessGroup(String name, String description) {
        this.name = name;
        this.description = description;
    }

    public Long getId() { return id; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public boolean isActive() { return active; }
    public void setActive(boolean active) { this.active = active; }
    public Set<ServerAction> getActions() { return actions; }
    public Set<GroupServerFile> getServerFiles() { return serverFiles; }
    public Set<Server> getServers() { return servers; }
    public Set<AppUser> getUsers() { return users; }
    public Set<Profile> getProfiles() { return profiles; }
}
