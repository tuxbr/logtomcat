package br.isgh.logtomcat.group;

import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.Role;
import br.isgh.logtomcat.user.UserRepository;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ServerAccessService {
    private final UserRepository users;
    private final AccessGroupRepository groups;

    public ServerAccessService(UserRepository users, AccessGroupRepository groups) {
        this.users = users;
        this.groups = groups;
    }

    @Transactional(readOnly = true)
    public UserAccess forUser(String username) {
        AppUser user = users.findByUsername(username).filter(AppUser::isActive).orElse(null);
        if (user == null) return UserAccess.none();
        if (user.getRole() == Role.ADMIN) return new UserAccess(true, Map.of());

        Map<Long, Set<ServerAction>> grants = new HashMap<>();
        for (AccessGroup group : groups.findByMember(username)) {
            for (Server server : group.getServers()) {
                Set<ServerAction> actions = grants.computeIfAbsent(server.getId(),
                        id -> EnumSet.of(ServerAction.VIEW));
                actions.addAll(group.getActions());
            }
        }
        return new UserAccess(false, grants);
    }
}
