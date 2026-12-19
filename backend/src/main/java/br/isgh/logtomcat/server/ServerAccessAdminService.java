package br.isgh.logtomcat.server;

import br.isgh.logtomcat.audit.AdminAuditService;
import br.isgh.logtomcat.group.AccessGroup;
import br.isgh.logtomcat.group.AccessGroupRepository;
import br.isgh.logtomcat.group.GroupAccessChangedEvent;
import br.isgh.logtomcat.group.GroupController.Ref;
import br.isgh.logtomcat.group.GroupException;
import br.isgh.logtomcat.group.ServerAction;
import br.isgh.logtomcat.group.ServerGrant;
import br.isgh.logtomcat.group.ServerGrantRepository;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Grupos e atribuicoes diretas de um servidor: valida, grava as diferencas, audita e avisa quem perdeu acesso. */
@Service
public class ServerAccessAdminService {
    private static final Map<ServerAction, String> LABELS = Map.of(ServerAction.VIEW, "Ver",
            ServerAction.SEARCH, "Buscar", ServerAction.STREAM, "Ao vivo", ServerAction.DOWNLOAD, "Baixar");

    private final AccessGroupRepository groups;
    private final ServerGrantRepository grants;
    private final UserRepository users;
    private final ProfileRepository profiles;
    private final AdminAuditService audit;
    private final ApplicationEventPublisher events;

    public ServerAccessAdminService(AccessGroupRepository groups, ServerGrantRepository grants, UserRepository users,
                                    ProfileRepository profiles, AdminAuditService audit,
                                    ApplicationEventPublisher events) {
        this.groups = groups;
        this.grants = grants;
        this.users = users;
        this.profiles = profiles;
        this.audit = audit;
        this.events = events;
    }

    public record Details(List<Ref> groups, List<ServerController.GrantView> grants) {}

    /** Tira o servidor dos grupos que nao estao em {@code groupIds} (e poe nos novos) e iguala as atribuicoes diretas. */
    @Transactional
    public void apply(Server s, Set<Long> groupIds, List<ServerController.GrantRequest> wanted, String actor) {
        validate(wanted);
        Set<AccessGroup> newGroups = resolveGroups(groupIds);
        Map<Long, AppUser> userById = resolveUsers(wanted);
        Map<Long, Profile> profileById = resolveProfiles(wanted);

        Set<String> affected = new HashSet<>();
        applyGroups(s, newGroups, actor, affected);
        applyGrants(s, wanted, userById, profileById, actor, affected);
        if (!affected.isEmpty()) {
            events.publishEvent(new GroupAccessChangedEvent(Set.copyOf(affected)));
        }
    }

    @Transactional(readOnly = true)
    public Map<Long, Details> details(Collection<Long> serverIds) {
        Map<Long, List<Ref>> groupsBy = new HashMap<>();
        for (AccessGroup g : groups.findAllByOrderByNameAsc()) {
            for (Server s : g.getServers()) {
                if (serverIds.contains(s.getId())) {
                    groupsBy.computeIfAbsent(s.getId(), k -> new ArrayList<>())
                            .add(new Ref(g.getId(), g.getName()));
                }
            }
        }
        Map<Long, List<ServerController.GrantView>> grantsBy = new HashMap<>();
        grants.findAll().stream().filter(g -> serverIds.contains(g.getServer().getId()))
                .sorted(Comparator.comparing(ServerAccessAdminService::subjectName, String.CASE_INSENSITIVE_ORDER))
                .forEach(g -> grantsBy.computeIfAbsent(g.getServer().getId(), k -> new ArrayList<>()).add(
                        new ServerController.GrantView(g.getId(),
                                g.getUser() == null ? null : new Ref(g.getUser().getId(), g.getUser().getUsername()),
                                g.getProfile() == null ? null : new Ref(g.getProfile().getId(), g.getProfile().getName()),
                                sorted(g.getActions()).stream().map(Enum::name).toList())));
        Map<Long, Details> out = new HashMap<>();
        for (Long id : serverIds) {
            out.put(id, new Details(groupsBy.getOrDefault(id, List.of()), grantsBy.getOrDefault(id, List.of())));
        }
        return out;
    }

