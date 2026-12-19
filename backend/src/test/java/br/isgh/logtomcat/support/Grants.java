package br.isgh.logtomcat.support;

import br.isgh.logtomcat.group.AccessGroup;
import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.ServerAction;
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

    /** Restringe o vinculo do grupo com o servidor aos arquivos dados (o chamador salva o grupo). */
    public static AccessGroup restrict(AccessGroup g, Server s, String... files) {
        for (String f : files) {
            g.getServerFiles().add(new br.isgh.logtomcat.group.GroupServerFile(s.getId(), f));
        }
        return g;
    }
}
