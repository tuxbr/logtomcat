package br.isgh.logtomcat.group;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Acoes que um usuario pode executar em cada servidor (e em cada arquivo/container, quando algum grupo oculta
 * containers). Admin recebe todas em qualquer servidor.
 */
public record UserAccess(boolean admin, Map<Long, ServerGrant> grants) {
    private static final UserAccess NONE = new UserAccess(false, Map.of());

    /** O que um grupo libera num servidor: suas acoes em todos os arquivos, menos os ocultos (nomes ou mascaras, ver {@link FileMask}). */
    public record Rule(Set<ServerAction> actions, Set<String> hidden) {}

    /** Acesso a um servidor: uma regra por grupo que o libera. VIEW esta sempre implicito. */
    public record ServerGrant(List<Rule> rules) {
        Set<ServerAction> union() {
            Set<ServerAction> all = EnumSet.of(ServerAction.VIEW);
            rules.forEach(r -> all.addAll(r.actions()));
            return all;
        }

        Set<ServerAction> forFile(String file) {
            Set<ServerAction> all = EnumSet.of(ServerAction.VIEW);
            boolean seen = false;
            for (Rule r : rules) {
                if (!FileMask.anyMatches(r.hidden(), file)) {
                    seen = true;
                    all.addAll(r.actions());
                }
            }
            return seen ? all : Set.of();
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