    private void validate(List<ServerController.GrantRequest> wanted) {
        for (var g : wanted) {
            if ((g.userId() == null) == (g.profileId() == null)) {
                throw bad("INVALID_GRANT");
            }
        }
        for (var g : wanted) {
            if (g.actions().contains(ServerAction.VIEW)) {
                throw bad("INVALID_ACTION");
            }
        }
        Set<Long> profileIds = wanted.stream().map(ServerController.GrantRequest::profileId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        if (!profileIds.isEmpty() && profiles.findAllById(profileIds).stream().anyMatch(Profile::isSystemProfile)) {
            throw bad("SYSTEM_PROFILE");
        }
        Set<String> seen = new HashSet<>();
        for (var g : wanted) {
            if (!seen.add(g.userId() != null ? "u" + g.userId() : "p" + g.profileId())) {
                throw bad("DUPLICATE_GRANT");
            }
        }
    }

    private Set<AccessGroup> resolveGroups(Set<Long> ids) {
        Set<AccessGroup> found = new HashSet<>(groups.findAllById(ids));
        if (found.size() != ids.size()) {
            throw bad("UNKNOWN_GROUP");
        }
        return found;
    }

    private Map<Long, AppUser> resolveUsers(List<ServerController.GrantRequest> wanted) {
        Set<Long> ids = wanted.stream().map(ServerController.GrantRequest::userId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<Long, AppUser> found = users.findAllById(ids).stream().collect(Collectors.toMap(AppUser::getId, u -> u));
        if (found.size() != ids.size()) {
            throw bad("UNKNOWN_USER");
        }
        return found;
    }

    private Map<Long, Profile> resolveProfiles(List<ServerController.GrantRequest> wanted) {
        Set<Long> ids = wanted.stream().map(ServerController.GrantRequest::profileId)
                .filter(java.util.Objects::nonNull).collect(Collectors.toSet());
        Map<Long, Profile> found = profiles.findAllById(ids).stream().collect(Collectors.toMap(Profile::getId, p -> p));
        if (found.size() != ids.size()) {
            throw bad("UNKNOWN_PROFILE");
        }
        return found;
    }

    private void applyGroups(Server s, Set<AccessGroup> wanted, String actor, Set<String> affected) {
        Set<AccessGroup> current = new HashSet<>(groups.findByServersId(s.getId()));
        for (AccessGroup g : sortedGroups(current)) {
            if (!wanted.contains(g)) {
                affected.addAll(g.getUsers().stream().map(AppUser::getUsername).toList());
                affected.addAll(usernamesOfProfiles(g.getProfiles()));
                g.getServers().remove(s);
                audit.record(actor, AdminAuditService.GROUP_SERVER_REMOVED, AdminAuditService.GROUP, g.getName(),
                        s.getName());
            }
        }
        for (AccessGroup g : sortedGroups(wanted)) {
            if (!current.contains(g)) {
                g.getServers().add(s);
                audit.record(actor, AdminAuditService.GROUP_SERVER_ADDED, AdminAuditService.GROUP, g.getName(),
                        s.getName());
            }
        }
    }

    private void applyGrants(Server s, List<ServerController.GrantRequest> wanted, Map<Long, AppUser> userById,
                             Map<Long, Profile> profileById, String actor, Set<String> affected) {
        Map<String, ServerGrant> current = new LinkedHashMap<>();
        for (ServerGrant g : grants.findByServerId(s.getId())) {
            current.put(key(g), g);
        }
        Map<String, ServerController.GrantRequest> want = new LinkedHashMap<>();
        for (var g : wanted) {
            want.put(g.userId() != null ? "u" + g.userId() : "p" + g.profileId(), g);
        }
        for (var e : current.entrySet()) {
            ServerGrant old = e.getValue();
            var req = want.get(e.getKey());
            if (req == null) {
                audit.record(actor, AdminAuditService.SERVER_GRANT_REMOVED, AdminAuditService.SERVER, s.getName(),
                        subjectLabel(old) + ": " + labels(old.getActions()));
                grants.delete(old);
                affected.addAll(usernamesOf(old));
            } else if (!old.getActions().equals(req.actions())) {
                String before = labels(old.getActions());
                boolean lost = !req.actions().containsAll(old.getActions());
                old.getActions().retainAll(req.actions());
                old.getActions().addAll(req.actions());
                audit.record(actor, AdminAuditService.SERVER_GRANT_CHANGED, AdminAuditService.SERVER, s.getName(),
                        subjectLabel(old) + ": " + before + " \u2192 " + labels(old.getActions()));
                if (lost) {
                    affected.addAll(usernamesOf(old));
                }
            }
        }
        for (var e : want.entrySet()) {
            if (current.containsKey(e.getKey())) {
                continue;
            }
            var req = e.getValue();
            ServerGrant g = req.userId() != null
                    ? new ServerGrant(s, userById.get(req.userId()), req.actions())
                    : new ServerGrant(s, profileById.get(req.profileId()), req.actions());
            grants.save(g);
            audit.record(actor, AdminAuditService.SERVER_GRANT_ADDED, AdminAuditService.SERVER, s.getName(),
                    subjectLabel(g) + ": " + labels(g.getActions()));
        }
        grants.flush();
    }

    private Set<String> usernamesOf(ServerGrant g) {
        return g.getUser() != null ? Set.of(g.getUser().getUsername()) : usernamesOfProfiles(Set.of(g.getProfile()));
    }

    private Set<String> usernamesOfProfiles(Collection<Profile> ps) {
        if (ps.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(users.findUsernamesByProfileIds(ps.stream().map(Profile::getId).toList()));
    }

    private static String key(ServerGrant g) {
        return g.getUser() != null ? "u" + g.getUser().getId() : "p" + g.getProfile().getId();
    }

    private static String subjectName(ServerGrant g) {
        return g.getUser() != null ? g.getUser().getUsername() : g.getProfile().getName();
    }

    private static String subjectLabel(ServerGrant g) {
        return (g.getUser() != null ? "usu\u00e1rio " : "perfil ") + subjectName(g);
    }

    private static String labels(Set<ServerAction> actions) {
        if (actions.isEmpty()) {
            return LABELS.get(ServerAction.VIEW);
        }
        return sorted(actions).stream().filter(a -> a != ServerAction.VIEW).map(LABELS::get)
                .collect(Collectors.joining(", "));
    }

    private static List<ServerAction> sorted(Collection<ServerAction> actions) {
        return actions.stream().sorted().toList();
    }

    private static List<AccessGroup> sortedGroups(Collection<AccessGroup> gs) {
        return gs.stream().sorted(Comparator.comparing(AccessGroup::getName, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    private static GroupException bad(String code) {
        return new GroupException(HttpStatus.BAD_REQUEST, code);
    }
}
