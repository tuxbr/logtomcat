package br.isgh.logtomcat.user;

import br.isgh.logtomcat.audit.AdminAuditService;
import br.isgh.logtomcat.group.GroupAccessChangedEvent;
import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.profile.ProfileRepository;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class UserService {
    private final UserRepository users;
    private final ProfileRepository profiles;
    private final PasswordEncoder encoder;
    private final AdminAuditService audit;
    private final ApplicationEventPublisher events;

    public UserService(UserRepository users, ProfileRepository profiles, PasswordEncoder encoder,
                       AdminAuditService audit, ApplicationEventPublisher events) {
        this.users = users;
        this.profiles = profiles;
        this.encoder = encoder;
        this.audit = audit;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<UserController.UserView> list() {
        return users.findAll().stream().map(UserService::view).toList();
    }

    public UserController.UserView create(UserController.CreateRequest req, String actor) {
        String username = req.username().trim();
        if (users.findByUsername(username).isPresent()) {
            throw taken();
        }
        Set<Profile> chosen = resolve(req.profileIds());
        rejectInactive(chosen);
        AppUser created = new AppUser(username, req.fullName().trim(), encoder.encode(req.password()));
        created.getProfiles().addAll(chosen);
        created.setMustChangePassword(Boolean.TRUE.equals(req.mustChangePassword()));
        AppUser saved;
        try {
            saved = users.saveAndFlush(created);
        } catch (DataIntegrityViolationException e) {
            throw taken();
        }
        chosen.stream().sorted(Comparator.comparing(Profile::getName)).forEach(p -> audit.record(actor,
                AdminAuditService.USER_PROFILE_ADDED, AdminAuditService.USER, username, p.getName()));
        return view(saved);
    }

    public UserController.UserView update(Long id, UserController.UpdateRequest req, String actor) {
        boolean mayRemoveAdmin = req.profileIds() != null || Boolean.FALSE.equals(req.active());
        // Mutex na linha do perfil de sistema, antes de ler qualquer coisa: o fato decisivo (o vinculo user_profile) nao
        // e uma linha de app_user, entao travar os usuarios nao serializaria no PostgreSQL. Depois da espera, as
        // consultas seguintes (READ COMMITTED) ja veem o que a outra transacao gravou.
        if (mayRemoveAdmin) {
            profiles.lockSystemProfile();
        }

        AppUser u = users.findWithProfilesById(id).orElseThrow(() -> new UserException("NOT_FOUND", HttpStatus.NOT_FOUND));
        Set<Profile> chosen = req.profileIds() == null ? null : resolve(req.profileIds());
        boolean losesSystem = chosen != null && chosen.stream().noneMatch(Profile::isSystemProfile);
        boolean deactivates = Boolean.FALSE.equals(req.active());
        if (u.getUsername().equals(actor) && (deactivates || losesSystem)) {
            throw new UserException("CANNOT_CHANGE_SELF", HttpStatus.BAD_REQUEST);
        }
        if (u.isInitialAdmin() && (deactivates || losesSystem)) {
            throw new UserException("INITIAL_ADMIN", HttpStatus.CONFLICT);
        }
        if (u.isActive() && u.isAdmin() && (deactivates || losesSystem) && users.countActiveAdmins() <= 1) {
            throw new UserException("LAST_ADMIN", HttpStatus.CONFLICT);
        }

        boolean wasAdmin = u.isAdmin();
        boolean wasActive = u.isActive();
        if (chosen != null) {
            Set<Profile> before = new HashSet<>(u.getProfiles());
            Set<Profile> removed = before.stream().filter(p -> !chosen.contains(p)).collect(Collectors.toSet());
            Set<Profile> added = chosen.stream().filter(p -> !before.contains(p)).collect(Collectors.toSet());
            rejectInactive(added);
            u.getProfiles().removeAll(removed);
            u.getProfiles().addAll(added);
            removed.stream().sorted(Comparator.comparing(Profile::getName)).forEach(p -> audit.record(actor,
                    AdminAuditService.USER_PROFILE_REMOVED, AdminAuditService.USER, u.getUsername(), p.getName()));
            added.stream().sorted(Comparator.comparing(Profile::getName)).forEach(p -> audit.record(actor,
                    AdminAuditService.USER_PROFILE_ADDED, AdminAuditService.USER, u.getUsername(), p.getName()));
            if (removed.stream().anyMatch(p -> !p.isSystemProfile())) {
                events.publishEvent(new GroupAccessChangedEvent(Set.of(u.getUsername())));
            }
        }
        if (req.active() != null) {
            u.setActive(req.active());
        }
        if (req.fullName() != null) {
            String before = u.getFullName();
            String after = req.fullName().trim();
            if (!after.equals(before)) {
                u.setFullName(after);
                audit.record(actor, AdminAuditService.USER_RENAMED, AdminAuditService.USER, u.getUsername(),
                        before + " \u2192 " + after);
            }
        }
        if (u.isAdmin() != wasAdmin || (deactivates && wasActive)) {
            events.publishEvent(new UserAccessChangedEvent(u.getUsername()));
        }
        return view(users.save(u));
    }

    /**
     * Exclui o usuario de vez (grupos, perfis e permissoes saem junto, por cascata no banco). Segue as mesmas protecoes
     * de desativar: nao exclui a si mesmo, o administrador inicial nem o ultimo administrador ativo. O historico guarda
     * o login so como texto e permanece.
     */
    public void delete(Long id, String actor) {
        profiles.lockSystemProfile();
        AppUser u = users.findWithProfilesById(id).orElseThrow(() -> new UserException("NOT_FOUND", HttpStatus.NOT_FOUND));
        if (u.getUsername().equals(actor)) {
            throw new UserException("CANNOT_CHANGE_SELF", HttpStatus.BAD_REQUEST);
        }
        if (u.isInitialAdmin()) {
            throw new UserException("INITIAL_ADMIN", HttpStatus.CONFLICT);
        }
        if (u.isActive() && u.isAdmin() && users.countActiveAdmins() <= 1) {
            throw new UserException("LAST_ADMIN", HttpStatus.CONFLICT);
        }
        boolean hadGroupAccess = u.getProfiles().stream().anyMatch(p -> !p.isSystemProfile());
        users.delete(u);
        users.flush();
        audit.record(actor, AdminAuditService.USER_DELETED, AdminAuditService.USER, u.getUsername(), null);
        events.publishEvent(new UserAccessChangedEvent(u.getUsername()));
        if (hadGroupAccess) {
            events.publishEvent(new GroupAccessChangedEvent(Set.of(u.getUsername())));
        }
    }

    /** Perfis pelos ids; UNKNOWN_PROFILE se algum id nao existir. */
    private Set<Profile> resolve(Set<Long> ids) {
        Set<Profile> found = new HashSet<>(profiles.findAllById(ids));
        if (found.size() != ids.size()) {
            throw new UserException("UNKNOWN_PROFILE", HttpStatus.BAD_REQUEST);
        }
        return found;
    }

    /** Perfil inativo nao recebe novos usuarios. */
    private static void rejectInactive(Set<Profile> added) {
        if (added.stream().anyMatch(p -> !p.isActive())) {
            throw new UserException("INACTIVE_PROFILE", HttpStatus.BAD_REQUEST);
        }
    }

    private static UserException taken() {
        return new UserException("USERNAME_TAKEN", HttpStatus.CONFLICT);
    }

    static UserController.UserView view(AppUser u) {
        List<UserController.Ref> refs = u.getProfiles().stream().sorted(Comparator.comparing(Profile::getName, String.CASE_INSENSITIVE_ORDER))
                .map(p -> new UserController.Ref(p.getId(), p.getName())).toList();
        return new UserController.UserView(u.getId(), u.getUsername(), u.getFullName(), refs, u.isAdmin(), u.isActive(),
                u.isInitialAdmin(), u.isMustChangePassword());
    }
}
