package br.isgh.logtomcat.group;

import br.isgh.logtomcat.audit.AdminAuditService;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.profile.ProfileRepository;
import br.isgh.logtomcat.server.Server;
import br.isgh.logtomcat.server.ServerRepository;
import br.isgh.logtomcat.user.AppUser;
import br.isgh.logtomcat.user.UserRepository;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class GroupService {
    private final AccessGroupRepository groups;
    private final ServerRepository servers;
    private final UserRepository users;
    private final ProfileRepository profiles;
    private final AdminAuditService audit;
    private final ApplicationEventPublisher events;

    public GroupService(AccessGroupRepository groups, ServerRepository servers, UserRepository users,
                        ProfileRepository profiles, AdminAuditService audit, ApplicationEventPublisher events) {
        this.groups = groups;
        this.servers = servers;
        this.users = users;
        this.profiles = profiles;
        this.audit = audit;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<GroupController.GroupView> list() {
        return groups.findAllByOrderByNameAsc().stream().map(GroupService::view).toList();
    }

    public GroupController.GroupView create(GroupController.GroupRequest req, String actor) {
        String name = req.name().trim();
        Set<Server> newServers = resolveServers(req);
        Set<AppUser> newUsers = resolveUsers(req);
        Set<Profile> newProfiles = resolveProfiles(req);
        if (groups.existsByNameIgnoreCase(name)) {
            throw taken();
        }
        AccessGroup g = new AccessGroup(name, req.description());
        g.getActions().addAll(req.actions());
        g.getServers().addAll(newServers);
        g.getUsers().addAll(newUsers);
        g.getProfiles().addAll(newProfiles);
        save(g);

        audit.record(actor, AdminAuditService.GROUP_CREATED, AdminAuditService.GROUP, name, null);
        for (ServerAction a : sortedActions(g.getActions())) {
            audit.record(actor, AdminAuditService.GROUP_ACTION_ADDED, AdminAuditService.GROUP, name, a.name());
        }
        for (String s : serverNames(g.getServers())) {
            audit.record(actor, AdminAuditService.GROUP_SERVER_ADDED, AdminAuditService.GROUP, name, s);
        }
        for (String u : usernames(g.getUsers())) {
            audit.record(actor, AdminAuditService.GROUP_USER_ADDED, AdminAuditService.GROUP, name, u);
        }
        for (String p : profileNames(g.getProfiles())) {
            audit.record(actor, AdminAuditService.GROUP_PROFILE_ADDED, AdminAuditService.GROUP, name, p);
        }
        return view(g);
    }

    public GroupController.GroupView update(Long id, GroupController.GroupRequest req, String actor) {
        AccessGroup g = groups.findById(id).orElseThrow(() -> new GroupException(HttpStatus.NOT_FOUND, "NOT_FOUND"));
        String name = req.name().trim();
        Set<Server> newServers = resolveServers(req);
        Set<AppUser> newUsers = resolveUsers(req);
        Set<Profile> newProfiles = resolveProfiles(req);
        if (groups.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw taken();
        }

        String oldName = g.getName();
        Set<ServerAction> oldActions = EnumSet.noneOf(ServerAction.class);
        oldActions.addAll(g.getActions());
        Set<Server> oldServers = new HashSet<>(g.getServers());
        Set<AppUser> oldUsers = new HashSet<>(g.getUsers());
        Set<Profile> oldProfiles = new HashSet<>(g.getProfiles());

        g.setName(name);
        g.setDescription(req.description());
        g.getActions().retainAll(req.actions());
        g.getActions().addAll(req.actions());
        g.getServers().retainAll(newServers);
        g.getServers().addAll(newServers);
        g.getUsers().retainAll(newUsers);
        g.getUsers().addAll(newUsers);
        g.getProfiles().retainAll(newProfiles);
        g.getProfiles().addAll(newProfiles);
        save(g);

        if (!oldName.equals(name)) {
            audit.record(actor, AdminAuditService.GROUP_RENAMED, AdminAuditService.GROUP, name,
                    oldName + " \u2192 " + name);
        }
        Set<ServerAction> actionsOut = minus(oldActions, g.getActions());
        for (ServerAction a : sortedActions(actionsOut)) {
            audit.record(actor, AdminAuditService.GROUP_ACTION_REMOVED, AdminAuditService.GROUP, name, a.name());
        }
        for (ServerAction a : sortedActions(minus(g.getActions(), oldActions))) {
            audit.record(actor, AdminAuditService.GROUP_ACTION_ADDED, AdminAuditService.GROUP, name, a.name());
        }
        Set<Server> serversOut = minus(oldServers, g.getServers());
        for (String s : serverNames(serversOut)) {
            audit.record(actor, AdminAuditService.GROUP_SERVER_REMOVED, AdminAuditService.GROUP, name, s);
        }
        for (String s : serverNames(minus(g.getServers(), oldServers))) {
            audit.record(actor, AdminAuditService.GROUP_SERVER_ADDED, AdminAuditService.GROUP, name, s);
        }
        Set<AppUser> usersOut = minus(oldUsers, g.getUsers());
        for (String u : usernames(usersOut)) {
            audit.record(actor, AdminAuditService.GROUP_USER_REMOVED, AdminAuditService.GROUP, name, u);
        }
        for (String u : usernames(minus(g.getUsers(), oldUsers))) {
            audit.record(actor, AdminAuditService.GROUP_USER_ADDED, AdminAuditService.GROUP, name, u);
        }

        Set<Profile> profilesOut = minus(oldProfiles, g.getProfiles());
        for (String p : profileNames(profilesOut)) {
            audit.record(actor, AdminAuditService.GROUP_PROFILE_REMOVED, AdminAuditService.GROUP, name, p);
        }
        for (String p : profileNames(minus(g.getProfiles(), oldProfiles))) {
            audit.record(actor, AdminAuditService.GROUP_PROFILE_ADDED, AdminAuditService.GROUP, name, p);
        }

        Set<String> affected = new HashSet<>(usernames(usersOut));
        affected.addAll(usernamesOfProfiles(profilesOut));
        if (!actionsOut.isEmpty() || !serversOut.isEmpty()) {
            affected.addAll(usernames(oldUsers));
            affected.addAll(usernames(g.getUsers()));
            affected.addAll(usernamesOfProfiles(oldProfiles));
            affected.addAll(usernamesOfProfiles(g.getProfiles()));
        }
        publish(affected);
        return view(g);
    }

    /** Desativar corta o acesso dos membros na hora; reativar so devolve, entao nao avisa ninguem. */
    public GroupController.GroupView setActive(Long id, boolean active, String actor) {
        AccessGroup g = groups.findById(id).orElseThrow(() -> new GroupException(HttpStatus.NOT_FOUND, "NOT_FOUND"));
        if (g.isActive() == active) {
            return view(g);
        }
        g.setActive(active);
        groups.saveAndFlush(g);
        audit.record(actor, active ? AdminAuditService.GROUP_ACTIVATED : AdminAuditService.GROUP_DEACTIVATED,
                AdminAuditService.GROUP, g.getName(), null);
        if (!active) {
            Set<String> members = new HashSet<>(usernames(g.getUsers()));
            members.addAll(usernamesOfProfiles(g.getProfiles()));
            publish(members);
        }
        return view(g);
    }

    public void delete(Long id, String actor) {
        AccessGroup g = groups.findById(id).orElseThrow(() -> new GroupException(HttpStatus.NOT_FOUND, "NOT_FOUND"));
        Set<String> members = new HashSet<>(usernames(g.getUsers()));
        members.addAll(usernamesOfProfiles(g.getProfiles()));
        String name = g.getName();
        groups.delete(g);
        groups.flush();
        audit.record(actor, AdminAuditService.GROUP_DELETED, AdminAuditService.GROUP, name, null);
        publish(members);
    }

    private void publish(Set<String> affected) {
        if (!affected.isEmpty()) {
            events.publishEvent(new GroupAccessChangedEvent(Set.copyOf(affected)));
        }
    }

    /** Flush na hora: a restricao de nome do banco diferencia caixa, e a violacao precisa aparecer aqui. */
    private void save(AccessGroup g) {
        try {
            groups.saveAndFlush(g);
        } catch (DataIntegrityViolationException e) {
            throw taken();
        }
    }

    private static GroupException taken() {
        return new GroupException(HttpStatus.CONFLICT, "GROUP_NAME_TAKEN");
    }

    private Set<Server> resolveServers(GroupController.GroupRequest req) {
        if (req.actions().contains(ServerAction.VIEW)) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "INVALID_ACTION");
        }
        Set<Long> ids = new HashSet<>(req.serverIds());
        Set<Server> found = new HashSet<>(servers.findAllById(ids));
        if (found.size() != ids.size()) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "UNKNOWN_SERVER");
        }
        return found;
    }

    private Set<AppUser> resolveUsers(GroupController.GroupRequest req) {
        Set<Long> ids = new HashSet<>(req.userIds());
        Set<AppUser> found = new HashSet<>(users.findAllById(ids));
        if (found.size() != ids.size()) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "UNKNOWN_USER");
        }
        return found;
    }

    private Set<Profile> resolveProfiles(GroupController.GroupRequest req) {
        Set<Long> ids = new HashSet<>(req.profileIds());
        Set<Profile> found = new HashSet<>(profiles.findAllById(ids));
        if (found.size() != ids.size()) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "UNKNOWN_PROFILE");
        }
        if (found.stream().anyMatch(Profile::isSystemProfile)) {
            throw new GroupException(HttpStatus.BAD_REQUEST, "SYSTEM_PROFILE");
        }
        return found;
    }

    private Set<String> usernamesOfProfiles(Collection<Profile> ps) {
        if (ps.isEmpty()) {
            return Set.of();
        }
        return new HashSet<>(users.findUsernamesByProfileIds(ps.stream().map(Profile::getId).toList()));
    }

    private static List<String> profileNames(Collection<Profile> ps) {
        return ps.stream().map(Profile::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private static <T> Set<T> minus(Collection<T> a, Collection<T> b) {
        Set<T> out = new LinkedHashSet<>(a);
        out.removeAll(b);
        return out;
    }

    private static List<ServerAction> sortedActions(Collection<ServerAction> actions) {
        return actions.stream().sorted().toList();
    }

    private static List<String> serverNames(Collection<Server> servers) {
        return servers.stream().map(Server::getName).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private static List<String> usernames(Collection<AppUser> users) {
        return users.stream().map(AppUser::getUsername).sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    static GroupController.GroupView view(AccessGroup g) {
        return new GroupController.GroupView(g.getId(), g.getName(), g.getDescription(),
                sortedActions(g.getActions()).stream().map(ServerAction::name).toList(),
                g.getServers().stream().sorted(Comparator.comparing(Server::getName, String.CASE_INSENSITIVE_ORDER))
                        .map(s -> new GroupController.Ref(s.getId(), s.getName())).toList(),
                g.getUsers().stream().sorted(Comparator.comparing(AppUser::getUsername, String.CASE_INSENSITIVE_ORDER))
                        .map(u -> new GroupController.Ref(u.getId(), u.getUsername())).toList(),
                g.getProfiles().stream().sorted(Comparator.comparing(Profile::getName, String.CASE_INSENSITIVE_ORDER))
                        .map(p -> new GroupController.Ref(p.getId(), p.getName())).toList(),
                g.isActive());
    }
}
