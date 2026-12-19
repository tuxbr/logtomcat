package br.isgh.logtomcat.group;

import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.user.AppUser;
import jakarta.persistence.*;
import java.util.HashSet;
import java.util.Set;

/** Atribuicao direta de acoes sobre um servidor, a um usuario ou a um perfil (exatamente um dos dois). */
@Entity
@Table(name = "server_grant")
public class ServerGrant {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "server_id", nullable = false)
    private Server server;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "user_id")
    private AppUser user;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "profile_id")
    private Profile profile;

    @ElementCollection
    @Enumerated(EnumType.STRING)
    @CollectionTable(name = "server_grant_action", joinColumns = @JoinColumn(name = "grant_id"))
    @Column(name = "action", length = 20)
    private Set<ServerAction> actions = new HashSet<>();

    protected ServerGrant() {}

    public ServerGrant(Server server, AppUser user, Set<ServerAction> actions) {
        this.server = server;
        this.user = user;
        this.actions.addAll(actions);
    }

    public ServerGrant(Server server, Profile profile, Set<ServerAction> actions) {
        this.server = server;
        this.profile = profile;
        this.actions.addAll(actions);
    }

    public Long getId() { return id; }
    public Server getServer() { return server; }
    public AppUser getUser() { return user; }
    public Profile getProfile() { return profile; }
    public Set<ServerAction> getActions() { return actions; }
}
