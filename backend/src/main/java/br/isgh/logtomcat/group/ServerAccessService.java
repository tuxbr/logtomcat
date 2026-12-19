package br.isgh.logtomcat.group;

import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ServerAccessService {
    private final UserRepository users;
    private final AccessGroupRepository groups;
    private final ServerGrantRepository serverGrants;

    public ServerAccessService(UserRepository users, AccessGroupRepository groups,
                               ServerGrantRepository serverGrants) {
        this.users = users;
        this.groups = groups;
        this.serverGrants = serverGrants;
    }

    @Transactional(readOnly = true)
    public UserAccess forUser(String username) {
        AppUser user = users.findWithProfilesByUsername(username).filter(AppUser::isActive).orElse(null);
        if (user == null) return UserAccess.none();
        if (user.isAdmin()) return new UserAccess(true, Map.of());

        // Lista de perfis vazia quebraria o IN; usamos uma lista sentinela (nenhum id real e negativo).
        List<Long> profileIds = user.getProfiles().isEmpty()
                ? List.of(-1L)
                : user.getProfiles().stream().map(Profile::getId).toList();

        Map<Long, Set<ServerAction>> grants = new HashMap<>();
        for (AccessGroup group : groups.findByMemberOrProfiles(username, profileIds)) {
            for (Server server : group.getServers()) {
                add(grants, server.getId(), group.getActions());
            }
        }
        for (ServerGrant grant : serverGrants.findBySubject(username, profileIds)) {
            add(grants, grant.getServer().getId(), grant.getActions());
        }
        return new UserAccess(false, grants);
    }

    private static void add(Map<Long, Set<ServerAction>> grants, Long serverId, Set<ServerAction> actions) {
        grants.computeIfAbsent(serverId, id -> EnumSet.of(ServerAction.VIEW)).addAll(actions);
    }
}
