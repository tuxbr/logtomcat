package br.isgh.logtomcat.group;

import java.util.Map;
import java.util.Set;

/** Acoes que um usuario pode executar em cada servidor. Admin recebe todas em qualquer servidor. */
public record UserAccess(boolean admin, Map<Long, Set<ServerAction>> grants) {
    private static final UserAccess NONE = new UserAccess(false, Map.of());

    public Set<ServerAction> on(long serverId) {
        return admin ? ServerAction.ALL : grants.getOrDefault(serverId, Set.of());
    }

    public boolean canSee(long serverId) {
        return !on(serverId).isEmpty();
    }

    public boolean can(long serverId, ServerAction action) {
        return on(serverId).contains(action);
    }

    public static UserAccess none() {
        return NONE;
    }
}
