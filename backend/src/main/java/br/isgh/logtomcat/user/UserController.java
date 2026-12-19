package br.isgh.logtomcat.user;

import br.isgh.logtomcat.profile.Profile;
import br.isgh.logtomcat.profile.ProfileRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/users")
public class UserController {
    public record Ref(Long id, String name) {}
    public record UserView(Long id, String username, List<Ref> profiles, boolean admin, boolean active) {}
    public record CreateRequest(@NotBlank @Size(max = 100) String username,
                                @NotNull @Size(min = 8, max = 72) String password,
                                @NotNull Set<@NotNull Long> profileIds) {}
    public record UpdateRequest(Set<@NotNull Long> profileIds, Boolean active) {}
    public record PasswordRequest(@NotNull @Size(min = 8, max = 72) String password) {}

    private final UserRepository users;
    private final ProfileRepository profiles;
    private final PasswordEncoder encoder;
    private final ApplicationEventPublisher events;

    public UserController(UserRepository users, ProfileRepository profiles, PasswordEncoder encoder, ApplicationEventPublisher events) {
        this.users = users;
        this.profiles = profiles;
        this.encoder = encoder;
        this.events = events;
    }

    @GetMapping
    public List<UserView> list() {
        return users.findAll().stream().map(UserController::view).toList();
    }

    @PostMapping
    public ResponseEntity<?> create(@Valid @RequestBody CreateRequest body) {
        String username = body.username().trim();
        if (username.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "VALIDATION", "fields", List.of("username")));
        }
        if (users.findByUsername(username).isPresent()) {
            return taken();
        }
        Set<Profile> chosen = resolve(body.profileIds());
        if (chosen == null) {
            return unknownProfile();
        }
        try {
            AppUser created = new AppUser(username, encoder.encode(body.password()));
            created.getProfiles().addAll(chosen);
            AppUser u = users.saveAndFlush(created);
            return ResponseEntity.status(HttpStatus.CREATED).body(view(u));
        } catch (DataIntegrityViolationException e) {
            return taken();
        }
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable Long id, @RequestBody UpdateRequest body, Authentication auth) {
        AppUser u = users.findWithProfilesById(id).orElse(null);
        if (u == null) {
            return ResponseEntity.notFound().build();
        }
        Set<Profile> chosen = null;
        if (body.profileIds() != null) {
            chosen = resolve(body.profileIds());
            if (chosen == null) {
                return unknownProfile();
            }
        }
        if (u.getUsername().equals(auth.getName())
                && (Boolean.FALSE.equals(body.active()) || (chosen != null && chosen.stream().noneMatch(Profile::isSystemProfile)))) {
            return ResponseEntity.badRequest().body(Map.of("error", "CANNOT_CHANGE_SELF"));
        }
        boolean wasAdmin = u.isAdmin();
        if (chosen != null) {
            u.getProfiles().clear();
            u.getProfiles().addAll(chosen);
        }
        boolean revoke = u.isAdmin() != wasAdmin || (Boolean.FALSE.equals(body.active()) && u.isActive());
        if (body.active() != null) {
            u.setActive(body.active());
        }
        AppUser saved = users.save(u);
        if (revoke) {
            events.publishEvent(new UserAccessChangedEvent(saved.getUsername()));
        }
        return ResponseEntity.ok(view(saved));
    }

    @PostMapping("/{id}/password")
    public ResponseEntity<?> resetPassword(@PathVariable Long id, @Valid @RequestBody PasswordRequest body) {
        AppUser u = users.findById(id).orElse(null);
        if (u == null) {
            return ResponseEntity.notFound().build();
        }
        u.setPasswordHash(encoder.encode(body.password()));
        users.save(u);
        events.publishEvent(new UserAccessChangedEvent(u.getUsername()));
        return ResponseEntity.noContent().build();
    }

    private static ResponseEntity<?> taken() {
        return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", "USERNAME_TAKEN"));
    }

    /** Perfis pelos ids, ou null se algum id nao existir. */
    private Set<Profile> resolve(Set<Long> ids) {
        Set<Profile> found = new HashSet<>(profiles.findAllById(ids));
        return found.size() == ids.size() ? found : null;
    }

    private static ResponseEntity<?> unknownProfile() {
        return ResponseEntity.badRequest().body(Map.of("error", "UNKNOWN_PROFILE"));
    }

    private static UserView view(AppUser u) {
        List<Ref> refs = u.getProfiles().stream().sorted(Comparator.comparing(Profile::getName))
                .map(p -> new Ref(p.getId(), p.getName())).toList();
        return new UserView(u.getId(), u.getUsername(), refs, u.isAdmin(), u.isActive());
    }
}
