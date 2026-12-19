package br.isgh.logtomcat.support;

import br.isgh.logtomcat.group.AccessGroup;
import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.group.ServerGrant;
import br.isgh.logtomcat.group.ServerGrantRepository;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.user.AppUser;
import java.util.List;
import java.util.Set;

public final class Grants {
    private Grants() {}

    public static AccessGroup grant(AccessGroupRepository repo, String name, Set<ServerAction> actions,
                                    List<Server> servers, List<AppUser> users) {
        AccessGroup group = new AccessGroup(name, null);
        group.getActions().addAll(actions);
        group.getServers().addAll(servers);
        group.getUsers().addAll(users);
        return repo.save(group);
    }

    public static AccessGroup profileGroup(AccessGroupRepository repo, String name, Set<ServerAction> actions,
                                           List<Server> servers, List<Profile> profiles) {
        AccessGroup group = new AccessGroup(name, null);
        group.getActions().addAll(actions);
        group.getServers().addAll(servers);
        group.getProfiles().addAll(profiles);
        return repo.save(group);
    }

    public static ServerGrant direct(ServerGrantRepository repo, Server server, AppUser user,
                                     Set<ServerAction> actions) {
        return repo.save(new ServerGrant(server, user, actions));
    }

    public static ServerGrant direct(ServerGrantRepository repo, Server server, Profile profile,
                                     Set<ServerAction> actions) {
        return repo.save(new ServerGrant(server, profile, actions));
    }
}
