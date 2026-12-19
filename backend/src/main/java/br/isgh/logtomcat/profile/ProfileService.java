package br.isgh.logtomcat.profile;

import br.isgh.logtomcat.audit.AdminAuditService;
import br.isgh.logtomcat.group.GroupAccessChangedEvent;
import br.isgh.logtomcat.user.UserRepository;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class ProfileService {
    private final ProfileRepository profiles;
    private final UserRepository users;
    private final AdminAuditService audit;
    private final ApplicationEventPublisher events;

    public ProfileService(ProfileRepository profiles, UserRepository users, AdminAuditService audit,
                          ApplicationEventPublisher events) {
        this.profiles = profiles;
        this.users = users;
        this.audit = audit;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<ProfileController.ProfileView> list() {
        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : users.countUsersByProfile()) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        return profiles.findAllByOrderByNameAsc().stream()
                .map(p -> view(p, counts.getOrDefault(p.getId(), 0L))).toList();
    }

    public ProfileController.ProfileView create(ProfileController.ProfileRequest req, String actor) {
        String name = req.name().trim();
        if (profiles.existsByNameIgnoreCase(name)) {
            throw taken();
        }
        Profile p = save(new Profile(name, req.description()));
        audit.record(actor, AdminAuditService.PROFILE_CREATED, AdminAuditService.PROFILE, name, null);
        return view(p, 0);
    }

    public ProfileController.ProfileView update(Long id, ProfileController.ProfileRequest req, String actor) {
        Profile p = find(id);
        String name = req.name().trim();
        String oldName = p.getName();
        if (p.isSystemProfile()) {
            if (!oldName.equalsIgnoreCase(name)) {
                throw new ProfileException(HttpStatus.BAD_REQUEST, "SYSTEM_PROFILE");
            }
            name = oldName; // so a descricao muda; a caixa do nome do perfil de sistema fica como esta
        }
        boolean renamed = !oldName.equals(name);
        if (profiles.existsByNameIgnoreCaseAndIdNot(name, id)) {
            throw taken();
        }
        p.setName(name);
        p.setDescription(req.description());
        save(p);
        if (renamed) {
            audit.record(actor, AdminAuditService.PROFILE_RENAMED, AdminAuditService.PROFILE, name,
                    oldName + " \u2192 " + name);
        }
        long count = users.findUsernamesByProfileIds(List.of(id)).size();
        return view(p, count);
    }

    public void delete(Long id, String actor) {
        Profile p = find(id);
        if (p.isSystemProfile()) {
            throw new ProfileException(HttpStatus.BAD_REQUEST, "SYSTEM_PROFILE");
        }
        List<String> members = users.findUsernamesByProfileIds(List.of(id));
        String name = p.getName();
        profiles.delete(p);
        profiles.flush();
        audit.record(actor, AdminAuditService.PROFILE_DELETED, AdminAuditService.PROFILE, name, null);
        if (!members.isEmpty()) {
            events.publishEvent(new GroupAccessChangedEvent(Set.copyOf(members)));
        }
    }

    private Profile find(Long id) {
        return profiles.findById(id).orElseThrow(() -> new ProfileException(HttpStatus.NOT_FOUND, "NOT_FOUND"));
    }

    /** Flush na hora: a restricao de nome do banco diferencia caixa, e a violacao precisa aparecer aqui. */
    private Profile save(Profile p) {
        try {
            return profiles.saveAndFlush(p);
        } catch (DataIntegrityViolationException e) {
            throw taken();
        }
    }

    private static ProfileException taken() {
        return new ProfileException(HttpStatus.CONFLICT, "PROFILE_NAME_TAKEN");
    }

    private static ProfileController.ProfileView view(Profile p, long userCount) {
        return new ProfileController.ProfileView(p.getId(), p.getName(), p.getDescription(), p.isSystemProfile(),
                userCount);
    }
}
