package br.isgh.logtomcat.server;

import br.isgh.logtomcat.audit.AdminAuditService;
import br.isgh.logtomcat.group.AccessGroup;
import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.GroupAccessChangedEvent;
import br.isgh.logtomcat.group.GroupException;
import br.isgh.logtomcat.server.ServerController.GroupRef;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Grupos de um servidor: valida, grava as diferencas, audita e avisa quem perdeu acesso. */
@Service
public class ServerAccessAdminService {
    private final AccessGroupRepository groups;
    private final UserRepository users;
    private final AdminAuditService audit;
    private final ApplicationEventPublisher events;

    public ServerAccessAdminService(AccessGroupRepository groups, UserRepository users, AdminAuditService audit,
                                    ApplicationEventPublisher events) {
        this.groups = groups;
        this.users = users;
        this.audit = audit;
        this.events = events;
    }

    /** Tira o servidor dos grupos que nao estao em {@code groupIds} e poe nos novos. */
    @Transactional
    public void apply(Server s, Set<Long> groupIds, String actor) {
        Set<AccessGroup> wanted = new HashSet<>(groups.findAllById(groupIds));
        if (wanted.size() != groupIds.size()) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "UNKNOWN_GROUP");
        }
        Set<AccessGroup> current = new HashSet<>(groups.findByServersId(s.getId()));
        Set<String> affected = new HashSet<>();
        for (AccessGroup g : sorted(current)) {
            if (!wanted.contains(g)) {
                affected.addAll(g.getUsers().stream().map(AppUser::getUsername).toList());
                affected.addAll(usernamesOfProfiles(g.getProfiles()));
                g.getServers().remove(s);
                audit.record(actor, AdminAuditService.GROUP_SERVER_REMOVED, AdminAuditService.GROUP, g.getName(),
                        s.getName());
            }
        }
        for (AccessGroup g : sorted(wanted)) {
            if (!current.contains(g)) {
                g.getServers().add(s);
                audit.record(actor, AdminAuditService.GROUP_SERVER_ADDED, AdminAuditService.GROUP, g.getName(),
                        s.getName());
            }
        }
        if (!affected.isEmpty()) {
            events.publishEvent(new GroupAccessChangedEvent(Set.copyOf(affected)));
        }
    }

    /** Algum grupo restringe o servidor a certos containers (mudar o tipo apagaria essa restricao ao salvar o grupo). */
    @Transactional(readOnly = true)
    public boolean hasContainerRestrictions(Long serverId) {
        return groups.existsServerFiles(serverId);
    }

    /** Grupos de cada servidor, por nome; {@code partial} quando o grupo libera so alguns containers. */
    @Transactional(readOnly = true)
    public Map<Long, List<GroupRef>> groupsOf(Collection<Long> serverIds) {
        Map<Long, List<GroupRef>> out = new HashMap<>();
        for (Long id : serverIds) {
            out.put(id, new ArrayList<>());
        }
        for (AccessGroup g : groups.findAllByOrderByNameAsc()) {
            for (Server s : g.getServers()) {
                if (out.containsKey(s.getId())) {
                    boolean partial = g.getServerFiles().stream().anyMatch(f -> f.serverId().equals(s.getId()));
                    out.get(s.getId()).add(new GroupRef(g.getId(), g.getName(), partial));
                }
            }
        }
        return out;
    }

    private Set<String> usernamesOfProfiles(Collection<Profile> ps) {
        if (ps.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(users.findUsernamesByProfileIds(ps.stream().map(Profile::getId).toList()));
    }

    private static List<AccessGroup> sorted(Collection<AccessGroup> gs) {
        return gs.stream().sorted(Comparator.comparing(AccessGroup::getName, String.CASE_INSENSITIVE_ORDER)).toList();
    }
}
