package br.isgh.logtomcat.group;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Acoes que um usuario pode executar em cada servidor (e, se restrito, em cada arquivo/container).
 * Admin recebe todas em qualquer servidor.
 */
public record UserAccess(boolean admin, Map<Long, ServerGrant> grants) {
    private static final UserAccess NONE = new UserAccess(false, Map.of());

    /**
     * Acesso a um servidor. allFiles vem de grupos sem restricao (nulo se nenhum); perFile, de grupos que
     * restringem a vinculacao a certos arquivos. VIEW esta sempre implicito.
     */
    public record ServerGrant(Set<ServerAction> allFiles, Map<String, Set<ServerAction>> perFile) {
        Set<ServerAction> union() {
            Set<ServerAction> all = EnumSet.of(ServerAction.VIEW);
            if (allFiles != null) all.addAll(allFiles);
            perFile.values().forEach(all::addAll);
            return all;
        }

        Set<ServerAction> forFile(String file) {
            Set<ServerAction> restricting = perFile.get(file);
            if (allFiles == null && restricting == null) return Set.of();
            Set<ServerAction> all = EnumSet.of(ServerAction.VIEW);
            if (allFiles != null) all.addAll(allFiles);
            if (restricting != null) all.addAll(restricting);
            return all;
        }
    }

    /** Uniao do servidor inteiro (para os botoes da tela). */
    public Set<ServerAction> on(long serverId) {
        if (admin) return ServerAction.ALL;
        ServerGrant grant = grants.get(serverId);
        return grant == null ? Set.of() : grant.union();
    }

    /** Acoes no arquivo; file nulo usa a uniao do servidor (rota que lista os arquivos). */
    public Set<ServerAction> on(long serverId, String file) {
        if (file == null) return on(serverId);
        if (admin) return ServerAction.ALL;
        ServerGrant grant = grants.get(serverId);
        return grant == null ? Set.of() : grant.forFile(file);
    }

    public boolean canSee(long serverId) {
        return !on(serverId).isEmpty();
    }

    public boolean canSee(long serverId, String file) {
        return !on(serverId, file).isEmpty();
    }

    public boolean can(long serverId, String file, ServerAction action) {
        return on(serverId, file).contains(action);
    }

    public static UserAccess none() {
        return NONE;
    }
}
